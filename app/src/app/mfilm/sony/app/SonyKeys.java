package app.mfilm.sony.app;

import android.view.KeyEvent;

/**
 * Physical key mapping for Sony PMCA cameras. Scan codes are the firmware's ScalarInput constants
 * (ma1co/OpenMemories-Framework stubs), the same on every body; all 14 buttons were verified on the
 * A5000 firmware 1.10 (probe 0.1.1-0.2.0).
 *
 * Bodies with more than one dial (a6000, a6300, a6500 have a top control dial besides the rear wheel)
 * send dial 2 (and maybe dial 3); every dial does what the A5000's one wheel does. Keys M-Film does not
 * use (Fn, C1-C3, AEL, the mode dial ...) are swallowed by the Activity and the first press of each is
 * written to MFILM.LOG, so a new body's buttons can be read from the log.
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

    private SonyKeys() {}

    /** True for every scan code M-Film acts on; others are only logged. */
    static boolean isUsed(int sc) {
        switch (sc) {
            case SC_UP: case SC_DOWN: case SC_LEFT: case SC_RIGHT: case SC_ENTER: case SC_MENU:
            case SC_SK2: case SC_MOVIE: case SC_S1: case SC_S1_2: case SC_S2:
            case SC_DIAL_CW: case SC_DIAL_CCW: case SC_DIAL2_CW: case SC_DIAL2_CCW:
            case SC_DIAL3_CW: case SC_DIAL3_CCW: case SC_DELETE: case SC_PLAYBACK:
                return true;
            default:
                return false;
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
