import java.nio.file.*;
import java.util.*;
import java.util.jar.JarFile;
import org.objectweb.asm.*;
import org.objectweb.asm.tree.*;
import org.objectweb.asm.tree.analysis.*;

public final class JeiStartupBytecodeTest implements Opcodes {
    public static void main(String[] args) throws Exception {
        Path root = Paths.get(args[1]);
        int methods = 0;
        for (String name : new String[] {"runtime/SubtypeRegistry",
                "plugins/vanilla/ingredients/item/ItemStackListFactory",
                "plugins/vanilla/crafting/CraftingRecipeChecker$CraftingRecipeValidator",
                "ingredients/IngredientRegistry", "ingredients/IngredientInformation",
                "ingredients/IngredientListElement", "recipes/RecipeMap"}) {
            ClassNode type = new ClassNode();
            new ClassReader(Files.readAllBytes(root.resolve("mezz/jei/" + name + ".class"))).accept(type, 0);
            if (type.version != V1_8) throw new AssertionError("Class version changed: " + name);
            for (MethodNode method : type.methods) {
                new Analyzer<BasicValue>(new BasicVerifier()).analyze(type.name, method);
                methods++;
            }
        }
        // Execute emitted bounded diagnostic helpers independently from client-only class dependencies.
        ClassNode probe = new ClassNode();
        probe.version = V1_8;
        probe.access = ACC_PUBLIC;
        probe.name = "DiagnosticProbe";
        probe.superName = "java/lang/Object";
        for (String[] pair : new String[][] {
                {"plugins/vanilla/crafting/CraftingRecipeChecker$CraftingRecipeValidator", "gc112$logKnownEmptyRecipe"},
                {"ingredients/IngredientRegistry", "gc112$logKnownMissingIngredient"}}) {
            ClassNode type = new ClassNode();
            new ClassReader(Files.readAllBytes(root.resolve("mezz/jei/" + pair[0] + ".class"))).accept(type, 0);
            MethodNode method = JeiFoamPatchIO.method(type, pair[1],
                    "(Lorg/apache/logging/log4j/Logger;Ljava/lang/String;Ljava/lang/Object;)V");
            method.access = ACC_PUBLIC | ACC_STATIC;
            probe.methods.add(method);
        }
        JeiFoamPatchIO.write(probe, Paths.get(args[2]));
        try (JarFile jar = new JarFile(args[0])) {
            ClassNode starter = JeiFoamPatchIO.read(jar, "mezz/jei/startup/JeiStarter");
            int disableCalls = 0;
            for (MethodNode method : starter.methods) for (AbstractInsnNode instruction : method.instructions) {
                if (instruction instanceof MethodInsnNode) {
                    MethodInsnNode call = (MethodInsnNode) instruction;
                    if ("mezz/jei/startup/StackHelper".equals(call.owner)
                            && "disableUidCache".equals(call.name)) disableCalls++;
                }
            }
            if (disableCalls != 1) throw new AssertionError("JEI cache release hook missing");
        }
        System.out.println("PASS bytecode classes=7 methods=" + methods
                + " ASM BasicVerifier release=8 original disableUidCache hook preserved");
    }
}
