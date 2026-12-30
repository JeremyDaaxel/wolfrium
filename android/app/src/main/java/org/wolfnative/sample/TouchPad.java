package org.wolfnative.sample;

import android.graphics.*;
import android.view.MotionEvent;

/**
 * Multitouch virtual gamepad laid out like an Xbox 360 controller.
 *
 * WOLF games are played with the directions plus Confirm, Cancel and the Sub-Key (editor manual, "Controls"); its pad
 * defaults are button 1 = Confirm, 2 = Cancel, 3 = Sub (System Strings 4-6), which XInput pads report as A, B and X.
 * So A (green) confirms, B (red) cancels and X (blue) is the Sub-Key; Y, like Start ("Menú"), sends Cancel, which
 * opens the base system menu. Keyboard keys the game itself reads (WolfKeys.used: Yukino U/Ctrl/S, My Cool Maid
 * Q/W/A/S/D/F) get key buttons with their real names in the free left margin, between Cheats and the stick (rows of
 * three; more keys continue above the face buttons). Cheats (left, text only) and Menú (right) are matching buttons; Settings,
 * in the top-right corner, matches them. Icons are the web UI's Streamline Flex set (PadIcons).
 *
 * Two looks share the layout: "mando" (solid dark buttons, Wolfrium/BoardUI colours, coloured face letters) and
 * "lemuroid" (translucent outlines). An editor moves, resizes (− / + or pinch) and hides the stick and the D-pad.
 * Positions are fractions of the view and sizes multiples of a base unit (the shorter side), kept by the Store.
 */
final class TouchPad {
    interface Listener {
        void direction(int dx, int dy);
        void confirm();
        void cancel();
        void tools();
        /** Cheats button (top left). */
        default void cheats() { }
        /** A control (not the game image) went down: haptic feedback when the player turned it on. */
        default void pressed() { }
        /** Menu button: WOLF base systems open their menu with the Cancel key. */
        void menu();
        void tap(float x, float y);
        /** The finger that tapped the game moves (it drags the mouse) / leaves the screen. */
        default void drag(float x, float y) { }
        default void release() { }
        /** A keyboard key button (WOLF key code) went down / up. */
        default void keyDown(int code) { }
        default void keyUp(int code) { }
        /** The editor closed (Listo); the layout is already saved. */
        default void editorClosed() { }
    }

    /** Persistent settings (MainActivity: SharedPreferences "controls"). */
    interface Store {
        String get(String key, String fallback);
        void put(String key, String value);
    }

    /**
     * Movable controls. FACE is the A/B/X/Y diamond, MENU the Start button, CHEATS its pill (shown only when cheats are
     * on). The keyboard-key buttons are movable too, each on its own (editor index COUNT + key).
     */
    static final int JOY = 0, DPAD = 1, FACE = 2, MENU = 3, CHEATS = 4, COUNT = 5;
    private static final String[] NAMES = {"joy", "dpad", "face", "start", "cheats"};
    /** Default centre (fractions of width/height), size and visibility. The D-pad starts hidden: the stick walks. */
    private static final float[][] DEFAULTS = {{0.10f, 0.70f, 1, 1}, {0.10f, 0.70f, 1, 0}, {0.90f, 0.70f, 1, 1}, {0.90f, 0.24f, 1, 1}, {0.10f, 0.12f, 1, 1}};
    private static final int[][] PAD_DIR = {{0, -1}, {0, 1}, {-1, 0}, {1, 0}};

    /** Face buttons: A, B, X, Y, offsets in the diamond and Xbox 360 colours. */
    private static final int FA = 0, FB = 1, FX = 2, FY = 3;
    private static final String[] FACE_NAMES = {"A", "B", "X", "Y"};
    private static final float[][] FACE_POS = {{0, 1}, {1, 0}, {-1, 0}, {0, -1}};
    private static final int[] FACE_COLORS = {Color.rgb(92, 196, 73), Color.rgb(232, 72, 72), Color.rgb(64, 140, 240), Color.rgb(244, 196, 48)};
    private static final Path SETTINGS = SvgPath.parse(PadIcons.SETTINGS);
    private static final Path ARROW = SvgPath.parse(PadIcons.ARROW);

    // Wolfrium / BoardUI dark surfaces.
    private static final int SURFACE = Color.rgb(24, 24, 27), SURFACE_ON = Color.rgb(63, 63, 70), BORDER = Color.rgb(63, 63, 70),
        TEXT = Color.rgb(244, 244, 245), MUTED = Color.rgb(161, 161, 170), ACCENT = Color.rgb(255, 112, 32);

    private final Listener listener;
    private final Store store;
    private final float density;
    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG), stroke = new Paint(Paint.ANTI_ALIAS_FLAG), label = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final float[] fx = new float[COUNT], fy = new float[COUNT], size = new float[COUNT];
    private final boolean[] visible = new boolean[COUNT];
    private int w = 1, h = 1;
    private float unit = 1;
    private final RectF tools = new RectF();
    private boolean toolsIconOnly;
    private String style = "mando";
    private int opacity = 75;
    private float knobX, knobY;
    /** Reserve room above the key buttons only when Cheats is enabled in the library settings. */
    private boolean cheatsShown;
    void showCheats(boolean on) { cheatsShown = on; layoutKeys(); }
    private int joyPointer = -1, padPointer = -1, menuPointer = -1, cheatsPointer = -1, dirX, dirY;
    private final int[] facePointer = {-1, -1, -1, -1};
    /** Finger on the game itself (the mouse). */
    private int mousePointer = -1;
    /** Keyboard keys the game reads, one key button each. */
    private int[] keyCodes = new int[0];
    private String[] keyLabels = new String[0];
    private RectF[] keyRects = new RectF[0];
    private int[] keyPointers = new int[0];
    /** Key buttons the player placed (centre as fractions of width/height, size); the others use the default rows. */
    private boolean[] keyPlaced = new boolean[0];
    private float[] kfx = new float[0], kfy = new float[0], ksize = new float[0];

    void setKeys(java.util.List<Integer> codes) {
        int n = codes.size();
        keyCodes = new int[n]; keyLabels = new String[n]; keyRects = new RectF[n]; keyPointers = new int[n];
        keyPlaced = new boolean[n]; kfx = new float[n]; kfy = new float[n]; ksize = new float[n];
        for (int i = 0; i < n; i++) {
            keyCodes[i] = codes.get(i); keyLabels[i] = WolfKeys.label(keyCodes[i]); keyRects[i] = new RectF(); keyPointers[i] = -1; ksize[i] = 1;
            String[] v = store.get("v3.key." + keyCodes[i], "").split(",");
            if (v.length == 3) try {
                kfx[i] = clamp(Float.parseFloat(v[0]), 0, 1); kfy[i] = clamp(Float.parseFloat(v[1]), 0, 1);
                ksize[i] = clamp(Float.parseFloat(v[2]), 0.5f, 2.5f); keyPlaced[i] = true;
            } catch (NumberFormatException ignored) { }
        }
        layoutKeys();
    }

    /**
     * Key buttons the player has not placed go in rows of three under the default Cheats place in the left margin,
     * down to the default stick; keys that do not fit there continue in rows above the default face buttons. Only the
     * default places are used, so moving another control never moves a key.
     */
    private void layoutKeys() {
        if (keyRects.length == 0) return;
        float s = unit * 0.085f, gap = s * 0.28f;
        float leftX = DEFAULTS[JOY][0] * w, rightX = DEFAULTS[FACE][0] * w, faceY = DEFAULTS[FACE][1] * h, faceSpan = unit * 0.058f * 2.5f;
        float pillH = unit * 0.085f, pillY = DEFAULTS[CHEATS][1] * h;
        float top = (cheatsShown ? pillY + pillH / 2 : pillY - pillH / 2) + gap * 1.5f;
        float walkTop = DEFAULTS[JOY][1] * h - unit * 0.17f;
        int leftRows = Math.max(0, (int) ((walkTop - gap - top + gap) / (s + gap)));
        int leftCount = Math.min(keyRects.length, leftRows * 3);
        for (int i = 0; i < keyRects.length; i++) {
            boolean left = i < leftCount;
            int k = left ? i : i - leftCount, n = left ? leftCount : keyRects.length - leftCount;
            int r = k / 3, c = k % 3, inRow = Math.min(3, n - r * 3);
            float rowW = inRow * s + (inRow - 1) * gap, x0 = (left ? leftX : rightX) - rowW / 2;
            float y = left ? top + r * (s + gap) : faceY - faceSpan - gap - (r + 1) * (s + gap) + gap;
            if (keyPlaced[i]) {
                float ks = s * ksize[i], kx = kfx[i] * w, ky = kfy[i] * h;
                keyRects[i].set(kx - ks / 2, ky - ks / 2, kx + ks / 2, ky + ks / 2);
            } else keyRects[i].set(x0 + c * (s + gap), y, x0 + c * (s + gap) + s, y + s);
        }
    }

    private int keyAt(float x, float y) {
        for (int i = 0; i < keyRects.length; i++) { RectF r = new RectF(keyRects[i]); r.inset(-4 * density, -4 * density); if (r.contains(x, y)) return i; }
        return -1;
    }

    private void releaseKey(int i) { if (i >= 0 && i < keyPointers.length && keyPointers[i] >= 0) { keyPointers[i] = -1; listener.keyUp(keyCodes[i]); } }

    // Editor
    private boolean editing;
    private int selected = -1, dragPointer = -1;
    private float dragDX, dragDY, pinchStart, pinchSize;
    private final RectF[] editButtons = {new RectF(), new RectF(), new RectF(), new RectF(), new RectF()};
    private static String[] editLabels() { return new String[] {"−", "+", AppLanguage.tr("Cruceta", "D-pad"), AppLanguage.tr("Restablecer", "Reset"), AppLanguage.tr("Listo", "Done")}; }
    private final RectF editBar = new RectF();

    /** The labels' font (Inter, Wolfrium's UI font). */
    void setTypeface(Typeface face) { label.setTypeface(face); label.setFakeBoldText(false); }

    TouchPad(Listener listener, float density, Store store) {
        this.listener = listener;
        this.density = density;
        this.store = store;
        stroke.setStyle(Paint.Style.STROKE);
        label.setTextAlign(Paint.Align.CENTER);
        label.setFakeBoldText(true);
        load();
    }

    // ---------------------------------------------------------------- settings

    private void load() {
        style = store.get("style", "mando");
        try { opacity = Integer.parseInt(store.get("opacity", "75")); } catch (NumberFormatException e) { opacity = 75; }
        for (int i = 0; i < COUNT; i++) {
            fx[i] = DEFAULTS[i][0]; fy[i] = DEFAULTS[i][1]; size[i] = DEFAULTS[i][2]; visible[i] = DEFAULTS[i][3] != 0;
            // "v3" keys: layouts saved for the previous five-control pad do not fit this one.
            String[] v = store.get("v3." + NAMES[i], "").split(",");
            if (v.length == 4) try {
                fx[i] = clamp(Float.parseFloat(v[0]), 0, 1); fy[i] = clamp(Float.parseFloat(v[1]), 0, 1);
                size[i] = clamp(Float.parseFloat(v[2]), 0.5f, 2.5f); visible[i] = !"0".equals(v[3]);
            } catch (NumberFormatException ignored) { }
            // Saved by an earlier version at its default place, which is now under Settings.
            if (i == MENU && Math.abs(fx[i] - 0.86f) < 0.001f && Math.abs(fy[i] - 0.12f) < 0.001f) { fx[i] = DEFAULTS[i][0]; fy[i] = DEFAULTS[i][1]; }
        }
    }

    private void save() {
        for (int i = 0; i < COUNT; i++) store.put("v3." + NAMES[i], fx[i] + "," + fy[i] + "," + size[i] + "," + (visible[i] ? 1 : 0));
        for (int k = 0; k < keyCodes.length; k++) store.put("v3.key." + keyCodes[k], keyPlaced[k] ? kfx[k] + "," + kfy[k] + "," + ksize[k] : "");
    }

    String style() { return style; }
    void setStyle(String s) { style = s; store.put("style", s); }
    int opacity() { return opacity; }
    void setOpacity(int percent) { opacity = percent; store.put("opacity", String.valueOf(percent)); }

    void startEditing() { reset(); editing = true; selected = -1; }
    boolean editing() { return editing; }
    void finishEditing() { save(); editing = false; selected = -1; reset(); listener.editorClosed(); }

    private void resetLayout() {
        for (int i = 0; i < COUNT; i++) { fx[i] = DEFAULTS[i][0]; fy[i] = DEFAULTS[i][1]; size[i] = DEFAULTS[i][2]; visible[i] = DEFAULTS[i][3] != 0; }
        for (int k = 0; k < keyPlaced.length; k++) { keyPlaced[k] = false; ksize[k] = 1; }
        layoutKeys();
    }

    // ---------------------------------------------------------------- geometry

    void layout(int w, int h, float gameLeft, float gameRight) {
        this.w = Math.max(1, w); this.h = Math.max(1, h);
        unit = Math.min(w, h);
        layoutGear();
        if (joyPointer < 0) { knobX = cx(JOY); knobY = cy(JOY); }
        layoutEditBar();
        layoutKeys();
    }

    /** Editor toolbar: one dark bar at the top centre holding − + | Cruceta/Joystick | Restablecer Listo. */
    private void layoutEditBar() {
        float bh = 40 * density, pad = 6 * density, gap = 4 * density, sep = 10 * density;
        label.setTextSize(14 * density);
        float[] bw = new float[5];
        for (int i = 0; i < 5; i++) bw[i] = i < 2 ? bh * 1.15f : Math.max(i == 2 ? label.measureText("Joystick") : 0, label.measureText(editLabels()[i])) + 32 * density;
        float total = pad * 2 + bw[0] + bw[1] + bw[2] + bw[3] + bw[4] + gap * 2 + sep * 2;
        float x = (w - total) / 2, top = 14 * density;
        editBar.set(x, top, x + total, top + bh + pad * 2);
        x += pad;
        for (int i = 0; i < 5; i++) {
            editButtons[i].set(x, top + pad, x + bw[i], top + pad + bh);
            x += bw[i] + (i == 1 || i == 2 ? sep : gap);
        }
    }

    private static String settingsLabel() { return AppLanguage.tr("Ajustes", "Settings"); }

    /** Settings: across from Cheats, over the face buttons, as wide as its word needs (it does not move). Only the icon,
     * in the corner, when the player has placed another button there. */
    private void layoutGear() {
        float d = unit * 0.085f, y = DEFAULTS[CHEATS][1] * h, margin = 12 * density;
        label.setTextSize(d * 0.38f);
        float half = Math.max(unit * 0.21f, label.measureText(settingsLabel()) + d * 1.1f) / 2;
        float x = Math.min(DEFAULTS[FACE][0] * w, w - margin - half);
        tools.set(x - half, y - d / 2, x + half, y + d / 2);
        toolsIconOnly = RectF.intersects(tools, pillRect(false)) || cheatsShown && RectF.intersects(tools, pillRect(true));
        for (int i = 0; i < keyRects.length && !toolsIconOnly; i++) toolsIconOnly = RectF.intersects(tools, keyRects[i]);
        if (toolsIconOnly) tools.set(w - 28 * density - d, y - d / 2, w - 28 * density, y + d / 2);
    }

    private float cx(int i) { return fx[i] * w; }
    private float cy(int i) { return fy[i] * h; }
    private float joyR() { return unit * 0.17f * size[JOY]; }
    private float padR() { return unit * 0.15f * size[DPAD]; }
    private float buttonR() { return unit * 0.058f * size[FACE]; }
    /** Distance from the diamond's centre to each face button's centre. */
    private float faceOffset() { return buttonR() * 1.5f; }
    private float faceSpan() { return faceOffset() + buttonR(); }
    private float faceX(int b) { return cx(FACE) + FACE_POS[b][0] * faceOffset(); }
    private float faceY(int b) { return cy(FACE) + FACE_POS[b][1] * faceOffset(); }
    private boolean faceUsed(int b) { return true; }
    private RectF menuRect() { return pillRect(false); }
    /** Menú and Cheats: two buttons, each placed and sized on its own. */
    private RectF pillRect(boolean cheatsPill) {
        int i = cheatsPill ? CHEATS : MENU;
        float mw = unit * 0.21f * size[i], mh = unit * 0.085f * size[i];
        float x = cx(i), y = cy(i);
        return new RectF(x - mw / 2, y - mh / 2, x + mw / 2, y + mh / 2);
    }
    /** Hit radius of a control (generous: fingers are wider than the drawing). */
    private float reach(int i) {
        switch (i) {
            case JOY: return joyR() * 1.5f;
            case DPAD: return padR() * 1.2f;
            case MENU: return menuRect().width() * 0.65f;
            case CHEATS: return pillRect(true).width() * 0.65f;
            default: return faceSpan() * 1.15f;
        }
    }

    /** Opacity 0 hides the controls: only Menu, Cheats and the gear stay, drawn at 75 %, and taps go to the game. */
    private boolean bare() { return opacity == 0 && !editing; }
    private int alpha(float a) { return Math.round(clamp(a * (opacity == 0 ? 75 : opacity) / 100f, 0, 255)); }
    private int withAlpha(int color, float a) { return Color.argb(alpha(a), Color.red(color), Color.green(color), Color.blue(color)); }

    // ---------------------------------------------------------------- drawing

    void draw(Canvas c) {
        boolean mando = !"lemuroid".equals(style);
        if (editing) {
            fill.setColor(Color.argb(90, 0, 0, 0));
            c.drawRect(0, 0, w, h, fill);
        }
        boolean bare = bare();
        if (visible[JOY] && !bare) stick(c, mando);
        if (visible[DPAD] && !bare) dpad(c, mando);
        if (!bare) for (int b = 0; b < 4; b++) if (faceUsed(b) || editing) faceButton(c, b, mando);
        menuButton(c, mando);
        if (!bare) keyButtons(c, mando);
        if (cheatsShown && !bare) pill(c, mando, pillRect(true), cheatsPointer >= 0, null, AppLanguage.tr("Cheats", "Cheats"), false);
        if (!editing) gear(c, mando);
        if (editing) editorOverlay(c);
    }

    private void surface(Canvas c, boolean mando, boolean on, float dim, RectF r, float round) {
        fill.setColor(mando ? withAlpha(on ? SURFACE_ON : SURFACE, (on ? 250 : 215) * dim) : Color.argb(alpha((on ? 140 : 40) * dim), 255, 255, 255));
        c.drawRoundRect(r, round, round, fill);
        stroke.setStrokeWidth(1.5f * density);
        stroke.setColor(mando ? withAlpha(BORDER, 230 * dim) : Color.argb(alpha(180 * dim), 255, 255, 255));
        c.drawRoundRect(r, round, round, stroke);
    }

    private void stick(Canvas c, boolean mando) {
        float x = cx(JOY), y = cy(JOY), r = joyR(), dim = visible[JOY] ? 1 : 0.35f;
        surface(c, mando, false, dim, new RectF(x - r, y - r, x + r, y + r), r);
        stroke.setStrokeWidth(1.2f * density); stroke.setColor(mando ? withAlpha(BORDER, 160 * dim) : Color.argb(alpha(90 * dim), 255, 255, 255));
        c.drawCircle(x, y, r * 0.62f, stroke);
        for (int i = 0; i < 4; i++) arrow(c, x + PAD_DIR[i][0] * r * 0.82f, y + PAD_DIR[i][1] * r * 0.82f, PAD_DIR[i][0], PAD_DIR[i][1], r * 0.07f,
            dirActive(i) && joyPointer >= 0, mando ? withAlpha(MUTED, 200 * dim) : Color.argb(alpha(190 * dim), 255, 255, 255));
        float k = r * 0.44f;
        boolean on = joyPointer >= 0;
        if (mando) {
            fill.setColor(withAlpha(on ? Color.rgb(82, 82, 91) : Color.rgb(52, 52, 58), 250 * dim));
            c.drawCircle(knobX, knobY, k, fill);
            stroke.setStrokeWidth(2 * density); stroke.setColor(withAlpha(on ? ACCENT : Color.rgb(24, 24, 27), 240 * dim));
            c.drawCircle(knobX, knobY, k * 0.8f, stroke);
        } else {
            fill.setColor(Color.argb(alpha((on ? 200 : 120) * dim), 255, 255, 255));
            c.drawCircle(knobX, knobY, k, fill);
        }
    }

    private void dpad(Canvas c, boolean mando) {
        float x = cx(DPAD), y = cy(DPAD), r = padR(), arm = r * 0.36f, dim = visible[DPAD] ? 1 : 0.35f;
        Path cross = new Path();
        cross.addRoundRect(new RectF(x - arm, y - r, x + arm, y + r), arm * 0.35f, arm * 0.35f, Path.Direction.CW);
        cross.addRoundRect(new RectF(x - r, y - arm, x + r, y + arm), arm * 0.35f, arm * 0.35f, Path.Direction.CW);
        cross.setFillType(Path.FillType.WINDING);
        Path outline = new Path();
        outline.op(cross, new Path(), Path.Op.UNION);
        fill.setColor(mando ? withAlpha(SURFACE, 215 * dim) : Color.argb(alpha(40 * dim), 255, 255, 255));
        c.drawPath(outline, fill);
        stroke.setStrokeWidth(1.5f * density); stroke.setColor(mando ? withAlpha(BORDER, 230 * dim) : Color.argb(alpha(180 * dim), 255, 255, 255));
        c.drawPath(outline, stroke);
        for (int i = 0; i < 4; i++) {
            boolean on = padPointer >= 0 && dirActive(i); // held: only the arrow changes colour
            arrow(c, x + PAD_DIR[i][0] * r * 0.66f, y + PAD_DIR[i][1] * r * 0.66f, PAD_DIR[i][0], PAD_DIR[i][1], arm * 0.38f, on,
                mando ? withAlpha(MUTED, 220 * dim) : Color.argb(alpha(210 * dim), 255, 255, 255));
        }
    }

    private void faceButton(Canvas c, int b, boolean mando) {
        float x = faceX(b), y = faceY(b), r = buttonR(), dim = faceUsed(b) ? 1 : 0.35f;
        boolean on = facePointer[b] >= 0;
        int color = FACE_COLORS[b];
        if (mando) {
            fill.setColor(on ? withAlpha(color, 255) : withAlpha(SURFACE, 220 * dim));
            c.drawCircle(x, y, r, fill);
            stroke.setStrokeWidth(2 * density); stroke.setColor(withAlpha(color, (on ? 255 : 200) * dim));
            c.drawCircle(x, y, r - density, stroke);
            label.setColor(on ? withAlpha(SURFACE, 255) : withAlpha(color, 255 * dim));
        } else {
            fill.setColor(Color.argb(alpha((on ? 140 : 40) * dim), 255, 255, 255));
            c.drawCircle(x, y, r, fill);
            stroke.setStrokeWidth(2 * density); stroke.setColor(Color.argb(alpha(180 * dim), 255, 255, 255));
            c.drawCircle(x, y, r, stroke);
            label.setColor(Color.argb(alpha(230 * dim), 255, 255, 255));
        }
        label.setTextSize(r * 0.9f);
        c.drawText(FACE_NAMES[b], x, y + r * 0.32f, label);
    }

    private void menuButton(Canvas c, boolean mando) { pill(c, mando, menuRect(), menuPointer >= 0, null, AppLanguage.tr("Menú", "Menu"), true); }

    /** Corners of Menú, Cheats and the gear, by their height: about 8 dp at the default size. */
    private static final float CORNER = 0.24f;

    /** Button with an icon (null: the three-line menu glyph) and a label, centred together. */
    private void pill(Canvas c, boolean mando, RectF m, boolean on, Path icon, String text, boolean withIcon) {
        surface(c, mando, on, 1, m, m.height() * CORNER);
        int ink = mando ? withAlpha(TEXT, 245) : Color.argb(alpha(240), 255, 255, 255);
        label.setTextSize(m.height() * 0.38f);
        float is = withIcon ? m.height() * 0.42f : 0, gap = withIcon ? m.height() * 0.2f : 0, tw = label.measureText(text);
        float x0 = m.centerX() - (is + gap + tw) / 2;
        if (withIcon) icon(c, icon, x0, m.centerY() - is / 2, is, ink);
        label.setColor(ink);
        label.setTextAlign(Paint.Align.LEFT);
        c.drawText(text, x0 + is + gap, m.centerY() + m.height() * 0.13f, label);
        label.setTextAlign(Paint.Align.CENTER);
    }

    /** Draws a 14x14 Flex icon at (x, y) with side s; null draws three round lines (menu). */
    private void icon(Canvas c, Path icon, float x, float y, float s, int color) {
        if (icon == null) {
            stroke.setStrokeWidth(s * 0.13f); stroke.setStrokeCap(Paint.Cap.ROUND); stroke.setColor(color);
            for (int k = 0; k < 3; k++) { float ly = y + s * (0.2f + 0.3f * k); c.drawLine(x + s * 0.1f, ly, x + s * 0.9f, ly, stroke); }
            stroke.setStrokeCap(Paint.Cap.BUTT);
            return;
        }
        c.save(); c.translate(x, y); c.scale(s / 14f, s / 14f);
        fill.setColor(color); c.drawPath(icon, fill);
        c.restore();
    }

    /** Keyboard-key buttons: rounded squares with the key's name, like keycaps. */
    private void keyButtons(Canvas c, boolean mando) {
        for (int i = 0; i < keyRects.length; i++) {
            RectF r = keyRects[i];
            surface(c, mando, keyPointers[i] >= 0, 1, r, r.height() * 0.28f);
            label.setColor(mando ? withAlpha(TEXT, 245) : Color.argb(alpha(240), 255, 255, 255));
            label.setTextSize(r.height() * (keyLabels[i].length() > 2 ? 0.30f : 0.42f));
            c.drawText(keyLabels[i], r.centerX(), r.centerY() + r.height() * 0.15f, label);
        }
    }

    /** Settings: its icon and its name, in the look of Menú. */
    private void gear(Canvas c, boolean mando) {
        layoutGear();
        if (!toolsIconOnly) { pill(c, mando, tools, false, SETTINGS, settingsLabel(), true); return; }
        surface(c, mando, false, 1, tools, tools.height() * CORNER);
        float is = tools.height() * 0.42f;
        icon(c, SETTINGS, tools.centerX() - is / 2, tools.centerY() - is / 2, is, mando ? withAlpha(TEXT, 240) : Color.argb(alpha(240), 255, 255, 255));
    }

    /** Editor: an outline around each control (accent on the selected one), the toolbar and a one-line hint. */
    private void editorOverlay(Canvas c) {
        for (int i = 0; i < COUNT + keyRects.length; i++) {
            if (i < COUNT && (!visible[i] || i == CHEATS && !cheatsShown)) continue;
            RectF b = bounds(i);
            boolean sel = i == selected;
            stroke.setStrokeWidth((sel ? 2.5f : 1.5f) * density);
            stroke.setColor(sel ? Color.rgb(255, 112, 32) : Color.argb(150, 161, 161, 170));
            c.drawRoundRect(b, (i >= COUNT ? 10 : 16) * density, (i >= COUNT ? 10 : 16) * density, stroke);
        }
        float round = editBar.height() / 2;
        fill.setColor(Color.argb(245, 24, 24, 27));
        c.drawRoundRect(editBar, round, round, fill);
        stroke.setStrokeWidth(1.5f * density); stroke.setColor(Color.rgb(63, 63, 70));
        c.drawRoundRect(editBar, round, round, stroke);
        for (int i = 0; i < editButtons.length; i++) {
            RectF r = editButtons[i];
            boolean enabled = i >= 2 || selected >= 0;
            if (i == 4) { fill.setColor(Color.rgb(255, 112, 32)); c.drawRoundRect(r, r.height() / 2, r.height() / 2, fill); }
            label.setColor(i == 4 ? Color.WHITE : enabled ? Color.rgb(244, 244, 245) : Color.rgb(82, 82, 91));
            label.setTextSize(i < 2 ? 22 * density : 14 * density);
            String text = i == 2 ? (visible[JOY] ? AppLanguage.tr("Cruceta", "D-pad") : "Joystick") : editLabels()[i];
            c.drawText(text, r.centerX(), r.centerY() + (i < 2 ? 7.5f : 5) * density, label);
        }
        stroke.setColor(Color.rgb(63, 63, 70)); stroke.setStrokeWidth(1 * density);
        for (int i : new int[]{1, 2}) {
            float x = editButtons[i].right + 5 * density;
            c.drawLine(x, editButtons[i].top + 10 * density, x, editButtons[i].bottom - 10 * density, stroke);
        }
        String hint = selected < 0 ? AppLanguage.tr("Toca un control y arrástralo · pellizca para el tamaño", "Touch a control and drag it · pinch to resize")
            : AppLanguage.tr("Arrastra para mover · − / + o pellizca para el tamaño", "Drag to move · − / + or pinch to resize");
        label.setTextSize(13 * density);
        float tw = label.measureText(hint), top = editBar.bottom + 8 * density, ch = 30 * density;
        RectF chip = new RectF(w / 2f - tw / 2 - 14 * density, top, w / 2f + tw / 2 + 14 * density, top + ch);
        fill.setColor(Color.argb(235, 24, 24, 27));
        c.drawRoundRect(chip, ch / 2, ch / 2, fill);
        label.setColor(Color.rgb(161, 161, 170));
        c.drawText(hint, w / 2f, chip.centerY() + 4.5f * density, label);
    }

    /** Square around a control (the pill's own rectangle for Menú). */
    private RectF bounds(int i) {
        if (i >= COUNT) { RectF k = new RectF(keyRects[i - COUNT]); k.inset(-4 * density, -4 * density); return k; }
        if (i == MENU || i == CHEATS) { RectF m = pillRect(i == CHEATS); m.inset(-6 * density, -6 * density); return m; }
        float r = i == JOY ? joyR() + 8 * density : i == DPAD ? padR() + 8 * density : faceSpan() + 8 * density;
        return new RectF(cx(i) - r, cy(i) - r, cx(i) + r, cy(i) + r);
    }

    /** Arrow of the stick and the D-pad, centred at (x, y) and turned towards (dx, dy); 3 s wide. */
    private void arrow(Canvas c, float x, float y, float dx, float dy, float s, boolean on, int color) {
        c.save(); c.translate(x, y);
        c.rotate(dx > 0 ? 90 : dx < 0 ? -90 : dy > 0 ? 180 : 0);
        icon(c, ARROW, -1.5f * s, -1.5f * s, 3 * s, on ? withAlpha(ACCENT, 255) : color);
        c.restore();
    }

    private boolean dirActive(int i) { return dirX == PAD_DIR[i][0] && dirY == PAD_DIR[i][1] && (dirX != 0 || dirY != 0); }

    // ---------------------------------------------------------------- input

    boolean confirmHeld() { return facePointer[FA] >= 0; }
    boolean cancelHeld() { return facePointer[FB] >= 0; }
    boolean subHeld() { return facePointer[FX] >= 0; }

    /** Releases every control (focus loss, pause, or a new gesture with no finger left down). */
    void reset() {
        if (mousePointer >= 0) { mousePointer = -1; listener.release(); }
        joyPointer = padPointer = menuPointer = cheatsPointer = -1;
        releaseFace(-2);
        for (int i = 0; i < keyPointers.length; i++) releaseKey(i);
        knobX = cx(JOY); knobY = cy(JOY);
        setDirection(0, 0);
    }

    /** Releases face buttons held by finger id (-2: all). Y sends the game's first key. */
    private void releaseFace(int id) {
        for (int b = 0; b < 4; b++) if (facePointer[b] >= 0 && (id == -2 || facePointer[b] == id)) {
            facePointer[b] = -1;
        }
    }

    private static boolean holds(MotionEvent e, int id) {
        for (int i = 0; i < e.getPointerCount(); i++) if (e.getPointerId(i) == id) return true;
        return false;
    }

    /** Releases controls whose finger is no longer part of the event (a lost UP would otherwise leave A held). */
    private void prune(MotionEvent e) {
        for (int b = 0; b < 4; b++) if (facePointer[b] >= 0 && !holds(e, facePointer[b])) releaseFace(facePointer[b]);
        if (menuPointer >= 0 && !holds(e, menuPointer)) menuPointer = -1;
        for (int k = 0; k < keyPointers.length; k++) if (keyPointers[k] >= 0 && !holds(e, keyPointers[k])) releaseKey(k);
        if (joyPointer >= 0 && !holds(e, joyPointer)) { joyPointer = -1; knobX = cx(JOY); knobY = cy(JOY); if (padPointer < 0) setDirection(0, 0); }
        if (padPointer >= 0 && !holds(e, padPointer)) { padPointer = -1; if (joyPointer < 0) setDirection(0, 0); }
    }

    /** Control under (x, y), nearest first among those within reach; -1 for none. */
    private int controlAt(float x, float y, boolean includeHidden) {
        int best = -1; float bestD = Float.MAX_VALUE;
        for (int i = 0; i < COUNT; i++) {
            if (!visible[i] && !includeHidden) continue;
            if (i == CHEATS && (!editing || !cheatsShown)) continue; // in play its pill is checked first
            float d = dist(x, y, cx(i), cy(i));
            if (i == MENU || i == CHEATS) { RectF m = pillRect(i == CHEATS); m.inset(-8 * density, -8 * density); if (!m.contains(x, y)) continue; }
            else if (d > reach(i)) continue;
            if (d < bestD) { bestD = d; best = i; }
        }
        return best;
    }

    /** Face button nearest to (x, y) inside the diamond's reach. */
    private int faceAt(float x, float y) {
        int best = -1; float bestD = Float.MAX_VALUE;
        for (int b = 0; b < 4; b++) {
            if (!faceUsed(b)) continue;
            float d = dist(x, y, faceX(b), faceY(b));
            if (d < bestD) { bestD = d; best = b; }
        }
        return bestD <= buttonR() * 1.45f ? best : -1;
    }

    boolean touch(MotionEvent e) {
        if (editing) return editTouch(e);
        int action = e.getActionMasked(), index = e.getActionIndex();
        if (action == MotionEvent.ACTION_DOWN) reset();
        else if (action == MotionEvent.ACTION_MOVE || action == MotionEvent.ACTION_POINTER_DOWN) prune(e);
        switch (action) {
            case MotionEvent.ACTION_DOWN:
            case MotionEvent.ACTION_POINTER_DOWN: {
                float x = e.getX(index), y = e.getY(index);
                int id = e.getPointerId(index);
                if (tools.contains(x, y)) { listener.pressed(); listener.tools(); return true; }
                RectF cp = pillRect(true); cp.inset(-8 * density, -8 * density);
                if (cheatsShown && !bare() && cp.contains(x, y)) { listener.pressed(); cheatsPointer = id; listener.cheats(); return true; }
                int key = bare() ? -1 : keyAt(x, y);
                if (key >= 0) { if (keyPointers[key] < 0) { keyPointers[key] = id; listener.pressed(); listener.keyDown(keyCodes[key]); } return true; }
                int face = visible[FACE] && !bare() ? faceAt(x, y) : -1;
                if (face >= 0) {
                    listener.pressed();
                    facePointer[face] = id;
                    if (face == FA) listener.confirm();
                    else if (face == FB) listener.cancel();
                    else if (face == FY) listener.menu();
                    return true;
                }
                int control = controlAt(x, y, false);
                if (bare() && control != MENU) control = -1;
                if (control == MENU || control == DPAD || control == JOY) listener.pressed();
                switch (control) {
                    case MENU: menuPointer = id; listener.menu(); break;
                    case DPAD: padPointer = id; padDirection(x, y); break;
                    case JOY: joyPointer = id; moveKnob(x, y); break;
                    case FACE: break; // between the buttons
                    default: mousePointer = id; listener.tap(x, y);
                }
                return true;
            }
            case MotionEvent.ACTION_MOVE:
                for (int i = 0; i < e.getPointerCount(); i++) {
                    if (e.getPointerId(i) == joyPointer) moveKnob(e.getX(i), e.getY(i));
                    else if (e.getPointerId(i) == padPointer) padDirection(e.getX(i), e.getY(i));
                    else if (e.getPointerId(i) == mousePointer) listener.drag(e.getX(i), e.getY(i));
                }
                return true;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_POINTER_UP:
            case MotionEvent.ACTION_CANCEL: {
                int id = action == MotionEvent.ACTION_CANCEL ? -2 : e.getPointerId(index);
                if (id == joyPointer || id == -2) { joyPointer = -1; knobX = cx(JOY); knobY = cy(JOY); setDirection(0, 0); }
                if (id == padPointer || id == -2) { padPointer = -1; setDirection(0, 0); }
                if (id == menuPointer || id == -2) menuPointer = -1;
                if (id == cheatsPointer || id == -2) cheatsPointer = -1;
                if (id == mousePointer || id == -2) {
                    // UP can carry a newer position than the last MOVE.
                    if (id != -2) listener.drag(e.getX(index), e.getY(index));
                    mousePointer = -1;
                    listener.release();
                }
                releaseFace(id);
                for (int k = 0; k < keyPointers.length; k++) if (id == keyPointers[k] || id == -2) releaseKey(k);
                if (action == MotionEvent.ACTION_UP) reset();
                return true;
            }
            default: return true;
        }
    }

    private boolean editTouch(MotionEvent e) {
        int action = e.getActionMasked();
        switch (action) {
            case MotionEvent.ACTION_DOWN: {
                float x = e.getX(), y = e.getY();
                for (int i = 0; i < editButtons.length; i++) if (editButtons[i].contains(x, y)) { editAction(i); return true; }
                int key = keyAt(x, y);
                selected = key >= 0 ? COUNT + key : controlAt(x, y, false);
                if (selected >= 0) { dragPointer = e.getPointerId(0); dragDX = selX() - x; dragDY = selY() - y; }
                return true;
            }
            case MotionEvent.ACTION_POINTER_DOWN:
                if (selected >= 0 && e.getPointerCount() == 2) { pinchStart = spacing(e); pinchSize = selSize(); dragPointer = -1; }
                return true;
            case MotionEvent.ACTION_MOVE:
                if (selected < 0) return true;
                if (e.getPointerCount() >= 2 && pinchStart > 0) {
                    setSelSize(pinchSize * spacing(e) / pinchStart);
                } else if (dragPointer >= 0) {
                    int i = e.findPointerIndex(dragPointer);
                    if (i >= 0) setSelPos(clamp((e.getX(i) + dragDX) / w, 0.02f, 0.98f), clamp((e.getY(i) + dragDY) / h, 0.04f, 0.98f));
                }
                if (selected == JOY) { knobX = cx(JOY); knobY = cy(JOY); }
                layoutKeys();
                return true;
            case MotionEvent.ACTION_POINTER_UP:
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                if (e.getPointerCount() <= 2) pinchStart = 0;
                if (action != MotionEvent.ACTION_POINTER_UP) dragPointer = -1;
                return true;
            default: return true;
        }
    }

    private void editAction(int i) {
        switch (i) {
            case 0: if (selected >= 0) setSelSize(selSize() - 0.1f); break;
            case 1: if (selected >= 0) setSelSize(selSize() + 0.1f); break;
            case 2: { // swap stick and D-pad in the same place: one way to walk at a time
                int from = visible[JOY] ? JOY : DPAD, to = from == JOY ? DPAD : JOY;
                fx[to] = fx[from]; fy[to] = fy[from];
                visible[from] = false; visible[to] = true;
                if (selected == from) selected = to;
            } break;
            case 3: resetLayout(); selected = -1; break;
            case 4: finishEditing(); break;
        }
        knobX = cx(JOY); knobY = cy(JOY);
        layoutKeys();
    }

    // The selected control in the editor: a pad control (index < COUNT) or a key button (COUNT + key).
    private float selX() { return selected >= COUNT ? keyRects[selected - COUNT].centerX() : cx(selected); }
    private float selY() { return selected >= COUNT ? keyRects[selected - COUNT].centerY() : cy(selected); }
    private float selSize() { return selected >= COUNT ? ksize[selected - COUNT] : size[selected]; }
    private void placeKey(int k) { if (!keyPlaced[k]) { kfx[k] = keyRects[k].centerX() / w; kfy[k] = keyRects[k].centerY() / h; keyPlaced[k] = true; } }
    private void setSelSize(float v) {
        v = clamp(v, 0.5f, 2.5f);
        if (selected >= COUNT) { placeKey(selected - COUNT); ksize[selected - COUNT] = v; } else size[selected] = v;
    }
    private void setSelPos(float x, float y) {
        if (selected >= COUNT) { int k = selected - COUNT; keyPlaced[k] = true; kfx[k] = x; kfy[k] = y; } else { fx[selected] = x; fy[selected] = y; }
    }

    private static float spacing(MotionEvent e) { return (float) Math.hypot(e.getX(0) - e.getX(1), e.getY(0) - e.getY(1)); }

    /** D-pad: the sector of the touch (four quarters around the centre) gives the direction; near the centre none. */
    private void padDirection(float x, float y) {
        float dx = x - cx(DPAD), dy = y - cy(DPAD);
        if (Math.hypot(dx, dy) < padR() * 0.18f) return; // keep the last direction in the dead centre
        if (Math.abs(dx) > Math.abs(dy)) setDirection(dx < 0 ? -1 : 1, 0); else setDirection(0, dy < 0 ? -1 : 1);
    }

    private void moveKnob(float x, float y) {
        float jx = cx(JOY), jy = cy(JOY), r = joyR();
        float dx = x - jx, dy = y - jy, d = (float) Math.hypot(dx, dy), max = r * 0.6f;
        if (d > max) { dx = dx / d * max; dy = dy / d * max; }
        knobX = jx + dx; knobY = jy + dy;
        // Large dead zone, release only well inside it, and hysteresis: the held axis changes only when the other
        // axis clearly dominates, so small finger movements do not flip between directions.
        boolean held = dirX != 0 || dirY != 0;
        if (d < r * (held ? 0.35f : 0.45f)) { setDirection(0, 0); return; }
        float ax = Math.abs(dx), ay = Math.abs(dy);
        boolean horizontal = held ? (dirX != 0 ? ay < ax * 1.6f : ax > ay * 1.6f) : ax > ay;
        if (horizontal) setDirection(dx < 0 ? -1 : 1, 0); else setDirection(0, dy < 0 ? -1 : 1);
    }

    private void setDirection(int dx, int dy) {
        if (dx == dirX && dy == dirY) return;
        dirX = dx; dirY = dy;
        listener.direction(dx, dy);
    }

    private static float dist(float x, float y, float cx, float cy) { return (float) Math.hypot(x - cx, y - cy); }
    private static float clamp(float v, float lo, float hi) { return Math.max(lo, Math.min(hi, v)); }
}
