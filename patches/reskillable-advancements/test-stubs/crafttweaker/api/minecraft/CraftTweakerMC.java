package crafttweaker.api.minecraft;

import crafttweaker.api.item.IItemStack;
import net.minecraft.item.ItemStack;

/** Avoid CraftTweaker's static biome bootstrap while exercising its actual recipe class. */
public final class CraftTweakerMC {
    public static ItemStack output;
    public static ItemStack getItemStack(IItemStack stack) { return output; }
}
