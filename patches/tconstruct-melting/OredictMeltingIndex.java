package slimeknights.tconstruct.smeltery;

import java.lang.reflect.Field;
import java.util.AbstractList;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.item.crafting.Ingredient;
import net.minecraft.util.NonNullList;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.fluids.Fluid;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.oredict.OreDictionary;
import net.minecraftforge.oredict.OreIngredient;
import org.apache.commons.lang3.tuple.Pair;
import slimeknights.mantle.util.RecipeMatch;
import slimeknights.mantle.util.RecipeMatchRegistry;
import slimeknights.tconstruct.library.TinkerRegistry;
import slimeknights.tconstruct.library.smeltery.MeltingRecipe;

/** Per-invocation candidate indexes; all final decisions still use the original matchers. */
public final class OredictMeltingIndex extends RecipeMatchRegistry {
    private static final Field VANILLA_INGREDIENT_INPUTS = ingredientField(Ingredient.class,
            "field_193371_b", "matchingStacks", "b");
    private static final Field ORE_INGREDIENT_INPUTS = ingredientField(OreIngredient.class, "ores");
    private static final Field MELTING_REGISTRY = ingredientField(TinkerRegistry.class, "meltingRegistry");
    private MatchIndex<MeltingRecipe> melting;
    private MatchIndex<RecipeMatch> ignored;
    private OreIndex ores;
    private boolean oresDirty;
    private boolean meltingDirty;
    private TrackedMeltingList tracked;
    private boolean listening;

    /** Observe the registry's existing List API; restore the original list in close(), including on failure. */
    @SuppressWarnings("unchecked")
    public static void begin(RecipeMatchRegistry registry) {
        if (MELTING_REGISTRY == null) return;
        OredictMeltingIndex index = (OredictMeltingIndex) registry;
        try {
            Object current = MELTING_REGISTRY.get(null);
            if (!(current instanceof List)) return;
            TrackedMeltingList tracked = new TrackedMeltingList((List<MeltingRecipe>) current, index);
            MELTING_REGISTRY.set(null, tracked);
            index.tracked = tracked;
        } catch (IllegalAccessException | RuntimeException unavailable) {
            // An inaccessible/replaced registry keeps the conservative snapshot implementation.
        }
        try {
            MinecraftForge.EVENT_BUS.register(index);
            index.listening = true;
        } catch (RuntimeException unavailable) {
            // Without event notifications, validate snapshots at each registration boundary.
        }
    }

    public static void close(RecipeMatchRegistry registry) {
        OredictMeltingIndex index = (OredictMeltingIndex) registry;
        if (index.listening) {
            MinecraftForge.EVENT_BUS.unregister(index);
            index.listening = false;
        }
        if (index.tracked == null) return;
        try {
            if (MELTING_REGISTRY.get(null) == index.tracked) MELTING_REGISTRY.set(null, index.tracked.delegate);
        } catch (IllegalAccessException | RuntimeException unavailable) {
            // The original API remains usable even if another transformer changes access restrictions.
        } finally {
            index.tracked = null;
        }
    }

    @SubscribeEvent
    public void onOreRegistration(OreDictionary.OreRegisterEvent event) {
        oresDirty = true;
        ignored = null;
        if (melting != null && !melting.dynamic.isEmpty()) meltingDirty = true;
    }

    public static MeltingRecipe getMelting(ItemStack stack, RecipeMatchRegistry registry) {
        OredictMeltingIndex index = (OredictMeltingIndex) registry;
        if (index.melting == null || index.meltingDirty) index.refreshMelting();
        for (MatchEntry<MeltingRecipe> entry : index.melting.candidates(stack)) {
            if (entry.value.matches(stack)) return entry.value;
        }
        return null;
    }

    /** Called after the unchanged registration call, including its cancellable Forge event. */
    public static void afterRegistration(RecipeMatchRegistry registry) {
        OredictMeltingIndex index = (OredictMeltingIndex) registry;
        if (index.tracked != null) {
            try {
                if (MELTING_REGISTRY.get(null) != index.tracked) {
                    index.tracked = null;
                    index.meltingDirty = true;
                }
            } catch (IllegalAccessException unavailable) {
                index.tracked = null;
                index.meltingDirty = true;
            }
        }
        if (index.tracked == null) {
            index.refreshMelting();
        } else if (!index.listening && index.melting != null) {
            for (MatchEntry<MeltingRecipe> entry : index.melting.dynamic) {
                if (!entry.unchanged()) {
                    index.meltingDirty = true;
                    break;
                }
            }
        }
        if (index.tracked == null || !index.listening) {
            index.ignored = null;
            index.oresDirty = true;
        }
    }

    public static Map<Fluid, Set<Pair<String, Integer>>> oreFluids(
            Map<Fluid, Set<Pair<String, Integer>>> fluids, RecipeMatchRegistry registry, Ingredient ingredient) {
        // Display inputs are not a contract for a custom Ingredient.apply implementation.
        if (ingredient.getClass() != Ingredient.class && ingredient.getClass() != OreIngredient.class) {
            return fluids;
        }
        List<ItemStack> inputs = ingredientInputs(ingredient);
        if (inputs == null) return fluids;
        OredictMeltingIndex index = (OredictMeltingIndex) registry;
        if (index.ores == null || index.oresDirty) {
            if (index.ores == null || !index.ores.unchanged(fluids)) index.ores = new OreIndex(fluids);
            index.oresDirty = false;
        }
        return index.ores.candidates(inputs);
    }

    private static Field ingredientField(Class<?> type, String... names) {
        // Forge exposes expanded display stacks, but apply() uses the raw inputs instead.
        // A wildcard Item can expose different Items (or no variants) through getSubItems().
        for (String name : names) {
            try {
                Field field = type.getDeclaredField(name);
                field.setAccessible(true);
                return field;
            } catch (ReflectiveOperationException | RuntimeException unavailable) {
                // Mappings or an access restriction may make this optimization unavailable.
            }
        }
        return null;
    }

    @SuppressWarnings("unchecked")
    private static List<ItemStack> ingredientInputs(Ingredient ingredient) {
        Field field = ingredient.getClass() == Ingredient.class ? VANILLA_INGREDIENT_INPUTS : ORE_INGREDIENT_INPUTS;
        if (field == null) return null;
        try {
            Object inputs = field.get(ingredient);
            if (inputs instanceof ItemStack[]) return Arrays.asList((ItemStack[]) inputs);
            return inputs instanceof List ? (List<ItemStack>) inputs : null;
        } catch (IllegalAccessException | RuntimeException unavailable) {
            return null;
        }
    }

    @Override
    public Optional<RecipeMatch.Match> matches(NonNullList<ItemStack> stacks) {
        if (stacks.size() != 1) return super.matches(stacks);
        if (ignored == null) {
            ignored = new MatchIndex<RecipeMatch>();
            // PriorityQueue iteration order is Mantle's matching order, not sorted priority order.
            for (RecipeMatch match : items) ignored.add(match, match, true);
        }
        for (MatchEntry<RecipeMatch> entry : ignored.candidates(stacks.get(0))) {
            Optional<RecipeMatch.Match> result = entry.value.matches(stacks);
            if (result.isPresent()) return result;
        }
        return Optional.empty();
    }

    private void refreshMelting() {
        List<MeltingRecipe> current = TinkerRegistry.getAllMeltingRecipies();
        boolean rebuild = melting == null || meltingDirty || melting.entries.size() > current.size();
        if (!rebuild) {
            for (int i = 0; i < melting.entries.size(); i++) {
                MatchEntry<MeltingRecipe> entry = melting.entries.get(i);
                if (entry.value != current.get(i) || !entry.unchanged()) {
                    rebuild = true;
                    break;
                }
            }
        }
        if (rebuild) melting = new MatchIndex<MeltingRecipe>();
        for (int i = melting.entries.size(); i < current.size(); i++) {
            MeltingRecipe recipe = current.get(i);
            melting.add(recipe, recipe.input, recipe.getClass() == MeltingRecipe.class);
        }
        meltingDirty = false;
    }

    private static final class TrackedMeltingList extends AbstractList<MeltingRecipe> {
        final List<MeltingRecipe> delegate;
        final OredictMeltingIndex owner;

        TrackedMeltingList(List<MeltingRecipe> delegate, OredictMeltingIndex owner) {
            this.delegate = delegate;
            this.owner = owner;
        }

        @Override public int size() { return delegate.size(); }
        @Override public MeltingRecipe get(int index) { return delegate.get(index); }

        @Override public void add(int index, MeltingRecipe recipe) {
            boolean append = index == delegate.size();
            delegate.add(index, recipe);
            modCount++;
            if (append && owner.melting != null && !owner.meltingDirty) {
                owner.melting.add(recipe, recipe.input, recipe.getClass() == MeltingRecipe.class);
            } else {
                owner.meltingDirty = true;
            }
        }

        @Override public MeltingRecipe set(int index, MeltingRecipe recipe) {
            MeltingRecipe previous = delegate.set(index, recipe);
            owner.meltingDirty = true;
            return previous;
        }

        @Override public MeltingRecipe remove(int index) {
            MeltingRecipe previous = delegate.remove(index);
            modCount++;
            owner.meltingDirty = true;
            return previous;
        }

        @Override public void clear() {
            delegate.clear();
            modCount++;
            owner.meltingDirty = true;
        }
    }

    private static boolean known(RecipeMatch match) {
        if (match == null) return false;
        Class<?> type = match.getClass();
        return type == RecipeMatch.Item.class || type == RecipeMatch.Oredict.class
                || type == RecipeMatch.ItemCombination.class;
    }

    private static IdentityHashMap<Item, Boolean> inputItems(List<ItemStack> stacks) {
        if (stacks == null || stacks.isEmpty()) return null;
        IdentityHashMap<Item, Boolean> result = new IdentityHashMap<Item, Boolean>();
        for (ItemStack stack : stacks) {
            // All-empty ItemCombinations can match any item, including one absent from getInputs().
            if (stack == null || stack.func_190926_b()) return null;
            result.put(stack.func_77973_b(), Boolean.TRUE);
        }
        return result.isEmpty() ? null : result;
    }

    private static final class MatchEntry<T> {
        final T value;
        final RecipeMatch match;
        final int order;
        final List<ItemStack> inputs;
        final IdentityHashMap<Item, Boolean> members;
        final Item[] inputItems;
        final int[] metadata;

        MatchEntry(T value, RecipeMatch match, int order, boolean indexable) {
            this.value = value;
            this.match = match;
            this.order = order;
            List<ItemStack> stacks = null;
            if (indexable && known(match)) {
                try {
                    stacks = match.getInputs();
                } catch (RuntimeException ignored) {
                    // A missing display representation must never hide a functioning matcher.
                }
            }
            inputs = stacks;
            members = inputItems(stacks);
            inputItems = members == null ? null : new Item[stacks.size()];
            metadata = members == null ? null : new int[stacks.size()];
            if (members != null) for (int i = 0; i < stacks.size(); i++) {
                inputItems[i] = stacks.get(i).func_77973_b();
                metadata[i] = stacks.get(i).func_77960_j();
            }
        }

        boolean unchanged() {
            if (inputs == null) return true;
            List<ItemStack> current = match.getClass() == RecipeMatch.Oredict.class ? match.getInputs() : inputs;
            // Fallback entries cannot hide a match, even when their display membership changes.
            if (members == null) return true;
            if (current == null || current.size() != inputItems.length) return false;
            for (int i = 0; i < current.size(); i++) {
                ItemStack stack = current.get(i);
                if (stack == null || stack.func_190926_b() || stack.func_77973_b() != inputItems[i]
                        || stack.func_77960_j() != metadata[i]) return false;
            }
            return true;
        }
    }

    /** Exact metadata and target wildcards remain separate; query wildcards never relax Mantle matches. */
    private static final class MetadataBucket<T> {
        final List<T> all = new ArrayList<T>();
        final List<T> wildcard = new ArrayList<T>();
        final Map<Integer, List<T>> exact = new HashMap<Integer, List<T>>();

        void add(T value, int metadata, boolean acceptsAnyMetadata) {
            append(all, value);
            if (acceptsAnyMetadata) {
                append(wildcard, value);
            } else {
                List<T> bucket = exact.get(metadata);
                if (bucket == null) {
                    bucket = new ArrayList<T>();
                    exact.put(metadata, bucket);
                }
                append(bucket, value);
            }
        }

        private static <T> void append(List<T> bucket, T value) {
            // Entries are added in original order, including duplicate ore/ingredient inputs.
            if (bucket.isEmpty() || bucket.get(bucket.size() - 1) != value) bucket.add(value);
        }
    }

    private static final class MatchIndex<T> {
        final List<MatchEntry<T>> entries = new ArrayList<MatchEntry<T>>();
        final List<MatchEntry<T>> dynamic = new ArrayList<MatchEntry<T>>();
        final IdentityHashMap<Item, MetadataBucket<MatchEntry<T>>> byItem =
                new IdentityHashMap<Item, MetadataBucket<MatchEntry<T>>>();
        final List<MatchEntry<T>> fallback = new ArrayList<MatchEntry<T>>();

        void add(T value, RecipeMatch match, boolean indexable) {
            MatchEntry<T> entry = new MatchEntry<T>(value, match, entries.size(), indexable);
            entries.add(entry);
            if (entry.inputs != null && match.getClass() == RecipeMatch.Oredict.class) dynamic.add(entry);
            if (entry.members == null) {
                fallback.add(entry);
            } else {
                for (int i = 0; i < entry.inputItems.length; i++) {
                    Item item = entry.inputItems[i];
                    MetadataBucket<MatchEntry<T>> bucket = byItem.get(item);
                    if (bucket == null) {
                        bucket = new MetadataBucket<MatchEntry<T>>();
                        byItem.put(item, bucket);
                    }
                    // ItemCombination uses areItemsEqual, so its 32767 is a literal, not a wildcard.
                    boolean wildcard = match.getClass() != RecipeMatch.ItemCombination.class
                            && entry.metadata[i] == OreDictionary.WILDCARD_VALUE;
                    bucket.add(entry, entry.metadata[i], wildcard);
                }
            }
        }

        List<MatchEntry<T>> candidates(ItemStack stack) {
            MetadataBucket<MatchEntry<T>> bucket = byItem.get(stack.func_77973_b());
            if (bucket == null) return fallback;
            List<MatchEntry<T>> exact = bucket.exact.get(stack.func_77960_j());
            if ((exact == null || exact.isEmpty()) && bucket.wildcard.isEmpty()) return fallback;
            if (fallback.isEmpty() && bucket.wildcard.isEmpty()) return exact;
            if (fallback.isEmpty() && (exact == null || exact.isEmpty())) return bucket.wildcard;
            TreeMap<Integer, MatchEntry<T>> selected = new TreeMap<Integer, MatchEntry<T>>();
            for (MatchEntry<T> entry : fallback) selected.put(entry.order, entry);
            for (MatchEntry<T> entry : bucket.wildcard) selected.put(entry.order, entry);
            if (exact != null) for (MatchEntry<T> entry : exact) selected.put(entry.order, entry);
            return new ArrayList<MatchEntry<T>>(selected.values());
        }
    }

    private static final class OreGroup {
        final Fluid fluid;
        final Pair<String, Integer> pair;
        final int order;
        final List<ItemStack> stacks;
        final Item[] items;
        final int[] metadata;
        boolean fallback;

        OreGroup(Fluid fluid, Pair<String, Integer> pair, int order) {
            this.fluid = fluid;
            this.pair = pair;
            this.order = order;
            stacks = OreDictionary.getOres(pair.getLeft(), false);
            items = new Item[stacks.size()];
            metadata = new int[stacks.size()];
            for (int i = 0; i < stacks.size(); i++) {
                ItemStack stack = stacks.get(i);
                if (stack == null) {
                    fallback = true;
                } else {
                    items[i] = stack.func_77973_b();
                    metadata[i] = stack.func_77960_j();
                    // The original wildcard path calls Item.getSubItems, which can return another Item.
                    fallback |= metadata[i] == OreDictionary.WILDCARD_VALUE;
                }
            }
        }

        boolean unchanged() {
            if (stacks != OreDictionary.getOres(pair.getLeft(), false) || stacks.size() != items.length) return false;
            for (int i = 0; i < items.length; i++) {
                ItemStack stack = stacks.get(i);
                if (stack == null) {
                    if (items[i] != null) return false;
                } else if (stack.func_77973_b() != items[i]
                        || stack.func_77960_j() != metadata[i]) {
                    return false;
                }
            }
            return true;
        }
    }

    private static final class OreIndex {
        final List<OreGroup> groups = new ArrayList<OreGroup>();
        final List<OreGroup> fallback = new ArrayList<OreGroup>();
        final IdentityHashMap<Item, MetadataBucket<OreGroup>> byItem =
                new IdentityHashMap<Item, MetadataBucket<OreGroup>>();

        OreIndex(Map<Fluid, Set<Pair<String, Integer>>> fluids) {
            for (Map.Entry<Fluid, Set<Pair<String, Integer>>> fluid : fluids.entrySet()) {
                for (Pair<String, Integer> pair : fluid.getValue()) {
                    OreGroup group = new OreGroup(fluid.getKey(), pair, groups.size());
                    groups.add(group);
                    if (group.fallback) {
                        fallback.add(group);
                        continue;
                    }
                    for (int i = 0; i < group.items.length; i++) {
                        Item item = group.items[i];
                        MetadataBucket<OreGroup> bucket = byItem.get(item);
                        if (bucket == null) {
                            bucket = new MetadataBucket<OreGroup>();
                            byItem.put(item, bucket);
                        }
                        bucket.add(group, group.metadata[i], false);
                    }
                }
            }
        }

        boolean unchanged(Map<Fluid, Set<Pair<String, Integer>>> fluids) {
            int i = 0;
            for (Map.Entry<Fluid, Set<Pair<String, Integer>>> fluid : fluids.entrySet()) {
                for (Pair<String, Integer> pair : fluid.getValue()) {
                    if (i == groups.size()) return false;
                    OreGroup group = groups.get(i++);
                    if (group.fluid != fluid.getKey() || group.pair != pair || !group.unchanged()) return false;
                }
            }
            return i == groups.size();
        }

        Map<Fluid, Set<Pair<String, Integer>>> candidates(List<ItemStack> inputs) {
            TreeMap<Integer, OreGroup> selected = new TreeMap<Integer, OreGroup>();
            for (OreGroup group : fallback) selected.put(group.order, group);
            for (ItemStack stack : inputs) {
                // A malformed display input should retain the original exception/behavior.
                if (stack == null) {
                    for (OreGroup group : groups) selected.put(group.order, group);
                    break;
                }
                MetadataBucket<OreGroup> bucket = byItem.get(stack.func_77973_b());
                if (bucket != null) {
                    int metadata = stack.func_77960_j();
                    List<OreGroup> candidates = metadata == OreDictionary.WILDCARD_VALUE
                            ? bucket.all : bucket.exact.get(metadata);
                    if (candidates != null) for (OreGroup group : candidates) selected.put(group.order, group);
                }
            }
            Map<Fluid, Set<Pair<String, Integer>>> result = new LinkedHashMap<Fluid, Set<Pair<String, Integer>>>();
            for (OreGroup group : selected.values()) {
                Set<Pair<String, Integer>> pairs = result.get(group.fluid);
                if (pairs == null) {
                    pairs = new LinkedHashSet<Pair<String, Integer>>();
                    result.put(group.fluid, pairs);
                }
                pairs.add(group.pair);
            }
            return result;
        }
    }
}
