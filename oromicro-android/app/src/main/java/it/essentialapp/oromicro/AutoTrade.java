package it.essentialapp.oromicro;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.GestureDescription;
import android.content.Intent;
import android.graphics.Path;
import android.graphics.Rect;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.accessibility.AccessibilityNodeInfo;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Apertura automatica su MetaTrader 4 (telefono) tramite l'assistente di accessibilita'.
 * Passi: apre MT4 -> Operazioni -> Nuovo ordine -> controlla GOLD -> 0,01 lotti -> SL/TP ->
 * (in prova si ferma qui) -> Vendi/Compra -> controlla la posizione -> SL/TP se mancano.
 * Ogni passo ha un tempo massimo: se qualcosa non torna si FERMA e avvisa, senza premere altro.
 */
public class AutoTrade {
    static final String[] TAB_TRADE = {"operazioni", "trade", "trading"};
    static final String[] NEW_ORDER = {"nuovo ordine", "new order", "ordine nuovo"};
    static final String[] SELL_BTN = {"sell da mercato", "vendi a mercato", "sell by market", "vendi", "sell"};
    static final String[] BUY_BTN = {"buy da mercato", "compra a mercato", "buy by market", "compra", "buy"};
    static final String[] DONE_BTN = {"ok", "fatto", "done", "chiudi"};
    static final String[] MODIFY_BTN = {"modifica", "modify"};

    private final Mt4Helper h;
    private final Store st;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private int dir; private boolean real; private long started;
    private int step = 0, tries = 0;
    private boolean sent = false, stopsInOrder = false;
    private double sl, tp;
    private final StringBuilder log = new StringBuilder();
    static volatile boolean busy = false;

    AutoTrade(Mt4Helper h, int dir, boolean real) { this.h = h; this.st = new Store(h); this.dir = dir; this.real = real; }

    void start() {
        if (busy) return;
        busy = true; started = System.currentTimeMillis();
        note("Avvio " + (dir > 0 ? "BUY" : "SELL") + (real ? " (INVIO REALE)" : " (PROVA, senza inviare)"));
        boolean opened = false;
        for (String pk : Mt4Helper.MT4) {
            Intent i = h.getPackageManager().getLaunchIntentForPackage(pk);
            if (i == null) i = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).setPackage(pk);
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED);
            try { h.startActivity(i); opened = true; note("Aperto " + pk); break; } catch (Exception ignored) { }
        }
        if (!opened) { fail("non riesco ad aprire MetaTrader (non trovato sul telefono)"); return; }
        next(1, 2500);
    }

    private void note(String s) { log.append(String.format(Locale.ITALY, "%5.1fs ", (System.currentTimeMillis() - started) / 1000.0)).append(s).append('\n'); }

    private void next(int s, long delay) { step = s; tries = 0; ui.postDelayed(this::run, delay); }
    private void retry(long delay, int max, String why) {
        if (++tries > max) { fail(why); return; }
        ui.postDelayed(this::run, delay);
    }

    private void run() {
        if (System.currentTimeMillis() - started > 90_000) { fail("tempo scaduto"); return; }
        AccessibilityNodeInfo root = h.mt4Root();
        if (root == null) { retry(700, 12, "MT4 non risponde"); return; }
        List<AccessibilityNodeInfo> ns = new ArrayList<>(); collect(root, ns, 0);
        String all = allText(ns).toLowerCase(Locale.ROOT);
        switch (step) {
            case 1: { // pagina Trade (Operazioni)
                if (all.contains("gestisci account") || all.contains("manage account")) { h.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK); retry(700, 4, "non riesco a chiudere il menu laterale"); return; }
                if (all.contains("ti piace metatrader") || all.contains("do you like metatrader")) {
                    AccessibilityNodeInfo no = startsWith(ns, "no, non", "no, not", "not really");
                    if (no != null) click(no); else h.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK);
                    note("Chiuso il riquadro \"Ti piace MetaTrader\""); retry(800, 5, "non riesco a chiudere il riquadro di MT4"); return;
                }
                if (all.contains("modifica ordine") || all.contains("modify order")) { h.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK); retry(800, 4, "non esco da Modifica ordine"); return; }
                if (onTradePage(all)) { note("Pagina Trade"); next(2, 400); return; }
                // MT4 gia' aperto su un ordine o un'altra schermata interna: torno indietro, MAI tocchi alla cieca
                if (byId(ns, "button_sell") != null || byId(ns, "button_buy") != null || byId(ns, "actionbar_back") != null) {
                    AccessibilityNodeInfo back = byId(ns, "actionbar_back");
                    if (back != null) click(back); else h.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK);
                    note("Esco dalla schermata aperta (indietro)"); retry(900, 8, "non riesco a tornare alla pagina Trade"); return;
                }
                if (tries >= 7) { fail("non riesco ad aprire la pagina Trade"); return; }
                AccessibilityNodeInfo tab = findDesc(ns, "trade", "operazioni", "trading");
                if (tab == null) tab = bottomTab(root, ns, 2);          // 3a icona in basso (freccia a zig-zag)
                if (tab != null) { click(tab); note("Tocco l'icona Trade"); }
                else { h.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK); note("Icona Trade non visibile: indietro"); }
                retry(1000, 8, "non riesco ad aprire la pagina Trade"); return;
            }
            case 2: { // nuovo ordine (prima controllo che non ci siano gia' posizioni sull'oro)
                if (!onTradePage(all)) { next(1, 300); return; }
                if (OPEN_POS.matcher(all).find()) {
                    if (real) { fail("c'e' gia' una posizione GOLD aperta: non ne apro un'altra"); return; }
                    note("Attenzione: c'e' gia' una posizione GOLD (in invio reale mi fermerei qui)");
                }
                AccessibilityNodeInfo b = find(ns, NEW_ORDER, false);
                if (b == null) b = findDesc(ns, "nuovo ordine", "new order", "ordine");
                if (b == null) b = topRight(root, ns);                   // icona foglio con "+" in alto a destra
                if (b == null) { fail("non trovo il pulsante Nuovo ordine"); return; }
                click(b); note("Tocco Nuovo ordine");
                next(3, 1500); return;
            }
            case 3: { // controlli schermata ordine
                if (onTradePage(all) && tries < 3) { retry(800, 3, ""); return; }
                if (onTradePage(all)) { fail("il tasto Nuovo ordine non ha aperto l'ordine"); return; }
                boolean orderScreen = all.contains("esecuzione a mercato") || all.contains("market execution") || all.contains("da mercato") || all.contains("by market");
                if (!orderScreen) { retry(700, 8, "la schermata dell'ordine non si apre"); return; }
                if (!all.contains("gold")) {
                    if (tries < 6) { retry(600, 6, ""); return; }
                    if (real) { fail("non riesco a leggere il simbolo dell'ordine: per sicurezza non invio"); return; }
                    note("Attenzione: non leggo il simbolo (in invio reale mi fermerei qui)");
                }
                if (find(ns, dir > 0 ? BUY_BTN : SELL_BTN, false) == null) { retry(700, 6, "non trovo il pulsante " + (dir > 0 ? "Compra" : "Vendi")); return; }
                note("Schermata ordine GOLD"); next(4, 300); return;
            }
            case 4: { // volume 0.01 (campo amount_edit)
                AccessibilityNodeInfo vol = byId(ns, "amount_edit");
                if (vol == null) vol = volumeNode(ns);
                if (vol == null) { fail("non trovo il volume"); return; }
                String v = num(raw(vol));
                if (v.equals("0.01")) { note("Volume 0.01"); next(5, 200); return; }
                if (tries < 2 && vol.isEditable()) { setText(vol, "0.01"); retry(500, 12, "il volume non diventa 0.01"); return; }
                AccessibilityNodeInfo minus = byId(ns, "button_back");
                if (minus == null) minus = exact(ns, "-0.01");
                if (minus == null) { fail("non riesco a impostare il volume (ora " + v + ")"); return; }
                click(minus); retry(400, 40, "il volume non scende a 0.01");
                return;
            }
            case 5: { // SL/TP nell'ordine: il "+" accanto allo SL mette il prezzo attuale, da li' calcolo
                AccessibilityNodeInfo[] f = fields(ns);
                if (f == null) { note("Campi SL/TP non trovati: li metto dopo l'apertura"); next(6, 200); return; }
                double cur = Math.max(parse(raw(f[0])), parse(raw(f[1])));
                if (cur < 100 && tries < 9) {
                    // il "+" del campo vuoto mette il prezzo attuale: provo SL, poi di nuovo SL, poi TP
                    String which = tries == 6 ? "tp" : "sl";
                    if (tries == 0 || tries == 3 || tries == 6) {
                        AccessibilityNodeInfo plus = plusOf(ns, which);
                        if (plus != null) { click(plus); note("Tocco + di " + which.toUpperCase(Locale.ROOT)); }
                    }
                    retry(450, 9, ""); return;
                }
                double px = cur;
                OroService.Snapshot sn = OroService.snap;
                boolean sane = px > 100 && (sn == null || sn.price <= 0 || Math.abs(px - sn.price) < 30);
                if (!sane) {
                    setText(f[0], ""); setText(f[1], ""); note("Prezzo attuale non leggibile: SL/TP li metto dopo l'apertura");
                    next(6, 300); return;
                }
                sl = Mt4Helper.round2(px - dir * st.stop()); tp = Mt4Helper.round2(px + dir * st.stop() * st.target());
                setText(f[0], Mt4Helper.f(sl)); setText(f[1], Mt4Helper.f(tp));
                stopsInOrder = true; note("Prezzo " + Mt4Helper.f(px) + "  ->  SL " + Mt4Helper.f(sl) + "  TP " + Mt4Helper.f(tp));
                next(6, 600); return;
            }
            case 6: { // ricontrollo finale prima di premere
                AccessibilityNodeInfo vol = byId(ns, "amount_edit");
                if (vol == null || !num(raw(vol)).equals("0.01")) { fail("ricontrollo: volume diverso da 0.01"); return; }
                if (stopsInOrder) {
                    AccessibilityNodeInfo[] f = fields(ns);
                    if (f == null || Math.abs(parse(raw(f[0])) - sl) > 0.005 || Math.abs(parse(raw(f[1])) - tp) > 0.005) { fail("ricontrollo: SL/TP non scritti correttamente"); return; }
                    if (dir < 0 ? !(sl > tp) : !(sl < tp)) { fail("ricontrollo: SL/TP dalla parte sbagliata"); return; }
                }
                AccessibilityNodeInfo btn = byId(ns, dir > 0 ? "button_buy" : "button_sell");
                if (btn == null) btn = find(ns, dir > 0 ? BUY_BTN : SELL_BTN, false);
                if (btn == null) { fail("ricontrollo: non trovo il pulsante " + (dir > 0 ? "BUY" : "SELL")); return; }
                String bt = txtOf(btn).toLowerCase(Locale.ROOT);
                if (!bt.startsWith(dir > 0 ? "buy" : "sell")) { fail("ricontrollo: il pulsante dice \"" + txtOf(btn) + "\""); return; }
                if (!real) {
                    note("PROVA RIUSCITA: avrei premuto \"" + txtOf(btn) + "\"");
                    h.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK);
                    finish(true, "Prova riuscita: volume 0,01" + (stopsInOrder ? ", SL " + Mt4Helper.f(sl) + ", TP " + Mt4Helper.f(tp) : ", SL/TP dopo l'apertura") + ". Avrei premuto " + (dir > 0 ? "BUY" : "SELL") + ". Ora puoi attivare l'invio reale.");
                    return;
                }
                click(btn); sent = true; note("PREMUTO \"" + txtOf(btn) + "\""); next(7, 1500); return;
            }
            case 7: { // conferma di MT4
                AccessibilityNodeInfo ok = find(ns, DONE_BTN, true);
                if (ok != null) { click(ok); note("Conferma MT4 chiusa"); next(8, 1200); return; }
                if (tries >= 6) { note("Nessuna schermata di conferma, proseguo"); next(8, 300); return; }
                retry(800, 7, ""); return;
            }
            case 8: { // verifica posizione e SL/TP
                if (!onTradePage(all)) {
                    if (tries < 2) h.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK);
                    else { AccessibilityNodeInfo tb = bottomTab(root, ns, 2); if (tb != null) click(tb); }
                    retry(900, 6, "ordine inviato ma non torno alla pagina Trade: CONTROLLA MT4"); return;
                }
                AccessibilityNodeInfo pos = position(ns);
                if (pos == null) { retry(900, 6, "ordine inviato ma non vedo la posizione: CONTROLLA MT4"); return; }
                if (stopsInOrder) { finish(true, "Posizione " + (dir > 0 ? "BUY" : "SELL") + " 0,01 aperta su MT4 con SL " + Mt4Helper.f(sl) + " e TP " + Mt4Helper.f(tp) + "."); return; }
                note("Apro Modifica ordine per SL/TP"); longPress(pos); next(9, 1200); return;
            }
            case 9: { // menu contestuale -> Modifica ordine
                AccessibilityNodeInfo m = find(ns, new String[]{"modifica ordine", "modify order", "modifica"}, false);
                if (m == null) { retry(700, 5, "posizione APERTA ma senza SL/TP: mettili a mano (OM → Leggi → Scrivi)"); return; }
                click(m); next(10, 1500); return;
            }
            case 10: { // SL/TP sulla posizione
                h.calcQuiet();
                if (!h.fillQuiet()) { fail("posizione APERTA ma SL/TP non scritti: usa OM → Leggi → Scrivi"); return; }
                AccessibilityNodeInfo b = find(ns, MODIFY_BTN, false);
                if (b == null) { fail("SL/TP scritti ma non trovo il tasto Modifica: premilo tu"); return; }
                click(b); note("Modifica premuto"); finish(true, "Posizione aperta e SL/TP impostati."); return;
            }
        }
    }

    // ------------------------------------------------------------- esito
    private void fail(String why) {
        note("FERMATO: " + why);
        String msg = (sent ? "⚠ ORDINE GIA' INVIATO. " : "") + why;
        finish(false, msg);
    }

    private void finish(boolean ok, String msg) {
        busy = false;
        st.dumpText(log + "\n" + h.dumpString());
        st.log(OroService.time(System.currentTimeMillis() / 1000) + "  AUTO " + (ok ? "OK: " : "ERRORE: ") + msg);
        OroService.alert(h, (ok ? "✅ " : "⚠ ") + "Apertura automatica" + (real ? "" : " (prova)"), msg, !ok && sent);
    }

    // ------------------------------------------------------------- utilita'
    static void collect(AccessibilityNodeInfo n, List<AccessibilityNodeInfo> out, int d) {
        if (n == null || d > 40) return;
        out.add(n);
        for (int i = 0; i < n.getChildCount(); i++) collect(n.getChild(i), out, d + 1);
    }

    static String txtOf(AccessibilityNodeInfo n) { return Mt4Helper.txt(n).replaceAll("#\\S+", "").trim(); }

    static String allText(List<AccessibilityNodeInfo> ns) {
        StringBuilder sb = new StringBuilder();
        for (AccessibilityNodeInfo n : ns) { String t = Mt4Helper.txt(n); if (!t.isEmpty()) sb.append(t).append(" | "); }
        return sb.toString().replaceAll("(?<=\\d)[\\s\\u00A0\\u202F\\u2009\\u2007](?=\\d{3}\\b)", "");
    }

    static String num(String s) { return s.replaceAll("[\\s\\u00A0\\u202F\\u2009\\u2007]", "").replace(',', '.'); }

    /** Nodo il cui testo e' uguale (o inizia con) una delle parole. */
    static AccessibilityNodeInfo find(List<AccessibilityNodeInfo> ns, String[] words, boolean exactOnly) {
        for (String w : words) for (AccessibilityNodeInfo n : ns) {
            String t = txtOf(n).toLowerCase(Locale.ROOT);
            if (t.equals(w)) return n;
        }
        if (exactOnly) return null;
        for (String w : words) for (AccessibilityNodeInfo n : ns) {
            String t = txtOf(n).toLowerCase(Locale.ROOT);
            if (t.startsWith(w + " ") || t.startsWith(w + "\n")) return n;
        }
        return null;
    }

    static AccessibilityNodeInfo byId(List<AccessibilityNodeInfo> ns, String id) {
        for (AccessibilityNodeInfo n : ns) { String r = n.getViewIdResourceName(); if (r != null && r.endsWith(":id/" + id)) return n; }
        return null;
    }

    static AccessibilityNodeInfo childById(AccessibilityNodeInfo root, String id) {
        if (root == null) return null;
        List<AccessibilityNodeInfo> sub = new ArrayList<>(); collect(root, sub, 0);
        return byId(sub, id);
    }

    /** Campi SL e TP della schermata ordine (id sl/tp -> price_edit). */
    static AccessibilityNodeInfo[] fields(List<AccessibilityNodeInfo> ns) {
        AccessibilityNodeInfo a = childById(byId(ns, "sl"), "price_edit"), b = childById(byId(ns, "tp"), "price_edit");
        return a != null && b != null ? new AccessibilityNodeInfo[]{a, b} : null;
    }

    static AccessibilityNodeInfo plusOf(List<AccessibilityNodeInfo> ns, String which) { return childById(byId(ns, which), "forward"); }

    /** Solo il testo del campo (senza suggerimento ne' id). */
    static String raw(AccessibilityNodeInfo n) { CharSequence t = n.getText(); return t == null ? "" : t.toString(); }

    static double parse(String s) {
        try { return Double.parseDouble(num(s)); } catch (Exception e) { return 0; }
    }

    static boolean onTradePage(String all) {
        return (all.contains("bilancio") || all.contains("balance")) && (all.contains("margine") || all.contains("margin"));
    }

    static AccessibilityNodeInfo startsWith(List<AccessibilityNodeInfo> ns, String... words) {
        for (AccessibilityNodeInfo n : ns) { String t = txtOf(n).toLowerCase(Locale.ROOT); for (String w : words) if (t.startsWith(w)) return n; }
        return null;
    }

    /** Icone cliccabili della barra in basso, da sinistra a destra; restituisce quella di posto 'idx'. */
    static AccessibilityNodeInfo bottomTab(AccessibilityNodeInfo root, List<AccessibilityNodeInfo> ns, int idx) {
        Rect w = new Rect(); root.getBoundsInScreen(w);
        List<AccessibilityNodeInfo> tabs = new ArrayList<>(); List<Integer> xs = new ArrayList<>();
        for (AccessibilityNodeInfo n : ns) {
            if (!n.isClickable()) continue;
            Rect r = new Rect(); n.getBoundsInScreen(r);
            if (r.top < w.bottom - w.height() * 0.13 || r.height() > w.height() * 0.12 || r.width() > w.width() * 0.3) continue;
            boolean dup = false; for (int x : xs) if (Math.abs(x - r.centerX()) < w.width() * 0.05) dup = true;
            if (dup) continue;
            int k = 0; while (k < xs.size() && xs.get(k) < r.centerX()) k++;
            xs.add(k, r.centerX()); tabs.add(k, n);
        }
        return tabs.size() >= 5 && idx < tabs.size() ? tabs.get(idx) : null;
    }

    /** L'icona cliccabile piu' a destra nella barra in alto. */
    static AccessibilityNodeInfo topRight(AccessibilityNodeInfo root, List<AccessibilityNodeInfo> ns) {
        Rect w = new Rect(); root.getBoundsInScreen(w);
        AccessibilityNodeInfo best = null; int bx = 0;
        for (AccessibilityNodeInfo n : ns) {
            if (!n.isClickable()) continue;
            Rect r = new Rect(); n.getBoundsInScreen(r);
            if (r.bottom > w.top + w.height() * 0.13 || r.width() > w.width() * 0.25 || r.centerX() < w.left + w.width() * 0.75) continue;
            if (r.centerX() > bx) { bx = r.centerX(); best = n; }
        }
        return best;
    }

    static AccessibilityNodeInfo exact(List<AccessibilityNodeInfo> ns, String text) {
        for (AccessibilityNodeInfo n : ns) if (num(txtOf(n)).equals(text)) return n;
        return null;
    }

    static AccessibilityNodeInfo findDesc(List<AccessibilityNodeInfo> ns, String... words) {
        for (AccessibilityNodeInfo n : ns) {
            CharSequence d = n.getContentDescription();
            if (d == null) continue;
            String t = d.toString().toLowerCase(Locale.ROOT).trim();
            for (String w : words) if (t.equals(w) || (w.length() > 2 && t.contains(w))) return n;
        }
        return null;
    }

    /** Il volume: numero tipo 0.02 sulla stessa riga di "-0.01" e "+0.01". */
    static AccessibilityNodeInfo volumeNode(List<AccessibilityNodeInfo> ns) {
        AccessibilityNodeInfo minus = exact(ns, "-0.01"), plus = exact(ns, "+0.01");
        if (minus == null || plus == null) return null;
        Rect a = new Rect(), b = new Rect(); minus.getBoundsInScreen(a); plus.getBoundsInScreen(b);
        for (AccessibilityNodeInfo n : ns) {
            String t = num(txtOf(n));
            if (!t.matches("[0-9]+\\.[0-9]{2}")) continue;
            Rect r = new Rect(); n.getBoundsInScreen(r);
            if (Math.abs(r.centerY() - a.centerY()) < 60 && r.centerX() > a.centerX() && r.centerX() < b.centerX()) return n;
        }
        return null;
    }

    static final Pattern OPEN_POS = Pattern.compile("gold.{0,12}(buy|sell)\\s*[0-9]+\\.[0-9]{2}");
    static final Pattern PX = Pattern.compile("\\b([0-9]{4,5}\\.[0-9]{2})\\b");

    /** Prezzo attuale dalla schermata: Bid per SELL, Ask per BUY (primo e secondo prezzo grande). */
    private double price(List<AccessibilityNodeInfo> ns) {
        List<Double> px = new ArrayList<>();
        // a volte il prezzo e' diviso in "3587." + "71": li unisco
        for (int i = 0; i < ns.size(); i++) {
            String t = num(txtOf(ns.get(i)));
            if (t.matches("[0-9]{4,5}\\.") && i + 1 < ns.size()) t = t + num(txtOf(ns.get(i + 1)));
            Matcher m = PX.matcher(t);
            if (m.matches()) px.add(Double.parseDouble(m.group(1)));
        }
        if (px.size() < 2) return 0;
        double bid = Math.min(px.get(0), px.get(1)), ask = Math.max(px.get(0), px.get(1));
        if (ask - bid > 3) return 0;                 // non sembrano bid/ask
        return dir > 0 ? ask : bid;
    }

    /** La riga "GOLD, sell 0.01" nella pagina Trade (anche se i testi sono in pezzi separati). */
    private AccessibilityNodeInfo position(List<AccessibilityNodeInfo> ns) {
        String side = dir > 0 ? "buy" : "sell";
        for (AccessibilityNodeInfo n : ns) {
            if (!txtOf(n).toLowerCase(Locale.ROOT).startsWith("gold")) continue;
            AccessibilityNodeInfo row = n;
            for (int up = 0; up < 3 && row != null; up++) {
                List<AccessibilityNodeInfo> sub = new ArrayList<>(); collect(row, sub, 0);
                String t = num(allText(sub)).toLowerCase(Locale.ROOT);
                if (t.contains(side) && t.contains("0.01")) return row;
                if (row.isClickable()) break;
                row = row.getParent();
            }
        }
        return null;
    }

    static boolean sameNode(AccessibilityNodeInfo a, AccessibilityNodeInfo b) {
        Rect x = new Rect(), y = new Rect(); a.getBoundsInScreen(x); b.getBoundsInScreen(y); return x.equals(y);
    }

    private void setText(AccessibilityNodeInfo n, String v) {
        Bundle b = new Bundle(); b.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, v);
        if (!n.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, b)) { n.performAction(AccessibilityNodeInfo.ACTION_FOCUS); n.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, b); }
    }

    private void click(AccessibilityNodeInfo n) {
        // sicurezza: SELL/BUY si possono toccare solo nel passaggio finale con invio reale
        String id = n.getViewIdResourceName();
        if (id != null && (id.endsWith(":id/button_sell") || id.endsWith(":id/button_buy")) && !(real && step == 6)) { note("BLOCCATO un tocco su " + id); return; }
        AccessibilityNodeInfo c = n;
        for (int i = 0; i < 4 && c != null && !c.isClickable(); i++) c = c.getParent();
        if (c != null && c.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return;
        Rect r = new Rect(); n.getBoundsInScreen(r); tap(r.centerX(), r.centerY(), 60);
    }

    private void longPress(AccessibilityNodeInfo n) {
        if (n.performAction(AccessibilityNodeInfo.ACTION_LONG_CLICK)) return;
        Rect r = new Rect(); n.getBoundsInScreen(r); tap(r.centerX(), r.centerY(), 900);
    }

    private void tap(int x, int y, long ms) {
        Path p = new Path(); p.moveTo(x, y);
        GestureDescription g = new GestureDescription.Builder().addStroke(new GestureDescription.StrokeDescription(p, 0, ms)).build();
        h.dispatchGesture(g, null, null);
    }
}
