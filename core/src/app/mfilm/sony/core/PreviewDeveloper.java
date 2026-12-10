package app.mfilm.sony.core;

import java.io.BufferedInputStream;
import java.io.IOException;
import java.io.InputStream;

/**
 * Develops an ARW2 file into a downscaled sRGB image by averaging Bayer quads.
 * Streams the raw data, so memory is only the row buffers plus whatever the
 * {@link RowSink} keeps. This is a probe developer, not the M-Film film look.
 */
public final class PreviewDeveloper {
    /** Receives finished output rows (ARGB 0xffRRGGBB). */
    public interface RowSink {
        void begin(int width, int height) throws IOException;

        void row(int y, int[] argb, int width) throws IOException;
    }

    /** Timing and stats of one run, in milliseconds. */
    public static final class Result {
        public int outWidth;
        public int outHeight;
        public long decodeMs;
        public long totalMs;
        public long rawRowsRead;
    }

    private PreviewDeveloper() {
    }

    /**
     * @param raw   stream positioned at {@code info.dataOffset}
     * @param scale output = crop / scale, scale must be an even number (2, 4, 6 ...)
     */
    public static Result develop(InputStream raw, ArwInfo info, int scale, RowSink sink) throws IOException {
        if (!info.isArw2()) throw new IOException("only ARW2 compressed raw is supported, got compression " + info.compression);
        if (scale < 2 || (scale & 1) != 0) throw new IllegalArgumentException("scale must be even");
        long t0 = System.currentTimeMillis();
        long decodeNs = 0;

        int q = scale / 2; // Bayer quads per output pixel, each axis
        int cropL = info.cropLeft & ~1;
        int cropT = info.cropTop & ~1;
        int outW = Math.min(info.cropWidth, info.rawWidth - cropL) / scale;
        int outH = Math.min(info.cropHeight, info.rawHeight - cropT) / scale;

        int black = info.black();
        float range = info.white() - black;
        float wbR = 1f, wbB = 1f;
        if (info.wbRggb != null && info.wbRggb[1] > 0) {
            wbR = info.wbRggb[0] / (float) info.wbRggb[1];
            wbB = info.wbRggb[3] / (float) info.wbRggb[1];
        }
        float[] m = CameraColor.rgbCam(CameraColor.camXyzFor(info.model));
        int[] gamma = srgbLut(4096);

        Arw2Decoder dec = new Arw2Decoder(info.rawWidth, info.curve);
        int[] row0 = new int[info.rawWidth];
        int[] row1 = new int[info.rawWidth];
        long[] acc = new long[outW * 3];
        int[] out = new int[outW];
        InputStream in = raw instanceof BufferedInputStream ? raw : new BufferedInputStream(raw, 1 << 16);

        sink.begin(outW, outH);
        Result res = new Result();
        res.outWidth = outW;
        res.outHeight = outH;

        // Skip rows above the crop.
        for (int r = 0; r < cropT; r++) {
            long s = System.nanoTime();
            dec.readRow(in, row0);
            decodeNs += System.nanoTime() - s;
            res.rawRowsRead++;
        }

        float norm = 1f / (q * q) / range;
        for (int y = 0; y < outH; y++) {
            java.util.Arrays.fill(acc, 0);
            for (int k = 0; k < q; k++) {
                long s = System.nanoTime();
                dec.readRow(in, row0);
                dec.readRow(in, row1);
                decodeNs += System.nanoTime() - s;
                res.rawRowsRead += 2;
                for (int x = 0, a = 0; x < outW; x++, a += 3) {
                    int c = cropL + x * scale;
                    for (int j = 0; j < q; j++, c += 2) {
                        acc[a] += row0[c];                       // R
                        acc[a + 1] += row0[c + 1] + row1[c];     // G + G
                        acc[a + 2] += row1[c + 1];               // B
                    }
                }
            }
            for (int x = 0, a = 0; x < outW; x++, a += 3) {
                float r = (acc[a] - (float) black * q * q) * norm * wbR;
                float g = (acc[a + 1] * 0.5f - (float) black * q * q) * norm;
                float b = (acc[a + 2] - (float) black * q * q) * norm * wbB;
                r = clamp01(r);
                g = clamp01(g);
                b = clamp01(b);
                float or = m[0] * r + m[1] * g + m[2] * b;
                float og = m[3] * r + m[4] * g + m[5] * b;
                float ob = m[6] * r + m[7] * g + m[8] * b;
                out[x] = 0xff000000
                        | gamma[(int) (clamp01(or) * 4095f)] << 16
                        | gamma[(int) (clamp01(og) * 4095f)] << 8
                        | gamma[(int) (clamp01(ob) * 4095f)];
            }
            sink.row(y, out, outW);
        }
        res.decodeMs = decodeNs / 1000000L;
        res.totalMs = System.currentTimeMillis() - t0;
        return res;
    }

    private static float clamp01(float v) {
        return v < 0f ? 0f : (v > 1f ? 1f : v);
    }

    static int[] srgbLut(int n) {
        int[] lut = new int[n];
        for (int i = 0; i < n; i++) {
            double v = i / (double) (n - 1);
            double s = v <= 0.0031308 ? 12.92 * v : 1.055 * Math.pow(v, 1 / 2.4) - 0.055;
            lut[i] = (int) Math.round(Math.max(0, Math.min(1, s)) * 255);
        }
        return lut;
    }
}
