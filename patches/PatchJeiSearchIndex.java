import java.nio.file.Path;
import java.util.jar.JarFile;

import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.*;

public final class PatchJeiSearchIndex implements Opcodes {
    private static final String INTS = "it/unimi/dsi/fastutil/ints/IntList";

    public static void main(String[] args) throws Exception {
        try (JarFile jar = new JarFile(args[0])) {
            ClassNode node = JeiFoamPatchIO.read(jar, "mezz/jei/suffixtree/Node");
            MethodNode contains = JeiFoamPatchIO.method(node, "contains", "(I)Z");
            JeiFoamPatchIO.call(contains, INTS, "contains");
            // GeneralizedSuffixTree.put rejects decreasing indices. Each node appends
            // references in that same order, so only the last can match this insertion.
            contains.instructions.clear();
            contains.localVariables.clear();
            InsnList code = contains.instructions;
            LabelNode noMatch = new LabelNode();
            code.add(new VarInsnNode(ALOAD, 0));
            code.add(new FieldInsnNode(GETFIELD, node.name, "data", "L" + INTS + ";"));
            code.add(new MethodInsnNode(INVOKEINTERFACE, INTS, "size", "()I", true));
            code.add(new JumpInsnNode(IFEQ, noMatch));
            code.add(new VarInsnNode(ALOAD, 0));
            code.add(new FieldInsnNode(GETFIELD, node.name, "data", "L" + INTS + ";"));
            code.add(new InsnNode(DUP));
            code.add(new MethodInsnNode(INVOKEINTERFACE, INTS, "size", "()I", true));
            code.add(new InsnNode(ICONST_1));
            code.add(new InsnNode(ISUB));
            code.add(new MethodInsnNode(INVOKEINTERFACE, INTS, "getInt", "(I)I", true));
            code.add(new VarInsnNode(ILOAD, 1));
            code.add(new JumpInsnNode(IF_ICMPNE, noMatch));
            code.add(new InsnNode(ICONST_1));
            code.add(new InsnNode(IRETURN));
            code.add(noMatch);
            code.add(new FrameNode(F_SAME, 0, null, 0, null));
            code.add(new InsnNode(ICONST_0));
            code.add(new InsnNode(IRETURN));
            JeiFoamPatchIO.write(node, Path.of(args[1]));
        }
    }
}
