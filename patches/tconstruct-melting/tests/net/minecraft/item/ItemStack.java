package net.minecraft.item;

import java.util.Objects;
import net.minecraft.block.Block;
import net.minecraft.init.Items;
import net.minecraft.nbt.NBTTagCompound;

public class ItemStack {
    public static long equalCalls;
    public static final ItemStack field_190927_a = new ItemStack((Item) null, 0, 0);
    private final Item item;
    private int count;
    private int metadata;
    private NBTTagCompound tag;
    public ItemStack(Item item) { this(item, 1, 0); }
    public ItemStack(Item item, int count) { this(item, count, 0); }
    public ItemStack(Item item, int count, int metadata) {
        this.item = item; this.count = count; this.metadata = metadata;
    }
    public ItemStack(Block block) { this(block.item); }
    public ItemStack(Block block, int count, int metadata) { this(block.item, count, metadata); }
    public boolean func_190926_b() { return item == null || item == Items.field_190931_a || count <= 0; }
    public Item func_77973_b() { return item == null ? Items.field_190931_a : item; }
    public int func_77960_j() { return metadata; }
    public int func_190916_E() { return func_190926_b() ? 0 : count; }
    public void func_190920_e(int count) { this.count = count; }
    public void func_190918_g(int amount) { count -= amount; }
    public void func_77964_b(int metadata) { this.metadata = metadata; }
    public NBTTagCompound func_77978_p() { return tag; }
    public void func_77982_d(NBTTagCompound tag) { this.tag = tag; }
    public ItemStack func_77946_l() {
        if (func_190926_b()) return field_190927_a;
        ItemStack copy = new ItemStack(item, count, metadata);
        copy.tag = tag == null ? null : tag.func_74737_b();
        return copy;
    }
    public static boolean func_179545_c(ItemStack a, ItemStack b) {
        equalCalls++;
        return a.func_77973_b() == b.func_77973_b() && a.metadata == b.metadata;
    }
    public static boolean func_77970_a(ItemStack a, ItemStack b) { return Objects.equals(a.tag, b.tag); }
    @Override public String toString() { return count + "x" + func_77973_b() + "@" + metadata + (tag == null ? "" : tag); }
}
