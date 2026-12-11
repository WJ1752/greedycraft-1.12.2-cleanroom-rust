package net.minecraft.item;
public class ItemStack {
    public final Item item; public final int meta; public boolean tag, empty;
    public ItemStack(Item item, int meta, boolean tag) { this.item = item; this.meta = meta; this.tag = tag; }
    public Item func_77973_b() { return item; }
    public int func_77960_j() { return meta; }
    public boolean func_77942_o() { return tag; }
    public boolean func_190926_b() { return empty; }
}
