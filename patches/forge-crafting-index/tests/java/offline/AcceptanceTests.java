package offline;

import java.io.File;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.FileTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicReference;
import java.util.zip.ZipFile;
import offline.TestSupport.Process;
import static offline.TestSupport.*;

/** Differential edge cases plus cache bounds, handle lifetime and real wrapper execution. */
public final class AcceptanceTests {
    private final Index index;
    private final Invoker before;
    private final Invoker after;
    private int comparisons;

    private AcceptanceTests() throws Exception {
        index = new Index();
        before = new Invoker("offline.BeforeCraftingHelper");
        after = new Invoker("offline.AfterCraftingHelper");
    }

    private void matrix(File file, String base) {
        Mod mod = new Mod(file, "fixture");
        for (Pre pre : Pre.values()) for (Process process : Process.values())
            for (boolean unfound : new boolean[] {false, true})
                for (boolean all : new boolean[] {false, true}) {
                    compare(before, after, mod, base, pre, process, unfound, all);
                    comparisons++;
                }
    }

    private Map<String, Object> filesystem(Path directory) throws Throwable {
        Files.createDirectories(directory);
        Path normal = zip(directory.resolve("normal.jar"),
                "assets/example/recipes/first.json", "{}",
                "assets/example/recipes/sub/second.json", "{\"x\":1}",
                "assets/example/recipes/_constants.json", "[]",
                "assets/example/recipes/_factories.json", "{}",
                "assets/example/recipes/empty/", "",
                "other/root.txt", "root");
        Path implicit = zip(directory.resolve("implicit.jar"), "assets/implicit/recipes/nested/value.json", "{}");
        Path empty = zip(directory.resolve("empty.jar"));
        Path fileRoot = zip(directory.resolve("file-root.jar"), "assets/file/recipes", "{}");
        Path explicit = zip(directory.resolve("explicit-empty.jar"), "assets/empty/recipes/", "");
        Path unicode = zip(directory.resolve("unicode.jar"), "assets/模组/recipes/配方.json", "配方");
        Path dotted = zip(directory.resolve("dotted.jar"), "assets/example/../bad.json", "{}");
        Path slash = zip(directory.resolve("leading-slash.jar"), "/assets/example/recipes/a.json", "{}");
        Path backslash = zip(directory.resolve("backslash.jar"), "assets\\example\\recipes\\a.json", "{}");
        Path doubleSlash = zip(directory.resolve("double-slash.jar"), "assets//example/recipes/a.json", "{}");
        Path corrupt = directory.resolve("corrupt.jar");
        Files.write(corrupt, "not an archive".getBytes(StandardCharsets.UTF_8));
        Path truncated = directory.resolve("truncated.jar");
        byte[] bytes = Files.readAllBytes(normal);
        Files.write(truncated, Arrays.copyOf(bytes, bytes.length - 13));
        Path dotZip = zip(directory.resolve("zipfs-dot-segment.jar"), "dot/../bad.txt", "x");
        byte[] dotBytes = Files.readAllBytes(dotZip);
        // Same-width replacement produces a ZipFile-readable but ZipFS-invalid name.
        byte[] needle = "dot/../bad.txt".getBytes(StandardCharsets.UTF_8);
        byte[] replacement = "dot/./badx.txt".getBytes(StandardCharsets.UTF_8);
        require(needle.length == replacement.length, "Malformed fixture width");
        for (int start = 0; start <= dotBytes.length - needle.length; start++) {
            int match = 0;
            while (match < needle.length && dotBytes[start + match] == needle[match]) match++;
            if (match == needle.length) System.arraycopy(replacement, 0, dotBytes, start, replacement.length);
        }
        Files.write(dotZip, dotBytes);
        Path folder = directory.resolve("exploded");
        Files.createDirectories(folder.resolve("assets/example/recipes/sub"));
        Files.write(folder.resolve("assets/example/recipes/sub/a.json"), "{}".getBytes(StandardCharsets.UTF_8));
        index.begin();
        List<Path> inputs = Arrays.asList(normal, implicit, empty, fileRoot, explicit, unicode, dotted,
                slash, backslash, doubleSlash, corrupt, truncated, dotZip, folder, directory.resolve("missing.jar"));
        for (Path input : inputs) {
            matrix(input.toFile(), "assets/example/recipes");
            matrix(input.toFile(), "assets/absent/recipes");
        }
        for (String base : Arrays.asList("assets/implicit/recipes", "assets/file/recipes",
                "assets/empty/recipes", "assets/模组/recipes")) {
            matrix(implicit.toFile(), base);
            matrix(fileRoot.toFile(), base);
            matrix(explicit.toFile(), base);
            matrix(unicode.toFile(), base);
        }
        for (String base : Arrays.asList(null, "", "/", "///", "/assets/example/recipes/",
                "assets/example/./recipes", "assets/example/x/../recipes", "assets//example/recipes",
                "assets\\example\\recipes", "assets/example/recipes/first.json",
                "assets/example/recipes/sub/second.json", "assets/example/recipes/_constants.json",
                "assets/example/recipes/_factories.json", "assets/example/recipes/missing.json", "bad\u0000name")) {
            matrix(normal.toFile(), base);
            matrix(folder.toFile(), base);
        }
        for (Path input : inputs) {
            compare(before, after, new Mod(input.toFile(), "minecraft"), "assets/absent/recipes",
                    Pre.THROW, Process.THROW, false, true);
            comparisons++;
        }
        matrix(null, "assets/example/recipes");
        require(index.factories(normal.toFile(), "assets/example/recipes"), "Existing factories hidden");
        require(!index.factories(normal.toFile(), "assets/absent/recipes"), "Missing factories not indexed");
        require(index.factories(normal.toFile(), null) == index.may(normal.toFile(), "null/_factories.json"),
                "null factories concatenation changed");
        // All ZIP handles must close before return: Windows permits moves/replacement.
        Path moved = directory.resolve("normal-moved.jar");
        Files.move(normal, moved);
        Files.move(moved, normal);
        require(!index.may(normal.toFile(), "assets/replaced/recipes"), "Initial negative");
        FileTime timestamp = Files.getLastModifiedTime(normal);
        zip(normal, "assets/replaced/recipes/new.json", "{}");
        Files.setLastModifiedTime(normal, FileTime.fromMillis(timestamp.toMillis() + 10000));
        require(index.may(normal.toFile(), "assets/replaced/recipes"), "mtime/size change not invalidated");
        matrix(normal.toFile(), "assets/replaced/recipes");
        Files.delete(normal);
        require(index.may(normal.toFile(), "assets/absent/recipes"), "Deleted source must fall back");
        zip(normal, "assets/recreated/recipes/new.json", "{}");
        require(index.may(normal.toFile(), "assets/recreated/recipes"), "Recreated source not invalidated");
        matrix(normal.toFile(), "assets/recreated/recipes");
        Map<String, Object> state = index.state();
        index.clear();
        index.assertEmpty();
        return map("fixture_inputs", inputs.size(), "ordered_differential_cases", comparisons,
                "file_replace_delete_move", "PASS", "factory_negatives", "PASS",
                "before_clear", state, "after_clear", index.state());
    }

    private Map<String, Object> bounds(Path directory) throws Throwable {
        index.begin();
        Path source = zip(directory.resolve("archive-source.jar"), "a/b/c", "x");
        // Distinct paths exercise the real archive-count bound without retaining handles.
        for (int count = 0; count < index.archiveLimit + 7; count++) {
            Path copy = directory.resolve("archives/" + count + ".jar");
            Files.createDirectories(copy.getParent());
            Files.copy(source, copy, StandardCopyOption.REPLACE_EXISTING);
            require(!index.may(copy.toFile(), "assets/absent/recipes"), "Small archive not indexed");
        }
        Map<String, Object> archives = index.state();
        require(((Number) archives.get("archives")).intValue() == index.archiveLimit, "LRU bound not exercised");
        index.clear();
        index.begin();
        for (int archive = 0; archive < 12; archive++) {
            List<String> pairs = new ArrayList<String>();
            for (int prefix = 0; prefix < 3200; prefix++) {
                pairs.add("assets/n" + prefix + "/recipes");
                pairs.add("");
            }
            // Use shallow roots to stay under the per-archive prefix limit.
            for (int pair = 0; pair < pairs.size(); pair += 2) pairs.set(pair, "n" + (pair / 2));
            Path jar = zip(directory.resolve("prefixes-" + archive + ".jar"), pairs.toArray(new String[0]));
            require(!index.may(jar.toFile(), "absent"), "Bounded prefixes not indexed");
        }
        Map<String, Object> prefixes = index.state();
        require(((Number) prefixes.get("archives")).intValue() < 12, "Global prefix limit not exercised");
        index.clear();
        index.begin();
        StringBuilder longName = new StringBuilder();
        for (int count = 0; count < 900; count++) longName.append('x');
        for (int archive = 0; archive < 20; archive++) {
            List<String> pairs = new ArrayList<String>();
            for (int prefix = 0; prefix < 140; prefix++) {
                pairs.add(longName.toString() + prefix);
                pairs.add("");
            }
            Path jar = zip(directory.resolve("characters-" + archive + ".jar"), pairs.toArray(new String[0]));
            require(!index.may(jar.toFile(), "absent"), "Bounded long names not indexed");
        }
        Map<String, Object> characters = index.state();
        require(((Number) characters.get("archives")).intValue() < 20, "Global character limit not exercised");
        List<String> excess = new ArrayList<String>();
        for (int count = 0; count < 4100; count++) { excess.add("prefix" + count); excess.add(""); }
        Path tooMany = zip(directory.resolve("too-many-prefixes.jar"), excess.toArray(new String[0]));
        require(index.may(tooMany.toFile(), "absent"), "Oversized prefix index must fall back");
        excess.clear();
        for (int count = 0; count < 150; count++) { excess.add(longName.toString() + count); excess.add(""); }
        Path tooLong = zip(directory.resolve("too-many-characters.jar"), excess.toArray(new String[0]));
        require(index.may(tooLong.toFile(), "absent"), "Oversized character index must fall back");
        index.clear();
        index.assertEmpty();
        return map("archive_lru", archives, "prefix_lru", prefixes, "character_lru", characters,
                "oversized_fallbacks", 2, "no_retained_handles", true);
    }

    private Map<String, Object> lifecycle(Path directory, Path lifecycleClasses) throws Throwable {
        Path jar = zip(directory.resolve("lifecycle.jar"), "assets/present/recipes/a.json", "{}");
        int exits = 0;
        try (URLClassLoader loader = new URLClassLoader(new URL[] {lifecycleClasses.toUri().toURL()},
                AcceptanceTests.class.getClassLoader())) {
            Class<?> wrapper = Class.forName("net.minecraftforge.common.crafting.CraftingHelper", true, loader);
            require(wrapper.getClassLoader() == loader, "Test must execute the extracted real lifecycle wrapper");
            Method load = wrapper.getMethod("loadRecipes", boolean.class);
            for (final boolean reload : new boolean[] {false, true}) {
                for (final Throwable expected : new Throwable[] {null,
                        new IllegalStateException("initialization failed"), new AssertionError("recipe error")}) {
                    LifecycleProbe.action = new Runnable() {
                        @Override public void run() {
                            try {
                                require(!index.may(jar.toFile(), "assets/absent/recipes"), "Lifecycle never enabled index");
                                require(((Number) index.state().get("archives")).intValue() > 0, "Lifecycle had no live index");
                            } catch (Throwable error) { throw new AssertionError(error); }
                            if (expected instanceof RuntimeException) throw (RuntimeException) expected;
                            if (expected instanceof Error) throw (Error) expected;
                        }
                    };
                    try {
                        load.invoke(null, reload);
                        require(expected == null, "Lifecycle swallowed original failure");
                    } catch (InvocationTargetException error) {
                        require(error.getCause() == expected, "Lifecycle replaced original failure");
                    }
                    require(LifecycleProbe.reload == reload, "Reload flag was changed");
                    index.assertEmpty();
                    require(index.may(jar.toFile(), "assets/absent/recipes"), "After-init query must use original path");
                    index.assertEmpty();
                    exits++;
                }
            }
        }
        // Simultaneous queries cannot repopulate a closed recipe window.
        index.begin();
        final CountDownLatch start = new CountDownLatch(1);
        final AtomicReference<Throwable> failure = new AtomicReference<Throwable>();
        List<Thread> threads = new ArrayList<Thread>();
        for (int worker = 0; worker < 4; worker++) {
            Thread thread = new Thread(new Runnable() {
                @Override public void run() {
                    try {
                        start.await();
                        for (int query = 0; query < 200; query++) index.may(jar.toFile(), "assets/absent/recipes");
                    } catch (Throwable error) { failure.compareAndSet(null, error); }
                }
            }, "crafting-index-query");
            threads.add(thread);
            thread.start();
        }
        start.countDown();
        index.clear();
        for (Thread thread : threads) thread.join();
        require(failure.get() == null, "Concurrent query failed: " + failure.get());
        index.assertEmpty();
        LifecycleProbe.action = null;
        return map("real_wrapper_normal_reload_runtime_error_exits", exits,
                "delegate_calls", LifecycleProbe.calls, "same_exception_identity", true,
                "concurrent_after_clear_queries", 800, "retained_index_data", index.state());
    }

    public static void main(String[] arguments) throws Throwable {
        require(arguments.length == 3, "Expected fixtures lifecycle-classes report.json");
        AcceptanceTests tests = new AcceptanceTests();
        Path directory = Paths.get(arguments[0]);
        Map<String, Object> report = map("status", "RUNNING");
        report.put("filesystem", tests.filesystem(directory.resolve("filesystem")));
        report.put("bounds", tests.bounds(directory.resolve("bounds")));
        report.put("lifecycle", tests.lifecycle(directory, Paths.get(arguments[1])));
        report.put("status", "PASS");
        writeJson(Paths.get(arguments[2]), report);
        System.out.println("PASS filesystem/callback/exception parity: " + tests.comparisons + " cases");
        System.out.println("PASS archive/prefix/character bounds; invalid archives fall back; no retained handles");
        System.out.println("PASS actual loadRecipes wrapper: init/reload normal+RuntimeException+Error; zero retained data");
        System.out.println("PASS concurrent clear: 800 queries; inactive empty cache after completion");
    }
}
