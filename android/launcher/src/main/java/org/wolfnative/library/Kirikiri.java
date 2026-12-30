package org.wolfnative.library;

import android.app.Activity;
import android.content.Intent;
import android.os.Build;
import java.io.File;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import org.json.JSONObject;
import org.wolfrium.kirikiri.JuegoActivity;
import org.wolfrium.kirikiri.ReglaXp3;

/**
 * Kirikiri games in the library: how one is told apart, which files it keeps and how it opens. The engine is
 * android/kirikiri, in a process of its own; WOLF games never come through here.
 * files/games/<name>/: wolfrium.json ("engine": "kirikiri", "xp3": the cipher rule), game/ (or "source") and saves/.
 */
final class Kirikiri {
    private Kirikiri() { }

    static boolean is(JSONObject info) { return "kirikiri".equals(info.optString("engine")); }

    /** The native engine is built for 64-bit ARM and needs Android 10. */
    static boolean supported() { return Build.VERSION.SDK_INT >= 29 && Arrays.asList(Build.SUPPORTED_ABIS).contains("arm64-v8a"); }

    /**
     * A folder with .xp3 archives, with an unpacked "data" folder that starts a Kirikiri game, or whose .exe carries the
     * archive inside. Asked before WOLF's rule: some of these games have an empty "data" folder too.
     */
    static boolean game(GameImport.Tree t, List<GameImport.Node> kids) throws Exception {
        for (GameImport.Node n : kids) if (!n.dir && xp3(n.name)) return true;
        boolean data = false;
        for (GameImport.Node n : kids) {
            if (n.name.equalsIgnoreCase("data.wolf")) return false;
            if (!n.dir || !n.name.equalsIgnoreCase("data")) continue;
            data = true;
            for (GameImport.Node k : t.children(n)) if (!k.dir && k.name.equalsIgnoreCase("startup.tjs")) return true;
        }
        if (!data) for (GameImport.Node n : kids) if (!n.dir && n.size > 1 << 20 && n.name.toLowerCase(Locale.ROOT).endsWith(".exe"))
            try (java.io.InputStream in = t.open(n)) { if (ReglaXp3.inicio(in) > 0) return true; } catch (java.io.IOException unreadable) { }
        return false;
    }
    /** Of the above, one that is a game without a doubt: data.xp3 or data/startup.tjs. Any other archive may be a patch or an extra. */
    static boolean surely(GameImport.Tree t, List<GameImport.Node> kids) throws Exception {
        for (GameImport.Node n : kids) {
            if (!n.dir && n.name.equalsIgnoreCase("data.xp3")) return true;
            if (n.dir && n.name.equalsIgnoreCase("data")) for (GameImport.Node k : t.children(n)) if (!k.dir && k.name.equalsIgnoreCase("startup.tjs")) return true;
        }
        return false;
    }
    static boolean game(File folder) {
        String[] list = folder.list((d, n) -> xp3(n));
        return list != null && list.length > 0 || JuegoActivity.arranca(folder);
    }
    /** The same for an unpacked archive, whose game may be up to two folders down. */
    static boolean inside(File folder, int depth) {
        if (game(folder)) return true;
        File[] list = depth < 2 ? folder.listFiles(File::isDirectory) : null;
        if (list != null) for (File f : list) if (inside(f, depth + 1)) return true;
        return false;
    }
    private static boolean xp3(String name) { return name.toLowerCase(Locale.ROOT).endsWith(".xp3"); }

    /** All but the backup some games leave of their .exe. The .dll are not used, but the game asks whether they are there. */
    static boolean keeps(String path) { return !path.toLowerCase(Locale.ROOT).endsWith(".bak"); }

    /** Where the game's files are: its copy, or the folder it was added from. */
    static File files(File dir, JSONObject info) {
        String source = info.optString("source");
        return source.isEmpty() ? new File(dir, "game") : new File(source);
    }

    /**
     * "Kirikiri Z · 1.4.0.8": the engine the game was made with, as Windows shows it in its .exe; of the 2, "2.32", since
     * the rest is a build number. Read once and kept in wolfrium.json ("kirikiri"). It is not the game's own version.
     */
    static String label(File dir, JSONObject info) {
        if (!info.has("kirikiri")) try {
            File files = files(dir, info);
            String exe = JuegoActivity.exe(files);
            if (exe == null) return "Kirikiri"; // its folder cannot be read now
            String v = ReglaXp3.version(new File(files, exe));
            info.put("kirikiri", v == null ? "" : v);
            java.nio.file.Files.write(new File(dir, "wolfrium.json").toPath(), info.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8));
        } catch (Exception notKept) { /* asked again next time */ }
        String v = info.optString("kirikiri");
        if (v.isEmpty()) return "Kirikiri";
        if (v.startsWith("1.")) return "Kirikiri Z \u00b7 " + v;
        String[] n = v.split("\\.");
        return "Kirikiri 2 \u00b7 " + n[0] + "." + n[1];
    }

    static Intent open(Activity a, File dir, JSONObject info) {
        Intent i = new Intent(a, JuegoActivity.class).putExtra(JuegoActivity.CARPETA, files(dir, info).getAbsolutePath())
            .putExtra(JuegoActivity.PARTIDAS, new File(dir, "saves").getAbsolutePath())
            .putExtra(JuegoActivity.NOMBRE, info.optString("name", dir.getName())).putExtra(JuegoActivity.FICHA, dir.getAbsolutePath());
        String rule = info.optString("xp3");
        return rule.isEmpty() ? i : i.putExtra(JuegoActivity.REGLA, rule);
    }
}
