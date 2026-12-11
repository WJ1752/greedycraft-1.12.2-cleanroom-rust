import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.jar.JarFile;

import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.*;

/** Changes only NSSItem.json/toString; all mapping and equality code is retained. */
public final class PatchItemKeyText implements Opcodes {
    private static final String OWNER = "moze_intel/projecte/emc/json/NSSItem";
    private static final String HELPER = "moze_intel/projecte/emc/json/ItemKeyText";

    public static void main(String[] args) throws Exception {
        Path output = Paths.get(args[1]);
        try (JarFile jar = new JarFile(args[0])) {
            ClassNode type = JeiFoamPatchIO.read(jar, OWNER);
            if (type.version != V1_8) {
                throw new IllegalStateException("Expected Java 8 NSSItem");
            }
            for (String name : new String[] {"json", "toString"}) {
                MethodNode method = JeiFoamPatchIO.method(type, name, "()Ljava/lang/String;");
                JeiFoamPatchIO.call(method, "java/lang/String", "format");
                method.instructions.clear();
                method.tryCatchBlocks.clear();
                if (method.localVariables != null) method.localVariables.clear();
                method.instructions.add(new VarInsnNode(ALOAD, 0));
                method.instructions.add(new FieldInsnNode(GETFIELD, OWNER, "itemName", "Ljava/lang/String;"));
                method.instructions.add(new VarInsnNode(ALOAD, 0));
                method.instructions.add(new FieldInsnNode(GETFIELD, OWNER, "damage", "I"));
                method.instructions.add(new MethodInsnNode(INVOKESTATIC, HELPER,
                        name.equals("json") ? "json" : "display",
                        "(Ljava/lang/String;I)Ljava/lang/String;", false));
                method.instructions.add(new InsnNode(ARETURN));
            }
            JeiFoamPatchIO.write(type, output);
            // Test-only slices retain the actual original/transformed method instructions.
            writeSlice(JeiFoamPatchIO.read(jar, OWNER), output.resolve("test-before"));
            writeSlice(type, output.resolve("test-after"));
        }
    }

    private static void writeSlice(ClassNode type, Path output) throws Exception {
        type.interfaces.clear();
        type.signature = null;
        type.methods.removeIf(m -> !m.name.equals("<init>") && !m.name.equals("json") && !m.name.equals("toString"));
        type.fields.removeIf(f -> !f.name.equals("itemName") && !f.name.equals("damage"));
        ClassWriter writer = new ClassWriter(ClassWriter.COMPUTE_MAXS);
        type.accept(writer);
        Path file = output.resolve(OWNER + ".class");
        Files.createDirectories(file.getParent());
        Files.write(file, writer.toByteArray());
    }
}
