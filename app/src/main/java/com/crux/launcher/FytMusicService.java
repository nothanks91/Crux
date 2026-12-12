package com.crux.launcher;

import android.app.Notification;
import android.app.Service;
import android.content.Intent;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;

/**
 * 2.49 (#127, #128): la música USB/tarjeta de las pantallas FYT ({@code com.syu.music}) no llena su sesión multimedia,
 * pero le avisa al launcher de la pantalla arrancando un servicio suyo con la acción {@code com.fyt.launcher.music}
 * (decompilada de com.syu.music 190043002): title, play_artist, play_album, play_cur y play_total (ms), play_state
 * (boolean), play_path. Este es ese servicio: le pasa los datos a {@link NowPlaying#fromFytMusic} y se cierra.
 *
 * Si Crux está detrás, Android 8+ no deja arrancar el servicio normal y com.syu.music usa startForegroundService:
 * entonces hay que ponerse en primer plano en menos de 5 s o Android cierra Crux. Por eso, con Crux detrás se
 * muestra una notificación silenciosa mientras lleguen avisos y se quita 4 s después del último.
 * Solo en la versión de GitHub (el manifiesto de Play no lo declara). Solo lo arranca com.syu.music.
 */
public class FytMusicService extends Service {
    private static final int ID = 7312;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private boolean fg;

    private final Runnable done = new Runnable() { public void run() {
        if (fg) { try { stopForeground(true); } catch (Throwable ignored) { } fg = false; }
        stopSelf();
    }};

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        if (Build.VERSION.SDK_INT >= 26 && !Main.isFront()) {
            try {
                Notification n = FgNote.build(this, "Crux", I18n.t("Música de la pantalla"));
                startForeground(ID, n);
                fg = true;
            } catch (Throwable e) { Guard.log("FYT música: " + e); }
        }
        try {
            String a = intent != null ? intent.getAction() : null;
            if ("com.fyt.launcher.music".equals(a)) NowPlaying.fromFytMusic(intent.getExtras());
            else if ("com.syu.widget.BtavService".equals(a)) { FytBt.fromWidget(intent.getExtras()); NowPlaying.fytBtChanged(); }
        } catch (Throwable e) { Guard.log("FYT música: " + e); }
        ui.removeCallbacks(done);
        ui.postDelayed(done, fg ? 4000 : 500);
        return START_NOT_STICKY;
    }

    @Override public void onDestroy() {
        ui.removeCallbacks(done);
        super.onDestroy();
    }

    @Override public IBinder onBind(Intent intent) { return null; }
}
