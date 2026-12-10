import java.lang.reflect.*;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import net.minecraft.item.*;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.util.NonNullList;
import net.minecraftforge.common.config.Configuration;
import net.minecraftforge.fluids.*;
import net.minecraftforge.fml.common.event.FMLPostInitializationEvent;
import net.minecraftforge.oredict.OreDictionary;
import org.apache.logging.log4j.*;
import org.apache.logging.log4j.core.LogEvent;
import org.apache.logging.log4j.core.appender.AbstractAppender;
import org.apache.logging.log4j.core.config.Property;
import org.apache.logging.log4j.core.layout.PatternLayout;
import cofh.api.util.ThermalExpansionHelper;
import slimeknights.tconstruct.library.TinkerRegistry;
import slimeknights.tconstruct.library.materials.Material;
import slimeknights.tconstruct.library.tools.ToolPart;

/** Execute original/patched PostInit bytecode using existing named-game fixtures. */
public final class VerifyThermalTinkering {
    static final String TYPE = "me.samboycoding.thermaltinkering.ThermalTinkering";
    static int checks, parityCases, corpusErrors, patchedErrors, ingotCases, nonIngotCases;
    static Path work;
    static final org.apache.logging.log4j.core.Logger LOG =
            (org.apache.logging.log4j.core.Logger) LogManager.getLogger("thermal-offline");
    static final Capture CAPTURE = new Capture();

    static final class Capture extends AbstractAppender {
        int errors;
        Capture() { super("thermal-offline", null, PatternLayout.createDefaultLayout(), false, Property.EMPTY_ARRAY); }
        @Override public void append(LogEvent event) {
            if (event.getLevel().isMoreSpecificThan(Level.ERROR)) errors++;
        }
    }
    static final class Mod extends URLClassLoader {
        final Class<?> type;
        Mod(Path path) throws Exception {
            super(new URL[] {path.toUri().toURL()}, VerifyThermalTinkering.class.getClassLoader());
            type = loadClass(TYPE);
        }
        @Override protected Class<?> loadClass(String name, boolean resolve) throws ClassNotFoundException {
            if (name.equals(TYPE)) {
                Class<?> found = findLoadedClass(name);
                if (found == null) found = findClass(name);
                if (resolve) resolveClass(found);
                return found;
            }
            return super.loadClass(name, resolve);
        }
        void field(Object instance, String name, Object value) throws Exception {
            Field field = type.getDeclaredField(name); field.setAccessible(true); field.set(instance, value);
        }
        List<String> recipes(String... blacklist) throws Exception {
            Object instance = type.getConstructor().newInstance();
            field(instance, "log", LOG);
            field(instance, "cfg", new Configuration());
            field(instance, "exceptionFluidIDs", new ArrayList<String>(Arrays.asList(blacklist)));
            field(instance, "fluidDumpFile", work.resolve("fluids.txt").toFile());
            field(instance, "moltenDumpFile", work.resolve("molten.txt").toFile());
            String[] names = {"castCreationCost", "partMeltingMultiplier", "partCastingMultiplier",
                              "ingotMeltingMultiplier", "ingotCastingMultiplier"};
            int[] values = {8000, 50, 15, 50, 15};
            for (int i = 0; i < names.length; i++) field(instance, names[i], values[i]);
            ThermalExpansionHelper.reset(); CAPTURE.errors = 0;
            invoke(type.getMethod("PostInit", FMLPostInitializationEvent.class), instance,
                   new FMLPostInitializationEvent());
            return new ArrayList<String>(ThermalExpansionHelper.recipes);
        }
        @SuppressWarnings("unchecked")
        NonNullList<ItemStack> ingots(String legacy, Material material) throws Exception {
            Method method = type.getDeclaredMethod("gc112$ingots", String.class, Material.class);
            method.setAccessible(true);
            return (NonNullList<ItemStack>) invoke(method, null, legacy, material);
        }
    }
    static Object invoke(Method method, Object receiver, Object... args) throws Exception {
        try { return method.invoke(receiver, args); }
        catch (InvocationTargetException exception) {
            Throwable cause = exception.getCause();
            if (cause instanceof Exception) throw (Exception) cause;
            if (cause instanceof Error) throw (Error) cause;
            throw new AssertionError(cause);
        }
    }
    static void require(boolean valid, String message) {
        checks++; if (!valid) throw new AssertionError(message);
    }
    static void reset() {
        OreDictionary.reset(); TinkerRegistry.materials.clear(); TinkerRegistry.parts.clear();
        FluidRegistry.fluids.clear(); ThermalExpansionHelper.reset();
    }
    static Material material(String name) {
        Fluid fluid = new Fluid(name); FluidRegistry.fluids.put(name, fluid);
        Material material = new Material(name, fluid); TinkerRegistry.materials.add(material);
        return material;
    }
    static ItemStack stack(String name, int count, int meta) {
        return new ItemStack(new Item("thermaltest:" + name), count, meta);
    }
    static void ore(Material material, String name, ItemStack stack, int amount) {
        OreDictionary.registerOre(name, stack); material.addItem(name, 1, amount);
    }
    static void parity(Mod original, Mod patched, String... blacklist) throws Exception {
        List<String> expected = original.recipes(blacklist);
        int errors = CAPTURE.errors;
        List<String> actual = patched.recipes(blacklist);
        require(expected.equals(actual), "Recipe/order/energy/amount parity changed: " + expected + " / " + actual);
        require(errors == 0 && CAPTURE.errors == 0, "Valid legacy recipes logged errors"); parityCases++;
    }
    static void legacyParity(Mod original, Mod patched) throws Exception {
        for (int i = 0; i < 12; i++) {
            reset(); String name = "legacy" + i;
            Material material = material(name);
            ore(material, "ingotLegacy" + i, stack(name + "_a", 1, i), 144);
            OreDictionary.registerOre("ingotLegacy" + i, stack(name + "_b", 1, i + 1));
            TinkerRegistry.parts.add(new ToolPart("thermaltest:part", 72 + i * 12));
            parity(original, patched);
        }
        reset(); Material blocked = material("blocked");
        ore(blocked, "ingotBlocked", stack("blocked", 1, 0), 144);
        TinkerRegistry.parts.add(new ToolPart("thermaltest:part", 144));
        parity(original, patched, "blocked");
        reset(); Material uncastable = material("uncastable"); uncastable.castable = false;
        ore(uncastable, "ingotUncastable", stack("uncastable", 1, 0), 144);
        parity(original, patched);
        reset(); Material noFluid = new Material("nofluid", null); TinkerRegistry.materials.add(noFluid);
        ore(noFluid, "ingotNofluid", stack("nofluid", 1, 0), 144);
        parity(original, patched);
    }
    static void lookupEdges(Mod patched) throws Exception {
        reset(); Material material = material("electrical_steel");
        ItemStack first = stack("steel", 8, 3);
        ore(material, "ingotElectricalSteel", first, 144);
        OreDictionary.registerOre("ingotDuplicate", first);
        ItemStack second = stack("steel_other", 4, 2); OreDictionary.registerOre("ingotElectricalSteel", second);
        ore(material, "dustElectricalSteel", stack("dust", 1, 0), 144);
        ore(material, "ingotNugget", stack("nugget", 1, 0), 16);
        ore(material, "ingotBlock", stack("block", 1, 0), 1296);
        ItemStack tagged = stack("tagged", 1, 0); tagged.func_77982_d(new NBTTagCompound());
        ore(material, "ingotTagged", tagged, 144);
        ore(material, "ingotWildcard", stack("wildcard", 1, OreDictionary.WILDCARD_VALUE), 144);
        OreDictionary.registerOre("ingotUnrelated", stack("unrelated", 1, 0));
        OreDictionary.getOres("ingotEmpty", true).add(ItemStack.field_190927_a);
        String[] names = OreDictionary.getOreNames();
        List<ItemStack> registered = new ArrayList<ItemStack>(OreDictionary.getOres("ingotElectricalSteel"));
        String before = registered.toString();
        NonNullList<ItemStack> selected = patched.ingots("ingotElectrical_steel", material);
        require(selected.size() == 2, "Lookup accepted unsafe or duplicate stacks: " + selected);
        require(selected.get(0).func_190916_E() == 1 && selected.get(1).func_190916_E() == 1, "Not single ingots");
        require(Arrays.equals(names, OreDictionary.getOreNames()), "Absent legacy ore mutated registry");
        require(before.equals(registered.toString()), "Lookup mutated provider stacks");
        require(selected.get(0) != registered.get(0), "Lookup returned registry-owned stack");
        List<String> recipes = patched.recipes();
        require(CAPTURE.errors == 0 && recipes.size() == 8, "Expected exactly four recipes per safe ingot");
        reset(); Material nonIngot = material("milk");
        ore(nonIngot, "foodCheese", stack("cheese", 1, 0), 144);
        TinkerRegistry.parts.add(new ToolPart("thermaltest:cheese_part", 72));
        require(patched.ingots("ingotMilk", nonIngot).isEmpty(), "Food accepted as ingot");
        List<String> parts = patched.recipes();
        require(CAPTURE.errors == 0 && parts.size() == 4, "Non-ingot skip removed tool-part recipes");
    }
    static void corpus(Mod original, Mod patched, Path manifest) throws Exception {
        reset(); List<String> lines = Files.readAllLines(manifest, StandardCharsets.UTF_8);
        List<Material> materials = new ArrayList<Material>();
        List<String[]> cases = new ArrayList<String[]>();
        int index = 0;
        for (String line : lines.subList(1, lines.size())) {
            String[] entry = line.split("\t"); cases.add(entry);
            Material material = material(entry[1]); materials.add(material);
            boolean ingot = !entry[4].equals("non_ingot");
            ore(material, entry[3], stack("case_" + index++, 1, 0), ingot ? 144 : 1296);
            if (ingot) ingotCases++; else nonIngotCases++;
        }
        require(cases.size() == 86, "Reference corpus count");
        List<String> originalRecipes = original.recipes(); corpusErrors = CAPTURE.errors;
        require(corpusErrors == 86 && originalRecipes.isEmpty(), "Original 86 errors were not reproduced");
        List<String> actual = patched.recipes(); patchedErrors = CAPTURE.errors;
        require(patchedErrors == 0, "Patched corpus logged ERRORs");
        int selectedCount = 0;
        for (int i = 0; i < cases.size(); i++) {
            String[] entry = cases.get(i);
            NonNullList<ItemStack> selected = patched.ingots(entry[2], materials.get(i));
            boolean ingot = !entry[4].equals("non_ingot");
            require(ingot ? !selected.isEmpty() : selected.isEmpty(), "Corpus classification: " + entry[1]);
            selectedCount += selected.size();
        }
        require(actual.size() == selectedCount * 4, "Lost or invented corpus ingot recipes");
        require(ingotCases + nonIngotCases == 86, "Incomplete corpus");
    }
    public static void main(String[] args) throws Exception {
        work = Paths.get(args[3]);
        CAPTURE.start(); LOG.addAppender(CAPTURE); LOG.setAdditive(false); LOG.setLevel(Level.ALL);
        try (Mod original = new Mod(Paths.get(args[0])); Mod patched = new Mod(Paths.get(args[1]))) {
            legacyParity(original, patched); lookupEdges(patched); corpus(original, patched, Paths.get(args[2]));
        } finally { LOG.removeAppender(CAPTURE); CAPTURE.stop(); }
        String result = "{\n  \"suite\": \"PASS\",\n  \"assertions\": " + checks
                + ",\n  \"legacy_parity_cases\": " + parityCases
                + ",\n  \"reference_cases\": 86,\n  \"ingot_cases\": " + ingotCases
                + ",\n  \"non_ingot_cases\": " + nonIngotCases
                + ",\n  \"original_error_logs\": " + corpusErrors
                + ",\n  \"patched_error_logs\": " + patchedErrors
                + ",\n  \"real_mantle_recipe_matching\": true,\n  \"test_suite_passes\": 1\n}\n";
        Files.write(work.resolve("results.json"), result.getBytes(StandardCharsets.UTF_8));
        System.out.print(result);
    }
}
