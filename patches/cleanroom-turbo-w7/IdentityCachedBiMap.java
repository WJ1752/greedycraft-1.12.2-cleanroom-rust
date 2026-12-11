package net.minecraftforge.registries;

import com.google.common.collect.BiMap;
import com.google.common.collect.ForwardingMap;
import java.util.AbstractSet;
import java.util.ConcurrentModificationException;
import java.util.IdentityHashMap;
import java.util.Iterator;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

public final class IdentityCachedBiMap<K, V> extends ForwardingMap<K, V> implements BiMap<K, V> {
    private static final Object MISS = new Object();
    private static final int BUILD_AFTER_READS = 8;
    private static final ClassValue<Boolean> HAS_CUSTOM_EQUALS = new ClassValue<Boolean>() {
        @Override protected Boolean computeValue(Class<?> type) {
            try {
                return type.getMethod("equals", Object.class).getDeclaringClass() != Object.class;
            } catch (NoSuchMethodException ex) {
                return Boolean.TRUE;
            }
        }
    };

    private static final class State {
        final BiMap<?, ?> forward;
        volatile IdentityHashMap<Object, Object> fwdSnap;
        volatile IdentityHashMap<Object, Object> invSnap;
        volatile long generation;
        final AtomicInteger fwdReads = new AtomicInteger();
        final AtomicInteger invReads = new AtomicInteger();
        State(BiMap<?, ?> forward) { this.forward = forward; }
        void invalidate() {
            generation++;
            fwdSnap = null;
            invSnap = null;
            fwdReads.set(0);
            invReads.set(0);
        }
    }

    private final State state;
    private final BiMap<K, V> map;
    private final boolean reversed;
    private IdentityCachedBiMap<V, K> inverse;

    private IdentityCachedBiMap(State state, BiMap<K, V> map, boolean reversed) {
        this.state = state;
        this.map = map;
        this.reversed = reversed;
    }

    public static <K, V> BiMap<K, V> wrap(BiMap<K, V> map) {
        if (map == null || map instanceof IdentityCachedBiMap) return map;
        return new IdentityCachedBiMap<K, V>(new State(map), map, false);
    }

    @Override protected BiMap<K, V> delegate() { return map; }

    @SuppressWarnings("unchecked")
    @Override public BiMap<V, K> inverse() {
        IdentityCachedBiMap<V, K> result = inverse;
        if (result == null) {
            result = new IdentityCachedBiMap<V, K>(state, map.inverse(), !reversed);
            result.inverse = this;
            inverse = result;
        }
        return result;
    }

    @SuppressWarnings("unchecked")
    @Override public V get(Object key) {
        if (key == null) return delegate().get(null);
        IdentityHashMap<Object, Object> snapshot = reversed ? state.invSnap : state.fwdSnap;
        if (snapshot != null) {
            Object v = snapshot.get(key);
            if (v != null) return (V) v;
            return HAS_CUSTOM_EQUALS.get(key.getClass()) ? delegate().get(key) : null;
        }
        AtomicInteger reads = reversed ? state.invReads : state.fwdReads;
        if (reads.incrementAndGet() >= BUILD_AFTER_READS) {
            publishSnapshot(reversed);
            snapshot = reversed ? state.invSnap : state.fwdSnap;
            if (snapshot != null) {
                Object v = snapshot.get(key);
                if (v != null) return (V) v;
                return HAS_CUSTOM_EQUALS.get(key.getClass()) ? delegate().get(key) : null;
            }
        }
        return delegate().get(key);
    }

    private void publishSnapshot(boolean inverted) {
        long version = state.generation;
        IdentityHashMap<Object, Object> snapshot = new IdentityHashMap<Object, Object>(state.forward.size());
        try {
            for (Map.Entry<?, ?> entry : state.forward.entrySet()) {
                snapshot.put(inverted ? entry.getValue() : entry.getKey(),
                        inverted ? entry.getKey() : entry.getValue());
            }
        } catch (ConcurrentModificationException ex) {
            return;
        }
        if (state.generation != version) return;
        if (inverted) {
            state.invSnap = snapshot;
        } else {
            state.fwdSnap = snapshot;
        }
    }

    @Override public V put(K key, V value) {
        V result = delegate().put(key, value);
        state.invalidate();
        return result;
    }

    @Override public V forcePut(K key, V value) {
        V result = delegate().forcePut(key, value);
        state.invalidate();
        return result;
    }

    @Override public V remove(Object key) {
        V result = delegate().remove(key);
        state.invalidate();
        return result;
    }

    @Override public void clear() {
        delegate().clear();
        state.invalidate();
    }

    @Override public void putAll(Map<? extends K, ? extends V> values) {
        delegate().putAll(values);
        state.invalidate();
    }

    @Override public Set<K> keySet() { return wrapSet(delegate().keySet(), false); }
    @Override public Set<V> values() { return wrapSet(delegate().values(), false); }
    @Override public Set<Map.Entry<K, V>> entrySet() { return wrapSet(delegate().entrySet(), true); }

    @SuppressWarnings("unchecked")
    private <E> Set<E> wrapSet(final Set<E> backing, final boolean entries) {
        return new AbstractSet<E>() {
            @Override public int size() { return backing.size(); }
            @Override public boolean isEmpty() { return backing.isEmpty(); }
            @Override public boolean contains(Object value) { return backing.contains(value); }
            @Override public Iterator<E> iterator() {
                final Iterator<E> iterator = backing.iterator();
                return new Iterator<E>() {
                    @Override public boolean hasNext() { return iterator.hasNext(); }
                    @Override public E next() {
                        E value = iterator.next();
                        if (!entries) return value;
                        final Map.Entry<K, V> entry = (Map.Entry<K, V>) value;
                        return (E) new Map.Entry<K, V>() {
                            @Override public K getKey() { return entry.getKey(); }
                            @Override public V getValue() { return entry.getValue(); }
                            @Override public V setValue(V replacement) {
                                V old = entry.setValue(replacement);
                                state.invalidate();
                                return old;
                            }
                            @Override public boolean equals(Object other) { return entry.equals(other); }
                            @Override public int hashCode() { return entry.hashCode(); }
                        };
                    }
                    @Override public void remove() { iterator.remove(); state.invalidate(); }
                };
            }
            @Override public boolean add(E value) {
                boolean changed = backing.add(value);
                state.invalidate();
                return changed;
            }
            @Override public boolean addAll(java.util.Collection<? extends E> values) {
                boolean changed = backing.addAll(values);
                state.invalidate();
                return changed;
            }
            @Override public boolean remove(Object value) {
                boolean changed = backing.remove(value);
                state.invalidate();
                return changed;
            }
            @Override public boolean removeAll(java.util.Collection<?> values) {
                boolean changed = backing.removeAll(values);
                state.invalidate();
                return changed;
            }
            @Override public boolean retainAll(java.util.Collection<?> values) {
                boolean changed = backing.retainAll(values);
                state.invalidate();
                return changed;
            }
            @Override public void clear() { backing.clear(); state.invalidate(); }
        };
    }
}
