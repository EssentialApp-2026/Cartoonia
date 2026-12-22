package it.essentialapp.oromicro;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

/** Impostazioni, stato del motore (posizioni virtuali aperte) e registro eventi, salvati sul telefono. */
public class Store {
    private final SharedPreferences p;
    public Store(Context c) { p = c.getSharedPreferences("oromicro", Context.MODE_PRIVATE); }

    // ---- impostazioni
    public int provider()      { return p.getInt("provider", DataSource.BINANCE); }
    public String token()      { return p.getString("token", ""); }
    public boolean oandaLive() { return p.getBoolean("oandaLive", false); }
    public double stop()       { return Double.longBitsToDouble(p.getLong("stop", Double.doubleToLongBits(25.0))); }
    public double target()     { return Double.longBitsToDouble(p.getLong("target", Double.doubleToLongBits(2.0))); }
    public int maxPer()        { return p.getInt("maxPer", 3); }
    public boolean asia()      { return p.getBoolean("asia", true); }
    public boolean ny()        { return p.getBoolean("ny", true); }
    public boolean merc()      { return p.getBoolean("merc", true); }
    public double balance()    { return Double.longBitsToDouble(p.getLong("balance", Double.doubleToLongBits(250.0))); }
    public double risk()       { return Double.longBitsToDouble(p.getLong("risk", Double.doubleToLongBits(2.0))); }
    public boolean enabled()   { return p.getBoolean("enabled", false); }

    public void saveSettings(int provider, String token, boolean live, double stop, double target, int maxPer,
                             boolean asia, boolean ny, boolean merc, double balance, double risk) {
        p.edit().putInt("provider", provider).putString("token", token.trim()).putBoolean("oandaLive", live)
                .putLong("stop", Double.doubleToLongBits(stop)).putLong("target", Double.doubleToLongBits(target))
                .putInt("maxPer", maxPer).putBoolean("asia", asia).putBoolean("ny", ny).putBoolean("merc", merc)
                .putLong("balance", Double.doubleToLongBits(balance)).putLong("risk", Double.doubleToLongBits(risk)).apply();
    }
    public void setEnabled(boolean on) { p.edit().putBoolean("enabled", on).apply(); }

    // ---- ultimo segnale (per l'assistente MT4) e registrazione schermo
    public void signal(int dir, double entry, long t) { p.edit().putInt("sigDir", dir).putLong("sigEntry", Double.doubleToLongBits(entry)).putLong("sigT", t).apply(); }
    public int sigDir()       { return p.getInt("sigDir", 0); }
    public double sigEntry()  { return Double.longBitsToDouble(p.getLong("sigEntry", 0)); }
    public long sigT()        { return p.getLong("sigT", 0); }
    // apertura automatica su MT4 telefono
    public boolean autoOn()   { return p.getBoolean("autoOn", false); }
    public boolean autoReal() { return p.getBoolean("autoReal", false); }
    public void setAuto(boolean on, boolean real) { p.edit().putBoolean("autoOn", on).putBoolean("autoReal", real).apply(); }
    public long autoDoneT()   { return p.getLong("autoDoneT", 0); }
    public void autoDone(long t) { p.edit().putLong("autoDoneT", t).apply(); }
    public void dumpText(String s) { p.edit().putString("dump", s).apply(); }
    public String dumpText()  { return p.getString("dump", ""); }

    // ---- collegamento con MT4 (ntfy)
    public boolean mt4()            { return p.getBoolean("mt4", false); }
    public String topic()           { return p.getString("topic", ""); }
    public void saveMt4(boolean on, String topic) { p.edit().putBoolean("mt4", on).putString("topic", topic.trim()).apply(); }
    public String bridgeLast()      { return p.getString("bridgeLast", ""); }
    public void bridgeLast(String id) { p.edit().putString("bridgeLast", id).apply(); }
    public long bridgeHB()          { return p.getLong("bridgeHB", 0); }
    public void bridgeHB(long t)    { p.edit().putLong("bridgeHB", t).apply(); }
    public String bridgeStatus()    { return p.getString("bridgeStatus", ""); }
    public void bridgeStatus(String s) { p.edit().putString("bridgeStatus", s).apply(); }
    /** MT4 considerato collegato se ha mandato qualcosa negli ultimi 25 minuti. */
    public boolean mt4Online()      { return mt4() && System.currentTimeMillis() / 1000 - bridgeHB() < 25 * 60; }

    public void apply(Engine e) {
        e.stopDollars = stop(); e.targetR = target(); e.maxPerSession = maxPer();
        e.asiaOn = asia(); e.nyOn = ny(); e.useMercatiAI = merc();
    }

    /** Lotti da usare sul conto reale: rischio % del saldo, minimo 0,01 (1 lotto oro = 100 once). */
    public double lots() {
        double l = Math.floor(balance() * risk() / 100.0 / (stop() * 100.0) / 0.01) * 0.01;
        return Math.max(0.01, Math.round(l * 100) / 100.0);
    }

    // ---- stato del motore
    public void saveWait(Engine e) { p.edit().putBoolean("w0", e.waitInside[0]).putBoolean("w1", e.waitInside[1]).putString("wDay", e.waitDay).apply(); }
    public void loadWait(Engine e) { e.waitInside[0] = p.getBoolean("w0", false); e.waitInside[1] = p.getBoolean("w1", false); e.waitDay = p.getString("wDay", ""); }
    public long lastBarT()          { return p.getLong("lastBarT", 0); }
    public void lastBarT(long t)    { p.edit().putLong("lastBarT", t).apply(); }

    public void saveEngine(Engine e) {
        try {
            JSONObject o = new JSONObject();
            o.put("countDay", e.countDay);
            o.put("c0", e.countToday[0]); o.put("c1", e.countToday[1]);
            JSONArray ps = new JSONArray();
            for (int s = 0; s < 2; s++) {
                Engine.Position x = e.open[s];
                if (x == null) { ps.put(JSONObject.NULL); continue; }
                JSONObject j = new JSONObject();
                j.put("s", x.session); j.put("d", x.dir); j.put("e", x.entry); j.put("sl", x.sl); j.put("tp", x.tp);
                j.put("t", x.openT); j.put("day", x.day);
                ps.put(j);
            }
            o.put("open", ps);
            p.edit().putString("engine", o.toString()).apply();
        } catch (Exception ignored) { }
    }

    public void loadEngine(Engine e) {
        try {
            String s = p.getString("engine", null);
            if (s == null) return;
            JSONObject o = new JSONObject(s);
            e.countDay = o.optString("countDay", "");
            e.countToday[0] = o.optInt("c0"); e.countToday[1] = o.optInt("c1");
            JSONArray ps = o.getJSONArray("open");
            for (int i = 0; i < 2 && i < ps.length(); i++) {
                if (ps.isNull(i)) { e.open[i] = null; continue; }
                JSONObject j = ps.getJSONObject(i);
                Engine.Position x = new Engine.Position();
                x.session = j.getInt("s"); x.dir = j.getInt("d"); x.entry = j.getDouble("e"); x.sl = j.getDouble("sl");
                x.tp = j.getDouble("tp"); x.openT = j.getLong("t"); x.day = j.optString("day");
                e.open[i] = x;
            }
        } catch (Exception ignored) { }
    }

    public void resetEngine() { p.edit().remove("engine").remove("lastBarT").remove("w0").remove("w1").apply(); }

    // ---- registro eventi (ultimi 150)
    public void log(String line) {
        try {
            JSONArray a = new JSONArray(p.getString("log", "[]"));
            JSONArray b = new JSONArray();
            b.put(line);
            for (int i = 0; i < a.length() && i < 149; i++) b.put(a.get(i));
            p.edit().putString("log", b.toString()).apply();
        } catch (Exception ignored) { }
    }
    public String logText() {
        try {
            JSONArray a = new JSONArray(p.getString("log", "[]"));
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < a.length(); i++) sb.append(a.getString(i)).append('\n');
            return sb.length() == 0 ? "Nessun evento ancora." : sb.toString();
        } catch (Exception e) { return ""; }
    }

    // ---- statistiche virtuali (0,01 lotti)
    public void addResult(double pnl) {
        p.edit().putLong("sum", Double.doubleToLongBits(sum() + pnl)).putInt("n", trades() + 1)
                .putInt("w", wins() + (pnl > 0 ? 1 : 0)).apply();
    }
    public double sum()  { return Double.longBitsToDouble(p.getLong("sum", Double.doubleToLongBits(0))); }
    public int trades()  { return p.getInt("n", 0); }
    public int wins()    { return p.getInt("w", 0); }
    public void resetStats() { p.edit().remove("sum").remove("n").remove("w").apply(); }

    // ---- stato per lo schermo
    public void status(String s) { p.edit().putString("status", s).putLong("statusT", System.currentTimeMillis()).apply(); }
    public String status()       { return p.getString("status", "Servizio fermo"); }
    public long statusT()        { return p.getLong("statusT", 0); }
}
