import crafttweaker.api.item.*;
import crafttweaker.mc1120.item.MCItemStack;
import crafttweaker.mc1120.recipes.MCRecipeManager;
import crafttweaker.mc1120.recipes.RemovalOutputIndex;
import java.lang.reflect.*;
import java.util.*;
import net.minecraft.item.*;
import net.minecraft.item.crafting.*;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.util.ResourceLocation;

/** Differentially executes original versus emitted action bytecode, not a rewritten reference algorithm. */
public final class RecipeDifferentialTest {
    private static final Item[] ITEMS = new Item[32];
    private static final List<String> TRACE = new ArrayList<String>();
    private static int checks;
    private static volatile int sink;
    static {for(int i=0;i<ITEMS.length;i++){ITEMS[i]=new Item("item"+i);ITEMS[i].damageable=i%5==0;}}

    private static ItemStack stack(int item,int count,int meta,boolean tag) {
        ItemStack s=new ItemStack(ITEMS[item],count,meta);s.damageable=item%7==0;
        if(tag)s.tag=new NBTTagCompound("test",Integer.toString(item%3));return s;
    }
    private static Object action(boolean optimized) throws Exception {return Class.forName(optimized?"IndexedRemovalAction":"OriginalRemovalAction").getConstructor().newInstance();}
    private static void add(Object action,IIngredient ingredient,boolean exact)throws Exception {action.getClass().getMethod("addOutput",IIngredient.class,boolean.class).invoke(action,ingredient,exact);}
    private static void apply(Object action)throws Exception {
        try{action.getClass().getMethod("apply").invoke(action);}catch(InvocationTargetException e){throw (Exception)e.getCause();}
    }
    private static void put(String name,IRecipe recipe){MCRecipeManager.registry.put(new ResourceLocation(name),recipe);}
    private static String snapshot(){return MCRecipeManager.registry.keySet()+"/"+MCRecipeManager.removed+"/"+TRACE;}
    private static void reset(){MCRecipeManager.registry.clear();MCRecipeManager.removed.clear();TRACE.clear();for(Item item:ITEMS)item.damageHook=null;}
    private static IRecipe recipe(int kind,ItemStack s){
        switch(kind%6){case 0:return new ShapedRecipes(s);case 1:return new ShapelessRecipes(s);
        case 2:return new net.minecraftforge.oredict.ShapedOreRecipe(s);case 3:return new net.minecraftforge.oredict.ShapelessOreRecipe(s);
        case 4:return new crafttweaker.mc1120.recipes.MCRecipeShaped(s);default:return new crafttweaker.mc1120.recipes.MCRecipeShapeless(s);}
    }
    private static String randomCase(boolean optimized,long seed,boolean tagged)throws Exception {
        reset();Random random=new Random(seed);Object action=action(optimized);
        for(int i=0;i<24;i++)add(action,new MCItemStack(stack(random.nextInt(32),1+random.nextInt(4),i%9==0?32767:random.nextInt(6),tagged&&i==3)),i%4==0);
        for(int i=0;i<160;i++)put("recipe"+i,recipe(i,stack(random.nextInt(32),1+random.nextInt(4),random.nextInt(6),random.nextBoolean())));
        // Keep sequential add / remove / replace / add / remove behavior exactly as the installed action.
        apply(action);
        put("new-shapeless",new ShapelessRecipes(stack(4,1,0,false)));
        put("replacement",new ShapedRecipes(stack(8,2,32767,false)));
        MCRecipeManager.registry.remove(new ResourceLocation("recipe81"));
        apply(action);
        return snapshot();
    }
    private static final class CustomIngredient implements IIngredient {
        final int id;CustomIngredient(int id){this.id=id;}
        public boolean matches(IItemStack candidate){TRACE.add("predicate"+id);return ((ItemStack)candidate.getInternal()).item==ITEMS[id];}
        public boolean matchesExact(IItemStack candidate){TRACE.add("exact"+id);return matches(candidate);}
    }
    private static String customCase(boolean optimized)throws Exception {
        reset();Object action=action(optimized);
        for(int i=0;i<10;i++)add(action,new MCItemStack(stack(i,1,0,false)),false);
        add(action,new CustomIngredient(31),true);
        for(int i=0;i<12;i++)put("custom"+i,recipe(i,stack(31,1,i%2,false)));
        apply(action);return snapshot();
    }
    private static String mutationCase(boolean optimized)throws Exception {
        reset();Object action=action(optimized);final MCItemStack mutable=new MCItemStack(stack(0,1,0,false));
        add(action,mutable,false);for(int i=1;i<12;i++)add(action,new MCItemStack(stack(i,1,0,false)),false);
        put("before",recipe(0,stack(31,1,0,false)));
        put("dynamic",new IRecipe(){public ItemStack func_77571_b(){TRACE.add("dynamic-output");((ItemStack)mutable.getInternal()).item=ITEMS[31];return stack(31,1,0,false);}});
        put("after",recipe(1,stack(31,1,0,false)));
        apply(action);return snapshot();
    }
    private static String nullMutationCase(boolean optimized)throws Exception {
        reset();Object action=action(optimized);final MCItemStack mutable=new MCItemStack(stack(0,1,0,false));
        add(action,mutable,false);for(int i=1;i<12;i++)add(action,new MCItemStack(stack(i,1,0,false)),false);
        put("build-negative-index",recipe(0,stack(31,1,0,false)));
        put("dynamic-null",new IRecipe(){public ItemStack func_77571_b(){TRACE.add("dynamic-null");((ItemStack)mutable.getInternal()).item=ITEMS[31];return null;}});
        put("after-null",recipe(1,stack(31,1,0,false)));apply(action);return snapshot();
    }
    private static String getterMutationCase(boolean optimized)throws Exception {
        reset();Object action=action(optimized);final MCItemStack later=new MCItemStack(stack(30,1,0,false));
        add(action,new MCItemStack(stack(0,2,1,false)),true);add(action,later,false);
        for(int i=2;i<12;i++)add(action,new MCItemStack(stack(i,1,0,false)),false);
        ITEMS[0].damageHook=new Runnable(){public void run(){TRACE.add("item-damage-hook");((ItemStack)later.getInternal()).item=ITEMS[0];}};
        put("hook",recipe(0,stack(0,1,0,false)));
        put("after-hook",recipe(1,stack(0,1,0,false)));apply(action);return snapshot();
    }
    private static String thresholdCase(boolean optimized,int size)throws Exception {
        reset();Object action=action(optimized);for(int i=0;i<size;i++)add(action,new MCItemStack(stack(i%32,1,0,false)),false);
        put("empty",new ShapedRecipes(ItemStack.field_190927_a));put("null",new ShapelessRecipes(null));
        for(int i=0;i<32;i++)put("threshold"+i,recipe(i,stack(i,1,0,false)));apply(action);return snapshot();
    }
    private static String exceptionalCase(boolean optimized,boolean nullFlag)throws Exception {
        reset();Object action=action(optimized);for(int i=0;i<10;i++)add(action,new MCItemStack(stack(i,1,0,false)),false);
        add(action,null,false);put("null-output",new ShapedRecipes(null));put("unmatched",new ShapedRecipes(stack(31,1,0,false)));
        try{apply(action);throw new AssertionError("Expected original null predicate failure");}catch(NullPointerException expected){return snapshot()+"/"+expected.getClass().getName();}
    }
    private static void same(String expected,String actual){checks++;if(!expected.equals(actual))throw new AssertionError("Parity mismatch\n"+expected+"\n"+actual);}
    private static long benchmark(boolean optimized,int loops)throws Exception {
        Item[] items=new Item[8192];for(int i=0;i<items.length;i++)items[i]=new Item("bench-item"+i);
        long elapsed=0;for(int n=0;n<loops;n++){
            reset();Object action=action(optimized);for(int i=0;i<768;i++)add(action,new MCItemStack(new ItemStack(items[i],1,i%8)),i%3==0);
            for(int i=0;i<16000;i++)put("bench"+i,recipe(i,new ItemStack(items[(i*32749)%8192],1,i%8)));
            long start=System.nanoTime();apply(action);elapsed+=System.nanoTime()-start;sink+=MCRecipeManager.registry.size();
        }return elapsed;
    }
    public static void main(String[]args)throws Exception {
        if(args.length>0&&args[0].equals("--benchmark")){
            benchmark(false,2);benchmark(true,2);
            long baseline=benchmark(false,5),candidate=benchmark(true,5);
            System.out.println("{\"workload\":\"16000 stored-output recipes over 8192 items x 768 pure removals, 5 invocations\",\"baseline_ns\":"+baseline+",\"candidate_ns\":"+candidate+",\"speedup\":"+(double)baseline/candidate+"}");return;
        }
        for(int seed=0;seed<96;seed++){same(randomCase(false,seed,false),randomCase(true,seed,false));same(randomCase(false,seed,true),randomCase(true,seed,true));}
        same(customCase(false),customCase(true));same(mutationCase(false),mutationCase(true));same(nullMutationCase(false),nullMutationCase(true));
        same(getterMutationCase(false),getterMutationCase(true));same(exceptionalCase(false,false),exceptionalCase(true,false));
        for(int size:new int[]{0,1,7,8,9,32})same(thresholdCase(false,size),thresholdCase(true,size));
        for(Field field:RemovalOutputIndex.class.getDeclaredFields())if(Modifier.isStatic(field.getModifiers()))throw new AssertionError("Index has static field");
        for(Field field:Class.forName("IndexedRemovalAction").getDeclaredFields())if(field.getType()==RemovalOutputIndex.class)throw new AssertionError("Action retains index");
        System.out.println("{\"parity_cases\":"+checks+",\"mismatches\":0,\"actual_original_action_and_matcher_bytecode\":true,\"no_static_or_action_index_retention\":true}");
    }
}
