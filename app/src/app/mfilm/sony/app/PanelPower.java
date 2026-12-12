package app.mfilm.sony.app;

import android.app.Activity;
import android.view.WindowManager;

import java.lang.reflect.Method;

import app.mfilm.sony.roll.AppLogger;

/**
 * Resting the screen while the darkroom works, to spare the battery: first dimmed, then off.
 *
 * DIM asks Android for the lowest backlight (the window's screenBrightness); the developing screen also
 * goes nearly black. OFF switches the camera's display output away from the panel, through Sony's own
 * com.sony.scalar.hardware.avio.DisplayManager (the way open-source time-lapse apps for these cameras
 * turn the screen off between shots). Sony's class is reached by reflection, so the app also runs where
 * it is missing; what worked is written to MFILM.LOG. on() must be called before the app pauses.
 */
final class PanelPower {
    static final int ON = 0;
    static final int DIM = 1;
    static final int OFF = 2;

    private final Activity a;
    private final AppLogger log;
    private Object manager;
    private Method switchTo;
    private String idPanel;
    private String idNone;
    private boolean unavailable;
    private int level = ON;

    PanelPower(Activity activity, AppLogger logger) {
        a = activity;
        log = logger;
    }

    int level() {
        return level;
    }

    /** Goes to level; returns the level the screen is really at (OFF falls back to DIM where it cannot be had). */
    int set(int want) {
        if (want == level) return level;
        if (want == OFF) {
            if (level == ON) brightness(0.02f);
            if (!panel(false)) want = DIM;
        } else {
            if (level == OFF) panel(true);
            brightness(want == DIM ? 0.02f : WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE);
        }
        level = want;
        return level;
    }

    /** Back to a lit screen, and Sony's display manager given back. Safe to call at any time. */
    void on() {
        set(ON);
        if (manager != null) {
            try {
                manager.getClass().getMethod("finish").invoke(manager);
            } catch (Throwable ignored) {
                // older firmware without finish()
            }
            manager = null;
            switchTo = null;
        }
    }

    private void brightness(float v) {
        try {
            WindowManager.LayoutParams lp = a.getWindow().getAttributes();
            lp.screenBrightness = v;
            a.getWindow().setAttributes(lp);
        } catch (Throwable t) {
            if (log != null) log.info("WARN screen brightness: " + t);
        }
    }

    private boolean panel(boolean on) {
        return panel(on, true);
    }

    private boolean panel(boolean on, boolean retry) {
        if (unavailable) return false;
        try {
            if (manager == null) {
                Class<?> c = Class.forName("com.sony.scalar.hardware.avio.DisplayManager");
                idPanel = (String) c.getField("DEVICE_ID_PANEL").get(null);
                idNone = (String) c.getField("DEVICE_ID_NONE").get(null);
                switchTo = c.getMethod("switchDisplayOutputTo", String.class);
                manager = c.newInstance();
            }
            switchTo.invoke(manager, on ? idPanel : idNone);
            if (log != null) log.info("screen: panel " + (on ? "on" : "off"));
            return true;
        } catch (Throwable t) {
            // not a Sony camera, or a firmware without it: only dimming is to be had
            if (!on) {
                unavailable = true;
                if (log != null) log.info("WARN screen: cannot switch the panel off: " + t);
            } else {
                if (log != null) log.info("WARN screen: panel on failed: " + t);
                if (manager != null && retry) {
                    // once more, and once only, with a fresh display manager: a dark screen must not stay dark
                    manager = null;
                    return panel(true, false);
                }
            }
            return false;
        }
    }
}
