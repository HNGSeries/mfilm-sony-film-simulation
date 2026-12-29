package app.mfilm.sony.app;

import android.graphics.Bitmap;

/**
 * The shelf's moving part drawn in C (app/jni/mf_ui.c, library libmfilmui.so), and the dithering of canister
 * pictures and gradients (the same pixels as {@link Dither}'s Java). MFilmOverlayView falls back to Skia and
 * Java when the library does not load or a call fails, and MFILM/JAVAUI.TXT on the card turns it off, as does a
 * body whose pixels are not in the byte order the C code takes ({@link #pick}, {@link UiEngine}; NEX-5T, #328).
 *
 * Bitmaps must be ARGB_8888. Coordinates are the band's own device pixels. UI thread only.
 */
final class NativeUi {
    /** True when libmfilmui loaded. */
    static final boolean OK;
    /** What loading said: the library's own line ("mfilmui 1 armv7a neon=off") or why it failed. */
    static final String STATE;

    static {
        boolean ok = false;
        String state;
        try {
            System.loadLibrary("mfilmui");
            state = hello();
            ok = true;
        } catch (Throwable e) {
            state = "not loaded: " + e;
        }
        OK = ok;
        STATE = state;
    }

    private NativeUi() {
    }

    /**
     * Who draws the shelf and the dithering (see {@link UiEngine}): JAVAUI.TXT, the library, and on this body
     * the order of a pixel's bytes and a C oval on a 1x1 test picture. UI thread, once at launch.
     */
    static UiEngine.Choice pick(boolean javaUiFile) {
        if (javaUiFile || !OK) return UiEngine.choose(javaUiFile, OK, STATE, null, null, 0, 0, null);
        byte[] probe = null;
        String probeError = null;
        Bitmap p = null;
        try {
            p = Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888);
            p.setPixel(0, 0, UiEngine.PROBE);
            java.nio.ByteBuffer buf = java.nio.ByteBuffer.allocate(p.getRowBytes() * p.getHeight());
            p.copyPixelsToBuffer(buf);
            probe = new byte[Math.min(4, buf.capacity())];
            System.arraycopy(buf.array(), 0, probe, 0, probe.length);
        } catch (Throwable e) {
            probeError = String.valueOf(e);
        } finally {
            if (p != null) p.recycle();
        }
        // the oval on its own, so that its failure is logged as the oval's and not as the probe's
        int ovalRc = UiEngine.OVAL_NOT_RUN, ovalPixel = 0;
        String ovalError = null;
        if (probeError == null && UiEngine.orderOk(probe)) {
            Bitmap o = null;
            try {
                o = Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888);
                o.eraseColor(0xFFFFFFFF);
                ovalRc = oval(o, -1f, -1f, 2f, 2f, UiEngine.OVAL_ALPHA);
                ovalPixel = o.getPixel(0, 0);
            } catch (Throwable e) {
                ovalError = String.valueOf(e);
            } finally {
                if (o != null) o.recycle();
            }
        }
        return UiEngine.choose(false, true, STATE, probe, probeError, ovalRc, ovalPixel, ovalError);
    }

    static native String hello();

    /** Dither.to4bit in C (px: ARGB, not premultiplied). */
    static native void dither4(int[] px, int w, int h, int x0, int y0);

    /** Dither.bake's fade of n pixels toward bg (ARGB) by dim, in C. */
    static native void dim(int[] px, int n, int dim, int bg);

    /** band row r = bg row srcY0 + r. 0, or a negative code when a Bitmap could not be had. */
    static native int rows(Bitmap band, Bitmap bg, int srcY0);

    /**
     * pic laid over band at [x0, x1) x [y0, y1): a plain copy at its own size on whole pixels, else bilinear;
     * faded toward bg (opaque ARGB) by extra (0..255) and by alpha (0..255). 0 or a negative code.
     */
    static native int pic(Bitmap band, Bitmap pic, float x0, float y0, float x1, float y1, int extra, int bg,
                          int alpha);

    /** A black ellipse in [l, r) x [t, b) at alpha. 0 or a negative code. */
    static native int oval(Bitmap band, float l, float t, float r, float b, int alpha);
}
