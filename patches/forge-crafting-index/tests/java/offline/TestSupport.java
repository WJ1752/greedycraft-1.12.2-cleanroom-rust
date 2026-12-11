package offline;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Enumeration;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.BiFunction;
import java.util.function.Function;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipOutputStream;
import net.minecraftforge.fml.common.ModContainer;

final class TestSupport {
    static final String OWNER = "net.minecraftforge.common.crafting.CraftingJarIndex";
    static volatile long sink;

    private TestSupport() {}

    static void require(boolean value, String message) {
        if (!value) throw new AssertionError(message);
    }

    static final class Mod implements ModContainer {
        final File source;
        final String id;

        Mod(File source, String id) { this.source = source; this.id = id; }
        @Override public File getResource() { return source; }
        @Override public String getModId() { return id; }
    }

    static final class Invoker {
        private final MethodHandle method;

        Invoker(String name) throws Exception {
            Class<?> type = Class.forName(name);
            method = MethodHandles.publicLookup().findStatic(type, "findFiles",
                    MethodType.methodType(boolean.class, ModContainer.class, String.class,
                            Function.class, BiFunction.class, boolean.class, boolean.class));
            require(type.getDeclaredMethods().length == 1, "Extraction must contain exactly one method");
            require(type.getDeclaredFields().length == 0, "Extraction unexpectedly contains fields");
        }

        boolean call(ModContainer mod, String base, Function<Path, Boolean> pre,
                BiFunction<Path, Path, Boolean> processor, boolean unfound, boolean all) throws Throwable {
            return (boolean) method.invokeExact(mod, base, (Function) pre, (BiFunction) processor, unfound, all);
        }
    }

    static final class Index {
        final Class<?> type;
        final MethodHandle mayContain;
        final MethodHandle factories;
        final MethodHandle begin;
        final MethodHandle clear;
        final Map<?, ?> cache;
        final int archiveLimit;
        final int prefixLimit;
        final int characterLimit;

        Index() throws Exception {
            type = Class.forName(OWNER);
            MethodHandles.Lookup lookup = MethodHandles.publicLookup();
            MethodType query = MethodType.methodType(boolean.class, File.class, String.class);
            mayContain = lookup.findStatic(type, "mayContain", query);
            factories = lookup.findStatic(type, "mayContainFactories", query);
            begin = lookup.findStatic(type, "begin", MethodType.methodType(void.class));
            clear = lookup.findStatic(type, "clear", MethodType.methodType(void.class));
            cache = (Map<?, ?>) field(type, "CACHE").get(null);
            archiveLimit = field(type, "MAX_ARCHIVES").getInt(null);
            prefixLimit = field(type, "MAX_PREFIXES").getInt(null);
            characterLimit = field(type, "MAX_CHARACTERS").getInt(null);
            require(archiveLimit > 0 && archiveLimit <= 1024, "Archive bound exceeds 1024");
            require(prefixLimit > 0 && prefixLimit <= 32768, "Prefix bound exceeds 32768");
            require(characterLimit > 0 && characterLimit <= 2097152, "Character bound exceeds 2 Mi");
        }

        boolean may(File source, String base) throws Throwable {
            return (boolean) mayContain.invokeExact(source, base);
        }

        boolean factories(File source, String base) throws Throwable {
            return (boolean) factories.invokeExact(source, base);
        }

        void begin() throws Throwable { begin.invokeExact(); }
        void clear() throws Throwable { clear.invokeExact(); }

        Map<String, Object> state() throws Exception {
            synchronized (cache) {
                int prefixes = 0;
                int characters = 0;
                for (Object entry : cache.values()) {
                    Set<?> names = (Set<?>) field(entry.getClass(), "names").get(entry);
                    if (names != null) {
                        prefixes += names.size();
                        for (Object name : names) characters += ((String) name).length();
                    }
                }
                require(prefixes == field(type, "prefixCount").getInt(null), "Prefix accounting drift");
                require(characters == field(type, "characterCount").getInt(null), "Character accounting drift");
                require(cache.size() <= archiveLimit && prefixes <= prefixLimit
                        && characters <= characterLimit, "Cache exceeds declared bounds");
                assertNoHandles(cache, new IdentityHashMap<Object, Boolean>());
                return map("archives", cache.size(), "prefixes", prefixes, "characters", characters,
                        "active", field(type, "active").getBoolean(null));
            }
        }

        void assertEmpty() throws Exception {
            Map<String, Object> state = state();
            require(((Number) state.get("archives")).intValue() == 0
                    && ((Number) state.get("prefixes")).intValue() == 0
                    && ((Number) state.get("characters")).intValue() == 0
                    && Boolean.FALSE.equals(state.get("active")), "clear() retained cache state");
        }
    }

    static Field field(Class<?> owner, String name) throws Exception {
        Field field = owner.getDeclaredField(name);
        field.setAccessible(true);
        return field;
    }

    private static void assertNoHandles(Object value, IdentityHashMap<Object, Boolean> seen) throws Exception {
        if (value == null || seen.put(value, Boolean.TRUE) != null) return;
        require(!(value instanceof java.io.Closeable), "Cache retains openable handle: " + value.getClass());
        if (value instanceof Path) {
            require(!"jar".equals(((Path) value).getFileSystem().provider().getScheme()),
                    "Cache retains ZipFS path");
        }
        if (value instanceof Map) {
            for (Map.Entry<?, ?> entry : ((Map<?, ?>) value).entrySet()) {
                assertNoHandles(entry.getKey(), seen);
                assertNoHandles(entry.getValue(), seen);
            }
        } else if (value instanceof Iterable) {
            for (Object item : (Iterable<?>) value) assertNoHandles(item, seen);
        } else if (value.getClass().getName().startsWith(OWNER + "$")) {
            for (Field field : value.getClass().getDeclaredFields()) {
                if (Modifier.isStatic(field.getModifiers())) continue;
                field.setAccessible(true);
                assertNoHandles(field.get(value), seen);
            }
        }
    }

    enum Pre { ABSENT, TRUE, FALSE, NULL, THROW }
    enum Process { ABSENT, TRUE, FALSE, NULL, THROW, STOP_SECOND, FALSE_FILE, NULL_FILE, THROW_FILE }

    static final class CallbackFailure extends RuntimeException {
        CallbackFailure(String message) { super(message); }
    }

    static final class Outcome {
        final List<String> events = new ArrayList<String>();
        Boolean result;
        String failure;

        String terminal() { return failure == null ? "return:" + result : failure; }
    }

    static Outcome capture(Invoker invoker, ModContainer mod, String base, final Pre preMode,
            final Process processMode, boolean unfound, boolean all) {
        final Outcome outcome = new Outcome();
        Function<Path, Boolean> pre = preMode == Pre.ABSENT ? null : new Function<Path, Boolean>() {
            @Override public Boolean apply(Path root) {
                outcome.events.add("pre:" + describe(root));
                if (preMode == Pre.THROW) throw new CallbackFailure("preprocessor");
                return preMode == Pre.NULL ? null : preMode != Pre.FALSE;
            }
        };
        BiFunction<Path, Path, Boolean> process = processMode == Process.ABSENT ? null
                : new BiFunction<Path, Path, Boolean>() {
                    private int count;
                    @Override public Boolean apply(Path root, Path path) {
                        outcome.events.add("process:" + describe(root) + ";path:" + describe(path));
                        count++;
                        boolean file = !Files.isDirectory(path);
                        if (processMode == Process.THROW || (file && processMode == Process.THROW_FILE))
                            throw new CallbackFailure("processor");
                        if (processMode == Process.NULL || (file && processMode == Process.NULL_FILE)) return null;
                        return !(processMode == Process.FALSE || (processMode == Process.STOP_SECOND && count == 2)
                                || (file && processMode == Process.FALSE_FILE));
                    }
                };
        try {
            outcome.result = invoker.call(mod, base, pre, process, unfound, all);
        } catch (Throwable error) {
            if (error instanceof VirtualMachineError || error instanceof ThreadDeath
                    || error instanceof LinkageError) throw (Error) error;
            outcome.failure = failure(error);
        }
        return outcome;
    }

    static void compare(Invoker before, Invoker after, ModContainer mod, String base, Pre pre,
            Process process, boolean unfound, boolean all) {
        Outcome left = capture(before, mod, base, pre, process, unfound, all);
        Outcome right = capture(after, mod, base, pre, process, unfound, all);
        String context = "source=" + mod.getResource() + " id=" + mod.getModId() + " base=" + base
                + " pre=" + pre + " process=" + process + " defaultUnfound=" + unfound + " visitAll=" + all;
        require(left.terminal().equals(right.terminal()), "Different terminal outcome: " + context
                + " before=" + left.terminal() + " after=" + right.terminal());
        if (!left.events.equals(right.events)) {
            int index = 0;
            while (index < Math.min(left.events.size(), right.events.size())
                    && left.events.get(index).equals(right.events.get(index))) index++;
            throw new AssertionError("Different ordered callback event " + index + ": " + context
                    + " before=" + (index < left.events.size() ? left.events.get(index) : "<end>")
                    + " after=" + (index < right.events.size() ? right.events.get(index) : "<end>"));
        }
    }

    static String describe(Path path) {
        String text = path.toString();
        boolean directory = Files.isDirectory(path);
        String content = "other";
        if (directory) content = "directory";
        else if (Files.isRegularFile(path)) {
            try { content = sha256(path); }
            catch (IOException error) { throw new AssertionError("Cannot hash callback file " + path, error); }
        }
        return text.length() + ":" + text + ";isDirectory=" + directory + ";sha256=" + content;
    }

    static String failure(Throwable error) {
        StringBuilder text = new StringBuilder(error.getClass().getName()).append(':').append(error.getMessage());
        if (error.getCause() != null && error.getCause() != error) text.append(";cause=").append(failure(error.getCause()));
        for (Throwable suppressed : error.getSuppressed()) text.append(";suppressed=").append(failure(suppressed));
        return text.toString();
    }

    static String sha256(Path path) throws IOException {
        try (InputStream input = Files.newInputStream(path)) {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] buffer = new byte[32768];
            int count;
            while ((count = input.read(buffer)) != -1) digest.update(buffer, 0, count);
            return hex(digest.digest());
        } catch (java.security.NoSuchAlgorithmException error) { throw new AssertionError(error); }
    }

    static String hex(byte[] data) {
        StringBuilder text = new StringBuilder(data.length * 2);
        for (byte value : data) {
            text.append(Character.forDigit((value >>> 4) & 15, 16));
            text.append(Character.forDigit(value & 15, 16));
        }
        return text.toString();
    }

    static Path zip(Path path, String... pairs) throws IOException {
        require(pairs.length % 2 == 0, "ZIP needs name/content pairs");
        Files.createDirectories(path.getParent());
        try (ZipOutputStream output = new ZipOutputStream(Files.newOutputStream(path))) {
            for (int index = 0; index < pairs.length; index += 2) {
                ZipEntry entry = new ZipEntry(pairs[index]);
                entry.setTime(1577836800000L);
                output.putNextEntry(entry);
                output.write(pairs[index + 1].getBytes(StandardCharsets.UTF_8));
                output.closeEntry();
            }
        }
        return path;
    }

    static final class Archive {
        final Path path;
        final String relative;
        final String group;
        final Set<String> namespaces = new TreeSet<String>();
        final Set<String> recipeNamespaces = new TreeSet<String>();
        final String absent;
        String zipFailure;

        Archive(Path root, Path path) throws IOException {
            this.path = path;
            relative = root.relativize(path).toString().replace('\\', '/');
            group = relative.indexOf('/') < 0 ? "top-level"
                    : relative.startsWith("1.12.2/") && relative.substring(7).indexOf('/') < 0
                    ? "versioned" : "nested";
            try (ZipFile zip = new ZipFile(path.toFile())) {
                Enumeration<? extends ZipEntry> entries = zip.entries();
                while (entries.hasMoreElements()) {
                    String name = entries.nextElement().getName();
                    if (!name.startsWith("assets/")) continue;
                    int slash = name.indexOf('/', 7);
                    if (slash <= 7) continue;
                    String namespace = name.substring(7, slash);
                    namespaces.add(namespace);
                    String rest = name.substring(slash + 1);
                    if (rest.equals("recipes") || rest.startsWith("recipes/")) recipeNamespaces.add(namespace);
                }
            } catch (IOException | RuntimeException error) {
                // Corrupt real inputs still participate in findFiles differential checks.
                zipFailure = failure(error);
            }
            String missing = "__offline_absent_namespace__";
            while (namespaces.contains(missing)) missing += "_";
            absent = missing;
        }

        List<String> bases() {
            List<String> bases = new ArrayList<String>();
            for (String namespace : namespaces) bases.add("assets/" + namespace + "/recipes");
            bases.add("assets/" + absent + "/recipes");
            return bases;
        }
    }

    static List<Archive> discover(Path root) throws IOException {
        List<Path> jars = new ArrayList<Path>();
        try (Stream<Path> paths = Files.walk(root)) {
            paths.filter(Files::isRegularFile).filter(path -> path.toString().toLowerCase(java.util.Locale.ROOT)
                    .endsWith(".jar")).forEach(jars::add);
        }
        Collections.sort(jars);
        List<Archive> result = new ArrayList<Archive>();
        for (Path jar : jars) result.add(new Archive(root, jar));
        return result;
    }

    static Map<String, Object> map(Object... pairs) {
        Map<String, Object> result = new LinkedHashMap<String, Object>();
        for (int index = 0; index < pairs.length; index += 2) result.put((String) pairs[index], pairs[index + 1]);
        return result;
    }

    static void writeJson(Path target, Object value) throws IOException {
        Files.createDirectories(target.toAbsolutePath().getParent());
        Files.write(target, (json(value) + "\n").getBytes(StandardCharsets.UTF_8));
    }

    static String json(Object value) {
        if (value == null) return "null";
        if (value instanceof Number || value instanceof Boolean) return value.toString();
        if (value instanceof Map) {
            List<String> members = new ArrayList<String>();
            for (Map.Entry<?, ?> entry : ((Map<?, ?>) value).entrySet())
                members.add(json(entry.getKey().toString()) + ":" + json(entry.getValue()));
            return "{" + String.join(",", members) + "}";
        }
        if (value instanceof Iterable) {
            List<String> members = new ArrayList<String>();
            for (Object member : (Iterable<?>) value) members.add(json(member));
            return "[" + String.join(",", members) + "]";
        }
        StringBuilder text = new StringBuilder("\"");
        for (char character : value.toString().toCharArray()) {
            if (character == '\\' || character == '"') text.append('\\').append(character);
            else if (character < 32) text.append(String.format("\\u%04x", (int) character));
            else text.append(character);
        }
        return text.append('"').toString();
    }
}
