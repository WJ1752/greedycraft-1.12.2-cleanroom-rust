package greedycraft.resourcefastpath;

import net.minecraft.launchwrapper.IClassTransformer;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.*;

/** Leaves pack rebuilding and Minecraft/Forge selective-reload bookkeeping intact. */
public final class PreinitReloadTransformer implements IClassTransformer, Opcodes {
    private static final String GATE = "greedycraft/resourcefastpath/PreinitReloadGate";
    private static final String BRIDGE = "gc112$notifyIfNeeded";
    @Override public byte[] transform(String name, String transformedName, byte[] bytes) {
        if (bytes == null) return null;
        String target = transformedName == null ? name : transformedName;
        if (!"net.minecraft.client.resources.SimpleReloadableResourceManager".equals(target)
                && !"cev".equals(target)) return bytes;
        ClassReader reader = new ClassReader(bytes);
        ClassNode type = new ClassNode();
        reader.accept(type, ClassReader.EXPAND_FRAMES);
        for (MethodNode method : type.methods) if (method.name.equals(BRIDGE)) return bytes;
        MethodNode reload = null;
        MethodInsnNode notify = null;
        for (MethodNode method : type.methods) {
            if (!method.desc.equals("(Ljava/util/List;)V")
                    || (method.access & (ACC_STATIC | ACC_ABSTRACT | ACC_NATIVE)) != 0
                    || !(method.name.equals("a") || method.name.equals("func_110541_a")
                        || method.name.equals("reloadResources"))) continue;
            for (AbstractInsnNode insn : method.instructions) {
                if (!(insn instanceof MethodInsnNode)) continue;
                MethodInsnNode call = (MethodInsnNode) insn;
                if (call.owner.equals(type.name) && call.desc.equals("()V")
                        && (call.name.equals("c") || call.name.equals("func_110544_b")
                            || call.name.equals("notifyReloadListeners"))) {
                    if (notify != null) return bytes; // unknown shape: fail open
                    reload = method;
                    notify = call;
                }
            }
        }
        if (notify == null) return bytes;
        MethodNode bridge = new MethodNode(ACC_PRIVATE | ACC_SYNTHETIC, BRIDGE,
                "(Ljava/util/List;)V", null, null);
        LabelNode end = new LabelNode();
        bridge.instructions.add(new VarInsnNode(ALOAD, 0));
        bridge.instructions.add(new VarInsnNode(ALOAD, 1));
        bridge.instructions.add(new MethodInsnNode(INVOKESTATIC, GATE, "skip",
                "(Ljava/lang/Object;Ljava/util/List;)Z", false));
        bridge.instructions.add(new JumpInsnNode(IFNE, end));
        bridge.instructions.add(new VarInsnNode(ALOAD, 0));
        bridge.instructions.add(new MethodInsnNode(notify.getOpcode(), type.name,
                notify.name, notify.desc, notify.itf));
        bridge.instructions.add(end);
        bridge.instructions.add(new FrameNode(F_NEW, 2,
                new Object[] {type.name, "java/util/List"}, 0, null));
        bridge.instructions.add(new InsnNode(RETURN));
        reload.instructions.insertBefore(notify, new VarInsnNode(ALOAD, 1));
        notify.name = BRIDGE;
        notify.desc = bridge.desc;
        for (AbstractInsnNode insn : reload.instructions.toArray()) {
            if (insn instanceof FrameNode) {
                FrameNode frame = (FrameNode) insn;
                while (frame.local.size() < 2) frame.local.add(TOP);
                frame.local.set(1, "java/util/List");
            }
            if (insn.getOpcode() != RETURN) continue;
            InsnList complete = new InsnList();
            complete.add(new VarInsnNode(ALOAD, 0));
            complete.add(new VarInsnNode(ALOAD, 1));
            complete.add(new MethodInsnNode(INVOKESTATIC, GATE, "completed",
                    "(Ljava/lang/Object;Ljava/util/List;)V", false));
            reload.instructions.insertBefore(insn, complete);
        }
        type.methods.add(bridge);
        ClassWriter writer = new ClassWriter(reader, ClassWriter.COMPUTE_MAXS);
        type.accept(writer);
        return writer.toByteArray();
    }
}
