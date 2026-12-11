import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.jar.JarFile;
import org.objectweb.asm.*;
import org.objectweb.asm.tree.*;
import org.objectweb.asm.tree.analysis.*;

/** Surgical overlays on the installed classes; no replacement of earlier fixes. */
public final class PatchStartupBlitz implements Opcodes {
    static final String TRACKED = "slimeknights/tconstruct/smeltery/OredictMeltingIndex$TrackedMeltingList";
    static final String LISTENER = "io/github/phantamanta44/mekores/client/ClientEventListener";
    static final String ATLAS = "io/github/phantamanta44/mekores/client/CachedAtlas";

    static byte[] read(JarFile jar, String name) throws Exception {
        try (InputStream in = jar.getInputStream(jar.getJarEntry(name + ".class"))) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] b = new byte[8192];
            for (int n; (n = in.read(b)) != -1;) out.write(b, 0, n);
            return out.toByteArray();
        }
    }

    static void emit(byte[] original, MethodNode added, MethodNode changed, Path out) throws Exception {
        ClassReader reader = new ClassReader(original);
        ClassWriter writer = new ClassWriter(reader, ClassWriter.COMPUTE_MAXS);
        reader.accept(new ClassVisitor(ASM9, writer) {
            @Override public MethodVisitor visitMethod(int a, String n, String d, String s, String[] e) {
                if (changed != null && n.equals(changed.name) && d.equals(changed.desc)) {
                    changed.accept(cv); return null;
                }
                return super.visitMethod(a, n, d, s, e);
            }
            @Override public void visitEnd() {
                if (added != null) added.accept(cv);
                super.visitEnd();
            }
        }, 0);
        byte[] result = writer.toByteArray();
        ClassNode check = new ClassNode();
        new ClassReader(result).accept(check, 0);
        if (check.version != V1_8) throw new IllegalStateException("Expected runtime class major 52");
        for (MethodNode m : check.methods)
            new Analyzer<BasicValue>(new BasicVerifier()).analyze(check.name, m);
        Path target = out.resolve(check.name + ".class");
        Files.createDirectories(target.getParent()); Files.write(target, result);
    }

    static void melting(JarFile jar, Path out) throws Exception {
        byte[] bytes = read(jar, TRACKED);
        ClassNode type = new ClassNode(); new ClassReader(bytes).accept(type, 0);
        for (MethodNode m : type.methods) if (m.name.equals("toArray"))
            throw new IllegalStateException("Already has a toArray override; review current input");
        // ImmutableList.copyOf(Collection) calls toArray(). AbstractList's inherited
        // iterator calls get(i), quadratic when its delegate is TConstruct's LinkedList.
        MethodNode array = new MethodNode(ACC_PUBLIC, "toArray", "()[Ljava/lang/Object;", null, null);
        array.visitVarInsn(ALOAD, 0);
        array.visitFieldInsn(GETFIELD, TRACKED, "delegate", "Ljava/util/List;");
        array.visitMethodInsn(INVOKEINTERFACE, "java/util/List", "toArray", "()[Ljava/lang/Object;", true);
        array.visitInsn(ARETURN);
        emit(bytes, array, null, out);
        bytes = Files.readAllBytes(out.resolve(TRACKED + ".class"));
        array = new MethodNode(ACC_PUBLIC, "toArray", "([Ljava/lang/Object;)[Ljava/lang/Object;",
                "<T:Ljava/lang/Object;>([TT;)[TT;", null);
        array.visitVarInsn(ALOAD, 0);
        array.visitFieldInsn(GETFIELD, TRACKED, "delegate", "Ljava/util/List;");
        array.visitVarInsn(ALOAD, 1);
        array.visitMethodInsn(INVOKEINTERFACE, "java/util/List", "toArray",
                "([Ljava/lang/Object;)[Ljava/lang/Object;", true);
        array.visitInsn(ARETURN);
        emit(bytes, array, null, out);
    }

    static void atlas(JarFile jar, Path out) throws Exception {
        byte[] bytes = read(jar, LISTENER);
        ClassNode type = new ClassNode(); new ClassReader(bytes).accept(type, 0);
        MethodNode method = null;
        for (MethodNode m : type.methods) if (m.name.equals("onTextureStitch")) method = m;
        if (method == null) throw new IllegalStateException("Missing stitch listener");
        AbstractInsnNode start = null, stop = null;
        int direct = 0, download = 0, copy = 0;
        for (AbstractInsnNode n : method.instructions) {
            if (!(n instanceof MethodInsnNode)) continue;
            MethodInsnNode call = (MethodInsnNode) n;
            if (call.owner.equals("java/nio/ByteBuffer") && call.name.equals("allocateDirect")) {
                direct++; start = call;
                for (int i = 0; i < 5; i++) start = start.getPrevious();
            }
            if (call.owner.equals("org/lwjgl/opengl/GL11") && call.name.equals("glGetTexImage")) download++;
            if (call.owner.equals("java/nio/IntBuffer") && call.name.equals("get")
                    && call.desc.equals("([I)Ljava/nio/IntBuffer;")) {
                copy++; stop = call.getNext();
            }
        }
        if (direct != 1 || download != 1 || copy != 1 || start == null || stop == null
                || start.getOpcode() != ICONST_4 || stop.getOpcode() != POP)
            throw new IllegalStateException("Unrecognized atlas download shape");
        for (AbstractInsnNode n = start; ; ) {
            AbstractInsnNode next = n.getNext(); boolean end = n == stop;
            method.instructions.remove(n); if (end) { stop = next; break; } n = next;
        }
        // LWJGL 3's native int[] overload writes the same bytes straight to the sole
        // retained heap array. Integer.reverseBytes preserves the old BIG_ENDIAN
        // ByteBuffer.asIntBuffer interpretation on little-endian machines.
        InsnList replacement = new InsnList();
        replacement.add(new VarInsnNode(ILOAD, 2));
        replacement.add(new VarInsnNode(ILOAD, 3));
        replacement.add(new MethodInsnNode(INVOKESTATIC,
                "greedycraft/startupblitz/AtlasReadback", "read", "(II)[I", false));
        replacement.add(new VarInsnNode(ASTORE, 4));
        replacement.add(new TypeInsnNode(NEW, ATLAS)); replacement.add(new InsnNode(DUP));
        replacement.add(new VarInsnNode(ALOAD, 4)); replacement.add(new VarInsnNode(ILOAD, 2));
        replacement.add(new MethodInsnNode(INVOKESPECIAL, ATLAS, "<init>", "([II)V", false));
        replacement.add(new FieldInsnNode(PUTSTATIC, LISTENER, "cachedAtlas", "L" + ATLAS + ";"));
        method.instructions.insertBefore(stop, replacement);
        // Slot 4 is dead at the original merge/handler frames. Keep all frames,
        // event annotations, GL binding, logging, error handling and cache eviction.
        if (method.localVariables != null) method.localVariables.removeIf(v -> v.index == 4);
        emit(bytes, null, method, out);
    }

    static void resource(JarFile jar, Path out) throws Exception {
        String name = "greedycraft/resourcefastpath/ResourceFastpathPlugin";
        byte[] bytes = read(jar, name);
        ClassNode type = new ClassNode(); new ClassReader(bytes).accept(type, 0);
        MethodNode method = null;
        for (MethodNode m : type.methods) if (m.name.equals("injectData")) method = m;
        if (method == null) throw new IllegalStateException("Missing injectData");
        for (AbstractInsnNode n : method.instructions) if (n.getOpcode() == INVOKESTATIC)
            throw new IllegalStateException("injectData changed; review installed plugin");
        method.instructions.insert(new MethodInsnNode(INVOKESTATIC,
                "greedycraft/resourcefastpath/ImageCachePolicy", "configure", "()V", false));
        emit(bytes, null, method, out);
    }

    public static void main(String[] args) throws Exception {
        try (JarFile jar = new JarFile(args[1])) {
            if (args[0].equals("melting")) melting(jar, Paths.get(args[2]));
            else if (args[0].equals("atlas")) atlas(jar, Paths.get(args[2]));
            else if (args[0].equals("resource")) resource(jar, Paths.get(args[2]));
            else throw new IllegalArgumentException(args[0]);
        }
    }
}
