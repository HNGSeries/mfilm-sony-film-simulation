package app.mfilm.sony.roll;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;

/**
 * #15 (A5000 fw 1.10, RAW only, opened in speed-priority continuous): after every press the screen showed
 * SAVING and the camera switched itself off with no file written, and MFILM.LOG kept nothing of the shot,
 * because the log is written to the card only at checkpoints. These helpers let the shot watcher write a few
 * short heartbeat lines (and the log) while a shot saves, so the next log shows how far a shot got, whether
 * the UI thread was stuck, how much CPU M-Film used and how much memory was free. Read-only: the only files
 * read are /proc/loadavg and /proc/meminfo. (Ported from the #11 a5100 diagnostic build, not released.)
 */
public final class ShotDiag {
    /** Elapsed ms after the shutter press at which a heartbeat line is written and the log flushed. */
    static final long[] HEARTBEAT_MS = {250L, 500L, 1000L, 2000L, 3000L, 5000L, 8000L, 12000L, 15000L};

    private ShotDiag() {}

    /** True when heartbeat number {@code sent} (0-based) is due at {@code elapsedMs}. */
    public static boolean heartbeatDue(long elapsedMs, int sent) {
        return sent >= 0 && sent < HEARTBEAT_MS.length && elapsedMs >= HEARTBEAT_MS[sent];
    }

    /** Index of the next heartbeat after the ones already due at {@code elapsedMs} (skips missed ones). */
    public static int nextHeartbeat(long elapsedMs, int sent) {
        int i = Math.max(0, sent);
        while (i < HEARTBEAT_MS.length && elapsedMs >= HEARTBEAT_MS[i]) i++;
        return i;
    }

    /** "free=12MB cached=30MB" from /proc/meminfo text, "?" for a value that is missing. */
    public static String memSummary(String meminfo) {
        return "free=" + kbToMb(meminfoKb(meminfo, "MemFree")) + " cached=" + kbToMb(meminfoKb(meminfo, "Cached"));
    }

    /** The kB value of one /proc/meminfo key, or -1. */
    public static long meminfoKb(String meminfo, String key) {
        if (meminfo == null || key == null) return -1L;
        String[] lines = meminfo.split("\n");
        for (int i = 0; i < lines.length; i++) {
            String l = lines[i].trim();
            if (!l.startsWith(key + ":")) continue;
            String rest = l.substring(key.length() + 1).trim();
            int sp = rest.indexOf(' ');
            String num = sp > 0 ? rest.substring(0, sp) : rest;
            try {
                return Long.parseLong(num.trim());
            } catch (NumberFormatException e) {
                return -1L;
            }
        }
        return -1L;
    }

    private static String kbToMb(long kb) {
        return kb < 0 ? "?" : ((kb + 512L) / 1024L) + "MB";
    }

    /** The 1-minute load from /proc/loadavg text, or "?". */
    public static String load1(String loadavg) {
        if (loadavg == null) return "?";
        String t = loadavg.trim();
        int sp = t.indexOf(' ');
        String first = sp > 0 ? t.substring(0, sp) : t;
        return first.length() > 0 && first.length() <= 8 ? first : "?";
    }

    /** CPU M-Film used between two readings, as a share of the wall time ("85%"), or "?". */
    public static String cpuShare(long cpuMsDelta, long wallMsDelta) {
        if (cpuMsDelta < 0 || wallMsDelta <= 0) return "?";
        return Math.round(cpuMsDelta * 100.0 / wallMsDelta) + "%";
    }

    /** Reads at most {@code max} bytes of a small text file (e.g. /proc/meminfo), or null. */
    public static String readSmall(File f, int max) {
        FileInputStream in = null;
        try {
            in = new FileInputStream(f);
            byte[] buf = new byte[max];
            int len = 0;
            while (len < max) {
                int r = in.read(buf, len, max - len);
                if (r < 0) break;
                len += r;
            }
            return new String(buf, 0, len, "US-ASCII");
        } catch (IOException e) {
            return null;
        } catch (RuntimeException e) {
            return null;
        } finally {
            if (in != null) {
                try {
                    in.close();
                } catch (IOException ignored) {
                }
            }
        }
    }
}
