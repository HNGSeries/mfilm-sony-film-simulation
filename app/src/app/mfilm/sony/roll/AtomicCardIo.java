package app.mfilm.sony.roll;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;

/**
 * Crash-safe SD card I/O enforcing every A5000 hardware limit proven in phase 1b (probe 0.2.3-0.2.5):
 * 1. Strict 8.3 filenames only (<=8 base chars, <=3 extension chars, ASCII uppercase/digits/_/-).
 * 2. Never opens the same file for reading and writing at once (A5000 returns EBUSY).
 * 3. Never holds an open append handle (A5000 loses unclosed data on battery pull even after fsync).
 * 4. Writes full content to .TMP -> flush -> fsync -> close -> rename over target.
 *    If rename fails because target exists (FAT32), moves target -> .BAK first, renames .TMP -> target,
 *    then deletes .BAK. On next launch, recoverAtomic() restores from .TMP or .BAK if power dropped mid-swap,
 *    and promotes a valid newer .TMP over an older valid target when preferred by the caller.
 */
public final class AtomicCardIo {
    public interface Validator {
        boolean isValid(byte[] data);
    }

    public interface Preference {
        /** Returns true if a valid .TMP candidate should replace an already-valid target file. */
        boolean preferOver(byte[] candidate, byte[] current);
    }

    public static final Validator NON_EMPTY = new Validator() {
        public boolean isValid(byte[] data) {
            return data != null && data.length > 0;
        }
    };

    private AtomicCardIo() {}

    /** Returns true if name is a valid 8.3 filename accepted by the A5000 SD card driver. */
    public static boolean isValid83Name(String name) {
        if (name == null || name.length() == 0 || name.length() > 12) return false;
        int dot = name.indexOf('.');
        String base;
        String ext;
        if (dot < 0) {
            base = name;
            ext = "";
        } else {
            if (name.indexOf('.', dot + 1) >= 0) return false;
            base = name.substring(0, dot);
            ext = name.substring(dot + 1);
            if (ext.length() == 0 || ext.length() > 3) return false;
        }
        if (base.length() == 0 || base.length() > 8) return false;
        return is83Chars(base) && is83Chars(ext);
    }

    private static boolean is83Chars(String s) {
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            boolean ok = (c >= 'A' && c <= 'Z') || (c >= '0' && c <= '9') || c == '_' || c == '-';
            if (!ok) return false;
        }
        return true;
    }

    public static void require83Name(String name) {
        if (!isValid83Name(name)) {
            throw new IllegalArgumentException("Filename is not strict 8.3 uppercase: " + name);
        }
    }

    /** Derives an 8.3 sibling name by swapping extension (e.g. ROLL_001.TXT -> ROLL_001.TMP). */
    public static String siblingName(String targetName, String newExt) {
        require83Name(targetName);
        int dot = targetName.indexOf('.');
        String base = dot < 0 ? targetName : targetName.substring(0, dot);
        String out = base + "." + newExt;
        require83Name(out);
        return out;
    }

    /** Reads a whole file cleanly and closes the handle before returning. Returns empty array if missing. */
    public static byte[] readFile(File f) throws IOException {
        if (f == null || !f.exists() || !f.isFile()) return new byte[0];
        FileInputStream in = new FileInputStream(f);
        try {
            ByteArrayOutputStream out = new ByteArrayOutputStream((int) Math.min(Math.max(f.length(), 64), 1024 * 1024));
            byte[] buf = new byte[4096];
            int n;
            while ((n = in.read(buf)) >= 0) {
                if (n > 0) out.write(buf, 0, n);
            }
            return out.toByteArray();
        } finally {
            try {
                in.close();
            } catch (IOException ignored) {
                // nothing to do on close of read-only stream
            }
        }
    }

    /**
     * Writes bytes atomically to dir/targetName using .TMP + fsync + close + rename (with .BAK fallback).
     * Never touches any file outside dir.
     */
    public static void writeAtomic(File dir, String targetName, byte[] data) throws IOException {
        require83Name(targetName);
        if (dir == null) throw new IOException("Target directory is null");
        if (!dir.isDirectory() && !dir.mkdirs()) {
            throw new IOException("Cannot create directory " + dir);
        }
        String tmpName = siblingName(targetName, "TMP");
        String bakName = siblingName(targetName, "BAK");
        File target = new File(dir, targetName);
        File tmp = new File(dir, tmpName);
        File bak = new File(dir, bakName);

        // 1. Write full data to .TMP, flush, fsync, and close BEFORE any rename.
        FileOutputStream fos = new FileOutputStream(tmp, false);
        boolean closed = false;
        try {
            fos.write(data);
            fos.flush();
            fos.getFD().sync();
            fos.close();
            closed = true;
        } finally {
            if (!closed) {
                try {
                    fos.close();
                } catch (IOException ignored) {
                    // keep original exception
                }
            }
        }

        // 2. Direct atomic rename (works on POSIX and some FAT32 drivers).
        if (tmp.renameTo(target)) {
            if (bak.exists()) bak.delete();
            return;
        }

        // 3. FAT32 fallback: move target -> .BAK first so a battery pull never leaves zero copies.
        if (bak.exists()) bak.delete();
        boolean backedUp = false;
        if (target.exists()) {
            if (target.renameTo(bak)) {
                backedUp = true;
            } else {
                // Last resort if rename-to-bak also fails: delete target only after .TMP is synced.
                if (!target.delete()) {
                    throw new IOException("Cannot replace existing file " + target.getName());
                }
            }
        }
        if (!tmp.renameTo(target)) {
            if (backedUp && !target.exists()) bak.renameTo(target);
            throw new IOException("Cannot rename " + tmp.getName() + " to " + target.getName());
        }
        if (backedUp && bak.exists()) {
            bak.delete();
        }
    }

    /** Startup recovery with default preference (keeps valid target). */
    public static String recoverAtomic(File dir, String targetName, Validator validator) {
        return recoverAtomic(dir, targetName, validator, null);
    }

    /**
     * Startup recovery for an atomic file (targetName + .TMP + .BAK) after a battery pull or crash.
     * If both target and .TMP are valid and preference.preferOver(tmp, target) returns true,
     * promotes .TMP safely over target (with .BAK fallback) instead of deleting the newer .TMP.
     * Returns a short note if recovery acted, or null if everything was already clean.
     */
    public static String recoverAtomic(File dir, String targetName, Validator validator, Preference preference) {
        require83Name(targetName);
        if (dir == null || !dir.isDirectory()) return null;
        Validator v = validator != null ? validator : NON_EMPTY;
        File target = new File(dir, targetName);
        File tmp = new File(dir, siblingName(targetName, "TMP"));
        File bak = new File(dir, siblingName(targetName, "BAK"));

        byte[] targetBytes = readIfValid(target, v);
        byte[] tmpBytes = readIfValid(tmp, v);

        if (targetBytes != null) {
            if (tmpBytes != null && preference != null && preference.preferOver(tmpBytes, targetBytes)) {
                if (promoteOverValidTarget(tmp, target, bak)) {
                    return "promoted newer " + tmp.getName() + " over " + targetName;
                }
                return "WARN could not promote newer " + tmp.getName() + " over " + targetName;
            }
            boolean cleaned = false;
            if (tmp.exists()) cleaned |= tmp.delete();
            if (bak.exists()) cleaned |= bak.delete();
            return cleaned ? ("cleaned leftover tmp/bak for " + targetName) : null;
        }

        // Target is missing or corrupt (e.g. battery pulled right between target->bak and tmp->target).
        // Prefer .TMP if valid (newer write), otherwise fall back to .BAK (previous good state).
        if (tmpBytes != null) {
            if (target.exists()) target.delete();
            if (tmp.renameTo(target)) {
                if (bak.exists()) bak.delete();
                return "recovered " + targetName + " from " + tmp.getName();
            }
        }
        if (readIfValid(bak, v) != null) {
            if (target.exists()) target.delete();
            if (bak.renameTo(target)) {
                if (tmp.exists()) tmp.delete();
                return "recovered " + targetName + " from " + bak.getName();
            }
        }
        return null;
    }

    private static boolean promoteOverValidTarget(File tmp, File target, File bak) {
        if (tmp.renameTo(target)) {
            if (bak.exists()) bak.delete();
            return true;
        }
        if (bak.exists()) bak.delete();
        boolean backedUp = target.renameTo(bak);
        if (!backedUp) {
            return false;
        }
        if (tmp.renameTo(target)) {
            if (bak.exists()) bak.delete();
            return true;
        }
        if (!target.exists()) {
            bak.renameTo(target);
        }
        return false;
    }

    private static byte[] readIfValid(File f, Validator v) {
        if (!f.exists() || !f.isFile() || f.length() <= 0) return null;
        try {
            byte[] data = readFile(f);
            return v.isValid(data) ? data : null;
        } catch (IOException e) {
            return null;
        }
    }
}
