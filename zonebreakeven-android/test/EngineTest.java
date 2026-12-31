import it.essentialapp.zonebreakeven.*;
import java.io.*; import java.nio.file.*; import java.time.*; import java.util.*;

/** Prove sul PC: confronto col backtest e casi limite chiesti da Gemini. */
public class EngineTest {
    static double W = 1;
    static int bad = 0, okc = 0;
    static void ok(boolean c, String m) { if (c) okc++; else bad++; System.out.println((c ? "OK   " : "ERRORE ") + m); }
    static List<Trend.Bar> read(String f) throws Exception {
        List<Trend.Bar> r = new ArrayList<>();
        for (String s : Files.readAllLines(Paths.get(f))) { String[] p = s.split(","); r.add(new Trend.Bar(Long.parseLong(p[0]), Double.parseDouble(p[1]), Double.parseDouble(p[2]), Double.parseDouble(p[3]), Double.parseDouble(p[4]))); }
        return r;
    }
    static long ny(int y, int m, int d, int hh, int mm) { return LocalDate.of(y, m, d).atTime(hh, mm).atZone(ZoneId.of("America/New_York")).toEpochSecond(); }
    @SuppressWarnings("unchecked") static List<Trend.Bar>[] two(List<Trend.Bar> a, List<Trend.Bar> b) { return new List[]{a, b}; }
    /** Serie piatta H24 da 30 minuti con prezzo deciso da f(tempo). */
    static List<Trend.Bar> flat(long a, long b, java.util.function.LongToDoubleFunction f) {
        List<Trend.Bar> r = new ArrayList<>();
        for (long t = a; t < b; t += 1800) { double o = f.applyAsDouble(t), c = f.applyAsDouble(t + 1800 - 1); r.add(new Trend.Bar(t, o, Math.max(o, c) + W, Math.min(o, c) - W, c)); }
        return r;
    }
    public static void main(String[] a) throws Exception {
        // calendario
        ok(!Trend.session(ny(2026, 12, 25, 11, 0)) && !Trend.session(ny(2026, 11, 26, 11, 0)) && !Trend.session(ny(2026, 4, 3, 11, 0)) && !Trend.session(ny(2027, 1, 1, 11, 0)), "festivi USA chiusi (Natale, Ringraziamento, Venerdi Santo, Capodanno)");
        ok(!Trend.session(ny(2026, 7, 3, 11, 0)) && !Trend.session(ny(2027, 7, 5, 11, 0)) && Trend.session(ny(2021, 12, 31, 11, 0)), "festivi spostati (4 luglio di sabato/domenica, Capodanno di sabato non si sposta)");
        ok(Trend.session(ny(2026, 11, 27, 12, 30)) && !Trend.session(ny(2026, 11, 27, 13, 0)) && Trend.session(ny(2026, 12, 24, 12, 30)) && !Trend.session(ny(2026, 12, 24, 13, 0)), "mezze giornate: chiusura alle 13");
        long wk = LocalDate.of(2026, 3, 16).atTime(14, 30).atZone(ZoneId.of("Europe/Rome")).toEpochSecond();
        ok(Trend.session(wk) && !Trend.session(wk - 1800), "ora legale disallineata (marzo): apertura alle 14:30 italiane");
        ok(Trend.nextOpen(ny(2026, 12, 31, 17, 0)) == ny(2027, 1, 4, 9, 30), "prossima apertura dopo Capodanno: lunedi 4 gennaio");

        // casi limite con prezzi costruiti
        long s0 = ny(2026, 1, 5, 0, 0), end = ny(2026, 6, 1, 0, 0), up = ny(2026, 4, 14, 20, 0), crash = ny(2026, 4, 18, 12, 0);
        List<Trend.Bar> none = new ArrayList<>();
        java.util.function.LongToDoubleFunction f = t -> t < up ? 1000 : t < crash ? 1010 : 900;
        List<Trend.Bar> btc = flat(s0, end, f);
        Trend.Result r = Trend.run(two(none, btc), ny(2026, 4, 1, 0, 0), 250);
        ok(r.trades.size() == 1, "rottura di notte: un solo trade (" + r.trades.size() + ")");
        Trend.Trade t = r.trades.get(0);
        ok(t.tIn == ny(2026, 4, 15, 9, 30) && t.in == 1010, "ingresso all'apertura di borsa del mattino dopo");
        ok(t.tOut == ny(2026, 4, 20, 9, 30) && t.out == 900 && t.gap, "crollo nel weekend: esce lunedi 9:30 al prezzo di apertura, non allo stop");
        ok(Math.abs(r.balance - 250 - t.pnl) < 1e-9 && t.r < -1.01, "perdita da salto maggiore di 1R contata tutta (" + String.format("%.1fR", t.r) + ")");
        Trend.Result late = Trend.run(two(none, btc), ny(2026, 4, 14, 22, 0), 250);
        ok(late.trades.isEmpty(), "segnale precedente all'avvio: ignorato");

        // tasse: sale, si compra, poi forte guadagno; una perdita precedente si scala
        java.util.function.LongToDoubleFunction up2 = x -> x < up ? 1000 : x < crash ? 1010 : 1300 + (x - crash) / 1e6;
        Trend.Result tx = Trend.run(two(none, flat(s0, ny(2026, 5, 1, 0, 0), x -> x >= ny(2026, 4, 28, 0, 0) ? 1100 : up2.applyAsDouble(x))), ny(2026, 4, 1, 0, 0), 250);
        Trend.Trade q1 = tx.trades.get(0); double lordo = q1.r * q1.notional * (q1.in - q1.sl0) / q1.in;
        ok(q1.pnl > 0 && Math.abs(q1.pnl - lordo * (1 - Trend.FX) * (1 - Trend.TAX)) < 1e-6, "guadagno: tolti cambio 0,5% e tasse 26%");
        ok(t.tax == 0 && r.tax == 0 && t.pnl < 0, "perdita: nessuna tassa");

        // blocco al -35% con due posizioni
        java.util.function.LongToDoubleFunction g = x -> x < up ? 1000 : x < crash ? 1012 : x < ny(2026, 5, 20, 20, 0) ? 300 : 1100;
        W = 6;
        Trend.Result bl = Trend.run(two(flat(s0, end, g), flat(s0, end, g)), ny(2026, 4, 1, 0, 0), 250);
        long opened = bl.events.stream().filter(e -> e.type == Trend.Event.OPEN).count(), blk = bl.events.stream().filter(e -> e.type == Trend.Event.BLOCK).count();
        ok(bl.blocked && blk == 1 && opened == 2 && bl.trades.size() == 2, "blocco -35% con due posizioni aperte: chiuse entrambe, un avviso, nessun nuovo trade (aperti " + opened + ")");
        long bt = bl.events.stream().filter(e -> e.type == Trend.Event.BLOCK).findFirst().get().t;
        ok(bt < bl.trades.get(0).tOut, "il blocco scatta anche con le perdite ancora aperte, prima della chiusura");
        double no = bl.trades.get(0).notional + bl.trades.get(1).notional;
        ok(no * Trend.MARGIN <= 250 * Trend.MAXMARGIN + 1e-6, "margine massimo rispettato (" + String.format("%.0f$ di margine", no * .2) + ")");
        // ultimo M30 in corso: la candela di segnale non chiusa non deve contare
        List<Trend.Bar> cut = new ArrayList<>(btc.subList(0, (int) ((up - s0) / 1800) + 1));
        List<Trend.Sig> sg = Trend.signals(cut, 1);
        ok(sg.get(sg.size() - 1).end <= up, "candela non ancora chiusa: esclusa dai segnali");
        ok(Trend.run(two(none, none), s0, 250).balance == 250, "nessun dato: nessun errore");

        // ETHUSD per MT4: orari, stop, obiettivo, lotti, una posizione alla volta
        W = 3; long e0 = ny(2026, 1, 5, 0, 0), night = LocalDate.of(2026, 4, 15).atTime(2, 0).atZone(ZoneId.of("Europe/Rome")).toEpochSecond();
        Trend.Result eu = Eth.run(flat(e0, ny(2026, 5, 20, 0, 0), x -> x < night ? 1000 : x < night + 86400 * 3 ? 1006 : 1200), ny(2026, 4, 1, 0, 0), 250, new Eth.Plan());
        Trend.Trade q2 = eu.trades.get(0);
        ok(ZonedDateTime.ofInstant(Instant.ofEpochSecond(q2.tIn), ZoneId.of("Europe/Rome")).getHour() == 8, "ETH: segnale di notte, compra alle 8");
        ok(q2.r > 7.9 - 1.5 && q2.tax > 0, "ETH: esce all'obiettivo o meglio, con tasse (" + String.format("%.1fR", q2.r) + ")");
        Trend.Result ed = Eth.run(flat(e0, ny(2026, 5, 20, 0, 0), x -> x < night ? 1000 : x < night + 86400 ? 1006 : 900), ny(2026, 4, 1, 0, 0), 250, new Eth.Plan());
        ok(ed.trades.size() == 1 && ed.trades.get(0).gap && ed.trades.get(0).tax == 0, "ETH: crollo oltre lo stop contato al prezzo vero");
        ok(Eth.lots(250, 1.1, 1580, 60) == 0.04 && Eth.lots(50, 1.1, 1580, 60) == 0 && Eth.lots(250, 1.1, 1580, 1) * 1580 * 0.5 <= 250 * 1.1 * 0.4 && Eth.lots(250, 0, 1580, 60) == 0, "ETH: lotti giusti, zero se il conto e' troppo piccolo, margine al massimo 40%");

        if (a.length == 0) { System.out.println(okc + " ok, " + bad + " errori"); if (bad > 0) System.exit(1); return; }
        String d = a[0];
        List<Trend.Bar>[] dat = two(read(d + "/Oro.csv"), read(d + "/Bitcoin.csv"));
        long from = LocalDate.of(2021, 3, 15).atStartOfDay(ZoneId.of("Europe/Rome")).toEpochSecond();
        long T0 = System.nanoTime(); Trend.Result R = Trend.run(dat, from, 250); System.out.println("ricalcolo 5 anni ms " + (System.nanoTime() - T0) / 1000000);
        try (PrintWriter w = new PrintWriter(d + "/java.csv")) { for (Trend.Trade x : R.trades) w.println(x.leg + "," + x.tIn + "," + x.tOut + "," + x.in + "," + x.out + "," + x.r + "," + x.pnl + "," + x.gap); }
        System.out.printf("saldo 250 -> %.0f, calo max %.0f%%, trade %d%n", R.balance, R.maxDd * 100, R.trades.size());
        // replay a pezzi: aprendo l'app in momenti diversi la storia non deve cambiare
        int diff = 0, chk = 0; Random rnd = new Random(1);
        for (int k = 0; k < 40; k++) {
            int cg = 8000 + rnd.nextInt(dat[0].size() - 8000); long tc = dat[0].get(cg).t; int cb = 0; while (cb < dat[1].size() && dat[1].get(cb).t <= tc) cb++;
            Trend.Result q = Trend.run(two(dat[0].subList(0, cg + 1), dat[1].subList(0, cb)), from, 250);
            for (int i = 0; i < q.trades.size(); i++) { chk++; if (q.trades.get(i).tOut != R.trades.get(i).tOut || q.trades.get(i).pnl != R.trades.get(i).pnl) diff++; }
        }
        ok(diff == 0, "storia identica aprendo l'app in 40 momenti diversi (" + chk + " trade controllati)");
        Files.writeString(Paths.get(d + "/trend.json"), Trend.json(R, from, dat[0].get(dat[0].size() - 1).t, 1.1));
        String[] sy = {"Oro", "EURUSD", "Solana"}; double[] co = {.45, .0001, .003};
        for (int i = 0; i < 3; i++) { List<Trend.Bar> z = read(d + "/z_" + sy[i] + ".csv");
            for (int top = 1; top >= 0; top--) for (int be = 1; be >= 0; be--) {
                Zone.Result q = Zone.run(z, top == 1, 6, be == 1, co[i], i == 2);
                double gp = 0, gm = 0, np = 0, nm = 0; for (Zone.Trade x : q.trades) { if (x.gross > 0) gp += x.gross; else gm -= x.gross; if (x.net > 0) np += x.net; else nm -= x.net; }
                System.out.printf("%s %s BE%d trade %d PF lordo %.2f netto %.2f totale netto %.0fR%n", sy[i], top == 1 ? "Sul massimo" : "Conferma", be, q.trades.size(), gp / gm, np / nm, np - nm);
                if (i == 0 && be == 1) try (PrintWriter w = new PrintWriter(d + "/zone_" + top + ".csv")) { for (Zone.Trade x : q.trades) w.println(x.e + "," + x.x + "," + x.dir + "," + x.in + "," + x.gross); }
            }
            if (i == 0) { List<Trend.Bar> w = z.subList(z.size() - 1000, z.size()); Files.writeString(Paths.get(d + "/zone.json"), Zone.json(w, null, Zone.run(w, true, 6, true, .45, false), w.get(999).t + 400)); }
        }
        System.out.println(okc + " ok, " + bad + " errori"); if (bad > 0) System.exit(1);
    }
}
