package io.github.burimbasic.roadsigns;
import android.content.*;

public final class BootReceiver extends BroadcastReceiver {
    @Override public void onReceive(Context c,Intent i) {
        if(Intent.ACTION_BOOT_COMPLETED.equals(i.getAction()) &&
           c.getSharedPreferences(OverlayService.PREFS,0).getBoolean("boot",false)) {
            try { OverlayService.startIfEnabled(c); } catch(RuntimeException ignored) {}
        }
    }
}
