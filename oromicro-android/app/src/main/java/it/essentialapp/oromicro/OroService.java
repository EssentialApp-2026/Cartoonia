package it.essentialapp.oromicro;

import android.app.AlarmManager;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.media.AudioAttributes;
import android.media.RingtoneManager;
import android.net.wifi.WifiManager;
import android.os.Build;
import android.os.IBinder;
import android.os.PowerManager;
import android.os.SystemClock;

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Servizio sempre attivo: legge i prezzi, fa girare il motore OroMicro e manda gli avvisi.
 * Resta acceso in background (servizio in primo piano + wake lock) e si riavvia da solo
 * (START_STICKY, sveglia ogni 15 minuti, avvio del telefono).
 */
public class OroService extends Service {
    static final String CH_RUN = "oro_attivo", CH_SIG = "oro_segnali_v1";
    static final int ID = 1;
    static volatile boolean running = false;
    static volatile long lastLoop = 0;

    /** Fotografia per il grafico (letta dalla schermata). */
    static class Snapshot {
        List<Engine.Bar> m5 = new ArrayList<>(), m15 = new ArrayList<>();
        double[] rangeHi = new double[2], rangeLo = new double[2];
        boolean[] rangeOk = new boolean[2];
        long dayStart;
        Engine.Position[] open = new Engine.Position[2];
        Engine.MercView merc;
        int trend; double sma, d1Close, price;
        long t;
    }
    static volatile Snapshot snap = null;
    static int alertId = 1000;

    private PowerManager.WakeLock wakeLock;
    private WifiManager.WifiLock wifiLock;
    private Thread worker;
    private volatile boolean stop = false;

    private final Engine engine = new Engine();
    private final DataSource ds = new DataSource();
    private Store st;
    private List<Engine.Bar> m15 = new ArrayList<>(), d1 = new ArrayList<>();
    private long m15At = 0, d1At = 0, lastM5Fetch = 0;
    private int errors = 0;

    static final ZoneId ROME = ZoneId.of("Europe/Rome");
    static final DateTimeFormatter HM = DateTimeFormatter.ofPattern("dd/MM HH:mm", Locale.ITALY);

    // ------------------------------------------------------------------
    public static void start(Context c) {
        Intent i = new Intent(c, OroService.class);
        if (Build.VERSION.SDK_INT >= 26) c.startForegroundService(i); else c.startService(i);
        scheduleWatchdog(c);
    }

    public static void stopAll(Context c) {
        c.stopService(new Intent(c, OroService.class));
        AlarmManager am = c.getSystemService(AlarmManager.class);
        if (am != null) am.cancel(watchdogIntent(c));
    }

    static PendingIntent watchdogIntent(Context c) {
        Intent i = new Intent(c, Watchdog.class);
        return PendingIntent.getBroadcast(c, 7, i, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
    }

    static void scheduleWatchdog(Context c) {
        AlarmManager am = c.getSystemService(AlarmManager.class);
        if (am == null) return;
        am.setInexactRepeating(AlarmManager.ELAPSED_REALTIME_WAKEUP, SystemClock.elapsedRealtime() + 15 * 60_000L,
                15 * 60_000L, watchdogIntent(c));
    }

    // ------------------------------------------------------------------
    @Override
    public void onCreate() {
        super.onCreate();
        st = new Store(this);
        channels(this);
        Notification n = ongoing(this, "Avvio…");
        if (Build.VERSION.SDK_INT >= 34) startForeground(ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE);
        else startForeground(ID, n);
        running = true;

        PowerManager pm = (PowerManager) getSystemService(POWER_SERVICE);
        if (pm != null) { wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "OroMicro:motore"); wakeLock.acquire(); }
        WifiManager wm = (WifiManager) getApplicationContext().getSystemService(WIFI_SERVICE);
        if (wm != null) { wifiLock = wm.createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "OroMicro:wifi"); wifiLock.acquire(); }

        st.apply(engine);
        st.loadEngine(engine);
        st.loadWait(engine);
        ds.provider = st.provider(); ds.token = st.token(); ds.oandaLive = st.oandaLive();

        worker = new Thread(this::loop, "OroMicro-loop");
        worker.start();

        android.content.IntentFilter f = new android.content.IntentFilter(Intent.ACTION_USER_PRESENT);
        f.addAction(Intent.ACTION_SCREEN_ON);
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(unlock, f, Context.RECEIVER_EXPORTED); else registerReceiver(unlock, f);
    }

    private final android.content.BroadcastReceiver unlock = new android.content.BroadcastReceiver() {
        @Override public void onReceive(Context c, Intent i) {
            // dopo lo sblocco il telefono impiega un attimo: riprovo un paio di volte
            android.os.Handler hd = new android.os.Handler(android.os.Looper.getMainLooper());
            hd.postDelayed(() -> AutoGate.tryStart(c, "sblocco"), 600);
            hd.postDelayed(() -> AutoGate.tryStart(c, "sblocco"), 2500);
        }
    };

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (worker == null || !worker.isAlive()) { stop = false; worker = new Thread(this::loop, "OroMicro-loop"); worker.start(); }
        return START_STICKY;
    }

    @Override
    public void onDestroy() {
        stop = true;
        running = false;
        if (worker != null) worker.interrupt();
        if (wakeLock != null && wakeLock.isHeld()) wakeLock.release();
        if (wifiLock != null && wifiLock.isHeld()) wifiLock.release();
        try { unregisterReceiver(unlock); } catch (Exception ignored) { }
        st.status("Servizio fermo");
        super.onDestroy();
    }

    @Override
    public void onTaskRemoved(Intent rootIntent) {
        // l'app e' stata tolta dalle recenti: il servizio resta, ma per sicurezza riprogrammiamo la sveglia
        scheduleWatchdog(this);
        super.onTaskRemoved(rootIntent);
    }

    @Override
    public IBinder onBind(Intent intent) { return null; }

    // ------------------------------------------------------------------
    private void loop() {
        while (!stop) {
            lastLoop = System.currentTimeMillis();
            long waitMs = 10_000;
            try {
                if (st.token().isEmpty() && st.provider() != DataSource.BINANCE) {
                    status("Manca il token dei prezzi: aprilo nelle impostazioni");
                    waitMs = 30_000;
                } else {
                    waitMs = tick();
                    errors = 0;
                }
                if (st.mt4() && !st.topic().isEmpty()) bridge();
            } catch (Exception ex) {
                errors++;
                status("Errore dati (" + errors + "): " + ex.getMessage());
                if (errors == 6) alert("OroMicro: prezzi non disponibili", "Da circa un minuto non arrivano i prezzi. Controlla internet o il token.", false);
                waitMs = Math.min(60_000, 5_000L * errors);
            }
            try { Thread.sleep(waitMs); } catch (InterruptedException ie) { if (stop) break; }
        }
    }

    /** Un giro: ritorna i millisecondi da attendere prima del prossimo. */
    private long tick() throws Exception {
        long nowMs = System.currentTimeMillis();
        boolean twelve = ds.provider == DataSource.TWELVE;

        // Twelve Data: limiti gratuiti -> chiedo le M5 solo appena chiusa la candela
        if (twelve) {
            long nextClose = ((nowMs / 1000) / 300 + 1) * 300;
            long lastClose = nextClose - 300;
            if (lastM5Fetch / 1000 >= lastClose + 5) return Math.max(5_000, (nextClose + 8) * 1000 - nowMs);
        }

        // M15 ogni minuto (Twelve: ogni 15'), D1 ogni 30 minuti (Twelve: ogni 6 ore)
        if (nowMs - m15At > (twelve ? 14 * 60_000L : 60_000L) || m15.isEmpty()) { m15 = ds.candles("M15", 300).complete; m15At = nowMs; }
        if (nowMs - d1At > (twelve ? 6 * 3600_000L : 30 * 60_000L) || d1.isEmpty()) {
            List<Engine.Bar> raw = ds.candles("D", 90).complete, f = new ArrayList<>();
            for (Engine.Bar b : raw) {
                int dow = Instant.ofEpochSecond(b.t + 3600 * 3).atZone(ROME).getDayOfWeek().getValue();
                if (dow <= 5) f.add(b);
            }
            d1 = f; d1At = nowMs;
        }
        DataSource.Series s5 = ds.candles("M5", 400);
        lastM5Fetch = nowMs;
        List<Engine.Bar> done = s5.complete;
        if (done.isEmpty()) { status("Nessuna candela M5 ricevuta"); return 15_000; }

        long last = st.lastBarT();
        if (last == 0) {   // primo avvio: si parte dalla candela in corso, senza segnali arretrati
            last = s5.current != null ? s5.current.t : done.get(done.size() - 1).t + 300;
            st.lastBarT(last);
            engine.waitInside[0] = engine.waitInside[1] = true;
            engine.waitDay = Instant.ofEpochSecond(last).atZone(ROME).toLocalDate().toString();
            st.saveWait(engine);
            st.log(time(nowMs / 1000) + "  Motore avviato (nessun ingresso finche' il prezzo non rientra nel range)");
        }

        // candele chiuse dopo l'ultimo evento: controllo finale SL/TP e nuova candela
        for (int i = 0; i < done.size(); i++) {
            Engine.Bar b = done.get(i);
            if (b.t < last) continue;
            handle(engine.checkExits(b), nowMs);
            Engine.Bar next = (i + 1 < done.size()) ? done.get(i + 1) : s5.current;
            if (next == null) break;                 // mercato chiuso: aspetto la prossima candela
            List<Engine.Bar> upTo = done.subList(Math.max(0, i - 399), i + 1);
            List<Engine.Bar> m15c = new ArrayList<>();
            for (Engine.Bar x : m15) if (x.t + 900 <= next.t) m15c.add(x);
            double spread = (next == s5.current) ? s5.spread : 0;
            handle(engine.onNewBar(next.t, next.o, spread, upTo, m15c, d1), nowMs);
            last = next.t;
            st.lastBarT(last);
            st.saveWait(engine);
        }
        // candela in corso: SL/TP in tempo reale
        if (s5.current != null && s5.current.t == last) handle(engine.checkExits(s5.current), nowMs);
        st.saveEngine(engine);

        double px = s5.current != null ? s5.current.c : done.get(done.size() - 1).c;
        try { snapshot(done, s5.current, px); } catch (Exception ignored) { }
        String tr = engine.lastTrend > 0 ? "rialzo" : engine.lastTrend < 0 ? "ribasso" : "-";
        String mc = engine.lastMerc > 0 ? "BUY" : engine.lastMerc < 0 ? "SELL" : "neutro";
        status("Oro " + Engine.fmt(px) + "  |  trend " + tr + "  |  MercatiAI " + mc + "\nASIA: " + engine.status[0] + "\nNY: " + engine.status[1]);
        return twelve ? 5_000 : 10_000;
    }

    private void snapshot(List<Engine.Bar> done, Engine.Bar cur, double px) {
        Snapshot sn = new Snapshot();
        int from = Math.max(0, done.size() - 300);
        sn.m5.addAll(done.subList(from, done.size()));
        if (cur != null) sn.m5.add(cur);
        sn.m15.addAll(m15);
        sn.merc = Engine.mercView(m15);
        long nowS = System.currentTimeMillis() / 1000;
        sn.dayStart = Instant.ofEpochSecond(nowS).atZone(ROME).toLocalDate().atStartOfDay(ROME).toEpochSecond();
        for (int s = 0; s < 2; s++) {
            double hi = 0, lo = 0; int n = 0;
            long f = sn.dayStart + Engine.RANGE_FROM[s] * 3600L, t = sn.dayStart + Engine.RANGE_TO[s] * 3600L;
            for (Engine.Bar b : sn.m5) if (b.t >= f && b.t < t) { if (n == 0 || b.h > hi) hi = b.h; if (n == 0 || b.l < lo) lo = b.l; n++; }
            sn.rangeOk[s] = n > 0; sn.rangeHi[s] = hi; sn.rangeLo[s] = lo;
            sn.open[s] = engine.open[s];
        }
        sn.trend = engine.lastTrend; sn.sma = engine.lastSma; sn.d1Close = engine.lastD1Close; sn.price = px; sn.t = nowS;
        snap = sn;
    }

    private boolean offlineWarned = false;

    /** Legge i messaggi dell'EA su MT4 e li trasforma in avvisi. */
    private void bridge() {
        try {
            List<Bridge.Msg> ms = Bridge.poll(st.topic(), st.bridgeLast());
            for (Bridge.Msg m : ms) {
                st.bridgeLast(m.id);
                st.bridgeHB(Math.max(st.bridgeHB(), m.t));
                String side = m.dir > 0 ? "BUY" : "SELL";
                st.bridgeStatus("Ultimo contatto MT4: " + time(m.t) + "\nASIA: " + m.st[0] + "\nNY: " + m.st[1] +
                        (m.on ? "" : "\n(trading dell'EA non attivo)"));
                boolean fresh = Math.abs(System.currentTimeMillis() / 1000 - m.t) < 600;
                if (!fresh || m.type.equals("HB")) continue;
                switch (m.type) {
                    case "OPEN":
                        st.signal(m.dir, m.entry, m.t);
                        st.log(time(m.t) + "  MT4 APERTO " + m.who + " " + side + " " + Engine.fmt(m.entry));
                        alert(this, "🟢 MT4 ha aperto " + side + " ORO · " + m.who, "Entrata " + Engine.fmt(m.entry) + "\nSL " + Engine.fmt(m.sl) + "   TP " + Engine.fmt(m.tp) + "\n" + m.note, true);
                        break;
                    case "SIGNAL":
                        st.signal(m.dir, m.entry, m.t);
                        st.log(time(m.t) + "  MT4 SEGNALE " + m.who + " " + side + " (non aperto: " + m.note + ")");
                        alert(this, "🟡 SEGNALE " + side + " ORO da MT4 · " + m.who,
                                "L'EA non ha aperto: " + m.note + ".\nSe vuoi replicarlo: prezzo ~" + Engine.fmt(m.entry) +
                                "\nSL " + Engine.fmt(m.sl) + "   TP " + Engine.fmt(m.tp) + "\n(su MT4 SL/TP si mettono da soli se apri a mano)", true);
                        break;
                    case "CLOSE":
                        st.log(time(m.t) + "  MT4 CHIUSO " + m.who + " " + side + " (" + m.note + ") " + Engine.fmt(m.exit) + "  " + (m.pnl >= 0 ? "+" : "") + Engine.fmt(m.pnl) + " $/0,01");
                        alert(this, (m.pnl >= 0 ? "✅ " : "❌ ") + "MT4: chiuso " + side + " ORO · " + m.who + " (" + m.note + ")",
                                "Uscita " + Engine.fmt(m.exit) + "   risultato " + (m.pnl >= 0 ? "+" : "") + Engine.fmt(m.pnl) + " $ a 0,01 lotti", false);
                        break;
                    case "SLTP":
                        st.log(time(m.t) + "  MT4 SL/TP automatici " + side + "  SL " + Engine.fmt(m.sl) + "  TP " + Engine.fmt(m.tp));
                        alert(this, "🛡 SL/TP impostati su MT4", side + " a " + Engine.fmt(m.entry) + "\nSL " + Engine.fmt(m.sl) + "   TP " + Engine.fmt(m.tp), false);
                        break;
                }
            }
            if (st.mt4Online()) offlineWarned = false;
            else if (!offlineWarned && marketHours()) {
                offlineWarned = true;
                alert(this, "⚠ MT4 non raggiungibile", "Da oltre 25 minuti il PC non manda dati. Uso i prezzi dell'app finche' MT4 non torna.", false);
            }
        } catch (Exception ex) {
            st.bridgeStatus("Collegamento MT4: errore (" + ex.getMessage() + ")");
        }
    }

    static boolean marketHours() {
        java.time.ZonedDateTime z = Instant.now().atZone(ROME);
        return z.getDayOfWeek().getValue() <= 5 && z.getHour() >= 1 && z.getHour() < 22;
    }

    private void handle(List<Engine.Event> evs, long nowMs) {
        // se MT4 e' collegato, gli avvisi arrivano da MT4: il motore dell'app resta solo per grafico e stato
        if (st.mt4Online()) { for (Engine.Event e : evs) if (e.type == Engine.Event.CLOSE) st.addResult(e.pnl); return; }
        for (Engine.Event e : evs) {
            boolean late = Math.abs(nowMs / 1000 - e.t) > 180;
            String side = e.dir > 0 ? "BUY" : "SELL";
            if (e.type == Engine.Event.OPEN) {
                if (!late) st.signal(e.dir, e.entry, e.t);
                String lots = String.format(Locale.ITALY, "%.2f", st.lots());
                double sd = Math.abs(e.entry - e.sl), td = Math.abs(e.tp - e.entry);
                String dist = e.dir > 0 ? ("SL " + Engine.fmt(sd) + " $ SOTTO il tuo prezzo di entrata\nTP " + Engine.fmt(td) + " $ SOPRA il tuo prezzo di entrata")
                                        : ("SL " + Engine.fmt(sd) + " $ SOPRA il tuo prezzo di entrata\nTP " + Engine.fmt(td) + " $ SOTTO il tuo prezzo di entrata");
                String lv = ds.provider == DataSource.BINANCE ? "\n(prezzo di riferimento PAXG " + Engine.fmt(e.entry) + ")"
                                                               : "\nLivelli: entrata ~" + Engine.fmt(e.entry) + "  SL " + Engine.fmt(e.sl) + "  TP " + Engine.fmt(e.tp);
                String txt = "APRI SUBITO " + side + " su GOLD\n" + dist + lv +
                        "\nLotti consigliati: " + lots + "  (chiudi comunque entro le 22:00)";
                if (late) {
                    st.log(time(e.t) + "  " + Engine.NAME[e.session] + " " + side + " IN RITARDO (non replicare) " + Engine.fmt(e.entry));
                    alert("⚠ Segnale in ritardo: " + side + " ORO " + Engine.NAME[e.session], "Arrivato tardi (telefono senza rete?). Non replicarlo.\n" + txt, false);
                } else {
                    st.log(time(e.t) + "  APRI " + Engine.NAME[e.session] + " " + side + " " + Engine.fmt(e.entry) + "  SL " + Engine.fmt(e.sl) + "  TP " + Engine.fmt(e.tp));
                    alert("🟡 APRI " + side + " ORO · " + Engine.NAME[e.session], txt + (st.autoOn() ? "\n\nSblocca il telefono entro 3 min: apro io su MT4" + (st.autoReal() ? "." : " (in PROVA).") : ""), true);
                    AutoGate.tryStart(this, "avviso");
                }
            } else if (e.type == Engine.Event.CLOSE) {
                st.addResult(e.pnl);
                st.log(time(e.t) + "  CHIUSO " + Engine.NAME[e.session] + " " + side + " (" + e.reason + ") " + Engine.fmt(e.exit) +
                        "  " + (e.pnl >= 0 ? "+" : "") + Engine.fmt(e.pnl) + " $");
                String what = e.reason.equals("22:00") ? "Sono le 22: CHIUDI ORA la posizione " + side + " sul conto reale."
                        : (e.reason.equals("TP") ? "Target raggiunto" : "Stop loss raggiunto") + " (se hai messo SL/TP sul conto reale si chiude da sola).";
                alert((e.pnl >= 0 ? "✅ " : "❌ ") + "Chiuso " + side + " ORO · " + Engine.NAME[e.session] + " (" + e.reason + ")",
                        what + "\nUscita " + Engine.fmt(e.exit) + "   risultato " + (e.pnl >= 0 ? "+" : "") + Engine.fmt(e.pnl) + " $ a 0,01 lotti", e.reason.equals("22:00"));
            }
        }
    }

    static String time(long t) { return Instant.ofEpochSecond(t).atZone(ROME).format(HM); }

    private void status(String text) {
        st.status(text);
        NotificationManager nm = getSystemService(NotificationManager.class);
        if (nm != null && running) nm.notify(ID, ongoing(this, text));
    }

    // ------------------------------------------------------------------
    static void channels(Context c) {
        NotificationManager nm = c.getSystemService(NotificationManager.class);
        if (nm == null) return;
        nm.createNotificationChannel(new NotificationChannel(CH_RUN, "Motore attivo", NotificationManager.IMPORTANCE_LOW));
        NotificationChannel sig = new NotificationChannel(CH_SIG, "Segnali di trading", NotificationManager.IMPORTANCE_HIGH);
        sig.enableVibration(true);
        sig.setVibrationPattern(new long[]{0, 400, 200, 400, 200, 600});
        sig.setSound(RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM),
                new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM).setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build());
        sig.setLockscreenVisibility(Notification.VISIBILITY_PUBLIC);
        sig.setBypassDnd(true);
        nm.createNotificationChannel(sig);
    }

    static PendingIntent openApp(Context c) {
        Intent i = new Intent(c, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_NEW_TASK);
        return PendingIntent.getActivity(c, 0, i, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
    }

    static Notification ongoing(Context c, String text) {
        return new Notification.Builder(c, CH_RUN)
                .setSmallIcon(R.drawable.ic_stat)
                .setContentTitle("OroMicro · motore attivo")
                .setContentText(text)
                .setStyle(new Notification.BigTextStyle().bigText(text))
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setContentIntent(openApp(c))
                .build();
    }

    void alert(String title, String text, boolean urgent) { alert(this, title, text, urgent); }

    static void alert(Context c, String title, String text, boolean urgent) {
        channels(c);
        NotificationManager nm = c.getSystemService(NotificationManager.class);
        if (nm == null) return;
        Notification.Builder b = new Notification.Builder(c, CH_SIG)
                .setSmallIcon(R.drawable.ic_stat)
                .setContentTitle(title)
                .setContentText(text)
                .setStyle(new Notification.BigTextStyle().bigText(text))
                .setAutoCancel(true)
                .setCategory(Notification.CATEGORY_ALARM)
                .setContentIntent(openApp(c));
        if (urgent) b.setFullScreenIntent(openApp(c), true);
        nm.notify(alertId++, b.build());
    }
}
