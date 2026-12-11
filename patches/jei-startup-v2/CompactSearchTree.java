package mezz.jei.ingredients;

import java.util.ArrayList;

import it.unimi.dsi.fastutil.ints.IntArrayList;
import it.unimi.dsi.fastutil.ints.IntIterator;
import it.unimi.dsi.fastutil.ints.IntOpenHashSet;
import it.unimi.dsi.fastutil.ints.IntSet;
import it.unimi.dsi.fastutil.objects.Object2IntOpenHashMap;
import mezz.jei.suffixtree.GeneralizedSuffixTree;

/** Index distinct text once, then expand its exact ingredient postings on search.
 * The delegate remains JEI's tree or the tree installed by JECharacters.
 */
public final class CompactSearchTree extends GeneralizedSuffixTree {
    private final GeneralizedSuffixTree delegate;
    private final IntArrayList firstIndices = new IntArrayList();
    private final ArrayList<IntArrayList> postings = new ArrayList<IntArrayList>();
    private Object2IntOpenHashMap<String> building;
    private int highestIndex = -1;

    private CompactSearchTree(GeneralizedSuffixTree delegate) {
        this.delegate = delegate;
    }

    public static GeneralizedSuffixTree wrap(GeneralizedSuffixTree tree) {
        return new CompactSearchTree(tree);
    }

    public static GeneralizedSuffixTree wrapPrefix(GeneralizedSuffixTree tree, char prefix) {
        // Resource IDs are predominantly unique: keep their existing index directly.
        return prefix == '&' ? tree : wrap(tree);
    }

    void beginBatch() {
        building = new Object2IntOpenHashMap<String>();
        building.defaultReturnValue(-1);
    }

    void finishBatch() {
        // Never retain the startup text dictionary or the worker queues.
        building = null;
        for (IntArrayList values : postings) if (values != null) values.trim();
        firstIndices.trim();
        postings.trimToSize();
    }

    @Override
    public void put(String text, int index) {
        if (index < highestIndex) {
            throw new IllegalStateException(
                    "The input index must not be less than any of the previously inserted ones. Got "
                    + index + ", expected at least " + highestIndex);
        }
        highestIndex = index;
        int found = building == null ? -1 : building.getInt(text);
        if (found >= 0) {
            IntArrayList values = postings.get(found);
            int last = values == null ? firstIndices.getInt(found) : values.getInt(values.size() - 1);
            if (last != index) {
                if (values == null) {
                    values = new IntArrayList(2);
                    postings.set(found, values);
                }
                values.add(index);
            }
            return;
        }
        int id = postings.size();
        delegate.put(text, id);
        firstIndices.add(index);
        postings.add(null);
        if (building != null) building.put(text, id);
    }

    @Override
    public IntSet search(String text) {
        IntSet matches = delegate.search(text);
        IntSet result = new IntOpenHashSet(matches.size());
        for (IntIterator ids = matches.iterator(); ids.hasNext();) {
            int id = ids.nextInt();
            result.add(firstIndices.getInt(id));
            IntArrayList values = postings.get(id);
            if (values != null) result.addAll(values);
        }
        return result;
    }

    @Override
    public int getHighestIndex() {
        return highestIndex;
    }

    @Override
    public void trimToSize() {
        delegate.trimToSize();
        for (IntArrayList values : postings) if (values != null) values.trim();
        firstIndices.trim();
        postings.trimToSize();
    }
}
