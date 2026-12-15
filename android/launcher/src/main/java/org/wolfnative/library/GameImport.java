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
        void done(File game, String name);
        void failed(String message);
    }

    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static Thread running;
    private static Listener listener;
    private static String lastProgress;
    private static Runnable pendingResult;

    static synchronized boolean busy() { return running != null; }

    /** Attaches (or detaches with null) the screen that shows progress; a finished result is delivered once. */
    static synchronized void attach(Listener l) {
        listener = l;
        if (l == null) return;
        if (pendingResult != null) { Runnable r = pendingResult; pendingResult = null; MAIN.post(r); }
        else if (running != null && lastProgress != null) l.progress(lastProgress);
    }

    static File gamesDir(Context c) { return new File(c.getFilesDir(), "games"); }

    /** Removes copies left by an import that was interrupted (process killed). */
    static synchronized void cleanInterrupted(Context c) {
        if (running != null) return;
        File[] list = gamesDir(c).listFiles((d, n) -> n.startsWith(".importing"));
        if (list != null) for (File f : list) org.wolfnative.sample.WolfImporter.delete(f);
    }

    static synchronized void start(Context context, Uri tree, Listener l) {
        if (running != null) return;
        Context app = context.getApplicationContext();
        listener = l;
        running = new Thread(() -> run(app, tree), "wolfrium-import");
        running.start();
    }

    private static void post(String progress) {
        synchronized (GameImport.class) { lastProgress = progress; }
        MAIN.post(() -> { Listener l; synchronized (GameImport.class) { l = listener; } if (l != null) l.progress(progress); });
    }

    /** Delivers the result to the attached screen, or keeps it until one attaches. */
    private static void finish(java.util.function.Consumer<Listener> result) {
        synchronized (GameImport.class) { running = null; lastProgress = null; }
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
     * Returns {game folder, its children} ({null, children, Data folder} for a picked Data folder) or null.
     */
    private static Object[] locate(Tree t, Node folder, int depth) throws Exception {
        List<Node> kids = t.children(folder);
        if (named(kids, "Data", true) != null || named(kids, "Data.wolf", false) != null) return new Object[]{folder, kids};
        if (depth == 0 && "data".equalsIgnoreCase(folder.name)) {
            boolean looksLikeData = named(kids, "BasicData", true) != null;
            for (Node k : kids) if (!k.dir && archive(k.name)) looksLikeData = true;
            if (looksLikeData) return new Object[]{null, kids, folder};
        }
        if (depth < 2) for (Node k : kids) if (k.dir) { Object[] r = locate(t, k, depth + 1); if (r != null) return r; }
        return null;
    }

    private static void collect(Tree t, Node dir, String prefix, List<Object[]> out) throws Exception {
        for (Node n : t.children(dir)) {
            if (n.dir) collect(t, n, prefix + n.name + "/", out);
            else out.add(new Object[]{n, prefix + n.name});
        }
    }

    // ---------------------------------------------------------------- import

    private static void run(Context c, Uri tree) { run(c, new SafTree(c.getContentResolver(), tree)); }

    private static void run(Context c, Tree t) {
        File work = null;
        try {
            post(c.getString(R.string.import_scan));
            Node picked = t.root();
            Object[] found = locate(t, picked, 0);
            if (found == null) throw new UserError(c.getString(R.string.import_no_game));
            Node gameFolder = (Node) found[0];
            @SuppressWarnings("unchecked") List<Node> kids = (List<Node>) found[1];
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
                    if (!k.dir && (n.endsWith(".ttf") || n.endsWith(".otf") || n.endsWith(".ttc"))) files.add(new Object[]{k, "root/" + k.name});
                }
                name = gameFolder.name;
            }
            long total = 0, packed = 0;
            for (Object[] f : files) { Node n = (Node) f[0]; total += n.size; if (archive(n.name)) packed += n.size; }
            File games = gamesDir(c);
            games.mkdirs();
            // The copy plus the extracted archives (their contents are at least as large as the archives).
            long needed = total + packed;
            if (games.getUsableSpace() < needed) throw new UserError(c.getString(R.string.import_no_space, (int) (needed >> 20)));
            work = new File(games, ".importing-" + System.currentTimeMillis());
            new File(work, "root").mkdirs();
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
            long t0 = android.os.SystemClock.elapsedRealtime();
            JSONObject config = org.wolfnative.sample.WolfImporter.prepare(work, step -> post(
                step.equals("convert") ? c.getString(R.string.import_convert) : c.getString(R.string.import_extract, step)));
            android.util.Log.i("Wolfrium", "Import " + name + ": " + (total >> 20) + " MB copied, prepared in " + (android.os.SystemClock.elapsedRealtime() - t0) + " ms");
            JSONObject info = new JSONObject().put("name", name).put("imported", System.currentTimeMillis()).put("title", config.optString("title"))
                .put("converter", org.wolfnative.sample.WolfImporter.CONVERTER_VERSION)
                .put("formatFamily", config.optString("formatFamily")).put("screenWidth", config.optInt("screenWidth")).put("screenHeight", config.optInt("screenHeight"));
            if (gameFolder != null) {
                for (Node node : kids) {
                    if (node.dir || !node.name.toLowerCase(Locale.ROOT).endsWith(".exe") ||
                            node.name.equalsIgnoreCase("Config.exe")) continue;
                    try (InputStream in = t.open(node)) {
                        if (org.wolfnative.sample.PlayerVersion.opensAddresses(in)) info.put("opensAddresses", true);
                    } catch (Exception ignored) { /* Optional metadata. */ }
                    try (InputStream in = t.open(node)) {
                        int version = org.wolfnative.sample.PlayerVersion.read(in);
                        if (version != 0) { info.put("playerVersion", version); break; }
                    } catch (Exception ignored) { /* Optional metadata. A Data-only import is valid too. */ }
                }
            }
            java.nio.file.Files.write(new File(work, "wolfrium.json").toPath(), info.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8));
            File target = org.wolfnative.sample.WolfImporter.newGameDir(games, name);
            if (!work.renameTo(target)) throw new java.io.IOException("No se pudo mover el juego importado");
            File game = target;
            finish(l -> l.done(game, name));
        } catch (Throwable e) {
            if (work != null) org.wolfnative.sample.WolfImporter.delete(work);
            String message = e instanceof UserError ? e.getMessage() : e.getClass().getSimpleName() + ": " + e.getMessage();
            android.util.Log.e("Wolfrium", "Import", e);
            finish(l -> l.failed(message));
        }
    }

    static final class UserError extends Exception { UserError(String m) { super(m); } }
}
