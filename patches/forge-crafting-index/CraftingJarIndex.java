package net.minecraftforge.common.crafting;

import java.io.File;
import java.io.IOException;
import java.nio.file.FileSystem;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes;
import java.nio.file.attribute.FileTime;
import java.util.Collections;
import java.util.Enumeration;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/** Negative-only archive preflight. Positive and uncertain queries retain Forge's ZipFS path. */
public final class CraftingJarIndex {
    private static final int MAX_ARCHIVES = 1024;
    private static final int MAX_PREFIXES = 32768;
    private static final int MAX_CHARACTERS = 2 * 1024 * 1024;
    private static final int MAX_ARCHIVE_PREFIXES = 4096;
    private static final int MAX_ARCHIVE_CHARACTERS = 128 * 1024;
    private static final LinkedHashMap<String, Entry> CACHE =
            new LinkedHashMap<String, Entry>(16, 0.75f, true);
    private static int prefixCount;
    private static int characterCount;
    private static volatile boolean active;

    private CraftingJarIndex() {}

    public static boolean mayContainFactories(File source, String base) {
        // String concatenation deliberately retains the original null-base behavior.
        return mayContain(source, base + "/_factories.json");
    }

    public static boolean mayContain(File source, String base) {
        if (!active) return true;
        String name = queryName(base);
        if (source == null || name == null) return true;
        try {
            Path path = source.toPath().toAbsolutePath();
            BasicFileAttributes attributes = Files.readAttributes(path, BasicFileAttributes.class);
            if (!attributes.isRegularFile()) return true;
            String key = path.toString();
            synchronized (CACHE) {
                if (!active) return true;
                Entry entry = CACHE.get(key);
                if (entry == null || !entry.matches(attributes)) {
                    entry = scan(path, attributes);
                    // A file changed during the scan must go through the original implementation.
                    if (!entry.matches(Files.readAttributes(path, BasicFileAttributes.class))) return true;
                    Entry previous = CACHE.put(key, entry);
                    if (previous != null) account(previous, -1);
                    account(entry, 1);
                    evict();
                }
                return entry.names == null || entry.names.contains(queryKey(name));
            }
        } catch (IOException | RuntimeException unavailable) {
            // Never change Forge's handling/logging of unreadable, invalid or non-ZIP inputs.
            return true;
        }
    }

    /** Start an initialization/reload window; no cache is retained between windows. */
    public static void begin() {
        synchronized (CACHE) {
            CACHE.clear();
            prefixCount = 0;
            characterCount = 0;
            active = true;
        }
    }

    /** Called in loadRecipes' finally block, including reload and failure paths. */
    public static void clear() {
        synchronized (CACHE) {
            active = false;
            CACHE.clear();
            prefixCount = 0;
            characterCount = 0;
        }
    }

    private static String queryName(String base) {
        if (base == null) return null;
        int start = 0;
        int end = base.length();
        while (start < end && base.charAt(start) == '/') start++;
        while (end > start && base.charAt(end - 1) == '/') end--;
        if (start == end) return null;
        String name = base.substring(start, end);
        return canonical(name) ? name : null;
    }

    private static boolean canonical(String name) {
        if (name.length() == 0 || name.charAt(0) == '/'
                || name.indexOf('\\') >= 0 || name.indexOf('\0') >= 0) return false;
        int start = 0;
        for (int end = 0; end <= name.length(); end++) {
            if (end != name.length() && name.charAt(end) != '/') continue;
            int length = end - start;
            if (length == 0 || (length == 1 && name.charAt(start) == '.')
                    || (length == 2 && name.charAt(start) == '.' && name.charAt(start + 1) == '.'))
                return false;
            start = end + 1;
        }
        return true;
    }

    private static String queryKey(String name) {
        if (name.endsWith("/_factories.json") || name.endsWith("/_constants.json")) return name;
        int slash = -1;
        for (int depth = 0; depth < 3; depth++) {
            slash = name.indexOf('/', slash + 1);
            if (slash < 0) return name;
        }
        return name.substring(0, slash);
    }

    private static Entry scan(Path source, BasicFileAttributes attributes) throws IOException {
        Set<String> names = new HashSet<String>();
        int characters = 0;
        try (ZipFile zip = new ZipFile(source.toFile())) {
            Enumeration<? extends ZipEntry> entries = zip.entries();
            while (entries.hasMoreElements()) {
                ZipEntry entry = entries.nextElement();
                String name = entry.getName();
                if (name.endsWith("/")) name = name.substring(0, name.length() - 1);
                if (!canonical(name) || (entry.getMethod() != ZipEntry.STORED
                        && entry.getMethod() != ZipEntry.DEFLATED))
                    return new Entry(attributes, null, 0);
                int start = 0;
                int depth = 0;
                for (int end = 0; end <= name.length(); end++) {
                    if (end != name.length() && name.charAt(end) != '/') continue;
                    depth++;
                    String component = name.substring(start, end);
                    if (depth <= 3 || component.equals("_factories.json")
                            || component.equals("_constants.json")) {
                        String prefix = name.substring(0, end);
                        if (names.add(prefix)) characters += prefix.length();
                        if (names.size() > MAX_ARCHIVE_PREFIXES || characters > MAX_ARCHIVE_CHARACTERS)
                            return new Entry(attributes, null, 0);
                    }
                    start = end + 1;
                }
            }
        }
        // ZipFile and ZipFS reject different malformed archives. Validate once with
        // Forge's provider before caching a negative; never hide a ZipFS failure.
        try (FileSystem ignored = FileSystems.newFileSystem(source, (ClassLoader) null)) {
            // All filesystem paths, streams and handles are released here.
        }
        return new Entry(attributes, Collections.unmodifiableSet(names), characters);
    }

    private static void account(Entry entry, int direction) {
        if (entry.names != null) prefixCount += direction * entry.names.size();
        characterCount += direction * entry.characters;
    }

    private static void evict() {
        Iterator<Map.Entry<String, Entry>> iterator = CACHE.entrySet().iterator();
        while (CACHE.size() > MAX_ARCHIVES || prefixCount > MAX_PREFIXES
                || characterCount > MAX_CHARACTERS) {
            Entry entry = iterator.next().getValue();
            iterator.remove();
            account(entry, -1);
        }
    }

    private static final class Entry {
        final long size;
        final FileTime modified;
        final Object fileKey;
        final Set<String> names;
        final int characters;

        Entry(BasicFileAttributes attributes, Set<String> names, int characters) {
            this.size = attributes.size();
            this.modified = attributes.lastModifiedTime();
            this.fileKey = attributes.fileKey();
            this.names = names;
            this.characters = characters;
        }

        boolean matches(BasicFileAttributes attributes) {
            return size == attributes.size() && modified.equals(attributes.lastModifiedTime())
                    && Objects.equals(fileKey, attributes.fileKey());
        }
    }
}
