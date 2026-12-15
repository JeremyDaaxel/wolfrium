package org.wolfnative.sample;

/**
 * Fade of one BGM or BGS channel (command 140 "Fade Time"), as Game.exe 2.22 computes it once per frame in
 * FUN_004bb030 (BGM: counter +0x6c, total +0x74, volumes +0x98 old / +0x80 new / +0xa4 start; BGS: +0x70, +0x78,
 * +0xa0 / +0x88 / +0xa8). A command sets counter = total = fade + 1; each frame, before the counter drops by one:
 *   track being replaced or stopped: old * counter / total (truncated)
 *   current track: trunc(new * (total - counter) / total) + start * counter / total (integer division)
 * and the replaced track is released on the frame the counter is 0. So with fade 0 the new track is silent for one
 * frame and the old one keeps its volume for that frame. Volumes are percentages.
 */
final class AudioFade {
    /** -1: no fade running. */
    int counter = -1, total = 1;
    /** Target volume of the current track, volume the replaced track had, and volume the current track starts from. */
    int volume, oldVolume, startVolume;
    /** Results of the last frame(): volumes to apply (-1: leave as is) and whether the replaced track ends now. */
    int currentOut = -1, oldOut = -1;
    boolean releaseOld;

    /** Another track starts (2.22 FUN_0047a5d0): the playing one becomes the replaced track. */
    void play(int newVolume, int fadeFrames) {
        oldVolume = volume; volume = newVolume; startVolume = 0;
        counter = total = fadeFrames + 1;
    }

    /** Stop (entry -1): the playing track fades out as the replaced track. */
    void stop(int fadeFrames) {
        oldVolume = volume; volume = 0; startVolume = 0;
        counter = total = fadeFrames + 1;
    }

    /** The same track gets another volume (2.22 FUN_0047cf40): it goes from the present volume to the new one. */
    void retune(int newVolume, int fadeFrames) {
        startVolume = volume; oldVolume = volume; volume = newVolume;
        counter = total = Math.max(1, fadeFrames + 1);
    }

    /** No fade: the current track is at its volume and nothing is being replaced (map BGM, loaded games). */
    void set(int newVolume) { volume = newVolume; counter = -1; }

    boolean running() { return counter != -1; }

    /** One frame. hasOld / hasCurrent: whether a replaced and a current track exist. */
    void frame(boolean hasOld, boolean hasCurrent) {
        currentOut = oldOut = -1; releaseOld = false;
        if (counter == -1) return;
        if (hasOld) oldOut = (int) ((double) oldVolume * counter / total);
        if (hasCurrent) currentOut = (int) ((double) volume * (total - counter) / total) + startVolume * counter / total;
        if (counter == 0) releaseOld = true;
        counter = counter < 1 ? -1 : counter - 1;
    }
}
