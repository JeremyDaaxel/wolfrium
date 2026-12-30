package org.wolfnative.library;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;
import org.json.JSONObject;

/**
 * The saves of a Kirikiri game. The game writes them, somewhere under files/games/<name>/saves: KAG calls them data3.kdt, or
 * data3.bmp when they carry their picture; other scripts, savedata012.bmp. Beside them it keeps an index with their dates
 * (datasc.ksd) that only the game reads, so a copy always takes all of them.
 */
final class KirikiriSaves {
    private KirikiriSaves() { }

    private static final Pattern NUMBERED = Pattern.compile("\\D{0,60}(\\d{1,4})\\.(kdt|ksd|sav|dat|bmp)", Pattern.CASE_INSENSITIVE);
    private static final Pattern NOT_ONE = Pattern.compile("snap|shot|capture|thumb|record", Pattern.CASE_INSENSITIVE); // pictures and lists some games number too
    private static final List<String> BEST = java.util.Arrays.asList("kdt", "ksd", "sav", "dat", "bmp"); // of a save in two files, the one with the data
    private static final String MARK = "wolfrium-saves.json";

    /** By number; those the player gave a name to, at the end. */
    static List<File> list(File saves) {
        Map<String, File> found = new TreeMap<>();
        for (File f : files(saves)) if (number(f) >= 0 || ext(f).equals("kdt") && !NUMBERED.matcher(f.getName()).matches())
            found.merge(base(f), f, (a, b) -> BEST.indexOf(ext(b)) < BEST.indexOf(ext(a)) ? b : a);
        List<File> out = new ArrayList<>(found.values());
        out.sort(Comparator.comparingInt((File f) -> number(f) < 0 ? 9999 : number(f)).thenComparing(File::getPath, String.CASE_INSENSITIVE_ORDER));
        return out;
    }

    /** The number in its name, or -1 when it is not a numbered save. KAG keeps 999 and up for itself. */
    static int number(File f) {
        Matcher m = NUMBERED.matcher(f.getName());
        if (!m.matches() || !ext(f).equals("kdt") && NOT_ONE.matcher(f.getParentFile().getName() + "/" + f.getName()).find()) return -1;
        int n = Integer.parseInt(m.group(1));
        return n < 999 ? n : -1;
    }

    /** The save and the picture some games keep beside it with the same name. */
    static boolean delete(File save) {
        File[] list = save.getParentFile().listFiles((d, n) -> base(new File(d, n)).equals(base(save)));
        boolean ok = list != null;
        if (list != null) for (File f : list) ok &= f.delete();
        return ok;
    }

    private static String ext(File f) { return f.getName().substring(f.getName().lastIndexOf('.') + 1).toLowerCase(Locale.ROOT); }
    private static String base(File f) { return f.getPath().replaceFirst("\\.[^./\\\\]*$", "").toLowerCase(Locale.ROOT); }

    /** Everything the game keeps there but the engine's log. */
    private static List<File> files(File saves) {
        List<File> out = new ArrayList<>();
        ArrayDeque<File> todo = new ArrayDeque<>();
        todo.add(saves);
        while (!todo.isEmpty()) {
            File[] list = todo.poll().listFiles();
            if (list != null) for (File f : list) if (f.isDirectory()) todo.add(f); else if (!f.getName().endsWith(".log")) out.add(f);
        }
        return out;
    }

    /** All of them in a zip that says which game they are from. */
    static void export(File saves, String game, OutputStream to) throws IOException, org.json.JSONException {
        try (ZipOutputStream z = new ZipOutputStream(to)) {
            z.putNextEntry(new ZipEntry(MARK));
            z.write(new JSONObject().put("engine", "kirikiri").put("name", game).toString().getBytes(StandardCharsets.UTF_8));
            z.closeEntry();
            for (File f : files(saves)) {
                ZipEntry e = new ZipEntry(saves.toPath().relativize(f.toPath()).toString().replace('\\', '/'));
                e.setTime(f.lastModified());
                z.putNextEntry(e);
                Files.copy(f.toPath(), z);
                z.closeEntry();
            }
        }
    }

    /** Unpacks one of those zips beside the game's saves, without touching them; returns the name of its game, or null when it is something else. */
    static String read(File dir, InputStream from) throws IOException {
        File fresh = new File(dir, "saves.new");
        org.wolfnative.sample.WolfImporter.delete(fresh);
        String game = null;
        long total = 0;
        try (ZipInputStream z = new ZipInputStream(from)) {
            String root = fresh.getCanonicalPath() + File.separator;
            byte[] b = new byte[65536];
            int count = 0;
            for (ZipEntry e; (e = z.getNextEntry()) != null; ) {
                if (e.isDirectory()) continue;
                boolean mark = e.getName().equals(MARK);
                if (!mark && game == null) break; // the mark comes first: anything else is not ours
                File f = new File(fresh, e.getName());
                if (!f.getCanonicalPath().startsWith(root) || ++count > 5000) throw new IOException(e.getName());
                java.io.ByteArrayOutputStream said = new java.io.ByteArrayOutputStream();
                if (!mark) f.getParentFile().mkdirs();
                try (OutputStream out = mark ? said : new java.io.FileOutputStream(f)) {
                    for (int n; (n = z.read(b)) > 0; ) { if ((total += n) > 512L << 20) throw new IOException("too large"); out.write(b, 0, n); }
                }
                if (mark) try { game = new JSONObject(new String(said.toByteArray(), StandardCharsets.UTF_8)).getString("name"); } catch (org.json.JSONException other) { break; }
                else if (e.getTime() > 0) f.setLastModified(e.getTime());
            }
        } catch (IOException | RuntimeException bad) { org.wolfnative.sample.WolfImporter.delete(fresh); throw bad; }
        if (game != null && !files(fresh).isEmpty()) return game;
        org.wolfnative.sample.WolfImporter.delete(fresh);
        return null;
    }

    /** Puts what {@link #read} unpacked in the place of the saves; if it cannot, the ones there were stay. */
    static void replace(File dir) throws IOException {
        File saves = new File(dir, "saves"), fresh = new File(dir, "saves.new"), old = new File(dir, "saves.old");
        repair(dir);
        org.wolfnative.sample.WolfImporter.delete(old);
        if (saves.exists() && !saves.renameTo(old)) throw new IOException("saves");
        if (!fresh.renameTo(saves)) { old.renameTo(saves); throw new IOException("saves.new"); }
        org.wolfnative.sample.WolfImporter.delete(old);
    }

    static void cancel(File dir) { org.wolfnative.sample.WolfImporter.delete(new File(dir, "saves.new")); }

    /** The app closed halfway through {@link #replace}: the saves there were come back. */
    static void repair(File dir) {
        File saves = new File(dir, "saves"), old = new File(dir, "saves.old");
        if (!saves.exists() && old.exists()) old.renameTo(saves);
    }
}
