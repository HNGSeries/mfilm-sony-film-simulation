package app.mfilm.sony.app;

import android.app.Activity;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.BatteryManager;
import android.os.Bundle;
import android.os.Debug;
import android.os.Environment;
import android.os.Handler;
import android.os.StatFs;
import android.os.SystemClock;
import android.view.KeyEvent;
import android.view.SurfaceView;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.FrameLayout;

import java.io.File;
import java.io.IOException;
import java.util.List;
import java.util.Locale;

import app.mfilm.sony.roll.AppLogger;
import app.mfilm.sony.roll.CameraTime;
import app.mfilm.sony.roll.DcimScanner;
import app.mfilm.sony.roll.DisplayShape;
import app.mfilm.sony.roll.ExposureModel;
import app.mfilm.sony.roll.Favorites;
import app.mfilm.sony.roll.FilmCatalog;
import app.mfilm.sony.roll.KeyMap;
import app.mfilm.sony.roll.Lang;
import app.mfilm.sony.roll.RollLog;
import app.mfilm.sony.roll.RollStore;
import app.mfilm.sony.roll.ShotDiag;
import app.mfilm.sony.roll.ShotWait;

/**
 * M-Film main Activity for Sony PMCA cameras (tested: A5000; built for a5100, a6000, a6300, a6500; API 10, 640x480 framebuffer).
 *
 * Lifecycle & safety contract:
 * - Writes ONLY inside <SD>/MFILM/ using strict 8.3 atomic files (ROLL_001.TXT..ROLL_999.TXT, STATE.TXT, MFILM.LOG).
 * - DCIM/ is READ-ONLY (file discovery, size-stability polling, EXIF time); never scanned on the UI thread.
 * - Opens Sony CameraEx once, holds it open across the session, releases in onPause()/onDestroy(); the controller
 *   restores the camera's own mode/ISO/EV on release while M-Film remembers its last values in STATE.TXT.
 * - pendingShot is persisted the moment a shot starts (N6) and cleared only after the interrupted-shot check (N1).
 *
 * Button map (0.3.1, approved): MOVIE = cycle P/A/S/M, LEFT/RIGHT = focus SS/F/ISO/EV, dial = adjust,
 * DOWN = quick toggle, UP (DISP) = next viewfinder style, MENU = Home, PLAY = Roll, TRASH = back/exit.
 * On the film shelf MOVIE stars a film (0.1.2: the FAVORITES shelf, five films at most).
 *
 * 0.1.0 (the first full version; the 0.3.x builds before it were the probe series) adds the start-up mark,
 * the rewind, the settings list ({@link Settings}) and the darkroom ({@link DarkroomController}), which
 * writes its prints to MFILM/ROLLnnn/ and nowhere else.
 */
public class MFilmActivity extends Activity implements SonyCameraController.Listener {
    static final String VERSION = "0.1.4";

    private static final long MIN_CARD_FREE_MB = 100L;
    private static final long FILE_TIMEOUT_MS = 15000L;
    private static final long FILE_STABLE_MS = 500L;
    private static final long POLL_STEP_MS = 150L;
    private static final long FALLBACK_SCAN_DELAY_MS = 1500L;
    private static final long FALLBACK_SCAN_INTERVAL_MS = 750L;
    private static final long DIR_RESOLVE_INTERVAL_MS = 500L;
    private static final long RECONCILE_STABLE_MS = 600L;
    private static final long RECONCILE_MAX_WAIT_MS = 4000L;
    private static final long MODE_TOAST_MS = 1500L;
    private static final long EXP_PILL_MS = 2000L;
    private static final long EXPOSURE_SAVE_DELAY_MS = 1500L;

    final Handler ui = new Handler();
    final MFilmOverlayView.UiModel uiModel = new MFilmOverlayView.UiModel();

    File mfilmDir;
    File dcimDir;
    AppLogger logger;
    RollStore rollStore;
    RollStore.State storeState;

    SonyCameraController camera;
    MFilmOverlayView overlay;
    private DarkroomController dark;
    SoundBox sounds;
    PanelPower panel;
    /** #285: rear panel or EVF, and the shape M-Film's screens are laid out for on it. */
    private DisplayWatch displayWatch;

    volatile boolean paused;
    private volatile boolean saving;
    /** Where the start-up mark leads, and the banner that waits for it. */
    private int bootTarget = MFilmOverlayView.SCREEN_SHELF;
    private CameraBody body;
    /** Scan codes M-Film does not use that have already been written to the log (a new body's buttons). */
    private final java.util.HashSet<Integer> loggedKeys = new java.util.HashSet<Integer>();
    /** Custom-button rows whose first press this session has been logged (noteButton). */
    private final java.util.HashSet<Integer> loggedButtons = new java.util.HashSet<Integer>();
    /**
     * #25 (a6000: "the camera went black and returned to the normal software" at the first shot, and the log showed
     * only a normal close): which key, if any, closed the app, and whether the shutter button ever reached it.
     */
    private static final int SHUTTER_KEY_LINES = 6;
    private int halfPressLines;
    private int fullPressLines;
    private int lastKeyScan;
    private int lastKeyCode;
    private boolean lastKeyUp;
    private long lastKeyAt;
    /** The APK's versionName (VERSION if it cannot be read), for the launch line and the About screen. */
    private String appVersion = VERSION;
    private String startBanner;
    private int startBannerKind;
    private long startBannerMs;
    private volatile DcimScanner.Snapshot dcimBaseline;
    private volatile boolean baselineScanRunning;
    /** Sony #11: uptime since the card could not be read for the baseline, or -1. The baseline is retried until then. */
    private volatile long cardWaitSince = -1L;
    /** Sony #11: the lenient wait line was logged for this wait. */
    private volatile boolean cardWaitLenientLogged;
    /**
     * Sony #11: a lenient baseline was taken (the card never passed the strict rules within
     * DcimScanner.CARD_WAIT_LENIENT_MS), so every later baseline scan in this process is lenient too: no 90 s
     * wait again at each resume, and the burst settle does not keep a stale baseline over a folder it cannot list.
     */
    private volatile boolean lenientCard;
    private static final long BASELINE_RETRY_MS = 2000L;
    private final Runnable baselineRetryTask = new Runnable() {
        public void run() {
            if (paused) return;
            if (dcimBaseline == null || DcimScanner.leavesOutSonyDir(dcimBaseline)) {
                if (saving || burstSettling) ui.postDelayed(this, BASELINE_RETRY_MS);
                else refreshDcimBaselineAsync();
            }
        }
    };
    /** Sony #11: what the card holds (rolls, settings) could not be read at launch; tried again this often. */
    private static final long CARD_STATE_RETRY_MS = 1000L;
    private long cardStateSince;
    private final Runnable cardStateTask = new Runnable() {
        public void run() {
            loadCardStateLate();
        }
    };
    /** #293 B4: the last press failed, so the next press first adds any photo the camera wrote late to the baseline. */
    private boolean lastShotFailed;
    private int demoCounter = 1;
    private boolean reconciling;
    /** Issue #285: the shutter waits while a burst is still being written to the card. */
    private boolean burstSettling;
    private volatile int burstSettleGen;
    /** Worker thread: time of the last photosThisPress card scan, for the frame log line. */
    private volatile long lastPressScanMs = -1L;
    private static final long BURST_SCAN_MS = 1000L;
    private static final long BURST_STABLE_MS = 3000L;
    private static final long BURST_MAX_MS = 20000L;
    private boolean clockWarned;

    // Interruption recovery state (same process). Cold relaunch uses STATE.TXT pendingShot/pendingAfter.
    private boolean interruptedSaving;
    private DcimScanner.Snapshot interruptedShotBaseline;
    private String[] interruptedExpectedExts;
    private boolean interruptedJpegOnly;
    private DcimScanner.Snapshot currentShotBaseline;
    private String[] currentExpectedExts;
    private boolean currentJpegOnly;

    // Synchronized handoff between CameraEx UI-thread callbacks and the shot-watcher background thread.
    private final Object shotLock = new Object();
    private long activeShotSeq = 0;
    private boolean gotShutter;
    private int shutterStatus;
    private boolean gotReviewInfo;
    private int reviewDirNo;
    private int reviewFileNo;
    private String reviewFstop;
    private String reviewRecTime;
    private boolean gotCamError;
    private String camErrorMsg;

    // #15 diagnostics (A5000: SAVING, then the camera switched off, no file): how far a shot got, on the card.
    private volatile long shotPressUptime;
    private volatile long uiTickUptime;
    /** Goes up by one for each shot event a callback logged; the shot watcher flushes when it changes. */
    private volatile int shotEvents;
    private final Runnable uiTick = new Runnable() {
        public void run() {
            uiTickUptime = SystemClock.uptimeMillis();
        }
    };

    private final Runnable clearBannerTask = new Runnable() {
        public void run() {
            uiModel.bannerText = null;
            uiModel.bannerKind = MFilmOverlayView.BANNER_INFO;
            redraw();
        }
    };

    private final Runnable clearBadgeTask = new Runnable() {
        public void run() {
            uiModel.badgeFlash = false;
            redraw();
        }
    };

    private final Runnable clearPillTask = new Runnable() {
        public void run() {
            uiModel.expPill = false;
            redraw();
        }
    };

    private final Runnable saveExposureTask = new Runnable() {
        public void run() {
            saveStateQuiet("exposure");
        }
    };

    private final Runnable endBootTask = new Runnable() {
        public void run() {
            endBoot();
        }
    };

    private final Runnable rewindDoneTask = new Runnable() {
        public void run() {
            if (!uiModel.rewinding) return;
            uiModel.rewinding = false;
            rewindActiveRoll();
        }
    };

    /** The darkroom's short rewind has played: now close the roll, and tell the darkroom how it went. */
    private final Runnable darkRewindDoneTask = new Runnable() {
        public void run() {
            if (!uiModel.rewinding) return;
            uiModel.rewinding = false;
            dark.rewound(closeRollForDarkroom());
        }
    };

    private final Runnable loadDoneTask = new Runnable() {
        public void run() {
            if (!uiModel.loading) return;
            uiModel.loading = false;
            loadSelectedRoll();
            if (!hasRoll()) redraw();
        }
    };

    private final Runnable clearShelfNoteTask = new Runnable() {
        public void run() {
            uiModel.shelfNote = null;
            redraw();
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN);

        FrameLayout root = new FrameLayout(this);
        SurfaceView surfaceView = new SurfaceView(this);
        root.addView(surfaceView, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.FILL_PARENT, ViewGroup.LayoutParams.FILL_PARENT));

        overlay = new MFilmOverlayView(this, uiModel);
        root.addView(overlay, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.FILL_PARENT, ViewGroup.LayoutParams.FILL_PARENT));
        setContentView(root);

        File sdRoot = Environment.getExternalStorageDirectory();
        mfilmDir = new File(sdRoot, "MFILM");
        dcimDir = new File(sdRoot, "DCIM");
        logger = new AppLogger(mfilmDir);
        // the version the APK was built with (build_app.ps1 -Version); VERSION only if the package cannot be read
        String apkName = null;
        String apkWhy = null;
        int apkCode = -1;
        try {
            android.content.pm.PackageInfo pi = getPackageManager().getPackageInfo(getPackageName(), 0);
            apkName = pi.versionName;
            apkCode = pi.versionCode;
        } catch (Exception e) {
            apkWhy = e.toString();
        }
        appVersion = apkName != null && apkName.length() > 0 ? apkName : VERSION;
        logger.info("======== M-Film " + appVersion + " launch ========");
        installCrashLog();
        logger.info(apkWhy == null ? ("apk versionName=" + apkName + " versionCode=" + apkCode)
                : ("apk version: unreadable: " + apkWhy));
        logger.info("ui font: " + overlay.fontState());
        body = CameraBody.read();
        Settings.showCustomControls(body.hasCustomControls());
        try {
            android.view.Display disp = getWindowManager().getDefaultDisplay();
            int pf = disp.getPixelFormat();
            uiModel.displayInfo = body.model + " · " + disp.getWidth() + "x" + disp.getHeight() + " f" + pf;
            logger.info("display: " + disp.getWidth() + "x" + disp.getHeight() + " pixelFormat=" + pf
                    + " (1 RGBA_8888, 2 RGBX_8888, 4 RGB_565, 7 RGBA_4444)");
        } catch (RuntimeException e) {
            logger.info("display: unreadable: " + e);
        }
        logger.info(body.describe());
        // what the app's own drawing goes into: 32-bit pictures copied onto a 16-bit window are converted
        // pixel by pixel every frame (the slow path the A6000 Doom port measured at 99 ms a frame)
        logger.info("window: format=" + getWindow().getAttributes().format
                + " (-1 OPAQUE, -2 TRANSPARENT, -3 TRANSLUCENT, 1 RGBA_8888, 4 RGB_565) cpu: "
                + CameraBody.cpuFeatures() + " cores=" + Runtime.getRuntime().availableProcessors());
        logger.info("darkroom engine: " + app.mfilm.sony.dark.FilmDeveloper.nativeState());
        // the shelf's moving part and the dithering in C; MFILM/JAVAUI.TXT on the card keeps them in Java, and so
        // does a body whose Bitmap pixels are not in the byte order the shelf's C code takes (the NEX-5T, #328).
        // The dithering works on Java int[] and would be right on any order: it goes along only to match the
        // JAVAUI.TXT set-up that is known to work there
        UiEngine.Choice engine = NativeUi.pick(new File(mfilmDir, "JAVAUI.TXT").exists());
        Dither.nativeOn = engine.c;
        overlay.nativeShelf = engine.c;
        logger.info("ui engine: " + engine.log);

        rollStore = new RollStore(mfilmDir);
        storeState = rollStore.loadAndRecover(storageMounted());
        if (storeState.provisional) {
            cardStateSince = SystemClock.uptimeMillis();
            logger.info("WARN card not readable at launch (storage=" + storageState()
                    + "): rolls and settings are loaded when it is");
        }
        uiModel.storeState = storeState;
        // the language: Settings > Language, or (Auto) the one the camera is set to
        Locale camLocale = cameraLocale();
        overlay.autoLang = Lang.detect(camLocale);
        overlay.applyLanguage();
        logger.info("language: " + overlay.langState() + " | camera locale=" + camLocale + " default="
                + Locale.getDefault() + localeProps());
        // The full version on bodies owners have shot with (CameraBody.TESTED), Beta on the others.
        // A "-beta" version (build_app.ps1 -Version) is Beta on every body.
        String plain = appVersion.replaceAll("(?i)-beta$", "");
        String shown = body.tested() && plain.equals(appVersion) ? appVersion : plain + " Beta";
        uiModel.versionText = shown;
        uiModel.dBootLine = "SONY · FULL " + shown.toUpperCase(Locale.US);
        sounds = new SoundBox(this, logger);
        panel = new PanelPower(this, logger);
        dark = new DarkroomController(this, uiModel);
        // the body's own LCD first, so the start-up mark is in shape; DisplayWatch then follows the EVF
        fitDisplay(body.panelAspect());
        displayWatch = new DisplayWatch(logger, ui, body.panelAspect(), new DisplayWatch.Listener() {
            public void displayAspect(float aspect) {
                fitDisplay(aspect);
            }

            public void videoRect(int[] rect) {
                shownVideo = rect;
                placeLiveView();
            }
        });
        for (int i = 0; i < storeState.recoveryNotes.size(); i++) {
            logger.info("recovery: " + storeState.recoveryNotes.get(i));
        }

        // The shelf opens on FAVORITES when a film is starred, else on the last used film's own shelf.
        resetShelfSelection();

        // Remembered exposure is shown until the camera reports its real values.
        uiModel.expMode = storeState.shootMode;
        uiModel.iso = storeState.iso;
        uiModel.ev = storeState.ev != RollStore.EV_UNKNOWN ? storeState.ev : 0;
        uiModel.focusSlot = ExposureModel.defaultSlot(uiModel.expMode, false);

        refreshSystemTelemetry();
        startOnCardState();
        if (!body.supported() && !"?".equals(body.model)
                && (startBanner == null || startBannerKind == MFilmOverlayView.BANNER_INFO)) {
            // still runs: the shooting side uses the same firmware calls on every body; colour may be off
            startBanner = Lang.f("UNTESTED CAMERA {0}", body.model.toUpperCase(Locale.US));
            startBannerKind = MFilmOverlayView.BANNER_WARN;
            startBannerMs = 5000;
        }
        if (Settings.on(storeState, Settings.BOOT)) {
            // the mark plays over the camera opening behind it; the view says when it has finished
            uiModel.screen = MFilmOverlayView.SCREEN_BOOT;
            overlay.bootDone = endBootTask;
            ui.postDelayed(endBootTask, ScenePainter.BOOT_MS + 3000L);   // in case no frame is ever drawn
        } else {
            uiModel.screen = bootTarget;
            showStartBanner();
        }

        camera = new SonyCameraController(surfaceView, logger, this);
        logger.info("heap=" + uiModel.heapText + " card=" + uiModel.cardFreeMb + "MB batt=" + uiModel.batteryPct + "%");
        logger.flushAtomic();
        redraw();
    }

    /** Where the app starts, and the banner it starts with, from what the card holds. */
    private void startOnCardState() {
        // Settings > Start screen: straight to the viewfinder (or the shelf when no film is loaded), or Home
        boolean startHome = Settings.get(storeState, Settings.START) != 0;
        if (storeState.activeRoll != null) {
            bootTarget = startHome ? MFilmOverlayView.SCREEN_HOME : MFilmOverlayView.SCREEN_SHOOTING;
            if (storeState.interruptedSaving) {
                interruptedSaving = true;
            }
            if (!storeState.recoveryWarnings.isEmpty()) {
                startBanner = Lang.f("WARN: {0}", storeState.recoveryWarnings.get(0));
                startBannerKind = MFilmOverlayView.BANNER_WARN;
                startBannerMs = 8000;
            } else {
                startBanner = Lang.f("RESUMED ROLL {0} ({1}/{2})", storeState.activeRoll.rollId(),
                        storeState.activeRoll.shotCount(), storeState.activeRoll.exposures);
                startBannerKind = MFilmOverlayView.BANNER_INFO;
                startBannerMs = 3000;
            }
        } else {
            bootTarget = startHome ? MFilmOverlayView.SCREEN_HOME : MFilmOverlayView.SCREEN_SHELF;
            if (!storeState.recoveryWarnings.isEmpty()) {
                startBanner = Lang.f("WARN: {0}", storeState.recoveryWarnings.get(0));
                startBannerKind = MFilmOverlayView.BANNER_WARN;
                startBannerMs = 8000;
            }
        }
    }

    /** The language the camera's own menus are set to, as its Android reports it. */
    private Locale cameraLocale() {
        try {
            Locale l = getResources().getConfiguration().locale;
            if (l != null) return l;
        } catch (RuntimeException e) {
            // falls through
        }
        return Locale.getDefault();
    }

    /** The system's language properties, for the log: how a body reports its language is not known for all. */
    private static String localeProps() {
        String[] keys = {"persist.sys.language", "persist.sys.country", "ro.product.locale.language",
            "ro.product.locale.region", "persist.sys.localevar"};
        StringBuilder b = new StringBuilder();
        try {
            java.lang.reflect.Method get = Class.forName("android.os.SystemProperties").getMethod("get", String.class);
            for (int i = 0; i < keys.length; i++) {
                Object v = get.invoke(null, keys[i]);
                if (v != null && v.toString().length() > 0) b.append(' ').append(keys[i]).append('=').append(v);
            }
        } catch (Throwable t) {
            b.append(" (no system properties: ").append(t.getClass().getSimpleName()).append(')');
        }
        return b.toString();
    }

    /** The start-up mark has played, or a key cut it short. */
    private void endBoot() {
        ui.removeCallbacks(endBootTask);
        if (uiModel.screen != MFilmOverlayView.SCREEN_BOOT) return;
        uiModel.screen = bootTarget;
        if (bootTarget == MFilmOverlayView.SCREEN_HOME) uiModel.homeCursor = 0;
        showStartBanner();
        redraw();
    }

    private void showStartBanner() {
        if (startBanner == null) return;
        String text = startBanner;
        startBanner = null;
        showBanner(text, startBannerKind, startBannerMs);
    }

    @Override
    protected void onResume() {
        super.onResume();
        paused = false;
        halfPressLines = 0;
        fullPressLines = 0;
        // Guarantee SAVING state is never left locked across pause/resume.
        synchronized (shotLock) {
            activeShotSeq++;
        }
        saving = false;
        uiModel.saving = false;

        notifyAppInfo();
        if (displayWatch != null) displayWatch.start();
        if (camera != null) {
            if (!camera.isOpen()) {
                camera.open();
            } else {
                uiModel.storageFmt = camera.getStorageFormat();
                uiModel.jpegOnly = warnJpegOnly(uiModel.storageFmt);
                uiModel.rawOnly = DcimScanner.isRawOnlyFormat(uiModel.storageFmt);
            }
        }
        refreshSystemTelemetry();
        if (storeState != null && storeState.provisional) {
            ui.removeCallbacks(cardStateTask);
            ui.postDelayed(cardStateTask, CARD_STATE_RETRY_MS);
        }

        boolean pending = interruptedSaving || (storeState != null && storeState.interruptedSaving);
        if (pending && storeState != null && storeState.activeRoll != null) {
            startReconcile();
        } else {
            if (pending && storeState != null) {
                // No open roll to reconcile against: just drop the flag.
                interruptedSaving = false;
                clearShotPendingQuiet();
            }
            refreshDcimBaselineAsync();
        }
        redraw();
    }

    @Override
    protected void onPause() {
        boolean wasSaving = saving;
        paused = true;
        // #25: finishing = M-Film closed itself (an "exit:" line says by which key); not finishing = the camera did it
        logger.info("onPause: " + (isFinishing() ? "finishing" : "NOT finishing (the camera paused the app)")
                + " screen=" + uiModel.screen + " saving=" + wasSaving + " last key: " + lastKey());
        // Invalidate any active shot watcher / reconcile immediately and unlock the saving UI state.
        synchronized (shotLock) {
            activeShotSeq++;
            shotLock.notifyAll();
        }
        saving = false;
        uiModel.saving = false;
        reconciling = false;
        burstSettling = false;
        burstSettleGen++;
        // a rewind that was playing is dropped (the roll stays as it was); the darkroom stops after its band
        ui.removeCallbacks(rewindDoneTask);
        ui.removeCallbacks(darkRewindDoneTask);
        uiModel.rewinding = false;
        // a roll that was only on its way in is not loaded
        ui.removeCallbacks(loadDoneTask);
        uiModel.loading = false;
        ui.removeCallbacks(clearShelfNoteTask);
        uiModel.shelfNote = null;
        ui.removeCallbacks(baselineRetryTask);   // onResume takes a fresh baseline
        ui.removeCallbacks(cardStateTask);       // onResume starts it again
        cardWaitSince = -1L;
        ui.removeCallbacks(endBootTask);
        if (uiModel.screen == MFilmOverlayView.SCREEN_BOOT) {
            uiModel.screen = bootTarget;
            startBanner = null;
        }
        if (dark != null) dark.onPause();
        if (sounds != null) sounds.release();
        if (panel != null) panel.on();
        if (displayWatch != null) displayWatch.stop();
        uiModel.devRest = 0;
        redraw();

        if (wasSaving && storeState != null && storeState.activeRoll != null) {
            interruptedSaving = true;
            interruptedShotBaseline = currentShotBaseline;
            interruptedExpectedExts = currentExpectedExts;
            interruptedJpegOnly = currentJpegOnly;
            if (!storeState.interruptedSaving) {
                // markShotPending normally persisted this already when the shot started.
                storeState.interruptedSaving = true;
                saveStateQuiet("onPause");
            }
            logger.info("WARN onPause interrupted active SAVING on roll " + storeState.activeRoll.rollId());
        }

        ui.removeCallbacks(clearBannerTask);
        ui.removeCallbacks(clearBadgeTask);
        ui.removeCallbacks(clearPillTask);
        // Flush a pending debounced exposure save before the camera settings are restored.
        ui.removeCallbacks(saveExposureTask);
        saveStateQuiet("onPause exposure");
        stopZoom("onPause");
        setAutoPowerOff(true);
        getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        if (camera != null) {
            camera.release("onPause");
        }
        if (overlay != null) logger.info("ui motion: " + overlay.perfSummary());
        logger.info("onPause complete, heap=" + readHeapText());
        logger.flushAtomic();
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        paused = true;
        burstSettleGen++;
        synchronized (shotLock) {
            activeShotSeq++;
            shotLock.notifyAll();
        }
        saving = false;
        ui.removeCallbacks(clearBannerTask);
        ui.removeCallbacks(clearBadgeTask);
        ui.removeCallbacks(clearPillTask);
        ui.removeCallbacks(saveExposureTask);
        ui.removeCallbacks(endBootTask);
        ui.removeCallbacks(rewindDoneTask);
        ui.removeCallbacks(loadDoneTask);
        ui.removeCallbacks(clearShelfNoteTask);
        ui.removeCallbacks(baselineRetryTask);
        ui.removeCallbacks(cardStateTask);
        if (dark != null) dark.onPause();
        if (sounds != null) sounds.release();
        if (panel != null) panel.on();
        if (displayWatch != null) displayWatch.stop();
        if (camera != null) {
            camera.release("onDestroy");
        }
        if (logger != null) {
            logger.flushAtomic();
        }
        super.onDestroy();
    }

    private void refreshDcimBaselineAsync() {
        if (baselineScanRunning) return;
        baselineScanRunning = true;
        final File dir = dcimDir;
        Thread t = new Thread(new Runnable() {
            public void run() {
                try {
                    scanBaseline(dir);
                } finally {
                    baselineScanRunning = false;
                }
            }
        }, "mfilm-dcim-scan");
        t.start();
    }

    /**
     * Any thread. Sony #11 (a5100): the card could not be read for the first minute, the baseline came out empty,
     * and the first press counted all 9 photos on the card as its own ("9 PHOTOS IN ONE PRESS" in single drive).
     * A card that cannot be read now leaves no baseline, so the shutter says PREPARING CARD (N4), and the scan is
     * retried every BASELINE_RETRY_MS until the card can be read. A card that was read and has no photos is EMPTY
     * and shoots as before. After DcimScanner.CARD_WAIT_LENIENT_MS of waiting the scan is lenient (Coco review),
     * so a card that never passes the strict rules shoots; a bare mount point still waits.
     */
    private void scanBaseline(File dir) {
        long since = cardWaitSince;
        long waited = lenientCard ? Long.MAX_VALUE : (since >= 0 ? SystemClock.uptimeMillis() - since : -1L);
        applyBaselineScan(dir, DcimScanner.bestBaseline(dir, storageMounted(), waited), waited);
    }

    private void applyBaselineScan(File dir, DcimScanner.Snapshot snap, long waitedMs) {
        boolean lenient = waitedMs >= DcimScanner.CARD_WAIT_LENIENT_MS;
        if (snap.ready) {
            dcimBaseline = snap;
            ui.removeCallbacks(baselineRetryTask);
            // a Sony folder was left out: the next photos may go there, so look again until it can be listed
            if (DcimScanner.leavesOutSonyDir(snap)) ui.postDelayed(baselineRetryTask, BASELINE_RETRY_MS);
            long since = cardWaitSince;
            if (since >= 0) {
                cardWaitSince = -1L;
                String photos = snap.size() + " photos, newest "
                        + (snap.newest != null ? snap.newest.dirNo + "/" + snap.newest.fileNo : "none");
                long ms = SystemClock.uptimeMillis() - since;
                if (snap.lenient) {
                    lenientCard = true;
                    logger.info("WARN card taken as readable by the lenient rules after " + ms + " ms: " + photos
                            + " (storage=" + storageState() + ", folders left out: "
                            + (snap.skippedDirs.length == 0 ? "none" : join(snap.skippedDirs)) + ")");
                } else {
                    logger.info("card ready for the photo list after " + ms + " ms: " + photos);
                }
            }
            return;
        }
        dcimBaseline = null;
        if (cardWaitSince < 0) {
            cardWaitSince = SystemClock.uptimeMillis();
            cardWaitLenientLogged = false;
            logger.info("WARN card not ready for the photo list (storage=" + storageState() + ", "
                    + DcimScanner.describeCard(dir) + "): shutter waits, checking again every " + BASELINE_RETRY_MS
                    + " ms, lenient after " + DcimScanner.CARD_WAIT_LENIENT_MS + " ms");
        } else if (lenient && !cardWaitLenientLogged) {
            cardWaitLenientLogged = true;
            logger.info("WARN card still not ready by the lenient rules (storage=" + storageState() + ", "
                    + DcimScanner.describeCard(dir) + "): shutter keeps waiting");
        }
        ui.removeCallbacks(baselineRetryTask);
        ui.postDelayed(baselineRetryTask, BASELINE_RETRY_MS);
    }

    /**
     * UI thread. Sony #11 (a5100): the card could not be read when the app opened, so the open roll, the
     * favorites and the settings were not loaded, and a new roll was started while the old one stayed open on
     * the card. They are loaded here as soon as the card can be read. Until then nothing is written to STATE.TXT.
     */
    private void loadCardStateLate() {
        ui.removeCallbacks(cardStateTask);
        if (paused || storeState == null || !storeState.provisional) return;
        RollStore.State st = rollStore.loadAndRecover(storageMounted());
        if (st.provisional) {
            ui.postDelayed(cardStateTask, CARD_STATE_RETRY_MS);
            return;
        }
        RollStore.carryOver(storeState, st);
        storeState = st;
        uiModel.storeState = st;
        logger.info("card readable " + (SystemClock.uptimeMillis() - cardStateSince) + " ms after launch: "
                + (st.activeRoll != null ? "open roll " + st.activeRoll.rollId() + " (" + st.activeRoll.shotCount()
                + "/" + st.activeRoll.exposures + ")" : "no open roll") + ", " + st.favorites.size() + " favorites");
        for (int i = 0; i < st.recoveryNotes.size(); i++) {
            logger.info("recovery: " + st.recoveryNotes.get(i));
        }
        overlay.applyLanguage();
        resetShelfSelection();
        refreshSystemTelemetry();
        applyCardStateToCamera();
        startOnCardState();
        // the shelf that stands in for a roll that was not known yet gives way to it, as at a normal start
        if (uiModel.screen == MFilmOverlayView.SCREEN_BOOT) {
            // endBoot() goes to bootTarget and shows the banner
        } else {
            if (hasRoll() && uiModel.screen == MFilmOverlayView.SCREEN_SHELF
                    && bootTarget == MFilmOverlayView.SCREEN_SHOOTING) goShooting();
            else if (uiModel.screen == MFilmOverlayView.SCREEN_HOME) uiModel.homeCursor = 0;
            else if (uiModel.screen == MFilmOverlayView.SCREEN_DARK) dark.open();
            showStartBanner();
        }
        if (interruptedSaving && hasRoll()) startReconcile();
        else if (st.interruptedSaving) {
            interruptedSaving = false;
            clearShotPendingQuiet();
        }
        saveStateSoon();
        logger.flushAtomic();
        redraw();
    }

    /** True (and says so) while the card has not been read since launch: no roll can be started or shot yet. */
    private boolean waitingForCard() {
        if (storeState == null || !storeState.provisional) return false;
        showBanner(Lang.t("PREPARING CARD - TRY AGAIN"), MFilmOverlayView.BANNER_INFO, 2000);
        if (uiModel.screen == MFilmOverlayView.SCREEN_SHELF) shelfNote(Lang.t("PREPARING CARD - TRY AGAIN"), true);
        return true;
    }

    private static String join(String[] parts) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < parts.length; i++) sb.append(i == 0 ? "" : " ").append(parts[i]);
        return sb.toString();
    }

    /** Environment's card state for the log, or why it cannot be read. */
    private static String storageState() {
        try {
            return String.valueOf(Environment.getExternalStorageState());
        } catch (RuntimeException e) {
            return "unknown (" + e.getClass().getSimpleName() + ")";
        }
    }

    /** False only when Android says the card is not mounted; an unknown state counts as mounted (as before #11). */
    private static boolean storageMounted() {
        String s;
        try {
            s = Environment.getExternalStorageState();
        } catch (RuntimeException e) {
            return true;
        }
        return s == null || Environment.MEDIA_MOUNTED.equals(s) || Environment.MEDIA_MOUNTED_READ_ONLY.equals(s);
    }

    /**
     * Issue #285: after one press made several photos the camera can still be writing the burst, and the next
     * press keeps the baseline it had when pressed. So the shutter waits ("WRITING BURST - WAIT") until the
     * card's photo set has stayed the same for BURST_STABLE_MS (BURST_MAX_MS at most); then every photo on the
     * card joins the baseline and no burst file can become a later frame. The worker only reads DCIM; the
     * merge runs on the UI thread with every frame already in the roll. Never runs in single drive.
     */
    private void startBurstSettle() {
        if (dcimDir == null) return;
        final int gen = ++burstSettleGen;
        burstSettling = true;
        final File dir = dcimDir;
        final String[] exts = currentExpectedExts != null ? currentExpectedExts : new String[] {"ARW", "JPG"};
        final long t0 = SystemClock.uptimeMillis();
        Thread t = new Thread(new Runnable() {
            public void run() {
                DcimScanner.BurstSettle watch = new DcimScanner.BurstSettle(t0, BURST_STABLE_MS, BURST_MAX_MS);
                DcimScanner.Snapshot snap = DcimScanner.Snapshot.EMPTY;
                boolean timedOut = false;
                while (!paused && gen == burstSettleGen) {
                    snap = DcimScanner.bestBaseline(dir, true, lenientCard ? Long.MAX_VALUE : -1L);
                    long sig = DcimScanner.settleSignature(dir, snap, exts);   // a growing file counts as a change
                    long now = SystemClock.uptimeMillis();
                    if (watch.update(sig, now)) {
                        timedOut = watch.timedOut(now);
                        break;
                    }
                    try {
                        Thread.sleep(BURST_SCAN_MS);
                    } catch (InterruptedException e) {
                        break;
                    }
                }
                final DcimScanner.Snapshot fin = snap;
                final long took = SystemClock.uptimeMillis() - t0;
                final boolean late = timedOut;
                final long gap = watch.maxGapMs();
                ui.post(new Runnable() {
                    public void run() {
                        finishBurstSettle(gen, fin, took, gap, late);
                    }
                });
            }
        }, "mfilm-burst-settle");
        t.start();
    }

    private void finishBurstSettle(int gen, DcimScanner.Snapshot snap, long tookMs, long maxGapMs, boolean timedOut) {
        if (gen != burstSettleGen) return;   // paused meanwhile: onResume takes a fresh baseline
        burstSettling = false;
        if (paused) return;
        if (!snap.ready) {
            // Sony #11: an unreadable card is not "no photos"; the baseline from before the burst stays
            logger.info("WARN dcim scan after burst: card not readable (storage=" + storageState() + "); baseline kept");
        } else if (snap.size() == 0 && dcimBaseline != null && dcimBaseline.size() > 0) {
            logger.info("WARN dcim scan after burst read no photos; baseline kept");
        } else {
            DcimScanner.Snapshot merged = snap;
            RollLog roll = storeState != null ? storeState.activeRoll : null;
            if (roll != null) {
                for (int i = 0; i < roll.frames.size(); i++) {
                    RollLog.Frame f = roll.frames.get(i);
                    merged = merged.withAdded(f.dirNo, f.fileNo);
                }
            }
            if (dcimBaseline != null && dcimBaseline.newest != null) {
                merged = merged.withAdded(dcimBaseline.newest.dirNo, dcimBaseline.newest.fileNo);
            }
            dcimBaseline = merged;
            logger.info("dcim settled after burst in " + tookMs + " ms (max gap " + maxGapMs + " ms, stable "
                    + BURST_STABLE_MS + " ms)" + (timedOut ? " (timeout)" : "")
                    + ": " + merged.size() + " photos, newest "
                    + (merged.newest != null ? merged.newest.dirNo + "/" + merged.newest.fileNo : "none"));
        }
        if (uiModel.bannerText != null && uiModel.bannerText.equals(Lang.t("WRITING BURST - WAIT"))) {
            ui.removeCallbacks(clearBannerTask);
            uiModel.bannerText = null;
        }
        redraw();
    }

    /**
     * Interrupted-shot check (N1/N2/N3/N6). All roll data is copied here on the UI thread; the worker only
     * touches DCIM (read-only). pendingShot stays set in STATE.TXT until the result is applied, and the shutter
     * is blocked while the check runs.
     */
    private void startReconcile() {
        final RollLog roll = storeState.activeRoll;
        final int rollNo = roll.rollNumber;
        final long[] keys = DcimScanner.recordedKeys(roll);
        final boolean usable = !roll.isRewound() && !roll.isFull();
        final DcimScanner.Snapshot pre = interruptedShotBaseline;
        int aDir = storeState.pendingAfterDir;
        int aFile = storeState.pendingAfterFile;
        if (aDir < 100 || aFile < 0) {
            RollLog.Frame last = roll.lastFrame();
            if (last != null) {
                aDir = last.dirNo;
                aFile = last.fileNo;
            }
        }
        final int afterDir = aDir;
        final int afterFile = aFile;
        final String[] exts = interruptedExpectedExts != null
                ? interruptedExpectedExts : DcimScanner.expectedExtensions(uiModel.storageFmt);
        final boolean jpgOnly = interruptedJpegOnly || uiModel.jpegOnly;

        interruptedSaving = false;
        interruptedShotBaseline = null;
        interruptedExpectedExts = null;
        interruptedJpegOnly = false;

        final long checkSeq;
        synchronized (shotLock) {
            checkSeq = activeShotSeq;
        }
        reconciling = true;
        showBanner(Lang.t("CHECKING LAST SHOT"), MFilmOverlayView.BANNER_INFO, 10000);
        logger.info("reconcile start roll=" + roll.rollId() + " pre=" + (pre != null)
                + " after=" + afterDir + "/" + afterFile);

        final File dir = dcimDir;
        Thread t = new Thread(new Runnable() {
            public void run() {
                final DcimScanner.InterruptedShotResult res = DcimScanner.checkInterruptedShot(
                        dir, keys, usable, pre, afterDir, afterFile, exts, RECONCILE_STABLE_MS, RECONCILE_MAX_WAIT_MS);
                String exif = null;
                if (res.action == DcimScanner.InterruptedShotResult.ACTION_RECORD_FRAME && res.filename != null) {
                    exif = readExifFor(dir, res.dirNo, res.filename);
                }
                final String exifTime = exif;
                scanBaseline(dir);
                ui.post(new Runnable() {
                    public void run() {
                        applyReconcile(checkSeq, rollNo, res, exifTime, jpgOnly);
                    }
                });
            }
        }, "mfilm-reconcile");
        t.start();
    }

    private void applyReconcile(long checkSeq, int rollNo, DcimScanner.InterruptedShotResult res,
                                String exifTime, boolean jpgOnly) {
        synchronized (shotLock) {
            if (checkSeq != activeShotSeq) return; // paused meanwhile: pendingShot stays set, rechecked on resume
        }
        if (paused) return;
        reconciling = false;
        if (uiModel.bannerText != null && uiModel.bannerText.startsWith("CHECKING LAST SHOT")) {
            ui.removeCallbacks(clearBannerTask);
            uiModel.bannerText = null;
        }
        if (storeState == null || storeState.activeRoll == null || storeState.activeRoll.rollNumber != rollNo) {
            clearShotPendingQuiet();
            redraw();
            return;
        }
        if (res.action == DcimScanner.InterruptedShotResult.ACTION_RECORD_FRAME && res.filename != null) {
            try {
                String when = pickFrameTime(null, exifTime, -1L);
                RollLog.Frame frame = rollStore.recordFrame(
                        storeState, res.filename, res.dirNo, res.fileNo, null, jpgOnly || res.jpegOnly, when);
                if (dcimBaseline != null) {
                    dcimBaseline = dcimBaseline.withAdded(res.dirNo, res.fileNo);
                }
                if (storeState.lastStateWarning != null) {
                    logger.info("WARN " + storeState.lastStateWarning);
                }
                logger.info("recovered interrupted frame " + frame.no + " " + frame.filename + " at " + frame.when);
                showBanner(res.message, MFilmOverlayView.BANNER_WARN, 6500);
            } catch (IOException e) {
                logger.info("FAIL recover interrupted shot: " + e);
                showBanner(Lang.f("SHOT INTERRUPTED - COULD NOT SAVE FRAME: {0}", e.getMessage()), MFilmOverlayView.BANNER_WARN, 8000);
            } catch (RuntimeException e) {
                logger.info("FAIL recover interrupted shot (runtime): " + e);
                showBanner(Lang.t("SHOT INTERRUPTED - CHECK LAST FRAME"), MFilmOverlayView.BANNER_WARN, 8000);
            }
        } else {
            logger.info("WARN " + res.message);
            showBanner(res.message, MFilmOverlayView.BANNER_WARN, 8000);
        }
        if (storeState.interruptedSaving) clearShotPendingQuiet();
        logger.flushAtomic();
        redraw();
    }

    // ------------------------------------------------------------ Camera callbacks (UI thread)

    /**
     * True when the camera is set to JPEG only and could shoot RAW: the red JPEG ONLY alert. The HX and WX
     * zooms have no RAW, so there a JPEG frame is the normal one and no alert is shown.
     */
    private boolean warnJpegOnly(String fmt) {
        return DcimScanner.isJpegOnlyFormat(fmt) && !(body != null && body.jpegOnlyBody());
    }

    public void onCameraReady(boolean demoMode, String storageFmt) {
        uiModel.demoMode = demoMode;
        uiModel.storageFmt = storageFmt != null ? storageFmt : "rawjpeg";
        uiModel.jpegOnly = warnJpegOnly(uiModel.storageFmt);
        refreshSystemTelemetry();
        if (uiModel.jpegOnly) {
            logger.info("WARN camera storage-fmt is JPEG-only: " + uiModel.storageFmt);
        }
        // Sony #15 / #11: the controller switches RAW only to RAW+JPG at open; still RAW only here means the
        // camera refused, and every RAW-only log we have ended while SAVING. A standing alert like JPEG ONLY.
        uiModel.rawOnly = !demoMode && DcimScanner.isRawOnlyFormat(uiModel.storageFmt);
        if (uiModel.rawOnly) {
            logger.info("WARN camera storage-fmt is still RAW only: " + uiModel.storageFmt);
        }
        // Issue #285: a film camera makes one frame per press; continuous drive makes several files. A standing
        // alert (like JPEG ONLY) so it is seen after the start-up mark and the RESUMED ROLL banner too.
        String drive = (!demoMode && camera != null) ? camera.getDriveMode() : null;
        uiModel.driveNotSingle = drive != null && !"single".equalsIgnoreCase(drive);
        if (uiModel.driveNotSingle) {
            logger.info("WARN camera drive mode is " + drive + ", not single: one press can make several photos");
        }
        applyCardStateToCamera();
        redraw();
    }

    /** The exposure, flash and AF area remembered on the card go into the camera. */
    private void applyCardStateToCamera() {
        if (camera == null || (!uiModel.demoMode && !camera.isOpen())) return;   // onCameraReady does it
        if (!uiModel.demoMode && camera.canControlExposure()) {
            int iso = storeState.iso;
            int filmIso = lockedFilmIso();
            if (filmIso > 0) iso = filmIso;      // Settings > Film ISO: Locked
            camera.applyRemembered(storeState.shootMode, iso, storeState.ev, RollStore.EV_UNKNOWN);
        }
        applyFlash();
        applyAfSetting();
        syncExposure(false);
    }

    public void onCameraError(String message) {
        if (saving) shotEvent("camera error \"" + message + "\"");
        synchronized (shotLock) {
            gotCamError = true;
            camErrorMsg = message;
            shotLock.notifyAll();
        }
        showBanner(message, MFilmOverlayView.BANNER_WARN, 4000);
    }

    public void onShutterEvent(int status) {
        shotEvent("shutter status=" + status);
        synchronized (shotLock) {
            gotShutter = true;
            shutterStatus = status;
            shotLock.notifyAll();
        }
    }

    public void onReviewInfo(int dirNo, int fileNo, String fstop, String recTime) {
        shotEvent("review dir=" + dirNo + " file=" + fileNo);
        if (recTime != null && !CameraTime.isEpochGarbage(recTime)) {
            CameraTime.learn(recTime, System.currentTimeMillis());
        }
        synchronized (shotLock) {
            if (fileNo >= 0) {
                gotReviewInfo = true;
                reviewDirNo = dirNo;
                reviewFileNo = fileNo;
                reviewFstop = fstop;
                reviewRecTime = recTime;
                shotLock.notifyAll();
            }
        }
    }

    public void onPreviewRestarted() {
        // File recording does NOT depend on preview restart (verified in probe 0.2.2/0.2.5).
        if (saving) shotEvent("live view back");
        if (displayWatch != null) displayWatch.liveViewStarted();
        redraw();
    }

    /**
     * #15: one shot line in the buffer only (never a card write here: these run on the UI thread while the
     * camera writes the photo). The shot watcher sees {@link #shotEvents} change and writes the log.
     */
    private void shotEvent(String what) {
        logger.info("shot: " + what + " " + sincePress());
        shotEvents++;
    }

    /** "+1234ms" since the last shutter press, for the #15 shot lines. */
    private String sincePress() {
        long t = shotPressUptime;
        return t > 0 ? "+" + (SystemClock.uptimeMillis() - t) + "ms" : "(no shot)";
    }

    /** Memory, load and M-Film's native heap now, for the #15 shot lines (reads /proc only). */
    private static String diagSystem() {
        String mem = ShotDiag.memSummary(ShotDiag.readSmall(new File("/proc/meminfo"), 2048));
        String load = ShotDiag.load1(ShotDiag.readSmall(new File("/proc/loadavg"), 128));
        long nat = Debug.getNativeHeapAllocatedSize() / (1024L * 1024L);
        return "mem " + mem + " load=" + load + " nat=" + nat + "MB";
    }

    public void onMagnifyChanged() {
        uiModel.magnified = camera != null && camera.isMagnified();
        int f = camera != null ? camera.getMagFactor() : 0;
        uiModel.dMag = f > 0 ? String.format(Locale.US, "%.1f\u00d7", f / 100f) : "";
        redraw();
    }

    public void onExposureChanged() {
        syncExposure(true);
        redraw();
    }

    public void onFocusChanged() {
        uiModel.inFocus = camera != null && camera.isFocusLocked();
        redraw();
    }

    public void onFlashChanged() {
        syncFlash();
        redraw();
    }

    /** The pop-up flash state (up/down, charging) from the camera into the UI model. */
    private void syncFlash() {
        if (uiModel.demoMode || camera == null) {
            uiModel.flashUp = false;
            uiModel.flashCharging = false;
            return;
        }
        uiModel.flashUp = camera.isFlashUp();
        uiModel.flashPops = camera.getFlashPops();
        uiModel.flashCharging = camera.isFlashCharging();
    }

    /** Copies the camera exposure into the UI model and (debounced) into STATE.TXT when it changed. */
    private void syncExposure(boolean persist) {
        if (camera == null) return;
        boolean live = camera.canControlExposure() && !uiModel.demoMode;
        uiModel.exposureLive = live;
        if (!live) return;
        uiModel.expMode = camera.getMode();
        uiModel.iso = camera.getIso();
        uiModel.ev = camera.getEv();
        uiModel.ssNum = camera.getShutterNum();
        uiModel.ssDen = camera.getShutterDen();
        uiModel.apertureX100 = camera.getApertureX100();
        uiModel.apertureKnown = camera.isApertureKnown();
        uiModel.focusSlot = ExposureModel.sanitizeSlot(uiModel.expMode, uiModel.focusSlot, uiModel.apertureKnown);

        boolean changed = false;
        if (uiModel.expMode != ExposureModel.MODE_UNKNOWN && uiModel.expMode != storeState.shootMode) {
            storeState.shootMode = uiModel.expMode;
            changed = true;
        }
        if (uiModel.iso >= 0 && uiModel.iso != storeState.iso) {
            storeState.iso = uiModel.iso;
            changed = true;
        }
        if (uiModel.ev != storeState.ev) {
            storeState.ev = uiModel.ev;
            changed = true;
        }
        if (changed && persist) {
            ui.removeCallbacks(saveExposureTask);
            ui.postDelayed(saveExposureTask, EXPOSURE_SAVE_DELAY_MS);
        }
    }

    /**
     * Writes an uncaught exception (any thread) to MFILM.LOG before Android ends the app, so a crash on the
     * camera leaves its cause on the card instead of a log that just stops.
     */
    private void installCrashLog() {
        final Thread.UncaughtExceptionHandler prev = Thread.getDefaultUncaughtExceptionHandler();
        Thread.setDefaultUncaughtExceptionHandler(new Thread.UncaughtExceptionHandler() {
            public void uncaughtException(Thread t, Throwable e) {
                try {
                    StringBuilder sb = new StringBuilder("CRASH in thread ").append(t.getName()).append(": ").append(e);
                    for (Throwable c = e; c != null; c = c.getCause()) {
                        if (c != e) sb.append(" | caused by ").append(c);
                        StackTraceElement[] st = c.getStackTrace();
                        for (int i = 0; i < st.length && i < 12; i++) sb.append("\n    at ").append(st[i]);
                    }
                    logger.info(sb.toString());
                    logger.flushAtomic();
                } catch (Throwable ignored) {
                    // the log itself failed: nothing more to do
                }
                if (prev != null) prev.uncaughtException(t, e);
            }
        });
    }

    // ------------------------------------------------------------ Key handling

    @Override
    public boolean onKeyDown(int keyCode, KeyEvent event) {
        int sc = event.getScanCode();
        int rep = event.getRepeatCount();
        if (rep == 0) noteKey(keyCode, sc, false);
        if (rep == 0 && sc != 0 && !SonyKeys.isUsed(sc) && loggedKeys.size() < 32 && loggedKeys.add(sc)) {
            logger.info("key: extra scanCode=" + sc + " keyCode=" + keyCode);
        }
        if (rep == 0 && displayWatch != null) displayWatch.poll();
        // the lever let go: before anything else can swallow it, the lens must never be left running
        if (sc == SonyKeys.SC_ZOOM_OFF) {
            zoomOffSeen = true;
            stopZoom("lever let go");
            return true;
        }
        if (SonyKeys.isBackOrTrash(keyCode, sc)) {
            return true; // handled on keyUp to match Sony/probe behavior
        }
        if (uiModel.screen == MFilmOverlayView.SCREEN_BOOT) {
            if (rep == 0) endBoot();    // any key skips the start-up mark, and does nothing else
            return true;
        }
        if (uiModel.rewinding || uiModel.loading) {
            return true;                // the roll is winding back, or going in: nothing to do until it has
        }
        if (SonyKeys.isShutterHalf(sc)) {
            if (rep == 0) handleShutterHalfDown();
            return true;
        }
        if (SonyKeys.isShutterFull(keyCode, sc)) {
            if (rep == 0) handleShutterFullDown();
            return true;
        }
        switch (uiModel.screen) {
            case MFilmOverlayView.SCREEN_HOME:
                handleHomeKey(keyCode, sc, rep);
                break;
            case MFilmOverlayView.SCREEN_SHELF:
                handleShelfKey(keyCode, sc, rep);
                break;
            case MFilmOverlayView.SCREEN_ROLL:
                handleRollKey(keyCode, sc, rep);
                break;
            case MFilmOverlayView.SCREEN_SETTINGS:
                handleSettingsKey(keyCode, sc, rep);
                break;
            case MFilmOverlayView.SCREEN_SHOOTING:
                handleShootingKey(keyCode, sc, rep);
                break;
            case MFilmOverlayView.SCREEN_DARK:
            case MFilmOverlayView.SCREEN_DEVELOP:
            case MFilmOverlayView.SCREEN_PRINTS:
                dark.onKey(keyCode, sc, rep);
                break;
            case MFilmOverlayView.SCREEN_SUPPORT:
                if (rep == 0 && (SonyKeys.isEnter(keyCode, sc) || SonyKeys.isMenu(keyCode, sc))) closeSupport();
                break;
            default:
                break;
        }
        return true; // swallow everything (MOVIE must never reach the Sony video recorder)
    }

    @Override
    public boolean onKeyUp(int keyCode, KeyEvent event) {
        int sc = event.getScanCode();
        noteKey(keyCode, sc, true);
        if (sc == SonyKeys.SC_ZOOM_OFF) {
            zoomOffSeen = true;
            stopZoom("lever let go");
            return true;
        }
        if (SonyKeys.isZoom(sc)) {
            // A body that says 645 when the lever is let go is left to say so: its T and W may come as quick
            // press-and-release pairs while the lever is held. Without a 645 the release of T or W has to do.
            if (!zoomOffSeen) {
                ui.removeCallbacks(zoomReleaseTask);
                ui.postDelayed(zoomReleaseTask, ZOOM_RELEASE_MS);
            }
            return true;
        }
        if (SonyKeys.isShutterHalf(sc)) {
            if (camera != null) {
                camera.cancelAutoFocus();
                camera.noteHalfRelease();
            }
            return true;
        }
        if (SonyKeys.isShutterFull(keyCode, sc)) {
            if (saving) shotEvent("shutter button released");
            if (camera != null) camera.cancelTakePictureOnRelease();
            return true;
        }
        if (SonyKeys.isBackOrTrash(keyCode, sc)) {
            handleBackOrTrash(keyCode, sc);
            return true;
        }
        return true;
    }

    /**
     * #25: remembers the last key for the onPause line, and logs the first shutter presses after each resume.
     * Buffer only, never a card write here: the shutter must not wait for the log.
     */
    private void noteKey(int keyCode, int sc, boolean up) {
        lastKeyScan = sc;
        lastKeyCode = keyCode;
        lastKeyUp = up;
        lastKeyAt = SystemClock.uptimeMillis();
        if (up) return;
        if (SonyKeys.isShutterHalf(sc)) {
            if (halfPressLines < SHUTTER_KEY_LINES) {
                halfPressLines++;
                logger.info("key: shutter half-press " + halfPressLines + " screen=" + uiModel.screen);
            }
        } else if (SonyKeys.isShutterFull(keyCode, sc)) {
            if (fullPressLines < SHUTTER_KEY_LINES) {
                fullPressLines++;
                logger.info("key: shutter full press " + fullPressLines + " screen=" + uiModel.screen);
            }
        }
    }

    private String lastKey() {
        if (lastKeyAt == 0L) return "none";
        return "scanCode=" + lastKeyScan + " keyCode=" + lastKeyCode + (lastKeyUp ? " released " : " pressed ")
                + (SystemClock.uptimeMillis() - lastKeyAt) + " ms before";
    }

    /** Closes the app at a key, and says which one and where (#25). onPause writes the log to the card. */
    private void exitByKey(int keyCode, int sc) {
        logger.info("exit: key scanCode=" + sc + " keyCode=" + keyCode + " screen=" + uiModel.screen);
        finish();
    }

    /** Longer than the gap between two codes of a held lever. */
    private static final long ZOOM_RELEASE_MS = 300L;
    /** This body sends 645 when the zoom lever is let go (an HX90V does, #23). */
    private boolean zoomOffSeen;
    private final Runnable zoomReleaseTask = new Runnable() {
        public void run() {
            if (!zoomOffSeen) stopZoom("lever key released");
        }
    };

    private void stopZoom(String why) {
        ui.removeCallbacks(zoomReleaseTask);
        if (camera != null) camera.stopZoom(why);
    }

    private boolean hasRoll() {
        return storeState != null && storeState.activeRoll != null;
    }

    private void handleBackOrTrash(int keyCode, int sc) {
        if (uiModel.screen == MFilmOverlayView.SCREEN_BOOT) {
            endBoot();
            return;
        }
        if (uiModel.screen == MFilmOverlayView.SCREEN_SHOOTING && uiModel.afMoving) {
            moveAf(-uiModel.afX, -uiModel.afY);     // back to the middle
            return;
        }
        if (uiModel.magnified && camera != null) {
            camera.stopMagnify("TRASH");        // back to the whole picture, not out of the app
            return;
        }
        if (uiModel.rewinding || uiModel.loading) return;
        if (saving) {
            showBanner(Lang.t("WAIT: SAVING FRAME TO CARD"), MFilmOverlayView.BANNER_WARN, 2000);
            return;
        }
        switch (uiModel.screen) {
            case MFilmOverlayView.SCREEN_SUPPORT:
                closeSupport();
                break;
            case MFilmOverlayView.SCREEN_DARK:
            case MFilmOverlayView.SCREEN_DEVELOP:
            case MFilmOverlayView.SCREEN_PRINTS:
                dark.back();
                break;
            case MFilmOverlayView.SCREEN_SHOOTING:
                exitByKey(keyCode, sc);
                break;
            case MFilmOverlayView.SCREEN_HOME:
                if (hasRoll()) goShooting();
                else exitByKey(keyCode, sc);
                break;
            case MFilmOverlayView.SCREEN_SHELF:
                goHome();
                break;
            case MFilmOverlayView.SCREEN_ROLL:
                if (uiModel.sheetOpen) closeSheet();
                else leaveRoll();
                break;
            case MFilmOverlayView.SCREEN_SETTINGS:
                goHome();
                break;
            default:
                exitByKey(keyCode, sc);
                break;
        }
    }

    // ---- navigation helpers

    /** Every change of screen goes through here, so a darkroom screen that is left gives its pictures back. */
    void setScreen(int screen) {
        int from = uiModel.screen;
        if (from != screen) stopZoom("left the viewfinder");
        if (from != screen && dark != null) dark.leaving(from);
        if (from == MFilmOverlayView.SCREEN_SHOOTING && from != screen && camera != null) camera.endFocus();
        if (from == MFilmOverlayView.SCREEN_SHOOTING && from != screen && camera != null) {
            camera.stopMagnify("left the viewfinder");
        }
        if (from == MFilmOverlayView.SCREEN_SUPPORT && from != screen) {
            getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        }
        uiModel.screen = screen;
    }

    void goHome() {
        refreshSystemTelemetry();
        boolean fromDark = uiModel.screen == MFilmOverlayView.SCREEN_DARK;
        setScreen(MFilmOverlayView.SCREEN_HOME);
        uiModel.homeCursor = 0;
        if (fromDark) {
            // back on the row it was opened from
            int n = MFilmOverlayView.homeItemCount(uiModel);
            for (int i = 0; i < n; i++) {
                if (MFilmOverlayView.homeItem(uiModel, i) == MFilmOverlayView.HOME_DARK) uiModel.homeCursor = i;
            }
        }
        uiModel.sheetOpen = false;
        uiModel.sheetThenLoad = false;
        redraw();
    }

    private void goShooting() {
        if (!hasRoll()) {
            goHome();
            return;
        }
        setScreen(MFilmOverlayView.SCREEN_SHOOTING);
        uiModel.sheetOpen = false;
        uiModel.sheetThenLoad = false;
        redraw();
    }

    private void goShelf() {
        refreshSystemTelemetry();
        setScreen(MFilmOverlayView.SCREEN_SHELF);
        uiModel.sheetOpen = false;
        uiModel.sheetThenLoad = false;
        redraw();
    }

    /** Opens ROLL; the rewind sheet opens by itself when the roll is full. */
    private void goRoll(boolean openSheet, boolean thenLoad) {
        if (!hasRoll()) {
            goShelf();
            return;
        }
        refreshSystemTelemetry();
        setScreen(MFilmOverlayView.SCREEN_ROLL);
        uiModel.sheetOpen = openSheet || storeState.activeRoll.isFull();
        uiModel.sheetThenLoad = thenLoad;
        redraw();
    }

    private void closeSheet() {
        boolean fromShelf = uiModel.sheetThenLoad;
        uiModel.sheetOpen = false;
        uiModel.sheetThenLoad = false;
        if (fromShelf) {
            goShelf();
        } else {
            redraw();
        }
    }

    private void leaveRoll() {
        if (hasRoll()) goShooting();
        else goHome();
    }

    /** The films of shelf groupIndex: the starred ones (0), or a catalog group (1..4). */
    private List<FilmCatalog.Film> shelfFilms(int groupIndex) {
        return groupIndex == 0 ? Favorites.films(storeState.favorites) : FilmCatalog.forGroup(groupIndex - 1);
    }

    private static int indexOfFilm(List<FilmCatalog.Film> films, String key) {
        for (int i = 0; i < films.size(); i++) {
            if (films.get(i).key.equals(key)) return i;
        }
        return -1;
    }

    private void resetShelfSelection() {
        FilmCatalog.Film last = FilmCatalog.byKey(storeState.lastFilmKey);
        // FAVORITES when a film is starred; else the shelf the last used film stands on
        uiModel.groupIndex = !storeState.favorites.isEmpty() ? 0 : (last != null ? last.group + 1 : 1);
        uiModel.visibleFilms = shelfFilms(uiModel.groupIndex);
        uiModel.filmCursor = Math.max(0, indexOfFilm(uiModel.visibleFilms, storeState.lastFilmKey));
        uiModel.expCursor = expIndexFor(storeState.lastExposures);
    }

    // ---- SUPPORT (the donation code): opened from Settings > About or Support M-Film

    private void openSupport() {
        setScreen(MFilmOverlayView.SCREEN_SUPPORT);
        // a phone must be able to read it: keep the screen lit while it is up
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        redraw();
    }

    private void closeSupport() {
        setScreen(MFilmOverlayView.SCREEN_SETTINGS);
        redraw();
    }

    // ---- HOME

    private void handleHomeKey(int keyCode, int sc, int rep) {
        int n = MFilmOverlayView.homeItemCount(uiModel);
        if (SonyKeys.isUp(keyCode, sc) || SonyKeys.isDialPrev(sc)) {
            uiModel.homeCursor = (uiModel.homeCursor + n - 1) % n;
            redraw();
        } else if (SonyKeys.isDown(keyCode, sc) || SonyKeys.isDialNext(sc)) {
            uiModel.homeCursor = (uiModel.homeCursor + 1) % n;
            redraw();
        } else if (rep != 0) {
            return;
        } else if (SonyKeys.isEnter(keyCode, sc)) {
            int item = MFilmOverlayView.homeItem(uiModel, Math.min(uiModel.homeCursor, n - 1));
            switch (item) {
                case MFilmOverlayView.HOME_HERO:
                    if (!hasRoll()) goShelf();
                    else if (storeState.activeRoll.isFull()) goRoll(true, false);
                    else goShooting();
                    break;
                case MFilmOverlayView.HOME_CHANGE:
                    goShelf();
                    break;
                case MFilmOverlayView.HOME_DARK:
                    dark.open();
                    break;
                case MFilmOverlayView.HOME_SETTINGS:
                    setScreen(MFilmOverlayView.SCREEN_SETTINGS);
                    uiModel.settingsCursor = 0;
                    uiModel.settingsTop = 0;
                    refreshSystemTelemetry();
                    redraw();
                    break;
                case MFilmOverlayView.HOME_EXIT:
                    exitByKey(keyCode, sc);
                    break;
                default:
                    break;
            }
        } else if (SonyKeys.isPlayback(keyCode, sc)) {
            if (hasRoll()) goRoll(false, false);
        } else if (SonyKeys.isMenu(keyCode, sc)) {
            if (hasRoll()) goShooting();
            else exitByKey(keyCode, sc);
        }
    }

    // ---- SHELF

    private void handleShelfKey(int keyCode, int sc, int rep) {
        int n = uiModel.visibleFilms != null ? uiModel.visibleFilms.size() : 0;
        if (SonyKeys.isLeft(keyCode, sc) || SonyKeys.isDialPrev(sc)) {
            if (n > 0) {
                uiModel.filmCursor = (uiModel.filmCursor + n - 1) % n;
                redraw();
            }
        } else if (SonyKeys.isRight(keyCode, sc) || SonyKeys.isDialNext(sc)) {
            if (n > 0) {
                uiModel.filmCursor = (uiModel.filmCursor + 1) % n;
                redraw();
            }
        } else if (SonyKeys.isUp(keyCode, sc)) {
            switchFilmGroup(-1);
        } else if (SonyKeys.isDown(keyCode, sc)) {
            switchFilmGroup(1);
        } else if (rep != 0) {
            return;
        } else if (SonyKeys.isPlayback(keyCode, sc) || SonyKeys.isMenu(keyCode, sc)) {
            int c = RollStore.EXPOSURE_CHOICES.length;
            uiModel.expCursor = (uiModel.expCursor + c - 1) % c; // 36 -> 24 -> 12 -> 36
            redraw();
        } else if (SonyKeys.isMovie(sc)) {
            toggleFavorite();
        } else if (SonyKeys.isEnter(keyCode, sc)) {
            if (n == 0) return;
            if (hasRoll()) {
                goRoll(true, true); // rewind first, then load the selected film
            } else {
                beginLoad();
            }
        }
    }

    /** MOVIE on the shelf: stars the selected film, or takes its star away. Five films at most. */
    private void toggleFavorite() {
        List<FilmCatalog.Film> films = uiModel.visibleFilms;
        if (films == null || films.isEmpty()) {
            shelfNote(Lang.t("Pick a film on another shelf first"), true);
            return;
        }
        if (waitingForCard()) return;
        int cur = Math.max(0, Math.min(uiModel.filmCursor, films.size() - 1));
        FilmCatalog.Film film = films.get(cur);
        int res = Favorites.toggle(storeState.favorites, film.key);
        if (res == Favorites.FULL) {
            shelfNote(Lang.f("Favorites are full ({0}): unstar one first", Favorites.MAX), true);
            return;
        }
        logger.info("favorite " + (res == Favorites.ADDED ? "+" : "-") + film.key + " -> "
                + Favorites.format(storeState.favorites));
        saveStateSoon();
        if (uiModel.groupIndex == 0) {
            // on the FAVORITES shelf itself the film leaves at once
            uiModel.visibleFilms = shelfFilms(0);
            uiModel.filmCursor = Math.max(0, Math.min(cur, uiModel.visibleFilms.size() - 1));
        }
        shelfNote(res == Favorites.ADDED
                ? Lang.f("{0} starred ({1} of {2})", film.name, storeState.favorites.size(), Favorites.MAX)
                : Lang.f("{0} unstarred", film.name), false);
    }

    private void shelfNote(String text, boolean warn) {
        uiModel.shelfNote = text;
        uiModel.shelfNoteWarn = warn;
        ui.removeCallbacks(clearShelfNoteTask);
        ui.postDelayed(clearShelfNoteTask, 2200L);
        redraw();
    }

    /**
     * ENTER on the shelf with no roll in the camera: the film is seen going in, then the roll
     * is opened. Keys are ignored meanwhile, as they are during a rewind.
     */
    private void beginLoad() {
        if (uiModel.loading) return;
        if (waitingForCard()) return;
        refreshSystemTelemetry();
        if (uiModel.cardFreeMb >= 0 && uiModel.cardFreeMb < MIN_CARD_FREE_MB) {
            showBanner(Lang.t("CARD LOW (<100 MB): CANNOT START ROLL"), MFilmOverlayView.BANNER_WARN, 3000);
            shelfNote(Lang.t("Card low (<100 MB): cannot start a roll"), true);
            return;
        }
        if (uiModel.visibleFilms == null || uiModel.visibleFilms.isEmpty()) return;
        int cur = Math.max(0, Math.min(uiModel.filmCursor, uiModel.visibleFilms.size() - 1));
        FilmCatalog.Film film = uiModel.visibleFilms.get(cur);
        uiModel.loadFilm = film;
        uiModel.dLoadName = film.displayName();
        uiModel.dLoadSub = "ISO " + film.iso + " \u00b7 " + film.process + " \u00b7 "
                + Lang.f("{0} exposures", RollStore.EXPOSURE_CHOICES[uiModel.expCursor]);
        uiModel.shelfNote = null;
        uiModel.loading = true;
        redraw();
        ui.removeCallbacks(loadDoneTask);
        // Settings > Motion off: nothing moves, so the roll opens at once
        ui.postDelayed(loadDoneTask, Settings.on(storeState, Settings.MOTION) ? ScenePainter.LOAD_MS + 200L : 250L);
    }

    private void switchFilmGroup(int delta) {
        int gCount = FilmCatalog.GROUP_NAMES.length;
        String keepKey = null;
        if (uiModel.visibleFilms != null && !uiModel.visibleFilms.isEmpty()) {
            int cur = Math.max(0, Math.min(uiModel.filmCursor, uiModel.visibleFilms.size() - 1));
            keepKey = uiModel.visibleFilms.get(cur).key;
        }
        uiModel.groupIndex = (uiModel.groupIndex + gCount + delta) % gCount;
        List<FilmCatalog.Film> films = shelfFilms(uiModel.groupIndex);
        uiModel.visibleFilms = films;
        uiModel.filmCursor = 0;
        if (keepKey != null) {
            for (int i = 0; i < films.size(); i++) {
                if (keepKey.equals(films.get(i).key)) {
                    uiModel.filmCursor = i;
                    break;
                }
            }
        }
        redraw();
    }

    private void loadSelectedRoll() {
        refreshSystemTelemetry();
        if (uiModel.cardFreeMb >= 0 && uiModel.cardFreeMb < MIN_CARD_FREE_MB) {
            showBanner(Lang.t("CARD LOW (<100 MB): CANNOT START ROLL"), MFilmOverlayView.BANNER_WARN, 3000);
            redraw();
            return;
        }
        if (uiModel.visibleFilms == null || uiModel.visibleFilms.isEmpty()) return;
        int cur = Math.max(0, Math.min(uiModel.filmCursor, uiModel.visibleFilms.size() - 1));
        FilmCatalog.Film film = uiModel.visibleFilms.get(cur);
        int exp = RollStore.EXPOSURE_CHOICES[uiModel.expCursor];
        try {
            RollLog roll = rollStore.startNewRoll(storeState, film.key, exp, nowTimestamp());
            logger.info("loaded roll " + roll.rollId() + " film=" + roll.filmKey + " exp=" + roll.exposures
                    + " loaded=" + roll.loaded);
            if (storeState.lastStateWarning != null) {
                logger.info("WARN " + storeState.lastStateWarning);
            }
            logger.flushAtomic();
            applyFilmIso(film);
            goShooting();
            if (storeState.lastStateWarning != null) {
                showBanner(Lang.f("LOADED ROLL {0}", roll.rollId()) + " (STATE.TXT WARN)", MFilmOverlayView.BANNER_WARN, 4000);
            } else {
                showBanner(Lang.f("LOADED ROLL {0}", roll.rollId()) + ": " + film.displayName().toUpperCase(Locale.US),
                        MFilmOverlayView.BANNER_INFO, 2200);
            }
        } catch (IOException e) {
            logger.info("FAIL startNewRoll: " + e);
            logger.flushAtomic();
            showBanner(Lang.f("ROLL WRITE FAILED: {0}", e.getMessage()), MFilmOverlayView.BANNER_WARN, 4000);
        } catch (RuntimeException e) {
            logger.info("FAIL startNewRoll (runtime): " + e);
            logger.flushAtomic();
            showBanner(Lang.f("ROLL LOAD ERROR: {0}", e.getMessage()), MFilmOverlayView.BANNER_WARN, 4000);
        }
    }

    /** The camera ISO that stands for film's box speed (-1 when the camera offers none). */
    private int cameraIsoFor(FilmCatalog.Film film) {
        if (film == null) return -1;
        return ExposureModel.nearestIso(camera != null ? camera.getIsoValues() : null, film.iso);
    }

    /** The loaded film's ISO when Settings > Film ISO is Locked, else -1. */
    private int lockedFilmIso() {
        if (!hasRoll() || !Settings.on(storeState, Settings.ISO_LOCK)) return -1;
        return cameraIsoFor(FilmCatalog.byKey(storeState.activeRoll.filmKey));
    }

    /**
     * A roll starts at its film's own speed (Portra 400: ISO 400). It can be changed afterwards, unless
     * Settings > Film ISO is Locked. Remembered in STATE.TXT like any other ISO, so it is there next time.
     */
    private void applyFilmIso(FilmCatalog.Film film) {
        int iso = cameraIsoFor(film);
        if (iso <= 0) return;
        storeState.iso = iso;
        uiModel.iso = iso;
        boolean set = camera != null && uiModel.exposureLive && camera.setIso(iso);
        logger.info("film ISO " + film.iso + " -> camera ISO " + iso + (set ? "" : " (kept for when the camera is ready)"));
        syncExposure(false);
        saveStateSoon();
    }

    // ---- ROLL

    private void handleRollKey(int keyCode, int sc, int rep) {
        if (rep != 0) return;
        if (uiModel.sheetOpen) {
            if (SonyKeys.isEnter(keyCode, sc)) {
                beginRewind();
            } else if (SonyKeys.isMenu(keyCode, sc)) {
                closeSheet();
            }
            return;
        }
        if (SonyKeys.isEnter(keyCode, sc)) {
            if (hasRoll()) {
                uiModel.sheetOpen = true;
                uiModel.sheetThenLoad = false;
                redraw();
            }
        } else if (SonyKeys.isMenu(keyCode, sc) || SonyKeys.isPlayback(keyCode, sc)) {
            leaveRoll();
        }
    }

    /**
     * ENTER on the rewind sheet. In the Realistic film mode the roll is first seen winding back into its
     * cartridge (keys are ignored meanwhile); the roll log is closed when it is in. Basic closes it at once.
     */
    private void beginRewind() {
        if (saving) {
            showBanner(Lang.t("WAIT: SAVING FRAME TO CARD"), MFilmOverlayView.BANNER_WARN, 2000);
            return;
        }
        if (!hasRoll() || uiModel.rewinding) return;
        boolean sound = Settings.on(storeState, Settings.SOUND);
        if (!Settings.on(storeState, Settings.FILM_MODE)) {
            if (sound) sounds.play(SoundBox.REWIND_SHORT);
            rewindActiveRoll();
            return;
        }
        if (sound) sounds.play(SoundBox.REWIND);
        uiModel.sheetOpen = false;      // sheetThenLoad is kept for rewindActiveRoll()
        uiModel.rewinding = true;
        redraw();
        ui.removeCallbacks(rewindDoneTask);
        ui.postDelayed(rewindDoneTask, ScenePainter.REWIND_MS + 250L);
    }

    private void rewindActiveRoll() {
        if (saving) {
            showBanner(Lang.t("WAIT: SAVING FRAME TO CARD"), MFilmOverlayView.BANNER_WARN, 2000);
            return;
        }
        boolean thenLoad = uiModel.sheetThenLoad;
        try {
            String closedId = storeState.activeRoll != null ? storeState.activeRoll.rollId() : "?";
            int count = storeState.activeRoll != null ? storeState.activeRoll.shotCount() : 0;
            String when = nowTimestamp();
            rollStore.rewindRoll(storeState, when);
            logger.info("rewound roll " + closedId + " (" + count + " frames) at " + when);
            if (storeState.lastStateWarning != null) {
                logger.info("WARN " + storeState.lastStateWarning);
            }
            logger.flushAtomic();
            uiModel.sheetOpen = false;
            uiModel.sheetThenLoad = false;
            if (thenLoad) {
                // back to the shelf, where the chosen film is seen going in
                goShelf();
                beginLoad();
                return;
            }
            resetShelfSelection();
            goShelf();
            if (storeState.lastStateWarning != null) {
                showBanner(Lang.f("REWOUND ROLL {0}", closedId) + " (STATE.TXT WARN)", MFilmOverlayView.BANNER_WARN, 4000);
            } else {
                showBanner(Lang.f("REWOUND ROLL {0} ({1} FRAMES) - READY FOR THE DARKROOM", closedId, count),
                        MFilmOverlayView.BANNER_INFO, 3500);
            }
        } catch (IOException e) {
            logger.info("FAIL rewindRoll: " + e);
            logger.flushAtomic();
            showBanner(Lang.f("REWIND FAILED: {0}", e.getMessage()), MFilmOverlayView.BANNER_WARN, 4000);
        } catch (RuntimeException e) {
            logger.info("FAIL rewindRoll (runtime): " + e);
            logger.flushAtomic();
            showBanner(Lang.f("REWIND ERROR: {0}", e.getMessage()), MFilmOverlayView.BANNER_WARN, 4000);
        }
    }

    /**
     * ENTER twice on the roll in the camera, in the darkroom's list: the roll is seen winding back for
     * ScenePainter.DARK_REWIND_MS (with the short rewind sound if sounds are on), then it is closed and
     * DarkroomController.rewound() hears how it went. Closing takes no time; the wait is there so the rewind
     * is felt. False, and nothing starts, if a frame is being saved or there is no roll.
     */
    boolean rewindForDarkroom() {
        if (saving || !hasRoll() || uiModel.rewinding || uiModel.loading) return false;
        if (Settings.on(storeState, Settings.SOUND)) sounds.play(SoundBox.REWIND_SHORT);
        uiModel.rewinding = true;
        redraw();
        ui.removeCallbacks(darkRewindDoneTask);
        ui.postDelayed(darkRewindDoneTask, ScenePainter.DARK_REWIND_MS + 120L);
        return true;
    }

    /** Closes the roll in the camera for the darkroom. False if a frame is being saved or the card failed. */
    private boolean closeRollForDarkroom() {
        if (saving || !hasRoll()) return false;
        try {
            String closedId = storeState.activeRoll.rollId();
            int count = storeState.activeRoll.shotCount();
            String when = nowTimestamp();
            rollStore.rewindRoll(storeState, when);
            logger.info("rewound roll " + closedId + " (" + count + " frames) at " + when + " from the darkroom");
            if (storeState.lastStateWarning != null) logger.info("WARN " + storeState.lastStateWarning);
            logger.flushAtomic();
            uiModel.sheetOpen = false;
            uiModel.sheetThenLoad = false;
            resetShelfSelection();
            return true;
        } catch (IOException e) {
            logger.info("FAIL rewindRoll (darkroom): " + e);
        } catch (RuntimeException e) {
            logger.info("FAIL rewindRoll (darkroom, runtime): " + e);
        }
        logger.flushAtomic();
        return false;
    }

    // ---- SETTINGS

    private void handleSettingsKey(int keyCode, int sc, int rep) {
        int n = Settings.count();       // settingsCursor is a place in the shown list, not a row number
        if (SonyKeys.isUp(keyCode, sc)) {
            moveSettings((uiModel.settingsCursor + n - 1) % n);
            return;
        }
        if (SonyKeys.isDown(keyCode, sc)) {
            moveSettings((uiModel.settingsCursor + 1) % n);
            return;
        }
        int dir = 0;
        if (SonyKeys.isLeft(keyCode, sc) || SonyKeys.isDialPrev(sc)) dir = -1;
        else if (SonyKeys.isRight(keyCode, sc) || SonyKeys.isDialNext(sc)) dir = 1;
        else if (rep == 0 && SonyKeys.isEnter(keyCode, sc)) dir = 1;
        else if (rep == 0 && SonyKeys.isMenu(keyCode, sc)) {
            goHome();
            return;
        }
        if (dir == 0) return;
        int row = Settings.rowAt(uiModel.settingsCursor);
        if (row == Settings.ABOUT || row == Settings.SUPPORT) {
            if (rep == 0 && SonyKeys.isEnter(keyCode, sc)) openSupport();
            return;
        }
        if (row == Settings.MODE) {
            int m = uiModel.expMode;
            int next = dir > 0 ? ExposureModel.nextMode(m)
                    : ((m < ExposureModel.MODE_M || m > ExposureModel.MODE_P) ? ExposureModel.MODE_M : (m + 3) % 4);
            changeMode(next, false);
        } else if (!Settings.isInfo(row)) {
            Settings.step(storeState, row, dir);
            if (row == Settings.ISO_LOCK && Settings.on(storeState, row) && hasRoll()) {
                // locked from now on: the film's own speed goes into the camera at once
                applyFilmIso(FilmCatalog.byKey(storeState.activeRoll.filmKey));
            }
            if (row == Settings.SOUND && !Settings.on(storeState, row)) sounds.stop();
            if (row == Settings.FLASH) applyFlash();
            if (row == Settings.AF_POINT) applyAfSetting();
            if (row == Settings.LANGUAGE) {
                overlay.applyLanguage();
                logger.info("language: " + overlay.langState());
            }
            saveStateSoon();
            redraw();
        }
    }

    /** Settings > Flash into the camera; the viewfinder shows a flash mark for what the camera then says. */
    private void applyFlash() {
        if (uiModel.demoMode || camera == null) {
            uiModel.flashMode = null;
            return;
        }
        uiModel.flashMode = camera.setFlashMode(Settings.FLASH_MODES[Settings.get(storeState, Settings.FLASH)]);
        syncFlash();
    }

    private void moveSettings(int pos) {
        uiModel.settingsCursor = pos;
        if (pos < uiModel.settingsTop) uiModel.settingsTop = pos;
        if (pos >= uiModel.settingsTop + overlay.settingsRows) {
            uiModel.settingsTop = pos - overlay.settingsRows + 1;
        }
        redraw();
    }

    /** UP (DISP) while shooting: the next viewfinder style, named for a moment (also when it is Off). */
    private void cycleHud() {
        Settings.step(storeState, Settings.HUD, 1);
        saveStateSoon();
        showBanner(Lang.f("VIEWFINDER: {0}", Lang.up(Settings.valueName(storeState, Settings.HUD))),
                MFilmOverlayView.BANNER_INFO, 1200);
    }

    /** STATE.TXT is written a moment after the last change, not on every key press (and always in onPause). */
    private void saveStateSoon() {
        ui.removeCallbacks(saveExposureTask);
        ui.postDelayed(saveExposureTask, 800L);
    }

    // ---- SHOOTING

    private void handleShootingKey(int keyCode, int sc, int rep) {
        if (SonyKeys.isZoom(sc)) {
            ui.removeCallbacks(zoomReleaseTask);
            if (!saving && !burstSettling && camera != null) camera.startZoom(sc == SonyKeys.SC_ZOOM_TELE);
            return;
        }
        boolean dialPrev = SonyKeys.isDialPrev(sc);
        boolean dialNext = SonyKeys.isDialNext(sc);
        if (dialPrev || dialNext) {
            int dialRow = SonyKeys.dialRow(sc);
            if (dialRow >= 0) turnCustomDial(dialRow, dialNext ? 1 : -1);
            else adjustFocusedSlot(dialNext ? 1 : -1);
            return;
        }
        if (uiModel.magnified && moveMagnified(keyCode, sc)) return;
        if (uiModel.afMoving && handleAfKey(keyCode, sc, rep)) return;
        if (rep != 0) return;
        int buttonRow = SonyKeys.buttonRow(sc);
        if (buttonRow >= 0) {
            pressCustomButton(buttonRow);
            return;
        }
        if (SonyKeys.isMovie(sc)) {
            int next = ExposureModel.nextMode(uiModel.expMode);
            changeMode(next, true);
            return;
        }
        if (SonyKeys.isLeft(keyCode, sc) || SonyKeys.isRight(keyCode, sc)) {
            moveFocus(SonyKeys.isRight(keyCode, sc) ? 1 : -1);
            return;
        }
        if (SonyKeys.isDown(keyCode, sc)) {
            if (!exposureUsable()) return;
            uiModel.focusSlot = ExposureModel.downToggle(uiModel.expMode, uiModel.focusSlot, uiModel.apertureKnown);
            popExposurePill();
            redraw();
            return;
        }
        if (saving) return;
        if (SonyKeys.isEnter(keyCode, sc) && !(hasRoll() && storeState.activeRoll.isFull())
                && camera != null && (uiModel.magnified || camera.isManualFocus()) && camera.cycleMagnify()) {
            return;     // #25: on manual focus the middle button looks closer, closer still, and back
        }
        if (SonyKeys.isUp(keyCode, sc)) {
            cycleHud();
        } else if (SonyKeys.isMenu(keyCode, sc)) {
            goHome();
        } else if (SonyKeys.isEnter(keyCode, sc)) {
            if (hasRoll() && storeState.activeRoll.isFull()) goRoll(true, false);
            else if (Settings.get(storeState, Settings.AF_POINT) == Settings.AF_MOVABLE) startAfMove();
            else goHome();
        } else if (SonyKeys.isPlayback(keyCode, sc)) {
            goRoll(false, false);
        }
    }

    /** The arrows move the magnified part of live view; the dials stay on the exposure. True when used. */
    private boolean moveMagnified(int keyCode, int sc) {
        int dx = SonyKeys.isRight(keyCode, sc) ? 1 : SonyKeys.isLeft(keyCode, sc) ? -1 : 0;
        int dy = SonyKeys.isDown(keyCode, sc) ? 1 : SonyKeys.isUp(keyCode, sc) ? -1 : 0;
        if (dx == 0 && dy == 0) return false;
        camera.moveMagnify(dx, dy);
        return true;
    }

    // ---- AF POINT (Settings > AF point = Movable)

    /** A step of the arrows, in the camera's -1000..1000 across the picture: 16 steps from edge to edge. */
    private static final int AF_STEP = 125;
    private int afTouchLogged;

    /** ENTER on the viewfinder: the AF point's marks turn amber and the arrows move it. */
    private void startAfMove() {
        if (!exposureUsable()) return;
        uiModel.afMoving = true;
        uiModel.afShown = true;
        if (!camera.setAfPoint(uiModel.afX, uiModel.afY)) {
            uiModel.afMoving = false;
            uiModel.afShown = false;
            showBanner(Lang.t("AF POINT NOT AVAILABLE"), MFilmOverlayView.BANNER_WARN, 2000);
        }
        redraw();
    }

    /** Keys while the AF point moves: arrows and dial move it, ENTER or MENU end it. True when used. */
    private boolean handleAfKey(int keyCode, int sc, int rep) {
        if (SonyKeys.isDialPrev(sc) || SonyKeys.isDialNext(sc)) {
            moveAf(SonyKeys.isDialNext(sc) ? AF_STEP : -AF_STEP, 0);
            return true;
        }
        if (SonyKeys.isLeft(keyCode, sc) || SonyKeys.isRight(keyCode, sc)) {
            moveAf(SonyKeys.isRight(keyCode, sc) ? AF_STEP : -AF_STEP, 0);
            return true;
        }
        if (SonyKeys.isUp(keyCode, sc) || SonyKeys.isDown(keyCode, sc)) {
            moveAf(0, SonyKeys.isDown(keyCode, sc) ? AF_STEP : -AF_STEP);
            return true;
        }
        if (rep != 0) return true;
        if (SonyKeys.isEnter(keyCode, sc) || SonyKeys.isMenu(keyCode, sc)) {
            uiModel.afMoving = false;
            logger.info("af point set at " + uiModel.afX + "," + uiModel.afY);
            redraw();
            return true;
        }
        return false;
    }

    private void moveAf(int dx, int dy) {
        setAf(uiModel.afX + dx, uiModel.afY + dy);
    }

    private void setAf(int x, int y) {
        // the spot stays inside the picture (Sony's own flexible spot stops short of the edges too)
        uiModel.afX = Math.max(-875, Math.min(875, x));
        uiModel.afY = Math.max(-875, Math.min(875, y));
        uiModel.afShown = true;
        if (camera != null) camera.setAfPoint(uiModel.afX, uiModel.afY);
        redraw();
    }

    /** Settings > AF point changed: Camera hands the AF area back to the camera. */
    private void applyAfSetting() {
        boolean movable = Settings.get(storeState, Settings.AF_POINT) == Settings.AF_MOVABLE;
        uiModel.afMoving = false;
        uiModel.afShown = false;
        if (uiModel.demoMode || camera == null) return;
        if (movable) uiModel.afShown = camera.setAfPoint(uiModel.afX, uiModel.afY);
        else camera.clearAfPoint();
    }

    /**
     * Fits everything to a display of this aspect (width / height): the screens' layout, and where live view's
     * picture (3:2, or 4:3 on the HX and WX zooms) lies under the viewfinder, fitted inside the display.
     */
    private void fitDisplay(float aspect) {
        overlay.setDisplayAspect(aspect);
        shownAspect = aspect;
        placeLiveView();
        dark.displayChanged();
    }

    private float shownAspect;
    /** {left, top, right, bottom} of live view in the 640x480 framebuffer as the firmware reports it, or null. */
    private int[] shownVideo;

    /**
     * Where live view's picture lies under the grid and the AF point: where the firmware says it is, else the
     * place worked out from the display's shape. Sony #19: on an a7 II's 4:3 LCD the picture is at the top with
     * one bar below it, not in the middle.
     */
    private void placeLiveView() {
        float img = body.jpegOnlyBody() ? 4f / 3f : 3f / 2f;
        float[] p = DisplayShape.reportedPicture(shownVideo, shownAspect, img);
        boolean reported = p != null;
        if (!reported) {
            p = displayWatch != null && displayWatch.onFinder()
                    ? DisplayShape.picture(shownAspect, img) : DisplayShape.panelPicture(shownAspect, img);
        }
        uiModel.lvL = p[0];
        uiModel.lvT = p[1];
        uiModel.lvR = p[2];
        uiModel.lvB = p[3];
        String line = "live view: " + (reported ? "from the camera" : "worked out") + " "
                + Math.round(p[0]) + "," + Math.round(p[1]) + "-" + Math.round(p[2]) + "," + Math.round(p[3]);
        if (liveViewLines < 12 && !line.equals(lastLiveViewLine)) {
            liveViewLines++;
            logger.info(line);
        }
        lastLiveViewLine = line;
        redraw();
    }

    private String lastLiveViewLine;
    private int liveViewLines;

    /**
     * A tap on the screen of the a5100 or a6500 while shooting: with AF point = Movable (a tap also turns it
     * to Movable) the flexible spot goes where the finger was. The first taps are logged, to see what the
     * camera reports for its touch panel.
     */
    @Override
    public boolean dispatchTouchEvent(android.view.MotionEvent e) {
        int act = e.getAction() & android.view.MotionEvent.ACTION_MASK;
        if (afTouchLogged < 6 && act != android.view.MotionEvent.ACTION_MOVE) {
            afTouchLogged++;
            logger.info("touch: action=" + act + " x=" + (int) e.getX() + " y=" + (int) e.getY() + " view="
                    + (overlay != null ? overlay.getWidth() + "x" + overlay.getHeight() : "?"));
        }
        if (act != android.view.MotionEvent.ACTION_UP) return true;
        if (uiModel.screen != MFilmOverlayView.SCREEN_SHOOTING || saving || overlay == null) return true;
        if (overlay.getWidth() <= 0 || overlay.getHeight() <= 0) return true;
        float lx = e.getX() * MFilmOverlayView.W / overlay.getWidth();
        float ly = e.getY() * overlay.H / overlay.getHeight();
        if (lx < uiModel.lvL || lx > uiModel.lvR || ly < uiModel.lvT || ly > uiModel.lvB) return true;
        if (!exposureUsable()) return true;
        if (Settings.get(storeState, Settings.AF_POINT) != Settings.AF_MOVABLE) {
            Settings.set(storeState, Settings.AF_POINT, Settings.AF_MOVABLE);
            saveStateSoon();
        }
        int x = Math.round((lx - uiModel.lvL) / (uiModel.lvR - uiModel.lvL) * 2000f - 1000f);
        int y = Math.round((ly - uiModel.lvT) / (uiModel.lvB - uiModel.lvT) * 2000f - 1000f);
        setAf(x, y);
        logger.info("af point by touch at " + uiModel.afX + "," + uiModel.afY);
        return true;
    }

    /** Exposure keys work only with a live CameraEx and never while a frame is being saved. */
    private boolean exposureUsable() {
        if (saving) return false;
        if (camera == null || !uiModel.exposureLive) {
            showBanner(Lang.t(uiModel.demoMode ? "NO CAMERA CONTROL IN DEMO MODE" : "CAMERA NOT READY"),
                    MFilmOverlayView.BANNER_INFO, 1500);
            return false;
        }
        return true;
    }

    private void changeMode(int mode, boolean fromMovieKey) {
        if (!exposureUsable()) return;
        boolean ok = camera.setMode(mode);
        syncExposure(true);
        uiModel.focusSlot = ExposureModel.defaultSlot(uiModel.expMode, uiModel.apertureKnown);
        logger.info("mode -> " + ExposureModel.letter(mode) + (ok ? "" : " FAILED") + " readback="
                + ExposureModel.letter(uiModel.expMode));
        if (!ok) {
            showBanner(Lang.t("MODE CHANGE FAILED"), MFilmOverlayView.BANNER_WARN, 2000);
            redraw();
            return;
        }
        if (fromMovieKey) {
            showBanner(ExposureModel.modeToast(uiModel.expMode), MFilmOverlayView.BANNER_INFO, MODE_TOAST_MS);
            uiModel.badgeFlash = true;
            ui.removeCallbacks(clearBadgeTask);
            ui.postDelayed(clearBadgeTask, MODE_TOAST_MS);
            popExposurePill();
        }
        redraw();
    }

    private void adjustFocusedSlot(int dir) {
        if (!exposureUsable()) return;
        int slot = ExposureModel.sanitizeSlot(uiModel.expMode, uiModel.focusSlot, uiModel.apertureKnown);
        uiModel.focusSlot = slot;
        stepSlot(slot, dir);
    }

    /**
     * Dial 2 or 3 while shooting, as set in Settings: the selected value (as the main wheel), always one
     * value (the selection stays where it is), or nothing.
     */
    private void turnCustomDial(int row, int dir) {
        int choice = Settings.get(storeState, row);
        if (choice == KeyMap.DIAL_OFF) return;
        if (choice == KeyMap.DIAL_SELECTED) {
            adjustFocusedSlot(dir);
            return;
        }
        if (!exposureUsable()) return;
        int slot = KeyMap.dialSlot(choice, uiModel.expMode, uiModel.focusSlot, uiModel.apertureKnown);
        if (slot == ExposureModel.SLOT_NONE) {
            showBanner(KeyMap.notInMode(KeyMap.fixedDialSlot(choice), uiModel.expMode, uiModel.apertureKnown),
                    MFilmOverlayView.BANNER_INFO, 1500);
            return;
        }
        stepSlot(slot, dir);
    }

    /** C1, C2, C3, AEL or Fn pressed while shooting, as set in Settings. */
    private void pressCustomButton(int row) {
        int choice = Settings.get(storeState, row);
        switch (choice) {
            case KeyMap.BTN_OFF:
                noteButton(row, choice, "off");
                return;
            case KeyMap.BTN_NEXT:
                moveFocus(1);
                noteButton(row, choice, "focus " + uiModel.focusSlot);
                return;
            case KeyMap.BTN_MODE:
                changeMode(ExposureModel.nextMode(uiModel.expMode), true);
                noteButton(row, choice, "mode " + uiModel.expMode);
                return;
            case KeyMap.BTN_HUD:
                if (!saving) cycleHud();
                noteButton(row, choice, saving ? "saving" : "done");
                return;
            case KeyMap.BTN_ROLL:
                if (!saving) goRoll(false, false);
                noteButton(row, choice, saving ? "saving" : "done");
                return;
            default:
                break;
        }
        int slot = KeyMap.buttonSlot(choice);
        if (slot == ExposureModel.SLOT_NONE) return;
        if (!exposureUsable()) {
            noteButton(row, choice, "camera not ready");
            return;
        }
        if (!ExposureModel.slotAvailable(uiModel.expMode, slot, uiModel.apertureKnown)) {
            noteButton(row, choice, "not in mode " + uiModel.expMode);
            showBanner(KeyMap.notInMode(slot, uiModel.expMode, uiModel.apertureKnown), MFilmOverlayView.BANNER_INFO, 1500);
            return;
        }
        if (slot == ExposureModel.SLOT_ISO && lockedFilmIso() > 0) {
            noteButton(row, choice, "ISO locked to the film");
            showBanner(Lang.t("ISO IS LOCKED TO THE FILM (SETTINGS > FILM ISO)"), MFilmOverlayView.BANNER_INFO, 1800);
            return;
        }
        int was = uiModel.focusSlot;
        uiModel.focusSlot = slot;
        popExposurePill();
        redraw();
        noteButton(row, choice, "focus " + was + " -> " + slot + " (0 SS, 1 F, 2 ISO, 3 EV)");
    }

    /** The first press of each custom button in a session, with what it did, for MFILM.LOG (#293). */
    private void noteButton(int row, int choice, String outcome) {
        if (!loggedButtons.add(row)) return;
        String label = row >= 0 && row < Settings.LABELS.length ? Settings.LABELS[row] : ("row " + row);
        String what = choice >= 0 && choice < KeyMap.BUTTON_CHOICES.length ? KeyMap.BUTTON_CHOICES[choice] : ("" + choice);
        logger.info("button: " + label + " = " + what + ": " + outcome);
    }

    /** LEFT / RIGHT while shooting: the selection moves to the previous or next value this mode lets you set. */
    private void moveFocus(int dir) {
        if (!exposureUsable()) return;
        int slot = ExposureModel.moveSlot(uiModel.expMode, uiModel.focusSlot, dir, uiModel.apertureKnown);
        if (slot == ExposureModel.SLOT_ISO && lockedFilmIso() > 0) {
            // the ISO belongs to the film: step over it
            slot = ExposureModel.moveSlot(uiModel.expMode, slot, dir, uiModel.apertureKnown);
            if (slot == ExposureModel.SLOT_ISO) slot = uiModel.focusSlot;
        }
        uiModel.focusSlot = slot;
        popExposurePill();
        redraw();
    }

    /** One click of a value in the camera (exposureUsable() already checked). */
    private void stepSlot(int slot, int dir) {
        switch (slot) {
            case ExposureModel.SLOT_SS:
                camera.stepShutter(dir);
                break;
            case ExposureModel.SLOT_F:
                camera.stepAperture(dir);
                break;
            case ExposureModel.SLOT_ISO:
                if (lockedFilmIso() > 0) {
                    showBanner(Lang.t("ISO IS LOCKED TO THE FILM (SETTINGS > FILM ISO)"), MFilmOverlayView.BANNER_INFO, 1800);
                    return;
                }
                camera.stepIso(dir);
                break;
            case ExposureModel.SLOT_EV:
                camera.stepEv(dir);
                break;
            default:
                break;
        }
        syncExposure(true);
        popExposurePill();
        redraw();
    }

    /** Shows the exposure pill for 2 s after any exposure key (the styles without a standing readout). */
    private void popExposurePill() {
        uiModel.expPill = true;
        ui.removeCallbacks(clearPillTask);
        ui.postDelayed(clearPillTask, EXP_PILL_MS);
    }

    // ------------------------------------------------------------ Capture & file-stability loop

    /** Shutter from a menu jumps back to SHOOTING (active, not full, rewind sheet closed). */
    private boolean bringToShooting() {
        if (!hasRoll()) return false;
        if (uiModel.screen == MFilmOverlayView.SCREEN_SHOOTING) return true;
        // not out of the start-up mark, a rewind, or a roll in the developer (the camera is released then)
        if (uiModel.screen == MFilmOverlayView.SCREEN_BOOT || uiModel.screen == MFilmOverlayView.SCREEN_DEVELOP
                || uiModel.rewinding || uiModel.loading) {
            return false;
        }
        if (storeState.activeRoll.isFull() || uiModel.sheetOpen) return false;
        goShooting();
        return true;
    }

    private void handleShutterHalfDown() {
        stopZoom("shutter button");
        if (camera != null) camera.stopMagnify("half-press");
        if (!bringToShooting()) return;
        uiModel.afMoving = false;
        if (saving || reconciling || burstSettling || storeState.activeRoll.isFull()) return;
        if (camera != null) camera.startAutoFocus();
    }

    private void handleShutterFullDown() {
        if (!hasRoll() && waitingForCard()) return;
        if (!bringToShooting()) return;
        if (saving) return;
        if (burstSettling) {
            showBanner(Lang.t("WRITING BURST - WAIT"), MFilmOverlayView.BANNER_WARN, 1500);
            return;
        }
        if (reconciling) {
            showBanner(Lang.t("CHECKING LAST SHOT - WAIT"), MFilmOverlayView.BANNER_WARN, 1500);
            return;
        }

        RollLog roll = storeState.activeRoll;
        if (roll.isFull()) {
            showBanner(Lang.t("ROLL COMPLETE - PRESS ENTER"), MFilmOverlayView.BANNER_AMBER, 2500);
            return;
        }
        refreshSystemTelemetry();
        if (uiModel.cardFreeMb >= 0 && uiModel.cardFreeMb < MIN_CARD_FREE_MB) {
            showBanner(Lang.t("CARD LOW (<100 MB) - CANNOT SHOOT"), MFilmOverlayView.BANNER_WARN, 3000);
            return;
        }
        if (camera == null || !camera.isOpen()) {
            showBanner(Lang.t("CAMERA NOT READY"), MFilmOverlayView.BANNER_WARN, 2000);
            return;
        }

        final boolean demo = camera.isDemoMode();
        // #293 B4: the last press failed (say "Shutter timeout") but the camera may still have written its photo
        // after M-Film stopped waiting. It joins the baseline now, so this press does not count it as its own.
        if (lastShotFailed && !demo && dcimBaseline != null) {
            lastShotFailed = false;
            List<DcimScanner.DcfNumber> late = DcimScanner.findNewPhotosAfter(dcimDir, dcimBaseline);
            if (late != null && !late.isEmpty()) {
                dcimBaseline = ShotWait.absorbLatePhotos(dcimBaseline, late);
                DcimScanner.DcfNumber last = late.get(late.size() - 1);
                logger.info("WARN " + late.size() + " photo(s) written after the last failed press (newest "
                        + last.dirNo + "/" + last.fileNo + "): left on the card, not on the roll, not this press's");
            }
        }
        // N4: never shoot without a pre-shot DCIM baseline (it decides which file is the new frame).
        // Sony #11: a card that could not be read leaves none (applyBaselineScan), so this waits for the card.
        final DcimScanner.Snapshot preShotBaseline = dcimBaseline;
        if ((preShotBaseline == null || !preShotBaseline.ready) && !demo) {
            showBanner(Lang.t("PREPARING CARD - TRY AGAIN"), MFilmOverlayView.BANNER_INFO, 2000);
            refreshDcimBaselineAsync();
            return;
        }

        final String fmt = camera.getStorageFormat();
        final boolean jpegOnly = DcimScanner.isJpegOnlyFormat(fmt);
        final String[] expectedExts = DcimScanner.expectedExtensions(fmt);
        uiModel.storageFmt = fmt;
        uiModel.jpegOnly = warnJpegOnly(fmt);
        uiModel.rawOnly = DcimScanner.isRawOnlyFormat(fmt);

        final RollLog.Frame lastRecorded = roll.lastFrame();
        final int lastDirNo = lastRecorded != null ? lastRecorded.dirNo : -1;
        final int lastFileNo = lastRecorded != null ? lastRecorded.fileNo : -1;
        currentShotBaseline = preShotBaseline;
        currentExpectedExts = expectedExts;
        currentJpegOnly = jpegOnly;

        final long mySeq;
        synchronized (shotLock) {
            activeShotSeq++;
            mySeq = activeShotSeq;
            gotShutter = false;
            shutterStatus = -1;
            gotReviewInfo = false;
            reviewDirNo = -1;
            reviewFileNo = -1;
            reviewFstop = null;
            reviewRecTime = null;
            gotCamError = false;
            camErrorMsg = null;
        }

        if (!demo) {
            // #15: written to the card BEFORE takePicture(), while the camera is not writing a photo yet, so a
            // shot the camera does not live through still shows in the log. Costs one log write of shutter lag
            // (its time is in the next line). Unlike #11 review A1 on purpose: see the commit message.
            long tDiag = SystemClock.uptimeMillis();
            logger.info("shot: press roll=" + roll.rollId() + " next=" + (roll.shotCount() + 1) + "/" + roll.exposures
                    + " fmt=" + fmt + " after=" + (preShotBaseline.newest != null
                    ? preShotBaseline.newest.dirNo + "/" + preShotBaseline.newest.fileNo : "-")
                    + " batt=" + uiModel.batteryPct + "% card=" + uiModel.cardFreeMb + "MB "
                    + camera.readPressState() + " " + diagSystem());
            logger.flushAtomic();
            logger.info("shot: press line written in " + (SystemClock.uptimeMillis() - tDiag) + " ms, takePicture()");
        }
        shotPressUptime = SystemClock.uptimeMillis();
        // the UI thread has not answered yet; uiTick runs once this key event is done, so the first heartbeat
        // says "stuck" when the UI thread never got back after the press (#11 review A2)
        uiTickUptime = shotPressUptime - 1;
        ui.post(uiTick);
        final int eventsAtPress = shotEvents;
        if (!camera.takePicture()) {
            if (!demo) {
                logger.info("shot: takePicture() failed " + sincePress());
                logger.flushAtomic();
            }
            return;
        }
        final long pressWallMs = System.currentTimeMillis();
        if (!demo) logger.info("shot: takePicture() returned " + sincePress());

        saving = true;
        uiModel.saving = true;
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        setAutoPowerOff(false);
        redraw();

        // N6: persist pendingShot right away with the newest photo already on the card.
        if (!demo) {
            int aDir = lastDirNo;
            int aFile = lastFileNo;
            if (preShotBaseline != null && preShotBaseline.newest != null) {
                aDir = preShotBaseline.newest.dirNo;
                aFile = preShotBaseline.newest.fileNo;
            }
            long tPending = SystemClock.uptimeMillis();
            try {
                rollStore.markShotPending(storeState, aDir, aFile);
            } catch (IOException e) {
                logger.info("WARN markShotPending failed: " + e);
            } catch (RuntimeException e) {
                logger.info("WARN markShotPending failed (runtime): " + e);
            }
            logger.info("shot: STATE.TXT pending written in " + (SystemClock.uptimeMillis() - tPending) + " ms "
                    + sincePress());
        }

        final long tPress = SystemClock.uptimeMillis();
        Thread watcher = new Thread(new Runnable() {
            public void run() {
                if (demo) {
                    finishDemoShot(mySeq, jpegOnly);
                } else {
                    // #15: the takePicture/STATE.TXT lines, written off the UI thread
                    logger.flushAtomic();
                    watchRealShot(mySeq, tPress, pressWallMs, preShotBaseline, lastDirNo, lastFileNo,
                            expectedExts, jpegOnly, eventsAtPress);
                }
            }
        }, "mfilm-shot");
        watcher.start();
    }

    private void finishDemoShot(final long seq, final boolean jpegOnly) {
        try {
            Thread.sleep(350);
        } catch (InterruptedException ignored) {
        }
        final int num = demoCounter++;
        final String fname = String.format(Locale.US, "DSC0%04d.ARW", 9000 + num);
        completeShotRecord(seq, fname, 100, 9000 + num, "f/4.0", jpegOnly, 350L, null, null);
    }

    /**
     * A new file for this shot when ReviewInfo gave none. Issue #285 (a6000, drive mode continuous): one
     * press made two files and the lower one was later taken as the next frame, so only files numbered above
     * the newest file before the press count, unless allowBelow (the 15 s timeout).
     */
    private DcimScanner.DcfNumber findFallbackNewPhoto(DcimScanner.Snapshot preShotBaseline,
                                                       int lastDirNo, int lastFileNo, boolean allowBelow) {
        if (preShotBaseline != null && preShotBaseline.ready) {
            return DcimScanner.pickShotFile(DcimScanner.findNewPhotosAfter(dcimDir, preShotBaseline),
                    preShotBaseline.newest, allowBelow);
        }
        if (lastDirNo >= 100 && lastFileNo >= 0) {
            List<DcimScanner.DcfNumber> newer = DcimScanner.findPhotosNewerThan(dcimDir, lastDirNo, lastFileNo);
            return newer.isEmpty() ? null : newer.get(newer.size() - 1);
        }
        return null;
    }

    private void watchRealShot(long seq, long tPress, long pressWallMs, DcimScanner.Snapshot preShotBaseline,
                               int lastDirNo, int lastFileNo, String[] expectedExts, boolean jpegOnly,
                               int eventsAtPress) {
        // #15 heartbeat: shutter, target, UI thread answering, M-Film's CPU, memory; the log is written each
        // time, and whenever a camera callback logged a shot event
        int beats = 0;
        int eventsFlushed = eventsAtPress;
        long lastUiPost = tPress;
        long lastCpuMs = android.os.Process.getElapsedCpuTime();
        long lastBeatAt = tPress;
        long lastSize = -1L;
        int targetDir = -1;
        int targetFile = -1;
        String fstop = null;
        String recTime = null;
        boolean reviewApplied = false;

        long lastSig = Long.MIN_VALUE;
        long stableSince = 0L;
        long lastFallbackScan = 0L;
        long lastDirResolve = 0L;
        String resolvedName = null;
        boolean resolvedHasArw = false;
        boolean lateFileSeen = false;
        boolean lateFailureLogged = false;
        DcimScanner.ShotProbe shotProbe = new DcimScanner.ShotProbe(preShotBaseline);

        while (!paused) {
            long now = SystemClock.uptimeMillis();
            long el = now - tPress;

            if (ShotDiag.heartbeatDue(el, beats)) {
                beats = ShotDiag.nextHeartbeat(el, beats);
                long cpu = android.os.Process.getElapsedCpuTime();
                String uiState = uiTickUptime >= lastUiPost ? "ok" : ("stuck " + (now - lastUiPost) + "ms");
                boolean sr;
                int ss;
                synchronized (shotLock) {
                    if (seq != activeShotSeq) return;
                    sr = gotShutter;
                    ss = shutterStatus;
                }
                logger.info("shot hb " + sincePress() + ": shutter=" + (sr ? Integer.toString(ss) : "-")
                        + " target=" + targetDir + "/" + targetFile
                        + (resolvedName != null ? " " + resolvedName + " sig=" + lastSize : "")
                        + " ui=" + uiState + " cpu=" + ShotDiag.cpuShare(cpu - lastCpuMs, now - lastBeatAt)
                        + " " + diagSystem());
                eventsFlushed = shotEvents;
                logger.flushAtomic();
                lastCpuMs = cpu;
                lastBeatAt = now;
                lastUiPost = SystemClock.uptimeMillis();
                ui.post(uiTick);
            } else if (shotEvents != eventsFlushed) {
                eventsFlushed = shotEvents;
                logger.flushAtomic();
            }

            boolean shutterReady;
            int sStatus;
            boolean errFlag;
            String errText;
            synchronized (shotLock) {
                if (seq != activeShotSeq) return;
                shutterReady = gotShutter;
                sStatus = shutterStatus;
                errFlag = gotCamError;
                errText = camErrorMsg;
                if (!reviewApplied && gotReviewInfo && reviewFileNo >= 0) {
                    reviewApplied = true;
                    fstop = reviewFstop;
                    recTime = reviewRecTime;
                    // N5: never invent folder 100; an unknown folder is resolved from the card below.
                    int rDir = reviewDirNo >= 100 ? reviewDirNo
                            : ((targetDir >= 100 && targetFile == reviewFileNo) ? targetDir : -1);
                    if (rDir != targetDir || reviewFileNo != targetFile) {
                        targetDir = rDir;
                        targetFile = reviewFileNo;
                        lastSig = Long.MIN_VALUE;
                        stableSince = 0L;
                        resolvedName = null;
                    }
                }
            }

            // The order of the checks is ShotWait.decide (tested in RollTests).
            int act = ShotWait.decide(errFlag, shutterReady, sStatus, lateFileSeen, el);
            // #293: no shutter event after 3.5 s. The camera may still have taken the photo, so look on the card
            // (only files above the newest file before the press) until the grace time ends, and once more then.
            if ((act == ShotWait.LATE_SCAN && now - lastFallbackScan >= FALLBACK_SCAN_INTERVAL_MS)
                    || act == ShotWait.FAIL_TIMEOUT) {
                lastFallbackScan = now;
                DcimScanner.DcfNumber found = findFallbackNewPhoto(preShotBaseline, lastDirNo, lastFileNo, false);
                if (found != null) {
                    lateFileSeen = true;
                    if (targetFile < 0) {
                        targetDir = found.dirNo;
                        targetFile = found.fileNo;
                        lastSig = Long.MIN_VALUE;
                        stableSince = 0L;
                        resolvedName = null;
                    }
                    final long lateMs = el;
                    final int lateDir = found.dirNo;
                    final int lateFile = found.fileNo;
                    ui.post(new Runnable() {
                        public void run() {
                            logger.info("WARN no shutter event in " + ShotWait.SHUTTER_TIMEOUT_MS + " ms, but a new photo is on the card ("
                                    + lateDir + "/" + lateFile + " at " + lateMs + " ms): following it");
                        }
                    });
                    act = ShotWait.decide(errFlag, shutterReady, sStatus, lateFileSeen, el);
                }
            }
            if (act == ShotWait.FAIL_ERROR) {
                completeShotRecord(seq, null, -1, -1, null, jpegOnly, el, errText != null ? errText : "Camera error", null);
                return;
            }
            if (act == ShotWait.FAIL_SHUTTER) {
                completeShotRecord(seq, null, -1, -1, null, jpegOnly, el,
                        sStatus == 1 ? "Shutter canceled" : ("Shutter error " + sStatus), null);
                return;
            }
            if (act == ShotWait.FAIL_TIMEOUT) {
                completeShotRecord(seq, null, -1, -1, null, jpegOnly, el, "Shutter timeout", null);
                return;
            }
            // B3: the photo is already on the card, so a late cancel/error is only logged and the file is followed.
            if (!lateFailureLogged && ShotWait.ignoredLateFailure(errFlag, shutterReady, sStatus, lateFileSeen)) {
                lateFailureLogged = true;
                final String why = errFlag ? ("camera error " + errText) : ("shutter status " + sStatus);
                final long whyMs = el;
                ui.post(new Runnable() {
                    public void run() {
                        logger.info("WARN " + why + " at " + whyMs + " ms after the new photo was on the card: following it");
                    }
                });
            }
            final boolean follow = act == ShotWait.FOLLOW;

            // N5: ReviewInfo gave a file number but no usable folder: find the folder holding that new file.
            if (follow && targetFile >= 0 && targetDir < 100 && now - lastDirResolve >= DIR_RESOLVE_INTERVAL_MS) {
                lastDirResolve = now;
                int d = DcimScanner.findDirForFileNo(dcimDir, targetFile, preShotBaseline);
                if (d >= 100) {
                    targetDir = d;
                    lastSig = Long.MIN_VALUE;
                    stableSince = 0L;
                }
            }

            // Fallback when half-press skipped ReviewInfo: discover ANY new DCF file added since preShotBaseline.
            if (follow && targetFile < 0 && el >= FALLBACK_SCAN_DELAY_MS
                    && (now - lastFallbackScan >= FALLBACK_SCAN_INTERVAL_MS)) {
                lastFallbackScan = now;
                DcimScanner.DcfNumber found = findFallbackNewPhoto(preShotBaseline, lastDirNo, lastFileNo, false);
                if (found != null) {
                    targetDir = found.dirNo;
                    targetFile = found.fileNo;
                    lastSig = Long.MIN_VALUE;
                    stableSince = 0L;
                    resolvedName = null;
                }
            }

            // Poll card file sizes directly (never relies on PreviewStartListener).
            if (follow && targetFile >= 0 && targetDir >= 100) {
                DcimScanner.ProbeResult probe = shotProbe.probe(dcimDir, targetDir, targetFile, expectedExts, now);
                if (probe.primaryFilename != null) {
                    resolvedName = probe.primaryFilename;
                    resolvedHasArw = probe.hasArw;
                }
                lastSize = probe.sizeSignature;
                if (probe.sizeSignature != lastSig) {
                    lastSig = probe.sizeSignature;
                    stableSince = now;
                }
                if (probe.allExpectedPresent && now - stableSince >= FILE_STABLE_MS) {
                    String when = frameTimeFor(recTime, targetDir, resolvedName, pressWallMs);
                    completeShotRecord(seq, resolvedName, targetDir, targetFile, fstop,
                            jpegOnly || !resolvedHasArw, el, null, when, photosThisPress(preShotBaseline));
                    return;
                }
            }

            if (el > FILE_TIMEOUT_MS) {
                if (resolvedName == null && follow) {
                    DcimScanner.DcfNumber found = findFallbackNewPhoto(preShotBaseline, lastDirNo, lastFileNo, true);
                    if (found != null) {
                        DcimScanner.ProbeResult probe = DcimScanner.probeFiles(dcimDir, found.dirNo, found.fileNo, expectedExts);
                        if (probe.primaryFilename != null) {
                            targetDir = found.dirNo;
                            targetFile = found.fileNo;
                            resolvedName = probe.primaryFilename;
                            resolvedHasArw = probe.hasArw;
                        }
                    }
                }
                if (resolvedName != null) {
                    String when = frameTimeFor(recTime, targetDir, resolvedName, pressWallMs);
                    completeShotRecord(seq, resolvedName, targetDir, targetFile, fstop,
                            jpegOnly || !resolvedHasArw, el, null, when, photosThisPress(preShotBaseline));
                } else {
                    // Sony #19: the names on the card say why (this is the watcher thread, not the UI thread)
                    logger.info("WARN photo not seen: target " + targetDir + "/" + targetFile + "; "
                            + DcimScanner.describe(dcimDir));
                    completeShotRecord(seq, null, -1, -1, null, jpegOnly, el, "Photo file not seen in 15 s", null);
                }
                return;
            }

            synchronized (shotLock) {
                try {
                    shotLock.wait(POLL_STEP_MS);
                } catch (InterruptedException ignored) {
                    return;
                }
            }
        }
    }

    /** Worker thread: camera rec* time, else EXIF of the new file (read-only), else best clock. */
    private String frameTimeFor(String recTime, int dirNo, String filename, long pressWallMs) {
        String exif = null;
        if (recTime == null || CameraTime.isEpochGarbage(recTime)) {
            exif = readExifFor(dcimDir, dirNo, filename);
        }
        return pickFrameTime(recTime, exif, pressWallMs);
    }

    private static String readExifFor(File dcim, int dirNo, String filename) {
        if (filename == null) return null;
        File dir = DcimScanner.findDir(dcim, dirNo);
        if (dir == null) return null;
        return CameraTime.readExifDateTime(new File(dir, filename));
    }

    /** Frame time order: rec* -> EXIF -> Android+camera offset -> Android clock. Each camera time teaches the offset. */
    private static String pickFrameTime(String recTime, String exifTime, long pressWallMs) {
        long now = System.currentTimeMillis();
        if (recTime != null && !CameraTime.isEpochGarbage(recTime) && CameraTime.parseMs(recTime) >= 0) {
            return recTime;
        }
        if (exifTime != null && !CameraTime.isEpochGarbage(exifTime) && CameraTime.parseMs(exifTime) >= 0) {
            CameraTime.learn(exifTime, pressWallMs > 0 ? pressWallMs : now);
            return exifTime;
        }
        String best = CameraTime.bestNow(now);
        return best != null ? best : RollLog.nowTimestamp();
    }

    /** loaded= / rewound timestamps: Android clock corrected by the learned camera offset when known. */
    private static String nowTimestamp() {
        String best = CameraTime.bestNow(System.currentTimeMillis());
        return best != null ? best : RollLog.nowTimestamp();
    }

    /** Worker thread: new files above the newest file before the press (more than 1 = one press, several photos). */
    private int photosThisPress(DcimScanner.Snapshot preShotBaseline) {
        if (preShotBaseline == null || !preShotBaseline.ready) return 1;
        long t0 = SystemClock.uptimeMillis();
        int n = DcimScanner.countAbove(DcimScanner.findNewPhotosAfter(dcimDir, preShotBaseline), preShotBaseline.newest);
        lastPressScanMs = SystemClock.uptimeMillis() - t0;
        return n;
    }

    private void completeShotRecord(final long seq, final String filename, final int dirNo, final int fileNo,
                                    final String fstop, final boolean jpegOnly, final long elapsedMs,
                                    final String error, final String when) {
        completeShotRecord(seq, filename, dirNo, fileNo, fstop, jpegOnly, elapsedMs, error, when, 1);
    }

    private void completeShotRecord(final long seq, final String filename, final int dirNo, final int fileNo,
                                    final String fstop, final boolean jpegOnly, final long elapsedMs,
                                    final String error, final String when, final int pressPhotos) {
        ui.post(new Runnable() {
            public void run() {
                synchronized (shotLock) {
                    if (seq != activeShotSeq) return;
                }
                saving = false;
                uiModel.saving = false;
                getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
                if (!paused) setAutoPowerOff(true);

                if (error != null || filename == null) {
                    logger.info("shot failed (" + elapsedMs + " ms): " + error);
                    lastShotFailed = true;
                    clearShotPendingQuiet();
                    logger.flushAtomic();
                    showBanner(error != null ? error.toUpperCase(Locale.US) : Lang.t("CAPTURE FAILED"),
                            MFilmOverlayView.BANNER_WARN, 3500);
                    redraw();
                    return;
                }

                try {
                    String ts = when != null ? when : nowTimestamp();
                    String loadedBefore = storeState.activeRoll.loaded;
                    RollLog.Frame frame = rollStore.recordFrame(
                            storeState, filename, dirNo, fileNo, fstop, jpegOnly, ts);
                    if (dcimBaseline != null && dirNo >= 100 && fileNo >= 0) {
                        dcimBaseline = dcimBaseline.withAdded(dirNo, fileNo);
                    }
                    refreshSystemTelemetry();
                    logger.info("frame " + frame.no + "/" + storeState.activeRoll.exposures
                            + " " + frame.filename + " dir=" + dirNo + " at " + frame.when + " " + elapsedMs + "ms"
                            + " heap=" + uiModel.heapText + " card=" + uiModel.cardFreeMb + "MB"
                            + (jpegOnly ? " [JPEG-ONLY]" : "")
                            + (lastPressScanMs >= 0 ? " scan=" + lastPressScanMs + "ms" : ""));
                    lastPressScanMs = -1L;
                    if (storeState.activeRoll.loaded != null && !storeState.activeRoll.loaded.equals(loadedBefore)) {
                        logger.info("roll " + storeState.activeRoll.rollId() + " loaded= set from the camera clock: "
                                + storeState.activeRoll.loaded + " (was " + loadedBefore + ")");
                    }
                    if (pressPhotos > 1) {
                        // Issue #285: drive mode continuous. The frame keeps the file ReviewInfo or the fallback
                        // chose (not always the burst's last); the others stay on the card but are not frames.
                        // The shutter waits until the camera has written the whole burst.
                        logger.info("WARN one press made " + pressPhotos + " photos (drive mode not single?);"
                                + " frame " + frame.no + " = " + frame.filename);
                        uiModel.driveNotSingle = true;
                        startBurstSettle();
                    }
                    if (storeState.lastStateWarning != null) {
                        logger.info("WARN " + storeState.lastStateWarning);
                    }
                    logger.flushAtomic();
                    if (storeState.lastStateWarning != null) {
                        showBanner(Lang.f("SAVED {0}", filename) + " (STATE.TXT WARN)", MFilmOverlayView.BANNER_WARN, 3500);
                    } else if (storeState.activeRoll.isFull()) {
                        showBanner(Lang.f("ROLL COMPLETE ({0}/{1}) - PRESS ENTER", storeState.activeRoll.shotCount(),
                                storeState.activeRoll.exposures),
                                MFilmOverlayView.BANNER_AMBER, 5000);
                    } else if (pressPhotos > 1) {
                        showBanner(pressPhotos + " PHOTOS IN ONE PRESS - SET DRIVE MODE TO SINGLE",
                                MFilmOverlayView.BANNER_WARN, 4500);
                    } else if (CameraTime.cameraClockUnset() && !clockWarned) {
                        clockWarned = true;
                        showBanner(Lang.t("CAMERA CLOCK NOT SET - CHECK DATE/TIME"), MFilmOverlayView.BANNER_WARN, 5000);
                    } else if (jpegOnly && !(body != null && body.jpegOnlyBody())) {
                        showBanner(Lang.f("SAVED {0}", filename) + " (" + Lang.t("JPEG ONLY! SET RAW+JPG") + ")", MFilmOverlayView.BANNER_WARN, 3000);
                    } else {
                        showBanner(Lang.f("SAVED {0}", filename), MFilmOverlayView.BANNER_INFO, 1800);
                    }
                } catch (IOException e) {
                    logger.info("FAIL recordFrame: " + e);
                    clearShotPendingQuiet();
                    logger.flushAtomic();
                    showBanner(Lang.f("ROLL LOG WRITE FAILED: {0}", e.getMessage()), MFilmOverlayView.BANNER_WARN, 4000);
                } catch (RuntimeException e) {
                    logger.info("FAIL recordFrame (runtime): " + e);
                    clearShotPendingQuiet();
                    logger.flushAtomic();
                    showBanner(Lang.f("ROLL LOG ERROR: {0}", e.getMessage()), MFilmOverlayView.BANNER_WARN, 4000);
                }
                redraw();
            }
        });
    }

    // ------------------------------------------------------------ Helpers

    private void saveStateQuiet(String op) {
        if (storeState == null || storeState.provisional) return;   // never over a STATE.TXT that was not read
        try {
            rollStore.saveState(storeState);
        } catch (IOException e) {
            logger.info("WARN saveState (" + op + ") failed: " + e);
        } catch (RuntimeException e) {
            logger.info("WARN saveState (" + op + ") failed: " + e);
        }
    }

    private void clearShotPendingQuiet() {
        if (storeState == null) return;
        try {
            rollStore.clearShotPending(storeState);
        } catch (IOException e) {
            logger.info("WARN clearShotPending failed: " + e);
        } catch (RuntimeException e) {
            logger.info("WARN clearShotPending failed: " + e);
        }
    }

    private void showBanner(String text, int kind, long durationMs) {
        ui.removeCallbacks(clearBannerTask);
        uiModel.bannerText = text;
        uiModel.bannerKind = kind;
        redraw();
        ui.postDelayed(clearBannerTask, durationMs);
    }

    void refreshSystemTelemetry() {
        uiModel.batteryPct = readBatteryPercent();
        uiModel.cardFreeMb = readCardFreeMb();
        uiModel.heapText = readHeapText();
        uiModel.heapShort = readHeapShort();
        // 0.3.1: the Android clock is always 1970 on the A5000; only the camera's own year means "unset".
        uiModel.clockUnset = CameraTime.cameraClockUnset();
    }

    private int readBatteryPercent() {
        try {
            Intent b = registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
            if (b == null) return -1;
            int level = b.getIntExtra(BatteryManager.EXTRA_LEVEL, -1);
            int scale = b.getIntExtra(BatteryManager.EXTRA_SCALE, -1);
            if (level >= 0 && scale > 0) return (level * 100) / scale;
        } catch (Throwable ignored) {
        }
        return -1;
    }

    private long readCardFreeMb() {
        try {
            StatFs sf = new StatFs(Environment.getExternalStorageDirectory().getPath());
            return ((long) sf.getAvailableBlocks() * (long) sf.getBlockSize()) / (1024L * 1024L);
        } catch (Throwable ignored) {
            return -1L;
        }
    }

    private static String readHeapText() {
        Runtime rt = Runtime.getRuntime();
        long used = (rt.totalMemory() - rt.freeMemory());
        long nat = Debug.getNativeHeapAllocatedSize();
        return String.format(Locale.US, "%.1f/%.0fMB nat %.1fMB",
                used / (1024.0 * 1024.0), rt.maxMemory() / (1024.0 * 1024.0), nat / (1024.0 * 1024.0));
    }

    private static String readHeapShort() {
        Runtime rt = Runtime.getRuntime();
        long used = (rt.totalMemory() - rt.freeMemory());
        return String.format(Locale.US, "%.1f/%.0fMB", used / (1024.0 * 1024.0), rt.maxMemory() / (1024.0 * 1024.0));
    }

    private static int expIndexFor(int exp) {
        for (int i = 0; i < RollStore.EXPOSURE_CHOICES.length; i++) {
            if (RollStore.EXPOSURE_CHOICES[i] == exp) return i;
        }
        return RollStore.EXPOSURE_CHOICES.length - 1;
    }

    private void notifyAppInfo() {
        try {
            Intent intent = new Intent("com.android.server.DAConnectionManagerService.AppInfoReceive");
            intent.putExtra("package_name", getComponentName().getPackageName());
            intent.putExtra("class_name", getComponentName().getClassName());
            sendBroadcast(intent);
        } catch (Throwable ignored) {
        }
    }

    void setAutoPowerOff(boolean enable) {
        try {
            Intent intent = new Intent("com.android.server.DAConnectionManagerService.apo");
            intent.putExtra("apo_info", enable ? "APO/NORMAL" : "APO/NO");
            sendBroadcast(intent);
        } catch (Throwable ignored) {
        }
    }

    void redraw() {
        if (overlay != null) overlay.refresh();
    }
}
