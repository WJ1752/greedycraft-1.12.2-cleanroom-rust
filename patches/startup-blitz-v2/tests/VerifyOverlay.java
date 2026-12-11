import java.io.InputStream;
import java.util.jar.JarFile;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.tree.analysis.Analyzer;
import org.objectweb.asm.tree.analysis.BasicValue;
import org.objectweb.asm.tree.analysis.BasicVerifier;

public final class VerifyOverlay {
    public static void main(String[] args) throws Exception {
        int methods = 0;
        for (int i = 0; i < args.length; i += 2) try (JarFile jar = new JarFile(args[i]);
                InputStream in = jar.getInputStream(jar.getJarEntry(args[i + 1]))) {
            ClassNode type = new ClassNode(); new ClassReader(in).accept(type, 0);
            if (type.version != 52) throw new AssertionError("Runtime major != 52");
            for (MethodNode m : type.methods) {
                new Analyzer<BasicValue>(new BasicVerifier()).analyze(type.name, m); methods++;
            }
            System.out.println("PASS ASM BasicVerifier major=52 " + type.name);
        }
        System.out.println("PASS ASM verified methods=" + methods);
    }
}
