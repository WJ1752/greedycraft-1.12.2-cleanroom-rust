package net.minecraft.item.crafting;
import net.minecraft.item.ItemStack;
public class Ingredient {
    public int meta; public int calls;
    public Ingredient(int meta) { this.meta = meta; }
    public boolean apply(ItemStack stack) { calls++; return stack.meta == meta; }
}
