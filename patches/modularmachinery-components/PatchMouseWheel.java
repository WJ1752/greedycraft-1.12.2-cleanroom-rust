import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Iterator;
import java.util.Map;
import java.util.jar.Attributes;
import java.util.jar.JarFile;
import java.util.jar.Manifest;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.*;
import org.objectweb.asm.tree.analysis.Analyzer;
import org.objectweb.asm.tree.analysis.BasicVerifier;

/** Changes the wheel bridge only; Forge subscriptions and blueprint rendering stay intact. */
public final class PatchMouseWheel implements Opcodes {
    static final String HANDLER = "hellfirepvp/modularmachinery/client/ClientMouseJEIGuiEventHandler";
    static final String PREVIEW = "hellfirepvp/modularmachinery/common/integration/preview/StructurePreviewWrapper";
    static final String COMPAT = "greedycraft/modularmachinery/MouseWheelCompat";
    private static final String INPUT = "net/minecraftforge/client/event/GuiScreenEvent$MouseInputEvent$";

    public static void main(String[] args) throws Exception {
        if (args.length != 2) throw new IllegalArgumentException("Expected ModularMachinery.jar outputDirectory");
        Path root = Paths.get(args[1]);
        try (JarFile jar = new JarFile(args[0], false)) {
            ClassNode type = read(jar, HANDLER);
            MethodNode pre = method(type, "onMouseEventPre", "(L" + INPUT + "Pre;)V");
            MethodNode post = method(type, "onMouseEventPost", "(L" + INPUT + "Post;)V");
            MethodNode init = method(type, "<clinit>", "()V");
            boolean original = false;
            boolean patched = false;
            for (AbstractInsnNode insn : init.instructions) {
                if (insn instanceof LdcInsnNode && "event_dwheel".equals(((LdcInsnNode) insn).cst)) original = true;
                if (insn instanceof MethodInsnNode && COMPAT.equals(((MethodInsnNode) insn).owner)) patched = true;
            }
            if (type.version != V1_8 || original == patched) {
                throw new IllegalStateException("Unexpected ModularMachinery mouse handler bytecode");
            }
            clear(init);
            init.instructions.add(call("initialize", "()V"));
            init.instructions.add(new InsnNode(RETURN));

            clear(pre);
            // A cancelled input can omit Post. Restore any previous event before checking this GUI.
            pre.instructions.add(call("restore", "()V"));
            pre.instructions.add(new InsnNode(ICONST_0));
            pre.instructions.add(new FieldInsnNode(PUTSTATIC, HANDLER, "eventDWheelState", "I"));
            pre.instructions.add(new VarInsnNode(ALOAD, 1));
            pre.instructions.add(new MethodInsnNode(INVOKEVIRTUAL, INPUT + "Pre", "getGui",
                    "()Lnet/minecraft/client/gui/GuiScreen;", false));
            pre.instructions.add(new TypeInsnNode(INSTANCEOF, "mezz/jei/api/IRecipesGui"));
            LabelNode end = new LabelNode();
            pre.instructions.add(new JumpInsnNode(IFEQ, end));
            pre.instructions.add(new MethodInsnNode(INVOKESTATIC, "java/lang/System", "currentTimeMillis", "()J", false));
            pre.instructions.add(new FieldInsnNode(GETSTATIC, PREVIEW, "lastRenderMs", "J"));
            pre.instructions.add(new InsnNode(LSUB));
            pre.instructions.add(new LdcInsnNode(Long.valueOf(200L)));
            pre.instructions.add(new InsnNode(LCMP));
            pre.instructions.add(new JumpInsnNode(IFGT, end));
            pre.instructions.add(call("capture", "()I"));
            pre.instructions.add(new FieldInsnNode(PUTSTATIC, HANDLER, "eventDWheelState", "I"));
            pre.instructions.add(end);
            pre.instructions.add(new InsnNode(RETURN));

            clear(post);
            // Restore even when drawInfo already consumed eventDWheelState, including zero deltas.
            post.instructions.add(call("restore", "()V"));
            post.instructions.add(new InsnNode(RETURN));
            ClassWriter writer = new ClassWriter(ClassWriter.COMPUTE_FRAMES | ClassWriter.COMPUTE_MAXS);
            type.accept(writer);
            byte[] bytes = writer.toByteArray();
            ClassNode emitted = new ClassNode();
            new ClassReader(bytes).accept(emitted, 0);
            for (MethodNode m : emitted.methods) new Analyzer<org.objectweb.asm.tree.analysis.BasicValue>(
                    new BasicVerifier()).analyze(emitted.name, m);
            write(root.resolve(HANDLER + ".class"), bytes);

            // Changing a signed class invalidates vendor digests. Keep all non-signing metadata.
            Manifest manifest = jar.getManifest();
            clean(manifest.getMainAttributes());
            Iterator<Map.Entry<String, Attributes>> entries = manifest.getEntries().entrySet().iterator();
            while (entries.hasNext()) {
                Attributes attrs = entries.next().getValue();
                clean(attrs);
                if (attrs.isEmpty()) entries.remove();
            }
            ByteArrayOutputStream output = new ByteArrayOutputStream();
            manifest.write(output);
            write(root.resolve("META-INF/MANIFEST.MF"), output.toByteArray());
        }
    }

    static ClassNode read(JarFile jar, String name) throws Exception {
        try (InputStream input = jar.getInputStream(jar.getJarEntry(name + ".class"))) {
            ClassNode result = new ClassNode();
            new ClassReader(input).accept(result, 0);
            return result;
        }
    }

    static MethodNode method(ClassNode type, String name, String desc) {
        for (MethodNode method : type.methods) {
            if (method.name.equals(name) && method.desc.equals(desc)) return method;
        }
        throw new IllegalArgumentException("Missing method " + type.name + "." + name + desc);
    }

    private static MethodInsnNode call(String name, String desc) {
        return new MethodInsnNode(INVOKESTATIC, COMPAT, name, desc, false);
    }

    private static void clear(MethodNode method) {
        method.instructions.clear();
        method.tryCatchBlocks.clear();
        method.localVariables = null;
        method.visibleLocalVariableAnnotations = null;
        method.invisibleLocalVariableAnnotations = null;
    }

    private static void clean(Attributes attrs) {
        Iterator<Object> keys = attrs.keySet().iterator();
        while (keys.hasNext()) {
            String name = keys.next().toString().toUpperCase(java.util.Locale.ROOT);
            if (name.endsWith("-DIGEST") || name.contains("-DIGEST-") || name.equals("SIGNATURE-VERSION")) keys.remove();
        }
    }

    private static void write(Path path, byte[] bytes) throws Exception {
        Files.createDirectories(path.getParent());
        Files.write(path, bytes);
    }
}
