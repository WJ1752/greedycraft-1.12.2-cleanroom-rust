package net.minecraftforge.oredict;

import net.minecraft.item.ItemStack;
import net.minecraft.item.crafting.Ingredient;
import net.minecraft.util.NonNullList;

/** Mirrors Forge's raw ore matching versus wildcard-expanded display stacks. */
public class OreIngredient extends Ingredient {
    private final NonNullList<ItemStack> ores;
    public OreIngredient(String ore) { ores = OreDictionary.getOres(ore); }
    @Override public ItemStack[] func_193365_a() {
        return expand(ores.toArray(new ItemStack[ores.size()]));
    }
    @Override public boolean apply(ItemStack input) {
        applyCalls++;
        if (input == null) return false;
        for (ItemStack stack : ores) if (OreDictionary.itemMatches(stack, input, false)) return true;
        return false;
    }
}
