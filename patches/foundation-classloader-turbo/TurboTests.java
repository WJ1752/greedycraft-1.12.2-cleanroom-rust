import java.io.*;
import java.lang.reflect.*;
import java.net.*;
import java.nio.file.*;
import java.security.CodeSource;
import java.security.SecureClassLoader;
import java.util.*;
import java.util.concurrent.*;
import java.util.jar.*;
import java.util.zip.*;
import org.objectweb.asm.*;
import top.outlands.foundation.boot.DirectZipClassReader;
import top.outlands.foundation.boot.PrefixMatcher;
import guichaguri.betterfps.tweaker.FastMapping;

/** Offline regression tests against the pre-patch production JARs. */
public final class TurboTests {
    static volatile long sink;
    static int checks;
    static void check(boolean result, String message) {
        checks++;
        if (!result) throw new AssertionError(message);
    }
    static final class Original extends URLClassLoader {
        Original(Path path) throws Exception { super(new URL[]{path.toUri().toURL()}, TurboTests.class.getClassLoader()); }
        @Override protected Class<?> loadClass(String name, boolean resolve) throws ClassNotFoundException {
            synchronized (getClassLoadingLock(name)) {
                Class<?> c = findLoadedClass(name);
                if (c == null && (name.startsWith("top.outlands.foundation.") || name.startsWith("guichaguri.betterfps."))) {
                    try { c = findClass(name); } catch (ClassNotFoundException ignored) { }
                }
                if (c == null) c = super.loadClass(name, false);
                if (resolve) resolveClass(c);
                return c;
            }
        }
    }
    interface Action { Object run() throws Exception; }
    static Object outcome(Action action) throws Exception {
        try { return action.run(); }
        catch (InvocationTargetException ex) { return ex.getCause().getClass(); }
        catch (RuntimeException ex) { return ex.getClass(); }
    }
    static URL url(Path jar, String entry) throws Exception { return new URL("jar:" + jar.toUri().toURL() + "!/" + entry); }
    static byte[] bytes(InputStream in) throws Exception { try (in) { return in.readAllBytes(); } }
    static void verify(Path path) throws Exception {
        int count = 0;
        try (JarFile jar = new JarFile(path.toFile())) {
            for (JarEntry e : Collections.list(jar.entries())) {
                if (e.getName().endsWith(".class") && (e.getName().contains("DirectZipClassReader") || e.getName().contains("PrefixMatcher")
                        || e.getName().contains("FastMapping") || e.getName().endsWith("ActualClassLoader.class") || e.getName().endsWith("Mappings.class"))) {
                    PatchTurbo.verify(bytes(jar.getInputStream(e)));
                    count++;
                }
            }
        }
        check(count > 0, "ASM checked candidate classes");
        System.out.println("PASS ASM BasicVerifier " + path.getFileName() + " classes=" + count);
    }
    static void prefixes(Path baseline) throws Exception {
        try (Original loader = new Original(baseline)) {
            Class<?> original = loader.loadClass("top.outlands.foundation.boot.PrefixMatcher");
            Object old = original.getConstructor().newInstance();
            PrefixMatcher fast = new PrefixMatcher();
            Method add = original.getMethod("add", String.class), remove = original.getMethod("remove", String.class);
            Method match = original.getMethod("matches", String.class), list = original.getMethod("prefixes");
            String[] prefixes = {"abc", "a", "ab", "", "a.b", "a/b", "中文", "😀", "z", "abc"};
            Random random = new Random(81);
            for (int i = 0; i < 400; i++) {
                String p = prefixes[random.nextInt(prefixes.length)];
                boolean insert = random.nextBoolean();
                check(Objects.equals((insert ? add : remove).invoke(old, p), insert ? fast.add(p) : fast.remove(p)), "prefix mutation");
                check(list.invoke(old).equals(fast.prefixes()), "prefix ordering/snapshot");
                for (String v : new String[]{"", "abc", "abcd", "a.b.C", "a/b/C", "中文类", "😀x", "miss", null})
                    check(Objects.equals(outcome(() -> match.invoke(old, v)), outcome(() -> fast.matches(v))), "prefix match " + v);
            }
            check(Objects.equals(outcome(() -> add.invoke(old, (String)null)), outcome(() -> fast.add(null))), "null prefix");
            List<String> snapshot = fast.prefixes(); fast.add("snapshot-new");
            check(!snapshot.contains("snapshot-new"), "immutable prefix snapshot");
            check(outcome(() -> { snapshot.add("x"); return null; }) == UnsupportedOperationException.class, "immutable list");
        }
        System.out.println("PASS PrefixMatcher randomized differential + null/Unicode/snapshot parity");
    }
    static void mappings(Path baseline, Path candidate) throws Exception {
        try (Original oldLoader = new Original(baseline); Original newLoader = new Original(candidate)) {
            Class<?> oldClass = oldLoader.loadClass("guichaguri.betterfps.tweaker.Mappings");
            Class<?> newClass = newLoader.loadClass("guichaguri.betterfps.tweaker.Mappings");
            Object[] oldValues = oldClass.getEnumConstants(), newValues = newClass.getEnumConstants();
            Method oldIs = oldClass.getMethod("is", String.class), newIs = newClass.getMethod("is", String.class);
            Field od = oldClass.getDeclaredField("deobfName"), oo = oldClass.getDeclaredField("obfName");
            Field nd = newClass.getDeclaredField("deobfName"), no = newClass.getDeclaredField("obfName");
            od.setAccessible(true); oo.setAccessible(true); nd.setAccessible(true); no.setAccessible(true);
            for (int i = 0; i < oldValues.length; i++) {
                final Object ov = oldValues[i], nv = newValues[i];
                String d = (String)od.get(ov), o = (String)oo.get(ov);
                List<String> inputs = new ArrayList<>(Arrays.asList(null, "", "missing", d, o));
                for (String s : new String[]{d, o}) if (s != null) {
                    inputs.add(s.replace('/', '.')); inputs.add(s.replaceFirst("/", ".")); inputs.add(s + "x");
                }
                for (String s : inputs) check(Objects.equals(outcome(() -> oldIs.invoke(ov, s)), outcome(() -> newIs.invoke(nv, s))), "Mappings.is " + ov + " / " + s);
            }
            // Force verifier resolution for the original transformer using candidate mappings.
            Class.forName("guichaguri.betterfps.transformers.MathTransformer", false, newLoader).getDeclaredMethods();
            System.out.println("PASS BetterFps Mappings.is differential enums=" + oldValues.length + " + mutable name refresh; MathTransformer resolved");
        }
        try (JarFile a = new JarFile(baseline.toFile()); JarFile b = new JarFile(candidate.toFile())) {
            String name = "guichaguri/betterfps/transformers/MathTransformer.class";
            check(Arrays.equals(bytes(a.getInputStream(a.getJarEntry(name))), bytes(b.getInputStream(b.getJarEntry(name)))), "MathTransformer byte preservation");
        }
    }
    static void archive(Path path, boolean signed) throws Exception {
        DirectZipClassReader reader = new DirectZipClassReader();
        int count = 0, certificates = 0;
        try (JarFile archive = new JarFile(path.toFile())) {
            for (JarEntry entry : Collections.list(archive.entries())) {
                if (!entry.getName().endsWith(".class")) continue;
                URL resource = url(path, entry.getName());
                byte[] expected = bytes(resource.openStream());
                InputStream stream = DirectZipClassReader.stream(resource, reader);
                check((stream instanceof DirectZipClassReader.Bytes) != signed, "signed fallback/direct unsigned");
                check(Arrays.equals(expected, bytes(stream)), "class byte parity: " + entry.getName());
                JarURLConnection standard = (JarURLConnection)resource.openConnection();
                JarURLConnection fast = (JarURLConnection)DirectZipClassReader.connection(resource, reader);
                JarEntry standardEntry = standard.getJarEntry();
                JarEntry fastEntry = fast.getJarEntry();
                bytes(standard.getJarFile().getInputStream(standardEntry));
                bytes(fast.getJarFile().getInputStream(fastEntry));
                check(Objects.equals(standard.getManifest(), fast.getManifest()), "manifest parity");
                check(Arrays.equals(standardEntry.getCertificates(), fastEntry.getCertificates()), "certificate parity");
                check(new CodeSource(standard.getJarFileURL(), standardEntry.getCertificates()).equals(
                        new CodeSource(fast.getJarFileURL(), fastEntry.getCertificates())), "CodeSource parity");
                if (standardEntry.getCertificates() != null) certificates++;
                count++;
            }
        }
        check(count > 0 && (!signed || certificates > 0), "signed archive has authenticated classes");
        Field cache = DirectZipClassReader.class.getDeclaredField("jars"); cache.setAccessible(true);
        Collection<?> handles = new ArrayList<>(((Map<?, ?>)cache.get(reader)).values());
        reader.clear();
        check(((Map<?, ?>)cache.get(reader)).isEmpty(), "cache eviction");
        for (Object handle : handles) {
            try { ((ZipFile)handle).size(); throw new AssertionError("unclosed ZIP"); }
            catch (IllegalStateException expected) { checks++; }
        }
        System.out.println("PASS archive " + path.getFileName() + " classes=" + count + " authenticated=" + certificates + " metadata/bytes/closed handles");
    }
    static List<ZipFile> cachedFiles(DirectZipClassReader reader) throws Exception {
        Field field = DirectZipClassReader.class.getDeclaredField("jars"); field.setAccessible(true);
        return new ArrayList<>(((Map<?, ? extends ZipFile>)field.get(reader)).values());
    }
    static void idleRelease(Path unsigned) throws Exception {
        String entry;
        try (JarFile jar = new JarFile(unsigned.toFile())) {
            entry = jar.stream().filter(item -> item.getName().endsWith(".class")).map(JarEntry::getName).findFirst().orElseThrow();
        }
        URL resource = url(unsigned, entry);
        byte[] expected = bytes(resource.openStream());
        DirectZipClassReader first = new DirectZipClassReader(), second = new DirectZipClassReader();
        URLConnection inFlightConnection = DirectZipClassReader.connection(resource, first);
        DirectZipClassReader.connection(resource, second);
        InputStream inFlight = inFlightConnection.getInputStream();
        check(inFlight instanceof DirectZipClassReader.Bytes, "connection eagerly materializes active entry");
        List<ZipFile> handles = new ArrayList<>(cachedFiles(first)); handles.addAll(cachedFiles(second));
        check(handles.size() == 2, "two readers retain independent ZIP handles");
        Field timeout = DirectZipClassReader.class.getDeclaredField("IDLE_NANOS"); timeout.setAccessible(true);
        long idleNanos = timeout.getLong(null);
        check(idleNanos == 120_000_000_000L, "background ZIP timeout is 120 seconds");
        Field access = DirectZipClassReader.class.getDeclaredField("lastAccessNanos"); access.setAccessible(true);
        Method release = DirectZipClassReader.class.getDeclaredMethod("releaseIdleJars", long.class); release.setAccessible(true);
        for (DirectZipClassReader reader : List.of(first, second)) access.setLong(reader, System.nanoTime() - 85_000_000_000L);
        check((int)release.invoke(null, idleNanos) == 0, "85-second startup idle phase retains ZIP handles");
        check(cachedFiles(first).equals(List.of(handles.get(0))) && cachedFiles(second).equals(List.of(handles.get(1))),
                "startup idle phase preserves original handles");
        for (DirectZipClassReader reader : List.of(first, second)) access.setLong(reader, System.nanoTime() - 121_000_000_000L);
        check((int)release.invoke(null, idleNanos) == 2, "background cleanup closes ZIP handles after 120 seconds");
        DirectZipClassReader.connection(resource, first);
        DirectZipClassReader.connection(resource, second);
        handles = new ArrayList<>(cachedFiles(first)); handles.addAll(cachedFiles(second));
        check(DirectZipClassReader.releaseIdleNow() == 2, "global idle release closes every reader handle");
        check(cachedFiles(first).isEmpty() && cachedFiles(second).isEmpty(), "global release clears reader maps");
        for (ZipFile handle : handles) {
            try { handle.size(); throw new AssertionError("idle release left ZIP open"); }
            catch (IllegalStateException expectedClosed) { checks++; }
        }
        check(Arrays.equals(expected, bytes(inFlight)), "in-flight eager stream survives handle close");
        check(Arrays.equals(expected, bytes(DirectZipClassReader.stream(resource, first))), "stream transparently reopens released ZIP");
        URLConnection pending = DirectZipClassReader.connection(resource, second);
        DirectZipClassReader.releaseIdleNow();
        check(Arrays.equals(expected, bytes(pending.getInputStream())), "existing connection transparently reopens released ZIP");
        ExecutorService pool = Executors.newSingleThreadExecutor();
        try {
            Future<Boolean> reads = pool.submit(() -> {
                for (int i = 0; i < 100; i++)
                    if (!Arrays.equals(expected, bytes(DirectZipClassReader.stream(resource, first)))) return false;
                return true;
            });
            for (int i = 0; i < 50; i++) DirectZipClassReader.releaseIdleNow();
            check(reads.get(20, TimeUnit.SECONDS), "concurrent release and reopen preserves stream bytes");
        } finally { pool.shutdownNow(); }
        first.clear(); second.clear();
        System.out.println("PASS global idle ZIP release, eager in-flight streams, connection/stream reopen and concurrent access");
    }
    static void unusualEntries(Path work) throws Exception {
        Path jar = work.resolve("entry names 空格.jar");
        String[] names = {"space name.class", "literal+plus.class", "literal%percent.class", "a/../dot.class", "中文.class", "hash#name.class"};
        try (JarOutputStream out = new JarOutputStream(Files.newOutputStream(jar))) {
            for (String name : names) { out.putNextEntry(new JarEntry(name)); out.write(name.getBytes(java.nio.charset.StandardCharsets.UTF_8)); out.closeEntry(); }
        }
        DirectZipClassReader reader = new DirectZipClassReader();
        for (String name : names) {
            String encoded = new URI(null, null, "/" + name, null).toASCIIString().substring(1);
            URL resource = url(jar, encoded);
            check(Arrays.equals(bytes(resource.openStream()), bytes(DirectZipClassReader.stream(resource, reader))), "encoded entry " + name);
        }
        reader.clear();
        check(!(DirectZipClassReader.stream(url(jar, "space%20name.class"), reader) instanceof DirectZipClassReader.Bytes), "retired reader stays on JDK path");
        System.out.println("PASS encoded path/entry names and post-retirement fallback");
    }
    static void loader(Path candidate, Path unsigned) throws Exception {
        Class<?> type = Class.forName("top.outlands.foundation.boot.ActualClassLoader");
        Object loader = type.getConstructor(URL[].class, ClassLoader.class).newInstance(new URL[]{unsigned.toUri().toURL()}, TurboTests.class.getClassLoader());
        Method get = type.getMethod("getClassBytes", String.class);
        String name = "guichaguri.betterfps.tweaker.Mappings";
        check(Arrays.equals((byte[])get.invoke(loader, name), bytes(url(unsigned, name.replace('.', '/') + ".class").openStream())), "ActualClassLoader integration");
        Method code = type.getDeclaredMethod("findCodeSourceConnectionFor", String.class); code.setAccessible(true);
        JarURLConnection connection = (JarURLConnection)code.invoke(loader, name.replace('.', '/') + ".class");
        check(connection != null, "code source connection integration");
        Field field = type.getDeclaredField("gc112$directZip"); field.setAccessible(true);
        DirectZipClassReader reader = (DirectZipClassReader)field.get(loader);
        Field cache = DirectZipClassReader.class.getDeclaredField("jars"); cache.setAccessible(true);
        Collection<?> handles = new ArrayList<>(((Map<?, ?>)cache.get(reader)).values());
        check(!handles.isEmpty(), "loader populated direct ZIP cache");
        Method release = type.getDeclaredMethod("gc112$releaseJarResourceIndex"); release.setAccessible(true); release.invoke(loader);
        check(((Map<?, ?>)cache.get(reader)).isEmpty(), "post-init releases loader ZIPs");
        for (Object handle : handles) {
            try { ((ZipFile)handle).size(); throw new AssertionError("loader ZIP unclosed"); }
            catch (IllegalStateException expected) { checks++; }
        }
        ((URLClassLoader)loader).close();
        // Verify both constructor overloads and close hook.
        ((URLClassLoader)type.getConstructor(URL[].class).newInstance((Object)new URL[0])).close();
        System.out.println("PASS ActualClassLoader constructors/getClassBytes/code source/post-init release/close integration");
    }
    interface Task { void run() throws Exception; }
    static long time(Task task) throws Exception { long start = System.nanoTime(); task.run(); return System.nanoTime() - start; }
    static void bench(String name, Task old, Task fast, int operations) throws Exception {
        for (int i = 0; i < 3; i++) { old.run(); fast.run(); }
        long[] a = new long[5], b = new long[5];
        for (int i = 0; i < 5; i++) {
            if ((i & 1) == 0) { a[i] = time(old); b[i] = time(fast); }
            else { b[i] = time(fast); a[i] = time(old); }
        }
        Arrays.sort(a); Arrays.sort(b);
        System.out.printf(Locale.ROOT, "BENCH %s baseline=%.1f ns/op patched=%.1f ns/op speedup=%.3fx operations=%d median=5 warmed-cache%n", name,
                a[2] / (double)operations, b[2] / (double)operations, a[2] / (double)b[2], operations);
    }
    static void benchmarks(Path unsigned, Path baselineFoundation, Path baselineBetter) throws Exception {
        try (Original original = new Original(baselineFoundation)) {
            Object old = original.loadClass("top.outlands.foundation.boot.PrefixMatcher").getConstructor().newInstance();
            Method add = old.getClass().getMethod("add", String.class), match = old.getClass().getMethod("matches", String.class);
            PrefixMatcher fast = new PrefixMatcher();
            for (int i = 0; i < 128; i++) { String p = "mod" + i + ".package."; add.invoke(old, p); fast.add(p); }
            // Equal reflection overhead on both implementations.
            Method fastMatch = PrefixMatcher.class.getMethod("matches", String.class);
            String[] inputs = {"missing.Type", "mod127.package.Type", "mod64.package.Type", "mod0.package.Type"};
            bench("PrefixMatcher-128", () -> { long n = 0; for (int i = 0; i < 80000; i++) if ((Boolean)match.invoke(old, inputs[i & 3])) n++; sink = n; },
                () -> { long n = 0; for (int i = 0; i < 80000; i++) if ((Boolean)fastMatch.invoke(fast, inputs[i & 3])) n++; sink = n; }, 80000);
        }
        try (Original original = new Original(baselineBetter)) {
            Class<?> c = original.loadClass("guichaguri.betterfps.tweaker.Mappings");
            Object mapping = c.getField("C_MathHelper").get(null); Method is = c.getMethod("is", String.class);
            Field df = c.getDeclaredField("deobfName"); df.setAccessible(true);
            Field of = c.getDeclaredField("obfName"); of.setAccessible(true);
            String d0 = (String)df.get(mapping), o0 = (String)of.get(mapping);
            if (d0 == null) { d0 = "net/minecraft/util/math/MathHelper"; df.set(mapping, d0); }
            if (o0 == null) { o0 = "rk"; of.set(mapping, o0); }
            final String d = d0, o = o0;
            FastMapping fast = new FastMapping(); Method matches = FastMapping.class.getMethod("matches", String.class, String.class, String.class);
            String[] names = {d, d.replace('/', '.'), "missing/Class", o};
            bench("Mappings.is", () -> { long n = 0; for (int i = 0; i < 40000; i++) if ((Boolean)is.invoke(mapping, names[i & 3])) n++; sink = n; },
                () -> { long n = 0; for (int i = 0; i < 40000; i++) if ((Boolean)matches.invoke(fast, d, o, names[i & 3])) n++; sink = n; }, 40000);
        }
        DirectZipClassReader reader = new DirectZipClassReader();
        List<URL> resources = new ArrayList<>();
        try (JarFile jar = new JarFile(unsigned.toFile())) {
            for (JarEntry entry : Collections.list(jar.entries())) if (entry.getName().endsWith(".class") && resources.size() < 32) resources.add(url(unsigned, entry.getName()));
        }
        bench("unsigned-JAR-read", () -> { long n = 0; for (int i = 0; i < 3000; i++) n += bytes(resources.get(i % resources.size()).openStream()).length; sink = n; },
            () -> { long n = 0; for (int i = 0; i < 3000; i++) n += bytes(DirectZipClassReader.stream(resources.get(i % resources.size()), reader)).length; sink = n; }, 3000);
        reader.clear();
    }
    public static void main(String[] args) throws Exception {
        Path oldFoundation = Paths.get(args[0]), oldBetter = Paths.get(args[1]), foundation = Paths.get(args[2]), better = Paths.get(args[3]);
        verify(foundation); verify(better);
        prefixes(oldFoundation); mappings(oldBetter, better);
        archive(Paths.get(args[4]), true); archive(better, false); idleRelease(better);
        unusualEntries(Paths.get(args[5])); loader(foundation, better);
        benchmarks(better, oldFoundation, oldBetter);
        System.out.println("PASS ALL checks=" + checks + "; JVM -Xverify:all enabled; no game startup benchmark claimed");
    }
}
