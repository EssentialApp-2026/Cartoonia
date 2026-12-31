package it.essentialapp.copiamt4;

import android.app.KeyguardManager;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.PowerManager;

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;

/** Riceve gli ordini del VPS, scarta doppioni e ordini vecchi, e fa partire l'apertura quando il telefono e' sbloccato. */
public class Gate {
    static final int OFF = 0, TEST = 1, REAL = 2; static final long MAX_AGE = 3600; static final String CH = "copia_1";

    static SharedPreferences sp(Context c) { return c.getSharedPreferences("copia", Context.MODE_PRIVATE); }
    static long now() { return System.currentTimeMillis() / 1000; }
    static String hm(long t) { return Instant.ofEpochSecond(t).atZone(ZoneId.systemDefault()).format(DateTimeFormatter.ofPattern("dd/MM HH:mm")); }

    static synchronized void message(Context c, String app, String text, long t) {
        SharedPreferences s = sp(c); String one = text.replaceAll("[0-9]{6,}", "…").trim();
        s.edit().putString("last", app + " · " + (one.length() > 300 ? one.substring(0, 300) : one)).putLong("lastT", t).apply();
        for (Sig g : Sig.parse(text, t)) {
            long prev = s.getLong("seen_" + g.module, 0); if (Math.abs(t - prev) < Sig.cooldown(g.module)) continue;          // doppione (VPS + PC) o stessa notifica riletta
            s.edit().putLong("seen_" + g.module, t).commit();
            String what = (g.dir > 0 ? "BUY" : "SELL") + " EURUSD · " + g.module;
            log(c, "VPS: " + what + " a " + Flow.f5(g.entry) + ", " + Flow.f2(g.vpsLots) + " lotti");
            int mode = s.getInt("mode", OFF);
            if (mode == OFF) { push(c, 1, "📩 Ordine dal VPS: " + what, "Copia automatica spenta: non apro nulla su MT4."); continue; }
            if (now() - t > MAX_AGE) { say(c, 1, "⏱ Ordine del VPS troppo vecchio", what + ": è di oltre un'ora fa, non lo copio."); continue; }
            String k = "p" + (g.module.equals("EA_EMA") ? 1 : 0);
            s.edit().putLong(k + "t", t).putInt(k + "d", g.dir).putFloat(k + "e", (float) g.entry).putString(k + "m", g.module).commit();
            if (locked(c)) push(c, 1, "🔔 Sblocca il telefono: " + what, "Appena sblocchi apro MT4 e copio l'ordine. Vale un'ora.");
            tryStart(c);
        }
    }
    static boolean locked(Context c) {
        PowerManager p = c.getSystemService(PowerManager.class); KeyguardManager k = c.getSystemService(KeyguardManager.class);
        return p == null || !p.isInteractive() || (k != null && k.isKeyguardLocked());
    }
    static synchronized void tryStart(Context c) {
        SharedPreferences s = sp(c); if (Mt4.busy || locked(c)) return; int mode = s.getInt("mode", OFF);
        for (int i = 0; i < 2; i++) {
            String k = "p" + i; long t = s.getLong(k + "t", 0); if (t == 0) continue;
            Sig g = new Sig(); g.t = t; g.dir = s.getInt(k + "d", 0); g.entry = s.getFloat(k + "e", 0); g.module = s.getString(k + "m", "");
            s.edit().remove(k + "t").commit();                                                                               // un solo tentativo per ordine
            if (mode == OFF || g.dir == 0) continue;
            if (now() - t > MAX_AGE) { say(c, 1, "⏱ Ordine non copiato", "È passata più di un'ora dall'ordine del VPS: non entro in ritardo."); continue; }
            Mt4 m = Mt4.instance; if (m == null) { say(c, 1, "⚠ Ordine non copiato", "Il permesso Accessibilità è spento: apri Copia MT4."); continue; }
            Mt4.busy = true; NotificationManager n = c.getSystemService(NotificationManager.class); if (n != null) n.cancel(1);
            m.go(g, mode == REAL); m.later(() -> tryStart(c), 100_000); return;                                              // poi eventualmente l'altro modulo
        }
    }
    /** Prova: tutto come un ordine vero, ma senza premere Compra o Vendi. */
    static synchronized String test(Context c, int dir) {
        Mt4 m = Mt4.instance; if (m == null) return "Prima attiva il permesso Accessibilità."; if (Mt4.busy) return "C'è già un'operazione in corso.";
        Sig g = new Sig(); g.dir = dir; g.module = "PROVA"; g.t = now(); g.entry = 1.06; Mt4.busy = true; m.go(g, false); return "";
    }

    static void log(Context c, String x) {
        SharedPreferences s = sp(c); String[] o = s.getString("log", "").split("\n"); StringBuilder b = new StringBuilder(hm(now()) + "  " + x.replace('\n', ' '));
        for (int i = 0; i < Math.min(39, o.length); i++) if (!o[i].isEmpty()) b.append('\n').append(o[i]);
        s.edit().putString("log", b.toString()).apply();
    }
    static void say(Context c, int id, String t, String x) { log(c, t + " — " + x); push(c, id, t, x); }
    static void push(Context c, int id, String t, String x) {
        NotificationManager m = c.getSystemService(NotificationManager.class); if (m == null) return;
        NotificationChannel h = new NotificationChannel(CH, "Ordini", NotificationManager.IMPORTANCE_HIGH); h.enableVibration(true); m.createNotificationChannel(h);
        m.notify(id, new Notification.Builder(c, CH).setSmallIcon(R.drawable.ic_stat).setContentTitle(t).setContentText(x).setStyle(new Notification.BigTextStyle().bigText(x)).setAutoCancel(true)
                .setContentIntent(PendingIntent.getActivity(c, 0, new Intent(c, MainActivity.class), PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT)).build());
    }
}
