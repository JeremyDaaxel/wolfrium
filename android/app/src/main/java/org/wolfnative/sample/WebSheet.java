package org.wolfnative.sample;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.graphics.Color;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.view.ViewGroup;
import android.webkit.JavascriptInterface;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;

import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Wolfrium's own screens (menus, notices, text input, lists, progress) drawn in HTML/CSS over the game or the library.
 * The page is engine-assets/ui/sheet.html (built from the React + Tailwind sources in android/ui-web), packed in the APK: no network. It can also be opened in a PC browser,
 * where it shows sample screens. Java shows a screen with {@link #show} and gets each answer on the UI thread.
 */
public final class WebSheet {
    /** An answer: "id" (item, button or "__dismiss"), optional "value", and "closed" when the screen went away. */
    public interface Answer { void on(JSONObject answer); }

    private final WebView view;
    private final Activity activity;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private boolean ready;
    private String pending;
    private Answer handler;
    private int token;
    private Runnable onHide;

    @SuppressLint({"SetJavaScriptEnabled", "AddJavascriptInterface"})
    public WebSheet(Activity activity, ViewGroup parent) {
        this.activity = activity;
        // With no screen up (only a toast) touches go through to the game.
        view = new WebView(activity) {
            @Override public boolean dispatchTouchEvent(android.view.MotionEvent e) { return handler != null && super.dispatchTouchEvent(e); }
        };
        WebSettings s = view.getSettings();
        s.setJavaScriptEnabled(true);
        s.setAllowFileAccess(false);
        s.setAllowContentAccess(false);
        s.setBlockNetworkLoads(true); // the page is packed in the app; only ErrorLog connects, when the player sends a report
        s.setTextZoom(100);
        view.setBackgroundColor(Color.TRANSPARENT);
        view.setVerticalScrollBarEnabled(false);
        view.setOverScrollMode(View.OVER_SCROLL_NEVER);
        view.setWebViewClient(new WebViewClient() {
            // Only the packed page: links never open another site inside the game.
            @Override public boolean shouldOverrideUrlLoading(WebView v, android.webkit.WebResourceRequest r) { return true; }
        });
        view.addJavascriptInterface(new Bridge(), "WolfriumHost");
        view.setVisibility(View.GONE);
        parent.addView(view, new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        view.loadUrl("file:///android_asset/ui/sheet.html");
    }

    public boolean isShowing() { return view.getVisibility() == View.VISIBLE; }
    /** A screen that takes the touches: not a toast, nor one that is fading out. */
    public boolean isOpen() { return isShowing() && handler != null; }

    /** Called after a screen closes (to restore immersive mode, unblock input...). */
    public void setOnHide(Runnable r) { onHide = r; }

    /** The theme setting (SharedPreferences "display" "theme"): "system", "light", "dark" or a dark palette
     *  ("cetacean", "ember", "violet": ui-web/src/index.css and LibraryActivity.palette()). */
    public static String theme(android.content.Context c) {
        return c.getSharedPreferences("display", android.content.Context.MODE_PRIVATE).getString("theme", "system");
    }
    /** Whether the phone is in dark mode. The WebView cannot tell: it follows the app's (light) Android theme. */
    public static boolean systemDark(android.content.Context c) {
        return (c.getResources().getConfiguration().uiMode & android.content.res.Configuration.UI_MODE_NIGHT_MASK)
                == android.content.res.Configuration.UI_MODE_NIGHT_YES;
    }
    /** Whether Wolfrium's screens are dark: the theme setting, or the phone's mode when it is "system". */
    public static boolean dark(android.content.Context c) {
        String t = theme(c);
        return "system".equals(t) ? systemDark(c) : !"light".equals(t);
    }

    /** Shows a screen (see android/ui-web/src/screens.jsx for the types); a new screen replaces the one up. */
    public void show(JSONObject spec, Answer answer) { show(quoted(spec), answer); }

    /** The text of a screen for {@link #show(String, Answer)}: a big one (the cheat editor) is written off the main thread. */
    public static String quoted(JSONObject spec) { return JSONObject.quote(spec.toString()); }

    public void show(String quoted, Answer answer) {
        JSONObject state = new JSONObject();
        try {
            state.put("token", ++token);
            state.put("theme", theme(activity));
            state.put("systemDark", systemDark(activity));
        } catch (Exception ignored) {}
        handler = answer;
        view.setVisibility(View.VISIBLE);
        view.bringToFront();
        view.requestFocus();
        run("document.documentElement.lang=" + JSONObject.quote(AppLanguage.code()) + ";WolfUI.show(Object.assign(JSON.parse(" + quoted + ")," + state + "))");
    }

    /** The rest of a screen shown with `loading`: it stays as it is, open, and takes these contents. Nothing if it was closed or replaced. */
    public void fill(int shown, String quoted) {
        if (shown == token && handler != null) run("WolfUI.fill(" + shown + ",JSON.parse(" + quoted + "))");
    }
    /** The screen that is up now, for {@link #fill}. */
    public int shown() { return token; }

    public void hide() { if (isShowing()) run("WolfUI.hide()"); }
    public void toast(String text) {
        view.setVisibility(View.VISIBLE);
        run("WolfUI.theme(" + JSONObject.quote(theme(activity)) + "," + systemDark(activity) + ")");
        run("document.documentElement.lang=" + JSONObject.quote(AppLanguage.code()) + ";WolfUI.toast(" + JSONObject.quote(text) + ")"); ui.postDelayed(() -> { if (handler == null) view.setVisibility(View.GONE); }, 2600); }
    public void progress(String text) { run("WolfUI.progress(" + JSONObject.quote(text) + ")"); }
    /** The same on a progress screen with a picture, whose title becomes `title` (the game being imported). */
    public void progress(String text, String title) { run("WolfUI.progress(" + JSONObject.quote(text) + "," + JSONObject.quote(title) + ")"); }
    /** A progress screen with a picture: the work is done, so the picture comes out of its mosaic and the screen closes. */
    /** Ends a progress screen with a picture: `title` (the game's name) above a pill saying `text`. */
    public void reveal(String text, String title) { run("WolfUI.reveal(" + JSONObject.quote(text) + "," + JSONObject.quote(title) + ")"); }

    /** Back key: closes the screen when it allows it. Returns false when no screen is up. */
    public boolean back() {
        if (!isShowing() || handler == null) return false;
        run("WolfUI.back()");
        return true;
    }

    private void run(String js) {
        if (!ready) { pending = pending == null ? js : pending + ";" + js; return; }
        view.evaluateJavascript(js, null);
    }

    private void answer(String json) {
        try {
            JSONObject a = new JSONObject(json);
            if (a.optInt("token") != token) return; // an answer from a screen already replaced
            if ("__held".equals(a.optString("id"))) { view.performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS); return; }
            Answer h = handler;
            boolean closed = a.optBoolean("closed");
            int shown = token;
            if (closed) handler = null;
            if (h != null && !"__closed".equals(a.optString("id"))) h.on(a);
            // Hide only when the answer did not open the next screen: hiding first flashed the library for a frame
            // between a save's page and its game's page.
            if (closed && token == shown) {
                // A real answer leaves the screen up (main.jsx close): fade it out now; its "__closed" hides the view.
                if (!"__closed".equals(a.optString("id"))) { run("WolfUI.hide()"); return; }
                view.setVisibility(View.GONE);
                if (onHide != null) onHide.run();
            }
        } catch (Exception ignored) {}
    }

    private final class Bridge {
        @JavascriptInterface public void reply(String json) { ui.post(() -> answer(json)); }
        @JavascriptInterface public void ready() {
            ui.post(() -> { ready = true; if (pending != null) { String js = pending; pending = null; view.evaluateJavascript(js, null); } });
        }
    }

    // ---------------------------------------------------------------- builders for the common screens

    public static JSONObject notice(String tone, String title, String message, String trace, String... buttons) {
        JSONObject o = new JSONObject();
        try {
            o.put("type", "notice").put("tone", tone).put("title", title).put("message", message).put("dismissible", false);
            if (trace != null) o.put("trace", trace);
            JSONArray b = new JSONArray();
            // buttons: "id|label|style"
            for (String spec : buttons) { String[] p = spec.split("\\|", 3); b.put(new JSONObject().put("id", p[0]).put("label", p[1]).put("style", p.length > 2 ? p[2] : "ghost")); }
            if (b.length() > 0) o.put("buttons", b);
        } catch (Exception ignored) {}
        return o;
    }

    public static JSONObject item(String id, String icon, String label, String detail) {
        JSONObject o = new JSONObject();
        try { o.put("id", id).put("icon", icon).put("label", label); if (detail != null) o.put("detail", detail); } catch (Exception ignored) {}
        return o;
    }

    public static JSONObject choice(String id, String icon, String label, String detail, String value, String... options) {
        JSONObject o = item(id, icon, label, detail);
        try {
            JSONArray opts = new JSONArray();
            for (String spec : options) { String[] p = spec.split("\\|", 2); opts.put(new JSONObject().put("id", p[0]).put("label", p.length > 1 ? p[1] : p[0])); }
            o.put("kind", "choice").put("value", value).put("options", opts);
        } catch (Exception ignored) {}
        return o;
    }

    public static JSONObject toggle(String id, String icon, String label, String detail, boolean on) {
        JSONObject o = item(id, icon, label, detail);
        try { o.put("kind", "toggle").put("value", on); } catch (Exception ignored) {}
        return o;
    }

    public static JSONObject section(String title, JSONObject... items) {
        JSONObject o = new JSONObject();
        try { if (title != null) o.put("title", title); JSONArray a = new JSONArray(); for (JSONObject i : items) if (i != null) a.put(i); o.put("items", a); } catch (Exception ignored) {}
        return o;
    }

    /** Puts a picture (shown instead of the icon at the top of a page) into a spec, as a PNG data URL. */
    public static JSONObject image(JSONObject spec, android.graphics.drawable.Drawable picture) {
        if (picture == null) { // no picture: the page draws Wolfrium's fox (vector, ui-web/src/wolf.jsx)
            try { spec.put("image", "wolf"); } catch (Exception ignored) {}
            return spec;
        }
        try {
            int px = 144;
            android.graphics.Bitmap bm = android.graphics.Bitmap.createBitmap(px, px, android.graphics.Bitmap.Config.ARGB_8888);
            android.graphics.Canvas c = new android.graphics.Canvas(bm);
            picture.setBounds(0, 0, px, px);
            picture.draw(c);
            java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
            bm.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, out);
            spec.put("image", "data:image/png;base64," + android.util.Base64.encodeToString(out.toByteArray(), android.util.Base64.NO_WRAP));
        } catch (Exception ignored) {}
        return spec;
    }

    private static String menuImage, menuImageKey;

    /** The game's picture in a spec, decoded once per game: menus open over a running game. Any thread. */
    public static synchronized JSONObject image(JSONObject spec, Activity activity, java.io.File gameDir) {
        String key = String.valueOf(gameDir);
        try {
            if (!key.equals(menuImageKey)) {
                menuImage = image(new JSONObject(), gameImage(activity, gameDir)).optString("image", "wolf");
                menuImageKey = key;
            }
            spec.put("image", menuImage);
        } catch (Exception ignored) {}
        return spec;
    }

    /**
     * The game's picture: the cover named in an imported game's wolfrium.json, otherwise the app's icon
     * (the game's own icon in a per-game APK, Wolfrium's in the library).
     */
    public static android.graphics.drawable.Drawable gameImage(Activity activity, java.io.File gameDir) {
        if (gameDir != null) try {
            JSONObject info = new JSONObject(new String(java.nio.file.Files.readAllBytes(new java.io.File(gameDir, "wolfrium.json").toPath()), java.nio.charset.StandardCharsets.UTF_8));
            java.io.File cover = info.optString("cover").isEmpty() ? null : new java.io.File(gameDir, info.optString("cover"));
            if (cover != null && cover.isFile()) {
                android.graphics.Bitmap bm = android.graphics.BitmapFactory.decodeFile(cover.getAbsolutePath());
                if (bm != null) return new android.graphics.drawable.BitmapDrawable(activity.getResources(), bm);
            }
        } catch (Exception ignored) {}
        return null; // no cover: image() turns this into Wolfrium's fox
    }

    /** Options drawer: the game's name as the title, the WOLF and Wolfrium versions under it. */
    public static JSONObject gameOptions(String game, int build, String engine, JSONObject... sections) {
        String wolf = build > 0 ? String.format(java.util.Locale.ROOT, "WOLF %d.%02d · ", build / 100, build % 100) : "";
        JSONObject o = menu("wolf", game, wolf + AppLanguage.format("motor %1$s", "engine %1$s", engine), false, sections);
        try { o.put("type", "drawer"); } catch (org.json.JSONException ignored) {}
        return o;
    }

    /** A small menu under a button: options "id|label", the current one checked. anchor: {@link #anchor}. */
    public static JSONObject dropdown(JSONObject anchor, String title, String value, String... options) {
        JSONObject o = new JSONObject();
        try {
            o.put("type", "dropdown").put("anchor", anchor).put("value", value);
            if (title != null) o.put("title", title);
            JSONArray opts = new JSONArray();
            for (String spec : options) { String[] p = spec.split("\\|", 2); opts.put(new JSONObject().put("id", p[0]).put("label", p.length > 1 ? p[1] : p[0])); }
            o.put("options", opts);
        } catch (Exception ignored) {}
        return o;
    }

    /** Where a view sits over this sheet, in CSS pixels: top, bottom, left and right (from the sheet's right edge). */
    public JSONObject anchor(View v) {
        int[] at = new int[2], me = new int[2];
        v.getLocationInWindow(at);
        ((View) view.getParent()).getLocationInWindow(me);
        float d = activity.getResources().getDisplayMetrics().density;
        int w = ((View) view.getParent()).getWidth();
        JSONObject o = new JSONObject();
        try {
            o.put("top", (at[1] - me[1]) / d).put("bottom", (at[1] - me[1] + v.getHeight()) / d)
             .put("left", (at[0] - me[0]) / d).put("right", (w - (at[0] - me[0] + v.getWidth())) / d);
        } catch (Exception ignored) {}
        return o;
    }

    public static JSONObject menu(String icon, String title, String subtitle, boolean columns, JSONObject... sections) {
        JSONObject o = new JSONObject();
        try {
            o.put("type", "menu").put("icon", icon).put("title", title).put("columns", columns);
            if (subtitle != null) o.put("subtitle", subtitle);
            JSONArray a = new JSONArray(); for (JSONObject s : sections) if (s != null) a.put(s); o.put("sections", a);
        } catch (Exception ignored) {}
        return o;
    }
}
