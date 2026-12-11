package slimeknights.tconstruct.library;

import com.google.common.collect.ImmutableList;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.item.ItemStack;
import slimeknights.tconstruct.library.smeltery.MeltingRecipe;

/** Only registry/event storage is a fixture; matching uses the actual mod classes. */
public final class TinkerRegistry {
    public interface RegistrationEvent { boolean accept(MeltingRecipe recipe); }
    public static List<MeltingRecipe> meltingRegistry = new ArrayList<MeltingRecipe>();
    public static final List<MeltingRecipe> attempted = new ArrayList<MeltingRecipe>();
    public static RegistrationEvent event;
    public static void reset() { meltingRegistry.clear(); attempted.clear(); event = null; }
    public static void registerMelting(MeltingRecipe recipe) {
        attempted.add(recipe);
        if (event == null || event.accept(recipe)) meltingRegistry.add(recipe);
    }
    public static MeltingRecipe getMelting(ItemStack stack) {
        for (MeltingRecipe recipe : meltingRegistry) if (recipe.matches(stack)) return recipe;
        return null;
    }
    public static List<MeltingRecipe> getAllMeltingRecipies() { return ImmutableList.copyOf(meltingRegistry); }
    private TinkerRegistry() {}
}
