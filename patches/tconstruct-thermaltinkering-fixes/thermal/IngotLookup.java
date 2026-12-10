import java.util.Arrays;
import java.util.Optional;
import net.minecraft.item.ItemStack;
import net.minecraft.util.NonNullList;
import net.minecraftforge.oredict.OreDictionary;
import slimeknights.mantle.util.RecipeMatch;
import slimeknights.tconstruct.library.materials.Material;

/** Methods are embedded in ThermalTinkering; this build class is never packaged. */
public final class IngotLookup {
    private IngotLookup() {}

    public static NonNullList<ItemStack> ingots(String legacyOre, Material material) {
        NonNullList<ItemStack> result = NonNullList.func_191196_a();
        addIngots(result, legacyOre, material);
        String[] names = OreDictionary.getOreNames();
        Arrays.sort(names);
        for (String name : names) {
            if (!name.equals(legacyOre) && name.startsWith("ingot") && name.length() > 5) {
                addIngots(result, name, material);
            }
        }
        return result;
    }

    private static void addIngots(NonNullList<ItemStack> result, String name, Material material) {
        for (ItemStack registered : OreDictionary.getOres(name, false)) {
            if (registered == null || registered.func_190926_b()
                    || registered.func_77960_j() == OreDictionary.WILDCARD_VALUE
                    || registered.func_77978_p() != null) {
                // The unchanged ingot recipes require one concrete, untagged item.
                continue;
            }
            ItemStack single = registered.func_77946_l();
            single.func_190920_e(1);
            Optional<RecipeMatch.Match> match = material.matches(single);
            if (match.isPresent() && match.get().amount == Material.VALUE_Ingot
                    && !contains(result, single)) {
                result.add(single);
            }
        }
    }

    private static boolean contains(NonNullList<ItemStack> result, ItemStack stack) {
        for (ItemStack existing : result) {
            if (ItemStack.func_179545_c(existing, stack)
                    && ItemStack.func_77970_a(existing, stack)) return true;
        }
        return false;
    }
}
