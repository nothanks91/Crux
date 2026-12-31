package com.crux.launcher;

import android.content.ActivityNotFoundException;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.Drawable;
import android.os.Build;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * 2.56 (#141, #155): accesos propios. Hay tres clases:
 *  - PANTALLA: una pantalla suelta de una app (la radio, el ecualizador o el Bluetooth de la app de fábrica, que suele
 *    juntarlos todos en una sola).
 *  - INTENT: un acceso creado por otra app con ACTION_CREATE_SHORTCUT (MacroDroid y muchas otras).
 *  - FIJO: un acceso fijado de Android 8+ (LauncherApps); Android solo deja abrirlo si StradaOS es la pantalla de inicio.
 *
 * Cada uno se guarda en la preferencia «accesos» y se nombra como si fuera una app: «stradaos.acceso/ID». Así el cajón,
 * la barra, las casillas de los temas, el orden, las apps ocultas y la copia de seguridad los tratan como a cualquier
 * app sin código aparte; al abrirlos, Main.startActivity los reconoce por el paquete y los cambia por el destino real.
 * El ícono se guarda junto a los íconos propios (AppIcons.base).
 */
final class Accesos {
    private Accesos() { }

    static final String PKG = "stradaos.acceso";
    static final String PREF = "accesos";
    static final String PANTALLA = "pantalla", INTENT = "intent", FIJO = "fijo";

    static final class A {
        String id, name, kind;
        String comp;        // PANTALLA: paquete/Actividad
        String uri;         // INTENT: Intent.toUri
        String pkg;         // app a la que pertenece
        String sid;         // FIJO: id del acceso en su app
        long at;

        String target() { return PKG + "/" + id; }
    }

    // ── guardar y leer ──

    private static List<A> cache;
    private static String cacheRaw;

    static synchronized List<A> all(Context c) {
        String raw = Obd.prefs(c).getString(PREF, "");
        if (cache != null && raw.equals(cacheRaw)) return new ArrayList<A>(cache);
        List<A> out = new ArrayList<A>();
        try {
            JSONArray a = raw.length() > 0 ? new JSONArray(raw) : new JSONArray();
            for (int i = 0; i < a.length(); i++) {
                JSONObject o = a.optJSONObject(i);
                if (o == null) continue;
                A x = new A();
                x.id = o.optString("id", "");
                x.name = o.optString("n", "");
                x.kind = o.optString("k", "");
                x.comp = o.optString("c", null);
                x.uri = o.optString("u", null);
                x.pkg = o.optString("p", null);
                x.sid = o.optString("s", null);
                x.at = o.optLong("t", 0);
                if (x.id.matches("[a-z0-9]{1,24}") && x.kind.length() > 0) out.add(x);
            }
        } catch (Throwable e) { Guard.log("Accesos: " + e); }
        cache = out;
        cacheRaw = raw;
        return new ArrayList<A>(out);
    }

    private static void save(Context c, List<A> l) {
        JSONArray a = new JSONArray();
        for (A x : l) {
            JSONObject o = new JSONObject();
            try {
                o.put("id", x.id).put("n", x.name).put("k", x.kind).put("t", x.at);
                if (x.comp != null) o.put("c", x.comp);
                if (x.uri != null) o.put("u", x.uri);
                if (x.pkg != null) o.put("p", x.pkg);
                if (x.sid != null) o.put("s", x.sid);
            } catch (Throwable ignored) { }
            a.put(o);
        }
        Obd.prefs(c).edit().putString(PREF, a.toString()).apply();
    }

    static A get(Context c, String id) {
        if (id != null) for (A a : all(c)) if (a.id.equals(id)) return a;
        return null;
    }

    static boolean is(ComponentName cn) { return cn != null && PKG.equals(cn.getPackageName()); }

    static boolean is(ResolveInfo r) { return r != null && r.activityInfo != null && PKG.equals(r.activityInfo.packageName); }

    /** «stradaos.acceso/ID» → el acceso (null si no es uno o ya no existe). */
    static A of(Context c, String component) {
        return component != null && component.startsWith(PKG + "/") ? get(c, component.substring(PKG.length() + 1)) : null;
    }

    /** Agrega el acceso o, si ya existe (mismo id), lo cambia. */
    static void put(Context c, A a) {
        List<A> l = all(c);
        if (a.id == null) { a.at = System.currentTimeMillis(); a.id = "a" + Long.toString(a.at, 36); while (get(c, a.id) != null) a.id += "x"; }
        for (int i = 0; i < l.size(); i++) if (l.get(i).id.equals(a.id)) { l.set(i, a); save(c, l); return; }
        l.add(a);
        save(c, l);
    }

    /** Quita el acceso y lo suelta de todos los lugares donde estaba puesto (cada uno vuelve a lo de siempre). */
    static void remove(Context c, A a) {
        List<A> l = all(c);
        for (int i = l.size() - 1; i >= 0; i--) if (l.get(i).id.equals(a.id)) l.remove(i);
        save(c, l);
        android.content.SharedPreferences p = Obd.prefs(c);
        android.content.SharedPreferences.Editor e = p.edit();
        for (java.util.Map.Entry<String, ?> x : p.getAll().entrySet()) {
            Object v = x.getValue();
            if (!a.target().equals(v) && !("app:" + a.target()).equals(v)) continue;
            e.remove(x.getKey());
            if (x.getKey().startsWith("dock_")) e.remove(x.getKey() + "_name");
        }
        e.apply();
        try { AppIcons.saveBase(c, AppIcons.key(PKG, a.id), null); AppIcons.save(c, AppIcons.key(PKG, a.id), true, null, null); }
        catch (Throwable t) { Guard.log("Quitar acceso: " + t); }
        if (FIJO.equals(a.kind) && Build.VERSION.SDK_INT >= 26) Pins.unpin(c, a.pkg, a.sid);
    }

    /** El acceso como si fuera una app de la lista (para el cajón y los selectores). */
    static ResolveInfo info(A a) {
        ResolveInfo r = new ResolveInfo();
        ActivityInfo ai = new ActivityInfo();
        ApplicationInfo ap = new ApplicationInfo();
        ap.packageName = PKG;
        ap.nonLocalizedLabel = a.name;
        ai.packageName = PKG;
        ai.name = a.id;
        ai.applicationInfo = ap;
        ai.nonLocalizedLabel = a.name;
        r.activityInfo = ai;
        r.nonLocalizedLabel = a.name;
        return r;
    }

    // ── pantallas de una app ──

    /** Una app con pantallas que se pueden abrir sueltas. */
    static final class App {
        ActivityInfo icon;      // para dibujar su ícono (el de la app)
        String pkg, label;
        int open, blocked, rank;
    }

    /** ¿Android deja que StradaOS abra esta pantalla? (exportada y sin un permiso que solo tiene el fabricante) */
    static boolean canOpen(PackageManager pm, String self, ActivityInfo ai) {
        if (!ai.exported || !ai.enabled) return false;
        return ai.permission == null || ai.permission.length() == 0
            || pm.checkPermission(ai.permission, self) == PackageManager.PERMISSION_GRANTED;
    }

    private static boolean android(String p) {
        return p.equals("android") || p.startsWith("com.android.") || p.startsWith("com.google.") || p.startsWith("com.qualcomm.") || p.startsWith("com.qti.");
    }

    /** Las apps que tienen algo más que su ícono de siempre: primero las de fábrica de la pantalla. Lento: en otro hilo. */
    static List<App> apps(Context c) {
        PackageManager pm = c.getPackageManager();
        java.util.HashSet<String> icons = new java.util.HashSet<String>();
        for (ResolveInfo r : pm.queryIntentActivities(new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0))
            icons.add(r.activityInfo.packageName + "/" + r.activityInfo.name);
        List<App> out = new ArrayList<App>();
        for (ApplicationInfo ap : pm.getInstalledApplications(0)) {
            if (!ap.enabled || ap.packageName.startsWith("com.crux.") || ap.packageName.startsWith("com.stradaos.")) continue;
            App x = new App();
            x.pkg = ap.packageName;
            ActivityInfo any = null;
            int extra = 0;
            boolean icon = false;
            for (ActivityInfo ai : activities(pm, ap.packageName)) {
                any = ai;
                boolean ic = icons.contains(ai.packageName + "/" + ai.name);
                icon |= ic;
                if (canOpen(pm, c.getPackageName(), ai)) { x.open++; if (!ic) extra++; } else x.blocked++;
            }
            boolean factory = (ap.flags & ApplicationInfo.FLAG_SYSTEM) != 0 && !android(ap.packageName);
            // sin nada nuevo que ofrecer no sale, salvo una app de fábrica con todo bloqueado: ahí se explica por qué
            if (any == null || (extra == 0 && !(factory && icon && x.blocked > 0))) continue;
            x.icon = new ActivityInfo(any);
            x.icon.icon = 0;
            x.icon.name = "·app";
            x.label = String.valueOf(ap.loadLabel(pm));
            x.rank = factory ? icon ? 0 : 1 : android(ap.packageName) ? 3 : 2;
            out.add(x);
        }
        java.util.Collections.sort(out, new java.util.Comparator<App>() {
            public int compare(App a, App b) { return a.rank != b.rank ? a.rank - b.rank : a.label.compareToIgnoreCase(b.label); }
        });
        return out;
    }

    private static List<ActivityInfo> activities(PackageManager pm, String pkg) {
        List<ActivityInfo> out = new ArrayList<ActivityInfo>();
        try {
            PackageInfo pi = pm.getPackageInfo(pkg, PackageManager.GET_ACTIVITIES);
            if (pi.activities != null) for (ActivityInfo ai : pi.activities) if (ai.applicationInfo != null) out.add(ai);
        } catch (Throwable ignored) { }   // una app con cientos de pantallas puede no caber en un solo mensaje de Android 4
        return out;
    }

    static final class Pantalla {
        ActivityInfo ai;
        String name, cls;
        boolean open;
    }

    static List<Pantalla> pantallas(Context c, String pkg) {
        PackageManager pm = c.getPackageManager();
        List<ActivityInfo> l = activities(pm, pkg);
        // nombre propio de cada pantalla; si varias se llaman igual (o como la app), manda el nombre de su clase
        java.util.HashMap<String, Integer> times = new java.util.HashMap<String, Integer>();
        java.util.HashMap<ActivityInfo, String> own = new java.util.HashMap<ActivityInfo, String>();
        for (ActivityInfo ai : l) {
            String n = String.valueOf(ai.loadLabel(pm)).trim();
            own.put(ai, n);
            Integer t = times.get(n);
            times.put(n, t == null ? 1 : t + 1);
        }
        List<Pantalla> out = new ArrayList<Pantalla>();
        for (ActivityInfo ai : l) {
            Pantalla p = new Pantalla();
            p.ai = ai;
            p.cls = ai.name.substring(ai.name.lastIndexOf('.') + 1);
            String n = own.get(ai), app = String.valueOf(ai.applicationInfo.loadLabel(pm)).trim();
            p.name = n.length() == 0 || n.indexOf('.') > 0 || times.get(n) > 1 || (n.equals(app) && l.size() > 1) ? pretty(ai.name) : n;
            p.open = canOpen(pm, c.getPackageName(), ai);
            out.add(p);
        }
        java.util.Collections.sort(out, new java.util.Comparator<Pantalla>() {
            public int compare(Pantalla a, Pantalla b) { return a.open != b.open ? a.open ? -1 : 1 : a.name.compareToIgnoreCase(b.name); }
        });
        return out;
    }

    /** «com.syu.radio.RadioMainActivity» → «Radio Main». */
    static String pretty(String cls) {
        String n = cls.substring(cls.lastIndexOf('.') + 1).replaceAll("([Aa]ctivity|Act|_act)$", "");
        if (n.length() == 0) n = cls.substring(cls.lastIndexOf('.') + 1);
        n = n.replace('_', ' ').replace('$', ' ').replaceAll("([a-z0-9])([A-Z])", "$1 $2").replaceAll("([A-Z]+)([A-Z][a-z])", "$1 $2").trim();
        return n.length() == 0 ? cls : Character.toUpperCase(n.charAt(0)) + n.substring(1);
    }

    // ── íconos ──

    /** Íconos de StradaOS para elegir: nombre del dibujo y color del recuadro. */
    static final Object[][] GLYPHS = {
        {"radio", 0xFFE8590C}, {"bluetooth", 0xFF2979FF}, {"music_note", 0xFFD6336C}, {"tune", 0xFF7048E8}, {"play_arrow", 0xFFE03131}, {"photo_camera", 0xFF0B8F6A},
        {"navigation", 0xFF2F9E44}, {"map", 0xFF2B8A3E}, {"phone_android", 0xFF2F9E44}, {"phone_iphone", 0xFF495057}, {"settings", 0xFF5C6675}, {"directions_car", 0xFF1C7ED6},
        {"car_repair", 0xFF1971C2}, {"speed", 0xFFC2255C}, {"tire_repair", 0xFF5F6B7A}, {"local_gas_station", 0xFFD9480F}, {"battery_charging_full", 0xFF37B24D}, {"electric_bolt", 0xFFF08C00},
        {"ac_unit", 0xFF1098AD}, {"thermostat", 0xFFE8590C}, {"light_mode", 0xFFF08C00}, {"dark_mode", 0xFF364FC7}, {"wifi", 0xFF1C7ED6}, {"usb", 0xFF5F3DC4},
        {"folder", 0xFFE67700}, {"public", 0xFF1971C2}, {"location_on", 0xFFE03131}, {"star", 0xFFF08C00}, {"touch_app", 0xFF862E9C}, {"apps", 0xFF4C5566},
    };

    private static final String[][] GUESS = {
        {"radio", "radio", "fm", "am", "dab", "tuner", "收音机"}, {"tune", "eq", "equalizer", "ecualizador", "dsp", "sound", "sonido", "audio", "effect"},
        {"bluetooth", "bluetooth", "bt", "蓝牙"}, {"play_arrow", "video", "movie", "dvd"}, {"music_note", "music", "musica", "música", "media", "song"},
        {"photo_camera", "camera", "cámara", "camara", "cam", "avm", "dvr", "avin", "reverse", "360"}, {"phone_android", "phone", "dial", "dialer", "call", "contacts", "teléfono"},
        {"ac_unit", "air", "climate", "aircon", "ac", "hvac", "clima"}, {"tire_repair", "tpms", "tire", "tyre"}, {"navigation", "navi", "navigation", "gps"}, {"map", "map", "maps"},
        {"wifi", "wifi", "wlan"}, {"usb", "usb"}, {"folder", "file", "files", "explorer"}, {"settings", "settings", "setting", "setup", "config", "ajustes"}, {"directions_car", "car", "vehicle", "canbus", "can"},
    };

    /** El dibujo que le va a una pantalla por su nombre (por palabras completas: «ac» no sale de «activity»); null = ninguno. */
    static String guess(String name, String cls) {
        List<String> words = new ArrayList<String>();
        for (String w : (name + " " + pretty(cls)).toLowerCase(Locale.US).split("[^\\p{L}0-9]+")) words.add(w);
        for (String[] g : GUESS) for (int i = 1; i < g.length; i++) if (words.contains(g[i])) return g[0];
        return null;
    }

    static int glyphColor(String g) {
        for (Object[] o : GLYPHS) if (o[0].equals(g)) return (Integer) o[1];
        return 0xFF4C5566;
    }

    /** El dibujo blanco sobre un recuadro redondeado de su color, del tamaño de un ícono de app. */
    static Bitmap glyph(Bitmap ic, int color) {
        int z = AppIcons.SIZE;
        Bitmap b = Bitmap.createBitmap(z, z, Bitmap.Config.ARGB_8888);
        Canvas cv = new Canvas(b);
        android.graphics.Paint p = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG | android.graphics.Paint.FILTER_BITMAP_FLAG);
        p.setColor(color);
        cv.drawRoundRect(new android.graphics.RectF(z * 0.04f, z * 0.04f, z * 0.96f, z * 0.96f), z * 0.23f, z * 0.23f, p);
        if (ic != null) {
            p.setColorFilter(new android.graphics.PorterDuffColorFilter(0xFFFFFFFF, android.graphics.PorterDuff.Mode.SRC_IN));
            cv.drawBitmap(ic, null, new android.graphics.RectF(z * 0.22f, z * 0.22f, z * 0.78f, z * 0.78f), p);
        }
        return b;
    }

    static Bitmap bitmap(Drawable d) {
        if (d == null) return null;
        if (d instanceof BitmapDrawable && ((BitmapDrawable) d).getBitmap() != null) return AppIcons.fit(((BitmapDrawable) d).getBitmap());
        Bitmap b = Bitmap.createBitmap(AppIcons.SIZE, AppIcons.SIZE, Bitmap.Config.ARGB_8888);
        d.setBounds(0, 0, AppIcons.SIZE, AppIcons.SIZE);
        d.draw(new Canvas(b));
        return b;
    }

    // ── accesos creados por otras apps ──

    /** Apps que saben crear accesos para una pantalla de inicio. */
    static List<ResolveInfo> creators(Context c) {
        List<ResolveInfo> out = new ArrayList<ResolveInfo>();
        PackageManager pm = c.getPackageManager();
        try {
            for (ResolveInfo r : pm.queryIntentActivities(new Intent(Intent.ACTION_CREATE_SHORTCUT), 0))
                if (!r.activityInfo.packageName.startsWith("com.crux.") && !r.activityInfo.packageName.startsWith("com.stradaos.") && canOpen(pm, c.getPackageName(), r.activityInfo)) out.add(r);
            java.util.Collections.sort(out, new ResolveInfo.DisplayNameComparator(pm));
        } catch (Throwable e) { Guard.log("Accesos de otras apps: " + e); }
        return out;
    }

    /** Lo que devolvió la app al crear su acceso (la forma de siempre, de cualquier Android). null si no mandó nada útil. */
    static A fromResult(String pkg, Intent data) {
        Intent it = data.getParcelableExtra(Intent.EXTRA_SHORTCUT_INTENT);
        if (it == null) return null;
        A a = new A();
        a.kind = INTENT;
        a.pkg = pkg;
        a.uri = it.toUri(Intent.URI_INTENT_SCHEME);
        String n = data.getStringExtra(Intent.EXTRA_SHORTCUT_NAME);
        a.name = n != null ? n.trim() : "";
        return a;
    }

    static Bitmap iconFromResult(Context c, Intent data) {
        try {
            Object b = data.getParcelableExtra(Intent.EXTRA_SHORTCUT_ICON);
            if (b instanceof Bitmap) return AppIcons.fit((Bitmap) b);
            Object r = data.getParcelableExtra(Intent.EXTRA_SHORTCUT_ICON_RESOURCE);
            if (r instanceof Intent.ShortcutIconResource) {
                Intent.ShortcutIconResource x = (Intent.ShortcutIconResource) r;
                android.content.res.Resources res = c.getPackageManager().getResourcesForApplication(x.packageName);
                return bitmap(res.getDrawable(res.getIdentifier(x.resourceName, null, null)));
            }
        } catch (Throwable e) { Guard.log("Ícono del acceso: " + e); }
        return null;
    }

    static Bitmap appIcon(Context c, String pkg) {
        try { return bitmap(c.getPackageManager().getApplicationIcon(pkg)); } catch (Throwable e) { return null; }
    }

    // ── abrir ──

    /** Abre actividades con el startActivity de la pantalla de inicio (para no saltarse la ventana del mapa ni la vigilancia del inicio). */
    interface Opener { void open(Intent i); }

    /** Abre el acceso. Devuelve null si se abrió, o el motivo en español para mostrarlo. */
    static String open(Context c, A a, Opener o) {
        try {
            if (FIJO.equals(a.kind)) {
                if (Build.VERSION.SDK_INT < 26) return "This shortcut needs Android 8 or newer";
                return Pins.start(c, a.pkg, a.sid);
            }
            Intent i;
            if (PANTALLA.equals(a.kind)) i = screen(c, ComponentName.unflattenFromString(a.comp));
            else {
                i = safe(c, a);
                if (i == null) return "For security, Crux doesn't open this shortcut";
            }
            o.open(i);
            return null;
        } catch (SecurityException e) {
            Guard.log("Acceso bloqueado: " + e);
            return "The manufacturer doesn't allow opening this screen from another app. Try another screen of the same app";
        } catch (ActivityNotFoundException e) {
            return "That shortcut no longer exists: the app changed or was uninstalled";
        } catch (Throwable e) {
            Guard.log("Abrir acceso: " + e);
            return "Couldn't open the shortcut";
        }
    }

    /**
     * Una pantalla suelta. Sin RESET_TASK_IF_NEEDED (el que se usa para las apps): con la app de fábrica ya abierta en
     * «Bluetooth», Android solo la traería al frente y el acceso «Radio» mostraría el Bluetooth. Con CLEAR_TOP, si la pantalla
     * ya estaba abierta se vuelve a ella y se cierran las que tenía encima. (REORDER_TO_FRONT parecía mejor, pero en Android 6 y
     * anteriores no hace nada entre apps: cada toque abría una copia más, comprobado en Android 4.1, 4.2 y 6.)
     */
    private static Intent screen(Context c, ComponentName cn) {
        Intent i = new Intent();
        // MAIN solo si la pantalla lo declara: Android 13+ bloquea las acciones que no están en sus filtros
        for (ResolveInfo r : c.getPackageManager().queryIntentActivities(new Intent(Intent.ACTION_MAIN).setPackage(cn.getPackageName()), 0))
            if (cn.getClassName().equals(r.activityInfo.name)) { i.setAction(Intent.ACTION_MAIN); break; }
        i.setComponent(cn);
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        return i;
    }

    /**
     * El intent que guardó otra app lo abre StradaOS con sus propios permisos: se revisa para que nadie lo use para llegar
     * a donde no podría solo (pantallas internas de StradaOS, archivos ajenos o pantallas con permiso). null = no se abre.
     */
    private static Intent safe(Context c, A a) throws Exception {
        Intent i = Intent.parseUri(a.uri, Intent.URI_INTENT_SCHEME);
        i.setSelector(null);
        if (Build.VERSION.SDK_INT >= 16) i.setClipData(null);
        i.setFlags(i.getFlags() & ~(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            | 0x40 /* PERSISTABLE */ | 0x80 /* PREFIX */));
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        PackageManager pm = c.getPackageManager();
        ResolveInfo r = pm.resolveActivity(i, 0);
        if (r == null || r.activityInfo == null) {
            // Android 11+ puede esconder quién lo abre; sin componente fijo Android mismo decide y no llega a nada interno
            if (Build.VERSION.SDK_INT >= 30 && i.getComponent() == null) return i;
            throw new ActivityNotFoundException();
        }
        ActivityInfo ai = r.activityInfo;
        if (ai.packageName.equals(c.getPackageName())) return null;
        if (ai.permission != null && ai.permission.length() > 0 && a.pkg != null
                && pm.checkPermission(ai.permission, a.pkg) != PackageManager.PERMISSION_GRANTED) return null;
        return i;
    }
}
