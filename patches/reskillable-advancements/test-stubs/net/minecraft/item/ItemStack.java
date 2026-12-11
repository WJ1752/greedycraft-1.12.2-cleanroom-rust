package net.minecraft.item;

/** Only the render adapter's opaque stack value and CraftTweaker's copy operation are needed. */
public final class ItemStack {
    public static final ItemStack field_190927_a = new ItemStack("empty");
    public final String marker;
    public ItemStack(String marker) { this.marker = marker; }
    public ItemStack func_77946_l() { return new ItemStack(marker); }
    public boolean func_190926_b() { return marker.equals("empty"); }
}
