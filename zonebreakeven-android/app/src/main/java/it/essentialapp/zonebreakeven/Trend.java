package it.essentialapp.zonebreakeven;

import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.temporal.ChronoUnit;
import java.time.temporal.TemporalAdjusters;
import java.util.ArrayList;
import java.util.List;

/**
 * Motore OroTrend (Java puro, senza Android). Solo BUY.
 * Il conto demo e' SEMPRE ricalcolato rigiocando le candele da 30 minuti dal giorno di avvio:
 * se il telefono resta spento non si perde nessuno stop e nessun ingresso.
 */
public class Trend {
    public static class Bar {
        public final long t; public double o, h, l, c;               // t = inizio, secondi UTC
        public Bar(long t, double o, double h, double l, double c) { this.t = t; this.o = o; this.h = h; this.l = l; this.c = c; }
    }

    /** Un mercato: candele di segnale da tf ore, costi in frazione del prezzo. */
    public static class Leg {
        public final String name, etf; public final int tf; public final double risk, cost, ratio;
        public Leg(String name, String etf, int tf, double risk, double cost, double ratio) { this.name = name; this.etf = etf; this.tf = tf; this.risk = risk; this.cost = cost; this.ratio = ratio; }
    }

    public static class Trade {
        public int leg; public long tIn, tOut, tSig; public double in, out, sl, sl0, atr, top, notional, pnl, r, costs, tax; public boolean gap;   // pnl = netto di costi, cambio e tasse; r = prima di cambio e tasse
        public List<double[]> path = new ArrayList<>();               // {tempo, stop}
    }

    public static class Event {
        public static final int SIGNAL = 1, OPEN = 2, CLOSE = 3, BLOCK = 4;
        public int type, leg; public long t; public double price, sl, notional, pnl; public Trade trade;
    }

    /** Candela di segnale chiusa, con canale e ATR. */
    public static class Sig { public Bar b; public long end; public double hi, atr; }

    public static class LegView {
        public List<Sig> sigs = new ArrayList<>(); public Trade open; public double price, nextHi, atr, channelNext; public boolean waiting; public long sigT;
    }

    public static class Result {
        public LegView[] legs; public List<Trade> trades = new ArrayList<>(); public List<Event> events = new ArrayList<>();
        public List<double[]> curve = new ArrayList<>(); public double start, balance, equity, peak, maxDd, tax;
        final List<double[]> losses = new ArrayList<>();             // {anno, perdita ancora da scalare}
        public boolean blocked;
    }

    public static final Leg[] LEGS = {
            new Leg("Oro", "GLD.US", 4, 0.02, 0.0004, 0.0915),
            new Leg("Bitcoin", "IBIT.US", 1, 0.01, 0.0015, 0.000567)};
    public static final int N = 150, ATR = 14;
    public static final double SL = 2.5, TR = 5.0, NIGHT = 0.0715 / 360, MARGIN = 0.20, MAXMARGIN = 0.60, KILL = 0.35;
    /** Cambio del broker sul risultato in dollari e imposta del 26%, trattenuta a ogni guadagno come nel regime amministrato. */
    public static final double FX = 0.005, TAX = 0.26;
    public static final int SIGHOURS = 20;
    static final ZoneId ROME = ZoneId.of("Europe/Rome"), NY = ZoneId.of("America/New_York");

    // ---------------- borsa USA ----------------
    static LocalDate easter(int y) {
        int a = y % 19, b = y / 100, c = y % 100, d = b / 4, e = b % 4, f = (b + 8) / 25, g = (b - f + 1) / 3, h = (19 * a + b - d - g + 15) % 30,
                i = c / 4, k = c % 4, l = (32 + 2 * e + 2 * i - h - k) % 7, m = (a + 11 * h + 22 * l) / 451, x = h + l - 7 * m + 114;
        return LocalDate.of(y, x / 31, x % 31 + 1);
    }
    static boolean fixedHoliday(LocalDate d, int m, int day) {        // sabato -> venerdi', domenica -> lunedi'
        LocalDate x = LocalDate.of(d.getYear(), m, day);
        if (x.getDayOfWeek() == DayOfWeek.SUNDAY) x = x.plusDays(1);
        else if (x.getDayOfWeek() == DayOfWeek.SATURDAY) { if (m == 1) return false; x = x.minusDays(1); }
        return d.equals(x);
    }
    static boolean nth(LocalDate d, int m, int n) { return d.getMonthValue() == m && d.getDayOfWeek() == DayOfWeek.MONDAY && (d.getDayOfMonth() - 1) / 7 + 1 == n; }

    /** Minuto di chiusura della borsa (New York) in quel giorno, 0 = chiusa. */
    public static int closeMinute(LocalDate d) {
        if (d.getDayOfWeek().getValue() > 5) return 0;
        LocalDate thanks = LocalDate.of(d.getYear(), 11, 1).with(TemporalAdjusters.dayOfWeekInMonth(4, DayOfWeek.THURSDAY));
        LocalDate memorial = LocalDate.of(d.getYear(), 5, 1).with(TemporalAdjusters.lastInMonth(DayOfWeek.MONDAY));
        if (fixedHoliday(d, 1, 1) || nth(d, 1, 3) || nth(d, 2, 3) || d.equals(easter(d.getYear()).minusDays(2)) || d.equals(memorial)
                || (d.getYear() >= 2022 && fixedHoliday(d, 6, 19)) || fixedHoliday(d, 7, 4) || nth(d, 9, 1) || d.equals(thanks) || fixedHoliday(d, 12, 25)) return 0;
        boolean half = d.equals(thanks.plusDays(1)) || (d.getMonthValue() == 12 && d.getDayOfMonth() == 24)
                || (d.getMonthValue() == 7 && d.getDayOfMonth() == 3);
        return half ? 13 * 60 : 16 * 60;
    }
    public static boolean session(long t) {
        ZonedDateTime z = Instant.ofEpochSecond(t).atZone(NY);
        int m = z.getHour() * 60 + z.getMinute();
        return m >= 9 * 60 + 30 && m < closeMinute(z.toLocalDate());
    }
    public static long nextOpen(long t) {
        LocalDate d = Instant.ofEpochSecond(t).atZone(NY).toLocalDate();
        for (int i = 0; i < 12; i++, d = d.plusDays(1)) {
            if (closeMinute(d) == 0) continue;
            long o = d.atTime(9, 30).atZone(NY).toEpochSecond();
            if (o > t) return o;
        }
        return 0;
    }
    static boolean weekday(long t) { return Instant.ofEpochSecond(t).atZone(ROME).getDayOfWeek().getValue() <= 5; }
    static long nights(long a, long b) {
        return Math.max(0, ChronoUnit.DAYS.between(Instant.ofEpochSecond(a).atZone(NY).toLocalDate(), Instant.ofEpochSecond(b).atZone(NY).toLocalDate()));
    }
    static double weekHours(long a, long b) { double h = 0; for (long t = a; t < b; t += 1800) if (weekday(t)) h += 0.5; return h; }

    // ---------------- candele di segnale ----------------
    /** Candele da tf ore (ora italiana, senza sabato e domenica). L'ultima entra solo quando e' gia' iniziata la successiva. */
    public static List<Sig> signals(List<Bar> m30, int tf) {
        List<Sig> r = new ArrayList<>();
        Sig cur = null; long lastT = m30.isEmpty() ? 0 : m30.get(m30.size() - 1).t;
        for (Bar b : m30) {
            ZonedDateTime z = Instant.ofEpochSecond(b.t).atZone(ROME);
            if (z.getDayOfWeek().getValue() > 5) continue;
            int hh = z.getHour() / tf * tf;
            long s = z.toLocalDate().atTime(hh, 0).atZone(ROME).toEpochSecond();
            if (cur == null || cur.b.t != s) {
                cur = new Sig(); cur.b = new Bar(s, b.o, b.h, b.l, b.c); cur.end = s + tf * 3600L; r.add(cur);
            } else { cur.b.h = Math.max(cur.b.h, b.h); cur.b.l = Math.min(cur.b.l, b.l); cur.b.c = b.c; }
        }
        while (!r.isEmpty() && r.get(r.size() - 1).end > lastT) r.remove(r.size() - 1);
        double[] tr = new double[r.size()];
        for (int i = 0; i < r.size(); i++) {
            Bar b = r.get(i).b;
            tr[i] = i == 0 ? b.h - b.l : Math.max(b.h - b.l, Math.max(Math.abs(b.h - r.get(i - 1).b.c), Math.abs(b.l - r.get(i - 1).b.c)));
            if (i >= ATR) { double a = 0; for (int j = i - ATR + 1; j <= i; j++) a += tr[j]; r.get(i).atr = a / ATR; }
            if (i >= N) { double h = 0; for (int j = i - N; j < i; j++) h = Math.max(h, r.get(j).b.h); r.get(i).hi = h; }
        }
        return r;
    }

    // ---------------- conto demo ----------------
    public static Result run(List<Bar>[] data, long from, double balance) {
        int k = LEGS.length;
        Result R = new Result(); R.legs = new LegView[k]; R.start = R.balance = R.peak = balance;
        int[] pb = new int[k], ps = new int[k]; Sig[] pend = new Sig[k]; Trade[] pos = new Trade[k]; double[] px = new double[k];
        for (int i = 0; i < k; i++) {
            R.legs[i] = new LegView(); R.legs[i].sigs = signals(data[i], LEGS[i].tf);
            while (pb[i] < data[i].size() && data[i].get(pb[i]).t < from) pb[i]++;
            while (ps[i] < R.legs[i].sigs.size() && R.legs[i].sigs.get(ps[i]).end <= from) ps[i]++;      // i segnali vecchi non contano
            if (pb[i] > 0) px[i] = data[i].get(pb[i] - 1).c;
        }
        R.curve.add(new double[]{from, balance});
        double eqPeak = balance;
        while (true) {
            long t = Long.MAX_VALUE;
            for (int i = 0; i < k; i++) if (pb[i] < data[i].size()) t = Math.min(t, data[i].get(pb[i]).t);
            if (t == Long.MAX_VALUE) break;
            boolean ses = session(t);
            for (int i = 0; i < k; i++) {
                if (pb[i] >= data[i].size() || data[i].get(pb[i]).t != t) continue;
                Bar b = data[i].get(pb[i]++); px[i] = b.c;
                List<Sig> S = R.legs[i].sigs; Trade p = pos[i];
                // 1) candele di segnale appena chiuse
                for (; ps[i] < S.size() && S.get(ps[i]).end <= t; ps[i]++) {
                    Sig s = S.get(ps[i]);
                    if (p != null) {
                        if (s.end > p.tIn) p.top = Math.max(p.top, s.b.c);
                        double ns = p.top - TR * p.atr;
                        if (p.top > 0 && ns > p.sl) { p.sl = ns; p.path.add(new double[]{s.end, ns}); }
                    } else if (s.hi > 0 && s.b.c > s.hi) {
                        if (pend[i] == null || weekHours(pend[i].end, s.end) > SIGHOURS) event(R, Event.SIGNAL, i, s.end, s.b.c, null);
                        pend[i] = s;
                    }
                }
                if (!ses) continue;
                // 2) uscita
                if (p != null && b.l <= p.sl) { close(R, i, p, t, Math.min(b.o, p.sl), b.o < p.sl); pos[i] = null; continue; }
                // 3) ingresso all'apertura della candela
                if (p == null && pend[i] != null) {
                    Sig s = pend[i]; pend[i] = null;
                    if (weekHours(s.end, t) > SIGHOURS) continue;
                    if (R.blocked) continue;
                    double a = s.atr / s.b.c * b.o, stop = SL * a, used = 0;
                    if (!(a > 0) || stop >= b.o) continue;
                    for (Trade q : pos) if (q != null) used += q.notional;
                    double no = Math.min(R.balance * LEGS[i].risk / (stop / b.o), R.balance * MAXMARGIN / MARGIN - used);
                    if (no < 5) continue;
                    p = new Trade(); p.leg = i; p.tSig = s.end; p.tIn = t; p.in = b.o; p.atr = a; p.sl0 = p.sl = b.o - stop; p.notional = no;
                    p.path.add(new double[]{t, p.sl}); pos[i] = p;
                    event(R, Event.OPEN, i, t, b.o, p);
                    if (b.l <= p.sl) { close(R, i, p, t, p.sl, false); pos[i] = null; }
                }
            }
            double eq = R.balance;
            for (int i = 0; i < k; i++) if (pos[i] != null) eq += pl(pos[i], px[i], t);
            eqPeak = Math.max(eqPeak, eq); R.maxDd = Math.max(R.maxDd, 1 - eq / eqPeak);
            if (!R.blocked && eq < eqPeak * (1 - KILL)) { R.blocked = true; event(R, Event.BLOCK, 0, t, eq, null); }   // conta anche le posizioni aperte, costi compresi
            R.equity = eq;
        }
        if (R.equity == 0) R.equity = R.balance;
        for (int i = 0; i < k; i++) {
            LegView v = R.legs[i]; v.open = pos[i]; v.price = data[i].isEmpty() ? 0 : data[i].get(data[i].size() - 1).c;
            v.waiting = pend[i] != null; v.sigT = v.waiting ? pend[i].end : 0;
            int n = v.sigs.size();
            if (n >= N) for (int j = n - N; j < n; j++) v.nextHi = Math.max(v.nextHi, v.sigs.get(j).b.h);
            if (n > 0) v.atr = v.sigs.get(n - 1).atr;
        }
        return R;
    }

    static double costs(Trade p, long t) { return p.notional * (LEGS[p.leg].cost + NIGHT * nights(p.tIn, t)); }
    static double pl(Trade p, double price, long t) { return p.notional * (price - p.in) / p.in - costs(p, t); }

    /** Imposta su un risultato: le perdite dell'anno e dei quattro precedenti si scalano prima. */
    static double tax(Result R, double net, int year) {
        if (net <= 0) { R.losses.add(new double[]{year, -net}); return 0; }
        for (double[] x : R.losses) if (year - x[0] <= 4 && net > 0) { double u = Math.min(net, x[1]); net -= u; x[1] -= u; }
        return net * TAX;
    }

    static void close(Result R, int i, Trade p, long t, double price, boolean gap) {
        p.tOut = t; p.out = price; p.gap = gap; double g = pl(p, price, t), fx = Math.abs(g) * FX;
        p.r = g / (p.notional * (p.in - p.sl0) / p.in); p.costs = costs(p, t) + fx; p.tax = tax(R, g - fx, Instant.ofEpochSecond(t).atZone(ROME).getYear()); p.pnl = g - fx - p.tax; R.tax += p.tax;
        R.balance += p.pnl; R.trades.add(p); R.curve.add(new double[]{t, R.balance}); R.peak = Math.max(R.peak, R.balance);
        event(R, Event.CLOSE, i, t, price, p);
    }
    static void event(Result R, int type, int leg, long t, double price, Trade p) {
        Event e = new Event(); e.type = type; e.leg = leg; e.t = t; e.price = price; e.trade = p;
        if (p != null) { e.sl = p.sl; e.notional = p.notional; e.pnl = p.pnl; }
        R.events.add(e);
    }

    // ---------------- dati per la schermata ----------------
    static String n(double v) { return Double.isFinite(v) ? Double.toString(Math.rint(v * 1e6) / 1e6) : "0"; }
    static String trade(Trade p) {
        StringBuilder s = new StringBuilder("{\"leg\":" + p.leg + ",\"tIn\":" + p.tIn + ",\"tOut\":" + p.tOut + ",\"in\":" + n(p.in) + ",\"out\":" + n(p.out) + ",\"sl\":" + n(p.sl)
                + ",\"sl0\":" + n(p.sl0) + ",\"no\":" + n(p.notional) + ",\"pnl\":" + n(p.pnl) + ",\"r\":" + n(p.r) + ",\"costs\":" + n(p.costs) + ",\"tax\":" + n(p.tax) + ",\"gap\":" + p.gap + ",\"path\":[");
        for (int i = 0; i < p.path.size(); i++) s.append(i > 0 ? "," : "").append("[").append((long) p.path.get(i)[0]).append(",").append(n(p.path.get(i)[1])).append("]");
        return s.append("]}").toString();
    }
    public static String json(Result R, long from, long now, double eur) {
        double credit = 0; int y = Instant.ofEpochSecond(now).atZone(ROME).getYear(); for (double[] x : R.losses) if (y - x[0] <= 4) credit += x[1];
        StringBuilder s = new StringBuilder("{\"now\":" + now + ",\"from\":" + from + ",\"start\":" + n(R.start) + ",\"balance\":" + n(R.balance) + ",\"equity\":" + n(R.equity)
                + ",\"tax\":" + n(R.tax) + ",\"credit\":" + n(credit) + ",\"eur\":" + n(eur) + ",\"dd\":" + n(R.maxDd) + ",\"blocked\":" + R.blocked + ",\"session\":" + session(now) + ",\"nextOpen\":" + nextOpen(now) + ",\"legs\":[");
        for (int i = 0; i < R.legs.length; i++) {
            LegView v = R.legs[i]; Leg L = LEGS[i];
            double stop = v.atr * SL, no = v.price > 0 && stop > 0 ? R.balance * L.risk / (stop / v.price) : 0;
            s.append(i > 0 ? "," : "").append("{\"name\":\"" + L.name + "\",\"etf\":\"" + L.etf + "\",\"tf\":" + L.tf + ",\"risk\":" + n(L.risk * 100) + ",\"ratio\":" + n(L.ratio * 1e6)
                    + ",\"price\":" + n(v.price) + ",\"hi\":" + n(v.nextHi) + ",\"stop\":" + n(stop) + ",\"no\":" + n(no) + ",\"waiting\":" + v.waiting + ",\"sigT\":" + v.sigT
                    + ",\"open\":" + (v.open == null ? "null" : trade(v.open)) + ",\"pl\":" + n(v.open == null ? 0 : pl(v.open, v.price, now)) + ",\"bars\":[");
            int a = Math.max(0, v.sigs.size() - 300);
            for (int j = a; j < v.sigs.size(); j++) { Sig q = v.sigs.get(j); s.append(j > a ? "," : "").append("[" + q.b.t + "," + n(q.b.o) + "," + n(q.b.h) + "," + n(q.b.l) + "," + n(q.b.c) + "," + n(q.hi) + "]"); }
            s.append("]}");
        }
        s.append("],\"trades\":[");
        for (int i = 0; i < R.trades.size(); i++) s.append(i > 0 ? "," : "").append(trade(R.trades.get(i)));
        s.append("],\"curve\":[");
        for (int i = 0; i < R.curve.size(); i++) s.append(i > 0 ? "," : "").append("[" + (long) R.curve.get(i)[0] + "," + n(R.curve.get(i)[1]) + "]");
        return s.append("]}").toString();
    }
}
