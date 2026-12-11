package mezz.jei.ingredients;

import java.lang.reflect.Field;
import java.util.*;
import it.unimi.dsi.fastutil.ints.IntSet;
import mezz.jei.suffixtree.GeneralizedSuffixTree;
import mezz.jei.config.Config.SearchMode;

public final class CompactSearchTest {
    static final int N = 24000;
    static GeneralizedSuffixTree tree(boolean pinyin) throws Exception {
        return pinyin ? (GeneralizedSuffixTree) Class.forName(
            "me.towdium.jecharacters.transform.transformers.TransformerJei$FakeTree").newInstance()
            : new GeneralizedSuffixTree();
    }
    static void check(boolean ok, String text) { if (!ok) throw new AssertionError(text); }
    static void fill(GeneralizedSuffixTree tree) {
        for (int i = 0; i < N; i++) {
            tree.put("铜铁 common tooltip " + i % 32, i);
            tree.put("mod name " + i % 8, i);
            if (i % 7 == 0) tree.put("unique variant " + i, i);
            if (i % 5 == 0) tree.put("铜铁 common tooltip " + i % 32, i);
        }
    }
    public static void main(String[] args) throws Exception {
        for (boolean pinyin : new boolean[] {false, true}) {
            GeneralizedSuffixTree original = tree(pinyin);
            CompactSearchTree compact = (CompactSearchTree) CompactSearchTree.wrap(tree(pinyin));
            long start = System.nanoTime(); fill(original); double oldMs = (System.nanoTime() - start) / 1e6;
            compact.beginBatch();
            start = System.nanoTime(); fill(compact); compact.finishBatch(); double newMs = (System.nanoTime() - start) / 1e6;
            int queries = 0;
            List<String> search = new ArrayList<String>(Arrays.asList("", "common", "c", "tooltip", "mod", "铜", "tie", "tong", "tongtie", "tt", "unique", "variant 7", "absent", "32", "240"));
            Random rng = new Random(11225);
            for (int i = 0; i < 300; i++) search.add(String.valueOf(rng.nextInt(N)));
            for (String query : search) {
                check(original.search(query).equals(compact.search(query)), "query differs " + query + " pinyin=" + pinyin);
                queries++;
            }
            // Same ingredient can have distinct texts; aliases must never leak between them.
            check(original.getHighestIndex() == compact.getHighestIndex(), "highest index");
            Field dict = CompactSearchTree.class.getDeclaredField("building"); dict.setAccessible(true);
            check(dict.get(compact) == null, "startup strings retained");
            for (int i = N; i < N + 10; i++) {
                original.put("runtime extra " + i, i); compact.put("runtime extra " + i, i);
            }
            compact.beginBatch();
            for (int i = N + 10; i < N + 20; i++) {
                original.put("second batch copper", i); compact.put("second batch copper", i);
            }
            compact.finishBatch();
            for (String query : new String[] {"runtime", "extra", "second", "copper", "铜", "tong"})
                check(original.search(query).equals(compact.search(query)), "runtime update " + query);
            original.trimToSize(); compact.trimToSize();
            original.put("post trim", N + 20); compact.put("post trim", N + 20);
            check(original.search("trim").equals(compact.search("trim")), "post trim update");
            try { compact.put("bad", 0); throw new AssertionError("decreasing accepted"); }
            catch (IllegalStateException expected) { }
            long oldBytes = GraphSize.retained(original), newBytes = GraphSize.retained(compact);
            System.out.printf(Locale.ROOT, "PASS compact pinyin=%s exactQueries=%d oldMs=%.3f newMs=%.3f speedup=%.3f retainedBefore=%d retainedAfter=%d saved=%d%n",
                    pinyin, queries, oldMs, newMs, oldMs / newMs, oldBytes, newBytes, oldBytes - newBytes);
        }
        CompactSearchTree wrapped = (CompactSearchTree) CompactSearchTree.wrap(tree(true));
        ParallelSearchIndex.Session session = ParallelSearchIndex.begin(wrapped, Collections.<PrefixedSearchTree>emptyList(), 1000);
        Throwable failure = new IllegalStateException("extraction failure");
        for (int i = 0; i < 1000; i++) ParallelSearchIndex.put(wrapped, "repeat", i);
        ParallelSearchIndex.finish(session, failure);
        Field dict = CompactSearchTree.class.getDeclaredField("building"); dict.setAccessible(true);
        check(dict.get(wrapped) == null, "error path retained dictionary");
        check(wrapped.search("repeat").size() == 1000, "parallel postings");
        for (Thread thread : Thread.getAllStackTraces().keySet())
            check(!thread.getName().startsWith("JEI-search-index-"), "worker leak");
        final Thread client = Thread.currentThread();
        GeneralizedSuffixTree required = new GeneralizedSuffixTree() {
            public void put(String value, int index) {
                check(Thread.currentThread() != client, "REQUIRE_PREFIX remained serial");
                super.put(value, index);
            }
        };
        GeneralizedSuffixTree disabled = new GeneralizedSuffixTree() {
            public void put(String value, int index) {
                check(Thread.currentThread() == client, "DISABLED acquired a worker");
            }
        };
        List<PrefixedSearchTree> prefixes = Arrays.asList(
            new PrefixedSearchTree(required, e -> Collections.<String>emptyList(), () -> SearchMode.REQUIRE_PREFIX),
            new PrefixedSearchTree(disabled, e -> Collections.<String>emptyList(), () -> SearchMode.DISABLED));
        session = ParallelSearchIndex.begin(new GeneralizedSuffixTree(), prefixes, 1000);
        ParallelSearchIndex.put(required, "prefixed", 0);
        ParallelSearchIndex.put(disabled, "disabled direct fallback", 0);
        ParallelSearchIndex.finish(session, null);
        check(required.search("prefix").contains(0), "required prefix result");
        System.out.println("PASS compact session releases dictionary and workers on extraction failure");
        System.out.println("PASS REQUIRE_PREFIX parallel construction and DISABLED synchronous fallback");
    }
}
