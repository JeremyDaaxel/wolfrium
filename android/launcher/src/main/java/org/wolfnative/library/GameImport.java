package org.wolfnative.library;

import android.content.ContentResolver;
import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.provider.DocumentsContract;
import android.provider.DocumentsContract.Document;

import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * "Abrir directorio": copies a WOLF game from a folder the user picked (Storage Access Framework tree) into
 * files/games/<name>, then extracts and converts it with the engine's WolfImporter. Runs on one background thread;
 * the library re-attaches its listener when it is recreated. The original folder is only read.
 */
final class GameImport {
    interface Listener {
        void progress(String text);
        /** Several games, one after another: which one is being imported now (number counts from 1). */
        default void game(int number, int total, String name) { }
        void done(File game, String name);
        void failed(String message);
        /**
         * The picked folder holds several games: ask first. {@code again} are the ones already in the library;
         * {@code importThem} imports one after another, with those too when it gets true.
         */
        void found(List<String> names, List<String> again, java.util.function.Consumer<Boolean> importThem);
        /** End of a several-game import: how many were imported and the error of each one that was not. */
        void doneMany(int imported, List<String> failures);
    }

    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static Thread running;
    private static Listener listener;
    private static String lastProgress;
    /** Several-game import: the game being imported, told again to a screen that attaches in the middle. */
    private static java.util.function.Consumer<Listener> current;
    private static Runnable pendingResult;

    static synchronized boolean busy() { return running != null; }

    /** Attaches (or detaches with null) the screen that shows progress; a finished result is delivered once. */
    static synchronized void attach(Listener l) {
        listener = l;
        if (l == null) return;
        if (pendingResult != null) { Runnable r = pendingResult; pendingResult = null; MAIN.post(r); }
        else if (running != null) {
            if (current != null) current.accept(l);
            if (lastProgress != null) l.progress(lastProgress);
        }
    }

    static File gamesDir(Context c) { return new File(c.getFilesDir(), "games"); }

    /** Removes copies left by an import that was interrupted (process killed). */
    static synchronized void cleanInterrupted(Context c) {
        if (running != null) return;
        File[] list = gamesDir(c).listFiles((d, n) -> n.startsWith(".importing"));
        if (list != null) for (File f : list) org.wolfnative.sample.WolfImporter.delete(f);
        // The test builds of 2026-12-25 could copy every game into the saves of a Kirikiri one whose .exe is called GAME.
        File[] dirs = gamesDir(c).listFiles(File::isDirectory);
        java.util.List<File> stray = new java.util.ArrayList<>();
        if (dirs != null) for (File d : dirs) { File f = new File(d, "saves/appdata.parte"); if (f.isDirectory()) stray.add(f); }
        if (!stray.isEmpty() && (cleaning == null || !cleaning.isAlive())) {
            cleaning = new Thread(() -> { for (File f : stray) org.wolfnative.sample.WolfImporter.delete(f); }, "wolfrium-clean");
            cleaning.start();
        }
    }
    static Thread cleaning;

    static synchronized void start(Context context, Uri tree, Listener l) { start(context, tree, false, l); }

    /**
     * {@code linked}: the picked folder is read in place through its file path (needs All files
     * access): only BasicData, fonts, the converter output and what the .wolf archives hold are written to files/games.
     */
    static synchronized void start(Context context, Uri tree, boolean linked, Listener l) {
        if (running != null) return;
        Context app = context.getApplicationContext();
        listener = l;
        running = new Thread(() -> {
            if (!linked) { link = false; run(app, tree); return; }
            File folder = treePath(tree);
            // A provider without a file path (cloud, some download apps): copied as before.
            if (folder == null || !folder.isDirectory() || folder.list() == null) { link = false; run(app, tree); return; }
            link = true;
            run(app, new FileTree(folder));
        }, "wolfrium-import");
        running.start();
    }

    /** Import thread only: the current import reads the game in place. */
    private static volatile boolean link;

    /** File path of a folder picked with the system picker: "primary:Games/X", "1A2B-3C4D:Games/X" or "raw:/storage/...". */
    static File treePath(Uri tree) {
        try {
            String id = DocumentsContract.getTreeDocumentId(tree);
            int colon = id.indexOf(':');
            if (colon < 0) return null;
            String volume = id.substring(0, colon), rest = id.substring(colon + 1);
            if (volume.equals("raw")) return new File(rest);
            File base = volume.equalsIgnoreCase("primary") ? android.os.Environment.getExternalStorageDirectory() : new File("/storage/" + volume);
            return rest.isEmpty() ? base : new File(base, rest);
        } catch (Exception e) { return null; }
    }

    private static void post(String progress) {
        synchronized (GameImport.class) { lastProgress = progress; }
        MAIN.post(() -> { Listener l; synchronized (GameImport.class) { l = listener; } if (l != null) l.progress(progress); });
    }

    private static void postGame(int number, int total, String name) {
        java.util.function.Consumer<Listener> now = l -> l.game(number, total, name);
        synchronized (GameImport.class) { current = now; }
        MAIN.post(() -> { Listener l; synchronized (GameImport.class) { l = listener; } if (l != null) now.accept(l); });
    }

    /** Delivers the result to the attached screen, or keeps it until one attaches. */
    private static void finish(java.util.function.Consumer<Listener> result) {
        synchronized (GameImport.class) { running = null; lastProgress = null; current = null; }
        Runnable deliver = new Runnable() { public void run() {
            Listener l;
            synchronized (GameImport.class) { l = listener; if (l == null) { pendingResult = this; return; } }
            result.accept(l);
        }};
        MAIN.post(deliver);
    }


    /** Starts an import from a plain folder: debug builds only (development checks with a folder pushed over adb). */
    static synchronized void startLocal(Context context, File folder, Listener l) {
        if (running != null) return;
        Context app = context.getApplicationContext();
        listener = l;
        running = new Thread(() -> run(app, new FileTree(folder)), "wolfrium-import");
        running.start();
    }

    /** Folder a .zip is unpacked into while it is imported; removed when the import ends (or by cleanInterrupted). */
    private static File unpacked;

    /**
     * Imports from a .zip: only the entries a game needs (anything under a Data folder, Data.wolf and font files) are
     * unpacked into gamesDir/.importing-zip-*, which is then read like a picked folder. Names without the zip UTF-8 flag
     * are read as UTF-8 and, when they are not valid UTF-8, as Shift_JIS (MS932), the code page of Japanese Windows.
     */
    static synchronized void startArchive(Context context, Uri zip, String fileName, Listener l) {
        if (running != null) return;
        Context app = context.getApplicationContext();
        listener = l;
        running = new Thread(() -> {
            link = false; // what it is unpacked into goes away: always copied
            File dir = new File(gamesDir(app), ".importing-zip-" + System.currentTimeMillis());
            synchronized (GameImport.class) { unpacked = dir; }
            String base = fileName == null ? "Game" : fileName.replaceFirst("(?i)\\.(zip|rar|7z|exe)$", "").replace('/', '_');
            if (base.isEmpty() || base.startsWith(".")) base = "Game";
            File root = new File(dir, base);
            try {
                int entries = unpack(app, zip, fileName, dir, root, GameImport::wanted);
                if (entries == 0) throw new UserError(app.getString(R.string.import_not_zip));
                boolean kirikiri = Kirikiri.inside(root, 0);
                if (!kirikiri && !wolf(root, 0)) { // its archive may be inside the .exe
                    unpack(app, zip, fileName, null, root, p -> p.toLowerCase(Locale.ROOT).endsWith(".exe"));
                    kirikiri = Kirikiri.inside(root, 0);
                }
                if (kirikiri) unpack(app, zip, fileName, null, root, p -> !p.toLowerCase(Locale.ROOT).endsWith(".xp3") && Kirikiri.keeps(p));
            } catch (Throwable e) {
                cleanUnpacked();
                String message = e instanceof UserError ? e.getMessage() : e.getClass().getSimpleName() + ": " + e.getMessage();
                android.util.Log.e("Wolfrium", "Unzip", e);
                org.wolfnative.sample.ErrorLog.add("Importar", fileName + "\n" + message, e instanceof UserError ? null : e);
                finish(x -> x.failed(message));
                return;
            }
            root.mkdirs();
            run(app, new FileTree(root));
        }, "wolfrium-import");
        running.start();
    }

    /** Unpacks the entries `wanted` accepts into root; `clean` (null: keep what is there) is emptied before a second try. Returns how many entries the archive has. */
    private static int unpack(Context app, Uri zip, String fileName, File clean, File root, java.util.function.Predicate<String> wanted) throws Exception {
        int entries = 0;
        String lower = fileName == null ? "" : fileName.toLowerCase(Locale.ROOT);
        if (lower.endsWith(".exe")) return unpackExe(app, zip, fileName, root, wanted);
        if (!lower.endsWith(".rar") && !lower.endsWith(".7z")) {
            try { entries = unzip(app, zip, root, wanted, java.nio.charset.StandardCharsets.UTF_8); }
            catch (IllegalArgumentException badName) {
                if (clean != null) org.wolfnative.sample.WolfImporter.delete(clean);
                entries = unzip(app, zip, root, wanted, java.nio.charset.Charset.forName("MS932"));
            } catch (java.util.zip.ZipException notZip) { entries = 0; }
        }
        // .rar, .7z, or a file that did not read as a zip: 7-Zip detects the format.
        if (entries == 0) {
            if (clean != null) org.wolfnative.sample.WolfImporter.delete(clean);
            try { entries = SevenZipUnpack.unpack(app, zip, root, wanted, p -> post(app.getString(R.string.import_unzip, p))); }
            catch (net.sf.sevenzipjbinding.SevenZipException | UnsatisfiedLinkError notArchive) {
                android.util.Log.e("Wolfrium", "7-Zip", notArchive);
                org.wolfnative.sample.ErrorLog.add("Descomprimir", fileName + "\n" + notArchive, notArchive);
                entries = 0;
            }
        }
        return entries;
    }

    /** A game in one .exe (SingleExe). Returns 0 when it is just a program. */
    private static int unpackExe(Context app, Uri uri, String fileName, File root, java.util.function.Predicate<String> wanted) throws Exception {
        java.util.function.IntConsumer percent = p -> post(app.getString(R.string.import_unzip, p));
        long archive, size;
        try (android.os.ParcelFileDescriptor pfd = app.getContentResolver().openFileDescriptor(uri, "r");
             java.io.FileInputStream in = new java.io.FileInputStream(pfd.getFileDescriptor());
             java.nio.channels.FileChannel ch = in.getChannel()) {
            size = ch.size();
            SingleExe.Box box = SingleExe.box(ch);
            if (box != null) {
                long needed = 0;
                for (SingleExe.Entry e : box.files) if (wanted.test(e.path)) needed += e.size;
                gamesDir(app).mkdirs();
                if (gamesDir(app).getUsableSpace() < needed) throw new UserError(app.getString(R.string.import_no_space, (int) (needed >> 20)));
                return SingleExe.unpack(ch, box, root, fileName, wanted, percent);
            }
            archive = SingleExe.archive(ch);
        }
        if (archive >= 0) try { return SevenZipUnpack.unpack(app, uri, archive, root, wanted, percent); }
        catch (net.sf.sevenzipjbinding.SevenZipException | UnsatisfiedLinkError notArchive) {
            org.wolfnative.sample.ErrorLog.add("Descomprimir", fileName + "\n" + notArchive, notArchive);
        }
        // A Kirikiri game with its archive inside the program: played as it is.
        try (InputStream in = app.getContentResolver().openInputStream(uri)) { if (in == null || org.wolfrium.kirikiri.ReglaXp3.inicio(in) <= 0) return 0; }
        catch (java.io.IOException unreadable) { return 0; }
        if (gamesDir(app).getUsableSpace() < size) throw new UserError(app.getString(R.string.import_no_space, (int) (size >> 20)));
        File exe = org.wolfnative.sample.WolfImporter.resolve(root, fileName);
        exe.getParentFile().mkdirs();
        try (InputStream in = app.getContentResolver().openInputStream(uri)) { java.nio.file.Files.copy(in, exe.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING); }
        return 1;
    }

    /**
     * No game in the folder: it may hold one in a single .exe, which is unpacked beside the library while it is imported.
     * Returns the folder it was unpacked into, or null.
     */
    private static File boxes(Context c, Tree t, Node folder, int depth, File into) throws Exception {
        List<Node> kids = t.children(folder);
        for (Node k : kids) {
            if (k.dir || k.size < 1 << 20 || !k.name.toLowerCase(Locale.ROOT).endsWith(".exe")) continue;
            File root = new File(into, folder.name.isEmpty() || folder.name.startsWith(".") ? "Game" : folder.name.replace('/', '_'));
            if (unpackExe(c, t.uri(k), k.name, root, GameImport::wanted) == 0) continue;
            if (Kirikiri.inside(root, 0)) unpackExe(c, t.uri(k), k.name, root, p -> !p.toLowerCase(Locale.ROOT).endsWith(".xp3") && Kirikiri.keeps(p));
            if (wolf(root, 0) || Kirikiri.inside(root, 0)) return root;
            org.wolfnative.sample.WolfImporter.delete(root);
        }
        if (depth < 2) for (Node k : kids) if (k.dir) { File root = boxes(c, t, k, depth + 1, into); if (root != null) return root; }
        return null;
    }

    private static void cleanUnpacked() {
        File dir;
        synchronized (GameImport.class) { dir = unpacked; unpacked = null; }
        if (dir != null) org.wolfnative.sample.WolfImporter.delete(dir);
    }

    /** An unpacked archive has a Data folder or Data.wolf, up to two folders down. */
    private static boolean wolf(File folder, int depth) {
        File[] list = folder.listFiles();
        if (list != null) for (File f : list) {
            if (f.getName().equalsIgnoreCase("Data.wolf") || f.isDirectory() && f.getName().equalsIgnoreCase("Data")) return true;
            if (depth < 2 && f.isDirectory() && wolf(f, depth + 1)) return true;
        }
        return false;
    }

    static boolean wanted(String path) {
        String p = path.toLowerCase(Locale.ROOT);
        if (ReleaseHistory.wanted(p.substring(p.lastIndexOf('/')+1))) return true;
        if (p.endsWith(".sav") && (p.startsWith("save/") || p.contains("/save/"))) return true;
        if (p.startsWith("data/") || p.contains("/data/") || p.equals("data.wolf") || p.endsWith("/data.wolf")) return true;
        if (p.endsWith(".wolfx")) p = p.substring(0, p.length() - 6);
        if (p.endsWith(".xp3")) return true; // Kirikiri; the rest of such a game comes in a second pass (startArchive)
        return p.endsWith(".ttf") || p.endsWith(".otf") || p.endsWith(".ttc");
    }

    /** Returns how many entries the archive has (0: not a zip). */
    private static int unzip(Context c, Uri uri, File root, java.util.function.Predicate<String> wanted, java.nio.charset.Charset names) throws Exception {
        ContentResolver cr = c.getContentResolver();
        long size = -1;
        try (Cursor q = cr.query(uri, new String[]{android.provider.OpenableColumns.SIZE}, null, null, null)) {
            if (q != null && q.moveToFirst() && !q.isNull(0)) size = q.getLong(0);
        } catch (Exception ignored) {}
        File games = gamesDir(c);
        games.mkdirs();
        if (size > 0 && games.getUsableSpace() < size) throw new UserError(c.getString(R.string.import_no_space, (int) (size >> 20)));
        InputStream raw = cr.openInputStream(uri);
        if (raw == null) throw new java.io.FileNotFoundException(uri.toString());
        final long[] read = {0};
        InputStream counted = new java.io.FilterInputStream(new java.io.BufferedInputStream(raw, 1 << 16)) {
            @Override public int read() throws java.io.IOException { int b = super.read(); if (b >= 0) read[0]++; return b; }
            @Override public int read(byte[] b, int o, int n) throws java.io.IOException { int r = super.read(b, o, n); if (r > 0) read[0] += r; return r; }
        };
        int entries = 0, lastPercent = -1, named = 0;
        byte[] buffer = new byte[1 << 16];
        post(c.getString(R.string.import_unzip, 0));
        try (java.util.zip.ZipInputStream z = new java.util.zip.ZipInputStream(counted, names)) {
            java.util.zip.ZipEntry e;
            while ((e = z.getNextEntry()) != null) {
                entries++;
                String name = e.getName().replace('\\', '/');
                if (!e.isDirectory() && wanted.test(name)) {
                    File out = org.wolfnative.sample.WolfImporter.resolve(root, name);
                    out.getParentFile().mkdirs();
                    try (OutputStream o = new FileOutputStream(out)) {
                        int r;
                        while ((r = z.read(buffer)) != -1) o.write(buffer, 0, r);
                    }
                } else if (!e.isDirectory()) named = nameOnly(root, name, named);
                if (size > 0) {
                    int percent = (int) Math.min(100, read[0] * 100 / size);
                    if (percent != lastPercent) { lastPercent = percent; post(c.getString(R.string.import_unzip, percent)); }
                }
            }
        }
        return entries;
    }

    // ---------------------------------------------------------------- folder sources

    static final class Node {
        final String id, name;
        final boolean dir;
        final long size;
        Node(String id, String name, boolean dir, long size) { this.id = id; this.name = name == null ? "" : name; this.dir = dir; this.size = size; }
    }

    /** A folder the import reads: the SAF tree the user picked, or (debug) a plain folder. */
    interface Tree {
        Node root() throws Exception;
        List<Node> children(Node dir) throws Exception;
        InputStream open(Node file) throws Exception;
        default Uri uri(Node file) { return Uri.fromFile(new File(file.id)); }
    }

    static final class SafTree implements Tree {
        final ContentResolver cr; final Uri tree;
        SafTree(ContentResolver cr, Uri tree) { this.cr = cr; this.tree = tree; }
        public Node root() {
            String id = DocumentsContract.getTreeDocumentId(tree);
            String name = id;
            try (Cursor q = cr.query(DocumentsContract.buildDocumentUriUsingTree(tree, id), new String[]{Document.COLUMN_DISPLAY_NAME}, null, null, null)) {
                if (q != null && q.moveToFirst()) name = q.getString(0);
            }
            return new Node(id, name, true, 0);
        }
        public List<Node> children(Node dir) throws java.io.IOException {
            List<Node> out = new ArrayList<>();
            Uri uri = DocumentsContract.buildChildDocumentsUriUsingTree(tree, dir.id);
            String[] cols = {Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME, Document.COLUMN_MIME_TYPE, Document.COLUMN_SIZE};
            try (Cursor c = cr.query(uri, cols, null, null, null)) {
                if (c == null) throw new java.io.IOException("No se pudo leer la carpeta " + dir.name);
                while (c.moveToNext())
                    out.add(new Node(c.getString(0), c.getString(1), Document.MIME_TYPE_DIR.equals(c.getString(2)), c.isNull(3) ? 0 : c.getLong(3)));
            }
            return out;
        }
        public Uri uri(Node file) { return DocumentsContract.buildDocumentUriUsingTree(tree, file.id); }
        public InputStream open(Node file) throws Exception {
            InputStream in = cr.openInputStream(DocumentsContract.buildDocumentUriUsingTree(tree, file.id));
            if (in == null) throw new java.io.FileNotFoundException(file.name);
            return in;
        }
    }

    static final class FileTree implements Tree {
        final File root;
        FileTree(File root) { this.root = root; }
        public Node root() { return new Node(root.getPath(), root.getName(), true, 0); }
        public List<Node> children(Node dir) {
            List<Node> out = new ArrayList<>();
            File[] list = new File(dir.id).listFiles();
            if (list != null) for (File f : list) out.add(new Node(f.getPath(), f.getName(), f.isDirectory(), f.length()));
            return out;
        }
        public InputStream open(Node file) throws Exception { return new java.io.FileInputStream(file.id); }
    }

    private static Node named(List<Node> list, String name, boolean dir) {
        for (Node n : list) if (n.name.equalsIgnoreCase(name) && n.dir == dir) return n;
        return null;
    }

    private static boolean archive(String name) { return name.toLowerCase(Locale.ROOT).endsWith(".wolf"); }

    /**
     * The game folder: the picked folder or one up to two levels below it (archives often unzip into an extra folder)
     * that holds Data/ or Data.wolf. A picked "Data" folder itself (with BasicData or archives) is accepted too.
     * Adds {game folder, its children} ({null, children, Data folder} for a picked Data folder) for every game found.
     */
    private static void locate(Tree t, Node folder, int depth, List<Object[]> out) throws Exception {
        List<Node> kids = t.children(folder);
        boolean loose = Kirikiri.game(t, kids);
        if (loose && Kirikiri.surely(t, kids)) { out.add(new Object[]{folder, kids}); return; }
        if (loose) { // some archive or program beside a folder of games, unless there are none below
            List<Object[]> below = new ArrayList<>();
            if (depth < 2) for (Node k : kids) if (k.dir) locate(t, k, depth + 1, below);
            for (java.util.Iterator<Object[]> i = below.iterator(); i.hasNext(); ) {
                @SuppressWarnings("unchecked") List<Node> its = (List<Node>) i.next()[1];
                if (Kirikiri.game(t, its) && !Kirikiri.surely(t, its)) i.remove();
            }
            if (below.isEmpty()) out.add(new Object[]{folder, kids}); else out.addAll(below);
            return;
        }
        if (named(kids, "Data", true) != null || named(kids, "Data.wolf", false) != null) { out.add(new Object[]{folder, kids}); return; }
        if (depth == 0 && "data".equalsIgnoreCase(folder.name)) {
            boolean looksLikeData = named(kids, "BasicData", true) != null;
            for (Node k : kids) if (!k.dir && archive(k.name)) looksLikeData = true;
            if (looksLikeData) { out.add(new Object[]{null, kids, folder}); return; }
        }
        // A game's own subfolders are not searched; a folder of games (a download list) lists every one.
        if (depth < 2) for (Node k : kids) if (k.dir) locate(t, k, depth + 1, out);
    }

    private static void collect(Tree t, Node dir, String prefix, List<Object[]> out) throws Exception {
        List<Node> kids = t.children(dir);
        // An unreadable folder is not an empty one: the game would be imported without its files and without a word.
        if (kids.isEmpty() && t instanceof FileTree && new File(dir.id).list() == null) throw new java.io.IOException("No se pudo leer la carpeta " + dir.name);
        for (Node n : kids) {
            if (n.dir) collect(t, n, prefix + n.name + "/", out);
            else out.add(new Object[]{n, prefix + n.name});
        }
    }

    /** Path and size of every file listed by {@link #collect}. */
    private static java.util.Map<String, Long> sizes(List<Object[]> files) {
        java.util.Map<String, Long> out = new java.util.HashMap<>();
        for (Object[] f : files) out.put((String) f[1], ((Node) f[0]).size);
        return out;
    }

    /** Names beside Data, for the games that ask for them (GameFolder); the files themselves are not copied. */
    private static void beside(Tree t, List<Node> nodes, String prefix, List<String> out) throws Exception {
        for (Node n : nodes) {
            if (out.size() >= org.wolfnative.sample.GameFolder.LIMIT) return;
            String path = prefix + n.name + (n.dir ? "/" : "");
            out.add(path);
            if (n.dir && !org.wolfnative.sample.GameFolder.kept(path)) beside(t, t.children(n), path, out);
        }
    }

    /**
     * An archive entry that is not unpacked (extras, the player): an empty file in its place, so that its name reaches
     * {@link #beside}. Returns how many were made.
     */
    static int nameOnly(File root, String path, int made) {
        if (made >= org.wolfnative.sample.GameFolder.LIMIT) return made;
        try {
            File out = org.wolfnative.sample.WolfImporter.resolve(root, path);
            out.getParentFile().mkdirs();
            return out.createNewFile() ? made + 1 : made;
        } catch (Exception unusableName) { return made; }
    }

    // ---------------------------------------------------------------- import

    private static void run(Context c, Uri tree) { run(c, new SafTree(c.getContentResolver(), tree)); }

    private static void run(Context c, Tree t) {
        try {
            post(c.getString(R.string.import_scan));
            Node picked = t.root();
            List<Object[]> games = new ArrayList<>(); // of t, which a game in one .exe changes
            locate(t, picked, 0, games);
            if (games.isEmpty()) {
                File into;
                synchronized (GameImport.class) {
                    if (unpacked == null) unpacked = new File(gamesDir(c), ".importing-zip-" + System.currentTimeMillis());
                    into = new File(unpacked, ".exe");
                }
                File root = boxes(c, t, picked, 0, into);
                if (root == null) throw new UserError(c.getString(R.string.import_no_game));
                link = false; // what it is unpacked into goes away: always copied
                t = new FileTree(root); picked = t.root();
                locate(t, picked, 0, games);
                if (games.isEmpty()) throw new UserError(c.getString(R.string.import_no_game));
            }
            if (games.size() == 1) {
                String name = importOne(c, t, picked, games.get(0));
                File game = lastImported;
                cleanUnpacked();
                finish(l -> l.done(game, name));
                return;
            }
            List<String> names = new ArrayList<>(), again = new ArrayList<>();
            List<Object[]> fresh = new ArrayList<>();
            java.util.Set<String> have = have(c);
            for (Object[] g : games) {
                String name = g[0] == null ? picked.name : ((Node) g[0]).name;
                names.add(name);
                if (have.contains(name.toLowerCase(Locale.ROOT)) || g[0] != null && have.contains(((Node) g[0]).id)) again.add(name); else fresh.add(g);
            }
            Tree all = t; Node top = picked;
            finish(l -> l.found(names, again, too -> startMany(c, all, top, too ? games : fresh)));
        } catch (Throwable e) {
            String message = e instanceof UserError ? e.getMessage() : e.getClass().getSimpleName() + ": " + e.getMessage();
            android.util.Log.e("Wolfrium", "Import", e);
            org.wolfnative.sample.ErrorLog.add("Importar", message, e instanceof UserError ? null : e);
            cleanUnpacked();
            finish(l -> l.failed(message));
        }
    }

    /** What is in the library: the names the games were imported with (in lower case) and, of the linked ones, their folder. */
    private static java.util.Set<String> have(Context c) {
        java.util.Set<String> out = new java.util.HashSet<>();
        File[] list = gamesDir(c).listFiles((d, n) -> !n.startsWith("."));
        if (list != null) for (File dir : list) try {
            JSONObject info = new JSONObject(new String(java.nio.file.Files.readAllBytes(new File(dir, "wolfrium.json").toPath()), java.nio.charset.StandardCharsets.UTF_8));
            out.add(info.optString("name", dir.getName()).toLowerCase(Locale.ROOT));
            if (!info.optString("source").isEmpty()) out.add(info.optString("source"));
        } catch (Exception notAGame) { /* a folder without its card */ }
        return out;
    }

    private static synchronized void startMany(Context c, Tree t, Node picked, List<Object[]> games) {
        if (running != null) return;
        running = new Thread(() -> {
            int ok = 0; List<String> failures = new ArrayList<>();
            for (int i = 0; i < games.size(); i++) {
                Object[] g = games.get(i);
                String name = g[0] == null ? picked.name : ((Node) g[0]).name;
                postGame(i + 1, games.size(), name);
                try { importOne(c, t, picked, g); ok++; }
                catch (Throwable e) {
                    android.util.Log.e("Wolfrium", "Import " + name, e);
                    org.wolfnative.sample.ErrorLog.add("Importar", name + "\n" + e, e instanceof UserError ? null : e);
                    failures.add(name + ": " + (e instanceof UserError ? e.getMessage() : e.getClass().getSimpleName() + ": " + e.getMessage()));
                }
            }
            int imported = ok;
            cleanUnpacked();
            finish(l -> l.doneMany(imported, failures));
        }, "wolfrium-import");
        running.start();
    }

    private static File lastImported;
    /** Saves that came with the last imported game. */
    static volatile int lastSaves;

    /**
     * The player's own saves, in the game's Save folder: Game.exe finds them there, so they come with the game (unlocked
     * galleries included). Returns how many. One that cannot be read is noted and does not stop the import.
     */
    private static int saves(Tree t, List<Node> kids, File work, String game) {
        Node folder = named(kids, "Save", true);
        if (folder == null) return 0;
        int done = 0, bad = 0; Throwable why = null;
        List<Node> list;
        try { list = t.children(folder); } catch (Exception unreadable) { list = new ArrayList<>(); bad++; why = unreadable; }
        for (Node n : list) {
            if (n.dir || !n.name.toLowerCase(Locale.ROOT).endsWith(".sav")) continue;
            try (InputStream in = t.open(n)) {
                org.wolfnative.sample.SafeFile.write(org.wolfnative.sample.WolfImporter.resolve(work, "saves/Save/" + n.name), save(in).toString().getBytes(java.nio.charset.StandardCharsets.UTF_8));
                done++;
            } catch (Exception | OutOfMemoryError unreadable) { bad++; why = unreadable; }
        }
        if (bad > 0) org.wolfnative.sample.ErrorLog.add("Importar partida", game + " \u00b7 " + bad + " sin leer, " + done + " importadas\n" + why, null);
        return done;
    }

    /** A save as Wolfrium keeps it: its own as it is, one of the PC player converted. */
    static JSONObject save(InputStream in) throws Exception {
        java.io.ByteArrayOutputStream all = new java.io.ByteArrayOutputStream();
        byte[] b = new byte[65536];
        for (int n; (n = in.read(b)) > 0; ) { all.write(b, 0, n); if (all.size() > 16 * 1024 * 1024) throw new java.io.IOException("too large"); }
        try {
            JSONObject own = new JSONObject(new String(all.toByteArray(), java.nio.charset.StandardCharsets.UTF_8));
            if (own.has("numbers") && own.has("strings")) return own;
        } catch (org.json.JSONException notOwn) { /* the PC player's */ }
        return org.wolfnative.sample.PcSave.read(all.toByteArray());
    }

    /** Copies and converts one game found in the picked folder; returns its name ({@link #lastImported} is its folder). */
    private static String importOne(Context c, Tree t, Node picked, Object[] found) throws Exception {
        File work = null;
        try {
            Node gameFolder = (Node) found[0];
            @SuppressWarnings("unchecked") List<Node> kids = (List<Node>) found[1];
            if (gameFolder != null && Kirikiri.game(t, kids)) return importKirikiri(c, t, gameFolder, kids);
            List<Object[]> files = new ArrayList<>(); // {Node, path inside the game copy}
            String name;
            if (gameFolder == null) { // the Data folder itself was picked
                collect(t, (Node) found[2], "Data/", files);
                name = picked.name;
            } else {
                Node data = named(kids, "Data", true), single = named(kids, "Data.wolf", false);
                if (data != null) collect(t, data, "Data/", files);
                if (single != null) files.add(new Object[]{single, "Data.wolf"});
                for (Node k : kids) {
                    String n = k.name.toLowerCase(Locale.ROOT);
                    if (n.endsWith(".wolfx")) n = n.substring(0, n.length() - 6); // WOLF Pro encrypted fonts
                    if (!k.dir && (n.endsWith(".ttf") || n.endsWith(".otf") || n.endsWith(".ttc"))) files.add(new Object[]{k, "root/" + k.name});
                }
                name = gameFolder.name;
            }
            Node dataFolder = gameFolder == null ? (Node) found[2] : named(kids, "Data", true);
            List<Object[]> listed = new ArrayList<>();
            for (Object[] f : files) if (((String) f[1]).startsWith("Data/")) listed.add(f);
            java.util.Map<String, Long> before = sizes(listed);
            File source = null;
            long inPlacePacked = 0; // archives extracted from the original folder
            if (link) {
                // In place: copy only the small files every screen reads (BasicData) and the fonts; the archives are
                // extracted straight from the original folder below.
                source = gameFolder == null ? new File(((Node) found[2]).id).getParentFile() : new File(gameFolder.id);
                List<Object[]> kept = new ArrayList<>();
                for (Object[] f : files) {
                    String path = ((String) f[1]).toLowerCase(Locale.ROOT);
                    if (path.startsWith("root/") || path.startsWith("data/basicdata/") && !archive(path)) kept.add(f);
                    else if (archive(path)) inPlacePacked += ((Node) f[0]).size;
                }
                files = kept;
            }
            long total = 0, packed = 0;
            for (Object[] f : files) { Node n = (Node) f[0]; total += n.size; if (archive(n.name)) packed += n.size; }
            File games = gamesDir(c);
            games.mkdirs();
            // The copy plus the extracted archives (their contents are at least as large as the archives).
            long needed = total + packed + inPlacePacked;
            if (games.getUsableSpace() < needed) throw new UserError(c.getString(R.string.import_no_space, (int) (needed >> 20)));
            work = new File(games, ".importing-" + System.currentTimeMillis());
            new File(work, "root").mkdirs();
            copy(c, t, files, work, total);
            int player = 0;
            Node playerNode = null;
            if (gameFolder != null) for (Node node : kids) {
                if (node.dir || !node.name.toLowerCase(Locale.ROOT).endsWith(".exe") ||
                        node.name.equalsIgnoreCase("Config.exe")) continue;
                try (InputStream in = t.open(node)) {
                    player = org.wolfnative.sample.PlayerVersion.read(in);
                    if (player != 0) { playerNode = node; break; }
                } catch (Exception ignored) { /* Optional metadata. */ }
            }
            long t0 = android.os.SystemClock.elapsedRealtime();
            org.wolfnative.sample.WolfImporter.Progress progress = s ->
                post(s.equals("convert") ? c.getString(R.string.import_convert) : c.getString(R.string.import_extract, s));
            JSONObject config = source == null ? org.wolfnative.sample.WolfImporter.prepare(work, progress, player)
                : org.wolfnative.sample.WolfImporter.prepareLinked(work, source, progress, player);
            // Imported while it was still being copied to the phone: what came after the list was made would be missing for good.
            List<Object[]> now = new ArrayList<>();
            if (dataFolder != null) collect(t, dataFolder, "Data/", now);
            if (!before.equals(sizes(now))) throw new UserError(c.getString(R.string.import_changed));
            android.util.Log.i("Wolfrium", "Import " + name + ": " + (total >> 20) + " MB copied, prepared in " + (android.os.SystemClock.elapsedRealtime() - t0) + " ms");
            JSONObject info = new JSONObject().put("name", name).put("imported", System.currentTimeMillis()).put("title", config.optString("title"))
                .put("converter", org.wolfnative.sample.WolfImporter.CONVERTER_VERSION)
                .put("formatFamily", config.optString("formatFamily")).put("screenWidth", config.optInt("screenWidth")).put("screenHeight", config.optInt("screenHeight"));
            if (source != null) info.put("source", source.getPath());
            else if (gameFolder != null) try {
                List<String> names = new ArrayList<>();
                beside(t, kids, "", names);
                org.wolfnative.sample.GameFolder.write(work, names);
            } catch (Exception e) { android.util.Log.w("Wolfrium", "Names beside Data", e); }
            String suffix=org.wolfnative.sample.WolfImporter.titleSuffix(work);
            info.put("titleSuffix",suffix);
            String date=ReleaseHistory.date(suffix);
            if (gameFolder != null) {
                for (Node node : kids) {
                    if (node.dir || node.size>262144 || !ReleaseHistory.wanted(node.name)) continue;
                    boolean readme=ReleaseHistory.isReadme(node.name);
                    if (readme!=date.isEmpty()) continue;
                    try (InputStream in=t.open(node)) {
                        String release=readme ? ReleaseHistory.readme(in,node.name,config.optString("title"))
                                              : ReleaseHistory.read(in,date);
                        if (!release.isEmpty()) { info.put("historyVersion",release); break; }
                    } catch (Exception ignored) { /* optional release notes */ }
                }
                for (Node node : kids) {
                    if (node.dir || !node.name.toLowerCase(Locale.ROOT).endsWith(".exe") ||
                            node.name.equalsIgnoreCase("Config.exe")) continue;
                    try (InputStream in = t.open(node)) {
                        if (org.wolfnative.sample.PlayerVersion.opensAddresses(in)) info.put("opensAddresses", true);
                    } catch (Exception ignored) { /* Optional metadata. */ }
                    int version = node == playerNode ? player : 0;
                    if (version != 0) info.put("playerVersion", version);
                    // The program's own icon (not WOLF's default wolf) becomes the game's picture in the library.
                    if (!info.has("cover")) icon(t, node, work, info);
                    if (version != 0) break;
                }
            }
            int saves = gameFolder == null ? 0 : saves(t, kids, work, name);
            java.nio.file.Files.write(new File(work, "wolfrium.json").toPath(), info.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8));
            File target = org.wolfnative.sample.WolfImporter.newGameDir(games, name);
            if (!work.renameTo(target)) throw new java.io.IOException("No se pudo mover el juego importado");
            lastImported = target;
            lastSaves = saves;
            return name;
        } catch (Throwable e) {
            if (work != null) org.wolfnative.sample.WolfImporter.delete(work);
            throw e;
        }
    }

    /** Copies {Node, path inside the game copy} files into work. */
    private static void copy(Context c, Tree t, List<Object[]> files, File work, long total) throws Exception {
        long copied = 0; int lastMb = -1, totalMb = (int) (total >> 20);
        byte[] buffer = new byte[1 << 16];
        for (Object[] f : files) {
            Node n = (Node) f[0];
            File out = org.wolfnative.sample.WolfImporter.resolve(work, (String) f[1]);
            out.getParentFile().mkdirs();
            try (InputStream in = t.open(n); OutputStream o = new FileOutputStream(out)) {
                int r;
                while ((r = in.read(buffer)) != -1) {
                    o.write(buffer, 0, r);
                    copied += r;
                    int mb = (int) (copied >> 20);
                    if (mb != lastMb) { lastMb = mb; post(c.getString(R.string.import_copy, mb, totalMb)); }
                }
            }
            if (n.size > 0 && out.length() != n.size)
                throw new java.io.IOException("Copia incompleta de " + n.name + " (" + out.length() + "/" + n.size + " bytes)");
        }
    }

    /** The program's own icon becomes the game's picture in the library; without one the fox stays. */
    private static void icon(Tree t, Node exe, File work, JSONObject info) {
        try (InputStream in = t.open(exe)) { icon(in, work, info); } catch (Exception ignored) { }
    }
    static void icon(InputStream in, File work, JSONObject info) {
        try {
            byte[] ico = org.wolfnative.sample.GameIcon.custom(in);
            android.graphics.Bitmap bm = ico == null ? null : android.graphics.BitmapFactory.decodeByteArray(ico, 0, ico.length);
            if (bm != null) {
                // Pixel art at 32 px: enlarged by a whole factor without smoothing, so it stays sharp.
                int k = Math.max(1, 256 / Math.max(bm.getWidth(), bm.getHeight()));
                if (k > 1) bm = android.graphics.Bitmap.createScaledBitmap(bm, bm.getWidth() * k, bm.getHeight() * k, false);
                try (java.io.OutputStream out = new java.io.FileOutputStream(new File(work, "icon.png"))) {
                    bm.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, out);
                }
                info.put("cover", "icon.png").put("coverIsIcon", true);
            }
        } catch (Exception ignored) { }
    }

    /**
     * A Kirikiri game: its files as they are (or, linked, read where they are) and the saves in its "savedata" folder. The
     * .xp3 stay encrypted, since these games check their own signature: only the rule that reads them is found and kept.
     */
    private static String importKirikiri(Context c, Tree t, Node folder, List<Node> kids) throws Exception {
        if (!Kirikiri.supported()) throw new UserError(org.wolfnative.sample.AppLanguage.tr("Los juegos de Kirikiri necesitan Android 10 o posterior y un móvil de 64 bits.", "Kirikiri games need Android 10 or later and a 64-bit phone."));
        File games = gamesDir(c), source = link ? new File(folder.id) : null;
        List<Object[]> files = new ArrayList<>();
        for (Node k : kids) {
            if (k.dir && k.name.equalsIgnoreCase("savedata")) collect(t, k, "saves/", files);
            else if (source != null) continue;
            else if (k.dir) collect(t, k, "game/" + k.name + "/", files);
            else files.add(new Object[]{k, "game/" + k.name});
        }
        files.removeIf(f -> !Kirikiri.keeps((String) f[1]));
        long total = 0;
        for (Object[] f : files) total += ((Node) f[0]).size;
        games.mkdirs();
        if (games.getUsableSpace() < total) throw new UserError(c.getString(R.string.import_no_space, (int) (total >> 20)));
        File work = new File(games, ".importing-" + System.currentTimeMillis());
        try {
            work.mkdirs();
            copy(c, t, files, work, total);
            File game = source != null ? source : new File(work, "game");
            org.wolfrium.kirikiri.ReglaXp3.Resultado rule = org.wolfrium.kirikiri.ReglaXp3.detecta(game);
            if (!rule.conocida || !org.wolfrium.kirikiri.JuegoActivity.arranca(game))
                throw new UserError(org.wolfnative.sample.AppLanguage.tr("Wolfrium todavía no sabe leer los archivos de este juego de Kirikiri.", "Wolfrium cannot read this Kirikiri game's files yet."));
            JSONObject info = new JSONObject().put("name", folder.name).put("imported", System.currentTimeMillis()).put("engine", "kirikiri")
                .put("xp3", rule.opcion() == null ? "" : rule.opcion()).put("titleSuffix", "");
            if (source != null) info.put("source", source.getPath());
            String exe = org.wolfrium.kirikiri.JuegoActivity.exe(game);
            String engine = exe == null ? null : org.wolfrium.kirikiri.ReglaXp3.version(new File(game, exe));
            info.put("kirikiri", engine == null ? "" : engine);
            for (Node k : kids) if (!k.dir && k.name.equals(exe)) icon(t, k, work, info);
            java.nio.file.Files.write(new File(work, "wolfrium.json").toPath(), info.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8));
            File target = org.wolfnative.sample.WolfImporter.newGameDir(games, folder.name);
            if (!work.renameTo(target)) throw new java.io.IOException("No se pudo mover el juego importado");
            lastImported = target;
            lastSaves = 0;
            return folder.name;
        } catch (Throwable e) {
            org.wolfnative.sample.WolfImporter.delete(work);
            throw e;
        }
    }

    /** "Import again": what the import finds in the game's files, with what this version knows. Saves, name and the player's own picture stay. */
    static void again(File dir, JSONObject info) throws Exception {
        File game = Kirikiri.files(dir, info);
        org.wolfrium.kirikiri.ReglaXp3.Resultado rule = org.wolfrium.kirikiri.ReglaXp3.detecta(game);
        if (!rule.conocida) throw new java.io.IOException(org.wolfnative.sample.AppLanguage.tr("Wolfrium todavía no sabe leer los archivos de este juego de Kirikiri.", "Wolfrium cannot read this Kirikiri game's files yet."));
        info.put("xp3", rule.opcion() == null ? "" : rule.opcion());
        info.remove("kirikiri");
        Kirikiri.label(dir, info);
        String exe = org.wolfrium.kirikiri.JuegoActivity.exe(game), cover = info.optString("cover");
        if (exe != null && (cover.isEmpty() || cover.equals("icon.png"))) try (InputStream in = new java.io.FileInputStream(new File(game, exe))) { icon(in, dir, info); }
    }

    static final class UserError extends Exception { UserError(String m) { super(m); } }
}
