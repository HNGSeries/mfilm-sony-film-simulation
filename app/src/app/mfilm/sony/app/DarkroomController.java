package app.mfilm.sony.app;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.media.ExifInterface;
import android.os.StatFs;
import android.os.SystemClock;
import android.view.WindowManager;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

import app.mfilm.sony.dark.FilmDeveloper;
import app.mfilm.sony.dark.FilmLook;
import app.mfilm.sony.dark.PrintStore;
import app.mfilm.sony.roll.DcimScanner;
import app.mfilm.sony.roll.FilmCatalog;
import app.mfilm.sony.roll.RollLog;

/**
 * The darkroom: develops a finished roll's ARW files into prints, in the camera.
 *
 * Three screens: the list of finished rolls (SCREEN_DARK), the developing screen (SCREEN_DEVELOP) and the
 * print viewer (SCREEN_PRINTS). Safety, as everywhere in M-Film: DCIM is only read; prints are written only
 * to MFILM/ROLLnnn/Rnnn_Fnn.JPG, each as a .TMP file that is renamed when it is whole.
 *
 * Developing runs on its own thread, a frame at a time ({@link FilmDeveloper} streams the picture in bands,
 * so it fits the camera's 24 MB heap). The camera itself is released while a roll develops (the sensor and
 * live view need not run for twenty minutes) and opened again afterwards. A roll can be stopped after the
 * frame in hand; developing it again later skips the prints that already exist.
 */
final class DarkroomController {
    /** A Medium print is about 2 MB; developing does not start, or stops, when the card has less than this. */
    private static final long MIN_FREE_MB = 60L;
    private static final long UI_STEP_MS = 250L;

    private final MFilmActivity a;
    private final MFilmOverlayView.UiModel m;

    private long listSeq;
    private long printSeq;
    private volatile boolean devRunning;
    private volatile boolean devStopAsked;
    private volatile boolean devAbort;
    private MFilmOverlayView.DarkRoll devRoll;
    private MFilmOverlayView.DarkRoll printRoll;
    private File[] printFiles = new File[0];
    private int printIndex;

    DarkroomController(MFilmActivity activity, MFilmOverlayView.UiModel model) {
        a = activity;
        m = model;
    }

    boolean developing() {
        return devRunning;
    }

    // ------------------------------------------------------------ the rolls

    /** Opens the list and reads the rolls on the card (off the UI thread). */
    void open() {
        a.refreshSystemTelemetry();
        final int keep = selected() != null ? selected().roll.rollNumber : -1;
        a.setScreen(MFilmOverlayView.SCREEN_DARK);
        m.darkRolls = null;
        m.dDarkSub = "Develop a finished roll into prints, here in the camera";
        a.redraw();
        final long seq = ++listSeq;
        final File mfilm = a.mfilmDir;
        Thread t = new Thread(new Runnable() {
            public void run() {
                final ArrayList<MFilmOverlayView.DarkRoll> list = new ArrayList<MFilmOverlayView.DarkRoll>();
                try {
                    List<RollLog> all = a.rollStore.loadAllRolls();
                    for (int i = all.size() - 1; i >= 0; i--) {      // newest first
                        RollLog r = all.get(i);
                        if (r.isRewound() && !r.frames.isEmpty()) list.add(describe(r, mfilm));
                    }
                } catch (RuntimeException e) {
                    a.logger.info("WARN darkroom list: " + e);
                }
                a.ui.post(new Runnable() {
                    public void run() {
                        if (seq != listSeq || m.screen != MFilmOverlayView.SCREEN_DARK) return;
                        m.darkRolls = list;
                        m.darkCursor = 0;
                        for (int i = 0; i < list.size(); i++) {
                            if (list.get(i).roll.rollNumber == keep) m.darkCursor = i;
                        }
                        scrollToCursor();
                        int todo = 0;
                        for (int i = 0; i < list.size(); i++) {
                            if (list.get(i).statusKind <= 1) todo++;
                        }
                        if (list.isEmpty()) m.dDarkSub = "Develop a finished roll into prints, here in the camera";
                        else if (todo == 0) m.dDarkSub = "Every finished roll is developed";
                        else m.dDarkSub = todo + (todo == 1 ? " roll" : " rolls") + " to develop";
                        a.redraw();
                    }
                });
            }
        }, "mfilm-dark-list");
        t.start();
    }

    private static MFilmOverlayView.DarkRoll describe(RollLog r, File mfilm) {
        MFilmOverlayView.DarkRoll d = new MFilmOverlayView.DarkRoll();
        d.roll = r;
        d.film = FilmCatalog.byKey(r.filmKey);
        d.label = "ROLL " + r.rollId();
        d.name = d.film != null ? d.film.name : r.filmKey;
        int raw = 0;
        int prints = 0;
        for (int i = 0; i < r.frames.size(); i++) {
            RollLog.Frame f = r.frames.get(i);
            if (f.jpegOnly) continue;
            raw++;
            if (PrintStore.hasPrint(mfilm, r.rollNumber, f.no)) prints++;
        }
        d.raw = raw;
        d.prints = prints;
        String day = r.rewound != null && r.rewound.length() >= 10 ? r.rewound.substring(0, 10) : "";
        int n = r.frames.size();
        d.meta = n + (n == 1 ? " frame" : " frames") + (day.length() > 0 ? " · " + day : "");
        if (raw == 0) {
            d.status = "NO RAW";
            d.statusKind = 3;
        } else if (prints == 0) {
            d.status = "TO DEVELOP";
            d.statusKind = 0;
        } else if (prints < raw) {
            d.status = prints + "/" + raw + " PRINTS";
            d.statusKind = 1;
        } else {
            d.status = "DEVELOPED";
            d.statusKind = 2;
        }
        return d;
    }

    private MFilmOverlayView.DarkRoll selected() {
        List<MFilmOverlayView.DarkRoll> l = m.darkRolls;
        if (l == null || l.isEmpty()) return null;
        return l.get(Math.max(0, Math.min(m.darkCursor, l.size() - 1)));
    }

    private void scrollToCursor() {
        if (m.darkCursor < m.darkTop) m.darkTop = m.darkCursor;
        if (m.darkCursor >= m.darkTop + ScenePainter.DARK_ROWS) m.darkTop = m.darkCursor - ScenePainter.DARK_ROWS + 1;
        if (m.darkTop < 0) m.darkTop = 0;
    }

    private void say(String s) {
        m.dDarkSub = s;
        a.redraw();
    }

    // ------------------------------------------------------------ keys

    void onKey(int keyCode, int sc, int rep) {
        switch (m.screen) {
            case MFilmOverlayView.SCREEN_DARK:
                listKey(keyCode, sc, rep);
                break;
            case MFilmOverlayView.SCREEN_DEVELOP:
                if (rep != 0) return;
                if (devRunning) return;                       // only TRASH (stop) does anything meanwhile
                if (A5000Keys.isEnter(keyCode, sc) || A5000Keys.isPlayback(keyCode, sc)) {
                    if (devRoll != null) showPrints(devRoll);
                } else if (A5000Keys.isMenu(keyCode, sc)) {
                    open();
                }
                break;
            case MFilmOverlayView.SCREEN_PRINTS:
                printKey(keyCode, sc, rep);
                break;
            default:
                break;
        }
    }

    /** TRASH / back on one of the darkroom's screens. */
    void back() {
        switch (m.screen) {
            case MFilmOverlayView.SCREEN_DARK:
                listSeq++;
                a.goHome();
                break;
            case MFilmOverlayView.SCREEN_DEVELOP:
                if (devRunning) {
                    devStopAsked = true;
                    m.devStopping = true;
                    a.redraw();
                } else {
                    open();
                }
                break;
            case MFilmOverlayView.SCREEN_PRINTS:
                printSeq++;
                open();
                break;
            default:
                break;
        }
    }

    private void listKey(int keyCode, int sc, int rep) {
        int n = m.darkRolls != null ? m.darkRolls.size() : 0;
        if (A5000Keys.isUp(keyCode, sc) || A5000Keys.isDialPrev(sc)) {
            if (n > 0 && m.darkCursor > 0) {
                m.darkCursor--;
                scrollToCursor();
                a.redraw();
            }
            return;
        }
        if (A5000Keys.isDown(keyCode, sc) || A5000Keys.isDialNext(sc)) {
            if (n > 0 && m.darkCursor < n - 1) {
                m.darkCursor++;
                scrollToCursor();
                a.redraw();
            }
            return;
        }
        if (rep != 0) return;
        MFilmOverlayView.DarkRoll d = selected();
        if (A5000Keys.isEnter(keyCode, sc)) {
            if (d == null) return;
            if (d.statusKind == 2) showPrints(d);
            else startDevelop(d);
        } else if (A5000Keys.isPlayback(keyCode, sc)) {
            if (d == null) return;
            if (d.prints > 0) showPrints(d);
            else say("No prints of Roll " + d.roll.rollId() + " yet: CTR develops it");
        } else if (A5000Keys.isMenu(keyCode, sc)) {
            listSeq++;
            a.goHome();
        }
    }

    // ------------------------------------------------------------ developing

    private void startDevelop(final MFilmOverlayView.DarkRoll d) {
        if (devRunning) return;
        a.refreshSystemTelemetry();
        if (d.raw == 0) {
            say("Roll " + d.roll.rollId() + " was shot as JPEG only: there is no RAW to develop");
            return;
        }
        if (m.cardFreeMb >= 0 && m.cardFreeMb < MIN_FREE_MB) {
            say("The card is almost full: free " + MIN_FREE_MB + " MB to develop a roll");
            return;
        }
        if (m.batteryPct >= 0 && m.batteryPct < 10) {
            say("The battery is too low to develop a roll");
            return;
        }
        devRoll = d;
        devRunning = true;
        devStopAsked = false;
        devAbort = false;
        a.setScreen(MFilmOverlayView.SCREEN_DEVELOP);
        String film = d.film != null ? d.film.displayName() : d.roll.filmKey;
        m.dDevTitle = ("DEVELOPING ROLL " + d.roll.rollId() + " · " + film).toUpperCase(Locale.US);
        m.dDevFrame = "Roll " + d.roll.rollId();
        m.dDevStage = "Mixing the chemistry";
        m.devPermille = 0;
        m.devDone = false;
        m.devError = false;
        m.devStopping = false;
        m.devAlpha = 255;

        // nothing else needs the camera meanwhile: let the sensor and live view rest, keep the screen awake
        a.getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        a.setAutoPowerOff(false);
        if (a.camera != null) a.camera.release("darkroom");

        final Options opt = new Options();
        opt.scale = Settings.get(a.storeState, Settings.PRINT_SIZE) == 0 ? 4 : 2;
        opt.grain = Settings.on(a.storeState, Settings.GRAIN);
        opt.stamp = Settings.on(a.storeState, Settings.STAMP);
        opt.to4 = Settings.get(a.storeState, Settings.SCREEN) == Settings.SCREEN_12BIT;
        opt.viewW = a.overlay.getWidth();
        opt.viewH = a.overlay.getHeight();
        a.logger.info("darkroom: develop roll " + d.roll.rollId() + " film=" + d.roll.filmKey + " raw=" + d.raw
                + " prints=" + d.prints + " scale=1/" + opt.scale + " grain=" + opt.grain + " stamp=" + opt.stamp
                + " card=" + m.cardFreeMb + "MB batt=" + m.batteryPct + "%");
        a.redraw();
        Thread t = new Thread(new Runnable() {
            public void run() {
                developRoll(d, opt);
            }
        }, "mfilm-develop");
        t.setPriority(Thread.NORM_PRIORITY - 1);
        t.start();
    }

    private static final class Options {
        int scale;
        boolean grain;
        boolean stamp;
        boolean to4;
        int viewW;
        int viewH;
    }

    /** Worker thread. Everything it shows goes through a.ui. */
    private void developRoll(final MFilmOverlayView.DarkRoll d, final Options opt) {
        final RollLog roll = d.roll;
        final File mfilm = a.mfilmDir;
        final ArrayList<RollLog.Frame> frames = new ArrayList<RollLog.Frame>();
        for (int i = 0; i < roll.frames.size(); i++) {
            if (!roll.frames.get(i).jpegOnly) frames.add(roll.frames.get(i));
        }
        final int n = frames.size();
        int made = 0;
        int had = 0;
        int failed = 0;
        String error = null;
        final int[][] last = new int[1][];
        final int[] lastSize = new int[2];

        byte[] lut = null;
        FilmLook look = FilmLook.of(roll.filmKey);
        InputStream in = null;
        try {
            in = a.getAssets().open("looks/" + roll.filmKey + ".lut");
            lut = FilmDeveloper.readLut(in);
        } catch (IOException e) {
            error = "No colour table for this film in the app";
            a.logger.info("FAIL darkroom: looks/" + roll.filmKey + ".lut: " + e);
        } finally {
            if (in != null) {
                try {
                    in.close();
                } catch (IOException ignored) {
                    // nothing to do
                }
            }
        }
        if (look == null && error == null) error = "This film has no darkroom recipe";

        File dir = PrintStore.rollDir(mfilm, roll.rollNumber);
        if (error == null && !dir.isDirectory() && !dir.mkdirs()) error = "Cannot make " + dir.getName() + " on the card";
        if (error == null) PrintStore.sweepTemp(mfilm, roll.rollNumber);

        long workMs = 0L;
        for (int i = 0; error == null && i < n; i++) {
            if (devAbort || devStopAsked) break;
            final RollLog.Frame f = frames.get(i);
            final File out = PrintStore.printFile(mfilm, roll.rollNumber, f.no);
            if (out.isFile() && out.length() > 0) {
                had++;
                continue;
            }
            if (freeMb() < MIN_FREE_MB) {
                error = "The card is full";
                break;
            }
            File arw = findArw(f);
            if (arw == null) {
                failed++;
                a.logger.info("WARN darkroom: frame " + f.no + " " + f.filename + " not found in DCIM");
                continue;
            }
            final int index = i;
            int left = n - i;
            final String eta = made > 0 ? " · about " + minutes(workMs / made * left) + " left" : "";
            final String frameText = "Frame " + (i + 1) + " of " + n;
            post(frameText, "Reading the negative" + eta, index * 1000 / n);

            FilmDeveloper.Options o = new FilmDeveloper.Options();
            o.scale = opt.scale;
            o.grain = opt.grain;
            o.stamp = opt.stamp ? f.when : null;
            o.seed = roll.rollNumber * 1000L + f.no;
            long t0 = SystemClock.uptimeMillis();
            try {
                FilmDeveloper.Result res = FilmDeveloper.develop(arw, out, look, lut, o, new FilmDeveloper.Watcher() {
                    private long shown;

                    public void progress(int stage, int permille) {
                        long now = SystemClock.uptimeMillis();
                        if (now - shown < UI_STEP_MS) return;
                        shown = now;
                        post(frameText, (stage == FilmDeveloper.STAGE_READING ? "Reading the negative"
                                : (stage == FilmDeveloper.STAGE_DEVELOPING ? "In the developer" : "Fixed and washed"))
                                + eta, (index * 1000 + Math.max(0, Math.min(1000, permille))) / n);
                    }

                    public boolean cancelled() {
                        return devAbort;
                    }

                    public void preview(int[] argb, int w, int h) {
                        last[0] = argb.clone();
                        lastSize[0] = w;
                        lastSize[1] = h;
                        showPreview(argb, w, h, true, opt);
                    }
                });
                made++;
                workMs += SystemClock.uptimeMillis() - t0;
                a.logger.info("darkroom: frame " + f.no + " -> " + out.getName() + " " + res.width + "x" + res.height
                        + " ev=" + res.ev + " read=" + res.readMs + "ms total=" + res.totalMs + "ms");
            } catch (FilmDeveloper.Cancelled e) {
                break;
            } catch (IOException e) {
                failed++;
                a.logger.info("FAIL darkroom: frame " + f.no + " " + arw.getName() + ": " + e);
            } catch (RuntimeException e) {
                failed++;
                a.logger.info("FAIL darkroom: frame " + f.no + " " + arw.getName() + " (runtime): " + e);
            } catch (OutOfMemoryError e) {
                failed++;
                a.logger.info("FAIL darkroom: frame " + f.no + " " + arw.getName() + ": out of memory");
                System.gc();
            }
        }
        PrintStore.sweepTemp(mfilm, roll.rollNumber);
        if (last[0] != null && !devAbort) showPreview(last[0], lastSize[0], lastSize[1], false, opt);

        final int fMade = made;
        final int fHad = had;
        final int fFailed = failed;
        final String fError = error;
        final boolean stopped = devAbort || devStopAsked;
        a.ui.post(new Runnable() {
            public void run() {
                finish(d, n, fMade, fHad, fFailed, fError, stopped);
            }
        });
    }

    private void finish(MFilmOverlayView.DarkRoll d, int n, int made, int had, int failed, String error,
                        boolean stopped) {
        devRunning = false;
        a.getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        if (!a.paused) {
            a.setAutoPowerOff(true);
            if (a.camera != null && !a.camera.isOpen()) a.camera.open();
        }
        d.prints = Math.min(d.raw, had + made);
        int total = had + made;
        m.devDone = true;
        m.devStopping = false;
        m.devError = error != null || (failed > 0 && total == 0);
        if (error != null) {
            m.dDevFrame = "Stopped";
            m.dDevStage = error + (total > 0 ? " · " + total + " of " + n + " prints are on the card" : "");
        } else if (stopped) {
            m.dDevFrame = "Stopped";
            m.dDevStage = total + " of " + n + " prints so far · develop the roll again for the rest";
        } else {
            m.dDevFrame = total + (total == 1 ? " print" : " prints");
            m.dDevStage = "In MFILM/" + PrintStore.rollDir(a.mfilmDir, d.roll.rollNumber).getName() + " on the card"
                    + (failed > 0 ? " · " + failed + " failed (see MFILM.LOG)" : "");
            m.devPermille = 1000;
        }
        a.logger.info("darkroom: roll " + d.roll.rollId() + " made=" + made + " had=" + had + " failed=" + failed
                + (stopped ? " stopped" : "") + (error != null ? " error=" + error : ""));
        a.logger.flushAtomic();
        a.refreshSystemTelemetry();
        a.redraw();
    }

    private void post(final String frame, final String stage, final int permille) {
        a.ui.post(new Runnable() {
            public void run() {
                if (!devRunning) return;
                m.dDevFrame = frame;
                m.dDevStage = stage;
                m.devPermille = permille;
                a.redraw();
            }
        });
    }

    /** Worker thread: the small picture for the tray, red under the safelight until the roll is done. */
    private void showPreview(int[] argb, int w, int h, boolean red, Options opt) {
        if (opt.viewW <= 0 || opt.viewH <= 0) return;
        float s = Math.min(340f / w, 227f / h);
        int dw = Math.round(w * s * opt.viewW / 854f);
        int dh = Math.round(h * s * opt.viewH / 480f);
        final Bitmap b = Dither.picture(argb, w, h, dw, dh, red, opt.to4);
        if (b == null) return;
        a.ui.post(new Runnable() {
            public void run() {
                if (m.screen != MFilmOverlayView.SCREEN_DEVELOP) {
                    b.recycle();
                    return;
                }
                Bitmap old = m.devPreview;
                m.devPreview = b;
                if (old != null) old.recycle();
                a.redraw();
            }
        });
    }

    private File findArw(RollLog.Frame f) {
        if (f.filename == null) return null;
        File dir = DcimScanner.findDir(a.dcimDir, f.dirNo);
        if (dir == null) return null;
        String name = f.filename;
        int dot = name.lastIndexOf('.');
        String arwName = (dot > 0 ? name.substring(0, dot) : name) + ".ARW";
        File arw = new File(dir, arwName);
        return arw.isFile() ? arw : null;
    }

    private long freeMb() {
        try {
            StatFs sf = new StatFs(a.mfilmDir.getParentFile().getPath());
            return ((long) sf.getAvailableBlocks() * (long) sf.getBlockSize()) / (1024L * 1024L);
        } catch (Throwable t) {
            return Long.MAX_VALUE;      // cannot tell: the write itself will say if the card is full
        }
    }

    private static String minutes(long ms) {
        long min = (ms + 30000L) / 60000L;
        return min <= 0 ? "a minute" : (min + " min");
    }

    // ------------------------------------------------------------ the prints

    private void showPrints(MFilmOverlayView.DarkRoll d) {
        File[] fs = PrintStore.rollDir(a.mfilmDir, d.roll.rollNumber).listFiles();
        ArrayList<File> jpgs = new ArrayList<File>();
        if (fs != null) {
            for (int i = 0; i < fs.length; i++) {
                String name = fs[i].getName().toUpperCase(Locale.US);
                if (name.startsWith("R") && name.endsWith(".JPG") && fs[i].length() > 0) jpgs.add(fs[i]);
            }
        }
        if (jpgs.isEmpty()) {
            if (m.screen == MFilmOverlayView.SCREEN_DARK) say("No prints of Roll " + d.roll.rollId() + " yet: CTR develops it");
            return;
        }
        printFiles = jpgs.toArray(new File[jpgs.size()]);
        Arrays.sort(printFiles);
        printRoll = d;
        printIndex = 0;
        m.printInfo = true;
        a.setScreen(MFilmOverlayView.SCREEN_PRINTS);
        loadPrint();
    }

    private void printKey(int keyCode, int sc, int rep) {
        int n = printFiles.length;
        if (n == 0) return;
        if (A5000Keys.isLeft(keyCode, sc) || A5000Keys.isDialPrev(sc)) {
            printIndex = (printIndex + n - 1) % n;
            loadPrint();
        } else if (A5000Keys.isRight(keyCode, sc) || A5000Keys.isDialNext(sc)) {
            printIndex = (printIndex + 1) % n;
            loadPrint();
        } else if (rep != 0) {
            return;
        } else if (A5000Keys.isEnter(keyCode, sc) || A5000Keys.isUp(keyCode, sc) || A5000Keys.isDown(keyCode, sc)) {
            m.printInfo = !m.printInfo;
            a.redraw();
        } else if (A5000Keys.isPlayback(keyCode, sc) || A5000Keys.isMenu(keyCode, sc)) {
            back();
        }
    }

    /** Shows print printIndex: its caption at once, the picture when it has been read (off the UI thread). */
    private void loadPrint() {
        final File f = printFiles[printIndex];
        String film = printRoll != null && printRoll.film != null ? printRoll.film.displayName()
                : (printRoll != null ? printRoll.roll.filmKey : "");
        m.dPrintLeft = (printIndex + 1) + " / " + printFiles.length;
        m.dPrintMid = (printRoll != null ? "Roll " + printRoll.roll.rollId() + " · " : "") + film + " · " + f.getName();
        m.dPrintRight = "Print";
        m.dPrintMsg = "Bringing up the print...";
        a.redraw();
        final long seq = ++printSeq;
        final int vw = a.overlay.getWidth();
        final int vh = a.overlay.getHeight();
        final boolean to4 = Settings.get(a.storeState, Settings.SCREEN) == Settings.SCREEN_12BIT;
        Thread t = new Thread(new Runnable() {
            public void run() {
                Bitmap b = null;
                String msg = null;
                try {
                    b = decodePrint(f, vw, vh, to4);
                    if (b == null) msg = "This print cannot be shown";
                } catch (OutOfMemoryError e) {
                    msg = "Not enough memory to show this print";
                } catch (RuntimeException e) {
                    msg = "This print cannot be shown";
                }
                final Bitmap pic = b;
                final String say = msg;
                a.ui.post(new Runnable() {
                    public void run() {
                        if (seq != printSeq || m.screen != MFilmOverlayView.SCREEN_PRINTS) {
                            if (pic != null) pic.recycle();
                            return;
                        }
                        Bitmap old = m.printBmp;
                        m.printBmp = pic;
                        if (old != null) old.recycle();
                        m.dPrintMsg = say != null ? say : "";
                        a.redraw();
                    }
                });
            }
        }, "mfilm-print");
        t.start();
    }

    /**
     * The print fitted to the screen, upright, in the framebuffer's squeezed pixels and (to4) its 16 levels.
     * Read at a half or a quarter of its size, which is still more than the screen shows.
     */
    private static Bitmap decodePrint(File f, int vw, int vh, boolean to4) {
        if (vw <= 0 || vh <= 0) return null;
        BitmapFactory.Options o = new BitmapFactory.Options();
        o.inJustDecodeBounds = true;
        BitmapFactory.decodeFile(f.getPath(), o);
        if (o.outWidth <= 0 || o.outHeight <= 0) return null;
        int sample = 1;
        while (o.outWidth / (sample * 2) >= 640 && o.outHeight / (sample * 2) >= 420) sample *= 2;
        BitmapFactory.Options o2 = new BitmapFactory.Options();
        o2.inSampleSize = sample;
        o2.inPreferredConfig = Bitmap.Config.ARGB_8888;
        o2.inDither = false;
        Bitmap src = BitmapFactory.decodeFile(f.getPath(), o2);
        if (src == null) return null;
        int turn = 0;
        try {
            int or = new ExifInterface(f.getPath()).getAttributeInt(ExifInterface.TAG_ORIENTATION, 1);
            turn = or == 3 ? 180 : (or == 6 ? 90 : (or == 8 ? 270 : 0));
        } catch (IOException ignored) {
            // shown as stored
        }
        int sw = src.getWidth();
        int sh = src.getHeight();
        boolean side = turn == 90 || turn == 270;
        float rw = side ? sh : sw;
        float rh = side ? sw : sh;
        float s = Math.min(854f / rw, 480f / rh);
        int dw = Math.max(1, Math.round(rw * s * vw / 854f));
        int dh = Math.max(1, Math.round(rh * s * vh / 480f));
        Bitmap out;
        try {
            out = Bitmap.createBitmap(dw, dh, Bitmap.Config.ARGB_8888);
        } catch (OutOfMemoryError e) {
            src.recycle();
            throw e;
        }
        Matrix mx = new Matrix();
        mx.postTranslate(-sw / 2f, -sh / 2f);
        mx.postRotate(turn);
        mx.postScale(dw / rw, dh / rh);
        mx.postTranslate(dw / 2f, dh / 2f);
        Paint p = new Paint(Paint.FILTER_BITMAP_FLAG);
        new Canvas(out).drawBitmap(src, mx, p);
        src.recycle();
        return to4 ? Dither.copy4bit(out) : out;
    }

    // ------------------------------------------------------------ lifecycle

    /** The app is leaving the screen: stop after the band in hand; the frame's .TMP is swept away. */
    void onPause() {
        devAbort = true;
        listSeq++;
        printSeq++;
    }

    /** Called when a darkroom screen is left: its pictures are given back. */
    void leaving(int screen) {
        if (screen == MFilmOverlayView.SCREEN_PRINTS) {
            printSeq++;
            Bitmap old = m.printBmp;
            m.printBmp = null;
            if (old != null) old.recycle();
        } else if (screen == MFilmOverlayView.SCREEN_DEVELOP) {
            Bitmap old = m.devPreview;
            m.devPreview = null;
            if (old != null) old.recycle();
        }
    }
}
