package it.essentialapp.zonebreakeven;

import android.content.Context;

import org.json.JSONArray;

import java.io.*;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Prezzi pubblici di Binance (nessun account). Le candele da 30 minuti restano salvate sul telefono. */
public class Data {
    static final String[] HOSTS = {"https://data-api.binance.vision", "https://api.binance.com"};
    static final String[] TREND = {"PAXGUSDT", "BTCUSDT"};
    static final long FLOOR = 1601510400L;                 // 1/10/2020: prima l'oro non era quotato su Binance
    static final long HISTORY = 50 * 86400L;               // storico necessario prima dell'avvio (canale da 150 candele H4)

    static String get(String path) throws IOException {
        IOException last = null;
        for (String h : HOSTS) {
            HttpURLConnection c = null;
            try {
                c = (HttpURLConnection) new URL(h + path).openConnection();
                c.setConnectTimeout(9000); c.setReadTimeout(12000);
                int code = c.getResponseCode();
                if (code != 200) { last = new IOException("risposta " + code + " dal server dei prezzi"); if (code == 429 || code == 418) throw last; continue; }
                ByteArrayOutputStream o = new ByteArrayOutputStream(); byte[] b = new byte[16384]; int n;
                try (InputStream in = c.getInputStream()) { while ((n = in.read(b)) > 0) o.write(b, 0, n); }
                return new String(o.toByteArray(), StandardCharsets.UTF_8);
            } catch (IOException e) {
                last = e; if (e.getMessage() != null && (e.getMessage().contains(" 429 ") || e.getMessage().contains(" 418 "))) throw e;
            } finally { if (c != null) c.disconnect(); }
        }
        throw last != null ? last : new IOException("rete assente");
    }

    static List<Trend.Bar> klines(String sym, String tf, long fromSec, int limit) throws Exception {
        JSONArray a = new JSONArray(get("/api/v3/klines?symbol=" + sym + "&interval=" + tf + "&limit=" + limit + (fromSec > 0 ? "&startTime=" + fromSec * 1000 : "")));
        List<Trend.Bar> r = new ArrayList<>(a.length());
        for (int i = 0; i < a.length(); i++) {
            JSONArray k = a.getJSONArray(i);
            r.add(new Trend.Bar(k.getLong(0) / 1000, Double.parseDouble(k.getString(1)), Double.parseDouble(k.getString(2)), Double.parseDouble(k.getString(3)), Double.parseDouble(k.getString(4))));
        }
        return r;
    }

    // ---------------- candele da 30 minuti del conto demo ----------------
    static final Map<String, List<Trend.Bar>> M30 = new HashMap<>();

    static synchronized List<Trend.Bar> m30(Context c, String sym, long start) throws Exception {
        long need = Math.max(FLOOR, start - HISTORY); need -= need % 1800;
        File f = new File(c.getFilesDir(), sym + "_30m.bin");
        List<Trend.Bar> b = M30.get(sym);
        if (b == null) b = load(f);
        if (!b.isEmpty() && b.get(0).t > need + 2 * 86400L) b = new ArrayList<>();
        else b = new ArrayList<>(b);
        long from = b.isEmpty() ? need : b.get(b.size() - 1).t;             // l'ultima poteva essere ancora aperta: la rilegge
        int before = b.size();
        while (true) {
            List<Trend.Bar> x = klines(sym, "30m", from, 1000);
            for (Trend.Bar q : x) {
                if (!b.isEmpty() && q.t == b.get(b.size() - 1).t) b.set(b.size() - 1, q);
                else if (b.isEmpty() || q.t > b.get(b.size() - 1).t) b.add(q);
            }
            if (x.size() < 1000) break;
            from = x.get(x.size() - 1).t;
        }
        if (b.isEmpty()) throw new IOException("nessuna candela ricevuta");
        M30.put(sym, b);
        if (b.size() != before) save(f, b);
        return b;
    }
    static List<Trend.Bar> load(File f) {
        List<Trend.Bar> r = new ArrayList<>();
        if (!f.exists()) return r;
        try (DataInputStream d = new DataInputStream(new BufferedInputStream(new FileInputStream(f)))) {
            int n = d.readInt(); long p = 0;
            for (int i = 0; i < n; i++) { Trend.Bar b = new Trend.Bar(d.readLong(), d.readDouble(), d.readDouble(), d.readDouble(), d.readDouble()); if (b.t <= p) return new ArrayList<>(); p = b.t; r.add(b); }
            return r;
        } catch (Exception e) { return new ArrayList<>(); }                   // file rovinato: si riscarica
    }
    static void save(File f, List<Trend.Bar> b) {
        File t = new File(f.getPath() + ".tmp");
        try (DataOutputStream d = new DataOutputStream(new BufferedOutputStream(new FileOutputStream(t)))) {
            d.writeInt(b.size()); for (Trend.Bar x : b) { d.writeLong(x.t); d.writeDouble(x.o); d.writeDouble(x.h); d.writeDouble(x.l); d.writeDouble(x.c); }
        } catch (IOException e) { t.delete(); return; }
        if (!t.renameTo(f)) t.delete();
    }

    // ---------------- candele della scheda Zone ----------------
    static final Map<String, List<Trend.Bar>> Z = new HashMap<>();
    static synchronized List<Trend.Bar> zone(String sym, String tf, int sec) throws Exception {
        String k = sym + tf; List<Trend.Bar> b = Z.get(k); long now = System.currentTimeMillis() / 1000;
        if (b == null || b.isEmpty() || now - b.get(b.size() - 1).t > 50L * sec) b = klines(sym, tf, 0, 1000);
        else {
            b = new ArrayList<>(b);
            for (Trend.Bar q : klines(sym, tf, b.get(b.size() - 1).t, 100)) if (q.t == b.get(b.size() - 1).t) b.set(b.size() - 1, q); else if (q.t > b.get(b.size() - 1).t) b.add(q);
            while (b.size() > 1000) b.remove(0);
        }
        Z.put(k, b); return b;
    }
}
