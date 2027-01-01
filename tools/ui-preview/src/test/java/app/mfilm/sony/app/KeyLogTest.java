package app.mfilm.sony.app;

import android.os.Environment;
import android.view.KeyEvent;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.time.Duration;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowEnvironment;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

/**
 * #25 (a6000: the app closed at the first shot): MFILM.LOG must tell a close by a key from a close by the camera,
 * and show the first shutter presses. Runs the whole activity in demo mode (no Sony camera classes on a PC).
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33)
public class KeyLogTest {
    private ActivityController<MFilmActivity> app;
    private MFilmActivity a;

    @Before
    public void launch() {
        MFilmOverlayView.assetDir = new File(System.getProperty("assetDir", "../../app/assets"));
        ShadowEnvironment.setExternalStorageState(Environment.MEDIA_MOUNTED);
        app = Robolectric.buildActivity(MFilmActivity.class).create().start().resume();
        a = app.get();
        idle(10000);
    }

    private static void idle(long ms) {
        shadowOf(android.os.Looper.getMainLooper()).idleFor(Duration.ofMillis(ms));
    }

    private void key(int action, int keyCode, int scan) {
        KeyEvent e = new KeyEvent(0, 0, action, keyCode, 0, 0, 0, scan);
        if (action == KeyEvent.ACTION_DOWN) a.onKeyDown(keyCode, e);
        else a.onKeyUp(keyCode, e);
    }

    private String closeAndReadLog() throws Exception {
        app.pause();
        File f = new File(a.mfilmDir, "MFILM.LOG");
        return new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
    }

    @Test
    public void trashClosesAndIsNamed() throws Exception {
        a.goHome();
        key(KeyEvent.ACTION_DOWN, 0, SonyKeys.SC_DELETE);
        key(KeyEvent.ACTION_UP, 0, SonyKeys.SC_DELETE);
        assertTrue(a.isFinishing());
        String log = closeAndReadLog();
        assertTrue(log, log.contains("exit: key scanCode=595 keyCode=0 screen=0"));
        assertTrue(log, log.contains("onPause: finishing screen=0 saving=false last key: scanCode=595 keyCode=0 released"));
    }

    @Test
    public void cameraClosesAndNoKeyIsBlamed() throws Exception {
        String log = closeAndReadLog();
        assertFalse(log, log.contains("exit: key"));
        assertTrue(log, log.contains("onPause: NOT finishing (the camera paused the app)"));
        assertTrue(log, log.contains("last key: none"));
    }

    @Test
    public void firstShutterPressesAreLoggedAndCapped() throws Exception {
        for (int i = 0; i < 9; i++) {
            key(KeyEvent.ACTION_DOWN, 0, SonyKeys.SC_S1);
            key(KeyEvent.ACTION_UP, 0, SonyKeys.SC_S1);
        }
        key(KeyEvent.ACTION_DOWN, 0, SonyKeys.SC_S2);
        String log = closeAndReadLog();
        assertEquals(6, log.split("key: shutter half-press", -1).length - 1);
        assertEquals(1, log.split("key: shutter full press", -1).length - 1);
    }
}
