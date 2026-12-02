import java.nio.file.Files;
import java.nio.file.Path;
import java.util.jar.JarFile;

import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.tree.*;
import org.objectweb.asm.tree.analysis.Analyzer;
import org.objectweb.asm.tree.analysis.BasicVerifier;

final class JeiFoamPatchIO {
    static ClassNode read(JarFile jar, String name) throws Exception {
        try (var input = jar.getInputStream(jar.getJarEntry(name + ".class"))) {
            ClassNode type = new ClassNode();
            new ClassReader(input).accept(type, 0);
            return type;
        }
    }

    static MethodNode method(ClassNode type, String name, String desc) {
        return type.methods.stream().filter(m -> m.name.equals(name) && m.desc.equals(desc))
                .findFirst().orElseThrow();
    }

    static MethodInsnNode call(MethodNode method, String owner, String name) {
        MethodInsnNode result = null;
        for (var insn : method.instructions) {
            if (insn instanceof MethodInsnNode call && call.owner.equals(owner) && call.name.equals(name)) {
                if (result != null) throw new IllegalArgumentException("Ambiguous call " + name);
                result = call;
            }
        }
        if (result == null) throw new IllegalArgumentException("Missing call " + name);
        return result;
    }

    static void write(ClassNode type, Path root) throws Exception {
        ClassWriter writer = new ClassWriter(ClassWriter.COMPUTE_MAXS);
        type.accept(writer);
        byte[] bytes = writer.toByteArray();
        ClassNode emitted = new ClassNode();
        new ClassReader(bytes).accept(emitted, 0);
        for (MethodNode method : emitted.methods) {
            new Analyzer<>(new BasicVerifier()).analyze(emitted.name, method);
        }
        Path file = root.resolve(type.name + ".class");
        Files.createDirectories(file.getParent());
        Files.write(file, bytes);
    }
}
