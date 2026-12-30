package org.wolfnative.sample;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import org.json.JSONArray;

/**
 * Names inside the game folder, for the commands that ask about files (122 "list of the files of a folder").
 * An import copies only Data, so the names of what lies beside it (extras, manuals, the player) are kept in files.json:
 * paths relative to the game folder, folders with a final "/". Contents of Data and Save are not in it.
 */
public final class GameFolder {
    private GameFolder() { }
    static final String FILE = "files.json", MISSING = "<<ERROR>>";
    /** More names than any game has beside Data; a wrong folder (a whole download list) stops here. */
    public static final int LIMIT = 4000;

    /** True for the two folders whose contents are looked up elsewhere: Data (inventory) and Save (the player's own). */
    public static boolean kept(String path) { return path.equalsIgnoreCase("Data/") || path.equalsIgnoreCase("Save/"); }

    public static void write(File gameDir, List<String> beside) throws IOException {
        Files.write(new File(gameDir, FILE).toPath(), new JSONArray(beside).toString().getBytes(StandardCharsets.UTF_8));
    }

    /** Names beside Data: read in place for a game used from its original folder, else files.json; null when unknown. */
    static List<String> beside(File gameDir, File linkedData) {
        List<String> out = new ArrayList<>();
        if (linkedData != null) { walk(linkedData.getParentFile(), "", out); return out; }
        try {
            JSONArray a = new JSONArray(new String(Files.readAllBytes(new File(gameDir, FILE).toPath()), StandardCharsets.UTF_8));
            for (int i = 0; i < a.length(); i++) out.add(a.getString(i));
            return out;
        } catch (Exception olderImport) { return null; }
    }

    private static void walk(File dir, String prefix, List<String> out) {
        File[] list = dir.listFiles();
        if (list != null) for (File f : list) {
            if (out.size() >= LIMIT) return;
            String path = prefix + f.getName() + (f.isDirectory() ? "/" : "");
            out.add(path);
            if (f.isDirectory() && !kept(path)) walk(f, path, out);
        }
    }

    /**
     * Files and folders directly inside {@code path}, which is relative to the game folder ("" is the game folder),
     * one per line in Windows' order; "<<ERROR>>" when it is not a folder (2.22 and 3.691).
     * {@code own}: folder that holds what this game wrote (saves, exported texts).
     */
    static String list(String path, Collection<String> data, List<String> beside, File own) {
        StringBuilder b = new StringBuilder();
        for (String part : path.replace('\\', '/').split("/")) {
            if (part.isEmpty() || part.equals(".")) continue;
            if (part.equals("..")) return MISSING;
            b.append(part).append('/');
            if (own != null) own = child(own, part);
        }
        String folder = b.toString();
        Map<String, String> names = new TreeMap<>(); // NTFS sorts by the upper-case name
        boolean found = folder.isEmpty();
        if (found) names.put("DATA", "Data");
        found |= add(folder, data, names);
        if (beside != null) found |= add(folder, beside, names);
        String[] written = own == null ? null : own.list();
        if (written != null) { found = true; for (String n : written) names.putIfAbsent(n.toUpperCase(Locale.ROOT), n); }
        // A game imported before files.json existed: nothing is known beside Data.
        if (!found) return beside == null && !folder.regionMatches(true, 0, "Data/", 0, 5) ? "" : MISSING;
        return String.join("\n", names.values());
    }

    private static boolean add(String folder, Collection<String> paths, Map<String, String> names) {
        boolean found = false;
        int n = folder.length();
        for (String p : paths) {
            if (!p.regionMatches(true, 0, folder, 0, n)) continue;
            found = true;
            int end = p.indexOf('/', n);
            String name = end < 0 ? p.substring(n) : p.substring(n, end);
            if (!name.isEmpty()) names.putIfAbsent(name.toUpperCase(Locale.ROOT), name);
        }
        return found;
    }

    private static File child(File dir, String name) {
        File exact = new File(dir, name);
        String[] names = exact.exists() ? null : dir.list();
        if (names != null) for (String n : names) if (n.equalsIgnoreCase(name)) return new File(dir, n);
        return exact;
    }
}
