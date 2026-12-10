package crafttweaker.mc1120.recipes;

import crafttweaker.api.item.IIngredient;
import crafttweaker.api.item.IItemStack;
import crafttweaker.mc1120.item.MCItemStack;
import java.util.IdentityHashMap;
import java.util.List;
import net.minecraft.item.ItemStack;
import net.minecraft.item.crafting.IRecipe;
import org.apache.commons.lang3.tuple.ImmutablePair;
import org.apache.commons.lang3.tuple.Pair;

/** A disposable prefilter for one existing, already-batched removal action. */
public final class RemovalOutputIndex {
    private final List<Pair<IIngredient, Boolean>> outputs;
    private IdentityHashMap<Object, Boolean> byItem;
    private boolean invalidated = true;
    private boolean eligible;
    private int queries;
    private int bucketVisits;
    private boolean dense;

    public RemovalOutputIndex(List<Pair<IIngredient, Boolean>> outputs) {
        this.outputs = outputs;
    }

    private void rebuild() {
        invalidated = false;
        eligible = false;
        byItem = null;
        if (outputs.size() < 8) return;
        IdentityHashMap<Object, Boolean> index = new IdentityHashMap<Object, Boolean>();
        for (Pair<IIngredient, Boolean> pair : outputs) {
            // User predicates and tagged predicates retain the original full loop.
            // In particular, never ask a custom ingredient for getItems/getInternal.
            if (pair == null || pair.getClass() != ImmutablePair.class
                    || pair.getValue() == null || pair.getKey() == null
                    || pair.getKey().getClass() != MCItemStack.class) return;
            ItemStack stack = (ItemStack) ((MCItemStack) pair.getKey()).getInternal();
            if (stack == null || stack.getClass() != ItemStack.class || stack.func_77942_o()) return;
            index.put(stack.func_77973_b(), Boolean.TRUE);
        }
        byItem = index;
        eligible = true;
    }

    private static boolean storedOutput(IRecipe recipe) {
        // These exact implementations return a stored stack. A mod subclass may
        // mutate predicates in getRecipeOutput, so unknown classes invalidate it.
        String name = recipe.getClass().getName();
        return name.equals("net.minecraft.item.crafting.ShapedRecipes")
                || name.equals("net.minecraft.item.crafting.ShapelessRecipes")
                || name.equals("net.minecraftforge.oredict.ShapedOreRecipe")
                || name.equals("net.minecraftforge.oredict.ShapelessOreRecipe")
                || name.equals("crafttweaker.mc1120.recipes.MCRecipeShaped")
                || name.equals("crafttweaker.mc1120.recipes.MCRecipeShapeless");
    }

    public IRecipe observe(IRecipe recipe) {
        // Observe before getRecipeOutput, including null/throwing custom outputs.
        if (!storedOutput(recipe)) {
            invalidated = true;
            byItem = null;
        }
        return recipe;
    }

    public boolean matches(IItemStack candidate, IRecipe recipe) {
        if (!storedOutput(recipe)) {
            invalidated = true;
            byItem = null;
            return matches(outputs, candidate);
        }
        if (dense) return matches(outputs, candidate);
        if (invalidated) rebuild();
        if (!eligible || candidate.getClass() != MCItemStack.class) {
            return matches(outputs, candidate);
        }
        ItemStack stack = (ItemStack) candidate.getInternal();
        if (stack.getClass() != ItemStack.class) return matches(outputs, candidate);
        queries++;
        if (!byItem.containsKey(stack.func_77973_b())) return false;
        bucketVisits++;
        // Same-item matching may invoke an Item subclass's metadata/damage hooks.
        // Those callbacks may mutate another removal stack: rebuild after them.
        // Dense hit sets keep the original short-circuit loop after eight visits.
        if (bucketVisits >= 8 && bucketVisits * 4 > queries) dense = true;
        try {
            // Preserve the complete original loop on a possible match: a getter
            // hook can change a later predicate during this same invocation.
            return matches(outputs, candidate);
        } finally {
            invalidated = true;
            byItem = null;
        }
    }

    private static boolean matches(List<Pair<IIngredient, Boolean>> predicates, IItemStack candidate) {
        for (Pair<IIngredient, Boolean> pair : predicates) {
            IIngredient ingredient = pair.getKey();
            Boolean exact = pair.getValue();
            if (exact.booleanValue() ? ingredient.matchesExact(candidate) : ingredient.matches(candidate)) {
                return true;
            }
        }
        return false;
    }
}
