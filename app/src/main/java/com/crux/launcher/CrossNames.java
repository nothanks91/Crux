package com.crux.launcher;

import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.Locale;

/**
 * 2.49 (pedido de Andrés, como Google Maps): globitos con el nombre de las calles que el carro va a cruzar
 * («Cl. 11», «Cra. 19D»). Salen como a una cuadra del cruce y se quitan cuando el cruce queda atrás.
 *
 * Las vías vienen del mapa sin conexión (.map) si cubre la zona y, si no, de las teselas de Overpass que ya usa
 * {@link RoadInfo} (con internet la primera vez; luego quedan guardadas). Se busca a lo largo del rumbo: una vía con
 * nombre cruza la línea por delante del carro (o termina en ella, en una «T») con un ángulo de al menos 30°.
 * La vía por la que va el carro ({@link RoadName#current()}) no cuenta. Todo en un hilo aparte, como mucho una vez
 * cada 1,2 s o cada 10 m; el mapa lee {@link #labels()} al dibujar.
 */
final class CrossNames {
    private CrossNames() { }

    static final class Label {
        String text;
        double la, lo;          // el cruce
        double sla, slo;        // un punto 25 m hacia el lado donde sigue la calle (para poner el globito de ese lado)
        double along;           // metros por delante del carro
        long since;             // cuándo apareció (para el desvanecido)
        long seenAt;            // 2.49 r2: la última vez que la búsqueda lo encontró
    }

    private static volatile Label[] labels = new Label[0];
    private static volatile boolean busy;
    private static double qLa = Double.NaN, qLo;
    private static float qBr = Float.NaN;
    private static long qAt;
    private static final HashMap<String, Long> seen = new HashMap<String, Long>();
    private static final Handler UI = new Handler(Looper.getMainLooper());
    static Runnable onChange;
    static volatile String lastInfo = "—";
    private static volatile Label[] demo;

    static Label[] labels() { Label[] d = demo; return d != null ? d : labels; }

    static void clear() {
        labels = new Label[0]; qLa = Double.NaN; qAt = 0;
        synchronized (seen) { seen.clear(); }
    }

    /** Pruebas («cruces-demo»): dos globitos fijos delante de (la, lo) con rumbo br; null vuelve a lo normal. */
    static void demo(boolean on, double la, double lo, float br) {
        if (!on) { demo = null; return; }
        if (Float.isNaN(br)) br = 0;
        Label a = make("Calle 11", la, lo, br, 70, 1), b = make("Carrera 19D", la, lo, br, 150, -1);
        a.since = b.since = 0;
        demo = new Label[]{a, b};
    }

    /**
     * Pruebas («cruces-demo:2», 2.50 r3): varios cruces seguidos, tan juntos que unos globitos chocan con otros, con la
     * flecha o con la píldora y tienen que irse al otro lado de su calle (así se vio en el Picanto el globito vacío).
     */
    static void demoCrowded(double la, double lo, float br) {
        if (Float.isNaN(br)) br = 0;
        Label[] d = {
            make("Calle 45", la, lo, br, 6, 1), make("Carrera 26B", la, lo, br, 38, 1), make("Carrera 26C", la, lo, br, 44, 1),
            make("Carrera 26D", la, lo, br, 50, -1), make("Calle 11", la, lo, br, 90, 1), make("Carrera 19D", la, lo, br, 150, -1)
        };
        for (Label l : d) l.since = 0;
        demo = d;
    }

    private static Label make(String name, double la, double lo, double br, double along, int side) {
        double[] c = off(la, lo, br, along), sd = off(c[0], c[1], br + 90 * side, 25);
        Label l = new Label();
        l.text = abbrev(name); l.la = c[0]; l.lo = c[1]; l.sla = sd[0]; l.slo = sd[1]; l.along = along;
        return l;
    }

    /** Cada lectura del GPS (Main.feedMap). br = rumbo o NaN si va despacio. */
    static void update(final double la, final double lo, final float br, final float kmh) {
        if (!LiveMapView.crossLabels) { if (labels.length > 0) { clear(); changed(); } return; }
        if (busy) return;
        long now = SystemClock.uptimeMillis();
        double moved = Double.isNaN(qLa) ? Double.MAX_VALUE : OfflineMap.distM(qLa, qLo, la, lo);
        if (Float.isNaN(br)) {
            // parado o muy despacio: se quedan los de antes, salvo que ya se haya movido bastante sin rumbo
            if (moved > 40 && labels.length > 0) { labels = new Label[0]; changed(); }
            return;
        }
        boolean turned = !Float.isNaN(qBr) && Math.abs(((br - qBr) % 360 + 540) % 360 - 180) > 25;
        if (now - qAt < 1200 && moved < 10 && !turned) return;
        if (moved < 4 && !turned && now - qAt < 4000) return;
        qLa = la; qLo = lo; qBr = br; qAt = now;
        busy = true;
        final String cur = RoadName.current();
        new Thread(new Runnable() { public void run() {
            Label[] out = null;
            long t0 = SystemClock.uptimeMillis();
            String src = "";
            try {
                double reach = Math.max(150, Math.min(260, kmh / 3.6 * 12));   // 1-2 cuadras en ciudad, más en vía rápida
                OfflineMap fm = LiveMapView.fileMap;
                ArrayList<OfflineMap.Named> ways;
                if (fm != null && fm.contains(la, lo)) { ways = fm.namedWaysNear(la, lo, reach + 40); src = "archivo"; }
                else { ways = RoadInfo.namedNear(la, lo, reach + 40); src = "internet"; }
                out = find(ways, la, lo, br, reach, cur);
                lastInfo = src + " · " + ways.size() + " tramos · " + out.length + " cruces · " + (SystemClock.uptimeMillis() - t0) + " ms";
            } catch (Throwable e) {
                lastInfo = "error " + e;
                android.util.Log.w("StradaMapa", "calles que cruzan: " + e);
            }
            final Label[] fo = out;
            UI.post(new Runnable() { public void run() {
                busy = false;
                if (fo == null) return;
                long t = SystemClock.uptimeMillis();
                synchronized (seen) {
                    HashMap<String, Long> keep = new HashMap<String, Long>();
                    for (Label l : fo) {
                        Long s = seen.get(l.text);
                        l.since = s != null ? s : t;
                        keep.put(l.text, l.since);
                    }
                    seen.clear(); seen.putAll(keep);
                }
                labels = keep(fo, labels, la, lo, br, t);
                changed();
            }});
        }}, "StradaCruces").start();
    }

    private static void changed() { if (onChange != null) onChange.run(); }

    /**
     * 2.49 r2 (Andrés, Picanto): con el rumbo del GPS que baila un poco, una búsqueda a veces no encuentra un cruce que la
     * anterior sí encontró y el globito se iba antes de llegar. Ahora un globito sigue mientras su cruce esté por delante
     * (más de 3 m, a menos de 45 m del rumbo) y lo hayan encontrado hace menos de 12 s; se quita cuando queda atrás.
     */
    static Label[] keep(Label[] found, Label[] old, double la, double lo, double br, long now) {
        for (Label l : found) l.seenAt = now;
        if (old == null || old.length == 0) return found;
        double kx = 111320.0 * Math.cos(Math.toRadians(la)), ky = 111320.0, r = Math.toRadians(br);
        double ux = Math.sin(r), uy = Math.cos(r), vx = Math.cos(r), vy = -Math.sin(r);
        ArrayList<Label> out = new ArrayList<Label>();
        for (Label l : found) out.add(l);
        for (Label o : old) {
            boolean dup = false;
            for (Label l : found) if (l.text.equals(o.text)) { dup = true; break; }
            if (dup || now - o.seenAt > 12000) continue;
            double dx = (o.lo - lo) * kx, dy = (o.la - la) * ky;
            double ahead = dx * ux + dy * uy, side = Math.abs(dx * vx + dy * vy);
            if (ahead < 3 || side > 45) continue;
            o.along = ahead;
            out.add(o);
        }
        Collections.sort(out, new Comparator<Label>() {
            public int compare(Label a, Label b) { return Double.compare(a.along, b.along); }
        });
        while (out.size() > 4) out.remove(out.size() - 1);
        return out.toArray(new Label[out.size()]);
    }

    /** Los cruces por delante, en metros sobre el rumbo; como mucho 3, uno por calle, el más cercano primero. */
    static Label[] find(ArrayList<OfflineMap.Named> ways, double la, double lo, double br, double reach, String cur) {
        double kx = 111320.0 * Math.cos(Math.toRadians(la)), ky = 111320.0;
        double r = Math.toRadians(br);
        double ux = Math.sin(r), uy = Math.cos(r);     // hacia adelante (este, norte)
        double vx = Math.cos(r), vy = -Math.sin(r);    // hacia la derecha
        String curF = fold(cur);
        HashMap<String, double[]> best = new HashMap<String, double[]>();   // nombre → {adelante, lado, lat, lon}
        HashMap<String, String> shown = new HashMap<String, String>();
        for (OfflineMap.Named w : ways) {
            String f = fold(w.name);
            if (f.length() == 0 || f.equals(curF)) continue;
            double[] p = w.p;
            int last = p.length - 2;
            for (int i = 0; i + 3 < p.length; i += 2) {
                double ax = (p[i + 1] - lo) * kx, ay = (p[i] - la) * ky;
                double bx = (p[i + 3] - lo) * kx, by = (p[i + 2] - la) * ky;
                double aA = ax * ux + ay * uy, bA = ax * vx + ay * vy;   // adelante y lado de A
                double aB = bx * ux + by * uy, bB = bx * vx + by * vy;
                double len = Math.hypot(bx - ax, by - ay);
                if (len < 1) continue;
                if (Math.abs(bB - bA) / len < 0.5) continue;   // casi paralela al rumbo: no es un cruce
                double at, side;
                if ((bA < 0 && bB > 0) || (bA > 0 && bB < 0)) {
                    at = aA + (aB - aA) * (bA / (bA - bB));
                    side = Math.abs(bB) >= Math.abs(bA) ? Math.signum(bB) : Math.signum(bA);
                } else if (i == 0 && Math.abs(bA) < Math.max(14, aA * 0.12)) {            // la calle empieza en la vía (una «T»)
                    at = aA; side = Math.signum(bB);
                } else if (i + 2 == last && Math.abs(bB) < Math.max(14, aB * 0.12)) {     // o termina en ella
                    at = aB; side = Math.signum(bA);
                } else continue;
                if (at < 6 || at > reach) continue;
                double[] o = best.get(f);
                if (o == null || at < o[0]) {
                    double cxm = ux * at, cym = uy * at;
                    best.put(f, new double[]{at, side == 0 ? 1 : side, la + cym / ky, lo + cxm / kx});
                    shown.put(f, w.name);
                }
            }
        }
        ArrayList<String> keys = new ArrayList<String>(best.keySet());
        final HashMap<String, double[]> fb = best;
        Collections.sort(keys, new Comparator<String>() {
            public int compare(String a, String b) { return Double.compare(fb.get(a)[0], fb.get(b)[0]); }
        });
        int n = Math.min(4, keys.size());
        Label[] out = new Label[n];
        for (int i = 0; i < n; i++) {
            double[] o = best.get(keys.get(i));
            double[] sd = off(o[2], o[3], br + 90 * o[1], 25);
            Label l = new Label();
            l.text = abbrev(shown.get(keys.get(i)));
            l.la = o[2]; l.lo = o[3]; l.sla = sd[0]; l.slo = sd[1]; l.along = o[0];
            out[i] = l;
        }
        return out;
    }

    private static final String[][] ABBR = {
        {"Avenida Calle ", "Av. Cl. "}, {"Avenida Carrera ", "Av. Cra. "},
        {"Calle ", "Cl. "}, {"Carrera ", "Cra. "}, {"Avenida ", "Av. "}, {"Diagonal ", "Dg. "},
        {"Transversal ", "Tv. "}, {"Circular ", "Cq. "}, {"Autopista ", "Autop. "},
    };

    /** «Calle 11» → «Cl. 11», «Carrera 19D» → «Cra. 19D»… para que el globito quepa (solo al principio del nombre). */
    static String abbrev(String n) {
        if (n == null) return "";
        n = n.trim();
        for (String[] a : ABBR) {
            if (n.regionMatches(true, 0, a[0], 0, a[0].length()) && n.length() > a[0].length()) return a[1] + n.substring(a[0].length());
        }
        return n;
    }

    static String fold(String s) {
        if (s == null) return "";
        String norm = Normalizer.normalize(s, Normalizer.Form.NFD);
        StringBuilder sb = new StringBuilder(norm.length());
        for (int i = 0; i < norm.length(); i++) {
            char ch = norm.charAt(i);
            if (Character.getType(ch) != Character.NON_SPACING_MARK && ch != '.') sb.append(Character.toLowerCase(ch));
        }
        return sb.toString().trim().toLowerCase(Locale.ROOT);
    }

    private static double[] off(double la, double lo, double brgDeg, double m) {
        double r = Math.toRadians(brgDeg);
        double dla = m * Math.cos(r) / 111320.0, dlo = m * Math.sin(r) / (111320.0 * Math.cos(Math.toRadians(la)));
        return new double[]{la + dla, lo + dlo};
    }
}
