package it.essentialapp.copiamt4;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** Un elemento dello schermo di MT4, copiato in Java puro per poterlo provare senza telefono. */
public class N {
    public String text = "", desc = "", id = "", cls = ""; public boolean click, edit, scroll; public int l, t, r, b;
    public List<N> kids = new ArrayList<>(); public N parent; public Object ref;

    String label() { return (text + " " + desc).trim(); }
    String low() { return label().toLowerCase(Locale.ROOT); }
    int cx() { return (l + r) / 2; }
    int cy() { return (t + b) / 2; }
    void collect(List<N> o) { o.add(this); for (N k : kids) k.collect(o); }

    static N byId(List<N> ns, String id) { for (N n : ns) if (n.id.endsWith(":id/" + id)) return n; return null; }
    static N child(N p, String id) { if (p == null) return null; List<N> o = new ArrayList<>(); p.collect(o); return byId(o, id); }
    static N starts(List<N> ns, String... w) { for (N n : ns) for (String x : w) if (n.low().startsWith(x)) return n; return null; }
    static N exact(List<N> ns, String... w) { for (N n : ns) for (String x : w) if (n.low().equals(x)) return n; return null; }
    static N desc(List<N> ns, String... w) { for (N n : ns) for (String x : w) if (n.desc.trim().toLowerCase(Locale.ROOT).equals(x)) return n; return null; }
    static String all(List<N> ns) { StringBuilder s = new StringBuilder(); for (N n : ns) if (!n.label().isEmpty()) s.append(n.label()).append(" | "); return s.toString().toLowerCase(Locale.ROOT).replaceAll("(?<=\\d)[\\s\\u00A0\\u202F\\u2009\\u2007](?=\\d{3}\\b)", ""); }
    static double num(String s) { try { return Double.parseDouble(s.replaceAll("[\\s\\u00A0\\u202F\\u2009\\u2007]", "").replace(',', '.')); } catch (Exception e) { return 0; } }
    /** Icone della barra in basso, da sinistra: 0 = Quotazioni, 2 = Operazioni. */
    static N tab(N root, List<N> ns, int idx) {
        int H = root.b - root.t, W = root.r - root.l; List<N> tabs = new ArrayList<>();
        for (N n : ns) {
            if (!n.click || n.t < root.b - H * 0.13 || n.b - n.t > H * 0.12 || n.r - n.l > W * 0.3) continue;
            boolean dup = false; for (N x : tabs) if (Math.abs(x.cx() - n.cx()) < W * 0.05) dup = true; if (dup) continue;
            int k = 0; while (k < tabs.size() && tabs.get(k).cx() < n.cx()) k++; tabs.add(k, n);
        }
        return tabs.size() >= 5 ? tabs.get(idx) : null;
    }
}
