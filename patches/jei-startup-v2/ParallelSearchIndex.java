package mezz.jei.ingredients;

import java.util.ArrayList;
import java.util.Collection;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.CopyOnWriteArrayList;
import java.lang.reflect.Field;
import mezz.jei.config.Config.SearchMode;
import mezz.jei.suffixtree.GeneralizedSuffixTree;

/** Only immutable strings cross threads. Each tree has exactly one writer. */
public final class ParallelSearchIndex {
    private static final ThreadLocal<Session> CURRENT = new ThreadLocal<Session>();
    private ParallelSearchIndex() {}

    public static Session begin(GeneralizedSuffixTree main, Collection<PrefixedSearchTree> prefixed, int count) {
        Session active = CURRENT.get();
        if (active != null) {
            active.depth++;
            return active;
        }
        Session session = new Session();
        session.prepare(main);
        for (PrefixedSearchTree tree : prefixed) session.prepare(tree.getTree());
        if (count >= 256 && preparePinyinRegistry(main.getClass().getClassLoader())) {
            session.add(main);
            for (PrefixedSearchTree tree : prefixed) {
                if (tree.getMode() != SearchMode.DISABLED) session.add(tree.getTree());
            }
        }
        CURRENT.set(session);
        return session;
    }

    // JEC's trees also register large Glue maps in one static ArrayList.
    // Config refresh is a Client-thread operation; recheck because it replaces this list.
    private static boolean preparePinyinRegistry(ClassLoader loader) {
        try {
            Class<?> glue = Class.forName("me.towdium.jecharacters.match.PinyinTree$Glue", false, loader);
            Field field = glue.getDeclaredField("instances");
            field.setAccessible(true);
            Object current = field.get(null);
            if (!(current instanceof CopyOnWriteArrayList)) {
                field.set(null, new CopyOnWriteArrayList<Object>((Collection<?>) current));
            }
            return true;
        } catch (ClassNotFoundException absent) {
            return true;
        } catch (ReflectiveOperationException incompatible) {
            return false;
        } catch (SecurityException inaccessible) {
            return false;
        }
    }

    public static void put(GeneralizedSuffixTree tree, String value, int index) {
        Session session = CURRENT.get();
        Worker worker = session == null ? null : session.workers.get(tree);
        if (worker == null) tree.put(value, index);
        else worker.put(value, index);
    }

    public static void finish(Session session, Throwable original) {
        if (--session.depth != 0) return;
        CURRENT.remove();
        Throwable failure = null;
        boolean interrupted = Thread.interrupted();
        // Finish every worker even when extraction or another worker failed.
        for (Worker worker : session.order) {
            try { worker.end(); }
            catch (Throwable t) { if (failure == null) failure = t; else if (failure != t) failure.addSuppressed(t); }
        }
        for (Worker worker : session.order) {
            for (;;) {
                try { worker.thread.join(); break; }
                catch (InterruptedException e) { interrupted = true; }
            }
            if (worker.failure != null && worker.failure != failure) {
                if (failure == null) failure = worker.failure;
                else failure.addSuppressed(worker.failure);
            }
        }
        for (CompactSearchTree tree : session.compact) {
            try { if (!session.workers.containsKey(tree)) tree.finishBatch(); }
            catch (Throwable t) { if (failure == null) failure = t; else if (failure != t) failure.addSuppressed(t); }
        }
        session.compact.clear();
        session.workers.clear();
        session.order.clear();
        if (interrupted || Thread.interrupted()) Thread.currentThread().interrupt();
        if (failure != null) {
            if (original != null) { if (failure != original) original.addSuppressed(failure); }
            else rethrow(failure);
        }
    }

    private static void rethrow(Throwable t) {
        if (t instanceof Error) throw (Error) t;
        if (t instanceof RuntimeException) throw (RuntimeException) t;
        throw new IllegalStateException("JEI search indexing failed", t);
    }

    public static final class Session {
        private final IdentityHashMap<GeneralizedSuffixTree, Worker> workers = new IdentityHashMap<GeneralizedSuffixTree, Worker>();
        private final List<Worker> order = new ArrayList<Worker>();
        private final List<CompactSearchTree> compact = new ArrayList<CompactSearchTree>();
        private int depth = 1;
        private void prepare(GeneralizedSuffixTree tree) {
            if (tree instanceof CompactSearchTree && !compact.contains(tree)) {
                CompactSearchTree wrapped = (CompactSearchTree) tree;
                wrapped.beginBatch();
                compact.add(wrapped);
            }
        }
        private void add(GeneralizedSuffixTree tree) {
            if (!workers.containsKey(tree)) {
                Worker worker = new Worker(tree, order.size());
                workers.put(tree, worker);
                order.add(worker);
            }
        }
    }

    private static final class Batch {
        final String[] values = new String[256];
        final int[] indices = new int[256];
        int size;
    }

    private static final class Worker implements Runnable {
        private static final Batch END = new Batch();
        final GeneralizedSuffixTree tree;
        final ArrayBlockingQueue<Batch> queue = new ArrayBlockingQueue<Batch>(8);
        final ArrayBlockingQueue<Batch> recycled = new ArrayBlockingQueue<Batch>(10);
        final Thread thread;
        volatile Throwable failure;
        Batch batch = new Batch();
        Worker(GeneralizedSuffixTree tree, int number) {
            this.tree = tree;
            thread = new Thread(this, "JEI-search-index-" + number);
            thread.setDaemon(true);
            thread.start();
        }
        void put(String value, int index) {
            if (failure != null) rethrow(failure);
            int offset = batch.size++;
            batch.values[offset] = value;
            batch.indices[offset] = index;
            if (batch.size == batch.values.length) {
                publish(batch);
                batch = recycled.poll();
                if (batch == null) batch = new Batch();
            }
        }
        void publish(Batch next) {
            boolean interrupted = false;
            try {
                for (;;) {
                    if (failure != null) rethrow(failure);
                    try { if (queue.offer(next, 20, TimeUnit.MILLISECONDS)) return; }
                    catch (InterruptedException e) { interrupted = true; }
                }
            } finally { if (interrupted) Thread.currentThread().interrupt(); }
        }
        void end() {
            if (batch.size != 0) publish(batch);
            batch = null;
            publish(END);
        }
        public void run() {
            try {
                for (;;) {
                    Batch next = queue.take();
                    if (next == END) return;
                    try {
                        for (int i = 0; i < next.size; i++) {
                            String value = next.values[i];
                            next.values[i] = null;
                            tree.put(value, next.indices[i]);
                        }
                    } finally {
                        java.util.Arrays.fill(next.values, null);
                        next.size = 0;
                        recycled.offer(next);
                    }
                }
            } catch (Throwable t) { failure = t; }
            finally {
                try {
                    // Release each text dictionary without waiting for slower prefixes.
                    if (tree instanceof CompactSearchTree) ((CompactSearchTree) tree).finishBatch();
                } catch (Throwable t) {
                    if (failure == null) failure = t;
                    else if (failure != t) failure.addSuppressed(t);
                }
                queue.clear();
                recycled.clear();
            }
        }
    }
}
