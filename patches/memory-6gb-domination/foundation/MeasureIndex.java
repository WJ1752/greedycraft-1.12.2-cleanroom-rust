import java.lang.instrument.Instrumentation;
import java.lang.ref.WeakReference;
import java.lang.reflect.*;
import java.net.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;

/** Index bookkeeping only: deliberately excludes JDK loader/native ZIP storage. */
public final class MeasureIndex {
    static Instrumentation instrumentation;
    public static void premain(String ignored, Instrumentation value) { instrumentation = value; }
    static long bytes(Object value, Set<Object> seen) throws Exception {
        if (value == null || !seen.add(value)) return 0;
        Class<?> type = value.getClass();
        if (value instanceof ClassLoader && !type.getName().endsWith(".JarResourceIndex")) return 0;
        long result = instrumentation.getObjectSize(value);
        if (type.isArray()) {
            if (!type.getComponentType().isPrimitive()) for (Object item : (Object[]) value) result += bytes(item, seen);
        } else {
            for (Class<?> owner = type; owner != null && owner != Object.class && owner != URLClassLoader.class; owner = owner.getSuperclass()) {
                for (Field field : owner.getDeclaredFields()) {
                    if (Modifier.isStatic(field.getModifiers()) || field.getType().isPrimitive()) continue;
                    try { field.setAccessible(true); } catch (RuntimeException inaccessible) { continue; }
                    result += bytes(field.get(value), seen);
                }
            }
        }
        return result;
    }
    public static void main(String[] args) throws Exception {
        Path repo = Paths.get(args[0]);
        Set<Path> paths = new LinkedHashSet<Path>();
        for (String line : Files.readAllLines(repo.resolve("instance/classpath.txt"))) {
            if (!line.trim().isEmpty()) paths.add(repo.resolve("instance").resolve(line.replace('\\', '/')));
        }
        List<Path> mods = new ArrayList<Path>();
        try (DirectoryStream<Path> stream = Files.newDirectoryStream(repo.resolve("instance/game/mods"), "*.jar")) {
            for (Path path : stream) mods.add(path);
        }
        Collections.sort(mods); paths.addAll(mods);
        List<URL> urls = new ArrayList<URL>();
        for (Path path : paths) urls.add(path.toUri().toURL());
        Class<?> type = Class.forName("top.outlands.foundation.boot.ActualClassLoader");
        URLClassLoader loader = (URLClassLoader) type.getConstructor(URL[].class).newInstance((Object) urls.toArray(new URL[0]));
        Field field = type.getDeclaredField("gc112$jarResourceIndex"); field.setAccessible(true);
        Object index = field.get(loader);
        Set<Object> graph = Collections.newSetFromMap(new IdentityHashMap<Object, Boolean>());
        long measured = bytes(index, graph);
        Set<Object> shared = Collections.newSetFromMap(new IdentityHashMap<Object, Boolean>());
        // Count input/outer URL and source metadata as shared, not memory freed.
        bytes(urls, shared);
        bytes(loader.getURLs(), shared);
        for (Field other : type.getDeclaredFields()) {
            if (Modifier.isStatic(other.getModifiers()) || other.getType().isPrimitive()
                    || other.getName().equals(field.getName()) || other.getName().equals("gc112$retiredJarResourceIndex")) continue;
            other.setAccessible(true);
            bytes(other.get(loader), shared);
        }
        long exclusive = 0;
        for (Object object : graph) {
            if (!shared.contains(object) && (!(object instanceof ClassLoader) || object == index)) {
                exclusive += instrumentation.getObjectSize(object);
            }
        }
        String statistics = (String) index.getClass().getMethod("statistics").invoke(index);
        WeakReference<Object> weak = new WeakReference<Object>(index);
        graph.clear();
        shared.clear();
        index = null;
        type.getMethod("gc112$finishFileClassBytes", ClassLoader.class, ConcurrentMap.class).invoke(null, loader, null);
        for (int i = 0; i < 12 && weak.get() != null; i++) { System.gc(); Thread.sleep(25); }
        if (field.get(loader) != null || weak.get() != null) throw new AssertionError("index graph not released");
        System.out.println("roots=" + urls.size());
        System.out.println("bookkeepingBytesBefore=" + measured);
        System.out.println("bookkeepingBytesExcludingKnownSharedMetadata=" + exclusive);
        System.out.println("stronglyRetainedIndexBytesAfter=0");
        System.out.println("retiredIndexCollected=true");
        System.out.println(statistics);
        loader.close();
    }
}
