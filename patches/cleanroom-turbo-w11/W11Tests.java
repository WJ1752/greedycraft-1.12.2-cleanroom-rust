import com.google.common.collect.SetMultimap;
import java.io.*;
import java.lang.reflect.*;
import java.net.*;
import java.nio.file.*;
import java.nio.file.attribute.FileTime;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import java.util.jar.*;
import java.util.zip.*;
import net.minecraftforge.common.crafting.CraftingJarIndex;
import net.minecraftforge.fml.common.*;
import net.minecraftforge.fml.common.discovery.*;
import org.objectweb.asm.*;
import org.objectweb.asm.tree.*;
import org.objectweb.asm.tree.analysis.*;

public final class W11Tests implements Opcodes {
    static int checks, discoveryChecks, indexChecks, verifiedMethods;
    static final String D = "net/minecraftforge/fml/common/discovery/";
    static final AtomicInteger running = new AtomicInteger(), peak = new AtomicInteger();
    static final Set<String> threads = ConcurrentHashMap.newKeySet();
    static void check(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
        checks++;
    }

    /** Real JarDiscoverer and parser; only the game lifecycle container is replaced. */
    public static final class OfflineMod extends DummyModContainer {
        final File source;
        public OfflineMod(String name, ModCandidate candidate, Map<String, Object> descriptor) {
            super(new ModMetadata());
            source = candidate.getModContainer();
            getMetadata().modId = String.valueOf(descriptor.get("modid"));
            getMetadata().name = name;
            getMetadata().version = "1";
        }
        @Override public File getSource() { return source; }
        @Override public void bindMetadata(MetadataCollection metadata) {}
    }

    static byte[] fixtureClass(int i, boolean mod) {
        ClassWriter writer = new ClassWriter(0);
        writer.visit(V1_8, ACC_PUBLIC, "fixture/p" + i + "/Example", null, "java/lang/Object", null);
        if (mod) {
            AnnotationVisitor annotation = writer.visitAnnotation("Lnet/minecraftforge/fml/common/Mod;", true);
            annotation.visit("modid", "fixture" + i);
            annotation.visitEnd();
        }
        AnnotationVisitor marker = writer.visitAnnotation("Lfixture/Marker;", true);
        marker.visit("value", i);
        marker.visitEnd();
        writer.visitEnd();
        return writer.toByteArray();
    }

    static void zip(Path path, String name, byte[] bytes) throws Exception {
        try (ZipOutputStream out = new ZipOutputStream(Files.newOutputStream(path))) {
            out.putNextEntry(new ZipEntry(name));
            out.write(bytes);
            out.closeEntry();
        }
    }

    static final class ProbeCandidate extends ModCandidate {
        final int id;
        final Throwable failure;
        ProbeCandidate(File file, int id, Throwable failure) {
            super(file, file, ContainerType.JAR);
            this.id = id; this.failure = failure;
        }
        @Override public List<ModContainer> explore(ASMDataTable table) {
            checkThread();
            if (failure instanceof Error) throw (Error) failure;
            if (failure instanceof RuntimeException) throw (RuntimeException) failure;
            return super.explore(table);
        }
    }

    static void checkThread() {
        Thread thread = Thread.currentThread();
        threads.add(thread.getName());
        if (thread.getName().startsWith("gc112-mod-discover-")) {
            if (!thread.isDaemon()) throw new AssertionError("non-daemon worker");
            int value = running.incrementAndGet();
            peak.accumulateAndGet(value, Math::max);
            try { Thread.sleep(8); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
            finally { running.decrementAndGet(); }
        }
    }

    static List<ModCandidate> candidates(List<Path> paths) {
        List<ModCandidate> result = new ArrayList<ModCandidate>();
        for (int i = 0; i < paths.size(); i++) {
            File file = paths.get(i).toFile();
            if (paths.size() == 40 && i == 38)
                result.add(new ProbeCandidate(file, i, new LoaderException("fixture failure")));
            else result.add(new ModCandidate(file, file, ContainerType.JAR, false, paths.size() == 40 && i % 5 == 1));
        }
        return result;
    }

    static List<String> modKeys(List<ModContainer> mods) {
        List<String> result = new ArrayList<String>();
        for (ModContainer mod : mods) result.add(mod.getModId() + "@" + mod.getSource());
        return result;
    }

    static Set<String> annotations(Collection<ASMDataTable.ASMData> data) {
        Set<String> result = new TreeSet<String>();
        for (ASMDataTable.ASMData value : data) result.add(value.getAnnotationName() + "|"
                + value.getClassName() + "|" + value.getObjectName() + "|"
                + canonical(value.getAnnotationInfo())
                + "|" + value.getCandidate().getModContainer());
        return result;
    }

    static String canonical(Object value) {
        if (value == null) return "null";
        if (value instanceof Map) {
            Map<String, String> sorted = new TreeMap<String, String>();
            for (Object item : ((Map<?, ?>) value).entrySet()) {
                Map.Entry<?, ?> entry = (Map.Entry<?, ?>) item;
                sorted.put(String.valueOf(entry.getKey()), canonical(entry.getValue()));
            }
            return sorted.toString();
        }
        if (value instanceof Iterable) {
            List<String> result = new ArrayList<String>();
            for (Object item : (Iterable<?>) value) result.add(canonical(item));
            return result.toString();
        }
        if (value.getClass().isArray()) {
            List<String> result = new ArrayList<String>();
            for (int i = 0; i < Array.getLength(value); i++) result.add(canonical(Array.get(value, i)));
            return result.toString();
        }
        if (value.getClass().getName().startsWith("net.minecraftforge.fml.common.discovery.asm.")) {
            Map<String, Object> result = new TreeMap<String, Object>();
            try {
                for (Field field : value.getClass().getDeclaredFields()) {
                    if (Modifier.isStatic(field.getModifiers())) continue;
                    field.setAccessible(true); result.put(field.getName(), field.get(value));
                }
            } catch (Exception error) { throw new AssertionError(error); }
            return canonical(result);
        }
        return String.valueOf(value);
    }

    static Set<String> candidateKeys(Set<ModCandidate> data) {
        Set<String> result = new TreeSet<String>();
        for (ModCandidate candidate : data) result.add(candidate.getModContainer().toString());
        return result;
    }

    static void compare(ASMDataTable before, ASMDataTable after, List<ModContainer> left,
            List<ModContainer> right, List<File> libsBefore, List<File> libsAfter, List<ModCandidate> scanned) throws Exception {
        check(modKeys(left).equals(modKeys(right)), "container order differs");
        check(libsBefore.equals(libsAfter), "non-mod library order differs");
        Field field = ASMDataTable.class.getDeclaredField("globalAnnotationData");
        field.setAccessible(true);
        SetMultimap<String, ASMDataTable.ASMData> all = (SetMultimap<String, ASMDataTable.ASMData>) field.get(before);
        SetMultimap<String, ASMDataTable.ASMData> other = (SetMultimap<String, ASMDataTable.ASMData>) field.get(after);
        Set<String> keys = new HashSet<String>(all.keySet()); keys.addAll(other.keySet());
        for (String key : keys) check(annotations(before.getAll(key)).equals(annotations(after.getAll(key))), "global annotations: " + key);
        for (ModCandidate candidate : scanned) for (String pack : candidate.getContainedPackages())
            check(candidateKeys(before.getCandidatesFor(pack)).equals(candidateKeys(after.getCandidatesFor(pack))), "package: " + pack);
        for (int i = 0; i < left.size(); i++) {
            SetMultimap<String, ASMDataTable.ASMData> a = before.getAnnotationsFor(left.get(i));
            SetMultimap<String, ASMDataTable.ASMData> b = after.getAnnotationsFor(right.get(i));
            check(a.keySet().equals(b.keySet()), "container annotation keys");
            for (String key : a.keySet()) check(annotations(a.get(key)).equals(annotations(b.get(key))), "container annotations");
        }
    }

    static ModDiscoverer discoverer(List<ModCandidate> candidates) {
        ModDiscoverer discoverer = new ModDiscoverer();
        for (ModCandidate candidate : candidates) discoverer.addCandidate(candidate);
        return discoverer;
    }

    static void discovery(Path work, Path original) throws Exception {
        int start = checks;
        List<Path> fixtures = new ArrayList<Path>();
        for (int i = 0; i < 40; i++) {
            Path path = work.resolve("fixture-" + i + ".jar");
            if (i == 39) Files.write(path, new byte[] {0, 1, 2});
            else zip(path, "fixture/p" + i + "/Example.class", fixtureClass(i, i % 5 > 1));
            fixtures.add(path);
        }
        // Run the original unmodified identifyMods bytecode in an isolated child loader.
        URLClassLoader baseline = new URLClassLoader(new URL[] {original.toUri().toURL()}, W11Tests.class.getClassLoader()) {
            @Override protected Class<?> loadClass(String name, boolean resolve) throws ClassNotFoundException {
                if (!name.equals("net.minecraftforge.fml.common.discovery.ModDiscoverer")) return super.loadClass(name, resolve);
                synchronized (getClassLoadingLock(name)) {
                    Class<?> type = findLoadedClass(name);
                    if (type == null) type = findClass(name);
                    if (resolve) resolveClass(type);
                    return type;
                }
            }
        };
        Class<?> type = baseline.loadClass("net.minecraftforge.fml.common.discovery.ModDiscoverer");
        Object old = type.getConstructor().newInstance();
        List<ModCandidate> sequential = candidates(fixtures);
        for (ModCandidate candidate : sequential) type.getMethod("addCandidate", ModCandidate.class).invoke(old, candidate);
        List<ModContainer> oldMods = (List<ModContainer>) type.getMethod("identifyMods").invoke(old);
        ASMDataTable oldTable = (ASMDataTable) type.getMethod("getASMTable").invoke(old);
        List<File> oldLibs = (List<File>) type.getMethod("getNonModLibs").invoke(old);
        ModDiscoverer parallel = discoverer(candidates(fixtures));
        List<ModContainer> newMods = parallel.identifyMods();
        check(!newMods.isEmpty() && !oldLibs.isEmpty(), "fixtures must exercise mods and non-mod libraries");
        compare(oldTable, parallel.getASMTable(), oldMods, newMods, oldLibs, parallel.getNonModLibs(), sequential);
        System.setProperty("gc112.disableParallelModDiscovery", "true");
        try {
            ModDiscoverer disabled = discoverer(candidates(fixtures));
            compare(oldTable, disabled.getASMTable(), oldMods, disabled.identifyMods(), oldLibs, disabled.getNonModLibs(), sequential);
        } finally { System.clearProperty("gc112.disableParallelModDiscovery"); }
        List<ModCandidate> small = candidates(fixtures.subList(0, 7));
        List<File> smallLibs = new ArrayList<File>();
        check(ParallelModDiscoverer.identifyMods(small, new ASMDataTable(), smallLibs).size() == 3, "small fallback");
        try { ParallelModDiscoverer.identifyMods(null, new ASMDataTable(), new ArrayList<File>());
            throw new AssertionError("null sequential semantics");
        } catch (NullPointerException expected) { checks++; }
        List<ModCandidate> probes = new ArrayList<ModCandidate>();
        for (int i = 0; i < 40; i++) probes.add(new ProbeCandidate(fixtures.get(i).toFile(), i, null));
        ParallelModDiscoverer.identifyMods(probes, new ASMDataTable(), new ArrayList<File>());
        check(peak.get() > 1 && threads.size() > 1, "workers did not overlap");
        for (Throwable failure : new Throwable[] {new IllegalStateException("sentinel"), new AssertionError("sentinel")}) {
            List<ModCandidate> bad = candidates(fixtures);
            bad.set(2, new ProbeCandidate(fixtures.get(2).toFile(), 2, failure));
            try { ParallelModDiscoverer.identifyMods(bad, new ASMDataTable(), new ArrayList<File>());
                throw new AssertionError("worker failure lost");
            } catch (Throwable actual) { check(actual == failure, "worker throwable identity lost"); }
        }
        Thread.currentThread().interrupt();
        try {
            ParallelModDiscoverer.identifyMods(probes, new ASMDataTable(), new ArrayList<File>());
            throw new AssertionError("interruption lost");
        } catch (LoaderException expected) { check(Thread.currentThread().isInterrupted(), "interrupt flag"); }
        finally { Thread.interrupted(); }
        baseline.close();
        discoveryChecks = checks - start;
        System.out.println("DISCOVERY 40 synthetic JARs, checks=" + discoveryChecks + ", peak_workers=" + peak.get());
    }

    static void verify(Path candidate, Path original) throws Exception {
        try (JarFile jar = new JarFile(candidate.toFile()); JarFile old = new JarFile(original.toFile())) {
            for (String name : new String[] {D + "ASMDataTable", D + "ModDiscoverer", D + "ParallelModDiscoverer",
                    "net/minecraftforge/common/crafting/CraftingJarIndex"}) {
                ClassNode node = new ClassNode();
                new ClassReader(jar.getInputStream(jar.getJarEntry(name + ".class"))).accept(node, 0);
                check(node.version == 52, "Java 8 version");
                for (MethodNode method : node.methods) {
                    new Analyzer<BasicValue>(new BasicVerifier()).analyze(node.name, method);
                    verifiedMethods++;
                }
                Class.forName(name.replace('/', '.'), true, W11Tests.class.getClassLoader()).getDeclaredMethods();
                check(true, "JVM verified");
                if (name.endsWith("CraftingJarIndex")) for (MethodNode method : node.methods)
                    if (method.name.equals("scan")) for (AbstractInsnNode insn : method.instructions)
                        if (insn instanceof MethodInsnNode) check(!((MethodInsnNode) insn).owner.equals("java/nio/file/FileSystems"), "scan opens ZipFS");
                if (name.endsWith("ParallelModDiscoverer")) continue;
                ClassNode before = new ClassNode();
                new ClassReader(old.getInputStream(old.getJarEntry(name + ".class"))).accept(before, 0);
                check(before.fields.size() == node.fields.size(), "field count");
                for (int i = 0; i < before.fields.size(); i++) {
                    FieldNode a = before.fields.get(i), b = node.fields.get(i);
                    check(a.name.equals(b.name) && a.desc.equals(b.desc) && a.access == b.access
                            && Objects.equals(a.signature, b.signature), "field signature");
                }
                for (MethodNode method : before.methods) {
                    MethodNode after = null;
                    for (MethodNode m : node.methods) if (m.name.equals(method.name) && m.desc.equals(method.desc)) after = m;
                    check(after != null && after.access == method.access && Objects.equals(after.signature, method.signature), "method signature");
                }
            }
        }
    }

    static Map<?, ?> cache() throws Exception {
        Field field = CraftingJarIndex.class.getDeclaredField("CACHE"); field.setAccessible(true);
        return (Map<?, ?>) field.get(null);
    }

    static void index(List<Path> real, Path work) throws Exception {
        int start = checks;
        Path temporary = work.resolve("index-fixture.jar");
        zip(temporary, "assets/test/recipes/one.json", new byte[] {1});
        check(!CraftingJarIndex.mayContain(temporary.toFile(), "assets/absent/recipes"), "active before begin");
        Object entry = cache().get(temporary.toAbsolutePath().toString());
        check(entry != null, "index populated");
        CraftingJarIndex.clear();
        check(cache().get(temporary.toAbsolutePath().toString()) == entry, "clear retains entry");
        check(!CraftingJarIndex.mayContain(temporary.toFile(), "assets/absent/recipes"), "active after clear");
        CraftingJarIndex.begin();
        check(cache().get(temporary.toAbsolutePath().toString()) == entry, "begin retains entry");
        zip(temporary, "assets/absent/recipes/two-longer.json", new byte[] {1, 2, 3, 4});
        check(CraftingJarIndex.mayContain(temporary.toFile(), "assets/absent/recipes"), "size invalidation");
        check(!CraftingJarIndex.mayContain(temporary.toFile(), "assets/test/recipes"), "obsolete prefix removed");
        long oldSize = Files.size(temporary);
        zip(temporary, "assets/reborn/recipes/two-longer.json", new byte[] {1, 2, 3, 4});
        Files.setLastModifiedTime(temporary, FileTime.fromMillis(System.currentTimeMillis() + 5000));
        check(CraftingJarIndex.mayContain(temporary.toFile(), "assets/reborn/recipes"), "mtime invalidation");
        check(!CraftingJarIndex.mayContain(temporary.toFile(), "assets/absent/recipes"), "mtime obsolete prefix");
        int positives = 0, negatives = 0;
        for (Path path : real) {
            try (JarFile jar = new JarFile(path.toFile())) {
                Set<String> names = new HashSet<String>();
                Enumeration<JarEntry> entries = jar.entries();
                while (entries.hasMoreElements()) {
                    String name = entries.nextElement().getName();
                    String[] parts = name.split("/");
                    if (parts.length >= 3 && parts[0].equals("assets")
                            && (parts[2].equals("recipes") || parts[2].equals("patchouli_books")))
                        names.add(parts[0] + "/" + parts[1] + "/" + parts[2]);
                    if (name.endsWith("/_factories.json")) {
                        check(CraftingJarIndex.mayContainFactories(path.toFile(), name.substring(0, name.lastIndexOf('/'))), "real factories");
                        positives++;
                    }
                }
                for (String name : names) {
                    check(CraftingJarIndex.mayContain(path.toFile(), name), "real positive: " + path + " " + name); positives++;
                }
                check(!CraftingJarIndex.mayContain(path.toFile(), "assets/gc112_no_such_namespace/recipes"), "real negative: " + path); negatives++;
            }
        }
        check(positives > 0 && negatives == real.size(), "real index coverage");
        check(cache().size() <= 1024, "archive memory cap");
        for (String name : new String[] {"prefixCount", "characterCount"}) {
            Field field = CraftingJarIndex.class.getDeclaredField(name); field.setAccessible(true);
            check(field.getInt(null) <= (name.equals("prefixCount") ? 32768 : 2097152), "memory cap");
        }
        indexChecks = checks - start;
        System.out.println("INDEX checks=" + indexChecks + ", real positives=" + positives + ", negatives=" + negatives);
    }

    public static void main(String[] args) throws Exception {
        Path candidate = Paths.get(args[0]), original = Paths.get(args[1]), work = Paths.get(args[3]);
        verify(candidate, original);
        ModContainerFactory.instance().registerContainerType(org.objectweb.asm.Type.getType(Mod.class), OfflineMod.class);
        discovery(work, original);
        List<Path> real = new ArrayList<Path>();
        try (java.util.stream.Stream<Path> paths = Files.list(Paths.get(args[2]))) {
            paths.filter(p -> p.toString().endsWith(".jar")).sorted().forEach(real::add);
        }
        index(real, work);
        // One warmup subset, then a single sequential/parallel comparison of all real top-level mods.
        ParallelModDiscoverer.identifyMods(candidates(real.subList(0, Math.min(16, real.size()))),
                new ASMDataTable(), new ArrayList<File>());
        ModDiscoverer sequential = discoverer(candidates(real));
        List<ModCandidate> scans = candidates(real);
        ModDiscoverer parallel = discoverer(scans);
        System.setProperty("gc112.disableParallelModDiscovery", "true");
        long start = System.nanoTime();
        List<ModContainer> before;
        try { before = sequential.identifyMods(); }
        finally { System.clearProperty("gc112.disableParallelModDiscovery"); }
        long seq = System.nanoTime() - start;
        start = System.nanoTime();
        List<ModContainer> after = parallel.identifyMods();
        long par = System.nanoTime() - start;
        compare(sequential.getASMTable(), parallel.getASMTable(), before, after,
                sequential.getNonModLibs(), parallel.getNonModLibs(), scans);
        check(!after.isEmpty(), "real mods discovered");
        System.out.printf(Locale.ROOT, "BENCHMARK real_jars=%d sequential_ms=%.3f parallel_ms=%.3f speedup=%.3fx containers=%d%n",
                real.size(), seq / 1e6, par / 1e6, (double) seq / par, after.size());
        String json = String.format(Locale.ROOT,
                "{\"checks\":%d,\"synthetic_jars\":40,\"synthetic_checks\":%d,\"index_checks\":%d,"
                + "\"real_jars\":%d,\"real_containers\":%d,\"verified_classes\":4,\"verified_methods\":%d,"
                + "\"asm_basic_verifier\":\"passed\",\"jvm_verify_all\":\"passed\","
                + "\"sequential_ms\":%.3f,\"parallel_ms\":%.3f,\"speedup\":%.4f,\"peak_workers\":%d}",
                checks, discoveryChecks, indexChecks, real.size(), after.size(), verifiedMethods, seq / 1e6, par / 1e6, (double) seq / par, peak.get());
        Files.write(work.resolve("tests.json"), json.getBytes("UTF-8"));
        System.out.println("PASS checks=" + checks + ", verified_classes=4, verified_methods=" + verifiedMethods);
    }
}
