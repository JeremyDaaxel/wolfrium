/* Videos shown as pictures: opens a file with FFmpeg and hands over its frames as RGBA and its sound as a WAV file.
 * Plain C without Android, so that the same code runs in the tests on a PC; movie_jni.c is the Java side. */
#define _FILE_OFFSET_BITS 64
#include "movie.h"
#include <libavcodec/avcodec.h>
#include <libavformat/avformat.h>
#include <libavutil/channel_layout.h>
#include <libavutil/imgutils.h>
#include <libavutil/pixdesc.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>

struct Movie {
    AVFormatContext *file; AVCodecContext *codec; AVPacket *packet; AVFrame *frame;
    int stream, draining, held; int64_t start; double step; double last;
};

#ifdef _WIN32
#define seekTo _fseeki64
#define tellAt _ftelli64
#else
#define seekTo fseeko
#define tellAt ftello
#endif
/* FFmpeg is built without its own file access. */
static int readFile(void *f, uint8_t *to, int n) { size_t r = fread(to, 1, n, f); return r ? (int) r : AVERROR_EOF; }
static int64_t seekFile(void *f, int64_t at, int from) {
    if (from & AVSEEK_SIZE) {
        int64_t now = tellAt(f), size;
        seekTo(f, 0, SEEK_END); size = tellAt(f); seekTo(f, now, SEEK_SET);
        return size;
    }
    return seekTo(f, at, from & 3) ? -1 : tellAt(f);
}
static void closeFile(AVFormatContext **file) {
    if (!*file) return;
    AVIOContext *io = (*file)->pb;
    avformat_close_input(file);
    if (io) { fclose(io->opaque); av_freep(&io->buffer); avio_context_free(&io); }
}

static int openStream(const char *path, int kind, AVFormatContext **file, AVCodecContext **codec) {
    const AVCodec *decoder;
    FILE *in = fopen(path, "rb");
    if (!in) return -1;
    av_log_set_level(AV_LOG_FATAL);
    uint8_t *buffer = av_malloc(65536);
    AVIOContext *io = buffer ? avio_alloc_context(buffer, 65536, 0, in, readFile, NULL, seekFile) : NULL;
    AVFormatContext *f = io ? avformat_alloc_context() : NULL;
    if (!f) { if (io) avio_context_free(&io); av_free(buffer); fclose(in); return -1; }
    f->pb = io;
    /* The player does not apply the edit list of an mp4: with B frames its pictures come one or two frames later (3.717). */
    AVDictionary *how = NULL;
    av_dict_set(&how, "ignore_editlist", "1", 0);
    int r = avformat_open_input(&f, "", NULL, &how);
    av_dict_free(&how);
    if (r < 0) { av_freep(&io->buffer); avio_context_free(&io); fclose(in); return -1; }
    *file = f;
    if (avformat_find_stream_info(*file, NULL) < 0) return -1;
    int s = av_find_best_stream(*file, kind, -1, -1, &decoder, 0);
    if (s < 0 || !decoder) return -1;
    *codec = avcodec_alloc_context3(decoder);
    if (!*codec || avcodec_parameters_to_context(*codec, (*file)->streams[s]->codecpar) < 0) return -1;
    (*codec)->pkt_timebase = (*file)->streams[s]->time_base;
    if (kind == AVMEDIA_TYPE_VIDEO) (*codec)->thread_count = 2;
    if (avcodec_open2(*codec, decoder, NULL) < 0) return -1;
    for (unsigned i = 0; i < (*file)->nb_streams; i++) if ((int) i != s) (*file)->streams[i]->discard = AVDISCARD_ALL;
    return s;
}

static int64_t startOf(AVFormatContext *f, int s) {
    if (strstr(f->iformat->name, "mp4")) return 0;
    int64_t t = f->streams[s]->start_time;
    return t == AV_NOPTS_VALUE ? 0 : t;
}

Movie *movie_open(const char *path, int info[5]) {
    Movie *m = calloc(1, sizeof *m);
    if (!m) return NULL;
    m->stream = openStream(path, AVMEDIA_TYPE_VIDEO, &m->file, &m->codec);
    m->packet = av_packet_alloc(); m->frame = av_frame_alloc();
    if (m->stream < 0 || !m->packet || !m->frame || m->codec->width <= 0 || m->codec->height <= 0
            || (int64_t) m->codec->width * m->codec->height > 4096 * 4096) { movie_close(m); return NULL; }
    AVStream *v = m->file->streams[m->stream];
    AVRational rate = av_guess_frame_rate(m->file, v, NULL);
    m->step = rate.num > 0 && rate.den > 0 ? 1000.0 * rate.den / rate.num : 1000.0 / 30;
    m->start = startOf(m->file, m->stream); m->last = -m->step;
    double length = 0;
    if (v->duration != AV_NOPTS_VALUE && v->duration > 0) length = v->duration * av_q2d(v->time_base) * 1000;
    else if (m->file->duration != AV_NOPTS_VALUE && m->file->duration > 0) length = m->file->duration / 1000.0;
    int sound = 0;
    for (unsigned i = 0; i < m->file->nb_streams; i++) {
        const AVCodecParameters *p = m->file->streams[i]->codecpar;
        if (p->codec_type == AVMEDIA_TYPE_AUDIO && avcodec_find_decoder(p->codec_id)) sound = 1;
    }
    info[0] = m->codec->width; info[1] = m->codec->height; info[2] = (int) length; info[3] = sound; info[4] = (int) (m->step * 1000);
    return m;
}

void movie_close(Movie *m) {
    if (!m) return;
    av_packet_free(&m->packet); av_frame_free(&m->frame);
    avcodec_free_context(&m->codec); closeFile(&m->file);
    free(m);
}

static int decode(AVFormatContext *file, AVCodecContext *codec, int stream, AVPacket *packet, AVFrame *frame, int *draining) {
    for (;;) {
        int r = avcodec_receive_frame(codec, frame);
        if (r >= 0) return 1;
        if (r != AVERROR(EAGAIN) || *draining) return 0;
        do {
            av_packet_unref(packet);
            r = av_read_frame(file, packet);
        } while (r >= 0 && packet->stream_index != stream);
        if (r < 0) { *draining = 1; avcodec_send_packet(codec, NULL); }
        else { avcodec_send_packet(codec, packet); av_packet_unref(packet); } /* a damaged packet is skipped */
    }
}

/** Decodes the next frame; its time in milliseconds, or -1 at the end. */
double movie_next(Movie *m) {
    if (m->held) { m->held = 0; return m->last; } /* read by movie_seek */
    if (!decode(m->file, m->codec, m->stream, m->packet, m->frame, &m->draining)) return -1;
    int64_t t = m->frame->best_effort_timestamp;
    double ms = t == AV_NOPTS_VALUE ? m->last + m->step : (t - m->start) * av_q2d(m->file->streams[m->stream]->time_base) * 1000;
    if (ms < 0) ms = 0;
    return m->last = ms;
}

static int seekOnce(Movie *m, int ms) {
    AVStream *v = m->file->streams[m->stream];
    int64_t t = m->start + av_rescale_q(ms, (AVRational){1, 1000}, v->time_base);
    int r = av_seek_frame(m->file, m->stream, t, AVSEEK_FLAG_BACKWARD);
    if (r < 0) r = av_seek_frame(m->file, m->stream, t, AVSEEK_FLAG_ANY | AVSEEK_FLAG_BACKWARD);
    if (r < 0) r = avformat_seek_file(m->file, -1, INT64_MIN, 0, INT64_MAX, AVSEEK_FLAG_BYTE);
    avcodec_flush_buffers(m->codec); m->draining = m->held = 0; m->last = ms - m->step;
    return r;
}

/** The next frame is a key frame at or before the time. A file without an index (MPEG) may land after it: then from further back. */
int movie_seek(Movie *m, int ms) {
    static const int BACK[] = {0, 1000, 4000};
    for (int i = 0; i < 4; i++) {
        int to = i < 3 && ms > BACK[i] ? ms - BACK[i] : 0;
        if (seekOnce(m, to) < 0) return -1;
        double t = movie_next(m);
        if (t >= 0 && t <= ms + .5) { m->held = 1; return 0; }
        if (to == 0) { if (t >= 0) m->held = 1; return 0; }
    }
    return 0;
}

static uint8_t clip(int v) { return v < 0 ? 0 : v > 255 ? 255 : v; }

/** Writes the decoded frame as RGBA. Returns 0 when its size is not the one given. */
int movie_pixels(Movie *m, uint8_t *out, int stride, int width, int height) {
    const AVFrame *f = m->frame;
    const AVPixFmtDescriptor *d = av_pix_fmt_desc_get(f->format);
    if (!d || f->width != width || f->height != height) return 0;
    int rgb = (d->flags & (AV_PIX_FMT_FLAG_RGB | AV_PIX_FMT_FLAG_PAL)) != 0, grey = d->nb_components < 3 && !rgb;
    /* The player always converts as BT.601 with limited range, also a video marked as BT.709 or full range (3.717). */
    int full = m->codec->codec_id == AV_CODEC_ID_MJPEG;
    double kr = .299, kb = .114, kg = 1 - kr - kb, scale = full ? 1 : 255 / 224.0;
    /* Coefficients in 1/65536. */
    int cy = (int) (65536 * (full ? 1 : 255 / 219.0) + .5), base = full ? 0 : 16;
    int rv = (int) (65536 * 2 * (1 - kr) * scale + .5), bu = (int) (65536 * 2 * (1 - kb) * scale + .5);
    int gu = (int) (65536 * 2 * (1 - kb) * kb / kg * scale + .5), gv = (int) (65536 * 2 * (1 - kr) * kr / kg * scale + .5);
    if (!rgb && !grey && (d->flags & AV_PIX_FMT_FLAG_PLANAR) && d->comp[0].depth == 8) {
        int sx = d->log2_chroma_w, sy = d->log2_chroma_h;
        for (int y = 0; y < height; y++) {
            const uint8_t *l = f->data[0] + (ptrdiff_t) y * f->linesize[0];
            const uint8_t *u = f->data[1] + (ptrdiff_t) (y >> sy) * f->linesize[1], *v = f->data[2] + (ptrdiff_t) (y >> sy) * f->linesize[2];
            uint8_t *o = out + (ptrdiff_t) y * stride;
            for (int x = 0; x < width; x++, o += 4) {
                int c = (l[x] - base) * cy + 32768, cb = u[x >> sx] - 128, cr = v[x >> sx] - 128;
                o[0] = clip((c + rv * cr) >> 16); o[1] = clip((c - gu * cb - gv * cr) >> 16); o[2] = clip((c + bu * cb) >> 16); o[3] = 255;
            }
        }
        return 1;
    }
    if (d->flags & (AV_PIX_FMT_FLAG_HWACCEL | AV_PIX_FMT_FLAG_FLOAT)) return 0;
    /* Any other layout (old AVI codecs), component by component. */
    uint16_t *line = malloc(sizeof(uint16_t) * width * 3);
    if (!line) return 0;
    int parts = d->flags & AV_PIX_FMT_FLAG_PAL || !grey ? 3 : 1;
    for (int y = 0; y < height; y++) {
        for (int c = 0; c < parts; c++) {
            int chroma = !rgb && c > 0, w = chroma ? AV_CEIL_RSHIFT(width, d->log2_chroma_w) : width;
            av_read_image_line2(line + c * width, (const uint8_t **) f->data, f->linesize, d, 0, chroma ? y >> d->log2_chroma_h : y, c, w, d->flags & AV_PIX_FMT_FLAG_PAL ? 1 : 0, 2);
        }
        uint8_t *o = out + (ptrdiff_t) y * stride;
        for (int x = 0; x < width; x++, o += 4) {
            int p[3];
            for (int c = 0; c < parts; c++) {
                int depth = d->flags & AV_PIX_FMT_FLAG_PAL ? 8 : d->comp[c].depth, v = line[c * width + (!rgb && c > 0 ? x >> d->log2_chroma_w : x)];
                p[c] = depth == 8 ? v : v * 255 / ((1 << depth) - 1);
            }
            if (rgb) { o[0] = p[0]; o[1] = p[1]; o[2] = p[2]; }
            else {
                int c = (p[0] - base) * cy + 32768, cb = grey ? 0 : p[1] - 128, cr = grey ? 0 : p[2] - 128;
                o[0] = clip((c + rv * cr) >> 16); o[1] = clip((c - gu * cb - gv * cr) >> 16); o[2] = clip((c + bu * cb) >> 16);
            }
            o[3] = 255;
        }
    }
    free(line);
    return 1;
}

static int sample(const AVFrame *f, int channel, int i) {
    int planar = av_sample_fmt_is_planar(f->format), n = f->ch_layout.nb_channels;
    const uint8_t *p = planar ? f->extended_data[channel] : f->extended_data[0];
    int k = planar ? i : i * n + channel;
    double v;
    switch (av_get_packed_sample_fmt(f->format)) {
        case AV_SAMPLE_FMT_U8: return (p[k] - 128) * 256;
        case AV_SAMPLE_FMT_S16: return ((const int16_t *) p)[k];
        case AV_SAMPLE_FMT_S32: return ((const int32_t *) p)[k] >> 16;
        case AV_SAMPLE_FMT_FLT: v = ((const float *) p)[k]; break;
        case AV_SAMPLE_FMT_DBL: v = ((const double *) p)[k]; break;
        default: return 0;
    }
    v *= 32768;
    return v > 32767 ? 32767 : v < -32768 ? -32768 : (int) (v < 0 ? v - .5 : v + .5);
}

static void number(uint8_t *at, uint32_t v, int bytes) { for (int i = 0; i < bytes; i++) at[i] = v >> 8 * i; }

/** Writes the sound as a 16-bit WAV file in step with the picture. Returns 0 when there is none or it cannot be written. */
int movie_sound(const char *path, const char *wav, volatile int *stop) {
    AVFormatContext *file = NULL; AVCodecContext *codec = NULL; AVPacket *packet = av_packet_alloc(); AVFrame *frame = av_frame_alloc();
    FILE *out = NULL; uint8_t head[44] = {0}; int16_t *block = NULL; int draining = 0, rate = 0, channels = 0, source = 0, good = 0; size_t room = 0; uint32_t bytes = 0;
    int s = openStream(path, AVMEDIA_TYPE_AUDIO, &file, &codec);
    if (s < 0 || !packet || !frame || !(out = fopen(wav, "wb"))) goto end;
    fwrite(head, 1, 44, out);
    while (!(stop && *stop) && decode(file, codec, s, packet, frame, &draining)) {
        int n = frame->nb_samples, skip = 0;
        if (n <= 0 || frame->sample_rate <= 0 || frame->ch_layout.nb_channels <= 0) continue;
        if (!rate) {
            rate = frame->sample_rate; source = frame->ch_layout.nb_channels; channels = source > 2 ? 2 : source;
            /* The sound may begin before or after the first picture. */
            int v = av_find_best_stream(file, AVMEDIA_TYPE_VIDEO, -1, -1, NULL, 0);
            int64_t t = frame->best_effort_timestamp;
            if (v >= 0 && t != AV_NOPTS_VALUE) {
                double late = t * av_q2d(file->streams[s]->time_base) - startOf(file, v) * av_q2d(file->streams[v]->time_base);
                if (late > 0 && late < 60) {
                    int16_t none[2] = {0, 0};
                    for (int64_t i = (int64_t) (late * rate); i > 0; i--) { fwrite(none, 2, channels, out); bytes += 2 * channels; }
                } else if (late < 0) { double cut = -late * rate; skip = cut > n ? n : (int) cut; }
            }
        }
        if (frame->sample_rate != rate || frame->ch_layout.nb_channels != source) continue;
        if ((size_t) n * channels > room) {
            int16_t *more = realloc(block, (size_t) n * channels * 2);
            if (!more) goto end;
            block = more; room = (size_t) n * channels;
        }
        for (int i = skip; i < n; i++) for (int c = 0; c < channels; c++) {
            int v = sample(frame, c, i);
            if (source > 2) { /* front, centre and surround into two */
                double w = v; if (source > 2) w += .7 * sample(frame, 2, i); if (source > 5) w += .7 * sample(frame, 4 + c, i);
                w /= source > 5 ? 2.4 : 1.7; v = (int) w;
            }
            block[(i - skip) * channels + c] = (int16_t) v;
        }
        size_t size = (size_t) (n - skip) * channels * 2;
        if (bytes > 0x7fffffffu - size || fwrite(block, 1, size, out) != size) goto end;
        bytes += (uint32_t) size;
    }
    if (rate && bytes && !(stop && *stop)) {
        memcpy(head, "RIFF", 4); number(head + 4, 36 + bytes, 4); memcpy(head + 8, "WAVEfmt ", 8); number(head + 16, 16, 4); number(head + 20, 1, 2);
        number(head + 22, channels, 2); number(head + 24, rate, 4); number(head + 28, rate * channels * 2, 4); number(head + 32, channels * 2, 2); number(head + 34, 16, 2);
        memcpy(head + 36, "data", 4); number(head + 40, bytes, 4);
        good = fseek(out, 0, SEEK_SET) == 0 && fwrite(head, 1, 44, out) == 44;
    }
end:
    if (out && fclose(out) != 0) good = 0;
    if (out && !good) remove(wav);
    free(block); av_packet_free(&packet); av_frame_free(&frame); avcodec_free_context(&codec); closeFile(&file);
    return good;
}
