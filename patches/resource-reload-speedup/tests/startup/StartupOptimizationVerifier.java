import greedycraft.resourcefastpath.StartupFastHelper;
import java.util.*;
import testsupport.MockPack;
import testsupport.MockPack.Location;

/** Deterministic regressions for the four startup shortcuts; no game initialization. */
public final class StartupOptimizationVerifier {
    private static int checks, differential;
    private static void check(boolean value, String message) {
        checks++; if (!value) throw new AssertionError(message);
    }
    public static void main(String[] args) throws Exception {
        domains(); quads(); bottles(); ovens();
        System.out.println("PASS " + checks + " optimization checks; oven differential=" + differential
                + "; 500 recipes x 200 overrides; unrelated custom-pack probes=0");
    }
    private static void domains() {
        MockPack custom = new MockPack("quark");
        custom.resources.add("quark:emote");
        custom.resources.add("minecraft:emote");
        custom.resources.add("enderio:emote");
        List<MockPack> packs = Collections.singletonList(custom);
        StartupFastHelper.clearDomainIndex();
        for (String domain : new String[] {"minecraft", "enderio"})
            for (int i = 0; i < 1000; i++)
                check(StartupFastHelper.findDefiningPack(new Location(domain, "emote"), packs) == null, "custom domain excluded");
        check(custom.calls == 0, "non-forge custom pack never probed outside quark");
        check(StartupFastHelper.findDefiningPack(new Location("quark", "emote"), packs) == custom, "custom domain hit");
        check(StartupFastHelper.findDefiningPack(new Location("quark", "missing"), packs) == null, "custom domain miss");
        check(custom.calls == 2, "custom pack probed only in its domain");
        MockPack unknownForge = new MockPack("quark"); unknownForge.source = new java.io.File("unknown-pack");
        unknownForge.resources.add("enderio:emote");
        check(StartupFastHelper.findDefiningPack(new Location("enderio", "emote"),
                Collections.singletonList(unknownForge)) == unknownForge, "unknown Forge pack retains fallback");
    }
    private static void quads() {
        Object[] accepted = {new net.minecraft.client.renderer.block.model.BakedQuad(),
                new net.minecraftforge.client.model.pipeline.UnpackedBakedQuad(),
                new net.minecraft.client.renderer.block.model.BlockFaceUV(), new bvp(), new bvx()};
        String old = System.getProperty("gc112.disableFoamFixQuadSkip");
        try {
            System.clearProperty("gc112.disableFoamFixQuadSkip");
            for (Object value : accepted) check(StartupFastHelper.skipFoamFixDeduplicate(value), "StellarCore object skipped");
            for (Object value : new Object[] {null, "string", new Object(), new int[4],
                    new net.minecraft.client.renderer.block.model.SimpleBakedModel()})
                check(!StartupFastHelper.skipFoamFixDeduplicate(value), "other deduplication retained");
            System.setProperty("gc112.disableFoamFixQuadSkip", "true");
            for (Object value : accepted) check(!StartupFastHelper.skipFoamFixDeduplicate(value), "quad opt-out");
        } finally {
            if (old == null) System.clearProperty("gc112.disableFoamFixQuadSkip");
            else System.setProperty("gc112.disableFoamFixQuadSkip", old);
        }
    }
    public static class Stack {
        final Object item; final int metadata;
        Stack(Object item, int metadata) { this.item = item; this.metadata = metadata; }
        public Object func_77973_b() { return item; }
    }
    public static final class McpStack {
        public Object getItem() { return net.minecraft.init.Items.field_151069_bo; }
    }
    public static final class ObfStack {
        public Object c() { return net.minecraft.init.Items.field_151068_bn; }
    }
    private static void bottles() {
        for (Object item : new Object[] {net.minecraft.init.Items.field_151069_bo, net.minecraft.init.Items.field_151068_bn})
            check(StartupFastHelper.isVanillaBottleOrPotionStack(new Stack(item, 0)), "bottle/potion accepted");
        check(!StartupFastHelper.isVanillaBottleOrPotionStack(new Stack(new Object(), 0)), "ordinary item excluded");
        check(!StartupFastHelper.isVanillaBottleOrPotionStack(new Stack(null, 0)), "empty stack excluded");
        check(!StartupFastHelper.isVanillaBottleOrPotionStack(null), "null excluded");
        check(StartupFastHelper.isVanillaBottleOrPotionStack(new McpStack()), "MCP getItem");
        check(StartupFastHelper.isVanillaBottleOrPotionStack(new ObfStack()), "obfuscated getItem");
        check(StartupFastHelper.isVanillaBottleOrPotionStack(new Object()), "unknown stack keeps original checks");
    }
    public static class Input {
        final List<Stack> inputs;
        boolean failOnce;
        Input(List<Stack> inputs) { this.inputs = inputs; }
        public List<Stack> getInputs() {
            if (failOnce) { failOnce = false; throw new IllegalStateException("index metadata unavailable"); }
            return inputs;
        }
    }
    public static class Recipe {
        public final Input input;
        final Object wildcardItem;
        final boolean wildcardMetadata;
        int calls;
        Recipe(List<Stack> inputs, Object wildcardItem, boolean wildcardMetadata) {
            input = new Input(inputs); this.wildcardItem = wildcardItem; this.wildcardMetadata = wildcardMetadata;
        }
        public boolean matches(Stack stack) {
            calls++;
            if (stack == null) return false;
            if (wildcardItem != null) return stack.item == wildcardItem;
            if (input.inputs == null) return false;
            for (Stack candidate : input.inputs) if (candidate != null && candidate.item == stack.item
                    && (wildcardMetadata || candidate.metadata == stack.metadata)) return true;
            return false;
        }
    }
    private static boolean linear(Recipe recipe, List<Recipe> overrides) {
        for (Recipe override : overrides) for (Stack stack : recipe.input.getInputs())
            if (override.matches(stack)) return true;
        return false;
    }
    private static void compare(List<Recipe> recipes, List<Recipe> overrides) {
        for (Recipe recipe : recipes) {
            boolean expected = linear(recipe, overrides);
            check(StartupFastHelper.isOvenHidden(recipe, overrides) == expected, "oven differential " + differential);
            differential++;
        }
    }
    private static void ovens() throws Exception {
        Random random = new Random(0x112);
        Object[] items = new Object[100];
        for (int i = 0; i < items.length; i++) items[i] = new Object();
        List<Recipe> recipes = new ArrayList<Recipe>(), overrides = new ArrayList<Recipe>();
        for (int i = 0; i < 500; i++) {
            List<Stack> inputs = new ArrayList<Stack>();
            if (i % 17 != 0) for (int n = 0; n <= i % 3; n++)
                inputs.add(new Stack(items[random.nextInt(items.length)], random.nextInt(8)));
            recipes.add(new Recipe(inputs, null, false));
        }
        for (int i = 0; i < 200; i++) {
            List<Stack> inputs = new ArrayList<Stack>(); Object fallback = null;
            if (i % 29 == 0) fallback = items[i % items.length]; // Non-enumerable ore match.
            else if (i % 31 == 0) { inputs.add(new Stack(null, 0)); fallback = items[i % items.length]; }
            else if (i % 37 == 0) { inputs = null; fallback = items[i % items.length]; }
            else for (int n = 0; n <= i % 4; n++)
                inputs.add(new Stack(items[random.nextInt(60)], random.nextInt(8)));
            overrides.add(new Recipe(inputs, fallback, i % 7 == 0));
        }
        compare(recipes, overrides);
        Object previous = index();
        overrides.add(new Recipe(Collections.singletonList(new Stack(items[99], 7)), null, false));
        compare(recipes, overrides); check(previous != index(), "size invalidation"); previous = index();
        overrides.set(0, new Recipe(Collections.singletonList(new Stack(items[98], 6)), null, false));
        compare(recipes, overrides); check(previous != index(), "first identity invalidation"); previous = index();
        overrides.set(overrides.size() - 1, new Recipe(Collections.singletonList(new Stack(items[97], 5)), null, false));
        compare(recipes, overrides); check(previous != index(), "last identity invalidation"); previous = index();
        overrides = new ArrayList<Recipe>(overrides);
        compare(recipes, overrides); check(previous != index(), "list reference invalidation");
        overrides.remove(overrides.size() - 1); compare(recipes, overrides);
        Recipe uncertain = new Recipe(Collections.singletonList(new Stack(items[99], 7)), null, false);
        uncertain.input.failOnce = true;
        check(StartupFastHelper.isOvenHidden(new Recipe(Collections.singletonList(new Stack(items[99], 7)), null, false),
                Collections.singletonList(uncertain)), "metadata error falls back to original linear scan");
        Recipe repeated = new Recipe(Arrays.asList(new Stack(items[0], 1), new Stack(items[0], 2)), null, false);
        Recipe miss = new Recipe(Collections.singletonList(new Stack(items[0], 7)), null, false);
        check(!StartupFastHelper.isOvenHidden(miss, Arrays.asList(repeated, repeated)), "duplicate override miss");
        check(repeated.calls == 1, "candidate identity deduplicated per item");
        Recipe unrelated = new Recipe(Collections.singletonList(new Stack(items[1], 1)), null, false);
        check(!StartupFastHelper.isOvenHidden(miss, Collections.singletonList(unrelated)), "unrelated item miss");
        check(unrelated.calls == 0, "unrelated items never matched");
        check(!StartupFastHelper.isOvenHidden(null, overrides), "null recipe");
        check(!StartupFastHelper.isOvenHidden(miss, null), "null overrides");
        check(!StartupFastHelper.isOvenHidden(miss, Collections.emptyList()), "empty overrides");
    }
    private static Object index() throws Exception {
        java.lang.reflect.Field field = StartupFastHelper.class.getDeclaredField("ovenIndex");
        field.setAccessible(true); return field.get(null);
    }
}
class bvp {}
class bvx {}
