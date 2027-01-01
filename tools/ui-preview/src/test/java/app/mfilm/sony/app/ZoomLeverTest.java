package app.mfilm.sony.app;

import android.hardware.Camera;
import android.os.Environment;
import android.view.KeyEvent;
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
import static org.robolectric.Shadows.shadowOf;

/** #23: the zoom lever's keys through the whole activity to a stand-in for Sony's CameraEx. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33)
public class ZoomLeverTest {
    private static final int T = SonyKeys.SC_ZOOM_TELE, W = SonyKeys.SC_ZOOM_WIDE, OFF = SonyKeys.SC_ZOOM_OFF;

    public static class FakeCameraEx extends CameraEx {
        final StringBuilder calls = new StringBuilder();
        CameraEx.PowerZoomListener power;
        CameraEx.ZoomChangeListener moved;

        public void startZoom(int dir, int speed) {
            calls.append(dir == ZOOM_DIRECTION_TELE ? "T" : "W").append(speed).append(' ');
        }

        public void stopZoom() { calls.append("stop "); }
        public void resetDigitalZoom() { calls.append("reset "); }
        public void setPowerZoomListener(CameraEx.PowerZoomListener l) { power = l; }
        public void setZoomChangeListener(CameraEx.ZoomChangeListener l) { moved = l; }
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
        param("max-zoom-speed", "8");
        param("zoom-drive-type", "auto");
        set("demoMode", false);
        set("camEx", sony);
        set("cam", cam);
        set("previewing", true);
        Method m = SonyCameraController.class.getDeclaredMethod("wireZoom");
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

    @Test
    public void aHeldLeverStartsOnceAndStopsWhenLetGo() {
        down(T); down(T); down(T);
        assertEquals("T4", calls());
        down(OFF);
        assertEquals("T4 stop", calls());
        down(OFF);
        assertEquals("T4 stop", calls());
    }

    @Test
    public void repeatsAsPressAndReleasePairsDoNotStutter() {
        down(OFF);      // this body is known to say when the lever is let go
        for (int i = 0; i < 5; i++) { down(W); up(W); idle(500); }
        assertEquals("W4", calls());
        down(OFF);
        assertEquals("W4 stop", calls());
    }

    @Test
    public void aBodyWithoutTheReleaseCodeStillStops() {
        for (int i = 0; i < 4; i++) { down(T); up(T); idle(100); }
        assertEquals("T4", calls());
        idle(400);
        assertEquals("T4 stop", calls());
    }

    @Test
    public void theOtherWayStopsFirst() {
        down(T); down(W);
        assertEquals("T4 stop W4", calls());
    }

    @Test
    public void everythingElseStopsTheLens() {
        down(T); down(SonyKeys.SC_S1); up(SonyKeys.SC_S1);
        assertEquals("T4 stop", calls());
        down(T); a.camera.takePicture();
        assertEquals("T4 stop T4 stop", calls());
        down(T); a.goHome();
        assertEquals("T4 stop T4 stop T4 stop", calls());
        a.uiModel.screen = MFilmOverlayView.SCREEN_SHOOTING;
        down(T); app.pause();
        assertEquals("T4 stop T4 stop T4 stop T4 stop release", calls());
    }

    @Test
    public void onlyInTheViewfinder() {
        a.goHome();
        down(T);
        assertEquals("", calls());
    }

    @Test
    public void noPowerZoomNoCall() {
        param("max-zoom-speed", "0");
        down(T);
        assertEquals("", calls());
    }

    @Test
    public void theCameraSaysPowerZoomIsOff() {
        sony.power.onChanged(CameraEx.PowerZoomListener.STATUS_UNAVAILABLE, sony);
        idle(0);
        down(T);
        assertEquals("", calls());
        sony.power.onChanged(CameraEx.PowerZoomListener.STATUS_AVAILABLE, sony);
        idle(0);
        down(T);
        assertEquals("T4", calls());
    }

    @Test
    public void opticalOnlyAndPutBack() {
        down(T);
        assertEquals("optical", cam.getParameters().get("zoom-drive-type"));
        CameraEx.ZoomInfo z = new CameraEx.ZoomInfo();
        z.digitalMagnification = 110;
        sony.moved.onChanged(z, sony);
        idle(0);
        assertEquals("T4 stop reset", calls());
        app.pause();
        assertEquals("auto", cam.getParameters().get("zoom-drive-type"));
    }
}
