/*
 * The C half of UiEngine's launch test (#328): the real mfu_oval drawn as NativeUi.pick draws it, black at
 * <alpha> over one opaque white pixel, and the pixel read back the way Bitmap.getPixel reads Android's order
 * (memory R, G, B, A). Fails when that is not <want> within <slack> a colour channel with alpha exactly ff, so
 * UiEngine.OVAL_WANT cannot drift from mf_ui.c. Run by tools/native_ui_check.sh with UiEngine.java's values.
 *
 *   oval_check <alpha> <want, 0xAARRGGBB> <slack>
 */
#include <stdio.h>
#include <stdlib.h>

#include "../../app/jni/mf_ui.h"

int main(int argc, char **argv) {
    if (argc != 4) {
        fprintf(stderr, "usage: oval_check <alpha> <want 0xAARRGGBB> <slack>\n");
        return 2;
    }
    int alpha = atoi(argv[1]), slack = atoi(argv[3]);
    unsigned long want = strtoul(argv[2], NULL, 16);

    /* opaque white; NativeUi.pick's eraseColor(0xFFFFFFFF) gives the same word in any byte order */
    uint32_t px = 0xffffffffu;
    mfu_img img = {&px, 1, 1, 1};
    mfu_oval(&img, -1.f, -1.f, 2.f, 2.f, alpha);

    /* memory R, G, B, A as one little-endian word: A in the top byte, R in the low one */
    unsigned a = px >> 24, r = px & 0xffu, g = (px >> 8) & 0xffu, b = (px >> 16) & 0xffu;
    unsigned long got = (unsigned long) a << 24 | r << 16 | g << 8 | b;  /* getPixel; opaque, so no un-premultiply */

    int ok = a == 0xffu;
    for (int sh = 0; sh <= 16; sh += 8) {
        int d = (int) ((got >> sh) & 0xffu) - (int) ((want >> sh) & 0xffu);
        if (d < -slack || d > slack) ok = 0;
    }
    printf("%s  mfu_oval alpha %d over white: 0x%08lx, UiEngine.OVAL_WANT 0x%08lx (slack %d)%s\n",
           ok ? "PASS" : "FAIL", alpha, got, want, slack, got == want ? ", exact" : "");
    return ok ? 0 : 1;
}
