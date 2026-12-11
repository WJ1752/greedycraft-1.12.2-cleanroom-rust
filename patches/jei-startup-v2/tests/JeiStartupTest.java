import java.lang.reflect.*;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;
import java.util.regex.Pattern;

import mezz.jei.api.ingredients.*;
import mezz.jei.api.recipe.*;
import mezz.jei.recipes.*;
import mezz.jei.runtime.SubtypeRegistry;
import mezz.jei.api.ISubtypeRegistry;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import mezz.jei.ingredients.StartupTextHelpers;

/** Executes the real baseline/patched JEI classes; fixtures supply only absent game services. */
public final class JeiStartupTest {
    private static int uidCalls;
    private static long sink;
    private static final Pattern SPACE = Pattern.compile("\\s");
    private static final Pattern FORMAT = Pattern.compile("(?i)§[0-9A-FK-OR]");
    private static final IIngredientHelper<String> HELPER = new IIngredientHelper<String>() {
        public String getMatch(Iterable<String> all, String value) { return value; }
        public String getDisplayName(String value) { return value; }
        public String getUniqueId(String value) { uidCalls++; return value; }
        public String getWildcardId(String value) { return value; }
        public String getModId(String value) { return "test"; }
        public String getResourceId(String value) { return value; }
        public String copyIngredient(String value) { return value; }
        public String getErrorInfo(String value) { return value; }
    };
    private static final class Category implements IRecipeCategory<IRecipeWrapper> {
        private final String uid;
        Category(String uid) { this.uid = uid; }
        public String getUid() { return uid; }
        public String getTitle() { return uid; }
        public String getModName() { return "test"; }
        public mezz.jei.api.gui.IDrawable getBackground() { return null; }
        public void setRecipe(mezz.jei.api.gui.IRecipeLayout layout, IRecipeWrapper wrapper,
                IIngredients ingredients) { }
    }
    private static final class Wrapper implements IRecipeWrapper {
        private final int id;
        Wrapper(int id) { this.id = id; }
        public void getIngredients(IIngredients ingredients) { }
        public String toString() { return Integer.toString(id); }
    }
    @SuppressWarnings({"rawtypes", "unchecked"})
    public static void main(String[] args) throws Exception {
        boolean patched = Boolean.parseBoolean(args[0]);
        IIngredientRegistry registry = (IIngredientRegistry) Proxy.newProxyInstance(
                JeiStartupTest.class.getClassLoader(), new Class<?>[] {IIngredientRegistry.class},
                (proxy, method, parameters) -> {
                    if (method.getName().equals("getIngredientHelper")) return HELPER;
                    throw new UnsupportedOperationException(method.getName());
                });
        List<IRecipeCategory> categories = Arrays.<IRecipeCategory>asList(
                new Category("a"), new Category("b"), new Category("c"));
        RecipeMap map = new RecipeMap(new RecipeCategoryComparator(categories), registry);
        IIngredientType<String> type = () -> String.class;
        Random random = new Random(6112);
        List<List<String>> inputs = new ArrayList<List<String>>();
        int expectedCalls = 0;
        long start = System.nanoTime();
        for (int i = 0; i < 20000; i++) {
            String first = "uid-" + random.nextInt(1000);
            String second = "uid-" + random.nextInt(1000);
            List<String> values = Arrays.asList(first, first, null, second);
            inputs.add(values);
            int unique = first.equals(second) ? 1 : 2;
            expectedCalls += 3 + (patched ? 0 : unique);
            Map<IIngredientType, List> ingredients = new HashMap<IIngredientType, List>();
            ingredients.put(type, values);
            // Most recipes are grouped, but interleaved categories exercise the fallback contains check.
            map.addRecipe(new Wrapper(i), categories.get((i / 5000 + i % 13) % 3), ingredients);
        }
        double recipeMs = (System.nanoTime() - start) / 1e6;
        check(uidCalls == expectedCalls, "UID calls " + uidCalls + " != " + expectedCalls);
        StringBuilder snapshot = new StringBuilder();
        for (int i = 0; i < 1000; i++) {
            String uid = "uid-" + i;
            snapshot.append(uid).append(map.getRecipeCategories(uid));
            for (IRecipeCategory category : categories) {
                snapshot.append(category.getUid()).append(map.getRecipeWrappers(category, uid));
            }
        }
        // The helper must recompute on the next call; no ingredient UID is retained across operations.
        HELPER.getUniqueId("mutated");
        System.out.printf(Locale.ROOT, "PASS actual RecipeMap recipes=20000 duplicate/null inputs preserved uidCalls=%d recipeMs=%.3f%n", expectedCalls, recipeMs);
        System.out.println("PARITY recipeSnapshot=" + hex(MessageDigest.getInstance("SHA-256").digest(
                snapshot.toString().getBytes(StandardCharsets.UTF_8))));
        subtype(patched);
        diagnosticPaths(patched);
        if (patched) text();
    }

    private static void subtype(boolean patched) {
        SubtypeRegistry registry = new SubtypeRegistry();
        Item item = new Item();
        registry.registerSubtypeInterpreter(item, stack -> "first");
        for (int i = 0; i < 22; i++) {
            registry.registerSubtypeInterpreter(item, stack -> "second");
        }
        check("first".equals(registry.getSubtypeInfo(new ItemStack(item))), "First interpreter replaced");
        check(mezz.jei.util.Log.errors == (patched ? 0 : 22), "Duplicate ERROR count");
        check(mezz.jei.util.Log.debugs == (patched ? 22 : 0), "Duplicate DEBUG count");
        try {
            registry.registerSubtypeInterpreter(null, stack -> "null");
            throw new AssertionError("Null validation removed");
        } catch (NullPointerException expected) { }
        System.out.println("PASS actual SubtypeRegistry first interpreter preserved duplicates=22 errors="
                + mezz.jei.util.Log.errors + " null validation preserved");
    }

    private static void text() throws Exception {
        Method names = Class.forName("mezz.jei.ingredients.IngredientListElement")
                .getDeclaredMethod("addModNameStrings", Set.class, String.class, String.class);
        names.setAccessible(true);
        Method formatting = Class.forName("mezz.jei.ingredients.IngredientInformation")
                .getDeclaredMethod("removeChatFormatting", String.class);
        formatting.setAccessible(true);
        String[] values = {"", "GreedyCraft", "A B\tC\nD\rE\fF\u000bG",
                "A\u00a0B\u2003C", "§aGreen §lBold", "§xunknown", "星 辉魔法", "§"};
        int cases = 0;
        for (String value : values) {
            check(SPACE.matcher(value).replaceAll("").equals(StartupTextHelpers.removeSpaces(value)), "Whitespace parity");
            check(FORMAT.matcher(value).replaceAll("").equals(formatting.invoke(null, value)), "Formatting parity");
            Set<String> actual = new HashSet<String>();
            names.invoke(null, actual, value, value);
            String lower = value.toLowerCase(Locale.ENGLISH);
            Set<String> expected = new HashSet<String>(Arrays.asList(value,
                    SPACE.matcher(lower).replaceAll(""), SPACE.matcher(value).replaceAll("")));
            check(expected.equals(actual), "Actual mod name search strings");
            cases++;
        }
        check("".equals(formatting.invoke(null, new Object[] {null})), "Null formatting");
        Random random = new Random(52);
        for (int test = 0; test < 10000; test++) {
            StringBuilder value = new StringBuilder();
            for (int i = 0; i < 20; i++) value.append((char) random.nextInt(65536));
            String text = value.toString();
            check(SPACE.matcher(text).replaceAll("").equals(StartupTextHelpers.removeSpaces(text)), "Random whitespace parity");
            check(FORMAT.matcher(text).replaceAll("").equals(formatting.invoke(null, text)), "Random formatting parity");
        }
        // Exhaustively cover UTF-16 chars for the exact default Pattern \s classification.
        for (int c = 0; c <= 65535; c++) {
            String value = "x" + (char) c + "y";
            check(SPACE.matcher(value).replaceAll("").equals(StartupTextHelpers.removeSpaces(value)), "Character parity " + c);
        }
        System.out.println("PASS actual text paths modNameCases=" + cases
                + " randomStrings=10000 whitespaceChars=65536 null/color/Unicode parity");
        String[] corpus = new String[2048];
        for (int i = 0; i < corpus.length; i++) {
            corpus[i] = (i % 10 == 0 ? "§a" : "")
                    + (i % 3 == 0 ? "Astral Sorcery " : "greedycraft:item_") + i;
        }
        for (int i = 0; i < 3; i++) { benchmark(corpus, false); benchmark(corpus, true); }
        long oldNanos = benchmark(corpus, false);
        long newNanos = benchmark(corpus, true);
        System.out.printf(Locale.ROOT, "BENCH text operations=%d baselineMs=%.3f patchedMs=%.3f speedup=%.3fx checksum=%d%n",
                corpus.length * 40 * 2, oldNanos / 1e6, newNanos / 1e6, (double) oldNanos / newNanos, sink);
        check(StartupTextHelpers.class.getDeclaredFields().length == 0, "Retained text cache");
        check(RecipeIndexHelpers.class.getDeclaredFields().length == 0, "Retained recipe cache");
        System.out.println("PASS startup helpers retainedCacheFields=0");
    }

    private static void diagnosticPaths(boolean patched) throws Exception {
        mezz.jei.util.Log.errors = 0;
        mezz.jei.util.Log.debugs = 0;
        SubtypeRegistry registry = new SubtypeRegistry();
        net.minecraft.block.Block block = new net.minecraft.block.Block();
        registry.registerSubtypeInterpreter(block.item, stack -> "test");
        Object factory = Class.forName("mezz.jei.plugins.vanilla.ingredients.item.ItemStackListFactory")
                .getConstructor(ISubtypeRegistry.class).newInstance(registry);
        Method blocks = factory.getClass().getDeclaredMethod("addBlockAndSubBlocks",
                mezz.jei.startup.StackHelper.class, net.minecraft.block.Block.class, List.class, Set.class);
        blocks.setAccessible(true);
        List<ItemStack> list = new ArrayList<ItemStack>();
        Set<String> uids = new HashSet<String>();
        blocks.invoke(factory, new mezz.jei.startup.StackHelper(), block, list, uids);
        check(list.size() == 1 && !list.get(0).func_190926_b(), "Valid subblock dropped");
        check(mezz.jei.util.Log.errors == (patched ? 0 : 16), "Empty subblock diagnostic count");
        check(mezz.jei.util.Log.debugs == (patched ? 16 : 0), "Empty subblock debug count");
        if (patched) {
            Method add = factory.getClass().getDeclaredMethod("addItemStack",
                    mezz.jei.startup.StackHelper.class, ItemStack.class, List.class, Set.class);
            add.setAccessible(true);
            add.invoke(factory, new mezz.jei.startup.StackHelper(), new ItemStack(block.item, true), list, uids);
            check(list.size() == 1, "Empty stack registered");
            check(mezz.jei.util.Log.errors == 0, "Empty stack produced ERROR");
        }
        System.out.println("PASS actual ItemStackListFactory emptySubblocks=16 validSubblocks=1 errors="
                + mezz.jei.util.Log.errors);
        if (patched) {
            bound("mezz.jei.plugins.vanilla.crafting.CraftingRecipeChecker$CraftingRecipeValidator",
                    "gc112$logKnownEmptyRecipe", new String[] {
                        "Extra Utilities 2 extrautils2:shortcut_hopper class com.rwtema.extrautils2.crafting.AlwaysLast$XUShapedRecipeAlwaysLast"});
            bound("mezz.jei.ingredients.IngredientRegistry", "gc112$logKnownMissingIngredient", new String[] {
                "1xitem.item_broken_spawner@0 enderio:item_broken_spawner",
                "1xitem.forge.bucketFilled@0 forge:bucketfilled nbt:{Amount:1000,FluidName:\"hot_spring_water\",display:{Name:\"任何装有温泉水 * 1 mB 的容器\"}}",
                "1xitem.forge.bucketFilled@0 forge:bucketfilled nbt:{Amount:1000,FluidName:\"sakura.hot_spring_water\",display:{Name:\"任何装有温泉水 * 1 mB 的容器\"}}"});
            System.out.println("PASS bounded diagnostic helpers knownMessages=4 errors=0 unknownMessages=2 errors=2");
        }
    }

    private static void bound(String owner, String method, String[] known) throws Exception {
        // A generated probe copies the emitted helper body alone, avoiding unrelated client linking.
        Class<?> probe = Class.forName("DiagnosticProbe");
        Method logger = probe.getMethod(method, org.apache.logging.log4j.Logger.class, String.class, Object.class);
        mezz.jei.util.Log.errors = 0;
        mezz.jei.util.Log.debugs = 0;
        for (String value : known) logger.invoke(null, mezz.jei.util.Log.get(), "test", value);
        check(mezz.jei.util.Log.errors == 0 && mezz.jei.util.Log.debugs == known.length, owner + " known diagnostics");
        logger.invoke(null, mezz.jei.util.Log.get(), "test", "unknown:must-remain-error");
        check(mezz.jei.util.Log.errors == 1, owner + " unknown diagnostic hidden");
    }

    private static long benchmark(String[] corpus, boolean patched) {
        long sum = 0;
        long start = System.nanoTime();
        for (int iteration = 0; iteration < 40; iteration++) {
            for (String value : corpus) {
                String clean = patched ? StartupTextHelpers.removeChatFormatting(value)
                        : net.minecraft.util.text.TextFormatting.func_110646_a(value);
                String compact = patched ? StartupTextHelpers.removeSpaces(value) : SPACE.matcher(value).replaceAll("");
                sum += clean.length() + compact.length();
            }
        }
        sink = sum;
        return System.nanoTime() - start;
    }

    private static void check(boolean result, String message) {
        if (!result) throw new AssertionError(message);
    }
    private static String hex(byte[] bytes) {
        StringBuilder result = new StringBuilder();
        for (byte value : bytes) result.append(String.format("%02x", value & 255));
        return result.toString();
    }
}
