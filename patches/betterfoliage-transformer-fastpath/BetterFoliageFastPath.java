package mods.octarinecore.metaprog;

import java.util.HashSet;
import java.util.List;
import java.util.Set;
import kotlin.Pair;

/** Per-transformer cache. No game classes or ASM parser are needed on the fast path. */
public final class BetterFoliageFastPath {
    private List<?> source;
    private Object[] entries;
    private Set<String> targets;

    public synchronized void invalidate() {
        source = null;
        entries = null;
        targets = null;
    }

    public synchronized boolean canSkip(List<?> methods, String name, String transformedName, byte[] bytes) {
        if (bytes == null) return true;
        // Unexpected names and invalid/unsupported classfile headers retain the original parser.
        if (!className(name) || !className(transformedName) || bytes.length < 24
                || bytes[0] != (byte) 0xca || bytes[1] != (byte) 0xfe
                || bytes[2] != (byte) 0xba || bytes[3] != (byte) 0xbe
                || bytes[6] != 0 || (bytes[7] & 255) < 45 || (bytes[7] & 255) > 52) return false;
        if (methods == null) return false;
        boolean changed = source != methods || entries == null || entries.length != methods.size();
        if (!changed) {
            // The public getter exposes the mutable list: also catch same-size set/reorder.
            for (int i = 0; i < entries.length; i++) {
                if (entries[i] != methods.get(i)) { changed = true; break; }
            }
        }
        if (changed) {
            Object[] snapshot = methods.toArray();
            Set<String> names = new HashSet<String>(snapshot.length * 4 + 1);
            for (Object entry : snapshot) {
                if (!(entry instanceof Pair)) return false;
                Object first = ((Pair<?, ?>) entry).getFirst();
                if (!(first instanceof MethodRef)) return false;
                String target = ((MethodRef) first).getParentClass().getName();
                names.add(target);
                names.add(target.replace('.', '/'));
                names.add(target.replace('/', '.'));
            }
            source = methods;
            entries = snapshot;
            targets = names;
        }
        return !targets.contains(name) && !targets.contains(transformedName);
    }

    private static boolean className(String name) {
        if (name == null || name.length() == 0) return false;
        boolean separator = true;
        for (int i = 0; i < name.length(); i++) {
            char c = name.charAt(i);
            if (c == '.' || c == '/') {
                if (separator) return false;
                separator = true;
            } else {
                if (!Character.isJavaIdentifierPart(c)) return false;
                separator = false;
            }
        }
        return !separator;
    }
}
