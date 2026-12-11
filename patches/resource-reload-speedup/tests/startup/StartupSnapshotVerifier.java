import greedycraft.resourcefastpath.ResourcePathIndex;
import greedycraft.resourcefastpath.StartupFastHelper;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.zip.*;
import testsupport.MockPack;
import testsupport.MockPack.Location;
import net.minecraft.client.resources.*;
import net.minecraftforge.fml.client.*;
import net.minecraftforge.common.crafting.CraftingJarIndex;

public final class StartupSnapshotVerifier {
    private static int checks, differential, factoryQueries;
    private static Path temporary;
    private static void check(boolean value, String message) {
        checks++; if (!value) throw new AssertionError(message);
    }
    public static void main(String[] args) throws Exception {
        temporary = Files.createTempDirectory(Paths.get(args[0], "patches/resource-reload-speedup/.build"), "snapshot-");
        try {
            trees(); boundedTrees(); domains(); freshWrappers(); factories(Paths.get(args[0]));
            System.out.println("PASS " + checks + " startup checks; domain differential=" + differential
                    + "; real-JAR factory polarity=" + factoryQueries);
        } finally {
            CraftingJarIndex.clear(); ResourcePathIndex.clear();
            try (java.util.stream.Stream<Path> tree = Files.walk(temporary)) {
                for (Path path : (Iterable<Path>) tree.sorted(Comparator.reverseOrder())::iterator) Files.delete(path);
            }
        }
    }
    private static void trees() throws Exception {
        Path root = Files.createDirectories(temporary.resolve("tree/nested/dir")).getParent().getParent();
        Files.write(root.resolve("nested/dir/Mixed.txt"), new byte[] {1});
        CountingFile file = new CountingFile(root.toString());
        Object directory = new com.teamacronymcoders.base.util.files.DirectoryResourcePack(file);
        check(Boolean.TRUE.equals(ResourcePathIndex.lookup(directory, "assets/nested/dir/Mixed.txt")), "directory file");
        check(Boolean.TRUE.equals(ResourcePathIndex.lookup(directory, "assets/nested/dir/")), "directory includes directories");
        check(Boolean.TRUE.equals(ResourcePathIndex.lookup(directory, "assets/")), "directory root");
        check(Boolean.TRUE.equals(ResourcePathIndex.lookup(directory, "assets/nested\\dir\\Mixed.txt")), "directory slash normalization");
        check(Boolean.valueOf(File.separatorChar == '\\').equals(ResourcePathIndex.lookup(directory, "assets/NESTED/DIR/mixed.TXT")), "directory platform case");
        int before = file.probes;
        for (int i = 0; i < 1000; i++) check(Boolean.FALSE.equals(ResourcePathIndex.lookup(directory, "assets/absent" + i)), "snapshot negative");
        check(file.probes == before, "no root syscalls after snapshot");
        for (String path : new String[] {"../secret", "/absolute", "\\absolute", "C:drive", "bad\0name"})
            check(ResourcePathIndex.lookup(directory, path) == null, "directory unsafe fallback");
        Object folder = new FolderResourcePack(file);
        check(Boolean.TRUE.equals(ResourcePathIndex.lookup(folder, "nested/dir/Mixed.txt")), "folder file");
        check(Boolean.FALSE.equals(ResourcePathIndex.lookup(folder, "nested/dir")), "folder excludes directories");
        check(Boolean.FALSE.equals(ResourcePathIndex.lookup(folder, "nested/dir/mixed.txt")), "folder exact case");
        for (String path : new String[] {"../secret", "a\\b", "/root", "C:x", "a/", "bad\0name"})
            check(ResourcePathIndex.lookup(folder, path) == null, "folder unsafe fallback");
        check(Boolean.FALSE.equals(ResourcePathIndex.lookup(folder, "new.txt")), "negative before creation");
        Files.write(root.resolve("new.txt"), new byte[] {2});
        check(Boolean.FALSE.equals(ResourcePathIndex.lookup(folder, "new.txt")), "stable snapshot");
        // Removing a known file proves positive lookups also consult only the snapshot.
        Files.delete(root.resolve("nested/dir/Mixed.txt"));
        check(Boolean.TRUE.equals(ResourcePathIndex.lookup(folder, "nested/dir/Mixed.txt")), "positive requires no filesystem lookup");
        ResourcePathIndex.clear();
        check(Boolean.TRUE.equals(ResourcePathIndex.lookup(folder, "new.txt")), "reload new file");
        check(Boolean.FALSE.equals(ResourcePathIndex.lookup(folder, "nested/dir/Mixed.txt")), "reload removed file");
        Object fml = new FMLFolderResourcePack(file);
        check(Boolean.TRUE.equals(ResourcePathIndex.lookup(fml, "new.txt")), "FML folder");
        Object unknown = new Object(), key = new Object();
        ResourcePathIndex.remember(true, unknown, key);
        check(Boolean.TRUE.equals(ResourcePathIndex.lookup(unknown, key)), "ResourceLocation memo unchanged");
        Object missing = new FolderResourcePack(root.resolve("missing").toFile());
        check(ResourcePathIndex.lookup(missing, "x") == null, "missing root fallback");
        ResourcePathIndex.remember(false, missing, "x");
        check(Boolean.FALSE.equals(ResourcePathIndex.lookup(missing, "x")), "fallback memo");
    }
    public static final class CountingFile extends File {
        int probes;
        CountingFile(String name) { super(name); }
        @Override public boolean isDirectory() { probes++; return super.isDirectory(); }
        @Override public boolean exists() { probes++; return super.exists(); }
        @Override public boolean isFile() { probes++; return super.isFile(); }
    }
    private static void boundedTrees() throws Exception {
        Path root = Files.createDirectory(temporary.resolve("huge-tree"));
        for (int i = 0; i < 20001; i++) Files.createFile(root.resolve("entry" + i));
        for (Object pack : new Object[] {new FolderResourcePack(root.toFile()),
                new com.teamacronymcoders.base.util.files.DirectoryResourcePack(root.toFile())}) {
            check(ResourcePathIndex.lookup(pack, "entry0") == null, "oversize tree discards partial snapshot");
            ResourcePathIndex.remember(true, pack, "entry0");
            ResourcePathIndex.remember(false, pack, "missing");
            check(Boolean.TRUE.equals(ResourcePathIndex.lookup(pack, "entry0")), "oversize positive memo");
            check(Boolean.FALSE.equals(ResourcePathIndex.lookup(pack, "missing")), "oversize negative memo");
            check(ResourcePathIndex.lookup(pack, "uncached") == null, "oversize unknown falls back");
        }
    }
    public static final class CountingZipSource extends File {
        int opens;
        CountingZipSource(String name) { super(name); }
        @Override public String getPath() {
            for (StackTraceElement frame : Thread.currentThread().getStackTrace())
                if (frame.getClassName().equals("java.util.zip.ZipFile") && frame.getMethodName().equals("<init>")) {
                    opens++; break;
                }
            return super.getPath();
        }
    }
    private static void freshWrappers() throws Exception {
        Path path = temporary.resolve("wrapper-cache.jar");
        try (ZipOutputStream out = new ZipOutputStream(Files.newOutputStream(path))) {
            out.putNextEntry(new ZipEntry("assets/wrapper/item")); out.write(1); out.closeEntry();
        }
        CountingZipSource source = new CountingZipSource(path.toString());
        FMLFileResourcePack original = new FMLFileResourcePack(source, "wrapper");
        original.resources.add("wrapper:item");
        List<Object> packs = new ArrayList<Object>();
        for (int i = 0; i < 515; i++) packs.add(original);
        Location loc = new Location("wrapper", "item");
        java.lang.reflect.Field field = StartupFastHelper.class.getDeclaredField("domainSnapshot");
        field.setAccessible(true);
        ResourcePathIndex.clear();
        check(StartupFastHelper.findDefiningPack(loc, Collections.unmodifiableList(new ArrayList<Object>(packs)))
                == original, "initial wrapper pack");
        Object snapshot = field.get(null);
        check(snapshot != null && source.opens == 1, "one snapshot and one ZIP open for shared source: " + source.opens);
        for (int i = 0; i < 1000; i++) {
            check(StartupFastHelper.findDefiningPack(loc, Collections.unmodifiableList(new ArrayList<Object>(packs)))
                    == original, "fresh copied wrapper hit");
            check(field.get(null) == snapshot && source.opens == 1, "fresh wrapper never rebuilds or reopens");
        }
        // Warm the JIT; pre-copy lists so timing isolates 1,000 calls with fresh wrappers.
        for (int i = 0; i < 20000; i++)
            StartupFastHelper.findDefiningPack(loc, Collections.unmodifiableList(packs));
        List<List<Object>> copies = new ArrayList<List<Object>>();
        for (int i = 0; i < 1000; i++) copies.add(new ArrayList<Object>(packs));
        Object[] results = new Object[1000];
        long start = System.nanoTime();
        for (int i = 0; i < 1000; i++)
            results[i] = StartupFastHelper.findDefiningPack(loc, Collections.unmodifiableList(copies.get(i)));
        long elapsed = System.nanoTime() - start;
        for (Object result : results) check(result == original, "timed fresh wrapper hit");
        check(field.get(null) == snapshot && source.opens == 1, "timed wrappers retain snapshot and ZIP cache");
        System.out.println("Fresh wrappers: 1,000 lookups / 515 pack refs = " + elapsed / 1000000.0
                + " ms (list copies prepared before timing); snapshots=1; ZIP opens=" + source.opens);
        check(elapsed < 1000000L, "warmed fresh-wrapper lookups under one millisecond");
        FMLFileResourcePack replacement = new FMLFileResourcePack(source, "wrapper");
        replacement.resources.add("wrapper:item");
        packs.set(257, replacement); original.resources.clear();
        check(StartupFastHelper.findDefiningPack(loc, Collections.unmodifiableList(new ArrayList<Object>(packs)))
                == replacement, "interior membership change returns replacement");
        check(field.get(null) != snapshot && source.opens == 1, "membership rebuild uses cached ZIP domains");
        snapshot = field.get(null);
        ResourcePathIndex.clear();
        check(StartupFastHelper.findDefiningPack(loc, Collections.unmodifiableList(new ArrayList<Object>(packs)))
                == replacement, "reload returns replacement");
        check(field.get(null) != snapshot && source.opens == 2, "epoch rebuild reopens cleared ZIP");
        snapshot = field.get(null);
        Collections.swap(packs, 256, 257);
        StartupFastHelper.findDefiningPack(loc, packs);
        check(field.get(null) != snapshot && source.opens == 2, "interior reorder rebuilds");
        snapshot = field.get(null); packs.set(255, replacement);
        StartupFastHelper.findDefiningPack(loc, packs);
        check(field.get(null) != snapshot && source.opens == 2, "same list interior mutation rebuilds");
        // A changed source signature must get a new domain scan.
        try (ZipOutputStream out = new ZipOutputStream(Files.newOutputStream(path))) {
            out.putNextEntry(new ZipEntry("assets/changed/a-longer-new-item")); out.write(new byte[32]); out.closeEntry();
        }
        replacement.resources.add("changed:a-longer-new-item");
        ResourcePathIndex.clear();
        check(StartupFastHelper.findDefiningPack(new Location("changed", "a-longer-new-item"), packs)
                == replacement && source.opens == 3, "changed ZIP metadata rescans domains");
    }
    public static final class LegacyV2Adapter extends MockPack {
        private final MockPack delegate;
        LegacyV2Adapter(MockPack delegate) { super("ignored"); this.delegate = delegate; source = delegate.source; }
        @Override public Set<String> getResourceDomains() { return delegate.getResourceDomains(); }
        @Override public boolean resourceExists(Location loc) { return delegate.resourceExists(loc); }
    }
    private static Object linear(Location loc, List<?> packs) {
        for (int i = packs.size() - 1; i >= 0; i--) {
            MockPack pack = (MockPack) packs.get(i);
            if (pack != null && !(pack instanceof DefaultResourcePack) && pack.resourceExists(loc)
                    && (pack.source != null || pack.getResourceDomains().contains(loc.domain))) return pack;
        }
        return null;
    }
    private static void compare(List<Object> packs, String domain, String path) {
        Location loc = new Location(domain, path); differential++;
        check(linear(loc, packs) == StartupFastHelper.findDefiningPack(loc, packs), "domain differential " + loc);
    }
    private static void domains() throws Exception {
        File zip = temporary.resolve("cross-domain.jar").toFile();
        try (ZipOutputStream out = new ZipOutputStream(new FileOutputStream(zip))) {
            for (String name : new String[] {"assets/minecraft/override.png", "assets/other/texture.png"}) {
                out.putNextEntry(new ZipEntry(name)); out.write(1); out.closeEntry();
            }
        }
        List<Object> packs = new ArrayList<Object>();
        for (int i = 0; i < 50; i++) {
            MockPack pack = new FileResourcePack(zip, "mod" + i);
            pack.resources.add("mod" + i + ":own");
            // This is physically present but ineligible without Forge's source exemption.
            pack.resources.add("minecraft:ineligible"); packs.add(pack);
        }
        FMLFileResourcePack forge = new FMLFileResourcePack(zip, "forge_mod");
        forge.resources.add("minecraft:override.png"); forge.resources.add("other:texture.png"); packs.set(7, forge);
        LegacyV2Adapter adapter = new LegacyV2Adapter(forge); packs.set(11, adapter);
        DefaultResourcePack defaults = new DefaultResourcePack(); defaults.resources.add("minecraft:override.png"); packs.set(49, defaults);
        MockPack dynamic = new MockPack("dynamic"); dynamic.resources.add("dynamic:own"); packs.set(43, dynamic);
        Path folderRoot = Files.createDirectories(temporary.resolve("domain-folder/assets/minecraft")).getParent().getParent();
        FMLFolderResourcePack folder = new FMLFolderResourcePack(folderRoot.toFile());
        folder.resources.add("minecraft:folder"); packs.set(15, folder);
        for (int phase = 0; phase < 3; phase++) {
            for (String domain : new String[] {"minecraft", "other", "dynamic", "unknown", "forge_mod"})
                for (String path : new String[] {"own", "override.png", "texture.png", "folder", "missing", "ineligible"}) compare(packs, domain, path);
            for (int i = 0; i < 50; i++) compare(packs, "mod" + i, "own");
            if (phase == 0) { Collections.swap(packs, 7, 11); ResourcePathIndex.clear(); }
            else if (phase == 1) { packs = new ArrayList<Object>(packs); }
        }
        check(StartupFastHelper.findDefiningPack(new Location("minecraft", "override.png"), packs) == forge, "reverse priority");
        check(defaults.calls == 0, "default never queried");
        MockPack unrelated = (MockPack) packs.get(0); unrelated.calls = 0;
        for (int i = 0; i < 100; i++) StartupFastHelper.findDefiningPack(new Location("minecraft", "missing"), packs);
        check(unrelated.calls == 0, "unrelated domain pruned");
        folder.resources.add("newdomain:new");
        check(StartupFastHelper.findDefiningPack(new Location("newdomain", "new"), packs) == null, "stable domain snapshot");
        Files.createDirectories(folderRoot.resolve("assets/newdomain")); ResourcePathIndex.clear();
        compare(packs, "newdomain", "new");
        check(StartupFastHelper.findDefiningPack(new Location("newdomain", "new"), packs) == folder, "reload domain rescan");
        MockPack last = new MockPack("dynamic"); last.resources.add("dynamic:own"); packs.set(49, last);
        compare(packs, "dynamic", "own");
        packs.remove(0); compare(packs, "minecraft", "override.png");
        packs.clear(); compare(packs, "minecraft", "override.png");
    }
    public static final class Container {
        private final File source; private final String id;
        Container(File source, String id) { this.source = source; this.id = id; }
        public File getSource() { return source; }
        public String getModId() { return id; }
    }
    private static void factories(Path root) throws Exception {
        CraftingJarIndex.begin();
        int positive = 0, negative = 0; boolean ccl = false, avaritia = false;
        try (java.util.stream.Stream<Path> files = Files.list(root.resolve("instance/game/mods"))) {
            for (Path path : (Iterable<Path>) files.filter(p -> p.toString().endsWith(".jar")).sorted()::iterator) {
                String name = path.getFileName().toString();
                String id = name.startsWith("CodeChickenLib-") ? "codechickenlib" : name.startsWith("Avaritia-") ? "avaritia" : "minecraft";
                ccl |= name.startsWith("CodeChickenLib-"); avaritia |= name.startsWith("Avaritia-");
                for (String sub : new String[] {"cc_blockstates/_factories.json", "avaritia_recipes/_factories.json"}) {
                    boolean may = CraftingJarIndex.mayContain(path.toFile(), "assets/" + id + "/" + sub);
                    check(StartupFastHelper.skipFactoryScan(new Container(path.toFile(), id), sub) == !may, "real JAR polarity " + name);
                    factoryQueries++; if (may) positive++; else negative++;
                }
            }
        }
        check(ccl && avaritia && negative > 0, "real target JAR coverage");
        File present = temporary.resolve("factories.jar").toFile();
        try (ZipOutputStream out = new ZipOutputStream(new FileOutputStream(present))) {
            out.putNextEntry(new ZipEntry("assets/test/cc_blockstates/_factories.json")); out.write(1); out.closeEntry();
        }
        check(!StartupFastHelper.skipFactoryScan(new Container(present, "test"), "cc_blockstates/_factories.json"), "positive factory retained");
        check(StartupFastHelper.skipFactoryScan(new Container(present, "test"), "avaritia_recipes/_factories.json"), "absent factory skipped");
        check(!StartupFastHelper.skipFactoryScan(new Container(temporary.toFile(), "test"), "x"), "directory fallback");
        check(!StartupFastHelper.skipFactoryScan(new Container(null, "test"), "x"), "null source fallback");
        check(!StartupFastHelper.skipFactoryScan(new Container(present, null), "x"), "null mod id fallback");
        check(!StartupFastHelper.skipFactoryScan(new Object(), "x"), "reflection failure fallback");
        CraftingJarIndex.clear();
        check(StartupFastHelper.skipFactoryScan(new Container(present, "test"), "absent")
                == !CraftingJarIndex.mayContain(present, "assets/test/absent"), "cleared index polarity");
        System.out.println("Factory real JARs: mayContain true=" + positive + "; false=" + negative);
    }
}
