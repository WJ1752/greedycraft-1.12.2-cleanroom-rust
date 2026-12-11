package net.minecraft.item;

import net.minecraft.block.Block;
import net.minecraft.creativetab.CreativeTabs;
import net.minecraft.util.NonNullList;
import net.minecraft.util.ResourceLocation;
import net.minecraftforge.registries.IForgeRegistryEntry;

public class Item implements IForgeRegistryEntry<Item> {
    private final ResourceLocation name;
    public Item(String name) { this.name = new ResourceLocation(name); }
    public ResourceLocation getRegistryName() { return name; }
    public void func_150895_a(CreativeTabs tab, NonNullList<ItemStack> stacks) {
        stacks.add(new ItemStack(this));
    }
    public static Item func_150898_a(Block block) { return block.item; }
    @Override public String toString() { return name.toString(); }
}
