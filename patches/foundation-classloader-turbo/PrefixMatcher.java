package top.outlands.foundation.boot;

import java.util.*;

/** Immutable trie snapshots preserve concurrent reads and exact prefix semantics. */
public final class PrefixMatcher {
    private volatile State state = new State(new String[0]);
    public synchronized boolean add(String prefix) {
        Objects.requireNonNull(prefix, "prefix");
        List<String> next = new ArrayList<>(Arrays.asList(state.prefixes));
        if (next.contains(prefix)) return false;
        next.add(prefix);
        next.sort(Comparator.comparingInt(String::length));
        state = new State(next.toArray(new String[0]));
        return true;
    }
    public synchronized boolean remove(String prefix) {
        Objects.requireNonNull(prefix, "prefix");
        List<String> next = new ArrayList<>(Arrays.asList(state.prefixes));
        if (!next.remove(prefix)) return false;
        state = new State(next.toArray(new String[0]));
        return true;
    }
    public boolean matches(String value) {
        State current = state;
        if (current.prefixes.length == 0) return false;
        Objects.requireNonNull(value);
        Node node = current.root;
        for (int i = 0; !node.terminal; i++) {
            if (i == value.length()) return false;
            int at = Arrays.binarySearch(node.chars, value.charAt(i));
            if (at < 0) return false;
            node = node.children[at];
        }
        return true;
    }
    public int size() { return state.prefixes.length; }
    public List<String> prefixes() { return Collections.unmodifiableList(Arrays.asList(state.prefixes)); }
    private static final class State {
        final String[] prefixes;
        final Node root;
        State(String[] prefixes) {
            this.prefixes = prefixes;
            Mutable root = new Mutable();
            for (String prefix : prefixes) {
                Mutable node = root;
                for (int i = 0; i < prefix.length(); i++) node = node.children.computeIfAbsent(prefix.charAt(i), ignored -> new Mutable());
                node.terminal = true;
            }
            this.root = new Node(root);
        }
    }
    private static final class Mutable { boolean terminal; final TreeMap<Character, Mutable> children = new TreeMap<>(); }
    private static final class Node {
        final boolean terminal; final char[] chars; final Node[] children;
        Node(Mutable source) {
            terminal = source.terminal; chars = new char[source.children.size()]; children = new Node[chars.length];
            int at = 0;
            for (Map.Entry<Character, Mutable> entry : source.children.entrySet()) { chars[at] = entry.getKey(); children[at++] = new Node(entry.getValue()); }
        }
    }
}
