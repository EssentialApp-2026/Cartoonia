package it.essentialapp.oromicro;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.util.ArrayList;
import java.util.List;

/** Legge dal canale ntfy.sh i messaggi inviati dall'EA OroMicro su MT4. */
public class Bridge {
    public static class Msg {
        public String id, type, who, note; public long t; public int dir, trend, merc;
        public double entry, sl, tp, exit, pnl, price; public double[] rhi = new double[2], rlo = new double[2];
        public String[] st = {"", ""}; public boolean manual, on;
    }

    /** Messaggi nuovi dopo 'sinceId' (o degli ultimi 30 minuti se vuoto). */
    public static List<Msg> poll(String topic, String sinceId) throws Exception {
        String since = (sinceId == null || sinceId.isEmpty()) ? "30m" : sinceId;
        String url = "https://ntfy.sh/" + URLEncoder.encode(topic, "UTF-8") + "/json?poll=1&since=" + URLEncoder.encode(since, "UTF-8");
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setConnectTimeout(10000); c.setReadTimeout(15000);
        int code = c.getResponseCode();
        if (code >= 400) { c.disconnect(); throw new Exception("ntfy " + code); }
        List<Msg> out = new ArrayList<>();
        try (BufferedReader r = new BufferedReader(new InputStreamReader(c.getInputStream(), "UTF-8"))) {
            String line;
            while ((line = r.readLine()) != null) {
                if (line.trim().isEmpty()) continue;
                JSONObject o = new JSONObject(line);
                if (!"message".equals(o.optString("event"))) continue;
                Msg m = new Msg();
                m.id = o.optString("id");
                try {
                    JSONObject j = new JSONObject(o.optString("message"));
                    m.type = j.optString("type"); m.who = j.optString("who"); m.note = j.optString("note");
                    m.t = j.optLong("t"); m.dir = j.optInt("dir"); m.trend = j.optInt("trend"); m.merc = j.optInt("merc");
                    m.entry = j.optDouble("entry"); m.sl = j.optDouble("sl"); m.tp = j.optDouble("tp");
                    m.exit = j.optDouble("exit"); m.pnl = j.optDouble("pnl"); m.price = j.optDouble("price");
                    JSONArray a = j.optJSONArray("rhi"), b = j.optJSONArray("rlo"), s = j.optJSONArray("st");
                    for (int i = 0; i < 2; i++) {
                        if (a != null) m.rhi[i] = a.optDouble(i); if (b != null) m.rlo[i] = b.optDouble(i);
                        if (s != null) m.st[i] = s.optString(i);
                    }
                    m.manual = j.optBoolean("manual"); m.on = j.optBoolean("on");
                } catch (Exception bad) { continue; }   // messaggio non nostro
                out.add(m);
            }
        }
        c.disconnect();
        return out;
    }
}
