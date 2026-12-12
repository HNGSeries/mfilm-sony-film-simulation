package app.mfilm.sony.dark;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.RandomAccessFile;

import app.mfilm.sony.core.Arw2Decoder;
import app.mfilm.sony.core.ArwInfo;
import app.mfilm.sony.core.ArwParser;
import app.mfilm.sony.core.ByteSource;
import app.mfilm.sony.core.CameraColor;

/**
 * Develops one ARW frame into a JPEG print with a film stock's look, in the camera.
 *
 * It follows the steps the Magic Lantern build and Darkrooms share (ml-dev/DEVELOPING.md in the Canon
 * repository), so a roll developed here comes out like the same roll developed on the desktop:
 * black and white level, the frame's own white balance, camera colour to linear sRGB, the scanner's
 * exposure from the frame's key (negative film) or one stop (slide film), a slight vignette, the glow
 * round highlights, the stock's colour table read through Cineon code and a tetrahedron, grain strongest
 * in the mid tones, and a 4:2:0 JPEG at quality 92.
 *
 * Not carried over in this first version: the search for where a frame's highlights clip (a Sony ARW's
 * white level does not move with ISO the way a Canon's does, so the level in the file is used), and the
 * grain is a plainer drawing than Darkrooms' fitted taps (same strength and tone weight, simpler clump).
 *
 * The frame is read twice and never held whole: once coarsely (two raw rows in every eight) for the key,
 * the glow and a small preview, then fully, a band of 16 print rows at a time, straight into the JPEG.
 * Peak memory is about 3 MB whatever the print size, inside the camera's 24 MB Java heap.
 */
public final class FilmDeveloper {
    public static final int GRID = 33;
    public static final int LUT_HEADER = 8;
    public static final int LUT_BYTES = GRID * GRID * GRID * 3;

    public static final int STAGE_READING = 0;
    public static final int STAGE_DEVELOPING = 1;
    public static final int STAGE_DONE = 2;

    private static final float CIN_BLACK = 0.0108f;
    private static final int GW = 180;
    private static final int GH = 120;
    /** Grain's weight over the print's tones, in 1/256, every 32 levels (measured on Darkrooms' prints). */
    private static final int[] GRAIN_W = {0, 139, 223, 247, 253, 246, 203, 116, 0};

    /** Told how far along the frame is, and asked whether to stop. Called on the developing thread. */
    public interface Watcher {
        void progress(int stage, int permille);

        boolean cancelled();

        /** The whole frame, small and already in the film's colour, once the first reading is done. */
        void preview(int[] argb, int width, int height);
    }

    public static final class Options {
        /** Print size: the sensor's pixels scale by scale (2 = half each way, 4 = a quarter). Even. */
        public int scale = 2;
        public boolean grain = true;
        /** "2026-12-12 ..." to print the day in the corner, or null. */
        public String stamp;
        public int quality = 92;
        public long seed = 1;
    }

    public static final class Result {
        public int width;
        public int height;
        public float ev;
        public long readMs;
        public long totalMs;
    }

    public static final class Cancelled extends IOException {
        private static final long serialVersionUID = 1L;

        Cancelled() {
            super("cancelled");
        }
    }

    private FilmDeveloper() {
    }

    /** The table's 33 x 33 x 33 RGB bytes from a LOOKnn.LUT stream ("FOL1", a hash, then the bytes). */
    public static byte[] readLut(InputStream in) throws IOException {
        byte[] head = new byte[LUT_HEADER];
        readFully(in, head, head.length);
        if (head[0] != 'F' || head[1] != 'O' || head[2] != 'L' || head[3] != '1') {
            throw new IOException("not a film table");
        }
        byte[] lut = new byte[LUT_BYTES];
        readFully(in, lut, lut.length);
        return lut;
    }

    private static void readFully(InputStream in, byte[] b, int n) throws IOException {
        int got = 0;
        while (got < n) {
            int r = in.read(b, got, n - got);
            if (r < 0) throw new IOException("short film table");
            got += r;
        }
    }

    private static void skipFully(InputStream in, long n) throws IOException {
        while (n > 0) {
            long s = in.skip(n);
            if (s <= 0) {
                if (in.read() < 0) throw new IOException("unexpected end of raw data");
                s = 1;
            }
            n -= s;
        }
    }

    private static InputStream openRaw(File arw, ArwInfo info) throws IOException {
        InputStream in = new BufferedInputStream(new FileInputStream(arw), 1 << 16);
        skipFully(in, info.dataOffset);
        return in;
    }

    /** Reads the frame's header only (size, model, orientation). */
    public static ArwInfo info(File arw) throws IOException {
        RandomAccessFile raf = new RandomAccessFile(arw, "r");
        try {
            return ArwParser.parse(new ByteSource.FileSource(raf));
        } finally {
            raf.close();
        }
    }

    /**
     * Develops arw into out (written as out + ".TMP" first, then renamed, so a print that exists is whole).
     * lut: the stock's table from {@link #readLut}.
     */
    public static Result develop(File arw, File out, FilmLook look, byte[] lut, Options o, Watcher w)
            throws IOException {
        long t0 = System.currentTimeMillis();
        ArwInfo info = info(arw);
        if (!info.isArw2()) throw new IOException("only ARW2 compressed raw is supported");
        int scale = o.scale < 2 ? 2 : (o.scale & ~1);
        final int rawW = info.rawWidth;
        final int cropL = info.cropLeft & ~1;
        final int cropT = info.cropTop & ~1;
        final int cropW = Math.min(info.cropWidth, rawW - cropL);
        final int cropH = Math.min(info.cropHeight, info.rawHeight - cropT);
        final int black = info.black();
        final int range = Math.max(1, info.white() - black);
        int wbR = 1024, wbB = 1024;
        if (info.wbRggb != null && info.wbRggb[1] > 0) {
            wbR = (int) (1024L * info.wbRggb[0] / info.wbRggb[1]);
            wbB = (int) (1024L * info.wbRggb[3] / info.wbRggb[1]);
        }
        float[] mf = CameraColor.rgbCam(CameraColor.camXyzFor(info.model));
        final int[] m = new int[9];
        for (int i = 0; i < 9; i++) m[i] = Math.round(mf[i] * 4096f);
        // a blown pixel has all three colours at the clip and is neutral
        int clip = 4096;
        int least = Math.min(1024, Math.min(wbR, wbB));
        clip = clip * least / 1024;

        // ---------------------------------------------------------- first reading: 1/8 size, linear sRGB
        final int sw = cropW / 8;
        final int sh = cropH / 8;
        short[] small = new short[sw * sh * 3];
        Arw2Decoder dec = new Arw2Decoder(rawW, info.curve);
        int[] row0 = new int[rawW];
        int[] row1 = new int[rawW];
        InputStream in = openRaw(arw, info);
        try {
            skipFully(in, (long) rawW * cropT);
            for (int y = 0; y < sh; y++) {
                skipFully(in, (long) rawW * 2);
                dec.readRow(in, row0);
                dec.readRow(in, row1);
                skipFully(in, (long) rawW * 4);
                int si = y * sw * 3;
                for (int x = 0; x < sw; x++, si += 3) {
                    int c = cropL + x * 8;
                    int r = 0, g = 0, b = 0;
                    for (int j = 0; j < 4; j++, c += 2) {
                        r += row0[c];
                        g += row0[c + 1] + row1[c];
                        b += row1[c + 1];
                    }
                    // mean of 4 quads, less black, 4096 = white level
                    int rr = (int) ((long) (r - 4 * black) * 1024 / range);
                    int gg = (int) ((long) (g - 8 * black) * 512 / range);
                    int bb = (int) ((long) (b - 4 * black) * 1024 / range);
                    rr = rr * wbR >> 10;
                    bb = bb * wbB >> 10;
                    rr = rr < 0 ? 0 : (rr > clip ? clip : rr);
                    gg = gg < 0 ? 0 : (gg > clip ? clip : gg);
                    bb = bb < 0 ? 0 : (bb > clip ? clip : bb);
                    int lr = (m[0] * rr + m[1] * gg + m[2] * bb) >> 12;
                    int lg = (m[3] * rr + m[4] * gg + m[5] * bb) >> 12;
                    int lb = (m[6] * rr + m[7] * gg + m[8] * bb) >> 12;
                    small[si] = (short) (lr < 0 ? 0 : (lr > clip ? clip : lr));
                    small[si + 1] = (short) (lg < 0 ? 0 : (lg > clip ? clip : lg));
                    small[si + 2] = (short) (lb < 0 ? 0 : (lb > clip ? clip : lb));
                }
                if ((y & 15) == 0) {
                    if (w != null) {
                        if (w.cancelled()) throw new Cancelled();
                        w.progress(STAGE_READING, y * 1000 / sh);
                    }
                }
            }
        } finally {
            in.close();
        }

        // ---------------------------------------------------------- the scanner's exposure
        float ev = 1f;
        if (!look.slide) {
            double sum = 0;
            int n = 0;
            for (int y = 0; y < sh; y += 4) {
                for (int x = 0; x < sw; x += 4) {
                    int si = (y * sw + x) * 3;
                    int l = (871 * small[si] + 2929 * small[si + 1] + 296 * small[si + 2]) >> 12;
                    if (l > 4096) l = 4096;
                    sum += Math.log(l / 4096.0 + 0.0001);
                    n++;
                }
            }
            double key = Math.exp(sum / Math.max(1, n));
            ev = (float) (Math.log(0.11 / key) / Math.log(2));
            if (ev < -2f) ev = -2f;
            if (ev > 3.5f) ev = 3.5f;
        }
        final int gain = (int) Math.min(65536f * 4f, Math.pow(2, ev + look.ev) * 4096.0);

        // ---------------------------------------------------------- the glow's grid
        int[] glow = null;
        final int thr = (int) (look.halThr * 4096f);
        if (look.halation > 0f) {
            glow = new int[GW * GH];
            int[] cnt = new int[GW * GH];
            for (int y = 0; y < sh; y++) {
                int gy = y * GH / sh;
                for (int x = 0; x < sw; x++) {
                    int si = (y * sw + x) * 3;
                    int l = expose(871 * small[si] + 2929 * small[si + 1] + 296 * small[si + 2] >> 12, gain);
                    int gi = gy * GW + x * GW / sw;
                    if (l > thr) glow[gi] += l - thr;
                    cnt[gi]++;
                }
            }
            for (int i = 0; i < glow.length; i++) glow[i] = cnt[i] > 0 ? glow[i] / cnt[i] : 0;
            blurGrid(glow);
        }
        final int[] hal = {
            (int) (look.halation * look.halR * 256f), (int) (look.halation * look.halG * 256f),
            (int) (look.halation * look.halB * 256f)};

        final short[] cin = cineonTable();

        // ---------------------------------------------------------- a small preview in the film's colour
        if (w != null) {
            int pw = sw / 2, ph = sh / 2;
            int[] pv = new int[pw * ph];
            for (int y = 0; y < ph; y++) {
                for (int x = 0; x < pw; x++) {
                    int si = (y * 2 * sw + x * 2) * 3;
                    pv[y * pw + x] = 0xff000000 | lookup(lut,
                            cin[cinIndex(expose(small[si], gain))], cin[cinIndex(expose(small[si + 1], gain))],
                            cin[cinIndex(expose(small[si + 2], gain))]);
                }
            }
            w.preview(pv, pw, ph);
        }
        small = null;
        long tRead = System.currentTimeMillis();

        // ---------------------------------------------------------- second reading: the print
        final int q = scale / 2;
        final int outW = cropW / scale;
        final int outH = cropH / scale;
        final int norm = q * q;
        int[] acc = new int[outW * 3];
        int[] band = new int[outW * 16];
        int[] vx = new int[outW];
        for (int x = 0; x < outW; x++) {
            float fx = (x + 0.5f) * 2f / outW - 1f;
            vx[x] = (int) (0.06f * fx * fx * 4096f);
        }
        // where each print column falls on the glow grid: the cell and the next one's weight in 1/8
        byte[] gcell = new byte[outW];
        byte[] gfrac = new byte[outW];
        for (int x = 0; x < outW; x++) {
            float g = (x + 0.5f) * GW / outW - 0.5f;
            int c = (int) Math.floor(g);
            int f = (int) ((g - c) * 8f);
            if (c < 0) {
                c = 0;
                f = 0;
            }
            if (c >= GW - 1) {
                c = GW - 2;
                f = 8;
            }
            gcell[x] = (byte) c;
            gfrac[x] = (byte) f;
        }
        int[] grow = new int[GW];
        boolean[][] stamp = o.stamp != null ? stampMask(o.stamp, outW, outH) : null;
        int stampX0 = 0, stampY0 = 0;
        if (stamp != null) {
            stampX0 = outW - stamp[0].length - outW * 4 / 100;
            stampY0 = outH - stamp.length - outH * 5 / 100;
        }

        // grain
        float resolve = scale <= 2 ? 1f : 2f / scale;
        final int grainS = o.grain ? (int) (look.grain * 255f * 1.7320508f * resolve * 256f) : 0;
        float clump = look.grainSize * 2f / scale;
        float k = scale <= 2 ? Math.max(0f, Math.min(0.8f, (clump - 0.2f) * 1.2f)) : 0f;
        final int kq = (int) (k * 256f);
        final int knorm = (int) (256.0 / Math.sqrt(1.0 + 2.0 * k * k));
        final boolean mono = look.mono;
        short[] up = new short[outW * 4];        // the row above's draws: shared, r, g, b
        int seed = (int) (o.seed * 0x9E3779B9L) | 1;

        File tmp = new File(out.getParentFile(), tmpName(out.getName()));
        File dir = out.getParentFile();
        if (dir != null && !dir.isDirectory() && !dir.mkdirs()) throw new IOException("cannot create " + dir);
        in = openRaw(arw, info);
        BufferedOutputStream os = new BufferedOutputStream(new FileOutputStream(tmp), 1 << 16);
        boolean ok = false;
        try {
            JpegWriter jw = new JpegWriter(os, outW, outH, o.quality, info.orientation);
            skipFully(in, (long) rawW * cropT);
            for (int y = 0; y < outH; y++) {
                java.util.Arrays.fill(acc, 0);
                for (int kk = 0; kk < q; kk++) {
                    dec.readRow(in, row0);
                    dec.readRow(in, row1);
                    for (int x = 0, a = 0; x < outW; x++, a += 3) {
                        int c = cropL + x * scale;
                        int r = 0, g = 0, b = 0;
                        for (int j = 0; j < q; j++, c += 2) {
                            r += row0[c];
                            g += row0[c + 1] + row1[c];
                            b += row1[c + 1];
                        }
                        acc[a] += r;
                        acc[a + 1] += g;
                        acc[a + 2] += b;
                    }
                }
                // this row's place on the glow grid
                if (glow != null) {
                    float g = (y + 0.5f) * GH / outH - 0.5f;
                    int c = (int) Math.floor(g);
                    int f = (int) ((g - c) * 8f);
                    if (c < 0) {
                        c = 0;
                        f = 0;
                    }
                    if (c >= GH - 1) {
                        c = GH - 2;
                        f = 8;
                    }
                    for (int i = 0; i < GW; i++) {
                        grow[i] = (glow[c * GW + i] * (8 - f) + glow[(c + 1) * GW + i] * f) >> 3;
                    }
                }
                float fy = (y + 0.5f) * 2f / outH - 1f;
                int vy = 4096 - (int) (0.06f * fy * fy * 4096f);
                int bi = (y & 15) * outW;
                boolean[] srow = stamp != null && y >= stampY0 && y < stampY0 + stamp.length ? stamp[y - stampY0] : null;
                int left = 0, leftR = 0, leftG = 0, leftB = 0;
                for (int x = 0, a = 0; x < outW; x++, a += 3) {
                    int rr = (int) ((long) (acc[a] - norm * black) * 4096 / ((long) norm * range));
                    int gg = (int) ((long) (acc[a + 1] - 2 * norm * black) * 2048 / ((long) norm * range));
                    int bb = (int) ((long) (acc[a + 2] - norm * black) * 4096 / ((long) norm * range));
                    rr = rr * wbR >> 10;
                    bb = bb * wbB >> 10;
                    rr = rr < 0 ? 0 : (rr > clip ? clip : rr);
                    gg = gg < 0 ? 0 : (gg > clip ? clip : gg);
                    bb = bb < 0 ? 0 : (bb > clip ? clip : bb);
                    int lr = (m[0] * rr + m[1] * gg + m[2] * bb) >> 12;
                    int lg = (m[3] * rr + m[4] * gg + m[5] * bb) >> 12;
                    int lb = (m[6] * rr + m[7] * gg + m[8] * bb) >> 12;
                    lr = expose(lr < 0 ? 0 : (lr > clip ? clip : lr), gain);
                    lg = expose(lg < 0 ? 0 : (lg > clip ? clip : lg), gain);
                    lb = expose(lb < 0 ? 0 : (lb > clip ? clip : lb), gain);
                    int vig = vy - vx[x];
                    int pr, pg, pb;
                    if (glow != null) {
                        int ga = gcell[x] & 0xff, gf = gfrac[x];
                        int gl = (grow[ga] * (8 - gf) + grow[ga + 1] * gf) >> 3;
                        int own = ((871 * lr + 2929 * lg + 296 * lb) >> 12) - thr;
                        if (own > 0) {
                            gl -= own;
                            if (gl < 0) gl = 0;
                        }
                        pr = ((lr * vig) >> 12) + ((gl * hal[0]) >> 8);
                        pg = ((lg * vig) >> 12) + ((gl * hal[1]) >> 8);
                        pb = ((lb * vig) >> 12) + ((gl * hal[2]) >> 8);
                    } else {
                        pr = (lr * vig) >> 12;
                        pg = (lg * vig) >> 12;
                        pb = (lb * vig) >> 12;
                    }
                    int rgb = lookup(lut, cin[cinIndex(pr)], cin[cinIndex(pg)], cin[cinIndex(pb)]);
                    if (grainS != 0) {
                        int cr = (rgb >> 16) & 0xff, cg = (rgb >> 8) & 0xff, cb = rgb & 0xff;
                        int l = (77 * cr + 150 * cg + 29 * cb) >> 8;
                        int li = l >> 5, lf = l & 31;
                        int wgt = (GRAIN_W[li] * (32 - lf) + GRAIN_W[li + 1] * lf) >> 5;       // 0..256
                        int amp = grainS * wgt >> 8;                                           // strength x256
                        seed ^= seed << 13;
                        seed ^= seed >>> 17;
                        seed ^= seed << 5;
                        int ns = (seed >> 21);                                                 // -1024..1023
                        int u4 = x * 4;
                        int sShared = ((ns + ((kq * (left + up[u4])) >> 8)) * knorm) >> 8;
                        left = ns;
                        up[u4] = (short) ns;
                        if (mono) {
                            int dlt = (sShared * amp) >> 18;
                            cr += dlt;
                            cg += dlt;
                            cb += dlt;
                        } else {
                            seed ^= seed << 13;
                            seed ^= seed >>> 17;
                            seed ^= seed << 5;
                            int n1 = (seed >> 21), n2 = ((seed << 11) >> 21), n3 = ((seed << 5) >> 21);
                            int s1 = ((n1 + ((kq * (leftR + up[u4 + 1])) >> 8)) * knorm) >> 8;
                            int s2 = ((n2 + ((kq * (leftG + up[u4 + 2])) >> 8)) * knorm) >> 8;
                            int s3 = ((n3 + ((kq * (leftB + up[u4 + 3])) >> 8)) * knorm) >> 8;
                            leftR = n1;
                            leftG = n2;
                            leftB = n3;
                            up[u4 + 1] = (short) n1;
                            up[u4 + 2] = (short) n2;
                            up[u4 + 3] = (short) n3;
                            cr += ((192 * sShared + 169 * s1 >> 8) * amp) >> 18;
                            cg += ((192 * sShared + 169 * s2 >> 8) * amp) >> 18;
                            cb += ((192 * sShared + 169 * s3 >> 8) * amp) >> 18;
                        }
                        cr = cr < 0 ? 0 : (cr > 255 ? 255 : cr);
                        cg = cg < 0 ? 0 : (cg > 255 ? 255 : cg);
                        cb = cb < 0 ? 0 : (cb > 255 ? 255 : cb);
                        rgb = cr << 16 | cg << 8 | cb;
                    }
                    if (srow != null && x >= stampX0 && x - stampX0 < srow.length && srow[x - stampX0]) {
                        // the data back's orange lamp, burnt over the picture
                        int cr = (rgb >> 16) & 0xff, cg = (rgb >> 8) & 0xff, cb = rgb & 0xff;
                        cr = cr + ((255 - cr) * 240 >> 8);
                        cg = cg + ((150 - cg) * 215 >> 8);
                        cb = cb + ((40 - cb) * 215 >> 8);
                        rgb = cr << 16 | cg << 8 | cb;
                    }
                    band[bi + x] = rgb;
                }
                if ((y & 15) == 15 || y == outH - 1) {
                    jw.writeBand(band, (y & 15) + 1);
                    if (w != null) {
                        if (w.cancelled()) throw new Cancelled();
                        w.progress(STAGE_DEVELOPING, (y + 1) * 1000 / outH);
                    }
                }
            }
            jw.finish();
            ok = true;
        } finally {
            try {
                in.close();
            } catch (IOException ignored) {
            }
            try {
                os.close();
            } catch (IOException e) {
                ok = false;
            }
            if (!ok) tmp.delete();
        }
        if (out.exists() && !out.delete()) throw new IOException("cannot replace " + out.getName());
        if (!tmp.renameTo(out)) throw new IOException("cannot rename " + tmp.getName());
        if (w != null) w.progress(STAGE_DONE, 1000);
        Result res = new Result();
        res.width = outW;
        res.height = outH;
        res.ev = ev;
        res.readMs = tRead - t0;
        res.totalMs = System.currentTimeMillis() - t0;
        return res;
    }

    /** "R001_F01.JPG" -> "R001_F01.TMP" (8.3 names only on the card). */
    static String tmpName(String name) {
        int dot = name.lastIndexOf('.');
        return (dot > 0 ? name.substring(0, dot) : name) + ".TMP";
    }

    /** Linear light (4096 = 1.0) times the scanner's gain, cut at 16. */
    private static int expose(int lin, int gain) {
        long v = (long) lin * gain >> 12;
        return v > 65535 ? 65535 : (int) v;
    }

    private static int cinIndex(int lin) {
        return lin < 4096 ? (lin < 0 ? 0 : lin) : (lin > 65535 ? 4096 + 3840 : 4096 + ((lin - 4096) >> 4));
    }

    /** Linear (4096 = 1.0, 0..4095 one by one then in steps of 16) to grid position in 1/256. */
    private static short[] cineonTable() {
        short[] t = new short[4096 + 3841];
        int max = (GRID - 1) * 256 - 1;
        for (int i = 0; i < t.length; i++) {
            float lin = (i < 4096 ? i : 4096 + (i - 4096) * 16) / 4096f;
            double x = lin * (1 - CIN_BLACK) + CIN_BLACK;
            double v = (685 + 300 * Math.log10(x)) / 1023;
            int code = v < 0 ? 0 : (v > 1 ? 65535 : (int) (v * 65535 + 0.5));
            int pos = (code * ((GRID - 1) * 256)) >> 16;
            t[i] = (short) (pos > max ? max : pos);
        }
        return t;
    }

    /** The table read through the tetrahedron the point is in; positions in 1/256 of a cell. */
    private static int lookup(byte[] lut, int pr, int pg, int pb) {
        int fr = pr & 255, fg = pg & 255, fb = pb & 255;
        int p = (((pb >> 8) * GRID + (pg >> 8)) * GRID + (pr >> 8)) * 3;
        final int R = 3, G = 3 * GRID, B = 3 * GRID * GRID;
        int o1, o2, w0, w1, w2, w3;
        if (fr >= fg) {
            if (fg >= fb) {
                o1 = R; o2 = R + G; w0 = 256 - fr; w1 = fr - fg; w2 = fg - fb; w3 = fb;
            } else if (fr >= fb) {
                o1 = R; o2 = R + B; w0 = 256 - fr; w1 = fr - fb; w2 = fb - fg; w3 = fg;
            } else {
                o1 = B; o2 = R + B; w0 = 256 - fb; w1 = fb - fr; w2 = fr - fg; w3 = fg;
            }
        } else {
            if (fb >= fg) {
                o1 = B; o2 = G + B; w0 = 256 - fb; w1 = fb - fg; w2 = fg - fr; w3 = fr;
            } else if (fb >= fr) {
                o1 = G; o2 = G + B; w0 = 256 - fg; w1 = fg - fb; w2 = fb - fr; w3 = fr;
            } else {
                o1 = G; o2 = R + G; w0 = 256 - fg; w1 = fg - fr; w2 = fr - fb; w3 = fb;
            }
        }
        final int o3 = R + G + B;
        int r = (w0 * (lut[p] & 0xff) + w1 * (lut[p + o1] & 0xff) + w2 * (lut[p + o2] & 0xff)
                + w3 * (lut[p + o3] & 0xff) + 128) >> 8;
        int g = (w0 * (lut[p + 1] & 0xff) + w1 * (lut[p + o1 + 1] & 0xff) + w2 * (lut[p + o2 + 1] & 0xff)
                + w3 * (lut[p + o3 + 1] & 0xff) + 128) >> 8;
        int b = (w0 * (lut[p + 2] & 0xff) + w1 * (lut[p + o1 + 2] & 0xff) + w2 * (lut[p + o2 + 2] & 0xff)
                + w3 * (lut[p + o3 + 2] & 0xff) + 128) >> 8;
        return r << 16 | g << 8 | b;
    }

    /** Two passes of [1 2 1] each way. */
    private static void blurGrid(int[] g) {
        int[] tmp = new int[Math.max(GW, GH)];
        for (int pass = 0; pass < 2; pass++) {
            for (int y = 0; y < GH; y++) {
                int o = y * GW;
                for (int x = 0; x < GW; x++) {
                    tmp[x] = (g[o + (x > 0 ? x - 1 : 0)] + 2 * g[o + x] + g[o + (x < GW - 1 ? x + 1 : GW - 1)]) >> 2;
                }
                System.arraycopy(tmp, 0, g, o, GW);
            }
            for (int x = 0; x < GW; x++) {
                for (int y = 0; y < GH; y++) {
                    tmp[y] = (g[(y > 0 ? y - 1 : 0) * GW + x] + 2 * g[y * GW + x]
                            + g[(y < GH - 1 ? y + 1 : GH - 1) * GW + x]) >> 2;
                }
                for (int y = 0; y < GH; y++) g[y * GW + x] = tmp[y];
            }
        }
    }

    // ---------------------------------------------------------------- the date in the corner

    // seven segments a..g as bits 0..6, for 0..9
    private static final int[] SEG = {0x3f, 0x06, 0x5b, 0x4f, 0x66, 0x6d, 0x7d, 0x07, 0x7f, 0x6f};

    /** "'26 12 12" from "2026-12-12 ...", as a seven-segment mask sized for the print; null if unreadable. */
    static boolean[][] stampMask(String when, int outW, int outH) {
        if (when == null || when.length() < 10) return null;
        int[] d = new int[6];
        int[] at = {2, 3, 5, 6, 8, 9};
        for (int i = 0; i < 6; i++) {
            char c = when.charAt(at[i]);
            if (c < '0' || c > '9') return null;
            d[i] = c - '0';
        }
        int h = Math.max(14, outH * 30 / 1000);          // digit height
        int dw = h * 55 / 100;                           // digit width
        int t = Math.max(2, h / 8);                      // segment thickness
        int gap = Math.max(2, h / 5);
        int space = dw * 70 / 100;
        int tick = t * 2;
        int w = tick + gap + 6 * dw + 5 * gap + 2 * space;
        boolean[][] mk = new boolean[h][w];
        // the apostrophe
        for (int y = 0; y < h / 4; y++) for (int x = 0; x < t; x++) mk[y][x + t / 2] = true;
        int x0 = tick + gap;
        for (int i = 0; i < 6; i++) {
            int s = SEG[d[i]];
            int half = h / 2;
            if ((s & 1) != 0) seg(mk, x0 + 1, 0, dw - 2, t);
            if ((s & 2) != 0) seg(mk, x0 + dw - t, 1, t, half - 1);
            if ((s & 4) != 0) seg(mk, x0 + dw - t, half + 1, t, h - half - 2);
            if ((s & 8) != 0) seg(mk, x0 + 1, h - t, dw - 2, t);
            if ((s & 16) != 0) seg(mk, x0, half + 1, t, h - half - 2);
            if ((s & 32) != 0) seg(mk, x0, 1, t, half - 1);
            if ((s & 64) != 0) seg(mk, x0 + 1, half - t / 2, dw - 2, t);
            x0 += dw + gap + ((i & 1) == 1 ? space : 0);
        }
        return mk;
    }

    private static void seg(boolean[][] mk, int x, int y, int w, int h) {
        for (int j = y; j < y + h && j < mk.length; j++) {
            for (int i = x; i < x + w && i < mk[0].length; i++) {
                if (j >= 0 && i >= 0) mk[j][i] = true;
            }
        }
    }
}
