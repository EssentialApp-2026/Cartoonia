package it.essentialapp.zonebreakeven;

import android.app.AlarmManager;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Build;

import java.time.Instant;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/** Aggiorna il conto demo, manda gli avvisi e programma il controllo successivo. */
public class Core {
    static final String CH = "orotrend_1"; static final double START = 250;

    static SharedPreferences sp(Context c) { return c.getSharedPreferences("zb", Context.MODE_PRIVATE); }
    static long now() { return System.currentTimeMillis() / 1000; }
    static long from(Context c) {
        long f = sp(c).getLong("from", 0);
        if (f == 0) { f = now(); sp(c).edit().putLong("from", f).apply(); }
        return f;
    }
    static synchronized void setFrom(Context c, long f) {
        sp(c).edit().putLong("from", Math.max(Data.FLOOR + Data.HISTORY, Math.min(f, now()))).putBoolean("mute", true).remove("seen").putBoolean("muteE", true).remove("seenE").apply();
    }

    @SuppressWarnings("unchecked")
    static synchronized String trend(Context c) throws Exception {
        long f = from(c); List<Trend.Bar>[] d = new List[Data.TREND.length];
        for (int i = 0; i < d.length; i++) d[i] = Data.m30(c, Data.TREND[i], f);
        Trend.Result r = Trend.run(d, f, START); long n = now();
        for (Trend.Event e : fresh(c, r, n, "")) if (sp(c).getBoolean("alerts", true)) say(c, e, n);
        return Trend.json(r, f, n, eur(c));
    }

    /** OroTrend per MT4 (ETHUSD): stesso giorno d'inizio, conto demo separato. Un segnale fresco fa partire l'apertura automatica, se accesa. */
    static synchronized String eth(Context c) throws Exception {
        long f = from(c); List<Trend.Bar> d = Data.m30(c, "ETHUSDT", f); Eth.Plan p = new Eth.Plan();
        Trend.Result r = Eth.run(d, f, START, p); long n = now(); double eur = eur(c); boolean go = false;
        for (Trend.Event e : fresh(c, r, n, "E")) {
            if (e.type == Trend.Event.OPEN && n - e.t <= Auto.MAX_AGE) { Auto.signal(c, e.t, e.price, e.price - e.trade.sl0); go = true; }
            if (sp(c).getBoolean("alerts", true)) sayEth(c, e, n, eur);
        }
        if (go) Auto.tryStart(c);
        return Eth.json(r, p, f, n, eur);
    }
    static void sayEth(Context c, Trend.Event e, long n, double eur) {
        String t, x;
        if (e.type == Trend.Event.OPEN) {
            double stop = e.price - e.trade.sl0, l = Eth.lots(sp(c).getFloat("saldo", 250), eur, e.price, stop);
            t = "🟢 ETHUSD: BUY"; x = "Prezzo " + p(e.price) + ", stop " + p(e.trade.sl0) + ", obiettivo " + p(Eth.target(e.trade)) + (l > 0 ? ", " + p(l) + " lotti" : "") + "."
                    + (sp(c).getInt("mode", 0) == 0 ? "" : "\nSblocca il telefono entro un'ora: preparo l'ordine su MT4.");
        } else if (e.type == Trend.Event.CLOSE) { t = (e.pnl >= 0 ? "✅" : "❌") + " ETHUSD: conto demo ha chiuso"; x = "Uscita " + p(e.price) + ", risultato " + (e.pnl >= 0 ? "+" : "−") + p(Math.abs(e.pnl)) + " € netti.";
        } else { t = "⛔ Conto demo ETH bloccato"; x = "Calo oltre il 25% dal massimo: nessun nuovo acquisto."; }
        if (n - e.t > 3600) { t = "⏰ In ritardo · " + t; x = "È successo il " + hm(e.t) + ": non inseguirlo.\n" + x; }
        push(c, 800000 + (int) (e.t / 1800 % 10000) * 10 + e.type, t, x);
    }
    private static final Object LOG = new Object();                          // non il blocco di Core: chi scarica i prezzi non deve fermare la schermata
    static void log(Context c, String s) {
        synchronized (LOG) { String o = hm(now()) + "  " + s + "\n" + sp(c).getString("log", ""); sp(c).edit().putString("log", o.length() > 3000 ? o.substring(0, 3000) : o).apply(); }
    }

    /** Dollari per un euro: serve solo per la stima dei lotti. Senza rete usa l'ultimo valore, o 1 (stima piu' piccola). */
    static double eur(Context c) {
        SharedPreferences s = sp(c); double v = s.getFloat("eur", 1f);
        if (now() - s.getLong("eurT", 0) < 3600) return v;
        try {
            List<Trend.Bar> b = Data.klines("EURUSDT", "1h", 0, 1); double x = b.get(b.size() - 1).c;
            if (x > 0.7 && x < 1.8) { v = x; s.edit().putFloat("eur", (float) x).putLong("eurT", now()).apply(); }
        } catch (Exception ignored) { }
        return v;
    }

    /** Ogni evento viene avvisato una volta sola; quelli del passato (nuova data d'inizio) mai. */
    static List<Trend.Event> fresh(Context c, Trend.Result r, long n, String key) {
        Set<String> seen = new HashSet<>(sp(c).getStringSet("seen" + key, new HashSet<>())), keep = new HashSet<>();
        boolean mute = sp(c).getBoolean("mute" + key, false); List<Trend.Event> fresh = new ArrayList<>();
        for (Trend.Event e : r.events) {
            if (n - e.t > 10 * 86400L) continue;
            String k = e.type + "_" + e.leg + "_" + e.t; keep.add(k);
            if (!mute && !seen.contains(k)) fresh.add(e);
        }
        sp(c).edit().putStringSet("seen" + key, keep).putBoolean("mute" + key, false).apply();
        return fresh.subList(Math.max(0, fresh.size() - 4), fresh.size());
    }

    static String p(double v) { return String.format(Locale.ITALY, "%.2f", v); }
    static String hm(long t) { return Instant.ofEpochSecond(t).atZone(Trend.ROME).format(DateTimeFormatter.ofPattern("dd/MM HH:mm")); }

    static void say(Context c, Trend.Event e, long n) {
        Trend.Leg L = Trend.LEGS[e.leg]; boolean late = n - e.t > 2700; String t, x;
        if (e.type == Trend.Event.SIGNAL) {
            t = "🟡 " + L.name + ": segnale BUY";
            x = Trend.session(n) ? "Chiusura sopra il massimo di 150 candele. Il conto demo compra adesso." : "Chiusura sopra il massimo di 150 candele. Il conto demo compra alla prossima apertura della borsa USA (" + hm(Trend.nextOpen(n)) + ").";
        } else if (e.type == Trend.Event.OPEN) {
            double pct = (e.price - e.trade.sl0) / e.price * 100;
            t = "🟢 " + L.name + ": conto demo ha comprato";
            x = "Prezzo " + p(e.price) + ", stop " + p(e.trade.sl0) + " (−" + p(pct) + "%).\nPer copiarlo in demo su MT5: BUY " + L.etf + ", circa " + p(e.notional * eur(c) / (L.ratio * e.price)) + " lotti, stop " + p(pct) + "% sotto il prezzo.";
        } else if (e.type == Trend.Event.CLOSE) {
            t = (e.pnl >= 0 ? "✅ " : "❌ ") + L.name + ": conto demo ha chiuso"; x = "Uscita " + p(e.price) + ", risultato " + (e.pnl >= 0 ? "+" : "−") + p(Math.abs(e.pnl)) + " € netti (costi e tasse compresi)." + (e.trade.gap ? "\nIl prezzo ha saltato lo stop." : "");
        } else { t = "⛔ Conto demo bloccato"; x = "Calo oltre il 35% dal massimo: nessun nuovo acquisto."; }
        if (late) { t = "⏰ In ritardo · " + t; x += "\nÈ successo il " + hm(e.t) + ": non inseguirlo."; }
        push(c, (int) (e.t / 1800 % 70000) * 10 + e.type * 2 + e.leg, t, x);
    }
    static void push(Context c, int id, String t, String x) {
        channel(c); NotificationManager m = c.getSystemService(NotificationManager.class); if (m == null) return;
        m.notify(id, new Notification.Builder(c, CH).setSmallIcon(R.drawable.ic_stat).setContentTitle(t).setContentText(x)
                .setStyle(new Notification.BigTextStyle().bigText(x)).setAutoCancel(true)
                .setContentIntent(PendingIntent.getActivity(c, 0, new Intent(c, MainActivity.class), PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT)).build());
    }
    static void channel(Context c) {
        NotificationManager m = c.getSystemService(NotificationManager.class); if (m == null) return;
        NotificationChannel h = new NotificationChannel(CH, "Avvisi OroTrend", NotificationManager.IMPORTANCE_HIGH); h.enableVibration(true); m.createNotificationChannel(h);
    }

    /** Prossimo controllo: 25 secondi dopo ogni mezz'ora, oppure tra "retry" minuti se la rete non rispondeva. */
    static void schedule(Context c, int retry) {
        AlarmManager a = c.getSystemService(AlarmManager.class); if (a == null) return;
        long n = System.currentTimeMillis(), at = retry > 0 ? n + retry * 60_000L : (n / 1_800_000L + 1) * 1_800_000L + 25_000L;
        PendingIntent p = PendingIntent.getBroadcast(c, 1, new Intent(c, Check.class).putExtra("retry", retry), PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        try {
            if (Build.VERSION.SDK_INT < 31 || a.canScheduleExactAlarms()) { a.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, p); return; }
        } catch (SecurityException ignored) { }
        a.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, p);
    }
}
