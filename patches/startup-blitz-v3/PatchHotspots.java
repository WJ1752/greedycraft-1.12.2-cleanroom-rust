import java.nio.file.*;
import java.util.jar.*;
import org.objectweb.asm.*;
import org.objectweb.asm.tree.*;

/** Surgical edits atop the installed classes; retain untouched methods via ASM copy-through. */
public final class PatchHotspots implements Opcodes {
    static AbstractInsnNode next(AbstractInsnNode n) {
        do { n = n.getNext(); } while (n != null && n.getOpcode() < 0);
        return n;
    }
    public static void main(String[] args) throws Exception {
        String name = args[1];
        byte[] input;
        try (JarFile jar = new JarFile(args[0])) {
            input = read(jar.getInputStream(jar.getJarEntry(name + ".class")));
        }
        ClassReader reader = new ClassReader(input);
        ClassNode type = new ClassNode(); reader.accept(type, 0);
        MethodNode changed = null;
        if (name.endsWith("TinkerSmeltery")) {
            for (MethodNode m : type.methods) if (m.name.equals("gc112$pumpWindow")) changed = m;
            if (changed == null) throw new AssertionError("Missing existing window pump");
            type.fields.add(new FieldNode(ACC_PRIVATE | ACC_STATIC, "gc112$nextWindowPump", "J", null, null));
            LabelNode due = new LabelNode();
            InsnList gate = new InsnList();
            gate.add(new FieldInsnNode(GETSTATIC, type.name, "gc112$nextWindowPump", "J"));
            gate.add(new InsnNode(LCONST_0)); gate.add(new InsnNode(LCMP));
            gate.add(new JumpInsnNode(IFEQ, due));
            gate.add(new MethodInsnNode(INVOKESTATIC, "java/lang/System", "nanoTime", "()J", false));
            gate.add(new FieldInsnNode(GETSTATIC, type.name, "gc112$nextWindowPump", "J"));
            gate.add(new InsnNode(LSUB)); gate.add(new InsnNode(LCONST_0));
            gate.add(new InsnNode(LCMP)); gate.add(new JumpInsnNode(IFGE, due));
            gate.add(new InsnNode(RETURN)); gate.add(due);
            gate.add(new MethodInsnNode(INVOKESTATIC, "java/lang/System", "nanoTime", "()J", false));
            gate.add(new LdcInsnNode(16000000L)); gate.add(new InsnNode(LADD));
            gate.add(new FieldInsnNode(PUTSTATIC, type.name, "gc112$nextWindowPump", "J"));
            changed.instructions.insert(gate);
        } else {
            for (MethodNode m : type.methods) if (m.name.equals("avg")) changed = m;
            if (changed == null) throw new AssertionError("Missing VBox.avg");
            AbstractInsnNode load = null; IincInsnNode increment = null;
            for (AbstractInsnNode n : changed.instructions) {
                if (n.getOpcode() == IALOAD && next(n) instanceof VarInsnNode
                        && ((VarInsnNode) next(n)).var == 6) load = next(n);
                if (n instanceof IincInsnNode && ((IincInsnNode)n).var == 9) increment = (IincInsnNode)n;
            }
            if (load == null || increment == null) throw new AssertionError("Unexpected avg loop");
            LabelNode skip = new LabelNode(); changed.instructions.insertBefore(increment, skip);
            InsnList zero = new InsnList(); zero.add(new VarInsnNode(ILOAD, 6));
            zero.add(new JumpInsnNode(IFEQ, skip)); changed.instructions.insert(load, zero);
        }
        final MethodNode edit = changed;
        ClassWriter writer = new ClassWriter(reader, ClassWriter.COMPUTE_MAXS | ClassWriter.COMPUTE_FRAMES) {
            @Override protected String getCommonSuperClass(String a, String b) { return "java/lang/Object"; }
        };
        reader.accept(new ClassVisitor(ASM9, writer) {
            @Override public MethodVisitor visitMethod(int a, String n, String d, String s, String[] e) {
                if (n.equals(edit.name) && d.equals(edit.desc)) { edit.accept(cv); return null; }
                return super.visitMethod(a, n, d, s, e);
            }
            @Override public void visitEnd() {
                if (name.endsWith("TinkerSmeltery")) cv.visitField(ACC_PRIVATE | ACC_STATIC, "gc112$nextWindowPump", "J", null, null).visitEnd();
                super.visitEnd();
            }
        }, 0);
        Path out = Paths.get(args[2]); Files.createDirectories(out.getParent()); Files.write(out, writer.toByteArray());
    }
    static byte[] read(java.io.InputStream in) throws Exception {
        try (java.io.InputStream i = in; java.io.ByteArrayOutputStream o = new java.io.ByteArrayOutputStream()) {
            byte[] b = new byte[8192]; for (int n; (n=i.read(b))!=-1;) o.write(b,0,n); return o.toByteArray();
        }
    }
}
