package it.essentialapp.zonebreakeven;

import java.time.Instant;
import java.time.ZonedDateTime;
import java.time.temporal.ChronoUnit;
import java.util.List;

/**
 * OroTrend per MT4 (Java puro): ETHUSD H1, solo BUY, stop e obiettivo FISSI dentro l'ordine,
 * cosi' dopo l'apertura il telefono non deve piu' toccare la posizione.
 */
public class Eth {
    public static final double SL = 2.5, TP = 8, RISK = 0.01, COST = 0.002, NIGHT = 0.21 / 360, MARGIN = 0.5, KILL = 0.25, DRIFT = 0.6;
    public static final int H0 = 8, H1 = 23;

    public static class Plan { public boolean waiting; public double hi, atr, price; public Trend.Trade open; public List<Trend.Sig> sigs; public long sigT; }

    static ZonedDateTime z(long t) { return Instant.ofEpochSecond(t).atZone(Trend.ROME); }
    static boolean hours(long t) { ZonedDateTime d = z(t); return d.getDayOfWeek().getValue() <= 5 && d.getHour() >= H0 && d.getHour() < H1; }
    static double costs(Trend.Trade p, long t) { return p.notional * (COST + NIGHT * ChronoUnit.DAYS.between(z(p.tIn).toLocalDate(), z(t).toLocalDate())); }
    static double pl(Trend.Trade p, double price, long t) { return p.notional * (price - p.in) / p.in - costs(p, t); }
    public static double target(Trend.Trade p) { return p.in + TP * (p.in - p.sl0); }

    public static Trend.Result run(List<Trend.Bar> m, long from, double balance, Plan out) {
        Trend.Result R = new Trend.Result(); R.start = R.balance = R.peak = R.equity = balance; R.curve.add(new double[]{from, balance});
        List<Trend.Sig> S = Trend.signals(m, 1); int s = 0; Trend.Sig pend = null; Trend.Trade p = null; double eqPeak = balance;
        while (s < S.size() && S.get(s).end <= from) s++;
        for (Trend.Bar b : m) {
            if (b.t < from) continue;
            for (; s < S.size() && S.get(s).end <= b.t; s++) {
                Trend.Sig x = S.get(s);
                if (p == null && x.hi > 0 && x.b.c > x.hi) pend = x;
            }
            if (p != null) {
                double tp = target(p);
                if (b.l <= p.sl) { close(R, p, b.t, Math.min(b.o, p.sl)); p = null; pend = null; }
                else if (b.h >= tp) { close(R, p, b.t, Math.max(b.o, tp)); p = null; pend = null; }
            } else if (pend != null && hours(b.t)) {
                Trend.Sig x = pend; pend = null; double stop = SL * x.atr;
                if (!R.blocked && x.atr > 0 && stop < b.o && Math.abs(b.o - x.b.c) <= DRIFT * stop) {
                    p = new Trend.Trade(); p.leg = 2; p.tSig = x.end; p.tIn = b.t; p.in = b.o; p.atr = x.atr; p.sl = p.sl0 = b.o - stop;
                    p.notional = Math.min(R.balance * RISK / (stop / b.o), R.balance * 0.4 / MARGIN); p.path.add(new double[]{b.t, p.sl});
                    Trend.event(R, Trend.Event.OPEN, 2, b.t, b.o, p);
                    if (b.l <= p.sl) { close(R, p, b.t, p.sl); p = null; }
                }
            }
            double eq = R.balance + (p == null ? 0 : pl(p, b.c, b.t));
            eqPeak = Math.max(eqPeak, eq); R.maxDd = Math.max(R.maxDd, 1 - eq / eqPeak); R.equity = eq;
            if (!R.blocked && eq < eqPeak * (1 - KILL)) { R.blocked = true; Trend.event(R, Trend.Event.BLOCK, 2, b.t, eq, null); }
        }
        if (out != null) {
            int n = S.size(); out.sigs = S; out.open = p; out.waiting = pend != null; out.sigT = pend == null ? 0 : pend.end; out.price = m.isEmpty() ? 0 : m.get(m.size() - 1).c;
            if (n >= Trend.N) for (int j = n - Trend.N; j < n; j++) out.hi = Math.max(out.hi, S.get(j).b.h);
            if (n > 0) out.atr = S.get(n - 1).atr;
        }
        return R;
    }
    static void close(Trend.Result R, Trend.Trade p, long t, double price) {
        double g = pl(p, price, t), fx = Math.abs(g) * Trend.FX;
        p.tOut = t; p.out = price; p.gap = price < p.sl; p.r = g / (p.notional * (p.in - p.sl0) / p.in); p.costs = costs(p, t) + fx;
        p.tax = Trend.tax(R, g - fx, z(t).getYear()); p.pnl = g - fx - p.tax; R.tax += p.tax;
        R.balance += p.pnl; R.peak = Math.max(R.peak, R.balance); R.trades.add(p); R.curve.add(new double[]{t, R.balance});
        Trend.event(R, Trend.Event.CLOSE, 2, t, price, p);
    }

    /** Lotti MT4 (1 lotto = 1 ETH, passo 0,01), arrotondati per difetto. 0 = troppo pochi soldi per il rischio scelto. */
    public static double lots(double balanceEur, double eurusd, double price, double stop) {
        if (!(balanceEur > 0 && eurusd > 0 && price > 0 && stop > 0)) return 0;
        double usd = balanceEur * eurusd, a = usd * RISK / stop, b = usd * 0.4 / (price * MARGIN);
        return Math.floor(Math.min(a, b) * 100 + 1e-9) / 100;
    }

    public static String json(Trend.Result R, Plan P, long from, long now, double eur) {
        double credit = 0; int y = z(now).getYear(); for (double[] x : R.losses) if (y - x[0] <= 4) credit += x[1];
        StringBuilder s = new StringBuilder("{\"now\":" + now + ",\"from\":" + from + ",\"start\":" + Trend.n(R.start) + ",\"balance\":" + Trend.n(R.balance) + ",\"equity\":" + Trend.n(R.equity) + ",\"tax\":" + Trend.n(R.tax)
                + ",\"credit\":" + Trend.n(credit) + ",\"eur\":" + Trend.n(eur) + ",\"dd\":" + Trend.n(R.maxDd) + ",\"blocked\":" + R.blocked + ",\"hours\":" + hours(now) + ",\"price\":" + Trend.n(P.price) + ",\"hi\":" + Trend.n(P.hi) + ",\"stop\":" + Trend.n(P.atr * SL)
                + ",\"waiting\":" + P.waiting + ",\"open\":" + (P.open == null ? "null" : Trend.trade(P.open)) + ",\"tp\":" + Trend.n(P.open == null ? 0 : target(P.open)) + ",\"pl\":" + Trend.n(P.open == null ? 0 : pl(P.open, P.price, now)) + ",\"bars\":[");
        int a = Math.max(0, P.sigs.size() - 300);
        for (int j = a; j < P.sigs.size(); j++) { Trend.Sig q = P.sigs.get(j); s.append(j > a ? "," : "").append("[" + q.b.t + "," + Trend.n(q.b.o) + "," + Trend.n(q.b.h) + "," + Trend.n(q.b.l) + "," + Trend.n(q.b.c) + "," + Trend.n(q.hi) + "]"); }
        s.append("],\"trades\":["); for (int i = 0; i < R.trades.size(); i++) s.append(i > 0 ? "," : "").append(Trend.trade(R.trades.get(i)));
        s.append("],\"curve\":["); for (int i = 0; i < R.curve.size(); i++) s.append(i > 0 ? "," : "").append("[" + (long) R.curve.get(i)[0] + "," + Trend.n(R.curve.get(i)[1]) + "]");
        return s.append("]}").toString();
    }
}
