package it.essentialapp.oromicro;

import android.app.KeyguardManager;
import android.content.Context;
import android.os.PowerManager;

/** Decide se l'ultimo segnale si puo' ancora aprire in automatico su MT4 (entro 3 minuti, prezzo entro 5 $). */
public class AutoGate {
    static final long MAX_AGE_S = 180;
    static final double MAX_DRIFT = 5.0;

    static synchronized void tryStart(Context c, String why) {
        Store st = new Store(c);
        if (!st.autoOn()) return;
        int dir = st.sigDir(); long t = st.sigT();
        if (dir == 0 || t == 0 || t == st.autoDoneT()) return;        // nessun segnale nuovo
        if (AutoTrade.busy) return;
        long now = System.currentTimeMillis() / 1000;

        // lo schermo deve essere acceso e sbloccato: se no aspettiamo lo sblocco
        PowerManager pm = (PowerManager) c.getSystemService(Context.POWER_SERVICE);
        KeyguardManager km = (KeyguardManager) c.getSystemService(Context.KEYGUARD_SERVICE);
        boolean unlocked = pm != null && pm.isInteractive() && (km == null || !km.isKeyguardLocked());

        long age = now - t;
        if (age > MAX_AGE_S) {
            if (!unlocked) return;                                     // lo diciamo quando lo guardi
            st.autoDone(t);
            st.log(OroService.time(now) + "  AUTO non aperto: segnale scaduto (" + age / 60 + " min)");
            OroService.alert(c, "⏱ Segnale scaduto", "Sono passati " + (age / 60) + " min dall'avviso (limite 3): non apro in automatico per non entrare tardi.", false);
            return;
        }
        if (!unlocked) return;

        OroService.Snapshot sn = OroService.snap;
        if (sn == null || sn.price <= 0 || now - sn.t > 90) { st.autoDone(t); fail(c, st, "prezzo attuale non disponibile"); return; }
        double drift = Math.abs(sn.price - st.sigEntry());
        if (drift > MAX_DRIFT) {
            st.autoDone(t);
            fail(c, st, String.format(java.util.Locale.ITALY, "prezzo gia' scappato di %.2f $ dal segnale (limite 5 $)", drift));
            return;
        }
        Mt4Helper h = Mt4Helper.instance;
        if (h == null) { st.autoDone(t); fail(c, st, "assistente MT4 spento (Impostazioni → Accessibilita' → OroMicro)"); return; }
        st.autoDone(t);
        st.log(OroService.time(now) + "  AUTO avvio " + (dir > 0 ? "BUY" : "SELL") + " (" + why + ", " + age + " s, scarto " + Engine.fmt(drift) + " $)");
        h.startAuto(dir, st.autoReal());
    }

    private static void fail(Context c, Store st, String why) {
        st.log(OroService.time(System.currentTimeMillis() / 1000) + "  AUTO non aperto: " + why);
        OroService.alert(c, "⚠ Apertura automatica non fatta", why + ". Se vuoi, apri tu a mano.", false);
    }
}
