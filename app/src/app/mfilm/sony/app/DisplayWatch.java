package app.mfilm.sony.app;

import android.os.Handler;
import android.os.SystemClock;

import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.HashSet;

import app.mfilm.sony.roll.AppLogger;
import app.mfilm.sony.roll.DisplayShape;

/**
 * #285: which display shows the app (rear panel or the EVF the eye sensor switches to) and what shape it
 * has, read from Sony's com.sony.scalar.hardware.avio.DisplayManager by reflection: getActiveDevice,
 * getDeviceInfo(id).aspect/res_w/res_h, and setDisplayStatusListener for the switch (as ma1co's
 * OpenMemories-Framework does). The listener gets the display's physical aspect, which M-Film's screens are then
 * laid out for (DisplayShape). Every change is written to MFILM.LOG. Where the firmware does not say, the body's
 * own LCD shape (CameraBody.panelAspect) is used. stop() must be called before the app pauses.
 */
final class DisplayWatch {
    interface Listener {
        void displayAspect(float aspect);

        /** {left, top, right, bottom} of live view in framebuffer pixels, or null when the firmware does not say. */
        void videoRect(int[] rect);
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
    /** The body's own LCD shape, for a firmware that does not report it. */
    private final float bodyPanel;
    private Class<?> cls;
    private Method getActive;
    private Method getInfo;
    private String idPanel;
    private String idFinder;
    private int[] aspectCodes;
    /** getDisplayedVideoRect(): where live view lies on the display (BetterManual places its grid with it). */
    private Method getVideoRect;
    private int[] shownRect;
    private boolean finder;
    private Object manager;
    private boolean listening;
    private boolean unavailable;
    private long lastPollMs;
    private String lastLine;
    private boolean finderLogged;
    /** Display lines written to MFILM.LOG (each once), so an eye sensor going back and forth cannot fill it. */
    private final HashSet<String> seen = new HashSet<String>();
    private static final int MAX_LINES = 40;
    private float shownAspect;
    /** #293: every switch between panel and finder gets one short numbered line, at most this many. */
    private static final int MAX_SWITCH_LINES = 30;
    private String lastDev;
    private int switches;

    private final Runnable checkTask = new Runnable() {
        public void run() {
            check("switch");
        }
    };

    DisplayWatch(AppLogger log, Handler ui, float bodyPanel, Listener listener) {
        this.log = log;
        this.ui = ui;
        this.listener = listener;
        this.bodyPanel = bodyPanel;
    }

    /** Takes Sony's display manager and looks at the display now. */
    void start() {
        if (unavailable || manager != null) return;
        try {
            if (cls == null) {
                cls = Class.forName(DM);
                getActive = cls.getMethod("getActiveDevice");
                getInfo = cls.getMethod("getDeviceInfo", String.class);
                try {
                    getVideoRect = cls.getMethod("getDisplayedVideoRect");
                } catch (Throwable t) {
                    log.info("display: no getDisplayedVideoRect: " + t);
                }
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
            setAspect(bodyPanel);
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
                    ui.removeCallbacks(checkTask);
                    ui.post(checkTask);     // any display event: look again (on the UI thread)
                    return zero(m.getReturnType());
                }
            });
            cls.getMethod("setDisplayStatusListener", lc).invoke(manager, proxy);
            listening = true;
        } catch (Throwable t) {
            log.info("WARN display watch: no switch events: " + t);
        }
        if (idFinder != null && !finderLogged) {
            // what the finder reports, even if the eye sensor never switches while the app runs
            finderLogged = true;
            int[] fi = info(idFinder);
            log.info("display: FINDER reports aspect=" + fi[0] + " (" + name(fi[0]) + ") res=" + fi[1] + "x" + fi[2]
                    + (listening ? " (switch events on)" : " (no switch events)"));
        }
        check("start");
    }

    /** What a proxy method that is not hashCode/equals/toString gives back: nothing, or a primitive's zero. */
    private static Object zero(Class<?> t) {
        if (t == null || !t.isPrimitive() || t == Void.TYPE) return null;
        if (t == Boolean.TYPE) return Boolean.FALSE;
        if (t == Character.TYPE) return Character.valueOf((char) 0);
        if (t == Byte.TYPE) return Byte.valueOf((byte) 0);
        if (t == Short.TYPE) return Short.valueOf((short) 0);
        if (t == Integer.TYPE) return Integer.valueOf(0);
        if (t == Long.TYPE) return Long.valueOf(0L);
        if (t == Float.TYPE) return Float.valueOf(0f);
        return Double.valueOf(0d);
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

    /** A key was pressed: the display is looked at again now and then, also in case a switch event is missed. */
    void poll() {
        if (manager == null) return;
        long now = SystemClock.uptimeMillis();
        if (now - lastPollMs < POLL_MS) return;
        lastPollMs = now;
        check("key");
    }

    /** Live view has started: only now does the firmware know where it is. */
    void liveViewStarted() {
        ui.removeCallbacks(checkTask);
        ui.post(checkTask);
    }

    /** True while the app is seen in the electronic viewfinder. */
    boolean onFinder() {
        return finder;
    }

    private int[] videoRect() {
        if (getVideoRect == null) return null;
        try {
            Object r = getVideoRect.invoke(manager);
            if (r == null) return null;
            Class<?> k = r.getClass();
            return new int[] {k.getField("pxLeft").getInt(r), k.getField("pxTop").getInt(r),
                k.getField("pxRight").getInt(r), k.getField("pxBottom").getInt(r)};
        } catch (Throwable t) {
            log.info("WARN display: getDisplayedVideoRect: " + t);
            getVideoRect = null;     // once is enough
            return null;
        }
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
        float reported = DisplayShape.aspectOf(info[0], aspectCodes, ASPECT_VALUES);
        float aspect = DisplayShape.choose(reported, idFinder != null && idFinder.equals(dev), bodyPanel);
        String line = "display: " + dev.replace("DEVICE_ID_", "") + " aspect=" + info[0] + " (" + name(info[0])
                + ") res=" + info[1] + "x" + info[2] + ", panel aspect=" + panel[0] + " (" + name(panel[0])
                + ") -> layout " + (int) DisplayShape.BASE_W + "x" + Math.round(DisplayShape.layoutHeight(aspect))
                + (reported > 0f ? "" : " (aspect from the body list)");
        if (!line.equals(lastLine)) {
            lastLine = line;
            // each different line once: an eye sensor going back and forth adds nothing new
            if (seen.size() < MAX_LINES && seen.add(line)) {
                log.info(line + " (" + why + ")" + (seen.size() == MAX_LINES ? " (no more display lines)" : ""));
            }
        }
        // #293: the full line above is written once, so a switch back would not show; a short numbered line
        // for every switch tells which display a touch or a shot was on
        String shortDev = dev.replace("DEVICE_ID_", "");
        if (lastDev != null && !shortDev.equals(lastDev)) {
            switches++;
            if (switches <= MAX_SWITCH_LINES) {
                log.info("display: switch -> " + shortDev + " #" + switches + " (" + why + ")"
                        + (switches == MAX_SWITCH_LINES ? " (no more switch lines)" : ""));
            }
        }
        lastDev = shortDev;
        finder = idFinder != null && idFinder.equals(dev);
        int[] rect = videoRect();
        boolean moved = !java.util.Arrays.equals(rect, shownRect);
        if (moved) {
            shownRect = rect;
            String r = "display: " + shortDev + " live view rect="
                    + (rect == null ? "none" : rect[0] + "," + rect[1] + "-" + rect[2] + "," + rect[3]);
            if (seen.size() < MAX_LINES && seen.add(r)) log.info(r + " (" + why + ")");
        }
        setAspect(aspect);
        if (moved) listener.videoRect(rect);
    }

    private void setAspect(float aspect) {
        if (aspect == shownAspect) return;
        shownAspect = aspect;
        listener.displayAspect(aspect);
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
}
