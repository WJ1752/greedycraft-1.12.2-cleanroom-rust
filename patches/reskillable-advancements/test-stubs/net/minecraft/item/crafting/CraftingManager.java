package net.minecraft.item.crafting;

import java.util.HashMap;
import java.util.Map;
import net.minecraft.util.ResourceLocation;

/** Offline registry fixture: no Minecraft bootstrap, recipes are never modified by the patch. */
public final class CraftingManager {
    public static final Map<ResourceLocation, IRecipe> RECIPES = new HashMap<ResourceLocation, IRecipe>();
    public static IRecipe func_193373_a(ResourceLocation name) { return RECIPES.get(name); }
}
