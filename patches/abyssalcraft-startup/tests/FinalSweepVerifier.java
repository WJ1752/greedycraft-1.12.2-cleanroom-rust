import greedycraft.abyssalcraft.FinalSweepResources;
import greedycraft.abyssalcraft.SupporterListPlugin;
import java.io.*;
import java.lang.reflect.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import org.objectweb.asm.*;
import org.objectweb.asm.commons.Remapper;
import org.objectweb.asm.tree.*;
import org.objectweb.asm.tree.analysis.*;
import org.objectweb.asm.util.CheckClassAdapter;

/** One focused round against real vendor methods, with only game/transport dependencies replaced. */
public final class FinalSweepVerifier implements Opcodes {
    private static final SupporterListPlugin PATCH = new SupporterListPlugin();
    private static final Map<String, byte[]> BEFORE = new LinkedHashMap<String, byte[]>();
    private static final Map<String, byte[]> AFTER = new LinkedHashMap<String, byte[]>();
    private static Path root, build;
    private static int assertions, methods;

    public static void main(String[] args) throws Exception {
        root = Paths.get(args[0]); build = Paths.get(args[1]);
        target("Quark-r1.6-182.jar", "vazkii.quark.base.client.ContributorRewardHandler$ThreadContributorListLoader");
        target("CodeChickenLib-1.12.2-3.2.3.358-universal.jar", "codechicken.lib.internal.ModDescriptionEnhancer");
        target("Aroma1997Core-1.12.2-2.0.0.2.b167.jar", "aroma1997.core.client.MiscStuff");
        target("Ambience-1.12.2-1.7.8.jar", "vazkii.ambience.Util.Handlers.SoundHandler");
        target("base-1.12.2-3.13.0.jar", "com.teamacronymcoders.base.modulesystem.ModuleHandler");
        target("RebornCore-1.12.2-3.19.5-universal.jar", "reborncore.RebornCore");
        target("Snad-1.12.1-1.7.09.16a.jar", "com.robrit.snad.common.Snad");
        target("logisticspipes-0.10.4.3.jar", "logisticspipes.LogisticsPipes");
        target("jetif-1.12.2-1.5.2.jar", "lykrast.jetif.compat.CompatFluxNetworks");
        target("extrautils2-1.12-1.9.9.jar", "com.rwtema.extrautils2.backend.entries.XU2Entries$20");
        target("fluiddrawers-1.12.2-1.0.6.jar", "xyz.phanta.fluiddrawers.client.model.FramedTextureModel");
        String registry = "net.minecraftforge.client.model.ModelLoaderRegistry";
        Path forge = root.resolve("instance/libraries/com/cleanroommc/cleanroom/0.7.16-alpha/cleanroom-0.7.16-alpha-universal.jar");
        verify(registry, StartupPatchVerifier.entry(forge, registry.replace('.', '/') + ".class"));
        StartupPatchVerifier.Network.install();
        offlineWorkers();
        ambience();
        flux();
        hopper();
        optionalLog();
        fingerprints();
        textures();
        System.clearProperty("cleanroom.cache.offline");
        System.out.println("PASS: final sweep: " + assertions + " assertions; 12 real vendor classes; " + methods
                + " methods checked with ASM BasicVerifier, preserved frames, idempotent transforms");
        System.out.println("PASS: Java 25 -Xverify:all; offline workers 0 HTTP/0 stderr; Ambience absent/present packs retain builtins");
        System.out.println("PASS: Flux config 4 boolean combinations; hopper ingredients/chest/stick unchanged; registered hopper output valid");
        System.out.println("PASS: optional mod dependency INFO, other dependency ERROR; fingerprint state retained; generated texture dependencies excluded");
    }

    private static void target(String jar, String name) throws Exception {
        verify(name, StartupPatchVerifier.entry(root.resolve("instance/game/mods/" + jar), name.replace('.', '/') + ".class"));
    }

    private static void verify(String name, byte[] before) throws Exception {
        byte[] after = PATCH.transform(name, name, before);
        check(!Arrays.equals(before, after), "target changed: " + name);
        check(Arrays.equals(after, PATCH.transform(name, name, after)), "idempotent: " + name);
        ClassNode a = StartupPatchVerifier.read(before), b = StartupPatchVerifier.read(after);
        check(a.version == b.version && (name.startsWith("net.minecraftforge.") || a.version == 52),
                "retain vendor class version (Cleanroom itself targets a modern JVM): " + name);
        check(a.fields.size() == b.fields.size(), "vendor fields retained");
        for (MethodNode method : b.methods) {
            if ((method.access & (ACC_ABSTRACT | ACC_NATIVE)) == 0) {
                new Analyzer<BasicValue>(new BasicVerifier()).analyze(b.name, method);
                methods++;
            }
        }
        new ClassReader(after).accept(new CheckClassAdapter(new ClassWriter(0), false), ClassReader.EXPAND_FRAMES);
        BEFORE.put(name, before); AFTER.put(name, after);
    }

    private static byte[] projection(String name, boolean patched, final Map<String, String> mapping, String... methods) {
        byte[] data = StartupPatchVerifier.project((patched ? AFTER : BEFORE).get(name), methods);
        return StartupPatchVerifier.remap(data, new Remapper() {
            @Override public String map(String name) { String replacement = mapping.get(name); return replacement == null ? name : replacement; }
        });
    }

    private static String internal(Class<?> type) { return org.objectweb.asm.Type.getInternalName(type); }
    private static Map<String, String> mapping(String from, Class<?> to) {
        Map<String, String> result = new HashMap<String, String>(); result.put(from, internal(to)); return result;
    }
    private static Object invoke(Class<?> type, Object instance, String name, Class<?>[] params, Object... values) throws Exception {
        return StartupPatchVerifier.invoke(type, instance, name, params, values);
    }
    private static void check(boolean condition, String message) { assertions++; if (!condition) throw new AssertionError(message); }
    private static byte[] capture(StartupPatchVerifier.Checked work) throws Exception {
        PrintStream previous = System.err; ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (PrintStream sink = new PrintStream(out)) { System.setErr(sink); work.run(); } finally { System.setErr(previous); }
        return out.toByteArray();
    }

    private static void offlineWorkers() throws Exception {
        String quark = "vazkii.quark.base.client.ContributorRewardHandler$ThreadContributorListLoader";
        Map<String, String> remap = mapping("vazkii/quark/base/client/ContributorRewardHandler", QuarkState.class);
        for (boolean offline : new boolean[] {true, false}) {
            System.setProperty("cleanroom.cache.offline", Boolean.toString(offline));
            StartupPatchVerifier.Network.reset(false, "tester=true");
            QuarkState.properties = null;
            Map<String, byte[]> defs = Collections.singletonMap(quark, projection(quark, true, remap, "run"));
            try (StartupPatchVerifier.Isolated loader = new StartupPatchVerifier.Isolated(defs)) {
                Class<?> type = loader.loadClass(quark); Object instance = type.getConstructor().newInstance();
                check(capture(() -> invoke(type, instance, "run", new Class<?>[0])).length == 0, "Quark stderr empty");
                check(StartupPatchVerifier.Network.connections.get() == (offline ? 0 : 1), "Quark HTTP policy");
                check(QuarkState.properties != null && QuarkState.properties.size() == (offline ? 0 : 1), "Quark local state initialized");
            }
        }
        System.setProperty("cleanroom.cache.offline", "true");
        for (String name : new String[] {"codechicken.lib.internal.ModDescriptionEnhancer", "aroma1997.core.client.MiscStuff"}) {
            Map<String, byte[]> defs = Collections.singletonMap(name, projection(name, true, Collections.<String, String>emptyMap(), "init", "load"));
            try (StartupPatchVerifier.Isolated loader = new StartupPatchVerifier.Isolated(defs)) {
                StartupPatchVerifier.Network.reset(true, "");
                Class<?> type = loader.loadClass(name);
                check(capture(() -> invoke(type, null, "init", new Class<?>[0])).length == 0, "worker stderr empty");
                if (name.startsWith("aroma")) invoke(type, null, "load", new Class<?>[0]);
                check(StartupPatchVerifier.Network.connections.get() == 0, "worker offline HTTP zero");
            }
        }
    }

    private static void ambience() throws Exception {
        String name = "vazkii.ambience.Util.Handlers.SoundHandler";
        Map<String, String> remap = mapping("vazkii/ambience/Ambience", AmbienceState.class);
        remap.put("net/minecraft/util/SoundEvent", internal(Sound.class));
        remap.put("net/minecraftforge/registries/IForgeRegistryEntry", internal(SoundEntry.class));
        remap.put("net/minecraftforge/registries/IForgeRegistry", internal(SoundRegistry.class));
        remap.put("net/minecraftforge/fml/common/registry/ForgeRegistries", internal(Registries.class));
        Path folder = build.resolve("ambience-present"); Files.createDirectories(folder);
        for (boolean present : new boolean[] {false, true}) {
            AmbienceState.resourcesDir = (present ? folder : build.resolve("ambience-absent")).toFile();
            if (present) Files.write(folder.resolve("sounds.json"), "{\"test\":{\"sounds\":[{\"name\":\"ambience.custom\",\"stream\":true}]}}".getBytes(StandardCharsets.UTF_8));
            List<String> baseline = null;
            for (boolean patched : new boolean[] {false, true}) {
                Registries.names.clear();
                Map<String, byte[]> defs = Collections.singletonMap(name, projection(name, patched, remap, "registerSounds", "<clinit>"));
                try (StartupPatchVerifier.Isolated loader = new StartupPatchVerifier.Isolated(defs)) {
                    Class<?> type = loader.loadClass(name);
                    byte[] stderr = capture(() -> invoke(type, null, "registerSounds", new Class<?>[0]));
                    if (patched) {
                        check(stderr.length == 0, "optional Ambience pack stderr empty");
                        check(Registries.names.equals(baseline), "Ambience builtin/custom registration identical");
                    } else baseline = new ArrayList<String>(Registries.names);
                    check(Registries.names.contains("bell1"), "builtin bell retained");
                    check(Registries.names.contains("custom") == present, "optional pack remains usable");
                }
            }
        }
    }

    private static void flux() throws Exception {
        String name = "lykrast.jetif.compat.CompatFluxNetworks";
        Map<String, String> remap = mapping("net/minecraftforge/fml/common/ObfuscationReflectionHelper", Reflection.class);
        Map<String, byte[]> defs = Collections.singletonMap(name, projection(name, true, remap, "shouldRegister"));
        try (StartupPatchVerifier.Isolated loader = new StartupPatchVerifier.Isolated(defs)) {
            Class<?> type = loader.loadClass(name), config = Class.forName("sonar.fluxnetworks.FluxConfig");
            Object instance = type.getConstructor().newInstance();
            for (boolean enabled : new boolean[] {false, true}) for (boolean old : new boolean[] {false, true}) {
                config.getField("enableFluxRecipe").setBoolean(null, enabled);
                config.getField("enableOldRecipe").setBoolean(null, old);
                check(((Boolean) invoke(type, instance, "shouldRegister", new Class<?>[0])) == (enabled && old), "JETIF honors actual Flux config");
            }
        }
    }

    private static void hopper() throws Exception {
        String name = "com.rwtema.extrautils2.backend.entries.XU2Entries$20";
        Map<String, String> remap = mapping("com/rwtema/extrautils2/crafting/CraftingHelper", Recipes.class);
        remap.put("com/rwtema/extrautils2/crafting/AlwaysLast$XUShapedRecipeAlwaysLast", internal(Recipe.class));
        remap.put("net/minecraft/item/ItemStack", internal(Stack.class));
        remap.put("net/minecraft/item/Item", internal(Item.class));
        remap.put("net/minecraft/block/Block", internal(Block.class));
        remap.put("net/minecraft/block/BlockChest", internal(Block.class));
        remap.put("net/minecraft/block/BlockHopper", internal(Block.class));
        remap.put("net/minecraft/init/Blocks", internal(Blocks.class));
        remap.put("net/minecraft/init/Items", internal(Items.class));
        remap.put("net/minecraft/item/crafting/IRecipe", internal(IRecipe.class));
        List<Recipe> baseline = null;
        for (boolean patched : new boolean[] {false, true}) {
            Recipes.all.clear();
            Map<String, byte[]> defs = Collections.singletonMap(name, projection(name, patched, remap, "addRecipes"));
            try (StartupPatchVerifier.Isolated loader = new StartupPatchVerifier.Isolated(defs)) {
                Class<?> type = loader.loadClass(name); invoke(type, type.getConstructor().newInstance(), "addRecipes", new Class<?>[0]);
                check(Recipes.all.size() == 3, "all shortcut recipes retained");
                check(Recipes.all.get(2).output.empty != patched, "stale static hopper replaced by registered block");
                if (patched) {
                    for (int i = 0; i < 3; i++) {
                        Recipe a = baseline.get(i), b = Recipes.all.get(i);
                        check(a.name.equals(b.name) && Arrays.equals(a.ingredients, b.ingredients), "shortcut identity and ingredients unchanged");
                        if (i < 2) check(a.output.item == b.output.item && a.output.count == b.output.count, "chest/stick outputs unchanged");
                    }
                    check(Recipes.all.get(2).output.item == Block.registered && Recipes.all.get(2).output.count == 1, "hopper output valid");
                } else baseline = new ArrayList<Recipe>(Recipes.all);
            }
        }
    }

    private static void optionalLog() throws Exception {
        String name = "com.teamacronymcoders.base.modulesystem.ModuleHandler";
        Map<String, byte[]> defs = Collections.singletonMap(name, projection(name, true, Collections.<String,String>emptyMap(), "gc112$logOptionalDependency"));
        try (StartupPatchVerifier.Isolated loader = new StartupPatchVerifier.Isolated(defs, root.resolve("instance/game/mods/base-1.12.2-3.13.0.jar"))) {
            Class<?> type = loader.loadClass(name); Method helper = null;
            for (Method m : type.getDeclaredMethods()) if (m.getName().equals("gc112$logOptionalDependency")) helper = m;
            check(helper != null, "optional log helper exists"); helper.setAccessible(true);
            Class<?> logger = helper.getParameterTypes()[0], dependency = helper.getParameterTypes()[2];
            List<String> levels = new ArrayList<String>();
            Object log = java.lang.reflect.Proxy.newProxyInstance(loader, new Class<?>[] {logger}, (proxy, m, values) -> { levels.add(m.getName()); return null; });
            Object mod = loader.loadClass("com.teamacronymcoders.base.modulesystem.dependencies.ModDependency").getConstructor(String.class).newInstance("journeymap");
            helper.invoke(null, log, "optional missing mod", mod);
            Object other = java.lang.reflect.Proxy.newProxyInstance(loader, new Class<?>[] {dependency}, (proxy, m, values) -> null);
            helper.invoke(null, log, "real dependency failure", other);
            check(levels.equals(Arrays.asList("info", "error")), "only optional mod dependency downgraded");
        }
    }

    private static void fingerprints() throws Exception {
        String name = "reborncore.RebornCore";
        Map<String,String> remap = mapping("reborncore/common/util/LogHelper", InstanceLog.class);
        remap.put("reborncore/CommonProxy", internal(RebornProxy.class));
        Map<String,byte[]> defs = Collections.singletonMap(name, projection(name, true, remap, "onFingerprintViolation"));
        try (StartupPatchVerifier.Isolated loader = new StartupPatchVerifier.Isolated(defs)) {
            Class<?> type = loader.loadClass(name); InstanceLog log = new InstanceLog(); RebornProxy proxy = new RebornProxy();
            type.getField("logHelper").set(null, log); type.getField("proxy").set(null, proxy);
            Method handler = null; for (Method m : type.getDeclaredMethods()) if (m.getName().equals("onFingerprintViolation")) handler = m;
            handler.invoke(type.getConstructor().newInstance(), new Object[] {null});
            check(log.infos == 1 && proxy.invalidFingerprints.size() == 1, "fingerprint event and invalid fingerprint state retained");
        }
        // Every other instruction, including LogisticsPipes' certificateError flag, must match.
        for (String target : new String[] {"reborncore.RebornCore", "com.robrit.snad.common.Snad", "logisticspipes.LogisticsPipes"}) {
            ClassNode a = StartupPatchVerifier.read(BEFORE.get(target)), b = StartupPatchVerifier.read(AFTER.get(target));
            int downgraded = 0;
            for (int i = 0; i < a.methods.size(); i++) {
                MethodNode original = a.methods.get(i), changed = b.methods.get(i);
                AbstractInsnNode[] oldCode = original.instructions.toArray(), newCode = changed.instructions.toArray();
                check(oldCode.length == newCode.length, "fingerprint instruction count retained");
                for (int j = 0; j < oldCode.length; j++) if (oldCode[j] instanceof MethodInsnNode && newCode[j] instanceof MethodInsnNode) {
                    MethodInsnNode oldCall = (MethodInsnNode) oldCode[j], newCall = (MethodInsnNode) newCode[j];
                    if (!oldCall.name.equals(newCall.name)) {
                        check((oldCall.name.equals("fatal") || oldCall.name.equals("error")) && newCall.name.equals("info"), "mod log level only");
                        newCall.name = oldCall.name; downgraded++;
                    }
                }
                check(StartupPatchVerifier.text(original).equals(StartupPatchVerifier.text(changed)), "fingerprint handler control flow unchanged");
            }
            check(downgraded == (target.startsWith("logisticspipes") ? 2 : 1), "exact noisy messages downgraded");
        }
    }

    private static void textures() {
        List<String> normal = Arrays.asList("minecraft:blocks/stone", "test:generated/real", "test:generated/real");
        check(FinalSweepResources.fileTextures(normal) == normal, "normal collection retained without allocation");
        List<String> mixed = new ArrayList<String>(normal);
        mixed.addAll(Arrays.asList("minecraft:missingno", "minecraft:", "minecraft:textures/atlas/blocks.png",
                "fluiddrawers:generated/framing/front", "fluiddrawers:generated/framing/side", "fluiddrawers:generated/framing/trim"));
        check(new ArrayList<String>(FinalSweepResources.fileTextures(mixed)).equals(normal), "only exact generated/sentinel dependencies removed; duplicates/order retained");
        check(mixed.size() == 9, "vendor collection not mutated");
        // Sentinel mapper and model baking are untouched; no marker identity/UV data is rewritten.
        ClassNode a = StartupPatchVerifier.read(BEFORE.get("xyz.phanta.fluiddrawers.client.model.FramedTextureModel"));
        ClassNode b = StartupPatchVerifier.read(AFTER.get("xyz.phanta.fluiddrawers.client.model.FramedTextureModel"));
        for (int i = 0; i < a.methods.size(); i++) if (!a.methods.get(i).name.equals("getTextures"))
            check(StartupPatchVerifier.text(a.methods.get(i)).equals(StartupPatchVerifier.text(b.methods.get(i))), "FluidDrawers bake/retexture/mapper contract unchanged");
    }

    public static final class QuarkState {
        public static Properties properties;
        public static Properties access$002(Properties value) { properties = value; return value; }
        public static Properties access$000() { return properties; }
        public static void access$100(Properties value) {}
    }
    public static final class AmbienceState { public static File resourcesDir; }
    public interface SoundEntry {}
    public interface SoundRegistry { void register(SoundEntry sound); }
    public static final class Sound implements SoundEntry {
        String name; public Sound(net.minecraft.util.ResourceLocation location) {}
        public SoundEntry setRegistryName(String value) { name = value; return this; }
    }
    public static final class Registries {
        public static final List<String> names = new ArrayList<String>();
        public static final SoundRegistry SOUND_EVENTS = sound -> names.add(((Sound) sound).name);
    }
    public static final class Reflection {
        public static Field findField(Class<?> type, String name) throws Exception { return type.getDeclaredField(name); }
    }
    public static final class Item {}
    public static final class Block {
        public static final Block registered = new Block(true); final boolean valid;
        Block(boolean valid) { this.valid = valid; }
        public static Block func_149684_b(String id) { if (!id.equals("minecraft:hopper")) throw new AssertionError(id); return registered; }
    }
    public static final class Blocks {
        public static Block field_150486_ae = new Block(true), field_150438_bZ = new Block(false);
    }
    public static final class Items { public static Item field_151055_y = new Item(); }
    public static final class Stack {
        final Object item; final int count; final boolean empty;
        public Stack(Block block, int count) { item = block; this.count = count; empty = !block.valid; }
        public Stack(Item item, int count) { this.item = item; this.count = count; empty = false; }
    }
    public interface IRecipe {}
    public static final class Recipe implements IRecipe {
        final String name; final Stack output; final Object[] ingredients;
        public Recipe(net.minecraft.util.ResourceLocation name, Stack output, Object... ingredients) {
            this.name = name.toString(); this.output = output; this.ingredients = ingredients;
        }
    }
    public static final class Recipes {
        public static final List<Recipe> all = new ArrayList<Recipe>();
        public static net.minecraft.util.ResourceLocation createLocation(String name) { return new net.minecraft.util.ResourceLocation("extrautils2", name); }
        public static void addRecipe(IRecipe recipe) { all.add((Recipe) recipe); }
    }
    public static final class InstanceLog { public int infos; public void info(Object value) { infos++; } }
    public static final class RebornProxy { public List<String> invalidFingerprints = new ArrayList<String>(); }
}
