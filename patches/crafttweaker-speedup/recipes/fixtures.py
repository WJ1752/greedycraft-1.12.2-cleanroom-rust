"""Only the absent game APIs; fixture classes are never packaged in the mod."""
SOURCES = {
    'crafttweaker.api.item.IIngredient': '''package crafttweaker.api.item;
public interface IIngredient {boolean matches(IItemStack s); boolean matchesExact(IItemStack s);}''',
    'crafttweaker.api.item.IItemStack': '''package crafttweaker.api.item;
public interface IItemStack extends IIngredient {Object getInternal();}''',
    'crafttweaker.IAction': '''package crafttweaker; public interface IAction {void apply(); String describe();}''',
    'net.minecraft.item.Item': '''package net.minecraft.item;
public class Item {public final String name; public boolean damageable; public Runnable damageHook;
public Item(String n){name=n;} public boolean func_77645_m(){return damageable;}
public int damage(ItemStack s){if(damageHook!=null)damageHook.run();return s.meta;} public String toString(){return name;}}''',
    'net.minecraft.nbt.NBTBase': '''package net.minecraft.nbt; public class NBTBase {}''',
    'net.minecraft.nbt.NBTTagCompound': '''package net.minecraft.nbt;
public class NBTTagCompound extends NBTBase { public final java.util.Map<String,String> values = new java.util.LinkedHashMap<String,String>();
public NBTTagCompound(String key,String value){values.put(key,value);} public String toString(){return values.toString();}}''',
    'net.minecraft.item.ItemStack': '''package net.minecraft.item; import net.minecraft.nbt.NBTTagCompound;
public class ItemStack {
 public static final ItemStack field_190927_a = new ItemStack(null,0,0);
 public Item item; public int count,meta; public NBTTagCompound tag; public boolean damageable;
 public ItemStack(Item i,int c,int m){item=i;count=c;meta=m;}
 public Item func_77973_b(){return item;} public int func_190916_E(){return count;}
 public int func_77952_i(){return item.damage(this);} public int func_77960_j(){return item.damage(this);}
 public boolean func_190926_b(){return item==null||count<=0;} public boolean func_77981_g(){return damageable;}
 public boolean func_77942_o(){return tag!=null;} public NBTTagCompound func_77978_p(){return tag;}
 public ItemStack func_77946_l(){ItemStack s=new ItemStack(item,count,meta);s.tag=tag;s.damageable=damageable;return s;}
 public String toString(){return item+":"+meta+"*"+count+"/"+tag;}
}''',
    'crafttweaker.api.data.IData': '''package crafttweaker.api.data; public interface IData {boolean contains(IData data);}''',
    'crafttweaker.mc1120.data.NBTConverter': '''package crafttweaker.mc1120.data;
import crafttweaker.api.data.IData; import net.minecraft.nbt.*;
public class NBTConverter {public static IData from(NBTBase data,boolean b){
 final NBTTagCompound tag=(NBTTagCompound)data; return new Value(tag);}
 private static class Value implements IData {final NBTTagCompound tag; Value(NBTTagCompound t){tag=t;}
 public boolean contains(IData v){NBTTagCompound t=((Value)v).tag;return t==null||tag!=null&&tag.values.entrySet().containsAll(t.values.entrySet());}}}''',
    'crafttweaker.mc1120.item.MCItemStack': '''package crafttweaker.mc1120.item;
import crafttweaker.api.item.*; import net.minecraft.item.ItemStack;
public class MCItemStack implements IItemStack {
 private final ItemStack stack; protected boolean matchTagExact=true; private boolean wildcardSize;
 public MCItemStack(ItemStack s){stack=s.func_77946_l();}
 public MCItemStack(ItemStack s,boolean wildcard){this(s);wildcardSize=wildcard;}
 public Object getInternal(){return stack;}
 public boolean matches(IItemStack s){throw new AssertionError("Install real bytecode");}
 public boolean matchesExact(IItemStack s){throw new AssertionError("Install real bytecode");}
}''',
    'crafttweaker.api.minecraft.CraftTweakerMC': '''package crafttweaker.api.minecraft;
import crafttweaker.api.item.IItemStack; import crafttweaker.mc1120.item.MCItemStack; import net.minecraft.item.ItemStack;
public class CraftTweakerMC {public static IItemStack getIItemStack(ItemStack s){return s==null||s.func_190926_b()?null:new MCItemStack(s);}}''',
    'net.minecraft.item.crafting.IRecipe': '''package net.minecraft.item.crafting; public interface IRecipe {net.minecraft.item.ItemStack func_77571_b();}''',
    'net.minecraft.util.ResourceLocation': '''package net.minecraft.util;
public final class ResourceLocation {public final String name; public ResourceLocation(String n){name=n;} public int hashCode(){return name.hashCode();}
public boolean equals(Object o){return o instanceof ResourceLocation&&name.equals(((ResourceLocation)o).name);} public String toString(){return name;}}''',
    'crafttweaker.mc1120.recipes.MCRecipeManager': '''package crafttweaker.mc1120.recipes;
import java.util.*; import net.minecraft.item.crafting.IRecipe; import net.minecraft.util.ResourceLocation;
public class MCRecipeManager {
 public static final LinkedHashMap<ResourceLocation,IRecipe> registry=new LinkedHashMap<ResourceLocation,IRecipe>();
 public static Set<Map.Entry<ResourceLocation,IRecipe>> recipes=registry.entrySet(); public static final List<String> removed=new ArrayList<String>();
 public abstract static class ActionBaseRemoveRecipes implements crafttweaker.IAction {
 public void removeRecipes(List<ResourceLocation> names){for(ResourceLocation name:names){removed.add(name.toString());registry.remove(name);}}}
}''',
}

for _name in ['net.minecraft.item.crafting.ShapedRecipes', 'net.minecraft.item.crafting.ShapelessRecipes',
              'net.minecraftforge.oredict.ShapedOreRecipe', 'net.minecraftforge.oredict.ShapelessOreRecipe',
              'crafttweaker.mc1120.recipes.MCRecipeShaped', 'crafttweaker.mc1120.recipes.MCRecipeShapeless']:
    _package, _simple = _name.rsplit('.', 1)
    SOURCES[_name] = '''package %s; public class %s implements net.minecraft.item.crafting.IRecipe {
public final net.minecraft.item.ItemStack output; public %s(net.minecraft.item.ItemStack s){output=s;}
public net.minecraft.item.ItemStack func_77571_b(){return output;}}''' % (_package, _simple, _simple)
