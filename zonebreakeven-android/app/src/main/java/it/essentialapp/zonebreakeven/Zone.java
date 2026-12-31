package it.essentialapp.zonebreakeven;

import java.util.ArrayList;
import java.util.List;

/** Motore Zone Breakeven (Java puro): solo studio. Conta spread, stop sulla candela d'ingresso, breakeven facoltativo. */
public class Zone {
    public static class Trade {
        public int e, x = -1, dir, hit; public double in, so, st, r, gross, net; public String res = "Aperto";
        public double tp(int q) { return in + dir * q * r; }
    }
    public static class Area { public int from, to = -1; public double top, bot; public boolean sell; }
    public static class Result { public List<Trade> trades = new ArrayList<>(); public List<int[]> piv = new ArrayList<>(); public Area sell, buy; public Trade open; public double[] atr; }

    static final double ZMIN = 0.20, SLB = 0.30;
    static final int MAXZ = 60, MAXT = 350;

    static double hi(List<Trend.Bar> b, int i) { return b.get(i).h; }
    static double lo(List<Trend.Bar> b, int i) { return b.get(i).l; }

    static class St { int s, age, from; double top, bot, ref, sl; }

    /** b = solo candele chiuse. top = entra appena il massimo/minimo e' confermato; altrimenti dopo break e ritorno. cost = spread nel prezzo; rel = in frazione. */
    public static Result run(List<Trend.Bar> b, boolean top, int D, boolean be, double cost, boolean rel) {
        Result R = new Result(); int n = b.size(); R.atr = new double[n]; double[] tr = new double[n]; double sum = 0;
        for (int i = 0; i < n; i++) {
            Trend.Bar x = b.get(i); double pc = i > 0 ? b.get(i - 1).c : x.c;
            tr[i] = i == 0 ? x.h - x.l : Math.max(x.h - x.l, Math.max(Math.abs(x.h - pc), Math.abs(x.l - pc)));
            sum += tr[i]; if (i >= 14) sum -= tr[i - 14]; if (i >= 14) R.atr[i] = sum / 14;
        }
        St S = new St(), B = new St(); double sh = 0, sL = 0; Trade p = null;
        for (int i = 2 * D + 16; i < n; i++) {
            Trend.Bar x = b.get(i);
            if (p != null) {
                boolean stop = p.dir < 0 ? x.h >= p.st : x.l <= p.st;
                if (stop) { double px = p.dir < 0 ? Math.max(x.o, p.st) : Math.min(x.o, p.st); done(R, p, i, px, p.hit == 0 ? "Stop" : (p.st == p.in ? "TP" + p.hit + " poi BE" : "TP" + p.hit + " poi stop"), cost, rel); p = null; }
                else {
                    for (int q = p.hit + 1; q <= 4; q++) if (p.dir < 0 ? x.l <= p.tp(q) : x.h >= p.tp(q)) { p.hit = q; p.gross += (double) q / 4; if (q == 1 && be) p.st = p.in; } else break;
                    if (p.hit == 4) { p.x = i; p.net = p.gross - sp(p, cost, rel); p.res = "TP4"; R.trades.add(p); p = null; }
                    else if (i - p.e >= MAXT) { done(R, p, i, x.c, "Tempo", cost, rel); p = null; }
                }
            }
            int m = i - D; boolean ph = true, pl = true;
            for (int q = 1; q <= D; q++) {
                if (hi(b, m - q) >= hi(b, m) || hi(b, m + q) > hi(b, m)) ph = false;
                if (lo(b, m - q) <= lo(b, m) || lo(b, m + q) < lo(b, m)) pl = false;
            }
            Trend.Bar v = b.get(m);
            if (ph) {
                R.piv.add(new int[]{m, 1});
                if (sL > 0) {
                    S.top = v.h; S.bot = Math.max(v.o, v.c); if (S.top - S.bot < ZMIN * R.atr[m]) S.bot = S.top - ZMIN * R.atr[m];
                    S.ref = sL; S.s = 1; S.age = 0; S.from = m;
                    double sl = S.top + SLB * R.atr[i];
                    if (top && p == null && sl > x.c) p = open(i, -1, x.c, sl);
                }
                sh = v.h;
            }
            if (pl) {
                R.piv.add(new int[]{m, -1});
                if (sh > 0) {
                    B.bot = v.l; B.top = Math.min(v.o, v.c); if (B.top - B.bot < ZMIN * R.atr[m]) B.top = B.bot + ZMIN * R.atr[m];
                    B.ref = sh; B.s = 1; B.age = 0; B.from = m;
                    double sl = B.bot - SLB * R.atr[i];
                    if (top && p == null && sl < x.c) p = open(i, 1, x.c, sl);
                }
                sL = v.l;
            }
            // zona di vendita
            if (S.s > 0 && x.c > S.top) S.s = 0;
            if (S.s == 2) {
                S.age++;
                if (S.age > MAXZ) S.s = 0;
                else if (p == null && x.h >= S.bot) {
                    p = open(i, -1, x.o > S.bot && x.o < S.top ? x.o : S.bot, S.sl); S.s = 0;
                    if (x.h >= p.st) { done(R, p, i, p.st, "Stop", cost, rel); p = null; }           // stop sulla stessa candela d'ingresso
                } else if (x.l <= S.bot - (S.sl - S.bot)) S.s = 0;
            }
            if (S.s == 1 && x.c < S.ref) { if (top) S.s = 0; else { S.s = 2; S.age = 0; S.sl = S.top + SLB * R.atr[i]; } }
            // zona di acquisto
            if (B.s > 0 && x.c < B.bot) B.s = 0;
            if (B.s == 2) {
                B.age++;
                if (B.age > MAXZ) B.s = 0;
                else if (p == null && x.l <= B.top) {
                    p = open(i, 1, x.o < B.top && x.o > B.bot ? x.o : B.top, B.sl); B.s = 0;
                    if (x.l <= p.st) { done(R, p, i, p.st, "Stop", cost, rel); p = null; }
                } else if (x.h >= B.top + (B.top - B.sl)) B.s = 0;
            }
            if (B.s == 1 && x.c > B.ref) { if (top) B.s = 0; else { B.s = 2; B.age = 0; B.sl = B.bot - SLB * R.atr[i]; } }
        }
        R.open = p; R.sell = area(S, true); R.buy = area(B, false);
        return R;
    }
    static Area area(St s, boolean sell) { if (s.s == 0) return null; Area a = new Area(); a.from = s.from; a.top = s.top; a.bot = s.bot; a.sell = sell; return a; }
    static Trade open(int i, int dir, double in, double sl) { Trade p = new Trade(); p.e = i; p.dir = dir; p.in = in; p.so = p.st = sl; p.r = Math.abs(sl - in); return p; }
    static double sp(Trade p, double cost, boolean rel) { return (rel ? cost * p.in : cost) / p.r; }
    static void done(Result R, Trade p, int i, double px, String res, double cost, boolean rel) {
        p.x = i; p.gross += p.dir * (px - p.in) / p.r * (4 - p.hit) / 4; p.net = p.gross - sp(p, cost, rel); p.res = res; R.trades.add(p);
    }

    static String tr(Trade p, List<Trend.Bar> b) {
        return "{\"e\":" + b.get(p.e).t + ",\"x\":" + (p.x < 0 ? 0 : b.get(p.x).t) + ",\"dir\":" + p.dir + ",\"in\":" + Trend.n(p.in) + ",\"so\":" + Trend.n(p.so) + ",\"st\":" + Trend.n(p.st)
                + ",\"hit\":" + p.hit + ",\"g\":" + Trend.n(p.gross) + ",\"n\":" + Trend.n(p.net) + ",\"r\":" + Trend.n(p.r) + ",\"res\":\"" + p.res + "\"}";
    }
    static String ar(Area a, List<Trend.Bar> b) { return a == null ? "null" : "{\"t\":" + b.get(a.from).t + ",\"top\":" + Trend.n(a.top) + ",\"bot\":" + Trend.n(a.bot) + "}"; }
    public static String json(List<Trend.Bar> b, Trend.Bar cur, Result R, long now) {
        StringBuilder s = new StringBuilder("{\"now\":" + now + ",\"bars\":[");
        int a = Math.max(0, b.size() - 300);
        for (int i = a; i < b.size(); i++) { Trend.Bar x = b.get(i); s.append(i > a ? "," : "").append("[" + x.t + "," + Trend.n(x.o) + "," + Trend.n(x.h) + "," + Trend.n(x.l) + "," + Trend.n(x.c) + "]"); }
        s.append("],\"cur\":" + (cur == null ? "null" : "[" + cur.t + "," + Trend.n(cur.o) + "," + Trend.n(cur.h) + "," + Trend.n(cur.l) + "," + Trend.n(cur.c) + "]"));
        s.append(",\"total\":" + b.size() + ",\"sell\":" + ar(R.sell, b) + ",\"buy\":" + ar(R.buy, b) + ",\"open\":" + (R.open == null ? "null" : tr(R.open, b)) + ",\"piv\":[");
        boolean f = true; for (int[] q : R.piv) if (q[0] >= a) { s.append(f ? "" : ",").append("[" + b.get(q[0]).t + "," + Trend.n(q[1] > 0 ? b.get(q[0]).h : b.get(q[0]).l) + "," + q[1] + "]"); f = false; }
        s.append("],\"trades\":["); for (int i = 0; i < R.trades.size(); i++) s.append(i > 0 ? "," : "").append(tr(R.trades.get(i), b));
        return s.append("]}").toString();
    }
}
