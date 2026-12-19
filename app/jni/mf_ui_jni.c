/*
 * JNI glue for app.mfilm.sony.app.NativeUi (libmfilmui.so): Bitmaps are written in place through jnigraphics
 * (on every Android since 2.2). Its own library, so a body without jnigraphics still gets the C darkroom.
 * UI thread only.
 */
#include <jni.h>
#include <android/bitmap.h>
#include <stdio.h>

#include "mf_ui.h"

/* ARGB as Java writes it -> the order Android keeps ARGB_8888 in memory (red in the low byte) */
static uint32_t to_mem(jint c) {
    uint32_t u = (uint32_t) c;
    return (u & 0xff00ff00u) | ((u & 0xffu) << 16) | ((u >> 16) & 0xffu);
}

static int lock(JNIEnv *env, jobject bmp, mfu_img *img) {
    AndroidBitmapInfo info;
    void *px = NULL;
    if (bmp == NULL) return -1;
    if (AndroidBitmap_getInfo(env, bmp, &info) != 0) return -2;
    if (info.format != ANDROID_BITMAP_FORMAT_RGBA_8888) return -3;
    if (AndroidBitmap_lockPixels(env, bmp, &px) != 0 || px == NULL) return -4;
    img->px = (uint32_t *) px;
    img->w = (int) info.width;
    img->h = (int) info.height;
    img->stride = (int) (info.stride / 4);
    return 0;
}

JNIEXPORT jstring JNICALL Java_app_mfilm_sony_app_NativeUi_hello(JNIEnv *env, jclass cls) {
    char s[64];
#if defined(__ARM_NEON__) || defined(__ARM_NEON)
    const char *neon = "on";
#else
    const char *neon = "off";
#endif
#if defined(__ARM_ARCH_7A__)
    const char *arch = "armv7a";
#elif defined(__arm__)
    const char *arch = "arm";
#else
    const char *arch = "host";
#endif
    snprintf(s, sizeof s, "mfilmui 1 %s neon=%s", arch, neon);
    return (*env)->NewStringUTF(env, s);
}

JNIEXPORT void JNICALL Java_app_mfilm_sony_app_NativeUi_dither4(JNIEnv *env, jclass cls, jintArray px, jint w,
        jint h, jint x0, jint y0) {
    if (px == NULL || w <= 0 || h <= 0 || (*env)->GetArrayLength(env, px) < w * h) return;
    uint32_t *p = (*env)->GetPrimitiveArrayCritical(env, px, NULL);
    if (p == NULL) return;
    mfu_dither4(p, w, h, x0, y0);
    (*env)->ReleasePrimitiveArrayCritical(env, px, p, 0);
}

JNIEXPORT void JNICALL Java_app_mfilm_sony_app_NativeUi_dim(JNIEnv *env, jclass cls, jintArray px, jint n,
        jint dim, jint bg) {
    if (px == NULL || n <= 0 || dim <= 0 || (*env)->GetArrayLength(env, px) < n) return;
    uint32_t *p = (*env)->GetPrimitiveArrayCritical(env, px, NULL);
    if (p == NULL) return;
    mfu_dim(p, n, dim, (uint32_t) bg);
    (*env)->ReleasePrimitiveArrayCritical(env, px, p, 0);
}

JNIEXPORT jint JNICALL Java_app_mfilm_sony_app_NativeUi_rows(JNIEnv *env, jclass cls, jobject band, jobject bg,
        jint srcY0) {
    mfu_img d, s;
    int e = lock(env, band, &d);
    if (e) return e;
    e = lock(env, bg, &s);
    if (e == 0) {
        mfu_copy_rows(&d, &s, srcY0);
        AndroidBitmap_unlockPixels(env, bg);
    }
    AndroidBitmap_unlockPixels(env, band);
    return e;
}

JNIEXPORT jint JNICALL Java_app_mfilm_sony_app_NativeUi_pic(JNIEnv *env, jclass cls, jobject band, jobject pic,
        jfloat x0, jfloat y0, jfloat x1, jfloat y1, jint extra, jint bg, jint alpha) {
    mfu_img d, s;
    int e = lock(env, band, &d);
    if (e) return e;
    e = lock(env, pic, &s);
    if (e == 0) {
        mfu_pic(&d, &s, x0, y0, x1, y1, extra, to_mem(bg), alpha);
        AndroidBitmap_unlockPixels(env, pic);
    }
    AndroidBitmap_unlockPixels(env, band);
    return e;
}

JNIEXPORT jint JNICALL Java_app_mfilm_sony_app_NativeUi_oval(JNIEnv *env, jclass cls, jobject band, jfloat l,
        jfloat t, jfloat r, jfloat b, jint alpha) {
    mfu_img d;
    int e = lock(env, band, &d);
    if (e) return e;
    mfu_oval(&d, l, t, r, b, alpha);
    AndroidBitmap_unlockPixels(env, band);
    return 0;
}
