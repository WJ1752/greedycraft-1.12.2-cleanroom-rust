package greedycraft.resourcefastpath;

import java.util.HashSet;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;
import java.io.File;
import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.reflect.Method;
import java.lang.reflect.Field;
import java.lang.ref.WeakReference;
import java.util.*;
import java.util.zip.ZipFile;
import java.util.zip.ZipEntry;

/** Optional startup shortcuts with conservative fallbacks. */
public final class StartupFastHelper {
    private static final ClassValue<Field[]> MODIFIER_CACHE_FIELDS = new ClassValue<Field[]>() {
        @Override protected Field[] computeValue(Class<?> type) {
            List<Field> fields = new ArrayList<Field>();
            for (Class<?> current = type; current != null; current = current.getSuperclass())
                for (Field field : current.getDeclaredFields()) {
                    if (java.lang.reflect.Modifier.isStatic(field.getModifiers())) continue;
                    if (field.getName().equals("cache") && Map.class.isAssignableFrom(field.getType())
                            || field.getType() == boolean.class && (field.getName().equals("stellar_core$cacheLoaded")
                            || field.getName().endsWith("$stellar_core$cacheLoaded"))) try {
                        field.setAccessible(true); fields.add(field);
                    } catch (RuntimeException unavailable) { }
                }
            return fields.toArray(new Field[fields.size()]);
        }
    };

    /** Resolve optional Mixin fields only after the target class has finished transformation. */
    public static void resetModifierCacheLoaded(Object loader) {
        if (loader == null) return;
        synchronized (loader) {
            try {
                for (Field field : MODIFIER_CACHE_FIELDS.get(loader.getClass()))
                    if (field.getType() == boolean.class) field.setBoolean(loader, false);
            } catch (ReflectiveOperationException unavailable) { }
        }
    }

    /** Keep StellarCore's lazy initializer authoritative when its backing cache was invalidated. */
    public static void repairModifierCacheState(Object loader) {
        if (loader == null) return;
        synchronized (loader) {
            try {
                for (Field field : MODIFIER_CACHE_FIELDS.get(loader.getClass()))
                    if (field.getType() != boolean.class && field.get(loader) == null) {
                        resetModifierCacheLoaded(loader); return;
                    }
            } catch (ReflectiveOperationException unavailable) { }
        }
    }

    private static final Object DIM_CLEAN_LOCK = new Object();
    private static WeakReference<Object> lastCleanedClientWorld;
    private static long lastDimCleanMillis;

    /** Handle each client world once; leave unexpected optional APIs to the original listener. */
    public static boolean handleMemoryCleanerJoinWorld(Object event) {
        try {
            if (Boolean.getBoolean("gc112.disableDimMemoryClean")) return false;
            Object world = event.getClass().getMethod("getWorld").invoke(event);
            Object entity = event.getClass().getMethod("getEntity").invoke(event);
            if (world == null || entity == null) return false;
            if (!joinField(world.getClass(), "field_72995_K", "isRemote").getBoolean(world)) return true;
            Class<?> minecraft = Class.forName("net.minecraft.client.Minecraft");
            Object client = joinMethod(minecraft, "func_71410_x", "getMinecraft").invoke(null);
            Object player = joinField(minecraft, "field_71439_g", "player").get(client);
            if (player == null) return true;
            if (entity != player) {
                Object uuid = joinMethod(entity.getClass(), "func_110124_au", "getUniqueID").invoke(entity);
                if (uuid == null || !uuid.equals(joinMethod(player.getClass(), "func_110124_au", "getUniqueID").invoke(player))) return true;
            }
            if (!Class.forName("xyz.tcreopargh.memorycleaner.Configuration").getField("cleanOnJoin").getBoolean(null)) return false;
            synchronized (DIM_CLEAN_LOCK) {
                if (lastCleanedClientWorld != null && lastCleanedClientWorld.get() == world) return true;
                lastCleanedClientWorld = new WeakReference<Object>(world);
                long now = System.currentTimeMillis();
                if (lastDimCleanMillis == 0L || now - lastDimCleanMillis >= 15_000L) {
                    lastDimCleanMillis = now;
                    try {
                        Class<?> events = Class.forName("xyz.tcreopargh.memorycleaner.Events");
                        events.getField("lastCleanTime").setLong(null, now);
                        events.getField("idleTime").setInt(null, 0);
                    } catch (Throwable ignored) { }
                    Class.forName("xyz.tcreopargh.memorycleaner.MemoryManager").getMethod("cleanMemory").invoke(null);
                }
                return true;
            }
        } catch (Throwable t) { return false; }
    }
    private static Field joinField(Class<?> type, String... names) throws NoSuchFieldException {
        for (Class<?> current = type; current != null; current = current.getSuperclass())
            for (String name : names) try {
                Field field = current.getDeclaredField(name); field.setAccessible(true); return field;
            } catch (NoSuchFieldException missing) { }
        throw new NoSuchFieldException(type.getName());
    }
    private static Method joinMethod(Class<?> type, String... names) throws NoSuchMethodException {
        for (String name : names) try { return type.getMethod(name); } catch (NoSuchMethodException missing) { }
        throw new NoSuchMethodException(type.getName());
    }
    private static volatile Snapshot snapshot;
    private static volatile DomainPackSnapshot domainSnapshot;
    private static volatile long reloadEpoch;
    private static final ConcurrentHashMap<String, Set<String>> ZIP_DOMAIN_CACHE = new ConcurrentHashMap<String, Set<String>>();
    private static final ClassValue<PackMethods> PACK_METHODS = new ClassValue<PackMethods>() {
        @Override protected PackMethods computeValue(Class<?> type) { return new PackMethods(type); }
    };
    private static final ClassValue<MethodHandle> NAMESPACE = new ClassValue<MethodHandle>() {
        @Override protected MethodHandle computeValue(Class<?> type) {
            return method(type, new String[] {"func_110624_b", "getNamespace", "b"}, 0);
        }
    };
    private static final ClassValue<ModMethods> MOD_METHODS = new ClassValue<ModMethods>() {
        @Override protected ModMethods computeValue(Class<?> type) { return new ModMethods(type); }
    };

    private static MethodHandle method(Class<?> type, String[] names, int arguments) {
        for (String name : names) for (Method candidate : type.getMethods()) {
            if (candidate.getName().equals(name) && candidate.getParameterTypes().length == arguments
                    && (arguments != 1 || candidate.getReturnType() == boolean.class
                    && candidate.getParameterTypes()[0] != String.class)) try {
                candidate.setAccessible(true);
                return MethodHandles.lookup().unreflect(candidate);
            } catch (IllegalAccessException unavailable) { throw new IllegalStateException(unavailable); }
        }
        throw new IllegalStateException("Missing resource method on " + type);
    }

    public static synchronized void clearDomainIndex() { reloadEpoch++; domainSnapshot = null; }

    public static Object findDefiningPack(Object loc, List<?> packs) {
        try {
            String domain = (String) NAMESPACE.get(loc.getClass()).invoke(loc);
            DomainPackSnapshot current = domainSnapshot;
            if (current == null || !current.matches(packs, reloadEpoch)) {
                synchronized (StartupFastHelper.class) {
                    current = domainSnapshot;
                    if (current == null || !current.matches(packs, reloadEpoch)) {
                        current = new DomainPackSnapshot(packs, reloadEpoch);
                        domainSnapshot = current;
                    }
                }
            }
            PackEntry[] candidates = current.byDomain.get(domain);
            if (candidates == null) candidates = current.fallbackOnly;
            for (PackEntry entry : candidates) {
                if ((boolean) entry.methods.exists.invoke(entry.pack, loc)
                        && (entry.forge || (entry.fallback ? (Set<?>) entry.methods.domains.invoke(entry.pack) : entry.domains).contains(domain))) return entry.pack;
            }
            return null;
        } catch (Throwable failure) {
            // Preserve the original scanner (including exception behavior) on uncertain metadata.
            return originalFind(loc, packs);
        }
    }

    private static Object originalFind(Object loc, List<?> packs) {
        try {
            String domain = (String) NAMESPACE.get(loc.getClass()).invoke(loc);
            for (int i = packs.size() - 1; i >= 0; i--) {
                Object pack = packs.get(i);
                if (pack == null || named(pack.getClass(), "net.minecraft.client.resources.DefaultResourcePack", "ceg")) continue;
                PackMethods methods = PACK_METHODS.get(pack.getClass());
                if ((boolean) methods.exists.invoke(pack, loc) && (forgeSource(pack) != null
                        || ((Set<?>) methods.domains.invoke(pack)).contains(domain))) return pack;
            }
            return null;
        } catch (Throwable failure) { return StartupFastHelper.<RuntimeException, Object>raise(failure); }
    }
    @SuppressWarnings("unchecked") private static <E extends Throwable, T> T raise(Throwable failure) throws E { throw (E) failure; }

    private static boolean named(Class<?> type, String... names) {
        for (Class<?> current = type; current != null; current = current.getSuperclass())
            for (String name : names) if (current.getName().equals(name)) return true;
        return false;
    }

    private static final class ForgeSource {
        static final MethodHandle GET = resolve();
        private static MethodHandle resolve() {
            try {
                Class<?> type = Class.forName("mods.Hileb.optirefine.optifine.resources.ForgeResourcePacks");
                for (Method candidate : type.getDeclaredMethods()) if (candidate.getName().equals("forgePackSource")) {
                    candidate.setAccessible(true); return MethodHandles.lookup().unreflect(candidate);
                }
                throw new NoSuchMethodException("forgePackSource");
            } catch (ReflectiveOperationException failure) { throw new IllegalStateException(failure); }
        }
    }
    private static File forgeSource(Object pack) throws Throwable { return (File) ForgeSource.GET.invoke(pack); }

    private static Object unwrap(Object pack) throws IllegalAccessException {
        if (!pack.getClass().getSimpleName().equals("LegacyV2Adapter")) return pack;
        for (Class<?> type = pack.getClass(); type != null; type = type.getSuperclass())
            for (Field field : type.getDeclaredFields()) {
                if (java.lang.reflect.Modifier.isStatic(field.getModifiers()) || field.getType().isPrimitive()) continue;
                field.setAccessible(true); Object value = field.get(pack);
                if (value != null && named(value.getClass(), "net.minecraft.client.resources.FileResourcePack", "ceh",
                        "net.minecraft.client.resources.FolderResourcePack", "cek",
                        "net.minecraftforge.fml.client.FMLFileResourcePack", "net.minecraftforge.fml.client.FMLFolderResourcePack")) return value;
            }
        return pack;
    }

    private static final class PackMethods {
        final MethodHandle exists, domains;
        PackMethods(Class<?> type) {
            exists = method(type, new String[] {"func_110589_b", "resourceExists", "b"}, 1);
            domains = method(type, new String[] {"func_110587_b", "getResourceDomains", "c"}, 0);
        }
    }
    private static final class PackEntry {
        final Object pack; final PackMethods methods; final Set<?> domains; final boolean forge;
        final Set<String> indexed = new HashSet<String>();
        boolean fallback;
        PackEntry(Object pack) throws Throwable {
            this.pack = pack; methods = PACK_METHODS.get(pack.getClass());
            domains = new HashSet<Object>((Set<?>) methods.domains.invoke(pack));
            File source = forgeSource(pack); forge = source != null;
            for (Object domain : domains) if (domain instanceof String) indexed.add((String) domain);
            Object underlying = unwrap(pack);
            boolean known = named(underlying.getClass(), "net.minecraft.client.resources.FileResourcePack", "ceh",
                    "net.minecraft.client.resources.FolderResourcePack", "cek",
                    "net.minecraftforge.fml.client.FMLFileResourcePack", "net.minecraftforge.fml.client.FMLFolderResourcePack");
            fallback = forge && !known;
            if (!known || !forge) return;
            if (source.isFile()) {
                try { indexed.addAll(zipDomains(source)); }
                catch (Exception unavailable) { fallback = true; }
            } else if (source.isDirectory()) {
                File[] children = new File(source, "assets").listFiles();
                if (children == null) { fallback = true; return; }
                for (File child : children) if (child.isDirectory()) indexed.add(child.getName());
            } else fallback = true;
        }
    }
    private static Set<String> zipDomains(File source) throws Exception {
        String key = source.getAbsolutePath() + "|" + source.length() + "|" + source.lastModified();
        Set<String> cached = ZIP_DOMAIN_CACHE.get(key);
        if (cached != null) return cached;
        // Serialize misses so packs sharing a source never open the same ZIP twice.
        synchronized (ZIP_DOMAIN_CACHE) {
            cached = ZIP_DOMAIN_CACHE.get(key);
            if (cached != null) return cached;
            Set<String> domains = new HashSet<String>();
            try (ZipFile zip = new ZipFile(source)) {
                Enumeration<? extends ZipEntry> entries = zip.entries();
                while (entries.hasMoreElements()) {
                    String name = entries.nextElement().getName();
                    int slash = name.indexOf('/', 7);
                    if (name.startsWith("assets/") && slash > 7) domains.add(name.substring(7, slash));
                }
            }
            cached = Collections.unmodifiableSet(domains);
            ZIP_DOMAIN_CACHE.put(key, cached);
            return cached;
        }
    }
    private static final class DomainPackSnapshot {
        final Object[] packRefs; final long epoch;
        final Map<String, PackEntry[]> byDomain = new HashMap<String, PackEntry[]>();
        final PackEntry[] fallbackOnly;
        DomainPackSnapshot(List<?> packs, long epoch) throws Throwable {
            packRefs = packs.toArray(); this.epoch = epoch;
            List<PackEntry> ordered = new ArrayList<PackEntry>(), fallback = new ArrayList<PackEntry>();
            Set<String> domains = new HashSet<String>();
            for (int i = packRefs.length - 1; i >= 0; i--) {
                Object pack = packRefs[i];
                if (pack == null || named(pack.getClass(), "net.minecraft.client.resources.DefaultResourcePack", "ceg")) continue;
                PackEntry entry = new PackEntry(pack); ordered.add(entry); domains.addAll(entry.indexed);
                if (entry.fallback) fallback.add(entry);
            }
            fallbackOnly = fallback.toArray(new PackEntry[0]);
            for (String domain : domains) {
                List<PackEntry> candidates = new ArrayList<PackEntry>();
                for (PackEntry entry : ordered) if (entry.fallback || entry.indexed.contains(domain)) candidates.add(entry);
                byDomain.put(domain, candidates.toArray(new PackEntry[0]));
            }
        }
        boolean matches(List<?> packs, long epoch) {
            if (this.epoch != epoch || packs.size() != packRefs.length) return false;
            for (int i = 0; i < packRefs.length; i++) if (packRefs[i] != packs.get(i)) return false;
            return true;
        }
    }

    private static final class ModMethods {
        final MethodHandle source, id;
        ModMethods(Class<?> type) {
            source = method(type, new String[] {"getSource"}, 0);
            id = method(type, new String[] {"getModId"}, 0);
        }
    }
    private static final class CraftingIndex {
        static final MethodHandle QUERY = resolve();
        private static MethodHandle resolve() {
            try { return MethodHandles.lookup().unreflect(Class.forName("net.minecraftforge.common.crafting.CraftingJarIndex")
                    .getMethod("mayContain", File.class, String.class));
            } catch (ReflectiveOperationException failure) { throw new IllegalStateException(failure); }
        }
    }
    public static boolean skipFactoryScan(Object modContainer, String subPath) {
        try {
            ModMethods methods = MOD_METHODS.get(modContainer.getClass());
            File source = (File) methods.source.invoke(modContainer);
            String id = (String) methods.id.invoke(modContainer);
            if (source == null || !source.isFile() || id == null) return false;
            return !(boolean) CraftingIndex.QUERY.invoke(source, "assets/" + id + "/" + subPath);
        } catch (Throwable unavailable) { return false; }
    }

    private StartupFastHelper() {}

    private static final Map<Object, SearchState> SEARCH_STATES = new WeakHashMap<Object, SearchState>();
    private static final class SearchState { boolean dirty = true, building, built; }
    private static SearchState searchState(Object tree) {
        SearchState state = SEARCH_STATES.get(tree);
        if (state == null) { state = new SearchState(); SEARCH_STATES.put(tree, state); }
        return state;
    }
    public static boolean deferSearchTreeIndex(Object tree) {
        synchronized (SEARCH_STATES) { SearchState state = searchState(tree); state.dirty = true; return !state.building; }
    }
    public static boolean deferSearchTreeRecalculate(Object tree) {
        synchronized (SEARCH_STATES) {
            SearchState state = searchState(tree);
            if (state.building) return false;
            state.dirty = true; state.built = false; return true;
        }
    }
    public static boolean beginSearchTreeBuild(Object tree) {
        synchronized (SEARCH_STATES) {
            SearchState state = searchState(tree);
            if (state.building || !state.dirty && state.built) return false;
            state.building = true; return true;
        }
    }
    public static void finishSearchTreeBuild(Object tree) {
        synchronized (SEARCH_STATES) {
            SearchState state = searchState(tree); state.building = false; state.dirty = false; state.built = true;
        }
    }
    public static void abortSearchTreeBuild(Object tree) {
        finishSearchTreeBuild(tree);
        synchronized (SEARCH_STATES) { SearchState state = searchState(tree); state.dirty = true; state.built = false; }
    }

    public static String stripFormattingCodes(String text) {
        if (text == null) return null;
        int first = text.indexOf('§');
        if (first < 0) return text;
        char[] chars = null; int written = first;
        for (int i = first; i < text.length();) {
            char c = text.charAt(i);
            if (c == '§' && i + 1 < text.length() && isFormatChar(text.charAt(i + 1))) {
                if (chars == null) { chars = new char[text.length()]; text.getChars(0, i, chars, 0); }
                i += 2;
            } else { if (chars != null) chars[written] = c; written++; i++; }
        }
        return chars == null ? text : new String(chars, 0, written);
    }
    private static boolean isFormatChar(char c) {
        return c >= '0' && c <= '9' || c >= 'a' && c <= 'f' || c >= 'A' && c <= 'F'
                || c >= 'k' && c <= 'o' || c >= 'K' && c <= 'O' || c == 'r' || c == 'R';
    }

    private static final ClassValue<MethodHandle> STACK_TAG = new ClassValue<MethodHandle>() {
        @Override protected MethodHandle computeValue(Class<?> type) {
            try { return method(type, new String[] {"func_77942_o", "hasTagCompound", "p"}, 0); }
            catch (RuntimeException missing) {
                for (String name : new String[] {"field_77990_d", "stackTagCompound"}) try {
                    Field field = type.getDeclaredField(name); field.setAccessible(true);
                    return MethodHandles.lookup().unreflectGetter(field);
                } catch (ReflectiveOperationException ignored) { }
                throw missing;
            }
        }
    };
    private static final ClassValue<MethodHandle> STACK_EMPTY = new ClassValue<MethodHandle>() {
        @Override protected MethodHandle computeValue(Class<?> type) {
            return method(type, new String[] {"func_190926_b", "isEmpty", "b"}, 0);
        }
    };
    public static boolean hasItemStackTag(Object stack) {
        if (stack == null) return false;
        try {
            MethodHandle tag = STACK_TAG.get(stack.getClass());
            return tag.type().returnType() == boolean.class ? (boolean) tag.invoke(stack) : tag.invoke(stack) != null;
        } catch (Throwable unavailable) { return true; }
    }

    private static final class CrtFields {
        static final Field CLEARED, ENTRIES;
        static final Field[] MAPS = new Field[5];
        static {
            Field cleared = null, entries = null;
            try {
                Class<?> type = Class.forName("crafttweaker.api.tooltip.IngredientTooltips");
                cleared = type.getDeclaredField("CLEARED_TOOLTIPS"); cleared.setAccessible(true);
                String[] names = {"TOOLTIPS", "SHIFT_TOOLTIPS", "TOOLTIP_FUNCTIONS", "SHIFT_TOOLTIP_FUNCTIONS", "REMOVED_TOOLTIPS"};
                for (int i = 0; i < names.length; i++) { MAPS[i] = type.getDeclaredField(names[i]); MAPS[i].setAccessible(true); }
                entries = Class.forName("crafttweaker.api.util.IngredientMap").getDeclaredField("entries"); entries.setAccessible(true);
            } catch (Throwable unavailable) { cleared = null; }
            CLEARED = cleared; ENTRIES = entries;
        }
    }
    private static final ClassValue<MethodHandle> DEFINITION_INTERNAL = new ClassValue<MethodHandle>() {
        @Override protected MethodHandle computeValue(Class<?> type) { return method(type, new String[] {"getInternal"}, 0); }
    };
    private static IdentityHashMap<Object, Boolean> crtTooltipItems;
    private static boolean crtFallbackAll;
    private static long crtSignature;
    private static final Object[] CRT_MAP_REFS = new Object[5];
    public static synchronized void invalidateCraftTweakerTooltips() { crtTooltipItems = null; }
    public static synchronized boolean mayHaveCraftTweakerTooltip(Object stack) {
        if (stack == null) return false;
        try {
            if ((boolean) STACK_EMPTY.get(stack.getClass()).invoke(stack)) return false;
            Object item = getItem(stack);
            if (item == null || CrtFields.CLEARED == null) return true;
            if (!((List<?>) CrtFields.CLEARED.get(null)).isEmpty()) return true;
            long hash = 1, sum = 0; boolean changed = crtTooltipItems == null;
            for (int i = 0; i < 5; i++) {
                Object map = CrtFields.ENTRIES.get(CrtFields.MAPS[i].get(null));
                changed |= CRT_MAP_REFS[i] != map;
                CRT_MAP_REFS[i] = map;
                int size = ((Map<?, ?>) map).size(); sum += size; hash = 31 * hash + size;
            }
            long signature = (sum << 32) ^ hash;
            if (changed || signature != crtSignature) {
                IdentityHashMap<Object, Boolean> items = new IdentityHashMap<Object, Boolean>();
                boolean fallback = false;
                for (int i = 0; i < 5; i++) for (Object key : ((Map<?, ?>) CRT_MAP_REFS[i]).keySet()) {
                    Object internal = key == null ? null : DEFINITION_INTERNAL.get(key.getClass()).invoke(key);
                    if (internal == null || !named(internal.getClass(), "net.minecraft.item.Item", "ain")) fallback = true;
                    else items.put(internal, Boolean.TRUE);
                }
                crtTooltipItems = items; crtFallbackAll = fallback; crtSignature = signature;
            }
            return crtFallbackAll || crtTooltipItems.containsKey(item);
        } catch (Throwable unavailable) { return true; }
    }

    private static final String[] EMPTY_STRINGS = new String[0];
    private static final ConcurrentHashMap<String, ZipNames> RESUTILS_ZIP_CACHE = new ConcurrentHashMap<String, ZipNames>();
    // Kept as an alias for the existing W7-W14 verifier and binary compatibility.
    private static final ConcurrentHashMap<String, ZipNames> ZIP_FILES = RESUTILS_ZIP_CACHE;
    private static final class ZipNames {
        final long modified, length; final String[] names;
        ZipNames(File file, boolean compact) throws java.io.IOException {
            modified = file.lastModified(); length = file.length();
            List<String> found = new ArrayList<String>();
            try (ZipFile zip = new ZipFile(file)) {
                Enumeration<? extends ZipEntry> entries = zip.entries();
                while (entries.hasMoreElements()) {
                    String name = entries.nextElement().getName();
                    if (name.startsWith("assets/minecraft/") && (!compact || name.startsWith("assets/minecraft/mcpatcher/")
                            || name.startsWith("assets/minecraft/optifine/"))) found.add(name.substring(17));
                }
            }
            names = found.isEmpty() ? EMPTY_STRINGS : found.toArray(EMPTY_STRINGS);
        }
    }
    public static String[] collectFilesZip(File file, String[] prefixes, String[] suffixes) {
        try {
            // Cache only CTM paths; general ResUtils queries retain their complete scan.
            boolean compact = prefixes != null && prefixes.length > 0;
            if (prefixes != null) for (String prefix : prefixes)
                compact &= prefix != null && (prefix.startsWith("mcpatcher/") || prefix.startsWith("optifine/"));
            ZipNames cached = RESUTILS_ZIP_CACHE.get(file.getPath());
            if (cached == null || cached.modified != file.lastModified() || cached.length != file.length()) {
                synchronized (RESUTILS_ZIP_CACHE) {
                    cached = RESUTILS_ZIP_CACHE.get(file.getPath());
                    if (cached == null || cached.modified != file.lastModified() || cached.length != file.length()) {
                        cached = new ZipNames(file, true); RESUTILS_ZIP_CACHE.put(file.getPath(), cached);
                    }
                }
            }
            return filterZipNames(compact ? cached.names : new ZipNames(file, false).names, prefixes, suffixes);
        } catch (java.io.IOException unavailable) { return EMPTY_STRINGS; }
    }
    private static String[] filterZipNames(String[] names, String[] prefixes, String[] suffixes) {
        if (names.length == 0) return EMPTY_STRINGS;
        List<String> found = new ArrayList<String>();
        for (String name : names) if (matchesZipName(name, prefixes, true) && matchesZipName(name, suffixes, false)
                && name.equals(name.toLowerCase(Locale.ROOT))) found.add(name);
        return found.isEmpty() ? EMPTY_STRINGS : found.toArray(EMPTY_STRINGS);
    }
    private static boolean matchesZipName(String name, String[] filters, boolean prefix) {
        // StrUtils returns false for both null and empty arrays.
        if (filters == null) return false;
        for (String filter : filters) if (prefix ? name.startsWith(filter) : name.endsWith(filter)) return true;
        return false;
    }

    private static final Map<Object, List<?>> TINKER_SUBITEMS = new IdentityHashMap<Object, List<?>>();
    private static final ClassValue<MethodHandle> STACK_METADATA = new ClassValue<MethodHandle>() {
        @Override protected MethodHandle computeValue(Class<?> type) {
            return method(type, new String[] {"func_77960_j", "getMetadata", "j"}, 0);
        }
    };
    private static final ClassValue<MethodHandle> INGREDIENT_APPLY = new ClassValue<MethodHandle>() {
        @Override protected MethodHandle computeValue(Class<?> type) { return method(type, new String[] {"apply", "a"}, 1); }
    };
    private static final ClassValue<MethodHandle> ITEM_SUBITEMS = new ClassValue<MethodHandle>() {
        @Override protected MethodHandle computeValue(Class<?> type) {
            return method(type, new String[] {"func_150895_a", "getSubItems", "a"}, 2);
        }
    };
    private static final class TinkerTypes {
        static final MethodHandle CREATE; static final Object SEARCH;
        static {
            try {
                Class<?> list = Class.forName("net.minecraft.util.NonNullList");
                CREATE = method(list, new String[] {"func_191196_a", "create", "a"}, 0);
                Class<?> tabs = Class.forName("net.minecraft.creativetab.CreativeTabs");
                Object search;
                try { search = tabs.getField("field_78027_g").get(null); }
                catch (NoSuchFieldException missing) { search = tabs.getField("SEARCH").get(null); }
                SEARCH = search;
            } catch (Throwable unavailable) { throw new ExceptionInInitializerError(unavailable); }
        }
    }
    public static boolean tinkerIngredientMatches(Object ingredient, Object stack) {
        MethodHandle apply; List<?> subs = null; int metadata;
        try {
            apply = INGREDIENT_APPLY.get(ingredient.getClass());
            metadata = (int) STACK_METADATA.get(stack.getClass()).invoke(stack);
            if (metadata == 32767) {
                Object item = getItem(stack);
                synchronized (TINKER_SUBITEMS) {
                    subs = TINKER_SUBITEMS.get(item);
                    if (subs == null) {
                        Object list = TinkerTypes.CREATE.invoke();
                        ITEM_SUBITEMS.get(item.getClass()).invoke(item, TinkerTypes.SEARCH, list);
                        subs = Collections.unmodifiableList(new ArrayList<Object>((List<?>) list));
                        TINKER_SUBITEMS.put(item, subs);
                    }
                }
            }
        } catch (Throwable unavailable) { return originalTinkerMatches(ingredient, stack); }
        try {
            if (metadata != 32767) return (boolean) apply.invoke(ingredient, stack);
            for (int i = 0, n = subs.size(); i < n; i++) if ((boolean) apply.invoke(ingredient, subs.get(i))) return true;
            return false;
        } catch (Throwable failure) { return StartupFastHelper.<RuntimeException, Boolean>raise(failure); }
    }
    private static boolean originalTinkerMatches(Object ingredient, Object stack) {
        try {
            return (boolean) TinkerOriginal.MATCH.invoke(ingredient, stack);
        } catch (Throwable failure) { return StartupFastHelper.<RuntimeException, Boolean>raise(failure); }
    }
    private static final class TinkerOriginal {
        static final MethodHandle MATCH = resolve();
        private static MethodHandle resolve() {
            try {
            Class<?> type = Class.forName("slimeknights.tconstruct.smeltery.TinkerSmeltery");
            for (Method candidate : type.getDeclaredMethods()) if (candidate.getName().equals("gc112$ingredientMatchesOriginal")) {
                candidate.setAccessible(true); return MethodHandles.lookup().unreflect(candidate);
            }
            throw new NoSuchMethodException("ingredientMatches original");
            } catch (ReflectiveOperationException unavailable) { throw new IllegalStateException(unavailable); }
        }
    }
    public static void clearStartupCaches() {
        clearDomainIndex();
        synchronized (ZIP_DOMAIN_CACHE) { ZIP_DOMAIN_CACHE.clear(); }
        // Compact CTM names survive reloads; file stamps invalidate changed archives.
        synchronized (TINKER_SUBITEMS) { TINKER_SUBITEMS.clear(); }
        invalidateCraftTweakerTooltips();
    }

    /** Drop startup references only; every index remains available for lazy rebuilding. */
    public static void onStartupComplete() {
        try { StbPngDecoder.clearScratch(); } catch (Throwable ignored) { }
        try { ResourcePathIndex.clear(); } catch (Throwable ignored) { }
        try { clearStartupCaches(); } catch (Throwable ignored) { }
        try { invokeStartupCleanup("net.minecraftforge.common.crafting.CraftingJarIndex", "clear"); }
        catch (Throwable ignored) { }
        try { invokeStartupCleanup("top.outlands.foundation.boot.TransformedClassCache", "releaseIdleResources"); }
        catch (Throwable ignored) {
            try { invokeStartupCleanup("top.outlands.foundation.boot.DirectZipClassReader", "releaseIdleNow"); }
            catch (Throwable unavailable) { }
        }
        // These are the public singleton pools in StellarCore 1.6.11; clear() is inherited.
        for (String pool : new String[] {"BakedQuadPool", "BlockFaceUVsPool"}) try {
            Class<?> type = Class.forName("github.kasuminova.stellarcore.client.pool." + pool);
            Field instance = type.getField("INSTANCE");
            if (!java.lang.reflect.Modifier.isStatic(instance.getModifiers())) continue;
            Method clear = type.getMethod("clear");
            if (!java.lang.reflect.Modifier.isStatic(clear.getModifiers())) clear.invoke(instance.get(null));
        } catch (Throwable ignored) { }
    }

    /** Fail open unless Forge explicitly requests shaders without languages or sounds. */
    @SuppressWarnings("unchecked")
    public static boolean shouldRunReloadListener(Object listener) {
        if (listener == null) return true;
        try {
            if (Boolean.getBoolean("gc112.disableShaderSelectiveSkip")) return true;
            Class<?> handler = Class.forName("net.minecraftforge.client.resource.SelectiveReloadStateHandler");
            java.util.function.Predicate<Object> pred = (java.util.function.Predicate<Object>) handler.getMethod("get")
                    .invoke(handler.getField("INSTANCE").get(null));
            Class<?> vanilla = Class.forName("net.minecraftforge.client.resource.VanillaResourceType");
            if (!pred.test(vanilla.getField("SHADERS").get(null)) || pred.test(vanilla.getField("LANGUAGES").get(null))
                    || pred.test(vanilla.getField("SOUNDS").get(null))) return true;
            if (Class.forName("net.minecraftforge.client.resource.ISelectiveResourceReloadListener").isInstance(listener)) return true;
            String name = listener.getClass().getName();
            if (name.equals("net.minecraft.client.audio.SoundHandler") || name.equals("chm")
                    || name.equals("net.minecraft.client.resources.LanguageManager") || name.equals("cez")
                    || name.equals("net.minecraft.client.gui.FontRenderer") || name.equals("bip")) return false;
            for (String prefix : new String[] {"vazkii.patchouli.", "alexiy.customloadingscreen.", "lumien.custommainmenu.",
                    "net.darkhax.tips.", "amerifrance.guideapi.", "crafttweaker.", "thaumcraft.client.lib.research.",
                    "hellfirepvp.astralsorcery.client.gui.journal."}) if (name.startsWith(prefix)) return false;
            return true;
        } catch (Throwable unavailable) { return true; }
    }

    public static void onShaderPackSwitch() {
        try {
            Class<?> handler = Class.forName("net.minecraftforge.fml.client.FMLClientHandler");
            handler.getMethod("processWindowMessages").invoke(handler.getMethod("instance").invoke(null));
        } catch (Throwable unavailable) { }
    }

    private static void invokeStartupCleanup(String owner, String name) throws ReflectiveOperationException {
        Method cleanup = Class.forName(owner).getMethod(name);
        if (java.lang.reflect.Modifier.isStatic(cleanup.getModifiers())) cleanup.invoke(null);
        else throw new NoSuchMethodException(owner + "." + name);
    }

    private static final ClassValue<Boolean> STELLAR_QUADS = new ClassValue<Boolean>() {
        @Override protected Boolean computeValue(Class<?> type) {
            return named(type, "net.minecraft.client.renderer.block.model.BakedQuad", "bvp",
                    "net.minecraft.client.renderer.block.model.BlockFaceUV", "bvx");
        }
    };

    public static boolean skipFoamFixDeduplicate(Object object) {
        return object != null && !Boolean.getBoolean("gc112.disableFoamFixQuadSkip")
                && STELLAR_QUADS.get(object.getClass());
    }

    private static final ClassValue<MethodHandle> STACK_ITEM = new ClassValue<MethodHandle>() {
        @Override protected MethodHandle computeValue(Class<?> type) {
            return method(type, new String[] {"func_77973_b", "getItem", "c"}, 0);
        }
    };
    private static Object getItem(Object stack) throws Throwable {
        return stack == null ? null : STACK_ITEM.get(stack.getClass()).invoke(stack);
    }
    private static final class VanillaBottles {
        static final Object GLASS_BOTTLE, POTIONITEM;
        static {
            Object glass = null, potion = null;
            try {
                Class<?> items = Class.forName("net.minecraft.init.Items");
                glass = staticItem(items, "field_151069_bo", "GLASS_BOTTLE");
                potion = staticItem(items, "field_151068_bn", "POTIONITEM");
            } catch (Throwable unavailable) { /* Keep EnderCore's original checks. */ }
            GLASS_BOTTLE = glass; POTIONITEM = potion;
        }
        private static Object staticItem(Class<?> type, String... names) throws Exception {
            for (String name : names) try { return type.getField(name).get(null); }
            catch (NoSuchFieldException unavailable) { /* Try the next mapping. */ }
            throw new NoSuchFieldException(type.getName());
        }
    }
    public static boolean isVanillaBottleOrPotionStack(Object stack) {
        if (stack == null) return false;
        try {
            if (VanillaBottles.GLASS_BOTTLE == null || VanillaBottles.POTIONITEM == null) return true;
            Object item = getItem(stack);
            return item == VanillaBottles.GLASS_BOTTLE || item == VanillaBottles.POTIONITEM;
        } catch (Throwable unavailable) { return true; }
    }

    private static final ClassValue<OvenMethods> OVEN_METHODS = new ClassValue<OvenMethods>() {
        @Override protected OvenMethods computeValue(Class<?> type) { return new OvenMethods(type); }
    };
    private static final ClassValue<MethodHandle> RECIPE_INPUTS = new ClassValue<MethodHandle>() {
        @Override protected MethodHandle computeValue(Class<?> type) {
            return method(type, new String[] {"getInputs"}, 0);
        }
    };
    private static volatile OvenOverrideIndex ovenIndex;
    private static final class OvenMethods {
        final MethodHandle input, matches;
        OvenMethods(Class<?> type) {
            try {
                input = MethodHandles.lookup().unreflectGetter(type.getField("input"));
                matches = method(type, new String[] {"matches"}, 1);
            } catch (ReflectiveOperationException unavailable) { throw new IllegalStateException(unavailable); }
        }
    }
    private static List<?> ovenInputs(Object recipe) throws Throwable {
        Object input = OVEN_METHODS.get(recipe.getClass()).input.invoke(recipe);
        return (List<?>) RECIPE_INPUTS.get(input.getClass()).invoke(input);
    }
    private static boolean ovenMatches(Object recipe, Object stack) throws Throwable {
        return (boolean) OVEN_METHODS.get(recipe.getClass()).matches.invoke(recipe, stack);
    }
    private static final class OvenOverrideIndex {
        final List<?> list; final int size, firstId, lastId;
        final IdentityHashMap<Object, Object[]> byItem = new IdentityHashMap<Object, Object[]>();
        final Object[] fallback;
        OvenOverrideIndex(List<?> list) throws Throwable {
            this.list = list; size = list.size();
            firstId = System.identityHashCode(list.get(0));
            lastId = System.identityHashCode(list.get(size - 1));
            IdentityHashMap<Object, List<Object>> indexed = new IdentityHashMap<Object, List<Object>>();
            List<Object> uncertain = new ArrayList<Object>();
            for (Object override : list) {
                List<?> inputs = ovenInputs(override);
                Set<Object> items = Collections.newSetFromMap(new IdentityHashMap<Object, Boolean>());
                boolean fallback = inputs == null || inputs.isEmpty();
                if (!fallback) for (Object stack : inputs) {
                    Object item = getItem(stack);
                    if (item == null) { fallback = true; break; }
                    items.add(item);
                }
                if (fallback) { uncertain.add(override); continue; }
                for (Object item : items) {
                    List<Object> candidates = indexed.get(item);
                    if (candidates == null) { candidates = new ArrayList<Object>(); indexed.put(item, candidates); }
                    boolean present = false;
                    for (Object candidate : candidates) if (candidate == override) { present = true; break; }
                    if (!present) candidates.add(override);
                }
            }
            for (Map.Entry<Object, List<Object>> entry : indexed.entrySet())
                byItem.put(entry.getKey(), entry.getValue().toArray());
            fallback = uncertain.toArray();
        }
        boolean matches(List<?> list) {
            return this.list == list && size == list.size()
                    && firstId == System.identityHashCode(list.get(0))
                    && lastId == System.identityHashCode(list.get(size - 1));
        }
    }
    public static boolean isOvenHidden(Object recipe, List<?> overrides) {
        if (recipe == null || overrides == null || overrides.isEmpty()) return false;
        try {
            List<?> inputs = ovenInputs(recipe);
            if (inputs.isEmpty()) return false;
            OvenOverrideIndex current = ovenIndex;
            if (current == null || !current.matches(overrides)) {
                current = new OvenOverrideIndex(overrides); ovenIndex = current;
            }
            for (Object stack : inputs) {
                Object[] candidates = current.byItem.get(getItem(stack));
                if (candidates != null) for (Object override : candidates) if (ovenMatches(override, stack)) return true;
                for (Object override : current.fallback) if (ovenMatches(override, stack)) return true;
            }
            return false;
        } catch (Throwable unavailable) { return linearOvenHidden(recipe, overrides); }
    }
    private static boolean linearOvenHidden(Object recipe, List<?> overrides) {
        try {
            List<?> inputs = ovenInputs(recipe);
            for (Object override : overrides)
                for (Object stack : inputs) if (ovenMatches(override, stack)) return true;
            return false;
        } catch (Throwable failure) { return StartupFastHelper.<RuntimeException, Boolean>raise(failure); }
    }

    public static boolean shouldSkipVanillaItemSearchTree() {
        if (Boolean.getBoolean("gc112.disableSearchTreeSkip")) return false;
        try {
            Object config = Class.forName("pl.asie.foamfix.shared.FoamFixShared").getField("config").get(null);
            boolean enabled = config.getClass().getField("clJeiCreativeSearch").getBoolean(config);
            return enabled && (Boolean) Class.forName("pl.asie.foamfix.coremod.patches.jei.SearchTreeJEIPatchGlue")
                    .getMethod("isValid").invoke(null);
        } catch (Throwable ignored) {
            return false;
        }
    }

    public static boolean isShulkerBox(Object loc, List<?> list, boolean any) {
        if (loc == null) return false;
        Snapshot current = snapshot;
        int size = list.size();
        if (current == null || current.list != list || current.size != size) {
            current = new Snapshot(list, size);
            snapshot = current;
        }
        if (current.set.contains(loc)) return true;
        if (!any) return false;
        Boolean result = current.results.get(loc);
        if (result != null) return result;
        boolean matches = loc.toString().contains("shulker_box");
        if (current.results.size() < 65536) {
            synchronized (current.results) {
                if (current.results.size() < 65536) current.results.putIfAbsent(loc, matches);
            }
        }
        return matches;
    }

    public static Object offlinePatronsFuture(String url) {
        try {
            if (Boolean.getBoolean("gc112.allowOnlinePatrons")) {
                return Class.forName("net.ilexiconn.llibrary.server.util.WebUtils")
                        .getMethod("readURLAsync", String.class).invoke(null, url);
            }
            return Class.forName("com.google.common.util.concurrent.Futures")
                    .getMethod("immediateFuture", Object.class).invoke(null, new Object[] {null});
        } catch (ReflectiveOperationException failure) {
            throw new IllegalStateException("Unable to create patrons future", failure);
        }
    }

    private static final class Snapshot {
        final List<?> list;
        final int size;
        final HashSet<Object> set;
        final ConcurrentHashMap<Object, Boolean> results = new ConcurrentHashMap<Object, Boolean>();

        Snapshot(List<?> list, int size) {
            this.list = list;
            this.size = size;
            this.set = new HashSet<Object>(list);
        }
    }
}
