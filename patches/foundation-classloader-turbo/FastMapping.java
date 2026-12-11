package guichaguri.betterfps.tweaker;

import java.util.HashSet;
import java.util.Set;

/** Rebuilds only when loadMappings changes either public mapping name. */
public final class FastMapping {
    private volatile Snapshot snapshot;
    public boolean matches(String deobf, String obf, String name) {
        if (name == null) throw new NullPointerException();
        Snapshot current = snapshot;
        if (current == null || current.deobf != deobf || current.obf != obf) {
            current = new Snapshot(deobf, obf);
            snapshot = current;
        }
        String normalized = name.replace('.', '/');
        // Preserve the original short-circuit and null-field exception semantics.
        if (deobf == null) throw new NullPointerException();
        if (deobf.equals(normalized)) return true;
        if (obf == null) throw new NullPointerException();
        return current.names.contains(normalized);
    }
    private static final class Snapshot {
        final String deobf, obf;
        final Set<String> names = new HashSet<String>(8);
        Snapshot(String deobf, String obf) {
            this.deobf = deobf; this.obf = obf;
            add(deobf); add(obf);
        }
        void add(String name) {
            if (name != null) names.add(name);
        }
    }
}
