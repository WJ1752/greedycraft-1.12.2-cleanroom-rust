import java.nio.file.*;
import java.util.*;
import java.util.jar.*;
import org.objectweb.asm.*;
import org.objectweb.asm.tree.*;

/** Copy unselected methods directly from the original class reader. */
public final class PatchCleanroomW11 implements Opcodes {
    static final String DISCOVERY = "net/minecraftforge/fml/common/discovery/";
    static final String TABLE = DISCOVERY + "ASMDataTable";
    static final String DISCOVERER = DISCOVERY + "ModDiscoverer";
    static final String INDEX = "net/minecraftforge/common/crafting/CraftingJarIndex";
    static final String HELPER = DISCOVERY + "ParallelModDiscoverer";
    static final String[] TARGETS = {TABLE, DISCOVERER, INDEX};

    static void reset(MethodNode method) {
        method.instructions.clear();
        method.tryCatchBlocks.clear();
        method.localVariables = null;
        method.visibleLocalVariableAnnotations = null;
        method.invisibleLocalVariableAnnotations = null;
    }

    static void merge(ClassVisitor visitor) {
        MethodVisitor method = visitor.visitMethod(ACC_PUBLIC, "gc112MergeFrom",
                "(L" + TABLE + ";)V", null, null);
        method.visitCode();
        for (String field : new String[] {"globalAnnotationData", "containers", "packageMap"}) {
            boolean list = field.equals("containers");
            String owner = list ? "java/util/List" : "com/google/common/collect/SetMultimap";
            method.visitVarInsn(ALOAD, 0);
            method.visitFieldInsn(GETFIELD, TABLE, field, "L" + owner + ";");
            method.visitVarInsn(ALOAD, 1);
            method.visitFieldInsn(GETFIELD, TABLE, field, "L" + owner + ";");
            method.visitMethodInsn(INVOKEINTERFACE, owner, list ? "addAll" : "putAll",
                    list ? "(Ljava/util/Collection;)Z" : "(Lcom/google/common/collect/Multimap;)Z", true);
            method.visitInsn(POP);
        }
        method.visitInsn(RETURN);
        method.visitMaxs(0, 0);
        method.visitEnd();
    }

    static void transform(String owner, MethodNode method) {
        if (owner.equals(TABLE)) {
            // Java 8 has no nestmate access. Reuse the existing public accessor.
            int replaced = 0;
            for (AbstractInsnNode insn : method.instructions.toArray()) {
                if (insn instanceof FieldInsnNode) {
                    FieldInsnNode field = (FieldInsnNode) insn;
                    if (field.owner.equals(TABLE + "$ASMData") && field.name.equals("candidate")) {
                        method.instructions.set(field, new MethodInsnNode(INVOKEVIRTUAL, field.owner,
                                "getCandidate", "()L" + DISCOVERY + "ModCandidate;", false));
                        replaced++;
                    }
                }
            }
            if (replaced != 1) throw new IllegalStateException("expected one nestmate field access");
        } else if (owner.equals(DISCOVERER)) {
            if (!method.desc.equals("()Ljava/util/List;")) throw new IllegalStateException("signature");
            reset(method);
            for (String field : new String[] {"candidates", "dataTable", "nonModLibs"}) {
                method.instructions.add(new VarInsnNode(ALOAD, 0));
                method.instructions.add(new FieldInsnNode(GETFIELD, owner, field,
                        field.equals("dataTable") ? "L" + TABLE + ";" : "Ljava/util/List;"));
            }
            method.instructions.add(new MethodInsnNode(INVOKESTATIC, HELPER, "identifyMods",
                    "(Ljava/util/List;L" + TABLE + ";Ljava/util/List;)Ljava/util/List;", false));
            method.instructions.add(new InsnNode(ARETURN));
        } else if (method.name.equals("begin") || method.name.equals("clear")) {
            reset(method);
            method.instructions.add(new InsnNode(ICONST_1));
            method.instructions.add(new FieldInsnNode(PUTSTATIC, INDEX, "active", "Z"));
            method.instructions.add(new InsnNode(RETURN));
        } else if (method.name.equals("<clinit>")) {
            InsnList init = new InsnList();
            init.add(new InsnNode(ICONST_1));
            init.add(new FieldInsnNode(PUTSTATIC, INDEX, "active", "Z"));
            method.instructions.insertBefore(method.instructions.getLast(), init);
        } else if (method.name.equals("scan")) {
            MethodInsnNode open = null;
            int count = 0;
            for (AbstractInsnNode insn : method.instructions) {
                if (insn instanceof MethodInsnNode) {
                    MethodInsnNode call = (MethodInsnNode) insn;
                    if (call.owner.equals("java/nio/file/FileSystems") && call.name.equals("newFileSystem")) {
                        open = call;
                        count++;
                    }
                }
            }
            if (count != 1) throw new IllegalStateException("expected one ZipFS validation block");
            AbstractInsnNode start = open;
            for (int i = 0; i < 3; i++) {
                do { start = start.getPrevious(); } while (start.getOpcode() < 0);
            }
            if (start.getOpcode() != ALOAD || ((VarInsnNode) start).var != 0)
                throw new IllegalStateException("unexpected ZipFS validation start");
            AbstractInsnNode end = open;
            while (!(end instanceof MethodInsnNode
                    && ((MethodInsnNode) end).owner.equals("java/nio/file/FileSystem")
                    && ((MethodInsnNode) end).name.equals("close"))) end = end.getNext();
            end = end.getNext();
            while (start != end) {
                AbstractInsnNode next = start.getNext();
                method.instructions.remove(start);
                start = next;
            }
            // Recompute frames for this method; the removed local was a FileSystem.
            for (AbstractInsnNode insn : method.instructions.toArray())
                if (insn instanceof FrameNode) method.instructions.remove(insn);
        }
    }

    public static void main(String[] args) throws Exception {
        try (JarFile jar = new JarFile(args[0])) {
            for (String owner : TARGETS) {
                ClassReader reader = new ClassReader(jar.getInputStream(jar.getJarEntry(owner + ".class")));
                ClassWriter writer = new ClassWriter(reader, ClassWriter.COMPUTE_FRAMES);
                Set<String> changed = new HashSet<String>();
                reader.accept(new ClassVisitor(ASM9, writer) {
                    @Override public void visit(int version, int access, String name, String signature,
                            String superName, String[] interfaces) {
                        super.visit(V1_8, access, name, signature, superName, interfaces);
                    }
                    @Override public MethodVisitor visitMethod(int access, String name, String desc,
                            String signature, String[] exceptions) {
                        MethodVisitor target = super.visitMethod(access, name, desc, signature, exceptions);
                        boolean selected = owner.equals(TABLE) ? name.equals("getAnnotationsFor")
                                : owner.equals(DISCOVERER) ? name.equals("identifyMods")
                                : owner.equals(INDEX) && Arrays.asList("begin", "clear", "<clinit>", "scan").contains(name);
                        if (!selected) return target;
                        changed.add(name);
                        return new MethodNode(ASM9, access, name, desc, signature, exceptions) {
                            @Override public void visitEnd() {
                                transform(owner, this);
                                accept(target);
                            }
                        };
                    }
                    @Override public void visitEnd() {
                        if (owner.equals(TABLE)) merge(this.cv);
                        super.visitEnd();
                    }
                }, 0);
                int expected = owner.equals(INDEX) ? 4 : 1;
                if (changed.size() != expected) throw new IllegalStateException("missing target method");
                Path output = Paths.get(args[1], owner + ".class");
                Files.createDirectories(output.getParent());
                Files.write(output, writer.toByteArray());
            }
        }
    }
}
