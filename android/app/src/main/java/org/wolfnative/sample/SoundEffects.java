package org.wolfnative.sample;

import android.media.AudioAttributes;
import android.media.SoundPool;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Process;
import android.util.Log;
import java.io.File;
import java.io.IOException;
import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.Map;

/**
 * The sound effects (SE) on a thread of their own. SoundPool.play starts the audio track on the thread that asks for it,
 * and waits while the output of the phone wakes up: 215 to 278 ms per footstep on a Motorola Edge 30 Pro, with the game
 * stopped meanwhile. Orders are carried out one by one, as given.
 */
final class SoundEffects {
    private static final int MAX_STREAMS = 8;
    /** Every channel, for stop. */
    static final int ALL = -1;
    private final HandlerThread thread = new HandlerThread("WolfriumSounds", Process.THREAD_PRIORITY_AUDIO);
    private final Handler queue;
    /** Effects asked for so far (written by the game). */
    private volatile long asked;
    // Everything below belongs to the thread.
    private SoundPool pool;
    private final HashMap<String, Integer> ids = new HashMap<>();
    private final HashSet<Integer> ready = new HashSet<>();
    /** Channel of every effect played (command 140, a[6]). */
    private final HashMap<Integer, Integer> streams = new HashMap<>();
    /** Where the files of LoudSound go; null: none are made. */
    volatile File made;
    /** Left, right, pitch and channel of the effects asked for while their file loads. */
    private final HashMap<Integer, ArrayDeque<float[]>> waiting = new HashMap<>();

    SoundEffects() {
        thread.start();
        queue = new Handler(thread.getLooper());
        queue.post(() -> {
            pool = new SoundPool.Builder().setMaxStreams(MAX_STREAMS).setAudioAttributes(new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_GAME).build()).build();
            pool.setOnLoadCompleteListener((from, id, result) -> loaded(id, result)); // called on this thread
        });
    }

    private void loaded(int id, int result) {
        ArrayDeque<float[]> late = waiting.remove(id);
        if (result != 0) {
            ids.values().remove(id);
            Log.w("WolfNative", "SoundPool load failed: sample " + id + ", status " + result);
            return;
        }
        if (!ids.containsValue(id)) return; // unloaded meanwhile
        ready.add(id);
        if (late != null) for (float[] p : late) start(id, p);
    }

    private void start(int id, float[] p) { streams.put(pool.play(id, p[0], p[1], 0, 0, p[2]), (int) p[3]); }

    private int sample(String path) {
        Integer id = ids.get(path);
        if (id != null) return id;
        id = pool.load(path, 1);
        if (id == 0) Log.w("WolfNative", "SoundPool.load " + path); else ids.put(path, id);
        return id;
    }

    void load(String path) { queue.post(() -> sample(path)); }

    void play(String path, float volume, float pitch) { play(path, volume, 0, pitch, 0); }

    /** volume: gain, above 1 louder than the file; pan: AudioFade.side. */
    void play(String path, float volume, int pan, float pitch, int channel) {
        long turn = ++asked;
        queue.post(() -> {
            // With this many newer ones waiting it would be cut off at once: a slow phone must not fall behind the game.
            if (asked - turn >= MAX_STREAMS) return;
            String file = path;
            if (made != null && LoudSound.needed(volume, pitch)) {
                try { file = LoudSound.variant(new File(path), made, volume, pitch).getPath(); }
                catch (IOException | OutOfMemoryError e) { Log.w("WolfNative", "LoudSound " + path, e); }
            }
            int id = sample(file);
            if (id == 0) return;
            float level = Math.min(1, volume);
            float[] how = {level * AudioFade.side(pan, true), level * AudioFade.side(pan, false), LoudSound.restOfPitch(pitch), channel};
            if (ready.contains(id)) { start(id, how); return; }
            ArrayDeque<float[]> late = waiting.computeIfAbsent(id, key -> new ArrayDeque<>());
            if (late.size() == MAX_STREAMS) late.removeFirst();
            late.addLast(how);
        });
    }

    void stop() { stop(ALL); }
    void stop(int channel) { queue.post(() -> silence(channel)); }
    private void silence(int channel) {
        for (Iterator<Map.Entry<Integer, Integer>> it = streams.entrySet().iterator(); it.hasNext(); ) {
            Map.Entry<Integer, Integer> s = it.next();
            if (channel == ALL || s.getValue() == channel) { pool.stop(s.getKey()); it.remove(); }
        }
        for (ArrayDeque<float[]> late : waiting.values()) late.removeIf(p -> channel == ALL || (int) p[3] == channel);
    }

    void unload(String path) {
        queue.post(() -> {
            Integer id = ids.remove(path);
            if (id != null) { pool.unload(id); ready.remove(id); waiting.remove(id); }
        });
    }

    void unloadAll() { queue.post(() -> { silence(ALL); for (int id : ids.values()) pool.unload(id); ids.clear(); ready.clear(); }); }

    void release() { queue.post(() -> pool.release()); thread.quitSafely(); }
}
