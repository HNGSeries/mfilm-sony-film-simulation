package app.mfilm.sony.app;

import android.view.KeyEvent;

/**
 * Physical key mapping verified across all 14 buttons on Sony A5000 firmware 1.10 (probe 0.1.1-0.2.0).
 * No Fn key is assumed (A5000 has none). Standard Android DPAD/BACK/MENU keyCodes are also accepted
 * so the app can be navigated on the Android emulator.
 */
final class A5000Keys {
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
    static final int SC_DELETE = 595;
    static final int SC_PLAYBACK = 207;

    private A5000Keys() {}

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
        return sc == SC_DIAL_CCW;
    }

    static boolean isDialNext(int sc) {
        return sc == SC_DIAL_CW;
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
