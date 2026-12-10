import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.jar.JarFile;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.FieldInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.tree.analysis.Analyzer;
import org.objectweb.asm.tree.analysis.BasicVerifier;

/** Test-only transplant of the actual installed Cleanroom methods; no game starts. */
public final class PrepareWorldFixtures implements Opcodes {
    private static void transplant(JarFile reference, Path fixtures, String owner, String name, String desc)
            throws Exception {
        ClassNode original = JeiFoamPatchIO.read(reference, owner);
        MethodNode method = JeiFoamPatchIO.method(original, name, desc);
        if (name.equals("func_72732_a")) {
            for (AbstractInsnNode insn : method.instructions) {
                if (insn instanceof FieldInsnNode && ((FieldInsnNode) insn).name.equals("field_181024_n")) {
                    throw new IllegalStateException("Reference already handles global tiles; re-audit first");
                }
            }
        }
        ClassNode target = new ClassNode();
        new ClassReader(Files.readAllBytes(fixtures.resolve(owner + ".class"))).accept(target, 0);
        MethodNode placeholder = JeiFoamPatchIO.method(target, name, desc);
        target.methods.set(target.methods.indexOf(placeholder), method);
        JeiFoamPatchIO.write(target, fixtures);
        System.out.println("ACTUAL_BYTECODE " + owner + "." + name + desc);
    }

    public static void main(String[] args) throws Exception {
        Path fixtures = Paths.get(args[1]);
        try (JarFile reference = new JarFile(args[0])) {
            transplant(reference, fixtures, "net/minecraft/client/renderer/RenderGlobal", "func_72732_a",
                    "(Lnet/minecraft/client/multiplayer/WorldClient;)V");
            transplant(reference, fixtures, "net/minecraft/client/renderer/RenderGlobal", "func_181023_a",
                    "(Ljava/util/Collection;Ljava/util/Collection;)V");
            transplant(reference, fixtures, "net/minecraft/client/renderer/entity/RenderManager", "func_78717_a",
                    "(Lnet/minecraft/world/World;)V");
        }
        for (int i = 2; i < args.length; i++) {
            try (JarFile jar = new JarFile(args[i])) {
                ClassNode helper = JeiFoamPatchIO.read(jar, "com/mrcrayfish/furniture/client/MirrorWorldLifecycle");
                if (helper.version != V1_8) throw new IllegalStateException("Runtime helper must be major 52");
                for (MethodNode method : helper.methods) {
                    new Analyzer<>(new BasicVerifier()).analyze(helper.name, method);
                }
            }
        }
        System.out.println("ASM BasicVerifier PASS; runtime class major 52");
    }
}
