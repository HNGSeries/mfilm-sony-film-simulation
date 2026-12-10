package app.mfilm.sony.shoot;

import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.database.Cursor;
import android.hardware.Camera;
import android.net.Uri;
import android.os.Debug;
import android.os.Environment;
import android.os.StatFs;
import android.os.SystemClock;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileOutputStream;
import java.io.FileReader;
import java.io.FileWriter;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.Callable;

/**
 * The stage scripts. They run on their own thread, wait for keys and camera
 * callbacks through Events, and do every camera call on the UI thread through
 * ShootActivity.onUi. From 0.2.2 the camera stays open between stages (a second open in
 * the same process lost live view on the A5000); the app releases it when it exits.
 *
 * 0.2.3 uses what 0.2.2 measured on the A5000: ReviewInfo.photo.fileNo names the photo
 * (DSC0nnnn) about 1.15 s after the shutter, the files appear at their final size
 * (JPG about 1.6 s, ARW 2 to 3.3 s), live view restarts by itself (PreviewStart about 3.1 s),
 * and there is no store-complete callback. So a photo is "done" when the files of its number
 * exist and their sizes stay the same for 0.5 s.
 */
final class Stages {
    static final String RESTORE_FILE = "RESTORE.TXT";
    static final String I11_FILE = "I11.TXT";
    private static final long KEY_WAIT_MS = 30000;
    private static final long QUIET_MS = 1500;
    static final long MB = 1024 * 1024;
    private static final String[] PREFIXES = {"DSC0", "_DSC"};
    /** Scan code of the first half-press step (ISV_KEY_S1_1). */
    private static final int SC_S1 = 516;

    // Burst stop rules (see the 0.2.3 guide).
    private static final long SHUTTER_LIMIT_MS = 3000;
    private static final long INFO_LIMIT_MS = 5000;
    private static final long FILES_LIMIT_MS = 15000;
    private static final long LIVE_LIMIT_MS = 10000;
    private static final long READY_LIMIT_MS = 8000;
    private static final long HEAP_LIMIT_MB = 16;
    private static final long CARD_MIN_MB = 100;

    final ShootActivity a;
    final Report r;

    Stages(ShootActivity a) {
        this.a = a;
        this.r = a.report;
    }

    static String stageName(int idx) {
        if (idx == ShootActivity.STAGE_CHECK) return "automatic check after the last test";
        return ShootActivity.MENU[idx];
    }

    void runStage(int idx) {
        String no = idx == ShootActivity.STAGE_CHECK ? "check" : String.valueOf(idx + 1);
        r.line("======== stage " + no + ": " + stageName(idx) + " ========");
        r.line(heapState("heap at stage start"));
        r.line(batteryAndCard(a));
        String startSettings = colorNow();
        r.line("settings at stage start: " + startSettings);
        long t0 = SystemClock.uptimeMillis();
        try {
            switch (idx) {
                case 0: keys(); break;
                case 1: liveView(); break;
                case 2: oneShot(); break;
                case 3: styles(); break;
                case 4: burst(12); break;
                case 5: burst(20); break;
                case 6: exitDuringLiveView(); break;
                case 7: exitWhileSaving(); break;
                case 8: errorAfterShutter(); break;
                case 9: new RollTest(this).run(); break;
                case ShootActivity.STAGE_CHECK: launchCheck(); break;
                default: break;
            }
            if (a.isCancelled()) r.line("stage " + no + " stopped early (trash key or app left the screen)");
        } catch (Throwable t) {
            r.line("FAIL stage " + no + ": " + t);
            StackTraceElement[] st = t.getStackTrace();
            for (int i = 0; i < Math.min(4, st.length); i++) r.line("    at " + st[i]);
        } finally {
            try {
                a.onUi(new Callable<Void>() {
                    public Void call() {
                        a.armShutter(false);
                        return null;
                    }
                });
            } catch (Throwable t) {
                r.line("WARN could not disarm the shutter at stage end: " + t);
            }
            a.quietCallbacks = false;
            String endSettings = colorNow();
            r.line("settings at stage end: " + endSettings);
            if (startSettings.startsWith("color-space") && endSettings.startsWith("color-space")) {
                r.line("RESULT settings same at stage start and end: " + (startSettings.equals(endSettings) ? "yes" : "NO"));
            }
            r.line("camera open at stage end: " + (endSettings.startsWith("camera closed") ? "no" : "yes")
                    + " (the app releases it when it exits)");
            r.line(heapState("heap at stage end"));
            r.line("stage " + no + " took " + (SystemClock.uptimeMillis() - t0) / 1000 + " s");
        }
    }

    // ------------------------------------------------------------ stage 1

    private void keys() throws Exception {
        String[][] prompts = {
            {"UP", "Press UP on the control wheel (the top edge, DISP)"},
            {"DOWN", "Press DOWN on the control wheel (the bottom edge)"},
            {"MOVIE", "Press the red MOVIE button once (no movie should start)"},
        };
        for (String[] p : prompts) {
            if (a.isCancelled()) return;
            a.setStatus(p[1] + "  (30 s, trash = stop)");
            r.line("waiting for key " + p[0] + " (30 s)");
            long since = SystemClock.uptimeMillis();
            Events.Event first = a.events.waitFor("key", since, KEY_WAIT_MS, a);
            if (first == null) {
                r.line("RESULT " + p[0] + ": no key arrived in 30 s (or stopped)");
                continue;
            }
            Thread.sleep(QUIET_MS);
            List<Events.Event> all = a.events.between("key", since, SystemClock.uptimeMillis());
            StringBuilder sb = new StringBuilder();
            for (Events.Event e : all) sb.append(" [").append(e.info).append(']');
            r.line("RESULT " + p[0] + ":" + sb);
            a.setStatus(p[0] + " -> " + first.info);
            Thread.sleep(1000);
        }
    }

    // ------------------------------------------------------------ stage 2

    private void liveView() throws Exception {
        long t0 = SystemClock.uptimeMillis();
        a.setStatus("Opening the camera...");
        openCamera();
        r.line("open + preview call took " + (SystemClock.uptimeMillis() - t0) + " ms");
        r.line(heapState("heap with camera open"));
        try {
            a.onUi(new Callable<Void>() {
                public Void call() throws Exception {
                    logParams();
                    return null;
                }
            });
        } catch (Exception e) {
            r.line("reading parameters failed, going on: " + e);
        }
        if (a.isCancelled()) return;
        a.setStatus("Watching live view callbacks (5 s)...");
        int before = a.analizeCalls;
        sleepCancellable(5000);
        r.line("RESULT PreviewAnalizeListener calls in 5 s: " + (a.analizeCalls - before)
                + " (0 may only mean the camera needs a setting to send them)");
        r.line("PreviewStartListener calls so far: " + a.events.between("previewstart", 0, SystemClock.uptimeMillis()).size());
        if (a.isCancelled()) return;
        askLiveView("in stage 2");
    }

    private void logParams() throws Exception {
        a.requireCamera();
        Camera.Parameters p = a.camera().getParameters();
        String flat = p.flatten();
        r.line("all parameters: " + (flat == null ? 0 : flat.length()) + " chars, written to MFILM/PARAMS.TXT");
        FileWriter w = null;
        try {
            w = new FileWriter(new File(a.outDir, "PARAMS.TXT"));
            if (flat != null) w.write(flat.replace(";", "\n"));
        } finally {
            if (w != null) w.close();
        }
        r.line("preview-size=" + p.get("preview-size") + " preview-format=" + p.get("preview-format")
                + " preview-frame-rate=" + p.get("preview-frame-rate"));
        r.line("picture size " + size(p.getPictureSize()) + " format=" + p.getPictureFormat());
    }

    private static String size(Camera.Size s) {
        return s == null ? "null" : s.width + "x" + s.height;
    }

    // ------------------------------------------------------------ stage 3

    private void oneShot() throws Exception {
        r.line("newest media rows before:");
        logMediaRows(3);
        String[] exts = openForShooting();
        if (a.isCancelled()) return;
        shootOne("stage 3 photo", exts);
        if (a.isCancelled()) return;
        r.line("newest media rows after:");
        logMediaRows(3);
        if (a.isCancelled()) return;
        boolean back = askLiveView("after the photo");
        if (!back && !a.isCancelled()) {
            a.onUi(new Callable<Void>() {
                public Void call() {
                    a.restartPreview();
                    return null;
                }
            });
            askLiveView("after the app called startPreview again");
        }
    }

    /** Logs whether live view runs (app side) and asks the user if it shows. Returns the user's yes. */
    boolean askLiveView(String when) throws Exception {
        boolean running = a.onUi(new Callable<Boolean>() {
            public Boolean call() {
                return a.isPreviewing();
            }
        });
        r.line("live view " + when + ": app thinks running=" + running);
        return askYesNo("live image visible " + when, "Is the live image on screen now?  RIGHT = yes, LEFT = no  (20 s)", 20000) == 1;
    }

    /** Asks a RIGHT/LEFT question. Returns 1 yes, 0 no, -1 no answer. */
    int askYesNo(String what, String prompt, long ms) throws Exception {
        a.setStatus(prompt);
        r.line("asking: " + what + "?");
        Events.Event ans = a.events.waitFor("answer", SystemClock.uptimeMillis(), ms, a);
        r.line("RESULT " + what + ": " + (ans == null ? "no answer" : ans.info));
        return ans == null ? -1 : ans.code;
    }

    void openCamera() throws Exception {
        a.onUi(new Callable<Void>() {
            public Void call() throws Exception {
                a.openCamera(true);
                return null;
            }
        });
    }

    /** Opens the camera with live view and returns the file types one photo makes (from Quality). */
    String[] openForShooting() throws Exception {
        a.setStatus("Opening the camera...");
        final String[][] s = new String[1][];
        a.onUi(new Callable<Void>() {
            public Void call() throws Exception {
                a.openCamera(true);
                s[0] = a.readStyle();
                return null;
            }
        });
        String fmt = s[0][2];
        r.line("quality (storage format)=" + fmt + " drive mode=" + s[0][3]);
        String f = fmt == null ? "" : fmt.toLowerCase();
        String[] exts;
        if (f.contains("raw") && f.contains("jpeg")) exts = new String[] {"JPG", "ARW"};
        else if (f.contains("raw")) exts = new String[] {"ARW"};
        else exts = new String[] {"JPG"};
        if (!f.contains("raw") && !f.contains("jpeg") && !f.contains("fine") && !f.contains("std")) {
            r.line("NOTE quality " + fmt + " not known; the app looks for a .JPG only");
        }
        r.line("files expected per photo: " + java.util.Arrays.toString(exts));
        return exts;
    }

    /** One photo by the user, with the full report (stages 3 and 4). Returns the file names. */
    private List<String> shootOne(String label, String[] exts) throws Exception {
        Shot s = shootTimed(label, label + ": half-press to focus, then press fully. ONE photo. (60 s)", exts, 60000);
        List<String> names = new ArrayList<String>();
        if (!s.pressed) {
            r.line("RESULT " + label + ": " + s.problem);
            return names;
        }
        r.line(s.line(label));
        for (Map.Entry<String, Long> e : s.files.entrySet()) {
            r.line("new file " + e.getKey() + " " + e.getValue() / 1024 + "KB");
            names.add(e.getKey());
        }
        if (s.problem != null) r.line("PROBLEM " + label + ": " + s.problem);
        logColor("settings after the photo");
        return names;
    }

    // ------------------------------------------------------------ one photo, timed

    static final class Shot {
        boolean pressed;
        /** First thing that went wrong, or null. A burst stops on it. */
        String problem;
        long s2T;
        long shutterMs = -1, infoMs = -1, jpgMs = -1, filesMs = -1, seenMs = -1, liveMs = -1;
        int fileNo = -1;
        int dirNo = -1;
        /** File number guessed from the card before the press (newest + 1), or -1. */
        int guessNo = -1;
        /** ReviewInfo named another number than the guess. */
        boolean guessWrong;
        /** Half-press (S1) between the shot and the end of this photo: it skips the review screen. */
        boolean halfPress;
        final Map<String, Long> files = new TreeMap<String, Long>();

        long readyMs() {
            return Math.max(seenMs, liveMs);
        }

        boolean noInfo() {
            return pressed && infoMs < 0;
        }

        String line(String label) {
            return label + ": file=" + (fileNo < 0 ? "?" : dirNo + "/" + String.format("%04d", fileNo))
                    + " files=" + files.size() + " shutter=" + shutterMs + " info=" + infoMs + " jpg=" + jpgMs
                    + " written=" + filesMs + " seen=" + seenMs + " live=" + liveMs + " ms after press"
                    + (noInfo() ? " [no ReviewInfo; file found by guessed number " + guessNo + "]" : "")
                    + (guessWrong ? " [guess " + guessNo + " was wrong]" : "")
                    + (halfPress ? " [half-press during review]" : "");
        }
    }

    /**
     * Arms the shutter, waits for one press and follows that photo until its files are written
     * and live view is back. Never deletes or changes a photo; it only checks that files exist.
     */
    Shot shootTimed(String label, String prompt, String[] exts, long pressWaitMs) throws Exception {
        Shot s = new Shot();
        // 0.2.3 on the A5000: a half-press right after the shot skips the review and ReviewInfo never
        // comes, although the photo is saved. So the file is also followed by its guessed number.
        long newest = newestDcf(dcimFiles());
        if (newest >= 0 && newest % 10000 < 9999) {
            s.guessNo = (int) (newest % 10000) + 1;
            s.fileNo = s.guessNo;
            s.dirNo = (int) (newest / 10000);
        }
        arm(true);
        a.setStatus(prompt);
        Events.Event s2 = a.events.waitFor("s2", SystemClock.uptimeMillis(), pressWaitMs, a);
        if (s2 == null) {
            arm(false);
            s.problem = a.isCancelled() ? "stopped (trash or app left the screen)" : "no shutter press in " + pressWaitMs / 1000 + " s";
            return s;
        }
        s.pressed = true;
        s.s2T = s2.t;
        if (s2.code < 0) {
            arm(false);
            s.problem = s2.info;
            return s;
        }
        a.setStatus(label + ": saving... keep the camera still");
        File dir = null;
        long lastSig = Long.MIN_VALUE;
        long stableSince = 0;
        Map<String, Long> seen = new TreeMap<String, Long>();
        while (!a.isCancelled()) {
            long now = SystemClock.uptimeMillis();
            long el = now - s2.t;
            if (s.shutterMs < 0) {
                Events.Event e = first("shutter", s2.t, now);
                if (e != null) {
                    s.shutterMs = e.t - s2.t;
                    if (e.code != 0) {
                        s.problem = "onShutter " + e.info;
                        break;
                    }
                } else if (el > SHUTTER_LIMIT_MS) {
                    s.problem = "no onShutter within 3 s";
                    break;
                }
            }
            Events.Event err = first("camerror", s2.t, now);
            if (err != null) {
                s.problem = "camera error callback " + err.info;
                break;
            }
            if (s.infoMs < 0) {
                Events.Event e = first("reviewinfo", s2.t, now);
                if (e != null) {
                    s.infoMs = e.t - s2.t;
                    int dirNo = parseDir(e.info);
                    if (e.code >= 0 && (e.code != s.fileNo || dirNo != s.dirNo)) {
                        if (s.guessNo >= 0) s.guessWrong = true;
                        s.fileNo = e.code;
                        s.dirNo = dirNo;
                        dir = null;
                        lastSig = Long.MIN_VALUE;
                        s.jpgMs = -1;
                        s.filesMs = -1;
                        s.seenMs = -1;
                        s.files.clear();
                    }
                } else if (el > INFO_LIMIT_MS && s.fileNo < 0) {
                    s.problem = "no ReviewInfo (file number) within 5 s and no file number to guess";
                    break;
                }
            }
            if (s.liveMs < 0) {
                Events.Event e = first("previewstart", s2.t, now);
                if (e != null) s.liveMs = e.t - s2.t;
            }
            if (s.fileNo >= 0 && s.seenMs < 0) {
                if (dir == null) dir = dcimDir(s.dirNo);
                if (dir != null) {
                    String num = String.format("%04d", s.fileNo % 10000);
                    int found = 0;
                    long sig = 17;
                    seen.clear();
                    for (String ext : exts) {
                        boolean extFound = false;
                        for (String pre : PREFIXES) {
                            File f = new File(dir, pre + num + "." + ext);
                            if (!f.exists()) continue;
                            long len = f.length();
                            seen.put(dir.getName() + "/" + f.getName(), len);
                            sig = sig * 31 + len;
                            if (len > 0) extFound = true;
                            if (len > 0 && ext.equals("JPG") && s.jpgMs < 0) s.jpgMs = el;
                        }
                        if (extFound) found++;
                    }
                    if (sig != lastSig) {
                        lastSig = sig;
                        stableSince = now;
                    }
                    if (found == exts.length && now - stableSince >= 500) {
                        s.files.putAll(seen);
                        s.filesMs = stableSince - s2.t;
                        s.seenMs = el;
                    }
                }
                if (s.seenMs < 0 && el > FILES_LIMIT_MS) {
                    s.files.putAll(seen);
                    s.problem = "files not complete 15 s after the shutter: found " + seen
                            + (dir == null ? " (no DCIM folder for dir " + s.dirNo + ")" : namesWith(dir, s.fileNo));
                    break;
                }
            }
            if (s.seenMs >= 0 && s.liveMs >= 0) break;
            if (s.seenMs >= 0 && el > LIVE_LIMIT_MS) {
                s.problem = "live view did not restart (no PreviewStart) within 10 s";
                break;
            }
            Thread.sleep(150);
        }
        arm(false);
        for (Events.Event k : a.events.between("key", s2.t + 1, SystemClock.uptimeMillis())) {
            if (k.code == SC_S1) {
                s.halfPress = true;
                break;
            }
        }
        if (s.problem == null && a.isCancelled()) s.problem = "stopped (trash or app left the screen)";
        if (s.problem == null && s.readyMs() > READY_LIMIT_MS) {
            s.problem = "slow: ready only " + s.readyMs() + " ms after the press (limit 8000)";
        }
        return s;
    }

    private static int parseDir(String info) {
        // info is "dir=100 file=5525"
        try {
            return Integer.parseInt(info.substring(4, info.indexOf(' ')));
        } catch (Throwable t) {
            return -1;
        }
    }

    /** DCIM folder of a DCF folder number (100 -> DCIM/100MSDCF), or null. */
    static File dcimDir(int dirNo) {
        File[] dirs = new File(Environment.getExternalStorageDirectory(), "DCIM").listFiles();
        if (dirs == null || dirNo < 0) return null;
        for (File d : dirs) {
            if (d.isDirectory() && d.getName().startsWith(String.valueOf(dirNo))) return d;
        }
        return null;
    }

    /** For a failure report: names in dir that contain the file number (to see a name mismatch). */
    private static String namesWith(File dir, int fileNo) {
        String num = String.format("%04d", fileNo % 10000);
        StringBuilder sb = new StringBuilder("; names in " + dir.getName() + " with " + num + ":");
        String[] names = dir.list();
        int n = 0;
        if (names != null) {
            for (String x : names) {
                if (x.contains(num)) {
                    sb.append(' ').append(x);
                    n++;
                }
            }
        }
        if (n == 0) sb.append(" none (the file number does not match a file name)");
        return sb.toString();
    }

    private Events.Event first(String type, long from, long to) {
        List<Events.Event> l = a.events.between(type, from, to);
        return l.isEmpty() ? null : l.get(0);
    }

    void arm(final boolean on) throws Exception {
        a.onUi(new Callable<Void>() {
            public Void call() {
                a.armShutter(on);
                return null;
            }
        });
    }

    // ------------------------------------------------------------ stage 4

    private void styles() throws Exception {
        String[] exts = openForShooting();
        if (a.isCancelled()) return;
        final String[][] orig = new String[1][];
        a.onUi(new Callable<Void>() {
            public Void call() throws Exception {
                orig[0] = a.readStyle();
                return null;
            }
        });
        String[] s = orig[0];
        r.line("current Creative Style=" + s[0] + " Picture Effect=" + s[1] + " " + s[6]);
        r.line("supported Creative Styles: " + s[4]);
        r.line("supported Picture Effects: " + s[5]);
        if (s[0].startsWith("ERR") || s[1].startsWith("ERR") || "null".equals(s[0]) || "null".equals(s[1])) {
            r.line("RESULT cannot read the current style, so nothing is changed (safe stop)");
            return;
        }
        final String origMode = s[0];
        final String origFx = s[1];
        a.onUi(new Callable<Void>() {
            public Void call() {
                a.rememberStyle(origMode, origFx);
                return null;
            }
        });
        r.line("original style saved to MFILM/" + RESTORE_FILE);
        try {
            String mono = pick(s[4], "mono", "sepia", "portrait");
            String fx = pick(s[5], "toy-camera", "retro-photo", "pop-color");
            String offFx = s[5].contains("off") ? "off" : origFx;
            styleStep("style 1/3", "vivid", offFx, exts);
            if (a.isCancelled()) return;
            if (mono != null) styleStep("style 2/3", mono, offFx, exts);
            else r.line("style 2/3 skipped: none of mono/sepia/portrait is supported");
            if (a.isCancelled()) return;
            if (fx == null) {
                r.line("style 3/3 skipped: none of toy-camera/retro-photo/pop-color is supported");
            } else {
                boolean ok = false;
                for (String f : new String[] {"toy-camera", "retro-photo", "pop-color"}) {
                    if (!s[5].contains(f)) continue;
                    if (styleStep("style 3/3", origMode, f, exts)) {
                        ok = true;
                        break;
                    }
                    if (a.isCancelled()) return;
                }
                if (!ok) {
                    r.line("RESULT Picture Effect refused with quality=" + s[2]
                            + ("rawjpeg".equals(s[2]) || "raw".equals(s[2])
                            ? " (maybe RAW blocks Picture Effect; run stage 4 again with Quality = JPEG to check)"
                            : ""));
                }
            }
        } finally {
            String res = a.onUi(new Callable<String>() {
                public String call() {
                    return a.restoreStyle();
                }
            });
            r.line((res.startsWith("OK") ? "RESULT restore: " : "RESTORE FAILED: ") + res
                    + (res.startsWith("OK") ? "" : " -> set Creative Style " + origMode + " and Picture Effect " + origFx + " by hand"));
        }
    }

    private static String pick(String supported, String... want) {
        for (String w : want) {
            if (supported.contains(w)) return w;
        }
        return null;
    }

    /** Returns true when the camera accepted the setting (a photo was asked for). */
    private boolean styleStep(String label, final String mode, final String fx, String[] exts) throws Exception {
        String want = "colorMode=" + mode + " pictureEffect=" + fx;
        String got;
        try {
            got = a.onUi(new Callable<String>() {
                public String call() throws Exception {
                    return a.applyStyle(mode, fx);
                }
            });
        } catch (Exception e) {
            r.line("RESULT " + label + ": setting " + want + " threw " + e + " (no photo)");
            return false;
        }
        if (!got.equals(want)) {
            r.line("RESULT " + label + ": asked " + want + " but camera reads " + got + " (not accepted, no photo)");
            return false;
        }
        r.line(label + ": camera accepted " + got);
        List<String> files = shootOne(label + " " + mode + (fx.equals("off") ? "" : " + " + fx), exts);
        r.line("RESULT " + label + " " + want + " -> " + (files.isEmpty() ? "no file" : files.toString()));
        return true;
    }

    // ------------------------------------------------------------ stages 5 and 6: bursts

    /**
     * total photos, one shutter press each, as a film roll would be shot fast. Logs time and heap of
     * every photo and stops at the first sign of trouble (risk: the camera hangs after about 8, #58).
     */
    private void burst(int total) throws Exception {
        String[] exts = openForShooting();
        if (a.isCancelled()) return;
        long perShot = exts.length == 2 ? 26 : exts[0].equals("ARW") ? 22 : 8;
        long need = total * perShot + 200;
        long free = freeMb();
        r.line("card free " + free + " MB, this burst needs about " + need + " MB");
        if (free >= 0 && free < need) {
            r.line("RESULT burst not started: card has " + free + " MB free, needs about " + need + " MB");
            a.setStatus("Card too full: " + free + " MB free, need " + need + " MB. Burst not started.");
            Thread.sleep(4000);
            return;
        }
        int battStart = batteryPercent(a);
        a.quietCallbacks = true;
        r.line("burst of " + total + ": per photo line = time after the press in ms; heap used/total MB; battery %");
        long maxReady = 0;
        long sumReady = 0;
        long maxUsed = 0;
        long prevReadyAt = 0;
        int done = 0;
        int noInfo = 0;
        int halfPress = 0;
        int guessWrong = 0;
        String stop = null;
        for (int i = 1; i <= total && !a.isCancelled(); i++) {
            String label = "SHOT " + i + "/" + total;
            Shot s = shootTimed(label, "Burst " + i + "/" + total + ": press the shutter now (one photo). trash = stop", exts, 60000);
            if (!s.pressed) {
                stop = s.problem;
                break;
            }
            Runtime rt = Runtime.getRuntime();
            long used = (rt.totalMemory() - rt.freeMemory());
            long gap = prevReadyAt == 0 ? -1 : s.s2T - prevReadyAt;
            int batt = batteryPercent(a);
            long cardMb = freeMb();
            r.line(s.line(label) + " gap=" + gap + " heap=" + mb1(used) + "/" + mb1(rt.totalMemory())
                    + " native=" + mb1(Debug.getNativeHeapAllocatedSize()) + " batt=" + batt + "% card=" + cardMb + "MB");
            if (s.problem == null && used > HEAP_LIMIT_MB * MB) s.problem = "java heap used " + mb1(used) + " MB (limit 16)";
            if (s.problem == null && cardMb >= 0 && cardMb < CARD_MIN_MB) s.problem = "card has only " + cardMb + " MB free";
            if (s.problem != null) {
                stop = s.problem;
                r.line("STOP at shot " + i + ": " + s.problem);
                break;
            }
            done = i;
            if (s.noInfo()) noInfo++;
            if (s.halfPress) halfPress++;
            if (s.guessWrong) guessWrong++;
            maxReady = Math.max(maxReady, s.readyMs());
            sumReady += s.readyMs();
            maxUsed = Math.max(maxUsed, used);
            prevReadyAt = s.s2T + s.readyMs();
        }
        a.quietCallbacks = false;
        r.line("RESULT burst " + total + ": " + done + " of " + total + " photos done"
                + (done > 0 ? ", ready after the press avg " + sumReady / done + " ms max " + maxReady + " ms" : "")
                + ", java heap max used " + mb1(maxUsed) + " MB, battery " + battStart + "% -> " + batteryPercent(a) + "%"
                + ", without ReviewInfo " + noInfo + ", with a half-press during review " + halfPress
                + ", guessed number wrong " + guessWrong
                + (stop == null ? "" : ", stopped: " + stop));
        a.setStatus("Burst: " + done + "/" + total + (stop == null ? " done" : " stopped: " + stop));
        Thread.sleep(2500);
        if (a.isCancelled()) return;
        askLiveView("after the burst");
    }

    // ------------------------------------------------------------ stages 7 to 9: failure paths (I11)

    /** Writes MFILM/I11.TXT before an exit test, so the next launch can check what happened. */
    private File writeMarker(String test) throws Exception {
        Map<String, Long> all = dcimFiles();
        String newest = "";
        long best = -1;
        for (String k : all.keySet()) {
            long v = dcfNumber(k);
            if (v > best) {
                best = v;
                newest = k;
            }
        }
        File m = new File(a.outDir, I11_FILE);
        writeSynced(m, "test=" + test + "\nversion=" + ShootActivity.VERSION + "\nsettings=" + colorNow()
                + "\ndcimFiles=" + all.size() + "\nnewest=" + newest + "\n");
        r.line("exit marker written: test=" + test + " dcimFiles=" + all.size() + " newest=" + newest);
        return m;
    }

    private void exitDuringLiveView() throws Exception {
        openCamera();
        if (a.isCancelled()) return;
        File m = writeMarker("7 exit during live view");
        a.exitMarker = m;
        r.line(r.sync());
        a.setStatus("Exit now: press trash (1st run) or turn the power switch OFF (2nd run). 60 s");
        r.line("waiting 60 s for the exit (trash or power switch)");
        sleepCancellable(60000);
        if (!a.isCancelled()) {
            a.exitMarker = null;
            m.delete();
            r.line("RESULT exit test 7: no exit in 60 s, test not done (marker deleted)");
        }
    }

    private void exitWhileSaving() throws Exception {
        String[] exts = openForShooting();
        if (a.isCancelled()) return;
        File m = writeMarker("8 exit while a photo saves");
        a.exitMarker = m;
        arm(true);
        a.setStatus("Take ONE photo. The app then closes by itself while the photo saves. (60 s)");
        r.line("waiting for the shutter (60 s); files expected " + java.util.Arrays.toString(exts));
        Events.Event s2 = a.events.waitFor("s2", SystemClock.uptimeMillis(), 60000, a);
        if (s2 == null || s2.code < 0) {
            a.exitMarker = null;
            m.delete();
            r.line("RESULT exit test 8: " + (s2 == null ? "no shutter press" : s2.info) + ", test not done (marker deleted)");
            arm(false);
            return;
        }
        Events.Event sh = a.events.waitFor("shutter", s2.t, SHUTTER_LIMIT_MS, a);
        Thread.sleep(300);
        long el = SystemClock.uptimeMillis() - s2.t;
        appendSynced(m, "shutter=" + (sh == null ? "no onShutter" : sh.info + " after " + (sh.t - s2.t) + " ms")
                + "\nexit=app finish() " + el + " ms after the press, while the photo saves\n");
        r.line("exit test 8: finish() now, " + el + " ms after the press");
        r.line(r.sync());
        a.onUi(new Callable<Void>() {
            public Void call() {
                a.finish();
                return null;
            }
        });
    }

    private void errorAfterShutter() throws Exception {
        String[] exts = openForShooting();
        if (a.isCancelled()) return;
        final String before = colorNow();
        Map<String, Long> filesBefore = dcimFiles();
        arm(true);
        a.setStatus("Error test: take ONE photo. The app then acts as if an error came. (60 s)");
        Events.Event s2 = a.events.waitFor("s2", SystemClock.uptimeMillis(), 60000, a);
        if (s2 == null || s2.code < 0) {
            arm(false);
            r.line("RESULT error test c1: " + (s2 == null ? "no shutter press" : s2.info) + ", not done");
            return;
        }
        Events.Event sh = a.events.waitFor("shutter", s2.t, SHUTTER_LIMIT_MS, a);
        r.line("onShutter: " + (sh == null ? "none in 3 s" : sh.info + " after " + (sh.t - s2.t) + " ms"));
        // c1: an error the app catches. The safe answer: give the camera back at once, then start again.
        r.line("I11-c1: SIMULATED ERROR " + (SystemClock.uptimeMillis() - s2.t)
                + " ms after the press (made up by the app; the camera has no error)");
        a.setStatus("Simulated error: closing the camera, then opening it again...");
        long t0 = SystemClock.uptimeMillis();
        a.onUi(new Callable<Void>() {
            public Void call() {
                a.releaseCamera("I11-c1 simulated error, photo still saving");
                return null;
            }
        });
        r.line("release during the save took " + (SystemClock.uptimeMillis() - t0) + " ms (app side)");
        sleepCancellable(2000);
        if (a.isCancelled()) return;
        boolean ok = reopenWithNewSurface("after the simulated error");
        // The photo taken just before the error: did the camera still write it?
        Map<String, Long> got = waitNewFiles(filesBefore, exts.length, s2.t + FILES_LIMIT_MS);
        r.line("RESULT photo of the error shot: " + (got.isEmpty() ? "NO new file" : describeFiles(got))
                + " (" + exts.length + " expected)");
        if (a.isCancelled()) return;
        askLiveView("after the error and the reopen");
        if (ok && !a.isCancelled()) {
            List<String> f = shootOne("check photo after the error", exts);
            r.line("RESULT check photo after the error: " + (f.isEmpty() ? "FAILED" : "OK " + f));
        }
        String after = colorNow();
        r.line("RESULT settings after the error test same as before: " + (after.equals(before) ? "yes" : "NO") + " (" + after + ")");
        if (a.isCancelled()) return;

        // c2 (optional): a real crash, so the app never releases the camera.
        int run = askYesNo("run the crash test c2",
                "Optional: crash test. The app crashes on purpose after 1 photo. RIGHT = run, LEFT = skip (20 s)", 20000);
        if (run != 1) {
            r.line("crash test c2 skipped");
            return;
        }
        File m = writeMarker("9c2 crash after the shutter");
        a.exitMarker = m;
        arm(true);
        a.setStatus("Crash test: take ONE photo. The app will then crash (on purpose). (60 s)");
        Events.Event p = a.events.waitFor("s2", SystemClock.uptimeMillis(), 60000, a);
        if (p == null || p.code < 0) {
            a.exitMarker = null;
            m.delete();
            arm(false);
            r.line("RESULT crash test c2: " + (p == null ? "no shutter press" : p.info) + ", not done (marker deleted)");
            return;
        }
        a.events.waitFor("shutter", p.t, SHUTTER_LIMIT_MS, a);
        appendSynced(m, "exit=crash (uncaught exception) about 300 ms after the onShutter\n");
        r.line("crash test c2: the app crashes in 300 ms (on purpose)");
        r.line(r.sync());
        a.crashSoon(300);
        Thread.sleep(5000);
        r.line("WARN the app is still alive 5 s after the planned crash");
    }

    /** Opens the camera again; if live view does not start, makes a new surface (0.2.2 variant B). */
    private boolean reopenWithNewSurface(String when) throws Exception {
        boolean ok = a.onUi(new Callable<Boolean>() {
            public Boolean call() throws Exception {
                a.openCamera(true);
                return a.isPreviewing();
            }
        });
        r.line("RESULT reopen " + when + " (same surface): live view " + (ok ? "OK" : "FAILED"));
        if (ok || a.isCancelled()) return ok;
        a.onUi(new Callable<Void>() {
            public Void call() {
                a.recreateSurface(false);
                return null;
            }
        });
        sleepCancellable(1000);
        a.onUi(new Callable<Void>() {
            public Void call() {
                a.recreateSurface(true);
                return null;
            }
        });
        sleepCancellable(3000);
        ok = a.onUi(new Callable<Boolean>() {
            public Boolean call() {
                if (!a.isPreviewing()) a.restartPreview();
                return a.isPreviewing();
            }
        });
        r.line("RESULT reopen " + when + " (new surface): live view " + (ok ? "OK" : "FAILED"));
        return ok;
    }

    /** Waits until want new files exist and keep their size 1 s, or until the time deadline. */
    private Map<String, Long> waitNewFiles(Map<String, Long> before, int want, long deadline) throws Exception {
        Map<String, Long> last = new TreeMap<String, Long>();
        long change = SystemClock.uptimeMillis();
        while (!a.isCancelled()) {
            long now = SystemClock.uptimeMillis();
            Map<String, Long> n = newFiles(before, dcimFiles());
            if (!n.equals(last)) {
                last = n;
                change = now;
            }
            if (n.size() >= want && now - change >= 1000) return n;
            if (now > deadline) return n;
            Thread.sleep(250);
        }
        return last;
    }

    /** name size, plus for a JPG whether it ends with the JPEG end mark (FF D9), read only. */
    static String describeFiles(Map<String, Long> files) {
        File dcim = new File(Environment.getExternalStorageDirectory(), "DCIM");
        StringBuilder sb = new StringBuilder();
        for (Map.Entry<String, Long> e : files.entrySet()) {
            sb.append(e.getKey()).append(' ').append(e.getValue() / 1024).append("KB");
            if (e.getKey().toUpperCase().endsWith(".JPG")) sb.append(jpegEnd(new File(dcim, e.getKey())));
            sb.append("; ");
        }
        return sb.toString();
    }

    static String jpegEnd(File f) {
        RandomAccessFile raf = null;
        try {
            raf = new RandomAccessFile(f, "r");
            long n = raf.length();
            if (n < 4) return " (too short)";
            raf.seek(0);
            int a0 = raf.read(), a1 = raf.read();
            raf.seek(n - 2);
            int b0 = raf.read(), b1 = raf.read();
            boolean start = a0 == 0xFF && a1 == 0xD8;
            boolean end = b0 == 0xFF && b1 == 0xD9;
            return start && end ? " (JPEG start+end OK)" : " (JPEG start " + (start ? "OK" : "BAD") + ", end " + (end ? "OK" : "MISSING") + ")";
        } catch (Throwable t) {
            return " (not readable: " + t + ")";
        } finally {
            if (raf != null) {
                try {
                    raf.close();
                } catch (IOException ignored) {
                    // read only
                }
            }
        }
    }

    // ------------------------------------------------------------ automatic check at launch

    private void launchCheck() throws Exception {
        a.setStatus("Checking after the last test...");
        boolean did = false;
        if (RollTest.pullPending(a.outDir)) {
            new RollTest(this).check();
            a.suggestSel = 9;
            did = true;
        }
        File m = new File(a.outDir, I11_FILE);
        if (m.exists() && !a.isCancelled()) {
            i11Check(m);
            did = true;
        }
        if (!did) r.line("nothing to check");
    }

    private void i11Check(File m) throws Exception {
        Map<String, String> mk = readKeyValues(m);
        r.line("exit marker: " + mk);
        String test = mk.get("test") == null ? "?" : mk.get("test");
        String exit = mk.get("exit");
        String onpause = mk.get("onpause");
        r.line("RESULT I11 test " + test + ": exit = " + (exit != null ? exit : "no trash/finish/crash line, so the power switch (or a hang) ended it")
                + "; onPause ran = " + (onpause != null ? "yes, " + onpause : "NO (the app had no chance to release the camera)"));
        if (mk.get("shutter") != null) r.line("shutter before the exit: " + mk.get("shutter"));
        r.line("process: " + (ShootActivity.launchesSoFar() > 1 ? "same process as before (it stayed alive)" : "new process"));
        String newest = mk.get("newest") == null ? "" : mk.get("newest");
        Map<String, Long> all = dcimFiles();
        Map<String, Long> since = new TreeMap<String, Long>();
        for (Map.Entry<String, Long> e : all.entrySet()) {
            if (e.getKey().compareTo(newest) > 0) since.put(e.getKey(), e.getValue());
        }
        r.line("RESULT DCIM files new since the test: " + since.size() + (since.isEmpty() ? "" : ": " + describeFiles(since))
                + " (before: " + mk.get("dcimFiles") + " files, now " + all.size() + ")");
        r.line("newest media rows now:");
        logMediaRows(3);
        if (a.isCancelled()) return;
        boolean open;
        try {
            openCamera();
            open = true;
            r.line("RESULT camera opens after the test: yes");
        } catch (Exception e) {
            open = false;
            r.line("RESULT camera opens after the test: NO " + e);
        }
        if (open) {
            String now = colorNow();
            String was = mk.get("settings");
            r.line("RESULT settings same as before the test: " + (now.equals(was) ? "yes" : "NO") + " (before: " + was + ", now: " + now + ")");
            askLiveView("after the exit test");
        }
        if (a.isCancelled()) return;
        askYesNo("photo taken OUTSIDE the app after the exit worked",
                "Did the photo you took OUTSIDE the app (before opening M-Film again) work? RIGHT = yes, LEFT = no (30 s)", 30000);
        if (m.delete()) r.line("exit marker deleted (own file)");
        else r.line("WARN could not delete the exit marker " + m);
        if (test.startsWith("7")) a.suggestSel = exit != null && exit.startsWith("trash") ? 6 : 7;
        else if (test.startsWith("8")) a.suggestSel = 8;
        else a.suggestSel = 9;
    }

    // ------------------------------------------------------------ helpers

    void sleepCancellable(long ms) throws InterruptedException {
        long end = SystemClock.uptimeMillis() + ms;
        while (SystemClock.uptimeMillis() < end && !a.isCancelled()) Thread.sleep(100);
    }

    void logColor(final String label) {
        r.line(label + ": " + colorNow());
    }

    String colorNow() {
        try {
            return a.onUi(new Callable<String>() {
                public String call() {
                    return a.colorState();
                }
            });
        } catch (Throwable t) {
            return "not readable: " + t;
        }
    }

    static Map<String, Long> dcimFiles() {
        Map<String, Long> m = new TreeMap<String, Long>();
        File dcim = new File(Environment.getExternalStorageDirectory(), "DCIM");
        File[] dirs = dcim.listFiles();
        if (dirs == null) return m;
        for (File d : dirs) {
            File[] fs = d.listFiles();
            if (fs == null) continue;
            for (File f : fs) m.put(d.getName() + "/" + f.getName(), f.length());
        }
        return m;
    }

    /**
     * Highest photo of dcimFiles() as folder*10000 + number (100MSDCF/DSC05531.JPG -> 1005531), or -1.
     * Compares numbers, not names: "_DSC5517" sorts after "DSC05540" as text.
     */
    static long newestDcf(Map<String, Long> files) {
        long best = -1;
        for (String k : files.keySet()) {
            long v = dcfNumber(k);
            if (v > best) best = v;
        }
        return best;
    }

    static long dcfNumber(String key) {
        try {
            int slash = key.indexOf('/');
            int dot = key.lastIndexOf('.');
            if (slash < 3 || dot < slash + 5) return -1;
            int folder = Integer.parseInt(key.substring(0, 3));
            int no = Integer.parseInt(key.substring(dot - 4, dot));
            return folder * 10000L + no;
        } catch (Throwable t) {
            return -1;
        }
    }

    static Map<String, Long> newFiles(Map<String, Long> before, Map<String, Long> now) {
        Map<String, Long> m = new TreeMap<String, Long>();
        for (Map.Entry<String, Long> e : now.entrySet()) {
            Long b = before.get(e.getKey());
            if (b == null || !b.equals(e.getValue())) m.put(e.getKey(), e.getValue());
        }
        return m;
    }

    /** Newest rows of Sony's media index, read by reflection so nothing breaks if it differs. */
    void logMediaRows(int n) {
        Cursor c = null;
        try {
            Class<?> media = Class.forName("com.sony.scalar.provider.AvindexStore$Images$Media");
            Uri uri = (Uri) media.getField("EXTERNAL_CONTENT_URI").get(null);
            c = a.getContentResolver().query(uri, null, null, null, "_id DESC");
            if (c == null) {
                r.line("  media index: query returned null");
                return;
            }
            r.line("  media index: " + c.getCount() + " rows");
            String[] want = {"_id", "dcf_folder_number", "dcf_file_number", "exist_jpeg", "exist_raw"};
            int i = 0;
            while (c.moveToNext() && i++ < n) {
                StringBuilder sb = new StringBuilder("  row");
                for (String col : want) {
                    int k = c.getColumnIndex(col);
                    sb.append(' ').append(col).append('=').append(k < 0 ? "(no column)" : c.getString(k));
                }
                r.line(sb.toString());
            }
            if (i == 0) r.line("  media index: no rows");
        } catch (Throwable t) {
            r.line("  media index not readable: " + t);
        } finally {
            if (c != null) c.close();
        }
    }

    static String heapState(String label) {
        Runtime rt = Runtime.getRuntime();
        return label + ": java max=" + rt.maxMemory() / MB + "MB total=" + rt.totalMemory() / MB
                + "MB free=" + rt.freeMemory() / MB + "MB, native allocated=" + Debug.getNativeHeapAllocatedSize() / MB + "MB";
    }

    static String mb1(long bytes) {
        return String.format("%.1f", bytes / (double) MB);
    }

    static int batteryPercent(Context c) {
        try {
            Intent b = c.registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
            if (b == null) return -1;
            int level = b.getIntExtra("level", -1);
            int scale = b.getIntExtra("scale", 100);
            return level < 0 || scale <= 0 ? -1 : level * 100 / scale;
        } catch (Throwable t) {
            return -1;
        }
    }

    /** Free space on the card in MB, -1 if not readable. */
    static long freeMb() {
        try {
            StatFs fs = new StatFs(Environment.getExternalStorageDirectory().getPath());
            return (long) fs.getAvailableBlocks() * fs.getBlockSize() / MB;
        } catch (Throwable t) {
            return -1;
        }
    }

    static String batteryAndCard(Context c) {
        return "battery " + batteryPercent(c) + "% (-1 = not readable), card free " + freeMb() + " MB";
    }

    /** Writes text to f (replacing it) and asks the card to keep it (fsync). */
    static void writeSynced(File f, String text) throws IOException {
        FileOutputStream o = new FileOutputStream(f, false);
        try {
            o.write(text.getBytes("UTF-8"));
            o.flush();
            o.getFD().sync();
        } finally {
            o.close();
        }
    }

    /** Appends text to f with fsync; never throws (used from onPause and keys). */
    static void appendSynced(File f, String text) {
        FileOutputStream o = null;
        try {
            o = new FileOutputStream(f, true);
            o.write(text.getBytes("UTF-8"));
            o.flush();
            o.getFD().sync();
        } catch (Throwable ignored) {
            // the report says the rest
        } finally {
            if (o != null) {
                try {
                    o.close();
                } catch (IOException ignored) {
                    // nothing to do
                }
            }
        }
    }

    /** key=value lines; for a repeated key the values are joined with " | ". Empty map if not readable. */
    static Map<String, String> readKeyValues(File f) {
        Map<String, String> m = new LinkedHashMap<String, String>();
        if (!f.exists()) return m;
        BufferedReader rd = null;
        try {
            rd = new BufferedReader(new FileReader(f));
            String l;
            while ((l = rd.readLine()) != null) {
                int i = l.indexOf('=');
                if (i <= 0) continue;
                String k = l.substring(0, i);
                String v = l.substring(i + 1);
                String old = m.get(k);
                m.put(k, old == null ? v : old + " | " + v);
            }
        } catch (IOException e) {
            m.put("error", e.toString());
        } finally {
            if (rd != null) {
                try {
                    rd.close();
                } catch (IOException ignored) {
                    // nothing to do
                }
            }
        }
        return m;
    }

    /**
     * o as text, down to depth levels: numbers and strings as they are, arrays as their length,
     * other objects as their instance fields (private ones too) and no-argument get/is methods.
     */
    static String dumpDeep(Object o, int depth) {
        if (o == null) return "null";
        if (o instanceof Number || o instanceof String || o instanceof Boolean || o instanceof Character) return String.valueOf(o);
        Class<?> c = o.getClass();
        if (c.isArray()) return c.getComponentType().getSimpleName() + "[" + java.lang.reflect.Array.getLength(o) + "]";
        if (depth <= 0) return c.getSimpleName();
        StringBuilder sb = new StringBuilder(c.getSimpleName()).append('{');
        try {
            for (Class<?> k = c; k != null && k != Object.class; k = k.getSuperclass()) {
                for (Field f : k.getDeclaredFields()) {
                    if (Modifier.isStatic(f.getModifiers())) continue;
                    f.setAccessible(true);
                    sb.append(f.getName()).append('=').append(dumpDeep(f.get(o), depth - 1)).append(' ');
                }
            }
            for (java.lang.reflect.Method m : c.getMethods()) {
                String n = m.getName();
                if (m.getParameterTypes().length != 0 || m.getDeclaringClass() == Object.class) continue;
                if (!(n.startsWith("get") || n.startsWith("is")) || n.equals("getClass")) continue;
                sb.append(n).append("()=").append(dumpDeep(m.invoke(o), depth - 1)).append(' ');
            }
        } catch (Throwable t) {
            sb.append("(not readable: ").append(t).append(')');
        }
        return sb.toString().trim() + '}';
    }

    /** All public instance fields of o as name=value (for Sony objects whose field types are not confirmed). */
    static String dumpFields(Object o) {
        if (o == null) return "info=null";
        StringBuilder sb = new StringBuilder();
        try {
            for (Field f : o.getClass().getFields()) {
                if (Modifier.isStatic(f.getModifiers())) continue;
                sb.append(f.getName()).append('=').append(f.get(o)).append(' ');
            }
        } catch (Throwable t) {
            sb.append("(fields not readable: ").append(t).append(')');
        }
        return sb.toString().trim();
    }
}
