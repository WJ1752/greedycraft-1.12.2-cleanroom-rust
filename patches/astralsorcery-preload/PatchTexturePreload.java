import java.util.jar.JarFile;
import org.objectweb.asm.*;
import org.objectweb.asm.tree.*;

/** Retain mandatory textures, SpriteLibrary and every original texture/reload method. */
public final class PatchTexturePreload implements Opcodes {
    static final String TYPE = "hellfirepvp/astralsorcery/client/util/TexturePreloader";
    public static void main(String[] args) throws Exception {
        try (JarFile jar = new JarFile(args[0])) {
            ClassNode type = JeiFoamPatchIO.read(jar, TYPE);
            if (type.version != V1_8) throw new IllegalStateException("Expected Java 8 texture preloader");
            MethodNode routine = JeiFoamPatchIO.method(type, "doPreloadRoutine", "()V");
            MethodInsnNode optional = JeiFoamPatchIO.call(routine, TYPE, "preloadTextures");
            JeiFoamPatchIO.call(routine, TYPE, "preloadMandatoryTextures");
            JeiFoamPatchIO.call(routine, "hellfirepvp/astralsorcery/client/util/SpriteLibrary", "init");
            optional.name = "gc112$preloadOptionalTextures";
            MethodNode gate = new MethodNode(ACC_PRIVATE | ACC_STATIC, optional.name, "()V", null, null);
            gate.visitCode();
            gate.visitLdcInsn("gc112.astral.eagerPreload");
            gate.visitMethodInsn(INVOKESTATIC, "java/lang/Boolean", "getBoolean", "(Ljava/lang/String;)Z", false);
            Label done = new Label();
            gate.visitJumpInsn(IFEQ, done);
            gate.visitMethodInsn(INVOKESTATIC, TYPE, "preloadTextures", "()V", false);
            gate.visitLabel(done);
            gate.visitFrame(F_SAME, 0, null, 0, null);
            gate.visitInsn(RETURN);
            gate.visitMaxs(1, 0);
            type.methods.add(gate);
            // Preserve all original constant-pool indices and untouched method bytes.
            byte[] original;
            try (var input = jar.getInputStream(jar.getJarEntry(TYPE + ".class"))) { original = input.readAllBytes(); }
            ClassReader reader = new ClassReader(original);
            ClassWriter writer = new ClassWriter(reader, ClassWriter.COMPUTE_MAXS);
            reader.accept(new ClassVisitor(ASM9, writer) {
                @Override public MethodVisitor visitMethod(int access, String name, String desc, String sig, String[] errors) {
                    if (name.equals("doPreloadRoutine") && desc.equals("()V")) { routine.accept(cv); return null; }
                    return super.visitMethod(access, name, desc, sig, errors);
                }
                @Override public void visitEnd() { gate.accept(cv); super.visitEnd(); }
            }, 0);
            byte[] bytes = writer.toByteArray();
            ClassNode checked = new ClassNode(); new ClassReader(bytes).accept(checked, 0);
            for (MethodNode method : checked.methods)
                new org.objectweb.asm.tree.analysis.Analyzer<>(new org.objectweb.asm.tree.analysis.BasicVerifier()).analyze(TYPE, method);
            java.nio.file.Path path = java.nio.file.Path.of(args[1]).resolve(TYPE + ".class");
            java.nio.file.Files.createDirectories(path.getParent()); java.nio.file.Files.write(path, bytes);
        }
    }
}
