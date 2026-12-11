import java.nio.file.Files;
import java.nio.file.Path;
import java.util.jar.JarFile;
import org.objectweb.asm.*;
import org.objectweb.asm.tree.*;

/** Execute the actual original and patched postInit/get bytecode with a fixture state stream. */
public final class ExtractStartup implements Opcodes {
    public static void main(String[] args) throws Exception {
        for (int version = 0; version < 2; version++) {
            try (JarFile jar = new JarFile(args[version])) {
                ClassNode type = JeiFoamPatchIO.read(jar, PatchDsurroundStartup.TYPE);
                type.superName = "java/lang/Object";
                type.interfaces.clear();
                type.signature = null;
                type.fields.removeIf(field -> !field.name.equals("registry") && !field.name.equals("blockStates"));
                type.methods.removeIf(method -> !method.name.equals("postInit") && !method.name.equals("get"));
                type.fields.add(new FieldNode(ACC_PUBLIC, "states", "Ljava/util/List;", null, null));
                MethodNode source = new MethodNode(ACC_PRIVATE, "getBlockStates", "()Ljava/util/stream/Stream;", null, null);
                source.visitCode();
                source.visitVarInsn(ALOAD, 0);
                source.visitFieldInsn(GETFIELD, type.name, "states", "Ljava/util/List;");
                source.visitMethodInsn(INVOKESTATIC, "StartupTest", "states", "(Ljava/util/List;)Ljava/util/stream/Stream;", false);
                source.visitInsn(ARETURN);
                source.visitMaxs(1, 1);
                type.methods.add(source);
                MethodNode constructor = new MethodNode(ACC_PUBLIC, "<init>", "(Ljava/util/Map;Ljava/util/List;)V", null, null);
                constructor.visitCode();
                constructor.visitVarInsn(ALOAD, 0);
                constructor.visitMethodInsn(INVOKESPECIAL, "java/lang/Object", "<init>", "()V", false);
                constructor.visitVarInsn(ALOAD, 0);
                constructor.visitVarInsn(ALOAD, 1);
                constructor.visitFieldInsn(PUTFIELD, type.name, "registry", "Ljava/util/Map;");
                constructor.visitVarInsn(ALOAD, 0);
                constructor.visitVarInsn(ALOAD, 2);
                constructor.visitFieldInsn(PUTFIELD, type.name, "states", "Ljava/util/List;");
                constructor.visitInsn(RETURN);
                constructor.visitMaxs(2, 3);
                type.methods.add(constructor);
                Path root = Path.of(args[2]).resolve(version == 0 ? "before" : "after");
                JeiFoamPatchIO.write(type, root);
                try (var entries = Files.walk(root)) {
                    entries.filter(Files::isRegularFile).forEach(path -> {
                        try {
                            Path destination = Path.of(args[2]).resolve("runtime-" + (root.endsWith("before") ? "before" : "after"))
                                    .resolve(root.relativize(path));
                            Files.createDirectories(destination.getParent());
                            Files.copy(path, destination, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
                        } catch (Exception error) { throw new RuntimeException(error); }
                    });
                }
            }
        }
        System.out.println("PASS actual postInit/get extraction; only state stream source and constructor stubbed");
    }
}
