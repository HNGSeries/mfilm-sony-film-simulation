/*
 * M-Film Sony darkroom in C. See mf_dev.h. Each function below names the Java it follows; keep the two in
 * step (tools/native_check.sh develops the sample frames both ways and compares the JPEG files byte by byte).
 */
#include "mf_dev.h"

#include <math.h>
#include <stdlib.h>
#include <string.h>
#include <time.h>

static int64_t now_ns(void) {
    struct timespec t;
    clock_gettime(CLOCK_MONOTONIC, &t);
    return (int64_t) t.tv_sec * 1000000000LL + t.tv_nsec;
}

/* ------------------------------------------------------------------ JPEG tables (JpegWriter) */

static const int ZIGZAG[64] = {
    0, 1, 8, 16, 9, 2, 3, 10, 17, 24, 32, 25, 18, 11, 4, 5, 12, 19, 26, 33, 40, 48, 41, 34, 27, 20, 13, 6, 7, 14,
    21, 28, 35, 42, 49, 56, 57, 50, 43, 36, 29, 22, 15, 23, 30, 37, 44, 51, 58, 59, 52, 45, 38, 31, 39, 46, 53,
    60, 61, 54, 47, 55, 62, 63};
static const int Q_LUM[64] = {
    16, 11, 10, 16, 24, 40, 51, 61, 12, 12, 14, 19, 26, 58, 60, 55, 14, 13, 16, 24, 40, 57, 69, 56,
    14, 17, 22, 29, 51, 87, 80, 62, 18, 22, 37, 56, 68, 109, 103, 77, 24, 35, 55, 64, 81, 104, 113, 92,
    49, 64, 78, 87, 103, 121, 120, 101, 72, 92, 95, 98, 112, 100, 103, 99};
static const int Q_CHR[64] = {
    17, 18, 24, 47, 99, 99, 99, 99, 18, 21, 26, 66, 99, 99, 99, 99, 24, 26, 56, 99, 99, 99, 99, 99,
    47, 66, 99, 99, 99, 99, 99, 99, 99, 99, 99, 99, 99, 99, 99, 99, 99, 99, 99, 99, 99, 99, 99, 99,
    99, 99, 99, 99, 99, 99, 99, 99, 99, 99, 99, 99, 99, 99, 99, 99};
static const int DC_LUM_BITS[16] = {0, 1, 5, 1, 1, 1, 1, 1, 1, 0, 0, 0, 0, 0, 0, 0};
static const int DC_CHR_BITS[16] = {0, 3, 1, 1, 1, 1, 1, 1, 1, 1, 1, 0, 0, 0, 0, 0};
static const int DC_VALS[12] = {0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11};
static const int AC_LUM_BITS[16] = {0, 2, 1, 3, 3, 2, 4, 3, 5, 5, 4, 4, 0, 0, 1, 0x7d};
static const int AC_LUM_VALS[162] = {
    0x01, 0x02, 0x03, 0x00, 0x04, 0x11, 0x05, 0x12, 0x21, 0x31, 0x41, 0x06, 0x13, 0x51, 0x61, 0x07, 0x22, 0x71,
    0x14, 0x32, 0x81, 0x91, 0xa1, 0x08, 0x23, 0x42, 0xb1, 0xc1, 0x15, 0x52, 0xd1, 0xf0, 0x24, 0x33, 0x62, 0x72,
    0x82, 0x09, 0x0a, 0x16, 0x17, 0x18, 0x19, 0x1a, 0x25, 0x26, 0x27, 0x28, 0x29, 0x2a, 0x34, 0x35, 0x36, 0x37,
    0x38, 0x39, 0x3a, 0x43, 0x44, 0x45, 0x46, 0x47, 0x48, 0x49, 0x4a, 0x53, 0x54, 0x55, 0x56, 0x57, 0x58, 0x59,
    0x5a, 0x63, 0x64, 0x65, 0x66, 0x67, 0x68, 0x69, 0x6a, 0x73, 0x74, 0x75, 0x76, 0x77, 0x78, 0x79, 0x7a, 0x83,
    0x84, 0x85, 0x86, 0x87, 0x88, 0x89, 0x8a, 0x92, 0x93, 0x94, 0x95, 0x96, 0x97, 0x98, 0x99, 0x9a, 0xa2, 0xa3,
    0xa4, 0xa5, 0xa6, 0xa7, 0xa8, 0xa9, 0xaa, 0xb2, 0xb3, 0xb4, 0xb5, 0xb6, 0xb7, 0xb8, 0xb9, 0xba, 0xc2, 0xc3,
    0xc4, 0xc5, 0xc6, 0xc7, 0xc8, 0xc9, 0xca, 0xd2, 0xd3, 0xd4, 0xd5, 0xd6, 0xd7, 0xd8, 0xd9, 0xda, 0xe1, 0xe2,
    0xe3, 0xe4, 0xe5, 0xe6, 0xe7, 0xe8, 0xe9, 0xea, 0xf1, 0xf2, 0xf3, 0xf4, 0xf5, 0xf6, 0xf7, 0xf8, 0xf9, 0xfa};
static const int AC_CHR_BITS[16] = {0, 2, 1, 2, 4, 4, 3, 4, 7, 5, 4, 4, 0, 1, 2, 0x77};
static const int AC_CHR_VALS[162] = {
    0x00, 0x01, 0x02, 0x03, 0x11, 0x04, 0x05, 0x21, 0x31, 0x06, 0x12, 0x41, 0x51, 0x07, 0x61, 0x71, 0x13, 0x22,
    0x32, 0x81, 0x08, 0x14, 0x42, 0x91, 0xa1, 0xb1, 0xc1, 0x09, 0x23, 0x33, 0x52, 0xf0, 0x15, 0x62, 0x72, 0xd1,
    0x0a, 0x16, 0x24, 0x34, 0xe1, 0x25, 0xf1, 0x17, 0x18, 0x19, 0x1a, 0x26, 0x27, 0x28, 0x29, 0x2a, 0x35, 0x36,
    0x37, 0x38, 0x39, 0x3a, 0x43, 0x44, 0x45, 0x46, 0x47, 0x48, 0x49, 0x4a, 0x53, 0x54, 0x55, 0x56, 0x57, 0x58,
    0x59, 0x5a, 0x63, 0x64, 0x65, 0x66, 0x67, 0x68, 0x69, 0x6a, 0x73, 0x74, 0x75, 0x76, 0x77, 0x78, 0x79, 0x7a,
    0x82, 0x83, 0x84, 0x85, 0x86, 0x87, 0x88, 0x89, 0x8a, 0x92, 0x93, 0x94, 0x95, 0x96, 0x97, 0x98, 0x99, 0x9a,
    0xa2, 0xa3, 0xa4, 0xa5, 0xa6, 0xa7, 0xa8, 0xa9, 0xaa, 0xb2, 0xb3, 0xb4, 0xb5, 0xb6, 0xb7, 0xb8, 0xb9, 0xba,
    0xc2, 0xc3, 0xc4, 0xc5, 0xc6, 0xc7, 0xc8, 0xc9, 0xca, 0xd2, 0xd3, 0xd4, 0xd5, 0xd6, 0xd7, 0xd8, 0xd9, 0xda,
    0xe2, 0xe3, 0xe4, 0xe5, 0xe6, 0xe7, 0xe8, 0xe9, 0xea, 0xf2, 0xf3, 0xf4, 0xf5, 0xf6, 0xf7, 0xf8, 0xf9, 0xfa};

static uint8_t NBITS[256];

static int clampQ(int v) {
    return v < 1 ? 1 : (v > 255 ? 255 : v);
}

static void huff(const int *bits, const int *vals, int *code, int *size) {
    int c = 0, k = 0;
    for (int len = 1; len <= 16; len++) {
        for (int i = 0; i < bits[len - 1]; i++) {
            code[vals[k]] = c++;
            size[vals[k]] = len;
            k++;
        }
        c <<= 1;
    }
}

void mf_job_jpeg(mf_job *j, int quality) {
    for (int i = 1; i < 256; i++) {
        int n = 0;
        for (int a = i; a != 0; a >>= 1) n++;
        NBITS[i] = (uint8_t) n;
    }
    j->mcuW = (j->outW + 15) / 16;
    int q = quality < 1 ? 1 : (quality > 100 ? 100 : quality);
    int scale = q < 50 ? 5000 / q : 200 - q * 2;
    int qLum[64], qChr[64];
    for (int i = 0; i < 64; i++) {
        qLum[i] = clampQ((Q_LUM[i] * scale + 50) / 100);
        qChr[i] = clampQ((Q_CHR[i] * scale + 50) / 100);
    }
    for (int k = 0; k < 64; k++) {
        j->lumDiv[k] = qLum[ZIGZAG[k]] << 3;
        j->lumRcp[k] = (1 << 20) / j->lumDiv[k] + 1;
        j->chrDiv[k] = qChr[ZIGZAG[k]] << 3;
        j->chrRcp[k] = (1 << 20) / j->chrDiv[k] + 1;
    }
    memset(j->dcLumCode, 0, sizeof j->dcLumCode);
    memset(j->acLumCode, 0, sizeof j->acLumCode);
    memset(j->dcChrCode, 0, sizeof j->dcChrCode);
    memset(j->acChrCode, 0, sizeof j->acChrCode);
    memset(j->dcLumSize, 0, sizeof j->dcLumSize);
    memset(j->acLumSize, 0, sizeof j->acLumSize);
    memset(j->dcChrSize, 0, sizeof j->dcChrSize);
    memset(j->acChrSize, 0, sizeof j->acChrSize);
    huff(DC_LUM_BITS, DC_VALS, j->dcLumCode, j->dcLumSize);
    huff(DC_CHR_BITS, DC_VALS, j->dcChrCode, j->dcChrSize);
    huff(AC_LUM_BITS, AC_LUM_VALS, j->acLumCode, j->acLumSize);
    huff(AC_CHR_BITS, AC_CHR_VALS, j->acChrCode, j->acChrSize);
}

void mf_job_curve(mf_job *j, const int *curve, int n) {
    for (int i = 0; i < 0x800; i++) j->curveHalf[i] = (i << 1) < n ? curve[i << 1] : 0;
}

/* ------------------------------------------------------------------ buffers */

int mf_band_init(mf_band *b, const mf_job *j) {
    memset(b, 0, sizeof *b);
    b->j = j;
    int yw = j->mcuW * 16, cw = j->mcuW * 8;
    b->row = calloc((size_t) j->rawW + 2, 1);
    b->row0 = malloc(sizeof(int) * (size_t) j->rawW);
    b->row1 = malloc(sizeof(int) * (size_t) j->rawW);
    b->acc = j->q > 1 ? malloc(sizeof(int) * (size_t) j->outW * 3) : NULL;
    b->fr = malloc(sizeof(int) * (size_t) j->outW);
    b->fg = malloc(sizeof(int) * (size_t) j->outW);
    b->fb = malloc(sizeof(int) * (size_t) j->outW);
    b->rgb = malloc(sizeof(int) * (size_t) j->outW * 16);
    b->grow = malloc(sizeof(int) * MF_GW);
    b->up = malloc(sizeof(int16_t) * (size_t) j->outW * 4);
    b->yB = malloc(sizeof(int) * (size_t) yw * 16);
    b->cbB = malloc(sizeof(int) * (size_t) cw * 8);
    b->crB = malloc(sizeof(int) * (size_t) cw * 8);
    b->oCap = j->mcuW * 96 + 4096;
    b->o = malloc((size_t) b->oCap);
    if (!b->row || !b->row0 || !b->row1 || (j->q > 1 && !b->acc) || !b->fr || !b->fg || !b->fb || !b->rgb
            || !b->grow || !b->up || !b->yB || !b->cbB || !b->crB || !b->o) {
        return -1;
    }
    return 0;
}

void mf_band_free(mf_band *b) {
    free(b->row);
    free(b->row0);
    free(b->row1);
    free(b->acc);
    free(b->fr);
    free(b->fg);
    free(b->fb);
    free(b->rgb);
    free(b->grow);
    free(b->up);
    free(b->yB);
    free(b->cbB);
    free(b->crB);
    free(b->o);
    memset(b, 0, sizeof *b);
}

/* ------------------------------------------------------------------ ARW2 rows (Arw2Decoder.decodeRow) */

static void arw2_decode(const int *curve, int rawWidth, const uint8_t *data, int *out) {
    const int end = rawWidth - 30;
    int dp = 0;
    int col = 0;
    while (col < end) {
        uint32_t val = (uint32_t) data[dp] | (uint32_t) data[dp + 1] << 8
                | (uint32_t) data[dp + 2] << 16 | (uint32_t) data[dp + 3] << 24;
        int max = 0x7ff & val;
        int min = 0x7ff & (val >> 11);
        int imax = 0x0f & (val >> 22);
        int imin = 0x0f & (val >> 26);
        int sh = 0;
        while (sh < 4 && (0x80 << sh) <= max - min) sh++;
        int bit = 30;
        for (int i = 0; i < 16; i++, col += 2) {
            if (i == imax) {
                out[col] = curve[max];
            } else if (i == imin) {
                out[col] = curve[min];
            } else {
                int q = dp + (bit >> 3);
                int w = data[q] | data[q + 1] << 8;
                int v = (((w >> (bit & 7)) & 0x7f) << sh) + min;
                out[col] = curve[v > 0x7ff ? 0x7ff : v];
                bit += 7;
            }
        }
        col -= (col & 1) != 0 ? 1 : 31;
        dp += 16;
    }
}

void mf_arw2_row(const mf_job *j, const uint8_t *src, uint8_t *pad, int *out) {
    memcpy(pad, src, (size_t) j->rawW);
    pad[j->rawW] = 0;
    pad[j->rawW + 1] = 0;
    arw2_decode(j->curveHalf, j->rawW, pad, out);
}

/* ------------------------------------------------------------------ the first reading (FilmDeveloper.develop) */

int mf_small_rows(const mf_job *j, const uint8_t *raw, int n, int sw, int16_t *small) {
    const int rawW = j->rawW, clip = j->clip;
    const int *m = j->m;
    uint8_t *pad = malloc((size_t) rawW + 2);
    int *row0 = malloc((size_t) rawW * sizeof(int));
    int *row1 = malloc((size_t) rawW * sizeof(int));
    if (pad == NULL || row0 == NULL || row1 == NULL) {
        free(pad);
        free(row0);
        free(row1);
        return -1;
    }
    for (int y = 0; y < n; y++) {
        mf_arw2_row(j, raw + (size_t) y * 2 * rawW, pad, row0);
        mf_arw2_row(j, raw + (size_t) y * 2 * rawW + rawW, pad, row1);
        int16_t *s = small + (size_t) y * sw * 3;
        for (int x = 0; x < sw; x++, s += 3) {
            int c = j->cropL + x * 8;
            int r = 0, g = 0, b = 0;
            for (int k = 0; k < 4; k++, c += 2) {
                r += row0[c];
                g += row0[c + 1] + row1[c];
                b += row1[c + 1];
            }
            int rr = j->tabR[r >> 2], gg = j->tabG[g >> 2], bb = j->tabB[b >> 2];
            int lr = (m[0] * rr + m[1] * gg + m[2] * bb) >> 12;
            int lg = (m[3] * rr + m[4] * gg + m[5] * bb) >> 12;
            int lb = (m[6] * rr + m[7] * gg + m[8] * bb) >> 12;
            s[0] = (int16_t) (lr < 0 ? 0 : (lr > clip ? clip : lr));
            s[1] = (int16_t) (lg < 0 ? 0 : (lg > clip ? clip : lg));
            s[2] = (int16_t) (lb < 0 ? 0 : (lb > clip ? clip : lb));
        }
    }
    free(pad);
    free(row0);
    free(row1);
    return 0;
}

/* ------------------------------------------------------------------ the band (FilmDeveloper.BandTask.run) */

static const int GRAIN_W[9] = {0, 139, 223, 247, 253, 246, 203, 116, 0};

static int rowSeed(int seed, int y) {
    int h = seed ^ (y * (int) 0x9E3779B1);
    h ^= (int) ((uint32_t) h >> 15);
    h *= (int) 0x85EBCA6B;
    h ^= (int) ((uint32_t) h >> 13);
    h *= (int) 0xC2B2AE35;
    h ^= (int) ((uint32_t) h >> 16);
    return h == 0 ? 0x2545F491 : h;
}

#define XS(s) do { s ^= s << 13; s ^= (int) ((uint32_t) s >> 17); s ^= s << 5; } while (0)

static int encode_band(mf_band *b, int rows);

int mf_band_run(mf_band *b, const uint8_t *raw, int band) {
    const mf_job *j = b->j;
    const int outW = j->outW, outH = j->outH, rawW = j->rawW, cropL = j->cropL, scale = j->scale, q = j->q;
    int *row0 = b->row0, *row1 = b->row1, *fr = b->fr, *fg = b->fg, *fb = b->fb;
    int *rgb = b->rgb, *grow = b->grow;
    const int *vx = j->vx, *lut = j->lut, *glow = j->glow;
    const int16_t *tabR = j->tabR, *tabG = j->tabG, *tabB = j->tabB, *cin = j->cin;
    int16_t *up = b->up;
    const uint8_t *gcell = j->gcell;
    const int8_t *gfrac = j->gfrac;
    const int m0 = j->m[0], m1 = j->m[1], m2 = j->m[2], m3 = j->m[3], m4 = j->m[4], m5 = j->m[5];
    const int m6 = j->m[6], m7 = j->m[7], m8 = j->m[8];
    const int clip = j->clip, gain = j->gain, thr = j->thr, halR = j->halR, halG = j->halG, halB = j->halB;
    const int grainS = j->grainS, kq = j->kq, knorm = j->knorm;
    const int mono = j->mono;
    const int *grainW = GRAIN_W;
    const int rows = outH - band * 16 < 16 ? outH - band * 16 : 16;
    const int y0 = band * 16;
    int64_t tDec = 0, tPix = 0;
    int off = 0;
    const int GRID = MF_GRID;

    if (grainS != 0) {
        if (y0 == 0) {
            memset(up, 0, sizeof(int16_t) * (size_t) outW * 4);
        } else {
            int s = rowSeed(j->seed, y0 - 1);
            for (int x = 0, u4 = 0; x < outW; x++, u4 += 4) {
                XS(s);
                up[u4] = (int16_t) (s >> 21);
                if (!mono) {
                    XS(s);
                    up[u4 + 1] = (int16_t) (s >> 21);
                    up[u4 + 2] = (int16_t) ((s << 11) >> 21);
                    up[u4 + 3] = (int16_t) ((s << 22) >> 21);
                }
            }
        }
    }

    for (int yy = 0; yy < rows; yy++) {
        const int y = y0 + yy;
        int64_t t = now_ns();
        if (q == 1) {
            mf_arw2_row(j, raw + off, b->row, row0);
            mf_arw2_row(j, raw + off + rawW, b->row, row1);
            off += 2 * rawW;
            int64_t t1 = now_ns();
            tDec += t1 - t;
            t = t1;
            for (int x = 0, c = cropL; x < outW; x++, c += 2) {
                fr[x] = tabR[row0[c]];
                fg[x] = tabG[row0[c + 1] + row1[c]];
                fb[x] = tabB[row1[c + 1]];
            }
        } else {
            int *acc = b->acc;
            memset(acc, 0, sizeof(int) * (size_t) outW * 3);
            for (int kk = 0; kk < q; kk++) {
                int64_t ta = now_ns();
                mf_arw2_row(j, raw + off, b->row, row0);
                mf_arw2_row(j, raw + off + rawW, b->row, row1);
                off += 2 * rawW;
                int64_t tb = now_ns();
                tDec += tb - ta;
                t += tb - ta;
                for (int x = 0, a = 0; x < outW; x++, a += 3) {
                    int c = cropL + x * scale;
                    int r = 0, g = 0, bl = 0;
                    for (int i = 0; i < q; i++, c += 2) {
                        r += row0[c];
                        g += row0[c + 1] + row1[c];
                        bl += row1[c + 1];
                    }
                    acc[a] += r;
                    acc[a + 1] += g;
                    acc[a + 2] += bl;
                }
            }
            const int sh = j->shift, norm = j->norm;
            if (sh >= 0) {
                for (int x = 0, a = 0; x < outW; x++, a += 3) {
                    fr[x] = tabR[acc[a] >> sh];
                    fg[x] = tabG[acc[a + 1] >> sh];
                    fb[x] = tabB[acc[a + 2] >> sh];
                }
            } else {
                for (int x = 0, a = 0; x < outW; x++, a += 3) {
                    fr[x] = tabR[acc[a] / norm];
                    fg[x] = tabG[acc[a + 1] / norm];
                    fb[x] = tabB[acc[a + 2] / norm];
                }
            }
        }

        if (glow != NULL) {
            float g = (y + 0.5f) * MF_GH / outH - 0.5f;
            int c = (int) floorf(g);
            int f = (int) ((g - c) * 8.0f);
            if (c < 0) {
                c = 0;
                f = 0;
            }
            if (c >= MF_GH - 1) {
                c = MF_GH - 2;
                f = 8;
            }
            for (int i = 0; i < MF_GW; i++) {
                grow[i] = (glow[c * MF_GW + i] * (8 - f) + glow[(c + 1) * MF_GW + i] * f) >> 3;
            }
        }
        float fy = (y + 0.5f) * 2.0f / outH - 1.0f;
        const int vy = 4096 - (int) (0.06f * fy * fy * 4096.0f);
        const int bi = yy * outW;
        int seed = rowSeed(j->seed, y);
        int left = 0, leftR = 0, leftG = 0, leftB = 0;

        for (int x = 0; x < outW; x++) {
            int rr = fr[x], gg = fg[x], bb = fb[x];
            int lr = (m0 * rr + m1 * gg + m2 * bb) >> 12;
            int lg = (m3 * rr + m4 * gg + m5 * bb) >> 12;
            int lb = (m6 * rr + m7 * gg + m8 * bb) >> 12;
            lr = lr < 0 ? 0 : ((lr > clip ? clip : lr) * gain >> 12);
            lg = lg < 0 ? 0 : ((lg > clip ? clip : lg) * gain >> 12);
            lb = lb < 0 ? 0 : ((lb > clip ? clip : lb) * gain >> 12);
            if (lr > 65535) lr = 65535;
            if (lg > 65535) lg = 65535;
            if (lb > 65535) lb = 65535;
            int vig = vy - vx[x];
            int pr, pg, pb;
            if (glow != NULL) {
                int ga = gcell[x], gf = gfrac[x];
                int gl = (grow[ga] * (8 - gf) + grow[ga + 1] * gf) >> 3;
                int own = ((871 * lr + 2929 * lg + 296 * lb) >> 12) - thr;
                if (own > 0) {
                    gl -= own;
                    if (gl < 0) gl = 0;
                }
                pr = ((lr * vig) >> 12) + ((gl * halR) >> 8);
                pg = ((lg * vig) >> 12) + ((gl * halG) >> 8);
                pb = ((lb * vig) >> 12) + ((gl * halB) >> 8);
            } else {
                pr = (lr * vig) >> 12;
                pg = (lg * vig) >> 12;
                pb = (lb * vig) >> 12;
            }
            pr = cin[pr < 4096 ? (pr < 0 ? 0 : pr) : (pr > 65535 ? 7936 : 4096 + ((pr - 4096) >> 4))];
            pg = cin[pg < 4096 ? (pg < 0 ? 0 : pg) : (pg > 65535 ? 7936 : 4096 + ((pg - 4096) >> 4))];
            pb = cin[pb < 4096 ? (pb < 0 ? 0 : pb) : (pb > 65535 ? 7936 : 4096 + ((pb - 4096) >> 4))];
            int fR = pr & 255, fG = pg & 255, fB = pb & 255;
            int p = ((pb >> 8) * GRID + (pg >> 8)) * GRID + (pr >> 8);
            int o1, o2, w0, w1, w2, w3;
            if (fR >= fG) {
                if (fG >= fB) {
                    o1 = 1; o2 = 1 + GRID; w0 = 256 - fR; w1 = fR - fG; w2 = fG - fB; w3 = fB;
                } else if (fR >= fB) {
                    o1 = 1; o2 = 1 + GRID * GRID; w0 = 256 - fR; w1 = fR - fB; w2 = fB - fG; w3 = fG;
                } else {
                    o1 = GRID * GRID; o2 = 1 + GRID * GRID; w0 = 256 - fB; w1 = fB - fR; w2 = fR - fG; w3 = fG;
                }
            } else {
                if (fB >= fG) {
                    o1 = GRID * GRID; o2 = GRID + GRID * GRID; w0 = 256 - fB; w1 = fB - fG; w2 = fG - fR;
                    w3 = fR;
                } else if (fB >= fR) {
                    o1 = GRID; o2 = GRID + GRID * GRID; w0 = 256 - fG; w1 = fG - fB; w2 = fB - fR; w3 = fR;
                } else {
                    o1 = GRID; o2 = 1 + GRID; w0 = 256 - fG; w1 = fG - fR; w2 = fR - fB; w3 = fB;
                }
            }
            uint32_t c0 = (uint32_t) lut[p], c1 = (uint32_t) lut[p + o1], c2 = (uint32_t) lut[p + o2];
            uint32_t c3 = (uint32_t) lut[p + 1 + GRID + GRID * GRID];
            uint32_t uw0 = (uint32_t) w0, uw1 = (uint32_t) w1, uw2 = (uint32_t) w2, uw3 = (uint32_t) w3;
            int rbv = (int) (((uw0 * (c0 & 0xff00ff) + uw1 * (c1 & 0xff00ff) + uw2 * (c2 & 0xff00ff)
                    + uw3 * (c3 & 0xff00ff) + 0x800080u) >> 8) & 0xff00ffu);
            int gv = (int) (((uw0 * (c0 & 0xff00) + uw1 * (c1 & 0xff00) + uw2 * (c2 & 0xff00)
                    + uw3 * (c3 & 0xff00) + 0x8000u) >> 8) & 0xff00u);
            int px = rbv | gv;

            if (grainS != 0) {
                int cr = px >> 16, cg = gv >> 8, cb = px & 0xff;
                int l = (77 * cr + 150 * cg + 29 * cb) >> 8;
                int li = l >> 5, lf = l & 31;
                int wgt = (grainW[li] * (32 - lf) + grainW[li + 1] * lf) >> 5;
                int amp = grainS * wgt >> 8;
                XS(seed);
                int ns = seed >> 21;
                int u4 = x << 2;
                int sShared = ((ns + ((kq * (left + up[u4])) >> 8)) * knorm) >> 8;
                left = ns;
                up[u4] = (int16_t) ns;
                if (mono) {
                    int dlt = (sShared * amp) >> 18;
                    cr += dlt;
                    cg += dlt;
                    cb += dlt;
                } else {
                    XS(seed);
                    int n1 = seed >> 21, n2 = (seed << 11) >> 21, n3 = (seed << 22) >> 21;
                    int s1 = ((n1 + ((kq * (leftR + up[u4 + 1])) >> 8)) * knorm) >> 8;
                    int s2 = ((n2 + ((kq * (leftG + up[u4 + 2])) >> 8)) * knorm) >> 8;
                    int s3 = ((n3 + ((kq * (leftB + up[u4 + 3])) >> 8)) * knorm) >> 8;
                    leftR = n1;
                    leftG = n2;
                    leftB = n3;
                    up[u4 + 1] = (int16_t) n1;
                    up[u4 + 2] = (int16_t) n2;
                    up[u4 + 3] = (int16_t) n3;
                    cr += (((192 * sShared + 169 * s1) >> 8) * amp) >> 18;
                    cg += (((192 * sShared + 169 * s2) >> 8) * amp) >> 18;
                    cb += (((192 * sShared + 169 * s3) >> 8) * amp) >> 18;
                }
                cr = cr < 0 ? 0 : (cr > 255 ? 255 : cr);
                cg = cg < 0 ? 0 : (cg > 255 ? 255 : cg);
                cb = cb < 0 ? 0 : (cb > 255 ? 255 : cb);
                px = cr << 16 | cg << 8 | cb;
            }
            rgb[bi + x] = px;
        }

        /* the date in the corner */
        const uint8_t *stamp = j->stamp;
        const int stampG = mono ? 250 : 138, stampB = mono ? 244 : 26;
        if (stamp != NULL && y >= j->stampY0 && y < j->stampY0 + j->stampH) {
            const uint8_t *srow = stamp + (size_t) (y - j->stampY0) * j->stampW;
            for (int i = 0; i < j->stampW; i++) {
                int x = j->stampX0 + i;
                int al = srow[i];
                if (al == 0 || x < 0 || x >= outW) continue;
                int px = rgb[bi + x];
                int cr = (px >> 16) & 0xff, cg = (px >> 8) & 0xff, cb = px & 0xff;
                int k = al * 245 >> 8;
                cr = cr + ((255 - cr) * k >> 8);
                cg = cg + ((stampG - cg) * k >> 8);
                cb = cb + ((stampB - cb) * k >> 8);
                rgb[bi + x] = cr << 16 | cg << 8 | cb;
            }
        }
        tPix += now_ns() - t;
    }
    int64_t t = now_ns();
    int n = encode_band(b, rows);
    b->nsJpeg += now_ns() - t;
    b->nsDecode += tDec;
    b->nsPixel += tPix;
    return n;
}

/* ------------------------------------------------------------------ JPEG band (JpegWriter.Band) */

#define PUT_BITS() \
    while (bc >= 8) { \
        int by = (int) ((bb >> (bc - 8)) & 0xff); \
        o[len++] = (uint8_t) by; \
        if (by == 0xff) o[len++] = 0; \
        bc -= 8; \
    }

static int block(mf_band *b, const int *plane, int s, int stride, const int *div, const int *rcp, int pred,
                 const int *dcCode, const int *dcSize, const int *acCode, const int *acSize) {
    int *d = b->d;
    for (int i = 0; i < 64; i += 8, s += stride) {
        int a0 = plane[s], a1 = plane[s + 1], a2 = plane[s + 2], a3 = plane[s + 3];
        int a4 = plane[s + 4], a5 = plane[s + 5], a6 = plane[s + 6], a7 = plane[s + 7];
        int tmp0 = a0 + a7, tmp7 = a0 - a7, tmp1 = a1 + a6, tmp6 = a1 - a6;
        int tmp2 = a2 + a5, tmp5 = a2 - a5, tmp3 = a3 + a4, tmp4 = a3 - a4;
        int tmp10 = tmp0 + tmp3, tmp13 = tmp0 - tmp3, tmp11 = tmp1 + tmp2, tmp12 = tmp1 - tmp2;
        d[i] = (tmp10 + tmp11) << 2;
        d[i + 4] = (tmp10 - tmp11) << 2;
        int z1 = (tmp12 + tmp13) * 4433;
        d[i + 2] = (z1 + tmp13 * 6270 + 1024) >> 11;
        d[i + 6] = (z1 - tmp12 * 15137 + 1024) >> 11;
        z1 = tmp4 + tmp7;
        int z2 = tmp5 + tmp6, z3 = tmp4 + tmp6, z4 = tmp5 + tmp7;
        int z5 = (z3 + z4) * 9633;
        tmp4 *= 2446; tmp5 *= 16819; tmp6 *= 25172; tmp7 *= 12299;
        z1 *= -7373; z2 *= -20995; z3 = z3 * -16069 + z5; z4 = z4 * -3196 + z5;
        d[i + 7] = (tmp4 + z1 + z3 + 1024) >> 11;
        d[i + 5] = (tmp5 + z2 + z4 + 1024) >> 11;
        d[i + 3] = (tmp6 + z2 + z3 + 1024) >> 11;
        d[i + 1] = (tmp7 + z1 + z4 + 1024) >> 11;
    }
    for (int i = 0; i < 8; i++) {
        int a0 = d[i], a1 = d[i + 8], a2 = d[i + 16], a3 = d[i + 24];
        int a4 = d[i + 32], a5 = d[i + 40], a6 = d[i + 48], a7 = d[i + 56];
        int tmp0 = a0 + a7, tmp7 = a0 - a7, tmp1 = a1 + a6, tmp6 = a1 - a6;
        int tmp2 = a2 + a5, tmp5 = a2 - a5, tmp3 = a3 + a4, tmp4 = a3 - a4;
        int tmp10 = tmp0 + tmp3, tmp13 = tmp0 - tmp3, tmp11 = tmp1 + tmp2, tmp12 = tmp1 - tmp2;
        d[i] = (tmp10 + tmp11 + 2) >> 2;
        d[i + 32] = (tmp10 - tmp11 + 2) >> 2;
        int z1 = (tmp12 + tmp13) * 4433;
        d[i + 16] = (z1 + tmp13 * 6270 + 16384) >> 15;
        d[i + 48] = (z1 - tmp12 * 15137 + 16384) >> 15;
        z1 = tmp4 + tmp7;
        int z2 = tmp5 + tmp6, z3 = tmp4 + tmp6, z4 = tmp5 + tmp7;
        int z5 = (z3 + z4) * 9633;
        tmp4 *= 2446; tmp5 *= 16819; tmp6 *= 25172; tmp7 *= 12299;
        z1 *= -7373; z2 *= -20995; z3 = z3 * -16069 + z5; z4 = z4 * -3196 + z5;
        d[i + 56] = (tmp4 + z1 + z3 + 16384) >> 15;
        d[i + 40] = (tmp5 + z2 + z4 + 16384) >> 15;
        d[i + 24] = (tmp6 + z2 + z3 + 16384) >> 15;
        d[i + 8] = (tmp7 + z1 + z4 + 16384) >> 15;
    }
    uint8_t *o = b->o;
    int len = b->len, bc = b->bitCount;
    uint32_t bb = b->bitBuf;
    int v = d[0], dv = div[0];
    int a = v < 0 ? -v : v;
    int t = a + (dv >> 1);
    int qv = (int) (((int64_t) t * rcp[0]) >> 20);
    if (qv * dv > t) qv--;
    int dc = v < 0 ? -qv : qv;
    int diff = dc - pred;
    a = diff < 0 ? -diff : diff;
    int n = a < 256 ? NBITS[a] : 8 + NBITS[a >> 8];
    bb = (bb << dcSize[n]) | (uint32_t) dcCode[n];
    bc += dcSize[n];
    PUT_BITS();
    if (n != 0) {
        bb = (bb << n) | (uint32_t) ((diff < 0 ? diff - 1 : diff) & ((1 << n) - 1));
        bc += n;
        PUT_BITS();
    }
    int run = 0;
    for (int k = 1; k < 64; k++) {
        v = d[ZIGZAG[k]];
        dv = div[k];
        a = v < 0 ? -v : v;
        t = a + (dv >> 1);
        if (t < dv) {
            run++;
            continue;
        }
        qv = (t * rcp[k]) >> 20;
        if (qv * dv > t) qv--;
        while (run > 15) {
            bb = (bb << acSize[0xF0]) | (uint32_t) acCode[0xF0];
            bc += acSize[0xF0];
            PUT_BITS();
            run -= 16;
        }
        n = qv < 256 ? NBITS[qv] : 8 + NBITS[qv >> 8];
        int sym = (run << 4) | n;
        bb = (bb << acSize[sym]) | (uint32_t) acCode[sym];
        bc += acSize[sym];
        PUT_BITS();
        bb = (bb << n) | (uint32_t) ((v < 0 ? ~qv : qv) & ((1 << n) - 1));
        bc += n;
        PUT_BITS();
        run = 0;
    }
    if (run > 0) {
        bb = (bb << acSize[0]) | (uint32_t) acCode[0];
        bc += acSize[0];
        PUT_BITS();
    }
    b->len = len;
    b->bitBuf = bb;
    b->bitCount = bc;
    return dc;
}

static int encode_band(mf_band *b, int rows) {
    const mf_job *j = b->j;
    const int *rgb = b->rgb;
    const int w = j->outW;
    const int yw = j->mcuW * 16;
    const int cw = j->mcuW * 8;
    int *yB = b->yB, *cbB = b->cbB, *crB = b->crB;
    for (int y = 0; y < 16; y++) {
        int src = (y < rows ? y : rows - 1) * w;
        int dst = y * yw;
        for (int x = 0; x < w; x++) {
            int p = rgb[src + x];
            yB[dst + x] = ((19595 * ((p >> 16) & 0xff) + 38470 * ((p >> 8) & 0xff) + 7471 * (p & 0xff)
                    + 32768) >> 16) - 128;
        }
        int last = yB[dst + w - 1];
        for (int x = w; x < yw; x++) yB[dst + x] = last;
    }
    const int half = w >> 1;
    for (int y = 0; y < 8; y++) {
        int s0 = (2 * y < rows ? 2 * y : rows - 1) * w;
        int s1 = (2 * y + 1 < rows ? 2 * y + 1 : rows - 1) * w;
        int dst = y * cw;
        for (int x = 0; x < half; x++) {
            int p0 = rgb[s0], p1 = rgb[s0 + 1], p2 = rgb[s1], p3 = rgb[s1 + 1];
            s0 += 2;
            s1 += 2;
            int rb = (p0 & 0xff00ff) + (p1 & 0xff00ff) + (p2 & 0xff00ff) + (p3 & 0xff00ff);
            int g = ((p0 >> 8) & 0xff) + ((p1 >> 8) & 0xff) + ((p2 >> 8) & 0xff) + ((p3 >> 8) & 0xff);
            int r = rb >> 16, bl = rb & 0xffff;
            cbB[dst + x] = (-11059 * r - 21709 * g + 32768 * bl + 131072) >> 18;
            crB[dst + x] = (32768 * r - 27439 * g - 5329 * bl + 131072) >> 18;
        }
        for (int x = half; x < cw; x++) {
            int x0 = 2 * x < w ? 2 * x : w - 1;
            int x1 = 2 * x + 1 < w ? 2 * x + 1 : w - 1;
            int r0 = (2 * y < rows ? 2 * y : rows - 1) * w;
            int r1 = (2 * y + 1 < rows ? 2 * y + 1 : rows - 1) * w;
            int p0 = rgb[r0 + x0], p1 = rgb[r0 + x1], p2 = rgb[r1 + x0], p3 = rgb[r1 + x1];
            int r = ((p0 >> 16) & 0xff) + ((p1 >> 16) & 0xff) + ((p2 >> 16) & 0xff) + ((p3 >> 16) & 0xff);
            int g = ((p0 >> 8) & 0xff) + ((p1 >> 8) & 0xff) + ((p2 >> 8) & 0xff) + ((p3 >> 8) & 0xff);
            int bl = (p0 & 0xff) + (p1 & 0xff) + (p2 & 0xff) + (p3 & 0xff);
            cbB[dst + x] = (-11059 * r - 21709 * g + 32768 * bl + 131072) >> 18;
            crB[dst + x] = (32768 * r - 27439 * g - 5329 * bl + 131072) >> 18;
        }
    }
    b->len = 0;
    b->bitBuf = 0;
    b->bitCount = 0;
    int predY = 0, predCb = 0, predCr = 0;
    for (int mx = 0; mx < j->mcuW; mx++) {
        if (b->oCap - b->len < 4096) {
            uint8_t *nb = realloc(b->o, (size_t) b->oCap * 2);
            if (nb == NULL) return -1;
            b->o = nb;
            b->oCap *= 2;
        }
        int x0 = mx * 16;
        predY = block(b, yB, x0, yw, j->lumDiv, j->lumRcp, predY, j->dcLumCode, j->dcLumSize, j->acLumCode,
                j->acLumSize);
        predY = block(b, yB, x0 + 8, yw, j->lumDiv, j->lumRcp, predY, j->dcLumCode, j->dcLumSize, j->acLumCode,
                j->acLumSize);
        predY = block(b, yB, 8 * yw + x0, yw, j->lumDiv, j->lumRcp, predY, j->dcLumCode, j->dcLumSize,
                j->acLumCode, j->acLumSize);
        predY = block(b, yB, 8 * yw + x0 + 8, yw, j->lumDiv, j->lumRcp, predY, j->dcLumCode, j->dcLumSize,
                j->acLumCode, j->acLumSize);
        predCb = block(b, cbB, mx * 8, cw, j->chrDiv, j->chrRcp, predCb, j->dcChrCode, j->dcChrSize,
                j->acChrCode, j->acChrSize);
        predCr = block(b, crB, mx * 8, cw, j->chrDiv, j->chrRcp, predCr, j->dcChrCode, j->dcChrSize,
                j->acChrCode, j->acChrSize);
    }
    if (b->bitCount > 0) {
        int bc = b->bitCount;
        int v = (int) (((b->bitBuf << (8 - bc)) | ((1u << (8 - bc)) - 1)) & 0xff);
        b->o[b->len++] = (uint8_t) v;
        if (v == 0xff) b->o[b->len++] = 0;
        b->bitCount = 0;
    }
    return b->len;
}
