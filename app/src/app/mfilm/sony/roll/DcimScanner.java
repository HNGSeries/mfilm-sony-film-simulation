package app.mfilm.sony.roll;

import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/**
 * Strictly READ-ONLY inspection of DCIM folders on the SD card (e.g. DCIM/100MSDCF).
 * Never creates, renames, writes, or deletes any file in DCIM.
 *
 * Uses the exact DCF numbering rules verified on the Sony A5000 (probes 0.2.1-0.2.5):
 * - sRGB filenames: DSC0nnnn.ARW / DSC0nnnn.JPG
 * - Adobe RGB filenames: _DSCnnnn.ARW / _DSCnnnn.JPG
 * - Set File Name in the camera's menu (a7 II, a6500 and others) replaces the letters DSC: A7M0nnnn / _A7Mnnnn.
 *   So in a Sony folder (nnnMSDCF, or the date form nnnYMMDD) a photo is any four of A-Z, 0-9, _ and then four
 *   digits (Sony #19). In other cameras' folders on the same card only DSC0 / _DSC count, as before.
 * - File stability is checked directly on card file sizes (independent of live view restart).
 */
public final class DcimScanner {
    /** The camera's own names, tried first because a File check is cheaper than listing the folder. */
    private static final String[] PREFIXES = {"DSC0", "_DSC"};

    public static final class DcfNumber {
        public final int dirNo;
        public final int fileNo;

        public DcfNumber(int dirNo, int fileNo) {
            this.dirNo = dirNo;
            this.fileNo = fileNo;
        }

        public long packed() {
            return pack(dirNo, fileNo);
        }

        public static long pack(int dirNo, int fileNo) {
            return (long) dirNo * 10000L + fileNo;
        }
    }

    /**
     * Compact, immutable snapshot of all existing (dirNo, fileNo) photo keys in DCIM.
     * Backed by a sorted primitive long[] (~8 bytes per photo, zero boxed Long allocations)
     * so baseline lookups run off the UI thread and stay well within the A5000 24 MB heap.
     */
    public static final class Snapshot {
        /** The card was read and has no photos (a new or formatted card). */
        public static final Snapshot EMPTY = new Snapshot(new long[0], null, true, new String[0]);
        /**
         * The card could not be read yet (not mounted, or a folder could not be listed). It is NOT "no photos":
         * used as a baseline it made every old photo look new (Sony #11, a5100: "9 PHOTOS IN ONE PRESS" for one
         * photo), so it is never a baseline.
         */
        public static final Snapshot NOT_READY = new Snapshot(new long[0], null, false, new String[0]);

        private static final String[] NONE = new String[0];

        private final long[] keys;
        public final DcfNumber newest;
        /** False only for NOT_READY: the photo list is unknown. */
        public final boolean ready;
        /**
         * DCF folders a lenient baseline could not list (e.g. 100CANON from a shared card), sorted. Their photos
         * are unknown, so findNewPhotosAfter never counts a photo in them as new. Empty for every other Snapshot.
         */
        public final String[] skippedDirs;
        /** True when only the lenient rules passed (bestBaseline). */
        public final boolean lenient;

        Snapshot(long[] sortedUniqueKeys, DcfNumber newest) {
            this(sortedUniqueKeys, newest, true, NONE);
        }

        private Snapshot(long[] sortedUniqueKeys, DcfNumber newest, boolean ready, String[] skippedDirs) {
            this(sortedUniqueKeys, newest, ready, skippedDirs, false);
        }

        private Snapshot(long[] sortedUniqueKeys, DcfNumber newest, boolean ready, String[] skippedDirs,
                         boolean lenient) {
            this.keys = sortedUniqueKeys;
            this.newest = newest;
            this.ready = ready;
            this.skippedDirs = skippedDirs;
            this.lenient = lenient;
        }

        public int size() {
            return keys.length;
        }

        public boolean contains(int dirNo, int fileNo) {
            if (dirNo < 100 || fileNo < 0 || keys.length == 0) return false;
            return Arrays.binarySearch(keys, DcfNumber.pack(dirNo, fileNo)) >= 0;
        }

        /** Returns a new Snapshot including (dirNo, fileNo) without touching the SD card. */
        public Snapshot withAdded(int dirNo, int fileNo) {
            if (dirNo < 100 || fileNo < 0 || !ready) return this;
            long k = DcfNumber.pack(dirNo, fileNo);
            int pos = Arrays.binarySearch(keys, k);
            if (pos >= 0) return this;
            int ins = -pos - 1;
            long[] next = new long[keys.length + 1];
            System.arraycopy(keys, 0, next, 0, ins);
            next[ins] = k;
            System.arraycopy(keys, ins, next, ins + 1, keys.length - ins);
            DcfNumber nextNewest = (newest == null || k > newest.packed()) ? new DcfNumber(dirNo, fileNo) : newest;
            return new Snapshot(next, nextNewest, true, skippedDirs, lenient);
        }
    }

    public static final class ProbeResult {
        public final boolean allExpectedPresent;
        public final long sizeSignature;
        public final String primaryFilename; // prefers ARW when available, else JPG
        public final boolean hasArw;
        public final boolean hasJpg;

        ProbeResult(boolean allExpectedPresent, long sizeSignature, String primaryFilename, boolean hasArw, boolean hasJpg) {
            this.allExpectedPresent = allExpectedPresent;
            this.sizeSignature = sizeSignature;
            this.primaryFilename = primaryFilename;
            this.hasArw = hasArw;
            this.hasJpg = hasJpg;
        }
    }

    public static final class InterruptedShotResult {
        public static final int ACTION_RECORD_FRAME = 1;
        public static final int ACTION_WARN_MISSING = 2;
        public static final int ACTION_WARN_AMBIGUOUS = 3;

        public final int action;
        public final int dirNo;
        public final int fileNo;
        public final String filename;
        public final boolean jpegOnly;
        public final String message;

        InterruptedShotResult(int action, int dirNo, int fileNo, String filename, boolean jpegOnly, String message) {
            this.action = action;
            this.dirNo = dirNo;
            this.fileNo = fileNo;
            this.filename = filename;
            this.jpegOnly = jpegOnly;
            this.message = message;
        }
    }

    private DcimScanner() {}

    /** Finds the DCIM subfolder for dirNo (e.g. 100 -> DCIM/100MSDCF), or null if absent. */
    public static File findDir(File dcimRoot, int dirNo) {
        if (dcimRoot == null || !dcimRoot.isDirectory() || dirNo < 100 || dirNo > 999) return null;
        String prefix = String.format(Locale.US, "%03d", dirNo);
        File[] children = dcimRoot.listFiles();
        if (children == null) return null;
        File fallback = null;
        for (int i = 0; i < children.length; i++) {
            File c = children[i];
            if (!c.isDirectory()) continue;
            String n = c.getName().toUpperCase(Locale.US);
            if (n.length() == 8 && n.startsWith(prefix)) {
                if (n.endsWith("MSDCF")) return c;
                if (fallback == null) fallback = c;
            }
        }
        return fallback;
    }

    /**
     * Sony #11: how long the shutter waits for a strict baseline before it takes a lenient one. The #11 card
     * became readable after about 56-90 s; a card that never passes the strict rules (a folder from another
     * camera that cannot be listed, or a camera whose Android card state is never "mounted") shoots after this.
     */
    public static final long CARD_WAIT_LENIENT_MS = 90000L;

    /**
     * Takes a strictly read-only Snapshot of every DCF photo currently under DCIM, for "what is on the card
     * now" (never a baseline): no DCIM is no photos, and a folder that cannot be listed is left out, as before #11.
     */
    public static Snapshot takeSnapshot(File dcimRoot) {
        return scanNow(dcimRoot, null);
    }

    /**
     * Read-only baseline (the photos on the card before a press), or NOT_READY when the photo list is unknown.
     * Strict rules (waitedMs below CARD_WAIT_LENIENT_MS): NOT_READY when DCIM or a DCF folder cannot be listed,
     * when there is no DCIM and the card root is bare, or when Android says the card is not mounted
     * (storageMounted false) and no photo was seen. An unmounted card's mount point looks like a card without
     * DCIM (Sony #11). A photo that can be read proves the card readable whatever storageMounted says.
     * Lenient rules (waited CARD_WAIT_LENIENT_MS or more): storageMounted is ignored and a DCF folder that cannot
     * be listed is left out (named in skippedDirs); a bare card root or a DCIM that cannot be listed stays NOT_READY.
     */
    public static Snapshot takeBaseline(File dcimRoot, boolean storageMounted, long waitedMs) {
        boolean lenient = waitedMs >= CARD_WAIT_LENIENT_MS;
        boolean mounted = storageMounted || lenient;
        if (dcimRoot == null) return Snapshot.NOT_READY;
        if (!dcimRoot.isDirectory()) {
            return mounted && cardRootVisible(dcimRoot.getParentFile()) ? Snapshot.EMPTY : Snapshot.NOT_READY;
        }
        Snapshot s = scanDirs(dcimRoot, null, lenient ? 1 : 2);
        if (s == null) return Snapshot.NOT_READY;
        if (s.size() == 0 && !mounted) return Snapshot.NOT_READY;
        return s;
    }

    /**
     * The baseline to use after waiting waitedMs: the strict one whenever the card passes the strict rules (so a
     * card that is simply ready at last is never called lenient), the lenient one only when it does not.
     */
    public static Snapshot bestBaseline(File dcimRoot, boolean storageMounted, long waitedMs) {
        Snapshot strict = takeBaseline(dcimRoot, storageMounted, -1L);
        if (strict.ready || waitedMs < CARD_WAIT_LENIENT_MS) return strict;
        Snapshot lenient = takeBaseline(dcimRoot, storageMounted, waitedMs);
        return lenient.ready ? new Snapshot(lenient.keys, lenient.newest, true, lenient.skippedDirs, true) : lenient;
    }

    /**
     * A lenient baseline left out a folder a Sony camera makes: the next photos may go there and would not be
     * counted, so the strict scan has to be tried again soon.
     */
    public static boolean leavesOutSonyDir(Snapshot s) {
        if (s == null) return false;
        for (int i = 0; i < s.skippedDirs.length; i++) {
            if (isSonyDir(s.skippedDirs[i])) return true;
        }
        return false;
    }

    /**
     * Whether what M-Film keeps on the card (rolls, settings) can be read now: MFILM can be listed, or the card
     * is mounted, has something on it and has no MFILM yet (a new card). A bare mount point is a card that is
     * not there yet (Sony #11: "Cannot create directory /mnt/sdcard/MFILM" for the first minute).
     */
    public static boolean cardStateReadable(File mfilmDir, boolean storageMounted) {
        if (mfilmDir == null) return false;
        if (mfilmDir.isDirectory()) return mfilmDir.list() != null;
        return storageMounted && cardRootVisible(mfilmDir.getParentFile());
    }

    /** DCF folders under DCIM that exist but cannot be listed, sorted (for the log). Read-only. */
    public static String[] unreadableDcfDirs(File dcimRoot) {
        File[] dirs = dcimRoot != null ? dcimRoot.listFiles() : null;
        if (dirs == null) return new String[0];
        List<String> out = new ArrayList<String>();
        for (int i = 0; i < dirs.length; i++) {
            File d = dirs[i];
            if (d.isDirectory() && parseDirNo(d.getName()) >= 100 && d.list() == null) out.add(d.getName());
        }
        String[] a = out.toArray(new String[out.size()]);
        Arrays.sort(a);
        return a;
    }

    /** "What is on the card now", leaving out the folders the baseline could not list (their photos are unknown). */
    private static Snapshot scanNow(File dcimRoot, String[] skip) {
        if (dcimRoot == null || !dcimRoot.isDirectory()) return Snapshot.EMPTY;
        Snapshot s = scanDirs(dcimRoot, skip, 0);
        return s != null ? s : Snapshot.EMPTY;
    }

    /**
     * Every DCF photo under an existing DCIM, or null when DCIM cannot be listed. A DCF folder that cannot be
     * listed: unreadable 0 leaves it out, 1 leaves it out and names it in skippedDirs, 2 returns null.
     * Folders named in skip are left out.
     */
    private static Snapshot scanDirs(File dcimRoot, String[] skip, int unreadable) {
        File[] dirs = dcimRoot.listFiles();
        if (dirs == null) return null;
        List<String> skipped = null;
        long[] buf = new long[64];
        int count = 0;
        for (int i = 0; i < dirs.length; i++) {
            File d = dirs[i];
            if (!d.isDirectory()) continue;
            int dirNo = parseDirNo(d.getName());
            if (dirNo < 100) continue;
            if (skip != null && Arrays.binarySearch(skip, d.getName()) >= 0) continue;
            String[] names = d.list();
            if (names == null) {   // its photos are unknown, not absent
                if (unreadable == 2) return null;
                if (unreadable == 1) {
                    if (skipped == null) skipped = new ArrayList<String>();
                    skipped.add(d.getName());
                }
                continue;
            }
            for (int j = 0; j < names.length; j++) {
                int fileNo = parsePhotoFileNo(d.getName(), names[j]);
                if (fileNo < 0) continue;
                if (count == buf.length) {
                    long[] grown = new long[buf.length * 2];
                    System.arraycopy(buf, 0, grown, 0, count);
                    buf = grown;
                }
                buf[count++] = DcfNumber.pack(dirNo, fileNo);
            }
        }
        String[] skippedDirs = Snapshot.NONE;
        if (skipped != null) {
            skippedDirs = skipped.toArray(new String[skipped.size()]);
            Arrays.sort(skippedDirs);
        }
        if (count == 0) {
            return skippedDirs.length == 0 ? Snapshot.EMPTY : new Snapshot(new long[0], null, true, skippedDirs);
        }
        Arrays.sort(buf, 0, count);
        int uniq = 1;
        for (int i = 1; i < count; i++) {
            if (buf[i] != buf[uniq - 1]) {
                buf[uniq++] = buf[i];
            }
        }
        long[] keys = new long[uniq];
        System.arraycopy(buf, 0, keys, 0, uniq);
        long last = keys[uniq - 1];
        DcfNumber newest = new DcfNumber((int) (last / 10000L), (int) (last % 10000L));
        return new Snapshot(keys, newest, true, skippedDirs);
    }

    /**
     * A card without DCIM is a real (new or formatted) card only when something is on it: M-Film writes MFILM
     * at launch, so a mounted card that M-Film can use is never bare. A bare mount point is a card that is not
     * there yet (Sony #11: MFILM could not be created for the first minute and DCIM showed no photos).
     */
    static boolean cardRootVisible(File cardRoot) {
        if (cardRoot == null) return false;
        if (new File(cardRoot, "MFILM").isDirectory()) return true;
        String[] top = cardRoot.list();
        return top != null && top.length > 0;
    }

    /**
     * Returns all DCF photo numbers present under DCIM that were NOT in baseline, sorted ascending.
     * Handles empty/formatted cards, jumped camera counters, and new DCF folders (e.g. 101MSDCF).
     */
    public static List<DcfNumber> findNewPhotosAfter(File dcimRoot, Snapshot baseline) {
        List<DcfNumber> added = new ArrayList<DcfNumber>();
        // Sony #11: against an unknown photo list every old photo would look new (and could become the frame)
        if (baseline != null && !baseline.ready) return added;
        // a folder the baseline could not list may hold old photos: none of them is new
        Snapshot now = scanNow(dcimRoot, baseline != null ? baseline.skippedDirs : null);
        for (int i = 0; i < now.keys.length; i++) {
            long k = now.keys[i];
            int dirNo = (int) (k / 10000L);
            int fileNo = (int) (k % 10000L);
            if (baseline == null || !baseline.contains(dirNo, fileNo)) {
                added.add(new DcfNumber(dirNo, fileNo));
            }
        }
        return added;
    }

    /** Returns the highest newly-added DCF photo not present in baseline, or null if none appeared yet. */
    public static DcfNumber findNewPhotoAfter(File dcimRoot, Snapshot baseline) {
        List<DcfNumber> added = findNewPhotosAfter(dcimRoot, baseline);
        return added.isEmpty() ? null : added.get(added.size() - 1);
    }

    /**
     * Picks the file a shot made from the new files of findNewPhotosAfter: the highest one numbered above
     * floor (the newest file on the card before the press). A new file numbered below floor is left over
     * from an earlier press that made more than one photo (drive mode set to continuous, issue #285 on the
     * a6000) and never becomes this frame. With allowBelow (the 15 s timeout, e.g. a lower REC folder chosen
     * on the camera) a file below floor is used only from another folder than floor's: a same-folder file
     * below floor is always a leftover. Returns null when nothing fits.
     */
    public static DcfNumber pickShotFile(List<DcfNumber> added, DcfNumber floor, boolean allowBelow) {
        if (added == null || added.isEmpty()) return null;
        DcfNumber highest = added.get(added.size() - 1);
        if (floor == null || highest.packed() > floor.packed()) return highest;
        if (!allowBelow) return null;
        for (int i = added.size() - 1; i >= 0; i--) {
            DcfNumber f = added.get(i);
            if (f.dirNo != floor.dirNo) return f;
        }
        return null;
    }

    /** Changes whenever a photo is added to or removed from the card (count and newest number). */
    public static long signature(Snapshot s) {
        if (s == null) return -1L;
        return (long) s.size() * 10000000L + (s.newest != null ? s.newest.packed() : 0L);
    }

    /**
     * signature plus the sizes of the newest photo's files, so a file that is still growing keeps the card
     * "changing" (Coco review R2b of #285: a photo written slower than the stable time ended the wait early).
     */
    public static long settleSignature(File dcimRoot, Snapshot s, String[] expectedExts) {
        long sig = signature(s);
        if (s != null && s.newest != null && expectedExts != null) {
            sig = sig * 31L + probeFiles(dcimRoot, s.newest.dirNo, s.newest.fileNo, expectedExts).sizeSignature;
        }
        return sig;
    }

    /**
     * Issue #285: after one press made several photos the camera can still be writing the burst. The shutter
     * waits until the card's photo set has stayed the same for stableMs (or maxMs has passed), so no burst
     * file is left to become a later frame. Feed one card scan at a time; not thread-safe, one owner.
     */
    public static final class BurstSettle {
        private final long startMs;
        private final long stableMs;
        private final long maxMs;
        private long lastSig = Long.MIN_VALUE;
        private long since;
        private long maxGap;

        public BurstSettle(long startMs, long stableMs, long maxMs) {
            this.startMs = startMs;
            this.stableMs = stableMs;
            this.maxMs = maxMs;
            this.since = startMs;
        }

        /** One scan's signature at nowMs; true once settled or timed out. */
        public boolean update(long sig, long nowMs) {
            if (sig != lastSig) {
                if (lastSig != Long.MIN_VALUE && nowMs - since > maxGap) maxGap = nowMs - since;
                lastSig = sig;
                since = nowMs;
            }
            return nowMs - since >= stableMs || timedOut(nowMs);
        }

        /** Longest time the card stayed the same before it changed again (how close the wait came to ending). */
        public long maxGapMs() {
            return maxGap;
        }

        public boolean timedOut(long nowMs) {
            return nowMs - startMs >= maxMs;
        }
    }

    /** How many of the new files are numbered above floor: more than one means one press made several photos. */
    public static int countAbove(List<DcfNumber> added, DcfNumber floor) {
        if (added == null) return 0;
        if (floor == null) return added.size();
        int n = 0;
        long f = floor.packed();
        for (int i = 0; i < added.size(); i++) {
            if (added.get(i).packed() > f) n++;
        }
        return n;
    }

    /** Returns all DCF photos with packed (dirNo, fileNo) strictly greater than (minDirNo, minFileNo). */
    public static List<DcfNumber> findPhotosNewerThan(File dcimRoot, int minDirNo, int minFileNo) {
        Snapshot now = takeSnapshot(dcimRoot);
        long minPacked = DcfNumber.pack(minDirNo, minFileNo);
        List<DcfNumber> newer = new ArrayList<DcfNumber>();
        for (int i = 0; i < now.keys.length; i++) {
            long k = now.keys[i];
            if (k > minPacked) {
                newer.add(new DcfNumber((int) (k / 10000L), (int) (k % 10000L)));
            }
        }
        return newer;
    }

    /**
     * Checks DCIM (read-only) after a shot was interrupted during SAVING (e.g. onPause or power drop).
     * Records automatically ONLY when there is a single unambiguous new photo not yet in activeRoll;
     * otherwise returns a clear warning action so no wrong frame is ever guessed into the roll.
     */
    public static InterruptedShotResult checkInterruptedShot(File dcimRoot, RollLog activeRoll,
                                                             Snapshot preShotBaseline, String[] expectedExts) {
        boolean usable = activeRoll != null && !activeRoll.isRewound() && !activeRoll.isFull();
        int afterDir = -1;
        int afterFile = -1;
        if (usable) {
            RollLog.Frame last = activeRoll.lastFrame();
            if (last != null) {
                afterDir = last.dirNo;
                afterFile = last.fileNo;
            }
        }
        return checkInterruptedShot(dcimRoot, recordedKeys(activeRoll), usable, preShotBaseline,
                afterDir, afterFile, expectedExts, 0L, 0L);
    }

    /**
     * Sorted packed (dirNo, fileNo) keys of every frame in roll. Call on the thread that owns the
     * roll (UI thread) and hand the copy to a worker thread, so the worker never touches RollLog.
     */
    public static long[] recordedKeys(RollLog roll) {
        if (roll == null) return new long[0];
        List<RollLog.Frame> frames = roll.frames;
        long[] buf = new long[frames.size()];
        int n = 0;
        for (int i = 0; i < frames.size(); i++) {
            RollLog.Frame f = frames.get(i);
            if (f.dirNo >= 100 && f.fileNo >= 0) buf[n++] = DcfNumber.pack(f.dirNo, f.fileNo);
        }
        long[] out = new long[n];
        System.arraycopy(buf, 0, out, 0, n);
        Arrays.sort(out);
        return out;
    }

    /**
     * Thread-safe variant: works only on copied data (recordedKeys, rollUsable, afterDir/afterFile).
     * Candidates come from preShotBaseline when known, else from photos newer than (afterDir, afterFile)
     * (the persisted pre-shot newest file, or the roll's last frame). A single candidate is recorded only
     * after its files stop growing for stableMs (bounded by maxWaitMs); stableMs = 0 probes once.
     */
    public static InterruptedShotResult checkInterruptedShot(File dcimRoot, long[] recordedKeys, boolean rollUsable,
                                                             Snapshot preShotBaseline, int afterDir, int afterFile,
                                                             String[] expectedExts, long stableMs, long maxWaitMs) {
        if (!rollUsable) {
            return new InterruptedShotResult(InterruptedShotResult.ACTION_WARN_MISSING,
                    -1, -1, null, false, "SHOT INTERRUPTED - CHECK LAST FRAME");
        }
        List<DcfNumber> rawCandidates;
        if (preShotBaseline != null && preShotBaseline.ready) {
            rawCandidates = findNewPhotosAfter(dcimRoot, preShotBaseline);
        } else if (afterDir >= 100 && afterFile >= 0) {
            rawCandidates = findPhotosNewerThan(dcimRoot, afterDir, afterFile);
        } else {
            rawCandidates = Collections.emptyList();
        }
        long[] keys = recordedKeys != null ? recordedKeys : new long[0];
        List<DcfNumber> candidates = new ArrayList<DcfNumber>();
        for (int i = 0; i < rawCandidates.size(); i++) {
            DcfNumber d = rawCandidates.get(i);
            if (Arrays.binarySearch(keys, d.packed()) < 0) {
                candidates.add(d);
            }
        }
        if (candidates.size() == 1) {
            DcfNumber only = candidates.get(0);
            String[] exts = (expectedExts != null && expectedExts.length > 0)
                    ? expectedExts : new String[] {"ARW", "JPG"};
            ProbeResult probe = waitForStableFiles(dcimRoot, only.dirNo, only.fileNo, exts, stableMs, maxWaitMs);
            if (probe.primaryFilename != null) {
                return new InterruptedShotResult(InterruptedShotResult.ACTION_RECORD_FRAME,
                        only.dirNo, only.fileNo, probe.primaryFilename, !probe.hasArw,
                        "RECOVERED INTERRUPTED SHOT: " + probe.primaryFilename);
            }
        } else if (candidates.size() > 1) {
            return new InterruptedShotResult(InterruptedShotResult.ACTION_WARN_AMBIGUOUS,
                    -1, -1, null, false,
                    "SHOT INTERRUPTED: " + candidates.size() + " NEW FILES IN DCIM - CHECK ROLL");
        }
        return new InterruptedShotResult(InterruptedShotResult.ACTION_WARN_MISSING,
                -1, -1, null, false,
                "SHOT INTERRUPTED DURING SAVING - FRAME MAY BE MISSING");
    }

    /**
     * Polls probeFiles until all expected files exist and their size signature stays unchanged for
     * stableMs, or maxWaitMs elapses (then returns the last probe). stableMs <= 0 probes exactly once.
     */
    public static ProbeResult waitForStableFiles(File dcimRoot, int dirNo, int fileNo, String[] exts,
                                                 long stableMs, long maxWaitMs) {
        ShotProbe shot = new ShotProbe(null);
        ProbeResult probe = shot.probe(dcimRoot, dirNo, fileNo, exts, System.currentTimeMillis());
        if (stableMs <= 0) return probe;
        long start = System.currentTimeMillis();
        long stableSince = start;
        long lastSig = probe.sizeSignature;
        long step = Math.max(10L, Math.min(200L, stableMs / 2));
        while (true) {
            long now = System.currentTimeMillis();
            if (probe.allExpectedPresent && now - stableSince >= stableMs) return probe;
            if (now - start >= maxWaitMs) return probe;
            try {
                Thread.sleep(step);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return probe;
            }
            probe = shot.probe(dcimRoot, dirNo, fileNo, exts, System.currentTimeMillis());
            if (probe.sizeSignature != lastSig) {
                lastSig = probe.sizeSignature;
                stableSince = System.currentTimeMillis();
            }
        }
    }

    /**
     * Resolves the DCF folder for a fileNo when ReviewInfo gave no usable dirNo: searches folders from
     * highest to lowest for a photo with that fileNo that is not in baseline. Returns -1 if not found.
     */
    public static int findDirForFileNo(File dcimRoot, int fileNo, Snapshot baseline) {
        if (dcimRoot == null || !dcimRoot.isDirectory() || fileNo < 0) return -1;
        File[] dirs = dcimRoot.listFiles();
        if (dirs == null) return -1;
        int best = -1;
        for (int i = 0; i < dirs.length; i++) {
            File d = dirs[i];
            if (!d.isDirectory()) continue;
            int dirNo = parseDirNo(d.getName());
            if (dirNo < 100 || dirNo <= best) continue;
            if (baseline != null && baseline.contains(dirNo, fileNo)) continue;
            String[] names = d.list();
            if (names == null) continue;
            for (int j = 0; j < names.length; j++) {
                if (parsePhotoFileNo(d.getName(), names[j]) == fileNo) {
                    best = dirNo;
                    break;
                }
            }
        }
        return best;
    }

    /** Returns the highest (dirNo, fileNo) currently on the card under DCIM, or null if empty. */
    public static DcfNumber findNewest(File dcimRoot) {
        return takeSnapshot(dcimRoot).newest;
    }

    /** Guesses the next DCF number after newest (utility helper; MFilmActivity uses Snapshot diff instead). */
    public static DcfNumber guessNext(File dcimRoot) {
        DcfNumber newest = findNewest(dcimRoot);
        if (newest == null) return new DcfNumber(100, 1);
        if (newest.fileNo < 9999) return new DcfNumber(newest.dirNo, newest.fileNo + 1);
        if (newest.dirNo < 999) return new DcfNumber(newest.dirNo + 1, 1);
        return newest;
    }

    /**
     * Checks whether the expected extensions (e.g. ["ARW", "JPG"], ["ARW"], or ["JPG"]) for (dirNo, fileNo)
     * exist with non-zero length and returns a size signature for stability polling.
     */
    public static ProbeResult probeFiles(File dcimRoot, int dirNo, int fileNo, String[] expectedExts) {
        return new ShotProbe(null).probe(dcimRoot, dirNo, fileNo, expectedExts, 0L);
    }

    /** probeFiles for names with one of these first four characters. */
    private static ProbeResult probeNames(File dir, int fileNo, String[] expectedExts, String[] prefixes) {
        String num = String.format(Locale.US, "%04d", fileNo % 10000);
        int foundCount = 0;
        long sig = 17L;
        String arwName = null;
        String jpgName = null;
        for (int e = 0; e < expectedExts.length; e++) {
            String ext = expectedExts[e].toUpperCase(Locale.US);
            boolean extFound = false;
            for (int p = 0; p < prefixes.length; p++) {
                String fname = prefixes[p] + num + "." + ext;
                File f = new File(dir, fname);
                if (!f.exists() || !f.isFile()) continue;
                long len = f.length();
                sig = sig * 31L + len;
                if (len > 0) {
                    extFound = true;
                    if ("ARW".equals(ext) && arwName == null) arwName = fname;
                    if ("JPG".equals(ext) && jpgName == null) jpgName = fname;
                }
            }
            if (extFound) foundCount++;
        }
        String primary = arwName != null ? arwName : jpgName;
        return new ProbeResult(foundCount == expectedExts.length && expectedExts.length > 0,
                sig, primary, arwName != null, jpgName != null);
    }

    /**
     * Follows one shot's files, also when Set File Name changed their first letters (Sony #19). The camera's own
     * names are checked every time. Only when they are missing is the folder listed, at most every LIST_EVERY_MS,
     * and once the letters are known the files are checked by name. A number that was on the card before the press
     * (baseline) is never followed under changed letters: that file is an older photo. One owner, not thread-safe.
     */
    public static final class ShotProbe {
        static final long LIST_EVERY_MS = 600L;

        private final Snapshot baseline;
        private String[] letters;
        private boolean listed;
        private long listedAt;
        /** How often a folder was listed (for RollTests). */
        int listings;

        public ShotProbe(Snapshot baseline) {
            this.baseline = baseline;
        }

        public ProbeResult probe(File dcimRoot, int dirNo, int fileNo, String[] expectedExts, long nowMs) {
            File dir = findDir(dcimRoot, dirNo);
            if (dir == null || fileNo < 0) return new ProbeResult(false, 0L, null, false, false);
            ProbeResult own = probeNames(dir, fileNo, expectedExts, PREFIXES);
            if (own.primaryFilename != null || !isSonyDir(dir.getName())
                    || (baseline != null && baseline.contains(dirNo, fileNo))) {
                return own;
            }
            if (letters != null) {
                ProbeResult renamed = probeNames(dir, fileNo, expectedExts, letters);
                if (renamed.primaryFilename != null) return renamed;
            }
            if (listed && nowMs - listedAt < LIST_EVERY_MS) return own;
            listed = true;
            listedAt = nowMs;
            listings++;
            String[] names = dir.list();
            if (names == null) return own;
            for (int i = 0; i < names.length; i++) {
                if (parsePhotoFileNo(dir.getName(), names[i]) == fileNo % 10000) {
                    letters = new String[] {names[i].substring(0, 4)};
                    return probeNames(dir, fileNo, expectedExts, letters);
                }
            }
            return own;
        }
    }

    /**
     * One log line for "Photo file not seen": the last DCIM folders with their file count, how many count as
     * photos, the highest-numbered photo and up to two names that do not count. Read-only.
     */
    public static String describe(File dcimRoot) {
        if (dcimRoot == null || !dcimRoot.isDirectory()) return "no DCIM folder";
        String[] dirs = dcimRoot.list();
        if (dirs == null) return "DCIM cannot be listed";
        Arrays.sort(dirs);
        StringBuilder sb = new StringBuilder("DCIM has " + dirs.length + " entries");
        for (int i = Math.max(0, dirs.length - 6); i < dirs.length; i++) {
            File sub = new File(dcimRoot, dirs[i]);
            String[] names = sub.list();
            sb.append("; ").append(dirs[i]);
            if (names == null) {
                if (sub.isDirectory()) sb.append(": cannot be listed");
                continue;
            }
            Arrays.sort(names);
            int photos = 0;
            int highest = -1;
            String last = null;
            String others = "";
            int otherCount = 0;
            for (int j = names.length - 1; j >= 0; j--) {
                int no = parseDirNo(dirs[i]) < 0 ? -1 : parsePhotoFileNo(dirs[i], names[j]);
                if (no >= 0) {
                    photos++;
                    if (no > highest) {
                        highest = no;
                        last = names[j];
                    }
                } else if (otherCount++ < 2) {
                    others += " " + names[j];
                }
            }
            sb.append(": ").append(names.length).append(" files, ").append(photos).append(" photos");
            if (last != null) sb.append(", last ").append(last);
            if (otherCount > 0) sb.append(", not photos:").append(others);
        }
        return sb.toString();
    }

    /**
     * Sony #11: one log line for a card that is not ready for the photo list, so a new log tells which rule
     * held the shutter: whether the card root can be listed (and how many entries), whether MFILM and DCIM
     * exist, what DCIM holds, and every DCF folder that cannot be listed. Read-only.
     */
    public static String describeCard(File dcimRoot) {
        if (dcimRoot == null) return "no DCIM path";
        File root = dcimRoot.getParentFile();
        String[] top = root != null ? root.list() : null;
        StringBuilder sb = new StringBuilder("card root ");
        sb.append(top == null ? "cannot be listed" : "has " + top.length + " entries");
        sb.append(", MFILM ").append(root != null && new File(root, "MFILM").isDirectory() ? "exists" : "missing");
        sb.append(", DCIM ");
        if (!dcimRoot.isDirectory()) {
            sb.append(dcimRoot.exists() ? "is not a folder" : "missing");
            return sb.toString();
        }
        sb.append("exists (").append(describe(dcimRoot)).append(")");
        String[] bad = unreadableDcfDirs(dcimRoot);
        sb.append(", DCF folders that cannot be listed: ");
        if (bad.length == 0) sb.append("none");
        for (int i = 0; i < bad.length; i++) sb.append(i == 0 ? "" : " ").append(bad[i]);
        return sb.toString();
    }

    /** Expected extensions from Sony storage-fmt parameter ("rawjpeg", "raw", "jpeg", etc.). */
    public static String[] expectedExtensions(String storageFmt) {
        if (storageFmt == null) return new String[] {"ARW", "JPG"};
        String low = storageFmt.toLowerCase(Locale.US);
        boolean raw = low.contains("raw");
        boolean jpg = low.contains("jpeg") || low.contains("jpg") || low.contains("fine") || low.contains("std");
        if (raw && jpg) return new String[] {"ARW", "JPG"};
        if (raw) return new String[] {"ARW"};
        if (jpg) return new String[] {"JPG"};
        return new String[] {"ARW", "JPG"};
    }

    public static boolean isJpegOnlyFormat(String storageFmt) {
        if (storageFmt == null) return false;
        String low = storageFmt.toLowerCase(Locale.US);
        return !low.contains("raw") && (low.contains("jpeg") || low.contains("jpg") || low.contains("fine") || low.contains("std"));
    }

    /**
     * True for RAW without JPEG ("raw"). Every RAW-only log we have (Sony #15 and the Canon-repo #305 on the
     * A5000, Sony #11 on the a5100) ended while SAVING with no frame recorded; RAW+JPG shot fine.
     */
    public static boolean isRawOnlyFormat(String storageFmt) {
        if (storageFmt == null) return false;
        String low = storageFmt.toLowerCase(Locale.US);
        return low.contains("raw") && !(low.contains("jpeg") || low.contains("jpg") || low.contains("fine") || low.contains("std"));
    }

    /**
     * Whether M-Film should switch the camera from RAW only to RAW+JPG while it holds the camera: only when
     * the camera is RAW only and its storage-fmt-values list offers "rawjpeg" (an unknown list: no switch).
     */
    public static boolean shouldSwitchToRawJpeg(String storageFmt, String storageFmtValues) {
        if (!isRawOnlyFormat(storageFmt) || storageFmtValues == null) return false;
        String[] values = storageFmtValues.split(",");
        for (int i = 0; i < values.length; i++) {
            if ("rawjpeg".equalsIgnoreCase(values[i].trim())) return true;
        }
        return false;
    }

    static int parseDirNo(String name) {
        if (name == null || name.length() != 8) return -1;
        for (int i = 0; i < 3; i++) {
            char c = name.charAt(i);
            if (c < '0' || c > '9') return -1;
        }
        try {
            int n = Integer.parseInt(name.substring(0, 3));
            return (n >= 100 && n <= 999) ? n : -1;
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    /** A folder a Sony camera makes: 100MSDCF, or 10061224 with Folder Name set to the date form. */
    static boolean isSonyDir(String name) {
        if (parseDirNo(name) < 100) return false;
        String tail = name.substring(3).toUpperCase(Locale.US);
        if ("MSDCF".equals(tail)) return true;
        for (int i = 0; i < tail.length(); i++) {
            if (tail.charAt(i) < '0' || tail.charAt(i) > '9') return false;
        }
        return true;
    }

    /** The file number of a photo in this folder, or -1. Changed first letters count only in a Sony folder. */
    static int parsePhotoFileNo(String dirName, String name) {
        if (name == null || name.length() != 12) return -1;
        String up = name.toUpperCase(Locale.US);
        if (!up.endsWith(".ARW") && !up.endsWith(".JPG")) return -1;
        int no = 0;
        for (int i = 0; i < 8; i++) {
            char c = up.charAt(i);
            boolean digit = c >= '0' && c <= '9';
            if (i < 4) {
                if (!digit && c != '_' && (c < 'A' || c > 'Z')) return -1;
            } else {
                if (!digit) return -1;
                no = no * 10 + (c - '0');
            }
        }
        return up.startsWith("DSC0") || up.startsWith("_DSC") || isSonyDir(dirName) ? no : -1;
    }
}
