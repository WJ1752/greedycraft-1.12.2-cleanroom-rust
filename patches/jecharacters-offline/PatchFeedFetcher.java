import greedycraft.abyssalcraft.SupporterListPlugin;
import java.nio.file.*;
import java.util.*;
import java.util.zip.*;
import org.objectweb.asm.*;
import org.objectweb.asm.tree.*;
import org.objectweb.asm.tree.analysis.*;

/** Apply the existing offline guard before JECharacters' IFMLLoadingPlugin is instantiated. */
public final class PatchFeedFetcher {
    public static void main(String[] args) throws Exception {
        String name = "me.towdium.jecharacters.util.FeedFetcher", entry = name.replace('.', '/') + ".class";
        byte[] before;
        try (ZipFile jar = new ZipFile(args[0])) {
            before = read(jar.getInputStream(jar.getEntry(entry)));
        }
        SupporterListPlugin transformer = new SupporterListPlugin();
        byte[] after = transformer.transform(name, name, before);
        if (!Arrays.equals(after, transformer.transform(name, name, after))) throw new AssertionError("Non-idempotent feed guard");
        ClassNode type = new ClassNode(); new ClassReader(after).accept(type, ClassReader.EXPAND_FRAMES);
        if (type.version != 52) throw new AssertionError("Feed is not Java 8");
        for (MethodNode method : type.methods) new Analyzer<BasicValue>(new BasicVerifier()).analyze(type.name, method);
        Path output = Paths.get(args[1]).resolve(entry); Files.createDirectories(output.getParent()); Files.write(output, after);
        System.out.println("PASS: early FeedFetcher uses the existing offline policy; ASM BasicVerifier; class major 52; idempotent");
    }
    private static byte[] read(java.io.InputStream input) throws Exception {
        try (java.io.InputStream source = input; java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream()) {
            byte[] buffer = new byte[4096]; for (int n; (n = source.read(buffer)) != -1;) out.write(buffer, 0, n); return out.toByteArray();
        }
    }
}
