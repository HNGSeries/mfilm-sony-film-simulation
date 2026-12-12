package app.mfilm.sony.roll;

import java.io.File;
import java.io.IOException;
import java.io.UnsupportedEncodingException;
import java.util.LinkedList;
import java.util.Locale;

/**
 * Crash-safe diagnostic log written to MFILM/MFILM.LOG via AtomicCardIo.
 *
 * Phase 1b (probe 0.2.5) proved that keeping a log file open for append on the A5000 loses
 * the entire file on battery pull even after fsync. AppLogger therefore keeps a small bounded
 * ring buffer in memory (~10 KB max) and flushes atomically at checkpoints (launch, roll start,
 * shot saved, error, rewind, onPause).
 */
public final class AppLogger {
    public static final String LOG_FILE = "MFILM.LOG";
    private static final int MAX_LINES = 150;

    private final File mfilmDir;
    private final long t0 = System.currentTimeMillis();
    private final LinkedList<String> lines = new LinkedList<String>();

    public AppLogger(File mfilmDir) {
        this.mfilmDir = mfilmDir;
        loadExistingTail();
    }

    private void loadExistingTail() {
        if (mfilmDir == null || !mfilmDir.isDirectory()) return;
        AtomicCardIo.recoverAtomic(mfilmDir, LOG_FILE, AtomicCardIo.NON_EMPTY);
        File f = new File(mfilmDir, LOG_FILE);
        if (!f.exists()) return;
        try {
            String text = new String(AtomicCardIo.readFile(f), "UTF-8");
            String[] existing = text.split("\r?\n");
            int start = Math.max(0, existing.length - (MAX_LINES / 2));
            for (int i = start; i < existing.length; i++) {
                if (existing[i].length() > 0) lines.add(existing[i]);
            }
        } catch (IOException ignored) {
            // start fresh if old log cannot be read
        }
    }

    public synchronized void info(String msg) {
        long dt = System.currentTimeMillis() - t0;
        String line = String.format(Locale.US, "[%6.1fs] %s", dt / 1000.0, msg);
        lines.add(line);
        while (lines.size() > MAX_LINES) lines.removeFirst();
    }

    /** Atomically writes the ring buffer to MFILM/MFILM.LOG. Swallows I/O errors so logging never crashes shooting. */
    public synchronized void flushAtomic() {
        if (mfilmDir == null) return;
        StringBuilder sb = new StringBuilder();
        for (String line : lines) {
            sb.append(line).append('\n');
        }
        byte[] bytes;
        try {
            bytes = sb.toString().getBytes("UTF-8");
        } catch (UnsupportedEncodingException e) {
            bytes = sb.toString().getBytes();
        }
        try {
            AtomicCardIo.writeAtomic(mfilmDir, LOG_FILE, bytes);
        } catch (IOException ignored) {
            // never disrupt camera capture because of a diagnostic log
        }
    }
}
