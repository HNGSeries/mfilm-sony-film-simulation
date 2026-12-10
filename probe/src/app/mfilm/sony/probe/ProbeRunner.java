package app.mfilm.sony.probe;

import android.app.ActivityManager;
import android.content.Context;
import android.graphics.Bitmap;
import android.os.Build;
import android.os.Debug;
import android.os.Environment;
import android.os.StatFs;

import app.mfilm.sony.core.ArwInfo;
import app.mfilm.sony.core.ArwParser;
import app.mfilm.sony.core.ByteSource;
import app.mfilm.sony.core.PreviewDeveloper;

import java.io.BufferedInputStream;
import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.FileReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.RandomAccessFile;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;

/**
 * The probe itself. Every step is independent: a failure is written to the
 * report and the next step still runs. Nothing on the card is changed except
 * the MFILM folder.
 */
final class ProbeRunner {
    static final String VERSION = "0.1.1";
    private static final int MB = 1024 * 1024;
    private static final int HEADROOM_MB = 6;
    private static final int SPEED_TEST_MB = 8;
    /** The speed test needs its own 8MB plus 50MB left free so the camera can still shoot. */
    private static final int SPEED_MIN_FREE_MB = SPEED_TEST_MB + 50;
    private static final String SPEED_FILE = "SPEED.BIN";

    interface PreviewListener {
        void onPreview(Bitmap bmp);
    }

    private final Context ctx;
    private final Report r;
    private final File outDir;
    private final PreviewListener previewListener;
    private volatile boolean cancelled;

    ProbeRunner(Context ctx, Report report, File outDir, PreviewListener previewListener) {
        this.ctx = ctx;
        this.r = report;
        this.outDir = outDir;
        this.previewListener = previewListener;
    }

    void runAll() {
        r.line("M-Film Sony probe " + VERSION);
        // Order matters on Android 2.3: the big java alloc test grows the heap
        // footprint, which is not given back for seconds, and bitmap pixels must
        // fit in (max - footprint). In 0.1.0 the alloc test ran first and every
        // bitmap after it failed. So bitmaps and develop run first, the alloc
        // test last, and the bitmap test runs again after it to measure the effect.
        step("device", new Step() { public void run() throws Exception { device(); } });
        step("bitmaps", new Step() { public void run() throws Exception { bitmaps("fresh"); } });
        step("storage", new Step() { public void run() throws Exception { storage(); } });
        final File[] arw = new File[1];
        step("files", new Step() { public void run() throws Exception { arw[0] = files(); } });
        if (arw[0] == null) {
            r.line("RESULT no ARW on the card: shoot 1 photo in RAW (or RAW+JPEG), then run the probe again");
        } else {
            final ArwInfo[] info = new ArwInfo[1];
            step("arw-parse", new Step() { public void run() throws Exception { info[0] = parse(arw[0]); } });
            if (info[0] != null) {
                step("arw-read", new Step() { public void run() throws Exception { readSpeed(arw[0], info[0]); } });
                // Half first, while memory is emptiest; it is not kept on screen.
                // Quarter second; it stays on screen as the preview.
                step("develop-half", new Step() { public void run() throws Exception { develop(arw[0], info[0], 2, "PROBE.JPG", false); } });
                step("develop-quarter", new Step() { public void run() throws Exception { develop(arw[0], info[0], 4, "PROBE_Q.JPG", true); } });
            }
        }
        step("heap", new Step() { public void run() throws Exception { heap(); } });
        step("bitmaps-after-alloc", new Step() { public void run() throws Exception { bitmaps("after alloc test"); } });
        step("bitmaps-after-wait", new Step() { public void run() throws Exception {
            r.line("waiting 6 s so the heap can shrink...");
            for (int i = 0; i < 12 && !cancelled; i++) sleep(500);
            Runtime.getRuntime().gc();
            bitmaps("after 6 s wait");
        } });
        if (cancelled) r.line("STOPPED by the user before all steps ran");
        r.line("DONE. Report: " + new File(outDir, "PROBE.TXT"));
        r.line("Next: follow the KEY TEST prompts on screen. Trash button = exit.");
    }

    /**
     * Asks the worker to stop. Safe from any thread. The current step ends at its
     * next check (between steps, every 256KB of the card test, every image row).
     */
    void cancel() {
        cancelled = true;
    }

    private void checkCancelled() throws IOException {
        if (cancelled) throw new IOException("cancelled");
    }

    interface Step {
        void run() throws Exception;
    }

    private void step(String name, Step s) {
        if (cancelled) {
            r.line("SKIP " + name + ": cancelled");
            return;
        }
        r.line("== " + name);
        long t = System.currentTimeMillis();
        try {
            s.run();
            r.line("OK " + name + " (" + (System.currentTimeMillis() - t) + " ms)");
        } catch (Throwable e) {
            r.line("FAIL " + name + ": " + e);
            StackTraceElement[] st = e.getStackTrace();
            for (int i = 0; i < st.length && i < 6; i++) r.line("   at " + st[i]);
        }
    }

    // ---- steps ----

    private void device() {
        r.line("Build: brand=" + Build.BRAND + " model=" + Build.MODEL + " device=" + Build.DEVICE
                + " product=" + Build.PRODUCT);
        r.line("Android " + Build.VERSION.RELEASE + " sdk=" + Build.VERSION.SDK_INT + " display=" + Build.DISPLAY);
        r.line("Sony model.name=" + scalar("model.name") + " model.code=" + scalar("model.code")
                + " platform=" + scalar("version.platform") + " firmware=" + scalarFirmware());
        r.line("cpu: " + firstLines("/proc/cpuinfo", 8));
        r.line("mem: " + firstLines("/proc/meminfo", 4));
        r.line("kernel: " + firstLines("/proc/version", 1));
        String[] classes = {
            "com.sony.scalar.hardware.CameraEx",
            "com.sony.scalar.graphics.OptimizedImageFactory",
            "com.sony.scalar.graphics.JpegExporter",
            "com.sony.scalar.provider.AvindexStore",
            "com.sony.scalar.sysutil.ScalarInput",
        };
        StringBuilder sb = new StringBuilder("sony classes:");
        for (String c : classes) sb.append(' ').append(c.substring(c.lastIndexOf('.') + 1)).append('=').append(hasClass(c));
        r.line(sb.toString());
    }

    private void heap() {
        Runtime rt = Runtime.getRuntime();
        ActivityManager am = (ActivityManager) ctx.getSystemService(Context.ACTIVITY_SERVICE);
        r.line("java heap: max=" + rt.maxMemory() / MB + "MB total=" + rt.totalMemory() / MB + "MB free="
                + rt.freeMemory() / MB + "MB memoryClass=" + (am != null ? am.getMemoryClass() + "MB" : "?"));
        r.line("native heap: size=" + Debug.getNativeHeapSize() / MB + "MB allocated="
                + Debug.getNativeHeapAllocatedSize() / MB + "MB");
        // Never fill the heap completely: the UI thread shares it and would die
        // with OutOfMemoryError (seen on the emulator). Stop HEADROOM_MB short.
        List<byte[]> blocks = new ArrayList<byte[]>();
        long used0 = rt.totalMemory() - rt.freeMemory();
        int target = (int) ((rt.maxMemory() - used0) / MB) - HEADROOM_MB;
        if (target < 1) target = 1;
        try {
            while (blocks.size() < target) blocks.add(new byte[MB]);
            r.line("alloc test: got " + blocks.size() + "MB of java heap (target max-" + HEADROOM_MB + "MB) OK");
        } catch (OutOfMemoryError e) {
            int got = blocks.size();
            blocks.clear();
            r.line("alloc test: only " + got + "MB of " + target + "MB before OutOfMemoryError");
        }
        blocks.clear();
        Runtime.getRuntime().gc();
        sleep(300);
        r.line("after alloc test: " + heapState());
    }

    /**
     * Tries one RGB_565 bitmap at a time, largest first: 1/2, 1/4 and 1/8 of the
     * a5000 frame (9.4MB, 2.4MB, 0.6MB). On Android 2.3 bitmap pixels count
     * against the same per-app limit as the java heap.
     */
    private void bitmaps(String when) {
        int[][] sizes = {{2728, 1816}, {1364, 908}, {682, 454}};
        Runtime.getRuntime().gc();
        sleep(300);
        r.line("bitmap test (" + when + "): " + heapState());
        StringBuilder sb = new StringBuilder("bitmap test (" + when + "):");
        for (int[] s : sizes) {
            Bitmap b = null;
            try {
                b = Bitmap.createBitmap(s[0], s[1], Bitmap.Config.RGB_565);
                sb.append(' ').append(s[0]).append('x').append(s[1]).append("=OK");
            } catch (OutOfMemoryError e) {
                sb.append(' ').append(s[0]).append('x').append(s[1]).append("=OOM");
            } finally {
                if (b != null) b.recycle();
            }
            Runtime.getRuntime().gc();
            sleep(200);
        }
        r.line(sb.toString());
    }

    /** Java heap numbers that decide whether a bitmap fits on Android 2.3. */
    private static String heapState() {
        Runtime rt = Runtime.getRuntime();
        return "heap max=" + rt.maxMemory() / MB + "MB footprint=" + rt.totalMemory() / MB + "MB used="
                + (rt.totalMemory() - rt.freeMemory()) / MB + "MB, native alloc="
                + Debug.getNativeHeapAllocatedSize() / MB + "MB";
    }

    private void storage() throws IOException {
        File ext = Environment.getExternalStorageDirectory();
        r.line("external storage: state=" + Environment.getExternalStorageState() + " path=" + ext);
        if (!outDir.isDirectory() && !outDir.mkdirs()) throw new IOException("cannot create " + outDir);
        File f = new File(outDir, SPEED_FILE);
        // A run that was cut off (camera turned off mid-write) may have left this behind.
        if (f.exists()) r.line("removed " + SPEED_FILE + " left by an earlier run: " + f.delete());
        StatFs fs = new StatFs(ext.getPath());
        long free = (long) fs.getAvailableBlocks() * fs.getBlockSize();
        long total = (long) fs.getBlockCount() * fs.getBlockSize();
        r.line("card: free=" + free / MB + "MB total=" + total / MB + "MB");
        if (free < (long) SPEED_MIN_FREE_MB * MB) {
            r.line("SKIP card speed: free < " + SPEED_MIN_FREE_MB + "MB");
            return;
        }
        byte[] buf = new byte[256 * 1024];
        for (int i = 0; i < buf.length; i++) buf[i] = (byte) (i * 31);
        int testBytes = SPEED_TEST_MB * MB;
        try {
            long t = System.nanoTime();
            FileOutputStream fo = new FileOutputStream(f);
            try {
                for (int w = 0; w < testBytes; w += buf.length) {
                    checkCancelled();
                    fo.write(buf);
                }
                fo.getFD().sync();
            } finally {
                fo.close();
            }
            double wSec = (System.nanoTime() - t) / 1e9;
            t = System.nanoTime();
            FileInputStream fi = new FileInputStream(f);
            try {
                while (fi.read(buf) > 0) {
                    checkCancelled();
                }
            } finally {
                fi.close();
            }
            double rSec = (System.nanoTime() - t) / 1e9;
            r.line(String.format("card speed (%dMB): write %.1f MB/s, read %.1f MB/s (read may be cached)",
                    SPEED_TEST_MB, SPEED_TEST_MB / wSec, SPEED_TEST_MB / rSec));
        } finally {
            boolean cleaned = !f.exists() || f.delete();
            r.line(SPEED_FILE + " cleanup=" + cleaned);
        }
    }

    private File files() {
        File dcim = new File(Environment.getExternalStorageDirectory(), "DCIM");
        r.line("DCIM: " + dcim + " exists=" + dcim.isDirectory());
        List<File> arws = new ArrayList<File>();
        int[] counts = new int[3]; // arw, jpg, other
        scan(dcim, 0, arws, counts);
        r.line("files: ARW=" + counts[0] + " JPG=" + counts[1] + " other=" + counts[2]);
        File newest = null;
        for (File f : arws) if (newest == null || f.lastModified() > newest.lastModified()) newest = f;
        for (int i = 0; i < arws.size() && i < 5; i++) {
            File f = arws.get(i);
            r.line("  " + f.getPath() + " " + f.length() / 1024 + "KB");
        }
        if (newest != null) r.line("using newest ARW: " + newest.getPath());
        return newest;
    }

    private void scan(File dir, int depth, List<File> arws, int[] counts) {
        if (depth > 3) return;
        File[] list = dir.listFiles();
        if (list == null) return;
        for (File f : list) {
            if (f.isDirectory()) {
                scan(f, depth + 1, arws, counts);
                continue;
            }
            String n = f.getName().toUpperCase();
            if (n.endsWith(".ARW")) {
                counts[0]++;
                arws.add(f);
            } else if (n.endsWith(".JPG")) {
                counts[1]++;
            } else {
                counts[2]++;
            }
        }
    }

    private ArwInfo parse(File f) throws IOException {
        RandomAccessFile raf = new RandomAccessFile(f, "r");
        try {
            ArwInfo info = ArwParser.parse(new ByteSource.FileSource(raf));
            r.line("arw: " + info);
            if (!info.isArw2()) r.line("WARN this raw layout is not ARW2; develop steps will fail");
            return info;
        } finally {
            raf.close();
        }
    }

    private void readSpeed(File f, ArwInfo info) throws IOException {
        InputStream in = openAt(f, info.dataOffset);
        byte[] buf = new byte[64 * 1024];
        long left = info.dataBytes;
        long t = System.nanoTime();
        try {
            while (left > 0) {
                checkCancelled();
                int n = in.read(buf, 0, (int) Math.min(buf.length, left));
                if (n < 0) throw new IOException("file ended early");
                left -= n;
            }
        } finally {
            in.close();
        }
        double sec = (System.nanoTime() - t) / 1e9;
        r.line(String.format("raw strip read: %.1f MB in %.2f s = %.1f MB/s",
                info.dataBytes / (double) MB, sec, info.dataBytes / (double) MB / sec));
    }

    private void develop(File f, ArwInfo info, int scale, String jpegName, boolean show) throws IOException {
        final int outW = info.cropWidth / scale;
        final int outH = info.cropHeight / scale;
        r.line("develop 1/" + scale + ": " + outW + "x" + outH + " (" + String.format("%.1f", outW * outH / 1e6) + " MP)");
        Runtime.getRuntime().gc();
        r.line("before bitmap: " + heapState());
        final Bitmap bmp;
        try {
            bmp = Bitmap.createBitmap(outW, outH, Bitmap.Config.RGB_565);
        } catch (OutOfMemoryError e) {
            r.line("OOM creating " + outW + "x" + outH + " bitmap; skipped");
            return;
        }
        // Android 2.3 frees bitmap pixels late unless recycled, so every path that
        // does not hand the bitmap to the screen must recycle it here.
        boolean handedOff = false;
        try {
            InputStream in = openAt(f, info.dataOffset);
            PreviewDeveloper.Result res;
            try {
                res = PreviewDeveloper.develop(in, info, scale, new PreviewDeveloper.RowSink() {
                    int nextPct = 25;

                    public void begin(int width, int height) {
                        // bitmap already allocated
                    }

                    public void row(int y, int[] argb, int width) throws IOException {
                        checkCancelled();
                        bmp.setPixels(argb, 0, width, 0, y, width, 1);
                        int pct = (y + 1) * 100 / outH;
                        if (pct >= nextPct) {
                            r.line("  " + pct + "%");
                            nextPct += 25;
                        }
                    }
                });
            } catch (OutOfMemoryError e) {
                r.line("OOM while developing 1/" + scale);
                return;
            } finally {
                in.close();
            }
            r.line("develop 1/" + scale + ": total " + res.totalMs + " ms, of which raw decode " + res.decodeMs + " ms");
            saveJpeg(bmp, jpegName);
            r.line("after develop: " + heapState());
            if (show && previewListener != null) {
                previewListener.onPreview(bmp);
                handedOff = true;
            }
        } finally {
            if (!handedOff) bmp.recycle();
        }
    }

    private void saveJpeg(Bitmap bmp, String name) throws IOException {
        checkCancelled();
        File jpg = new File(outDir, name);
        long t = System.currentTimeMillis();
        boolean saved = false;
        try {
            FileOutputStream fo = new FileOutputStream(jpg);
            try {
                if (!bmp.compress(Bitmap.CompressFormat.JPEG, 90, fo)) throw new IOException("JPEG compress failed");
                fo.getFD().sync();
            } finally {
                fo.close();
            }
            saved = true;
        } finally {
            // Do not leave a half-written JPEG on the card.
            if (!saved) r.line("removed incomplete " + name + ": " + jpg.delete());
        }
        r.line("jpeg save: " + (System.currentTimeMillis() - t) + " ms, " + jpg.length() / 1024 + "KB -> " + jpg);
    }

    // ---- helpers ----

    private static InputStream openAt(File f, long offset) throws IOException {
        FileInputStream fin = new FileInputStream(f);
        long skipped = 0;
        while (skipped < offset) {
            long s = fin.skip(offset - skipped);
            if (s <= 0) {
                fin.close();
                throw new IOException("cannot seek to " + offset);
            }
            skipped += s;
        }
        return new BufferedInputStream(fin, 64 * 1024);
    }

    private static String scalar(String key) {
        try {
            Class<?> c = Class.forName("com.sony.scalar.sysutil.ScalarProperties");
            Method m = c.getMethod("getString", String.class);
            return String.valueOf(m.invoke(null, key));
        } catch (Throwable e) {
            return "n/a";
        }
    }

    private static String scalarFirmware() {
        try {
            Class<?> c = Class.forName("com.sony.scalar.sysutil.ScalarProperties");
            return String.valueOf(c.getMethod("getFirmwareVersion").invoke(null));
        } catch (Throwable e) {
            return "n/a";
        }
    }

    private static boolean hasClass(String name) {
        try {
            Class.forName(name);
            return true;
        } catch (Throwable e) {
            return false;
        }
    }

    private static String firstLines(String path, int n) {
        StringBuilder sb = new StringBuilder();
        BufferedReader br = null;
        try {
            br = new BufferedReader(new FileReader(path), 4096);
            String l;
            int i = 0;
            while (i < n && (l = br.readLine()) != null) {
                if (l.trim().length() == 0) continue;
                if (sb.length() > 0) sb.append(" | ");
                sb.append(l.trim().replaceAll("\\s+", " "));
                i++;
            }
        } catch (IOException e) {
            sb.append("unreadable: ").append(e.getMessage());
        } finally {
            if (br != null) {
                try {
                    br.close();
                } catch (IOException ignored) {
                    // ignore
                }
            }
        }
        return sb.toString();
    }

    private static void sleep(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException ignored) {
            Thread.currentThread().interrupt();
        }
    }
}
