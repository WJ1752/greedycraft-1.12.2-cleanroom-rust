import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.jar.JarFile;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.*;
import org.objectweb.asm.tree.analysis.Analyzer;
import org.objectweb.asm.tree.analysis.BasicVerifier;

/** Add a format guard without changing GeckoLib's animation deserializer. */
public final class PatchGeckoAnimations implements Opcodes {
    static final String JSON = "software/bernie/geckolib3/util/json/JsonAnimationUtils";
    static final String OBJECT = "com/google/gson/JsonObject";

    public static void main(String[] args) throws Exception {
        Path output = Paths.get(args[1]);
        try (JarFile jar = new JarFile(args[0])) {
            ClassNode type = JeiFoamPatchIO.read(jar, JSON);
            if (type.version != V1_8) throw new AssertionError("Expected Java 8 input");
            MethodNode method = JeiFoamPatchIO.method(type, "getAnimations",
                    "(L" + OBJECT + ";)Ljava/util/Set;");
            JeiFoamPatchIO.call(method, OBJECT, "getAsJsonObject");
            JeiFoamPatchIO.call(method, JSON, "getObjectListAsArray");
            boolean guarded = false;
            for (AbstractInsnNode instruction : method.instructions) {
                if (instruction instanceof MethodInsnNode) {
                    MethodInsnNode call = (MethodInsnNode) instruction;
                    if (call.owner.equals("java/util/Collections") && call.name.equals("emptySet")) guarded = true;
                }
            }
            if (guarded) {
                // Preserve the exact class bytes, including the original constant pool.
                JeiFoamPatchIO.call(method, OBJECT, "get");
                Path file = output.resolve(JSON + ".class");
                Files.createDirectories(file.getParent());
                try (java.io.InputStream input = jar.getInputStream(jar.getJarEntry(JSON + ".class"))) {
                    Files.copy(input, file, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
                }
            } else {
                InsnList guard = new InsnList();
                LabelNode skip = new LabelNode();
                LabelNode original = new LabelNode();
                guard.add(new VarInsnNode(ALOAD, 0));
                guard.add(new JumpInsnNode(IFNULL, skip));
                guard.add(new VarInsnNode(ALOAD, 0));
                guard.add(new LdcInsnNode("animations"));
                guard.add(new MethodInsnNode(INVOKEVIRTUAL, OBJECT, "get",
                        "(Ljava/lang/String;)Lcom/google/gson/JsonElement;", false));
                guard.add(new TypeInsnNode(INSTANCEOF, OBJECT));
                guard.add(new JumpInsnNode(IFNE, original));
                guard.add(skip);
                guard.add(new FrameNode(F_SAME, 0, null, 0, null));
                guard.add(new MethodInsnNode(INVOKESTATIC, "java/util/Collections", "emptySet",
                        "()Ljava/util/Set;", false));
                guard.add(new InsnNode(ARETURN));
                guard.add(original);
                guard.add(new FrameNode(F_SAME, 0, null, 0, null));
                method.instructions.insert(guard);
                JeiFoamPatchIO.write(type, output);
            }
        }
        ClassReader emitted = new ClassReader(Files.readAllBytes(output.resolve(JSON + ".class")));
        if (emitted.readUnsignedShort(6) != V1_8) throw new AssertionError("Expected Java 8 output");
        ClassNode verified = new ClassNode();
        emitted.accept(verified, 0);
        for (MethodNode method : verified.methods) new Analyzer<>(new BasicVerifier()).analyze(verified.name, method);
        System.out.println("Animation format guard and BasicVerifier: PASS, runtime class major 52");
    }
}
