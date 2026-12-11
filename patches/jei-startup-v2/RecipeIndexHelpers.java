package mezz.jei.recipes;

import java.util.List;
import java.util.Objects;

import mezz.jei.api.recipe.IRecipeCategory;
import mezz.jei.collect.ListMultiMap;

/** Local registration operations; deliberately retains no ingredient/stack UID cache. */
public final class RecipeIndexHelpers {
    private RecipeIndexHelpers() {
    }

    public static void addRecipeCategory(ListMultiMap<String, String> categoryUidMap,
            IRecipeCategory<?> category, String ingredientUid) {
        List<String> categoryUids = categoryUidMap.get(ingredientUid);
        String categoryUid = category.getUid();
        int size = categoryUids.size();
        // ModRegistry supplies recipes grouped by category. The latest category
        // is normally the last entry, so avoid rescanning every older category.
        if (size != 0 && Objects.equals(categoryUid, categoryUids.get(size - 1))) {
            return;
        }
        if (!categoryUids.contains(categoryUid)) {
            categoryUids.add(categoryUid);
        }
    }
}
