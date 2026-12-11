package mezz.jei.ingredients;

import java.util.*;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import mezz.jei.config.Config.SearchMode;
import mezz.jei.suffixtree.GeneralizedSuffixTree;
import it.unimi.dsi.fastutil.ints.IntSet;

public final class ParallelSearchTest {
    static final int N = 20048, TREES = 7;
    static volatile long sink;
    static final Thread CLIENT = Thread.currentThread();
    static final class Recording extends GeneralizedSuffixTree {
        final GeneralizedSuffixTree delegate;
        final List<String> calls = new ArrayList<String>();
        Thread writer;
        int last = -1;
        Recording(GeneralizedSuffixTree delegate) { this.delegate = delegate; }
        public void put(String s, int i) {
            if (writer == null) writer = Thread.currentThread();
            check(writer == Thread.currentThread(), "multiple writers");
            check(i >= last, "decreasing index"); last = i;
            calls.add(i + ":" + s);
            delegate.put(s, i);
        }
        public IntSet search(String s) { return delegate.search(s); }
    }
    static void check(boolean ok, String message) { if (!ok) throw new AssertionError(message); }
    static Recording[] trees(boolean pinyin) throws Exception {
        Recording[] result = new Recording[TREES];
        for (int t = 0; t < TREES; t++) result[t] = new Recording(pinyin
            ? (GeneralizedSuffixTree) Class.forName("me.towdium.jecharacters.transform.transformers.TransformerJei$FakeTree").newInstance()
            : new GeneralizedSuffixTree());
        return result;
    }
    static List<PrefixedSearchTree> prefixes(Recording[] trees) {
        List<PrefixedSearchTree> result = new ArrayList<PrefixedSearchTree>();
        for (int t = 1; t < TREES; t++) result.add(new PrefixedSearchTree(trees[t], e -> Collections.<String>emptyList(), () -> SearchMode.ENABLED));
        return result;
    }
    static String extract(int i, int t) {
        check(Thread.currentThread() == CLIENT, "off-thread string extraction");
        return "\u94dc\u94c1\u91d1" + t + Integer.toString(i % 4096, 36);
    }
    static long run(Recording[] trees, boolean parallel, int count) {
        long start = System.nanoTime();
        ParallelSearchIndex.Session session = parallel ? ParallelSearchIndex.begin(trees[0], prefixes(trees), count) : null;
        Throwable original = null;
        try {
            for (int i = 0; i < count; i++) {
                // Deterministic pure CPU stand-in for Client-thread tooltip extraction.
                long value = i;
                for (int k = 0; k < 600; k++) value = value * 2862933555777941757L + 3037000493L;
                sink = value;
                for (int t = 0; t < TREES; t++) {
                    String s = extract(i, t);
                    if (parallel) ParallelSearchIndex.put(trees[t], s, i);
                    else trees[t].put(s, i);
                    if ((i & 31) == 0) {
                        if (parallel) ParallelSearchIndex.put(trees[t], "a" + s, i);
                        else trees[t].put("a" + s, i);
                    }
                }
            }
        } catch (Throwable t) { original = t; throw t; }
        finally { if (parallel) ParallelSearchIndex.finish(session, original); }
        return System.nanoTime() - start;
    }
    static void differential(boolean pinyin) throws Exception {
        Recording[] warm = trees(pinyin); run(warm, false, 700); run(trees(pinyin), true, 700);
        Recording[] sequential = trees(pinyin), parallel = trees(pinyin);
        long a = run(sequential, false, N), b = run(parallel, true, N);
        String[] queries = {"0", "1", "12", "a", "zzzzzz", "tong", "tie", "jin", "\u94dc", "0ab"};
        int checks = 0, puts = 0;
        for (int t = 0; t < TREES; t++) {
            check(sequential[t].calls.equals(parallel[t].calls), "insertion sequence differs");
            check(parallel[t].writer != CLIENT, "tree did not use worker");
            puts += parallel[t].calls.size();
            for (String query : queries) {
                check(sequential[t].search(query).equals(parallel[t].search(query)), "search differs: " + query);
                checks++;
            }
        }
        if (pinyin) check(parallel[0].search("tong").size() == N, "pinyin lookup inactive");
        System.out.printf(Locale.ROOT, "%s: elements=%d trees=%d exact_puts=%d search_checks=%d mismatches=0 sequential_ms=%.3f parallel_ms=%.3f speedup=%.3fx%n", pinyin ? "JEC FakeTree/PinyinTree" : "JEI GeneralizedSuffixTree", N, TREES, puts, checks, a/1e6, b/1e6, (double)a/b);
    }
    static void edges() throws Exception {
        Class<?> glue = Class.forName("me.towdium.jecharacters.match.PinyinTree$Glue");
        java.lang.reflect.Field registry = glue.getDeclaredField("instances");
        registry.setAccessible(true);
        Recording[] chinese = trees(true);
        ParallelSearchIndex.Session promoted = ParallelSearchIndex.begin(chinese[0], prefixes(chinese), 512);
        check(registry.get(null) instanceof java.util.concurrent.CopyOnWriteArrayList, "shared JEC registry unsafe");
        int registrations = ((List<?>) registry.get(null)).size();
        String alphabet = "天地玄黄宇宙洪荒日月盈昃辰宿列张寒来暑往秋收冬藏";
        for (int i = 0; i < 512; i++) for (Recording tree : chinese) ParallelSearchIndex.put(tree, alphabet.charAt(i % alphabet.length()) + Integer.toString(i, 36), i);
        ParallelSearchIndex.finish(promoted, null);
        check(((List<?>) registry.get(null)).size() >= registrations + TREES, "JEC shared registrations lost");
        GeneralizedSuffixTree failing = new GeneralizedSuffixTree() {
            public void put(String s, int i) { throw new IllegalArgumentException("worker-test"); }
        };
        ParallelSearchIndex.Session session = ParallelSearchIndex.begin(failing, Collections.<PrefixedSearchTree>emptyList(), N);
        ParallelSearchIndex.put(failing, "x", 0);
        boolean raised = false;
        try { ParallelSearchIndex.finish(session, null); }
        catch (IllegalArgumentException e) { raised = e.getMessage().equals("worker-test"); }
        check(raised, "worker exception lost");
        final CountDownLatch inserted = new CountDownLatch(1);
        GeneralizedSuffixTree overlap = new GeneralizedSuffixTree() {
            public void put(String s, int i) { inserted.countDown(); }
        };
        session = ParallelSearchIndex.begin(overlap, Collections.<PrefixedSearchTree>emptyList(), N);
        for (int i = 0; i < 256; i++) ParallelSearchIndex.put(overlap, "x", i);
        check(inserted.await(2, TimeUnit.SECONDS), "indexing did not overlap extraction");
        Thread.currentThread().interrupt();
        ParallelSearchIndex.finish(session, null);
        check(Thread.interrupted(), "interrupt not restored");
        GeneralizedSuffixTree sync = new GeneralizedSuffixTree() {
            public void put(String s, int i) { check(Thread.currentThread() == CLIENT, "small input moved off thread"); }
        };
        session = ParallelSearchIndex.begin(sync, Collections.<PrefixedSearchTree>emptyList(), 1);
        ParallelSearchIndex.put(sync, "x", 0); ParallelSearchIndex.finish(session, null);
        for (Thread t : Thread.getAllStackTraces().keySet()) check(!t.getName().startsWith("JEI-search-index-"), "worker leaked");
        System.out.println("Edge cases: JEC shared-registry promotion, exception propagation, overlap, interrupts, small input, worker cleanup PASS");
    }
    public static void main(String[] args) throws Exception { differential(false); differential(true); edges(); }
}
