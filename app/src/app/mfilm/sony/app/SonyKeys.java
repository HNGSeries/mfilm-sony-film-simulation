package app.mfilm.sony.app;

import android.view.KeyEvent;

import app.mfilm.sony.roll.KeyMap;

/**
 * Physical key mapping for Sony PMCA cameras. Scan codes are the firmware's ScalarInput constants
 * (ma1co/OpenMemories-Framework stubs), the same on every body; all 14 buttons were verified on the
 * A5000 firmware 1.10 (probe 0.1.1-0.2.0).
 *
 * Bodies with more than one dial (a6000, a6300, a6500 have a top control dial besides the rear wheel)
 * send dial 2 (and maybe dial 3). Everywhere but the shooting screen every dial does what the A5000's one
 * wheel does; while shooting, dial 2 and 3 and the C1-C3, AEL and Fn buttons do what the photographer set
 * in Settings (KeyMap). The first press of every key besides the A5000's own is written to MFILM.LOG, so
 * a new body's buttons can be read from the log; all keys are swallowed by the Activity.
 * Standard Android DPAD/BACK/MENU keyCodes are also accepted so the app can be navigated on the emulator.
 */
final class SonyKeys {
    static final int SC_UP = 103;
    static final int SC_DOWN = 108;
    static final int SC_LEFT = 105;
    static final int SC_RIGHT = 106;
    static final int SC_ENTER = 232;
    static final int SC_MENU = 514;
    static final int SC_SK2 = 513;
    static final int SC_MOVIE = 515;
    static final int SC_S1 = 516;
    static final int SC_S1_2 = 517;
    static final int SC_S2 = 518;
    static final int SC_DIAL_CW = 525;
    static final int SC_DIAL_CCW = 526;
    static final int SC_DIAL2_CW = 528;
    static final int SC_DIAL2_CCW = 529;
    static final int SC_DIAL3_CW = 635;
    static final int SC_DIAL3_CCW = 634;
    static final int SC_DELETE = 595;
    static final int SC_PLAYBACK = 207;
    // the bigger bodies' extra buttons: what they do while shooting is set in Settings
    static final int SC_FN = 520;
    static final int SC_AEL = KeyMap.SC_AEL;
    /** #293 temporary: the a6500's 638 (AEL button or AF/MF/AEL lever, not yet confirmed) also does the AEL row. */
    static final int SC_AEL_AFMF = KeyMap.SC_AEL_AFMF;
    static final int SC_C1 = 622;
    static final int SC_C2 = 623;
    static final int SC_C3 = 659;
    // the zoom lever (ScalarInput ISV_KEY_ZOOM_TELE / _WIDE / _OFF); an HX90V sends all three (#23)
    static final int SC_ZOOM_TELE = 610;
    static final int SC_ZOOM_WIDE = 611;
    static final int SC_ZOOM_OFF = 645;

    private SonyKeys() {}

    /** True for the scan codes of the keys every body has, which M-Film always uses; others are logged once. */
    static boolean isUsed(int sc) {
        switch (sc) {
            case SC_UP: case SC_DOWN: case SC_LEFT: case SC_RIGHT: case SC_ENTER: case SC_MENU:
            case SC_SK2: case SC_MOVIE: case SC_S1: case SC_S1_2: case SC_S2:
            case SC_DIAL_CW: case SC_DIAL_CCW: case SC_DELETE: case SC_PLAYBACK:
                return true;
            default:
                return false;
        }
    }

    /** The Settings row of the dial this scan code turns (dial 2 or 3), or -1 for the main wheel and other keys. */
    static int dialRow(int sc) {
        if (sc == SC_DIAL2_CW || sc == SC_DIAL2_CCW) return Settings.DIAL2;
        if (sc == SC_DIAL3_CW || sc == SC_DIAL3_CCW) return Settings.DIAL3;
        return -1;
    }

    /** The Settings row of a custom button (C1, C2, C3, AEL, Fn), or -1. */
    static int buttonRow(int sc) {
        if (KeyMap.isAelKey(sc)) return Settings.KEY_AEL;     // 532, and the a6500's 638 (#293)
        switch (sc) {
            case SC_C1: return Settings.KEY_C1;
            case SC_C2: return Settings.KEY_C2;
            case SC_C3: return Settings.KEY_C3;
            case SC_FN: return Settings.KEY_FN;
            default: return -1;
        }
    }

    static boolean isUp(int keyCode, int sc) {
        return sc == SC_UP || keyCode == KeyEvent.KEYCODE_DPAD_UP;
    }

    static boolean isDown(int keyCode, int sc) {
        return sc == SC_DOWN || keyCode == KeyEvent.KEYCODE_DPAD_DOWN;
    }

    static boolean isLeft(int keyCode, int sc) {
        return sc == SC_LEFT || keyCode == KeyEvent.KEYCODE_DPAD_LEFT;
    }

    static boolean isRight(int keyCode, int sc) {
        return sc == SC_RIGHT || keyCode == KeyEvent.KEYCODE_DPAD_RIGHT;
    }

    static boolean isDialPrev(int sc) {
        return sc == SC_DIAL_CCW || sc == SC_DIAL2_CCW || sc == SC_DIAL3_CCW;
    }

    static boolean isDialNext(int sc) {
        return sc == SC_DIAL_CW || sc == SC_DIAL2_CW || sc == SC_DIAL3_CW;
    }

    static boolean isEnter(int keyCode, int sc) {
        return sc == SC_ENTER || keyCode == KeyEvent.KEYCODE_DPAD_CENTER || keyCode == KeyEvent.KEYCODE_ENTER;
    }

    static boolean isMenu(int keyCode, int sc) {
        return sc == SC_MENU || keyCode == KeyEvent.KEYCODE_MENU;
    }

    static boolean isBackOrTrash(int keyCode, int sc) {
        return sc == SC_DELETE || sc == SC_SK2 || keyCode == KeyEvent.KEYCODE_BACK;
    }

    static boolean isPlayback(int keyCode, int sc) {
        return sc == SC_PLAYBACK || keyCode == KeyEvent.KEYCODE_P;
    }

    /** The zoom lever pushed to T or W. */
    static boolean isZoom(int sc) {
        return sc == SC_ZOOM_TELE || sc == SC_ZOOM_WIDE;
    }

    static boolean isMovie(int sc) {
        return sc == SC_MOVIE;
    }

    static boolean isShutterHalf(int sc) {
        return sc == SC_S1;
    }

    static boolean isShutterFull(int keyCode, int sc) {
        return sc == SC_S2 || keyCode == KeyEvent.KEYCODE_CAMERA;
    }
}
