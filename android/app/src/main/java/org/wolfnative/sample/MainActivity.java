package org.wolfnative.sample;

import android.app.Activity;
import android.app.AlertDialog;
import android.graphics.*;
import android.media.MediaPlayer;
import android.os.Build;
import android.os.Bundle;
import android.os.SystemClock;
import android.util.Log;
import android.view.*;
import android.widget.EditText;
import org.json.*;
import java.io.*;
import java.util.*;

/**
 * Native WOLF RPG player. Game data comes from converted JSON plus the original Data folder;
 * no game-specific logic lives here. Unknown commands stop with a diagnostic.
 */
public class MainActivity extends Activity implements Interpreter.Host, Memory.Live, TouchPad.Listener {
    private static String T(String es, String en) { return AppLanguage.tr(es, en); }
    @Override protected void attachBaseContext(android.content.Context base) {
        super.attachBaseContext(org.wolfnative.sample.AppLanguage.wrap(base));
    }

    static final String TAG = "WolfNative";
    /**
     * Commands per frame shared by every running event, as Game.exe counts them: 500000 in WOLF 2 (2.22 dispatcher
     * FUN_00450460 "499999 < counter", reset each frame by FUN_0044b650), 5000000 in WOLF 3 (3.69 FUN_009e6e60).
     * A 50000-iteration loop finishes inside one frame in Misao/Yukino.
     */
    int frameCommands;
    int commandBudget() { return "wolf3".equals(config.optString("formatFamily")) ? 5000000 : 500000; }
    /** Milliseconds per tile for move speeds 0..6 (3 = standard). */
    static final int[] SPEED_MS = {512, 384, 256, 192, 128, 96, 64};
    /** Milliseconds per animation pattern for frequencies 0..5 (3 = medium). */
    static final int HERO_SPEED = 3;
    static final long NO_CHIP = 4294967295L;

    // Static game data
    JSONArray maps, tilesets, systemTypes, commonEvents;
    // Triggers are fixed for the loaded project. Conditions are still sampled every frame.
    final JSONArray autorunEvents = new JSONArray(), parallelEvents = new JSONArray();
    JSONObject config, profile;
    final HashMap<Integer, JSONObject> commonById = new HashMap<>();
    final HashMap<String, Integer> commonByName = new HashMap<>();
    String userDb, changeableDb, systemDb;
    int TS = 16, SW = 320, SH = 240;
    String heroGraphic = "", baseHeroGraphic = "";
    /** Party members 2-6 (member 1 is the hero, heroGraphic); kept in order by 270, not drawn yet. */
    final ArrayList<String> followers = new ArrayList<>();

    // Runtime state
    Memory memory;
    JSONObject map;
    int mapId, mapW, mapH, layers;
    /** The map wraps on that axis (SysDB type 0, field 3;). */
    boolean loopX, loopY;
    int[] tileData, tileFlags, tileTags;
    MapChips chips;
    WolfCompatibility compatibility;
    int tileBase = 32;
    final Actor hero = new Actor(-2);
    final LinkedHashMap<Integer, Actor> actors = new LinkedHashMap<>();
    private final ArrayDeque<Actor> confirmedEvents = new ArrayDeque<>();
    Interpreter main;
    int mainCommon = -1, mainAutorun = -1;
    final LinkedHashMap<Integer, Interpreter> parallelMap = new LinkedHashMap<>(), parallelCommon = new LinkedHashMap<>();
    final HashSet<Integer> haltedMap = new HashSet<>(), haltedCommon = new HashSet<>();
    int reservedCommon = -1; // single slot: multiple 211 overwrite (2.22/3.69; m211)
    final Pictures pics = new Pictures(new Pictures.Env() {
        public int pictureCameraX() { return drawCameraX(); }
        public int pictureCameraY() { return drawCameraY(); }
        public Bitmap bitmap(String name) { return MainActivity.this.bitmap(name); }
        public Movie movie(String name) { return movies.open(name); }
        public void approximate(int code, String reason) { MainActivity.this.approximate(code, reason); }
        public WolfText.Env text() { return textEnv; }
        public Paint textPaint() { return ui.paint; }
        public int baseFont() { int f = memory.get(9000008, eventCtx(-1)); return f > 0 ? f : ui.font; }
        public float textPadding() { return letterPadding(); }
        public int lineSpacing() { return config.optInt("lineSpacing", 3); }
        public int textSpeed() { return memory.get(9000011, eventCtx(-1)); }
        public void textSound(String file) { playEffect(file, 100, 1); }
        public boolean crisp() { return compatibility.wolf3Format && memory.get(9000123, eventCtx(-1)) == 1; }
        public void capture(boolean map) {
            Bitmap b = game == null || MainActivity.this.map == null ? null : game.captureSurface(map);
            if (map) pics.mapShot = b; else pics.screenShot = b;
            pics.shotTaken(map);
        }
        public int[] mouse() { return input.mouseSeen ? new int[]{input.mouseX, input.mouseY} : null; }
        public float[] feet(int id, boolean ground) { return game == null ? null : game.feet(id, ground); }
        public int screenWidth() { return SW; }
        public int screenHeight() { return SH; }
    });
    final Movies movies = new Movies(this);
    final LinkedHashMap<String, Integer> issues = new LinkedHashMap<>();
    long frameCount;
    final ScreenTone screenTone = new ScreenTone();
    float zoomFrom = 1, zoomTo = 1, zoomCx, zoomCy;
    long zoomStart, zoomEnd;
    /** 280: vertical (type 0) and horizontal (type 1) shakes run independently. */
    final WolfEffects.Shake shakeX = new WolfEffects.Shake(), shakeY = new WolfEffects.Shake();

    // Messages and choices drawn with the engine skin
    final WolfUi ui = new WolfUi();
    List<String> message;
    Interpreter messageOwner;
    String[] choiceItems;
    int choiceIndex;
    boolean choiceCancel;
    Interpreter choiceOwner;

    // Platform
    GameView game;
    TouchPad pad;
    boolean uiBlocked, paused, destroyed;
    boolean held;
    /** Wolfrium's own screens (HTML/CSS, engine-assets/ui). */
    WebSheet sheet;
    /** Player settings (SharedPreferences "display"): speed 1/2/4, scale fit/integer/stretch, smooth filter, vibration. */
    android.content.SharedPreferences display;
    int speed = 1;
    int heldX, heldY, confirmLatch, cancelLatch, hardwareHeld, okHeldFrames;
    final Input input = new Input();
    long animationClock, traceAt, traceFrame;
    long logicNs, drawNs, mapNs, draws, commands;
    final FrameClock clock = new FrameClock();
    MediaPlayer music, ambience;
    /** Tracks being replaced or stopped, kept until their fade ends (140 "Fade Time"; see AudioFade). */
    MediaPlayer musicOld, ambienceOld;
    final AudioFade musicFade = new AudioFade(); AudioFade ambienceFade = new AudioFade();
    String musicFile = "", ambienceFile = "";
    /** Database entry playing; -1 when nothing plays or the track was started by its file name. */
    int ambienceNumber = -1;
    int musicNumber = -1;
    float musicPitch = 1, ambiencePitch = 1;
    /** Loop point asked for (saved with the game) and the one in use (140; see AudioLoop). */
    int musicLoopAsked, ambienceLoopAsked;
    AudioLoop musicLoop = AudioLoop.WHOLE, ambienceLoop = AudioLoop.WHOLE;
    /** Up to 2.27 after INITIALIZE: the number stays and asking for that database entry again does nothing. */
    boolean musicCut, ambienceCut;
    /** Balance of the tracks, -255 left to 255 right (140 a[7]). */
    int musicPan, musicOldPan, ambiencePan, ambienceOldPan;
    /** Sys94, 97 and 98 of the channel in the ambience fields. */
    int[] ambienceTold = {0, 0, 100};
    /** The ambience fields hold this BGS channel; between commands it is channel 0. The others that were used wait here. */
    int backChannel;
    final java.util.TreeMap<Integer, BackSound> backChannels = new java.util.TreeMap<>();
    /** Tracks above volume 100. */
    private final java.util.IdentityHashMap<MediaPlayer, android.media.audiofx.LoudnessEnhancer> louder = new java.util.IdentityHashMap<>();
    SoundEffects sounds;
    /** Effects used so far: name in the game and its file. */
    final HashMap<String, String> soundFiles = new HashMap<>();
    final AudioScheduler audioScheduler = new AudioScheduler();
    /**
     * Decoded images, bounded to half the heap: large games ship thousands of full-screen pictures, and a composite CG
     * shows many full-screen layers at once (Yukino: up to 26 layers of 1280x960, 4.9 MB each), which must not evict
     * one another every frame.
     */
    final android.util.LruCache<String, Bitmap> images = new android.util.LruCache<String, Bitmap>((int) Math.min(Integer.MAX_VALUE, Runtime.getRuntime().maxMemory() / 2)) {
        @Override protected int sizeOf(String key, Bitmap value) { return value.getByteCount(); }
    };
    final HashMap<String, String> assetPaths = new HashMap<>();
    /**
     * Game imported by Wolfrium ("gameDir" extra): Data/ holds the game files and json/ the converter output (with
     * json/fonts). Null: a per-game development APK, which packages both as assets.
     */
    File gameDir;
    final android.os.Handler handler = new android.os.Handler(android.os.Looper.getMainLooper());

    static final class Actor extends SpriteLayout.ActorSettings {
        final int id;
        JSONObject event, page;
        /** Precise position (0.5 tile units). */
        int x, y, routeIndex, forcedIndex, forcedFlags, stepTime = 192;
        /** The current step comes from a custom route that does not skip impossible moves (route flag 2 off). */
        boolean firmStep;
        float oldX, oldY;
        boolean full;
        long movedAt, nextRoute, turn; // turn: how many times it has been updated; its route waits count them
        /** Position in movement units (MoveUnits); idle: frames standing since the last step. */
        int ux, uy, idle;
        /** Where the turn before painted it, in pixels, and that turn: for "Unlock FPS" (Between). */
        float wasX, wasY;
        long wasAt = Long.MIN_VALUE;
        boolean routeStopped, erased, startRequested;
        /** Direction of the last step (2.22 +0x118) and the slide flag of routes 17/18 with 8 directions (+0xbb). */
        int lastMove; boolean slide;
        final SpriteLayout.Walk walk = new SpriteLayout.Walk();
        final MoveUnits.Jump jump = new MoveUnits.Jump();
        int elevation(int tile) { return height + jump.lift(tile); }
        /** Direction to go back to when the event it was spoken to for ends (2.22 +0x74, 0 = stay) and whether it turned (+0xb0). */
        int spokenFrom; boolean spoken;
        /** Direction of the last page shown (2.22 +0x4e). */
        int pageDirection;
        void resetMotion() { walk.reset(); jump.reset(); pixelAdjustX = pixelAdjustY = 0; }
        JSONArray forced;
        /** Context of the command that issued {@link #forced}: its variable arguments are read there (CSelf of a common). */
        Memory.Ctx forcedCtx;
        /** The way it is following by itself (route 59 to 61). */
        WalkPlan walkPlan;
        /** Changes made by route commands (route.ksy 0x1e-0x3a), cleared when the page changes. */
        int pattern = -1, height;
        /** 290 on a character: a cell of its own counted from the row's first one (type 5, 0 none), walking without moving (type 8), and
         *  sheets over (slot above 0) or under it (type 51). */
        int fixedPattern; boolean steps, masked;
        TreeMap<Integer, String> layers;
        void layer(int slot, String file) {
            if (file.isEmpty()) { if (layers != null) layers.remove(slot); return; }
            if (layers == null) layers = new TreeMap<>();
            layers.put(slot, file);
        }
        int variableShadow = -1, pixelAdjustX, pixelAdjustY;
        int shakeX, shakeY, shakeDuration, shakeTimes;
        long shakeStart;
        int[] flashRgb = {0, 0, 0}, blinkRgb = {0, 0, 0};
        int flashDuration, blinkKind, blinkInterval;
        long flashStart, blinkStart;
        String graphic;
        /** 173 fade: frames left / total (-1 none) and the opacity it started from. */
        int fadeLeft, fadeTotal = -1, fadeBase;
        /** Order among the characters of the frame being drawn (drawMap). */
        double drawOrder;
        /** Created by <<MAKE_EVENT_X>>: not in the map file, gone when the hero leaves it. */
        boolean made;
        Actor(int id) { this.id = id; }
        /** Behavior options (route.ksy behavior_options): 1 idle anim, 2 move anim, 4 fixed dir, 8 slip, 16 above, 32 square. */
        int flags() { return flags(page == null ? (id == -2 ? 2 : id <= -3 && id >= -7 ? 8 : 0) : page.optInt("flags")); } // a follower goes through everything (charsfwall)
        int pageFrame = 1;
        void facePage(JSONObject p, boolean always) {
            int d = p.optInt("direction", 2), f = p.optInt("frame", 1);
            if (always || d != pageDirection) direction = pageDirection = d;
            if (always || f != pageFrame) { pageFrame = f; walk.show(f & 0xff); }
        }
        /** The height of 201 stays; without a new page the speed and frequencies do too (events 13 and 29). */
        void changePage(JSONObject p, boolean wolf3) {
            variableShadow = -1; fixedPattern = 0; steps = false; layers = null;
            int shown = walk.shown();
            JSONArray old = page == null || p != null ? null : page.optJSONArray("movement");
            page = p; routeIndex = 0; routeStopped = false;
            walk.reset(); flagMask = flagBits = 0; pattern = -1; graphic = null;
            if (p == null) {
                if (old != null && animFrequency < 0) animFrequency = old.optInt(0, 3);
                if (old != null && speed < 0) speed = old.optInt(1, 3);
                if (old != null && moveFrequency < 0) moveFrequency = old.optInt(2, 3);
                return;
            }
            speed = moveFrequency = animFrequency = -1;
            walk.show(shown); facePage(p, wolf3); opacity = p.optInt("opacity", 255);
        }
        void resetRouteState() { walk.reset(); flagMask = flagBits = height = 0; pattern = moveFrequency = animFrequency = -1; graphic = null; }
    }


    final android.view.Choreographer.FrameCallback tick = new android.view.Choreographer.FrameCallback() {
        public void doFrame(long frameTimeNanos) {
        if (paused || destroyed || game == null) return;
        // Nothing moves behind the options and the cheat editor: no more frames are asked for until they close (hold).
        if (held) { clock.reset(); speedLog.reset(); fpsSince = 0; movies.pause(); return; }
        long now = SystemClock.uptimeMillis();
        if (now < haltUntil) { clock.reset(); speedLog.reset(); android.view.Choreographer.getInstance().postFrameCallback(this); return; }
        animationClock = now;
        movies.tick(frameTimeNanos, speed);
        int frames = clock.advance(frameTimeNanos, speed);
        long beforeLogic = System.nanoTime();
        game.knownMap = 0;
        for (int i = 0; i < frames; i++) {
            // Catch-up and fast-forward frames stop after 50 ms: a heavy scene at x2–x4 otherwise kept the main
            // thread busy for seconds and Android closed the app ("not responding"). The game slows down instead.
            if (i > 0 && System.nanoTime() - beforeLogic > 50_000_000L) break;
            if (i + 1 < frames) pics.skipTextPass(frameCount + FrameStep.step);
            if (between) remember();
            logicFrame();
            commands += frameCommands;
        }
        long logic = System.nanoTime() - beforeLogic;
        logicNs += logic; speedLog.logic(logic);
        // Debug builds always keep the 1 s state snapshot (cheap) so problems seen in play can be inspected over ADB.
        if (((getApplicationInfo().flags & android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) != 0 || getIntent().getBooleanExtra("trace", false)) && now - traceAt >= 1000) writeTrace(now);
        // At 90/120 Hz some display callbacks have no new 60 Hz game state.
        // Touch and resize can still invalidate the view independently.
        // A frame that would look like the one on screen is not painted (battery): see GameView.unchanged.
        if (frames > 0) speedLog.frame(now, mapId);
        if (between) {
            if (frames > 0) stirred = stirred();
            game.behind = stirred ? clock.behind() : 0;
            if (stirred) game.invalidate(); else if (frames > 0) game.present();
        } else if (frames > 0) game.present();
        if ((frames > 0 || between) && fpsView != null) countFps(now);
        if (now - screenRateAt >= 1000) { screenRateAt = now; between = unlocked && fasterScreen(); if (!between) game.behind = 0; }
        if (!paused && !destroyed) android.view.Choreographer.getInstance().postFrameCallback(this);
    }};

    // ---- "Unlock FPS" (options): see Between
    private boolean unlocked, between, stirred;
    private long screenRateAt;
    private int wasMap = -1;
    private float camWasX, camWasY;

    /** Reads the setting and asks the screen for its fastest mode, or leaves that to Android again. */
    void unlockFps() {
        unlocked = display.getBoolean("unlock", false);
        between = false; screenRateAt = 0;
        if (game != null) game.behind = 0;
        if (Build.VERSION.SDK_INT < 23) return;
        android.view.Display screen = getWindowManager().getDefaultDisplay();
        android.view.Display.Mode now = screen.getMode(), best = now;
        for (android.view.Display.Mode m : screen.getSupportedModes())
            if (m.getPhysicalWidth() == now.getPhysicalWidth() && m.getPhysicalHeight() == now.getPhysicalHeight() && m.getRefreshRate() > best.getRefreshRate()) best = m;
        android.view.WindowManager.LayoutParams window = getWindow().getAttributes();
        int wanted = unlocked ? best.getModeId() : 0;
        if (window.preferredDisplayModeId == wanted) return;
        window.preferredDisplayModeId = wanted;
        getWindow().setAttributes(window);
    }
    /** Whether the screen shows more frames than the game has turns, at the speed in use. */
    private boolean fasterScreen() { return getWindowManager().getDefaultDisplay().getRefreshRate() > FrameStep.rate * speed * 1.1f; }

    /** Before a turn: where the camera, the characters and the pictures are. */
    void remember() {
        if (map == null) return;
        wasMap = mapId; camWasX = drawCameraX(); camWasY = drawCameraY();
        rememberActor(hero);
        for (Actor a : party) rememberActor(a);
        for (Actor a : actors.values()) rememberActor(a);
        pics.remember(frameCount);
    }
    private void rememberActor(Actor a) { if (a != null) { a.wasX = SpriteLayout.snap(tileX(a) * TS); a.wasY = SpriteLayout.snap(tileY(a) * TS); a.wasAt = frameCount; } }
    private static float around(float d, boolean loop, float size) { return loop ? d - size * Math.round(d / size) : d; }
    int actorBack(Actor a, boolean wide, float behind) {
        if (behind <= 0 || wasMap != mapId || a.wasAt != frameCount - FrameStep.step) return 0;
        float now = SpriteLayout.snap((wide ? tileX(a) : tileY(a)) * TS);
        return Between.pixels(around(now - (wide ? a.wasX : a.wasY), wide ? loopX : loopY, (wide ? mapW : mapH) * TS), 0, behind, TS);
    }
    int cameraBack(boolean wide, float behind) {
        if (behind <= 0 || wasMap != mapId) return 0;
        return Between.pixels(around(wide ? drawCameraX() - camWasX : drawCameraY() - camWasY, wide ? loopX : loopY, (wide ? mapW : mapH) * TS), 0, behind, TS);
    }
    /** Whether something is on its way since the turn before. */
    boolean stirred() {
        if (map == null || transition.frozen && !transition.running) return false;
        if (cameraBack(true, 1) != 0 || cameraBack(false, 1) != 0 || moved(hero)) return true;
        for (Actor a : party) if (moved(a)) return true;
        for (Actor a : actors.values()) if (moved(a)) return true;
        return pics.stirred(frameCount);
    }
    private boolean moved(Actor a) { return a != null && (actorBack(a, true, 1) != 0 || actorBack(a, false, 1) != 0); }

    /** "Show FPS" (options): new game frames that reached the screen's loop in the last second; 60 is a smooth game at any speed. */
    private android.widget.FrameLayout stage; private android.widget.TextView fpsView;
    private final FpsLog speedLog = new FpsLog(); // for the error log, counter on screen or not
    private long fpsSince;
    private int fpsFrames;

    /** Puts the counter on the screen or takes it away. It is a view of its own: the game's painting and captures do not include it. */
    void showFps() {
        if (stage == null) return;
        if (fpsView != null) { stage.removeView(fpsView); fpsView = null; }
        if (!display.getBoolean("fps", false)) return;
        float dp = getResources().getDisplayMetrics().density;
        fpsView = new android.widget.TextView(this);
        fpsView.setTextSize(12); fpsView.setTextColor(Color.WHITE); fpsView.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
        fpsView.setPadding(Math.round(6 * dp), Math.round(2 * dp), Math.round(6 * dp), Math.round(2 * dp));
        android.graphics.drawable.GradientDrawable back = new android.graphics.drawable.GradientDrawable();
        back.setColor(0x99000000); back.setCornerRadius(6 * dp); fpsView.setBackground(back);
        fpsView.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        fpsView.setText("-- FPS");
        android.widget.FrameLayout.LayoutParams lp = new android.widget.FrameLayout.LayoutParams(-2, -2, android.view.Gravity.TOP | android.view.Gravity.LEFT);
        lp.leftMargin = lp.topMargin = Math.round(8 * dp);
        stage.addView(fpsView, stage.indexOfChild(game) + 1, lp);
        fpsSince = 0;
    }

    private void countFps(long now) {
        if (fpsSince == 0 || now - fpsSince > 5000) { fpsSince = now; fpsFrames = 0; return; }
        fpsFrames++;
        if (now - fpsSince < 1000) return;
        String text = Math.round(fpsFrames * 1000f / (now - fpsSince)) + " FPS";
        if (!text.contentEquals(fpsView.getText())) fpsView.setText(text);
        if (Build.VERSION.SDK_INT >= 28 && stage.getRootWindowInsets() != null) {
            android.view.DisplayCutout hole = stage.getRootWindowInsets().getDisplayCutout();
            fpsView.setTranslationX(hole == null ? 0 : hole.getSafeInsetLeft()); fpsView.setTranslationY(hole == null ? 0 : hole.getSafeInsetTop());
        }
        fpsSince = now; fpsFrames = 0;
    }

    final ArrayList<String> traceLines = new ArrayList<>();

    /** Opt-in state capture for reproducible device diagnostics, without changing game state. */
    void writeTrace(long now) {
        try {
            JSONArray list = new JSONArray();
            for (Actor a : actors.values()) list.put(new JSONObject().put("id", a.id).put("x", a.x).put("y", a.y)
                .put("opacity", a.opacity).put("graphic", graphicOf(a)).put("page", a.page != null).put("erased", a.erased)
                .put("routeIndex", a.forcedIndex).put("hasRoute", a.forced != null));
            JSONObject state = new JSONObject().put("map", mapId).put("frame", frameCount)
                .put("draws", draws).put("tracing", Interpreter.TRACE != null)
                .put("logicUs", logicNs/1000/Math.max(1,frameCount-traceFrame))
                .put("commands", commands/Math.max(1,frameCount-traceFrame))
                .put("drawUs", drawNs/1000/Math.max(1,draws)).put("mapUs", mapNs/1000/Math.max(1,draws))
                .put("logicFps", traceAt == 0 ? 0 : (frameCount - traceFrame) * 1000f / (now - traceAt))
                .put("cameraX", cameraX()).put("cameraY", cameraY()).put("scrollEnd", scrollEnd)
                .put("event", main == null ? "" : main.location()).put("actors", list)
                .put("hero", new JSONObject().put("x", hero.x / 2f).put("y", hero.y / 2f).put("direction", hero.direction).put("canMove", canPlayerMove())
                    .put("drawX", heroX()).put("drawY", heroY()).put("pattern", pose(hero)).put("walking", hero.walk.walking()))
                .put("parallel", parallelCommon.size() + parallelMap.size()).put("dialog", dialogOpen())
                .put("sys8", memory.get(9000008, eventCtx(-1))).put("sys15", memory.get(9000015, eventCtx(-1))).put("sys16", memory.get(9000016, eventCtx(-1)));
            java.nio.file.Files.write(new File(getExternalFilesDir(null), "debug-state.json").toPath(), state.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8));
            synchronized (traceLines) {
                if (!traceLines.isEmpty()) {
                    java.nio.file.Files.write(new File(getExternalFilesDir(null), "trace.txt").toPath(), String.join(System.lineSeparator(), traceLines).concat(System.lineSeparator()).getBytes(java.nio.charset.StandardCharsets.UTF_8),
                        java.nio.file.StandardOpenOption.CREATE, java.nio.file.StandardOpenOption.APPEND);
                    traceLines.clear();
                }
            }
            traceAt = now; traceFrame = frameCount;
            draws = commands = logicNs = drawNs = mapNs = 0;
        } catch (Exception ex) { Log.w(TAG, "Trace", ex); }
    }

    // ---------------------------------------------------------------- setup

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        // Own light/dark themes: the phone's forced dark mode (Honor HwForceDarkManager) must not repaint our views;
        // it blanked Wolfrium's fox in the library while scrolling.
        if (android.os.Build.VERSION.SDK_INT >= 29) getWindow().getDecorView().setForceDarkAllowed(false);
        String importedDir = getIntent().getStringExtra("gameDir");
        if (importedDir != null) gameDir = new File(importedDir);
        ErrorLog.install(this);
        ErrorLog.playing(gameDir == null ? getTitle().toString() : gameName(), scene);
        if (gameDir != null) try {
            // Imported with "Original folder": loose Data files are read from the game's own folder.
            String source = new org.json.JSONObject(new String(java.nio.file.Files.readAllBytes(new File(gameDir, "wolfrium.json").toPath()),
                java.nio.charset.StandardCharsets.UTF_8)).optString("source");
            if (!source.isEmpty()) linkedData = WolfImporter.linkedData(new File(source));
        } catch (Exception ignored) { /* A copied game. */ }
        // Detailed command traces are expensive. Opt in for just this launch.
        boolean debuggable = (getApplicationInfo().flags & android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) != 0;
        if (debuggable && getIntent().getBooleanExtra("trace", false))
            Interpreter.TRACE = line -> { synchronized (traceLines) { traceLines.add(frameCount + " " + line); } };
        else Interpreter.TRACE = null;
        // The converted JSON can be tens of MB (Aika Kenran: 34 MB of common events): it is read and parsed off the
        // main thread, or Android reports Wolfrium as not responding before the game starts.
        android.widget.TextView loading = new android.widget.TextView(this);
        loading.setText(T("Cargando…", "Loading…")); loading.setTextColor(Color.GRAY); loading.setGravity(android.view.Gravity.CENTER);
        loading.setBackgroundColor(Color.BLACK);
        setContentView(loading);
        new Thread(() -> {
            try {
                loadData();
                runOnUiThread(() -> { try { if (!isFinishing() && !isDestroyed()) startGame(); } finally { loaded.countDown(); } });
            } catch (Throwable ex) {
                runOnUiThread(() -> { try { fatal(ex instanceof Exception ? (Exception) ex : new RuntimeException(T("Memoria insuficiente al cargar el juego", "Not enough memory to load the game"), ex)); } finally { loaded.countDown(); } });
            }
        }, "WolfriumLoad").start();
    }

    boolean manualFrames; // Instrumentation advances logicFrame() itself, including after async load.
    final java.util.concurrent.CountDownLatch loaded = new java.util.concurrent.CountDownLatch(1);
    /** Tests: wait (off the main thread) until the background load has started the game or failed. */
    static MainActivity awaitLoaded(MainActivity a) {
        try { a.loaded.await(120, java.util.concurrent.TimeUnit.SECONDS); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
        return a;
    }

    /** Converted data (JSON), player version and fonts: everything that does not need the main thread. */
    void loadData() throws Exception {
        config = new JSONObject(read("game.json"));
            maps = new JSONArray(data("maps.json"));
        tilesets = new JSONArray(data("tilesets.json"));
        commonEvents = new JSONArray(data("common-events.json"));
        userDb = data("DataBase.json"); changeableDb = data("CDataBase.json"); systemDb = data("SysDataBase.json");
        systemTypes = new JSONObject(systemDb).getJSONArray("types");
        // Previously imported games have no scaling setting in their cached JSON.
        if (gameDir != null && !(config.has("imageScalingMethod") && config.has("pictureLayers") && config.has("zeroIsSilence"))) {
            try {
                File dat = WolfImporter.child(WolfImporter.child(new File(gameDir, "Data"), "BasicData"), "Game.dat");
                if (!dat.isFile() && linkedData != null)
                    dat = WolfImporter.child(WolfImporter.child(linkedData, "BasicData"), "Game.dat");
                if (dat.isFile()) {
                    JSONObject settings = WolfConverter.readGameSettings(java.nio.file.Files.readAllBytes(dat.toPath()));
                    config.putOpt("imageScalingMethod", settings.opt("imageScalingMethod"));
                    config.putOpt("pictureLayers", settings.opt("pictureLayers"));
                    config.putOpt("zeroIsSilence", settings.opt("zeroIsSilence"));
                }
            } catch (IOException | org.json.JSONException | SecurityException ignored) {
                // Keep the cached profile usable if the original settings are unavailable.
            }
        }
        JSONArray inventory = new JSONArray(read("inventory.json"));
        {
            int build = getIntent().getIntExtra("playerVersion", 0);
            if (build == 0 && config.optInt("engineVersion") == 0) {
                try (InputStream in = getAssets().open("wolfrium/players.json");
                     ByteArrayOutputStream out = new ByteArrayOutputStream()) {
                    copy(in,out);
                    build = PlayerVersion.measured(inventory,new JSONObject(out.toString("UTF-8")));
                }
            }
            boolean modern = "wolf3".equals(config.optString("formatFamily"));
            if (modern ? build >= 300 && build < 400 : build == 220 || build == 222 || build == 225 || build == 229)
                config.put("playerVersion", build);
        }
        compatibility = new WolfCompatibility(config);
        FrameStep.set(config.optInt("fps", 60));
        pics.compat = compatibility;
        profile = optionalJson("profile.json");
        TS = config.optInt("tileSize", 16); SW = config.optInt("screenWidth", 320); SH = config.optInt("screenHeight", 240);
        JSONArray speeds = config.optJSONArray("moveSpeeds");
        int[] pairs = speeds == null ? null : new int[speeds.length()];
        for (int i = 0; pairs != null && i < pairs.length; i++) pairs[i] = speeds.optInt(i);
        moveUnits = MoveUnits.table(pairs, TS);
        ui.setScreen(SH);
        halfStep = config.optInt("moveWidth", 0) == 0;
        heroSquare = config.optInt("heroHitbox", 1) == 1;
        ui.icons = n -> bitmap(String.format(Locale.ROOT, "BasicData/icon%03d.png", n));
        for (int i = 0; i < inventory.length(); i++) { String p = inventory.getJSONObject(i).getString("path"); assetPaths.put(p.toLowerCase(Locale.ROOT), p); }
        loadGameFonts();
        heroGraphic = config.optString("heroGraphic", "");
        if (heroGraphic.isEmpty()) heroGraphic = config.optString("previewHeroGraphic", "");
        if (heroGraphic.isEmpty()) heroGraphic = profile.optString("previewHeroGraphic", "");
        baseHeroGraphic = heroGraphic;
        for (int i = 0; i < commonEvents.length(); i++) {
            JSONObject ce = commonEvents.getJSONObject(i);
            commonById.put(ce.getInt("id"), ce);
            int trigger = ce.optInt("condition") & 15;
            if (trigger == 1) autorunEvents.put(ce);
            if (trigger == 2 || trigger == 3) parallelEvents.put(ce);
            // Duplicate names: the PC player calls the last one (President Yukino has two "Pmessage"; Game.exe uses the later).
            commonByName.put(ce.optString("name"), ce.getInt("id"));
        }
    }

    /** Views, sound and the first frame, on the main thread once loadData is done. */
    void startGame() {
        try {
            loadSkin();
            display = getSharedPreferences("display", MODE_PRIVATE);
            speed = Math.max(1, display.getInt("speed", 1));
            game = new GameView();
            android.content.SharedPreferences controls = getSharedPreferences("controls", MODE_PRIVATE);
            pad = new TouchPad(this, getResources().getDisplayMetrics().density, new TouchPad.Store() {
                public String get(String key, String fallback) { return controls.getString(key, fallback); }
                public void put(String key, String value) { controls.edit().putString(key, value).apply(); }
            });
            gameKeys = WolfKeys.used(commonEvents, maps); // buttons for the letter/number keys this game reads
            pad.setKeys(keyButtons());
            pad.showCheats(display.getBoolean("cheats", false));
            try { pad.setTypeface(Typeface.createFromAsset(getAssets(), "wolfrium/Inter-SemiBold.ttf")); } catch (RuntimeException ignored) {} // Wolfrium's font (the game's own text keeps its fonts)
            stage = new android.widget.FrameLayout(this);
            stage.addView(game, new android.widget.FrameLayout.LayoutParams(-1, -1));
            setContentView(stage); showFps(); unlockFps();
            sheet = new WebSheet(this, stage);
            sheet.setOnHide(this::immersive);
            immersive();
            sounds = new SoundEffects(); sounds.made = new File(getCacheDir(), "effects");
            new Thread(() -> WebSheet.image(new JSONObject(), this, gameDir), "WolfriumCover").start(); // ready for the menus
            restart(0);
            // onResume ran while loading (game was null): start the frame loop now.
            if (!paused && !manualFrames) { android.view.Choreographer.getInstance().removeFrameCallback(tick); android.view.Choreographer.getInstance().postFrameCallback(tick); }
            if (getIntent().getBooleanExtra("validate", false)) handler.post(this::runValidation);
        } catch (Exception ex) { fatal(ex); }
    }

    @SuppressWarnings("deprecation")
    void immersive() {
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        if (Build.VERSION.SDK_INT >= 28) getWindow().getAttributes().layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
        if (Build.VERSION.SDK_INT >= 30) {
            getWindow().setDecorFitsSystemWindows(false);
            WindowInsetsController c = getWindow().getInsetsController();
            if (c != null) { c.hide(WindowInsets.Type.systemBars()); c.setSystemBarsBehavior(WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE); }
        } else {
            getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY | View.SYSTEM_UI_FLAG_FULLSCREEN | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION | View.SYSTEM_UI_FLAG_LAYOUT_STABLE | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION);
        }
    }

    /** SysDataBase type 10: 0 pause icon (+frame count), 1 window skin, 2 cursor skin; type 12: text colours. */
    void loadSkin() throws Exception {
        JSONArray skin = rows(10);
        if (skin.length() > 0) { ui.pause = bitmap(skin.getJSONArray(0).optString(0)); ui.pauseFrames = Math.max(1, skin.getJSONArray(0).optInt(1, 1)); }
        if (skin.length() > 1) ui.window = bitmap(skin.getJSONArray(1).optString(0));
        if (skin.length() > 2) ui.cursor = bitmap(skin.getJSONArray(2).optString(0));
        JSONArray colors = rows(12);
        ui.colors = new int[colors.length()];
        for (int i = 0; i < colors.length(); i++) { JSONArray c = colors.getJSONArray(i); ui.colors[i] = Color.rgb(c.optInt(0), c.optInt(1), c.optInt(2)); }
        if (ui.colors.length == 0) ui.colors = new int[]{Color.WHITE};
    }

    JSONObject optionalJson(String name) { try { return new JSONObject(read(name)); } catch (Exception e) { return new JSONObject(); } }
    void copy(InputStream in, OutputStream out) throws IOException { byte[] buffer = new byte[16384]; int n; while ((n = in.read(buffer)) != -1) out.write(buffer, 0, n); }
    /** Map i of maps.json; a "split" entry (WolfConverter) is read from maps/<file>.json. */
    JSONObject mapAt(int i) throws Exception {
        JSONObject entry = maps.getJSONObject(i);
        return entry.optBoolean("split") ? new JSONObject(data("maps/" + entry.getString("file") + ".json")) : entry;
    }
    /** The texts of a game's data. In WOLF 3 a line ends with one character, whatever the files say (breaks, 3.691 and 3.739). */
    String data(String name) throws Exception {
        String json = read(name);
        return "wolf3".equals(config.optString("formatFamily")) ? WolfText.oneBreak(json) : json;
    }
    String read(String name) throws Exception { try (InputStream in = open(name); ByteArrayOutputStream out = new ByteArrayOutputStream()) { copy(in, out); return out.toString("UTF-8"); } }
    /** A packaged file: "Data/..." is a game file, anything else converter output (JSON, fonts/). */
    InputStream open(String path) throws IOException {
        if (gameDir == null) return getAssets().open(path);
        return new java.io.BufferedInputStream(new java.io.FileInputStream(local(path)), 65536);
    }
    File local(String path) {
        if (!path.startsWith("Data/")) return new File(new File(gameDir, "json"), path);
        File copy = new File(gameDir, path);
        return linkedData == null || copy.isFile() ? copy : new File(linkedData, path.substring(5));
    }
    /** Data folder of a game imported with "Original folder"; null for a copied game. */
    File linkedData;
    /** Packaged path for a game-relative file; Windows games reference files with inconsistent case. */
    String asset(String file) {
        String path = "Data/" + file.replace('\\', '/');
        String found = assetPaths.get(path.toLowerCase(Locale.ROOT));
        if (found != null) return found;
        // Code page 1252 games (game.json textCodePage): Game.exe matches archive names by their bytes, and the archive
        // names were decoded as cp932 (extraction). The same bytes read as cp932 give the extracted name.
        // Bytes first, separators after: a 0x5C trail byte of a cp932 character reads as '\' in code page 1252.
        String archiveName = cp932Name("Data/" + file);
        if (archiveName != null) { found = assetPaths.get(archiveName.replace('\\', '/').toLowerCase(Locale.ROOT)); if (found != null) return found; }
        return path;
    }

    boolean ansi1252() { return config != null && config.optInt("textCodePage") == 1252; }

    /** A 1252-decoded game string as the cp932 text with the same bytes (null when not a 1252 game or nothing changes). */
    String cp932Name(String text) {
        if (!ansi1252()) return null;
        byte[] bytes = WolfConverter.encode1252(text);
        if (bytes == null) return null;
        String name = new String(bytes, WolfConverter.CP932);
        return name.equals(text) ? null : name;
    }

    /** The game's own text files: Shift-JIS for WOLF 2 (code page 1252 for 1252 games), UTF-8 for WOLF 3. */
    String decodeGameText(byte[] bytes) { return ansi1252() ? WolfConverter.decode1252(bytes) : new String(bytes, gameCharset()); }
    byte[] encodeGameText(String text) {
        byte[] b = ansi1252() ? WolfConverter.encode1252(text) : null;
        return b != null ? b : text.getBytes(gameCharset());
    }
    final HashSet<String> missingImages = new HashSet<>();

    // WOLF uses the palette bytes directly. Android otherwise converts a gAMA
    // palette to sRGB at decode time. Only buffer the bounded PNG header.
    static Bitmap decodeGameBitmap(InputStream input) throws IOException {
        BitmapFactory.Options options = new BitmapFactory.Options();
        options.inScaled = false;
        InputStream stream = input.markSupported() ? input : new java.io.BufferedInputStream(input);
        stream.mark(65536);
        int gamma = -1;
        java.io.DataInputStream data = new java.io.DataInputStream(stream);
        try {
            if (data.readLong() == 0x89504e470d0a1a0aL && data.readInt() == 13 && data.readInt() == 0x49484452
                    && data.skipBytes(9) == 9 && data.readUnsignedByte() == 3 && data.skipBytes(7) == 7) {
                int offset = 33;
                while (offset < 65536 - 16) {
                    int size = data.readInt(), type = data.readInt();
                    if (type == 0x67414d41 && size == 4) { gamma = offset; break; }
                    if (size < 0 || size > 65536 - offset - 13 || type == 0x504c5445 || type == 0x49444154) break;
                    if (data.skipBytes(size + 4) != size + 4) break;
                    offset += size + 12;
                }
            }
        } catch (java.io.EOFException ignored) {
            // Let the platform decoder handle short or non-PNG inputs.
        }
        stream.reset();
        if (gamma >= 0) {
            byte[] prefix = new byte[gamma];
            data.readFully(prefix);
            if (data.skipBytes(16) != 16) return null;
            stream = new java.io.SequenceInputStream(new java.io.ByteArrayInputStream(prefix),stream);
        }
        return BitmapFactory.decodeStream(stream,null,options);
    }

    /** Image from the game's Data; files the game references but does not ship are remembered and reported once. */
    /** An image for the screen mask, with the colour of its transparent pixels: Android loses it when it multiplies by the opacity. */
    private Bitmap maskImage(String name) {
        if (!name.startsWith("<")) try (InputStream in = open(asset(name))) {
            BitmapFactory.Options options = new BitmapFactory.Options();
            options.inScaled = false; options.inPremultiplied = false;
            Bitmap b = BitmapFactory.decodeStream(in, null, options);
            if (b != null) return b;
        } catch (Exception | OutOfMemoryError ex) { Log.w(TAG, "Mask " + name, ex); }
        return bitmap(name);
    }

    Bitmap bitmap(String name) {
        if (name == null || name.isEmpty() || missingImages.contains(name) || MovieClock.isMovie(name)) return null;
        ImageTags tags = name.startsWith("<") ? ImageTags.parse(name) : null;
        if (tags != null && ImageTags.arrays(tags.image)) return tags.make(memory); // the picture keeps it
        if (tags == null && name.startsWith("<")) return null;
        Bitmap cached = images.get(name);
        if (cached != null) return cached;
        if (tags != null) {
            Bitmap part = tags.of(bitmap(tags.image));
            if (part != null) images.put(name, part);
            return part;
        }
        // Only a file that is absent or not an image is remembered as missing. Running out of memory is temporary:
        // the cache is emptied and the decode retried once; if it still fails the image is retried on a later frame
        // instead of disappearing for the rest of the session.
        for (int attempt = 0; attempt < 2; attempt++) {
            String plain = name.replace('\\', '/');
            boolean saved = plain.regionMatches(true, 0, "../Save/", 0, 8); // Pro screenshots: "../Save/x.png" (manual)
            try (InputStream in = saved ? new java.io.FileInputStream(saveFile(plain.substring(3))) : open(asset(name))) {
                Bitmap b = decodeGameBitmap(in);
                if (b == null) { missingImages.add(name); record("Imagen no decodificable: " + name); return null; }
                images.put(name, b);
                return b;
            } catch (OutOfMemoryError oom) {
                images.evictAll();
                record("Memoria insuficiente al cargar imagen: " + name);
            } catch (Exception e) {
                missingImages.add(name);
                record("Imagen no disponible: " + name);
                return null;
            }
        }
        return null;
    }
    boolean msGothicMessages;
    private String gameFonts = "";
    private int proPlayer = -1;
    /** SysS62-65 name other fonts for the game and its three sub fonts, empty for its own: only in the Pro player
     * (GamePro.exe). The free ones ignore them (3.691 and 3.739 against Pro 3.717). */
    private void followGameFonts() {
        if (!wolf3() || memory == null) return;
        Memory.Ctx c = eventCtx(-1);
        String now = memory.getS(9900062, c) + '\n' + memory.getS(9900063, c) + '\n' + memory.getS(9900064, c) + '\n' + memory.getS(9900065, c);
        if (now.equals(gameFonts) || gameFonts.isEmpty() && now.trim().isEmpty()) return;
        gameFonts = now;
        if (proPlayer < 0) {
            proPlayer = 0;
            List<String> beside = besideData();
            if (beside != null) for (String name : beside) if (name.equalsIgnoreCase("GamePro.exe")) proPlayer = 1;
        }
        if (proPlayer == 1) loadGameFonts();
    }
    void loadGameFonts() {
        JSONArray names = config.optJSONArray("fonts");
        if (proPlayer == 1) {
            JSONArray own = names; names = new JSONArray(); String[] other = gameFonts.split("\n", -1);
            for (int i = 0; i < ui.fonts.length; i++) {
                String name = i < other.length ? other[i].trim() : "";
                names.put(name.isEmpty() || name.equals("<<NoData>>") ? own == null ? "" : own.optString(i, "") : name);
            }
            java.util.Arrays.fill(ui.fonts, null);
        }
        String baseName = names == null ? "" : GameFonts.key(names.optString(0, ""));
        msGothicMessages = ("msgothic".equals(baseName) || "msゴシック".equals(baseName))
                && !(SW == 320 && SH == 240);
        new GameFonts(getAssets(), this::record).resolve(gameDir == null ? null : this::local, assetPaths.values(),
            new File(getFilesDir(), "fonts"), names, ui.fonts);
        if (ui.fonts[0] != null) ui.paint.setTypeface(ui.fonts[0]);
    }

    File cached(String file) throws IOException {
        if (gameDir != null) { File direct = local(asset(file)); if (!direct.isFile()) throw new java.io.FileNotFoundException(file); return direct; } // already a file
        File dir = new File(getCacheDir(), "audio"); dir.mkdirs();
        File target = new File(dir, file.replace('\\', '/').replace('/', '_'));
        if (!target.exists()) try (InputStream in = getAssets().open(asset(file)); OutputStream out = new FileOutputStream(target)) { copy(in, out); }
        return target;
    }
    void fatal(Exception e) {
        Log.e(TAG, "Runtime", e);
        ErrorLog.add("Error de lectura", e.toString(), e);
        showFatal(e);
    }
    private void showFatal(Exception e) {
        if (sheet == null) {
            new AlertDialog.Builder(this).setTitle(T("Error de lectura", "Read error")).setMessage(e.toString()).setCancelable(false)
                .setPositiveButton(T("Cerrar", "Close"), (d, w) -> finish())
                .setNeutralButton(T("Enviar registro", "Send log"), (d, w) -> ErrorLog.sendNow(this, this::finish)).show();
            return;
        }
        sheet.show(WebSheet.notice("error", T("Error de lectura", "Read error"), T("Wolfrium no pudo leer un archivo de este juego. Volver a importarlo suele resolverlo.", "Wolfrium could not read a file of this game. Importing it again usually fixes it."),
            e.toString(), T("report|Ver registro|ghost", "report|View log|ghost"), T("close|Cerrar el juego|primary", "close|Close the game|primary")), a -> {
                if (!"report".equals(a.optString("id"))) finish();
                else if (a.optBoolean("closed")) ErrorLog.show(this, sheet, () -> showFatal(e));
            });
    }
    /** For the error log: where the game is. Read only when something fails or the player asks for the log. */
    private String whereItIs() {
        Runtime r = Runtime.getRuntime();
        StringBuilder s = new StringBuilder(config == null ? "" : config.optString("formatFamily") + " · " + SW + "×" + SH + " · ");
        s.append("Mapa ").append(mapId).append(" · fotograma ").append(frameCount).append(" · velocidad ").append(speed)
            .append("× · memoria ").append((r.totalMemory() - r.freeMemory()) >> 20).append(" de ").append(r.maxMemory() >> 20).append(" MB");
        s.append('\n').append(speedLog.text(SystemClock.uptimeMillis()));
        if (hero != null) s.append("\nHéroe ").append(hero.x / 2f).append(", ").append(hero.y / 2f);
        Interpreter now = main;
        if (now != null) s.append("\nEvento: ").append(now.location());
        if (!issues.isEmpty()) s.append("\nAvisos:\n").append(ErrorLog.lines(issues, 12));
        return s.toString();
    }
    private final ErrorLog.Scene scene = this::whereItIs;
    JSONArray rows(int type) throws Exception { return systemTypes.getJSONObject(type).getJSONArray("rows"); }

    void restart() { restart(1); }
    /** Sys120 after coming back to the title: 1 with F12 (the panel's restart), 2 with command 174. */
    private int resets;
    private void restart(int how) { resets = how; input.reset(); newState(); }

    /** New game state: variables, databases and the start position from Game.dat/SysDataBase. */
    private void newState() {
        try {
            handler.removeCallbacksAndMessages(null);
            scheduler.reset(true);
            memory = new Memory(oldEngine());
            lastHeroTransfer = -10;
            fogId = -1;
            fogImage = null;
            fogPaint.setShader(null);
            fogX = fogY = 0;
            memory.live = this;
            memory.db[0] = new Memory.Database(new JSONObject(userDb));
            memory.db[1] = new Memory.Database(new JSONObject(changeableDb), true);
            memory.db[2] = new Memory.Database(new JSONObject(systemDb));
            Memory.Database.linkCounts(memory.db[0], memory.db[1], memory.db[2]);
            // Engine start values of system variables the game may leave untouched, read from the WOLF player's
            // debug window (Yukino never sets 15/16; its key config shows the defaults): direction-key repeat
            // 16 frames then every 5; key config Confirm/Cancel/Sub = keyboard 144/145/146 (Z/X/C), pad 301/302/303.
            for (int[] d : SYSTEM_DEFAULTS) memory.numbers.put(9000000L + d[0], d[1]);
            initializeSystemVariables();
            setChoiceMargins();
            main = null; mainCommon = mainAutorun = -1;
            parallelCommon.clear(); parallelMap.clear(); haltedCommon.clear(); haltedMap.clear(); reservedCommon = -1;
            pics.clear(); message = null; msgLayout = null; messageOwner = null; choiceItems = null; choiceOwner = null; uiBlocked = false;
            pics.openingFrame = frameCount + FrameStep.step;
            zoomFrom = zoomTo = 1;
            shakeX.reset(); shakeY.reset(); moveDuringEvents = false;
            screenTone.reset();
            transition.init("wolf3".equals(config.optString("formatFamily")));
            frozenScreen = transitionMask = transitionGraphicSet = null; stillScene = null; haltUntil = 0;
            hardStopAmbience();
            scrollEnd = frameCount;
            scrollLeftX = scrollLeftY = 0; scrollLocked = false; lastHeroCamX = Float.NaN;
            heroGraphic = baseHeroGraphic; followers.clear();
            playStart = SystemClock.uptimeMillis();
            playFrameOffset = -FrameStep.turns(frameCount);
            millisWriteFrame = Long.MIN_VALUE;
            ui.setScreen(SH);
            hero.x = config.optInt("startX", 0) * 2; hero.y = config.optInt("startY", 0) * 2; hero.direction = 2; hero.forced = null; hero.opacity = 255;
            gatherParty(); partyFlag3 = false; partyFlag9 = true; followerOpacity = 255; partyHidden = false;
            hero.full = !halfStep; hero.speed = -1; for (Actor m : party) m.full = !halfStep;
            hero.setEffect(0x41, 0, 0, frameCount);
            hero.flagBits = hero.flagMask = 0;
            for (int k = -1; k < party.length; k++) { Actor who = k < 0 ? hero : party[k]; who.fixedPattern = 0; who.steps = who.masked = false; who.layers = null; }
            hero.animFrequency = hero.moveFrequency = -1;
            hero.shakeTimes = hero.shakeDuration = 0;
            hero.flashDuration = hero.blinkKind = 0;
            audioScheduler.clear();
            musicFile = "";
            loadMap(config.optInt("startMap", 0));
        } catch (Exception e) { fatal(e); }
    }

    JSONObject mapFile(int id) throws Exception {
        JSONArray setting = rows(0).getJSONArray(id);
        String path = setting.getString(0).replace('\\', '/'), file = path.substring(path.lastIndexOf('/') + 1);
        int index = -1;
        for (int i = 0; i < maps.length(); i++) if (maps.getJSONObject(i).getString("file").equalsIgnoreCase(file)) { index = i; break; }
        if (index < 0) throw new IllegalStateException("Mapa no convertido: " + file);
        JSONObject found = maps.getJSONObject(index).has("error") ? maps.getJSONObject(index) : mapAt(index);
        if (found.has("error")) throw new IllegalStateException("El archivo de mapa " + file + " del juego está dañado: " + found.getString("error"));
        return found;
    }

    boolean wolf3() { return compatibility != null && compatibility.wolf3Format; }

    void loadMap(int id) throws Exception {
        map = mapFile(id); mapId = id;
        memory.shownMap = compatibility.commonsFollowMap ? id : -1;
        memory.xyCodes = compatibility.xyCodes;
        if (Interpreter.TRACE != null) Interpreter.TRACE.accept("MAP " + id + " " + map.getString("file"));
        mapW = map.getInt("width"); mapH = map.getInt("height"); layers = map.getInt("layerCount");
        int loop = rows(0).getJSONArray(id).optInt(3); // 1 horizontal, 2 vertical, 3 both
        loopX = (loop & 1) != 0; loopY = (loop & 2) != 0;
        tileData = mapCells();
        useTileset(map.getInt("tileset"));
        hero.oldX = hero.x; hero.oldY = hero.y; hero.movedAt = 0; hero.resetMotion();
        actors.clear(); parallelMap.clear(); haltedMap.clear(); pics.unlinkEvents();
        hasContactEvents = false;
        confirmedEvents.clear();
        touchedEvents.clear(); leftContact.clear(); heroStepped = false;
        JSONArray events = map.getJSONArray("events");
        for (int i = 0; i < events.length(); i++) {
            JSONObject e = events.getJSONObject(i);
            Actor a = new Actor(e.getInt("id"));
            a.event = e; a.x = e.getInt("x") * 2; a.y = e.getInt("y") * 2; a.full = !halfStep;
            JSONArray pages = e.optJSONArray("pages");
            int[] shift = SpriteLayout.placement(pages == null || pages.length() == 0 ? 0 : pages.getJSONObject(0).optInt("flags"),
                    "wolf3".equals(config.optString("formatFamily")));
            a.x += shift[0]; a.y += shift[1]; a.oldX = a.x; a.oldY = a.y;
            actors.put(a.id, a);
        }
        refreshPages();
        mapAudio(rows(0).getJSONArray(id));
        loadPanorama(id);
        game.invalidate();
    }

    // Map panorama ("遠景"): System DB type 0 field 4 selects type 13 entry N (image, X/Y speed, linked to the map).
    Bitmap panorama;
    private int fogId = -1, fogLink;
    private String fogPath = "";
    private long fogX, fogY;
    private Bitmap fogImage;
    private final Matrix fogMatrix = new Matrix();
    private final Paint fogPaint = new Paint();
    private boolean fogSubtracts;

    // The foreground is controlled by system variables, independent of the map panorama.
    private void updateFog() {
        int id = memory.get(9000061, null);
        if (id == -1 && fogId == -1) return;
        String file = id == -2 ? memory.getS(9900031, eventCtx(-1)) : "";
        if (id != fogId || (id == -2 && !file.equals(fogPath))) {
            fogId = id;
            fogLink = 0;
            if (id >= 0) {
                Memory.Database db = memory.db[2];
                Object path = db.get(13, id, 0);
                if (path instanceof String) file = (String) path;
                if (!file.isEmpty()) {
                    Object x = db.get(13, id, 1), y = db.get(13, id, 2), link = db.get(13, id, 3);
                    if (x instanceof Number) memory.set(9000062, ((Number)x).intValue(), null);
                    if (y instanceof Number) memory.set(9000063, ((Number)y).intValue(), null);
                    if (link instanceof Number) fogLink = ((Number)link).intValue();
                }
            }
            fogPath = file;
            fogImage = file.isEmpty() ? null : bitmap(file.replace('\\', '/'));
            fogPaint.setShader(fogImage == null ? null : new BitmapShader(fogImage, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT));
        }
        if (fogImage == null) return;
        fogX += memory.get(9000062, null) / FrameStep.step; // slower at 30, unlike the panorama (2.22 FUN_004c9ef0)
        fogY += memory.get(9000063, null) / FrameStep.step;
        int mode = memory.get(9000064, null);
        // Measured in WOLF 2: subtract is D - S * opacity, and multiply takes no opacity.
        int opacity = Math.min(255, Math.max(0, memory.get(9000065, null)));
        fogSubtracts = mode == 2 && Build.VERSION.SDK_INT >= 29;
        fogPaint.setAlpha(mode >= 3 && opacity > 0 ? 255 : opacity);
        if (mode >= 3 && Build.VERSION.SDK_INT >= 29) fogPaint.setBlendMode(BlendMode.MULTIPLY);
        else fogPaint.setXfermode(mode <= 0 ? null : mode == 1 || fogSubtracts ? SceneProbe.ADD : mode == 2 ? SceneProbe.DARKEN : SceneProbe.MULTIPLY);
    }
    boolean panoramaLinked;
    final Paint panoramaPaint = new Paint();

    /** Read when the map loads (whether the player re-reads a changed System DB later is not measured). */
    void loadPanorama(int id) {
        panorama = null; panoramaPaint.setShader(null);
        Memory.Database sys = memory.db[2];
        Object n = sys == null ? null : sys.get(0, id, 4);
        if (!(n instanceof Number) || ((Number) n).intValue() < 0) return; // -3 (file name in field 7) is not measured
        int entry = ((Number) n).intValue();
        Object file = sys.get(13, entry, 0), link = sys.get(13, entry, 3), sx = sys.get(13, entry, 1), sy = sys.get(13, entry, 2);
        if (!(file instanceof String) || ((String) file).isEmpty()) return;
        panorama = bitmap(((String) file).replace('\\', '/'));
        if (panorama == null) return;
        panoramaLinked = link instanceof Number && ((Number) link).intValue() != 0;
        if ((sx instanceof Number && ((Number) sx).intValue() != 0) || (sy instanceof Number && ((Number) sy).intValue() != 0))
            approximate(150, "Velocidad de fondo de mapa sin medir: se dibuja quieto");
        panoramaPaint.setShader(new BitmapShader(panorama, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT));
    }

    // ---------------------------------------------------------------- pages and scheduling

    Memory.Ctx eventCtx(int eventId) { return new Memory.Ctx(mapId, eventId, -1); }

    /** Highest page whose enabled conditions hold. Condition byte: high nibble operator, low nibble enabled. */
    JSONObject activePage(JSONObject event) throws Exception {
        JSONArray pages = event.getJSONArray("pages");
        Memory.Ctx ctx = eventCtx(event.getInt("id"));
        for (int j = pages.length() - 1; j >= 0; j--) {
            JSONObject p = pages.getJSONObject(j);
            JSONArray conds = p.getJSONArray("conditions"), vars = p.getJSONArray("conditionVariables"), values = p.getJSONArray("conditionValues");
            boolean active = true;
            for (int k = 0; k < 4 && active; k++) {
                int cond = conds.getInt(k);
                if ((cond & 15) == 0) continue;
                // In a page condition 1000000+n is THIS event's self variable n (measured in Misao's Game.exe,
                // setting event 0's variable left the page on, setting the event's own turned it
                // off). In commands the same number is event 0's variable. Misao's council-room door (event 1, "1000000
                // == 0") never opened while it read the president's variable.
                int variable = vars.getInt(k);
                if (variable >= 1000000 && variable < 1000010) variable = 1100000 + (variable - 1000000);
                active = Memory.compare(memory.get(variable, ctx), memory.get(values.getInt(k), ctx), cond >> 4);
            }
            if (active) return p;
        }
        return null;
    }

    void refreshPages() throws Exception {
        for (Actor a : actors.values()) refreshPage(a);
    }
    private void refreshPage(Actor a) throws Exception {
        JSONObject p = activePage(a.event);
        if (p == a.page) return;
        int looked = a.pageDirection;
        a.changePage(p, compatibility.wolf3Format);
        // A page change stops any previous parallel interpreter of this event (2.22/3.69; pps).
        parallelMap.remove(a.id);
        if (p == null) return;
        if (p.optInt("trigger") == 4) hasContactEvents = true;
        // WOLF 2 keeps the present direction when the new page looks where the last one did (pagesame).
        if (compatibility.wolf3Format || a.pageDirection != looked) a.spokenFrom = 0;
        a.full = !halfStep;
    }

    final EventScheduler scheduler = new EventScheduler();

    boolean dialogOpen() { return message != null || choiceItems != null || uiBlocked; }
    /** A message or choice owned by a parallel event only holds the hero, not starting main events (pwin). */
    boolean mainDialogOpen() {
        return (uiBlocked && !typingInBackground)
                || (message != null && (messageOwner == null || !messageOwner.background))
                || (choiceItems != null && (choiceOwner == null || !choiceOwner.background));
    }

    void logicFrame() {
        frameCount += FrameStep.step;
        if (transition.running) {
            transition.advance(frameCount);
            if (!transition.running) frozenScreen = transitionMask = null;
        }
        frameCommands = 0;
        // The hero's key step comes before the frame's advance, so it moves on the frame it starts (2.22 FUN_00445a90:
        // the keys, then FUN_00443270; 2.27). Routes are the other way round: characters first advance
        // toward their target, then one that stands may start its next step, which moves from the next frame on
        // (2.22 FUN_004474a0: FUN_00443270, then the route).
        // 125 Auto Input walks the hero like the pad (2.29 and 3.69: Up
        // given by a parallel event on frame f is in the key state of f + 1 and moves the hero on f + 2, as this read
        // comes before input.frame). The pad wins when both are given.
        int walkX = heldX, walkY = heldY;
        if (walkX == 0 && walkY == 0) {
            int d = input.autoDirections();
            walkX = (d & Input.RIGHT) != 0 ? 1 : (d & Input.LEFT) != 0 ? -1 : 0;
            walkY = (d & Input.DOWN) != 0 ? 1 : (d & Input.UP) != 0 ? -1 : 0;
        }
        // WOLF 3 (3.27, 3.69) keeps the other order: the tile changes first and the pixel follows one frame later.
        boolean late = compatibility != null && compatibility.wolf3Format;
        if (late) advanceActors();
        if (canPlayerMove()) {
            if (walkX != 0 || walkY != 0) move(walkX, walkY);
        }
        if (!late) advanceActors();
        // A Confirm press given by 125 Auto Input starts the map events like the pad's (a
        // new press with the hero standing; a press while stepping, or one held since before, starts nothing).
        if ((input.autoPressed() & Input.OK) != 0) confirmMap(true);
        // A parallel event's route on the hero does not stop the contact, only a running event does (2.22 FUN_00445a90).
        // WOLF 2 looks after the route's next step, so a route touches only where it ends; games of 3.40 on look before it (contact).
        try {
            updateActors(frameCount);
        } catch (Exception e) { fatal(e); return; }
        shakeX.step(); shakeY.step();
        fadeErasing();
        updateFog();
        pics.update(frameCount);
        if (!dryRun) for (int i = 0; i < FrameStep.step; i++) fadeAudio();
        if (!dryRun) for (AudioScheduler.Cue cue : audioScheduler.ready(frameCount)) {
            if (cue.file == null) stopEffects(cue.channel);
            else playSound(cue.file, cue.volume, cue.pitch, cue.pan, cue.channel);
        }
        if (confirmLatch > 0) confirmLatch--;
        if (cancelLatch > 0) cancelLatch--;
        input.held = hardwareHeld | (pad != null && pad.confirmHeld() ? Input.OK : 0) | (pad != null && pad.cancelHeld() ? Input.CANCEL : 0) | (pad != null && pad.subHeld() ? Input.SUB : 0)
            | (heldY > 0 ? Input.DOWN : 0) | (heldX < 0 ? Input.LEFT : 0) | (heldX > 0 ? Input.RIGHT : 0) | (heldY < 0 ? Input.UP : 0);
        // Holding Confirm fast-forwards: after ~0.4 s it also holds the Sub-Key, which base systems use as message
        // skip (manual, System Strings 26/27; Yukino's Pmessage reads Sub = 12), and advances Show Message itself.
        boolean text = message != null || main != null && pics.showsText();
        boolean finger = fingerSkips(text);
        okHeldFrames = finger ? Math.max(24, okHeldFrames + 1) : ((input.held | input.keyBits(false)) & Input.OK) != 0 ? okHeldFrames + 1 : 0;
        // Sub pulses (2 frames on, 2 off) instead of being held: base systems ignore a key already down before the text
        // appeared (Yukino CE183 "文章表示前から入力してたら受け付けない"), so each message needs a fresh press.
        // Confirm reads as released meanwhile: message routines wait for its release before the next text (Yukino
        // Pmessage lines 86-108), and choices made with Confirm are not picked by accident.
        // Only while a scene shows text: games that charge or run with Confirm held outside of one read it as it is.
        if (okHeldFrames >= 24 && text) { input.held &= ~Input.OK; if ((okHeldFrames / 2) % 2 == 0) input.held |= Input.SUB; }
        input.frame(FrameStep.turns(frameCount));
        if ((input.now & ~input.before & Input.OK) != 0) pics.confirmText(frameCount);
        if (message != null && okHeldFrames >= 24 && okHeldFrames % 3 == 0) advanceMessage();
        typeMessage(false);
        try { refreshPages(); sampleCommons(); } catch (Exception e) { fatal(e); return; }
        inEvents = true;
        scheduler.step(parallelMap, () -> {
            runParallelMap();
            try { contact(); } catch (Exception e) { fatal(e); }
        }, this::runMainPhase, parallelCommon, this::runParallelCommon, transition.holds(frameCount));
        inEvents = false;
        try { finishTransfer(); } catch (Exception e) { fatal(e); return; }
        windowStep();
    }

    /** Frames until the choice window works, its frame's opacity, and the cursor row that Sys20 shows (-1: none). */
    int choiceDelay, choiceOpacity, choiceCursor = -1;
    /** Press waiting for the window step (PRESS_*), the option touched, and the closing asked by 104 / 105. */
    private int windowPress, windowRow; private boolean choiceForced, messageForced;
    private static final int PRESS_OK = 1, PRESS_CANCEL = 2, PRESS_TAP = 3, PRESS_LEFT = 4, PRESS_RIGHT = 5, PRESS_UP = 6, PRESS_DOWN = 7;

    /**
     * The engine's windows are served at the end of the frame, after the events (2.22 FUN_004c1bb0), so an event goes on
     * the frame after its window closes. A choice waits 4 frames; then its options show, its frame gains 64 opacity per
     * frame, and it takes presses (FUN_004c35c0). A press before that is lost. Measured in 2.0x-3.739:.
     */
    void windowStep() {
        followGameFonts();
        int press = windowPress; windowPress = 0;
        if (press == 0) {
            int auto = input.autoPressed(); // 125 Auto Input also works the windows
            press = (auto & Input.OK) != 0 ? PRESS_OK : (auto & Input.CANCEL) != 0 ? PRESS_CANCEL
                : (auto & Input.LEFT) != 0 ? PRESS_LEFT : (auto & Input.RIGHT) != 0 ? PRESS_RIGHT : 0;
        }
        // Up and Down held move the choice cursor again, with the waits of 123's direction repeat (Sys15, then Sys16):
        // 2.22 FUN_004c35c0 reads the same repeated direction (DAT_00a14634) as FUN_0044f9f0;.
        if (press == 0 && choiceItems != null && (input.now & (Input.LEFT | Input.RIGHT)) == 0) {
            int first = memory.get(9000015, eventCtx(-1)), next = memory.get(9000016, eventCtx(-1));
            press = input.repeats(Input.UP, first, next) ? PRESS_UP : input.repeats(Input.DOWN, first, next) ? PRESS_DOWN : 0;
        }
        boolean shown = message != null && messageOpen, follows = messageShown;
        choiceStep(press);
        messageShown = shown; messageWaiting = false;
        if (message == null) return;
        if (!messageOpen) {
            messageOpen = true;
            if (follows) typeMessage(false); // right after another message it starts one frame earlier
            messageWaiting = follows && message != null && !msgPaused && msgDone();
            return;
        }
        if (messageForced && !choiceJoined()) { finishMessage(); return; }
        boolean done = !msgPaused && msgDone(), closes = msgCloseSeen;
        msgCloseSeen = msgClose;
        if (done && closes && !choiceJoined()) { finishMessage(); return; } // \^ works once all the text is there
        // A press during the initial wait (Sys10) is lost.
        if (press >= PRESS_OK && press <= PRESS_TAP && !msgPositionPending) advanceMessage();
        messageWaiting = done && message != null;
    }

    private boolean joinedClosed; // see choiceStep
    /** Sys12, and whether the message has all its text and waits for a press: both change only in the window step. */
    boolean messageShown, messageWaiting; boolean messageOpen, choiceOpen;

    /** A message and the choice right after it are on screen together. */
    boolean choiceJoined() { return choiceItems != null && message != null && choiceOwner != null && choiceOwner == messageOwner && choiceOwner.choiceJoined; }

    private void choiceStep(int press) {
        boolean joined = choiceJoined();
        // The frame after a message and its choice close, the choice step still sees that message waiting: Sys20 keeps
        // its value that frame when another message + choice follows, and a choice alone has to wait for the next frame
        // (2.22 FUN_004c35c0).
        boolean stale = joinedClosed; joinedClosed = false;
        if (stale && joined && choiceItems != null && !messageWaiting) return;
        if (choiceItems == null || stale && !joined || joined && !messageWaiting) { choiceCursor = -1; return; }
        if (!choiceOpen) {
            choiceOpen = true;
            // Sys14 = 0 takes away the window's frame; the options and the cursor stay (2.22 FUN_004c3fa0).
            choiceFramed = memory.get(9000014, eventCtx(-1)) != 0;
            choiceDelay = joined ? Math.max(0, memory.get(9000010, eventCtx(-1))) : 4; // 2.22 FUN_004c3d20
            if (choiceItems.length == 0) { if (choiceOwner != null) choiceCursor = choiceOwner.cancelRow(); choose(-1); } // every option was empty (2.22 FUN_004c3d20)
            return;
        }
        if (choiceDelay > 0) { choiceDelay--; return; }
        choiceOpacity = Math.min(255, choiceOpacity + 64);
        if (choiceForced) { closeForced(); return; }
        int row = choiceIndex, keys = choiceOwner == null ? 0 : choiceOwner.choiceKeys;
        int[] slots = choiceOwner == null ? null : choiceOwner.choiceSlots;
        switch (press) {
            case PRESS_OK: choose(row); break;
            // The cursor goes to what Cancel does: -2 with its own branch, else the option it picks (2.22 FUN_00450200,
            // DAT_00a1403c). It stays there until the next choice shows, 5 frames when it comes at once.
            case PRESS_CANCEL: if (choiceCancel) { if (choiceOwner != null) row = choiceOwner.cancelRow(); slots = null; choose(-1); } break;
            case PRESS_TAP: if (windowRow >= 0 && windowRow < choiceItems.length) choose(row = windowRow); break;
            // 2.22 FUN_004c35c0: row 98/99 (+2 = 100/101) with the same sound as Cancel (DAT_00a18a60).
            case PRESS_LEFT: if ((keys & 0x100) != 0) { systemSound(2); chooseSpecial(Interpreter.CHOICE_LEFT_KEY); row = 98; } break;
            case PRESS_RIGHT: if ((keys & 0x200) != 0) { systemSound(2); chooseSpecial(Interpreter.CHOICE_RIGHT_KEY); row = 99; } break;
            case PRESS_UP: case PRESS_DOWN:
                row = choiceIndex = (choiceIndex + (press == PRESS_UP ? -1 : 1) + choiceItems.length) % choiceItems.length;
                systemSound(1);
                game.announceForAccessibility(WolfUi.plain(choiceItems[choiceIndex]));
                break;
        }
        // Sys20 counts the options with no row too. It is
        choiceCursor = slots != null && row < slots.length ? slots[row] : row; // still read the frame after closing; -1 from the next one on
    }

    void runMainPhase() {
        if (main != null && !transition.holds(frameCount)) main.frame(); // its wait stands still too (mainwait)
        if (main != null) { runInterpreter(main); mainEnded(); }
        if (main == null && !mainDialogOpen() && !transition.holds(frameCount) && !autorunHeld() && reservedCommon >= 0) {
            int id = reservedCommon; reservedCommon = -1;
            // In WOLF 3, starting a reserved common event clears pending map event marks.
            if (wolf3()) for (Actor a : actors.values()) a.startRequested = false;
            if (commonById.containsKey(id)) startCommon(id, false);
        }
        try { runTouchedEvents(); }
        catch (Exception ex) { touchedEvents.clear(); fatal(ex); return; }
        if (main != null) leftContact.clear();
        if (main == null && !mainDialogOpen() && !confirmedEvents.isEmpty()) {
            try { runConfirmedEvents(); }
            catch (Exception ex) { confirmedEvents.clear(); fatal(ex); return; }
        }
        // An automatic event that ends goes again in the same frame, as many times as fit in the command budget
        // (40 runs in one frame, 2.0x/2.27/3.69). Automatic commons do the same: each time the
        // eligible map event goes first, then the common with the lowest number (2.22 FUN_0044ed30).
        while (main == null && !mainDialogOpen() && !transition.holds(frameCount) && !autorunHeld() && startAutorun() && main == null) {
            frameCommands += AUTORUN_COST;
            if (frameCommands >= commandBudget()) { autorunFrom = frameCount + budgetWait(); frameCommands = 0; }
        }
    }

    /** First frame that can start an autorun again when the command budget ran out. */
    long autorunFrom;
    boolean autorunHeld() { return autorunFrom > frameCount && autorunFrom <= frameCount + 5; } // the frame counter restarts
    /** Frame of a 173 that ended the main event: the next one is chosen in it, and characters already stand still for it, but
     * its commands begin on the next frame (2.22 FUN_0045d2f0 -> FUN_0044ed30;). */
    private long turnHeldAt = -1;
    private boolean beginMain() {
        if (turnHeldAt != frameCount) return true;
        main.waitFrames = 1;
        return false;
    }
    private int budgetWait() { return wolf3() ? 3 : 5; }
    /** What choosing the next autorun counts against the budget, so that one that never waits cannot stall the phone. */
    static final int AUTORUN_COST = 200;

    /** False when there is no autorun to start. */
    boolean startAutorun() {
        try {
            // Pages are chosen from the variables as they are NOW: the event that just ended may have changed them in
            // this same frame (Misao's classroom intro, event 33, ends with V8 = 1, which hands over to event 0; with the
            // pages from the start of the frame it was started again, so the intro repeated forever).
            refreshPages(); sampleCommons();
            if (reservedCommon >= 0) {
                int id = reservedCommon; reservedCommon = -1;
                if (wolf3()) for (Actor a : actors.values()) a.startRequested = false;
                if (commonById.containsKey(id)) { startCommon(id, false); return true; }
            }
            for (Actor a : actors.values()) {
                if (!a.startRequested) continue;
                a.startRequested = false;
                if (a.erased || a.fadeTotal >= 0 || a.page == null || haltedMap.contains(a.id)) continue;
                startEvent(a, true);
                return true;
            }
            // Map autorun events come before autorun common events (with both eligible
            // the common one starts only after the map event erased itself).
            for (Actor a : actors.values()) {
                if (a.erased || a.fadeTotal >= 0 || a.page == null || a.page.getInt("trigger") != 1 || haltedMap.contains(a.id)) continue;
                startEvent(a, true);
                return true;
            }
            for (int i = 0; i < autorunEvents.length(); i++) {
                JSONObject ce = autorunEvents.getJSONObject(i);
                int id = ce.getInt("id");
                if ((ce.optInt("condition") & 15) == 1 && !haltedCommon.contains(id) && EventScheduler.active(ce, memory, mapId)) { startCommon(id, true); return true; }
            }
        } catch (Exception e) { fatal(e); }
        return false;
    }

    void startCommon(int id, boolean autorun) {
        JSONObject ce = commonById.get(id);
        if (Interpreter.TRACE != null) Interpreter.TRACE.accept("START común " + id + " " + ce.optString("name") + (autorun ? " (autoejecución)" : " (reservado)"));
        try {
            main = new Interpreter(this, "Común " + id + " " + ce.optString("name"), false, ce.getJSONArray("commands"), new Memory.Ctx(mapId, -1, id));
            mainCommon = autorun ? id : -1; mainAutorun = -1;
            if (!beginMain()) return;
            runInterpreter(main);
            mainEnded();
        } catch (Exception e) { fatal(e); }
    }

    void startEvent(Actor a, boolean autorun) throws Exception {
        if (Interpreter.TRACE != null) Interpreter.TRACE.accept("START evento " + a.id + " " + a.event.optString("name") + (autorun ? " (autoejecución)" : ""));
        main = new Interpreter(this, map.getString("file") + " / " + a.event.optString("name") + " (" + a.id + ")", false, a.page.getJSONArray("commands"), eventCtx(a.id));
        mainCommon = -1; mainAutorun = autorun ? a.id : -1;
        speaker = null;
        if (!autorun) { // it turns to the hero (2.22 FUN_0044ed30 -> 00486dd0)
            speaker = a;
            if (!a.spoken) { a.spokenFrom = a.direction; faceTo(a, RouteDirections.face(a.x - nearX(hero.x, a.x), a.y - nearY(hero.y, a.y))); a.spoken = true; }
        }
        if (!beginMain()) return;
        runInterpreter(main);
        mainEnded();
    }

    /** The map event running in the main context when the hero started it. */
    private Actor speaker;

    /** An automatic event that ends, on the map or common, leaves the main context to the next one in this same frame. */
    private void mainEnded() {
        if (main == null || !main.finished()) return;
        if (main.turnSpent) turnHeldAt = frameCount;
        if (speaker != null && speaker.spoken) { // and back, unless it stepped or changed its page meanwhile (2.22 00487280)
            speaker.spoken = false;
            if ((speaker.flags() & 4) == 0 && speaker.spokenFrom != 0) speaker.direction = speaker.spokenFrom;
        }
        speaker = null;
        main = null; mainCommon = mainAutorun = -1;
    }

    private boolean[] commonsOn = new boolean[0]; // parallel common events whose trigger holds, in parallelEvents' order
    private void sampleCommons() throws Exception { commonsOn = EventScheduler.sampleCommons(memory, mapId, parallelEvents, parallelCommon); }

    void runParallelCommon() {
        try {
            if (main == null) sampleCommons();
            EventScheduler.runCommons(this, mapId, parallelEvents, commonsOn, parallelCommon, haltedCommon, this::runInterpreter);
        } catch (Exception e) { fatal(e); }
    }

    void runParallelMap() {
        try {
            for (Actor a : new ArrayList<>(actors.values())) {
                updateEvent(a, frameCount);
                if (a.erased || a.fadeTotal >= 0 || a.page == null || a.page.getInt("trigger") != 2 || haltedMap.contains(a.id)) { parallelMap.remove(a.id); continue; }
                Interpreter in = parallelMap.get(a.id);
                if (in == null) {
                    in = new Interpreter(this, map.getString("file") + " / paralelo " + a.event.optString("name") + " (" + a.id + ")", true, a.page.getJSONArray("commands"), eventCtx(a.id));
                    parallelMap.put(a.id, in);
                }
                runInterpreter(in);
                if (in.finished()) parallelMap.remove(a.id);
            }
        } catch (Exception e) { fatal(e); }
    }

    private Interpreter runningNow;
    void runInterpreter(Interpreter in) {
        int left = commandBudget() - frameCommands;
        if (left <= 0) return;
        // While a transition set with "Wait" runs, no event runs (2.22 FUN_0044ef40: running && wait flag -> return).
        if (transition.holds(frameCount)) return;
        try {
            int ran; runningNow = in;
            try { ran = in.run(left); } finally { runningNow = null; }
            frameCommands += ran;
            // The event that runs the shared counter past the limit waits 5 frames and the counter restarts at 0
            // (2.22 FUN_0044ef40: "if (500000 < counter) { counter = 0; ...; wait = 5; }"). Measured: 100000 loop
            // iterations take 5 frames, 200000 take 10.
            if (ran >= left && !in.finished()) { in.waitFrames = budgetWait(); frameCommands = 0; } // 3 in 3.69
        }
        catch (Interpreter.Unsupported u) { failed(in, u.code, u.getMessage()); }
        catch (Exception e) { Log.e(TAG, "Interpreter", e); failed(in, -1, e.toString(), e); }
    }

    void failed(Interpreter in, int code, String reason) { failed(in, code, reason, null); }
    private void failed(Interpreter in, int code, String reason, Exception cause) {
        String detail = in.location() + " · comando " + code + "\n" + reason;
        ErrorLog.add("Evento detenido", detail, cause);
        record("Detenido: comando " + code + " · " + reason);
        Log.w(TAG, detail);
        if (in.background) {
            for (Map.Entry<Integer, Interpreter> e : parallelCommon.entrySet()) if (e.getValue() == in) haltedCommon.add(e.getKey());
            for (Map.Entry<Integer, Interpreter> e : parallelMap.entrySet()) if (e.getValue() == in) haltedMap.add(e.getKey());
            in.abort();
            return;
        }
        in.blocked = true; uiBlocked = true;
        showFailed(in, detail);
    }

    private void showFailed(Interpreter in, String detail) {
        sheet.show(WebSheet.notice("error", T("Evento detenido", "Event stopped"),
                T("Wolfrium no pudo ejecutar esta instrucción. Si omites el evento, podrías perder parte de la escena o impedir que avance la partida.",
                  "Wolfrium could not run this instruction. Skipping the event may lose part of the scene or stop the game from progressing."),
                detail, T("report|Ver registro|ghost", "report|View log|ghost"), T("title|Volver al título|ghost", "title|Back to title|ghost"), T("skip|Continuar sin este evento|primary", "skip|Continue without this event|primary")), a -> {
            if ("report".equals(a.optString("id"))) { if (a.optBoolean("closed")) ErrorLog.show(this, sheet, () -> showFailed(in, detail)); return; }
            uiBlocked = false;
            if ("skip".equals(a.optString("id"))) {
                if (mainCommon >= 0) haltedCommon.add(mainCommon);
                if (mainAutorun >= 0) haltedMap.add(mainAutorun);
                if (main == in) { main = null; mainCommon = mainAutorun = -1; }
            } else restart();
            immersive();
        });
    }

    void record(String issue) { if (issues.merge(issue, 1, Integer::sum) == 1) Log.i(TAG, issue); }

    // ---------------------------------------------------------------- Interpreter.Host

    @Override public Memory memory() { return memory; }
    @Override public JSONObject commonEvent(int id) { return commonById.get(id); }
    @Override public boolean isCurrentMap(int id) { return id == mapId; }
    @Override public int commonEventCount() { return commonEvents == null ? 0 : commonEvents.length(); }
    /**
     * Call by name: exact name first; otherwise a unique event whose name ends with it (games call
     * "ﾃﾞﾊﾞｺﾓ★X" events as "X", which the PC player accepts).
     */
    android.speech.tts.TextToSpeech speech;

    /** WOLF 3.6 Set String special codes. MS_VOICE_PLAY (Windows SAPI voice) is spoken with Android text-to-speech. */
    @Override public String specialCode(String code) throws Interpreter.Unsupported {
        // Manual "文字列操作の隠しコード" (04ev_string_specialcode): a missing "<<" or ">>" is returned as an error string.
        if (!code.startsWith("<<")) return "<<Error>> Missing \"<<\"";
        if (code.indexOf(">>") < 0) return "<<Error>> Missing \">>\"";
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("(?s)<<([A-Z_]+)([^>]*)>>(.*)").matcher(code);
        if (!m.matches()) throw new Interpreter.Unsupported(122, "Código especial no reconocido");
        String name = m.group(1), params = m.group(2), text = m.group(3);
        switch (name) {
            case "GET_FILE_EXIST": return gameFileExists(text, false) ? "1" : "0";
            case "GET_DIRECTORY_EXIST": return gameFileExists(text, true) ? "1" : "0";
            case "GET_FILENAME_FROM_PICTURE": {
                Pictures.Pic p = pics.map.get(leadingInt(text));
                return p == null ? "<<NotFound>>" : p.source;
            }
            case "GET_IMAGE_SIZE": {
                Bitmap b = bitmap(text);
                return b == null ? "<<NotFound>>" : b.getWidth() + "\n" + b.getHeight();
            }
            case "GET_IMAGE_ARGB_X": {
                // <<GET_IMAGE_ARGB_X=x/Y=y>>file: "opacity(newline)R(newline)G(newline)B".
                java.util.regex.Matcher xy = java.util.regex.Pattern.compile("=(-?\\d+)/Y=(-?\\d+)").matcher(params);
                if (!xy.find()) return "<<Error>> Missing Y";
                Bitmap b = bitmap(text);
                if (b == null) return "<<NotFound>>";
                int x = Integer.parseInt(xy.group(1)), y = Integer.parseInt(xy.group(2));
                if (x < 0 || y < 0 || x >= b.getWidth() || y >= b.getHeight())
                    return "<<X_Y_Over>> maxX=" + (b.getWidth() - 1) + " maxY=" + (b.getHeight() - 1);
                int c = b.getPixel(x, y);
                return Color.alpha(c) + "\n" + Color.red(c) + "\n" + Color.green(c) + "\n" + Color.blue(c);
            }
            case "GET_MAPEVENT_ID_FROM_NAME": {
                int found = -1; // several with the name: the largest ID (manual)
                for (Actor a : actors.values()) if (a != hero && a.event != null && text.equals(a.event.optString("name"))) found = Math.max(found, a.id);
                return String.valueOf(found);
            }
            case "GET_MAPEVENT_NAME_FROM_ID": {
                Actor a = actors.get(leadingInt(text));
                return a == null || a.event == null ? "<<NotFound>>" : a.event.optString("name");
            }
            case "GET_MAPEV_FILENAME": {
                Actor a = actors.get(leadingInt(text));
                if (a == null) return "<<NotFound>>";
                return a != hero && a.graphic == null && a.page != null && graphicOf(a).isEmpty() && a.page.optLong("chip", NO_CHIP) != NO_CHIP
                        ? "<TILE>" + (a.page.optInt("chip") + 32) : graphicOf(a);
            }
            case "GET_COMMONEVENT_NAME_FROM_ID": {
                JSONObject ce = commonById.get(leadingInt(text));
                return ce == null ? "<<NotFound>>" : ce.optString("name");
            }
            case "GET_STRING_WIDTH_COUNT": return String.valueOf(textWidth(text));
            case "CUT_STRING_WIDTH_COUNT": {
                int limit = leadingInt(params.replaceFirst("^=", "")), w = 0, i = 0;
                StringBuilder out = new StringBuilder();
                while (i < text.length()) {
                    int cp = text.codePointAt(i), n = Character.charCount(cp);
                    int cw = cp == '\r' || cp == '\n' ? 0 : charWidth(cp);
                    if (w + cw > limit) break;
                    w += cw; out.appendCodePoint(cp); i += n;
                }
                return out.toString();
            }
            case "GET_STRING_BYTE_COUNT": return String.valueOf(encodeGameText(text).length);
            case "CUT_STRING_": {
                // <<CUT_STRING_a_b>>: bytes a to b; a cut inside a character extends to its end (manual).
                String[] ab = params.split("_");
                if (ab.length < 2) return "<<Error>> Missing number";
                int from = leadingInt(ab[0]), to = leadingInt(ab[1]);
                StringBuilder out = new StringBuilder();
                for (int i = 0, at = 0; i < text.length() && at < to; ) {
                    int cp = text.codePointAt(i), n = Character.charCount(cp);
                    if (at >= from) out.appendCodePoint(cp);
                    at += encodeGameText(text.substring(i, i + n)).length; i += n;
                }
                return out.toString();
            }
            case "CUT_LINE_STRING_": {
                String[] ab = params.split("_");
                if (ab.length < 2) return "<<Error>> Missing number";
                String[] lines = text.split("\r?\n", -1);
                int from = Math.max(0, leadingInt(ab[0])), to = Math.min(lines.length - 1, leadingInt(ab[1]));
                if (from > to) return "";
                return String.join("\n", java.util.Arrays.asList(lines).subList(from, to + 1));
            }
            case "GET_COMMONEVENT_ID_FROM_NAME": return String.valueOf(commonEventId(text));
            case "MS_VOICE_PLAY": {
                if (dryRun) return null;
                float speed = 1, volume = 1; Locale locale = Locale.getDefault();
                for (String p : params.split("/")) {
                    String[] kv = p.split("=", 2);
                    if (kv.length < 2) continue;
                    try {
                        if (kv[0].equals("SPEED")) speed = Float.parseFloat(kv[1]);
                        else if (kv[0].equals("VOL")) volume = Integer.parseInt(kv[1]) / 100f;
                    } catch (NumberFormatException ignored) {}
                    if (kv[0].equals("VOICE")) locale = kv[1].contains("Japanese") ? Locale.JAPANESE : kv[1].contains("English") ? Locale.US : locale;
                }
                final float rate = speed, vol = volume; final Locale lang = locale;
                Runnable say = () -> {
                    speech.setLanguage(lang); speech.setSpeechRate(rate);
                    Bundle b = new Bundle(); b.putFloat(android.speech.tts.TextToSpeech.Engine.KEY_PARAM_VOLUME, vol);
                    speech.speak(text, android.speech.tts.TextToSpeech.QUEUE_FLUSH, b, "wolf");
                };
                if (speech == null) speech = new android.speech.tts.TextToSpeech(this, status -> { if (status == android.speech.tts.TextToSpeech.SUCCESS) say.run(); });
                else say.run();
                return null;
            }
            case "GET_TITLE": return config == null ? "" : config.optString("title");
            case "GET_TITLE_PLUS": return titlePlus();
            case "GET_ISNUMBER_CDB_ITEM": case "GET_ISNUMBER_UDB_ITEM": case "GET_ISNUMBER_SDB_ITEM": {
                Memory.Database db = memory.db["UCS".indexOf(name.charAt(13))];
                java.util.regex.Matcher t = java.util.regex.Pattern.compile("/TYPE=([^/]*)").matcher(params), f = java.util.regex.Pattern.compile("/ITEM=([^/]*)").matcher(params);
                if (!t.find()) return "-1 <<Error>> Not found \"/TYPE=\"";
                int type = leadingInt(t.group(1)), types = db == null ? 0 : db.properties.size();
                if (type < 0 || type >= types) return "-1 <<Error>> Type Overflow: max=" + (types - 1);
                if (!f.find()) return "<<Error>> Not found \"/ITEM=\"";
                int item = leadingInt(f.group(1)); int[] kinds = db.properties.get(type);
                if (item >= kinds.length) return "-1 <<Error>> Item Overflow: max=" + (kinds.length - 1);
                return item < 0 || kinds[item] / 1000 == 1 ? "1" : "0";
            }
            case "GET_TYPENUM_CDB": case "GET_TYPENUM_UDB": case "GET_TYPENUM_SDB": {
                Memory.Database db = memory.db["UCS".indexOf(name.charAt(12))];
                return String.valueOf(db == null ? 0 : db.properties.size());
            }
            case "FIND_PATH_DIR": return findPath(params);
            case "GET_SOUNDTIME": return String.valueOf(soundLength(text));
            case "AUTO_RETURN_STRING_WIDTH_COUNT": return autoReturn(text, leadingInt(params.replaceFirst("^=", "")));
            case "MAKE_EVENT_X": return makeEvent(params, text);
            case "DELETE_EVENT_ID": return deleteMadeEvent(leadingInt(text));
            case "SET_EVENT_NAME_ID": {
                Actor a = actors.get(leadingInt(params.replaceFirst("^=", "")));
                if (a == null || a.event == null) return "<<NotFound>>";
                if (!dryRun) try { a.event = shallow(a.event).put("name", text); } catch (org.json.JSONException e) { throw new IllegalStateException(e); }
                return "1 <<OK>>";
            }
            // Codes GamePro 3.714 knows and Wolfrium does not run yet; any other "<<...>>" comes back as it was written (codes37).
            case "GET_TILE_FILENAME": case "GET_MAPEV_FILENAME_WITH_LAYER": case "AUTO_RETURN_STRING_WIDTH_PX": case "LOAD_CHECK_WOLFX_FILE":
            case "GET_XY_LIST": case "GET_XYN_LIST": case "GET_MS_VOICE_LIST": case "GET_MS_VOICE_PLAYING": case "DELETE_SAVE_CACHE":
                throw new Interpreter.Unsupported(122, "Código especial " + name);
            default:
                if (name.startsWith("LOAD_IMAGE") || name.startsWith("SAVE_PNG"))
                    throw new Interpreter.Unsupported(122, "Código especial " + name);
                return code;
        }
    }

    private String titlePlus;
    private String titlePlus() {
        if (titlePlus == null) titlePlus = gameDir == null ? "" : WolfImporter.titleSuffix(gameDir);
        return titlePlus;
    }

    private final HashMap<String, Integer> soundLengths = new HashMap<>();
    /** GET_SOUNDTIME: milliseconds of a sound given from Data/ (without that folder it is not found), -1 if there is none. */
    private int soundLength(String file) {
        String path = file.replace('\\', '/');
        if (!path.regionMatches(true, 0, "Data/", 0, 5) || !gameFileExists(path, false)) return -1;
        Integer known = soundLengths.get(path);
        if (known != null) return known;
        if (dryRun) return 0;
        int ms = -1;
        android.media.MediaMetadataRetriever r = new android.media.MediaMetadataRetriever();
        try {
            r.setDataSource(cached(path.substring(5)).getAbsolutePath());
            ms = Integer.parseInt(r.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_DURATION));
        } catch (Exception e) {
            MovieFile film = null;
            if (MovieClock.isMovie(path)) try { film = MovieFile.open(cached(path.substring(5))); } catch (IOException ignored) {}
            if (film != null) { ms = film.length; film.close(); } else Log.w(TAG, "Duración de " + path, e);
        }
        finally { try { r.release(); } catch (Exception ignored) {} }
        soundLengths.put(path, ms);
        return ms;
    }

    /** AUTO_RETURN_STRING_WIDTH_COUNT: a break before the character that passes the width, even the first one of a line (codes37). */
    static String autoReturn(String text, int limit) {
        if (limit <= 0) return text;
        StringBuilder out = new StringBuilder();
        for (int i = 0, w = 0; i < text.length(); ) {
            int cp = text.codePointAt(i); i += Character.charCount(cp);
            if (cp == '\r' || cp == '\n') { out.appendCodePoint(cp); w = 0; continue; }
            if (w + charWidth(cp) > limit) { out.append('\n'); w = 0; }
            w += charWidth(cp); out.appendCodePoint(cp);
        }
        return out.toString();
    }

    private static JSONObject shallow(JSONObject o) throws org.json.JSONException {
        JSONObject out = new JSONObject();
        for (Iterator<String> k = o.keys(); k.hasNext(); ) { String key = k.next(); out.put(key, o.get(key)); }
        return out;
    }

    /** <<MAKE_EVENT_X=x/Y=y/options>>graphic: a new event on this map until the hero leaves it; its ID, or an error
     * (manual, and GamePro 3.717: to makeI). The converted map is not touched: it is kept for later visits. */
    private String makeEvent(String params, String graphic) {
        HashMap<String, String> o = new HashMap<>();
        for (String part : ("X" + params).split("/")) { String[] kv = part.split("=", 2); o.put(kv[0].trim(), kv.length > 1 ? kv[1] : ""); }
        if (!o.containsKey("Y")) return "<<Error>> Missing \"/Y=\"";
        int id = 0;
        if (o.containsKey("ID")) { id = leadingInt(o.get("ID")); if (id < 0 || actors.containsKey(id)) return "<<Error>> Invalid ID"; }
        else while (actors.containsKey(id)) id++;
        int shade = leadingInt(o.getOrDefault("SHADE", "0"));
        if (shade < 0 || shade > 255) return "<<Error>> SHADE Limit 0-255";
        long chip = NO_CHIP;
        if (graphic.startsWith("<TILE>")) {
            chip = leadingInt(graphic.substring(6)) - 32; graphic = "";
            if (chip < 0) return "<<Error>>  <TILE> must be >= 32";
        }
        if (actors.size() >= 10000) return "<<Error>> Events Limit 10000";
        if (dryRun) return String.valueOf(id);
        try {
            Actor from = o.containsKey("COPY") ? actors.get(leadingInt(o.get("COPY"))) : null;
            JSONObject event;
            if (from != null && from.event != null) {
                event = shallow(from.event);
                JSONArray pages = event.getJSONArray("pages"), own = new JSONArray();
                for (int i = 0; i < pages.length(); i++) own.put(pages.get(i));
                event.put("pages", own);
            } else {
                JSONArray never = new JSONArray(Arrays.asList(0, 0, 0, 0));
                event = new JSONObject().put("name", "").put("pages", new JSONArray().put(new JSONObject()
                    .put("chip", NO_CHIP).put("graphic", "").put("shadow", 0).put("blend", 0).put("flags", heroSquare || o.containsKey("1X1SIZE") ? 0x23 : 3).put("trigger", 0).put("opacity", 255)
                    .put("direction", 2).put("frame", 1).put("collision", new JSONArray(Arrays.asList(0, 0))).put("movement", new JSONArray(Arrays.asList(3, 3, 3, 0)))
                    .put("route", new JSONArray()).put("routeFlags", 0).put("commands", new JSONArray())
                    .put("conditions", never).put("conditionVariables", never).put("conditionValues", never)));
            }
            JSONArray pages = event.getJSONArray("pages");
            for (int i = 0; i < pages.length(); i++) {
                JSONObject p = shallow(pages.getJSONObject(i));
                if (chip != NO_CHIP || !graphic.isEmpty()) p.put("chip", chip).put("graphic", graphic.replace('\\', '/'));
                if (o.containsKey("TR")) { int t = leadingInt(o.get("TR")); p.put("trigger", t == 2 ? 3 : t == 3 ? 4 : 0); }
                if (o.containsKey("SHADE")) p.put("shadow", shade);
                if (o.containsKey("EXTEND")) {
                    String[] xy = o.get("EXTEND").split(",");
                    p.put("collision", new JSONArray(Arrays.asList(leadingInt(xy[0]), xy.length > 1 ? leadingInt(xy[1]) : 0)));
                }
                pages.put(i, p);
            }
            int unit = o.containsKey("HALF") ? 1 : 2;
            int x = leadingInt(o.get("X")) * unit, y = leadingInt(o.get("Y")) * unit;
            Actor a = new Actor(id);
            a.made = true; a.event = event.put("id", id).put("x", x / 2).put("y", y / 2);
            a.x = x; a.y = y; a.oldX = x; a.oldY = y; a.full = !halfStep;
            actors.put(id, a);
            refreshPage(a);
            game.invalidate();
        } catch (RuntimeException e) { throw e; } catch (Exception e) { throw new IllegalStateException(e); }
        return String.valueOf(id);
    }

    /** <<DELETE_EVENT_ID>>n: only an event made above that runs nothing. */
    private String deleteMadeEvent(int id) {
        Actor a = actors.get(id);
        if (a == null) return "<<NotFound>>";
        if (!a.made) return "<<CanNotDelete>> Not <<MAKE_EVENT..>> Event";
        JSONArray pages = a.event.optJSONArray("pages");
        if (pages.length() > 1) return "<<CanNotDelete>> Multiple pages exist";
        JSONObject p = pages.optJSONObject(0); JSONArray commands = p.optJSONArray("commands");
        for (int i = 0; commands != null && i < commands.length(); i++) if (commands.optJSONObject(i).optInt("code") != 0) return "<<CanNotDelete>> Event contains commands";
        int t = p.optInt("trigger");
        if (t == 1 || t == 2) return "<<CanNotDelete>> Invalid trigger";
        if (!dryRun) { actors.remove(id); game.invalidate(); }
        return "1 <<OK>>";
    }

    static String wildcard(String glob) {
        StringBuilder b = new StringBuilder();
        for (char c : glob.toCharArray()) b.append(c == '*' ? "[^/]*" : c == '?' ? "[^/]" : java.util.regex.Pattern.quote(String.valueOf(c)));
        return b.toString();
    }
    static int leadingInt(String s) {
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("^\\s*(-?\\d+)").matcher(s);
        try { return m.find() ? Integer.parseInt(m.group(1)) : 0; } catch (NumberFormatException e) { return 0; }
    }
    /** Width of the manual's special codes: half-width 1, full-width 2. */
    static int charWidth(int cp) { return cp < 0x80 || (cp >= 0xFF61 && cp <= 0xFF9F) ? 1 : 2; }
    /** GET_STRING_WIDTH_COUNT: newlines and special characters do not count; "\\\\" counts 1. */
    static int textWidth(String text) {
        String plain = text.replace("\\\\", "\u0001").replaceAll("\\\\[A-Za-z_]+(\\[[^\\]]*\\])?", "").replaceAll("[\r\n]", "");
        int w = 0;
        for (int i = 0; i < plain.length(); ) { int cp = plain.codePointAt(i); w += cp == 1 ? 1 : charWidth(cp); i += Character.charCount(cp); }
        return w;
    }

    /** Every folder that holds a packaged file, lower case ("data", "data/picture"...); built once per file list. */
    private HashSet<String> dataFolders;
    private int dataFoldersOf = -1;
    private HashSet<String> dataFolders() {
        if (dataFolders != null && dataFoldersOf == assetPaths.size()) return dataFolders;
        HashSet<String> found = new HashSet<>();
        for (String p : assetPaths.keySet())
            for (int cut = p.lastIndexOf('/'); cut > 0 && found.add(p.substring(0, cut)); cut = p.lastIndexOf('/', cut - 1)) { }
        dataFoldersOf = assetPaths.size();
        return dataFolders = found;
    }

    /**
     * GET_FILE_EXIST / GET_DIRECTORY_EXIST: the path is relative to the game folder ("Data/...", "Save/..."), case
     * ignored as on Windows; "?" and "*" are wildcards; a trailing "/" or "\\" gives 0. A folder counts as a file
     * for GET_FILE_EXIST; GET_DIRECTORY_EXIST accepts folders only.
     */
    boolean gameFileExists(String raw, boolean directoryOnly) {
        String path = raw.replace('\\', '/');
        if (path.isEmpty() || path.endsWith("/") || path.contains("..")) return false;
        boolean wild = path.contains("*") || path.contains("?");
        if (path.regionMatches(true, 0, "Data/", 0, 5)) {
            String key = path.toLowerCase(Locale.ROOT), rx = wild ? wildcard(key) : null;
            // A portrait asks for each of its layers (Clumsy Witch Seris: 13 questions over 20,760 files after every talk).
            if (!wild) return !directoryOnly && assetPaths.containsKey(key) || dataFolders().contains(key);
            for (String p : assetPaths.keySet()) {
                // Folders: every parent of a packaged file.
                for (int cut = p.indexOf('/'); cut > 0; cut = p.indexOf('/', cut + 1)) {
                    String dir = p.substring(0, cut);
                    if (dir.matches(rx)) return true;
                }
                if (!directoryOnly && p.matches(rx)) return true;
            }
            return false;
        }
        List<String> beside = besideData();
        if (beside != null) for (String p : beside) {
            boolean dir = p.endsWith("/");
            String name = dir ? p.substring(0, p.length() - 1) : p;
            if ((dir || !directoryOnly) && (wild ? name.toLowerCase(Locale.ROOT).matches(wildcard(path.toLowerCase(Locale.ROOT))) : name.equalsIgnoreCase(path))) return true;
        }
        File base = path.regionMatches(true, 0, "Save/", 0, 5) ? saveFile(path) : gameDir == null ? null : new File(new File(gameDir, "root"), path);
        if (base == null) return false;
        if (!wild) return directoryOnly ? base.isDirectory() : base.exists();
        File parent = base.getParentFile();
        String[] names = parent == null ? null : parent.list();
        String leaf = wildcard(path.substring(path.lastIndexOf('/') + 1).toLowerCase(Locale.ROOT));
        if (names != null) for (String n : names) if (n.toLowerCase(Locale.ROOT).matches(leaf) && (!directoryOnly || new File(parent, n).isDirectory())) return true;
        return false;
    }

    @Override public int commonEventId(String name) {
        Integer exact = commonByName.get(name);
        if (exact != null) return exact;
        int found = -1;
        for (Map.Entry<String, Integer> e : commonByName.entrySet())
            if (!name.isEmpty() && e.getKey().endsWith(name)) { if (found >= 0) return -1; found = e.getValue(); }
        if (found >= 0) { approximate(300, "Llamada por nombre por sufijo: " + name); commonByName.put(name, found); }
        return found;
    }
    @Override public JSONArray mapEventPage(int eventId, int page) {
        if (dryRun) return new JSONArray();
        Actor a = actors.get(eventId);
        if (a == null) return null;
        // A negative page runs the page active now (Game.exe 2.22 FUN_0045d6b0).
        if (page < 0) return a.page == null ? null : a.page.optJSONArray("commands");
        JSONArray pages = a.event.optJSONArray("pages");
        return pages == null || page < 0 || page >= pages.length() ? null : pages.optJSONObject(page).optJSONArray("commands");
    }

    /**
     * Show Message as the WOLF player does it (manual: Show Message, System Variables 0-12, System Strings 25-27):
     * the engine only types the text; windows and faces belong to the game's base system. "@N" on the first line
     * sets system variable 0 (face number). Text goes at system variables 1/2 (top-left; -1 = default), typed at
     * system variable 9 characters per second after system variable 10 frames.
     */
    @Override public boolean dialogFree() { return dryRun || !dialogOpen(); }
    @Override public boolean modernText() { return compatibility.wolf3Format; }
    @Override public boolean message(Interpreter in, String text) {
        if (dryRun) return true;
        if (dialogOpen()) return false;
        Memory.Ctx ctx = eventCtx(-1);
        lastMessage = text;
        messageOwner = in;
        // The parallel window event can reposition the message during Sys10.
        msgX = memory.get(9000001, ctx); msgY = memory.get(9000002, ctx);
        boolean doubled = SW == 320 && SH == 240;
        JSONArray faces = config.optJSONArray("fonts");
        String face = faces == null || ui.fonts[0] == null || ui.fonts[0].equals(Typeface.SANS_SERIF)
                ? "" : GameFonts.key(faces.optString(0,""));
        msgLayout = WolfText.layout(text, ui.paint, textEnv, memory.get(9000008, ctx) > 0 ? memory.get(9000008, ctx) : ui.font,
            letterPadding(), messageLineSpacing(), 0, null, doubled, face, compatibility);
        msgLayout.msGothicMessage = msGothicMessages;
        msgStep = msgShown = 0; msgBudget = msgUsed = 0; msgInstant = msgPaused = msgClose = msgCloseSeen = false;
        msgSpeed = memory.get(9000009, ctx);
        capFirstSpeed();
        msgWait = Math.max(0, memory.get(9000010, ctx));
        msgPositionPending = msgWait > 0;
        message = Collections.singletonList(text); messageOpen = messageForced = false; windowPress = 0;
        game.announceForAccessibility(WolfUi.plain(text));
        return true;
    }

    /**
     * Show Message line spacing in game pixels. Measured in Misao's Game.exe (Game.dat
     * spacing 0/6/14 -> 20/26/34 window px with a 10 px font): a 320x240 game is shown in a 640x480 window where the
     * font is doubled but the Game.dat spacing is added in window pixels, i.e. half of it in game pixels.
     */
    float messageLineSpacing() {
        int spacing = config.optInt("lineSpacing", 3);
        // 320x240, 12 px font, spacing 0/6/14: 3.271 yields 24/30/38,
        // 3.691 yields 24/36/52 in the doubled client area.
        return compatibility.pictureGap(spacing);
    }

    WolfText.Layout msgLayout;
    int msgStep, msgShown, msgWait, msgX, msgY;
    boolean msgPositionPending;
    double msgBudget, msgSpeed; int msgUsed; // units of text that have come, and those already on screen
    boolean msgInstant, msgPaused, msgClose, msgCloseSeen;
    String lastMessage = "";

    final WolfText.Env textEnv = new WolfText.Env() {
        public int color(int i) { return ui.colors[Math.max(0, Math.min(ui.colors.length - 1, i))]; }
        public Bitmap icon(int n) { return ui.icons == null ? null : ui.icons.apply(n); }
        public Bitmap image(String path) { return bitmap(path); }
        public Typeface font(int n) { return n >= 1 && n <= 3 ? ui.fonts[n] : null; }
        public int shadow() { return memory.get(9000021, eventCtx(-1)); }
        public int rubySize() { return memory.get(9000023, eventCtx(-1)); }
    };

    boolean msgDone() { return msgLayout == null || msgStep >= msgLayout.steps.size(); }

    /** The first frame never runs past the first \\sp of the text (2.22 FUN_0049b230; s10, s0s10). */
    private void capFirstSpeed() {
        int bytes = 1;
        for (WolfText.Step s : msgLayout.steps) {
            if (s.kind == WolfText.SPEED) { msgSpeed = Math.max(1, Math.min(msgSpeed, bytes * 30.0 / FrameStep.step)); return; }
            bytes += s.kind == WolfText.GLYPH || s.kind == WolfText.BREAK ? Pictures.Typing.units(s, compatibility, false) : 3; // a code is 3 bytes in the player's own text
        }
    }

    /** Types the message by one logic frame. reveal: show everything up to the next \! (Confirm while typing). */
    void typeMessage(boolean reveal) {
        if (message == null || msgLayout == null || msgPaused) return;
        boolean waited = !reveal && msgWait > 0;
        if (waited && (msgWait -= FrameStep.step) > 0) return;
        if (msgPositionPending) {
            Memory.Ctx ctx = eventCtx(-1);
            msgX = memory.get(9000001, ctx);
            msgY = memory.get(9000002, ctx);
            msgPositionPending = false;
        }
        // Sys9 / 30 bytes per frame; at 0 no text comes until a press, unlike \\sp[0] (2.22 FUN_004c2d50).
        if (!reveal && !waited) msgBudget = Math.min(50000000, msgBudget + FrameStep.step * msgSpeed / 30);
        List<WolfText.Step> steps = msgLayout.steps;
        while (msgStep < steps.size()) {
            WolfText.Step s = steps.get(msgStep);
            // These come with the next unit of text and do not spend it (as in pictures; msg*, 2.29 and 3.69).
            if (!reveal && !msgInstant && (int) msgBudget < msgUsed + 1 && s.kind != WolfText.GLYPH && s.kind != WolfText.BREAK) return;
            switch (s.kind) {
                case WolfText.GLYPH:
                    if (!reveal && !msgInstant) { int cost = Pictures.Typing.units(s, compatibility, false); if ((int) msgBudget < msgUsed + cost) return; msgUsed += cost; }
                    msgShown++; msgStep++; break;
                case WolfText.BREAK:
                    if (!reveal && !msgInstant) { if ((int) msgBudget < msgUsed + 1) return; msgUsed++; }
                    msgStep++; break;
                case WolfText.PAUSE: msgStep++; msgPaused = true; return;
                case WolfText.WAIT: msgStep++; if (!reveal) { msgWait = s.value; return; } break;
                case WolfText.CLOSE: msgStep++; msgClose = true; break;
                case WolfText.INSTANT_ON: msgStep++; msgInstant = true; break;
                case WolfText.SOUND: msgStep++; playEffect(s.text, 100, 1); break;
                case WolfText.INSTANT_OFF: msgStep++; msgInstant = false; break;
                default: msgStep++; msgSpeed = s.value > 0 ? s.value : 1000000;
                    if (compatibility.resetPictureSpeed) msgBudget -= (int) msgBudget - msgUsed; // WOLF 3: what was left over is lost
                    break;
            }
        }
    }

    @Override public void closeMessage() {
        if (!dryRun && message != null) messageForced = true; // read by the window at the end of the frame (2.22 FUN_004c2ae0)
    }

    /** Current tileset of the map: the map's own one, or the one chosen by 241. */
    int tilesetId;

    /** Properties, tags and chip tables of a tileset over the current cells (map load, 241). */
    void useTileset(int id) throws Exception {
        JSONObject ts = tilesets.getJSONObject(id);
        tilesetId = id;
        JSONArray flags = ts.getJSONArray("passability");
        tileFlags = new int[flags.length()]; for (int i = 0; i < flags.length(); i++) tileFlags[i] = flags.getInt(i);
        tileBase = ts.optInt("autoCount", 31) + 1;
        JSONArray tags = ts.optJSONArray("tags");
        tileTags = new int[tags == null ? 0 : tags.length()]; for (int i = 0; i < tileTags.length; i++) tileTags[i] = tags.getInt(i);
        chips = new MapChips(tileData, tileFlags, tileTags, tileBase, mapW, mapH, layers, compatibility);
    }

    /**
     * 241 Switch Tileset (2.22 FUN_004603c0): a number from 0 to the last tileset replaces the map's tileset and its
     * property tables (240 changes are dropped); the map cells stay. Other numbers do nothing.
     */
    @Override public void switchTileset(int id) throws Exception {
        if (dryRun || map == null || id < 0 || id >= tilesets.length()) return;
        useTileset(id);
        game.invalidate();
    }

    /** Property bits: 1/2/4/8 no down/left/right/up, 0x10 above hero, 0x40 half translucent, 0x80 counter, 0x200 lower layer. */
    @Override public void chipSettings(int raw, int chip, int options) {
        if (!dryRun) chips.configure(raw, chip, options);
    }

    /** Confirm on a message: resume a \! pause, or close it once it is complete. */
    void advanceMessage() {
        if (message == null) return;
        if (msgPaused) { msgPaused = false; game.invalidate(); return; }
        if (!msgDone()) return; // Confirm does not hurry the text (2.0x to 3.739)
        if (choiceJoined()) return; // stays until the choice is made
        finishMessage();
    }

    /** Closes the message; its event goes on in its turn of the next frame. */
    private void finishMessage() {
        message = null; msgLayout = null; messageForced = false;
        Interpreter owner = messageOwner; messageOwner = null; if (owner != null) owner.resume();
        game.invalidate();
    }

    @Override public boolean choices(Interpreter in, String[] options, boolean cancelable, int defaultIndex) {
        if (dryRun) return true;
        if (dialogOpen() && !(in.choiceJoined && messageOwner == in && choiceItems == null)) return false;
        ui.setFont(memory.get(9000008, eventCtx(-1)), choiceLineGap());
        choiceItems = options; choiceOwner = in; choiceCancel = cancelable;
        choiceOpen = false; choiceDelay = choiceOpacity = 0; choiceForced = false; windowPress = 0; // see choiceStep
        choiceIndex = defaultIndex >= 0 && defaultIndex < options.length ? defaultIndex : 0;
        if (options.length > 0) game.announceForAccessibility(WolfUi.plain(options[choiceIndex]));
        return true;
    }

    /**
     * 104 "Force-close choices" (2.22 FUN_00452a10 sets a flag that the choice window, FUN_004c35c0, reads on its next
     * frame): with the forced-close branch (flags 0x400) the choice ends in 402 [102]; without it, it ends on the row
     * under the cursor. Showing a new choice clears the flag (FUN_00450200), so a 104 with no choice up does nothing.
     */
    @Override public void forceCloseChoice() {
        if (!dryRun && choiceItems != null) choiceForced = true;
    }

    // No sound: the forced path closes without FUN_004c3c50 (the decide/cancel sounds of the other paths).
    private void closeForced() {
        choiceForced = false;
        Interpreter owner = choiceOwner;
        if (owner != null && (owner.choiceKeys & 0x400) != 0) { chooseSpecial(Interpreter.CHOICE_FORCED); return; }
        boolean joined = choiceJoined();
        choiceItems = null; choiceOwner = null;
        if (joined) { finishMessage(); joinedClosed = true; }
        if (owner != null) owner.choose(choiceIndex);
    }

    /** Left/right key or forced-close branch of the choice being shown (402 [100/101/102]). */
    void chooseSpecial(int value) {
        Interpreter owner = choiceOwner;
        boolean joined = choiceJoined();
        choiceItems = null; choiceOwner = null;
        if (joined) { finishMessage(); joinedClosed = true; }
        if (owner != null) owner.chooseSpecial(value);
    }

    void choose(int index) {
        Interpreter owner = choiceOwner;
        boolean joined = choiceJoined();
        choiceItems = null; choiceOwner = null;
        if (joined) { finishMessage(); joinedClosed = true; }
        systemSound(index < 0 ? 2 : 0);
        if (owner != null) owner.choose(index);
    }

    static final int CHOICE_LEFT = 16, CHOICE_RIGHT = 22, CHOICE_TOP = 8, CHOICE_BOTTOM = 9;

    /**
     * WOLF 3 choice window (behaviour version 2.30 and up; 3.69 FUN_00968240/FUN_009684a0/FUN_00968d60, measured with
     * in the original players 3.06, 3.248, 3.271, 3.396, 3.651, 3.69 and 3.717): the text box is
     * the widest option by (n-1) x line + font, its left edge Sys3 - width/2 and its top Sys4 + Sys27; the frame adds
     * Sys26 left and right and Sys27 above and below. Below 2.30 the player keeps the WOLF 2 layout (Sys26/27 read -999,
     * Succubus Life on 3.175).
     */
    boolean choiceLayout3() {
        return "wolf3".equals(config.optString("formatFamily")) && config.optInt("behaviorVersion", 10000) >= 230;
    }

    /** Game.dat saved by the 3.5x+ editor (version word 3xx >= 350; Chamber's 3.271 and Vampire's 3.248 store 0). */
    boolean editor35() { return config.optInt("engineVersion") >= 350; }

    /** 2 when a 320x240 game is drawn at 640x480 by the WOLF 3 player, else 1. */
    int choiceScale() { return SW == 320 && SH == 240 ? 2 : 1; }
    boolean smallWolf2Choices() { return choiceScale() == 2 && "wolf2".equals(config.optString("formatFamily")); }
    int choiceLineGap() {
        int gap = config.optInt("choiceSpacing", 5);
        if (smallWolf2Choices()) return gap / 2;
        return choiceLayout3() ? choiceSpacing3() : compatibility.classicChoices ? gap : gap - 2;
    }

    /**
     * Start value of Sys26/27 (choice window X/Y margin), also used when the game stores -1. Read in the players:
     * up to 3.396, 14 window pixels (7 at 320x240, 14 at 640x480 and 1920x1080); from 3.5 (changelog 3.50: "values
     * suited to the screen size"), height / 30 (8 at 320x240 ... 36 at 1920x1080 on 3.717), except that 3.651 and 3.69
     * give 32 for screens wider than 1280 (1600x900 and 1920x1080).
     */
    int choiceMarginDefault() {
        if (!editor35()) return 14 / choiceScale();
        return config.optInt("engineVersion") >= 371 || SW <= 1280 ? SH / 30 : 32;
    }

    boolean choiceFramed = true;

    int choiceMargin(int sys) {
        int v = memory.get(9000000 + sys, eventCtx(-1));
        return v < 0 ? choiceMarginDefault() : v;
    }

    /**
     * Space between options added to the font size. Measured on Chamber's data: 3.06-3.396 add Game.dat's choice
     * spacing x min(tile, 32) / 32 (spacing 1/9/20 at tile 16 -> 0/4/10; 9 at tile 32 -> 9); 3.651 and later add it whole.
     */
    int choiceSpacing3() {
        int spacing = config.optInt("choiceSpacing", 5);
        return editor35() ? spacing : spacing * Math.min(config.optInt("tileSize", 16), 32) / 32;
    }

    /** Distance from the window top to the first option's text. */
    float choiceTextTop() { return choiceLayout3() ? choiceMargin(27) : compatibility.classicChoices ? 14 : CHOICE_TOP; }

    private WolfText.Layout choiceLayout; private String[] choiceLaid; private int choiceFont, choiceLine;

    /** The options are one text for the player, a line each: colours, sizes and alignment carry on to the next ones. */
    private WolfText.Layout choiceText() {
        if (choiceLayout != null && choiceLaid == choiceItems && choiceFont == ui.font && choiceLine == ui.line) return choiceLayout;
        choiceLaid = choiceItems; choiceFont = ui.font; choiceLine = ui.line;
        ui.paint.setTextSize(ui.font);
        choiceLayout = WolfText.layout(String.join("\n", choiceItems), ui.paint, textEnv, ui.font, letterPadding(), ui.line - ui.font, 0, null, choiceScale() == 2, "", compatibility, true);
        choiceLayout.msGothicMessage = msGothicMessages;
        choiceLayout.glyphBase = compatibility.classicChoices ? .9f : .78f;
        return choiceLayout;
    }
    private float choiceRow(int i) { return choiceText().rows.get(Math.min(i, choiceText().rows.size() - 1))[0]; }
    private float choiceRowHeight(int i) { return choiceText().rows.get(Math.min(i, choiceText().rows.size() - 1))[1]; }

    RectF choiceRect() {
        float w = choiceText().width, inner = choiceText().height;
        // -1 restores the default top, independent of row count. Other negatives are literal.
        int sx = memory.get(9000003, eventCtx(-1)), sy = memory.get(9000004, eventCtx(-1));
        if (sy == -1 && (compatibility.classicChoices || choiceLayout3() || "wolf2".equals(config.optString("formatFamily"))))
            sy = choiceLayout3() && editor35() ? SH / 5 : 170 / choiceScale();
        if (smallWolf2Choices()) {
            int width = Math.round(w) + 20;
            int x = (sx == -1 ? SW / 2 : sx) - width / 2 - 4;
            return new RectF(x, sy, x + width, sy + inner + 16);
        }
        if (compatibility.classicChoices) {
            // WOLF 2 / 102. PC measurements for one through four rows at 640, 960 and 1280.
            int width = Math.round(w), height = Math.round(inner) + 28;
            int x = (sx == -1 ? SW / 2 : sx) - width / 2 - 13;
            int y = sy;
            return new RectF(x, y, x + width + 29, y + height);
        }
        if (choiceLayout3()) {
            int mx = choiceMargin(26), my = choiceMargin(27);
            float h = inner;
            // Not clamped to the screen: Chamber's "Get Card Now" at Sys3 40 runs off the left edge on the PC too.
            float x = (sx != -1 ? sx : SW / 2f) - (int) w / 2;
            float y = sy;
            return new RectF(x - mx, y, x + w + mx, y + h + 2 * my);
        }
        // Fixed pixels, not scaled with the resolution (Yukino 1280x960 on the PC: text 16 px from the left edge,
        // 22 px right, 8 px above the first line, 9 px below the last; the old k-scaled values matched only 320x240).
        w += CHOICE_LEFT + CHOICE_RIGHT;
        float h = inner + ui.line - ui.font + CHOICE_TOP + CHOICE_BOTTOM;
        // System variables 3/4: upper-center of the choice window (the PC player sits about 4 px left of center).
        float y = sy != -1 ? sy : (SH - h) / 2;
        float x = sx != -1 ? sx - w / 2 - 4 : (SW - w) / 2;
        return new RectF(x, y, x + w, y + h);
    }

    @Override public void turnMoved(int target, int direction) {
        if (dryRun) return;
        Actor a = target == -1 ? hero : target <= -3 ? (-target - 3 < party.length ? party[-target - 3] : null) : actors.get(target);
        if (a != null) a.direction = direction;
    }

    void transfer(int target, int x, int y, int mapTarget) throws Exception { transfer(target, x, y, mapTarget, false); }

    /**
     * Precise coordinates (130 options, bit 0) count half tiles, for the hero, an event or a follower alike
     * (2.27, 2.2961 and 3.691).
     */
    @Override public void transfer(int target, int x, int y, int mapTarget, boolean precise) throws Exception {
        if (dryRun) return;
        int unit = precise ? 1 : 2;
        if (Interpreter.TRACE != null) Interpreter.TRACE.accept("TRANSFER " + target + " -> mapa " + mapTarget + " (" + x + "," + y + ")");
        if (target != -1) {
            // Events and followers are repositioned on the current map (the map field does not apply to them). A missing
            // event is ignored (GamePro 3.717); the five followers exist even without a graphic.
            Actor a = target <= -3 ? (-target - 3 < party.length ? party[-target - 3] : null) : actors.get(target);
            if (a == null) { record("Transferencia de un personaje inexistente ignorada: " + target); return; }
            a.x = x * unit; a.y = y * unit; a.oldX = a.x; a.oldY = a.y; a.movedAt = 0; a.resetMotion();
            return;
        }
        // Inside the events of a frame the hero moves when all of them have had their turn, then the map takes one more turn
        // (2.22 FUN_0045a780 only notes it, FUN_004cb470 does it; own, 2.29 and 3.69).
        if (inEvents) { pendingTransfer = new int[]{x * unit, y * unit, mapTarget < 0 ? mapId : mapTarget}; return; }
        placeHero(x * unit, y * unit, mapTarget);
    }

    private boolean inEvents; private int[] pendingTransfer;

    private void finishTransfer() throws Exception {
        if (pendingTransfer == null) return;
        int[] to = pendingTransfer; pendingTransfer = null;
        placeHero(to[0], to[1], to[2]);
        lastHeroTransfer -= FrameStep.step; // that extra turn counts as one for the contact
        scrollAgain(); // before that extra turn, whose events already read it (map "written")
        refreshPages(); sampleCommons();
        shakeX.step(); shakeY.step();
        if (!transition.holds(frameCount)) for (Interpreter in : parallelMap.values()) in.frame();
        runParallelMap();
    }

    private void placeHero(int x, int y, int mapTarget) throws Exception {
        lastHeroTransfer = frameCount; heroStepped = false;
        if (!compatibility.wolf3Format && main == null && hasContactEvents) for (Actor a : actors.values())
            if (!a.erased && a.page != null && a.page.optInt("trigger") == 4 && (touchesFromItsSide(a) || reaches(a, hero.x, hero.y, heroSquare, 1)) && !leftContact.contains(a)) leftContact.add(a);
        hero.x = x; hero.y = y; hero.oldX = hero.x; hero.oldY = hero.y; hero.movedAt = 0; hero.resetMotion(); gatherParty();
        recenterAfterTransfer();
        if (mapTarget < 0 || mapTarget == mapId) return;
        loadMap(mapTarget);
    }

    @Override public void screenColor(int packed, int duration) { if (!dryRun) screenTone.command(packed, duration, frameCount); }

    // ---------------------------------------------------------------- transitions (ScreenTransition)

    final ScreenTransition transition = new ScreenTransition();
    /** Screen frozen by Prepare Transition (view pixels) and the grayscale graphic of the running transition. */
    Bitmap frozenScreen, transitionMask;
    /** Load (220) has no event-side transition in Yukino, yet the PC player fades into the loaded game. Unmeasured. */
    static final int LOAD_TRANSITION_FRAMES = 30;

    @Override public void setTransition(int type, int packed) {
        if (dryRun) return;
        if (Interpreter.TRACE != null) Interpreter.TRACE.accept("TRANS set " + type + " " + packed);
        transition.set(type, packed);
        // 2.22 FUN_00476220: type >= 0 loads SysDB type 11 row `type` (row 0 included); -1 = plain fade (no graphic);
        // -2 keeps the graphic already set.
        if (type >= 0) transitionGraphicSet = transitionGraphic(type);
        else if (type != -2) transitionGraphicSet = null;
    }

    /** 230 on / 231 off: characters keep their own movement while an event runs. */
    boolean moveDuringEvents;
    @Override public void moveDuringEvents(boolean allowed) { moveDuringEvents = allowed; }
    /** 260 -1. Only web addresses leave the game; local files and programs of a Windows game have no meaning here. */
    @Override public void openAddress(String target) {
        if (!getIntent().getBooleanExtra("opensAddresses", false)) return;
        String t = target.trim();
        if (!t.regionMatches(true, 0, "http://", 0, 7) && !t.regionMatches(true, 0, "https://", 0, 8)) return;
        runOnUiThread(() -> {
            try { startActivity(new android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(t))); }
            catch (Exception ignored) { /* no browser */ }
        });
    }

    /** Graphic chosen by the last 160 (null: plain fade). */
    Bitmap transitionGraphicSet;

    @Override public boolean prepareTransition() {
        if (dryRun) return true;
        if (transition.running) return false;
        if (transition.frozen) return true;
        if (Interpreter.TRACE != null) Interpreter.TRACE.accept("TRANS prepare");
        frozenScreen = game == null ? null : game.captureScene();
        transition.prepare();
        return true;
    }

    @Override public int executeTransition() {
        if (dryRun) return 0;
        if (!prepareTransition()) return -1;
        if (Interpreter.TRACE != null) Interpreter.TRACE.accept("TRANS execute type " + transition.type + " frames " + transition.frames + " frozen " + transition.frozen);
        transitionMask = transitionGraphicSet;
        return transition.execute(frameCount);
    }

    /** Hero transfers retry while the previous transition owns the screen (2.22 FUN_0045a780). */
    @Override public int transferTransition(int option) {
        if (dryRun) return 0;
        if (transition.running || pendingTransfer != null) return -1;
        int mode = (option >> 4) & 15;
        if (mode == 1 || mode == 2) {
            prepareTransition();
            transitionMask = transitionGraphicSet;
        }
        return transition.transfer(frameCount, mode);
    }

    /** SysDB type 11 row: grayscale transition graphic; an empty name is a regular fade (manual p.105). */
    Bitmap transitionGraphic(int row) {
        Object name = memory.db[2] == null ? null : memory.db[2].get(11, row, 0);
        return name == null || name.toString().isEmpty() ? null : bitmap(name.toString());
    }

    @Override public void picture(JSONObject c, Memory.Ctx ctx) throws Exception {
        pics.command(c.getJSONArray("args"), c.getJSONArray("strings"), memory, ctx, frameCount);
    }

    /**
     * Map BGM/BGS on entering a map. SysDB type 0 fields 1/2 ("BGM番号(ﾘｽﾄ読込)", "BGS番号") select the track: -2 keeps
     * what is playing, -1 stops it, -3 plays the file in field 5/6, 0 or more plays that row of the BGM/BGS list
     * (SysDB 1/2) like Sound command 140 by database (Game.exe 3.69 map load near 0x9dd5f0: FUN_009337d0 reads the
     * field, "-3" goes to the file branch, "< -1" skips, everything else calls FUN_00957c50 with the row; GamePro
     * 0x9FE550 per Retrom). Before, only field 5 was read: Chamber's title (row 8) stayed silent and -1/-2 maps
     * stopped the music.
     */
    void mapAudio(JSONArray setting) {
        for (int kind = 0; kind < 2; kind++) {
            int selector;
            try { selector = Integer.parseInt(setting.optString(1 + kind, "-2").trim()); }
            catch (NumberFormatException e) { selector = -2; }
            if (selector == -2 || selector < -3) continue;
            try {
                if (selector == -1) { stopSoundWithTime(kind, 0); continue; }
                if (selector == -3) {
                    String file = setting.optString(5 + kind).split("\r?\n")[0];
                    if (file.isEmpty()) { stopSoundWithTime(kind, 0); continue; }
                    sound(new JSONObject().put("args", new JSONArray().put((2 << 24) | (kind << 4)).put(0).put(0).put(0).put(0).put(0).put(0))
                        .put("strings", new JSONArray().put(setting.optString(5 + kind))), eventCtx(-1));
                    continue;
                }
                sound(new JSONObject().put("args", new JSONArray().put((selector << 8) | (kind << 4)).put(0))
                    .put("strings", new JSONArray()), eventCtx(-1));
            } catch (Exception ex) {
                Log.e(TAG, "Audio del mapa", ex); record("Audio del mapa no disponible: " + (kind == 0 ? "BGM " : "BGS ") + selector);
            }
        }
    }

    /** Percent a sound plays at with the general volume the game keeps for its kind (Sys100 BGM, 101 BGS, 102 SE). */
    int generalVolume(int kind, int percent) { return percent * memory.get(9000100 + kind, eventCtx(-1)) / 100; }
    /** Puts a BGS channel in the ambience fields, so that everything written for one BGS works on it. */
    void useBack(int channel) {
        if (channel == backChannel) return;
        BackSound b = new BackSound();
        b.now = ambience; b.old = ambienceOld; b.fade = ambienceFade; b.file = ambienceFile; b.number = ambienceNumber; b.pitch = ambiencePitch;
        b.loopAsked = ambienceLoopAsked; b.loop = ambienceLoop; b.cut = ambienceCut; b.pan = ambiencePan; b.oldPan = ambienceOldPan; b.told = ambienceTold;
        backChannels.put(backChannel, b);
        b = backChannels.remove(channel); if (b == null) b = new BackSound();
        ambience = b.now; ambienceOld = b.old; ambienceFade = b.fade; ambienceFile = b.file; ambienceNumber = b.number; ambiencePitch = b.pitch;
        ambienceLoopAsked = b.loopAsked; ambienceLoop = b.loop; ambienceCut = b.cut; ambiencePan = b.pan; ambienceOldPan = b.oldPan; ambienceTold = b.told;
        backChannel = channel;
    }
    /** Runs the same on every BGS channel. */
    void eachBack(Runnable what) {
        what.run();
        if (backChannels.isEmpty()) return;
        for (int channel : new ArrayList<>(backChannels.keySet())) { useBack(channel); what.run(); }
        useBack(0);
    }
    /** Every track, for pausing and ending. */
    ArrayList<MediaPlayer> tracks() {
        ArrayList<MediaPlayer> all = new ArrayList<>(java.util.Arrays.asList(music, ambience, musicOld, ambienceOld));
        for (BackSound b : backChannels.values()) { all.add(b.now); all.add(b.old); }
        all.removeIf(p -> p == null); return all;
    }
    /** The BGS channel that Sys94, 97, 98 and 124 "other" 2, 4 and 6 speak of (3.739). */
    int askedBack() { return compatibility.soundChannels ? memory.get(9000099, eventCtx(-1)) : 0; }
    /** Sys94, 97 and 98 after a change of the channel in the fields or of Sys99. */
    void tellBack() {
        if (backChannel != askedBack()) return;
        memory.numbers.put(9000094L, ambienceTold[0]); memory.numbers.put(9000097L, ambienceTold[1]); memory.numbers.put(9000098L, ambienceTold[2]);
    }

    /** Volume and frequency of the track that starts, as Sys95-98 give them back. */
    void playingValues(int kind, int percent, float pitch) {
        if (kind == 1 && compatibility.soundChannels) { ambienceTold[1] = percent; ambienceTold[2] = Math.round(pitch * 100); tellBack(); return; }
        memory.numbers.put(9000095L + 2 * kind, percent); memory.numbers.put(9000096L + 2 * kind, Math.round(pitch * 100));
    }
    /** An effect of the engine itself (window sounds, routes). */
    void playEffect(String file, int percent, float pitch) {
        if (memory.get(9000102, eventCtx(-1)) > 0) playSound(file, Math.max(1, generalVolume(2, percent)) / 100f, pitch);
    }

    /** 140: volume 0 plays at 100 unless the game asks for silence; one below 0 is always silent. */
    int volumeOr100(int value) { return value == 0 && !compatibility.zeroIsSilence ? 100 : value; }
    /** 140: a frequency of 0 (or below 1) plays at 100 (2.22 FUN_0045abb0 / FUN_0047a5d0). */
    static int percentOr100(int value) { return value < 1 ? 100 : value; }

    /** 140: database index is bits 8..23, never args[1] (fade/delay). */
    @Override public void sound(JSONObject c, Memory.Ctx ctx) throws Exception {
        JSONArray a = c.getJSONArray("args"), strings = c.getJSONArray("strings");
        int flags = a.getInt(0), kind = CommandOptions.soundKind(flags);
        int source = CommandOptions.soundSource(flags), entry = CommandOptions.soundEntry(flags);
        int process = CommandOptions.soundProcess(flags);
        if (kind > 2 || (entry != 0xffff && source > 2) || (process < 0 || process > 3))
            throw new Interpreter.Unsupported(140, "Opciones de sonido 0x" + Integer.toHexString(flags));
        if (process == 3) { approximate(140, "Liberacion de todos los sonidos no usados pendiente"); return; }
        // From 3.50 on: a[6] is the channel of an effect, a[7] the balance and a[8] the BGS channel; -1 stops them all.
        int channel = !compatibility.soundChannels || kind == 0 ? 0 : a.length() > (kind == 1 ? 8 : 6) ? memory.get(a.getInt(kind == 1 ? 8 : 6), ctx) : 0;
        int pan = compatibility.soundChannels && a.length() > 7 ? memory.get(a.getInt(7), ctx) : 0;
        if (entry == 0xffff) { stopChannel(kind, Math.max(0, memory.get(a.optInt(1), ctx)), channel); return; }
        String file;
        int asked, told; float pitch;
        int number = -1, loop = 0;
        if (source == 2) {
            file = memory.expand(strings.optString(0), ctx);
            if (file.equals("INITIALIZE")) { initializeSound(); return; }
            if (kind < 2 && a.length() > 6) loop = memory.get(a.getInt(6), ctx);
            // Volume or frequency 0 means 100 (2.22 FUN_0045abb0: "if (local_1c == 0) local_1c = 100", same for the
            // frequency).
            asked = volumeOr100(a.length() > 4 ? memory.get(a.getInt(4), ctx) : 0);
            pitch = percentOr100(a.length() > 5 ? memory.get(a.getInt(5), ctx) : 0) / 100f;
            String[] parts = file.split("\\r?\\n");
            file = parts[0];
            if (parts.length > 1) {
                try { asked = Integer.parseInt(parts[1].trim());
                    if (parts.length > 2) pitch = Integer.parseInt(parts[2].trim()) / 100f;
                    if (parts.length > 3) loop = Integer.parseInt(parts[3].trim());
                } catch (NumberFormatException ignored) {}
            }
            told = asked;
        } else {
            number = source == 1 ? memory.get(a.getInt(2), ctx) : entry;
            if (number == -1 && kind == 2 && process == 0 && memory.get(9000102, ctx) <= 0) return; // the player skips every effect command
            if (number == -1) { stopChannel(kind, Math.max(0, memory.get(a.optInt(1), ctx)), channel); return; }
            JSONArray list = rows(kind + 1);
            if (number < 0 || number >= list.length()) throw new Interpreter.StateError(140, "Sonido de BD fuera de rango: " + number);
            JSONArray row = list.getJSONArray(number);
            // Database volume or frequency 0 means 100 for BGM, BGS and SE (2.22 FUN_0047a5d0 reads fields 1 and 2 and
            // replaces 0 with 100).
            file = row.optString(0); asked = volumeOr100(row.optInt(1, 0)); pitch = percentOr100(row.optInt(2, 0)) / 100f;
            loop = row.optInt(3, 0);
            told = compatibility.wolf3Format ? asked : row.optInt(1, 0); // 2.22: Sys97 is 0 while it plays at 100
        }
        int fadeOrDelay = Math.max(0, memory.get(a.optInt(1), ctx));
        // Start position in milliseconds, BGM and BGS only (2.22 FUN_0045abb0 reads it as argument 4 and passes it to
        // FUN_0047a5d0, which seeks with FUN_0055d2a0: samples = ms * rate / 1000; the SE branch ignores it).
        int startMs = kind < 2 && a.length() > 3 ? Math.max(0, memory.get(a.getInt(3), ctx)) : 0;
        // No file name is entry -1 (2.22 FUN_0047cf40 returns -1 for it): the channel stops with the command's fade.
        if (process == 0 && source == 2 && file.isEmpty()) { stopChannel(kind, fadeOrDelay, channel); return; }
        if (dryRun || file.isEmpty()) return;
        if (process == 2) {
            audioScheduler.cancel(file);
            String path = soundFiles.remove(file);
            if (path != null) sounds.unload(path);
            return;
        }
        if (process == 1) {
            // Cache the resource without triggering playback. SoundPool additionally decodes SE.
            if (kind == 2) sounds.load(soundFile(file));
            else cached(file);
            return;
        }
        // The general volume of the options (Sys100-102). At 0 no effect is played; BGS and SE never go below 1.
        if (kind == 2 && memory.get(9000102, ctx) <= 0) return;
        int percent = generalVolume(kind, Math.max(0, asked));
        if (kind > 0) percent = Math.max(1, percent);
        float volume = compatibility.loudSounds ? percent / 100f : Math.min(1, percent / 100f);
        if (Interpreter.TRACE != null) Interpreter.TRACE.accept("AUDIO " + (kind == 0 ? "BGM" : kind == 1 ? "BGS" : "SE") + " " + file + " vol " + Math.round(volume * 100) + " fade/delay " + fadeOrDelay + " entry " + number);
        if (kind == 2) {
            if (fadeOrDelay > 0) {
                // Begin decoding before the due frame; playback still starts on the WOLF logic clock.
                try { sounds.load(soundFile(file)); }
                catch (Exception ex) { record("Efecto de sonido no disponible: " + file); return; }
                audioScheduler.schedule(frameCount, fadeOrDelay, file, volume, pitch, pan, channel);
            } else playSound(file, volume, pitch, pan, channel);
        }
        else if (channel >= 0) try { // 3.69 plays nothing on a channel below 0
            useBack(channel);
            MediaPlayer playing = kind == 0 ? music : ambience;
            int playingNumber = kind == 0 ? musicNumber : ambienceNumber;
            // The database entry already playing is left alone, with its fade; it only seeks, when a start position is
            // given (2.22 FUN_0047a5d0, "param_3 == current"), and before 3.69 only for BGM.
            if (number >= 0 && number == playingNumber && (playing != null || (kind == 0 ? musicCut : ambienceCut))) {
                if (playing != null && (kind == 0 || compatibility.playingSoundJumps) && startMs > 0) try { playing.seekTo(startMs); } catch (IllegalStateException ignored) {}
                return;
            }
            // The file already playing by name goes on too, from its present volume to the new one (2.22 FUN_0047cf40).
            // Parallel events ask for it every few frames. A database entry has its own handle, so it does not count, nor
            // does the name written in other case. The loop point stays as it was. With a start position
            // it starts anew before 3.69 and jumps from then on.
            if (playing != null && (startMs <= 0 || compatibility.playingSoundJumps) && number < 0 && playingNumber < 0 && file.equals(kind == 0 ? musicFile : ambienceFile)) {
                AudioFade fade = kind == 0 ? musicFade : ambienceFade;
                fade.retune(percent, fadeOrDelay); fade.requested = asked;
                if (kind == 0) setMusicPan(pan); else setBackPan(pan);
                playingValues(kind, compatibility.wolf3Format ? asked : percent, pitch);
                if (pitch != (kind == 0 ? musicPitch : ambiencePitch)) {
                    setPitch(playing, pitch);
                    if (kind == 0) musicPitch = pitch; else ambiencePitch = pitch;
                }
                if (startMs > 0) try { playing.seekTo(startMs); } catch (IllegalStateException ignored) {}
                return;
            }
            // The track playing becomes the one fading out; one that was still fading out ends now (2.22
            // FUN_0047a5d0: "+0x5c != 0 -> stop it", then +0x5c = +0x60).
            MediaPlayer next = new MediaPlayer();
            try { next.setDataSource(cached(file).getAbsolutePath()); next.prepare(); }
            catch (Exception ex) {
                next.release();
                if (kind == 1) throw ex;
                Log.e(TAG, "Audio " + file, ex); record("Audio no disponible: " + file); next = null;
            }
            if (kind == 0) {
                release(musicOld);
                musicOld = music; musicOldPan = musicPan; music = next; musicNumber = number; musicFile = file; musicPitch = pitch;
                musicFade.play(percent, fadeOrDelay); musicFade.requested = musicFade.base = asked; musicCut = false;
            } else {
                release(ambienceOld);
                ambienceOld = ambience; ambienceOldPan = ambiencePan; ambience = next; ambienceNumber = number; ambienceFile = file; ambiencePitch = pitch;
                ambienceFade.play(percent, fadeOrDelay); ambienceFade.requested = ambienceFade.base = asked; ambienceCut = false;
            }
            if (kind == 0) setMusicPan(pan); else setBackPan(pan);
            playingValues(kind, told, pitch);
            setLoop(next, kind, loop);
            if (next != null) {
                next.setVolume(0, 0); // the first frame of the fade is silent (AudioFade: counter == total)
                next.setPlaybackParams(playbackSpeed(pitch));
                if (startMs > 0) next.seekTo(startMs);
                if (paused) next.pause(); else next.start();
            }
        } finally { useBack(0); }
    }

    /** What Android can play: a quarter to four times (WOLF has no limits). */
    static android.media.PlaybackParams playbackSpeed(float pitch) {
        float p = Math.max(.25f, Math.min(4, pitch)); return new android.media.PlaybackParams().setSpeed(p).setPitch(p);
    }

    /** Balance of the music: Sys93 keeps the number as given. */
    void setMusicPan(int pan) {
        musicPan = pan;
        if (compatibility.soundChannels) memory.numbers.put(9000093L, pan);
        if (music != null && !musicFade.running()) setVolume(music, musicFade.volume, pan);
    }
    void setBackPan(int pan) {
        ambiencePan = pan; ambienceTold[0] = pan;
        if (compatibility.soundChannels) tellBack();
        if (ambience != null && !ambienceFade.running()) setVolume(ambience, ambienceFade.volume, pan);
    }

    /** Makes a prepared track start again where it was asked (0: at the loop marks of its file, or at its start). */
    void setLoop(MediaPlayer player, int kind, int asked) {
        AudioLoop loop = AudioLoop.WHOLE;
        if (player != null) try { loop = AudioLoop.of(asked, cached(kind == 0 ? musicFile : ambienceFile), player.getDuration(),
                kind, kind == 0 ? musicNumber : ambienceNumber, compatibility); }
        catch (IOException ignored) {}
        if (kind == 0) { musicLoop = loop; musicLoopAsked = asked; } else { ambienceLoop = loop; ambienceLoopAsked = asked; }
        if (player == null) return;
        int start = loop.start;
        // MediaPlayer only repeats whole files.
        player.setLooping(start == 0 && !loop.once);
        if (start > 0) player.setOnCompletionListener(p -> {
            try { p.seekTo(start, MediaPlayer.SEEK_CLOSEST); if (!paused) p.start(); } catch (IllegalStateException ignored) {}
        });
    }

    /** LOOPLENGTH: the track goes back before the end of its file. */
    private void loopEnd(MediaPlayer player, AudioLoop loop) {
        if (player == null || loop.end == 0) return;
        try { if (player.getCurrentPosition() >= loop.end) player.seekTo(loop.start, MediaPlayer.SEEK_CLOSEST); } catch (IllegalStateException ignored) {}
    }

    /** 140 with the file name INITIALIZE: every sound ends at once and nothing stays loaded or waiting (2.22 FUN_0047db00). */
    void initializeSound() {
        if (dryRun) return;
        if (Interpreter.TRACE != null) Interpreter.TRACE.accept("AUDIO initialize");
        for (MediaPlayer p : tracks()) release(p);
        for (BackSound b : backChannels.values()) { b.now = b.old = null; b.fade.set(b.fade.volume); b.number = -1; b.file = ""; }
        music = ambience = musicOld = ambienceOld = null;
        musicFade.set(musicFade.volume); ambienceFade.set(ambienceFade.volume);
        if (compatibility.soundChannels) { ambienceTold[2] = 100; tellBack(); }
        if (compatibility.initializeForgets) { musicNumber = ambienceNumber = -1; musicFile = ambienceFile = ""; } // 3.69 FUN_0095afc0 asks for -1 first
        else {
            musicCut = musicNumber >= 0 || !musicFile.isEmpty();
            ambienceCut = ambienceNumber >= 0 || !ambienceFile.isEmpty();
        }
        stopSound(2);
        sounds.unloadAll(); soundFiles.clear();
    }

    /** One frame of the BGM and BGS fades (2.22 FUN_004bb030). */
    void fadeAudio() {
        loopEnd(music, musicLoop);
        musicFade.frame(musicOld != null, music != null);
        if (musicFade.oldOut >= 0 && musicOld != null) setVolume(musicOld, musicFade.oldOut, musicOldPan);
        if (musicFade.currentOut >= 0 && music != null) setVolume(music, musicFade.currentOut, musicPan);
        if (musicFade.releaseOld && musicOld != null) { release(musicOld); musicOld = null; }
        eachBack(this::fadeBack);
    }
    private void fadeBack() {
        loopEnd(ambience, ambienceLoop);
        ambienceFade.frame(ambienceOld != null, ambience != null);
        if (ambienceFade.oldOut >= 0 && ambienceOld != null) setVolume(ambienceOld, ambienceFade.oldOut, ambienceOldPan);
        if (ambienceFade.currentOut >= 0 && ambience != null) setVolume(ambience, ambienceFade.currentOut, ambiencePan);
        if (ambienceFade.releaseOld && ambienceOld != null) { release(ambienceOld); ambienceOld = null; }
    }

    /** Frequency of a prepared track. Android starts a paused player when its speed is set: keep it paused. */
    void setPitch(MediaPlayer player, float pitch) {
        try {
            player.setPlaybackParams(playbackSpeed(pitch));
            if (paused) player.pause();
        } catch (IllegalStateException | IllegalArgumentException ignored) {}
    }

    /** Gain of a volume in this version. */
    float level(int percent) { return compatibility.loudSounds ? AudioFade.power(percent) : AudioFade.gain(percent); }

    void setVolume(MediaPlayer player, int percent, int pan) {
        android.media.audiofx.LoudnessEnhancer more = louder.get(player);
        try {
            if (more == null && percent > 100 && compatibility.loudSounds) {
                more = new android.media.audiofx.LoudnessEnhancer(player.getAudioSessionId()); more.setEnabled(true); louder.put(player, more);
            }
            if (more != null) more.setTargetGain(percent > 100 ? (int) Math.round(5000 * Math.log10(percent / 100.0)) : 0); // hundredths of dB, as in Game.exe
        } catch (RuntimeException ignored) {} // a phone without the effect: it stays at 100
        float v = Math.min(1, level(percent));
        try { player.setVolume(v * AudioFade.side(pan, true), v * AudioFade.side(pan, false)); } catch (IllegalStateException ignored) {}
    }

    void release(MediaPlayer player) {
        if (player == null) return;
        android.media.audiofx.LoudnessEnhancer more = louder.remove(player);
        if (more != null) more.release();
        player.release();
    }

    /** Ends every background sound. */
    void hardStopAmbience() {
        release(ambience); release(ambienceOld);
        ambience = ambienceOld = null; ambienceNumber = -1; ambienceFile = ""; ambienceFade.set(0); ambienceCut = false;
        for (BackSound b : backChannels.values()) { release(b.now); release(b.old); }
        backChannels.clear();
    }

    /** Stops what plays on a channel (an effect: a[6], a background sound: a[8]); -1 all of them. */
    void stopChannel(int kind, int frames, int channel) {
        if (kind == 1 && compatibility.soundChannels) {
            if (channel == -1) eachBack(() -> stopSoundWithTime(1, frames));
            else if (channel >= 0) { useBack(channel); stopSoundWithTime(1, frames); useBack(0); }
        } else if (kind == 2 && compatibility.soundChannels) {
            if (Interpreter.TRACE != null) Interpreter.TRACE.accept("AUDIO stop SE fade " + frames);
            if (dryRun) return;
            if (frames > 0) audioScheduler.scheduleStop(frameCount, frames, channel); else stopEffects(channel);
        } else stopSoundWithTime(kind, frames);
    }
    private void stopEffects(int channel) { if (!dryRun) { sounds.stop(channel); audioScheduler.clear(channel); } }

    void stopSoundWithTime(int kind, int frames) {
        if (Interpreter.TRACE != null) Interpreter.TRACE.accept("AUDIO stop " + (kind == 0 ? "BGM" : kind == 1 ? "BGS" : "SE") + " fade " + frames);
        if (kind == 2 && frames > 0) { if (!dryRun) audioScheduler.scheduleStop(frameCount, frames); return; }
        if (kind != 2 && !dryRun) {
            // The track fades out over frames + 1 frames and is released then (AudioFade.stop).
            if (kind == 0) {
                release(musicOld);
                musicOld = music; musicOldPan = musicPan; music = null; musicNumber = -1; musicFile = ""; musicFade.stop(frames); musicCut = false;
            } else {
                release(ambienceOld);
                ambienceOld = ambience; ambienceOldPan = ambiencePan; ambience = null; ambienceNumber = -1; ambienceFile = ""; ambienceFade.stop(frames); ambienceCut = false;
            }
            return;
        }
        stopSound(kind);
    }

    void stopSound(int kind) {
        if (dryRun) return;
        if (kind == 0) { playMusic("", 0); musicNumber = -1; }
        else if (kind == 1) { hardStopAmbience(); ambienceNumber = -1; }
        else { sounds.stop(); audioScheduler.clear(); }
    }

    void playMusic(String file, int loop) {
        if (dryRun) return;
        release(music); release(musicOld); music = musicOld = null; musicPan = 0;
        musicFade.requested = musicFade.base = 100; musicFade.set(generalVolume(0, 100));
        musicFile = file; musicNumber = -1; musicPitch = 1; musicCut = false;
        if (file.isEmpty()) return;
        try {
            music = new MediaPlayer(); music.setDataSource(cached(file).getAbsolutePath()); music.prepare();
            setLoop(music, 0, loop);
            setVolume(music, musicFade.volume, musicPan);
            if (!paused) music.start();
        } catch (Exception ex) { release(music); music = null; Log.e(TAG, "Audio " + file, ex); record("Audio no disponible: " + file); }
    }

    /** Background sound of a loaded game, at once and at its volume, on the channel in the fields. */
    void playAmbience(String file, int number, int volume, float pitch, int loop) {
        if (backChannel == 0) hardStopAmbience();
        if (dryRun || file.isEmpty()) return;
        ambienceFile = file; ambienceNumber = number; ambiencePitch = pitch;
        ambienceFade.requested = ambienceFade.base = volume; ambienceFade.set(generalVolume(1, volume));
        try {
            ambience = new MediaPlayer(); ambience.setDataSource(cached(file).getAbsolutePath()); ambience.prepare();
            setLoop(ambience, 1, loop);
            setVolume(ambience, ambienceFade.volume, ambiencePan);
            setPitch(ambience, pitch);
            if (!paused) ambience.start();
        } catch (Exception ex) { release(ambience); ambience = null; Log.e(TAG, "Audio " + file, ex); record("Audio no disponible: " + file); }
    }

    private String soundFile(String file) throws IOException {
        String path = soundFiles.get(file);
        if (path == null) soundFiles.put(file, path = cached(file).getAbsolutePath());
        return path;
    }

    /** Volume in percent of the last effect asked. */
    int lastEffectVolume = -1;
    void playSound(String file, float volume, float pitch) { playSound(file, volume, pitch, 0, 0); }
    void playSound(String file, float volume, float pitch, int pan, int channel) {
        lastEffectVolume = Math.round(volume * 100);
        if (dryRun) return;
        try {
            // Effects go through the same volume routine as the music (2.22 FUN_0055cf80; measured).
            sounds.play(soundFile(file), level(Math.round(volume * 100)), pan, pitch, channel);
        } catch (Exception ex) {
            Log.e(TAG, "SE " + file, ex); record("Efecto de sonido no disponible: " + file);
            if (Interpreter.TRACE != null) Interpreter.TRACE.accept("SOUND no disponible " + file);
        }
    }

    /** System sound from SysDataBase type 3 (0 decide, 1 cursor, 2 cancel). */
    void systemSound(int index) {
        try {
            JSONArray list = rows(3);
            if (index >= list.length()) return;
            JSONArray row = list.getJSONArray(index);
            if (!row.optString(0).isEmpty()) playEffect(row.optString(0), volumeOr100(row.optInt(1, 0)), percentOr100(row.optInt(2, 0)) / 100f);
        } catch (Exception ignored) {}
    }

    @Override public void route(JSONObject c, Memory.Ctx ctx) throws Exception {
        if (dryRun) {
            return;
        }
        // 2.22 FUN_0045d5e0 uses FUN_00452590: resolve variables before interpreting
        // negative character IDs. A missing map event leaves this command with no target.
        Actor a = routeTarget(c.getJSONArray("args").getInt(0), ctx);
        if (a == null) return;
        JSONArray route = c.optJSONArray("route");
        if (route == null) throw new Interpreter.Unsupported(201, "Ruta sin datos");
        JSONArray header = c.optJSONArray("routeHeader");
        a.forced = route; a.forcedCtx = ctx; a.forcedIndex = 0; a.forcedFlags = header != null && header.length() > 5 ? header.getInt(5) : 0; a.nextRoute = 0;
        forcedStep(a, frameCount); // also for an event already erased (gone-*)
    }

    private Actor routeTarget(int rawTarget, Memory.Ctx ctx) {
        int target = memory.get(rawTarget, ctx);
        if (target == -1) target = ctx.eventId;
        return target == -2 ? hero
                : target <= -3 && target >= -7 ? party[-3 - target] : actors.get(target);
    }

    @Override public boolean routePending(int target, Memory.Ctx ctx) {
        Actor a = routeTarget(target, ctx);
        return a != null && a.forced != null && (a.forcedFlags & 1) == 0;
    }

    @Override public boolean routesPending() {
        if (hero.forced != null && (hero.forcedFlags & 1) == 0) return true;
        for (Actor a : party) if (a.forced != null && (a.forcedFlags & 1) == 0) return true;
        for (Actor a : actors.values()) if (a.forced != null && (a.forcedFlags & 1) == 0) return true;
        return false;
    }

    @Override public void effect(JSONObject c, Memory.Ctx ctx) throws Exception {
        JSONArray a = c.getJSONArray("args");
        int flags = a.getInt(0);
        if ((flags & 15) == 1) {
            int kind = flags >>> 4;
            int duration = Math.max(0, memory.get(a.optInt(1), ctx));
            boolean wolf3 = compatibility.wolf3Format, setting = flags == 0x41 || flags == 0x91 || flags == 0xd1 || flags == 0xf1 || flags == 0x101 || flags == 0x111;
            if (!setting && kind > 3 && !(wolf3 && (kind <= 19 || kind >= 50 && kind <= 52))) { approximate(290, "Efecto de personaje " + kind + " pendiente"); return; }
            // 2.22 FUN_00467070 resolves only argument 2 via FUN_00452590.
            // The second endpoint belongs to picture effects, not character effects.
            int target = memory.get(a.getInt(2), ctx);
            if (target == -1) target = ctx.eventId;
            Actor actor = target == -2 ? hero
                    : target <= -3 && target >= -7 ? party[-3 - target] : actors.get(target);
            if (dryRun) return;
            if (actor != null) {
                if (setting) actor.setEffect(flags, memory.get(a.optInt(4), ctx), duration, frameCount);
                else if (kind > 3) changeActor(actor, kind, a, strings(c), ctx);
                else effectActor(actor, kind, a, ctx);
            }
            return;
        }
        if (a.getInt(0) == 2 && a.length() >= 7) {
            float t = zoomT();
            zoomFrom = zoomFrom + (zoomTo - zoomFrom) * t;
            zoomTo = memory.get(a.getInt(6), ctx) / 100f;
            zoomCx = memory.get(a.getInt(4), ctx); zoomCy = memory.get(a.getInt(5), ctx);
            zoomStart = frameCount; zoomEnd = frameCount + (long) Math.max(0, memory.get(a.getInt(1), ctx)) * FrameStep.step;
            return;
        }
        if ((a.getInt(0) & 15) == 0) { pics.effect(a, memory, ctx, frameCount); return; }
        if ((a.getInt(0) & 15) == 3 && compatibility.wolf3Format) {
            int kind = a.getInt(0) >>> 4;
            int[] v = new int[5];
            for (int i = 0; i < 5; i++) v[i] = memory.get(a.optInt(i + 2), ctx);
            if (dryRun) return;
            String file = kind == 5 || kind == 6 ? memory.expand(strings(c), ctx) : "";
            if (pics.maskEffect(kind, v, file.isEmpty() ? null : maskImage(file))) return;
            if (kind != 7 && kind != 8) return;
            int first = Math.min(v[0], v[1]), last = Math.max(v[0], v[1]);
            for (int id = Math.max(-7, first); id <= Math.min(-2, last); id++) (id == -2 ? hero : party[-3 - id]).masked = kind == 7;
            for (Actor e : actors.values()) if (e.id >= first && e.id <= last || first <= -1 && last >= -1 && e.id == ctx.eventId) e.masked = kind == 7;
            return;
        }
        approximate(290, "Efecto " + a.getInt(0) + " no aplicado");
    }
    private static String strings(JSONObject c) { JSONArray s = c.optJSONArray("strings"); return s == null ? "" : s.optString(0, ""); }

    /** 290 on a character, the settings of WOLF 3 (3.69 00a097a0; chars and linked). Time and delay do not count. */
    private void changeActor(Actor actor, int kind, JSONArray a, String text, Memory.Ctx ctx) throws Exception {
        int value = memory.get(a.optInt(4), ctx), raw = a.optInt(4);
        switch (kind) {
            case 5: actor.fixedPattern = value; break;
            case 6: actor.height = value; break;
            case 7: movePixels(actor, value, memory.get(a.optInt(5), ctx)); if (actor == hero) followCamera(); break;
            case 8: actor.steps = raw > 0; break;
            case 10: actor.option(1, raw > 0); break;
            case 11: actor.option(2, raw > 0); break;
            case 12: actor.option(4, raw > 0); break;
            case 14: actor.option(16, raw > 0); break;
            case 18: actor.full = raw > 0; break;
            case 19: actor.pattern = Math.max(0, Math.min(4, value - 1)); actor.walk.show(actor.pattern); break;
            case 50: setGraphic(actor, memory.expand(text, ctx)); break;
            case 51: {
                String file = memory.expand(text, ctx);
                if (file.equals("<CLEAR>")) actor.layers = null;
                else if (value == 0) setGraphic(actor, file);
                else actor.layer(value, file);
                break;
            }
            case 52: pics.link(actor.id, value, a.optInt(5), a.optInt(6) != 0); break;
            default: approximate(290, "Efecto de personaje " + kind + " pendiente");
        }
    }
    /** A sheet for the character; without one it is not seen and loses its other sheets. */
    private void setGraphic(Actor a, String file) {
        int member = -3 - a.id;
        if (a == hero) heroGraphic = file;
        else if (member >= 0 && member < party.length) {
            while (followers.size() <= member) followers.add("");
            followers.set(member, file);
        } else a.graphic = file;
        if (file.isEmpty()) a.layers = null;
    }
    void effectActor(Actor actor, int kind, JSONArray a, Memory.Ctx ctx) {
        int p1 = memory.get(a.optInt(4), ctx), p2 = memory.get(a.optInt(5), ctx), p3 = memory.get(a.optInt(6), ctx);
        // Flash and blink colours are clamped to -100..100 (2.22 FUN_00467070); shake values are not.
        if (kind != 1) { p1 = Math.max(-100, Math.min(100, p1)); p2 = Math.max(-100, Math.min(100, p2)); p3 = Math.max(-100, Math.min(100, p3)); }
        int time = Math.max(0, memory.get(a.optInt(1), ctx));
        if (kind == 1) {
            actor.shakeX = p1; actor.shakeY = p2; actor.shakeTimes = p3;
            actor.shakeDuration = time; actor.shakeStart = frameCount;
        } else if (kind == 0) {
            actor.flashRgb = new int[]{p1, p2, p3}; actor.flashDuration = time; actor.flashStart = frameCount;
        } else {
            actor.blinkKind = time <= 0 || p1 == 0 && p2 == 0 && p3 == 0 ? 0 : kind;
            actor.blinkRgb = new int[]{p1, p2, p3}; actor.blinkInterval = time; actor.blinkStart = frameCount;
        }
    }
    @Override public void mapShake(int flags, int duration) {
        int type = (flags >> 8) & 15;
        if (type == 2) { shakeX.stop(); shakeY.stop(); return; }
        if (type > 2 || (flags & ~0xfff) != 0) { approximate(280, "Opciones de sacudida 0x" + Integer.toHexString(flags)); return; }
        if (dryRun) return;
        (type == 1 ? shakeX : shakeY).start(flags & 15, (flags >> 4) & 15, duration);
    }
    /** Game.dat letter padding as the text layout uses it (WolfCompatibility.letterPadding). */
    float letterPadding() {
        int raw = config == null ? 0 : config.optInt("textPadding", 0);
        return compatibility == null ? raw : compatibility.letterPadding(raw);
    }
    float zoomT() { return zoomEnd <= zoomStart ? 1 : Math.min(1, Math.max(0, (frameCount - zoomStart) / (float) (zoomEnd - zoomStart))); }

    /** 123. Returns 2/4/6/8 for held directions, 10 confirm, 11 cancel. Mapping of the flag bits is provisional. */
    /**
     * 123 Take Input (input_key.hexpat): flags byte 0 options (bit 7 wait for input), byte 1 type (0 basic, 1 keyboard,
     * 2 pad, 3 mouse; bit 4 specific key). Basic options: bits 0-3 direction set, 0x10 Confirm, 0x20 Cancel, 0x40 Sub-Key.
     * Results (manual): directions 1-9 as the numpad, Confirm 10, Cancel 11, Sub-Key 12, keyboard 100~, pad 300~.
     */
    @Override public int key(int flags, int keyCode) throws Interpreter.Unsupported {
        int opt = flags & 0xFF, type = (flags >> 8) & 15;
        boolean wait = (opt & 0x80) != 0, specific = (flags & 0x1000) != 0;
        Memory.Ctx ctx = eventCtx(-1);
        int first = memory.get(9000015, ctx), next = memory.get(9000016, ctx);
        if (type == 3 && (opt & 15) == 0 && (flags & 0xf000) == 0 && (flags >>> 16) <= 4)
            return input.readMouse(flags);
        // High modes on basic inputs and keys (Input.keyHighMode).
        if ((flags >>> 16) == 1 && (flags & 0xE000) == 0) flags &= 0xFFFF;
        else {
            int v = input.keyHighMode(flags, keyCode); if (v >= 0) return v;
            // "Any pad button" in a high mode: the rule measured on "any key" (Input.anyKeyMode); the pad itself is not measured.
            int high = flags >>> 16;
            if ((flags & 0xFF7F) == 0x200 && high >= 2 && high <= 4) {
                if (input.padOff) return 0;
                int bits = Input.OK | Input.CANCEL | Input.SUB;
                if (high == 4) return input.heldFrames(bits);
                bits &= high == 2 ? input.now & ~input.before : input.before & ~input.now;
                int best = 0;
                for (int i = 0; i < 3; i++) if ((bits & new int[]{Input.OK, Input.CANCEL, Input.SUB}[i]) != 0) {
                    int k = memory.get(9000055 + i, ctx); if (k > 0 && (best == 0 || k < best)) best = k;
                }
                return best;
            }
        }
        if ((flags & ~0x1FFF) != 0) throw new Interpreter.Unsupported(123, "Variante de Input Key 0x" + Integer.toHexString(flags));
        switch (type) {
            case 0: {
                if ((opt & 0x10) != 0 && fired(Input.OK, wait, memory.get(9000059, ctx) == 1, first, next)) return 10;
                if ((opt & 0x20) != 0 && fired(Input.CANCEL, wait, memory.get(9000060, ctx) == 1, first, next)) return 11;
                if ((opt & 0x40) != 0 && fired(Input.SUB, wait, false, first, next)) return 12;
                int mode = opt & 15, d = input.now & Input.DIRS;
                if (mode == 0 || mode > 8 || d == 0) return 0;
                if (wait) {
                    boolean any = false;
                    for (int bit = Input.DOWN; bit <= Input.UP; bit <<= 1) any |= (d & bit) != 0 && input.waitTrigger(bit, true, first, next);
                    if (!any) return 0;
                }
                int v = input.readDirection(mode, d);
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
            case 1: case 2: {
                if (wait && type == 1) return input.waitKey(keyCode, specific, compatibility.wolf3Format);
                java.util.Set<Integer> keys;
                if (type == 1) keys = input.keys();
                else {
                    keys = new java.util.HashSet<>();
                    if (!input.padOff) {
                        int now = input.now & ~input.keyed; // the buttons on the screen stand for both devices
                        for (int i = 0; i < 3; i++) if ((now & 1 << i) != 0) keys.add(memory.get(9000055 + i, ctx));
                        keys.addAll(input.padNow);
                    }
                }
                if (wait && !(specific && !compatibility.wolf3Format) && (input.now & ~input.before & (Input.OK | Input.CANCEL | Input.SUB)) == 0 && !input.newPad()) return 0;
                if (specific) return keys.contains(keyCode) ? keyCode : 0;
                int best = 0;
                for (int k : keys) if (k > 0 && (best == 0 || k < best) && (type != 1 || Input.anyKey(k))) best = k;
                return best;
            }
            case 4: case 5: // 5: the pad's POV hat
                // Device type 4 (0x400..0x40F): GamePro 3.717 with no gamepad answers 0 to every option, also during a
                // 125 click. Probably the pad's analog axes; Wolfrium has no analog device.
                if ((flags & 0xF000) == 0) return 0;
                throw new Interpreter.Unsupported(123, "Variante de Input Key 0x" + Integer.toHexString(flags));
            default: {
                // Mouse: the touch screen acts as the mouse (taps are left clicks).
                switch (opt & 15) {
                    // Click state: Left-Click 20, Right-Click 21 (editor text "Mouse: Left-Click (20) Right-Click (21)").
                    case 0: return (opt & 0x10) != 0 && input.mouseNow ? 20 : 0;
                    case 1: return input.mouseX;
                    case 2: return input.mouseY;
                    case 3: return 0;
                    default: throw new Interpreter.Unsupported(123, "Variante de ratón " + (opt & 15));
                }
            }
        }
    }

    boolean fired(int bit, boolean wait, boolean repeat, int first, int next) {
        return wait ? input.waitTrigger(bit, repeat, first, next) : (input.now & bit) != 0;
    }

    static int numpad(int d) { return Input.numpad(d); }

    @Override public void autoInput(int flags, int keyCode) {
        if (!input.automatic(flags, keyCode)) approximate(125, "Entrada automática de ratón");
    }

    @Override public void inputToggle(int flags, int keyCode) throws Interpreter.Unsupported {
        if (!input.toggle(flags, keyCode)) throw new Interpreter.Unsupported(126, "Variante de activar/desactivar entrada 0x" + Integer.toHexString(flags));
    }

    long dirPressFrame, dirNextReport, dirReportFrame = -1;

    /**
     * Engine key repeat for direction input: reported on the press frame, then after "first wait" frames and every
     * "next wait" frames (system variables 15 and 16, set by the base system's Set Key Repeat).
     */
    boolean directionReported() {
        if (dirReportFrame == frameCount) return true;
        if (frameCount < dirNextReport) return false;
        int first = memory.get(9000015, eventCtx(-1)), next = memory.get(9000016, eventCtx(-1));
        dirNextReport = frameCount + FrameStep.step * (frameCount == dirPressFrame || dirReportFrame < dirPressFrame ? Math.max(1, first > 0 ? first : 20) : Math.max(1, next > 0 ? next : 4));
        dirReportFrame = frameCount;
        return true;
    }

    @Override public void eraseEvent(int eventId) { Actor a = actors.get(eventId); if (a != null) a.erased = true; parallelMap.remove(eventId); }
    @Override public void eraseEvent(int eventId, int frames) {
        Actor a = actors.get(eventId);
        if (a == null || a.erased) return;
        a.fadeLeft = frames; a.fadeTotal = frames; a.fadeBase = a.opacity;
    }
    @Override public void eraseSelf(int eventId, int frames) {
        Actor a = actors.get(eventId);
        if (a == null || a.erased) return;
        if (frames <= 0) { eraseEvent(eventId, 0); return; }
        // Self-erase with fade starts one frame later than an erase ordered by another event.
        a.fadeLeft = frames + 1; a.fadeTotal = frames; a.fadeBase = a.opacity;
    }
    /** One frame of the 173 fades (2.22 FUN_004474a0): erase when nothing is left, else opacity = base * left / total. */
    void fadeErasing() {
        for (Actor a : actors.values()) {
            if (a.fadeTotal < 0 || a.erased) continue;
            // The frame that erases it also counts: 3.691 then reads -base / total (124 item 26).
            a.fadeLeft -= FrameStep.step;
            a.opacity = a.fadeBase * Math.min(a.fadeTotal, a.fadeLeft) / Math.max(1, a.fadeTotal);
            if (a.fadeLeft < 0) { a.fadeTotal = -1; eraseEvent(a.id); }
        }
    }
    @Override public void reserve(int ceId) { if (!dryRun) reservedCommon = ceId; }
    @Override public void reserveMapEvent(int eventId, int page) {
        if (dryRun) return;
        Actor a = actors.get(eventId);
        if (a == null || a.erased || a.fadeTotal >= 0) return;
        if (!compatibility.wolf3Format) {
            // WOLF 2 checks page < event.pageCount (2.22 FUN_0045e350; r211bad).
            JSONArray pages = a.event.optJSONArray("pages");
            if (page < 0 || pages == null || page >= pages.length()) return;
        }
        a.startRequested = true;
    }
    @Override public void returnToTitle() { if (!dryRun) handler.post(() -> restart(2)); }
    @Override public void endGame() { if (!dryRun) handler.post(this::finish); }
    @Override public void approximate(int code, String reason) { record("Aproximado: comando " + code + " · " + reason); }

    File saveRoot() {
        return dryRun ? new File(getCacheDir(), "validation-saves") : gameDir != null ? new File(gameDir, "saves") : new File(getFilesDir(), "saves/" + getPackageName());
    }

    @Override public File saveFile(String name) {
        String safe = name.replace('\\', '/').replace("..", "_").replaceAll("^/+", "");
        // Imported games keep their saves inside their own folder (deleting the game deletes them); APKs per package.
        File root = saveRoot();
        if (safe.isEmpty()) return new File(root, "unnamed.sav");
        // WOLF runs on Windows, where file names ignore case ("Save/system.sav" and "Save/System.sav" are one file):
        // each path part reuses an existing entry that differs only in case.
        File file = root;
        for (String part : safe.split("/")) {
            if (part.isEmpty()) continue;
            File exact = new File(file, part);
            if (!exact.exists()) {
                String[] names = file.list();
                if (names != null) for (String n : names) if (n.equalsIgnoreCase(part)) { exact = new File(file, n); break; }
            }
            file = exact;
        }
        return file;
    }

    // ---------------------------------------------------------------- compatibility validation

    /** Dry run: commands are decoded and executed without UI, audio, map changes or real save files. */
    boolean dryRun;

    /**
     * Runs every command of every common event and map page through the interpreter in isolation and writes
     * a report (files/validation.txt): supported, unsupported (with reason) and approximated variants.
     * Started with: adb shell am start -n <package>/org.wolfnative.sample.MainActivity --ez validate true
     */
    void runValidation() {
        dryRun = true;
        issues.clear();
        TreeMap<Integer, int[]> perCode = new TreeMap<>();
        HashMap<String, Integer> failures = new HashMap<>(), stateDependent = new HashMap<>();
        int structural = 0;
        Interpreter v = new Interpreter(this, "validación", true, new JSONArray(), eventCtx(-1));
        ArrayList<Object[]> lists = new ArrayList<>();
        try {
            for (int i = 0; i < commonEvents.length(); i++) {
                JSONObject ce = commonEvents.getJSONObject(i);
                lists.add(new Object[]{ce.getJSONArray("commands"), new Memory.Ctx(0, -1, ce.getInt("id"))});
            }
            for (int i = 0; i < maps.length(); i++) {
                JSONArray events = mapAt(i).getJSONArray("events");
                for (int e = 0; e < events.length(); e++) {
                    JSONArray pages = events.getJSONObject(e).getJSONArray("pages");
                    for (int p = 0; p < pages.length(); p++) lists.add(new Object[]{pages.getJSONObject(p).getJSONArray("commands"), new Memory.Ctx(i, events.getJSONObject(e).getInt("id"), -1)});
                }
            }
            for (Object[] list : lists) {
                JSONArray cmds = (JSONArray) list[0];
                for (int k = 0; k < cmds.length(); k++) {
                    JSONObject c = cmds.getJSONObject(k);
                    int code = c.getInt("code");
                    int[] count = perCode.computeIfAbsent(code, x -> new int[5]);
                    count[0]++;
                    if (Interpreter.CONTEXT_CODES.contains(code)) { structural++; count[2]++; continue; }
                    int approximationsBefore = issues.values().stream().mapToInt(Integer::intValue).sum();
                    try {
                        v.validate(c, (Memory.Ctx) list[1]);
                        int approximationsAfter = issues.values().stream().mapToInt(Integer::intValue).sum();
                        count[approximationsAfter > approximationsBefore ? 3 : 1]++;
                    }
                    catch (Interpreter.StateError u) { count[4]++; stateDependent.merge("comando " + code + " · " + u.getMessage(), 1, Integer::sum); }
                    catch (Interpreter.Unsupported u) { failures.merge("comando " + code + " · " + u.getMessage(), 1, Integer::sum); }
                    catch (Exception ex) { failures.merge("comando " + code + " · error " + ex, 1, Integer::sum); }
                }
            }
        } catch (Exception e) { Log.e(TAG, "Validation", e); }
        int total = 0, executed = 0, approximated = 0, dependent = 0;
        for (int[] c : perCode.values()) { total += c[0]; executed += c[1]; approximated += c[3]; dependent += c[4]; }
        StringBuilder r = new StringBuilder();
        r.append("Juego: ").append(config.optString("title")).append(" (").append(config.optString("formatFamily")).append(")\n");
        r.append(String.format(Locale.ROOT, "Comandos: %d · ejecutados sin aviso: %d · estructurales omitidos: %d · aproximados: %d · dependen del estado: %d · fallos: %d%n", total, executed, structural, approximated, dependent, total - executed - structural - approximated - dependent));
        r.append("Prueba aislada de comandos. NO mide jugabilidad, fidelidad visual ni cobertura de partidas completas.\n");
        r.append("\nPor codigo (total / sin aviso / estructurales / aproximados / dependen del estado):\n");
        for (Map.Entry<Integer, int[]> e : perCode.entrySet()) {
            int[] n = e.getValue();
            r.append(String.format(Locale.ROOT, "  %4d  %6d / %6d / %6d / %6d / %6d%n", e.getKey(), n[0], n[1], n[2], n[3], n[4]));
        }
        r.append("\nNo soportado (motivo · veces):\n");
        failures.entrySet().stream().sorted((x, y) -> y.getValue() - x.getValue()).forEach(e -> r.append("  ").append(e.getKey()).append(" · ").append(e.getValue()).append('\n'));
        r.append("\nDepende del estado (no verificado con valores validos de una partida):\n");
        stateDependent.entrySet().stream().sorted((x, y) -> y.getValue() - x.getValue()).forEach(e -> r.append("  ").append(e.getKey()).append(" · ").append(e.getValue()).append('\n'));
        r.append("\nAproximado (motivo · veces):\n");
        issues.entrySet().stream().sorted((x, y) -> y.getValue() - x.getValue()).forEach(e -> r.append("  ").append(e.getKey()).append(" · ").append(e.getValue()).append('\n'));
        try { java.nio.file.Files.write(new File(getExternalFilesDir(null), "validation.txt").toPath(), r.toString().getBytes("UTF-8")); } catch (Exception e) { Log.e(TAG, "Validation report", e); }
        Log.i(TAG, "VALIDATION " + r.toString().split("\n")[1]);
        issues.clear();
        dryRun = false;
        restart();
    }

    /** Engine start values of system variables (read from the WOLF player's debug window at the title screen). */
    static final int[][] SYSTEM_DEFAULTS = {{15, 16}, {16, 5}, {52, 144}, {53, 145}, {54, 146}, {55, 301}, {56, 302}, {57, 303}};
    /** Saves made before SYSTEM_DEFAULTS existed stored 0 for these variables; marks newer saves. */
    static final int SAVE_DEFAULTS_VERSION = 2;

    /**
     * PC startup values before any parallel common runs that depend on the screen or the version (the fixed ones are in
     * Memory.systemDefault). Missing fields in old saves get defaults; an explicit zero remains a valid coordinate.
     * Positions follow the tile size, and from WOLF 3.5 a 20x15 grid of the screen (3.717 at
     * 1920x1080 with 32 px tiles against 3.248 and 3.17 at 1920 and 1280 with 16 px ones).
     */
    void initializeSystemVariables() {
        updateKeyboardBindings();
        boolean wolf3 = "wolf3".equals(config.optString("formatFamily")), screen = wolf3 && editor35();
        double ux = screen ? SW / 20.0 : TS, uy = screen ? SH / 15.0 : TS;
        int[][] values = {{1, (int)(ux / 2)}, {2, (int)(uy * 9.5)}, {3, (int)(ux * 10)}, {4, screen ? SH / 5 : 170 / choiceScale()},
                {5, (int)(ux * 10)}, {6, (int)(uy * 4.3 + 1e-6)}, {8, SW == 320 && SH == 240 ? 12 : SW == 640 ? 22 : 28},
                {40, (int)(ux * 4.7 + 1e-6)}, {41, (int)(uy * 12.5)}};
        for (int[] v : values) memory.numbers.putIfAbsent(9000000L + v[0], v[1]);
        if (!oldEngine()) memory.numbers.putIfAbsent(9000023L, 10 / choiceScale());
        if (!wolf3) {
            memory.numbers.putIfAbsent(9000026L, -1); memory.numbers.putIfAbsent(9000027L, -1);
            // 1 on 2.2961, -1 up to 2.27.
            if (config.optInt("playerVersion") >= 229) { memory.numbers.putIfAbsent(9000134L, 1); memory.numbers.putIfAbsent(9000135L, 1); }
        } else for (int[] v : new int[][]{{125, 5}, {129, 100}, {130, 100}, {134, 1}, {135, 1}}) memory.numbers.putIfAbsent(9000000L + v[0], v[1]);
        if (!screen) for (int n : new int[]{34, 38, 93, 94, 99, 150}) memory.numbers.putIfAbsent(9000000L + n, -1);
        for (int n : new int[]{121, 136, 137, 139, 140, 141}) memory.numbers.putIfAbsent(9000000L + n, -1);
        if (compatibility.sys115 >= 324) { memory.numbers.put(9000137L, 100); memory.numbers.putIfAbsent(9000146L, 1); }
        if (compatibility.sys115 >= 324) memory.numbers.putIfAbsent(9000048L, -1); else memory.numbers.putIfAbsent(9000146L, -1);
        if (screen) { memory.numbers.put(9000136L, 1000); memory.numbers.put(9000140L, 0); }
        if (gamePro()) { memory.numbers.put(9000139L, 1); memory.numbers.put(9000141L, 1); }
        if (oldEngine()) for (int n : new int[]{113, 120}) memory.numbers.putIfAbsent(9000000L + n, -1);
        else memory.numbers.putIfAbsent(9000120L, resets);
        if (!oldEngine()) { memory.numbers.putIfAbsent(9000049L, -1); memory.numbers.putIfAbsent(9000050L, -1); }
    }

    /** Sys26/27 (WOLF 3 choice window X/Y margin): start values read in the players; -999 under the 2.29 behaviour. */
    void setChoiceMargins() {
        if (!"wolf3".equals(config.optString("formatFamily"))) return;
        int v = choiceLayout3() ? choiceMarginDefault() : -999;
        memory.numbers.put(9000026L, v); memory.numbers.put(9000027L, v);
    }

    /** The BGS channels other than 0. */
    private JSONArray savedBacks() throws JSONException {
        JSONArray all = new JSONArray();
        for (Map.Entry<Integer, BackSound> e : backChannels.entrySet()) {
            BackSound b = e.getValue();
            all.put(new JSONObject().put("channel", e.getKey()).put("bgs", b.file).put("bgsNumber", b.number).put("bgsVolume", b.fade.requested)
                .put("bgsPitch", (double) b.pitch).put("bgsLoop", b.loopAsked).put("bgsPan", b.pan).put("bgsTold", new JSONArray(b.told)));
        }
        return all;
    }
    /** One channel of a save, in the fields. */
    private void loadBack(JSONObject st) {
        playAmbience(st.optString("bgs"), st.optInt("bgsNumber", -1), st.optInt("bgsVolume", 100), (float) st.optDouble("bgsPitch", 1), st.optInt("bgsLoop"));
        ambiencePan = st.optInt("bgsPan"); if (ambience != null && ambiencePan != 0) setVolume(ambience, ambienceFade.volume, ambiencePan);
        JSONArray t = st.optJSONArray("bgsTold");
        ambienceTold = t != null ? new int[]{t.optInt(0), t.optInt(1), t.optInt(2)} : new int[]{ambiencePan, st.optInt("bgsVolume"), (int) Math.round(st.optDouble("bgsPitch", 1) * 100)};
    }

    @Override public void saveGame(File file) throws Exception {
        if (dryRun) return;
        JSONObject snap = memory.snapshot();
        snap.put("defaultsVersion", SAVE_DEFAULTS_VERSION);
        snap.getJSONObject("numbers").put("9000028", system(28)).put("9000029", system(29)).put("9000030", system(30));
        snap.put("elapsedMs", SystemClock.uptimeMillis() - playStart);
        JSONObject state = new JSONObject().put("map", mapId).put("x", hero.x).put("y", hero.y).put("direction", hero.direction)
            .put("bgm", musicFile).put("bgmNumber", musicNumber).put("bgmVolume", musicFade.requested).put("bgmPitch", (double) musicPitch).put("bgmLoop", musicLoopAsked)
            .put("bgs", ambienceFile).put("bgsNumber", ambienceNumber).put("bgsVolume", ambienceFade.requested).put("bgsPitch", (double) ambiencePitch).put("bgsLoop", ambienceLoopAsked)
            .put("bgmPan", musicPan).put("bgsPan", ambiencePan).put("bgsTold", new JSONArray(ambienceTold)).put("bgsChannels", savedBacks())
            .put("tone", new JSONArray(screenTone.target()))
            .put("heroGraphic", heroGraphic).put("pictures", pics.snapshot()).put("screenMask", pics.mask.save())
            .put("hero", heroSettings()).put("followers", new JSONArray(followers)).put("followerOpacity", followerOpacity)
            .put("partyHidden", partyHidden).put("locks", inputLocks()).put("zoom", new JSONArray().put((double) zoomTo).put((double) zoomCx).put((double) zoomCy));
        MapState.save(this, state);
        snap.put("state", state);
        SafeFile.write(file, snap.toString().getBytes("UTF-8"));
    }

    /**
     * The hero's route settings (animation, direction fix, slip, speed, frequencies, opacity) and the 290 screen zoom
     * are part of a WOLF save: its hero record (SavePart4) and SavePart1 fields 12-22 (Alternate DiMansion Diary:
     * centre 320,160 and zoom 200). That game sets them once on its title map (route 35/33 and 290 zoom 200) and
     * animates the heroine by changing files whose other cells are opaque, so a load that reset them drew black
     * blocks at a smaller scale. Saves from earlier builds lack them: they keep the values from before the load.
     */
    JSONObject heroSettings() throws JSONException {
        return new JSONObject().put("flagMask", hero.flagMask).put("flagBits", hero.flagBits).put("speed", hero.speed)
            .put("moveFrequency", hero.moveFrequency).put("animFrequency", hero.animFrequency).put("opacity", hero.opacity)
            .put("full", hero.full).put("height", hero.height);
    }

    void applyHeroSettings(JSONObject h) {
        hero.flagMask = h.optInt("flagMask"); hero.flagBits = h.optInt("flagBits"); hero.speed = h.optInt("speed", -1);
        hero.moveFrequency = h.optInt("moveFrequency", -1); hero.animFrequency = h.optInt("animFrequency", -1);
        hero.opacity = h.optInt("opacity", 255); hero.full = h.optBoolean("full", hero.full); hero.height = h.optInt("height");
    }

    /** What 126 has disabled. */
    JSONObject inputLocks() throws JSONException {
        return new JSONObject().put("basic", new JSONArray(input.basicState)).put("keys", new JSONArray(input.keysOff)).put("keysOn", new JSONArray(input.keysOn))
            .put("keyboard", input.keyboardOff).put("mouse", input.mouseOff).put("pad", input.padOff);
    }

    void applyInputLocks(JSONObject o) {
        JSONArray basic = o.optJSONArray("basic"), keys = o.optJSONArray("keys");
        for (int i = 0; i < 8; i++) input.basicState[i] = basic == null ? 0 : basic.optInt(i);
        input.keysOff.clear(); for (int i = 0; keys != null && i < keys.length(); i++) input.keysOff.add(keys.optInt(i));
        keys = o.optJSONArray("keysOn"); input.keysOn.clear(); for (int i = 0; keys != null && i < keys.length(); i++) input.keysOn.add(keys.optInt(i));
        input.keyboardOff = o.optBoolean("keyboard"); input.mouseOff = o.optBoolean("mouse"); input.padOff = o.optBoolean("pad");
    }

    static final java.util.regex.Pattern SAVE_NAME = java.util.regex.Pattern.compile("(?i)savedata(-?\\d{1,9})\\.sav");

    /** Applied after the current frame: replaces variables, the changeable DB and the position. */
    @Override public void loadGame(File file) throws Exception {
        if (dryRun) return;
        String text = new String(java.nio.file.Files.readAllBytes(file.toPath()), "UTF-8");
        JSONObject snap = new JSONObject(modernText() ? WolfText.oneBreak(text) : text); // saves of older versions have the breaks of the files
        handler.post(() -> {
            try {
                Bitmap before = game == null ? null : game.captureScene();
                JSONObject heroBefore = heroSettings();
                float zoomBefore = zoomFrom + (zoomTo - zoomFrom) * zoomT(), cxBefore = zoomCx, cyBefore = zoomCy;
                newState();
                if (before != null) {
                    // Fade from the screen the load was chosen on into the loaded game (PC shows a fade; duration unmeasured).
                    frozenScreen = before; transition.prepare();
                    transition.start(frameCount, LOAD_TRANSITION_FRAMES, false, false);
                    approximate(220, "Transición al cargar sin medir en el PC");
                }
                scheduler.reset(false);
                JSONObject st = snap.optJSONObject("state");
                Map<Integer, Integer> startPages = st != null && st.has("events") ? MapState.startPages(this, st.optInt("map")) : null;
                memory.restore(snap);
                initializeSystemVariables();
                // Saves from earlier builds carried 0 where the engine has start values (key repeat 0 = repeat every frame).
                if (snap.optInt("defaultsVersion") < 1)
                    for (int[] d : SYSTEM_DEFAULTS) if (memory.get(9000000 + d[0], eventCtx(-1)) == 0) memory.numbers.put(9000000L + d[0], d[1]);
                // Saves before version 2 never had Sys26/27 set (both 0): give them the player's start values.
                if (snap.optInt("defaultsVersion") < 2 && memory.get(9000026, eventCtx(-1)) == 0 && memory.get(9000027, eventCtx(-1)) == 0)
                    setChoiceMargins();
                // The number of the save is not in the file (2.22 FUN_004ab7b0 sets it once the file is read).
                java.util.regex.Matcher slot = SAVE_NAME.matcher(file.getName());
                if (slot.matches()) memory.set(9000025, Integer.parseInt(slot.group(1)), eventCtx(-1));
                playStart = SystemClock.uptimeMillis() - snap.optLong("elapsedMs", snap.getJSONObject("numbers").optLong("9000030", 0));
                playFrameOffset = snap.getJSONObject("numbers").optLong("9000028", 0) - FrameStep.turns(frameCount);
                millisWriteFrame = Long.MIN_VALUE;
                if (st != null) {
                    hero.x = st.optInt("x"); hero.y = st.optInt("y"); hero.direction = st.optInt("direction", 2);
                    heroGraphic = st.optString("heroGraphic", heroGraphic); followers.clear();
                    applyHeroSettings(st.optJSONObject("hero") != null ? st.optJSONObject("hero") : heroBefore);
                    JSONArray f = st.optJSONArray("followers");
                    if (f != null) for (int i = 0; i < f.length(); i++) followers.add(f.optString(i));
                    followerOpacity = st.optInt("followerOpacity", followerOpacity);
                    partyHidden = st.optBoolean("partyHidden", partyHidden);
                    JSONArray z = st.optJSONArray("zoom");
                    zoomFrom = zoomTo = z != null ? (float) z.optDouble(0, 1) : zoomBefore;
                    zoomCx = z != null ? (float) z.optDouble(1) : cxBefore; zoomCy = z != null ? (float) z.optDouble(2) : cyBefore;
                    zoomStart = zoomEnd = frameCount;
                    loadMap(st.optInt("map"));
                    lastHeroCamX = Float.NaN;
                    if (startPages != null) MapState.restore(this, st, startPages);
                    // The events that were walking have taken one more turn when the loaded map is first seen (2.29, 3.69; 17, 18, 34).
                    if (startPages != null) for (Actor a : new ArrayList<>(actors.values())) updateEvent(a, frameCount);
                    if (music == null || !st.optString("bgm").equals(musicFile)) playMusic(st.optString("bgm"), st.optInt("bgmLoop"));
                    // The track as it was saved; a save from an earlier build only has its file.
                    if (music != null && st.has("bgmNumber")) {
                        musicNumber = st.optInt("bgmNumber", -1);
                        musicFade.requested = musicFade.base = st.optInt("bgmVolume", 100);
                        musicFade.set(generalVolume(0, musicFade.requested)); musicPan = st.optInt("bgmPan"); setVolume(music, musicFade.volume, musicPan);
                        float pitch = (float) st.optDouble("bgmPitch", 1);
                        if (pitch != musicPitch) { setPitch(music, pitch); musicPitch = pitch; }
                    }
                    // Background sound and screen tone; saves from earlier builds lack them.
                    loadBack(st);
                    JSONArray backs = st.optJSONArray("bgsChannels");
                    if (backs != null && compatibility.soundChannels) for (int i = 0; i < backs.length(); i++) {
                        useBack(backs.getJSONObject(i).getInt("channel")); loadBack(backs.getJSONObject(i)); useBack(0);
                    }
                    JSONArray tone = st.optJSONArray("tone");
                    if (tone != null) for (int i = 0; i < 3; i++) screenTone.set(i, tone.optInt(i, 100));
                    pics.links.clear();
                    pics.mask.clear();
                    if (st.has("screenMask")) { pics.mask.size(SW, SH); pics.mask.load(st.optJSONArray("screenMask")); }
                    pics.restore(st.optJSONArray("pictures"), frameCount);
                    // WOLF 3 loads what 126 had disabled when it saved; WOLF 2 leaves the inputs as they are.
                    if (compatibility.wolf3Format && st.has("locks")) applyInputLocks(st.getJSONObject("locks"));
                }
            } catch (Exception e) { fatal(e); }
        });
    }

    /**
     * 270 Party Graphics on the member list (manual): 0 Remove member [#], 1 Insert before member [#], 2 Replace member
     * [#], 3 Remove every member with the graphic. Member 1 is the hero (measured); a party has
     * up to 6 members. Followers are kept in order but not drawn yet.
     */
    @Override public void partyGraphic(int op, int position, String graphic) {
        ArrayList<String> members = new ArrayList<>();
        members.add(heroGraphic);
        members.addAll(followers);
        int i = Math.max(0, position - 1);
        switch (op) {
            case 0: if (i < members.size()) members.remove(i); break;
            case 1: members.add(Math.min(i, members.size()), graphic); break;
            case 2: while (members.size() <= i) members.add(""); members.set(i, graphic); break;
            case 3: members.removeIf(graphic::equals); break;
        }
        while (members.size() > 6) members.remove(members.size() - 1);
        heroGraphic = members.isEmpty() ? "" : members.get(0);
        followers.clear();
        for (int k = 1; k < members.size(); k++) followers.add(members.get(k));
    }

    /**
     * Party members 2..6 (124 targets -3..-7): always present, even without a graphic, and moved along the hero's
     * path. Measured in Misao (2.0x) and Claire (2.20): member k (1-based) repeats the hero's
     * step taken 2k steps earlier; all start on the hero. Read in 2.22 FUN_00446730 (step history, speed copied from
     * the hero; 270 special 0x30 makes them step with the hero instead).
     */
    final Actor[] party = {new Actor(-3), new Actor(-4), new Actor(-5), new Actor(-6), new Actor(-7)};
    final ArrayList<int[]> heroSteps = new ArrayList<>();

    void gatherParty() {
        for (Actor m : party) { m.x = hero.x; m.y = hero.y; m.oldX = hero.x; m.oldY = hero.y; m.movedAt = 0; m.resetMotion(); m.direction = hero.direction; }
        heroSteps.clear();
    }

    void followHero(int dx, int dy, long now) {
        if (!partyFlag9) return;
        heroSteps.add(0, new int[]{dx, dy});
        int spacing = Math.max(1, memory.get(9000037, eventCtx(-1))); // 2.22 FUN_00446730; spacing
        while (heroSteps.size() > Math.max(100, Math.min(10000, spacing * 6))) heroSteps.remove(heroSteps.size() - 1);
        for (int k = 0; k < party.length; k++) {
            int index = spacing * (k + 1);
            int[] d = partyFlag3 ? new int[]{dx, dy} : index < heroSteps.size() ? heroSteps.get(index) : null;
            if (d == null || d[0] == 0 && d[1] == 0) continue;
            Actor m = party[k];
            m.full = hero.full; m.speed = hero.speed;
            faceStep(m,d[0],d[1]);
            step(m, d[0], d[1], now);
        }
    }

    /** Graphics kept by 270 special 0x70 (restored by 0x80). */
    final ArrayList<String> savedParty = new ArrayList<>();
    /** 270 special 0x30/0x40 and 0x90/0xa0 flags (2.22 DAT_00a14581, DAT_00a18c71); their use is not specified yet. */
    boolean partyFlag3, partyFlag9 = true;
    int followerOpacity = 255;
    /** 270 special 5 (hide the party) until special 6: 3.69 reads the hero's opacity (124/26) as −32768 meanwhile. */
    boolean partyHidden;

    /**
     * 270 operation 4, 2.22 FUN_00465d90, over members 0 (hero) .. 5: 0 close gaps (graphics in order, empty ones last);
     * 1 empty every member, hero included; 2 gather the followers on the hero; 3/4 flag on/off; 5/6 every member's
     * opacity 0/255; 7 remember the graphics; 8 restore them (missing ones empty); 9/10 flag on/off.
     */
    @Override public void partySpecial(int sub) {
        ArrayList<String> members = new ArrayList<>();
        members.add(heroGraphic); members.addAll(followers);
        while (members.size() < 6) members.add("");
        switch (sub) {
            case 0: {
                ArrayList<String> packed = new ArrayList<>();
                for (String g : members) if (!g.isEmpty()) packed.add(g);
                while (packed.size() < 6) packed.add("");
                members = packed; break;
            }
            case 1: for (int k = 0; k < members.size(); k++) members.set(k, ""); break;
            case 2: gatherParty(); return;
            case 3: partyFlag3 = true; return;
            case 4: partyFlag3 = false; return;
            case 5: hero.opacity = 0; followerOpacity = 0; partyHidden = true; return;
            case 6: hero.opacity = 255; followerOpacity = 255; partyHidden = false; return;
            case 7: savedParty.clear(); savedParty.addAll(members); return;
            case 8: for (int k = 0; k < members.size(); k++) members.set(k, k < savedParty.size() ? savedParty.get(k) : ""); break;
            case 9: partyFlag9 = true; return;
            case 10: partyFlag9 = false; return;
            default: approximate(270, "Operación especial de grupo " + sub); return;
        }
        heroGraphic = members.get(0);
        followers.clear();
        int last = members.size() - 1;
        while (last > 0 && members.get(last).isEmpty()) last--;
        for (int k = 1; k <= last; k++) followers.add(members.get(k));
    }

    @Override public int pictureInfo(int number, int item) { return pics.info(number, item, frameCount, ui); }
    @Override public int pictureInfo(int number, int item, boolean corrected) { return pics.info(number, item, frameCount, ui, corrected); }

    /**
     * Set Variable+ "Position" (manual): tile coordinates. Chip numbers follow the manual (0 transparent,
     * 1.. autotiles, then basic chips), i.e. the tileset flag index; tags use the same index.
     */
    /**
     * 242 Overwrite Map Chips. Layer is 1-based (Netorare Imouto Misaki writes layer 3 on its 3-layer maps, onto cells
     * whose third layer is empty). Chip numbers follow the manual (0 transparent, 1.. autotiles, then base chips, as in
     * Set Variable+ "Position"). Autotiles need the joins with neighbouring cells, not yet measured: reported.
     */
    @Override public void overwriteChips(int layer, int x, int y, int width, int height, int raw, int chip) throws Exception {
        if (dryRun || map == null) return;
        if (!chips.overwrite(layer, x, y, width, height, raw, chip))
            throw new Interpreter.Unsupported(242, "Autotile " + chip + " (uniones con vecinos sin medir)");
    }

    @Override public int positionInfo(int x, int y, int item, boolean precise) {
        if (item == 1 && precise) {
            // Precise: the event whose top-left precise position matches (manual).
            for (Actor a : actors.values()) if (!a.erased && a.page != null && a.x == x && a.y == y) return a.id;
            return -1;
        }
        if (item == 2 || item == 3) {
            if (chips.blocked(x, y, precise, heroSquare)) return 1;
            if (item == 3) {
                int tx = precise ? x >> 1 : x, ty = precise ? y >> 1 : y;
                for (Actor a : actors.values()) if (a.x >> 1 == tx && a.y >> 1 == ty && solid(a)) return 1;
            }
            return 0;
        }
        if (item > 10 && wolf3()) return newPosition(x, y, item, precise);
        if (precise) { x >>= 1; y >>= 1; }
        switch (item) {
            case 1:
                for (Actor a : actors.values()) if (!a.erased && a.page != null && a.x >> 1 == x && a.y >> 1 == y) return a.id;
                return -1;
            default: // 0 and 4-11: chips and tags, measured in the original Game.exe
                return chips.position(x, y, item);
        }
    }

    /** Items 11 on of WOLF 3 (tiles and chips, 3.691 and 3.739). Layers 4 and 5 are not in the order measured: a map with three reads -1. */
    private int newPosition(int x, int y, int item, boolean precise) {
        int tx = precise ? x >> 1 : x, ty = precise ? y >> 1 : y;
        if (item >= 11 && item <= 16) {
            int layer = 3 + (item - 11) % 2; if (layer >= layers) return -1;
            return item < 13 ? chips.layerChip(tx, ty, layer) : item < 15 ? chips.layerTag(tx, ty, layer) : chips.marks(tx, ty, layer);
        }
        if (item <= 19) return chips.marks(tx, ty, item - 17);
        switch (item) {
            case 20: { // the ways out: 1 up, 2 left, 4 right, 8 down
                if (precise) return chips.waysOut(x, y, loopX, loopY);
                int out = 0;
                for (int d : new int[]{8, 4, 6, 2}) {
                    int dx = dirX(d), dy = dirY(d);
                    if (chips.leaves(tx, ty, d) && chips.leaves(roundTile(tx + dx, loopX, mapW), roundTile(ty + dy, loopY, mapH), 10 - d)) out |= d == 8 ? 1 : d == 4 ? 2 : d == 6 ? 4 : 8;
                }
                return out;
            }
            case 21: for (int l = 0; l < layers; l++) if ((chips.marks(tx, ty, l) & 16) != 0) return 1; return 0;
            case 22: case 23: { // middle of the tile on the screen
                boolean wide = item == 22; int unit = precise ? TS / 2 : TS;
                return zoomed((wide ? x : y) * unit + unit / 2 - (int) (wide ? cameraX() : cameraY()) + (wide ? shakeX : shakeY).pixels(TS), (int) (wide ? zoomCx : zoomCy));
            }
            case 28: case 29: return precise && compatibility.sys115 >= 370 ? 0 : -1; // marks of layers 4 and 5: 3.739 gives 0 for half squares, 3.691 does not
            case 30: { int own = 0; for (int d : new int[]{8, 4, 6, 2}) if (chips.leaves(tx, ty, d)) own |= d == 8 ? 1 : d == 4 ? 2 : d == 6 ? 4 : 8; return own; }
            default: return 0;
        }
    }
    private static int roundTile(int v, boolean loop, int size) { return loop ? Math.floorMod(v, size) : v; }

    /**
     * 124 position, "screen coordinates" (WOLF 3.50+), items measured on GamePro 3.717 (
     * pixel): 0-21 give 0; 22/23 event under the pixel (-1 none); 24/25 tile X/Y; 26/27 precise X/Y; 28/29 topmost
     * picture with/without Z order (-2000000000 none); 30-32 pixel RGB (not read back here: 0, recorded).
     */
    @Override public int screenPositionInfo(int x, int y, int item) {
        float mx = x + cameraX(), my = y + cameraY();
        if (loopX) mx = mx - mapW * TS * (float) Math.floor(mx / (mapW * TS));
        if (loopY) my = my - mapH * TS * (float) Math.floor(my / (mapH * TS));
        int tx = (int) Math.floor(mx / TS), ty = (int) Math.floor(my / TS);
        switch (item) {
            case 22: case 23:
                for (Actor a : actors.values()) if (!a.erased && a.page != null && a.x >> 1 == tx && a.y >> 1 == ty) return a.id;
                return -1;
            case 24: return tx;
            case 25: return ty;
            case 26: return (int) Math.floor(mx * 2 / TS);
            case 27: return (int) Math.floor(my * 2 / TS);
            case 28: case 29: return pics.topAt(x, y, frameCount, ui, item == 28);
            default:
                if (item >= 30) approximate(124, "Color de píxel en pantalla " + item);
                return 0;
        }
    }

    /** 177 "stop all but pictures": the screen at this moment stays under the pictures until 178 (manual 04ev_control). */
    Bitmap stillScene;
    @Override public void stillScene(boolean on) {
        if (dryRun) return;
        stillScene = on && game != null ? game.captureGameScreen() : null;
    }

    /** 1002 (Pro): the running main event ends, with its choice, text input or message (manual 04ev_pro_command). */
    @Override public void stopMainEvent() {
        if (dryRun || main == null) return;
        Interpreter stopped = main;
        if (choiceOwner == stopped) { choiceItems = null; choiceOwner = null; }
        if (messageOwner == stopped) { message = null; msgLayout = null; messageOwner = null; }
        if (uiBlocked && sheet != null) sheet.hide();
        stopped.abort();
        main = null; mainCommon = mainAutorun = -1;
        if (game != null) game.invalidate();
    }

    /** A Pro file path ("Save/..."): the game's save folder; other folders are not written (null). */
    File proFile(String path) {
        String p = path.replace('\\', '/');
        return p.regionMatches(true, 0, "Save/", 0, 5) ? saveFile(p) : null;
    }

    @Override public void screenshot(String path, boolean png) {
        if (dryRun || game == null) return;
        File file = proFile(path);
        Bitmap shot = game.captureGameScreen();
        if (file == null || shot == null) { approximate(1000, "Captura fuera de Save: " + path); return; }
        try (java.io.FileOutputStream out = new java.io.FileOutputStream(file)) {
            shot.compress(png ? Bitmap.CompressFormat.PNG : Bitmap.CompressFormat.JPEG, png ? 100 : 85, out);
        } catch (Exception e) { record("Captura no guardada: " + path + " · " + e); }
        // Pictures showing this file switch to the new shot (manual): the cached copy goes.
        String name = file.getName().toLowerCase(Locale.ROOT);
        for (String key : images.snapshot().keySet()) if (key.replace('\\', '/').toLowerCase(Locale.ROOT).endsWith("/" + name)) images.remove(key);
        missingImages.removeIf(key -> key.replace('\\', '/').toLowerCase(Locale.ROOT).endsWith("/" + name));
    }

    @Override public void fileCommand(int sub, String path, String other) {
        if (dryRun) return;
        File file = proFile(path);
        if (file == null) { approximate(1000, "Operación de archivo fuera de Save: " + path); return; }
        try {
            if (sub == 1) file.mkdirs();
            else if (sub == 3) file.delete();
            else {
                File to = proFile(other);
                if (to == null) { approximate(1000, "Copia fuera de Save: " + other); return; }
                java.nio.file.Files.copy(file.toPath(), to.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (Exception e) { record("Operación de archivo " + sub + " fallida: " + path + " · " + e); }
    }

    /** 1000 sub-command 5: nothing updates (drawing included) until this time (uptime ms). */
    long haltUntil;
    @Override public void haltMillis(int ms) { if (!dryRun && ms > 0) haltUntil = Math.max(haltUntil, SystemClock.uptimeMillis() + Math.min(ms, 10000)); }

    @Override public void vibrate(int strength, int ms) {
        if (dryRun || ms <= 0 || strength <= 0) return;
        try {
            android.os.Vibrator v = (android.os.Vibrator) getSystemService(VIBRATOR_SERVICE);
            int amplitude = Math.max(1, Math.min(255, strength * 255 / 1000));
            if (v != null) v.vibrate(android.os.VibrationEffect.createOneShot(Math.min(ms, 10000), amplitude));
        } catch (Exception ignored) {}
    }

    /** Set String keyboard input: Android text field limited to maxLength; cancel only when the command allows it. */
    /** The text being typed belongs to a parallel event: main events still start (pinput). */
    private boolean typingInBackground;
    @Override public boolean keyboard(Interpreter in, String initial, int maxLength, boolean cancelable) {
        if (dryRun) return true;
        if (dialogOpen()) return false;
        uiBlocked = true; typingInBackground = in.background; heldX = heldY = 0;
        JSONObject spec = new JSONObject();
        try { spec.put("type", "input").put("title", T("Escribe el texto", "Enter the text")).put("value", initial).put("maxLength", maxLength).put("cancelable", cancelable)
                .put("bytes", wolf3() ? "utf8" : "sjis").put("live", wolf3()); } catch (Exception ignored) {}
        if (wolf3()) memory.strings.put(9900068L, initial);
        sheet.show(spec, a -> {
            // SysS68 follows the text while it is being typed and is empty again afterwards.
            if ("text".equals(a.optString("id"))) { if (wolf3()) memory.strings.put(9900068L, limited(a.optString("value"), maxLength)); return; }
            if (wolf3()) memory.strings.put(9900068L, "<<NoData>>");
            uiBlocked = typingInBackground = false;
            in.provideText("ok".equals(a.optString("id")) ? limited(a.optString("value"), maxLength) : null);
            runInterpreter(in);
            immersive();
        });
        return true;
    }

    /** The beginning of a typed text that fits in the bytes of the command. */
    String limited(String text, int bytes) {
        java.nio.charset.Charset set = gameCharset(); int end = 0, used = 0;
        while (end < text.length()) {
            int next = end + Character.charCount(text.codePointAt(end)); used += text.substring(end, next).getBytes(set).length;
            if (used > bytes) break;
            end = next;
        }
        return text.substring(0, end);
    }

    /** Text encoding of the game's own files: Shift-JIS for WOLF 2, UTF-8 for WOLF 3 (as its data files). */
    java.nio.charset.Charset gameCharset() { return "wolf2".equals(config.optString("formatFamily")) ? java.nio.charset.Charset.forName("windows-31j") : java.nio.charset.StandardCharsets.UTF_8; }

    static String dataRelative(String path) {
        String p = path.replace('\\', '/');
        while (p.startsWith("/")) p = p.substring(1);
        return p.regionMatches(true, 0, "Data/", 0, 5) ? p.substring(5) : p;
    }

    @Override public void debugText(String text) { Log.d(TAG, "Debug: " + text); }
    /** 122 0xE00 (WOLF 3): the bytes of a file in Base64; not a "decrypted" text (files, 3.691 and 3.739). */
    @Override public String fileBase64(String path) {
        String p = path.replace('\\', '/');
        try {
            if (p.regionMatches(true, 0, "Save/", 0, 5)) return java.util.Base64.getEncoder().encodeToString(java.nio.file.Files.readAllBytes(saveFile(p).toPath()));
            try (InputStream in = open(asset(dataRelative(p))); ByteArrayOutputStream out = new ByteArrayOutputStream()) { copy(in, out); return java.util.Base64.getEncoder().encodeToString(out.toByteArray()); }
        } catch (Exception e) { record("Archivo no disponible: " + path); return null; }
    }
    @Override public String gameFile(String path) { return gameFile(path, -1); }
    /** encoding (WOLF 3, fourth number of 122; -1 for WOLF 2 and 251): 0 looks at the bytes, 2 Shift-JIS, others UTF-8 (files). */
    @Override public String gameFile(String path, int encoding) {
        String p = path.replace('\\', '/');
        try {
            byte[] bytes;
            if (p.regionMatches(true, 0, "Save/", 0, 5)) bytes = java.nio.file.Files.readAllBytes(saveFile(p).toPath());
            else try (InputStream in = open(asset(dataRelative(p))); ByteArrayOutputStream out = new ByteArrayOutputStream()) { copy(in, out); bytes = out.toByteArray(); }
            String text = encoding >= 0 && !ansi1252() ? decodeFile(bytes, encoding) : decodeGameText(bytes);
            if (Interpreter.TRACE != null) Interpreter.TRACE.accept("FILE " + p + " " + bytes.length + " bytes");
            return text.startsWith("\uFEFF") ? text.substring(1) : text;
        } catch (Exception e) { record("Archivo de texto no disponible: " + path); return null; }
    }

    /** Game.dat without a version number is WOLF 2.0x (Misao); 2.20 and later store it. */
    boolean oldEngine() { return "wolf2".equals(config.optString("formatFamily")) && compatibility.sys115 == 0; }
    @Override public boolean csvExportIgnoresCount() { return oldEngine(); }
    // 3.739 writes the CSV in UTF-8 with a BOM; 122 "write file" has none (both measured). WOLF 2 (Shift-JIS): no BOM.
    @Override public boolean csvByteOrderMark() { return gameCharset() == java.nio.charset.StandardCharsets.UTF_8 && !ansi1252(); }

    private static String decodeFile(byte[] b, int encoding) {
        boolean mark = b.length >= 3 && b[0] == (byte) 0xEF && b[1] == (byte) 0xBB && b[2] == (byte) 0xBF;
        if (!mark && encoding == 2) return new String(b, WolfConverter.CP932);
        if (!mark && encoding == 0) try {
            return java.nio.charset.StandardCharsets.UTF_8.newDecoder().decode(java.nio.ByteBuffer.wrap(b)).toString();
        } catch (java.nio.charset.CharacterCodingException e) { return new String(b, WolfConverter.CP932); }
        return new String(b, java.nio.charset.StandardCharsets.UTF_8);
    }
    /** encoding 1 puts the UTF-8 mark first and 2 writes Shift-JIS. */
    @Override public void exportFile(String path, String content, int encoding) {
        if (encoding == 1 && !ansi1252()) content = "\uFEFF" + content;
        if (encoding != 2 || ansi1252()) { exportFile(path, content); return; }
        if (dryRun) return;
        try { File target = saveFile(path.replace('\\', '/')); target.getParentFile().mkdirs(); java.nio.file.Files.write(target.toPath(), content.getBytes(WolfConverter.CP932)); }
        catch (Exception e) { record("No se pudo exportar: " + path); }
    }

    @Override public void exportFile(String path, String content) {
        if (dryRun) return;
        try {
            File target = saveFile(path.replace('\\', '/'));
            target.getParentFile().mkdirs();
            java.nio.file.Files.write(target.toPath(), encodeGameText(content));
        } catch (Exception e) { record("No se pudo exportar: " + path); }
    }

    /** Names beside Data (null: a game imported before they were kept), read once per launch. */
    private List<String> besideData;
    private boolean besideRead;
    private List<String> besideData() {
        if (!besideRead && gameDir != null) besideData = GameFolder.beside(gameDir, linkedData);
        besideRead = true;
        return besideData;
    }

    /** 122 operation 7: what a folder of the game holds, one name per line. */
    @Override public String folderList(String path) {
        String archive = cp932Name(path); // before the separators, as in asset()
        String list = GameFolder.list(archive != null ? archive : path, assetPaths.values(), besideData(), saveRoot());
        // 1252 games see names as their bytes read in code page 1252 (as Game.exe on a Western PC).
        return ansi1252() ? WolfConverter.decode1252(list.getBytes(WolfConverter.CP932)) : list;
    }

    /** Set Variable+ "Other" items in manual order. */
    @Override public int otherInfo(int item, Memory.Ctx ctx) {
        switch (item) {
            case 0: return pendingTransfer != null ? pendingTransfer[2] : mapId;
            // 2.22 FUN_00458580 "other" 1-6: BGM/BGS entry (-1 none), then position and length (DxLib sound times).
            case 1: return musicNumber;
            case 2: useBack(askedBack()); try { return ambienceNumber; } finally { useBack(0); }
            case 3: return music == null ? musicCut ? -1 : 0 : music.getCurrentPosition();
            case 4: useBack(askedBack()); try { return ambience == null ? ambienceCut ? -1 : 0 : ambience.getCurrentPosition(); } finally { useBack(0); }
            case 5: return music == null ? musicCut ? -1 : 0 : music.getDuration();
            case 6: useBack(askedBack()); try { return ambience == null ? ambienceCut ? -1 : 0 : ambience.getDuration(); } finally { useBack(0); }
            // Mouse buttons (2.22 FUN_00458580): left (7) is the finger on the game: 2 just pressed, 1 held, 0 up.
            // Right (8) and middle (9) do not exist on a touch screen; 10-12 (DAT_00a14640..48) are not specified yet.
            case 7: return input.mouseButton();
            case 8: case 9: case 10: case 11: case 12: return 0;
            case 13: return -1;
            case 14: return ctx.eventId;
            case 15: return mapW;
            case 16: return mapH;
            case 17: return ctx.ceId;
            case 18: return main == null ? -1 : mainCommon >= 0 ? 500000 + mainCommon : mainAutorun;
            // 124 Other: game-space cursor coordinates, also available as Sys71/72.
            case 20: return input.mouseX;
            case 21: return input.mouseY;
            // GamePro 3.717 and 3.738 with no gamepad: -1. Aika reads it after
            // "Initialize the gamepad" (0 -> Xbox buttons, 1 -> other pad); a physical pad on the phone is not measured.
            case 27: return -1;
            default: warn("Información «Otros» " + item); return 0;
        }
    }

    /** Row of SysDB type 9 of its shadow: the page's, system variable 36 for the hero, 87 to 91 for the followers (-1 the hero's). */
    int shadowOf(Actor a) {
        if (a.variableShadow >= 0) return a.variableShadow == 255 ? -1 : a.variableShadow;
        Memory.Ctx ctx = eventCtx(-1);
        int leader = memory.get(9000036, ctx) & 255;
        int n = a == hero ? leader : a.id <= -3 && a.id >= -7 ? memory.get(9000084 - a.id, ctx) : a.page == null ? 255 : a.page.optInt("shadow", 255);
        n = n == -1 ? leader : n < -1 ? 255 : n & 255;
        return n == 255 ? -1 : n;
    }

    // ---------------------------------------------------------------- Memory.Live

    /** 9100000+10*Y+X (manual): 0/1 X/Y, 2/3 precise X/Y, 4 height, 5 shadow, 6 direction. */
    @Override public int info(int eventId, int item) {
        Actor a = eventId == -2 ? hero : eventId <= -3 && eventId >= -7 ? party[-3 - eventId] : actors.get(eventId);
        if (a == null) return 0;
        switch (item) {
            case 0: return a.x >> 1;
            case 1: return a.y >> 1;
            case 2: return a.x;
            case 3: return a.y;
            case 4: return a.height;
            case 5: if (a == hero || eventId <= -3) return Math.max(0, shadowOf(a));
                return a.variableShadow >= 0 ? a.variableShadow : a.page == null ? 0 : a.page.optInt("shadow");
            case 6: return a.direction;
            case 7: return a.pixelAdjustX;
            case 8: return a.pixelAdjustY;
            default: warn("Información de evento " + item); return 0;
        }
    }

    @Override public void setInfo(int eventId, int item, int value) {
        Actor a = eventId == -2 ? hero : eventId <= -3 && eventId >= -7 ? party[-3 - eventId] : actors.get(eventId);
        if (a == null) return;
        switch (item) {
            // Only the place changes: it is seen to walk there at its speed, through anything (2.22 FUN_00438f70; charsepos).
            case 0: slideTo(a, value * 2, a.y); break;
            case 1: slideTo(a, a.x, value * 2); break;
            case 2: slideTo(a, value, a.y); break;
            case 3: slideTo(a, a.x, value); break;
            case 4: a.height = value; break;
            case 5: if (a == hero || eventId <= -3) memory.set(a == hero ? 9000036 : 9000084 - eventId, value, eventCtx(-1)); else a.variableShadow = value & 255; break;
            case 6: a.direction = value == 5 ? 2 : Math.max(1, Math.min(9, value)); break;
            case 7: if (compatibility.wolf3Format) movePixels(a, value - a.pixelAdjustX, 0); break;
            case 8: if (compatibility.wolf3Format) movePixels(a, 0, value - a.pixelAdjustY); break;
            default: warn("Escritura de información de evento " + item);
        }
    }

    private void slideTo(Actor a, int x, int y) { sync(a); a.oldX = a.oldY = Float.NaN; a.x = x; a.y = y; }

    /** WOLF 3: a character a few pixels off its half square, stepping to the next ones when there is room (3.69 FUN_009d3a20). It is seen there at once. */
    private void movePixels(Actor a, int px, int py) {
        sync(a); a.oldX = a.oldY = Float.NaN;
        boolean full = a.full; a.full = false;
        try {
            int half = TS / 2;
            for (int p = px, left = 1000; p != 0 && left > 0; left--) {
                int d = px > 0 ? 1 : -1;
                if (!canStep(a, d, 0) || a.pixelAdjustY > 0 && !canStepFrom(a, a.x + d, a.y, 0, 1)) {
                    int by = px > 0 ? -a.pixelAdjustX : Math.max(p, -a.pixelAdjustX); a.pixelAdjustX += by; a.ux += by * 4; break;
                }
                int total = a.pixelAdjustX + p;
                if (px > 0 ? total < half : total >= 0) { a.pixelAdjustX = total; a.ux += p * 4; break; }
                a.x += d; a.ux += d * half * 4; p -= d * half;
            }
            for (int p = py, left = 1000; p != 0 && left > 0; left--) {
                int d = py > 0 ? 1 : -1;
                if (!canStep(a, 0, d) || a.pixelAdjustX > 0 && !canStepFrom(a, a.x, a.y + d, 1, 0)) {
                    int by = py > 0 ? -a.pixelAdjustY : Math.max(p, -a.pixelAdjustY); a.pixelAdjustY += by; a.uy += by * 4; break;
                }
                int total = a.pixelAdjustY + p;
                if (py > 0 ? total < half : total >= 0) { a.pixelAdjustY = total; a.uy += p * 4; break; }
                a.y += d; a.uy += d * half * 4; p -= d * half;
            }
        } finally { a.full = full; }
        if (a == hero) followCamera();
    }
    /** The pixels left over after a step that way, slid = only one axis of a diagonal, or none at all (3.69 FUN_009cfbe0 and the other seven). */
    private void stepPixels(Actor a, int dx, int dy, boolean slid, boolean moved) {
        if (a.pixelAdjustX == 0 && a.pixelAdjustY == 0) return;
        if (!moved) { if (dy == 0 && dx < 0) a.pixelAdjustX = 0; else if (dx == 0 && dy < 0) a.pixelAdjustY = 0; return; }
        if (slid) { if (dx == 0) a.pixelAdjustX = 0; else a.pixelAdjustY = 0; }
        if (dx > 0 && a.pixelAdjustX > 0 && !canStep(a, 1, 0)) a.pixelAdjustX = 0;
        if (dy > 0 && a.pixelAdjustY > 0 && !canStep(a, 0, 1)) a.pixelAdjustY = 0;
    }

    @Override public boolean setInfoString(int eventId, String value) {
        if (eventId == -2 || eventId <= -3 && eventId >= -7) return setSystemString(eventId == -2 ? 10 : 8 - eventId, value);
        Actor actor = actors.get(eventId);
        if (actor == null) return false;
        actor.graphic = value;
        return true;
    }

    @Override public String infoString(int eventId, int item) {
        if (eventId <= -3 && eventId >= -7) { String s = systemString(8 - eventId); return s == null ? "" : s; }
        Actor a = eventId == -2 ? hero : actors.get(eventId);
        if (a == null || item != 9) return "";
        return graphicOf(a);
    }

    /**
     * The character's image. A page with a chip number shows that chip of the map's tileset and its image name, left
     * over from the editor, is not used (2.2961 and 3.69:).
     */
    String graphicOf(Actor a) {
        return a == hero ? heroGraphic : a.graphic != null ? a.graphic
            : a.page == null || a.page.optLong("chip", NO_CHIP) != NO_CHIP ? "" : a.page.optString("graphic");
    }

    /** 124 "Character" items in the order of the manual (Set Variable+). */
    @Override public int characterInfo(int eventId, int item) {
        Actor a = eventId == -2 ? hero : eventId <= -3 && eventId >= -7 ? party[-3 - eventId] : actors.get(eventId);
        if (a == null) return Interpreter.Host.super.characterInfo(eventId, item);
        if (compatibility != null && item > compatibility.lastCharacterItem) return 0;
        // Events erased or without an active page (3.271, 3.691, 3.717 and 3.739;, cases 15 and 16).
        boolean absent = a != hero && eventId > -3 && (a.erased || a.page == null);
        if (absent && compatibility != null && compatibility.absentCharacter) {
            if (item == 13 || a.erased && (item == 16 || item == 20)) return -1;
            if (item == 16) return 0;
            if (item == 27) return 1;
        }
        switch (item) {
            // 2.22 FUN_00458580: coordinates wrap on the map size (loop maps); 4 = height; 11 = on screen.
            case 0: return Math.floorMod(a.x / 2 + mapW, Math.max(1, mapW));
            case 1: return Math.floorMod(a.y / 2 + mapH, Math.max(1, mapH));
            case 2: return Math.floorMod(a.x + 2 * mapW, Math.max(1, 2 * mapW));
            case 3: return Math.floorMod(a.y + 2 * mapH, Math.max(1, 2 * mapH));
            case 4: return a.height;
            case 5: return a.direction;
            // Quarter pixels round up (2.22 FUN_00478140). It counts the shake of 290 (32).
            case 6: { int sx = (int) Math.ceil(tileX(a) * TS - cameraX() - .01f) + TS / 2; return sx + lapX(sx) + shaken(a)[0]; }
            case 7: { int sy = (int) Math.ceil(tileY(a) * TS - cameraY() - .01f) + TS - a.elevation(TS); return sy + lapY(sy) + shaken(a)[1]; }
            case 11: {
                int sx = characterInfo(eventId, 6), sy = characterInfo(eventId, 7);
                return -TS < sx && sx < SW + TS && -TS < sy && sy < SH + 2 * TS ? 1 : 0;
            }
            case 8: return a.page == null ? 0 : a.page.optInt("shadow");
            case 9: return chips == null ? 0 : chips.footTag(a.x, a.y);
            case 10: return a.id;
            // Page of an event erased with 173: 0 on 2.22 and 2.2961, -1 on 3.271 and 3.691.
            case 12: { if (a.erased) return compatibility != null && compatibility.absentCharacter ? -1 : 0; if (a.page == null) return 0; JSONArray pages = a.event.optJSONArray("pages"); for (int i = 0; pages != null && i < pages.length(); i++) if (pages.optJSONObject(i) == a.page) return i + 1; return 0; }
            case 13: return a.page == null ? 0 : a.page.optInt("trigger");
            case 14: return a.page == null ? 0 : a.page.optJSONArray("collision").optInt(0);
            case 15: return a.page == null ? 0 : a.page.optJSONArray("collision").optInt(1);
            case 16: case 17: case 18: case 19: case 20: {
                // WOLF 2 answers 0 for the pattern of an event that is erased or has no page (10 and 29).
                if (item == 16 && eventId >= 0 && compatibility != null && !compatibility.wolf3Format && (a.erased || a.page == null)) return 0;
                // A vertical jump blocks route progress but reports 0 for query 124/17.
                boolean walking = a.walk.queryWalking(travelling(a), a == hero, item == 20 ? 16 : item);
                if (item == 17) return walking ? 1 : 0;
                int member = -3 - eventId;
                String file = member >= 0 && member < followers.size() && a.graphic == null
                        ? followers.get(member) : graphicOf(a);
                if (item != 16 && file.isEmpty()) return 1;
                SpriteLayout layout = sheetLayout(file);
                if (item == 18) return layout.columns();
                if (item == 19) return 4;
                if (item == 20) return layout.cell(a.direction, pose(a), walking);
                return layout.patternIndex(pose(a), walking);
            }
            case 23: return speedIndex(a);
            case 24: return moveFrequency(a);
            case 25: return animationFrequency(a);
            // Opacity: 3.69 gives it (−32768 for a hidden party member, see partySpecial); 2.29 has no item 26 and
            // reads 0 (two/three), and so does 3.271 (chamber).
            case 26:
                if (compatibility != null && !compatibility.actorOpacityQuery) return 0;
                return partyHidden && (a == hero || eventId <= -3) ? -32768 : a.opacity;
            case 27: return (a.flags() & 8) != 0 ? 1 : 0;
            // 28/29 (3.50): screen X/Y with the map shake and the 290 zoom, integer division (3.69 FUN_009f24b0 cases 0x1c, 0x1d).
            case 28: return zoomed(characterInfo(eventId, 6) + shakeX.pixels(TS), (int) zoomCx);
            case 29: return zoomed(characterInfo(eventId, 7) + shakeY.pixels(TS), (int) zoomCy);
            // 30 (3.534): directions open for one step: 1 up, 2 left, 4 right, 8 down; with 8-way movement also 16, 32, 64
            // and 128 for the diagonals, each made of its two L paths (same routine, case 0x1e).
            case 30: {
                if (absent) { // it goes through everything: only the map edges stop it
                    int n = unit(a), up = loopY || a.y - n >= 0 ? 1 : 0, left = loopX || a.x - n >= 0 ? 1 : 0;
                    int right = loopX || a.x + n + 1 < mapW * 2 ? 1 : 0, down = loopY || a.y + n + 1 < mapH * 2 ? 1 : 0;
                    int all = up | left << 1 | right << 2 | down << 3;
                    return config.optInt("moveDirections", 8) != 8 ? all : all | (up & left) << 4 | (up & right) << 5 | (down & left) << 6 | (down & right) << 7;
                }
                int open = (canStep(a, 0, -1) ? 1 : 0) | (canStep(a, -1, 0) ? 2 : 0) | (canStep(a, 1, 0) ? 4 : 0) | (canStep(a, 0, 1) ? 8 : 0);
                if (config.optInt("moveDirections", 8) != 8) return open;
                for (int i = 0; i < 4; i++) {
                    int dx = i % 2 == 0 ? -1 : 1, dy = i < 2 ? -1 : 1, n = unit(a);
                    if ((open & (dy < 0 ? 1 : 8)) != 0 && (open & (dx < 0 ? 2 : 4)) != 0
                            && canStepFrom(a, a.x + dx * n, a.y, 0, dy) && canStepFrom(a, a.x, a.y + dy * n, dx, 0)) open |= 16 << i;
                }
                return open;
            }
            default: warn("Información de personaje " + item); return 0;
        }
    }
    /** A screen coordinate under the 290 zoom, in whole percent (3.69: s + (s - centre) * (zoom - 100) / 100). */
    private int zoomed(int s, int centre) { return s + (s - centre) * (Math.round((zoomFrom + (zoomTo - zoomFrom) * zoomT()) * 100) - 100) / 100; }
    @Override public void warn(String key) { record("Aproximado: " + key); }

    long playStart = SystemClock.uptimeMillis();
    private long playFrameOffset, millisWriteFrame = Long.MIN_VALUE;
    private int millisWriteValue;

    /** Layout by file name: the name's suffix is searched with a pattern, too much for every character on every frame. */
    private final HashMap<String, SpriteLayout> sheetLayouts = new HashMap<>();
    SpriteLayout sheetLayout(String name) {
        SpriteLayout l = sheetLayouts.get(name);
        if (l == null) sheetLayouts.put(name, l = new SpriteLayout(name, config.optInt("animationPatterns", 3), config.optInt("spriteDirections", 8)));
        return l;
    }

    /** Read-only and engine-tracked system variables (names from SysDataBase type 6). Others are plain storage. */
    @Override public Integer system(int n) {
        // The read-only copies of Game.dat settings (155-160) came with 3.5: players 3.06, 3.271 and 3.396 read -1.
        if (n >= 155 && n <= 160 && "wolf3".equals(config.optString("formatFamily")) && !editor35()) return -1;
        // WOLF 2 has no variables from 122 on: its measured players read -1 there, but 2.2961 starts 134 and 135 at 1
        // (initializeSystemVariables).
        if (n >= 122 && "wolf2".equals(config.optString("formatFamily"))
                && !((n == 134 || n == 135) && config.optInt("playerVersion") >= 229)) return -1;
        switch (n) {
            // Mouse X/Y in game pixels (2.22: reads DAT_00a14620/24, the same values as 123 mouse X/Y; writing 71/72
            // moves the cursor, FUN_0043e5xx cases 0x47/0x48). The finger's last position is the cursor.
            case 71: return input.mouseX;
            case 72: return input.mouseY;
            case 12: return messageShown ? 1 : 0;
            case 13: return main != null ? 1 : 0;
            case 20: return choiceCursor;
            case 28: return (int) ((FrameStep.turns(frameCount) + playFrameOffset) % 10000000);
            case 29: return (int) ((SystemClock.uptimeMillis() - playStart) / 1000);
            case 30:
                if (millisWriteFrame == frameCount) return millisWriteValue;
                return (int)Math.floorMod(SystemClock.uptimeMillis() - playStart, 1000L);
            case 31: case 32: return 60;
            case 35: return moving(hero, frameCount) ? 1 : 0;
            case 77: return Calendar.getInstance().get(Calendar.YEAR);
            case 78: return Calendar.getInstance().get(Calendar.MONTH) + 1;
            case 79: return Calendar.getInstance().get(Calendar.DAY_OF_MONTH);
            case 80: return Calendar.getInstance().get(Calendar.HOUR_OF_DAY);
            case 81: return Calendar.getInstance().get(Calendar.MINUTE);
            case 82: return Calendar.getInstance().get(Calendar.SECOND);
            // Screen size code (2.22 FUN_0043f460 case 0x54): 0 = 320x240, 1 = 640x480, 2 = 800x600, otherwise -1.
            // Base systems scale their windows with it (Misao: 1 + Sys84; -1 gave size 0 and a broken save menu).
            case 108: return frameCommands + (runningNow == null ? 0 : runningNow.ran);
            case 84: return SW == 320 && SH == 240 ? 0 : SW == 640 && SH == 480 ? 1 : SW == 800 && SH == 600 ? 2 : -1;
            case 85: return 0;
            // X/Y scroll value: the camera as the map is drawn, every frame (2.2961 and 3.691).
            case 104: return drawCameraX();
            case 105: return drawCameraY();
            case 111: return 1;
            case 112: return 0;
            case 114: return oldEngine() ? -1 : compatibility.sys114;
            case 115: return oldEngine() ? -1 : compatibility.sys115;
            case 116: return oldEngine() ? -1 : SW;
            case 117: return oldEngine() ? -1 : SH;
            case 118: return oldEngine() ? -1 : TS;
            case 119: return "wolf2".equals(config.optString("formatFamily")) ? -1 : choiceScale(); // pixel multiplier of the window
            case 143: return gamePro() ? 1 : 0;
            case 75: case 76: return wolf3() || oldEngine() ? -1 : Calendar.getInstance().get(Calendar.YEAR); // 2.20 to 2.29
            case 83: return wolf3() || oldEngine() ? -1 : system(84);
            case 155: return config.optInt("moveDirections", 8);
            case 156: return halfStep ? 0 : 1;
            case 157: return config.optInt("textPadding", 0);
            case 158: return config.optInt("lineSpacing", 3);
            case 159: return config.optInt("choiceSpacing", 5);
            case 160: return layers;
            default: return null;
        }
    }

    /** Engine system strings (names from SysDataBase type 5). */
    @Override public String systemString(int n) {
        switch (n) {
            case 1: case 2: case 3: return Input.keyName(memory.get(9000051 + n, eventCtx(-1)));
            case 4: case 5: case 6: return "Button " + (memory.get(9000051 + n, eventCtx(-1)) - 300);
            case 10: return heroGraphic;
            case 11: case 12: case 13: case 14: case 15:
                return n - 11 < followers.size() ? followers.get(n - 11) : "";
            case 25: return lastMessage;
            case 33: return musicFile;
            case 52: return "Data/";
            case 34: useBack(askedBack()); try { return ambienceFile; } finally { useBack(0); }
            // Measured on 2.22, 2.29, 3.691 and 3.739 (strings).
            case 73: return compatibility.soundChannels ? "BasicData" : "";
            case 76: return compatibility.soundChannels ? Locale.getDefault().getDisplayLanguage(Locale.ENGLISH) : "";
            case 79: return wolf3() ? config.optString("title") : "";
            // 40-49 (the options of the last choice) are plain storage written by Interpreter case 102.
            default: return null;
        }
    }

    /** What events cannot write (2.0x to 3.739): the player's own values and the numbers without use. */
    private boolean readOnlySystem(int n) {
        switch (n) {
            case 12: case 13: case 20: case 24: case 31: case 32: case 35: case 39: case 58: case 69: case 70: case 75: case 76: case 83: case 92: case 103:
            case 106: case 107: case 108: case 109: case 124: case 126: case 128: case 133: case 143: case 144: case 145: case 147: case 149: return true;
            case 23: return oldEngine();
            case 26: case 27: return !wolf3();
            case 34: case 38: case 150: return !wolf3() || !editor35();
            case 120: return oldEngine();
            case 122: case 123: case 125: case 127: case 129: case 130: case 131: case 132: return !wolf3();
            case 146: return compatibility.sys115 < 324;
            case 134: case 135: return !wolf3() && compatibility.sys115 < 229;
            case 148: return !wolf3() || compatibility.sys115 < 369 || compatibility.sys115 > 371;
            default: return n >= 43 && n <= 51 || n >= 77 && n <= 82 || n >= 111 && n <= 121 || n >= 151 && n <= 160;
        }
    }
    @Override public boolean setSystem(int n, int value) {
        if (readOnlySystem(n)) return true;
        // The reset and limits take effect on write, before an event can read back the value.
        if (n >= 1 && n <= 4 && value == -1) {
            boolean screen = "wolf3".equals(config.optString("formatFamily")) && editor35();
            double ux = screen ? SW / 20.0 : TS, uy = screen ? SH / 15.0 : TS;
            value = n == 1 ? (int)(ux / 2) : n == 2 ? (int)(uy * 9.5) : n == 3 ? (int)(ux * 10)
                : screen ? SH / 5 : 170 / choiceScale();
        } else if (n == 15 || n == 16) value = Math.max(1, value);
        else if (n == 22 || n == 42) value = Math.max(0, Math.min(3, value));
        else if (n == 23) value = Math.max(0, value);
        else if (n == 33 || n == 120) value = Math.max(0, Math.min(2, value));
        else if (n == 34) value = Math.max(1 - TS, Math.min(0, value));
        else if (n == 74 || n == 122 || n == 123 || n == 127 || n == 134 || n == 135 || n == 146 || n == 150) value = Math.max(0, Math.min(1, value));
        else if (n == 125) value = Math.max(1, Math.min(10, value));
        else return setOtherSystem(n, value);
        memory.numbers.put(9000000L + n, value);
        return true;
    }

    private void updateKeyboardBindings() {
        Memory.Ctx ctx = eventCtx(-1);
        input.keyboardBindings(memory.get(9000052, ctx), memory.get(9000053, ctx), memory.get(9000054, ctx));
        for (int i = 0; i < 3; i++) input.padKeys[i] = memory.get(9000055 + i, ctx);
    }

    private boolean setOtherSystem(int n, int value) {
        if (n == 28) { playFrameOffset = value - FrameStep.turns(frameCount); return true; }
        if (n == 29) {
            long now = SystemClock.uptimeMillis();
            playStart = now - 1000L * value - Math.floorMod(now - playStart, 1000L);
            return true;
        }
        if (n == 30) {
            if (!compatibility.wolf3Format) { millisWriteFrame = frameCount; millisWriteValue = value; }
            return true;
        }
        if (n >= 52 && n <= 57) {
            boolean pad = n >= 55;
            if (pad ? value < 301 || value > 320 : value < 100 || value > 355) return true;
            // WOLF 2 takes 316 to 320 too, past its table of buttons: they read back like this in 2.20 to 2.29 (ranges).
            int kept = pad && !compatibility.wolf3Format && value > 315 ? value == 319 ? 310 : 0 : value;
            int base = pad ? 55 : 52;
            Memory.Ctx ctx = eventCtx(-1);
            int old = memory.get(9000000 + n, ctx);
            for (int i = base; i < base + 3; i++) {
                if (i != n && memory.get(9000000 + i, ctx) == kept)
                    memory.numbers.put(9000000L + i, old);
            }
            memory.numbers.put(9000000L + n, kept);
            updateKeyboardBindings();
            return true;
        }
        if (n == 71 || n == 72) input.mouseSeen = true; // 124 item 8 answers for a position that events wrote (mouse)
        if (n == 71) { input.mouseX = value; return true; }
        if (n == 72) { input.mouseY = value; return true; }
        // Writing 104/105 puts the camera there, inside the map; a running 281 goes on from the new place.
        if (n == 104) { syncCamera(); camBaseX = holdX(loopX ? nearCamera(value, heroCameraX(), mapW * TS) : value); return true; }
        if (n == 105) { syncCamera(); camBaseY = holdY(loopY ? nearCamera(value, heroCameraY(), mapH * TS) : value); return true; }
        if (compatibility.soundChannels && (n == 93 || n == 94 || n == 97 || n == 98 || n == 99)) {
            if (n == 93) { setMusicPan(Math.max(-255, Math.min(255, value))); return true; }
            if (n == 99) memory.numbers.put(9000099L, Math.max(0, value));
            useBack(askedBack());
            if (n == 94) setBackPan(Math.max(-255, Math.min(255, value)));
            else if (n == 99) tellBack();
            else { ambienceTold[n - 96] = value; setBackVolume(n, value); tellBack(); }
            useBack(0);
            return true;
        }
        if (n == 95) { // volume of what plays, over 3 frames
            musicFade.requested = musicFade.base = value;
            musicFade.adjust(generalVolume(0, value), 3, compatibility.volumeCutsFade);
            return false;
        }
        if (n == 96) { // frequency of what plays
            musicPitch = percentOr100(value) / 100f;
            if (music != null) setPitch(music, musicPitch);
            return false;
        }
        if (n == 97 || n == 98) { setBackVolume(n, value); return false; }
        if (n >= 100 && n <= 102) { // general volume of BGM, BGS and SE: at once on what plays; an effect keeps its own
            if (n < 102) {
                if (n == 100) musicFade.adjust(value * musicFade.base / 100, 0, compatibility.volumeCutsFade);
                else eachBack(() -> ambienceFade.adjust(value * ambienceFade.base / 100, 0, compatibility.volumeCutsFade));
            }
            memory.numbers.put(9000000L + n, Math.max(0, value));
            return true;
        }
        return false;
    }

    /** Sys97 and Sys98 on the channel in the fields. */
    private void setBackVolume(int n, int value) {
        if (n == 97) {
            ambienceFade.requested = ambienceFade.base = value;
            ambienceFade.adjust(generalVolume(1, value), 3, compatibility.volumeCutsFade);
        } else {
            ambiencePitch = percentOr100(value) / 100f;
            if (ambience != null) setPitch(ambience, ambiencePitch);
        }
    }

    @Override public boolean setSystemString(int n, String value) {
        if (n == 10) { heroGraphic = value; return true; }
        if (n >= 11 && n <= 15) {
            partyGraphic(2, n - 9, value);
            return true;
        }
        // The rest is only read, except the proxy, what goes around a message and the pictures behind and in front of the map
        // (strings, 2.22 to 3.739). The Pro player also takes the clipboard, the fonts and the title.
        if (n == 20 || n == 21 || n == 26 || n == 27 || n == 30 || n == 31) return false;
        return !(proPlayer() && (n == 57 || n == 60 || n >= 62 && n <= 65 || n == 67 || n == 74)) && !(n == 68 && !"<<NoData>>".equals(memory.strings.getOrDefault(9900068L, "<<NoData>>"))); // 68: while the player types
    }
    /** GamePro.exe beside Data; unknown for games imported without that list. */
    private boolean gamePro() { return wolf3() && besideData() != null && proPlayer(); }
    private boolean proPlayer() {
        List<String> files = besideData(); if (files == null) return true;
        for (String s : files) if (s.equalsIgnoreCase("GamePro.exe")) return true;
        return false;
    }

    // ---------------------------------------------------------------- input (TouchPad.Listener and keys)

    @Override public void direction(int dx, int dy) {
        heldX = dx; heldY = dy;
        dirPressFrame = dirNextReport = frameCount + FrameStep.step; // next logic frame reports the press
        if (choiceItems != null && (dx != 0 || dy != 0)) {
            windowPress = dy < 0 ? PRESS_UP : dy > 0 ? PRESS_DOWN : dx < 0 ? PRESS_LEFT : PRESS_RIGHT;
        } else if (canPlayerMove() && (dx != 0 || dy != 0)) move(dx, dy);
    }

    @Override public void confirm() {
        confirmLatch = 6;
        input.latched |= Input.OK;
        // The press that works a choice or message window is also in the key state: a parallel event waiting for it gets
        // it in the same frame (Succubus Prison closes its ring menu that way, common 251). The event that goes on after
        // the window does so one frame later, when the press is no longer new, so its own "Input Key (wait)" does not take
        // it (Yukino CE151). 2.27, 2.29, 2.2961 and 3.69:
        if (choiceItems != null || message != null) { windowPress = PRESS_OK; return; }
        confirmMap();
    }

    /** Confirm on the map: the events underfoot and the one in front (the pad's press, or 125 Auto Input). */
    void confirmMap() { confirmMap(false); }

    /** queue: 125's press, read with the hero's step; the main phase of this frame starts the events, after the
     * parallel events (given on tick t, the door records tick t + 2 in 2.29 and 3.69). */
    void confirmMap(boolean queue) {
        if (!canPlayerMove()) return;
        // A press while the hero is between tiles starts nothing, and is not kept for the arrival (2.23,
        // a single press mid-step leaves the door event idle; held presses fire it
        // only with the hero standing on the tile). Running it early drew the mansion's door scene off the scroll.
        if (moving(hero, frameCount)) return;
        if (queue) {
            try { collectConfirmed(dirX(hero.direction), dirY(hero.direction), confirmedEvents); } catch (Exception e) { fatal(e); }
            return;
        }
        // The event below starts inside this touch, before the next logic frame copies the press into input.now.
        // Events read Confirm as already held (as on the PC, where the key is down when the event starts): Yukino's
        // Pmessage (CE182 lines 69-78) waits for its release, otherwise the same press closed the bed's message at once.
        // Only when the press does start a map event: otherwise it stays a fresh press for whatever reads the keys
        // (My Cool Maid's save list is run by a parallel common event and waits for Confirm: marking it as already
        // held hid every press there).
        int nowBefore = input.now, beforeBefore = input.before;
        input.now |= Input.OK; input.before |= Input.OK;
        try {
            int dx = dirX(hero.direction), dy = dirY(hero.direction);
            if (confirmAdjacent(dx, dy)) return;
            input.now = nowBefore; input.before = beforeBefore;
        } catch (Exception e) { fatal(e); }
    }

    // A key button acts as that key of a physical keyboard: Confirm, Cancel and Sub are the keys of Sys52-54 and the fixed ones
    // (Enter/Space, Esc/Back, Shift), so a game that changes them is obeyed (Input.basicOf).
    @Override public void keyDown(int code) {
        input.keysHeld.add(code); input.keysTapped.add(code);
        if (input.keyAllowed(code)) act(input.basicOf(code));
    }
    @Override public void keyUp(int code) { input.keysHeld.remove(code); }
    /** What a press does at once in a window or on the map; its bit comes from the key itself (Input.frame). */
    private void act(int basic) {
        int latched = input.latched;
        if (basic == Input.OK) confirm(); else if (basic == Input.CANCEL) cancel();
        input.latched = latched;
    }
    /** A gamepad's button as WOLF numbers them, 301 on; Sys55-57 say which are Confirm, Cancel and Sub. */
    private static int padButton(int key) {
        int[] order = {KeyEvent.KEYCODE_BUTTON_A, KeyEvent.KEYCODE_BUTTON_B, KeyEvent.KEYCODE_BUTTON_X, KeyEvent.KEYCODE_BUTTON_Y, KeyEvent.KEYCODE_BUTTON_L1,
            KeyEvent.KEYCODE_BUTTON_R1, KeyEvent.KEYCODE_BUTTON_SELECT, KeyEvent.KEYCODE_BUTTON_START, KeyEvent.KEYCODE_BUTTON_THUMBL, KeyEvent.KEYCODE_BUTTON_THUMBR};
        for (int i = 0; i < order.length; i++) if (order[i] == key) return 301 + i;
        return 0;
    }
    private void padDown(int code) {
        input.padHeld.add(code); input.padTapped.add(code);
        if (!input.padOff) act(input.padBasic(code));
    }

    @Override public void cancel() {
        cancelLatch = 6;
        input.latched |= Input.CANCEL;
        if (choiceItems != null && choiceCancel || choiceItems == null && message != null) windowPress = PRESS_CANCEL; // and the events see it: confirm()
    }

    @Override public void tools() { options(); }
    @Override public void cheats() { heldX = heldY = 0; openCheats(); }
    @Override public void pressed() {
        if (display != null && display.getBoolean("vibrate", false))
            game.performHapticFeedback(android.view.HapticFeedbackConstants.VIRTUAL_KEY, android.view.HapticFeedbackConstants.FLAG_IGNORE_GLOBAL_SETTING);
    }
    /** On-screen Menu button: WOLF base systems open their menu with the Cancel key (X/Esc on PC). */
    @Override public void menu() { cancel(); }

    @Override public void drag(float x, float y) {
        if (Math.hypot(x - fingerX, y - fingerY) > 16 * getResources().getDisplayMetrics().density) { fingerX = x; fingerY = y; fingerSince = -1; }
        float[] p = game.toGame(x, y);
        if (p != null) { input.mouseX = Math.round(p[0]); input.mouseY = Math.round(p[1]); }
    }
    @Override public void release() { input.mouseHeld = false; fingerDown = fingerSkip = false; }

    /** A finger kept still on the game for 2 s while a text shows fast-forwards like A held, until it is lifted (the same
     *  gesture as in Kirikiri's games). The 2 s begin with the text: walking or dragging with the finger skips nothing. */
    static final int FINGER_SKIP_MS = 2000;
    private boolean fingerDown, fingerSkip;
    private float fingerX, fingerY;
    private long fingerSince = -1;
    private boolean fingerSkips(boolean text) {
        if (!fingerDown || fingerSkip) return fingerSkip;
        if (!text) { fingerSince = -1; return false; }
        long now = SystemClock.uptimeMillis();
        if (fingerSince < 0) fingerSince = now;
        if (now - fingerSince < FINGER_SKIP_MS) return false;
        input.mouseHeld = false; // events read the mouse as released, as they read Confirm
        return fingerSkip = true;
    }

    @Override public void tap(float x, float y) {
        float[] p = game.toGame(x, y);
        if (p == null) return;
        input.mouseX = Math.round(p[0]); input.mouseY = Math.round(p[1]); input.mouseLatched = true; input.mouseSeen = true; input.mouseHeld = true;
        fingerDown = true; fingerSkip = false; fingerSince = -1; fingerX = x; fingerY = y;
        if (choiceItems != null) {
            RectF r = choiceRect();
            int i = -1; for (int k = 0; k < choiceItems.length; k++) if (p[1] >= r.top + choiceTextTop() + choiceRow(k)) i = k;
            if (r.contains(p[0], p[1]) && i >= 0 && i < choiceItems.length) { windowPress = PRESS_TAP; windowRow = i; input.latched |= Input.OK; } // a tap stands for Confirm
            return;
        }
        if (message != null) windowPress = PRESS_TAP;
    }

    @Override public boolean onKeyDown(int key, KeyEvent e) {
        if (game == null) return super.onKeyDown(key, e); // still loading
        if (sheet != null && sheet.isShowing()) {
            if (key == KeyEvent.KEYCODE_BACK) { if (!sheet.back()) sheet.hide(); return true; }
            return super.onKeyDown(key, e);
        }
        if (e.getRepeatCount() > 0 && (key == KeyEvent.KEYCODE_DPAD_LEFT || key == KeyEvent.KEYCODE_DPAD_RIGHT || key == KeyEvent.KEYCODE_DPAD_UP || key == KeyEvent.KEYCODE_DPAD_DOWN)) return true;
        switch (key) {
            case KeyEvent.KEYCODE_DPAD_LEFT: direction(-1, 0); return true;
            case KeyEvent.KEYCODE_DPAD_RIGHT: direction(1, 0); return true;
            case KeyEvent.KEYCODE_DPAD_UP: direction(0, -1); return true;
            case KeyEvent.KEYCODE_DPAD_DOWN: direction(0, 1); return true;
            default: {
                int wolf = WolfKeys.fromAndroid(key), button = padButton(key);
                if (wolf != 0) { if (e.getRepeatCount() == 0) keyDown(wolf); return true; }
                if (button != 0) { if (e.getRepeatCount() == 0) padDown(button); return true; }
                return super.onKeyDown(key, e);
            }
        }
    }

    /**
     * Back never closes a running game, whose progress since the last save would be lost: it opens the options, where
     * "Exit game" is. An open panel gets the key first (onKeyDown).
     */
    @Override public void onBackPressed() {
        if (game == null || pad == null || sheet == null) { super.onBackPressed(); return; } // loading or a read error
        if (pad.editing()) pad.finishEditing();
        else options();
    }

    @Override public boolean onKeyUp(int key, KeyEvent e) {
        if (key == KeyEvent.KEYCODE_DPAD_LEFT || key == KeyEvent.KEYCODE_DPAD_RIGHT || key == KeyEvent.KEYCODE_DPAD_UP || key == KeyEvent.KEYCODE_DPAD_DOWN) { heldX = heldY = 0; return true; }
        int wolf = WolfKeys.fromAndroid(key);
        if (wolf != 0) { keyUp(wolf); return true; }
        if (padButton(key) != 0) { input.padHeld.remove(padButton(key)); return true; }
        return super.onKeyUp(key, e);
    }

    // ---------------------------------------------------------------- movement and triggers
    // Positions are precise units (0.5 tile, as the editor's "Precise" coordinates). A character's hitbox is one tile
    // wide; one tile high with "Square Hitbox", otherwise only its lower half (manual: Event Window, Basic Settings).

    boolean halfStep = true, heroSquare = true;

    boolean canPlayerMove() { return !transition.holds(frameCount) && main == null && !dialogOpen() && hero.forced == null; }

    static int dirX(int d) { return d == 4 || d == 1 || d == 7 ? -1 : d == 6 || d == 3 || d == 9 ? 1 : 0; }
    static int dirY(int d) { return d == 8 || d == 7 || d == 9 ? -1 : d == 2 || d == 1 || d == 3 ? 1 : 0; }
    static int facing(int dx, int dy) {
        if (dx < 0) return dy < 0 ? 7 : dy > 0 ? 1 : 4;
        if (dx > 0) return dy < 0 ? 9 : dy > 0 ? 3 : 6;
        return dy < 0 ? 8 : 2;
    }

    void faceStep(Actor a, int dx, int dy) { faceTo(a, facing(dx, dy)); }
    /** Looks that way, unless its direction is fixed; 0 changes nothing. */
    void faceTo(Actor a, int direction) {
        if (direction == 0 || (a.flags() & 4) != 0) return;
        a.direction = RouteDirections.facing(a.direction, direction, config.optInt("spriteDirections", 8));
    }

    int unit(Actor a) { return a.full ? 2 : 1; }
    boolean square(Actor a) { return a == hero ? heroSquare : (a.flags() & 0x20) != 0; }
    int top(Actor a, int y) { return square(a) ? y : y + 1; }
    static boolean overlap(int ax0, int ax1, int ay0, int ay1, int bx0, int bx1, int by0, int by1) { return ax0 <= bx1 && bx0 <= ax1 && ay0 <= by1 && by0 <= ay1; }

    /**
     * Whether event e answers from the spot (x,y) (2.22 FUN_00444a80, 00444dd0, 00445810).
     * The range extension counts half tiles on each side. Across, the columns must match within 'wide' (0 underfoot, 1 in
     * front, for a bump and for event touch). Down, e may be one half-tile row lower with its own square hitbox, and one
     * higher when 'tall' (the hero's square hitbox; the front spot has it only when looking sideways).
     */
    boolean reaches(Actor e, int x, int y, boolean tall, int wide) {
        JSONArray r = e.page.optJSONArray("collision");
        int rx = r == null ? 0 : r.optInt(0), ry = r == null ? 0 : r.optInt(1);
        int ey = nearY(e.y, y);
        return Math.abs(nearX(e.x, x) - x) <= rx + wide && ey >= y - ry - (tall ? 1 : 0) && ey <= y + ry + (square(e) ? 1 : 0);
    }

    /** 2.22 FUN_00446ea0: from the front an event answers when it is solid or the chips of its own tile are closed. */
    boolean answersAhead(Actor e) { return solid(e) || closedTile(e); }

    /** 2.22 FUN_0044a350 with no direction: a chip closed on all sides, or a closed quarter, under the lower half of e. */
    boolean closedTile(Actor e) {
        int cy = e.y + 1;
        for (int cx = e.x; cx <= e.x + 1; cx++) {
            int tx = cellX(cx >> 1), ty = cellY(cy >> 1);
            if (tx < 0 || ty < 0 || tx >= mapW || ty >= mapH) return true;
            for (int l = layers - 1; l >= 0; l--) {
                int t = tileData[l * mapW * mapH + tx * mapH + ty];
                if (TileRules.empty(t) && l > 0) continue;
                int f = TileRules.flag(t, tileFlags, tileBase);
                if ((f & 32) == 0 ? (f & 15) == 15 : (f & (hero.full ? 15 : 8 >> ((cy & 1) * 2 + (cx & 1)))) != 0) return true;
                if ((f & TileRules.LOWER) == 0) break;
            }
        }
        return false;
    }

    /** 2.22 FUN_0044ab10: a counter chip at the spot in front; a hero that moves half tiles looks at six cells around it. */
    boolean counterAhead(int x, int y) {
        if (hero.full) return counter(x >> 1, y >> 1);
        for (int cy = y; cy <= y + 1; cy++) for (int cx = x - 1; cx <= x + 1; cx++) if (counter(cx >> 1, cy >> 1)) return true;
        return false;
    }

    /** The first event that answers a Confirm given towards (x,y), in map order. */
    private Actor ahead(int x, int y, boolean tall) throws Exception {
        for (Actor a : actors.values()) if (confirmable(a) && reaches(a, x, y, tall, 1) && answersAhead(a)) return a;
        return null;
    }

    /** On the map and not on its way out by 173: only such an event starts (2.22 FUN_004799d0; *-fading). */
    private static boolean present(Actor a) { return !a.erased && a.fadeTotal < 0 && a.page != null; }

    private static boolean confirmable(Actor a) throws Exception { return present(a) && a.page.getInt("trigger") == 0 && !emptyPage(a); }

    // A single press can start every event underfoot and one event in front.
    // Keep map order and retain the remaining candidates across waits.
    private boolean confirmAdjacent(int dx, int dy) throws Exception {
        collectConfirmed(dx, dy, confirmedEvents);
        if (confirmedEvents.isEmpty()) return false;
        runConfirmedEvents();
        return true;
    }

    void collectConfirmed(int dx, int dy, ArrayDeque<Actor> targets) throws Exception {
        targets.clear();
        // The front is one spot, a step away; looking up, a square hero looks a whole tile away also with half steps.
        int s = unit(hero), x = hero.x + dx * s, y = hero.y + (dy < 0 ? heroSquare ? -2 : -s : dy * s);
        Actor front = ahead(x, y, heroSquare && dy == 0);
        if (front == null && counterAhead(x, y)) front = ahead(x + 2 * dx, y + 2 * dy, false);
        for (Actor a : actors.values()) if (a == front || confirmable(a) && reaches(a, hero.x, hero.y, heroSquare, 0)) targets.addLast(a);
    }

    private void runConfirmedEvents() throws Exception {
        while (main == null && !mainDialogOpen() && !confirmedEvents.isEmpty()) {
            Actor a = confirmedEvents.removeFirst();
            if (actors.get(a.id) == a && present(a) && a.page.getInt("trigger") == 0 && !emptyPage(a))
                startEvent(a, false);
        }
    }

    private static boolean emptyPage(Actor a) throws JSONException {
        JSONArray commands = a.page.getJSONArray("commands");
        return commands.length() == 0 || (commands.length() == 1 && commands.getJSONObject(0).getInt("code") == 0);
    }

    static boolean touch(int mode) { return mode == 3 || mode == 4; }

    private long lastHeroTransfer = -10;
    /** Events marked to run. The mark stays until the event starts, however long another one takes and wherever the hero
     * goes meanwhile (2.22 FUN_004799d0, FUN_0044ed30). */
    private final HashSet<Actor> touchedEvents = new HashSet<>();
    /** Events touching the hero when a 130 took it away: they still run once. */
    private final ArrayList<Actor> leftContact = new ArrayList<>();
    private boolean hasContactEvents;
    /** The hero has taken a step whose end was not looked at yet. */
    private boolean heroStepped;

    /** The step's last pixel is reached. WOLF 3 draws one frame late: there it counts on the frame before. */
    private boolean heroArrived() {
        int d = compatibility.wolf3Format ? speedUnits(hero) * FrameStep.step : 0;
        return !hero.jump.active() && Math.abs(hero.ux - targetX(hero)) <= d && Math.abs(hero.uy - targetY(hero)) <= d;
    }

    /** Touch at the end of the step, not at its start, and without any step for trigger 4. */
    private void contact() throws Exception {
        boolean there = heroArrived(), stepped = heroStepped && there;
        if (there) heroStepped = false;
        if (main != null || dialogOpen() || transition.holds(frameCount)) return;
        boolean touched = stepped && arrive();
        // Games of 3.40 on: a touch at the end of a step costs the route a frame; without one its next step begins at once,
        // and trigger 4 already looks from there, or is pushed when the step is blocked (3.69).
        int[] ahead = null;
        if (compatibility.contactBeforeRoute && there && hero.forced != null) {
            if (touched) hero.nextRoute = Math.max(hero.nextRoute, hero.turn + 2);
            else ahead = nextRouteStep();
        }
        if (hasContactEvents) stationaryContact(there, ahead == null ? hero.x : ahead[0], ahead == null ? hero.y : ahead[1]);
    }

    /** Where the hero's route goes on the next frame, or null; the touch events it would push against are marked. */
    private int[] nextRouteStep() throws Exception {
        if (hero.nextRoute > hero.turn + 1 || hero.forcedIndex >= hero.forced.length()) return null;
        int code = hero.forced.getJSONObject(hero.forcedIndex).getInt("code");
        if (code > 3) return null;
        int dx = code == 1 ? -1 : code == 2 ? 1 : 0, dy = code == 0 ? 1 : code == 3 ? -1 : 0;
        if (canStep(hero, dx, dy)) return new int[]{hero.x + dx * unit(hero), hero.y + dy * unit(hero)};
        touchedEvents.addAll(bumped(hero.x + dx, hero.y + dy));
        pushMarked = true;
        return null;
    }
    private boolean pushMarked;

    // 2.22 FUN_00445a90 -> FUN_00444a80 checks trigger 4 even without a player step.
    private void stationaryContact(boolean there, int x, int y) throws Exception {
        long elapsed = FrameStep.turns(frameCount - lastHeroTransfer);
        boolean eventSide = compatibility.contactFromEvent;
        if (elapsed < 2) return;
        touchedEvents.addAll(leftContact); leftContact.clear();
        if (elapsed < 3 && !compatibility.wolf3Format && !eventSide) return;
        for (Actor a : actors.values()) {
            if (!present(a) || a.page.optInt("trigger") != 4) continue;
            // WOLF 2.20-2.2961: a passable event can register contact from its side
            // before the hero does. See the per-frame counters in
            if (eventSide && touchesFromItsSide(a) || there && (elapsed >= 3 || !eventSide) && reaches(a, x, y, heroSquare, 1))
                touchedEvents.add(a);
        }
    }

    /** 2.22 FUN_00479bd0: checks passability and uses the opposite vertical extensions. */
    private boolean touchesFromItsSide(Actor a) {
        JSONArray range = a.page.optJSONArray("collision");
        int rx = range == null ? 0 : range.optInt(0), ry = range == null ? 0 : range.optInt(1);
        int hy = nearY(hero.y, a.y);
        return Math.abs(a.x - nearX(hero.x, a.x)) <= rx + 1 && hy <= a.y + ry + (!square(a) && heroSquare ? 1 : 0)
                && hy >= a.y - ry - (heroSquare ? 1 : 0) && !answersAhead(a);
    }

    /** The hero pushes towards (x,y): the touch events there that are solid or stand on closed chips (2.22 FUN_00445810). */
    ArrayList<Actor> bumped(int x, int y) throws Exception {
        ArrayList<Actor> out = new ArrayList<>();
        for (Actor a : actors.values()) {
            if (!present(a)) continue;
            if (touch(a.page.getInt("trigger")) && reaches(a, x, y, heroSquare, 1) && answersAhead(a)) out.add(a);
        }
        return out;
    }

    // Contact is detected during movement, but its commands follow the parallel map pass.
    // The parallel event can observe the new coordinates before the contact's first write.
    private void runTouchedEvents() throws Exception {
        while (main == null && !mainDialogOpen() && !transition.holds(frameCount) && !autorunHeld() && !touchedEvents.isEmpty()) {
            Actor next = null;
            for (Actor a : actors.values()) if (touchedEvents.contains(a)) { next = a; break; } // map order
            if (next == null) { touchedEvents.clear(); return; }
            touchedEvents.remove(next);
            if (present(next) && touch(next.page.getInt("trigger"))) startEvent(next, false);
        }
    }

    /** Touch after a step (2.22 FUN_00444a80): events whose area holds the hero. Every
     * step that ends inside the area fires, not only the entering one: Yukino's district guides (CE108) ignore the first
     * step, which lands on the area's edge, and open their sign on the next one inside. */
    private boolean arrive() throws Exception {
        boolean any = false;
        for (Actor a : actors.values()) {
            if (!present(a)) continue;
            int mode = a.page.getInt("trigger");
            if (touch(mode) && reaches(a, hero.x, hero.y, heroSquare, mode == 4 ? 1 : 0)) { touchedEvents.add(a); any = true; }
        }
        return any;
    }

    /** Events block when they have a graphic (sprite or tile) and are not slip-through. */
    boolean solid(Actor a) {
        if (a.erased || a.page == null || (a.flags() & 8) != 0) return false;
        return !graphicOf(a).isEmpty() || a.page.optLong("chip", NO_CHIP) != NO_CHIP;
    }

    boolean looks(Actor a) { return !graphicOf(a).isEmpty() || a.page != null && a.page.optLong("chip", NO_CHIP) != NO_CHIP; }
    /** Whether event a stops who. Without a graphic it stops other events but not the hero (2.22 FUN_00442730;, 2.22 to 3.69). */
    boolean stops(Actor a, Actor who) { return who == hero ? solid(a) : !a.erased && a.page != null && (a.flags() & 8) == 0; }

    /** Solid character whose hitbox overlaps 'who' placed at (x,y), or null. The hero blocks events. */
    Actor blocker(Actor who, int x, int y) {
        if (footCollision()) {
            Actor e = feetBlocker(who, x, y);
            // 2.22 FUN_00442730 repeats the test one row up for a square character moving half tiles.
            return e != null || who.full || !square(who) ? e : feetBlocker(who, x, y - 1);
        }
        int t = top(who, y);
        // The hero stops only a character with a graphic, and not while slipping through (3.69 FUN_009ce6d0).
        if (who != hero && looks(who) && (hero.flags() & 8) == 0 && over(hero, x, t, y)) return hero;
        for (Actor a : actors.values()) if (a != who && stops(a, who) && over(a, x, t, y)) return a;
        return null;
    }
    private boolean over(Actor a, int x, int t, int y) {
        int ax = nearX(a.x, x), ay = nearY(a.y, y);
        return overlap(x, x + 1, t, y + 1, ax, ax + 1, top(a, ay), ay + 1);
    }
    /** 2.x: events, then the hero, which stops only an event with a graphic and only when the hero does not slip through. */
    Actor feetBlocker(Actor who, int x, int y) {
        for (Actor a : actors.values()) if (a != who && stops(a, who) && feetBlocked(a, x, y)) return a;
        if (who != hero && solid(who) && (hero.flags() & 8) == 0 && feetBlocked(hero, x, y)) return hero;
        return null;
    }
    boolean footCollision() { return compatibility != null && compatibility.footCollision; }
    /** 2.22 FUN_00442730: an event blocks a target within half a tile across, at the same row or, when square, one row below. */
    boolean feetBlocked(Actor e, int x, int y) { int ey = nearY(e.y, y); return Math.abs(nearX(e.x, x) - x) <= 1 && (ey == y || square(e) && ey == y + 1); }

    /** On a map that wraps, the tile that stands there, and the copy of a half-tile position nearest to `at`. */
    int cellX(int x) { return loopX ? Math.floorMod(x, mapW) : x; }
    int cellY(int y) { return loopY ? Math.floorMod(y, mapH) : y; }
    int nearX(int x, int at) { return loopX ? near(x, at, mapW * 2) : x; }
    int nearY(int y, int at) { return loopY ? near(y, at, mapH * 2) : y; }
    static int near(int v, int at, int size) { int d = Math.floorMod(v - at, size); return at + (d > size / 2 ? d - size : d); }
    /** A hitbox at (x,y) would leave the map. */
    boolean outside(int x, int y) { return !loopX && (x < 0 || x + 1 >= mapW * 2) || !loopY && (y < 0 || y + 1 >= mapH * 2); }
    /** After a step over the edge: the position goes back into the map, with the way still to walk and the camera on it. */
    void wrap(Actor a) {
        int dx = loopX ? Math.floorMod(a.x, mapW * 2) - a.x : 0, dy = loopY ? Math.floorMod(a.y, mapH * 2) - a.y : 0;
        if (dx == 0 && dy == 0) return;
        a.x += dx; a.oldX += dx; a.ux += dx * MoveUnits.perHalfTile(TS);
        a.y += dy; a.oldY += dy; a.uy += dy * MoveUnits.perHalfTile(TS);
        if (a != hero || Float.isNaN(lastHeroCamX)) return;
        lastHeroCamX += dx * TS / 2f; lastHeroCamY += dy * TS / 2f;
        if (!scrollLocked) { camBaseX += dx * TS / 2f; camBaseY += dy * TS / 2f; }
    }
    /** Pixels to the copy of a character that the screen shows, given the middle of its tile (2.22 FUN_00478140) or its feet (FUN_004bf870) there. */
    int lapX(int middle) {
        if (!loopX) return 0;
        int size = mapW * TS, x = Math.floorMod(middle, size);
        return (x > SW + Math.max(0, (size - SW) / 2) ? x - size : x) - middle;
    }
    int lapY(int feet) { return loopY ? Math.floorMod(feet - 1, mapH * TS) + 1 - feet : 0; }
    int quarterAt(int cx, int cy) { return quarterOf(cx >> 1, cy >> 1, (cy & 1) * 2 + (cx & 1)); }
    int quarterOf(int tx, int ty, int q) { return TileRules.quarter(tileData, tileFlags, tileBase, mapW, mapH, layers, cellX(tx), cellY(ty), q); }

    boolean pass(int x, int y, int mask) { return TileRules.pass(tileData, tileFlags, tileBase, mapW, mapH, layers, cellX(x), cellY(y), mask); }
    boolean counter(int x, int y) {
        x = cellX(x); y = cellY(y);
        if (x < 0 || y < 0 || x >= mapW || y >= mapH) return false;
        for (int l = layers - 1; l >= 0; l--) { int t = tileData[l * mapW * mapH + x * mapH + y]; if (!TileRules.empty(t) && (TileRules.flag(t, tileFlags, tileBase) & TileRules.COUNTER) != 0) return true; }
        return false;
    }

    /** Whether a hitbox cell (precise units) may be entered from the neighbouring cell (fx,fy). */
    boolean cellPass(int cx, int cy, int fx, int fy) {
        int tx = cx >> 1, ty = cy >> 1, sx = fx >> 1, sy = fy >> 1;
        int q = quarterAt(cx, cy);
        if (q == 0) return false;
        int from = quarterAt(fx, fy);
        if (from == 0) return false;
        if (tx == sx && ty == sy) return true;
        int dx = tx - sx, dy = ty - sy;
        int out = dx < 0 ? 2 : dx > 0 ? 4 : dy < 0 ? 8 : 1, in = dx < 0 ? 4 : dx > 0 ? 2 : dy < 0 ? 1 : 8;
        return (from == 1 || pass(sx, sy, out)) && (q == 1 || pass(tx, ty, in));
    }

    /** One orthogonal precise-unit move of the actor's hitbox from (x,y); tiles only. */
    boolean cellsPass(Actor a, int x, int y, int dx, int dy) {
        int t = top(a, y), nx = x + dx, ny = y + dy;
        if (outside(nx, ny)) return false;
        if (a.full) t=y;
        // Measured in WOLF 2 and 3: standing on a blocked quarter, no move is possible.
        for (int cx = x; cx <= x + 1; cx++) for (int cy = t; cy <= y + 1; cy++)
            if (quarterAt(cx, cy) == 0) return false;
        // Between two tiles, a closed side of either towards the other stops it both ways (2.22 0044a350, 3.69 009ddd40, 3.738 00a04da0; half0/half20).
        if (dx != 0 && (x & 1) != 0) for (int cy = t; cy <= y + 1; cy++) if (!cellPass(x + 1, cy, x, cy)) return false;
        if (dy != 0 && (y & 1) != 0 && t <= y && !a.full) for (int cx = x; cx <= x + 1; cx++) if (!cellPass(cx, y + 1, cx, y)) return false;
        if (dx != 0) { int col = dx > 0 ? x + 2 : x - 1; for (int cy = t; cy <= y + 1; cy++) if (!cellPass(col, cy, col - dx, cy)) return false; }
        if (dy != 0) { int row = dy > 0 ? y + 2 : t - 1; for (int cx = x; cx <= x + 1; cx++) if (!cellPass(cx, row, cx, row - dy)) return false; }
        return true;
    }

    /**
     * Diagonal precise-unit move: each newly covered cell needs both L paths from its source cell, also across a tile edge
     * inside the hitbox (WOLF 2 and 3, half-tile diagonal next to a chip that blocks one side).
     */
    boolean diagonalCells(Actor a, int x, int y, int dx, int dy) {
        int t = a.full ? y : top(a, y), nx = x + dx, ny = y + dy, nt = a.full ? ny : top(a, ny);
        for (int cx = nx; cx <= nx + 1; cx++) for (int cy = nt; cy <= ny + 1; cy++) {
            if (cx >= x && cx <= x + 1 && cy >= t && cy <= y + 1) continue;
            int sx = cx - dx, sy = cy - dy;
            if (!(cellPass(cx, sy, sx, sy) && cellPass(cx, cy, cx, sy) && cellPass(sx, cy, sx, sy) && cellPass(cx, cy, sx, cy))) return false;
        }
        return true;
    }

    /** 2.x, moving whole tiles: the tiles under the feet at (x,y) let through in direction bit d (2.22 FUN_0044a350). */
    private boolean feetPass(int x, int y, int d) {
        for (int cx = x; cx <= x + 1; cx++) {
            int tx = cx >> 1, ty = (y + 1) >> 1;
            if (!pass(tx, ty, d)) return false;
            for (int q = 0; q < 4; q++) if (quarterOf(tx, ty, q) == 0) return false;
        }
        return true;
    }

    /** Whether the actor can make one step (its move width) from (x,y) in direction (dx,dy). */
    boolean canStepFrom(Actor a, int x, int y, int dx, int dy) {
        boolean slip = (a.flags() & 8) != 0;
        if (!slip && dx != 0 && dy != 0) {
            int n = unit(a);
            if (!(canStepFrom(a,x,y,dx,0) && canStepFrom(a,x+dx*n,y,0,dy)
                && canStepFrom(a,x,y,0,dy) && canStepFrom(a,x,y+dy*n,dx,0))) return false;
            if (!a.full || !footCollision()) for (int i = 0; i < n; i++) if (!diagonalCells(a, x + dx * i, y + dy * i, dx, dy)) return false;
            return true;
        }
        // Only where it leaves and where it lands count, not the way (2.22 FUN_00442730).
        if (!slip && a.full && footCollision()) {
            int nx = x + 2 * dx, ny = y + 2 * dy;
            if (outside(nx, ny)) return false;
            return feetPass(x, y, dx < 0 ? 2 : dx > 0 ? 4 : dy < 0 ? 8 : 1) && feetPass(nx, ny, dx < 0 ? 4 : dx > 0 ? 2 : dy < 0 ? 1 : 8) && blocker(a, nx, ny) == null;
        }
        for (int i = 0; i < unit(a); i++) {
            if (slip) { if (outside(x + dx, y + dy)) return false; }
            else {
                if (dx != 0 && !cellsPass(a, x, y, dx, 0)) return false;
                if (dy != 0 && !cellsPass(a, x + dx, y, 0, dy)) return false;
                // 2.x tests events at the step's target only; 3.691 at every half tile of the way.
                if ((!footCollision() || i == unit(a) - 1) && blocker(a, x + dx, y + dy) != null) return false;
            }
            x += dx; y += dy;
        }
        return true;
    }
    boolean canStep(Actor a, int dx, int dy) { return canStepFrom(a, a.x, a.y, dx, dy); }

    /**
     * Move frequency of the page's own movement (2.22 FUN_004474a0: the route runs when f * f * 20 < frames standing).
     * Measured in WOLF 2.0x, frequencies 1, 2, 4 and 5: 20, 80, 320, 500 frames.
     */
    boolean frequencyReady(Actor a) {
        int f = moveFrequency(a);
        return f * f * 20 < a.idle;
    }

    int moveFrequency(Actor a) {
        if (a.moveFrequency >= 0) return a.moveFrequency;
        JSONArray movement = a.page == null ? null : a.page.optJSONArray("movement");
        return movement == null ? 6 : movement.optInt(2, 3);
    }

    int animationFrequency(Actor a) {
        if (a.animFrequency >= 0) return a.animFrequency;
        JSONArray movement = a.page == null ? null : a.page.optJSONArray("movement");
        return movement == null ? 2 : movement.optInt(0, 3);
    }

    int speedIndex(Actor a) {
        int speed = a.speed >= 0 ? a.speed : a == hero || a.page == null ? HERO_SPEED : a.page.optJSONArray("movement").optInt(1, 3);
        return Math.max(0, Math.min(6, speed));
    }
    int[] shaken(Actor a) { return WolfEffects.shake(a.shakeX, a.shakeY, a.shakeDuration, a.shakeTimes, FrameStep.turns(frameCount - a.shakeStart) - 1); }
    int speedUnits(Actor a) { return moveUnits[speedIndex(a)]; }
    int[] moveUnits = MoveUnits.table(null, 16);
    int targetX(Actor a) { return a.x * MoveUnits.perHalfTile(TS) + a.pixelAdjustX * 4; }
    int targetY(Actor a) { return a.y * MoveUnits.perHalfTile(TS) + a.pixelAdjustY * 4; }
    /** A character placed somewhere (old position = position: maps, transfers, loads) is there at once. */
    void sync(Actor a) { if (a.oldX == a.x && a.oldY == a.y) { a.ux = targetX(a); a.uy = targetY(a); } }
    void step(Actor a, int dx, int dy, long now) {
        sync(a);
        a.oldX = a.x; a.oldY = a.y; a.idle = 0;
        a.lastMove = dy > 0 ? 2 + dx : dy < 0 ? 8 + dx : 5 + dx;
        a.x += dx * unit(a); a.y += dy * unit(a); wrap(a);
        if (a == hero) { heroStepped = true; followHero(dx, dy, now); }
    }
    boolean travelling(Actor a) { sync(a); return a.ux != targetX(a) || a.uy != targetY(a); }
    boolean moving(Actor a, long now) { return a.jump.active() || travelling(a); }

    /** One frame of every character: each axis nears its target by the speed's units (2.22 FUN_00443770). */
    void advanceActors() {
        if (map == null) return;
        advance(hero);
        followCamera();
        for (Actor m : party) advance(m);
    }
    int stillPattern(Actor a, int count) {
        if (a.pattern >= 0) return a.pattern;
        // The page's byte is used as it is (2.22 FUN_00446f20): 254 is past the sheet and draws nothing, which is how
        // Succubus Prison hides its ghosts.
        return a.page == null ? count / 2 : a.page.optInt("frame", count / 2) & 0xff;
    }
    int pose(Actor a) {
        int count = config.optInt("animationPatterns", 3);
        return a.fixedPattern > 0 ? a.fixedPattern - 1 : a.walk.pattern(count, stillPattern(a, count));
    }
    /** Walking columns of a T or TX sheet. A map event on a custom route shows them from the frame the step starts, before
     * the first pixel, unless the route skips impossible moves (flag 2; Twalk3, Xwalk3). The hero does not
     *. Random and approaching movement and followers are not measured: they keep the hero's rule. */
    boolean drawnWalking(Actor a) {
        return a.walk.walking() || a.firmStep && a != hero && a.id > -3 && !a.jump.active() && travelling(a);
    }
    void advance(Actor a) {
        sync(a);
        int tx = targetX(a), ty = targetY(a);
        if (a.jump.active()) {
            a.jump.tick();
            a.ux = a.jump.position(a.ux, tx);
            a.uy = a.jump.position(a.uy, ty);
            return;
        }
        boolean moving = a.ux != tx || a.uy != ty;
        if (moving) {
            int d = speedUnits(a) * FrameStep.step;
            a.ux = MoveUnits.advance(a.ux, tx, d); a.uy = MoveUnits.advance(a.uy, ty, d);
        }
        // 2.22 FUN_00443770/00443a10: the standing counter also counts the arrival frame, so a route at frequency 0
        // steps on without a pause; the animation step that follows (00443270) sees the updated counter.
        if (a.ux == tx && a.uy == ty) a.idle += FrameStep.step;
        int flags = a.id <= -3 ? hero.flags() : a.flags();
        int count = config.optInt("animationPatterns", 3);
        a.walk.tick(count, animationFrequency(a), moving || a.steps, (flags & 1) != 0, (flags & 2) != 0, stillPattern(a, count), a.idle);
    }

    void move(int dx, int dy) {
        long now = frameCount;
        if (!canPlayerMove() || moving(hero, now)) return;
        // Input Enable/Disable "Movement NO" on a direction (126).
        if (dx < 0 && !input.movementAllowed(Input.LEFT) || dx > 0 && !input.movementAllowed(Input.RIGHT) || dy < 0 && !input.movementAllowed(Input.UP) || dy > 0 && !input.movementAllowed(Input.DOWN)) return;
        faceStep(hero,dx,dy);
        try {
            int s = unit(hero);
            List<Actor> pushed = compatibility.bumpOnlyBlocked && canStep(hero, dx, dy) ? new ArrayList<>() : bumped(hero.x + dx * s, hero.y + dy * s);
            // A hero that slips through passes the events too (2.22 FUN_00442730 answers before looking at them).
            if ((hero.flags() & 8) == 0 && blocker(hero, hero.x + dx * s, hero.y + dy * s) != null) { touchedEvents.addAll(pushed); return; }
            if (!canStep(hero, dx, dy)) {
                // A held diagonal uses the route's diagonal step (2.22 FUN_00445a90 -> 00479e40 -> 00478ee0): the hero
                // always slides (+0xba, FUN_004441f0) along a free axis and keeps facing diagonally.
                if (dx != 0 && dy != 0 && (hero.flags() & 8) == 0) {
                    int d = RouteDirections.diagonal(dy > 0 ? 2 + dx : 8 + dx, true, hero.lastMove,
                        canStep(hero, 0, dy), false, canStep(hero, dx, 0), false);
                    if (d != 0) {
                        step(hero, dirX(d), dirY(d), now); stepPixels(hero, dirX(d), dirY(d), true, true);
                        touchedEvents.addAll(pushed);
                        return;
                    }
                }
                stepPixels(hero, dx, dy, false, false);
                // Walking into a blocked cell still touches events placed there (doors and gates on wall tiles,
                // e.g. Yukino's college entrance: a graphic-less Player Touch event with range X 2).
                touchedEvents.addAll(pushed);
                return;
            }
            step(hero, dx, dy, now); stepPixels(hero, dx, dy, false, true);
            touchedEvents.addAll(pushed);
        } catch (Exception e) { fatal(e); }
    }


    void updateActors(long now) {
        // A 162 with Wait locks the event interpreters, not movement: forced routes and the events' own movement
        // (custom route, approach) keep going during the fade. Measured on 2.22, 2.2961, 3.271 and 3.691 with
        //. Own movement still needs
        // 230 or no running event.
        try {
            hero.turn++;
            for (Actor a : party) a.turn++;
            if (hero.forced != null) forcedStep(hero, now);
            for (Actor a : party) if (a.forced != null) forcedStep(a, now);
        } catch (Exception ex) { Log.e(TAG, "Actor update", ex); ErrorLog.add("Personaje", "Movimiento", ex); }
    }

    /** An event's own part of the frame, right before its parallel page: an event reads where the ones after it were on the
     * frame before (2.22 FUN_0044b650 -> FUN_004474a0, one event at a time; order). */
    void updateEvent(Actor a, long now) {
        a.turn++;
        advance(a);
        try {
            // A 201 route goes on after its event is erased (173) or loses its page, and 202 waits for it: measured on
            // 2.22, 2.2961, 3.271 and 3.691. It used to stop here while 202 still
            // counted it, so The Holy Grail of Alharahn never got past the blow that killed an enemy.
            // From 3.692 on the erasure ends it (route-erased, 3.739).
            if (a.erased && compatibility.eraseStopsRoute) { a.forced = null; return; }
            if (a.forced != null) { forcedStep(a, now); return; }
            if (a.erased) return;
            if (a.page == null || main != null && !moveDuringEvents || a.routeStopped || a.turn < a.nextRoute || moving(a, now)) return;
            if (!frequencyReady(a)) return;
            JSONArray movement = a.page.getJSONArray("movement"), route = a.page.getJSONArray("route");
            int mode = movement.getInt(3);
            a.firmStep = mode == 1 && (a.page.getInt("routeFlags") & 2) == 0;
            if (mode == 1) {
                if (route.length() == 0) return;
                // 2.22 FUN_0044be30: a step, turn or jump ends the frame; instant commands (28 and up, except
                // 53/54) run on in the same frame; the end of a repeating route takes a frame of its own.
                for (int budget = 0; budget < 256; budget++) {
                    if (a.routeIndex >= route.length()) { if ((a.page.getInt("routeFlags") & 1) != 0) a.routeIndex = 0; else a.routeStopped = true; break; }
                    JSONObject r = route.getJSONObject(a.routeIndex);
                    int code = r.getInt("code");
                    // Without "skip impossible moves" the same step is tried again (2.29 and 3.69, blocked).
                    if (!routeOp(a, r, now, (a.page.getInt("routeFlags") & 2) != 0)) break;
                    a.routeIndex++;
                    // Its wait counter (+0x70) runs down before the route each frame: Wait n resumes n frames later.
                    if (code == 47 && a.nextRoute > a.turn) a.nextRoute--;
                    if (routeGoesOn) { routeGoesOn = false; continue; }
                    if (!instantRoute(code) || a.turn < a.nextRoute) break;
                }
            } else if (mode == 2) {
                int action = RouteDirections.autonomous(memory.random);
                if (action < 0) a.idle = 0;
                else routeOp(a, codeOnly(action), now, true);
            }
            else if (mode == 3) routeOp(a, codeOnly(RouteDirections.approach(memory.random, a.x - nearX(hero.x, a.x), a.y - nearY(hero.y, a.y))), now, true);
        } catch (Exception ex) { Log.e(TAG, "Actor update", ex); ErrorLog.add("Personaje", "Movimiento", ex); }
    }

    /** Route 59 to 61 and 159 to 161: one go along the way. Whether the command is over. */
    private boolean walk(Actor a, int code, JSONObject order, int gx, int gy, long now, boolean skipBlocked) throws Exception {
        boolean modern = compatibility.sys115 >= 371, once = code >= 159;
        if (a.walkPlan == null || a.walkPlan.order != order) a.walkPlan = new WalkPlan(order, gx, gy, code % 100 == 59 ? 0 : code % 100 == 60 ? 1 : 17, modern);
        WalkPlan plan = a.walkPlan; boolean first = !plan.started;
        int what = !modern && !canLand(a, a.x, a.y) ? WalkPlan.DONE : plan.go(walkWorld(a, modern), a.x, a.y, square(a), a.lastMove == 0 ? a.direction : a.lastMove), x = a.x, y = a.y;
        if (what == WalkPlan.NONE) { a.walkPlan = null; if (first) return skipBlocked; routeGoesOn = true; return true; }
        if (what == WalkPlan.DONE) {
            a.walkPlan = null;
            if (!first || a.x == plan.gx * 2 && a.y == plan.gy * 2) { routeGoesOn = true; return true; }
            if (modern) { routeGoesOn = true; return true; }
            walkTo(a, plan.gx, plan.gy, now); return true;
        }
        if (what == WalkPlan.LOOK) { a.walkPlan = null; routeGoesOn = true; faceStep(a, dirX(plan.target[0]), dirY(plan.target[0])); return true; }
        walkTo(a, plan.target[0], plan.target[1], now);
        if (what == WalkPlan.LAST) a.walkPlan = null; // and unless the command is over it plans again
        boolean moved = a.x != x || a.y != y;
        if (once) { a.walkPlan = null; return moved || skipBlocked; }
        if (!moved && skipBlocked) { a.walkPlan = null; return true; }
        return false;
    }
    private void walkTo(Actor a, int tx, int ty, long now) throws Exception { routeOp(a, new JSONObject().put("code", 54).put("args", new JSONArray().put(tx).put(ty)), now, true); }
    /** The command that just ended took no frame: the next one runs in the same. */
    private boolean routeGoesOn;

    private WalkPlan.World walkWorld(Actor a, boolean modern) {
        boolean rx = modern && loopX && compatibility.sys114 >= 373 && compatibility.sys115 >= 373, ry = modern && loopY && compatibility.sys114 >= 373 && compatibility.sys115 >= 373;
        return new WalkPlan.World() {
            int[] cells; int cellsX, cellsY;
            int[] holders(int gx, int gy) {
                if (cells == null || cellsX != gx || cellsY != gy) { cells = squaresHeld(a, gx, gy, modern); cellsX = gx; cellsY = gy; }
                return cells;
            }
            public boolean held(int x, int y, int gx, int gy) { return x >= 0 && y >= 0 && x < mapW && y < mapH && holders(gx, gy)[x * mapH + y] != 0; }
            public boolean open(int x, int y) { return x >= 0 && y >= 0 && x < mapW && y < mapH && !chips.shut(x, y); }
            public int roundX(int d) { return rx ? Math.floorMod(d + mapW, 2 * mapW) - mapW : d; }
            public int roundY(int d) { return ry ? Math.floorMod(d + mapH, 2 * mapH) - mapH : d; }
            public java.util.ArrayList<int[]> way(int sx, int sy, int gx, int gy, boolean last, boolean characters, int limit) {
                if (rx) { sx = Math.floorMod(sx, mapW); gx = Math.floorMod(gx, mapW); }
                if (ry) { sy = Math.floorMod(sy, mapH); gy = Math.floorMod(gy, mapH); }
                if (sx < 0 || sy < 0 || sx >= mapW || sy >= mapH || gx < 0 || gy < 0 || gx >= mapW || gy >= mapH) return null;
                int[] held = characters ? modern && !last ? holders(-1, -1) : holders(gx, gy) : null;
                String found = wayOverChips(sx, sy, gx, gy, config.optInt("moveDirections", 8) == 8, limit, modern, !modern || !last ? 0 : chips.shut(gx, gy) ? 3 : 2, rx, ry, held);
                if (found == null) return null;
                java.util.ArrayList<int[]> out = new java.util.ArrayList<>();
                for (int i = 0, x = sx, y = sy; i < found.length(); i++) {
                    int d = found.charAt(i) - '0'; x = PathFinder.round(x + PathFinder.dx(d), rx ? mapW : 0); y = PathFinder.round(y + PathFinder.dy(d), ry ? mapH : 0);
                    out.add(new int[]{x, y});
                }
                return out;
            }
        };
    }
    /** The squares other characters hold for one that looks for its way; those of whoever is on the goal are free (3.69 FUN_0094fa70, FUN_0094f830). */
    private int[] squaresHeld(Actor who, int gx, int gy, boolean modern) {
        java.util.ArrayList<Actor> all = new java.util.ArrayList<>(actors.values()); all.add(0, hero);
        int[] held = squaresHeld(all, who, modern).clone();
        for (int x = 0; x < 2; x++) for (int y = 0; y < 2; y++) free(held, who.x / 2 + x, who.y / 2 + y, who.id + 10);
        if (gx < 0 || gy < 0 || gx >= mapW || gy >= mapH) return held;
        int on = held[gx * mapH + gy];
        for (Actor a : all) if (a.id + 10 == on || modern && a.x / 2 == gx && a.y / 2 == gy) for (int x = 0; x < 2; x++) for (int y = 0; y < 2; y++) free(held, gx + x, gy + y, a.id + 10);
        held[gx * mapH + gy] = 0;
        return held;
    }
    /** Once a frame, where everybody was when it was first asked for (3.738: one for the hero and one for the rest; 3.69: the same for all). */
    private final int[][] heldSquares = new int[2][]; private final long[] heldAt = {-1, -1};
    private int[] squaresHeld(java.util.ArrayList<Actor> all, Actor who, boolean modern) {
        int kind = modern && who == hero ? 1 : 0;
        if (heldAt[kind] == frameCount && heldSquares[kind] != null && heldSquares[kind].length == mapW * mapH) return heldSquares[kind];
        int[] held = heldSquares[kind] = new int[mapW * mapH]; heldAt[kind] = frameCount;
        for (Actor a : all) {
            if (a != hero && (a.erased || a.page == null) || (a.flags() & 8) != 0 || who == hero && a != hero && !looks(a)) continue;
            int rows = square(a) && (a.y & 1) != 0 ? 2 : 1, top = square(a) ? a.y / 2 : (a.y + 1) / 2;
            for (int x = a.x / 2; x <= (a.x + 1) / 2; x++) for (int y = top; y < top + rows; y++)
                if (x >= 0 && y >= 0 && x < mapW && y < mapH) { int i = x * mapH + y; held[i] = held[i] == 0 ? a.id + 10 : 1; }
        }
        return held;
    }
    private void free(int[] held, int x, int y, int of) { if (x >= 0 && y >= 0 && x < mapW && y < mapH && held[x * mapH + y] == of) held[x * mapH + y] = 0; }
    /** The shortest way over the chips; sides: the side a square is entered by counts; goal: 1 = a wall that is reached all the same (/v2), 2 = never diagonally, 3 = both, from a square that can be stood on. */
    private String wayOverChips(int sx, int sy, int ex, int ey, boolean eight, int limit, boolean sides, int goal, boolean rx, boolean ry, int[] held) {
        pathFinder.roundX = rx ? mapW : 0; pathFinder.roundY = ry ? mapH : 0;
        boolean mapX = loopX, mapY = loopY; loopX = rx; loopY = ry; // so do the checks of a step
        try { return pathFinder.find(sx, sy, ex, ey, eight, limit, (x, y, dx, dy) -> {
            int nx = PathFinder.round(x + dx, pathFinder.roundX), ny = PathFinder.round(y + dy, pathFinder.roundY);
            boolean there = goal != 0 && nx == ex && ny == ey;
            if (there && goal > 1 && dx != 0 && dy != 0) return false;
            if (there && goal != 2 && (dx == 0 || dy == 0)) { if (goal == 1 ? chips.sides(x, y) == 0 : chips.shut(x, y)) return false; }
            else if (!chipStep(x, y, dx, dy, sides)) return false;
            return held == null || held[nx * mapH + ny] == 0 && (dx == 0 || dy == 0 || held[nx * mapH + y] == 0 && held[x * mapH + ny] == 0);
        }); } finally { loopX = mapX; loopY = mapY; pathFinder.roundX = pathFinder.roundY = 0; }
    }
    private final PathFinder pathFinder = new PathFinder();

    /** A step from one square to the next by the sides their chips leave open; a diagonal needs both ways round. */
    private boolean chipStep(int x, int y, int dx, int dy, boolean sides) {
        if (dx != 0 && dy != 0) return chipStep(x, y, dx, 0, sides) && chipStep(x + dx, y, 0, dy, sides) && chipStep(x, y, 0, dy, sides) && chipStep(x, y + dy, dx, 0, sides);
        int d = dy < 0 ? 8 : dy > 0 ? 2 : dx < 0 ? 4 : 6, nx = roundTile(x + dx, loopX, mapW), ny = roundTile(y + dy, loopY, mapH);
        x = roundTile(x, loopX, mapW); y = roundTile(y, loopY, mapH);
        return nx >= 0 && ny >= 0 && nx < mapW && ny < mapH && chips.leaves(x, y, d) && (!sides || chips.leaves(nx, ny, 10 - d));
    }
    /** <<FIND_PATH_DIR4_SX=a/SY=b/EX=c/EY=d/options>> (manual). Characters only count with /MOVE_EV. */
    private String findPath(String params) throws Interpreter.Unsupported {
        HashMap<String, String> o = new HashMap<>();
        for (String part : params.substring(Math.min(1, params.length())).replace("_SX=", "/SX=").split("/")) { String[] kv = part.split("=", 2); o.put(kv[0].trim(), kv.length > 1 ? kv[1] : ""); }
        for (String k : new String[]{"SX", "SY", "EX", "EY"}) if (!o.containsKey(k)) return "<<Error>> Missing " + k + "=\"";
        int sx = leadingInt(o.get("SX")), sy = leadingInt(o.get("SY")), ex = leadingInt(o.get("EX")), ey = leadingInt(o.get("EY"));
        if (dryRun) return "<<NoPath>>";
        // Round the edges of the map (3.730, manual): as asked, or as the map does; the start is brought inside in any case.
        boolean rounds = compatibility.sys115 >= 373, asked = o.containsKey("LOOP_X") || o.containsKey("LOOP_Y") || o.containsKey("LOOP_XY"), own = rounds && !asked && compatibility.sys114 >= 373;
        if (o.containsKey("NO_LOOP")) rounds = false;
        boolean rx = rounds && (own ? loopX : o.containsKey("LOOP_X") || o.containsKey("LOOP_XY")), ry = rounds && (own ? loopY : o.containsKey("LOOP_Y") || o.containsKey("LOOP_XY"));
        sx = Math.floorMod(sx, mapW); sy = Math.floorMod(sy, mapH);
        Actor walker = o.containsKey("MOVE_EV") ? leadingInt(o.get("MOVE_EV")) == -2 ? hero : actors.get(leadingInt(o.get("MOVE_EV"))) : null;
        // Before 3.714 the side by which a square is entered did not count, and /v2 (a wall as the goal) did not exist (release log; walls).
        boolean sides = compatibility.sys115 >= 371, inside = ex >= 0 && ey >= 0 && ex < mapW && ey < mapH, wall = inside && chips.sides(ex, ey) == 0;
        pathFinder.explored = 0; pathFinder.tooFar = false;
        String way = !inside || wall && !(sides && o.containsKey("v2")) ? null : wayOverChips(sx, sy, ex, ey, params.startsWith("8"), o.containsKey("EXE") ? leadingInt(o.get("EXE")) : 10000,
                sides, wall ? 1 : 0, rx, ry, walker == null ? null : squaresHeld(walker, ex, ey, sides));
        if (way == null) return (pathFinder.tooFar ? "<<NoPath/TooFar>>" : "<<NoPath>>") + (o.containsKey("TIME") ? "\nTIME=0ms/EXE=" + pathFinder.explored + "/STEP=0" : "");
        String list = o.containsKey("XY") ? o.get("XY") : o.get("XYN");
        if (list != null && !list.isEmpty()) { // the whole way: a column per step with its X and Y, or the squares with /POS
            Memory.XyArray xy = new Memory.XyArray(); boolean squares = o.containsKey("POS");
            for (int i = 0, x = sx, y = sy; i < way.length(); i++) {
                int d = way.charAt(i) - '0'; x = PathFinder.round(x + PathFinder.dx(d), rx ? mapW : 0); y = PathFinder.round(y + PathFinder.dy(d), ry ? mapH : 0);
                xy.set(i, 0, squares ? x : PathFinder.dx(d)); xy.set(i, 1, squares ? y : PathFinder.dy(d));
            }
            if (o.containsKey("XY")) memory.xyNumbered.put(leadingInt(list), xy); else memory.xyNamed.put(list, xy);
        }
        int steps = way.length(), len = o.containsKey("LEN") ? Math.max(0, leadingInt(o.get("LEN"))) : steps;
        StringBuilder out = new StringBuilder();
        if (o.containsKey("STEP")) out.append(steps).append("(=STEP)\n");
        for (int i = 0, x = sx, y = sy; i < Math.min(len, steps); i++) {
            int d = way.charAt(i) - '0'; x = PathFinder.round(x + PathFinder.dx(d), rx ? mapW : 0); y = PathFinder.round(y + PathFinder.dy(d), ry ? mapH : 0);
            if (o.containsKey("POS")) { if (i > 0) out.append('/'); out.append(x).append(',').append(y); } else out.append(d);
        }
        if (len >= steps) out.append("/END");
        if (o.containsKey("TIME")) out.append("\nTIME=0ms/EXE=").append(pathFinder.explored).append("/STEP=").append(steps);
        return out.toString();
    }

    static boolean instantRoute(int code) { return code >= 28 && code != 53 && code != 54 && !(code >= 59 && code <= 62) && !(code >= 159 && code <= 161); }

    static JSONObject codeOnly(int code) { try { return new JSONObject().put("code", code).put("args", new JSONArray()); } catch (JSONException e) { throw new IllegalStateException(e); } }

    void forcedStep(Actor a, long now) throws Exception {
        // Instant route commands (opacity, facing, graphic) take effect together, before the next script command.
        // Bound repeated routes so an all-instant loop cannot monopolize the UI thread.
        for (int budget = 0; budget < 64 && a.forced != null; budget++) {
            if (a.turn < a.nextRoute || moving(a, now)) return;
            if (a.forcedIndex >= a.forced.length()) {
                if ((a.forcedFlags & 1) != 0 && a.forced.length() > 0) { a.forcedIndex = 0; return; }
                a.forced = null; return;
            }
            JSONObject op = a.forced.getJSONObject(a.forcedIndex);
            a.firmStep = (a.forcedFlags & 2) == 0;
            if (!routeOp(a, op, now, (a.forcedFlags & 2) != 0)) return;
            a.forcedIndex++;
            // A turn takes a frame like a step (2.22 to 3.69).
            if (routeGoesOn) { routeGoesOn = false; continue; }
            if (!instantRoute(op.getInt("code"))) a.nextRoute = Math.max(a.nextRoute, a.turn + 1);
        }
    }

    /** Applies one route command (codes from route.ksy); returns true when it is complete. Tile arguments become precise units. */
    boolean routeOp(Actor a, JSONObject r, long now, boolean skipBlocked) throws Exception {
        int code = r.getInt("code");
        // Variable arguments of a 201 route are read in the issuing command's context: a common event's route
        // "jump CSelf11" moved the hero by CSelf11 in GamePro 3.717 (2026-12-14). Aika's common 14 sets the hero's
        // graphic with "44 [CSelf11]"; read in the hero's context it was 0 and the hero vanished.
        Memory.Ctx argCtx = a.forced != null && a.forcedCtx != null ? a.forcedCtx : eventCtx(a.id);
        JSONArray args = r.getJSONArray("args");
        int dx = 0, dy = 0;
        if (!instantRoute(code)) a.spokenFrom = 0; // moved or turned while spoken to: it stays so
        switch (code) {
            case 0: dy = 1; break;
            case 1: dx = -1; break;
            case 2: dx = 1; break;
            case 3: dy = -1; break;
            case 4: dx = -1; dy = 1; break;
            case 5: dx = 1; dy = 1; break;
            case 6: dx = -1; dy = -1; break;
            case 7: dx = 1; dy = -1; break;
            case 8: case 9: case 10: case 11: case 12: case 13: case 14: case 15:
            case 22: case 23: case 24: case 25: {
                int dir = RouteDirections.turn(code,a.direction,config.optInt("spriteDirections",8),
                    config.optInt("moveDirections",8),memory.random);
                if ((a.flags() & 4) == 0) { a.direction = dir; a.idle = 0; }
                return true;
            }
            case 16: {
                int dir = RouteDirections.randomStep(memory.random,config.optInt("moveDirections",8));
                // It only turns when it can step there (2.22 FUN_0044e2e0, 3.69 FUN_009e2bb0; random).
                return steps(a, dirX(dir), dirY(dir), now, skipBlocked, false);
            }
            case 17: {
                // WOLF 2.22 0044e420 / 3.69 009e2c70. No path search.
                int[] tries = RouteDirections.toward(memory.random, a.x - nearX(hero.x, a.x), a.y - nearY(hero.y, a.y),
                        config.optInt("moveDirections", 8));
                if (tries[0] == 0) return true;
                a.slide = config.optInt("moveDirections", 8) == 8;
                dx = dirX(tries[0]); dy = dirY(tries[0]);
                if (tries[1] != 0) {
                    faceStep(a, dx, dy);
                    if (canStep(a, dx, dy)) { step(a, dx, dy, now); return true; }
                    dx = dirX(tries[1]); dy = dirY(tries[1]);
                }
                // The shared tail attempts the final direction once and handles touch/skipBlocked.
                break;
            }
            case 18: {
                // Away from the hero (RouteDirections.away, 2.22 00485530 / 3.69 009d1a90). The 8-direction rule needs a
                // player above 2.19; Wolfrium only knows it from playerVersion or Game.dat's version field.
                int version = config.optInt("playerVersion", config.optInt("engineVersion"));
                int[] tries = RouteDirections.away(memory.random, a.x - nearX(hero.x, a.x), a.y - nearY(hero.y, a.y),
                        config.optInt("moveDirections", 8), version == 0 || version > 219);
                if (tries[0] == 0) return true;
                a.slide = tries[1] == 0 && config.optInt("moveDirections", 8) == 8;
                dx = dirX(tries[0]); dy = dirY(tries[0]);
                if (tries[1] != 0) {
                    faceStep(a, dx, dy);
                    if (canStep(a, dx, dy)) { step(a, dx, dy, now); return true; }
                    dx = dirX(tries[1]); dy = dirY(tries[1]);
                }
                break;
            }
            case 19: dx = dirX(a.direction); dy = dirY(a.direction); break;
            case 20: { // backwards, still looking the same way (2.22 FUN_00485a70, 3.69 FUN_009d1f70; back)
                int looks = a.direction;
                boolean done = steps(a, -dirX(looks), -dirY(looks), now, skipBlocked, true);
                a.direction = looks;
                return done;
            }
            case 21: {
                Memory.Ctx ctx = argCtx;
                dx = memory.get(args.optInt(0), ctx) * unit(a);
                dy = memory.get(args.optInt(1), ctx) * unit(a);
                int nx = a.x + dx, ny = a.y + dy;
                if (dx != 0 || dy != 0) {
                    if (Math.abs(dx) > Math.abs(dy)) faceStep(a, dx, 0);
                    else faceStep(a, 0, dy);
                    if (!canLand(a, nx, ny)) return skipBlocked;
                }
                sync(a); a.oldX = a.x; a.oldY = a.y; a.idle = 0; a.x = nx; a.y = ny; wrap(a);
                if (dx != 0) a.pixelAdjustX = 0; if (dy != 0) a.pixelAdjustY = 0;
                a.jump.start(dx, dy, speedIndex(a));
                return true;
            }
            case 26: faceTo(a, RouteDirections.face(a.x - nearX(hero.x, a.x), a.y - nearY(hero.y, a.y))); return true;
            case 27: {
                int version = config.optInt("playerVersion", config.optInt("engineVersion"));
                faceTo(a, RouteDirections.back(a.x - nearX(hero.x, a.x), a.y - nearY(hero.y, a.y),
                        config.optInt("moveDirections", 8) == 8 && (version == 0 || version > 219)));
                return true;
            }
            case 28: memory.set(args.optInt(0), memory.get(args.optInt(1), argCtx), argCtx); return true; // args
            case 29: a.speed = Math.max(0, Math.min(6, args.optInt(0, 3))); return true;
            case 30: a.moveFrequency = Math.max(0, Math.min(6, args.optInt(0, 3))); return true;
            case 31: a.animFrequency = Math.max(0, Math.min(6, args.optInt(0, 3))); return true;
            case 32: case 33: a.option(1, code == 32); return true;
            case 34: case 35: a.option(2, code == 34); return true;
            case 36: case 37: a.option(4, code == 36); return true;
            case 38: case 39: a.option(8, code == 38); return true;
            case 40: case 41: a.option(16, code == 40); return true;
            case 44: {
                // Set Graphic: number of System DB type 8 (manual: Move Route 6); variables allowed.
                int n = memory.get(args.optInt(0), argCtx);
                JSONArray list = rows(8);
                // A row that does not exist stops the players themselves (2.29, 3.69; --last): keep what there was.
                if (n < 0 || n >= list.length()) return true;
                String file = list.getJSONArray(n).optString(0); // an empty name hides the character
                int member = -3 - a.id;
                if (a == hero) heroGraphic = file;
                else if (member >= 0 && member < party.length) { // the member's own graphic, the one 270 replaces
                    while (followers.size() <= member) followers.add("");
                    followers.set(member, file);
                } else a.graphic = file;
                return true;
            }
            case 45: a.opacity = Math.max(0, Math.min(255, memory.get(args.optInt(0, 255), argCtx))); return true;
            case 46: {
                // Play Sound: number of System DB type 3 (manual: Move Route 6).
                int n = memory.get(args.optInt(0), argCtx);
                JSONArray list = rows(3);
                if (n >= 0 && n < list.length()) { JSONArray row = list.getJSONArray(n); playEffect(row.optString(0), volumeOr100(row.optInt(1, 0)), percentOr100(row.optInt(2, 0)) / 100f); }
                return true;
            }
            case 47: { int n = memory.get(args.optInt(0), argCtx); if (n > 0) a.nextRoute = a == hero ? a.turn + MoveUnits.turns(n) : MoveUnits.afterWait(a.turn, n); return true; } // 0 takes no frame; the hero waits one frame less than an event
            case 48: a.full = false; return true;
            case 49: a.full = true; return true;
            case 50: case 51: case 52: case 56: case 57:
                a.pattern = code < 56 ? code - 50 : code - 53;
                if (compatibility != null && compatibility.immediateRoutePattern) a.walk.show(a.pattern);
                return true;
            case 58: a.height = memory.get(args.optInt(0), argCtx); return true;
            case 55: { int v = args.optInt(0); memory.set(v, memory.get(v, argCtx) + memory.get(args.optInt(1), argCtx), argCtx); return true; }
            case 62: { // jump to a tile of the map (WOLF 3)
                int nx = memory.get(args.optInt(0), argCtx) * 2, ny = memory.get(args.optInt(1), argCtx) * 2;
                dx = nx - a.x; dy = ny - a.y;
                if (dx == 0 && dy == 0) return true;
                if (Math.abs(dx) > Math.abs(dy)) faceStep(a, dx, 0); else faceStep(a, 0, dy);
                if (!canLand(a, nx, ny)) return skipBlocked;
                sync(a); a.oldX = a.x; a.oldY = a.y; a.idle = 0; a.x = nx; a.y = ny; wrap(a);
                if (dx != 0) a.pixelAdjustX = 0; if (dy != 0) a.pixelAdjustY = 0;
                a.jump.start(dx, dy, speedIndex(a));
                return true;
            }
            case 59: case 60: case 61: case 159: case 160: case 161: {
                return walk(a, code, r, memory.get(args.optInt(0), argCtx), memory.get(args.optInt(1), argCtx), now, skipBlocked);
            }
            case 53: case 54: {
                // Approach Event EvID / Approach Position X Y: one step towards the target; variables allowed (manual: Move Route 4).
                Memory.Ctx ctx = argCtx;
                int tx, ty;
                if (code == 53) {
                    int id = memory.get(args.optInt(0), ctx);
                    Actor t = id == -2 ? hero : id == -1 ? a : id <= -3 && id >= -7 ? party[-3 - id] : actors.get(id);
                    if (t == null || t == a) return true;
                    tx = t.x; ty = t.y;
                } else { tx = memory.get(args.optInt(0), ctx) * 2; ty = memory.get(args.optInt(1), ctx) * 2; }
                // The rule of route 17 towards this target (2.22 00484ef0), no path search; stops only on the exact spot.
                int[] tries = RouteDirections.toward(memory.random, a.x - nearX(tx, a.x), a.y - nearY(ty, a.y), config.optInt("moveDirections", 8));
                if (tries[0] == 0) return true;
                a.slide = config.optInt("moveDirections", 8) == 8;
                dx = dirX(tries[0]); dy = dirY(tries[0]);
                if (tries[1] != 0) {
                    faceStep(a, dx, dy);
                    if (canStep(a, dx, dy)) { step(a, dx, dy, now); return true; }
                    dx = dirX(tries[1]); dy = dirY(tries[1]);
                }
                break;
            }
            default: return true; // a code with no case just goes on (3.69: 42, r42)
        }
        return steps(a, dx, dy, now, skipBlocked, true);
    }

    /** Whether a jump may end there: inside the map, no closed chip, no solid character (2.22 FUN_00442730 with direction 0). */
    boolean canLand(Actor a, int x, int y) {
        if (outside(x, y)) return false;
        if ((a.flags() & 8) != 0) return true;
        for (int cx = x; cx <= x + 1; cx++) for (int cy = a.full && footCollision() ? y + 1 : top(a, y); cy <= y + 1; cy++)
            if (quarterAt(cx, cy) == 0) return false;
        return blocker(a, x, y) == null;
    }

    /** A step that way; `turn`: it looks there even when it cannot go. Whether the route goes on. */
    private boolean steps(Actor a, int dx, int dy, long now, boolean skipBlocked, boolean turn) throws Exception {
        if (dx == 0 && dy == 0) return true;
        int looked = a.direction;
        faceStep(a,dx,dy);
        boolean slide = a.slide || a == hero;
        a.slide = false;
        if (dx != 0 && dy != 0 && (a.flags() & 8) == 0) {
            // Diagonal (2.22 00478ee0): canStep checks both L paths and the half-tile cells; otherwise a slide along one
            // axis or nothing.
            if (canStep(a, dx, dy)) { step(a, dx, dy, now); stepPixels(a, dx, dy, false, true); return true; }
            boolean v = canStepFrom(a, a.x, a.y, 0, dy), h = canStepFrom(a, a.x, a.y, dx, 0);
            int d = RouteDirections.diagonal(dy > 0 ? 2 + dx : 8 + dx, slide, a.lastMove, v, false, h, false);
            if (d != 0) { step(a, dirX(d), dirY(d), now); stepPixels(a, dirX(d), dirY(d), true, true); return true; }
        } else if (canStep(a, dx, dy)) { step(a, dx, dy, now); stepPixels(a, dx, dy, false, true); return true; }
        else stepPixels(a, dx, dy, false, false);
        if (a != hero && !a.erased && a.page != null && a.page.optInt("trigger") == 4 && main == null && !dialogOpen()
                && blocker(a, a.x + dx * unit(a), a.y + dy * unit(a)) == hero) touchedEvents.add(a);
        // WOLF 3: a route that pushes the hero against a touch event starts it too (3.69 FUN_009d6910). 2.x does not.
        if (a == hero && pushMarked) pushMarked = false; // marked on the frame before (nextRouteStep)
        else if (a == hero && compatibility.wolf3Format && main == null && !dialogOpen()) touchedEvents.addAll(bumped(a.x + dx, a.y + dy));
        if (!turn) a.direction = looked;
        return skipBlocked;
    }


    // ---------------------------------------------------------------- tools

    String gameName() {
        String name = getIntent().getStringExtra("libraryName");
        if (name != null && !name.trim().isEmpty()) return name.trim();
        if (gameDir != null) return gameDir.getName().replace('_', ' ');
        String title = config.optString("title", "").trim();
        return title.isEmpty() || title.matches("(?i)^translated\\s+by\\b.*") ? getTitle().toString() : title;
    }

    /**
     * The options or the cheat editor open or close: the game stands still behind them. Its picture is kept in one
     * layer meanwhile; otherwise every frame of the panel's animation painted the whole game again under it.
     */
    private void hold(boolean on) {
        uiBlocked = held = on;
        if (on) movies.pause();
        if (game != null) game.setLayerType(on ? View.LAYER_TYPE_HARDWARE : View.LAYER_TYPE_NONE, null);
        if (on || paused || destroyed || game == null || manualFrames) return;
        clock.reset();
        android.view.Choreographer.getInstance().removeFrameCallback(tick);
        android.view.Choreographer.getInstance().postFrameCallback(tick);
    }

    void openCheats() {
        if (display == null || !display.getBoolean("cheats", false)) return;
        if (uiBlocked || sheet == null) return;
        hold(true);
        heldX = heldY = 0; input.releaseKeys();
        // A big game has tens of thousands of values: the panel opens at once and its list comes when it is written.
        // Nothing changes the memory while the game is held, so it stays held until the list is read, even if the panel closes.
        SaveEditor[] ready = {null}; boolean[] left = {false};
        JSONObject empty = new JSONObject();
        try {
            empty.put("type", "cheats").put("loading", true).put("selected", 0).put("game", gameName())
                .put("sources", new JSONArray().put(new JSONObject().put("name", T("Partida actual", "Current game"))));
        } catch (Exception impossible) { hold(false); return; }
        sheet.show(WebSheet.image(empty, this, gameDir), answer -> {
            if (ready[0] != null) cheatAnswer(ready[0], 0, answer);
            else if (answer.optBoolean("closed")) { left[0] = true; immersive(); }
        });
        int shown = sheet.shown();
        new Thread(() -> {
            try {
                SaveEditor editor = new SaveEditor(saveRoot(), memory);
                String spec = cheatSpec(editor, 0, null);
                runOnUiThread(() -> {
                    if (destroyed) return;
                    if (left[0]) { hold(false); return; }
                    ready[0] = editor;
                    sheet.fill(shown, spec);
                });
            } catch (Exception ex) { runOnUiThread(() -> { if (!destroyed) { if (!left[0]) sheet.hide(); editorFailed(ex); } }); }
        }, "WolfriumCheats").start();
    }

    private void editorFailed(Exception ex) {
        Log.e(TAG, "Save editor", ex);
        hold(false);
        sheet.toast(T("No se pudo abrir el editor de trucos", "Could not open the cheat editor"));
    }

    private String cheatSpec(SaveEditor editor, int slot, String status) throws Exception {
        return WebSheet.quoted(WebSheet.image(editor.open(slot).put("game", gameName()).put("status", status), this, gameDir));
    }

    private void showCheats(SaveEditor editor, int slot, String spec) {
        sheet.show(spec, answer -> cheatAnswer(editor, slot, answer));
    }

    private void cheatAnswer(SaveEditor editor, int slot, JSONObject answer) {
        String action = answer.optString("id");
        if (answer.optBoolean("closed")) {
            hold(false);
            immersive();
            return;
        }
        try {
            if ("source".equals(action)) {
                int index = answer.getInt("index");
                showCheats(editor, index, cheatSpec(editor, index, null));
                return;
            }
            String message;
            if ("apply".equals(action)) {
                editor.apply(answer.getJSONObject("changes"));
                message = slot == 0 ? T("Aplicado. Guarda en el juego para conservarlo.", "Applied. Save in the game to keep it.")
                    : T("Partida editada. Cárgala antes de volver a guardar.", "Save edited. Load it before saving again.");
            } else if ("restore".equals(action)) {
                editor.restore();
                message = T("Copia restaurada", "Backup restored");
            } else return;
            showCheats(editor, slot, cheatSpec(editor, slot, message));
        } catch (Exception ex) {
            Log.w(TAG, "Save editor change rejected", ex);
            try { showCheats(editor, slot, cheatSpec(editor, slot, T("No se aplicaron los cambios. Revisa los valores e inténtalo de nuevo.", "The changes were not applied. Check the values and try again."))); }
            catch (Exception e) { editorFailed(e); }
        }
    }

    private String engineVersion() {
        try { return getPackageManager().getPackageInfo(getPackageName(), 0).versionName; }
        catch (Exception e) { return "?"; }
    }

    void options() {
        if (uiBlocked || sheet == null) return;
        hold(true);
        pad.reset(); game.invalidate();
        heldX = heldY = 0; input.releaseKeys();
        JSONObject report = WebSheet.item("report", "alert", "Report", T("Si algo falla en este juego, envíalo", "If something fails in this game, send it"));
        JSONObject menu = WebSheet.gameOptions(gameName(), compatibility.sys115, engineVersion(),
            WebSheet.section(T("Partida", "Game"),
                WebSheet.choice("speed", "fast", T("Velocidad", "Speed"), T("Acelera textos, animaciones y combates", "Speeds up text, animations and battles"), String.valueOf(speed), "1|1×", "2|2×", "4|4×"),
                WebSheet.item("screenshot", "camera", T("Captura de pantalla", "Screenshot"), T("Se guarda en Imágenes › Wolfrium", "Saved to Pictures › Wolfrium")), report,
                danger(WebSheet.item("title", "home", T("Volver al título", "Back to title"), null)),
                danger(WebSheet.item("exit", "exit", T("Salir del juego", "Exit game"), T("Vuelve a la biblioteca", "Back to the library")))),
            WebSheet.section(T("Pantalla", "Display"),
                WebSheet.choice("scale", "screen", T("Escala", "Scale"), null, display.getString("scale", "fit"), T("fit|Ajustar", "fit|Fit"), T("integer|Píxel exacto", "integer|Pixel-exact"), T("stretch|Estirar", "stretch|Stretch")),
                WebSheet.choice("filter", "filter", T("Filtro", "Filter"), null, display.getBoolean("smooth", false) ? "smooth" : "sharp", T("sharp|Nítido", "sharp|Sharp"), T("smooth|Suavizado", "smooth|Smooth")),
                WebSheet.toggle("fps", "fps", T("Mostrar FPS", "Show FPS"), T("Fotogramas por segundo", "Frames per second"), display.getBoolean("fps", false)),
                WebSheet.toggle("unlock", "fast", T("Desbloquear FPS", "Unlock FPS"), T("Más fluido en pantallas de 90 o 120 Hz. Gasta más batería", "Smoother on 90 or 120 Hz screens. Uses more battery"), display.getBoolean("unlock", false))),
            WebSheet.section(T("Controles", "Controls"),
                WebSheet.choice("style", "palette", T("Estilo", "Style"), null, "mando".equals(pad.style()) ? "mando" : "lemuroid", "mando|Xbox 360", T("lemuroid|Contorno", "lemuroid|Outline")),
                WebSheet.choice("opacity", "opacity", T("Opacidad", "Opacity"), null, String.valueOf(pad.opacity()), T("0|Ocultos", "0|Hidden"), "25|25 %", "50|50 %", "75|75 %", "100|100 %"),
                WebSheet.toggle("vibrate", "vibrate", T("Vibración", "Vibration"), T("Al pulsar los botones", "On button press"), display.getBoolean("vibrate", false)),
                WebSheet.item("edit", "gamepad", T("Editar controles", "Edit controls"), T("Mover y cambiar el tamaño de los botones", "Move and resize the buttons")),
                gameKeys.isEmpty() && customKeys().isEmpty() ? null : WebSheet.toggle("gamekeys", "keyboard", T("Teclas del juego", "Game keys"),
                    T("Botones para las teclas que usa: ", "Buttons for the keys it uses: ") + keyNames(), keysShown()),
                WebSheet.item("keys", "keyboard", T("Botones de teclas", "Key buttons"), T("Añadir, quitar o cambiar teclas", "Add, remove or replace keys"))),
            // Map explorer and compatibility status are development tools: debug builds only.
            (getApplicationInfo().flags & android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) != 0
                ? WebSheet.section(T("Herramientas", "Tools"),
                    WebSheet.item("map", "map", T("Explorar mapa", "Explore map"), null),
                    counted(WebSheet.item("issues", "shield", T("Estado de compatibilidad", "Compatibility status"), null), issues.size()))
                : null);
        WebSheet.image(menu, this, gameDir);
        sheet.show(menu, a -> {
            String id = a.optString("id"), value = a.optString("value");
            switch (id) {
                case "speed":
                    int chosen = Integer.parseInt(value);
                    if (speed > 1 || chosen <= 1) { setSpeed(chosen); return; }
                    // Leaving 1x asks first; the options come back showing the speed in use.
                    sheet.show(speedWarning(), b -> {
                        if (!b.optBoolean("closed")) return;
                        if ("enable".equals(b.optString("id"))) setSpeed(chosen);
                        uiBlocked = false;
                        options();
                    });
                    return;
                case "scale": display.edit().putString("scale", value).apply(); game.relayout(); return;
                case "filter": display.edit().putBoolean("smooth", "smooth".equals(value)).apply(); game.applyFilter(); return;
                case "fps": display.edit().putBoolean("fps", a.optBoolean("value")).apply(); showFps(); return;
                case "unlock": display.edit().putBoolean("unlock", a.optBoolean("value")).apply(); unlockFps(); return;
                case "style": pad.setStyle(value); game.invalidate(); return;
                case "opacity": pad.setOpacity(Integer.parseInt(value)); game.invalidate(); return;
                case "gamekeys": showKeys(a.optBoolean("value")); return;
                case "vibrate": display.edit().putBoolean("vibrate", a.optBoolean("value")).apply(); return;
            }
            if (!a.optBoolean("closed")) return;
            if ("keys".equals(id)) { showKeyButtons(); return; } // the game stays held
            if ("report".equals(id)) { ErrorLog.show(this, sheet, () -> { hold(false); immersive(); }); return; }
            hold(false);
            switch (id) {
                case "title": restart(); break;
                case "exit": finish(); return;
                case "edit": heldX = heldY = 0; pad.startEditing(); break;
                case "screenshot": handler.postDelayed(this::screenshot, 250); break;
                case "map": chooseMap(); break;
                case "issues": showIssues(); break;
            }
            immersive();
        });
    }

    /** Keyboard keys the game reads (WolfKeys.used); shown as buttons when the player turns on Controls › Game keys. */
    java.util.List<Integer> gameKeys = new java.util.ArrayList<>();

    /** Per game: the player's own list of keys; without one, the game's keys. */
    private String keyButtonsKey() { return "keys:" + (gameDir != null ? gameDir.getName() : getPackageName()); }
    /** Per game: whether the key buttons show. Off until turned on, except for a list the player already had. */
    private String keysShownKey() { return "keysOn:" + (gameDir != null ? gameDir.getName() : getPackageName()); }
    private String customKeys() {
        String saved = getSharedPreferences("controls", MODE_PRIVATE).getString(keyButtonsKey(), "");
        return "-".equals(saved) ? "" : saved;
    }
    boolean keysShown() { return getSharedPreferences("controls", MODE_PRIVATE).getBoolean(keysShownKey(), !customKeys().isEmpty()); }
    void showKeys(boolean on) {
        getSharedPreferences("controls", MODE_PRIVATE).edit().putBoolean(keysShownKey(), on).apply();
        pad.setKeys(keyButtons()); game.invalidate();
    }
    private String keyNames() {
        StringBuilder b = new StringBuilder();
        for (int code : keyList()) b.append(b.length() == 0 ? "" : " ").append(WolfKeys.label(code));
        return b.toString();
    }

    java.util.List<Integer> keyButtons() { return keysShown() ? keyList() : new java.util.ArrayList<>(); }

    private java.util.List<Integer> keyList() {
        String saved = customKeys();
        if (saved.isEmpty()) return gameKeys;
        java.util.List<Integer> codes = new java.util.ArrayList<>();
        for (String part : saved.split(",")) try { codes.add(Integer.parseInt(part.trim())); } catch (NumberFormatException ignored) { }
        return codes;
    }

    /** Controls › Key buttons: one switch per key (as in JoiPlay), saved for this game; Reset goes back to the game's keys. */
    void showKeyButtons() {
        java.util.List<Integer> on = keyButtons();
        String[] titles = {T("Letras", "Letters"), T("Números", "Numbers"), T("Especiales", "Special"), T("Funciones", "Function keys")};
        JSONObject[] sections = new JSONObject[WolfKeys.CHOOSABLE.length + 1];
        for (int g = 0; g < WolfKeys.CHOOSABLE.length; g++) {
            int[] codes = WolfKeys.CHOOSABLE[g];
            JSONObject[] items = new JSONObject[codes.length];
            for (int i = 0; i < codes.length; i++) {
                String detail = gameKeys.contains(codes[i]) ? T("Este juego la usa", "This game uses it")
                    : codes[i] == 144 || codes[i] == 128 || codes[i] == 157 ? T("También con A", "Also on A")
                    : codes[i] == 145 || codes[i] == 101 || codes[i] == 114 ? T("También con B", "Also on B")
                    : codes[i] == 146 || codes[i] == 142 ? T("También con X", "Also on X") : null;
                items[i] = WebSheet.toggle("key:" + codes[i], "keyboard", WolfKeys.label(codes[i]), detail, on.contains(codes[i]));
            }
            sections[g] = WebSheet.section(titles[g], items);
        }
        sections[sections.length - 1] = WebSheet.section(null,
            WebSheet.item("reset", "refresh", T("Usar las teclas del juego", "Use the game's keys"), T("Quita los cambios", "Removes your changes")));
        JSONObject menu = WebSheet.menu("keyboard", T("Botones de teclas", "Key buttons"),
            T("Cada tecla activada aparece como un botón. Muévelos en Editar controles.", "Each key that is on shows as a button. Move them in Edit controls."), true, sections);
        sheet.show(menu, a -> {
            String id = a.optString("id");
            android.content.SharedPreferences.Editor e = getSharedPreferences("controls", MODE_PRIVATE).edit();
            if (id.startsWith("key:")) {
                int code = Integer.parseInt(id.substring(4));
                java.util.List<Integer> keys = new java.util.ArrayList<>(keyButtons());
                keys.remove(Integer.valueOf(code));
                if (a.optBoolean("value")) keys.add(code);
                StringBuilder b = new StringBuilder();
                for (int k : keys) b.append(b.length() == 0 ? "" : ",").append(k);
                e.putString(keyButtonsKey(), b.toString()).putBoolean(keysShownKey(), b.length() > 0).apply();
                pad.setKeys(keyButtons()); game.invalidate();
                return;
            }
            if ("reset".equals(id) && a.optBoolean("closed")) { e.remove(keyButtonsKey()).putBoolean(keysShownKey(), true).apply(); pad.setKeys(keyButtons()); game.invalidate(); }
            if (a.optBoolean("closed")) { hold(false); immersive(); }
        });
    }

    private void setSpeed(int value) { speed = value; display.edit().putInt("speed", value).apply(); }

    /** Asked before the speed leaves 1x, in the game's options and in the library settings. */
    public static JSONObject speedWarning() {
        return WebSheet.notice("warning", T("¿Aumentar la velocidad?", "Speed up the game?"),
            T("Aumentar la velocidad del juego puede romper o crear irregularidades en el gameplay y experiencia.",
              "Speeding up the game can break or cause irregularities in the gameplay and experience."),
            null, T("cancel|Cancelar|ghost", "cancel|Cancel|ghost"), T("enable|Activar|primary", "enable|Turn on|primary"));
    }

    /** Only library settings may enable the Cheats button. */
    public static JSONObject cheatsWarning() {
        return WebSheet.notice("warning", T("¿Activar trucos?", "Turn on cheats?"),
            T("Esto podría malograr tu experiencia de juego. Cambiar un valor incorrecto puede dañar tu partida.",
              "Cheats could spoil your experience. Changing the wrong value can damage your save."),
            null, T("cancel|Cancelar|ghost", "cancel|Cancel|ghost"), T("enable|Activar|primary", "enable|Turn on|primary"));
    }

    static JSONObject danger(JSONObject item) { try { item.put("style", "danger"); } catch (Exception ignored) {} return item; }
    static JSONObject counted(JSONObject item, int n) { try { item.put("count", n); } catch (Exception ignored) {} return item; }

    /** Saves the game screen (without the touch controls) to Pictures/Wolfrium. */
    void screenshot() {
        try {
            Bitmap full = game.captureScene();
            if (full == null) throw new IllegalStateException("sin pantalla");
            int x = Math.max(0, Math.round(game.offsetX)), y = Math.max(0, Math.round(game.offsetY));
            Bitmap shot = Bitmap.createBitmap(full, x, y, Math.min(full.getWidth() - x, Math.round(SW * game.scale)), Math.min(full.getHeight() - y, Math.round(SH * game.scaleY)));
            if (shot != full) full.recycle();
            String name = "Wolfrium_" + new java.text.SimpleDateFormat("yyyyMMdd_HHmmss", java.util.Locale.ROOT).format(new java.util.Date()) + ".png";
            if (Build.VERSION.SDK_INT >= 29) {
                android.content.ContentValues v = new android.content.ContentValues();
                v.put(android.provider.MediaStore.Images.Media.DISPLAY_NAME, name);
                v.put(android.provider.MediaStore.Images.Media.MIME_TYPE, "image/png");
                v.put(android.provider.MediaStore.Images.Media.RELATIVE_PATH, android.os.Environment.DIRECTORY_PICTURES + "/Wolfrium");
                android.net.Uri uri = getContentResolver().insert(android.provider.MediaStore.Images.Media.EXTERNAL_CONTENT_URI, v);
                try (java.io.OutputStream out = getContentResolver().openOutputStream(uri)) { shot.compress(Bitmap.CompressFormat.PNG, 100, out); }
            } else {
                File dir = new File(getExternalFilesDir(android.os.Environment.DIRECTORY_PICTURES), "Wolfrium");
                dir.mkdirs();
                try (java.io.OutputStream out = new java.io.FileOutputStream(new File(dir, name))) { shot.compress(Bitmap.CompressFormat.PNG, 100, out); }
            }
            shot.recycle();
            sheet.toast(T("Captura guardada en Imágenes › Wolfrium", "Screenshot saved to Pictures › Wolfrium"));
        } catch (Exception e) { Log.e(TAG, "Screenshot", e); sheet.toast(T("No se pudo guardar la captura", "Could not save the screenshot")); }
    }

    void chooseMap() {
        try {
            JSONArray settings = rows(0);
            JSONArray items = new JSONArray();
            for (int i = 0; i < settings.length(); i++)
                items.put(new JSONObject().put("id", String.valueOf(i)).put("num", i).put("label", settings.getJSONArray(i).getString(0).replace("MapData/", "")));
            JSONObject spec = new JSONObject().put("type", "list").put("icon", "map").put("title", T("Explorar mapa", "Explore map"))
                .put("subtitle", T("Mapas: ", "Maps: ") + settings.length()).put("search", true).put("searchHint", T("Buscar por nombre o número", "Search by name or number")).put("items", items);
            sheet.show(spec, pick -> {
                if (!pick.optBoolean("closed") || pick.optString("id").startsWith("__")) { immersive(); return; }
                int w = Integer.parseInt(pick.optString("id"));
                try {
                    if (main != null) main.abort();
                    main = null; mainCommon = mainAutorun = -1; message = null; msgLayout = null; choiceItems = null; pics.clear(); zoomFrom = zoomTo = 1;
                    loadMap(w);
                    for (Actor a : actors.values()) if (a.page != null && a.page.optInt("trigger") == 1) haltedMap.add(a.id);
                    findSpawn();
                } catch (Exception e) { fatal(e); }
                immersive();
            });
        } catch (Exception e) { fatal(e); }
    }

    /** Nearest passable, unoccupied tile to the map centre. */
    void findSpawn() {
        for (int radius = 0; radius < mapW + mapH; radius++)
            for (int y = 0; y < mapH; y++) for (int x = 0; x < mapW; x++)
                if (Math.abs(x - mapW / 2) + Math.abs(y - mapH / 2) == radius && pass(x, y, 15) && blocker(hero, x * 2, y * 2) == null) {
                    hero.x = x * 2; hero.y = y * 2; hero.oldX = hero.x; hero.oldY = hero.y; hero.movedAt = 0; hero.resetMotion(); gatherParty();
                    lastHeroCamX = Float.NaN;
                    return;
                }
    }

    void showIssues() {
        StringBuilder s = new StringBuilder();
        int n = 0;
        for (Map.Entry<String, Integer> e : issues.entrySet()) { if (n++ == 60) { s.append("…"); break; } s.append(e.getKey()).append(e.getValue() > 1 ? " ×" + e.getValue() : "").append('\n'); }
        JSONObject spec = issues.isEmpty()
            ? WebSheet.notice("success", T("Todo en orden", "All good"), T("Ninguna instrucción de esta partida se ha aproximado ni omitido.", "No instruction in this session was approximated or skipped."), null, T("ok|Cerrar|primary", "ok|Close|primary"))
            : WebSheet.notice("warning", T("Estado de compatibilidad", "Compatibility status"),
                AppLanguage.format("Avisos en esta sesión: %1$d. Wolfrium sigue el comportamiento del Game.exe original; estos puntos aún se aproximan.",
                    "Warnings in this session: %1$d. Wolfrium follows the original Game.exe; these points are still approximated.", issues.size()),
                s.toString().trim(), T("ok|Cerrar|primary", "ok|Close|primary"));
        try { spec.put("dismissible", true).put("traceOpen", true).put("traceLabel", T("Avisos", "Warnings")); } catch (Exception ignored) {}
        sheet.show(spec, a -> immersive());
    }

    @Override public void onWindowFocusChanged(boolean focus) {
        super.onWindowFocusChanged(focus);
        if (focus) { immersive(); if (game != null) game.invalidate(); }
        // A dialog or another window can take the finger's UP event; release everything so no button stays held.
        else { if (pad != null) pad.reset(); input.releaseKeys(); if (game != null) game.invalidate(); }
    }
    @Override protected void onPause() {
        super.onPause();
        paused = true; heldX = heldY = 0; input.releaseKeys();
        ErrorLog.notes(issues);
        if (pad != null) pad.reset();
        android.view.Choreographer.getInstance().removeFrameCallback(tick);
        for (MediaPlayer p : tracks()) if (p.isPlaying()) p.pause();
        movies.pause();
    }
    @Override protected void onResume() {
        super.onResume();
        // A 60 Hz panel mode keeps one presentation deadline per WOLF tick.
        // Request it for this game window only. Do not switch resolution.
        android.view.Display panel = getWindowManager().getDefaultDisplay();
        android.view.Display.Mode current = panel.getMode();
        for (android.view.Display.Mode mode : panel.getSupportedModes()) {
            if (mode.getPhysicalWidth() == current.getPhysicalWidth() &&
                mode.getPhysicalHeight() == current.getPhysicalHeight() &&
                Math.abs(mode.getRefreshRate() - 60f) < 0.1f) {
                android.view.WindowManager.LayoutParams lp = getWindow().getAttributes();
                lp.preferredDisplayModeId = mode.getModeId();
                lp.preferredRefreshRate = 60f;
                getWindow().setAttributes(lp);
                break;
            }
        }
        paused = false; clock.reset(); speedLog.reset();
        if (game != null) game.invalidate();
        for (MediaPlayer p : tracks()) {
            boolean once = p == music && musicLoop.once || p == ambience && ambienceLoop.once;
            for (BackSound b : backChannels.values()) once |= p == b.now && b.loop.once;
            if (!(once && p.getCurrentPosition() >= p.getDuration())) p.start(); // start() would repeat one that ended
        }
        if (game != null && !manualFrames) {
            android.view.Choreographer choreographer = android.view.Choreographer.getInstance();
            choreographer.removeFrameCallback(tick);
            choreographer.postFrameCallback(tick);
        }
    }
    @Override protected void onDestroy() { destroyed = true; if (ErrorLog.asks(scene)) ErrorLog.playing(null, null); handler.removeCallbacksAndMessages(null); movies.close(); for (MediaPlayer p : tracks()) release(p); if (sounds != null) sounds.release(); if (speech != null) speech.shutdown(); super.onDestroy(); }

    // ---------------------------------------------------------------- rendering

    /** Part of the step under way already walked (1 when standing), from the units left to the target. */
    /** Interpolated position in tiles. */
    float tileX(Actor a) { sync(a); return a.ux / (4f * TS); }
    float tileY(Actor a) { sync(a); return a.uy / (4f * TS); }
    float heroX() { return tileX(hero); }
    float heroY() { return tileY(hero); }
    // Scroll Screen (281): what is left to move, in pixels, and the pixels of each frame (2.22 FUN_0044ad40, FUN_0044b650).
    // The camera itself moves, held by the map edges, and what is left counts down even there. The lock only stops the
    // camera from following the hero: a running scroll ends its way (sys104-*, map "written").
    float scrollLeftX, scrollLeftY, scrollRateX, scrollRateY;
    long scrollEnd;
    boolean scrollLocked;
    /** A hero transfer (130), even on the current map, puts the camera on the hero (2.22 FUN_00444820); a running 281 goes
     * on from there with what it had left, two parts of it by the next frame (2.29 and 3.69). */
    void recenterAfterTransfer() { scrollLocked = false; lastHeroCamX = Float.NaN; scrollTwice = true; }
    private boolean scrollTwice;
    void scrollAgain() {
        if (!scrollTwice) return;
        scrollTwice = false; syncCamera(); scrollStep();
    }

    private void scrollStep() {
        float x = scrollPart(scrollLeftX, scrollRateX), y = scrollPart(scrollLeftY, scrollRateY);
        if (x == 0 && y == 0) return;
        scrollLeftX -= x; scrollLeftY -= y;
        camBaseX = holdX(camBaseX + x); camBaseY = holdY(camBaseY + y);
        // Going left or up on a map that wraps the camera stays inside it, so "back to the hero" near its first edge then goes
        // the long way round; going right or down it does not (2.22 FUN_0044a0d0, FUN_0044a170). In WOLF 3 it is always inside.
        if (loopX && x < 0) camBaseX = wrapped(camBaseX, mapW * TS);
        if (loopY && y < 0) camBaseY = wrapped(camBaseY, mapH * TS);
        keepInside();
    }
    private void keepInside() {
        if (loopX && compatibility.wolf3Format) camBaseX = wrapped(camBaseX, mapW * TS);
        if (loopY && compatibility.wolf3Format) camBaseY = wrapped(camBaseY, mapH * TS);
    }
    private static float scrollPart(float left, float rate) { return left < 0 ? Math.max(left, -rate) : Math.min(left, rate); }
    private static float wrapped(float v, int size) { return v - size * (float) Math.floor(v / size); }

    float heroCameraX() { return heroX() * TS + TS / 2f - SW / 2f; }
    float heroCameraY() { return heroY() * TS + TS / 2f - SH / 2f; }
    // The scroll offset is drawn rounded down (2.2961 and 3.691).
    /**
     * Camera that follows the hero (2.2961 and 3.691): each frame it moves
     * with the hero only while the hero walks away from the screen centre; walking toward the centre leaves it still. It stays inside the map. A 281 move runs as an offset on top, drawn rounded down.
     */
    /** The cells of the map file, without the changes of 242. */
    int[] mapCells() throws JSONException {
        if (!map.optBoolean("tilesAbsent")) return ints(map.getJSONArray("tiles"));
        int[] none = new int[mapW * mapH * layers]; java.util.Arrays.fill(none, 100000); return none;
    }
    int[] tilesetFlags(int id) throws JSONException { return ints(tilesets.getJSONObject(id).getJSONArray("passability")); }
    static int[] ints(JSONArray a) throws JSONException {
        int[] out = new int[a.length()];
        for (int i = 0; i < out.length; i++) out[i] = a.optInt(i);
        return out;
    }
    /** The camera of a save: it stays there until the hero walks it away. */
    void placeCamera(float x, float y, boolean locked) {
        lastHeroCamX = heroCameraX(); lastHeroCamY = heroCameraY();
        scrollLeftX = scrollLeftY = 0; scrollEnd = frameCount;
        camBaseX = loopX ? nearCamera(x, lastHeroCamX, mapW * TS) : x; camBaseY = loopY ? nearCamera(y, lastHeroCamY, mapH * TS) : y; scrollLocked = locked;
    }

    float camBaseX, camBaseY, lastHeroCamX = Float.NaN, lastHeroCamY;
    void syncCamera() {
        if (!Float.isNaN(lastHeroCamX)) return;
        camBaseX = holdX(lastHeroCamX = heroCameraX()); camBaseY = holdY(lastHeroCamY = heroCameraY()); keepInside();
    }
    void followCamera() {
        syncCamera();
        scrollAgain();
        scrollStep();
        float hx = heroCameraX(), hy = heroCameraY(), cx = cameraX(), cy = cameraY();
        float dx = hx - lastHeroCamX, dy = hy - lastHeroCamY;
        if (scrollLocked) { lastHeroCamX = hx; lastHeroCamY = hy; return; }
        // It moves by the hero's step when, after the step and in whole pixels rounded down, the hero is past the centre
        // in the direction of the step (2.2961: a hero at half pixels leaves the camera half a pixel behind).
        float ax = loopX ? nearCamera(cx, hx, mapW * TS) : cx, ay = loopY ? nearCamera(cy, hy, mapH * TS) : cy;
        if (dx > 0 ? Math.floor(hx) > Math.floor(ax) : dx < 0 && Math.floor(hx) < Math.floor(ax)) {
            camBaseX = holdX(cx + dx);
        }
        if (dy > 0 ? Math.floor(hy) > Math.floor(ay) : dy < 0 && Math.floor(hy) < Math.floor(ay)) {
            camBaseY = holdY(cy + dy);
        }
        lastHeroCamX = hx; lastHeroCamY = hy; keepInside();
    }
    /** Pixels that the painting under way is behind the camera (Between); 0 outside of it. */
    private int backX, backY;
    /** The map is drawn at the camera rounded down (2.2961 and 3.691 with the hero at half pixels). */
    int drawCameraX() { int v = (int) Math.floor(cameraX()) - backX; return loopX ? shownCamera(v, mapW * TS, SW) : v; }
    int drawCameraY() { int v = (int) Math.floor(cameraY()) - backY; return loopY ? shownCamera(v, mapH * TS, SH) : v; }
    /** On a map that wraps: inside the map in WOLF 3, from half a screen before it in WOLF 2 (camera-*, scroll-*). */
    private int shownCamera(int v, int size, int screen) { v = Math.floorMod(v, size); return !compatibility.wolf3Format && v >= size - screen / 2 ? v - size : v; }
    static float clampCamera(float v, float max) { return Math.max(0, Math.min(v, max)); }
    float holdX(float v) { return loopX ? v : clampCamera(v, mapW * TS - SW); }
    float holdY(float v) { return loopY ? v : clampCamera(v, mapH * TS - SH); }
    /** A camera kept or written: on a map that wraps, the copy nearest to the hero, whom it follows from there. */
    private static float nearCamera(float v, float hero, int size) { return v - size * Math.round((v - hero) / size); }
    float cameraX() { syncCamera(); return holdX(camBaseX); }
    float cameraY() { syncCamera(); return holdY(camBaseY); }

    /** 281: low nibble 0 move by args[1..2] tiles, 1 back to hero, 2 lock, 3 unlock; bits 4-7 speed, bit 8 wait, bit 9 pixel units. */
    @Override public int scroll(int flags, int dx, int dy) {
        int op = CommandOptions.scrollOperation(flags), unit = CommandOptions.scrollUnit(flags, TS);
        float ddx, ddy;
        if (op == 0) { ddx = dx * unit; ddy = dy * unit; }
        else if (op == 1) { ddx = holdX(heroCameraX()) - cameraX(); ddy = holdY(heroCameraY()) - cameraY(); }
        else if (op == 2) { syncCamera(); scrollLocked = true; return 0; }
        else if (op == 3) { scrollLocked = false; return 0; }
        else { approximate(281, "Desplazamiento de pantalla " + op); return 0; }
        scrollLocked = false;
        syncCamera(); scrollLeftX = ddx; scrollLeftY = ddy;
        scrollRateX = CommandOptions.scrollRate(flags, ddx, ddy);
        scrollRateY = CommandOptions.scrollRate(flags, ddy, ddx);
        int frames = Math.max(CommandOptions.scrollFrames(flags, ddx, scrollRateX), CommandOptions.scrollFrames(flags, ddy, scrollRateY));
        // An instant one too is on the screen from the next frame: until then another 281 starts from the camera of
        // before and replaces it, and its wait takes one frame (2.29 and 3.69).
        if (CommandOptions.scrollInstant(flags)) { frames = 1; scrollRateX = Math.abs(ddx); scrollRateY = Math.abs(ddy); }
        scrollEnd = frameCount + frames * FrameStep.step; // a scroll moves the same on every turn
        return CommandOptions.scrollWait(flags) ? frames * FrameStep.step : 0;
    }

    /**
     * Character pattern: walking alternates 0/2 per step with 1 in the second half (tied to move speed);
     * idle animation cycles 1,2,1,0 at the page's animation frequency.
     */
    class GameView extends View implements GroundWindow.Target {
        final Paint paint = new Paint(); final Rect src = new Rect(); final RectF dst = new RectF();
        final java.util.regex.Pattern fontSize = java.util.regex.Pattern.compile("\\\\f\\[(\\d+)\\]");
        /** Horizontal and vertical zoom of the game image (equal unless the player picked "Estirar"). */
        float scale = 1, scaleY = 1, offsetX, offsetY;
        /** "Suavizado" (options): every bitmap drawn filtered; null keeps the original sharp pixels. */
        android.graphics.DrawFilter smooth;

        GameView() { super(MainActivity.this); setContentDescription("Pantalla del juego"); paint.setFilterBitmap(false); setFocusable(true); applyFilter(); }

        @Override protected void onSizeChanged(int w, int h, int ow, int oh) { relayout(); }

        /** Fit (largest whole image), pixel-exact (largest whole multiple) or stretch (fills the screen). */
        void relayout() {
            int w = getWidth(), h = getHeight();
            if (w <= 0 || h <= 0) return;
            String mode = display == null ? "fit" : display.getString("scale", "fit");
            scale = Math.min(w / (float) SW, h / (float) SH);
            if ("integer".equals(mode) && scale >= 1) scale = (float) Math.floor(scale);
            scaleY = scale;
            if ("stretch".equals(mode)) { scale = w / (float) SW; scaleY = h / (float) SH; }
            offsetX = (w - SW * scale) / 2; offsetY = (h - SH * scaleY) / 2;
            pad.layout(w, h, offsetX, offsetX + SW * scale);
            invalidate();
        }

        void applyFilter() {
            smooth = display != null && display.getBoolean("smooth", false) ? new android.graphics.PaintFlagsDrawFilter(0, Paint.FILTER_BITMAP_FLAG) : null;
            invalidate();
        }

        /** View coordinates to game pixels, or null outside the game image. */
        float[] toGame(float x, float y) {
            float gx = (x - offsetX) / scale, gy = (y - offsetY) / scaleY;
            return gx < 0 || gy < 0 || gx > SW || gy > SH ? null : new float[]{gx, gy};
        }

        @Override public boolean onTouchEvent(MotionEvent e) { boolean used = pad.touch(e); invalidate(); return used; }

        void blit(Canvas c, Bitmap b, int sx, int sy, int sw, int sh, float x, float y, float w, float h) {
            if (b == null || sx < 0 || sy < 0 || sx + sw > b.getWidth() || sy + sh > b.getHeight()) return;
            src.set(sx, sy, sx + sw, sy + sh); dst.set(x, y, x + w, y + h); c.drawBitmap(b, src, dst, paint);
        }

        void tile(Canvas c, int id, float x, float y, JSONObject ts) throws Exception {
            int h = TS / 2;
            if (id < 100000) { Bitmap b = bitmap(ts.getString("base")); if (b != null) blit(c, b, (id % 8) * TS, (id / 8) * TS, TS, TS, x, y, TS, TS); return; }
            int index = id / 100000 - 2;
            if (index < 0 || index >= 31) return;
            Bitmap b = bitmap(ts.getJSONArray("auto").getString(index));
            if (b == null) return;
            if (buildingGround && b.getWidth() / TS > 1)
                groundWindow.animated.set((int)(y/TS)*groundWindow.cols+(int)(x/TS));
            int anim = (int) (animationClock / 240) % Math.max(1, b.getWidth() / TS), modes = id % 10000;
            for (int q = 0, divisor = 1000; q < 4; q++, divisor /= 10)
                blit(c, b, anim * TS + (q % 2) * h, (modes / divisor % 10) * TS + (q / 2) * h, h, h, x + (q % 2) * h, y + (q / 2) * h, h, h);
        }

        /** The feet of a character on the screen and the map's zoom (see Pictures.Env.feet). */
        float[] feet(int id, boolean ground) {
            Actor a = id == -2 ? hero : id <= -3 && id >= -7 ? party[-3 - id] : actors.get(id);
            if (a == null) return null;
            int[] shake = shaken(a);
            float x = SpriteLayout.snap(drawX(a) * TS + shake[0]) + TS / 2 - drawCameraX() + shakeX.pixels(TS);
            float y = SpriteLayout.snap(drawY(a) * TS + shake[1] - (ground ? 0 : a.elevation(TS))) + TS - drawCameraY() + shakeY.pixels(TS);
            float zoom = zoomFrom + (zoomTo - zoomFrom) * zoomT();
            if (drawingMap) return new float[]{x, y, 1, zoom <= 0 ? 1 : 1 / zoom}; // this canvas is enlarged later as a whole
            return new float[]{x + (int) ((x - zoomCx) * (zoom - 1)), y + (int) ((y - zoomCy) * (zoom - 1)), zoom, 1};
        }
        private boolean drawingMap;

        /** The pictures that go with a character, over the map being drawn: the zoom of the map enlarges them too, unless they say no. */
        private void linked(Canvas c, Actor a, int layer) {
            if (pics.links.isEmpty()) return;
            c.save();
            drawingMap = true;
            try { screenCorner(c); pics.drawLinked(c, a.id, layer, frameCount, ui); } finally { drawingMap = false; c.restore(); }
        }
        private void screenCorner(Canvas c) { c.translate(drawCameraX() - shakeX.pixels(TS), drawCameraY() - shakeY.pixels(TS)); }
        /** What follows goes through the screen mask (290 target 3), on the map's canvas. */
        private void masked(Canvas c) {
            int x = drawCameraX() - shakeX.pixels(TS), y = drawCameraY() - shakeY.pixels(TS);
            c.translate(x, y); pics.mask.size(SW, SH); pics.mask.clip(c); c.translate(-x, -y);
        }

        void sprite(Canvas c, Actor actor, String name, float x, float y, int direction, int pattern, int alpha, boolean moving) throws Exception {
            if (actor.masked) {
                c.save();
                try { masked(c); sheets(c, actor, name, x, y, direction, pattern, alpha, moving); } finally { c.restore(); }
            } else sheets(c, actor, name, x, y, direction, pattern, alpha, moving);
        }
        private void sheets(Canvas c, Actor actor, String name, float x, float y, int direction, int pattern, int alpha, boolean moving) throws Exception {
            if (shadowPass != 1) linked(c, actor, 0);
            boolean more = actor.layers != null && shadowPass != 1;
            if (more) for (String under : actor.layers.headMap(0).values()) sheet(c, actor, under, x, y, direction, pattern, alpha, moving, false);
            sheet(c, actor, name, x, y, direction, pattern, alpha, moving, true);
            if (more) for (String over : actor.layers.tailMap(1).values()) sheet(c, actor, over, x, y, direction, pattern, alpha, moving, false);
            if (shadowPass != 1) linked(c, actor, 1);
        }
        private void sheet(Canvas c, Actor actor, String name, float x, float y, int direction, int pattern, int alpha, boolean moving, boolean main) throws Exception {
            Bitmap b = bitmap(name);
            if (b == null) return;
            SpriteLayout layout = sheetLayout(name);
            int cw = b.getWidth() / layout.columns(), ch = b.getHeight() / layout.rows();
            int cell = layout.cell(direction, pattern, moving) - 1, row = cell / layout.columns(), column = cell % layout.columns();
            if (row >= layout.rows()) return; // past the last cell of the sheet
            int opacity = actor.drawOpacity(alpha, frameCount), blend = actor.page == null ? 0 : actor.page.optInt("blend");
            boolean sunk = onBush(actor);
            // System variable 34 lifts every sheet and its shadow, not the chip events; 2.29 ignores it.
            if (compatibility.wolf3Format) y += Math.max(1 - TS, Math.min(0, memory.get(9000034, eventCtx(-1)))) / (float) TS;
            float left = SpriteLayout.snap(x * TS), foot = SpriteLayout.snap((y + actor.elevation(TS) / (float) TS) * TS) + TS;
            if (shadowPass != 2 && main) shadow(c, actor, left + TS / 2, foot, direction, pattern, sunk ? opacity / 3 : opacity, blend);
            if (shadowPass == 1) return;
            paint.setAlpha(opacity);
            ColorFilter previous = paint.getColorFilter();
            float flash = WolfEffects.characterFlash(actor.flashDuration, FrameStep.turns(frameCount - actor.flashStart));
            float blink = actor.blinkKind == 2 ? WolfEffects.characterBlinkA(actor.blinkInterval, FrameStep.turns(frameCount - actor.blinkStart))
                : actor.blinkKind == 3 ? WolfEffects.characterBlinkB(actor.blinkInterval, FrameStep.turns(frameCount - actor.blinkStart)) : 0;
            if (flash != 0 || blink != 0) {
                ColorMatrix color = new ColorMatrix();
                color.setScale(WolfEffects.colorScale(100 + actor.flashRgb[0] * flash + actor.blinkRgb[0] * blink) * screenTone.multiply(0, frameCount),
                    WolfEffects.colorScale(100 + actor.flashRgb[1] * flash + actor.blinkRgb[1] * blink) * screenTone.multiply(1, frameCount),
                    WolfEffects.colorScale(100 + actor.flashRgb[2] * flash + actor.blinkRgb[2] * blink) * screenTone.multiply(2, frameCount), 1);
                paint.setColorFilter(SceneProbe.filter(color));
            }
            left += SpriteLayout.left(TS, cw, choiceScale());
            float top = SpriteLayout.snap(y * TS) + SpriteLayout.top(TS, ch);
            int low = sunk ? Math.min(ch, TS / 2) : 0;
            blended(c, blend, true, left, top, cw, ch);
            blit(c, b, column * cw, row * ch, cw, ch - low, left, top, cw, ch - low);
            if (low > 0) { // the feet in the bush: the lowest half tile at a third
                paint.setAlpha(opacity / 3);
                blit(c, b, column * cw, row * ch + ch - low, cw, low, left, top + ch - low, cw, low);
            }
            blended(c, blend, false, left, top, cw, ch);
            paint.setColorFilter(previous);
            paint.setAlpha(255);
        }

        /** The page's drawing mode for what follows: 1 add, 2 subtract, 3 multiply (2.22 FUN_004bd8e0). */
        private void blended(Canvas c, int blend, boolean on, float x, float y, float w, float h) {
            if (blend < 1 || blend > 3) return;
            if (blend == 2) { // subtracting is adding to the inverted ground
                x = (float) Math.floor(x); y = (float) Math.floor(y);
                c.save(); c.translate(x, y); pics.invert(c, w + 1, h + 1); c.restore();
            }
            if (!on) paint.setXfermode(null);
            else if (blend == 3 && Build.VERSION.SDK_INT >= 29) paint.setBlendMode(BlendMode.MULTIPLY);
            else paint.setXfermode(blend == 3 ? SceneProbe.MULTIPLY : SceneProbe.ADD);
        }

        /** The feet on a "half translucent" chip: both halves on one layer, not in the air (2.22 FUN_004bf9b0). */
        private boolean onBush(Actor a) {
            if (a.jump.active() || a.height > 0) return false;
            int y = a.y + 1 >> 1, x = a.x >> 1, x1 = a.x + 1 >> 1;
            x = cellX(x); x1 = cellX(x1); y = cellY(y);
            if (x < 0 || y < 0 || x1 >= mapW || y >= mapH) return false;
            for (int l = Math.min(layers, 3) - 1; l >= 0; l--) {
                int one = tileData[l * mapW * mapH + x * mapH + y], two = tileData[l * mapW * mapH + x1 * mapH + y];
                if (!TileRules.empty(one) && !TileRules.empty(two) && (TileRules.flag(one, tileFlags, tileBase) & TileRules.flag(two, tileFlags, tileBase) & 0x40) != 0) return true;
            }
            return false;
        }

        /** The image of SysDB type 9 under the feet; it stays on the ground and shrinks with the height (2.22 FUN_004bd8e0). */
        private void shadow(Canvas c, Actor a, float middle, float foot, int direction, int pattern, int opacity, int blend) throws Exception {
            if (config.optInt("shadows") != 1) return;
            int n = shadowOf(a);
            JSONArray list = rows(9);
            if (n < 0 || n >= list.length() || opacity <= 0) return;
            String name = list.optJSONArray(n) == null ? "" : list.optJSONArray(n).optString(0);
            Bitmap b = name.isEmpty() ? null : bitmap(name);
            if (b == null) return;
            SpriteLayout cut = sheetLayout("");
            int w = b.getWidth() / cut.columns(), h = b.getHeight() / 4;
            int cell = Math.max(0, Math.min(cut.columns() * 4 - 1, cut.cell(direction, pattern, true) - 1)), half = w / 2;
            int lift = Math.max(0, a.height), side = Math.min(half * 4 / 5, lift / 4), end = Math.min(half / 2, lift / 8);
            float left = middle - half + side, top = foot - h + end;
            paint.setAlpha(opacity);
            float wide = 2 * (half - side), high = foot - end - top;
            blended(c, blend, true, left, top, wide, high);
            blit(c, b, cell % cut.columns() * w, cell / cut.columns() * h, w, h, left, top, wide, high);
            blended(c, blend, false, left, top, wide, high);
        }

        void drawActor(Canvas c, Actor a, JSONObject ts) throws Exception {
            JSONObject p = a.page;
            // An event without an active page still exists: a sprite set by a route is drawn (Yukino's intro gives
            // the park's Ev13 Shuuhei, whose page needs later-game variables, a sprite and moves it; PC shows him).
            if (a.erased || p == null && (a.graphic == null || a.graphic.isEmpty()) && !pics.linked(a.id)) return;
            int[] shake = shaken(a);
            float x = drawX(a) + shake[0] / (float) TS, y = drawY(a) + shake[1] / (float) TS;
            // Half-tile flags 64/128 move the event when it is placed (SpriteLayout.placement), not the drawing.
            y -= a.elevation(TS) / (float) TS;
            String graphic = graphicOf(a);
            if (!graphic.isEmpty() || p == null || p.getLong("chip") == NO_CHIP) {
                sprite(c, a, graphic, x, y, a.direction, pose(a), a.opacity, drawnWalking(a));
            } else if (shadowPass != 1) {
                if (a.masked) { c.save(); masked(c); }
                linked(c, a, 0);
                // Map event graphic chip is a zero-based BaseChip cell, as are decoded map tile cells.
                // tileBase is the offset in chip commands/queries, not in this stored graphic index.
                // It takes the opacity, the page's mode and the bush like a sheet, but casts no shadow.
                float left = SpriteLayout.snap(x * TS), top = SpriteLayout.snap(y * TS);
                int opacity = a.drawOpacity(a.opacity, frameCount), blend = p.optInt("blend"), low = onBush(a) ? TS / 2 : 0;
                blended(c, blend, true, left, top, TS, TS);
                paint.setAlpha(opacity);
                if (low == 0) tile(c, p.getInt("chip"), left, top, ts);
                else for (int part = 0; part < 2; part++) {
                    c.save();
                    c.clipRect(left, part == 0 ? top : top + TS - low, left + TS, part == 0 ? top + TS - low : top + TS);
                    if (part == 1) paint.setAlpha(opacity / 3);
                    tile(c, p.getInt("chip"), left, top, ts);
                    c.restore();
                }
                paint.setAlpha(255);
                blended(c, blend, false, left, top, TS, TS);
                linked(c, a, 1);
                if (a.masked) c.restore();
            }
        }

        void drawDialogs(Canvas c) {
            ui.paint.setTextSize(ui.font);
            if (message != null && msgLayout != null) {
                // Text only, at system variables 1/2; the pause cursor (upper-center) at 5/6 once typing stops.
                Memory.Ctx ctx = eventCtx(-1);
                // Sys1/2 = -1 restore the player defaults, even for a short message.
                boolean modern = editor35() && "wolf3".equals(config.optString("formatFamily"));
                float ox = msgX != -1 ? msgX : modern ? SW / 40 : TS / 2;
                float oy = msgY != -1 ? msgY : modern ? SH * 19 / 30 : TS * 19 / 2;
                int hinting = ui.paint.getHinting();
                if (msgLayout.doubledSegoe) ui.paint.setHinting(Paint.HINTING_OFF);
                try {
                    WolfText.draw(c, msgLayout, msgShown, ox, oy, ui.paint, textEnv, 255);
                } finally {
                    if (msgLayout.doubledSegoe) ui.paint.setHinting(hinting);
                }
                if (msgPaused || msgDone() && !choiceJoined()) {
                    int px = memory.get(9000005, ctx), py = memory.get(9000006, ctx);
                    float cx = px == -1 ? ox + msgLayout.width / 2 : px;
                    float cy = py == -1 ? oy + msgLayout.height + 4 : compatibility.pauseTop(oy, py, SH);
                    ui.pauseIcon(c, cx, cy + (ui.pause == null ? 0 : ui.pause.getHeight() / Math.max(1, ui.pauseFrames)), frameCount);
                }
            }
            // The frame fades in; the options appear at once after the wait, the cursor with the finished frame.
            if (choiceItems != null && choiceOpen) {
                RectF r = choiceRect();
                boolean text = choiceDelay == 0, cursor = !choiceFramed || choiceOpacity == 255;
                if (choiceFramed && choiceOpacity > 0) {
                    int layer = choiceOpacity == 255 ? 0 : c.saveLayerAlpha(r.left - 4, r.top - 4, r.right + 4, r.bottom + 4, choiceOpacity);
                    ui.window(c, r.left, r.top, r.width(), r.height());
                    if (choiceOpacity < 255) c.restoreToCount(layer);
                }
                if (compatibility.classicChoices) {
                    float tx = r.left + 14, ty = r.top + choiceTextTop();
                    if (cursor) ui.cursor(c, tx - 4, ty + choiceRow(choiceIndex) - 2, r.width() - 22, choiceRowHeight(choiceIndex) + 3, frameCount);
                    if (text) WolfText.draw(c, choiceText(), 9999, tx, ty, ui.paint, textEnv, 255);
                } else if (choiceLayout3()) {
                    // 3.69 FUN_00968d60: the cursor covers the option's row (font high) plus min(Sys26, 4) / scale at the
                    // sides and 3 / scale above and below (Chamber 3.271: 2 and 1 units; Vampire Diary 3.248: 4 and 3 px).
                    int mx = choiceMargin(26), my = choiceMargin(27), s = choiceScale(), cx = Math.min(mx, 4) / s, cy = 3 / s;
                    float tx = r.left + mx, ty = r.top + my, tw = r.width() - 2 * mx;
                    if (cursor) ui.cursor(c, tx - cx, ty + choiceRow(choiceIndex) - cy, tw + 2 * cx, choiceRowHeight(choiceIndex) + 2 * cy, frameCount);
                    // Chamber 3.271 (Courier New 24 px at 2x): text top 14 px under the frame, baseline 19 px lower.
                    if (text) WolfText.draw(c, choiceText(), 9999, tx, ty, ui.paint, textEnv, 255);
                } else if (smallWolf2Choices()) {
                    if (cursor) ui.cursor(c, r.left + 7, r.top + 7 + choiceRow(choiceIndex), r.width() - 14, choiceRowHeight(choiceIndex) + 2, frameCount);
                    if (text) WolfText.draw(c, choiceText(), 9999, r.left + 9, r.top + 8, ui.paint, textEnv, 255);
                } else {
                    if (cursor) ui.cursor(c, r.left + 12, r.top + CHOICE_TOP + choiceRow(choiceIndex), r.width() - 23, choiceRowHeight(choiceIndex) + ui.line - ui.font, frameCount);
                    // Baseline: glyphs centred in the cursor row (PC: 29 px text, 36 px row, baseline 25 px down).
                    if (text) WolfText.draw(c, choiceText(), 9999, r.left + CHOICE_LEFT, r.top + CHOICE_TOP + (ui.line - ui.font) / 2f, ui.paint, textEnv, 255);
                }
            }
        }

        /** How far behind the present turn the next painting is, 0 to 1 (Between), and the one under way. */
        float behind;
        private float painted;

        @Override protected void onDraw(Canvas c) {
            long beforeDraw = System.nanoTime();
            super.onDraw(c);
            // Painted for another reason than present() (a touch, the system): what shows now was not compared.
            if (behind > 0) { // between two turns: the next one is always painted
                knownMap = shownScene = 0;
                int x = cameraBack(true, behind), y = cameraBack(false, behind);
                backX = x; backY = y; pics.behind = painted = behind;
                try { drawGame(c); } finally { backX = backY = 0; pics.behind = painted = 0; }
            } else {
                if (knownMap == 0) { mapWait = sceneWait = 0; unchanged(); }
                drawGame(c);
            }
            pad.draw(c);
            long drawn = System.nanoTime() - beforeDraw;
            draws++; drawNs += drawn; speedLog.drew(drawn);
        }

        void drawGame(Canvas c) {
            if (transition.frozen && !transition.running && frozenScreen != null) {
                c.drawBitmap(frozenScreen, 0, 0, null);
                return;
            }
            if (transition.toBlack(frameCount)) c.drawColor(Color.BLACK);
            else drawScene(c);
            int opacity = transition.opacity(frameCount);
            boolean black = transition.fromBlack(frameCount);
            if (transition.running && opacity > 0 && (black || frozenScreen != null))
                TransitionPainter.drawFrozen(c, frozenScreen, transitionMask, opacity, black,
                        SW, SH, offsetX, offsetY, scale, scaleY);
        }

        /** Current screen at the game's resolution (177 still scene, 1000 screenshots); null before layout. */
        /** For <SCREENSHOT> and <MAP_SCREENSHOT>, at the size of the player's surface. */
        Bitmap captureSurface(boolean mapOnly) {
            int factor = choiceScale(), w = SW * factor, h = SH * factor;
            Bitmap out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
            if (buffer == null || buffer.getWidth() != w || buffer.getHeight() != h) return out;
            Canvas c = new Canvas(out);
            c.scale(factor, factor);
            pics.rasterScale = factor;
            boolean gpu = mapOnGpu;
            mapOnGpu = false;
            try {
                mapLayer(bufferCanvas); knownMap = drawnMap = shownScene = 0;
                if (mapOnly) {
                    float zoom = zoomFrom + (zoomTo - zoomFrom) * zoomT();
                    c.scale(zoom, zoom, zoomCx, zoomCy); drawMapLayer(c);
                } else composeScene(c);
            } finally { mapOnGpu = gpu; }
            return out;
        }

        Bitmap captureGameScreen() {
            Bitmap view = captureScene();
            if (view == null) return null;
            Bitmap out = Bitmap.createBitmap(SW, SH, Bitmap.Config.ARGB_8888);
            Canvas c = new Canvas(out);
            c.scale(1f / scale, 1f / scaleY); c.translate(-offsetX, -offsetY);
            c.drawBitmap(view, 0, 0, new Paint(Paint.FILTER_BITMAP_FLAG));
            view.recycle();
            return out;
        }

        /** Current screen in view pixels (for Prepare Transition); null before the view is laid out. */
        Bitmap captureScene() {
            if (getWidth() <= 0 || getHeight() <= 0) return null;
            Bitmap b = Bitmap.createBitmap(getWidth(), getHeight(), Bitmap.Config.ARGB_8888);
            Canvas c = new Canvas(b);
            // Half way through a frame this leaves in the map buffer, which the view still shows, a moment of its own.
            knownMap = shownScene = 0;
            drawGame(c);
            return b;
        }

        /** Tiles, characters and pictures below them, with the screen colour, at the game's resolution. False if it failed. */
        boolean mapLayer(Canvas c) {
            boolean whole = true;
            int saves = c.getSaveCount();
            // Screen colour (ScreenTone, measured): below 100 multiplies the map layer only (tiles and characters,
            // through `paint` in drawMap); above 100 adds to everything drawn so far (background, map, negative pictures).
            boolean dark = screenTone.multiplies(frameCount);
            if (dark && !compatibility.sceneTone) {
                ColorMatrix m = new ColorMatrix();
                m.setScale(screenTone.multiply(0, frameCount), screenTone.multiply(1, frameCount), screenTone.multiply(2, frameCount), 1);
                paint.setColorFilter(SceneProbe.filter(m));
            }
            if (stillScene != null) { c.drawBitmap(stillScene, 0, 0, null); paint.setColorFilter(null); }
            else try { drawMap(c); } catch (Exception ex) { whole = false; if (c == probe) probe.unknown(); Log.e(TAG, "Draw map", ex); ErrorLog.add("Dibujo", "Mapa", ex); }
            // The buffer's canvas lives on: a map that failed half way must not leave it moved for the next frames.
            finally { paint.setColorFilter(null); c.restoreToCount(saves); }
            if (dark && compatibility.sceneTone) {
                Paint shade = new Paint();
                shade.setColor(Color.rgb(Math.round(255 * screenTone.multiply(0, frameCount)), Math.round(255 * screenTone.multiply(1, frameCount)), Math.round(255 * screenTone.multiply(2, frameCount))));
                shade.setXfermode(SceneProbe.MULTIPLY);
                c.drawRect(0, 0, SW, SH, shade);
            }
            if (screenTone.adds(frameCount)) {
                Paint add = new Paint();
                add.setColor(Color.rgb(Math.round(screenTone.add(0, frameCount)), Math.round(screenTone.add(1, frameCount)), Math.round(screenTone.add(2, frameCount))));
                add.setXfermode(SceneProbe.ADD);
                c.drawRect(0, 0, SW, SH, add);
            }
            return whole;
        }

        final SceneProbe probe = new SceneProbe();
        /**
         * Numbers of the map on this logic frame, of the one in the buffer, and of the screen shown; 0: not known.
         * knownMap holds only from unchanged() to the painting that follows it, never for a painting between two frames.
         */
        long knownMap, drawnMap, shownScene, lastScene, lastMap, shownPad;
        int groundPaints;
        private int mapWait, mapRuns, sceneWait, sceneRuns, padWait;

        /** After a logic frame: asks for a painting unless it would look the same. */
        void present() { if (unchanged()) knownMap = 0; else invalidate(); }

        /**
         * Whether painting now would give what the screen already shows. The scene runs over a SceneProbe, which is much
         * cheaper than painting. While something keeps moving only one frame in four is compared, so an animated scene
         * does not pay for it. Checked pixel by pixel by
         */
        boolean unchanged() {
            knownMap = 0;
            if (map == null || buffer == null || pad.editing() || transition.running || transition.frozen) { shownScene = 0; return false; }
            if (mapWait > 0) { mapWait--; shownScene = 0; return false; }
            probe.begin(false); probe.known = null;
            mapLayer(probe);
            probe.add(groundPaints);
            long m = probe.end();
            if (m == lastMap) mapRuns = 0; else if (++mapRuns >= 8) mapWait = 3;
            lastMap = knownMap = m;
            if (sceneWait > 0) { sceneWait--; shownScene = 0; return false; }
            probe.begin(isHardwareAccelerated()); probe.known = buffer;
            probe.add(m); probe.add(transition.toBlack(frameCount) ? 1 : 0);
            probe.add(Float.floatToRawIntBits(offsetX)); probe.add(Float.floatToRawIntBits(offsetY));
            probe.add(Float.floatToRawIntBits(scale)); probe.add(Float.floatToRawIntBits(scaleY));
            composeScene(probe);
            long s = probe.end();
            // Touches and settings repaint by themselves; this catches any other change of the buttons once a second.
            boolean padSame = true;
            if (++padWait >= 60) {
                padWait = 0; probe.begin(isHardwareAccelerated()); probe.known = null; pad.draw(probe);
                long p = probe.end(); padSame = p == shownPad; shownPad = p;
            }
            // The pause compares with the last scene seen, not the last one shown: a game that stops moving is noticed again.
            if (s == lastScene) sceneRuns = 0; else if (++sceneRuns >= 8) sceneWait = 3;
            boolean same = s == shownScene;
            lastScene = shownScene = s;
            return same && padSame;
        }

        /** Map, pictures, dialogs and screen effects in view pixels (letterboxed to the game screen). */
        void drawScene(Canvas c) {
            c.drawColor(Color.BLACK);
            if (map == null) return;
            // WOLF's 320x240 mode uses a 640x480 raster. Both negative (map)
            // and positive pictures can be full-resolution artwork at 50% zoom.
            int factor=choiceScale(), rw=SW*factor, rh=SH*factor;
            pics.rasterScale=factor;
            if (buffer == null || buffer.getWidth()!=rw || buffer.getHeight()!=rh) {
                buffer=Bitmap.createBitmap(rw,rh,Bitmap.Config.ARGB_8888);
                bufferCanvas=new Canvas(buffer); drawnMap=0;
                bufferCanvas.scale(factor,factor);
                logicalScreen.set(0,0,SW,SH);
            }
            // The map is a layer of its own: when nothing in it changed (only a text or a picture did) it is kept.
            // On screen the GPU paints it, like the pictures over it. Painted by the CPU, a title with 70 pictures below
            // zero (Succubus Prison: snow, fog, covers) took longer than a frame, and the whole buffer went to the GPU
            // again each time. Captures, Android 9 and a map the GPU cannot take use the buffer, and so does a zoomed
            // screen (290 type 2): the GPU smooths an enlarged layer whatever its paint says, and the zoom keeps hard pixels.
            long beforeMap = System.nanoTime();
            mapOnGpu = Build.VERSION.SDK_INT >= 29 && c.isHardwareAccelerated() && zoomFrom + (zoomTo - zoomFrom) * zoomT() == 1
                && recordMap(rw, rh, factor);
            if (!mapOnGpu && (knownMap == 0 || knownMap != drawnMap)) drawnMap = mapLayer(bufferCanvas) ? knownMap : 0;
            knownMap = 0;
            mapNs += System.nanoTime()-beforeMap;
            // The player composes the frame at the player's raster resolution and scales the finished screen to the window
            // (Aika: a portrait built from a body and face-part pictures shows no seams on PC). Scaling each picture
            // to the view on its own put the parts' edges on different view pixels and let the body show through.
            // On a hardware canvas the scene is recorded into a RenderNode with its own SW x SH layer (GPU), drawn
            // scaled once; software canvases (captures) keep drawing directly.
            if (Build.VERSION.SDK_INT >= 29 && c.isHardwareAccelerated()) {
                if (sceneNode == null) sceneNode = new RenderNode("WolfriumScene");
                if (sceneLayerPaint == null) sceneLayerPaint = new Paint();
                float outX=scale/factor, outY=scaleY/factor;
                sceneLayerPaint.setFilterBitmap(smooth != null || outX != Math.round(outX) || outY != Math.round(outY));
                sceneNode.setUseCompositingLayer(true, sceneLayerPaint);
                sceneNode.setPosition(0, 0, rw, rh);
                RecordingCanvas rc = sceneNode.beginRecording(rw, rh);
                try { rc.scale(factor,factor); composeScene(rc); } finally { sceneNode.endRecording(); }
                c.save();
                c.translate(offsetX, offsetY); c.scale(outX, outY);
                c.drawRenderNode(sceneNode);
                c.restore();
                return;
            }
            c.save();
            try {
                c.translate(offsetX, offsetY); c.scale(scale, scaleY);
                composeScene(c);
            } finally { c.restore(); }
        }

        /** The map layer for the GPU: the same drawing as `buffer`, same size, in a layer that lasts until the map changes. */
        RenderNode mapNode;
        private boolean mapOnGpu;
        /** Number of the map in mapNode, as drawnMap is that of `buffer`. */
        long nodeMap;

        @android.annotation.TargetApi(29) private boolean recordMap(int w, int h, int factor) {
            if (mapNode == null) { mapNode = new RenderNode("WolfriumMap"); mapNode.setUseCompositingLayer(true, null); }
            if (mapNode.getWidth() != w || mapNode.getHeight() != h) { mapNode.setPosition(0, 0, w, h); nodeMap = 0; }
            // Android drops the recording when the game goes to the background.
            if (knownMap != 0 && knownMap == nodeMap && mapNode.hasDisplayList()) return true;
            boolean whole = false;
            RecordingCanvas rc = mapNode.beginRecording(w, h);
            try { rc.scale(factor, factor); whole = mapLayer(rc); } finally { mapNode.endRecording(); }
            nodeMap = whole ? knownMap : 0;
            return whole;
        }

        /** The finished map layer over the whole screen (0..SW, 0..SH), pixel for pixel on the scene. */
        private void drawMapLayer(Canvas c) {
            if (!mapOnGpu || !(c instanceof RecordingCanvas)) {
                // Sys122: a zoomed map is smoothed (official manual); without it the pixels stay hard.
                boolean soft = compatibility.wolf3Format && zoomFrom + (zoomTo - zoomFrom) * zoomT() != 1 && memory.get(9000122, eventCtx(-1)) == 1;
                if (soft) paint.setFilterBitmap(true);
                Bitmap from = buffer;
                // One texel is one game pixel, not half of one as in the doubled surface of a 320x240 game.
                if (soft && buffer.getWidth() > SW) from = Bitmap.createScaledBitmap(buffer, SW, SH, false);
                c.drawBitmap(from, null, logicalScreen, paint);
                if (from != buffer) from.recycle();
                if (soft) paint.setFilterBitmap(false);
                return;
            }
            c.save(); c.scale(SW / (float) mapNode.getWidth(), SH / (float) mapNode.getHeight());
            ((RecordingCanvas) c).drawRenderNode(mapNode);
            c.restore();
        }

        RenderNode sceneNode;
        Paint sceneLayerPaint;

        /** Background, pictures, dialogs and flash in game coordinates (0..SW, 0..SH). */
        void composeScene(Canvas c) {
            c.save();
            try {
                c.clipRect(0, 0, SW, SH);
                if (smooth != null) c.setDrawFilter(smooth);
                float zoom = zoomFrom + (zoomTo - zoomFrom) * zoomT();
                c.save(); c.scale(zoom, zoom, zoomCx, zoomCy);
                drawMapLayer(c); c.restore();
                pics.draw(c, 0, 99999, frameCount, ui);
                drawDialogs(c);
                pics.draw(c, 100000, Integer.MAX_VALUE, frameCount, ui);
                // Flash: the whole screen blends towards the flash colour (positive pictures included).
                TransitionPainter.flash(c, screenTone, frameCount, SW, SH);
            } catch (Exception ex) { if (c == probe) probe.unknown(); Log.e(TAG, "Draw", ex); ErrorLog.add("Dibujo", "Pantalla", ex); } finally { c.setDrawFilter(null); c.restore(); }
        }

        Bitmap buffer;
        final android.graphics.Rect logicalScreen=new android.graphics.Rect();
        Canvas bufferCanvas;
        Bitmap ground;
        MapChips groundMap;
        int groundRevision;
        boolean buildingGround, disableGround;
        GroundWindow groundWindow;
        Canvas groundCanvas, copyTarget;
        JSONObject groundTileset;
        final Paint blackCell = new Paint();

        // Recompose a single cell from black so transparent/animated tiles cannot
        // leave behind pixels from an earlier use of the same slot.
        @Override public void cell(int x,int y,int sx,int sy) throws Exception {
            int px=sx*TS, py=sy*TS;
            groundPaints++;
            groundCanvas.drawRect(px,py,px+TS,py+TS,blackCell);
            int index=cellX(x)*mapH+cellY(y);
            for(int l=0;l<layers;l++,index+=mapW*mapH)
                tile(groundCanvas,tileData[index],px,py,groundTileset);
        }
        @Override public void copy(int sx,int sy,int w,int h,int x,int y) {
            blit(copyTarget,ground,sx*TS,sy*TS,w*TS,h*TS,x*TS,y*TS,w*TS,h*TS);
        }
        void paintTiles(Canvas c, JSONObject ts, int x0, int y0, int x1, int y1) throws Exception {
            for (int l = 0; l < layers; l++) if (usedLayers[l]) for (int y = y0; y < y1; y++) for (int x = x0; x < x1; x++)
                tile(c, tileData[l * mapW * mapH + cellX(x) * mapH + cellY(y)], x * TS, y * TS, ts);
        }
        // Keep only the opaque layer under the actors. Scroll by recycling entire cells.
        // Negative background pictures and colour transforms require direct compositing.
        void groundTiles(Canvas c, JSONObject ts, int x0, int y0, int x1, int y1) throws Exception {
            // The cache composes cells over black: a panorama under the chips must stay visible.
            if (disableGround || panorama!=null || paint.getColorFilter()!=null || pics.map.floorKey(compatibility.sevenLayers ? -300000 : -100000)!=null ||
                    x1<=x0 || y1<=y0 || (long)(SW+10*TS)*(SH+10*TS)>4_000_000L) {
                paintTiles(c,ts,x0,y0,x1,y1);
                return;
            }
            int cols=(SW+TS-1)/TS+3, rows=(SH+TS-1)/TS+3;
            if (x1-x0>cols || y1-y0>rows) {
                paintTiles(c,ts,x0,y0,x1,y1);
                return;
            }
            if (ground==null || ground.getWidth()!=cols*TS || ground.getHeight()!=rows*TS ||
                    groundWindow.cols!=cols || groundWindow.rows!=rows) {
                try {
                    ground=Bitmap.createBitmap(cols*TS,rows*TS,Bitmap.Config.ARGB_8888);
                    ground.setHasAlpha(false);
                    groundCanvas=new Canvas(ground);
                    groundWindow=new GroundWindow(cols,rows);
                } catch (OutOfMemoryError ex) {
                    ground=null; groundCanvas=null; disableGround=true;
                    paintTiles(c,ts,x0,y0,x1,y1);
                    return;
                }
            }
            if (groundMap!=chips || groundRevision!=chips.revision || groundTileset!=ts) {
                groundWindow.clear();
                groundMap=chips;
                groundRevision=chips.revision;
                groundTileset=ts;
            }
            buildingGround=true;
            copyTarget=c;
            try { groundWindow.update(this,x0,y0,x1,y1,animationClock/240); }
            finally { buildingGround=false; copyTarget=null; }
        }

        /**
         * Map, characters and overlay tiles at native resolution; scaled once to avoid tile seams.
         * Order per the editor manual: ▲ chips hide characters whose Y is the same or smaller (drawn row by row),
         * ★ chips draw above every character; chips on higher layers inherit ▲/★ from lower ones.
         */
        /** Pictures of a map band (below the map or between tiles and characters). The screen zoom (290 type 2)
         * enlarges the map and characters only: pictures of every band keep their screen position and size
         * (2.22 and 3.69; Alternate DiMansion Diary keeps a 200% zoom from the
         * title and draws its scenes as pictures -100/-101). The map buffer is zoomed as a whole, so these
         * pictures are drawn with the inverse transform. */
        void mapPictures(Canvas c, int from, int to) {
            float zoom = zoomFrom + (zoomTo - zoomFrom) * zoomT();
            if (zoom == 1 || zoom <= 0) { pics.draw(c, from, to, frameCount, ui); return; }
            c.save();
            try { c.scale(1 / zoom, 1 / zoom, zoomCx, zoomCy); pics.draw(c, from, to, frameCount, ui); }
            finally { c.restore(); }
        }

        /** Layers with some chip: the empty ones (a title's blank map) are not gone through cell by cell on every frame. */
        private boolean[] usedLayers = new boolean[0];
        private MapChips usedChips;
        private int usedRevision;
        private void findUsedLayers() {
            if (usedChips == chips && usedRevision == chips.revision && usedLayers.length == layers) return;
            usedLayers = new boolean[layers];
            for (int l = 0, cells = mapW * mapH; l < layers; l++)
                for (int i = l * cells, end = Math.min(tileData.length, i + cells); i < end; i++)
                    if (!TileRules.empty(tileData[i])) { usedLayers[l] = true; break; }
            usedChips = chips; usedRevision = chips.revision;
        }

        void drawMap(Canvas c) throws Exception {
            findUsedLayers();
            c.drawColor(Color.BLACK);
            // Game.dat byte 35: under everything, over the panorama, over the ground, over the
            // characters and over the star chips. Without it, only under and over the ground.
            boolean seven = compatibility.sevenLayers;
            if (seven) mapPictures(c, Integer.MIN_VALUE, -400000);
            drawPanorama(c);
            mapPictures(c, seven ? -399999 : Integer.MIN_VALUE, seven ? -300000 : -100000);
            float hx = heroX(), hy = heroY(), ox = drawCameraX(), oy = drawCameraY();
            int sx = shakeX.pixels(TS), sy = shakeY.pixels(TS);
            c.save(); c.translate(-ox + sx, -oy + sy);
            JSONObject ts = tilesets.getJSONObject(tilesetId);
            int x0 = loopX ? Math.floorDiv((int) ox - sx, TS) : Math.max(0, (int) (ox - sx) / TS - 1), y0 = loopY ? Math.floorDiv((int) oy - sy, TS) : Math.max(0, (int) (oy - sy) / TS - 1);
            int x1 = loopX ? Math.floorDiv((int) ox - sx + SW - 1, TS) + 1 : Math.min(mapW, (int) (ox - sx + SW) / TS + 2);
            int y1 = loopY ? Math.floorDiv((int) oy - sy + SH - 1, TS) + 1 : Math.min(mapH, (int) (oy - sy + SH) / TS + 2);
            // The ground's cache only knows cells from 0 on: a view past the first edge is painted whole maps further.
            int lapsX = x0 < 0 ? (-x0 - 1) / mapW + 1 : 0, lapsY = y0 < 0 ? (-y0 - 1) / mapH + 1 : 0;
            c.save(); c.translate(-lapsX * mapW * TS, -lapsY * mapH * TS);
            if (pics.mask.map) { c.translate(lapsX * mapW * TS, lapsY * mapH * TS); masked(c); c.translate(-lapsX * mapW * TS, -lapsY * mapH * TS); }
            groundTiles(c,ts,x0+lapsX*mapW,y0+lapsY*mapH,x1+lapsX*mapW,y1+lapsY*mapH);
            c.restore();
            // The original player shakes map/characters but leaves pictures at fixed screen coordinates.
            c.save(); c.translate(ox - sx, oy - sy); mapPictures(c, seven ? -299999 : -99999, seven ? -200000 : -1); c.restore();
            ArrayList<Actor> sorted = new ArrayList<>();
            for (Actor a : actors.values()) if (!a.erased && (a.page != null || a.graphic != null && !a.graphic.isEmpty() || pics.linked(a.id))) sorted.add(a);
            if (!heroGraphic.isEmpty() || pics.linked(hero.id)) sorted.add(hero);
            for (int k = 0; k < party.length && k < followers.size(); k++) if (!followers.get(k).isEmpty() || pics.linked(party[k].id)) sorted.add(party[k]);
            // Three complete passes, slip-through, ordinary and above the hero; in each, by strips of eight screen pixels at
            // the feet, events first, then the followers from the last one, then the hero (2.22 FUN_004ca990 and FUN_004cafa0).
            for (int i = 0, strip = TS == 40 ? 10 : 8; i < sorted.size(); i++) {
                Actor a = sorted.get(i);
                Actor kind = a == hero || a.id <= -3 && a.id >= -7 ? hero : a;
                int pass = (kind.flags() & 16) != 0 ? 2 : (kind.flags() & 8) != 0 ? 0 : 1;
                int feet = Math.round(SpriteLayout.snap(drawY(a) * TS)) + TS - (int) oy + shaken(a)[1];
                a.drawOrder = pass * 1e6 + (kind == a && a != hero ? 0 : a == hero ? 0.9 : 0.1 * (a.id + 8)) + Math.floorDiv(feet, strip);
            }
            sorted.sort(Comparator.comparingDouble(a -> a.drawOrder));
            starCount = 0;
            int next = shadows(c, sorted, 0, 5e5, ts, hx, hy), above;
            for (int k = 0; k < next; k++) drawCharacter(c, sorted.get(k), ts, hx, hy);
            above = shadows(c, sorted, next, 1.5e6, ts, hx, hy);
            for (int row = y0; row < y1 + 2; row++) {
                while (next < above && Math.round(drawY(sorted.get(next))) <= row) drawCharacter(c, sorted.get(next++), ts, hx, hy);
                if (row >= y0 && row < y1) for (int x = x0; x < x1; x++) overlay(c, x, row, TileRules.TRIANGLE, ts);
            }
            while (next < above) drawCharacter(c, sorted.get(next++), ts, hx, hy);
            shadows(c, sorted, above, 1e9, ts, hx, hy);
            while (next < sorted.size()) drawCharacter(c, sorted.get(next++), ts, hx, hy);
            if (seven) { c.save(); c.translate(ox - sx, oy - sy); mapPictures(c, -199999, -100000); c.restore(); }
            // The rows above went over the same cells in the same order and noted the ones with a ★ chip.
            for (int k = 0; k < starCount; k += 2) overlay(c, starCells[k], starCells[k + 1], TileRules.STAR, ts);
            c.restore();
            if (seven) mapPictures(c, -99999, -1);
            if (fogImage != null && fogPaint.getAlpha() != 0) {
                long x = fogX - (fogLink == 0 ? 0 : (long)ox * 8 / fogLink);
                long y = fogY - (fogLink == 0 ? 0 : (long)oy * 8 / fogLink);
                fogMatrix.setTranslate(Math.floorMod(x >> 3, (long)fogImage.getWidth()),
                        Math.floorMod(y >> 3, (long)fogImage.getHeight()));
                fogPaint.getShader().setLocalMatrix(fogMatrix);
                // The screen colour (151) darkens the fog's own image in the four blends.
                fogPaint.setColorFilter(paint.getColorFilter());
                if (fogSubtracts) pics.invert(c, SW, SH);
                c.drawRect(0, 0, SW, SH, fogPaint);
                if (fogSubtracts) pics.invert(c, SW, SH);
            }
        }

        /**
         * The panorama as the 3.69 player draws it: one rectangle of the image's
         * size at the screen origin; inside it the image wraps, offset by the camera when linked to the map, fixed
         * otherwise. A 512x384 image on a 320x240 screen with the camera at (320,240) showed image (320,240) at the
         * origin and wrapped at 512/384; a 200x150 image covered only screen (0..199, 0..149).
         */
        private final Matrix panoramaMatrix = new Matrix();
        void drawPanorama(Canvas c) {
            if (panorama == null) return;
            int w = panorama.getWidth(), h = panorama.getHeight();
            int ox = panoramaLinked ? Math.floorMod(drawCameraX(), w) : 0, oy = panoramaLinked ? Math.floorMod(drawCameraY(), h) : 0;
            panoramaMatrix.setTranslate(-ox, -oy);
            panoramaPaint.getShader().setLocalMatrix(panoramaMatrix);
            c.drawRect(0, 0, Math.min(w, SW), Math.min(h, SH), panoramaPaint);
        }

        private int[] starCells = new int[64];
        private int starCount;

        /** Redraws a cell from the first layer carrying the given property upward (inherited by higher layers). */
        void overlay(Canvas c, int x, int y, int property, JSONObject ts) throws Exception {
            if (!pics.mask.map) { overlaid(c, x, y, property, ts); return; }
            c.save();
            try { masked(c); overlaid(c, x, y, property, ts); } finally { c.restore(); }
        }
        private void overlaid(Canvas c, int x, int y, int property, JSONObject ts) throws Exception {
            boolean on = false;
            for (int l = 0; l < layers; l++) {
                if (!usedLayers[l]) continue;
                int id = tileData[l * mapW * mapH + cellX(x) * mapH + cellY(y)];
                if (TileRules.empty(id)) continue;
                int f = TileRules.flag(id, tileFlags, tileBase);
                if (property == TileRules.TRIANGLE && (f & TileRules.STAR) != 0) {
                    if (starCount == starCells.length) starCells = Arrays.copyOf(starCells, starCount * 2);
                    starCells[starCount++] = x; starCells[starCount++] = y;
                    return;
                }
                on |= (f & property) != 0;
                if (on) tile(c, id, x * TS, y * TS, ts);
            }
        }

        /** 1 while only shadows are drawn, 2 while none is; 0 draws each shadow with its character. */
        private int shadowPass;

        /**
         * End of the pass that starts at `from`. 3.69 draws every shadow of the pass before its characters, 2.29 each one
         * with its character, over the ones already drawn (events 32 to 35).
         */
        private int shadows(Canvas c, ArrayList<Actor> sorted, int from, double limit, JSONObject ts, float hx, float hy) throws Exception {
            int end = from;
            while (end < sorted.size() && sorted.get(end).drawOrder < limit) end++;
            shadowPass = compatibility.wolf3Format ? 1 : 0;
            for (int k = from; shadowPass == 1 && k < end; k++) drawCharacter(c, sorted.get(k), ts, hx, hy);
            if (shadowPass == 1) shadowPass = 2;
            if (!pics.links.isEmpty()) for (int k = from; k < end; k++) linked(c, sorted.get(k), -1);
            return end;
        }

        /** Position in tiles of the copy on the screen, on a map that wraps. */
        float drawX(Actor a) { float x = tileX(a) - actorBack(a, true, painted) / (float) TS; return !loopX ? x : x + lapX(Math.round(SpriteLayout.snap(x * TS)) + TS / 2 - drawCameraX()) / (float) TS; }
        float drawY(Actor a) { float y = tileY(a) - actorBack(a, false, painted) / (float) TS; return !loopY ? y : y + lapY(Math.round(SpriteLayout.snap(y * TS)) + TS - drawCameraY()) / (float) TS; }

        void drawCharacter(Canvas c, Actor a, JSONObject ts, float hx, float hy) throws Exception {
            if (a == hero) {
                int[] shake = WolfEffects.shake(hero.shakeX, hero.shakeY, hero.shakeDuration, hero.shakeTimes, FrameStep.turns(frameCount - hero.shakeStart) - 1);
                sprite(c, hero, heroGraphic, drawX(hero) + shake[0] / (float) TS, drawY(hero) + (shake[1] - hero.elevation(TS)) / (float) TS, hero.direction,
                    pose(hero), hero.opacity, drawnWalking(hero));
            }
            else if (a.id <= -3 && a.id >= -7) {
                int k = -3 - a.id;
                sprite(c, a, followers.get(k), drawX(a), drawY(a) - a.elevation(TS) / (float) TS, a.direction,
                    pose(a), partyHidden ? followerOpacity : a.opacity, drawnWalking(a)); // routes 44 and 45
            }
            else drawActor(c, a, ts);
        }
    }
}
