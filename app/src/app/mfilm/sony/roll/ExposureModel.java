package app.mfilm.sony.roll;

import java.util.Locale;

/**
 * Pure-Java exposure-control rules for the M-Film 0.3.1 shooting HUD (no Android or Sony classes,
 * so every rule is unit-tested on the PC JDK).
 *
 * Mode cycle on the MOVIE key: M -> A -> S -> P -> M.
 * Slots: SS, F, ISO, EV. Adjustable slots per mode:
 *   M: SS, F, ISO      A: F, ISO, EV      S: SS, ISO, EV      P: ISO, EV
 * F is skipped whenever the lens reports aperture=0 (manual / adapted lens, verified on A5000 probe 0.2.1).
 *
 * Camera parameter values verified on A5000 fw 1.10 (probe 0.2.1 PARAMS.TXT):
 *   scene-mode-values=program-auto,aperture-priority,shutter-speed,manual-exposure,...
 *   iso-sensitivity-values=0,100,...,16000 (0 = AUTO)
 *   exposure-compensation -9..9, step 0.33333 (1/3 EV)
 */
public final class ExposureModel {
    public static final int MODE_UNKNOWN = -1;
    public static final int MODE_M = 0;
    public static final int MODE_A = 1;
    public static final int MODE_S = 2;
    public static final int MODE_P = 3;

    public static final int SLOT_NONE = -1;
    public static final int SLOT_SS = 0;
    public static final int SLOT_F = 1;
    public static final int SLOT_ISO = 2;
    public static final int SLOT_EV = 3;
    public static final int SLOT_COUNT = 4;

    public static final String[] MODE_LETTERS = {"M", "A", "S", "P"};
    public static final String[] MODE_NAMES = {"MANUAL", "APERTURE", "SHUTTER", "PROGRAM"};
    /** Sony scene-mode strings, index = MODE_*. Matches CameraEx.ParametersModifier SCENE_MODE_* values seen in probe. */
    public static final String[] SCENE_MODES = {"manual-exposure", "aperture-priority", "shutter-speed", "program-auto"};

    /** Verified A5000 ISO list; used only when the camera does not report iso-sensitivity-values. */
    public static final int[] DEFAULT_ISO_VALUES = {
        0, 100, 125, 160, 200, 250, 320, 400, 500, 640, 800, 1000, 1250,
        1600, 2000, 2500, 3200, 4000, 5000, 6400, 8000, 10000, 12800, 16000
    };

    private static final boolean[][] SLOTS = {
        // SS     F      ISO    EV
        {true,  true,  true,  false}, // M
        {false, true,  true,  true},  // A
        {true,  false, true,  true},  // S
        {false, false, true,  true},  // P
    };

    private ExposureModel() {}

    public static int nextMode(int mode) {
        if (mode < MODE_M || mode > MODE_P) return MODE_M;
        return (mode + 1) % 4;
    }

    public static int modeFromSceneMode(String scene) {
        if (scene == null) return MODE_UNKNOWN;
        for (int i = 0; i < SCENE_MODES.length; i++) {
            if (SCENE_MODES[i].equals(scene.trim())) return i;
        }
        return MODE_UNKNOWN;
    }

    public static int modeFromLetter(String s) {
        if (s == null) return MODE_UNKNOWN;
        for (int i = 0; i < MODE_LETTERS.length; i++) {
            if (MODE_LETTERS[i].equals(s.trim())) return i;
        }
        return MODE_UNKNOWN;
    }

    public static String letter(int mode) {
        return (mode >= MODE_M && mode <= MODE_P) ? MODE_LETTERS[mode] : "-";
    }

    public static String modeToast(int mode) {
        if (mode < MODE_M || mode > MODE_P) return Lang.f("MODE: {0}", "--");
        return Lang.f("MODE: {0}", MODE_LETTERS[mode] + " · " + Lang.t(MODE_NAMES[mode]));
    }

    public static boolean slotAvailable(int mode, int slot, boolean apertureKnown) {
        if (mode < MODE_M || mode > MODE_P || slot < 0 || slot >= SLOT_COUNT) return false;
        if (slot == SLOT_F && !apertureKnown) return false;
        return SLOTS[mode][slot];
    }

    /** Focus slot right after switching to mode: M->SS, A->F (EV on manual lens), S->SS, P->EV. */
    public static int defaultSlot(int mode, boolean apertureKnown) {
        switch (mode) {
            case MODE_M: return SLOT_SS;
            case MODE_A: return apertureKnown ? SLOT_F : SLOT_EV;
            case MODE_S: return SLOT_SS;
            case MODE_P: return SLOT_EV;
            default: return SLOT_NONE;
        }
    }

    /** Moves focus by dir (+1 right / -1 left) to the next adjustable slot, wrapping; skips dimmed slots. */
    public static int moveSlot(int mode, int current, int dir, boolean apertureKnown) {
        if (mode < MODE_M || mode > MODE_P) return SLOT_NONE;
        int step = dir >= 0 ? 1 : -1;
        int s = (current >= 0 && current < SLOT_COUNT) ? current : (step > 0 ? -1 : SLOT_COUNT);
        for (int i = 0; i < SLOT_COUNT; i++) {
            s = (s + step + SLOT_COUNT) % SLOT_COUNT;
            if (slotAvailable(mode, s, apertureKnown)) return s;
        }
        return SLOT_NONE;
    }

    /** Makes sure the focused slot is valid for mode (e.g. after a lens change made F unavailable). */
    public static int sanitizeSlot(int mode, int current, boolean apertureKnown) {
        if (slotAvailable(mode, current, apertureKnown)) return current;
        return defaultSlot(mode, apertureKnown);
    }

    /** DOWN key: SS <-> F in M (stays on SS on a manual lens); jumps to EV in A/S/P. */
    public static int downToggle(int mode, int current, boolean apertureKnown) {
        if (mode == MODE_M) {
            if (current == SLOT_SS && apertureKnown) return SLOT_F;
            return SLOT_SS;
        }
        if (mode == MODE_A || mode == MODE_S || mode == MODE_P) return SLOT_EV;
        return SLOT_NONE;
    }

    /** Steps through the supported ISO list (clamped, no wrap). Unknown current snaps to the nearest entry first. */
    public static int stepIso(int[] values, int current, int dir) {
        int[] list = (values != null && values.length > 0) ? values : DEFAULT_ISO_VALUES;
        int idx = -1;
        for (int i = 0; i < list.length; i++) {
            if (list[i] == current) {
                idx = i;
                break;
            }
        }
        if (idx < 0) {
            int best = 0;
            long bestDiff = Long.MAX_VALUE;
            for (int i = 0; i < list.length; i++) {
                long d = Math.abs((long) list[i] - current);
                if (d < bestDiff) {
                    bestDiff = d;
                    best = i;
                }
            }
            return list[best];
        }
        int next = idx + (dir >= 0 ? 1 : -1);
        if (next < 0) next = 0;
        if (next >= list.length) next = list.length - 1;
        return list[next];
    }

    /**
     * The camera ISO for a film of box speed filmIso: the supported value nearest to it in stops, never
     * AUTO (0). A film slower than the camera's lowest ISO gets the lowest (Kodachrome 25 on an A5000: 100).
     */
    public static int nearestIso(int[] values, int filmIso) {
        int[] list = (values != null && values.length > 0) ? values : DEFAULT_ISO_VALUES;
        int best = -1;
        double bestDiff = Double.MAX_VALUE;
        for (int i = 0; i < list.length; i++) {
            if (list[i] <= 0) continue;
            double d = Math.abs(Math.log((double) list[i] / Math.max(1, filmIso)));
            if (d < bestDiff - 1e-9) {
                bestDiff = d;
                best = list[i];
            }
        }
        return best;
    }

    /** Parses "0,100,125,..." into an int array, or null if nothing usable. */
    public static int[] parseIntList(String csv) {
        if (csv == null || csv.trim().length() == 0) return null;
        String[] parts = csv.split(",");
        int[] tmp = new int[parts.length];
        int n = 0;
        for (int i = 0; i < parts.length; i++) {
            try {
                tmp[n] = Integer.parseInt(parts[i].trim());
                n++;
            } catch (NumberFormatException ignored) {
                // skip bad entry
            }
        }
        if (n == 0) return null;
        int[] out = new int[n];
        System.arraycopy(tmp, 0, out, 0, n);
        return out;
    }

    public static int clampEv(int ev, int min, int max) {
        if (ev < min) return min;
        if (ev > max) return max;
        return ev;
    }

    public static String formatIso(int iso) {
        if (iso == 0) return "ISO AUTO";
        if (iso < 0) return "ISO --";
        return "ISO " + iso;
    }

    /** EV index in 1/3 steps: 0 -> "±0.0", 4 -> "+1.3", -2 -> "-0.7", 9 -> "+3.0". */
    public static String formatEv(int thirds) {
        if (thirds == 0) return "±0.0";
        int a = Math.abs(thirds);
        int whole = a / 3;
        int rem = a % 3;
        int tenth = rem == 0 ? 0 : (rem == 1 ? 3 : 7);
        return (thirds > 0 ? "+" : "-") + whole + "." + tenth;
    }

    /** Shutter speed from numerator/denominator: 1/250 -> "1/250", 1/1 -> "1\"", 13/10 -> "1.3\"", 0 -> "--". */
    public static String formatShutter(int n, int d) {
        if (n <= 0 || d <= 0) return "--";
        if (n < d) {
            long den = Math.round((double) d / (double) n);
            return "1/" + den;
        }
        if (n % d == 0) return (n / d) + "\"";
        return String.format(Locale.US, "%.1f\"", (double) n / (double) d);
    }

    /**
     * Aperture from Sony value (assumed F x 100, e.g. 280 -> f/2.8; unverified on a real E-mount lens in 0.2.x probes).
     * 0 (manual lens) -> "f/--".
     */
    public static String formatAperture(int fx100) {
        if (fx100 <= 0) return "f/--";
        double f = fx100 / 100.0;
        if (f >= 10.0) return "f/" + Math.round(f);
        return String.format(Locale.US, "f/%.1f", f);
    }
}
