"""Small SRG API fixtures; these are never packaged into the mod."""
SOURCES = {
    'net.minecraft.world.World': '''package net.minecraft.world; public class World { public int variant; }''',
    'net.minecraft.item.ItemStack': '''package net.minecraft.item;
public class ItemStack {
 public static final ItemStack field_190927_a = new ItemStack(-1,0,0,"");
 public final int item, meta, count; public final String tag;
 public ItemStack(int item,int meta,int count,String tag){this.item=item;this.meta=meta;this.count=count;this.tag=tag;}
 public boolean func_190926_b(){return item<0 || count<=0;}
 public ItemStack copy(){return new ItemStack(item,meta,count,tag);}
 public String bits(){return item+":"+meta+":"+count+":"+tag;}
}''',
    'net.minecraft.inventory.InventoryCrafting': '''package net.minecraft.inventory;
import net.minecraft.item.ItemStack;
public class InventoryCrafting {
 public final ItemStack[] slots=new ItemStack[9]; public int clears, sets;
 public InventoryCrafting(){func_174888_l();}
 public void func_174888_l(){java.util.Arrays.fill(slots,ItemStack.field_190927_a);clears++;}
 public void func_70299_a(int slot,ItemStack stack){slots[slot]=stack;sets++;}
 public ItemStack func_70301_a(int slot){return slots[slot];}
}''',
    'net.minecraft.item.crafting.IRecipe': '''package net.minecraft.item.crafting;
import net.minecraft.item.ItemStack; import net.minecraft.inventory.InventoryCrafting; import net.minecraft.world.World;
public interface IRecipe {
 boolean func_194133_a(int width,int height);
 ItemStack func_77571_b(); boolean func_77569_a(InventoryCrafting inv,World world);
 ItemStack func_77572_b(InventoryCrafting inv);
}''',
    'net.minecraft.item.crafting.FixtureRecipe': '''package net.minecraft.item.crafting;
import net.minecraft.item.ItemStack; import net.minecraft.inventory.InventoryCrafting; import net.minecraft.world.World;
public class FixtureRecipe implements IRecipe {
 public static long matches, fits, outputs;
 public int input, width=1, height=1, failFit, failOutput, failMatch, failCraft;
 public ItemStack output;
 public FixtureRecipe(int input,ItemStack output){this.input=input;this.output=output;}
 public boolean func_194133_a(int w,int h){fits++;if(failFit==1)throw new IllegalStateException();if(failFit==2)throw new NoClassDefFoundError();return w>=width&&h>=height;}
 public ItemStack func_77571_b(){outputs++;if(failOutput==1)throw new IllegalStateException();if(failOutput==2)throw new NoClassDefFoundError();return output;}
 public boolean func_77569_a(InventoryCrafting inv,World world){
  matches++;if(failMatch==1)throw new IllegalStateException();if(failMatch==2)throw new NoClassDefFoundError();
  for(int i=1;i<inv.slots.length;i++)if(!inv.slots[i].func_190926_b())throw new AssertionError("dirty inventory");
  return width==1&&height==1&&inv.slots[0].meta==input;
 }
 public ItemStack func_77572_b(InventoryCrafting inv){if(failCraft==1)throw new IllegalStateException();if(failCraft==2)throw new NoClassDefFoundError();return output==null?null:output.copy();}
}''',
    'net.minecraftforge.registries.IForgeRegistry': '''package net.minecraftforge.registries;
public interface IForgeRegistry<T> {java.util.Collection<T> getValuesCollection();}''',
    'net.minecraftforge.fml.common.registry.ForgeRegistries': '''package net.minecraftforge.fml.common.registry;
import net.minecraftforge.registries.IForgeRegistry; import net.minecraft.item.crafting.IRecipe;
public class ForgeRegistries {
 public static final Registry RECIPES_FIXTURE=new Registry();
 public static final IForgeRegistry<IRecipe> RECIPES=RECIPES_FIXTURE;
 public static class Registry implements IForgeRegistry<IRecipe>{
  public java.util.Collection<IRecipe> values=new java.util.ArrayList<IRecipe>();
  public java.util.Collection<IRecipe> getValuesCollection(){return values;}
 }
}''',
    'net.minecraftforge.oredict.OreDictionary': '''package net.minecraftforge.oredict;
import net.minecraft.item.ItemStack; import net.minecraft.util.NonNullList;
public class OreDictionary {
 public static final NonNullList<ItemStack> PLANKS=new NonNullList<ItemStack>();
 public static NonNullList<ItemStack> getOres(String name,boolean create){return PLANKS;}
}''',
    'net.minecraft.util.NonNullList': '''package net.minecraft.util; public class NonNullList<T> extends java.util.ArrayList<T> {}''',
    'binnie.core.util.OreDictionaryUtil': '''package binnie.core.util;
import net.minecraft.item.ItemStack; import net.minecraftforge.oredict.OreDictionary;
public class OreDictionaryUtil {
 public static boolean hasOreName(ItemStack stack,String name){
  if(!name.equals("plankWood"))throw new AssertionError(name);
  for(ItemStack ore:OreDictionary.PLANKS)if(ore.item==stack.item&&(ore.meta==32767||ore.meta==stack.meta))return true;
  return false;
 }
}''',
}

def write_sources(directory):
    sources = dict(SOURCES)
    for name in ['net.minecraft.item.crafting.ShapedRecipes',
                 'net.minecraft.item.crafting.ShapelessRecipes',
                 'net.minecraftforge.oredict.ShapedOreRecipe',
                 'net.minecraftforge.oredict.ShapelessOreRecipe']:
        package, simple = name.rsplit('.', 1)
        sources[name] = ('package %s; public class %s extends net.minecraft.item.crafting.FixtureRecipe {'
                         'public %s(int i,net.minecraft.item.ItemStack o){super(i,o);}}'
                         % (package, simple, simple))
    paths = []
    for name, text in sources.items():
        path = directory / (name.replace('.', '/') + '.java')
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_text(text, encoding='utf-8')
        paths.append(path)
    return paths
