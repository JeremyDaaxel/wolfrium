package org.wolfnative.sample;

import android.media.MediaCodec;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;

/**
 * Effects that SoundPool cannot play as asked: a volume above 100 (the mixer of 2.25 and later multiplies the samples and
 * cuts them at the limit) or a frequency outside 50-200 %. They play from a WAV made once with the samples
 * already multiplied and the sample rate changed.
 */
final class LoudSound {
    /** Longer sounds are played as they are. */
    private static final int MAX_BYTES = 12 << 20;
    int rate, channels;
    short[] samples;

    /** The file to play and the frequency left for SoundPool (.5 to 2). */
    static float restOfPitch(float pitch) { return Math.max(.5f, Math.min(2, pitch)); }
    static boolean needed(float gain, float pitch) { return gain > 1.0001f || pitch < .5f || pitch > 2; }

    static File variant(File source, File folder, float gain, float pitch) throws IOException {
        float rest = restOfPitch(pitch); int percent = Math.round(gain * 100), speed = Math.round(pitch / rest * 1000);
        String key = Integer.toHexString((source.getPath() + '|' + source.length() + '|' + source.lastModified()).hashCode());
        File out = new File(folder, "se-" + key + "-" + Math.max(100, percent) + "-" + speed + ".wav");
        if (out.length() > 44) return out;
        LoudSound s = read(source);
        folder.mkdirs();
        File part = new File(folder, out.getName() + ".part");
        s.write(part, Math.max(1, gain), pitch / rest);
        if (!part.renameTo(out)) throw new IOException("rename " + out);
        return out;
    }

    static LoudSound read(File source) throws IOException {
        LoudSound s = new LoudSound();
        if (source.length() > MAX_BYTES) throw new IOException("too long");
        if (!s.wav(Files.readAllBytes(source.toPath()))) s.decode(source);
        return s;
    }

    /** Plain PCM of 8 or 16 bits. */
    boolean wav(byte[] raw) {
        ByteBuffer b = ByteBuffer.wrap(raw).order(ByteOrder.LITTLE_ENDIAN);
        if (raw.length < 44 || b.getInt(0) != 0x46464952 || b.getInt(8) != 0x45564157) return false;
        int at = 12, bits = 0;
        while (at + 8 <= raw.length) {
            int id = b.getInt(at), size = b.getInt(at + 4), body = at + 8;
            if (size < 0) return false;
            if (id == 0x20746d66 && body + 16 <= raw.length) {
                if (b.getShort(body) != 1) return false;
                channels = b.getShort(body + 2); rate = b.getInt(body + 4); bits = b.getShort(body + 14);
            } else if (id == 0x61746164) {
                if (channels < 1 || rate < 1 || bits != 8 && bits != 16) return false;
                size = Math.min(size, raw.length - body); samples = new short[size / (bits / 8)];
                for (int i = 0; i < samples.length; i++) samples[i] = bits == 16 ? b.getShort(body + 2 * i) : (short) (((raw[body + i] & 255) - 128) << 8);
                return true;
            }
            at = body + size + (size & 1);
            if (at < body) return false;
        }
        return false;
    }

    private void decode(File source) throws IOException {
        MediaExtractor from = new MediaExtractor(); MediaCodec codec = null;
        try {
            from.setDataSource(source.getAbsolutePath());
            MediaFormat format = null;
            for (int i = 0; i < from.getTrackCount() && format == null; i++) {
                MediaFormat f = from.getTrackFormat(i);
                if (String.valueOf(f.getString(MediaFormat.KEY_MIME)).startsWith("audio/")) { from.selectTrack(i); format = f; }
            }
            if (format == null) throw new IOException("no audio track");
            codec = MediaCodec.createDecoderByType(format.getString(MediaFormat.KEY_MIME));
            codec.configure(format, null, null, 0); codec.start();
            rate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE); channels = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT);
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            MediaCodec.BufferInfo info = new MediaCodec.BufferInfo(); boolean fed = false, done = false; int idle = 0;
            while (!done) {
                if (!fed) {
                    int in = codec.dequeueInputBuffer(5000);
                    if (in >= 0) {
                        int n = from.readSampleData(codec.getInputBuffer(in), 0);
                        if (n < 0) { codec.queueInputBuffer(in, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM); fed = true; }
                        else { codec.queueInputBuffer(in, 0, n, from.getSampleTime(), 0); from.advance(); }
                    }
                }
                int o = codec.dequeueOutputBuffer(info, 5000);
                if (o >= 0) {
                    idle = 0; byte[] b = new byte[info.size]; ByteBuffer from2 = codec.getOutputBuffer(o);
                    from2.position(info.offset); from2.get(b); out.write(b, 0, b.length); codec.releaseOutputBuffer(o, false);
                    if (out.size() > MAX_BYTES) throw new IOException("too long");
                    done = (info.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0;
                } else if (o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    MediaFormat f = codec.getOutputFormat();
                    rate = f.getInteger(MediaFormat.KEY_SAMPLE_RATE); channels = f.getInteger(MediaFormat.KEY_CHANNEL_COUNT);
                } else if (++idle > 400) throw new IOException("decoder stopped");
            }
            samples = new short[out.size() / 2];
            ByteBuffer.wrap(out.toByteArray()).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer().get(samples);
        } catch (RuntimeException e) { throw new IOException(e); }
        finally { if (codec != null) codec.release(); from.release(); }
    }

    void write(File out, float gain, float speed) throws IOException {
        int size = samples.length * 2, hz = Math.max(100, Math.round(rate * speed));
        ByteBuffer b = ByteBuffer.allocate(44 + size).order(ByteOrder.LITTLE_ENDIAN);
        b.putInt(0x46464952).putInt(36 + size).putInt(0x45564157).putInt(0x20746d66).putInt(16).putShort((short) 1).putShort((short) channels)
            .putInt(hz).putInt(hz * channels * 2).putShort((short) (channels * 2)).putShort((short) 16).putInt(0x61746164).putInt(size);
        for (short s : samples) b.putShort((short) Math.max(-32768, Math.min(32767, Math.round(s * gain))));
        try (FileOutputStream f = new FileOutputStream(out)) { f.write(b.array()); }
    }
}
