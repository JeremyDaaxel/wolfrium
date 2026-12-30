package org.wolfnative.sample;

import java.util.HashSet;
import java.util.Set;

/**
 * WOLF key state for "Input Key" (123), "Automatic-Keypress" (125) and "Input Enable/Disable" (126).
 * Command layouts: wolfrpg-map-parser extra/wolf/input_key.hexpat. Behavior: editor manual, Event Command "Input Key".
 * Basic bits (shared by 125/126): 1 Confirm, 2 Cancel, 4 Sub-Key, 16 Down, 32 Left, 64 Right, 128 Up.
 * Keyboard codes are 100 + DirectInput scan code (manual: Enter 128, PrtScr 283, Home 299).
 */
final class Input {
    static final int OK = 1, CANCEL = 2, SUB = 4, DOWN = 16, LEFT = 32, RIGHT = 64, UP = 128, DIRS = DOWN | LEFT | RIGHT | UP;
    /** Keyboard codes produced by the on-screen buttons and hardware keys (Enter/Space/Z, Esc/Backspace/X, Shift). */
    static final int[] OK_KEYS = {128, 157, 144}, CANCEL_KEYS = {101, 114, 145}, SUB_KEYS = {146, 142, 154};
    private final int[] confirmKeys = OK_KEYS.clone(), cancelKeys = CANCEL_KEYS.clone(), subKeys = SUB_KEYS.clone();

    void keyboardBindings(int confirm, int cancel, int sub) {
        confirmKeys[2] = confirm;
        cancelKeys[2] = cancel;
        subKeys[0] = sub;
    }

    /** Physically held now; pressed since the last frame (taps shorter than a frame still count once). */
    int held, latched;
    /** State seen by the game this frame and the previous one. */
    int now, before;
    /** Part of now that comes from the player, not from 125. */
    private int pressedNow;
    /** Buttons held this frame without the 126 lock: what a keyboard read sees of the keys behind them. */
    private int rawNow;
    private int autoNext, auto;
    private final Set<Integer> autoKeysNext = new HashSet<>(), autoKeys = new HashSet<>();
    /** Per basic bit: 0 movement and key input OK, 1 movement NO, 2 movement and key input NO. */
    final int[] basicState = new int[8];
    boolean keyboardOff, mouseOff, padOff;
    final Set<Integer> keysOff = new HashSet<>();
    /** Keys allowed again one by one after all of them were disabled: 126 has one table for both (2.22 FUN_0045a420). */
    final Set<Integer> keysOn = new HashSet<>();
    private boolean allowed(int key) { return keyboardOff ? keysOn.contains(key) : !keysOff.contains(key); }
    private void allKeyboard(boolean off) { keyboardOff = off; keysOff.clear(); keysOn.clear(); }
    /** Keyboard keys held on the pad's key buttons or a physical keyboard (WOLF codes, UI thread), and quick taps. */
    final Set<Integer> keysHeld = java.util.concurrent.ConcurrentHashMap.newKeySet(), keysTapped = java.util.concurrent.ConcurrentHashMap.newKeySet();
    private final Set<Integer> keysNow = new HashSet<>(), keysBefore = new HashSet<>();

    /** A key button went down this frame (Input Key "wait" needs a new press). */
    boolean newKey() { for (int k : keysNow) if (!keysBefore.contains(k)) return true; return false; }
    /** Frame of the last press of each basic bit, for the wait-for-input repeat. */
    private final long[] pressFrame = new long[8];
    /** Frame in which each bit last fired a wait-for-input read: one press is delivered once, even if the game
     *  reads the key again in the same frame (menus that loop back to Input Key without a wait). */
    private final long[] firedFrame = {-1, -1, -1, -1, -1, -1, -1, -1};
    long frame;
    /** Touch "mouse": position in game pixels, click held/latched. */
    int mouseX, mouseY;
    boolean mouseHeld, mouseLatched, mouseNow, mouseSeen, mouseBefore;
    private int mouseMask, previousMouseMask, autoMouseNext;
    private final int[] heldFrames = new int[3];

    /** 123 mouse modes as measured; with the wait bit, a new press. A touch supplies the left button. */
    int readMouse(int flags) {
        // Waiting takes only a new press, whatever the high word asks for (2.22 FUN_0044f9f0).
        int mode = (flags & 0x80) != 0 ? 2 : flags >>> 16, selected = (flags >>> 4) & 7;
        int active = mode == 2 ? mouseMask & ~previousMouseMask
                   : mode == 3 ? previousMouseMask & ~mouseMask : mouseMask;
        int button = Integer.numberOfTrailingZeros(active & selected);
        if (button >= 3) return 0;
        return mode == 4 ? heldFrames[button] : 20 + button;
    }

    /** 124 "Other" 7 (left button, 2.22 FUN_00458580): 2 pressed this frame, 1 held, 0 up. */
    int mouseButton() { return !mouseNow ? 0 : mouseBefore ? 1 : 2; }

    /** Return to Title: every input allowed again and nothing left pressed by 125. */
    void reset() {
        java.util.Arrays.fill(basicState, 0);
        mouseOff = padOff = false; allKeyboard(false);
        autoNext = auto = autoMouseNext = 0; autoKeysNext.clear(); autoKeys.clear();
    }

    void press(int bit) { held |= bit; latched |= bit; }
    void release(int bit) { held &= ~bit; }

    /** Buttons held on a gamepad (301 on), those seen this frame and before, and the ones of Sys55-57. */
    final Set<Integer> padHeld = java.util.concurrent.ConcurrentHashMap.newKeySet(), padTapped = java.util.concurrent.ConcurrentHashMap.newKeySet();
    Set<Integer> padNow = new HashSet<>(); private Set<Integer> padBefore = new HashSet<>();
    final int[] padKeys = {301, 302, 303};
    boolean newPad() { for (int b : padNow) if (!padBefore.contains(b)) return true; return false; }
    int padBasic(int button) { int bits = 0; for (int i = 0; i < 3; i++) if (padKeys[i] == button) bits |= 1 << i; return bits; }
    boolean keyAllowed(int code) { return allowed(code); }
    /** Basic input a keyboard key gives, or 0. */
    int basicOf(int code) {
        for (int k : confirmKeys) if (k == code) return OK;
        for (int k : cancelKeys) if (k == code) return CANCEL;
        for (int k : subKeys) if (k == code) return SUB;
        return 0;
    }
    /** Part of now that comes only from keyboard keys. */
    int keyed;
    int keyBits(boolean taps) {
        int bits = 0;
        for (int k : keysHeld) if (allowed(k)) bits |= basicOf(k);
        if (taps) for (int k : keysTapped) if (allowed(k)) bits |= basicOf(k);
        return bits;
    }
    void releaseKeys() { keysHeld.clear(); padHeld.clear(); }

    /** Called once per logic frame before events run. */
    void frame(long frameCount) {
        frame = frameCount;
        before = now;
        auto = autoNext; autoNext = 0;
        autoKeys.clear(); autoKeys.addAll(autoKeysNext); autoKeysNext.clear();
        rawNow = (held | latched) & (devicesOff() ? singleKeys() : -1);
        keyed = keyBits(true) & ~rawNow;
        padBefore = padNow; padNow = new HashSet<>();
        if (!padOff) { padNow.addAll(padHeld); padNow.addAll(padTapped); }
        padTapped.clear();
        int buttons = 0; for (int b : padNow) buttons |= padBasic(b);
        pressedNow = (rawNow | keyed | buttons) & ~disabled(2);
        // A 126 lock stops the player's own presses, not 125 Auto Input (Game.exe 2.20:
        // locked Confirm/Cancel still read 10/11). YUME-SAME locks Confirm and feeds it back from the mouse and A/S keys.
        now = pressedNow | auto;
        for (int i = 0; i < 8; i++) if ((now & (1 << i)) != 0 && (before & (1 << i)) == 0) pressFrame[i] = frameCount;
        latched = 0;
        mouseBefore = mouseNow;
        previousMouseMask = mouseMask;
        mouseMask = autoMouseNext | (!mouseOff && (mouseHeld || mouseLatched) ? 1 : 0);
        autoMouseNext = 0;
        for (int i = 0; i < 3; i++)
            heldFrames[i] = (mouseMask & (1 << i)) == 0 ? 0 : heldFrames[i]+1;
        mouseNow = (mouseMask & 1) != 0; mouseLatched = false;
        keysBefore.clear(); keysBefore.addAll(keysNow);
        keysNow.clear();
        keysNow.addAll(keysHeld); keysNow.addAll(keysTapped);
        if (keyboardOff || !keysOff.isEmpty()) keysNow.removeIf(k -> !allowed(k));
        keysTapped.clear();
        allKeysBefore = allKeys; allKeys = keys();
        for (int k : allKeys) if (!allKeysBefore.contains(k)) keyPress.put(k, frameCount);
        keyPress.keySet().retainAll(allKeys);
    }

    /** keys() as seen at the start of this frame and the previous one, and the frame each key went down. */
    private Set<Integer> allKeys = new HashSet<>(), allKeysBefore = new HashSet<>();
    private final java.util.Map<Integer, Long> keyPress = new java.util.HashMap<>();

    /** 123 high mode on a specific keyboard key: 2 pressed this frame, 3 released this frame
     *  4 frames held (1 on the press frame). Pressed and released return the key code. */
    int keyMode(int code, int mode) {
        boolean n = allKeys.contains(code), b = allKeysBefore.contains(code);
        if (mode == 2) return n && !b ? code : 0;
        if (mode == 3) return b && !n ? code : 0;
        Long p = keyPress.get(code);
        return n && p != null ? (int) (frame - p + 1) : 0;
    }

    /** Frames the longest-held of the given basic bits has been down (1 on the press frame), 0 if none is down. */
    int heldFrames(int bits) {
        long first = Long.MAX_VALUE;
        for (int i = 0; i < 8; i++) if ((bits & now & (1 << i)) != 0) first = Math.min(first, pressFrame[i]);
        return first == Long.MAX_VALUE ? 0 : (int) (frame - first + 1);
    }

    private boolean devicesOff() { return keyboardOff && padOff; }
    /** Basic bits whose keyboard keys were allowed one by one. */
    private int singleKeys() {
        if (keysOn.isEmpty()) return 0;
        int bits = 0;
        for (int k : confirmKeys) if (keysOn.contains(k)) bits |= OK;
        for (int k : cancelKeys) if (keysOn.contains(k)) bits |= CANCEL;
        for (int k : subKeys) if (keysOn.contains(k)) bits |= SUB;
        if (keysOn.contains(300)) bits |= UP;
        if (keysOn.contains(303)) bits |= LEFT;
        if (keysOn.contains(305)) bits |= RIGHT;
        if (keysOn.contains(308)) bits |= DOWN;
        return bits;
    }

    /** Bits whose state is at least the given level (1 movement NO, 2 key input NO). */
    int disabled(int level) { int m = 0; for (int i = 0; i < 8; i++) if (basicState[i] >= level) m |= 1 << i; return m; }

    boolean movementAllowed(int bit) { return basicState[Integer.numberOfTrailingZeros(bit)] == 0; }

    /** 125. args[0]: byte 3 type (0 basic, 0x10 keyboard, 0x20 mouse), low byte options; args[1] key code. */
    /** Direction bits of 125 Auto Input in the key state of this frame (given by an event on the previous frame). */
    int autoDirections() { return auto & DIRS; }

    /** Basic bits newly pressed this frame by 125 Auto Input. */
    int autoPressed() { return auto & now & ~before; }

    boolean automatic(int flags, int keyCode) {
        int type = (flags >>> 24) & 0xFF;
        if (type == 0) { autoNext |= flags & 0xF7; return true; }
        if (type == 0x20 && (flags & 0xffffff) <= 7) { autoMouseNext |= flags & 7; return true; }
        if (type == 0x10) {
            autoKeysNext.add(keyCode);
            for (int k : confirmKeys) if (k == keyCode) autoNext |= OK;
            for (int k : cancelKeys) if (k == keyCode) autoNext |= CANCEL;
            for (int k : subKeys) if (k == keyCode) autoNext |= SUB;
            return true;
        }
        return false;
    }

    /** 126. args[0]: byte 3 type (0 basic, 0x10 device); basic: byte 0 inputs, byte 1 state; device: byte 0 which, byte 1 disable. */
    boolean toggle(int flags, int keyCode) {
        int type = (flags >>> 24) & 0xFF, b0 = flags & 0xFF, b1 = (flags >> 8) & 0xFF;
        if (type == 0) {
            if (b1 > 2) return false;
            for (int i = 0; i < 8; i++) if ((b0 & (1 << i)) != 0) basicState[i] = b1;
            return true;
        }
        if (type == 0x10) {
            boolean off = b1 != 0;
            switch (b0) {
                case 0:
                    if (keyCode == -1) allKeyboard(off);
                    else if (keyboardOff) { if (off) keysOn.remove(keyCode); else keysOn.add(keyCode); }
                    else if (off) keysOff.add(keyCode); else keysOff.remove(keyCode);
                    return true;
                case 1: mouseOff = off; return true;
                case 2: padOff = off; return true;
                case 3: allKeyboard(off); mouseOff = padOff = off; return true;
                default: return false;
            }
        }
        return false;
    }

    /** Whether the bit fires this frame in wait-for-input mode: on press, then repeating (frames first/next) if allowed. */
    boolean waitTrigger(int bit, boolean repeat, int first, int next) {
        if ((now & bit) == 0) return false;
        int i = Integer.numberOfTrailingZeros(bit);
        if (firedFrame[i] == frame) return false;
        boolean fire = frame == pressFrame[i] || repeat && repeats(bit, first, next);
        if (fire) firedFrame[i] = frame;
        return fire;
    }

    /** A held bit counts as pressed on its first frame, after `first` more and then every `next`. */
    boolean repeats(int bit, int first, int next) {
        if ((now & bit) == 0) return false;
        long since = frame - pressFrame[Integer.numberOfTrailingZeros(bit)];
        return since == 0 || since >= Math.max(1, first) && (since - Math.max(1, first)) % Math.max(1, next) == 0;
    }

    // 123, two/three: the newest arrow wins. Simultaneous presses prefer
    // right over left, down over up and the horizontal axis in mode 1.
    int readDirection(int mode, int d) {
        int x = latest(d & RIGHT, d & LEFT);
        int y = latest(d & DOWN, d & UP);
        return numpad(mode == 1 ? latest(x, y) : x | y);
    }

    private int latest(int a, int b) {
        if (a == 0 || b == 0) return a | b;
        return pressFrame[Integer.numberOfTrailingZeros(a)] >= pressFrame[Integer.numberOfTrailingZeros(b)] ? a : b;
    }

    static int numpad(int d) {
        int x = (d & Input.LEFT) != 0 ? -1 : (d & Input.RIGHT) != 0 ? 1 : 0, y = (d & Input.UP) != 0 ? -1 : (d & Input.DOWN) != 0 ? 1 : 0;
        return (y < 0 ? 8 : y > 0 ? 2 : 5) + x;
    }

    /** Value of a basic Input Key read (no wait) for the given input bits: 10/11/12 or a numpad direction. */
    static int basicValue(int opt, int bits) {
        if ((opt & 0x10) != 0 && (bits & OK) != 0) return 10;
        if ((opt & 0x20) != 0 && (bits & CANCEL) != 0) return 11;
        if ((opt & 0x40) != 0 && (bits & SUB) != 0) return 12;
        int mode = opt & 15, d = bits & DIRS;
        if (mode == 0 || mode > 8 || d == 0) return 0;
        int v = numpad(d);
        if (mode == 1 && v % 2 == 1) v = (d & LEFT) != 0 ? 4 : 6;
        switch (mode) {
            case 3: return v == 8 ? 8 : 0;
            case 4: return v == 2 ? 2 : 0;
            case 5: return v == 4 ? 4 : 0;
            case 6: return v == 6 ? 6 : 0;
            case 7: return v == 8 || v == 2 ? v : 0;
            case 8: return v == 4 || v == 6 ? v : 0;
            default: return v;
        }
    }

    /** The input bits behind basicValue's answer: the button, or the held directions. */
    static int basicBits(int opt, int bits) {
        if ((opt & 0x10) != 0 && (bits & OK) != 0) return OK;
        if ((opt & 0x20) != 0 && (bits & CANCEL) != 0) return CANCEL;
        if ((opt & 0x40) != 0 && (bits & SUB) != 0) return SUB;
        return bits & DIRS;
    }

    /** 123 high modes (bits 16.) measured by GamePro 3.717: 1 reads like 0, 2 pressed this frame
     * 3 released this frame, 4 frames held. Basic inputs and a specific keyboard key; any key by (3.69);
     *  -1 for other variants (the pad: not measured). Mode 1 is handled by the caller as mode 0. */
    int keyHighMode(int flags, int keyCode) {
        int high = flags >>> 16, opt = flags & 0xFF, type = (flags >> 8) & 15;
        if (high < 2 || high > 4 || (flags & 0xE000) != 0) return -1;
        if (type == 0) {
            if (high == 4) return basicValue(opt, now) == 0 ? 0 : heldFrames(basicBits(opt, now));
            return basicValue(opt, high == 2 ? now & ~before : before & ~now);
        }
        if (type == 1 && (flags & 0x1000) != 0) return keyMode(keyCode, high);
        // Waiting for any key to go up never ends: 3.69 asks for one that was and was not down (FUN_00945160).
        if (type == 1 && (opt & 0x7F) == 0) return high == 3 && opt != 0 ? 0 : anyKeyMode(high);
        return -1;
    }

    /**
     * Keys "any key" can report: Game.exe scans scan codes 2..0x92 (codes 102..246) and skips Esc, Backspace, Enter,
     * both Shifts, Space, Caps Lock and Kana (2.20 FUN_004297a0, 3.69 the same loop), so it never reports those or the
     * arrows, which only specific-key reads see.
     */
    static boolean anyKey(int code) {
        int scan = code - 100;
        return scan >= 2 && scan < 0x93 && scan != 0x0e && scan != 0x1c && scan != 0x2a && scan != 0x36 && scan != 0x39
            && scan != 0x3a && scan != 0x70;
    }

    /** "Any key" in a high mode (keytwo37): the lowest key pressed (2) or released (3) this frame
     *  or the frames of the one held longest (4). Keys "any key" never reports (anyKey) do not count. */
    private int anyKeyMode(int mode) {
        int best = 0;
        Set<Integer> from = new HashSet<>(allKeys); from.addAll(allKeysBefore);
        for (int k : from) {
            int v = anyKey(k) ? keyMode(k, mode) : 0;
            if (v > 0 && (best == 0 || (mode == 4 ? v > best : v < best))) best = v;
        }
        return best;
    }

    /** 123 "wait" on the keyboard. WOLF 2: a named key counts while it is down, "any key" when the lowest key
     *  down is another one than before. WOLF 3: only what goes down in this frame. */
    int waitKey(int code, boolean named, boolean wolf3) {
        if (wolf3) return named ? keyMode(code, 2) : anyKeyMode(2);
        if (named) return allKeys.contains(code) ? code : 0;
        int low = lowest(allKeys); return low == lowest(allKeysBefore) ? 0 : low;
    }
    private static int lowest(Set<Integer> keys) {
        int best = 0;
        for (int k : keys) if (anyKey(k) && (best == 0 || k < best)) best = k;
        return best;
    }

    /** Sys strings 1-3: the name of a bound key. */
    static String keyName(int code) {
        final String row = "..1234567890-^..QWERTYUIOP@[..ASDFGHJKL;:..]ZXCVBNM,./"; int scan = code - 100;
        if (scan >= 2 && scan < row.length() && row.charAt(scan) != '.' || scan == 52) return row.substring(scan, scan + 1);
        if (scan >= 59 && scan <= 68) return "F" + (scan - 58);
        switch (scan) {
            case 1: return "Esc"; case 14: return "BackSpace"; case 15: return "Tab"; case 28: case 156: return "Enter"; case 29: case 157: return "Ctrl";
            case 42: case 54: return "Shift"; case 56: case 184: return "Alt"; case 57: return "Space"; case 200: return "Up"; case 203: return "Left";
            case 205: return "Right"; case 208: return "Down"; default: return "";
        }
    }

    /** Keyboard codes held this frame (on-screen buttons map to their keyboard keys) plus automatic ones. */
    Set<Integer> keys() {
        Set<Integer> k = new HashSet<>(autoKeys);
        k.addAll(keysNow);
        if (!keyboardOff || !keysOn.isEmpty()) {
            // Only physical presses: a 125 basic Confirm does not read as key 128 on PC (column 0x1100).
            // The 126 basic lock does not hide them: Game.exe reads the keyboard from its raw key table (2.20
            // FUN_004297a0, 3.69 FUN_00945xxx), never from the basic-button flags 126 writes (2.20 DAT_00a0265d..63).
            // So the pad's buttons and d-pad read as the keys behind them (Z/Enter/Space, X/Esc/Back, C/Shift, arrows).
            int pressed = rawNow; Set<Integer> raw = new HashSet<>();
            if ((pressed & OK) != 0) for (int c : confirmKeys) raw.add(c);
            if ((pressed & CANCEL) != 0) for (int c : cancelKeys) raw.add(c);
            if ((pressed & SUB) != 0) for (int c : subKeys) raw.add(c);
            if ((pressed & UP) != 0) raw.add(300);
            if ((pressed & LEFT) != 0) raw.add(303);
            if ((pressed & RIGHT) != 0) raw.add(305);
            if ((pressed & DOWN) != 0) raw.add(308);
            for (int c : raw) if (allowed(c)) k.add(c); // a key given by 125 is read even when it is disabled
        }
        return k;
    }
}
