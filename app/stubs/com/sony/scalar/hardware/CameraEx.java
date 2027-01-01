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

    /** Reached by reflection only; these are here so the PC tests can answer as the camera does. */
    public static final int ZOOM_DIRECTION_TELE = 0;
    public static final int ZOOM_DIRECTION_WIDE = 1;

    public interface PowerZoomListener {
        int STATUS_AVAILABLE = 1;
        int STATUS_UNAVAILABLE = 2;
        int STATUS_INAPPLICABLE = 3;

        void onChanged(int status, CameraEx camera);
    }

    public static class ZoomInfo {
        public int opticalPosition;
        public int opticalMagnification;
        public int digitalMagnification;
        public boolean stopped;
    }

    public interface ZoomChangeListener {
        void onChanged(ZoomInfo info, CameraEx camera);
    }

    /** Reached by reflection only; here so the PC tests can answer as the camera does. */
    public interface PreviewMagnificationListener {
        void onChanged(boolean on, int factor, int level, android.util.Pair position, CameraEx camera);
        void onInfoUpdated(boolean on, android.util.Pair position, CameraEx camera);
    }
}
