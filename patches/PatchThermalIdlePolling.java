import java.nio.file.Path;
import java.util.jar.JarFile;

import org.objectweb.asm.Label;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.*;

// Compile with JeiFoamPatchIO and ASM 9.10.1 (asm, asm-tree, asm-analysis).
// Run with the original TE 5.5.7.1 JAR and an output directory. Update a copy of
// the JAR with: jar --update --file <copy.jar> --date=2020-01-01T00:00:00Z
//                 -C <output> cofh/thermalexpansion/block/machine/TileMachineBase.class
public final class PatchThermalIdlePolling implements Opcodes {
    private static final String MACHINE = "cofh/thermalexpansion/block/machine/TileMachineBase";
    private static final String MODE = "cofh/api/tileentity/IRedstoneControl$ControlMode";
    private static final String POLL = "gc112$isIdlePollDue";

    public static void main(String[] args) throws Exception {
        try (JarFile jar = new JarFile(args[0])) {
            ClassNode machine = JeiFoamPatchIO.read(jar, MACHINE);
            MethodNode update = JeiFoamPatchIO.method(machine, "func_73660_a", "()V");
            replaceIdleCheck(update, "timeCheck", 32);
            replaceIdleCheck(update, "timeCheckEighth", 4);
            machine.methods.add(idlePoll());
            JeiFoamPatchIO.write(machine, Path.of(args[1]));
        }
    }

    private static void replaceIdleCheck(MethodNode update, String original, int interval) {
        MethodInsnNode call = JeiFoamPatchIO.call(update, MACHINE, original);
        if (call.getOpcode() != INVOKEVIRTUAL || !call.desc.equals("()Z"))
            throw new IllegalStateException("Unexpected idle check: " + original);
        update.instructions.insertBefore(call, new IntInsnNode(BIPUSH, interval - 1));
        update.instructions.set(call, new MethodInsnNode(INVOKESPECIAL, MACHINE, POLL, "(I)Z", false));
    }

    private static MethodNode idlePoll() {
        // Both power-of-two intervals use the same phase: transfer still precedes
        // the recipe check on a transfer tick. Active processing keeps the original schedule.
        MethodNode method = new MethodNode(ACC_PRIVATE, POLL, "(I)Z", null, null);
        method.visitVarInsn(ALOAD, 0);
        method.visitFieldInsn(GETFIELD, MACHINE, "field_145850_b", "Lnet/minecraft/world/World;");
        method.visitMethodInsn(INVOKEVIRTUAL, "net/minecraft/world/World", "func_82737_E", "()J", false);
        method.visitInsn(L2I);
        // Redstone-controlled machines may be deliberately pulsed for a single world tick.
        Label checkClock = new Label();
        method.visitVarInsn(ALOAD, 0);
        method.visitFieldInsn(GETFIELD, MACHINE, "rsMode", "L" + MODE + ";");
        method.visitFieldInsn(GETSTATIC, MODE, "DISABLED", "L" + MODE + ";");
        method.visitJumpInsn(IF_ACMPNE, checkClock);
        method.visitVarInsn(ALOAD, 0);
        method.visitFieldInsn(GETFIELD, MACHINE, "field_174879_c", "Lnet/minecraft/util/math/BlockPos;");
        method.visitMethodInsn(INVOKEVIRTUAL, "net/minecraft/util/math/BlockPos", "hashCode", "()I", false);
        method.visitMethodInsn(INVOKESTATIC, "it/unimi/dsi/fastutil/HashCommon", "mix", "(I)I", false);
        method.visitInsn(IADD);
        method.visitLabel(checkClock);
        method.visitFrame(F_SAME1, 0, null, 1, new Object[] {INTEGER});
        method.visitVarInsn(ILOAD, 1);
        method.visitInsn(IAND);
        Label notDue = new Label();
        method.visitJumpInsn(IFNE, notDue);
        method.visitInsn(ICONST_1);
        method.visitInsn(IRETURN);
        method.visitLabel(notDue);
        method.visitFrame(F_SAME, 0, null, 0, null);
        method.visitInsn(ICONST_0);
        method.visitInsn(IRETURN);
        return method;
    }
}
