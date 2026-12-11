import java.nio.file.*;
import java.util.*;
import java.util.jar.*;
import org.objectweb.asm.*;
import org.objectweb.asm.tree.*;
import org.objectweb.asm.tree.analysis.*;

public final class PatchTurbo implements Opcodes {
    static final String BOOT = "top/outlands/foundation/boot/";
    static final String DIRECT = BOOT + "DirectZipClassReader";
    static final String FAST = "guichaguri/betterfps/tweaker/FastMapping";
    static InsnList reader(String owner) {
        InsnList list = new InsnList();
        list.add(new VarInsnNode(ALOAD, 0));
        list.add(new FieldInsnNode(GETFIELD, owner, "gc112$directZip", "L" + DIRECT + ";"));
        return list;
    }
    static void patch(ClassNode c) {
        if (c.name.endsWith("/ActualClassLoader")) {
            c.fields.add(new FieldNode(ACC_PRIVATE | ACC_FINAL, "gc112$directZip", "L" + DIRECT + ";", null, null));
            for (MethodNode m : c.methods) {
                if (m.name.equals("<init>")) for (AbstractInsnNode n : m.instructions.toArray()) if (n.getOpcode() == RETURN) {
                    InsnList init = new InsnList();
                    init.add(new VarInsnNode(ALOAD, 0)); init.add(new TypeInsnNode(NEW, DIRECT)); init.add(new InsnNode(DUP));
                    init.add(new MethodInsnNode(INVOKESPECIAL, DIRECT, "<init>", "()V", false));
                    init.add(new FieldInsnNode(PUTFIELD, c.name, "gc112$directZip", "L" + DIRECT + ";"));
                    m.instructions.insertBefore(n, init);
                }
                if (m.name.equals("gc112$releaseJarResourceIndex") || m.name.equals("close")) {
                    InsnList clear = reader(c.name);
                    clear.add(new MethodInsnNode(INVOKEVIRTUAL, DIRECT, "clear", "()V", false));
                    m.instructions.insert(clear);
                }
                for (AbstractInsnNode n : m.instructions.toArray()) if (n instanceof MethodInsnNode) {
                    MethodInsnNode call = (MethodInsnNode) n;
                    if (m.name.equals("getClassBytes") && call.owner.equals("java/net/URL") && call.name.equals("openStream")) {
                        m.instructions.insertBefore(n, reader(c.name));
                        m.instructions.set(n, new MethodInsnNode(INVOKESTATIC, DIRECT, "stream", "(Ljava/net/URL;L" + DIRECT + ";)Ljava/io/InputStream;", false));
                    }
                    if (m.name.equals("findCodeSourceConnectionFor") && call.owner.equals("java/net/URL") && call.name.equals("openConnection")) {
                        m.instructions.insertBefore(n, reader(c.name));
                        m.instructions.set(n, new MethodInsnNode(INVOKESTATIC, DIRECT, "connection", "(Ljava/net/URL;L" + DIRECT + ";)Ljava/net/URLConnection;", false));
                    }
                }
                if (m.name.equals("readFully")) {
                    LabelNode original = new LabelNode();
                    InsnList fast = new InsnList();
                    fast.add(new VarInsnNode(ALOAD, 1)); fast.add(new TypeInsnNode(INSTANCEOF, DIRECT + "$Bytes"));
                    fast.add(new JumpInsnNode(IFEQ, original));
                    fast.add(new VarInsnNode(ALOAD, 1)); fast.add(new TypeInsnNode(CHECKCAST, DIRECT + "$Bytes"));
                    fast.add(new FieldInsnNode(GETFIELD, DIRECT + "$Bytes", "bytes", "[B")); fast.add(new InsnNode(ARETURN));
                    fast.add(original); fast.add(new FrameNode(F_SAME, 0, null, 0, null)); m.instructions.insert(fast);
                }
            }
        } else if (c.name.endsWith("/Mappings")) {
            c.fields.add(new FieldNode(ACC_PRIVATE | ACC_FINAL, "gc112$fastMapping", "L" + FAST + ";", null, null));
            for (MethodNode m : c.methods) {
                if (m.name.equals("<init>")) for (AbstractInsnNode n : m.instructions.toArray()) if (n.getOpcode() == RETURN) {
                    InsnList init = new InsnList();
                    init.add(new VarInsnNode(ALOAD, 0)); init.add(new TypeInsnNode(NEW, FAST)); init.add(new InsnNode(DUP));
                    init.add(new MethodInsnNode(INVOKESPECIAL, FAST, "<init>", "()V", false));
                    init.add(new FieldInsnNode(PUTFIELD, c.name, "gc112$fastMapping", "L" + FAST + ";")); m.instructions.insertBefore(n, init);
                }
                if (m.name.equals("is") && m.desc.equals("(Ljava/lang/String;)Z")) {
                    m.instructions.clear(); m.tryCatchBlocks.clear(); if (m.localVariables != null) m.localVariables.clear();
                    InsnList body = m.instructions;
                    body.add(new VarInsnNode(ALOAD, 0)); body.add(new FieldInsnNode(GETFIELD, c.name, "gc112$fastMapping", "L" + FAST + ";"));
                    for (String field : new String[]{"deobfName", "obfName"}) { body.add(new VarInsnNode(ALOAD, 0)); body.add(new FieldInsnNode(GETFIELD, c.name, field, "Ljava/lang/String;")); }
                    body.add(new VarInsnNode(ALOAD, 1));
                    body.add(new MethodInsnNode(INVOKEVIRTUAL, FAST, "matches", "(Ljava/lang/String;Ljava/lang/String;Ljava/lang/String;)Z", false)); body.add(new InsnNode(IRETURN));
                }
            }
        }
    }
    public static void main(String[] args) throws Exception {
        Path out = Paths.get(args[1]);
        try (JarFile jar = new JarFile(args[0])) {
            for (int i = 2; i < args.length; i++) {
                byte[] original = jar.getInputStream(jar.getJarEntry(args[i])).readAllBytes();
                ClassReader r = new ClassReader(original); ClassNode c = new ClassNode(); r.accept(c, 0); patch(c);
                ClassWriter w = new ClassWriter(r, ClassWriter.COMPUTE_MAXS); c.accept(w);
                byte[] bytes = w.toByteArray(); verify(bytes);
                Path target = out.resolve(args[i]); Files.createDirectories(target.getParent()); Files.write(target, bytes);
            }
        }
    }
    static void verify(byte[] bytes) throws Exception {
        ClassNode c = new ClassNode(); new ClassReader(bytes).accept(c, 0);
        for (MethodNode m : c.methods) if ((m.access & (ACC_ABSTRACT | ACC_NATIVE)) == 0) new Analyzer<>(new BasicVerifier()).analyze(c.name, m);
    }
}
