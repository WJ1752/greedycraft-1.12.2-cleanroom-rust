package offline;

import java.io.File;
import java.io.IOException;
import java.nio.file.FileSystem;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import offline.TestSupport.Process;
import static offline.TestSupport.*;

/** All actual recursive mod JARs; original and patched real method bytecode. */
public final class RealModsBenchmark {
    private static final class Query {
        final Mod mod;
        final String base;
        Query(Archive archive, String base) {
            mod = new Mod(archive.path.toFile(), "offline");
            this.base = base;
        }
    }

    static Map<String, Object> parity(List<Archive> archives, Index index,
            Invoker before, Invoker after, List<Object> inventory) throws Throwable {
        long cases = 0;
        int negatives = 0;
        int positives = 0;
        int fallbacks = 0;
        int filesystems = 0;
        Map<String, Object> groups = map("top-level", 0, "versioned", 0, "nested", 0);
        index.begin();
        for (Archive archive : archives) {
            groups.put(archive.group, ((Number) groups.get(archive.group)).intValue() + 1);
            int archiveCases = 0;
            int archiveNegatives = 0;
            int archivePositives = 0;
            int archiveFallbacks = 0;
            String providerFailure = null;
            FileSystem filesystem = null;
            try { filesystem = FileSystems.newFileSystem(archive.path, (ClassLoader) null); filesystems++; }
            catch (IOException | RuntimeException error) { providerFailure = failure(error); }
            try {
                Mod mod = new Mod(archive.path.toFile(), "offline");
                for (String root : archive.bases()) {
                    for (String base : Arrays.asList(root, root + "/_factories.json", root + "/_constants.json")) {
                        boolean may = index.may(archive.path.toFile(), base);
                        boolean exists = filesystem != null && Files.exists(filesystem.getPath("/" + base));
                        require(!exists || may, "False negative on real archive: " + archive.relative + " " + base);
                        require(filesystem != null || may, "Invalid ZipFS source was hidden: " + archive.relative);
                        if (!may) { negatives++; archiveNegatives++; }
                        else if (exists) { positives++; archivePositives++; }
                        else { fallbacks++; archiveFallbacks++; }
                        if (base.endsWith("/_factories.json"))
                            require(index.factories(archive.path.toFile(), root) == may, "Factories query disagrees");
                        for (boolean unfound : new boolean[] {false, true})
                            for (boolean all : new boolean[] {false, true}) {
                                compare(before, after, mod, base, Pre.TRUE, Process.TRUE, unfound, all);
                                cases++; archiveCases++;
                            }
                    }
                    // Callback failure and early-stop behavior on every actual namespace.
                    for (Process process : new Process[] {Process.FALSE_FILE, Process.NULL_FILE, Process.THROW_FILE}) {
                        compare(before, after, mod, root, Pre.TRUE, process, true, false);
                        cases++; archiveCases++;
                    }
                    for (Pre pre : new Pre[] {Pre.FALSE, Pre.NULL, Pre.THROW}) {
                        compare(before, after, mod, root, pre, Process.TRUE, false, true);
                        cases++; archiveCases++;
                    }
                }
            } finally { if (filesystem != null) filesystem.close(); }
            inventory.add(map("path", archive.relative, "sha256", sha256(archive.path),
                    "size", Files.size(archive.path), "group", archive.group,
                    "asset_namespaces", archive.namespaces, "recipe_namespaces", archive.recipeNamespaces,
                    "zip_error", archive.zipFailure, "zipfs_error", providerFailure,
                    "differential_cases", archiveCases, "negative_queries", archiveNegatives,
                    "positive_queries", archivePositives, "uncertain_queries", archiveFallbacks));
            if (inventory.size() % 100 == 0)
                System.out.println("REAL PARITY progress: " + inventory.size() + "/" + archives.size() + " archives");
        }
        Map<String, Object> peak = index.state();
        index.clear();
        index.assertEmpty();
        return map("archives", archives.size(), "groups", groups, "zipfs_readable_archives", filesystems,
                "ordered_differential_cases", cases, "negative_queries", negatives,
                "positive_queries", positives, "uncertain_queries", fallbacks,
                "false_negatives", 0, "terminal_or_callback_mismatches", 0,
                "state_before_clear", peak, "state_after_clear", index.state());
    }

    private static List<Query> queries(List<Archive> archives, String mode) {
        List<Query> result = new ArrayList<Query>();
        // Factories, constants and recipe-root phases share one recipe-load window.
        for (String suffix : new String[] {"/_factories.json", "/_constants.json", ""}) {
            for (Archive archive : archives) {
                List<String> bases = mode.equals("absent")
                        ? Arrays.asList("assets/" + archive.absent + "/recipes") : archive.bases();
                for (String base : bases) result.add(new Query(archive, base + suffix));
            }
        }
        return result;
    }

    private static long measure(Invoker invoker, Index index, List<Query> workload, boolean indexed) throws Throwable {
        index.clear();
        long start = System.nanoTime();
        if (indexed) index.begin();
        long checksum = 0;
        try {
            for (Query query : workload) {
                boolean value = invoker.call(query.mod, query.base, null, null, false, false);
                checksum = checksum * 31 + (value ? 1 : 0);
            }
        } finally { if (indexed) index.clear(); }
        long elapsed = System.nanoTime() - start;
        sink = checksum;
        index.assertEmpty();
        return elapsed;
    }

    private static Map<String, Object> benchmark(List<Archive> archives, Index index, Invoker before,
            Invoker after, String mode) throws Throwable {
        List<Query> workload = queries(archives, mode);
        List<Long> oldTimes = new ArrayList<Long>();
        List<Long> newTimes = new ArrayList<Long>();
        for (int sample = 0; sample < 3; sample++) {
            long oldNanos;
            long newNanos;
            long oldChecksum;
            long newChecksum;
            if ((sample & 1) == 0) {
                oldNanos = measure(before, index, workload, false); oldChecksum = sink;
                newNanos = measure(after, index, workload, true); newChecksum = sink;
            } else {
                newNanos = measure(after, index, workload, true); newChecksum = sink;
                oldNanos = measure(before, index, workload, false); oldChecksum = sink;
            }
            require(oldChecksum == newChecksum, "Benchmark results differ");
            oldTimes.add(oldNanos); newTimes.add(newNanos);
            System.out.printf(Locale.ROOT, "BENCH %s sample=%d calls=%d original_ns=%d patched_ns=%d speedup=%.6fx%n",
                    mode, sample + 1, workload.size(), oldNanos, newNanos, (double) oldNanos / newNanos);
        }
        List<Long> oldSorted = new ArrayList<Long>(oldTimes);
        List<Long> newSorted = new ArrayList<Long>(newTimes);
        java.util.Collections.sort(oldSorted); java.util.Collections.sort(newSorted);
        return map("mode", mode, "calls_per_sample", workload.size(),
                "samples", 3, "original_ns", oldTimes, "patched_ns", newTimes,
                "original_median_ns", oldSorted.get(1), "patched_median_ns", newSorted.get(1),
                "median_speedup", (double) oldSorted.get(1) / newSorted.get(1),
                "includes_cold_index_and_final_clear", true, "result_checksum_equal", true,
                "retained_state", index.state());
    }

    public static void main(String[] arguments) throws Throwable {
        require(arguments.length == 2, "Expected actual-mods report.json");
        Path root = Paths.get(arguments[0]).toAbsolutePath();
        List<Archive> archives = discover(root);
        require(!archives.isEmpty(), "No real mod jars discovered");
        System.out.println("REAL INVENTORY: " + archives.size() + " recursive JARs in " + root);
        Index index = new Index();
        Invoker before = new Invoker("offline.BeforeCraftingHelper");
        Invoker after = new Invoker("offline.AfterCraftingHelper");
        List<Object> inventory = new ArrayList<Object>();
        Map<String, Object> report = map("status", "RUNNING", "mods_root", root.toString(),
                "java_version", System.getProperty("java.runtime.version"),
                "description", "Offline actual findFiles bytecode; all asset namespaces plus one absent per JAR; "
                        + "factory/constants/root phases; null callbacks in timings; no recipe parsing or startup timing");
        report.put("parity", parity(archives, index, before, after, inventory));
        report.put("inventory", inventory);
        System.out.println("PASS real mod parity: " + ((Map<?, ?>) report.get("parity")).get("ordered_differential_cases")
                + " cases; zero false negatives or callback/exception mismatches");
        // Small warmup only; parity has already exercised the real archive/provider paths.
        for (int warmup = 0; warmup < 1000; warmup++) {
            Mod missing = new Mod(root.resolve("__missing_warmup__.jar").toFile(), "offline");
            before.call(missing, "assets/absent/recipes", null, null, false, false);
            after.call(missing, "assets/absent/recipes", null, null, false, false);
        }
        report.put("benchmarks", Arrays.asList(benchmark(archives, index, before, after, "all-namespaces"),
                benchmark(archives, index, before, after, "absent")));
        // Detect concurrent replacement of mod inputs; record the exact files actually tested.
        List<Archive> current = discover(root);
        require(current.size() == archives.size(), "Real JAR inventory changed during acceptance");
        for (int position = 0; position < archives.size(); position++) {
            Map<?, ?> item = (Map<?, ?>) inventory.get(position);
            require(current.get(position).relative.equals(item.get("path"))
                    && sha256(current.get(position).path).equals(item.get("sha256")),
                    "Real mod changed during acceptance: " + item.get("path"));
        }
        report.put("inventory_unchanged_during_acceptance", true);
        report.put("status", "PASS");
        writeJson(Paths.get(arguments[1]), report);
        System.out.println("PASS real mod inventory hashes unchanged; all measured windows released to zero retained index data");
    }
}
