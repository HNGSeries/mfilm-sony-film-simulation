package app.mfilm.sony.probe;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStreamWriter;
import java.io.Writer;

/**
 * Writes the probe report line by line to MFILM/PROBE.TXT on the card and to the
 * screen. Each line is flushed, so a crash still leaves everything before it.
 */
final class Report {
    interface Listener {
        void onLine(String line);
    }

    private final Listener listener;
    private Writer out;
    private final long t0 = System.currentTimeMillis();

    Report(Listener listener) {
        this.listener = listener;
    }

    synchronized void open(File file) {
        try {
            File dir = file.getParentFile();
            if (dir != null && !dir.isDirectory()) dir.mkdirs();
            out = new OutputStreamWriter(new FileOutputStream(file, false), "UTF-8");
        } catch (IOException e) {
            out = null;
            line("WARN cannot write report file " + file + ": " + e);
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
