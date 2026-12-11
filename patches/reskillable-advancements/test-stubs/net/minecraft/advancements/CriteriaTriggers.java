package net.minecraft.advancements;

import net.minecraft.advancements.critereon.ImpossibleTrigger;
import net.minecraft.advancements.critereon.RecipeUnlockedTrigger;
import net.minecraft.util.ResourceLocation;

/** Real recipe/impossible parsers; unrelated inventory predicates are opaque in this fixture. */
public final class CriteriaTriggers {
    private static final RecipeUnlockedTrigger RECIPE = new RecipeUnlockedTrigger();
    private static final ImpossibleTrigger IMPOSSIBLE = new ImpossibleTrigger();

    @SuppressWarnings("unchecked")
    public static <T extends ICriterionInstance> ICriterionTrigger<T> func_192119_a(ResourceLocation name) {
        if (name.toString().equals("minecraft:recipe_unlocked")) return (ICriterionTrigger<T>) RECIPE;
        if (name.toString().equals("minecraft:impossible") || name.toString().equals("minecraft:inventory_changed"))
            return (ICriterionTrigger<T>) IMPOSSIBLE;
        return null;
    }
}
