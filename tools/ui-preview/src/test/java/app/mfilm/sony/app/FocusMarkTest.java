package app.mfilm.sony.app;

import android.hardware.Camera;
import android.view.SurfaceView;
import app.mfilm.sony.roll.AppLogger;
import com.sony.scalar.hardware.CameraEx;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

/** #24, #25: when the viewfinder says "in focus", with a stand-in for Sony's CameraEx that answers on demand. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33)
public class FocusMarkTest {
    /** The camera's side: keeps M-Film's listener and calls it as the firmware would. */
    public static class FakeCameraEx extends CameraEx {
        CameraEx.AutoFocusDoneListener focus;

        public void setAutoFocusDoneListener(CameraEx.AutoFocusDoneListener l) {
            focus = l;
        }

        @Override public void release() { }
        @Override public void cancelTakePicture() { }
    }

    private final FakeCameraEx sony = new FakeCameraEx();
    private Camera cam;
    private SonyCameraController c;
    private int changes;

    private static void set(Object o, String name, Object v) throws Exception {
        Field f = SonyCameraController.class.getDeclaredField(name);
        f.setAccessible(true);
        f.set(o, v);
    }

    @Before
    public void open() throws Exception {
        cam = Camera.open(0);
        mode("auto");
        c = new SonyCameraController(new SurfaceView(RuntimeEnvironment.getApplication()), new AppLogger(null),
                new SonyCameraController.Listener() {
                    public void onCameraReady(boolean demoMode, String storageFmt) { }
                    public void onCameraError(String message) { }
                    public void onShutterEvent(int status) { }
                    public void onReviewInfo(int dirNo, int fileNo, String fstop, String recTime) { }
                    public void onPreviewRestarted() { }
                    public void onExposureChanged() { }
                    public void onFlashChanged() { }
                    public void onMagnifyChanged() {}
                    public void onFocusChanged() { changes++; }
                });
        set(c, "camEx", sony);
        set(c, "cam", cam);
        set(c, "previewing", true);
        Method m = SonyCameraController.class.getDeclaredMethod("wireFocusWatch");
        m.setAccessible(true);
        m.invoke(c);
    }

    private void mode(String focusMode) {
        Camera.Parameters p = cam.getParameters();
        p.set("focus-mode", focusMode);
        cam.setParameters(p);
    }

    private void camera(int status) {
        sony.focus.onDone(status, new int[] {4}, sony);
        shadowOf(android.os.Looper.getMainLooper()).idle();
    }

    @Test
    public void lockTurnsItOnAndReleaseOff() {
        c.startAutoFocus();
        assertFalse(c.isFocusLocked());
        camera(CameraEx.AutoFocusDoneListener.STATUS_WORKING);
        assertFalse(c.isFocusLocked());
        camera(CameraEx.AutoFocusDoneListener.STATUS_LOCK);
        assertTrue(c.isFocusLocked());
        c.cancelAutoFocus();
        assertFalse(c.isFocusLocked());
        assertEquals(2, changes);
    }

    @Test
    public void missedFocusShowsNothing() {
        c.startAutoFocus();
        camera(CameraEx.AutoFocusDoneListener.STATUS_LOCK_WARN);
        assertFalse(c.isFocusLocked());
    }

    @Test
    public void continuousFollowsTheCamera() {
        c.startAutoFocus();
        camera(CameraEx.AutoFocusDoneListener.STATUS_CONTINUOUS);
        assertTrue(c.isFocusLocked());
        camera(CameraEx.AutoFocusDoneListener.STATUS_WORKING);
        assertFalse(c.isFocusLocked());
        camera(CameraEx.AutoFocusDoneListener.STATUS_CONTINUOUS);
        assertTrue(c.isFocusLocked());
        camera(CameraEx.AutoFocusDoneListener.STATUS_CLEAR);
        assertFalse(c.isFocusLocked());
    }

    @Test
    public void manualFocusIsNeverGreen() {
        mode("manual");
        c.startAutoFocus();
        camera(CameraEx.AutoFocusDoneListener.STATUS_LOCK);
        assertFalse(c.isFocusLocked());
    }

    @Test
    public void lateOrUnaskedAnswersAreIgnored() {
        camera(CameraEx.AutoFocusDoneListener.STATUS_LOCK);
        assertFalse("no half-press", c.isFocusLocked());
        c.startAutoFocus();
        camera(CameraEx.AutoFocusDoneListener.STATUS_LOCK);
        c.takePicture();
        assertFalse("shot taken", c.isFocusLocked());
        camera(CameraEx.AutoFocusDoneListener.STATUS_LOCK);
        assertFalse("answer after the shot", c.isFocusLocked());
    }

    @Test
    public void releaseClearsItAndTheListener() {
        c.startAutoFocus();
        camera(CameraEx.AutoFocusDoneListener.STATUS_LOCK);
        c.release("test");
        assertFalse(c.isFocusLocked());
        assertNull(sony.focus);
    }

    @Test
    public void aBodyWithoutTheListenerStillFocusesAndShoots() throws Exception {
        set(c, "camEx", new CameraEx() {
            @Override public void release() { }
            @Override public void cancelTakePicture() { }
        });
        Method m = SonyCameraController.class.getDeclaredMethod("wireFocusWatch");
        m.setAccessible(true);
        m.invoke(c);
        c.startAutoFocus();
        assertTrue(c.takePicture());
        assertFalse(c.isFocusLocked());
    }
}
