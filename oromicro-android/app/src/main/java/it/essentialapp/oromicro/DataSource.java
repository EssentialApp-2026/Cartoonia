package it.essentialapp.oromicro;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;

/** Prezzi dell'oro in tempo reale: OANDA (consigliato, gratis con conto demo) oppure Twelve Data (chiave gratuita). */
public class DataSource {

    public static class Series {
        public List<Engine.Bar> complete = new ArrayList<>();
        public Engine.Bar current;        // candela in corso (puo' essere null)
        public double spread = 0;         // ask - bid
    }

    public static final int OANDA = 0, TWELVE = 1, BINANCE = 2;
    public int provider = OANDA;
    public String token = "";
    public boolean oandaLive = false;     // false = server demo (fxpractice)

    // ------------------------------------------------------------------
    public Series candles(String gran, int count) throws Exception {
        if (provider == BINANCE) return gran.equals("D") ? binanceDaily() : binance(gran.equals("M5") ? "5m" : "15m", count, 0);
        return provider == OANDA ? oanda(gran, count) : twelve(gran, count);
    }

    // ---------------- Binance PAXG/USDT (senza account, tempo reale) ----------------
    private Series binance(String interval, int limit, long endMs) throws Exception {
        String url = "https://data-api.binance.vision/api/v3/klines?symbol=PAXGUSDT&interval=" + interval + "&limit=" + Math.min(limit, 1000);
        if (endMs > 0) url += "&endTime=" + endMs;
        JSONArray arr = new JSONArray(get(url, null, false));
        long nowMs = System.currentTimeMillis();
        Series s = new Series();
        for (int i = 0; i < arr.length(); i++) {
            JSONArray k = arr.getJSONArray(i);
            Engine.Bar bar = new Engine.Bar(k.getLong(0) / 1000, Double.parseDouble(k.getString(1)), Double.parseDouble(k.getString(2)),
                    Double.parseDouble(k.getString(3)), Double.parseDouble(k.getString(4)));
            if (k.getLong(6) < nowMs) s.complete.add(bar); else s.current = bar;
        }
        s.spread = 0.30;   // spread tipico dell'oro sul broker
        return s;
    }

    /** Candele giornaliere a mezzanotte italiana (come il server ActivTrades), costruite dalle orarie. */
    private Series binanceDaily() throws Exception {
        Series a = binance("1h", 1000, 0);
        long firstMs = a.complete.isEmpty() ? System.currentTimeMillis() : a.complete.get(0).t * 1000;
        Series b = binance("1h", 1000, firstMs - 1);
        List<Engine.Bar> hours = new ArrayList<>(b.complete);
        for (Engine.Bar x : a.complete) if (hours.isEmpty() || x.t > hours.get(hours.size() - 1).t) hours.add(x);
        java.time.ZoneId rome = java.time.ZoneId.of("Europe/Rome");
        Series d = new Series();
        java.time.LocalDate cur = null; Engine.Bar day = null;
        for (Engine.Bar x : hours) {
            java.time.LocalDate ld = java.time.Instant.ofEpochSecond(x.t).atZone(rome).toLocalDate();
            if (!ld.equals(cur)) {
                if (day != null) d.complete.add(day);
                cur = ld;
                day = new Engine.Bar(ld.atStartOfDay(rome).toEpochSecond(), x.o, x.h, x.l, x.c);
            } else { day.h = Math.max(day.h, x.h); day.l = Math.min(day.l, x.l); day.c = x.c; }
        }
        // l'ultimo giorno (oggi) resta incompleto: non lo aggiungo
        return d;
    }

    // ---------------- OANDA v20 ----------------
    private Series oanda(String gran, int count) throws Exception {
        String host = oandaLive ? "https://api-fxtrade.oanda.com" : "https://api-fxpractice.oanda.com";
        String url = host + "/v3/instruments/XAU_USD/candles?price=BA&granularity=" + gran + "&count=" + count;
        if (gran.equals("D")) url += "&dailyAlignment=0&alignmentTimezone=" + URLEncoder.encode("Europe/Rome", "UTF-8");
        JSONObject js = new JSONObject(get(url, "Bearer " + token, true));
        JSONArray arr = js.getJSONArray("candles");
        Series s = new Series();
        for (int i = 0; i < arr.length(); i++) {
            JSONObject c = arr.getJSONObject(i);
            long t = (long) Double.parseDouble(c.getString("time"));
            JSONObject b = c.getJSONObject("bid");
            Engine.Bar bar = new Engine.Bar(t, b.getDouble("o"), b.getDouble("h"), b.getDouble("l"), b.getDouble("c"));
            if (c.getBoolean("complete")) s.complete.add(bar);
            else {
                s.current = bar;
                if (c.has("ask")) s.spread = Math.max(0, c.getJSONObject("ask").getDouble("c") - b.getDouble("c"));
            }
        }
        return s;
    }

    // ---------------- Twelve Data ----------------
    private Series twelve(String gran, int count) throws Exception {
        String interval = gran.equals("M5") ? "5min" : gran.equals("M15") ? "15min" : "1day";
        int sec = gran.equals("M5") ? 300 : gran.equals("M15") ? 900 : 86400;
        String url = "https://api.twelvedata.com/time_series?symbol=" + URLEncoder.encode("XAU/USD", "UTF-8") +
                "&interval=" + interval + "&outputsize=" + count + "&order=ASC&timezone=UTC&apikey=" + URLEncoder.encode(token, "UTF-8");
        JSONObject js = new JSONObject(get(url, null, false));
        if (js.has("status") && "error".equals(js.optString("status"))) throw new Exception("Twelve Data: " + js.optString("message"));
        JSONArray arr = js.getJSONArray("values");
        DateTimeFormatter f1 = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss"), f2 = DateTimeFormatter.ofPattern("yyyy-MM-dd");
        long nowS = System.currentTimeMillis() / 1000;
        Series s = new Series();
        for (int i = 0; i < arr.length(); i++) {
            JSONObject c = arr.getJSONObject(i);
            String d = c.getString("datetime");
            long t = d.length() > 10 ? LocalDateTime.parse(d, f1).toEpochSecond(ZoneOffset.UTC)
                                     : java.time.LocalDate.parse(d, f2).atStartOfDay().toEpochSecond(ZoneOffset.UTC);
            Engine.Bar bar = new Engine.Bar(t, c.getDouble("open"), c.getDouble("high"), c.getDouble("low"), c.getDouble("close"));
            if (t + sec <= nowS) s.complete.add(bar); else s.current = bar;
        }
        s.spread = 0.30;   // Twelve Data non da' bid/ask: spread tipico oro
        return s;
    }

    // ------------------------------------------------------------------
    private static String get(String url, String auth, boolean unix) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setConnectTimeout(10000);
        c.setReadTimeout(15000);
        if (auth != null) c.setRequestProperty("Authorization", auth);
        if (unix) c.setRequestProperty("Accept-Datetime-Format", "UNIX");
        int code = c.getResponseCode();
        InputStream in = code >= 400 ? c.getErrorStream() : c.getInputStream();
        StringBuilder sb = new StringBuilder();
        if (in != null) try (BufferedReader r = new BufferedReader(new InputStreamReader(in, "UTF-8"))) {
            String line; while ((line = r.readLine()) != null) sb.append(line);
        }
        c.disconnect();
        if (code == 401) throw new Exception("Token non valido (401): controlla il token nelle impostazioni");
        if (code >= 400) throw new Exception("Errore " + code + ": " + (sb.length() > 160 ? sb.substring(0, 160) : sb));
        return sb.toString();
    }
}
