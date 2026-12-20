package app.mfilm.sony.dark;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.RandomAccessFile;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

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
    public static final int MAX_THREADS = 4;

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
        /** How many threads develop the bands: 0 for one a processor core, up to {@link #MAX_THREADS}. */
        public int threads;
        /** Develop the bands with the C library when it is there (same print byte for byte, much faster). */
        public boolean useNative = true;
    }

    /** "mfilmdev 1 arm neon=off" when the C darkroom loaded, else why not. */
    public static String nativeState() {
        return NativeDev.STATE;
    }

    public static final class Result {
        public int width;
        public int height;
        public float ev;
        /** The first reading, and the whole frame, by the clock. */
        public long readMs;
        public long totalMs;
        /** The second reading by parts: card reads and writes by the clock; the rest summed over the threads. */
        public long ioMs;
        public long decodeMs;
        public long pixelMs;
        public long jpegMs;
        public int threads;
        /** True when the bands were developed by the C library. */
        public boolean nativeUsed;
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

    /**
     * Small rows ya..yb of the first reading, decoded in C a few at a time. Only the two raw rows of each sixteen
     * are read from the card (a seek past the rest, not a buffered stream that reads most of it anyway).
     */
    private static void readSmallNative(File arw, ArwInfo fi, long job, int rawW, int cropT, int sw, int ya,
                                        int yb, short[] small) throws IOException {
        final int chunk = 16;
        byte[] buf = new byte[chunk * 2 * rawW];
        RandomAccessFile raf = new RandomAccessFile(arw, "r");
        try {
            for (int y = ya; y < yb; ) {
                int n = Math.min(chunk, yb - y);
                for (int k = 0; k < n; k++) {
                    raf.seek(fi.dataOffset + (long) rawW * (cropT + 16L * (y + k) + 6));
                    raf.readFully(buf, k * 2 * rawW, 2 * rawW);
                }
                int e = NativeDev.smallRun(job, buf, n, sw, small, y * sw * 3);
                if (e == -1) throw new OutOfMemoryError("native first reading");
                if (e != 0) throw new IOException("native first reading failed: " + e);
                y += n;
            }
        } finally {
            raf.close();
        }
    }

    private static InputStream openRaw(File arw, ArwInfo info) throws IOException {
        InputStream in = new BufferedInputStream(new FileInputStream(arw), 1 << 16);
        skipFully(in, info.dataOffset);
        return in;
    }

    /**
     * A JPEG frame to develop when there is no RAW: the HX and WX zooms, which shoot JPEG only, or a frame
     * shot with the camera set to JPEG. The camera reads it (BitmapRegionDecoder); a computer test uses ImageIO.
     */
    public interface RgbSource {
        int width();

        int height();

        /** The EXIF Orientation to record in the print (1 = none). */
        int orientation();

        /**
         * Rows y .. y + rows - 1 of the frame at 1/sample each way, as 0xRRGGBB, outW to a row, into out
         * (rows / sample rows). sample is 2, 4, 8 ...
         */
        void read(int y, int rows, int sample, int[] out, int outW) throws IOException;
    }

    /**
     * A camera JPEG's byte to linear light, 4096 = white: sRGB made linear, then taken to the power 0.72 to
     * undo most of the contrast the camera's own tone curve adds. 0.72 is what brought JPEG prints closest to
     * the RAW prints of the same frames (a5000 _DSC5509-5511, 5517, Portra 400, Small: mean difference 8 of
     * 255 a channel, against 15 with plain sRGB).
     */
    static short[] srgbToLinear() {
        short[] t = new short[256];
        for (int v = 0; v < 256; v++) {
            double c = v / 255.0;
            double l = c <= 0.04045 ? c / 12.92 : Math.pow((c + 0.055) / 1.055, 2.4);
            t[v] = (short) Math.round(Math.pow(l, 0.72) * 4096.0);
        }
        return t;
    }

    /**
     * Develops a JPEG frame into out the way {@link #develop} develops a RAW one: the same exposure, glow,
     * colour table, grain and date stamp, from the camera's own colours made linear again. A JPEG holds less
     * than a RAW (the camera's tone curve and clipped highlights stay in it), so its prints have less room in
     * the highlights. In Java, one band after another (the decoder reads one region at a time).
     */
    public static Result developJpeg(RgbSource src, File out, FilmLook look, byte[] lut, Options o, Watcher w)
            throws IOException {
        long t0 = System.currentTimeMillis();
        final int fw = src.width(), fh = src.height();
        if (fw < 64 || fh < 64) throw new IOException("JPEG too small: " + fw + "x" + fh);
        int scale = o.scale < 2 ? 2 : (o.scale & ~1);
        final int outW = fw / scale, outH = fh / scale;
        final Job j = new Job();
        final short[] lin = srgbToLinear();
        j.jpgLin = lin;
        j.m[0] = 4096;
        j.m[4] = 4096;
        j.m[8] = 4096;
        j.clip = 4096;
        j.scale = scale;
        j.q = 1;
        j.norm = 1;
        j.shift = 0;

        // first reading: 1/8 wide, 1/16 high, as for a RAW frame
        final int sw = fw / 8, sh = fh / 16;
        int[] eighth = new int[sw * (fh / 8)];
        src.read(0, (fh / 8) * 8, 8, eighth, sw);
        final short[] small = new short[sw * sh * 3];
        for (int y = 0; y < sh; y++) {
            for (int x = 0; x < sw; x++) {
                int p = eighth[(2 * y) * sw + x];
                int si = (y * sw + x) * 3;
                small[si] = lin[(p >> 16) & 0xff];
                small[si + 1] = lin[(p >> 8) & 0xff];
                small[si + 2] = lin[p & 0xff];
            }
        }
        eighth = null;
        if (w != null) {
            if (w.cancelled()) throw new Cancelled();
            w.progress(STAGE_READING, 1000);
        }
        float ev = lookStage(j, small, sw, sh, look, lut, o, w, outW, outH, scale);
        long tRead = System.currentTimeMillis();

        final int bands = (outH + 15) / 16;
        File tmp = new File(out.getParentFile(), tmpName(out.getName()));
        File dir = out.getParentFile();
        if (dir != null && !dir.isDirectory() && !dir.mkdirs()) throw new IOException("cannot create " + dir);
        BufferedOutputStream os = new BufferedOutputStream(new FileOutputStream(tmp), 1 << 16);
        boolean ok = false;
        long nsIo = 0;
        BandTask task;
        try {
            JpegWriter jw = new JpegWriter(os, outW, outH, o.quality, src.orientation());
            task = new BandTask(j, jw.newBand());
            for (int b = 0; b < bands; b++) {
                int rows = Math.min(16, outH - b * 16);
                long ti = System.nanoTime();
                src.read(b * 16 * scale, rows * scale, scale, task.pix, outW);
                task.nsDecode += System.nanoTime() - ti;
                task.set(null, b);
                task.run();
                ti = System.nanoTime();
                jw.writeSegment(task.data(), task.jpegLen, task.rows);
                nsIo += System.nanoTime() - ti;
                if (w != null) {
                    if (w.cancelled()) throw new Cancelled();
                    w.progress(STAGE_DEVELOPING, Math.min(1000, (b + 1) * 16 * 1000 / outH));
                }
            }
            jw.finish();
            ok = true;
        } finally {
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
        res.threads = 1;
        res.readMs = tRead - t0;
        res.totalMs = System.currentTimeMillis() - t0;
        res.ioMs = nsIo / 1000000L;
        res.decodeMs = task.nsDecode / 1000000L;
        res.pixelMs = task.nsPixel / 1000000L;
        res.jpegMs = task.nsJpeg / 1000000L;
        return res;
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
        int threads = o.threads > 0 ? o.threads : Runtime.getRuntime().availableProcessors();
        threads = threads < 1 ? 1 : (threads > MAX_THREADS ? MAX_THREADS : threads);
        ExecutorService pool = threads > 1 ? Executors.newFixedThreadPool(threads) : null;
        try {
            return develop(arw, out, look, lut, o, w, threads, pool);
        } finally {
            if (pool != null) {
                pool.shutdownNow();
                try {
                    pool.awaitTermination(20, TimeUnit.SECONDS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }
        }
    }

    private static Result develop(final File arw, File out, FilmLook look, byte[] lut, Options o, Watcher w,
                                  int threads, ExecutorService pool) throws IOException {
        long t0 = System.currentTimeMillis();
        ArwInfo info = info(arw);
        if (!info.isArw2()) throw new IOException("only ARW2 compressed raw is supported");
        final Job j = new Job();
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
        final int[] m = j.m;
        for (int i = 0; i < 9; i++) m[i] = Math.round(mf[i] * 4096f);
        // a blown pixel has all three colours at the clip and is neutral
        int least = Math.min(1024, Math.min(wbR, wbB));
        final int clip = 4096 * least / 1024;

        // The raw value (or the sum of the two greens) to white-balanced light, 4096 = the white level:
        // a table, because the camera's processor divides very slowly.
        int top = 0;
        for (int i = 0; i < info.curve.length; i++) top = Math.max(top, info.curve[i]);
        final short[] tabR = new short[top + 1];
        final short[] tabB = new short[top + 1];
        final short[] tabG = new short[2 * top + 1];
        for (int v = 0; v <= top; v++) {
            long lin = (long) (v - black) * 4096 / range;
            long r = lin * wbR >> 10, b = lin * wbB >> 10;
            tabR[v] = (short) (r < 0 ? 0 : (r > clip ? clip : r));
            tabB[v] = (short) (b < 0 ? 0 : (b > clip ? clip : b));
        }
        for (int v = 0; v <= 2 * top; v++) {
            long g = (long) (v - 2 * black) * 2048 / range;
            tabG[v] = (short) (g < 0 ? 0 : (g > clip ? clip : g));
        }

        // ---------------------------------------------------------- first reading: 1/8 wide, 1/16 high
        // Two raw rows in every sixteen: enough for the frame's key, the glow and the small preview.
        final int sw = cropW / 8;
        final int sh = cropH / 16;
        final short[] small = new short[sw * sh * 3];
        if (w != null) {
            if (w.cancelled()) throw new Cancelled();
            w.progress(STAGE_READING, 0);
        }
        // in C when the library is there: the two rows of each sixteen are read here and decoded there
        long sJob = 0L;
        if (o.useNative && NativeDev.OK) {
            int[] sv = new int[12];
            sv[0] = rawW;
            sv[1] = cropL;
            sv[2] = clip;
            System.arraycopy(m, 0, sv, 3, 9);
            sJob = NativeDev.smallNew(sv, info.curve, tabR, tabG, tabB);
            if (sJob == 0L) throw new OutOfMemoryError("native first reading");
        }
        final long smallJob = sJob;
        Future<?>[] sFut = null;
        try {
            final int parts = Math.min(threads, sh);
            final ArwInfo fi = info;
            Future<?>[] fut = new Future<?>[parts];
            sFut = fut;
            for (int i = 0; i < parts; i++) {
                final int ya = sh * i / parts, yb = sh * (i + 1) / parts;
                Callable<Void> part = new Callable<Void>() {
                    public Void call() throws IOException {
                        if (smallJob != 0L) {
                            readSmallNative(arw, fi, smallJob, rawW, cropT, sw, ya, yb, small);
                            return null;
                        }
                        Arw2Decoder dec = new Arw2Decoder(rawW, fi.curve);
                        int[] row0 = new int[rawW];
                        int[] row1 = new int[rawW];
                        InputStream in = openRaw(arw, fi);
                        try {
                            skipFully(in, (long) rawW * (cropT + 16L * ya));
                            for (int y = ya; y < yb; y++) {
                                skipFully(in, (long) rawW * 6);
                                dec.readRow(in, row0);
                                dec.readRow(in, row1);
                                skipFully(in, (long) rawW * 8);
                                int si = y * sw * 3;
                                for (int x = 0; x < sw; x++, si += 3) {
                                    int c = cropL + x * 8;
                                    int r = 0, g = 0, b = 0;
                                    for (int k = 0; k < 4; k++, c += 2) {
                                        r += row0[c];
                                        g += row0[c + 1] + row1[c];
                                        b += row1[c + 1];
                                    }
                                    int rr = tabR[r >> 2], gg = tabG[g >> 2], bb = tabB[b >> 2];
                                    int lr = (m[0] * rr + m[1] * gg + m[2] * bb) >> 12;
                                    int lg = (m[3] * rr + m[4] * gg + m[5] * bb) >> 12;
                                    int lb = (m[6] * rr + m[7] * gg + m[8] * bb) >> 12;
                                    small[si] = (short) (lr < 0 ? 0 : (lr > clip ? clip : lr));
                                    small[si + 1] = (short) (lg < 0 ? 0 : (lg > clip ? clip : lg));
                                    small[si + 2] = (short) (lb < 0 ? 0 : (lb > clip ? clip : lb));
                                }
                            }
                        } finally {
                            in.close();
                        }
                        return null;
                    }
                };
                if (pool != null) {
                    fut[i] = pool.submit(part);
                } else {
                    try {
                        part.call();
                    } catch (IOException e) {
                        throw e;
                    } catch (Exception e) {
                        throw new IOException("reading failed: " + e);
                    }
                }
            }
            if (pool != null) {
                for (int i = 0; i < parts; i++) await(fut[i]);
            }
        } finally {
            // free the C job only once no part can still be inside it (a failed part stops the awaits early)
            if (sJob != 0L && allFinished(sFut)) NativeDev.jobFree(sJob);
        }
        if (w != null && w.cancelled()) throw new Cancelled();

        // ---------------------------------------------------------- second reading: the print
        final int q = scale / 2;
        final int outW = cropW / scale;
        final int outH = cropH / scale;
        float ev = lookStage(j, small, sw, sh, look, lut, o, w, outW, outH, scale);
        long tRead = System.currentTimeMillis();
        j.rawW = rawW;
        j.curve = info.curve;
        j.cropL = cropL;
        j.scale = scale;
        j.q = q;
        int norm = q * q;
        j.norm = norm;
        j.shift = (norm & (norm - 1)) == 0 ? Integer.numberOfTrailingZeros(norm) : -1;
        j.tabR = tabR;
        j.tabG = tabG;
        j.tabB = tabB;
        j.clip = clip;
        final int bands = (outH + 15) / 16;
        if (threads > bands) threads = bands;
        final int bandBytes = 16 * scale * rawW;

        File tmp = new File(out.getParentFile(), tmpName(out.getName()));
        File dir = out.getParentFile();
        if (dir != null && !dir.isDirectory() && !dir.mkdirs()) throw new IOException("cannot create " + dir);
        long nsIo = 0;
        FileInputStream fin = new FileInputStream(arw);
        BufferedOutputStream os = new BufferedOutputStream(new FileOutputStream(tmp), 1 << 16);
        BandTask[] task = new BandTask[threads];
        long nJob = 0;
        boolean ok = false;
        try {
            JpegWriter jw = new JpegWriter(os, outW, outH, o.quality, info.orientation);
            // two sets of raw buffers: while one group of bands is developed, the next is read from the card
            byte[][][] raw = new byte[2][threads][bandBytes];
            if (o.useNative && NativeDev.OK) nJob = nativeJob(j, o.quality);
            for (int i = 0; i < threads; i++) {
                task[i] = new BandTask(j, jw.newBand());
                if (nJob != 0) {
                    task[i].nat = NativeDev.bandNew(nJob);
                    if (task[i].nat == 0) throw new OutOfMemoryError("native band");
                }
            }
            skipFully(fin, info.dataOffset + (long) rawW * cropT);
            Future<?>[] fut = new Future<?>[threads];
            int next = 0;                               // the next band to read
            long tIo = System.nanoTime();
            int have = readGroup(fin, raw[0], next, bands, j);
            nsIo += System.nanoTime() - tIo;
            next += have;
            int first = 0;                              // the first band of the group in hand
            for (int g = 0; have > 0; g++) {
                for (int i = 0; i < have; i++) {
                    task[i].set(raw[g & 1][i], first + i);
                    if (pool != null) fut[i] = pool.submit(task[i]);
                }
                tIo = System.nanoTime();
                int ahead = readGroup(fin, raw[(g + 1) & 1], next, bands, j);
                nsIo += System.nanoTime() - tIo;
                next += ahead;
                for (int i = 0; i < have; i++) {
                    if (pool != null) await(fut[i]);
                    else task[i].run();
                    tIo = System.nanoTime();
                    jw.writeSegment(task[i].data(), task[i].jpegLen, task[i].rows);
                    nsIo += System.nanoTime() - tIo;
                }
                first += have;
                have = ahead;
                if (w != null) {
                    if (w.cancelled()) throw new Cancelled();
                    w.progress(STAGE_DEVELOPING, Math.min(1000, first * 16 * 1000 / outH));
                }
            }
            jw.finish();
            ok = true;
        } finally {
            if (!ok && pool != null) {
                // bands still being developed must stop before their buffers and the files go
                pool.shutdownNow();
                try {
                    pool.awaitTermination(20, TimeUnit.SECONDS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }
            try {
                fin.close();
            } catch (IOException ignored) {
            }
            try {
                os.close();
            } catch (IOException e) {
                ok = false;
            }
            if (!ok) tmp.delete();
            // the pool has finished (or been stopped) by now, so no thread is inside the library; if a stopped
            // thread is somehow still running after the wait, the C memory is left rather than freed under it
            if (nJob != 0 && (ok || pool == null || pool.isTerminated())) {
                for (int i = 0; i < threads; i++) {
                    if (task[i] != null) task[i].takeNativeTimes();
                }
                for (int i = 0; i < threads; i++) {
                    if (task[i] != null && task[i].nat != 0) NativeDev.bandFree(task[i].nat);
                }
                NativeDev.jobFree(nJob);
            }
        }
        if (out.exists() && !out.delete()) throw new IOException("cannot replace " + out.getName());
        if (!tmp.renameTo(out)) throw new IOException("cannot rename " + tmp.getName());
        if (w != null) w.progress(STAGE_DONE, 1000);
        Result res = new Result();
        res.width = outW;
        res.height = outH;
        res.ev = ev;
        res.threads = threads;
        res.nativeUsed = nJob != 0;
        res.readMs = tRead - t0;
        res.totalMs = System.currentTimeMillis() - t0;
        res.ioMs = nsIo / 1000000L;
        for (int i = 0; i < threads; i++) {
            res.decodeMs += task[i].nsDecode / 1000000L;
            res.pixelMs += task[i].nsPixel / 1000000L;
            res.jpegMs += task[i].nsJpeg / 1000000L;
        }
        return res;
    }

    /**
     * What the frame's small first reading decides, the same for a RAW and a JPEG frame: the scanner's
     * exposure, the glow's grid, the preview in the film's colour, and the look's tables, vignette, date
     * stamp and grain, all into j. Returns the exposure in stops.
     */
    private static float lookStage(final Job j, final short[] small, final int sw, final int sh, FilmLook look,
                                   byte[] lut, Options o, Watcher w, final int outW, final int outH, int scale) {
        // ---------------------------------------------------------- the scanner's exposure
        float ev = 1f;
        if (!look.slide) {
            double sum = 0;
            int n = 0;
            for (int y = 0; y < sh; y += 2) {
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

        final short[] cin = cineonTable();
        // the table with a point's red, green and blue in one word
        final int[] lut3 = new int[GRID * GRID * GRID];
        for (int i = 0, p = 0; i < lut3.length; i++, p += 3) {
            lut3[i] = (lut[p] & 0xff) << 16 | (lut[p + 1] & 0xff) << 8 | (lut[p + 2] & 0xff);
        }

        // ---------------------------------------------------------- a small preview in the film's colour
        if (w != null) {
            int pw = sw / 2, ph = sh;
            int[] pv = new int[pw * ph];
            for (int y = 0; y < ph; y++) {
                for (int x = 0; x < pw; x++) {
                    int si = (y * sw + x * 2) * 3;
                    pv[y * pw + x] = 0xff000000 | lookup(lut3,
                            cin[cinIndex(expose(small[si], gain))], cin[cinIndex(expose(small[si + 1], gain))],
                            cin[cinIndex(expose(small[si + 2], gain))]);
                }
            }
            w.preview(pv, pw, ph);
        }

        j.outW = outW;
        j.outH = outH;
        j.gain = gain;
        j.glow = glow;
        j.thr = thr;
        j.halR = (int) (look.halation * look.halR * 256f);
        j.halG = (int) (look.halation * look.halG * 256f);
        j.halB = (int) (look.halation * look.halB * 256f);
        j.cin = cin;
        j.lut = lut3;
        int[] vx = new int[outW];
        for (int x = 0; x < outW; x++) {
            float fx = (x + 0.5f) * 2f / outW - 1f;
            vx[x] = (int) (0.06f * fx * fx * 4096f);
        }
        j.vx = vx;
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
        j.gcell = gcell;
        j.gfrac = gfrac;
        j.stamp = o.stamp != null ? stampMask(o.stamp, outW, outH) : null;
        if (j.stamp != null) {
            j.stampX0 = outW - j.stamp[0].length - outW * 4 / 100;
            j.stampY0 = outH - j.stamp.length - outH * 5 / 100;
        }

        // grain
        float resolve = scale <= 2 ? 1f : 2f / scale;
        j.grainS = o.grain ? (int) (look.grain * 255f * 1.7320508f * resolve * 256f) : 0;
        float clump = look.grainSize * 2f / scale;
        float k = scale <= 2 ? Math.max(0f, Math.min(0.8f, (clump - 0.2f) * 1.2f)) : 0f;
        j.kq = (int) (k * 256f);
        j.knorm = (int) (256.0 / Math.sqrt(1.0 + 2.0 * k * k));
        j.mono = look.mono;
        j.seed = (int) (o.seed * 0x9E3779B9L);

        return ev;
    }

    /** Waits for a piece of work on the pool; what it threw is thrown here. */
    /** Waits for every future still running; false if interrupted first (then some may still run). */
    private static boolean allFinished(Future<?>[] fut) {
        if (fut == null) return true;
        for (Future<?> f : fut) {
            if (f == null || f.isDone()) continue;
            try {
                f.get();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return false;
            } catch (ExecutionException e) {
                // its failure was or will be reported by await
            } catch (java.util.concurrent.CancellationException e) {
                // never started
            }
        }
        return true;
    }

    private static void await(Future<?> f) throws IOException {
        try {
            f.get();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new Cancelled();
        } catch (ExecutionException e) {
            Throwable c = e.getCause();
            if (c instanceof OutOfMemoryError) throw (OutOfMemoryError) c;
            if (c instanceof RuntimeException) throw (RuntimeException) c;
            if (c instanceof IOException) throw (IOException) c;
            throw new IOException("developing failed: " + c);
        }
    }

    /** Reads the raw rows of up to buf.length bands, starting at band next; returns how many it read. */
    private static int readGroup(InputStream in, byte[][] buf, int next, int bands, Job j) throws IOException {
        int n = 0;
        while (n < buf.length && next + n < bands) {
            int rows = Math.min(16, j.outH - (next + n) * 16);
            int want = rows * j.scale * j.rawW;
            int got = 0;
            while (got < want) {
                int r = in.read(buf[n], got, want - got);
                if (r < 0) throw new IOException("unexpected end of raw data");
                got += r;
            }
            n++;
        }
        return n;
    }

    /** The job handed to the C library, or 0 when it has no memory for it (then the Java bands run). */
    private static long nativeJob(Job j, int quality) {
        int[] v = new int[NativeDev.I_COUNT];
        v[NativeDev.I_RAWW] = j.rawW;
        v[NativeDev.I_CROPL] = j.cropL;
        v[NativeDev.I_SCALE] = j.scale;
        v[NativeDev.I_Q] = j.q;
        v[NativeDev.I_NORM] = j.norm;
        v[NativeDev.I_SHIFT] = j.shift;
        v[NativeDev.I_OUTW] = j.outW;
        v[NativeDev.I_OUTH] = j.outH;
        System.arraycopy(j.m, 0, v, NativeDev.I_M0, 9);
        v[NativeDev.I_CLIP] = j.clip;
        v[NativeDev.I_GAIN] = j.gain;
        v[NativeDev.I_THR] = j.thr;
        v[NativeDev.I_HALR] = j.halR;
        v[NativeDev.I_HALG] = j.halG;
        v[NativeDev.I_HALB] = j.halB;
        v[NativeDev.I_GRAINS] = j.grainS;
        v[NativeDev.I_KQ] = j.kq;
        v[NativeDev.I_KNORM] = j.knorm;
        v[NativeDev.I_SEED] = j.seed;
        v[NativeDev.I_MONO] = j.mono ? 1 : 0;
        byte[] flat = null;
        if (j.stamp != null) {
            int sh = j.stamp.length, sw = j.stamp[0].length;
            flat = new byte[sh * sw];
            for (int y = 0; y < sh; y++) System.arraycopy(j.stamp[y], 0, flat, y * sw, sw);
            v[NativeDev.I_STAMPW] = sw;
            v[NativeDev.I_STAMPH] = sh;
            v[NativeDev.I_STAMPX0] = j.stampX0;
            v[NativeDev.I_STAMPY0] = j.stampY0;
        }
        v[NativeDev.I_QUALITY] = quality;
        return NativeDev.jobNew(v, j.curve, j.tabR, j.tabG, j.tabB, j.cin, j.lut, j.glow, j.vx, j.gcell, j.gfrac,
                flat);
    }

    /** What every band of a frame shares. Read-only once the second reading starts. */
    private static final class Job {
        int rawW, cropL, scale, q, norm, shift, outW, outH;
        int[] curve;
        short[] tabR, tabG, tabB;
        final int[] m = new int[9];
        int clip, gain, thr, halR, halG, halB;
        int[] glow;
        short[] cin;
        int[] lut;
        int[] vx;
        byte[] gcell, gfrac;
        byte[][] stamp;
        int stampX0, stampY0;
        int grainS, kq, knorm, seed;
        boolean mono;
        /** A JPEG frame (no RAW): its sRGB byte to linear light, 4096 = white; null for a RAW frame. */
        short[] jpgLin;
    }

    /** The start of a row's run of grain draws: the same whichever thread draws it. */
    private static int rowSeed(int seed, int y) {
        int h = seed ^ (y * 0x9E3779B1);
        h ^= h >>> 15;
        h *= 0x85EBCA6B;
        h ^= h >>> 13;
        h *= 0xC2B2AE35;
        h ^= h >>> 16;
        return h == 0 ? 0x2545F491 : h;
    }

    /** Develops one band of 16 print rows from its raw rows and encodes it as a JPEG restart interval. */
    private static final class BandTask implements Runnable {
        private final Job j;
        final JpegWriter.Band enc;
        private final Arw2Decoder dec;
        private final int[] row0, row1, acc, fr, fg, fb, rgb, grow;
        private final short[] up;
        /** A JPEG frame's band, already at print size (0xRRGGBB), filled by the caller before run(). */
        final int[] pix;
        private byte[] raw;
        private int band;
        int rows;
        int jpegLen;
        long nsDecode, nsPixel, nsJpeg;
        /** The C library's band, or 0 to develop in Java. */
        long nat;
        private byte[] natOut;

        BandTask(Job j, JpegWriter.Band enc) {
            this.j = j;
            this.enc = enc;
            dec = j.jpgLin != null ? null : new Arw2Decoder(j.rawW, j.curve);
            pix = j.jpgLin != null ? new int[j.outW * 16] : null;
            row0 = new int[j.rawW];
            row1 = new int[j.rawW];
            acc = j.q > 1 ? new int[j.outW * 3] : null;
            fr = new int[j.outW];
            fg = new int[j.outW];
            fb = new int[j.outW];
            rgb = new int[j.outW * 16];
            grow = new int[GW];
            up = new short[j.outW * 4];         // the row above's draws: shared, r, g, b
        }

        void set(byte[] raw, int band) {
            this.raw = raw;
            this.band = band;
            this.rows = Math.min(16, j.outH - band * 16);
        }

        /** The JPEG bytes of the band last run. */
        byte[] data() {
            return nat != 0 ? natOut : enc.data();
        }

        /** Adds the C library's clocks to this task's (once, when the frame is done). */
        void takeNativeTimes() {
            if (nat == 0) return;
            long[] ns = new long[3];
            NativeDev.bandTimes(nat, ns);
            nsDecode += ns[0];
            nsPixel += ns[1];
            nsJpeg += ns[2];
        }

        public void run() {
            if (nat != 0) {
                int n = NativeDev.bandRun(nat, raw, band);
                if (n == -1) throw new OutOfMemoryError("native band " + band);
                if (n < 0) throw new IllegalStateException("native band " + band + ": bad call");
                if (natOut == null || natOut.length < n) natOut = new byte[n + 4096];
                NativeDev.bandData(nat, natOut, n);
                jpegLen = n;
                return;
            }
            final Job j = this.j;
            final int outW = j.outW, outH = j.outH, rawW = j.rawW, cropL = j.cropL, scale = j.scale, q = j.q;
            final int[] row0 = this.row0, row1 = this.row1, fr = this.fr, fg = this.fg, fb = this.fb;
            final int[] rgb = this.rgb, grow = this.grow, vx = j.vx, lut = j.lut, glow = j.glow;
            final short[] tabR = j.tabR, tabG = j.tabG, tabB = j.tabB, cin = j.cin, up = this.up;
            final byte[] gcell = j.gcell, gfrac = j.gfrac;
            final int m0 = j.m[0], m1 = j.m[1], m2 = j.m[2], m3 = j.m[3], m4 = j.m[4], m5 = j.m[5];
            final int m6 = j.m[6], m7 = j.m[7], m8 = j.m[8];
            final int clip = j.clip, gain = j.gain, thr = j.thr, halR = j.halR, halG = j.halG, halB = j.halB;
            final int grainS = j.grainS, kq = j.kq, knorm = j.knorm;
            final boolean mono = j.mono;
            final int[] grainW = GRAIN_W;
            final int y0 = band * 16;
            long tDec = 0, tPix = 0;
            int off = 0;

            // the row above this band's first: its grain draws again, so the clumps cross the band's edge
            if (grainS != 0) {
                if (y0 == 0) {
                    java.util.Arrays.fill(up, (short) 0);
                } else {
                    int s = rowSeed(j.seed, y0 - 1);
                    for (int x = 0, u4 = 0; x < outW; x++, u4 += 4) {
                        s ^= s << 13;
                        s ^= s >>> 17;
                        s ^= s << 5;
                        up[u4] = (short) (s >> 21);
                        if (!mono) {
                            s ^= s << 13;
                            s ^= s >>> 17;
                            s ^= s << 5;
                            up[u4 + 1] = (short) (s >> 21);
                            up[u4 + 2] = (short) ((s << 11) >> 21);
                            up[u4 + 3] = (short) ((s << 22) >> 21);
                        }
                    }
                }
            }

            for (int yy = 0; yy < rows; yy++) {
                final int y = y0 + yy;
                long t = System.nanoTime();
                // ---- raw rows to white-balanced camera colour, one value a print pixel
                if (j.jpgLin != null) {
                    // a JPEG frame: the camera's sRGB back to linear light (its own white balance stays)
                    final short[] lin = j.jpgLin;
                    final int[] pix = this.pix;
                    for (int x = 0, b = yy * outW; x < outW; x++) {
                        int p = pix[b + x];
                        fr[x] = lin[(p >> 16) & 0xff];
                        fg[x] = lin[(p >> 8) & 0xff];
                        fb[x] = lin[p & 0xff];
                    }
                } else if (q == 1) {
                    dec.decodeRowAt(raw, off, row0);
                    dec.decodeRowAt(raw, off + rawW, row1);
                    off += 2 * rawW;
                    long t1 = System.nanoTime();
                    tDec += t1 - t;
                    t = t1;
                    for (int x = 0, c = cropL; x < outW; x++, c += 2) {
                        fr[x] = tabR[row0[c]];
                        fg[x] = tabG[row0[c + 1] + row1[c]];
                        fb[x] = tabB[row1[c + 1]];
                    }
                } else {
                    final int[] acc = this.acc;
                    java.util.Arrays.fill(acc, 0);
                    for (int kk = 0; kk < q; kk++) {
                        long ta = System.nanoTime();
                        dec.decodeRowAt(raw, off, row0);
                        dec.decodeRowAt(raw, off + rawW, row1);
                        off += 2 * rawW;
                        long tb = System.nanoTime();
                        tDec += tb - ta;
                        t += tb - ta;                   // the pixel clock does not count the decoding
                        for (int x = 0, a = 0; x < outW; x++, a += 3) {
                            int c = cropL + x * scale;
                            int r = 0, g = 0, b = 0;
                            for (int i = 0; i < q; i++, c += 2) {
                                r += row0[c];
                                g += row0[c + 1] + row1[c];
                                b += row1[c + 1];
                            }
                            acc[a] += r;
                            acc[a + 1] += g;
                            acc[a + 2] += b;
                        }
                    }
                    final int sh = j.shift, norm = j.norm;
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

                // ---- this row's place on the glow grid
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
                final int vy = 4096 - (int) (0.06f * fy * fy * 4096f);
                final int bi = yy * outW;
                int seed = rowSeed(j.seed, y);
                int left = 0, leftR = 0, leftG = 0, leftB = 0;

                for (int x = 0; x < outW; x++) {
                    int rr = fr[x], gg = fg[x], bb = fb[x];
                    // camera colour to linear sRGB, then the scanner's exposure (cut at 16 times white)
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
                    if (glow != null) {
                        int ga = gcell[x] & 0xff, gf = gfrac[x];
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
                    // linear light to the table's Cineon position, in 1/256 of a cell
                    pr = cin[pr < 4096 ? (pr < 0 ? 0 : pr) : (pr > 65535 ? 7936 : 4096 + ((pr - 4096) >> 4))];
                    pg = cin[pg < 4096 ? (pg < 0 ? 0 : pg) : (pg > 65535 ? 7936 : 4096 + ((pg - 4096) >> 4))];
                    pb = cin[pb < 4096 ? (pb < 0 ? 0 : pb) : (pb > 65535 ? 7936 : 4096 + ((pb - 4096) >> 4))];
                    // the table, through the tetrahedron the point is in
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
                    int c0 = lut[p], c1 = lut[p + o1], c2 = lut[p + o2], c3 = lut[p + 1 + GRID + GRID * GRID];
                    // red and blue together in one word, green in another
                    int rbv = ((w0 * (c0 & 0xff00ff) + w1 * (c1 & 0xff00ff) + w2 * (c2 & 0xff00ff)
                            + w3 * (c3 & 0xff00ff) + 0x800080) >>> 8) & 0xff00ff;
                    int gv = ((w0 * (c0 & 0xff00) + w1 * (c1 & 0xff00) + w2 * (c2 & 0xff00)
                            + w3 * (c3 & 0xff00) + 0x8000) >>> 8) & 0xff00;
                    int px = rbv | gv;

                    if (grainS != 0) {
                        int cr = px >> 16, cg = gv >> 8, cb = px & 0xff;
                        int l = (77 * cr + 150 * cg + 29 * cb) >> 8;
                        int li = l >> 5, lf = l & 31;
                        int wgt = (grainW[li] * (32 - lf) + grainW[li + 1] * lf) >> 5;        // 0..256
                        int amp = grainS * wgt >> 8;                                          // strength x256
                        seed ^= seed << 13;
                        seed ^= seed >>> 17;
                        seed ^= seed << 5;
                        int ns = seed >> 21;                                                  // -1024..1023
                        int u4 = x << 2;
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
                            int n1 = seed >> 21, n2 = (seed << 11) >> 21, n3 = (seed << 22) >> 21;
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
                        px = cr << 16 | cg << 8 | cb;
                    }
                    rgb[bi + x] = px;
                }

                // ---- the date in the corner: the data back's orange lamp, burnt over the picture
                final byte[][] stamp = j.stamp;
                // orange on colour film; on black and white the lamp just exposes the film, so it prints white
                final int stampG = j.mono ? 250 : 138, stampB = j.mono ? 244 : 26;
                if (stamp != null && y >= j.stampY0 && y < j.stampY0 + stamp.length) {
                    byte[] srow = stamp[y - j.stampY0];
                    for (int i = 0; i < srow.length; i++) {
                        int x = j.stampX0 + i;
                        int al = srow[i] & 0xff;
                        if (al == 0 || x < 0 || x >= outW) continue;
                        int px = rgb[bi + x];
                        int cr = (px >> 16) & 0xff, cg = (px >> 8) & 0xff, cb = px & 0xff;
                        // the lamp burns the film: full strength is nearly its own orange, whatever is under it
                        int k = al * 245 >> 8;
                        cr = cr + ((255 - cr) * k >> 8);
                        cg = cg + ((stampG - cg) * k >> 8);
                        cb = cb + ((stampB - cb) * k >> 8);
                        rgb[bi + x] = cr << 16 | cg << 8 | cb;
                    }
                }
                tPix += System.nanoTime() - t;
            }
            long t = System.nanoTime();
            jpegLen = enc.encode(rgb, rows);
            nsJpeg += System.nanoTime() - t;
            nsDecode += tDec;
            nsPixel += tPix;
        }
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

    /**
     * The table (a point's 0xRRGGBB in each word) read through the tetrahedron the point is in; positions in
     * 1/256 of a cell. The band loop has this written out in line; this one draws the small preview.
     */
    private static int lookup(int[] lut, int pr, int pg, int pb) {
        int fr = pr & 255, fg = pg & 255, fb = pb & 255;
        int p = ((pb >> 8) * GRID + (pg >> 8)) * GRID + (pr >> 8);
        final int R = 1, G = GRID, B = GRID * GRID;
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
        int c0 = lut[p], c1 = lut[p + o1], c2 = lut[p + o2], c3 = lut[p + R + G + B];
        int rb = ((w0 * (c0 & 0xff00ff) + w1 * (c1 & 0xff00ff) + w2 * (c2 & 0xff00ff) + w3 * (c3 & 0xff00ff)
                + 0x800080) >>> 8) & 0xff00ff;
        int g = ((w0 * (c0 & 0xff00) + w1 * (c1 & 0xff00) + w2 * (c2 & 0xff00) + w3 * (c3 & 0xff00)
                + 0x8000) >>> 8) & 0xff00;
        return rb | g;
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

    /** Height of the date's figures on a print outH high. */
    static int stampHeight(int outH) {
        return Math.max(16, outH * 36 / 1000);
    }

    // the figures 0..9 and the apostrophe at the height last asked for: a roll's frames are all one size
    private static int glyphH;
    private static byte[][][] glyphs;

    /**
     * The figures of an LCD data back, h high: seven mitred bars with a hairline between them, as on a
     * liquid crystal display (the look of the Digital-7 typeface), with soft edges. [0..9] are the figures,
     * [10] the apostrophe; each is [row][column] of coverage 0..255.
     */
    static synchronized byte[][][] stampGlyphs(int h) {
        if (glyphs != null && glyphH == h) return glyphs;
        int w = Math.max(8, Math.round(h * 0.56f));
        float t = Math.max(2f, h * 0.125f);               // bar thickness
        float g = Math.max(0.7f, h * 0.028f);             // the hairline between two bars
        float W = w, H = h, mid = h / 2f;
        // each bar as a convex polygon, x0,y0,x1,y1,...
        float[][] bar = {
            {g, 0, W - g, 0, W - g - t, t, g + t, t},                                           // a top
            {W, g, W, mid - g / 2f, W - t / 2f, mid - g / 2f - 0f, W - t, mid - t / 2f - g / 2f, W - t, g + t},   // b
            {W, mid + g / 2f, W, H - g, W - t, H - g - t, W - t, mid + t / 2f + g / 2f, W - t / 2f, mid + g / 2f}, // c
            {g + t, H - t, W - g - t, H - t, W - g, H, g, H},                                   // d bottom
            {0, mid + g / 2f, t / 2f, mid + g / 2f, t, mid + t / 2f + g / 2f, t, H - g - t, 0, H - g},           // e
            {0, g, t, g + t, t, mid - t / 2f - g / 2f, t / 2f, mid - g / 2f, 0, mid - g / 2f},                    // f
            {g + t / 2f, mid, g + t, mid - t / 2f, W - g - t, mid - t / 2f, W - g - t / 2f, mid,
                W - g - t, mid + t / 2f, g + t, mid + t / 2f},                                  // g middle
        };
        byte[][][] out = new byte[11][][];
        float[] acc = new float[w];
        final int SUB = 4;
        for (int d = 0; d <= 10; d++) {
            byte[][] gl = new byte[h][w];
            for (int y = 0; y < h; y++) {
                java.util.Arrays.fill(acc, 0f);
                for (int sy = 0; sy < SUB; sy++) {
                    float py = y + (sy + 0.5f) / SUB;
                    if (d == 10) {
                        // the apostrophe: a short slanted tick at the top
                        float th = H * 0.26f;
                        if (py < th) span(acc, W * 0.42f - py * 0.25f, W * 0.42f + t - py * 0.25f);
                        continue;
                    }
                    for (int b = 0; b < 7; b++) {
                        if ((SEG[d] & (1 << b)) == 0) continue;
                        float[] poly = bar[b];
                        float lo = Float.MAX_VALUE, hi = -Float.MAX_VALUE;
                        int n = poly.length / 2;
                        for (int i = 0; i < n; i++) {
                            float x0 = poly[2 * i], y0 = poly[2 * i + 1];
                            float x1 = poly[2 * ((i + 1) % n)], y1 = poly[2 * ((i + 1) % n) + 1];
                            if ((y0 <= py && y1 > py) || (y1 <= py && y0 > py)) {
                                float x = x0 + (py - y0) * (x1 - x0) / (y1 - y0);
                                if (x < lo) lo = x;
                                if (x > hi) hi = x;
                            }
                        }
                        if (hi > lo) span(acc, lo, hi);
                    }
                }
                for (int x = 0; x < w; x++) {
                    int v = Math.round(acc[x] * 255f / SUB);
                    gl[y][x] = (byte) (v > 255 ? 255 : v);
                }
            }
            out[d] = gl;
        }
        glyphH = h;
        glyphs = out;
        return out;
    }

    /** Adds the part of [x0, x1) that falls on each column to acc. */
    private static void span(float[] acc, float x0, float x1) {
        if (x0 < 0f) x0 = 0f;
        if (x1 > acc.length) x1 = acc.length;
        for (int x = (int) x0; x < x1 && x < acc.length; x++) {
            float l = x0 > x ? x0 : x, r = x1 < x + 1 ? x1 : x + 1;
            if (r > l) acc[x] += r - l;
        }
    }

    /**
     * "'26 12 12" from "2026-12-12 ...", in LCD figures sized for the print, with the faint halo a data
     * back's lamp leaves on film; coverage 0..255 by [row][column], or null if the date cannot be read.
     */
    static byte[][] stampMask(String when, int outW, int outH) {
        if (when == null || when.length() < 10) return null;
        int[] d = new int[6];
        int[] at = {2, 3, 5, 6, 8, 9};
        for (int i = 0; i < 6; i++) {
            char c = when.charAt(at[i]);
            if (c < '0' || c > '9') return null;
            d[i] = c - '0';
        }
        int h = stampHeight(outH);
        byte[][][] gl = stampGlyphs(h);
        int dw = gl[0][0].length;
        int gap = Math.max(2, Math.round(h * 0.17f));     // between two figures
        int space = Math.round(dw * 0.62f);               // between year, month and day
        int pad = Math.max(2, h / 8);                     // room for the halo
        int w = 2 * pad + dw + gap + 6 * dw + 3 * gap + 2 * (gap + space);
        if (w > outW || h + 2 * pad > outH) return null;
        byte[][] mk = new byte[h + 2 * pad][w];
        int x0 = pad;
        put(mk, gl[10], x0, pad);
        x0 += dw + gap;
        for (int i = 0; i < 6; i++) {
            put(mk, gl[d[i]], x0, pad);
            x0 += dw + gap + ((i & 1) == 1 ? space : 0);
        }
        halo(mk, Math.max(1, h / 14));
        return mk;
    }

    private static void put(byte[][] mk, byte[][] gl, int x0, int y0) {
        for (int y = 0; y < gl.length; y++) {
            System.arraycopy(gl[y], 0, mk[y0 + y], x0, gl[y].length);
        }
    }

    /** A soft glow of radius r around the figures, a third as strong as they are. */
    private static void halo(byte[][] mk, int r) {
        int h = mk.length, w = mk[0].length;
        int[][] sum = new int[h][w];
        int[] row = new int[w + 1];
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) row[x + 1] = row[x] + (mk[y][x] & 0xff);
            for (int x = 0; x < w; x++) {
                int l = x - r < 0 ? 0 : x - r, rr = x + r + 1 > w ? w : x + r + 1;
                sum[y][x] = row[rr] - row[l];
            }
        }
        int area = (2 * r + 1) * (2 * r + 1);
        for (int x = 0; x < w; x++) {
            int acc = 0;
            for (int y = 0; y < r && y < h; y++) acc += sum[y][x];
            for (int y = 0; y < h; y++) {
                if (y + r < h) acc += sum[y + r][x];
                if (y - r - 1 >= 0) acc -= sum[y - r - 1][x];
                int glow = acc / area * 90 / 255;
                int v = mk[y][x] & 0xff;
                v = v + (255 - v) * glow / 255;
                mk[y][x] = (byte) v;
            }
        }
    }
}
