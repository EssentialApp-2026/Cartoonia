package it.essentialapp.oromicro;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/** Sveglia ogni 15 minuti e all'avvio del telefono: se il motore deve essere acceso ma e' fermo, lo riavvia. */
public class Watchdog extends BroadcastReceiver {
    @Override
    public void onReceive(Context c, Intent intent) {
        if (!new Store(c).enabled()) return;
        boolean stale = System.currentTimeMillis() - OroService.lastLoop > 3 * 60_000L;
        if (!OroService.running || stale) {
            try { OroService.start(c); } catch (Exception ignored) { }
        } else {
            OroService.scheduleWatchdog(c);
        }
    }
}
