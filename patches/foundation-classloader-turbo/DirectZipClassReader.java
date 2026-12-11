package top.outlands.foundation.boot;

import java.io.*;
import java.lang.ref.WeakReference;
import java.net.*;
import java.util.*;
import java.util.jar.*;
import java.util.zip.*;

/** Loader-owned archive cache with idle, on-demand handle release. */
public final class DirectZipClassReader {
    private static final List<WeakReference<DirectZipClassReader>> READERS = new ArrayList<>();
    private static final long IDLE_NANOS = 120_000_000_000L;
    private static volatile Thread idleWorker;

    private final Map<String, CachedJar> jars = new HashMap<>();
    private volatile long lastAccessNanos;
    private boolean retired;

    public DirectZipClassReader() {
        synchronized (READERS) {
            pruneReaders();
            READERS.add(new WeakReference<>(this));
        }
    }

    private synchronized CachedJar find(URL resource) throws IOException {
        if (retired || !resource.getProtocol().equals("jar")) return null;
        String path = resource.getFile();
        int split = path.indexOf("!/");
        if (split < 0 || !path.startsWith("file:")) return null;
        String key = path.substring(0, split);
        CachedJar cached = jars.get(key);
        if (cached != null) {
            lastAccessNanos = System.nanoTime();
            return cached.signed ? null : cached;
        }
        try {
            URL location = new URL(key);
            if (!location.getHost().isEmpty() || location.getQuery() != null || location.getRef() != null) return null;
            cached = new CachedJar(new File(location.toURI()), location);
            jars.put(key, cached);
            lastAccessNanos = System.nanoTime();
            if (jars.size() >= 16) startIdleWorker();
            return cached.signed ? null : cached;
        } catch (URISyntaxException | IllegalArgumentException ex) { return null; }
    }

    private static void startIdleWorker() {
        synchronized (DirectZipClassReader.class) {
            if (idleWorker != null) return;
            Thread worker = new Thread(() -> {
                try {
                    while (!Thread.currentThread().isInterrupted()) {
                        Thread.sleep(5000L);
                        releaseIdleJars(IDLE_NANOS);
                    }
                } catch (InterruptedException ignored) {
                    Thread.currentThread().interrupt();
                }
            }, "foundation-direct-zip-idle");
            worker.setDaemon(true);
            idleWorker = worker;
            worker.start();
        }
    }

    private static List<DirectZipClassReader> liveReaders() {
        synchronized (READERS) {
            List<DirectZipClassReader> live = new ArrayList<>(READERS.size());
            for (Iterator<WeakReference<DirectZipClassReader>> it = READERS.iterator(); it.hasNext();) {
                DirectZipClassReader reader = it.next().get();
                if (reader == null) it.remove();
                else live.add(reader);
            }
            return live;
        }
    }

    private static void pruneReaders() {
        READERS.removeIf(reference -> reference.get() == null);
    }

    private static int releaseIdleJars(long idleNanos) {
        long now = System.nanoTime();
        int closed = 0;
        for (DirectZipClassReader reader : liveReaders()) {
            synchronized (reader) {
                if (reader.retired || now - reader.lastAccessNanos < idleNanos) continue;
                for (Iterator<Map.Entry<String, CachedJar>> it = reader.jars.entrySet().iterator(); it.hasNext();) {
                    CachedJar jar = it.next().getValue();
                    try { jar.close(); } catch (IOException ignored) { }
                    it.remove();
                    closed++;
                }
            }
        }
        return closed;
    }

    public static int releaseIdleNow() {
        int closed = 0;
        for (DirectZipClassReader reader : liveReaders()) {
            synchronized (reader) {
                closed += reader.closeCachedJars();
            }
        }
        return closed;
    }

    private int closeCachedJars() {
        int closed = jars.size();
        for (CachedJar jar : jars.values()) { try { jar.close(); } catch (IOException ignored) { } }
        jars.clear();
        return closed;
    }

    public static URLConnection connection(URL url, DirectZipClassReader reader) throws IOException {
        synchronized (reader) {
            CachedJar jar = reader.find(url);
            return jar == null ? url.openConnection() : new Connection(url, reader, jar.location);
        }
    }

    public static InputStream stream(URL url, DirectZipClassReader reader) throws IOException {
        synchronized (reader) {
            CachedJar jar = reader.find(url);
            if (jar == null) return url.openStream();
            byte[] bytes = readEntry(jar, new Connection(url, reader, jar.location).getEntryName());
            return bytes == null ? url.openStream() : new Bytes(bytes);
        }
    }

    private static byte[] readEntry(CachedJar jar, String entryName) throws IOException {
        ZipEntry entry = jar.getEntry(entryName);
        if (entry == null || entry.getSize() < 0 || entry.getSize() > Integer.MAX_VALUE) return null;
        byte[] bytes = new byte[(int) entry.getSize()];
        try (InputStream in = jar.getInputStream(entry)) {
            int offset = 0;
            while (offset < bytes.length) {
                int count = in.read(bytes, offset, bytes.length - offset);
                if (count < 0) throw new EOFException(entryName);
                offset += count;
            }
            if (in.read() != -1) throw new IOException("ZIP size mismatch: " + entryName);
        }
        return bytes;
    }

    public synchronized void clear() {
        retired = true;
        closeCachedJars();
    }

    public static final class Bytes extends ByteArrayInputStream {
        public final byte[] bytes;
        Bytes(byte[] bytes) { super(bytes); this.bytes = bytes; }
    }

    private static final class CachedJar extends JarFile {
        final URL location;
        final boolean signed;
        final Manifest manifest;
        CachedJar(File file, URL location) throws IOException {
            super(file, false);
            this.location = location;
            boolean signature = false;
            Enumeration<JarEntry> entries = entries();
            while (entries.hasMoreElements()) {
                String name = entries.nextElement().getName().toUpperCase(Locale.ROOT);
                if (name.startsWith("META-INF/") && (name.endsWith(".SF") || name.endsWith(".RSA")
                        || name.endsWith(".DSA") || name.endsWith(".EC") || name.startsWith("META-INF/SIG-"))) { signature = true; break; }
            }
            ZipEntry entry = getEntry("META-INF/MANIFEST.MF");
            Manifest loaded = null;
            try { if (!signature && entry != null) try (InputStream in = getInputStream(entry)) { loaded = new Manifest(in); } }
            catch (IOException | RuntimeException ex) { close(); throw ex; }
            // Multi-release selection belongs to the JDK URL class path too.
            signed = signature || loaded != null && "true".equalsIgnoreCase(loaded.getMainAttributes().getValue("Multi-Release"));
            manifest = loaded;
            if (signed) close();
        }
        @Override public Manifest getManifest() { return manifest; }
    }

    private static final class Connection extends JarURLConnection {
        private final DirectZipClassReader reader;
        private final URL location;
        Connection(URL url, DirectZipClassReader reader, URL location) throws MalformedURLException {
            super(url); this.reader = reader; this.location = location;
        }
        @Override public void connect() { connected = true; }
        @Override public JarFile getJarFile() throws IOException {
            synchronized (reader) {
                CachedJar jar = reader.find(url);
                if (jar != null) return jar;
                return ((JarURLConnection) url.openConnection()).getJarFile();
            }
        }
        @Override public JarEntry getJarEntry() throws IOException {
            synchronized (reader) {
                CachedJar jar = reader.find(url);
                if (jar != null) return jar.getJarEntry(getEntryName());
                return ((JarURLConnection) url.openConnection()).getJarEntry();
            }
        }
        @Override public URL getJarFileURL() { return location; }
        @Override public Manifest getManifest() throws IOException {
            synchronized (reader) {
                CachedJar jar = reader.find(url);
                if (jar != null) return jar.manifest;
                return ((JarURLConnection) url.openConnection()).getManifest();
            }
        }
        @Override public InputStream getInputStream() throws IOException {
            synchronized (reader) {
                CachedJar jar = reader.find(url);
                if (jar == null) return url.openStream();
                byte[] bytes = readEntry(jar, getEntryName());
                return bytes == null ? url.openStream() : new Bytes(bytes);
            }
        }
    }
}
