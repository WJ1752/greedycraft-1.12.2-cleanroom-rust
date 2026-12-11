package binnie.extratrees.machines.lumbermill.recipes;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Iterator;
import java.util.List;

import binnie.core.util.OreDictionaryUtil;
import net.minecraft.inventory.InventoryCrafting;
import net.minecraft.item.ItemStack;
import net.minecraft.item.crafting.IRecipe;
import net.minecraft.item.crafting.ShapedRecipes;
import net.minecraft.item.crafting.ShapelessRecipes;
import net.minecraft.world.World;
import net.minecraftforge.fml.common.registry.ForgeRegistries;
import net.minecraftforge.oredict.OreDictionary;
import net.minecraftforge.oredict.ShapedOreRecipe;
import net.minecraftforge.oredict.ShapelessOreRecipe;

/** Ordered prefilter; matching and crafting still use the original inventory and world. */
public final class LumbermillRecipeIndex {
    private static Collection<IRecipe> cachedRecipes;
    private static int cachedSize = -1;
    private static IRecipe cachedFirst;
    private static IRecipe cachedLast;
    private static int cachedPlanks = -1;
    private static IRecipe[] candidates;

    private LumbermillRecipeIndex() {}

    public static ItemStack getRecipeWithPlanksOutput(ItemStack logStack, World world,
                                                     InventoryCrafting fakeInv) {
        fakeInv.func_174888_l();
        fakeInv.func_70299_a(0, logStack);
        for (IRecipe recipe : candidates()) {
            try {
                if (recipe.func_77569_a(fakeInv, world)) {
                    ItemStack out = recipe.func_77572_b(fakeInv);
                    if (!out.func_190926_b() && OreDictionaryUtil.hasOreName(out, "plankWood")) {
                        return out;
                    }
                }
            } catch (RuntimeException | LinkageError ignored) {
                // Preserve the original per-recipe failure boundary.
            }
        }
        return ItemStack.field_190927_a;
    }

    private static synchronized IRecipe[] candidates() {
        Collection<IRecipe> recipes = ForgeRegistries.RECIPES.getValuesCollection();
        int size = recipes.size();
        IRecipe first = null;
        IRecipe last = null;
        if (size != 0) {
            if (recipes instanceof List<?>) {
                List<IRecipe> list = (List<IRecipe>) recipes;
                first = list.get(0);
                last = list.get(size - 1);
            } else {
                Iterator<IRecipe> iterator = recipes.iterator();
                first = iterator.next();
                last = first;
                while (iterator.hasNext()) {
                    last = iterator.next();
                }
            }
        }
        int planks = OreDictionary.getOres("plankWood", false).size();
        // Compare references directly, avoiding identity-hash collisions.
        if (recipes != cachedRecipes || size != cachedSize || first != cachedFirst
                || last != cachedLast || planks != cachedPlanks) {
            List<IRecipe> selected = new ArrayList<IRecipe>();
            for (IRecipe recipe : recipes) {
                if (keep(recipe)) {
                    selected.add(recipe);
                }
            }
            candidates = selected.toArray(new IRecipe[selected.size()]);
            cachedRecipes = recipes;
            cachedSize = size;
            cachedFirst = first;
            cachedLast = last;
            cachedPlanks = planks;
        }
        return candidates;
    }

    private static boolean keep(IRecipe recipe) {
        try {
            if (!recipe.func_194133_a(1, 1)) {
                return false;
            }
            Class<?> type = recipe.getClass();
            if (type == ShapedRecipes.class || type == ShapelessRecipes.class
                    || type == ShapedOreRecipe.class || type == ShapelessOreRecipe.class) {
                ItemStack out = recipe.func_77571_b();
                return out == null || out.func_190926_b()
                        || OreDictionaryUtil.hasOreName(out, "plankWood");
            }
            return true;
        } catch (RuntimeException | LinkageError ignored) {
            return true;
        }
    }
}
