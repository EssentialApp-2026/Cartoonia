package it.essentialapp.zonebreakeven;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.os.PowerManager;

/** Controllo in background: ogni mezz'ora, all'accensione e dopo un aggiornamento. */
public class Check extends BroadcastReceiver {
    @Override public void onReceive(Context ctx, Intent in) {
        final Context c = ctx.getApplicationContext(); final int retry = in.getIntExtra("retry", 0);
        Core.schedule(c, 0);                                               // prima di tutto: la catena non si deve spezzare
        PowerManager pm = c.getSystemService(PowerManager.class);
        final PowerManager.WakeLock w = pm == null ? null : pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "ZoneBreakeven:check");
        if (w != null) w.acquire(50_000);
        final PendingResult r = goAsync();
        new Thread(() -> {
            try {
                Throwable bad = null;
                try { Core.trend(c); } catch (Throwable e) { bad = e; }
                Core.eth(c);
                if (bad != null) throw bad;
            } catch (Throwable e) { if (retry < 8) Core.schedule(c, retry == 0 ? 2 : retry * 2); }
            finally { if (w != null && w.isHeld()) w.release(); r.finish(); }
        }).start();
    }
}
