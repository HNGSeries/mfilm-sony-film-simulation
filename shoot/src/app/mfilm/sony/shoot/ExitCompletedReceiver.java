package app.mfilm.sony.shoot;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/**
 * The camera broadcasts ExitCompleted when the user leaves the app; Sony's apps
 * (and PMCADemo, MIT, ma1co) kill the process so nothing keeps running.
 * The camera is released in onPause before this arrives.
 */
public class ExitCompletedReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context context, Intent intent) {
        android.os.Process.killProcess(android.os.Process.myPid());
    }
}
