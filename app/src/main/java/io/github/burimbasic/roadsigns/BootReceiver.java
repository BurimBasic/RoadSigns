package io.github.burimbasic.roadsigns;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.util.Log;

public final class BootReceiver extends BroadcastReceiver {
    @Override public void onReceive(Context context, Intent intent) {
        String action = intent.getAction();
        boolean updated = Intent.ACTION_MY_PACKAGE_REPLACED.equals(action);
        boolean startAtBoot = Intent.ACTION_BOOT_COMPLETED.equals(action)
                && context.getSharedPreferences(OverlayService.PREFS, 0).getBoolean("boot", false);
        if (!updated && !startAtBoot) return;
        try {
            OverlayService.startIfEnabled(context);
        } catch (RuntimeException e) {
            Log.w("RoadSigns", "Overlay could not start in the background", e);
        }
    }
}
