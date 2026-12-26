package app.mfilm.sony.roll;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.util.List;

/**
 * Pure-Java unit tests for M-Film 0.3 Sony roll storage, 8.3 enforcement, crash/battery-pull
 * recovery, DCIM read-only scanning, interrupted-shot reconciliation, and Darkrooms fixture export.
 *
 * Usage:
 *   java app.mfilm.sony.roll.RollTests [optional-darkrooms-fixture-dir]
 */
public final class RollTests {
    private static int passed;
    private static int failed;

    public static void main(String[] args) throws Exception {
        File tmpRoot = new File(System.getProperty("java.io.tmpdir"), "mfilm-sony-roll-tests-" + System.currentTimeMillis());
        tmpRoot.mkdirs();
        try {
            run("8.3 filename validation", new TestBody() { public void run() { test83Validation(); } });
            run("FilmCatalog integrity & groups", new TestBody() { public void run() { testFilmCatalog(); } });
            run("Sony #15/#11: RAW only -> RAW+JPG decision and expected files", new TestBody() {
                public void run() { testRawOnlyFormat(); }
            });
            run("Roll lifecycle: load, 36 frames, rewind, next roll", new TestBody() {
                public void run() throws Exception { testFullRollLifecycle(sub(tmpRoot, "t1")); }
            });
            run("Battery pull mid-swap (.TMP newer with frame 2, target missing)", new TestBody() {
                public void run() throws Exception { testBatteryPullRecoverFromTmp(sub(tmpRoot, "t2")); }
            });
            run("Battery pull mid-swap (corrupt .TMP + valid .BAK, target missing)", new TestBody() {
                public void run() throws Exception { testBatteryPullRecoverFromBak(sub(tmpRoot, "t3")); }
            });
            run("Battery pull with NUL-corrupted target -> restores .BAK", new TestBody() {
                public void run() throws Exception { testCorruptNulTargetRestoresBak(sub(tmpRoot, "t4")); }
            });
            run("Battery pull between ROLL_001.TXT and STATE.TXT -> resumes open roll", new TestBody() {
                public void run() throws Exception { testStateLagRecovery(sub(tmpRoot, "t5")); }
            });
            run("CRC mismatch with valid .BAK restores clean .BAK", new TestBody() {
                public void run() throws Exception { testCrcTamperDetectionWithBak(sub(tmpRoot, "t6")); }
            });
            run("R1: Single bad CRC without .BAK preserves valid frames & surfaces warning", new TestBody() {
                public void run() throws Exception { testPartialCrcRecovery(sub(tmpRoot, "t6b")); }
            });
            run("R2: roll= header mismatch rejected & cannot overwrite another roll", new TestBody() {
                public void run() throws Exception { testRollHeaderMismatchRejected(sub(tmpRoot, "t6c")); }
            });
            run("R3: Newer valid .TMP (more frames or rewound) promoted over valid target", new TestBody() {
                public void run() throws Exception { testNewerTmpPromotedOverValidTarget(sub(tmpRoot, "t6d")); }
            });
            run("B2: Failed rewind leaves roll open & next frame succeeds without exception", new TestBody() {
                public void run() throws Exception { testFailedRewindDoesNotPoisonRoll(sub(tmpRoot, "t6e")); }
            });
            run("R5: saveState failure after ROLL write prevents duplicate open rolls", new TestBody() {
                public void run() throws Exception { testSaveStateFailureHandled(sub(tmpRoot, "t6f")); }
            });
            run("B1: Interrupted SAVING recovery (1 new, 0 new, >1 new, cold relaunch via STATE.TXT)", new TestBody() {
                public void run() throws Exception { testInterruptedShotRecovery(sub(tmpRoot, "t6g")); }
            });
            run("Clock reset to 2014 mid-roll preserves frame order & dedup", new TestBody() {
                public void run() throws Exception { testClockResetOrdering(sub(tmpRoot, "t7")); }
            });
            run("DcimScanner read-only check, DSC0/_DSC, size-sig stability & JPEG-only detect", new TestBody() {
                public void run() throws Exception { testDcimScannerReadOnlyAndStability(sub(tmpRoot, "t8")); }
            });
            run("Sony #19: files renamed with the camera's Set File Name are photos too", new TestBody() {
                public void run() throws Exception { testCustomFileNames(sub(tmpRoot, "t8c")); }
            });
            run("Sony #19 review: another camera's folders on the card do not hide the new photo", new TestBody() {
                public void run() throws Exception { testForeignFolders(sub(tmpRoot, "t8d")); }
            });
            run("Sony #19 review: never an older photo with the same number, and few folder listings", new TestBody() {
                public void run() throws Exception { testShotProbe(sub(tmpRoot, "t8e")); }
            });
            run("R4: DcimScanner Snapshot diff on empty card, jumped numbers & multiple folders", new TestBody() {
                public void run() throws Exception { testDcimSnapshotEmptyJumpMultiFolder(sub(tmpRoot, "t8b")); }
            });
            run("AppLogger atomic write & .TMP/.BAK crash recovery", new TestBody() {
                public void run() throws Exception { testAppLoggerAtomicAndRecovery(sub(tmpRoot, "t9")); }
            });
            run("All created files in MFILM/ strictly satisfy 8.3", new TestBody() {
                public void run() throws Exception { testAllGeneratedFiles83(sub(tmpRoot, "t10")); }
            });
            run("0.3.1 ExposureModel: PASM cycle, slots, DOWN toggle, ISO/EV/SS/F format", new TestBody() {
                public void run() { testExposureModel(); }
            });
            run("0.3.1 CameraTime: rec* fields, offset/bestNow, clock-unset only from camera", new TestBody() {
                public void run() { testCameraTimeOffset(); }
            });
            run("0.3.1 CameraTime: EXIF DateTimeOriginal from JPEG APP1, TIFF/ARW (II+MM), scan fallback", new TestBody() {
                public void run() throws Exception { testCameraTimeExif(sub(tmpRoot, "t11")); }
            });
            run("0.3.1 RollStore: 1970 loaded= backfill, STATE mode/iso/ev/pending round-trip", new TestBody() {
                public void run() throws Exception { testRollStore031State(sub(tmpRoot, "t12")); }
            });
            run("0.3.1 N2/N3/N6: interrupted shot waits for stable files, key-copy API, pendingAfter cold path", new TestBody() {
                public void run() throws Exception { testInterruptedShotStability(sub(tmpRoot, "t13")); }
            });
            run("0.3.1 N5: resolve DCF folder from fileNo when ReviewInfo dirNo is missing", new TestBody() {
                public void run() throws Exception { testFindDirForFileNo(sub(tmpRoot, "t14")); }
            });

            run("0.1.2 Favorites: five at most, order kept, STATE.TXT round-trip; film ISO to camera ISO", new TestBody() {
                public void run() throws Exception { testFavoritesAndFilmIso(sub(tmpRoot, "t15")); }
            });
            run("0.1.3 KeyMap: custom dials follow the mode, buttons select values, choices stay in step", new TestBody() {
                public void run() throws Exception { testKeyMap(); }
            });
            run("#285 a6000 continuous drive: a leftover below the newest file never becomes a later frame", new TestBody() {
                public void run() throws Exception { testBurstLeftoverNotNextFrame(sub(tmpRoot, "t16")); }
            });
            run("#285 review R2: a burst still being written waits, then never becomes the next frame", new TestBody() {
                public void run() throws Exception { testBurstStillWritingNotNextFrame(sub(tmpRoot, "t17")); }
            });
            run("display shape: layout height, live view's place, body list when the firmware does not say", new TestBody() {
                public void run() { testDisplayShape(); }
            });
            run("#15 ShotDiag: heartbeat schedule, /proc parsing, CPU share; log card write off the buffer lock", new TestBody() {
                public void run() throws Exception { testShotDiag(sub(tmpRoot, "t18")); }
            });
            run("#293 a6500: scan code 638 (AF/MF/AEL button) does the AEL row like 532; 589 does not", new TestBody() {
                public void run() { testAelScanCodes(); }
            });
            run("#293 a6500: no shutter event in 3.5 s but the photo is on the card -> it is the frame (DSC00499)", new TestBody() {
                public void run() throws Exception { testLateShutterPhotoKept(sub(tmpRoot, "t18")); }
            });
            run("#293 review B3/B6: shot wait order (photo on card beats a late error or cancel)", new TestBody() {
                public void run() { testShotWaitOrder(); }
            });
            run("#293 review B4: a photo written after a failed press joins the baseline before the next press", new TestBody() {
                public void run() throws Exception { testLatePhotoAfterFailure(sub(tmpRoot, "t19")); }
            });
            run("Sony #11: a card not readable yet is no baseline (no false burst warning, no old photo as frame)",
                    new TestBody() {
                public void run() throws Exception { testCardNotReadyBaseline(sub(tmpRoot, "t20")); }
            });
            run("Sony #11: a card that is really empty still shoots and still sees a burst", new TestBody() {
                public void run() throws Exception { testReallyEmptyCard(sub(tmpRoot, "t21")); }
            });
            run("Sony #11: a real burst is still seen after the card became ready (#285 kept)", new TestBody() {
                public void run() throws Exception { testBurstAfterCardReady(sub(tmpRoot, "t22")); }
            });
            run("Sony #11 review: the card wait has a ceiling (lenient after 90 s; a bare mount point still waits)",
                    new TestBody() {
                public void run() throws Exception { testCardWaitCeiling(sub(tmpRoot, "t23")); }
            });

            run("Sony #11: card not readable at launch: STATE.TXT kept, open roll and favorites loaded when it is",
                    new TestBody() {
                public void run() throws Exception { testCardStateLoadedLate(sub(tmpRoot, "t24")); }
            });
            run("Sony #11 review: strict baseline first, a left-out Sony folder is looked at again", new TestBody() {
                public void run() throws Exception { testBestBaseline(sub(tmpRoot, "t25")); }
            });
            run("Sony #11: the log on a card that shows up late is kept", new TestBody() {
                public void run() throws Exception { testLateCardKeepsLog(sub(tmpRoot, "t26")); }
            });
            run("Sony #19: live view's place from the firmware, or at the top of a 4:3 LCD", new TestBody() {
                public void run() { testReportedPicture(); }
            });

            if (args.length >= 1) {
                final File fixtureDir = new File(args[0]);
                run("Generate Darkrooms integration fixtures (RAW+JPG and JPEG-only)", new TestBody() {
                    public void run() throws Exception { generateDarkroomsFixtures(fixtureDir); }
                });
            }
        } finally {
            deleteRec(tmpRoot);
        }

        System.out.println("RollTests: " + passed + " passed, " + failed + " failed");
        if (failed > 0) System.exit(1);
    }

    private interface TestBody {
        void run() throws Exception;
    }

    private static void run(String name, TestBody body) {
        try {
            body.run();
            passed++;
            System.out.println("  PASS  " + name);
        } catch (Throwable t) {
            failed++;
            System.out.println("  FAIL  " + name + ": " + t);
            t.printStackTrace(System.out);
        }
    }

    private static void testShotDiag(File dir) throws Exception {
        // heartbeat: first at 250 ms, each once, missed ones skipped, none after the last
        check(!ShotDiag.heartbeatDue(249L, 0), "no beat before 250 ms");
        check(ShotDiag.heartbeatDue(250L, 0), "beat 0 at 250 ms");
        check(ShotDiag.nextHeartbeat(250L, 0) == 1, "next after 250 ms is 1");
        check(!ShotDiag.heartbeatDue(400L, 1), "beat 1 not before 500 ms");
        check(ShotDiag.nextHeartbeat(5200L, 1) == 6, "a stall skips missed beats (5200 ms -> 6)");
        check(!ShotDiag.heartbeatDue(5300L, 6), "no repeat beat at 5300 ms");
        int last = ShotDiag.HEARTBEAT_MS.length;
        check(ShotDiag.nextHeartbeat(60000L, 0) == last, "all beats used by 60 s");
        check(!ShotDiag.heartbeatDue(60000L, last), "no beat after the last");
        int beats = 0;
        int writes = 0;
        for (long el = 0; el <= 16000L; el += 150L) {
            if (ShotDiag.heartbeatDue(el, beats)) {
                beats = ShotDiag.nextHeartbeat(el, beats);
                writes++;
            }
        }
        check(beats == last && writes == last, "150 ms polling writes each beat once: " + beats + "/" + writes);

        String meminfo = "MemTotal:         204800 kB\nMemFree:           12800 kB\nBuffers:            1024 kB\n"
                + "Cached:            30720 kB\n";
        check(ShotDiag.meminfoKb(meminfo, "MemFree") == 12800L, "MemFree kB");
        check(ShotDiag.meminfoKb(meminfo, "Mem") == -1L, "key prefix does not match a longer key");
        check("free=13MB cached=30MB".equals(ShotDiag.memSummary(meminfo)), "mem summary: " + ShotDiag.memSummary(meminfo));
        check("free=? cached=?".equals(ShotDiag.memSummary(null)), "mem summary without /proc");
        check("1.84".equals(ShotDiag.load1("1.84 1.20 0.90 2/180 1234\n")), "load1");
        check("?".equals(ShotDiag.load1(null)), "load1 without /proc");
        check("85%".equals(ShotDiag.cpuShare(850L, 1000L)), "cpu share");
        check("?".equals(ShotDiag.cpuShare(10L, 0L)), "cpu share without wall time");

        File f = new File(dir, "MEMINFO.TXT");
        FileOutputStream out = new FileOutputStream(f);
        try {
            out.write(meminfo.getBytes("US-ASCII"));
        } finally {
            out.close();
        }
        check(meminfo.equals(ShotDiag.readSmall(f, 4096)), "readSmall whole file");
        check("MemTotal".equals(ShotDiag.readSmall(f, 8)), "readSmall stops at max");
        check(ShotDiag.readSmall(new File(dir, "NONE.TXT"), 64) == null, "readSmall missing file -> null");

        // info() from a camera callback must not wait for a card write in flushAtomic()
        File logDir = sub(dir, "MFILM");
        final AppLogger log = new AppLogger(logDir);
        log.info("before");
        final boolean[] infoDone = {false};
        final boolean[] flushDone = {false};
        Thread flusher;
        Thread writer;
        synchronized (log.writeLock) { // stands in for a slow card write
            flusher = new Thread(new Runnable() {
                public void run() {
                    log.flushAtomic();
                    synchronized (flushDone) { flushDone[0] = true; }
                }
            });
            flusher.start();
            Thread.sleep(100L);
            writer = new Thread(new Runnable() {
                public void run() {
                    log.info("during card write");
                    synchronized (infoDone) { infoDone[0] = true; }
                }
            });
            writer.start();
            writer.join(2000L);
            synchronized (infoDone) { check(infoDone[0], "info() returns while the card write is held"); }
            synchronized (flushDone) { check(!flushDone[0], "flush waits for the card write lock"); }
        }
        flusher.join(5000L);
        synchronized (flushDone) { check(flushDone[0], "flush finishes after the card write"); }
        String afterWait = new String(AtomicCardIo.readFile(new File(logDir, AppLogger.LOG_FILE)), "UTF-8");
        check(afterWait.indexOf("during card write") >= 0,
                "the waiting flush writes the newest buffer, not the one from before it waited");
        log.info("after");
        log.flushAtomic();
        String written = new String(AtomicCardIo.readFile(new File(logDir, AppLogger.LOG_FILE)), "UTF-8");
        check(written.indexOf("before") >= 0 && written.indexOf("during card write") >= 0
                && written.indexOf("after") >= 0, "all lines reach MFILM.LOG");
    }

    private static void test83Validation() {
        check(AtomicCardIo.isValid83Name("ROLL_001.TXT"), "ROLL_001.TXT valid");
        check(AtomicCardIo.isValid83Name("ROLL_999.TXT"), "ROLL_999.TXT valid");
        check(AtomicCardIo.isValid83Name("ROLL_001.TMP"), "ROLL_001.TMP valid");
        check(AtomicCardIo.isValid83Name("ROLL_001.BAK"), "ROLL_001.BAK valid");
        check(AtomicCardIo.isValid83Name("STATE.TXT"), "STATE.TXT valid");
        check(AtomicCardIo.isValid83Name("MFILM.LOG"), "MFILM.LOG valid");
        check(!AtomicCardIo.isValid83Name("ROLL_SYNC.TXT"), "9-char base rejected (failed on A5000 in 0.2.3)");
        check(!AtomicCardIo.isValid83Name("ROLL_1000.TXT"), "ROLL_1000 rejected");
        check(!AtomicCardIo.isValid83Name("roll_001.txt"), "lowercase rejected");
        check(!AtomicCardIo.isValid83Name("A.TEXT"), "4-char ext rejected");
        check(!AtomicCardIo.isValid83Name("A B.TXT"), "space rejected");
        check(!AtomicCardIo.isValid83Name("../ROLL.TXT"), "path separator rejected");
        check("ROLL_042.TXT".equals(RollLog.fileNameFor(42)), "RollLog.fileNameFor(42)");
        boolean threw = false;
        try {
            RollLog.fileNameFor(1000);
        } catch (IllegalArgumentException e) {
            threw = true;
        }
        check(threw, "roll 1000 throws");
    }

    private static void testFilmCatalog() {
        check(FilmCatalog.ALL.length == 79, "79 films synced from Darkrooms films.json");
        String[] required = {"portra400", "gold200", "ektar100", "superia400", "cinestill800t", "hp5", "trix400", "velvia50"};
        for (int i = 0; i < required.length; i++) {
            check(FilmCatalog.byKey(required[i]) != null, "film present: " + required[i]);
        }
        int sumGroups = 0;
        for (int g = 0; g < 4; g++) {
            List<FilmCatalog.Film> list = FilmCatalog.forGroup(g);
            check(list.size() > 0, "group " + g + " non-empty");
            sumGroups += list.size();
        }
        check(sumGroups == FilmCatalog.ALL.length, "all films covered by groups 0..3");
    }

    private static void testFullRollLifecycle(File dir) throws Exception {
        RollStore store = new RollStore(dir);
        RollStore.State st = store.loadAndRecover();
        check(st.activeRoll == null, "fresh card has no active roll");
        check(st.nextRollNumber == 1, "next roll is 1");

        RollLog r1 = store.startNewRoll(st, "portra400", 36, "2026-12-11 22:00:00");
        check(r1.rollNumber == 1, "roll 1 started");
        check(new File(dir, "ROLL_001.TXT").exists(), "ROLL_001.TXT created");
        check(!new File(dir, "ROLL_001.TMP").exists(), "no leftover TMP");
        check(!new File(dir, "ROLL_001.BAK").exists(), "no leftover BAK");

        for (int i = 1; i <= 36; i++) {
            String fname = String.format("DSC0%04d.ARW", 5541 + i);
            RollLog.Frame f = store.recordFrame(st, fname, 100, 5541 + i, "f/4.0", false,
                    String.format("2026-12-11 22:%02d:10", i));
            check(f.no == i, "frame no matches " + i);
        }
        check(st.activeRoll.isFull(), "roll full at 36");
        check(st.activeRoll.remainingCount() == 0, "0 remaining");

        // Duplicate frame must not increment counter
        store.recordFrame(st, "DSC05577.ARW", 100, 5577, "f/4.0", false, "2026-12-11 22:36:10");
        check(st.activeRoll.shotCount() == 36, "dedup prevented frame 37");

        store.rewindRoll(st, "2026-12-11 22:40:00");
        check(st.activeRoll == null, "active roll cleared after rewind");
        check(st.nextRollNumber == 2, "nextRoll advanced to 2");

        // Relaunch check
        RollStore.State st2 = store.loadAndRecover();
        check(st2.activeRoll == null, "no open roll on relaunch");
        check(st2.nextRollNumber == 2, "relaunch nextRoll=2");
        check("portra400".equals(st2.lastFilmKey), "lastFilm persisted");

        RollLog r2 = store.startNewRoll(st2, "hp5", 12, "2026-12-11 23:00:00");
        check(r2.rollNumber == 2, "roll 2 created");
        check(new File(dir, "ROLL_002.TXT").exists(), "ROLL_002.TXT exists");
    }

    private static void testBatteryPullRecoverFromTmp(File dir) throws Exception {
        RollStore store = new RollStore(dir);
        RollStore.State st = store.loadAndRecover();
        store.startNewRoll(st, "gold200", 24, "2026-12-11 10:00:00");
        store.recordFrame(st, "DSC05542.ARW", 100, 5542, "f/2.8", false, "2026-12-11 10:01:00");
        byte[] oldOneFrame = st.activeRoll.toUtf8Bytes();
        store.recordFrame(st, "DSC05543.ARW", 100, 5543, "f/4.0", false, "2026-12-11 10:02:00");
        byte[] newerTwoFrames = st.activeRoll.toUtf8Bytes();

        // Simulate battery pull right after target->BAK (target missing) while .TMP has the newer 2-frame file
        File target = new File(dir, "ROLL_001.TXT");
        File tmp = new File(dir, "ROLL_001.TMP");
        File bak = new File(dir, "ROLL_001.BAK");
        check(target.delete(), "simulated missing target");
        writeRaw(bak, oldOneFrame);
        writeRaw(tmp, newerTwoFrames);

        RollStore.State rec = store.loadAndRecover();
        check(rec.activeRoll != null, "recovered roll from TMP");
        check(rec.activeRoll.shotCount() == 2, "recovered newer 2 frames from TMP over 1-frame BAK");
        check("DSC05543.ARW".equals(rec.activeRoll.frames.get(1).filename), "frame 2 intact");
        check(target.exists() && !tmp.exists() && !bak.exists(), "target restored and TMP/BAK cleaned");
    }

    private static void testBatteryPullRecoverFromBak(File dir) throws Exception {
        RollStore store = new RollStore(dir);
        RollStore.State st = store.loadAndRecover();
        store.startNewRoll(st, "ektar100", 36, "2026-12-11 10:00:00");
        store.recordFrame(st, "DSC05542.ARW", 100, 5542, null, false, "2026-12-11 10:01:00");

        // Simulate battery pull while .TMP was cut in half and target was already renamed to .BAK
        File target = new File(dir, "ROLL_001.TXT");
        File tmp = new File(dir, "ROLL_001.TMP");
        File bak = new File(dir, "ROLL_001.BAK");
        check(target.renameTo(bak), "moved target to BAK");
        writeRaw(tmp, "roll=001\nfilm=".getBytes("UTF-8")); // truncated TMP

        RollStore.State rec = store.loadAndRecover();
        check(rec.activeRoll != null, "recovered roll from BAK");
        check(rec.activeRoll.shotCount() == 1, "previous frame preserved via BAK");
        check(target.exists() && !tmp.exists() && !bak.exists(), "BAK promoted, truncated TMP removed");
    }

    private static void testCorruptNulTargetRestoresBak(File dir) throws Exception {
        RollStore store = new RollStore(dir);
        RollStore.State st = store.loadAndRecover();
        store.startNewRoll(st, "velvia50", 12, "2026-12-11 10:00:00");
        store.recordFrame(st, "DSC05542.ARW", 100, 5542, null, false, "2026-12-11 10:01:00");
        byte[] backupBytes = st.activeRoll.toUtf8Bytes();

        // Target corrupted with NUL bytes (FAT zero-fill), valid BAK exists
        writeRaw(new File(dir, "ROLL_001.TXT"), new byte[] {0, 0, 0, 0, 0, 0, 0, 0});
        writeRaw(new File(dir, "ROLL_001.BAK"), backupBytes);

        RollStore.State rec = store.loadAndRecover();
        check(rec.activeRoll != null && rec.activeRoll.shotCount() == 1, "NUL target replaced by valid BAK");
    }

    private static void testStateLagRecovery(File dir) throws Exception {
        RollStore store = new RollStore(dir);
        RollStore.State st = store.loadAndRecover();
        store.startNewRoll(st, "cinestill800t", 36, "2026-12-11 20:00:00");
        store.recordFrame(st, "DSC05542.ARW", 100, 5542, "f/2.0", false, "2026-12-11 20:01:00");
        store.recordFrame(st, "DSC05543.ARW", 100, 5543, "f/2.0", false, "2026-12-11 20:02:00");

        // Delete STATE.TXT completely (simulates power loss before STATE.TXT was updated)
        check(new File(dir, "STATE.TXT").delete(), "deleted STATE.TXT");

        RollStore.State rec = store.loadAndRecover();
        check(rec.activeRoll != null, "resumed open roll without STATE.TXT");
        check(rec.activeRoll.rollNumber == 1, "roll number 1");
        check("cinestill800t".equals(rec.activeRoll.filmKey), "film key restored");
        check(rec.activeRoll.shotCount() == 2, "both frames preserved");
        check(rec.nextRollNumber == 2, "nextRollNumber=2");
    }

    private static void testCrcTamperDetectionWithBak(File dir) throws Exception {
        RollStore store = new RollStore(dir);
        RollStore.State st = store.loadAndRecover();
        store.startNewRoll(st, "trix400", 24, "2026-12-11 10:00:00");
        store.recordFrame(st, "DSC05542.ARW", 100, 5542, null, false, "2026-12-11 10:01:00");
        byte[] good = st.activeRoll.toUtf8Bytes();
        String tampered = new String(good, "UTF-8").replace("DSC05542.ARW", "DSC09999.ARW");
        check(RollLog.parse(tampered.getBytes("UTF-8"), 1) == null, "strict CRC mismatch rejects tampered roll");

        writeRaw(new File(dir, "ROLL_001.TXT"), tampered.getBytes("UTF-8"));
        writeRaw(new File(dir, "ROLL_001.BAK"), good);
        RollStore.State rec = store.loadAndRecover();
        check(rec.activeRoll != null && "DSC05542.ARW".equals(rec.activeRoll.frames.get(0).filename),
                "tampered target replaced by valid BAK");
        check(rec.recoveryWarnings.isEmpty(), "clean BAK restore leaves no corruption warning");
    }

    private static void testPartialCrcRecovery(File dir) throws Exception {
        RollStore store = new RollStore(dir);
        RollStore.State st = store.loadAndRecover();
        store.startNewRoll(st, "portra400", 36, "2026-12-11 10:00:00");
        store.recordFrame(st, "DSC05542.ARW", 100, 5542, "f/4.0", false, "2026-12-11 10:01:00");
        store.recordFrame(st, "DSC05543.ARW", 100, 5543, "f/4.0", false, "2026-12-11 10:02:00");
        store.recordFrame(st, "DSC05544.ARW", 100, 5544, "f/4.0", false, "2026-12-11 10:03:00");

        // Corrupt ONLY frame 2 with no .BAK/.TMP present
        String broken = st.activeRoll.format().replace("DSC05543.ARW", "DSC09999.ARW");
        writeRaw(new File(dir, "ROLL_001.TXT"), broken.getBytes("UTF-8"));

        RollStore.State rec = store.loadAndRecover();
        check(rec.activeRoll != null, "roll NOT dropped on single bad CRC line");
        check(rec.activeRoll.shotCount() == 2, "kept the 2 valid frames");
        check("DSC05542.ARW".equals(rec.activeRoll.frames.get(0).filename), "frame 1 preserved");
        check("DSC05544.ARW".equals(rec.activeRoll.frames.get(1).filename), "frame 3 preserved");
        check(!rec.recoveryWarnings.isEmpty(), "surfaces user-visible warning for red banner");
        check(rec.activeRoll.nextFrameNumber() == 4, "next frame advances past #3 to #4");
    }

    private static void testRollHeaderMismatchRejected(File dir) throws Exception {
        RollStore store = new RollStore(dir);
        RollStore.State st = store.loadAndRecover();
        store.startNewRoll(st, "portra400", 12, "2026-12-11 10:00:00");
        store.recordFrame(st, "DSC05542.ARW", 100, 5542, null, false, "2026-12-11 10:01:00");
        byte[] goodRoll1 = st.activeRoll.toUtf8Bytes();
        store.rewindRoll(st, "2026-12-11 10:05:00");

        store.startNewRoll(st, "hp5", 24, "2026-12-11 10:10:00");
        store.recordFrame(st, "DSC05543.ARW", 100, 5543, null, false, "2026-12-11 10:11:00");
        byte[] roll2Before = AtomicCardIo.readFile(new File(dir, "ROLL_002.TXT"));

        // Corrupt ROLL_001.TXT so its header claims roll=002 (must NOT parse as roll 2 or overwrite ROLL_002.TXT)
        String mismatched = new String(goodRoll1, "UTF-8").replace("roll=001", "roll=002");
        check(RollLog.parse(mismatched.getBytes("UTF-8"), 1) == null, "strict parse rejects roll=002 in ROLL_001");
        check(RollLog.parseRecovering(mismatched.getBytes("UTF-8"), 1).roll == null, "recovering parse also rejects roll mismatch");

        writeRaw(new File(dir, "ROLL_001.TXT"), mismatched.getBytes("UTF-8"));
        RollStore.State rec = store.loadAndRecover();
        check(rec.activeRoll != null && rec.activeRoll.rollNumber == 2, "real ROLL_002 remains active");
        check("hp5".equals(rec.activeRoll.filmKey), "ROLL_002 film intact");
        check(!rec.recoveryWarnings.isEmpty(), "mismatch surfaced in recoveryWarnings");
        check(new String(AtomicCardIo.readFile(new File(dir, "ROLL_002.TXT")), "UTF-8")
                .equals(new String(roll2Before, "UTF-8")), "ROLL_002.TXT untouched");

        // When a clean ROLL_001.BAK exists, recoverAtomic replaces mismatched ROLL_001.TXT with valid BAK
        writeRaw(new File(dir, "ROLL_001.BAK"), goodRoll1);
        RollStore.State rec2 = store.loadAndRecover();
        RollLog restored1 = RollLog.parse(AtomicCardIo.readFile(new File(dir, "ROLL_001.TXT")), 1);
        check(restored1 != null && restored1.rollNumber == 1, "mismatched ROLL_001 replaced by valid BAK");
        check(rec2.recoveryWarnings.isEmpty(), "no warning after clean BAK restore");
    }

    private static void testNewerTmpPromotedOverValidTarget(File dir) throws Exception {
        RollStore store = new RollStore(dir);
        RollStore.State st = store.loadAndRecover();
        store.startNewRoll(st, "gold200", 24, "2026-12-11 11:00:00");
        store.recordFrame(st, "DSC05542.ARW", 100, 5542, "f/4.0", false, "2026-12-11 11:01:00");
        byte[] oneFrameBytes = st.activeRoll.toUtf8Bytes();
        store.recordFrame(st, "DSC05543.ARW", 100, 5543, "f/5.6", false, "2026-12-11 11:02:00");
        byte[] twoFrameBytes = st.activeRoll.toUtf8Bytes();
        byte[] rewoundTwoFrameBytes = st.activeRoll.toUtf8BytesWithRewound("2026-12-11 11:05:00");

        File target = new File(dir, "ROLL_001.TXT");
        File tmp = new File(dir, "ROLL_001.TMP");

        // Case A: valid target (1 frame) + newer valid .TMP (2 frames) -> promote .TMP
        writeRaw(target, oneFrameBytes);
        writeRaw(tmp, twoFrameBytes);
        RollStore.State recA = store.loadAndRecover();
        check(recA.activeRoll != null && recA.activeRoll.shotCount() == 2, "newer 2-frame TMP promoted over 1-frame target");
        check(!tmp.exists(), "TMP consumed on promotion");

        // Case B: valid target (2 frames) + stale older .TMP (1 frame) -> keep target, delete stale .TMP
        writeRaw(target, twoFrameBytes);
        writeRaw(tmp, oneFrameBytes);
        RollStore.State recB = store.loadAndRecover();
        check(recB.activeRoll != null && recB.activeRoll.shotCount() == 2, "2-frame target kept over older 1-frame TMP");
        check(!tmp.exists(), "stale TMP deleted");

        // Case C: valid open target (2 frames) + valid rewound .TMP (2 frames + # rewound) -> promote rewound .TMP
        writeRaw(target, twoFrameBytes);
        writeRaw(tmp, rewoundTwoFrameBytes);
        RollStore.State recC = store.loadAndRecover();
        check(recC.activeRoll == null, "rewound TMP promoted over open target with same frame count");
        check(!tmp.exists(), "rewound TMP consumed");
    }

    private static void testFailedRewindDoesNotPoisonRoll(File dir) throws Exception {
        RollStore store = new RollStore(dir);
        RollStore.State st = store.loadAndRecover();
        store.startNewRoll(st, "portra400", 12, "2026-12-11 12:00:00");
        store.recordFrame(st, "DSC05542.ARW", 100, 5542, "f/4.0", false, "2026-12-11 12:01:00");

        // Block atomic write to ROLL_001.TMP by placing a directory at that exact path
        File blockingTmp = new File(dir, "ROLL_001.TMP");
        check(blockingTmp.mkdir(), "created blocking ROLL_001.TMP dir");

        boolean failedAsExpected = false;
        try {
            store.rewindRoll(st, "2026-12-11 12:02:00");
        } catch (IOException e) {
            failedAsExpected = true;
        }
        check(failedAsExpected, "rewindRoll threw IOException when TMP blocked");
        check(st.activeRoll != null, "activeRoll still present after failed rewind");
        check(!st.activeRoll.isRewound(), "activeRoll NOT marked rewound after failed rewind");

        // Unblock and verify next shutter frame records cleanly without IllegalStateException
        check(blockingTmp.delete(), "removed blocking ROLL_001.TMP dir");
        RollLog.Frame f2 = store.recordFrame(st, "DSC05543.ARW", 100, 5543, "f/4.0", false, "2026-12-11 12:03:00");
        check(f2.no == 2 && st.activeRoll.shotCount() == 2, "next frame recorded cleanly after failed rewind");
    }

    private static void testSaveStateFailureHandled(File dir) throws Exception {
        RollStore store = new RollStore(dir);
        RollStore.State st = store.loadAndRecover();

        // Block STATE.TXT writes via a directory named STATE.TMP
        File blockingStateTmp = new File(dir, "STATE.TMP");
        check(blockingStateTmp.mkdir(), "created blocking STATE.TMP dir");

        // 1. startNewRoll writes ROLL_001.TXT, sets activeRoll, and surfaces lastStateWarning without throwing
        RollLog r1 = store.startNewRoll(st, "ektar100", 24, "2026-12-11 13:00:00");
        check(r1.rollNumber == 1 && st.activeRoll == r1, "roll 1 active despite STATE.TXT failure");
        check(st.lastStateWarning != null, "lastStateWarning set on startNewRoll");

        // 2. Guard prevents accidentally opening a second open roll while roll 1 is active
        boolean blockedDup = false;
        try {
            store.startNewRoll(st, "hp5", 24, "2026-12-11 13:00:05");
        } catch (IllegalStateException e) {
            blockedDup = true;
        }
        check(blockedDup, "second startNewRoll blocked while activeRoll is open");
        check(!new File(dir, "ROLL_002.TXT").exists(), "no duplicate ROLL_002.TXT created");

        // 3. recordFrame still succeeds on ROLL_001.TXT and reports state warning (not roll write failure)
        RollLog.Frame f1 = store.recordFrame(st, "DSC05542.ARW", 100, 5542, "f/5.6", false, "2026-12-11 13:01:00");
        check(f1.no == 1 && st.lastStateWarning != null, "frame saved to ROLL_001 despite STATE.TXT failure");

        // 4. rewindRoll still closes ROLL_001.TXT cleanly
        store.rewindRoll(st, "2026-12-11 13:02:00");
        check(st.activeRoll == null && st.lastStateWarning != null, "roll rewound despite STATE.TXT failure");

        // 5. Remove blocker and verify relaunch sees closed ROLL_001 and nextRoll=2
        check(blockingStateTmp.delete(), "removed blocking STATE.TMP dir");
        RollStore.State rec = store.loadAndRecover();
        check(rec.activeRoll == null && rec.nextRollNumber == 2, "relaunch reconciled closed ROLL_001 cleanly");
    }

    private static void testInterruptedShotRecovery(File root) throws Exception {
        File mfilm = sub(root, "MFILM");
        File dcim = sub(root, "DCIM");
        File d100 = sub(dcim, "100MSDCF");

        RollStore store = new RollStore(mfilm);
        RollStore.State st = store.loadAndRecover();
        store.startNewRoll(st, "portra400", 12, "2026-12-11 14:00:00");
        writeRaw(new File(d100, "DSC05542.ARW"), new byte[2048]);
        writeRaw(new File(d100, "DSC05542.JPG"), new byte[1024]);
        store.recordFrame(st, "DSC05542.ARW", 100, 5542, "f/4.0", false, "2026-12-11 14:01:00");

        DcimScanner.Snapshot preShot = DcimScanner.takeSnapshot(dcim);

        // Case 1: 0 new photos on card -> WARN_MISSING
        DcimScanner.InterruptedShotResult r0 = DcimScanner.checkInterruptedShot(
                dcim, st.activeRoll, preShot, new String[] {"ARW", "JPG"});
        check(r0.action == DcimScanner.InterruptedShotResult.ACTION_WARN_MISSING, "0 new files -> warn missing");

        // Case 2: 1 unambiguous new photo on card -> ACTION_RECORD_FRAME
        writeRaw(new File(d100, "DSC05543.ARW"), new byte[2048]);
        writeRaw(new File(d100, "DSC05543.JPG"), new byte[1024]);
        DcimScanner.InterruptedShotResult r1 = DcimScanner.checkInterruptedShot(
                dcim, st.activeRoll, preShot, new String[] {"ARW", "JPG"});
        check(r1.action == DcimScanner.InterruptedShotResult.ACTION_RECORD_FRAME, "1 new file -> record frame");
        check("DSC05543.ARW".equals(r1.filename) && r1.dirNo == 100 && r1.fileNo == 5543 && !r1.jpegOnly,
                "recovered exact DSC05543.ARW");

        // Case 3: Cold relaunch via STATE.TXT pendingShot=1 (no in-memory baseline, compares to roll.lastFrame)
        st.interruptedSaving = true;
        store.saveState(st);
        RollStore.State cold = store.loadAndRecover();
        check(cold.interruptedSaving, "pendingShot=1 persisted across relaunch");
        DcimScanner.InterruptedShotResult rCold = DcimScanner.checkInterruptedShot(
                dcim, cold.activeRoll, null, new String[] {"ARW", "JPG"});
        check(rCold.action == DcimScanner.InterruptedShotResult.ACTION_RECORD_FRAME
                && "DSC05543.ARW".equals(rCold.filename), "cold relaunch finds DSC05543.ARW after lastFrame 5542");

        // Case 4: >1 new photos -> WARN_AMBIGUOUS (never guesses)
        writeRaw(new File(d100, "DSC05544.ARW"), new byte[2048]);
        DcimScanner.InterruptedShotResult rMulti = DcimScanner.checkInterruptedShot(
                dcim, st.activeRoll, preShot, new String[] {"ARW", "JPG"});
        check(rMulti.action == DcimScanner.InterruptedShotResult.ACTION_WARN_AMBIGUOUS, "2 new files -> warn ambiguous");
    }

    private static void testClockResetOrdering(File dir) throws Exception {
        RollStore store = new RollStore(dir);
        RollStore.State st = store.loadAndRecover();
        store.startNewRoll(st, "superia400", 36, "2026-12-11 18:00:00");
        store.recordFrame(st, "DSC05542.ARW", 100, 5542, null, false, "2026-12-11 18:01:00");
        store.recordFrame(st, "DSC05543.ARW", 100, 5543, null, false, "2026-12-11 18:02:00");
        // Battery pull resets A5000 clock back to 2014-01-01
        RollStore.State rec = store.loadAndRecover();
        store.recordFrame(rec, "DSC05544.ARW", 100, 5544, null, false, "2014-01-01 00:01:12");
        store.recordFrame(rec, "_DSC5545.ARW", 100, 5545, null, false, "2014-01-01 00:01:25");
        // Duplicate of 2014 frame must be deduped by (dirNo, fileNo) regardless of timestamp
        store.recordFrame(rec, "DSC05544.ARW", 100, 5544, null, false, "2014-01-01 00:02:00");

        RollStore.State rec2 = store.loadAndRecover();
        check(rec2.activeRoll.shotCount() == 4, "4 frames kept (deduped 2014 repeat)");
        check(rec2.activeRoll.frames.get(0).no == 1 && "DSC05542.ARW".equals(rec2.activeRoll.frames.get(0).filename), "frame 1 first");
        check(rec2.activeRoll.frames.get(2).no == 3 && "DSC05544.ARW".equals(rec2.activeRoll.frames.get(2).filename), "2014 frame stays #3");
        check(rec2.activeRoll.frames.get(3).no == 4 && "_DSC5545.ARW".equals(rec2.activeRoll.frames.get(3).filename), "Adobe RGB _DSC frame stays #4");
    }

    private static void testDcimScannerReadOnlyAndStability(File root) throws Exception {
        File dcim = new File(root, "DCIM");
        File d100 = new File(dcim, "100MSDCF");
        d100.mkdirs();
        File f1 = new File(d100, "DSC05541.JPG");
        File f2 = new File(d100, "DSC05541.ARW");
        File f3 = new File(d100, "_DSC5542.ARW");
        File f4 = new File(d100, "_DSC5542.JPG");
        writeRaw(f1, new byte[1024]);
        writeRaw(f2, new byte[4096]);
        writeRaw(f3, new byte[4096]);
        writeRaw(f4, new byte[2048]);
        long m3Before = f3.lastModified();
        int countBefore = d100.list().length;

        DcimScanner.DcfNumber newest = DcimScanner.findNewest(dcim);
        check(newest != null && newest.dirNo == 100 && newest.fileNo == 5542, "newest is 100/5542");
        DcimScanner.DcfNumber next = DcimScanner.guessNext(dcim);
        check(next.dirNo == 100 && next.fileNo == 5543, "guessNext is 100/5543");

        String[] exts = DcimScanner.expectedExtensions("rawjpeg");
        DcimScanner.ProbeResult p1 = DcimScanner.probeFiles(dcim, 100, 5542, exts);
        check(p1.allExpectedPresent && p1.hasArw && p1.hasJpg, "both ARW and JPG found");
        check("_DSC5542.ARW".equals(p1.primaryFilename), "primary prefers ARW (_DSC5542.ARW)");

        // Stability signature stays identical when file sizes do not change, and changes when ARW grows
        DcimScanner.ProbeResult p2 = DcimScanner.probeFiles(dcim, 100, 5542, exts);
        check(p1.sizeSignature == p2.sizeSignature, "stable file produces identical sizeSignature");
        writeRaw(f3, new byte[8192]);
        DcimScanner.ProbeResult p3 = DcimScanner.probeFiles(dcim, 100, 5542, exts);
        check(p3.sizeSignature != p1.sizeSignature, "growing file changes sizeSignature");

        // Read-only assertion: DcimScanner created/deleted zero files and did not alter untouched files
        check(d100.list().length == countBefore, "DCIM file count unchanged (read-only)");
        check(f1.length() == 1024 && f2.length() == 4096 && m3Before > 0, "untouched DCIM files unchanged");

        check(DcimScanner.isJpegOnlyFormat("jpeg"), "jpeg detected as JPEG-only");
        check(DcimScanner.isJpegOnlyFormat("fine"), "fine detected as JPEG-only");
        check(!DcimScanner.isJpegOnlyFormat("rawjpeg"), "rawjpeg is NOT JPEG-only");
        check(!DcimScanner.isJpegOnlyFormat("raw"), "raw is NOT JPEG-only");
    }

    /** Sony #19 (a7 II): Set File Name changes the first three letters; every shot was "not seen in 15 s". */
    private static void testCustomFileNames(File root) throws Exception {
        File dcim = sub(root, "DCIM");
        File d100 = sub(dcim, "100MSDCF");
        String[] both = DcimScanner.expectedExtensions("rawjpeg");
        writeRaw(new File(d100, "DSC00041.ARW"), new byte[4096]);
        DcimScanner.Snapshot before = DcimScanner.takeSnapshot(dcim);

        // sRGB: three own letters and five digits
        writeRaw(new File(d100, "A7M00042.JPG"), new byte[1024]);
        DcimScanner.ProbeResult half = DcimScanner.probeFiles(dcim, 100, 42, both);
        check(!half.allExpectedPresent && half.hasJpg && !half.hasArw, "JPG alone: still waiting for the ARW");
        writeRaw(new File(d100, "A7M00042.ARW"), new byte[4096]);
        DcimScanner.DcfNumber f = DcimScanner.findNewPhotoAfter(dcim, before);
        check(f != null && f.dirNo == 100 && f.fileNo == 42, "A7M00042 is found as the new photo 100/42");
        DcimScanner.ProbeResult p = DcimScanner.probeFiles(dcim, 100, 42, both);
        check(p.allExpectedPresent && "A7M00042.ARW".equals(p.primaryFilename), "the frame keeps its real name");
        check(p.sizeSignature == DcimScanner.probeFiles(dcim, 100, 42, both).sizeSignature, "signature is stable");
        writeRaw(new File(d100, "A7M00042.ARW"), new byte[8192]);
        check(p.sizeSignature != DcimScanner.probeFiles(dcim, 100, 42, both).sizeSignature, "a growing file changes it");
        check(DcimScanner.findDirForFileNo(dcim, 42, before) == 100, "folder found from the file number");

        // Adobe RGB: underscore, three own letters, four digits
        writeRaw(new File(d100, "_A7M0043.ARW"), new byte[4096]);
        DcimScanner.ProbeResult adobe = DcimScanner.probeFiles(dcim, 100, 43, DcimScanner.expectedExtensions("raw"));
        check(adobe.allExpectedPresent && "_A7M0043.ARW".equals(adobe.primaryFilename), "Adobe RGB name _A7M0043");

        // the log line for a photo that wasn't seen
        writeRaw(new File(d100, "notes.txt"), new byte[8]);
        check("DCIM has 1 entries; 100MSDCF: 5 files, 4 photos, last _A7M0043.ARW, not photos: notes.txt"
                .equals(DcimScanner.describe(dcim)),
                "describe: " + DcimScanner.describe(dcim));
        check("no DCIM folder".equals(DcimScanner.describe(new File(root, "none"))), "describe without DCIM");

        // not camera photos
        check(DcimScanner.parsePhotoFileNo("100MSDCF", "IMG-0042.JPG") == -1, "a name with '-' is not a DCF photo");
        check(DcimScanner.parsePhotoFileNo("100MSDCF", "A7M0004X.ARW") == -1, "four digits are needed");
        check(DcimScanner.parsePhotoFileNo("100MSDCF", "A7M0+042.ARW") == -1, "a sign is not a digit");
        check(DcimScanner.parsePhotoFileNo("100MSDCF", "A7M00042.MP4") == -1, "a movie is not a photo");
    }

    /** Coco review 1: IMG_0500 or DJI_0001 in another folder must not become the newest photo on the card. */
    private static void testForeignFolders(File root) throws Exception {
        String[][] cards = {{"101CANON", "IMG_0500.JPG"}, {"100CANON", "IMG_0500.JPG"}, {"999MEDIA", "DJI_0001.JPG"}};
        String[] both = DcimScanner.expectedExtensions("rawjpeg");
        for (int k = 0; k < cards.length; k++) {
            for (int own = 0; own < 2; own++) {
                String what = cards[k][0] + (own == 0 ? " + DSC" : " + A7M");
                String letters = own == 0 ? "DSC0" : "A7M0";
                File dcim = sub(sub(root, "c" + k + own), "DCIM");
                File sony = sub(dcim, "100MSDCF");
                writeRaw(new File(sub(dcim, cards[k][0]), cards[k][1]), new byte[1024]);
                writeRaw(new File(sony, letters + "0042.ARW"), new byte[4096]);
                writeRaw(new File(sony, letters + "0042.JPG"), new byte[1024]);
                DcimScanner.Snapshot before = DcimScanner.takeSnapshot(dcim);
                check(before.newest != null && before.newest.dirNo == 100 && before.newest.fileNo == 42,
                        what + ": the newest photo is the Sony one");
                writeRaw(new File(sony, letters + "0043.ARW"), new byte[4096]);
                writeRaw(new File(sony, letters + "0043.JPG"), new byte[1024]);
                List<DcimScanner.DcfNumber> added = DcimScanner.findNewPhotosAfter(dcim, before);
                DcimScanner.DcfNumber f = DcimScanner.pickShotFile(added, before.newest, false);
                check(f != null && f.dirNo == 100 && f.fileNo == 43, what + ": the shot is found at once");
                check(DcimScanner.countAbove(added, before.newest) == 1, what + ": one press, one photo");
                DcimScanner.InterruptedShotResult r = DcimScanner.checkInterruptedShot(dcim, new long[0], true, null,
                        before.newest.dirNo, before.newest.fileNo, both, 0L, 0L);
                check(r.action == DcimScanner.InterruptedShotResult.ACTION_RECORD_FRAME
                        && (letters + "0043.ARW").equals(r.filename), what + ": an interrupted shot is recovered");
            }
        }
        check(DcimScanner.isSonyDir("10061224"), "date form folder is Sony's");
        check(!DcimScanner.isSonyDir("100CANON") && !DcimScanner.isSonyDir("MISC"), "other folders are not");
        check(DcimScanner.parsePhotoFileNo("100CANON", "DSC00042.JPG") == 42, "DSC names count anywhere, as before");
    }

    /** Coco review 2 and 3: the shot watcher's probe. */
    private static void testShotProbe(File root) throws Exception {
        File dcim = sub(root, "DCIM");
        File d100 = sub(dcim, "100MSDCF");
        String[] both = DcimScanner.expectedExtensions("rawjpeg");

        // an old A7M00043 is on the card, the camera (letters set back to DSC) names 100/43 for the new shot
        writeRaw(new File(d100, "A7M00043.ARW"), new byte[4096]);
        writeRaw(new File(d100, "A7M00043.JPG"), new byte[1024]);
        DcimScanner.ShotProbe old = new DcimScanner.ShotProbe(DcimScanner.takeSnapshot(dcim));
        check(old.probe(dcim, 100, 43, both, 0L).primaryFilename == null, "the old A7M00043 is not this shot");
        writeRaw(new File(d100, "DSC00043.ARW"), new byte[4096]);
        writeRaw(new File(d100, "DSC00043.JPG"), new byte[1024]);
        check("DSC00043.ARW".equals(old.probe(dcim, 100, 43, both, 150L).primaryFilename), "the new DSC00043 is");

        // one probe every 150 ms, as in watchRealShot
        DcimScanner.ShotProbe shot = new DcimScanner.ShotProbe(DcimScanner.takeSnapshot(dcim));
        for (long t = 0; t < 1200; t += 150) {
            check(shot.probe(dcim, 100, 44, both, t).primaryFilename == null, "nothing at " + t);
        }
        check(shot.listings == 2, "8 polls list the folder twice, not 8 times: " + shot.listings);
        writeRaw(new File(d100, "A7M00044.ARW"), new byte[2048]);
        writeRaw(new File(d100, "A7M00044.JPG"), new byte[1024]);
        DcimScanner.ProbeResult p = shot.probe(dcim, 100, 44, both, 1200L);
        check(p.allExpectedPresent && "A7M00044.ARW".equals(p.primaryFilename), "found at the next listing");
        writeRaw(new File(d100, "A7M00044.ARW"), new byte[4096]);
        check(shot.probe(dcim, 100, 44, both, 1350L).sizeSignature != p.sizeSignature, "growth is seen by name");
        check(shot.listings == 3, "no listing once the letters are known: " + shot.listings);
    }

    /** Sony #15 / #11: RAW only is switched to RAW+JPG while M-Film holds the camera, else the RAW ONLY alert. */
    private static void testRawOnlyFormat() {
        check(DcimScanner.isRawOnlyFormat("raw"), "raw is RAW only");
        check(DcimScanner.isRawOnlyFormat("RAW"), "RAW (capitals) is RAW only");
        check(!DcimScanner.isRawOnlyFormat("rawjpeg"), "rawjpeg is NOT RAW only");
        check(!DcimScanner.isRawOnlyFormat("jpeg"), "jpeg is NOT RAW only");
        check(!DcimScanner.isRawOnlyFormat("fine"), "fine is NOT RAW only");
        check(!DcimScanner.isRawOnlyFormat(null), "null is NOT RAW only");
        check(!DcimScanner.isRawOnlyFormat(""), "empty is NOT RAW only");

        String a5000 = "jpeg,raw,rawjpeg";   // storage-fmt-values from the A5000 probe 0.2.1 PARAMS.TXT
        check(DcimScanner.shouldSwitchToRawJpeg("raw", a5000), "raw + A5000 list -> switch to rawjpeg");
        check(DcimScanner.shouldSwitchToRawJpeg("raw", "jpeg, raw, RAWJPEG"), "list with spaces/capitals -> switch");
        check(!DcimScanner.shouldSwitchToRawJpeg("rawjpeg", a5000), "already rawjpeg -> no switch");
        check(!DcimScanner.shouldSwitchToRawJpeg("jpeg", a5000), "jpeg -> no switch (JPEG ONLY alert instead)");
        check(!DcimScanner.shouldSwitchToRawJpeg("raw", null), "unknown list -> no switch");
        check(!DcimScanner.shouldSwitchToRawJpeg("raw", ""), "empty list -> no switch");
        check(!DcimScanner.shouldSwitchToRawJpeg("raw", "jpeg,raw"), "list without rawjpeg -> no switch");
        check(!DcimScanner.shouldSwitchToRawJpeg("raw", "rawjpegx"), "near-miss value -> no switch");
        check(!DcimScanner.shouldSwitchToRawJpeg(null, a5000), "null format -> no switch");

        // what the shot watcher waits for, before and after the switch
        String[] raw = DcimScanner.expectedExtensions("raw");
        check(raw.length == 1 && "ARW".equals(raw[0]), "raw waits for ARW only");
        String[] both = DcimScanner.expectedExtensions("rawjpeg");
        check(both.length == 2 && "ARW".equals(both[0]) && "JPG".equals(both[1]), "rawjpeg waits for ARW + JPG");
        String[] jpg = DcimScanner.expectedExtensions("jpeg");
        check(jpg.length == 1 && "JPG".equals(jpg[0]), "jpeg waits for JPG only");
    }

    private static void testDcimSnapshotEmptyJumpMultiFolder(File root) throws Exception {
        File dcim = sub(root, "DCIM");

        // 1. Empty / freshly formatted card -> camera counter writes jumped number 100/5542
        DcimScanner.Snapshot emptySnap = DcimScanner.takeSnapshot(dcim);
        check(emptySnap.size() == 0 && emptySnap.newest == null, "empty card snapshot is empty");
        File d100 = sub(dcim, "100MSDCF");
        writeRaw(new File(d100, "DSC05542.ARW"), new byte[4096]);
        DcimScanner.DcfNumber found1 = DcimScanner.findNewPhotoAfter(dcim, emptySnap);
        check(found1 != null && found1.dirNo == 100 && found1.fileNo == 5542,
                "empty card finds jumped camera counter 100/5542 (not 100/0001)");

        // 2. Update snapshot in-memory without rescanning disk; next jumped number 100/5549 is found
        DcimScanner.Snapshot after1 = emptySnap.withAdded(100, 5542);
        check(DcimScanner.findNewPhotoAfter(dcim, after1) == null, "no new photo after adding 100/5542 to snapshot");
        writeRaw(new File(d100, "DSC05549.ARW"), new byte[4096]);
        DcimScanner.DcfNumber found2 = DcimScanner.findNewPhotoAfter(dcim, after1);
        check(found2 != null && found2.dirNo == 100 && found2.fileNo == 5549,
                "finds non-consecutive jumped file 100/5549");

        // 3. Multiple DCIM folders: camera rolls over into 101MSDCF/DSC00001.ARW
        DcimScanner.Snapshot after2 = after1.withAdded(100, 5549);
        File d101 = sub(dcim, "101MSDCF");
        writeRaw(new File(d101, "DSC00001.ARW"), new byte[4096]);
        DcimScanner.DcfNumber found3 = DcimScanner.findNewPhotoAfter(dcim, after2);
        check(found3 != null && found3.dirNo == 101 && found3.fileNo == 1,
                "finds rollover photo in second folder 101MSDCF/DSC00001.ARW");
    }

    /** Replays issue #285 (ILCE-6000 MFILM.LOG): frame 4 made DSC02326+DSC02327, frame 8 then took DSC02326. */
    private static void testBurstLeftoverNotNextFrame(File root) throws Exception {
        File dcim = sub(root, "DCIM");
        File d100 = sub(dcim, "100MSDCF");
        for (int n = 2323; n <= 2325; n++) writeRaw(new File(d100, "DSC0" + n + ".ARW"), new byte[4096]);
        DcimScanner.Snapshot base = DcimScanner.takeSnapshot(dcim);

        // frame 4: one press, two files
        writeRaw(new File(d100, "DSC02326.ARW"), new byte[4096]);
        writeRaw(new File(d100, "DSC02327.ARW"), new byte[4096]);
        List<DcimScanner.DcfNumber> added = DcimScanner.findNewPhotosAfter(dcim, base);
        DcimScanner.DcfNumber f4 = DcimScanner.pickShotFile(added, base.newest, false);
        check(f4 != null && f4.fileNo == 2327, "frame 4 takes the newest file of the burst (2327)");
        check(DcimScanner.countAbove(added, base.newest) == 2, "the burst is seen: 2 photos for one press");
        base = base.withAdded(100, 2327);

        // frames 5-7: one file each
        for (int n = 2328; n <= 2330; n++) {
            writeRaw(new File(d100, "DSC0" + n + ".ARW"), new byte[4096]);
            added = DcimScanner.findNewPhotosAfter(dcim, base);
            DcimScanner.DcfNumber f = DcimScanner.pickShotFile(added, base.newest, false);
            check(f != null && f.fileNo == n, "frame takes " + n);
            check(DcimScanner.countAbove(added, base.newest) == 1, "single shot counts 1 for " + n);
            base = base.withAdded(100, n);
        }

        // frame 8: pressed, its file not on the card yet; 2326 is still new against the baseline
        added = DcimScanner.findNewPhotosAfter(dcim, base);
        check(added.size() == 1 && added.get(0).fileNo == 2326, "leftover 2326 is still new against the baseline");
        check(DcimScanner.pickShotFile(added, base.newest, false) == null,
                "before the 15 s timeout the leftover 2326 is not taken as frame 8 (0.1.3 Beta took it)");
        writeRaw(new File(d100, "DSC02331.ARW"), new byte[4096]);
        DcimScanner.DcfNumber f8 = DcimScanner.pickShotFile(DcimScanner.findNewPhotosAfter(dcim, base), base.newest, false);
        check(f8 != null && f8.fileNo == 2331, "frame 8 waits for its own file 2331");

        // timeout path: a lower new file only from another folder (e.g. a lower REC folder chosen on the camera)
        DcimScanner.Snapshot only = DcimScanner.Snapshot.EMPTY.withAdded(100, 2330);
        List<DcimScanner.DcfNumber> lower = new java.util.ArrayList<DcimScanner.DcfNumber>();
        lower.add(new DcimScanner.DcfNumber(100, 2326));
        check(DcimScanner.pickShotFile(lower, only.newest, true) == null,
                "timeout never takes a same-folder leftover below the floor");
        List<DcimScanner.DcfNumber> otherDir = new java.util.ArrayList<DcimScanner.DcfNumber>();
        otherDir.add(new DcimScanner.DcfNumber(100, 1));
        DcimScanner.Snapshot hi = DcimScanner.Snapshot.EMPTY.withAdded(101, 40);
        DcimScanner.DcfNumber lowFolder = DcimScanner.pickShotFile(otherDir, hi.newest, true);
        check(lowFolder != null && lowFolder.dirNo == 100 && lowFolder.fileNo == 1,
                "timeout accepts a new file in a lower REC folder");
        check(DcimScanner.pickShotFile(otherDir, hi.newest, false) == null, "before the timeout the lower folder waits");
        check(DcimScanner.pickShotFile(lower, null, false).fileNo == 2326, "no floor (empty card) keeps the highest new file");
        check(DcimScanner.pickShotFile(new java.util.ArrayList<DcimScanner.DcfNumber>(), only.newest, true) == null,
                "nothing new gives null");

        // a new folder above the floor still counts (101MSDCF/DSC00001 after 100/2331)
        DcimScanner.Snapshot b2 = base.withAdded(100, 2331);
        writeRaw(new File(sub(dcim, "101MSDCF"), "DSC00001.ARW"), new byte[4096]);
        DcimScanner.DcfNumber roll = DcimScanner.pickShotFile(DcimScanner.findNewPhotosAfter(dcim, b2), b2.newest, false);
        check(roll != null && roll.dirNo == 101 && roll.fileNo == 1, "folder rollover 101/0001 is above the floor");
    }

    /**
     * #285 and the 4:3 LCDs of the a7, RX and HX bodies: the layout is as high as the display's shape asks for,
     * so shapes come out square and the screen is filled.
     */
    private static void testDisplayShape() {
        float w = DisplayShape.BASE_W;
        check(DisplayShape.layoutHeight(16f / 9f) == 480f, "16:9: the layout as drawn for the A5000");
        check(DisplayShape.layoutHeight(0f) == 480f, "an unknown aspect changes nothing");
        check(DisplayShape.layoutHeight(16f / 9f * 0.98f) == 480f, "a 2% difference is left as it is");
        check(DisplayShape.layoutHeight(2f) == 480f && Math.abs(DisplayShape.squeezeX(2f) - 0.888889f) < 1e-4f,
                "a wider display: squeezed side to side");
        float[] shapes = {4f / 3f, 3f / 2f, 5f / 3f, 11f / 9f};
        for (float a : shapes) {
            check(Math.abs(w / DisplayShape.layoutHeight(a) - a) < 1e-3f && DisplayShape.squeezeX(a) == 1f,
                    "the layout has the display's own shape at " + a);
        }
        check(DisplayShape.layoutHeight(1f) == DisplayShape.layoutHeight(11f / 9f), "never higher than 11:9");

        // a 3:2 picture: bars at the sides on 16:9, above and below on 4:3; a 4:3 one fills a 4:3 display
        float[] p = DisplayShape.picture(16f / 9f, 1.5f);
        check(p[1] == 0f && p[3] == 480f && Math.abs(p[0] - 66.7f) < 0.1f && Math.abs(p[2] - 787.3f) < 0.1f, "3:2 on 16:9");
        p = DisplayShape.picture(4f / 3f, 1.5f);
        check(p[0] == 0f && p[2] == w && Math.abs((p[2] - p[0]) / (p[3] - p[1]) - 1.5f) < 1e-3f
                && Math.abs(p[1] - (640.5f - p[3])) < 0.1f, "3:2 on 4:3: whole width, centred, in shape");
        p = DisplayShape.picture(4f / 3f, 4f / 3f);
        check(Math.abs(p[0]) < 0.01f && Math.abs(p[1]) < 0.01f && Math.abs(p[3] - 640.5f) < 0.01f, "4:3 on 4:3 fills it");

        check(DisplayShape.choose(1.5f, false, 4f / 3f) == 1.5f, "what the firmware reports wins");
        check(DisplayShape.choose(0f, false, 4f / 3f) == 4f / 3f, "no report: the body's own LCD");
        check(DisplayShape.choose(0f, true, 16f / 9f) == 4f / 3f, "no report from an EVF: 4:3");

        int[] codes = {1, 3, Integer.MIN_VALUE, 7, 2};
        float[] values = {1.5f, 4f / 3f, 5f / 3f, 11f / 9f, 16f / 9f};
        check(DisplayShape.aspectOf(2, codes, values) == 16f / 9f, "aspect code from the firmware's own constants");
        check(DisplayShape.aspectOf(3, codes, values) == 4f / 3f, "4:3 code read");
        check(DisplayShape.aspectOf(9, codes, values) == 0f, "an unnamed code is unknown");
        check(DisplayShape.aspectOf(Integer.MIN_VALUE, codes, values) == 0f, "a constant the firmware lacks matches nothing");
        check(DisplayShape.aspectOf(1, null, values) == 0f, "no constants: unknown");
    }

    /**
     * Coco review R2 of #285: frame 8's burst 2331-2336 is still being written when frame 8 is recorded (only
     * 2331+2332 on the card). Without waiting, the next press took 2336 as frame 9. The shutter now waits until
     * the card stops changing (BurstSettle), then the whole card joins the baseline.
     */
    private static void testBurstStillWritingNotNextFrame(File root) throws Exception {
        // BurstSettle timing (no card)
        DcimScanner.BurstSettle w = new DcimScanner.BurstSettle(0L, 2000L, 20000L);
        check(!w.update(5L, 0L), "first scan never settles");
        check(!w.update(6L, 1000L), "a new file restarts the wait");
        check(!w.update(6L, 2000L), "1 s unchanged is not enough");
        check(w.update(6L, 3000L) && !w.timedOut(3000L), "2 s unchanged settles");
        DcimScanner.BurstSettle w2 = new DcimScanner.BurstSettle(0L, 2000L, 20000L);
        boolean done = false;
        for (long t = 0L; t <= 20000L && !done; t += 1000L) done = w2.update(t, t);   // changes every scan
        check(done && w2.timedOut(20000L), "a card that keeps changing stops waiting at 20 s");
        check(DcimScanner.signature(DcimScanner.Snapshot.EMPTY.withAdded(100, 1))
                != DcimScanner.signature(DcimScanner.Snapshot.EMPTY.withAdded(100, 2)), "signature follows the newest file");

        File dcim = sub(root, "DCIM");
        File d100 = sub(dcim, "100MSDCF");
        for (int n = 2323; n <= 2330; n++) writeRaw(new File(d100, "DSC0" + n + ".ARW"), new byte[4096]);
        DcimScanner.Snapshot base = DcimScanner.takeSnapshot(dcim);

        // frame 8: burst, only 2331+2332 on the card when the frame is recorded
        writeRaw(new File(d100, "DSC02331.ARW"), new byte[4096]);
        writeRaw(new File(d100, "DSC02332.ARW"), new byte[4096]);
        List<DcimScanner.DcfNumber> added = DcimScanner.findNewPhotosAfter(dcim, base);
        DcimScanner.DcfNumber f8 = DcimScanner.pickShotFile(added, base.newest, false);
        check(f8 != null && f8.fileNo == 2332, "frame 8 = 2332");
        check(DcimScanner.countAbove(added, base.newest) == 2, "burst seen: the shutter waits for the card");
        base = base.withAdded(f8.dirNo, f8.fileNo);

        // the camera keeps writing; the settle watch scans once a second until nothing changes for 3 s
        String[] exts = {"ARW"};
        DcimScanner.BurstSettle watch = new DcimScanner.BurstSettle(0L, 3000L, 20000L);
        DcimScanner.Snapshot snap = null;
        long t = 0L;
        int next = 2333;
        boolean settled = false;
        while (!settled && t <= 20000L) {
            if (next <= 2336) writeRaw(new File(d100, "DSC0" + (next++) + ".ARW"), new byte[4096]);
            snap = DcimScanner.takeSnapshot(dcim);
            settled = watch.update(DcimScanner.settleSignature(dcim, snap, exts), t);
            t += 1000L;
        }
        check(settled && !watch.timedOut(t - 1000L), "the burst settles before the 20 s cap");
        // merge as finishBurstSettle does: the card plus every roll frame plus the old newest
        DcimScanner.Snapshot merged = snap.withAdded(f8.dirNo, f8.fileNo).withAdded(base.newest.dirNo, base.newest.fileNo);
        check(merged.contains(100, 2336), "the whole burst joined the baseline");

        // frame 9 after the wait, ReviewInfo missing: its own 2337, never 2336
        check(DcimScanner.pickShotFile(DcimScanner.findNewPhotosAfter(dcim, merged), merged.newest, false) == null,
                "nothing left over for frame 9 before its file arrives");
        writeRaw(new File(d100, "DSC02337.ARW"), new byte[4096]);
        DcimScanner.DcfNumber f9 = DcimScanner.pickShotFile(DcimScanner.findNewPhotosAfter(dcim, merged), merged.newest, false);
        check(f9 != null && f9.fileNo == 2337, "frame 9 = 2337 (840bfa3 alone took 2336)");

        // Coco review R2b: a slow card writes one photo per 2.5 s and each file grows while it is written.
        // Counting files alone ended the wait at about 2.3 s; with the newest file's size it waits to the end.
        File slow = sub(sub(root, "slow"), "DCIM");
        File s100 = sub(slow, "100MSDCF");
        for (int n = 2323; n <= 2332; n++) writeRaw(new File(s100, "DSC0" + n + ".ARW"), new byte[4096]);
        final long gapMs = 2500L;
        final int first = 2333;
        final int last = 2336;
        long lastDone = (last - first + 1) * gapMs;   // the last file stops growing here
        DcimScanner.BurstSettle sw = new DcimScanner.BurstSettle(0L, 3000L, 20000L);
        DcimScanner.BurstSettle oldRule = new DcimScanner.BurstSettle(0L, 2000L, 20000L);
        long oldSettledAt = -1L;
        long settledAt = -1L;
        DcimScanner.Snapshot ss = null;
        for (long now = 0L; now <= 20000L && settledAt < 0; now += 1000L) {
            for (int n = first; n <= last; n++) {
                long start = (n - first) * gapMs;
                if (start > now) break;
                int kb = (int) Math.min(now - start, gapMs) / 100 + 1;   // grows until the next file starts
                writeRaw(new File(s100, "DSC0" + n + ".ARW"), new byte[kb * 1024]);
            }
            ss = DcimScanner.takeSnapshot(slow);
            if (oldSettledAt < 0 && oldRule.update(DcimScanner.signature(ss), now)) oldSettledAt = now;
            if (sw.update(DcimScanner.settleSignature(slow, ss, exts), now)) settledAt = now;
        }
        check(oldSettledAt >= 0 && oldSettledAt < lastDone, "count-only rule ends early on a slow card (the R2b bug)");
        check(settledAt >= lastDone && !sw.timedOut(settledAt), "with the file size the wait lasts until the last file is done");
        check(ss != null && ss.contains(100, last), "the slow burst's last file is in the merged card");
        check(sw.maxGapMs() < 3000L, "max gap stays under the stable time (" + sw.maxGapMs() + " ms)");
    }

    private static void testAppLoggerAtomicAndRecovery(File dir) throws Exception {
        AppLogger log = new AppLogger(dir);
        log.info("launch test");
        log.info("shot 1 ok");
        log.flushAtomic();
        File f = new File(dir, "MFILM.LOG");
        check(f.exists() && f.length() > 0, "MFILM.LOG written atomically");
        check(!new File(dir, "MFILM.TMP").exists(), "no MFILM.TMP leftover");

        // Crash recovery test: move MFILM.LOG -> MFILM.BAK, leave target missing, verify new AppLogger recovers it
        File bak = new File(dir, "MFILM.BAK");
        check(f.renameTo(bak), "simulated missing MFILM.LOG with valid MFILM.BAK");
        AppLogger recovered = new AppLogger(dir);
        recovered.info("after crash");
        recovered.flushAtomic();
        String text = new String(AtomicCardIo.readFile(f), "UTF-8");
        check(text.contains("shot 1 ok") && text.contains("after crash"),
                "AppLogger recovered MFILM.LOG from .BAK and appended new checkpoint");
        check(!bak.exists(), "MFILM.BAK cleaned after recovery");
    }

    private static void testAllGeneratedFiles83(File dir) throws Exception {
        RollStore store = new RollStore(dir);
        RollStore.State st = store.loadAndRecover();
        store.startNewRoll(st, "portra400", 12, "2026-12-11 10:00:00");
        store.recordFrame(st, "DSC05542.ARW", 100, 5542, "f/4.0", false, "2026-12-11 10:01:00");
        AppLogger log = new AppLogger(dir);
        log.info("ok");
        log.flushAtomic();
        String[] files = dir.list();
        check(files != null && files.length >= 3, "files exist in MFILM");
        for (int i = 0; i < files.length; i++) {
            check(AtomicCardIo.isValid83Name(files[i]), "file in MFILM is strict 8.3: " + files[i]);
        }
    }

    // ------------------------------------------------------------------ 0.3.1

    private static void testExposureModel() {
        final int M = ExposureModel.MODE_M, A = ExposureModel.MODE_A, S = ExposureModel.MODE_S, P = ExposureModel.MODE_P;
        final int SS = ExposureModel.SLOT_SS, F = ExposureModel.SLOT_F, ISO = ExposureModel.SLOT_ISO, EV = ExposureModel.SLOT_EV;
        check(ExposureModel.nextMode(M) == A && ExposureModel.nextMode(A) == S
                && ExposureModel.nextMode(S) == P && ExposureModel.nextMode(P) == M, "MOVIE cycles M>A>S>P>M");
        check(ExposureModel.nextMode(ExposureModel.MODE_UNKNOWN) == M, "unknown camera mode -> M first");
        check(ExposureModel.modeFromSceneMode("manual-exposure") == M
                && ExposureModel.modeFromSceneMode("aperture-priority") == A
                && ExposureModel.modeFromSceneMode("shutter-speed") == S
                && ExposureModel.modeFromSceneMode("program-auto") == P, "verified A5000 scene-mode strings map to PASM");
        check(ExposureModel.modeFromSceneMode("portrait") == ExposureModel.MODE_UNKNOWN, "scene modes are not PASM");
        check("-".equals(ExposureModel.letter(ExposureModel.MODE_UNKNOWN)) && "S".equals(ExposureModel.letter(S)), "badge letters");
        check(ExposureModel.modeFromLetter("A") == A && ExposureModel.modeFromLetter("x") == ExposureModel.MODE_UNKNOWN, "STATE letter parse");
        check("MODE: M · MANUAL".equals(ExposureModel.modeToast(M)), "mode toast text");

        // Slot availability per spec: M=SS,F,ISO  A=F,ISO,EV  S=SS,ISO,EV  P=ISO,EV
        check(ExposureModel.slotAvailable(M, SS, true) && ExposureModel.slotAvailable(M, F, true)
                && ExposureModel.slotAvailable(M, ISO, true) && !ExposureModel.slotAvailable(M, EV, true), "M slots");
        check(!ExposureModel.slotAvailable(A, SS, true) && ExposureModel.slotAvailable(A, EV, true), "A slots");
        check(!ExposureModel.slotAvailable(S, F, true) && ExposureModel.slotAvailable(S, SS, true), "S slots");
        check(!ExposureModel.slotAvailable(P, SS, true) && !ExposureModel.slotAvailable(P, F, true), "P slots");
        check(!ExposureModel.slotAvailable(M, F, false), "manual lens (aperture=0) dims F");

        check(ExposureModel.moveSlot(M, SS, 1, true) == F && ExposureModel.moveSlot(M, ISO, 1, true) == SS, "M right wraps");
        check(ExposureModel.moveSlot(M, SS, -1, true) == ISO, "M left wraps");
        check(ExposureModel.moveSlot(M, SS, 1, false) == ISO, "M skips F on manual lens");
        check(ExposureModel.moveSlot(P, ISO, 1, true) == EV && ExposureModel.moveSlot(P, EV, 1, true) == ISO, "P ISO<>EV");
        check(ExposureModel.defaultSlot(A, false) == EV && ExposureModel.defaultSlot(A, true) == F, "A default slot");
        check(ExposureModel.sanitizeSlot(S, F, true) == SS, "sanitize invalid slot");
        check(ExposureModel.downToggle(M, SS, true) == F && ExposureModel.downToggle(M, F, true) == SS, "DOWN SS<>F in M");
        check(ExposureModel.downToggle(M, SS, false) == SS, "DOWN stays on SS on manual lens");
        check(ExposureModel.downToggle(A, F, true) == EV && ExposureModel.downToggle(P, ISO, true) == EV, "DOWN -> EV in A/S/P");

        int[] isoList = ExposureModel.parseIntList("0,100,125,160,200, x ,16000");
        check(isoList != null && isoList.length == 6 && isoList[5] == 16000, "iso list parse skips junk");
        check(ExposureModel.stepIso(isoList, 0, 1) == 100 && ExposureModel.stepIso(isoList, 100, -1) == 0, "ISO steps incl. AUTO");
        check(ExposureModel.stepIso(isoList, 16000, 1) == 16000 && ExposureModel.stepIso(isoList, 0, -1) == 0, "ISO clamps");
        check(ExposureModel.stepIso(isoList, 190, 1) == 200, "unknown ISO snaps to nearest");
        check(ExposureModel.stepIso(null, 400, 1) == 500, "default ISO list");
        check(ExposureModel.clampEv(12, -9, 9) == 9 && ExposureModel.clampEv(-12, -9, 9) == -9, "EV clamp -9..9");

        check("ISO AUTO".equals(ExposureModel.formatIso(0)) && "ISO 400".equals(ExposureModel.formatIso(400))
                && "ISO --".equals(ExposureModel.formatIso(-1)), "ISO format");
        check("±0.0".equals(ExposureModel.formatEv(0)) && "+1.3".equals(ExposureModel.formatEv(4))
                && "-0.7".equals(ExposureModel.formatEv(-2)) && "+3.0".equals(ExposureModel.formatEv(9)), "EV format");
        check("1/250".equals(ExposureModel.formatShutter(1, 250)) && "1\"".equals(ExposureModel.formatShutter(1, 1))
                && "1.3\"".equals(ExposureModel.formatShutter(13, 10)) && "30\"".equals(ExposureModel.formatShutter(30, 1))
                && "--".equals(ExposureModel.formatShutter(0, 0)), "shutter format");
        check("f/--".equals(ExposureModel.formatAperture(0)) && "f/2.8".equals(ExposureModel.formatAperture(280))
                && "f/11".equals(ExposureModel.formatAperture(1100)), "aperture format");
    }

    private static void testCameraTimeOffset() {
        CameraTime.resetForTests();
        check(CameraTime.fromFields(2026, 12, 12, 9, 5, 7).equals("2026-12-12 09:05:07"), "rec* fields formatted");
        check(CameraTime.fromFields(2026, 13, 1, 0, 0, 0) == null && CameraTime.fromFields(1970, 1, 1, 0, 0, 0) == null,
                "out-of-range rec* rejected");
        check(CameraTime.isEpochGarbage("1970-01-01 00:00:12") && !CameraTime.isEpochGarbage("2014-01-01 00:00:00")
                && CameraTime.isEpochGarbage(null), "epoch garbage detection");

        long androidEpochNow = CameraTime.parseMs("1970-01-01 00:10:00");
        check(CameraTime.bestNow(androidEpochNow) == null, "no camera time + 1970 Android clock -> unknown (no fake date)");
        check(!CameraTime.cameraClockUnset(), "no clock warning before camera reports a time");

        CameraTime.learn("2026-12-12 09:00:00", androidEpochNow);
        check(CameraTime.hasCameraTime() && !CameraTime.cameraClockUnset(), "camera 2026 time learned, no warning");
        String later = CameraTime.bestNow(androidEpochNow + 90000L);
        check("2026-12-12 09:01:30".equals(later), "bestNow = Android + camera offset (got " + later + ")");

        CameraTime.learn("2014-01-01 00:00:05", androidEpochNow);
        check(CameraTime.cameraClockUnset(), "camera RTC reset to 2014 -> clock warning");
        CameraTime.resetForTests();

        long androidReal = CameraTime.parseMs("2026-12-12 10:00:00");
        check("2026-12-12 10:00:00".equals(CameraTime.bestNow(androidReal)), "plausible Android clock is used as-is");
    }

    private static void testCameraTimeExif(File dir) throws Exception {
        byte[] tiffLe = buildTiff(true, "2026:12:12 08:00:00", "2026:12:12 07:59:58");
        check("2026-12-12 07:59:58".equals(CameraTime.parseExifDateTime(tiffLe, tiffLe.length)),
                "ARW/TIFF II: DateTimeOriginal preferred");
        byte[] tiffBe = buildTiff(false, "2026:12:12 08:00:00", null);
        check("2026-12-12 08:00:00".equals(CameraTime.parseExifDateTime(tiffBe, tiffBe.length)),
                "TIFF MM: falls back to IFD0 DateTime");

        byte[] jpeg = wrapJpegApp1(buildTiff(true, "2026:12:12 08:00:00", "2026:12:11 23:15:42"));
        File jpgFile = new File(dir, "DSC05600.JPG");
        writeRaw(jpgFile, jpeg);
        long lenBefore = jpgFile.length();
        long modBefore = jpgFile.lastModified();
        check("2026-12-11 23:15:42".equals(CameraTime.readExifDateTime(jpgFile)), "JPEG APP1 Exif DateTimeOriginal");
        check(jpgFile.length() == lenBefore && jpgFile.lastModified() == modBefore, "EXIF read is read-only");

        byte[] junk = ("garbage....2014:01:01 00:01:05....").getBytes("US-ASCII");
        check("2014-01-01 00:01:05".equals(CameraTime.parseExifDateTime(junk, junk.length)), "byte-scan fallback");
        byte[] none = new byte[512];
        check(CameraTime.parseExifDateTime(none, none.length) == null, "no date -> null");
        check(CameraTime.readExifDateTime(new File(dir, "MISSING.JPG")) == null, "missing file -> null");
    }

    private static void testRollStore031State(File dir) throws Exception {
        RollStore store = new RollStore(dir);
        RollStore.State st = store.loadAndRecover();
        check(st.shootMode == ExposureModel.MODE_UNKNOWN && st.iso == -1 && st.ev == RollStore.EV_UNKNOWN,
                "fresh STATE has no exposure memory");

        // 0.3.0 bug: Android clock 1970 written as loaded=. First real camera frame time replaces it.
        store.startNewRoll(st, "portra400", 36, "1970-01-01 00:00:41");
        store.recordFrame(st, "DSC05701.ARW", 100, 5701, "f/2.8", false, "2026-12-12 09:10:00");
        check("2026-12-12 09:10:00".equals(st.activeRoll.loaded), "loaded= backfilled from first camera frame");
        store.recordFrame(st, "DSC05702.ARW", 100, 5702, null, false, "2026-12-12 09:12:00");
        check("2026-12-12 09:10:00".equals(st.activeRoll.loaded), "loaded= not overwritten by later frames");
        String text = new String(AtomicCardIo.readFile(new File(dir, "ROLL_001.TXT")), "UTF-8");
        check(text.contains("2026-12-12 09:10:00") && !text.contains("1970-"), "ROLL_001.TXT has no 1970 date");
        check(text.contains("mfilm-sony 0.3.1"), "roll header tagged 0.3.1");

        st.shootMode = ExposureModel.MODE_S;
        st.iso = 0;
        st.ev = -4;
        store.markShotPending(st, 100, 5702);
        RollStore.State re = store.loadAndRecover();
        check(re.shootMode == ExposureModel.MODE_S && re.iso == 0 && re.ev == -4, "mode/iso/ev persisted (ISO AUTO=0)");
        check(re.interruptedSaving && re.pendingAfterDir == 100 && re.pendingAfterFile == 5702, "pending shot + baseline persisted");
        String state = new String(AtomicCardIo.readFile(new File(dir, RollStore.STATE_FILE)), "UTF-8");
        check(state.contains("version=0.3.1") && state.contains("shootMode=S"), "STATE.TXT keys");

        store.clearShotPending(re);
        RollStore.State re2 = store.loadAndRecover();
        check(!re2.interruptedSaving && re2.pendingAfterDir == -1, "clearShotPending persisted");

        store.markShotPending(re2, 100, 5702);
        store.recordFrame(re2, "DSC05703.ARW", 100, 5703, null, false, "2026-12-12 09:13:00");
        RollStore.State re3 = store.loadAndRecover();
        check(!re3.interruptedSaving && re3.activeRoll.shotCount() == 3, "recorded frame clears pending shot");
        check("2026-12-12 09:10:00".equals(re3.activeRoll.loaded), "backfilled loaded= survives reload");
    }

    private static void testFavoritesAndFilmIso(File dir) throws Exception {
        check("FAVORITES".equals(FilmCatalog.GROUP_NAMES[0]) && FilmCatalog.GROUP_NAMES.length == 5,
                "the first shelf is FAVORITES, then the four groups");
        RollStore store = new RollStore(dir);
        RollStore.State st = store.loadAndRecover();
        check(st.favorites.isEmpty(), "no favourites on a fresh card");
        String[] keys = {"portra400", "hp5", "velvia50", "gold200", "trix400"};
        for (int i = 0; i < keys.length; i++) {
            check(Favorites.toggle(st.favorites, keys[i]) == Favorites.ADDED, "star " + keys[i]);
        }
        check(Favorites.toggle(st.favorites, "ektar100") == Favorites.FULL && st.favorites.size() == 5,
                "a sixth star is refused");
        check(Favorites.toggle(st.favorites, "nosuchfilm") == Favorites.FULL, "an unknown film is refused");
        check(Favorites.toggle(st.favorites, "hp5") == Favorites.REMOVED && st.favorites.size() == 4, "unstar hp5");
        check(Favorites.toggle(st.favorites, "ektar100") == Favorites.ADDED, "room again after unstarring");
        store.saveState(st);
        String state = new String(AtomicCardIo.readFile(new File(dir, RollStore.STATE_FILE)), "UTF-8");
        check(state.contains("fav=portra400,velvia50,gold200,trix400,ektar100\n"), "fav= line in STATE.TXT, in order");
        RollStore.State re = store.loadAndRecover();
        check(re.favorites.equals(st.favorites), "favourites survive a reload");
        List<FilmCatalog.Film> films = Favorites.films(re.favorites);
        check(films.size() == 5 && "portra400".equals(films.get(0).key) && "ektar100".equals(films.get(4).key),
                "films() keeps the starred order");
        check(Favorites.parse("hp5, hp5,bogus,,portra400,gold200,trix400,ektar100,velvia50,tmax100").size() == 5,
                "parse drops repeats and unknown keys and stops at five");
        check(Favorites.parse(null).isEmpty() && Favorites.parse("").isEmpty(), "parse of nothing");
        re.favorites.clear();
        store.saveState(re);
        check(store.loadAndRecover().favorites.isEmpty(), "no fav= line once every star is gone");

        int[] a5000 = ExposureModel.DEFAULT_ISO_VALUES;
        check(ExposureModel.nearestIso(a5000, 400) == 400, "film 400 -> ISO 400");
        check(ExposureModel.nearestIso(a5000, 25) == 100 && ExposureModel.nearestIso(a5000, 64) == 100,
                "slow films get the lowest real ISO, never AUTO");
        check(ExposureModel.nearestIso(a5000, 80) == 100 && ExposureModel.nearestIso(a5000, 125) == 125
                && ExposureModel.nearestIso(a5000, 160) == 160, "80/125/160");
        check(ExposureModel.nearestIso(a5000, 3200) == 3200 && ExposureModel.nearestIso(a5000, 1600) == 1600, "fast films");
        check(ExposureModel.nearestIso(new int[] {0, 200, 400, 800}, 100) == 200
                && ExposureModel.nearestIso(new int[] {0, 200, 400, 800}, 560) == 400, "nearest in stops");
        check(ExposureModel.nearestIso(new int[] {0}, 400) == -1, "nothing but AUTO: no ISO to set");
        check(ExposureModel.nearestIso(null, 400) == 400, "no list from the camera: the A5000's");
    }

    private static void testInterruptedShotStability(File root) throws Exception {
        File mfilm = sub(root, "MFILM");
        File dcim = sub(root, "DCIM");
        final File d100 = sub(dcim, "100MSDCF");
        RollStore store = new RollStore(mfilm);
        RollStore.State st = store.loadAndRecover();
        store.startNewRoll(st, "hp5", 24, "2026-12-12 11:00:00");
        writeRaw(new File(d100, "DSC05800.ARW"), new byte[256]);
        DcimScanner.Snapshot pre = DcimScanner.takeSnapshot(dcim);
        String[] exts = {"ARW", "JPG"};

        // Camera wrote the JPG first; ARW still being written. A one-shot probe would wrongly say JPEG-only.
        writeRaw(new File(d100, "DSC05801.JPG"), new byte[512]);
        long[] keys = DcimScanner.recordedKeys(st.activeRoll);
        DcimScanner.InterruptedShotResult quick = DcimScanner.checkInterruptedShot(
                dcim, keys, true, pre, -1, -1, exts, 0L, 0L);
        check(quick.action == DcimScanner.InterruptedShotResult.ACTION_RECORD_FRAME && quick.jpegOnly,
                "control: stableMs=0 sees only the JPG");

        Thread writer = new Thread(new Runnable() {
            public void run() {
                try {
                    Thread.sleep(80);
                    for (int i = 1; i <= 4; i++) {
                        writeRaw(new File(d100, "DSC05801.ARW"), new byte[1024 * i]);
                        Thread.sleep(40);
                    }
                } catch (Exception ignored) {
                }
            }
        });
        writer.start();
        long t0 = System.currentTimeMillis();
        DcimScanner.InterruptedShotResult stable = DcimScanner.checkInterruptedShot(
                dcim, keys, true, pre, -1, -1, exts, 150L, 3000L);
        long took = System.currentTimeMillis() - t0;
        writer.join();
        check(stable.action == DcimScanner.InterruptedShotResult.ACTION_RECORD_FRAME
                && "DSC05801.ARW".equals(stable.filename) && !stable.jpegOnly,
                "N2: waits for ARW to finish -> records DSC05801.ARW (took " + took + " ms)");
        check(took >= 230L && took < 3000L, "N2: waited for growth to stop, bounded by maxWait (took " + took + " ms)");

        // N3: worker gets a key copy; already-recorded frames are excluded without touching RollLog.
        store.recordFrame(st, "DSC05801.ARW", 100, 5801, null, false, "2026-12-12 11:01:00");
        long[] keys2 = DcimScanner.recordedKeys(st.activeRoll);
        check(keys2.length == 1 && keys2[0] == DcimScanner.DcfNumber.pack(100, 5801), "recordedKeys copy");
        DcimScanner.InterruptedShotResult none = DcimScanner.checkInterruptedShot(
                dcim, keys2, true, pre, -1, -1, exts, 0L, 0L);
        check(none.action == DcimScanner.InterruptedShotResult.ACTION_WARN_MISSING, "recorded frame is not re-recorded");
        DcimScanner.InterruptedShotResult unusable = DcimScanner.checkInterruptedShot(
                dcim, keys2, false, pre, -1, -1, exts, 0L, 0L);
        check(unusable.action == DcimScanner.InterruptedShotResult.ACTION_WARN_MISSING, "rewound/full roll never records");

        // N6: battery pull on the FIRST frame of a roll. No in-memory baseline and no last frame;
        // the pre-shot newest file persisted by markShotPending is the anchor after relaunch.
        RollStore store2 = new RollStore(sub(root, "MFILM2"));
        RollStore.State s2 = store2.loadAndRecover();
        store2.startNewRoll(s2, "gold200", 12, "2026-12-12 11:10:00");
        DcimScanner.Snapshot pre2 = DcimScanner.takeSnapshot(dcim);
        store2.markShotPending(s2, pre2.newest.dirNo, pre2.newest.fileNo);
        writeRaw(new File(d100, "DSC05802.ARW"), new byte[2048]);
        writeRaw(new File(d100, "DSC05802.JPG"), new byte[1024]);
        RollStore.State cold = store2.loadAndRecover();
        check(cold.interruptedSaving && cold.activeRoll.shotCount() == 0, "cold relaunch: pending, empty roll");
        DcimScanner.InterruptedShotResult rc = DcimScanner.checkInterruptedShot(
                dcim, DcimScanner.recordedKeys(cold.activeRoll), true, null,
                cold.pendingAfterDir, cold.pendingAfterFile, exts, 50L, 1000L);
        check(rc.action == DcimScanner.InterruptedShotResult.ACTION_RECORD_FRAME && "DSC05802.ARW".equals(rc.filename),
                "N6: first-frame interrupted shot recovered after battery pull");
    }

    private static void testFindDirForFileNo(File root) throws Exception {
        File dcim = sub(root, "DCIM");
        File d100 = sub(dcim, "100MSDCF");
        File d101 = sub(dcim, "101MSDCF");
        writeRaw(new File(d100, "DSC00007.ARW"), new byte[64]);
        DcimScanner.Snapshot base = DcimScanner.takeSnapshot(dcim);
        writeRaw(new File(d101, "DSC00007.ARW"), new byte[64]);
        check(DcimScanner.findDirForFileNo(dcim, 7, base) == 101, "new 101/0007 found, old 100/0007 ignored");
        check(DcimScanner.findDirForFileNo(dcim, 8, base) == -1, "absent fileNo -> -1");
        writeRaw(new File(d101, "_DSC0009.JPG"), new byte[64]);
        check(DcimScanner.findDirForFileNo(dcim, 9, null) == 101, "Adobe RGB _DSC name resolved");
    }

    /** Minimal TIFF: IFD0 {DateTime, ExifIFD ptr}, ExifIFD {DateTimeOriginal}. orig may be null. */
    private static byte[] buildTiff(boolean le, String dateTime, String orig) {
        byte[] b = new byte[96];
        b[0] = b[1] = (byte) (le ? 'I' : 'M');
        put16(b, 2, 42, le);
        put32(b, 4, 8, le);
        put16(b, 8, 2, le);
        // IFD0 entry 0: 0x0132 ASCII count 20 -> offset 56
        put16(b, 10, 0x0132, le); put16(b, 12, 2, le); put32(b, 14, 20, le); put32(b, 18, 56, le);
        // IFD0 entry 1: 0x8769 LONG count 1 -> ExifIFD at 38
        put16(b, 22, 0x8769, le); put16(b, 24, 4, le); put32(b, 26, 1, le); put32(b, 30, orig != null ? 38 : 0, le);
        put32(b, 34, 0, le);
        put16(b, 38, 1, le);
        put16(b, 40, 0x9003, le); put16(b, 42, 2, le); put32(b, 44, 20, le); put32(b, 48, 76, le);
        put32(b, 52, 0, le);
        putAscii(b, 56, dateTime);
        if (orig != null) putAscii(b, 76, orig);
        return b;
    }

    private static byte[] wrapJpegApp1(byte[] tiff) {
        int segLen = 2 + 6 + tiff.length;
        byte[] out = new byte[4 + 2 + segLen + 2];
        out[0] = (byte) 0xFF; out[1] = (byte) 0xD8;
        out[2] = (byte) 0xFF; out[3] = (byte) 0xE1;
        out[4] = (byte) (segLen >> 8); out[5] = (byte) segLen;
        out[6] = 'E'; out[7] = 'x'; out[8] = 'i'; out[9] = 'f'; out[10] = 0; out[11] = 0;
        System.arraycopy(tiff, 0, out, 12, tiff.length);
        out[out.length - 2] = (byte) 0xFF; out[out.length - 1] = (byte) 0xD9;
        return out;
    }

    private static void put16(byte[] b, int p, int v, boolean le) {
        if (le) { b[p] = (byte) v; b[p + 1] = (byte) (v >> 8); }
        else { b[p] = (byte) (v >> 8); b[p + 1] = (byte) v; }
    }

    private static void put32(byte[] b, int p, int v, boolean le) {
        if (le) { b[p] = (byte) v; b[p + 1] = (byte) (v >> 8); b[p + 2] = (byte) (v >> 16); b[p + 3] = (byte) (v >> 24); }
        else { b[p] = (byte) (v >> 24); b[p + 1] = (byte) (v >> 16); b[p + 2] = (byte) (v >> 8); b[p + 3] = (byte) v; }
    }

    private static void putAscii(byte[] b, int p, String s) {
        for (int i = 0; i < s.length(); i++) b[p + i] = (byte) s.charAt(i);
        b[p + s.length()] = 0;
    }

    /** Generates simulated Sony SD cards for Darkrooms rolls.py verification (RAW+JPG and JPEG-only). */
    private static void generateDarkroomsFixtures(File sdRoot) throws Exception {
        deleteRec(sdRoot);
        File dcim100 = new File(new File(sdRoot, "DCIM"), "100MSDCF");
        File mfilm = new File(sdRoot, "MFILM");
        dcim100.mkdirs();
        mfilm.mkdirs();

        RollStore store = new RollStore(mfilm);
        RollStore.State st = store.loadAndRecover();

        // Roll 1: Portra 400, 3 frames (including Adobe RGB _DSC prefix and 2014 clock reset), rewound
        store.startNewRoll(st, "portra400", 36, "2026-12-11 22:00:00");
        writeRaw(new File(dcim100, "DSC05542.ARW"), new byte[128]);
        writeRaw(new File(dcim100, "DSC05542.JPG"), new byte[64]);
        store.recordFrame(st, "DSC05542.ARW", 100, 5542, "f/4.0", false, "2026-12-11 22:01:00");

        writeRaw(new File(dcim100, "DSC05543.ARW"), new byte[128]);
        writeRaw(new File(dcim100, "DSC05543.JPG"), new byte[64]);
        store.recordFrame(st, "DSC05543.ARW", 100, 5543, "f/5.6", false, "2026-12-11 22:01:30");

        writeRaw(new File(dcim100, "_DSC5544.ARW"), new byte[128]);
        store.recordFrame(st, "_DSC5544.ARW", 100, 5544, null, false, "2014-01-01 00:01:05");
        store.rewindRoll(st, "2026-12-11 22:05:00");

        // Roll 2: Ilford HP5, 2 frames, still open (not rewound)
        store.startNewRoll(st, "hp5", 24, "2026-12-11 22:10:00");
        writeRaw(new File(dcim100, "DSC05545.ARW"), new byte[128]);
        store.recordFrame(st, "DSC05545.ARW", 100, 5545, "f/2.8", false, "2026-12-11 22:11:00");
        writeRaw(new File(dcim100, "DSC05546.ARW"), new byte[128]);
        store.recordFrame(st, "DSC05546.ARW", 100, 5546, null, false, "2026-12-11 22:12:00");

        // Separate JPEG-only fixture to confirm Darkrooms behavior documented in guide (R10/R12/R13)
        File jpgRoot = new File(sdRoot.getParentFile(), sdRoot.getName() + "-jpgonly");
        deleteRec(jpgRoot);
        File jpgDcim = new File(new File(jpgRoot, "DCIM"), "100MSDCF");
        File jpgMfilm = new File(jpgRoot, "MFILM");
        jpgDcim.mkdirs();
        jpgMfilm.mkdirs();
        RollStore jpgStore = new RollStore(jpgMfilm);
        RollStore.State jpgSt = jpgStore.loadAndRecover();
        jpgStore.startNewRoll(jpgSt, "gold200", 12, "2026-12-11 22:20:00");
        writeRaw(new File(jpgDcim, "DSC06001.JPG"), new byte[64]);
        jpgStore.recordFrame(jpgSt, "DSC06001.JPG", 100, 6001, "f/4.0", true, "2026-12-11 22:21:00");
        jpgStore.rewindRoll(jpgSt, "2026-12-11 22:22:00");
    }

    private static File sub(File root, String name) {
        File d = new File(root, name);
        d.mkdirs();
        return d;
    }

    private static void writeRaw(File f, byte[] data) throws IOException {
        FileOutputStream o = new FileOutputStream(f, false);
        try {
            o.write(data);
        } finally {
            o.close();
        }
    }

    private static void deleteRec(File f) {
        if (f == null || !f.exists()) return;
        if (f.isDirectory()) {
            File[] cs = f.listFiles();
            if (cs != null) {
                for (int i = 0; i < cs.length; i++) deleteRec(cs[i]);
            }
        }
        f.delete();
    }

    private static void check(boolean cond, String msg) {
        if (!cond) throw new AssertionError(msg);
    }

    private static void testKeyMap() {
        final int M = ExposureModel.MODE_M, A = ExposureModel.MODE_A, S = ExposureModel.MODE_S, P = ExposureModel.MODE_P;
        final int SS = ExposureModel.SLOT_SS, F = ExposureModel.SLOT_F, ISO = ExposureModel.SLOT_ISO;
        final int EV = ExposureModel.SLOT_EV, NONE = ExposureModel.SLOT_NONE;
        // choice lists and constants stay in step
        check(KeyMap.DIAL_CHOICES.length == KeyMap.DIAL_OFF + 1, "dial choices count");
        check(KeyMap.BUTTON_CHOICES.length == KeyMap.BTN_ROLL + 1, "button choices count");
        // Selected value: the main wheel's slot, made valid for the mode
        check(KeyMap.dialSlot(KeyMap.DIAL_SELECTED, M, SS, true) == SS, "selected SS in M");
        check(KeyMap.dialSlot(KeyMap.DIAL_SELECTED, P, SS, true)
                == ExposureModel.sanitizeSlot(P, SS, true), "selected sanitised in P");
        // fixed values follow the mode
        check(KeyMap.dialSlot(KeyMap.DIAL_SS, M, ISO, true) == SS, "shutter dial in M");
        check(KeyMap.dialSlot(KeyMap.DIAL_SS, S, ISO, true) == SS, "shutter dial in S");
        check(KeyMap.dialSlot(KeyMap.DIAL_SS, A, ISO, true) == NONE, "shutter dial off in A");
        check(KeyMap.dialSlot(KeyMap.DIAL_SS, P, ISO, true) == NONE, "shutter dial off in P");
        check(KeyMap.dialSlot(KeyMap.DIAL_F, A, ISO, true) == F, "aperture dial in A");
        check(KeyMap.dialSlot(KeyMap.DIAL_F, M, ISO, true) == F, "aperture dial in M");
        check(KeyMap.dialSlot(KeyMap.DIAL_F, A, ISO, false) == NONE, "aperture dial off with a manual lens");
        check(KeyMap.dialSlot(KeyMap.DIAL_F, S, ISO, true) == NONE, "aperture dial off in S");
        check(KeyMap.dialSlot(KeyMap.DIAL_ISO, P, SS, true) == ISO, "ISO dial in P");
        check(KeyMap.dialSlot(KeyMap.DIAL_EV, A, SS, true) == EV, "EV dial in A");
        check(KeyMap.dialSlot(KeyMap.DIAL_EV, M, SS, true) == NONE, "EV dial off in M");
        check(KeyMap.dialSlot(KeyMap.DIAL_OFF, M, SS, true) == NONE, "dial off");
        check(KeyMap.fixedDialSlot(KeyMap.DIAL_SELECTED) == NONE && KeyMap.fixedDialSlot(KeyMap.DIAL_OFF) == NONE,
                "no fixed slot for selected/off");
        // buttons
        check(KeyMap.buttonSlot(KeyMap.BTN_SS) == SS && KeyMap.buttonSlot(KeyMap.BTN_F) == F
                && KeyMap.buttonSlot(KeyMap.BTN_ISO) == ISO && KeyMap.buttonSlot(KeyMap.BTN_EV) == EV, "button slots");
        int[] jobs = {KeyMap.BTN_OFF, KeyMap.BTN_NEXT, KeyMap.BTN_MODE, KeyMap.BTN_HUD, KeyMap.BTN_ROLL};
        for (int i = 0; i < jobs.length; i++) check(KeyMap.buttonSlot(jobs[i]) == NONE, "job button has no slot " + jobs[i]);
        // banner text
        check("EXP. COMP: NOT SET BY HAND IN M".equals(KeyMap.notInMode(EV, M, true)), "EV banner in M");
        check("APERTURE: SET ON THE LENS".equals(KeyMap.notInMode(F, A, false)), "manual lens banner");
        check("".equals(KeyMap.slotName(NONE)), "no name for none");
    }

    /**
     * #293: the a6500's 638 (the AF/MF/AEL button, both lever positions in the vc122 key test) does the AEL
     * row, like 532. The lever's 589, the lens's 530 and the mode dial's 572 do not. (SonyKeys.buttonRow, which
     * maps these to the Settings row, needs Android and is not run here.)
     */
    private static void testAelScanCodes() {
        check(KeyMap.SC_AEL == 532 && KeyMap.SC_AEL_AFMF == 638, "AEL scan codes");
        check(KeyMap.isAelKey(532), "532 is AEL");
        check(KeyMap.isAelKey(638), "638 is AEL (#293)");
        // the other custom buttons, the dials and the keys every body has stay what they were
        int[] others = {520, 622, 623, 659, 595, 528, 529, 634, 635, 525, 526, 232, 513, 514, 515, 516, 518, 655, 0};
        for (int i = 0; i < others.length; i++) check(!KeyMap.isAelKey(others[i]), "not AEL: " + others[i]);
        check(!KeyMap.isAelKey(589), "589 (AF/MF/AEL lever) does not do the AEL row");
        check(!KeyMap.isAelKey(530) && !KeyMap.isAelKey(572), "lens attach and mode dial are not AEL");
    }

    /**
     * #293 review B3/B6: the order of ShotWait.decide. A new photo on the card wins over a late camera error
     * or a "canceled" status; before that photo, an error beats the status, the status beats the times.
     */
    private static void testShotWaitOrder() {
        long t = ShotWait.SHUTTER_TIMEOUT_MS;
        long g = ShotWait.SHUTTER_GRACE_MS;
        // B3: the photo is on the card, then a late error / status 1 / status 2 comes: keep following it
        check(ShotWait.decide(true, false, -1, true, t + 100) == ShotWait.FOLLOW, "photo seen beats a late camera error");
        check(ShotWait.decide(false, true, 1, true, t + 100) == ShotWait.FOLLOW, "photo seen beats a late cancel");
        check(ShotWait.decide(true, true, 2, true, g + 1) == ShotWait.FOLLOW, "photo seen beats error and status, any time");
        check(ShotWait.ignoredLateFailure(true, false, -1, true), "the late error is logged as ignored");
        check(ShotWait.ignoredLateFailure(false, true, 1, true), "the late cancel is logged as ignored");
        check(!ShotWait.ignoredLateFailure(false, true, 0, true), "status 0 is nothing to log");
        check(!ShotWait.ignoredLateFailure(true, true, 1, false), "no photo seen: a real failure, not ignored");
        // no photo yet: error, then status, then the times
        check(ShotWait.decide(true, true, 0, false, 100) == ShotWait.FAIL_ERROR, "camera error before the status");
        check(ShotWait.decide(true, false, -1, false, g + 1) == ShotWait.FAIL_ERROR, "camera error before the timeout");
        check(ShotWait.decide(false, true, 1, false, 100) == ShotWait.FAIL_SHUTTER, "status 1: Shutter canceled");
        check(ShotWait.decide(false, true, 2, false, g + 1) == ShotWait.FAIL_SHUTTER, "status before the timeout");
        check(ShotWait.decide(false, true, 0, false, 100) == ShotWait.FOLLOW, "status 0: follow the file");
        check(ShotWait.decide(false, true, 0, false, g + 1) == ShotWait.FOLLOW, "status 0 late: still follow");
        // no event, no photo: the times
        check(ShotWait.decide(false, false, -1, false, 0) == ShotWait.WAIT, "wait at the press");
        check(ShotWait.decide(false, false, -1, false, t) == ShotWait.WAIT, "wait up to 3.5 s");
        check(ShotWait.decide(false, false, -1, false, t + 1) == ShotWait.LATE_SCAN, "look on the card after 3.5 s");
        check(ShotWait.decide(false, false, -1, false, g) == ShotWait.LATE_SCAN, "look on the card up to 8 s");
        check(ShotWait.decide(false, false, -1, false, g + 1) == ShotWait.FAIL_TIMEOUT, "Shutter timeout after 8 s");
    }

    /**
     * #293 review B4: the shot failed at 8 s ("Shutter timeout") and the camera wrote DSC00499 at 9 s. The next
     * press first adds it to the baseline, so it sees only its own DSC00500 and no "2 photos in one press".
     */
    private static void testLatePhotoAfterFailure(File root) throws Exception {
        File dcim = sub(root, "DCIM");
        File d100 = sub(dcim, "100MSDCF");
        for (int n = 493; n <= 498; n++) writeRaw(new File(d100, "DSC00" + n + ".ARW"), new byte[4096]);
        DcimScanner.Snapshot base = DcimScanner.takeSnapshot(dcim);
        // the failed press left the baseline as it was; DSC00499 lands after M-Film stopped waiting
        writeRaw(new File(d100, "DSC00499.ARW"), new byte[4096]);
        List<DcimScanner.DcfNumber> late = DcimScanner.findNewPhotosAfter(dcim, base);
        check(late.size() == 1 && late.get(0).fileNo == 499, "the late photo is new against the old baseline");
        DcimScanner.Snapshot fresh = ShotWait.absorbLatePhotos(base, late);
        check(fresh.newest != null && fresh.newest.fileNo == 499, "the baseline now ends at DSC00499");
        check(DcimScanner.findNewPhotosAfter(dcim, fresh).isEmpty(), "nothing new against the fresh baseline");
        // the next press writes DSC00500
        writeRaw(new File(d100, "DSC00500.ARW"), new byte[4096]);
        List<DcimScanner.DcfNumber> added = DcimScanner.findNewPhotosAfter(dcim, fresh);
        DcimScanner.DcfNumber f = DcimScanner.pickShotFile(added, fresh.newest, false);
        check(f != null && f.fileNo == 500, "the next press takes DSC00500");
        check(DcimScanner.countAbove(added, fresh.newest) == 1, "one press, one photo (no false drive-mode warning)");
        // without the fix the next press would see two
        check(DcimScanner.countAbove(DcimScanner.findNewPhotosAfter(dcim, base), base.newest) == 2, "old baseline: 2 photos");
        // null-safe: no baseline or nothing new leaves it as it was
        check(ShotWait.absorbLatePhotos(null, late) == null, "no baseline stays none");
        check(ShotWait.absorbLatePhotos(fresh, null) == fresh, "nothing new: same baseline");
    }

    /**
     * Replays issue #293 (ILCE-6500 MFILM.LOG roll 002): frame 7's press got no shutter event in 3.5 s
     * ("shot failed (3538 ms): Shutter timeout") but the camera wrote DSC00499. The next press then saw
     * 499 + 500, took 500 and warned "one press made 2 photos". 499 was never a frame.
     */
    private static void testLateShutterPhotoKept(File root) throws Exception {
        long t = ShotWait.SHUTTER_TIMEOUT_MS;
        long g = ShotWait.SHUTTER_GRACE_MS;
        check(t == 3500L && g > t && g < 15000L, "3.5 s, then the grace time, still under the 15 s file timeout");
        // the shutter event came: as before, no late scan, follow the file, never a shutter timeout
        check(!ShotWait.lateScan(true, false, g + 1), "event came: no late scan");
        check(ShotWait.followFile(true, false), "event came: follow the file");
        check(!ShotWait.shutterTimedOut(true, false, g + 1), "event came: no shutter timeout");
        // no event yet
        check(!ShotWait.lateScan(false, false, t), "no late scan before 3.5 s");
        check(ShotWait.lateScan(false, false, t + 1), "late scan after 3.5 s");
        check(!ShotWait.followFile(false, false), "no event, no photo: nothing to follow");
        check(!ShotWait.shutterTimedOut(false, false, t + 38), "3538 ms is no longer a failure (#293)");
        check(ShotWait.shutterTimedOut(false, false, g + 1), "no event and no photo by the grace time: Shutter timeout");
        // no event but the photo is on the card
        check(ShotWait.followFile(false, true), "photo on the card: follow it");
        check(!ShotWait.lateScan(false, true, t + 500), "photo seen: stop the late scan");
        check(!ShotWait.shutterTimedOut(false, true, g + 1), "photo seen: no shutter timeout, the 15 s file timeout rules");

        // the card side: frames 1-6 = DSC00493-498, then the late press writes DSC00499
        File dcim = sub(root, "DCIM");
        File d100 = sub(dcim, "100MSDCF");
        for (int n = 493; n <= 498; n++) writeRaw(new File(d100, "DSC00" + n + ".ARW"), new byte[4096]);
        DcimScanner.Snapshot base = DcimScanner.takeSnapshot(dcim);
        List<DcimScanner.DcfNumber> added = DcimScanner.findNewPhotosAfter(dcim, base);
        check(DcimScanner.pickShotFile(added, base.newest, false) == null, "at 3.5 s the photo may not be on the card yet");
        writeRaw(new File(d100, "DSC00499.ARW"), new byte[4096]);
        added = DcimScanner.findNewPhotosAfter(dcim, base);
        DcimScanner.DcfNumber f7 = DcimScanner.pickShotFile(added, base.newest, false);
        check(f7 != null && f7.dirNo == 100 && f7.fileNo == 499, "the late scan finds DSC00499 for frame 7");
        check(DcimScanner.countAbove(added, base.newest) == 1, "one press, one photo");
        base = base.withAdded(100, 499);
        // the next press: only DSC00500 is new, so no false "2 photos in one press"
        writeRaw(new File(d100, "DSC00500.ARW"), new byte[4096]);
        added = DcimScanner.findNewPhotosAfter(dcim, base);
        DcimScanner.DcfNumber f8 = DcimScanner.pickShotFile(added, base.newest, false);
        check(f8 != null && f8.fileNo == 500, "frame 8 = DSC00500");
        check(DcimScanner.countAbove(added, base.newest) == 1, "no false drive-mode warning (#293 had 2)");
    }

    /** Eight older photos DSC03356-3363 in 100MSDCF, as on the #11 card before frame 1 (DSC03364). */
    private static File cardWithOldPhotos(File card) throws IOException {
        sub(card, "MFILM");
        File d100 = sub(sub(card, "DCIM"), "100MSDCF");
        for (int n = 3356; n <= 3363; n++) {
            writeRaw(new File(d100, "DSC0" + n + ".ARW"), new byte[4096]);
            writeRaw(new File(d100, "DSC0" + n + ".JPG"), new byte[1024]);
        }
        return d100;
    }

    /**
     * Replays Sony #11 (ILCE-5100 fw 3.10, MFILM.LOG of 0.1.1 Beta): "Cannot create directory /mnt/sdcard/MFILM"
     * for the first minute, the baseline taken then was empty (after=-), and the first press in single drive
     * logged "one press made 9 photos": all 9 photos on the card. The next presses (after=100/3364) were fine.
     */
    private static void testCardNotReadyBaseline(File root) throws Exception {
        File card = sub(root, "sdcard");          // the bare mount point: nothing visible yet
        File dcim = new File(card, "DCIM");
        String[] exts = {"ARW", "JPG"};

        // the card is not there yet: never "no photos"
        DcimScanner.Snapshot early = DcimScanner.takeBaseline(dcim, false, 0L);
        check(!early.ready && early == DcimScanner.Snapshot.NOT_READY, "not mounted: NOT_READY");
        check(!DcimScanner.takeBaseline(dcim, true, 0L).ready,
                "Android says mounted but the mount point is bare (no MFILM, no DCIM): NOT_READY");
        check(!DcimScanner.takeBaseline(null, true, 0L).ready, "no DCIM path: NOT_READY");

        // the card shows up with its old photos; the press writes DSC03364
        File d100 = cardWithOldPhotos(card);
        check(DcimScanner.takeBaseline(dcim, false, 0L).ready,
                "photos that can be read prove the card readable whatever Android says");

        // Q3, before the photo is written: the old empty baseline took an OLD photo as the frame
        List<DcimScanner.DcfNumber> beforeWrite = DcimScanner.findNewPhotosAfter(dcim, DcimScanner.Snapshot.EMPTY);
        DcimScanner.DcfNumber wrong = DcimScanner.pickShotFile(beforeWrite, null, false);
        check(wrong != null && wrong.fileNo == 3363, "without the fix: the fallback picks old DSC03363 as the frame");
        DcimScanner.InterruptedShotResult oldInterrupted = DcimScanner.checkInterruptedShot(dcim, new long[0], true,
                DcimScanner.Snapshot.EMPTY, -1, -1, exts, 0L, 0L);
        check(oldInterrupted.action != DcimScanner.InterruptedShotResult.ACTION_RECORD_FRAME,
                "8 old photos against an empty baseline are ambiguous, not recorded");
        // with the fix an unknown photo list finds nothing new, so no old photo can be a frame
        check(DcimScanner.findNewPhotosAfter(dcim, early).isEmpty(), "NOT_READY baseline: nothing is new");
        check(DcimScanner.pickShotFile(DcimScanner.findNewPhotosAfter(dcim, early), early.newest, true) == null,
                "NOT_READY baseline: no frame, also at the 15 s timeout");
        DcimScanner.InterruptedShotResult ir = DcimScanner.checkInterruptedShot(dcim, new long[0], true,
                early, -1, -1, exts, 0L, 0L);
        check(ir.action == DcimScanner.InterruptedShotResult.ACTION_WARN_MISSING,
                "NOT_READY baseline after an interrupted shot: warn, never record an old photo");
        check(early.withAdded(100, 3364) == early && !early.withAdded(100, 3364).ready,
                "adding a frame never makes an unknown photo list known");
        check(!ShotWait.absorbLatePhotos(early, beforeWrite).ready, "late photos do not make it known either");

        writeRaw(new File(d100, "DSC03364.ARW"), new byte[4096]);
        writeRaw(new File(d100, "DSC03364.JPG"), new byte[1024]);
        // the bug as logged: the empty baseline counts all 9 photos as this press's
        List<DcimScanner.DcfNumber> vsEmpty = DcimScanner.findNewPhotosAfter(dcim, DcimScanner.Snapshot.EMPTY);
        check(DcimScanner.countAbove(vsEmpty, null) == 9, "without the fix: 9 PHOTOS IN ONE PRESS (as in the log)");
        check(DcimScanner.countAbove(DcimScanner.findNewPhotosAfter(dcim, early), early.newest) == 0,
                "NOT_READY baseline: no burst count at all");

        // the fix: the shutter waited for a baseline taken once the card was readable (after=100/3363)
        new File(d100, "DSC03364.ARW").delete();
        new File(d100, "DSC03364.JPG").delete();
        DcimScanner.Snapshot ready = DcimScanner.takeBaseline(dcim, true, 0L);
        check(ready.ready && ready.size() == 8 && ready.newest.fileNo == 3363, "ready baseline: 8 photos, newest 3363");
        writeRaw(new File(d100, "DSC03364.ARW"), new byte[4096]);
        writeRaw(new File(d100, "DSC03364.JPG"), new byte[1024]);
        List<DcimScanner.DcfNumber> added = DcimScanner.findNewPhotosAfter(dcim, ready);
        DcimScanner.DcfNumber f1 = DcimScanner.pickShotFile(added, ready.newest, false);
        check(f1 != null && f1.dirNo == 100 && f1.fileNo == 3364, "frame 1 = DSC03364");
        check(DcimScanner.countAbove(added, ready.newest) == 1, "one press, one photo: no drive-mode warning");
    }

    /** A new or formatted card has no photos: it must shoot (no PREPARING CARD loop) and still see a burst. */
    private static void testReallyEmptyCard(File root) throws Exception {
        // formatted on a PC: no DCIM yet, but M-Film has already written MFILM at launch
        File card = sub(root, "sdcard");
        sub(card, "MFILM");
        File dcim = new File(card, "DCIM");
        DcimScanner.Snapshot none = DcimScanner.takeBaseline(dcim, true, 0L);
        check(none.ready && none.size() == 0 && none.newest == null, "mounted card without DCIM: EMPTY, ready");
        check(!DcimScanner.takeBaseline(dcim, false, 0L).ready, "the same while Android says not mounted: NOT_READY");
        // formatted in the camera: DCIM/100MSDCF exist and are empty
        File d100 = sub(sub(card, "DCIM"), "100MSDCF");
        DcimScanner.Snapshot empty = DcimScanner.takeBaseline(dcim, true, 0L);
        check(empty.ready && empty.size() == 0, "empty DCIM: EMPTY, ready");
        check(DcimScanner.takeBaseline(new File(sub(root, "other"), "DCIM"), true, 0L).ready == false,
                "a bare card root is not taken for an empty card");
        // one press, one photo
        writeRaw(new File(d100, "DSC00001.ARW"), new byte[4096]);
        List<DcimScanner.DcfNumber> added = DcimScanner.findNewPhotosAfter(dcim, empty);
        DcimScanner.DcfNumber f1 = DcimScanner.pickShotFile(added, empty.newest, false);
        check(f1 != null && f1.fileNo == 1, "frame 1 = DSC00001 on an empty card");
        check(DcimScanner.countAbove(added, empty.newest) == 1, "empty card, one photo: no warning");
        // a real burst on an empty card is still seen
        writeRaw(new File(d100, "DSC00002.ARW"), new byte[4096]);
        writeRaw(new File(d100, "DSC00003.ARW"), new byte[4096]);
        added = DcimScanner.findNewPhotosAfter(dcim, empty);
        check(DcimScanner.countAbove(added, empty.newest) == 3, "empty card, burst of 3: warned");
        check(DcimScanner.pickShotFile(added, empty.newest, false).fileNo == 3, "the burst's highest file as before");
    }

    /** #285 after #11: the card was not ready, then a ready baseline; a real burst of 3 is still counted. */
    private static void testBurstAfterCardReady(File root) throws Exception {
        File card = sub(root, "sdcard");
        File dcim = new File(card, "DCIM");
        check(!DcimScanner.takeBaseline(dcim, false, 0L).ready, "not ready first");
        File d100 = cardWithOldPhotos(card);
        DcimScanner.Snapshot base = DcimScanner.takeBaseline(dcim, true, 0L);
        check(base.ready && base.newest.fileNo == 3363, "ready baseline once the card is readable");
        for (int n = 3364; n <= 3366; n++) writeRaw(new File(d100, "DSC0" + n + ".ARW"), new byte[4096]);
        List<DcimScanner.DcfNumber> added = DcimScanner.findNewPhotosAfter(dcim, base);
        check(DcimScanner.countAbove(added, base.newest) == 3, "drive mode continuous: 3 photos in one press");
        DcimScanner.DcfNumber f = DcimScanner.pickShotFile(added, base.newest, false);
        check(f != null && f.fileNo == 3366, "frame = the highest new file, as #285");
        // the burst settle merges the card; the next single press counts 1
        DcimScanner.Snapshot merged = DcimScanner.takeBaseline(dcim, true, 0L).withAdded(100, f.fileNo);
        writeRaw(new File(d100, "DSC03367.ARW"), new byte[4096]);
        added = DcimScanner.findNewPhotosAfter(dcim, merged);
        check(DcimScanner.countAbove(added, merged.newest) == 1, "after the burst settles: one press, one photo");
        check(DcimScanner.pickShotFile(added, merged.newest, false).fileNo == 3367, "next frame = DSC03367");
    }

    /** A DCIM whose named DCF folders cannot be listed (list() == null), as on a broken or foreign folder. */
    private static final class LockedDcim extends File {
        private final String[] locked;
        private final boolean dcimLocked;

        LockedDcim(File dcim, boolean dcimLocked, String... locked) {
            super(dcim.getPath());
            this.dcimLocked = dcimLocked;
            this.locked = locked;
        }

        public String[] list() {
            return dcimLocked ? null : super.list();
        }

        public File[] listFiles() {
            if (dcimLocked) return null;
            File[] real = super.listFiles();
            if (real == null) return null;
            for (int i = 0; i < real.length; i++) {
                for (int j = 0; j < locked.length; j++) {
                    if (real[i].getName().equals(locked[j])) real[i] = new LockedDir(real[i]);
                }
            }
            return real;
        }
    }

    private static final class LockedDir extends File {
        LockedDir(File f) {
            super(f.getPath());
        }

        public String[] list() {
            return null;
        }
    }

    /**
     * Coco review of Sony #11: the retry must not hold the shutter forever. (a) Android never says "mounted" on
     * a new card, (b) a foreign DCF folder (100CANON) cannot be listed: both shoot after CARD_WAIT_LENIENT_MS.
     * A bare mount point or a DCIM that cannot be listed still waits. A folder left out stays out of "new".
     */
    private static void testCardWaitCeiling(File root) throws Exception {
        long limit = DcimScanner.CARD_WAIT_LENIENT_MS;
        check(limit == 90000L, "ceiling 90 s");

        // (a) a new card with film loaded (MFILM written), Android state not mounted / mounted_ro
        File cardA = sub(root, "a");
        sub(cardA, "MFILM");
        File dcimA = new File(cardA, "DCIM");
        check(!DcimScanner.takeBaseline(dcimA, false, 0L).ready, "(a) strict: not mounted, no photos: waits");
        check(!DcimScanner.takeBaseline(dcimA, false, limit - 1).ready, "(a) still waits just before 90 s");
        DcimScanner.Snapshot a = DcimScanner.takeBaseline(dcimA, false, limit);
        check(a.ready && a.size() == 0, "(a) at 90 s: EMPTY, the first photo can be taken");
        File a100 = sub(sub(cardA, "DCIM"), "100MSDCF");
        check(DcimScanner.takeBaseline(dcimA, false, limit).ready, "(a) empty DCIM at 90 s: ready");
        writeRaw(new File(a100, "DSC00001.ARW"), new byte[4096]);
        List<DcimScanner.DcfNumber> addedA = DcimScanner.findNewPhotosAfter(dcimA, a);
        check(DcimScanner.countAbove(addedA, a.newest) == 1
                && DcimScanner.pickShotFile(addedA, a.newest, false).fileNo == 1, "(a) frame 1 = DSC00001");

        // (b) a shared card: 100MSDCF with 8 old photos and a 100CANON that cannot be listed
        File cardB = sub(root, "b");
        File b100 = cardWithOldPhotos(cardB);
        File canon = sub(new File(cardB, "DCIM"), "100CANON");
        writeRaw(new File(canon, "DSC05000.JPG"), new byte[1024]);   // numbered above the Sony photos
        File dcimB = new LockedDcim(new File(cardB, "DCIM"), false, "100CANON");
        check(!DcimScanner.takeBaseline(dcimB, true, 0L).ready, "(b) strict: a folder that cannot be listed: waits");
        check(!DcimScanner.takeBaseline(dcimB, true, limit - 1).ready, "(b) still waits just before 90 s");
        DcimScanner.Snapshot b = DcimScanner.takeBaseline(dcimB, true, limit);
        check(b.ready && b.size() == 8 && b.newest.fileNo == 3363, "(b) at 90 s: the 8 Sony photos, newest 3363");
        check(b.skippedDirs.length == 1 && "100CANON".equals(b.skippedDirs[0]), "(b) 100CANON named as left out");
        check(DcimScanner.takeSnapshot(dcimB).size() == 8, "(b) the card-now scan still reads the Sony folder");
        String[] bad = DcimScanner.unreadableDcfDirs(dcimB);
        check(bad.length == 1 && "100CANON".equals(bad[0]), "(b) unreadable folders for the log");
        writeRaw(new File(b100, "DSC03364.ARW"), new byte[4096]);
        writeRaw(new File(b100, "DSC03364.JPG"), new byte[1024]);
        List<DcimScanner.DcfNumber> addedB = DcimScanner.findNewPhotosAfter(dcimB, b);
        DcimScanner.DcfNumber fb = DcimScanner.pickShotFile(addedB, b.newest, false);
        check(DcimScanner.countAbove(addedB, b.newest) == 1 && fb != null && fb.fileNo == 3364,
                "(b) one press, one photo, frame DSC03364");
        // 100CANON can be listed later: its old DSC05000 is not this press's and never the frame
        File plainB = new File(cardB, "DCIM");
        check(DcimScanner.takeSnapshot(plainB).size() == 10, "(b) DSC05000 in 100CANON counts as a photo once readable");
        List<DcimScanner.DcfNumber> later = DcimScanner.findNewPhotosAfter(plainB, b);
        check(later.size() == 1 && later.get(0).fileNo == 3364, "(b) a folder left out never counts as new");
        DcimScanner.Snapshot afterShot = b.withAdded(100, 3364);
        check(afterShot.skippedDirs.length == 1, "(b) the left-out folder stays left out after a frame");
        check(DcimScanner.findNewPhotosAfter(plainB, afterShot).isEmpty(), "(b) nothing new after the frame");
        DcimScanner.Snapshot again = DcimScanner.takeBaseline(plainB, true, 0L);
        check(again.ready && again.size() == 10 && again.skippedDirs.length == 0,
                "(b) readable again: a strict baseline has all 10 photos");

        // still NOT_READY after 90 s: a bare mount point, and a DCIM that cannot be listed
        File bare = sub(root, "bare");
        File dcimBare = new File(bare, "DCIM");
        check(!DcimScanner.takeBaseline(dcimBare, true, limit).ready, "bare mount point at 90 s: waits");
        check(!DcimScanner.takeBaseline(dcimBare, false, Long.MAX_VALUE).ready, "bare mount point, lenient: waits");
        check(!DcimScanner.takeBaseline(new LockedDcim(plainB, true), true, Long.MAX_VALUE).ready,
                "DCIM that cannot be listed: waits even lenient");

        // the log line tells the cases apart
        check("card root has 0 entries, MFILM missing, DCIM missing".equals(DcimScanner.describeCard(dcimBare)),
                "describeCard bare: " + DcimScanner.describeCard(dcimBare));
        String lockedLine = DcimScanner.describeCard(dcimB);
        check(lockedLine.startsWith("card root has 2 entries, MFILM exists, DCIM exists (DCIM has 2 entries")
                && lockedLine.endsWith("DCF folders that cannot be listed: 100CANON"), "describeCard locked: " + lockedLine);
        String listFail = DcimScanner.describeCard(new LockedDcim(plainB, true));
        check(listFail.contains("DCIM exists (DCIM cannot be listed)")
                && listFail.endsWith("DCF folders that cannot be listed: none"), "describeCard DCIM list fails: " + listFail);
        check("no DCIM path".equals(DcimScanner.describeCard(null)), "describeCard null");
    }

    /** Sony #11, a5100: the app opened before the card was there; roll 001 was open on it. */
    private static void testCardStateLoadedLate(File root) throws Exception {
        File real = sub(root, "real");
        File mfilm = sub(real, "MFILM");
        RollStore before = new RollStore(mfilm);
        RollStore.State b = before.loadAndRecover();
        check(!b.provisional, "a readable card is no provisional state");
        before.startNewRoll(b, "portra400", 36, "2026-12-25 10:00:00");
        before.recordFrame(b, "DSC03356.ARW", 100, 3356, "f/4.0", false, "2026-12-25 10:01:00");
        Favorites.toggle(b.favorites, "hp5");
        b.setPref("hud", 3);
        b.setPref("flashFire", 0);
        before.saveState(b);
        byte[] state = AtomicCardIo.readFile(new File(mfilm, "STATE.TXT"));

        // launch: the mount point is bare
        File mount = new File(root, "sdcard");
        check(mount.mkdirs(), "mount point");
        File at = new File(mount, "MFILM");
        RollStore store = new RollStore(at);
        RollStore.State early = store.loadAndRecover(true);
        check(early.provisional && early.activeRoll == null, "bare mount point: provisional");
        check(store.loadAndRecover(false).provisional, "not mounted: provisional");
        boolean refused = false;
        try {
            store.saveState(early);
        } catch (IOException e) {
            refused = true;
        }
        check(refused && !at.exists(), "a provisional state is never written");
        refused = false;
        try {
            store.startNewRoll(early, "gold200", 36, null);
        } catch (IOException e) {
            refused = true;
        }
        check(refused && !at.exists() && early.activeRoll == null, "no roll is started from it");
        early.setPref("hud", 1);     // the user changed the viewfinder meanwhile

        // the card is there now
        check(mount.delete() && real.renameTo(mount), "card mounted");
        refused = false;
        try {
            store.saveState(early);
        } catch (IOException e) {
            refused = true;
        }
        check(refused && java.util.Arrays.equals(state, AtomicCardIo.readFile(new File(at, "STATE.TXT"))),
                "STATE.TXT still as it was");
        RollStore.State late = store.loadAndRecover(true);
        RollStore.carryOver(early, late);
        check(!late.provisional && late.activeRoll != null && late.activeRoll.rollNumber == 1
                && late.activeRoll.shotCount() == 1, "roll 001 is open again with its frame");
        check(late.favorites.size() == 1 && "hp5".equals(late.favorites.get(0)), "favorites are back");
        check(late.pref("hud", -1) == 1 && late.pref("flashFire", -1) == 0, "settings: the card's, and the change made meanwhile");
        store.saveState(late);
        refused = false;
        try {
            store.startNewRoll(late, "gold200", 36, null);
        } catch (IllegalStateException e) {
            refused = true;
        }
        check(refused, "no second open roll");

        // a new card: something on it, no MFILM yet
        File fresh = sub(root, "fresh");
        sub(fresh, "DCIM");
        check(!new RollStore(new File(fresh, "MFILM")).loadAndRecover(true).provisional, "new card: loaded, nothing on it");
        check(new RollStore(new File(fresh, "MFILM")).loadAndRecover(false).provisional, "the same while not mounted: waits");
    }

    private static void testBestBaseline(File root) throws Exception {
        long limit = DcimScanner.CARD_WAIT_LENIENT_MS;
        File card = sub(root, "card");
        File d100 = cardWithOldPhotos(card);
        File dcim = new File(card, "DCIM");
        DcimScanner.Snapshot ok = DcimScanner.bestBaseline(dcim, true, limit + 5000L);
        check(ok.ready && !ok.lenient && ok.size() == 8, "ready at last after 95 s: strict, not called lenient");
        check(!DcimScanner.bestBaseline(new LockedDcim(dcim, false, "100MSDCF"), true, 0L).ready, "before 90 s: waits");

        DcimScanner.Snapshot sony = DcimScanner.bestBaseline(new LockedDcim(dcim, false, "100MSDCF"), true, limit);
        check(sony.ready && sony.lenient && DcimScanner.leavesOutSonyDir(sony), "a Sony folder left out: look again");
        check(sony.withAdded(101, 1).lenient, "still lenient after a frame");
        sub(dcim, "100CANON");
        DcimScanner.Snapshot canon = DcimScanner.bestBaseline(new LockedDcim(dcim, false, "100CANON"), true, limit);
        check(canon.ready && canon.lenient && !DcimScanner.leavesOutSonyDir(canon), "another camera's folder: no need to");
        check(!DcimScanner.leavesOutSonyDir(null) && !DcimScanner.leavesOutSonyDir(ok), "nothing left out");
        check(d100.isDirectory(), "read-only");
    }

    private static void testLateCardKeepsLog(File root) throws Exception {
        File real = sub(root, "real");
        File dir = sub(real, "MFILM");
        AppLogger old = new AppLogger(dir);
        old.info("yesterday");
        old.flushAtomic();
        File mount = new File(root, "sdcard");
        AppLogger log = new AppLogger(new File(mount, "MFILM"));
        log.info("launch without a card");
        check(real.renameTo(mount), "card mounted");
        log.info("card readable");
        log.flushAtomic();
        log.flushAtomic();
        String text = new String(AtomicCardIo.readFile(new File(new File(mount, "MFILM"), "MFILM.LOG")), "UTF-8");
        int a = text.indexOf("yesterday"), b = text.indexOf("launch without"), c = text.indexOf("card readable");
        check(a >= 0 && a < b && b < c && text.indexOf("yesterday", a + 1) < 0, "old lines first, once: " + text);
    }

    private static void testReportedPicture() {
        float w = DisplayShape.BASE_W, wide = 16f / 9f, four = 4f / 3f;
        // a 3:2 picture at the top of a 4:3 LCD: 640 x 427 of 640 x 480
        float[] p = DisplayShape.reportedPicture(new int[] {0, 0, 640, 427}, four, 1.5f);
        check(p != null && p[0] == 0f && p[1] == 0f && p[2] == w && Math.abs(p[3] - 569.8f) < 0.5f, "top of a 4:3 LCD");
        float[] c = DisplayShape.reportedPicture(new int[] {0, 27, 640, 453}, four, 1.5f);
        check(c != null && Math.abs(c[1] - 36f) < 0.5f, "centred, if that is what the camera says");
        float[] s = DisplayShape.reportedPicture(new int[] {50, 0, 590, 480}, wide, 1.5f);
        float[] calc = DisplayShape.picture(wide, 1.5f);
        check(s != null && Math.abs(s[0] - calc[0]) < 1f && Math.abs(s[2] - calc[2]) < 1f, "3:2 on 16:9 as worked out");
        // not believed
        check(DisplayShape.reportedPicture(null, four, 1.5f) == null, "nothing reported");
        check(DisplayShape.reportedPicture(new int[] {0, 0, 0, 0}, four, 1.5f) == null, "empty");
        check(DisplayShape.reportedPicture(new int[] {0, 0, 640, 480}, four, 1.5f) == null, "the whole 4:3 display is not 3:2");
        check(DisplayShape.reportedPicture(new int[] {0, 0, 854, 480}, wide, 1.5f) == null, "off the framebuffer");
        // no report
        float[] q = DisplayShape.panelPicture(four, 1.5f);
        check(q[0] == 0f && q[1] == 0f && q[2] == w && Math.abs(q[3] - w / 1.5f) < 0.1f, "4:3 LCD: at the top");
        float[] r = DisplayShape.panelPicture(wide, 1.5f);
        check(r[0] == calc[0] && r[1] == calc[1] && r[2] == calc[2] && r[3] == calc[3], "16:9 LCD: unchanged");
    }
}
