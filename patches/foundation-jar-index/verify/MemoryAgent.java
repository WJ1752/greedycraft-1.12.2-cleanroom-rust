import java.lang.instrument.ClassFileTransformer;
import java.lang.instrument.Instrumentation;
import java.security.ProtectionDomain;
import java.util.concurrent.atomic.AtomicLong;
import org.objectweb.asm.*;

/** Standalone verifier agent; never packaged into Foundation. */
public final class MemoryAgent implements ClassFileTransformer {
    private static final String INDEX = "top/outlands/foundation/boot/JarResourceIndex";
    private static final AtomicLong superFindResourceCalls = new AtomicLong();
    private static final AtomicLong superFindResourcesCalls = new AtomicLong();
    static Instrumentation instrumentation;
    static volatile Throwable transformationFailure;
    static int transformedHelperClasses, superFindResourceSites, superFindResourcesSites;

    public static void premain(String arguments, Instrumentation value) {
        instrumentation = value;
        value.addTransformer(new MemoryAgent());
    }

    @Override
    public byte[] transform(ClassLoader loader, String name, Class<?> redefined,
            ProtectionDomain domain, byte[] bytes) {
        if (name == null || !(name.equals(INDEX) || name.startsWith(INDEX + "$"))) return null;
        try {
            ClassReader reader = new ClassReader(bytes);
            ClassWriter writer = new ClassWriter(reader, 0);
            int[] sites = new int[2];
            reader.accept(new ClassVisitor(Opcodes.ASM9, writer) {
                @Override
                public MethodVisitor visitMethod(int access, String method, String descriptor,
                        String signature, String[] exceptions) {
                    return new MethodVisitor(Opcodes.ASM9, super.visitMethod(access, method, descriptor, signature, exceptions)) {
                        @Override
                        public void visitMethodInsn(int opcode, String owner, String method, String descriptor, boolean itf) {
                            // Match actual super calls, including javac lambda/accessor
                            // bridges. Slot-owned URLClassLoaders remain untouched.
                            if (opcode == Opcodes.INVOKESPECIAL && owner.equals("java/net/URLClassLoader")) {
                                String counter = null;
                                if (method.equals("findResource") && descriptor.equals("(Ljava/lang/String;)Ljava/net/URL;")) {
                                    counter = "recordSuperFindResource"; sites[0]++;
                                } else if (method.equals("findResources")
                                        && descriptor.equals("(Ljava/lang/String;)Ljava/util/Enumeration;")) {
                                    counter = "recordSuperFindResources"; sites[1]++;
                                }
                                // No arguments/result: preserve the existing operand
                                // stack, maximum stack size and stack-map frames.
                                if (counter != null) super.visitMethodInsn(Opcodes.INVOKESTATIC,
                                        "MemoryAgent", counter, "()V", false);
                            }
                            super.visitMethodInsn(opcode, owner, method, descriptor, itf);
                        }
                    };
                }
            }, 0);
            transformedHelperClasses++;
            superFindResourceSites += sites[0]; superFindResourcesSites += sites[1];
            return writer.toByteArray();
        } catch (Throwable failure) {
            // Instrumentation otherwise swallows transformer failures. The
            // regression verifier explicitly rejects an uninstrumented helper.
            transformationFailure = failure;
            return null;
        }
    }

    public static void recordSuperFindResource() { superFindResourceCalls.incrementAndGet(); }
    public static void recordSuperFindResources() { superFindResourcesCalls.incrementAndGet(); }
    static long superFindResourceCalls() { return superFindResourceCalls.get(); }
    static long superFindResourcesCalls() { return superFindResourcesCalls.get(); }
}
