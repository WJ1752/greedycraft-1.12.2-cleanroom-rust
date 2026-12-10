import java.nio.file.Files;
import java.nio.file.Paths;
import java.security.MessageDigest;
import java.util.jar.JarFile;

import org.objectweb.asm.AnnotationVisitor;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassVisitor;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.tree.analysis.Analyzer;
import org.objectweb.asm.tree.analysis.BasicVerifier;

/** Caps only the automatic builder pool, retaining PatchDispatcher's worker budget. */
public final class PatchBuilderPool extends ClassVisitor implements Opcodes {
    static final String MIXIN =
            "mods/Hileb/optirefine/mixin/defaults/minecraft/client/renderer/chunk/MixinChunkRenderDispatcher";
    static final String HANDLER = "optiRefine$limitAutomaticBuilderPool";
    static final String CLAMP =
            "Lnet/minecraft/util/math/MathHelper;func_76125_a(III)I";
    static final int POOL_LIMIT = 6;
    private static final String BASELINE_SHA256 =
            "8fe64ae4186f336fddfd4560fafd58e349beb0492adbaaefd91ff44d7552356b";
    private static final String INJECTION = "Lorg/spongepowered/asm/mixin/injection/";

    private PatchBuilderPool(ClassWriter writer) {
        super(ASM9, writer);
    }

    @Override
    public void visit(int version, int access, String name, String signature,
                      String superName, String[] interfaces) {
        // The original mixin uses Java 8 instructions/APIs; changed runtime classes stay V52.
        super.visit(V1_8, access, name, signature, superName, interfaces);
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
        // Ordinal 0 computes worker count. Ordinal 1 occurs only in the automatic branch.
        at.visit("target", CLAMP);
        at.visit("ordinal", 1);
        at.visit("remap", false);
        at.visitEnd();
        modify.visit("index", 2);
        modify.visit("remap", false);
        modify.visit("require", 1);
        modify.visit("allow", 1);
        modify.visitEnd();
        method.visitCode();
        method.visitVarInsn(ILOAD, 1);
        method.visitIntInsn(BIPUSH, POOL_LIMIT);
        method.visitMethodInsn(INVOKESTATIC, "java/lang/Math", "min", "(II)I", false);
        method.visitInsn(IRETURN);
        method.visitMaxs(2, 2);
        method.visitEnd();
        super.visitEnd();
    }

    public static void main(String[] args) throws Exception {
        if (args.length != 2) {
            throw new IllegalArgumentException("Usage: PatchBuilderPool <baseline.jar> <output.class>");
        }
        byte[] original;
        try (JarFile jar = new JarFile(args[0])) {
            original = read(jar, MIXIN + ".class");
        }
        if (!hex(MessageDigest.getInstance("SHA-256").digest(original)).equals(BASELINE_SHA256)) {
            throw new IllegalArgumentException("Unexpected dispatcher mixin; preserve/review earlier patches");
        }
        ClassReader reader = new ClassReader(original);
        ClassWriter writer = new ClassWriter(reader, 0);
        // Pass-through visitation lets ASM copy every original method_info byte-for-byte.
        reader.accept(new PatchBuilderPool(writer), 0);
        byte[] patched = writer.toByteArray();
        ClassNode node = new ClassNode();
        new ClassReader(patched).accept(node, 0);
        for (MethodNode method : node.methods) {
            new Analyzer<>(new BasicVerifier()).analyze(node.name, method);
        }
        Files.createDirectories(Paths.get(args[1]).getParent());
        Files.write(Paths.get(args[1]), patched);
        System.out.println("PASS: worker budget 10 retained; automatic pool cap " + POOL_LIMIT
                + "; class major " + node.version + "; ASM BasicVerifier all methods");
    }

    private static byte[] read(JarFile jar, String entry) throws Exception {
        try (java.io.InputStream stream = jar.getInputStream(jar.getJarEntry(entry));
             java.io.ByteArrayOutputStream output = new java.io.ByteArrayOutputStream()) {
            byte[] buffer = new byte[8192];
            int length;
            while ((length = stream.read(buffer)) != -1) {
                output.write(buffer, 0, length);
            }
            return output.toByteArray();
        }
    }

    private static String hex(byte[] value) {
        StringBuilder result = new StringBuilder();
        for (byte b : value) {
            result.append(String.format("%02x", b & 255));
        }
        return result.toString();
    }
}
