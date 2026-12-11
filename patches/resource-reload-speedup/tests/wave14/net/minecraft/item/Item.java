package net.minecraft.item;
import net.minecraft.creativetab.CreativeTabs;
import net.minecraft.util.NonNullList;
public class Item {
    public int calls;
    public void func_150895_a(CreativeTabs tab, NonNullList<ItemStack> list) {
        calls++; for (int i = 0; i < 3; i++) list.add(new ItemStack(this, i, false));
    }
}
