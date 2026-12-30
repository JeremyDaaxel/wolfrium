package org.wolfnative.library;

import android.content.Context;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import net.sf.sevenzipjbinding.ExtractAskMode;
import net.sf.sevenzipjbinding.ExtractOperationResult;
import net.sf.sevenzipjbinding.IArchiveExtractCallback;
import net.sf.sevenzipjbinding.IInArchive;
import net.sf.sevenzipjbinding.IInStream;
import net.sf.sevenzipjbinding.ISeekableStream;
import net.sf.sevenzipjbinding.ISequentialOutStream;
import net.sf.sevenzipjbinding.PropID;
import net.sf.sevenzipjbinding.SevenZip;
import net.sf.sevenzipjbinding.SevenZipException;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.util.ArrayList;
import java.util.List;
import java.util.function.IntConsumer;
import java.util.function.Predicate;

/** .rar (RAR4 and RAR5), .7z and the other formats 7-Zip reads, unpacked straight from the picked file (no copy). */
final class SevenZipUnpack {
    private SevenZipUnpack() { }

    /** A seekable read-only view of the picked file's descriptor. */
    private static final class ChannelIn implements IInStream {
        final FileChannel ch; final long start;
        /** start: where the archive begins in the file (after the program that opens it by itself). */
        ChannelIn(FileChannel ch, long start) throws IOException { this.ch = ch; this.start = start; ch.position(start); }
        @Override public long seek(long offset, int origin) throws SevenZipException {
            try {
                long base = origin == ISeekableStream.SEEK_CUR ? ch.position() : origin == ISeekableStream.SEEK_END ? ch.size() : start;
                ch.position(Math.max(start, base + offset));
                return ch.position() - start;
            } catch (IOException e) { throw new SevenZipException("seek", e); }
        }
        @Override public int read(byte[] data) throws SevenZipException {
            try {
                int r = ch.read(ByteBuffer.wrap(data));
                return Math.max(r, 0);
            } catch (IOException e) { throw new SevenZipException("read", e); }
        }
        @Override public void close() throws IOException { ch.close(); }
    }

    /**
     * Unpacks the entries {@code wanted} accepts into {@code root}; returns how many entries the archive has.
     * Throws SevenZipException when the file is not an archive 7-Zip reads (or is damaged or encrypted).
     */
    static int unpack(Context c, Uri uri, File root, Predicate<String> wanted, IntConsumer percent) throws Exception { return unpack(c, uri, 0, root, wanted, percent); }
    static int unpack(Context c, Uri uri, long start, File root, Predicate<String> wanted, IntConsumer percent) throws Exception {
        try (ParcelFileDescriptor pfd = c.getContentResolver().openFileDescriptor(uri, "r");
             FileInputStream fin = new FileInputStream(pfd.getFileDescriptor());
             ChannelIn in = new ChannelIn(fin.getChannel(), start);
             IInArchive arc = SevenZip.openInArchive(null, in)) {
            int n = arc.getNumberOfItems();
            List<Integer> picked = new ArrayList<>();
            List<File> targets = new ArrayList<>();
            File[] byIndex = new File[n];
            int named = 0;
            for (int i = 0; i < n; i++) {
                if (Boolean.TRUE.equals(arc.getProperty(i, PropID.IS_FOLDER))) continue;
                Object p = arc.getProperty(i, PropID.PATH);
                String path = p == null ? "" : p.toString().replace('\\', '/');
                if (!wanted.test(path)) { named = GameImport.nameOnly(root, path, named); continue; }
                byIndex[i] = org.wolfnative.sample.WolfImporter.resolve(root, path);
                picked.add(i);
            }
            int[] indices = new int[picked.size()];
            for (int i = 0; i < indices.length; i++) indices[i] = picked.get(i);
            if (indices.length == 0) return n;
            final long[] total = {1};
            final int[] last = {-1};
            final OutputStream[] open = {null};
            final IOException[] failed = {null};
            arc.extract(indices, false, new IArchiveExtractCallback() {
                @Override public void setTotal(long t) { total[0] = Math.max(1, t); }
                @Override public void setCompleted(long done) {
                    int p = (int) Math.min(100, done * 100 / total[0]);
                    if (p != last[0]) { last[0] = p; percent.accept(p); }
                }
                @Override public ISequentialOutStream getStream(int index, ExtractAskMode mode) throws SevenZipException {
                    if (mode != ExtractAskMode.EXTRACT || index < 0 || index >= n || byIndex[index] == null) return null;
                    try {
                        File f = byIndex[index];
                        f.getParentFile().mkdirs();
                        OutputStream o = new java.io.BufferedOutputStream(new FileOutputStream(f), 1 << 16);
                        open[0] = o;
                        return data -> {
                            try { o.write(data); return data.length; }
                            catch (IOException e) { failed[0] = e; throw new SevenZipException("write", e); }
                        };
                    } catch (IOException e) { failed[0] = e; throw new SevenZipException("open", e); }
                }
                @Override public void prepareOperation(ExtractAskMode mode) { }
                @Override public void setOperationResult(ExtractOperationResult result) throws SevenZipException {
                    OutputStream o = open[0]; open[0] = null;
                    if (o != null) try { o.close(); } catch (IOException e) { failed[0] = e; }
                    if (result != ExtractOperationResult.OK) throw new SevenZipException("Extraction: " + result);
                }
            });
            if (failed[0] != null) throw failed[0];
            return n;
        }
    }
}
