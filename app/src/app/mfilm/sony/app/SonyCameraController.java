package app.mfilm.sony.app;

import android.hardware.Camera;
import android.os.Handler;
import android.os.Looper;
import android.view.SurfaceHolder;
import android.view.SurfaceView;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewParent;

import com.sony.scalar.hardware.CameraEx;

import java.lang.reflect.Field;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.Locale;

import app.mfilm.sony.roll.AppLogger;
import app.mfilm.sony.roll.CameraTime;
import app.mfilm.sony.roll.DcimScanner;
import app.mfilm.sony.roll.ExposureModel;

/**
 * Encapsulates Sony CameraEx lifecycle and callbacks verified on A5000 firmware 1.10 (probes 0.2.1-0.2.5).
 *
 * Key hardware rules enforced here:
 * 1. All Camera/CameraEx calls happen on the UI thread (same as PMCADemo / probe 0.2.x).
 * 2. Open once and keep open while the app runs; releasing and reopening on the same SurfaceView
 *    fails startPreview on A5000 (0.2.2 case A), so reopen replaces the SurfaceView with a fresh one (0.2.2 case B).
 * 3. Uses reflection Proxy for Sony-private review/preview listeners (no broken compile-time interfaces),
 *    and clears all listeners prior to CameraEx.release().
 * 4. Colour settings stay read-only (logged on close if they ever changed). From 0.3.1 the app
 *    changes exposure: scene-mode (P/A/S/M), iso-sensitivity, exposure-compensation, and shutter/aperture
 *    via CameraEx increment/decrement. The camera's own scene-mode/ISO/EV are snapshotted at open and
 *    written back in release(), so the camera is left exactly as the user had it. Two shooting settings are
 *    also held while M-Film has the camera and put back in release(): drive mode (single, #285 / Sony #11)
 *    and storage format (RAW only becomes RAW+JPG, Sony #15 / #11; see forceRawJpeg).
 * 5. Falls back cleanly to demo/no-camera mode on non-Sony devices (e.g. Android emulator).
 *
 * Every Sony-private exposure API is reached by reflection (the compile stub only has open/release/
 * shutter/error). Method/field names come from the A5000 CAMERAEX.TXT probe; dial direction and the
 * aperture unit (assumed F x 100) are NOT yet verified on the camera.
 */
final class SonyCameraController implements SurfaceHolder.Callback {
    interface Listener {
        void onCameraReady(boolean demoMode, String storageFmt);
        void onCameraError(String message);
        void onShutterEvent(int status);
        /** recTime = camera clock "yyyy-MM-dd HH:mm:ss" from TakenPhotoInfo.rec*, or null if invalid/absent. */
        void onReviewInfo(int dirNo, int fileNo, String fstop, String recTime);
        void onPreviewRestarted();
        /** Mode/SS/F/ISO/EV changed (always delivered on the UI thread). */
        void onExposureChanged();
        /** Live view is magnified, or no longer is (UI thread); see {@link #getMagFactor}. */
        void onMagnifyChanged();
        /** The pop-up flash went up or down, or started/finished charging (UI thread). */
        void onFlashChanged();
        /** The camera says it is in focus, or no longer is (UI thread); see {@link #isFocusLocked}. */
        void onFocusChanged();
    }

    /** Flip to -1 if the camera test shows the dial turns SS/F the wrong way. */
    static final int SS_DIAL_SIGN = 1;
    static final int F_DIAL_SIGN = 1;

    private final Handler ui = new Handler(Looper.getMainLooper());

    // Exposure snapshot taken at open (restored on release).
    private String snapScene;
    // the camera's flash mode at open (put back at release), what it offers, and what it is set to now
    private String snapFlash;
    private String flashValues;
    private String flashNow;

    // ------------------------------------------------------------------ pop-up flash watch (0.1.9)
    /** Flash charge states as CameraEx.FlashChargingStateListener numbers them (read from the firmware). */
    static final int CHARGE_UNKNOWN = -99;
    private int chargeIng = CHARGE_UNKNOWN;
    private int chargeDone = CHARGE_UNKNOWN;
    private int chargeError = CHARGE_UNKNOWN;
    /** Last charge state from the listener, or CHARGE_UNKNOWN before the first call since the camera opened. */
    private int flashCharge = CHARGE_UNKNOWN;
    /**
     * Whether the pop-up flash is up, as far as the camera lets the app tell (null until the first sign).
     * Kept across a close and reopen of the camera (the darkroom): the flash itself has not moved.
     */
    private Boolean flashUp;
    /** Counts the times the flash came up or started charging; the viewfinder blinks its mark on a change. */
    private int flashPops;
    private Method flashStatusM;
    private int flashLogs;
    private int flashDiags;
    /** uptimeMillis of the last half-press that started the autofocus, and of the camera's last "the flash will fire". */
    private long halfAt;
    private boolean halfActive;
    private long emitAt;
    /** uptimeMillis of the last takePicture(): the camera is left alone (no parameter reads) while it saves. */
    private long shotAt;
    static final long SHOT_QUIET_MS = 6000;
    /** The camera's parameters as they were when it opened, to log what a flash event changed. */
    private String openParams;
    /**
     * CameraEx.EquipmentCallback's numbers, read from the firmware (EQ_UNKNOWN where missing). Its internal-flash
     * device going available / unavailable is the camera's own word for the pop-up flash coming up / going down.
     */
    static final int EQ_UNKNOWN = -99;
    private int eqInternalFlash = EQ_UNKNOWN;
    private int eqExternalFlash = EQ_UNKNOWN;
    private int eqLens = EQ_UNKNOWN;
    private int eqAvailable = EQ_UNKNOWN;
    private int eqUnavailable = EQ_UNKNOWN;
    private int eqChanged = EQ_UNKNOWN;
    /** SettingChangedListener types that have to do with the flash (logged whenever they come). */
    private int stFlashMode = EQ_UNKNOWN;
    private int stFlashType = EQ_UNKNOWN;
    private int stRedEye = EQ_UNKNOWN;
    private int settingLogs;
    private int shotDiags;
    static final int FLASH_LOG_MAX = 60;
    static final int FLASH_DIAG_MAX = 10;
    /** A half-press held this long with the flash set to fire and no "will fire" from the camera: it is down. */
    static final long HALF_NO_FLASH_MS = 1500;
    private String snapIso;
    private String snapEv;

    // Current exposure as last read/reported.
    private int expMode = ExposureModel.MODE_UNKNOWN;
    private int expIso = -1;
    private int expEv = 0;
    private int evMin = -9;
    private int evMax = 9;
    private int ssNum = 0;
    private int ssDen = 0;
    private int apertureX100 = 0;
    private int[] isoValues = ExposureModel.DEFAULT_ISO_VALUES;

    private SurfaceView surfaceView;
    private final AppLogger log;
    private final Listener listener;

    private SurfaceHolder holder;
    private boolean surfaceReady;
    private boolean hadPriorOpenInProcess;

    private CameraEx camEx;
    private Camera cam;
    private Object reviewControl;
    private boolean previewing;
    private boolean demoMode;
    private boolean pictureCalledSinceS2;
    private String storageFmt = "rawjpeg";
    private String driveMode;
    /** The camera's own drive mode while M-Film holds it at single; null when nothing to put back. */
    private String driveRestore;
    /** The camera's own storage format ("raw") while M-Film holds it at rawjpeg; null when nothing to put back. */
    private String storageRestore;
    /** The camera's own self-timer (seconds) while M-Film holds it at 0; -1 when nothing to put back. */
    private int selfTimerRestore = -1;
    private String initialColorState;

    SonyCameraController(SurfaceView surfaceView, AppLogger log, Listener listener) {
        this.surfaceView = surfaceView;
        this.log = log;
        this.listener = listener;
        this.holder = surfaceView.getHolder();
        this.holder.addCallback(this);
        this.holder.setType(SurfaceHolder.SURFACE_TYPE_PUSH_BUFFERS);
    }

    boolean isOpen() {
        return camEx != null || demoMode;
    }

    boolean isDemoMode() {
        return demoMode;
    }

    boolean isPreviewing() {
        return previewing;
    }

    String getStorageFormat() {
        if (cam != null) {
            try {
                Camera.Parameters p = cam.getParameters();
                String v = p.get("storage-fmt");
                if (v != null && v.length() > 0) storageFmt = v;
            } catch (Throwable ignored) {
                // keep last known value
            }
        }
        return storageFmt;
    }

    /** Opens CameraEx once on the UI thread. On non-Sony devices enters demoMode without crashing. */
    void open() {
        if (camEx != null || demoMode) return;
        // 0.2.2 case B: if reopening in the same process, replace SurfaceView to guarantee a fresh Surface.
        if (hadPriorOpenInProcess) {
            recreateSurface();
        }
        long t0 = System.currentTimeMillis();
        try {
            camEx = CameraEx.open(0, null);
            cam = camEx.getNormalCamera();
            hadPriorOpenInProcess = true;
            log.info("camera open: " + (System.currentTimeMillis() - t0) + " ms");
        } catch (NoClassDefFoundError e) {
            enterDemoMode("Sony CameraEx unavailable (non-Sony/emulator)");
            return;
        } catch (UnsatisfiedLinkError e) {
            enterDemoMode("Sony native lib unavailable");
            return;
        } catch (Throwable t) {
            String msg = "CameraEx.open failed: " + t.getClass().getSimpleName() + ": " + t.getMessage();
            log.info(msg);
            if (listener != null) listener.onCameraError(msg);
            return;
        }

        wireCallbacks();
        initialColorState = readColorState();
        storageFmt = getStorageFormat();
        log.info("camera settings at open: " + initialColorState);
        logAllParams();
        driveMode = readDriveMode();
        log.info("camera drive-mode at open: " + (driveMode != null ? driveMode : "unreadable"));
        forceSingleDrive();
        forceRawJpeg();
        storageFmt = getStorageFormat();
        forceNoSelfTimer();
        snapshotExposure();
        startPreviewIfReady();
        if (listener != null) listener.onCameraReady(false, storageFmt);
    }

    private void enterDemoMode(String reason) {
        demoMode = true;
        storageFmt = "rawjpeg";
        log.info("demo mode: " + reason);
        if (listener != null) listener.onCameraReady(true, storageFmt);
    }

    private void wireCallbacks() {
        try {
            camEx.setShutterListener(new CameraEx.ShutterListener() {
                public void onShutter(int status, CameraEx c) {
                    if (listener != null) listener.onShutterEvent(status);
                    // a little later, so a "will fire" that arrives with the shot is counted first
                    ui.postDelayed(new Runnable() {
                        public void run() {
                            noteShot();
                        }
                    }, 400L);
                }
            });
        } catch (Throwable t) {
            log.info("setShutterListener failed: " + t);
        }
        try {
            camEx.setErrorCallback(new CameraEx.ErrorCallback() {
                public void onError(int error, CameraEx c) {
                    log.info("camera error callback: " + error);
                    if (listener != null) listener.onCameraError("Camera error " + error);
                }
            });
        } catch (Throwable t) {
            log.info("setErrorCallback failed: " + t);
        }
        wireFlashWatch();
        setReflectionListener(camEx, "setPreviewStartListener", new CallbackDispatch() {
            public void onCall(Object[] args) {
                previewing = true;
                if (listener != null) listener.onPreviewRestarted();
            }
        });
        wireFocusWatch();
        setReviewControl();
        wireMagnify();
        setReflectionListener(camEx, "setShutterSpeedChangeListener", new CallbackDispatch() {
            public void onCall(Object[] args) {
                Object info = firstNonCameraArg(args);
                if (info == null) return;
                Object n = fieldOf(info, "currentShutterSpeed_n");
                Object d = fieldOf(info, "currentShutterSpeed_d");
                if (n instanceof Number && d instanceof Number) {
                    final int nn = ((Number) n).intValue();
                    final int dd = ((Number) d).intValue();
                    ui.post(new Runnable() {
                        public void run() {
                            ssNum = nn;
                            ssDen = dd;
                            notifyExposure();
                        }
                    });
                }
            }
        });
        wireZoom();
        setReflectionListener(camEx, "setApertureChangeListener", new CallbackDispatch() {
            public void onCall(Object[] args) {
                Object info = firstNonCameraArg(args);
                if (info == null) return;
                Object a = fieldOf(info, "currentAperture");
                if (a instanceof Number) {
                    final int av = ((Number) a).intValue();
                    ui.post(new Runnable() {
                        public void run() {
                            apertureX100 = av;
                            notifyExposure();
                        }
                    });
                }
            }
        });
    }

    private static Object firstNonCameraArg(Object[] args) {
        if (args == null) return null;
        for (int i = 0; i < args.length; i++) {
            if (args[i] != null && !(args[i] instanceof CameraEx)) return args[i];
        }
        return null;
    }

    private void notifyExposure() {
        if (listener != null && camEx != null) listener.onExposureChanged();
    }

    // ------------------------------------------------------------------ exposure (0.3.1)

    int getMode() { return expMode; }
    int getIso() { return expIso; }
    int getEv() { return expEv; }
    int getEvMin() { return evMin; }
    int getEvMax() { return evMax; }
    int getShutterNum() { return ssNum; }
    int getShutterDen() { return ssDen; }
    int getApertureX100() { return apertureX100; }
    boolean isApertureKnown() { return apertureX100 > 0; }
    boolean canControlExposure() { return camEx != null && cam != null; }

    private void snapshotExposure() {
        if (cam == null) return;
        try {
            Camera.Parameters p = cam.getParameters();
            snapScene = p.get("scene-mode");
            snapIso = p.get("iso-sensitivity");
            snapEv = p.get("exposure-compensation");
            snapFlash = p.get("flash-mode");
            flashValues = p.get("flash-mode-values");
            flashNow = snapFlash;
            int[] list = ExposureModel.parseIntList(p.get("iso-sensitivity-values"));
            if (list != null) isoValues = list;
            evMin = parseIntOr(p.get("min-exposure-compensation"), -9);
            evMax = parseIntOr(p.get("max-exposure-compensation"), 9);
            log.info("exposure at open: scene-mode=" + snapScene + " iso=" + snapIso + " ev=" + snapEv
                    + " ss=" + p.get("shutter-speed-nume") + "/" + p.get("shutter-speed-deno")
                    + " aperture=" + p.get("aperture"));
        } catch (Throwable t) {
            log.info("exposure snapshot failed: " + t);
        }
        readExposure();
    }

    /** Re-reads mode/ISO/EV/SS/F from the camera parameters (UI thread). */
    void readExposure() {
        if (cam == null) return;
        try {
            Camera.Parameters p = cam.getParameters();
            expMode = ExposureModel.modeFromSceneMode(p.get("scene-mode"));
            expIso = parseIntOr(p.get("iso-sensitivity"), -1);
            expEv = parseIntOr(p.get("exposure-compensation"), 0);
            int n = parseIntOr(p.get("shutter-speed-nume"), -1);
            int d = parseIntOr(p.get("shutter-speed-deno"), -1);
            if (n > 0 && d > 0) {
                ssNum = n;
                ssDen = d;
            }
            int ap = parseIntOr(p.get("aperture"), -1);
            if (ap >= 0) apertureX100 = ap;
        } catch (Throwable t) {
            log.info("readExposure failed: " + t);
        }
    }

    int[] getIsoValues() {
        return isoValues;
    }

    /**
     * Applies the in-app remembered mode/ISO/EV (from STATE.TXT) right after open. Unknown values
     * (-1 / EV_UNKNOWN) are skipped so the camera's own value is adopted instead.
     */
    void applyRemembered(int mode, int iso, int ev, int evUnknown) {
        if (!canControlExposure()) return;
        boolean any = false;
        Camera.Parameters p = emptyParams();
        if (p == null) return;
        if (mode >= ExposureModel.MODE_M && mode <= ExposureModel.MODE_P) {
            p.set("scene-mode", ExposureModel.SCENE_MODES[mode]);
            any = true;
        }
        if (ev != evUnknown) {
            p.set("exposure-compensation", Integer.toString(ExposureModel.clampEv(ev, evMin, evMax)));
            any = true;
        }
        if (iso >= 0) {
            putIso(p, iso);
            any = true;
        }
        if (any) {
            commit(p, "apply remembered mode=" + ExposureModel.letter(mode) + " iso=" + iso + " ev=" + ev);
        }
        readExposure();
        notifyExposure();
    }

    boolean setMode(int mode) {
        if (!canControlExposure() || mode < ExposureModel.MODE_M || mode > ExposureModel.MODE_P) return false;
        Camera.Parameters p = emptyParams();
        if (p == null) return false;
        p.set("scene-mode", ExposureModel.SCENE_MODES[mode]);
        boolean ok = commit(p, "scene-mode=" + ExposureModel.SCENE_MODES[mode]);
        readExposure();
        if (ok && expMode != mode) {
            log.info("WARN scene-mode readback " + ExposureModel.letter(expMode) + " != " + ExposureModel.letter(mode));
        }
        notifyExposure();
        return ok;
    }

    boolean stepIso(int dir) {
        if (!canControlExposure()) return false;
        int next = ExposureModel.stepIso(isoValues, expIso, dir);
        if (next == expIso) return false;
        Camera.Parameters p = emptyParams();
        if (p == null) return false;
        putIso(p, next);
        boolean ok = commit(p, null);
        readExposure();
        notifyExposure();
        return ok;
    }

    /** Sets the ISO outright (a value from getIsoValues()), as a newly loaded film does. */
    boolean setIso(int iso) {
        if (!canControlExposure() || iso <= 0) return false;
        if (iso == expIso) return true;
        Camera.Parameters p = emptyParams();
        if (p == null) return false;
        putIso(p, iso);
        boolean ok = commit(p, "film iso=" + iso);
        readExposure();
        notifyExposure();
        return ok;
    }

    boolean stepEv(int dir) {
        if (!canControlExposure()) return false;
        int next = ExposureModel.clampEv(expEv + (dir >= 0 ? 1 : -1), evMin, evMax);
        if (next == expEv) return false;
        Camera.Parameters p = emptyParams();
        if (p == null) return false;
        p.set("exposure-compensation", Integer.toString(next));
        boolean ok = commit(p, null);
        readExposure();
        notifyExposure();
        return ok;
    }

    /** Dial on SS: CameraEx.increment/decrementShutterSpeed (verified method names); listener reports the result. */
    boolean stepShutter(int dir) {
        if (!canControlExposure()) return false;
        boolean ok = invokeNoArg(camEx, dir * SS_DIAL_SIGN > 0 ? "incrementShutterSpeed" : "decrementShutterSpeed");
        if (ok) refreshLater();
        return ok;
    }

    boolean stepAperture(int dir) {
        if (!canControlExposure() || !isApertureKnown()) return false;
        boolean ok = invokeNoArg(camEx, dir * F_DIAL_SIGN > 0 ? "incrementAperture" : "decrementAperture");
        if (ok) refreshLater();
        return ok;
    }

    /** Fallback when the change listeners are silent: re-read parameters shortly after a step. */
    private void refreshLater() {
        ui.postDelayed(new Runnable() {
            public void run() {
                if (cam == null) return;
                readExposure();
                notifyExposure();
            }
        }, 120);
    }

    private void restoreExposure(String reason) {
        if (cam == null || (snapScene == null && snapIso == null && snapEv == null)) return;
        try {
            Camera.Parameters p = emptyParams();
            if (p == null) return;
            if (snapScene != null) p.set("scene-mode", snapScene);
            if (snapEv != null) p.set("exposure-compensation", snapEv);
            if (snapFlash != null && !snapFlash.equals(flashNow)) p.set("flash-mode", snapFlash);
            if (snapIso != null) {
                int iso = parseIntOr(snapIso, -1);
                if (iso >= 0) putIso(p, iso);
            }
            commit(p, null);
            Camera.Parameters after = cam.getParameters();
            log.info("exposure restored (" + reason + "): scene-mode=" + after.get("scene-mode")
                    + " iso=" + after.get("iso-sensitivity") + " ev=" + after.get("exposure-compensation")
                    + " (wanted " + snapScene + "/" + snapIso + "/" + snapEv + ")");
        } catch (Throwable t) {
            log.info("WARN exposure restore failed: " + t);
        }
    }

    /**
     * Sets the camera's flash mode ("on", "auto", "off") when the camera offers it; returns the mode the camera
     * reads back afterwards (null if unknown). The camera's own mode is put back when the app lets go of it.
     */
    String setFlashMode(String mode) {
        if (cam == null || mode == null) return flashNow;
        if (mode.equals(flashNow)) return flashNow;
        if (flashValues != null && !("," + flashValues + ",").contains("," + mode + ",")) {
            log.info("flash mode " + mode + " not offered (" + flashValues + ")");
            return flashNow;
        }
        Camera.Parameters p = emptyParams();
        if (p == null) return flashNow;
        p.set("flash-mode", mode);
        commit(p, "flash mode=" + mode);
        try {
            flashNow = cam.getParameters().get("flash-mode");
        } catch (Throwable t) {
            flashNow = null;
        }
        if (!mode.equals(flashNow)) log.info("flash mode readback=" + flashNow + " (wanted " + mode + ")");
        return flashNow;
    }

    /**
     * Watches the pop-up flash. What an A5000 (firmware 1.10) says, from the 0.1.8 log:
     * - FlashChargingStateListener: "charging" then "done" within 0.1 s each time the flash comes up (and one
     *   "done" when the camera opens). Nothing when it is pushed down.
     * - FlashEmittingListener: true during a half-press when the flash will fire, false again at the shot or
     *   on release. No true at all when the flash is down.
     * - getFlashStatus(): false the whole session, flash up or down (19 ms a call), so it is not polled.
     * - No key event, and flash-mode stays "on".
     * So: up on "charging" or on "will fire"; down when a frame is taken, or a half-press held
     * HALF_NO_FLASH_MS, with the flash set to fire and no "will fire". Until one of those the mark is hidden.
     * 0.1.9 on the camera: "charging" does not come at every pop-up (none in that session), and the mark stayed
     * after the flash was pushed down until the next frame. Hence wireEquipmentWatch().
     */
    private void wireFlashWatch() {
        flashCharge = CHARGE_UNKNOWN;
        try {
            Class<?> l = Class.forName("com.sony.scalar.hardware.CameraEx$FlashChargingStateListener");
            chargeIng = l.getField("CHARGE_ING").getInt(null);
            chargeDone = l.getField("CHARGE_DONE").getInt(null);
            chargeError = l.getField("CHARGE_ERROR").getInt(null);
        } catch (Throwable t) {
            log.info("flash: no charge constants (" + t.getClass().getSimpleName() + ")");
        }
        setReflectionListener(camEx, "setFlashChargingStateListener", new CallbackDispatch() {
            public void onCall(Object[] args) {
                Object v = firstNonCameraArg(args);
                if (!(v instanceof Number)) return;
                final int st = ((Number) v).intValue();
                ui.post(new Runnable() {
                    public void run() {
                        onFlashCharge(st);
                    }
                });
            }
        });
        setReflectionListener(camEx, "setFlashEmittingListener", new CallbackDispatch() {
            public void onCall(Object[] args) {
                final Object v = firstNonCameraArg(args);
                ui.post(new Runnable() {
                    public void run() {
                        onFlashEmitting(v);
                    }
                });
            }
        });
        try {
            flashStatusM = camEx.getClass().getMethod("getFlashStatus");
        } catch (Throwable t) {
            flashStatusM = null;
        }
        wireEquipmentWatch();
    }

    /**
     * 0.1.0 (full): the camera's equipment callback (internal flash available / unavailable), which the 0.1.9 test
     * showed is needed: nothing else speaks when the flash is pushed down. Not yet seen on a real body, so
     * every call is logged. Also, for the log only, the camera's "setting changed" notices about the flash.
     */
    private void wireEquipmentWatch() {
        try {
            Class<?> e = Class.forName("com.sony.scalar.hardware.CameraEx$EquipmentCallback");
            eqInternalFlash = e.getField("DEVICE_TYPE_INTERNAL_FLASH").getInt(null);
            eqExternalFlash = e.getField("DEVICE_TYPE_EXTERNAL_FLASH").getInt(null);
            eqLens = e.getField("DEVICE_TYPE_LENS").getInt(null);
            eqAvailable = e.getField("DEVICE_AVAILABLE").getInt(null);
            eqUnavailable = e.getField("DEVICE_UNAVAILABLE").getInt(null);
            eqChanged = e.getField("DEVICE_STATUS_CHANGED").getInt(null);
            log.info("flash: equipment constants internal-flash=" + eqInternalFlash + " external-flash=" + eqExternalFlash
                    + " lens=" + eqLens + " available=" + eqAvailable + " unavailable=" + eqUnavailable
                    + " changed=" + eqChanged);
        } catch (Throwable t) {
            log.info("flash: no equipment constants (" + t.getClass().getSimpleName() + ")");
        }
        setReflectionListener(camEx, "setEquipmentCallback", new CallbackDispatch() {
            public void onCall(Object[] args) {
                if (args == null || args.length < 2 || !(args[0] instanceof Number) || !(args[1] instanceof Number)) {
                    return;
                }
                final int type = ((Number) args[0]).intValue();
                final int status = ((Number) args[1]).intValue();
                ui.post(new Runnable() {
                    public void run() {
                        onEquipment(type, status);
                    }
                });
            }
        });
        try {
            Class<?> c = Class.forName("com.sony.scalar.hardware.CameraEx$SettingChangedListener");
            stFlashMode = c.getField("TYPE_FLASH_MODE").getInt(null);
            stFlashType = c.getField("TYPE_FLASH_TYPE").getInt(null);
            stRedEye = c.getField("TYPE_RED_EYE_REDUCTION_MODE").getInt(null);
        } catch (Throwable t) {
            // the notices are still logged, without knowing which are the flash's
        }
        setReflectionListener(camEx, "setSettingChangedListener", new CallbackDispatch() {
            public void onCall(Object[] args) {
                if (args == null || args.length < 1 || !(args[0] instanceof int[])) return;
                final int[] types = ((int[]) args[0]).clone();
                String fm = null;
                try {
                    if (args.length > 1 && args[1] instanceof Camera.Parameters) {
                        fm = ((Camera.Parameters) args[1]).get("flash-mode");
                    }
                } catch (Throwable ignored) {
                    // the notice is logged without it
                }
                final String flashMode = fm;
                ui.post(new Runnable() {
                    public void run() {
                        onSettingChanged(types, flashMode);
                    }
                });
            }
        });
    }

    private void onEquipment(int type, int status) {
        if (camEx == null) return;
        String dev = type == eqInternalFlash ? "internal flash" : (type == eqExternalFlash ? "external flash"
                : (type == eqLens ? "lens" : "device " + type));
        String st = status == eqAvailable ? "available" : (status == eqUnavailable ? "unavailable"
                : (status == eqChanged ? "status changed" : "status " + status));
        flashLog("equipment: " + dev + " " + st);
        if (type != eqInternalFlash || eqInternalFlash == EQ_UNKNOWN) return;
        if (status == eqAvailable) {
            if (!Boolean.TRUE.equals(flashUp)) {
                flashUp = Boolean.TRUE;
                flashPops++;
                if (listener != null) listener.onFlashChanged();
            }
        } else if (status == eqUnavailable) {
            boolean was = Boolean.TRUE.equals(flashUp);
            flashUp = Boolean.FALSE;
            if (was && listener != null) listener.onFlashChanged();
        } else {
            flashDiag("equipment " + st);
        }
    }

    /** Log only: a "setting changed" notice from the camera. The flash's are always logged, others a few times. */
    private void onSettingChanged(int[] types, String flashMode) {
        if (camEx == null) return;
        boolean flash = false;
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < types.length; i++) {
            if (i > 0) sb.append(',');
            sb.append(types[i]);
            if (types[i] == stFlashMode || types[i] == stFlashType || types[i] == stRedEye) flash = true;
        }
        if (!flash) {
            if (settingLogs >= 6) return;
            settingLogs++;
        }
        flashLog("camera setting changed: types=" + sb + (flash ? " (the flash's)" : "") + " flash-mode=" + flashMode
                + " [flash-mode type " + stFlashMode + ", flash-type " + stFlashType + ", red-eye " + stRedEye + "]");
    }

    /** Names of ParametersModifier getters logged once at open (focus, shutter, flash) to learn other bodies. */
    static final String[] MODIFIER_GETTERS = {"getFocusAreaMode", "getSupportedFocusAreaModes", "getFocusPoint",
            "getFocusPointIndex", "getFocusAreaFlexibleSpotSize", "getAutoFocusMode", "getSupportedAutoFocusModes",
            "isDirectShutterSupported", "isFocusDriveSupported", "getFlashType", "getSupportedFlashTypes"};

    /**
     * Every camera parameter (flatten()) and a few ParametersModifier answers, once per open, so a log from any
     * body shows what it offers (e.g. an electronic shutter key on an a6000 or a6300). Read-only.
     */
    private void logAllParams() {
        Camera.Parameters p;
        try {
            p = cam.getParameters();
            String flat = p.flatten();
            // the long list once a launch; a reopen (after the darkroom) logs only what differs
            log.info(openParams == null ? "camera params: " + flat
                    : "camera params: as at the first open but" + paramDiff(openParams, flat));
            openParams = flat;
        } catch (Throwable t) {
            log.info("camera params: unreadable (" + t + ")");
            return;
        }
        StringBuilder sb = new StringBuilder("camera modifier:");
        try {
            Method cm = findSingleArgMethod(camEx.getClass(), "createParametersModifier");
            Object mod = cm != null ? cm.invoke(camEx, p) : null;
            if (mod == null) {
                log.info("camera modifier: none");
                return;
            }
            for (int i = 0; i < MODIFIER_GETTERS.length; i++) {
                sb.append(' ').append(MODIFIER_GETTERS[i]).append('=');
                try {
                    sb.append(mod.getClass().getMethod(MODIFIER_GETTERS[i]).invoke(mod));
                } catch (NoSuchMethodException e) {
                    sb.append("(none)");
                } catch (Throwable t) {
                    Throwable c = t.getCause() != null ? t.getCause() : t;
                    sb.append('(').append(c.getClass().getSimpleName()).append(')');
                }
            }
        } catch (Throwable t) {
            sb.append(" failed ").append(t.getClass().getSimpleName());
        }
        log.info(sb.toString());
    }

    private void onFlashCharge(int st) {
        if (camEx == null || st == flashCharge) return;
        flashCharge = st;
        flashLog("charge " + chargeName(st));
        if (st == chargeIng && chargeIng != CHARGE_UNKNOWN) {
            flashUp = Boolean.TRUE;
            flashPops++;
            flashDiag("up");
        }
        if (listener != null) listener.onFlashChanged();
    }

    private void onFlashEmitting(Object v) {
        if (camEx == null) return;
        if (Boolean.TRUE.equals(v)) {
            emitAt = android.os.SystemClock.uptimeMillis();
            flashLog("will fire (" + (halfAt != 0L ? (emitAt - halfAt) + " ms after the half-press" : "no half-press seen")
                    + ")");
            if (!Boolean.TRUE.equals(flashUp)) {
                flashUp = Boolean.TRUE;
                flashPops++;
                if (listener != null) listener.onFlashChanged();
            }
        } else {
            flashLog("emitting " + v);
        }
    }

    /** The shutter button came back up from half (the activity tells us). */
    void noteHalfRelease() {
        if (camEx == null || !halfActive) return;
        halfActive = false;
        long held = android.os.SystemClock.uptimeMillis() - halfAt;
        if (held >= HALF_NO_FLASH_MS) flashNotFired("half-press held " + held + " ms");
        if (flashDiags < 4) flashDiag("half-press released");
    }

    /** A frame was exposed (the camera's shutter callback, passed on to the UI thread). */
    private void noteShot() {
        if (camEx == null || halfAt == 0L) return;
        final boolean fired = emitAt >= halfAt;
        flashNotFired("frame taken");
        // for the log, a few times: what the camera's parameters say once the frame is saved, flash used or not
        if (shotDiags < 4) {
            shotDiags++;
            ui.postDelayed(new Runnable() {
                public void run() {
                    if (camEx != null) flashDiag("7 s after a frame " + (fired ? "with" : "without") + " the flash");
                }
            }, SHOT_QUIET_MS + 600L);
        }
    }

    /** With the flash set to fire and no "will fire" since the half-press, the flash must be down. */
    private void flashNotFired(String why) {
        if (!"on".equals(flashNow) || emitAt >= halfAt) return;
        if (Boolean.FALSE.equals(flashUp)) return;
        boolean was = Boolean.TRUE.equals(flashUp);
        flashUp = Boolean.FALSE;
        flashLog("down (" + why + ", the camera did not say the flash would fire)");
        if (was && listener != null) listener.onFlashChanged();
    }

    private String chargeName(int st) {
        if (st == chargeIng) return "charging";
        if (st == chargeDone) return "done";
        if (st == chargeError) return "error";
        return "state " + st;
    }

    private void flashLog(String s) {
        if (flashLogs >= FLASH_LOG_MAX) return;
        flashLogs++;
        log.info("flash: " + s + (flashLogs == FLASH_LOG_MAX ? " (no more flash lines this session)" : ""));
    }

    /**
     * For the log only, a few times a session: getFlashStatus() and every camera parameter that differs from
     * its value when the camera opened, to find out whether anything follows the flash going up and down.
     */
    private void flashDiag(String why) {
        if (flashDiags >= FLASH_DIAG_MAX || cam == null) return;
        if (shotAt != 0L && android.os.SystemClock.uptimeMillis() - shotAt < SHOT_QUIET_MS) return;
        flashDiags++;
        StringBuilder sb = new StringBuilder("flash: at ").append(why).append(": status=");
        long t0 = System.nanoTime();
        try {
            sb.append(flashStatusM != null ? String.valueOf(flashStatusM.invoke(camEx)) : "(none)");
        } catch (Throwable t) {
            sb.append('(').append(t.getClass().getSimpleName()).append(')');
        }
        try {
            String now = cam.getParameters().flatten();
            sb.append(" changed since open:").append(paramDiff(openParams, now));
        } catch (Throwable t) {
            sb.append(" params unreadable");
        }
        sb.append(" (").append((System.nanoTime() - t0) / 1000000L).append(" ms)");
        log.info(sb.toString());
    }

    /** " key=old>new" for every key of two flatten() strings whose value differs; " none" if none. Max 500 chars. */
    static String paramDiff(String before, String after) {
        if (before == null || after == null) return " ?";
        java.util.HashMap<String, String> old = new java.util.HashMap<String, String>();
        String[] a = before.split(";");
        for (int i = 0; i < a.length; i++) {
            int eq = a[i].indexOf('=');
            if (eq > 0) old.put(a[i].substring(0, eq), a[i].substring(eq + 1));
        }
        StringBuilder sb = new StringBuilder();
        String[] b = after.split(";");
        for (int i = 0; i < b.length && sb.length() < 500; i++) {
            int eq = b[i].indexOf('=');
            if (eq <= 0) continue;
            String k = b[i].substring(0, eq), nv = b[i].substring(eq + 1);
            String ov = old.remove(k);
            if (ov == null) sb.append(' ').append(k).append("=(new)").append(nv);
            else if (!ov.equals(nv)) sb.append(' ').append(k).append('=').append(ov).append('>').append(nv);
        }
        for (String k : old.keySet()) {
            if (sb.length() >= 500) break;
            sb.append(' ').append(k).append("=(gone)");
        }
        return sb.length() == 0 ? " none" : sb.toString();
    }

    /** True once the camera has shown the pop-up flash is up; false when down or not known yet. */
    boolean isFlashUp() {
        return Boolean.TRUE.equals(flashUp);
    }

    /** Goes up by one each time the flash comes up or starts charging. */
    int getFlashPops() {
        return flashPops;
    }

    /** True while the listener says the flash is charging. */
    boolean isFlashCharging() {
        return chargeIng != CHARGE_UNKNOWN && flashCharge == chargeIng;
    }

    /** CameraEx.createEmptyParameters() so setParameters touches only the keys we set; falls back to getParameters(). */
    private Camera.Parameters emptyParams() {
        try {
            Method m = camEx.getClass().getMethod("createEmptyParameters");
            Object o = m.invoke(camEx);
            if (o instanceof Camera.Parameters) return (Camera.Parameters) o;
        } catch (Throwable ignored) {
            // fall through
        }
        try {
            return cam.getParameters();
        } catch (Throwable t) {
            log.info("getParameters failed: " + t);
            return null;
        }
    }

    /** ISO via ParametersModifier.setISOSensitivity(int) when available, else the raw "iso-sensitivity" key. */
    private void putIso(Camera.Parameters p, int iso) {
        try {
            Method cm = findSingleArgMethod(camEx.getClass(), "createParametersModifier");
            if (cm != null) {
                Object mod = cm.invoke(camEx, p);
                if (mod != null) {
                    Method s = mod.getClass().getMethod("setISOSensitivity", int.class);
                    s.invoke(mod, iso);
                    return;
                }
            }
        } catch (Throwable ignored) {
            // fall through to raw key
        }
        p.set("iso-sensitivity", Integer.toString(iso));
    }

    private boolean commit(Camera.Parameters p, String what) {
        try {
            cam.setParameters(p);
            if (what != null) log.info("set " + what);
            return true;
        } catch (Throwable t) {
            log.info("WARN setParameters failed" + (what != null ? " (" + what + ")" : "") + ": " + t);
            return false;
        }
    }

    private boolean invokeNoArg(Object target, String name) {
        try {
            Method m = target.getClass().getMethod(name);
            m.invoke(target);
            return true;
        } catch (Throwable t) {
            log.info("WARN " + name + " failed: " + t);
            return false;
        }
    }

    private static int parseIntOr(String s, int def) {
        if (s == null) return def;
        try {
            return Integer.parseInt(s.trim());
        } catch (NumberFormatException e) {
            return def;
        }
    }

    private void clearCallbacks() {
        if (camEx == null) return;
        try {
            camEx.setShutterListener(null);
        } catch (Throwable ignored) {
        }
        try {
            camEx.setErrorCallback(null);
        } catch (Throwable ignored) {
        }
        clearReflectionListener(camEx, "setFlashChargingStateListener");
        clearReflectionListener(camEx, "setFlashEmittingListener");
        clearReflectionListener(camEx, "setEquipmentCallback");
        clearReflectionListener(camEx, "setSettingChangedListener");
        clearReflectionListener(camEx, "setAutoFocusDoneListener");
        clearReflectionListener(camEx, "setPreviewStartListener");
        clearReflectionListener(camEx, "setPowerZoomListener");
        clearReflectionListener(camEx, "setZoomChangeListener");
        clearReflectionListener(camEx, "setShutterSpeedChangeListener");
        clearReflectionListener(camEx, "setApertureChangeListener");
        clearReflectionListener(camEx, "setPreviewMagnificationListener");
        if (reviewControl != null) {
            clearReflectionListener(reviewControl, "setPictureReviewInfoListener");
            reviewControl = null;
        }
        clearReflectionListener(camEx, "setAutoPictureReviewControl");
    }

    private interface CallbackDispatch {
        void onCall(Object[] args);
    }

    private void setReflectionListener(Object target, String setterName, final CallbackDispatch dispatch) {
        try {
            Method setter = findSingleArgMethod(target.getClass(), setterName);
            if (setter == null) return;
            Class<?> iface = setter.getParameterTypes()[0];
            if (!iface.isInterface()) return;
            final String tag = iface.getSimpleName();
            Object proxy = Proxy.newProxyInstance(iface.getClassLoader(), new Class<?>[] {iface},
                    new InvocationHandler() {
                        public Object invoke(Object self, Method m, Object[] args) {
                            String n = m.getName();
                            if (m.getDeclaringClass() == Object.class) {
                                if ("hashCode".equals(n)) return System.identityHashCode(self);
                                if ("equals".equals(n)) return args != null && args.length == 1 && args[0] == self;
                                if ("toString".equals(n)) return "MFilm" + tag;
                                return null;
                            }
                            dispatch.onCall(args);
                            return null;
                        }
                    });
            setter.invoke(target, proxy);
        } catch (Throwable t) {
            log.info(setterName + " failed: " + t);
        }
    }

    private void clearReflectionListener(Object target, String setterName) {
        try {
            Method setter = findSingleArgMethod(target.getClass(), setterName);
            if (setter == null) return;
            setter.invoke(target, new Object[] {null});
        } catch (Throwable ignored) {
        }
    }

    private void setReviewControl() {
        try {
            Method setter = findSingleArgMethod(camEx.getClass(), "setAutoPictureReviewControl");
            if (setter == null) return;
            Object ctl = setter.getParameterTypes()[0].getConstructor().newInstance();
            setReflectionListener(ctl, "setPictureReviewInfoListener", new CallbackDispatch() {
                public void onCall(Object[] args) {
                    int dirNo = -1;
                    int fileNo = -1;
                    String fstop = null;
                    String recTime = null;
                    if (args != null) {
                        for (int i = 0; i < args.length; i++) {
                            Object a = args[i];
                            if (a == null || a instanceof CameraEx) continue;
                            Object photo = fieldOf(a, "photo");
                            if (photo == null) continue;
                            Object f = fieldOf(photo, "fileNo");
                            Object d = fieldOf(photo, "dirNo");
                            if (f instanceof Number) fileNo = ((Number) f).intValue();
                            if (d instanceof Number) dirNo = ((Number) d).intValue();
                            fstop = parseFstop(photo);
                            recTime = parseRecTime(photo);
                            break;
                        }
                    }
                    if (listener != null) listener.onReviewInfo(dirNo, fileNo, fstop, recTime);
                }
            });
            setter.invoke(camEx, ctl);
            reviewControl = ctl;
        } catch (Throwable t) {
            log.info("setAutoPictureReviewControl failed: " + t);
        }
    }

    private static String parseFstop(Object photo) {
        Object num = fieldOf(photo, "FNumberNumer");
        Object den = fieldOf(photo, "FNumberDenom");
        if (num instanceof Number && den instanceof Number) {
            int n = ((Number) num).intValue();
            int d = ((Number) den).intValue();
            if (n > 0 && d > 0) {
                double val = (double) n / (double) d;
                if (val >= 0.7 && val <= 64.0) {
                    return String.format(Locale.US, "f/%.1f", val);
                }
            }
        }
        return null;
    }

    /** Camera clock from TakenPhotoInfo rec* fields (any year; 2014 RTC resets are flagged by CameraTime). */
    private static String parseRecTime(Object photo) {
        Object valid = fieldOf(photo, "bRecDateTimeValid");
        if (valid instanceof Boolean && !((Boolean) valid).booleanValue()) return null;
        int y = intField(photo, "recYear");
        int mo = intField(photo, "recMonth");
        int d = intField(photo, "recDate");
        int h = intField(photo, "recHour");
        int mi = intField(photo, "recMinute");
        int s = intField(photo, "recSecond");
        return CameraTime.fromFields(y, mo, d, h, mi, s);
    }

    private static int intField(Object o, String name) {
        Object v = fieldOf(o, name);
        return v instanceof Number ? ((Number) v).intValue() : -1;
    }

    private static Method findSingleArgMethod(Class<?> cls, String name) {
        Method[] methods = cls.getMethods();
        for (int i = 0; i < methods.length; i++) {
            if (methods[i].getName().equals(name) && methods[i].getParameterTypes().length == 1) {
                return methods[i];
            }
        }
        return null;
    }

    private static Object fieldOf(Object o, String name) {
        for (Class<?> k = o.getClass(); k != null && k != Object.class; k = k.getSuperclass()) {
            try {
                Field f = k.getDeclaredField(name);
                f.setAccessible(true);
                return f.get(o);
            } catch (NoSuchFieldException ignored) {
                // search superclass
            } catch (Throwable t) {
                return null;
            }
        }
        return null;
    }

    // ------------------------------------------------------------------ "in focus" (#24, #25)

    /** AutoFocusDoneListener's numbers, read from the camera itself; FOCUS_UNKNOWN where it has none. */
    static final int FOCUS_UNKNOWN = -99;
    private int afLock = FOCUS_UNKNOWN;
    private int afWarn = FOCUS_UNKNOWN;
    private int afContinuous = FOCUS_UNKNOWN;
    private int afClear = FOCUS_UNKNOWN;
    /** A half-press is asking for focus now: only then does the camera's answer count. */
    private boolean focusAsked;
    private boolean focusLocked;
    private int focusLogs;
    private static final int FOCUS_LOG_MAX = 24;

    /** True while the shutter button is held half and the camera says the picture is in focus. */
    boolean isFocusLocked() {
        return focusLocked;
    }

    /**
     * M-Film asked for focus with autoFocus(null) and never heard the answer. CameraEx says it through
     * AutoFocusDoneListener.onDone(status, areas, camera): LOCK (AF-S), CONTINUOUS (AF-C holding the subject),
     * LOCK_WARN (could not focus), CLEAR and WORKING. Names from an A5000 (firmware 1.10); a body without them
     * shows no mark and shoots as before. Not yet seen on a real camera, so the first answers are logged.
     */
    private void wireFocusWatch() {
        focusAsked = false;
        focusLocked = false;
        try {
            Class<?> l = Class.forName("com.sony.scalar.hardware.CameraEx$AutoFocusDoneListener");
            afLock = constant(l, "STATUS_LOCK");
            afWarn = constant(l, "STATUS_LOCK_WARN");
            afContinuous = constant(l, "STATUS_CONTINUOUS");
            afClear = constant(l, "STATUS_CLEAR");
            log.info("focus: constants lock=" + afLock + " warn=" + afWarn + " continuous=" + afContinuous
                    + " clear=" + afClear);
        } catch (Throwable t) {
            log.info("focus: no focus constants (" + t.getClass().getSimpleName() + "), no in-focus mark");
            return;
        }
        setReflectionListener(camEx, "setAutoFocusDoneListener", new CallbackDispatch() {
            public void onCall(Object[] args) {
                if (args == null || args.length < 1 || !(args[0] instanceof Number)) return;
                final int status = ((Number) args[0]).intValue();
                final int[] areas = args.length > 1 && args[1] instanceof int[] ? ((int[]) args[1]).clone() : null;
                ui.post(new Runnable() {
                    public void run() {
                        onFocusStatus(status, areas);
                    }
                });
            }
        });
    }

    private static int constant(Class<?> c, String name) {
        try {
            return c.getField(name).getInt(null);
        } catch (Throwable t) {
            return FOCUS_UNKNOWN;
        }
    }

    private void onFocusStatus(int status, int[] areas) {
        if (camEx == null) return;
        boolean in = status != FOCUS_UNKNOWN && (status == afLock || status == afContinuous);
        // the camera on MF, or a lens without contacts (an A5000 then says focus-mode=manual, probe 0.2.1): a
        // half-press only meters, whatever the camera answers
        String mode = in && focusAsked && !focusLocked ? focusMode() : null;
        if (focusLogs < FOCUS_LOG_MAX) {
            focusLogs++;
            log.info("focus: " + (status == afLock ? "lock" : status == afWarn ? "could not focus"
                    : status == afContinuous ? "continuous" : status == afClear ? "clear" : "status " + status)
                    + " areas=" + java.util.Arrays.toString(areas) + (mode != null ? " focus-mode=" + mode : "")
                    + (focusAsked ? " +" + (android.os.SystemClock.uptimeMillis() - halfAt) + "ms" : " (not asked)"));
        }
        if (!focusAsked) return;
        setFocusLocked(in && !"manual".equals(mode));
    }

    private String focusMode() {
        try {
            return cam.getParameters().get("focus-mode");
        } catch (Throwable t) {
            return null;
        }
    }

    /** No focus is asked for any more: button up, a shot, another screen, or the camera let go. */
    void endFocus() {
        focusAsked = false;
        setFocusLocked(false);
    }

    private void setFocusLocked(boolean locked) {
        if (focusLocked == locked) return;
        focusLocked = locked;
        if (listener != null) listener.onFocusChanged();
    }

    void startAutoFocus() {
        if (demoMode || cam == null) return;
        // Probe 0.2.0: autoFocus throws if live view is not running.
        if (!previewing) return;
        endFocus();
        try {
            focusAsked = true;
            cam.autoFocus(null);
            // the half-press the flash watch counts from: only one that really set the camera metering
            halfAt = android.os.SystemClock.uptimeMillis();
            halfActive = true;
        } catch (Throwable t) {
            focusAsked = false;
            log.info("autoFocus threw: " + t);
        }
    }

    void cancelAutoFocus() {
        endFocus();
        if (demoMode || cam == null || !previewing) return;
        try {
            cam.cancelAutoFocus();
        } catch (Throwable t) {
            log.info("cancelAutoFocus threw: " + t);
        }
    }

    // ------------------------------------------------------------------ zoom lever (#23)

    private static final int ZOOM_NONE = 0;
    private static final int ZOOM_TELE = 1;
    private static final int ZOOM_WIDE = 2;
    private static final int ZOOM_UNKNOWN = -99;
    private static final int ZOOM_LOG_MAX = 30;
    /** The way the lens is being driven now, so that a lever sending its code again and again starts it once. */
    private int zooming = ZOOM_NONE;
    /** PowerZoomListener's answer and the number it uses for "available"; ZOOM_UNKNOWN until it speaks. */
    private int powerZoom = ZOOM_UNKNOWN;
    private int powerZoomAvailable = ZOOM_UNKNOWN;
    /** The camera's own zoom-drive-type while M-Film holds it at optical; null when nothing to put back. */
    private String zoomDriveRestore;
    private boolean zoomDriveAsked;
    private int zoomLogs;

    private void zoomLog(String s) {
        if (zoomLogs >= ZOOM_LOG_MAX) return;
        zoomLogs++;
        log.info("zoom: " + s + (zoomLogs == ZOOM_LOG_MAX ? " (no more zoom lines this session)" : ""));
    }

    private void wireZoom() {
        zooming = ZOOM_NONE;
        powerZoom = ZOOM_UNKNOWN;
        zoomDriveAsked = false;
        zoomDriveRestore = null;
        try {
            powerZoomAvailable = Class.forName("com.sony.scalar.hardware.CameraEx$PowerZoomListener")
                    .getField("STATUS_AVAILABLE").getInt(null);
        } catch (Throwable t) {
            powerZoomAvailable = ZOOM_UNKNOWN;
        }
        setReflectionListener(camEx, "setPowerZoomListener", new CallbackDispatch() {
            public void onCall(Object[] args) {
                Object v = firstNonCameraArg(args);
                if (!(v instanceof Number)) return;
                final int st = ((Number) v).intValue();
                ui.post(new Runnable() {
                    public void run() {
                        if (camEx == null) return;
                        powerZoom = st;
                        zoomLog("power zoom status " + st + (st == powerZoomAvailable ? " (available)" : " (not available)"));
                        if (!powerZoomUsable()) stopZoom("power zoom gone");
                    }
                });
            }
        });
        setReflectionListener(camEx, "setZoomChangeListener", new CallbackDispatch() {
            public void onCall(Object[] args) {
                final Object info = firstNonCameraArg(args);
                if (info == null) return;
                final int optical = intField(info, "opticalPosition");
                final int opticalMag = intField(info, "opticalMagnification");
                final int digitalMag = intField(info, "digitalMagnification");
                final boolean stopped = Boolean.TRUE.equals(fieldOf(info, "stopped"));
                ui.post(new Runnable() {
                    public void run() {
                        onZoomMoved(optical, opticalMag, digitalMag, stopped);
                    }
                });
            }
        });
    }

    private boolean powerZoomUsable() {
        return powerZoom == ZOOM_UNKNOWN || powerZoomAvailable == ZOOM_UNKNOWN || powerZoom == powerZoomAvailable;
    }

    private void onZoomMoved(int optical, int opticalMag, int digitalMag, boolean stopped) {
        if (camEx == null) return;
        if (stopped) zoomLog("lens at position " + optical + " x" + opticalMag + "/100, digital x" + digitalMag + "/100");
        // 100 = no digital zoom. It would crop the picture, so the lens stops at its long end instead.
        if (zooming == ZOOM_TELE && digitalMag > 100) {
            stopZoom("digital zoom began, x" + digitalMag + "/100");
            invokeNoArg(camEx, "resetDigitalZoom");
        }
    }

    /**
     * Drives the lens towards T or W until {@link #stopZoom}. CameraEx.startZoom(direction, speed) and
     * max-zoom-speed are in the A5000's API (probe 0.2.1); an HX90V's log showed the lever's keys reach M-Film
     * (#23). The call has not run on any camera yet, so each start and stop is logged.
     */
    void startZoom(boolean tele) {
        int way = tele ? ZOOM_TELE : ZOOM_WIDE;
        if (demoMode || camEx == null || cam == null || !previewing || zooming == way) return;
        stopZoom("the other way");
        if (halfActive) return;     // focus and exposure are held for a shot
        if (!powerZoomUsable()) return;
        int max = 0;
        String drive = null;
        try {
            Camera.Parameters p = cam.getParameters();
            max = parseIntOr(p.get("max-zoom-speed"), 0);
            drive = p.get("zoom-drive-type");
        } catch (Throwable t) {
            log.info("zoom: params unreadable: " + t);
        }
        if (max <= 0 && powerZoom == ZOOM_UNKNOWN) {
            zoomLog("no power zoom here (max-zoom-speed=" + max + ")");
            return;
        }
        opticalZoomOnly(drive);
        int speed = Math.max(1, (max + 1) / 2);     // half speed: slow enough to frame with
        try {
            int dir = camEx.getClass().getField(tele ? "ZOOM_DIRECTION_TELE" : "ZOOM_DIRECTION_WIDE").getInt(null);
            camEx.getClass().getMethod("startZoom", int.class, int.class).invoke(camEx, dir, speed);
            zooming = way;
            zoomLog("start " + (tele ? "T" : "W") + " speed " + speed + " of " + max);
        } catch (Throwable t) {
            zoomLog("startZoom failed: " + t);
        }
    }

    /** Stops the lens if M-Film is driving it. Safe to call at any time. */
    void stopZoom(String why) {
        if (zooming == ZOOM_NONE) return;
        zooming = ZOOM_NONE;
        if (camEx == null) return;
        boolean ok = invokeNoArg(camEx, "stopZoom");
        zoomLog("stop (" + why + ")" + (ok ? "" : " FAILED"));
    }

    /** Once per open, at the first use of the lever: zoom-drive-type=optical, the camera's own at release. */
    private void opticalZoomOnly(String drive) {
        if (zoomDriveAsked) return;
        zoomDriveAsked = true;
        if (drive == null || "optical".equals(drive)) return;
        Camera.Parameters p = emptyParams();
        if (p == null) return;
        p.set("zoom-drive-type", "optical");
        if (!commit(p, "zoom-drive-type=optical (camera had " + drive + ")")) return;
        zoomDriveRestore = drive;
        try {
            zoomLog("zoom-drive-type now " + cam.getParameters().get("zoom-drive-type"));
        } catch (Throwable t) {
            zoomLog("zoom-drive-type unreadable: " + t);
        }
    }

    private void restoreZoomDrive(String reason) {
        String back = zoomDriveRestore;
        zoomDriveRestore = null;
        if (back == null || cam == null) return;
        Camera.Parameters p = emptyParams();
        if (p == null) return;
        p.set("zoom-drive-type", back);
        if (commit(p, null)) log.info("zoom-drive-type restored (" + reason + "): " + back);
    }

    boolean takePicture() {
        if (demoMode) return true;
        if (cam == null) return false;
        endFocus();
        stopZoom("shot");
        try {
            stopMagnify("shot");
            cam.takePicture(null, null, null);
            pictureCalledSinceS2 = true;
            shotAt = android.os.SystemClock.uptimeMillis();
            return true;
        } catch (Throwable t) {
            log.info("takePicture threw: " + t);
            if (listener != null) listener.onCameraError("Shutter failed: " + t.getMessage());
            return false;
        }
    }

    // ------------------------------------------------------------------ magnified live view (#25, test build)

    private static final int MAG_LOG_MAX = 40;
    /** The levels the camera offers ("prv-mag-values=100,200"): names, not how many times larger. */
    private int[] magLevels;
    /** Index into magLevels while live view is magnified, or -1. */
    private int magAt = -1;
    /** How many times larger, x 100, as the camera says; 0 until it does. */
    private int magFactor;
    private int magX;
    private int magY;
    private int magLogs;
    /** The camera's last word; a stop is also sent when only it says magnified, so no shot is framed wrongly. */
    private boolean magOn;

    private void magLog(String s) {
        if (magLogs >= MAG_LOG_MAX) return;
        magLogs++;
        log.info("magnify: " + s + (magLogs == MAG_LOG_MAX ? " (no more magnify lines this session)" : ""));
    }

    private void wireMagnify() {
        magAt = -1;
        magFactor = 0;
        magOn = false;
        magLevels = null;
        setReflectionListener(camEx, "setPreviewMagnificationListener", new CallbackDispatch() {
            public void onCall(Object[] args) {
                // onChanged(on, factor, level, position, camera); onInfoUpdated(on, position, camera) is only logged
                if (args == null || args.length < 3) return;
                final Object[] a = args.clone();
                ui.post(new Runnable() {
                    public void run() {
                        onMagnified(a);
                    }
                });
            }
        });
    }

    private void onMagnified(Object[] a) {
        if (camEx == null) return;
        if (a.length < 5 || !(a[0] instanceof Boolean) || !(a[1] instanceof Number)) {
            magLog("info on=" + a[0] + " at " + pairText(a[1]));
            return;
        }
        boolean on = ((Boolean) a[0]).booleanValue();
        magLog("camera says on=" + on + " factor=" + a[1] + " level=" + a[2] + " at " + pairText(a[3]));
        magOn = on;
        if (on && magAt >= 0) magFactor = ((Number) a[1]).intValue();
        else if (!on) magAt = -1;       // the camera ended it by itself
        if (listener != null) listener.onMagnifyChanged();
    }

    private static String pairText(Object o) {
        if (!(o instanceof android.util.Pair)) return String.valueOf(o);
        android.util.Pair<?, ?> p = (android.util.Pair<?, ?>) o;
        return p.first + "," + p.second;
    }

    /** True when the camera does not focus by itself: MF, or a lens without contacts (probe 0.2.1, A5000). */
    boolean isManualFocus() {
        if (demoMode || cam == null) return false;
        try {
            return "manual".equals(cam.getParameters().get("focus-mode"));
        } catch (Throwable t) {
            return false;
        }
    }

    boolean isMagnified() {
        return magAt >= 0;
    }

    /** How many times larger live view is, x 100; 0 when it is not, or the camera has not said. */
    int getMagFactor() {
        return magAt >= 0 ? magFactor : 0;
    }

    /** Next level, and after the last one back to the whole picture. False when this camera cannot magnify. */
    boolean cycleMagnify() {
        if (demoMode || camEx == null || cam == null || !previewing) return false;
        if (magLevels == null) readMagLevels();
        if (magLevels.length == 0) return false;
        if (magAt + 1 >= magLevels.length) {
            stopMagnify("after the last level");
            return true;
        }
        int next = magAt + 1;
        if (magAt < 0) {
            magX = 0;
            magY = 0;
        }
        // until the listener says: getPreviewMagnificationRatio(level)
        int ratio = magRatio(magLevels[next]);
        if (!setMagnification(magLevels[next])) return false;
        magAt = next;
        magFactor = Math.max(0, ratio);
        clampMag();
        magLog("asked level " + magLevels[next] + " (ratio " + ratio + ") at " + magX + "," + magY);
        if (listener != null) listener.onMagnifyChanged();
        return true;
    }

    /** Moves the magnified part half its own width or height; dx, dy are -1, 0 or 1. */
    void moveMagnify(int dx, int dy) {
        if (magAt < 0) return;
        int f = magFactor > 100 ? magFactor : 400;
        int step = Math.max(10, 100000 / f);
        int wasX = magX, wasY = magY;
        magX += dx * step;
        magY += dy * step;
        clampMag();
        if (magX == wasX && magY == wasY) return;
        if (!setMagnification(magLevels[magAt])) {
            magX = wasX;
            magY = wasY;
        }
    }

    /**
     * The position counts -1000..1000 from the middle, and the magnified part has to stay inside the picture:
     * at most 1000 - 1000 / factor from the middle.
     */
    private void clampMag() {
        int max = Math.max(0, 1000 - 100000 / (magFactor > 100 ? magFactor : 400));
        magX = Math.max(-max, Math.min(max, magX));
        magY = Math.max(-max, Math.min(max, magY));
    }

    void stopMagnify(String why) {
        if (magAt < 0 && !magOn) return;
        magAt = -1;
        magFactor = 0;
        magOn = false;
        if (camEx == null) return;
        boolean ok = invokeNoArg(camEx, "stopPreviewMagnification");
        magLog("stop (" + why + ")" + (ok ? "" : " FAILED"));
        if (listener != null) listener.onMagnifyChanged();
    }

    private boolean setMagnification(int level) {
        try {
            camEx.getClass().getMethod("setPreviewMagnification", int.class, android.util.Pair.class)
                    .invoke(camEx, level, new android.util.Pair<Integer, Integer>(magX, magY));
            return true;
        } catch (Throwable t) {
            magLog("setPreviewMagnification(" + level + ") failed: " + t);
            return false;
        }
    }

    private int magRatio(int level) {
        try {
            Object r = camEx.getClass().getMethod("getPreviewMagnificationRatio", int.class).invoke(camEx, level);
            return r instanceof Number ? ((Number) r).intValue() : -1;
        } catch (Throwable t) {
            return -1;
        }
    }

    private void readMagLevels() {
        int[] l = null;
        try {
            l = ExposureModel.parseIntList(cam.getParameters().get("prv-mag-values"));
        } catch (Throwable t) {
            magLog("levels unreadable: " + t);
        }
        magLevels = l != null ? l : new int[0];
        StringBuilder sb = new StringBuilder("levels");
        for (int i = 0; i < magLevels.length; i++) {
            sb.append(' ').append(magLevels[i]).append(" (ratio ").append(magRatio(magLevels[i])).append(')');
        }
        magLog(magLevels.length > 0 ? sb.toString() : "not offered by this camera");
    }

    void cancelTakePictureOnRelease() {
        if (demoMode || camEx == null || !pictureCalledSinceS2) return;
        pictureCalledSinceS2 = false;
        try {
            camEx.cancelTakePicture();
        } catch (Throwable t) {
            log.info("cancelTakePicture threw: " + t);
        }
    }

    /** Safely clears listeners, stops preview, verifies camera settings unchanged, and releases CameraEx. */
    void release(String reason) {
        if (demoMode) {
            demoMode = false;
            return;
        }
        if (camEx == null) return;
        long t0 = System.currentTimeMillis();
        endFocus();
        stopZoom(reason);
        try {
            stopMagnify(reason);
            clearCallbacks();
            if (pictureCalledSinceS2) {
                pictureCalledSinceS2 = false;
                try {
                    camEx.cancelTakePicture();
                } catch (Throwable ignored) {
                }
            }
            restoreExposure(reason);
            restoreDrive(reason);
            restoreZoomDrive(reason);
            // before readColorState, so the close check compares the camera's own format with itself
            restoreStorage(reason);
            restoreSelfTimer(reason);
            clearAfPoint();
            String endState = readColorState();
            if (initialColorState != null && !initialColorState.equals(endState)) {
                log.info("WARN settings changed (" + reason + "): start=" + initialColorState + " end=" + endState);
            }
            if (cam != null) {
                try {
                    if (previewing) cam.stopPreview();
                    cam.setPreviewDisplay(null);
                } catch (Throwable t) {
                    log.info("stopPreview/detach threw: " + t);
                }
            }
            camEx.release();
            log.info("camera released (" + reason + ") in " + (System.currentTimeMillis() - t0) + " ms");
        } catch (Throwable t) {
            log.info("camera release threw: " + t);
        } finally {
            ui.removeCallbacksAndMessages(null);
            camEx = null;
            cam = null;
            reviewControl = null;
            previewing = false;
            snapScene = null;
            snapIso = null;
            snapEv = null;
            expMode = ExposureModel.MODE_UNKNOWN;
        }
    }

    private void startPreviewIfReady() {
        if (cam == null || previewing || !surfaceReady) return;
        try {
            long t0 = System.currentTimeMillis();
            cam.setPreviewDisplay(holder);
            cam.startPreview();
            previewing = true;
            log.info("startPreview: " + (System.currentTimeMillis() - t0) + " ms");
        } catch (Throwable t) {
            log.info("startPreview failed: " + t);
            if (listener != null) listener.onCameraError("Live view failed: " + t.getMessage());
        }
    }

    private void recreateSurface() {
        surfaceReady = false;
        if (holder != null) {
            holder.removeCallback(this);
        }
        ViewParent vp = surfaceView.getParent();
        if (vp instanceof ViewGroup) {
            ViewGroup parent = (ViewGroup) vp;
            int idx = parent.indexOfChild(surfaceView);
            ViewGroup.LayoutParams lp = surfaceView.getLayoutParams();
            parent.removeView(surfaceView);
            SurfaceView fresh = new SurfaceView(parent.getContext());
            surfaceView = fresh;
            holder = fresh.getHolder();
            holder.addCallback(this);
            holder.setType(SurfaceHolder.SURFACE_TYPE_PUSH_BUFFERS);
            parent.addView(fresh, idx >= 0 ? idx : 0, lp);
            log.info("recreated SurfaceView for camera reopen");
        } else {
            surfaceView.setVisibility(View.GONE);
            surfaceView.setVisibility(View.VISIBLE);
        }
    }

    /** Drive mode read at open, e.g. "single" on the A5000 1.10 (probe 0.2.0); null when unreadable. */
    String getDriveMode() {
        return driveMode;
    }

    /**
     * A film camera takes one frame a press, so while M-Film has the camera it shoots in single drive.
     * In continuous drive one press made up to 15 files on the a6000 (#285), and on the a5100 (fw 3.10,
     * Sony #11) the screen went black, the camera grew hot and the app was closed before the burst was
     * written. The camera's own drive mode is put back in {@link #release}. When the camera refuses, the
     * drive alert and the burst wait of #285 still guard the roll.
     */
    private void forceSingleDrive() {
        driveRestore = null;
        if (driveMode == null || "single".equalsIgnoreCase(driveMode)) return;
        try {
            Camera.Parameters p = emptyParams();
            if (p == null) return;
            Object mod = modifier(p);
            if (mod == null) return;
            mod.getClass().getMethod("setDriveMode", String.class).invoke(mod, "single");
            if (!commit(p, "drive-mode=single (camera had " + driveMode + ")")) return;
            String now = readDriveMode();
            log.info("drive-mode now " + now + " (M-Film shoots one frame a press; " + driveMode
                    + " comes back when the app closes)");
            // #15 (A5000 opened in speed-prior-burst, then no shot was ever written): what else the camera
            // changed with the drive mode. Read only.
            try {
                log.info("drive-mode single: params changed since open:" + paramDiff(openParams, cam.getParameters().flatten()));
            } catch (Throwable t) {
                log.info("drive-mode single: params unreadable (" + t + ")");
            }
            if (now != null && "single".equalsIgnoreCase(now)) {
                driveRestore = driveMode;
                driveMode = now;
            }
        } catch (Throwable t) {
            log.info("WARN drive-mode single refused: " + t);
        }
    }

    /**
     * Sony #11 (a5100 fw 3.10): with the camera's self-timer at 2 s every takePicture() threw "takePicture
     * failed" (13 presses in one session), while Sony's own camera app shot normally. On Sony's menus the
     * self-timer is a drive mode, and a timed shot goes through CameraEx.startSelfTimerShutter(), which M-Film
     * does not use. So while M-Film has the camera the self-timer is off; the camera's own value comes back in
     * {@link #release}, like the drive mode.
     */
    private void forceNoSelfTimer() {
        selfTimerRestore = -1;
        try {
            Object now = modifier(cam.getParameters());
            if (now == null) return;
            int was = ((Integer) now.getClass().getMethod("getSelfTimer").invoke(now)).intValue();
            log.info("camera self-timer at open: " + was + " s");
            if (was == 0) return;
            Camera.Parameters p = emptyParams();
            Object mod = p != null ? modifier(p) : null;
            if (mod == null) return;
            mod.getClass().getMethod("setSelfTimer", int.class).invoke(mod, 0);
            if (!commit(p, "self-timer=0 (camera had " + was + " s)")) return;
            Object back = modifier(cam.getParameters());
            int after = back != null ? ((Integer) back.getClass().getMethod("getSelfTimer").invoke(back)).intValue() : -1;
            log.info("self-timer now " + after + " s (" + was + " s comes back when the app closes)");
            if (after == 0) selfTimerRestore = was;
        } catch (Throwable t) {
            log.info("WARN self-timer off refused: " + t);
        }
    }

    private void restoreSelfTimer(String reason) {
        int back = selfTimerRestore;
        selfTimerRestore = -1;
        if (back <= 0 || cam == null) return;
        try {
            Camera.Parameters p = emptyParams();
            Object mod = p != null ? modifier(p) : null;
            if (mod == null) return;
            mod.getClass().getMethod("setSelfTimer", int.class).invoke(mod, back);
            commit(p, null);
            log.info("self-timer restored (" + reason + "): " + back + " s");
        } catch (Throwable t) {
            log.info("WARN self-timer restore failed: " + t);
        }
    }

    private void restoreDrive(String reason) {
        String back = driveRestore;
        driveRestore = null;
        if (back == null || cam == null) return;
        try {
            Camera.Parameters p = emptyParams();
            Object mod = p != null ? modifier(p) : null;
            if (mod == null) return;
            mod.getClass().getMethod("setDriveMode", String.class).invoke(mod, back);
            commit(p, null);
            log.info("drive-mode restored (" + reason + "): " + readDriveMode() + " (wanted " + back + ")");
        } catch (Throwable t) {
            log.info("WARN drive-mode restore failed: " + t);
        }
    }

    /**
     * Sony #15 / Canon-repo #305 (A5000) and Sony #11 (a5100): every log with storage-fmt=raw (RAW only) ended
     * while SAVING, with no frame recorded and no Java crash, and a user reports RAW+JPG fixed it; RAW+JPG
     * shot 52 frames on our A5000. So while M-Film has the camera, RAW only becomes RAW+JPG (the ARW is still
     * written; the JPG is extra), when the camera lists rawjpeg. The camera's own format comes back in
     * {@link #release}. When the camera refuses, the app shows the RAW ONLY alert instead.
     */
    private void forceRawJpeg() {
        storageRestore = null;
        String fmt = getStorageFormat();
        if (!DcimScanner.isRawOnlyFormat(fmt)) return;
        String values = null;
        try {
            values = cam.getParameters().get("storage-fmt-values");
        } catch (Throwable t) {
            log.info("storage-fmt-values unreadable: " + t);
        }
        if (!DcimScanner.shouldSwitchToRawJpeg(fmt, values)) {
            log.info("WARN storage-fmt " + fmt + " kept: camera lists " + values + " (no rawjpeg)");
            return;
        }
        try {
            Camera.Parameters p = emptyParams();
            if (p == null) return;
            p.set("storage-fmt", "rawjpeg");
            if (!commit(p, "storage-fmt=rawjpeg (camera had " + fmt + ")")) return;
            String now = getStorageFormat();
            log.info("storage-fmt now " + now + " (RAW only ended every save in #15/#11; " + fmt
                    + " comes back when the app closes)");
            try {
                log.info("storage-fmt rawjpeg: params changed since open:" + paramDiff(openParams, cam.getParameters().flatten()));
            } catch (Throwable t) {
                log.info("storage-fmt rawjpeg: params unreadable (" + t + ")");
            }
            if ("rawjpeg".equalsIgnoreCase(now)) {
                storageRestore = fmt;
            } else {
                log.info("WARN storage-fmt switch did not hold: " + now);
            }
        } catch (Throwable t) {
            log.info("WARN storage-fmt rawjpeg refused: " + t);
        }
    }

    private void restoreStorage(String reason) {
        String back = storageRestore;
        storageRestore = null;
        if (back == null || cam == null) return;
        try {
            Camera.Parameters p = emptyParams();
            if (p == null) return;
            p.set("storage-fmt", back);
            commit(p, null);
            String now = null;
            try {
                now = cam.getParameters().get("storage-fmt");
            } catch (Throwable ignored) {
            }
            if (now != null && now.length() > 0) storageFmt = now;
            log.info("storage-fmt restored (" + reason + "): " + now + " (wanted " + back + ")");
        } catch (Throwable t) {
            log.info("WARN storage-fmt restore failed: " + t);
        }
    }

    private Object modifier(Camera.Parameters p) {
        if (camEx == null) return null;
        try {
            Method cm = findSingleArgMethod(camEx.getClass(), "createParametersModifier");
            return cm != null ? cm.invoke(camEx, p) : null;
        } catch (Throwable t) {
            return null;
        }
    }

    /** The camera's own AF area mode before M-Film moved the point; null when nothing to put back. */
    private String afRestoreMode;
    private boolean afLogged;

    /**
     * Settings > AF point = Movable: the camera's flexible spot, placed at x, y (-1000..1000 across the
     * picture, 0, 0 = the middle, the way Android counts focus areas). Sony's ParametersModifier has
     * setFocusAreaMode(FOCUS_AREA_MODE_FLEX_SPOT) and setFocusPoint(int, int) on the A5000 1.10 (API dump of
     * probe 0.2.1); the scale of its two numbers is not written anywhere we found, so the first call logs
     * what the camera reads back ("af point: ..."). The camera's own AF area comes back at release.
     */
    boolean setAfPoint(int x, int y) {
        if (demoMode || cam == null || camEx == null) return false;
        try {
            if (afRestoreMode == null) {
                Object now = modifier(cam.getParameters());
                Object was = now != null ? now.getClass().getMethod("getFocusAreaMode").invoke(now) : null;
                afRestoreMode = was != null ? was.toString() : null;
            }
            Camera.Parameters p = emptyParams();
            Object mod = p != null ? modifier(p) : null;
            if (mod == null) return false;
            Class<?> mc = mod.getClass();
            String flex = "flex-spot";
            try {
                Object f = mc.getField("FOCUS_AREA_MODE_FLEX_SPOT").get(null);
                if (f != null) flex = f.toString();
            } catch (Throwable ignored) {
                // older firmware: the value the A5000 lists in focus-area-type-values
            }
            mc.getMethod("setFocusAreaMode", String.class).invoke(mod, flex);
            mc.getMethod("setFocusPoint", int.class, int.class).invoke(mod, x, y);
            if (!commit(p, null)) return false;
            if (!afLogged) {
                afLogged = true;
                Camera.Parameters after = cam.getParameters();
                Object back = null;
                try {
                    Object m2 = modifier(after);
                    if (m2 != null) back = m2.getClass().getMethod("getFocusPoint").invoke(m2);
                } catch (Throwable ignored) {
                    // no readback on this firmware
                }
                log.info("af point: asked " + x + "," + y + " mode=" + flex + " (was " + afRestoreMode + ") -> point="
                        + (back instanceof android.util.Pair ? ((android.util.Pair<?, ?>) back).first + ","
                        + ((android.util.Pair<?, ?>) back).second : String.valueOf(back))
                        + " focus-area-type=" + after.get("focus-area-type") + " focus-point-x=" + after.get("focus-point-x")
                        + " focus-point-y=" + after.get("focus-point-y") + " focus-point-index=" + after.get("focus-point-index"));
            }
            return true;
        } catch (Throwable t) {
            log.info("WARN af point refused: " + t);
            return false;
        }
    }

    /** Settings > AF point back to Camera: the camera's own AF area again. */
    void clearAfPoint() {
        String back = afRestoreMode;
        afRestoreMode = null;
        if (back == null || cam == null || camEx == null) return;
        try {
            Camera.Parameters p = emptyParams();
            Object mod = p != null ? modifier(p) : null;
            if (mod == null) return;
            mod.getClass().getMethod("setFocusAreaMode", String.class).invoke(mod, back);
            commit(p, "focus-area mode back to " + back);
        } catch (Throwable t) {
            log.info("WARN af area restore failed: " + t);
        }
    }

    /** ParametersModifier.getDriveMode() (DRIVE_MODE_SINGLE / BURST / SPEED_PRIOR_BURST / BRACKET). */
    private String readDriveMode() {
        if (camEx == null || cam == null) return null;
        try {
            Method cm = findSingleArgMethod(camEx.getClass(), "createParametersModifier");
            if (cm == null) return null;
            Object mod = cm.invoke(camEx, cam.getParameters());
            if (mod == null) return null;
            Object v = mod.getClass().getMethod("getDriveMode").invoke(mod);
            return v != null ? v.toString() : null;
        } catch (Throwable t) {
            return null;
        }
    }
    /**
     * #15: the camera's drive, format, flash and burst settings right before takePicture(), read from one
     * getParameters() (nothing is changed), for the "shot: press" line.
     */
    String readPressState() {
        if (demoMode) return "demo";
        if (cam == null) return "camera closed";
        try {
            Camera.Parameters p = cam.getParameters();
            String drive = null;
            try {
                Method cm = camEx != null ? findSingleArgMethod(camEx.getClass(), "createParametersModifier") : null;
                Object mod = cm != null ? cm.invoke(camEx, p) : null;
                Object v = mod != null ? mod.getClass().getMethod("getDriveMode").invoke(mod) : null;
                if (v != null) drive = v.toString();
            } catch (Throwable ignored) {
                // unreadable on this body
            }
            return "drive=" + (drive != null ? drive : "unreadable") + " p.drive-mode=" + p.get("drive-mode")
                    + " storage-fmt=" + p.get("storage-fmt") + " flash-mode=" + p.get("flash-mode")
                    + " burst-speed=" + p.get("burst-drive-speed") + " burst-n=" + p.get("num-of-burst-picture")
                    + " burst-release=" + p.get("burst-drive-button-release-behave")
                    + " self-timer=" + p.get("self-timer") + " focus-mode=" + p.get("focus-mode")
                    + " af-mode=" + p.get("af-mode") + " long-nr=" + p.get("long-exposure-nr");
        } catch (Throwable t) {
            return "unreadable: " + t;
        }
    }

    String readColorState() {
        if (cam == null) return "camera closed";
        try {
            Camera.Parameters p = cam.getParameters();
            return "color-space=" + p.get("color-space")
                    + " storage-fmt=" + p.get("storage-fmt")
                    + " color-mode=" + p.get("color-mode")
                    + " picture-effect=" + p.get("picture-effect")
                    + " flash-mode=" + p.get("flash-mode") + " (" + p.get("flash-mode-values") + ")";
        } catch (Throwable t) {
            return "unreadable: " + t;
        }
    }

    public void surfaceCreated(SurfaceHolder h) {
        if (h != holder) return;
        surfaceReady = true;
        if (cam != null && !previewing) startPreviewIfReady();
    }

    public void surfaceChanged(SurfaceHolder h, int format, int width, int height) {
        // fixed 640x480 landscape surface
    }

    public void surfaceDestroyed(SurfaceHolder h) {
        if (h != holder) return;
        surfaceReady = false;
        if (cam != null && previewing) {
            try {
                cam.stopPreview();
            } catch (Throwable ignored) {
            }
            previewing = false;
        }
    }
}
