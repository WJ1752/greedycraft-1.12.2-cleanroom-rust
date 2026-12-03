package slimeknights.mantle.util;

import net.minecraft.item.ItemStack;
import slimeknights.tconstruct.library.utils.ListUtil;

public final class SingleStackCombination {
    private SingleStackCombination() {}

    public static boolean matches(RecipeMatch recipe, ItemStack stack) {
        if (stack == null || recipe == null || recipe.getClass() != RecipeMatch.ItemCombination.class) {
            return recipe.matches(ListUtil.getListFrom(stack)).isPresent();
        }
        RecipeMatch.ItemCombination combination = (RecipeMatch.ItemCombination) recipe;
        ItemStack required = null;
        for (int i = 0; i < combination.itemStacks.size(); i++) {
            ItemStack entry = combination.itemStacks.get(i);
            if (!entry.func_190926_b()) {
                // Mantle consumes each provided slot at most once, regardless of stack count.
                if (required != null) return false;
                required = entry;
            }
        }
        return required == null || (ItemStack.func_179545_c(required, stack)
                && ItemStack.func_77970_a(required, stack));
    }
}
