/*
 * JNI glue for app.mfilm.sony.dark.NativeDev: hands FilmDeveloper's tables to mf_dev.c and runs bands.
 * Handles are pointers in a jlong. Every call is safe from several threads at once as long as each thread
 * has its own band handle (the job is only read once made).
 */
#include <jni.h>
#include <stdlib.h>
#include <string.h>

#include "mf_dev.h"

/* the int[] FilmDeveloper passes, in this order */
enum {
    I_RAWW, I_CROPL, I_SCALE, I_Q, I_NORM, I_SHIFT, I_OUTW, I_OUTH,
    I_M0, I_M1, I_M2, I_M3, I_M4, I_M5, I_M6, I_M7, I_M8,
    I_CLIP, I_GAIN, I_THR, I_HALR, I_HALG, I_HALB,
    I_GRAINS, I_KQ, I_KNORM, I_SEED, I_MONO,
    I_STAMPW, I_STAMPH, I_STAMPX0, I_STAMPY0, I_QUALITY,
    I_COUNT
};

typedef struct {
    mf_band b;
    uint8_t *raw;
    size_t rawCap;
} nband;

static void *copy_array(JNIEnv *env, jarray a, size_t elem, int *n) {
    if (a == NULL) {
        if (n) *n = 0;
        return NULL;
    }
    jsize len = (*env)->GetArrayLength(env, a);
    void *p = malloc(len > 0 ? (size_t) len * elem : 1);
    if (p == NULL) return NULL;
    if (elem == 4) (*env)->GetIntArrayRegion(env, (jintArray) a, 0, len, (jint *) p);
    else if (elem == 2) (*env)->GetShortArrayRegion(env, (jshortArray) a, 0, len, (jshort *) p);
    else (*env)->GetByteArrayRegion(env, (jbyteArray) a, 0, len, (jbyte *) p);
    if (n) *n = len;
    return p;
}

static void job_free(mf_job *j) {
    if (j == NULL) return;
    free(j->tabR);
    free(j->tabG);
    free(j->tabB);
    free(j->glow);
    free(j->cin);
    free(j->lut);
    free(j->vx);
    free(j->gcell);
    free(j->gfrac);
    free(j->stamp);
    free(j);
}

JNIEXPORT jlong JNICALL Java_app_mfilm_sony_dark_NativeDev_jobNew(JNIEnv *env, jclass cls, jintArray ints,
        jintArray curve, jshortArray tabR, jshortArray tabG, jshortArray tabB, jshortArray cin, jintArray lut,
        jintArray glow, jintArray vx, jbyteArray gcell, jbyteArray gfrac, jbyteArray stamp) {
    (void) cls;
    if (ints == NULL || (*env)->GetArrayLength(env, ints) < I_COUNT) return 0;
    jint v[I_COUNT];
    (*env)->GetIntArrayRegion(env, ints, 0, I_COUNT, v);
    mf_job *j = calloc(1, sizeof *j);
    if (j == NULL) return 0;
    j->rawW = v[I_RAWW];
    j->cropL = v[I_CROPL];
    j->scale = v[I_SCALE];
    j->q = v[I_Q];
    j->norm = v[I_NORM];
    j->shift = v[I_SHIFT];
    j->outW = v[I_OUTW];
    j->outH = v[I_OUTH];
    for (int i = 0; i < 9; i++) j->m[i] = v[I_M0 + i];
    j->clip = v[I_CLIP];
    j->gain = v[I_GAIN];
    j->thr = v[I_THR];
    j->halR = v[I_HALR];
    j->halG = v[I_HALG];
    j->halB = v[I_HALB];
    j->grainS = v[I_GRAINS];
    j->kq = v[I_KQ];
    j->knorm = v[I_KNORM];
    j->seed = v[I_SEED];
    j->mono = v[I_MONO];
    j->stampW = v[I_STAMPW];
    j->stampH = v[I_STAMPH];
    j->stampX0 = v[I_STAMPX0];
    j->stampY0 = v[I_STAMPY0];

    int nCurve = 0;
    int *c = copy_array(env, curve, 4, &nCurve);
    if (c == NULL) {
        job_free(j);
        return 0;
    }
    mf_job_curve(j, c, nCurve);
    free(c);
    j->tabR = copy_array(env, tabR, 2, &j->tabLen);
    j->tabG = copy_array(env, tabG, 2, NULL);
    j->tabB = copy_array(env, tabB, 2, NULL);
    j->cin = copy_array(env, cin, 2, &j->cinLen);
    j->lut = copy_array(env, lut, 4, NULL);
    j->glow = copy_array(env, glow, 4, NULL);
    j->vx = copy_array(env, vx, 4, NULL);
    j->gcell = copy_array(env, gcell, 1, NULL);
    j->gfrac = copy_array(env, gfrac, 1, NULL);
    j->stamp = copy_array(env, stamp, 1, NULL);
    if (!j->tabR || !j->tabG || !j->tabB || !j->cin || !j->lut || (glow != NULL && !j->glow) || !j->vx
            || !j->gcell || !j->gfrac || (stamp != NULL && !j->stamp)) {
        job_free(j);
        return 0;
    }
    mf_job_jpeg(j, v[I_QUALITY]);
    return (jlong) (intptr_t) j;
}

JNIEXPORT void JNICALL Java_app_mfilm_sony_dark_NativeDev_jobFree(JNIEnv *env, jclass cls, jlong job) {
    (void) env;
    (void) cls;
    job_free((mf_job *) (intptr_t) job);
}

JNIEXPORT jlong JNICALL Java_app_mfilm_sony_dark_NativeDev_bandNew(JNIEnv *env, jclass cls, jlong job) {
    (void) env;
    (void) cls;
    mf_job *j = (mf_job *) (intptr_t) job;
    if (j == NULL) return 0;
    nband *nb = calloc(1, sizeof *nb);
    if (nb == NULL) return 0;
    nb->rawCap = (size_t) 16 * j->scale * j->rawW;
    nb->raw = malloc(nb->rawCap);
    if (nb->raw == NULL || mf_band_init(&nb->b, j) != 0) {
        mf_band_free(&nb->b);
        free(nb->raw);
        free(nb);
        return 0;
    }
    return (jlong) (intptr_t) nb;
}

JNIEXPORT void JNICALL Java_app_mfilm_sony_dark_NativeDev_bandFree(JNIEnv *env, jclass cls, jlong band) {
    (void) env;
    (void) cls;
    nband *nb = (nband *) (intptr_t) band;
    if (nb == NULL) return;
    mf_band_free(&nb->b);
    free(nb->raw);
    free(nb);
}

/* Develops and encodes one band; returns the JPEG byte count, -1 when memory runs out, -2 on a bad call. */
JNIEXPORT jint JNICALL Java_app_mfilm_sony_dark_NativeDev_bandRun(JNIEnv *env, jclass cls, jlong band,
        jbyteArray raw, jint bandNo) {
    (void) cls;
    nband *nb = (nband *) (intptr_t) band;
    if (nb == NULL || raw == NULL) return -2;
    const mf_job *j = nb->b.j;
    int rows = j->outH - bandNo * 16;
    if (rows > 16) rows = 16;
    if (bandNo < 0 || rows <= 0) return -2;
    size_t want = (size_t) rows * j->scale * j->rawW;
    if (want > nb->rawCap || (size_t) (*env)->GetArrayLength(env, raw) < want) return -2;
    (*env)->GetByteArrayRegion(env, raw, 0, (jsize) want, (jbyte *) nb->raw);
    return mf_band_run(&nb->b, nb->raw, bandNo);
}

JNIEXPORT void JNICALL Java_app_mfilm_sony_dark_NativeDev_bandData(JNIEnv *env, jclass cls, jlong band,
        jbyteArray dst, jint len) {
    (void) cls;
    nband *nb = (nband *) (intptr_t) band;
    if (nb == NULL || dst == NULL || len < 0 || len > nb->b.len) return;
    (*env)->SetByteArrayRegion(env, dst, 0, len, (const jbyte *) nb->b.o);
}

/* decode, pixel and JPEG nanoseconds so far, into ns[0..2] */
JNIEXPORT void JNICALL Java_app_mfilm_sony_dark_NativeDev_bandTimes(JNIEnv *env, jclass cls, jlong band,
        jlongArray ns) {
    (void) cls;
    nband *nb = (nband *) (intptr_t) band;
    if (nb == NULL || ns == NULL || (*env)->GetArrayLength(env, ns) < 3) return;
    jlong t[3] = {nb->b.nsDecode, nb->b.nsPixel, nb->b.nsJpeg};
    (*env)->SetLongArrayRegion(env, ns, 0, 3, t);
}

/* A job for the first reading only: ints = rawW, cropL, clip, m[0..8]. 0 when memory runs out. */
JNIEXPORT jlong JNICALL Java_app_mfilm_sony_dark_NativeDev_smallNew(JNIEnv *env, jclass cls, jintArray ints,
        jintArray curve, jshortArray tabR, jshortArray tabG, jshortArray tabB) {
    (void) cls;
    if (ints == NULL || curve == NULL || (*env)->GetArrayLength(env, ints) < 12) return 0;
    jint v[12];
    (*env)->GetIntArrayRegion(env, ints, 0, 12, v);
    mf_job *j = calloc(1, sizeof *j);
    if (j == NULL) return 0;
    j->rawW = v[0];
    j->cropL = v[1];
    j->clip = v[2];
    for (int i = 0; i < 9; i++) j->m[i] = v[3 + i];
    int nCurve = 0;
    int *c = copy_array(env, curve, 4, &nCurve);
    if (c == NULL) {
        job_free(j);
        return 0;
    }
    mf_job_curve(j, c, nCurve);
    free(c);
    j->tabR = copy_array(env, tabR, 2, &j->tabLen);
    j->tabG = copy_array(env, tabG, 2, NULL);
    j->tabB = copy_array(env, tabB, 2, NULL);
    if (!j->tabR || !j->tabG || !j->tabB) {
        job_free(j);
        return 0;
    }
    return (jlong) (intptr_t) j;
}

/*
 * n rows of the small picture from raw (2 * rawW bytes each) into small from index at (shorts); 0, -1 when
 * memory runs out, -2 on a bad call. Several threads may share one job.
 */
JNIEXPORT jint JNICALL Java_app_mfilm_sony_dark_NativeDev_smallRun(JNIEnv *env, jclass cls, jlong job,
        jbyteArray raw, jint n, jint sw, jshortArray small, jint at) {
    (void) cls;
    const mf_job *j = (const mf_job *) (intptr_t) job;
    if (j == NULL || raw == NULL || small == NULL || n <= 0 || sw <= 0 || at < 0
            || j->cropL + (sw - 1) * 8 + 8 > j->rawW) return -2;
    size_t rawLen = (size_t) n * 2 * j->rawW, outLen = (size_t) n * sw * 3;
    if ((size_t) (*env)->GetArrayLength(env, raw) < rawLen
            || (size_t) (*env)->GetArrayLength(env, small) < (size_t) at + outLen) return -2;
    uint8_t *r = malloc(rawLen);
    int16_t *o = malloc(outLen * sizeof(int16_t));
    int e = -1;
    if (r != NULL && o != NULL) {
        (*env)->GetByteArrayRegion(env, raw, 0, (jsize) rawLen, (jbyte *) r);
        e = mf_small_rows(j, r, n, sw, o);
        if (e == 0) (*env)->SetShortArrayRegion(env, small, at, (jsize) outLen, o);
    }
    free(r);
    free(o);
    return e;
}

/* A short self-check the app logs at start: proves the library loaded and runs ARM code. */
JNIEXPORT jstring JNICALL Java_app_mfilm_sony_dark_NativeDev_hello(JNIEnv *env, jclass cls) {
    (void) cls;
#if defined(__ARM_NEON__) || defined(__ARM_NEON)
    const char *neon = "neon=ON(bad)";
#else
    const char *neon = "neon=off";
#endif
#if defined(__ARM_ARCH_7A__)
    const char *arch = "armv7a";
#elif defined(__arm__)
    const char *arch = "arm";
#elif defined(__x86_64__)
    const char *arch = "x86_64";
#else
    const char *arch = "other";
#endif
    char buf[96];
    strcpy(buf, "mfilmdev 1 ");
    strcat(buf, arch);
    strcat(buf, " ");
    strcat(buf, neon);
    return (*env)->NewStringUTF(env, buf);
}
