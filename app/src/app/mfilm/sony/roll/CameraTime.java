package app.mfilm.sony.roll;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.text.ParseException;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * Camera-clock time source for roll logs (fixes the 1970 dates seen in 0.3.0 run r1).
 *
 * Verified on A5000 fw 1.10: the Android system clock runs from 1970 and is NOT synced to the camera RTC,
 * while the review callback (TakenPhotoInfo rec* fields) and the EXIF DateTime of every JPG/ARW carry the
 * real camera clock (probe 0.2.2: 2026-12-12 21:32; probe 0.2.5 after a battery pull: RTC reset to 2014-01-01).
 *
 * Rules:
 * - A frame is stamped with the camera's own time (review rec* fields, else EXIF in the file, read-only),
 *   even when the camera clock is unset, so the roll log always matches the photo's EXIF.
 * - Each camera time teaches an offset to the Android clock; loaded=/rewound use Android time + that offset.
 * - Without any camera time yet, Android time is used only if it looks real (year >= 2020).
 * - The "clock unset" warning comes from the camera year (< 2020), never from the Android clock.
 */
public final class CameraTime {
    public static final int MIN_VALID_YEAR = 2020;
    /** Below this year a timestamp came from the unsynced Android clock (1970), not the camera. */
    public static final int MIN_SANE_YEAR = 2000;
    public static final int EXIF_READ_BYTES = 64 * 1024;

    private static final Object LOCK = new Object();
    private static boolean offsetKnown;
    private static long offsetMs;
    private static int lastCameraYear = -1;

    private CameraTime() {}

    /** Formats camera rec* fields, or null when any field is out of range. */
    public static String fromFields(int year, int month, int day, int hour, int minute, int second) {
        if (year < 1980 || year > 2099 || month < 1 || month > 12 || day < 1 || day > 31
                || hour < 0 || hour > 23 || minute < 0 || minute > 59 || second < 0 || second > 59) {
            return null;
        }
        return String.format(Locale.US, "%04d-%02d-%02d %02d:%02d:%02d", year, month, day, hour, minute, second);
    }

    public static int yearOf(String ts) {
        if (ts == null || ts.length() < 4) return -1;
        int y = 0;
        for (int i = 0; i < 4; i++) {
            char c = ts.charAt(i);
            if (c < '0' || c > '9') return -1;
            y = y * 10 + (c - '0');
        }
        return y;
    }

    /** True when the timestamp came from a set camera clock (year >= 2020). */
    public static boolean isPlausible(String ts) {
        return yearOf(ts) >= MIN_VALID_YEAR;
    }

    /** True for 1970-style Android-clock timestamps that should be replaced once a camera time is known. */
    public static boolean isEpochGarbage(String ts) {
        int y = yearOf(ts);
        return y < MIN_SANE_YEAR;
    }

    public static long parseMs(String ts) {
        if (ts == null) return -1L;
        try {
            SimpleDateFormat f = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US);
            f.setLenient(false);
            Date d = f.parse(ts);
            return d.getTime();
        } catch (ParseException e) {
            return -1L;
        }
    }

    public static String formatMs(long ms) {
        return new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(new Date(ms));
    }

    /** Learns the camera-vs-Android clock offset from a camera timestamp observed at androidNowMs. */
    public static void learn(String cameraTs, long androidNowMs) {
        long cam = parseMs(cameraTs);
        if (cam < 0) return;
        synchronized (LOCK) {
            offsetMs = cam - androidNowMs;
            offsetKnown = true;
            lastCameraYear = yearOf(cameraTs);
        }
    }

    /** Best current time: Android + camera offset, else Android if it looks real, else null. */
    public static String bestNow(long androidNowMs) {
        synchronized (LOCK) {
            if (offsetKnown) return formatMs(androidNowMs + offsetMs);
        }
        String android = formatMs(androidNowMs);
        return isPlausible(android) ? android : null;
    }

    public static boolean hasCameraTime() {
        synchronized (LOCK) {
            return offsetKnown;
        }
    }

    /** True only when the camera itself reported a year before 2020 (e.g. RTC reset to 2014 after battery pull). */
    public static boolean cameraClockUnset() {
        synchronized (LOCK) {
            return lastCameraYear > 0 && lastCameraYear < MIN_VALID_YEAR;
        }
    }

    public static void resetForTests() {
        synchronized (LOCK) {
            offsetKnown = false;
            offsetMs = 0L;
            lastCameraYear = -1;
        }
    }

    // ------------------------------------------------------------------ EXIF (read-only)

    /** Reads the first 64 KB of a DCIM JPG/ARW (read-only) and returns its EXIF time, or null. */
    public static String readExifDateTime(File photo) {
        if (photo == null || !photo.isFile()) return null;
        FileInputStream in = null;
        try {
            in = new FileInputStream(photo);
            byte[] buf = new byte[EXIF_READ_BYTES];
            int len = 0;
            while (len < buf.length) {
                int r = in.read(buf, len, buf.length - len);
                if (r < 0) break;
                len += r;
            }
            return parseExifDateTime(buf, len);
        } catch (IOException e) {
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

    /** Parses DateTimeOriginal (else DateTime) from JPEG APP1 Exif or a TIFF/ARW header; "YYYY-MM-DD HH:MM:SS". */
    public static String parseExifDateTime(byte[] buf, int len) {
        if (buf == null) return null;
        len = Math.min(len, buf.length);
        String found = null;
        if (len >= 4 && (buf[0] & 0xFF) == 0xFF && (buf[1] & 0xFF) == 0xD8) {
            int pos = 2;
            while (pos + 4 <= len) {
                if ((buf[pos] & 0xFF) != 0xFF) break;
                int marker = buf[pos + 1] & 0xFF;
                if (marker == 0xD8 || marker == 0x01 || (marker >= 0xD0 && marker <= 0xD7)) {
                    pos += 2;
                    continue;
                }
                if (marker == 0xDA || marker == 0xD9) break;
                int segLen = ((buf[pos + 2] & 0xFF) << 8) | (buf[pos + 3] & 0xFF);
                if (segLen < 2) break;
                if (marker == 0xE1 && segLen >= 8 && pos + 10 <= len
                        && buf[pos + 4] == 'E' && buf[pos + 5] == 'x' && buf[pos + 6] == 'i' && buf[pos + 7] == 'f'
                        && buf[pos + 8] == 0 && buf[pos + 9] == 0) {
                    found = parseTiff(buf, pos + 10, Math.min(len, pos + 2 + segLen));
                    break;
                }
                pos += 2 + segLen;
            }
        } else if (len >= 8 && ((buf[0] == 'I' && buf[1] == 'I') || (buf[0] == 'M' && buf[1] == 'M'))) {
            found = parseTiff(buf, 0, len);
        }
        if (found == null) found = scanForDateTime(buf, len);
        return found;
    }

    private static String parseTiff(byte[] b, int base, int end) {
        if (base + 8 > end) return null;
        boolean le = b[base] == 'I' && b[base + 1] == 'I';
        boolean be = b[base] == 'M' && b[base + 1] == 'M';
        if (!le && !be) return null;
        if (u16(b, base + 2, le) != 42) return null;
        long ifd0 = u32(b, base + 4, le);
        String dateTime = null;
        long exifIfd = -1;
        int p = (int) (base + ifd0);
        if (ifd0 <= 0 || p + 2 > end) return null;
        int n = u16(b, p, le);
        for (int i = 0; i < n; i++) {
            int e = p + 2 + i * 12;
            if (e + 12 > end) break;
            int tag = u16(b, e, le);
            if (tag == 0x0132) {
                dateTime = asciiDate(b, base, e, end, le);
            } else if (tag == 0x8769) {
                exifIfd = u32(b, e + 8, le);
            }
        }
        if (exifIfd > 0) {
            int q = (int) (base + exifIfd);
            if (q + 2 <= end) {
                int m = u16(b, q, le);
                for (int i = 0; i < m; i++) {
                    int e = q + 2 + i * 12;
                    if (e + 12 > end) break;
                    if (u16(b, e, le) == 0x9003) {
                        String orig = asciiDate(b, base, e, end, le);
                        if (orig != null) return orig;
                    }
                }
            }
        }
        return dateTime;
    }

    private static String asciiDate(byte[] b, int base, int entry, int end, boolean le) {
        int type = u16(b, entry + 2, le);
        long count = u32(b, entry + 4, le);
        if (type != 2 || count < 19) return null;
        long off = count <= 4 ? (entry + 8 - base) : u32(b, entry + 8, le);
        int s = (int) (base + off);
        if (off < 0 || s < 0 || s + 19 > end) return null;
        return exifToTimestamp(b, s);
    }

    private static String scanForDateTime(byte[] b, int len) {
        for (int i = 0; i + 19 <= len; i++) {
            if (b[i] >= '1' && b[i] <= '2') {
                String ts = exifToTimestamp(b, i);
                if (ts != null) return ts;
            }
        }
        return null;
    }

    /** "YYYY:MM:DD HH:MM:SS" at s -> "YYYY-MM-DD HH:MM:SS" if well-formed and in range, else null. */
    static String exifToTimestamp(byte[] b, int s) {
        final String pattern = "dddd:dd:dd dd:dd:dd";
        for (int i = 0; i < 19; i++) {
            char want = pattern.charAt(i);
            byte c = b[s + i];
            if (want == 'd') {
                if (c < '0' || c > '9') return null;
            } else if (c != want) {
                return null;
            }
        }
        int y = num(b, s, 4), mo = num(b, s + 5, 2), d = num(b, s + 8, 2);
        int h = num(b, s + 11, 2), mi = num(b, s + 14, 2), se = num(b, s + 17, 2);
        return fromFields(y, mo, d, h, mi, se);
    }

    private static int num(byte[] b, int s, int n) {
        int v = 0;
        for (int i = 0; i < n; i++) v = v * 10 + (b[s + i] - '0');
        return v;
    }

    private static int u16(byte[] b, int p, boolean le) {
        int a = b[p] & 0xFF, c = b[p + 1] & 0xFF;
        return le ? (a | (c << 8)) : ((a << 8) | c);
    }

    private static long u32(byte[] b, int p, boolean le) {
        long a = b[p] & 0xFF, c = b[p + 1] & 0xFF, d = b[p + 2] & 0xFF, e = b[p + 3] & 0xFF;
        return le ? (a | (c << 8) | (d << 16) | (e << 24)) : ((a << 24) | (d << 8) | (c << 16) | e);
    }
}
