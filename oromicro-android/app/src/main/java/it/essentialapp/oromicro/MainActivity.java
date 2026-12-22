package it.essentialapp.oromicro;

import android.app.Activity;
import android.content.ComponentName;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.provider.Settings;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.util.Locale;

public class MainActivity extends Activity {
    static final int BG = 0xFF0B0F17, CARD = 0xFF151B26, GOLD = 0xFFF5C542, TXT = 0xFFE5E7EB, DIM = 0xFF9CA3AF;

    private Store st;
    private TextView status, stats, log, runState, indic;
    private ChartView chart;
    private Button startBtn;
    private EditText token, balance, risk, stop, target, maxPer;
    private RadioGroup prov;
    private CheckBox asia, ny, merc, mt4;
    private EditText topic;
    private TextView bridgeTxt, helperTxt;
    private final Handler h = new Handler(Looper.getMainLooper());

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        st = new Store(this);
        OroService.channels(this);
        if (Build.VERSION.SDK_INT >= 33) requestPermissions(new String[]{"android.permission.POST_NOTIFICATIONS"}, 1);

        ScrollView sv = new ScrollView(this);
        sv.setBackgroundColor(BG);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(16), dp(20), dp(16), dp(40));
        sv.addView(root);

        TextView t = text("OroMicro", 26, GOLD, true);
        root.addView(t);
        root.addView(text("Segnali dell'EA OroMicro sull'oro (M5, sessioni Asia e New York), calcolati sul telefono in tempo reale. Ti avvisa quando aprire e chiudere: replichi tu sul conto reale.", 13, DIM, false));

        // ---- stato
        LinearLayout c1 = card(root, "Stato");
        runState = text("", 15, TXT, true); c1.addView(runState);
        status = text("", 14, TXT, false); c1.addView(status);
        stats = text("", 13, DIM, false); c1.addView(stats);
        startBtn = button(c1, "", v -> toggle());
        button(c1, "Prova notifica", v -> OroService.alert(this, "🟡 APRI BUY ORO · PROVA", "Questa e' una notifica di prova.\nEntrata ~0,00  SL 0,00  TP 0,00", true));

        // ---- assistente per l'app MT4 sul telefono
        LinearLayout ch = card(root, "Assistente per l'app MT4 (telefono)");
        ch.addView(text("Quando apri MetaTrader 4 sul telefono compare il pulsante OM: legge la tua posizione, calcola SL e TP con le regole OroMicro e li scrive nei campi. Il tasto di conferma lo premi tu; l'unica eccezione e' l'apertura automatica qui sotto, se la attivi. Non chiude mai ordini.\n\nSu Xiaomi: se l'interruttore e' grigio, vai in Impostazioni app OroMicro → ⋮ (in alto a destra) → \"Consenti impostazioni con restrizioni\", poi riprova.", 12, DIM, false));
        helperTxt = text("", 14, TXT, true); ch.addView(helperTxt);
        button(ch, "Attiva assistente (Accessibilità → OroMicro)", v -> {
            try { startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)); } catch (Exception e) { appSettings(); }
        });
        button(ch, "Condividi registrazione schermo MT4", v -> {
            String d = st.dumpText();
            if (d.isEmpty()) { toast("Nessuna registrazione: su MT4 premi OM → Registra schermo"); return; }
            Intent i = new Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, d)
                    .putExtra(Intent.EXTRA_SUBJECT, "OroMicro - schermo MT4");
            startActivity(Intent.createChooser(i, "Condividi registrazione"));
        });

        // ---- apertura automatica
        LinearLayout ca = card(root, "Apertura automatica su MT4 (telefono)");
        ca.addView(text("Quando arriva un segnale e il telefono e' sbloccato (o lo sblocchi entro 3 minuti), OroMicro apre MT4 e piazza da solo l'ordine GOLD a 0,01 lotti con SL e TP. Non apre se il prezzo si e' gia' spostato piu' di 5 $, se c'e' gia' una posizione sull'oro o se qualcosa sullo schermo non torna.\n\nIn PROVA fa tutti i passaggi ma NON preme Vendi/Compra. Fai prima la prova; poi, se vuoi, attiva l'invio reale (meglio provarlo prima sul conto demo di MT4).", 12, DIM, false));
        CheckBox aOn = check(ca, "Apertura automatica attiva");
        CheckBox aReal = check(ca, "Invio reale (se spento: solo prova)");
        aOn.setChecked(st.autoOn()); aReal.setChecked(st.autoReal());
        aOn.setOnCheckedChangeListener((b1, on) -> st.setAuto(on, aReal.isChecked()));
        aReal.setOnCheckedChangeListener((b1, on) -> {
            if (!on) { st.setAuto(aOn.isChecked(), false); return; }
            new android.app.AlertDialog.Builder(this).setTitle("Invio reale")
                .setMessage("OroMicro premera' davvero Vendi/Compra su MT4 (0,01 lotti GOLD) sul conto aperto in MT4 in quel momento. Hai gia' fatto la prova e vuoi attivarlo?")
                .setPositiveButton("Attiva", (dl, w) -> st.setAuto(aOn.isChecked(), true))
                .setNegativeButton("No", (dl, w) -> aReal.setChecked(false))
                .setCancelable(false).show();
        });
        button(ca, "Prova adesso: SELL senza inviare", v -> {
            if (Mt4Helper.instance == null) { toast("Prima attiva l'assistente MT4"); return; }
            Mt4Helper.instance.startAuto(-1, false);
        });

        // ---- collegamento con MT4
        LinearLayout cm = card(root, "Collegamento con MT4 (PC)");
        cm.addView(text("Se MT4 e' acceso sul PC con OroMicro, gli avvisi arrivano direttamente dall'EA (stessi prezzi di ActivTrades). Se il PC si spegne, l'app torna ai suoi prezzi da sola.", 12, DIM, false));
        mt4 = check(cm, "Usa i segnali di MT4");
        topic = edit(cm, "Canale (lo leggi sul pannello di OroMicro in MT4: oromicro-...)", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD);
        bridgeTxt = text("", 13, TXT, false); cm.addView(bridgeTxt);
        button(cm, "Salva collegamento", v -> { st.saveMt4(mt4.isChecked(), topic.getText().toString()); st.bridgeLast(""); toast("Salvato"); });

        // ---- grafico e indicatori
        LinearLayout cg = card(root, "Grafico e indicatori");
        indic = text("", 13, TXT, false); cg.addView(indic);
        LinearLayout zoom = new LinearLayout(this);
        zoom.setOrientation(LinearLayout.HORIZONTAL);
        String[] lab = {"4 ore", "8 ore", "24 ore"}; int[] n5 = {48, 96, 288}, n15 = {32, 64, 96};
        for (int i = 0; i < 3; i++) {
            final int k = i;
            Button zb = new Button(this);
            zb.setText(lab[i]); zb.setAllCaps(false); zb.setTextColor(Color.BLACK);
            GradientDrawable g = new GradientDrawable(); g.setColor(0xFFD1D5DB); g.setCornerRadius(dp(8)); zb.setBackground(g);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, dp(38), 1f); lp.setMargins(dp(3), dp(6), dp(3), dp(6));
            zb.setLayoutParams(lp);
            zb.setOnClickListener(v -> { chart.barsM5 = n5[k]; chart.barsM15 = n15[k]; chart.invalidate(); });
            zoom.addView(zb);
        }
        cg.addView(zoom);
        chart = new ChartView(this);
        cg.addView(chart);
        cg.addView(text("Linee azzurre = range ASIA (01-09) · viola = range NEW YORK (09-15) · bianca/rossa/verde = entrata/SL/TP del trade aperto · tratteggio oro = prezzo attuale.", 11, DIM, false));

        // ---- funzionamento sempre attivo
        LinearLayout c2 = card(root, "Sempre attivo (da fare una volta)");
        c2.addView(text("Xiaomi/Redmi chiude le app in background. Per non perdere segnali:\n1) Batteria: \"Nessuna restrizione\"\n2) Avvio automatico: attivo\n3) Nelle app recenti tieni premuto OroMicro e mettilo in blocco (lucchetto)", 13, DIM, false));
        button(c2, "1) Batteria senza limiti", v -> battery());
        button(c2, "2) Avvio automatico (Xiaomi)", v -> autostart());
        button(c2, "Impostazioni app (permessi, notifiche)", v -> appSettings());

        // ---- impostazioni
        LinearLayout c3 = card(root, "Fonte dei prezzi");
        prov = new RadioGroup(this);
        prov.addView(radio("Binance PAXG (senza account, tempo reale)", 103));
        prov.addView(radio("OANDA demo (piu' fedele, serve token)", 100));
        prov.addView(radio("OANDA conto reale", 101));
        prov.addView(radio("Twelve Data (chiave gratuita)", 102));
        c3.addView(prov);
        token = edit(c3, "Token OANDA / chiave Twelve Data", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD);
        c3.addView(text("Binance PAXG: nessun account. PAXG e' un gettone coperto da oro che ne segue il prezzo (puo' differire di qualche dollaro): per questo SL e TP arrivano come distanze dal TUO prezzo di entrata.\nOANDA (facoltativo): conto demo gratuito su oanda.com → \"Gestisci accesso API\" → Genera, e incolla qui il token.", 12, DIM, false));

        LinearLayout c4 = card(root, "Conto reale (per i lotti consigliati)");
        balance = edit(c4, "Saldo conto reale (€)", InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL);
        risk = edit(c4, "Rischio per trade (%)", InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL);

        LinearLayout c5 = card(root, "Regole (come l'EA, non serve cambiarle)");
        stop = edit(c5, "Stop in dollari (25)", InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL);
        target = edit(c5, "Target = stop x (2)", InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL);
        maxPer = edit(c5, "Trade massimi per sessione al giorno (3)", InputType.TYPE_CLASS_NUMBER);
        asia = check(c5, "Sessione ASIA (range 01-09)");
        ny = check(c5, "Sessione NEW YORK (range 09-15)");
        merc = check(c5, "Filtro MercatiAI M15");
        button(c5, "Salva impostazioni", v -> save());
        button(c5, "Azzera stato e statistiche", v -> { st.resetEngine(); st.resetStats(); toast("Stato azzerato. Riavvia il motore."); });

        LinearLayout c6 = card(root, "Registro");
        log = text("", 12, TXT, false);
        log.setTypeface(Typeface.MONOSPACE);
        c6.addView(log);

        setContentView(sv);
        load();
    }

    @Override
    protected void onResume() { super.onResume(); h.post(refresh); AutoGate.tryStart(this, "app aperta"); }
    @Override
    protected void onPause() { super.onPause(); h.removeCallbacks(refresh); }

    private final Runnable refresh = new Runnable() {
        @Override public void run() {
            boolean on = OroService.running;
            runState.setText(on ? "● MOTORE ACCESO" : "○ motore spento");
            runState.setTextColor(on ? 0xFF22C55E : 0xFFEF4444);
            startBtn.setText(on ? "Ferma motore" : "Avvia motore");
            long age = (System.currentTimeMillis() - st.statusT()) / 1000;
            status.setText(st.status() + (on ? "\n(aggiornato " + age + " s fa)" : ""));
            int n = st.trades();
            stats.setText(String.format(Locale.ITALY, "Trade virtuali: %d   vinti: %d   risultato: %+.2f $ a 0,01 lotti   |   lotti consigliati: %.2f",
                    n, st.wins(), st.sum(), st.lots()));
            log.setText(st.logText());
            indic.setText(indicators());
            helperTxt.setText(Mt4Helper.connected ? "● Assistente MT4 attivo" : "○ Assistente MT4 spento");
            helperTxt.setTextColor(Mt4Helper.connected ? 0xFF22C55E : 0xFFEF4444);
            bridgeTxt.setText(!st.mt4() ? "Collegamento spento" :
                    (st.mt4Online() ? "● MT4 collegato\n" : "○ MT4 non raggiungibile (uso i prezzi dell'app)\n") + st.bridgeStatus());
            bridgeTxt.setTextColor(st.mt4Online() ? 0xFF22C55E : DIM);
            chart.invalidate();
            h.postDelayed(this, 2000);
        }
    };

    private String indicators() {
        OroService.Snapshot s = OroService.snap;
        if (s == null || s.merc == null) return "In attesa dei dati…";
        Engine.MercView m = s.merc;
        String tr = s.trend > 0 ? "RIALZO → solo BUY" : s.trend < 0 ? "RIBASSO → solo SELL" : "non pronto";
        double rsi = m.rsi.length > 0 ? m.rsi[m.rsi.length - 1] : 0;
        double e9 = m.e9.length > 0 ? m.e9[m.e9.length - 1] : 0, e21 = m.e21.length > 0 ? m.e21[m.e21.length - 1] : 0;
        String sig = m.signal > 0 ? "BUY" : m.signal < 0 ? "SELL" : "neutro";
        return "TREND D1: chiusura di ieri " + Engine.fmt(s.d1Close) + " vs media 50 giorni " + Engine.fmt(s.sma) + "  →  " + tr +
               "\nMercatiAI M15: " + sig + "   (punti BUY " + m.bull + " · SELL " + m.bear + ")" +
               "\n  • EMA 9 " + Engine.fmt(e9) + " vs EMA 21 " + Engine.fmt(e21) + "  →  " + pts(m.emaPts) +
               "\n  • RSI 14 = " + String.format(Locale.ITALY, "%.1f", rsi) + "  →  " + pts(m.rsiPts) +
               "\n  • Momento (ultime 5 vs 5 precedenti)  →  " + pts(m.momPts) +
               "\nRANGE oggi:  ASIA " + (s.rangeOk[0] ? Engine.fmt(s.rangeLo[0]) + " – " + Engine.fmt(s.rangeHi[0]) : "-") +
               "   ·   NY " + (s.rangeOk[1] ? Engine.fmt(s.rangeLo[1]) + " – " + Engine.fmt(s.rangeHi[1]) : "-");
    }

    private static String pts(int v) { return v > 0 ? "+" + v + " BUY" : v < 0 ? (-v) + " SELL" : "0"; }

    private void toggle() {
        if (OroService.running) { st.setEnabled(false); OroService.stopAll(this); toast("Motore fermato"); }
        else {
            if (st.token().isEmpty() && st.provider() != DataSource.BINANCE) { toast("Inserisci prima il token dei prezzi e salva"); return; }
            st.setEnabled(true); OroService.start(this); toast("Motore avviato");
        }
    }

    private void load() {
        prov.check(st.provider() == DataSource.BINANCE ? 103 : st.provider() == DataSource.TWELVE ? 102 : (st.oandaLive() ? 101 : 100));
        token.setText(st.token());
        balance.setText(num(st.balance())); risk.setText(num(st.risk()));
        stop.setText(num(st.stop())); target.setText(num(st.target())); maxPer.setText(String.valueOf(st.maxPer()));
        asia.setChecked(st.asia()); ny.setChecked(st.ny()); merc.setChecked(st.merc());
        mt4.setChecked(st.mt4()); topic.setText(st.topic());
    }

    private void save() {
        try {
            int id = prov.getCheckedRadioButtonId();
            int p = id == 103 ? DataSource.BINANCE : id == 102 ? DataSource.TWELVE : DataSource.OANDA;
            st.saveSettings(p, token.getText().toString(), id == 101, d(stop, 25), d(target, 2), (int) d(maxPer, 3),
                    asia.isChecked(), ny.isChecked(), merc.isChecked(), d(balance, 250), d(risk, 2));
            toast("Salvato");
            if (OroService.running) { OroService.stopAll(this); st.setEnabled(true); OroService.start(this); }
        } catch (Exception e) { toast("Controlla i numeri inseriti"); }
    }

    private void battery() {
        try {
            PowerManager pm = getSystemService(PowerManager.class);
            if (pm != null && pm.isIgnoringBatteryOptimizations(getPackageName())) { toast("Gia' senza limiti di batteria"); return; }
            startActivity(new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:" + getPackageName())));
        } catch (Exception e) { appSettings(); }
    }

    private void autostart() {
        String[][] targets = {
                {"com.miui.securitycenter", "com.miui.permcenter.autostart.AutoStartManagementActivity"},
                {"com.miui.securitycenter", "com.miui.powercenter.PowerSettings"}};
        for (String[] t : targets) {
            try { startActivity(new Intent().setComponent(new ComponentName(t[0], t[1]))); return; } catch (Exception ignored) { }
        }
        appSettings();
    }

    private void appSettings() {
        startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + getPackageName())));
    }

    // ---------------- UI helper ----------------
    private int dp(int v) { return (int) (v * getResources().getDisplayMetrics().density); }
    private void toast(String s) { Toast.makeText(this, s, Toast.LENGTH_SHORT).show(); }
    private static String num(double v) { return v == Math.rint(v) ? String.valueOf((long) v) : String.valueOf(v); }
    private static double d(EditText e, double def) {
        String s = e.getText().toString().trim().replace(',', '.');
        return s.isEmpty() ? def : Double.parseDouble(s);
    }

    private TextView text(String s, int sp, int color, boolean bold) {
        TextView t = new TextView(this);
        t.setText(s); t.setTextSize(sp); t.setTextColor(color);
        if (bold) t.setTypeface(Typeface.DEFAULT_BOLD);
        t.setPadding(0, dp(4), 0, dp(4));
        return t;
    }

    private LinearLayout card(LinearLayout root, String title) {
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setPadding(dp(14), dp(12), dp(14), dp(12));
        GradientDrawable g = new GradientDrawable();
        g.setColor(CARD); g.setCornerRadius(dp(14));
        c.setBackground(g);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(14);
        c.setLayoutParams(lp);
        c.addView(text(title, 16, GOLD, true));
        root.addView(c);
        return c;
    }

    private Button button(LinearLayout parent, String label, View.OnClickListener l) {
        Button b = new Button(this);
        b.setText(label); b.setAllCaps(false); b.setTextColor(Color.BLACK); b.setTextSize(15);
        GradientDrawable g = new GradientDrawable();
        g.setColor(GOLD); g.setCornerRadius(dp(10));
        b.setBackground(g);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(46));
        lp.topMargin = dp(8);
        b.setLayoutParams(lp);
        b.setGravity(Gravity.CENTER);
        b.setOnClickListener(l);
        parent.addView(b);
        return b;
    }

    private EditText edit(LinearLayout parent, String hint, int type) {
        parent.addView(text(hint, 12, DIM, false));
        EditText e = new EditText(this);
        e.setInputType(type); e.setTextColor(TXT); e.setHintTextColor(DIM); e.setSingleLine(true);
        parent.addView(e);
        return e;
    }

    private CheckBox check(LinearLayout parent, String label) {
        CheckBox c = new CheckBox(this);
        c.setText(label); c.setTextColor(TXT);
        parent.addView(c);
        return c;
    }

    private RadioButton radio(String label, int id) {
        RadioButton r = new RadioButton(this);
        r.setText(label); r.setTextColor(TXT); r.setId(id);
        return r;
    }
}
