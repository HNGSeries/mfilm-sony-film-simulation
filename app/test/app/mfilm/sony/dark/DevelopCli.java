package app.mfilm.sony.dark;

import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;

/**
 * Develops an ARW on a computer with the camera's own developer, to look at the result and time it.
 *
 *   java [-Dthreads=4] [-Dgrain=0] [-Dnative=0] [-Djava.library.path=build/native-host] -cp ... app.mfilm.sony.dark.DevelopCli frame.ARW out.JPG portra400
 *        [scale] [looks dir] [date stamp]
 */
public final class DevelopCli {
    public static void main(String[] a) throws Exception {
        File arw = new File(a[0]);
        File out = new File(a[1]);
        String key = a[2];
        FilmDeveloper.Options o = new FilmDeveloper.Options();
        if (a.length > 3) o.scale = Integer.parseInt(a[3]);
        String looks = a.length > 4 ? a[4] : "app/assets/looks";
        if (a.length > 5) o.stamp = a[5];
        o.threads = Integer.getInteger("threads", 0);
        o.grain = Integer.getInteger("grain", 1) != 0;
        o.useNative = Integer.getInteger("native", 1) != 0;
        FilmLook look = FilmLook.of(key);
        if (look == null) throw new IllegalArgumentException("no such film: " + key);
        InputStream in = new FileInputStream(new File(looks, key + ".lut"));
        byte[] lut;
        try {
            lut = FilmDeveloper.readLut(in);
        } finally {
            in.close();
        }
        final int[] pv = new int[2];
        FilmDeveloper.Result r = FilmDeveloper.develop(arw, out, look, lut, o, new FilmDeveloper.Watcher() {
            public void progress(int stage, int permille) {
            }

            public boolean cancelled() {
                return false;
            }

            public void preview(int[] argb, int width, int height) {
                pv[0] = width;
                pv[1] = height;
            }
        });
        System.out.println(out.getName() + " " + r.width + "x" + r.height + " ev=" + r.ev + " read=" + r.readMs
                + "ms total=" + r.totalMs + "ms (threads=" + r.threads + " io=" + r.ioMs + " decode=" + r.decodeMs
                + " pixel=" + r.pixelMs + " jpeg=" + r.jpegMs + " native=" + r.nativeUsed + ") preview=" + pv[0] + "x" + pv[1] + " bytes="
                + out.length());
    }
}
