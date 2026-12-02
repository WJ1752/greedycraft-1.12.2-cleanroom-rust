import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.jar.JarFile;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.InsnList;
import org.objectweb.asm.tree.InsnNode;
import org.objectweb.asm.tree.LdcInsnNode;
import org.objectweb.asm.tree.MethodInsnNode;

/** Extends StellarCore 1.6.11's existing post-splash cleanup for CustomLoadingScreen 1.5.5. */
public final class PatchSplashLifecycle {
    private static final String ENTRY =
            "github/kasuminova/stellarcore/mixin/util/CustomLoadingScreenUtils.class";
    private static final String ORIGINAL =
            "4fb9b040e8d5aba169fce977d8c8b1e59605128622504e7907c071fbabaa81c4";

    public static void main(String[] args) throws Exception {
        if (args.length != 2) {
            throw new IllegalArgumentException("Usage: PatchSplashLifecycle <StellarCore.jar> <output.class>");
        }
        byte[] original;
        try (var jar = new JarFile(args[0]); var stream = jar.getInputStream(jar.getJarEntry(ENTRY))) {
            original = stream.readAllBytes();
        }
        var digest = MessageDigest.getInstance("SHA-256").digest(original);
        if (!HexFormat.of().formatHex(digest).equals(ORIGINAL)) {
            throw new IllegalArgumentException("Review the cleanup helper before patching another build");
        }

        var reader = new ClassReader(original);
        var helper = new ClassNode();
        reader.accept(helper, 0);
        var cleanup = helper.methods.stream()
                .filter(m -> m.name.equals("cleanCLSTextures") && m.desc.equals("()V"))
                .findFirst().orElseThrow();
        for (var instruction : cleanup.instructions) {
            if (instruction instanceof MethodInsnNode set && set.name.equals("setPrivateValue")) {
                // Forge has joined the splash thread and closed its shared GL context here.
                // The original write releases the rendering parts. Release the two font
                // renderers and the other startup-only Java state on that same success path.
                var release = new InsnList();
                release.add(new LdcInsnNode(Type.getObjectType("alexiil/mc/mod/load/ClsManager")));
                release.add(new InsnNode(Opcodes.ACONST_NULL));
                release.add(new InsnNode(Opcodes.ACONST_NULL));
                release.add(new LdcInsnNode("instance"));
                release.add(new MethodInsnNode(set.getOpcode(), set.owner, set.name, set.desc, set.itf));
                cleanup.instructions.insert(set, release);
                var writer = new ClassWriter(reader, 0);
                helper.accept(writer);
                Files.write(Path.of(args[1]), writer.toByteArray());
                return;
            }
        }
        throw new IllegalStateException("Missing original cleanup");
    }
}
