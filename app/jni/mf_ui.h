/*
 * The shelf's moving part drawn in C (libmfilmui.so): what Skia did in Java every frame of a slide, done as
 * plain loops over the pixels. Canister pictures, the selected film's text and the stars are made once in Java
 * and only copied here, so nothing is rasterised again while the shelf moves.
 *
 * Pixels are Android's ARGB_8888 as stored in memory: premultiplied, with alpha in the top byte. Which byte is
 * red does not matter to any function here (every channel is treated alike), except that a colour handed in,
 * such as the background, must be packed the same way (mf_ui_jni.c does that).
 */
#ifndef MF_UI_H
#define MF_UI_H

#include <stdint.h>

typedef struct {
    uint32_t *px;
    int w;
    int h;
    int stride;     /* pixels from one row to the next */
} mfu_img;

/*
 * Dither.to4bit: ARGB (not premultiplied) brought to 4 bits a channel with a 4 x 4 Bayer pattern anchored at
 * (x0, y0). Same result as the Java one, pixel for pixel. Fully transparent pixels are left alone.
 */
void mfu_dither4(uint32_t *px, int w, int h, int x0, int y0);

/* Dither.bake's fade toward bg (ARGB) by dim (1..255): same result as the Java one. */
void mfu_dim(uint32_t *px, int n, int dim, uint32_t bg);

/* dst row r = src row srcY0 + r, for every row of dst (rows src lacks are left as they are). */
void mfu_copy_rows(const mfu_img *dst, const mfu_img *src, int srcY0);

/*
 * Draws pic into dst over [x0, x1) x [y0, y1) (dst pixels, may be fractional): a plain copy when that is pic's
 * own size at whole pixels, else bilinear. extra (0..255) blends it toward bgPm (an opaque background colour)
 * the way a SRC_ATOP colour filter does, keeping its outline; alpha (0..255) fades the whole of it.
 */
void mfu_pic(const mfu_img *dst, const mfu_img *pic, float x0, float y0, float x1, float y1,
             int extra, uint32_t bgPm, int alpha);

/* A black ellipse filling [l, r) x [t, b) at alpha (0..255), with soft edges. */
void mfu_oval(const mfu_img *dst, float l, float t, float r, float b, int alpha);

#endif
