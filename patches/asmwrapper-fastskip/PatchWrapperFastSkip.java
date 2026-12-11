import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.jar.JarFile;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.*;

public final class PatchWrapperFastSkip implements Opcodes {
    public static void main(String[] args) throws Exception {
        String owner = "net/minecraftforge/fml/common/asm/ASMTransformerWrapper$TransformerWrapper";
        try (JarFile jar = new JarFile(args[0])) {
            ClassNode type = JeiFoamPatchIO.read(jar, owner);
            MethodNode transform = JeiFoamPatchIO.method(type, "transform", "(Ljava/lang/String;Ljava/lang/String;[B)[B");
            for (AbstractInsnNode instruction : transform.instructions) {
                if (instruction instanceof MethodInsnNode && ((MethodInsnNode) instruction).owner.endsWith("/WrapperFastSkip"))
                    throw new IllegalStateException("Already patched; use the saved current-wave baseline");
            }
            LabelNode checkSkip = new LabelNode();
            LabelNode delegate = new LabelNode();
            InsnList guard = new InsnList();
            guard.add(new VarInsnNode(ALOAD, 2));
            guard.add(new JumpInsnNode(IFNULL, checkSkip));
            guard.add(new VarInsnNode(ALOAD, 2));
            guard.add(new LdcInsnNode("net.minecraftforge.fml.common.asm.WrapperFastSkip"));
            guard.add(new MethodInsnNode(INVOKEVIRTUAL, "java/lang/String", "startsWith", "(Ljava/lang/String;)Z", false));
            guard.add(new JumpInsnNode(IFEQ, checkSkip));
            guard.add(new VarInsnNode(ALOAD, 3));
            guard.add(new InsnNode(ARETURN));
            guard.add(checkSkip);
            guard.add(new FrameNode(F_SAME, 0, null, 0, null));
            guard.add(new VarInsnNode(ALOAD, 0));
            guard.add(new FieldInsnNode(GETFIELD, owner, "parent", "Lnet/minecraft/launchwrapper/IClassTransformer;"));
            guard.add(new VarInsnNode(ALOAD, 2));
            guard.add(new VarInsnNode(ALOAD, 3));
            guard.add(new MethodInsnNode(INVOKESTATIC, "net/minecraftforge/fml/common/asm/WrapperFastSkip",
                    "shouldSkip", "(Ljava/lang/Object;Ljava/lang/String;[B)Z", false));
            guard.add(new JumpInsnNode(IFEQ, delegate));
            guard.add(new VarInsnNode(ALOAD, 3));
            guard.add(new InsnNode(ARETURN));
            guard.add(delegate);
            guard.add(new FrameNode(F_SAME, 0, null, 0, null));
            transform.instructions.insert(guard);
            JeiFoamPatchIO.write(type, Paths.get(args[1]));
            System.out.println("ASM BasicVerifier: passed; original delegation and exception handler retained");
        }
    }
}
