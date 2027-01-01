package app.mfilm.sony.app;

import android.hardware.Camera;
import android.os.Environment;
import android.view.KeyEvent;
import android.util.Pair;
import com.sony.scalar.hardware.CameraEx;
import java.io.File;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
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
import static org.robolectric.Shadows.shadowOf;

/** #25: the magnifier on the middle button, through the whole activity to a stand-in for Sony's CameraEx. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33)
public class MagnifyTest {
    private static final int ENTER = SonyKeys.SC_ENTER;

    public static class FakeCameraEx extends CameraEx {
        final StringBuilder calls = new StringBuilder();
        CameraEx.PreviewMagnificationListener l;

        public void setPreviewMagnification(int level, Pair p) {
            calls.append(level).append('@').append(p.first).append(',').append(p.second).append(' ');
            if (l != null) l.onChanged(true, level == 100 ? 500 : 1000, level, p, this);
        }

        public void stopPreviewMagnification() {
            calls.append("stop ");
            if (l != null) l.onChanged(false, 100, 0, new Pair<>(0, 0), this);
        }

        public int getPreviewMagnificationRatio(int level) { return level == 100 ? 500 : 1000; }
        public void setPreviewMagnificationListener(CameraEx.PreviewMagnificationListener x) { l = x; }
        @Override public void release() { calls.append("release "); }
        @Override public void cancelTakePicture() { }
    }

    private final FakeCameraEx sony = new FakeCameraEx();
    private ActivityController<MFilmActivity> app;
    private MFilmActivity a;
    private Camera cam;

    private void set(String name, Object v) throws Exception {
        Field f = SonyCameraController.class.getDeclaredField(name);
        f.setAccessible(true);
        f.set(a.camera, v);
    }

    @Before
    public void launch() throws Exception {
        MFilmOverlayView.assetDir = new File(System.getProperty("assetDir", "../../app/assets"));
        ShadowEnvironment.setExternalStorageState(Environment.MEDIA_MOUNTED);
        app = Robolectric.buildActivity(MFilmActivity.class).create().start().resume();
        a = app.get();
        idle(10000);
        cam = Camera.open(0);
        param("prv-mag-values", "100,200");
        param("focus-mode", "manual");
        set("demoMode", false);
        set("camEx", sony);
        set("cam", cam);
        set("previewing", true);
        Method m = SonyCameraController.class.getDeclaredMethod("wireMagnify");
        m.setAccessible(true);
        m.invoke(a.camera);
        a.uiModel.screen = MFilmOverlayView.SCREEN_SHOOTING;
    }

    private void param(String k, String v) {
        Camera.Parameters p = cam.getParameters();
        p.set(k, v);
        cam.setParameters(p);
    }

    private static void idle(long ms) {
        shadowOf(android.os.Looper.getMainLooper()).idleFor(Duration.ofMillis(ms));
    }

    private void down(int scan) {
        a.onKeyDown(0, new KeyEvent(0, 0, KeyEvent.ACTION_DOWN, 0, 0, 0, 0, scan));
    }

    private void up(int scan) {
        a.onKeyUp(0, new KeyEvent(0, 0, KeyEvent.ACTION_UP, 0, 0, 0, 0, scan));
    }

    private String calls() {
        return sony.calls.toString().trim();
    }

    private void press(int scan) {
        down(scan);
        up(scan);
        idle(0);
    }

    @Test
    public void enterLooksCloserCloserStillAndBack() {
        press(ENTER);
        assertEquals("100@0,0", calls());
        assertEquals("5.0\u00d7", a.uiModel.dMag);
        press(ENTER);
        assertEquals("100@0,0 200@0,0", calls());
        assertEquals("10.0\u00d7", a.uiModel.dMag);
        press(ENTER);
        assertEquals("100@0,0 200@0,0 stop", calls());
        assertFalse(a.uiModel.magnified);
        assertEquals(MFilmOverlayView.SCREEN_SHOOTING, a.uiModel.screen);
    }

    @Test
    public void arrowsMoveItInsideThePicture() {
        press(ENTER);
        for (int i = 0; i < 6; i++) press(SonyKeys.SC_RIGHT);
        press(SonyKeys.SC_UP);
        assertEquals("100@0,0 100@200,0 100@400,0 100@600,0 100@800,0 100@800,-200", calls());
    }

    @Test
    public void trashGoesBackToTheWholePictureNotOut() {
        press(ENTER);
        press(SonyKeys.SC_DELETE);
        assertEquals("100@0,0 stop", calls());
        assertFalse(a.isFinishing());
    }

    @Test
    public void everyWayToAShotOrOutEndsIt() {
        press(ENTER); press(SonyKeys.SC_S1);
        assertEquals("100@0,0 stop", calls());
        press(ENTER); a.camera.takePicture();
        assertEquals("100@0,0 stop 100@0,0 stop", calls());
        press(ENTER); press(SonyKeys.SC_MENU);
        assertEquals("100@0,0 stop 100@0,0 stop 100@0,0 stop", calls());
        a.uiModel.screen = MFilmOverlayView.SCREEN_SHOOTING;
        press(ENTER); app.pause();
        assertEquals("100@0,0 stop 100@0,0 stop 100@0,0 stop 100@0,0 stop release", calls());
    }

    @Test
    public void onAutofocusEnterIsAsBefore() {
        param("focus-mode", "auto");
        press(ENTER);
        assertEquals("", calls());
        assertEquals(MFilmOverlayView.SCREEN_HOME, a.uiModel.screen);
    }

    @Test
    public void aCameraWithoutItIsAsBefore() {
        param("prv-mag-values", "");
        press(ENTER);
        assertEquals("", calls());
        assertEquals(MFilmOverlayView.SCREEN_HOME, a.uiModel.screen);
    }
}
