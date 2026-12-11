import java.nio.file.Path;
import java.util.jar.JarFile;

import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.FieldInsnNode;
import org.objectweb.asm.tree.InsnList;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.tree.VarInsnNode;

/** Reuse the UID already calculated by RecipeMap without changing its indexes. */
public final class PatchJeiRecipeIndex implements Opcodes {
    private static final String RECIPE_MAP = "mezz/jei/recipes/RecipeMap";
    private static final String CATEGORY = "Lmezz/jei/api/recipe/IRecipeCategory;";
    private static final String WRAPPER = "Lmezz/jei/api/recipe/IRecipeWrapper;";
    private static final String HELPER = "mezz/jei/api/ingredients/IIngredientHelper";
    private static final String MULTIMAP = "Lmezz/jei/collect/ListMultiMap;";
    private static final String HELPERS = "mezz/jei/recipes/RecipeIndexHelpers";

    private PatchJeiRecipeIndex() {
    }

    public static void patch(JarFile source, Path output) throws Exception {
        ClassNode type = JeiFoamPatchIO.read(source, RECIPE_MAP);
        MethodNode method = JeiFoamPatchIO.method(type, "addRecipe",
                "(" + WRAPPER + CATEGORY
                        + "Lmezz/jei/api/recipe/IIngredientType;Ljava/util/List;)V");
        MethodInsnNode uidCall = uniqueCall(method, HELPER, "getUniqueId",
                "(Ljava/lang/Object;)Ljava/lang/String;");
        MethodInsnNode categoryCall = uniqueCall(method, RECIPE_MAP, "addRecipeCategory",
                "(" + CATEGORY + "Ljava/lang/Object;L" + HELPER + ";)V");

        VarInsnNode helperLoad = load(previousCode(categoryCall));
        VarInsnNode ingredientLoad = load(previousCode(helperLoad));
        VarInsnNode categoryLoad = load(previousCode(ingredientLoad));
        VarInsnNode receiverLoad = load(previousCode(categoryLoad));
        AbstractInsnNode uidStore = nextCode(uidCall);
        VarInsnNode uidIngredientLoad = load(previousCode(uidCall));
        VarInsnNode uidHelperLoad = load(previousCode(uidIngredientLoad));
        if (!(uidStore instanceof VarInsnNode) || uidStore.getOpcode() != ASTORE
                || receiverLoad.var != 0 || categoryLoad.var != 2
                || helperLoad.var != uidHelperLoad.var
                || ingredientLoad.var != uidIngredientLoad.var
                || !comesBefore(uidStore, receiverLoad)) {
            throw new IllegalArgumentException("Unexpected RecipeMap UID/category bytecode");
        }

        // Only the final call changes. Subtype expansion, UID de-duplication,
        // per-UID wrapper ArrayLists, and all public lookup/update methods stay intact.
        InsnList replacement = new InsnList();
        replacement.add(new VarInsnNode(ALOAD, 0));
        replacement.add(new FieldInsnNode(GETFIELD, RECIPE_MAP, "categoryUidMap", MULTIMAP));
        replacement.add(new VarInsnNode(ALOAD, categoryLoad.var));
        replacement.add(new VarInsnNode(ALOAD, ((VarInsnNode) uidStore).var));
        replacement.add(new MethodInsnNode(INVOKESTATIC, HELPERS, "addRecipeCategory",
                "(" + MULTIMAP + CATEGORY + "Ljava/lang/String;)V", false));
        method.instructions.insertBefore(receiverLoad, replacement);
        method.instructions.remove(receiverLoad);
        method.instructions.remove(categoryLoad);
        method.instructions.remove(ingredientLoad);
        method.instructions.remove(helperLoad);
        method.instructions.remove(categoryCall);
        JeiFoamPatchIO.write(type, output);
    }

    private static MethodInsnNode uniqueCall(MethodNode method, String owner, String name, String desc) {
        MethodInsnNode result = null;
        for (AbstractInsnNode instruction : method.instructions) {
            if (instruction instanceof MethodInsnNode) {
                MethodInsnNode call = (MethodInsnNode) instruction;
                if (owner.equals(call.owner) && name.equals(call.name) && desc.equals(call.desc)) {
                    if (result != null) {
                        throw new IllegalArgumentException("Ambiguous RecipeMap call: " + name);
                    }
                    result = call;
                }
            }
        }
        if (result == null) {
            throw new IllegalArgumentException("Missing RecipeMap call: " + name);
        }
        return result;
    }

    private static VarInsnNode load(AbstractInsnNode instruction) {
        if (!(instruction instanceof VarInsnNode) || instruction.getOpcode() != ALOAD) {
            throw new IllegalArgumentException("Expected RecipeMap reference load");
        }
        return (VarInsnNode) instruction;
    }

    private static AbstractInsnNode previousCode(AbstractInsnNode instruction) {
        AbstractInsnNode previous = instruction.getPrevious();
        while (previous != null && previous.getOpcode() < 0) {
            previous = previous.getPrevious();
        }
        return previous;
    }

    private static AbstractInsnNode nextCode(AbstractInsnNode instruction) {
        AbstractInsnNode next = instruction.getNext();
        while (next != null && next.getOpcode() < 0) {
            next = next.getNext();
        }
        return next;
    }

    private static boolean comesBefore(AbstractInsnNode first, AbstractInsnNode second) {
        for (AbstractInsnNode instruction = first; instruction != null; instruction = instruction.getNext()) {
            if (instruction == second) {
                return true;
            }
        }
        return false;
    }
}
