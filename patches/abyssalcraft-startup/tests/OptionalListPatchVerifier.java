import java.io.*;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import java.util.zip.*;
import org.objectweb.asm.*;
import org.objectweb.asm.commons.ClassRemapper;
import org.objectweb.asm.commons.Remapper;
import org.objectweb.asm.tree.*;
import org.objectweb.asm.tree.analysis.*;
import org.objectweb.asm.util.*;

/** Executes actual optional-list methods with HTTP and game dependencies isolated. */
public final class OptionalListPatchVerifier implements Opcodes {
    private static final String OFFLINE = "cleanroom.cache.offline";
    private static final String FEED = "me.towdium.jecharacters.util.FeedFetcher";
    private static final String CONFIG = "me.towdium.jecharacters.JechConfig";
    private static final String VARIABLES = "com.meteor.extrabotany.common.core.handler.PersistentVariableHandler";
    private static final String UPDATES = "xxrexraptorxx.additionalstructures.util.UpdateChecker";
    private static final String UPDATE_WORKER = UPDATES + "$1";
    private static final Map<String, byte[]> ORIGINAL = new LinkedHashMap<>();
    private static final Map<String, byte[]> PATCHED = new LinkedHashMap<>();
    private static Path mods, commonsIo;
    private static Method handles, patch;
    private static int assertions;

    // The existing harness already owns the JVM's one URL factory. Use a fresh JVM.
    public static void run(Path root, Path build) throws Exception {
        Path java = Paths.get(System.getProperty("java.home"), "bin", File.separatorChar == '\\' ? "java.exe" : "java");
        int status = new ProcessBuilder(java.toString(), "-Xverify:all", "-ea", "-cp",
                System.getProperty("java.class.path"), OptionalListPatchVerifier.class.getName(), root.toString())
                .inheritIO().start().waitFor();
        if (status != 0) throw new AssertionError("Optional-list verifier exited " + status);
    }

    public static void main(String[] args) throws Exception {
        Path root = Paths.get(args[0]);
        mods = root.resolve("instance/game/mods");
        commonsIo = root.resolve("instance/libraries/commons-io/commons-io/2.5/commons-io-2.5.jar");
        Class<?> patches = Class.forName("greedycraft.abyssalcraft.OptionalListPatches");
        handles = patches.getDeclaredMethod("handles", String.class); handles.setAccessible(true);
        patch = patches.getDeclaredMethod("patch", ClassNode.class); patch.setAccessible(true);
        Network.install();
        target(FEED, "JustEnoughCharacters-1.12.0-3.5.0.jar", "fetch");
        target(CONFIG, "JustEnoughCharacters-1.12.0-3.5.0.jar", "fetchOnline");
        target(VARIABLES, "ExtraBotany-r1.1-60-beta-hotfix.jar", "save");
        target(UPDATES, "Rex's-Additional-Structures-1.12.x-(v.2.3.1).jar", "checkForUpdates");
        target(UPDATE_WORKER, "Rex's-Additional-Structures-1.12.x-(v.2.3.1).jar", "run");
        for (String name : new String[] {null, "unused", FEED + "$Feed", UPDATES + "$2", FEED.replace('.', '/')}) {
            check(!handles(name), "exact class filter: " + name);
            byte[] invalid = {1, 2, 3};
            check(transform(name, invalid) == invalid, "non-target avoids ASM");
        }
        feed();
        save();
        updates();
        System.clearProperty(OFFLINE);
        System.out.println("PASS: optional lists: " + assertions + " assertions; 5 real vendor classes verified and idempotent");
        System.out.println("PASS: offline 0 HTTP, no warnings; JECharacters config and ExtraBotany local lists/NBT retained; online paths retained");
    }

    private static void target(String name, String jar, String methodName) throws Exception {
        check(handles(name), "target handled: " + name);
        byte[] before = entry(mods.resolve(jar), name.replace('.', '/') + ".class");
        if (FEED.equals(name) && text(StartupPatchVerifier.find(read(before), "fetch", "()V")).contains(OFFLINE)) {
            // The final sweep installs this same guard directly for early coremod startup.
            // Keep differential online tests against its recorded vendor baseline.
            Path baseline = mods.getParent().getParent().getParent().resolve("patches/jecharacters-offline/out/baseline.jar");
            byte[] vendor = entry(baseline, name.replace('.', '/') + ".class");
            check(Arrays.equals(before, transform(name, vendor)), "installed early guard equals the tested runtime guard");
            before = vendor;
        }
        byte[] after = transform(name, before);
        check(!Arrays.equals(before, after), "target changed: " + name);
        check(Arrays.equals(after, transform(name, after)), "idempotence: " + name);
        ClassNode original = read(before), changed = read(after);
        check(original.methods.size() == changed.methods.size() && original.fields.size() == changed.fields.size(), "members retained");
        int modified = 0;
        for (int i = 0; i < original.methods.size(); i++) {
            MethodNode a = original.methods.get(i), b = changed.methods.get(i);
            check(a.access == b.access && a.name.equals(b.name) && a.desc.equals(b.desc)
                    && Objects.equals(a.signature, b.signature) && a.exceptions.equals(b.exceptions), "method signature retained");
            if (text(a).equals(text(b))) continue;
            check(b.name.equals(methodName) && b.desc.equals("()V"), "only intended method modified");
            new Analyzer<BasicValue>(new BasicVerifier()).analyze(changed.name, b);
            modified++;
        }
        check(modified == 1, "one vendor method changed");
        new ClassReader(after).accept(new CheckClassAdapter(new ClassWriter(0), false), ClassReader.EXPAND_FRAMES);
        ORIGINAL.put(name, before); PATCHED.put(name, after);
    }

    private static void feed() throws Exception {
        check(feedRun(false, false, false).equals(feedRun(true, false, false)), "JECharacters online feed equivalence");
        check(Config.updates == 1 && Configurable.reloads == 1, "feed config update and transformer reload preserved");
        check(Arrays.asList(Config.listAdditionalString).contains("remote-string"), "remote additions applied");
        check(!Arrays.asList(Config.listAdditionalString).contains("default-string"), "default-list filtering preserved");
        String failed = feedRun(false, false, true);
        check(failed.equals(feedRun(true, false, true)), "JECharacters online failure retained");
        check(LogState.warnings == 1, "online warning retained");
        check(failed.equals(feedRun(true, true, true)), "JECharacters local config retained offline");
        check(Config.updates == 0 && Configurable.reloads == 0 && LogState.warnings == 0, "no offline config writes/reloads/warnings");
        feedSpawnRun(true, true);
        check(Config.updates == 0, "offline fetchOnline preserves local config");
        check(feedSpawnRun(false, false).equals(feedSpawnRun(true, false)), "JECharacters spawning entry retains online feed path");
    }

    private static String feedRun(boolean patched, boolean offline, boolean failure) throws Exception {
        System.setProperty(OFFLINE, Boolean.toString(offline));
        Network.reset(failure, "[{\"version\":1,\"string\":[\"remote-string\",\"default-string\"],"
                + "\"regexp\":[\"remote-regexp\"],\"suffix\":[\"remote-suffix\"],\"strskt\":[\"remote-strskt\"]}]");
        Config.reset();
        byte[] projected = feedProjection(patched);
        try (Isolated loader = new Isolated(FEED, projected, mods.resolve("JustEnoughCharacters-1.12.0-3.5.0.jar"), commonsIo)) {
            ByteArrayOutputStream errors = capture(() -> invoke(loader.loadClass(FEED), "fetch"));
            check(Network.connections.get() == (offline ? 0 : 1), "JECharacters HTTP count");
            check(!offline || errors.size() == 0, "JECharacters offline stderr empty");
            return Config.snapshot();
        }
    }

    private static byte[] feedProjection(boolean patched) {
        final Map<String, String> names = new HashMap<>();
        names.put("me/towdium/jecharacters/JechConfig", Type.getInternalName(Config.class));
        names.put("me/towdium/jecharacters/JechConfig$Item", Type.getInternalName(ConfigItem.class));
        names.put("net/minecraftforge/common/config/Property", Type.getInternalName(Property.class));
        names.put("me/towdium/jecharacters/transform/TransformerRegistry", Type.getInternalName(Registry.class));
        names.put("me/towdium/jecharacters/transform/Transformer$Configurable", Type.getInternalName(Configurable.class));
        names.put("me/towdium/jecharacters/core/JechCore", Type.getInternalName(LogState.class));
        names.put("org/apache/logging/log4j/Logger", Type.getInternalName(Log.class));
        return remap(project((patched ? PATCHED : ORIGINAL).get(FEED), "fetch", "update"), names);
    }

    private static String feedSpawnRun(boolean patched, boolean offline) throws Exception {
        System.setProperty(OFFLINE, Boolean.toString(offline)); Config.reset();
        Network.reset(false, "[{\"version\":1,\"string\":[\"remote-string\"]}]");
        Map<String, byte[]> definitions = new HashMap<>();
        definitions.put(CONFIG, remap(project((patched ? PATCHED : ORIGINAL).get(CONFIG), "fetchOnline"),
                Collections.singletonMap("java/lang/Thread", Type.getInternalName(CountingThread.class))));
        definitions.put(FEED, feedProjection(patched));
        try (Isolated loader = new Isolated(definitions, mods.resolve("JustEnoughCharacters-1.12.0-3.5.0.jar"), commonsIo)) {
            ByteArrayOutputStream errors = capture(() -> {
                invoke(loader.loadClass(CONFIG), "fetchOnline");
                if (!offline) {
                    check(Network.entered.await(3, TimeUnit.SECONDS), "feed worker reached dummy HTTP");
                    Thread worker = Network.worker.get(); worker.join(3000);
                    check(!worker.isAlive() && worker.getPriority() == Thread.MIN_PRIORITY, "feed worker completion and priority retained");
                }
            });
            check(Network.connections.get() == (offline ? 0 : 1), "JECharacters spawning HTTP count");
            check(CountingThread.created == (offline ? 0 : 1), "JECharacters creates no offline feed thread");
            check(errors.size() == 0 && LogState.warnings == 0, "feed spawning entry has no warnings");
            return Config.snapshot();
        }
    }

    private static void save() throws Exception {
        String local = saveRun(false, false, false, "");
        check(local.equals(saveRun(true, true, true, "unused")), "ExtraBotany offline retains and serializes local lists");
        check(local.contains("contributorCount=1") && local.contains("contributoruuidCount=1"), "local NBT count operations executed");
        check(local.contains("contributor=local-name") && local.contains("contributoruuid=local-id"), "local NBT entry operations executed");
        check(saveRun(false, false, false, "remote\n").equals(saveRun(true, false, false, "remote\n")), "ExtraBotany online append/serialization equivalence");
        check(saveRun(false, false, true, "").equals(saveRun(true, false, true, "")), "ExtraBotany online failure retained");
        System.clearProperty(OFFLINE);
        check(local.equals(saveRun(true, null, false, "")), "unset property retains online save");
    }

    @SuppressWarnings("unchecked")
    private static String saveRun(boolean patched, Boolean offline, boolean failure, String body) throws Exception {
        if (offline != null) System.setProperty(OFFLINE, offline.toString());
        Network.reset(failure, body); Nbt.created.clear();
        Map<String, String> names = new HashMap<>();
        names.put("net/minecraft/nbt/NBTBase", Type.getInternalName(NbtBase.class));
        names.put("net/minecraft/nbt/NBTTagCompound", Type.getInternalName(Nbt.class));
        byte[] projected = remap(project((patched ? PATCHED : ORIGINAL).get(VARIABLES), "save", "<clinit>"), names);
        try (Isolated loader = new Isolated(VARIABLES, projected)) {
            Class<?> type = Class.forName(VARIABLES, true, loader);
            List<String> contributors = (List<String>) type.getField("contributors").get(null);
            List<String> uuids = (List<String>) type.getField("contributorsuuid").get(null);
            List<String> ads = (List<String>) type.getField("advertisements").get(null);
            contributors.add("local-name"); uuids.add("local-id"); ads.add("local-ad");
            ByteArrayOutputStream errors = capture(() -> invoke(type, "save"));
            boolean skip = Boolean.TRUE.equals(offline);
            check(Network.connections.get() == (skip ? 0 : 2), "ExtraBotany HTTP count");
            check(!skip || errors.size() == 0, "ExtraBotany offline stderr empty");
            check(!failure || skip || errors.toString("UTF-8").contains("fixture timeout"), "original online exception logging retained");
            check(contributors == type.getField("contributors").get(null) && uuids == type.getField("contributorsuuid").get(null), "list identities retained");
            check(ads.equals(Collections.singletonList("local-ad")), "advertisements retained");
            check(!Nbt.created.isEmpty(), "save body executed");
            return contributors + "|" + uuids + "|" + ads + "|" + Nbt.created.get(0);
        }
    }

    private static void updates() throws Exception {
        check(!updateRun(true, true, false, false), "offline initial update flag retained");
        check(updateRun(true, true, false, true), "offline known update flag retained");
        check(updateRun(false, false, false, false) == updateRun(true, false, false, false), "AdditionalStructures online update equivalence");
        check(!updateRun(true, false, false, false, "2.3.1\n"), "matching online version remains current");
        check(updateRun(false, false, true, false) == updateRun(true, false, true, false), "AdditionalStructures online failure retained");
        System.setProperty(OFFLINE, "true"); Network.reset(true, "unused");
        try (Isolated loader = new Isolated(updateDefinitions(true))) {
            Class<?> type = Class.forName(UPDATE_WORKER, true, loader);
            Constructor<?> constructor = type.getDeclaredConstructor(String.class); constructor.setAccessible(true);
            Object worker = constructor.newInstance("direct-worker-test");
            Method run = type.getDeclaredMethod("run"); run.setAccessible(true);
            ByteArrayOutputStream errors = capture(() -> run.invoke(worker));
            check(Network.connections.get() == 0 && errors.size() == 0, "direct worker run also skips offline HTTP/logs");
        }
    }

    private static boolean updateRun(boolean patched, boolean offline, boolean failure, boolean initial) throws Exception {
        return updateRun(patched, offline, failure, initial, "2.3.2\n");
    }

    private static boolean updateRun(boolean patched, boolean offline, boolean failure, boolean initial, String body) throws Exception {
        System.setProperty(OFFLINE, Boolean.toString(offline)); Network.reset(failure, body);
        try (Isolated loader = new Isolated(updateDefinitions(patched))) {
            Class<?> type = Class.forName(UPDATES, true, loader);
            Field state = type.getDeclaredField("newVersionAvailable"); state.setAccessible(true); state.setBoolean(null, initial);
            ByteArrayOutputStream errors = capture(() -> {
                invoke(type, "checkForUpdates");
                if (!offline) {
                    check(Network.entered.await(3, TimeUnit.SECONDS), "update worker reached dummy HTTP");
                    Thread worker = Network.worker.get(); worker.join(3000);
                    check(!worker.isAlive(), "original update worker completed");
                }
            });
            check(Network.connections.get() == (offline ? 0 : 1), "AdditionalStructures HTTP count");
            check(CountingThread.created == (offline ? 0 : 1), "AdditionalStructures creates no offline update thread");
            check(!offline || (Network.worker.get() == null && errors.size() == 0), "no offline worker HTTP/logging");
            check(!failure || offline || errors.toString("UTF-8").contains("fixture timeout"), "online worker failure logging retained");
            boolean result = (Boolean) invoke(type, "isNewVersionAvailable");
            if (!offline && !failure) check(result == !body.startsWith("2.3.1"), "original online version comparison executed");
            return result;
        }
    }

    private static Map<String, byte[]> updateDefinitions(boolean patched) {
        Map<String, byte[]> definitions = new HashMap<>();
        definitions.put(UPDATES, (patched ? PATCHED : ORIGINAL).get(UPDATES));
        definitions.put(UPDATE_WORKER, remap((patched ? PATCHED : ORIGINAL).get(UPDATE_WORKER),
                Collections.singletonMap("java/lang/Thread", Type.getInternalName(CountingThread.class))));
        return definitions;
    }

    private static boolean handles(String name) throws Exception { return (Boolean) handles.invoke(null, new Object[] {name}); }
    private static byte[] transform(String name, byte[] before) throws Exception {
        if (!handles(name)) return before;
        ClassReader reader = new ClassReader(before); ClassNode type = new ClassNode();
        reader.accept(type, ClassReader.EXPAND_FRAMES);
        if (!(Boolean) patch.invoke(null, type)) return before;
        ClassWriter writer = new ClassWriter(reader, ClassWriter.COMPUTE_MAXS); type.accept(writer); return writer.toByteArray();
    }
    private static ClassNode read(byte[] bytes) { ClassNode type = new ClassNode(); new ClassReader(bytes).accept(type, ClassReader.EXPAND_FRAMES); return type; }
    private static byte[] write(ClassNode type) { ClassWriter writer = new ClassWriter(ClassWriter.COMPUTE_MAXS); type.accept(writer); return writer.toByteArray(); }
    private static byte[] project(byte[] bytes, String... methods) {
        ClassNode type = read(bytes); Set<String> selected = new HashSet<>(Arrays.asList(methods));
        type.methods.removeIf(method -> !selected.contains(method.name)); return write(type);
    }
    private static byte[] remap(byte[] bytes, final Map<String, String> names) {
        ClassWriter writer = new ClassWriter(0);
        new ClassReader(bytes).accept(new ClassRemapper(writer, new Remapper() {
            @Override public String map(String name) { return names.containsKey(name) ? names.get(name) : name; }
        }), 0); return writer.toByteArray();
    }
    private static String text(MethodNode method) {
        Textifier printer = new Textifier(); method.accept(new TraceMethodVisitor(printer));
        StringWriter output = new StringWriter(); printer.print(new PrintWriter(output)); return output.toString();
    }
    private static byte[] entry(Path jar, String name) throws IOException {
        try (ZipFile zip = new ZipFile(jar.toFile()); InputStream input = zip.getInputStream(zip.getEntry(name))) { return readAll(input); }
    }
    private static byte[] readAll(InputStream input) throws IOException {
        ByteArrayOutputStream output = new ByteArrayOutputStream(); byte[] buffer = new byte[4096];
        for (int length; (length = input.read(buffer)) >= 0;) output.write(buffer, 0, length); return output.toByteArray();
    }
    private static Object invoke(Class<?> type, String name) throws Exception {
        try { return type.getDeclaredMethod(name).invoke(null); }
        catch (InvocationTargetException error) {
            Throwable cause = error.getCause();
            if (cause instanceof Exception) throw (Exception) cause;
            if (cause instanceof Error) throw (Error) cause;
            throw error;
        }
    }
    private static ByteArrayOutputStream capture(Checked work) throws Exception {
        ByteArrayOutputStream errors = new ByteArrayOutputStream(); PrintStream previous = System.err;
        try (PrintStream sink = new PrintStream(errors)) { System.setErr(sink); work.run(); }
        finally { System.setErr(previous); }
        return errors;
    }
    private static void check(boolean condition, String message) { assertions++; if (!condition) throw new AssertionError(message); }
    private interface Checked { void run() throws Exception; }

    private static final class Isolated extends URLClassLoader {
        private final Map<String, byte[]> definitions;
        Isolated(String target, byte[] bytes, Path... paths) throws MalformedURLException {
            this(Collections.singletonMap(target, bytes), paths);
        }
        Isolated(Map<String, byte[]> definitions, Path... paths) throws MalformedURLException {
            super(urls(paths), OptionalListPatchVerifier.class.getClassLoader()); this.definitions = definitions;
        }
        @Override protected synchronized Class<?> loadClass(String name, boolean resolve) throws ClassNotFoundException {
            if (!definitions.containsKey(name)) return super.loadClass(name, resolve);
            Class<?> type = findLoadedClass(name);
            if (type == null) { byte[] bytes = definitions.get(name); type = defineClass(name, bytes, 0, bytes.length); }
            if (resolve) resolveClass(type); return type;
        }
        private static URL[] urls(Path[] paths) throws MalformedURLException {
            URL[] result = new URL[paths.length]; for (int i = 0; i < paths.length; i++) result[i] = paths[i].toUri().toURL(); return result;
        }
    }

    public static class NbtBase {}
    public static final class Nbt extends NbtBase {
        static final List<Nbt> created = new ArrayList<>();
        final Map<String, Object> values = new LinkedHashMap<>();
        public Nbt() { created.add(this); }
        public void func_74768_a(String name, int value) { values.put(name, value); }
        public void func_74778_a(String name, String value) { values.put(name, value); }
        public void func_74782_a(String name, NbtBase value) { values.put(name, value); }
        @Override public String toString() { return values.toString(); }
    }
    public static final class Property {
        String[] value;
        public void set(String[] value) { this.value = value; }
    }
    public static final class ConfigItem {
        public static final ConfigItem LIST_ADDITIONAL_STRING = new ConfigItem();
        public static final ConfigItem LIST_ADDITIONAL_REGEXP = new ConfigItem();
        public static final ConfigItem LIST_ADDITIONAL_SUFFIX = new ConfigItem();
        public static final ConfigItem LIST_ADDITIONAL_STRSKT = new ConfigItem();
        final Property property = new Property();
        public Property getProperty() { return property; }
    }
    public static final class Config {
        public static String[] listDefaultString, listAdditionalString, listDefaultRegExp, listAdditionalRegExp;
        public static String[] listDefaultSuffix, listAdditionalSuffix, listDefaultStrsKt, listAdditionalStrsKt;
        static int updates;
        static void reset() {
            listDefaultString = new String[] {"default-string"}; listAdditionalString = new String[] {"local-string"};
            listDefaultRegExp = new String[] {"default-regexp"}; listAdditionalRegExp = new String[] {"local-regexp"};
            listDefaultSuffix = new String[] {"default-suffix"}; listAdditionalSuffix = new String[] {"local-suffix"};
            listDefaultStrsKt = new String[] {"default-strskt"}; listAdditionalStrsKt = new String[] {"local-strskt"};
            ConfigItem.LIST_ADDITIONAL_STRING.property.value = listAdditionalString;
            ConfigItem.LIST_ADDITIONAL_REGEXP.property.value = listAdditionalRegExp;
            ConfigItem.LIST_ADDITIONAL_SUFFIX.property.value = listAdditionalSuffix;
            ConfigItem.LIST_ADDITIONAL_STRSKT.property.value = listAdditionalStrsKt;
            updates = Configurable.reloads = LogState.warnings = 0;
        }
        public static void update() {
            updates++; listAdditionalString = ConfigItem.LIST_ADDITIONAL_STRING.property.value;
            listAdditionalRegExp = ConfigItem.LIST_ADDITIONAL_REGEXP.property.value;
            listAdditionalSuffix = ConfigItem.LIST_ADDITIONAL_SUFFIX.property.value;
            listAdditionalStrsKt = ConfigItem.LIST_ADDITIONAL_STRSKT.property.value;
        }
        static String snapshot() {
            return Arrays.deepToString(new Object[] {listDefaultString, listAdditionalString, listDefaultRegExp,
                    listAdditionalRegExp, listDefaultSuffix, listAdditionalSuffix, listDefaultStrsKt, listAdditionalStrsKt});
        }
    }
    public static class Configurable { static int reloads; public void reload() { reloads++; } }
    public static final class Registry {
        public static final ArrayList<Configurable> configurables = new ArrayList<>(Collections.singletonList(new Configurable()));
    }
    public interface Log { void warn(String message); }
    public static final class LogState { static int warnings; public static final Log LOG = message -> warnings++; }
    public static class CountingThread extends Thread {
        static int created;
        public CountingThread(Runnable work) { super(work); created++; }
        public CountingThread(String name) { super(name); created++; }
    }

    private static final class Network {
        static final AtomicInteger connections = new AtomicInteger();
        static final AtomicReference<Thread> worker = new AtomicReference<>();
        static volatile CountDownLatch entered; static volatile boolean failure; static volatile byte[] body;
        static void install() {
            URL.setURLStreamHandlerFactory(protocol -> {
                if (!protocol.equals("http") && !protocol.equals("https")) return null;
                return new URLStreamHandler() {
                    @Override protected URLConnection openConnection(URL url) {
                        connections.incrementAndGet(); worker.set(Thread.currentThread()); entered.countDown();
                        return new URLConnection(url) {
                            @Override public void connect() {}
                            @Override public InputStream getInputStream() throws IOException {
                                if (failure) throw new SocketTimeoutException("fixture timeout");
                                return new ByteArrayInputStream(body);
                            }
                        };
                    }
                };
            });
        }
        static void reset(boolean fail, String payload) {
            failure = fail; body = payload.getBytes(StandardCharsets.UTF_8); connections.set(0); worker.set(null);
            entered = new CountDownLatch(1); CountingThread.created = 0;
        }
    }
}
