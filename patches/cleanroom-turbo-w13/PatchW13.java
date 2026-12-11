import java.nio.file.*;
import java.util.*;
import java.util.zip.*;
import org.objectweb.asm.*;
import org.objectweb.asm.tree.*;
import org.objectweb.asm.tree.analysis.*;

/** Preserve duplicate-key handling verbatim; initialize maps on the first add. */
public final class PatchW13 implements Opcodes {
    static final String OWNER = "net/minecraftforge/event/AttachCapabilitiesEvent";
    static final String MAP = "Ljava/util/Map;";

    static void check(boolean value, String message) {
        if (!value) throw new AssertionError(message);
    }

    static void reset(MethodNode method) {
        method.instructions.clear();
        method.tryCatchBlocks.clear();
        if (method.localVariables != null) method.localVariables.clear();
        method.visibleLocalVariableAnnotations = null;
        method.invisibleLocalVariableAnnotations = null;
    }

    public static void main(String[] args) throws Exception {
        byte[] original;
        try (ZipFile jar = new ZipFile(args[0])) {
            original = jar.getInputStream(jar.getEntry(OWNER + ".class")).readAllBytes();
        }
        ClassReader reader = new ClassReader(original);
        ClassNode node = new ClassNode(ASM9);
        reader.accept(node, 0);
        check(node.name.equals(OWNER), "wrong class");
        check(node.fields.size() == 3 && node.methods.size() == 4, "unexpected class shape");
        int fields = 0, methods = 0;
        for (FieldNode field : node.fields) {
            if (field.name.equals("caps") || field.name.equals("view")) {
                check(field.desc.equals(MAP) && (field.access & ACC_FINAL) != 0, "unexpected map field");
                field.access &= ~ACC_FINAL;
                fields++;
            }
        }
        for (MethodNode method : node.methods) {
            if (method.name.equals("<init>")) {
                check(method.desc.equals("(Ljava/lang/Class;Ljava/lang/Object;)V"), "constructor descriptor");
                reset(method);
                method.visitVarInsn(ALOAD, 0);
                method.visitVarInsn(ALOAD, 1);
                method.visitMethodInsn(INVOKESPECIAL, node.superName, "<init>", "(Ljava/lang/Class;)V", false);
                method.visitVarInsn(ALOAD, 0);
                method.visitVarInsn(ALOAD, 2);
                method.visitFieldInsn(PUTFIELD, OWNER, "obj", "Ljava/lang/Object;");
                method.visitInsn(RETURN);
                methods++;
            } else if (method.name.equals("addCapability")) {
                check(method.desc.equals("(Lnf;Lnet/minecraftforge/common/capabilities/ICapabilityProvider;)V"), "add descriptor");
                InsnList init = new InsnList();
                LabelNode ready = new LabelNode();
                init.add(new VarInsnNode(ALOAD, 0));
                init.add(new FieldInsnNode(GETFIELD, OWNER, "caps", MAP));
                init.add(new JumpInsnNode(IFNONNULL, ready));
                init.add(new VarInsnNode(ALOAD, 0));
                init.add(new MethodInsnNode(INVOKESTATIC, "com/google/common/collect/Maps", "newLinkedHashMap", "()Ljava/util/LinkedHashMap;", false));
                init.add(new FieldInsnNode(PUTFIELD, OWNER, "caps", MAP));
                init.add(new VarInsnNode(ALOAD, 0));
                init.add(new VarInsnNode(ALOAD, 0));
                init.add(new FieldInsnNode(GETFIELD, OWNER, "caps", MAP));
                init.add(new MethodInsnNode(INVOKESTATIC, "java/util/Collections", "unmodifiableMap", "(Ljava/util/Map;)Ljava/util/Map;", false));
                init.add(new FieldInsnNode(PUTFIELD, OWNER, "view", MAP));
                init.add(ready);
                method.instructions.insert(init);
                methods++;
            } else if (method.name.equals("getCapabilities")) {
                check(method.desc.equals("()Ljava/util/Map;"), "getter descriptor");
                reset(method);
                Label empty = new Label();
                method.visitVarInsn(ALOAD, 0);
                method.visitFieldInsn(GETFIELD, OWNER, "view", MAP);
                method.visitInsn(DUP);
                method.visitJumpInsn(IFNULL, empty);
                method.visitInsn(ARETURN);
                method.visitLabel(empty);
                method.visitInsn(POP);
                method.visitMethodInsn(INVOKESTATIC, "java/util/Collections", "emptyMap", "()Ljava/util/Map;", false);
                method.visitInsn(ARETURN);
                methods++;
            }
        }
        check(fields == 2 && methods == 3, "unexpected edit count");
        // No hierarchy lookup is needed: branch joins have identical reference types.
        ClassWriter writer = new ClassWriter(reader, ClassWriter.COMPUTE_FRAMES | ClassWriter.COMPUTE_MAXS);
        node.accept(writer);
        byte[] patched = writer.toByteArray();
        check(Arrays.equals(Arrays.copyOf(original, 8), Arrays.copyOf(patched, 8)), "class version changed");
        ClassNode verified = new ClassNode(ASM9);
        new ClassReader(patched).accept(verified, 0);
        for (MethodNode method : verified.methods) {
            new Analyzer<BasicValue>(new BasicVerifier()).analyze(OWNER, method);
            if (method.name.equals("<init>")) {
                for (AbstractInsnNode insn : method.instructions) {
                    check(insn.getOpcode() != NEW && !(insn instanceof MethodInsnNode &&
                        !((MethodInsnNode) insn).name.equals("<init>")), "allocating constructor");
                }
            }
        }
        Path output = Paths.get(args[1], OWNER + ".class");
        Files.createDirectories(output.getParent());
        Files.write(output, patched);
        System.out.println("ASM BasicVerifier: 4 methods passed; original major=" + reader.readUnsignedShort(6));
    }
}
