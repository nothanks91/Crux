package com.crux.launcher;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.os.IBinder;
import android.os.Parcel;
import android.os.SystemClock;

/**
 * 2.55.1 (#157, Vardarts: Allwinner T3 P1 «K2001Q_JYT», Android 10, Hyundai Tucson 2013): botones del Bluetooth de fábrica
 * NWD. SOPORTE A UNA PANTALLA: solo actúa si están las DOS apps de esa pantalla, el servicio Bluetooth {@code com.bt.bc03}
 * y la app «Musica BT» {@code com.nwd.bt.music}, y la canción que se muestra llegó por el Bluetooth NWD
 * ({@code com.bt.ACTION_AVRCP_MUSIC_ID3}). En cualquier otra pantalla los botones siguen exactamente igual.
 *
 * Cómo lo hace la propia «Musica BT» (decompilada a pedido de Andrés, 20 dic. 2026, de la exportación del #157:
 * com.nwd.bt.music 1.1.0.2 y com.bt.bc03 BTService 2.2.1): se conecta al servicio {@code com.bt.bc03.BTService} con la
 * acción {@code com.bt.ACTION_START_SERVICE} (interfaz {@code com.bt.BTFeature}) y llama a playControl (transacción 23)
 * con 0 = play/pausa, 2 = siguiente, 3 = anterior. El servicio no pide permisos. Sin esto, StradaOS mandaba la tecla
 * multimedia y en esa pantalla nadie la recibe (no hay sesión multimedia ni receptor de teclas).
 */
final class NwdBt {
    static final String SVC_PKG = "com.bt.bc03", SVC_CLS = "com.bt.bc03.BTService";
    static final String MUSIC_PKG = "com.nwd.bt.music";
    private static final String ACTION = "com.bt.ACTION_START_SERVICE";
    private static final String IFACE = "com.bt.BTFeature";
    private static final int TX_PLAY_CONTROL = 23;

    /** Solo para la regresión (gancho «nwd-botones:0»): como antes de la 2.55.1, para ver el «antes». */
    static boolean testOff;

    /** Para el diagnóstico. */
    static String state = "not connected";

    private static Boolean present;
    private static long checkedAt;
    private static IBinder binder;
    private static boolean binding;
    /** Botón tocado mientras se conectaba (la primera vez): se manda al conectar. */
    private static int pending = Integer.MIN_VALUE;
    private static long pendingAt;

    private NwdBt() { }

    /** Las dos apps de esa pantalla están instaladas (se revisa cada 30 s como máximo). */
    static boolean check(Context c) {
        long now = SystemClock.elapsedRealtime();
        if (present != null && now - checkedAt < 30000) return present;
        checkedAt = now;
        boolean p;
        try {
            c.getPackageManager().getPackageInfo(SVC_PKG, 0);
            c.getPackageManager().getPackageInfo(MUSIC_PKG, 0);
            p = true;
        } catch (Throwable e) { p = false; }
        present = p;
        return p;
    }

    static void bind(Context c) {
        if (binding || binder != null) return;
        binding = true;
        try {
            Intent i = new Intent(ACTION);
            i.setClassName(SVC_PKG, SVC_CLS);
            if (!c.getApplicationContext().bindService(i, conn, Context.BIND_AUTO_CREATE)) { state = "not available"; binding = false; }
        } catch (Throwable e) {
            state = "no permission";
            binding = false;
        }
    }

    private static final ServiceConnection conn = new ServiceConnection() {
        public void onServiceConnected(ComponentName n, IBinder s) {
            binder = s;
            binding = false;
            state = "connected";
            int w = pending;
            pending = Integer.MIN_VALUE;
            if (w != Integer.MIN_VALUE && SystemClock.elapsedRealtime() - pendingAt < 4000) send(w);
        }
        public void onServiceDisconnected(ComponentName n) { binder = null; binding = false; state = "disconnected"; }
    };

    /**
     * which: 1 siguiente, -1 anterior, 0 play/pausa. Solo en esa pantalla y con la canción del Bluetooth NWD.
     * false = no aplica o no se pudo (sigue lo de siempre: la tecla multimedia).
     */
    static boolean command(Context c, int which) {
        if (testOff || !NowPlaying.nwdOn || !check(c)) return false;
        IBinder b = binder;
        if (b == null || !b.isBinderAlive()) {
            binder = null;
            pending = which;
            pendingAt = SystemClock.elapsedRealtime();
            bind(c);
            // si no se puede conectar, la tecla de siempre
            return binding || binder != null;
        }
        return send(which);
    }

    private static boolean send(int which) {
        IBinder b = binder;
        if (b == null) return false;
        Parcel d = Parcel.obtain(), r = Parcel.obtain();
        try {
            d.writeInterfaceToken(IFACE);
            d.writeInt(which > 0 ? 2 : which < 0 ? 3 : 0);
            b.transact(TX_PLAY_CONTROL, d, r, 0);
            r.readException();
            BtBridge.log("NWD: button " + (which > 0 ? "next" : which < 0 ? "previous" : "play/pause") + " via unit service");
            return true;
        } catch (Throwable e) {
            state = "error " + e.getClass().getSimpleName();
            return false;
        } finally {
            d.recycle();
            r.recycle();
        }
    }

    /** Línea extra del diagnóstico; vacía si no es esa pantalla. */
    static String report(Context c) {
        if (!check(c)) return "";
        return "\n  botones por el servicio del equipo: " + state;
    }
}
