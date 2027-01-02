package dev.pgrazor.root;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.util.Log;

/** Restarts the auto-inject watchdog after a reboot when the user left it enabled. */
public final class BootReceiver extends BroadcastReceiver {
    @Override public void onReceive(Context context, Intent intent) {
        if (!Intent.ACTION_BOOT_COMPLETED.equals(intent.getAction())) return;
        if (AutoInjectService.isEnabled(context)) {
            Log.i("PGRazorAutoInject", "Boot completed; restarting the watchdog");
            AutoInjectService.start(context);
        }
    }
}