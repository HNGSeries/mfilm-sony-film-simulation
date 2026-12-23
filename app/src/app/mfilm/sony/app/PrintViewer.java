package app.mfilm.sony.app;

import android.graphics.Bitmap;
import app.mfilm.sony.roll.Lang;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.media.ExifInterface;

import java.io.File;
import java.io.IOException;

/**
 * The darkroom's print viewer: a roll's prints one at a time, with a zoom.
 *
 * Reading a print takes the camera a second or more, so the viewer never reads on the UI thread and never
 * reads two at once: a key press changes the caption at once, and one worker brings up whatever view is
 * wanted now. The prints either side of the one on screen are read ahead and kept (three screen-sized
 * pictures), so stepping through a roll shows the next one without a wait.
 *
 * Zoomed in, the print is read once, up to 1400 pixels wide, and held while its views are cut from it, so
 * moving about a zoomed print does not read the card again. (Android 2.3.3's BitmapRegionDecoder would read
 * only the part that shows, but it cannot be tried off the camera, so it is left alone.)
 *
 * Everything but {@link #render} runs on the UI thread.
 */
final class PrintViewer {
    /** Times the size that fits the screen. */
    private static final int[] ZOOMS = {1, 2, 4};
    private static final int LOG_FIRST = 10;

    private final MFilmActivity a;
    private final MFilmOverlayView.UiModel m;

    private File[] files = new File[0];
    private String rollText = "";
    private int index;
    private int dir = 1;                    // the way the roll was last stepped: read ahead that side first
    private int zoomIdx;
    private float cx = 0.5f, cy = 0.5f;     // the view's centre on the upright print, 0..1
    private long gen;                       // bumped when the viewer closes: results from before are dropped
    private boolean open;
    private Job flying;
    private String shown = "";              // the view on screen
    private Bitmap zoomBmp;                 // a zoomed view on screen (the fitted ones live in the cache)
    private final int[] cacheIdx = {-1, -1, -1};
    private final Bitmap[] cacheBmp = new Bitmap[3];
    private int logged;

    // the worker's own: the print being zoomed into, held between views of it
    private File zoomFile;
    private Bitmap zoomSrc;
    private int zoomSample;

    private static final class Job {
        File file;
        int index, zoom;
        float cx, cy;
        long gen;
        volatile BitmapFactory.Options opts;
        // filled by the worker
        Bitmap bmp;
        String err;
        float outCx, outCy;
        String note;

        String key() {
            return zoom == 1 ? index + ":1" : index + ":" + zoom + ":" + cx + ":" + cy;
        }
    }

    PrintViewer(MFilmActivity activity, MFilmOverlayView.UiModel model) {
        a = activity;
        m = model;
    }

    // ------------------------------------------------------------ opening and closing

    /** Shows the first of files (already sorted); rollText goes in the caption. */
    void open(File[] files, String rollText) {
        close();
        this.files = files;
        this.rollText = rollText;
        index = 0;
        dir = 1;
        zoomIdx = 0;
        cx = cy = 0.5f;
        open = true;
        logged = 0;
        m.printInfo = true;
        show();
    }

    /** Another display shows the app (LCD or EVF): the pictures made for the one before are let go and read again. */
    void displayChanged() {
        if (!open) return;
        drop();
        show();
    }

    /** Gives every picture back. Safe to call twice. */
    void close() {
        open = false;
        drop();
    }

    private void drop() {
        gen++;
        if (flying != null) {
            BitmapFactory.Options o = flying.opts;
            if (o != null) o.requestCancelDecode();
        }
        if (flying == null && !open) releaseZoom();
        m.printBmp = null;
        m.printBusy = false;
        if (zoomBmp != null) zoomBmp.recycle();
        zoomBmp = null;
        for (int i = 0; i < cacheBmp.length; i++) {
            if (cacheBmp[i] != null) cacheBmp[i].recycle();
            cacheBmp[i] = null;
            cacheIdx[i] = -1;
        }
        shown = "";
    }

    // ------------------------------------------------------------ keys

    void key(int keyCode, int sc, int rep) {
        int n = files.length;
        if (!open || n == 0) return;
        boolean zoomed = zoomIdx > 0;
        if (SonyKeys.isDialPrev(sc)) {
            step(-1);
        } else if (SonyKeys.isDialNext(sc)) {
            step(1);
        } else if (SonyKeys.isLeft(keyCode, sc)) {
            if (zoomed) pan(-1, 0);
            else step(-1);
        } else if (SonyKeys.isRight(keyCode, sc)) {
            if (zoomed) pan(1, 0);
            else step(1);
        } else if (SonyKeys.isUp(keyCode, sc)) {
            if (zoomed) pan(0, -1);
            else if (rep == 0) toggleInfo();
        } else if (SonyKeys.isDown(keyCode, sc)) {
            if (zoomed) pan(0, 1);
            else if (rep == 0) toggleInfo();
        } else if (rep != 0) {
            return;
        } else if (SonyKeys.isEnter(keyCode, sc)) {
            zoomIdx = (zoomIdx + 1) % ZOOMS.length;
            if (zoomIdx == 0) cx = cy = 0.5f;
            show();
        } else if (SonyKeys.isMovie(sc)) {
            toggleInfo();
        }
    }

    /** TRASH or back: out of the zoom first. Returns false when the viewer should close. */
    boolean back() {
        if (open && zoomIdx > 0) {
            zoomIdx = 0;
            cx = cy = 0.5f;
            show();
            return true;
        }
        return false;
    }

    private void toggleInfo() {
        m.printInfo = !m.printInfo;
        a.redraw();
    }

    private void step(int d) {
        int n = files.length;
        index = ((index + d) % n + n) % n;
        dir = d;
        show();
    }

    private void pan(int dx, int dy) {
        float stepBy = 0.3f / ZOOMS[zoomIdx];
        cx = Math.max(0f, Math.min(1f, cx + dx * stepBy));
        cy = Math.max(0f, Math.min(1f, cy + dy * stepBy));
        show();
    }

    // ------------------------------------------------------------ what is on screen

    private Job want() {
        Job j = new Job();
        j.index = index;
        j.file = files[index];
        j.zoom = ZOOMS[zoomIdx];
        j.cx = cx;
        j.cy = cy;
        j.gen = gen;
        return j;
    }

    private int cached(int i) {
        for (int k = 0; k < cacheIdx.length; k++) {
            if (cacheIdx[k] == i && cacheBmp[k] != null) return k;
        }
        return -1;
    }

    /** The caption at once; the picture at once if it is in hand, otherwise when the worker brings it. */
    private void show() {
        File f = files[index];
        m.dPrintLeft = (index + 1) + " / " + files.length;
        m.dPrintMid = rollText + f.getName();
        m.dPrintRight = zoomIdx == 0 ? Lang.t("ENTER Zoom") : Lang.f("Zoom {0}x", ZOOMS[zoomIdx]);
        String key = want().key();
        if (!key.equals(shown)) {
            int k = zoomIdx == 0 ? cached(index) : -1;
            if (k >= 0) {
                put(cacheBmp[k], key, false);
            } else {
                m.printBusy = true;
                m.dPrintMsg = Lang.t("Bringing up the print...");
            }
        }
        // a read that nobody wants any more is told to stop
        if (flying != null && !flying.key().equals(key) && !(flying.zoom == 1 && near(flying.index))) {
            BitmapFactory.Options o = flying.opts;
            if (o != null) o.requestCancelDecode();
        }
        pump();
        a.redraw();
    }

    /** Puts b on screen as the view key. owned: a zoomed view, which the viewer recycles when replaced. */
    private void put(Bitmap b, String key, boolean owned) {
        Bitmap old = zoomBmp;
        m.printBmp = b;
        zoomBmp = owned ? b : null;
        if (old != null && old != b) old.recycle();
        shown = key;
        m.printBusy = false;
        m.dPrintMsg = "";
    }

    private boolean near(int i) {
        int n = files.length;
        return i == index || i == (index + 1) % n || i == (index + n - 1) % n;
    }

    /** Starts the next read, if none is under way: the view wanted now first, then the prints either side. */
    private void pump() {
        if (!open || flying != null) return;
        Job j = null;
        Job w = want();
        int n = files.length;
        if (!w.key().equals(shown)) {
            j = w;
        } else if (n > 1) {
            int ahead = ((index + dir) % n + n) % n;
            int behind = ((index - dir) % n + n) % n;
            if (cached(ahead) < 0) j = fit(ahead);
            else if (behind != ahead && cached(behind) < 0) j = fit(behind);
        }
        if (j == null) return;
        flying = j;
        final Job job = j;
        final int vw = a.overlay.getWidth();
        final int vh = a.overlay.getHeight();
        final float lh = a.overlay.H;
        final boolean to4 = Settings.get(a.storeState, Settings.SCREEN) == Settings.SCREEN_12BIT;
        Thread t = new Thread(new Runnable() {
            public void run() {
                try {
                    render(job, vw, vh, lh, to4);
                    if (job.bmp == null && job.err == null) job.err = Lang.t("This print cannot be shown");
                } catch (OutOfMemoryError e) {
                    job.err = Lang.t("Not enough memory to show this print");
                } catch (RuntimeException e) {
                    job.err = Lang.t("This print cannot be shown");
                    job.note = "FAIL " + e;
                }
                a.ui.post(new Runnable() {
                    public void run() {
                        done(job);
                    }
                });
            }
        }, "mfilm-print");
        t.start();
    }

    private Job fit(int i) {
        Job j = new Job();
        j.index = i;
        j.file = files[i];
        j.zoom = 1;
        j.cx = j.cy = 0.5f;
        j.gen = gen;
        return j;
    }

    private void done(Job j) {
        flying = null;
        if (j.note != null && logged < LOG_FIRST) {
            logged++;
            a.logger.info("print view: " + j.file.getName() + " " + j.note);
        }
        if (!open || j.gen != gen || m.screen != MFilmOverlayView.SCREEN_PRINTS) {
            if (j.bmp != null) j.bmp.recycle();
            if (!open) releaseZoom();
            else pump();        // the display changed under this read: on to the view wanted now
            return;
        }
        boolean wanted = j.key().equals(want().key());
        if (j.bmp == null) {
            if (wanted && j.opts != null && j.opts.mCancel) {
                // stopped by a later key press that came back to this view: read it again
            } else if (wanted) {
                m.printBusy = false;
                m.dPrintMsg = j.err != null ? j.err : Lang.t("This print cannot be shown");
                Bitmap old = zoomBmp;
                zoomBmp = null;
                m.printBmp = null;
                if (old != null) old.recycle();
                shown = j.key();
            }
        } else if (j.zoom == 1) {
            if (near(j.index)) {
                keep(j.index, j.bmp);
                if (wanted) put(j.bmp, j.key(), false);
            } else {
                j.bmp.recycle();
            }
        } else if (wanted) {
            // the worker may have moved the centre to keep the view on the print
            cx = j.outCx;
            cy = j.outCy;
            put(j.bmp, want().key(), true);
        } else {
            j.bmp.recycle();
        }
        pump();
        a.redraw();
    }

    /** Keeps a fitted picture, in place of the kept one furthest from the print on screen. */
    private void keep(int i, Bitmap b) {
        int slot = -1;
        for (int k = 0; k < cacheIdx.length; k++) {
            if (cacheIdx[k] == i || cacheBmp[k] == null) {
                slot = k;
                break;
            }
        }
        if (slot < 0) {
            for (int k = 0; k < cacheIdx.length; k++) {
                if (!near(cacheIdx[k])) {
                    slot = k;
                    break;
                }
            }
        }
        if (slot < 0) slot = 0;
        Bitmap old = cacheBmp[slot];
        if (old != null && old != b) {
            if (m.printBmp == old) m.printBmp = null;
            old.recycle();
        }
        cacheBmp[slot] = b;
        cacheIdx[slot] = i;
    }

    // ------------------------------------------------------------ the worker

    /**
     * The view j asks for, upright, in the framebuffer's squeezed pixels and (to4) its 16 levels: the whole
     * print at zoom 1, otherwise the part round the centre that fills the screen.
     */
    private void render(Job j, int vw, int vh, float lh, boolean to4) {
        if (vw <= 0 || vh <= 0) return;
        long t0 = System.currentTimeMillis();
        String path = j.file.getPath();
        BitmapFactory.Options b = new BitmapFactory.Options();
        b.inJustDecodeBounds = true;
        BitmapFactory.decodeFile(path, b);
        final int fw = b.outWidth, fh = b.outHeight;
        if (fw <= 0 || fh <= 0) return;
        int turn = 0;
        try {
            int or = new ExifInterface(path).getAttributeInt(ExifInterface.TAG_ORIENTATION, 1);
            turn = or == 3 ? 180 : (or == 6 ? 90 : (or == 8 ? 270 : 0));
        } catch (IOException ignored) {
            // shown as stored
        }
        boolean side = turn == 90 || turn == 270;
        float rw = side ? fh : fw;          // the upright print
        float rh = side ? fw : fh;
        float scale = Math.min(854f / rw, lh / rh) * j.zoom;      // screen units a print pixel
        float uw = Math.min(rw, 854f / scale);                      // the part that shows, upright
        float uh = Math.min(rh, lh / scale);
        float ux = Math.max(0f, Math.min(rw - uw, j.cx * rw - uw / 2f));
        float uy = Math.max(0f, Math.min(rh - uh, j.cy * rh - uh / 2f));
        j.outCx = (ux + uw / 2f) / rw;
        j.outCy = (uy + uh / 2f) / rh;
        int dw = Math.max(1, Math.round(uw * scale * vw / 854f));
        int dh = Math.max(1, Math.round(uh * scale * vh / lh));
        // that part in the file's own turn
        float x0, y0, x1, y1;
        if (turn == 90) {
            x0 = uy;
            x1 = uy + uh;
            y0 = fh - ux - uw;
            y1 = fh - ux;
        } else if (turn == 270) {
            x0 = fw - uy - uh;
            x1 = fw - uy;
            y0 = ux;
            y1 = ux + uw;
        } else if (turn == 180) {
            x0 = fw - ux - uw;
            x1 = fw - ux;
            y0 = fh - uy - uh;
            y1 = fh - uy;
        } else {
            x0 = ux;
            x1 = ux + uw;
            y0 = uy;
            y1 = uy + uh;
        }
        boolean whole = j.zoom == 1;
        int needW = side ? dh : dw, needH = side ? dw : dh;
        Bitmap out;
        String how;
        long t1;
        if (whole) {
            // read at a half or a quarter while that still gives (nearly) a print pixel for every screen pixel
            int sample = 1;
            while (fw / (sample * 2) >= needW * 9 / 10 && fh / (sample * 2) >= needH * 9 / 10) sample *= 2;
            BitmapFactory.Options o = new BitmapFactory.Options();
            o.inSampleSize = sample;
            o.inPreferredConfig = Bitmap.Config.ARGB_8888;
            o.inDither = false;
            j.opts = o;
            Bitmap src = BitmapFactory.decodeFile(path, o);
            if (src == null) return;
            t1 = System.currentTimeMillis();
            int sw = src.getWidth(), sh = src.getHeight();
            try {
                out = Bitmap.createBitmap(dw, dh, Bitmap.Config.ARGB_8888);
            } catch (OutOfMemoryError e) {
                src.recycle();
                throw e;
            }
            Matrix mx = new Matrix();
            mx.postTranslate(-sw / 2f, -sh / 2f);
            mx.postRotate(turn);
            mx.postScale(dw / (side ? (float) sh : sw), dh / (side ? (float) sw : sh));
            mx.postTranslate(dw / 2f, dh / 2f);
            new Canvas(out).drawBitmap(src, mx, new Paint(Paint.FILTER_BITMAP_FLAG));
            src.recycle();
            how = "whole 1/" + sample + " " + sw + "x" + sh;
        } else {
            if (zoomSrc == null || !j.file.equals(zoomFile)) {
                releaseZoom();
                int s2 = 1;
                while (fw / s2 > 1400) s2 *= 2;
                BitmapFactory.Options o = new BitmapFactory.Options();
                o.inSampleSize = s2;
                o.inPreferredConfig = Bitmap.Config.RGB_565;        // half the memory; the LCD shows less
                o.inDither = true;
                j.opts = o;
                zoomSrc = BitmapFactory.decodeFile(path, o);
                if (zoomSrc == null) return;
                zoomFile = j.file;
                zoomSample = s2;
                how = "cut, read 1/" + s2;
            } else {
                how = "cut, held 1/" + zoomSample;
            }
            t1 = System.currentTimeMillis();
            // the part's centre and size in the held picture's pixels
            float k = (float) zoomSrc.getWidth() / fw;
            float pcx = (x0 + x1) / 2f * k, pcy = (y0 + y1) / 2f * k;
            float pw = (x1 - x0) * k, ph = (y1 - y0) * k;
            out = Bitmap.createBitmap(dw, dh, Bitmap.Config.ARGB_8888);
            Matrix mx = new Matrix();
            mx.postTranslate(-pcx, -pcy);
            mx.postRotate(turn);
            mx.postScale(dw / (side ? ph : pw), dh / (side ? pw : ph));
            mx.postTranslate(dw / 2f, dh / 2f);
            new Canvas(out).drawBitmap(zoomSrc, mx, new Paint(Paint.FILTER_BITMAP_FLAG));
            how += " " + Math.round(pw) + "x" + Math.round(ph);
        }
        long t2 = System.currentTimeMillis();
        j.bmp = to4 ? Dither.copy4bit(out) : out;
        j.note = "zoom=" + j.zoom + " " + how + " read=" + (t1 - t0) + "ms fit=" + (t2 - t1) + "ms dither="
                + (System.currentTimeMillis() - t2) + "ms";
    }

    /** One view of a print, read here and now: for the PC preview's tests. */
    Bitmap view(File f, int zoom, float cx, float cy, int vw, int vh, boolean to4, String[] note) {
        return view(f, zoom, cx, cy, vw, vh, MFilmOverlayView.H0, to4, note);
    }

    Bitmap view(File f, int zoom, float cx, float cy, int vw, int vh, float lh, boolean to4, String[] note) {
        Job j = new Job();
        j.file = f;
        j.zoom = zoom;
        j.cx = cx;
        j.cy = cy;
        render(j, vw, vh, lh, to4);
        if (note != null) note[0] = j.note + " centre=" + j.outCx + "," + j.outCy;
        return j.bmp;
    }

    /** Lets go of the print held for zooming. Only while no read is under way, or by the read itself. */
    private void releaseZoom() {
        if (zoomSrc != null) zoomSrc.recycle();
        zoomSrc = null;
        zoomFile = null;
    }
}
