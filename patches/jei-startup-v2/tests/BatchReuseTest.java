package mezz.jei.ingredients;

import java.lang.management.ManagementFactory;
import java.lang.reflect.Field;
import java.util.Collections;
import java.util.concurrent.BlockingQueue;
import mezz.jei.suffixtree.GeneralizedSuffixTree;

/** Isolate the transport allocation burst from tooltip extraction and tree storage. */
public final class BatchReuseTest {
    public static void main(String[] args) throws Exception {
        final int count = 1000000;
        GeneralizedSuffixTree sink = new GeneralizedSuffixTree() {
            @Override public void put(String value, int index) { }
        };
        ParallelSearchIndex.Session session = ParallelSearchIndex.begin(
                sink, Collections.<PrefixedSearchTree>emptyList(), count);
        Field order = session.getClass().getDeclaredField("order");
        order.setAccessible(true);
        Object worker = ((java.util.List<?>) order.get(session)).get(0);
        com.sun.management.ThreadMXBean bean = (com.sun.management.ThreadMXBean) ManagementFactory.getThreadMXBean();
        long thread = Thread.currentThread().getId();
        long before = bean.getThreadAllocatedBytes(thread);
        long start = System.nanoTime();
        for (int i = 0; i < count; i++) ParallelSearchIndex.put(sink, "same immutable text", i);
        ParallelSearchIndex.finish(session, null);
        long allocated = bean.getThreadAllocatedBytes(thread) - before;
        Field batch = worker.getClass().getDeclaredField("batch");
        batch.setAccessible(true);
        if (batch.get(worker) != null) throw new AssertionError("producer batch retained");
        for (String name : new String[] {"queue", "recycled"}) {
            Field field = worker.getClass().getDeclaredField(name); field.setAccessible(true);
            if (!((BlockingQueue<?>) field.get(worker)).isEmpty()) throw new AssertionError(name);
        }
        long oldArrays = ((count + 255L) / 256) * (256 * 8 + 32);
        if (allocated >= oldArrays / 2) throw new AssertionError("batch allocation did not fall: " + allocated);
        System.out.printf(java.util.Locale.ROOT,
                "PASS transport puts=%d ms=%.3f producerAllocatedBytes=%d oldArrayBytesLowerBound=%d savedAtLeast=%d%n",
                count, (System.nanoTime() - start) / 1e6, allocated, oldArrays, oldArrays - allocated);
    }
}
