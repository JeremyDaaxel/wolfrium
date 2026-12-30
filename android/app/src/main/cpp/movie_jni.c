/* Java side of movie.c: org.wolfnative.sample.MovieFile. */
#include "movie.h"
#include <android/bitmap.h>
#include <jni.h>
#include <stdlib.h>

#define CALL(type, name) JNIEXPORT type JNICALL Java_org_wolfnative_sample_MovieFile_##name

/* The names come as UTF-8 bytes ending in 0: GetStringUTFChars gives another encoding for some characters. */
static char *text(JNIEnv *env, jbyteArray a) {
    jsize n = (*env)->GetArrayLength(env, a);
    char *s = malloc(n + 1);
    if (s) { (*env)->GetByteArrayRegion(env, a, 0, n, (jbyte *) s); s[n] = 0; }
    return s;
}

CALL(jlong, open)(JNIEnv *env, jclass c, jbyteArray path, jintArray info) {
    char *p = text(env, path); int i[5] = {0};
    if (!p) return 0;
    Movie *m = movie_open(p, i);
    free(p);
    jint out[5] = {i[0], i[1], i[2], i[3], i[4]};
    (*env)->SetIntArrayRegion(env, info, 0, 5, out);
    return (jlong) (intptr_t) m;
}
CALL(void, close)(JNIEnv *env, jclass c, jlong m) { movie_close((Movie *) (intptr_t) m); }
CALL(jdouble, next)(JNIEnv *env, jclass c, jlong m) { return movie_next((Movie *) (intptr_t) m); }
CALL(jint, seek)(JNIEnv *env, jclass c, jlong m, jint ms) { return movie_seek((Movie *) (intptr_t) m, ms); }
CALL(jboolean, pixels)(JNIEnv *env, jclass c, jlong m, jobject bitmap) {
    AndroidBitmapInfo b; void *at;
    if (AndroidBitmap_getInfo(env, bitmap, &b) < 0 || b.format != ANDROID_BITMAP_FORMAT_RGBA_8888) return JNI_FALSE;
    if (AndroidBitmap_lockPixels(env, bitmap, &at) < 0) return JNI_FALSE;
    int ok = movie_pixels((Movie *) (intptr_t) m, at, b.stride, b.width, b.height);
    AndroidBitmap_unlockPixels(env, bitmap); /* also tells the bitmap that it changed */
    return ok ? JNI_TRUE : JNI_FALSE;
}
CALL(jboolean, sound)(JNIEnv *env, jclass c, jbyteArray path, jbyteArray wav) {
    char *p = text(env, path), *w = text(env, wav);
    int ok = p && w && movie_sound(p, w, NULL);
    free(p); free(w);
    return ok ? JNI_TRUE : JNI_FALSE;
}
