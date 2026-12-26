package app.mfilm.sony.roll;

import java.io.File;
import java.io.IOException;
import java.io.UnsupportedEncodingException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;

/**
 * Manages roll persistence in MFILM/ using strict 8.3 filenames and atomic writes.
 *
 * Files written inside MFILM/ (and nowhere else):
 *   ROLL_001.TXT .. ROLL_999.TXT  (Darkrooms-compatible roll logs; primary source of truth)
 *   STATE.TXT                     (active roll hint + user preferences; reconciled against ROLL_nnn.TXT on launch)
 *
 * Recovery rule: ROLL_nnn.TXT is the source of truth. If a battery pull happens between writing
 * ROLL_nnn.TXT and STATE.TXT, or if STATE.TXT write fails after ROLL_nnn.TXT succeeds,
 * startup recovery scans ROLL_nnn.TXT, heals .TMP/.BAK leftovers (preferring a valid newer .TMP),
 * and resumes the open roll cleanly.
 */
public final class RollStore {
    public static final String STATE_FILE = "STATE.TXT";
    public static final int[] EXPOSURE_CHOICES = {12, 24, 36};
    public static final String DEFAULT_FILM = "portra400";
    public static final int DEFAULT_EXPOSURES = 36;
    public static final int EV_UNKNOWN = Integer.MIN_VALUE;
    public static final String STATE_VERSION = "0.3.1";

    public static final class State {
        public RollLog activeRoll; // null if no open roll
        public int nextRollNumber = 1;
        public String lastFilmKey = DEFAULT_FILM;
        public int lastExposures = DEFAULT_EXPOSURES;
        public boolean minimalHud = false;
        public boolean interruptedSaving = false;
        /** Newest DCF photo on the card when the pending shot started (-1 = unknown); used after a battery pull. */
        public int pendingAfterDir = -1;
        public int pendingAfterFile = -1;
        /** In-app exposure memory (restored to the camera's own values on exit). */
        public int shootMode = ExposureModel.MODE_UNKNOWN;
        public int iso = -1;              // -1 unknown, 0 AUTO
        public int ev = EV_UNKNOWN;       // 1/3 EV steps
        /** User settings (Settings screen), kept in STATE.TXT as "p.<name>=<value>" lines. */
        public final Map<String, String> prefs = new TreeMap<String, String>();
        /** Starred films ({@link Favorites}), "fav=" in STATE.TXT. */
        public final List<String> favorites = new ArrayList<String>();
        public String lastStateWarning = null;
        /**
         * Sony #11: the card could not be read when this was loaded (a5100: for the first minute), so it says
         * nothing about the card: no open roll, no favorites, no settings. It is never written to STATE.TXT and
         * no roll is started from it; the app loads again once the card can be read.
         */
        public boolean provisional = false;

        public int pref(String name, int def) {
            return parseInt(prefs.get(name), def);
        }

        public void setPref(String name, int value) {
            prefs.put(name, Integer.toString(value));
        }
        public final List<String> recoveryNotes = new ArrayList<String>();
        public final List<String> recoveryWarnings = new ArrayList<String>();
    }

    /**
     * Carries over what the user changed while the card could not be read: settings (a provisional state starts
     * with none, so every one in it was set by hand).
     */
    public static void carryOver(State provisional, State loaded) {
        if (provisional == null || !provisional.provisional || loaded == null || loaded.provisional) return;
        loaded.prefs.putAll(provisional.prefs);
    }

    private final File mfilmDir;

    public RollStore(File mfilmDir) {
        this.mfilmDir = mfilmDir;
    }

    public File getDir() {
        return mfilmDir;
    }

    /**
     * Recovers any interrupted atomic writes and loads the current roll state.
     * Safe to call on every app launch, including right after a battery pull.
     */
    public State loadAndRecover() {
        return loadAndRecover(true);
    }

    /** As above; storageMounted is what Android says about the card (it decides only when there is no MFILM). */
    public State loadAndRecover(boolean storageMounted) {
        State st = new State();
        if (!DcimScanner.cardStateReadable(mfilmDir, storageMounted)) {
            st.provisional = true;
            return st;
        }
        if (mfilmDir == null || !mfilmDir.isDirectory()) {
            return st;
        }

        // 1. Recover STATE.TXT first if needed.
        String stateRec = AtomicCardIo.recoverAtomic(mfilmDir, STATE_FILE, AtomicCardIo.NON_EMPTY);
        if (stateRec != null) st.recoveryNotes.add(stateRec);

        Map<String, String> kv = readStateMap();
        st.lastFilmKey = nonEmpty(kv.get("lastFilm"), DEFAULT_FILM);
        if (FilmCatalog.byKey(st.lastFilmKey) == null) st.lastFilmKey = DEFAULT_FILM;
        st.lastExposures = validExposures(parseInt(kv.get("lastExp"), DEFAULT_EXPOSURES));
        st.minimalHud = "1".equals(kv.get("minimalHud"));
        for (Map.Entry<String, String> e : kv.entrySet()) {
            if (e.getKey().startsWith("p.") && e.getKey().length() > 2) {
                st.prefs.put(e.getKey().substring(2), e.getValue());
            }
        }
        st.favorites.addAll(Favorites.parse(kv.get("fav")));
        st.interruptedSaving = "1".equals(kv.get("pendingShot"));
        st.pendingAfterDir = parseInt(kv.get("pendingDir"), -1);
        st.pendingAfterFile = parseInt(kv.get("pendingFile"), -1);
        st.shootMode = ExposureModel.modeFromLetter(kv.get("shootMode"));
        st.iso = parseInt(kv.get("iso"), -1);
        st.ev = parseInt(kv.get("ev"), EV_UNKNOWN);
        int savedNext = parseInt(kv.get("nextRoll"), 1);
        int savedActive = parseInt(kv.get("activeRoll"), -1);

        // 2. Discover every ROLL_nnn.{TXT,TMP,BAK} in MFILM/ and recover any interrupted swap.
        List<Integer> rollNums = discoverRollNumbers();
        int maxRoll = 0;
        RollLog openRoll = null;
        for (int i = 0; i < rollNums.size(); i++) {
            int num = rollNums.get(i);
            String fname = RollLog.fileNameFor(num);
            String rec = AtomicCardIo.recoverAtomic(mfilmDir, fname,
                    RollLog.validatorFor(num), RollLog.preferNewer(num));
            if (rec != null) st.recoveryNotes.add(rec);

            File f = new File(mfilmDir, fname);
            if (!f.exists()) continue;
            try {
                byte[] raw = AtomicCardIo.readFile(f);
                RollLog log = RollLog.parse(raw, num);
                if (log == null) {
                    // Partial recovery for single-line CRC corruption when no clean BAK/TMP existed.
                    RollLog.ParseResult pr = RollLog.parseRecovering(raw, num);
                    if (pr.roll != null) {
                        log = pr.roll;
                        String warn = "ROLL " + log.rollId() + ": " + pr.badCrcFrames + " BAD CRC FRAME(S) SKIPPED";
                        st.recoveryNotes.add("WARN " + warn);
                        st.recoveryWarnings.add(warn);
                    } else {
                        String warn = "UNREADABLE " + fname + (pr.error != null ? (": " + pr.error) : "");
                        st.recoveryNotes.add("WARN " + warn);
                        st.recoveryWarnings.add(warn);
                        if (num > maxRoll) maxRoll = num;
                        continue;
                    }
                }
                if (num > maxRoll) maxRoll = num;
                if (!log.isRewound()) {
                    if (openRoll == null || num == savedActive || (openRoll.rollNumber != savedActive && num > openRoll.rollNumber)) {
                        openRoll = log;
                    }
                }
            } catch (IOException e) {
                String warn = "I/O READING " + fname + ": " + e.getMessage();
                st.recoveryNotes.add("WARN " + warn);
                st.recoveryWarnings.add(warn);
            }
        }

        st.activeRoll = openRoll;
        int computedNext = Math.max(maxRoll + 1, savedNext);
        if (openRoll != null && computedNext <= openRoll.rollNumber) {
            computedNext = openRoll.rollNumber + 1;
        }
        st.nextRollNumber = Math.min(Math.max(computedNext, 1), 999);
        if (openRoll != null) {
            st.lastFilmKey = openRoll.filmKey;
            st.lastExposures = openRoll.exposures;
            if (savedActive != openRoll.rollNumber) {
                st.recoveryNotes.add("resumed open roll " + openRoll.rollId() + " (" + openRoll.shotCount() + "/" + openRoll.exposures + ")");
            }
        }
        return st;
    }

    /**
     * Starts a brand-new roll, writing ROLL_nnn.TXT atomically first, then best-effort STATE.TXT.
     * If STATE.TXT fails after ROLL_nnn.TXT succeeded, activeRoll stays set and st.lastStateWarning is populated
     * so the UI transitions into the new roll instead of letting the user create a duplicate open roll.
     */
    public RollLog startNewRoll(State st, String filmKey, int exposures, String timestamp) throws IOException {
        if (st.activeRoll != null && !st.activeRoll.isRewound()) {
            throw new IllegalStateException("Active roll already open: " + st.activeRoll.rollId());
        }
        if (st.provisional) throw new IOException("card not read yet");
        if (FilmCatalog.byKey(filmKey) == null) {
            throw new IllegalArgumentException("Unknown film key: " + filmKey);
        }
        st.lastStateWarning = null;
        int exp = validExposures(exposures);
        int num = nextFreeRollNumber(st.nextRollNumber);
        if (num > 999) {
            throw new IOException("Card already has 999 rolls (ROLL_999.TXT reached)");
        }
        String when = (timestamp != null && timestamp.length() > 0) ? timestamp : RollLog.nowTimestamp();
        RollLog roll = new RollLog(num, filmKey, exp, when);
        saveRoll(roll);
        st.activeRoll = roll;
        st.nextRollNumber = Math.min(num + 1, 999);
        st.lastFilmKey = filmKey;
        st.lastExposures = exp;
        st.interruptedSaving = false;
        st.pendingAfterDir = -1;
        st.pendingAfterFile = -1;
        saveStateBestEffort(st, "startNewRoll");
        return roll;
    }

    /**
     * Appends a captured frame to the active roll and writes ROLL_nnn.TXT atomically.
     * Rolls back the in-memory frame if ROLL_nnn.TXT write fails.
     * Treats STATE.TXT write failure as non-fatal (recorded in st.lastStateWarning) since ROLL_nnn.TXT is authoritative.
     */
    public RollLog.Frame recordFrame(State st, String filename, int dirNo, int fileNo,
                                     String fstop, boolean jpegOnly, String timestamp) throws IOException {
        if (st.activeRoll == null) throw new IllegalStateException("No active roll");
        if (st.activeRoll.isRewound()) throw new IllegalStateException("Roll is already rewound");
        st.lastStateWarning = null;
        if (st.activeRoll.hasFrame(dirNo, fileNo, filename)) {
            return st.activeRoll.lastFrame();
        }
        int nextNo = st.activeRoll.nextFrameNumber();
        String when = (timestamp != null && timestamp.length() > 0) ? timestamp : RollLog.nowTimestamp();
        RollLog.Frame frame = new RollLog.Frame(nextNo, filename, when, fstop, dirNo, fileNo, jpegOnly);
        String prevLoaded = st.activeRoll.loaded;
        // 0.3.1: loaded= written from the unsynced 1970 Android clock is replaced by the first camera time.
        if (CameraTime.isEpochGarbage(prevLoaded) && !CameraTime.isEpochGarbage(when)) {
            st.activeRoll.loaded = when;
        }
        st.activeRoll.frames.add(frame);
        try {
            saveRoll(st.activeRoll);
        } catch (IOException e) {
            st.activeRoll.frames.remove(st.activeRoll.frames.size() - 1);
            st.activeRoll.loaded = prevLoaded;
            throw e;
        } catch (RuntimeException e) {
            st.activeRoll.frames.remove(st.activeRoll.frames.size() - 1);
            st.activeRoll.loaded = prevLoaded;
            throw e;
        }
        st.interruptedSaving = false;
        st.pendingAfterDir = -1;
        st.pendingAfterFile = -1;
        saveStateBestEffort(st, "recordFrame");
        return frame;
    }

    /**
     * Rewinds (closes) the active roll with "# rewound YYYY-MM-DD HH:MM:SS" and clears activeRoll.
     * Mutates roll.rewound ONLY after the atomic ROLL_nnn.TXT write succeeds so a failed write
     * never leaves the open roll marked rewound in memory.
     */
    public void rewindRoll(State st, String timestamp) throws IOException {
        if (st.activeRoll == null) return;
        st.lastStateWarning = null;
        RollLog roll = st.activeRoll;
        String when = (timestamp != null && timestamp.length() > 0) ? timestamp : RollLog.nowTimestamp();
        String fname = RollLog.fileNameFor(roll.rollNumber);
        AtomicCardIo.writeAtomic(mfilmDir, fname, roll.toUtf8BytesWithRewound(when));
        roll.rewound = when;
        st.nextRollNumber = Math.min(Math.max(st.nextRollNumber, roll.rollNumber + 1), 999);
        st.activeRoll = null;
        st.interruptedSaving = false;
        st.pendingAfterDir = -1;
        st.pendingAfterFile = -1;
        saveStateBestEffort(st, "rewindRoll");
    }

    /**
     * N6 fix: persists pendingShot=1 the moment a shot starts (not only in onPause), together with the newest
     * DCF photo already on the card, so a battery pull during SAVING is reconciled on the next launch.
     */
    public void markShotPending(State st, int afterDir, int afterFile) throws IOException {
        st.interruptedSaving = true;
        st.pendingAfterDir = afterDir;
        st.pendingAfterFile = afterFile;
        saveState(st);
    }

    /** Clears pendingShot after the interrupted-shot check finished (N1: only after, never before). */
    public void clearShotPending(State st) throws IOException {
        st.interruptedSaving = false;
        st.pendingAfterDir = -1;
        st.pendingAfterFile = -1;
        saveState(st);
    }

    public void saveRoll(RollLog roll) throws IOException {
        String fname = RollLog.fileNameFor(roll.rollNumber);
        AtomicCardIo.writeAtomic(mfilmDir, fname, roll.toUtf8Bytes());
    }

    private void saveStateBestEffort(State st, String op) {
        try {
            saveState(st);
            st.lastStateWarning = null;
        } catch (IOException e) {
            st.lastStateWarning = "STATE.TXT failed during " + op + " (roll saved): " + e.getMessage();
        }
    }

    public void saveState(State st) throws IOException {
        if (st.provisional) throw new IOException("card not read yet, STATE.TXT left as it is");
        StringBuilder sb = new StringBuilder();
        sb.append("version=").append(STATE_VERSION).append('\n');
        sb.append("activeRoll=").append(st.activeRoll != null ? st.activeRoll.rollNumber : -1).append('\n');
        sb.append("nextRoll=").append(st.nextRollNumber).append('\n');
        sb.append("lastFilm=").append(st.lastFilmKey).append('\n');
        sb.append("lastExp=").append(st.lastExposures).append('\n');
        sb.append("minimalHud=").append(st.minimalHud ? "1" : "0").append('\n');
        sb.append("pendingShot=").append(st.interruptedSaving ? "1" : "0").append('\n');
        if (st.interruptedSaving) {
            sb.append("pendingDir=").append(st.pendingAfterDir).append('\n');
            sb.append("pendingFile=").append(st.pendingAfterFile).append('\n');
        }
        if (st.shootMode != ExposureModel.MODE_UNKNOWN) {
            sb.append("shootMode=").append(ExposureModel.letter(st.shootMode)).append('\n');
        }
        if (st.iso >= 0) sb.append("iso=").append(st.iso).append('\n');
        for (Map.Entry<String, String> e : st.prefs.entrySet()) {
            sb.append("p.").append(e.getKey()).append('=').append(e.getValue()).append('\n');
        }
        if (st.ev != EV_UNKNOWN) sb.append("ev=").append(st.ev).append('\n');
        if (!st.favorites.isEmpty()) sb.append("fav=").append(Favorites.format(st.favorites)).append('\n');
        if (st.activeRoll != null) {
            sb.append("shot=").append(st.activeRoll.shotCount()).append('\n');
            RollLog.Frame last = st.activeRoll.lastFrame();
            if (last != null) {
                sb.append("lastDir=").append(last.dirNo).append('\n');
                sb.append("lastFile=").append(last.fileNo).append('\n');
            }
        }
        byte[] bytes;
        try {
            bytes = sb.toString().getBytes("UTF-8");
        } catch (UnsupportedEncodingException e) {
            bytes = sb.toString().getBytes();
        }
        AtomicCardIo.writeAtomic(mfilmDir, STATE_FILE, bytes);
    }

    private int nextFreeRollNumber(int hint) {
        int n = Math.max(1, hint);
        if (mfilmDir == null || !mfilmDir.isDirectory()) return n;
        while (n <= 999) {
            String f = RollLog.fileNameFor(n);
            if (!new File(mfilmDir, f).exists()
                    && !new File(mfilmDir, AtomicCardIo.siblingName(f, "TMP")).exists()
                    && !new File(mfilmDir, AtomicCardIo.siblingName(f, "BAK")).exists()) {
                return n;
            }
            n++;
        }
        return 1000;
    }

    private List<Integer> discoverRollNumbers() {
        List<Integer> nums = new ArrayList<Integer>();
        String[] names = mfilmDir.list();
        if (names == null) return nums;
        for (int i = 0; i < names.length; i++) {
            String up = names[i].toUpperCase(Locale.US);
            if (up.startsWith("ROLL_") && up.length() == 12
                    && (up.endsWith(".TXT") || up.endsWith(".TMP") || up.endsWith(".BAK"))) {
                int n = parseInt(up.substring(5, 8), -1);
                if (n >= 1 && n <= 999 && !nums.contains(n)) {
                    nums.add(n);
                }
            }
        }
        Collections.sort(nums);
        return nums;
    }

    /**
     * Every readable roll log on the card, oldest first (for the darkroom's list). Read-only: nothing is
     * recovered or rewritten here, {@link #loadAndRecover()} has done that at launch.
     */
    public List<RollLog> loadAllRolls() {
        List<RollLog> out = new ArrayList<RollLog>();
        if (mfilmDir == null || !mfilmDir.isDirectory()) return out;
        List<Integer> nums = discoverRollNumbers();
        for (int i = 0; i < nums.size(); i++) {
            int num = nums.get(i);
            File f = new File(mfilmDir, RollLog.fileNameFor(num));
            if (!f.exists()) continue;
            try {
                byte[] raw = AtomicCardIo.readFile(f);
                RollLog log = RollLog.parse(raw, num);
                if (log == null) log = RollLog.parseRecovering(raw, num).roll;
                if (log != null) out.add(log);
            } catch (IOException ignored) {
                // an unreadable roll is left out of the list
            }
        }
        return out;
    }

    private Map<String, String> readStateMap() {
        Map<String, String> out = new TreeMap<String, String>();
        File f = new File(mfilmDir, STATE_FILE);
        if (!f.exists()) return out;
        try {
            String text = new String(AtomicCardIo.readFile(f), "UTF-8");
            String[] lines = text.split("\r?\n");
            for (int i = 0; i < lines.length; i++) {
                String line = lines[i].trim();
                int eq = line.indexOf('=');
                if (eq > 0) {
                    out.put(line.substring(0, eq).trim(), line.substring(eq + 1).trim());
                }
            }
        } catch (IOException ignored) {
            // return empty map, RollLog recovery will reconcile
        }
        return out;
    }

    private static int validExposures(int v) {
        for (int i = 0; i < EXPOSURE_CHOICES.length; i++) {
            if (EXPOSURE_CHOICES[i] == v) return v;
        }
        return DEFAULT_EXPOSURES;
    }

    private static String nonEmpty(String s, String def) {
        return (s != null && s.trim().length() > 0) ? s.trim() : def;
    }

    private static int parseInt(String s, int def) {
        if (s == null) return def;
        try {
            return Integer.parseInt(s.trim());
        } catch (NumberFormatException e) {
            return def;
        }
    }
}
