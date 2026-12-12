package app.mfilm.sony.app;

import app.mfilm.sony.roll.RollStore;

/**
 * The Settings screen's rows and what they are kept as (RollStore.State.prefs, "p.<name>" in STATE.TXT).
 * Modelled on M-Film's settings on Magic Lantern; rows that only make sense on a Canon (manual lens page,
 * hiding Canon's graphics, screen orientation) are left out, and a few Sony ones are added.
 */
final class Settings {
    static final int HUD = 0;
    static final int FOCUS = 1;
    static final int BATTERY = 2;
    static final int MODE = 3;          // shooting mode P/A/S/M: the camera's, not a stored pref
    static final int FILM_MODE = 4;
    static final int PRINT_SIZE = 5;
    static final int STAMP = 6;
    static final int GRAIN = 7;
    static final int START = 8;
    static final int BOOT = 9;
    static final int MOTION = 10;
    static final int SCREEN = 11;
    static final int STORAGE = 12;      // information rows from here
    static final int MEMORY = 13;
    static final int ABOUT = 14;
    static final int ROWS = 15;

    static final int HUD_CLASSIC = 0;
    static final int HUD_MINIMAL = 1;
    static final int HUD_RANGEFINDER = 2;
    static final int HUD_CLEAN = 3;
    static final int HUD_OFF = 4;

    static final int SCREEN_12BIT = 0;
    static final int SCREEN_16BIT = 1;
    static final int SCREEN_24BIT = 2;

    static final String[] LABELS = {
        "Viewfinder", "Focusing screen", "Battery in viewfinder", "Shooting mode", "Film mode", "Print size",
        "Date stamp", "Grain", "Start screen", "Boot animation", "Motion", "Screen colour",
        "Storage quality", "Memory & card", "About"
    };
    private static final String[] NAMES = {
        "hud", "focus", "batt", null, "filmMode", "printSize", "stamp", "grain", "start", "boot", "motion",
        "screen", null, null, null
    };
    private static final int[] DEFAULTS = {0, 0, 1, 0, 1, 1, 0, 1, 0, 1, 1, 0, 0, 0, 0};
    private static final String[] ON_OFF = {"Off", "On"};
    static final String[][] CHOICES = {
        {"Classic", "Minimal", "Rangefinder", "Clean", "Off"},
        {"Off", "Split image", "Grid", "Crosshair"},
        ON_OFF,
        null,
        {"Basic", "Realistic"},
        {"Small", "Medium"},
        ON_OFF,
        ON_OFF,
        {"Camera", "Home"},
        ON_OFF,
        ON_OFF,
        {"12-bit", "16-bit", "24-bit"},
        null, null, null
    };
    /** Two lines of help for the panel beside the list. */
    static final String[][] HELP = {
        {"What the viewfinder shows while", "shooting. UP (DISP) also steps it."},
        {"A split-image circle, a grid or a", "crosshair. Decoration only."},
        {"Battery level beside the frame", "counter while shooting."},
        {"P, A, S or M. The MOVIE button", "steps it while shooting."},
        {"Realistic: watch the roll rewind.", "Basic: a finished roll just closes."},
        {"Medium 2728 x 1816, Small 1364 x 908.", "Bigger prints take longer to develop."},
        {"The day it was shot in the corner", "of each print, like a data back."},
        {"Film grain on the darkroom's prints,", "as strong as the stock's own."},
        {"Camera: straight to the viewfinder", "when a roll is loaded. Home: the menu."},
        {"The M-Film mark when the app", "starts. Any key skips it."},
        {"Sliding and fading between screens.", "Off is quicker on a slow camera."},
        {"How gradients are dithered. Pick the", "one that shows no rings on your LCD."},
        {"Set by the camera. M-Film needs", "RAW or RAW+JPEG to develop a roll."},
        {"Java heap in use and free space", "on the memory card."},
        {"M-Film for Sony cameras.", "Open source, not for sale."},
    };

    private Settings() {
    }

    static boolean isInfo(int row) {
        return row >= STORAGE;
    }

    static int get(RollStore.State st, int row) {
        if (st == null || NAMES[row] == null) return DEFAULTS[row];
        int def = DEFAULTS[row];
        if (row == HUD && !st.prefs.containsKey("hud")) def = st.minimalHud ? HUD_MINIMAL : HUD_CLASSIC;
        int v = st.pref(NAMES[row], def);
        int n = CHOICES[row].length;
        return v < 0 || v >= n ? def : v;
    }

    static void set(RollStore.State st, int row, int value) {
        if (st == null || NAMES[row] == null) return;
        int n = CHOICES[row].length;
        value = ((value % n) + n) % n;
        st.setPref(NAMES[row], value);
        if (row == HUD) st.minimalHud = value == HUD_MINIMAL;     // read by builds before 0.1.0
    }

    static void step(RollStore.State st, int row, int dir) {
        set(st, row, get(st, row) + dir);
    }

    static String valueName(RollStore.State st, int row) {
        return CHOICES[row][get(st, row)];
    }

    static boolean on(RollStore.State st, int row) {
        return get(st, row) != 0;
    }

    /** A hash of every stored setting, for the cached screen layers. */
    static int hash(RollStore.State st) {
        int h = 17;
        for (int i = 0; i < ROWS; i++) h = 31 * h + get(st, i);
        return h;
    }
}
