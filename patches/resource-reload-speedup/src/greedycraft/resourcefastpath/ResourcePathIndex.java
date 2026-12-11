package greedycraft.resourcefastpath;

import java.util.Map;
import java.util.WeakHashMap;
import java.util.concurrent.ConcurrentHashMap;
import java.io.File;
import java.lang.reflect.Field;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Stream;

/** Per-pack O(1) memoized resource existence; reload invalidation bounds its lifetime. */
public final class ResourcePathIndex {
    public static final File UNINDEXED_FILE = new File("gc112-unindexed-sentinel");
    private static final int MAX_SCAN_ENTRIES = 20000;
    private static final long MAX_SCAN_NANOS = 250000000L;
    private static final Map<Object, Map<Object, Boolean>> PACKS = new WeakHashMap<Object, Map<Object, Boolean>>();
    private static final Map<Object, PackSnapshot> SNAPSHOTS = new WeakHashMap<Object, PackSnapshot>();
    private static final ClassValue<Field> ROOT_FIELDS = new ClassValue<Field>() {
        @Override protected Field computeValue(Class<?> type) {
            for (Class<?> current = type; current != null; current = current.getSuperclass()) {
                for (String name : new String[] {"field_110597_b", "resourcePackFile", "a"}) try {
                    Field field = current.getDeclaredField(name);
                    if (field.getType() == File.class) { field.setAccessible(true); return field; }
                } catch (ReflectiveOperationException ignored) { }
            }
            return null;
        }
    };
    static File rootFile(Object pack) throws IllegalAccessException {
        Field field = ROOT_FIELDS.get(pack.getClass());
        return field == null ? null : (File) field.get(pack);
    }
    private ResourcePathIndex() { }

    public static Boolean lookup(Object pack, Object path) {
        if (pack == null || path == null) return null;
        synchronized (PACKS) {
            if (path instanceof String) {
                String type = pack.getClass().getName();
                boolean directory = type.equals("com.teamacronymcoders.base.util.files.DirectoryResourcePack");
                if (directory || type.equals("net.minecraft.client.resources.FolderResourcePack")
                        || type.equals("net.minecraftforge.fml.client.FMLFolderResourcePack") || type.equals("cek")) {
                    String name = (String) path;
                    if (name.contains("..") || name.indexOf('\0') >= 0 || name.startsWith("/")
                            || name.startsWith("\\") || name.indexOf(':') >= 0
                            || !directory && (name.indexOf('\\') >= 0 || name.endsWith("/"))) return null;
                    if (!SNAPSHOTS.containsKey(pack)) SNAPSHOTS.put(pack, scan(pack, directory));
                    PackSnapshot snapshot = SNAPSHOTS.get(pack);
                    if (snapshot != null) {
                        String rel = directory ? name.replace("assets/", "").replace('\\', '/') : name;
                        if (directory) {
                            int start = 0, end = rel.length();
                            while (start < end && rel.charAt(start) == '/') start++;
                            while (end > start && rel.charAt(end - 1) == '/') end--;
                            rel = rel.substring(start, end);
                            if (File.separatorChar == '\\') rel = rel.toLowerCase(Locale.ROOT);
                        }
                        return Boolean.valueOf(snapshot.paths.contains(rel));
                    }
                }
            }
            Map<Object, Boolean> paths = PACKS.get(pack);
            return paths == null ? null : paths.get(path);
        }
    }

    public static void remember(boolean exists, Object pack, Object path) {
        if (pack == null || path == null) return;
        synchronized (PACKS) {
            Map<Object, Boolean> paths = PACKS.get(pack);
            if (paths == null) {
                paths = new ConcurrentHashMap<Object, Boolean>();
                PACKS.put(pack, paths);
            }
            paths.put(path, Boolean.valueOf(exists));
        }
    }

    public static void clear() {
        synchronized (PACKS) { PACKS.clear(); SNAPSHOTS.clear(); }
        StartupFastHelper.clearStartupCaches();
    }

    public static File lookupFolderFile(Object pack, String name) {
        if (pack == null || name == null || name.contains("..") || name.indexOf('\\') >= 0
                || name.indexOf('\0') >= 0 || name.indexOf(':') >= 0 || name.startsWith("/") || name.endsWith("/")) return UNINDEXED_FILE;
        synchronized (PACKS) {
            if (!SNAPSHOTS.containsKey(pack)) SNAPSHOTS.put(pack, scan(pack, false));
            PackSnapshot snapshot = SNAPSHOTS.get(pack);
            return snapshot == null || snapshot.files == null ? UNINDEXED_FILE : snapshot.files.get(name);
        }
    }

    private static PackSnapshot scan(Object pack, boolean directory) {
        try {
            File root = rootFile(pack);
            if (root == null || !root.isDirectory()) return null;
            Path base = root.getCanonicalFile().toPath();
            Set<String> paths = new HashSet<String>();
            Map<String, File> files = directory ? null : new java.util.HashMap<String, File>();
            int visited = 0;
            long started = System.nanoTime();
            try (Stream<Path> tree = Files.walk(base)) {
                for (Path path : (Iterable<Path>) tree::iterator) {
                    // Discard partial indexes and retain the existing per-path memoization.
                    if (++visited > MAX_SCAN_ENTRIES || System.nanoTime() - started > MAX_SCAN_NANOS
                            || base.relativize(path).getNameCount() >= 128) return null;
                    // Canonical suffix checks and linked directory contents require the original pack.
                    if (Files.isSymbolicLink(path)) return null;
                    if (!directory && !Files.isRegularFile(path)) continue;
                    String rel = base.relativize(path).toString().replace('\\', '/');
                    if (directory && File.separatorChar == '\\') rel = rel.toLowerCase(Locale.ROOT);
                    paths.add(rel);
                    if (files != null) files.put(rel, path.toFile());
                }
            }
            return new PackSnapshot(paths, files);
        } catch (Exception unavailable) { return null; }
    }

    private static final class PackSnapshot {
        final Set<String> paths;
        final Map<String, File> files;
        PackSnapshot(Set<String> paths, Map<String, File> files) { this.paths = paths; this.files = files; }
    }
}
