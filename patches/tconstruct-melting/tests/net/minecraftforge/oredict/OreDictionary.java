package net.minecraftforge.oredict;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.item.ItemStack;
import net.minecraft.util.NonNullList;
import net.minecraftforge.common.MinecraftForge;

public final class OreDictionary {
    public static final int WILDCARD_VALUE = 32767;
    public static long itemMatchesCalls;
    private static final Map<String, NonNullList<ItemStack>> ores =
            new LinkedHashMap<String, NonNullList<ItemStack>>();
    private OreDictionary() {}
    public static void reset() { ores.clear(); }
    public static final class OreRegisterEvent {}
    public static void registerOre(String name, ItemStack stack) {
        getOres(name).add(stack.func_77946_l());
        MinecraftForge.EVENT_BUS.post(new OreRegisterEvent());
    }
    public static NonNullList<ItemStack> getOres(String name) { return getOres(name, true); }
    public static NonNullList<ItemStack> getOres(String name, boolean create) {
        NonNullList<ItemStack> found = ores.get(name);
        if (found == null) {
            found = NonNullList.func_191196_a();
            if (create) ores.put(name, found);
        }
        return found;
    }
    public static int getOreID(String name) {
        getOres(name);
        return new ArrayList<String>(ores.keySet()).indexOf(name);
    }
    public static String getOreName(int id) { return new ArrayList<String>(ores.keySet()).get(id); }
    public static String[] getOreNames() { return ores.keySet().toArray(new String[ores.size()]); }
    public static int[] getOreIDs(ItemStack stack) {
        List<Integer> ids = new ArrayList<Integer>();
        int id = 0;
        for (NonNullList<ItemStack> values : ores.values()) {
            for (ItemStack value : values) if (itemMatches(value, stack, false)) { ids.add(id); break; }
            id++;
        }
        int[] result = new int[ids.size()];
        for (int i = 0; i < result.length; i++) result[i] = ids.get(i);
        return result;
    }
    public static boolean itemMatches(ItemStack target, ItemStack input, boolean strict) {
        itemMatchesCalls++;
        // Exact installed Forge itemMatches bytecode: only the target wildcard is relaxed.
        if (target.func_190926_b() != input.func_190926_b()) return false;
        return target.func_77973_b() == input.func_77973_b()
                && ((!strict && target.func_77960_j() == WILDCARD_VALUE)
                || target.func_77960_j() == input.func_77960_j());
    }
}
