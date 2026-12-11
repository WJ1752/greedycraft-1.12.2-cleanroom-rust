import java.lang.reflect.*;
import java.util.*;
import net.minecraft.inventory.InventoryCrafting;
import net.minecraft.item.ItemStack;
import net.minecraft.item.crafting.*;
import net.minecraft.world.World;
import net.minecraftforge.fml.common.registry.ForgeRegistries;
import net.minecraftforge.oredict.*;
import binnie.extratrees.machines.lumbermill.recipes.LumbermillRecipeIndex;

public final class AcceptanceTest {
    private static Method baseline, patched;
    private static final InventoryCrafting oldInv = new InventoryCrafting();
    private static final InventoryCrafting newInv = new InventoryCrafting();
    private static final World world = new World();
    private static int comparisons, invalidations, edgeCases;
    private static volatile int sink;

    private static ItemStack stack(int item, int meta) {
        return new ItemStack(item, meta, 4, "NBT:\u0000\uffff:" + meta);
    }
    private static FixtureRecipe standard(int kind, int input, ItemStack out) {
        switch (kind % 4) {
            case 0: return new ShapedRecipes(input, out);
            case 1: return new ShapelessRecipes(input, out);
            case 2: return new ShapedOreRecipe(input, out);
            default: return new ShapelessOreRecipe(input, out);
        }
    }
    public static class Dynamic extends FixtureRecipe {
        private final boolean placeholder;
        public Dynamic(int input, boolean placeholder) {super(input, stack(8, 0));this.placeholder=placeholder;}
        @Override public ItemStack func_77571_b() {return placeholder ? output : ItemStack.field_190927_a;}
        @Override public ItemStack func_77572_b(InventoryCrafting inv) {
            return new ItemStack(7, inv.slots[0].meta, 2 + world.variant, inv.slots[0].tag);
        }
    }
    public static final class Subclass extends ShapedRecipes {
        public Subclass(int input) {super(input, stack(8, 0));}
        @Override public ItemStack func_77572_b(InventoryCrafting inv) {return stack(7, input);}
    }
    private static ItemStack invoke(Method method, InventoryCrafting inv, int query) throws Exception {
        inv.slots[8] = stack(999, 0);
        int clears = inv.clears, sets = inv.sets;
        ItemStack log = stack(1, query);
        ItemStack result = (ItemStack) method.invoke(null, log, world);
        if (inv.clears != clears + 1 || inv.sets != sets + 1 || inv.slots[0] != log)
            throw new AssertionError("Inventory operations differ");
        return result;
    }
    private static void compare(int query) throws Exception {
        ItemStack a = invoke(baseline, oldInv, query);
        ItemStack b = invoke(patched, newInv, query);
        if (!Arrays.equals(a.bits().getBytes("UTF-8"), b.bits().getBytes("UTF-8"))
                || (a == ItemStack.field_190927_a) != (b == ItemStack.field_190927_a))
            throw new AssertionError("Mismatch query " + query + ": " + a.bits() + " vs " + b.bits());
        comparisons++;
    }
    private static void changed(int query) throws Exception {
        Object before = privateField("candidates");
        compare(query);
        if (privateField("candidates") == before) throw new AssertionError("Cache failed to rebuild");
        invalidations++;
    }
    private static List<IRecipe> small(IRecipe... recipes) {
        List<IRecipe> list = new ArrayList<IRecipe>();
        Collections.addAll(list, recipes);
        ForgeRegistries.RECIPES_FIXTURE.values = list;
        return list;
    }
    private static long bench(Method method, InventoryCrafting inv) throws Exception {
        long start = System.nanoTime();
        for (int i = 0; i < 100; i++) sink ^= invoke(method, inv, i).meta;
        return System.nanoTime() - start;
    }
    public static void main(String[] args) throws Exception {
        Class<?> manager = Class.forName("binnie.extratrees.machines.lumbermill.recipes.LumbermillRecipeManager",
                false, AcceptanceTest.class.getClassLoader());
        if (manager.getDeclaredMethods().length != 8) throw new AssertionError("Manager method count");
        System.out.println("JDK -Xverify:all: actual patched manager loaded and methods resolved (no initialization)");
        Class<?> oldClass = Class.forName("BaselineProbe");
        Class<?> newClass = Class.forName("PatchedProbe");
        baseline = oldClass.getMethod("getRecipeWithPlanksOutput", ItemStack.class, World.class);
        patched = newClass.getMethod("getRecipeWithPlanksOutput", ItemStack.class, World.class);
        oldClass.getField("FAKE_CRAFT_INV").set(null, oldInv);
        newClass.getField("FAKE_CRAFT_INV").set(null, newInv);
        OreDictionary.PLANKS.add(new ItemStack(7, 32767, 1, ""));
        List<IRecipe> recipes = new ArrayList<IRecipe>();
        for (int i = 0; i < 5000; i++) {
            FixtureRecipe recipe = standard(i, i % 100, stack(8, i));
            if (i % 3 == 0) recipe.width = 2;
            recipes.add(recipe);
        }
        for (int i = 0; i < 4; i++) {
            FixtureRecipe throwing = new FixtureRecipe(-999, stack(7, 0));
            throwing.failMatch = i % 2 + 1; recipes.add(throwing);
        }
        for (int i = 0; i < 80; i++) recipes.add(standard(i, i, stack(7, i)));
        for (int i = 80; i < 85; i++) recipes.add(new Dynamic(i, false));
        for (int i = 85; i < 90; i++) recipes.add(new Dynamic(i, true));
        recipes.add(new Subclass(90));
        ForgeRegistries.RECIPES_FIXTURE.values = recipes;
        for (int i = 0; i < 100; i++) compare(i);
        long fits = FixtureRecipe.fits;
        for (int i = 0; i < 100; i++) invoke(patched, newInv, i);
        if (fits != FixtureRecipe.fits) throw new AssertionError("Warm cache rebuild");
        // One warmup and one measured batch per implementation, no repeated full suites.
        bench(baseline, oldInv); bench(patched, newInv);
        FixtureRecipe.matches = 0; long linearNs = bench(baseline, oldInv);
        long linearCalls = FixtureRecipe.matches;
        FixtureRecipe.matches = 0; long indexedNs = bench(patched, newInv);
        long indexedCalls = FixtureRecipe.matches;
        int candidateCount = ((IRecipe[]) privateField("candidates")).length;

        // Real Forge exposes a collection, rather than necessarily a List.
        ForgeRegistries.RECIPES_FIXTURE.values = Collections.unmodifiableCollection(recipes);
        changed(89);
        bench(patched, newInv);
        long collectionNs = bench(patched, newInv);
        long warmFits = FixtureRecipe.fits; compare(91);
        if (warmFits != FixtureRecipe.fits) throw new AssertionError("Collection cache rebuilt");
        ForgeRegistries.RECIPES_FIXTURE.values = new ArrayList<IRecipe>(recipes); changed(90);
        List<IRecipe> current = (List<IRecipe>) ForgeRegistries.RECIPES_FIXTURE.values;
        current.add(new Dynamic(91, true)); changed(91);
        current.set(0, new Dynamic(0, true)); changed(0);
        current.set(current.size() - 1, new Dynamic(92, true)); changed(92);
        OreDictionary.PLANKS.add(stack(8, 0)); changed(0);
        OreDictionary.PLANKS.remove(OreDictionary.PLANKS.size()-1); changed(0);
        current.remove(current.size()-1); changed(92);
        small(); changed(0); compare(99); edgeCases += 2;
        small(new Dynamic(1, true), new Dynamic(1, false)); compare(1); edgeCases++;
        for (int i = 1; i <= 2; i++) {
            FixtureRecipe fit = new FixtureRecipe(2, stack(7, 2)); fit.failFit=i;
            small(fit); compare(2); edgeCases++;
            for(int kind=0;kind<4;kind++){
                FixtureRecipe out = standard(kind, 3, stack(7, 3)); out.failOutput=i;
                small(out); compare(3); edgeCases++;
            }
            FixtureRecipe match = new FixtureRecipe(4, stack(7, 4)); match.failMatch=i;
            FixtureRecipe craft = new FixtureRecipe(4, stack(7, 4)); craft.failCraft=i;
            small(match, craft, new Dynamic(4, true)); compare(4); edgeCases++;
        }
        for(int kind=0;kind<4;kind++){
            small(standard(kind, 5, null), new Dynamic(5, true)); compare(5); edgeCases++;
            small(standard(kind, 5, ItemStack.field_190927_a), new Dynamic(5, true)); compare(5); edgeCases++;
        }
        world.variant = 9; small(new Dynamic(6, true)); compare(6); edgeCases++;
        small(new Subclass(7)); compare(7); edgeCases++;
        System.out.println("{\"status\":\"PASS\",\"standard_recipes\":5000,\"total_recipes\":"+recipes.size()
            +",\"queries_per_batch\":100,\"differential_comparisons\":"+comparisons
            +",\"invalidation_checks\":"+invalidations+",\"edge_cases\":"+edgeCases
            +",\"candidates\":"+candidateCount+",\"linear_matches\":"+linearCalls
            +",\"indexed_matches\":"+indexedCalls+",\"linear_ns\":"+linearNs
            +",\"indexed_list_ns\":"+indexedNs+",\"indexed_collection_ns\":"+collectionNs
            +",\"list_speedup\":"+((double)linearNs/indexedNs)
            +",\"collection_speedup\":"+((double)linearNs/collectionNs)+"}");
    }
    private static Object privateField(String name) throws Exception {
        Field f = LumbermillRecipeIndex.class.getDeclaredField(name); f.setAccessible(true); return f.get(null);
    }
}
