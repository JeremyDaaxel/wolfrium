package org.wolfnative.sample;

import android.app.Activity;
import android.app.ActivityManager;
import android.app.ApplicationExitInfo;
import android.content.ClipData;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageInfo;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import java.io.File;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * What went wrong, kept on the phone so the player can send it: errors of a game or an import, the app closing by
 * itself, and what the last games could not find or run. Nothing leaves the phone until the player, who has the report
 * in front, taps Send: it is the only connection the app makes. turns R8's names back into ours.
 */
public final class ErrorLog {
    private ErrorLog() { }

    private static final int ENTRIES = 30, GAMES = 5, STACK = 6000, DETAIL = 1500;
    /** The app closed or stopped: the library offers the report the next time it opens. */
    static final String CLOSED = "Cierre inesperado", FROZEN = "Dejó de responder", MEMORY = "Android la cerró por falta de memoria";
    static final String KILLED = "Android la cerró";

    /** Where the game was: map, event, memory. Asked only when something fails. */
    public interface Scene { String describe(); }
    private static volatile Scene scene;

    private static final Object LOCK = new Object();
    private static Context app;
    private static JSONArray errors = new JSONArray(); // newest last
    private static JSONObject games = new JSONObject(); // name → {at, notes}
    private static volatile String game = "", apk = "";
    private static ExecutorService writer;

    /** A Kirikiri game runs in a process of its own (":kirikiri"), with its own file: two processes would overwrite each other's. */
    private static String part = "";
    private static File file() { return new File(app.getFilesDir(), "error-log" + part + ".json"); }
    private static SharedPreferences prefs() { return app.getSharedPreferences("errors" + part, Context.MODE_PRIVATE); }

    /** Every screen calls it first; only the first call of the process does something. */
    public static void install(Context c) {
        synchronized (LOCK) {
            if (app != null) return;
            app = c.getApplicationContext() == null ? c : c.getApplicationContext();
            String process = Build.VERSION.SDK_INT >= 28 ? android.app.Application.getProcessName() : null;
            part = process != null && process.indexOf(':') > 0 ? "-" + process.substring(process.indexOf(':') + 1) : "";
            try {
                JSONObject saved = new JSONObject(new String(Files.readAllBytes(file().toPath()), StandardCharsets.UTF_8));
                errors = saved.getJSONArray("errors"); games = saved.getJSONObject("games");
            } catch (Exception none) { errors = new JSONArray(); games = new JSONObject(); }
            writer = Executors.newSingleThreadExecutor(r -> { Thread t = new Thread(r, "WolfriumErrors"); t.setDaemon(true); return t; });
        }
        Thread.UncaughtExceptionHandler former = Thread.getDefaultUncaughtExceptionHandler();
        Thread.setDefaultUncaughtExceptionHandler((thread, e) -> {
            try { put(CLOSED, "Hilo " + thread.getName(), e, true); } catch (Throwable ignored) { }
            if (former != null) former.uncaughtException(thread, e);
        });
        writer.execute(() -> { apk = apkId(); if (part.isEmpty()) exits(); }); // Android's list covers every process: the library reads it
    }

    /** The game that starts (null: none). `where` answers while it runs. */
    public static void playing(String name, Scene where) {
        game = name == null ? "" : name;
        scene = where;
        if (app != null) prefs().edit().putString("playing", game).apply();
    }
    static boolean asks(Scene where) { return scene == where; }

    /** Keeps an error. The same one again only counts: a drawing that fails does so on every frame. */
    public static void add(String kind, String detail, Throwable e) {
        try { put(kind, detail, e, false); } catch (Exception ex) { android.util.Log.w("Wolfrium", "Error log", ex); }
    }

    private static void put(String kind, String detail, Throwable e, boolean now) throws Exception {
        put(System.currentTimeMillis(), kind, detail, e == null ? "" : cut(android.util.Log.getStackTraceString(e).trim(), e.toString(), STACK), game, true, now);
    }

    private static void put(long at, String kind, String detail, String stack, String name, boolean live, boolean now) throws Exception {
        if (app == null) return;
        String text = cut(detail == null ? "" : detail.trim(), "", DETAIL);
        boolean write = true;
        synchronized (LOCK) {
            JSONObject same = null;
            for (int i = errors.length() - 1; i >= 0 && same == null; i--) {
                JSONObject o = errors.getJSONObject(i);
                if (kind.equals(o.optString("kind")) && text.equals(o.optString("detail")) && stack.equals(o.optString("stack"))
                        && name.equals(o.optString("game")) && apk.equals(o.optString("apk"))) same = o;
            }
            if (same != null) {
                int times = same.optInt("times", 1) + 1;
                same.put("times", times).put("last", at);
                write = now || Integer.bitCount(times) == 1; // 2, 4, 8…: not once per frame
            } else {
                String where = "";
                Scene s = scene;
                if (live && s != null) try { where = s.describe(); } catch (Throwable moving) { where = ""; } // another thread may be changing it
                errors.put(new JSONObject().put("at", at).put("last", at).put("times", 1).put("kind", kind).put("detail", text)
                    .put("stack", stack).put("game", name).put("where", cut(where, "", DETAIL)).put("apk", apk).put("version", version()));
                while (errors.length() > ENTRIES) errors.remove(0);
            }
        }
        if (now) store(); else if (write) writer.execute(ErrorLog::store);
    }

    /** What a game could not find, or runs in a way that is still approximate: said once each, with how many times. */
    static void notes(Map<String, Integer> issues) {
        if (app == null || game.isEmpty() || issues.isEmpty()) return;
        String text = lines(issues, 60);
        synchronized (LOCK) {
            try {
                JSONObject former = games.optJSONObject(game);
                if (former != null && text.equals(former.optString("notes"))) return;
                games.put(game, new JSONObject().put("at", System.currentTimeMillis()).put("notes", text));
                while (games.length() > GAMES) {
                    String oldest = null;
                    for (java.util.Iterator<String> it = games.keys(); it.hasNext(); ) {
                        String k = it.next();
                        if (oldest == null || games.getJSONObject(k).optLong("at") < games.getJSONObject(oldest).optLong("at")) oldest = k;
                    }
                    games.remove(oldest);
                }
            } catch (Exception e) { return; }
        }
        writer.execute(ErrorLog::store);
    }
    static String lines(Map<String, Integer> issues, int most) {
        StringBuilder s = new StringBuilder();
        int n = 0;
        for (Map.Entry<String, Integer> e : issues.entrySet()) {
            if (n++ == most) { s.append("… y ").append(issues.size() - most).append(" más\n"); break; }
            s.append(e.getKey().replace('\n', ' ')).append(e.getValue() > 1 ? " ×" + e.getValue() : "").append('\n');
        }
        return s.toString().trim();
    }

    private static void store() {
        try {
            byte[] b;
            synchronized (LOCK) { b = new JSONObject().put("errors", errors).put("games", games).toString().getBytes(StandardCharsets.UTF_8); }
            synchronized (ErrorLog.class) { SafeFile.write(file(), b); }
        } catch (Throwable e) { android.util.Log.w("Wolfrium", "Error log", e); }
    }

    /** What Android itself knows of the times the app ended: it froze, native code failed or the memory ran out. */
    private static void exits() {
        if (Build.VERSION.SDK_INT < 30) return;
        try {
            long since = prefs().getLong("exits", 0), now = System.currentTimeMillis();
            String played = prefs().getString("playing", "");
            prefs().edit().putLong("exits", now).putString("playing", game).apply();
            if (since == 0) return; // the first time there is nothing to compare with
            ActivityManager am = (ActivityManager) app.getSystemService(Context.ACTIVITY_SERVICE);
            java.util.List<ApplicationExitInfo> list = am.getHistoricalProcessExitReasons(app.getPackageName(), 0, 16);
            for (int i = list.size() - 1; i >= 0; i--) {
                ApplicationExitInfo x = list.get(i);
                if (x.getTimestamp() <= since) continue;
                boolean front = x.getImportance() <= ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND;
                String kind, stack = "";
                switch (x.getReason()) {
                    case ApplicationExitInfo.REASON_ANR: kind = FROZEN; stack = mainThread(x); break;
                    case ApplicationExitInfo.REASON_CRASH_NATIVE: kind = CLOSED; break;
                    case ApplicationExitInfo.REASON_CRASH: if (known(x.getTimestamp())) continue; kind = CLOSED; break;
                    // Behind another app it is what Android does every day.
                    case ApplicationExitInfo.REASON_LOW_MEMORY: if (!front) continue; kind = MEMORY; break;
                    case ApplicationExitInfo.REASON_SIGNALED: if (!front) continue; kind = KILLED; break;
                    default: continue;
                }
                put(x.getTimestamp(), kind, "Android: motivo " + x.getReason() + ", estado " + x.getStatus() + ", memoria " + x.getPss() / 1024 + " MB"
                    + (x.getDescription() == null ? "" : "\n" + x.getDescription()), stack, played, false, false);
            }
        } catch (Exception e) { android.util.Log.w("Wolfrium", "Exit reasons", e); }
    }
    private static int looked;
    private static boolean known(long at) throws Exception {
        synchronized (LOCK) {
            for (int i = 0; i < errors.length(); i++) {
                JSONObject o = errors.getJSONObject(i);
                if (CLOSED.equals(o.optString("kind")) && Math.abs(o.optLong("last") - at) < 20000) return true;
            }
        }
        return false;
    }
    /** Of the state of every thread that Android keeps, only the main one: the one that stopped answering. */
    private static String mainThread(ApplicationExitInfo x) {
        try (InputStream in = x.getTraceInputStream()) {
            if (in == null) return "";
            java.io.ByteArrayOutputStream all = new java.io.ByteArrayOutputStream();
            byte[] b = new byte[65536];
            for (int n; (n = in.read(b)) > 0 && all.size() < 4 << 20; ) all.write(b, 0, n);
            return mainThread(all.toString("UTF-8"));
        } catch (Exception e) { return ""; }
    }
    static String mainThread(String trace) {
        int from = trace.indexOf("\"main\"");
        if (from < 0) return "";
        int to = trace.indexOf("\n\n", from);
        return cut(trace.substring(from, to < 0 ? trace.length() : to).trim(), "", STACK);
    }

    /** The start says where it failed and the end what caused it, so what goes is the middle. */
    static String cut(String s, String empty, int most) {
        if (s.isEmpty()) return empty;
        return s.length() <= most ? s : s.substring(0, most * 2 / 3) + "\n…\n" + s.substring(s.length() - most / 3);
    }

    /** The first 8 characters of the APK's SHA-256: which build this is, and so which mapping.txt reads its names. */
    private static String apkId() {
        try {
            PackageInfo p = app.getPackageManager().getPackageInfo(app.getPackageName(), 0);
            if (prefs().getLong("apkOf", 0) == p.lastUpdateTime && prefs().contains("apk")) return prefs().getString("apk", "");
            java.security.MessageDigest d = java.security.MessageDigest.getInstance("SHA-256");
            try (InputStream in = new java.io.FileInputStream(app.getPackageCodePath())) {
                byte[] b = new byte[65536];
                for (int n; (n = in.read(b)) > 0; ) d.update(b, 0, n);
            }
            byte[] hash = d.digest();
            StringBuilder s = new StringBuilder();
            for (int i = 0; i < 4; i++) s.append(String.format(Locale.ROOT, "%02x", hash[i]));
            prefs().edit().putLong("apkOf", p.lastUpdateTime).putString("apk", s.toString()).apply();
            return s.toString();
        } catch (Exception e) { return ""; }
    }
    private static String version() {
        try { return app.getPackageManager().getPackageInfo(app.getPackageName(), 0).versionName; } catch (Exception e) { return "?"; }
    }

    public static int count() { synchronized (LOCK) { return errors.length(); } }

    private static String date(long at) { return new SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.ROOT).format(new Date(at)); }

    /** The whole report. In Spanish: it is for whoever makes Wolfrium. Not on the main thread. */
    static String report() {
        StringBuilder s = new StringBuilder();
        s.append("Wolfrium ").append(version()).append(" · APK ").append(apk.isEmpty() ? "?" : apk).append('\n');
        s.append(Build.MANUFACTURER).append(' ').append(Build.MODEL).append(" · Android ").append(Build.VERSION.RELEASE).append(" (").append(Build.VERSION.SDK_INT).append(")");
        try {
            ActivityManager.MemoryInfo m = new ActivityManager.MemoryInfo();
            ((ActivityManager) app.getSystemService(Context.ACTIVITY_SERVICE)).getMemoryInfo(m);
            s.append(" · RAM ").append(m.totalMem >> 20).append(" MB (libre ").append(m.availMem >> 20).append(") · espacio libre ").append(app.getFilesDir().getUsableSpace() >> 20).append(" MB");
        } catch (Exception ignored) { }
        s.append(" · idioma ").append(AppLanguage.code()).append("\n").append(date(System.currentTimeMillis())).append('\n');
        Scene here = scene;
        if (here != null) {
            String where = "";
            try { where = here.describe(); } catch (Throwable moving) { }
            s.append("\n== Ahora: ").append(game).append(" ==\n").append(where).append('\n');
        }
        synchronized (LOCK) {
            s.append("\n== Fallos: ").append(errors.length()).append(" ==\n");
            for (int i = errors.length() - 1; i >= 0; i--) {
                JSONObject o = errors.optJSONObject(i);
                int times = o.optInt("times", 1);
                s.append("\n").append(errors.length() - i).append(") ").append(date(o.optLong("at"))).append(" · ").append(o.optString("kind"));
                if (!o.optString("game").isEmpty()) s.append(" · ").append(o.optString("game"));
                if (times > 1) s.append(" · ").append(times).append(" veces, la última ").append(date(o.optLong("last")));
                s.append("\n[").append(o.optString("version")).append(" · APK ").append(o.optString("apk")).append("]\n");
                for (String k : new String[]{"detail", "where", "stack"}) if (!o.optString(k).isEmpty()) s.append(o.optString(k)).append('\n');
            }
            if (games.length() > 0) s.append("\n== Avisos de los últimos juegos ==\n");
            for (java.util.Iterator<String> it = games.keys(); it.hasNext(); ) {
                String k = it.next();
                JSONObject o = games.optJSONObject(k);
                s.append('\n').append(k).append(" · ").append(date(o.optLong("at"))).append('\n').append(o.optString("notes")).append('\n');
            }
        }
        return s.toString().trim();
    }

    private static void prepare(Activity a, java.util.function.Consumer<String> then) {
        writer.execute(() -> { String text = report(); a.runOnUiThread(() -> { if (!a.isFinishing() && !a.isDestroyed()) then.accept(text); }); });
    }

    private static String T(String es, String en) { return AppLanguage.tr(es, en); }

    /** The report on screen, as it would be sent, with room for a comment and the buttons to send or copy it. `back` runs when it closes. */
    public static void show(Activity a, WebSheet sheet, Runnable back) {
        prepare(a, text -> {
            boolean failed = count() > 0; // the settings open it too when nothing has failed
            JSONObject spec = WebSheet.notice(failed ? "warning" : "info", failed ? T("¡Uy! Apareció un error", "Oops! An error occurred") : T("Registro de errores", "Error log"),
                T("¿Deseas enviar el registro de errores?", "Do you want to send the error log?"), text,
                T("close|Cerrar|ghost", "close|Close|ghost"), T("copy|Copiar|ghost", "copy|Copy|ghost"), T("share|Enviar|primary", "share|Send|primary"));
            try { spec.put("dismissible", true).put("comment", T("¿Qué pasó? (opcional)", "What happened? (optional)")).put("traceLabel", T("Lo que se envía", "What is sent")); } catch (Exception ignored) { }
            sheet.show(spec, b -> {
                String whole = commented(text, b.optString("comment"));
                if ("share".equals(b.optString("id"))) {
                    if (!server.isEmpty()) sheet.toast(T("Enviando…", "Sending…"));
                    send(a, whole, sent -> {
                        if (server.isEmpty() || a.isFinishing() || a.isDestroyed()) return;
                        sheet.toast(sent ? T("¡Enviado! Gracias", "Sent! Thank you") : T("No se pudo enviar. Elige otra forma", "Could not send it. Choose another way"));
                    });
                }
                else if ("copy".equals(b.optString("id")) && copy(a, whole) && Build.VERSION.SDK_INT < 33) sheet.toast(T("Copiado", "Copied")); // Android 13 says it itself
                if (b.optBoolean("closed")) back.run();
            });
        });
    }

    /** Without a screen of ours (the game failed before it opened). */
    static void sendNow(Activity a, Runnable then) {
        prepare(a, text -> send(a, text, sent -> {
            if (sent) android.widget.Toast.makeText(a.getApplicationContext(), T("¡Enviado! Gracias", "Sent! Thank you"), android.widget.Toast.LENGTH_SHORT).show();
            then.run();
        }));
    }

    private static boolean copy(Activity a, String text) {
        try { ((android.content.ClipboardManager) a.getSystemService(Context.CLIPBOARD_SERVICE)).setPrimaryClip(ClipData.newPlainText("Wolfrium", text)); return true; }
        catch (RuntimeException e) { return false; }
    }

    /** Your own server goes here: reports are posted to /registros.json and the newest version is read from /version.json (Firebase Realtime Database). Its rules only let new ones in: with this
     * address nobody can read, change or delete them. Empty: always the share menu. */
    public static String server = "";
    private static final int MOST = 90000; // the rules refuse 100000 characters
    private static final int COMMENT = 1000; // Notice in ui-web/src/screens.jsx has the same limit

    /** What the player wrote goes first, marked line by line so it is never taken for the report's own text. */
    static String commented(String text, String comment) {
        String c = comment.trim();
        return c.isEmpty() ? text : "== Comentario ==\n> " + c.substring(0, Math.min(c.length(), COMMENT)).replace("\n", "\n> ") + "\n\n" + text;
    }

    /** Sends the report by itself; if it cannot, the share menu opens. `then` hears which. Only a tap of the player comes here. */
    static void send(Activity a, String text, java.util.function.Consumer<Boolean> then) {
        if (server.isEmpty()) { share(a, text); then.accept(false); return; }
        String address = server;
        new Thread(() -> {
            boolean sent = post(address + "/registros.json", JSONObject.quote(cut(text, "", MOST)));
            new Handler(Looper.getMainLooper()).post(() -> {
                if (!sent && !a.isFinishing() && !a.isDestroyed()) share(a, text);
                then.accept(sent);
            });
        }, "WolfriumReport").start();
    }
    private static boolean post(String address, String json) {
        java.net.HttpURLConnection c = null;
        try {
            byte[] b = json.getBytes(StandardCharsets.UTF_8);
            c = (java.net.HttpURLConnection) new java.net.URL(address).openConnection();
            c.setRequestMethod("POST");
            c.setConnectTimeout(8000); c.setReadTimeout(10000);
            c.setInstanceFollowRedirects(false); c.setUseCaches(false);
            c.setRequestProperty("Content-Type", "application/json; charset=utf-8");
            c.setDoOutput(true); c.setFixedLengthStreamingMode(b.length);
            try (java.io.OutputStream out = c.getOutputStream()) { out.write(b); }
            int code = c.getResponseCode();
            if (code / 100 != 2) android.util.Log.w("Wolfrium", "Report refused: " + code);
            return code / 100 == 2;
        } catch (java.io.IOException | RuntimeException e) { android.util.Log.w("Wolfrium", "Report not sent", e); return false; } // SecurityException: a build without the permission
        finally { if (c != null) c.disconnect(); }
    }


    static void share(Activity a, String text) {
        Intent send = new Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_SUBJECT, "Wolfrium " + version());
        String name = "Wolfrium-errores-" + new SimpleDateFormat("yyyyMMdd-HHmm", Locale.ROOT).format(new Date()) + ".txt";
        try {
            File dir = ReportProvider.folder(a);
            File[] old = dir.listFiles();
            if (old != null) for (File f : old) f.delete();
            SafeFile.write(new File(dir, name), text.getBytes(StandardCharsets.UTF_8));
            // A file, because chats cut a long text.
            android.net.Uri uri = ReportProvider.uri(a, name);
            send.putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION).setClipData(ClipData.newRawUri(name, uri));
        } catch (java.io.IOException e) { send.putExtra(Intent.EXTRA_TEXT, cut(text, "", 90000)); }
        try { a.startActivity(Intent.createChooser(send, null).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)); }
        catch (RuntimeException none) { copy(a, text); }
    }

    /** Once after the app closed by itself: `then` gets the game that was open ("" outside one), to offer the report. */
    public static void lastTimeClosed(Activity a, java.util.function.Consumer<String> then) {
        writer.execute(() -> {
            if (looked++ > 0) { exits(); if (scene == null) playing(null, null); } // back from a game that ran in its own process
            long seen = prefs().getLong("seen", 0), newest = seen;
            String name = null;
            synchronized (LOCK) {
                for (int i = 0; i < errors.length(); i++) {
                    JSONObject o = errors.optJSONObject(i);
                    String kind = o.optString("kind");
                    if (o.optLong("last") <= newest || !CLOSED.equals(kind) && !FROZEN.equals(kind) && !MEMORY.equals(kind)) continue;
                    newest = o.optLong("last"); name = o.optString("game");
                }
            }
            if (name == null) return;
            prefs().edit().putLong("seen", newest).apply();
            String of = name;
            new Handler(Looper.getMainLooper()).post(() -> { if (!a.isFinishing() && !a.isDestroyed()) then.accept(of); });
        });
    }

    /** Tests: as when the process starts, keeping the files. */
    static void restartProcess() { synchronized (LOCK) { app = null; scene = null; game = apk = ""; errors = new JSONArray(); games = new JSONObject(); } }
    static void await() throws Exception { writer.submit(() -> { }).get(); }
}
