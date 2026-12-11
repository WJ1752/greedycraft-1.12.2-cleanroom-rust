import com.google.gson.*;
import greedycraft.reskillable.AdvancementRewardsTransformer;
import greedycraft.reskillable.RemovedRecipeRewards;
import java.io.InputStream;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Arrays;
import java.util.Map;
import java.util.jar.JarFile;
import net.minecraft.advancements.AdvancementRewards;
import net.minecraft.advancements.Criterion;
import net.minecraft.item.ItemStack;
import net.minecraft.item.crafting.CraftingManager;
import net.minecraft.item.crafting.IRecipe;
import net.minecraft.item.crafting.Ingredient;
import net.minecraft.item.crafting.ShapedRecipes;
import net.minecraft.util.NonNullList;
import net.minecraft.util.ResourceLocation;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.tree.analysis.Analyzer;
import org.objectweb.asm.tree.analysis.BasicValue;
import org.objectweb.asm.tree.analysis.BasicVerifier;

public final class VerifyWorker7 {
    private static int checks;

    public static void main(String[] args) throws Exception {
        verifyAdvancements(args[0], args[1], args[2]);
        verifyGuide();
        Object plugin = Class.forName("codersafterdark.reskillable.base.asm.LoadingPlugin").newInstance();
        String[] transformers = (String[]) plugin.getClass().getMethod("getASMTransformerClass").invoke(plugin);
        check(Arrays.equals(transformers, new String[] {"codersafterdark.reskillable.base.asm.ClassTransformer",
                "greedycraft.reskillable.AdvancementRewardsTransformer"}), "original and added Coremod transformers");
        System.out.println("PASS " + checks + " offline assertions; AdvancementManager loads four removed vanilla recipes, real CraftTweaker shaped recipe and existing Guide-API renderers");
    }

    private static void verifyAdvancements(String minecraftJar, String vanillaJar, String work) throws Exception {
        String target = "net.minecraft.advancements.Advancement$Builder";
        byte[] before;
        try (JarFile jar = new JarFile(minecraftJar); InputStream input = jar.getInputStream(jar.getJarEntry(target.replace('.', '/') + ".class"))) {
            before = read(input);
        }
        AdvancementRewardsTransformer transformer = new AdvancementRewardsTransformer();
        byte[] after = transformer.transform("obfuscated", target, before);
        check(!Arrays.equals(before, after), "full advancement builder patched before rewards and criteria");
        check(transformer.transform("obfuscated", target, after) == after, "runtime transformer idempotent");
        check(transformer.transform("other", "other", before) == before, "unrelated class untouched");
        check(transformer.transform("other", target, null) == null, "null class untouched");
        ClassNode node = new ClassNode();
        new ClassReader(after).accept(node, 0);
        for (MethodNode method : node.methods) new Analyzer<BasicValue>(new BasicVerifier()).analyze(node.name, method);
        Definer loader = new Definer(minecraftJar, target, after);
        Class<?> patched = loader.loadClass(target);
        Class<?> manager = loader.loadClass("net.minecraft.advancements.AdvancementManager");
        Gson parser = (Gson) manager.getField("field_192783_b").get(null);
        Gson originalParser = (Gson) Class.forName(manager.getName()).getField("field_192783_b").get(null);
        Class<?> original = Class.forName(target);
        Gson gson = new Gson();
        String[] files = {"redstone/iron_trapdoor", "misc/beacon", "decorations/enchanting_table", "decorations/crafting_table"};
        Path directory = Paths.get(work).resolve("manager-advancements");
        Map<ResourceLocation, IRecipe> emptyRegistry = new java.util.HashMap<ResourceLocation, IRecipe>(CraftingManager.RECIPES);
        try (JarFile jar = new JarFile(vanillaJar)) {
            for (String file : files) {
                JsonObject full;
                try (InputStream input = jar.getInputStream(jar.getJarEntry("assets/minecraft/advancements/recipes/" + file + ".json"))) {
                    full = gson.fromJson(new String(read(input), StandardCharsets.UTF_8), JsonObject.class);
                }
                String baseline = full.toString();
                check(rejectsRecipe(originalParser, full, original), "baseline unknown reward reproduced for " + file);
                JsonObject criteriaOnly = full.deepCopy();
                criteriaOnly.remove("rewards");
                check(rejectsRecipe(originalParser, criteriaOnly, original), "recipe criterion also needs the guard for " + file);
                JsonObject filtered = RemovedRecipeRewards.filterAdvancement(full);
                check(filtered != full && RemovedRecipeRewards.filterAdvancement(filtered) == filtered, "copy-on-write and idempotent guard for " + file);
                check(filtered.get("parent").equals(full.get("parent")) && filtered.get("requirements").equals(full.get("requirements")),
                        "parent and every requirements AND/OR group preserved for " + file);
                JsonObject disabled = filtered.getAsJsonObject("criteria").getAsJsonObject("has_the_recipe");
                check(disabled.get("trigger").getAsString().equals("minecraft:impossible") && !disabled.has("conditions"),
                        "absent recipe criterion stays unsatisfiable for " + file);
                for (Map.Entry<String, JsonElement> entry : full.getAsJsonObject("criteria").entrySet()) {
                    if (!entry.getKey().equals("has_the_recipe")) check(filtered.getAsJsonObject("criteria").get(entry.getKey()).equals(entry.getValue()),
                            "unrelated inventory criterion untouched for " + file);
                }
                Object result = parser.fromJson(full, patched);
                check(recipeRewards((AdvancementRewards) get(result, "field_192064_d")).length == 0, "removed recipe reward omitted for " + file);
                check(get(result, "field_192061_a").toString().equals(full.get("parent").getAsString()), "parent parsed by Minecraft for " + file);
                Map<?, ?> criteria = (Map<?, ?>) get(result, "field_192065_e");
                check(criteria.keySet().equals(full.getAsJsonObject("criteria").keySet()), "all criterion names parsed for " + file);
                check(((Criterion) criteria.get("has_the_recipe")).func_192143_a().func_192244_a().toString().equals("minecraft:impossible"),
                        "real impossible trigger parsed for " + file);
                check(Arrays.deepEquals((String[][]) get(result, "field_192066_f"), gson.fromJson(full.get("requirements"), String[][].class)),
                        "requirements parsed without broadening unlock for " + file);
                check(full.toString().equals(baseline), "input JSON unchanged for " + file);
                Path fixture = directory.resolve("minecraft/recipes/" + file + ".json");
                Files.createDirectories(fixture.getParent());
                Files.write(fixture, baseline.getBytes(StandardCharsets.UTF_8));
            }
        }
        // Invoke the real manager's file loader without its constructor's Forge/world bootstrap.
        Object instance = allocate(manager);
        set(manager, instance, "field_192785_d", directory.toFile());
        Method load = manager.getDeclaredMethod("func_192781_c");
        load.setAccessible(true);
        Map<?, ?> loaded = (Map<?, ?>) load.invoke(instance);
        check(loaded.size() == files.length, "AdvancementManager file loader retains all four vanilla advancements");
        for (String file : files) check(loaded.containsKey(new ResourceLocation("minecraft:recipes/" + file)), "AdvancementManager loaded " + file);
        check(Boolean.FALSE.equals(manager.getMethod("func_193767_b").invoke(instance)), "AdvancementManager reports no parsing errors");
        check(CraftingManager.RECIPES.equals(emptyRegistry), "removed recipes remain absent after complete advancement parsing");
        NonNullList<Ingredient> ingredients = NonNullList.func_191196_a();
        IRecipe validRecipe = new ShapedRecipes("test", 1, 0, ingredients, new ItemStack("custom output"));
        CraftingManager.RECIPES.put(new ResourceLocation("crafttweaker:custom"), validRecipe);
        CraftingManager.RECIPES.put(new ResourceLocation("minecraft:beacon"), validRecipe);
        Map<ResourceLocation, IRecipe> savedRecipes = new java.util.HashMap<ResourceLocation, IRecipe>(CraftingManager.RECIPES);
        JsonObject mixed = gson.fromJson("{\"experience\":37,\"loot\":[\"test:loot\"],\"function\":\"test:function\",\"recipes\":[\"minecraft:iron_trapdoor\",\"crafttweaker:custom\",\"minecraft:beacon\"]}", JsonObject.class);
        Object builder = parser.fromJson(advancement(mixed, "crafttweaker:custom"), patched);
        AdvancementRewards result = (AdvancementRewards) get(builder, "field_192064_d");
        check(Arrays.equals(recipeRewards(result), new ResourceLocation[] {new ResourceLocation("crafttweaker:custom"), new ResourceLocation("minecraft:beacon")}), "custom and restored vanilla recipe rewards retained in order");
        JsonObject filtered = RemovedRecipeRewards.filter(mixed).getAsJsonObject();
        check(filtered.get("experience").equals(mixed.get("experience")) && filtered.get("loot").equals(mixed.get("loot"))
                && filtered.get("function").equals(mixed.get("function")), "experience, loot, function rewards retained");
        check(CraftingManager.RECIPES.equals(savedRecipes), "recipe registry never mutated");
        JsonObject restored = advancement(gson.fromJson("{\"recipes\":[\"minecraft:beacon\"]}", JsonObject.class), "beacon");
        check(RemovedRecipeRewards.filterAdvancement(restored) == restored, "restored vanilla reward and criterion need no adaptation");
        Map<?, ?> restoredCriteria = (Map<?, ?>) get(parser.fromJson(restored, patched), "field_192065_e");
        check(((Criterion) restoredCriteria.get("recipe")).func_192143_a().func_192244_a().toString().equals("minecraft:recipe_unlocked"),
                "real restored recipe trigger retained");
        for (String json : new String[] {"null", "42", "[]", "{}", "{\"recipes\":42}", "{\"recipes\":[42,null,\"test:typo\"]}", "{\"recipes\":[\"minecraft:beacon\"]}"}) {
            JsonElement value = gson.fromJson(json, JsonElement.class);
            check(RemovedRecipeRewards.filter(value) == value, "unchanged or malformed JSON retained: " + json);
        }
        check(rejectsRecipe(parser, advancement(gson.fromJson("{\"recipes\":[\"test:typo\"]}", JsonObject.class), "test:typo"), patched),
                "unrelated broken reward retains validation");
        check(rejectsRecipe(parser, advancement(new JsonObject(), "test:typo"), patched), "unrelated broken criterion retains validation");
        check(rejectsRecipe(parser, advancement(new JsonObject(), "test:beacon"), patched), "other namespaces are never hidden");
        check(CraftingManager.RECIPES.equals(savedRecipes), "all validation leaves the recipe registry unchanged");
    }

    private static JsonObject advancement(JsonObject rewards, String recipe) {
        JsonObject conditions = new JsonObject();
        conditions.addProperty("recipe", recipe);
        JsonObject criterion = new JsonObject();
        criterion.addProperty("trigger", "minecraft:recipe_unlocked");
        criterion.add("conditions", conditions);
        JsonObject criteria = new JsonObject();
        criteria.add("recipe", criterion);
        JsonObject result = new JsonObject();
        result.add("criteria", criteria);
        result.add("rewards", rewards);
        return result;
    }

    private static boolean rejectsRecipe(Gson parser, JsonObject input, Class<?> type) {
        try { parser.fromJson(input, type); }
        catch (JsonSyntaxException failure) { return failure.getMessage().contains("Unknown recipe"); }
        return false;
    }

    private static ResourceLocation[] recipeRewards(AdvancementRewards result) throws Exception {
        Field recipes = AdvancementRewards.class.getDeclaredField("field_192117_d");
        recipes.setAccessible(true);
        return (ResourceLocation[]) recipes.get(result);
    }

    private static void verifyGuide() throws Exception {
        Class<?> page = Class.forName("amerifrance.guideapi.page.PageIRecipe");
        Method dispatch = page.getDeclaredMethod("getRenderer", IRecipe.class);
        dispatch.setAccessible(true);
        Class<?> ct = Class.forName("crafttweaker.mc1120.recipes.MCRecipeShaped");
        Field rendererRecipe = Class.forName("amerifrance.guideapi.api.IRecipeRenderer$RecipeRendererBase").getDeclaredField("recipe");
        rendererRecipe.setAccessible(true);
        for (int[] size : new int[][] {{1, 1}, {2, 3}, {3, 2}, {3, 3}}) {
            Object recipe = allocate(ct);
            NonNullList<Ingredient> ingredients = NonNullList.func_191197_a(size[0] * size[1], Ingredient.field_193370_a);
            set(ct, recipe, "width", size[0]);
            set(ct, recipe, "height", size[1]);
            set(ct.getSuperclass(), recipe, "ingredientList", ingredients);
            set(ct.getSuperclass(), recipe, "outputStack", new ItemStack("CraftTweaker output with NBT marker"));
            crafttweaker.api.minecraft.CraftTweakerMC.output = new ItemStack("CraftTweaker output with NBT marker");
            Object renderer = dispatch.invoke(null, recipe);
            check(renderer.getClass().getName().equals("amerifrance.guideapi.page.reciperenderer.ShapedRecipesRenderer"), "existing shaped renderer selected for real MCRecipeShaped");
            ShapedRecipes display = (ShapedRecipes) rendererRecipe.get(renderer);
            check(display.field_77576_b == size[0] && display.field_77577_c == size[1], "CraftTweaker width and height preserved");
            check(display.func_192400_c() == ingredients, "original Ingredient objects, alternatives and empty slots preserved");
            check(display.func_77571_b().marker.equals("CraftTweaker output with NBT marker"), "output copy retained");
            Object recipePage = page.getConstructor(IRecipe.class).newInstance(recipe);
            check(page.getField("recipe").get(recipePage) == recipe, "book keeps original CraftTweaker gameplay recipe");
            Field valid = page.getDeclaredField("isValid");
            valid.setAccessible(true);
            check(valid.getBoolean(recipePage), "CraftTweaker book page remains visible");
            check(((IRecipe) recipe).func_192400_c() == ingredients, "input CraftTweaker recipe unmodified");
        }
        NonNullList<Ingredient> inputs = NonNullList.func_191196_a();
        IRecipe vanilla = new ShapedRecipes("original", 1, 0, inputs, new ItemStack("vanilla"));
        Object vanillaRenderer = dispatch.invoke(null, vanilla);
        check(rendererRecipe.get(vanillaRenderer) == vanilla, "existing vanilla dispatch preserved without adaptation");
    }

    private static void set(Class<?> type, Object instance, String name, Object value) throws Exception {
        Field field = type.getDeclaredField(name);
        field.setAccessible(true);
        field.set(instance, value);
    }

    private static Object get(Object instance, String name) throws Exception {
        Field field = instance.getClass().getDeclaredField(name);
        field.setAccessible(true);
        return field.get(instance);
    }

    private static Object allocate(Class<?> type) throws Exception {
        Class<?> unsafeType = Class.forName("sun.misc.Unsafe");
        Field unsafeField = unsafeType.getDeclaredField("theUnsafe");
        unsafeField.setAccessible(true);
        return unsafeType.getMethod("allocateInstance", Class.class).invoke(unsafeField.get(null), type);
    }

    private static byte[] read(InputStream input) throws Exception {
        java.io.ByteArrayOutputStream output = new java.io.ByteArrayOutputStream();
        byte[] buffer = new byte[8192];
        int length;
        while ((length = input.read(buffer)) >= 0) output.write(buffer, 0, length);
        return output.toByteArray();
    }

    private static void check(boolean passed, String message) {
        if (!passed) throw new AssertionError(message);
        checks++;
    }

    private static final class Definer extends ClassLoader {
        private final Map<String, byte[]> definitions = new java.util.HashMap<String, byte[]>();

        Definer(String minecraftJar, String target, byte[] bytes) throws Exception {
            definitions.put(target, bytes);
            try (JarFile jar = new JarFile(minecraftJar)) {
                for (String name : new String[] {"net.minecraft.advancements.AdvancementManager", "net.minecraft.advancements.AdvancementManager$1"}) {
                    try (InputStream input = jar.getInputStream(jar.getJarEntry(name.replace('.', '/') + ".class"))) { definitions.put(name, read(input)); }
                }
            }
        }

        @Override
        protected synchronized Class<?> loadClass(String name, boolean resolve) throws ClassNotFoundException {
            if (!definitions.containsKey(name)) return super.loadClass(name, resolve);
            Class<?> type = findLoadedClass(name);
            if (type == null) {
                byte[] bytes = definitions.get(name);
                type = defineClass(name, bytes, 0, bytes.length);
            }
            if (resolve) resolveClass(type);
            return type;
        }
    }
}
