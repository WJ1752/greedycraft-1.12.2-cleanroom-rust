import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.jar.JarFile;

import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.FrameNode;
import org.objectweb.asm.tree.InsnList;
import org.objectweb.asm.tree.InsnNode;
import org.objectweb.asm.tree.JumpInsnNode;
import org.objectweb.asm.tree.LabelNode;
import org.objectweb.asm.tree.LdcInsnNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.tree.VarInsnNode;

/** Bounded changes to the diagnostics observed in the wave-three reference log. */
public final class PatchJeiErrors implements Opcodes {
    private static final String LOGGER = "org/apache/logging/log4j/Logger";
    private static final String ONE_ARG = "(Ljava/lang/String;Ljava/lang/Object;)V";
    private static final String TWO_ARGS = "(Ljava/lang/String;Ljava/lang/Object;Ljava/lang/Object;)V";
    private static final String LOG_HELPER = "(L" + LOGGER + ";Ljava/lang/String;Ljava/lang/Object;)V";
    private static final String STACK = "net/minecraft/item/ItemStack";
    private static final String STACK_HELPER = "mezz/jei/startup/StackHelper";
    private static final String RECIPE_INFO = "Extra Utilities 2 extrautils2:shortcut_hopper "
            + "class com.rwtema.extrautils2.crafting.AlwaysLast$XUShapedRecipeAlwaysLast";
    private static final String[] REMOVAL_INFO = {
            "1xitem.item_broken_spawner@0 enderio:item_broken_spawner",
            "1xitem.forge.bucketFilled@0 forge:bucketfilled nbt:{Amount:1000,FluidName:\"hot_spring_water\","
                    + "display:{Name:\"任何装有温泉水 * 1 mB 的容器\"}}",
            "1xitem.forge.bucketFilled@0 forge:bucketfilled nbt:{Amount:1000,FluidName:\"sakura.hot_spring_water\","
                    + "display:{Name:\"任何装有温泉水 * 1 mB 的容器\"}}"
    };

    private PatchJeiErrors() {
    }

    public static void main(String[] args) throws Exception {
        if (args.length != 2) {
            throw new IllegalArgumentException("Usage: PatchJeiErrors source.jar class-output-directory");
        }
        try (JarFile source = new JarFile(args[0])) {
            patch(source, Paths.get(args[1]));
        }
    }

    /** Emit class files only; the caller owns packaging and the source JAR stays read-only. */
    public static void patch(JarFile source, Path output) throws Exception {
        ClassNode subtypes = JeiFoamPatchIO.read(source, "mezz/jei/runtime/SubtypeRegistry");
        MethodNode register = JeiFoamPatchIO.method(subtypes, "registerSubtypeInterpreter",
                "(Lnet/minecraft/item/Item;Lmezz/jei/api/ISubtypeRegistry$ISubtypeInterpreter;)V");
        diagnostic(register, "An interpreter is already registered for this item: {}", TWO_ARGS).name = "debug";

        ClassNode factory = JeiFoamPatchIO.read(source,
                "mezz/jei/plugins/vanilla/ingredients/item/ItemStackListFactory");
        MethodNode blocks = JeiFoamPatchIO.method(factory, "addBlockAndSubBlocks",
                "(L" + STACK_HELPER + ";Lnet/minecraft/block/Block;Ljava/util/List;Ljava/util/Set;)V");
        diagnostic(blocks, "Found empty subBlock of {}", ONE_ARG).name = "debug";
        MethodNode create = JeiFoamPatchIO.method(factory, "create",
                "(L" + STACK_HELPER + ";)Ljava/util/List;");
        diagnostic(create, "Found an empty itemStack from creative tab: {}", ONE_ARG).name = "debug";
        MethodNode add = JeiFoamPatchIO.method(factory, "addItemStack",
                "(L" + STACK_HELPER + ";L" + STACK + ";Ljava/util/List;Ljava/util/Set;)V");
        skipEmptyStack(add);

        ClassNode validator = JeiFoamPatchIO.read(source,
                "mezz/jei/plugins/vanilla/crafting/CraftingRecipeChecker$CraftingRecipeValidator");
        MethodNode validate = JeiFoamPatchIO.method(validator, "isRecipeValid",
                "(Lnet/minecraft/item/crafting/IRecipe;L" + STACK_HELPER + ";)Z");
        boundDiagnostic(validator, validate, "Recipe has no output. {}",
                "gc112$logKnownEmptyRecipe", new String[] {RECIPE_INFO});

        ClassNode registry = JeiFoamPatchIO.read(source, "mezz/jei/ingredients/IngredientRegistry");
        MethodNode remove = JeiFoamPatchIO.method(registry, "removeIngredientsAtRuntime",
                "(Lmezz/jei/api/recipe/IIngredientType;Ljava/util/Collection;"
                        + "Lmezz/jei/ingredients/IngredientFilter;)V");
        boundDiagnostic(registry, remove, "Could not find any matching ingredients to remove: {}",
                "gc112$logKnownMissingIngredient", REMOVAL_INFO);

        // Finish all shape checks before emitting anything. No search/plugin/client classes change.
        JeiFoamPatchIO.write(subtypes, output);
        JeiFoamPatchIO.write(factory, output);
        JeiFoamPatchIO.write(validator, output);
        JeiFoamPatchIO.write(registry, output);
    }

    private static MethodInsnNode diagnostic(MethodNode method, String message, String descriptor) {
        MethodInsnNode result = null;
        for (AbstractInsnNode insn : method.instructions) {
            if (!(insn instanceof LdcInsnNode) || !message.equals(((LdcInsnNode) insn).cst)) {
                continue;
            }
            MethodInsnNode logger = null;
            for (AbstractInsnNode next = insn.getNext(); next != null; next = next.getNext()) {
                if (next instanceof JumpInsnNode || next.getOpcode() == RETURN
                        || next.getOpcode() == IRETURN || next.getOpcode() == ATHROW) {
                    break;
                }
                if (next instanceof MethodInsnNode && LOGGER.equals(((MethodInsnNode) next).owner)) {
                    logger = (MethodInsnNode) next;
                    break;
                }
            }
            if (result != null || logger == null || logger.getOpcode() != INVOKEINTERFACE
                    || !logger.itf || !"error".equals(logger.name) || !descriptor.equals(logger.desc)) {
                throw new IllegalStateException("Unexpected diagnostic in " + method.name + ": " + message);
            }
            result = logger;
        }
        if (result == null) {
            throw new IllegalStateException("Missing diagnostic in " + method.name + ": " + message);
        }
        return result;
    }

    private static void skipEmptyStack(MethodNode method) {
        // Null still enters the original try/catch and keeps its existing failure diagnostic.
        LabelNode original = new LabelNode();
        InsnList guard = new InsnList();
        guard.add(new VarInsnNode(ALOAD, 2));
        guard.add(new JumpInsnNode(IFNULL, original));
        guard.add(new VarInsnNode(ALOAD, 2));
        guard.add(new MethodInsnNode(INVOKEVIRTUAL, STACK, "func_190926_b", "()Z", false));
        guard.add(new JumpInsnNode(IFEQ, original));
        guard.add(new InsnNode(RETURN));
        guard.add(original);
        guard.add(new FrameNode(F_SAME, 0, null, 0, null));
        method.instructions.insert(guard);
    }

    private static void boundDiagnostic(ClassNode owner, MethodNode method, String message,
            String helperName, String[] knownInfo) {
        for (MethodNode existing : owner.methods) {
            if (helperName.equals(existing.name)) {
                throw new IllegalStateException("Diagnostic helper already exists: " + helperName);
            }
        }
        MethodInsnNode logger = diagnostic(method, message, ONE_ARG);
        MethodNode helper = new MethodNode(ACC_PRIVATE | ACC_STATIC | ACC_SYNTHETIC,
                helperName, LOG_HELPER, null, null);
        LabelNode debug = new LabelNode();
        for (String info : knownInfo) {
            helper.instructions.add(new LdcInsnNode(info));
            helper.instructions.add(new VarInsnNode(ALOAD, 2));
            helper.instructions.add(new MethodInsnNode(INVOKEVIRTUAL, "java/lang/String",
                    "equals", "(Ljava/lang/Object;)Z", false));
            helper.instructions.add(new JumpInsnNode(IFNE, debug));
        }
        logAndReturn(helper, "error");
        helper.instructions.add(debug);
        helper.instructions.add(new FrameNode(F_SAME, 0, null, 0, null));
        logAndReturn(helper, "debug");
        owner.methods.add(helper);
        logger.setOpcode(INVOKESTATIC);
        logger.owner = owner.name;
        logger.name = helperName;
        logger.desc = LOG_HELPER;
        logger.itf = false;
    }

    private static void logAndReturn(MethodNode method, String level) {
        method.instructions.add(new VarInsnNode(ALOAD, 0));
        method.instructions.add(new VarInsnNode(ALOAD, 1));
        method.instructions.add(new VarInsnNode(ALOAD, 2));
        method.instructions.add(new MethodInsnNode(INVOKEINTERFACE, LOGGER, level, ONE_ARG, true));
        method.instructions.add(new InsnNode(RETURN));
    }
}
