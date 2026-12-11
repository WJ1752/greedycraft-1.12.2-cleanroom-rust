package top.outlands.foundation.boot;

import java.io.File;
import java.io.IOException;
import java.net.JarURLConnection;
import java.net.URL;
import java.net.URLClassLoader;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Enumeration;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Set;
import java.util.StringTokenizer;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.ConcurrentHashMap;
import java.util.jar.Attributes;
import java.util.jar.JarFile;
import java.util.jar.Manifest;
import java.util.stream.Stream;

/**
 * Directory-to-candidate index, not a second resource URL implementation.
 * The JDK still selects the effective MR entry and encodes every returned URL.
 * Existing JARs must remain immutable for the lifetime of their class loader.
 */
public final class JarResourceIndex extends URLClassLoader {
    private static final Slot[] NO_SLOTS = new Slot[0];

    private final List<Slot> slots = new ArrayList<>();
    private final Set<String> visited = new HashSet<>();
    private Map<String, Slot[]> byDirectory = new ConcurrentHashMap<>();
    private volatile Snapshot snapshot;
    private volatile boolean delegate;
    private volatile boolean closed;
    private String fallbackReason;

    public JarResourceIndex(URL[] urls) {
        super(urls, null);
        // Only the initial central-directory reads are parallel. Registration,
        // manifest traversal and publication always follow URLClassPath order.
        int workers = Math.min(8, Math.max(1, Runtime.getRuntime().availableProcessors()));
        ExecutorService pool = urls.length > 1 ? Executors.newFixedThreadPool(workers) : null;
        Map<String, Future<Scan>> pending = new LinkedHashMap<>();
        try {
            if (pool != null) {
                for (URL url : urls) {
                    String key = key(url);
                    if (!pending.containsKey(key)) pending.put(key, pool.submit(() -> scan(url)));
                }
            }
            for (URL url : urls) append(url, pending);
            publish(0);
        } finally {
            if (pool != null) pool.shutdown();
        }
    }

    @Override
    public synchronized void addURL(URL url) {
        if (closed || url == null) return;
        int previous = getURLs().length;
        super.addURL(url);
        if (previous == getURLs().length) return;
        int firstNewSlot = slots.size();
        append(url, Collections.emptyMap());
        publish(firstNewSlot);
    }

    private void append(URL url, Map<String, Future<Scan>> pending) {
        append(url, pending, Collections.emptyMap(), null);
    }

    private void append(URL url, Map<String, Future<Scan>> pending,
            Map<String, ArrayDeque<Slot>> reusable, Slot appeared) {
        String key = key(url);
        if (visited.contains(key)) return;
        ArrayDeque<Slot> previous = reusable.get(key);
        Slot old = previous == null || previous.isEmpty() ? null : previous.removeFirst();
        Scan scan;
        Future<Scan> future = pending.get(key);
        try {
            scan = old != null && old != appeared ? old.scan : future == null ? scan(url) : future.get();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            scan = Scan.unindexed();
        } catch (ExecutionException e) {
            scan = Scan.unindexed();
        }
        // Unsuccessful URLClassPath loaders are NOT in its lmap: a duplicate
        // missing URL later in the traversal remains an independent attempt.
        if (!scan.missing) visited.add(key);
        Slot slot = new Slot(url, slots.size(), scan, old);
        slots.add(slot);
        for (URL child : scan.classPath) append(child, pending, reusable, appeared);
    }

    private void fallback(String reason) {
        if (!delegate) fallbackReason = reason;
        delegate = true;
    }

    private void publish(int firstNewSlot) {
        Map<String, List<Slot>> candidates = new HashMap<>();
        List<Slot> unindexed = new ArrayList<>();
        List<Slot> missing = new ArrayList<>();
        for (Slot slot : slots) {
            if (slot.scan.unindexed) unindexed.add(slot);
            if (slot.scan.missing) missing.add(slot);
            if (slot.urlOrder >= firstNewSlot) {
                for (String directory : slot.scan.directories) {
                    candidates.computeIfAbsent(directory, ignored -> new ArrayList<>()).add(slot);
                }
            }
        }
        candidates.forEach((name, list) -> {
            Slot[] previous = byDirectory.get(name);
            if (previous == null) byDirectory.put(name, list.toArray(NO_SLOTS));
            else {
                Slot[] next = java.util.Arrays.copyOf(previous, previous.length + list.size());
                for (int i = 0; i < list.size(); i++) next[previous.length + i] = list.get(i);
                byDirectory.put(name, next);
            }
        });
        // Map arrays only grow, and are individually immutable. Readers filter
        // them by the published generation size, so concurrent addURL cannot
        // expose a new JAR ahead of its preceding manifest/directory slots.
        snapshot = new Snapshot(byDirectory, slots.toArray(NO_SLOTS), unindexed.toArray(NO_SLOTS),
                missing.toArray(NO_SLOTS), slots.size());
    }

    private void rebuild(Slot appeared) {
        Map<String, ArrayDeque<Slot>> reusable = new HashMap<>();
        for (Slot slot : slots) reusable.computeIfAbsent(key(slot.url), ignored -> new ArrayDeque<>()).add(slot);
        slots.clear();
        visited.clear();
        byDirectory = new ConcurrentHashMap<>();
        // Replay URL order, retaining each discarded missing occurrence and
        // existing JDK loader. Only the appeared URL and new dependencies scan.
        for (URL url : getURLs()) append(url, Collections.emptyMap(), reusable, appeared);
        publish(0);
        fallback("previously missing Class-Path URL appeared: " + appeared.url);
    }

    private static String key(URL url) {
        // Match URLUtil.urlNoFragString without resolving hosts or normalizing
        // dot segments/percent escapes, including handler-specific default ports.
        StringBuilder key = new StringBuilder();
        String protocol = url.getProtocol();
        if (protocol != null) key.append(protocol.toLowerCase(java.util.Locale.ROOT)).append("://");
        String host = url.getHost();
        if (host != null) {
            key.append(host.toLowerCase(java.util.Locale.ROOT));
            int port = url.getPort() == -1 ? url.getDefaultPort() : url.getPort();
            if (port != -1) key.append(':').append(port);
        }
        if (url.getFile() != null) key.append(url.getFile());
        return key.toString();
    }

    private static Scan scan(URL url) {
        return scan(url, true);
    }

    private static Scan scan(URL url, boolean indexEntries) {
        try {
            if ("jar".equals(url.getProtocol()) && url.getFile().endsWith("!/")) {
                // JDK 25 unwraps default-handler archive roots before expanding
                // their manifest. Retain this URL/handler in its unindexed slot.
                if (url.openConnection() instanceof JarURLConnection connection) {
                    Scan archive = scan(connection.getJarFileURL(), false);
                    if (archive.missing) return archive;
                    return new Scan(new String[0], archive.classPath, true, false,
                            archive.multiRelease, null, null);
                }
            }
            if (!"file".equals(url.getProtocol()) || !url.getHost().isEmpty()
                    || url.getPort() != -1 || url.getQuery() != null || url.getRef() != null) {
                return Scan.unindexed();
            }
            // FileLoader chooses directories by trailing slash, not isDirectory.
            if (url.getFile().endsWith("/")) return Scan.unindexed();
            File file = new File(url.toURI());
            if (!file.exists()) return Scan.missing(file);
            String lower = file.getName().toLowerCase(java.util.Locale.ROOT);
            boolean indexed = indexEntries && (lower.endsWith(".jar") || lower.endsWith(".zip"));
            Set<String> directories = new HashSet<>();
            List<URL> classPath = new ArrayList<>();
            boolean multiRelease;
            EntryFilter filter;
            // Match JDK 25 JarLoader, including jdk.util.jar.version and
            // jdk.util.jar.enableMultiRelease. INDEX.LIST is inert on JDK 25.
            try (JarFile jar = new JarFile(file, true, JarFile.OPEN_READ, JarFile.runtimeVersion())) {
                filter = indexed ? new EntryFilter(jar.size()) : null;
                if (indexed) jar.stream().forEach(entry -> addEntry(directories, filter, entry.getName()));
                multiRelease = jar.isMultiRelease();
                if (indexed && multiRelease) {
                    try (Stream<java.util.jar.JarEntry> effective = jar.versionedStream()) {
                        effective.forEach(entry -> addEntry(directories, filter, entry.getName()));
                    }
                }
                Manifest manifest = jar.getManifest();
                if (manifest != null) {
                    String value = manifest.getMainAttributes().getValue(Attributes.Name.CLASS_PATH);
                    if (value != null) {
                        StringTokenizer tokens = new StringTokenizer(value);
                        while (tokens.hasMoreTokens()) {
                            String token = tokens.nextToken();
                            URL child = new URL(url, token);
                            // JarLoader.tryResolveFile ignores explicit non-file
                            // schemes unless the VM disables the URL check.
                            if (token.indexOf(':') >= 0 && !"file".equalsIgnoreCase(child.getProtocol())) {
                                String property = System.getProperty("jdk.net.URLClassPath.disableClassPathURLCheck");
                                if ("true".equals(property) || "".equals(property)) {
                                    return Scan.unindexed();
                                }
                                continue;
                            }
                            classPath.add(child);
                        }
                    }
                }
            }
            return new Scan(directories.toArray(new String[0]), classPath.toArray(new URL[0]),
                    !indexed, false, multiRelease, null, filter);
        } catch (Exception e) {
            return Scan.unindexed();
        }
    }

    private static void addEntry(Set<String> directories, EntryFilter filter, String name) {
        directories.add(directory(name));
        filter.add(name);
        // ZipFile.getEntry("a/b") may return the directory entry "a/b/".
        if (name.endsWith("/")) {
            String alias = name.substring(0, name.length() - 1);
            directories.add(directory(alias));
            filter.add(alias);
        }
    }

    private static String directory(String name) {
        return name.substring(0, name.lastIndexOf('/') + 1);
    }

    @Override
    public URL findResource(String name) {
        if (name == null) return super.findResource(name);
        while (!closed) {
            Snapshot state = snapshot;
            Result result = nextResource(state, name, 0);
            if (state == snapshot) return result.url;
        }
        return null;
    }

    @Override
    public Enumeration<URL> findResources(String name) throws IOException {
        if (name == null) return super.findResources(name);
        // Lazy, caches one next element, and observes subsequently added URLs.
        return new Enumeration<URL>() {
            private int cursor;
            private URL next;

            @Override
            public boolean hasMoreElements() {
                if (next != null) return true;
                while (!closed) {
                    Snapshot state = snapshot;
                    Result result = nextResource(state, name, cursor);
                    if (state != snapshot) continue;
                    cursor = result.cursor;
                    next = result.url;
                    break;
                }
                return next != null;
            }

            @Override
            public URL nextElement() {
                if (!hasMoreElements()) throw new NoSuchElementException();
                URL value = next;
                next = null;
                return value;
            }
        };
    }

    private Result nextResource(Snapshot state, String name, int from) {
        boolean ordered = delegate;
        Slot[] candidates = ordered ? state.ordered : state.byDirectory.get(directory(name));
        if (candidates == null) candidates = NO_SLOTS;
        Slot[] unindexedSlots = ordered ? NO_SLOTS : state.unindexed;
        int limit = candidates.length;
        while (limit > 0 && candidates[limit - 1].urlOrder >= state.size) limit--;
        int jar = 0;
        int unindexed = 0;
        int hash = EntryFilter.hash(name);
        while (jar < limit && candidates[jar].urlOrder < from) jar++;
        while (unindexed < unindexedSlots.length && unindexedSlots[unindexed].urlOrder < from) unindexed++;
        while (jar < limit || unindexed < unindexedSlots.length) {
            Slot slot;
            if (unindexed == unindexedSlots.length || (jar < limit
                    && candidates[jar].urlOrder < unindexedSlots[unindexed].urlOrder)) slot = candidates[jar++];
            else slot = unindexedSlots[unindexed++];
            if (slot.scan.filter != null && !slot.scan.filter.mightContain(hash)) continue;
            if (!checkMissing(state, slot.urlOrder)) return new Result(null, from);
            URL url = slot.findResource(name);
            if (url != null) return new Result(url, slot.urlOrder + 1);
        }
        checkMissing(state, state.size);
        return new Result(null, state.size);
    }

    private boolean checkMissing(Snapshot state, int through) {
        int first = state.firstMissing;
        if (first == state.missing.length || state.missing[first].urlOrder > through) return true;
        synchronized (this) {
            if (state != snapshot) return false;
            while (state.firstMissing < state.missing.length) {
                Slot slot = state.missing[state.firstMissing];
                if (slot.urlOrder > through) break;
                if (!slot.missingResolved) {
                    if (slot.scan.missingFile.exists()) {
                        rebuild(slot);
                        return false;
                    }
                    slot.missingResolved = true;
                }
                state.firstMissing++;
            }
        }
        return true;
    }

    @Override
    public synchronized void close() throws IOException {
        if (closed) return;
        closed = true;
        IOException failure = null;
        for (Slot slot : slots) {
            if (slot.loader == null) continue;
            try {
                slot.loader.close();
            } catch (IOException e) {
                if (failure == null) failure = e;
                else failure.addSuppressed(e);
            }
        }
        try {
            super.close();
        } catch (IOException e) {
            if (failure == null) failure = e;
            else failure.addSuppressed(e);
        }
        if (failure != null) throw failure;
    }

    /** Diagnostic counters; never on the lookup path. */
    public synchronized String statistics() {
        int jars = 0, mr = 0, references = 0;
        long filterBytes = 0;
        for (Slot slot : slots) {
            if (slot.scan.directories.length != 0) jars++;
            if (slot.scan.multiRelease) mr++;
            references += slot.scan.classPath.length;
            if (slot.scan.filter != null) filterBytes += slot.scan.filter.words.length * 8L;
        }
        return "roots=" + getURLs().length + ",slots=" + slots.size() + ",jars=" + jars
                + ",directories=" + snapshot.byDirectory.size() + ",mr=" + mr
                + ",classPathReferences=" + references + ",missing=" + snapshot.missing.length
                + ",unindexed=" + snapshot.unindexed.length
                + ",filterBytes=" + filterBytes
                + ",delegate=" + delegate + (fallbackReason == null ? "" : ",reason=" + fallbackReason);
    }

    private static final class Scan {
        final String[] directories;
        final URL[] classPath;
        final boolean unindexed;
        final boolean missing;
        final boolean multiRelease;
        final File missingFile;
        final EntryFilter filter;

        Scan(String[] directories, URL[] classPath, boolean unindexed, boolean missing,
                boolean multiRelease, File missingFile, EntryFilter filter) {
            this.directories = directories;
            this.classPath = classPath;
            this.unindexed = unindexed;
            this.missing = missing;
            this.multiRelease = multiRelease;
            this.missingFile = missingFile;
            this.filter = filter;
        }

        static Scan unindexed() {
            return new Scan(new String[0], new URL[0], true, false, false, null, null);
        }

        static Scan missing(File file) {
            return new Scan(new String[0], new URL[0], false, true, false, file, null);
        }
    }

    /** Negative-only Bloom filter. A collision always falls through to the JDK. */
    private static final class EntryFilter {
        final long[] words;
        final int mask;

        EntryFilter(int entries) {
            int bits = 64;
            while (bits < entries * 16L && bits < (1 << 27)) bits <<= 1;
            words = new long[bits >>> 6];
            mask = bits - 1;
        }

        static int hash(String name) {
            int hash = name.hashCode();
            hash ^= hash >>> 16;
            hash *= 0x85ebca6b;
            hash ^= hash >>> 13;
            hash *= 0xc2b2ae35;
            return hash ^ (hash >>> 16);
        }

        void add(String name) {
            int hash = hash(name);
            int step = Integer.rotateLeft(hash, 15) | 1;
            for (int i = 0; i < 3; i++, hash += step) {
                int bit = hash & mask;
                words[bit >>> 6] |= 1L << bit;
            }
        }

        boolean mightContain(int hash) {
            int step = Integer.rotateLeft(hash, 15) | 1;
            for (int i = 0; i < 3; i++, hash += step) {
                int bit = hash & mask;
                if ((words[bit >>> 6] & (1L << bit)) == 0) return false;
            }
            return true;
        }
    }

    private static final class Slot {
        final URL url;
        final int urlOrder;
        final Scan scan;
        final URLClassLoader loader;
        final String jarPrefix;
        boolean missingResolved;

        Slot(URL url, int urlOrder, Scan scan, Slot old) {
            this.url = url;
            this.urlOrder = urlOrder;
            this.scan = scan;
            loader = old != null && old.scan == scan ? old.loader
                    : scan.missing ? null : new URLClassLoader(new URL[]{url}, null);
            missingResolved = old != null && old.scan == scan && old.missingResolved;
            jarPrefix = "jar".equals(url.getProtocol()) && url.getFile().endsWith("!/")
                    ? "jar:" + url.getFile() : "jar:" + url.toExternalForm() + "!/";
        }

        URL findResource(String name) {
            if (loader == null) return null;
            URL result = loader.findResource(name);
            // The private JDK loader may also search its manifest Class-Path.
            // Those URLs have their OWN ordered slots; never leak a later hit.
            return result == null || scan.classPath.length == 0
                    || result.toExternalForm().startsWith(jarPrefix) ? result : null;
        }
    }

    private static final class Snapshot {
        final Map<String, Slot[]> byDirectory;
        final Slot[] ordered;
        final Slot[] unindexed;
        final Slot[] missing;
        final int size;
        volatile int firstMissing;

        Snapshot(Map<String, Slot[]> byDirectory, Slot[] ordered, Slot[] unindexed, Slot[] missing, int size) {
            this.byDirectory = byDirectory;
            this.ordered = ordered;
            this.unindexed = unindexed;
            this.missing = missing;
            this.size = size;
        }
    }

    private static final class Result {
        final URL url;
        final int cursor;

        Result(URL url, int cursor) {
            this.url = url;
            this.cursor = cursor;
        }
    }
}
