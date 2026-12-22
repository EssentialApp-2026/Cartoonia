package it.essentialapp.oromicro;

import android.accessibilityservice.AccessibilityService;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.graphics.Color;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.io.File;
import java.io.FileOutputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Assistente per l'app MetaTrader 4 sul telefono (servizio di accessibilita').
 * - Mostra un pulsante OroMicro sopra MT4.
 * - Legge dallo schermo direzione e prezzo della posizione, calcola SL/TP (regole OroMicro)
 *   e li SCRIVE nei campi Stop Loss / Take Profit.
 * - NON preme mai pulsanti di MT4: la conferma dell'ordine la fai sempre tu.
 * - "Registra schermo" salva cosa vede su MT4 (per sistemare il riconoscimento).
 */
public class Mt4Helper extends AccessibilityService {
    static volatile boolean connected = false;
    static volatile Mt4Helper instance = null;
    static final String[] MT4 = {"net.metaquotes.metatrader4", "net.metaquotes.metatrader5"};

    private WindowManager wm;
    private View bubble, panel;
    private WindowManager.LayoutParams bp;
    private TextView info;
    private boolean mt4Front = false;
    private Store st;

    // ultimo calcolo
    private int dir = 0;
    private double entry = 0, sl = 0, tp = 0;
    private String source = "";

    @Override
    protected void onServiceConnected() {
        connected = true; instance = this;
        st = new Store(this);
        wm = (WindowManager) getSystemService(WINDOW_SERVICE);
    }

    @Override
    public void onDestroy() { connected = false; instance = null; hideAll(); super.onDestroy(); }

    @Override
    public boolean onUnbind(android.content.Intent i) { connected = false; instance = null; hideAll(); return super.onUnbind(i); }

    @Override
    public void onInterrupt() { }

    @Override
    public void onAccessibilityEvent(AccessibilityEvent e) {
        if (e.getEventType() != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) return;
        CharSequence pkg = e.getPackageName();
        if (pkg == null) return;
        String p = pkg.toString();
        if (p.equals(getPackageName())) return;                       // il nostro pannello
        if (p.equals("com.android.systemui") || p.contains("inputmethod") || p.contains("keyboard")) return;
        boolean isMt4 = false;
        for (String m : MT4) if (p.equals(m)) isMt4 = true;
        if (isMt4 && !mt4Front) { mt4Front = true; showBubble(); }
        else if (!isMt4 && mt4Front) { mt4Front = false; hideAll(); }
    }

    // ---------------------------------------------------------------- overlay
    private int dp(int v) { return (int) (v * getResources().getDisplayMetrics().density); }

    private WindowManager.LayoutParams lp(int w, int h) {
        WindowManager.LayoutParams l = new WindowManager.LayoutParams(w, h,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                PixelFormat.TRANSLUCENT);
        l.gravity = Gravity.TOP | Gravity.START;
        return l;
    }

    private void showBubble() {
        if (bubble != null || wm == null) return;
        TextView b = new TextView(this);
        b.setText("OM"); b.setTextColor(Color.BLACK); b.setTypeface(Typeface.DEFAULT_BOLD); b.setTextSize(15);
        b.setGravity(Gravity.CENTER);
        GradientDrawable g = new GradientDrawable(); g.setShape(GradientDrawable.OVAL); g.setColor(0xFFF5C542); g.setStroke(dp(2), 0xFF0B0F17);
        b.setBackground(g);
        bp = lp(dp(52), dp(52));
        bp.x = getResources().getDisplayMetrics().widthPixels - dp(64);
        bp.y = getResources().getDisplayMetrics().heightPixels / 3;
        b.setOnTouchListener(new View.OnTouchListener() {
            float sx, sy; int ox, oy; boolean moved;
            @Override public boolean onTouch(View v, MotionEvent ev) {
                switch (ev.getAction()) {
                    case MotionEvent.ACTION_DOWN: sx = ev.getRawX(); sy = ev.getRawY(); ox = bp.x; oy = bp.y; moved = false; return true;
                    case MotionEvent.ACTION_MOVE:
                        int dx = (int) (ev.getRawX() - sx), dy = (int) (ev.getRawY() - sy);
                        if (Math.abs(dx) + Math.abs(dy) > dp(6)) moved = true;
                        bp.x = ox + dx; bp.y = oy + dy; try { wm.updateViewLayout(bubble, bp); } catch (Exception ignored) { }
                        return true;
                    case MotionEvent.ACTION_UP: if (!moved) togglePanel(); return true;
                }
                return false;
            }
        });
        bubble = b;
        try { wm.addView(bubble, bp); } catch (Exception ignored) { bubble = null; }
    }

    private void hideAll() {
        try { if (panel != null) wm.removeView(panel); } catch (Exception ignored) { }
        try { if (bubble != null) wm.removeView(bubble); } catch (Exception ignored) { }
        panel = null; bubble = null;
    }

    private void togglePanel() {
        if (panel != null) { try { wm.removeView(panel); } catch (Exception ignored) { } panel = null; return; }
        LinearLayout l = new LinearLayout(this);
        l.setOrientation(LinearLayout.VERTICAL);
        l.setPadding(dp(12), dp(10), dp(12), dp(10));
        GradientDrawable g = new GradientDrawable(); g.setColor(0xF0151B26); g.setCornerRadius(dp(14)); g.setStroke(dp(1), 0xFFF5C542);
        l.setBackground(g);
        TextView t = new TextView(this); t.setText("OroMicro · assistente MT4"); t.setTextColor(0xFFF5C542); t.setTypeface(Typeface.DEFAULT_BOLD);
        l.addView(t);
        info = new TextView(this); info.setTextColor(0xFFE5E7EB); info.setTextSize(13); info.setPadding(0, dp(6), 0, dp(6));
        l.addView(info);
        row(l, "Leggi posizione e calcola", v -> calc());
        row(l, "Scrivi SL e TP nei campi", v -> fill());
        LinearLayout r = new LinearLayout(this); r.setOrientation(LinearLayout.HORIZONTAL);
        btn(r, "Copia SL", v -> copy("SL", sl)); btn(r, "Copia TP", v -> copy("TP", tp));
        l.addView(r);
        LinearLayout r2 = new LinearLayout(this); r2.setOrientation(LinearLayout.HORIZONTAL);
        btn(r2, "BUY/SELL", v -> { if (dir != 0) { dir = -dir; compute(); } });
        btn(r2, "Registra schermo", v -> dump());
        btn(r2, "Chiudi", v -> togglePanel());
        l.addView(r2);
        WindowManager.LayoutParams p = lp(dp(300), WindowManager.LayoutParams.WRAP_CONTENT);
        p.x = Math.max(0, bp.x - dp(250)); p.y = bp.y + dp(58);
        panel = l;
        try { wm.addView(panel, p); } catch (Exception ignored) { panel = null; }
        calc();
    }

    private void row(LinearLayout parent, String label, View.OnClickListener l) {
        Button b = new Button(this); b.setText(label); b.setAllCaps(false); b.setTextColor(Color.BLACK); b.setTextSize(13);
        GradientDrawable g = new GradientDrawable(); g.setColor(0xFFF5C542); g.setCornerRadius(dp(8)); b.setBackground(g);
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(40)); p.topMargin = dp(6);
        b.setLayoutParams(p); b.setOnClickListener(l); parent.addView(b);
    }

    private void btn(LinearLayout parent, String label, View.OnClickListener l) {
        Button b = new Button(this); b.setText(label); b.setAllCaps(false); b.setTextColor(Color.BLACK); b.setTextSize(12);
        GradientDrawable g = new GradientDrawable(); g.setColor(0xFFD1D5DB); g.setCornerRadius(dp(8)); b.setBackground(g);
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, dp(38), 1f); p.setMargins(dp(2), dp(6), dp(2), 0);
        b.setLayoutParams(p); b.setOnClickListener(l); parent.addView(b);
    }

    private void say(String s) { if (info != null) info.setText(s); }

    // ---------------------------------------------------------------- lettura schermo MT4
    private List<AccessibilityNodeInfo> nodes() {
        List<AccessibilityNodeInfo> out = new ArrayList<>();
        AccessibilityNodeInfo root = mt4Root();
        if (root != null) collect(root, out, 0);
        return out;
    }

    AccessibilityNodeInfo mt4Root() {
        try {
            for (android.view.accessibility.AccessibilityWindowInfo w : getWindows()) {
                AccessibilityNodeInfo r = w.getRoot();
                if (r != null && r.getPackageName() != null) {
                    String p = r.getPackageName().toString();
                    for (String m : MT4) if (p.equals(m)) return r;
                }
            }
        } catch (Exception ignored) { }
        AccessibilityNodeInfo r = getRootInActiveWindow();
        if (r != null && r.getPackageName() != null) for (String m : MT4) if (r.getPackageName().toString().equals(m)) return r;
        return null;
    }

    private void collect(AccessibilityNodeInfo n, List<AccessibilityNodeInfo> out, int depth) {
        if (n == null || depth > 40) return;
        out.add(n);
        for (int i = 0; i < n.getChildCount(); i++) collect(n.getChild(i), out, depth + 1);
    }

    static String txt(AccessibilityNodeInfo n) {
        StringBuilder sb = new StringBuilder();
        if (n.getText() != null) sb.append(n.getText()).append(' ');
        if (n.getContentDescription() != null) sb.append(n.getContentDescription()).append(' ');
        if (android.os.Build.VERSION.SDK_INT >= 26 && n.getHintText() != null) sb.append(n.getHintText()).append(' ');
        if (n.getViewIdResourceName() != null) sb.append('#').append(n.getViewIdResourceName());
        return sb.toString().trim();
    }

    static final Pattern POS = Pattern.compile("(?i)\\b(buy|sell)\\b[^0-9]{0,12}([0-9]+[.,][0-9]+)?[^0-9]{0,12}([0-9]{3,6}[.,][0-9]{1,3})");

    /** Cerca sullo schermo "sell 0.01 at 3607.44" (o simili) e calcola SL/TP. */
    private void calc() {
        List<AccessibilityNodeInfo> ns = nodes();
        if (ns.isEmpty()) { fromSignal("non riesco a leggere lo schermo di MT4"); return; }
        StringBuilder all = new StringBuilder();
        for (AccessibilityNodeInfo n : ns) { String t = txt(n); if (!t.isEmpty()) all.append(t).append(" | "); }
        // "3 587.69" -> "3587.69" (spazi, anche speciali, tra le cifre delle migliaia)
        String norm = all.toString().replaceAll("(?<=\\d)[\\s\\u00A0\\u202F\\u2009\\u2007](?=\\d{3}\\b)", "");
        Matcher m = POS.matcher(norm);
        if (m.find()) {
            dir = m.group(1).equalsIgnoreCase("buy") ? 1 : -1;
            entry = Double.parseDouble(m.group(3).replace(',', '.'));
            source = "posizione letta su MT4";
            compute();
        } else fromSignal("posizione non trovata sullo schermo");
    }

    private void fromSignal(String why) {
        if (st.sigDir() != 0 && System.currentTimeMillis() / 1000 - st.sigT() < 6 * 3600) {
            dir = st.sigDir(); entry = st.sigEntry();
            source = "ultimo segnale OroMicro (" + why + ")";
            compute();
        } else {
            dir = 0;
            say("Apri su MT4 la posizione (Operazioni → tieni premuto → Modifica) e riprova.\n(" + why + ")");
        }
    }

    private void compute() {
        double stop = st.stop(), tgt = st.target();
        sl = round2(entry - dir * stop);
        tp = round2(entry + dir * stop * tgt);
        say((dir > 0 ? "BUY" : "SELL") + " a " + f(entry) + "\nSL " + f(sl) + "    TP " + f(tp) + "\nFonte: " + source);
    }

    static double round2(double v) { return Math.round(v * 100.0) / 100.0; }
    static String f(double v) { return String.format(Locale.US, "%.2f", v); }

    // ---------------------------------------------------------------- scrittura campi
    private void fill() {
        if (dir == 0) { say("Prima premi \"Leggi posizione e calcola\"."); return; }
        List<AccessibilityNodeInfo> ns = nodes();
        AccessibilityNodeInfo[] fl = slTpFields(ns);
        AccessibilityNodeInfo slField = fl == null ? null : fl[0], tpField = fl == null ? null : fl[1];
        int edits = 0; for (AccessibilityNodeInfo n : ns) if (n.isEditable()) edits++;
        int ok = 0;
        if (slField != null && setText(slField, f(sl))) ok++;
        if (tpField != null && setText(tpField, f(tp))) ok++;
        if (ok == 2) say("Scritti SL " + f(sl) + " e TP " + f(tp) + ".\nControlla e premi tu il tasto di conferma su MT4.");
        else if (ok == 1) say("Scritto solo un campo. Controlla l'altro, o usa Copia SL / Copia TP.");
        else say("Non trovo i campi SL/TP (" + edits + " campi modificabili). Usa Copia SL / Copia TP, e premi \"Registra schermo\" per sistemarlo.");
    }

    /** Campi SL e TP della schermata (ordine nuovo o modifica), oppure null. */
    AccessibilityNodeInfo[] slTpFields(List<AccessibilityNodeInfo> ns) {
        AccessibilityNodeInfo slField = null, tpField = null;
        List<AccessibilityNodeInfo> edits = new ArrayList<>();
        for (AccessibilityNodeInfo n : ns) if (n.isEditable()) edits.add(n);
        for (AccessibilityNodeInfo e : edits) {
            int k = kind(txt(e));                       // prima l'etichetta del campo stesso
            if (k == 0) k = kind(nearbyText(e, 1));     // poi le etichette accanto
            if (k == 1 && slField == null) slField = e;
            else if (k == 2 && tpField == null) tpField = e;
        }
        // MT4 Android: SL e TP sono due campi senza etichetta sulla stessa riga (SL rosso a sinistra, TP verde a destra)
        if (slField == null && tpField == null) {
            List<AccessibilityNodeInfo> num = new ArrayList<>();
            for (AccessibilityNodeInfo e : edits) {
                CharSequence t = e.getText();
                String v = t == null ? "" : t.toString().replaceAll("[\\s\\u00A0\\u202F]", "").replace(',', '.');
                if (v.isEmpty() || v.matches("[0-9]+(\\.[0-9]+)?")) num.add(e);
            }
            // cerca l'unica coppia di campi numerici sulla stessa riga
            int pairs = 0; AccessibilityNodeInfo pa = null, pb = null;
            for (int i = 0; i < num.size(); i++) for (int j = i + 1; j < num.size(); j++) {
                Rect a = new Rect(), b = new Rect();
                num.get(i).getBoundsInScreen(a); num.get(j).getBoundsInScreen(b);
                if (Math.abs(a.centerY() - b.centerY()) < dp(30) && Math.abs(a.centerX() - b.centerX()) > dp(60)) {
                    pairs++;
                    boolean aLeft = a.centerX() < b.centerX();
                    pa = aLeft ? num.get(i) : num.get(j); pb = aLeft ? num.get(j) : num.get(i);
                }
            }
            if (pairs == 1) { slField = pa; tpField = pb; }
        }
        return (slField != null && tpField != null) ? new AccessibilityNodeInfo[]{slField, tpField} : null;
    }

    // usati dall'apertura automatica
    void calcQuiet() { calc(); }
    boolean fillQuiet() {
        if (dir == 0) return false;
        AccessibilityNodeInfo[] fl = slTpFields(nodes());
        return fl != null && setText(fl[0], f(sl)) && setText(fl[1], f(tp));
    }
    String dumpString() {
        AccessibilityNodeInfo root = mt4Root();
        StringBuilder sb = new StringBuilder("OroMicro - schermo MT4\n");
        if (root != null) dumpNode(root, sb, 0);
        return sb.length() > 150_000 ? sb.substring(0, 150_000) : sb.toString();
    }
    void startAuto(int d, boolean real) {
        new android.os.Handler(android.os.Looper.getMainLooper()).post(() -> new AutoTrade(this, d, real).start());
    }

    /** 1 = Stop Loss, 2 = Take Profit, 0 = non riconosciuto o ambiguo. */
    static int kind(String label) {
        String l = label.toLowerCase(Locale.ROOT);
        boolean isSl = l.contains("stop") || l.contains("s/l") || l.matches("(?s).*\\bsl\\b.*");
        boolean isTp = l.contains("take") || l.contains("t/p") || l.matches("(?s).*\\btp\\b.*");
        return isSl == isTp ? 0 : (isSl ? 1 : 2);
    }

    /** Testi vicini al campo (etichette nello stesso gruppo). */
    private String nearbyText(AccessibilityNodeInfo e, int levels) {
        StringBuilder sb = new StringBuilder();
        AccessibilityNodeInfo p = e.getParent();
        for (int up = 0; up < levels && p != null; up++) {
            for (int i = 0; i < p.getChildCount(); i++) {
                AccessibilityNodeInfo c = p.getChild(i);
                if (c != null && !c.isEditable()) sb.append(txt(c)).append(' ');
            }
            p = p.getParent();
        }
        return sb.toString();
    }

    private boolean setText(AccessibilityNodeInfo n, String value) {
        Bundle b = new Bundle();
        b.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, value);
        boolean r = n.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, b);
        if (!r) { n.performAction(AccessibilityNodeInfo.ACTION_FOCUS); r = n.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, b); }
        return r;
    }

    private void copy(String what, double v) {
        if (dir == 0) { say("Prima premi \"Leggi posizione e calcola\"."); return; }
        ClipboardManager cm = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
        if (cm != null) cm.setPrimaryClip(ClipData.newPlainText(what, f(v)));
        say(what + " " + f(v) + " copiato: tieni premuto sul campo di MT4 e Incolla.");
    }

    // ---------------------------------------------------------------- registrazione
    private void dump() {
        AccessibilityNodeInfo root = mt4Root();
        if (root == null) { say("Non riesco a leggere MT4."); return; }
        StringBuilder sb = new StringBuilder("OroMicro - registrazione schermo MT4\n");
        dumpNode(root, sb, 0);
        try {
            File dir = getExternalFilesDir(null);
            File out = new File(dir, "mt4_schermo.txt");
            try (FileOutputStream fo = new FileOutputStream(out)) { fo.write(sb.toString().getBytes("UTF-8")); }
            st.dumpText(sb.length() > 200_000 ? sb.substring(0, 200_000) : sb.toString());
            say("Registrato (" + sb.length() + " caratteri). Apri OroMicro → \"Condividi registrazione MT4\".");
        } catch (Exception ex) { say("Errore nel salvataggio: " + ex.getMessage()); }
    }

    private void dumpNode(AccessibilityNodeInfo n, StringBuilder sb, int d) {
        if (n == null || d > 40) return;
        Rect r = new Rect(); n.getBoundsInScreen(r);
        for (int i = 0; i < d; i++) sb.append("  ");
        sb.append(n.getClassName()).append(" [").append(r.left).append(',').append(r.top).append(',').append(r.right).append(',').append(r.bottom).append(']');
        if (n.isEditable()) sb.append(" EDIT");
        if (n.isClickable()) sb.append(" CLICK");
        String t = txt(n);
        if (!t.isEmpty()) sb.append("  \"").append(t.replace('\n', ' ')).append('"');
        sb.append('\n');
        for (int i = 0; i < n.getChildCount(); i++) dumpNode(n.getChild(i), sb, d + 1);
    }
}
