package greedycraft.abyssalcraft;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import net.minecraft.launchwrapper.IClassTransformer;
import net.minecraftforge.fml.relauncher.IFMLLoadingPlugin;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;
import org.objectweb.asm.tree.*;

// Keeping the patch in a separate Forge coremod preserves the signed vendor JARs.
@IFMLLoadingPlugin.Name("GC112AbyssalCraftStartup")
@IFMLLoadingPlugin.MCVersion("1.12.2")
// OptiFine's manifest TweakOrder is -1000 and its transformer replaces the whole class.
@IFMLLoadingPlugin.SortingIndex(1001)
@IFMLLoadingPlugin.TransformerExclusions("greedycraft.abyssalcraft.")
public final class SupporterListPlugin implements IFMLLoadingPlugin, IClassTransformer {
    private static final String OFFLINE = "cleanroom.cache.offline";
    private static final String SUPPORTERS = "greedycraft/abyssalcraft/SupporterList";
    private static final String HAMMER_IO = "com/zeitheron/hammercore/lib/zlib/io/IOUtils";
    private static final String HAMMER_JSON = "com/zeitheron/hammercore/lib/zlib/json/JSONTokener";
    private static final String HAMMER_HELPER = "gc112$loadDaylengthSplashes";
    private static final String HAMMER_DESC = "(Ljava/lang/String;Ljava/lang/String;)Ljava/lang/Object;";

    @Override public String[] getASMTransformerClass() { return new String[] {getClass().getName()}; }
    @Override public String getModContainerClass() { return null; }
    @Override public String getSetupClass() { return null; }
    @Override public void injectData(Map<String, Object> data) {}
    @Override public String getAccessTransformerClass() { return null; }

    @Override
    public byte[] transform(String name, String transformedName, byte[] bytes) {
        if (bytes == null) return null;
        String target = transformedName == null ? name : transformedName;
        boolean necro = "com.shinoow.abyssalcraft.common.handlers.InternalNecroDataHandler".equals(target);
        boolean supporters = "com.shinoow.abyssalcraft.init.InitHandler".equals(target)
                || "com.shinoow.acintegration.ACIntegration".equals(target);
        boolean patreon = "xaero.patreon.Patreon6".equals(target);
        boolean worldmap = "xaero.map.misc.Internet".equals(target);
        boolean minimap = "xaero.common.misc.Internet".equals(target);
        boolean hammer = "com.zeitheron.hammercore.client.witty.DaylengthSplashes".equals(target);
        boolean chance = "chanceCubes.util.HTTPUtil".equals(target);
        boolean chanceLoader = "chanceCubes.config.CustomRewardsLoader".equals(target);
        boolean chanceUser = "chanceCubes.rewards.defaultRewards.CustomUserReward".equals(target);
        boolean metadata = MetadataNetworkPatches.handles(target);
        boolean optionalLists = OptionalListPatches.handles(target);
        boolean peripheral = PeripheralNetworkPatches.handles(target);
        boolean configErrors = ConfigErrorPatches.handles(target);
        boolean finalSweep = FinalSweepPatches.handles(target);
        boolean resources = "net.minecraft.client.resources.AbstractResourcePack".equals(target)
                || "ced".equals(target);
        if (!necro && !supporters && !patreon && !worldmap && !minimap && !hammer && !chance
                && !chanceLoader && !chanceUser && !metadata && !optionalLists && !peripheral
                && !configErrors && !finalSweep && !resources) return bytes;
        ClassReader reader = new ClassReader(bytes);
        ClassNode type = new ClassNode();
        // Preserve all existing frames; COMPUTE_FRAMES would resolve game classes during loading.
        reader.accept(type, ClassReader.EXPAND_FRAMES);
        boolean changed = false;
        if (metadata) changed |= MetadataNetworkPatches.patch(type);
        if (optionalLists) changed |= OptionalListPatches.patch(type);
        if (peripheral) changed |= PeripheralNetworkPatches.patch(type);
        if (configErrors) changed |= ConfigErrorPatches.patch(type);
        if (finalSweep) changed |= FinalSweepPatches.patch(type);
        for (MethodNode method : type.methods) {
            if ((necro && method.name.equals("setupPatreonData") && method.desc.equals("()V"))
                    || (supporters && method.name.equals("getSupporterList")
                        && method.desc.equals("()Ljava/lang/String;"))) {
                changed |= patchSupporters(type.name, method);
            } else if (patreon && method.name.equals("checkPatreon") && method.desc.equals("()V")) {
                changed |= patchPatreon(type.name, method);
            } else if (worldmap && method.name.equals("checkModVersion") && method.desc.equals("()V")) {
                changed |= patchVersion(method, true);
            } else if (minimap && method.name.equals("checkModVersion")
                    && method.desc.equals("(Lxaero/common/IXaeroMinimap;)V")) {
                changed |= patchVersion(method, false);
            } else if (chance && method.name.equals("getWebFile") && method.desc.equals(
                    "(Ljava/lang/String;Ljava/lang/String;[LchanceCubes/util/CustomEntry;)Lcom/google/gson/JsonElement;")) {
                changed |= patchChance(method);
            } else if (chanceLoader && method.name.equals("loadCustomRewards") && method.desc.equals("()V")) {
                changed |= patchChanceLoader(type.name, method);
            } else if (chanceUser && method.name.equals("getCustomUserReward")
                    && method.desc.equals("(Ljava/util/UUID;)V")) {
                changed |= skipOffline(type.name, method);
            } else if (resources) {
                changed |= patchResourcePath(method);
            }
        }
        if (hammer) changed |= patchHammer(type);
        if (!changed) return bytes;
        ClassWriter writer = new ClassWriter(reader, ClassWriter.COMPUTE_MAXS);
        type.accept(writer);
        return writer.toByteArray();
    }

    private static boolean patchSupporters(String owner, MethodNode method) {
        boolean changed = false;
        if (!hasOfflineGuard(method)) {
            if (method.name.equals("getSupporterList")) {
                // Return the vendor fallback before entering its IOException/logging path.
                for (AbstractInsnNode insn : method.instructions) {
                    if (!(insn instanceof LdcInsnNode) || !"Gentlemangamer2015".equals(((LdcInsnNode) insn).cst)) continue;
                    InsnList local = new InsnList();
                    local.add(new LdcInsnNode(((LdcInsnNode) insn).cst));
                    local.add(new InsnNode(Opcodes.ARETURN));
                    changed |= guardOffline(owner, method, local);
                    break;
                }
            } else {
                // Reuse the original chapter/page construction, after its failure logger.
                AbstractInsnNode network = null, fallback = null;
                for (AbstractInsnNode insn : method.instructions) {
                    if (insn instanceof TypeInsnNode && insn.getOpcode() == Opcodes.NEW) {
                        String name = ((TypeInsnNode) insn).desc;
                        if (name.equals("java/net/URL")) network = insn;
                        if (name.equals("com/shinoow/abyssalcraft/api/necronomicon/NecroData$Chapter")) fallback = insn;
                    }
                }
                if (network != null && fallback != null) {
                    LabelNode local = new LabelNode();
                    InsnList destination = new InsnList();
                    destination.add(local);
                    // The existing catch frame merges a possibly assigned chapter with null.
                    destination.add(frame(new Object[] {owner,
                            "com/shinoow/abyssalcraft/api/necronomicon/NecroData$Chapter"}, new Object[0]));
                    method.instructions.insertBefore(fallback, destination);
                    InsnList guard = new InsnList();
                    guard.add(new LdcInsnNode(OFFLINE));
                    guard.add(new MethodInsnNode(Opcodes.INVOKESTATIC, "java/lang/Boolean", "getBoolean", "(Ljava/lang/String;)Z", false));
                    guard.add(new JumpInsnNode(Opcodes.IFNE, local));
                    method.instructions.insertBefore(network, guard);
                    changed = true;
                }
            }
        }
        for (AbstractInsnNode insn : method.instructions.toArray()) {
            if (!isCall(insn, Opcodes.INVOKEVIRTUAL, "java/net/URL", "openStream", "()Ljava/io/InputStream;")) continue;
            method.instructions.set(insn, new MethodInsnNode(Opcodes.INVOKESTATIC, SUPPORTERS, "open",
                    "(Ljava/net/URL;)Ljava/io/InputStream;", false));
            changed = true;
        }
        return changed;
    }

    private static boolean patchPatreon(String owner, MethodNode method) {
        if (hasOfflineGuard(method)) return false;
        FrameNode locals = null;
        for (AbstractInsnNode insn : method.instructions) {
            if (insn instanceof FrameNode) locals = (FrameNode) insn;
            if (!isCall(insn, Opcodes.INVOKESTATIC, owner, "loadSettings", "()V")) continue;
            // Keep the original loaded check, synchronized(patrons), and local cape settings.
            // Mirror its network-failure cleanup while still holding that same monitor.
            if (locals == null || locals.local.size() != 1) return false;
            LabelNode online = new LabelNode();
            InsnList guard = offlineBranch(online);
            guard.add(new FieldInsnNode(Opcodes.GETSTATIC, owner, "patrons", "Ljava/util/HashMap;"));
            guard.add(new MethodInsnNode(Opcodes.INVOKEVIRTUAL, "java/util/HashMap", "clear", "()V", false));
            guard.add(new FieldInsnNode(Opcodes.GETSTATIC, owner, "mods", "Ljava/util/HashMap;"));
            guard.add(new MethodInsnNode(Opcodes.INVOKEVIRTUAL, "java/util/HashMap", "clear", "()V", false));
            guard.add(new InsnNode(Opcodes.ICONST_1));
            guard.add(new FieldInsnNode(Opcodes.PUTSTATIC, owner, "loaded", "Z"));
            guard.add(new VarInsnNode(Opcodes.ALOAD, 0));
            guard.add(new InsnNode(Opcodes.MONITOREXIT));
            guard.add(new InsnNode(Opcodes.RETURN));
            guard.add(online);
            guard.add(frame(locals.local.toArray(), new Object[0]));
            method.instructions.insert(insn, guard);
            return true;
        }
        return false;
    }

    private static boolean patchVersion(MethodNode method, boolean worldmap) {
        if (hasOfflineGuard(method)) return false;
        LabelNode online = new LabelNode();
        InsnList guard = offlineBranch(online);
        if (worldmap) {
            guard.add(new InsnNode(Opcodes.ICONST_0));
            guard.add(new FieldInsnNode(Opcodes.PUTSTATIC, "xaero/map/WorldMap", "isOutdated", "Z"));
        } else {
            guard.add(new VarInsnNode(Opcodes.ALOAD, 0));
            guard.add(new InsnNode(Opcodes.ICONST_0));
            guard.add(new MethodInsnNode(Opcodes.INVOKEINTERFACE, "xaero/common/IXaeroMinimap",
                    "setOutdated", "(Z)V", true));
        }
        guard.add(new InsnNode(Opcodes.RETURN));
        guard.add(online);
        guard.add(frame(worldmap ? new Object[0] : new Object[] {"xaero/common/IXaeroMinimap"}, new Object[0]));
        method.instructions.insert(guard);
        return true;
    }

    private static boolean patchHammer(ClassNode type) {
        for (MethodNode method : type.methods) if (method.name.equals(HAMMER_HELPER)) return false;
        boolean changed = false;
        for (MethodNode method : type.methods) {
            if (!method.name.equals("<clinit>")) continue;
            for (AbstractInsnNode insn : method.instructions.toArray()) {
                if (!isCall(insn, Opcodes.INVOKESTATIC, HAMMER_IO, "downloadjsonOrLoadFromInternal", HAMMER_DESC)) continue;
                method.instructions.set(insn, new MethodInsnNode(Opcodes.INVOKESTATIC, type.name,
                        HAMMER_HELPER, HAMMER_DESC, false));
                changed = true;
            }
        }
        if (!changed) return false;
        MethodNode helper = new MethodNode(Opcodes.ACC_PRIVATE | Opcodes.ACC_STATIC | Opcodes.ACC_SYNTHETIC,
                HAMMER_HELPER, HAMMER_DESC, null, null);
        InsnList code = helper.instructions;
        LabelNode offline = new LabelNode();
        code.add(new LdcInsnNode(OFFLINE));
        code.add(new MethodInsnNode(Opcodes.INVOKESTATIC, "java/lang/Boolean", "getBoolean", "(Ljava/lang/String;)Z", false));
        code.add(new JumpInsnNode(Opcodes.IFNE, offline));
        code.add(new VarInsnNode(Opcodes.ALOAD, 0));
        code.add(new VarInsnNode(Opcodes.ALOAD, 1));
        // The call stays in DaylengthSplashes, preserving IOUtils' caller-class fallback.
        code.add(new MethodInsnNode(Opcodes.INVOKESTATIC, HAMMER_IO, "downloadjsonOrLoadFromInternal", HAMMER_DESC, false));
        code.add(new InsnNode(Opcodes.ARETURN));
        code.add(offline);
        code.add(frame(new Object[] {"java/lang/String", "java/lang/String"}, new Object[0]));
        code.add(new TypeInsnNode(Opcodes.NEW, "java/lang/String"));
        code.add(new InsnNode(Opcodes.DUP));
        code.add(new LdcInsnNode(Type.getObjectType(type.name)));
        code.add(new VarInsnNode(Opcodes.ALOAD, 1));
        code.add(new MethodInsnNode(Opcodes.INVOKEVIRTUAL, "java/lang/Class", "getResourceAsStream",
                "(Ljava/lang/String;)Ljava/io/InputStream;", false));
        code.add(new MethodInsnNode(Opcodes.INVOKESTATIC, HAMMER_IO, "pipeOut", "(Ljava/io/InputStream;)[B", false));
        code.add(new MethodInsnNode(Opcodes.INVOKESPECIAL, "java/lang/String", "<init>", "([B)V", false));
        code.add(new VarInsnNode(Opcodes.ASTORE, 2));
        code.add(new VarInsnNode(Opcodes.ALOAD, 2));
        code.add(new MethodInsnNode(Opcodes.INVOKEVIRTUAL, "java/lang/String", "isEmpty", "()Z", false));
        LabelNode parse = new LabelNode();
        code.add(new JumpInsnNode(Opcodes.IFEQ, parse));
        code.add(new InsnNode(Opcodes.ACONST_NULL));
        code.add(new InsnNode(Opcodes.ARETURN));
        code.add(parse);
        code.add(frame(new Object[] {"java/lang/String", "java/lang/String", "java/lang/String"}, new Object[0]));
        code.add(new TypeInsnNode(Opcodes.NEW, HAMMER_JSON));
        code.add(new InsnNode(Opcodes.DUP));
        code.add(new VarInsnNode(Opcodes.ALOAD, 2));
        code.add(new MethodInsnNode(Opcodes.INVOKESPECIAL, HAMMER_JSON, "<init>", "(Ljava/lang/String;)V", false));
        code.add(new MethodInsnNode(Opcodes.INVOKEVIRTUAL, HAMMER_JSON, "nextValue", "()Ljava/lang/Object;", false));
        code.add(new InsnNode(Opcodes.ARETURN));
        type.methods.add(helper);
        return true;
    }

    private static boolean patchChance(MethodNode method) {
        if (hasOfflineGuard(method)) return false;
        LabelNode online = new LabelNode();
        InsnList guard = offlineBranch(online);
        // Dedicated callers skip their remote sections; direct calls also finish quietly.
        guard.add(new TypeInsnNode(Opcodes.NEW, "com/google/gson/JsonArray"));
        guard.add(new InsnNode(Opcodes.DUP));
        guard.add(new MethodInsnNode(Opcodes.INVOKESPECIAL, "com/google/gson/JsonArray", "<init>", "()V", false));
        guard.add(new InsnNode(Opcodes.ARETURN));
        guard.add(online);
        guard.add(frame(new Object[] {"java/lang/String", "java/lang/String",
                "[LchanceCubes/util/CustomEntry;"}, new Object[0]));
        method.instructions.insert(guard);
        return true;
    }

    private static boolean patchChanceLoader(String owner, MethodNode method) {
        if (hasOfflineGuard(method)) return false;
        Object[] locals = new Object[] {owner};
        for (AbstractInsnNode insn : method.instructions.toArray()) {
            if (insn instanceof FrameNode) locals = ((FrameNode) insn).local.toArray();
            if (!(insn instanceof TypeInsnNode) || insn.getOpcode() != Opcodes.NEW
                    || !((TypeInsnNode) insn).desc.equals("java/text/SimpleDateFormat")) continue;
            // All disk-based custom rewards have already been registered at this point.
            LabelNode online = new LabelNode();
            InsnList guard = offlineBranch(online);
            guard.add(new InsnNode(Opcodes.RETURN));
            guard.add(online);
            guard.add(frame(locals, new Object[0]));
            method.instructions.insertBefore(insn, guard);
            return true;
        }
        return false;
    }

    static boolean skipOffline(String owner, MethodNode method) {
        if (Type.getReturnType(method.desc).getSort() != Type.VOID || method.name.startsWith("<")) return false;
        InsnList skipped = new InsnList();
        skipped.add(new InsnNode(Opcodes.RETURN));
        return guardOffline(owner, method, skipped);
    }

    static boolean guardOffline(String owner, MethodNode method, InsnList skipped) {
        if (hasOfflineGuard(method)) return false;
        List<Object> locals = new ArrayList<>();
        if ((method.access & Opcodes.ACC_STATIC) == 0) locals.add(owner);
        for (Type argument : Type.getArgumentTypes(method.desc)) {
            switch (argument.getSort()) {
                case Type.OBJECT: locals.add(argument.getInternalName()); break;
                case Type.ARRAY: locals.add(argument.getDescriptor()); break;
                case Type.FLOAT: locals.add(Opcodes.FLOAT); break;
                case Type.LONG: locals.add(Opcodes.LONG); break;
                case Type.DOUBLE: locals.add(Opcodes.DOUBLE); break;
                default: locals.add(Opcodes.INTEGER);
            }
        }
        LabelNode online = new LabelNode();
        InsnList guard = offlineBranch(online);
        guard.add(skipped);
        guard.add(online);
        guard.add(frame(locals.toArray(), new Object[0]));
        method.instructions.insert(guard);
        return true;
    }

    private static boolean patchResourcePath(MethodNode method) {
        if (!(method.name.equals("func_110592_c") || method.name.equals("locationToName") || method.name.equals("c"))) return false;
        Type[] arguments = Type.getArgumentTypes(method.desc);
        if (arguments.length != 1 || arguments[0].getSort() != Type.OBJECT
                || !Type.getReturnType(method.desc).equals(Type.getType(String.class))) return false;
        List<AbstractInsnNode> code = new ArrayList<>();
        for (AbstractInsnNode insn : method.instructions) if (insn.getOpcode() >= 0) code.add(insn);
        // Replace only the vanilla expression, preserving any surrounding mod hooks.
        int[] shape = {Opcodes.LDC, Opcodes.ICONST_3, Opcodes.ANEWARRAY, Opcodes.DUP, Opcodes.ICONST_0,
                Opcodes.LDC, Opcodes.AASTORE, Opcodes.DUP, Opcodes.ICONST_1, Opcodes.ALOAD, Opcodes.INVOKEVIRTUAL,
                Opcodes.AASTORE, Opcodes.DUP, Opcodes.ICONST_2, Opcodes.ALOAD, Opcodes.INVOKEVIRTUAL,
                Opcodes.AASTORE, Opcodes.INVOKESTATIC};
        for (int start = 0; start + shape.length <= code.size(); start++) {
            boolean matches = true;
            for (int i = 0; i < shape.length; i++) if (code.get(start + i).getOpcode() != shape[i]) matches = false;
            if (!matches || !"%s/%s/%s".equals(((LdcInsnNode) code.get(start)).cst)
                    || !"assets".equals(((LdcInsnNode) code.get(start + 5)).cst)
                    || !"java/lang/Object".equals(((TypeInsnNode) code.get(start + 2)).desc)
                    || !isCall(code.get(start + 17), Opcodes.INVOKESTATIC, "java/lang/String", "format",
                        "(Ljava/lang/String;[Ljava/lang/Object;)Ljava/lang/String;")) continue;
            MethodInsnNode namespace = (MethodInsnNode) code.get(start + 10);
            MethodInsnNode path = (MethodInsnNode) code.get(start + 15);
            int local = ((VarInsnNode) code.get(start + 9)).var;
            if (local != ((VarInsnNode) code.get(start + 14)).var
                    || !namespace.owner.equals(arguments[0].getInternalName()) || !path.owner.equals(namespace.owner)
                    || !namespace.desc.equals("()Ljava/lang/String;") || !path.desc.equals(namespace.desc)
                    || !isResourceGetterPair(namespace.name, path.name)) continue;
            // A branch into the expression would invalidate a local substitution.
            for (AbstractInsnNode insn = code.get(start).getNext(); insn != code.get(start + 17); insn = insn.getNext()) {
                if (insn instanceof LabelNode || insn instanceof FrameNode) matches = false;
            }
            if (!matches) continue;
            InsnList fast = new InsnList();
            fast.add(new TypeInsnNode(Opcodes.NEW, "java/lang/StringBuilder"));
            fast.add(new InsnNode(Opcodes.DUP));
            fast.add(new LdcInsnNode("assets/"));
            fast.add(new MethodInsnNode(Opcodes.INVOKESPECIAL, "java/lang/StringBuilder", "<init>", "(Ljava/lang/String;)V", false));
            fast.add(new VarInsnNode(Opcodes.ALOAD, local));
            fast.add(new MethodInsnNode(Opcodes.INVOKEVIRTUAL, namespace.owner, namespace.name, namespace.desc, false));
            fast.add(new MethodInsnNode(Opcodes.INVOKEVIRTUAL, "java/lang/StringBuilder", "append",
                    "(Ljava/lang/String;)Ljava/lang/StringBuilder;", false));
            fast.add(new LdcInsnNode("/"));
            fast.add(new MethodInsnNode(Opcodes.INVOKEVIRTUAL, "java/lang/StringBuilder", "append",
                    "(Ljava/lang/String;)Ljava/lang/StringBuilder;", false));
            fast.add(new VarInsnNode(Opcodes.ALOAD, local));
            fast.add(new MethodInsnNode(Opcodes.INVOKEVIRTUAL, path.owner, path.name, path.desc, false));
            fast.add(new MethodInsnNode(Opcodes.INVOKEVIRTUAL, "java/lang/StringBuilder", "append",
                    "(Ljava/lang/String;)Ljava/lang/StringBuilder;", false));
            fast.add(new MethodInsnNode(Opcodes.INVOKEVIRTUAL, "java/lang/StringBuilder", "toString", "()Ljava/lang/String;", false));
            method.instructions.insertBefore(code.get(start), fast);
            for (int i = 0; i < shape.length; i++) method.instructions.remove(code.get(start + i));
            return true;
        }
        return false;
    }

    private static boolean isResourceGetterPair(String namespace, String path) {
        return (namespace.equals("func_110624_b") && path.equals("func_110623_a"))
                || (namespace.equals("getNamespace") && path.equals("getPath"))
                || (namespace.equals("getResourceDomain") && path.equals("getResourcePath"))
                || (namespace.equals("b") && path.equals("a"));
    }

    private static boolean hasOfflineGuard(MethodNode method) {
        for (AbstractInsnNode insn : method.instructions) {
            if (insn instanceof LdcInsnNode && OFFLINE.equals(((LdcInsnNode) insn).cst)) return true;
        }
        return false;
    }

    private static InsnList offlineBranch(LabelNode online) {
        InsnList code = new InsnList();
        code.add(new LdcInsnNode(OFFLINE));
        code.add(new MethodInsnNode(Opcodes.INVOKESTATIC, "java/lang/Boolean", "getBoolean", "(Ljava/lang/String;)Z", false));
        code.add(new JumpInsnNode(Opcodes.IFEQ, online));
        return code;
    }

    static FrameNode frame(Object[] locals, Object[] stack) {
        return new FrameNode(Opcodes.F_NEW, locals.length, locals, stack.length, stack);
    }

    private static boolean isCall(AbstractInsnNode insn, int opcode, String owner, String name, String desc) {
        if (!(insn instanceof MethodInsnNode)) return false;
        MethodInsnNode call = (MethodInsnNode) insn;
        return call.getOpcode() == opcode && call.owner.equals(owner) && call.name.equals(name) && call.desc.equals(desc);
    }
}
