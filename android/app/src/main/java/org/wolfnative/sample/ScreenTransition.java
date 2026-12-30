package org.wolfnative.sample;

/** Commands 160–162 and hero transfers. Time advances in logic ticks, independently of Canvas draws.
 * for the original players' picture clocks and colour ramps. */
final class ScreenTransition {
    int type, frames;
    boolean waitFlag;
    boolean frozen, running;
    private boolean wolf3, doubleFade;
    private long start, holdUntil;
    private int duration, phaseTicks;

    void init(boolean wolf3) {
        this.wolf3 = wolf3;
        reset();
        // Default transition duration before any command 160 is 20 frames (2.22/3.69 constructors; t160).
        set(-1, 20);
    }

    void set(int type, int packed) {
        if (type == -2) return; // it only loads its picture again (2.22 FUN_00476220; t160m2)
        this.type = type;
        frames = packed & 0xffff;
        waitFlag = (packed & 0x10000) != 0;
    }

    void prepare() { frozen = true; }

    int execute(long frame) { return start(frame, frames, waitFlag, false); }

    int transfer(long frame, int mode) {
        if (mode != 1 && mode != 2) return 1;
        // Command 130 also yields one tick after the global event lock ends.
        return 1 + start(frame, frames, waitFlag, mode == 2);
    }

    int start(long frame, int length, boolean wait, boolean viaBlack) {
        frozen = running = true;
        start = frame;
        duration = length;
        phaseTicks = Math.max(1, length / FrameStep.step + (wolf3 ? 0 : 1)) * FrameStep.step;
        doubleFade = viaBlack;
        // Even without the wait bit a transfer through black locks events during the first phase.
        int lock = wait ? phaseTicks * (viaBlack ? 2 : 1) : viaBlack ? phaseTicks : 0;
        holdUntil = frame + lock;
        // The wait of an event stands still while events are locked, so only the frame that ends the lock is left to count.
        return lock > 0 ? 1 : 0;
    }

    void advance(long frame) {
        if (running && frame - start >= phaseTicks * (doubleFade ? 2 : 1)) reset();
    }

    boolean holds(long frame) { return running && frame < holdUntil; }
    boolean toBlack(long frame) { return doubleFade && frame - start < phaseTicks; }
    boolean fromBlack(long frame) { return doubleFade && frame - start >= phaseTicks; }

    int opacity(long frame) {
        if (!frozen) return 0;
        if (!running) return 255;
        if (duration == 0) return 0;
        long elapsed = frame - start - (fromBlack(frame) ? phaseTicks : 0);
        // On the command tick the counter has already been decremented once (W2) or twice (W3).
        int left = (int) Math.max(0, duration - elapsed - (wolf3 ? 2 : 1) * FrameStep.step);
        return left * 255 / duration;
    }

    // 256 red levels and a 64-level soft edge. The PC player truncates the border BEFORE scaling.
    static int maskThreshold(int opacity) { return (255 - opacity) * 5 / 4 - 63; }
    static final int MASK_GAIN = 4;
    static int maskScale(int w, int h) { return w == 320 && h == 240 ? 2 : 1; }

    void reset() {
        frozen = running = doubleFade = false;
        holdUntil = 0;
    }
}
