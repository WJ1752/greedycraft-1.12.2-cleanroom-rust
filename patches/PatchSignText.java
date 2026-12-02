import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.List;
import java.util.jar.JarFile;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.tree.AnnotationNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.MethodNode;

/** Emits the one replacement class for the pack's OptiRefine 0.3.0-alpha JAR. */
public final class PatchSignText {
    private static final String ENTRY =
            "mods/Hileb/optirefine/mixin/defaults/minecraft/client/renderer/tileentity/MixinTileEntitySignRenderer.class";
    private static final String ORIGINAL = "05cdb160c697ed241b546f18504fd052c27119c47a8516f1d83ab6d7f91600f7";

    private static AnnotationNode constant(String selector) {
        var at = new AnnotationNode("Lorg/spongepowered/asm/mixin/injection/At;");
        at.visit("value", "CONSTANT");
        var args = at.visitArray("args");
        args.visit(null, selector);
        args.visitEnd();
        return at;
    }

    public static void main(String[] args) throws Exception {
        if (args.length != 2) {
            throw new IllegalArgumentException("Usage: PatchSignText <input.jar> <output.class>");
        }
        byte[] original;
        try (var jar = new JarFile(args[0]); var stream = jar.getInputStream(jar.getJarEntry(ENTRY))) {
            original = stream.readAllBytes();
        }
        if (!HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(original)).equals(ORIGINAL)) {
            throw new IllegalArgumentException("Unexpected input mixin. Review its injector before patching.");
        }
        var reader = new ClassReader(original);
        var mixin = new ClassNode();
        reader.accept(mixin, 0);
        MethodNode handler = mixin.methods.stream()
                .filter(m -> m.name.equals("optiRefine$cullDistantSignText"))
                .findFirst().orElseThrow();
        AnnotationNode injector = handler.visibleAnnotations.stream()
                .filter(a -> a.desc.equals("Lcom/llamalad7/mixinextras/injector/ModifyExpressionValue;"))
                .findFirst().orElseThrow();

        // Text plane Z offset precedes the text gate. The line wrapping width follows it.
        // These anchors also survive obfuscation and the existing drawString redirect.
        var slice = new AnnotationNode("Lorg/spongepowered/asm/mixin/injection/Slice;");
        slice.values = List.of("from", constant("floatValue=0.046666667"), "to", constant("intValue=90"));
        injector.values.addAll(List.of("slice", List.of(slice), "require", 1, "allow", 1));
        var writer = new ClassWriter(reader, 0);
        mixin.accept(writer);
        Files.write(Path.of(args[1]), writer.toByteArray());
    }
}
