import java.io.*;
import java.util.jar.*;
import org.objectweb.asm.*;
import org.objectweb.asm.util.*;

/** ASM-only inspection for development; never invokes javap. */
public final class InspectDiscovery {
    public static void main(String[] args) throws Exception {
        try (JarFile jar = new JarFile(args[0])) {
            for (int i = 1; i < args.length; i++) {
                new ClassReader(jar.getInputStream(jar.getJarEntry(args[i] + ".class")))
                        .accept(new TraceClassVisitor(new PrintWriter(System.out)), 0);
            }
        }
    }
}
