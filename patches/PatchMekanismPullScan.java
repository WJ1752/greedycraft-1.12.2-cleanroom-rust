import java.nio.file.Path;
import java.util.jar.JarFile;

import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.*;

// Compile with JeiFoamPatchIO and the pack's ASM 9 libraries. Pass the original
// Mekanism 9.8.3.390 JAR and a classes directory; update the JAR with the two emitted classes.
public final class PatchMekanismPullScan implements Opcodes {
    private static final String TILES = "mekanism/common/tile/transmitter/";

    public static void main(String[] args) throws Exception {
        try (var jar = new JarFile(args[0])) {
            patch(jar, Path.of(args[1]), "TileEntityMechanicalPipe", "PipeUtils");
            patch(jar, Path.of(args[1]), "TileEntityPressurizedTube", "GasUtils");
        }
    }

    private static void patch(JarFile jar, Path out, String tile, String utility) throws Exception {
        ClassNode type = JeiFoamPatchIO.read(jar, TILES + tile);
        MethodNode tick = JeiFoamPatchIO.method(type, "func_73660_a", "()V");
        MethodInsnNode share = JeiFoamPatchIO.call(tick, type.name, "updateShare");
        MethodInsnNode discover = JeiFoamPatchIO.call(tick, "mekanism/common/util/" + utility, "getConnectedAcceptors");
        MethodInsnNode pulls = JeiFoamPatchIO.call(tick, type.name, "getConnections");
        MethodInsnNode iterate = JeiFoamPatchIO.call(tick, "java/util/List", "iterator");
        MethodInsnNode hasNext = JeiFoamPatchIO.call(tick, "java/util/Iterator", "hasNext");
        AbstractInsnNode mode = previousOp(pulls);
        AbstractInsnNode receiver = previousOp(mode);
        if (!(mode instanceof FieldInsnNode field && field.getOpcode() == GETSTATIC && field.name.equals("PULL"))
                || !(receiver instanceof VarInsnNode load && load.getOpcode() == ALOAD && load.var == 0)
                || !(previousOp(receiver) instanceof VarInsnNode array && array.getOpcode() == ASTORE && array.var == 1)
                || previousOp(array) != discover || previousOp(iterate) != pulls
                || !(hasNext.getNext() instanceof JumpInsnNode exit && exit.getOpcode() == IFEQ)) {
            throw new IllegalArgumentException("Unexpected pull loop in " + tile);
        }

        // Keep normal per-tick accounting and use Mekanism's PULL list in its original order.
        // Slot 2 is reused for its iterator immediately afterwards. No state survives the tick.
        InsnList check = new InsnList();
        for (AbstractInsnNode op : new AbstractInsnNode[]{receiver, mode, pulls}) {
            tick.instructions.remove(op);
            check.add(op);
        }
        check.add(new VarInsnNode(ASTORE, 2));
        check.add(new VarInsnNode(ALOAD, 2));
        check.add(new MethodInsnNode(INVOKEINTERFACE, "java/util/List", "isEmpty", "()Z", true));
        check.add(new JumpInsnNode(IFNE, exit.label));
        tick.instructions.insert(share, check);
        tick.instructions.insertBefore(iterate, new VarInsnNode(ALOAD, 2));
        JeiFoamPatchIO.write(type, out);
    }

    private static AbstractInsnNode previousOp(AbstractInsnNode op) {
        do { op = op.getPrevious(); } while (op != null && op.getOpcode() < 0);
        return op;
    }
}
