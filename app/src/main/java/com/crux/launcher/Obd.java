package com.crux.launcher;

import android.content.Context;
import android.content.SharedPreferences;
import android.media.AudioManager;
import android.media.ToneGenerator;
import android.os.Handler;
import android.os.Looper;
import android.speech.tts.TextToSpeech;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;

/**
 * Monitor OBD-II en vivo: lee los sensores del auto a través de {@link Elm}, decide cuándo algo está fuera de lo
 * normal y avisa con un tono y por voz, en el idioma de StradaOS. Corre en su propio hilo dentro de
 * {@link ObdService}, así que sigue avisando aunque esté abierta otra app (Waze, música…).
 *
 * Una alerta solo salta si el valor se mantiene fuera de rango un rato (hold), para no gritar por un pico de un
 * segundo. Los umbrales sirven para la mayoría de los motores bencineros; los que dependen del motor caliente
 * o en marcha (mezcla, voltaje de carga) solo se miran en esas condiciones.
 */
public class Obd {

    public interface Listener { void onObd(); }

    static final int OFF = 0, CONNECTING = 1, LIVE = 2, WAITING = 3, ERROR = 4;
    static final int OK = 0, WARN = 1, CRIT = 2;

    /** Un dato del auto: cómo se pide, cómo se lee y cuándo avisar. */
    static class Sensor {
        final String key, label, unit;
        final int pid;            // PID del modo 01; -1 = voltaje leído por el propio escáner (ATRV)
        final boolean fast;       // se lee en cada vuelta (si no, cada 4)
        final float min, max;     // escala de la barra y el gráfico
        float hi1 = Float.NaN, hi2 = Float.NaN, lo1 = Float.NaN, lo2 = Float.NaN, abs1 = Float.NaN, abs2 = Float.NaN;
        int holdS = 3;
        /** El usuario puede apagar la alerta de este dato o cambiar sus umbrales (Ajustes → Alertas a vigilar). */
        boolean enabled = true;
        /** Muestra un decimal aunque la unidad no sea «V» (avance, lambda, correcciones de mezcla). */
        boolean oneDecimal;
        /** Custom user-defined sensor ({@link Own}): name is not translated and alerts are user-configured. */
        boolean own;
        String name() { return own ? label : I18n.t(label); }
        float[] def;
        float value = Float.NaN;
        int level = OK;
        long badSince;
        /** Cuántas lecturas van: la pantalla redibuja la tarjeta solo cuando cambia. */
        volatile long pushes;
        /** Hora (SystemClock.elapsedRealtime) de la última lectura: para no mostrar un dato viejo si el escáner se calla. */
        volatile long at;
        /**
         * Historial largo con la hora de cada lectura, para los gráficos grandes: guarda como mucho una cada 0,6 s
         * (~30 min) aunque el escáner lea más rápido.
         */
        static final int LONG = 3000;
        private final float[] lv = new float[LONG];
        private final long[] lt = new long[LONG];
        private int lHead, lN;
        private long lLast;
        /** Historial corto con todas las lecturas (~4 min con la lectura agrupada), para los gráficos de 15 s y 1 min. */
        static final int SHORT = 1200;
        private final float[] sv = new float[SHORT];
        private final long[] st = new long[SHORT];
        private int sHead, sN;

        Sensor(String key, String label, String unit, int pid, boolean fast, float min, float max) {
            this.key = key; this.label = label; this.unit = unit; this.pid = pid; this.fast = fast; this.min = min; this.max = max;
        }
        Sensor high(float warn, float crit) { hi1 = warn; hi2 = crit; return this; }
        Sensor low(float warn, float crit) { lo1 = warn; lo2 = crit; return this; }
        Sensor abs(float warn, float crit) { abs1 = warn; abs2 = crit; return this; }
        Sensor hold(int s) { holdS = s; return this; }
        Sensor dec() { oneDecimal = true; return this; }

        boolean has() { return !Float.isNaN(value); }

        /** true si este dato puede dar alertas. */
        boolean alerts() { return !Float.isNaN(hi1) || !Float.isNaN(lo1) || !Float.isNaN(abs1) || own && (!Float.isNaN(hi2) || !Float.isNaN(lo2)); }

        /** Umbrales guardados por el usuario (o los de fábrica). */
        void load(SharedPreferences p) {
            if (def == null) def = new float[]{hi1, hi2, lo1, lo2, abs1, abs2};
            enabled = p.getBoolean("obd_alert_" + key, true);
            hi1 = p.getFloat("obd_thr_" + key + "_hi1", def[0]); hi2 = p.getFloat("obd_thr_" + key + "_hi2", def[1]);
            lo1 = p.getFloat("obd_thr_" + key + "_lo1", def[2]); lo2 = p.getFloat("obd_thr_" + key + "_lo2", def[3]);
            abs1 = p.getFloat("obd_thr_" + key + "_abs1", def[4]); abs2 = p.getFloat("obd_thr_" + key + "_abs2", def[5]);
        }

        void push(float v) {
            value = v;
            at = android.os.SystemClock.elapsedRealtime();
            pushes++;
            long now = System.currentTimeMillis();
            synchronized (this) {
                sv[sHead] = v;
                st[sHead] = now;
                sHead = (sHead + 1) % SHORT;
                if (sN < SHORT) sN++;
                if (now - lLast < 600) return;
                lLast = now;
                lv[lHead] = v;
                lt[lHead] = now;
                lHead = (lHead + 1) % LONG;
                if (lN < LONG) lN++;
            }
        }

        /**
         * Copia las lecturas desde «since» (de la más antigua a la más nueva). Devuelve cuántas copió. Si el historial
         * corto alcanza a cubrir todo el período usa ese (todas las lecturas); si no, el largo.
         */
        synchronized int since(long since, float[] vo, long[] to) {
            // el corto sirve si todavía no se llenó (tiene todo desde la conexión) o si su lectura más vieja ya alcanza
            boolean shortOk = sN > 0 && (sN < SHORT || st[sHead] <= since);
            float[] v = shortOk ? sv : lv;
            long[] t = shortOk ? st : lt;
            int size = shortOk ? SHORT : LONG, head = shortOk ? sHead : lHead, count = shortOk ? sN : lN;
            int n = 0;
            for (int i = 0; i < count; i++) {
                int at = (head - count + i + size) % size;
                if (t[at] < since) continue;
                vo[n] = v[at];
                to[n] = t[at];
                n++;
            }
            return n;
        }

        /** Valor de hace unos «ms» (la primera lectura del historial largo desde ese momento); NaN si no hay. */
        synchronized float ago(long ms, long[] when) {
            long from = System.currentTimeMillis() - ms;
            for (int i = 0; i < lN; i++) {
                int at = (lHead - lN + i + LONG) % LONG;
                if (lt[at] < from) continue;
                when[0] = lt[at];
                return lv[at];
            }
            return Float.NaN;
        }

        synchronized void clearHistory() { lN = 0; lHead = 0; lLast = 0; sN = 0; sHead = 0; }

        /** Nivel del valor actual según los umbrales, sin esperar el hold. */
        int rawLevel() {
            float v = value;
            if (Float.isNaN(v)) return OK;
            if (!Float.isNaN(abs2) && Math.abs(v) >= abs2) return CRIT;
            if (!Float.isNaN(hi2) && v >= hi2) return CRIT;
            if (!Float.isNaN(lo2) && v <= lo2) return CRIT;
            if (!Float.isNaN(abs1) && Math.abs(v) >= abs1) return WARN;
            if (!Float.isNaN(hi1) && v >= hi1) return WARN;
            if (!Float.isNaN(lo1) && v <= lo1) return WARN;
            return OK;
        }

        boolean calc() { return pid <= -2; }

        String dunit() {
            if (this == CONSUMPTION || this == AVG) {
                if (econUnit == 1) return "km/L";
                if (econUnit == 2 && Units.cons == 0) return "MPG";
            }
            return Units.unit(unit);
        }

        float disp(float v) {
            if (Float.isNaN(v)) return v;
            if (this == CONSUMPTION || this == AVG) {
                if (econUnit == 1) return v <= 0.05f ? 99.9f : (float) Math.min(99.9, 100.0 / v);
                if (econUnit == 2 && Units.cons == 0) return v <= 0.05f ? 99.9f : (float) Math.min(99.9, 235.215 / v);
            }
            return Units.to(unit, v);
        }

        boolean decimals() {
            return oneDecimal || "V".equals(unit) || pid == -2 || pid == -3 || pid == -4 || pid == -8 || pid == -9 || Units.oneDecimal(unit);
        }

        String unitLabel() { return dunit(); }

        String text() { return has() ? fmt(value) : "—"; }

        String fmt(float v) {
            float d = disp(v);
            if (decimals()) return String.format(I18n.num, "%.1f", d);
            if (!Float.isNaN(abs1)) return String.format(I18n.num, "%+.0f", d);
            return I18n.integer(Math.round(d));
        }

        String full() { return has() ? text() + (dunit().length() > 0 ? " " + dunit() : "") : "—"; }
    }

    static final Sensor COOLANT = new Sensor("coolant", "Coolant", "°C", 0x05, true, 0, 130).high(100, 106).hold(3);
    static final Sensor VOLT = new Sensor("volt", "Battery", "V", -1, true, 10, 16).low(12.6f, 11.8f).high(15.2f, 15.8f).hold(15);
    static final Sensor RPM = new Sensor("rpm", "RPM", "rpm", 0x0C, true, 0, 7000).high(5200, 6000).hold(2);
    static final Sensor SPEED = new Sensor("speed", "Speed", "km/h", 0x0D, true, 0, 200);
    static final Sensor LOAD = new Sensor("load", "Engine load", "%", 0x04, true, 0, 100).high(92, 101).hold(20);
    static final Sensor THROTTLE = new Sensor("throttle", "Throttle", "%", 0x11, true, 0, 100);
    static final Sensor INTAKE = new Sensor("intake", "Intake air", "°C", 0x0F, false, -20, 90).high(60, 75).hold(20);
    static final Sensor FUEL = new Sensor("fuel", "Fuel", "%", 0x2F, false, 0, 100).low(15, 8).hold(30);
    static final Sensor STFT = new Sensor("stft", "Short fuel trim", "%", 0x06, false, -30, 30).abs(15, 25).hold(30);
    static final Sensor LTFT = new Sensor("ltft", "Long fuel trim", "%", 0x07, false, -30, 30).abs(10, 20).hold(60);
    static final Sensor MAF = new Sensor("maf", "Air flow", "g/s", 0x10, false, 0, 150);
    /** Presión absoluta del múltiple: la usan los motores sin MAF, como muchos Kia/Hyundai 2.4. */
    static final Sensor MAP = new Sensor("map", "Manifold pressure", "kPa", 0x0B, true, 0, 255);
    /** Consumo que entrega el propio auto (PID 5E), si lo tiene. */
    static final Sensor FUEL_RATE = new Sensor("fuel_rate", "Engine fuel rate", "L/h", 0x5E, false, 0, 40);
    static final Sensor OILT = new Sensor("oilt", "Engine oil", "°C", 0x5C, false, 0, 150).high(125, 135).hold(10);
    static final Sensor AMBIENT = new Sensor("ambient", "Outside temperature", "°C", 0x46, false, -20, 50);
    // Los demás datos estándar que entrega el Sorento 2010 (y muchos otros autos). No son tan urgentes como los de
    // arriba, así que se leen cada 4 vueltas: sirven para «Todos los datos», el panel y los gráficos.
    static final Sensor TIMING = new Sensor("timing", "Ignition timing", "°", 0x0E, false, -20, 60).dec();
    static final Sensor O2_1 = new Sensor("o2_1", "O2 sensor bank 1", "V", 0x14, false, 0, 1.2f);
    static final Sensor O2_2 = new Sensor("o2_2", "O2 sensor bank 1 sensor 2", "V", 0x15, false, 0, 1.2f);
    static final Sensor RUN_TIME = new Sensor("run_time", "Run time", "s", 0x1F, false, 0, 86400);
    static final Sensor MIL_DIST = new Sensor("mil_dist", "Distance with check engine light", "km", 0x21, false, 0, 100000);
    static final Sensor EGR = new Sensor("egr", "Commanded EGR", "%", 0x2E, false, 0, 100);
    static final Sensor WARMUPS = new Sensor("warmups", "Warm-ups since codes cleared", "", 0x30, false, 0, 255);
    static final Sensor CLEAR_DIST = new Sensor("clear_dist", "Distance since codes cleared", "km", 0x31, false, 0, 100000);
    static final Sensor BARO = new Sensor("baro", "Barometric pressure", "kPa", 0x33, false, 0, 120);
    static final Sensor CAT1 = new Sensor("cat1", "Catalyst bank 1", "°C", 0x3C, false, -40, 1000);
    static final Sensor CAT2 = new Sensor("cat2", "Catalyst bank 1 sensor 2", "°C", 0x3E, false, -40, 1000);
    static final Sensor ABS_LOAD = new Sensor("abs_load", "Absolute load", "%", 0x43, false, 0, 100);
    static final Sensor LAMBDA = new Sensor("lambda", "Commanded equivalence ratio", "λ", 0x44, false, 0.5f, 1.5f).dec();
    static final Sensor THROTTLE_REL = new Sensor("throttle_rel", "Relative throttle", "%", 0x45, false, 0, 100);
    static final Sensor THROTTLE_B = new Sensor("throttle_b", "Throttle B", "%", 0x47, false, 0, 100);
    static final Sensor PEDAL_D = new Sensor("pedal_d", "Pedal D", "%", 0x49, false, 0, 100);
    static final Sensor PEDAL_E = new Sensor("pedal_e", "Pedal E", "%", 0x4A, false, 0, 100);
    static final Sensor THROTTLE_CMD = new Sensor("throttle_cmd", "Commanded throttle", "%", 0x4C, false, 0, 100);
    static final Sensor MIL_TIME = new Sensor("mil_time", "Time with check engine light", "min", 0x4D, false, 0, 100000);
    static final Sensor CLEAR_TIME = new Sensor("clear_time", "Time since codes cleared", "min", 0x4E, false, 0, 100000);
    static final Sensor O2_TRIM_1 = new Sensor("o2_trim_1", "O2 trim bank 1", "%", 0x55, false, -100, 100).dec();
    static final Sensor O2_TRIM_2 = new Sensor("o2_trim_2", "O2 trim bank 1 sensor 2", "%", 0x56, false, -100, 100).dec();
    /** Calculado con el MAF, el PID 5E o el MAP y la velocidad (bencina, mezcla 14,7:1): no lo entrega el auto. */
    static final Sensor CONSUMPTION = new Sensor("consumption", "Fuel economy", "L/100 km", -2, true, 0, 30);
    /** Persisted trip average fuel economy (2.52 #105), calculated from trip fuel and OBD distance. */
    static final Sensor AVG = new Sensor("avg_cons", "Trip avg", "L/100 km", -9, true, 0, 30);
    /** Calculado en litros por hora; también se usa para el combustible del viaje. */
    static final Sensor FUEL_H = new Sensor("fuel_h", "Fuel rate", "L/h", -3, true, 0, 40);
    /** Boost / Vacuum in psi calculated live from MAP - BARO (or 101.325 kPa fallback). */
    static final Sensor BOOST = new Sensor("boost", "Boost / Vac", "psi", -4, true, -15, 25).dec();
    /** Estimated engine horsepower calculated from MAF/MAP. */
    static final Sensor POWER = new Sensor("power", "Est. Power", "hp", -5, true, 0, 350);
    /** Estimated engine torque in Nm calculated from Power & RPM. */
    static final Sensor TORQUE = new Sensor("torque", "Est. Torque", "Nm", -6, true, 0, 450);
    /** Extended CAN Mode-22: Transmission Fluid Temperature (AT/CVT), auto-probed on CAN ECUs. */
    static final Sensor ATFT = new Sensor("atft", "Trans. oil", "°C", -7, false, 0, 140).high(115, 128).hold(15);
    /** Extended CAN Mode-22: Ignition Knock Retard (degrees), auto-probed on CAN ECUs. */
    static final Sensor KNOCK = new Sensor("knock", "Knock retard", "°", -8, false, 0, 15).dec();
    /**
     * Vehicle odometer (PID A6, #52). Few cars report it (mostly 2019+); if supported, Crux uses this
     * exact mileage for maintenance. Changes slowly: polled every ~15 s.
     */
    static final Sensor ODO = new Sensor("odo", "Odometer", "km", 0xA6, false, 0, 2000000);
    static final Sensor[] ALL = {COOLANT, VOLT, RPM, SPEED, BOOST, CONSUMPTION, AVG, LOAD, THROTTLE, POWER, TORQUE, INTAKE, FUEL, STFT, LTFT, MAF, MAP, FUEL_H, OILT, ATFT, KNOCK, AMBIENT, FUEL_RATE,
        TIMING, O2_1, O2_2, RUN_TIME, MIL_DIST, EGR, WARMUPS, CLEAR_DIST, BARO, CAT1, CAT2, ABS_LOAD, LAMBDA, THROTTLE_REL, THROTTLE_B, PEDAL_D, PEDAL_E,
        THROTTLE_CMD, MIL_TIME, CLEAR_TIME, O2_TRIM_1, O2_TRIM_2, ODO};

    static Sensor byKey(String key) {
        if (key == null) return null;
        for (Sensor s : ALL) if (s.key.equals(key)) return s;
        if (app != null) {
            Sensor o = Own.sensor(prefs(app), key);
            if (o != null) return o;
        }
        return Own.cached(key);
    }

    // ── Fuel economy unit (0 = L/100 km, 1 = km/L, 2 = MPG) ──
    static volatile int econUnit = 0;

    static void loadEconUnit(Context c) {
        if (c != null) econUnit = prefs(c).getInt("obd_econ_unit", 0);
    }

    static void setEconUnit(Context c, int u) {
        econUnit = Math.max(0, Math.min(2, u));
        if (c != null) prefs(c).edit().putInt("obd_econ_unit", econUnit).apply();
        CONSUMPTION.pushes++;
        AVG.pushes++;
        changed();
    }

    static String econLabel(int u) {
        if (u == 0 && Units.cons != 0) return "mpg";
        return u == 1 ? "km/L" : u == 2 ? "MPG" : "L/100 km";
    }

    static String formatEcon(float l100, int u) {
        if (Float.isNaN(l100) || l100 <= 0.05f) return "—";
        if (u == 0 && Units.cons != 0) return String.format(I18n.num, "%.1f", Units.to("L/100 km", l100));
        float val = u == 1 ? (100f / l100) : u == 2 ? (235.215f / l100) : l100;
        return String.format(I18n.num, "%.1f", Math.min(99.9f, val));
    }

    // ── Live OBD Trip Fuel & Economy (persisted across ignition cycles < 30 min) ──
    static final long TRIP_GAP_MS = 30 * 60000L;
    private static final Object TRIP = new Object();
    private static double tripL, tripKm;
    private static long tripFuelAt, tripLast, tripSaved;
    static volatile float tripDistKm;
    static volatile float tripFuelL;

    static float tripAvgL100() {
        if (AVG.has()) return AVG.value;
        synchronized (TRIP) {
            return tripKm >= 0.1 && tripL > 0 ? (float) Math.min(99.9, tripL / tripKm * 100.0) : Float.NaN;
        }
    }

    static void resetTrip() { tripReset(app); }

    private static void tripLoad() {
        if (app == null) return;
        synchronized (TRIP) {
            SharedPreferences p = prefs(app);
            long t = p.getLong("obd_trip_t", 0), now = System.currentTimeMillis();
            boolean keep = t > 0 && now - t >= 0 && now - t < TRIP_GAP_MS;
            tripL = keep ? p.getFloat("obd_trip_l", 0) : 0;
            tripKm = keep ? p.getFloat("obd_trip_km", 0) : 0;
            tripDistKm = (float) tripKm;
            tripFuelL = (float) tripL;
            tripLast = keep ? t : 0;
            tripFuelAt = 0;
            tripSaved = android.os.SystemClock.elapsedRealtime();
            if (tripKm >= 0.3 && tripL > 0) AVG.push((float) Math.min(99, tripL / tripKm * 100.0));
        }
    }

    private static void tripTouch() {
        long now = System.currentTimeMillis();
        if (tripLast > 0 && (now - tripLast > TRIP_GAP_MS || now < tripLast)) {
            tripL = 0; tripKm = 0; tripDistKm = 0f; tripFuelL = 0f; tripFuelAt = 0;
            AVG.value = Float.NaN;
            AVG.clearHistory();
            log("new trip: average fuel economy reset");
        }
        tripLast = now;
    }

    /** Motor stopped: time until next reading does not count as fuel burned. */
    private static void tripPause() { synchronized (TRIP) { tripFuelAt = 0; } }

    private static void tripFuel(float lph) {
        if (lph < 0 || lph > 100) return;
        long now = android.os.SystemClock.elapsedRealtime();
        synchronized (TRIP) {
            tripTouch();
            if (tripFuelAt > 0) {
                float dt = (now - tripFuelAt) / 1000f;
                if (dt > 0 && dt <= DIST_GAP_MS / 1000f) {
                    tripL += lph * dt / 3600f;
                    tripFuelL = (float) tripL;
                }
            }
            tripFuelAt = now;
        }
    }

    private static void tripUpdate() {
        synchronized (TRIP) {
            if (tripKm >= 0.3 && tripL > 0) AVG.push((float) Math.min(99, tripL / tripKm * 100.0));
            long now = android.os.SystemClock.elapsedRealtime();
            if (now - tripSaved > 20000 && tripLast > 0 && app != null) {
                tripSaved = now;
                prefs(app).edit().putFloat("obd_trip_l", (float) tripL).putFloat("obd_trip_km", (float) tripKm)
                    .putLong("obd_trip_t", tripLast).apply();
            }
        }
    }

    static double tripLitres() { synchronized (TRIP) { return tripL; } }

    static double tripKm() { synchronized (TRIP) { return tripKm; } }

    static void tripReset(Context c) {
        synchronized (TRIP) {
            tripL = 0; tripKm = 0; tripDistKm = 0f; tripFuelL = 0f; tripFuelAt = 0; tripLast = 0;
            AVG.value = Float.NaN;
            AVG.clearHistory();
            AVG.pushes++;
            if (c != null) prefs(c).edit().remove("obd_trip_l").remove("obd_trip_km").remove("obd_trip_t").apply();
        }
        changed();
    }

    // ── 0-100 km/h (0-60 mph) Performance Timer ──
    static final int PERF_IDLE = 0, PERF_ARMED = 1, PERF_RUNNING = 2, PERF_DONE = 3;
    static volatile int perfState = PERF_IDLE;
    static volatile long perfStartMs, perfLastMs, perfBestMs;
    static volatile boolean perfMph;

    static void resetPerf() {
        perfState = PERF_IDLE;
        perfStartMs = 0;
        perfLastMs = 0;
        perfBestMs = 0;
        changed();
    }

    private static void updatePerfTimer() {
        if (!SPEED.has()) return;
        float spd = SPEED.value;
        float target = perfMph ? 96.56f : 100f;
        long now = android.os.SystemClock.elapsedRealtime();
        if (spd < 1.5f) {
            if (perfState != PERF_ARMED) { perfState = PERF_ARMED; perfStartMs = 0; }
        } else if (perfState == PERF_ARMED && spd >= 2.5f) {
            perfState = PERF_RUNNING;
            perfStartMs = now;
        } else if (perfState == PERF_RUNNING) {
            long elapsed = now - perfStartMs;
            if (elapsed > 45000L) {
                perfState = PERF_IDLE;
            } else if (spd >= target) {
                perfLastMs = elapsed;
                if (perfBestMs == 0 || elapsed < perfBestMs) perfBestMs = elapsed;
                perfState = PERF_DONE;
            }
        }
    }

    // ── Health Summary helpers ──
    static String batteryHealth() {
        if (!VOLT.has()) return "—";
        boolean engineOn = RPM.has() && RPM.value > 400;
        float v = VOLT.value;
        if (!engineOn) return v < 11.9f ? I18n.t("Low battery") : I18n.t("Engine off");
        if (v < 13.0f) return I18n.t("Not charging");
        if (v > 15.0f) return I18n.t("Overcharging");
        return I18n.t("Charging OK");
    }

    static String fuelTrimHealth() {
        if (!STFT.has() && !LTFT.has()) return "—";
        float total = (STFT.has() ? STFT.value : 0f) + (LTFT.has() ? LTFT.value : 0f);
        String pct = String.format(I18n.num, "%+.1f%%", total);
        if (total > 12f) return I18n.t("Lean") + " (" + pct + ")";
        if (total < -12f) return I18n.t("Rich") + " (" + pct + ")";
        return I18n.t("Normal") + " (" + pct + ")";
    }

    static String readinessSummary() {
        byte[] st = status01;
        if (st == null || st.length < 4) return "—";
        int b = st[1] & 0xFF, c = st[2] & 0xFF, d = st[3] & 0xFF;
        int inc = 0, total = 0;
        for (int i = 0; i < 3; i++) if ((b & (1 << i)) != 0) { total++; if ((b & (0x10 << i)) != 0) inc++; }
        if ((b & 0x08) == 0) for (int i = 0; i < 8; i++) if ((c & (1 << i)) != 0) { total++; if ((d & (1 << i)) != 0) inc++; }
        if (total == 0) return "—";
        return inc == 0 ? I18n.t("All ready") : inc + " " + I18n.t("incomplete");
    }

    // ── Extended CAN Mode-22 probing (AT/CVT Oil Temp & Knock Retard) ──
    private static int extAtftMode = 0;   // 0=untested, 1=7E1/221E1C, 2=7E1/2101, -1=unsupported
    private static int extKnockMode = 0;  // 0=untested, 1=7E0/220116, -1=unsupported

    private static void pollExtended(int round) {
        if (elm == null || !elm.can) return;
        if (app != null && !prefs(app).getBoolean("obd_ext_pids", true)) return;
        if (round % 25 != 3) return;
        if (extAtftMode >= 0) {
            try {
                elm.cmd("ATSH7E1", 1200);
                if (extAtftMode == 0 || extAtftMode == 1) {
                    String r = elm.cmd("221E1C", 1500);
                    Float t = parseMode22Temp(r, "621E1C");
                    if (t != null) { extAtftMode = 1; ATFT.push(t); }
                    else if (extAtftMode == 0) {
                        String r2 = elm.cmd("2101", 1500);
                        Float t2 = parseMode21Atft(r2);
                        if (t2 != null) { extAtftMode = 2; ATFT.push(t2); }
                        else extAtftMode = -1;
                    }
                } else if (extAtftMode == 2) {
                    Float t2 = parseMode21Atft(elm.cmd("2101", 1500));
                    if (t2 != null) ATFT.push(t2);
                }
            } catch (Throwable ignored) { extAtftMode = -1; }
            try { elm.cmd("ATSH7DF", 1200); } catch (Throwable ignored) { }
        }
        if (extKnockMode >= 0) {
            try {
                elm.cmd("ATSH7E0", 1200);
                String r = elm.cmd("220116", 1500);
                Float k = parseMode22Byte(r, "620116", 0.5f);
                if (k != null) { extKnockMode = 1; KNOCK.push(k); }
                else if (extKnockMode == 0) extKnockMode = -1;
            } catch (Throwable ignored) { extKnockMode = -1; }
            try { elm.cmd("ATSH7DF", 1200); } catch (Throwable ignored) { }
        }
    }

    private static Float parseMode22Temp(String resp, String prefix) {
        if (resp == null || resp.contains("NODATA") || resp.contains("ERROR") || resp.contains("7F")) return null;
        String hex = resp.replaceAll("[^0-9A-Fa-f]", "").toUpperCase(Locale.US);
        int idx = hex.indexOf(prefix);
        if (idx < 0 || idx + prefix.length() + 2 > hex.length()) return null;
        int raw = Integer.parseInt(hex.substring(idx + prefix.length(), idx + prefix.length() + 2), 16);
        float c = raw - 40f;
        return (c >= -30f && c <= 160f) ? c : null;
    }

    private static Float parseMode21Atft(String resp) {
        if (resp == null || resp.contains("NODATA") || resp.contains("ERROR") || resp.contains("7F")) return null;
        String hex = resp.replaceAll("[^0-9A-Fa-f]", "").toUpperCase(Locale.US);
        int idx = hex.indexOf("6101");
        if (idx < 0 || idx + 10 > hex.length()) return null;
        int raw = Integer.parseInt(hex.substring(idx + 6, idx + 8), 16);
        float c = raw - 40f;
        return (c >= -30f && c <= 160f) ? c : null;
    }

    private static Float parseMode22Byte(String resp, String prefix, float scale) {
        if (resp == null || resp.contains("NODATA") || resp.contains("ERROR") || resp.contains("7F")) return null;
        String hex = resp.replaceAll("[^0-9A-Fa-f]", "").toUpperCase(Locale.US);
        int idx = hex.indexOf(prefix);
        if (idx < 0 || idx + prefix.length() + 2 > hex.length()) return null;
        int raw = Integer.parseInt(hex.substring(idx + prefix.length(), idx + prefix.length() + 2), 16);
        float v = raw * scale;
        return (v >= 0f && v <= 45f) ? v : null;
    }

    /** Todos los demás datos estándar que el auto entrega (PID → bytes), leídos de a poco para no frenar las alertas. */
    static final java.util.TreeMap<Integer, byte[]> extra = new java.util.TreeMap<Integer, byte[]>();
    /** Respuesta del PID 01 (luz del motor y monitores de emisiones). */
    static volatile byte[] status01;
    /** Datos guardados por el computador en el momento en que se registró el código (modo 02, «freeze frame»). */
    static volatile java.util.LinkedHashMap<Integer, byte[]> freeze;
    static volatile String freezeCode;
    static volatile boolean freezeDone;
    private static volatile boolean freezeRequested;

    /** Pseudo-PID for custom user sensors ({@link Own}). */
    static final int OWN = -10;

    /** All sensors: built-in Crux sensors followed by enabled custom sensors. */
    static Sensor[] all() {
        Sensor[] o = app == null ? null : Own.on(prefs(app));
        if (o == null || o.length == 0) return ALL;
        Sensor[] r = new Sensor[ALL.length + o.length];
        System.arraycopy(ALL, 0, r, 0, ALL.length);
        System.arraycopy(o, 0, r, ALL.length, o.length);
        return r;
    }

    /** Lee los umbrales y alertas que eligió el usuario. */
    static void reloadPrefs(Context c) {
        SharedPreferences p = prefs(c);
        loadEconUnit(c);
        Units.load(p);
        for (Sensor s : ALL) s.load(p);
        for (Sensor s : Own.on(p)) s.load(p);
    }

    /** Alerta activa o reciente, para la lista de la pantalla. */
    /**
     * Una alerta. Se guarda en español y se traduce al mostrarla: si el usuario cambia de idioma, las alertas que
     * ya estaban salen en el idioma nuevo (antes quedaban en el idioma en que se crearon).
     */
    static class Alert {
        String key, titleEs, adviceEs;
        String label;                 // nombre del sensor cuando el título es «nombre: valor» (límites a medida)
        boolean own;                  // custom sensor: label is not translated
        String code;                  // códigos de falla: el texto sale de la tabla, en el idioma de ahora
        boolean pending;
        int level;
        long at;

        String title() {
            if (code != null) return I18n.t((pending ? "Código pendiente " : "Código de falla ") + code);
            if (own) return titleEs;
            if (label != null && titleEs.startsWith(label + ": ")) return I18n.t(label) + titleEs.substring(label.length());
            return I18n.t(titleEs);
        }

        String advice() {
            if (code != null && app != null) {
                DtcInfo.Entry e = DtcInfo.get(app, code);
                return e.es != null ? e.es + " " + e.advice : e.en != null ? e.en : "";
            }
            return I18n.t(adviceEs);
        }
    }

    // ── estado (lo lee la pantalla) ──
    static volatile int status = OFF;
    static volatile String statusMsg = "";
    static volatile String adapterInfo = "", vin;
    static volatile boolean mil;
    static volatile List<String> dtcs = new ArrayList<String>(), pending = new ArrayList<String>();
    static final List<Alert> alerts = new ArrayList<Alert>();
    static volatile long lastDtcCheck;
    static final List<String> LOG = new ArrayList<String>();

    private static final List<Listener> listeners = new ArrayList<Listener>();
    private static final Handler ui = new Handler(Looper.getMainLooper());
    private static volatile Thread thread;
    private static volatile boolean running, clearRequested, scanRequested;
    /** Último informe de «Escanear todo» y dónde se guardó. */
    static volatile String report, reportPath;
    static volatile boolean scanning;
    private static Elm elm;
    private static TextToSpeech tts;
    private static boolean ttsReady;
    private static java.util.Locale ttsLoc;
    private static ToneGenerator tone;
    private static final HashMap<String, Long> lastSaid = new HashMap<String, Long>();
    private static Context app;
    /** Contexto de la app para Elm (cable USB, 2.31). */
    static Context ctx() { return app; }

    static void addListener(Listener l) { synchronized (listeners) { if (!listeners.contains(l)) listeners.add(l); } }
    static void removeListener(Listener l) { synchronized (listeners) { listeners.remove(l); } }

    /** Hay un aviso a la pantalla esperando: con la lectura agrupada (~5 vueltas por segundo) no se encolan de más. */
    private static final java.util.concurrent.atomic.AtomicBoolean posted = new java.util.concurrent.atomic.AtomicBoolean();

    private static void changed() {
        if (!posted.compareAndSet(false, true)) return;     // ya va uno en camino: leerá los valores más nuevos
        ui.post(new Runnable() { public void run() {
            posted.set(false);
            List<Listener> copy;
            synchronized (listeners) { copy = new ArrayList<Listener>(listeners); }
            for (Listener l : copy) try { l.onObd(); } catch (Throwable ignored) { }
        }});
    }

    static void log(String m) {
        try { android.util.Log.i("CruxOBD", m); } catch (Throwable ignored) { }
        synchronized (LOG) {
            LOG.add(new java.text.SimpleDateFormat("HH:mm:ss", Locale.US).format(new java.util.Date()) + " " + m);
            while (LOG.size() > 40) LOG.remove(0);
        }
    }

    static SharedPreferences prefs(Context c) { return c.getSharedPreferences("launcher", Context.MODE_PRIVATE); }

    static boolean running() { return running; }

    // ── Auto-reconnect watchdog (v2.54) ──
    private static volatile int gen;
    private static volatile long beat;
    private static volatile long beatUp;
    static final long STUCK_MS = 45000;
    static final long BT_LIMIT_MS = 20000;
    private static final Object WAIT = new Object();
    private static boolean waiting, woken;
    private static long waitFrom, wokenAt;
    private static final java.util.concurrent.atomic.AtomicInteger loops = new java.util.concurrent.atomic.AtomicInteger();
    private static final int MAX_LOOPS = 4;
    private static Handler aux;
    private static volatile java.util.concurrent.CountDownLatch closing;
    private static volatile boolean wasLive;
    static volatile boolean testHang;

    private static boolean alive(int g) { return running && g == gen; }

    static void beat() { if (Thread.currentThread() == thread) beatNow(); }

    private static void beatNow() {
        beat = android.os.SystemClock.elapsedRealtime();
        beatUp = android.os.SystemClock.uptimeMillis();
    }

    static synchronized Handler aux() {
        if (aux == null) {
            android.os.HandlerThread t = new android.os.HandlerThread("CruxOBDAux");
            t.setDaemon(true);
            t.start();
            aux = new Handler(t.getLooper());
        }
        return aux;
    }

    static void aside(Runnable r) {
        Thread t = new Thread(null, r, "CruxOBDClose", 256 * 1024);
        t.setDaemon(true);
        t.start();
    }

    private static void closeLater(final Elm e) {
        if (e == null) return;
        final java.util.concurrent.CountDownLatch l = new java.util.concurrent.CountDownLatch(1);
        closing = l;
        aside(new Runnable() { public void run() { try { e.close(); } finally { l.countDown(); } } });
    }

    static synchronized void nudge(String why, boolean wake) {
        if (!running) return;
        long now = android.os.SystemClock.elapsedRealtime();
        if (android.os.SystemClock.uptimeMillis() - beatUp > STUCK_MS || (wake && now - beat > STUCK_MS)) {
            if (loops.get() >= MAX_LOOPS) { log("connection stuck (" + why + "): " + loops.get() + " unclosed attempts"); beatNow(); return; }
            log("no scanner heartbeat for " + (now - beat) / 1000 + " s: restarting (" + why + ")");
            Thread old = thread;
            gen++;
            closeLater(elm);
            launch();
            if (old != null) old.interrupt();
            return;
        }
        if (!wake) return;
        synchronized (WAIT) {
            if (!waiting || now - waitFrom < 1500 || (wokenAt > 0 && now - wokenAt < 10000)) return;
            wokenAt = now;
            woken = true;
            WAIT.notifyAll();
        }
        log("retrying now (" + why + ")");
    }

    private static final Runnable watch = new Runnable() { public void run() {
        if (!running) return;
        nudge("watchdog", false);
        ui.postDelayed(this, 15000);
    } };

    private static boolean pause(long ms) {
        synchronized (WAIT) {
            waiting = true;
            woken = false;
            waitFrom = android.os.SystemClock.elapsedRealtime();
            try {
                long left;
                while (!woken && (left = ms - (android.os.SystemClock.elapsedRealtime() - waitFrom)) > 0) WAIT.wait(left);
            } catch (InterruptedException ignored) { }
            waiting = false;
            return woken;
        }
    }

    private static void launch() {
        final int g = ++gen;
        beatNow();
        thread = new Thread(null, new Runnable() { public void run() {
            loops.incrementAndGet();
            try { loop(g); } finally { loops.decrementAndGet(); }
        } }, "CruxOBD", 512 * 1024);
        thread.start();
    }

    static void testBeat(long ms) { beatNow(); beat -= ms; beatUp -= ms; }

    static synchronized void start(Context c) {
        if (running) return;
        app = c.getApplicationContext();
        running = true;
        for (Sensor s : ALL) { s.value = Float.NaN; s.level = OK; s.clearHistory(); s.badSince = 0; }
        synchronized (alerts) { alerts.clear(); }
        dtcs = new ArrayList<String>(); pending = new ArrayList<String>(); mil = false; vin = null;
        synchronized (extra) { extra.clear(); }
        status01 = null; freeze = null; freezeCode = null; freezeDone = false;
        reloadPrefs(app);
        Own.reset(prefs(app));
        tripLoad();
        initVoice();
        wasLive = false;
        launch();
        ui.removeCallbacks(watch);
        ui.postDelayed(watch, 15000);
    }

    static synchronized void stop() {
        running = false;
        ui.removeCallbacks(watch);
        if (android.os.Build.VERSION.SDK_INT >= 21 && app != null) try { WifiNet.release(app); } catch (Throwable ignored) { }
        if (thread != null) thread.interrupt();
        thread = null;
        closeLater(elm);
        status = OFF;
        statusMsg = "";
        changed();
    }

    /** Pide el «freeze frame» (datos al momento del código); llega en la siguiente vuelta. */
    static void requestFreeze() { freezeDone = false; freezeRequested = true; }

    private static void readFreeze() throws java.io.IOException {
        java.util.LinkedHashMap<Integer, byte[]> f = new java.util.LinkedHashMap<Integer, byte[]>();
        String code = null;
        byte[] d = elm.freeze(0x02);
        if (d != null && d.length >= 2 && (d[0] != 0 || d[1] != 0)) {
            int v = ((d[0] & 0xFF) << 8) | (d[1] & 0xFF);
            code = "PCBU".charAt(v >> 14) + String.format(Locale.US, "%04X", v & 0x3FFF);
            for (int pid : new int[]{0x03, 0x04, 0x05, 0x06, 0x07, 0x0B, 0x0C, 0x0D, 0x0E, 0x0F, 0x10, 0x11, 0x1F, 0x2F, 0x42, 0x46}) {
                byte[] b = elm.freeze(pid);
                if (b != null && b.length > 0) f.put(pid, b);
            }
        }
        freezeCode = code;
        freeze = f;
        freezeDone = true;
        log(code != null ? "freeze frame de " + code + ": " + f.size() + " datos" : "el auto no guardó freeze frame");
    }

    /** Escanear todo lo que entrega el auto: lo hace el hilo en la siguiente vuelta (pausa las alertas mientras tanto). */
    static void requestScan() { scanRequested = true; }

    private static void doScan() {
        scanning = true;
        String before = statusMsg;
        try {
            report = Scan.run(elm, new Scan.Progress() { public void on(String step) {
                statusMsg = "Escaneando: " + step;          // se traduce al mostrarlo (patrón «Escaneando: {}»)
                changed();
            }});
            reportPath = saveReport(report);
            log("escaneo terminado" + (reportPath != null ? ": " + reportPath : ""));
            say("scan", OK, I18n.t("Scan finished."));
        } catch (Throwable t) {
            report = I18n.t("The scan was interrupted") + ": " + t.getMessage();
            reportPath = null;
            log("escaneo cortado: " + t);
        } finally {
            scanning = false;
            statusMsg = before;
            changed();
        }
    }

    /** Guarda el informe en Android/data/…/files/obd (se puede sacar por USB o adb). */
    private static String saveReport(String text) {
        try {
            java.io.File dir = app.getExternalFilesDir("obd");
            if (dir == null) dir = new java.io.File(app.getFilesDir(), "obd");
            if (!dir.exists()) dir.mkdirs();
            java.io.File f = new java.io.File(dir, "informe-" + new java.text.SimpleDateFormat("yyyyMMdd-HHmm", Locale.US).format(new java.util.Date()) + ".txt");
            java.io.OutputStream o = new java.io.FileOutputStream(f);
            o.write(text.getBytes("UTF-8"));
            o.close();
            return f.getAbsolutePath();
        } catch (Throwable t) { return null; }
    }

    /** Borrar los códigos guardados: lo hace el hilo en la siguiente vuelta. */
    static void requestClear() { clearRequested = true; }

    static String friendly(Throwable t, String addr) {
        String m = t.getMessage();
        boolean io = t instanceof java.io.IOException;
        if (io && m != null && ours(m)) return m;
        if (addr != null && addr.startsWith("usb:")) return "Lost connection to the USB cable";
        if (addr != null && addr.startsWith("bt:")) return "The scanner is not responding: check that it is on and nearby";
        if (addr != null && addr.startsWith("tcp:")) return "Could not connect to the scanner: check that the unit is on its Wi-Fi network";
        return "Lost connection to the scanner";
    }

    private static boolean ours(String m) {
        for (String k : new String[]{"scanner", "USB cable", "Bluetooth is", "This device", "No connection", "Could not", "Invalid address", "Interrupted", "escáner", "cable USB"})
            if (m.contains(k)) return true;
        return false;
    }

    private static void loop(int g) {
        String addr = prefs(app).getString("obd_addr", "demo");
        int fails = 0, resetFails = 0, quickDrops = 0;
        java.util.concurrent.CountDownLatch before = closing;
        if (before != null) try { before.await(3, java.util.concurrent.TimeUnit.SECONDS); } catch (InterruptedException ignored) { }
        long liveAt = 0;
        if (addr.startsWith("tcp:") && android.os.Build.VERSION.SDK_INT >= 21) try { WifiNet.hold(app); } catch (Throwable ignored) { }
        while (alive(g)) {
            beat();
            status = CONNECTING;
            statusMsg = "Connecting to the scanner…";
            changed();
            final Elm elm = new Elm();
            Obd.elm = elm;
            elm.protocol(prefs(app).getString("obd_protocol", "auto"));
            elm.noReset = addr.equals(prefs(app).getString("obd_noreset", ""));
            try {
                elm.open(addr);
                if (!alive(g)) break;
                adapterInfo = elm.version + " · " + elm.protocol;
                log("conectado: " + adapterInfo);
                addrNow = addr;
                groupFails = 0;
                groupTimeouts = 0;
                if (elm.multi && !prefs(app).getBoolean("obd_multi", true)) {
                    elm.multi = false;
                    log("lectura de a un dato (elegida en Avanzado)");
                } else if (elm.multi && addr.equals(prefs(app).getString("obd_multi_bad", ""))) {
                    elm.multi = false;
                    log("lectura de a un dato: este escáner no entiende varios datos por consulta");
                }
                status = LIVE;
                statusMsg = "Connected";
                fails = 0;
                resetFails = 0;
                if (!wasLive) say("obd", OK, I18n.t("Scanner connected. Watching the engine."));
                wasLive = true;
                liveAt = android.os.SystemClock.elapsedRealtime();
                changed();
                try { vin = elm.vin(); } catch (Throwable ignored) { }
                poll(g);
            } catch (Throwable t) {
                if (!alive(g)) break;
                log("error: " + t.getMessage() + (elm.step.length() > 0 ? " (step: " + elm.step + ")" : ""));
                fails++;
                boolean quick = liveAt > 0 && android.os.SystemClock.elapsedRealtime() - liveAt < 90000;
                if (elm.ownDied) { if (!elm.ownStuck) Own.died(quick); }
                else if (elm.multi && quick && !"demo".equals(addr) && (elm.groupDied || ++quickDrops >= 2)) {
                    prefs(app).edit().putString("obd_multi_bad", addr).apply();
                    log("scanner drops on grouped queries: switching to single-PID polling");
                    quickDrops = 0;
                }
                if (!wasLive && "ATZ".equals(elm.step) && !elm.noReset && ++resetFails >= 2) {
                    prefs(app).edit().putString("obd_noreset", addr).apply();
                    log("scanner drops on ATZ reset: switching to ATI+ATD");
                }
                liveAt = 0;
                status = wasLive ? ERROR : fails > 1 ? ERROR : CONNECTING;
                statusMsg = friendly(t, addr);
                if (wasLive) {
                    say("lost", WARN, I18n.t("Lost connection to the scanner."));
                    wasLive = false;
                }
                changed();
            } finally {
                elm.close();
            }
            if (!alive(g)) break;
            beat();
            if (pause(fails > 6 ? 15000 : 5000)) fails = Math.min(fails, 1);
        }
    }

    private static void poll(int g) throws java.io.IOException {
        int round = 0, empty = 0;
        lastDtcCheck = 0;
        while (alive(g)) {
            beat();
            long t0 = System.currentTimeMillis();
            if (scanRequested) { scanRequested = false; doScan(); }
            if (freezeRequested) { freezeRequested = false; readFreeze(); }
            Own.runTest(elm, prefs(app), addrNow);
            int got = 0;
            boolean grouped = elm.multi;
            if (grouped) got = readGrouped(round);
            else for (Sensor s : ALL) {
                if (!s.fast && round % 4 != 0) continue;
                if (s == ODO && round % 20 != 0) continue;
                Float v = read(s);
                if (v != null) { s.push(v); got++; }
            }
            // Stop adding trip fuel when engine is off (RPM <= 200).
            boolean engine = got > 1 && (!RPM.has() || RPM.value > 200);
            float lph = engine ? fuelRateLph() : Float.NaN;
            if (RPM.has() && RPM.value <= 200) {
                tripPause();
                if (got > 1 && FUEL_H.has()) FUEL_H.push(0);
            }
            if (!Float.isNaN(lph)) {
                FUEL_H.push(lph);
                if (SPEED.has() && SPEED.value > 3)
                    CONSUMPTION.push(Math.min(99, lph / SPEED.value * 100f));
                tripFuel(lph);
            }
            // Derived metrics: Boost/Vac, Est. Power & Torque, 0-100 Timer, and Extended Mode-22
            if (MAP.has()) {
                float baro = BARO.has() && BARO.value > 60f ? BARO.value : 101.325f;
                BOOST.push((MAP.value - baro) * 0.145038f);
            }
            float airGps = MAF.has() && MAF.value > 0 ? MAF.value : (!Float.isNaN(lph) ? lph * (14.7f * 745f) / 3600f : Float.NaN);
            if (!Float.isNaN(airGps) && RPM.has() && RPM.value > 400) {
                float hp = Math.max(0f, Math.min(600f, airGps * 1.25f));
                POWER.push(hp);
                TORQUE.push(Math.max(0f, Math.min(800f, hp * 7127f / RPM.value)));
            }
            updatePerfTimer();
            pollExtended(round);
            // de a dos por vuelta, el resto de los datos que el auto entrega (para «Todos los datos»); con la lectura
            // agrupada, de a seis una de cada cuatro vueltas
            if (!grouped) readExtra(round);
            else if (round % 4 == 0) readExtraGrouped();
            trackDistance();
            tripUpdate();
            round++;
            if (got <= 1) {                       // solo responde el voltaje: contacto apagado
                if (++empty == 3) { status = WAITING; statusMsg = "Waiting for the car (ignition off?)"; changed(); }
                sleep(2000);
                continue;
            }
            if (empty >= 3) { status = LIVE; statusMsg = "Connected"; }
            empty = 0;
            Own.step(elm, prefs(app), addrNow);
            evaluate();
            if (clearRequested) {
                clearRequested = false;
                boolean ok = elm.clear();
                log(ok ? "códigos borrados" : "no se pudieron borrar los códigos");
                say("clear", OK, I18n.t(ok ? "Codes cleared." : "The car didn't accept clearing the codes."));
                lastDtcCheck = 0;
            }
            if (System.currentTimeMillis() - lastDtcCheck > 30000) checkDtcs();
            changed();
            sleep(Math.max(grouped ? 20 : 50, (grouped ? GROUPED_ROUND_MS : 700) - (System.currentTimeMillis() - t0)));
        }
    }

    // ── distancia recorrida con la velocidad del escáner (#52) ──
    private static long distAt;
    private static float distV;
    private static double distPending;
    private static final Object DIST = new Object();

    /**
     * 2.47.2 (#120): hasta cuántos ms entre dos lecturas de velocidad se siguen sumando con el escáner. Antes eran 3 s y
     * con escáneres lentos (lectura de a un dato, la vuelta larga cada 4, la revisión de códigos cada 30 s) se perdían
     * tramos enteros: el kilometraje quedaba corto. Main.obdDistOn() usa el mismo plazo, así que pasado este tiempo
     * sin velocidad la distancia la vuelve a poner el GPS (sin contar dos veces).
     */
    static final long DIST_GAP_MS = 15000;

    /**
     * Suma lo recorrido entre dos lecturas de velocidad (promedio de las dos por el tiempo). Si pasó más de
     * {@link #DIST_GAP_MS} (escáner callado, reconexión) solo se cuentan esos primeros segundos a la última velocidad:
     * desde ahí el tramo lo suma el GPS. La pantalla se lo lleva con {@link #takeDistance()}.
     */
    private static void trackDistance() {
        long at = SPEED.at;
        if (at == 0 || at == distAt) return;
        float v = SPEED.value;
        if (distAt != 0) {
            float dt = (at - distAt) / 1000f, max = DIST_GAP_MS / 1000f;
            if (dt > 0 && v >= 0 && v < 300 && distV >= 0 && distV < 300) synchronized (DIST) {
                double m = dt <= max ? (distV + v) / 2f * dt / 3.6f : distV * max / 3.6f;
                distPending += m;
                synchronized (TRIP) { tripTouch(); tripKm += m / 1000.0; tripDistKm = (float) tripKm; }
            }
        }
        distAt = at;
        distV = v;
    }

    /** Metros recorridos según el escáner desde la última vez que se pidieron. */
    static double takeDistance() {
        synchronized (DIST) { double d = distPending; distPending = 0; return d; }
    }

    /** Vuelta mínima con la lectura agrupada: el escáner da ~5 vueltas por segundo; esto solo evita saturar uno muy rápido. */
    static final int GROUPED_ROUND_MS = 100;
    /**
     * Con la lectura agrupada también van en cada vuelta: la mezcla corta, la sonda O2 delantera y el pedal. Son los que
     * cambian en menos de un segundo y los que distinguen una falta de combustible de una desaceleración.
     */
    private static final Sensor[] QUICK = {STFT, O2_1, PEDAL_D};
    private static int slowAt, groupFails, groupTimeouts;
    /** Dirección del escáner de la conexión actual (para recordar si no entiende la lectura agrupada). */
    private static String addrNow = "";

    private static boolean quick(Sensor s) {
        if (s.fast) return true;
        for (Sensor q : QUICK) if (q == s) return true;
        return false;
    }

    /** PID que se le pide al auto para este dato (el voltaje, el del computador si lo entrega); -1 si no se pide agrupado. */
    private static int groupPid(Sensor s) {
        int pid = s.pid == -1 && elm.supports(0x42) ? 0x42 : s.pid;
        return pid > 0 && elm.supports(pid) && Elm.groupable(pid) ? pid : -1;
    }

    /**
     * Una vuelta con la lectura agrupada: los datos rápidos (y los de {@link #QUICK}) en consultas de 6 PIDs y, de los
     * lentos, el siguiente grupo de 6 (cada uno se lee cada ~4 vueltas, casi 1 s). Si una consulta no trae nada, ese
     * grupo se lee de a un PID; si fallan 5 seguidas, el escáner no entiende la consulta agrupada y se vuelve a la de
     * siempre.
     */
    private static int readGrouped(int round) throws java.io.IOException {
        List<Sensor> fast = new ArrayList<Sensor>(), slow = new ArrayList<Sensor>();
        int got = 0;
        for (Sensor s : ALL) {
            if (s.calc()) continue;
            if (s == ODO) {                       // no se agrupa (PID A6) y cambia despacio: cada ~40 vueltas
                if (round % 40 == 0) { Float v = read(s); if (v != null) { s.push(v); got++; } }
                continue;
            }
            if (groupPid(s) < 0) {
                // los que no se pueden agrupar (el voltaje del escáner, PIDs sin largo conocido) van sueltos
                if (quick(s) || round % 4 == 0) { Float v = read(s); if (v != null) { s.push(v); got++; } }
            } else (quick(s) ? fast : slow).add(s);
        }
        for (int i = 0; i < fast.size(); i += 6) got += readGroup(fast.subList(i, Math.min(fast.size(), i + 6)));
        if (!slow.isEmpty()) {
            List<Sensor> next = new ArrayList<Sensor>();
            for (int k = 0; k < Math.min(6, slow.size()); k++) next.add(slow.get((slowAt + k) % slow.size()));
            slowAt = (slowAt + next.size()) % slow.size();
            got += readGroup(next);
        }
        return got;
    }

    private static int readGroup(List<Sensor> group) throws java.io.IOException {
        int[] pids = new int[group.size()];
        for (int i = 0; i < pids.length; i++) pids[i] = groupPid(group.get(i));
        java.util.Map<Integer, byte[]> r = elm.pids(pids);
        if (r.isEmpty() && elm.lastSilent) return 0;      // contacto apagado: no es culpa de la consulta agrupada
        if (r.isEmpty()) {
            boolean timeout = elm.lastTimeout;
            int got = 0;
            for (Sensor s : group) { Float v = read(s); if (v != null) { s.push(v); got++; } }
            // #77: la consulta agrupada se quedó sin respuesta, pero los mismos datos de a uno sí llegan → es el escáner
            // el que no la entiende. A la segunda vez se deja (y se recuerda para este escáner). Si de a uno tampoco
            // llega nada, el auto está callado (contacto apagado) y no se cuenta
            if (timeout && got > 0 && ++groupTimeouts >= 2 && elm.multi) {
                elm.multi = false;
                prefs(app).edit().putString("obd_multi_bad", addrNow).apply();
                log("el escáner se queda callado con varios datos por consulta: se leen de a uno (queda recordado)");
            } else if (!timeout && ++groupFails >= 5 && elm.multi) {
                elm.multi = false;
                log("el escáner no entiende varios datos por consulta: se leen de a uno");
            }
            return got;
        }
        groupFails = 0;
        groupTimeouts = 0;
        // si el escáner cortó la respuesta (el número de tramas no le calzó), se deja de indicar
        if (r.size() < pids.length && elm.counted) {
            elm.counted = false;
            log("respuesta incompleta: se deja de indicar el número de tramas");
        }
        int got = 0;
        for (int i = 0; i < pids.length; i++) {
            byte[] b = r.get(pids[i]);
            Float v = b != null ? decode(pids[i], b) : null;
            if (v != null) { group.get(i).push(v); got++; }
        }
        return got;
    }

    /** Los demás datos estándar que el auto entrega (para «Todos los datos»), de a seis. */
    private static void readExtraGrouped() throws java.io.IOException {
        List<Integer> todo = new ArrayList<Integer>();
        for (int pid = 2; pid <= 0xE0; pid++) {
            if (pid % 0x20 == 0 || !elm.supports(pid)) continue;
            boolean known = false;
            for (Sensor s : ALL) if (s.pid == pid) known = true;
            if (!known) todo.add(pid);
        }
        if (todo.isEmpty()) return;
        List<Integer> group = new ArrayList<Integer>();
        for (int i = 0; i < todo.size() && group.size() < 6; i++) {
            int pid = todo.get(extraAt++ % todo.size());
            if (group.contains(pid)) break;
            if (Elm.groupable(pid)) group.add(pid);
            else { byte[] b = elm.pid(pid); if (b != null) synchronized (extra) { extra.put(pid, b); } }
        }
        if (group.isEmpty()) return;
        int[] pids = new int[group.size()];
        for (int i = 0; i < pids.length; i++) pids[i] = group.get(i);
        java.util.Map<Integer, byte[]> r = elm.pids(pids);
        if (r.isEmpty()) for (int pid : pids) { byte[] b = elm.pid(pid); if (b != null) r.put(pid, b); }
        synchronized (extra) { extra.putAll(r); }
    }

    private static int extraAt;

    private static void readExtra(int round) throws java.io.IOException {
        java.util.List<Integer> todo = new java.util.ArrayList<Integer>();
        for (int pid = 2; pid <= 0xE0; pid++) {
            if (pid % 0x20 == 0 || !elm.supports(pid)) continue;
            boolean known = false;
            for (Sensor s : ALL) if (s.pid == pid) known = true;
            if (!known) todo.add(pid);
        }
        if (todo.isEmpty()) return;
        for (int i = 0; i < 2; i++) {
            int pid = todo.get(extraAt++ % todo.size());
            byte[] b = elm.pid(pid);
            if (b != null) synchronized (extra) { extra.put(pid, b); }
        }
    }

    /**
     * Litros por hora. Primero el dato del auto (PID 5E); si no, el flujo de aire (MAF); si no, la presión del
     * múltiple (MAP) con la cilindrada. Los Kia/Hyundai 2.4 no siempre traen MAF: sin el MAP el consumo quedaría «—».
     */
    static float fuelRateLph() {
        if (FUEL_RATE.has() && FUEL_RATE.value > 0) return FUEL_RATE.value;
        if (MAF.has() && MAF.value > 0) return MAF.value * 3600f / (14.7f * 745f);
        if (MAP.has() && RPM.has() && RPM.value > 200 && MAP.value > 5) {
            float t = INTAKE.has() ? INTAKE.value : 25f;
            if (t < -30 || t > 120) t = 25f;
            SharedPreferences p = app != null ? prefs(app) : null;
            float disp = p != null ? p.getFloat("obd_displacement", 2.4f) : 2.4f;
            if (disp < 0.5f) disp = 2.4f;
            // caudal másico (g/s) por la densidad del aire: MAP·RPM·cilindrada·rendimiento volumétrico / (34,446·T)
            float gps = MAP.value * RPM.value * disp * 0.85f / (34.446f * (t + 273.15f));
            if (gps > 0) return gps * 3600f / (14.7f * 745f);
        }
        return Float.NaN;
    }

    private static Float read(Sensor s) throws java.io.IOException {
        if (s.calc()) return null;          // derived or extended Mode-22, not polled via Mode 01
        if (s.pid < 0) {
            // voltaje: el que mide el computador del motor (PID 42) si lo entrega; el del escáner (ATRV) solo si no.
            // Los ELM327 clon suelen medir casi 1 V de menos (Kia Sorento: ATRV 11,3 V con el computador en 12,2 V).
            if (elm.supports(0x42)) {
                byte[] b = elm.pid(0x42);
                if (b != null && b.length >= 2) return ((b[0] & 0xFF) * 256 + (b[1] & 0xFF)) / 1000f;
            }
            String r = elm.cmd("ATRV", 1500).replace("V", "");
            try { return Float.parseFloat(r); } catch (Throwable e) { return null; }
        }
        if (!elm.supports(s.pid)) return null;
        return decode(s.pid, elm.pid(s.pid));
    }

    /** Valor de un PID del modo 01 a partir de sus bytes de datos (ver {@link Elm#value}). */
    static Float decode(int pid, byte[] b) { return Elm.value(pid, b); }

    /** Hot-weather intake air alert adjustment based on ambient temperature (PR #166). */
    static float[] intakeLimits(float hi1, float hi2, float def1, float def2, float ambient) {
        if (Float.isNaN(ambient) || ambient < -40 || ambient > 60 || hi1 != def1 || hi2 != def2) return new float[]{hi1, hi2};
        float warn = Math.max(def1, Math.min(80f, ambient + 25f));
        float crit = Math.max(def2, Math.min(95f, Math.max(warn + 10f, ambient + 40f)));
        return new float[]{warn, crit};
    }

    private static int intakeLevel() {
        if (!INTAKE.has()) return OK;
        boolean fresh = AMBIENT.has() && AMBIENT.at > 0 && android.os.SystemClock.elapsedRealtime() - AMBIENT.at < 5 * 60 * 1000L;
        float[] d = INTAKE.def != null ? INTAKE.def : new float[]{INTAKE.hi1, INTAKE.hi2};
        float[] l = intakeLimits(INTAKE.hi1, INTAKE.hi2, d[0], d[1], fresh ? AMBIENT.value : Float.NaN);
        return INTAKE.value >= l[1] ? CRIT : INTAKE.value >= l[0] ? WARN : OK;
    }

    /** Decide las alertas con los valores actuales. */
    private static void evaluate() {
        long now = System.currentTimeMillis();
        boolean engineOn = RPM.has() && RPM.value > 400;
        boolean warm = COOLANT.has() && COOLANT.value > 70;
        for (Sensor s : all()) {
            int raw = s == INTAKE ? intakeLevel() : s.rawLevel();
            // Ignore impossible < 6 V readings (e.g. 0.0 V on ignition on).
            if (s == VOLT && s.value < 6f) raw = OK;
            if (s == VOLT && !engineOn && s.value > 11.8f) raw = OK;
            if ((s == STFT || s == LTFT) && !(engineOn && warm)) raw = OK;
            if (s == LOAD && !engineOn) raw = OK;
            if (!s.enabled) raw = OK;
            if (raw == OK) { s.badSince = 0; s.level = OK; continue; }
            if (s.badSince == 0) s.badSince = now;
            int hold = s == INTAKE && SPEED.has() && SPEED.value < 10 ? Math.max(s.holdS, 45) : s.holdS;
            if (now - s.badSince < hold * 1000L) continue;
            s.level = raw;
            Alert a = raise(s.key, raw, title(s, raw), advice(s, raw), s.own);
            if (a != null) synchronized (alerts) { a.label = s.label; }
        }
        // subida rápida del refrigerante: avisa antes de llegar al límite (cuestas largas, ventilador que no prende)
        long[] when = new long[1];
        float before = COOLANT.ago(60000, when);                  // ~1 minuto atrás, con su hora real
        if (!Float.isNaN(before) && now - when[0] > 45000) {
            float perMin = (COOLANT.value - before) * 60000f / (now - when[0]);
            // desde 99 °C: el Sorento sano, detenido, sube de 90 a 96 °C a ~5 °C/min hasta que entra el ventilador
            if (perMin >= 4 && COOLANT.value >= 99 && COOLANT.level == OK && prefs(app).getBoolean("obd_alert_coolant_rise", true))
                raise("coolant_rise", WARN, "El refrigerante sube rápido: " + COOLANT.full(),
                    "Ease off: use a lower gear, turn off the A/C and check that the radiator fan turns on.");
        }
    }

    /** Título de la alerta, en español (se traduce al mostrarlo). */
    private static String title(Sensor s, int lvl) {
        String v = s.full();
        if (s == COOLANT) return (lvl == CRIT ? "Motor sobrecalentado: " : "Refrigerante alto: ") + v;
        if (s == VOLT) return (s.value >= s.hi1 ? "Voltaje alto: " : "Voltaje bajo: ") + v;
        if (s == RPM) return "RPM muy altas: " + I18n.integer(Math.round(s.value));
        if (s == LOAD) return "Motor muy exigido: " + v;
        if (s == INTAKE) return "Aire de admisión muy caliente: " + v;
        if (s == FUEL) return "Poco combustible: " + v;
        if (s == STFT || s == LTFT) return (s.value > 0 ? "Mezcla pobre" : "Mezcla rica") + " (" + s.label + "): " + v;
        if (s == OILT) return "Aceite del motor muy caliente: " + v;
        return s.label + ": " + v;
    }

    /** Qué hacer, en español (se traduce al mostrarlo). */
    private static String advice(Sensor s, int lvl) {
        if (s == COOLANT) return lvl == CRIT
            ? "Stop somewhere safe and turn off the engine. Don't open the radiator cap while hot. Let it cool, then check the coolant level, the radiator fan and the belt."
            : "Ease off: use a lower gear, turn off the A/C and, if it keeps rising, set the heater to maximum and find a place to stop.";
        if (s == VOLT) return s.value > 14.9f
            ? "The alternator is overcharging and may damage the battery. Have it checked soon."
            : "The alternator isn't charging properly: turn off what you don't need (A/C, extra lights) and get to a garage before the battery runs flat. Check the belt.";
        if (s == RPM) return "Slow down or use a higher gear. On descents, engine-brake without entering the red zone.";
        if (s == LOAD) return "The engine has been at full load for a while. On long climbs use a lower gear and let the engine and transmission rest.";
        if (s == INTAKE) return "The air entering the engine is very hot, so it loses power. If you're stopped, move so air can flow.";
        if (s == FUEL) return "Refuel at the next station. In the mountains there may be none further on.";
        if (s == STFT || s == LTFT) return s.value > 0
            ? "The engine is getting less fuel than it needs: it could be a vacuum leak, the fuel filter or the MAF sensor. It may lose power on climbs."
            : "The engine is getting more fuel than it needs: check the air filter, the MAF sensor or a leaking injector.";
        if (s == OILT) return "Ease off and check the oil level when you can stop.";
        return "";
    }

    /** Anota o actualiza una alerta (textos en español) y la dice en voz alta en el idioma de ahora. */
    private static Alert raise(String key, int level, String titleEs, String adviceEs) { return raise(key, level, titleEs, adviceEs, false); }

    private static Alert raise(String key, int level, String titleEs, String adviceEs, boolean own) {
        Alert a = null;
        synchronized (alerts) {
            for (Alert x : alerts) if (x.key.equals(key)) a = x;
            if (a == null) { a = new Alert(); a.key = key; alerts.add(0, a); while (alerts.size() > 30) alerts.remove(alerts.size() - 1); }
            a.level = level;
            a.titleEs = titleEs;
            a.adviceEs = adviceEs;
            a.own = own;
            a.at = System.currentTimeMillis();
        }
        say(key, level, a.title() + ". " + firstSentence(a.advice()));
        return a;
    }

    private static void checkDtcs() throws java.io.IOException {
        lastDtcCheck = System.currentTimeMillis();
        // luz del motor: encendida si la pide cualquiera de los computadores (motor o caja)
        byte[] st = null;
        boolean anyMil = false;
        if (elm.supports(0x01)) {
            for (byte[] b : elm.pidAll(0x01)) if (b.length > 0 && (b[0] & 0x80) != 0) anyMil = true;
            st = elm.pid(0x01);
        }
        mil = anyMil;
        if (st != null) status01 = st;
        List<String> now = elm.dtcs(false), pen = elm.dtcs(true);
        for (String c : now) if (!dtcs.contains(c)) newCode(c, false);
        for (String c : pen) if (!pending.contains(c) && !now.contains(c)) newCode(c, true);
        dtcs = now;
        pending = pen;
    }

    private static void newCode(String code, boolean isPending) {
        DtcInfo.Entry e = DtcInfo.get(app, code);
        int lvl = isPending ? WARN : e.severity >= 3 ? CRIT : WARN;
        if (!prefs(app).getBoolean("obd_alert_dtc", true)) { log("código " + code + " (aviso apagado)"); DtcInfo.autoExplain(app, code); return; }
        Alert a = null;
        synchronized (alerts) {
            for (Alert x : alerts) if (x.key.equals("dtc_" + code)) a = x;
            if (a == null) { a = new Alert(); a.key = "dtc_" + code; alerts.add(0, a); while (alerts.size() > 30) alerts.remove(alerts.size() - 1); }
            a.code = code;
            a.pending = isPending;
            a.level = lvl;
            a.at = System.currentTimeMillis();
        }
        say(a.key, lvl, a.title() + ". " + firstSentence(e.es != null ? e.es : I18n.t("check the details on the screen")));
        log((isPending ? "pendiente " : "código ") + code);
        if (!isPending) requestFreeze();      // la «foto» del motor de cuando se guardó el código
        DtcInfo.autoExplain(app, code);
    }

    private static String firstSentence(String s) {
        if (s == null) return "";
        int i = s.indexOf(". ");
        return i > 0 ? s.substring(0, i + 1) : s;
    }

    // ── voz y tono ──

    private static void initVoice() {
        if (tts != null) return;
        // On FYT units, STREAM_NOTIFICATION mutes factory radio/BT; use Beep there instead.
        if (!Fyt.detect(app)) try {
            tone = new ToneGenerator(AudioManager.STREAM_NOTIFICATION, 90);
        } catch (Throwable ignored) { }
        try {
            tts = new TextToSpeech(app, new TextToSpeech.OnInitListener() { public void onInit(int st) {
                ttsReady = st == TextToSpeech.SUCCESS;
                if (ttsReady) try { tts.setLanguage(I18n.loc); ttsLoc = I18n.loc; } catch (Throwable ignored) { }
            }});
        } catch (Throwable t) { log("sin voz: " + t); }
    }

    /** Avisa con tono y voz, sin repetir la misma alerta muy seguido (críticas cada 20 s, el resto cada 2 min). */
    static void say(String key, int level, String text) {
        long now = System.currentTimeMillis();
        Long last = lastSaid.get(key);
        long gap = level == CRIT ? 20000 : level == WARN ? 120000 : 5000;
        if (last != null && now - last < gap) return;
        lastSaid.put(key, now);
        log("aviso: " + text);
        try {
            if (tone != null && level > OK) tone.startTone(level == CRIT ? ToneGenerator.TONE_CDMA_EMERGENCY_RINGBACK : ToneGenerator.TONE_PROP_BEEP2, level == CRIT ? 900 : 300);
        } catch (Throwable ignored) { }
        if (level > OK && app != null && Fyt.detect(app)) {
            final int kind = level == CRIT ? Beep.TWO : Beep.ONE, ms = level == CRIT ? 600 : 300;
            new Handler(Looper.getMainLooper()).post(new Runnable() { public void run() { Beep.play(app, kind, ms); } });
        }
        if (app == null || !prefs(app).getBoolean("obd_voice", true) || tts == null || !ttsReady) return;
        try {
            if (!I18n.loc.equals(ttsLoc)) { ttsLoc = I18n.loc; tts.setLanguage(I18n.loc); }
            HashMap<String, String> p = new HashMap<String, String>();
            p.put(TextToSpeech.Engine.KEY_PARAM_STREAM, String.valueOf(AudioManager.STREAM_MUSIC));
            sleepQuiet(level > OK ? 700 : 0);
            FytSound.hold(2500 + text.length() * 70L, tts);
            tts.speak(text, level == CRIT ? TextToSpeech.QUEUE_FLUSH : TextToSpeech.QUEUE_ADD, p);
        } catch (Throwable ignored) { }
    }

    private static void sleepQuiet(long ms) { if (ms > 0 && Looper.myLooper() != Looper.getMainLooper()) sleep(ms); }

    private static void sleep(long ms) {
        try { Thread.sleep(ms); } catch (InterruptedException ignored) { }
    }

    /** Resumen de una línea para la notificación. */
    static String summary() {
        if (status != LIVE) return I18n.t(statusMsg);
        StringBuilder b = new StringBuilder();
        for (Sensor s : new Sensor[]{COOLANT, VOLT, RPM}) if (s.has()) {
            if (b.length() > 0) b.append(" · ");
            b.append(s.full());
        }
        if (!dtcs.isEmpty()) b.append(" · ").append(dtcs.size()).append(' ').append(I18n.t(dtcs.size() == 1 ? "código" : "códigos"));
        return b.toString();
    }
}
