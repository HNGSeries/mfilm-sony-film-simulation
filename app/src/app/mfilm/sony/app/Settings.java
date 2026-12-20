package app.mfilm.sony.app;

import app.mfilm.sony.roll.KeyMap;
import app.mfilm.sony.roll.Lang;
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
    static final int ISO_LOCK = 4;
    static final int FLASH = 5;         // the camera's flash mode, applied at open and kept as a pref
    static final int FILM_MODE = 6;
    static final int SOUND = 7;
    static final int PRINT_SIZE = 8;
    static final int STAMP = 9;
    static final int GRAIN = 10;
    static final int START = 11;
    static final int BOOT = 12;
    static final int MOTION = 13;
    static final int SCREEN = 14;
    static final int DIAL2 = 15;        // custom controls from here to KEY_FN: bodies with extra dials and buttons
    static final int DIAL3 = 16;
    static final int KEY_C1 = 17;
    static final int KEY_C2 = 18;
    static final int KEY_C3 = 19;
    static final int KEY_AEL = 20;
    static final int KEY_FN = 21;
    static final int LANGUAGE = 22;     // Auto (the camera's language) or one of Lang.CODES
    static final int AF_POINT = 23;     // Camera's own AF area, or a movable flexible spot (ENTER / touch)
    static final int STORAGE = 24;      // information rows from here
    static final int MEMORY = 25;
    static final int ABOUT = 26;
    static final int SUPPORT = 27;      // ENTER on it (or on About) opens the donation code
    static final int ROWS = 28;

    static final int AF_CAMERA = 0;
    static final int AF_MOVABLE = 1;

    static final int HUD_CLASSIC = 0;
    static final int HUD_MINIMAL = 1;
    static final int HUD_RANGEFINDER = 2;
    static final int HUD_CLEAN = 3;
    static final int HUD_OFF = 4;

    static final int SCREEN_12BIT = 0;
    static final int SCREEN_16BIT = 1;
    static final int SCREEN_24BIT = 2;

    static final String[] LABELS = {
        "Viewfinder", "Focusing screen", "Battery in viewfinder", "Shooting mode", "Film ISO", "Flash", "Film mode",
        "Sounds", "Print size", "Date stamp", "Grain", "Start screen", "Boot animation", "Motion",
        "Screen colour", "Second dial", "Third dial", "C1 button", "C2 button", "C3 button", "AEL button",
        "Fn button", "Language", "AF point", "Storage quality", "Memory & card", "About", "Support M-Film"
    };
    private static final String[] NAMES = {
        "hud", "focus", "batt", null, "isoLock", "flashFire", "filmMode", "sound", "printSize", "stamp", "grain", "start",
        "boot", "motion", "screen", "dial2", "dial3", "keyC1", "keyC2", "keyC3", "keyAel", "keyFn",
        "lang", "afPoint",
        null, null, null, null
    };
    // Film mode is Basic and the print size Small unless the photographer says otherwise.
    // Both extra dials turn the selected value (what every dial did before); C1 selects ISO, C2 exposure
    // compensation, C3 steps the shooting mode, AEL does nothing and Fn moves to the next value.
    private static final int[] DEFAULTS = {
        0, 0, 1, 0, 0, 0, 0, 1, 0, 0, 1, 0, 1, 1, 0,
        KeyMap.DIAL_SELECTED, KeyMap.DIAL_SELECTED, KeyMap.BTN_ISO, KeyMap.BTN_EV, KeyMap.BTN_MODE,
        KeyMap.BTN_OFF, KeyMap.BTN_NEXT,
        0, AF_CAMERA,
        0, 0, 0, 0
    };
    private static final String[] ON_OFF = {"Off", "On"};
    /** "Auto", then every language by its own name (never translated). The pref is the place in this list. */
    private static final String[] LANG_CHOICES = new String[Lang.NAMES.length + 1];

    static {
        LANG_CHOICES[0] = "Auto";
        System.arraycopy(Lang.NAMES, 0, LANG_CHOICES, 1, Lang.NAMES.length);
    }

    static final String[][] CHOICES = {
        {"Classic", "Minimal", "Rangefinder", "Clean", "Off"},
        {"Off", "Split image", "Grid", "Crosshair"},
        ON_OFF,
        null,
        {"Adjustable", "Locked"},
        {"On", "Off"},
        {"Basic", "Realistic"},
        ON_OFF,
        {"Small", "Medium"},
        ON_OFF,
        ON_OFF,
        {"Camera", "Home"},
        ON_OFF,
        ON_OFF,
        {"12-bit", "16-bit", "24-bit"},
        KeyMap.DIAL_CHOICES, KeyMap.DIAL_CHOICES,
        KeyMap.BUTTON_CHOICES, KeyMap.BUTTON_CHOICES, KeyMap.BUTTON_CHOICES, KeyMap.BUTTON_CHOICES,
        KeyMap.BUTTON_CHOICES,
        LANG_CHOICES,
        {"Camera", "Movable"},
        null, null, null, null
    };
    /** Two lines of help for the panel beside the list. */
    static final String[][] HELP = {
        {"What the viewfinder shows while", "shooting. UP (DISP) also steps it."},
        {"A split-image circle, a grid or a", "crosshair. Decoration only."},
        {"Battery level beside the frame", "counter while shooting."},
        {"P, A, S or M. The MOVIE button", "steps it while shooting."},
        {"A new roll sets the film's own ISO.", "Locked: it then cannot be changed."},
        {"When the flash is up: fire with every", "frame, or never fire."},
        {"Basic: a finished roll just closes.", "Realistic: watch it rewind first."},
        {"Rewinding a roll can be heard.", "Off is silent."},
        {"Small 1/4, Medium 1/2 of RAW each way.", "A Medium print takes twice as long."},
        {"The day it was shot in the corner of", "each print. MOVIE redevelops a roll."},
        {"Film grain on the darkroom's prints,", "as strong as the stock's own."},
        {"Camera: straight to the viewfinder", "when a roll is loaded. Home: the menu."},
        {"The M-Film mark when the app", "starts. Any key skips it."},
        {"Sliding and fading between screens.", "Off is quicker on a slow camera."},
        {"How gradients are dithered. Pick the", "one that shows no rings on your LCD."},
        {"While shooting: turn the selected", "value, always one value, or nothing."},
        {"While shooting: turn the selected", "value, always one value, or nothing."},
        {"While shooting: select a value for", "the dials, or a shooting job."},
        {"While shooting: select a value for", "the dials, or a shooting job."},
        {"While shooting: select a value for", "the dials, or a shooting job."},
        {"While shooting: select a value for", "the dials, or a shooting job."},
        {"While shooting: select a value for", "the dials. The camera may keep Fn."},
        {"Auto: the language the camera is", "set to. Or choose one here."},
        {"Movable: ENTER on the viewfinder, then", "the arrows move it. A tap works too."},
        {"Set by the camera. M-Film needs", "RAW or RAW+JPEG to develop a roll."},
        {"Java heap in use and free space", "on the memory card."},
        {"M-Film for Sony cameras, free and", "open source. ENTER: coffee, socials."},
        {"ENTER: a code to scan for a coffee,", "and where to follow M-Film."},
    };

    /** Each row's help as one text, its two lines joined by a line break: the text a language file translates. */
    private static final String[] HELP_TEXT = new String[ROWS];

    static {
        for (int i = 0; i < ROWS; i++) HELP_TEXT[i] = HELP[i][0] + "\n" + HELP[i][1];
    }

    /** The help for a row in the current language: two lines with a line break between them. */
    static String help(int row) {
        return Lang.t(HELP_TEXT[row]);
    }

    /** The rows the list shows, in order: the custom control rows are left out on a body without those controls. */
    private static int[] shown = allRows(true);

    private Settings() {
    }

    private static int[] allRows(boolean customControls) {
        int n = customControls ? ROWS : ROWS - (KEY_FN - DIAL2 + 1);
        int[] r = new int[n];
        int k = 0;
        for (int row = 0; row < ROWS; row++) {
            if (customControls || !isCustomControl(row)) r[k++] = row;
        }
        return r;
    }

    /** Show or hide the custom control rows (hidden on the A5000, which has one wheel and none of the buttons). */
    static void showCustomControls(boolean show) {
        shown = allRows(show);
    }

    static boolean isCustomControl(int row) {
        return row >= DIAL2 && row <= KEY_FN;
    }

    /** How many rows the list shows. */
    static int count() {
        return shown.length;
    }

    /** The row at a place in the list (clamped). */
    static int rowAt(int pos) {
        int[] s = shown;
        return s[pos < 0 ? 0 : (pos >= s.length ? s.length - 1 : pos)];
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

    /** The row's value as the photographer reads it, in the current language. */
    static String valueName(RollStore.State st, int row) {
        int v = get(st, row);
        if (row == LANGUAGE) {
            // a language is always named in its own words; Auto says which one it found
            return v == 0 ? Lang.t("Auto") + " \u00b7 " + Lang.NAMES[Lang.current()] : CHOICES[row][v];
        }
        return Lang.t(CHOICES[row][v]);
    }

    /** The language Settings asks for: a place in Lang.CODES, or -1 for the camera's own (Auto). */
    static int language(RollStore.State st) {
        return get(st, LANGUAGE) - 1;
    }

    static boolean on(RollStore.State st, int row) {
        return get(st, row) != 0;
    }

    /**
     * The camera's flash-mode value for each Flash choice. There is no "auto": in P, A, S and M the A5000
     * answers "on" when asked for it (0.1.8 log), so the choice did nothing. The pref was "flash" in 0.1.7-0.1.8
     * (On/Auto/Off); it is "flashFire" now so an old value is not read as the wrong choice.
     */
    static final String[] FLASH_MODES = {"on", "off"};

    /** A hash of every stored setting, for the cached screen layers. */
    static int hash(RollStore.State st) {
        int h = 17;
        for (int i = 0; i < ROWS; i++) h = 31 * h + get(st, i);
        return h;
    }
}
