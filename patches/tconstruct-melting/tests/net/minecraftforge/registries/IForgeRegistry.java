package net.minecraftforge.registries;

import net.minecraft.util.ResourceLocation;

public interface IForgeRegistry<T extends IForgeRegistryEntry<T>> {
    T getValue(ResourceLocation name);
}
