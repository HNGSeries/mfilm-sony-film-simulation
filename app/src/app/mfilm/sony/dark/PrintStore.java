package app.mfilm.sony.dark;

import java.io.File;
import java.util.Locale;

/**
 * Where the darkroom keeps its prints: MFILM/ROLL001/R001_F01.JPG (strict 8.3 names, like every file
 * M-Film writes). DCIM is never written to, so Sony's own playback does not list the prints; M-Film's
 * print viewer and a computer do.
 */
public final class PrintStore {
    private PrintStore() {
    }

    public static File rollDir(File mfilmDir, int rollNumber) {
        return new File(mfilmDir, String.format(Locale.US, "ROLL%03d", rollNumber));
    }

    public static File printFile(File mfilmDir, int rollNumber, int frameNo) {
        return new File(rollDir(mfilmDir, rollNumber),
                String.format(Locale.US, "R%03d_F%02d.JPG", rollNumber, frameNo));
    }

    public static boolean hasPrint(File mfilmDir, int rollNumber, int frameNo) {
        File f = printFile(mfilmDir, rollNumber, frameNo);
        return f.isFile() && f.length() > 0;
    }

    /** Leftovers of a print that was being written when the camera lost power. */
    public static void sweepTemp(File mfilmDir, int rollNumber) {
        File[] fs = rollDir(mfilmDir, rollNumber).listFiles();
        if (fs == null) return;
        for (int i = 0; i < fs.length; i++) {
            if (fs[i].getName().toUpperCase(Locale.US).endsWith(".TMP")) fs[i].delete();
        }
    }
}
