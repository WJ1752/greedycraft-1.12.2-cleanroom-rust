package top.outlands.foundation.boot;

import java.net.URL;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentMap;

/** Separates Foundation's reloadable class-file reads from its strong injection map. */
public final class FileClassBytes {
    private final Map<String, byte[]> strong;
    private Map<String, byte[]> startupFileReads = new HashMap<>();
    private volatile ConcurrentMap<String, byte[]> fileCache;

    public FileClassBytes(Map<String, byte[]> strong) {
        this.strong = strong;
    }

    public byte[] get(String name) {
        byte[] bytes = strong.get(name);
        if (bytes != null) return bytes;
        ConcurrentMap<String, byte[]> files = fileCache;
        return files == null ? null : files.get(name);
    }

    public synchronized void remember(String name, byte[] bytes, URL source) {
        // Only URLClassLoader reads from a local JAR have a reloadable file origin.
        boolean onDisk = "jar".equals(source.getProtocol()) && source.getFile().startsWith("file:");
        if (onDisk && fileCache != null) {
            fileCache.put(name, bytes);
        } else {
            strong.put(name, bytes);
            if (startupFileReads != null) {
                if (onDisk) startupFileReads.put(name, bytes);
                else startupFileReads.remove(name);
            }
        }
    }

    public synchronized void finish(ConcurrentMap<String, byte[]> weakValues) {
        if (startupFileReads == null) return;
        if (weakValues != null) {
            // Publish first. Readers that miss the strong table can immediately hit the weak one.
            fileCache = weakValues;
            startupFileReads.forEach((name, bytes) -> {
                if (strong.get(name) == bytes) {
                    weakValues.put(name, bytes);
                    // Keep entries injected or replaced since the original read.
                    if (!strong.remove(name, bytes)) weakValues.remove(name, bytes);
                }
            });
        }
        startupFileReads = null;
    }
}
