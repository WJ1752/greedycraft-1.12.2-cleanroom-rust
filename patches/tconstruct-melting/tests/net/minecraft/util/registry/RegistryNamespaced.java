package net.minecraft.util.registry;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;

public class RegistryNamespaced<K, V> implements Iterable<V> {
    public final List<V> values = new ArrayList<V>();
    public void func_177775_a(int id, K key, V value) { values.add(value); }
    @Override public Iterator<V> iterator() { return values.iterator(); }
}
