package org.wolfnative.sample;

import android.view.KeyEvent;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * WOLF keyboard key codes (official manual, Help/04ev_keyinput.html, image Ev_key_getkey_nanami.png) and the keys a
 * game reads with "Input Key: keyboard, specific key" (123 type 1, flag 0x1000). The on-screen pad shows a button
 * for each of those keys that Confirm, Cancel, Sub and the directions do not already give, so games driven by letter
 * keys (My Cool Maid: A/S/D/F/Q/W) can be played without a keyboard.
 */
final class WolfKeys {
    private static final Map<Integer, String> NAMES = new HashMap<>();
    private static final Map<Integer, Integer> ANDROID = new HashMap<>();

    static {
        String letters = "QWERTYUIOP";
        for (int i = 0; i < letters.length(); i++) name(116 + i, String.valueOf(letters.charAt(i)));
        letters = "ASDFGHJKL";
        for (int i = 0; i < letters.length(); i++) name(130 + i, String.valueOf(letters.charAt(i)));
        letters = "ZXCVBNM";
        for (int i = 0; i < letters.length(); i++) name(144 + i, String.valueOf(letters.charAt(i)));
        for (int i = 1; i <= 9; i++) name(101 + i, String.valueOf(i));
        name(111, "0");
        for (int i = 1; i <= 10; i++) name(158 + i, "F" + i);
        name(187, "F11"); name(188, "F12");
        name(101, "Esc"); name(114, "Back"); name(115, "Tab"); name(128, "Enter"); name(129, "Ctrl"); name(142, "Shift");
        name(154, "Shift"); name(156, "Alt"); name(157, "Space"); name(158, "Caps"); name(112, "-"); name(126, "["); name(127, "]");
        name(139, ";"); name(151, ","); name(152, "."); name(153, "/"); name(143, "\\"); name(297, "Pause"); name(299, "Home");
        for (int i = 0; i < 26; i++) {
            char c = (char) ('A' + i);
            for (Map.Entry<Integer, String> e : NAMES.entrySet()) if (e.getValue().equals(String.valueOf(c))) ANDROID.put(KeyEvent.KEYCODE_A + i, e.getKey());
        }
        for (int i = 1; i <= 9; i++) ANDROID.put(KeyEvent.KEYCODE_0 + i, 101 + i);
        ANDROID.put(KeyEvent.KEYCODE_0, 111);
        for (int i = 0; i < 10; i++) ANDROID.put(KeyEvent.KEYCODE_F1 + i, 159 + i);
        ANDROID.put(KeyEvent.KEYCODE_F11, 187); ANDROID.put(KeyEvent.KEYCODE_F12, 188);
        ANDROID.put(KeyEvent.KEYCODE_TAB, 115);
        ANDROID.put(KeyEvent.KEYCODE_ENTER, 128); ANDROID.put(KeyEvent.KEYCODE_SPACE, 157); ANDROID.put(KeyEvent.KEYCODE_ESCAPE, 101); ANDROID.put(KeyEvent.KEYCODE_DEL, 114);
        ANDROID.put(KeyEvent.KEYCODE_SHIFT_LEFT, 142); ANDROID.put(KeyEvent.KEYCODE_SHIFT_RIGHT, 154);
    }

    private static void name(int code, String label) { NAMES.put(code, label); }

    /** Keys the player can add as buttons (Controls › Key buttons), in keyboard order, by group. */
    static final int[][] CHOOSABLE = {
        {144, 145, 146, 147, 148, 149, 150, 130, 131, 132, 133, 134, 135, 136, 137, 138, 116, 117, 118, 119, 120, 121, 122, 123, 124, 125},
        {102, 103, 104, 105, 106, 107, 108, 109, 110, 111},
        {128, 157, 101, 114, 115, 129, 142, 156},
        {159, 160, 161, 162, 163, 164, 165, 166, 167, 168, 187, 188}};

    static String label(int code) { String n = NAMES.get(code); return n != null ? n : String.valueOf(code); }

    /** WOLF code of a physical key of an attached keyboard, or 0. */
    static int fromAndroid(int keyCode) { Integer c = ANDROID.get(keyCode); return c == null ? 0 : c; }

    /** Key buttons shown by default; the player turns on the others in Controls > Key buttons. */
    static final int DEFAULT_BUTTONS = 9;

    /**
     * Keys the game reads (123 keyboard: specific keys, and "any key" results compared with key codes), minus those
     * the pad already gives, at most DEFAULT_BUTTONS of them (the most compared first), in keyboard order.
     */
    static List<Integer> used(JSONArray commonEvents, JSONArray maps) {
        List<JSONArray> lists = new ArrayList<>();
        Map<Integer, Integer> count = new HashMap<>();
        if (commonEvents != null) for (int i = 0; i < commonEvents.length(); i++) add(lists, commonEvents.optJSONObject(i));
        if (maps != null) for (int i = 0; i < maps.length(); i++) {
            JSONArray split = maps.optJSONObject(i) == null ? null : maps.optJSONObject(i).optJSONArray("keyCodes");
            for (int k = 0; split != null && k < split.length(); k++) count.merge(split.optInt(k), 1, Integer::sum); // split map (WolfConverter)
            JSONArray events = maps.optJSONObject(i) == null ? null : maps.optJSONObject(i).optJSONArray("events");
            for (int e = 0; events != null && e < events.length(); e++) {
                JSONArray pages = events.optJSONObject(e) == null ? null : events.optJSONObject(e).optJSONArray("pages");
                for (int p = 0; pages != null && p < pages.length(); p++) add(lists, pages.optJSONObject(p));
            }
        }
        java.util.Set<Integer> globals = new java.util.HashSet<>();
        for (JSONArray cmds : lists) scan(cmds, count, globals);
        // "Any key" into a common variable that other events compare (YUME-SAME CE222 V15: Q/W/E/S... in CE220 etc.).
        if (!globals.isEmpty()) for (JSONArray cmds : lists) compares(cmds, 0, cmds.length(), globals, count);
        for (int[] given : new int[][]{Input.OK_KEYS, Input.CANCEL_KEYS, Input.SUB_KEYS}) for (int c : given) count.remove(c);
        count.keySet().removeIf(c -> c >= 300 || !NAMES.containsKey(c)); // arrows (300-308) come from the d-pad
        List<Integer> codes = new ArrayList<>(count.keySet());
        codes.sort((a, b) -> !count.get(a).equals(count.get(b)) ? count.get(b) - count.get(a) : a - b);
        codes = new ArrayList<>(new TreeSet<>(codes.subList(0, Math.min(DEFAULT_BUTTONS, codes.size()))));
        return codes;
    }

    private static void add(List<JSONArray> lists, JSONObject owner) {
        JSONArray cmds = owner == null ? null : owner.optJSONArray("commands");
        if (cmds != null) lists.add(cmds);
    }

    /** Event-local variables (map/common self variables); "any key" stored elsewhere is compared game-wide. */
    private static boolean local(int address) { return address >= 1000000 && address < 2000000; }

    private static void scan(JSONArray cmds, Map<Integer, Integer> count, java.util.Set<Integer> globals) {
        for (int i = 0; i < cmds.length(); i++) {
            JSONObject c = cmds.optJSONObject(i);
            if (c == null || c.optInt("code") != 123) continue;
            JSONArray a = c.optJSONArray("args");
            int flags = a == null ? 0 : a.optInt(1, 0);
            if (((flags >> 8) & 15) != 1) continue;
            if ((flags & 0x1000) != 0) { if (a.length() > 2) count.merge(a.optInt(2), 1, Integer::sum); continue; }
            int target = a.optInt(0);
            if (!local(target)) { globals.add(target); continue; }
            // Branches on the value until the next key read (YUME-SAME CE222: 130 A, 131 S; CE215 compares with a
            // variable set to 102 "1" earlier in the event).
            int end = i + 1;
            while (end < cmds.length() && end <= i + 80 && (cmds.optJSONObject(end) == null || cmds.optJSONObject(end).optInt("code") != 123)) end++;
            compares(cmds, i + 1, end, java.util.Collections.singleton(target), count);
        }
    }

    /** Counts "variable = key code" branches on the given variables in cmds[from, to). */
    private static void compares(JSONArray cmds, int from, int to, java.util.Set<Integer> targets, Map<Integer, Integer> count) {
        Map<Integer, Integer> constants = new HashMap<>(); // variables set to a plain number before the branch
        for (int j = 0; j < to; j++) {
            JSONObject b = cmds.optJSONObject(j);
            if (b == null) continue;
            JSONArray t = b.optJSONArray("args");
            if (t == null) continue;
            if (b.optInt("code") == 121 && t.length() >= 4) {
                if (t.optInt(3) == 0 && t.optInt(2) == 0 && t.optInt(1) >= 0 && t.optInt(1) < 1000000) constants.put(t.optInt(0), t.optInt(1));
                else constants.remove(t.optInt(0));
            }
            if (j < from || b.optInt("code") != 111) continue;
            for (int k = 1; k + 2 < t.length(); k += 3) {
                if (!targets.contains(t.optInt(k)) || t.optInt(k + 2) != 2) continue;
                int v = t.optInt(k + 1);
                Integer known = v < 1000000 ? Integer.valueOf(v) : constants.get(v);
                if (known != null) count.merge(known, 1, Integer::sum);
            }
        }
    }
}
