package net.minecraft.item.crafting;

import java.util.ArrayList;
import java.util.List;
import net.minecraft.creativetab.CreativeTabs;
import net.minecraft.item.ItemStack;
import net.minecraft.util.NonNullList;
import net.minecraftforge.oredict.OreDictionary;

public class Ingredient implements com.google.common.base.Predicate<ItemStack> {
    public static long applyCalls;
    public static final Ingredient field_193370_a = new Ingredient();
    private final ItemStack[] field_193371_b;
    private final ItemStack[] matchingStacksExploded;
    protected final ItemStack[] inputs;
    public Ingredient(ItemStack... inputs) {
        this.inputs = inputs;
        this.field_193371_b = inputs;
        this.matchingStacksExploded = expand(inputs);
    }
    public static Ingredient func_193369_a(ItemStack... inputs) { return new Ingredient(inputs); }
    public ItemStack[] func_193365_a() { return matchingStacksExploded; }
    protected static ItemStack[] expand(ItemStack[] stacks) {
        List<ItemStack> expanded = new ArrayList<ItemStack>();
        for (ItemStack stack : stacks) {
            if (stack.func_77960_j() == OreDictionary.WILDCARD_VALUE) {
                NonNullList<ItemStack> subItems = NonNullList.func_191196_a();
                stack.func_77973_b().func_150895_a(CreativeTabs.field_78027_g, subItems);
                expanded.addAll(subItems);
            } else expanded.add(stack);
        }
        return expanded.toArray(new ItemStack[expanded.size()]);
    }
    @Override public boolean apply(ItemStack stack) {
        applyCalls++;
        if (stack == null) return false;
        if (inputs.length == 0) return stack.func_190926_b();
        for (ItemStack input : inputs) {
            if (input.func_77973_b() == stack.func_77973_b()
                    && (input.func_77960_j() == OreDictionary.WILDCARD_VALUE
                    || input.func_77960_j() == stack.func_77960_j())) return true;
        }
        return false;
    }
}
