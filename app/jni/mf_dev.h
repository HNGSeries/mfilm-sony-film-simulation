/*
 * M-Film Sony darkroom in C: the band loop of FilmDeveloper (ARW2 rows, film colour, glow, grain, date
 * stamp) and the band encoder of JpegWriter, written out again so they run as ARM code instead of Dalvik.
 *
 * The Java side still parses the file, works out every table and reads the card; it hands each band's raw
 * rows here and writes what comes back. The output is byte for byte the Java one: integer maths with
 * Java's wrap-around (build with -fwrapv), the same tables, the same order of operations.
 *
 * No NEON: the camera's Cortex-A5 may not have it, and on the a6500 a NEON instruction reboots the body.
 * Build for armeabi-v7a with -mfpu=vfpv3-d16 (NDK r16b's default for that ABI).
 */
#ifndef MF_DEV_H
#define MF_DEV_H

#include <stdint.h>

#define MF_GRID 33
#define MF_GW 180
#define MF_GH 120

/* What every band of a frame shares. The arrays are owned by the job (copied in by the caller). */
typedef struct mf_job {
    int rawW, cropL, scale, q, norm, shift, outW, outH;
    int curveHalf[0x800];       /* the 12-bit curve at every even index, as Arw2Decoder.half */
    int16_t *tabR, *tabG, *tabB;
    int tabLen;
    int m[9];
    int clip, gain, thr, halR, halG, halB;
    int *glow;                  /* MF_GW x MF_GH, or NULL */
    int16_t *cin;
    int cinLen;
    int *lut;                   /* MF_GRID^3 words of 0xRRGGBB */
    int *vx;                    /* outW */
    uint8_t *gcell;             /* outW */
    int8_t *gfrac;              /* outW */
    uint8_t *stamp;             /* stampH rows of stampW coverage, or NULL */
    int stampW, stampH, stampX0, stampY0;
    int grainS, kq, knorm, seed;
    int mono;

    /* JPEG: quantising in zigzag order and the Huffman codes, as JpegWriter's constructor makes them */
    int mcuW;
    int lumDiv[64], lumRcp[64], chrDiv[64], chrRcp[64];
    int dcLumCode[12], dcLumSize[12], dcChrCode[12], dcChrSize[12];
    int acLumCode[256], acLumSize[256], acChrCode[256], acChrSize[256];
} mf_job;

/* One thread's buffers. */
typedef struct mf_band {
    const mf_job *j;
    uint8_t *row;               /* rawW + 2 */
    int *row0, *row1, *acc, *fr, *fg, *fb, *rgb, *grow;
    int16_t *up;
    int *yB, *cbB, *crB;
    int d[64];
    uint8_t *o;
    int oCap, len;
    uint32_t bitBuf;
    int bitCount;
    int64_t nsDecode, nsPixel, nsJpeg;
} mf_band;

/* Fills the JPEG part of a job (call after outW is set). */
void mf_job_jpeg(mf_job *j, int quality);

/* The 12-bit curve (4096 + entries as in ArwInfo.curve) to the job's table. */
void mf_job_curve(mf_job *j, const int *curve, int n);

/* 0 on success, -1 when memory runs out (then mf_band_free whatever was made). */
int mf_band_init(mf_band *b, const mf_job *j);
void mf_band_free(mf_band *b);

/*
 * Develops band number band from raw (rows * scale * rawW bytes, rows = min(16, outH - band * 16)) and
 * encodes it as one JPEG restart interval into b->o; returns the byte count, or -1 when memory runs out.
 */
int mf_band_run(mf_band *b, const uint8_t *raw, int band);

/*
 * FilmDeveloper's first reading: n rows of the small picture from raw (each made of two raw rows, 2 * rawW
 * bytes), sw samples a row, three shorts a sample, into small. Uses rawW, cropL, the curve, tabR/G/B, m and
 * clip of j. 0, or -1 when memory runs out.
 */
int mf_small_rows(const mf_job *j, const uint8_t *raw, int n, int sw, int16_t *small);

/* The ARW2 row at src (rawW bytes; reads up to 2 bytes past it from pad, which must be zero). */
void mf_arw2_row(const mf_job *j, const uint8_t *src, uint8_t *pad, int *out);

#endif
