package com.crux.launcher;

import android.graphics.Bitmap;
import android.graphics.Canvas;

/**
 * Temas premium (2.24): el tema en uso y sus colores. Main pide aquí los colores y el fondo, así Aurora y Cobalto
 * comparten la barra de arriba, «Solo mapa», las transiciones y la barra de apps.
 */
final class Prem {
    private Prem() { }

    static final String[] IDS = {CruxThemes.HORIZON, CruxThemes.APEX, CruxThemes.BENTO, Halo.ID, Arco.ID, Cristal.ID, Aurora.ID, Cobalto.ID, Faro.ID, Carbono.ID, Cards.ID, Cockpit.ID, Mirage.ID};
    static String style = CruxThemes.HORIZON;

    static boolean known(String id) { return CruxThemes.isCrux(id) || Halo.ID.equals(id) || Arco.ID.equals(id) || Cristal.ID.equals(id) || Aurora.ID.equals(id) || Cobalto.ID.equals(id) || Faro.ID.equals(id) || Carbono.ID.equals(id) || Cards.ID.equals(id) || Cockpit.ID.equals(id) || Mirage.ID.equals(id); }

    /** All bundled themes are unlocked in Crux. */
    static boolean free(String id) { return known(id); }
    /** Cuántos temas se desbloquean con donación. Con dos o más, la app ofrece sola el paquete de 8 USD por dos temas. */
    static int paidCount() {
        int n = 0;
        for (String id : IDS) if (!free(id)) n++;
        return n;
    }
    /** Solo para las pruebas en el emulador (gancho «paquete:1»): ver el paquete antes de que exista el segundo tema. */
    static boolean forceBundle;
    static boolean bundle() { return forceBundle || paidCount() >= 2; }
    static boolean cob() { return Cobalto.ID.equals(style); }
    static boolean faro() { return Faro.ID.equals(style); }
    static boolean carb() { return Carbono.ID.equals(style); }
    static boolean cards() { return Cards.ID.equals(style); }
    static boolean cockpit() { return Cockpit.ID.equals(style); }
    /** Mirage Glass (2.46): vidrio sobre un fondo elegido; no es de la familia Faro (arma todo con sus propias piezas). */
    static boolean crux() { return CruxThemes.isCrux(style); }
    static boolean halo() { return Halo.ID.equals(style); }
    static boolean arco() { return Arco.ID.equals(style); }
    static boolean cristal() { return Cristal.ID.equals(style); }
    static boolean mirage() { return Mirage.ID.equals(style); }
    /** Faro, Carbono, Premium Cards y Sport Cockpit comparten el mapa limpio y las piezas de las tarjetas. */
    static boolean faroFam() { return faro() || carb() || cards() || cockpit(); }
    /** Solo Aurora tiene «Solo mapa» (Cobalto y Faro son fijos). */
    static boolean mapOnlyOk() { return Aurora.ID.equals(style); }

    static String name(String id) {
        if (CruxThemes.HORIZON.equals(id)) return "Horizon Glass";
        if (CruxThemes.APEX.equals(id)) return "Apex Cockpit";
        if (CruxThemes.BENTO.equals(id)) return "Bento Grid";
        if (Halo.ID.equals(id)) return "Halo";
        if (Arco.ID.equals(id)) return "Arco";
        if (Cristal.ID.equals(id)) return "Cristal";
        return Cobalto.ID.equals(id) ? "Cobalto" : Faro.ID.equals(id) ? "Faro" : Carbono.ID.equals(id) ? "Carbono" : Cards.ID.equals(id) ? "Premium Cards" : Cockpit.ID.equals(id) ? "Sport Cockpit" : Mirage.ID.equals(id) ? "Mirage Glass" : "Aurora";
    }
    static String desc(String id) {
        if (CruxThemes.HORIZON.equals(id))
            return "Full-bleed live navigation map with floating translucent frosted-glass cards (ADAS, Digital OBD Cluster, Music) and a floating 5-icon dock pill. Long-press any card to swap its widget.";
        if (CruxThemes.APEX.equals(id))
            return "3-column obsidian cockpit inspired by iDrive 9: ADAS Vision on the left, live map + 4-metric OBD telemetry bar in the center, Music + 2×2 quick launch tiles on the right. Every card is editable.";
        if (CruxThemes.BENTO.equals(id))
            return "Scandinavian minimalist 2×2 rounded card grid with a slim left vertical dock rail: live Map, ADAS Vision, OBD-II telemetry, and Music player. Long-press any tile to swap its module.";
        if (Halo.ID.equals(id))
            return "Two apps at once, each in its own card: pick which goes on each side, show, hide, swap or stack them. Place the Crux map or local/USB videos inside a card too. With cards hidden, a clean dashboard shows a glowing ring speedometer, dot-matrix clock, trip/engine data, rotary maintenance wheel and music over a day/dusk/night gradient. App cards require Android 9+ with freeform windows.";
        if (Arco.ID.equals(id))
            return "A large arc speedometer in your accent color that leaves a light trail as you accelerate and emits a ring every 20 km/h. Swipe it aside to open a circular map with a draggable, resizable mini-speedometer. Below sit upcoming maintenance and the player with cover art and wavy timeline; on the right sit Android Auto, CarPlay, volume and your vehicle photo.";
        if (Cristal.ID.equals(id))
            return "Full-screen live map (or any navigation app like Waze or Google Maps on Android 9+) with floating liquid glass: a 5-tab panel (Music, Maintenance, Weather, Apps, OBD Speed) that slides aside or hides, plus a live tick speedometer.";
        if (Mirage.ID.equals(id))
            return "Glass cards over the wallpaper you choose (9 included or your own image). The Crux Link phone window sits on one side and, with no phone, shows the live map. The time, the weather, the speedometer in its three styles and the player with the album art behind the glass. Long-press an empty spot of the wallpaper to change it.";
        if (Cockpit.ID.equals(id))
            return "A pill-shaped dashboard with your accent color: the sporty speedometer and the map in circles with the logo in the middle, plus the time, weather and date on its tab. Swipe the pill to enlarge the map or watch a video. Below, the player with round cover art and your upcoming maintenance (swap their sides). The app bar goes on one side or at the bottom.";
        if (Cards.ID.equals(id))
            return "Clean cards in three columns with your accent color: a tall player with big cover art (it slides away to one side and the map grows), the map with your city, a large clock, the weather for the coming days and your next maintenance with three app shortcuts. The app bar goes at the bottom or on one side.";
        if (Carbono.ID.equals(id))
            return "Clean cards on a textured carbon background with a soft light from below (or pearl gray in light mode). Your vehicle up large with the speedometer and the two nearest services, the map with the player and weather floating on top, and a pill-shaped app bar.";
        if (Faro.ID.equals(id))
            return "Charcoal background (pearl in light mode) with a diagonal beam of light. On the left, the speedometer and a top-down car that turns its headlights on at night; in the center, the map blended into the background; on the right, the hourly weather and your upcoming maintenance, with the player and the app bar below.";
        return Cobalto.ID.equals(id)
            ? "Night blue in three columns: the map fades into the player with a round cover, and your vehicle shows the speedometer on top, its photo in the middle and maintenance below. The temperature sits above the map."
            : "Background with a soft, grainy color arc, translucent cards, a big clock with music, vehicle and weather on top, a full-width map and a pill-shaped bar. The «Map only» button enlarges the map.";
    }

    static int base(boolean l) { return crux() ? CruxThemes.base(style, l) : halo() ? Halo.base(l) : cristal() ? Cristal.base(l) : mirage() ? Mirage.base(l) : faroFam() ? Faro.base(l) : cob() ? Cobalto.base(l) : Aurora.base(l); }
    static int glass(boolean l) { return faroFam() ? Faro.glass(l) : cob() ? Cobalto.glassTop(l) : Aurora.glass(l); }
    static int glassEdge(boolean l) { return faroFam() ? Faro.glassEdge(l) : cob() ? Cobalto.glassEdge(l) : Aurora.glassEdge(l); }
    static int pill(boolean l) { return faroFam() ? Faro.pill(l) : cob() ? Cobalto.pill(l) : Aurora.pill(l); }
    static int pillEdge(boolean l) { return faroFam() ? Faro.pillEdge(l) : cob() ? Cobalto.pillEdge(l) : Aurora.pillEdge(l); }
    static int pillIcon(boolean l) { return faroFam() ? Faro.pillIcon(l) : cob() ? Cobalto.pillIcon(l) : Aurora.pillIcon(l); }
    static int soft(boolean l) { return faroFam() ? Faro.soft(l) : cob() ? Cobalto.soft(l) : Aurora.soft(l); }
    static float mapAlpha(boolean l) { return faroFam() ? Faro.mapAlpha(l) : cob() ? Cobalto.mapAlpha(l) : Aurora.mapAlpha(l); }

    private static Bitmap cache;
    private static String cacheKey;

    /** Fondo del tema en uso a media resolución, con grano; se guarda hasta que cambie el tamaño, el modo o el tema. */
    static Bitmap background(int w, int h, boolean light, int accent) {
        if (mirage() && Mirage.app != null) {
            // Mirage Glass: el fondo elegido casi a resolución completa (es lo que más se ve) y su copia desenfocada
            String mk = style + ":" + w + "x" + h + ":" + light + ":" + Mirage.key();
            if (cache != null && !cache.isRecycled() && mk.equals(cacheKey) && Mirage.blur != null) return cache;
            Bitmap mb = Mirage.background(Math.max(64, w), Math.max(64, h), light);
            cache = mb;
            cacheKey = mk;
            return mb;
        }
        int bw = Math.max(64, w / 2), bh = Math.max(64, h / 2);
        String key = style + (halo() ? Halo.tod : 0) + ":" + bw + "x" + bh + ":" + light + ":" + accent + ":" + Cobalto.acc;   // 2.50 (#130)
        if (cache != null && !cache.isRecycled() && key.equals(cacheKey)) return cache;
        Bitmap b;
        try {
            b = Bitmap.createBitmap(bw, bh, Bitmap.Config.ARGB_8888);
        } catch (Throwable e) {
            b = Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888);
            b.eraseColor(base(light));
            return b;
        }
        Canvas c = new Canvas(b);
        if (crux()) CruxThemes.paintBg(c, bw, bh, style, light, accent);
        else if (halo()) Halo.paint(c, bw, bh, light);
        else if (arco()) Arco.paint(c, bw, bh, light, accent);
        else if (cockpit()) Cockpit.paint(c, bw, bh, light, accent);
        else if (cards()) Cards.paint(c, bw, bh, light, accent);
        else if (carb()) Carbono.paint(c, bw, bh, light, accent);
        else if (faro()) Faro.paint(c, bw, bh, light, accent);
        else if (cob()) Cobalto.paint(c, bw, bh, light, accent);
        else Aurora.paint(c, bw, bh, light, accent);
        if (arco()) { /* smooth */ }
        else if (cockpit()) Aurora.grain(b, Cockpit.grain(light));
        else if (cards()) Aurora.grain(b, Cards.grain(light));
        else if (carb()) Carbono.texture(b, light);
        else if (faro()) Aurora.grain(b, Faro.grain(light)); else Aurora.grain(b, light);
        cache = b;
        cacheKey = key;
        return b;
    }
}
