package org.wolfnative.sample;

import android.content.Context;
import android.content.res.Configuration;

import java.util.Locale;

/**
 * The app's own language: English unless the player picks another one in Settings
 * (SharedPreferences "display", key "language"). It does not follow the system language.
 */
public final class AppLanguage {
    public static final String KEY = "language";
    public static final String DEFAULT = "en";

    /** The languages of Settings, "code|own name". Each one besides English and Spanish has engine-assets/wolfrium/lang/code.json
     * (English text: translation) and the values-xx written from it; its flag is in ui-web/src/flags.js. */
    public static final String[] ALL = {"en|English", "es|Español", "pt|Português (Brasil)", "fr|Français", "de|Deutsch", "it|Italiano",
            "ru|Русский", "id|Bahasa Indonesia", "vi|Tiếng Việt", "ja|日本語", "ko|한국어", "zh|简体中文"};

    private static volatile String current; // the language of the last wrap()
    private static volatile java.util.Map<String, String> texts = java.util.Collections.emptyMap();
    private static String textsOf = "";

    private AppLanguage() {}

    public static String get(Context c) {
        return c.getSharedPreferences("display", Context.MODE_PRIVATE).getString(KEY, DEFAULT);
    }

    public static void set(Context c, String language) {
        c.getSharedPreferences("display", Context.MODE_PRIVATE).edit().putString(KEY, language).commit();
    }

    /** The current language's code (set by {@link #wrap}). */
    public static String code() { return current != null ? current : "es".equals(Locale.getDefault().getLanguage()) ? "es" : DEFAULT; }

    /** For dates shown in the app's own screens. */
    public static Locale locale() { return new Locale(code()); }

    private static final java.util.regex.Pattern BUTTON = java.util.regex.Pattern.compile("([a-z0-9]+\\|)(.*?)(\\|(?:primary|ghost|danger))?");

    /** A text of the app in the current language; a text with no translation is shown in English. "id|Text|style" translates only the text. */
    public static String tr(String es, String en) {
        String code = code();
        if (code.equals("es")) return es;
        if (code.equals("en")) return en;
        String found = texts.get(en);
        if (found != null) return found;
        java.util.regex.Matcher m = BUTTON.matcher(en);
        if (!m.matches()) return en;
        found = texts.get(m.group(2));
        return found == null ? en : m.group(1) + found + (m.group(3) == null ? "" : m.group(3));
    }

    /** {@link #tr} with %1$s, %1$d... filled in. */
    public static String format(String es, String en, Object... values) { return String.format(Locale.ROOT, tr(es, en), values); }

    private static synchronized void load(Context c, String code) {
        if (code.equals(textsOf)) return;
        java.util.HashMap<String, String> map = new java.util.HashMap<>();
        if (!code.equals("en") && !code.equals("es")) try (java.io.InputStream in = c.getAssets().open("wolfrium/lang/" + code + ".json")) {
            java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream(); byte[] b = new byte[8192];
            for (int n; (n = in.read(b)) > 0; ) out.write(b, 0, n);
            org.json.JSONObject o = new org.json.JSONObject(new String(out.toByteArray(), java.nio.charset.StandardCharsets.UTF_8));
            for (java.util.Iterator<String> i = o.keys(); i.hasNext(); ) { String k = i.next(); map.put(k, o.getString(k)); }
        } catch (Exception e) { android.util.Log.e("Wolfrium", "Language " + code, e); }
        texts = map; textsOf = code;
    }

    /**
     * Wraps an activity's base context so its resources use the chosen language. Locale.getDefault() is Spanish or English
     * and nothing else: the engine reads it (code page of old maps, voices, which Han shapes the system font gives), and
     * the language of the menus must not change how a game is converted or drawn.
     */
    public static Context wrap(Context base) {
        String code = get(base);
        load(base, code);
        current = code;
        Locale.setDefault(code.equals("es") ? new Locale("es") : Locale.ENGLISH);
        Configuration config = new Configuration(base.getResources().getConfiguration());
        config.setLocale(new Locale(code));
        return base.createConfigurationContext(config);
    }
}
