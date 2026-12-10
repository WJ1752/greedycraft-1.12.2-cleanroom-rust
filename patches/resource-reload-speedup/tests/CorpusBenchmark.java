import greedycraft.resourcefastpath.ResourcePathScope;
import java.nio.file.*;
import java.util.*;
import java.util.zip.*;

/** Isolated formatting plus real ZipFile probes, including scope allocation/cleanup. */
public final class CorpusBenchmark {
    static volatile long blackhole;
    static final class Query {
        final ZipFile zip;
        final ResourceFastpathVerifier.Location root, metadata;
        Query(ZipFile zip, String[] row, boolean miss) {
            this.zip = zip;
            String path = row[2] + (miss ? ".gc112-absent-7c1611" : "");
            root = new ResourceFastpathVerifier.Location(row[1], path);
            metadata = new ResourceFastpathVerifier.Location(row[1], path + ".mcmeta");
        }
    }
    static long probe(List<Query> queries, ResourceFastpathVerifier.Formatter formatter, boolean patched, int probes) throws Exception {
        long checksum = 0;
        for (Query query : queries) {
            Object previous = patched ? ResourcePathScope.push(query.root) : null;
            try {
                for (int pack = 0; pack < probes; pack++) {
                    ZipEntry root = query.zip.getEntry(formatter.format(query.root));
                    ZipEntry metadata = query.zip.getEntry(formatter.format(query.metadata));
                    checksum += root == null ? 7 : root.getSize() + root.getCrc();
                    checksum += metadata == null ? 11 : metadata.getSize() + metadata.getCrc();
                }
            } finally { if (patched) ResourcePathScope.pop(previous); }
        }
        ResourceFastpathVerifier.check(ResourcePathScopeVerifier.current() == null, "benchmark no retained resources");
        blackhole = checksum;
        return checksum;
    }
    static double timed(List<Query> queries, ResourceFastpathVerifier.Formatter formatter, boolean patched, int probes, long expected) throws Exception {
        long start = System.nanoTime();
        long actual = probe(queries, formatter, patched, probes);
        double elapsed = (System.nanoTime() - start) / 1000000.0;
        ResourceFastpathVerifier.check(actual == expected, "benchmark checksum parity");
        return elapsed;
    }
    static void measure(String name, List<Query> queries, ResourceFastpathVerifier.Fixtures original, ResourceFastpathVerifier.Fixtures patched, int probes) throws Exception {
        long checksum = probe(queries, original.formatter, false, probes);
        for (int i = 0; i < 3; i++) {
            probe(queries, original.formatter, false, probes);
            ResourceFastpathVerifier.check(probe(queries, patched.formatter, true, probes) == checksum, "warmup parity");
        }
        double[] before = new double[5], after = new double[5];
        for (int i = 0; i < before.length; i++) {
            if ((i & 1) == 0) {
                before[i] = timed(queries, original.formatter, false, probes, checksum);
                after[i] = timed(queries, patched.formatter, true, probes, checksum);
            } else {
                after[i] = timed(queries, patched.formatter, true, probes, checksum);
                before[i] = timed(queries, original.formatter, false, probes, checksum);
            }
        }
        Arrays.sort(before); Arrays.sort(after);
        System.out.printf(Locale.ROOT, "BENCH %s queries=%d probes=%d samples=5 original_median_ms=%.3f patched_median_ms=%.3f speedup=%.3fx original_range_ms=%.3f..%.3f patched_range_ms=%.3f..%.3f checksum=%d%n",
                name, queries.size(), probes, before[2], after[2], before[2] / after[2], before[0], before[4], after[0], after[4], checksum);
    }
    public static void main(String[] args) throws Exception {
        Path root = Paths.get(args[0]), here = Paths.get(args[1]);
        ResourceFastpathVerifier.Fixtures original = ResourceFastpathVerifier.fixtures(root, false, 0), patched = ResourceFastpathVerifier.fixtures(root, true, 0);
        Map<String,ZipFile> archives = new LinkedHashMap<>();
        List<Query> hits = new ArrayList<>(), misses = new ArrayList<>();
        try {
            for (String[] row : ResourceFastpathVerifier.queries(here)) {
                ZipFile zip = archives.get(row[0]);
                if (zip == null) { zip = new ZipFile(root.resolve(row[0]).toFile()); archives.put(row[0], zip); }
                hits.add(new Query(zip, row, false)); misses.add(new Query(zip, row, true));
            }
            System.out.println("BENCH setup actual_archives=" + archives.size() + "; timing includes per-lookup scopes and real ZipFile.getEntry; warmed OS ZIP cache; no full reload/game claim");
            measure("single-pack-hit", hits, original, patched, 1);
            measure("eight-pack-probes-hit", hits, original, patched, 8);
            measure("eight-pack-probes-miss", misses, original, patched, 8);
        } finally { for (ZipFile zip : archives.values()) zip.close(); }
        ResourceFastpathVerifier.check(ResourcePathScopeVerifier.current() == null, "benchmark complete cleanup");
        System.out.println("PASS benchmark checksums identical; 0 retained resource/cache references after each scope; all archives closed");
    }
}
