import java.nio.file.Path;
import java.util.jar.JarFile;

import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.*;

// Compile with JeiFoamPatchIO and ASM. Pass the original ProjectE 1.4.1 JAR and an output
// directory. Compile projecte-emc/EmcFractionMath.java against that JAR with --release 8
// into the same directory and update the JAR with the resulting four classes.
public final class PatchProjectEEmc implements Opcodes {
    private static final String PACKAGE = "moze_intel/projecte/emc/arithmetics/";
    private static final String HELPER = PACKAGE + "EmcFractionMath";
    private static final String FRACTION = "moze_intel/projecte/shaded/org/apache/commons/math3/fraction/BigFraction";
    private static final String F = "L" + FRACTION + ";";
    private static final String BIG_INT = "java/math/BigInteger";
    private static final String B = "L" + BIG_INT + ";";

    public static void main(String[] args) throws Exception {
        Path output = Path.of(args[1]);
        try (var jar = new JarFile(args[0])) {
            ClassNode fraction = JeiFoamPatchIO.read(jar, FRACTION);
            redirect(JeiFoamPatchIO.method(fraction, "<init>", "(" + B + B + ")V"), BIG_INT, "gcd", B, B);
            redirect(JeiFoamPatchIO.method(fraction, "reduce", "()" + F), BIG_INT, "gcd", B, B);
            JeiFoamPatchIO.write(fraction, output);

            ClassNode full = JeiFoamPatchIO.read(jar, PACKAGE + "FullBigFractionArithmetic");
            redirect(JeiFoamPatchIO.method(full, "mul", "(J" + F + ")" + F), FRACTION, "multiply", "J", F);
            redirect(JeiFoamPatchIO.method(full, "div", "(" + F + "J)" + F), FRACTION, "divide", "J", F);
            JeiFoamPatchIO.write(full, output);

            ClassNode hidden = JeiFoamPatchIO.read(jar, PACKAGE + "HiddenBigFractionArithmetic");
            MethodNode divide = JeiFoamPatchIO.method(hidden, "div", "(" + F + "J)" + F);
            MethodInsnNode checkedDivision = JeiFoamPatchIO.call(divide, full.name, "div");
            if (checkedDivision.getOpcode() != INVOKESPECIAL || !checkedDivision.desc.equals(divide.desc)) {
                throw new IllegalArgumentException("Unexpected HiddenBigFractionArithmetic.div delegate");
            }
            // Replace just the rounding stage after the parent's bounds and sentinel checks.
            while (checkedDivision.getNext() != null) divide.instructions.remove(checkedDivision.getNext());
            divide.localVariables.clear();
            divide.instructions.add(new MethodInsnNode(INVOKESTATIC, HELPER, "hiddenValue", "(" + F + ")" + F, false));
            divide.instructions.add(new InsnNode(ARETURN));
            JeiFoamPatchIO.write(hidden, output);
        }
    }

    private static void redirect(MethodNode method, String owner, String name, String arg, String result) {
        MethodInsnNode call = JeiFoamPatchIO.call(method, owner, name);
        if (call.getOpcode() != INVOKEVIRTUAL || !call.desc.equals("(" + arg + ")" + result)) {
            throw new IllegalArgumentException("Unexpected signature for " + owner + "." + name);
        }
        method.instructions.set(call, new MethodInsnNode(INVOKESTATIC, HELPER, name,
                "(L" + owner + ";" + arg + ")" + result, false));
    }
}
