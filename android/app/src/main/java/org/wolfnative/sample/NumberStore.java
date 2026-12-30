package org.wolfnative.sample;

import java.util.AbstractMap;
import java.util.AbstractSet;
import java.util.Arrays;
import java.util.Iterator;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Set;

/**
 * The game's numeric variables by address, without an object per read or write: a common event that fills a mini-map
 * runs some 650,000 commands in one frame, and boxed keys and values left over 200 MB for the collector to clean.
 * Open addressing with linear probing. It is also a Map, for what saves, inspects or edits the variables.
 */
final class NumberStore extends AbstractMap<Long, Integer> {
    private static final long FREE = Long.MIN_VALUE;
    private long[] keys = new long[1024];
    private int[] values = new int[1024];
    private int size;

    NumberStore() { Arrays.fill(keys, FREE); }

    private static int slot(long key, int mask) {
        long h = key * 0x9E3779B97F4A7C15L;
        return (int) (h >>> 40) & mask;
    }

    /** Slot of the key, or ~slot of the free place where it would go. */
    private int find(long key) {
        long[] k = keys;
        int mask = k.length - 1, i = slot(key, mask);
        for (long at; (at = k[i]) != FREE; i = i + 1 & mask) if (at == key) return i;
        return ~i;
    }

    int getOrDefault(long key, int missing) { int i = find(key); return i < 0 ? missing : values[i]; }

    void put(long key, int value) {
        int i = find(key);
        if (i >= 0) { values[i] = value; return; }
        if (key == FREE) throw new IllegalArgumentException();
        if (size * 2 >= keys.length) { grow(); i = find(key); }
        keys[~i] = key; values[~i] = value; size++;
    }

    void putIfAbsent(long key, int value) { if (find(key) < 0) put(key, value); }

    private void grow() {
        long[] k = keys; int[] v = values;
        keys = new long[k.length * 2]; values = new int[k.length * 2]; Arrays.fill(keys, FREE);
        for (int i = 0; i < k.length; i++) if (k[i] != FREE) { int at = ~find(k[i]); keys[at] = k[i]; values[at] = v[i]; }
    }

    private void removeAt(int i) {
        int mask = keys.length - 1;
        // Moves back the ones that had to go past this place, so that no search stops early.
        for (int j = i + 1 & mask; keys[j] != FREE; j = j + 1 & mask) {
            int home = slot(keys[j], mask);
            if ((j - home & mask) >= (j - i & mask)) { keys[i] = keys[j]; values[i] = values[j]; i = j; }
        }
        keys[i] = FREE; size--;
    }

    // ---- As a Map

    @Override public int size() { return size; }
    @Override public void clear() { Arrays.fill(keys, FREE); size = 0; }
    @Override public boolean containsKey(Object key) { return key instanceof Long && find((Long) key) >= 0; }
    @Override public Integer get(Object key) { int i = key instanceof Long ? find((Long) key) : -1; return i < 0 ? null : (Integer) values[i]; }
    @Override public Integer put(Long key, Integer value) { Integer old = get(key); put(key.longValue(), value.intValue()); return old; }
    @Override public Integer remove(Object key) {
        int i = key instanceof Long ? find((Long) key) : -1;
        if (i < 0) return null;
        int old = values[i]; removeAt(i); return old;
    }
    @Override public Set<Map.Entry<Long, Integer>> entrySet() {
        return new AbstractSet<Map.Entry<Long, Integer>>() {
            @Override public int size() { return size; }
            @Override public Iterator<Map.Entry<Long, Integer>> iterator() {
                return new Iterator<Map.Entry<Long, Integer>>() {
                    int next = after(0);
                    int after(int i) { while (i < keys.length && keys[i] == FREE) i++; return i; }
                    @Override public boolean hasNext() { return next < keys.length; }
                    @Override public Map.Entry<Long, Integer> next() {
                        if (!hasNext()) throw new NoSuchElementException();
                        Map.Entry<Long, Integer> e = new SimpleImmutableEntry<>(keys[next], values[next]);
                        next = after(next + 1); return e;
                    }
                };
            }
        };
    }
}
