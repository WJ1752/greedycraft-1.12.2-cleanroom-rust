package mezz.jei.ingredients;

import java.util.Locale;
import mezz.jei.suffixtree.GeneralizedSuffixTree;

public final class NativeTreeSizeTest {
    public static void main(String[] args) throws Exception {
        GeneralizedSuffixTree tree = new GeneralizedSuffixTree();
        long start = System.nanoTime();
        for (int i = 0; i < 16000; i++) tree.put("resource variant " + i + " named copper_" + Integer.toString(i * 21331, 36), i);
        double ms = (System.nanoTime() - start) / 1e6;
        long before = GraphSize.retained(tree);
        tree.trimToSize();
        tree.put("runtime new edge", 16000);
        if (!tree.search("runtime").contains(16000)) throw new AssertionError("trim update");
        long after = GraphSize.retained(tree);
        System.out.printf(Locale.ROOT, "PASS nativeNode case=%s buildMs=%.3f graphBeforeTrim=%d graphAfterTrimAndRuntime=%d%n", args[0], ms, before, after);
    }
}
