"""Reuse existing offline fixtures; all generated/adjusted sources stay in .work."""
from pathlib import Path


FIXTURES = {
    'slimeknights/tconstruct/library/materials/Material.java': '''
package slimeknights.tconstruct.library.materials;
import net.minecraftforge.fluids.Fluid;
import slimeknights.mantle.util.RecipeMatchRegistry;
public final class Material extends RecipeMatchRegistry {
    public static final int VALUE_Ingot = 144;
    public final String identifier;
    public Fluid fluid;
    public boolean castable = true;
    public Material(String identifier, Fluid fluid) { this.identifier = identifier; this.fluid = fluid; }
    public String getIdentifier() { return identifier; }
    public Fluid getFluid() { return fluid; }
    public boolean isCastable() { return castable; }
}
''',
    'slimeknights/tconstruct/library/TinkerRegistry.java': '''
package slimeknights.tconstruct.library;
import java.util.*;
import slimeknights.tconstruct.library.materials.Material;
import slimeknights.tconstruct.library.tools.IToolPart;
public final class TinkerRegistry {
    public static final List<Material> materials = new ArrayList<Material>();
    public static final Set<IToolPart> parts = new LinkedHashSet<IToolPart>();
    public static Collection<Material> getAllMaterials() { return materials; }
    public static Set<IToolPart> getToolParts() { return parts; }
}
''',
    'net/minecraftforge/fluids/FluidRegistry.java': '''
package net.minecraftforge.fluids;
import java.util.*;
public final class FluidRegistry {
    public static final Map<String, Fluid> fluids = new LinkedHashMap<String, Fluid>();
    public static Fluid getFluid(String name) { return fluids.get(name); }
    public static Map<String, Fluid> getRegisteredFluids() { return fluids; }
}
''',
    'net/minecraftforge/common/config/Configuration.java': '''
package net.minecraftforge.common.config;
public final class Configuration {
    public void save() {}
    public Property get(String category, String key, String[] fallback) { return new Property(); }
}
''',
    'net/minecraftforge/common/config/Property.java': '''
package net.minecraftforge.common.config;
public final class Property { public void set(String[] value) {} }
''',
    'net/minecraftforge/fml/common/event/FMLPostInitializationEvent.java': '''
package net.minecraftforge.fml.common.event;
public final class FMLPostInitializationEvent {}
''',
    'net/minecraftforge/fml/common/event/FMLPreInitializationEvent.java': '''
package net.minecraftforge.fml.common.event;
public final class FMLPreInitializationEvent {}
''',
    'slimeknights/tconstruct/library/fluid/FluidMolten.java': '''
package slimeknights.tconstruct.library.fluid;
public final class FluidMolten extends net.minecraftforge.fluids.Fluid {
    public FluidMolten(String name) { super(name); }
}
''',
    'slimeknights/tconstruct/shared/TinkerFluids.java': '''
package slimeknights.tconstruct.shared;
import slimeknights.tconstruct.library.fluid.FluidMolten;
public final class TinkerFluids {
    public static final FluidMolten alubrass = new FluidMolten("alubrass");
    public static final FluidMolten gold = new FluidMolten("gold");
}
''',
    'slimeknights/tconstruct/library/smeltery/Cast.java': '''
package slimeknights.tconstruct.library.smeltery;
import net.minecraft.item.*;
public final class Cast extends Item {
    public Cast() { super("thermaltest:cast"); }
    public static ItemStack setTagForPart(ItemStack cast, Item part) { return cast; }
}
''',
    'slimeknights/tconstruct/smeltery/TinkerSmeltery.java': '''
package slimeknights.tconstruct.smeltery;
import net.minecraft.item.*;
import slimeknights.tconstruct.library.smeltery.Cast;
public final class TinkerSmeltery {
    public static final ItemStack castIngot = new ItemStack(new Item("thermaltest:ingot_cast"));
    public static final Cast cast = new Cast();
}
''',
    'slimeknights/tconstruct/library/tools/IToolPart.java': '''
package slimeknights.tconstruct.library.tools;
public interface IToolPart { boolean canBeCasted(); }
''',
    'slimeknights/tconstruct/library/tools/ToolPart.java': '''
package slimeknights.tconstruct.library.tools;
import java.util.*;
import net.minecraft.item.*;
import slimeknights.tconstruct.library.materials.Material;
public class ToolPart extends Item implements IToolPart {
    private final int cost;
    public boolean castable = true;
    public final Map<Material, ItemStack> outputs = new IdentityHashMap<Material, ItemStack>();
    public ToolPart(String name, int cost) { super(name); this.cost = cost; }
    public boolean canBeCasted() { return castable; }
    public boolean canUseMaterial(Material material) { return material.getFluid() != null; }
    public int getCost() { return cost; }
    public String func_77653_i(ItemStack stack) { return getRegistryName().toString(); }
    public ItemStack getItemstackWithMaterial(Material material) {
        ItemStack output = outputs.get(material);
        if (output == null) {
            output = new ItemStack(new Item("thermaltest:part_" + material.identifier));
            outputs.put(material, output);
        }
        return output.func_77946_l();
    }
}
''',
    'cofh/api/util/ThermalExpansionHelper.java': '''
package cofh.api.util;
import java.util.*;
import net.minecraft.item.*;
import net.minecraftforge.fluids.*;
public final class ThermalExpansionHelper {
    public static final List<String> recipes = new ArrayList<String>();
    public static final class Recipe {
        public final String type; public final int energy;
        public final ItemStack input, output; public final FluidStack fluid;
        Recipe(String type, int energy, ItemStack input, ItemStack output, FluidStack fluid) {
            this.type = type; this.energy = energy;
            this.input = input.func_77946_l(); this.output = output == null ? null : output.func_77946_l();
            this.fluid = fluid.copy();
        }
        public String toString() { return type + "|" + energy + "|" + input + "|" + output + "|" + fluid; }
    }
    public static final List<Recipe> calls = new ArrayList<Recipe>();
    public static void addCrucibleRecipe(int energy, ItemStack input, FluidStack output) {
        add(new Recipe("crucible", energy, input, null, output));
    }
    public static void addTransposerFill(int energy, ItemStack input, ItemStack output, FluidStack fluid, boolean consume) {
        if (consume) throw new AssertionError("Cast consumption changed");
        add(new Recipe("fill", energy, input, output, fluid));
    }
    private static void add(Recipe recipe) { calls.add(recipe); recipes.add(recipe.toString()); }
    public static void reset() { calls.clear(); recipes.clear(); }
}
''',
}


def prepare(repo: Path, work: Path):
    existing = repo / 'patches/tconstruct-melting/tests'
    output = work / 'fixtures-src'
    sources = []
    for source in sorted((existing / 'net').rglob('*.java')):
        relative = source.relative_to(existing).as_posix()
        if relative in FIXTURES:
            continue
        text = source.read_text(encoding='utf-8')
        additions = {
            'net/minecraft/item/ItemStack.java': '''
    public String func_82833_r() { return func_190926_b() ? "" : func_77973_b().toString(); }
    public int func_77952_i() { return metadata; }
''',
            'net/minecraftforge/fluids/Fluid.java': '''
    public net.minecraft.block.Block getBlock() { return null; }
    public String getLocalizedName(FluidStack stack) { return getName(); }
''',
            'net/minecraft/block/Block.java': '''
    public net.minecraft.util.ResourceLocation getRegistryName() { return item.getRegistryName(); }
''',
        }
        if relative in additions:
            index = text.rfind('}')
            text = text[:index] + additions[relative] + text[index:]
            destination = output / relative
            destination.parent.mkdir(parents=True, exist_ok=True)
            destination.write_text(text, encoding='utf-8')
            sources.append(destination)
        else:
            sources.append(source)
    for relative, text in FIXTURES.items():
        destination = output / relative
        destination.parent.mkdir(parents=True, exist_ok=True)
        destination.write_text(text.lstrip(), encoding='utf-8')
        sources.append(destination)
    return sources
