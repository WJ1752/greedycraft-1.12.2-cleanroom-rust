package net.minecraftforge.fml.common.registry;

import java.util.LinkedHashMap;
import java.util.Map;
import net.minecraft.item.Item;
import net.minecraft.util.ResourceLocation;
import net.minecraftforge.registries.IForgeRegistry;

public final class ForgeRegistries {
    private static final Map<ResourceLocation, Item> items = new LinkedHashMap<ResourceLocation, Item>();
    public static final IForgeRegistry<Item> ITEMS = new IForgeRegistry<Item>() {
        @Override public Item getValue(ResourceLocation key) { return items.get(key); }
    };
    public static void reset() { items.clear(); }
    public static void add(Item item) { items.put(item.getRegistryName(), item); }
    private ForgeRegistries() {}
}
