import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Enumeration;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;
import org.objectweb.asm.*;

/** Explicitly mark the two locally modified, formerly signed mods as unsigned. */
public final class UnsignedModJar {
    private static final String MOD = "Lnet/minecraftforge/fml/common/Mod;";

    public static void main(String[] args) throws Exception {
        if (args[0].equals("--strip")) {
            try (JarFile jar = new JarFile(args[1])) {
                for (int i = 3; i < args.length; i++) {
                    ClassReader reader;
                    try (InputStream input = jar.getInputStream(jar.getJarEntry(args[i]))) {
                        reader = new ClassReader(input);
                    }
                    ClassWriter writer = new ClassWriter(reader, 0);
                    final int[] count = {0};
                    reader.accept(new ClassVisitor(Opcodes.ASM9, writer) {
                        @Override public AnnotationVisitor visitAnnotation(String desc, boolean visible) {
                            AnnotationVisitor next = super.visitAnnotation(desc, visible);
                            if (!desc.equals(MOD)) return next;
                            return new AnnotationVisitor(Opcodes.ASM9, next) {
                                @Override public void visit(String name, Object value) {
                                    if (name.equals("certificateFingerprint")) { count[0]++; return; }
                                    super.visit(name, value);
                                }
                            };
                        }
                    }, 0);
                    if (count[0] != 1) throw new IllegalStateException("Expected one Mod fingerprint: " + args[i]);
                    Path path = Paths.get(args[2]).resolve(args[i]);
                    Files.createDirectories(path.getParent());
                    Files.write(path, writer.toByteArray());
                }
            }
            return;
        }
        int entries = 0;
        final int[] expectedFingerprints = {0};
        try (JarFile jar = new JarFile(args[1], true)) {
            byte[] buffer = new byte[32768];
            Enumeration<JarEntry> iterator = jar.entries();
            while (iterator.hasMoreElements()) {
                JarEntry entry = iterator.nextElement();
                try (InputStream input = jar.getInputStream(entry)) {
                    while (input.read(buffer) != -1) {}
                }
                if (entry.getName().endsWith(".class")) {
                    try (InputStream input = jar.getInputStream(entry)) {
                        new ClassReader(input).accept(new ClassVisitor(Opcodes.ASM9) {
                            @Override public AnnotationVisitor visitAnnotation(String desc, boolean visible) {
                                if (!desc.equals(MOD)) return null;
                                return new AnnotationVisitor(Opcodes.ASM9) {
                                    @Override public void visit(String name, Object value) {
                                        if (name.equals("certificateFingerprint") && !value.equals(""))
                                            expectedFingerprints[0]++;
                                    }
                                };
                            }
                        }, ClassReader.SKIP_CODE | ClassReader.SKIP_DEBUG | ClassReader.SKIP_FRAMES);
                    }
                }
                if (entry.getName().equals("META-INF/fml_cache_annotation.json")) {
                    try (InputStream input = jar.getInputStream(entry)) {
                        String cache = new String(input.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
                        if (cache.contains("certificateFingerprint"))
                            throw new IllegalStateException("Stale certificate in FML annotation cache");
                    }
                }
                entries++;
            }
        }
        if (expectedFingerprints[0] != 0) throw new IllegalStateException("Unsigned mod still declares a certificate");
        System.out.println("PASS verified JarFile read of " + entries
                + " entries; invalid signatures=0; nonempty Mod fingerprints=0; stale FML fingerprints=0");
    }
}
