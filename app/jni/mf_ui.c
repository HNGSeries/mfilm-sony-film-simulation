/*
 * The shelf's moving part in C: see mf_ui.h. No floating point in the per-pixel loops except mfu_oval's edge
 * (a few hundred pixels a frame); no NEON (Cortex-A5 bodies reboot on it).
 */
#include <math.h>
#include <string.h>

#include "mf_ui.h"

static const int BAYER[16] = {0, 8, 2, 10, 12, 4, 14, 6, 3, 11, 1, 9, 15, 7, 13, 5};

static inline int to4(int v, int t) {
    int s = v * 15, lo = s / 255;
    if ((s - lo * 255) * 16 > t) lo++;
    return lo * 17;
}

void mfu_dither4(uint32_t *px, int w, int h, int x0, int y0) {
    int i = 0;
    for (int y = 0; y < h; y++) {
        int by = ((y + y0) & 3) << 2;
        for (int x = 0; x < w; x++, i++) {
            uint32_t p = px[i];
            if ((p >> 24) == 0) continue;
            int t = BAYER[by | ((x + x0) & 3)] * 255 + 127;
            int r = to4((p >> 16) & 0xff, t);
            int g = to4((p >> 8) & 0xff, t);
            int b = to4(p & 0xff, t);
            px[i] = (p & 0xff000000u) | (uint32_t) r << 16 | (uint32_t) g << 8 | (uint32_t) b;
        }
    }
}

void mfu_dim(uint32_t *px, int n, int dim, uint32_t bg) {
    int k = 255 - dim;
    int br = (int) ((bg >> 16) & 0xff) * dim, bgG = (int) ((bg >> 8) & 0xff) * dim, bb = (int) (bg & 0xff) * dim;
    for (int i = 0; i < n; i++) {
        uint32_t p = px[i];
        if ((p >> 24) == 0) continue;
        int r = ((int) ((p >> 16) & 0xff) * k + br + 127) / 255;
        int g = ((int) ((p >> 8) & 0xff) * k + bgG + 127) / 255;
        int b = ((int) (p & 0xff) * k + bb + 127) / 255;
        px[i] = (p & 0xff000000u) | (uint32_t) r << 16 | (uint32_t) g << 8 | (uint32_t) b;
    }
}

void mfu_copy_rows(const mfu_img *dst, const mfu_img *src, int srcY0) {
    int w = dst->w < src->w ? dst->w : src->w;
    for (int y = 0; y < dst->h; y++) {
        int sy = srcY0 + y;
        if (sy < 0 || sy >= src->h) continue;
        memcpy(dst->px + (size_t) y * dst->stride, src->px + (size_t) sy * src->stride, (size_t) w * 4);
    }
}

/* p with every channel times k/256 (k 0..256) */
static inline uint32_t mul256(uint32_t p, uint32_t k) {
    return (((p & 0xff00ffu) * k >> 8) & 0xff00ffu) | ((((p >> 8) & 0xff00ffu) * k) & 0xff00ff00u);
}

/* a + (b - a) * f / 256, every channel (f 0..256) */
static inline uint32_t mix(uint32_t a, uint32_t b, uint32_t f) {
    uint32_t g = 256 - f;
    uint32_t rb = (((a & 0xff00ffu) * g + (b & 0xff00ffu) * f) >> 8) & 0xff00ffu;
    uint32_t ag = (((a >> 8) & 0xff00ffu) * g + ((b >> 8) & 0xff00ffu) * f) & 0xff00ff00u;
    return rb | ag;
}

/* the source pixel s (premultiplied) faded, then laid over *d */
static inline void put(uint32_t *d, uint32_t s, uint32_t e1, uint32_t f, uint32_t g1) {
    if (s == 0) return;
    if (e1) {
        uint32_t sa = s >> 24;
        s = mul256(s, 256 - e1) + mul256(f, sa + (sa >> 7));
    }
    if (g1 < 256) s = mul256(s, g1);
    uint32_t sa = s >> 24;
    if (sa == 255) *d = s;
    else if (sa) *d = s + mul256(*d, 256 - sa);
}

void mfu_pic(const mfu_img *dst, const mfu_img *pic, float x0, float y0, float x1, float y1,
             int extra, uint32_t bgPm, int alpha) {
    if (alpha <= 0 || x1 <= x0 || y1 <= y0 || pic->w <= 0 || pic->h <= 0) return;
    if (alpha > 255) alpha = 255;
    if (extra < 0) extra = 0;
    if (extra > 255) extra = 255;
    uint32_t e1 = (uint32_t) (extra + (extra >> 7));
    uint32_t f = mul256(bgPm | 0xff000000u, e1);
    uint32_t g1 = (uint32_t) (alpha + (alpha >> 7));

    int ix0 = (int) floorf(x0), iy0 = (int) floorf(y0);
    int ix1 = (int) ceilf(x1), iy1 = (int) ceilf(y1);
    if (ix0 < 0) ix0 = 0;
    if (iy0 < 0) iy0 = 0;
    if (ix1 > dst->w) ix1 = dst->w;
    if (iy1 > dst->h) iy1 = dst->h;
    if (ix0 >= ix1 || iy0 >= iy1) return;

    float rx = roundf(x0), ry = roundf(y0);
    if (fabsf(x0 - rx) < 0.001f && fabsf(y0 - ry) < 0.001f
            && fabsf((x1 - x0) - pic->w) < 0.001f && fabsf((y1 - y0) - pic->h) < 0.001f) {
        // at its own size on whole pixels: a plain copy
        int ox = (int) rx, oy = (int) ry;
        for (int y = iy0; y < iy1; y++) {
            const uint32_t *s = pic->px + (size_t) (y - oy) * pic->stride + (ix0 - ox);
            uint32_t *d = dst->px + (size_t) y * dst->stride + ix0;
            for (int x = ix0; x < ix1; x++) put(d++, *s++, e1, f, g1);
        }
        return;
    }

    // bilinear: dst pixel centres mapped into pic, taps outside it transparent (16.16 fixed point)
    float kx = pic->w / (x1 - x0), ky = pic->h / (y1 - y0);
    int32_t stepX = (int32_t) (kx * 65536.f);
    int32_t sx0 = (int32_t) floorf(((ix0 + 0.5f - x0) * kx - 0.5f) * 65536.f);
    for (int y = iy0; y < iy1; y++) {
        int32_t syf = (int32_t) floorf(((y + 0.5f - y0) * ky - 0.5f) * 65536.f);
        int sy = syf >> 16;
        uint32_t fy = (uint32_t) ((syf >> 8) & 0xff);
        const uint32_t *r0 = (sy >= 0 && sy < pic->h) ? pic->px + (size_t) sy * pic->stride : NULL;
        const uint32_t *r1 = (sy + 1 >= 0 && sy + 1 < pic->h) ? pic->px + (size_t) (sy + 1) * pic->stride : NULL;
        if (r0 == NULL && r1 == NULL) continue;
        uint32_t *d = dst->px + (size_t) y * dst->stride + ix0;
        int32_t sxf = sx0;
        for (int x = ix0; x < ix1; x++, d++, sxf += stepX) {
            int sx = sxf >> 16;
            if (sx < -1 || sx >= pic->w) continue;
            uint32_t fx = (uint32_t) ((sxf >> 8) & 0xff);
            int in0 = sx >= 0, in1 = sx + 1 < pic->w;
            uint32_t a = 0, b = 0, c = 0, e = 0;
            if (r0) {
                if (in0) a = r0[sx];
                if (in1) b = r0[sx + 1];
            }
            if (r1) {
                if (in0) c = r1[sx];
                if (in1) e = r1[sx + 1];
            }
            if ((a | b | c | e) == 0) continue;
            put(d, mix(mix(a, b, fx), mix(c, e, fx), fy), e1, f, g1);
        }
    }
}

void mfu_oval(const mfu_img *dst, float l, float t, float r, float b, int alpha) {
    if (alpha <= 0 || r <= l || b <= t) return;
    if (alpha > 255) alpha = 255;
    float cx = (l + r) * 0.5f, cy = (t + b) * 0.5f, rx = (r - l) * 0.5f, ry = (b - t) * 0.5f;
    int ix0 = (int) floorf(l), iy0 = (int) floorf(t), ix1 = (int) ceilf(r), iy1 = (int) ceilf(b);
    if (ix0 < 0) ix0 = 0;
    if (iy0 < 0) iy0 = 0;
    if (ix1 > dst->w) ix1 = dst->w;
    if (iy1 > dst->h) iy1 = dst->h;
    for (int y = iy0; y < iy1; y++) {
        float Y = (y + 0.5f - cy) / ry;
        uint32_t *d = dst->px + (size_t) y * dst->stride;
        for (int x = ix0; x < ix1; x++) {
            float X = (x + 0.5f - cx) / rx;
            float q = X * X + Y * Y;
            // distance to the outline in pixels, from the implicit function and its gradient
            float gx = X / rx, gy = Y / ry;
            float grad = 2.f * sqrtf(gx * gx + gy * gy);
            float cov = grad > 1e-6f ? 0.5f - (q - 1.f) / grad : 1.f;
            if (cov <= 0.f) continue;
            if (cov > 1.f) cov = 1.f;
            uint32_t a = (uint32_t) (alpha * cov + 0.5f);
            if (a == 0) continue;
            d[x] = (a << 24) + mul256(d[x], 256 - a);
        }
    }
}
