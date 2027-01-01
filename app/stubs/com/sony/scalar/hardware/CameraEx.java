package com.sony.scalar.hardware;

import android.hardware.Camera;

/**
 * COMPILE-ONLY stub for Sony firmware CameraEx (never packaged into classes.dex).
 * Verified against A5000 firmware 1.10 CAMERAEX.TXT dump in phase 1b.
 */
public class CameraEx {
    public static CameraEx open(int id, OpenOptions options) { throw new RuntimeException("stub"); }
    public Camera getNormalCamera() { throw new RuntimeException("stub"); }
    public void release() { throw new RuntimeException("stub"); }
    public void cancelTakePicture() { throw new RuntimeException("stub"); }
    public final void setShutterListener(ShutterListener l) { throw new RuntimeException("stub"); }
    public final void setErrorCallback(ErrorCallback cb) { throw new RuntimeException("stub"); }

    public static class OpenOptions {
    }

    public interface ShutterListener {
        void onShutter(int status, CameraEx camera);
    }

    public interface ErrorCallback {
        void onError(int error, CameraEx camera);
    }

    /** Reached by reflection only; here so the PC tests can answer as the camera does. */
    public interface AutoFocusDoneListener {
        int STATUS_CLEAR = 0;
        int STATUS_LOCK = 1;
        int STATUS_LOCK_WARN = 2;
        int STATUS_WORKING = 3;
        int STATUS_CONTINUOUS = 4;

        void onDone(int status, int[] areas, CameraEx camera);
    }
}
