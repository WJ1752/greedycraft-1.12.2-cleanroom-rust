import greedycraft.resourcefastpath.*;
import java.io.*;
import java.lang.reflect.*;
import java.nio.file.*;
import java.util.*;
import java.util.function.Function;
import java.util.regex.Pattern;
import java.util.zip.*;
import org.objectweb.asm.*;
import org.objectweb.asm.tree.*;
import org.objectweb.asm.tree.analysis.*;
import net.minecraft.item.*;
import net.minecraft.item.crafting.Ingredient;
import net.minecraftforge.event.entity.player.ItemTooltipEvent;
import crafttweaker.api.tooltip.IngredientTooltips;
import crafttweaker.api.util.IngredientMap;

/** Real bytecode verification plus isolated executable differential regressions. */
public final class Wave14Verifier implements Opcodes {
    private static int checks, methods, classes, searches, zipComparisons;
    private static Path root, here, temporary;
    private static final Map<String, byte[]> REAL = new HashMap<String, byte[]>();
    private static final ResourceFastpathExtraTransformer TRANSFORMER = new ResourceFastpathExtraTransformer();
    private static void check(boolean value, String message) { checks++; if (!value) throw new AssertionError(message); }
    public static void main(String[] args) throws Exception {
        root = Paths.get(args[0]); here = Paths.get(args[1]);
        temporary = Files.createTempDirectory(here.resolve(".build"), "wave14-");
        try {
            realTransforms(); formatting(); lazyTrees(); tooltips(); folders(); zips(); tinker();
            System.out.println("PASS " + checks + " Wave14 checks; real classes=" + classes + "; BasicVerifier methods=" + methods
                    + "; regex differential=500; search differential=" + searches + "; ZIP differential=" + zipComparisons);
        } finally {
            ResourcePathIndex.clear();
            try (java.util.stream.Stream<Path> paths = Files.walk(temporary)) {
                for (Path p : (Iterable<Path>) paths.sorted(Comparator.reverseOrder())::iterator) Files.delete(p);
            }
        }
    }
    private static byte[] read(InputStream in) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream(); byte[] buffer = new byte[8192]; int n;
        while ((n = in.read(buffer)) >= 0) out.write(buffer, 0, n); return out.toByteArray();
    }
    private static byte[] find(String entry) throws IOException {
        if (REAL.containsKey(entry)) return REAL.get(entry);
        List<Path> jars = new ArrayList<Path>(); jars.add(root.resolve("instance/versions/1.12.2/1.12.2.jar"));
        try (java.util.stream.Stream<Path> paths = Files.list(root.resolve("instance/game/mods"))) {
            paths.filter(p -> p.toString().endsWith(".jar")).forEach(jars::add);
        }
        for (Path path : jars) try (ZipFile zip = new ZipFile(path.toFile())) {
            ZipEntry e = zip.getEntry(entry);
            if (e != null) try (InputStream in = zip.getInputStream(e)) { byte[] data = read(in); REAL.put(entry, data); return data; }
        }
        throw new AssertionError("Missing " + entry);
    }
    private static ClassNode node(byte[] bytes) { ClassNode n = new ClassNode(); new ClassReader(bytes).accept(n, ClassReader.EXPAND_FRAMES); return n; }
    private static byte[] bytes(ClassNode n) { ClassWriter w = new ClassWriter(ClassWriter.COMPUTE_MAXS); n.accept(w); return w.toByteArray(); }
    private static byte[] transform(String name, byte[] original) throws Exception {
        byte[] changed = TRANSFORMER.transform(name, name, original);
        check(!Arrays.equals(original, changed), "changed " + name);
        check(Arrays.equals(changed, TRANSFORMER.transform(name, name, changed)), "idempotent " + name);
        ClassNode n = node(changed); int verified = 0;
        for (MethodNode m : n.methods) if ((m.access & (ACC_ABSTRACT | ACC_NATIVE)) == 0) {
            new Analyzer<BasicValue>(new BasicVerifier()).analyze(n.name, m); methods++; verified++;
        }
        List<String> hooks = new ArrayList<String>();
        for (MethodNode m : n.methods) for (AbstractInsnNode i : m.instructions) if (i instanceof MethodInsnNode
                && ((MethodInsnNode) i).owner.startsWith("greedycraft/resourcefastpath/")) { hooks.add(m.name + m.desc); break; }
        System.out.println("VERIFIED " + name + "; methods=" + verified + "; hooks=" + hooks);
        return changed;
    }
    private static void realTransforms() throws Exception {
        String[][] targets = {
            {"cgw", "net.minecraft.client.util.SearchTree"}, {"a", "net.minecraft.util.text.TextFormatting"},
            {"cek", "net.minecraft.client.resources.FolderResourcePack"},
            {"crafttweaker.mc1120.events.ClientEventHandler"}, {"crafttweaker.api.util.IngredientMap"},
            {"com.sosnitzka.taiga.traits.TraitWhirl"}, {"c4.conarm.integrations.tinkertoolleveling.ModArmorLeveling"},
            {"net.optifine.util.ResUtils"}, {"slimeknights.tconstruct.smeltery.TinkerSmeltery"}
        };
        for (String[] target : targets) {
            String name = target[target.length - 1]; transform(name, find(target[0].replace('.', '/') + ".class")); classes++;
        }
        check(TRANSFORMER.transform("unrelated", "unrelated", null) == null, "null bytecode retained");
        byte[] untouched = find("cgz.class"); check(TRANSFORMER.transform("cgz", "cgz", untouched) == untouched, "unrelated class retained");
        for (String obf : new String[] {"cgw", "a", "cek"}) transform(obf, find(obf + ".class"));
    }
    private static final class Loader extends ClassLoader {
        final Map<String, byte[]> replacements = new HashMap<String, byte[]>(); final boolean search;
        Loader(boolean search) { super(Wave14Verifier.class.getClassLoader()); this.search = search; }
        Class<?> define(String name, byte[] data) { return defineClass(name, data, 0, data.length); }
        @Override protected synchronized Class<?> loadClass(String name, boolean resolve) throws ClassNotFoundException {
            Class<?> c = findLoadedClass(name);
            if (c == null && (replacements.containsKey(name) || search && (name.equals("cgy") || name.startsWith("cgw") || name.startsWith("cgz")))) {
                try { byte[] data = replacements.get(name); if (data == null) data = find(name.replace('.', '/') + ".class"); c = define(name, data); }
                catch (IOException failure) { throw new ClassNotFoundException(name, failure); }
            }
            if (c == null) c = super.loadClass(name, false); if (resolve) resolveClass(c); return c;
        }
    }
    private static void formatting() throws Exception {
        Loader original = new Loader(false), patched = new Loader(false);
        original.replacements.put("a", find("a.class")); patched.replacements.put("a", TRANSFORMER.transform("a", "a", find("a.class")));
        Method vanilla = original.loadClass("a").getMethod("a", String.class), fast = patched.loadClass("a").getMethod("a", String.class);
        Pattern regex = Pattern.compile("(?i)§[0-9A-FK-OR]"); Random random = new Random(1402);
        String alphabet = "abcDEF0123456789kKlLmMnNoOrRxX§§İK😀";
        for (int n = 0; n < 500; n++) {
            StringBuilder b = new StringBuilder(); for (int i = random.nextInt(120); i > 0; i--) b.append(alphabet.charAt(random.nextInt(alphabet.length())));
            String s = n == 0 ? null : b.toString(); String expected = s == null ? null : regex.matcher(s).replaceAll("");
            check(Objects.equals(expected, vanilla.invoke(null, s)), "vanilla regex " + n);
            check(Objects.equals(expected, fast.invoke(null, s)), "transformed regex " + n);
        }
        for (String s : new String[] {"plain", "§x", "§", "before§xafter"}) check(StartupFastHelper.stripFormattingCodes(s) == s, "unchanged reference");
        for (String alias : new String[] {"func_110646_a", "getTextWithoutFormattingCodes"}) {
            ClassNode n = node(find("a.class")); for (MethodNode m : n.methods) if (m.name.equals("a") && m.desc.equals("(Ljava/lang/String;)Ljava/lang/String;")) m.name = alias;
            transform("net.minecraft.util.text.TextFormatting", bytes(n));
        }
    }
    private static final class Tree {
        Object value; Method add, recalculate, search; int calls; boolean fail; String language = "en";
        Tree(boolean lazy, int mapping) throws Exception {
            ClassNode n = node(find("cgw.class")); String[] recalcNames = {"a", "recalculate", "func_194040_a"};
            String[] addNames = {"a", "add", "func_194043_a"}, searchNames = {"a", "search", "func_194038_a"}, indexNames = {"b", "index", "func_194042_b"};
            for (MethodNode m : n.methods) {
                m.name = mapped(m.name, m.desc, mapping, recalcNames, addNames, searchNames, indexNames);
                for (AbstractInsnNode i : m.instructions) if (i instanceof MethodInsnNode && ((MethodInsnNode) i).owner.equals("cgw")) {
                    MethodInsnNode c = (MethodInsnNode) i; c.name = mapped(c.name, c.desc, mapping, recalcNames, addNames, searchNames, indexNames);
                }
            }
            Loader loader = new Loader(true); byte[] data = bytes(n);
            loader.replacements.put("cgw", lazy ? transform("net.minecraft.client.util.SearchTree", data) : data);
            Class<?> type = loader.loadClass("cgw");
            Function<Object, Iterable<String>> text = x -> { calls++; if (fail) { fail = false; throw new IllegalStateException("retry"); } return Arrays.asList(language + x, "shared"); };
            Function<Object, Iterable<Object>> ids = x -> {
                try { return Collections.singletonList(Class.forName("nf").getConstructor(String.class).newInstance("test:" + x)); }
                catch (Exception e) { throw new RuntimeException(e); }
            };
            value = type.getConstructor(Function.class, Function.class).newInstance(text, ids);
            add = type.getMethod(addNames[mapping], Object.class); recalculate = type.getMethod(recalcNames[mapping]); search = type.getMethod(searchNames[mapping], String.class);
        }
        Object search(String query) throws Exception { return search.invoke(value, query); }
    }
    private static String mapped(String name, String desc, int mapping, String[] recalc, String[] add, String[] search, String[] index) {
        if (name.equals("a") && desc.equals("()V")) return recalc[mapping];
        if (name.equals("a") && desc.equals("(Ljava/lang/Object;)V")) return add[mapping];
        if (name.equals("a") && desc.equals("(Ljava/lang/String;)Ljava/util/List;")) return search[mapping];
        if (name.equals("b") && desc.equals("(Ljava/lang/Object;)V")) return index[mapping];
        return name;
    }
    private static void lazyTrees() throws Exception {
        for (int mapping = 0; mapping < 3; mapping++) {
            Tree eager = new Tree(false, mapping), lazy = new Tree(true, mapping);
            for (String item : new String[] {"iron", "gold", "copper"}) { eager.add.invoke(eager.value, item); lazy.add.invoke(lazy.value, item); }
            eager.recalculate.invoke(eager.value); lazy.recalculate.invoke(lazy.value); check(lazy.calls == 0, "no eager indexing");
            for (int phase = 0; phase < 4; phase++) {
                for (String query : new String[] {"", "en", "de", "gold", "test:iron", "shared", "missing"}) {
                    check(eager.search(query).equals(lazy.search(query)), "search differential phase " + phase); searches++;
                }
                int calls = lazy.calls; lazy.search("gold"); check(lazy.calls == calls, "repeat does not rebuild");
                if (phase == 0) { eager.language = lazy.language = "de"; eager.recalculate.invoke(eager.value); lazy.recalculate.invoke(lazy.value); }
                if (phase == 1) { eager.add.invoke(eager.value, "silver"); lazy.add.invoke(lazy.value, "silver"); eager.recalculate.invoke(eager.value); }
                if (phase == 2) { lazy.recalculate.invoke(lazy.value); lazy.fail = true;
                    try { lazy.search("gold"); throw new AssertionError("expected build failure"); }
                    catch (InvocationTargetException expected) { check(expected.getCause() instanceof IllegalStateException, "original build exception"); }
                }
            }
            Field contents = eager.value.getClass().getDeclaredField("e"); contents.setAccessible(true);
            Field lazyContents = lazy.value.getClass().getDeclaredField("e"); lazyContents.setAccessible(true);
            check(contents.get(eager.value).equals(lazyContents.get(lazy.value)), "contents preserved");
            Field numbers = lazy.value.getClass().getDeclaredField("f"); numbers.setAccessible(true);
            check(((Map<?, ?>) numbers.get(lazy.value)).size() == 4, "numeric contents preserved");
        }
        Object state = new Object(); check(StartupFastHelper.beginSearchTreeBuild(state), "initial build");
        check(!StartupFastHelper.beginSearchTreeBuild(state), "no nested build");
        check(!StartupFastHelper.deferSearchTreeRecalculate(state), "recalculate runs inside build");
        StartupFastHelper.finishSearchTreeBuild(state); check(!StartupFastHelper.beginSearchTreeBuild(state), "clean build");
        Field states = StartupFastHelper.class.getDeclaredField("SEARCH_STATES"); states.setAccessible(true);
        check(states.get(null) instanceof WeakHashMap, "trees weakly retained");
    }
    public static class Definition {
        final Object item; public Definition(Object item) { this.item = item; } public Object getInternal() { return item; }
    }
    private static void tooltips() throws Exception {
        Item a = new Item(), b = new Item(); ItemStack stack = new ItemStack(a, 0, false);
        ResourcePathIndex.clear(); check(!StartupFastHelper.mayHaveCraftTweakerTooltip(stack), "empty tooltip registry");
        IngredientMap[] maps = {IngredientTooltips.TOOLTIPS, IngredientTooltips.SHIFT_TOOLTIPS, IngredientTooltips.TOOLTIP_FUNCTIONS,
                IngredientTooltips.SHIFT_TOOLTIP_FUNCTIONS, IngredientTooltips.REMOVED_TOOLTIPS};
        for (IngredientMap map : maps) {
            map.entries.put(new Definition(a), Collections.emptyList());
            check(StartupFastHelper.mayHaveCraftTweakerTooltip(stack), "all tooltip maps indexed");
            check(!StartupFastHelper.mayHaveCraftTweakerTooltip(new ItemStack(b, 0, false)), "unrelated item skipped");
            map.entries.clear(); check(!StartupFastHelper.mayHaveCraftTweakerTooltip(stack), "size mutation invalidates");
        }
        maps[0].entries.put(new Definition(a), Collections.emptyList()); check(StartupFastHelper.mayHaveCraftTweakerTooltip(stack), "first key");
        maps[0].entries.clear(); maps[0].entries.put(new Definition(b), Collections.emptyList());
        byte[] mapBytes; try (InputStream in = Wave14Verifier.class.getResourceAsStream("/crafttweaker/api/util/IngredientMap.class")) { mapBytes = read(in); }
        Loader loader = new Loader(false); loader.replacements.put("crafttweaker.api.util.IngredientMap", transform("crafttweaker.api.util.IngredientMap", mapBytes));
        Class<?> mapType = loader.loadClass("crafttweaker.api.util.IngredientMap"); Object map = mapType.newInstance();
        mapType.getMethod("register", Object.class, List.class).invoke(map, new Object(), Collections.emptyList());
        check(!StartupFastHelper.mayHaveCraftTweakerTooltip(stack), "same-size mutation API hook invalidates");
        check(StartupFastHelper.mayHaveCraftTweakerTooltip(new ItemStack(b, 0, false)), "same-size replacement indexed");
        maps[0].entries.put(new Definition(null), Collections.emptyList()); check(StartupFastHelper.mayHaveCraftTweakerTooltip(stack), "null key internal fail open");
        maps[0].entries.clear(); maps[0].entries.put(new Definition("not an item"), Collections.emptyList()); StartupFastHelper.invalidateCraftTweakerTooltips();
        check(StartupFastHelper.mayHaveCraftTweakerTooltip(stack), "non-item fail open"); maps[0].entries.clear();
        IngredientTooltips.CLEARED_TOOLTIPS.add(new Object()); check(StartupFastHelper.mayHaveCraftTweakerTooltip(stack), "global clear fail open");
        IngredientTooltips.CLEARED_TOOLTIPS.clear();
        stack.empty = true; check(!StartupFastHelper.mayHaveCraftTweakerTooltip(stack), "empty stack"); stack.empty = false;
        check(!StartupFastHelper.mayHaveCraftTweakerTooltip(null), "null stack");
        check(StartupFastHelper.mayHaveCraftTweakerTooltip(new Object()), "unknown stack fail open");
        check(!StartupFastHelper.hasItemStackTag(stack), "untagged"); stack.tag = true; check(StartupFastHelper.hasItemStackTag(stack), "tagged");
        check(StartupFastHelper.hasItemStackTag(new Object()), "tag reflection fail open");
        for (String target : new String[] {"com.sosnitzka.taiga.traits.TraitWhirl", "c4.conarm.integrations.tinkertoolleveling.ModArmorLeveling", "crafttweaker.mc1120.events.ClientEventHandler"}) {
            String method = target.contains("ModArmorLeveling") ? "onTooltip" : "onItemTooltip";
            ClassNode n = fixture(target); n.fields.add(new FieldNode(ACC_PUBLIC, "calls", "I", null, null));
            MethodNode m = new MethodNode(ACC_PUBLIC, method, "(Lnet/minecraftforge/event/entity/player/ItemTooltipEvent;)V", null, null);
            m.instructions.add(new VarInsnNode(ALOAD, 0)); m.instructions.add(new InsnNode(DUP)); m.instructions.add(new FieldInsnNode(GETFIELD, n.name, "calls", "I"));
            m.instructions.add(new InsnNode(ICONST_1)); m.instructions.add(new InsnNode(IADD)); m.instructions.add(new FieldInsnNode(PUTFIELD, n.name, "calls", "I")); m.instructions.add(new InsnNode(RETURN)); m.maxLocals = 2; n.methods.add(m);
            Loader l = new Loader(false); Class<?> c = l.define(target, transform(target, bytes(n))); Object handler = c.newInstance();
            stack.tag = false; c.getMethod(method, ItemTooltipEvent.class).invoke(handler, new ItemTooltipEvent(stack));
            check(c.getField("calls").getInt(handler) == 0, "tooltip fast exit " + target);
            stack.tag = true; if (target.startsWith("crafttweaker")) maps[0].entries.put(new Definition(a), Collections.emptyList());
            c.getMethod(method, ItemTooltipEvent.class).invoke(handler, new ItemTooltipEvent(stack));
            check(c.getField("calls").getInt(handler) == 1, "tooltip original retained " + target);
        }
        maps[0].entries.clear(); ResourcePathIndex.clear();
    }
    private static ClassNode fixture(String name) {
        ClassNode n = new ClassNode(); n.version = V1_8; n.access = ACC_PUBLIC; n.name = name.replace('.', '/'); n.superName = "java/lang/Object";
        MethodNode init = new MethodNode(ACC_PUBLIC, "<init>", "()V", null, null); init.instructions.add(new VarInsnNode(ALOAD, 0));
        init.instructions.add(new MethodInsnNode(INVOKESPECIAL, "java/lang/Object", "<init>", "()V", false)); init.instructions.add(new InsnNode(RETURN)); init.maxLocals = 1; n.methods.add(init); return n;
    }
    public static class Pack { public final File resourcePackFile; Pack(File root) { resourcePackFile = root; } }
    private static void folders() throws Exception {
        Path dir = Files.createDirectories(temporary.resolve("folder/Exact")); Files.write(dir.resolve("File.txt"), new byte[] {1});
        Pack pack = new Pack(dir.getParent().toFile()); ResourcePathIndex.clear();
        File hit = ResourcePathIndex.lookupFolderFile(pack, "Exact/File.txt"); check(hit != null && hit.isFile(), "folder hit");
        check(hit == ResourcePathIndex.lookupFolderFile(pack, "Exact/File.txt"), "same File no allocation");
        for (String name : new String[] {"exact/File.txt", "Exact/file.txt", "absent", "Exact"}) check(ResourcePathIndex.lookupFolderFile(pack, name) == null, "definitive miss " + name);
        for (String name : new String[] {"../secret", "a\\b", "/absolute", "C:foo", "Exact/", "a/../x", "a//b"})
            check(ResourcePathIndex.lookupFolderFile(pack, name) == ResourcePathIndex.UNINDEXED_FILE || name.equals("a//b"), "unsafe fallback");
        check(ResourcePathIndex.lookupFolderFile(new Object(), "x") == ResourcePathIndex.UNINDEXED_FILE, "no root fallback");
        Files.write(dir.resolve("new.txt"), new byte[] {2}); check(ResourcePathIndex.lookupFolderFile(pack, "Exact/new.txt") == null, "snapshot stable");
        ResourcePathIndex.clear(); check(ResourcePathIndex.lookupFolderFile(pack, "Exact/new.txt") != null, "folder reload");
        Loader l = new Loader(false); l.replacements.put("cek", TRANSFORMER.transform("cek", "cek", find("cek.class")));
        Object actual = l.loadClass("cek").getConstructor(File.class).newInstance(dir.getParent().toFile());
        Method getFile = actual.getClass().getDeclaredMethod("d", String.class); getFile.setAccessible(true);
        check(getFile.invoke(actual, "Exact/File.txt") != null, "real folder transformed JVM hit");
        check(getFile.invoke(actual, "Exact/file.txt") == null, "real folder case miss");
        check(getFile.invoke(actual, "../missing") == null, "real folder fallback");
        for (String alias : new String[] {"func_191385_d", "getFile"}) { ClassNode n = node(find("cek.class"));
            for (MethodNode m : n.methods) if (m.name.equals("d") && m.desc.equals("(Ljava/lang/String;)Ljava/io/File;")) m.name = alias;
            transform("net.minecraft.client.resources.FolderResourcePack", bytes(n));
        }
    }
    public static void warn(String text) { /* Original warning has no effect on returned files. */ }
    private static Method zipMethod(boolean patched) throws Exception {
        byte[] data = find("net/optifine/util/ResUtils.class");
        if (patched) data = TRANSFORMER.transform("net.optifine.util.ResUtils", "net.optifine.util.ResUtils", data);
        String name = patched ? "Wave14ZipPatched" : "Wave14ZipOriginal";
        ClassNode source = node(data), n = fixture(name);
        for (MethodNode m : source.methods) if (m.name.equals("collectFilesZIP") || m.name.equals("isLowercase")) {
            m.access = ACC_PUBLIC | ACC_STATIC;
            for (AbstractInsnNode i : m.instructions) if (i instanceof MethodInsnNode) {
                MethodInsnNode call = (MethodInsnNode) i; if (call.owner.equals(source.name)) call.owner = n.name;
                if (call.owner.equals("Config") && call.name.equals("warn")) call.owner = "Wave14Verifier";
            }
            n.methods.add(m);
        }
        return new Loader(false).define(name, bytes(n)).getMethod("collectFilesZIP", File.class, String[].class, String[].class);
    }
    private static void zip(Path file, String... names) throws IOException {
        try (ZipOutputStream out = new ZipOutputStream(Files.newOutputStream(file))) {
            for (String name : names) { out.putNextEntry(new ZipEntry(name)); out.write(1); out.closeEntry(); }
        }
    }
    private static void compareZip(Method original, File file, String[] prefixes, String[] suffixes) throws Exception {
        String[] expected = (String[]) original.invoke(null, file, prefixes, suffixes);
        check(Arrays.equals(expected, StartupFastHelper.collectFilesZip(file, prefixes, suffixes)), "ZIP original differential " + file); zipComparisons++;
    }
    private static void zips() throws Exception {
        Method original = zipMethod(false), patched = zipMethod(true); Path zip = temporary.resolve("paths.zip");
        zip(zip, "assets/minecraft/textures/z.png", "assets/minecraft/", "assets/minecraft/textures/A.png",
                "assets/minecraft/İ.png", "assets/minecraft/Σ.png", "assets/minecraft/é.png", "assets/mod/ignore.png", "assets/minecraft/last.json");
        String[][] prefixes = {null, {}, {""}, {"textures/"}, {"textures/", "last"}};
        String[][] suffixes = {null, {}, {""}, {".png"}, {".json", ".png"}};
        for (String[] p : prefixes) for (String[] s : suffixes) {
            compareZip(original, zip.toFile(), p, s);
            check(Arrays.equals((String[]) original.invoke(null, zip.toFile(), p, s), (String[]) patched.invoke(null, zip.toFile(), p, s)), "real ZIP transformed JVM");
        }
        for (String[] p : prefixes) for (String[] s : suffixes) compareZip(original, zip.toFile(), p, s);
        try (java.util.stream.Stream<Path> paths = Files.list(root.resolve("instance/game/mods"))) {
            for (Path jar : (Iterable<Path>) paths.filter(p -> p.toString().endsWith(".jar")).sorted()::iterator) {
                compareZip(original, jar.toFile(), new String[] {""}, new String[] {""});
                compareZip(original, jar.toFile(), new String[] {"textures/", "optifine/"}, new String[] {".png", ".properties"});
            }
        }
        zip(zip, "assets/minecraft/replaced-long-name.png"); compareZip(original, zip.toFile(), new String[] {""}, new String[] {""});
        check(StartupFastHelper.collectFilesZip(temporary.resolve("missing.zip").toFile(), new String[] {""}, new String[] {""}).length == 0, "ZIP IOException empty");
        Field cache = StartupFastHelper.class.getDeclaredField("ZIP_FILES"); cache.setAccessible(true); ResourcePathIndex.clear();
        check(!((Map<?, ?>) cache.get(null)).isEmpty(), "compact ZIP cache survives reload");
    }
    private static void tinker() throws Exception {
        Item item = new Item(); ItemStack wildcard = new ItemStack(item, 32767, false);
        for (int phase = 0; phase < 2; phase++) {
            for (int i = 0; i < 100; i++) for (int meta = 0; meta < 5; meta++) {
                Ingredient ingredient = new Ingredient(meta);
                check(StartupFastHelper.tinkerIngredientMatches(ingredient, wildcard) == (meta < 3), "wildcard differential");
            }
            check(item.calls == phase + 1, "one enumeration per epoch"); ResourcePathIndex.clear();
        }
        Ingredient exact = new Ingredient(4); check(StartupFastHelper.tinkerIngredientMatches(exact, new ItemStack(item, 4, false)), "ordinary stack matches");
        check(!StartupFastHelper.tinkerIngredientMatches(exact, new ItemStack(item, 2, false)), "ordinary stack no match");
        check(item.calls == 2, "ordinary stack no enumeration");
        ClassNode n = fixture("slimeknights.tconstruct.smeltery.TinkerSmeltery");
        for (MethodNode m : node(find(n.name + ".class")).methods) if (m.name.equals("ingredientMatches")) n.methods.add(m);
        Class<?> type = new Loader(false).define(n.name.replace('/', '.'), transform(n.name.replace('/', '.'), bytes(n)));
        Method transformed = type.getDeclaredMethod("ingredientMatches", Ingredient.class, ItemStack.class); transformed.setAccessible(true);
        check((boolean) transformed.invoke(null, new Ingredient(1), wildcard), "transformed wildcard JVM");
        Method original = type.getDeclaredMethod("gc112$ingredientMatchesOriginal", Ingredient.class, ItemStack.class); original.setAccessible(true);
        for (int meta = 0; meta < 5; meta++) {
            Ingredient ingredient = new Ingredient(meta);
            check(original.invoke(null, ingredient, wildcard).equals(transformed.invoke(null, ingredient, wildcard)), "real wildcard bytecode differential");
        }
        Ingredient throwing = new Ingredient(0) { @Override public boolean apply(ItemStack stack) { calls++; throw new IllegalArgumentException("predicate"); } };
        for (ItemStack stack : new ItemStack[] {wildcard, new ItemStack(item, 0, false)}) {
            int before = throwing.calls;
            try { StartupFastHelper.tinkerIngredientMatches(throwing, stack); throw new AssertionError("predicate exception"); }
            catch (IllegalArgumentException expected) { check(throwing.calls == before + 1, "predicate failure never retried"); }
        }
        Field cache = StartupFastHelper.class.getDeclaredField("TINKER_SUBITEMS"); cache.setAccessible(true); ResourcePathIndex.clear();
        check(((Map<?, ?>) cache.get(null)).isEmpty(), "subitems released on reload");
    }
}
