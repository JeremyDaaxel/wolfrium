package org.wolfnative.sample;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Iterator;

/** SE Delay Playback (command 140): due times are WOLF logic frames, independent of display refresh rate. */
final class AudioScheduler {
    static final class Cue {
        final long due;
        final String file;
        final float volume, pitch;
        Cue(long due, String file, float volume, float pitch) {
            this.due = due; this.file = file; this.volume = volume; this.pitch = pitch;
        }
    }

    private final ArrayDeque<Cue> pending = new ArrayDeque<>();

    void schedule(long frame, int delay, String file, float volume, float pitch) {
        pending.addLast(new Cue(frame + Math.max(0, delay), file, volume, pitch));
    }

    void scheduleStop(long frame, int delay) {
        pending.addLast(new Cue(frame + Math.max(0, delay), null, 0, 0));
    }

    ArrayList<Cue> ready(long frame) {
        ArrayList<Cue> out = new ArrayList<>();
        for (Iterator<Cue> it = pending.iterator(); it.hasNext(); ) {
            Cue cue = it.next();
            if (cue.due <= frame) { out.add(cue); it.remove(); }
        }
        return out;
    }

    void cancel(String file) { pending.removeIf(cue -> file.equals(cue.file)); }
    void clear() { pending.clear(); }
}
