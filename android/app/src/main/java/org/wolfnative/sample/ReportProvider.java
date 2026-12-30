package org.wolfnative.sample;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.provider.OpenableColumns;
import java.io.File;
import java.io.FileNotFoundException;

/** Lets the app the player picks read the error report, and nothing else: only files of cache/report, only to read. */
public final class ReportProvider extends ContentProvider {
    static File folder(android.content.Context c) { return new File(c.getCacheDir(), "report"); }
    static Uri uri(android.content.Context c, String name) { return Uri.parse("content://" + c.getPackageName() + ".report/" + name); }

    private File file(Uri uri) throws FileNotFoundException {
        String name = uri.getPathSegments().size() == 1 ? uri.getLastPathSegment() : "";
        File f = new File(folder(getContext()), name);
        if (!name.matches("[A-Za-z0-9_-]+\\.txt") || !f.isFile()) throw new FileNotFoundException(uri.toString());
        return f;
    }
    @Override public boolean onCreate() { return true; }
    @Override public String getType(Uri uri) { return "text/plain"; }
    @Override public ParcelFileDescriptor openFile(Uri uri, String mode) throws FileNotFoundException {
        if (!"r".equals(mode)) throw new FileNotFoundException(mode);
        return ParcelFileDescriptor.open(file(uri), ParcelFileDescriptor.MODE_READ_ONLY);
    }
    @Override public Cursor query(Uri uri, String[] columns, String where, String[] args, String order) {
        try {
            File f = file(uri);
            String[] all = columns == null ? new String[]{OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE} : columns;
            Object[] row = new Object[all.length];
            for (int i = 0; i < all.length; i++) row[i] = OpenableColumns.DISPLAY_NAME.equals(all[i]) ? f.getName() : OpenableColumns.SIZE.equals(all[i]) ? (Object) f.length() : null;
            MatrixCursor c = new MatrixCursor(all, 1);
            c.addRow(row);
            return c;
        } catch (FileNotFoundException e) { return null; }
    }
    @Override public Uri insert(Uri uri, ContentValues values) { return null; }
    @Override public int update(Uri uri, ContentValues values, String where, String[] args) { return 0; }
    @Override public int delete(Uri uri, String where, String[] args) { return 0; }
}
