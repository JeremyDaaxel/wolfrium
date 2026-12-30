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
        /** Balance (-255 left, 255 right) and channel of the effect; channel of a stop. */
        final int pan, channel;
        Cue(long due, String file, float volume, float pitch, int pan, int channel) {
            this.due = due; this.file = file; this.volume = volume; this.pitch = pitch; this.pan = pan; this.channel = channel;
        }
    }

    private final ArrayDeque<Cue> pending = new ArrayDeque<>();

    void schedule(long frame, int delay, String file, float volume, float pitch) { schedule(frame, delay, file, volume, pitch, 0, 0); }

    void schedule(long frame, int delay, String file, float volume, float pitch, int pan, int channel) {
        pending.addLast(new Cue(frame + Math.max(0, delay), file, volume, pitch, pan, channel));
    }

    void scheduleStop(long frame, int delay) { scheduleStop(frame, delay, SoundEffects.ALL); }

    void scheduleStop(long frame, int delay, int channel) {
        pending.addLast(new Cue(frame + Math.max(0, delay), null, 0, 0, 0, channel));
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
    void clear(int channel) { pending.removeIf(cue -> channel == SoundEffects.ALL || cue.channel == channel); }
}
