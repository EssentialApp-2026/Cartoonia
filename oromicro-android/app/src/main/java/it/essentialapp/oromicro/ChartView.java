package it.essentialapp.oromicro;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.DashPathEffect;
import android.graphics.Paint;
import android.graphics.Path;
import android.view.View;

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;

/**
 * Grafico disegnato a mano (niente librerie):
 *  1) candele M5 con range ASIA/NY, posizioni aperte (entrata/SL/TP) e prezzo attuale
 *  2) candele M15 con EMA 9 e EMA 21 (MercatiAI)
 *  3) RSI 14 su M15 con le soglie 30/42/58/70 usate da MercatiAI
 */
public class ChartView extends View {
    public int barsM5 = 96, barsM15 = 64;
    private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final float d;
    static final int UP = 0xFF22C55E, DN = 0xFFEF4444, GRID = 0xFF1F2937, TXT = 0xFF9CA3AF, GOLD = 0xFFF5C542,
            ASIA = 0xFF38BDF8, NY = 0xFFC084FC, CYAN = 0xFF22D3EE;
    static final DateTimeFormatter HM = DateTimeFormatter.ofPattern("HH:mm", Locale.ITALY);

    public ChartView(Context c) {
        super(c);
        d = c.getResources().getDisplayMetrics().density;
    }

    @Override
    protected void onMeasure(int w, int h) {
        int width = MeasureSpec.getSize(w);
        setMeasuredDimension(width, (int) (560 * d));
    }

    @Override
    protected void onDraw(Canvas cv) {
        cv.drawColor(0xFF0B0F17);
        OroService.Snapshot s = OroService.snap;
        p.setTextSize(12 * d);
        if (s == null || s.m5.size() < 10) {
            p.setColor(TXT); p.setStyle(Paint.Style.FILL);
            cv.drawText("Avvia il motore: il grafico compare appena arrivano i prezzi.", 12 * d, 40 * d, p);
            return;
        }
        float W = getWidth(), padR = 62 * d, padL = 6 * d;
        float y0 = 18 * d, h1 = 300 * d, y1 = y0 + h1 + 26 * d, h2 = 140 * d, y2 = y1 + h2 + 20 * d, h3 = 60 * d;

        // ---------------- 1) M5 ----------------
        List<Engine.Bar> m5 = s.m5.subList(Math.max(0, s.m5.size() - barsM5), s.m5.size());
        double hi = -1e9, lo = 1e9;
        for (Engine.Bar b : m5) { hi = Math.max(hi, b.h); lo = Math.min(lo, b.l); }
        for (int k = 0; k < 2; k++) if (s.rangeOk[k]) { hi = Math.max(hi, s.rangeHi[k]); lo = Math.min(lo, s.rangeLo[k]); }
        for (Engine.Position o : s.open) if (o != null) { hi = Math.max(hi, Math.max(o.sl, o.tp)); lo = Math.min(lo, Math.min(o.sl, o.tp)); }
        double pad = (hi - lo) * 0.04; hi += pad; lo -= pad;
        title(cv, "ORO M5  ·  prezzo " + Engine.fmt(s.price), padL, y0 - 4 * d, GOLD);
        grid(cv, padL, y0, W - padR, h1, hi, lo);
        float cw = (W - padR - padL) / m5.size();
        long t0 = m5.get(0).t;
        for (int i = 0; i < m5.size(); i++) candle(cv, m5.get(i), padL + i * cw, cw, y0, h1, hi, lo);
        timeLabels(cv, m5, padL, cw, y0 + h1);
        // range ASIA / NY
        for (int k = 0; k < 2; k++) {
            if (!s.rangeOk[k]) continue;
            long from = s.dayStart + Engine.RANGE_FROM[k] * 3600L, to = s.dayStart + Engine.RANGE_TO[k] * 3600L;
            float xa = padL + Math.max(0, (from - t0) / 300f) * cw;
            int col = k == 0 ? ASIA : NY;
            hline(cv, xa, W - padR, yOf(s.rangeHi[k], y0, h1, hi, lo), col, true, (k == 0 ? "ASIA max " : "NY max ") + Engine.fmt(s.rangeHi[k]));
            hline(cv, xa, W - padR, yOf(s.rangeLo[k], y0, h1, hi, lo), col, true, (k == 0 ? "ASIA min " : "NY min ") + Engine.fmt(s.rangeLo[k]));
            float xb = padL + Math.max(0, (to - t0) / 300f) * cw;
            if (xb > padL && xb < W - padR) { p.setColor(col); p.setAlpha(60); p.setStyle(Paint.Style.STROKE); cv.drawLine(xb, y0, xb, y0 + h1, p); p.setAlpha(255); }
        }
        // posizioni aperte
        for (Engine.Position o : s.open) {
            if (o == null) continue;
            String n = Engine.NAME[o.session] + (o.dir > 0 ? " BUY " : " SELL ");
            hline(cv, padL, W - padR, yOf(o.entry, y0, h1, hi, lo), 0xFFFFFFFF, false, n + Engine.fmt(o.entry));
            hline(cv, padL, W - padR, yOf(o.sl, y0, h1, hi, lo), DN, false, "SL " + Engine.fmt(o.sl));
            hline(cv, padL, W - padR, yOf(o.tp, y0, h1, hi, lo), UP, false, "TP " + Engine.fmt(o.tp));
        }
        hline(cv, padL, W - padR, yOf(s.price, y0, h1, hi, lo), GOLD, true, Engine.fmt(s.price));

        // ---------------- 2) M15 + EMA ----------------
        List<Engine.Bar> all15 = s.m15;
        if (all15.size() > 30 && s.merc != null && s.merc.e9.length == all15.size()) {
            int from = Math.max(0, all15.size() - barsM15);
            List<Engine.Bar> m15 = all15.subList(from, all15.size());
            double h2i = -1e9, l2 = 1e9;
            for (int i = from; i < all15.size(); i++) {
                Engine.Bar b = all15.get(i);
                h2i = Math.max(h2i, Math.max(b.h, Math.max(s.merc.e9[i], s.merc.e21[i])));
                l2 = Math.min(l2, Math.min(b.l, Math.min(s.merc.e9[i], s.merc.e21[i])));
            }
            double pd = (h2i - l2) * 0.05; h2i += pd; l2 -= pd;
            title(cv, "M15  ·  EMA 9 (oro)  ·  EMA 21 (azzurro)", padL, y1 - 6 * d, TXT);
            grid(cv, padL, y1, W - padR, h2, h2i, l2);
            float cw2 = (W - padR - padL) / m15.size();
            for (int i = 0; i < m15.size(); i++) candle(cv, m15.get(i), padL + i * cw2, cw2, y1, h2, h2i, l2);
            line(cv, s.merc.e9, from, padL, cw2, y1, h2, h2i, l2, GOLD);
            line(cv, s.merc.e21, from, padL, cw2, y1, h2, h2i, l2, CYAN);

            // ---------------- 3) RSI ----------------
            title(cv, "RSI 14 (M15): " + String.format(Locale.ITALY, "%.1f", s.merc.rsi[s.merc.rsi.length - 1]), padL, y2 - 6 * d, TXT);
            p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(1); p.setColor(GRID);
            cv.drawRect(padL, y2, W - padR, y2 + h3, p);
            for (int lv : new int[]{30, 42, 58, 70}) {
                float y = y2 + h3 - (float) (lv / 100.0 * h3);
                p.setColor(lv == 30 || lv == 70 ? 0xFF4B5563 : 0xFF374151);
                p.setPathEffect(new DashPathEffect(new float[]{6 * d, 4 * d}, 0));
                cv.drawLine(padL, y, W - padR, y, p);
                p.setPathEffect(null);
                p.setStyle(Paint.Style.FILL); p.setColor(TXT); p.setTextSize(9 * d);
                cv.drawText(String.valueOf(lv), W - padR + 4 * d, y + 3 * d, p);
                p.setStyle(Paint.Style.STROKE);
            }
            line(cv, s.merc.rsi, from, padL, cw2, y2, h3, 100, 0, 0xFFF472B6);
        }
    }

    // ---------------- disegno ----------------
    private float yOf(double v, float top, float h, double hi, double lo) { return top + (float) ((hi - v) / (hi - lo) * h); }

    private void candle(Canvas cv, Engine.Bar b, float x, float w, float top, float h, double hi, double lo) {
        boolean up = b.c >= b.o;
        p.setColor(up ? UP : DN);
        p.setStyle(Paint.Style.FILL);
        p.setStrokeWidth(Math.max(1, d));
        float cx = x + w / 2;
        cv.drawLine(cx, yOf(b.h, top, h, hi, lo), cx, yOf(b.l, top, h, hi, lo), p);
        float yo = yOf(b.o, top, h, hi, lo), yc = yOf(b.c, top, h, hi, lo);
        float bw = Math.max(1, w * 0.7f);
        cv.drawRect(cx - bw / 2, Math.min(yo, yc), cx + bw / 2, Math.max(Math.max(yo, yc), Math.min(yo, yc) + 1), p);
    }

    private void grid(Canvas cv, float x0, float y0, float x1, float h, double hi, double lo) {
        p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(1); p.setColor(GRID);
        cv.drawRect(x0, y0, x1, y0 + h, p);
        p.setTextSize(9 * d);
        for (int i = 0; i <= 4; i++) {
            double v = lo + (hi - lo) * i / 4;
            float y = yOf(v, y0, h, hi, lo);
            p.setStyle(Paint.Style.STROKE); p.setColor(GRID); cv.drawLine(x0, y, x1, y, p);
            p.setStyle(Paint.Style.FILL); p.setColor(TXT); cv.drawText(Engine.fmt(v), x1 + 4 * d, y + 3 * d, p);
        }
    }

    private void hline(Canvas cv, float x0, float x1, float y, int color, boolean dashed, String label) {
        p.setStyle(Paint.Style.STROKE); p.setColor(color); p.setStrokeWidth(1.4f * d);
        if (dashed) p.setPathEffect(new DashPathEffect(new float[]{7 * d, 5 * d}, 0));
        cv.drawLine(x0, y, x1, y, p);
        p.setPathEffect(null);
        p.setStyle(Paint.Style.FILL); p.setTextSize(9.5f * d);
        float tw = p.measureText(label);
        p.setColor(0xCC0B0F17); cv.drawRect(x1 - tw - 6 * d, y - 11 * d, x1, y - 1 * d, p);
        p.setColor(color); cv.drawText(label, x1 - tw - 3 * d, y - 3 * d, p);
    }

    private void line(Canvas cv, double[] v, int from, float x0, float cw, float top, float h, double hi, double lo, int color) {
        Path path = new Path();
        for (int i = from; i < v.length; i++) {
            float x = x0 + (i - from) * cw + cw / 2, y = yOf(v[i], top, h, hi, lo);
            if (i == from) path.moveTo(x, y); else path.lineTo(x, y);
        }
        p.setStyle(Paint.Style.STROKE); p.setColor(color); p.setStrokeWidth(1.6f * d);
        cv.drawPath(path, p);
    }

    private void title(Canvas cv, String t, float x, float y, int color) {
        p.setStyle(Paint.Style.FILL); p.setColor(color); p.setTextSize(11.5f * d);
        cv.drawText(t, x, y, p);
    }

    private void timeLabels(Canvas cv, List<Engine.Bar> bars, float x0, float cw, float y) {
        p.setStyle(Paint.Style.FILL); p.setColor(TXT); p.setTextSize(9 * d);
        int step = Math.max(1, bars.size() / 6);
        ZoneId rome = ZoneId.of("Europe/Rome");
        for (int i = 0; i < bars.size(); i += step)
            cv.drawText(Instant.ofEpochSecond(bars.get(i).t).atZone(rome).format(HM), x0 + i * cw, y + 12 * d, p);
    }
}
