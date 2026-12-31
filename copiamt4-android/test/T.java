import it.essentialapp.copiamt4.*;
import java.util.*;

/** Prove: lettura delle notifiche vere del VPS e apertura su un MetaTrader 4 finto. */
public class T {
    static int ok = 0, bad = 0;
    static void is(String n, boolean c) { if (c) ok++; else { bad++; System.out.println("ERRORE: " + n); } }

    static class Fake implements Flow.Scr {
        String page = "chart"; double price = 1.0745, bal = 250.00, peak = 0, spread = 0.00005; String vol = "0.10", sl = "", tp = ""; List<String> pos = new ArrayList<>(); String sym = "EURUSD", other = "GOLD";
        boolean on = true, ignoreSet = false, rate = false, reject = false, noConfirm = false, balHidden = false; int pressed = 0; String side = ""; long clock = 0; PriorityQueue<Object[]> q = new PriorityQueue<>((a, b) -> Long.compare((Long) a[0], (Long) b[0]));
        boolean ended, res, sent, killed; String msg = "", log = "";
        N n(N p, String text, String id, boolean click, int l, int t, int r, int b) { N x = new N(); x.text = text; x.id = id.isEmpty() ? "" : "net.metaquotes.metatrader4:id/" + id; x.click = click; x.l = l; x.t = t; x.r = r; x.b = b; x.parent = p; if (p != null) p.kids.add(x); return x; }
        public N root() {
            N r = n(null, "", "", false, 0, 0, 1080, 2400);
            if (rate) { n(r, "Ti piace MetaTrader 4?", "", false, 100, 900, 900, 1000); n(r, "No, non mi piace", "rate_no", true, 100, 1100, 900, 1200); return r; }
            if (page.equals("order")) {
                n(r, "", "actionbar_back", true, 0, 80, 100, 180); n(r, sym, "symbol", true, 120, 80, 600, 180); n(r, "Esecuzione a mercato", "", true, 0, 200, 1080, 300);
                N v = n(r, vol, "amount_edit", false, 400, 320, 700, 400); v.edit = true;
                n(r, Flow1(price), "bid", false, 100, 420, 500, 500); n(r, Flow1(price + spread), "ask", false, 600, 420, 1000, 500);
                N a = n(r, "", "sl", false, 0, 520, 540, 620); N e = n(a, sl, "price_edit", false, 100, 520, 400, 620); e.edit = true; n(a, "+", "forward", true, 420, 520, 520, 620);
                N c = n(r, "", "tp", false, 540, 520, 1080, 620); e = n(c, tp, "price_edit", false, 640, 520, 940, 620); e.edit = true; n(c, "+", "forward", true, 960, 520, 1060, 620);
                n(r, "SELL DA MERCATO", "button_sell", true, 0, 2250, 540, 2400); n(r, "BUY DA MERCATO", "button_buy", true, 540, 2250, 1080, 2400); return r;
            }
            if (page.equals("confirm")) { n(r, "fatto a 1.07450", "", false, 0, 1000, 1080, 1100); n(r, "OK", "button_ok", true, 0, 2250, 1080, 2400); return r; }
            if (page.equals("menu")) { n(r, "EURUSD: Euro vs US Dollar", "", false, 100, 800, 900, 880); n(r, "Nuovo ordine", "", true, 100, 900, 900, 1000); n(r, "Grafico", "", true, 100, 1010, 900, 1100); return r; }
            if (page.equals("quotes")) { N g = n(r, "", "", true, 0, 300, 1080, 450); n(g, other, "", false, 0, 300, 300, 380); g = n(r, "", "row_eu", true, 0, 460, 1080, 610); n(g, "EURUSD", "", false, 0, 460, 300, 540); }
            if (page.equals("trade")) {
                if (!balHidden) n(r, "Bilancio:", "", false, 0, 300, 300, 350); else n(r, "Bilancio", "", false, 0, 300, 300, 350); if (!balHidden) n(r, String.format(Locale.US, "%,.2f", bal).replace(',', ' '), "", false, 600, 300, 1000, 350); n(r, "Margine libero:", "", false, 0, 360, 300, 400);
                int y = 700; for (String p : pos) { n(r, p, "", true, 0, y, 700, y + 60); n(r, "1.07450 → 1.07460", "", false, 0, y + 60, 700, y + 110); y += 150; }
            }
            for (int i = 0; i < 5; i++) n(r, "", "tab" + i, true, i * 216, 2280, i * 216 + 216, 2400);
            return r;
        }
        static String Flow1(double v) { return String.format(Locale.US, "%.5f", v); }
        public boolean open() { return true; }
        public void back() { if (page.equals("order") || page.equals("menu")) page = "quotes"; else if (page.equals("confirm")) page = "quotes"; }
        public void tap(N x) {
            String i = x.id.replaceAll(".*id/", "");
            if (rate) { rate = false; return; }
            if (i.equals("tab0")) page = "quotes"; else if (i.equals("tab2")) page = "trade"; else if (i.startsWith("tab")) page = "chart";
            else if (i.equals("actionbar_back")) page = "quotes";
            else if (x.text.equals("EURUSD") && page.equals("quotes")) page = "menu"; else if (x.text.equals("Nuovo ordine")) page = "order";
            else if (i.equals("forward")) { if (x.parent.id.endsWith("/sl")) sl = Flow1(price); else tp = Flow1(price); }
            else if (i.equals("button_ok")) page = "trade";
            else if (i.equals("button_buy") || i.equals("button_sell")) { pressed++; side = i.substring(7); if (!reject) pos.add("EURUSD, " + side + " " + vol); page = noConfirm ? "trade" : "confirm"; }
        }
        public void hold(N x) { }
        public void set(N x, String v) { if (ignoreSet && x.parent != null && x.parent.id.endsWith("/sl")) return; if (x.id.endsWith("amount_edit")) vol = v; else if (x.parent.id.endsWith("/sl")) sl = v; else tp = v; }
        public void later(Runnable r, long ms) { q.add(new Object[]{clock + ms, r}); }
        public long now() { return clock; }
        public boolean stillReal() { return on; }
        public double peak(double b) { return peak = Math.max(peak, b); }
        public void stopAll() { killed = true; }
        public void end(boolean a, boolean b, String m, String l) { ended = true; res = a; sent = b; msg = m; log = l; }
        Fake go(int dir, boolean real, double entry) { Sig g = new Sig(); g.dir = dir; g.entry = entry; g.module = "AT44_OMEGA"; new Flow(this, g, real, 1.5).start(); int k = 0; while (!q.isEmpty() && k++ < 5000) { Object[] o = q.poll(); clock = (Long) o[0]; ((Runnable) o[1]).run(); } return this; }
    }

    public static void main(String[] a) {
        String real = "added order #1234567890 sell 0.02 EURUSD at market sl: 1.07748 tp: 1.06848, AT44_OMEGA";
        List<Sig> l = Sig.parse(real, 100); is("notifica 16/12", l.size() == 1 && l.get(0).dir == -1 && Math.abs(l.get(0).entry - 1.07448) < 1e-6 && l.get(0).module.equals("AT44_OMEGA") && l.get(0).vpsLots == 0.02);
        l = Sig.parse("added order #1 sell 0.05 EURUSD at market sl: 1.06030 tp: 1.05130, AT44_OMEGA", 1); is("notifica 31/12", l.size() == 1 && Math.abs(l.get(0).entry - 1.0573) < 1e-6);
        l = Sig.parse("added order #1 buy 0.01 EURUSD at market sl: 1.07000 tp: 1.07900, EA_EMA", 1); is("buy EMA", l.size() == 1 && l.get(0).dir == 1 && Math.abs(l.get(0).entry - 1.073) < 1e-6);
        for (String s : new String[]{"added order #1 buy 0.02 EURUSD at 1.06848, [tp 1.06848], due take profit", "deal #1 sell 0.02 EURUSD at 1.07448 done, based on order #1 sell 0.02 EURUSD at market", "added order #1 sell 0.01 GOLD at market sl: 3859.0 tp: 3769.0, AT44_OMEGA",
                "added order #1 sell 0.02 EURUSD at market sl: 1.07748 tp: 1.06848", "added order #1 buy 0.02 EURUSD at market sl: 1.07748 tp: 1.06848, AT44_OMEGA", "added order #1 sell 0.02 EURUSD at market sl: 1.08748 tp: 1.06848, AT44_OMEGA", "position sell 0.04 EURUSD modified: sl: 1.09030, tp: 1.07609 -> sl: 1.09030, tp: 1.07994", "This is a test message", ""})
            is("da ignorare: " + s, Sig.parse(s, 1).isEmpty());
        is("due insieme", Sig.parse(real + "\n" + real.replace("AT44_OMEGA", "EA_EMA"), 1).size() == 2);
        is("lotti 250", Sig.lots(250, 1.5, 1.07) == 0.01); is("lotti 100", Sig.lots(100, 1.5, 1.07) == 0); is("lotti 1000", Sig.lots(1000, 1.5, 1.07) == 0.05); is("lotti 600", Sig.lots(600, 1.5, 1.07) == 0.03);

        for (int d : new int[]{1, -1}) for (String pg : new String[]{"chart", "trade", "quotes", "order", "menu"}) {
            Fake f = new Fake(); f.page = pg; f.go(d, true, 1.0745); is("vero " + d + " da " + pg + ": " + f.msg, f.res && f.sent && f.pressed == 1 && f.side.equals(d > 0 ? "buy" : "sell") && f.pos.size() == 1 && f.vol.equals("0.01") && Math.abs(Double.parseDouble(f.sl) - (1.0745 - d * .003)) < 1e-6 && Math.abs(Double.parseDouble(f.tp) - (1.0745 + d * .006)) < 1e-6);
            f = new Fake(); f.page = pg; f.go(d, false, 1.0745); is("prova " + d + " da " + pg + ": " + f.msg, f.res && !f.sent && f.pressed == 0);
        }
        Fake f = new Fake(); f.rate = true; f.go(1, true, 1.0745); is("riquadro voto", f.res && f.pressed == 1);
        f = new Fake(); f.noConfirm = true; f.go(1, true, 1.0745); is("senza conferma", f.res && f.pressed == 1);
        f = new Fake(); f.bal = 1250.5; f.go(1, true, 1.0745); is("saldo con migliaia " + f.vol, f.res && f.vol.equals("0.06"));
        f = new Fake(); f.pos.add("EURUSD, sell 0.01"); f.go(1, true, 1.0745); is("seconda posizione", f.res && f.pressed == 1 && f.pos.size() == 2);
        // tutti i casi in cui NON deve premere
        f = new Fake(); f.go(1, true, 1.0760); is("prezzo scappato", !f.res && f.pressed == 0 && f.msg.contains("inseguo"));
        f = new Fake(); f.spread = 0.0004; f.go(1, true, 1.0745); is("spread alto", !f.res && f.pressed == 0 && f.msg.contains("spread"));
        f = new Fake(); f.pos.add("EURUSD, sell 0.01"); f.pos.add("EURUSD, buy 0.01"); f.go(1, true, 1.0745); is("due posizioni", !f.res && f.pressed == 0);
        f = new Fake(); f.sym = "GBPUSD"; f.go(1, true, 1.0745); is("simbolo diverso", !f.res && f.pressed == 0);
        f = new Fake(); f.ignoreSet = true; f.go(1, true, 1.0745); is("stop non scritto", !f.res && f.pressed == 0);
        f = new Fake(); f.balHidden = true; f.go(1, true, 1.0745); is("saldo nascosto", !f.res && f.pressed == 0);
        f = new Fake(); f.bal = 120; f.go(1, true, 1.0745); is("saldo piccolo", !f.res && f.pressed == 0);
        f = new Fake(); f.peak = 400; f.go(1, true, 1.0745); is("blocco -30%", !f.res && f.killed && f.pressed == 0);
        f = new Fake(); f.on = false; f.go(1, true, 1.0745); is("spento a meta'", !f.res && f.pressed == 0);
        f = new Fake(); f.reject = true; f.go(1, true, 1.0745); is("rifiutato da MT4", !f.res && f.sent && f.pressed == 1 && f.msg.contains("GIÀ INVIATO"));
        System.out.println(ok + " prove superate, " + bad + " errori"); if (bad > 0) System.exit(1);
    }
}
