package org.wolfnative.sample;

import org.json.JSONObject;

import java.io.*;
import java.nio.channels.FileChannel;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Prepares a game copied into the app (Wolfrium "Abrir directorio") for the engine. Pure Java: the same steps run in
 * on the PC.
 *
 * Layout of a game folder (gameDir):
 *   Data/      the game's Data folder as copied, then with its archives extracted
 *   Data.wolf  copied from beside Game.exe when present (WOLF 2.2+ single archive)
 *   root/      the font files that were beside Game.exe (WOLF loads them at start)
 *   json/      converter output read by the engine (json/fonts: packaged fonts)
 *   saves/     the engine's saves for this game
 *
 * Archives win over loose files of the same name, as in the WOLF player (loose files do not override Data.wolf;
 * translations that want loose files rename the archives, e.g. "BasicData.wolf.orig_backup").
 */
public final class WolfImporter {
    private WolfImporter() { }

    public interface Progress { void step(String what); }

    /**
     * Version of the conversion (wolfrium.json "converter"). Raise it whenever the converter output changes, so games
     * imported earlier are converted again before they open (their Data, fonts and saves are kept).
     * 1: Wolfrium 0.3.0. 2: WOLF 2 text code page 1252 (textCodePage), maps without tiles.
     */
    public static final int CONVERTER_VERSION = 5; // player-aware ANSI maps in WOLF 3

    /** Converts an imported game again from its extracted Data (archives were extracted at import). */
    public static JSONObject reconvert(File gameDir) throws Exception {
        File metadata = new File(gameDir, "wolfrium.json");
        JSONObject info = metadata.isFile() ? new JSONObject(new String(java.nio.file.Files.readAllBytes(metadata.toPath()),
                java.nio.charset.StandardCharsets.UTF_8)) : new JSONObject();
        String source = info.optString("source");
        File linked = source.isEmpty() ? null : linkedData(new File(source));
        if (!source.isEmpty() && linkedGone(new File(source))) throw new java.io.FileNotFoundException(source);
        return WolfConverter.convert(new File(gameDir, "Data"), new File(gameDir, "json"), new File(gameDir, "root"),
                info.optInt("playerVersion"), linked);
    }

    /** Extracts every archive and converts; returns game.json. Archives are deleted once extracted (saves space). */
    public static JSONObject prepare(File gameDir, Progress progress) throws Exception {
        return prepare(gameDir, progress, 0);
    }

    public static JSONObject prepare(File gameDir, Progress progress, int player) throws Exception {
        File data = new File(gameDir, "Data");
        data.mkdirs();
        byte[] proKey = proKey(data, gameDir);
        File single = new File(gameDir, "Data.wolf");
        if (single.isFile()) {
            progress.step("Data.wolf");
            extract(single, data, proKey);
            single.delete();
        }
        File[] archives = data.listFiles((d, n) -> n.toLowerCase(Locale.ROOT).endsWith(".wolf"));
        if (archives != null) for (File a : archives) {
            if (isProKeyFile(a)) continue; // kept: it is not an archive
            progress.step(a.getName());
            String base = a.getName().substring(0, a.getName().length() - 5);
            extract(a, child(data, base), proKey);
            a.delete();
        }
        progress.step("convert");
        File json = new File(gameDir, "json");
        JSONObject config = WolfConverter.convert(data, json, new File(gameDir, "root"),player);
        return config;
    }

    /**
     * "Original folder" import: the game stays in `source` and is read there. Its archives (Data.wolf, Data/*.wolf) are
     * extracted into gameDir/Data, which wins over a loose file of the same path as in {@link #prepare}; the converter
     * lists both folders. MainActivity reads a Data file from gameDir first and then from the original Data folder.
     */
    public static JSONObject prepareLinked(File gameDir, File source, Progress progress, int player) throws Exception {
        File data = new File(gameDir, "Data");
        data.mkdirs();
        File sourceData = linkedData(source);
        byte[] proKey = proKey(sourceData != null ? sourceData : source, source);
        if (proKey == null) proKey = proKey(data, gameDir);
        File single = null;
        File[] top = source.listFiles();
        if (top != null) for (File f : top) if (f.isFile() && f.getName().equalsIgnoreCase("Data.wolf")) single = f;
        if (single != null) { progress.step("Data.wolf"); extract(single, data, proKey); }
        File[] archives = sourceData == null ? null : sourceData.listFiles((d, n) -> n.toLowerCase(Locale.ROOT).endsWith(".wolf"));
        if (archives != null) for (File a : archives) {
            if (isProKeyFile(a)) continue;
            progress.step(a.getName());
            String base = a.getName().substring(0, a.getName().length() - 5);
            extract(a, child(data, base), proKey);
        }
        progress.step("convert");
        return WolfConverter.convert(data, new File(gameDir, "json"), new File(gameDir, "root"), player, sourceData);
    }

    /** The original game's Data folder (any case), or null. */
    public static File linkedData(File source) {
        File[] list = source == null ? null : source.listFiles();
        if (list != null) for (File f : list) if (f.isDirectory() && f.getName().equalsIgnoreCase("Data")) return f;
        return null;
    }

    /** The original game is not where it was picked. One that comes as a single Data.wolf has no Data folder: the archive counts. */
    public static boolean linkedGone(File source) { return linkedData(source) == null && !child(source, "Data.wolf").isFile(); }

    /** Streams the archive's files into `target`, merging with existing folders whose names differ only in case. */
    static int extract(File archive, File target) throws IOException { return extract(archive, target, null); }

    /** WOLF Pro key file (Game.wolf and the other WolfProCrypt names) in Data or the game folder: one that is not a DX archive. */
    static boolean isProKeyFile(File f) {
        if (!f.isFile() || !WolfProCrypt.isKeyFileName(f.getName())) return false;
        byte[] head = new byte[2];
        try (java.io.InputStream in = new java.io.FileInputStream(f)) {
            return in.read(head) == 2 && !(head[0] == 'D' && head[1] == 'X');
        } catch (IOException e) { return false; }
    }

    static byte[] proKey(File data, File gameDir) throws IOException {
        for (File dir : new File[]{data, gameDir}) {
            File[] list = dir.listFiles();
            if (list != null) for (File f : list) if (isProKeyFile(f)) return java.nio.file.Files.readAllBytes(f.toPath());
        }
        return null;
    }

    static int extract(File archive, File target, byte[] proKey) throws IOException {
        int[] count = {0};
        try (FileChannel ch = FileChannel.open(archive.toPath(), StandardOpenOption.READ)) {
            WolfArchive.read(WolfArchive.of(ch), e -> {
                File out = resolve(target, e.path);
                out.getParentFile().mkdirs();
                try (OutputStream o = new FileOutputStream(out)) { o.write(e.data); }
                count[0]++;
            }, proKey);
        } catch (WolfArchive.UnsupportedArchive u) {
            throw new WolfArchive.UnsupportedArchive(archive.getName() + ": " + u.getMessage());
        }
        return count[0];
    }

    /**
     * target/relative, each part reusing an existing entry that differs only in case (Windows games refer to their
     * files with inconsistent case; Android storage is case-sensitive). Rejects paths that leave target.
     */
    public static File resolve(File target, String relative) throws IOException {
        File f = target;
        for (String part : relative.replace('\\', '/').split("/")) {
            if (part.isEmpty() || part.equals(".")) continue;
            if (part.equals("..")) throw new IOException("Ruta no válida en el archivo: " + relative);
            f = child(f, part);
        }
        return f;
    }

    /** An imported game's title-bar text from its Data/BasicData/Game.dat (WolfConverter.titleSuffix); "" if none. */
    public static String titleSuffix(File gameDir) {
        File dat = child(child(child(gameDir, "Data"), "BasicData"), "Game.dat");
        try { return dat.isFile() ? WolfConverter.titleSuffix(java.nio.file.Files.readAllBytes(dat.toPath())) : ""; }
        catch (IOException e) { return ""; }
    }

    public static File child(File dir, String name) {
        File exact = new File(dir, name);
        if (exact.exists()) return exact;
        String[] names = dir.list();
        if (names != null) for (String n : names) if (n.equalsIgnoreCase(name)) return new File(dir, n);
        return exact;
    }

    /** Deletes a folder tree (used for a failed or removed import). */
    public static void delete(File f) {
        File[] list = f.listFiles();
        if (list != null) for (File c : list) delete(c);
        f.delete();
    }

    /** Folder name for a new game: letters/digits of the title plus a number when taken. */
    public static File newGameDir(File games, String title) {
        String base = title.replaceAll("[^\\p{L}\\p{N}]+", "_").replaceAll("^_+|_+$", "");
        if (base.isEmpty()) base = "juego";
        if (base.length() > 40) base = base.substring(0, 40);
        File dir = new File(games, base);
        for (int n = 2; dir.exists(); n++) dir = new File(games, base + "_" + n);
        return dir;
    }

    static List<File> fontFiles(File folder) {
        List<File> out = new ArrayList<>();
        File[] list = folder.listFiles();
        if (list != null) for (File f : list) {
            String n = f.getName().toLowerCase(Locale.ROOT);
            if (f.isFile() && (n.endsWith(".ttf") || n.endsWith(".otf") || n.endsWith(".ttc"))) out.add(f);
        }
        return out;
    }
}
