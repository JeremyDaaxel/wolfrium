package org.wolfnative.sample;

import android.graphics.*;
import org.json.JSONArray;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Map;
import java.util.TreeMap;
import java.util.TreeSet;

/**
 * Event command 150 (Picture) state and drawing, after the editor manual ("Event Command Picture").
 * args: 0 flags, 1 number, 2 process time, 3/4 divisions (file) or size (simple window), 5 pattern, 6 opacity,
 * 7/8 position, 9 zoom (width), 10 angle (0.1°), 11 string variable with the file (types 1 and 4), 14 last number of
 * a range, 15-17 colour RGB (%), 18 zoom height. Any value -1000000 means "Same" (keep the previous value).
 * flags: bits 0-3 action (0 show, 1 move, 2 erase, 3 delay reset); 4-6 type (0 file, 1 file by string variable,
 * 2 string, 3 simple window, 4 simple window by string variable); 8-11 display (0 normal, 1 add, 2 subtract,
 * 3 multiply, 15 same); 12-15 anchor (0 top-left, 1 centre, 2 bottom-left, 3 top-right, 4 bottom-right, 5/6 top/bottom centre in WOLF 3);
 * 0x10000 relative; bits 20-23 zoom axes (1 height, 2 width, 3 both, 4 Same); 0x1000000 range. Layout inferred from Sample 3.6 and WOLF 2 data.
 */
final class Pictures {
    static final int SAME = -1000000;
    static boolean DEBUG = false;
    static final int X = 0, Y = 1, ZW = 2, ZH = 3, OP = 4, ANG = 5;

    interface Env {
        /** Takes the screen, or the map with the pictures below zero, for a picture that asks for it. */
        default void capture(boolean map) { }
        /** System variable 123: the pictures shown now are scaled with hard pixels. */
        default boolean crisp() { return false; }
        default int pictureCameraX() { return 0; }
        default int pictureCameraY() { return 0; }
        Bitmap bitmap(String name);
        /** Starts a video from its first frame; null when it cannot be read. */
        default Movie movie(String name) { return null; }
        void approximate(int code, String reason);
        /** Text engine resources and settings: colours/icons, base font (system variable 8), Game.dat spacing. */
        WolfText.Env text();
        Paint textPaint();
        int baseFont();
        float textPadding();
        int lineSpacing();
        /** System variable 11, sampled once by Show. */
        int textSpeed();
        /** Last touch position in game pixels, or null. */
        int[] mouse();
        /** \\se[file] reached while a text is written. */
        default void textSound(String file) { }
        /** Where a character stands on the screen, {x, y, scale of its pictures, scale of those with their own size}: the middle of its feet, on the ground or as drawn; null: not on the map. */
        default float[] feet(int actor, boolean ground) { return null; }
        default int screenWidth() { return 640; }
        default int screenHeight() { return 480; }
    }

    /** 290 type 52 on a character: the picture goes with it (WOLF 3). layer -1 under the characters, 0 behind, 1 in front, 2 as a picture. */
    static final class Link {
        final int actor, layer; final boolean ownSize;
        Link(int actor, int layer, boolean ownSize) { this.actor = actor; this.layer = layer; this.ownSize = ownSize; }
    }
    final TreeMap<Integer, Link> links = new TreeMap<>();
    final ScreenMask mask = new ScreenMask();

    /** -99 takes the picture off this character and -100 all of them; any other number out of the layers does nothing. */
    void link(int actor, int picture, int layer, boolean ownSize) {
        if (layer == -100) links.values().removeIf(l -> l.actor == actor);
        else if (layer == -99) { Link l = links.get(picture); if (l != null && l.actor == actor) links.remove(picture); }
        else if (layer >= -1 && layer <= 2) links.put(picture, new Link(actor, layer, ownSize));
    }
    boolean linked(int actor) {
        if (!links.isEmpty()) for (Link l : links.values()) if (l.actor == actor) return true;
        return false;
    }
    /** A map change leaves the pictures of its events; the hero and the followers keep theirs. */
    void unlinkEvents() { links.values().removeIf(l -> l.actor >= 0); }

    private static final class Pending {
        final long due, start; // start: the frame that 124 counts down to (items 34 and 35)
        final Runnable apply;
        Pending(long due, long start, Runnable apply) { this.due = due; this.start = start; this.apply = apply; }
    }

    static final class Pic implements Cloneable {
        int opacityOffset;

        /** Copy the live state. Bitmaps and immutable layout data may be shared, but not timers or arrays. */
        Pic duplicate() {
            try {
                Pic p = (Pic)super.clone();
                p.was = null;
                p.color = color.clone(); p.colorFrom = colorFrom.clone();
                p.from = from.clone(); p.to = to.clone();
                p.correct = correct.clone(); p.flash = flash.clone(); p.correctFrom = correctFrom.clone();
                p.blinkRgb = blinkRgb.clone(); p.pulse = pulse.clone();
                if (corners != null) { p.corners = corners.clone(); p.cornersFrom = cornersFrom.clone(); }
                p.typing = typing == null ? null : typing.duplicate();
                return p;
            } catch (CloneNotSupportedException ex) { throw new AssertionError(ex); }
        }
        int zOrder;
        float scaleFromX = 100, scaleFromY = 100, scaleToX = 100, scaleToY = 100;
        long scaleStart;
        int scaleTime;
        /** A Show waiting out its delay on a free number: in use, without image, at 0,0 and invisible. */
        boolean empty;
        /** A Move reached a picture that was fading out: it still goes, when the Move ends. */
        boolean movedErase;
        long erasedAt;
        float scale(boolean horizontal, long frame) {
            float from = horizontal ? scaleFromX : scaleFromY, to = horizontal ? scaleToX : scaleToY;
            long elapsed = FrameStep.turns(frame - scaleStart);
            if (elapsed < 0) return from;
            if (elapsed >= scaleTime) return to;
            return from + (to - from) * elapsed / scaleTime;
        }
        void scaleTo(int x, int y, int time, long frame, boolean immediate) {
            scaleFromX = scale(true, frame);
            scaleFromY = scale(false, frame);
            scaleToX = x; scaleToY = y; scaleTime = time;
            scaleStart = frame + (time == 0 && !immediate ? FrameStep.step : 0);
        }
        int type, anchor, blend, divX = 1, divY = 1, pattern = 1, w, h;
        /** Time of the last Show/Move (124 item 32), map-relative flag 0x2000000 of Show (item 31). */
        int duration;
        boolean mapRelative;
        int originX, originY;
        /** Free deform (Show flag 0x4000000): target TL, TR, BL, BR X/Y, or null; cornersFrom: at the transition start. */
        int[] corners, cornersFrom;

        /**
         * Corner k at `frame`: from + (to - from) * elapsed / time, truncated (3.717: 130 -> 400 over 30 frames reads 220
         * ten frames in, 40 -> 90 reads 56).
         */
        int corner(int k, long frame) {
            if (frame >= end || end <= start) return corners[k];
            if (frame <= start) return cornersFrom[k];
            return (int)(cornersFrom[k] + (long)(corners[k] - cornersFrom[k]) * (frame - start) / (end - start));
        }
        float cornerNow(int k, long frame) {
            if (frame >= end || end <= start) return corners[k];
            if (frame <= start) return cornersFrom[k];
            return cornersFrom[k] + (corners[k] - cornersFrom[k]) * (float)(frame - start) / (end - start);
        }
        int[] color = {100, 100, 100};
        /** Colour at the start of the running Show/Move transition (interpolated to `color` like position/opacity). */
        int[] colorFrom = {100, 100, 100};
        String source = "";
        /**
         * The decoded image this picture shows, held for as long as the picture lives: a picture on screen never depends
         * on the shared cache (which may evict it while many full-screen layers are visible) and is never re-decoded.
         */
        Bitmap image, beforeConversion;
        /** The video it shows. A copy shares it (not measured); the effects of 290 that change the pixels do nothing to it. */
        Movie movie;
        BitmapShader cellShader;
        void clearConversion() {
            if (beforeConversion == null) return;
            image = beforeConversion;
            cellShader = null;
            beforeConversion = overWhite = overWhiteOf = null;
        }
        String imageSource;
        /** Multiply layer over white, for Android versions without BlendMode (see overWhite). */
        Bitmap overWhite, overWhiteOf;
        float[] from = new float[6], to = new float[6];
        long start, end;
        boolean dying, delayedErase, restartedErase;
        /** What 124 reads after an erase with time during a transition (players up to 3.39): the transition again from
         * its start, over the erase time. Only the reading: the screen keeps the drawn state (see Pictures.apply).
         * 3.27 (snapPosition) reads X/Y at their start on the erase frame and at their target after it. */
        float[] queryFrom, queryTo;
        long queryStart, queryEnd;
        boolean snapPosition;
        /** Effect command state: draw position shift, colour correction and a decaying flash (manual: Effect). */
        float shiftX, shiftY;
        float shiftFromX, shiftFromY, angleFrom, alphaFrom;
        int angleOffset, shiftTime, angleTime, alphaTime;
        long shiftStart, angleStart, alphaStart;
        /** Effect 11: a second shift, in the picture's own pixels before it is zoomed and turned (WOLF 3). */
        float innerX, innerY, innerFromX, innerFromY;
        int innerTime;
        long innerStart;
        float inner(boolean horizontal, long frame) {
            float to = horizontal ? innerX : innerY, now = WolfEffects.ramp(horizontal ? innerFromX : innerFromY, to, innerTime, FrameStep.turns(frame - innerStart) + 1);
            return whole ? whole(to, now) : now;
        }
        /** Up to 3.24 the shifts go in whole pixels (zoom). */
        boolean whole;
        /** Shown while Sys123 was 1: scaled with hard pixels whatever the game's setting says. */
        boolean crisp;
        /** Effect 17, a flash that comes and goes once; it adds to the flash of effect 0. */
        int[] pulse = {0, 0, 0};
        int pulseTime;
        long pulseFlashStart;
        /** Shown only where the screen mask is open (290 target 3); a copy keeps it, a picture made later does not have it. */
        boolean masked;
        /** The character it goes with while it is drawn. */
        Link link;
        float shift(boolean horizontal, long frame) {
            float to = horizontal ? shiftX : shiftY, now = WolfEffects.rampAtOnce(horizontal ? shiftFromX : shiftFromY, to, shiftTime, FrameStep.turns(frame - shiftStart) + 1);
            return whole ? whole(to, now) : now;
        }
        float angle(long frame) {
            return WolfEffects.ramp(angleFrom, angleOffset, angleTime, FrameStep.turns(frame - angleStart) + 1);
        }
        float opacity(long frame) {
            return WolfEffects.ramp(alphaFrom, opacityOffset, alphaTime, FrameStep.turns(frame - alphaStart) + 1);
        }
        /** Effect Color Correct (ramps from correctFrom to correct over correctTime) and Flash (WolfEffects). */
        int[] correct = {0, 0, 0}, flash = {0, 0, 0};
        float[] correctFrom = {0, 0, 0};
        int correctTime, flashTime;
        long correctStart, flashStart;
        /** Effect Blink A (5) / B (6): RGB amount, interval, start frame (WolfEffects.blinkA/blinkB). */
        int blinkKind, blinkInterval;
        int[] blinkRgb = {0, 0, 0};
        long blinkStart;
        float blinkShare(long frame) {
            long k = FrameStep.turns(frame - blinkStart) + 1;
            return blinkKind == 5 ? WolfEffects.blinkA(blinkInterval, k) : blinkKind == 6 ? WolfEffects.blinkB(blinkInterval, k) : 0;
        }
        /** The flash of effect 0; whole on the frame it is asked for. */
        float flashNow(int ch, long frame) {
            long turn = FrameStep.turns(frame - flashStart) + 1;
            return flashTime > 0 && turn == 0 ? flash[ch] : WolfEffects.flash(flash[ch], flashTime, turn);
        }
        float correctNow(int ch, long frame) { return WolfEffects.rampAtOnce(correctFrom[ch], correct[ch], correctTime, FrameStep.turns(frame - correctStart) + 1); }
        /** Effect Shake (WolfEffects.shake): amplitude, 1x duration, times, frame the command ran. */
        int shakeX, shakeY, shakeDuration, shakeTimes;
        long shakeStart;
        /** Picture effect Zoom: scale around a point in screen coordinates, independent of Picture zoom. */
        float effectZoomFrom = 1, effectZoomTo = 1;
        int effectZoomX, effectZoomY, effectZoomTime;
        int pivotFromX, pivotFromY;
        int pivot(boolean horizontal, long frame) {
            return (int) (WolfEffects.rampAtOnce(horizontal ? pivotFromX : pivotFromY,
                horizontal ? effectZoomX : effectZoomY, effectZoomTime, FrameStep.turns(frame - effectZoomStart) + 1) + 1e-3f);
        }
        long effectZoomStart;
        float effectZoom(long frame) {
            return effectPercent(frame) / 100f;
        }
        /** Whole percents (3.69 00980af0). */
        int effectPercent(long frame) {
            return (int) (WolfEffects.rampAtOnce(effectZoomFrom, effectZoomTo, effectZoomTime, FrameStep.turns(frame - effectZoomStart) + 1) * 100 + 1e-3f);
        }
        int pulseX, pulseY, pulseInterval, pulseRest;
        long pulseStart;
        float pulseX(long frame) { return WolfEffects.pulseAmount(pulseX, pulseInterval, pulseRest, FrameStep.turns(frame - pulseStart) + 1); }
        float pulseY(long frame) { return WolfEffects.pulseAmount(pulseY, pulseInterval, pulseRest, FrameStep.turns(frame - pulseStart) + 1); }
        LastText lastText; // the text laid out last, for a Show of the same one
        WolfText.Layout layout;
        // Empty replacement can inherit the reported size without retaining any visible glyphs.
        float priorWidth, priorHeight;
        long textStart;
        long firstTextPass;
        boolean skippedSecondPass;
        Typing typing;
        /** Auto Switch Pattern (Effect 8/9/10): one, loop or round trip; interval 0 = none. */
        int animFrom, animTo, animInterval, animMode;
        // 290/25 leaves Z, source conversions, the underlying 150 tween and queued commands alone.
        void resetEffects() {
            shiftX = shiftY = 0;
            shiftTime = angleTime = alphaTime = angleOffset = 0;
            shiftFromX = shiftFromY = angleFrom = alphaFrom = 0;
            opacityOffset = scaleTime = effectZoomTime = 0;
            scaleFromX = scaleFromY = scaleToX = scaleToY = 100;
            effectZoomFrom = effectZoomTo = 1;
            pulseInterval = shakeTimes = shakeDuration = blinkKind = animInterval = 0;
            innerX = innerY = innerFromX = innerFromY = 0;
            correctTime = flashTime = innerTime = pulseTime = 0;
            for (int i = 0; i < 3; i++) { correct[i] = 0; correctFrom[i] = 0; }
        }
        /** The 290 effects a save keeps (fields 20 to 57 of a picture in the original's); null: none. */
        org.json.JSONObject effects() throws org.json.JSONException {
            org.json.JSONObject o = new org.json.JSONObject();
            if (shiftX != 0 || shiftY != 0) o.put("shift", new org.json.JSONArray().put((double) shiftX).put((double) shiftY));
            if (innerX != 0 || innerY != 0) o.put("inner", new org.json.JSONArray().put((double) innerX).put((double) innerY));
            if (correct[0] != 0 || correct[1] != 0 || correct[2] != 0) o.put("correct", new org.json.JSONArray(correct));
            if (effectZoomTo != 1) o.put("zoom", new org.json.JSONArray().put(effectZoomX).put(effectZoomY).put(Math.round(effectZoomTo * 100)));
            if (blinkKind != 0) o.put("blink", new org.json.JSONArray(blinkRgb).put(blinkKind).put(blinkInterval));
            if (pulseInterval > 0) o.put("pulse", new org.json.JSONArray().put(pulseX).put(pulseY).put(pulseInterval).put(pulseRest));
            if (animInterval > 0) o.put("anim", new org.json.JSONArray().put(animFrom).put(animTo).put(animInterval).put(animMode));
            return o.length() == 0 ? null : o;
        }
        /** Movements go on from their start: where they were in their cycle is not kept. */
        void restoreEffects(org.json.JSONObject o, long frame) {
            if (o == null) return;
            org.json.JSONArray a = o.optJSONArray("shift");
            if (a != null) { shiftX = (float) a.optDouble(0, 0); shiftY = (float) a.optDouble(1, 0); }
            if ((a = o.optJSONArray("inner")) != null) { innerX = (float) a.optDouble(0, 0); innerY = (float) a.optDouble(1, 0); }
            if ((a = o.optJSONArray("correct")) != null) for (int i = 0; i < 3; i++) correctFrom[i] = correct[i] = a.optInt(i);
            if ((a = o.optJSONArray("zoom")) != null) { effectZoomX = a.optInt(0); effectZoomY = a.optInt(1); effectZoomFrom = effectZoomTo = a.optInt(2, 100) / 100f; }
            if ((a = o.optJSONArray("blink")) != null) {
                for (int i = 0; i < 3; i++) blinkRgb[i] = a.optInt(i);
                blinkKind = a.optInt(3); blinkInterval = a.optInt(4); blinkStart = frame;
            }
            if ((a = o.optJSONArray("pulse")) != null) { pulseX = a.optInt(0); pulseY = a.optInt(1); pulseInterval = a.optInt(2); pulseRest = a.optInt(3); pulseStart = frame; }
            if ((a = o.optJSONArray("anim")) != null) {
                animFrom = a.optInt(0); animTo = a.optInt(1); animInterval = a.optInt(2); animMode = a.optInt(3);
                animStart = animMode == 8 ? frame - (long) animInterval * (Math.abs(animTo - animFrom) + 2) * FrameStep.step : frame; // played once: its end
            }
        }
        long animStart;
        int patternAt(long frame) {
            // Every player draws the next step after the event pass (3.7 measured first; 2.22 and 3.69 in
            // motion cells 16-23). On 3.7 a single pass commits each completed step to the base
            // pattern, while loop and ping-pong are overlays.
            return queryPattern(frame + FrameStep.step, true);
        }
        int cell(long frame) {
            int cells = divX * divY, n = patternAt(frame);
            return Math.max(0, Math.min(cells, n < 0 ? cells : n) - 1);
        }
        int queryPattern(long frame, boolean corrected) {
            if (animInterval <= 0) return pattern;
            if (!corrected) return pattern; // 124 reads the stored pattern: 2.2961 and 3.691 as 3.7 (pat*)
            // A finished single pass stays on its last cell on screen: 3.7, and 2.22/3.69 in motion
            // cells 18/21 (the manual's "restores the pattern" is not what they draw).
            if (animMode == 8 && FrameStep.turns(frame - animStart) / animInterval > Math.abs((long)animTo - animFrom))
                return animFrom == animTo ? pattern : animTo;
            return WolfEffects.pattern(animMode, pattern, animFrom, animTo, animInterval, FrameStep.turns(frame - animStart));
        }
        void advancePattern(long frame) {
            long step = FrameStep.turns(frame - animStart) / animInterval;
            if (step <= 0) return;
            long distance = (long)animTo - animFrom;
            if (distance != 0) pattern = (int)(animFrom + Long.signum(distance) * Math.min(step, Math.abs(distance)));
            if (step >= Math.abs(distance)) animInterval = 0;
        }
        int textSpeed, textFont;
        float value(int k, long frame) {
            if (frame < start) return from[k];
            float t = end <= start ? 1 : Math.min(1, Math.max(0, (frame - start) / (float) (end - start)));
            return from[k] + (to[k] - from[k]) * t;
        }
        boolean done(long frame) { return frame >= end; }
        /** X, Y, zoom and angle as the turn before painted them, for "Unlock FPS" (Between); wasAt: that turn. */
        float[] was;
        long wasAt = Long.MIN_VALUE;
        float back(int k, float now, long frame, float behind) {
            if (behind <= 0 || was == null || wasAt != frame - FrameStep.step || corners != null) return 0;
            return k == X || k == Y ? Between.pixels(now, was[k], behind, 32) : Between.part(now, was[k], behind, k == ANG ? 450 : 25);
        }
        private long shownAt(long frame) { return dying && movedErase && end > start ? end : frame + FrameStep.step; }
        /** Colour channel k at `frame` (100 = unchanged), over the same transition as value(). */
        float colorNow(int k, long frame) {
            if (frame < start) return colorFrom[k];
            float t = end <= start ? 1 : Math.min(1, Math.max(0, (frame - start) / (float) (end - start)));
            return colorFrom[k] + (color[k] - colorFrom[k]) * t;
        }
    }

    final TreeMap<Integer, Pic> map = new TreeMap<>();
    /** Erased pictures, in the frame of the erase and while their number has commands waiting: a Show takes them back with the
     * values that its "Same" fields keep, and 124 still reads them up to 3.39. */
    private final TreeMap<Integer, Pic> erasedInfo = new TreeMap<>();
    /**
     * Commands waiting out their delay, by picture number. They outlive an erase and act on whatever the number holds when
     * they are due (2.2961 and 3.691: Show with delay, Erase -> the picture still appears).
     */
    private final TreeMap<Integer, ArrayList<Pending>> waiting = new TreeMap<>();

    private void schedule(int n, long due, long start, Runnable action) { enqueue(n, due * 2, start, action); }
    // Even phases precede event queries, odd phases precede the draw.
    private void enqueue(int n, long due, Runnable action) { enqueue(n, due, due / 2, action); }

    private void enqueue(int n, long due, long start, Runnable action) {
        ArrayList<Pending> list = waiting.get(n);
        if (list == null) waiting.put(n, list = new ArrayList<>());
        int i = list.size();
        while (i > 0 && list.get(i - 1).due > due) i--;
        list.add(i, new Pending(due, start, action));
    }
    private void advance(int lo, int hi, long phase) {
        if (waiting.isEmpty()) return;
        for (Integer n : new ArrayList<>(waiting.subMap(lo, true, hi, true).keySet())) {
            ArrayList<Pending> list = waiting.get(n);
            while (!list.isEmpty() && list.get(0).due <= phase) list.remove(0).apply.run();
            if (list.isEmpty()) waiting.remove(n);
        }
    }
    private void remove(int n, Pic p, long frame) {
        map.remove(n);
        p.erasedAt = frame; erasedInfo.put(n, p);
    }
    private Pic erased(int n, long frame) {
        Pic old = erasedInfo.get(n);
        return old != null && (old.erasedAt == frame || waiting.containsKey(n)) ? old : null;
    }
    WolfCompatibility compat;
    int rasterScale=1;
    // Absolute frame of the first event pass, independent of process uptime or a map transfer.
    long openingFrame = Long.MIN_VALUE;
    private long firstTextFrame = Long.MIN_VALUE, firstRubyFrame = Long.MIN_VALUE;
    private long skippedPass = Long.MIN_VALUE;
    private final Env env;
    private final Paint paint = new Paint();
    private final Rect src = new Rect();
    private final RectF dst = new RectF();

    Pictures(Env env) { this.env = env; paint.setFilterBitmap(false); }

    void clear() {
        map.clear(); erasedInfo.clear(); waiting.clear(); links.clear(); mask.clear();
        firstTextFrame = firstRubyFrame = Long.MIN_VALUE;
        skippedPass = Long.MIN_VALUE;
    }

    /** In WOLF 2.20/2.22 the clock advances during a skipped draw, but the
     * first control pass must wait. Called before events (including Show and
     * Info) on an intermediate tick of a multi-tick display callback. */
    void skipTextPass(long frame) {
        if (compat == null || !compat.picturePassTiming) return;
        skippedPass = frame;
        for (Pic p : map.values()) {
            if (p.type != 2) continue;
            if (p.firstTextPass == frame) {
                p.firstTextPass++;
                if (p.typing != null) p.typing.firstControl = p.firstTextPass;
            } else if (p.textStart + FrameStep.step == frame) {
                p.skippedSecondPass = true;
                if (p.typing != null) p.typing.initialControlPass = frame;
            }
        }
    }

    /**
     * Pictures on screen for a save file: WOLF saves keep them (SavePart5), so a load shows e.g. Yukino's day/time bar
     * (CE ■常時バー), which the game only draws again when its menu closes. Moves are saved at their target values;
     * running effects (shake, blink, flash) are not kept.
     */
    org.json.JSONArray snapshot() throws org.json.JSONException {
        org.json.JSONArray out = new org.json.JSONArray();
        for (Map.Entry<Integer, Pic> e : map.entrySet()) {
            Pic p = e.getValue();
            if (p.dying || p.empty || p.type <= 1 && (SCREEN.equals(p.source) || MAP.equals(p.source))) continue;
            org.json.JSONArray to = new org.json.JSONArray();
            for (float v : p.to) to.put((double) v);
            out.put(new org.json.JSONObject().put("n", e.getKey()).put("type", p.type).put("anchor", p.anchor).put("blend", p.blend)
                .put("divX", p.divX).put("divY", p.divY).put("pattern", p.pattern).put("w", p.w).put("h", p.h)
                .put("color", new org.json.JSONArray(p.color)).put("source", p.source).put("to", to)
                .put("zOrder", p.zOrder).put("scaleX", p.scaleToX).put("scaleY", p.scaleToY).put("opacityOffset", p.opacityOffset)
                .put("priorWidth", p.priorWidth).put("priorHeight", p.priorHeight).put("textFont", p.textFont)
                .put("mapRelative", p.mapRelative).put("originX",p.originX).put("originY",p.originY)
                .put("corners", p.corners == null ? null : new org.json.JSONArray(p.corners)).put("fx", p.effects()).put("masked", p.masked ? true : null).put("crisp", p.crisp ? true : null)
                .put("link", !links.containsKey(e.getKey()) ? null : new org.json.JSONArray(new int[]{links.get(e.getKey()).actor, links.get(e.getKey()).layer, links.get(e.getKey()).ownSize ? 1 : 0})));
        }
        return out;
    }

    void restore(org.json.JSONArray saved, long frame) {
        openingFrame = Long.MIN_VALUE;
        if (saved == null) return;
        for (int i = 0; i < saved.length(); i++) {
            org.json.JSONObject o = saved.optJSONObject(i);
            if (o == null) continue;
            Pic p = new Pic();
            p.type = o.optInt("type"); p.anchor = o.optInt("anchor"); p.blend = o.optInt("blend");
            p.divX = o.optInt("divX", 1); p.divY = o.optInt("divY", 1); p.pattern = o.optInt("pattern", 1);
            p.w = o.optInt("w"); p.h = o.optInt("h"); p.source = o.optString("source", "");
            p.zOrder = o.optInt("zOrder");
            p.opacityOffset = o.optInt("opacityOffset");
            p.mapRelative = o.optBoolean("mapRelative");
            if (p.mapRelative) {
                p.originX=o.has("originX") ? o.optInt("originX") : env.pictureCameraX();
                p.originY=o.has("originY") ? o.optInt("originY") : env.pictureCameraY();
            }
            org.json.JSONArray saved4 = o.optJSONArray("corners");
            if (saved4 != null && saved4.length() == 8) { p.corners = new int[8]; for (int j = 0; j < 8; j++) p.corners[j] = saved4.optInt(j); p.cornersFrom = p.corners.clone(); }
            p.scaleFromX = p.scaleToX = (float)o.optDouble("scaleX", 100);
            p.scaleFromY = p.scaleToY = (float)o.optDouble("scaleY", 100);
            p.priorWidth = (float)o.optDouble("priorWidth", 0);
            p.priorHeight = (float)o.optDouble("priorHeight", 0);
            p.textFont = o.optInt("textFont", 0);
            org.json.JSONArray c = o.optJSONArray("color"), to = o.optJSONArray("to");
            for (int k = 0; c != null && k < 3; k++) p.color[k] = c.optInt(k, 100);
            System.arraycopy(p.color, 0, p.colorFrom, 0, 3);
            for (int k = 0; to != null && k < p.to.length; k++) p.to[k] = p.from[k] = (float) to.optDouble(k, 0);
            p.start = p.end = frame;
            p.textStart = frame; p.textSpeed = 1000000; // saved pictures restore fully visible
            if (p.type == 2) p.typing = Typing.completed();
            p.restoreEffects(o.optJSONObject("fx"), frame);
            p.masked = o.optBoolean("masked"); p.crisp = o.optBoolean("crisp");
            org.json.JSONArray l = o.optJSONArray("link");
            if (l != null) links.put(o.optInt("n"), new Link(l.optInt(0), l.optInt(1), l.optInt(2) == 1));
            if (p.type <= 1 && MovieClock.isMovie(p.source)) startMovie(p); // from its start (not measured)
            map.put(o.optInt("n"), p);
        }
    }

    private static int clampColor(int v) { return Math.max(0, Math.min(200, v)); }
    /** Anchor 0 top left, 1 centre, 2 bottom left, 3 top right, 4 bottom right, 5 top centre, 6 bottom centre. */
    static float anchorX(int anchor) { return anchor == 1 || anchor == 5 || anchor == 6 ? .5f : anchor == 3 || anchor == 4 ? 1 : 0; }
    static float anchorY(int anchor) { return anchor == 1 ? .5f : anchor == 2 || anchor == 4 || anchor == 6 ? 1 : 0; }
    private static int raw(JSONArray a, int i) { return i < a.length() ? a.optInt(i, SAME) : SAME; }
    // A queued move already has resolved numbers (m == null). SAME is relative to the preceding move.
    private static int val(JSONArray a, int i, int current, Memory m, Memory.Ctx c) { int r = raw(a, i); return r == SAME ? current : m == null ? r : m.get(r, c); }
    private static float val(JSONArray a, int i, float current, Memory m, Memory.Ctx c) { int r = raw(a, i); return r == SAME ? current : m == null ? r : m.get(r, c); }

    private static float place(JSONArray a, int i, float current, Memory m, Memory.Ctx c) {
        return i >= a.length() ? current : m == null ? a.optInt(i) : m.get(a.optInt(i), c);
    }

    void command(JSONArray a, JSONArray s, Memory m, Memory.Ctx c, long frame) {
        int f = a.optInt(0), mode = f & 15, type = (f >> 4) & 7, blend = (f >> 8) & 15, anchor = (f >> 12) & 15;
        int axes = (f >> 20) & 15; // zoom field: 1 height, 2 width, 3 both separate, 4 Same (2.22 FUN_0045b100)
        boolean relative = (f & 0x10000) != 0, range = (f & 0x1000000) != 0, keepAnchor = (f & 0x400000) != 0;
        int first = m.get(a.optInt(1), c);
        if (mode == 3) {
            // Reset Delay CANCELS the actions still waiting out their delay (2.22 FUN_004a5700 removes them from the
            // pending list). Measured in Misao: a move delayed 60 frames never happens.
            int last = range ? val(a, 2, first, m, c) : first;
            waiting.subMap(Math.min(first, last), true, Math.max(first, last), true).clear();
            return;
        }
        int time = Math.max(0, val(a, 2, 0, m, c));
        if (mode == 2) {
            int last = range ? val(a, 5, first, m, c) : first;
            // args[3]: delay before erasing (editor: "Picture Erase: ... / 0(10) Frames" = time 0, delay 10). Yukino's
            // Pmessage erases its window with delay 10; a message that follows within those frames still finds it.
            int delay = a.length() > 3 ? Math.max(0, val(a, 3, 0, m, c)) : 0;
            Collection<Integer> ids = numbers(first, last, delay > 0, frame);
            if (Interpreter.TRACE != null) Interpreter.TRACE.accept("PICERASE " + first + "-" + last + " time " + time + " delay " + delay + " " + ids);
            for (int n : ids) {
                Pic p = map.get(n);
                if (delay > 0) {
                    enqueue(n, (frame + delay) * 2 + 1, () -> {
                        Pic q = map.get(n);
                        if (q == null || q.dying) return;
                        if (time == 0) { remove(n, q, frame + delay); return; }
                        retarget(q, frame + delay, time);
                        if (compat.pictureItems && !compat.pictureEffects37) q.duration = time;
                        q.to[OP] = 0; q.dying = true; q.delayedErase = true; q.restartedErase = false;
                    });
                    continue;
                }
                // Erasing a picture that is already being erased does nothing, also without time: it still goes when the first
                // erase ends. Milky Quest CE 43 erases its message window with time 10 on every tick while no message is open
                // (reerase: 2.22, 2.29, 3.27 and 3.69; two_erase).
                if (p.dying) continue;
                if (time == 0) { remove(n, p, frame); continue; }
                // Players up to 3.39: an erase with time during a transition restarts that transition from its start values
                // toward its target over the erase time, and the picture goes at the end. 124 reads it (two.json ticks
                // 25-28: the fade-in 0 -> 190 again as 0, 48, 95, 143; tick 56: a move to (10, 10)
                // again from (115, 135)). 3.27 restarts only the rest: X/Y read the start on the erase frame and the target
                // after it (erase, chamber). Only 124 is measured, so only the reading restarts: the
                // drawing below stops the motion and fades out as before (Milky Quest showed a restarted drawing as a
                // window that never went away).
                boolean queryRestart = compat.legacyFadeQuery && frame < p.end && frame > p.start;
                if (queryRestart) {
                    p.queryFrom = p.from.clone(); p.queryTo = p.to.clone();
                    p.queryStart = frame; p.queryEnd = frame + time;
                }
                // An immediate erase stops the motion at its current state.
                if (frame < p.end && frame > p.start) {
                    for (int k=0;k<6;k++) {
                        int value=localValue(p,k,frame);
                        if (k==OP && compat.legacyFadeQuery) value=localValue(p,k,frame + FrameStep.step);
                        p.from[k]=p.to[k]=value;
                    }
                }
                retarget(p, frame, time);
                if (compat.pictureItems && !compat.pictureEffects37) p.duration = time;
                p.to[OP] = 0; p.dying = true; p.delayedErase = false;
                p.restartedErase = queryRestart; p.snapPosition = queryRestart && compat.wolf3Format;
                if (!queryRestart) p.queryFrom = p.queryTo = null;
            }
            return;
        }
        if (mode != 0 && mode != 1) { env.approximate(150, "Acción de imagen " + mode); return; }
        int last = range ? val(a, 14, first, m, c) : first;
        if (Interpreter.TRACE != null && mode == 1) Interpreter.TRACE.accept("PICMOVE " + first + (last != first ? "-" + last : "") + " time " + time + " args " + a);
        // WOLF 2 also queues delayed moves separately. Reset Delay must
        // leave the current fade running, even after a same-frame Move.
        if (mode == 1 && a.length() > 13) {
            int delay = Math.max(0, val(a, 13, 0, m, c));
            if (delay > 0) {
                JSONArray move = new JSONArray();
                for (int i = 0; i < a.length(); i++) {
                    int v = raw(a, i);
                    if ((i >= 3 && i <= 10 || i >= 15 && i <= 24) && v != SAME) v = m.get(v, c);
                    move.put(i == 13 ? 0 : v);
                }
                long due = frame + delay;
                for (int id : numbers(first, last, true, frame))
                    enqueue(id, due*2+1, () -> apply(id, 1, type, blend, anchor, relative, axes, keepAnchor,
                            time, move, s, null, null, due));
                return;
            }
        }
        for (int n = Math.min(first, last); n <= Math.max(first, last); n++) apply(n, mode, type, blend, anchor, relative, axes, keepAnchor, time, a, s, m, c, frame);
    }

    /** Numbers of a range that hold a picture and, for a command that waits, those whose erased picture is still kept. */
    private Collection<Integer> numbers(int first, int last, boolean waits, long frame) {
        int lo = Math.min(first, last), hi = Math.max(first, last);
        TreeSet<Integer> out = new TreeSet<>(map.subMap(lo, true, hi, true).keySet());
        if (waits) for (Integer n : erasedInfo.subMap(lo, true, hi, true).keySet()) if (erased(n, frame) != null) out.add(n);
        return out;
    }

    /** Starts a new interpolation from the current values; "Same" fields keep the previous target, not the mid-transition value. */
    private void retarget(Pic p, long frame, int time) {
        for (int k = 0; k < 6; k++) p.from[k] = p.value(k, frame);
        for (int k = 0; k < 3; k++) p.colorFrom[k] = Math.round(p.colorNow(k, frame));
        p.start = frame; p.end = frame + time;
    }

    private void apply(int n, int mode, int type, int blend, int anchor, boolean relative, int axes, boolean keepAnchor, int time,
                       JSONArray a, JSONArray s, Memory m, Memory.Ctx c, long frame) {
        Pic p = map.get(n);
        boolean fresh = p == null;
        if (mode == 1 && fresh) return; // move does nothing on an empty slot
        // Replacement is dispatched after the last waiting tick's event queries.
        // Freeze operands now, but sample the live slot only when the delay expires.
        if (mode == 0 && m != null && a.length() > 13) {
            int wait = val(a, 13, 0, m, c);
            if (wait > 0) {
                JSONArray args = new JSONArray();
                for (int i=0; i<a.length(); i++) {
                    int v=raw(a,i);
                    if ((i>=3 && i<=10 || i>=15 && i<=24) && v!=SAME) v=m.get(v,c);
                    args.put(i==13 ? 0 : v);
                }
                JSONArray source = new JSONArray().put(type==1 || type==4
                        ? m.expand(m.getS(raw(a,11),c),c) : m.expand(s.optString(0,""),c));
                long due=frame+wait;
                if (fresh && erased(n, frame) == null) {
                    Pic slot = new Pic();
                    slot.empty = true; slot.pattern = 1;
                    slot.to[ZW] = slot.to[ZH] = slot.from[ZW] = slot.from[ZH] = 100;
                    slot.start = slot.end = frame;
                    map.put(n, slot);
                }
                enqueue(n, due*2+1, () -> apply(n,0,type,blend,anchor,relative,axes,keepAnchor,
                        time,args,source,null,null,due));
                return;
            }
        }
        // "Same" opacity on a free number is 0: the picture is there but cannot be seen (2.2961 and 3.691). A number erased
        // in this frame, or that has commands waiting, still has its picture: WOLF 2 shows it again with its effects,
        // WOLF 3 with its values only (cells 8, 14 and 16).
        // A waiting number keeps what a Move gave it meanwhile (seq2 same_d_new_move).
        boolean revived = false;
        if (fresh) {
            Pic old = erased(n, frame);
            if (old != null) { p = old; p.empty = false; erasedInfo.remove(n); revived = true; if (compat.wolf3Format) { p.resetEffects(); p.animInterval = 0; } }
            else { p = new Pic(); links.remove(n); } // one erased in this frame keeps its character and its mask
            map.put(n, p);
        }
        else if (mode == 0 && p.empty) { fresh = revived = true; p.empty = false; }
        if (fresh) {
            if (!revived) { java.util.Arrays.fill(p.to, 0); p.to[ZW] = p.to[ZH] = 100; }
            System.arraycopy(p.to, 0, p.from, 0, 6);
            p.start = p.end = frame; p.dying = false;
        }
        int[] cornersNow = null;
        if (p.corners != null) { cornersNow = new int[8]; for (int k = 0; k < 8; k++) cornersNow[k] = corner(p, k, frame > p.start && frame < p.end ? frame + FrameStep.step : frame); }
        // A free deform Move of a normal picture starts from its rectangle on screen (deform_zoomed).
        else if (mode == 1 && (a.optInt(0) & 0x4000000) != 0 && !p.empty) cornersNow = rectangle(p, frame);
        float oldX = p.to[X], oldY = p.to[Y];
        float baseX = relative && mode==1 ? p.value(X,frame + FrameStep.step) : oldX;
        float baseY = relative && mode==1 ? p.value(Y,frame + FrameStep.step) : oldY;
        // A Move interrupting a running tween takes the displayed integer state.
        // Show and Erase have their own timing. Keep map coordinates in picture space.
        boolean legacyFile = mode == 0 && type <= 1 && compat.legacyPictures;
        float previousAlpha = p.from[OP];
        boolean wasDying = p.dying && !p.delayedErase && !fresh;
        long fadeTime = p.end - p.start, fadeLeft = Math.max(0, p.end - Math.max(frame, p.start) - FrameStep.step);
        // Show/Move over a picture erased during a transition continues from what 124 reads (
        // tick 59 in 2.22, 2.29 and 3.27: the Show starts at the restarted move's end, (10, 10)).
        boolean interrupt = frame > p.start && frame < p.end;
        if (interrupt) {
            for (int k=0;k<6;k++) {
                p.from[k]=(k==ZW || k==ZH) && compat.truncateZoom
                        ? p.value(k,frame + FrameStep.step) : localValue(p,k,frame + FrameStep.step);
            }
            for (int k=0;k<3;k++) p.colorFrom[k]=Math.round(p.colorNow(k,frame));
            p.start=frame; p.end=frame+time;
        } else {
            retarget(p,frame,time);
        }
        if (interrupt && relative) { baseX=p.from[X]; baseY=p.from[Y]; }
        // Show over a picture being erased with time cancels the erase; the opacity starts again from its value
        // before the erase, which 124/5 kept reading meanwhile (tick 59: 2.22
        // 2.29, 3.27 and 3.69 read 255 and fade to the new 200).
        // A Move up to 3.39 starts from the part of the fade already done, one frame ahead (seq2 fade*: 220 erased in 6
        // frames reads 74 one frame in, 37 in the same frame).
        if (mode == 1 && p.dying && compat.legacyFadeQuery) p.from[OP] = previousAlpha - (int)(previousAlpha * fadeLeft / Math.max(1, fadeTime));
        else if (wasDying) p.from[OP] = previousAlpha;
        // A Move does not: the picture takes the new values and goes when the Move ends, at once without time.
        boolean leaving = mode == 1 && p.dying;
        p.dying = p.movedErase = leaving;
        p.restartedErase = false; p.snapPosition = leaving && compat.wolf3Format; p.queryFrom = p.queryTo = null;
        if (mode == 0) {
            String text = type == 2 ? (m == null ? s.optString(0,"") : m.expand(s.optString(0, ""), c)) : null;
            p.clearConversion();
            if (type == 2 && text.isEmpty() && p.type == 2 && compat.legacyPictures) {
                float[] previous = size(p, null);
                p.priorWidth = previous[0]; p.priorHeight = previous[1];
            } else {
                p.priorWidth = p.priorHeight = 0;
            }
            p.type = type;
            p.typing = null;
            if (m == null) p.source = s.optString(0,"");
            else if (type == 1 || type == 4) p.source = m.expand(m.getS(raw(a, 11), c), c); // 3.691: raw-three.json
            else p.source = type == 2 ? text : m.expand(s.optString(0, ""), c);
            if (type == 2) {
                p.pattern = 1;
                p.layout = null; p.textStart = frame; p.textSpeed = env.textSpeed();
                p.firstTextPass = frame == skippedPass ? frame + FrameStep.step : frame;
                p.skippedSecondPass = false;
                if (compat.controlsOnFirstUse && !text.isEmpty()) {
                    if (firstTextFrame == Long.MIN_VALUE) firstTextFrame = frame;
                    if (firstRubyFrame == Long.MIN_VALUE && text.contains("\\r[")) firstRubyFrame = frame;
                }
                // Sys8 and Sys11 are sampled when the text appears (after its delay: seq2 text_*), not at the first query or draw.
                p.textFont = env.baseFont();
            }
            if (Interpreter.TRACE != null) Interpreter.TRACE.accept("PIC " + n + " type " + type + " blend " + blend + " " + p.source.replace((char) 10, '|'));
            p.movie = null;
            if (type <= 1 && MovieClock.isMovie(p.source)) startMovie(p); // from the start, also over the same name
            else if (p.source.startsWith("<") && type <= 1) {
                if (p.source.equals(SCREEN) || p.source.equals(MAP)) {
                    env.capture(p.source.equals(MAP)); p.image = null; p.imageSource = null;
                } else {
                // An image made of XY arrays is taken at every Show, also over the same name; a Move keeps it.
                ImageTags tags = ImageTags.parse(p.source);
                if (tags == null) env.approximate(150, "Imagen especial " + p.source);
                else if (ImageTags.arrays(tags.image)) { p.image = null; image(p); }
                }
            }
        }
        p.duration = time;
        if (mode == 0) {
            p.crisp = env != null && env.crisp();
            boolean linked = p.mapRelative;
            p.mapRelative = (a.optInt(0) & 0x2000000) != 0;
            // A relative Show over a picture that already follows the map keeps its place there; without the link it goes on
            // from where it is seen (2.22 0049c7a0, scroll).
            if (linked && relative && !p.mapRelative) {
                int dx = p.originX - env.pictureCameraX(), dy = p.originY - env.pictureCameraY();
                baseX += dx; baseY += dy;
                if (cornersNow != null) for (int k = 0; k < 8; k++) cornersNow[k] += k % 2 == 0 ? dx : dy;
            }
            if (p.mapRelative && !(linked && relative)) {
                p.originX=env.pictureCameraX();
                p.originY=env.pictureCameraY();
            }
        }
        // The anchor is a Show option only (manual: Display Type); moves keep it. Values above 4: WOLF 2 draws them all as 3
        // (top right); 3.691 has 5 top centre and 6 bottom centre, and draws 7-15 as 5.
        if (mode == 0) p.anchor = anchor <= 4 ? anchor : compat == null || !compat.wolf3Format ? 3 : anchor == 6 ? 6 : 5;
        if (blend != 15) p.blend = blend;
        if (p.type <= 1) {
            if (mode == 0) { p.divX = Math.max(1, val(a, 3, p.divX, m, c)); p.divY = Math.max(1, val(a, 4, p.divY, m, c)); }
            int pattern = val(a, 5, p.pattern, m, c);
            if (raw(a, 5) != SAME || mode == 0) p.pattern = pattern; // a running 290 pattern animation goes on over a Show (2.22 FUN_0049c7a0)
        } else if (p.type >= 3) {
            int w = val(a, 3, p.w, m, c), h = val(a, 4, p.h, m, c);
            if (mode == 0 || w > 0) p.w = w;
            if (mode == 0 || h > 0) p.h = h;
        }
        p.to[OP] = val(a, 6, p.to[OP], m, c);
        // The position has no "Same": -1000000 is a place like any other (2.2961 and 3.691).
        float x = place(a, 7, relative ? 0 : p.to[X], m, c), y = place(a, 8, relative ? 0 : p.to[Y], m, c);
        // Bit 25: Show takes screen coordinates, but an absolute Move takes
        // map pixels. Store both in the frame of reference established at Show.
        if (mode == 1 && p.mapRelative && !relative) {
            if (a.length()>7) x -= p.originX;
            if (a.length()>8) y -= p.originY;
        }
        p.to[X] = relative ? baseX + x : x;
        p.to[Y] = relative ? baseY + y : y;
        // Zoom axes (2.22 and 3.69): no bit = args[9] for both; 0x200000 alone =
        // args[9] for the width only; 0x100000 alone = args[9] for the height only; both = width args[9], height
        // args[18] (the layout games write). The other axis keeps its value.
        // "Same" keeps each axis: a mirrored picture (width -100) moved with zoom Same must not flip its height too
        // (The Lust of Delta CE37, Nina upside down).
        // 2.22 FUN_0045b100 sets the axis not given to 100 (fields 1 and 2); field 4 (0x400000) is Same for both, which
        // the PC players show as an unchanged size (2.2961, Ane Kasegi and 3.691).
        // Fields 5-15 leave the zoom unset there; they are taken as Same (unmeasured).
        if (mode == 1 && (a.optInt(0) & 0x4000000) != 0) { /* a free deform Move keeps the zoom (seq deform_zoomed) */ }
        else if (axes == 0) { p.to[ZW] = val(a, 9, p.to[ZW], m, c); p.to[ZH] = val(a, 9, p.to[ZH], m, c); }
        else if (axes == 3) { p.to[ZW] = val(a, 9, p.to[ZW], m, c); p.to[ZH] = val(a, 18, p.to[ZH], m, c); }
        else if (axes == 2) { p.to[ZW] = val(a, 9, p.to[ZW], m, c); p.to[ZH] = 100; }
        else if (axes == 1) { p.to[ZH] = val(a, 9, p.to[ZH], m, c); p.to[ZW] = 100; }
        p.to[ANG] = val(a, 10, p.to[ANG], m, c);
        if (p.snapPosition) { p.from[ZW] = p.to[ZW]; p.from[ZH] = p.to[ZH]; }
        freeDeform(p, mode, relative, a, m, c, cornersNow);
        // Colour (2.22 FUN_0045b100): 0x646464 by default; with args[12] present, 0x2000000 takes R/G/B from args
        // 15-17 (variables allowed, clamped to 0..200), 0x1000000 keeps the current colour, and anything else IS the
        // colour, packed 0xRRGGBB and read raw. Misao (2.0x editor) writes 0x323232 and 0xC8C8C8; args[12] = 0 is
        // black. Measured on 3.717 and 3.739 (0x0A1428 reads 10,20,40;:
        // a square with args[12] = 0 is drawn black). Yukino CE87's (0,0,0) with 0x2000000 is black too.
        if (a.length() > 12) {
            int packed = a.optInt(12);
            if ((packed & 0x2000000) != 0) {
                if (a.length() > 17) p.color = new int[]{clampColor(val(a, 15, p.color[0], m, c)), clampColor(val(a, 16, p.color[1], m, c)), clampColor(val(a, 17, p.color[2], m, c))};
            } else if ((packed & 0x1000000) == 0) {
                p.color = new int[]{(packed >> 16) & 255, (packed >> 8) & 255, packed & 255};
            }
        } else {
            p.color = new int[]{100, 100, 100};
        }
        // A new picture fades in over `time`.
        if (mode == 0 && time > 0) {
            if (fresh || compat.legacyPictures && !legacyFile) {
                System.arraycopy(p.to,0,p.from,0,6);
                if (!fresh && relative) { p.from[X]=x; p.from[Y]=y; }
                p.from[OP]=0;
            } else if (legacyFile && interrupt) p.from[OP]=previousAlpha;
        }
        if (mode == 0 && fresh) System.arraycopy(p.color, 0, p.colorFrom, 0, 3); // a new picture starts at its colour
        if (DEBUG) android.util.Log.d("WolfNative", "PIC " + n + " mode " + mode + " type " + p.type + " '" + p.source.replace('\n', '|') + "' at " + p.to[X] + "," + p.to[Y] + " size " + p.w + "x" + p.h + " zoom " + p.to[ZW] + " anchor " + p.anchor + " op " + p.to[OP] + " args " + a);
    }

    /**
     * 290 Effect on pictures: args [flags, time, first, last, p1, p2, p3]; effect = bits 4-7:
     * 0 flash (RGB add decaying over time), 1 colour correct (RGB add), 2 draw position shift (X, Y).
     * Other picture effects are handled below or recorded as approximations.
     */
    void effect(JSONArray a, Memory m, Memory.Ctx c, long frame) {
        int f = a.optInt(0), effect = f >>> 4, time = Math.max(0, m.get(a.optInt(1), c));
        int first = m.get(a.optInt(2), c), last = m.get(a.optInt(3), c);
        int p1 = m.get(a.optInt(4), c), p2 = m.get(a.optInt(5), c), p3 = m.get(a.optInt(6), c);
        // Effects in editor order: 0 Flash, 1 Adjust Color, 2 Shift Position, 3 Shake, 4 Zoom, 5 Blink A, 6 Blink B,
        // 8 Auto Switch Pattern (One), 9 (Loop), 10 (Round Trip): manual p.93.
        // 15 copies one source TO each specified ID. 16 moves the source to another ID.
        if (f == 0xf0 || f == 0x100) {
            Pic source = map.get(p1);
            if (source == null) return;
            // A move to several numbers copies it to each and takes the first one away (3.69, 00990750).
            if (f == 0x100) { if (p1 == first && p1 == last) return; map.remove(p1); links.remove(p1); }
            for (long id = Math.min(first,last); id <= Math.max(first,last); id++)
                if (id != p1 || f == 0x100) map.put((int)id, source.duplicate());
            return;
        }
        boolean conversion = effect >= 21 && effect <= 24 || effect == 26 || effect == 27;
        boolean video = f == 0x120 || f == 0x130 || f == 0x140;
        if (!video && f != 0x1c0 && f != 0x110 && f != 0x190 && !conversion && ((f & ~0xF0) != 0 || effect > 14)) {
            env.approximate(290, "Efecto de imagen " + effect + " (0x" + Integer.toHexString(f) + ")");
            return;
        }
        // WOLF 2.2961 ignores argument 7 and effects 11-14.
        if (!compat.wolf3Format && (effect >= 11 && effect <= 14 || video)) return;
        int delay = compat.wolf3Format ? Math.max(0, m.get(a.optInt(7), c)) : 0;
        for (Map.Entry<Integer, Pic> e : map.subMap(Math.min(first,last), true, Math.max(first,last), true).entrySet()) {
            if (delay == 0) applyEffect(e.getValue(), effect, time, p1, p2, p3, frame, true);
            else {
                int n = e.getKey();
                long start = frame + delay;
                long phase = start * 2 + (effect == 12 ? 0 : effect == 28 ? 2 : 1);
                enqueue(n, phase, start, () -> {
                    Pic p = map.get(n);
                    if (p != null) applyEffect(p, effect, time, p1, p2, p3, start, false);
                });
            }
        }
    }

    /** 290 with target 3 (WOLF 3): the screen mask and what goes through it. Returns false for what belongs to the map. */
    boolean maskEffect(int kind, int[] v, Bitmap image) {
        mask.size(env.screenWidth(), env.screenHeight());
        if (kind == 0) { mask.fill(false); for (Pic p : map.values()) p.masked = false; for (Pic p : erasedInfo.values()) p.masked = false; }
        else if (kind == 1 || kind == 2) {
            for (Pic p : map.subMap(Math.min(v[0], v[1]), true, Math.max(v[0], v[1]), true).values()) p.masked = kind == 1;
        } else if (kind == 3 || kind == 4) mask.fill(kind == 3);
        else if (kind == 5 || kind == 6) { if (image != null) mask.image(image, v[2], v[3], v[4] != 0, kind == 5); }
        else if (kind == 9 || kind == 10) mask.map = kind == 9;
        else return false;
        return true;
    }

    private void applyEffect(Pic p, int effect, int time, int p1, int p2, int p3, long frame, boolean immediate) {
            p.whole = compat.wholeShift;
            if (effect >= 18 && effect <= 20) { // speed, time and volume of a video
                if (p.movie == null) return;
                MovieClock video = p.movie.clock;
                if (effect == 18) video.speed = Math.max(0, p1); else if (effect == 19) video.seek(p1); else video.volume = Math.max(0, p1);
            }
            else if (effect == 28) p.zOrder = p1;
            else if (effect == 25) p.resetEffects();
            else if (effect == 27) p.clearConversion();
            else if (effect >= 21) { if (p.type <= 1) convert(p, effect, p1, p2, p3, time); } // at once, whatever its time
            else if (effect == 17) { p.pulse = new int[]{p1, p2, p3}; p.pulseFlashStart = frame; p.pulseTime = time; }
            else if (effect == 12) p.scaleTo(p1, p2, time, frame, immediate && compat.immediateScaleQuery);
            else if (effect == 13) {
                p.angleFrom = p.angle(frame - FrameStep.step);
                p.angleOffset = p1; p.angleStart = frame; p.angleTime = time;
            } else if (effect == 14) {
                p.alphaFrom = p.opacity(frame - FrameStep.step);
                p.opacityOffset = p1; p.alphaStart = frame; p.alphaTime = time;
            } else if (effect == 11) {
                p.innerFromX = p.inner(true, frame - FrameStep.step); p.innerFromY = p.inner(false, frame - FrameStep.step);
                p.innerX = p1; p.innerY = p2; p.innerStart = frame; p.innerTime = time;
            } else if (effect == 2) {
                p.shiftFromX = p.shift(true, frame - FrameStep.step); p.shiftFromY = p.shift(false, frame - FrameStep.step);
                p.shiftX = p1; p.shiftY = p2; p.shiftStart = frame; p.shiftTime = time;
            } else if (effect >= 8) {
                // Interval 0 stops it and shows the picture's own pattern again, also over a running loop (2.22 and 3.69,
                //; The Lust of Delta CE37 parks a talking sprite this way).
                p.animFrom = p1; p.animTo = p2; p.animInterval = Math.max(0, time);
                p.animStart = frame; p.animMode = effect;
            }
            else if (effect == 5 || effect == 6) {
                // Interval 0 or all RGB 0 stops it (manual).
                p.blinkKind = time <= 0 || p1 == 0 && p2 == 0 && p3 == 0 ? 0 : effect;
                p.blinkRgb = new int[]{p1, p2, p3}; p.blinkInterval = time; p.blinkStart = frame;
            }
            else if (effect == 3) { p.shakeX = p1; p.shakeY = p2; p.shakeTimes = p3; p.shakeDuration = time; p.shakeStart = frame; }
            else if (effect == 4) {
                p.effectZoomFrom = p.effectZoom(frame - FrameStep.step);
                p.pivotFromX = p.effectZoomFrom == 1 ? p1 : p.pivot(true, frame - FrameStep.step);
                p.pivotFromY = p.effectZoomFrom == 1 ? p2 : p.pivot(false, frame - FrameStep.step);
                p.effectZoomTo = p3 / 100f;
                p.effectZoomX = p1; p.effectZoomY = p2;
                p.effectZoomTime = time; p.effectZoomStart = frame;
            }
            else if (effect == 7) {
                p.pulseX = p1; p.pulseY = p2; p.pulseInterval = time;
                p.pulseRest = p3; p.pulseStart = frame;
            }
            else if (effect == 1) {
                for (int ch = 0; ch < 3; ch++) p.correctFrom[ch] = p.correctNow(ch, frame - FrameStep.step);
                p.correct = new int[]{p1, p2, p3}; p.correctTime = time; p.correctStart = frame;
            }
            else { p.flash = new int[]{p1, p2, p3}; p.flashStart = frame; p.flashTime = time; }
    }

    // Conversions accumulate on this ID only. Never write to the decoded asset or a 290/15 copy.
    private void convert(Pic p, int effect, int hue, int saturation, int lightness, int time) {
        if (p.movie != null) return; // manual: not for videos
        Bitmap source = image(p);
        if (source == null || effect == 23 && hue <= 0) return;
        if (effect == 23) {
            if (p.beforeConversion == null) p.beforeConversion = source;
            p.image = WolfEffects.blur(source, hue);
            p.cellShader = null;
            p.overWhite = p.overWhiteOf = null;
            return;
        }
        int[] levels = effect == 26 ? WolfEffects.levels(hue, saturation, lightness, time) : null;
        int w = source.getWidth(), h = source.getHeight();
        Bitmap dest = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        int[] pixels = new int[w * Math.min(32, h)];
        for (int y = 0; y < h; y += 32) {
            int rows = Math.min(32, h - y);
            source.getPixels(pixels, 0, w, 0, y, w, rows);
            for (int i = 0; i < rows * w; i++)
                pixels[i] = levels == null ? WolfEffects.convertPixel(pixels[i], effect, hue, saturation, lightness)
                    : pixels[i] & 0xff000000 | levels[pixels[i] >> 16 & 255] << 16 | levels[pixels[i] >> 8 & 255] << 8 | levels[pixels[i] & 255];
            dest.setPixels(pixels, 0, w, 0, y, w, rows);
        }
        if (p.beforeConversion == null) p.beforeConversion = source;
        p.image = dest;
        p.cellShader = null;
        p.overWhite = p.overWhiteOf = null;
    }

    /** Opaque copy of a multiply layer composited over white (pre-Android 10 multiply), kept with the picture. */
    private Bitmap overWhite(Pic p, Bitmap b) {
        if (p.overWhite == null || p.overWhiteOf != b || p.movie != null) {
            Bitmap w = Bitmap.createBitmap(b.getWidth(), b.getHeight(), Bitmap.Config.ARGB_8888);
            Canvas c = new Canvas(w);
            c.drawColor(Color.WHITE);
            c.drawBitmap(b, 0, 0, null);
            p.overWhite = w; p.overWhiteOf = b;
        }
        return p.overWhite;
    }

    /** The picture's image, decoded once per source and then kept by the picture itself. */
    /**
     * File names that take the screen (shots, 3.69): what is on it when the command runs, or the finished map
     * with the pictures below zero, at the size of the player's surface (640x480 for a 320x240 game). There is one image of
     * each: a new one changes every picture that shows it. They are not saved.
     */
    static final String SCREEN = "<SCREENSHOT>", MAP = "<MAP_SCREENSHOT>";
    Bitmap screenShot, mapShot;
    void shotTaken(boolean map) { for (Pic p : this.map.values()) if (p.type <= 1 && (map ? MAP : SCREEN).equals(p.source)) p.image = null; }

    private void startMovie(Pic p) {
        p.movie = env == null ? null : env.movie(p.source);
        p.image = null; p.imageSource = null; p.cellShader = null; p.overWhite = p.overWhiteOf = null;
    }
    /** Whether a picture still shows it. */
    boolean shows(Movie movie) {
        for (Pic p : map.values()) if (p.movie == movie) return true;
        return false;
    }

    private Bitmap image(Pic p) {
        if (p.movie != null) return p.movie.image(); // another image, or the same one written over, from frame to frame
        if (p.image == null || !p.source.equals(p.imageSource)) {
            Bitmap b = p.source.equals(SCREEN) ? screenShot : p.source.equals(MAP) ? mapShot : env.bitmap(p.source);
            if (b == null) return null; // retried on the next frame
            p.image = b; p.imageSource = p.source;
            p.cellShader = null;
        }
        return p.image;
    }

    /** Unzoomed size of a picture's content (file cell, string block or window). */
    float[] size(Pic p, WolfUi ui) {
        if (p.type == 2) {
            if (p.source.isEmpty()) return new float[]{p.priorWidth, p.priorHeight};
            WolfText.Layout l = layout(p);
            return new float[]{l.width, l.height};
        }
        if (p.type >= 3) return new float[]{p.w, p.h};
        Bitmap b = image(p);
        return b == null ? new float[]{0, 0} : new float[]{b.getWidth() / (float) p.divX, b.getHeight() / (float) p.divY};
    }

    /** String picture layout (same text engine as Show Message), cached until the text changes. */
    private static final class LastText {
        final String text; final int font; final float padding, spacing; final Typeface[] faces; final WolfText.Layout layout;
        LastText(String text, int font, float padding, float spacing, Typeface[] faces, WolfText.Layout layout) {
            this.text = text; this.font = font; this.padding = padding; this.spacing = spacing; this.faces = faces; this.layout = layout;
        }
    }

    WolfText.Layout layout(Pic p) {
        if (p.layout != null) return p.layout;
        Paint paint = env.textPaint(); WolfText.Env text = env.text();
        Typeface[] faces = text == null ? null : new Typeface[]{paint.getTypeface(), text.font(1), text.font(2), text.font(3)};
        int font = p.textFont > 0 ? p.textFont : env.baseFont(); float padding = env.textPadding(), spacing = env.lineSpacing();
        LastText last = p.lastText;
        // Events that draw a text again and again (a mini-map ten times a second) mostly write the same one.
        if (last != null && last.text.equals(p.source) && last.font == font && last.padding == padding && last.spacing == spacing && java.util.Arrays.equals(last.faces, faces)) return p.layout = last.layout;
        p.layout = WolfText.layout(p.source, paint, text, font, padding, spacing, 0, compat);
        p.lastText = faces == null || p.source.contains("\\i") ? null : new LastText(p.source, font, padding, spacing, faces, p.layout);
        return p.layout;
    }

    /** Game.exe 004c2d50 advances once per logic tick, including the Show tick.
     * 00488290 queries the truncated counter BEFORE the tick's draw. A fractional
     * speed accumulates rounding across ticks, so multiplying by elapsed differs.
     * Keep the cursor on the picture so skipped draws and repeated queries agree. */
    static final class Typing implements Cloneable {
        Typing duplicate() {
            try { return (Typing)super.clone(); }
            catch (CloneNotSupportedException ex) { throw new AssertionError(ex); }
        }
        long next, firstControl;
        int deferredTicks;
        double counter, rate;
        int step, used, length, visible, wait;
        boolean instant, paused, done, restored, leadingRuby;
        int rubyOverhead;
        double rubyCounter;
        long stoppedRubyStart = Long.MIN_VALUE;
        long initialControlPass = Long.MIN_VALUE;
        boolean pendingControl;
        String sound; // \\se[file] just reached

        static Typing completed() {
            Typing t = new Typing();
            t.done = t.restored = true;
            return t;
        }

        static int units(WolfText.Step s, WolfCompatibility rules, boolean query) {
            if (s.kind == WolfText.WAIT || s.kind == WolfText.PAUSE || s.kind == WolfText.INSTANT_ON ||
                    s.kind == WolfText.INSTANT_OFF || s.kind == WolfText.SPEED || s.kind == WolfText.SOUND) return 0;
            if (s.kind == WolfText.GLYPH && s.path != null && !rules.modernRuby) return s.path.isEmpty() ? 3 : textUnits(s.path, rules) + 1; // WOLF 2:
            if (s.kind != WolfText.GLYPH || s.text == null) return 1;
            // The FE0E added by WolfUi.plainGlyphs is for Paint only. An actual
            // selector in the source still has its own step and keeps its cost.
            if (s.free) return 0;
            if (s.sourceCodePoint >= 0) return rules.pictureCharUnits(s.sourceCodePoint);
            int n = textUnits(s.text, rules);
            if (s.ruby == null) return n;
            // Status and visible base have different costs. A short ruby can
            // report completion immediately in 3.271 (even before any ink).
            if (query && rules.shortRubyQuery) return n - 2;
            if (query && rules.modernRuby) return n;
            if (rules.modernRuby) return n + 1;
            return 2 * n;
        }

        static int textUnits(String text, WolfCompatibility rules) {
            int n = 0;
            for (int i = 0; i < text.length();) {
                int c = text.codePointAt(i);
                n += rules.pictureCharUnits(c);
                i += Character.charCount(c);
            }
            return n;
        }

        void advance(WolfText.Layout layout, long frame, WolfCompatibility rules) {
            if (restored || frame < next) return;
            while (next <= frame) {
                // at up to one unit per tick, a leading annotation
                // takes one extra unit once the first full unit has accumulated.
                int required = length + (leadingRuby && counter >= 1 ? 1 : 0);
                // A standalone annotation has its own completion clock on older players.
                // Keep it separate from the base glyph's display budget (124 vs 150).
                double query = rubyOverhead != 0 ? rubyCounter : counter;
                boolean complete = required <= (int)query + 1 - rate;
                // A cold control pass can delay the next status read by one tick.
                // Sample the cursor before advancing it. Plain glyphs, previously
                // completed annotations and controls already consumed are unaffected.
                // A jump over the pending read must not freeze it into a pause.
                done = complete && !(pendingControl && next == frame);
                pendingControl = false;
                if (next == initialControlPass && !done && counter >= 1 && step < layout.steps.size()) {
                    WolfText.Step current = layout.steps.get(step);
                    pendingControl = current.ruby != null && (rules.modernRuby || rules.shortRubyQuery)
                            || current.kind == WolfText.WAIT || current.kind == WolfText.PAUSE
                            || (step > 0 && layout.steps.get(step - 1).styleAfter);
                }
                // 3.271 can report 1 on creation, 0 during fractional progress,
                // then 1 again. Do not latch the first positive query.
                if (rules.shortRubyQuery && leadingRuby && counter > 0 && counter < 1) done = false;
                if (stoppedRubyStart != Long.MIN_VALUE && frame > stoppedRubyStart) done = false;
                if ((done && step == layout.steps.size()) || rate == 0 || paused ||
                        (counter == 50000000 && wait == 0 && step == layout.steps.size())) {
                    next = frame + FrameStep.step;
                    return;
                }
                next += FrameStep.step;
                // A leading ruby run starts its counter with the first control pass.
                // Other strings accumulate even before their first control is parsed.
                boolean deferred = next <= firstControl;
                if (deferred && !layout.steps.isEmpty() && layout.steps.get(0).ruby != null &&
                        !rules.modernRuby && !rules.shortRubyQuery) {
                    // The encoded run still accrues time before its first draw.
                    if (rubyOverhead != 0) rubyCounter += rate;
                    continue;
                }
                if (wait > 0) {
                    wait -= FrameStep.step;
                    if (wait > 0) continue;
                } else {
                    counter = Math.min(50000000, counter + rate);
                    if (rules.earlyTyping) counter = (float)counter;
                    if (rubyOverhead != 0) {
                        // 2.x spends the annotation and three control units on the
                        // first pass, retaining at least one unit. At instant speed
                        // the surplus matters (boundary-extremes and boundary-long).
                        rubyCounter = Math.max(1, rubyCounter + rate);
                        if (rules.earlyTyping) rubyCounter = (float)rubyCounter;
                    }
                }
                while (step < layout.steps.size()) {
                    WolfText.Step s = layout.steps.get(step);
                    if (deferred && s.kind != WolfText.GLYPH) {
                        if (s.kind == WolfText.SPEED) deferredTicks++;
                        break;
                    }
                    int cost = units(s, rules, false);
                    // The marker must be reached before the pause can stop the clock.
                    // It does not consume the following character's display budget.
                    boolean marker = s.kind == WolfText.WAIT || s.kind == WolfText.PAUSE || s.kind == WolfText.INSTANT_ON || s.kind == WolfText.SOUND;
                    if (!instant && (int)counter < used + (marker ? 1 : cost)) break;
                    step++;
                    used += cost;
                    if (instant) counter = Math.max(counter, used);
                    if (s.kind == WolfText.GLYPH) visible++;
                    else if (s.kind == WolfText.SPEED) {
                        rate = (s.value <= 0 ? 1000000 : s.value) / 30.0 * FrameStep.step;
                        counter = used + (rules.resetPictureSpeed ? 0 : 1 + deferredTicks);
                        deferredTicks = 0;
                    } else {
                        if (s.kind == WolfText.SOUND) sound = s.text;
                        if (s.kind == WolfText.INSTANT_ON) instant = true;
                        if (s.kind == WolfText.INSTANT_OFF) instant = false;
                        if (s.kind == WolfText.WAIT) { wait = 16; break; }
                        if (s.kind == WolfText.PAUSE) { paused = true; break; }
                    }
                }
            }
        }
    }

    private Typing typing(Pic p, long frame) {
        WolfText.Layout l = layout(p);
        if (p.typing == null) {
            Typing t = p.typing = new Typing();
            t.next = p.textStart;
            // The 2.20/2.22 presentation probes distinguish a real skipped
            // pass from an ordinary second tick. Other players retain their
            // separately measured opening behavior.
            t.firstControl = compat.picturePassTiming ? p.firstTextPass :
                (p.textStart == openingFrame + FrameStep.step ||
                (p.textStart == openingFrame && compat.earlyTyping)) ? openingFrame + 2 * FrameStep.step : p.textStart;
            t.rate = Math.max(0, p.textSpeed) / 30.0 * FrameStep.step;
            boolean ruby = !l.steps.isEmpty() && l.steps.get(0).ruby != null;
            // 3.271 only at startup. 3.691 first use may be much later in the event.
            // Track Show time, not the first draw, since an event can poll before drawing.
            if (p.skippedSecondPass || (compat.controlsAtStartup && p.textStart == openingFrame) ||
                    (compat.controlsOnFirstUse && (p.textStart == firstTextFrame ||
                            (ruby && p.textStart == firstRubyFrame)))) t.initialControlPass = p.textStart + FrameStep.step;
            t.leadingRuby = (compat.modernRuby || compat.shortRubyQuery) && t.rate <= 1 && ruby;
            if (ruby && l.steps.size() == 1) {
                if (!compat.modernRuby && !compat.shortRubyQuery && t.rate > 1)
                    t.rubyOverhead = 3 + Typing.textUnits(l.steps.get(0).ruby, compat);
                t.rubyCounter = -t.rubyOverhead;
                if (t.leadingRuby && t.rate == 0) t.stoppedRubyStart = p.textStart;
            }
            if (t.firstControl > t.next && !l.steps.isEmpty() && l.steps.get(0).kind == WolfText.SPEED &&
                    !compat.resetPictureSpeed && t.rate > 0) t.rate = 1;
            for (WolfText.Step s : l.steps) t.length += Typing.units(s, compat, true);
        }
        p.typing.advance(l, frame, compat);
        if (p.typing.sound != null) { env.textSound(p.typing.sound); p.typing.sound = null; }
        return p.typing;
    }

    int revealed(Pic p, long frame) {
        Typing t = typing(p, frame);
        return t.restored ? p.layout.glyphs : t.visible;
    }

    boolean showsText() { for (Pic p : map.values()) if (p.type == 2 && !p.dying) return true; return false; }

    void confirmText(long frame) {
        for (Pic p : map.values()) {
            if (p.type != 2 || frame <= p.textStart || !p.source.contains("\\!")) continue;
            typing(p, frame - FrameStep.step).paused = false;
        }
    }

    private int band(int id) {
        if (compat.sevenLayers && id < 0) return Math.max(-4, id / 100000);
        return id < -99999 ? 0 : id < 0 ? 1 : id < 100000 ? 2 : 3;
    }

    /** 124/28 uses Z within a picture band. 29 ignores Z. Higher ID wins a tie. */
    int topAt(int x, int y, long frame, WolfUi ui, boolean useZ) {
        int best = -2000000000, z = 0;
        boolean found = false;
        for (Map.Entry<Integer, Pic> e : map.descendingMap().entrySet()) {
            if (found && band(e.getKey()) != band(best)) break;
            Pic p = e.getValue();
            if (!p.dying && (!found || p.zOrder > z) && covers(p, x, y, frame, ui)) {
                best = e.getKey(); z = p.zOrder; found = true;
                if (!useZ) break;
            }
        }
        return best;
    }

    boolean hover(Pic p, long frame, WolfUi ui) {
        int[] mouse = env.mouse();
        if (mouse == null) return false;
        return covers(p, mouse[0], mouse[1], frame, ui);
    }

    private boolean covers(Pic p, int px, int py, long frame, WolfUi ui) {
        if (p.mapRelative) {
            px += env.pictureCameraX() - p.originX;
            py += env.pictureCameraY() - p.originY;
        }
        if (p.empty) return false;
        // As 0098da60 of 3.69 does it (mouse, zoom): the picture where all its effects put it. The effects
        // are those of the last image shown; the movement of 150 is that of now.
        long shown = frame - FrameStep.step;
        int[] shake = WolfEffects.shake(p.shakeX, p.shakeY, p.shakeDuration, p.shakeTimes, FrameStep.turns(shown - p.shakeStart) + 1);
        boolean turning = compat.pictureVersion >= 230;
        if (p.corners != null) {
            int[] k = effectCorners(p, shown, shake);
            // Older versions take a box, with the bottom right corner as its right side whatever the others are.
            if (!turning) return within(px, py, Math.min(Math.min(k[0], k[2]), Math.min(k[4], k[6])), Math.min(Math.min(k[1], k[3]), Math.min(k[5], k[7])),
                    k[6], Math.max(Math.max(k[1], k[3]), Math.max(k[5], k[7])));
            double[] c = {k[0], k[1], k[2], k[3], k[6], k[7], k[4], k[5]};
            return around(c, px, py, 0, 2, 3) || around(c, px, py, 0, 1, 2) || around(c, px, py, 1, 2, 3) || around(c, px, py, 3, 0, 1);
        }
        double[] r = place(p, frame, ui, false);
        double left = r[0], top = r[1], w = r[2], h = r[3], turn = r[4];
        if (!turning || turn == 0 || p.type >= 3)
            return within(px, py, Math.min(left, left + w), Math.min(top, top + h), Math.max(left, left + w), Math.max(top, top + h));
        int mx = (int) (left + w / 2), my = (int) (top + h / 2);
        double[] c = {left, top, left + w, top, left + w, top + h, left, top + h};
        for (int i = 0; i < 8; i += 2) {
            double ox = c[i] - mx, oy = c[i + 1] - my;
            c[i] = mx + ox * Math.cos(turn) - oy * Math.sin(turn); c[i + 1] = my + ox * Math.sin(turn) + oy * Math.cos(turn);
        }
        return around(c, px, py, 0, 1, 2, 3);
    }

    /** Left, top, width, height and angle of a picture with all its effects, before it is turned about its centre. */
    private double[] place(Pic p, long frame, WolfUi ui, boolean turned) {
        long shown = frame - FrameStep.step;
        int[] shake = WolfEffects.shake(p.shakeX, p.shakeY, p.shakeDuration, p.shakeTimes, FrameStep.turns(shown - p.shakeStart) + 1);
        float[] sz = size(p, ui);
        double turn = Math.toRadians(((int) p.value(ANG, frame) + (int) p.angle(shown)) / 10.0);
        double zoom = turn != 0 && !turned ? 1 : p.effectPercent(shown) / 100.0; // the original forgets 290 Zoom for a turned picture
        double zw = (p.value(ZW, frame) * p.scale(true, frame) / 100.0 + p.pulseX(shown)) / 100.0, zh = (p.value(ZH, frame) * p.scale(false, frame) / 100.0 + p.pulseY(shown)) / 100.0;
        double w = sz[0] * zw, h = sz[1] * zh;
        double x = p.value(X, frame), y = p.value(Y, frame), ix = p.inner(true, shown), iy = p.inner(false, shown);
        if (ix != 0 || iy != 0) {
            ix *= zw; iy *= zh;
            x = Math.floor(x + ix * Math.cos(turn) - iy * Math.sin(turn) + 1e-4);
            y = Math.floor(y + ix * Math.sin(turn) + iy * Math.cos(turn) + 1e-4);
        }
        int cx = p.pivot(true, shown), cy = p.pivot(false, shown);
        if (compat.halfExtent) { w = (int) w; h = (int) h; }
        double left = x - (compat.halfExtent ? (int) (anchorX(p.anchor) * w) : anchorX(p.anchor) * w), top = y - (compat.halfExtent ? (int) (anchorY(p.anchor) * h) : anchorY(p.anchor) * h), sx = p.shift(true, shown), sy = p.shift(false, shown);
        if (compat.wolf3Format) {
            w *= zoom; h *= zoom;
            left = cx + (left - cx) * zoom + sx + shake[0]; top = cy + (top - cy) * zoom + sy + shake[1];
        } else { // whole numbers all the way
            int l = (int) left, t = (int) top;
            double right = cx + (int) (((int) (l + w) - cx) * zoom), bottom = cy + (int) (((int) (t + h) - cy) * zoom);
            left = cx + (int) ((l - cx) * zoom); top = cy + (int) ((t - cy) * zoom);
            int dx = whole(p.shiftX, sx) + shake[0], dy = whole(p.shiftY, sy) + shake[1];
            w = right - left; h = bottom - top; left += dx; top += dy;
        }
        return new double[]{left, top, w, h, turn};
    }

    /** What is left of a change, cut to a whole number and taken from where it ends. */
    private static int whole(float to, double now) { return (int) to - (int) (to - now + (to > now ? 1e-3 : -1e-3)); }

    /** Color Correct and Flash as 124 gives them: both are kept from -255 to 255 (corrected, instant). */
    private static int correctedColor(Pic p, int k, long shown) {
        float now = p.correctNow(k, shown); int colour;
        // There and back it falls just short of the whole number, except where the product is exact.
        if (now == p.correct[k]) colour = p.correct[k] % 10 == 0 ? p.correct[k] : p.correct[k] - Integer.signum(p.correct[k]);
        else colour = (int) ((int) (now * 2.55 - (now > 0 ? .1 : 0)) / 2.55);
        return colour + (int) Math.round((int) (p.flashNow(k, shown) * 2.55) / 2.55);
    }

    /** The far edges belong to the picture up to behaviour version 3.63. */
    private boolean within(int px, int py, double left, double top, double right, double bottom) {
        return px >= left && py >= top && (compat.pictureVersion < 364 ? px <= right && py <= bottom : px < right && py < bottom);
    }

    /** The point sees the polygon all around it: the angles between its corners add up to a turn (less 0.05). */
    private static boolean around(double[] c, int px, int py, int... order) {
        double sum = 0;
        for (int i = 0; i < order.length; i++) {
            int a = order[i] * 2, b = order[(i + 1) % order.length] * 2;
            double ax = c[a] - px, ay = c[a + 1] - py, bx = c[b] - px, by = c[b + 1] - py;
            double cos = (ax * bx + ay * by) / (Math.sqrt(ax * ax + ay * ay) * Math.sqrt(bx * bx + by * by));
            sum += Math.acos(cos <= 1 ? Math.max(-1, cos) : 1);
        }
        return sum > 6.233185307;
    }

    // The player normally truncates the remaining delta, not the absolute result.
    // Keep the fade's displayed alpha separate from the value returned to events.
    private int queryValue(Pic p, int field, long frame) {
        // 124 reads the same screen position as drawing and pointer hit tests.
        int offset = !p.mapRelative ? 0 : field==X ? p.originX-env.pictureCameraX()
                : field==Y ? p.originY-env.pictureCameraY() : 0;
        if (p.corners != null && field <= Y) {
            int sum = 0;
            for (int k = field == X ? 0 : 1; k < 8; k += 2) sum += corner(p, k, frame);
            int origin = !p.mapRelative ? 0 : field == X ? p.originX : p.originY;
            return (sum + 4 * origin) / 4 - origin + offset;
        }
        return localValue(p,field,frame)+offset;
    }

    /** Corner k of a free deform as 124 reads it; WOLF 2 truncates what is left, like X/Y. */
    private int corner(Pic p, int k, long frame) {
        if (compat.truncatePosition || frame >= p.end || frame <= p.start) return p.corner(k, frame);
        return p.corners[k] - (int)((long)(p.corners[k] - p.cornersFrom[k]) * (p.end - frame) / (p.end - p.start));
    }

    private int[] rectangle(Pic p, long frame) {
        float[] size = size(p, null);
        float w = size[0] * localValue(p, ZW, frame) / 100f, h = size[1] * localValue(p, ZH, frame) / 100f;
        int left = (int)(localValue(p, X, frame) - anchorX(p.anchor) * w), top = (int)(localValue(p, Y, frame) - anchorY(p.anchor) * h);
        int right = (int)(left + w), bottom = (int)(top + h);
        return new int[]{left, top, right, top, left, bottom, right, bottom};
    }

    private int localValue(Pic p,int field,long frame) {
        float[] from = p.from, to = p.to;
        long start = p.start, end = p.end;
        if (p.restartedErase && p.queryFrom != null) { from = p.queryFrom; to = p.queryTo; start = p.queryStart; end = p.queryEnd; }
        if (frame < start) return (int)from[field];
        if (frame >= end || p.snapPosition && frame > start && (field == X || field == Y)) return (int)to[field];
        double remaining = (double)(end - frame) / (end - start);
        double delta = (to[field] - from[field]) * remaining;
        if ((field == X || field == Y) && compat.truncatePosition ||
                (field == ZW || field == ZH) && compat.truncateZoom) return (int)(to[field] - delta);
        return (int)to[field] - (int)delta;
    }

    /**
     * Set Variable+ "Picture Number" items (wolfrpg-map-parser set_variable_plus.hexpat PictureField): 0/1 X/Y,
     * 2/3 width/height, 4 pattern, 5 opacity, 6 angle, 8 mouse hover, 9 in use, 10 string done, 11/12 zoom W/H,
     * 13-20 free-transform corners (TL, TR, BL, BR X/Y; -1 without picture, 0 when not in free mode).
     */
    int info(int n, int item, long frame, WolfUi ui) { return info(n, item, frame, ui, false); }

    /**
     * corrected (124 flag 0x40, WOLF 3.704+): X/Y and zoom after the effects. Measured on GamePro 3.717 (picture at
     * 100,50, effect shift +7,+5 and effect zoom 200% around 0,0): X 207, Y 105, zoom 200, width/height unchanged —
     * the zoom moves the position around its centre first, then the shift (and shake) is added.
     */
    int info(int n, int item, long frame, WolfUi ui, boolean corrected) {
        // 2.2961 and 3.691 ignore bit 0x40 even with an active zoom or shift.
        corrected &= compat.pictureEffects37;
        // The effects of the last image shown, cut to whole numbers (corrected, 3.739).
        long shown = frame - FrameStep.step;
        Pic p = map.get(n);
        if (item == 7 && p != null) {
            // The width zoom or, when that is 100, the height's (2.27, 2.2961, 3.691 and 3.7).
            int horizontal = info(n, 11, frame, ui, corrected);
            return horizontal == 100 ? info(n, 12, frame, ui, corrected) : horizontal;
        }
        // Time and length of a video in milliseconds (3.69, 3.717 and 3.739; earlier players not measured).
        if ((item == 21 || item == 22) && p != null && p.movie != null) return item == 21 ? p.movie.clock.position() : p.movie.clock.length;
        // Items 21-40, read on Game.exe 3.691 (|seq|fx-three.json), GamePro 3.717 and Game.exe 3.739
        // (picinfo2); -1 in 2.x. Earlier 3.x players are not measured.
        if (item == 21 && p != null && p.type >= 3 && "<SQUARE>".equals(p.source)) return -1;
        if (item >= 21 && (compat.pictureItems || compat.pictureItems35)) {
            if (item == 36 || item == 37) {
                Integer other = item == 36 ? map.lowerKey(n) : map.higherKey(n);
                return other == null ? n : other; // the previous/next picture in use, or this number
            }
            if (p == null) return -1;
            switch (item) {
                case 21: return p.empty || p.type == 2 || compat.pictureEffects37 && p.type > 1 ? -1 : 0;
                case 22: return 0;
                // The anchor as two digits, across and down: 0, 11 centre, 2 bottom left, 20 top right, 22 bottom right.
                case 24: return Math.round(anchorX(p.anchor) * 2) * 10 + Math.round(anchorY(p.anchor) * 2);
                case 30: return p.blend;
                case 34: case 35: { // frames until the first and the last command waiting on this number
                    long first = Long.MAX_VALUE, last = -1;
                    if (waiting.containsKey(n)) for (Pending q : waiting.get(n)) {
                        if (q.start <= frame) continue;
                        first = Math.min(first, q.start); last = Math.max(last, q.start);
                    }
                    return last < 0 ? -1 : (int)((item == 34 ? first : last) - frame);
                }
                case 23: return p.zOrder;
                // A window answers its size up to 3.68 (release notes of 3.685).
                case 25: return p.type >= 3 && compat.pictureVersion <= 368 ? (int) p.w : p.divX;
                case 26: return p.type >= 3 && compat.pictureVersion <= 368 ? (int) p.h : p.divY;
                case 27: case 28: case 29:
                    int k = item - 27;
                    return colorQuery(p, k, frame) + (corrected ? correctedColor(p, k, shown) : 0);
                case 31: return p.mapRelative ? 1 : 0;
                // The time given, until a frame passes; from then on at least one (seen, picinfo of 3.717).
                case 32: return compat.durationAtLeastOne && !p.empty && frame > p.start ? Math.max(1, p.duration) : p.duration;
                case 33: return frame < p.end || frame == p.end && !compat.pictureEffects37 ? (int)(p.end - frame) : -1;
                default: return -1;
            }
        }
        // 2.27 (Succubus Prison) already answers 21 and 22 like WOLF 3; 2.0x does not (pics-*.json).
        // 3.24 and 3.271 as well: the rest came with 3.5.
        if (item >= 21) {
            if (!compat.pictureItem22 || item > 22) return -1;
            return p != null && !p.empty ? item == 21 && p.type == 2 ? -1 : 0 : item == 22 && (p != null || erased(n, frame) != null) ? 0 : -1;
        }
        if (corrected && p != null && !p.empty && (item == 0 || item == 1)) {
            int offset = queryValue(p, item == 0 ? X : Y, frame) - localValue(p, item == 0 ? X : Y, frame);
            if (p.corners != null) {
                int[] k = effectCorners(p, shown, WolfEffects.shake(p.shakeX, p.shakeY, p.shakeDuration, p.shakeTimes, FrameStep.turns(shown - p.shakeStart) + 1));
                return (k[item] + k[item + 2] + k[item + 4] + k[item + 6]) / 4 + offset;
            }
            double[] r = place(p, frame, ui, true);
            double ax = anchorX(p.anchor), ay = anchorY(p.anchor);
            int mx = (int) (r[0] + r[2] / 2), my = (int) (r[1] + r[3] / 2);
            double ox = r[0] + ax * r[2] - mx, oy = r[1] + ay * r[3] - my, cos = Math.cos(r[4]), sin = Math.sin(r[4]);
            return (int) ((item == 0 ? mx + ox * cos - oy * sin : my + ox * sin + oy * cos) + 1e-3) + offset;
        }
        if (corrected && p != null && (item == 11 || item == 12)) {
            float value = queryValue(p, item == 11 ? ZW : ZH, frame) * p.scale(item == 11, frame) / 100f + (item == 11 ? p.pulseX(shown) : p.pulseY(shown));
            value *= p.effectZoom(shown);
            return (int) (value + (value < 0 ? -1e-3f : 1e-3f));
        }
        // Still in use through the entire fade. update() removes it at the end.
        if (item == 9) return p == null || p.dying && p.done(frame) ? 0 : 1;
        if (p == null && compat.legacyFadeQuery) p = erased(n, frame);
        if (p == null) return -1;
        if (p.empty && (item == 2 || item == 3)) return 0;
        if ((item == 2 || item == 3) && compat.pictureEffects37 && p.type >= 3 && p.source.startsWith("<"))
            return (int)(size(p, ui)[item-2] * queryValue(p, item == 2 ? ZW : ZH, frame) / 100f);
        // Named window. The final size is visible to 124 before the first frame of a timed move.
        if ((item == 2 || item == 3) && (p.type == 3 || p.type == 4) && !p.source.startsWith("<"))
            return (int)((item == 2 ? p.w : p.h) * (double)p.to[item == 2 ? ZW : ZH] / 100);
        switch (item) {
            case 0: return queryValue(p, X, frame);
            case 1: return queryValue(p, Y, frame);
            // A file cell is the image size divided and truncated: 1287 / 4 reads 321 on 3.717.
            case 2: return p.type == 2 || p.type <= 1 ? (int)size(p, ui)[0] : Math.round(size(p, ui)[0]);
            case 3: return p.type <= 1 ? (int)size(p, ui)[1] : Math.round(size(p, ui)[1]);
            case 4: return p.queryPattern(frame, corrected);
            case 5:
                if (!p.dying || p.restartedErase || p.movedErase) return queryValue(p, OP, frame) + (corrected ? (int) Math.floor(p.opacity(shown)) : 0);
                int alpha = (int)p.from[OP];
                if (!compat.legacyFadeQuery || frame < p.start || p.delayedErase && frame == p.start) return alpha;
                return alpha - queryValue(p, OP, frame);
            case 6: return queryValue(p, ANG, frame) + (corrected ? (int) p.angle(shown) : 0);
            // WOLF 2 editor: 拡大率（横・または全体）. 2.0x/2.20/2.22 return 100 at 100%.
            case 7: return queryValue(p, ZW, frame);
            case 8:
                if (compat.durationAtLeastOne && !p.empty) p.duration = Math.max(1, p.duration); // seen by 32 (clamp, 3.691)
                return hover(p, frame, ui) ? 1 : 0;
            case 10: return p.type == 2 ? (typing(p, frame).done ? 1 : 0) : -1;
            case 11: return queryValue(p, ZW, frame);
            case 12: return queryValue(p, ZH, frame);
            default:
                // Free-deform corners; -1 otherwise in every measured player (editor: 自由変形時以外なら-1).
                if (item >= 13 && item <= 20) {
                    int k = item - 13;
                    if (p.corners == null) return -1;
                    int offset = !p.mapRelative ? 0 : k % 2 == 0 ? p.originX - env.pictureCameraX() : p.originY - env.pictureCameraY(); // like X and Y
                    // 3.691 (seq-three deform_zoomed) and 3.717 (freedeform fd_move) truncate the point itself, 2.x the part still to go.
                    if (compat.pictureItems && frame > p.start && frame < p.end)
                        return (int)(p.cornersFrom[k] + (double)(p.corners[k] - p.cornersFrom[k]) * (frame - p.start) / (p.end - p.start)) + offset;
                    return corner(p, k, frame) + offset;
                }
                env.approximate(124, "Información de imagen " + item); return 0;
        }
    }

    /**
     * Free deform (150 flag 0x4000000; args 7/8 top-left, 19/20 top-right, 21/22 bottom-left, 23/24 bottom-right).
     * Measured on 3.717 and in every player for Show: X/Y become the
     * integer average of the target corners and move like a normal position; a relative move adds each delta to its
     * corner; a move WITHOUT the flag keeps the picture deformed and shifts every corner by the X/Y change.
     */
    private void freeDeform(Pic p, int mode, boolean relative, JSONArray a, Memory m, Memory.Ctx c, int[] now) {
        boolean free = (a.optInt(0) & 0x4000000) != 0;
        if (mode == 0 && !free) { p.corners = p.cornersFrom = null; return; }
        if (!free && p.corners == null) return;
        int[] target;
        if (free) {
            int[] idx = {7, 8, 19, 20, 21, 22, 23, 24};
            target = new int[8];
            // An absolute Move gives map pixels here too (scroll, late).
            boolean map = mode == 1 && p.mapRelative && !relative;
            for (int k = 0; k < 8; k++) {
                int base = !relative ? 0 : now != null ? now[k] : p.corners != null ? p.corners[k] : 0;
                target[k] = base + val(a, idx[k], relative ? 0 : (p.corners != null ? p.corners[k] : 0), m, c) - (map && raw(a, idx[k]) != SAME ? k % 2 == 0 ? p.originX : p.originY : 0);
            }
            p.to[X] = (target[0] + target[2] + target[4] + target[6]) / 4;
            p.to[Y] = (target[1] + target[3] + target[5] + target[7]) / 4;
        } else {
            // The corners on screen move by the new X/Y less their own average (deform_move).
            target = now.clone();
            int dx = (int)p.to[X] - (now[0] + now[2] + now[4] + now[6]) / 4, dy = (int)p.to[Y] - (now[1] + now[3] + now[5] + now[7]) / 4;
            for (int k = 0; k < 8; k += 2) { target[k] += dx; target[k + 1] += dy; }
        }
        p.cornersFrom = mode == 0 || now == null ? target.clone() : now;
        p.corners = target;
    }

    /**
     * 124 items 27-29: the colour on the 0-200 scale. Kept as -255..255 and interpolated with the elapsed frames,
     * then (int)(v / 2.55 + 0.5 + 100): 100 -> 0 over 60 frames reads 84 ten frames in (3.717 and 3.739).
     */
    private static int colorQuery(Pic p, int k, long frame) {
        int from = (p.colorFrom[k] - 100) * 255 / 100, to = (p.color[k] - 100) * 255 / 100;
        long v = frame >= p.end || p.end <= p.start ? to : frame < p.start ? from : from + (long)(to - from) * (frame - p.start) / (p.end - p.start);
        return Math.max(0, Math.min(200, (int)(v / 2.55 + 0.5 + 100)));
    }

    /** Removes pictures whose erase fade finished. */
    void update(long frame) {
        advance(Integer.MIN_VALUE, Integer.MAX_VALUE, frame * 2); // also drains the preceding draw phase if rendering skipped a tick
        for (Pic p : map.values()) {
            if (p.animMode == 8 && p.animInterval > 0) p.advancePattern(frame);
        }
        for (java.util.Iterator<Map.Entry<Integer, Pic>> i = map.entrySet().iterator(); i.hasNext(); ) {
            Map.Entry<Integer, Pic> e = i.next();
            Pic p = e.getValue();
            if (!p.dying || !p.done(frame)) continue;
            i.remove();
            if (waiting.containsKey(e.getKey())) { p.erasedAt = -1; erasedInfo.put(e.getKey(), p); }
        }
        if (!erasedInfo.isEmpty()) erasedInfo.entrySet().removeIf(e -> e.getValue().erasedAt != frame && !waiting.containsKey(e.getKey()));
    }

    /** How far behind this turn the painting under way is (0 to 1): "Unlock FPS". 0 for everything but the screen. */
    float behind;
    private static final int[] TRAVELS = {X, Y, ZW, ZH, ANG};
    /** Before a turn: where each picture is, for the paintings between it and the next one. */
    void remember(long frame) {
        for (Pic p : map.values()) {
            if (p.empty || p.corners != null) continue;
            if (p.was == null) p.was = new float[p.from.length];
            long shown = p.shownAt(frame);
            for (int k : TRAVELS) p.was[k] = p.value(k, shown);
            p.wasAt = frame;
        }
    }
    /** Whether a picture is on its way since the turn before. */
    boolean stirred(long frame) {
        for (Pic p : map.values()) {
            if (p.empty || p.was == null) continue;
            long shown = p.shownAt(frame);
            for (int k : TRAVELS) if (p.back(k, p.value(k, shown), frame, 1) != 0) return true;
        }
        return false;
    }
    private final ArrayList<Pic> drawOrder = new ArrayList<>();
    /** Draws one picture band. Stable sort retains ID order within each Z. */
    void draw(Canvas canvas, int lo, int hi, long frame, WolfUi ui) {
        boolean sorted = true;
        int last = Integer.MIN_VALUE;
        advance(lo, hi, frame * 2 + 1);
        for (Map.Entry<Integer, Pic> e : map.subMap(lo, true, hi, true).entrySet()) {
            Pic p = e.getValue();
            Link l = links.isEmpty() ? null : links.get(e.getKey());
            if (p.empty || l != null && l.layer < 2) continue;
            p.link = l;
            if (p.zOrder < last) sorted = false;
            last = p.zOrder;
            drawOrder.add(p);
        }
        if (!sorted) drawOrder.sort((a,b) -> Integer.compare(a.zOrder, b.zOrder));
        try { for (Pic p : drawOrder) place(canvas, p, frame, ui); }
        finally { drawOrder.clear(); }
    }

    /** The pictures of a character in one of its layers; the canvas is in game pixels from the screen's corner. */
    void drawLinked(Canvas canvas, int actor, int layer, long frame, WolfUi ui) {
        if (links.isEmpty()) return;
        ArrayList<Pic> own = null;
        for (Map.Entry<Integer, Link> e : links.entrySet()) {
            Link l = e.getValue();
            if (l.actor != actor || l.layer != layer) continue;
            Pic p = map.get(e.getKey());
            if (p == null || p.empty) continue;
            p.link = l;
            if (own == null) own = new ArrayList<>();
            own.add(p);
        }
        if (own == null) return;
        own.sort((a,b) -> Integer.compare(a.zOrder, b.zOrder));
        for (Pic p : own) place(canvas, p, frame, ui);
    }

    private void place(Canvas canvas, Pic p, long frame, WolfUi ui) {
        float[] feet = p.link == null ? null : env.feet(p.link.actor, p.link.layer == -1);
        if (!p.mapRelative && feet == null && !p.masked) { draw(canvas, p, frame, ui); return; }
        int state = canvas.save();
        try {
            if (p.masked) { mask.size(env.screenWidth(), env.screenHeight()); mask.clip(canvas); }
            if (feet != null) {
                canvas.translate(feet[0], feet[1]);
                outer = feet[p.link.ownSize ? 3 : 2];
                if (outer != 1) canvas.scale(outer, outer);
            }
            // 150 bit 25: screen coordinates at Show, then follow the map (2.22 and 3.691). A linked picture does not.
            else if (p.mapRelative) canvas.translate(p.originX-env.pictureCameraX(), p.originY-env.pictureCameraY());
            draw(canvas, p, frame, ui);
        } finally { outer = 1; canvas.restoreToCount(state); }
    }
    /** Scale of the canvas on top of the player's raster (the pictures of a character on a zoomed map). */
    private float outer = 1;

    static float zoomEdge(float edge, int centre, float zoom) {
        float move = (centre - edge) * (1 - zoom);
        return edge + (int)(move + Math.signum(move) * 1e-4f);
    }

    private void draw(Canvas canvas, Pic p, long frame, WolfUi ui) {
        int[] shake = WolfEffects.shake(p.shakeX, p.shakeY, p.shakeDuration, p.shakeTimes, FrameStep.turns(frame - p.shakeStart) + 1);
        // The players advance a timed 150 (move, fade, erase) before drawing the frame that issued it, like the shake and
        // scale above: a 16-frame move already shows step 1 in that frame and its end on frame 15 (
        // motion cells 0-15, 2.22 and 3.69). Queries during commands still read `frame` (motion).
        // A picture that was being erased when a timed Move came is drawn on its new place at once, and fades over the
        // Move from its new opacity (cells 11 and 12, 2.22 and 3.69: 3/4, 1/2 and 1/4 of it in 4 frames).
        boolean leaving = p.dying && p.movedErase && p.end > p.start;
        long shown = leaving ? p.end : frame + FrameStep.step;
        // 2.22 draws a turned picture with ONE rate for both axes: width zoom + pulse X, or, when that is exactly 100,
        // height zoom + pulse Y (24 cells: 150/100, 100/150, 150/50 and 100/50 turned all scale
        // uniformly; 100/100 with pulse 0/100 doubles, 50/50 with pulse 0/100 stays at 50 %). 3.69 keeps both axes and
        // pulses along the picture's own (same battery).
        boolean turnedWolf2 = !compat.wolf3Format && p.type <= 1 && p.value(ANG, shown) != 0;
        float pulseX = p.pulseX(frame), pulseY = p.pulseY(frame), ownZw = p.value(ZW, shown), ownZh = p.value(ZH, shown);
        float atX = p.value(X, shown), atY = p.value(Y, shown);
        if (behind > 0) {
            atX -= p.back(X, atX, frame, behind); atY -= p.back(Y, atY, frame, behind);
            ownZw -= p.back(ZW, ownZw, frame, behind); ownZh -= p.back(ZH, ownZh, frame, behind);
        }
        float x = atX + shake[0], y = atY + shake[1],
            zw = (ownZw + pulseX) / 100f, zh = (ownZh + pulseY) / 100f;
        if (turnedWolf2) zw = zh = zw != 1 ? zw : zh; // mirrored (negative) turned zoom in 2.22 unmeasured
        float effectZoom = p.effectZoom(frame);
        zw *= p.scale(true, frame + FrameStep.step) / 100f;
        zh *= p.scale(false, frame + FrameStep.step) / 100f;
        float baseX = x, baseY = y, baseZw = zw, baseZh = zh;
        // 290 Shift Position moves the picture after 290 Zoom, unscaled, as 124 reads it (cell 36).
        x = p.pivot(true, frame) + (x - p.pivot(true, frame)) * effectZoom + p.shift(true, frame);
        y = p.pivot(false, frame) + (y - p.pivot(false, frame)) * effectZoom + p.shift(false, frame);
        zw *= effectZoom;
        zh *= effectZoom;
        int alpha = Math.max(0, Math.min(255, Math.round(leaving ? p.to[OP] * Math.max(0, p.end - frame - FrameStep.step) / (p.end - p.start) : p.value(OP, shown)) + Math.round(p.opacity(frame))));
        if (alpha == 0) return;
        float w, h;
        Bitmap b = null;
        if (p.type == 2) {
            WolfText.Layout l = layout(p);
            w = l.width; h = l.height;
        } else if (p.type >= 3) {
            w = p.w; h = p.h;
            if (!p.source.startsWith("<")) b = image(p);
        } else {
            // Blank cell even for 1x1 files. Keep the slot available for queries.
            int cell = p.patternAt(frame);
            if (cell == 0 || cell < 0 && !compat.wolf3Format) return; // a negative one is the last cell in 3.69 (patterns)
            b = image(p);
            if (b == null) return;
            w = b.getWidth() / (float) p.divX; h = b.getHeight() / (float) p.divY;
        }
        float ax = anchorX(p.anchor), ay = anchorY(p.anchor);
        paint.reset(); paint.setFilterBitmap(false); paint.setAlpha(alpha);
        if (p.blend == 1) paint.setXfermode(SceneProbe.ADD);
        // Blend 2 Subtract (manual: screen RGB minus image RGB). Android has no subtract mode; from Android 10 it is
        // exact as invert, add, invert: 1 - min(1, (1 - D) + S) = max(0, D - S) (see subtract below). Older versions
        // keep DARKEN, the closest available mode.
        else if (p.blend == 2) {
            if (android.os.Build.VERSION.SDK_INT >= 29) paint.setXfermode(SceneProbe.ADD);
            else paint.setXfermode(SceneProbe.DARKEN);
        }
        else if (p.blend == 3) {
            // Multiply fades toward the unchanged background. PorterDuff MULTIPLY also multiplies
            // alpha, so the transparent parts of the layer erased what was beneath to black (Treasure Hunter Claire's
            // portrait, Yukino's "...j.png" CG layers). BlendMode.MULTIPLY is the separable blend: transparent = no change.
            if (android.os.Build.VERSION.SDK_INT >= 29) paint.setBlendMode(BlendMode.MULTIPLY);
            else {
                paint.setAlpha(255); // opacity is folded into the white matte below
                paint.setXfermode(SceneProbe.MULTIPLY);
            }
        }
        float[] rgb = new float[3];
        for (int k = 0; k < 3; k++)
            rgb[k] = 100 * WolfEffects.colorScale(p.colorNow(k, shown) + p.correctNow(k, frame) + WolfEffects.flash(p.flash[k], p.flashTime, FrameStep.turns(frame - p.flashStart) + 1)
                + WolfEffects.pulseFlash(p.pulse[k], p.pulseTime, FrameStep.turns(frame - p.pulseFlashStart) + 1)
                + p.blinkRgb[k] * p.blinkShare(frame));
        // A timed 290 colour correction shows step 1 in the frame that issued it, like the flash, not one step ahead
        // as a 150 does (cells 20-24, 2.22 and 3.69).
        // visual_color_sweep: positive channels add light AFTER the base blend
        // (including its clipping). Negative channels dim the source before it.
        boolean brighten = p.type <= 1 && p.corners == null &&
                (rgb[0] > 100 || rgb[1] > 100 || rgb[2] > 100);
        boolean matte = p.blend == 3 && android.os.Build.VERSION.SDK_INT < 29;
        if (rgb[0] != 100 || rgb[1] != 100 || rgb[2] != 100 || matte && alpha != 255) {
            ColorMatrix cm = new ColorMatrix();
            for (int k=0;k<3;k++) {
                float factor = rgb[k] / 100f;
                if (brighten) factor = Math.min(1f, factor);
                cm.getArray()[6*k] = factor;
                if (matte) {
                    cm.getArray()[6*k] *= alpha / 255f;
                    cm.getArray()[5*k+4] = 255-alpha;
                }
            }
            paint.setColorFilter(SceneProbe.filter(cm));
        }
        float innerX = p.inner(true, frame), innerY = p.inner(false, frame);
        if (p.corners != null && p.type <= 1 && b != null) {
            drawDeformed(canvas, p, b, frame, shake, alpha);
            return;
        }
        canvas.save();
        float turned = p.value(ANG, shown);
        if (behind > 0 && turned != 0) turned -= p.back(ANG, turned, frame, behind);
        float angle = p.type <= 1 ? turned + (int) p.angle(frame) : 0;
        // visual_color_edges: the first Show returning to zero still uses
        // the transformed quad. A second zero-to-zero Show restores axis sampling.
        boolean transformed = angle != 0 || (p.type <= 1 && p.from[ANG] != 0 && p.start == p.end);
        if (transformed && (ax != .5f || ay != .5f)) {
            // 2.22 and 3.69 turn a picture about its own centre whatever its anchor (rot-anchor):
            // draw it as the same rectangle anchored at the centre.
            if (compat.wolf3Format) {
                // 3.69 snaps that centre down to half a pixel (13.25 turns about 13, 26.75 about 26.5).
                x = (float) Math.floor((x + (.5f - ax) * w * zw) * 2) / 2; y = (float) Math.floor((y + (.5f - ay) * h * zh) * 2) / 2;
            } else {
                // 2.22 turns about a whole-pixel centre of the unzoomed picture, which 290 Zoom then moves.
                float bx = (float) Math.floor(baseX + (.5f - ax) * w * baseZw), by = (float) Math.floor(baseY + (.5f - ay) * h * baseZh);
                // Like the edges of an unturned picture, the centre moves by a truncated amount (cell 39).
                x = zoomEdge(bx, p.pivot(true, frame), effectZoom) + p.shift(true, frame);
                y = zoomEdge(by, p.pivot(false, frame), effectZoom) + p.shift(false, frame);
            }
            ax = ay = .5f;
        }
        if (innerX != 0 || innerY != 0) {
            double turn = Math.toRadians(angle / 10);
            innerX *= zw; innerY *= zh;
            // Whole game pixels, rounded down (still, pages 7 to 9).
            x += (float) Math.floor(innerX * Math.cos(turn) - innerY * Math.sin(turn) + 1e-4);
            y += (float) Math.floor(innerX * Math.sin(turn) + innerY * Math.cos(turn) + 1e-4);
        }
        float pivotX=x, pivotY=y;
        boolean fractionalWeights = false;
        if (p.type <= 1) paint.setAntiAlias(false);
        if (p.type <= 1 && !transformed && compat.integerPictureExtent && zw > 0 && zh > 0) {
            float width = (float)Math.floor(w*zw), height = (float)Math.floor(h*zh);
            canvas.translate((float)Math.floor(x)-(float)Math.floor(ax*width),
                             (float)Math.floor(y)-(float)Math.floor(ay*height));
            canvas.scale(width/w, height/h);
            // 3.271 samples the physical output even at logical zoom 100%.
            paint.setFilterBitmap(width*rasterScale!=w || height*rasterScale!=h);
        } else if (p.type <= 1 && !transformed && !compat.wolf3Format) {
            // WOLF 2.22/2.29 quantize BOTH edges in game pixels before scaling.
            float left = (float)Math.floor(x - ax*w*zw), top = (float)Math.floor(y - ay*h*zh);
            float right = (float)Math.floor(x + (1-ax)*w*zw), bottom = (float)Math.floor(y + (1-ay)*h*zh);
            if (effectZoom != 1) {
                // 290 Zoom on 2.22: each whole-pixel edge of the unzoomed picture moves toward the centre by a
                // truncated amount (cells 10-14, 62 of 64 frames; two zoomed anchor 4 frames off by 1).
                left = zoomEdge((float)Math.floor(baseX - ax*w*baseZw), p.pivot(true, frame), effectZoom) + p.shift(true, frame);
                top = zoomEdge((float)Math.floor(baseY - ay*h*baseZh), p.pivot(false, frame), effectZoom) + p.shift(false, frame);
                right = zoomEdge((float)Math.floor(baseX + (1-ax)*w*baseZw), p.pivot(true, frame), effectZoom) + p.shift(true, frame);
                bottom = zoomEdge((float)Math.floor(baseY + (1-ay)*h*baseZh), p.pivot(false, frame), effectZoom) + p.shift(false, frame);
            }
            canvas.translate(left, top);
            canvas.scale((right-left)/w, (bottom-top)/h);
            paint.setFilterBitmap(right-left != w || bottom-top != h);
            // At the centre of each destination pixel, Skia's 4-bit weights
            // are exact whenever 8 * source / destination is integral.
            fractionalWeights = right>left && bottom>top &&
                    ((8*w)%((right-left)*rasterScale)!=0 || (8*h)%((bottom-top)*rasterScale)!=0);
        } else {
            // On 3.691 the raster sample sits just inside the trailing pixel edge.
            float bias = p.type <= 1 && !transformed && compat.wolf3Format && !compat.legacyPictures
                    && (p.crisp || compat.imageScalingMethod != 1) ? -0.499f/rasterScale/outer : 0;
            if (p.type <= 1 && transformed && !compat.wolf3Format && ax == .5f && ay == .5f) {
                // visual_angles: WOLF 2 snaps the unscaled top-left before rotation.
                // Quarter turns use a separate path with an integer half-size.
                boolean axis = angle != 0 && angle % 900 == 0;
                // Snap in output pixels: at 320x240 an odd half-size already
                // lands on an integer pixel of the 640x480 raster.
                float cx = zw == 1 ? (float)Math.floor((x - w/2)*rasterScale)/rasterScale + w/2 : x;
                float cy = zh == 1 ? (float)Math.floor((y - h/2)*rasterScale)/rasterScale + h/2 : y;
                if (axis) {
                    // The parity correction is half an output pixel, independent of zoom.
                    cx -= (w/2 - (float)Math.floor(w/2))/rasterScale;
                    cy -= (h/2 - (float)Math.floor(h/2))/rasterScale;
                    // Direct3D includes the leading edge at exact pixel-centre ties.
                    if (Math.abs(w*zw*rasterScale)%2==1 || Math.abs(h*zh*rasterScale)%2==1 ||
                            w%2!=0 || h%2!=0) {
                        cx-=1f/(512*rasterScale); cy-=1f/(512*rasterScale);
                    }
                }
                if (angle == 0) {
                    cx -= 1f/(512*rasterScale);
                    cy -= 1f/(512*rasterScale);
                }
                pivotX=cx;
                pivotY=cy;
            } else if (p.type <= 1 && transformed && compat.wolf3Format && compat.smallScreen && rasterScale==1) {
                // 320x240 is rasterized at 2x. Sample the centre of the lower-right
                // device pixel of each 2x2 block in our logical-resolution buffer.
                float phase = .25f + (angle%900==0 && (zw!=1 || zh!=1) ? 1/512f : 0);
                pivotX=x-phase;
                pivotY=y-phase;
            } else {
                // At a half-pixel tie the transformed quad includes its leading edge.
                if (angle != 0 && compat.wolf3Format && rasterScale == 2 && angle%900 == 0
                        && (zw != 1 || zh != 1)) bias = -1f/(512*rasterScale);
                pivotX+=bias; pivotY+=bias;
            }
            canvas.translate(pivotX,pivotY);
            if (angle != 0) canvas.rotate(angle / 10f);
            // Rotated pictures are bilinear-filtered by 2.22 and 3.27 (Chamber), drawn nearest by 3.69 (same battery).
            if (transformed && p.type <= 1 && compat.legacyPictures) paint.setFilterBitmap(true);
            fractionalWeights = transformed && angle%1800==0 && zw!=0 && zh!=0 &&
                    (8%(zw*rasterScale)!=0 || 8%(zh*rasterScale)!=0);
            canvas.scale(zw, zh);
            if (p.type <= 1 && transformed && compat.wolf3Format)
                canvas.translate(-(float)Math.floor(ax*w), -(float)Math.floor(ay*h));
            else canvas.translate(-ax * w, -ay * h);
        }
        // Game.dat byte setting 18 selects point or linear sampling of scaled images.
        // The display filter applies later to the entire game surface.
        if (p.type <= 1 && !transformed) {
            if (p.crisp || compat.imageScalingMethod == 0) paint.setFilterBitmap(false);
            else if (compat.imageScalingMethod == 1 && compat.wolf3Format && !compat.integerPictureExtent)
                paint.setFilterBitmap(Math.abs(zw*rasterScale)!=1 || Math.abs(zh*rasterScale)!=1);
        }
        boolean subtract = p.blend == 2 && android.os.Build.VERSION.SDK_INT >= 29;
        if (subtract) invert(canvas, w, h);
        if (p.type == 2) {
            WolfText.Layout lines = layout(p);
            int visible = revealed(p, frame);
            Paint text = env.textPaint();
            ColorFilter previous = text.getColorFilter();
            text.setColorFilter(paint.getColorFilter());
            try { WolfText.draw(canvas, lines, visible, 0, 0, text, env.text(), alpha); }
            finally { text.setColorFilter(previous); }
        }
        else if (p.type >= 3) {
            // With the picture's paint: additive cursors and their 290 blink (My Cool Maid's save list) need it.
            // A negative size is the same window to the left of or above the point, not mirrored.
            if (b != null) ui.nineSlice(canvas, b, Math.min(0, w), Math.min(0, h), Math.abs(w), Math.abs(h), paint);
            else if (!p.masked || !p.source.startsWith("<LINE")) shape(canvas, p.source, w, h, alpha, zw, zh, pivotX - ax * w * zw, pivotY - ay * h * zh, ax, ay); // a masked line is not drawn (textshown)
        } else {
            int cw = b.getWidth() / p.divX, ch = b.getHeight() / p.divY, index = p.cell(frame);
            src.set((index % p.divX) * cw, (index / p.divX) * ch, (index % p.divX) * cw + cw, (index / p.divX) * ch + ch);
            dst.set(0, 0, w, h);
            // Before Android 10 the layer is first composited over white: multiplying by white changes nothing.
            Bitmap texture=p.blend == 3 && android.os.Build.VERSION.SDK_INT < 29 ? overWhite(p, b) : b;
            for (int pass=0; pass<(brighten ? 2 : 1); pass++) {
                if (pass == 1) {
                    ColorMatrix light = new ColorMatrix();
                    for (int k=0;k<3;k++) light.getArray()[6*k] = Math.max(0f, (rgb[k]-100)/100f);
                    paint.setColorFilter(SceneProbe.filter(light));
                    paint.setXfermode(SceneProbe.ADD);
                    paint.setAlpha(alpha);
                    texture = b;
                }
                boolean tie = angle%900==0 && compat.wolf3Format && !compat.legacyPictures && rasterScale==2
                        && (zw*2%1!=0 || zh*2%1!=0) && zw>0 && zh>0;
                // The CPU Skia bitmap fast path truncates bilinear weights. An
                // identity filter selects the same precision as tinted images,
                // without changing RGB or the sampling phase (visual_color_edges).
                // The integer fast path also truncates source-over fades.
                // At 2x, low precision also quantizes the colour before blending.
                boolean preciseFade = p.blend==0 && alpha<255 && (!compat.wolf3Format || rasterScale>1);
                if ((preciseFade || !compat.wolf3Format && fractionalWeights && paint.isFilterBitmap())
                        && paint.getColorFilter()==null
                        && !canvas.isHardwareAccelerated()) {
                    if (preciseFilter==null) preciseFilter=new ColorMatrixColorFilter(new ColorMatrix());
                    paint.setColorFilter(preciseFilter);
                }
                if (tie && w==cw && h==ch && w>0 && h>0 && !(subtract && transformed && angle==0)) {
                    BitmapShader shader=texture==p.image ? p.cellShader : null;
                    if (shader==null) {
                        shader=new BitmapShader(texture,Shader.TileMode.CLAMP,Shader.TileMode.CLAMP);
                        if (texture==p.image) p.cellShader=shader;
                    }
                    if (sampleMatrix==null) sampleMatrix=new Matrix();
                    Matrix sample=sampleMatrix;
                    // Even physical extents have a centred sample, independent of
                    // the half-pixel coverage shift. Keep Y just inside a texel
                    // when cancelling a rotation at large screen coordinates.
                    float tx=!transformed && w*zw%1==0 ? .499f/(2*zw) : 0;
                    float ty=!transformed && h*zh%1==0 ? .499f/(2*zh) : 0;
                    if (transformed && angle==0) ty=Math.ulp(y)/zh;
                    sample.setTranslate(-src.left+tx,-src.top+ty);
                    // The quad includes the leading edge. At a quarter turn the
                    // texture instead resolves exact texel boundaries inward.
                    if (angle!=0) {
                        float eps=1f/(512*rasterScale);
                        sample.postScale(1f+eps/w,1f+eps/h,(float)Math.floor(ax*w),(float)Math.floor(ay*h));
                        // Inverse quarter turn of the canvas coverage offset.
                        int quadrant=((int)(angle/900))&3;
                        sample.postTranslate((quadrant<2 ? eps : -eps)/zw,
                                (quadrant==1 || quadrant==2 ? -eps : eps)/zh);
                    }
                    shader.setLocalMatrix(sample);
                    paint.setShader(shader);
                    float edge=transformed && angle==0 ? -1f/512 : 0;
                    canvas.drawRect(edge,edge,w+edge,h+edge,paint);
                    paint.setShader(null);
                } else if (angle%900==0 || subtract || (rasterScale!=1 && compat.wolf3Format) || !drawRotatedCell(canvas,texture,pivotX,pivotY,
                        angle/10f,zw,zh,w,h,ax,ay)) canvas.drawBitmap(texture,src,dst,paint);
                if (subtract && pass == 0) invert(canvas, w, h);
            }
        }
        if (subtract && p.type >= 2) invert(canvas, w, h);
        canvas.restore();
    }

    private ColorMatrixColorFilter preciseFilter;
    private Matrix sampleMatrix;
    private Path coverage;
    private Matrix local, inverse;
    private final float[] cornersXY=new float[8];

    // Skia rounds sloped edges before scan conversion. On small rotated cells that
    // can drop an entire extremal pixel. Intersect the quad at raster pixel
    // centres instead, then let Canvas sample the original texture normally.
    private boolean drawRotatedCell(Canvas c, Bitmap bitmap, float x, float y, float degrees,
            float sx, float sy, float w, float h, float ax, float ay) {
        if (w!=src.width() || h!=src.height() || sx==0 || sy==0 || (Math.abs(w*sx)+Math.abs(h*sy))*rasterScale>256)
            return false;
        if (coverage==null) { coverage=new Path(); local=new Matrix(); inverse=new Matrix(); }
        local.setTranslate(compat.wolf3Format ? -(float)Math.floor(ax*w) : -ax*w,
                           compat.wolf3Format ? -(float)Math.floor(ay*h) : -ay*h);
        local.postScale(sx,sy);
        local.postRotate(degrees);
        local.postTranslate(x,y);
        if (rasterScale!=1) local.postScale(rasterScale,rasterScale);
        if (!local.invert(inverse)) return false;
        float[] q=cornersXY;
        q[0]=q[1]=q[3]=q[6]=0; q[2]=q[4]=w; q[5]=q[7]=h;
        local.mapPoints(q);
        float top=Math.min(Math.min(q[1],q[3]),Math.min(q[5],q[7]));
        float bottom=Math.max(Math.max(q[1],q[3]),Math.max(q[5],q[7]));
        coverage.rewind();
        int first=(int)Math.ceil(top-.5f), rows=(int)Math.ceil(bottom-.5f)-first;
        int run=first;
        float previousLeft=0, previousRight=0;
        for (int i=0;i<rows;i++) {
            int row=first+i;
            float sample=row+.5f, left=Float.POSITIVE_INFINITY, right=Float.NEGATIVE_INFINITY;
            for (int j=0;j<8;j+=2) {
                int k=(j+2)%8;
                if ((q[j+1]<=sample)==(q[k+1]<=sample)) continue;
                float edge=q[j]+(sample-q[j+1])*(q[k]-q[j])/(q[k+1]-q[j+1]);
                left=Math.min(left,edge); right=Math.max(right,edge);
            }
            float start=(float)Math.ceil(left-.5f), end=(float)Math.ceil(right-.5f);
            if (start==previousLeft && end==previousRight) continue;
            if (previousLeft<previousRight)
                coverage.addRect(previousLeft,run,previousRight,row,Path.Direction.CW);
            run=row;
            previousLeft=start;
            previousRight=end;
        }
        if (previousLeft<previousRight)
            coverage.addRect(previousLeft,run,previousRight,first+rows,Path.Direction.CW);
        coverage.transform(inverse);
        BitmapShader shader=new BitmapShader(bitmap,Shader.TileMode.CLAMP,Shader.TileMode.CLAMP);
        local.setTranslate(-src.left,-src.top);
        shader.setLocalMatrix(local);
        paint.setShader(shader);
        try { c.drawPath(coverage,paint); } finally { paint.setShader(null); }
        return true;
    }

    private static final int MESH = 32;
    private final float[] meshVerts = new float[(MESH + 1) * (MESH + 1) * 2], meshTexs = new float[(MESH + 1) * (MESH + 1) * 2];
    private static final short[] MESH_INDEX = new short[MESH * MESH * 6];
    static {
        int i = 0;
        for (int r = 0; r < MESH; r++) for (int q = 0; q < MESH; q++) {
            short a = (short)(r * (MESH + 1) + q), b = (short)(a + 1), d = (short)(a + MESH + 1), e = (short)(d + 1);
            MESH_INDEX[i++] = a; MESH_INDEX[i++] = b; MESH_INDEX[i++] = e;
            MESH_INDEX[i++] = a; MESH_INDEX[i++] = e; MESH_INDEX[i++] = d;
        }
    }

    /**
     * Free deform as measured on 3.717 (141 pixels of a gradient texture): the image is mapped
     * BILINEARLY onto the four corners (not a perspective, not two triangles) and sampled with bilinear filtering;
     * 83% of the pixels match exactly, the rest by 1. Anchor, zoom and angle are ignored (fd_anchor, fd_zoomangle).
     * A 32x32 mesh stays within 0.01 texel of the bilinear map for a 64-texel side.
     * The effects of 290 do move it (3.69 00980af0 and still, page 18): the corners turn about their mean
     * and are then scaled from it, truncated each time, and 290 Zoom, both shifts and the shake come last.
     */
    private int[] effectCorners(Pic p, long frame, int[] shake) {
        int[] k = new int[8];
        for (int i = 0; i < 8; i++) k[i] = p.corner(i, frame + FrameStep.step);
        int cx = (k[0] + k[2] + k[4] + k[6]) / 4, cy = (k[1] + k[3] + k[5] + k[7]) / 4;
        double turn = Math.toRadians((int) p.angle(frame) / 10.0), sin = Math.sin(turn), cos = Math.cos(turn);
        double sx = p.scale(true, frame + FrameStep.step) / 100, sy = p.scale(false, frame + FrameStep.step) / 100;
        float zoom = p.effectZoom(frame);
        int px = p.pivot(true, frame), py = p.pivot(false, frame);
        int dx = shake[0] + (int) p.shift(true, frame) + (int) p.inner(true, frame), dy = shake[1] + (int) p.shift(false, frame) + (int) p.inner(false, frame);
        for (int i = 0; i < 8; i += 2) {
            int x = k[i], y = k[i + 1];
            if (sin != 0 || cos != 1) { double ox = x - cx, oy = y - cy; x = (int) (ox * cos - oy * sin + cx); y = (int) (ox * sin + oy * cos + cy); }
            x = (int) ((x - cx) * sx + cx); y = (int) ((y - cy) * sy + cy);
            k[i] = (int) ((x - px) * zoom + px) + dx; k[i + 1] = (int) ((y - py) * zoom + py) + dy;
        }
        return k;
    }

    private void drawDeformed(Canvas canvas, Pic p, Bitmap b, long frame, int[] shake, int alpha) {
        int[] k = effectCorners(p, frame, shake);
        int cw = b.getWidth() / p.divX, ch = b.getHeight() / p.divY, index = p.cell(frame);
        float sx = (index % p.divX) * cw, sy = (index / p.divX) * ch;
        int v = 0;
        for (int r = 0; r <= MESH; r++) for (int q = 0; q <= MESH; q++) {
            float u = q / (float) MESH, t = r / (float) MESH;
            float w0 = (1 - u) * (1 - t), w1 = u * (1 - t), w2 = (1 - u) * t, w3 = u * t;
            meshVerts[v] = w0 * k[0] + w1 * k[2] + w2 * k[4] + w3 * k[6];
            meshVerts[v + 1] = w0 * k[1] + w1 * k[3] + w2 * k[5] + w3 * k[7];
            meshTexs[v] = sx + u * cw;
            meshTexs[v + 1] = sy + t * ch;
            v += 2;
        }
        // The opacity, the colour and the mode go on a layer: not every Android applies them to a mesh.
        int layer = 0;
        if (alpha < 255 || paint.getColorFilter() != null || p.blend != 0) {
            float l = Math.min(Math.min(k[0], k[2]), Math.min(k[4], k[6])), r = Math.max(Math.max(k[0], k[2]), Math.max(k[4], k[6]));
            float t = Math.min(Math.min(k[1], k[3]), Math.min(k[5], k[7])), o = Math.max(Math.max(k[1], k[3]), Math.max(k[5], k[7]));
            layer = canvas.saveLayer(l - 1, t - 1, r + 1, o + 1, paint);
            paint.reset(); paint.setAntiAlias(false);
        }
        paint.setShader(new BitmapShader(b, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP));
        paint.setFilterBitmap(true);
        canvas.drawVertices(Canvas.VertexMode.TRIANGLES, meshVerts.length, meshVerts, 0, meshTexs, 0, null, 0, MESH_INDEX, 0, MESH_INDEX.length, paint);
        paint.setShader(null);
        if (layer > 0) canvas.restoreToCount(layer);
    }

    private final Paint inverter = new Paint();

    /** Inverts the screen under the picture's area (white with DIFFERENCE: 1 - D); twice is the identity. */
    void invert(Canvas canvas, float w, float h) {
        if (android.os.Build.VERSION.SDK_INT < 29) return;
        inverter.setColor(Color.WHITE);
        inverter.setAntiAlias(false);
        inverter.setBlendMode(BlendMode.DIFFERENCE);
        canvas.drawRect(0, 0, w, h, inverter);
    }

    /**
     * Simple-window shapes from the manual: <SQUARE>, <LINE>, <LINE-n>, <CIRCLE>, <TRI-...>, <GRADX/Y-rgb-rgb>, with FRAME.
     * The player draws them on its own surface without smoothing: a line of n pixels of that surface (640x480 for a
     * 320x240 game) between the centres of its two corner pixels, a thin one of about 1.4 (lines, triangles).
     */
    private void shape(Canvas c, String spec, float w, float h, int alpha, float zw, float zh, float left, float top, float ax, float ay) {
        Paint p = new Paint(paint);
        p.setColor(Color.argb(alpha, 255, 255, 255));
        p.setAntiAlias(false);
        boolean frame = spec.contains("FRAME");
        float unit = compat.smallScreen ? 2 : 1, W = w * zw * unit, H = h * zh * unit;
        boolean line = spec.startsWith("<LINE"); // one without height or width is drawn too
        if (zw == 0 || zh == 0 || !line && (W == 0 || H == 0)) return;
        {
            c.scale(1 / (zw * unit), 1 / (zh * unit));
            // Both corners on whole pixels, rounded down: those of the game up to 3.4x, those of the surface since then.
            float step = compat.legacyPictures ? unit : 1, x0 = left * unit + 1e-3f, y0 = top * unit + 1e-3f;
            float fx = (float) Math.floor(x0 / step) * step, fy = (float) Math.floor(y0 / step) * step;
            c.translate(fx - x0 + 1e-3f, fy - y0 + 1e-3f);
            W = (float) Math.floor((x0 + W) / step) * step - fx; H = (float) Math.floor((y0 + H) / step) * step - fy;
            if (!line && (W == 0 || H == 0)) return;
            float fullW = W, fullH = H;
            // The far corner is the last pixel; on the doubled surface of 3.50 and later, from the top left, one more (shapes, shapes640).
            boolean extra = compat.smallScreen && !compat.legacyPictures;
            if (W != 0 && (!extra || ax > 0)) W--; if (H != 0 && (!extra || ay > 0)) H--;
            if (spec.startsWith("<GRAD") || spec.startsWith("<SQUARE>") && !frame) {
                float r = fullW < 0 ? 0 : W + 1, b = fullH < 0 ? 0 : H + 1, l = fullW < 0 ? W + 1 : 0, o = fullH < 0 ? H + 1 : 0;
                if (spec.startsWith("<GRAD")) gradient(c, spec, l, o, r, b, alpha, p); else c.drawRect(l, o, r, b, p);
                return;
            }
            Path t = new Path();
            if (spec.equals("<LINE>") && (fullW == 0 && (!extra || ax > 0) || fullH == 0 && (!extra || ay > 0))) {
                c.drawRect(Math.min(0, W), Math.min(0, H), Math.max(0, W) + 1, Math.max(0, H) + 1, p); return; // a level line is one pixel thick
            }
            if (spec.startsWith("<SQUARE>")) {
                float r = Math.max(0, W) + 1, l = Math.min(0, W), b = Math.max(0, H) + 1, o = Math.min(0, H);
                t.addRect(l, o, r, o + 1, Path.Direction.CW); t.addRect(l, b - 1, r, b, Path.Direction.CW);
                t.addRect(l, o + 1, l + 1, b - 1, Path.Direction.CW); t.addRect(r - 1, o + 1, r, b - 1, Path.Direction.CW);
            }
            else if (spec.startsWith("<LINE")) {
                int thick = 1, end = spec.indexOf('>');
                if (spec.startsWith("<LINE-") && end > 6) try { thick = Math.max(1, Integer.parseInt(spec.substring(6, end).trim())); } catch (NumberFormatException ignored) { }
                if (thick == 1) stroke(t, .5f, .5f, W + 1.5f, H + 1.5f, THIN); else stroke(t, 0, 0, W + 1, H + 1, thick);
            }
            else if (spec.startsWith("<CIRCLE>")) circle(t, 2 * (float) Math.floor(Math.abs(fullW) / 2), 2 * (float) Math.floor(Math.abs(fullH) / 2), Math.min(0, fullW), Math.min(0, fullH), frame);
            else if (spec.startsWith("<TRI-")) {
                float r = W + 1, b = H + 1, mx = (float) Math.floor(r / 2), my = (float) Math.floor(b / 2);
                float[] v = spec.startsWith("<TRI-UP") ? new float[]{mx, 0, r, b, 0, b} : spec.startsWith("<TRI-DOWN") ? new float[]{0, 0, r, 0, mx, b}
                    : spec.startsWith("<TRI-LEFT") ? new float[]{0, my, r, 0, r, b} : new float[]{0, 0, r, my, 0, b};
                if (frame) for (int k = 0; k < 6; k += 2) stroke(t, v[k], v[k + 1], v[(k + 2) % 6], v[(k + 3) % 6], THIN);
                else { t.moveTo(v[0], v[1]); t.lineTo(v[2], v[3]); t.lineTo(v[4], v[5]); t.close(); }
            } else { env.approximate(150, "Forma especial " + spec); return; }
            t.setFillType(Path.FillType.WINDING);
            c.drawPath(t, p);
        }
    }
    private static final float THIN = 1.375f;

    /** The rectangle of a line of that thickness, always wound the same way so that joined ones do not cancel. */
    private static void stroke(Path t, float x0, float y0, float x1, float y1, float thick) {
        double dx = x1 - x0, dy = y1 - y0, n = Math.hypot(dx, dy);
        if (n == 0) return;
        float ox = (float) (-dy / n * thick / 2), oy = (float) (dx / n * thick / 2);
        t.moveTo(x0 - ox, y0 - oy); t.lineTo(x1 - ox, y1 - oy); t.lineTo(x1 + ox, y1 + oy); t.lineTo(x0 + ox, y0 + oy); t.close();
    }

    /** Whole rows of pixels; the outline is, on each row, what the row further out does not cover. */
    private static void circle(Path t, float w, float h, float left, float top, boolean frame) {
        int rows = (int) h + 1, before = -1;
        float cx = left + (int) (w / 2), a = w / 2 + .4f, b = h / 2 + .35f; // at most a pixel off on some rows
        for (int k = 0; k <= rows / 2; k++) {
            float dy = h / 2 - k;
            int half = (int) Math.floor(a * Math.sqrt(Math.max(0, 1 - dy * dy / (b * b))));
            for (int side = 0; side < (k * 2 == rows - 1 ? 1 : 2); side++) {
                float y = top + (side == 0 ? k : rows - 1 - k);
                if (side == 1 && rows - 1 - k <= k) break;
                int from = !frame ? 0 : Math.min(half, before + 1);
                if (from == 0) t.addRect(cx - half, y, cx + half + 1, y + 1, Path.Direction.CW);
                else { t.addRect(cx - half, y, cx - from + 1, y + 1, Path.Direction.CW); t.addRect(cx + from, y, cx + half + 1, y + 1, Path.Direction.CW); }
            }
            before = half;
        }
    }

    private void gradient(Canvas c, String spec, float l, float o, float w, float h, int alpha, Paint p) {
        if (spec.startsWith("<GRADX-") || spec.startsWith("<GRADY-")) {
            String[] parts = spec.substring(7).replace(">", "").split("-");
            if (parts.length >= 2) {
                int c0 = rgb(parts[0], alpha), c1 = rgb(parts[1], alpha);
                p.setShader(spec.startsWith("<GRADX") ? new LinearGradient(l, 0, w, 0, c0, c1, Shader.TileMode.CLAMP) : new LinearGradient(0, o, 0, h, c0, c1, Shader.TileMode.CLAMP));
                c.drawRect(l, o, w, h, p);
            }
        } else env.approximate(150, "Forma especial " + spec);
    }

    static int shapeLevel(char digit) { int d = Math.max(0, digit - '0'); return Math.min(255, d * 29); }

    private static int rgb(String digits, int alpha) {
        if (digits.length() < 3) return Color.argb(alpha, 255, 255, 255);
        // Each digit is digit * 29, capped at 255 (2.22 FUN_00488310: "d * 0x1d < 0x100 ? d * 0x1d : 0xff"), so 5 -> 145, 9 -> 255.
        int r = shapeLevel(digits.charAt(0)), g = shapeLevel(digits.charAt(1)), b = shapeLevel(digits.charAt(2));
        return Color.argb(alpha, r, g, b);
    }
}
