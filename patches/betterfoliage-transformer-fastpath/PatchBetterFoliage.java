import java.nio.file.*;
import java.util.jar.*;
import org.objectweb.asm.*;
import org.objectweb.asm.tree.*;

public final class PatchBetterFoliage implements Opcodes {
    static final String OWNER = "mods/octarinecore/metaprog/Transformer";
    static final String HELPER = "mods/octarinecore/metaprog/BetterFoliageFastPath";
    static final String FIELD = "gc112$fastTargets";
    static final String DESC = "L" + HELPER + ";";

    public static void main(String[] args) throws Exception {
        try (JarFile jar = new JarFile(args[0])) {
            ClassNode type = JeiFoamPatchIO.read(jar, OWNER);
            if (type.fields.stream().anyMatch(f -> f.name.equals(FIELD)))
                throw new IllegalStateException("Already patched; use a current unpatched baseline");
            type.fields.add(new FieldNode(ACC_PRIVATE | ACC_FINAL | ACC_SYNTHETIC, FIELD, DESC, null, null));
            MethodNode ctor = JeiFoamPatchIO.method(type, "<init>", "()V");
            InsnList init = new InsnList();
            init.add(new VarInsnNode(ALOAD, 0));
            init.add(new TypeInsnNode(NEW, HELPER));
            init.add(new InsnNode(DUP));
            init.add(new MethodInsnNode(INVOKESPECIAL, HELPER, "<init>", "()V", false));
            init.add(new FieldInsnNode(PUTFIELD, OWNER, FIELD, DESC));
            AbstractInsnNode returnNode = null;
            for (AbstractInsnNode node : ctor.instructions) if (node.getOpcode() == RETURN) returnNode = node;
            if (returnNode == null) throw new IllegalStateException("Constructor return missing");
            ctor.instructions.insertBefore(returnNode, init);
            MethodNode setter = JeiFoamPatchIO.method(type, "setMethodTransformers", "(Ljava/util/List;)V");
            for (AbstractInsnNode node : setter.instructions.toArray()) if (node.getOpcode() == RETURN) {
                InsnList invalid = new InsnList();
                invalid.add(new VarInsnNode(ALOAD, 0));
                invalid.add(new FieldInsnNode(GETFIELD, OWNER, FIELD, DESC));
                invalid.add(new MethodInsnNode(INVOKEVIRTUAL, HELPER, "invalidate", "()V", false));
                setter.instructions.insertBefore(node, invalid);
            }
            MethodNode method = JeiFoamPatchIO.method(type, "transform", "(Ljava/lang/String;Ljava/lang/String;[B)[B");
            InsnList head = new InsnList();
            head.add(new VarInsnNode(ALOAD, 0));
            head.add(new FieldInsnNode(GETFIELD, OWNER, FIELD, DESC));
            head.add(new VarInsnNode(ALOAD, 0));
            head.add(new FieldInsnNode(GETFIELD, OWNER, "methodTransformers", "Ljava/util/List;"));
            head.add(new VarInsnNode(ALOAD, 1));
            head.add(new VarInsnNode(ALOAD, 2));
            head.add(new VarInsnNode(ALOAD, 3));
            head.add(new MethodInsnNode(INVOKEVIRTUAL, HELPER, "canSkip",
                    "(Ljava/util/List;Ljava/lang/String;Ljava/lang/String;[B)Z", false));
            LabelNode slow = new LabelNode();
            head.add(new JumpInsnNode(IFEQ, slow));
            head.add(new VarInsnNode(ALOAD, 3));
            head.add(new InsnNode(ARETURN));
            head.add(slow);
            head.add(new FrameNode(F_SAME, 0, null, 0, null));
            method.instructions.insert(head);
            JeiFoamPatchIO.write(type, Paths.get(args[1]));
        }
    }
}
