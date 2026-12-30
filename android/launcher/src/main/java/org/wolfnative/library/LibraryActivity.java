package org.wolfnative.library;

import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Bundle;
import android.text.Editable;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.TextWatcher;
import android.text.style.ForegroundColorSpan;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import java.io.File;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;

/**
 * Wolfrium library: games imported with "Abrir directorio" (copied into the app and run by the built-in engine) and
 * installed per-game WOLF Native APKs. Does not read game saves.
 */
public final class LibraryActivity extends Activity {
    @Override protected void attachBaseContext(android.content.Context base) {
        super.attachBaseContext(org.wolfnative.sample.AppLanguage.wrap(base));
    }

    // Three colors, as in the web screens (android/ui-web/src/index.css): neutral greys, the brand orange, red.
    // Each has a light and a dark value; WebSheet.dark() picks by the "theme" setting. The palettes bring their own.
    private int PAGE, SURFACE, RAISED, INK, INK2, MUTED, ORANGE, ON_ACCENT;
    private boolean dark;
    private FrameLayout stage;
    private View root;
    private LinearLayout games;
    private EditText search;
    private Typeface regular, semibold, display; // Inter, Inter SemiBold, Inter Display SemiBold (titles)
    private static final int PICK_FOLDER = 1;
    private static final int PICK_LINK = 41;
    private static final int PICK_FONTS = 2;
    private static final int PICK_COVER = 3;
    private static final int PICK_ZIP = 6;
    /** «Mis partidas»: where an exported copy goes (EXPORT_SAVE) and the game a picked copy goes into (IMPORT_SAVE). */
    private static final int EXPORT_SAVE = 4, IMPORT_SAVE = 5, IMPORT_SAVES = 7;
    private File saveFile, saveGame;
    private org.json.JSONObject saveInfo;
    /** The game whose picture is being picked (PICK_COVER). */
    private File coverFor;
    /** Wolfrium's HTML/CSS screens (engine-assets/ui), shared with the game. */
    private org.wolfnative.sample.WebSheet sheet;
    private boolean progressShown;

    /** A notice with Wolfrium's logo that leaves with a colour wave when its button is pressed (ui-web: spec.wave). */
    private void waveNotice(String title, String message) { waveNotice(title, message, false); }
    /** `logo`: besides the small icon, Wolfrium's fox large in the top right corner, faded (Help). */
    private void waveNotice(String title, String message, boolean logo) { waveNotice(title, message, logo, false); }
    /** `mascot`: the fox girl peeking over the panel's top edge (the welcome). */
    private void waveNotice(String title, String message, boolean logo, boolean mascot) { waveNotice(title, message, logo, mascot, null); }
    /** `from`: the native button that opened it; the notice grows out of it and shrinks back into it. */
    private void waveNotice(String title, String message, boolean logo, boolean mascot, View from) {
        org.json.JSONObject spec = org.wolfnative.sample.WebSheet.notice("info", title, message, null, "ok|" + getString(R.string.ok) + "|primary");
        try { spec.put("wave", true); if (from != null) spec.put("origin", sheet.anchor(from)); if (logo) spec.put("logo", true); if (mascot) spec.put("mascot", true); } catch (Exception ignored) {}
        org.wolfnative.sample.WebSheet.image(spec, getApplicationInfo().loadIcon(getPackageManager()));
        sheet.show(spec, done -> {});
    }
    private void notice(String tone, String title, String message) {
        sheet.show(org.wolfnative.sample.WebSheet.notice(tone, title, message, null, "ok|" + getString(R.string.ok) + "|primary"), a -> {});
    }
    /** An error that is in the log too: from here it can be shared. */
    private void logged(String title, String message) {
        sheet.show(org.wolfnative.sample.WebSheet.notice("error", title, message, null,
            tr("report|Ver registro|ghost", "report|View log|ghost"), "ok|" + getString(R.string.ok) + "|primary"), a -> {
                if (a.optBoolean("closed") && "report".equals(a.optString("id"))) org.wolfnative.sample.ErrorLog.show(this, sheet, () -> logged(title, message));
            });
    }
    private final GameImport.Listener importListener = new GameImport.Listener() {
        @Override public void progress(String text) { showProgress(text); }
        @Override public void game(int number, int total, String name) {
            String text = getString(R.string.import_many_step, number, total);
            if (progressShown) sheet.progress(text, name); else showProgress(text, null, true, name);
        }
        @Override public void done(File game, String name) {
            revealProgress(name, () -> {
                showGames();
                int saves = GameImport.lastSaves;
                toast(getString(R.string.import_done, name) + (saves == 0 ? "" : "\n" + org.wolfnative.sample.AppLanguage.format("Partidas importadas: %1$s", "Saves imported: %1$s", saves)));
            });
        }
        @Override public void failed(String message) {
            hideProgress();
            logged(getString(R.string.import_failed), message);
        }
        @Override public void found(java.util.List<String> names, java.util.List<String> again, java.util.function.Consumer<Boolean> importThem) {
            hideProgress();
            boolean[] once = {false};
            sheet.show(org.wolfnative.sample.WebSheet.notice("info", getString(R.string.import_many_title, names.size()),
                    getString(R.string.import_many_question) + "\n" + bullets(names), null,
                    "all|" + getString(R.string.import_many_all) + "|primary", "cancel|" + getString(R.string.cancel)), a -> {
                // With games already here the next question waits for this sheet to close
                if (once[0] || !"all".equals(a.optString("id")) || !again.isEmpty() && !a.optBoolean("closed")) return;
                once[0] = true;
                if (again.isEmpty()) go(importThem, true); else askAgain(again, again.size() == names.size(), importThem);
            });
        }
        private void askAgain(java.util.List<String> again, boolean all, java.util.function.Consumer<Boolean> importThem) {
            boolean[] once = {false};
            sheet.show(org.wolfnative.sample.WebSheet.notice("info", getString(R.string.import_again_title),
                    getString(R.string.import_again_question) + "\n" + bullets(again), null,
                    all ? "cancel|" + getString(R.string.cancel) + "|primary" : "new|" + getString(R.string.import_again_new) + "|primary",
                    "again|" + getString(R.string.import_again_yes)), a -> {
                String id = a.optString("id");
                if (once[0] || !"new".equals(id) && !"again".equals(id)) return;
                once[0] = true;
                go(importThem, "again".equals(id));
            });
        }
        private void go(java.util.function.Consumer<Boolean> importThem, boolean too) {
            importThem.accept(too);
            showProgress(getString(R.string.import_scan), null, true, null);
        }
        private String bullets(java.util.List<String> names) {
            StringBuilder list = new StringBuilder();
            for (String n : names) list.append("\n• ").append(n);
            return list.toString();
        }
        @Override public void doneMany(int imported, java.util.List<String> failures) {
            hideProgress();
            showGames();
            StringBuilder text = new StringBuilder(getString(R.string.import_many_done, imported));
            for (String f : failures) text.append("\n\n").append(f);
            if (failures.isEmpty()) notice("success", getString(R.string.import_many_result), text.toString());
            else logged(getString(R.string.import_many_result), text.toString());
        }
    };

    private static String tr(String es, String en) { return org.wolfnative.sample.AppLanguage.tr(es, en); }

    /** Library settings, plus the game settings every game uses (SharedPreferences "display", read by MainActivity). */
    private void showSettings() {
        android.content.SharedPreferences display = getSharedPreferences("display", MODE_PRIVATE);
        String themeAtOpen = display.getString("theme", "system");
        int failures = org.wolfnative.sample.ErrorLog.count();
        org.json.JSONObject menu = org.wolfnative.sample.WebSheet.menu("settings", getString(R.string.settings), getString(R.string.app_name) + " " + engineVersion(), true,
            org.wolfnative.sample.WebSheet.section(tr("Apariencia", "Appearance"),
                org.wolfnative.sample.WebSheet.choice("language", "font", tr("Idioma", "Language"), null,
                    org.wolfnative.sample.AppLanguage.get(this), org.wolfnative.sample.AppLanguage.ALL),
                org.wolfnative.sample.WebSheet.choice("theme", "theme", tr("Tema", "Theme"), null, themeAtOpen,
                    tr("system|Sistema", "system|System"), tr("light|Claro", "light|Light"), tr("dark|Oscuro", "dark|Dark"),
                    tr("cetacean|Cetáceo", "cetacean|Cetacean"), tr("ember|Brasa", "ember|Ember"), tr("violet|Violeta", "violet|Violet"))),
            org.wolfnative.sample.WebSheet.section(tr("Biblioteca", "Library"),
                org.wolfnative.sample.WebSheet.item("refresh", "refresh", getString(R.string.refresh), null),
                org.wolfnative.sample.WebSheet.item("fonts", "font", getString(R.string.import_fonts), null),
                org.wolfnative.sample.WebSheet.item("about", "info", getString(R.string.about), null)),
            org.wolfnative.sample.WebSheet.section(tr("Al jugar", "While playing"),
                org.wolfnative.sample.WebSheet.choice("speed", "fast", tr("Velocidad", "Speed"), null, String.valueOf(Math.max(1, display.getInt("speed", 1))), "1|1×", "2|2×", "4|4×"),
                org.wolfnative.sample.WebSheet.choice("scale", "screen", tr("Escala", "Scale"), null, display.getString("scale", "fit"),
                    tr("fit|Ajustar", "fit|Fit"), tr("integer|Píxel exacto", "integer|Pixel-exact"), tr("stretch|Estirar", "stretch|Stretch")),
                org.wolfnative.sample.WebSheet.choice("filter", "filter", tr("Filtro", "Filter"), null, display.getBoolean("smooth", false) ? "smooth" : "sharp",
                    tr("sharp|Nítido", "sharp|Sharp"), tr("smooth|Suavizado", "smooth|Smooth")),
                org.wolfnative.sample.WebSheet.toggle("fps", "fps", tr("Mostrar FPS", "Show FPS"), tr("Fotogramas por segundo", "Frames per second"), display.getBoolean("fps", false)),
                org.wolfnative.sample.WebSheet.toggle("unlock", "fast", tr("Desbloquear FPS", "Unlock FPS"), tr("Más fluido en pantallas de 90 o 120 Hz. Gasta más batería", "Smoother on 90 or 120 Hz screens. Uses more battery"), display.getBoolean("unlock", false)),
                org.wolfnative.sample.WebSheet.toggle("vibrate", "vibrate", tr("Vibración", "Vibration"), tr("Al pulsar los botones", "On button press"), display.getBoolean("vibrate", false)),
                org.wolfnative.sample.WebSheet.toggle("cheats", "code", tr("Trucos", "Cheats"), tr("Muestra el botón Cheats en el juego", "Shows the Cheats button in game"), display.getBoolean("cheats", false))),
            org.wolfnative.sample.WebSheet.section(null,
                org.wolfnative.sample.WebSheet.item("report", "alert", tr("Registro de errores", "Error log"), failures == 0 ? tr("Sin fallos guardados", "No failures recorded")
                    : org.wolfnative.sample.AppLanguage.format("Fallos guardados: %1$d", "Failures recorded: %1$d", failures)),
                org.wolfnative.sample.WebSheet.item("credits", "credits", tr("Créditos", "Credits"), null)));
        sheet.show(menu, a -> {
            String id = a.optString("id"), value = a.optString("value");
            switch (id) {
                case "speed":
                    int chosen = Integer.parseInt(value);
                    if (display.getInt("speed", 1) > 1 || chosen <= 1) { display.edit().putInt("speed", chosen).apply(); return; }
                    sheet.show(org.wolfnative.sample.MainActivity.speedWarning(), b -> {
                        if (!b.optBoolean("closed")) return;
                        if ("enable".equals(b.optString("id"))) display.edit().putInt("speed", chosen).apply();
                        showSettings();
                    });
                    return;
                case "scale": display.edit().putString("scale", value).apply(); return;
                case "filter": display.edit().putBoolean("smooth", "smooth".equals(value)).apply(); return;
                case "fps": display.edit().putBoolean("fps", a.optBoolean("value")).apply(); return;
                case "unlock": display.edit().putBoolean("unlock", a.optBoolean("value")).apply(); return;
                case "vibrate": display.edit().putBoolean("vibrate", a.optBoolean("value")).apply(); return;
                case "cheats":
                    if (!a.optBoolean("value")) { display.edit().putBoolean("cheats", false).apply(); return; }
                    // Turning them on asks first; the settings page comes back showing the answer.
                    sheet.show(org.wolfnative.sample.MainActivity.cheatsWarning(), b -> {
                        if (!b.optBoolean("closed")) return;
                        if ("enable".equals(b.optString("id"))) display.edit().putBoolean("cheats", true).apply();
                        showSettings();
                    });
                    return;
                // The settings page repaints itself; the library under it is rebuilt now, so it is already in the
                // new theme when the page slides away (rebuilding on close showed the old one for a moment).
                case "theme": display.edit().putString("theme", value).apply(); buildLibrary(); showGames(); return;
                case "language":
                    if (value.equals(org.wolfnative.sample.AppLanguage.get(this))) return;
                    org.wolfnative.sample.AppLanguage.set(this, value); recreate(); return;
            }
            if (!a.optBoolean("closed")) return;
            if ("refresh".equals(id)) showGames();
            else if ("fonts".equals(id)) {
                Intent fonts = new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                        .setType("*/*").putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
                try { startActivityForResult(fonts, PICK_FONTS); }
                catch (android.content.ActivityNotFoundException ex) { notice("error", getString(R.string.import_failed), ex.toString()); }
            } else if ("about".equals(id)) {
                waveNotice(getString(R.string.about), getString(R.string.about_text), true);
            } else if ("credits".equals(id)) showCredits();
            else if ("report".equals(id)) org.wolfnative.sample.ErrorLog.show(this, sheet, this::showSettings);
        });
    }

    /** Asks for the newest version; with a later one, the button opens its page in the browser. */
    private void checkForUpdates() {
        if (org.wolfnative.sample.ErrorLog.server.isEmpty()) { // a build without a server of its own
            notice("info", getString(R.string.update), tr("Esta versión no tiene una dirección de actualizaciones.", "This build has no update address."));
            return;
        }
        org.json.JSONObject wait = new org.json.JSONObject();
        try { wait.put("type", "progress").put("title", getString(R.string.update)).put("message", tr("Buscando…", "Checking…")).put("dismissible", false); }
        catch (org.json.JSONException ignored) {}
        sheet.show(wait, a -> {});
        String mine = engineVersion(), language = org.wolfnative.sample.AppLanguage.code();
        new Thread(() -> {
            UpdateCheck found = null;
            try { found = UpdateCheck.read(org.wolfnative.sample.ErrorLog.server, language); }
            catch (java.io.IOException | RuntimeException e) { android.util.Log.w("Wolfrium", "No update answer", e); }
            UpdateCheck newest = found;
            runOnUiThread(() -> { if (!isFinishing() && !isDestroyed()) showUpdate(newest, mine); });
        }, "WolfriumUpdate").start();
    }

    private void showUpdate(UpdateCheck newest, String mine) {
        String ok = "ok|" + getString(R.string.ok) + "|primary";
        org.json.JSONObject spec;
        if (newest == null) spec = org.wolfnative.sample.WebSheet.notice("warning", tr("No se pudo comprobar", "Could not check"),
            tr("Comprueba tu conexión a internet e inténtalo de nuevo.", "Check your internet connection and try again."), null, ok);
        else if (!UpdateCheck.later(newest.version, mine)) spec = org.wolfnative.sample.WebSheet.notice("success", tr("Ya tienes la última versión", "You have the latest version"),
            getString(R.string.app_name) + " " + mine, null, ok);
        else {
            String text = tr("Se abrirá la página de descarga en tu navegador. Instálala encima: tus juegos y partidas se conservan.",
                "The download page will open in your browser. Install it over this one: your games and saves are kept.");
            spec = org.wolfnative.sample.WebSheet.notice("info", org.wolfnative.sample.AppLanguage.format("Hay una versión nueva: %1$s", "New version available: %1$s", newest.version),
                newest.news.isEmpty() ? text : newest.news + "\n\n" + text, null, "later|" + tr("Ahora no", "Not now") + "|ghost", "download|" + tr("Descargar", "Download") + "|primary");
        }
        sheet.show(spec, a -> {
            if (newest == null || !a.optBoolean("closed") || !"download".equals(a.optString("id"))) return;
            try { startActivity(new Intent(Intent.ACTION_VIEW, android.net.Uri.parse(newest.link))); }
            catch (RuntimeException none) { notice("error", tr("No se pudo abrir el navegador", "Could not open the browser"), newest.link); }
        });
    }

    /** The people behind Wolfrium. Back returns to the settings. */
    private void showCredits() {
        org.json.JSONObject menu = org.wolfnative.sample.WebSheet.menu("wolf", tr("Créditos", "Credits"), getString(R.string.app_name) + " " + engineVersion(), false,
            org.wolfnative.sample.WebSheet.section(tr("Desarrollo", "Development"),
                org.wolfnative.sample.WebSheet.item("c1", "code", "DaNxseii", tr("Desarrollador principal", "Lead developer")),
                org.wolfnative.sample.WebSheet.item("c2", "palette", "DaNxseii", tr("Diseño UI/UX", "UI/UX design"))),
            org.wolfnative.sample.WebSheet.section(tr("Pruebas", "Testing"),
                org.wolfnative.sample.WebSheet.item("c3", "gamepad", "Mr.Momo", "Beta tester")),
            org.wolfnative.sample.WebSheet.section(tr("Software de terceros", "Third-party software"),
                org.wolfnative.sample.WebSheet.item("licenses", "code", tr("Licencias", "Licenses"), null)));
        sheet.show(menu, a -> {
            if (!a.optBoolean("closed")) return;
            if ("licenses".equals(a.optString("id"))) showLicenses(null); else showSettings();
        });
    }

    /** What the app carries that others wrote (wolfrium/licenses.json, made): the list, or the text of one. */
    private void showLicenses(String open) {
        String title = tr("Licencias", "Licenses");
        try (java.io.InputStream in = getAssets().open("wolfrium/licenses.json")) {
            java.io.ByteArrayOutputStream all = new java.io.ByteArrayOutputStream(); byte[] b = new byte[65536];
            for (int n; (n = in.read(b)) > 0; ) all.write(b, 0, n);
            org.json.JSONArray groups = new org.json.JSONArray(new String(all.toByteArray(), java.nio.charset.StandardCharsets.UTF_8));
            org.json.JSONObject[] sections = new org.json.JSONObject[groups.length()];
            for (int g = 0; g < sections.length; g++) {
                org.json.JSONArray list = groups.getJSONObject(g).getJSONArray("items");
                org.json.JSONObject[] rows = new org.json.JSONObject[list.length()];
                for (int i = 0; i < rows.length; i++) {
                    org.json.JSONObject one = list.getJSONObject(i); String id = g + "." + i;
                    if (id.equals(open)) {
                        sheet.show(org.wolfnative.sample.WebSheet.menu("code", one.getString("name"), one.getString("license"), false,
                            org.wolfnative.sample.WebSheet.section(null).put("text", one.getString("text"))), a -> { if (a.optBoolean("closed")) showLicenses(null); });
                        return;
                    }
                    rows[i] = org.wolfnative.sample.WebSheet.item(id, null, one.getString("name"), one.getString("license"));
                }
                sections[g] = org.wolfnative.sample.WebSheet.section(groups.getJSONObject(g).getString("title"), rows);
            }
            sheet.show(org.wolfnative.sample.WebSheet.menu("code", title, null, false, sections), a -> {
                if (!a.optBoolean("closed")) return;
                if (a.optString("id").matches("\\d+\\.\\d+")) showLicenses(a.optString("id")); else showCredits();
            });
        } catch (java.io.IOException | org.json.JSONException e) { notice("error", title, e.toString()); }
    }

    @Override public void onBackPressed() {
        if (sheet != null && sheet.back()) return;
        if (selection != null) { endSelection(); return; }
        super.onBackPressed();
    }

    private int dp(float n) { return Math.round(n * getResources().getDisplayMetrics().density); }
    private GradientDrawable pill(int color, float radius) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(color);
        d.setCornerRadius(dp(radius));
        return d;
    }
    /** A short message in the web layer (Inter, like the rest), instead of Android's toast in the system font. */
    private void toast(String text) { sheet.toast(text); }
    private void toast(int text) { sheet.toast(getString(text)); }

    private TextView text(String value, float size, int color, Typeface face) {
        TextView v = new TextView(this);
        v.setText(value);
        v.setTextSize(TypedValue.COMPLEX_UNIT_SP, size);
        v.setTextColor(color);
        v.setTypeface(face);
        v.setIncludeFontPadding(false);
        return v;
    }

    private void palette() {
        dark = org.wolfnative.sample.WebSheet.dark(this);
        PAGE = dark ? Color.rgb(14, 14, 16) : Color.rgb(244, 244, 245);
        SURFACE = dark ? Color.rgb(28, 28, 32) : Color.WHITE;
        RAISED = dark ? Color.rgb(42, 42, 48) : Color.rgb(232, 232, 235);
        INK = dark ? Color.rgb(244, 244, 245) : Color.rgb(24, 24, 27);
        INK2 = dark ? Color.rgb(196, 196, 204) : Color.rgb(82, 82, 91);
        MUTED = dark ? Color.rgb(130, 130, 142) : Color.rgb(138, 138, 148);
        ORANGE = dark ? Color.rgb(240, 110, 30) : Color.rgb(228, 95, 7);
        ON_ACCENT = Color.WHITE;
        // Same values as ui-web/src/index.css (data-palette); ORANGE is the accent read as text.
        switch (org.wolfnative.sample.WebSheet.theme(this)) {
            case "cetacean": colors(0xFF150A35, 0xFF2C2249, 0xFF443B5D, 0xFFFFFFFF, 0xFFD0CED7, 0xFFA19DAE, 0xFFB894FF, 0xFF150A35); break;
            case "ember": colors(0xFF0F0E17, 0xFF1C1A2B, 0xFF2B293F, 0xFFFFFFFE, 0xFFA7A9BE, 0xFF8284A0, 0xFFFF8906, 0xFF0F0E17); break;
            case "violet": colors(0xFF16161A, 0xFF242629, 0xFF32343A, 0xFFFFFFFE, 0xFF94A1B2, 0xFF868A94, 0xFFA287FF, 0xFF16161A); break;
        }
    }

    private void colors(int page, int surface, int raised, int ink, int ink2, int muted, int accent, int onAccent) {
        PAGE = page; SURFACE = surface; RAISED = raised; INK = ink; INK2 = ink2; MUTED = muted; ORANGE = accent; ON_ACCENT = onAccent;
    }

    /** Status and navigation bars in the theme: dark icons on light pages, light icons on dark ones. */
    private void systemBars() {
        getWindow().setStatusBarColor(PAGE);
        getWindow().setNavigationBarColor(PAGE);
        getWindow().getDecorView().setSystemUiVisibility(dark ? 0 : View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR | View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR);
    }

    private FrameLayout iconButton(int drawable, int label) {
        FrameLayout button = new FrameLayout(this);
        button.setBackground(pill(SURFACE, 12));
        button.setContentDescription(getString(label));
        button.setClickable(true);
        button.setFocusable(true);
        ImageView icon = new ImageView(this);
        icon.setImageResource(drawable);
        icon.setColorFilter(INK);
        button.addView(icon, new FrameLayout.LayoutParams(dp(22), dp(22), Gravity.CENTER));
        return button;
    }

    /** Android may close the library while the player picks a file: what it was for is kept. */
    @Override protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        if (saveGame != null) out.putString("saveGame", saveGame.getPath());
        if (saveFile != null) out.putString("saveFile", saveFile.getPath());
        if (coverFor != null) out.putString("coverFor", coverFor.getPath());
    }
    private void restorePicked(Bundle state) {
        if (state == null) return;
        String game = state.getString("saveGame"), file = state.getString("saveFile"), cover = state.getString("coverFor");
        if (cover != null) coverFor = new File(cover);
        if (game == null) return;
        try { saveInfo = new org.json.JSONObject(new String(java.nio.file.Files.readAllBytes(new File(game, "wolfrium.json").toPath()), java.nio.charset.StandardCharsets.UTF_8)); }
        catch (Exception gone) { return; }
        saveGame = new File(game);
        if (file != null) saveFile = new File(file);
    }

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        restorePicked(state);
        org.wolfnative.sample.ErrorLog.install(this);
        // Own light/dark themes: the phone's forced dark mode (Honor HwForceDarkManager) must not repaint our views;
        // it blanked Wolfrium's fox in the library while scrolling.
        if (android.os.Build.VERSION.SDK_INT >= 29) getWindow().getDecorView().setForceDarkAllowed(false);
        getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        // Inter (SIL OFL, engine-assets/wolfrium/Inter-OFL.txt), the font of the web screens (BoardUI); Inter Display for titles.
        regular = Typeface.createFromAsset(getAssets(), "wolfrium/Inter-Regular.ttf");
        semibold = Typeface.createFromAsset(getAssets(), "wolfrium/Inter-SemiBold.ttf");
        display = Typeface.createFromAsset(getAssets(), "wolfrium/InterDisplay-SemiBold.ttf");
        stage = new FrameLayout(this);
        setContentView(stage);
        buildLibrary();
        sheet = new org.wolfnative.sample.WebSheet(this, stage);
        welcomeVoice();
        org.wolfnative.sample.ErrorLog.lastTimeClosed(this, this::closedByItself);
    }

    /** The app ended by itself the last time: the log is offered while the player still remembers it. */
    private void closedByItself(String game) {
        if (!sheet.isShowing()) org.wolfnative.sample.ErrorLog.show(this, sheet, () -> {}); // else it stays in the settings
    }

    /** First time the app opens: the spoken welcome (res/raw/welcome.mp3) and a notice pointing to the guide (Ayuda).
     *  Key "welcome_voice2": the voice came back after being removed, so it plays once more for everyone. */
    private void welcomeVoice() {
        android.content.SharedPreferences prefs = getSharedPreferences("library", MODE_PRIVATE);
        if (prefs.getBoolean("welcome_voice2", false)) return;
        prefs.edit().putBoolean("welcome_voice2", true).apply();
        stage.postDelayed(() -> {
            if (isFinishing()) return;
            waveNotice(getString(R.string.welcome), getString(R.string.welcome_text), true, true);
            stopHowl();
            howl = android.media.MediaPlayer.create(this, R.raw.welcome);
            if (howl == null) return;
            howl.setOnCompletionListener(p -> stopHowl());
            howl.start();
        }, 600);
    }

    /** Builds the library screen in the current theme (again after the theme setting changes). */
    private void buildLibrary() {
        palette();
        String query = search == null ? "" : search.getText().toString();
        if (root != null) stage.removeView(root);
        if (selectionBar != null) { stage.removeView(selectionBar); selectionBar = null; selectionShown = false; } // built again in the new theme
        systemBars();
        // One scroll for everything: the heading, "Todos los juegos" and the search scroll away with the games.
        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.setVerticalScrollBarEnabled(false);
        scroll.setBackgroundColor(PAGE);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(16), dp(28), dp(16), dp(12));
        scroll.addView(root);
        if (Build.VERSION.SDK_INT >= 30) scroll.setOnApplyWindowInsetsListener((v, insets) -> {
            android.graphics.Insets bars = insets.getInsets(WindowInsets.Type.systemBars());
            root.setPadding(dp(16), bars.top + dp(28), dp(16), bars.bottom + dp(12));
            return insets;
        });

        LinearLayout header = new LinearLayout(this);
        header.setGravity(Gravity.CENTER_VERTICAL);
        ImageView logo = new ImageView(this);
        logo.setImageBitmap(fox());
        logo.setScaleType(ImageView.ScaleType.FIT_CENTER);
        header.addView(logo, new LinearLayout.LayoutParams(dp(44), dp(44)));
        TextView title = text(getString(R.string.app_name), 20, INK, display);
        title.setMaxLines(1); // beside three buttons, large text on a small phone does not fit at its size
        title.setAutoSizeTextTypeUniformWithConfiguration(10, 20, 1, android.util.TypedValue.COMPLEX_UNIT_SP);
        title.setGravity(Gravity.CENTER_VERTICAL);
        for (View v : new View[]{logo, title}) { v.setOnClickListener(x -> titleTap()); v.setSoundEffectsEnabled(false); }
        logo.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        LinearLayout.LayoutParams titleLp = new LinearLayout.LayoutParams(0, dp(48), 1); // the whole height of the bar
        titleLp.leftMargin = dp(8);
        header.addView(title, titleLp);
        FrameLayout update = iconButton(R.drawable.ic_update, R.string.update);
        update.setOnClickListener(v -> checkForUpdates());
        header.addView(update, new LinearLayout.LayoutParams(dp(48), dp(48)));
        FrameLayout help = iconButton(R.drawable.ic_help, R.string.help);
        help.setOnClickListener(v -> waveNotice(getString(R.string.help), getString(R.string.dev_note), true, false, v));
        LinearLayout.LayoutParams helpLp = new LinearLayout.LayoutParams(dp(48), dp(48));
        helpLp.leftMargin = dp(8);
        header.addView(help, helpLp);
        FrameLayout settings = iconButton(R.drawable.ic_settings, R.string.settings);
        LinearLayout.LayoutParams settingsLp = new LinearLayout.LayoutParams(dp(48), dp(48));
        settingsLp.leftMargin = dp(8);
        header.addView(settings, settingsLp);
        settings.setOnClickListener(v -> showSettings());
        // The heading, "Todos los juegos" and the search line up with the game covers (row padding 8dp), not the screen edge.
        LinearLayout.LayoutParams headerLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        headerLp.leftMargin = headerLp.rightMargin = dp(8);
        root.addView(header, headerLp);

        LinearLayout section = new LinearLayout(this);
        section.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams sectionLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(48));
        sectionLp.topMargin = dp(22);
        sectionLp.leftMargin = sectionLp.rightMargin = dp(8);
        root.addView(section, sectionLp);
        TextView sectionTitle = text(getString(R.string.title), 18, INK, display);
        section.addView(sectionTitle, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        TextView add = text(getString(R.string.add_new).replace("+ ", ""), 15, INK, semibold); // the texts keep "+ ", the button draws it
        android.graphics.drawable.Drawable plus = getDrawable(R.drawable.ic_add).mutate();
        plus.setTint(INK);
        plus.setBounds(0, 0, dp(18), dp(18));
        add.setCompoundDrawablesRelative(plus, null, null, null);
        add.setCompoundDrawablePadding(dp(7));
        add.setGravity(Gravity.CENTER);
        add.setMinHeight(dp(48));
        add.setOnClickListener(v -> chooseSource());
        section.addView(add);

        LinearLayout tools = new LinearLayout(this);
        tools.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams toolsLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(48));
        toolsLp.topMargin = dp(4);
        toolsLp.leftMargin = toolsLp.rightMargin = dp(8);
        root.addView(tools, toolsLp);
        LinearLayout searchBox = new LinearLayout(this);
        searchBox.setGravity(Gravity.CENTER_VERTICAL);
        searchBox.setPadding(dp(12), 0, dp(10), 0);
        searchBox.setBackground(pill(SURFACE, 12));
        ImageView magnifier = new ImageView(this);
        magnifier.setImageResource(R.drawable.ic_search);
        magnifier.setColorFilter(MUTED);
        searchBox.addView(magnifier, new LinearLayout.LayoutParams(dp(19), dp(19)));
        search = new EditText(this);
        search.setSingleLine(true);
        search.setBackgroundColor(Color.TRANSPARENT);
        search.setHint(R.string.search_hint);
        search.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        search.setTextColor(INK);
        search.setHintTextColor(MUTED);
        search.setTypeface(regular);
        search.setPadding(dp(11), 0, 0, 0);
        searchBox.addView(search, new LinearLayout.LayoutParams(0, dp(48), 1));
        tools.addView(searchBox, new LinearLayout.LayoutParams(0, dp(48), 1));
        // Library order: a dropdown anchored under this button (ui-web «dropdown» screen).
        FrameLayout sort = iconButton(R.drawable.ic_sort, R.string.sort_games);
        sort.setOnClickListener(this::chooseOrder);
        LinearLayout.LayoutParams sortLp = new LinearLayout.LayoutParams(dp(48), dp(48));
        sortLp.leftMargin = dp(14);
        tools.addView(sort, sortLp);
        // List or grid: a dropdown like the order's, beside it.
        FrameLayout layout = iconButton(R.drawable.ic_grid, R.string.layout_games);
        layout.setOnClickListener(this::chooseLayout);
        LinearLayout.LayoutParams layoutLp = new LinearLayout.LayoutParams(dp(48), dp(48));
        layoutLp.leftMargin = dp(10);
        tools.addView(layout, layoutLp);

        games = new LinearLayout(this);
        games.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams gamesLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, 1); // the rest of the screen
        gamesLp.topMargin = dp(27);
        root.addView(games, gamesLp);
        this.root = scroll;
        stage.addView(scroll, 0, new FrameLayout.LayoutParams(-1, -1));
        // A view added after the window's first layout gets no insets until asked: without this the rebuilt
        // library (after a theme change) loses its status-bar padding and sits under the clock.
        scroll.requestApplyInsets();
        search.setText(query);
        search.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) { showGames(); }
            @Override public void afterTextChanged(Editable e) {}
        });
    }

    /** A Kirikiri game was opened: it runs in another process, so only Android can say that it closed by itself. */
    private boolean otherProcess;

    @Override protected void onResume() {
        super.onResume();
        if (otherProcess) {
            otherProcess = false;
            stage.postDelayed(() -> org.wolfnative.sample.ErrorLog.lastTimeClosed(this, this::closedByItself), 1500); // Android takes a moment to note it
        }
        GameImport.cleanInterrupted(this);
        if (games != null) showGames();
        GameImport.attach(importListener);
        if (linkAsked) { linkAsked = false; if (linkThenPick) pickFolder(canReadStorage() ? PICK_LINK : PICK_FOLDER); linkThenPick = false; }
        debugHooks();
    }

    /**
     * Development checks over adb, debuggable builds only: "importDir" imports a folder copied (adb run-as) into files/debug-import
     * (the same import as the folder picker, minus the picker); "play" opens an imported game by folder.
     */
    /** Debug builds: "--ez trace true" with "play" opens the game with Interpreter.TRACE (trace.txt). */
    private boolean debugTrace;

    private void debugHooks() {
        if ((getApplicationInfo().flags & android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) == 0) return;
        Intent in = getIntent();
        String dir = in.getStringExtra("importDir"), play = in.getStringExtra("play");
        debugTrace = in.getBooleanExtra("trace", false);
        in.removeExtra("importDir"); in.removeExtra("play"); in.removeExtra("trace");
        File allowed = new File(getFilesDir(), "debug-import"); // filled with adb run-as
        if (dir != null && allowed != null) {
            File folder = new File(dir);
            try {
                if (folder.getCanonicalPath().startsWith(allowed.getCanonicalPath() + File.separator)) {
                    GameImport.startLocal(this, folder, importListener);
                    showProgress(getString(R.string.import_convert), null, true, null);
                }
            } catch (java.io.IOException ignored) { }
        }
        String archive = in.getStringExtra("importArchive"); // a .zip/.rar/.7z pushed into debug-import
        in.removeExtra("importArchive");
        if (archive != null) {
            File f = new File(archive);
            try {
                if (f.getCanonicalPath().startsWith(allowed.getCanonicalPath() + File.separator)) {
                    GameImport.startArchive(this, android.net.Uri.fromFile(f), f.getName(), importListener);
                    showProgress(getString(R.string.import_convert), null, true, null);
                }
            } catch (java.io.IOException ignored) { }
        }
        if (play != null) {
            File game = new File(GameImport.gamesDir(this), play);
            if (game.isDirectory() && !play.contains("/") && !play.startsWith(".")) {
                try { openImported(game, new org.json.JSONObject(new String(java.nio.file.Files.readAllBytes(new File(game, "wolfrium.json").toPath()), java.nio.charset.StandardCharsets.UTF_8))); }
                catch (Exception e) { android.util.Log.e("Wolfrium", "play", e); }
            }
        }
    }

    @Override protected void onPause() { super.onPause(); GameImport.attach(null); hideProgress(); stopHowl(); }

    private int titleTaps;
    private long lastTitleTap;
    private android.media.MediaPlayer howl;

    /** Three taps in a row on the title or its fox: the wolf howls. */
    private void titleTap() {
        if (howl != null) { titleTaps = 0; return; } // it ends first; then three new taps
        long now = android.os.SystemClock.uptimeMillis();
        titleTaps = now - lastTitleTap <= 900 ? titleTaps + 1 : 1;
        lastTitleTap = now;
        if (titleTaps < 3) return;
        titleTaps = 0;
        howl = android.media.MediaPlayer.create(this, R.raw.wolf_sound);
        if (howl == null) return;
        howl.setOnCompletionListener(p -> stopHowl());
        howl.start();
    }

    private void stopHowl() {
        if (howl != null) { howl.release(); howl = null; }
    }

    /** "+ Add game": the unzipped folder, or a .zip that is unpacked while it is imported. */
    private void chooseSource() {
        if (GameImport.busy()) return;
        org.json.JSONObject menu = org.wolfnative.sample.WebSheet.menu("plus", getString(R.string.add_new).replace("+ ", ""), null, false,
            org.wolfnative.sample.WebSheet.section(null,
                org.wolfnative.sample.WebSheet.item("folder", "folder", getString(R.string.add_folder), getString(R.string.add_folder_detail)),
                org.wolfnative.sample.WebSheet.item("zip", "zip", getString(R.string.add_zip), getString(R.string.add_zip_detail))));
        sheet.show(menu, a -> {
            if (!a.optBoolean("closed")) return;
            String id = a.optString("id");
            if ("folder".equals(id)) pickLinkedFolder();
            else if ("zip".equals(id)) {
                Intent pick = new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*"); // any file: phones label .rar and .7z differently; the import checks the contents
                try { startActivityForResult(pick, PICK_ZIP); } catch (Exception ex) { toast(R.string.import_failed); }
            }
        });
    }

    /** System folder picker (Storage Access Framework): only the chosen folder becomes readable, nothing is written to it. */
    private void pickFolder() { pickFolder(PICK_FOLDER); }

    private void pickFolder(int request) {
        if (GameImport.busy()) return;
        Intent pick = new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE);
        pick.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        try { startActivityForResult(pick, request); }
        catch (Exception ex) { toast(R.string.import_failed); }
    }

    /** Set while the user is in the All files access screen; the picker opens when they come back with it granted. */
    private boolean linkAsked;

    private boolean canReadStorage() {
        if (android.os.Build.VERSION.SDK_INT >= 30) return android.os.Environment.isExternalStorageManager();
        return checkSelfPermission(android.Manifest.permission.READ_EXTERNAL_STORAGE) == android.content.pm.PackageManager.PERMISSION_GRANTED;
    }

    /**
     * "Folder": the game is played from where it is, nothing is copied (GameImport.start linked). Needs All files
     * access; without it the folder is copied as before.
     */
    private void pickLinkedFolder() {
        if (canReadStorage()) { pickFolder(PICK_LINK); return; }
        linkThenPick = true;
        pickLinkedPermission();
    }

    /** After the permission is granted: open the folder picker (adding a game) or nothing (opening one). */
    private boolean linkThenPick;

    private void pickLinkedPermission() {
        sheet.show(org.wolfnative.sample.WebSheet.notice("info", getString(R.string.link_permission_title), getString(R.string.link_permission), null,
                "ok|" + getString(R.string.ok) + "|primary"), a -> {
            if (!a.optBoolean("closed") || !"ok".equals(a.optString("id"))) return;
            if (android.os.Build.VERSION.SDK_INT >= 30) {
                linkAsked = true;
                try { startActivity(new Intent(android.provider.Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, android.net.Uri.parse("package:" + getPackageName()))); }
                catch (Exception e) { startActivity(new Intent(android.provider.Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION)); }
            } else requestPermissions(new String[]{android.Manifest.permission.READ_EXTERNAL_STORAGE}, PICK_LINK);
        });
    }

    @Override public void onRequestPermissionsResult(int request, String[] permissions, int[] results) {
        super.onRequestPermissionsResult(request, permissions, results);
        if (request == PICK_LINK && linkThenPick) pickFolder(canReadStorage() ? PICK_LINK : PICK_FOLDER);
        linkThenPick = false;
    }

    @Override protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (request == PICK_FONTS && result == RESULT_OK && data != null) {
            HashSet<android.net.Uri> files = new HashSet<>();
            if (data.getData() != null) files.add(data.getData());
            android.content.ClipData clip = data.getClipData();
            if (clip != null) for (int i=0; i<clip.getItemCount(); i++) files.add(clip.getItemAt(i).getUri());
            files.remove(null);
            if (files.isEmpty()) return;
            showProgress(getString(R.string.import_fonts));
            new Thread(() -> {
                int count = 0;
                for (android.net.Uri uri : files)
                    if (org.wolfnative.sample.GameFonts.importFont(getApplicationContext(), uri)) count++;
                String summary = getString(R.string.fonts_result, count, files.size());
                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed()) return;
                    hideProgress();
                    notice("success", getString(R.string.import_fonts), summary);
                });
            }, "ImportFonts").start();
            return;
        }
        if (request == IMPORT_SAVES) {
            if (result == RESULT_OK && data != null && data.getData() != null) importSaves(new GameImport.SafTree(getContentResolver(), data.getData()));
            else saveTransfer(IMPORT_SAVE, null);
            return;
        }
        if (request == EXPORT_SAVE || request == IMPORT_SAVE) {
            android.content.ClipData many = request == IMPORT_SAVE && result == RESULT_OK && data != null ? data.getClipData() : null;
            if (many != null && many.getItemCount() > 1) { importSaves(many); return; }
            android.net.Uri one = result != RESULT_OK || data == null ? null : data.getData() != null || many == null ? data.getData() : many.getItemAt(0).getUri();
            saveTransfer(request, one);
            return;
        }
        if (request == PICK_COVER) {
            File dir = coverFor;
            coverFor = null;
            if (dir != null && result == RESULT_OK && data != null && data.getData() != null) setCover(dir, data.getData());
            return;
        }
        if (request == PICK_ZIP) {
            if (result != RESULT_OK || data == null || data.getData() == null || GameImport.busy()) return;
            GameImport.startArchive(this, data.getData(), pickedName(data.getData()), importListener);
            showProgress(getString(R.string.import_convert), null, true, null);
            return;
        }
        if (request != PICK_FOLDER && request != PICK_LINK || result != RESULT_OK || data == null || data.getData() == null) return;
        GameImport.start(this, data.getData(), request == PICK_LINK, importListener);
        showProgress(getString(R.string.import_convert), null, true, null);
    }

    /** Saves the picked image as the game's picture (cover.jpg, cropped square, 512 px) and names it in wolfrium.json. */
    private void setCover(File dir, android.net.Uri uri) {
        new Thread(() -> {
            boolean ok = false;
            try {
                android.graphics.BitmapFactory.Options o = new android.graphics.BitmapFactory.Options();
                o.inJustDecodeBounds = true;
                try (java.io.InputStream in = getContentResolver().openInputStream(uri)) { android.graphics.BitmapFactory.decodeStream(in, null, o); }
                int side = Math.min(o.outWidth, o.outHeight), sample = 1;
                while (side / (sample * 2) >= 512) sample *= 2;
                o = new android.graphics.BitmapFactory.Options();
                o.inSampleSize = sample;
                android.graphics.Bitmap bm;
                try (java.io.InputStream in = getContentResolver().openInputStream(uri)) { bm = android.graphics.BitmapFactory.decodeStream(in, null, o); }
                if (bm != null) {
                    int s = Math.min(bm.getWidth(), bm.getHeight());
                    android.graphics.Bitmap square = android.graphics.Bitmap.createBitmap(bm, (bm.getWidth() - s) / 2, (bm.getHeight() - s) / 2, s, s);
                    if (s > 512) square = android.graphics.Bitmap.createScaledBitmap(square, 512, 512, true);
                    try (java.io.OutputStream out = new java.io.FileOutputStream(new File(dir, "cover.jpg"))) {
                        square.compress(android.graphics.Bitmap.CompressFormat.JPEG, 90, out);
                    }
                    File json = new File(dir, "wolfrium.json");
                    org.json.JSONObject info = new org.json.JSONObject(new String(java.nio.file.Files.readAllBytes(json.toPath()), java.nio.charset.StandardCharsets.UTF_8));
                    info.put("cover", "cover.jpg");
                    java.nio.file.Files.write(json.toPath(), info.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8));
                    ok = true;
                }
            } catch (Exception e) { android.util.Log.e("Wolfrium", "Cover", e); }
            boolean done = ok;
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                if (done) showGames();
                else toast(tr("No se pudo usar esa imagen", "Couldn't use that image"));
            });
        }, "WolfriumCover").start();
    }

    private void showProgress(String text) { showProgress(text, null, false, null); }

    /**
     * The progress screen. With a picture (the game's cover, or Wolfrium's fox when `picture` is null) it is a BoardUI modal with
     * the picture, the game's name and a progress bar that fills when the work ends (revealProgress); without one, a spinner.
     */
    private void showProgress(String text, android.graphics.drawable.Drawable picture, boolean pictured, String name) {
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        if (!progressShown) {
            progressShown = true;
            progressPicture = pictured;
            org.json.JSONObject spec = new org.json.JSONObject();
            try {
                spec.put("type", "progress").put("title", getString(R.string.importing)).put("message", text).put("dismissible", false)
                    .put("okLabel", getString(R.string.ok));
                if (name != null) spec.put("name", name); // the game, when it is known before the work ends (reimport)
            } catch (Exception ignored) {}
            if (pictured) org.wolfnative.sample.WebSheet.image(spec, picture); // null: the fox
            sheet.show(spec, a -> {
                if (!a.optBoolean("closed")) return;
                progressShown = false;
                getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
                Runnable after = afterReveal;
                afterReveal = null;
                if (after != null) after.run();
            });
        } else if (!progressPicture) sheet.progress(text); // the import card says «Convirtiendo datos…», or which game of how many (game())
    }

    /** The work behind the progress screen succeeded: shows the finished picture; once the user leaves it, runs `after`. */
    private void revealProgress(String title, Runnable after) {
        if (!progressShown || !progressPicture) { hideProgress(); after.run(); return; }
        afterReveal = after;
        // The screen stays on «Importado» until the user taps it or presses back; then it answers and `after` runs.
        sheet.reveal(getString(R.string.ready), title);
    }

    private void hideProgress() {
        getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        afterReveal = null;
        if (progressShown) { progressShown = false; sheet.hide(); }
    }
    private boolean progressPicture;
    private Runnable afterReveal;

    private void chooseLayout(View button) {
        String now = String.valueOf(gridSetting());
        org.json.JSONObject menu = org.wolfnative.sample.WebSheet.dropdown(sheet.anchor(button), tr("Vista", "Layout"), now,
                tr("0|Lista", "0|List"), tr("3|Cuadrícula de 3", "3|Grid of 3"), tr("4|Cuadrícula de 4", "4|Grid of 4"), tr("5|Cuadrícula de 5", "5|Grid of 5"));
        sheet.show(menu, a -> {
            if (!a.optBoolean("closed")) return;
            String id = a.optString("id");
            if (id.startsWith("__") || id.equals(now)) return;
            getSharedPreferences("library", MODE_PRIVATE).edit().putInt("grid", Integer.parseInt(id)).apply();
            showGames();
        });
    }

    private void chooseOrder(View button) {
        android.content.SharedPreferences prefs = getSharedPreferences("library", MODE_PRIVATE);
        org.json.JSONObject menu = org.wolfnative.sample.WebSheet.dropdown(sheet.anchor(button), tr("Ordenar por", "Sort by"), prefs.getString("sort", "played"),
                tr("played|Jugados recientemente", "played|Recently played"),
                tr("added|Añadidos recientemente", "added|Recently added"),
                tr("name|Nombre (A–Z)", "name|Name (A–Z)"));
        sheet.show(menu, a -> {
            if (!a.optBoolean("closed")) return;
            String id = a.optString("id");
            if (id.startsWith("__") || id.equals(prefs.getString("sort", "played"))) return;
            prefs.edit().putString("sort", id).apply();
            showGames();
        });
    }

    /** Games copied into files/games/<folder>: wolfrium.json (name, format, screen) beside the engine's json/. */
    private void showImported(String filter) {
        File[] dirs = GameImport.gamesDir(this).listFiles(f -> f.isDirectory() && !f.getName().startsWith("."));
        if (dirs == null) return;
        android.content.SharedPreferences order = getSharedPreferences("library", MODE_PRIVATE);
        java.util.Map<File, org.json.JSONObject> infos = new java.util.HashMap<>();
        java.util.List<File> list = new java.util.ArrayList<>();
        for (File dir : dirs) {
            File json = new File(dir, "wolfrium.json");
            try { infos.put(dir, new org.json.JSONObject(new String(java.nio.file.Files.readAllBytes(json.toPath()), java.nio.charset.StandardCharsets.UTF_8))); }
            catch (Exception e) { continue; }
            list.add(dir);
            // When the game came in: kept once, so later edits of wolfrium.json (cover, reimport) do not move it.
            if (!order.contains("added:" + dir.getName())) order.edit().putLong("added:" + dir.getName(), json.lastModified()).apply();
        }
        Comparator<File> byName = Comparator.comparing(d -> infos.get(d).optString("name", d.getName()), String.CASE_INSENSITIVE_ORDER);
        Comparator<File> byAdded = Comparator.comparingLong((File d) -> order.getLong("added:" + d.getName(), 0)).reversed();
        String how = order.getString("sort", "played");
        list.sort("name".equals(how) ? byName
                : "added".equals(how) ? byAdded.thenComparing(byName)
                : Comparator.comparingLong((File d) -> order.getLong("played:" + d.getName(), 0)).reversed().thenComparing(byAdded).thenComparing(byName));
        list.sort(Comparator.comparing((File d) -> !favorite(d))); // favourites first, each group in the chosen order
        for (File dir : list) {
            org.json.JSONObject info = infos.get(dir);
            String name = info.optString("name", dir.getName());
            if (!name.toLowerCase(Locale.ROOT).contains(filter)) continue;
            imported++;
            visibleDirs.add(dir);
            String family = "wolf3".equals(info.optString("formatFamily")) ? "3" : "2";
            String first = Kirikiri.is(info) ? Kirikiri.label(dir, info) : getString(R.string.imported, family, info.optInt("screenWidth"), info.optInt("screenHeight"));
            String title = info.optString("title").trim();
            String second = title.isEmpty() || title.equals(name) ? "" : "  |  " + title;
            // Game.dat's title-bar text (the version on PC), read once from the imported copy and kept in wolfrium.json.
            if (!info.has("titleSuffix")) {
                String suffix = org.wolfnative.sample.WolfImporter.titleSuffix(dir);
                try {
                    info.put("titleSuffix", suffix);
                    java.nio.file.Files.write(new File(dir, "wolfrium.json").toPath(), info.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8));
                } catch (Exception ignored) {}
            }
            String suffix=info.optString("titleSuffix");
            String version=gameVersion(suffix,title);
            if (version.isEmpty()) version=info.optString("historyVersion");
            if (version.isEmpty())
                version=archivedVersion(dir,ReleaseHistory.date(suffix));
            if (version.isEmpty()) version=gameVersion(name,dir.getName());
            if (version.isEmpty() && Kirikiri.is(info)) version=null; // these games do not say theirs: nothing instead of "unknown"
            ImageView cover = new ImageView(this);
            cover.setImageBitmap(fox());
            cover.setTag("fox"); // no cover yet: Wolfrium's fox, whole and without a tile behind it
            // Optional cover: an image in the game folder named by wolfrium.json "cover".
            File coverFile = info.optString("cover").isEmpty() ? null : new File(dir, info.optString("cover"));
            if (coverFile != null && coverFile.isFile()) {
                android.graphics.Bitmap bm = android.graphics.BitmapFactory.decodeFile(coverFile.getAbsolutePath());
                if (bm != null) { cover.setImageBitmap(bm); cover.setTag(null); }
            }
            org.json.JSONObject gameInfo = info;
            // wolfrium.json "status": "complete" once the game was played through on this engine without errors.
            boolean complete = "complete".equals(info.optString("status"));
            String badge = complete ? getString(R.string.status_complete) : getString(R.string.beta_engine, engineVersion());
            selectedNow = selection != null && selection.contains(dir);
            favoriteNow = favorite(dir);
            addRow(cover, name, first, second, badge, version, v -> { if (selection != null) toggle(dir); else selectEngine(dir, gameInfo); }, v -> {
                // Hold: selection mode with this game; then tap others and delete them together (bar at the bottom).
                if (selection == null) selection = new java.util.LinkedHashSet<>();
                toggle(dir);
                return true;
            });
            selectedNow = favoriteNow = false;
        }
    }

    private int imported;

    /** Favourites (SharedPreferences "library", "fav:<folder>") come first in the library, whatever its order. */
    private boolean favorite(File dir) { return getSharedPreferences("library", MODE_PRIVATE).getBoolean("fav:" + dir.getName(), false); }

    private void setFavorite(File dir, boolean on) {
        android.content.SharedPreferences.Editor e = getSharedPreferences("library", MODE_PRIVATE).edit();
        if (on) e.putBoolean("fav:" + dir.getName(), true); else e.remove("fav:" + dir.getName());
        e.apply();
    }

    private void selectEngine(File dir, org.json.JSONObject info) { selectEngine(dir, info, null); }
    /** marked: the saves that come already selected (back from "Delete"), or null. */
    private void selectEngine(File dir, org.json.JSONObject info, java.util.Set<String> marked) {
        String title = info.optString("title", dir.getName());
        boolean kirikiri = Kirikiri.is(info);
        // The page shows the name the library shows (Game.dat's title can be a credit line, e.g. "Translated by ...").
        org.json.JSONObject menu = org.wolfnative.sample.WebSheet.menu("play", info.optString("name", title), null, false,
            hasRetrom() && !kirikiri
                ? org.wolfnative.sample.WebSheet.section(tr("Elige el motor gráfico", "Choose a game engine"),
                    org.wolfnative.sample.WebSheet.item("native", "play", "Wolfrium", tr("Nativo · Tus partidas", "Native · Your saves")),
                    org.wolfnative.sample.WebSheet.item("retrom", "fast", "Retrom", tr("Web · Más lento, sin partidas", "Web · Slower, no saves")))
                : org.wolfnative.sample.WebSheet.section(null,
                    org.wolfnative.sample.WebSheet.item("native", "play", tr("Jugar", "Play"), tr("Tus partidas", "Your saves"))),
            selectable(kirikiri ? kirikiriSaves(dir) : savesSection(dir), marked),
            org.wolfnative.sample.WebSheet.section(null,
                org.wolfnative.sample.WebSheet.item("favorite", "star", getString(favorite(dir) ? R.string.favorite_remove : R.string.favorite_add), null),
                org.wolfnative.sample.WebSheet.item("reimport", "refresh", tr("Reimportar", "Import again"), null),
                org.wolfnative.sample.WebSheet.item("cover", "brush", tr("Cambiar icono", "Change Icon"), null)));
        org.wolfnative.sample.WebSheet.image(menu, org.wolfnative.sample.WebSheet.gameImage(this, dir));
        sheet.show(menu, action -> {
            if (!action.optBoolean("closed")) return;
            String id = action.optString("id");
            if ("native".equals(id)) openImported(dir,info);
            else if ("favorite".equals(id)) {
                boolean on = !favorite(dir);
                setFavorite(dir, on);
                showGames();
                toast(on ? R.string.favorite_added : R.string.favorite_removed);
            }
            else if ("retrom".equals(id)) openWeb(dir,title,id);
            else if ("reimport".equals(id) && kirikiri && !kirikiriHere(dir, info)) return;
            else if ("reimport".equals(id)) reconvert(dir, info, () -> toast(tr("Juego reimportado", "Game imported again")));
            else if (id.startsWith("save:")) saveMenu(dir, info, new File(new File(dir, "saves"), id.substring(5)));
            else if ("nosaves".equals(id)) selectEngine(dir, info);
            else if ("deletesaves".equals(id)) deleteSaves(dir, info, texts(action.optJSONArray("ids")));
            else if ("exportsaves".equals(id)) {
                saveGame = dir; saveInfo = info;
                Intent out = new Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("application/zip")
                        .putExtra(Intent.EXTRA_TITLE, info.optString("name", dir.getName()) + " - saves.zip");
                try { startActivityForResult(out, EXPORT_SAVE); } catch (android.content.ActivityNotFoundException ex) { saveGame = null; selectEngine(dir, info); }
            }
            else if ("importsave".equals(id)) {
                saveGame = dir; saveInfo = info;
                Intent pick = new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*")
                        .putExtra(Intent.EXTRA_ALLOW_MULTIPLE, !Kirikiri.is(info));
                try { startActivityForResult(pick, IMPORT_SAVE); } catch (android.content.ActivityNotFoundException ex) { saveGame = null; }
            }
            else if ("importsaves".equals(id)) {
                saveGame = dir; saveInfo = info;
                try { startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), IMPORT_SAVES); }
                catch (android.content.ActivityNotFoundException ex) { saveGame = null; }
            }
            else if ("cover".equals(id)) {
                coverFor = dir;
                Intent pick = new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("image/*");
                try { startActivityForResult(pick, PICK_COVER); } catch (android.content.ActivityNotFoundException ex) { coverFor = null; }
            }
        });
    }

    // ---------------------------------------------------------------- «Mis partidas»
    // Wolfrium's saves live in files/games/<game>/saves under the names the game gives them (Save/SaveData01.sav,
    // Save/System.sav...). They hold the engine's state as JSON; a binary .sav of the PC player is converted on import.

    /** Every .sav under the game's saves folder: numbered saves in order, then the rest (System.sav...). */
    private static java.util.List<File> saves(File dir) {
        java.util.List<File> out = new java.util.ArrayList<>();
        java.util.ArrayDeque<File> todo = new java.util.ArrayDeque<>();
        todo.add(new File(dir, "saves"));
        while (!todo.isEmpty()) {
            File[] entries = todo.poll().listFiles();
            if (entries == null) continue;
            for (File f : entries) {
                if (f.isDirectory()) todo.add(f);
                else if (f.getName().toLowerCase(Locale.ROOT).endsWith(".sav")) out.add(f);
            }
        }
        out.sort(Comparator.comparing((File f) -> saveNumber(f) < 0).thenComparingInt(LibraryActivity::saveNumber)
                .thenComparing(File::getName, String.CASE_INSENSITIVE_ORDER));
        return out;
    }
    /** n of SaveDataNN.sav (the 220–222 save slots), or -1. */
    private static int saveNumber(File f) {
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("(?i)savedata0*(\\d+)\\.sav").matcher(f.getName());
        return m.matches() ? Integer.parseInt(m.group(1)) : -1;
    }
    private static String saveLabel(File f) {
        int n = saveNumber(f);
        if (n >= 0) return tr("Partida ", "Save ") + n;
        if (f.getName().equalsIgnoreCase("System.sav")) return tr("Datos del sistema", "System data");
        return f.getName().substring(0, f.getName().length() - 4);
    }
    private static String saveDetail(File f) {
        return java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.MEDIUM, java.text.DateFormat.SHORT, org.wolfnative.sample.AppLanguage.locale()).format(new java.util.Date(f.lastModified()));
    }
    private static String saveId(File dir, File f) {
        return "save:" + new File(dir, "saves").toPath().relativize(f.toPath()).toString().replace('\\', '/');
    }

    private org.json.JSONObject savesSection(File dir) {
        java.util.List<org.json.JSONObject> items = new java.util.ArrayList<>();
        for (File f : saves(dir)) items.add(org.wolfnative.sample.WebSheet.item(saveId(dir, f), "save", saveLabel(f), saveDetail(f)));
        if (items.isEmpty()) items.add(org.wolfnative.sample.WebSheet.item("nosaves", "save", tr("Aún no hay partidas", "No saves yet"),
                tr("Aparecen aquí cuando guardas en el juego", "They show up here when you save in the game")));
        items.add(org.wolfnative.sample.WebSheet.item("importsave", "save", tr("Importar partida", "Import a save"),
                tr("Del PC o exportada desde Wolfrium. Puedes elegir varias", "From the PC or exported from Wolfrium. You can pick several")));
        items.add(org.wolfnative.sample.WebSheet.item("importsaves", "folder", tr("Importar carpeta de partidas", "Import a folder of saves"),
                tr("Todas las de la carpeta Save del PC", "Every save in the PC's Save folder")));
        return org.wolfnative.sample.WebSheet.section(tr("Mis saves", "My saves"), items.toArray(new org.json.JSONObject[0]));
    }

    /** The same for a Kirikiri game: its own files, and one copy with all of them (see KirikiriSaves). */
    private org.json.JSONObject kirikiriSaves(File dir) {
        KirikiriSaves.repair(dir);
        java.util.List<org.json.JSONObject> items = new java.util.ArrayList<>();
        for (File f : KirikiriSaves.list(new File(dir, "saves"))) items.add(org.wolfnative.sample.WebSheet.item(saveId(dir, f), "save", kirikiriSave(f), saveDetail(f)));
        if (items.isEmpty()) items.add(org.wolfnative.sample.WebSheet.item("nosaves", "save", tr("Aún no hay partidas", "No saves yet"),
                tr("Aparecen aquí cuando guardas en el juego", "They show up here when you save in the game")));
        else items.add(org.wolfnative.sample.WebSheet.item("exportsaves", "folder", tr("Exportar copia", "Export a copy"),
                tr("Todas las partidas, en un .zip", "All the saves, in a .zip")));
        items.add(org.wolfnative.sample.WebSheet.item("importsave", "folder", tr("Importar partidas", "Import saves"),
                tr("De un .zip exportado desde Wolfrium", "From a .zip exported from Wolfrium")));
        return org.wolfnative.sample.WebSheet.section(tr("Mis saves", "My saves"), items.toArray(new org.json.JSONObject[0]));
    }
    private static String kirikiriSave(File f) {
        int n = KirikiriSaves.number(f);
        return n >= 0 ? tr("Partida ", "Save ") + n : f.getName().replaceFirst("\\.[^.]*$", "");
    }

    /** Asks before a copy takes the place of what the game has now. Not on the UI thread. */
    private void readKirikiri(File dir, org.json.JSONObject info, android.net.Uri uri) {
        String from = null, failed = null;
        try (java.io.InputStream in = getContentResolver().openInputStream(uri)) { from = KirikiriSaves.read(dir, in); }
        catch (Exception ex) { failed = ex.toString(); }
        String game = from, error = failed;
        runOnUiThread(() -> {
            if (isFinishing() || isDestroyed()) return;
            if (game == null) {
                sheet.show(org.wolfnative.sample.WebSheet.notice("error", tr("No se puede importar esta partida", "This save cannot be imported"),
                    tr("Elige el .zip que exportaste desde Wolfrium.", "Choose the .zip you exported from Wolfrium."), error, "ok|OK|primary"), b -> { if (b.optBoolean("closed")) selectEngine(dir, info); });
                return;
            }
            sheet.show(org.wolfnative.sample.WebSheet.notice("warning", tr("¿Reemplazar las partidas?", "Replace the saves?"),
                org.wolfnative.sample.AppLanguage.format("Las de la copia, de «%1$s», sustituyen a todas las de este juego y a sus ajustes.", "Those in the copy, from “%1$s”, replace all the saves of this game and its settings.", game),
                null, "cancel|" + getString(R.string.cancel) + "|ghost", "replace|" + tr("Reemplazar", "Replace") + "|primary"), b -> {
                    if (!b.optBoolean("closed")) return;
                    if (!"replace".equals(b.optString("id"))) { KirikiriSaves.cancel(dir); selectEngine(dir, info); return; }
                    try { KirikiriSaves.replace(dir); toast(tr("Partidas importadas", "Saves imported")); }
                    catch (Exception ex) { notice("error", getString(R.string.import_failed), ex.toString()); return; }
                    selectEngine(dir, info);
                });
        });
    }

    /** Holding a save selects it, as with the games of the library; then others, or all, are deleted together (screens.jsx Menu). */
    private org.json.JSONObject selectable(org.json.JSONObject section, java.util.Set<String> marked) {
        try {
            section.put("select", new org.json.JSONObject().put("prefix", "save:").put("answer", "deletesaves")
                    .put("count", tr("%1$d seleccionadas", "%1$d selected")).put("all", tr("Todas", "All"))
                    .put("delete", getString(R.string.delete)).put("cancel", getString(R.string.cancel))
                    .put("marked", new org.json.JSONArray(marked == null ? new java.util.ArrayList<String>() : marked)));
        } catch (org.json.JSONException ignored) {}
        return section;
    }
    private static java.util.Set<String> texts(org.json.JSONArray ids) {
        java.util.Set<String> out = new java.util.LinkedHashSet<>();
        for (int i = 0; ids != null && i < ids.length(); i++) out.add(ids.optString(i));
        return out;
    }

    /** Deletes the selected saves after asking, with how many they are. Cancel returns to the page with them still selected. */
    private void deleteSaves(File dir, org.json.JSONObject info, java.util.Set<String> marked) {
        boolean kirikiri = Kirikiri.is(info);
        java.util.Map<String, File> all = new java.util.LinkedHashMap<>();
        for (File f : kirikiri ? KirikiriSaves.list(new File(dir, "saves")) : saves(dir)) all.put(saveId(dir, f), f);
        marked.retainAll(all.keySet());
        if (marked.isEmpty()) { selectEngine(dir, info); return; }
        sheet.show(org.wolfnative.sample.WebSheet.notice("error", org.wolfnative.sample.AppLanguage.format("Partidas que se van a borrar: %1$d", "Saves to be deleted: %1$d", marked.size()),
                tr("No se pueden recuperar, salvo que hayas exportado una copia.", "They cannot be recovered, unless you exported a copy."),
                null, "cancel|" + getString(R.string.cancel) + "|ghost", "delete|" + getString(R.string.delete) + "|danger"), b -> {
            if (!b.optBoolean("closed")) return;
            if (!"delete".equals(b.optString("id"))) { selectEngine(dir, info, marked); return; }
            int gone = 0;
            for (String one : marked) { File f = all.get(one); if (kirikiri ? KirikiriSaves.delete(f) : f.delete()) gone++; }
            toast(org.wolfnative.sample.AppLanguage.format("Partidas borradas: %1$d", "Saves deleted: %1$d", gone));
            selectEngine(dir, info);
        });
    }

    /** One save: export a copy (to the phone's files) or delete it. Back returns to the game's page. */
    private void saveMenu(File dir, org.json.JSONObject info, File file) {
        boolean inside;
        try { inside = file.isFile() && file.getCanonicalFile().toPath().startsWith(new File(dir, "saves").getCanonicalFile().toPath()); }
        catch (java.io.IOException e) { inside = false; }
        if (!inside) { selectEngine(dir, info); return; }
        org.json.JSONObject delete = org.wolfnative.sample.WebSheet.item("delete", "trash", tr("Borrar", "Delete"), null);
        try { delete.put("style", "danger"); } catch (org.json.JSONException ignored) {}
        // The date as the section title: beside the name in the header it was cut off.
        boolean kirikiri = Kirikiri.is(info);
        String label = kirikiri ? kirikiriSave(file) : saveLabel(file);
        org.json.JSONObject menu = org.wolfnative.sample.WebSheet.menu("save", label, null, false,
            org.wolfnative.sample.WebSheet.section(tr("Guardada el ", "Saved ") + saveDetail(file),
                kirikiri ? null : org.wolfnative.sample.WebSheet.item("export", "folder", tr("Exportar copia", "Export a copy"),
                    tr("Guárdala en el móvil para hacer copia de seguridad", "Keep it on your phone as a backup")),
                delete));
        org.wolfnative.sample.WebSheet.image(menu, org.wolfnative.sample.WebSheet.gameImage(this, dir));
        sheet.show(menu, a -> {
            if (!a.optBoolean("closed")) return;
            String id = a.optString("id");
            if ("export".equals(id)) {
                saveFile = file; saveGame = dir; saveInfo = info;
                Intent out = new Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("application/octet-stream")
                        .putExtra(Intent.EXTRA_TITLE, info.optString("name", dir.getName()) + " - " + file.getName());
                try { startActivityForResult(out, EXPORT_SAVE); } catch (android.content.ActivityNotFoundException ex) { saveFile = null; selectEngine(dir, info); }
            } else if ("delete".equals(id)) {
                org.json.JSONObject ask = org.wolfnative.sample.WebSheet.notice("error", getString(R.string.delete_game, label),
                        kirikiri ? tr("No se puede recuperar. El juego puede seguir mostrando su fecha, pero ya no se carga.", "It cannot be recovered. The game may still show its date, but it no longer loads.") :
                        tr("La partida se borra de Wolfrium y no se puede recuperar, salvo que hayas exportado una copia.", "The save is removed from Wolfrium and cannot be recovered, unless you exported a copy."),
                        null, "cancel|" + getString(R.string.cancel) + "|ghost", "delete|" + getString(R.string.delete) + "|danger");
                sheet.show(ask, b -> {
                    if (!b.optBoolean("closed")) return;
                    if ("delete".equals(b.optString("id")) && (kirikiri ? KirikiriSaves.delete(file) : file.delete())) toast(tr("Partida borrada", "Save deleted"));
                    selectEngine(dir, info);
                });
            } else selectEngine(dir, info);
        });
    }

    /** Copies a save out (EXPORT_SAVE) or a picked one in (IMPORT_SAVE), then shows the game's page again. */
    private void saveTransfer(int request, android.net.Uri uri) {
        File dir = saveGame, file = saveFile;
        org.json.JSONObject info = saveInfo;
        saveGame = saveFile = null; saveInfo = null;
        if (dir == null || info == null) return;
        if (uri == null) { selectEngine(dir, info); return; }
        if (Kirikiri.is(info) && request == IMPORT_SAVE) { new Thread(() -> readKirikiri(dir, info, uri)).start(); return; }
        if (Kirikiri.is(info)) {
            new Thread(() -> {
                String error = null;
                try { KirikiriSaves.export(new File(dir, "saves"), info.optString("name", dir.getName()), getContentResolver().openOutputStream(uri)); }
                catch (Exception ex) { error = ex.toString(); }
                String failed = error;
                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed()) return;
                    if (failed != null) { notice("error", getString(R.string.open_failed), failed); return; }
                    toast(tr("Copia exportada", "Copy exported"));
                    selectEngine(dir, info);
                });
            }).start();
            return;
        }
        try {
            if (request == EXPORT_SAVE) {
                try (java.io.OutputStream out = getContentResolver().openOutputStream(uri)) { java.nio.file.Files.copy(file.toPath(), out); }
                toast(tr("Copia exportada", "Copy exported"));
                selectEngine(dir, info);
                return;
            }
            byte[] bytes = saveBytes(uri);
            String name = pickedName(uri);
            new Thread(() -> readSave(dir, info, name, bytes)).start();
        } catch (Exception ex) {
            notice("error", getString(R.string.import_failed), ex.toString());
        }
    }

    private byte[] saveBytes(android.net.Uri uri) throws java.io.IOException {
        try (java.io.InputStream in = getContentResolver().openInputStream(uri); java.io.ByteArrayOutputStream buf = new java.io.ByteArrayOutputStream()) {
            byte[] b = new byte[65536];
            for (int n; (n = in.read(b)) > 0; ) { buf.write(b, 0, n); if (buf.size() > 16 * 1024 * 1024) throw new java.io.IOException("too large"); }
            return buf.toByteArray();
        }
    }

    /** Several saves picked at once. */
    private void importSaves(android.content.ClipData picked) {
        importSaves(() -> {
            java.util.Map<android.net.Uri, String> found = new java.util.LinkedHashMap<>();
            for (int i = 0; i < picked.getItemCount(); i++) found.put(picked.getItemAt(i).getUri(), pickedName(picked.getItemAt(i).getUri()));
            return found;
        });
    }
    /** Every save of a folder: the game's Save folder, or the game's own one with it inside. */
    private void importSaves(GameImport.Tree tree) {
        importSaves(() -> {
            java.util.Map<android.net.Uri, String> found = new java.util.LinkedHashMap<>();
            java.util.List<GameImport.Node> in = tree.children(tree.root());
            for (int turn = 0; turn < 2 && found.isEmpty(); turn++) {
                if (turn == 1) { GameImport.Node save = null; for (GameImport.Node n : in) if (n.dir && n.name.equalsIgnoreCase("Save")) save = n; if (save == null) break; in = tree.children(save); }
                // "SaveData01 - copia.sav" is also SaveData01: the one with the exact name goes last, and stays.
                for (int exact = 0; exact < 2; exact++) for (GameImport.Node n : in)
                    if (!n.dir && n.name.toLowerCase(Locale.ROOT).endsWith(".sav") && saveName(n.name).equalsIgnoreCase(n.name) == (exact == 1)) found.put(tree.uri(n), n.name);
            }
            return found;
        });
    }
    /** Each save is converted and kept in a file until all are read; one question covers what needs it. */
    private void importSaves(java.util.concurrent.Callable<java.util.Map<android.net.Uri, String>> list) {
        File dir = saveGame; org.json.JSONObject info = saveInfo;
        saveGame = saveFile = null; saveInfo = null;
        if (dir == null || info == null) return;
        toast(tr("Importando partidas\u2026", "Importing saves\u2026"));
        new Thread(() -> {
            java.util.Map<File, File> ready = new java.util.LinkedHashMap<>(); // where it goes -> converted copy
            File wait = new File(getCacheDir(), "saves-in"); org.wolfnative.sample.WolfImporter.delete(wait); wait.mkdirs();
            int unread = 0, copies = 0; String other = null;
            java.util.Map<android.net.Uri, String> picked = new java.util.LinkedHashMap<>();
            try { picked = list.call(); } catch (Exception bad) { android.util.Log.w("Wolfrium", "Save folder: " + bad); }
            boolean none = picked.isEmpty();
            for (java.util.Map.Entry<android.net.Uri, String> one : picked.entrySet()) {
                String name = one.getValue();
                try {
                    byte[] bytes = saveBytes(one.getKey());
                    if (!ownSave(bytes)) {
                        org.json.JSONObject snap = org.wolfnative.sample.PcSave.read(bytes);
                        String title = snap.optString("title");
                        if (!title.isEmpty() && !info.optString("title").isEmpty() && !title.equals(info.optString("title"))) other = title;
                        bytes = snap.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8);
                    }
                    File copy = new File(wait, String.valueOf(++copies));
                    java.nio.file.Files.write(copy.toPath(), bytes);
                    ready.put(saveTarget(dir, name), copy);
                } catch (Exception | OutOfMemoryError bad) { unread++; android.util.Log.w("Wolfrium", "Save import: " + name + " " + bad); }
            }
            // Two names can be the same save ("SaveData01 (1).sav"): the last one stays.
            int replaced = 0; for (File to : ready.keySet()) if (to.exists()) replaced++;
            java.util.List<String> why = new java.util.ArrayList<>();
            if (other != null) why.add(org.wolfnative.sample.AppLanguage.format("La partida dice ser de \u00ab%1$s\u00bb. Si es de otro juego, no funcionar\u00e1.", "The save says it is from \u201c%1$s\u201d. If that is another game, it will not work.", other));
            if (replaced > 0) why.add(org.wolfnative.sample.AppLanguage.format("Partidas que ya tienes y se reemplazar\u00e1n: %1$s.", "Saves you already have that will be replaced: %1$s.", replaced));
            if (none) why.add(tr("No hay partidas (.sav) en esa carpeta.", "There are no saves (.sav) in that folder."));
            if (unread > 0) why.add(org.wolfnative.sample.AppLanguage.format("Archivos que no se pudieron leer: %1$s.", "Files that could not be read: %1$s.", unread));
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                if (ready.isEmpty()) { notice("error", tr("No se puede importar esta partida", "This save cannot be imported"), String.join("\n\n", why)); return; }
                if (why.isEmpty()) { storeSaves(dir, info, ready); return; }
                sheet.show(org.wolfnative.sample.WebSheet.notice("warning", org.wolfnative.sample.AppLanguage.format("\u00bfImportar estas partidas? (%1$s)", "Import these saves? (%1$s)", ready.size()), String.join("\n\n", why),
                    null, "cancel|" + getString(R.string.cancel) + "|ghost", "import|" + tr("Importar", "Import") + "|primary"), b -> {
                        if (!b.optBoolean("closed")) return;
                        if ("import".equals(b.optString("id"))) storeSaves(dir, info, ready); else selectEngine(dir, info);
                    });
            });
        }, "ImportSaves").start();
    }
    private void storeSaves(File dir, org.json.JSONObject info, java.util.Map<File, File> ready) {
        try {
            for (java.util.Map.Entry<File, File> e : ready.entrySet()) org.wolfnative.sample.SafeFile.write(e.getKey(), java.nio.file.Files.readAllBytes(e.getValue().toPath()));
            toast(org.wolfnative.sample.AppLanguage.format("Partidas importadas: %1$s", "Saves imported: %1$s", ready.size()));
        } catch (Exception ex) { notice("error", getString(R.string.import_failed), ex.toString()); return; }
        selectEngine(dir, info);
    }
    /** A save written by Wolfrium. */
    private static boolean ownSave(byte[] b) {
        try { org.json.JSONObject o = new org.json.JSONObject(new String(b, java.nio.charset.StandardCharsets.UTF_8)); return o.has("numbers") && o.has("strings"); }
        catch (org.json.JSONException notJson) { return false; }
    }
    /** The file a picked save goes to: the one the game already has with that name, whatever its case, or a new one. */
    private static File saveTarget(File dir, String name) {
        String base = saveName(name);
        for (File f : saves(dir)) if (f.getName().equalsIgnoreCase(base)) return f;
        return new File(new File(new File(dir, "saves"), "Save"), base);
    }

    /** A copy exported from Wolfrium is kept as it is; a save of the PC player is converted (PcSave). Not on the UI thread. */
    private void readSave(File dir, org.json.JSONObject info, String name, byte[] picked) {
        byte[] bytes = picked;
        String title = null;
        boolean read, unknown = false;
        try { org.json.JSONObject o = new org.json.JSONObject(new String(picked, java.nio.charset.StandardCharsets.UTF_8)); read = o.has("numbers") && o.has("strings"); }
        catch (org.json.JSONException notJson) {
            try {
                org.json.JSONObject snap = org.wolfnative.sample.PcSave.read(picked);
                title = snap.optString("title");
                bytes = snap.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8);
                read = true;
            } catch (Exception notPc) {
                unknown = notPc instanceof org.wolfnative.sample.PcSave.Refused && ((org.wolfnative.sample.PcSave.Refused) notPc).unknown;
                android.util.Log.w("Wolfrium", "Save import: " + notPc); read = false;
                org.wolfnative.sample.ErrorLog.add("Importar partida", info.optString("name", dir.getName()) + " · " + name + " · " + picked.length + " bytes\n" + notPc, null);
            }
        }
        boolean ok = read, otherPlayer = unknown;
        byte[] save = bytes;
        // A save knows the title of its game. A translation or another version may change it, so this only asks.
        String other = title != null && !title.isEmpty() && !info.optString("title").isEmpty() && !title.equals(info.optString("title")) ? title : null;
        runOnUiThread(() -> {
            if (isFinishing() || isDestroyed()) return;
            if (!ok) {
                sheet.show(org.wolfnative.sample.WebSheet.notice("error", tr("No se puede importar esta partida", "This save cannot be imported"),
                    otherPlayer
                        ? tr("El archivo está dañado o es de una versión de WOLF cuyas partidas de PC aún no se pueden leer. Las copias exportadas desde Wolfrium sí funcionan.", "The file is damaged or comes from a WOLF version whose PC saves cannot be read yet. Copies exported from Wolfrium do work.")
                        : tr("El archivo está dañado o no es una partida. Busca SaveData01.sav, SaveData02.sav… en la carpeta Save del juego de PC, o usa una copia exportada desde Wolfrium.", "The file is damaged or is not a save. Look for SaveData01.sav, SaveData02.sav… in the Save folder of the PC game, or use a copy exported from Wolfrium."),
                    null, "ok|OK|primary"), b -> { if (b.optBoolean("closed")) selectEngine(dir, info); });
            } else if (other != null) {
                sheet.show(org.wolfnative.sample.WebSheet.notice("warning", tr("¿Es de este juego?", "Is it from this game?"),
                    org.wolfnative.sample.AppLanguage.format("La partida dice ser de «%1$s». Si es de otro juego, no funcionará.", "The save says it is from “%1$s”. If that is another game, it will not work.", other),
                    null, "cancel|" + getString(R.string.cancel) + "|ghost", "import|" + tr("Importar", "Import") + "|primary"), b -> {
                        if (!b.optBoolean("closed")) return;
                        if ("import".equals(b.optString("id"))) storeSave(dir, info, name, save); else selectEngine(dir, info);
                    });
            } else storeSave(dir, info, name, save);
        });
    }

    /** The name the game looks for: «<game> - SaveData01.sav» (an exported copy) and «SaveData01 (1).sav» are SaveData01.sav. */
    static String saveName(String picked) {
        java.util.regex.Matcher numbered = java.util.regex.Pattern.compile("(?i)savedata-?\\d+").matcher(picked);
        if (numbered.find()) return numbered.group() + ".sav";
        String base = picked.contains(" - ") ? picked.substring(picked.lastIndexOf(" - ") + 3) : picked;
        if (!base.toLowerCase(Locale.ROOT).endsWith(".sav")) base += ".sav";
        return base.replaceAll("[\\\\/:*?\"<>|]", "_");
    }

    /** Puts an imported save beside the game's other ones, asking before it replaces one. */
    private void storeSave(File dir, org.json.JSONObject info, String name, byte[] bytes) {
        File to = saveTarget(dir, name);
        Runnable write = () -> {
            try {
                org.wolfnative.sample.SafeFile.write(to, bytes);
                toast(tr("Partida importada", "Save imported"));
            } catch (Exception ex) { notice("error", getString(R.string.import_failed), ex.toString()); return; }
            selectEngine(dir, info);
        };
        if (!to.exists()) { write.run(); return; }
        sheet.show(org.wolfnative.sample.WebSheet.notice("warning", org.wolfnative.sample.AppLanguage.format("¿Reemplazar %1$s?", "Replace %1$s?", saveLabel(to)),
            tr("Ya hay una partida con ese nombre. La copia importada la sustituirá.", "There is already a save with that name. The imported copy will replace it."),
            null, "cancel|" + getString(R.string.cancel) + "|ghost", "replace|" + tr("Reemplazar", "Replace") + "|primary"), b -> {
                if (!b.optBoolean("closed")) return;
                if ("replace".equals(b.optString("id"))) write.run(); else selectEngine(dir, info);
            });
    }
    private String pickedName(android.net.Uri uri) {
        try (android.database.Cursor c = getContentResolver().query(uri, new String[]{android.provider.OpenableColumns.DISPLAY_NAME}, null, null, null)) {
            if (c != null && c.moveToFirst() && c.getString(0) != null) return c.getString(0);
        } catch (Exception ignored) {}
        String last = uri.getLastPathSegment();
        return last == null ? "Save.sav" : last.substring(last.lastIndexOf('/') + 1);
    }

    /** The Retrom web engine is offered only when its files were packaged with the app. */
    private boolean hasRetrom() {
        try (java.io.InputStream ignored = getAssets().open("lab/wolf_bg.wasm")) { return true; }
        catch (java.io.IOException missing) { return false; }
    }

    private void openWeb(File dir, String title, String engine) {
        toast("Wolfrium · " + engine + "…");
        new Thread(() -> {
            try {
                String address = BrowserPlayer.start(getAssets(),dir,title,engine);
                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed()) return;
                    try {
                        Intent web = new Intent(Intent.ACTION_VIEW, android.net.Uri.parse(address));
                        try { startActivity(web.setPackage("com.android.chrome")); }
                        catch (android.content.ActivityNotFoundException missing) { startActivity(web.setPackage(null)); }
                    } catch (Exception ex) { notice("error",getString(R.string.open_failed),ex.toString()); }
                });
            } catch (Exception ex) {
                runOnUiThread(() -> { if (!isFinishing() && !isDestroyed()) notice("error",getString(R.string.open_failed),ex.toString()); });
            }
        },"WolfriumWebIndex").start();
    }

    /** Whether a Kirikiri game's files can be read now; if not, says why. */
    private boolean kirikiriHere(File dir, org.json.JSONObject info) {
        String source = info.optString("source");
        if (!source.isEmpty() && !canReadStorage()) { pickLinkedPermission(); return false; }
        if (Kirikiri.game(Kirikiri.files(dir, info))) return true;
        notice("error", getString(R.string.open_failed), source.isEmpty() ? "" : getString(R.string.link_missing, source));
        return false;
    }

    /** The process of the last Kirikiri game ends a moment after its screen and would take the new one with it: waits up to 2 s for it. */
    private void openKirikiri(File dir, org.json.JSONObject info, int tries) {
        if (isFinishing() || isDestroyed()) return;
        java.util.List<android.app.ActivityManager.RunningAppProcessInfo> alive = getSystemService(android.app.ActivityManager.class).getRunningAppProcesses();
        if (tries > 0 && alive != null) for (android.app.ActivityManager.RunningAppProcessInfo p : alive) if (p.processName.endsWith(":kirikiri")) {
            stage.postDelayed(() -> openKirikiri(dir, info, tries - 1), 100);
            return;
        }
        org.wolfnative.sample.ErrorLog.playing(info.optString("name", dir.getName()), null);
        otherProcess = true;
        startActivity(Kirikiri.open(this, dir, info));
    }

    /** Opens an imported game, converting it again first when it was converted by an older Wolfrium. */
    private void openImported(File dir, org.json.JSONObject info) {
        String source = info.optString("source");
        if (Kirikiri.is(info)) {
            if (!kirikiriHere(dir, info)) return;
            KirikiriSaves.repair(dir);
            getSharedPreferences("library", MODE_PRIVATE).edit().putLong("played:" + dir.getName(), System.currentTimeMillis()).apply();
            openKirikiri(dir, info, 20);
            return;
        }
        // "Original folder": the game is read where it was picked; the folder may have been moved or deleted since.
        if (!source.isEmpty() && (!canReadStorage() || org.wolfnative.sample.WolfImporter.linkedGone(new File(source)))) {
            if (!canReadStorage()) { pickLinkedPermission(); return; }
            notice("error", getString(R.string.open_failed), getString(R.string.link_missing, source));
            return;
        }
        Runnable play = () -> {
            Intent game = new Intent(this, org.wolfnative.sample.MainActivity.class).putExtra("gameDir", dir.getAbsolutePath());
            game.putExtra("libraryName", info.optString("name", dir.getName()));
            game.putExtra("playerVersion", info.optInt("playerVersion"));
            game.putExtra("opensAddresses", info.optBoolean("opensAddresses"));
            if (debugTrace) { game.putExtra("trace", true); debugTrace = false; }
            getSharedPreferences("library", MODE_PRIVATE).edit().putLong("played:" + dir.getName(), System.currentTimeMillis()).apply();
            try { startActivity(game); }
            catch (Exception ex) { toast(R.string.open_failed); }
        };
        if (info.optInt("converter", 1) >= org.wolfnative.sample.WolfImporter.CONVERTER_VERSION) { play.run(); return; }
        reconvert(dir, info, play);
    }

    /**
     * Converts an imported game's data again (from the copy in its folder) and runs `after` on success. Keeps the
     * rest of wolfrium.json (name, picture, status).
     */
    private void reconvert(File dir, org.json.JSONObject info, Runnable after) {
        showProgress(getString(R.string.import_convert), org.wolfnative.sample.WebSheet.gameImage(this, dir), true, info.optString("name", dir.getName()));
        new Thread(() -> {
            String error = null;
            try {
                org.json.JSONObject config = Kirikiri.is(info) ? null : org.wolfnative.sample.WolfImporter.reconvert(dir);
                if (config == null) GameImport.again(dir, info);
                else info.put("converter", org.wolfnative.sample.WolfImporter.CONVERTER_VERSION).put("title", config.optString("title"))
                    .put("formatFamily", config.optString("formatFamily")).put("screenWidth", config.optInt("screenWidth")).put("screenHeight", config.optInt("screenHeight"));
                java.nio.file.Files.write(new File(dir, "wolfrium.json").toPath(), info.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8));
            } catch (Exception e) { android.util.Log.e("Wolfrium", "Reconvert", e); org.wolfnative.sample.ErrorLog.add("Convertir de nuevo", info.optString("name", dir.getName()), e); error = e.getClass().getSimpleName() + ": " + e.getMessage(); }
            String failure = error;
            runOnUiThread(() -> {
                if (failure != null) { hideProgress(); logged(getString(R.string.import_failed), failure); }
                else revealProgress(info.optString("name", dir.getName()), () -> { showGames(); after.run(); });
            });
        }, "wolfrium-reconvert").start();
    }

    private String engineVersion() {
        try { return getPackageManager().getPackageInfo(getPackageName(), 0).versionName; }
        catch (PackageManager.NameNotFoundException e) { return "?"; }
    }

    /** Library layout: 0 a list, 3 to 5 a grid with that many games per row on a phone (see gridColumns). */
    private int gridSetting() {
        int n = getSharedPreferences("library", MODE_PRIVATE).getInt("grid", 0);
        return n >= 3 && n <= 5 ? n : 0;
    }
    /** Games per row: the setting, or more on tablets and unfolded phones, where 3 pictures would fill the screen. */
    private int gridColumns() {
        int n = gridSetting();
        if (n == 0) return 0;
        android.util.DisplayMetrics m = getResources().getDisplayMetrics();
        int largest = n == 3 ? 172 : n == 4 ? 132 : 108;
        return Math.max(n, (int) ((m.widthPixels / m.density - 40) / largest));
    }
    /** Width in pixels of a grid cell's content: the screen without the page, row and cell paddings. */
    private int tileWidth() {
        return (getResources().getDisplayMetrics().widthPixels - 2 * dp(16) - 2 * dp(4)) / gridColumns() - 2 * dp(4);
    }
    private LinearLayout gridRow;
    private final ArrayList<TextView> rowNames = new ArrayList<>();

    /**
     * Ends a grid row: its names take the lines of the longest one, so format and version line up across the row, and
     * empty cells keep the last row's games as wide as those above.
     */
    private void closeGridRow() {
        int lines = 1;
        if (gridRow != null) for (TextView name : rowNames) {
            name.measure(View.MeasureSpec.makeMeasureSpec(tileWidth(), View.MeasureSpec.EXACTLY), View.MeasureSpec.UNSPECIFIED);
            lines = Math.max(lines, Math.min(2, name.getLineCount()));
        }
        for (TextView name : rowNames) name.setMinLines(lines);
        rowNames.clear();
        if (gridRow != null) while (gridRow.getChildCount() < gridColumns())
            gridRow.addView(new View(this), new LinearLayout.LayoutParams(0, 1, 1));
        gridRow = null;
    }

    /**
     * Wolfrium's fox, decoded once at 256 px. The resource is 792×821: every row and grid cell drew that full-size
     * bitmap, and on the Honor it went blank after a web screen had been shown (header, rows and cells), until restart.
     */
    /** "ver1.01", "v 1.2", "Ver.1.09.01" or a bare "1.07"/"3.0" (a dotted number on its own). */
    private static final java.util.regex.Pattern MARKED_VERSION =
        java.util.regex.Pattern.compile("(?i)(?:^|[^a-z0-9])v(?:er(?:sion)?)?\\.?\\s*(\\d+(?:\\.\\d+)*[a-z]?)(?![\\d.])");
    private static final java.util.regex.Pattern BARE_VERSION =
        java.util.regex.Pattern.compile("(?:^|[\\s_\\-(\\[])(\\d+(?:\\.\\d+)+[a-z]?)(?![\\d.])");

    /**
     * The game's version, as "v1.01": first Game.dat's title-bar text (WolfConverter.titleSuffix, where authors put
     * the version), then the title and the folder name.
     */
    static String gameVersion(String... sources) {
        for (java.util.regex.Pattern p : new java.util.regex.Pattern[]{MARKED_VERSION, BARE_VERSION})
            for (String s : sources) {
                if (s == null) continue;
                java.util.regex.Matcher m = p.matcher(s);
                if (m.find()) return "v" + m.group(1);
            }
        return "";
    }

    private android.graphics.Bitmap foxBitmap;
    private android.graphics.Bitmap fox() {
        if (foxBitmap == null) {
            android.graphics.BitmapFactory.Options o = new android.graphics.BitmapFactory.Options();
            o.inScaled = false;
            android.graphics.Bitmap full = android.graphics.BitmapFactory.decodeResource(getResources(), R.drawable.wolficon, o);
            int h = Math.round(256f * full.getHeight() / full.getWidth());
            foxBitmap = android.graphics.Bitmap.createScaledBitmap(full, 256, h, true);
            if (foxBitmap != full) full.recycle();
        }
        return foxBitmap;
    }

    // Selection mode (hold a game): the selected game folders, null when not selecting.
    private java.util.LinkedHashSet<File> selection;
    private final ArrayList<File> visibleDirs = new ArrayList<>();
    private boolean selectedNow, favoriteNow; // the row being added is selected / a favourite
    private LinearLayout selectionBar;
    private TextView selectionCount;
    private boolean selectionShown; // the bar is up or coming up

    private void toggle(File dir) {
        if (!selection.remove(dir)) selection.add(dir);
        if (selection.isEmpty()) { endSelection(); return; }
        showGames();
    }

    private void endSelection() {
        selection = null;
        showGames();
    }

    /** The bar over the bottom of the library while selecting: count, all, delete and close. */
    private void updateSelectionBar() {
        if (selection == null) {
            if (selectionShown) {
                selectionShown = false;
                View bar = selectionBar;
                enableBar(false);
                bar.animate().translationY(dp(96)).alpha(0).setDuration(180).setInterpolator(new android.view.animation.AccelerateInterpolator())
                        .withEndAction(() -> bar.setVisibility(View.GONE)).start();
            }
            games.setPadding(0, 0, 0, 0);
            return;
        }
        if (selectionBar == null || selectionBar.getParent() != stage) {
            selectionBar = new LinearLayout(this);
            selectionBar.setGravity(Gravity.CENTER_VERTICAL);
            selectionBar.setPadding(dp(6), 0, dp(8), 0);
            selectionBar.setBackground(pill(SURFACE, 16));
            selectionBar.setElevation(dp(8));
            selectionBar.setClickable(true);
            TextView close = text("\u2715", 18, INK, semibold);
            close.setGravity(Gravity.CENTER);
            close.setContentDescription(getString(R.string.cancel));
            close.setOnClickListener(v -> endSelection());
            selectionBar.addView(close, new LinearLayout.LayoutParams(dp(44), dp(56)));
            selectionCount = text("", 15, INK, semibold);
            selectionCount.setMaxLines(1);
            selectionCount.setGravity(Gravity.CENTER_VERTICAL);
            selectionCount.setAutoSizeTextTypeUniformWithConfiguration(10, 15, 1, android.util.TypedValue.COMPLEX_UNIT_SP);
            selectionBar.addView(selectionCount, new LinearLayout.LayoutParams(0, dp(40), 1)); // a fixed height: the text shrinks to one line
            TextView all = text(getString(R.string.select_all), 14, INK, semibold);
            all.setGravity(Gravity.CENTER);
            all.setPadding(dp(12), 0, dp(12), 0);
            all.setOnClickListener(v -> {
                if (selection.containsAll(visibleDirs)) selection.removeAll(visibleDirs); else selection.addAll(visibleDirs);
                if (selection.isEmpty()) endSelection(); else showGames();
            });
            selectionBar.addView(all, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(56)));
            TextView delete = text(getString(R.string.delete), 14, Color.WHITE, semibold);
            delete.setGravity(Gravity.CENTER);
            delete.setPadding(dp(16), 0, dp(16), 0);
            delete.setBackground(pill(Color.rgb(220, 38, 38), 12));
            delete.setOnClickListener(v -> deleteSelected());
            LinearLayout.LayoutParams deleteLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(40));
            deleteLp.leftMargin = dp(4);
            selectionBar.addView(delete, deleteLp);
            FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(56), Gravity.BOTTOM);
            lp.leftMargin = lp.rightMargin = dp(16);
            lp.bottomMargin = dp(28);
            selectionBar.setVisibility(View.GONE);
            stage.addView(selectionBar, lp);
        }
        String count = getString(R.string.selected_count, selection.size());
        boolean changed = !count.contentEquals(selectionCount.getText());
        selectionCount.setText(count);
        if (!selectionShown) {
            // Up from under the screen's edge, a little past its place and back; from where it is if it was still leaving.
            selectionShown = true;
            enableBar(true);
            if (selectionBar.getVisibility() != View.VISIBLE) { selectionBar.setTranslationY(dp(96)); selectionBar.setAlpha(0); }
            selectionBar.setVisibility(View.VISIBLE);
            selectionBar.animate().translationY(0).alpha(1).setDuration(320).setInterpolator(new android.view.animation.OvershootInterpolator(1.1f))
                    .withEndAction(null).start();
        } else if (changed) {
            // The new number drops into place.
            selectionCount.animate().cancel();
            selectionCount.setTranslationY(-dp(6)); selectionCount.setAlpha(.2f);
            selectionCount.animate().translationY(0).alpha(1).setDuration(160).start();
        }
        games.setPadding(0, 0, 0, dp(96)); // the last row stays reachable above the bar
    }

    /** While the bar leaves, its buttons do nothing: there is no selection left. */
    private void enableBar(boolean on) {
        for (int i = 0; i < selectionBar.getChildCount(); i++) selectionBar.getChildAt(i).setEnabled(on);
    }

    private void deleteSelected() {
        ArrayList<File> dirs = new ArrayList<>(selection);
        int n = dirs.size();
        String title = n == 1 ? getString(R.string.delete_game, gameName(dirs.get(0))) : getString(R.string.delete_games, n);
        org.json.JSONObject ask = org.wolfnative.sample.WebSheet.notice("error", title, getString(n == 1 ? R.string.delete_game_text : R.string.delete_games_text), null,
                "cancel|" + getString(R.string.cancel) + "|ghost", "delete|" + getString(R.string.delete) + "|danger");
        // One game: its picture (or the fox), so it is clear which game goes.
        org.wolfnative.sample.WebSheet.image(ask, n == 1 ? org.wolfnative.sample.WebSheet.gameImage(this, dirs.get(0)) : null);
        sheet.show(ask, a -> {
            if (!"delete".equals(a.optString("id"))) return;
            selection = null;
            new Thread(() -> {
                for (File dir : dirs) { org.wolfnative.sample.WolfImporter.delete(dir); setFavorite(dir, false); }
                runOnUiThread(() -> { showGames(); toast(getString(R.string.deleted_count, n)); });
            }, "wolfrium-delete").start();
        });
    }

    private String gameName(File dir) {
        try {
            return new org.json.JSONObject(new String(java.nio.file.Files.readAllBytes(new File(dir, "wolfrium.json").toPath()),
                    java.nio.charset.StandardCharsets.UTF_8)).optString("name", dir.getName());
        } catch (Exception e) { return dir.getName(); }
    }

    /** The text with each engine's icon before its name (WOLF RPG, Kirikiri), a little taller than the letters. */
    private CharSequence engineIcons(String text, float textSize) {
        android.text.SpannableStringBuilder out = new android.text.SpannableStringBuilder(text);
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("WOLF[ -]RPG|Kirikiri|吉里吉里").matcher(text);
        for (int added = 0; m.find(); added += 2) {
            int at = m.start() + added;
            out.replace(at, at + m.group().length(), m.group().replace(' ', '\u00A0')); // the name stays in one line
            out.insert(at, "\uFFFC\u00A0"); // the icon and a space that does not break the line
            out.setSpan(new InlineIcon(getResources(), m.group().startsWith("WOLF") ? R.drawable.ic_wolf_rpg : R.drawable.ic_kirikiri, Math.round(textSize * 1.35f)),
                    at, at + 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        }
        return out;
    }

    /** A picture among the letters, centred on them; the line keeps its height. */
    private static final class InlineIcon extends android.text.style.ReplacementSpan {
        private final android.graphics.Bitmap icon;
        private final android.graphics.Paint smooth = new android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG);

        InlineIcon(android.content.res.Resources res, int id, int height) {
            android.graphics.BitmapFactory.Options o = new android.graphics.BitmapFactory.Options();
            o.inScaled = false;
            android.graphics.Bitmap b = android.graphics.BitmapFactory.decodeResource(res, id, o);
            // By halves: one single step from 512 px would leave jagged edges.
            while (b.getHeight() >= height * 2) b = android.graphics.Bitmap.createScaledBitmap(b, b.getWidth() / 2, b.getHeight() / 2, true);
            icon = android.graphics.Bitmap.createScaledBitmap(b, Math.max(1, Math.round(b.getWidth() * height / (float) b.getHeight())), height, true);
        }

        @Override public int getSize(android.graphics.Paint p, CharSequence s, int start, int end, android.graphics.Paint.FontMetricsInt fm) {
            if (fm != null) p.getFontMetricsInt(fm);
            return icon.getWidth();
        }

        @Override public void draw(android.graphics.Canvas c, CharSequence s, int start, int end, float x, int top, int y, int bottom, android.graphics.Paint p) {
            c.drawBitmap(icon, x, Math.round(y - p.getTextSize() * .36f - icon.getHeight() / 2f), smooth); // .36: half the height of a capital
        }
    }

    private void showGames() {
        games.removeAllViews();
        visibleDirs.clear();
        gridRow = null;
        rowNames.clear();
        PackageManager pm = getPackageManager();
        Intent query = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER);
        List<ResolveInfo> matches = pm.queryIntentActivities(query, 0);
        ArrayList<ResolveInfo> wolf = new ArrayList<>();
        HashSet<String> seen = new HashSet<>();
        for (ResolveInfo match : matches) {
            if (match.activityInfo == null) continue;
            String pkg = match.activityInfo.packageName;
            if (pkg != null && (pkg.equals("org.wolfnative.sample") || pkg.startsWith("org.wolfnative.sample.")) && seen.add(pkg)) wolf.add(match);
        }
        wolf.sort(Comparator.comparing(r -> r.loadLabel(pm).toString(), String.CASE_INSENSITIVE_ORDER));
        String filter = search == null ? "" : search.getText().toString().trim().toLowerCase(Locale.ROOT);
        imported = 0;
        showImported(filter);
        int visible = imported;
        for (ResolveInfo match : wolf) {
            String name = match.loadLabel(pm).toString();
            if (!name.toLowerCase(Locale.ROOT).contains(filter)) continue;
            visible++;
            addGame(match, name, pm);
        }
        closeGridRow();
        updateSelectionBar();
        if (visible == 0) {
            TextView empty = text(getString(filter.isEmpty() ? R.string.empty : R.string.no_results), 14, MUTED, regular);
            if (filter.isEmpty()) { empty.setContentDescription(empty.getText()); empty.setText(engineIcons(empty.getText().toString(), empty.getTextSize())); }
            empty.setLineSpacing(0, 1.35f);
            empty.setPadding(0, dp(5), 0, dp(5)); // room for the icons in the first and last lines
            empty.setGravity(Gravity.CENTER);
            empty.setMaxWidth(dp(300));
            // In the middle of the whole screen; under the search where the screen is too low for that.
            empty.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) ->
                    v.setTranslationY(Math.max(0, ((View) games.getParent()).getHeight() / 2 - v.getHeight() / 2 - games.getTop()) - v.getTop()));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.gravity = Gravity.CENTER_HORIZONTAL;
            games.addView(empty, lp);
        }
    }

    private void addGame(ResolveInfo match, String name, PackageManager pm) {
        String pkg = match.activityInfo.packageName;
        String version = "?";
        try { version = pm.getPackageInfo(pkg, 0).versionName; }
        catch (PackageManager.NameNotFoundException ignored) {}
        // Every installed game APK shows its own icon and version (no per-game covers bundled in the launcher).
        ImageView cover = new ImageView(this);
        cover.setImageDrawable(match.loadIcon(pm));
        String first = getString(R.string.installed_apk);
        String second = "  |  " + version;
        addRow(cover, name, first, second, getString(R.string.beta_engine, version), gameVersion(name), v -> {
            Intent game = new Intent(Intent.ACTION_MAIN);
            game.setClassName(pkg, match.activityInfo.name);
            game.addCategory(Intent.CATEGORY_LAUNCHER);
            try { startActivity(game); }
            catch (Exception ex) { toast(R.string.open_failed); }
        }, null);
    }

    /**
     * Over a game's picture while selecting: selected = orange border, light orange tint and a check in an orange
     * circle (top right); not selected = an empty ring there, so it is clear the picture can be tapped to select.
     */
    private android.graphics.drawable.Drawable selectionMark(float radius, boolean on) {
        float r = dp(radius);
        int stroke = dp(2.5f);
        return new android.graphics.drawable.Drawable() {
            final android.graphics.Paint p = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
            @Override public void draw(android.graphics.Canvas c) {
                android.graphics.Rect b = getBounds();
                float cr = dp(10), cx = b.right - dp(6) - cr, cy = b.top + dp(6) + cr;
                if (on) {
                    p.setStyle(android.graphics.Paint.Style.FILL);
                    p.setColor((ORANGE & 0x00FFFFFF) | 0x38000000);
                    c.drawRoundRect(b.left, b.top, b.right, b.bottom, r, r, p);
                    p.setStyle(android.graphics.Paint.Style.STROKE);
                    p.setStrokeWidth(stroke);
                    p.setColor(ORANGE);
                    c.drawRoundRect(b.left + stroke / 2f, b.top + stroke / 2f, b.right - stroke / 2f, b.bottom - stroke / 2f, r, r, p);
                    p.setStyle(android.graphics.Paint.Style.FILL);
                    c.drawCircle(cx, cy, cr, p);
                    p.setStyle(android.graphics.Paint.Style.STROKE);
                    p.setStrokeWidth(dp(2));
                    p.setStrokeCap(android.graphics.Paint.Cap.ROUND);
                    p.setStrokeJoin(android.graphics.Paint.Join.ROUND);
                    p.setColor(Color.WHITE);
                    android.graphics.Path tick = new android.graphics.Path();
                    tick.moveTo(cx - dp(4.5f), cy);
                    tick.lineTo(cx - dp(1.2f), cy + dp(3.3f));
                    tick.lineTo(cx + dp(4.8f), cy - dp(3.3f));
                    c.drawPath(tick, p);
                } else {
                    p.setStyle(android.graphics.Paint.Style.FILL);
                    p.setColor(0x66000000);
                    c.drawCircle(cx, cy, cr, p);
                    p.setStyle(android.graphics.Paint.Style.STROKE);
                    p.setStrokeWidth(dp(2));
                    p.setColor(Color.WHITE);
                    c.drawCircle(cx, cy, cr - dp(1), p);
                }
            }
            @Override public void setAlpha(int a) {}
            @Override public void setColorFilter(android.graphics.ColorFilter f) {}
            @Override public int getOpacity() { return android.graphics.PixelFormat.TRANSLUCENT; }
        };
    }

    /** A favourite's star, over the top left corner of its picture (the selection mark uses the right one). */
    private void addStar(FrameLayout picture) {
        if (!favoriteNow) return;
        ImageView star = new ImageView(this);
        star.setImageResource(R.drawable.ic_favorite);
        star.setColorFilter(0xFFFFC53D);
        star.setBackground(pill(0xB3000000, 11));
        star.setPadding(dp(4), dp(4), dp(4), dp(4));
        if (Build.VERSION.SDK_INT >= 29) star.setForceDarkAllowed(false);
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(dp(22), dp(22), Gravity.TOP | Gravity.START);
        lp.leftMargin = lp.topMargin = dp(5);
        picture.addView(star, lp);
    }

    private String openLabel(String name) {
        return getString(R.string.open_game, name) + (favoriteNow ? ", " + getString(R.string.favorite) : "");
    }

    /** Grid cell: the square picture and the name under it, with the format line (WOLF 2 · size) when it fits. */
    private void addTile(int columns, ImageView cover, String name, String first, String version, View.OnClickListener open, View.OnLongClickListener longPress) {
        int style = gridSetting(); // sizes follow the chosen layout, not how many fit
        if (gridRow == null || gridRow.getChildCount() >= columns) {
            closeGridRow();
            gridRow = new LinearLayout(this);
            gridRow.setPadding(dp(4), 0, dp(4), 0);
            games.addView(gridRow, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        }
        LinearLayout tile = new LinearLayout(this);
        tile.setOrientation(LinearLayout.VERTICAL);
        tile.setPadding(dp(4), dp(6), dp(4), dp(14));
        tile.setClickable(true);
        tile.setFocusable(true);
        tile.setContentDescription(openLabel(name));
        tile.setOnClickListener(open);
        if (longPress != null) tile.setOnLongClickListener(longPress);
        FrameLayout square = new FrameLayout(this);
        if ("fox".equals(cover.getTag())) { cover.setScaleType(ImageView.ScaleType.FIT_CENTER); cover.setPadding(dp(12), dp(12), dp(12), dp(12)); }
        else cover.setScaleType(ImageView.ScaleType.CENTER_CROP);
        square.setBackground(pill(RAISED, style >= 5 ? 10 : 14));
        square.setClipToOutline(true);
        square.addView(cover, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        if (favoriteNow) square.addView(new FavoriteBorder(this, dp(style >= 5 ? 10 : 14), dp(2.5f)), new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        addStar(square);
        if (selection != null) square.setForeground(selectionMark(style >= 5 ? 10 : 14, selectedNow));
        // One height for the whole row: the cells' own widths differ by a pixel when the screen does not divide evenly.
        tile.addView(square, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, tileWidth()));
        // Honor's forced dark mode blanked the fox in new views (see the library logo fix): keep it off here too.
        if (android.os.Build.VERSION.SDK_INT >= 29) { tile.setForceDarkAllowed(false); square.setForceDarkAllowed(false); cover.setForceDarkAllowed(false); }
        TextView heading = text(name, style == 3 ? 13.5f : style == 4 ? 12.5f : 11.5f, INK, semibold);
        heading.setMaxLines(2);
        rowNames.add(heading);
        heading.setEllipsize(android.text.TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams headingLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        headingLp.topMargin = dp(8);
        tile.addView(heading, headingLp);
        if (style <= 4) {
            // The same size in every cell, small enough for the longest format; too narrow for that, two lines.
            float size = style == 3 ? 11 : 10;
            TextView meta = text(first, size, ORANGE, regular);
            float fits = size * tileWidth() / (meta.getPaint().measureText(getString(R.string.imported, "3", 1280, 720)) + 1);
            if (fits >= 8.5f) {
                meta.setTextSize(TypedValue.COMPLEX_UNIT_SP, Math.min(size, fits));
                meta.setSingleLine(true);
            } else {
                meta.setText(first.replace(" \u00b7 ", "\n"));
                meta.setLines(2);
            }
            meta.setEllipsize(android.text.TextUtils.TruncateAt.END);
            LinearLayout.LayoutParams metaLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            metaLp.topMargin = dp(3);
            tile.addView(meta, metaLp);
        }
        TextView pill = versionPill(version);
        if (version == null || version.isEmpty()) pill.setText(R.string.unknown_version_short);
        if (version == null) pill.setVisibility(View.GONE); // a row where no game has one is lower
        pill.setSingleLine(true);
        pill.setGravity(Gravity.CENTER_VERTICAL);
        pill.measure(0, 0);
        int pillHeight = pill.getMeasuredHeight(); // kept when the text shrinks to fit
        float room = (tileWidth() - 2 * dp(7) - 1) / pill.getPaint().measureText(pill.getText().toString());
        if (room < 1) pill.setTextSize(TypedValue.COMPLEX_UNIT_SP, Math.max(8, 10 * room));
        LinearLayout.LayoutParams pillLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, pillHeight);
        pillLp.topMargin = dp(6);
        tile.addView(pill, pillLp);
        gridRow.addView(tile, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
    }

    private final java.util.Map<File,String> archivedVersions=new java.util.HashMap<>();
    private String archivedVersion(File dir,String date) {
        return archivedVersions.computeIfAbsent(dir,key -> {
            try (java.io.InputStream in=getAssets().open("wolfrium/release-history.properties")) {
                File data=org.wolfnative.sample.WolfImporter.child(key,"Data");
                File basic=org.wolfnative.sample.WolfImporter.child(data,"BasicData");
                return ReleaseHistory.archived(in,date,org.wolfnative.sample.WolfImporter.child(basic,"Game.dat"),
                        org.wolfnative.sample.WolfImporter.child(basic,"CommonEvent.dat"));
            } catch (Exception ignored) { return ""; }
        });
    }

    private TextView versionPill(String version) {
        boolean unknown=version==null || version.isEmpty();
        TextView v=text(unknown ? getString(R.string.unknown_game_version) : version,10,unknown ? INK2 : ORANGE,semibold);
        v.setMaxLines(unknown ? 2 : 1);
        v.setEllipsize(android.text.TextUtils.TruncateAt.END);
        v.setPadding(dp(7),dp(3),dp(7),dp(3));
        v.setBackground(pill(unknown ? RAISED : (ORANGE & 0x00ffffff) | 0x1a000000,8));
        return v;
    }

    private void addRow(ImageView cover, String name, String first, String second, String badgeText, String version, View.OnClickListener open, View.OnLongClickListener longPress) {
        int columns = gridColumns();
        if (columns > 0) { addTile(columns, cover, name, first, version, open, longPress); return; }
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(8), dp(6), 0, dp(18));
        row.setMinimumHeight(dp(104));
        row.setClickable(true);
        row.setFocusable(true);
        row.setContentDescription(openLabel(name));
        row.setOnClickListener(open);
        if (longPress != null) row.setOnLongClickListener(longPress);
        if ("fox".equals(cover.getTag())) cover.setScaleType(ImageView.ScaleType.FIT_CENTER);
        else {
            cover.setScaleType(ImageView.ScaleType.CENTER_CROP);
            cover.setBackground(pill(RAISED, 12));
            cover.setClipToOutline(true);
        }
        if (selection != null || favoriteNow) {
            FrameLayout marked = new FrameLayout(this);
            marked.addView(cover, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
            if (favoriteNow) marked.addView(new FavoriteBorder(this, dp(12), dp(2.5f)), new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
            addStar(marked);
            if (selection != null) marked.setForeground(selectionMark(12, selectedNow));
            row.addView(marked, new LinearLayout.LayoutParams(dp(66), dp(66)));
        } else row.addView(cover, new LinearLayout.LayoutParams(dp(66), dp(66)));
        LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams bodyLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1);
        bodyLp.leftMargin = dp(20);
        row.addView(body, bodyLp);
        TextView heading = text(name, 19, INK, display);
        heading.setSingleLine(true);
        heading.setEllipsize(android.text.TextUtils.TruncateAt.END);
        body.addView(heading);
        SpannableString details = new SpannableString(first + second);
        details.setSpan(new ForegroundColorSpan(ORANGE), 0, first.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        TextView meta = text("", 11.5f, MUTED, regular);
        meta.setText(details);
        meta.setSingleLine(true);
        meta.setEllipsize(android.text.TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams metaLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        metaLp.topMargin = dp(4);
        body.addView(meta, metaLp);
        boolean complete = badgeText.equals(getString(R.string.status_complete));
        TextView badge = text(badgeText, 10, complete ? ON_ACCENT : INK2, semibold);
        badge.setPadding(dp(7), dp(3), dp(7), dp(3));
        badge.setBackground(pill(complete ? ORANGE : RAISED, 8));
        LinearLayout.LayoutParams badgeLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        badgeLp.topMargin = dp(5);
        LinearLayout badges=new LinearLayout(this);
        badges.setGravity(Gravity.CENTER_VERTICAL);
        badges.addView(badge);
        LinearLayout.LayoutParams vlp=new LinearLayout.LayoutParams(-2,-2);
        vlp.setMarginStart(dp(6));
        if (version != null) badges.addView(versionPill(version),vlp);
        body.addView(badges, badgeLp);
        games.addView(row);
    }
}
