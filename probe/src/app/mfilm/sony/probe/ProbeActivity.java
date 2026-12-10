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
 * so we learn the real key codes of this body.
 */
public class ProbeActivity extends Activity {
    private static final int SC_DELETE = 595;
    private static final int SC_SK2 = 513;
    // Scancode 229 (SK1) is MENU on PMCA bodies (PMCADemo). It is only logged, not
    // used for exit, because the test guide asks the user to press MENU mid-run.
    private static final int MAX_LINES = 14;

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
                            status.setText("DONE. Report in MFILM/PROBE.TXT. Trash button = exit");
                            // Let the screen sleep and the camera power off again so a
                            // body left on the table does not drain its battery.
                            getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
                            setAutoPowerOff(true);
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
        setAutoPowerOff(done);
    }

    @Override
    protected void onPause() {
        setAutoPowerOff(true);
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        if (runner != null) runner.cancel();
        if (report != null) report.close();
        super.onDestroy();
    }

    @Override
    public boolean onKeyDown(int keyCode, KeyEvent event) {
        int sc = event.getScanCode();
        if (report != null) report.line("key down: keyCode=" + keyCode + " scanCode=" + sc);
        if (sc == SC_DELETE || sc == SC_SK2 || keyCode == KeyEvent.KEYCODE_BACK) {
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

    private void addLine(String line) {
        lines.add(line);
        while (lines.size() > MAX_LINES) lines.removeFirst();
        StringBuilder sb = new StringBuilder();
        for (String l : lines) sb.append(l).append('\n');
        log.setText(sb.toString());
        String trimmed = line.length() > 11 ? line.substring(11) : line;
        if (trimmed.startsWith("== ")) status.setText("Probing: " + trimmed.substring(3));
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
