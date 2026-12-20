package app.mfilm.sony.app;

import java.util.Arrays;
import java.util.Random;

/**
 * Checks that libmfilmui's dithering and fading give Dither's Java pixels exactly (run by tools/native_ui_check.sh
 * against a PC build of the library).
 */
public final class DitherCheck {
    public static void main(String[] args) {
        if (!NativeUi.OK) throw new IllegalStateException(NativeUi.STATE);
        System.out.println("library: " + NativeUi.STATE);
        Random rnd = new Random(20261219L);
        int cases = 0;
        for (int t = 0; t < 400; t++) {
            int w = 1 + rnd.nextInt(97), h = 1 + rnd.nextInt(61);
            int x0 = rnd.nextInt(40) - 8, y0 = rnd.nextInt(40) - 8;
            int[] px = new int[w * h];
            for (int i = 0; i < px.length; i++) {
                int a = rnd.nextInt(4) == 0 ? 0 : (rnd.nextInt(3) == 0 ? 255 : rnd.nextInt(256));
                px[i] = a << 24 | (rnd.nextInt() & 0xffffff);
            }
            if (t % 7 == 0) Arrays.fill(px, 0, Math.min(px.length, 5), 0xffffffff);
            int dim = 1 + rnd.nextInt(255);
            int bg = 0xff000000 | (rnd.nextInt() & 0xffffff);
            int[] j = px.clone(), c = px.clone();
            Dither.nativeOn = false;
            Dither.dim(j, j.length, dim, bg);
            Dither.to4bit(j, w, h, x0, y0);
            Dither.nativeOn = true;
            Dither.dim(c, c.length, dim, bg);
            Dither.to4bit(c, w, h, x0, y0);
            if (!Arrays.equals(j, c)) {
                for (int i = 0; i < j.length; i++) {
                    if (j[i] != c[i]) {
                        throw new AssertionError("case " + t + " pixel " + i + ": java " + Integer.toHexString(j[i])
                                + " C " + Integer.toHexString(c[i]) + " from " + Integer.toHexString(px[i]));
                    }
                }
            }
            cases++;
        }
        System.out.println("dither + fade: " + cases + " of " + cases + " cases the same pixels as Java");
    }
}
