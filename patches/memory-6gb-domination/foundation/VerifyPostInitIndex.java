import java.io.*;
import java.lang.ref.*;
import java.lang.reflect.*;
import java.net.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.jar.*;

/** One focused lifecycle/differential pass against the installed Foundation. */
public final class VerifyPostInitIndex {
    static int comparisons;
    static Class<?> type;
    static Field index;
    static Method finish;
    static void require(boolean ok, String message) { if (!ok) throw new AssertionError(message); }
    static String external(URL url) { return url == null ? null : url.toExternalForm(); }
    static void compare(URLClassLoader expected, URLClassLoader actual, String name) throws Exception {
        require(Objects.equals(external(expected.findResource(name)), external(actual.findResource(name))), "first URL: " + name);
        Enumeration<URL> a = expected.findResources(name), b = actual.findResources(name);
        while (a.hasMoreElements()) {
            require(b.hasMoreElements(), "short enumeration: " + name);
            require(external(a.nextElement()).equals(external(b.nextElement())), "enumeration URL: " + name);
        }
        require(!b.hasMoreElements(), "long enumeration: " + name);
        comparisons++;
    }
    static Path jar(Path dir, String name, String dependency, String[][] entries) throws Exception {
        Path file = dir.resolve(name);
        Manifest manifest = new Manifest();
        manifest.getMainAttributes().putValue("Manifest-Version", "1.0");
        if (dependency != null) manifest.getMainAttributes().putValue("Class-Path", dependency);
        manifest.getMainAttributes().putValue("Multi-Release", "true");
        try (JarOutputStream out = new JarOutputStream(Files.newOutputStream(file), manifest)) {
            for (String[] entry : entries) {
                out.putNextEntry(new JarEntry(entry[0]));
                out.write(entry[1].getBytes("UTF-8"));
                out.closeEntry();
            }
        }
        return file;
    }
    static URLClassLoader actual(URL[] urls) throws Exception {
        return (URLClassLoader) type.getConstructor(URL[].class).newInstance((Object) urls);
    }
    static WeakReference<Object> synthetic(Path work) throws Exception {
        Path child = jar(work, "child.jar", null, new String[][]{{"shared.txt", "child"}, {"only-child.txt", "child"}});
        Path root = jar(work, "root.jar", "child.jar", new String[][]{
                {"shared.txt", "root"}, {"sample/Dummy.class", "disk-class-bytes"},
                {"sample/injected.class", "disk-injected"}, {"unicode/中文 #%.txt", "punctuation"},
                {"mr/value.txt", "base"}, {"META-INF/versions/9/mr/value.txt", "v9"}});
        Path late = jar(work, "late.jar", null, new String[][]{{"shared.txt", "late"}, {"late-only.txt", "late"}});
        URL[] urls = {root.toUri().toURL(), child.toUri().toURL()};
        try (URLClassLoader vanilla = new URLClassLoader(urls, null); URLClassLoader loader = actual(urls)) {
            Object before = index.get(loader);
            require(before != null, "startup index missing");
            WeakReference<Object> ref = new WeakReference<Object>(before);
            String[] names = {"shared.txt", "only-child.txt", "absent.txt", "unicode/中文 #%.txt", "mr/value.txt",
                    "META-INF/versions/9/mr/value.txt", "sample/Dummy.class", "/shared.txt"};
            for (String name : names) compare(vanilla, loader, name);
            Enumeration<URL> lazy = loader.findResources("shared.txt");
            require(lazy.hasMoreElements(), "startup lazy enumeration");
            lazy.nextElement();
            byte[] disk = (byte[]) type.getMethod("getClassBytes", String.class).invoke(loader, "sample.Dummy");
            Field strongField = type.getDeclaredField("resourceCache");
            strongField.setAccessible(true);
            @SuppressWarnings("unchecked") Map<String, byte[]> strong = (Map<String, byte[]>) strongField.get(loader);
            byte[] injected = new byte[]{1, 2, 3};
            strong.put("sample.injected", injected);
            ConcurrentMap<String, byte[]> weakValues = new ConcurrentHashMap<String, byte[]>();
            finish.invoke(null, loader, weakValues);
            require(index.get(loader) == null, "index remains strongly rooted after post-init");
            require(!strong.containsKey("sample.Dummy") && weakValues.get("sample.Dummy") == disk, "FileClassBytes handoff changed");
            require(strong.get("sample.injected") == injected, "injected bytecode lost");
            finish.invoke(null, loader, weakValues);
            finish.invoke(null, ClassLoader.getSystemClassLoader(), null);
            type.getMethod("addURL", URL.class).invoke(loader, late.toUri().toURL());
            List<String> tail = new ArrayList<String>();
            while (lazy.hasMoreElements()) tail.add(external(lazy.nextElement()));
            require(tail.size() == 2 && tail.get(1).contains("late.jar"), "live pre-init enumeration lost addURL");
            lazy = null;
            before = null;
            URL[] expanded = {urls[0], urls[1], late.toUri().toURL()};
            try (URLClassLoader expandedVanilla = new URLClassLoader(expanded, null)) {
                for (String name : names) compare(expandedVanilla, loader, name);
                compare(expandedVanilla, loader, "late-only.txt");
            }
            type.getMethod("addURL", URL.class).invoke(loader, new Object[]{null});
            // Active query races remain valid because retirement does not close the old index.
            ExecutorService pool = Executors.newFixedThreadPool(4);
            List<Future<?>> futures = new ArrayList<Future<?>>();
            for (int i = 0; i < 4; i++) futures.add(pool.submit(() -> {
                for (int j = 0; j < 200; j++) require(loader.findResource("shared.txt") != null, "concurrent post-init lookup");
            }));
            for (Future<?> future : futures) future.get();
            pool.shutdown();
            return ref;
        }
    }
    static void realResources(Path repo) throws Exception {
        List<URL> urls = new ArrayList<URL>();
        List<String> names = new ArrayList<String>();
        // One small deterministic resource sample per mod; no class loading or game launch.
        List<Path> jars = new ArrayList<Path>();
        try (DirectoryStream<Path> stream = Files.newDirectoryStream(repo.resolve("instance/game/mods"), "*.jar")) {
            for (Path path : stream) jars.add(path);
        }
        Collections.sort(jars);
        for (Path path : jars) {
            urls.add(path.toUri().toURL());
            try (JarFile jar = new JarFile(path.toFile())) {
                Enumeration<JarEntry> entries = jar.entries();
                while (entries.hasMoreElements()) {
                    String name = entries.nextElement().getName();
                    if (!name.endsWith("/") && !name.startsWith("META-INF/")) { names.add(name); break; }
                }
            }
        }
        try (URLClassLoader vanilla = new URLClassLoader(urls.toArray(new URL[0]), null);
             URLClassLoader loader = actual(urls.toArray(new URL[0]))) {
            for (String name : names) compare(vanilla, loader, name);
            finish.invoke(null, loader, new ConcurrentHashMap<String, byte[]>());
            require(index.get(loader) == null, "production index remains strongly rooted");
            for (String name : names) compare(vanilla, loader, name);
            compare(vanilla, loader, "gc112/missing-resource.txt");
            System.out.println("productionJars=" + jars.size());
        }
    }
    public static void main(String[] args) throws Exception {
        type = Class.forName("top.outlands.foundation.boot.ActualClassLoader");
        index = type.getDeclaredField("gc112$jarResourceIndex"); index.setAccessible(true);
        finish = type.getMethod("gc112$finishFileClassBytes", ClassLoader.class, ConcurrentMap.class);
        WeakReference<Object> retired = synthetic(Paths.get(args[1]));
        for (int i = 0; i < 12 && retired.get() != null; i++) {
            System.gc(); Thread.sleep(25);
        }
        require(retired.get() == null, "retired index graph not collectible");
        // Also close after collection and add a URL with no retired referent.
        try (URLClassLoader loader = actual(new URL[0])) {
            finish.invoke(null, loader, null);
            System.gc();
            type.getMethod("addURL", URL.class).invoke(loader, Paths.get(args[1]).toUri().toURL());
            require(index.get(loader) == null, "addURL rebuilt the startup index");
        }
        realResources(Paths.get(args[0]));
        System.out.println("PASS comparisons=" + comparisons + " retiredIndexCollected=true FileClassBytesPreserved=true");
    }
}
