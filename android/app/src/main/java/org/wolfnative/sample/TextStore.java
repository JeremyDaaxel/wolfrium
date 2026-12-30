package org.wolfnative.sample;

import java.util.Collection;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.function.BiConsumer;

/**
 * The game's texts by address. A text that a loop writes piece by piece (Dragon Blood's mini-map: 625 squares, ten times
 * a second) grows in place; copying it whole for each piece left 50 MB a second for the collector to clean.
 */
final class TextStore extends HashMap<Long, String> {
    private static final int LONG = 256; // shorter ones are joined as always
    private long key = -1;
    private StringBuilder text; // the text of `key`, or null
    private boolean ahead;      // `text` has pieces that the map does not

    void append(long at, String piece) {
        if (text == null || at != key) {
            String old = getOrDefault(at, "");
            if (old.length() + piece.length() < LONG) { put(at, old + piece); return; }
            settle();
            key = at; text = new StringBuilder(4 * LONG + 2 * old.length()).append(old);
            if (!containsKey(at)) super.put(at, old);
        }
        text.append(piece); ahead = true;
    }
    private void settle() { if (ahead) { ahead = false; super.put(key, text.toString()); } }
    private void changed(Object at) { if (text != null && at instanceof Long && (Long) at == key) { text = null; ahead = false; } }

    @Override public String get(Object at) { if (ahead) settle(at); return super.get(at); }
    @Override public String getOrDefault(Object at, String missing) { if (ahead) settle(at); return super.getOrDefault(at, missing); }
    private void settle(Object at) { if (at instanceof Long && (Long) at == key) settle(); }
    @Override public String put(Long at, String value) { String old = ahead ? get(at) : null; changed(at); String was = super.put(at, value); return old != null ? old : was; }
    @Override public String remove(Object at) { settle(); changed(at); return super.remove(at); }
    @Override public void putAll(Map<? extends Long, ? extends String> all) { settle(); text = null; super.putAll(all); }
    @Override public void clear() { text = null; ahead = false; super.clear(); }
    @Override public Set<Map.Entry<Long, String>> entrySet() { settle(); text = null; return super.entrySet(); } // an entry can be written
    @Override public Collection<String> values() { settle(); return super.values(); }
    @Override public boolean containsValue(Object value) { settle(); return super.containsValue(value); }
    @Override public void forEach(BiConsumer<? super Long, ? super String> each) { settle(); super.forEach(each); }
}
