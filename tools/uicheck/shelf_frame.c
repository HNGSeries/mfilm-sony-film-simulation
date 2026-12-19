/*
 * PC harness for app/jni/mf_ui.c: lays canister pictures over a background the way MFilmOverlayView.composeBand
 * does, at a given slide offset, and times it. Input and output are raw premultiplied RGBA files made by
 * shelf_frame.py, which also turns the result into a PNG.
 *
 *   shelf_frame <pic list file> <offset> <out.raw> [repeat]
 * pic list lines: path w h slot_u_index(0..6) sprite_u sprite_dim  (one canister per carousel slot)
 */
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <time.h>

#include "../../app/jni/mf_ui.h"

#define W 854.f
#define H 480.f
static const float CAR_CX[7] = {-40, 120, 262, 427, 592, 734, 894};
static const float CAR_U[7] = {34, 46, 62, 86, 62, 46, 34};
static const float CAR_DIM[7] = {255, 166, 89, 0, 89, 166, 255};
#define FLOOR 266.f
#define ASSET_SX (640.f / 854.f)

static float slot_lerp(const float *a, float p) {
    float q = p + 3.f;
    if (q <= 0) return a[0];
    if (q >= 6) return a[6];
    int i = (int) q;
    return a[i] + (a[i + 1] - a[i]) * (q - i);
}

int main(int argc, char **argv) {
    if (argc < 4) return 2;
    float off = (float) atof(argv[2]);
    int rep = argc > 4 ? atoi(argv[4]) : 1;
    mfu_img pics[7];
    float su[7];
    int sdim[7];
    FILE *lf = fopen(argv[1], "r");
    if (!lf) return 3;
    for (int k = 0; k < 7; k++) {
        char path[512];
        int w, h, si;
        if (fscanf(lf, "%511s %d %d %d %f %d", path, &w, &h, &si, &su[k], &sdim[k]) != 6) return 4;
        pics[k].w = w;
        pics[k].h = h;
        pics[k].stride = w;
        pics[k].px = malloc((size_t) w * h * 4);
        FILE *f = fopen(path, "rb");
        if (!f || fread(pics[k].px, 4, (size_t) w * h, f) != (size_t) w * h) return 5;
        fclose(f);
    }
    fclose(lf);
    int dw = 640, dh = 480, y0 = 48, y1 = 400;
    mfu_img bg = {malloc((size_t) dw * dh * 4), dw, dh, dw};
    for (int i = 0; i < dw * dh; i++) bg.px[i] = 0xff000000u;
    // the light pool, as a rough stand-in for the static layer
    for (int y = 0; y < dh; y++)
        for (int x = 0; x < dw; x++) {
            float dx = (x / ASSET_SX - 427.f) / 130.f, dy = (y - 196.f) / 130.f;
            float d = dx * dx + dy * dy;
            if (d < 1.f) {
                unsigned v = (unsigned) (34.f * (1.f - d));
                bg.px[y * dw + x] = 0xff000000u | v << 16 | v << 8 | v;
            }
        }
    mfu_img band = {malloc((size_t) dw * (y1 - y0) * 4), dw, y1 - y0, dw};
    float sx = dw / W, sy = dh / H;
    struct timespec t0, t1;
    clock_gettime(CLOCK_MONOTONIC, &t0);
    for (int r = 0; r < rep; r++) {
        mfu_copy_rows(&band, &bg, y0);
        float p[7];
        int order[7];
        for (int k = 0; k < 7; k++) {
            p[k] = (k - 3) + off;
            order[k] = k;
        }
        for (int i = 1; i < 7; i++) {
            int v = order[i], j = i - 1;
            float key = p[v] < 0 ? -p[v] : p[v];
            while (j >= 0 && (p[order[j]] < 0 ? -p[order[j]] : p[order[j]]) < key) {
                order[j + 1] = order[j];
                j--;
            }
            order[j + 1] = v;
        }
        for (int i = 0; i < 7; i++) {
            int k = order[i];
            if (p[k] < -3 || p[k] > 3) continue;
            float u = slot_lerp(CAR_U, p[k]), cx = slot_lerp(CAR_CX, p[k]);
            int dim = (int) slot_lerp(CAR_DIM, p[k]);
            mfu_oval(&band, (cx - u * 0.66f) * sx, (FLOOR - 4) * sy - y0, (cx + u * 0.66f) * sx, (FLOOR + 6) * sy - y0,
                     0x80 * (255 - dim) / 255);
            if (dim >= 255) continue;
            float kk = u / su[k];
            float x0 = (cx - (2 / ASSET_SX + 0.56f * su[k]) * kk) * sx;
            float t = (FLOOR - (2 + 2.03f * su[k]) * kk) * sy;
            float x1 = x0 + pics[k].w * kk * sx / ASSET_SX, tb = t + pics[k].h * kk * sy;
            if (kk > 0.999f && kk < 1.001f) {
                x0 = (float) (int) (x0 + 0.5f);
                t = (float) (int) (t + 0.5f);
                x1 = x0 + pics[k].w;
                tb = t + pics[k].h;
            }
            int base = sdim[k];
            int extra = dim <= base ? 0 : 255 - (255 - dim) * 255 / (255 - base);
            mfu_pic(&band, &pics[k], x0, t - y0, x1, tb - y0, extra, 0xff000000u, 255);
        }
    }
    clock_gettime(CLOCK_MONOTONIC, &t1);
    double ms = ((t1.tv_sec - t0.tv_sec) * 1e3 + (t1.tv_nsec - t0.tv_nsec) / 1e6) / rep;
    fprintf(stderr, "offset %.2f: %.3f ms a frame on this PC\n", off, ms);
    FILE *o = fopen(argv[3], "wb");
    fwrite(band.px, 4, (size_t) dw * (y1 - y0), o);
    fclose(o);
    return 0;
}
