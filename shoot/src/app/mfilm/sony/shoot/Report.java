package app.mfilm.sony.shoot;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStreamWriter;
import java.io.Writer;

/**
 * Writes the report line by line to MFILM/SHOOT.TXT and to the screen. The file
 * is appended to, so a run that leaves the app (PLAYBACK key, crash, battery)
 * keeps the lines of the earlier sessions. Each line is flushed.
 */
final class Report {
    interface Listener {
        void onLine(String line);
    }

    private final Listener listener;
    private Writer out;
    private FileOutputStream fos;
    private final long t0 = System.currentTimeMillis();

    Report(Listener listener) {
        this.listener = listener;
    }

    synchronized void open(File file) {
        try {
            File dir = file.getParentFile();
            if (dir != null && !dir.isDirectory()) dir.mkdirs();
            fos = new FileOutputStream(file, true);
            out = new OutputStreamWriter(fos, "UTF-8");
        } catch (IOException e) {
            out = null;
            line("WARN cannot write report file " + file + ": " + e);
        }
    }

    /**
     * Asks the card to keep what is written so far (fsync). Used before the screen tells the user
     * to pull the battery or before the app closes itself on purpose. Returns the time or the error.
     */
    synchronized String sync() {
        if (out == null || fos == null) return "no report file";
        try {
            long t = System.currentTimeMillis();
            out.flush();
            fos.getFD().sync();
            return "report synced in " + (System.currentTimeMillis() - t) + " ms";
        } catch (Throwable e) {
            return "report sync failed: " + e;
        }
    }

    synchronized void line(String s) {
        long t = System.currentTimeMillis() - t0;
        String l = String.format("[%6.1fs] %s", t / 1000.0, s);
        if (out != null) {
            try {
                out.write(l);
                out.write("\r\n");
                out.flush();
            } catch (IOException e) {
                out = null;
            }
            // 0.2.3 lost every line of one launch when the camera restarted: results go to the card now.
            if (out != null && fos != null && (s.startsWith("RESULT") || s.startsWith("STOP") || s.startsWith("FAIL")
                    || s.startsWith("RESTORE") || s.startsWith("========"))) {
                try {
                    fos.getFD().sync();
                } catch (Throwable ignored) {
                    // keep writing even if one sync fails
                }
            }
        }
        if (listener != null) listener.onLine(l);
    }

    synchronized void close() {
        if (out != null) {
            try {
                out.close();
            } catch (IOException ignored) {
                // nothing to do
            }
            out = null;
        }
    }
}
