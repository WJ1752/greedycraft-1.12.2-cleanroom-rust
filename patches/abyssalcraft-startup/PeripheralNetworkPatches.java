package greedycraft.abyssalcraft;

import java.util.HashSet;
import java.util.Set;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.*;

/** Optional supporter/version workers; gameplay initialization stays in the caller. */
final class PeripheralNetworkPatches {
    private static final String IMPORTANT = "org/cyclops/cyclopscore/tracking/ImportantUsers";
    private static final String VERSIONS = "org/cyclops/cyclopscore/tracking/Versions";
    private static final String SPECIAL = "de/ellpeck/actuallyadditions/mod/misc/special/ThreadSpecialFetcher";
    private static final String RENDER = "de/ellpeck/actuallyadditions/mod/misc/special/SpecialRenderInit";
    private static final String RESOURCES = "me/ichun/mods/ichunutil/common/thread/ThreadGetResources";
    private static final String ICHUN_PROXY = "me/ichun/mods/ichunutil/common/core/ProxyCommon";
    private static final String VERSION_PROXY = "xyz/tcreopargh/versioner/proxy/CommonProxy";
    private static final String SPAWNER = "gc112$startPeripheralWorker";

    private PeripheralNetworkPatches() {}

    static boolean handles(String dottedName) {
        return "org.cyclops.cyclopscore.tracking.ImportantUsers".equals(dottedName)
                || "org.cyclops.cyclopscore.tracking.Versions".equals(dottedName)
                || "org.cyclops.cyclopscore.tracking.Versions$1".equals(dottedName)
                || "de.ellpeck.actuallyadditions.mod.misc.special.ThreadSpecialFetcher".equals(dottedName)
                || "de.ellpeck.actuallyadditions.mod.misc.special.SpecialRenderInit".equals(dottedName)
                || "me.ichun.mods.ichunutil.common.thread.ThreadGetResources".equals(dottedName)
                || "me.ichun.mods.ichunutil.common.core.ProxyCommon".equals(dottedName)
                || "xyz.tcreopargh.versioner.proxy.CommonProxy".equals(dottedName)
                || "xyz.tcreopargh.versioner.proxy.CommonProxy$init$1".equals(dottedName);
    }

    static boolean patch(ClassNode type) {
        if (RENDER.equals(type.name)) {
            // Its constructor must still register the special-render event handler.
            return guardSpawner(type, "<init>", "()V", SPECIAL, true);
        }
        if (ICHUN_PROXY.equals(type.name)) {
            // OreDictionary.registerOre runs before this isolated worker creation.
            return guardSpawner(type, "init", "()V", RESOURCES, false);
        }
        if (VERSION_PROXY.equals(type.name)) {
            // Keep enableVersionChecking and the following UtilKt.saveVariables call.
            return guardSpawner(type, "init",
                    "(Lnet/minecraftforge/fml/common/event/FMLInitializationEvent;)V", "java/lang/Thread", false);
        }
        boolean important = IMPORTANT.equals(type.name);
        boolean versions = VERSIONS.equals(type.name);
        boolean worker = (VERSIONS + "$1").equals(type.name) || SPECIAL.equals(type.name)
                || RESOURCES.equals(type.name) || (VERSION_PROXY + "$init$1").equals(type.name);
        if (!important && !versions && !worker) return false;
        boolean changed = false;
        for (MethodNode method : type.methods) {
            if (!"()V".equals(method.desc)) continue;
            // EnergeticSheep delegates its version lookup to CyclopsCore's shared worker.
            if (((important || versions) && "checkAll".equals(method.name))
                    || (important && "lambda$checkAll$0".equals(method.name))
                    || (worker && "run".equals(method.name))) {
                changed |= SupporterListPlugin.skipOffline(type.name, method);
            }
        }
        return changed;
    }

    private static boolean guardSpawner(ClassNode type, String name, String desc, String worker, boolean selfStarting) {
        MethodNode source = null;
        for (MethodNode method : type.methods) {
            if (SPAWNER.equals(method.name)) return false;
            if (name.equals(method.name) && desc.equals(method.desc)) source = method;
        }
        if (source == null || !source.tryCatchBlocks.isEmpty()) return false;
        AbstractInsnNode first = null, last = null;
        Set<Integer> initialized = new HashSet<>();
        for (AbstractInsnNode insn : source.instructions) {
            if (first == null) {
                if (insn.getOpcode() != Opcodes.NEW || !worker.equals(((TypeInsnNode) insn).desc)) continue;
                first = insn;
            }
            // Only move a straight-line, self-contained expression, preserving caller frames.
            if (insn instanceof FrameNode || insn instanceof JumpInsnNode || insn instanceof TableSwitchInsnNode
                    || insn instanceof LookupSwitchInsnNode || insn instanceof IincInsnNode) return false;
            if (insn instanceof VarInsnNode) {
                VarInsnNode variable = (VarInsnNode) insn;
                if (variable.getOpcode() >= Opcodes.ISTORE && variable.getOpcode() <= Opcodes.ASTORE) {
                    initialized.add(variable.var);
                } else if (variable.getOpcode() < Opcodes.ILOAD || variable.getOpcode() > Opcodes.ALOAD
                        || !initialized.contains(variable.var)) return false;
            }
            if (!(insn instanceof MethodInsnNode)) continue;
            MethodInsnNode call = (MethodInsnNode) insn;
            if (!worker.equals(call.owner) || !"()V".equals(call.desc)
                    || call.getOpcode() != (selfStarting ? Opcodes.INVOKESPECIAL : Opcodes.INVOKEVIRTUAL)
                    || !(selfStarting ? "<init>" : "start").equals(call.name)) continue;
            last = insn;
            if (selfStarting) {
                do { last = last.getNext(); } while (last != null && last.getOpcode() < 0);
                if (last == null || last.getOpcode() != Opcodes.POP) return false;
            }
            break;
        }
        if (first == null || last == null) return false;
        MethodNode helper = new MethodNode(Opcodes.ACC_PRIVATE | Opcodes.ACC_STATIC | Opcodes.ACC_SYNTHETIC,
                SPAWNER, "()V", null, null);
        // Clone vendor instructions, including Kotlin's temporary locals, without caller debug labels.
        for (AbstractInsnNode insn = first; ; insn = insn.getNext()) {
            if (insn.getOpcode() >= 0) helper.instructions.add(insn.clone(null));
            if (insn == last) break;
        }
        helper.instructions.add(new InsnNode(Opcodes.RETURN));
        helper.maxLocals = source.maxLocals;
        helper.maxStack = source.maxStack;
        if (!SupporterListPlugin.skipOffline(type.name, helper)) return false;
        source.instructions.insertBefore(first, new MethodInsnNode(Opcodes.INVOKESTATIC, type.name, SPAWNER, "()V", false));
        // Retain the caller's labels and local-variable ranges; only these opcodes move.
        for (AbstractInsnNode insn = first; ; ) {
            AbstractInsnNode next = insn.getNext();
            if (insn.getOpcode() >= 0) source.instructions.remove(insn);
            if (insn == last) break;
            insn = next;
        }
        type.methods.add(helper);
        return true;
    }
}
