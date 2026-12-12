package app.mfilm.sony.roll;

import java.io.UnsupportedEncodingException;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.zip.CRC32;

/**
 * In-memory model, Darkrooms-compatible formatter, and parser for MFILM/ROLL_nnn.TXT.
 *
 * Format matches D:\Claude\darkrooms\app\darkrooms\rolls.py parse_log() verbatim:
 *   roll=001
 *   film=portra400
 *   exposures=36
 *   loaded=2026-12-11 22:45:00
 *   # mfilm-sony 0.3.1
 *   1 DSC05542.ARW 2026-12-11 22:45:12 f/4.0
 *   # frame 1 dir=100 file=5542 crc=a1b2c3d4
 *   # rewound 2026-12-11 23:01:05
 *
 * Extra Sony metadata lives in "# ..." lines ignored by Darkrooms rolls.py.
 * Frame ordering relies strictly on sequential frame number and (dirNo, fileNo), never on clock time.
 */
public final class RollLog {
    public static final String APP_TAG = "# mfilm-sony 0.3.1";

    public static final class Frame {
        public final int no;
        public final String filename;
        public final String when;
        public final String fstop;     // e.g. "f/4.0" or null
        public final int dirNo;        // e.g. 100 or -1 if unknown
        public final int fileNo;       // e.g. 5542 or -1 if unknown
        public final boolean jpegOnly; // true if shot without ARW

        public Frame(int no, String filename, String when, String fstop, int dirNo, int fileNo, boolean jpegOnly) {
            this.no = no;
            this.filename = filename;
            this.when = when;
            this.fstop = fstop;
            this.dirNo = dirNo;
            this.fileNo = fileNo;
            this.jpegOnly = jpegOnly;
        }

        /** Darkrooms frame line: "<no> <FILENAME> YYYY-MM-DD HH:MM:SS[ f/4.0]" */
        public String dataLine() {
            StringBuilder sb = new StringBuilder();
            sb.append(no).append(' ').append(filename).append(' ').append(when);
            if (fstop != null && fstop.length() > 0) sb.append(' ').append(fstop);
            return sb.toString();
        }

        /** Comment line with Sony metadata + CRC32 over dataLine(); skipped by Darkrooms rolls.py. */
        public String metaCommentLine() {
            StringBuilder sb = new StringBuilder();
            sb.append("# frame ").append(no);
            if (dirNo >= 0) sb.append(" dir=").append(dirNo);
            if (fileNo >= 0) sb.append(" file=").append(fileNo);
            if (jpegOnly) sb.append(" jpeg_only=1");
            sb.append(" crc=").append(crcHex(dataLine()));
            return sb.toString();
        }
    }

    public static final class ParseResult {
        public final RollLog roll;
        public final int badCrcFrames;
        public final String error;

        ParseResult(RollLog roll, int badCrcFrames, String error) {
            this.roll = roll;
            this.badCrcFrames = badCrcFrames;
            this.error = error;
        }
    }

    public final int rollNumber;
    public final String filmKey;
    public final int exposures;
    /** Load time; backfilled once from frame 1 camera time if it came from the unsynced 1970 Android clock. */
    public String loaded;
    public String rewound; // null while roll is open
    public final List<Frame> frames = new ArrayList<Frame>();

    public RollLog(int rollNumber, String filmKey, int exposures, String loaded) {
        this.rollNumber = rollNumber;
        this.filmKey = filmKey;
        this.exposures = exposures;
        this.loaded = loaded;
    }

    public static String fileNameFor(int rollNumber) {
        if (rollNumber < 1 || rollNumber > 999) {
            throw new IllegalArgumentException("Roll number out of 8.3 range (1..999): " + rollNumber);
        }
        String name = String.format(Locale.US, "ROLL_%03d.TXT", rollNumber);
        AtomicCardIo.require83Name(name);
        return name;
    }

    public static int parseRollNumberFromFileName(String name) {
        if (name == null) return -1;
        String up = name.toUpperCase(Locale.US);
        if (!up.startsWith("ROLL_") || !up.endsWith(".TXT") || up.length() != 12) return -1;
        String num = up.substring(5, 8);
        try {
            int n = Integer.parseInt(num);
            return (n >= 1 && n <= 999) ? n : -1;
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    public String rollId() {
        return String.format(Locale.US, "%03d", rollNumber);
    }

    public boolean isRewound() {
        return rewound != null && rewound.length() > 0;
    }

    public boolean isFull() {
        return frames.size() >= exposures;
    }

    public int shotCount() {
        return frames.size();
    }

    public int remainingCount() {
        int rem = exposures - frames.size();
        return rem < 0 ? 0 : rem;
    }

    public int nextFrameNumber() {
        int maxNo = frames.size();
        for (int i = 0; i < frames.size(); i++) {
            if (frames.get(i).no > maxNo) maxNo = frames.get(i).no;
        }
        return maxNo + 1;
    }

    public Frame lastFrame() {
        return frames.isEmpty() ? null : frames.get(frames.size() - 1);
    }

    /** True if this (dirNo, fileNo) or filename is already recorded in the roll. */
    public boolean hasFrame(int dirNo, int fileNo, String filename) {
        for (int i = 0; i < frames.size(); i++) {
            Frame f = frames.get(i);
            if (dirNo >= 0 && fileNo >= 0 && f.dirNo == dirNo && f.fileNo == fileNo) return true;
            if (filename != null && f.filename != null && f.filename.equalsIgnoreCase(filename)
                    && (dirNo < 0 || f.dirNo < 0 || f.dirNo == dirNo)) {
                return true;
            }
        }
        return false;
    }

    /** Formats the full roll file for atomic write to MFILM/ROLL_nnn.TXT. */
    public String format() {
        return formatWithRewound(this.rewound);
    }

    /** Formats the full roll file with an explicit rewound timestamp without mutating in-memory state. */
    public String formatWithRewound(String rewoundTimestamp) {
        StringBuilder sb = new StringBuilder();
        sb.append("roll=").append(rollId()).append('\n');
        sb.append("film=").append(filmKey).append('\n');
        sb.append("exposures=").append(exposures).append('\n');
        sb.append("loaded=").append(loaded).append('\n');
        sb.append(APP_TAG).append('\n');
        for (int i = 0; i < frames.size(); i++) {
            Frame f = frames.get(i);
            sb.append(f.dataLine()).append('\n');
            sb.append(f.metaCommentLine()).append('\n');
        }
        if (rewoundTimestamp != null && rewoundTimestamp.length() > 0) {
            sb.append("# rewound ").append(rewoundTimestamp).append('\n');
        }
        return sb.toString();
    }

    public byte[] toUtf8Bytes() {
        return encodeUtf8(format());
    }

    public byte[] toUtf8BytesWithRewound(String rewoundTimestamp) {
        return encodeUtf8(formatWithRewound(rewoundTimestamp));
    }

    private static byte[] encodeUtf8(String s) {
        try {
            return s.getBytes("UTF-8");
        } catch (UnsupportedEncodingException e) {
            return s.getBytes();
        }
    }

    /**
     * Strict parser for ROLL_nnn.TXT.
     * Returns null if header is missing/invalid, any NUL byte is present, any frame CRC fails,
     * or expectedRollNumber >= 1 and header "roll=" disagrees with expectedRollNumber.
     */
    public static RollLog parse(byte[] data, int expectedRollNumber) {
        ParseResult res = parseDetailed(data, expectedRollNumber, false);
        return res.roll;
    }

    /**
     * Recovering parser for ROLL_nnn.TXT: still enforces strict header, NUL check, and filename
     * roll-number match, but preserves valid frames while skipping any single frame with a bad CRC.
     */
    public static ParseResult parseRecovering(byte[] data, int expectedRollNumber) {
        return parseDetailed(data, expectedRollNumber, true);
    }

    private static ParseResult parseDetailed(byte[] data, int expectedRollNumber, boolean dropBadCrcFrames) {
        if (data == null || data.length == 0) {
            return new ParseResult(null, 0, "empty file");
        }
        for (int i = 0; i < data.length; i++) {
            if (data[i] == 0) {
                return new ParseResult(null, 0, "NUL byte corruption");
            }
        }
        String text;
        try {
            text = new String(data, "UTF-8");
        } catch (UnsupportedEncodingException e) {
            text = new String(data);
        }
        if (text.length() > 0 && text.charAt(0) == '\uFEFF') {
            text = text.substring(1);
        }

        int headerRollNum = -1;
        boolean sawRollHeader = false;
        String film = null;
        int exposures = -1;
        String loaded = null;
        String rewound = null;
        int badCrcFrames = 0;
        List<Frame> parsedFrames = new ArrayList<Frame>();

        String[] lines = text.split("\r?\n");
        for (int i = 0; i < lines.length; i++) {
            String line = lines[i].trim();
            if (line.length() == 0) continue;
            if (line.startsWith("#")) {
                if (line.startsWith("# rewound ")) {
                    String ts = line.substring("# rewound ".length()).trim();
                    if (ts.length() >= 19) rewound = ts.substring(0, 19);
                } else if (line.startsWith("# frame ") && !parsedFrames.isEmpty()) {
                    Frame prev = parsedFrames.get(parsedFrames.size() - 1);
                    String[] toks = line.split("\\s+");
                    int metaNo = toks.length >= 3 ? parseInt(toks[2], -1) : -1;
                    if (metaNo == prev.no) {
                        int dir = prev.dirNo;
                        int file = prev.fileNo;
                        boolean jpgOnly = prev.jpegOnly;
                        String crc = null;
                        for (int t = 3; t < toks.length; t++) {
                            String tok = toks[t];
                            if (tok.startsWith("dir=")) dir = parseInt(tok.substring(4), dir);
                            else if (tok.startsWith("file=")) file = parseInt(tok.substring(5), file);
                            else if (tok.equals("jpeg_only=1")) jpgOnly = true;
                            else if (tok.startsWith("crc=")) crc = tok.substring(4);
                        }
                        if (crc != null && !crc.equalsIgnoreCase(crcHex(prev.dataLine()))) {
                            badCrcFrames++;
                            if (!dropBadCrcFrames) {
                                return new ParseResult(null, badCrcFrames, "CRC mismatch on frame " + prev.no);
                            }
                            parsedFrames.remove(parsedFrames.size() - 1);
                            continue;
                        }
                        parsedFrames.set(parsedFrames.size() - 1,
                                new Frame(prev.no, prev.filename, prev.when, prev.fstop, dir, file, jpgOnly));
                    }
                }
                continue;
            }
            int eq = line.indexOf('=');
            if ((eq > 0 && line.indexOf(' ') < 0) || (eq > 0 && line.startsWith("loaded="))) {
                String k = line.substring(0, eq).trim();
                String v = line.substring(eq + 1).trim();
                if ("roll".equals(k)) {
                    sawRollHeader = true;
                    headerRollNum = parseInt(v, -1);
                } else if ("film".equals(k)) {
                    film = v;
                } else if ("exposures".equals(k)) {
                    exposures = parseInt(v, exposures);
                } else if ("loaded".equals(k)) {
                    loaded = v;
                }
                continue;
            }
            String[] parts = line.split("\\s+");
            if (parts.length >= 4) {
                int no = parseInt(parts[0], -1);
                if (no > 0) {
                    String fname = parts[1];
                    String when = parts[2] + " " + parts[3];
                    String fstop = (parts.length >= 5 && parts[4].toLowerCase(Locale.US).startsWith("f/"))
                            ? parts[4] : null;
                    int guessedFile = parseDcfDigits(fname);
                    parsedFrames.add(new Frame(no, fname, when, fstop, -1, guessedFile,
                            fname.toUpperCase(Locale.US).endsWith(".JPG")));
                }
            }
        }

        int finalRollNum;
        if (expectedRollNumber >= 1) {
            if (sawRollHeader && headerRollNum != expectedRollNumber) {
                return new ParseResult(null, badCrcFrames,
                        "roll=" + headerRollNum + " does not match filename ROLL_"
                                + String.format(Locale.US, "%03d", expectedRollNumber) + ".TXT");
            }
            finalRollNum = expectedRollNumber;
        } else {
            finalRollNum = headerRollNum;
        }

        if (finalRollNum < 1 || finalRollNum > 999 || film == null || film.length() == 0
                || exposures <= 0 || loaded == null) {
            return new ParseResult(null, badCrcFrames, "missing or invalid roll header");
        }
        RollLog out = new RollLog(finalRollNum, film, exposures, loaded);
        out.rewound = rewound;
        out.frames.addAll(parsedFrames);
        String warn = badCrcFrames > 0 ? (badCrcFrames + " corrupt frame(s) skipped") : null;
        return new ParseResult(out, badCrcFrames, warn);
    }

    /** Strict validator anchored to a specific ROLL_nnn.TXT roll number (rejects roll= mismatch and CRC errors). */
    public static AtomicCardIo.Validator validatorFor(final int expectedRollNumber) {
        return new AtomicCardIo.Validator() {
            public boolean isValid(byte[] data) {
                return parse(data, expectedRollNumber) != null;
            }
        };
    }

    /**
     * Preference for AtomicCardIo.recoverAtomic: prefers a valid .TMP over a valid target
     * when .TMP has more frames, or the same frame count plus "# rewound".
     */
    public static AtomicCardIo.Preference preferNewer(final int expectedRollNumber) {
        return new AtomicCardIo.Preference() {
            public boolean preferOver(byte[] candidate, byte[] current) {
                RollLog cand = parse(candidate, expectedRollNumber);
                if (cand == null) return false;
                RollLog curr = parse(current, expectedRollNumber);
                if (curr == null) return true;
                if (cand.shotCount() > curr.shotCount()) return true;
                return cand.shotCount() == curr.shotCount() && cand.isRewound() && !curr.isRewound();
            }
        };
    }

    public static final AtomicCardIo.Validator ROLL_VALIDATOR = new AtomicCardIo.Validator() {
        public boolean isValid(byte[] data) {
            return parse(data, 0) != null;
        }
    };

    public static String nowTimestamp() {
        return formatTimestamp(new Date());
    }

    public static String formatTimestamp(Date d) {
        return new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(d);
    }

    public static String crcHex(String s) {
        CRC32 c = new CRC32();
        try {
            c.update(s.getBytes("UTF-8"));
        } catch (UnsupportedEncodingException e) {
            c.update(s.getBytes());
        }
        return String.format(Locale.US, "%08x", c.getValue());
    }

    private static int parseInt(String s, int def) {
        try {
            return Integer.parseInt(s.trim());
        } catch (NumberFormatException e) {
            return def;
        }
    }

    private static int parseDcfDigits(String filename) {
        if (filename == null) return -1;
        int dot = filename.indexOf('.');
        String stem = dot > 0 ? filename.substring(0, dot) : filename;
        if (stem.length() < 4) return -1;
        return parseInt(stem.substring(stem.length() - 4), -1);
    }
}
