package it.essentialapp.copiamt4;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Apre UN ordine EURUSD su MetaTrader 4 toccando lo schermo. Se una sola cosa non torna si ferma e avvisa.
 * Il pulsante Compra/Vendi e' toccabile solo in invio vero, dal passo 8, una volta sola e dopo aver riletto tutto.
 */
public class Flow {
    public interface Scr {
        N root(); boolean open(); void back(); void tap(N n); void hold(N n); void set(N n, String v); void later(Runnable r, long ms); long now();
        boolean stillReal(); double peak(double balance); void stopAll(); void end(boolean ok, boolean sent, String msg, String log);
    }
    static final double DRIFT = 10 * Sig.PIP, SPREAD = 2 * Sig.PIP, KILL = 0.30; static final String SYM = "eurusd";
    static final Pattern BAL = Pattern.compile("(bilancio|balance)[^0-9]{0,12}([0-9]+[.,][0-9]{2})");

    private final Scr s; private final Sig g; private final boolean real; private final double risk; private final long t0; private final StringBuilder log = new StringBuilder();
    private int step, tries, before; private boolean sent, over; private double lots, sl, tp; private String vol = "";

    public Flow(Scr s, Sig g, boolean real, double risk) { this.s = s; this.g = g; this.real = real; this.risk = risk; t0 = s.now(); }

    static String f2(double v) { return String.format(Locale.US, "%.2f", v); }
    static String f5(double v) { return String.format(Locale.US, "%.5f", v); }
    private void note(String x) { log.append(String.format(Locale.US, "%5.1fs %s%n", (s.now() - t0) / 1000.0, x)); }
    private void next(int st, long ms) { step = st; tries = 0; s.later(this::tick, ms); }
    private void retry(long ms, int max, String why) { if (++tries > max) fail(why); else s.later(this::tick, ms); }
    private void tick() { if (over) return; try { run(); } catch (Throwable e) { fail("errore: " + e); } }
    private void fail(String why) { note("FERMATO: " + why); end(false, sent ? "ORDINE GIÀ INVIATO, ma " + why + ". Controlla subito MT4." : "Non ho aperto nulla: " + why + "."); }
    private void end(boolean ok, String msg) { if (over) return; over = true; s.end(ok, sent, msg, log.toString()); }
    private String side() { return g.dir > 0 ? "BUY" : "SELL"; }
    private String btn() { return g.dir > 0 ? "button_buy" : "button_sell"; }

    public void start() {
        note((real ? "INVIO VERO " : "PROVA ") + side() + " " + g.module + " da " + f5(g.entry));
        if (!s.open()) { fail("non riesco ad aprire MetaTrader 4"); return; }
        next(1, 2500);
    }
    private void tap(N n) {
        if (n.id.endsWith(":id/button_buy") || n.id.endsWith(":id/button_sell")) { note("BLOCCATO un tocco su Compra/Vendi"); return; }
        s.tap(n);
    }
    static boolean trade(String all) { return (all.contains("bilancio") || all.contains("balance")) && (all.contains("margine") || all.contains("margin")); }
    static boolean order(List<N> ns) { return N.byId(ns, "button_buy") != null || N.byId(ns, "button_sell") != null || N.byId(ns, "amount_edit") != null; }
    static N[] fields(List<N> ns) { N a = N.child(N.byId(ns, "sl"), "price_edit"), b = N.child(N.byId(ns, "tp"), "price_edit"); return a != null && b != null ? new N[]{a, b} : null; }
    /** Righe EURUSD nella pagina Operazioni (piu' elementi alla stessa altezza = una riga). */
    static int positions(List<N> ns) {
        List<Integer> ys = new ArrayList<>();
        for (N n : ns) if (n.low().startsWith(SYM)) { boolean dup = false; for (int y : ys) if (Math.abs(y - n.cy()) < 60) dup = true; if (!dup) ys.add(n.cy()); }
        return ys.size();
    }

    private void run() {
        if (s.now() - t0 > 90_000) { fail("tempo scaduto"); return; }
        N root = s.root(); if (root == null) { retry(700, 12, "MT4 non risponde"); return; }
        List<N> ns = new ArrayList<>(); root.collect(ns); String all = N.all(ns);
        switch (step) {
            case 1: {                                                            // pagina Operazioni
                if (all.contains("gestisci account") || all.contains("manage account") || all.contains("modifica ordine") || all.contains("modify order")) { s.back(); retry(800, 6, "non riesco a tornare alla pagina Operazioni"); return; }
                if (all.contains("ti piace metatrader") || all.contains("do you like metatrader")) { N no = N.starts(ns, "no, non", "no, not", "not really"); if (no != null) tap(no); else s.back(); retry(800, 6, "non chiudo il riquadro di MT4"); return; }
                if (order(ns)) { N b = N.byId(ns, "actionbar_back"); if (b != null) tap(b); else s.back(); retry(900, 8, "non esco dalla schermata aperta"); return; }
                if (trade(all)) { note("Pagina Operazioni"); next(2, 400); return; }
                N tab = N.desc(ns, "trade", "operazioni"); if (tab == null) tab = N.tab(root, ns, 2);
                if (tab != null) tap(tab); else s.back();
                retry(1000, 8, "non trovo la pagina Operazioni"); return;
            }
            case 2: {                                                            // posizioni aperte, saldo, lotti
                if (!trade(all)) { next(1, 300); return; }
                before = positions(ns); note("Posizioni EURUSD già aperte: " + before);
                if (before >= 2) { if (real) { fail("ci sono già due posizioni EURUSD, il massimo dell'EA"); return; } note("In invio vero mi fermerei qui"); }
                Matcher m = BAL.matcher(all); double bal = m.find() ? N.num(m.group(2)) : 0;
                if (bal <= 0) { retry(700, 4, "non riesco a leggere il saldo su MT4"); return; }
                note("Saldo letto " + f2(bal)); double pk = real ? s.peak(bal) : bal;
                if (bal < pk * (1 - KILL)) { s.stopAll(); fail("il conto è sceso di oltre il 30% dal massimo: ho SPENTO la copia automatica"); return; }
                lots = Sig.lots(bal, risk, g.entry);
                if (lots < 0.01) { fail("con " + f2(bal) + " € il rischio scelto non basta per 0,01 lotti"); return; }
                vol = f2(lots); note("Lotti " + vol); next(3, 200); return;
            }
            case 3: {                                                            // Quotazioni -> EURUSD
                if (order(ns)) { next(5, 200); return; }
                N row = trade(all) ? null : N.starts(ns, SYM);
                if (row != null) { tap(row); note("Tocco EURUSD"); next(4, 1000); return; }
                if (trade(all) || tries == 0) { N tab = N.desc(ns, "quotes", "quotazioni"); if (tab == null) tab = N.tab(root, ns, 0); if (tab != null) { tap(tab); note("Tocco Quotazioni"); } }
                retry(1000, 7, "non trovo EURUSD: mettilo in cima alle Quotazioni di MT4"); return;
            }
            case 4: {                                                            // menu del simbolo -> Nuovo ordine
                if (order(ns)) { next(5, 300); return; }
                N b = N.starts(ns, "nuovo ordine", "new order");
                if (b != null) { tap(b); note("Tocco Nuovo ordine"); next(5, 1500); return; }
                if (tries == 3) { N row = N.starts(ns, SYM); if (row != null) { s.hold(row); note("Tengo premuto EURUSD"); } }
                retry(800, 8, "non trovo Nuovo ordine nel menu di EURUSD"); return;
            }
            case 5: {                                                            // schermata giusta?
                if (!order(ns)) { retry(700, 8, "la schermata dell'ordine non si apre"); return; }
                if (!all.contains(SYM)) { retry(700, 6, "la schermata dell'ordine non è su EURUSD"); return; }
                if (all.contains("buy limit") || all.contains("sell limit") || all.contains("buy stop") || all.contains("sell stop")) { fail("l'ordine non è a mercato: rimetti \"Esecuzione a mercato\" su MT4"); return; }
                if (N.byId(ns, btn()) == null) { retry(700, 6, "non trovo il pulsante " + side()); return; }
                double sp = spread(ns); if (sp > SPREAD) { retry(3000, 5, "spread troppo alto (" + f2(sp / Sig.PIP) + " pip)"); return; }
                note("Ordine EURUSD" + (sp > 0 ? ", spread " + f2(sp / Sig.PIP) + " pip" : ", spread non leggibile")); next(6, 300); return;
            }
            case 6: {                                                            // volume
                N v = N.byId(ns, "amount_edit"); if (v == null) { retry(500, 4, "non trovo il volume"); return; }
                if (Math.abs(N.num(v.text) - lots) < 1e-6) { note("Volume " + vol); next(7, 300); return; }
                s.set(v, vol); retry(500, 5, "il volume non diventa " + vol); return;
            }
            case 7: {                                                            // il "+" di MT4 scrive il prezzo attuale: da li' stop e obiettivo
                N[] q = fields(ns); if (q == null) { retry(500, 4, "non trovo i campi Stop Loss e Take Profit"); return; }
                double px = Math.max(N.num(q[0].text), N.num(q[1].text));
                if (px <= 0) { if (tries % 3 == 0) { N plus = N.child(N.byId(ns, tries == 6 ? "tp" : "sl"), "forward"); if (plus != null) tap(plus); } retry(450, 10, "non riesco a leggere il prezzo da MT4"); return; }
                double away = Math.abs(px - g.entry);
                if (away > DRIFT) { if (real) { fail("il prezzo si è spostato di " + f2(away / Sig.PIP) + " pip dal VPS (massimo 10): non inseguo"); return; } note("Prezzo a " + f2(away / Sig.PIP) + " pip dal segnale: in invio vero mi fermerei"); }
                sl = px - g.dir * Sig.SL; tp = px + g.dir * Sig.TP; s.set(q[0], f5(sl)); s.set(q[1], f5(tp)); note("Prezzo " + f5(px) + ", SL " + f5(sl) + ", TP " + f5(tp)); next(8, 700); return;
            }
            case 8: {                                                            // rilegge tutto, poi preme
                N v = N.byId(ns, "amount_edit"), b = N.byId(ns, btn()); N[] q = fields(ns);
                if (!all.contains(SYM)) { fail("ricontrollo: simbolo diverso da EURUSD"); return; }
                if (v == null || Math.abs(N.num(v.text) - lots) > 1e-6) { fail("ricontrollo: volume sbagliato"); return; }
                if (q == null || Math.abs(N.num(q[0].text) - sl) > 1.1e-5 || Math.abs(N.num(q[1].text) - tp) > 1.1e-5) { fail("ricontrollo: stop o obiettivo non scritti"); return; }
                if (b == null) { fail("ricontrollo: pulsante " + side() + " sparito"); return; }
                String w = b.low(); if (!(g.dir > 0 ? w.startsWith("buy") || w.startsWith("compra") : w.startsWith("sell") || w.startsWith("vendi"))) { fail("ricontrollo: il pulsante dice \"" + b.label() + "\""); return; }
                String what = side() + " EURUSD " + vol + ", stop " + f5(sl) + ", obiettivo " + f5(tp);
                if (!real) { s.back(); end(true, "Prova riuscita: avrei inviato " + what + "."); return; }
                if (!s.stillReal()) { fail("copia automatica spenta nel frattempo"); return; }
                sent = true; note("PREMO " + side()); s.tap(b); next(9, 1500); return;
            }
            case 9: {                                                            // riquadro di conferma di MT4
                N ok = N.exact(ns, "ok", "fatto", "done", "chiudi"); if (ok != null) { tap(ok); next(10, 1200); return; }
                if (tries >= 6 || trade(all)) { next(10, 300); return; }
                retry(800, 7, "MT4 non conferma"); return;
            }
            case 10: {                                                           // la posizione c'e' davvero?
                if (!trade(all)) { if (tries < 2) s.back(); else { N t = N.tab(root, ns, 2); if (t != null) tap(t); } retry(900, 7, "non torno alla pagina Operazioni"); return; }
                if (positions(ns) > before) { end(true, "Aperta " + side() + " EURUSD " + vol + ", stop " + f5(sl) + ", obiettivo " + f5(tp) + "."); return; }
                retry(900, 7, "non vedo la nuova posizione"); return;
            }
        }
    }
    /** Spread se Denaro e Lettera si leggono, altrimenti 0. */
    private double spread(List<N> ns) {
        List<Double> p = new ArrayList<>(); for (N n : ns) { if (n.edit) continue; double v = N.num(n.label()); if (v > 0 && Math.abs(v / g.entry - 1) < 0.05) p.add(v); }
        return p.size() < 2 ? 0 : Math.abs(p.get(1) - p.get(0));
    }
}
