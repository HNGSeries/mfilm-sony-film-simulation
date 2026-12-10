package app.mfilm.sony.shoot;

import android.os.SystemClock;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.Callable;
import java.util.zip.CRC32;

/**
 * I6: can a roll file (one line per photo) survive a battery pull? Three files get the same lines:
 * ROLLSYNC.TXT (append + fsync), ROLLREN.TXT (whole file to a .TMP, fsync, rename) and
 * ROLLPLN.TXT (append, no fsync, for comparison). STATE.TXT says what the app expects to find.
 * Round 1: lines written, then the pull. Round 2: the pull while lines are being written.
 * Round 3: the pull right after a photo and its line. The next launch checks the files by itself.
 * Everything lives in MFILM/ROLLTEST; the test never touches photos.
 * Names are 8.3 on purpose: 0.2.3 on the A5000 could not create ROLL_SYNC.TXT (FileNotFoundException)
 * in a folder that existed, so the card may take short names only (see nameTest()).
 */
final class RollTest {
    static final String DIR = "ROLLTEST";
    private static final String STATE = "STATE.TXT";
    private static final String STATE_TMP = "STATE.TMP";
    private static final String SYNC = "ROLLSYNC.TXT";
    private static final String RENAME = "ROLLREN.TXT";
    private static final String RENAME_TMP = "ROLLREN.TMP";
    private static final String PLAIN = "ROLLPLN.TXT";
    /** A name longer than 8.3, used only by nameTest() and deleted right after. */
    private static final String LONG_NAME = "MFILM_NAME_TEST.TXT";
    private static final String[] FILES = {SYNC, RENAME, PLAIN};

    private final Stages s;
    private final ShootActivity a;
    private final Report r;
    private final File dir;

    private FileOutputStream syncOut;
    private FileOutputStream plainOut;
    private StringBuilder renameText;
    private int seq;
    private int startSeq;
    private long offSync, offRename, offPlain;
    private int round;
    private long syncMin = Long.MAX_VALUE, syncMax, syncSum, renMin = Long.MAX_VALUE, renMax, renSum;
    private int written, renameFallbacks;

    RollTest(Stages s) {
        this.s = s;
        this.a = s.a;
        this.r = s.r;
        this.dir = new File(a.outDir, DIR);
    }

    static boolean pullPending(File outDir) {
        File st = new File(new File(outDir, DIR), STATE);
        return st.exists() && "pull".equals(Stages.readKeyValues(st).get("phase"));
    }

    // ------------------------------------------------------------ run (stage 10)

    void run() throws Exception {
        if (!dir.isDirectory() && !dir.mkdirs()) {
            r.line("RESULT roll test: cannot make folder " + dir);
            return;
        }
        Map<String, String> st = Stages.readKeyValues(new File(dir, STATE));
        int last = toInt(st.get("round"), 0);
        String phase = st.get("phase");
        if ("pull".equals(phase)) {
            r.line("the last round was not checked yet; checking it first");
            check();
            st = Stages.readKeyValues(new File(dir, STATE));
            phase = st.get("phase");
        }
        if ("checked".equals(phase)) round = last >= 3 ? 1 : last + 1;
        else round = last >= 1 && last <= 3 ? last : 1;
        r.line("roll test: last state " + (st.isEmpty() ? "none" : st.toString()) + " -> round " + round + " of 3");
        nameTest();

        String what = round == 1 ? "20 lines are written, then you pull the battery"
                : round == 2 ? "you pull the battery WHILE lines are written"
                : "you take 1 photo, then pull the battery right after it is saved";
        int go = s.askYesNo("start roll test round " + round,
                "Roll test round " + round + "/3: " + what + ". Full battery? RIGHT = start, LEFT = not now (30 s)", 30000);
        if (go != 1) {
            r.line("roll test round " + round + " not started");
            return;
        }
        if (round == 1) cleanOwnFiles();
        // Read everything BEFORE opening a file for writing: the A5000 card refuses to open a file
        // for reading while it is open for writing (0.2.4: "Device or resource busy").
        byte[] syncData = readFile(new File(dir, SYNC));
        byte[] plainData = readFile(new File(dir, PLAIN));
        seq = maxSeq(syncData);
        startSeq = seq;
        renameText = new StringBuilder(new String(readFile(new File(dir, RENAME)), "ISO-8859-1"));
        r.line("roll files continue after line " + seq);
        try {
            syncOut = new FileOutputStream(new File(dir, SYNC), true);
            plainOut = new FileOutputStream(new File(dir, PLAIN), true);
            // Each round is checked from where it started; a line cut by the last pull is closed first.
            offSync = closeTornLine(SYNC, syncData, syncOut);
            offPlain = closeTornLine(PLAIN, plainData, plainOut);
            int n = renameText.length();
            if (n > 0 && renameText.charAt(n - 1) != '\n') renameText.append('\n');
            offRename = renameText.length();
            if (round == 1) round1();
            else if (round == 2) round2();
            else round3();
        } finally {
            close(syncOut);
            close(plainOut);
            logStats();
        }
    }

    /** Ends a cut last line with a line end, so new lines start clean. Returns the file size after. */
    private long closeTornLine(String name, byte[] d, FileOutputStream o) throws IOException {
        if (d.length > 0 && d[d.length - 1] != '\n') {
            o.write('\n');
            o.flush();
            o.getFD().sync();
            r.line(name + ": closed a cut last line from the last pull (" + d.length + " B)");
            return d.length + 1;
        }
        return d.length;
    }

    /** Write timings so far (logged before each pull too, as the pull ends the app). */
    private void logStats() {
        if (written == 0) return;
        r.line("roll writes: " + written + " lines; append+fsync min/avg/max " + syncMin + "/" + syncSum / written + "/" + syncMax
                + " ms; write-tmp+fsync+rename min/avg/max " + renMin + "/" + renSum / written + "/" + renMax
                + " ms; rename fallbacks (delete then rename) " + renameFallbacks);
    }

    private void round1() throws Exception {
        releaseCamera("roll test round 1 (camera idle at the pull)");
        for (int i = 0; i < 20 && !a.isCancelled(); i++) {
            writeLine(-1);
            a.setStatus("Round 1: writing line " + (i + 1) + "/20...");
            Thread.sleep(250);
        }
        if (a.isCancelled()) {
            cancelled("stopped while writing");
            return;
        }
        writeState("pull", seq, -1, -1);
        waitForPull("Round 1: PULL THE BATTERY NOW. (Lines 1-" + seq + " are written.) Then put it back and open M-Film.");
    }

    private void round2() throws Exception {
        releaseCamera("roll test round 2");
        writeState("pull", -1, -1, -1);
        r.line("round 2: writing a line every 200 ms for up to 2 min; pull the battery while it counts");
        r.line(r.sync());
        long end = SystemClock.uptimeMillis() + 120000;
        while (SystemClock.uptimeMillis() < end && !a.isCancelled()) {
            writeLine(-1);
            if (written % 25 == 0) logStats();
            a.setStatus("Round 2: PULL THE BATTERY NOW, while it counts.  line " + seq + "  (trash = stop)");
            Thread.sleep(200);
        }
        cancelled(a.isCancelled() ? "stopped with trash" : "no pull within 2 min");
    }

    private void round3() throws Exception {
        String[] exts = s.openForShooting();
        if (a.isCancelled()) return;
        Stages.Shot shot = s.shootTimed("roll photo", "Round 3: take ONE photo. Wait for the next message before you pull. (60 s)", exts, 60000);
        if (!shot.pressed || shot.fileNo < 0) {
            r.line("RESULT round 3 not done: " + (shot.problem != null ? shot.problem : "no file number"));
            return;
        }
        r.line(shot.line("roll photo"));
        if (shot.problem != null) r.line("PROBLEM roll photo: " + shot.problem + " (going on; the check reports the files)");
        writeLine(shot.fileNo);
        writeState("pull", seq, shot.fileNo, shot.dirNo);
        waitForPull("Round 3: PULL THE BATTERY NOW. (Photo " + String.format("%04d", shot.fileNo) + " and its line are saved.) Then open M-Film.");
    }

    private void waitForPull(String msg) throws Exception {
        logStats();
        r.line("waiting up to 5 min for the battery pull; state says line " + seq + " is the last one");
        r.line(r.sync());
        a.setStatus(msg);
        s.sleepCancellable(300000);
        cancelled(a.isCancelled() ? "stopped with trash" : "no pull within 5 min");
    }

    private void cancelled(String why) {
        try {
            writeState("cancelled", seq, -1, -1);
        } catch (IOException e) {
            r.line("WARN state not written: " + e);
        }
        r.line("RESULT roll test round " + round + " not finished: " + why + " (run stage 10 again for the same round)");
    }

    private void releaseCamera(final String why) throws Exception {
        a.onUi(new Callable<Void>() {
            public Void call() {
                a.releaseCamera(why);
                return null;
            }
        });
    }

    /** Deletes only this test's own files in MFILM/ROLLTEST. */
    /** Can the card take a long file name? Creates one own file in ROLLTEST and deletes it again. */
    private void nameTest() {
        File f = new File(dir, LONG_NAME);
        String res;
        FileOutputStream o = null;
        try {
            o = new FileOutputStream(f);
            o.write("x\n".getBytes("ISO-8859-1"));
            o.close();
            o = null;
            String[] names = dir.list();
            String listed = "not listed";
            if (names != null) {
                for (String n : names) {
                    if (n.equalsIgnoreCase(LONG_NAME)) listed = "listed as " + n;
                    else if (n.toUpperCase().startsWith("MFILM_")) listed = "listed as " + n;
                }
            }
            res = "created (" + listed + ")";
        } catch (Throwable t) {
            res = "NOT created: " + t;
        } finally {
            close(o);
        }
        if (f.exists()) res += f.delete() ? ", deleted again" : ", delete FAILED";
        // A card that shortens the name may keep it as MFILM_xx.TXT: remove that own file too.
        String[] left = dir.list();
        if (left != null) {
            for (String n : left) {
                if (n.toUpperCase().startsWith("MFILM_")) {
                    res += ", short form " + n + (new File(dir, n).delete() ? " deleted" : " delete FAILED");
                }
            }
        }
        r.line("RESULT long file name " + LONG_NAME + " on the card: " + res);
    }

    private void cleanOwnFiles() {
        StringBuilder sb = new StringBuilder("round 1 starts clean, deleted own files:");
        for (String n : new String[] {SYNC, RENAME, RENAME_TMP, PLAIN, STATE, STATE_TMP}) {
            File f = new File(dir, n);
            if (f.exists()) sb.append(' ').append(n).append(f.delete() ? "" : "(FAILED)");
        }
        r.line(sb.toString());
    }

    // ------------------------------------------------------------ writing

    static String body(int round, int seq, long t, int fileNo) {
        return "R" + round + " N" + String.format("%06d", seq) + " T" + t + " F" + fileNo;
    }

    static String crc(String body) {
        CRC32 c = new CRC32();
        try {
            c.update(body.getBytes("ISO-8859-1"));
        } catch (IOException e) {
            c.update(body.getBytes());
        }
        return String.format("%08x", c.getValue());
    }

    private void writeLine(int fileNo) throws IOException {
        seq++;
        String b = body(round, seq, SystemClock.uptimeMillis(), fileNo);
        byte[] line = (b + " C" + crc(b) + "\n").getBytes("ISO-8859-1");

        long t0 = SystemClock.uptimeMillis();
        syncOut.write(line);
        syncOut.flush();
        syncOut.getFD().sync();
        long d = SystemClock.uptimeMillis() - t0;
        syncMin = Math.min(syncMin, d);
        syncMax = Math.max(syncMax, d);
        syncSum += d;

        t0 = SystemClock.uptimeMillis();
        renameText.append(new String(line, "ISO-8859-1"));
        replaceSynced(new File(dir, RENAME_TMP), new File(dir, RENAME), renameText.toString().getBytes("ISO-8859-1"));
        d = SystemClock.uptimeMillis() - t0;
        renMin = Math.min(renMin, d);
        renMax = Math.max(renMax, d);
        renSum += d;

        plainOut.write(line);
        plainOut.flush();
        written++;
    }

    /** Writes bytes to tmp with fsync, then renames tmp over target (delete first if the rename fails). */
    private void replaceSynced(File tmp, File target, byte[] bytes) throws IOException {
        FileOutputStream o = new FileOutputStream(tmp, false);
        try {
            o.write(bytes);
            o.flush();
            o.getFD().sync();
        } finally {
            o.close();
        }
        if (!tmp.renameTo(target)) {
            renameFallbacks++;
            target.delete();
            if (!tmp.renameTo(target)) throw new IOException("rename " + tmp.getName() + " -> " + target.getName() + " failed");
        }
    }

    private void writeState(String phase, int expect, int fileNo, int dirNo) throws IOException {
        String text = "round=" + round + "\nphase=" + phase + "\nexpect=" + expect + "\nfileNo=" + fileNo + "\ndirNo=" + dirNo
                + "\nstart=" + startSeq + "\noff_" + SYNC + "=" + offSync + "\noff_" + RENAME + "=" + offRename
                + "\noff_" + PLAIN + "=" + offPlain
                + "\nversion=" + ShootActivity.VERSION + "\nuptime=" + SystemClock.uptimeMillis() + "\n";
        replaceSynced(new File(dir, STATE_TMP), new File(dir, STATE), text.getBytes("UTF-8"));
        r.line("roll state: round=" + round + " phase=" + phase + " expect=" + expect + (fileNo >= 0 ? " fileNo=" + fileNo : ""));
    }

    // ------------------------------------------------------------ checking (next launch)

    void check() throws Exception {
        Map<String, String> st = Stages.readKeyValues(new File(dir, STATE));
        round = toInt(st.get("round"), 0);
        int expect = toInt(st.get("expect"), -1);
        int fileNo = toInt(st.get("fileNo"), -1);
        int dirNo = toInt(st.get("dirNo"), -1);
        r.line("roll check after the battery pull: state " + st);
        StringBuilder sum = new StringBuilder();
        Map<String, Integer> maxBy = new TreeMap<String, Integer>();
        for (String n : FILES) {
            File f = new File(dir, n);
            if (!f.exists()) {
                r.line("RESULT " + n + ": MISSING");
                sum.append(n.substring(4, n.length() - 4)).append("=missing ");
                continue;
            }
            byte[] data;
            try {
                data = readFile(f);
            } catch (IOException e) {
                r.line("RESULT " + n + ": NOT READABLE " + e);
                sum.append(n.substring(4, n.length() - 4)).append("=unreadable ");
                continue;
            }
            // This round only: bytes from the size the file had when the round started.
            long off = toLong(st.get("off_" + n), 0);
            int start = toInt(st.get("start"), 0);
            boolean shorter = data.length < off;
            FileCheck c = checkBytes(data, shorter ? 0 : (int) off, shorter ? 0 : start, round);
            FileCheck whole = checkBytes(data, 0, 0, round);
            maxBy.put(n, c.maxSeqInRound);
            String verdict;
            if (shorter) verdict = "SHORTER than at round start (" + data.length + " < " + off + " B): earlier lines lost";
            else if (expect >= 0) verdict = c.maxSeqInRound >= expect && c.gaps == 0 && c.bad == 0
                    ? "complete (last line " + expect + " there)" : "INCOMPLETE (expected up to line " + expect + ")";
            else verdict = c.bad == 0 && c.gaps == 0 ? "readable, no damaged lines" : "DAMAGED";
            if (c.tail > 0) verdict += ", last line cut in half (" + c.tail + " B without line end, ignored)";
            r.line("RESULT " + n + " round " + round + ": " + verdict + "; new lines good " + c.good + ", bad " + c.bad
                    + ", gaps " + c.gaps + ", lines " + (start + 1) + " to " + c.maxSeqInRound
                    + ", NUL bytes " + c.nul + " | whole file " + data.length + " B, good " + whole.good + ", bad " + whole.bad);
            if (c.firstBad != null) r.line("  first bad line: " + c.firstBad);
            sum.append(n.substring(4, n.length() - 4)).append('=').append(c.maxSeqInRound)
                    .append(shorter || c.bad + c.gaps > 0 ? "(damaged) " : " ");
        }
        if (expect < 0 && !maxBy.isEmpty()) {
            r.line("RESULT round " + round + " (pull while writing): last line per file " + maxBy
                    + " (the files got the same lines; a lower number = lines lost at the pull)");
        }
        for (String n : new String[] {RENAME_TMP, STATE_TMP}) {
            File f = new File(dir, n);
            if (f.exists()) r.line("leftover " + n + ": " + f.length() + " B (a write was cut by the pull)");
        }
        if (fileNo >= 0) {
            File d = Stages.dcimDir(dirNo);
            String num = String.format("%04d", fileNo % 10000);
            Map<String, Long> found = new TreeMap<String, Long>();
            if (d != null) {
                for (String pre : new String[] {"DSC0", "_DSC"}) {
                    for (String ext : new String[] {"JPG", "ARW"}) {
                        File p = new File(d, pre + num + "." + ext);
                        if (p.exists()) found.put(d.getName() + "/" + p.getName(), p.length());
                    }
                }
            }
            r.line("RESULT photo of round 3 (" + dirNo + "/" + num + ") after the pull: "
                    + (found.isEmpty() ? "NOT FOUND" : Stages.describeFiles(found)));
            sum.append("photo=").append(found.isEmpty() ? "missing" : found.size() + " file(s)");
        }
        try {
            writeStateAs(st, "checked");
        } catch (IOException e) {
            r.line("WARN state not updated: " + e);
        }
        r.line("roll test round " + round + " checked" + (round < 3 ? "; next: stage 10 round " + (round + 1) : "; all 3 rounds done"));
        a.setStatus("Roll check round " + round + ": " + sum.toString().trim());
        Thread.sleep(3000);
    }

    private void writeStateAs(Map<String, String> st, String phase) throws IOException {
        StringBuilder sb = new StringBuilder();
        for (Map.Entry<String, String> e : st.entrySet()) {
            if (!e.getKey().equals("phase")) sb.append(e.getKey()).append('=').append(e.getValue()).append('\n');
        }
        sb.append("phase=").append(phase).append('\n');
        replaceSynced(new File(dir, STATE_TMP), new File(dir, STATE), sb.toString().getBytes("UTF-8"));
    }

    static final class FileCheck {
        int good, bad, gaps, tail, nul, maxSeqAll, maxSeqInRound;
        String firstBad;
    }

    /** Checks the lines that start at byte from; prev is the line number expected just before them. */
    static FileCheck checkBytes(byte[] data, int from, int prev, int round) {
        FileCheck c = new FileCheck();
        for (int i = from; i < data.length; i++) if (data[i] == 0) c.nul++;
        int start = from;
        for (int i = from; i < data.length; i++) {
            if (data[i] != '\n') continue;
            String line = latin1(data, start, i - start);
            start = i + 1;
            int n = parseGood(line);
            if (n < 0) {
                c.bad++;
                if (c.firstBad == null) c.firstBad = line.length() > 60 ? line.substring(0, 60) + "..." : line;
                continue;
            }
            c.good++;
            if (n != prev + 1) c.gaps++;
            prev = n;
            c.maxSeqAll = Math.max(c.maxSeqAll, n);
            if (line.startsWith("R" + round + " ")) c.maxSeqInRound = Math.max(c.maxSeqInRound, n);
        }
        c.tail = data.length - start;
        return c;
    }

    /** Sequence number of a whole, correct line, or -1. */
    static int parseGood(String line) {
        int k = line.lastIndexOf(" C");
        if (k < 0) return -1;
        String b = line.substring(0, k);
        if (!crc(b).equals(line.substring(k + 2))) return -1;
        int n = b.indexOf(" N");
        if (n < 0 || n + 8 > b.length()) return -1;
        try {
            return Integer.parseInt(b.substring(n + 2, n + 8));
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    private static int maxSeq(byte[] data) {
        return checkBytes(data, 0, 0, 0).maxSeqAll;
    }

    private static long toLong(String v, long def) {
        try {
            return v == null ? def : Long.parseLong(v.trim());
        } catch (NumberFormatException e) {
            return def;
        }
    }

    private static String latin1(byte[] d, int off, int len) {
        try {
            return new String(d, off, len, "ISO-8859-1");
        } catch (IOException e) {
            return new String(d, off, len);
        }
    }

    static byte[] readFile(File f) throws IOException {
        if (!f.exists()) return new byte[0];
        FileInputStream in = new FileInputStream(f);
        try {
            byte[] b = new byte[(int) f.length()];
            int off = 0;
            while (off < b.length) {
                int n = in.read(b, off, b.length - off);
                if (n < 0) break;
                off += n;
            }
            if (off == b.length) return b;
            byte[] c = new byte[off];
            System.arraycopy(b, 0, c, 0, off);
            return c;
        } finally {
            in.close();
        }
    }

    private static int toInt(String v, int def) {
        try {
            return v == null ? def : Integer.parseInt(v.trim());
        } catch (NumberFormatException e) {
            return def;
        }
    }

    private static void close(FileOutputStream o) {
        if (o == null) return;
        try {
            o.close();
        } catch (IOException ignored) {
            // nothing to do
        }
    }
}
