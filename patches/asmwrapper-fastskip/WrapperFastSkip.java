package net.minecraftforge.fml.common.asm;

import com.google.common.collect.Multimap;
import java.lang.reflect.Field;
import java.util.Arrays;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/** Conservative no-op proof for the two inspected, unmodified signed transformers. */
public final class WrapperFastSkip {
    private static final String INVENTORY = "invtweaks.forge.asm.ContainerTransformer";
    private static final String MIXIN = "com.enderio.core.common.transform.SimpleMixinPatcher";
    private static final Needle ANNOTATION = new Needle("invtweaks/api/container/");
    private static final Needle VISIBLE_TYPES = new Needle("RuntimeVisibleTypeAnnotations");
    private static final Needle INVISIBLE_TYPES = new Needle("RuntimeInvisibleTypeAnnotations");
    private static final Needle PARAMETERS = new Needle("MethodParameters");
    private static final ConcurrentHashMap<String, Needle> INTERFACES = new ConcurrentHashMap<String, Needle>();
    private static final ClassValue<Access> ACCESS = new ClassValue<Access>() {
        @Override protected Access computeValue(Class<?> type) { return new Access(type); }
    };
    private static final ClassValue<MixinFields> MIXIN_FIELDS = new ClassValue<MixinFields>() {
        @Override protected MixinFields computeValue(Class<?> type) { return new MixinFields(type); }
    };

    private WrapperFastSkip() {}

    public static boolean shouldSkip(Object parent, String transformedName, byte[] bytes) {
        if (parent == null || bytes == null || transformedName == null) return false;
        Class<?> type = parent.getClass();
        String name = type.getName();
        if (!INVENTORY.equals(name) && !MIXIN.equals(name)) return false;
        if (bytes.length == 0 && INVENTORY.equals(name)) return true;
        // Unknown/malformed headers remain the responsibility of the original transformer.
        if (bytes.length < 10 || bytes[0] != (byte) 0xca || bytes[1] != (byte) 0xfe
                || bytes[2] != (byte) 0xba || bytes[3] != (byte) 0xbe) return false;
        try {
            Access access = ACCESS.get(type);
            if (!access.valid) return false;
            if (INVENTORY.equals(name)) {
                // InventoryTweaks uses ASM4 ClassNode: preserve rejection of newer features.
                if (bytes[6] != 0 || (bytes[7] & 255) < 45 || (bytes[7] & 255) > 52
                        || VISIBLE_TYPES.contains(bytes) || INVISIBLE_TYPES.contains(bytes)
                        || PARAMETERS.contains(bytes)) return false;
                if ("net.minecraft.client.gui.GuiTextField".equals(transformedName)
                        || "net.minecraft.inventory.Container".equals(transformedName)
                        || "net.minecraft.client.gui.inventory.GuiContainerCreative$ContainerCreative".equals(transformedName)
                        || "net.minecraft.inventory.ContainerHorseInventory".equals(transformedName)
                        || "invtweaks.InvTweaksObfuscation".equals(transformedName)) return false;
                Map<?, ?> standard = (Map<?, ?>) access.standard.get(null);
                Map<?, ?> config = (Map<?, ?>) access.config.get(null);
                // Read live maps rather than caching their keys: compatibility can change.
                return standard != null && config != null && !standard.containsKey(transformedName)
                        && !config.containsKey(transformedName) && !ANNOTATION.contains(bytes);
            }
            Object plugin = access.plugin.get(parent);
            Set<?> mixins = (Set<?>) access.mixins.get(plugin);
            for (Object mixin : mixins) {
                MixinFields fields = MIXIN_FIELDS.get(mixin.getClass());
                if (fields.source == null || fields.target == null) return false;
                // Both branches are observable: source capture must never be skipped.
                Object source = fields.source.get(mixin), target = fields.target.get(mixin);
                if (source == null || target == null || transformedName.equals(source)
                        || transformedName.equals(target)) return false;
            }
            Multimap<?, ?> targets = (Multimap<?, ?>) access.interfaces.get(parent);
            for (Object key : targets.keySet()) {
                if (!(key instanceof String)) return false;
                String keyName = (String) key;
                // JVM names use modified UTF-8; delegate unusual names conservatively.
                for (int i = 0; i < keyName.length(); i++) {
                    if (keyName.charAt(i) == 0 || keyName.charAt(i) > 127) return false;
                }
                Needle needle = INTERFACES.get(keyName);
                if (needle == null) {
                    needle = new Needle(keyName);
                    Needle existing = INTERFACES.putIfAbsent(keyName, needle);
                    if (existing != null) needle = existing;
                }
                // A directly implemented interface must occur verbatim in the classfile.
                // Other occurrences cause harmless extra delegation, never a false skip.
                if (needle.contains(bytes)) return false;
            }
            return true;
        } catch (Exception failure) {
            return false;
        } catch (LinkageError failure) {
            return false;
        }
    }

    private static Field field(Class<?> type, String name) throws Exception {
        Field field = type.getDeclaredField(name);
        field.setAccessible(true);
        return field;
    }

    private static final class Access {
        Field standard, config, plugin, mixins, interfaces;
        boolean valid;
        Access(Class<?> type) {
            try {
                if (INVENTORY.equals(type.getName())) {
                    standard = field(type, "standardClasses");
                    config = field(type, "configClasses");
                } else {
                    plugin = field(type, "plugin");
                    mixins = field(plugin.getType(), "mixins");
                    interfaces = field(type, "interfaceTargets");
                }
                valid = true;
            } catch (Exception failure) { valid = false; }
        }
    }

    private static final class MixinFields {
        Field source, target;
        MixinFields(Class<?> type) {
            try { source = field(type, "source"); target = field(type, "target"); }
            catch (Exception failure) { source = null; target = null; }
        }
    }

    /** Allocation-free Boyer-Moore-Horspool search once a target is registered. */
    private static final class Needle {
        final byte[] pattern;
        final int[] skip = new int[256];
        Needle(String value) {
            pattern = new byte[value.length()];
            for (int i = 0; i < pattern.length; i++) pattern[i] = (byte) value.charAt(i);
            Arrays.fill(skip, Math.max(1, pattern.length));
            for (int i = 0; i + 1 < pattern.length; i++) skip[pattern[i] & 255] = pattern.length - i - 1;
        }
        boolean contains(byte[] bytes) {
            if (pattern.length == 0) return true;
            for (int end = pattern.length - 1; end < bytes.length;) {
                int index = pattern.length - 1;
                while (index >= 0 && bytes[end - pattern.length + 1 + index] == pattern[index]) index--;
                if (index < 0) return true;
                end += skip[bytes[end] & 255];
            }
            return false;
        }
    }
}
