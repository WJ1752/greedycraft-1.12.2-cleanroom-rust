import java.nio.file.*;
import java.util.jar.JarFile;
import org.objectweb.asm.*;
import org.objectweb.asm.tree.*;
import org.objectweb.asm.tree.analysis.*;

public final class VerifyWave4 implements Opcodes {
    public static void main(String[] args) throws Exception {
        int methods = 0;
        Path output = Paths.get(args[1]);
        try (JarFile jar = new JarFile(args[0])) {
            for (int i = 2; i < args.length - 1; i++) {
                ClassNode type = JeiFoamPatchIO.read(jar, args[i].replace(".class", ""));
                if (type.version != V1_8) throw new AssertionError(type.name + " version");
                for (MethodNode method : type.methods) {
                    new Analyzer<BasicValue>(new BasicVerifier()).analyze(type.name, method);
                    methods++;
                }
            }
            emitRegistration(jar, output, "NewRegistrationProbe");
            ClassNode probe = new ClassNode();
            probe.version = V1_8;
            probe.access = ACC_PUBLIC;
            probe.name = "DiagnosticProbe";
            probe.superName = "java/lang/Object";
            for (String[] pair : new String[][] {
                    {"plugins/vanilla/crafting/CraftingRecipeChecker$CraftingRecipeValidator", "gc112$logKnownEmptyRecipe"},
                    {"ingredients/IngredientRegistry", "gc112$logKnownMissingIngredient"}}) {
                ClassNode type = JeiFoamPatchIO.read(jar, "mezz/jei/" + pair[0]);
                MethodNode method = JeiFoamPatchIO.method(type, pair[1],
                        "(Lorg/apache/logging/log4j/Logger;Ljava/lang/String;Ljava/lang/Object;)V");
                method.access = ACC_PUBLIC | ACC_STATIC;
                probe.methods.add(method);
            }
            JeiFoamPatchIO.write(probe, output);
        }
        try (JarFile jar = new JarFile(args[args.length - 1])) {
            emitRegistration(jar, output, "BaselineRegistrationProbe");
        }
        System.out.println("PASS ASM BasicVerifier methods=" + methods + " class major=52");
    }

    private static void emitRegistration(JarFile jar, Path out, String name) throws Exception {
        ClassNode type = JeiFoamPatchIO.read(jar, "mezz/jei/startup/ModRegistry");
        MethodNode add = JeiFoamPatchIO.method(type, "addRecipes", "(Ljava/util/Collection;Ljava/lang/String;)V");
        ClassNode probe = new ClassNode();
        probe.version = V1_8;
        probe.access = ACC_PUBLIC;
        probe.name = name;
        probe.superName = "java/lang/Object";
        probe.fields.add(new FieldNode(ACC_PUBLIC, "recipes", "Lmezz/jei/collect/ListMultiMap;", null, null));
        probe.fields.add(new FieldNode(ACC_PUBLIC, "recipeCategoryUids", "Ljava/util/Set;", null, null));
        for (AbstractInsnNode insn : add.instructions) if (insn instanceof FieldInsnNode) {
            FieldInsnNode field = (FieldInsnNode) insn;
            if (field.owner.equals(type.name)) field.owner = name;
        }
        probe.methods.add(add);
        MethodNode ctor = new MethodNode(ACC_PUBLIC, "<init>", "()V", null, null);
        ctor.instructions.add(new VarInsnNode(ALOAD, 0));
        ctor.instructions.add(new MethodInsnNode(INVOKESPECIAL, "java/lang/Object", "<init>", "()V", false));
        ctor.instructions.add(new InsnNode(RETURN));
        probe.methods.add(ctor);
        JeiFoamPatchIO.write(probe, out);
    }
}
