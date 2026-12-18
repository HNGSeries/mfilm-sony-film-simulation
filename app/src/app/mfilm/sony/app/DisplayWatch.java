package app.mfilm.sony.app;

import android.os.Handler;
import android.os.SystemClock;

import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.Locale;

import app.mfilm.sony.roll.AppLogger;
import app.mfilm.sony.roll.DisplayShape;

/**
 * #285: which display shows the app (rear panel or the EVF the eye sensor switches to) and what shape it
 * has, read from Sony's com.sony.scalar.hardware.avio.DisplayManager by reflection: getActiveDevice,
 * getDeviceInfo(id).aspect/res_w/res_h, and setDisplayStatusListener for the switch (as ma1co's
 * OpenMemories-Framework does). The screens are laid out for the panel; on the finder, when its reported
 * aspect differs, the listener gets a squeeze (DisplayShape.fix) for M-Film's own screens. Every change is
 * written to MFILM.LOG. Where a call is missing nothing changes. stop() must be called before the app pauses.
 */
final class DisplayWatch {
    interface Listener {
        void displayFix(float x, float y);
    }

    private static final String DM = "com.sony.scalar.hardware.avio.DisplayManager";
    private static final String[] ASPECT_FIELDS = {
        "ASPECT_RATIO_3_2", "ASPECT_RATIO_4_3", "ASPECT_RATIO_5_3", "ASPECT_RATIO_11_9", "ASPECT_RATIO_16_9"
    };
    private static final String[] ASPECT_NAMES = {"3:2", "4:3", "5:3", "11:9", "16:9"};
    private static final float[] ASPECT_VALUES = {3f / 2f, 4f / 3f, 5f / 3f, 11f / 9f, 16f / 9f};
    /** Without switch events the display is looked at on a key press, at most this often. */
    private static final long POLL_MS = 700L;

    private final AppLogger log;
    private final Handler ui;
    private final Listener listener;
    private Class<?> cls;
    private Method getActive;
    private Method getInfo;
    private String idPanel;
    private String idFinder;
    private int[] aspectCodes;
    private Object manager;
    private boolean listening;
    private boolean unavailable;
    private long lastPollMs;
    private String lastLine;
    /** Display lines written to MFILM.LOG, so an eye sensor going back and forth cannot fill it. */
    private int logged;
    private float fixX = 1f;
    private float fixY = 1f;

    private final Runnable checkTask = new Runnable() {
        public void run() {
            check("switch");
        }
    };

    DisplayWatch(AppLogger log, Handler ui, Listener listener) {
        this.log = log;
        this.ui = ui;
        this.listener = listener;
    }

    /** Takes Sony's display manager and looks at the display now. */
    void start() {
        if (unavailable || manager != null) return;
        try {
            if (cls == null) {
                cls = Class.forName(DM);
                getActive = cls.getMethod("getActiveDevice");
                getInfo = cls.getMethod("getDeviceInfo", String.class);
                idPanel = constant("DEVICE_ID_PANEL");
                idFinder = constant("DEVICE_ID_FINDER");
                aspectCodes = new int[ASPECT_FIELDS.length];
                for (int i = 0; i < ASPECT_FIELDS.length; i++) {
                    try {
                        aspectCodes[i] = cls.getField(ASPECT_FIELDS[i]).getInt(null);
                    } catch (Throwable t) {
                        aspectCodes[i] = Integer.MIN_VALUE;
                    }
                }
            }
            manager = cls.newInstance();
        } catch (Throwable t) {
            unavailable = true;
            log.info("WARN display watch: unavailable: " + t);
            return;
        }
        listening = false;
        try {
            Class<?> lc = Class.forName(DM + "$DisplayEventListener");
            Object proxy = Proxy.newProxyInstance(lc.getClassLoader(), new Class<?>[] {lc}, new InvocationHandler() {
                public Object invoke(Object p, Method m, Object[] args) {
                    String n = m.getName();
                    if ("hashCode".equals(n)) return Integer.valueOf(System.identityHashCode(p));
                    if ("equals".equals(n)) return Boolean.valueOf(args != null && args.length == 1 && args[0] == p);
                    if ("toString".equals(n)) return "MFilmDisplayWatch";
                    ui.post(checkTask);     // any display event: look again (on the UI thread)
                    return null;
                }
            });
            cls.getMethod("setDisplayStatusListener", lc).invoke(manager, proxy);
            listening = true;
        } catch (Throwable t) {
            log.info("WARN display watch: no switch events, looked at on keys: " + t);
        }
        check("start");
    }

    /** Gives the display manager back. Safe to call at any time. */
    void stop() {
        ui.removeCallbacks(checkTask);
        if (manager == null) return;
        if (listening) {
            try {
                cls.getMethod("releaseDisplayStatusListener").invoke(manager);
            } catch (Throwable ignored) {
                // older firmware without it
            }
        }
        try {
            cls.getMethod("finish").invoke(manager);
        } catch (Throwable ignored) {
            // older firmware without finish()
        }
        manager = null;
        listening = false;
    }

    /** A key was pressed: without switch events, the display is looked at again now and then. */
    void poll() {
        if (manager == null || listening) return;
        long now = SystemClock.uptimeMillis();
        if (now - lastPollMs < POLL_MS) return;
        lastPollMs = now;
        check("key");
    }

    private void check(String why) {
        if (manager == null) return;
        String dev;
        try {
            dev = String.valueOf(getActive.invoke(manager));
        } catch (Throwable t) {
            log.info("WARN display watch: active device: " + t);
            return;
        }
        int[] info = info(dev);
        int[] panel = info(idPanel);
        float aspect = DisplayShape.aspectOf(info[0], aspectCodes, ASPECT_VALUES);
        float panelAspect = DisplayShape.aspectOf(panel[0], aspectCodes, ASPECT_VALUES);
        boolean finder = idFinder != null ? idFinder.equals(dev) : dev.toUpperCase(Locale.US).contains("FINDER");
        float[] f = finder ? DisplayShape.fix(aspect, panelAspect) : new float[] {1f, 1f};
        String line = "display: " + dev.replace("DEVICE_ID_", "") + " aspect=" + info[0] + " (" + name(info[0])
                + ") res=" + info[1] + "x" + info[2] + ", panel aspect=" + panel[0] + " (" + name(panel[0])
                + ") -> screens x" + fmt(f[0]) + " y" + fmt(f[1]);
        if (!line.equals(lastLine)) {
            lastLine = line;
            if (logged < 40) {
                logged++;
                log.info(line + " (" + why + ")" + (logged == 40 ? " (no more display lines)" : ""));
            }
        }
        if (f[0] != fixX || f[1] != fixY) {
            fixX = f[0];
            fixY = f[1];
            listener.displayFix(fixX, fixY);
        }
    }

    /** {aspect code, res_w, res_h} of a device, -1 where the firmware does not say. */
    private int[] info(String id) {
        int[] r = {-1, -1, -1};
        if (id == null) return r;
        try {
            Object i = getInfo.invoke(manager, id);
            if (i != null) {
                r[0] = i.getClass().getField("aspect").getInt(i);
                r[1] = i.getClass().getField("res_w").getInt(i);
                r[2] = i.getClass().getField("res_h").getInt(i);
            }
        } catch (Throwable ignored) {
            // no information for this device (NONE, or an older firmware)
        }
        return r;
    }

    private String constant(String field) {
        try {
            return (String) cls.getField(field).get(null);
        } catch (Throwable t) {
            return null;
        }
    }

    private String name(int code) {
        for (int i = 0; i < aspectCodes.length; i++) {
            if (aspectCodes[i] == code && code != Integer.MIN_VALUE) return ASPECT_NAMES[i];
        }
        return "?";
    }

    private static String fmt(float v) {
        return String.format(Locale.US, "%.3f", v);
    }
}
