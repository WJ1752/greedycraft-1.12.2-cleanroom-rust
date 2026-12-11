import java.lang.reflect.Field;
import java.util.*;
import mekanism.common.integration.SawmillRecipeIndex;
import mekanism.common.integration.Wave2SawmillRecipeIndex;
import net.minecraft.inventory.InventoryCrafting;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.item.crafting.*;
import net.minecraft.util.NonNullList;
import net.minecraft.world.World;
import net.minecraftforge.oredict.*;

/** Deterministic API fixtures; the installed Wave 2 bytecode is the second oracle. */
public final class DifferentialTest {
    private static volatile long sink;
    private static int cases;
    private static final Item[] LOGS = new Item[300];
    private static final Item[] MATERIALS = new Item[1200];
    private static final World WORLD = new World();

    private static IRecipe make(int kind, List<Ingredient> ingredients, int output) {
        switch (kind & 3) {
            case 0: return new ShapedRecipes(ingredients, output);
            case 1: return new ShapelessRecipes(ingredients, output);
            case 2: return new ShapedOreRecipe(ingredients, output);
            default: return new ShapelessOreRecipe(ingredients, output);
        }
    }

    private static IRecipe original(InventoryCrafting inv, List<IRecipe> recipes) {
        for (IRecipe recipe : recipes) if (recipe.func_77569_a(inv, WORLD)) return recipe;
        return null;
    }

    private static void compare(InventoryCrafting inv, List<IRecipe> recipes,
            List<IRecipe> wave2, SawmillRecipeIndex index) {
        IRecipe a = original(inv, recipes);
        IRecipe b = Wave2SawmillRecipeIndex.find(inv, WORLD, wave2);
        IRecipe c = SawmillRecipeIndex.find(inv, WORLD, index);
        if (a != b || a != c) throw new AssertionError("Recipe identity/order mismatch at " + cases);
        if (a != null && (a.func_77571_b() != b.func_77571_b() || a.func_77571_b() != c.func_77571_b())) {
            throw new AssertionError("getRecipeOutput identity mismatch");
        }
        cases++;
    }

    private static List<IRecipe> dataset() {
        for (int i=0;i<LOGS.length;i++) LOGS[i]=new Item(i);
        for (int i=0;i<MATERIALS.length;i++) MATERIALS[i]=new Item(1000+i);
        List<IRecipe> recipes = new ArrayList<IRecipe>();
        for (int i=0;i<13480;i++) {
            recipes.add(make(i, Arrays.asList(new Ingredient(new ItemStack(MATERIALS[i%1200],0)),
                    new Ingredient(new ItemStack(MATERIALS[(i+1)%1200],0))), i+1));
        }
        // 1,200 planks/ingots/nuggets/blocks/dyes plus 300 log conversions.
        for (int i=0;i<1500;i++) {
            Item item=i<1200?MATERIALS[i]:LOGS[i-1200];
            int meta=i%3==0?32767:i%4;
            Ingredient ingredient;
            if (i==1499) {
                List<ItemStack> ore=new ArrayList<ItemStack>();
                for(Item log:LOGS)ore.add(new ItemStack(log,32767));
                ingredient=new OreIngredient(ore);
            } else if(i%7==0) {
                ingredient=new OreIngredient(Arrays.asList(new ItemStack(item,meta),new ItemStack(item,2)));
            } else ingredient=new Ingredient(new ItemStack(item,meta),new ItemStack(item,meta));
            recipes.add(make(i, Arrays.asList(ingredient, Ingredient.field_193370_a), 20000+i));
        }
        // Unknown IRecipe subclasses must be retained without querying their ingredients.
        for(int kind=0;kind<4;kind++) {
            final int id=kind;
            switch(kind) {
                case 0: recipes.add(new ShapedRecipes(Collections.<Ingredient>emptyList(),30000) {
                    public NonNullList<Ingredient> func_192400_c(){throw new AssertionError("subclass queried");}
                    public boolean func_77569_a(InventoryCrafting i,World w){return w.custom&&i.slots[0].item==LOGS[id];}
                }); break;
                case 1: recipes.add(new ShapelessRecipes(Collections.<Ingredient>emptyList(),30001) {
                    public NonNullList<Ingredient> func_192400_c(){throw new AssertionError("subclass queried");}
                    public boolean func_77569_a(InventoryCrafting i,World w){return w.custom&&i.slots[0].item==LOGS[id];}
                }); break;
                case 2: recipes.add(new ShapedOreRecipe(Collections.<Ingredient>emptyList(),30002) {
                    public NonNullList<Ingredient> func_192400_c(){throw new AssertionError("subclass queried");}
                    public boolean func_77569_a(InventoryCrafting i,World w){return w.custom&&i.slots[0].item==LOGS[id];}
                }); break;
                default: recipes.add(new ShapelessOreRecipe(Collections.<Ingredient>emptyList(),30003) {
                    public NonNullList<Ingredient> func_192400_c(){throw new AssertionError("subclass queried");}
                    public boolean func_77569_a(InventoryCrafting i,World w){return w.custom&&i.slots[0].item==LOGS[id];}
                });
            }
        }
        recipes.add(new BaseRecipe(Collections.<Ingredient>emptyList(),30004,false) {
            public NonNullList<Ingredient> func_192400_c(){throw new AssertionError("custom recipe queried");}
            public boolean func_77569_a(InventoryCrafting i,World w){return w.custom&&i.slots[0].meta==31;}
        });
        for(int n=0;n<5;n++) {
            final int id=n;
            Ingredient custom=new Ingredient(new ItemStack(MATERIALS[n],0)) {
                public ItemStack[] func_193365_a(){throw new AssertionError("custom ingredient enumerated");}
                public boolean apply(ItemStack stack){return !stack.func_190926_b()&&stack.item==LOGS[id+5];}
            };
            recipes.add(make(n,Arrays.asList(custom),30010+n));
        }
        Ingredient acceptsEmpty=new Ingredient() {
            public boolean apply(ItemStack stack){return stack.func_190926_b();}
            public ItemStack[] func_193365_a(){throw new AssertionError("custom empty predicate enumerated");}
        };
        recipes.add(make(0,Arrays.asList(new Ingredient(new ItemStack(LOGS[10],32767)),acceptsEmpty),30020));
        recipes.add(make(2,Arrays.asList(new Ingredient(new ItemStack(LOGS[11],32767)),acceptsEmpty),30021));
        recipes.add(make(1,Arrays.asList(new OreIngredient(new ArrayList<ItemStack>())),30022));
        recipes.add(make(3,Arrays.asList(new Ingredient()),30023));
        recipes.add(make(0,Arrays.asList(new Ingredient(ItemStack.field_190927_a)),30024));
        recipes.add(make(1,Collections.<Ingredient>emptyList(),30025));
        Ingredient oreSubclass=new OreIngredient(Arrays.asList(new ItemStack(MATERIALS[0],0))) {
            public boolean apply(ItemStack stack){return !stack.func_190926_b()&&stack.item==LOGS[12];}
            public ItemStack[] func_193365_a(){throw new AssertionError("ore subclass enumerated");}
        };
        recipes.add(make(2,Arrays.asList(oreSubclass),30026));
        recipes.add(make(0,Arrays.asList(Ingredient.field_193370_a,new Ingredient(new ItemStack(LOGS[13],0))),30027));
        recipes.add(make(1,Arrays.asList(new Ingredient(new ItemStack(LOGS[14],0))),30028));
        recipes.add(make(2,Arrays.asList(new OreIngredient(Arrays.asList(new ItemStack(LOGS[15],32767)))),30029));
        if(recipes.size()!=15000)throw new AssertionError(recipes.size());
        Collections.shuffle(recipes,new Random(712390));
        return recipes;
    }

    private static long lookup(List<IRecipe> recipes, int mode, boolean build) {
        List<IRecipe> wave2=mode==1?Wave2SawmillRecipeIndex.filter(recipes):null;
        SawmillRecipeIndex index=mode==2?SawmillRecipeIndex.filter(recipes):null;
        InventoryCrafting inv=new InventoryCrafting();
        long sum=0;
        for(int i=0;i<300;i++) {
            inv.slots[0]=new ItemStack(LOGS[i],i%4);
            IRecipe r=mode==0?original(inv,recipes):mode==1?Wave2SawmillRecipeIndex.find(inv,WORLD,wave2):SawmillRecipeIndex.find(inv,WORLD,index);
            sum+=r==null?0:r.func_77571_b().item.id;
        }
        sink=sum;
        return sum;
    }

    @SuppressWarnings("unchecked")
    public static void main(String[] args) throws Exception {
        List<IRecipe> recipes=dataset();
        List<IRecipe> wave2=Wave2SawmillRecipeIndex.filter(recipes);
        SawmillRecipeIndex index=SawmillRecipeIndex.filter(recipes);
        InventoryCrafting inv=new InventoryCrafting();
        for(boolean custom:new boolean[]{false,true}) {
            WORLD.custom=custom;
            for(Item item:LOGS)for(int meta:new int[]{0,1,2,3,15,31}) {
                inv.slots[0]=new ItemStack(item,meta);
                compare(inv,recipes,wave2,index);
            }
            for(Item item:MATERIALS)for(int meta:new int[]{0,1,2,3}) {
                inv.slots[0]=new ItemStack(item,meta);
                compare(inv,recipes,wave2,index);
            }
            inv.slots[0]=new ItemStack(new Item(-99),0);
            compare(inv,recipes,wave2,index);
        }
        // Ordinal merge must work in both directions, with a rejected earlier candidate.
        for(boolean custom:new boolean[]{false,true})for(boolean reverse:new boolean[]{false,true}) {
            WORLD.custom=custom;
            IRecipe exact=make(0,Arrays.asList(new Ingredient(new ItemStack(LOGS[25],0))),40000);
            IRecipe dynamic=new BaseRecipe(Collections.<Ingredient>emptyList(),40001,false) {
                public boolean func_77569_a(InventoryCrafting i,World w){return w.custom;}
            };
            List<IRecipe> order=reverse?Arrays.asList(exact,dynamic):Arrays.asList(dynamic,exact);
            inv.slots[0]=new ItemStack(LOGS[25],0);
            compare(inv,order,Wave2SawmillRecipeIndex.filter(order),SawmillRecipeIndex.filter(order));
        }
        // An empty OreIngredient remains fallback and sees late entries, without reindexing.
        List<ItemStack> live=new ArrayList<ItemStack>();
        IRecipe late=make(3,Arrays.asList(new OreIngredient(live)),40002);
        List<IRecipe> lateList=Arrays.asList(late);
        SawmillRecipeIndex lateIndex=SawmillRecipeIndex.filter(lateList);
        live.add(new ItemStack(LOGS[26],32767));
        inv.slots[0]=new ItemStack(LOGS[26],15);
        compare(inv,lateList,Wave2SawmillRecipeIndex.filter(lateList),lateIndex);
        Field itemsField=SawmillRecipeIndex.class.getDeclaredField("byItem");itemsField.setAccessible(true);
        Field fallbackField=SawmillRecipeIndex.class.getDeclaredField("fallbackOrdinals");fallbackField.setAccessible(true);
        Map<Item,int[]> items=(Map<Item,int[]>)itemsField.get(index);
        int fallback=((int[])fallbackField.get(index)).length;
        int links=0,max=0;
        for(int[] ordinals:items.values()) {
            links+=ordinals.length;max=Math.max(max,ordinals.length);
            for(int i=1;i<ordinals.length;i++)if(ordinals[i-1]>=ordinals[i])throw new AssertionError("duplicate/unsorted ordinal");
        }
        WORLD.custom=false;
        for(int warm=0;warm<4;warm++)for(int mode=0;mode<3;mode++)lookup(recipes,mode,true);
        int repeats=8;
        long[] times=new long[3],sums=new long[3];
        // Interleave paths within one benchmark run; include fresh index construction each pass.
        for(int repeat=0;repeat<repeats;repeat++)for(int turn=0;turn<3;turn++) {
            int mode=(repeat+turn)%3;
            long start=System.nanoTime();
            sums[mode]+=lookup(recipes,mode,true);
            times[mode]+=System.nanoTime()-start;
        }
        if(sums[0]!=sums[1]||sums[0]!=sums[2])throw new AssertionError("benchmark output checksum");
        System.out.printf(Locale.ROOT,
            "{\"recipes\":15000,\"standard_one_input_recipes\":1500,\"logs\":300,\"differential_cases\":%d,\"mismatches\":0,\"wave2_candidates\":%d,\"indexed_items\":%d,\"item_ordinal_links\":%d,\"max_item_candidates\":%d,\"fallback_ordinals\":%d,\"original_ms\":%.6f,\"wave2_ms\":%.6f,\"wave3_ms\":%.6f,\"speedup_vs_original\":%.6f,\"speedup_vs_wave2\":%.6f,\"measured_passes\":%d,\"logs_per_pass\":300,\"build_included\":true,\"synthetic_api_fixtures\":true,\"benchmark_checksum\":%d}%n",
            cases,wave2.size(),items.size(),links,max,fallback,times[0]/1e6,times[1]/1e6,times[2]/1e6,
            (double)times[0]/times[2],(double)times[1]/times[2],repeats,sums[0]);
    }
}
