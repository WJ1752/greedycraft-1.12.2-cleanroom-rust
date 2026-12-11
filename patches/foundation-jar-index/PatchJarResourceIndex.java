import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.jar.JarFile;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassVisitor;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.FieldVisitor;
import org.objectweb.asm.Label;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;

/** Narrow streaming patch: unvisited methods are copied by ASM byte-for-byte. */
public final class PatchJarResourceIndex implements Opcodes {
    static final String LOADER = "top/outlands/foundation/boot/ActualClassLoader";
    static final String INDEX = "top/outlands/foundation/boot/JarResourceIndex";
    static final String FIELD = "gc112$jarResourceIndex";
    static final String SUPER = "java/net/URLClassLoader";

    static void require(boolean condition, String message) {
        if (!condition) throw new IllegalStateException(message);
    }

    public static void main(String[] args) throws Exception {
        byte[] original;
        try (JarFile jar = new JarFile(args[0])) {
            original = jar.getInputStream(jar.getJarEntry(LOADER + ".class")).readAllBytes();
        }
        ClassReader reader = new ClassReader(original);
        ClassWriter writer = new ClassWriter(reader, ClassWriter.COMPUTE_MAXS);
        reader.accept(new ClassVisitor(ASM9, writer) {
            int constructors;
            int additions;
            int cacheFields;
            int cacheFinish;

            @Override
            public void visit(int version, int access, String name, String signature, String parent, String[] interfaces) {
                require(version == 69 && LOADER.equals(name) && SUPER.equals(parent), "unexpected Foundation class/version");
                super.visit(version, access, name, signature, parent, interfaces);
            }

            @Override
            public FieldVisitor visitField(int access, String name, String descriptor, String signature, Object value) {
                require(!FIELD.equals(name), "already patched");
                if ("gc112$fileClassBytes".equals(name)) cacheFields++;
                return super.visitField(access, name, descriptor, signature, value);
            }

            @Override
            public MethodVisitor visitMethod(int access, String name, String descriptor, String signature, String[] exceptions) {
                require(!"findResource".equals(name) && !"findResources".equals(name) && !"close".equals(name),
                        "unexpected existing resource/close override");
                if ("gc112$finishFileClassBytes".equals(name)) cacheFinish++;
                MethodVisitor out = super.visitMethod(access, name, descriptor, signature, exceptions);
                if ("<init>".equals(name) && "([Ljava/net/URL;Ljava/lang/ClassLoader;)V".equals(descriptor)) {
                    return new MethodVisitor(ASM9, out) {
                        @Override
                        public void visitInsn(int opcode) {
                            if (opcode == RETURN) {
                                constructors++;
                                super.visitVarInsn(ALOAD, 0);
                                super.visitTypeInsn(NEW, INDEX);
                                super.visitInsn(DUP);
                                super.visitVarInsn(ALOAD, 1);
                                super.visitMethodInsn(INVOKESPECIAL, INDEX, "<init>", "([Ljava/net/URL;)V", false);
                                super.visitFieldInsn(PUTFIELD, LOADER, FIELD, "L" + INDEX + ";");
                            }
                            super.visitInsn(opcode);
                        }
                    };
                }
                if ("addURL".equals(name) && "(Ljava/net/URL;)V".equals(descriptor)) {
                    return new MethodVisitor(ASM9, out) {
                        boolean monitor;
                        boolean lock;

                        @Override
                        public void visitFieldInsn(int opcode, String owner, String field, String desc) {
                            if (opcode == GETFIELD && LOADER.equals(owner) && "addURLLock".equals(field)) lock = true;
                            super.visitFieldInsn(opcode, owner, field, desc);
                        }

                        @Override
                        public void visitInsn(int opcode) {
                            if (opcode == MONITORENTER) monitor = true;
                            super.visitInsn(opcode);
                        }

                        @Override
                        public void visitMethodInsn(int opcode, String owner, String method, String desc, boolean itf) {
                            super.visitMethodInsn(opcode, owner, method, desc, itf);
                            if (opcode == INVOKESPECIAL && SUPER.equals(owner) && "addURL".equals(method)) {
                                require(monitor && lock, "addURL hook must be under addURLLock");
                                additions++;
                                super.visitVarInsn(ALOAD, 0);
                                super.visitFieldInsn(GETFIELD, LOADER, FIELD, "L" + INDEX + ";");
                                super.visitVarInsn(ALOAD, 1);
                                super.visitMethodInsn(INVOKEVIRTUAL, INDEX, "addURL", "(Ljava/net/URL;)V", false);
                            }
                        }
                    };
                }
                // Returning ASM's own MethodWriter preserves the entire original
                // method_info, including all FileClassBytes reads and finish hook.
                return out;
            }

            @Override
            public void visitEnd() {
                require(constructors == 1 && additions == 1 && cacheFields == 1 && cacheFinish == 1,
                        "unexpected pinned Foundation integration points");
                super.visitField(ACC_PRIVATE | ACC_FINAL, FIELD, "L" + INDEX + ";", null, null).visitEnd();
                forward("findResource", "(Ljava/lang/String;)Ljava/net/URL;", null);
                forward("findResources", "(Ljava/lang/String;)Ljava/util/Enumeration;", new String[]{"java/io/IOException"});
                MethodVisitor close = super.visitMethod(ACC_PUBLIC, "close", "()V", null, new String[]{"java/io/IOException"});
                close.visitCode();
                Label start = new Label(), end = new Label(), handler = new Label();
                close.visitTryCatchBlock(start, end, handler, null);
                close.visitLabel(start);
                close.visitVarInsn(ALOAD, 0);
                close.visitFieldInsn(GETFIELD, LOADER, FIELD, "L" + INDEX + ";");
                close.visitMethodInsn(INVOKEVIRTUAL, INDEX, "close", "()V", false);
                close.visitLabel(end);
                close.visitVarInsn(ALOAD, 0);
                close.visitMethodInsn(INVOKESPECIAL, SUPER, "close", "()V", false);
                close.visitInsn(RETURN);
                close.visitLabel(handler);
                close.visitFrame(F_SAME1, 0, null, 1, new Object[]{"java/lang/Throwable"});
                close.visitVarInsn(ASTORE, 1);
                close.visitVarInsn(ALOAD, 0);
                close.visitMethodInsn(INVOKESPECIAL, SUPER, "close", "()V", false);
                close.visitVarInsn(ALOAD, 1);
                close.visitInsn(ATHROW);
                close.visitMaxs(0, 0);
                close.visitEnd();
                super.visitEnd();
            }

            private void forward(String name, String desc, String[] exceptions) {
                MethodVisitor mv = super.visitMethod(ACC_PUBLIC, name, desc, null, exceptions);
                mv.visitCode();
                mv.visitVarInsn(ALOAD, 0);
                mv.visitFieldInsn(GETFIELD, LOADER, FIELD, "L" + INDEX + ";");
                mv.visitVarInsn(ALOAD, 1);
                mv.visitMethodInsn(INVOKEVIRTUAL, INDEX, name, desc, false);
                mv.visitInsn(ARETURN);
                mv.visitMaxs(0, 0);
                mv.visitEnd();
            }
        }, 0);
        Path target = Paths.get(args[1]).resolve(LOADER + ".class");
        Files.createDirectories(target.getParent());
        Files.write(target, writer.toByteArray());
    }
}
