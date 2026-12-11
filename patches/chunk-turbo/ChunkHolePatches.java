package io.github.barteks2x.chunkgenlimiter.coremod;

import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.*;

final class ChunkHolePatches implements Opcodes {
    private static final String HELPER = "io/github/barteks2x/chunkgenlimiter/coremod/ChunkTurboHelper";
    private static final String LOCK = "java/util/concurrent/locks/StampedLock";

    static boolean patch(ClassNode type, boolean provider, boolean global) {
        if (provider) return provider(type);
        if (global) return global(type);
        int hooks = 0;
        for (MethodNode m : type.methods) {
            if (!(m.name.equals("a") || m.name.equals("func_178474_a") || m.name.equals("processTask"))
                    || !(m.desc.equals("(Lbxl;)V") || m.desc.equals("(Lnet/minecraft/client/renderer/chunk/ChunkCompileTaskGenerator;)V"))) continue;
            boolean distance = false;
            for (AbstractInsnNode n : m.instructions.toArray()) {
                if (n instanceof LdcInsnNode && Double.valueOf(576).equals(((LdcInsnNode) n).cst)) distance = true;
                if (distance && n instanceof MethodInsnNode && ((MethodInsnNode) n).name.equals("unlock")) {
                    AbstractInsnNode next = n.getNext();
                    while (next != null && next.getOpcode() < 0) next = next.getNext();
                    if (next == null || next.getOpcode() != RETURN) continue;
                    InsnList hook = new InsnList();
                    hook.add(new VarInsnNode(ALOAD, 1));
                    hook.add(call("onMissingNeighborDeferred", "(Ljava/lang/Object;)V"));
                    m.instructions.insert(n, hook); hooks++; break;
                }
            }
        }
        if (hooks != 1) throw new IllegalStateException("Missing neighbor return not found");
        return true;
    }

    private static MethodInsnNode call(String name, String desc) {
        return new MethodInsnNode(INVOKESTATIC, HELPER, name, desc, false);
    }

    private static boolean provider(ClassNode type) {
        type.fields.add(new FieldNode(ACC_PRIVATE | ACC_FINAL, "gc112$chunkLock", "L" + LOCK + ";", null, null));
        int writes = 0, reads = 0;
        for (MethodNode m : type.methods) for (AbstractInsnNode n : m.instructions.toArray()) {
            if (m.name.equals("<init>") && n instanceof MethodInsnNode && n.getOpcode() == INVOKESPECIAL
                    && ((MethodInsnNode) n).owner.equals(type.superName) && ((MethodInsnNode) n).name.equals("<init>")) {
                InsnList init = new InsnList();
                init.add(new VarInsnNode(ALOAD, 0));
                init.add(new TypeInsnNode(NEW, LOCK)); init.add(new InsnNode(DUP));
                init.add(new MethodInsnNode(INVOKESPECIAL, LOCK, "<init>", "()V", false));
                init.add(new FieldInsnNode(PUTFIELD, type.name, "gc112$chunkLock", "L" + LOCK + ";"));
                m.instructions.insert(n, init);
            }
            if (!(n instanceof MethodInsnNode)) continue;
            MethodInsnNode c = (MethodInsnNode) n;
            if (!c.owner.startsWith("it/unimi/dsi/fastutil/longs/Long2Object")) continue;
            String action = c.name;
            if (!(action.equals("get") || action.equals("put") || action.equals("remove") || action.equals("containsKey"))
                    || !c.desc.startsWith("(J")) continue;
            InsnList arg = new InsnList(); arg.add(new VarInsnNode(ALOAD, 0));
            arg.add(new FieldInsnNode(GETFIELD, type.name, "gc112$chunkLock", "L" + LOCK + ";"));
            m.instructions.insertBefore(n, arg);
            String desc = "(Lit/unimi/dsi/fastutil/longs/Long2ObjectMap;" + c.desc.substring(1, c.desc.indexOf(')'))
                    + "L" + LOCK + ";" + c.desc.substring(c.desc.indexOf(')'));
            m.instructions.set(n, call("locked" + action, desc));
            if (action.equals("put") || action.equals("remove")) writes++; else reads++;
        }
        if (writes != 2 || reads < 1) throw new IllegalStateException("Unexpected provider map sites");
        return true;
    }

    private static boolean global(ClassNode type) {
        boolean notch = type.name.equals("buy");
        String rc = notch ? "bxr" : "net/minecraft/client/renderer/chunk/RenderChunk";
        int submits = 0, clears = 0, nearSubmits = 0, nearClears = 0;
        for (MethodNode m : type.methods) {
            boolean update = (m.name.equals("a") || m.name.equals("func_174967_a") || m.name.equals("updateChunks")) && m.desc.equals("(J)V");
            boolean terrain = (m.name.equals("a") || m.name.equals("func_174970_a") || m.name.equals("setupTerrain"))
                    && (m.desc.equals("(Lvg;DLbxy;IZ)V")
                        || m.desc.equals("(Lnet/minecraft/entity/Entity;DLnet/minecraft/client/renderer/culling/ICamera;IZ)V")
                        || m.desc.matches("\\(L[^;]+;DL[^;]+;IZ\\)V"));
            if (!update && !terrain) continue;
            if (update) {
                InsnList entry = new InsnList(); entry.add(new VarInsnNode(ALOAD, 0));
                entry.add(call("retryDeferredChunks", "(Ljava/lang/Object;)V")); m.instructions.insert(entry);
            }
            int local = m.maxLocals++;
            for (AbstractInsnNode n : m.instructions.toArray()) {
                if (!(n instanceof MethodInsnNode)) continue;
                MethodInsnNode c = (MethodInsnNode) n;
                if (c.owner.equals(rc) && (c.name.equals("m") || c.name.equals("func_188282_m") || c.name.equals("clearNeedsUpdate")) && c.desc.equals("()V")) {
                    m.instructions.set(n, new InsnNode(POP)); if (terrain) nearClears++; else clears++;
                } else if ((c.owner.equals("bxm") || c.owner.equals("net/minecraft/client/renderer/chunk/ChunkRenderDispatcher"))
                        && c.desc.equals("(L" + rc + ";)Z")
                        && (c.name.equals("a") || c.name.equals("b") || c.name.equals("func_178507_a") || c.name.equals("func_178505_b")
                            || c.name.equals("updateChunkLater") || c.name.equals("updateChunkNow"))) {
                    InsnList before = new InsnList(); before.add(new InsnNode(DUP));
                    before.add(new VarInsnNode(ASTORE, local)); before.add(new InsnNode(DUP));
                    before.add(new MethodInsnNode(INVOKEVIRTUAL, rc, notch ? "m" : "func_188282_m", "()V", false));
                    m.instructions.insertBefore(n, before);
                    InsnList after = new InsnList(); after.add(new VarInsnNode(ALOAD, local));
                    after.add(call("restoreSubmission", "(ZLjava/lang/Object;)Z")); m.instructions.insert(n, after); if (terrain) nearSubmits++; else submits++;
                }
            }
        }
        if (submits < 2 || clears < 1) throw new IllegalStateException("Unexpected updateChunks sites");
        if (nearSubmits != 1 || nearClears != 1) throw new IllegalStateException("Unexpected setupTerrain sites: " + nearSubmits + ", " + nearClears);
        return true;
    }
}
