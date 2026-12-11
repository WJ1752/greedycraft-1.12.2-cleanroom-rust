import java.io.*;
import java.lang.reflect.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.jar.*;
import top.outlands.foundation.boot.ActualClassLoader;
import top.outlands.foundation.boot.JarResourceIndex;

/** JDK oracle differential verifier. No MC initialization or launch. */
public final class IndexVerifier {
    static long comparisons, enumerated, manifests, byteComparisons;
    static long equivalentSignatureFailures;
    static final Set<String> signatureFailureUrls = new LinkedHashSet<>();
    static volatile long sink;
    static final Map<String, Object> metrics = new LinkedHashMap<>();

    static final class Vanilla extends URLClassLoader {
        Vanilla(URL... urls) { super(urls, null); }
        @Override public void addURL(URL url) { super.addURL(url); }
    }

    static void require(boolean ok, String message) { if (!ok) throw new AssertionError(message); }
    static String external(URL url) { return url == null ? null : url.toExternalForm(); }
    static void same(Object expected, Object actual, String context) {
        require(Objects.equals(expected, actual), context + "\nexpected: " + expected + "\nactual: " + actual);
    }

    static final class Content {
        byte[] bytes;
        Manifest manifest;
        String jarUrl, jarFile, entry, realEntry, failure;
    }

    static Content content(URL url) throws Exception {
        Content result = new Content();
        JarFile jar = null;
        try {
            URLConnection connection = url.openConnection();
            connection.setUseCaches(false);
            if (connection instanceof JarURLConnection) {
                JarURLConnection jc = (JarURLConnection) connection;
                result.jarUrl = external(jc.getJarFileURL());
                jar = jc.getJarFile();
                result.jarFile = jar.getName();
                result.manifest = jar.getManifest();
                JarEntry entry = jc.getJarEntry();
                if (entry != null) { result.entry = entry.getName(); result.realEntry = entry.getRealName(); }
            }
            try (InputStream stream = connection.getInputStream()) { result.bytes = stream.readAllBytes(); }
        } catch (IOException e) {
            // Deliberately malformed synthetic entries can produce a resource
            // URL which the JDK cannot open. Compare the failure as well.
            result.failure = e.getClass().getName() + ":" + e.getMessage();
        } catch (SecurityException e) {
            result.failure = e.getClass().getName() + ":" + e.getMessage();
            // Some already patched production mods retain stale signatures.
            // Preserve/compare the original URL read failure AND compare raw
            // ZIP bytes without changing production signature verification.
            JarURLConnection jc = (JarURLConnection) url.openConnection();
            try (java.util.zip.ZipFile zip = new java.util.zip.ZipFile(Paths.get(jc.getJarFileURL().toURI()).toFile());
                    InputStream stream = zip.getInputStream(zip.getEntry(jc.getEntryName()))) {
                result.bytes = stream.readAllBytes();
            }
        } finally { if (jar != null) jar.close(); }
        return result;
    }

    static void sameContent(URL expected, URL actual, String name) throws Exception {
        if (expected == null) return;
        Content left = content(expected), right = content(actual);
        same(left.failure, right.failure, name + " open outcome");
        require(Arrays.equals(left.bytes, right.bytes), name + " bytes");
        if (left.bytes != null) byteComparisons++;
        if (left.failure != null && left.failure.startsWith("java.lang.SecurityException:")) {
            equivalentSignatureFailures++;
            signatureFailureUrls.add(external(expected));
        }
        same(left.manifest, right.manifest, name + " manifest");
        same(left.jarUrl, right.jarUrl, name + " JarURLConnection origin");
        same(left.jarFile, right.jarFile, name + " JarFile path");
        same(left.entry, right.entry, name + " JarEntry name");
        same(left.realEntry, right.realEntry, name + " JarEntry real name");
        if (left.jarUrl != null) {
            require("jar".equals(actual.getProtocol()) && actual.getFile().startsWith("file:"), "FileClassBytes origin contract");
            manifests++;
        }
    }

    static void compare(URLClassLoader expected, URLClassLoader actual, String name) throws Exception {
        URL first = expected.findResource(name), indexed = actual.findResource(name);
        same(external(first), external(indexed), "findResource(" + name + ")");
        sameContent(first, indexed, name);
        Enumeration<URL> left = expected.findResources(name), right = actual.findResources(name);
        int count = 0;
        while (left.hasMoreElements()) {
            require(right.hasMoreElements(), "short findResources " + name);
            URL l = left.nextElement(), r = right.nextElement();
            same(external(l), external(r), "findResources(" + name + ") element " + count);
            sameContent(l, r, name);
            count++;
        }
        require(!right.hasMoreElements(), "long findResources " + name);
        enumerated += count;
        comparisons++;
    }

    static JarResourceIndex index(ActualClassLoader loader) throws Exception {
        Field field = ActualClassLoader.class.getDeclaredField("gc112$jarResourceIndex");
        field.setAccessible(true);
        return (JarResourceIndex) field.get(loader);
    }

    static URL url(Path path) throws Exception { return path.toUri().toURL(); }
    static byte[] text(String value) { return value.getBytes(StandardCharsets.UTF_8); }
    static List<String> urls(Enumeration<URL> values) { return Collections.list(values).stream().map(IndexVerifier::external).toList(); }

    static Manifest manifest(String classPath, boolean mr) {
        Manifest mf = new Manifest();
        mf.getMainAttributes().put(Attributes.Name.MANIFEST_VERSION, "1.0");
        if (classPath != null) mf.getMainAttributes().put(Attributes.Name.CLASS_PATH, classPath);
        if (mr) mf.getMainAttributes().putValue("Multi-Release", "true");
        return mf;
    }

    static Path jar(Path path, Manifest manifest, Map<String, byte[]> resources) throws Exception {
        Files.createDirectories(path.getParent());
        try (JarOutputStream out = new JarOutputStream(Files.newOutputStream(path), manifest)) {
            for (Map.Entry<String, byte[]> resource : new TreeMap<>(resources).entrySet()) {
                JarEntry entry = new JarEntry(resource.getKey()); entry.setTime(315532800000L);
                out.putNextEntry(entry); out.write(resource.getValue()); out.closeEntry();
            }
        }
        return path;
    }

    static void pair(URL[] urls, List<String> names) throws Exception {
        try (Vanilla vanilla = new Vanilla(urls); ActualClassLoader actual = new ActualClassLoader(urls)) {
            for (String name : names) compare(vanilla, actual, name);
        }
    }

    static void synthetics(Path work) throws Exception {
        Path base = work.resolve("synthetic/中文 空格 # % +;!目录"); Files.createDirectories(base);
        List<String> strange = Arrays.asList("simple.txt", "/simple.txt", "leading.txt", "/leading.txt", "//leading.txt",
                "", "/", "folder", "folder/", "folder/value.txt", "folder//value.txt", "double//value.txt",
                "中文/资源 空格#%?.txt", "punct/a b#%?+;=[]{}^\u0060\"<>|.txt", "missing#%?.txt",
                "META-INF/MANIFEST.MF", "META-INF/INDEX.LIST", "dot/../value.txt", "value.txt");
        Map<String, byte[]> resources = new LinkedHashMap<>();
        for (String name : strange) if (!name.isEmpty() && !name.equals("/") && !name.startsWith("META-INF/") && !name.startsWith("missing"))
            resources.put(name, text("entry=" + name));
        resources.put("META-INF/INDEX.LIST", text("JarIndex-Version: 1.0\n\nabsent.jar\nfolder\n"));
        resources.put("folder/", new byte[0]);
        Path weird = jar(base.resolve("主 # % +;!.jar"), manifest(null, false), resources);
        pair(new URL[]{url(weird)}, strange);

        Map<String, byte[]> mr = new LinkedHashMap<>();
        mr.put("mr/Type.class", text("base"));
        for (int version : new int[]{9, 21, 25, 26}) mr.put("META-INF/versions/" + version + "/mr/Type.class", text("v" + version));
        for (int version : new int[]{9, 25}) mr.put("META-INF/versions/" + version + "/only/Only.class", text("only" + version));
        mr.put("META-INF/versions/25/META-INF/secret.txt", text("never-overlay-meta-inf"));
        mr.put("META-INF/versions/25/dir/", new byte[0]);
        mr.put("META-INF/versions/25/dir/value.txt", text("versioned-only-directory"));
        Path versioned = jar(base.resolve("多版本.zip"), manifest(null, true), mr);
        List<String> mrNames = new ArrayList<>(mr.keySet());
        mrNames.addAll(Arrays.asList("mr/Type.class", "only/Only.class", "/mr/Type.class", "META-INF/secret.txt", "dir", "dir/", "dir/value.txt"));
        pair(new URL[]{url(versioned)}, mrNames);
        Path unversioned = jar(base.resolve("plain.jar"), manifest(null, false), mr);
        pair(new URL[]{url(unversioned)}, mrNames);

        Path a = base.resolve("a.jar"), b = base.resolve("b.jar"), c = base.resolve("c.jar"), d = base.resolve("d.jar"), late = base.resolve("late.jar");
        jar(a, manifest("b.jar missing.jar c.jar https://invalid.invalid/ignored.jar", false), Map.of("shared.txt", text("a")));
        jar(b, manifest("d.jar a.jar", false), Map.of("shared.txt", text("b"), "only-b.txt", text("b")));
        jar(c, manifest(null, false), Map.of("shared.txt", text("c")));
        jar(d, manifest("b.jar", false), Map.of("shared.txt", text("d")));
        jar(late, manifest(null, false), Map.of("shared.txt", text("late")));
        URL[] graph = {url(a), url(late), url(b), url(a)};
        pair(graph, Arrays.asList("shared.txt", "only-b.txt", "missing", "META-INF/MANIFEST.MF"));
        try (ActualClassLoader actual = new ActualClassLoader(graph)) {
            List<String> expected = new ArrayList<>();
            for (Path path : Arrays.asList(a, b, d, c, late)) expected.add("jar:" + url(path) + "!/shared.txt");
            same(expected, urls(actual.findResources("shared.txt")), "explicit depth-first manifest order");
        }
        Path directory = base.resolve("loose/中文 目录"); Files.createDirectories(directory);
        Files.write(directory.resolve("shared.txt"), text("directory"));
        Files.write(directory.resolve("only-directory.txt"), text("live"));
        pair(new URL[]{url(directory), url(a), url(late)}, Arrays.asList("shared.txt", "only-directory.txt", "missing", "/shared.txt"));
        pair(new URL[]{url(a), url(directory), url(late)}, Arrays.asList("shared.txt", "only-directory.txt", "missing"));
        try (Vanilla vanilla = new Vanilla(url(directory)); ActualClassLoader actual = new ActualClassLoader(new URL[]{url(directory)})) {
            compare(vanilla, actual, "created-later.txt");
            Files.write(directory.resolve("created-later.txt"), text("dynamic")); compare(vanilla, actual, "created-later.txt");
            Files.delete(directory.resolve("created-later.txt")); compare(vanilla, actual, "created-later.txt");
        }

        URL memory = new URL(null, "memory:/", new URLStreamHandler() {
            @Override protected URLConnection openConnection(URL location) {
                return new URLConnection(location) {
                    @Override public void connect() { }
                    @Override public InputStream getInputStream() throws IOException {
                        if (!location.getPath().equals("/shared.txt")) throw new FileNotFoundException(location.toString());
                        return new ByteArrayInputStream(text("memory-protocol"));
                    }
                };
            }
        });
        pair(new URL[]{url(weird), memory, url(late)}, Arrays.asList("shared.txt", "simple.txt", "absent"));
        pair(new URL[]{memory, url(late)}, Arrays.asList("shared.txt", "absent"));
        pair(new URL[]{new URL(url(late).toExternalForm() + "#fragment"), url(a)}, Arrays.asList("shared.txt", "missing"));
        FallbackRegression.protocolAliases();

        Path missing = base.resolve("appears.jar"); Files.deleteIfExists(missing);
        Path root = jar(base.resolve("appearance-root.jar"), manifest("appears.jar", false), Map.of("shared.txt", text("root")));
        try (Vanilla vanilla = new Vanilla(url(root), url(late)); ActualClassLoader actual = new ActualClassLoader(new URL[]{url(root), url(late)})) {
            Enumeration<URL> l = vanilla.findResources("shared.txt"), r = actual.findResources("shared.txt");
            same(external(l.nextElement()), external(r.nextElement()), "enumeration before appearance");
            jar(missing, manifest(null, false), Map.of("shared.txt", text("appeared"), "appeared.txt", text("yes")));
            same(urls(l), urls(r), "enumeration after appearance"); compare(vanilla, actual, "appeared.txt");
            require(index(actual).statistics().contains("delegate=true"), "missing appearance must delegate");
        }
        Files.delete(missing);
        try (Vanilla vanilla = new Vanilla(url(root), url(late)); ActualClassLoader actual = new ActualClassLoader(new URL[]{url(root), url(late)})) {
            compare(vanilla, actual, "absent");
            jar(missing, manifest(null, false), Map.of("appeared.txt", text("too late")));
            compare(vanilla, actual, "appeared.txt");
        }

        Path missingA = base.resolve("missing-A.jar"), missingB = base.resolve("missing-B.jar");
        Files.deleteIfExists(missingA); Files.deleteIfExists(missingB);
        Path middle = jar(base.resolve("middle.jar"), manifest(null, false), Map.of("checkpoint.txt", text("middle")));
        URL[] twoMissing = {url(missingA), url(middle), url(missingB), url(late)};
        try (Vanilla vanilla = new Vanilla(twoMissing); ActualClassLoader actual = new ActualClassLoader(twoMissing)) {
            // Stop BETWEEN the missing URLs; do not enumerate and exhaust B.
            same(external(vanilla.findResource("checkpoint.txt")), external(actual.findResource("checkpoint.txt")), "missing A consumed");
            jar(missingA, manifest(null, false), Map.of("new.txt", text("must remain discarded")));
            jar(missingB, manifest(null, false), Map.of("new.txt", text("B")));
            compare(vanilla, actual, "new.txt");
            require(actual.findResource("new.txt").toExternalForm().contains("missing-B.jar!/"), "fallback must not retry A");
        }
        missingReplay(base.resolve("missing-replay"));

        try (Vanilla vanilla = new Vanilla(); ActualClassLoader actual = new ActualClassLoader(new URL[0], null)) {
            same(0, actual.getURLs().length, "two-argument constructor");
            for (Path path : Arrays.asList(a, directory, late, a)) {
                vanilla.addURL(url(path)); actual.addURL(url(path));
                compare(vanilla, actual, "shared.txt"); compare(vanilla, actual, "only-directory.txt");
            }
            vanilla.addURL(null); actual.addURL(null);
            same(Arrays.stream(vanilla.getURLs()).map(IndexVerifier::external).toList(),
                    Arrays.stream(actual.getURLs()).map(IndexVerifier::external).toList(), "registered URLs");
            Enumeration<URL> l = vanilla.findResources("shared.txt"), r = actual.findResources("shared.txt");
            same(external(l.nextElement()), external(r.nextElement()), "lazy enumeration first");
            Path last = jar(base.resolve("last.jar"), manifest(null, false), Map.of("shared.txt", text("last")));
            vanilla.addURL(url(last)); actual.addURL(url(last));
            same(urls(l), urls(r), "lazy enumeration observes addURL");
        }

        Path byteJar = jar(base.resolve("classbytes.jar"), manifest(null, false), Map.of("test/Bytes.class", text("class-data")));
        try (ActualClassLoader actual = new ActualClassLoader(new URL[]{url(byteJar)})) {
            byte[] bytes = actual.getClassBytes("test.Bytes");
            require(Arrays.equals(text("class-data"), bytes), "getClassBytes source");
            ConcurrentHashMap<String, byte[]> cache = new ConcurrentHashMap<>();
            ActualClassLoader.gc112$finishFileClassBytes(actual, cache);
            require(cache.get("test.Bytes") == bytes && actual.getClassBytes("test.Bytes") == bytes, "FileClassBytes handoff/read");
            Method source = ActualClassLoader.class.getDeclaredMethod("findCodeSourceConnectionFor", String.class); source.setAccessible(true);
            JarURLConnection connection = (JarURLConnection) source.invoke(actual, "test/Bytes.class");
            same(external(url(byteJar)), external(connection.getJarFileURL()), "actual code source");
            require(connection.getJarFile().getManifest() != null, "actual code source manifest");
            // Existing getClassBytes uses JDK global JarFileFactory caching.
            connection.getJarFile().close();
        }
        concurrency(base);
        // Windows deletion detects leaked index-owned JAR handles.
        try (java.util.stream.Stream<Path> paths = Files.walk(base)) {
            for (Path path : paths.filter(Files::isRegularFile).toList()) Files.delete(path);
        }
        metrics.put("syntheticPassed", true);
        System.out.println("SYNTHETICS PASS runtimeVersion=" + JarFile.runtimeVersion()
                + " enableMultiRelease=" + System.getProperty("jdk.util.jar.enableMultiRelease", "default"));
    }

    static void missingReplay(Path base) throws Exception {
        Files.createDirectories(base);
        Path retired = base.resolve("retired-A.jar"), appeared = base.resolve("appeared-B.jar");
        Files.deleteIfExists(retired); Files.deleteIfExists(appeared);
        Path middle = jar(base.resolve("middle.jar"), manifest(null, false),
                Map.of("shared.txt", text("middle"), "checkpoint.txt", text("middle")));
        Path tail = jar(base.resolve("tail.jar"), manifest(null, false), Map.of("shared.txt", text("tail")));
        URL[] roots = {url(retired), url(middle), url(appeared), url(tail)};
        try (Vanilla vanilla = new Vanilla(roots); ActualClassLoader actual = new ActualClassLoader(roots)) {
            same(external(vanilla.findResource("checkpoint.txt")), external(actual.findResource("checkpoint.txt")),
                    "replay consumes the original missing A occurrence only");
            Enumeration<URL> left = vanilla.findResources("shared.txt"), right = actual.findResources("shared.txt");
            same(external(left.nextElement()), external(right.nextElement()), "replay enumeration before B appears");
            jar(retired, manifest(null, false), Map.of("shared.txt", text("A retried by B"), "retry-only.txt", text("A")));
            jar(appeared, manifest("retired-A.jar", false), Map.of("shared.txt", text("B"), "B-only.txt", text("B")));
            List<String> remaining = urls(left); same(remaining, urls(right), "B manifest retries A at a later occurrence");
            same(Arrays.asList("jar:" + url(appeared) + "!/shared.txt", "jar:" + url(retired) + "!/shared.txt",
                    "jar:" + url(tail) + "!/shared.txt"), remaining, "retired A must appear after B, never before middle");
            for (String name : Arrays.asList("shared.txt", "retry-only.txt", "B-only.txt", "absent", "META-INF/MANIFEST.MF"))
                compare(vanilla, actual, name);
            same("jar:" + url(retired) + "!/retry-only.txt", external(actual.findResource("retry-only.txt")),
                    "retired A is reachable through the new manifest occurrence");
            require(index(actual).statistics().contains("delegate=true"), "B appearance must use replay fallback");
        }

        Path early = jar(base.resolve("early.jar"), manifest(null, false), Map.of("shared.txt", text("early")));
        Path promoted = base.resolve("promoted-B.jar"); Files.deleteIfExists(promoted);
        Path spacer = jar(base.resolve("spacer.jar"), manifest(null, false), Map.of("shared.txt", text("spacer")));
        Path dependency = jar(base.resolve("later-dependency.jar"), manifest(null, false),
                Map.of("shared.txt", text("dependency"), "dependency-only.txt", text("dependency")));
        URL[] promotion = {url(early), url(promoted), url(spacer), url(dependency), url(tail)};
        try (Vanilla vanilla = new Vanilla(promotion); ActualClassLoader actual = new ActualClassLoader(promotion)) {
            Enumeration<URL> left = vanilla.findResources("shared.txt"), right = actual.findResources("shared.txt");
            same(external(left.nextElement()), external(right.nextElement()), "later-root replay enumeration before appearance");
            jar(promoted, manifest("later-dependency.jar", false), Map.of("shared.txt", text("B"), "promoted-only.txt", text("B")));
            List<String> remaining = urls(left); same(remaining, urls(right), "appeared B promotes an existing later root");
            same(Arrays.asList("jar:" + url(promoted) + "!/shared.txt", "jar:" + url(dependency) + "!/shared.txt",
                    "jar:" + url(spacer) + "!/shared.txt", "jar:" + url(tail) + "!/shared.txt"), remaining,
                    "manifest dependency must precede spacer and its old root must be deduplicated");
            for (String name : Arrays.asList("shared.txt", "dependency-only.txt", "promoted-only.txt", "absent", "META-INF/MANIFEST.MF"))
                compare(vanilla, actual, name);
            same(1, Collections.list(actual.findResources("dependency-only.txt")).size(), "promoted dependency appears once");
            require(index(actual).statistics().contains("delegate=true"), "promoted B appearance must use replay fallback");
        }
        metrics.put("missingReplayPassed", true); metrics.put("missingReplayCases", 2);
    }

    static void concurrency(Path base) throws Exception {
        List<Path> jars = new ArrayList<>();
        for (int i = 0; i < 24; i++) jars.add(jar(base.resolve("concurrent/" + i + ".jar"), manifest(null, false),
                Map.of("shared.txt", text("jar" + i), "concurrent/" + i + ".txt", text("unique" + i))));
        try (ActualClassLoader actual = new ActualClassLoader(new URL[0])) {
            ExecutorService pool = Executors.newFixedThreadPool(7);
            CountDownLatch start = new CountDownLatch(1);
            java.util.concurrent.atomic.AtomicInteger published = new java.util.concurrent.atomic.AtomicInteger(-1);
            List<Future<?>> results = new ArrayList<>();
            try {
                results.add(pool.submit((Callable<Void>) () -> {
                    start.await();
                    for (int i = 0; i < jars.size(); i++) { actual.addURL(url(jars.get(i))); published.set(i); }
                    return null;
                }));
                for (int reader = 0; reader < 6; reader++) results.add(pool.submit((Callable<Void>) () -> {
                    start.await();
                    for (int repeat = 0; repeat < 600; repeat++) {
                        int seen = published.get();
                        if (seen >= 0) {
                            require(actual.findResource("concurrent/" + seen + ".txt") != null, "published addURL visible");
                            require(actual.findResource("shared.txt").toExternalForm().contains("/0.jar!/"), "stable first URL");
                        }
                        List<String> all = urls(actual.findResources("shared.txt"));
                        for (int i = 0; i < all.size(); i++) require(all.get(i).contains("/" + i + ".jar!/"), "concurrent enumeration order");
                        require(actual.findResource("concurrent/absent.txt") == null, "concurrent miss");
                    }
                    return null;
                }));
                start.countDown();
                for (Future<?> result : results) result.get(45, TimeUnit.SECONDS);
            } finally {
                pool.shutdownNow(); require(pool.awaitTermination(10, TimeUnit.SECONDS), "worker cleanup");
            }
            URL[] roots = new URL[jars.size()]; for (int i = 0; i < roots.length; i++) roots[i] = url(jars.get(i));
            try (Vanilla vanilla = new Vanilla(roots)) {
                compare(vanilla, actual, "shared.txt");
                for (int i = 0; i < jars.size(); i++) compare(vanilla, actual, "concurrent/" + i + ".txt");
            }
            actual.close(); actual.addURL(url(jars.get(0)));
            require(actual.findResource("shared.txt") == null && !actual.findResources("shared.txt").hasMoreElements(), "closed loader");
        }
        metrics.put("concurrentReaders", 6); metrics.put("concurrentReaderIterations", 3600); metrics.put("concurrentAddedJars", 24);
    }

    static long indexBytes(Object object, Set<Object> seen) throws Exception {
        if (object == null || !seen.add(object)) return 0;
        Class<?> type = object.getClass();
        // Include retained arrays/strings/collection capacity and URLs. Exclude
        // private JDK URLClassLoader internals and shared native ZIP sources.
        if (object instanceof ClassLoader && !(object instanceof JarResourceIndex)) return 0;
        long size = MemoryAgent.instrumentation.getObjectSize(object);
        if (type.isArray()) {
            if (!type.getComponentType().isPrimitive()) for (Object value : (Object[]) object) size += indexBytes(value, seen);
        } else {
            Class<?> owner = type;
            while (owner != null && owner != Object.class && owner != URLClassLoader.class) {
                for (Field field : owner.getDeclaredFields()) {
                    if (Modifier.isStatic(field.getModifiers()) || field.getType().isPrimitive() || !field.trySetAccessible()) continue;
                    size += indexBytes(field.get(object), seen);
                }
                owner = owner.getSuperclass();
            }
        }
        return size;
    }

    static double bench(URLClassLoader loader, List<String> names, int rounds) {
        long checksum = 0, start = System.nanoTime();
        for (int round = 0; round < rounds; round++) for (String name : names) {
            URL found = loader.findResource(name); checksum += found == null ? 1 : found.getFile().length();
        }
        double millis = (System.nanoTime() - start) / 1_000_000.0; sink = checksum; return millis;
    }

    static void benchmark(String label, URLClassLoader vanilla, URLClassLoader actual, List<String> names) {
        // Equal warmup; alternate measurement order to reduce JIT/cache bias.
        bench(vanilla, names, 2); bench(actual, names, 2);
        double before = 0, after = 0;
        for (int batch = 0; batch < 4; batch++) {
            if ((batch & 1) == 0) { before += bench(vanilla, names, 1); after += bench(actual, names, 1); }
            else { after += bench(actual, names, 1); before += bench(vanilla, names, 1); }
        }
        metrics.put(label + "Operations", names.size() * 4); metrics.put(label + "VanillaMs", before);
        metrics.put(label + "IndexedMs", after); metrics.put(label + "Speedup", before / after);
        System.out.printf(Locale.ROOT, "BENCH %s operations=%d vanilla=%.3fms indexed=%.3fms speedup=%.2fx%n",
                label, names.size() * 4, before, after, before / after);
    }

    static void full(Path repo, Path work) throws Exception {
        List<Path> mods;
        try (java.util.stream.Stream<Path> paths = Files.list(repo.resolve("instance/game/mods"))) {
            mods = paths.filter(p -> p.getFileName().toString().endsWith(".jar")).sorted().toList();
        }
        require(mods.size() == 514, "expected 514 mods, found " + mods.size());
        List<Path> jars = new ArrayList<>(mods);
        for (String line : Files.readAllLines(repo.resolve("instance/classpath.txt"))) if (!line.trim().isEmpty())
            jars.add(repo.resolve("instance").resolve(line.replace('\\', '/')).normalize());
        require(jars.size() == 646, "expected 646 URLs, found " + jars.size());
        Set<String> allNames = new LinkedHashSet<>(), mandatory = new LinkedHashSet<>(), mrNames = new LinkedHashSet<>();
        long entries = 0;
        for (Path path : jars) try (JarFile jar = new JarFile(path.toFile(), true, JarFile.OPEN_READ, JarFile.runtimeVersion())) {
            List<String> names = jar.stream().map(JarEntry::getName).filter(n -> !n.endsWith("/")).toList();
            entries += jar.size(); allNames.addAll(names);
            for (boolean classes : new boolean[]{true, false}) {
                List<String> group = names.stream().filter(n -> n.endsWith(".class") == classes).toList();
                if (!group.isEmpty()) mandatory.add(group.get(group.size() / 2));
            }
            if (jar.isMultiRelease()) {
                jar.versionedStream().map(JarEntry::getName).filter(n -> !n.endsWith("/") && !n.startsWith("META-INF/"))
                        .limit(12).forEach(mrNames::add);
                names.stream().filter(n -> n.startsWith("META-INF/versions/")).limit(4).forEach(mrNames::add);
            }
        }
        mandatory.addAll(mrNames);
        List<String> shuffled = new ArrayList<>(allNames); Collections.shuffle(shuffled, new Random(0x112225L));
        Set<String> selected = new LinkedHashSet<>(mandatory);
        for (String name : shuffled) { if (selected.size() >= 6000) break; selected.add(name); }
        List<String> existing = new ArrayList<>(selected); Collections.shuffle(existing, new Random(112225));
        List<String> sameDirectoryMisses = new ArrayList<>(), newDirectoryMisses = new ArrayList<>();
        for (int i = 0; i < 3000; i++) {
            String source = existing.get(i % existing.size());
            sameDirectoryMisses.add(source.substring(0, source.lastIndexOf('/') + 1) + "__gc112_missing_" + i + ".class");
            newDirectoryMisses.add("__gc112_absent_directory_" + i + "/Absent.class");
        }
        URL[] roots = new URL[jars.size()]; for (int i = 0; i < roots.length; i++) roots[i] = url(jars.get(i));
        long start = System.nanoTime();
        try (Vanilla vanilla = new Vanilla(roots); ActualClassLoader actual = new ActualClassLoader(roots)) {
            metrics.put("indexBuildMs", (System.nanoTime() - start) / 1_000_000.0);
            String stats = index(actual).statistics(); require(stats.contains("delegate=false"), "real index must stay active: " + stats);
            metrics.put("indexStatistics", stats); System.out.println("INDEX " + stats);
            int checked = 0;
            for (String name : existing) {
                require(vanilla.findResource(name) != null, "sample must exist: " + name); compare(vanilla, actual, name);
                if (++checked % 1500 == 0) System.out.println("DIFFERENTIAL existing=" + checked);
            }
            for (List<String> misses : Arrays.asList(sameDirectoryMisses, newDirectoryMisses)) for (String name : misses) {
                require(vanilla.findResource(name) == null, "generated miss exists: " + name); compare(vanilla, actual, name);
            }
            for (String name : Arrays.asList("META-INF/MANIFEST.MF", "mcmod.info", "pack.mcmeta", "META-INF/INDEX.LIST")) {
                compare(vanilla, actual, name); metrics.put("duplicates:" + name, Collections.list(actual.findResources(name)).size());
            }
            for (String name : existing.subList(0, 100)) compare(vanilla, actual, "/" + name);
            metrics.put("realExistingNames", existing.size()); metrics.put("realMissingNames", 6000);
            metrics.put("realMrNames", mrNames.size()); metrics.put("realLeadingSlashNames", 100);
            metrics.put("productionModJars", mods.size()); metrics.put("classpathJars", jars.size() - mods.size());
            metrics.put("physicalJarEntries", entries);
            metrics.put("retainedIndexBytesExcludingJdkLoaders", indexBytes(index(actual), Collections.newSetFromMap(new IdentityHashMap<>())));
            System.out.println("MEMORY retainedIndexBytesExcludingJdkLoaders=" + metrics.get("retainedIndexBytesExcludingJdkLoaders"));
            benchmark("hits", vanilla, actual, existing);
            benchmark("sameDirectoryMisses", vanilla, actual, sameDirectoryMisses);
            benchmark("newDirectoryMisses", vanilla, actual, newDirectoryMisses);
            for (String label : Arrays.asList("hits", "sameDirectoryMisses", "newDirectoryMisses"))
                require((double) metrics.get(label + "Speedup") > 10, label + " below 10x target");
            require(index(actual).statistics().contains("delegate=false"), "unexpected real fallback");
        }
        FallbackRegression.run(work, roots, existing, sameDirectoryMisses, newDirectoryMisses);
    }

    static String json(Object value) {
        if (value instanceof Map<?, ?>) {
            List<String> items = new ArrayList<>();
            for (Map.Entry<?, ?> entry : ((Map<?, ?>) value).entrySet()) items.add(json(entry.getKey().toString()) + ":" + json(entry.getValue()));
            return "{" + String.join(",", items) + "}";
        }
        if (value instanceof Number || value instanceof Boolean) return value.toString();
        if (value instanceof Collection<?>) return "[" + String.join(",", ((Collection<?>) value).stream().map(IndexVerifier::json).toList()) + "]";
        return "\"" + value.toString().replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "\\n").replace("\r", "\\r") + "\"";
    }

    public static void main(String[] args) throws Exception {
        Path repo = Paths.get(args[0]).toAbsolutePath(), work = Paths.get(args[1]).toAbsolutePath();
        metrics.put("javaRuntime", System.getProperty("java.runtime.version")); metrics.put("jarRuntimeVersion", JarFile.runtimeVersion().toString());
        synthetics(work); if (args[2].equals("full")) full(repo, work);
        metrics.put("resourceNameComparisons", comparisons); metrics.put("enumeratedResourceComparisons", enumerated);
        metrics.put("byteComparisons", byteComparisons); metrics.put("jarManifestComparisons", manifests);
        metrics.put("equivalentSignatureFailureComparisons", equivalentSignatureFailures);
        metrics.put("signatureFailureUrls", signatureFailureUrls);
        metrics.put("mismatches", 0); metrics.put("passed", true);
        Files.writeString(Paths.get(args[3]), json(metrics) + "\n", StandardCharsets.UTF_8);
        System.out.println("PASS " + json(metrics));
    }
}
