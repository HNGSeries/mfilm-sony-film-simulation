/* PC stand-in for the NDK's android/bitmap.h: enough for mf_ui_jni.c to build; every Bitmap call fails. */
#ifndef HOST_ANDROID_BITMAP_H
#define HOST_ANDROID_BITMAP_H
#include <jni.h>
#include <stdint.h>
enum { ANDROID_BITMAP_FORMAT_NONE = 0, ANDROID_BITMAP_FORMAT_RGBA_8888 = 1 };
typedef struct { uint32_t width, height, stride; int32_t format; uint32_t flags; } AndroidBitmapInfo;
static inline int AndroidBitmap_getInfo(JNIEnv *e, jobject b, AndroidBitmapInfo *i) { (void) e; (void) b; (void) i; return -1; }
static inline int AndroidBitmap_lockPixels(JNIEnv *e, jobject b, void **p) { (void) e; (void) b; *p = 0; return -1; }
static inline int AndroidBitmap_unlockPixels(JNIEnv *e, jobject b) { (void) e; (void) b; return -1; }
#endif
