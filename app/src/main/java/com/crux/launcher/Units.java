package com.crux.launcher;

import android.content.Context;
import android.content.SharedPreferences;

/**
 * 2.52 (#115, shadowline-dot): OBD-II display units. Internally everything is stored and evaluated in
 * metric (°C, km/h, kPa, L/100 km...) as reported by the ECU; only converted when displayed.
 *
 * Pref "obd_units": "auto" (follows Crux speed_unit & temp_unit), "metric",
 * "us" (°F, mph, psi, US mpg & gal), or "uk" (°C, mph, psi, imperial mpg & gal).
 */
final class Units {
    private Units() { }

    static final double MI = 1.609344, GAL_US = 3.785411784, GAL_UK = 4.54609, PSI = 6.894757;

    private static volatile boolean loaded;
    /** Active unit flags. cons: 0 = L/100 km, 1 = US mpg, 2 = Imperial mpg. */
    static volatile boolean tempF, miles, psi;
    static volatile int cons;
    static volatile String mode = "auto";

    /** Loads unit preference (on Settings change, OBD start, and dashboard build). */
    static void load(Context c) {
        if (c == null) return;
        load(c.getSharedPreferences("launcher", Context.MODE_PRIVATE));
    }

    static void load(SharedPreferences p) {
        String m = p.getString("obd_units", "auto");
        int[] f = flags(p, m);
        mode = m;
        tempF = f[0] == 1; miles = f[1] == 1; psi = f[2] == 1; cons = f[3];
        loaded = true;
    }

    /** Returns {°F, miles, psi, cons} for the given mode without mutating active state. */
    private static int[] flags(SharedPreferences p, String m) {
        if ("metric".equals(m)) return new int[]{0, 0, 0, 0};
        if ("us".equals(m)) return new int[]{1, 1, 1, 1};
        if ("uk".equals(m)) return new int[]{0, 1, 1, 2};
        String u = p.getString("speed_unit", "auto");
        String country = java.util.Locale.getDefault().getCountry();
        boolean mph = "mph".equals(u) || (!"kmh".equals(u)
            && ("US".equals(country) || "GB".equals(country) || "LR".equals(country) || "MM".equals(country)));
        return new int[]{"F".equals(p.getString("temp_unit", "C")) ? 1 : 0, mph ? 1 : 0, mph ? 1 : 0, mph ? ("GB".equals(country) ? 2 : 1) : 0};
    }

    /** Summary like "°F · mph · psi · mpg (US)" for Settings picker. */
    static String summaryFor(SharedPreferences p, String m) { return summary(flags(p, m)); }

    private static void ensure() {
        if (loaded) return;
        Context c = Obd.ctx();
        if (c != null) load(c);
    }

    /** True if the base metric unit converts under the active mode. */
    static boolean converts(String unit) {
        ensure();
        if ("°C".equals(unit)) return tempF;
        if ("km/h".equals(unit) || "km".equals(unit)) return miles;
        if ("kPa".equals(unit)) return psi;
        if ("L/100 km".equals(unit) || "L/h".equals(unit)) return cons != 0;
        return false;
    }

    /** Display unit label for a sensor whose canonical unit is {@code unit}. */
    static String unit(String unit) {
        if (!converts(unit)) return unit;
        if ("°C".equals(unit)) return "°F";
        if ("km/h".equals(unit)) return "mph";
        if ("km".equals(unit)) return "mi";
        if ("kPa".equals(unit)) return "psi";
        if ("L/100 km".equals(unit)) return "mpg";
        if ("L/h".equals(unit)) return "gal/h";
        return unit;
    }

    /** Converts canonical metric value v into display unit (mpg capped at 99.9). */
    static float to(String unit, float v) {
        if (Float.isNaN(v) || !converts(unit)) return v;
        if ("°C".equals(unit)) return v * 9f / 5f + 32f;
        if ("km/h".equals(unit) || "km".equals(unit)) return (float) (v / MI);
        if ("kPa".equals(unit)) return (float) (v / PSI);
        double gal = cons == 2 ? GAL_UK : GAL_US;
        if ("L/100 km".equals(unit)) {
            if (v <= 0.01f) return 99.9f;
            return (float) Math.min(99.9, 100.0 / v * gal / MI);
        }
        if ("L/h".equals(unit)) return (float) (v / gal);
        return v;
    }

    /** Converts user-entered value v in display unit back to canonical metric. */
    static float from(String unit, float v) {
        if (Float.isNaN(v) || !converts(unit)) return v;
        if ("°C".equals(unit)) return (v - 32f) * 5f / 9f;
        if ("km/h".equals(unit) || "km".equals(unit)) return (float) (v * MI);
        if ("kPa".equals(unit)) return (float) (v * PSI);
        double gal = cons == 2 ? GAL_UK : GAL_US;
        if ("L/100 km".equals(unit)) return v <= 0.01f ? 0 : (float) (100.0 * gal / MI / v);
        if ("L/h".equals(unit)) return (float) (v * gal);
        return v;
    }

    /** Converts a delta (e.g. "4 °C/min") without the +32 °F offset. */
    static float delta(String unit, float v) {
        if ("°C".equals(unit) && converts(unit)) return v * 9f / 5f;
        return to(unit, v);
    }

    /** psi and mpg/gal use 1 decimal; °F, mph, mi use integers. */
    static boolean oneDecimal(String unit) {
        if (!converts(unit)) return false;
        return "kPa".equals(unit) || "L/100 km".equals(unit) || "L/h".equals(unit);
    }

    /** Converts pre-formatted strings like "88 °C", "45 kPa", "1200 km", or "2.5 L/h". */
    static String text(String s) {
        if (s == null) return null;
        ensure();
        String[] units = {" °C", " km/h", " kPa", " km", " L/h"};
        for (String u : units) {
            if (!s.endsWith(u)) continue;
            String unit = u.substring(1);
            if (!converts(unit)) return s;
            String num = s.substring(0, s.length() - u.length()).trim();
            try {
                float v = Float.parseFloat(num.replace(',', '.'));
                float d = to(unit, v);
                String out = oneDecimal(unit) ? String.format(I18n.num, "%.1f", d) : I18n.integer(Math.round(d));
                return out + " " + unit(unit);
            } catch (Throwable e) { return s; }
        }
        return s;
    }

    /** Active unit summary string for Settings. */
    static String summary() {
        ensure();
        return summary(new int[]{tempF ? 1 : 0, miles ? 1 : 0, psi ? 1 : 0, cons});
    }

    private static String summary(int[] f) {
        return (f[0] == 1 ? "°F" : "°C") + " · " + (f[1] == 1 ? "mph" : "km/h") + " · " + (f[2] == 1 ? "psi" : "kPa") + " · "
            + (f[3] == 0 ? "L/100 km" : f[3] == 1 ? "mpg (US)" : "mpg (UK)");
    }
}
