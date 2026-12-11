package io.github.barteks2x.chunkgenlimiter.coremod;

import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.FieldInsnNode;
import org.objectweb.asm.tree.InsnList;
import org.objectweb.asm.tree.InsnNode;
import org.objectweb.asm.tree.IntInsnNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.tree.VarInsnNode;
import java.util.ArrayList;
import java.util.List;

public final class ChunkTurboTransformer implements Opcodes {
    private static final String HELPER =
            "io/github/barteks2x/chunkgenlimiter/coremod/ChunkTurboHelper";
    private static final String SERVER = "net.minecraft.server.management.PlayerChunkMap";
    private static final String CLIENT = "net.minecraft.client.renderer.chunk.ChunkRenderDispatcher";

    private ChunkTurboTransformer() {
    }

    public static byte[] transform(String name, String transformedName, byte[] basicClass) {
        if (basicClass == null) return null;
        boolean server = target(name, transformedName, "ou", SERVER);
        boolean client = target(name, transformedName, "bxm", CLIENT);
        boolean provider = target(name, transformedName, "brx", "net.minecraft.client.multiplayer.ChunkProviderClient");
        boolean global = target(name, transformedName, "buy", "net.minecraft.client.renderer.RenderGlobal");
        boolean worker = target(name, transformedName, "bxn", "net.minecraft.client.renderer.chunk.ChunkRenderWorker");
        if (!server && !client && !provider && !global && !worker) return basicClass;

        ClassReader reader = new ClassReader(basicClass);
        ClassNode type = new ClassNode(ASM9);
        reader.accept(type, 0);
        for (MethodNode m : type.methods) for (AbstractInsnNode n : m.instructions.toArray())
            if (n instanceof MethodInsnNode && HELPER.equals(((MethodInsnNode) n).owner)) return basicClass;
        boolean changed = server ? patchServer(type) : client ? patchClient(type)
                : ChunkHolePatches.patch(type, provider, global);
        if (!changed) return basicClass;

        ClassWriter writer = new ClassWriter(reader, ClassWriter.COMPUTE_MAXS);
        type.accept(writer);
        return writer.toByteArray();
    }

    private static boolean target(String name, String transformed, String notch, String srg) {
        return notch.equals(name) || notch.equals(transformed) || srg.equals(name) || srg.equals(transformed);
    }

    private static boolean patchServer(ClassNode type) {
        int patched = 0;
        for (MethodNode method : type.methods) {
            if (!("c".equals(method.name) || "func_72693_b".equals(method.name))
                    || !"()V".equals(method.desc)) continue;
            for (AbstractInsnNode insn = method.instructions.getFirst(); insn != null; insn = insn.getNext()) {
                if (insn instanceof IntInsnNode && insn.getOpcode() == BIPUSH
                        && ((IntInsnNode) insn).operand == 81) {
                    method.instructions.set(insn, new MethodInsnNode(INVOKESTATIC, HELPER,
                            "chunkSendCap", "()I", false));
                    patched++;
                }
            }
        }
        return patched == 1;
    }

    private static boolean patchClient(ClassNode type) {
        List<ConstructorPlan> plans = new ArrayList<ConstructorPlan>();
        for (MethodNode method : type.methods) {
            if (!"<init>".equals(method.name)
                    || !("()V".equals(method.desc) || "(I)V".equals(method.desc))) continue;
            int processorCall = -1;
            int workerLocal = -1;
            int position = 0;
            for (AbstractInsnNode insn = method.instructions.getFirst(); insn != null; insn = insn.getNext(), position++) {
                if (insn instanceof MethodInsnNode) {
                    MethodInsnNode call = (MethodInsnNode) insn;
                    if ("java/lang/Runtime".equals(call.owner)
                            && "availableProcessors".equals(call.name) && "()I".equals(call.desc)) {
                        processorCall = position;
                    }
                } else if (processorCall >= 0 && insn instanceof VarInsnNode
                        && insn.getOpcode() == ISTORE) {
                    workerLocal = ((VarInsnNode) insn).var;
                    break;
                }
            }
            if (processorCall < 0) continue;
            if (workerLocal < 0) return false;

            AbstractInsnNode store = method.instructions.getFirst();
            for (int i = 0; i <= processorCall; i++) store = store.getNext();
            while (store != null && !(store instanceof VarInsnNode && store.getOpcode() == ISTORE
                    && ((VarInsnNode) store).var == workerLocal)) store = store.getNext();
            if (store == null) throw new IllegalStateException("Lost worker-count local in " + method.desc);
            int buildersPatched = 0;
            for (AbstractInsnNode insn = method.instructions.getFirst(); insn != null; insn = insn.getNext()) {
                if (!(insn instanceof FieldInsnNode) || insn.getOpcode() != PUTFIELD) continue;
                FieldInsnNode field = (FieldInsnNode) insn;
                if (!type.name.equals(field.owner) || !("c".equals(field.name)
                        || "field_188249_c".equals(field.name)) || !"I".equals(field.desc)) continue;
                buildersPatched++;
            }
            if (buildersPatched == 0) return false;
            plans.add(new ConstructorPlan(method, store, workerLocal));
        }
        if (plans.isEmpty()) return false;
        for (ConstructorPlan plan : plans) {
            MethodNode method = plan.method;
            InsnList worker = new InsnList();
            worker.add(new InsnNode(POP));
            worker.add(new MethodInsnNode(INVOKESTATIC, HELPER, "computeWorkerCount", "()I", false));
            method.instructions.insertBefore(plan.workerStore, worker);
            int requestedLocal = method.maxLocals++;
            for (AbstractInsnNode insn = method.instructions.getFirst(); insn != null; insn = insn.getNext()) {
                if (!(insn instanceof FieldInsnNode) || insn.getOpcode() != PUTFIELD) continue;
                FieldInsnNode field = (FieldInsnNode) insn;
                if (!type.name.equals(field.owner) || !("c".equals(field.name)
                        || "field_188249_c".equals(field.name)) || !"I".equals(field.desc)) continue;
                InsnList builder = new InsnList();
                builder.add(new VarInsnNode(ISTORE, requestedLocal));
                builder.add(new VarInsnNode(ILOAD, requestedLocal));
                builder.add(new VarInsnNode(ILOAD, plan.workerLocal));
                builder.add(new MethodInsnNode(INVOKESTATIC, HELPER, "computeBuilderCount", "(II)I", false));
                method.instructions.insertBefore(insn, builder);
            }
        }
        return true;
    }

    private static final class ConstructorPlan {
        final MethodNode method;
        final AbstractInsnNode workerStore;
        final int workerLocal;

        ConstructorPlan(MethodNode method, AbstractInsnNode workerStore, int workerLocal) {
            this.method = method;
            this.workerStore = workerStore;
            this.workerLocal = workerLocal;
        }
    }
}
