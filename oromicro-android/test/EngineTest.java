import it.essentialapp.oromicro.Engine;
import it.essentialapp.oromicro.Engine.Bar;
import it.essentialapp.oromicro.Engine.Event;
import java.io.*;
import java.util.*;

/** Fa girare il motore dell'app sui dati storici e confronta i trade con il backtest Python. */
public class EngineTest {
    static List<Bar> load(String f) throws IOException {
        List<Bar> out = new ArrayList<>();
        try (BufferedReader r = new BufferedReader(new FileReader(f))) {
            String s;
            while ((s = r.readLine()) != null) {
                String[] p = s.split(",");
                out.add(new Bar(Long.parseLong(p[0]), Double.parseDouble(p[1]), Double.parseDouble(p[2]), Double.parseDouble(p[3]), Double.parseDouble(p[4])));
            }
        }
        return out;
    }

    public static void main(String[] a) throws Exception {
        String dir = a.length > 0 ? a[0] : ".";
        List<Bar> m5 = load(dir + "/m5.csv"), m15 = load(dir + "/m15.csv"), d1 = load(dir + "/d1.csv");
        Engine e = new Engine();
        e.costPerTrade = 0.40;
        List<long[]> mine = new ArrayList<>(); List<Double> pnl = new ArrayList<>();
        Map<Long, Integer> openSess = new HashMap<>();
        int j15 = 0, jd = 0;
        for (int i = 1; i < m5.size(); i++) {
            Bar b = m5.get(i);
            long now = b.t;
            while (j15 < m15.size() && m15.get(j15).t + 900 <= now) j15++;
            while (jd < d1.size() && d1.get(jd).t < now) jd++;
            List<Bar> m15c = m15.subList(Math.max(0, j15 - 300), j15);
            List<Bar> d1c = d1.subList(Math.max(0, jd - 80), jd);
            List<Bar> m5c = m5.subList(Math.max(0, i - 400), i);
            // un buco nei dati (weekend) = nuova candela comunque
            for (Event ev : e.onNewBar(now, b.o, 0, m5c, m15c, d1c)) {
                if (ev.type == Event.OPEN) mine.add(new long[]{ev.t, ev.session, ev.dir});
                if (ev.type == Event.CLOSE) pnl.add(ev.pnl);
            }
            for (Event ev : e.checkExits(b)) if (ev.type == Event.CLOSE) pnl.add(ev.pnl);
        }
        // riferimento
        Set<String> ref = new HashSet<>(); double refP = 0; int refN = 0;
        try (BufferedReader r = new BufferedReader(new FileReader(dir + "/ref.csv"))) {
            String s;
            while ((s = r.readLine()) != null) { String[] p = s.split(","); ref.add(p[0] + "," + p[1] + "," + p[2]); refP += Double.parseDouble(p[3]); refN++; }
        }
        int match = 0; Set<String> mineSet = new HashSet<>();
        for (long[] m : mine) { String k = m[0] + "," + m[1] + "," + m[2]; mineSet.add(k); if (ref.contains(k)) match++; }
        double myP = 0; for (double p : pnl) myP += p;
        System.out.printf("Backtest Python: %d trade, risultato %.1f $ (0,01 lotti)%n", refN, refP);
        System.out.printf("Motore app     : %d trade, risultato %.1f $ (0,01 lotti)%n", mine.size(), myP);
        System.out.printf("Trade identici (stesso minuto, sessione, direzione): %d (%.1f%%)%n", match, 100.0 * match / refN);
        int shown = 0;
        for (String k : ref) if (!mineSet.contains(k) && shown++ < 5) System.out.println("  solo backtest: " + k);
        shown = 0;
        for (String k : mineSet) if (!ref.contains(k) && shown++ < 5) System.out.println("  solo app     : " + k);
    }
}
