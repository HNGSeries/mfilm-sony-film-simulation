package app.mfilm.sony.app;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/**
 * Reused from shoot probe 0.2.x (matches Sony apps and PMCADemo, MIT, ma1co).
 * Sony cameras broadcast ExitCompleted when leaving an app; killing the process ensures
 * the next launch starts with a clean 24 MB heap (verified across 5/5 launches in phase 1b).
 */
public class ExitCompletedReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context context, Intent intent) {
        android.os.Process.killProcess(android.os.Process.myPid());
    }
}
