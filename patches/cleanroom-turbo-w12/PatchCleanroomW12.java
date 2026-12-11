import java.nio.file.*;
import java.util.*;
import java.util.jar.*;
import org.objectweb.asm.*;
import org.objectweb.asm.tree.*;

/** Reader-backed writers copy every unselected method_info verbatim. */
public final class PatchCleanroomW12 implements Opcodes {
    static final String DISC = "com/cleanroommc/discovery/CleanroomModDiscoverer";
    static final String INDEX = "net/minecraftforge/common/crafting/CraftingJarIndex";
    static final String CRAFT = "net/minecraftforge/common/crafting/CraftingHelper";
    static final String TABLE = "net/minecraftforge/fml/common/discovery/ASMDataTable";
    static final String OLD = "(Ljava/nio/file/Path;Ljava/lang/ClassLoader;)Ljava/nio/file/FileSystem;";
    static final String OPEN = "(Ljava/nio/file/Path;)Ljava/nio/file/FileSystem;";
    static final String[] TARGETS = {DISC, CRAFT, INDEX};
    static int redirects, discovery;

    static void addOpen(ClassVisitor out) {
        MethodVisitor m = out.visitMethod(ACC_PUBLIC | ACC_STATIC, "openReadOnlyZipFs", OPEN, null,
                new String[] {"java/io/IOException"});
        Label start = new Label(), end = new Label(), handler = new Label();
        m.visitCode();
        m.visitTryCatchBlock(start, end, handler, "java/lang/UnsupportedOperationException");
        m.visitTryCatchBlock(start, end, handler, "java/lang/IllegalArgumentException");
        m.visitLabel(start);
        m.visitVarInsn(ALOAD, 0);
        m.visitLdcInsn("accessMode");
        m.visitLdcInsn("readOnly");
        m.visitMethodInsn(INVOKESTATIC, "java/util/Collections", "singletonMap",
                "(Ljava/lang/Object;Ljava/lang/Object;)Ljava/util/Map;", false);
        // Path/Map creates independent ZipFS instances; the URI overload caches them.
        m.visitMethodInsn(INVOKESTATIC, "java/nio/file/FileSystems", "newFileSystem",
                "(Ljava/nio/file/Path;Ljava/util/Map;)Ljava/nio/file/FileSystem;", false);
        m.visitLabel(end);
        m.visitInsn(ARETURN);
        m.visitLabel(handler);
        m.visitFrame(F_SAME1, 0, null, 1, new Object[] {"java/lang/RuntimeException"});
        m.visitVarInsn(ASTORE, 1);
        m.visitVarInsn(ALOAD, 0);
        m.visitInsn(ACONST_NULL);
        m.visitMethodInsn(INVOKESTATIC, "java/nio/file/FileSystems", "newFileSystem", OLD, false);
        m.visitInsn(ARETURN);
        m.visitMaxs(3, 2);
        m.visitEnd();
    }

    public static void main(String[] args) throws Exception {
        try (JarFile jar = new JarFile(args[0])) {
            for (final String owner : TARGETS) {
                ClassReader reader = new ClassReader(jar.getInputStream(jar.getJarEntry(owner + ".class")));
                ClassWriter writer = new ClassWriter(reader, 0);
                reader.accept(new ClassVisitor(ASM9, writer) {
                    @Override public MethodVisitor visitMethod(int access, String name, String desc,
                            String signature, String[] exceptions) {
                        if (owner.equals(INDEX) && name.equals("openReadOnlyZipFs"))
                            throw new IllegalStateException("already patched");
                        final MethodVisitor out = super.visitMethod(access, name, desc, signature, exceptions);
                        if (owner.equals(DISC) && name.equals("exploreModCandidates")) {
                            if (!desc.equals("(Ljava/util/List;Ljava/util/List;)Ljava/util/List;"))
                                throw new IllegalStateException("discovery signature");
                            discovery++;
                            return new MethodNode(ASM9, access, name, desc, signature, exceptions) {
                                @Override public void visitEnd() {
                                    instructions.clear(); tryCatchBlocks.clear(); localVariables = null;
                                    visibleLocalVariableAnnotations = null; invisibleLocalVariableAnnotations = null;
                                    instructions.add(new VarInsnNode(ALOAD, 1));
                                    instructions.add(new VarInsnNode(ALOAD, 0));
                                    instructions.add(new FieldInsnNode(GETFIELD, DISC, "asmDataTable", "L" + TABLE + ";"));
                                    instructions.add(new VarInsnNode(ALOAD, 2));
                                    instructions.add(new MethodInsnNode(INVOKESTATIC,
                                            "net/minecraftforge/fml/common/discovery/ParallelModDiscoverer",
                                            "identifyMods", "(Ljava/util/List;L" + TABLE + ";Ljava/util/List;)Ljava/util/List;", false));
                                    instructions.add(new InsnNode(ARETURN));
                                    maxStack = 3; maxLocals = 3; accept(out);
                                }
                            };
                        }
                        if (owner.equals(CRAFT) && Arrays.asList("loadFactories", "findFiles", "loadContext").contains(name)) {
                            return new MethodVisitor(ASM9, out) {
                                @Override public void visitMethodInsn(int op, String target, String called, String d, boolean itf) {
                                    if (op == INVOKESTATIC && target.equals("java/nio/file/FileSystems")
                                            && called.equals("newFileSystem") && d.equals(OLD)) {
                                        redirects++; super.visitInsn(POP);
                                        super.visitMethodInsn(INVOKESTATIC, INDEX, "openReadOnlyZipFs", OPEN, false);
                                    } else super.visitMethodInsn(op, target, called, d, itf);
                                }
                            };
                        }
                        return out;
                    }
                    @Override public void visitEnd() {
                        if (owner.equals(INDEX)) addOpen(this.cv);
                        super.visitEnd();
                    }
                }, 0);
                Path target = Paths.get(args[1]).resolve(owner + ".class");
                Files.createDirectories(target.getParent());
                Files.write(target, writer.toByteArray());
            }
        }
        if (discovery != 1 || redirects != 3) throw new AssertionError("patch counts: " + discovery + ", " + redirects);
        System.out.println("PATCH discovery=1 zipfs_redirects=3");
    }
}
