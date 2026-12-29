package app.mfilm.sony.app;

import android.graphics.Bitmap;

/**
 * Ordered dithering to 4 bits a channel.
 *
 * The A5000 shows the app's layer with about 16 levels a channel: a soft gradient painted in full colour
 * comes out as three or four wide rings, red where the red channel steps and green where the green one
 * does (seen on the shelf's glow in 0.3.4, and still in 0.3.5, whose 16-bit dithering is finer than the
 * panel's steps). So gradients and pictures are brought to exactly those 16 levels here, with a 4 x 4
 * Bayer pattern carrying what falls between two levels; what the screen then drops is nothing.
 * Levels are multiples of 17 (0x00, 0x11 ... 0xFF), which survive both truncation and rounding.
 */
final class Dither {
    private static final int[] BAYER = {0, 8, 2, 10, 12, 4, 14, 6, 3, 11, 1, 9, 15, 7, 13, 5};

    /**
     * Set at launch when libmfilmui loaded, MFILM/JAVAUI.TXT is not on the card and the body's Bitmap pixels suit
     * the shelf's C code ({@link UiEngine}): the C loops, same pixels. These loops take Java int[] and do not
     * depend on the byte order themselves; they follow the shelf's choice only to keep one set-up per body.
     */
    static boolean nativeOn;

    private Dither() {
    }

    /** px: ARGB, w wide, h high; (x0, y0): where px[0] sits, so neighbouring pieces share one pattern. */
    static void to4bit(int[] px, int w, int h, int x0, int y0) {
        if (nativeOn) {
            NativeUi.dither4(px, w, h, x0, y0);
            return;
        }
        for (int y = 0, i = 0; y < h; y++) {
            int by = ((y + y0) & 3) << 2;
            for (int x = 0; x < w; x++, i++) {
                int p = px[i];
                if ((p >>> 24) == 0) continue;
                int t = BAYER[by | ((x + x0) & 3)] * 255 + 127;
                int r = (p >> 16) & 0xff, g = (p >> 8) & 0xff, b = p & 0xff;
                int s = r * 15, lo = s / 255;
                if ((s - lo * 255) * 16 > t) lo++;
                r = lo * 17;
                s = g * 15;
                lo = s / 255;
                if ((s - lo * 255) * 16 > t) lo++;
                g = lo * 17;
                s = b * 15;
                lo = s / 255;
                if ((s - lo * 255) * 16 > t) lo++;
                b = lo * 17;
                px[i] = (p & 0xff000000) | r << 16 | g << 8 | b;
            }
        }
    }

    /** The first n pixels of px (ARGB) faded toward bg by dim (1..255), like a SRC_ATOP blend. */
    static void dim(int[] px, int n, int dim, int bg) {
        if (nativeOn) {
            NativeUi.dim(px, n, dim, bg);
            return;
        }
        int k = 255 - dim;
        int br = ((bg >> 16) & 0xff) * dim, bgG = ((bg >> 8) & 0xff) * dim, bb = (bg & 0xff) * dim;
        for (int i = 0; i < n; i++) {
            int p = px[i];
            if ((p >>> 24) == 0) continue;
            int r = (((p >> 16) & 0xff) * k + br + 127) / 255;
            int g = (((p >> 8) & 0xff) * k + bgG + 127) / 255;
            int b = ((p & 0xff) * k + bb + 127) / 255;
            px[i] = (p & 0xff000000) | r << 16 | g << 8 | b;
        }
    }

    /** Dithers part of a mutable ARGB_8888 bitmap in place. */
    static void region(Bitmap bmp, int l, int t, int r, int b) {
        if (bmp == null || !bmp.isMutable()) return;
        if (l < 0) l = 0;
        if (t < 0) t = 0;
        if (r > bmp.getWidth()) r = bmp.getWidth();
        if (b > bmp.getHeight()) b = bmp.getHeight();
        int w = r - l, h = b - t;
        if (w <= 0 || h <= 0) return;
        try {
            int[] px = new int[w * h];
            bmp.getPixels(px, 0, w, l, t, w, h);
            to4bit(px, w, h, l, t);
            bmp.setPixels(px, 0, w, l, t, w, h);
        } catch (OutOfMemoryError e) {
            // leave the gradient as painted
        }
    }

    /**
     * A sprite made ready for the screen: faded toward bg by dim (0..255, like a SRC_ATOP blend, so its
     * outline stays) and then, if to4, dithered. src is recycled; src itself comes back if there is
     * nothing to do or memory is short.
     */
    static Bitmap bake(Bitmap src, int dim, int bg, boolean to4) {
        if (src == null || (dim <= 0 && !to4)) return src;
        int w = src.getWidth(), h = src.getHeight();
        try {
            int[] px = new int[w * h];
            src.getPixels(px, 0, w, 0, 0, w, h);
            if (dim > 0) dim(px, px.length, dim, bg);
            if (to4) to4bit(px, w, h, 0, 0);
            Bitmap out = Bitmap.createBitmap(px, w, h, Bitmap.Config.ARGB_8888);
            src.recycle();
            return out;
        } catch (OutOfMemoryError e) {
            return src;
        }
    }

    /**
     * A picture for the screen from w x h opaque ARGB pixels: averaged down to dw x dh (never up), lit red
     * as under a safelight if red, and dithered if to4. Null if memory is short.
     */
    static Bitmap picture(int[] src, int w, int h, int dw, int dh, boolean red, boolean to4) {
        if (dw > w) dw = w;
        if (dh > h) dh = h;
        if (dw <= 0 || dh <= 0) return null;
        try {
            int[] px = new int[dw * dh];
            for (int y = 0; y < dh; y++) {
                int y0 = y * h / dh, y1 = Math.max(y0 + 1, (y + 1) * h / dh);
                for (int x = 0; x < dw; x++) {
                    int x0 = x * w / dw, x1 = Math.max(x0 + 1, (x + 1) * w / dw);
                    int r = 0, g = 0, b = 0, n = 0;
                    for (int yy = y0; yy < y1; yy++) {
                        int row = yy * w;
                        for (int xx = x0; xx < x1; xx++) {
                            int p = src[row + xx];
                            r += (p >> 16) & 0xff;
                            g += (p >> 8) & 0xff;
                            b += p & 0xff;
                            n++;
                        }
                    }
                    r /= n;
                    g /= n;
                    b /= n;
                    if (red) {
                        // what a print looks like in the tray: its tones, in the safelight's colour
                        int l = (r * 77 + g * 150 + b * 29) >> 8;
                        r = l;
                        g = l * 50 / 255;
                        b = l * 34 / 255;
                    }
                    px[y * dw + x] = 0xff000000 | r << 16 | g << 8 | b;
                }
            }
            if (to4) to4bit(px, dw, dh, 0, 0);
            return Bitmap.createBitmap(px, dw, dh, Bitmap.Config.ARGB_8888);
        } catch (OutOfMemoryError e) {
            return null;
        }
    }

    /** A dithered copy of src (which is recycled); src itself if memory is short. */
    static Bitmap copy4bit(Bitmap src) {
        if (src == null) return null;
        int w = src.getWidth(), h = src.getHeight();
        try {
            int[] px = new int[w * h];
            src.getPixels(px, 0, w, 0, 0, w, h);
            to4bit(px, w, h, 0, 0);
            Bitmap out = Bitmap.createBitmap(px, w, h, Bitmap.Config.ARGB_8888);
            src.recycle();
            return out;
        } catch (OutOfMemoryError e) {
            return src;
        }
    }
}
