package com.sony.scalar.hardware;

import android.hardware.Camera;

/**
 * COMPILE-ONLY stub. The real class lives in the camera firmware. This file is
 * written by us from the public method signatures (names and types only) so
 * javac can check our calls; the build script never puts it into the APK.
 * Only the members the 1b probe uses are listed.
 */
public class CameraEx {
    public static CameraEx open(int id, OpenOptions options) { throw new RuntimeException("stub"); }
    public Camera getNormalCamera() { throw new RuntimeException("stub"); }
    public void release() { throw new RuntimeException("stub"); }
    public void cancelTakePicture() { throw new RuntimeException("stub"); }
    public ParametersModifier createParametersModifier(Camera.Parameters p) { throw new RuntimeException("stub"); }
    public final void setShutterListener(ShutterListener l) { throw new RuntimeException("stub"); }
    public final void setErrorCallback(ErrorCallback cb) { throw new RuntimeException("stub"); }

    public static class OpenOptions {
    }

    public interface ShutterListener {
        void onShutter(int status, CameraEx camera);
    }

    // setStoreImageCompleteListener is not in this stub: on the A5000 (0.2.0) a class built against a
    // guessed StoreImageCompleteListener failed to load. The app now finds the real type by reflection.

    public interface ErrorCallback {
        void onError(int error, CameraEx camera);
    }

    public class ParametersModifier {
        public String getColorMode() { throw new RuntimeException("stub"); }
        public void setColorMode(String v) { throw new RuntimeException("stub"); }
        public java.util.List getSupportedColorModes() { throw new RuntimeException("stub"); }
        public String getPictureEffect() { throw new RuntimeException("stub"); }
        public void setPictureEffect(String v) { throw new RuntimeException("stub"); }
        public java.util.List getSupportedPictureEffects() { throw new RuntimeException("stub"); }
        public String getPictureStorageFormat() { throw new RuntimeException("stub"); }
        public String getDriveMode() { throw new RuntimeException("stub"); }
        public int getContrast() { throw new RuntimeException("stub"); }
        public int getSaturation() { throw new RuntimeException("stub"); }
        public int getSharpness() { throw new RuntimeException("stub"); }
    }
}
