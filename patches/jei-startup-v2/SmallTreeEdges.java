package mezz.jei.suffixtree;

import it.unimi.dsi.fastutil.chars.Char2ObjectArrayMap;
import it.unimi.dsi.fastutil.chars.Char2ObjectMap;
import it.unimi.dsi.fastutil.chars.Char2ObjectOpenHashMap;

/** Reuse fastutil's compact map for sparse nodes and its hash map for wide nodes. */
public final class SmallTreeEdges {
    private SmallTreeEdges() { }

    public static <V> Char2ObjectMap<V> promote(Char2ObjectMap<V> edges) {
        return edges instanceof Char2ObjectArrayMap && edges.size() >= 4
                ? new Char2ObjectOpenHashMap<V>(edges) : edges;
    }
}
