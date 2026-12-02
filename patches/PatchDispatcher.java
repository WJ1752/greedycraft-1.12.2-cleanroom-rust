import java.nio.file.Files;
import java.nio.file.Path;
import java.util.jar.JarFile;

import org.objectweb.asm.AnnotationVisitor;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassVisitor;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;

public final class PatchDispatcher extends ClassVisitor implements Opcodes {
    private static final String MIXIN =
            "mods/Hileb/optirefine/mixin/defaults/minecraft/client/renderer/chunk/MixinChunkRenderDispatcher";
    private static final String HANDLER = "optiRefine$limitAutomaticBuilderBudget";
    private static final String INJECTION = "Lorg/spongepowered/asm/mixin/injection/";
    // The dispatcher allocates at most one background worker per five budget units.
    private static final int AUTOMATIC_BUILDER_BUDGET = 10;

    private PatchDispatcher(ClassWriter writer) {
        super(ASM9, writer);
    }

    @Override
    public MethodVisitor visitMethod(int access, String name, String descriptor,
                                     String signature, String[] exceptions) {
        if (name.equals(HANDLER)) {
            throw new IllegalArgumentException("Dispatcher mixin is already patched");
        }
        return super.visitMethod(access, name, descriptor, signature, exceptions);
    }

    @Override
    public void visitEnd() {
        MethodVisitor method = super.visitMethod(ACC_PRIVATE, HANDLER, "(I)I", null, null);
        AnnotationVisitor modify = method.visitAnnotation(INJECTION + "ModifyArg;", true);
        AnnotationVisitor methods = modify.visitArray("method");
        methods.visit(null, "<init>(I)V");
        methods.visitEnd();
        AnnotationVisitor at = modify.visitAnnotation("at", INJECTION + "At;");
        at.visit("value", "INVOKE");
        at.visit("target", "Ljava/lang/Math;max(II)I");
        at.visit("ordinal", 0);
        at.visit("remap", false);
        at.visitEnd();
        modify.visit("index", 1);
        modify.visit("remap", false);
        modify.visit("require", 1);
        modify.visit("allow", 1);
        modify.visitEnd();
        method.visitCode();
        method.visitVarInsn(ILOAD, 1);
        method.visitIntInsn(BIPUSH, AUTOMATIC_BUILDER_BUDGET);
        method.visitMethodInsn(INVOKESTATIC, "java/lang/Math", "min", "(II)I", false);
        method.visitInsn(IRETURN);
        method.visitMaxs(2, 2);
        method.visitEnd();
        super.visitEnd();
    }

    public static void main(String[] args) throws Exception {
        try (JarFile jar = new JarFile(args[0]);
             var input = jar.getInputStream(jar.getJarEntry(MIXIN + ".class"))) {
            ClassReader reader = new ClassReader(input);
            ClassWriter writer = new ClassWriter(reader, 0);
            reader.accept(new PatchDispatcher(writer), 0);
            Files.write(Path.of(args[1]), writer.toByteArray());
        }
    }
}
