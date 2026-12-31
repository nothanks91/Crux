package com.crux.launcher;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.media.MediaMetadataRetriever;
import android.os.Bundle;
import android.os.SystemClock;

import com.acloud.newinterface.MusicBean;

/**
 * 2.56.1 (Jeffer: Allwinner K2401 «K2401_NWD_S212802», Android 10): la música USB/memoria de la app de fábrica
 * «Música» {@code com.nwd.android.music.ui}. SOPORTE A UNA PANTALLA: solo actúa si esa app está instalada; en las demás
 * no se registra ningún aviso nuevo y todo sigue igual.
 *
 * Cómo funciona esa app (decompilada de la exportación que mandó Jeffer, versión 1.0.0.0):
 * - NO publica sesión multimedia (por eso el diagnóstico decía «Sesiones multimedia: ninguna») ni recibe teclas.
 * - Avisa la canción con {@code com.android.music.metachanged / playstatechanged / queuechanged}, pero con un objeto
 *   suyo dentro ({@link MusicBean}): Android no podía abrirlo y StradaOS perdía el aviso. Solo se colaba el primero, el
 *   que manda al arrancar sin nada sonando, que lleva ese objeto vacío: de ahí «2. Regálame una noche (1).mp3 — null».
 * - Mientras suena, cada segundo manda {@code com.nwd.ACTION_REFRESH_WIDGETPLAYTIME} con el tiempo y la duración (ms).
 * - Con {@code action_refresh_music_widget_data} vuelve a avisar la canción de ahora.
 * - Los botones del widget de fábrica van al receptor {@code SLMusicWidegtButtonReveiver} con la acción
 *   {@code com.nwd.action.music.on_widget_button_click} y extra_button: 0 = siguiente, 1 = anterior, 2 = play/pausa.
 *   Ese receptor pasa el sonido de la pantalla a la música y arranca el servicio si hace falta.
 */
public final class NwdMusic {
    static final String PKG = "com.nwd.android.music.ui";
    /** Revisión del soporte (se ve en el diagnóstico): para saber qué Prueba tiene instalada el usuario. */
    static final String REV = "NWD 2.56.1 r1";
    /** Origen de la pista en Main.showTrack: solo existe en pantallas con esta app. */
    static final String ORIGIN = "nwdm";
    static final String TIME = "com.nwd.ACTION_REFRESH_WIDGETPLAYTIME";
    static final String DIED = "com.nwd.action.MEDIA_SERVICE_DIED";
    private static final String ASK = "action_refresh_music_widget_data";
    private static final String BTN_CLS = "com.visualframe.nwdmusic.SLMusicWidegtButtonReveiver";
    private static final String BTN = "com.nwd.action.music.on_widget_button_click";

    /** Está la app de música de esa pantalla (lo mira también MusicBean, que está en otro paquete). */
    public static volatile boolean present;
    /** Solo para la regresión (gancho «nwd-musica:0»): como antes de la 2.56.1, para ver el «antes». */
    static boolean testOff;

    // lo último que dijo la app
    private static String raw, waiting, artist, album, path, tagTitle, tagArtist, tagAlbum;
    private static Bitmap art;
    private static boolean playing;
    private static long durMs = -1, posMs = -1, posAt, tickAt, askedAt;

    // para el diagnóstico
    static int got, ticks, sent;
    static long gotAt;
    static String bad, file = "—";

    private NwdMusic() { }

    static boolean check(Context c) {
        boolean p = false;
        if (!testOff) try { c.getPackageManager().getPackageInfo(PKG, 0); p = true; } catch (Throwable ignored) { }
        present = p;
        return p;
    }

    /** Suena ahora mismo (la app manda el tiempo cada segundo solo mientras suena). */
    static boolean sounding() {
        return present && playing && SystemClock.elapsedRealtime() - tickAt < 2500;
    }

    /** ¿Es un aviso de canción de esta app? (otros reproductores usan las mismas acciones, sin estos datos) */
    static boolean mine(String a, Bundle x) {
        if (!present || a == null || !a.startsWith("com.android.music.") || x == null) return false;
        try {
            return x.containsKey("cur_index") && x.containsKey("playmode");
        } catch (RuntimeException e) {
            bad = e.getClass().getSimpleName();   // otra versión de la app con otros datos: se ignora, como antes
            throw e;
        }
    }

    /** Aviso de canción o de estado. Devuelve qué mostrar, o null si no hay nada que cambiar. */
    static NowPlaying.Track onSong(Bundle x) {
        got++;
        gotAt = SystemClock.elapsedRealtime();
        Object o = x.get("id");
        MusicBean b = o instanceof MusicBean ? (MusicBean) o : null;
        String t = text(x.get("track"));
        if (t == null && b != null) t = text(b.title) != null ? text(b.title) : text(b.displayName);
        boolean on = x.getBoolean("playing", false);
        // entre canción y canción avisa sin el objeto ni el artista: se espera el aviso completo, que llega enseguida
        // (si no llegara, onTime usa este título)
        if (on && b == null) { tickAt = gotAt; waiting = t; return null; }
        waiting = null;
        if (t == null) {
            if (on) return null;
            forget();
            return clear();
        }
        String p = b != null ? b.data : null;
        if (!t.equals(raw) || (p != null && !p.equals(path))) {
            forget();
            raw = t;
            path = p;
        }
        if (text(x.get("artist")) != null) artist = text(x.get("artist"));
        else if (b != null && text(b.artist) != null) artist = text(b.artist);
        if (text(x.get("album")) != null) album = text(x.get("album"));
        if (b != null && durMs <= 0) try { durMs = Long.parseLong(b.duration.trim()); } catch (Throwable ignored) { }
        if (playing && !on) posMs = pos();
        playing = on;
        posAt = gotAt;
        if (on) tickAt = gotAt;
        return track();
    }

    /** Aviso de tiempo: solo llega mientras suena. */
    static NowPlaying.Track onTime(Bundle x) {
        ticks++;
        long now = SystemClock.elapsedRealtime();
        tickAt = now;
        long p = x.getLong("extra_widgetcurtime", -1), d = x.getLong("extra_widgettotaltime", -1);
        if (p >= 0) { posMs = p; posAt = now; }
        if (d > 0) durMs = d;
        if (waiting != null && !waiting.equals(raw)) {
            String w = waiting;
            long po = posMs, du = durMs;
            forget();
            raw = w;
            posMs = po;
            durMs = du;
        }
        playing = true;
        return raw == null ? null : track();
    }

    /** Pasaron varios segundos sin tiempo: la app se cerró o la detuvo el equipo sin avisar. */
    static NowPlaying.Track onQuiet() {
        if (!playing || SystemClock.elapsedRealtime() - tickAt < 3800) return null;
        posMs = pos();
        playing = false;
        return raw == null ? null : track();
    }

    static NowPlaying.Track onDied() {
        forget();
        return clear();
    }

    private static void forget() {
        raw = waiting = reading = artist = album = path = tagTitle = tagArtist = tagAlbum = null;
        art = null;
        durMs = posMs = -1;
        playing = false;
        file = "—";
    }

    private static NowPlaying.Track clear() {
        NowPlaying.Track t = new NowPlaying.Track();
        t.origin = ORIGIN;
        t.clear = true;
        t.playing = false;
        return t;
    }

    private static long pos() {
        if (posMs < 0) return -1;
        long p = playing ? posMs + Math.min(2000, SystemClock.elapsedRealtime() - posAt) : posMs;
        return durMs > 0 ? Math.min(p, durMs) : p;
    }

    static NowPlaying.Track track() {
        NowPlaying.Track t = new NowPlaying.Track();
        t.origin = ORIGIN;
        t.source = "Music";
        t.title = tagTitle != null && isFileName(raw) ? tagTitle : clean(raw);
        t.artist = artist != null ? artist : tagArtist;
        t.album = album != null ? album : tagAlbum;
        t.playing = playing;
        if (durMs > 0) t.durationMs = durMs;
        t.positionMs = pos();
        if (art != null) { t.art = art; t.artSet = true; }
        return t;
    }

    /** Texto con contenido; «<unknown>» es lo que pone Android cuando el archivo no trae el dato. */
    private static String text(Object o) {
        if (!(o instanceof String)) return null;
        String s = ((String) o).trim();
        return s.length() == 0 || "<unknown>".equalsIgnoreCase(s) || "unknown".equalsIgnoreCase(s) ? null : s;
    }

    private static boolean isFileName(String s) {
        return s != null && s.toLowerCase(java.util.Locale.US).matches(".+\\.(mp3|flac|wav|m4a|aac|ogg|opus|wma|ape|amr|mid)");
    }

    /** Sin etiquetas, la app pone el nombre del archivo: se quita la extensión. */
    static String clean(String s) {
        return isFileName(s) ? s.substring(0, s.lastIndexOf('.')).trim() : s;
    }

    // ── etiquetas y carátula que trae el archivo (en otro hilo; sin permiso de almacenamiento, no se leen) ──
    private static String reading;

    /** El archivo de la canción de ahora, si todavía no se ha leído; null = nada que leer. */
    static String toRead() {
        if (path == null || path.equals(reading)) return null;
        reading = path;
        return path;
    }

    static final class Tags { String title, artist, album, note; Bitmap art; }

    static Tags read(String p) {
        Tags r = new Tags();
        MediaMetadataRetriever m = new MediaMetadataRetriever();
        try {
            m.setDataSource(p);
            r.title = text(m.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE));
            r.artist = text(m.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST));
            r.album = text(m.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ALBUM));
            byte[] b = m.getEmbeddedPicture();
            if (b != null) {
                BitmapFactory.Options op = new BitmapFactory.Options();
                op.inJustDecodeBounds = true;
                BitmapFactory.decodeByteArray(b, 0, b.length, op);
                int s = 1;
                while (Math.max(op.outWidth, op.outHeight) / (s * 2) >= 500) s *= 2;
                op = new BitmapFactory.Options();
                op.inSampleSize = s;
                r.art = BitmapFactory.decodeByteArray(b, 0, b.length, op);
            }
            r.note = r.art != null ? "with cover art" : "no cover art";
        } catch (Throwable e) {
            r.note = "no se pudo leer (" + e.getClass().getSimpleName() + ")";
        }
        try { m.release(); } catch (Throwable ignored) { }
        return r;
    }

    /** Llegó lo del archivo «p»: si sigue siendo la canción de ahora, devuelve qué mostrar. */
    static NowPlaying.Track onTags(String p, Tags r) {
        if (!p.equals(path) || raw == null) return null;
        tagTitle = r.title;
        tagArtist = r.artist;
        tagAlbum = r.album;
        art = r.art;
        file = r.note;
        return track();
    }

    // ── pedidos a la app ──

    /** Le pide la canción de ahora (si la app no está corriendo no responde). Como máximo cada 10 s. */
    static void ask(Context c) {
        long now = SystemClock.elapsedRealtime();
        if (!present || (askedAt != 0 && now - askedAt < 10000)) return;
        askedAt = now;
        try {
            Intent i = new Intent(ASK);
            i.setPackage(PKG);
            c.sendBroadcast(i);
        } catch (Throwable ignored) { }
    }

    static boolean known() { return raw != null; }

    /** which: 1 siguiente, -1 anterior, 0 play/pausa. Igual que el widget de música de fábrica. */
    static boolean command(Context c, int which) {
        if (!present) return false;
        try {
            Intent i = new Intent(BTN);
            i.setComponent(new ComponentName(PKG, BTN_CLS));
            i.putExtra("extra_button", which > 0 ? 0 : which < 0 ? 1 : 2);
            i.addFlags(Intent.FLAG_RECEIVER_FOREGROUND | Intent.FLAG_INCLUDE_STOPPED_PACKAGES);
            c.sendBroadcast(i);
            sent++;
            BtBridge.log("NWD: button " + (which > 0 ? "next" : which < 0 ? "previous" : "play/pause") + " to factory music");
            return true;
        } catch (Throwable e) {
            BtBridge.log("NWD: error " + e.getClass().getSimpleName());
            return false;
        }
    }

    /** Líneas del diagnóstico; vacío si no es esa pantalla. */
    static String report() {
        if (!present) return "";
        return "\nNWD factory music: " + (got == 0 ? "no events"
            : got + " events, last " + ((SystemClock.elapsedRealtime() - gotAt) / 1000) + " s ago: \"" + raw + "\" — " + artist)
            + "\n  avisos de tiempo: " + ticks + " · botones enviados: " + sent + " · archivo: " + file
            + (bad != null ? "\n  avisos que no se pudieron leer: " + bad : "")
            + "\n  Crux " + REV;
    }
}
