package app.mfilm.sony.app;

import java.lang.reflect.Method;
import java.util.Locale;

import app.mfilm.sony.roll.DisplayShape;

/**
 * Which Sony body M-Film runs on, read from the firmware (com.sony.scalar.sysutil.ScalarProperties, the
 * same keys probe 0.1.0 logged on the A5000: model.name, version.platform), and which display shows the
 * app (com.sony.scalar.hardware.avio.DisplayManager: getActiveDevice, getDeviceInfo().aspect/res_w/res_h).
 * Sony's classes are reached by reflection, so the app also runs where they are missing.
 *
 * SUPPORTED lists the bodies M-Film is made for: the A5000 and a6000 (tried on the camera), the other
 * APS-C bodies of the same family (a5100, a6300, a6500), the full-frame a7 bodies, the RX compacts and
 * NEX-5R/5T/6 that run PlayMemories Camera Apps, and the HX/WX zooms that shoot JPEG only. Each has its
 * own colour matrix (core CameraColor) and its screens are laid out for its display (DisplayWatch). Any other model
 * still runs, with a warning once at start.
 */
final class CameraBody {
    static final String[] SUPPORTED = {
        "ILCE-5000", "ILCE-5100", "ILCE-6000", "ILCE-6300", "ILCE-6500",
        "ILCE-7", "ILCE-7R", "ILCE-7S", "ILCE-7M2", "ILCE-7RM2", "ILCE-7SM2",
        "DSC-RX100M3", "DSC-RX100M4", "DSC-RX100M5", "DSC-RX10M2", "DSC-RX10M3", "DSC-RX1RM2",
        "NEX-5R", "NEX-5T", "NEX-6",
        "DSC-HX60", "DSC-HX60V", "DSC-HX90", "DSC-HX90V", "DSC-HX400", "DSC-HX400V", "DSC-WX500",
    };
    /**
     * Bodies an owner has shot rolls with on a real camera: this version is full (not Beta) on them. Same list as
     * -Tested in tools/build_app.ps1, TESTED in .github/workflows/publish.yml and CAMERAS in the installer.
     */
    static final String[] TESTED = {
        "ILCE-5000", "ILCE-5100", "ILCE-6000", "ILCE-6300", "ILCE-6500", "ILCE-7M2", "NEX-5R",
        "DSC-RX100M4", "DSC-HX90V",
    };
    /** Bodies without RAW: frames are kept from their JPEGs and the darkroom develops those. */
    static final String[] JPEG_ONLY = {
        "DSC-HX60", "DSC-HX60V", "DSC-HX90", "DSC-HX90V", "DSC-HX400", "DSC-HX400V", "DSC-WX500",
    };

    /**
     * Bodies whose rear LCD is 4:3 (Sony's specifications; DPReview for the a7 family's 640 x 480 RGBW panel).
     * The others in SUPPORTED have the 16:9 one. Used where the firmware does not report the display's shape.
     */
    static final String[] LCD_4_3 = {"ILCE-7", "DSC-RX", "DSC-HX", "DSC-WX"};

    final String model;
    final String platform;
    final String firmware;
    /** "PANEL", "FINDER", "HDMI" ... or "?" when the firmware does not say. */
    final String display;
    /** DisplayManager aspect: 1 = 3:2, 2 = 16:9, 3 = 4:3; 0 when unknown. */
    final int displayAspect;
    final int displayW;
    final int displayH;

    private CameraBody(String model, String platform, String firmware, String display, int aspect, int w, int h) {
        this.model = model;
        this.platform = platform;
        this.firmware = firmware;
        this.display = display;
        this.displayAspect = aspect;
        this.displayW = w;
        this.displayH = h;
    }

    static CameraBody read() {
        String model = scalar("model.name");
        String platform = scalar("version.platform");
        String firmware = "?";
        try {
            Class<?> c = Class.forName("com.sony.scalar.sysutil.ScalarProperties");
            firmware = String.valueOf(c.getMethod("getFirmwareVersion").invoke(null));
        } catch (Throwable ignored) {
            // not a Sony camera
        }
        String display = "?";
        int aspect = 0, w = 0, h = 0;
        Object dm = null;
        try {
            Class<?> c = Class.forName("com.sony.scalar.hardware.avio.DisplayManager");
            dm = c.newInstance();
            Object id = c.getMethod("getActiveDevice").invoke(dm);
            if (id != null) {
                display = String.valueOf(id).replace("DEVICE_ID_", "");
                Object info = c.getMethod("getDeviceInfo", String.class).invoke(dm, id);
                if (info != null) {
                    aspect = info.getClass().getField("aspect").getInt(info);
                    w = info.getClass().getField("res_w").getInt(info);
                    h = info.getClass().getField("res_h").getInt(info);
                }
            }
        } catch (Throwable ignored) {
            // older firmware or not a Sony camera: the log says "?"
        } finally {
            if (dm != null) {
                try {
                    dm.getClass().getMethod("finish").invoke(dm);
                } catch (Throwable ignored) {
                    // no finish() on this firmware
                }
            }
        }
        return new CameraBody(model, platform, firmware, display, aspect, w, h);
    }

    boolean supported() {
        String m = model.trim().toUpperCase(Locale.US);
        for (String s : SUPPORTED) {
            if (s.equals(m)) return true;
        }
        return false;
    }

    /** True on the bodies in JPEG_ONLY, which have no RAW to shoot. */
    boolean jpegOnlyBody() {
        String m = model.trim().toUpperCase(Locale.US);
        for (String s : JPEG_ONLY) {
            if (s.equals(m)) return true;
        }
        return false;
    }

    /** The rear LCD's physical width / height as known for this body: 4:3 or 16:9. */
    float panelAspect() {
        String m = model.trim().toUpperCase(Locale.US);
        for (String s : LCD_4_3) {
            if (m.startsWith(s)) return DisplayShape.FOUR_THIRDS;
        }
        return DisplayShape.WIDE;
    }

    /** True on the bodies in TESTED: Settings > About shows the version without "Beta". */
    boolean tested() {
        String m = model.trim().toUpperCase(Locale.US);
        for (String s : TESTED) {
            if (s.equals(m)) return true;
        }
        return false;
    }

    /**
     * False only on the A5000, whose 14 keys were all read on the camera (one wheel, no C1-C3, AEL or Fn):
     * there the custom control rows are left out of Settings. Every other body shows them.
     */
    boolean hasCustomControls() {
        return !"ILCE-5000".equals(model.trim().toUpperCase(Locale.US));
    }

    /** Short form for Settings > About, e.g. "ILCE-6000 fw 3.21". */
    String about() {
        return model + " fw " + firmware;
    }

    /** One line for MFILM.LOG. */
    String describe() {
        return "camera: model=" + model + " platform=" + platform + " firmware=" + firmware
                + " supported=" + supported() + " tested=" + tested() + " display=" + display + " aspect=" + displayAspect
                + " (1 3:2, 2 16:9, 3 4:3) res=" + displayW + "x" + displayH;
    }

    /**
     * The processor's feature list from /proc/cpuinfo (e.g. "swp half thumb fastmult vfp edsp vfpv3 vfpv3d16"),
     * or "?". Native code must not use NEON unless "neon" is in it: on the a6500 a NEON instruction reboots the
     * camera.
     */
    static String cpuFeatures() {
        java.io.BufferedReader r = null;
        try {
            r = new java.io.BufferedReader(new java.io.FileReader("/proc/cpuinfo"), 1024);
            String line;
            String part = "?";
            String feat = "?";
            while ((line = r.readLine()) != null) {
                int c = line.indexOf(':');
                if (c < 0) continue;
                String k = line.substring(0, c).trim();
                if ("Features".equals(k) && "?".equals(feat)) feat = line.substring(c + 1).trim();
                if ("CPU part".equals(k) && "?".equals(part)) part = line.substring(c + 1).trim();
            }
            return feat + " (part " + part + ")";
        } catch (java.io.IOException e) {
            return "?";
        } catch (RuntimeException e) {
            return "?";
        } finally {
            if (r != null) {
                try {
                    r.close();
                } catch (java.io.IOException ignored) {
                    // nothing to do
                }
            }
        }
    }

    private static String scalar(String key) {
        try {
            Class<?> c = Class.forName("com.sony.scalar.sysutil.ScalarProperties");
            Method m = c.getMethod("getString", String.class);
            Object v = m.invoke(null, key);
            return v == null ? "?" : String.valueOf(v);
        } catch (Throwable e) {
            return "?";
        }
    }
}
