package it.essentialapp.copiamt4;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Ordine dell'EA letto dalla notifica di MetaTrader 5. Solo EURUSD e solo i due moduli dell'EA: tutto il resto e' ignorato. */
public class Sig {
    static final double PIP = 1e-4, SL = 30 * PIP, TP = 60 * PIP;
    static final Pattern NEW = Pattern.compile("added order\\s+\\S+\\s+(buy|sell)\\s+([0-9.]+)\\s+EURUSD\\S*\\s+at\\s+market\\s+sl:\\s*([0-9.]+)\\s+tp:\\s*([0-9.]+)\\s*,\\s*(AT44_OMEGA|EA_EMA)\\b", Pattern.CASE_INSENSITIVE);

    public int dir; public double entry, vpsLots; public String module; public long t;

    /** Tutti gli ordini validi dentro un testo. t = ora della notifica, in secondi. */
    public static List<Sig> parse(String text, long t) {
        List<Sig> out = new ArrayList<>(); if (text == null) return out;
        Matcher m = NEW.matcher(text.replaceAll("[\\s\\u00A0\\u202F]+", " "));
        while (m.find()) {
            Sig s = new Sig(); s.dir = m.group(1).equalsIgnoreCase("buy") ? 1 : -1; s.vpsLots = d(m.group(2)); s.module = m.group(5).toUpperCase(java.util.Locale.ROOT); s.t = t;
            double sl = d(m.group(3)), tp = d(m.group(4)); s.entry = (2 * sl + tp) / 3;                  // stop 30 pip, obiettivo 60 pip
            boolean ok = s.entry > 0.5 && s.entry < 2 && Math.abs(s.dir * (s.entry - sl) - SL) < 2 * PIP && Math.abs(s.dir * (tp - s.entry) - TP) < 2 * PIP;
            if (ok) out.add(s);
        }
        return out;
    }
    /** Stessa pausa dell'EA fra due ordini dello stesso modulo: elimina anche i doppioni VPS + PC. */
    public static long cooldown(String module) { return module.equals("EA_EMA") ? 176000 : 144000; }
    /** Lotti per difetto: il rischio non supera mai la percentuale scelta. Zero se nemmeno 0,01 ci sta. */
    public static double lots(double balance, double riskPct, double price) {
        double lossPerLot = 100000 * SL / price;                                                          // euro persi con 1 lotto allo stop
        return Math.min(1, Math.floor(balance * riskPct / 100 / lossPerLot * 100 + 1e-9) / 100);
    }
    static double d(String s) { try { return Double.parseDouble(s); } catch (Exception e) { return 0; } }
}
