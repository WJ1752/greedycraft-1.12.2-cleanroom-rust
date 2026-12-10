import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.jar.JarFile;
import org.objectweb.asm.*;

/** Adds only the post-init retirement boundary to the already indexed loader. */
public final class PatchPostInitIndex implements Opcodes {
    static final String LOADER = "top/outlands/foundation/boot/ActualClassLoader";
    static final String INDEX = "top/outlands/foundation/boot/JarResourceIndex";
    static final String FIELD = "gc112$jarResourceIndex";
    static final String RETIRED = "gc112$retiredJarResourceIndex";
    static final String SUPER = "java/net/URLClassLoader";
    static final String LIVE = "gc112$liveJarResourceIndex";
    static final String RELEASE = "gc112$releaseJarResourceIndex";
    static final String ADD = "gc112$addIndexURL";
    static final String CLOSE = "gc112$closeJarResourceIndex";

    static void require(boolean ok, String message) {
        if (!ok) throw new IllegalStateException(message);
    }

    public static void main(String[] args) throws Exception {
        byte[] bytes;
        try (JarFile jar = new JarFile(args[0]);
             InputStream stream = jar.getInputStream(jar.getJarEntry(LOADER + ".class"))) {
            bytes = read(stream);
        }
        ClassReader reader = new ClassReader(bytes);
        final ClassWriter writer = new ClassWriter(reader, ClassWriter.COMPUTE_MAXS);
        reader.accept(new ClassVisitor(ASM9, writer) {
            int fields, finishes, additions, closes, forwards;

            @Override public FieldVisitor visitField(int access, String name, String desc, String signature, Object value) {
                require(!RETIRED.equals(name), "post-init retirement already installed");
                if (FIELD.equals(name)) {
                    fields++;
                    require(("L" + INDEX + ";").equals(desc), "index field type");
                    access = (access & ~ACC_FINAL) | ACC_VOLATILE;
                }
                return super.visitField(access, name, desc, signature, value);
            }

            @Override public MethodVisitor visitMethod(int access, String name, String desc, String signature, String[] exceptions) {
                require(!RELEASE.equals(name), "already patched");
                if ("findResource".equals(name) || "findResources".equals(name)) {
                    forwards++;
                    forward(super.visitMethod(access, name, desc, signature, exceptions), name, desc);
                    return null;
                }
                MethodVisitor out = super.visitMethod(access, name, desc, signature, exceptions);
                if ("gc112$finishFileClassBytes".equals(name)) {
                    return new MethodVisitor(ASM9, out) {
                        @Override public void visitMethodInsn(int opcode, String owner, String method, String descriptor, boolean itf) {
                            super.visitMethodInsn(opcode, owner, method, descriptor, itf);
                            if ("top/outlands/foundation/boot/FileClassBytes".equals(owner) && "finish".equals(method)) {
                                finishes++;
                                super.visitVarInsn(ALOAD, 0);
                                super.visitTypeInsn(CHECKCAST, LOADER);
                                super.visitMethodInsn(INVOKESPECIAL, LOADER, RELEASE, "()V", false);
                            }
                        }
                    };
                }
                if ("addURL".equals(name) || "close".equals(name)) {
                    final boolean add = "addURL".equals(name);
                    return new MethodVisitor(ASM9, out) {
                        @Override public void visitFieldInsn(int opcode, String owner, String field, String descriptor) {
                            if (opcode == GETFIELD && LOADER.equals(owner) && FIELD.equals(field)) return;
                            super.visitFieldInsn(opcode, owner, field, descriptor);
                        }
                        @Override public void visitMethodInsn(int opcode, String owner, String method, String descriptor, boolean itf) {
                            if (INDEX.equals(owner) && (add ? "addURL" : "close").equals(method)) {
                                if (add) additions++; else closes++;
                                super.visitMethodInsn(INVOKESPECIAL, LOADER, add ? ADD : CLOSE, descriptor, false);
                            } else super.visitMethodInsn(opcode, owner, method, descriptor, itf);
                        }
                    };
                }
                // ASM copies all unvisited method_info bytes, including both constructors.
                return out;
            }

            void forward(MethodVisitor mv, String name, String desc) {
                mv.visitCode();
                mv.visitVarInsn(ALOAD, 0);
                mv.visitFieldInsn(GETFIELD, LOADER, FIELD, "L" + INDEX + ";");
                mv.visitVarInsn(ASTORE, 2);
                mv.visitVarInsn(ALOAD, 2);
                Label fallback = new Label();
                mv.visitJumpInsn(IFNULL, fallback);
                mv.visitVarInsn(ALOAD, 2);
                mv.visitVarInsn(ALOAD, 1);
                mv.visitMethodInsn(INVOKEVIRTUAL, INDEX, name, desc, false);
                mv.visitInsn(ARETURN);
                mv.visitLabel(fallback);
                mv.visitFrame(F_APPEND, 1, new Object[]{INDEX}, 0, null);
                mv.visitVarInsn(ALOAD, 0);
                mv.visitVarInsn(ALOAD, 1);
                mv.visitMethodInsn(INVOKESPECIAL, SUPER, name, desc, false);
                mv.visitInsn(ARETURN);
                mv.visitMaxs(0, 0);
                mv.visitEnd();
            }

            @Override public void visitEnd() {
                require(fields == 1 && finishes == 1 && additions == 1 && closes == 1 && forwards == 2,
                        "unexpected pinned integration points");
                super.visitField(ACC_PRIVATE, RETIRED, "Ljava/lang/ref/WeakReference;", null, null).visitEnd();
                live(); release(); nullable(ADD, true); nullable(CLOSE, false);
                super.visitEnd();
            }

            void live() {
                MethodVisitor mv = super.visitMethod(ACC_PRIVATE, LIVE, "()L" + INDEX + ";", null, null);
                mv.visitCode();
                mv.visitVarInsn(ALOAD, 0);
                mv.visitFieldInsn(GETFIELD, LOADER, FIELD, "L" + INDEX + ";");
                mv.visitVarInsn(ASTORE, 1);
                mv.visitVarInsn(ALOAD, 1);
                Label retired = new Label();
                mv.visitJumpInsn(IFNULL, retired);
                mv.visitVarInsn(ALOAD, 1);
                mv.visitInsn(ARETURN);
                mv.visitLabel(retired);
                mv.visitFrame(F_APPEND, 1, new Object[]{INDEX}, 0, null);
                mv.visitVarInsn(ALOAD, 0);
                mv.visitFieldInsn(GETFIELD, LOADER, RETIRED, "Ljava/lang/ref/WeakReference;");
                mv.visitVarInsn(ASTORE, 2);
                mv.visitVarInsn(ALOAD, 2);
                Label absent = new Label();
                mv.visitJumpInsn(IFNULL, absent);
                mv.visitVarInsn(ALOAD, 2);
                mv.visitMethodInsn(INVOKEVIRTUAL, "java/lang/ref/WeakReference", "get", "()Ljava/lang/Object;", false);
                mv.visitTypeInsn(CHECKCAST, INDEX);
                mv.visitInsn(ARETURN);
                mv.visitLabel(absent);
                mv.visitFrame(F_APPEND, 1, new Object[]{"java/lang/ref/WeakReference"}, 0, null);
                mv.visitInsn(ACONST_NULL);
                mv.visitInsn(ARETURN);
                mv.visitMaxs(0, 0); mv.visitEnd();
            }

            void release() {
                MethodVisitor mv = super.visitMethod(ACC_PRIVATE, RELEASE, "()V", null, null);
                mv.visitCode();
                mv.visitVarInsn(ALOAD, 0);
                mv.visitFieldInsn(GETFIELD, LOADER, FIELD, "L" + INDEX + ";");
                mv.visitVarInsn(ASTORE, 1);
                mv.visitVarInsn(ALOAD, 1);
                Label done = new Label();
                mv.visitJumpInsn(IFNULL, done);
                // Publish the weak observer before the volatile strong-root removal.
                // Existing lazy enumerations keep their index alive and still see addURL.
                mv.visitVarInsn(ALOAD, 0);
                mv.visitTypeInsn(NEW, "java/lang/ref/WeakReference");
                mv.visitInsn(DUP);
                mv.visitVarInsn(ALOAD, 1);
                mv.visitMethodInsn(INVOKESPECIAL, "java/lang/ref/WeakReference", "<init>", "(Ljava/lang/Object;)V", false);
                mv.visitFieldInsn(PUTFIELD, LOADER, RETIRED, "Ljava/lang/ref/WeakReference;");
                mv.visitVarInsn(ALOAD, 0);
                mv.visitInsn(ACONST_NULL);
                mv.visitFieldInsn(PUTFIELD, LOADER, FIELD, "L" + INDEX + ";");
                mv.visitLabel(done);
                mv.visitFrame(F_APPEND, 1, new Object[]{INDEX}, 0, null);
                mv.visitInsn(RETURN); mv.visitMaxs(0, 0); mv.visitEnd();
            }

            void nullable(String name, boolean add) {
                MethodVisitor mv = super.visitMethod(ACC_PRIVATE, name, add ? "(Ljava/net/URL;)V" : "()V", null,
                        add ? null : new String[]{"java/io/IOException"});
                int local = add ? 2 : 1;
                mv.visitCode();
                mv.visitVarInsn(ALOAD, 0);
                mv.visitMethodInsn(INVOKESPECIAL, LOADER, LIVE, "()L" + INDEX + ";", false);
                mv.visitVarInsn(ASTORE, local);
                mv.visitVarInsn(ALOAD, local);
                Label done = new Label();
                mv.visitJumpInsn(IFNULL, done);
                mv.visitVarInsn(ALOAD, local);
                if (add) mv.visitVarInsn(ALOAD, 1);
                mv.visitMethodInsn(INVOKEVIRTUAL, INDEX, add ? "addURL" : "close", add ? "(Ljava/net/URL;)V" : "()V", false);
                mv.visitLabel(done);
                mv.visitFrame(F_APPEND, 1, new Object[]{INDEX}, 0, null);
                mv.visitInsn(RETURN); mv.visitMaxs(0, 0); mv.visitEnd();
            }
        }, 0);
        Files.write(Paths.get(args[1]), writer.toByteArray());
    }

    static byte[] read(InputStream in) throws Exception {
        java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
        byte[] block = new byte[8192];
        for (int size; (size = in.read(block)) != -1;) out.write(block, 0, size);
        return out.toByteArray();
    }
}
