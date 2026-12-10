package app.mfilm.sony.probe;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.os.Bundle;
import android.os.Environment;
import android.os.Handler;
import android.util.DisplayMetrics;
import android.view.KeyEvent;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.io.File;
import java.util.LinkedList;

/**
 * One screen: a status line, the last lines of the report, and the developed
 * preview. All text is English because the camera font may lack Thai glyphs.
 * Keys: trash (Delete) / Back exits; pressed mid-run it stops the probe first
 * (temp files are cleaned up) and then exits. Every key press is written to the report
 * so we learn the real key codes of this body. After the probe a guided key test
 * asks for one button at a time and tags each code with that button's name.
 */
public class ProbeActivity extends Activity {
    private static final int SC_DELETE = 595;
    private static final int SC_SK2 = 513;
    // MENU is only logged, never used for exit (the key test asks for it).
    // On the a5000 (probe 0.1.0) MENU arrived as keyCode 82, scanCode 514.
    private static final int MAX_LINES = 14;
    /** Guided key test shown after DONE: {id written to the report, prompt on screen}. */
    private static final String[][] KEY_PROMPTS = {
        {"WHEEL_UP", "Press the TOP edge of the control wheel"},
        {"WHEEL_DOWN", "Press the BOTTOM edge of the control wheel"},
        {"WHEEL_LEFT", "Press the LEFT edge of the control wheel"},
        {"WHEEL_RIGHT", "Press the RIGHT edge of the control wheel"},
        {"WHEEL_CENTER", "Press the CENTER button"},
        {"WHEEL_CW", "Turn the control wheel CLOCKWISE 1 click"},
        {"WHEEL_CCW", "Turn the control wheel ANTI-CLOCKWISE 1 click"},
        {"MENU", "Press MENU"},
        {"SHUTTER_HALF", "HALF-press the shutter, then let go"},
        {"SHUTTER_FULL", "FULLY press the shutter, then let go"},
        {"ZOOM_T", "Push the zoom lever to T"},
        {"ZOOM_W", "Push the zoom lever to W"},
        {"MOVIE", "Press the MOVIE (red) button"},
        {"PLAYBACK", "Press PLAYBACK (may leave the app: that is OK)"},
    };
    /** Time with no key before a prompt is skipped, and quiet time that ends a prompt. */
    private static final long KEY_TIMEOUT_MS = 15000;
    private static final long KEY_QUIET_MS = 1500;

    private final Handler ui = new Handler();
    private final LinkedList<String> lines = new LinkedList<String>();
    private TextView status;
    private TextView log;
    private ImageView preview;
    private Bitmap shown;
    private Report report;
    private ProbeRunner runner;
    private Thread worker;
    /** UI thread only. True once the worker's end-of-run message has been handled. */
    private boolean done;
    /** UI thread only. Set when the user asked to exit while the probe was running. */
    private boolean exitWhenDone;
    /** UI thread only. Index into KEY_PROMPTS; -1 before the key test starts. */
    private int keyIndex = -1;
    /** UI thread only. True when the key test is over (or skipped) and the app is idle. */
    private boolean idle;
    /** UI thread only. True once a key arrived for the current prompt. */
    private boolean gotKey;
    private final Runnable nextPrompt = new Runnable() {
        public void run() {
            if (!gotKey) report.line("KEY " + KEY_PROMPTS[keyIndex][0] + ": no key in " + KEY_TIMEOUT_MS / 1000 + " s");
            keyIndex++;
            showPrompt();
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.HORIZONTAL);
        root.setBackgroundColor(Color.BLACK);

        LinearLayout left = new LinearLayout(this);
        left.setOrientation(LinearLayout.VERTICAL);
        status = new TextView(this);
        status.setTextColor(Color.YELLOW);
        status.setTextSize(14);
        status.setText("M-Film probe: starting...");
        log = new TextView(this);
        log.setTextColor(Color.WHITE);
        log.setTextSize(10);
        left.addView(status, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.FILL_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));
        left.addView(log, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.FILL_PARENT, 0, 1f));

        preview = new ImageView(this);
        preview.setScaleType(ImageView.ScaleType.FIT_CENTER);
        preview.setBackgroundColor(Color.DKGRAY);

        root.addView(left, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.FILL_PARENT, 1f));
        root.addView(preview, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.FILL_PARENT, 1f));
        setContentView(root);

        final File outDir = new File(Environment.getExternalStorageDirectory(), "MFILM");
        report = new Report(new Report.Listener() {
            public void onLine(final String line) {
                ui.post(new Runnable() {
                    public void run() {
                        addLine(line);
                    }
                });
            }
        });
        report.open(new File(outDir, "PROBE.TXT"));

        DisplayMetrics dm = new DisplayMetrics();
        getWindowManager().getDefaultDisplay().getMetrics(dm);
        report.line("display: " + dm.widthPixels + "x" + dm.heightPixels + " density=" + dm.density
                + " dpi=" + dm.densityDpi);

        final ProbeRunner runner = this.runner = new ProbeRunner(this, report, outDir, new ProbeRunner.PreviewListener() {
            public void onPreview(final Bitmap bmp) {
                ui.post(new Runnable() {
                    public void run() {
                        showPreview(bmp);
                    }
                });
            }
        });
        worker = new Thread(new Runnable() {
            public void run() {
                try {
                    runner.runAll();
                } catch (Throwable t) {
                    report.line("FATAL " + t);
                }
                ui.post(new Runnable() {
                    public void run() {
                        done = true;
                        if (exitWhenDone) {
                            finish();
                        } else {
                            report.line("== key test (" + KEY_PROMPTS.length + " prompts)");
                            keyIndex = 0;
                            showPrompt();
                        }
                    }
                });
            }
        }, "mfilm-probe");
        worker.setPriority(Thread.NORM_PRIORITY - 1);
        worker.start();
    }

    @Override
    protected void onResume() {
        super.onResume();
        notifyAppInfo();
        setAutoPowerOff(idle);
    }

    @Override
    protected void onPause() {
        setAutoPowerOff(true);
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        ui.removeCallbacks(nextPrompt);
        if (runner != null) runner.cancel();
        if (report != null) report.close();
        super.onDestroy();
    }

    @Override
    public boolean onKeyDown(int keyCode, KeyEvent event) {
        int sc = event.getScanCode();
        boolean exitKey = sc == SC_DELETE || sc == SC_SK2 || keyCode == KeyEvent.KEYCODE_BACK;
        boolean inKeyTest = keyIndex >= 0 && keyIndex < KEY_PROMPTS.length;
        if (report != null) {
            String tag = inKeyTest && !exitKey ? "KEY " + KEY_PROMPTS[keyIndex][0] : "key down";
            report.line(tag + ": keyCode=" + keyCode + " scanCode=" + sc + " repeat=" + event.getRepeatCount());
        }
        if (inKeyTest && !exitKey) {
            // One prompt may send several codes (a wheel click, a two-stage
            // shutter), so move on only after KEY_QUIET_MS without keys.
            gotKey = true;
            ui.removeCallbacks(nextPrompt);
            ui.postDelayed(nextPrompt, KEY_QUIET_MS);
            return true;
        }
        if (exitKey) {
            return true;
        }
        return super.onKeyDown(keyCode, event);
    }

    @Override
    public boolean onKeyUp(int keyCode, KeyEvent event) {
        int sc = event.getScanCode();
        if (sc == SC_DELETE || sc == SC_SK2 || keyCode == KeyEvent.KEYCODE_BACK) {
            if (worker != null && !done) {
                // Stop at the next check (at most one image row), clean up temp
                // files, then the worker's end-of-run message calls finish().
                if (!exitWhenDone) {
                    exitWhenDone = true;
                    runner.cancel();
                    status.setText("Stopping...");
                }
                return true;
            }
            finish();
            return true;
        }
        return super.onKeyUp(keyCode, event);
    }

    /** Shows prompt keyIndex, or ends the key test and lets the camera sleep. */
    private void showPrompt() {
        if (keyIndex >= KEY_PROMPTS.length) {
            report.line("key test done. Press the trash button to exit.");
            status.setText("ALL DONE. Copy MFILM folder. Trash button = exit");
            idle = true;
            // Let the screen sleep and the camera power off again so a body
            // left on the table does not drain its battery.
            getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
            setAutoPowerOff(true);
            return;
        }
        gotKey = false;
        status.setText("KEY TEST " + (keyIndex + 1) + "/" + KEY_PROMPTS.length + ": "
                + KEY_PROMPTS[keyIndex][1] + "   (wait " + KEY_TIMEOUT_MS / 1000 + " s to skip, trash = exit)");
        ui.removeCallbacks(nextPrompt);
        ui.postDelayed(nextPrompt, KEY_TIMEOUT_MS);
    }

    private void addLine(String line) {
        lines.add(line);
        while (lines.size() > MAX_LINES) lines.removeFirst();
        StringBuilder sb = new StringBuilder();
        for (String l : lines) sb.append(l).append('\n');
        log.setText(sb.toString());
        String trimmed = line.length() > 11 ? line.substring(11) : line;
        // Report lines arrive via ui.post, so they can land after a key prompt is
        // shown; only the probe steps (before the key test) may change the status.
        if (keyIndex < 0 && trimmed.startsWith("== ")) status.setText("Probing: " + trimmed.substring(3));
    }

    private void showPreview(Bitmap bmp) {
        preview.setImageBitmap(bmp);
        if (shown != null && shown != bmp) shown.recycle();
        shown = bmp;
    }

    /** Tells the camera which app is in front (needed for keys and exit on Sony bodies). */
    private void notifyAppInfo() {
        Intent intent = new Intent("com.android.server.DAConnectionManagerService.AppInfoReceive");
        intent.putExtra("package_name", getComponentName().getPackageName());
        intent.putExtra("class_name", getComponentName().getClassName());
        sendBroadcast(intent);
    }

    /** Stops the camera from powering off while the probe runs. */
    private void setAutoPowerOff(boolean enable) {
        Intent intent = new Intent("com.android.server.DAConnectionManagerService.apo");
        intent.putExtra("apo_info", enable ? "APO/NORMAL" : "APO/NO");
        sendBroadcast(intent);
    }
}
