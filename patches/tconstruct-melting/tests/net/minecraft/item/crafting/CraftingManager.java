package net.minecraft.item.crafting;

import net.minecraft.util.ResourceLocation;
import net.minecraft.util.registry.RegistryNamespaced;

public final class CraftingManager {
    public static final RegistryNamespaced<ResourceLocation, IRecipe> field_193380_a =
            new RegistryNamespaced<ResourceLocation, IRecipe>();
    private CraftingManager() {}
}
