package app.mfilm.sony.app;

import android.graphics.Bitmap;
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
import app.mfilm.sony.roll.Lang;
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
 * frame in hand; developing it again later skips the prints that already exist. MOVIE on a developed roll
 * develops all of it again with the settings of the moment (a date stamp switched on afterwards, say).
 * While a roll develops ENTER rests the screen ({@link PanelPower}): dimmed, then off; any other key lights it.
 */
final class DarkroomController {
    /** A Medium print is about 1.5 MB; developing does not start, or stops, when the card has less than this. */
    private static final long MIN_FREE_MB = 60L;
    private static final long UI_STEP_MS = 250L;

    private final MFilmActivity a;
    private final MFilmOverlayView.UiModel m;

    private long listSeq;
    private volatile boolean devRunning;
    private volatile boolean devStopAsked;
    private volatile boolean devAbort;
    private MFilmOverlayView.DarkRoll devRoll;
    private final PrintViewer viewer;
    /** The roll MOVIE was pressed on once: a second press develops it again. */
    private int againAsked = -1;
    /** The roll in the camera that ENTER was pressed on once: a second press rewinds it. */
    private int rewindAsked = -1;
    /** What the list says under its title when nothing else needs saying. */
    private String listSub = "";

    DarkroomController(MFilmActivity activity, MFilmOverlayView.UiModel model) {
        a = activity;
        m = model;
        viewer = new PrintViewer(activity, model);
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
        m.dDarkSub = Lang.t("Develop a finished roll into prints, here in the camera");
        a.redraw();
        final long seq = ++listSeq;
        final File mfilm = a.mfilmDir;
        Thread t = new Thread(new Runnable() {
            public void run() {
                final ArrayList<MFilmOverlayView.DarkRoll> list = new ArrayList<MFilmOverlayView.DarkRoll>();
                try {
                    List<RollLog> all = a.rollStore.loadAllRolls();
                    // the roll still in the camera comes first: it can be rewound from here
                    RollLog active = a.storeState != null ? a.storeState.activeRoll : null;
                    if (active != null) list.add(describeActive(active));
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
                        int finished = 0;
                        for (int i = 0; i < list.size(); i++) {
                            if (list.get(i).statusKind <= 1) todo++;
                            if (list.get(i).statusKind != IN_CAMERA) finished++;
                        }
                        if (finished == 0) listSub = Lang.t("Develop a finished roll into prints, here in the camera");
                        else if (todo == 0) listSub = Lang.t("Every finished roll is developed");
                        else listSub = todo == 1 ? Lang.t("1 roll to develop") : Lang.f("{0} rolls to develop", todo);
                        m.dDarkSub = subFor(selected());
                        a.redraw();
                    }
                });
            }
        }, "mfilm-dark-list");
        t.start();
    }

    /** statusKind of the roll still in the camera (MFilmOverlayView.DarkRoll). */
    static final int IN_CAMERA = 4;

    private static MFilmOverlayView.DarkRoll describeActive(RollLog r) {
        MFilmOverlayView.DarkRoll d = new MFilmOverlayView.DarkRoll();
        d.roll = r;
        d.film = FilmCatalog.byKey(r.filmKey);
        d.label = Lang.f("ROLL {0}", r.rollId()) + " · " + Lang.t("IN THE CAMERA");
        d.name = d.film != null ? d.film.name : r.filmKey;
        int n = r.shotCount();
        d.meta = Lang.f("{0} of {1} frames shot", n, r.exposures);
        d.status = Lang.t("REWIND");
        d.statusKind = IN_CAMERA;
        return d;
    }

    /** The line under the title for the selected roll. */
    private String subFor(MFilmOverlayView.DarkRoll d) {
        if (d != null && d.statusKind == IN_CAMERA) {
            return d.roll.shotCount() == 0 ? Lang.f("Nothing is shot on Roll {0} yet", d.roll.rollId())
                    : Lang.f("ENTER rewinds Roll {0} so it can be developed", d.roll.rollId());
        }
        return listSub;
    }

    private static MFilmOverlayView.DarkRoll describe(RollLog r, File mfilm) {
        MFilmOverlayView.DarkRoll d = new MFilmOverlayView.DarkRoll();
        d.roll = r;
        d.film = FilmCatalog.byKey(r.filmKey);
        d.label = Lang.f("ROLL {0}", r.rollId());
        d.name = d.film != null ? d.film.name : r.filmKey;
        int raw = 0;
        int prints = 0;
        for (int i = 0; i < r.frames.size(); i++) {
            RollLog.Frame f = r.frames.get(i);
            raw++;      // a frame with no RAW is developed from its JPEG
            if (PrintStore.hasPrint(mfilm, r.rollNumber, f.no)) prints++;
        }
        d.raw = raw;
        d.prints = prints;
        String day = r.rewound != null && r.rewound.length() >= 10 ? r.rewound.substring(0, 10) : "";
        int n = r.frames.size();
        d.meta = (n == 1 ? Lang.t("1 frame") : Lang.f("{0} frames", n)) + (day.length() > 0 ? " · " + day : "");
        if (raw == 0) {
            d.status = Lang.t("NO RAW");
            d.statusKind = 3;
        } else if (prints == 0) {
            d.status = Lang.t("TO DEVELOP");
            d.statusKind = 0;
        } else if (prints < raw) {
            d.status = Lang.f("{0}/{1} PRINTS", prints, raw);
            d.statusKind = 1;
        } else {
            d.status = Lang.t("DEVELOPED");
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
        if (m.darkCursor >= m.darkTop + a.overlay.scenes.darkRows) {
            m.darkTop = m.darkCursor - a.overlay.scenes.darkRows + 1;
        }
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
                if (devRunning) {
                    // ENTER rests the screen a step further (dim, off, lit); any other key lights it again.
                    // TRASH (stop) is handled in back().
                    int level = a.panel.level();
                    if (SonyKeys.isEnter(keyCode, sc)) rest(level == PanelPower.OFF ? PanelPower.ON : level + 1);
                    else if (level != PanelPower.ON) rest(PanelPower.ON);
                    return;
                }
                if (SonyKeys.isEnter(keyCode, sc) || SonyKeys.isPlayback(keyCode, sc)) {
                    if (devRoll != null) showPrints(devRoll);
                } else if (SonyKeys.isMenu(keyCode, sc)) {
                    open();
                }
                break;
            case MFilmOverlayView.SCREEN_PRINTS:
                if (rep == 0 && (SonyKeys.isPlayback(keyCode, sc) || SonyKeys.isMenu(keyCode, sc))) open();
                else viewer.key(keyCode, sc, rep);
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
                if (devRunning && a.panel.level() != PanelPower.ON) {
                    rest(PanelPower.ON);                      // a resting screen is only woken, nothing is stopped
                } else if (devRunning) {
                    devStopAsked = true;
                    m.devStopping = true;
                    a.redraw();
                } else {
                    open();
                }
                break;
            case MFilmOverlayView.SCREEN_PRINTS:
                if (!viewer.back()) open();
                break;
            default:
                break;
        }
    }

    /** Sets how far the screen rests while a roll develops (PanelPower.ON, DIM or OFF). */
    private void rest(int level) {
        m.devRest = a.panel.set(level);
        a.redraw();
    }

    private void listKey(int keyCode, int sc, int rep) {
        int n = m.darkRolls != null ? m.darkRolls.size() : 0;
        if (!SonyKeys.isMovie(sc)) againAsked = -1;
        if (!SonyKeys.isEnter(keyCode, sc)) rewindAsked = -1;
        if (SonyKeys.isUp(keyCode, sc) || SonyKeys.isDialPrev(sc)) {
            if (n > 0 && m.darkCursor > 0) {
                m.darkCursor--;
                scrollToCursor();
                m.dDarkSub = subFor(selected());
                a.redraw();
            }
            return;
        }
        if (SonyKeys.isDown(keyCode, sc) || SonyKeys.isDialNext(sc)) {
            if (n > 0 && m.darkCursor < n - 1) {
                m.darkCursor++;
                scrollToCursor();
                m.dDarkSub = subFor(selected());
                a.redraw();
            }
            return;
        }
        if (rep != 0) return;
        MFilmOverlayView.DarkRoll d = selected();
        if (d != null && d.statusKind == IN_CAMERA) {
            inCameraKey(keyCode, sc, d);
            return;
        }
        if (SonyKeys.isEnter(keyCode, sc)) {
            if (d == null) return;
            if (d.statusKind == 2) showPrints(d);
            else startDevelop(d, false);
        } else if (SonyKeys.isMovie(sc)) {
            if (d == null) return;
            if (d.prints == 0) {
                startDevelop(d, false);
            } else if (againAsked != d.roll.rollNumber) {
                // the prints on the card are replaced one by one: ask once more first
                againAsked = d.roll.rollNumber;
                say(Lang.f("Develop Roll {0} again, replacing its {1} prints? Press MOVIE once more",
                        d.roll.rollId(), d.prints));
            } else {
                againAsked = -1;
                startDevelop(d, true);
            }
        } else if (SonyKeys.isPlayback(keyCode, sc)) {
            if (d == null) return;
            if (d.prints > 0) showPrints(d);
            else say(Lang.f("No prints of Roll {0} yet: ENTER develops it", d.roll.rollId()));
        } else if (SonyKeys.isMenu(keyCode, sc)) {
            listSeq++;
            a.goHome();
        }
    }

    /** Keys on the roll still in the camera: ENTER twice rewinds it, and it is then in the list to develop. */
    private void inCameraKey(int keyCode, int sc, MFilmOverlayView.DarkRoll d) {
        if (SonyKeys.isMenu(keyCode, sc)) {
            listSeq++;
            a.goHome();
            return;
        }
        if (!SonyKeys.isEnter(keyCode, sc)) {
            say(subFor(d));
            return;
        }
        int shot = d.roll.shotCount();
        if (shot == 0) {
            say(subFor(d));
            return;
        }
        if (rewindAsked != d.roll.rollNumber) {
            rewindAsked = d.roll.rollNumber;
            say(Lang.f("Rewind Roll {0} now, with {1} of {2} frames shot? Press ENTER once more",
                    d.roll.rollId(), shot, d.roll.exposures));
            return;
        }
        rewindAsked = -1;
        if (a.rewindForDarkroom()) say(Lang.f("Rewinding Roll {0}...", d.roll.rollId()));
        else say(Lang.t("The roll cannot be rewound just now: try again in a moment"));
    }

    /** The activity's answer once the rewind has played: the list is read again, the roll now ready to develop. */
    void rewound(boolean ok) {
        if (m.screen != MFilmOverlayView.SCREEN_DARK) return;
        if (ok) open();                             // the roll stays selected
        else say(Lang.t("The roll could not be rewound: try again in a moment"));
    }

    // ------------------------------------------------------------ developing

    private void startDevelop(final MFilmOverlayView.DarkRoll d, boolean again) {
        if (devRunning) return;
        a.refreshSystemTelemetry();
        if (d.raw == 0) {
            say(Lang.f("Roll {0} was shot as JPEG only: there is no RAW to develop", d.roll.rollId()));
            return;
        }
        if (m.cardFreeMb >= 0 && m.cardFreeMb < MIN_FREE_MB) {
            say(Lang.f("The card is almost full: free {0} MB to develop a roll", MIN_FREE_MB));
            return;
        }
        if (m.batteryPct >= 0 && m.batteryPct < 10) {
            say(Lang.t("The battery is too low to develop a roll"));
            return;
        }
        devRoll = d;
        devRunning = true;
        devStopAsked = false;
        devAbort = false;
        a.setScreen(MFilmOverlayView.SCREEN_DEVELOP);
        String film = d.film != null ? d.film.displayName() : d.roll.filmKey;
        m.dDevTitle = Lang.f("DEVELOPING ROLL {0}", d.roll.rollId()) + " · " + film.toUpperCase(Locale.US);
        m.dDevFrame = Lang.f("Roll {0}", d.roll.rollId());
        m.dDevStage = Lang.t("Mixing the chemistry");
        m.devPermille = 0;
        m.devDone = false;
        m.devError = false;
        m.devStopping = false;
        m.devAlpha = 255;
        m.devRest = a.panel.level();

        // nothing else needs the camera meanwhile: let the sensor and live view rest, keep the screen awake
        a.getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        a.setAutoPowerOff(false);
        if (a.camera != null) a.camera.release("darkroom");

        final Options opt = new Options();
        opt.scale = Settings.get(a.storeState, Settings.PRINT_SIZE) == 0 ? 4 : 2;
        opt.grain = Settings.on(a.storeState, Settings.GRAIN);
        opt.stamp = Settings.on(a.storeState, Settings.STAMP);
        opt.again = again;
        opt.to4 = Settings.get(a.storeState, Settings.SCREEN) == Settings.SCREEN_12BIT;
        opt.viewW = a.overlay.getWidth();
        opt.viewH = a.overlay.getHeight();
        opt.layoutH = a.overlay.H;
        a.logger.info("darkroom: develop roll " + d.roll.rollId() + " film=" + d.roll.filmKey + " raw=" + d.raw
                + " prints=" + d.prints + (again ? " (all again)" : "") + " scale=1/" + opt.scale
                + " grain=" + opt.grain + " stamp=" + opt.stamp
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

    /** The rear LCD gave way to the EVF or back: the print on screen is read again for its shape. */
    void displayChanged() {
        viewer.displayChanged();
    }

    private static final class Options {
        int scale;
        boolean grain;
        boolean stamp;
        /** Develop every frame, replacing the prints already on the card. */
        boolean again;
        boolean to4;
        int viewW;
        int viewH;
        float layoutH;
    }

    /** Worker thread. Everything it shows goes through a.ui. */
    private void developRoll(final MFilmOverlayView.DarkRoll d, final Options opt) {
        final RollLog roll = d.roll;
        final File mfilm = a.mfilmDir;
        final ArrayList<RollLog.Frame> frames = new ArrayList<RollLog.Frame>();
        // every frame: one without a RAW (an HX or WX zoom, or the camera set to JPEG) is developed from its JPEG
        frames.addAll(roll.frames);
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
            error = Lang.t("No colour table for this film in the app");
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
        if (look == null && error == null) error = Lang.t("This film has no darkroom recipe");

        File dir = PrintStore.rollDir(mfilm, roll.rollNumber);
        if (error == null && !dir.isDirectory() && !dir.mkdirs()) error = Lang.f("Cannot make {0} on the card", dir.getName());
        if (error == null) PrintStore.sweepTemp(mfilm, roll.rollNumber);

        long workMs = 0L;
        for (int i = 0; error == null && i < n; i++) {
            if (devAbort || devStopAsked) break;
            final RollLog.Frame f = frames.get(i);
            final File out = PrintStore.printFile(mfilm, roll.rollNumber, f.no);
            if (!opt.again && out.isFile() && out.length() > 0) {
                had++;
                continue;
            }
            if (freeMb() < MIN_FREE_MB) {
                error = Lang.t("The card is full");
                break;
            }
            File arw = findArw(f);
            File jpg = arw == null ? findShot(f, ".JPG") : null;
            if (arw == null && jpg == null) {
                failed++;
                a.logger.info("WARN darkroom: frame " + f.no + " " + f.filename + " not found in DCIM");
                continue;
            }
            final File src = arw != null ? arw : jpg;
            final int index = i;
            int left = n - i;
            final String eta = made > 0 ? " · " + minutes(workMs / made * left) : "";
            final String frameText = Lang.f("Frame {0} of {1}", i + 1, n);
            post(frameText, Lang.t("Reading the negative") + eta, index * 1000 / n);

            FilmDeveloper.Options o = new FilmDeveloper.Options();
            o.scale = opt.scale;
            o.grain = opt.grain;
            o.stamp = opt.stamp ? f.when : null;
            o.seed = roll.rollNumber * 1000L + f.no;
            // MFILM/JAVADEV.TXT on the card: develop with the Java bands, in case the C ones ever misbehave
            o.useNative = !new File(a.mfilmDir, "JAVADEV.TXT").exists();
            long t0 = SystemClock.uptimeMillis();
            try {
                FilmDeveloper.Watcher watch = new FilmDeveloper.Watcher() {
                    private long shown;

                    public void progress(int stage, int permille) {
                        long now = SystemClock.uptimeMillis();
                        if (now - shown < UI_STEP_MS) return;
                        shown = now;
                        post(frameText, Lang.t(stage == FilmDeveloper.STAGE_READING ? "Reading the negative"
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
                };
                FilmDeveloper.Result res;
                if (arw != null) {
                    res = FilmDeveloper.develop(arw, out, look, lut, o, watch);
                } else {
                    RegionSource rs = new RegionSource(jpg);
                    try {
                        res = FilmDeveloper.developJpeg(rs, out, look, lut, o, watch);
                    } finally {
                        rs.close();
                    }
                }
                made++;
                workMs += SystemClock.uptimeMillis() - t0;
                a.logger.info("darkroom: frame " + f.no + " -> " + out.getName() + " " + res.width + "x" + res.height
                        + (o.stamp != null ? " stamp=" + (o.stamp.length() >= 10 ? o.stamp.substring(0, 10) : o.stamp) : "")
                        + " ev=" + res.ev + " read=" + res.readMs + "ms total=" + res.totalMs + "ms threads="
                        + res.threads + " card=" + res.ioMs + "ms decode=" + res.decodeMs + "ms pixel=" + res.pixelMs
                        + "ms jpeg=" + res.jpegMs + "ms " + (res.nativeUsed ? "C" : "java") + (arw == null ? " from JPEG" : ""));
            } catch (FilmDeveloper.Cancelled e) {
                break;
            } catch (IOException e) {
                failed++;
                a.logger.info("FAIL darkroom: frame " + f.no + " " + src.getName() + ": " + e);
            } catch (RuntimeException e) {
                failed++;
                a.logger.info("FAIL darkroom: frame " + f.no + " " + src.getName() + " (runtime): " + e);
            } catch (OutOfMemoryError e) {
                failed++;
                a.logger.info("FAIL darkroom: frame " + f.no + " " + src.getName() + ": out of memory");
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
        // the roll is done (or stopped): light the screen again so that can be seen
        a.panel.on();
        m.devRest = 0;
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
            m.dDevFrame = Lang.t("Stopped");
            m.dDevStage = error + (total > 0 ? " · " + Lang.f("{0} of {1} prints are on the card", total, n) : "");
        } else if (stopped) {
            m.dDevFrame = Lang.t("Stopped");
            m.dDevStage = Lang.f("{0} of {1} prints so far · develop the roll again for the rest", total, n);
        } else {
            m.dDevFrame = total == 1 ? Lang.t("1 print") : Lang.f("{0} prints", total);
            m.dDevStage = Lang.f("In {0} on the card", "MFILM/" + PrintStore.rollDir(a.mfilmDir, d.roll.rollNumber).getName())
                    + (failed > 0 ? " · " + Lang.f("{0} failed (see MFILM.LOG)", failed) : "");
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
        int dh = Math.round(h * s * opt.viewH / opt.layoutH);
        final float lw = w * s, lh = h * s;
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
                m.devPreviewW = lw;
                m.devPreviewH = lh;
                if (old != null) old.recycle();
                a.redraw();
            }
        });
    }

    private File findArw(RollLog.Frame f) {
        return findShot(f, ".ARW");
    }

    /** The frame's file in DCIM with this extension (".ARW", ".JPG"), or null. */
    private File findShot(RollLog.Frame f, String ext) {
        if (f.filename == null) return null;
        File dir = DcimScanner.findDir(a.dcimDir, f.dirNo);
        if (dir == null) return null;
        String name = f.filename;
        int dot = name.lastIndexOf('.');
        File file = new File(dir, (dot > 0 ? name.substring(0, dot) : name) + ext);
        return file.isFile() ? file : null;
    }

    /**
     * A camera JPEG for {@link FilmDeveloper#developJpeg}, read a band at a time by Android's region decoder
     * (Android 2.3.3 / API 10 has it), shrunk by inSampleSize as it is decoded, so a whole 18 MP frame is never
     * held in memory.
     */
    static final class RegionSource implements FilmDeveloper.RgbSource {
        private final android.graphics.BitmapRegionDecoder dec;
        private final int orient;

        RegionSource(File f) throws IOException {
            dec = android.graphics.BitmapRegionDecoder.newInstance(f.getPath(), false);
            if (dec == null) throw new IOException("cannot read " + f.getName());
            int o = 1;
            try {
                o = new android.media.ExifInterface(f.getPath()).getAttributeInt(
                        android.media.ExifInterface.TAG_ORIENTATION, 1);
            } catch (IOException ignored) {
                // no EXIF: upright
            }
            orient = o < 1 || o > 8 ? 1 : o;
        }

        public int width() {
            return dec.getWidth();
        }

        public int height() {
            return dec.getHeight();
        }

        public int orientation() {
            return orient;
        }

        public void read(int y, int rows, int sample, int[] out, int outW) throws IOException {
            android.graphics.BitmapFactory.Options op = new android.graphics.BitmapFactory.Options();
            op.inSampleSize = sample;
            op.inPreferredConfig = android.graphics.Bitmap.Config.ARGB_8888;
            int w = dec.getWidth(), h = dec.getHeight();
            android.graphics.Rect r = new android.graphics.Rect(0, y, Math.min(w, outW * sample), Math.min(h, y + rows));
            android.graphics.Bitmap b = dec.decodeRegion(r, op);
            if (b == null) throw new IOException("JPEG region " + r.toShortString() + " unreadable");
            try {
                int n = Math.min(rows / sample, b.getHeight());
                int bw = Math.min(outW, b.getWidth());
                b.getPixels(out, 0, outW, 0, 0, bw, n);
                // a row the decoder made a pixel short: repeat its last pixel
                for (int yy = 0; yy < n && bw < outW; yy++) {
                    int last = out[yy * outW + bw - 1];
                    for (int x = bw; x < outW; x++) out[yy * outW + x] = last;
                }
                for (int yy = n; yy < rows / sample; yy++) {
                    System.arraycopy(out, Math.max(0, n - 1) * outW, out, yy * outW, outW);
                }
            } finally {
                b.recycle();
            }
        }

        void close() {
            dec.recycle();
        }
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
        return min <= 0 ? Lang.t("about a minute left") : Lang.f("about {0} min left", min);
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
            if (m.screen == MFilmOverlayView.SCREEN_DARK) say(Lang.f("No prints of Roll {0} yet: ENTER develops it", d.roll.rollId()));
            return;
        }
        File[] prints = jpgs.toArray(new File[jpgs.size()]);
        Arrays.sort(prints);
        String film = d.film != null ? d.film.displayName() : d.roll.filmKey;
        a.setScreen(MFilmOverlayView.SCREEN_PRINTS);
        viewer.open(prints, Lang.f("Roll {0}", d.roll.rollId()) + " \u00b7 " + film + " \u00b7 ");
    }

    // ------------------------------------------------------------ lifecycle

    /** The app is leaving the screen: stop after the band in hand; the frame's .TMP is swept away. */
    void onPause() {
        devAbort = true;
        listSeq++;
    }

    /** Called when a darkroom screen is left: its pictures are given back. */
    void leaving(int screen) {
        if (screen == MFilmOverlayView.SCREEN_PRINTS) {
            viewer.close();
        } else if (screen == MFilmOverlayView.SCREEN_DEVELOP) {
            Bitmap old = m.devPreview;
            m.devPreview = null;
            if (old != null) old.recycle();
        }
    }
}
