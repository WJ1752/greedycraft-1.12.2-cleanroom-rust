package greedycraft.guideapi;

import amerifrance.guideapi.api.IRecipeRenderer;
import amerifrance.guideapi.page.reciperenderer.ShapedRecipesRenderer;
import net.minecraft.item.crafting.ShapedRecipes;
import net.minecraftforge.common.crafting.IShapedRecipe;

/** Adapt the display only; never register a replacement recipe or invoke recipe functions. */
public final class GuideShapedRecipeFallback {
    private GuideShapedRecipeFallback() {}

    public static IRecipeRenderer renderer(IShapedRecipe recipe) {
        ShapedRecipes display = new ShapedRecipes(recipe.func_193358_e(),
                recipe.getRecipeWidth(), recipe.getRecipeHeight(),
                recipe.func_192400_c(), recipe.func_77571_b());
        return new ShapedRecipesRenderer(display);
    }
}
