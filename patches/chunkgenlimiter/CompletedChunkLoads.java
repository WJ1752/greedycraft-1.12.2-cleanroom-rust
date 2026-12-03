package io.github.barteks2x.chunkgenlimiter.coremod;

import java.util.Iterator;

import org.apache.logging.log4j.LogManager;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.JumpInsnNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.tree.VarInsnNode;

public final class CompletedChunkLoads extends MethodNode implements Opcodes {
    private static final String ENTRY = "net/minecraft/server/management/PlayerChunkMapEntry";
    private static final String SELF = "io/github/barteks2x/chunkgenlimiter/coremod/CompletedChunkLoads";
    private final MethodVisitor downstream;

    private CompletedChunkLoads(MethodVisitor downstream) {
        super(Opcodes.ASM5);
        this.downstream = downstream;
    }

    public static MethodVisitor wrap(MethodVisitor downstream) {
        return new CompletedChunkLoads(downstream);
    }

    @Override
    public void visitEnd() {
        for (AbstractInsnNode insn : instructions) {
            if (!(insn instanceof MethodInsnNode)) continue;
            MethodInsnNode call = (MethodInsnNode) insn;
            if (!call.owner.equals(ENTRY) || !call.name.equals("func_187266_f")
                    || !call.desc.equals("()Lnet/minecraft/world/chunk/Chunk;")) continue;
            // Only touch the original Iterator.next / entry.getChunk / IFNONNULL guard.
            AbstractInsnNode entryLoad = previous(call);
            AbstractInsnNode entryStore = previous(entryLoad);
            AbstractInsnNode cast = previous(entryStore);
            AbstractInsnNode next = previous(cast);
            AbstractInsnNode iteratorLoad = previous(next);
            AbstractInsnNode branch = call.getNext();
            if (opcode(entryLoad) != ALOAD || opcode(entryStore) != ASTORE
                    || ((VarInsnNode) entryLoad).var != ((VarInsnNode) entryStore).var
                    || opcode(cast) != CHECKCAST || !(next instanceof MethodInsnNode)
                    || !((MethodInsnNode) next).owner.equals("java/util/Iterator")
                    || !((MethodInsnNode) next).name.equals("next")
                    || opcode(iteratorLoad) != ALOAD || opcode(branch) != IFNONNULL) continue;

            instructions.insertBefore(branch, new VarInsnNode(ALOAD, ((VarInsnNode) iteratorLoad).var));
            instructions.insertBefore(branch, new MethodInsnNode(INVOKESTATIC, SELF, "removeIfLoaded",
                    "(Ljava/lang/Object;Ljava/util/Iterator;)Z", false));
            ((JumpInsnNode) branch).setOpcode(IFNE);
            LogManager.getLogger("ChunkGenLimitTransformer").info("Pruning completed async chunk loads");
            accept(downstream);
            return;
        }
        LogManager.getLogger("ChunkGenLimitTransformer").warn("Unrecognized chunk generation queue guard");
        accept(downstream);
    }

    private static AbstractInsnNode previous(AbstractInsnNode insn) {
        if (insn == null) return null;
        do {
            insn = insn.getPrevious();
        } while (insn != null && insn.getOpcode() < 0);
        return insn;
    }

    private static int opcode(AbstractInsnNode insn) {
        return insn == null ? -1 : insn.getOpcode();
    }

    public static boolean removeIfLoaded(Object chunk, Iterator<?> missingChunks) {
        if (chunk == null) return false;
        // The separate send queue still owns population checks, packets and watch events.
        missingChunks.remove();
        return true;
    }
}
