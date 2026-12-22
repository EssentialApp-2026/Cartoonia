package it.essentialapp.oromicro;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.List;

/**
 * Motore OroMicro: stessa logica dell'EA OroMicro.mq4 (MT4).
 * Java puro, senza dipendenze Android: viene testato sul PC con i dati storici.
 *
 * Orari in ora del server ActivTrades = ora italiana (Europe/Rome).
 * Prezzi: candele BID (come i grafici MT4).
 */
public class Engine {

    // ---------------- dati ----------------
    public static class Bar {
        public long t;            // apertura candela, secondi UTC
        public double o, h, l, c;
        public Bar(long t, double o, double h, double l, double c) { this.t = t; this.o = o; this.h = h; this.l = l; this.c = c; }
    }

    public static class Position {
        public int session;       // 0 = ASIA, 1 = NY
        public int dir;           // +1 buy, -1 sell
        public double entry, sl, tp;
        public long openT;        // apertura (secondi UTC)
        public String day;        // giorno (Rome) di apertura
    }

    public static class Event {
        public static final int OPEN = 1, CLOSE = 2, INFO = 3;
        public int type;
        public int session;
        public int dir;
        public double entry, sl, tp, exit, pnl;   // pnl in $ di prezzo (= $ a 0,01 lotti)
        public String reason;     // "TP", "SL", "22:00"
        public long t;
        public String text;
    }

    // ---------------- impostazioni (come gli input dell'EA) ----------------
    public double stopDollars = 25.0;
    public double targetR = 2.0;
    public int maxPerSession = 3;
    public boolean asiaOn = true, nyOn = true;
    public int lastEntryHour = 20;
    public int closeHour = 22;
    public int trendSma = 50;
    public boolean useMercatiAI = true;
    public double costPerTrade = 0.0;   // solo per i test storici
    public ZoneId zone = ZoneId.of("Europe/Rome");

    public static final String[] NAME = {"ASIA", "NY"};
    public static final int[] RANGE_FROM = {1, 9};
    public static final int[] RANGE_TO = {9, 15};

    // ---------------- stato ----------------
    public Position[] open = new Position[2];
    public String countDay = "";
    public int[] countToday = new int[2];
    /** Dopo un primo avvio: niente ingresso finche' il prezzo non torna dentro il range (evita segnali "vecchi"). */
    public boolean[] waitInside = new boolean[2];
    public String waitDay = "";

    // ultimi valori calcolati (per lo schermo)
    public int lastTrend = 0, lastMerc = 0;
    public double lastSma = 0, lastD1Close = 0;
    public double[] rangeHi = new double[2], rangeLo = new double[2];
    public String[] status = {"", ""};

    // ---------------------------------------------------------------------
    /**
     * Controllo SL/TP sulla candela M5 'b' (completa o in corso).
     * Pessimistico come il backtest: se nella stessa candela toccano SL e TP, conta lo SL.
     */
    public List<Event> checkExits(Bar b) {
        List<Event> ev = new ArrayList<>();
        for (int s = 0; s < 2; s++) {
            Position p = open[s];
            if (p == null || b.t + 300 <= p.openT) continue;   // candela precedente all'apertura
            double px = 0; String why = null;
            boolean entryBar = (b.t <= p.openT);
            if (p.dir > 0) {
                if (b.l <= p.sl) { px = entryBar ? p.sl : Math.min(b.o, p.sl); why = "SL"; }
                else if (b.h >= p.tp) { px = entryBar ? p.tp : Math.max(b.o, p.tp); why = "TP"; }
            } else {
                if (b.h >= p.sl) { px = entryBar ? p.sl : Math.max(b.o, p.sl); why = "SL"; }
                else if (b.l <= p.tp) { px = entryBar ? p.tp : Math.min(b.o, p.tp); why = "TP"; }
            }
            if (why != null) ev.add(close(s, px, why, b.t));
        }
        return ev;
    }

    private Event close(int s, double px, String why, long t) {
        Position p = open[s];
        Event e = new Event();
        e.type = Event.CLOSE; e.session = s; e.dir = p.dir; e.entry = p.entry; e.sl = p.sl; e.tp = p.tp;
        e.exit = px; e.pnl = (px - p.entry) * p.dir - costPerTrade; e.reason = why; e.t = t;
        e.text = NAME[s] + " " + (p.dir > 0 ? "BUY" : "SELL") + " chiuso (" + why + ") a " + fmt(px) +
                 "  risultato " + (e.pnl >= 0 ? "+" : "") + fmt(e.pnl) + " $ a 0,01 lotti";
        open[s] = null;
        return e;
    }

    /**
     * Nuova candela M5 aperta all'istante 'now' (secondi UTC) con prezzo di apertura 'openBid'.
     * m5: candele M5 COMPLETE in ordine (l'ultima e' quella appena chiusa).
     * m15: candele M15 COMPLETE. d1: candele D1 COMPLETE (giorni precedenti), senza sabato/domenica.
     * spread: ask - bid attuale (0 nei test).
     */
    public List<Event> onNewBar(long now, double openBid, double spread, List<Bar> m5, List<Bar> m15, List<Bar> d1) {
        List<Event> ev = new ArrayList<>();
        ZonedDateTime zt = Instant.ofEpochSecond(now).atZone(zone);
        int hr = zt.getHour();
        String day = zt.toLocalDate().toString();
        if (!day.equals(countDay)) { countDay = day; countToday[0] = 0; countToday[1] = 0; }

        // 1) chiusura forzata
        if (hr >= closeHour) {
            for (int s = 0; s < 2; s++) {
                if (open[s] != null) {
                    double px = open[s].dir > 0 ? openBid : openBid + spread;
                    ev.add(close(s, px, "22:00", now));
                }
                status[s] = "Giornata chiusa";
            }
            return ev;
        }
        if (m5.isEmpty()) return ev;
        int dow = zt.getDayOfWeek().getValue();
        if (dow >= 6) { status[0] = status[1] = "Weekend: mercato dell'oro chiuso"; return ev; }

        lastTrend = trend(d1, zt.toLocalDate());
        lastMerc = mercatiAI(m15);
        double c1 = m5.get(m5.size() - 1).c;
        long dayStart = zt.toLocalDate().atStartOfDay(zone).toEpochSecond();

        for (int s = 0; s < 2; s++) {
            boolean on = (s == 0) ? asiaOn : nyOn;
            if (!on) { status[s] = "Sessione spenta"; continue; }
            if (!range(s, dayStart, m5)) { status[s] = "Range non disponibile"; continue; }
            if (hr < RANGE_TO[s]) { status[s] = "Range in costruzione (" + RANGE_FROM[s] + "-" + RANGE_TO[s] + ")"; continue; }
            if (hr >= lastEntryHour) { status[s] = "Fuori orario ingressi"; continue; }
            if (open[s] != null) { status[s] = "Posizione aperta"; continue; }
            if (countToday[s] >= maxPerSession) { status[s] = "Trade di oggi fatti (" + countToday[s] + ")"; continue; }
            if (lastTrend == 0) { status[s] = "Trend non pronto"; continue; }
            if (waitInside[s] && !day.equals(waitDay)) waitInside[s] = false;
            if (waitInside[s]) {
                if (c1 <= rangeHi[s] && c1 >= rangeLo[s]) waitInside[s] = false;
                else { status[s] = "Appena avviato: aspetto che il prezzo rientri nel range"; continue; }
            }

            int dir = 0;
            if (lastTrend > 0 && c1 > rangeHi[s]) dir = 1;
            if (lastTrend < 0 && c1 < rangeLo[s]) dir = -1;
            if (dir == 0) { status[s] = lastTrend > 0 ? "Attesa BUY sopra " + fmt(rangeHi[s]) : "Attesa SELL sotto " + fmt(rangeLo[s]); continue; }
            if (useMercatiAI && lastMerc != dir) { status[s] = "Rottura, MercatiAI non conferma"; continue; }

            Position p = new Position();
            p.session = s; p.dir = dir; p.openT = now; p.day = day;
            p.entry = dir > 0 ? openBid + spread : openBid;
            p.sl = p.entry - dir * stopDollars;
            p.tp = p.entry + dir * stopDollars * targetR;
            open[s] = p;
            countToday[s]++;
            status[s] = (dir > 0 ? "BUY" : "SELL") + " aperto a " + fmt(p.entry);

            Event e = new Event();
            e.type = Event.OPEN; e.session = s; e.dir = dir; e.entry = p.entry; e.sl = p.sl; e.tp = p.tp; e.t = now;
            e.text = NAME[s] + " " + (dir > 0 ? "BUY" : "SELL") + " ORO  entrata " + fmt(p.entry) +
                     "  SL " + fmt(p.sl) + "  TP " + fmt(p.tp);
            ev.add(e);
        }
        return ev;
    }

    // ---------------- indicatori ----------------
    boolean range(int s, long dayStart, List<Bar> m5) {
        long from = dayStart + RANGE_FROM[s] * 3600L, to = dayStart + RANGE_TO[s] * 3600L;
        double hi = 0, lo = 0; int n = 0;
        for (int i = m5.size() - 1; i >= 0; i--) {
            Bar b = m5.get(i);
            if (b.t < from) break;
            if (b.t >= to) continue;
            if (n == 0 || b.h > hi) hi = b.h;
            if (n == 0 || b.l < lo) lo = b.l;
            n++;
        }
        if (n < 12) return false;
        rangeHi[s] = hi; rangeLo[s] = lo;
        return true;
    }

    /** Chiusura D1 di ieri contro la SMA delle ultime 'trendSma' chiusure D1 (fino a ieri). */
    int trend(List<Bar> d1, LocalDate today) {
        List<Double> cl = new ArrayList<>();
        for (Bar b : d1) {
            LocalDate d = Instant.ofEpochSecond(b.t).atZone(zone).toLocalDate();
            if (d.isBefore(today)) cl.add(b.c);
        }
        if (cl.size() < trendSma) return 0;
        double sum = 0;
        for (int i = cl.size() - trendSma; i < cl.size(); i++) sum += cl.get(i);
        double sma = sum / trendSma, last = cl.get(cl.size() - 1);
        lastSma = sma; lastD1Close = last;
        return last > sma ? 1 : (last < sma ? -1 : 0);
    }

    /** Segnale MercatiAI sull'ultima M15 completa (EMA 9/21 + RSI 14 + momentum 5 barre). */
    public static int mercatiAI(List<Bar> m15) {
        int n = m15.size();
        if (n < 30) return 0;
        double a9 = 2.0 / 10, a21 = 2.0 / 22, e9 = m15.get(0).c, e21 = e9;
        double up = 0, dn = 0, a = 1.0 / 14; boolean first = true;
        for (int i = 1; i < n; i++) {
            double c = m15.get(i).c;
            e9 = a9 * c + (1 - a9) * e9;
            e21 = a21 * c + (1 - a21) * e21;
            double d = c - m15.get(i - 1).c;
            double u = Math.max(d, 0), w = Math.max(-d, 0);
            if (first) { up = u; dn = w; first = false; }
            else { up = a * u + (1 - a) * up; dn = a * w + (1 - a) * dn; }
        }
        double r = dn == 0 ? 100 : 100 - 100 / (1 + up / dn);
        double r5 = 0, p5 = 0;
        for (int i = 0; i < 5; i++) { r5 += m15.get(n - 1 - i).c; p5 += m15.get(n - 6 - i).c; }
        boolean emaUp = e9 > e21 * 1.00008, emaDn = e9 < e21 * 0.99992;
        int bull = 0, bear = 0;
        if (emaUp) bull += 2; else if (emaDn) bear += 2;
        if (r < 30) bull += 3; else if (r > 70) bear += 3; else if (r < 42) bull += 1; else if (r > 58) bear += 1;
        if (r5 > p5) bull += 1; else bear += 1;
        if (bull > bear && emaUp) return 1;
        if (bear > bull && emaDn) return -1;
        return 0;
    }

    /** Serie per il grafico: EMA9, EMA21, RSI14 su tutte le M15 passate, piu' i punteggi di MercatiAI sull'ultima. */
    public static class MercView {
        public double[] e9, e21, rsi;
        public int bull, bear, emaPts, rsiPts, momPts, signal;
        public double r5, p5;
    }

    public static MercView mercView(List<Bar> m15) {
        int n = m15.size();
        MercView v = new MercView();
        v.e9 = new double[n]; v.e21 = new double[n]; v.rsi = new double[n];
        if (n < 30) return v;
        double a9 = 2.0 / 10, a21 = 2.0 / 22, e9 = m15.get(0).c, e21 = e9, up = 0, dn = 0, a = 1.0 / 14;
        v.e9[0] = e9; v.e21[0] = e21; v.rsi[0] = 50;
        for (int i = 1; i < n; i++) {
            double c = m15.get(i).c;
            e9 = a9 * c + (1 - a9) * e9; e21 = a21 * c + (1 - a21) * e21;
            double d = c - m15.get(i - 1).c, u = Math.max(d, 0), w = Math.max(-d, 0);
            if (i == 1) { up = u; dn = w; } else { up = a * u + (1 - a) * up; dn = a * w + (1 - a) * dn; }
            v.e9[i] = e9; v.e21[i] = e21; v.rsi[i] = dn == 0 ? 100 : 100 - 100 / (1 + up / dn);
        }
        double r = v.rsi[n - 1];
        for (int i = 0; i < 5; i++) { v.r5 += m15.get(n - 1 - i).c; v.p5 += m15.get(n - 6 - i).c; }
        boolean emaUp = e9 > e21 * 1.00008, emaDn = e9 < e21 * 0.99992;
        if (emaUp) { v.bull += 2; v.emaPts = 2; } else if (emaDn) { v.bear += 2; v.emaPts = -2; }
        if (r < 30) { v.bull += 3; v.rsiPts = 3; } else if (r > 70) { v.bear += 3; v.rsiPts = -3; }
        else if (r < 42) { v.bull += 1; v.rsiPts = 1; } else if (r > 58) { v.bear += 1; v.rsiPts = -1; }
        if (v.r5 > v.p5) { v.bull += 1; v.momPts = 1; } else { v.bear += 1; v.momPts = -1; }
        v.signal = (v.bull > v.bear && emaUp) ? 1 : (v.bear > v.bull && emaDn) ? -1 : 0;
        return v;
    }

    public static String fmt(double v) { return String.format(java.util.Locale.ITALY, "%.2f", v); }
}
