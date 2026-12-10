package app.mfilm.sony.shoot;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.ImageFormat;
import android.graphics.Rect;
import android.graphics.YuvImage;
import android.hardware.Camera;
import android.os.Bundle;
import android.os.Environment;
import android.os.Handler;
import android.util.DisplayMetrics;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.SurfaceHolder;
import android.view.SurfaceView;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.sony.scalar.hardware.CameraEx;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileOutputStream;
import java.io.FileReader;
import java.io.FileWriter;
import java.io.IOException;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.LinkedList;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/**
 * M-Film shoot probe (phase 1b). 0.2.3 = round B: bursts of 12 and 20 photos, the failure
 * paths (I11) and the roll file with battery pulls (I6). Stages 1 to 4 of round A stay.
 * 0.2.4 = fixes after 0.2.3 on the A5000: 8.3 names for the roll files, bursts follow a photo
 * without ReviewInfo (half-press skips the review), restart detection, results synced to the card.
 * 0.2.5 = the roll test reads its files before it opens them for writing: the A5000 card
 * refuses a read open on a file that is open for writing (EBUSY in 0.2.4).
 * One screen: live view behind, status line, stage menu and the last report lines
 * on top. All text is English because the camera font may lack Thai glyphs.
 *
 * Keys at the menu: LEFT/RIGHT or the wheel pick a stage, CENTER runs it, trash exits.
 * During a stage: trash stops the stage and returns to the menu (stage 7: trash exits the app).
 *
 * Every camera call runs on the UI thread, like PMCADemo's CameraActivity (MIT, ma1co),
 * so camera callbacks arrive on the same thread. The stage thread waits on Events.
 * 0.2.1 on the A5000: every camera open after the first in a process failed startPreview.
 * So from 0.2.2 the camera opens once and stays open across stages; it is released in
 * onPause (exit), in stage 9 (error test) and in stage 10 (roll file test).
 *
 * Data safety: the app only writes in MFILM. It deletes only its own files there
 * (RESTORE.TXT, I11.TXT and the files in MFILM/ROLLTEST). DCIM is only read.
 */
public class ShootActivity extends Activity implements SurfaceHolder.Callback, Events.Cancel {
    static final String VERSION = "0.2.5";
    /** Stage index of the automatic check that runs at launch after an exit or battery test. */
    static final int STAGE_CHECK = 100;
    /** Above 1 means the camera kept this process alive after an earlier exit. */
    private static int launchesInThisProcess;

    static int launchesSoFar() {
        return launchesInThisProcess;
    }

    // Scan codes seen on the a5000 in probe 0.1.x (match ScalarInput in the stubs).
    static final int SC_LEFT = 105, SC_RIGHT = 106, SC_ENTER = 232;
    static final int SC_DIAL_CW = 525, SC_DIAL_CCW = 526;
    static final int SC_S1 = 516, SC_S2 = 518;
    static final int SC_DELETE = 595, SC_SK2 = 513;
    private static final long UI_CALL_TIMEOUT_MS = 20000;
    private static final int MAX_LINES = 7;

    static final String[] MENU = {
        "1 Keys UP, DOWN, MOVIE",
        "2 Live view, 10 s",
        "3 Take 1 photo, find its file name",
        "4 Creative Style test (3 photos, then restore)",
        "5 Burst: 12 photos, one press each",
        "6 Burst: 20 photos, one press each",
        "7 Exit test: leave during live view",
        "8 Exit test: leave while a photo saves",
        "9 Error test: error after the shutter",
        "10 Roll file test (battery pull, 3 rounds)",
    };

    final Handler ui = new Handler();
    final Events events = new Events();
    Report report;
    File outDir;
    /** ScalarInput constant names by value, read from the camera at start (empty off-camera). */
    final Map<Integer, String> keyNames = new TreeMap<Integer, String>();

    private TextView status;
    private TextView menuView;
    private TextView log;
    private final LinkedList<String> lines = new LinkedList<String>();
    private SurfaceView surfaceView;
    private SurfaceHolder holder;
    private boolean surfaceReady;
    /** Calls of PreviewAnalizeListener (histogram per live view frame, if the camera sends them). */
    volatile int analizeCalls;
    private int sel;
    private Thread worker;
    private boolean runningCheck;
    private volatile boolean running;
    private volatile boolean cancelled;
    private volatile boolean paused;
    /** Menu line to select after a stage ends (-1 = the next one). */
    volatile int suggestSel = -1;
    /** Stage 7 to 9: the exit marker file. Trash then exits the app and both trash and onPause note it there. */
    volatile File exitMarker;
    /** Bursts: callbacks are summed up per photo, so do not log each one. */
    volatile boolean quietCallbacks;
    /** Events whose full callback text was already written once to the report. */
    private static final java.util.Set<String> dumpedEvents = new java.util.HashSet<String>();

    // ---- UI thread only: camera state ----
    private CameraEx camEx;
    private Camera cam;
    private boolean previewing;
    private boolean shutterArmed;
    private boolean shotTaken;
    private boolean pictureCalledSinceS2;
    private String origColorMode;
    private String origEffect;
    private boolean styleDirty;
    // live view frame counter
    private int frames;
    private long firstFrameT;
    private long lastFrameT;
    private int frameLen;
    private int frameMode;
    private boolean liveSaved;
    private Camera.PreviewCallback frameCb;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        launchesInThisProcess++;

        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(Color.BLACK);
        surfaceView = new SurfaceView(this);
        holder = surfaceView.getHolder();
        holder.setType(SurfaceHolder.SURFACE_TYPE_PUSH_BUFFERS);
        holder.addCallback(this);
        root.addView(surfaceView,new FrameLayout.LayoutParams(ViewGroup.LayoutParams.FILL_PARENT,
                ViewGroup.LayoutParams.FILL_PARENT));

        LinearLayout overlay = new LinearLayout(this);
        overlay.setOrientation(LinearLayout.VERTICAL);
        status = text(Color.YELLOW, 15, 0xB0000000);
        status.setText("M-Film shoot probe " + VERSION);
        menuView = text(Color.WHITE, 12, 0xA0000000);
        log = text(Color.WHITE, 10, 0x80000000);
        log.setGravity(Gravity.BOTTOM);
        overlay.addView(status, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.FILL_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));
        overlay.addView(menuView, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.FILL_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));
        LinearLayout.LayoutParams gap = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.FILL_PARENT, 0, 1f);
        overlay.addView(new android.view.View(this), gap);
        overlay.addView(log, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.FILL_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));
        root.addView(overlay, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.FILL_PARENT,
                ViewGroup.LayoutParams.FILL_PARENT));
        setContentView(root);

        outDir = new File(Environment.getExternalStorageDirectory(), "MFILM");
        report = new Report(new Report.Listener() {
            public void onLine(final String line) {
                ui.post(new Runnable() {
                    public void run() {
                        addLine(line);
                    }
                });
            }
        });
        report.open(new File(outDir, "SHOOT.TXT"));
        report.line("======== M-Film shoot probe " + VERSION + ": app start ========");
        report.line(Stages.heapState("heap at launch (before anything else)"));
        logLaunch();
        DisplayMetrics dm = new DisplayMetrics();
        getWindowManager().getDefaultDisplay().getMetrics(dm);
        report.line("display: " + dm.widthPixels + "x" + dm.heightPixels + " density=" + dm.density);
        readKeyNames();
        if (new File(outDir, Stages.RESTORE_FILE).exists()) {
            report.line("NOTE " + Stages.RESTORE_FILE + " exists: an earlier style test did not finish."
                    + " Settings are restored when any camera stage (2, 3, 4) opens the camera.");
        }
        report.line(Stages.batteryAndCard(this));
        showMenu();
        boolean i11 = new File(outDir, Stages.I11_FILE).exists();
        boolean roll = RollTest.pullPending(outDir);
        if (i11 || roll) {
            report.line("found " + (i11 ? Stages.I11_FILE + " (exit/error test) " : "")
                    + (roll ? "ROLLTEST state 'pull' (battery test) " : "") + "-> automatic check in 2 s");
            setStatus("Checking the last test in 2 s... (trash = exit)");
            ui.postDelayed(new Runnable() {
                public void run() {
                    if (!running && !paused && !isFinishing()) startStage(STAGE_CHECK);
                }
            }, 2000);
        } else {
            setStatus("Pick a stage: LEFT/RIGHT or wheel, CENTER = run, trash = exit");
        }
    }

    private TextView text(int color, int sp, int bg) {
        TextView t = new TextView(this);
        t.setTextColor(color);
        t.setTextSize(sp);
        t.setBackgroundColor(bg);
        return t;
    }

    @Override
    protected void onResume() {
        super.onResume();
        paused = false;
        notifyAppInfo();
    }

    @Override
    protected void onPause() {
        paused = true;
        cancelled = true;
        // The stage thread may be waiting; make sure nothing is left changed or open.
        long t0 = System.currentTimeMillis();
        if (styleDirty) report.line("onPause: restoring style -> " + restoreStyle());
        boolean wasOpen = camEx != null;
        releaseCamera("onPause");
        setAutoPowerOff(true);
        report.line("onPause (app leaves the screen)");
        File m = exitMarker;
        if (m != null) {
            Stages.appendSynced(m, "onpause=ran, camera was " + (wasOpen ? "open" : "closed") + ", release took "
                    + (System.currentTimeMillis() - t0) + " ms\n");
        }
        report.line(report.sync());
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        report.line("onDestroy");
        report.close();
        super.onDestroy();
    }

    // ------------------------------------------------------------------ keys

    @Override
    public boolean onKeyDown(int keyCode, KeyEvent event) {
        int sc = event.getScanCode();
        boolean exitKey = sc == SC_DELETE || sc == SC_SK2 || keyCode == KeyEvent.KEYCODE_BACK;
        if (event.getRepeatCount() == 0) {
            String d = "keyCode=" + keyCode + " scanCode=" + sc + keyName(sc);
            report.line("key down: " + d);
            if (!exitKey) events.add("key", d, sc);
        }
        if (exitKey) return true;

        if (sc == SC_S1) {
            if (shutterArmed && cam != null && event.getRepeatCount() == 0) {
                // 0.2.0 on the A5000: autoFocus throws when live view is not running.
                if (!previewing) {
                    report.line("autoFocus skipped: live view is not running");
                    return true;
                }
                try {
                    cam.autoFocus(null);
                } catch (Throwable t) {
                    report.line("autoFocus threw " + t);
                }
            }
            return true;
        }
        if (sc == SC_S2) {
            if (event.getRepeatCount() == 0) onShutterFull();
            return true;
        }
        boolean left = sc == SC_LEFT || sc == SC_DIAL_CCW || keyCode == KeyEvent.KEYCODE_DPAD_LEFT
                || keyCode == KeyEvent.KEYCODE_DPAD_UP;
        boolean right = sc == SC_RIGHT || sc == SC_DIAL_CW || keyCode == KeyEvent.KEYCODE_DPAD_RIGHT
                || keyCode == KeyEvent.KEYCODE_DPAD_DOWN;
        boolean enter = sc == SC_ENTER || keyCode == KeyEvent.KEYCODE_DPAD_CENTER;
        if (running) {
            if (sc == SC_LEFT || keyCode == KeyEvent.KEYCODE_DPAD_LEFT) events.add("answer", "no (LEFT)", 0);
            if (sc == SC_RIGHT || keyCode == KeyEvent.KEYCODE_DPAD_RIGHT) events.add("answer", "yes (RIGHT)", 1);
            return true;
        }
        if (left) {
            sel = (sel + MENU.length - 1) % MENU.length;
            showMenu();
        } else if (right) {
            sel = (sel + 1) % MENU.length;
            showMenu();
        } else if (enter && event.getRepeatCount() == 0) {
            startStage(sel);
        }
        return true;
    }

    @Override
    public boolean onKeyUp(int keyCode, KeyEvent event) {
        int sc = event.getScanCode();
        if (sc == SC_DELETE || sc == SC_SK2 || keyCode == KeyEvent.KEYCODE_BACK) {
            File m = exitMarker;
            if (running && m != null) {
                // Stage 7 to 9: trash is the exit under test.
                Stages.appendSynced(m, "exit=trash key, app called finish()\n");
                report.line("trash: exit on purpose (exit test), finish()");
                report.line(report.sync());
                finish();
                return true;
            }
            if (running) {
                if (!cancelled) {
                    cancelled = true;
                    report.line("trash: stopping the stage");
                    setStatus("Stopping...");
                }
            } else {
                finish();
            }
            return true;
        }
        if (sc == SC_S1) {
            if (cam != null && shutterArmed && previewing) {
                try {
                    cam.cancelAutoFocus();
                } catch (Throwable t) {
                    report.line("cancelAutoFocus threw " + t);
                }
            }
            return true;
        }
        if (sc == SC_S2) {
            // Same as PMCADemo: end the capture when the shutter is let go.
            if (camEx != null && pictureCalledSinceS2) {
                pictureCalledSinceS2 = false;
                try {
                    camEx.cancelTakePicture();
                    report.line("cancelTakePicture on shutter release");
                } catch (Throwable t) {
                    report.line("cancelTakePicture threw " + t);
                }
            }
            return true;
        }
        return true;
    }

    private void onShutterFull() {
        if (!shutterArmed || cam == null) {
            report.line("shutter: not armed, ignored");
            return;
        }
        if (shotTaken) {
            report.line("shutter: one photo already taken for this prompt, ignored");
            return;
        }
        shotTaken = true;
        try {
            cam.takePicture(null, null, null);
            pictureCalledSinceS2 = true;
            events.add("s2", "takePicture called", 0);
        } catch (Throwable t) {
            events.add("s2", "takePicture threw " + t, -1);
            report.line("takePicture threw " + t);
        }
    }

    String keyName(int sc) {
        String n = keyNames.get(sc);
        return n == null ? "" : " (" + n + ")";
    }

    // ------------------------------------------------------------- stages

    private void startStage(final int idx) {
        if (running) return;
        running = true;
        cancelled = false;
        suggestSel = -1;
        runningCheck = idx == STAGE_CHECK;
        if (idx >= 0 && idx < MENU.length) sel = idx;
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        setAutoPowerOff(false);
        showMenu();
        final Stages stages = new Stages(this);
        worker = new Thread(new Runnable() {
            public void run() {
                stages.runStage(idx);
                ui.post(new Runnable() {
                    public void run() {
                        running = false;
                        exitMarker = null;
                        quietCallbacks = false;
                        getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
                        if (!paused) setAutoPowerOff(true);
                        if (suggestSel >= 0 && suggestSel < MENU.length) sel = suggestSel;
                        else if (idx + 1 < MENU.length) sel = idx + 1;
                        showMenu();
                        setStatus((idx == STAGE_CHECK ? "Check" : "Stage " + (idx + 1))
                                + " ended. CENTER = run the marked stage, trash = exit");
                    }
                });
            }
        }, "mfilm-stage");
        worker.start();
    }

    public boolean isCancelled() {
        return cancelled || paused;
    }

    /** Runs c on the UI thread and waits for it. Throws if the UI thread is stuck. */
    @SuppressWarnings("unchecked")
    <T> T onUi(final Callable<T> c) throws Exception {
        final Object[] res = new Object[1];
        final Throwable[] err = new Throwable[1];
        final CountDownLatch done = new CountDownLatch(1);
        ui.post(new Runnable() {
            public void run() {
                try {
                    res[0] = c.call();
                } catch (Throwable t) {
                    err[0] = t;
                } finally {
                    done.countDown();
                }
            }
        });
        if (!done.await(UI_CALL_TIMEOUT_MS, TimeUnit.MILLISECONDS)) {
            throw new Exception("UI thread did not answer in " + UI_CALL_TIMEOUT_MS / 1000 + " s (camera call stuck?)");
        }
        if (err[0] instanceof Exception) throw (Exception) err[0];
        if (err[0] != null) throw new Exception(err[0].toString(), err[0]);
        return (T) res[0];
    }

    // ------------------------------------------------- camera (UI thread)

    void openCamera(boolean preview) throws Exception {
        if (paused) throw new Exception("app is paused");
        if (camEx != null) {
            report.line("camera already open (kept from an earlier stage), live view running=" + previewing);
            if (preview && !previewing) startPreviewIfReady();
            return;
        }
        report.line("opening camera...");
        long t0 = System.currentTimeMillis();
        camEx = CameraEx.open(0, null);
        cam = camEx.getNormalCamera();
        report.line("camera open: " + (System.currentTimeMillis() - t0) + " ms");
        try {
            camEx.setShutterListener(new CameraEx.ShutterListener() {
                public void onShutter(int st, CameraEx c) {
                    events.add("shutter", "status=" + st + (st == 0 ? " (OK)" : st == 1 ? " (CANCELED)" : st == 2 ? " (ERROR)" : ""), st);
                    report.line("onShutter status=" + st);
                }
            });
        } catch (Throwable t) {
            report.line("setShutterListener threw " + t);
        }
        // 0.2.0 on the A5000: a class implementing our stub listener interface failed to load
        // (NoClassDefFoundError), so the real interface differs from the stub. Find the real
        // parameter type at run time and answer it with a Proxy that logs every call.
        dumpCameraExApi();
        setStoreListenerByReflection();
        try {
            camEx.setErrorCallback(new CameraEx.ErrorCallback() {
                public void onError(int e, CameraEx c) {
                    events.add("camerror", "error=" + e, e);
                    report.line("CAMERA ERROR CALLBACK error=" + e);
                }
            });
        } catch (Throwable t) {
            report.line("setErrorCallback threw " + t);
        }
        // 0.2.2: callbacks found in CAMERAEX.TXT. Each one only logs; none changes a setting.
        setListener(camEx, "setPreviewStartListener", "previewstart");
        setListener(camEx, "setPreviewAnalizeListener", null);
        setReviewControl();
        report.line("settings at open: " + colorState());
        applyPendingRestore();
        if (preview) startPreviewIfReady();
    }

    /** color-space, quality, Creative Style and Picture Effect as the camera reports them now. */
    String colorState() {
        if (cam == null) return "camera closed";
        try {
            Camera.Parameters p = cam.getParameters();
            return "color-space=" + p.get("color-space") + " storage-fmt=" + p.get("storage-fmt")
                    + " color-mode=" + p.get("color-mode") + " picture-effect=" + p.get("picture-effect");
        } catch (Throwable t) {
            return "settings not readable: " + t;
        }
    }

    boolean isPreviewing() {
        return previewing;
    }

    /** Tries startPreview again on the open camera (after a photo, or after a failed start). */
    void restartPreview() {
        if (cam == null) return;
        previewing = false;
        startPreviewIfReady();
    }

    /** Hides and shows the live view surface so Android makes a new one (0.2.2 reopen variant B). */
    void recreateSurface(boolean show) {
        surfaceView.setVisibility(show ? android.view.View.VISIBLE : android.view.View.GONE);
    }

    /**
     * Sets a Sony listener whose interface is only known on the camera: finds setterName on target,
     * answers its one interface parameter with a Proxy that logs every call. event == null counts
     * calls in analizeCalls instead of logging (for callbacks that may come with every frame).
     */
    private void setListener(Object target, String setterName, final String event) {
        try {
            java.lang.reflect.Method setter = null;
            for (java.lang.reflect.Method m : target.getClass().getMethods()) {
                if (m.getName().equals(setterName) && m.getParameterTypes().length == 1) {
                    setter = m;
                    break;
                }
            }
            if (setter == null) {
                report.line(setterName + ": not found on this camera");
                return;
            }
            Class<?> type = setter.getParameterTypes()[0];
            if (!type.isInterface()) {
                report.line(setterName + ": takes a class, not an interface; not set");
                return;
            }
            final String tag = type.getSimpleName();
            Object proxy = java.lang.reflect.Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[] {type},
                    new java.lang.reflect.InvocationHandler() {
                        public Object invoke(Object self, java.lang.reflect.Method m, Object[] args) {
                            String n = m.getName();
                            if (m.getDeclaringClass() == Object.class) {
                                if (n.equals("hashCode")) return System.identityHashCode(self);
                                if (n.equals("equals")) return args != null && args.length == 1 && args[0] == self;
                                if (n.equals("toString")) return "MFilm" + tag;
                                return null;
                            }
                            if (event == null) {
                                if (analizeCalls++ == 0) report.line(tag + "." + n + " first call: " + describeArgs(args));
                                return null;
                            }
                            // 0.2.3: full text only the first time; ReviewInfo.photo.fileNo/dirNo name the files.
                            boolean first = dumpedEvents.add(event);
                            if ("reviewinfo".equals(event)) {
                                int[] nums = photoNumbers(args);
                                String d = "dir=" + nums[1] + " file=" + nums[0];
                                events.add(event, d, nums[0]);
                                if (first) report.line("callback " + tag + "." + n + "(" + describeArgs(args) + ")");
                                else if (!quietCallbacks) report.line("callback reviewinfo " + d);
                                return null;
                            }
                            String d = tag + "." + n + (first ? "(" + describeArgs(args) + ")" : "");
                            events.add(event, d, 0);
                            if (first || !quietCallbacks) report.line("callback " + d);
                            return null;
                        }
                    });
            setter.invoke(target, proxy);
            report.line(setterName + ": set");
        } catch (Throwable t) {
            report.line(setterName + " failed: " + t);
        }
    }

    /** AutoPictureReviewControl carries the after-shot callbacks (ReviewInfo.photo may name the file). */
    private void setReviewControl() {
        try {
            java.lang.reflect.Method setter = null;
            for (java.lang.reflect.Method m : camEx.getClass().getMethods()) {
                if (m.getName().equals("setAutoPictureReviewControl") && m.getParameterTypes().length == 1) {
                    setter = m;
                    break;
                }
            }
            if (setter == null) {
                report.line("setAutoPictureReviewControl: not found on this camera");
                return;
            }
            Object ctl = setter.getParameterTypes()[0].getConstructor().newInstance();
            setListener(ctl, "setPictureReviewStartListener", "reviewstart");
            setListener(ctl, "setPictureReviewInfoListener", "reviewinfo");
            setter.invoke(camEx, ctl);
            String time = "?";
            try {
                time = String.valueOf(ctl.getClass().getMethod("getPictureReviewTime").invoke(ctl))
                        + " type=" + ctl.getClass().getMethod("getReviewType").invoke(ctl);
            } catch (Throwable ignored) {
                // only for the report
            }
            report.line("setAutoPictureReviewControl: set (review time " + time + ", not changed)");
        } catch (Throwable t) {
            report.line("setAutoPictureReviewControl failed: " + t);
        }
    }

    /** {fileNo, dirNo} from ReviewInfo.photo (TakenPhotoInfo), -1 when not readable. */
    private static int[] photoNumbers(Object[] args) {
        int[] out = {-1, -1};
        if (args == null) return out;
        for (Object a : args) {
            if (a == null || a instanceof CameraEx) continue;
            Object photo = fieldOf(a, "photo");
            if (photo == null) continue;
            Object f = fieldOf(photo, "fileNo");
            Object d = fieldOf(photo, "dirNo");
            if (f instanceof Number) out[0] = ((Number) f).intValue();
            if (d instanceof Number) out[1] = ((Number) d).intValue();
            return out;
        }
        return out;
    }

    /** Instance field by name (private too, also in super classes), or null. */
    static Object fieldOf(Object o, String name) {
        for (Class<?> k = o.getClass(); k != null && k != Object.class; k = k.getSuperclass()) {
            try {
                Field f = k.getDeclaredField(name);
                f.setAccessible(true);
                return f.get(o);
            } catch (NoSuchFieldException e) {
                // try the super class
            } catch (Throwable t) {
                return null;
            }
        }
        return null;
    }

    private static String describeArgs(Object[] args) {
        if (args == null) return "";
        StringBuilder d = new StringBuilder();
        for (int i = 0; i < args.length; i++) {
            if (i > 0) d.append(", ");
            Object a = args[i];
            if (a instanceof CameraEx) d.append("CameraEx");
            else d.append(Stages.dumpDeep(a, 2));
        }
        return d.length() > 1500 ? d.substring(0, 1500) + "..." : d.toString();
    }

    private void startPreviewIfReady() {
        if (cam == null || previewing) return;
        if (!surfaceReady) {
            report.line("live view: surface not ready yet, will start when it is");
            return;
        }
        try {
            long t0 = System.currentTimeMillis();
            cam.setPreviewDisplay(holder);
            cam.startPreview();
            previewing = true;
            report.line("startPreview: " + (System.currentTimeMillis() - t0) + " ms");
        } catch (Throwable t) {
            report.line("startPreview failed: " + t);
        }
    }

    private static boolean apiDumped;

    /** Writes the CameraEx classes, methods and fields found on the camera to MFILM/CAMERAEX.TXT (once per process). */
    private void dumpCameraExApi() {
        if (apiDumped) return;
        apiDumped = true;
        FileWriter w = null;
        try {
            w = new FileWriter(new File(outDir, "CAMERAEX.TXT"));
            dumpClass(w, CameraEx.class);
            for (Class<?> c : CameraEx.class.getDeclaredClasses()) {
                dumpClass(w, c);
                for (Class<?> cc : c.getDeclaredClasses()) dumpClass(w, cc);
            }
            report.line("CameraEx API written to MFILM/CAMERAEX.TXT");
        } catch (Throwable t) {
            report.line("CameraEx API dump failed: " + t);
        } finally {
            if (w != null) {
                try {
                    w.close();
                } catch (IOException ignored) {
                }
            }
        }
    }

    private static void dumpClass(FileWriter w, Class<?> c) throws IOException {
        StringBuilder sb = new StringBuilder();
        sb.append("\n== ").append(Modifier.toString(c.getModifiers())).append(c.isInterface() ? " interface " : " class ")
                .append(c.getName());
        if (c.getSuperclass() != null) sb.append(" extends ").append(c.getSuperclass().getName());
        for (Class<?> i : c.getInterfaces()) sb.append(" implements ").append(i.getName());
        sb.append('\n');
        try {
            for (java.lang.reflect.Method m : c.getDeclaredMethods()) sb.append("  m ").append(m.toString()).append('\n');
        } catch (Throwable t) {
            sb.append("  methods: ").append(t).append('\n');
        }
        try {
            for (Field f : c.getDeclaredFields()) sb.append("  f ").append(f.toString()).append('\n');
        } catch (Throwable t) {
            sb.append("  fields: ").append(t).append('\n');
        }
        w.write(sb.toString());
    }

    private void setStoreListenerByReflection() {
        try {
            java.lang.reflect.Method setter = null;
            for (java.lang.reflect.Method m : camEx.getClass().getMethods()) {
                if (m.getName().equals("setStoreImageCompleteListener") && m.getParameterTypes().length == 1) {
                    setter = m;
                    break;
                }
            }
            if (setter == null) {
                report.line("setStoreImageCompleteListener: not found on this camera");
                return;
            }
            Class<?> type = setter.getParameterTypes()[0];
            report.line("setStoreImageCompleteListener takes " + type.getName() + (type.isInterface() ? " (interface)" : " (class)"));
            for (java.lang.reflect.Method m : type.getMethods()) {
                if (m.getDeclaringClass() != Object.class) report.line("  listener method: " + m.toString());
            }
            if (!type.isInterface()) {
                report.line("store listener not set: the type is a class, a Proxy needs an interface");
                return;
            }
            Object proxy = java.lang.reflect.Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[] {type},
                    new java.lang.reflect.InvocationHandler() {
                        public Object invoke(Object self, java.lang.reflect.Method m, Object[] args) {
                            String n = m.getName();
                            if (m.getDeclaringClass() == Object.class) {
                                if (n.equals("hashCode")) return System.identityHashCode(self);
                                if (n.equals("equals")) return args != null && args.length == 1 && args[0] == self;
                                if (n.equals("toString")) return "MFilmStoreListener";
                                return null;
                            }
                            int status = 0;
                            StringBuilder d = new StringBuilder(n).append('(');
                            if (args != null) {
                                for (int i = 0; i < args.length; i++) {
                                    Object a = args[i];
                                    if (i > 0) d.append(", ");
                                    if (a == null || a instanceof Number || a instanceof String || a instanceof Boolean) {
                                        d.append(a);
                                        if (a instanceof Integer && i == 0) status = (Integer) a;
                                    } else if (a instanceof CameraEx) {
                                        d.append("CameraEx");
                                    } else {
                                        d.append(Stages.dumpFields(a));
                                    }
                                }
                            }
                            d.append(')');
                            events.add("stored", d.toString(), status);
                            report.line("store listener called: " + d);
                            return null;
                        }
                    });
            setter.invoke(camEx, proxy);
            report.line("store listener set (Proxy)");
        } catch (Throwable t) {
            report.line("store listener by reflection failed: " + t);
        }
    }

    void releaseCamera(String why) {
        shutterArmed = false;
        if (camEx == null) return;
        if (styleDirty) report.line("release: restoring style first -> " + restoreStyle());
        if (frameCb != null) stopFrames();
        report.line("releasing camera (" + why + ")...");
        long t0 = System.currentTimeMillis();
        // 0.2.0 released without stopping live view first; the next startPreview then failed.
        // Stop it and detach the screen surface before release.
        if (cam != null) {
            try {
                if (previewing) cam.stopPreview();
                cam.setPreviewDisplay(null);
            } catch (Throwable t) {
                report.line("stopPreview/detach before release threw " + t);
            }
        }
        try {
            camEx.release();
            report.line("camera released: " + (System.currentTimeMillis() - t0) + " ms");
        } catch (Throwable t) {
            report.line("camera release threw " + t);
        }
        camEx = null;
        cam = null;
        previewing = false;
    }

    void requireCamera() throws Exception {
        if (cam == null || camEx == null) throw new Exception("camera is closed");
    }

    Camera camera() {
        return cam;
    }

    CameraEx cameraEx() {
        return camEx;
    }

    void armShutter(boolean on) {
        shutterArmed = on && cam != null;
        shotTaken = false;
    }

    // ---- live view frames ----

    static final int FRAMES_BUFFERS = 0;
    static final int FRAMES_PLAIN = 1;
    static final int FRAMES_ONESHOT = 2;
    static final String[] FRAME_MODES = {"2 buffers", "plain callback", "one-shot"};

    /** Starts counting preview frames. Returns a description, or null when the mode cannot run. */
    String startFrames(final int mode) throws Exception {
        requireCamera();
        Camera.Parameters p = cam.getParameters();
        final Camera.Size s = p.getPreviewSize();
        final int fmt = p.getPreviewFormat();
        int bpp = ImageFormat.getBitsPerPixel(fmt);
        // 0.2.0 on the A5000: getPreviewSize() returned null, so buffers of a known size are not possible.
        if (mode == FRAMES_BUFFERS && s == null) return null;
        final int w = s == null ? 0 : s.width;
        final int h = s == null ? 0 : s.height;
        int size = s == null ? 0 : bpp > 0 ? w * h * bpp / 8 : w * h * 2;
        frames = 0;
        firstFrameT = 0;
        lastFrameT = 0;
        frameLen = 0;
        frameMode = mode;
        frameCb = new Camera.PreviewCallback() {
            public void onPreviewFrame(byte[] data, Camera c) {
                long now = android.os.SystemClock.uptimeMillis();
                if (frames == 0) firstFrameT = now;
                lastFrameT = now;
                frames++;
                frameLen = data == null ? -1 : data.length;
                if (!liveSaved && frames == 10 && data != null) {
                    liveSaved = true;
                    saveLiveFrame(data, w, h, fmt);
                }
                if (frameCb != this) return;
                if (frameMode == FRAMES_BUFFERS) {
                    if (data != null) c.addCallbackBuffer(data);
                } else if (frameMode == FRAMES_ONESHOT && frames < 20) {
                    c.setOneShotPreviewCallback(this);
                }
            }
        };
        if (mode == FRAMES_BUFFERS) {
            cam.addCallbackBuffer(new byte[size]);
            cam.addCallbackBuffer(new byte[size]);
            cam.setPreviewCallbackWithBuffer(frameCb);
        } else if (mode == FRAMES_PLAIN) {
            cam.setPreviewCallback(frameCb);
        } else {
            cam.setOneShotPreviewCallback(frameCb);
        }
        return FRAME_MODES[mode] + ": size " + (s == null ? "unknown (null)" : w + "x" + h) + " format=" + fmt
                + " (" + formatName(fmt) + ") bitsPerPixel=" + bpp + (size > 0 ? " buffer=" + size + " bytes" : "");
    }

    /** Stops counting. Returns {frames, firstFrameT, lastFrameT, frameLen}. */
    long[] stopFrames() {
        if (cam != null) {
            try {
                if (frameMode == FRAMES_BUFFERS) cam.setPreviewCallbackWithBuffer(null);
                else if (frameMode == FRAMES_PLAIN) cam.setPreviewCallback(null);
                else cam.setOneShotPreviewCallback(null);
            } catch (Throwable t) {
                report.line("clearing preview callback threw " + t);
            }
        }
        frameCb = null;
        return new long[] {frames, firstFrameT, lastFrameT, frameLen};
    }

    private void saveLiveFrame(byte[] data, int w, int h, int fmt) {
        // Mean of sampled bytes of the first quarter (the Y plane for YUV data) says if the frame is black.
        long sum = 0;
        int n = 0;
        int lim = w * h > 0 ? Math.min(data.length, w * h) : data.length / 4;
        for (int i = 0; i < lim; i += 64) {
            sum += data[i] & 0xff;
            n++;
        }
        report.line("live frame 10: " + data.length + " bytes, mean of sampled bytes " + (n == 0 ? 0 : sum / n));
        // Keep the raw bytes too: with the size or format unknown, they can still be decoded on a computer.
        FileOutputStream raw = null;
        try {
            raw = new FileOutputStream(new File(outDir, "LIVE.YUV"));
            raw.write(data);
            report.line("live frame raw bytes saved to MFILM/LIVE.YUV");
        } catch (Throwable t) {
            report.line("saving raw live frame failed: " + t);
        } finally {
            if (raw != null) {
                try {
                    raw.close();
                } catch (IOException ignored) {
                    // nothing to do
                }
            }
        }
        if (w * h == 0) {
            report.line("LIVE.JPG not made: preview size unknown");
            return;
        }
        if (fmt != ImageFormat.NV21 && fmt != ImageFormat.YUY2) {
            report.line("LIVE.JPG not made: format " + formatName(fmt) + " is not NV21/YUY2");
            return;
        }
        FileOutputStream fos = null;
        try {
            File f = new File(outDir, "LIVE.JPG");
            fos = new FileOutputStream(f);
            new YuvImage(data, fmt, w, h, null).compressToJpeg(new Rect(0, 0, w, h), 85, fos);
            report.line("live frame saved to MFILM/LIVE.JPG");
        } catch (Throwable t) {
            report.line("saving live frame failed: " + t);
        } finally {
            if (fos != null) {
                try {
                    fos.close();
                } catch (IOException ignored) {
                    // nothing to do
                }
            }
        }
    }

    static String formatName(int fmt) {
        switch (fmt) {
            case ImageFormat.NV21: return "NV21";
            case ImageFormat.YUY2: return "YUY2";
            case ImageFormat.NV16: return "NV16";
            case ImageFormat.RGB_565: return "RGB_565";
            case ImageFormat.JPEG: return "JPEG";
            case ImageFormat.YV12: return "YV12";
            default: return "unknown";
        }
    }

    // ---- Creative Style / Picture Effect ----

    /** {colorMode, pictureEffect, storageFormat, driveMode, supportedColorModes, supportedEffects, c/s/s}. */
    String[] readStyle() throws Exception {
        requireCamera();
        CameraEx.ParametersModifier m = camEx.createParametersModifier(cam.getParameters());
        String[] out = new String[7];
        out[0] = safe(new Callable<Object>() { public Object call() throws Exception { return mod().getColorMode(); } });
        out[1] = safe(new Callable<Object>() { public Object call() throws Exception { return mod().getPictureEffect(); } });
        out[2] = safe(new Callable<Object>() { public Object call() throws Exception { return mod().getPictureStorageFormat(); } });
        out[3] = safe(new Callable<Object>() { public Object call() throws Exception { return mod().getDriveMode(); } });
        out[4] = safe(new Callable<Object>() { public Object call() throws Exception { return mod().getSupportedColorModes(); } });
        out[5] = safe(new Callable<Object>() { public Object call() throws Exception { return mod().getSupportedPictureEffects(); } });
        out[6] = "contrast=" + safe(new Callable<Object>() { public Object call() throws Exception { return mod().getContrast(); } })
                + " saturation=" + safe(new Callable<Object>() { public Object call() throws Exception { return mod().getSaturation(); } })
                + " sharpness=" + safe(new Callable<Object>() { public Object call() throws Exception { return mod().getSharpness(); } });
        if (m == null) report.line("createParametersModifier returned null");
        return out;
    }

    private CameraEx.ParametersModifier mod() {
        return camEx.createParametersModifier(cam.getParameters());
    }

    private static String safe(Callable<Object> c) {
        try {
            Object o = c.call();
            return String.valueOf(o);
        } catch (Throwable t) {
            return "ERR(" + t + ")";
        }
    }

    /** Remembers the original style (in memory and in MFILM/RESTORE.TXT) before any change. */
    void rememberStyle(String colorMode, String effect) {
        origColorMode = colorMode;
        origEffect = effect;
        styleDirty = true;
        FileWriter w = null;
        try {
            w = new FileWriter(new File(outDir, Stages.RESTORE_FILE));
            w.write("colorMode=" + colorMode + "\npictureEffect=" + effect + "\n");
        } catch (IOException e) {
            report.line("WARN cannot write " + Stages.RESTORE_FILE + ": " + e);
        } finally {
            if (w != null) {
                try {
                    w.close();
                } catch (IOException ignored) {
                    // nothing to do
                }
            }
        }
    }

    /** Sets colour mode and/or picture effect (null = leave). Returns what the camera reads back. */
    String applyStyle(String colorMode, String effect) throws Exception {
        requireCamera();
        Camera.Parameters p = cam.getParameters();
        CameraEx.ParametersModifier m = camEx.createParametersModifier(p);
        if (colorMode != null) m.setColorMode(colorMode);
        if (effect != null) m.setPictureEffect(effect);
        cam.setParameters(p);
        report.line("after setParameters: " + colorState());
        CameraEx.ParametersModifier back = mod();
        return "colorMode=" + back.getColorMode() + " pictureEffect=" + back.getPictureEffect();
    }

    /** Puts the original style back. Returns a one-line result for the report. */
    String restoreStyle() {
        if (!styleDirty) return "nothing to restore";
        if (cam == null) return "FAILED camera is closed (RESTORE.TXT kept)";
        String want = "colorMode=" + origColorMode + " pictureEffect=" + origEffect;
        try {
            String got = applyStyle(origColorMode, origEffect);
            if (got.equals(want)) {
                styleDirty = false;
                new File(outDir, Stages.RESTORE_FILE).delete();
                return "OK " + got;
            }
            return "FAILED wanted " + want + " got " + got + " (RESTORE.TXT kept)";
        } catch (Throwable t) {
            return "FAILED " + t + " (RESTORE.TXT kept)";
        }
    }

    private void applyPendingRestore() {
        File f = new File(outDir, Stages.RESTORE_FILE);
        if (!f.exists() || styleDirty) return;
        String cm = null;
        String fx = null;
        BufferedReader r = null;
        try {
            r = new BufferedReader(new FileReader(f));
            String l;
            while ((l = r.readLine()) != null) {
                if (l.startsWith("colorMode=")) cm = l.substring(10);
                if (l.startsWith("pictureEffect=")) fx = l.substring(14);
            }
        } catch (IOException e) {
            report.line("cannot read " + Stages.RESTORE_FILE + ": " + e);
        } finally {
            if (r != null) {
                try {
                    r.close();
                } catch (IOException ignored) {
                    // nothing to do
                }
            }
        }
        if (cm == null || fx == null || cm.startsWith("ERR") || fx.startsWith("ERR")) {
            report.line(Stages.RESTORE_FILE + " has no usable values; restore by hand from your menu photo");
            return;
        }
        origColorMode = cm;
        origEffect = fx;
        styleDirty = true;
        report.line("found " + Stages.RESTORE_FILE + " from an unfinished style test: restore -> " + restoreStyle());
    }

    // ------------------------------------------------------------ helpers

    private void readKeyNames() {
        try {
            Class<?> c = Class.forName("com.sony.scalar.sysutil.ScalarInput");
            for (Field f : c.getFields()) {
                if (Modifier.isStatic(f.getModifiers()) && f.getType() == int.class
                        && f.getName().startsWith("ISV_")) {
                    int v = f.getInt(null);
                    String old = keyNames.get(v);
                    keyNames.put(v, old == null ? f.getName() : old + "/" + f.getName());
                }
            }
            report.line("ScalarInput: " + keyNames.size() + " key codes read from the camera");
        } catch (Throwable t) {
            report.line("ScalarInput not available: " + t);
        }
    }

    private void logLaunch() {
        File f = new File(outDir, "LAUNCH.TXT");
        int pid = android.os.Process.myPid();
        String prev = null;
        BufferedReader r = null;
        try {
            if (f.exists()) {
                r = new BufferedReader(new FileReader(f));
                prev = r.readLine();
            }
        } catch (IOException ignored) {
            // first launch or unreadable: nothing to compare
        } finally {
            if (r != null) {
                try {
                    r.close();
                } catch (IOException ignored) {
                    // nothing to do
                }
            }
        }
        long up = android.os.SystemClock.elapsedRealtime();
        long prevUp = -1;
        if (prev != null && prev.contains(" up=")) {
            try {
                prevUp = Long.parseLong(prev.substring(prev.indexOf(" up=") + 4).trim());
            } catch (NumberFormatException ignored) {
                // older line without uptime
            }
        }
        // 0.2.3 said "SAME process" when only the pid matched: after a restart the camera hands out
        // the same pid again. The launch counter is what tells one process from another.
        String same = launchesInThisProcess > 1 ? " -> SAME process (it stayed alive after the last exit)"
                : prevUp > up ? " -> camera RESTARTED since the last launch (uptime " + prevUp / 1000 + " s -> " + up / 1000 + " s)"
                : "";
        report.line("process: pid=" + pid + ", launches in this process=" + launchesInThisProcess
                + ", uptime " + up / 1000 + " s, previous launch: " + (prev == null ? "none recorded" : prev) + same);
        FileWriter w = null;
        try {
            w = new FileWriter(f);
            w.write("pid=" + pid + " at " + new java.util.Date() + " up=" + up + "\n");
        } catch (IOException ignored) {
            // the report already has the pid
        } finally {
            if (w != null) {
                try {
                    w.close();
                } catch (IOException ignored) {
                    // nothing to do
                }
            }
        }
    }

    void setStatus(final String s) {
        ui.post(new Runnable() {
            public void run() {
                status.setText(s);
            }
        });
    }

    private void showMenu() {
        StringBuilder sb = new StringBuilder();
        if (running) {
            // While a stage runs, show only its line so the report lines have room.
            sb.append(" * ").append(runningCheck ? "Automatic check after the last test" : MENU[sel]);
            menuView.setText(sb.toString());
            return;
        }
        for (int i = 0; i < MENU.length; i++) {
            sb.append(i == sel ? " > " : "   ").append(MENU[i]).append('\n');
        }
        menuView.setText(sb.toString());
    }

    private void addLine(String line) {
        lines.add(line);
        while (lines.size() > MAX_LINES) lines.removeFirst();
        StringBuilder sb = new StringBuilder();
        for (String l : lines) sb.append(l).append('\n');
        log.setText(sb.toString());
    }

    public void surfaceCreated(SurfaceHolder h) {
        surfaceReady = true;
        report.line("live view surface created");
        if (cam != null && !previewing) startPreviewIfReady();
    }

    public void surfaceChanged(SurfaceHolder h, int format, int width, int height) {
        // nothing to do
    }

    public void surfaceDestroyed(SurfaceHolder h) {
        surfaceReady = false;
        report.line("live view surface destroyed");
        if (cam != null && previewing) {
            try {
                cam.stopPreview();
            } catch (Throwable t) {
                report.line("stopPreview on surface loss threw " + t);
            }
            previewing = false;
        }
    }

    /** Tells the camera which app is in front (needed for keys and exit on Sony bodies). */
    private void notifyAppInfo() {
        Intent intent = new Intent("com.android.server.DAConnectionManagerService.AppInfoReceive");
        intent.putExtra("package_name", getComponentName().getPackageName());
        intent.putExtra("class_name", getComponentName().getClassName());
        sendBroadcast(intent);
    }

    /**
     * Stage 9, optional part: the app crashes on purpose (an uncaught exception on the UI thread),
     * so the camera is never released by the app. Auto power off is set back to normal first.
     */
    void crashSoon(long ms) {
        setAutoPowerOff(true);
        ui.postDelayed(new Runnable() {
            public void run() {
                throw new RuntimeException("M-Film probe: deliberate crash for test I11-c2 (not a bug)");
            }
        }, ms);
    }

    /** Stops the camera from powering off while a stage runs. */
    private void setAutoPowerOff(boolean enable) {
        Intent intent = new Intent("com.android.server.DAConnectionManagerService.apo");
        intent.putExtra("apo_info", enable ? "APO/NORMAL" : "APO/NO");
        sendBroadcast(intent);
    }
}
