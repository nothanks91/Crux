package com.crux.launcher;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffColorFilter;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.os.SystemClock;
import android.view.MotionEvent;
import android.view.View;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;

/**
 * 2.52 (#105, afwsfsfeng): live engine data in the top bar across themes.
 * Shows up to {@link #MAX} chosen sensors with icons, auto-scales to 1 or 2 rows,
 * and paginates automatically when space is tight so numbers never truncate.
 */
public class ObdBar extends View implements Obd.Listener {

    static final int MAX = 4;
    static final String DEFAULT = "volt,coolant,cons,avg";
    static final String[] KEYS = {"volt", "coolant", "cons", "avg", "boost", "atft", "rpm", "speed", "fuel", "oilt", "intake", "ambient", "load"};

    static String label(String key) {
        if ("volt".equals(key)) return "Battery";
        if ("coolant".equals(key)) return "Coolant";
        if ("cons".equals(key)) return "Instant fuel";
        if ("avg".equals(key)) return "Trip avg";
        if ("boost".equals(key)) return "Boost / Vac";
        if ("atft".equals(key)) return "Trans. oil";
        if ("rpm".equals(key)) return "RPM";
        if ("speed".equals(key)) return "Speed";
        if ("fuel".equals(key)) return "Fuel level";
        if ("oilt".equals(key)) return "Engine oil";
        if ("intake".equals(key)) return "Intake air";
        if ("ambient".equals(key)) return "Outside temp";
        if ("load".equals(key)) return "Engine load";
        Obd.Sensor o = Own.cached(key);
        return o != null ? o.label : key;
    }

    static String icon(String key) {
        if ("volt".equals(key)) return "battery_charging_full";
        if ("coolant".equals(key)) return "thermostat";
        if ("cons".equals(key) || "avg".equals(key)) return "local_gas_station";
        if ("boost".equals(key) || "rpm".equals(key)) return "speed";
        if ("atft".equals(key) || "fuel".equals(key)) return "oil_barrel";
        if ("speed".equals(key)) return "directions_car";
        if ("oilt".equals(key)) return "water_drop";
        if ("intake".equals(key)) return "air";
        if ("ambient".equals(key)) return "wb_sunny";
        if ("load".equals(key)) return "tune";
        Obd.Sensor o = Own.cached(key);
        if (o != null) return "°C".equals(o.unit) || "°F".equals(o.unit) ? "thermostat" : "V".equals(o.unit) ? "battery_charging_full"
            : "L".equals(o.unit) || "gal".equals(o.unit) ? "local_gas_station" : "tune";
        return "speed";
    }

    static Obd.Sensor sensor(String key) {
        if ("volt".equals(key)) return Obd.VOLT;
        if ("coolant".equals(key)) return Obd.COOLANT;
        if ("cons".equals(key)) return Obd.CONSUMPTION;
        if ("avg".equals(key)) return Obd.AVG;
        if ("boost".equals(key)) return Obd.BOOST;
        if ("atft".equals(key)) return Obd.ATFT;
        if ("rpm".equals(key)) return Obd.RPM;
        if ("speed".equals(key)) return Obd.SPEED;
        if ("fuel".equals(key)) return Obd.FUEL;
        if ("oilt".equals(key)) return Obd.OILT;
        if ("intake".equals(key)) return Obd.INTAKE;
        if ("ambient".equals(key)) return Obd.AMBIENT;
        if ("load".equals(key)) return Obd.LOAD;
        return Own.cached(key);
    }

    /** Chosen sensor keys (deduplicated, valid, capped at {@link #MAX}). */
    static List<String> chosen(SharedPreferences p) {
        List<String> out = new ArrayList<String>();
        Own.on(p);
        String v = p.getString("obd_bar_items", DEFAULT);
        for (String k : v.split(",")) {
            k = k.trim();
            if (k.length() == 0 || out.contains(k) || sensor(k) == null) continue;
            out.add(k);
            if (out.size() >= MAX) break;
        }
        return out;
    }

    /** Reserve width of the widest typical reading so chips don't jitter as numbers change. */
    private static String template(String key) {
        if ("boost".equals(key)) return "-88.8";
        if ("volt".equals(key) || "cons".equals(key) || "avg".equals(key)) return "88,8";
        if ("rpm".equals(key)) return "8888";
        if ("ambient".equals(key)) return "-88";
        Obd.Sensor o = Own.cached(key);
        if (o != null) {
            String a = o.fmt(o.min).replaceAll("[0-9]", "8"), b = o.fmt(o.max).replaceAll("[0-9]", "8");
            return a.length() > b.length() ? a : b;
        }
        return "888";
    }

    private final float k;
    private final List<String> keys = new ArrayList<String>();
    private int text, muted;
    private boolean twoRows;
    private final Paint val = new Paint(Paint.ANTI_ALIAS_FLAG), unit = new Paint(Paint.ANTI_ALIAS_FLAG),
        ic = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG), line = new Paint(Paint.ANTI_ALIAS_FLAG),
        bgP = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF rf = new RectF();
    private final Rect src = new Rect();
    private int bg;
    private static final HashMap<String, Bitmap> ICONS = new HashMap<String, Bitmap>();
    private String sig = "";
    private Runnable tap, hold;

    private int rows = 1, perPage = 0, page = 0;
    private float scale = 1f;
    private float[] chipW;
    private long pageAt;
    private int laidW = -1, laidH = -1;
    private String laidKeys = "";

    public ObdBar(Context c, float k) {
        super(c);
        this.k = k;
        val.setTypeface(Typeface.DEFAULT_BOLD);
        unit.setTypeface(Typeface.DEFAULT);
        line.setStrokeWidth(Math.max(1, k));
        setColors(Main.TEXT, Main.MUTED);
        setClickable(true);
        reload();
    }

    ObdBar setColors(int text, int muted) {
        this.text = text;
        this.muted = muted;
        line.setColor((muted & 0x00FFFFFF) | 0x40000000);
        invalidate();
        return this;
    }

    ObdBar setPill(int color) { bg = color; invalidate(); return this; }
    ObdBar setTwoRows(boolean v) { twoRows = v; laidW = -1; invalidate(); return this; }
    ObdBar setActions(Runnable tap, Runnable hold) { this.tap = tap; this.hold = hold; return this; }

    void reload() {
        keys.clear();
        keys.addAll(chosen(getContext().getSharedPreferences("launcher", Context.MODE_PRIVATE)));
        laidW = -1;
        page = 0;
        invalidate();
    }

    int count() { return keys.size(); }
    /** How many chips fit on screen at once (extras cycle). */
    int shownCount() { return perPage; }

    @Override protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        Obd.addListener(this);
        removeCallbacks(tick);
        postDelayed(tick, 1000);
    }

    @Override protected void onDetachedFromWindow() {
        Obd.removeListener(this);
        removeCallbacks(tick);
        super.onDetachedFromWindow();
    }

    private final Runnable tick = new Runnable() { public void run() {
        if (getVisibility() == VISIBLE && getWidth() > 0) {
            if (perPage > 0 && perPage < keys.size() && SystemClock.elapsedRealtime() - pageAt > 4000) {
                pageAt = SystemClock.elapsedRealtime();
                page = (page + 1) % pages();
                invalidate();
            } else onObd();
        }
        postDelayed(this, 1000);
    }};

    private int pages() { return perPage <= 0 ? 1 : (keys.size() + perPage - 1) / perPage; }

    @Override public void onObd() {
        StringBuilder b = new StringBuilder();
        for (String key : keys) b.append(value(key)).append(unitOf(key)).append(level(key)).append('|');
        String s2 = b.toString();
        if (!s2.equals(sig)) { sig = s2; invalidate(); }
    }

    private static boolean live() { return Obd.running() && Obd.status == Obd.LIVE; }

    private static boolean fresh(Obd.Sensor s) {
        return s.has() && s.at > 0 && SystemClock.elapsedRealtime() - s.at < (s.own ? 30000 : 10000);
    }

    /** Instant consumption: L/100 km / km/L / mpg while moving; L/h (or gal/h) while stationary. */
    private static Obd.Sensor consNow() {
        boolean moving = fresh(Obd.SPEED) && Obd.SPEED.value > 3;
        if (moving && fresh(Obd.CONSUMPTION)) return Obd.CONSUMPTION;
        if (fresh(Obd.FUEL_H)) return Obd.FUEL_H;
        return Obd.CONSUMPTION;
    }

    private static Obd.Sensor shown(String key) { return "cons".equals(key) ? consNow() : sensor(key); }

    static String value(String key) {
        Obd.Sensor s = shown(key);
        if (s == null || !live()) return "—";
        if (s == Obd.AVG ? !s.has() : !fresh(s)) return "—";
        return s.text();
    }

    static String unitOf(String key) {
        Obd.Sensor s = shown(key);
        if (s == null) return "";
        String u = s.dunit();
        return "L/100 km".equals(u) ? "L/100km" : u;
    }

    private static int level(String key) {
        Obd.Sensor s = shown(key);
        return s == null || !live() ? Obd.OK : s.level;
    }

    String summary() {
        StringBuilder b = new StringBuilder();
        for (String key : keys) {
            if (b.length() > 0) b.append(" · ");
            b.append(value(key)).append(' ').append(unitOf(key));
        }
        return b.toString();
    }

    private float vSize(float sc) { return (rows == 2 ? 14 : 16) * k * sc; }

    private Bitmap bmp(String name) {
        Bitmap b = ICONS.get(name);
        if (b == null && !ICONS.containsKey(name)) {
            try {
                java.io.InputStream in = getContext().getAssets().open("ic/" + name + ".png");
                b = BitmapFactory.decodeStream(in);
                in.close();
            } catch (Throwable ignored) { }
            ICONS.put(name, b);
        }
        return b;
    }

    private float chipWidth(String key, float sc) {
        float vs = vSize(sc);
        val.setTextSize(vs);
        unit.setTextSize(vs * 0.72f);
        float vw = Math.max(val.measureText(template(key)), val.measureText(value(key)));
        if ("avg".equals(key)) vw += val.measureText("Ø") * 0.8f + vs * 0.15f;
        String u = unitOf(key);
        float uw = unit.measureText(u);
        if ("cons".equals(key)) {
            uw = Math.max(uw, unit.measureText(Obd.FUEL_H.dunit()));
            uw = Math.max(uw, unit.measureText(Obd.CONSUMPTION.dunit().replace("L/100 km", "L/100km")));
        }
        return vs * 1.05f + vs * 0.3f + vw + (uw > 0 ? vs * 0.22f + uw : 0);
    }

    private float gap(float sc) { return 22 * k * sc; }

    private float padX() { return bg != 0 ? 12 * k : 2 * k; }

    private float total(List<String> ks, float sc, int nRows) {
        int n = ks.size();
        if (n == 0) return 0;
        chipW = new float[n];
        for (int i = 0; i < n; i++) chipW[i] = chipWidth(ks.get(i), sc);
        if (nRows == 1) {
            float t = 0;
            for (float w : chipW) t += w;
            return t + gap(sc) * (n - 1) + 2 * padX();
        }
        int cols = (n + 1) / 2;
        float t = 0;
        for (int c = 0; c < cols; c++) {
            float w = chipW[c];
            if (c + cols < n) w = Math.max(w, chipW[c + cols]);
            t += w;
        }
        return t + gap(sc) * (cols - 1) + 2 * padX();
    }

    private void layoutChips() {
        int W = getWidth(), H = getHeight();
        String kk = keys.toString() + Units.summary() + Obd.econUnit;
        if (W == laidW && H == laidH && kk.equals(laidKeys)) return;
        laidW = W; laidH = H; laidKeys = kk;
        perPage = keys.size();
        page = 0;
        float[] scales = {1.4f, 1.3f, 1.2f, 1.1f, 1f, 0.92f, 0.85f, 0.78f};
        boolean canTwo = twoRows && H >= 44 * k && keys.size() > 1;
        for (int nr = 1; nr <= (canTwo ? 2 : 1); nr++) {
            rows = nr;
            for (float sc : scales) {
                if (vSize(sc) * (nr == 2 ? 2.5f : 1.25f) > H) continue;
                if (total(keys, sc, nr) <= W) { scale = sc; return; }
            }
        }
        rows = canTwo ? 2 : 1;
        scale = scales[scales.length - 1];
        while (rows == 2 && vSize(scale) * 2.5f > H && scale > 0.6f) scale -= 0.04f;
        for (int n = keys.size() - 1; n >= 1; n--) {
            float worst = 0;
            for (int start = 0; start < keys.size(); start += n) {
                List<String> sub = keys.subList(start, Math.min(keys.size(), start + n));
                worst = Math.max(worst, total(sub, scale, rows == 2 && sub.size() > 1 ? 2 : 1));
            }
            if (worst <= W) { perPage = n; pageAt = SystemClock.elapsedRealtime(); return; }
        }
        perPage = 1;
        pageAt = SystemClock.elapsedRealtime();
    }

    @Override protected void onDraw(Canvas c) {
        if (keys.isEmpty() || getWidth() <= 0) return;
        layoutChips();
        List<String> ks = keys;
        if (perPage < keys.size()) {
            int from = Math.min(keys.size() - 1, page * perPage);
            ks = keys.subList(from, Math.min(keys.size(), from + perPage));
        }
        int nRows = rows == 2 && ks.size() > 1 ? 2 : 1;
        float tw = total(ks, scale, nRows);
        float W = getWidth(), H = getHeight();
        float x0 = (W - tw) / 2f;
        if (bg != 0) {
            bgP.setColor(bg);
            float ph = nRows == 2 ? H : Math.min(H, vSize(scale) * 2.1f);
            rf.set(x0, (H - ph) / 2f, x0 + tw, (H + ph) / 2f);
            c.drawRoundRect(rf, ph / 2f, ph / 2f, bgP);
        }
        float vs = vSize(scale);
        int n = ks.size();
        if (nRows == 1) {
            float x = x0 + padX();
            for (int i = 0; i < n; i++) {
                if (i > 0) {
                    float lx = x - gap(scale) / 2f;
                    c.drawLine(lx, H / 2f - vs * 0.55f, lx, H / 2f + vs * 0.55f, line);
                }
                drawChip(c, ks.get(i), x, H / 2f, vs, chipW[i]);
                x += chipW[i] + gap(scale);
            }
        } else {
            int cols = (n + 1) / 2;
            float x = x0 + padX();
            for (int col = 0; col < cols; col++) {
                float w = chipW[col];
                if (col + cols < n) w = Math.max(w, chipW[col + cols]);
                if (col > 0) {
                    float lx = x - gap(scale) / 2f;
                    c.drawLine(lx, H * 0.18f, lx, H * 0.82f, line);
                }
                drawChip(c, ks.get(col), x, H * 0.27f, vs, w);
                if (col + cols < n) drawChip(c, ks.get(col + cols), x, H * 0.73f, vs, w);
                x += w + gap(scale);
            }
        }
    }

    private void drawChip(Canvas c, String key, float x, float cy, float vs, float w) {
        float is = vs * 1.05f;
        Bitmap b = bmp(icon(key));
        if (b != null) {
            src.set(0, 0, b.getWidth(), b.getHeight());
            rf.set(x, cy - is / 2f, x + is, cy + is / 2f);
            ic.setColorFilter(new PorterDuffColorFilter(muted, PorterDuff.Mode.SRC_IN));
            c.drawBitmap(b, src, rf, ic);
        }
        float tx = x + is + vs * 0.3f;
        int lv = level(key);
        val.setTextSize(vs);
        unit.setTextSize(vs * 0.72f);
        Paint.FontMetrics fm = val.getFontMetrics();
        float base = cy - (fm.ascent + fm.descent) / 2f;
        String v = value(key);
        if ("avg".equals(key)) {
            val.setColor(muted);
            c.drawText("Ø", tx, base, val);
            tx += val.measureText("Ø") * 0.8f + vs * 0.15f;
        }
        val.setColor("—".equals(v) ? muted : lv == Obd.CRIT ? ObdDialogs.DANGER : lv == Obd.WARN ? ObdDialogs.AMBER : text);
        c.drawText(v, tx, base, val);
        tx += val.measureText(v) + vs * 0.22f;
        String u = unitOf(key);
        if (u.length() > 0) {
            unit.setColor(muted);
            c.drawText(u, tx, base, unit);
        }
    }

    private float downX, downY;
    private boolean held;

    @Override public boolean onTouchEvent(MotionEvent e) {
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                downX = e.getX(); downY = e.getY(); held = false;
                removeCallbacks(holdR);
                postDelayed(holdR, 600);
                return true;
            case MotionEvent.ACTION_MOVE:
                if (Math.abs(e.getX() - downX) > 12 * k || Math.abs(e.getY() - downY) > 12 * k) removeCallbacks(holdR);
                return true;
            case MotionEvent.ACTION_UP:
                removeCallbacks(holdR);
                if (!held && tap != null) tap.run();
                return true;
            case MotionEvent.ACTION_CANCEL:
                removeCallbacks(holdR);
                return true;
        }
        return super.onTouchEvent(e);
    }

    private final Runnable holdR = new Runnable() { public void run() { held = true; if (hold != null) hold.run(); } };

    @Override public CharSequence getContentDescription() { return summary(); }
}
