package it.essentialapp.zonebreakeven;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.GestureDescription;
import android.app.KeyguardManager;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Path;
import android.graphics.Rect;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.view.accessibility.AccessibilityNodeInfo;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Apertura automatica su MetaTrader 4 (telefono): BUY ETHUSD con stop e obiettivo gia' nell'ordine.
 * Se una sola cosa non torna si FERMA e avvisa. Senza stop e obiettivo scritti non preme mai Compra.
 */
public class Auto {
    static final int OFF = 0, TEST = 1, REAL = 2;
    static final long MAX_AGE = 3600;                          // un'ora: nei test il ritardo fino a 60 minuti cambia poco
    static final double MAX_DRIFT = 0.25, MAX_SPREAD = 0.006;  // scarto in frazione dello stop; spread in frazione del prezzo
    static final String SYM = "ethusd";
    static volatile boolean busy = false;

    // ------------------------------------------------- quando partire
    static void signal(Context c, long t, double price, double stop) { Core.sp(c).edit().putLong("sigT", t).putFloat("sigPx", (float) price).putFloat("sigStop", (float) stop).apply(); }

    static void tryStart(Context c) {
        SharedPreferences s = Core.sp(c); int mode = s.getInt("mode", OFF); long t = s.getLong("sigT", 0);
        if (mode == OFF || busy || t == 0 || t == s.getLong("sigDone", 0)) return;
        PowerManager pm = c.getSystemService(PowerManager.class); KeyguardManager km = c.getSystemService(KeyguardManager.class);
        if (pm == null || !pm.isInteractive() || (km != null && km.isKeyguardLocked())) return;        // aspetta lo sblocco
        long age = Core.now() - t;
        if (age > MAX_AGE) { done(c, t); say(c, "⏱ Segnale ETH scaduto", "Sono passati " + age / 60 + " minuti: non apro, per non entrare tardi."); return; }
        if (Mt4.instance == null) { done(c, t); say(c, "⚠ Ordine ETH non aperto", "L'assistente MT4 è spento: attivalo in Accessibilità."); return; }
        new Thread(() -> {
            double px; try { px = Data.klines("ETHUSDT", "1m", 0, 1).get(0).c; } catch (Exception e) { return; }        // senza rete riprova al prossimo sblocco
            synchronized (Auto.class) {
                if (busy || t == s.getLong("sigDone", 0)) return;
                double p0 = s.getFloat("sigPx", 0), stop = s.getFloat("sigStop", 0);
                done(c, t);
                if (!(stop > 0) || Math.abs(px - p0) > MAX_DRIFT * stop) { say(c, "⚠ Ordine ETH non aperto", "Il prezzo si è già spostato troppo dal segnale (" + Core.p(Math.abs(px - p0)) + " $)."); return; }
                launch(c, mode == REAL, px, stop);
            }
        }).start();
    }
    static void test(Context c) {
        if (Mt4.instance == null) { say(c, "Assistente MT4 spento", "Attivalo in Accessibilità, poi riprova."); return; }
        if (busy) return;
        new Thread(() -> { try { double px = Data.klines("ETHUSDT", "1m", 0, 1).get(0).c; synchronized (Auto.class) { if (!busy) launch(c, false, px, px * 0.03); } } catch (Exception e) { say(c, "Prova non partita", "Prezzi non disponibili: controlla internet."); } }).start();
    }
    private static void launch(Context c, boolean real, double px, double stop) {
        Mt4 h = Mt4.instance; if (h == null) return; busy = true;
        new Handler(Looper.getMainLooper()).post(() -> { Auto a = new Auto(h, real, px, stop); try { a.start(); } catch (Throwable e) { a.fail("errore: " + e.getMessage()); } });
    }
    private static void done(Context c, long t) { Core.sp(c).edit().putLong("sigDone", t).commit(); }
    private static void say(Context c, String t, String x) { Core.log(c, t + " — " + x); Core.push(c, 900001, t, x); }

    // ------------------------------------------------- un'apertura
    private final Mt4 h; private final boolean real; private final double ref, stop; private final long t0 = System.currentTimeMillis();
    private final Handler ui = new Handler(Looper.getMainLooper()); private final StringBuilder log = new StringBuilder();
    private int step, tries; private boolean sent; private double lots, sl, tp; private String vol = "";

    Auto(Mt4 h, boolean real, double ref, double stop) { this.h = h; this.real = real; this.ref = ref; this.stop = stop; }

    private void note(String s) { log.append(String.format(Locale.US, "%5.1fs %s%n", (System.currentTimeMillis() - t0) / 1000.0, s)); }
    private void next(int s, long ms) { step = s; tries = 0; ui.postDelayed(this::tick, ms); }
    private void retry(long ms, int max, String why) { if (++tries > max) fail(why); else ui.postDelayed(this::tick, ms); }

    void start() {
        note(real ? "INVIO VERO" : "PROVA: non premo Compra");
        Intent i = h.getPackageManager().getLaunchIntentForPackage(Mt4.PKG);
        if (i == null) { fail("MetaTrader 4 non trovato sul telefono"); return; }
        try { h.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)); } catch (Exception e) { fail("non riesco ad aprire MetaTrader 4"); return; }
        next(1, 2500);
    }
    private void tick() { try { run(); } catch (Throwable e) { fail("errore: " + e.getMessage()); } }
    private void back() { h.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK); }

    private void run() {
        if (System.currentTimeMillis() - t0 > 90_000) { fail("tempo scaduto"); return; }
        AccessibilityNodeInfo root = h.root(); if (root == null) { retry(700, 12, "MT4 non risponde"); return; }
        List<AccessibilityNodeInfo> ns = new ArrayList<>(); collect(root, ns, 0); String all = all(ns);
        switch (step) {
            case 1: {                                                                   // pagina Operazioni
                if (all.contains("gestisci account") || all.contains("manage account") || all.contains("modifica ordine") || all.contains("modify order")) { back(); retry(800, 6, "non riesco a tornare alla pagina Operazioni"); return; }
                if (all.contains("ti piace metatrader") || all.contains("do you like metatrader")) { AccessibilityNodeInfo no = starts(ns, "no, non", "no, not", "not really"); if (no != null) click(no); else back(); retry(800, 6, "non chiudo il riquadro di MT4"); return; }
                if (trade(all)) { note("Pagina Operazioni"); next(2, 400); return; }
                if (order(ns)) { AccessibilityNodeInfo b = byId(ns, "actionbar_back"); if (b != null) click(b); else back(); retry(900, 8, "non esco dalla schermata aperta"); return; }
                AccessibilityNodeInfo tab = desc(ns, "trade", "operazioni"); if (tab == null) tab = tab(root, ns, 2);
                if (tab != null) click(tab); else back();
                retry(1000, 8, "non trovo la pagina Operazioni"); return;
            }
            case 2: {                                                                   // posizioni gia' aperte, saldo, lotti
                if (!trade(all)) { next(1, 300); return; }
                if (POS.matcher(all).find()) { if (real) { fail("c'è già una posizione ETHUSD aperta: una sola alla volta"); return; } note("C'è già una posizione ETHUSD (in invio vero mi fermerei)"); }
                SharedPreferences s = Core.sp(h); double set = s.getFloat("saldo", 250), eur = s.getFloat("eur", 1f), use = set; Matcher m = BAL.matcher(all);
                if (m.find()) {
                    double b = num(m.group(2)), peak = Math.max(s.getFloat("picco", 0), (float) b); note("Saldo letto " + f(b)); use = Math.min(set, b);
                    if (real) { s.edit().putFloat("picco", (float) peak).apply();
                        if (b < peak * (1 - Eth.KILL)) { s.edit().putInt("mode", OFF).apply(); fail("il conto è sceso di oltre il 25% dal massimo: ho SPENTO l'apertura automatica"); return; } }
                } else if (real) { fail("non riesco a leggere il saldo su MT4"); return; } else note("Saldo non leggibile (in invio vero mi fermerei)");
                lots = Eth.lots(use, eur, ref, stop);
                if (lots < 0.01) { fail("con " + f(use) + " il rischio dell'1% non basta nemmeno per 0,01 lotti"); return; }
                vol = f(lots); note("Lotti " + vol + ", stop a " + f(stop) + " $"); next(3, 200); return;
            }
            case 3: {                                                                   // Quotazioni -> ETHUSD
                if (order(ns)) { next(5, 200); return; }
                AccessibilityNodeInfo row = trade(all) ? null : starts(ns, SYM);
                if (row != null) { click(row); note("Tocco ETHUSD"); next(4, 1000); return; }
                if (trade(all) || tries == 0) { AccessibilityNodeInfo tab = desc(ns, "quotes", "quotazioni"); if (tab == null) tab = tab(root, ns, 0); if (tab != null) { click(tab); note("Tocco Quotazioni"); } }
                else for (AccessibilityNodeInfo n : ns) if (n.isScrollable()) { n.performAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD); break; }
                retry(1000, 9, "non trovo ETHUSD: aggiungilo alle Quotazioni di MT4"); return;
            }
            case 4: {                                                                   // menu del simbolo -> Nuovo ordine
                if (order(ns)) { next(5, 300); return; }
                AccessibilityNodeInfo b = starts(ns, "nuovo ordine", "new order"); if (b == null) b = desc(ns, "nuovo ordine", "new order");
                if (b != null) { click(b); note("Tocco Nuovo ordine"); next(5, 1500); return; }
                if (tries == 3) { AccessibilityNodeInfo row = starts(ns, SYM); if (row != null) { press(row, 900); note("Tengo premuto ETHUSD"); } }
                retry(800, 8, "non trovo Nuovo ordine nel menu di ETHUSD"); return;
            }
            case 5: {                                                                   // schermata ordine giusta?
                if (!order(ns)) { retry(700, 8, "la schermata dell'ordine non si apre"); return; }
                if (!all.contains(SYM)) { retry(700, 6, "la schermata dell'ordine non è su ETHUSD: non invio"); return; }
                if (all.contains("buy limit") || all.contains("sell limit")) { fail("l'ordine non è a mercato: rimetti \"Esecuzione a mercato\" su MT4"); return; }
                if (byId(ns, "button_buy") == null) { retry(700, 6, "non trovo il pulsante Compra"); return; }
                double sp = spread(ns); if (sp > MAX_SPREAD) { fail("spread troppo alto (" + Core.p(sp * 100) + "%)"); return; }
                note("Ordine ETHUSD" + (sp > 0 ? ", spread " + Core.p(sp * 100) + "%" : ", spread non leggibile")); next(6, 300); return;
            }
            case 6: {                                                                   // volume
                AccessibilityNodeInfo v = byId(ns, "amount_edit"); if (v == null) { retry(500, 4, "non trovo il volume"); return; }
                if (Math.abs(num(raw(v)) - lots) < 1e-6) { note("Volume " + vol); next(7, 300); return; }
                set(v, vol); retry(500, 5, "il volume non diventa " + vol); return;
            }
            case 7: {                                                                   // stop e obiettivo: il "+" mette il prezzo attuale
                AccessibilityNodeInfo[] q = fields(ns); if (q == null) { retry(500, 4, "non trovo i campi Stop Loss e Take Profit"); return; }
                double px = Math.max(num(raw(q[0])), num(raw(q[1])));
                if (px <= 0) { if (tries % 3 == 0) { AccessibilityNodeInfo plus = child(byId(ns, tries == 6 ? "tp" : "sl"), "forward"); if (plus != null) click(plus); } retry(450, 10, "non riesco a leggere il prezzo da MT4"); return; }
                if (Math.abs(px / ref - 1) > 0.02) { fail("il prezzo su MT4 (" + f(px) + ") è lontano da quello atteso (" + f(ref) + ")"); return; }
                sl = r2(px - stop); tp = r2(px + Eth.TP * stop); set(q[0], f(sl)); set(q[1], f(tp)); note("Prezzo " + f(px) + ", SL " + f(sl) + ", TP " + f(tp)); next(8, 700); return;
            }
            case 8: {                                                                   // ricontrollo di tutto, poi Compra
                AccessibilityNodeInfo v = byId(ns, "amount_edit"), b = byId(ns, "button_buy"); AccessibilityNodeInfo[] q = fields(ns);
                if (!all.contains(SYM)) { fail("ricontrollo: simbolo diverso da ETHUSD"); return; }
                if (v == null || Math.abs(num(raw(v)) - lots) > 1e-6) { fail("ricontrollo: volume sbagliato"); return; }
                if (q == null || Math.abs(num(raw(q[0])) - sl) > 0.005 || Math.abs(num(raw(q[1])) - tp) > 0.005 || !(sl > 0 && sl < tp)) { fail("ricontrollo: stop o obiettivo non scritti"); return; }
                if (b == null) { fail("ricontrollo: pulsante Compra sparito"); return; }
                String bt = txt(b).toLowerCase(Locale.ROOT); if (!bt.startsWith("buy") && !bt.startsWith("compra")) { fail("ricontrollo: il pulsante dice \"" + txt(b) + "\""); return; }
                String what = "BUY ETHUSD " + vol + ", stop " + f(sl) + ", obiettivo " + f(tp);
                if (!real) { back(); finish(true, "Prova riuscita: avrei inviato " + what + "."); return; }
                if (Core.sp(h).getInt("mode", OFF) != REAL) { fail("apertura automatica spenta nel frattempo"); return; }
                sent = true; note("PREMO Compra"); click(b); next(9, 1500); return;
            }
            case 9: {                                                                   // conferma di MT4
                AccessibilityNodeInfo ok = exact(ns, "ok", "fatto", "done", "chiudi");
                if (ok != null) { click(ok); next(10, 1200); return; }
                if (tries >= 6) { next(10, 300); return; }
                retry(800, 7, ""); return;
            }
            case 10: {                                                                  // la posizione c'e' davvero?
                if (!trade(all)) { if (tries < 2) back(); else { AccessibilityNodeInfo t = tab(root, ns, 2); if (t != null) click(t); } retry(900, 7, "non torno alla pagina Operazioni"); return; }
                if (POS.matcher(all).find()) { finish(true, "Aperta BUY ETHUSD " + vol + " con stop " + f(sl) + " e obiettivo " + f(tp) + "."); return; }
                retry(900, 7, "non vedo la posizione"); return;
            }
        }
    }

    private void fail(String why) { note("FERMATO: " + why); finish(false, sent ? "ORDINE GIÀ INVIATO ma " + why + ": controlla subito MT4." : "Non ho aperto nulla: " + why + "."); }
    private void finish(boolean ok, String msg) {
        ui.removeCallbacksAndMessages(null); String d = ""; try { d = h.dump(); } catch (Throwable ignored) { }
        Core.sp(h).edit().putString("mt4log", log + "\n" + d).apply(); busy = false;
        say(h, (ok ? "✅ " : "⚠ ") + (real ? "Ordine su MT4" : "Prova su MT4"), msg);
    }

    // ------------------------------------------------- leggere e toccare lo schermo
    static final Pattern POS = Pattern.compile("ethusd.{0,16}(buy|sell|compra|vendi)[ |]*[0-9]+\\.[0-9]{2}");
    static final Pattern BAL = Pattern.compile("(bilancio|balance)[^0-9]{0,12}([0-9]+[.,][0-9]{2})");
    static String f(double v) { return String.format(Locale.US, "%.2f", v); }
    static double r2(double v) { return Math.round(v * 100) / 100.0; }
    static double num(String s) { try { return Double.parseDouble(s.replaceAll("[\\s\\u00A0\\u202F\\u2009\\u2007]", "").replace(',', '.')); } catch (Exception e) { return 0; } }
    static String raw(AccessibilityNodeInfo n) { return n.getText() == null ? "" : n.getText().toString(); }
    static String txt(AccessibilityNodeInfo n) { return ((n.getText() == null ? "" : n.getText() + " ") + (n.getContentDescription() == null ? "" : n.getContentDescription())).trim(); }
    static void collect(AccessibilityNodeInfo n, List<AccessibilityNodeInfo> o, int d) { if (n == null || d > 40) return; o.add(n); for (int i = 0; i < n.getChildCount(); i++) collect(n.getChild(i), o, d + 1); }
    static String all(List<AccessibilityNodeInfo> ns) { StringBuilder s = new StringBuilder(); for (AccessibilityNodeInfo n : ns) { String t = txt(n); if (!t.isEmpty()) s.append(t).append(" | "); } return norm(s.toString()); }
    static String norm(String s) { return s.toLowerCase(Locale.ROOT).replaceAll("(?<=\\d)[\\s\\u00A0\\u202F\\u2009\\u2007](?=\\d{3}\\b)", ""); }
    static boolean trade(String all) { return (all.contains("bilancio") || all.contains("balance")) && (all.contains("margine") || all.contains("margin")); }
    static boolean order(List<AccessibilityNodeInfo> ns) { return byId(ns, "button_buy") != null || byId(ns, "button_sell") != null || byId(ns, "amount_edit") != null; }
    static AccessibilityNodeInfo byId(List<AccessibilityNodeInfo> ns, String id) { for (AccessibilityNodeInfo n : ns) { String r = n.getViewIdResourceName(); if (r != null && r.endsWith(":id/" + id)) return n; } return null; }
    static AccessibilityNodeInfo child(AccessibilityNodeInfo r, String id) { if (r == null) return null; List<AccessibilityNodeInfo> l = new ArrayList<>(); collect(r, l, 0); return byId(l, id); }
    static AccessibilityNodeInfo[] fields(List<AccessibilityNodeInfo> ns) { AccessibilityNodeInfo a = child(byId(ns, "sl"), "price_edit"), b = child(byId(ns, "tp"), "price_edit"); return a != null && b != null ? new AccessibilityNodeInfo[]{a, b} : null; }
    static AccessibilityNodeInfo starts(List<AccessibilityNodeInfo> ns, String... w) { for (AccessibilityNodeInfo n : ns) { String t = txt(n).toLowerCase(Locale.ROOT); for (String x : w) if (t.startsWith(x)) return n; } return null; }
    static AccessibilityNodeInfo exact(List<AccessibilityNodeInfo> ns, String... w) { for (AccessibilityNodeInfo n : ns) { String t = txt(n).toLowerCase(Locale.ROOT); for (String x : w) if (t.equals(x)) return n; } return null; }
    static AccessibilityNodeInfo desc(List<AccessibilityNodeInfo> ns, String... w) { for (AccessibilityNodeInfo n : ns) if (n.getContentDescription() != null) { String t = n.getContentDescription().toString().toLowerCase(Locale.ROOT).trim(); for (String x : w) if (t.equals(x)) return n; } return null; }
    /** Icone della barra in basso, da sinistra: 0 = Quotazioni, 2 = Operazioni. */
    static AccessibilityNodeInfo tab(AccessibilityNodeInfo root, List<AccessibilityNodeInfo> ns, int idx) {
        Rect w = new Rect(); root.getBoundsInScreen(w); List<AccessibilityNodeInfo> tabs = new ArrayList<>(); List<Integer> xs = new ArrayList<>();
        for (AccessibilityNodeInfo n : ns) {
            if (!n.isClickable()) continue; Rect r = new Rect(); n.getBoundsInScreen(r);
            if (r.top < w.bottom - w.height() * 0.13 || r.height() > w.height() * 0.12 || r.width() > w.width() * 0.3) continue;
            boolean dup = false; for (int x : xs) if (Math.abs(x - r.centerX()) < w.width() * 0.05) dup = true; if (dup) continue;
            int k = 0; while (k < xs.size() && xs.get(k) < r.centerX()) k++; xs.add(k, r.centerX()); tabs.add(k, n);
        }
        return tabs.size() >= 5 ? tabs.get(idx) : null;
    }
    /** Spread in frazione del prezzo se Bid e Ask si leggono, altrimenti 0. */
    private double spread(List<AccessibilityNodeInfo> ns) {
        List<Double> p = new ArrayList<>(); for (AccessibilityNodeInfo n : ns) { double v = num(txt(n)); if (v > 0 && Math.abs(v / ref - 1) < 0.05) p.add(v); }
        return p.size() < 2 ? 0 : Math.abs(p.get(1) - p.get(0)) / ref;
    }
    private void set(AccessibilityNodeInfo n, String v) {
        Bundle b = new Bundle(); b.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, v);
        if (!n.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, b)) { n.performAction(AccessibilityNodeInfo.ACTION_FOCUS); n.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, b); }
    }
    private void click(AccessibilityNodeInfo n) {
        String id = n.getViewIdResourceName();
        if (id != null && id.endsWith(":id/button_sell")) { note("BLOCCATO un tocco su Vendi"); return; }
        if (id != null && id.endsWith(":id/button_buy") && !(real && sent && step == 8)) { note("BLOCCATO un tocco su Compra"); return; }
        AccessibilityNodeInfo c = n; for (int i = 0; i < 4 && c != null && !c.isClickable(); i++) c = c.getParent();
        if (c == null || !c.performAction(AccessibilityNodeInfo.ACTION_CLICK)) press(n, 60);
    }
    private void press(AccessibilityNodeInfo n, long ms) {
        Rect r = new Rect(); n.getBoundsInScreen(r); if (r.isEmpty()) return; Path p = new Path(); p.moveTo(r.centerX(), r.centerY());
        h.dispatchGesture(new GestureDescription.Builder().addStroke(new GestureDescription.StrokeDescription(p, 0, ms)).build(), null, null);
    }
}
