package net.minecraftforge.fml.common.asm.transformers;

import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;
import java.util.concurrent.ConcurrentHashMap;

import net.minecraftforge.fml.common.asm.transformers.deobf.FMLDeobfuscatingRemapper;
import net.minecraftforge.fml.common.eventhandler.Event;

/** Conservative guards for the pinned Cleanroom remapper; uncertainty always uses FML. */
public final class FastTransformerGuards {
    private static final byte[] SIDE_ONLY = ascii("Lnet/minecraftforge/fml/relauncher/SideOnly;");
    private static final byte[] CLIENT = ascii("CLIENT");
    private static final byte[] SERVER = ascii("SERVER");
    private static final byte[] MINECRAFT = ascii("net/minecraft/");
    private static final ThreadLocal<Scratch> SCRATCH = new ThreadLocal<Scratch>();
    private static final Map<ClassLoader, EventCache> EVENT_CACHES =
            new WeakHashMap<ClassLoader, EventCache>();
    private static volatile EventCache primaryEventCache;
    private static volatile Tables tables;

    private FastTransformerGuards() {}

    /** No ASM tree, decoded strings, or per-class allocation after the thread-local warms up. */
    public static boolean canSkipDeobfuscation(byte[] bytes) {
        if (bytes == null || bytes.length < 24) return false;
        Scratch scratch = SCRATCH.get();
        if (scratch == null) {
            scratch = new Scratch();
            SCRATCH.set(scratch);
        }
        if (scratch.inUse) return false;
        scratch.inUse = true;
        try {
            Tables current = tables;
            if (current == null) current = initializeTables();
            return current != null && scan(bytes, scratch, current);
        } catch (RuntimeException malformedOrUnready) {
            // Preserve the original transformer's handling of truncated/unknown class files.
            return false;
        } finally {
            scratch.inUse = false;
        }
    }

    private static synchronized Tables initializeTables() {
        if (tables != null) return tables;
        FMLDeobfuscatingRemapper remapper = FMLDeobfuscatingRemapper.INSTANCE;
        if (remapper == null) return null;
        Set<String> classes = remapper.getObfedClasses();
        if (classes.isEmpty()) return null;
        Set<String> methodNames = new HashSet<String>();
        Set<String> methods = new HashSet<String>();
        Set<String> fields = new HashSet<String>();
        // Reuse FML's existing read-only accessors; no reflective private-field access.
        for (Map<String, String> map : remapper.getRawMethodMaps().values()) {
            for (String key : map.keySet()) {
                int split = key.indexOf('(');
                if (split < 1) throw new IllegalArgumentException("Unknown FML method mapping");
                String name = key.substring(0, split);
                methodNames.add(name);
                methods.add(key);
                methods.add(name + remapper.mapMethodDesc(key.substring(split)));
            }
        }
        for (Map<String, String> map : remapper.getRawFieldMaps().values()) {
            for (String key : map.keySet()) {
                int split = key.indexOf(':');
                fields.add(split < 0 ? key : key.substring(0, split));
            }
        }
        Tables result = new Tables(classes, methodNames, methods, fields);
        tables = result;
        return result;
    }

    private static boolean scan(byte[] bytes, Scratch s, Tables t) {
        if (readInt(bytes, 0) != 0xCAFEBABE) return false;
        int major = u2(bytes, 6);
        if (major < 45 || major > 69) return false;
        int count = u2(bytes, 8);
        if (count < 2) return false;
        s.ensure(count);
        int pos = 10;
        for (int i = 1; i < count; i++) {
            int tag = bytes[pos++] & 255;
            s.tags[i] = (byte) tag;
            s.offsets[i] = pos;
            switch (tag) {
                case 1:
                    int length = u2(bytes, pos);
                    pos += 2;
                    if (!unmappedTypes(bytes, pos, length, t.classes)) return false;
                    pos = advance(bytes, pos, length);
                    break;
                case 3: case 4: case 9: case 10: case 11: case 12: case 17: case 18:
                    pos = advance(bytes, pos, 4);
                    break;
                case 5: case 6:
                    pos = advance(bytes, pos, 8);
                    if (++i >= count) return false;
                    s.tags[i] = 0;
                    break;
                case 7: case 8: case 16: case 19: case 20:
                    pos = advance(bytes, pos, 2);
                    break;
                case 15:
                    pos = advance(bytes, pos, 3);
                    break;
                default:
                    return false;
            }
        }
        for (int i = 1; i < count; i++) {
            int offset = s.offsets[i];
            switch (s.tags[i]) {
                case 7:
                    int text = utf(bytes, s, u2(bytes, offset), count);
                    int length = u2(bytes, text);
                    if (mappedClass(bytes, text + 2, length, t.classes)) return false;
                    break;
                case 12:
                    if (mappedMember(bytes, s, offset, count, t)) return false;
                    break;
                case 9:
                    // StaticFixingMethodVisitor also repairs already named Minecraft types.
                    // A Fieldref superset avoids parsing bytecode and cannot miss GETSTATIC.
                    if (minecraftField(bytes, s, offset, count)) return false;
                    break;
                case 18:
                    // The SAM descriptor is in BootstrapMethods, NOT the call-site descriptor.
                    // Name-only matching here safely covers both FML and ASM lambda remappers.
                    int nat = cp(s, u2(bytes, offset + 2), 12, count);
                    int name = utf(bytes, s, u2(bytes, nat), count);
                    if (t.methodNames.contains(bytes, name + 2, u2(bytes, name))) return false;
                    break;
                default:
                    break;
            }
        }
        // Validate and inspect the header and declared members, including unreferenced names.
        advance(bytes, pos, 8);
        cp(s, u2(bytes, pos + 2), 7, count);
        int parent = u2(bytes, pos + 4);
        if (parent != 0) cp(s, parent, 7, count);
        int interfaces = u2(bytes, pos + 6);
        pos += 8;
        for (int i = 0; i < interfaces; i++, pos += 2) cp(s, u2(bytes, pos), 7, count);
        for (int group = 0; group < 2; group++) {
            int members = u2(bytes, pos);
            pos += 2;
            for (int i = 0; i < members; i++) {
                advance(bytes, pos, 8);
                if (mappedMember(bytes, s, pos + 2, count, t)) return false;
                int attributes = u2(bytes, pos + 6);
                pos = skipAttributes(bytes, s, pos + 8, attributes, count);
            }
        }
        int attributes = u2(bytes, pos);
        pos = skipAttributes(bytes, s, pos + 2, attributes, count);
        return pos == bytes.length;
    }

    private static boolean mappedMember(byte[] b, Scratch s, int pos, int count, Tables t) {
        int name = utf(b, s, u2(b, pos), count);
        int desc = utf(b, s, u2(b, pos + 2), count);
        int nameLength = u2(b, name);
        int descriptorLength = u2(b, desc);
        if (descriptorLength == 0) return true;
        if (b[desc + 2] == '(') {
            // A short FIELD name must not defeat the method+descriptor refinement.
            return t.methods.containsPair(b, name + 2, nameLength, desc + 2, descriptorLength);
        }
        return t.fields.contains(b, name + 2, nameLength);
    }

    private static boolean minecraftField(byte[] b, Scratch s, int offset, int count) {
        int owner = cp(s, u2(b, offset), 7, count);
        int text = utf(b, s, u2(b, owner), count);
        if (!startsWith(b, text + 2, u2(b, text), MINECRAFT)) return false;
        int nat = cp(s, u2(b, offset + 2), 12, count);
        int desc = utf(b, s, u2(b, nat + 2), count);
        int len = u2(b, desc);
        return len > MINECRAFT.length && b[desc + 2] == 'L'
                && startsWith(b, desc + 3, len - 1, MINECRAFT);
    }

    private static int skipAttributes(byte[] b, Scratch s, int pos, int attributes, int count) {
        for (int i = 0; i < attributes; i++) {
            utf(b, s, u2(b, pos), count);
            int length = readInt(b, pos + 2);
            pos = advance(b, pos + 6, length);
        }
        return pos;
    }

    private static int cp(Scratch s, int index, int tag, int count) {
        if (index <= 0 || index >= count || s.tags[index] != tag) {
            throw new IllegalArgumentException("Bad constant-pool reference");
        }
        return s.offsets[index];
    }

    private static int utf(byte[] b, Scratch s, int index, int count) {
        return cp(s, index, 1, count);
    }

    private static boolean unmappedTypes(byte[] b, int start, int length, ByteSet classes) {
        int end = advance(b, start, length);
        for (int i = start; i < end; i++) {
            // FML strips signatures only for the adjacent !* marker.
            if (b[i] == '*' && i > start && b[i - 1] == '!') return false;
            if (b[i] == '.' && i > start && (b[i - 1] == '>' || b[i - 1] == ';')) {
                return false; // Generic inner signatures need their synthesized Outer$Inner.
            }
            if (b[i] != 'L') continue;
            int name = i + 1;
            int stop = name;
            // No mapping key can exceed this bound. This also keeps large string
            // constants containing many 'L' characters from producing quadratic scans.
            while (stop < end && stop - name <= classes.maxLength) {
                int value = b[stop] & 255;
                if (value == ';' || value == '<' || value == '.' || value == ':'
                        || value == '(' || value == ')' || value == '[' || value <= 32) break;
                stop++;
            }
            if (mappedClass(b, name, stop - name, classes)) return false;
            if (stop < end && b[stop] == '.') {
                // Dot notation is legal for signature inner classes, not descriptors.
                for (int j = stop + 1; j < end; j++) if (b[j] == ';') return false;
            }
        }
        return true;
    }

    private static boolean mappedClass(byte[] b, int start, int length, ByteSet classes) {
        if (classes.contains(b, start, length)) return true;
        int end = start + Math.min(length, classes.maxLength + 1);
        for (int i = start; i < end; i++) {
            if (b[i] == '$' && classes.contains(b, start, i - start)) return true;
        }
        return false;
    }

    private static int u2(byte[] b, int pos) {
        return (b[pos] & 255) << 8 | b[pos + 1] & 255;
    }

    private static int readInt(byte[] b, int pos) {
        return u2(b, pos) << 16 | u2(b, pos + 2);
    }

    private static int advance(byte[] b, int pos, int length) {
        if (pos < 0 || length < 0 || pos > b.length - length) {
            throw new IllegalArgumentException("Truncated class file");
        }
        return pos + length;
    }

    /** A failed resolution is deliberately not cached: another URL may be added later. */
    public static boolean isEventSuper(String name, ClassLoader loader) throws ClassNotFoundException {
        EventCache cache = primaryEventCache;
        if (cache == null || cache.loader.get() != loader) cache = eventCache(loader);
        Boolean known = cache.eventSuperCache.get(name);
        if (known != null) return known.booleanValue();
        boolean event = Event.class.isAssignableFrom(loader.loadClass(name.replace('/', '.')));
        Boolean raced = cache.eventSuperCache.putIfAbsent(name, Boolean.valueOf(event));
        return raced == null ? event : raced.booleanValue();
    }

    private static synchronized EventCache eventCache(ClassLoader loader) {
        EventCache cache = EVENT_CACHES.get(loader);
        if (cache == null) {
            cache = new EventCache(loader);
            EVENT_CACHES.put(loader, cache);
        }
        primaryEventCache = cache;
        return cache;
    }

    /** Exact negative test: neither an absent annotation nor an absent opposite side edits. */
    public static boolean sideUnchanged(byte[] bytes, String side) {
        if (bytes == null) return true;
        if (!contains(bytes, SIDE_ONLY)) return true;
        if ("CLIENT".equals(side)) return !contains(bytes, SERVER);
        if ("SERVER".equals(side)) return !contains(bytes, CLIENT);
        return false;
    }

    private static boolean contains(byte[] bytes, byte[] target) {
        int limit = bytes.length - target.length;
        for (int i = 0; i <= limit; i++) {
            if (bytes[i] != target[0]) continue;
            int j = 1;
            while (j < target.length && bytes[i + j] == target[j]) j++;
            if (j == target.length) return true;
        }
        return false;
    }

    private static boolean startsWith(byte[] b, int pos, int length, byte[] prefix) {
        if (length < prefix.length) return false;
        for (int i = 0; i < prefix.length; i++) if (b[pos + i] != prefix[i]) return false;
        return true;
    }

    private static byte[] ascii(String value) {
        return value.getBytes(StandardCharsets.UTF_8);
    }

    private static byte[] classfileUtf8(String value) {
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        try {
            new DataOutputStream(buffer).writeUTF(value);
        } catch (IOException invalidMapping) {
            throw new IllegalArgumentException("Invalid mapping UTF-8", invalidMapping);
        }
        byte[] encoded = buffer.toByteArray();
        return Arrays.copyOfRange(encoded, 2, encoded.length);
    }

    private static final class Scratch {
        int[] offsets = new int[512];
        byte[] tags = new byte[512];
        boolean inUse;

        void ensure(int count) {
            if (count <= offsets.length) return;
            int capacity = Math.max(count, Math.min(65535, offsets.length * 2));
            offsets = new int[capacity];
            tags = new byte[capacity];
        }
    }

    private static final class Tables {
        final ByteSet classes;
        final ByteSet methodNames;
        final ByteSet methods;
        final ByteSet fields;

        Tables(Set<String> classNames, Set<String> names, Set<String> pairs, Set<String> fieldNames) {
            classes = new ByteSet(classNames);
            methodNames = new ByteSet(names);
            methods = new ByteSet(pairs);
            fields = new ByteSet(fieldNames);
        }
    }

    /** Hashes select candidates only; every hit is verified byte-for-byte, including collisions. */
    private static final class ByteSet {
        final byte[][] entries;
        final int mask;
        final int maxLength;

        ByteSet(Set<String> values) {
            int size = 2;
            while (size < values.size() * 2) size *= 2;
            entries = new byte[size][];
            mask = size - 1;
            int longest = 0;
            for (String value : values) {
                byte[] key = classfileUtf8(value);
                longest = Math.max(longest, key.length);
                int slot = spread(hash(key, 0, key.length, 0)) & mask;
                while (entries[slot] != null) slot = (slot + 1) & mask;
                entries[slot] = key;
            }
            maxLength = longest;
        }

        boolean contains(byte[] b, int pos, int length) {
            return containsPair(b, pos, length, pos, 0);
        }

        boolean containsPair(byte[] b, int first, int firstLength, int second, int secondLength) {
            if (firstLength + secondLength > maxLength) return false;
            int hash = hash(b, first, firstLength, 0);
            hash = hash(b, second, secondLength, hash);
            int slot = spread(hash) & mask;
            for (byte[] key; (key = entries[slot]) != null; slot = (slot + 1) & mask) {
                if (key.length != firstLength + secondLength) continue;
                int i = 0;
                while (i < firstLength && key[i] == b[first + i]) i++;
                if (i != firstLength) continue;
                int j = 0;
                while (j < secondLength && key[i + j] == b[second + j]) j++;
                if (j == secondLength) return true;
            }
            return false;
        }

        private static int hash(byte[] b, int pos, int length, int hash) {
            for (int i = pos; i < pos + length; i++) hash = hash * 31 + (b[i] & 255);
            return hash;
        }

        private static int spread(int hash) {
            return hash ^ (hash >>> 16);
        }
    }

    private static final class EventCache {
        final java.lang.ref.WeakReference<ClassLoader> loader;
        final ConcurrentHashMap<String, Boolean> eventSuperCache =
                new ConcurrentHashMap<String, Boolean>();

        EventCache(ClassLoader owner) {
            loader = new java.lang.ref.WeakReference<ClassLoader>(owner);
            String[] ordinary = {"java/lang/Object", "java/lang/Enum", "java/lang/Throwable",
                    "java/lang/Exception", "java/lang/RuntimeException", "java/lang/Error",
                    "java/lang/Thread"};
            for (String name : ordinary) eventSuperCache.put(name, Boolean.FALSE);
            eventSuperCache.put("net/minecraftforge/fml/common/eventhandler/Event", Boolean.TRUE);
        }
    }
}
