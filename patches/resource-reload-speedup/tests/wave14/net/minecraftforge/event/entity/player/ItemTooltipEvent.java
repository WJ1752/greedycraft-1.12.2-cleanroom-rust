package net.minecraftforge.event.entity.player;
import net.minecraft.item.ItemStack;
public class ItemTooltipEvent {
    private final ItemStack stack;
    public ItemTooltipEvent(ItemStack stack) { this.stack = stack; }
    public ItemStack getItemStack() { return stack; }
}
