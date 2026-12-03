import java.nio.file.Path;
import java.util.jar.JarFile;

import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.*;

// Compile with JeiFoamPatchIO and ASM. Compile chunkgenlimiter/CompletedChunkLoads.java
// with --release 8, ASM, asm-tree and log4j-api into the same output directory.
// Update the installed core JAR with the two emitted classes and place that JAR
// in the outer mod as chunkgenlimiter-1.1-core.jar (Forge's ContainedDeps copy).
public final class PatchChunkGenLimiter implements Opcodes {
    private static final String PREFIX = "io/github/barteks2x/chunkgenlimiter/coremod/";
    private static final String VISITOR = "Lorg/objectweb/asm/MethodVisitor;";

    public static void main(String[] args) throws Exception {
        try (JarFile jar = new JarFile(args[0])) {
            ClassNode type = JeiFoamPatchIO.read(jar, PREFIX + "ChunkGenLimitTransformer$1");
            MethodNode visit = JeiFoamPatchIO.method(type, "visitMethod",
                    "(ILjava/lang/String;Ljava/lang/String;Ljava/lang/String;[Ljava/lang/String;)" + VISITOR);
            MethodInsnNode original = JeiFoamPatchIO.call(visit,
                    PREFIX + "ChunkGenLimitTransformer$1$1", "<init>");
            if (original.getNext().getOpcode() != ARETURN)
                throw new IllegalStateException("Unexpected tick visitor construction");
            visit.instructions.insert(original, new MethodInsnNode(INVOKESTATIC,
                    PREFIX + "CompletedChunkLoads", "wrap", "(" + VISITOR + ")" + VISITOR, false));
            JeiFoamPatchIO.write(type, Path.of(args[1]));
        }
    }
}
