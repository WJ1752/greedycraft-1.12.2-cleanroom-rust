import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.jar.JarFile;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.FieldInsnNode;
import org.objectweb.asm.tree.InsnNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.tree.VarInsnNode;
import org.objectweb.asm.tree.analysis.Analyzer;
import org.objectweb.asm.tree.analysis.BasicVerifier;

/**
 * Candidate fix for CLS 1.5.5's lazy font initialization during resource reload.
 * Reuses BakedConfig -> BakedRenderingPart -> BakedRender.preLoad and the existing
 * MinecraftDisplayerRenderer font cache. Does not change font lookup or rendering.
 *
 * Usage: PatchTextFontPreload <CustomLoadingScreen.jar> [output.class]
 * With one argument, transforms and verifies in memory only. Never edits a JAR.
 * Bytecode verification is not a game launch or proof of runtime acceptance.
 */
public final class PatchTextFontPreload {
    private static final String OWNER = "alexiil/mc/mod/load/baked/render/BakedTextRender";
    private static final String RENDERER = "alexiil/mc/mod/load/render/MinecraftDisplayerRenderer";
    private static final String ORIGINAL =
            "ae5fb74e18d1827f438ba7e9dc962b8496618d26f67af0936f2e4195b81bb306";
    private static final String DESCRIPTOR = "(L" + RENDERER + ";)V";

    public static void main(String[] args) throws Exception {
        if (args.length < 1 || args.length > 2) {
            throw new IllegalArgumentException("Usage: PatchTextFontPreload <CustomLoadingScreen.jar> [output.class]");
        }
        if (args.length == 2 && !args[1].endsWith(".class")) {
            throw new IllegalArgumentException("Output must be a separate .class file, never a JAR");
        }
        byte[] original;
        try (var jar = new JarFile(args[0]); var stream = jar.getInputStream(jar.getJarEntry(OWNER + ".class"))) {
            original = stream.readAllBytes();
        }
        if (!sha256(original).equals(ORIGINAL)) {
            throw new IllegalArgumentException("Review BakedTextRender before patching another build");
        }
        var reader = new ClassReader(original);
        var node = new ClassNode();
        reader.accept(node, 0);
        if (node.methods.stream().anyMatch(m -> m.name.equals("preLoad") && m.desc.equals(DESCRIPTOR))) {
            throw new IllegalStateException("A preLoad implementation already exists");
        }

        // MinecraftDisplayerRenderer's constructor calls config.preLoad on the
        // client thread, before background splash rendering can request a font.
        // fontTexture is final; fontRenderer reuses the existing cache thereafter.
        var preload = new MethodNode(Opcodes.ACC_PUBLIC, "preLoad", DESCRIPTOR, null, null);
        preload.instructions.add(new VarInsnNode(Opcodes.ALOAD, 0));
        preload.instructions.add(new VarInsnNode(Opcodes.ALOAD, 1));
        preload.instructions.add(new MethodInsnNode(
                Opcodes.INVOKESPECIAL, node.superName, "preLoad", DESCRIPTOR, false));
        preload.instructions.add(new VarInsnNode(Opcodes.ALOAD, 1));
        preload.instructions.add(new VarInsnNode(Opcodes.ALOAD, 0));
        preload.instructions.add(new FieldInsnNode(
                Opcodes.GETFIELD, OWNER, "fontTexture", "Ljava/lang/String;"));
        preload.instructions.add(new MethodInsnNode(Opcodes.INVOKEVIRTUAL, RENDERER,
                "fontRenderer", "(Ljava/lang/String;)Lnet/minecraft/client/gui/FontRenderer;", false));
        preload.instructions.add(new InsnNode(Opcodes.POP));
        preload.instructions.add(new InsnNode(Opcodes.RETURN));
        node.methods.add(preload);
        var writer = new ClassWriter(reader, ClassWriter.COMPUTE_MAXS);
        node.accept(writer);
        byte[] patched = writer.toByteArray();

        var verified = new ClassNode();
        new ClassReader(patched).accept(verified, 0);
        var hook = verified.methods.stream()
                .filter(m -> m.name.equals("preLoad") && m.desc.equals(DESCRIPTOR))
                .findFirst().orElseThrow();
        new Analyzer<>(new BasicVerifier()).analyze(OWNER, hook);
        if (args.length == 2) {
            Files.write(Path.of(args[1]), patched);
        }
        System.out.println("Verified candidate BakedTextRender.preLoad; SHA-256=" + sha256(patched));
        System.out.println(args.length == 1 ? "Dry run only; no files written" : "Wrote separate class only");
    }

    private static String sha256(byte[] bytes) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
    }
}
