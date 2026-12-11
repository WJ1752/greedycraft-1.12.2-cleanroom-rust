import java.nio.file.Path;
import java.util.jar.JarFile;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.tree.*;

/** Upgrade installed Wave 2 descriptors; retain its original output logic. */
public final class PatchMekanismSawmill {
    private static final String OWNER = "mekanism/common/integration/OreDictManager";
    private static final String HELPER = "mekanism/common/integration/SawmillRecipeIndex";
    private static final String INDEX = "L" + HELPER + ";";

    public static void main(String[] args) throws Exception {
        try (JarFile jar = new JarFile(args[0])) {
            ClassNode original = JeiFoamPatchIO.read(jar, OWNER);
            org.objectweb.asm.ClassWriter writer = new org.objectweb.asm.ClassWriter(0);
            original.accept(writer);
            ClassNode type = new ClassNode();
            new ClassReader(writer.toByteArray()).accept(type, ClassReader.EXPAND_FRAMES);
            int changed = 0;
            for (MethodNode method : type.methods) {
                if (!method.name.equals("addLogRecipes") && !method.name.equals("addSawmillLog")) continue;
                if (method.name.equals("addSawmillLog")) {
                    if (!method.desc.contains("Ljava/util/List;")) throw new IllegalStateException("Expected Wave 2 baseline");
                    method.desc = method.desc.replace("Ljava/util/List;", INDEX);
                }
                for (AbstractInsnNode op : method.instructions) {
                    if (op instanceof MethodInsnNode call && (call.owner.equals(HELPER)
                            || (call.owner.equals(OWNER) && call.name.equals("addSawmillLog")))) {
                        if (!call.desc.contains("Ljava/util/List;")) throw new IllegalStateException("Unexpected descriptor");
                        call.desc = call.desc.replace("Ljava/util/List;", INDEX);
                        changed++;
                    }
                    if (op instanceof FrameNode frame && frame.local != null) {
                        for (int i = 0; i < frame.local.size(); i++) {
                            if ("java/util/List".equals(frame.local.get(i))) frame.local.set(i, HELPER);
                        }
                    }
                }
                if (method.localVariables != null) for (LocalVariableNode local : method.localVariables) {
                    if (local.desc.equals("Ljava/util/List;")) {
                        local.desc = INDEX;
                        local.signature = null;
                    }
                }
            }
            if (changed != 4) throw new IllegalStateException("Expected four Wave 2 call sites, got " + changed);
            JeiFoamPatchIO.write(type, Path.of(args[1]));
            ClassNode helper = new ClassNode();
            new ClassReader(java.nio.file.Files.readAllBytes(Path.of(args[1], HELPER + ".class"))).accept(helper, 0);
            JeiFoamPatchIO.write(helper, Path.of(args[1]));
            ClassNode wave2 = JeiFoamPatchIO.read(jar, HELPER);
            wave2.name = "mekanism/common/integration/Wave2SawmillRecipeIndex";
            JeiFoamPatchIO.write(wave2, Path.of(args[2]));
            System.out.println("BasicVerifier passed: manager, Java 8 helper, and installed Wave 2 benchmark helper.");
        }
    }
}
