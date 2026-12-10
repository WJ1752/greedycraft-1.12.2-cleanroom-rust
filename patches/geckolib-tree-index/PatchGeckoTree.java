import java.nio.file.Files;
import java.nio.file.Path;
import java.util.jar.JarFile;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.*;
import org.objectweb.asm.tree.analysis.Analyzer;
import org.objectweb.asm.tree.analysis.BasicVerifier;

public final class PatchGeckoTree implements Opcodes {
    static final String TREE = "software/bernie/geckolib3/geo/raw/tree/RawGeometryTree";
    static final String HELPER = "software/bernie/geckolib3/geo/raw/tree/HierarchyIndex";
    public static void main(String[] args) throws Exception {
        Path output = Path.of(args[1]);
        try (JarFile jar = new JarFile(args[0])) {
            if (jar.getEntry(HELPER + ".class") != null) throw new IllegalStateException("Already patched");
            ClassNode type = JeiFoamPatchIO.read(jar, TREE);
            MethodNode parse = JeiFoamPatchIO.method(type, "parseHierarchy",
                    "(Lsoftware/bernie/geckolib3/geo/raw/pojo/RawGeoModel;Lnet/minecraft/util/ResourceLocation;)L" + TREE + ";");
            // Require the original traversal call; retain the complete original body as fallback.
            JeiFoamPatchIO.call(parse, TREE, "getGroupFromHierarchy");
            InsnList prefix = new InsnList();
            LabelNode fallback = new LabelNode();
            prefix.add(new VarInsnNode(ALOAD, 0));
            prefix.add(new MethodInsnNode(INVOKESTATIC, HELPER, "tryParse",
                    "(Lsoftware/bernie/geckolib3/geo/raw/pojo/RawGeoModel;)L" + TREE + ";", false));
            prefix.add(new InsnNode(DUP));
            prefix.add(new JumpInsnNode(IFNULL, fallback));
            prefix.add(new InsnNode(ARETURN));
            prefix.add(fallback);
            prefix.add(new FrameNode(F_SAME1, 0, null, 1, new Object[] { TREE }));
            prefix.add(new InsnNode(POP));
            parse.instructions.insert(prefix);
            JeiFoamPatchIO.write(type, output);
        }
        for (String name : new String[] { TREE, HELPER }) {
            ClassNode type = new ClassNode();
            new ClassReader(Files.readAllBytes(output.resolve(name + ".class"))).accept(type, 0);
            if (type.version != V1_8) throw new AssertionError("Expected Java 8: " + name);
            for (MethodNode method : type.methods) new Analyzer<>(new BasicVerifier()).analyze(name, method);
        }
        System.out.println("BasicVerifier: PASS, both runtime classes major 52");
    }
}
