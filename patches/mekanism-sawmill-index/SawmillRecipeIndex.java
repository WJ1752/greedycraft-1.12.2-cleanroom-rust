package mekanism.common.integration;

import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.inventory.InventoryCrafting;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.item.crafting.IRecipe;
import net.minecraft.item.crafting.Ingredient;
import net.minecraft.item.crafting.ShapedRecipes;
import net.minecraft.item.crafting.ShapelessRecipes;
import net.minecraft.world.World;
import net.minecraftforge.oredict.OreIngredient;
import net.minecraftforge.oredict.ShapedOreRecipe;
import net.minecraftforge.oredict.ShapelessOreRecipe;

/** A method-local registry snapshot used only by Mekanism's one-log lookup. */
public final class SawmillRecipeIndex {
    private final IRecipe[] recipes;
    private final Map<Item, int[]> byItem;
    private final int[] fallbackOrdinals;

    private SawmillRecipeIndex(List<IRecipe> recipes, Map<Item, List<Integer>> items,
            List<Integer> fallback) {
        this.recipes = recipes.toArray(new IRecipe[recipes.size()]);
        byItem = new IdentityHashMap<Item, int[]>(items.size());
        for (Map.Entry<Item, List<Integer>> entry : items.entrySet()) {
            byItem.put(entry.getKey(), ordinals(entry.getValue()));
        }
        fallbackOrdinals = ordinals(fallback);
    }

    private static int[] ordinals(List<Integer> values) {
        int[] result = new int[values.size()];
        for (int i = 0; i < result.length; i++) result[i] = values.get(i);
        return result;
    }

    public static SawmillRecipeIndex filter(Iterable<IRecipe> source) {
        List<IRecipe> recipes = new ArrayList<IRecipe>();
        Map<Item, List<Integer>> items = new IdentityHashMap<Item, List<Integer>>();
        List<Integer> fallback = new ArrayList<Integer>();
        for (IRecipe recipe : source) {
            int ordinal = recipes.size();
            recipes.add(recipe);
            Class<?> type = recipe.getClass();
            if (type != ShapedRecipes.class && type != ShapelessRecipes.class
                    && type != ShapedOreRecipe.class && type != ShapelessOreRecipe.class) {
                fallback.add(ordinal);
                continue;
            }
            List<Ingredient> ingredients = recipe.func_192400_c();
            if (ingredients == null || ingredients.isEmpty()) {
                fallback.add(ordinal);
                continue;
            }
            int count = 0;
            boolean custom = false;
            Ingredient single = null;
            for (Ingredient ingredient : ingredients) {
                if (ingredient != Ingredient.field_193370_a) {
                    count++;
                    single = ingredient;
                    // Unknown predicates may accept empty slots in shaped recipes.
                    if (ingredient == null || (ingredient.getClass() != Ingredient.class
                            && ingredient.getClass() != OreIngredient.class)) custom = true;
                }
            }
            if (custom) {
                fallback.add(ordinal);
                continue;
            }
            if (count != 1) continue;
            ItemStack[] stacks = single.func_193365_a();
            boolean indexed = false;
            if (stacks != null) for (ItemStack stack : stacks) {
                if (stack == null || stack.func_190926_b()) continue;
                Item item = stack.func_77973_b();
                List<Integer> ordinals = items.get(item);
                if (ordinals == null) {
                    ordinals = new ArrayList<Integer>();
                    items.put(item, ordinals);
                }
                // Metadata variants of one Item must not repeat a recipe.
                if (ordinals.isEmpty() || ordinals.get(ordinals.size() - 1) != ordinal) {
                    ordinals.add(ordinal);
                }
                indexed = true;
            }
            if (!indexed) fallback.add(ordinal);
        }
        return new SawmillRecipeIndex(recipes, items, fallback);
    }

    public static IRecipe find(InventoryCrafting inventory, World world, SawmillRecipeIndex index) {
        ItemStack stack = inventory.func_70301_a(0);
        int[] items = index.byItem.get(stack.func_77973_b());
        int[] fallback = index.fallbackOrdinals;
        int i = 0, f = 0, length = items == null ? 0 : items.length;
        while (i < length || f < fallback.length) {
            int ordinal;
            if (f == fallback.length || (i < length && items[i] < fallback[f])) {
                ordinal = items[i++];
            } else {
                ordinal = fallback[f++];
            }
            IRecipe recipe = index.recipes[ordinal];
            if (recipe.func_77569_a(inventory, world)) return recipe;
        }
        return null;
    }
}
