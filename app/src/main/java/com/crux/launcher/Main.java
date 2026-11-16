package com.crux.launcher;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.location.Location;
import android.location.LocationListener;
import android.location.LocationManager;
import android.media.AudioManager;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.SystemClock;
import android.provider.Settings;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.widget.AdapterView;
import android.widget.BaseAdapter;
import android.widget.FrameLayout;
import android.widget.GridView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Collections;
import java.util.Comparator;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;

public class Main extends Activity {

    static int RED = 0xFFFE3211;   // color de acento (configurable)
    static int BG = 0xFF15171C;
    static int CARD = 0xFF1E2128;
    static int INNER = 0xFF262A33;
    static int BTN = 0xFF2A2E37;
    static int DOCK = 0xFF0D0E11;
    static int TEXT = 0xFFF2F3F5;
    static int MUTED = 0xFF8B9099;
    static int SOFT = 0xFFC5C8CE;
    static int CIRCLE = 0xFF23262E;
    static int ICON = 0xFFFFFFFF;
    static boolean LIGHT;
    static int RED_DARK = 0xFF2A1416;

    static final String PKG_HUR = "com.andrerinas.headunitrevived";
    static final String PKG_WEB = "org.bromite.bromite";
    static final String ASSET_HUR = "apps/headunit-revived.apk";

    static final Locale ES = Locale.US;

    // ranuras configurables: id, nombre, palabras clave en el nombre de la app, palabras clave en el paquete
    static final String[][] SLOTS = {
        {"radio", "Radio", "radio|fm|收音", "radio|fm"},
        {"bt", "Bluetooth", "bluetooth|bt|teléfono|telefono|phone", "bluetooth|.bt|btphone|btmusic"},
        {"cam", "Camera", "cámara|camara|camera|avin|reversa|dvr", "avin|camera|dvr|backcar|reverse"},
        {"files", "Files", "archivo|explorador|gestor|file|files", "filemanager|fileexplorer|documentsui|file"},
        {"settings", "Settings", "", ""},
    };
    static final String[] SLOT_ICONS = {"radio", "bluetooth", "photo_camera", "folder", "settings"};

    private SharedPreferences prefs;
    private final Handler h = new Handler();
    private final List<ResolveInfo> apps = new ArrayList<ResolveInfo>();
    private final HashMap<String, Bitmap> iconCache = new HashMap<String, Bitmap>();

    private FrameLayout root;
    private FrameLayout board;
    private FrameLayout drawer;
    private float s = 1f;
    private int builtW, builtH;
    /** Ancho extra (en unidades de 1024x600) en pantallas más anchas. */
    private float ex;
    // ── diseño del inicio (Bloque 2) ──
    /** Ancho de la barra lateral de botones (modo «Lateral»). */
    static final float RAIL = 96;
    private boolean sideDock, compactDock, playerLeft, showCar, showMap, railLeft, dockLabels, showPlayer, carSpeed, oilHome, noDock;
    private int dockCount = 7;
    /** Tamaño de la letra (2.19, Tinoyevski #18): multiplica todos los textos. 1 = el de siempre. */
    static float FONT = 1f;
    /** x donde empieza el área de tarjetas (con la barra lateral a la izquierda), alto de las tarjetas y arriba del dock. */
    private float ox, cardH = 380, dockTop = 456, boardH = 600;
    /**
     * Diseño vertical (2.21, issue #17): pantallas en retrato tipo Tesla. El lienzo mide 720 de ancho y el alto que
     * tenga la pantalla: arriba el mapa grande, debajo la tarjeta del vehículo y el reproductor, y abajo la barra.
     * En horizontal mapY = rowY = 64 y mapH = cardH, o sea, todo queda como siempre.
     */
    private boolean vertical;
    private float mapY = 64, mapH = 380, rowY = 64;
    /** Vertical con solo la tarjeta del vehículo: flota sobre una esquina del mapa y los botones del mapa le dejan sitio. */
    private float insL, insR;
    private View carCard;
    /** Columnas: x de la tarjeta del vehículo, del mapa y del reproductor, y anchos del mapa y del reproductor. */
    private float carX = 16, mapX = 328, mapW = 420, audX = 760, audW = 248;
    private TextView topSpeedTv, topOilTv;
    private Gauge carGauge, mapGauge;
    private View mapGaugeBox;   // velocímetro del mapa en una esquina de abajo: baja junto con el panel
    private ImageView wifiIc, btIc;
    /** Reproductor vertical (tarjeta alta, p. ej. con la barra lateral): carátula y botones más grandes. */
    private boolean tallPlayer;
    /** Escala de 1024x600 para Ajustes, el cajón y sus ventanas: con la barra lateral el inicio se agranda, pero
     *  esas pantallas deben conservar su tamaño (en un S23 con barra lateral Ajustes quedaba cortado arriba). */
    private float uiS = 1f;
    static final int[] SIM_W = {0, 1024, 1280, 1920, 2000, 1280, 768, 1080};
    static final int[] SIM_H = {0, 600, 720, 720, 1200, 480, 1024, 1920};

    private TextView weatherTv, weatherCityTv;
    private ImageView weatherIc;
    private LinearLayout weatherBox;
    private double wLat = Double.NaN, wLon = Double.NaN;
    private long weatherAt;
    private Weather.Now weatherNow;
    private LinearLayout panelWx, panelWxHours;
    private ImageView panelWxIc;
    private TextView panelWxTemp, panelWxDesc, panelWxHiLo;
    private FrameLayout settingsView;
    private int settingsCat = -1;
    private TextView timeTv, dateTv, greetTv, speedTv, gpsTv, aaBtnTv, aaSubTv, trackTv, artistTv, carTv, chipTv;
    private NowPlaying nowPlaying;
    private Boolean playingState;
    private TextView sourceTv, timePosTv, mapTagTv, cpSubTv;
    private View mapTagBox, navSearchBtn, navHud, navLaneBox, topNavPill;
    private Nav.ManeuverView navTurnIc, topNavIc;
    private Nav.LaneStripView navLaneView;
    private TextView navDistTv, navStepTv, navEtaTv, speedSignTv, camBadgeTv, topNavDistTv;
    private TextView topPrayerTv, afnonPrayerTv, afnonCountdownTv, afnonHijriTv, afnonBadgeTv, afnonQiblaTv, afnonSpeedTv;
    private Prayer.MihrabView afnonMihrab;
    private Prayer.QiblaCompassView afnonQiblaView;
    private int prayerAlertTick;
    private boolean autoDuaSafarDone;
    private float curHeadingDeg = Float.NaN;
    private final List<Nav.Place> pendingStops = new ArrayList<Nav.Place>();
    private LiveMapView liveMap;
    private MediaWatcher mediaWatcher;
    private boolean askedPerms;
    static final int SDK = android.os.Build.VERSION.SDK_INT;
    private PlayerArt playerArt;
    // estado de la pista
    private String curTitle, curArtist, curSource;
    private Bitmap curArt;
    private long durMs = -1, posBaseMs = 0, posBaseAt = 0;
    private boolean posKnown;
    private String curOrigin;
    private BtBridge bt;
    private View gpsDot;
    private ImageView playIc;

    private LocationManager lm;
    private long lastFix, lastFixAny, gpsStartAt;
    private boolean installing;

    // ───────────────────────── ciclo de vida ─────────────────────────

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        Guard.install(this);
        Guard.startWatchdog();
        requestWindowFeature(Window.FEATURE_NO_TITLE);
        getWindow().setFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN, WindowManager.LayoutParams.FLAG_FULLSCREEN);
        getWindow().setBackgroundDrawable(new ColorDrawable(BG));
        prefs = getSharedPreferences("launcher", MODE_PRIVATE);
        I18n.init(this, prefs);
        LiveMapView.headingUp = prefs.getBoolean("map_heading", false);
        lm = (LocationManager) getSystemService(LOCATION_SERVICE);
        if (getPackageName().endsWith(".debug") && getIntent() != null && "saltar".equals(getIntent().getStringExtra("prueba")))
            prefs.edit().putBoolean("setup_done", true).apply();
        migrateOrSetup();
        testHook(getIntent());
        applyTheme();
        applyAccent();

        root = new FrameLayout(this) {
            @Override
            protected void onSizeChanged(int w, int hh, int ow, int oh) {
                super.onSizeChanged(w, hh, ow, oh);
                if (w > 0 && hh > 0 && (w != builtW || hh != builtH)) {
                    builtW = w;
                    builtH = hh;
                    sizeStorm(w, hh);
                    final int fw = w, fh = hh;
                    post(new Runnable() { public void run() { build(fw, fh); } });
                }
            }
        };
        root.setBackgroundColor(BG);
        setContentView(root);
        try {
            Location ll = lm.getLastKnownLocation(LocationManager.GPS_PROVIDER);
            if (ll == null) ll = lm.getLastKnownLocation(LocationManager.NETWORK_PROVIDER);
            if (ll != null) { wLat = ll.getLatitude(); wLon = ll.getLongitude(); }
        } catch (Throwable ignored) { }
        loadApps();
        startOdo();
        if ("internal".equals(prefs.getString("nav_app", null)) && Nav.restore(this)) LiveMapView.headingUp = true;
        // mapa sin conexión: aviso al terminar la descarga y, si quedó a medias (se apagó el carro), continuarla
        MapDownload.onFinish = new Runnable() { public void run() { onMapDownloadFinished(); } };
        if (MapDownload.paused(this) && !prefs.getBoolean("map_dl_user_paused", false)) {
            h.postDelayed(new Runnable() { public void run() { if (!isFinishing()) MapDownload.resume(Main.this); } }, 20000);
        }

        IntentFilter f = new IntentFilter();
        f.addAction(Intent.ACTION_PACKAGE_ADDED);
        f.addAction(Intent.ACTION_PACKAGE_REMOVED);
        f.addAction(Intent.ACTION_PACKAGE_CHANGED);
        f.addDataScheme("package");
        registerReceiver(pkgReceiver, f);
        IntentFilter t = new IntentFilter(Intent.ACTION_TIME_TICK);
        t.addAction(Intent.ACTION_TIME_CHANGED);
        t.addAction(Intent.ACTION_TIMEZONE_CHANGED);
        registerReceiver(timeReceiver, t);
        try {
            registerReceiver(usbReceiver, new IntentFilter("android.hardware.usb.action.USB_DEVICE_ATTACHED"));
        } catch (Throwable ignored) { }
        try {
            registerReceiver(usbOffReceiver, new IntentFilter("android.hardware.usb.action.USB_DEVICE_DETACHED"));
        } catch (Throwable ignored) { }
        nowPlaying = new NowPlaying(this, new NowPlaying.Listener() {
            public void onTrack(NowPlaying.Track t) { showTrack(t); }
        });
        try { nowPlaying.start(); } catch (Throwable ignored) { }
        NotifArt.listener = new NotifArt.Listener() {
            public void onAaNotification(final Bitmap art, final java.util.List<String> texts) {
                h.post(new Runnable() { public void run() { applyAaNotif(art, texts); } });
            }
        };
        if (SDK >= 21) {
            try {
                mediaWatcher = new MediaWatcher(this, new NowPlaying.Listener() {
                    public void onTrack(final NowPlaying.Track t) {
                        h.post(new Runnable() { public void run() { showTrack(t); } });
                    }
                });
                mediaWatcher.start();
            } catch (Throwable e) { mediaWatcher = null; }
        }
        bt = new BtBridge(this, new BtBridge.Listener() {
            public void onBtState(NowPlaying.Track t) { showTrack(t); }
        });
        clwBt = BtBridge.available(this);
        prefs.registerOnSharedPreferenceChangeListener(backupWatch);
        try {
            IntentFilter sf = new IntentFilter(Intent.ACTION_SCREEN_OFF);
            sf.addAction(Intent.ACTION_SCREEN_ON);
            sf.addAction(Intent.ACTION_POWER_DISCONNECTED);
            registerReceiver(screenReceiver, sf);
        } catch (Throwable ignored) { }
        maybeBootApp();
        bt.onPhoneStarted = new Runnable() { public void run() { onPhoneStartedBt(); } };
        bt.onLost = new Runnable() { public void run() { btRouted = false; } };
        h.postDelayed(btTicker, 3000);
        try {
            IntentFilter bf = new IntentFilter("android.bluetooth.device.action.ACL_CONNECTED");
            bf.addAction("android.bluetooth.a2dp-sink.profile.action.CONNECTION_STATE_CHANGED");
            registerReceiver(btConnReceiver, bf);
        } catch (Throwable ignored) { }
        FaithRadio.setListener(new QuranRadio.Listener() {
            public void onStateChanged() { renderTrack(); }
        });
    }

    // ───────────────────────── audio Bluetooth ─────────────────────────

    private boolean clwBt;
    /** true cuando «Audio Bluetooth» fue la última app de fuente al frente (el sistema le dio el sonido). */
    private boolean btRouted;
    private long lastBtConnect, lastBtOpen;
    /** Apps de fuente de fábrica: si pasan al frente, el sonido deja de ser Bluetooth. */
    static final String[] OTHER_SOURCES = {"com.clw.fmam", "com.clw.aux", "com.clw.dvd", "com.clw.video",
        "com.autochips.dvdplayer", "com.autochips.ipodplayer", "com.android.music", "com.clw.music", "com.clw.media"};

    /** Pantallas Clinkway: StradaOS pasa el sonido a Bluetooth cuando el celular empieza a sonar. */
    private boolean btAutoOn() {
        return clwBt && prefs.getBoolean("bt_auto3", false);
    }

    private final long startedAt = SystemClock.elapsedRealtime();

    /** Paquete de la app que está al frente (Android 4.x; en versiones nuevas puede venir vacío). */
    private String topPackage() {
        try {
            android.app.ActivityManager am = (android.app.ActivityManager) getSystemService(ACTIVITY_SERVICE);
            List<android.app.ActivityManager.RunningTaskInfo> t = am.getRunningTasks(1);
            if (t != null && !t.isEmpty() && t.get(0).topActivity != null) return t.get(0).topActivity.getPackageName();
        } catch (Throwable ignored) { }
        return null;
    }

    /** Sigue qué app de fuente estuvo al frente por última vez. */
    private void trackSource() {
        String top = topPackage();
        if (top == null) return;
        if (top.equals(BtBridge.PKG)) btRouted = true;
        else for (String p : OTHER_SOURCES) if (p.equals(top)) { if (btRouted) BtBridge.log("another source in front: " + top); btRouted = false; }
    }

    /** El celular empezó a sonar por Bluetooth. */
    private void onPhoneStartedBt() {
        if (!btAutoOn()) return;
        if (SystemClock.elapsedRealtime() - startedAt < 60000) { BtBridge.log("not switched: Crux has just started"); return; }
        String top = topPackage();
        if (top != null && (top.contains("btphone") || top.contains("dialer") || top.contains("incallui"))) { BtBridge.log("not switched: call in progress"); return; }
        if ("Android Auto".equals(curSource) && aaRunning()) { BtBridge.log("not switched: Android Auto has the sound"); return; }
        trackSource();
        if (btRouted) { BtBridge.log("the sound is already on Bluetooth"); return; }
        openBtAudioApp(false);
    }

    /** Otras pantallas: al conectar el celular, abre un momento la app de música Bluetooth y vuelve. */
    private final BroadcastReceiver btConnReceiver = new BroadcastReceiver() {
        public void onReceive(Context c, Intent i) {
            String a = i.getAction();
            if (a != null && a.contains("CONNECTION_STATE_CHANGED")) {
                int st = -1;
                try { st = i.getIntExtra("android.bluetooth.profile.extra.STATE", -1); } catch (Throwable ignored) { }
                if (st != 2) return; // 2 = conectado
            }
            BtBridge.log("phone connected over Bluetooth");
            if (clwBt) { if (bt != null && btAutoOn()) bt.connect(); return; }
            if (!prefs.getBoolean("bt_open_connect", false)) return;
            long now = SystemClock.elapsedRealtime();
            if (now - lastBtConnect < 20000) return;
            lastBtConnect = now;
            h.postDelayed(new Runnable() { public void run() { openBtAudioApp(false); } }, 4000);
        }
    };

    /** App de música Bluetooth de esta pantalla (la elegida o la que se detecta por el nombre). */
    private ComponentName btMusicApp() {
        String c = prefs.getString("btaudio", null);
        if (c != null) return ComponentName.unflattenFromString(c);
        ResolveInfo r = find("audio bluetooth|música bluetooth|musica bluetooth|bt music|bluetooth music|música bt|musica bt|a2dp",
                "btmusic|bt.music|bt_music|btaudio|a2dp|bluetoothmusic|music.bt");
        return r == null ? null : new ComponentName(r.activityInfo.packageName, r.activityInfo.name);
    }

    /** Abre la app de música Bluetooth un instante (para que tome el sonido) y regresa a donde estaba el usuario. */
    private void openBtAudioApp(boolean manual) {
        final String top = topPackage();
        if (!manual) {
            long now = SystemClock.elapsedRealtime();
            if (now - lastBtOpen < 15000) return;
            if (top != null && (top.contains("backcar") || top.contains("avin") || top.contains("camera") || top.contains("dvr"))) {
                BtBridge.log("BT app not opened: reverse camera in front"); return;
            }
            if (top == null && !hasWindowFocus()) { BtBridge.log("BT app not opened: can't tell which app is in front"); return; }
            if (settingsView != null && hasWindowFocus()) { BtBridge.log("BT app not opened: settings are open"); return; }
            lastBtOpen = now;
        }
        // tarea a la que se vuelve después (otra app, por ejemplo Waze), o StradaOS
        int backTask = -1;
        try {
            android.app.ActivityManager am = (android.app.ActivityManager) getSystemService(ACTIVITY_SERVICE);
            List<android.app.ActivityManager.RunningTaskInfo> t = am.getRunningTasks(1);
            if (top != null && !top.equals(getPackageName()) && !top.equals(BtBridge.PKG) && t != null && !t.isEmpty()) backTask = t.get(0).id;
        } catch (Throwable ignored) { }
        final int back = backTask;
        ComponentName cn = btMusicApp();
        if (cn == null) {
            if (manual) { toast("First choose the Bluetooth music app"); pickFor("btaudio", "Bluetooth music"); }
            return;
        }
        try {
            Intent i = new Intent(Intent.ACTION_MAIN);
            i.addCategory(Intent.CATEGORY_LAUNCHER);
            i.setComponent(cn);
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED);
            startActivity(i);
            btRouted = true;
            BtBridge.activations++;
            BtBridge.log("opened " + cn.getPackageName() + " to take the sound" + (back >= 0 ? " (then back to " + top + ")" : ""));
        } catch (Throwable e) {
            if (manual) toast("Couldn't open the app");
            return;
        }
        h.postDelayed(new Runnable() { public void run() {
            // si el usuario ya cambió de app, no lo movemos
            String now = topPackage();
            if (now != null && !now.equals(BtBridge.PKG) && !now.equals(btMusicApp() != null ? btMusicApp().getPackageName() : "")) {
                BtBridge.log("didn't return: the user opened " + now); return;
            }
            try {
                if (back >= 0) {
                    ((android.app.ActivityManager) getSystemService(ACTIVITY_SERVICE)).moveTaskToFront(back, 0);
                    return;
                }
            } catch (Throwable ignored) { }
            try {
                startActivity(new Intent(Main.this, Main.class)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_REORDER_TO_FRONT));
            } catch (Throwable ignored) { }
        }}, prefs.getInt("bt_return_ms", clwBt ? 2000 : 2500));
    }

    @Override
    protected void onDestroy() {
        try { unregisterReceiver(screenReceiver); } catch (Throwable ignored) { }
        try { prefs.unregisterOnSharedPreferenceChangeListener(backupWatch); } catch (Throwable ignored) { }
        try { unregisterReceiver(pkgReceiver); } catch (Exception ignored) { }
        try { unregisterReceiver(timeReceiver); } catch (Exception ignored) { }
        try { nowPlaying.stop(); } catch (Throwable ignored) { }
        try { unregisterReceiver(usbReceiver); } catch (Throwable ignored) { }
        try { unregisterReceiver(usbOffReceiver); } catch (Throwable ignored) { }
        try { bt.disconnect(); } catch (Throwable ignored) { }
        try { unregisterReceiver(btConnReceiver); } catch (Throwable ignored) { }
        h.removeCallbacks(btTicker);
        h.removeCallbacks(aaWait);
        try { if (mediaWatcher != null) mediaWatcher.stop(); } catch (Throwable ignored) { }
        try { lm.removeUpdates(odoListener); } catch (Throwable ignored) { }
        odoRunning = false;
        if (odoPending > 0) prefs.edit().putFloat("odo_gps_m", prefs.getFloat("odo_gps_m", 0) + odoPending).apply();
        flushTripPrefs();
        saveParkedLocationNow();
        FaithRadio.setListener(null);
        FaithRadio.stop();
        Nav.shutdownTts();
        Guard.stopWatchdog();
        super.onDestroy();
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (homeFixing && SDK < 29) h.postDelayed(new Runnable() { public void run() { homeResult(); } }, 700);
        immersive();
        if (SDK >= 23 && !askedPerms) {
            askedPerms = true;
            try { Modern.ensurePermissions(this, 77); } catch (Throwable ignored) { }
        }
        if (mediaWatcher != null) mediaWatcher.start();
        guardUsb();
        maybeWeather();
        h.postDelayed(new Runnable() { public void run() { autoChecks(); } }, 4000);
        updateClock();
        refreshStates();
        startGps();
        h.postDelayed(ticker, 1000);
        h.removeCallbacks(progressTick);
        h.post(progressTick);
        applyAaNotif(NotifArt.lastArt, NotifArt.lastTexts);
    }

    /** Android 6+: respuesta a la solicitud de permisos. */
    public void onRequestPermissionsResult(int req, String[] perms, int[] res) {
        if (req == REQ_STORAGE_W) {   // con o sin permiso se sigue (sin él, el mapa se guarda en la carpeta de la app)
            h.post(new Runnable() { public void run() { chooseMapToDownload(""); } });
            return;
        }
        if (req == REQ_STORAGE) {
            if (res.length > 0 && res[0] == android.content.pm.PackageManager.PERMISSION_GRANTED) pickMapFile();
            else toast("Without storage permission, maps can't be searched");
            return;
        }
        if (req == REQ_BACKUP_W) { h.post(new Runnable() { public void run() { backupSave0(); } }); return; }   // con o sin permiso se sigue
        if (req == REQ_BACKUP_R) { h.post(new Runnable() { public void run() { backupRestore0(); } }); return; }
        if (req != 77 && req != 78) return;
        try { lm.removeUpdates(odoListener); } catch (Throwable ignored) { }
        odoRunning = false;
        startOdo();
        stopGps();
        startGps();
        seedLastLocation();
        updateMapTag();
    }

    @Override
    protected void onPause() {
        super.onPause();
        stopGps();
        h.removeCallbacks(ticker);
        h.removeCallbacks(progressTick);
        flushTripPrefs();
        saveParkedLocationNow();
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus) immersive();
    }

    /** Tema «Sistema»: la pantalla pasó a modo oscuro o claro (p. ej. al encender las luces): se cambia al instante. */
    @Override
    public void onConfigurationChanged(android.content.res.Configuration c) {
        super.onConfigurationChanged(c);
        try {
            if (prefs == null || !"system".equals(prefs.getString("theme", "dark")) || root == null) return;
            boolean was = LIGHT;
            applyTheme();
            if (was != LIGHT) { applyAccent(); rebuild(); }
        } catch (Throwable e) { Guard.log("System theme change: " + e); }
    }

    @Override
    protected void onNewIntent(Intent i) {
        super.onNewIntent(i);
        closeDrawer();
        testHook(i);
    }

    /**
     * Solo en la versión de prueba (paquete .debug): permite que las pruebas automáticas abran cada pantalla
     * sin tocar coordenadas. adb shell am start -n com.crux.launcher.debug/com.crux.launcher.Main --es prueba VALOR
     * VALOR: saltar (omite el asistente), inicio, ajustes:N, boton:N (menú del botón N), elegir:N (lista de apps del botón N),
     * cajon (todas las apps), musica (lista de música preferida), asistente, demo-barra (cambia los botones 3 y 4), idioma:es|en|pt|auto,
     * ultimo-aceite / ultimo-alto / unidad-aceite (recordatorio de aceite), ocultas / ocultar-demo / ocultar-limpiar (apps ocultas),
     * salir-fabrica (opens the stock launcher), desactivar (disables Crux; used by disable-launcher-test.yml),
     * diseno:izq|der|sinauto|conauto|normal|compacta|lateral|plegar|base (diseño del inicio), sim:5 (1280x480).
     */
    private void testHook(Intent i) {
        if (i == null || !getPackageName().endsWith(".debug")) return;
        final String v = i.getStringExtra("prueba");
        if (v == null) return;
        if ("saltar".equals(v)) {
            prefs.edit().putBoolean("setup_done", true).putBoolean("home_never", true).apply();
            try { if (wizardDlg != null) wizardDlg.dismiss(); } catch (Throwable ignored) { }
        }
        h.postDelayed(new Runnable() { public void run() {
            try {
                if (settingsView != null) closeSettings();
                closeDrawer();
                if (v.startsWith("ajustes:")) showSettings(Integer.parseInt(v.substring(8)));
                else if (v.startsWith("boton:")) dockMenu(Integer.parseInt(v.substring(6)), null);
                else if (v.startsWith("elegir:")) pickDock(Integer.parseInt(v.substring(7)), null);
                else if ("cajon".equals(v)) openDrawer();
                else if ("ocultas".equals(v)) manageHidden(null);
                else if ("salir-fabrica".equals(v)) openFactoryLauncher();
                else if ("pista-demo".equals(v)) {
                    // canción de ejemplo con duración y posición, para ver la línea de tiempo en las capturas
                    curTitle = "Test track"; curArtist = "Crux"; curSource = "Bluetooth";
                    durMs = 215000; posBaseMs = 68000; posBaseAt = SystemClock.elapsedRealtime(); posKnown = true; playingState = false;
                    // carátula de ejemplo (degradado con una nota), sin portadas reales
                    int az = 400;
                    Bitmap art = Bitmap.createBitmap(az, az, Bitmap.Config.ARGB_8888);
                    android.graphics.Canvas cv = new android.graphics.Canvas(art);
                    android.graphics.Paint gp = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
                    gp.setShader(new android.graphics.LinearGradient(0, 0, az, az, 0xFFFF5A36, 0xFFB0124A, android.graphics.Shader.TileMode.CLAMP));
                    cv.drawRect(0, 0, az, az, gp);
                    Bitmap note = asset("ic/music_note.png");
                    if (note != null) cv.drawBitmap(note, null, new android.graphics.RectF(az * 0.3f, az * 0.3f, az * 0.7f, az * 0.7f), null);
                    curArt = art;
                    renderTrack();
                }
                else if ("tema:claro".equals(v) || "tema:oscuro".equals(v) || "tema:sistema".equals(v)) {
                    prefs.edit().putString("theme", "tema:claro".equals(v) ? "light" : "tema:sistema".equals(v) ? "system" : "dark").apply();
                    applyTheme(); applyAccent(); rebuild();
                }
                else if (v.startsWith("diseno:")) {
                    // diseno:izq|der|sinauto|conauto|normal|compacta|lateral|base  (base = como viene)
                    String d = v.substring(7);
                    SharedPreferences.Editor e = prefs.edit();
                    if ("izq".equals(d)) e.putString("player_side", "left");
                    else if ("der".equals(d)) e.putString("player_side", "right");
                    else if ("sinauto".equals(d)) e.putBoolean("show_car", false);
                    else if ("conauto".equals(d)) e.putBoolean("show_car", true);
                    else if ("normal".equals(d) || "compacta".equals(d) || "lateral".equals(d))
                        e.putString("dock_mode", "lateral".equals(d) ? "side" : "compacta".equals(d) ? "compact" : "normal");
                    else if ("plegar".equals(d)) e.putBoolean("aa_panel_open", false);
                    else if ("sinnombres".equals(d)) e.putBoolean("dock_labels", false);
                    else if ("railizq".equals(d) || "railder".equals(d)) e.putString("rail_side", "railizq".equals(d) ? "left" : "right");
                    else if ("siniconos".equals(d)) e.putBoolean("status_icons", false);
                    else if ("sinvelocidad".equals(d)) e.putBoolean("car_speed", false);
                    else if ("sinaceite".equals(d)) e.putBoolean("oil_home", false);
                    else if ("sinreproductor".equals(d)) e.putBoolean("show_player", false);
                    else if (d.startsWith("conexion-")) e.putString("conn_buttons", d.substring(9));
                    else if (d.startsWith("nav-")) e.putInt("nav_btn_size", Integer.parseInt(d.substring(4)));
                    else if ("navizq".equals(d)) e.putString("nav_btn_side", "left");
                    else if ("sinbarra".equals(d)) e.putString("dock_mode", "none");
                    else if (d.startsWith("velo-")) e.putInt("speedo", Integer.parseInt(d.substring(5)));
                    else if ("velomapa".equals(d)) e.putBoolean("map_gauge", true);
                    else if (d.startsWith("esquina-")) e.putString("map_gauge_corner", d.substring(8));
                    else if (d.startsWith("velotam-")) e.putInt("map_gauge_size", Integer.parseInt(d.substring(8)));
                    else if (d.startsWith("botones-")) e.putInt("dock_count", Integer.parseInt(d.substring(8)));
                    else if (d.startsWith("iconos-")) e.putInt("dock_icon_size", Integer.parseInt(d.substring(7)));
                    else if ("estiloapps".equals(d)) e.putString("dock_style", "apps");
                    else if (d.startsWith("letra-")) e.putInt("font_size", Integer.parseInt(d.substring(6)));
                    else if ("base".equals(d)) e.remove("player_side").remove("show_car").remove("dock_mode").remove("aa_panel_open")
                            .remove("dock_labels").remove("rail_side").remove("status_icons").remove("car_speed").remove("oil_home")
                            .remove("show_player").remove("conn_buttons").remove("nav_btn_size").remove("nav_btn_side")
                            .remove("dock_count").remove("dock_icon_size").remove("dock_style").remove("font_size")
                            .remove("speedo").remove("map_gauge").remove("map_gauge_corner").remove("map_gauge_size");
                    e.apply();
                    rebuild();
                }
                else if ("desactivar".equals(v) && !otherHomes().isEmpty()) disableSelf(otherHomes().get(0));   // disable-launcher-test.yml
                else if ("musica".equals(v)) pickFor("music_app", "Music", null);
                else if ("asistente".equals(v)) wizard();
                else if (v.startsWith("idioma:")) setLanguage(v.substring(7));
                else if ("fijar-inicio".equals(v)) makeDefaultHome();
                else if (v.startsWith("sim:")) { prefs.edit().putInt("sim_screen", Integer.parseInt(v.substring(4))).apply(); rebuild(); }
                else if ("diag-mapa".equals(v)) showMapDiag();
                else if ("clima".equals(v)) showWeatherDetail();
                else if (v.startsWith("vel:")) { float kv = Float.parseFloat(v.substring(4)); setGps(true, kv); }
                else if (v.startsWith("pack:")) { prefs.edit().putString("icon_pack", v.substring(5)).putString("dock_style", "apps").apply(); rebuild(); }
                else if ("demo-aceite".equals(v)) {
                    prefs.edit().putBoolean("oil_on", true).putFloat("odo_base_km", 44200).putFloat("odo_gps_m", 0)
                        .putFloat("oil_last_km", 40000).putFloat("oil_interval_km", 5000).putFloat("oil_snooze_km", 0).apply();
                    rebuild();
                }
                else if ("aviso-aceite".equals(v)) {
                    prefs.edit().putFloat("odo_base_km", 45100).putFloat("odo_gps_m", 0).putFloat("oil_snooze_km", 0).apply();
                    oilLater = false; rebuild(); oilAlert();
                }
                else if ("menu-aceite".equals(v)) oilMenu();
                else if ("demo-mant".equals(v)) {
                    long day = 86400000L, now2 = System.currentTimeMillis();
                    prefs.edit().putString("maint", "[{\"t\":\"air\",\"km\":15000,\"mo\":12,\"lkm\":31000,\"ld\":" + (now2 - 200 * day)
                        + "},{\"t\":\"insurance\",\"km\":0,\"mo\":12,\"ld\":" + (now2 - 350 * day) + "},{\"n\":\"Llantas nuevas\",\"km\":40000,\"mo\":0,\"lkm\":20000},{\"t\":\"wash\",\"km\":0,\"mo\":0,\"dd\":14,\"tu\":\"w\",\"ld\":"
                        + (now2 - 9 * day) + "}]").apply();
                    maintLater = false; rebuild();
                }
                else if ("aviso-mant".equals(v)) { maintLater = false; oilLater = false; maintAlert(); }
                else if ("menu-mant".equals(v)) taskMenu(0);
                else if ("tiempo-mant".equals(v)) askTime(I18n.t("How often?"), 2, 'w', new TimeCb() { public void on(long n, char u) { } });
                else if ("ultimo-aceite".equals(v)) askLast(null);
                else if ("ultimo-alto".equals(v)) saveLast(odoKm() / 0.621371f, null);   // el caso del issue #7: el número en millas
                else if ("unidad-aceite".equals(v)) { prefs.edit().putString("speed_unit", "auto").apply(); askOilUnit(new Runnable() { public void run() { } }); }
                else if ("ocultar-demo".equals(v) && !apps.isEmpty()) {
                    java.util.HashSet<String> hs = new java.util.HashSet<String>();
                    hs.add(compKey(apps.get(0)));
                    if (apps.size() > 1) hs.add(compKey(apps.get(1)));
                    saveHidden(hs); closeDrawer(); openDrawer();
                }
                else if ("ocultar-limpiar".equals(v)) { prefs.edit().remove("hidden_apps").apply(); closeDrawer(); }
                else if (v.startsWith("rumbo:")) {
                    prefs.edit().putBoolean("map_heading", "1".equals(v.substring(6))).apply(); LiveMapView.headingUp = "1".equals(v.substring(6)); rebuild();
                    h.postDelayed(new Runnable() { public void run() {
                        if (liveMap == null) return;
                        Location l = new Location(LocationManager.GPS_PROVIDER);
                        l.setLatitude(4.6533); l.setLongitude(-74.0836); l.setBearing(45); l.setSpeed(12); l.setTime(System.currentTimeMillis());
                        feedMap(l);
                    }}, 1500);
                }
                else if (v.startsWith("mapa-archivo:")) {
                    prefs.edit().putString("map_file", v.substring(13)).apply();
                    LiveMapView.loadFile(Main.this); rebuild();
                }
                else if (v.startsWith("mapa-zoom:")) { if (liveMap != null) liveMap.setZoom(Integer.parseInt(v.substring(10))); }
                else if ("mapa-buscar".equals(v)) pickMapFile();
                else if ("mapa-diag".equals(v)) showMapDiag();
                else if (v.startsWith("mapa-lista")) chooseMapToDownload(v.length() > 11 ? v.substring(11) : "");
                else if (v.startsWith("mapa-descargar:")) { String pth = v.substring(15); MapDownload.start(Main.this, pth, pth.substring(pth.lastIndexOf('/') + 1)); }
                else if ("mapa-pausar".equals(v)) MapDownload.stop(false);
                else if ("mapa-continuar".equals(v)) MapDownload.resume(Main.this);
                else if ("mapa-mover".equals(v)) {
                    // 20 posiciones, una por segundo, a ~43 km/h hacia el noreste (para ver el movimiento suave)
                    final double la0 = !Double.isNaN(wLat) ? wLat : 6.2442, lo0 = !Double.isNaN(wLon) ? wLon : -75.5680;
                    for (int i = 0; i < 20; i++) {
                        final int n = i;
                        h.postDelayed(new Runnable() { public void run() {
                            Location l = new Location(LocationManager.GPS_PROVIDER);
                            l.setLatitude(la0 + n * 0.000085); l.setLongitude(lo0 + n * 0.000085);
                            l.setBearing(45); l.setSpeed(12); l.setTime(System.currentTimeMillis());
                            feedMap(l);
                        }}, i * 1000L);
                    }
                }
                else if (v.startsWith("unidad:")) { prefs.edit().putString("speed_unit", v.substring(7)).apply(); rebuild(); }
                else if ("odo-sim".equals(v)) {
                    // 300 posiciones a 25 m una de otra, una por segundo (90 km/h): deben sumar 7,5 km
                    float before = odoKm();
                    odoLast = null;
                    long t0 = System.currentTimeMillis();
                    float expect = 0;
                    Location prev = null;
                    for (int i = 0; i <= 300; i++) {
                        Location l = new Location(LocationManager.GPS_PROVIDER);
                        l.setLatitude(4.6 + i * 25 / 111320.0); l.setLongitude(-74.08); l.setTime(t0 + i * 1000L);
                        odoStep(l);
                        if (prev != null) expect += prev.distanceTo(l) / 1000f;
                        prev = l;
                    }
                    // un salto imposible (50 km en 1 s) no debe sumarse
                    Location j = new Location(LocationManager.GPS_PROVIDER);
                    j.setLatitude(5.05); j.setLongitude(-74.08); j.setTime(t0 + 301000L);
                    odoStep(j);
                    prefs.edit().putFloat("odo_gps_m", prefs.getFloat("odo_gps_m", 0) + odoPending).apply();
                    odoPending = 0;
                    updateOilBadge();
                    float got = odoKm() - before;
                    Guard.log("TEST odo-sim: ok=" + (Math.abs(got - expect) < 0.05f && expect > 7) + " sumo=" + got + " esperado=" + expect);
                }
                else if ("verificar-apk".equals(v)) {
                    boolean own = verifyApk(new File(getPackageCodePath()));
                    boolean other = false;
                    try { other = verifyApk(new File(getPackageManager().getApplicationInfo("com.android.settings", 0).sourceDir)); } catch (Throwable ignored) { }
                    Guard.log("TEST verify-apk: own=" + own + " other=" + other);
                }
                else if ("aviso-inicio".equals(v)) askDefaultHome(null);
                // 2.21: ventanas propias, copia de seguridad
                else if ("diag-reproductor".equals(v)) showPlayerDiag();
                else if ("compat".equals(v)) showCompat();
                else if ("ayuda-bt".equals(v)) btHelp();
                else if ("fecha".equals(v)) pickDate("When was the last time?", 0, new LongCb() { public void on(long w) { } });
                else if ("hora".equals(v)) askDarkTime("dark_start", 18 * 60, "Dark from");
                else if ("copia-guardar".equals(v)) backupSave0();
                else if ("copia-restaurar".equals(v)) backupRestore0();
                else if ("copia-prueba".equals(v)) {
                    // ida y vuelta: se guarda una copia, se cambian datos, se restaura y deben volver los de antes
                    prefs.edit().putString("car_name", "Carro de prueba").putFloat("odo_base_km", 12345.5f).putInt("accent", 0xFF2D7FF9).apply();
                    String json = Backup.build(Main.this);
                    File f = Backup.save(Main.this, Backup.primary(), "Crux-backup-test.json", json);
                    prefs.edit().putString("car_name", "Otro").putFloat("odo_base_km", 1f).remove("accent").putString("maint", "[]").apply();
                    String err = Backup.apply(Main.this, new String(Backup.readAll(new java.io.FileInputStream(f)), "UTF-8"));
                    boolean ok = err == null && "Carro de prueba".equals(prefs.getString("car_name", "")) && prefs.getFloat("odo_base_km", 0) == 12345.5f
                        && prefs.getInt("accent", 0) == 0xFF2D7FF9 && Backup.apply(Main.this, "{\"app\":\"otra\"}") != null;
                    int found = Backup.find(Main.this).size();
                    Guard.log("TEST backup: ok=" + ok + " error=" + err + " archivo=" + f + " encontradas=" + found + " usb=" + Backup.removable(Main.this));
                    reloadAll();
                }
                else if ("demo-barra".equals(v) && !apps.isEmpty()) {
                    ResolveInfo r = apps.get(0);
                    prefs.edit().putString("dock_2", "fn:music")
                        .putString("dock_3", "app:" + new ComponentName(r.activityInfo.packageName, r.activityInfo.name).flattenToString())
                        .putString("dock_3_name", "My app").apply();
                    rebuild();
                }
                else if ("nav-demo".equals(v)) {
                    Nav.Route nr = new Nav.Route();
                    nr.pts = new double[]{4.6533, -74.0836, 4.6562, -74.0807, 4.6590, -74.0780, 4.6615, -74.0810};
                    nr.cumDistM = new double[]{0, 455, 895, 1330};
                    nr.totalDistM = 1330; nr.totalDurS = 180;
                    nr.destName = "Parque Simón Bolívar"; nr.destLat = 4.6615; nr.destLon = -74.0810;
                    Nav.Step s0 = new Nav.Step(); s0.lat = 4.6533; s0.lon = -74.0836; s0.icon = 0; s0.distM = 455; s0.street = "Av. Carrera 50"; s0.instruction = "Continúa por Av. Carrera 50";
                    Nav.Step s1 = new Nav.Step(); s1.lat = 4.6562; s1.lon = -74.0807; s1.icon = 6; s1.distM = 440; s1.street = "Calle 53"; s1.instruction = "Gira a la izquierda en Calle 53";
                    Nav.Step s2 = new Nav.Step(); s2.lat = 4.6615; s2.lon = -74.0810; s2.icon = 9; s2.distM = 0; s2.street = ""; s2.instruction = "You have arrived at your destination";
                    nr.steps.add(s0); nr.steps.add(s1); nr.steps.add(s2);
                    nr.stepPtIdx = new int[]{0, 2, 3};
                    Nav.activate(nr);
                    LiveMapView.headingUp = true;
                    Location l = new Location(LocationManager.GPS_PROVIDER);
                    l.setLatitude(4.6540); l.setLongitude(-74.0829); l.setBearing(45); l.setSpeed(11); l.setTime(System.currentTimeMillis());
                    feedMap(l);
                    updateNavHud();
                }
            } catch (Throwable e) {
                Guard.log("Test “" + v + "” failed: " + e);
            }
        }}, 1500);
    }

    @Override
    public void onBackPressed() {
        if (settingsView != null) { closeSettings(); return; }
        closeDrawer(); // es la pantalla de inicio: atrás no la cierra
    }

    /**
     * Protección: si el tamaño de la ventana cambia una y otra vez (barras del sistema que aparecen y desaparecen
     * al pedir pantalla completa), StradaOS se reconstruiría sin parar. Tras 5 cambios en 6 s deja de pedir
     * pantalla completa y lo anota en el registro de fallos.
     */
    private void sizeStorm(int w, int hh) {
        long now = SystemClock.uptimeMillis();
        if (now - stormStart > 6000) { stormStart = now; stormCount = 0; }
        if (++stormCount >= 5 && !noImmersive) {
            noImmersive = true;
            Guard.log("Window resized " + stormCount + " times in 6 s (last " + w + "x" + hh + "): fullscreen disabled.");
            try { getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_VISIBLE); } catch (Throwable ignored) { }
            try { getWindow().clearFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN); } catch (Throwable ignored) { }
        }
    }
    private long stormStart;
    private int stormCount;
    private boolean noImmersive;

    private void immersive() {
        if (noImmersive) return;
        // 2.21.1 (PR #26 de wsx79): «Ocultar la barra del sistema» esconde también la barra de navegación (abajo o
        // al costado, como la del Ottocast P3), igual que Waze a pantalla completa; deslizando desde el borde vuelve
        // un momento. Solo desde Android 4.4: antes no existe el modo inmersivo y la barra volvería encima al tocar.
        int nav = SDK >= 19 && prefs != null && prefs.getBoolean("hide_navbar", false)
                ? View.SYSTEM_UI_FLAG_HIDE_NAVIGATION | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION : 0;
        try {
            getWindow().getDecorView().setSystemUiVisibility(
                View.SYSTEM_UI_FLAG_LAYOUT_STABLE | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                | View.SYSTEM_UI_FLAG_FULLSCREEN | nav | 0x00001000 /* IMMERSIVE_STICKY, API 19 */);
        } catch (Exception ignored) { }
        // Android 11+: la barra de navegación y la barra de tareas se esconden (o vuelven) con el método nuevo
        if (SDK >= 30) try { Bars.navigation(getWindow(), nav != 0); } catch (Throwable ignored) { }
    }

    /**
     * Corrección del velocímetro (2.21.1, PR #26 de wsx79): «+3» o «-2» en la unidad que se muestra, «+5%» en
     * porcentaje, para que coincida con el tablero (que casi siempre marca un poco más que el GPS). Solo cambia el
     * número que se ve: el kilometraje y los mantenimientos siguen con la distancia real del GPS.
     */
    private float speedFix(float v) {
        if (v < 1) return v;
        String o = prefs.getString("speed_offset", "0").trim();
        try {
            if (o.endsWith("%")) v *= 1f + Float.parseFloat(o.substring(0, o.length() - 1).replace("+", "")) / 100f;
            else v += Float.parseFloat(o.replace("+", ""));
        } catch (NumberFormatException ignored) { }
        return Math.max(0, v);
    }

    static final String[] SPEED_OFFSETS = {"0", "+1", "+2", "+3", "+4", "+5", "+7", "+10", "-1", "-2", "-3",
        "+3%", "+5%", "+7%", "+10%", "-5%"};

    /** Al conectar algo por USB: si aún no se eligió cómo conectar el celular y hay varias opciones, se pregunta. */
    private final BroadcastReceiver usbReceiver = new BroadcastReceiver() {
        public void onReceive(Context c, Intent i) {
            if (prefs.getString("conn_app", null) == null && prefs.getString("aa", null) == null && connCandidates().size() > 1 && hasWindowFocus())
                chooseConnection(null);
            else guardUsb();
        }
    };

    private int btPoll, usbTick, themeTick;
    private boolean usbWarned;

    /** Apps de espejo de fábrica que se adelantan a Open Headunit al conectar el celular por USB. */
    static final String[] USB_HOGS = {"net.easyconn", "com.carbit", "net.easyconn.carman"};
    static final java.util.HashSet<String> USB_HOG_SET = new java.util.HashSet<String>(java.util.Arrays.asList(USB_HOGS));

    private boolean processRunning(String pkg) {
        try {
            android.app.ActivityManager am = (android.app.ActivityManager) getSystemService(ACTIVITY_SERVICE);
            List<android.app.ActivityManager.RunningAppProcessInfo> ps = am.getRunningAppProcesses();
            if (ps == null) return false;
            for (android.app.ActivityManager.RunningAppProcessInfo p : ps)
                if (p.processName != null && (p.processName.equals(pkg) || p.processName.startsWith(pkg + ":"))) return true;
        } catch (Throwable ignored) { }
        return false;
    }

    /** Si EasyConnection quedó corriendo, la cierra; si vuelve, pide al usuario «Forzar detención». */
    private void guardUsb() {
        // Solo se vigila cuando el usuario eligió OTRA app para conectar el celular.
        String chosen = prefs.getString("conn_app", null);
        if (chosen == null && prefs.getString("aa", null) != null) {
            try { chosen = ComponentName.unflattenFromString(prefs.getString("aa", "")).getPackageName(); } catch (Throwable ignored) { }
        }
        if (chosen == null || USB_HOG_SET.contains(chosen) || prefs.getBoolean("allow_easyconn", false)) return;
        final android.app.ActivityManager am = (android.app.ActivityManager) getSystemService(ACTIVITY_SERVICE);
        for (final String pkg : USB_HOGS) {
            if (!installed(pkg) || !processRunning(pkg)) continue;
            // Silencioso: con los datos de EasyConnection borrados, Android Auto funciona aunque siga corriendo.
            try { am.killBackgroundProcesses(pkg); } catch (Throwable ignored) { }
        }
    }

    /** Bluetooth: sigue revisando aunque StradaOS esté detrás de otra app (Waze, Maps…). */
    private final Runnable btTicker = new Runnable() {
        public void run() {
            if (bt != null) {
                bt.setAutoCreate(btAutoOn());
                bt.connect();
                if (btAutoOn()) trackSource();
                if (bt.isConnected()) bt.poll(btAutoOn());
            }
            checkAaGone(false);
            h.postDelayed(this, 2000);
        }
    };

    private final Runnable ticker = new Runnable() {
        public void run() {
            if (lastFix > 0 && SystemClock.elapsedRealtime() - lastFix > 6000) setGps(false, 0);
            else if (lastFix == 0) setGps(false, 0);
            if (++usbTick % 5 == 0) guardUsb();
            if (bt != null && bt.isConnected() && (++btPoll % 3 == 0 || curTitle == null)) bt.refresh();
            updatePlayIcon();
            updateStatusIcons();
            updatePrayerUi();
            if (++prayerAlertTick % 15 == 0) checkPrayerAlerts();
            if (++themeTick % 30 == 0) {
                boolean was = LIGHT;
                applyTheme();
                if (was != LIGHT) { applyAccent(); rebuild(); }
                maybeWeather();
            }
            h.postDelayed(this, 2000);
        }
    };

    private final BroadcastReceiver timeReceiver = new BroadcastReceiver() {
        public void onReceive(Context c, Intent i) { updateClock(); }
    };

    private final BroadcastReceiver pkgReceiver = new BroadcastReceiver() {
        public void onReceive(Context c, Intent i) {
            loadApps();
            refreshStates();
        }
    };

    // ───────────────────────── construcción de la UI ─────────────────────────

    private void build(int W, int H) {
        root.removeAllViews();
        // versión de prueba: simular otra pantalla (p. ej. una ancha de 1920x720 en una tablet)
        int sim = getPackageName().endsWith(".debug") ? prefs.getInt("sim_screen", 0) : 0;
        if (sim > 0) {
            float r = SIM_W[sim] / (float) SIM_H[sim];
            int pw = 0, ph = 0;
            if (W / (float) H > r) { pw = (int) ((W - H * r) / 2); W = (int) (H * r); }
            else { ph = (int) ((H - W / r) / 2); H = (int) (W / r); }
            root.setPadding(pw, ph, pw, ph);
            root.setBackgroundColor(Color.BLACK);
            View bg = new View(this);
            bg.setBackgroundColor(BG);
            root.addView(bg, new FrameLayout.LayoutParams(-1, -1));
        } else {
            root.setPadding(0, 0, 0, 0);
            root.setBackgroundColor(BG);
        }
        // Diseño del inicio (Ajustes → Apariencia → Diseño del inicio)
        String dm = prefs.getString("dock_mode", "normal");
        sideDock = "side".equals(dm);
        compactDock = "compact".equals(dm);
        noDock = "none".equals(dm);   // 2.19 (MIGSGx #12): sin barra; el botón Apps va arriba junto al engranaje
        dockCount = Math.max(4, Math.min(10, prefs.getInt("dock_count", 7)));
        int fs = prefs.getInt("font_size", 1);
        FONT = fs == 0 ? 0.9f : fs == 2 ? 1.12f : fs == 3 ? 1.25f : 1f;
        playerLeft = "left".equals(prefs.getString("player_side", "right"));
        showCar = prefs.getBoolean("show_car", true);
        showMap = prefs.getBoolean("show_map", true);
        // 2.18: ocultar el reproductor (el mapa gana espacio), la velocidad y el servicio (carros sin GPS) y el aceite
        showPlayer = prefs.getBoolean("show_player", true);
        carSpeed = prefs.getBoolean("car_speed", true);
        oilHome = carSpeed && prefs.getBoolean("oil_home", true);
        // barra lateral: del lado del reproductor (como siempre) o fija a la izquierda / derecha (2.17, Druids07)
        String rs = prefs.getString("rail_side", "auto");
        railLeft = "left".equals(rs) || (!"right".equals(rs) && playerLeft);
        dockLabels = prefs.getBoolean("dock_labels", true);
        // Lienzo virtual: 1024x600. Con la barra lateral los botones salen de abajo y el lienzo queda más bajo
        // (1128x460): en pantallas bajas y anchas como 1280x480 todo se ve ~30 % más grande.
        vertical = H >= W * 1.2f;
        if (vertical) sideDock = false;   // en vertical la barra va abajo (la lateral le quitaría ancho al mapa)
        float dw = 1024 + (sideDock ? RAIL + 8 : 0), dh = sideDock ? 460 : 600;
        s = Math.min(W / dw, H / dh);
        if (vertical) buildVerticalMetrics(W, H);
        else {
        // pantallas más anchas que el lienzo (p. ej. 12,3" 1920x720): el mapa del centro se queda con el espacio extra
        ex = Math.max(0f, W / s - dw);
        if (ex < 24) ex = 0;
        // con la barra lateral en pantallas que no son tan bajas (p. ej. 1024x600) las tarjetas crecen hasta llenar
        // el alto, en vez de dejar franjas vacías arriba y abajo
        if (sideDock && H / s > dh + 1) dh = H / s;
        uiS = Math.min(W / 1024f, H / 600f);
        boardH = dh;
        ox = sideDock && railLeft ? RAIL + 8 : 0;   // la barra lateral, por defecto del lado del reproductor (el del conductor)
        // compacta (2.17, Druids07): más baja que antes (500), con menos espacio arriba y abajo
        dockTop = sideDock ? dh : noDock ? 600 : compactDock ? 512 : 456;
        cardH = sideDock ? dh - 80 : dockTop - 76;
        mapY = rowY = 64;
        mapH = cardH;
        insL = insR = 0;
        }
        if (vertical) dh = boardH;
        layoutColumns();
        getWindow().setBackgroundDrawable(new ColorDrawable(sim > 0 ? Color.BLACK : BG));
        board = new FrameLayout(this);
        FrameLayout.LayoutParams blp = new FrameLayout.LayoutParams((int) ((dw + ex) * s), (int) (dh * s));
        blp.gravity = Gravity.CENTER;
        root.addView(board, blp);

        if (!sideDock && !noDock) {
            // franja del dock a todo el ancho (aunque la pantalla no sea 1024x600)
            View dockBg = new View(this);
            dockBg.setBackgroundColor(DOCK);
            FrameLayout.LayoutParams dlp = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                    (int) (H - ((H - dh * s) / 2 + dockTop * s)) + 1);
            dlp.gravity = Gravity.BOTTOM;
            root.addView(dockBg, 0, dlp);
        }

        buildTop();
        buildCarCard();
        buildAaCard();
        buildAudioCard();
        if (!noDock) buildDock();
        if (!showMap) updateNavHud();
        // vertical con solo la tarjeta del vehículo: flota encima del mapa
        if (vertical && showCar && !showPlayer && carCard != null) carCard.bringToFront();

        drawer = null;
        settingsView = null;
        updateClock();
        refreshStates();
        updateStatusIcons();
        showWeather();
        if (settingsCat >= 0) showSettings(settingsCat);
    }

    /**
     * Columnas del inicio: tarjeta del vehículo (300), mapa (lo que sobra) y reproductor (248; 300 si no hay tarjeta
     * del vehículo). «Reproductor a la izquierda» las intercambia para dejarlo del lado del conductor.
     */
    /**
     * Medidas del diseño vertical. Lienzo de 720 de ancho (los textos quedan del mismo tamaño físico que en una
     * pantalla horizontal de 9") y tan alto como la pantalla. Se reparten así, de arriba abajo: barra de arriba (64),
     * mapa (lo que sobra), fila de tarjetas y barra de botones.
     */
    private void buildVerticalMetrics(int W, int H) {
        s = W / 720f;
        float dh = H / s;
        ex = 720 - 1024;   // negativo: lo que va pegado a la derecha se corre hacia adentro
        uiS = s;
        boardH = dh;
        ox = 0;
        float dockH = noDock ? 0 : compactDock ? 88 : 144;
        dockTop = dh - dockH;
        float avail = dockTop - 12 - 64;   // del borde de arriba del mapa al borde de abajo de las tarjetas
        mapY = 64;
        insL = insR = 0;
        if (!showMap) {
            mapH = 0;
            if (showCar && !showPlayer) {
                cardH = Math.min(440, avail);
                rowY = mapY + (avail - cardH) * 0.5f;
            } else {
                cardH = avail;
                rowY = mapY;
            }
        } else if (showCar && showPlayer) {
            // mapa arriba, y debajo el vehículo y el reproductor lado a lado
            cardH = Math.max(380, Math.min(470, avail * 0.38f));
            if (avail - cardH - 12 < 170) cardH = Math.max(300, avail - 12 - 170);
            mapH = avail - cardH - 12;
            rowY = mapY + mapH + 12;
        } else if (showPlayer) {
            // solo el reproductor: una franja ancha debajo del mapa
            cardH = 156;
            mapH = avail - cardH - 12;
            rowY = mapY + mapH + 12;
        } else if (showCar) {
            // solo el vehículo: el mapa ocupa todo y la tarjeta flota en una esquina de abajo
            mapH = avail;
            cardH = Math.min(380, avail - 24);
            rowY = mapY + mapH - 12 - cardH;
            if (playerLeft) insR = 312; else insL = 312;
        } else {
            mapH = avail;
            cardH = 380;
            rowY = mapY;
        }
    }

    private void layoutColumns() {
        if (!showMap) {
            mapX = 16; mapW = 0;
            if (vertical) {
                if (showCar && showPlayer) {
                    audW = 688 - 300 - 12;
                    carX = playerLeft ? 16 + audW + 12 : 16;
                    audX = playerLeft ? 16 : 16 + 300 + 12;
                } else {
                    audW = 688;
                    audX = 16;
                    carX = (720 - 300) * 0.5f;
                }
                return;
            }
            float content = 1024 + ex;
            float x0 = ox + 16;
            if (showCar && showPlayer) {
                float carW = 300;
                audW = Math.max(248, content - 32 - 12 - carW);
                carX = playerLeft ? x0 + audW + 12 : x0;
                audX = playerLeft ? x0 : x0 + carW + 12;
            } else if (showPlayer) {
                audW = content - 32;
                audX = x0;
                carX = x0;
            } else {
                audW = 248;
                audX = x0;
                carX = x0 + Math.max(0, (content - 32 - 300) * 0.5f);
            }
            return;
        }
        if (vertical) {
            mapX = 16;
            mapW = 688;
            if (showCar && showPlayer) {
                audW = 688 - 300 - 12;
                carX = playerLeft ? 16 + audW + 12 : 16;
                audX = playerLeft ? 16 : 16 + 300 + 12;
            } else {
                audW = 688;
                audX = 16;
                carX = playerLeft ? 16 + 688 - 12 - 300 : 16 + 12;
            }
            return;
        }
        float content = 1024 + ex;
        audW = showCar ? 248 : 300;
        float carW = showCar ? 300 : 0;
        float audSlot = showPlayer ? audW : 0;
        float leftW = playerLeft ? audSlot : carW, rightW = playerLeft ? carW : audSlot;
        float x0 = ox + 16;
        mapX = x0 + (leftW > 0 ? leftW + 12 : 0);
        mapW = content - 32 - leftW - rightW - (leftW > 0 ? 12 : 0) - (rightW > 0 ? 12 : 0);
        float rightX = mapX + mapW + 12;
        carX = playerLeft ? rightX : x0;
        audX = playerLeft ? x0 : rightX;
    }

    private void buildTop() {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setBaselineAligned(true);
        timeTv = tv("", 30, TEXT, true);
        dateTv = tv("", 14, MUTED, false);
        dateTv.setPadding((int) (12 * s), 0, 0, 0);
        row.addView(timeTv);
        row.addView(dateTv);
        topSpeedTv = null;
        if (!showCar && carSpeed && !prefs.getBoolean("map_gauge", false)) {
            // sin tarjeta del vehículo, la velocidad se muestra aquí
            topSpeedTv = tv("", 15, TEXT, true);
            topSpeedTv.setPadding((int) (16 * s), 0, 0, 0);
            topSpeedTv.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { showTripDialog(); } });
            row.addView(topSpeedTv);
        }
        topOilTv = null;
        topIconName = null;
        if (!showCar && oilHome) {
            // …y también el aceite (toca para abrir su menú), para que no se pierda al ocultar la tarjeta
            topOilTv = tv("", 13, TEXT, true);
            topOilTv.setBackground(round(CIRCLE, 12));
            topOilTv.setPadding((int) (10 * s), (int) (4 * s), (int) (12 * s), (int) (4 * s));
            setTopIcon("water_drop");
            topOilTv.setCompoundDrawablePadding((int) (6 * s));
            LinearLayout.LayoutParams olp = new LinearLayout.LayoutParams(-2, -2);
            olp.leftMargin = (int) (14 * s);
            row.addView(topOilTv, olp);
            topOilTv.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { badgeMenu(); } });
        }
        LinearLayout pill = new LinearLayout(this);
        pill.setGravity(Gravity.CENTER_VERTICAL);
        pill.setBackground(round(CIRCLE, 14));
        pill.setPadding((int) (8 * s), (int) (4 * s), (int) (11 * s), (int) (4 * s));
        FrameLayout pIcBox = new FrameLayout(this);
        pIcBox.setBackground(round(RED, 8));
        topNavIc = new Nav.ManeuverView(this);
        pIcBox.addView(topNavIc, new FrameLayout.LayoutParams(-1, -1));
        pill.addView(pIcBox, new LinearLayout.LayoutParams((int) (22 * s), (int) (22 * s)));
        topNavDistTv = tv("", 13, TEXT, true);
        topNavDistTv.setPadding((int) (7 * s), 0, 0, 0);
        pill.addView(topNavDistTv);
        LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(-2, -2);
        plp.leftMargin = (int) (12 * s);
        plp.gravity = Gravity.CENTER_VERTICAL;
        pill.setVisibility(View.GONE);
        pill.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { openNavMenu(); } });
        topNavPill = pill;
        row.addView(pill, plp);

        topPrayerTv = null;
        if (Faith.showInTop(prefs)) {
            topPrayerTv = tv("", 13, RED, true);
            topPrayerTv.setBackground(round(RED_DARK, 12));
            topPrayerTv.setPadding((int) (10 * s), (int) (4 * s), (int) (10 * s), (int) (4 * s));
            topPrayerTv.setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) { showCompanionDialog(); }
            });
            LinearLayout.LayoutParams prlp = new LinearLayout.LayoutParams(-2, -2);
            prlp.leftMargin = (int) (10 * s);
            prlp.gravity = Gravity.CENTER_VERTICAL;
            row.addView(topPrayerTv, prlp);
        }
        placeWrap(board, row, ox + 24, 10);

        LinearLayout right = new LinearLayout(this);
        right.setGravity(Gravity.RIGHT | Gravity.CENTER_VERTICAL);
        weatherBox = new LinearLayout(this);
        weatherBox.setGravity(Gravity.CENTER_VERTICAL);
        weatherIc = icon("cloud", 20);
        weatherBox.addView(weatherIc, new LinearLayout.LayoutParams((int) (20 * s), (int) (20 * s)));
        weatherTv = tv("", 15, TEXT, true);
        weatherTv.setPadding((int) (6 * s), 0, 0, 0);
        weatherBox.addView(weatherTv);
        weatherCityTv = tv("", 13, MUTED, false);
        weatherCityTv.setPadding((int) (6 * s), 0, (int) (14 * s), 0);
        weatherBox.addView(weatherCityTv);
        View sep = new View(this);
        sep.setBackgroundColor(BTN);
        weatherBox.addView(sep, new LinearLayout.LayoutParams(Math.max(1, (int) s), (int) (18 * s)));
        if (!showCar || vertical) sep.setVisibility(View.GONE);   // sin saludo, sin separador
        if (vertical) {
            // en vertical no caben la ciudad ni el saludo: quedan la hora, la fecha corta, el clima y los íconos
            weatherCityTv.setVisibility(View.GONE);
            if (!showCar) dateTv.setVisibility(View.GONE);
        }
        weatherBox.setVisibility(View.GONE);
        weatherBox.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { showWeatherDetail(); } });
        // Íconos de Wi-Fi y Bluetooth (2.17, Reinaldo y Daniel): ver si están activos sin abrir los ajustes
        wifiIc = null;
        btIc = null;
        if (prefs.getBoolean("status_icons", true)) {
            LinearLayout st = new LinearLayout(this);
            st.setGravity(Gravity.CENTER_VERTICAL);
            st.setPadding(0, 0, (int) (8 * s), 0);
            wifiIc = statusIcon(st, "wifi", new Runnable() { public void run() { toggleWifi(); } },
                new Runnable() { public void run() { openSettingsPage(Settings.ACTION_WIFI_SETTINGS, new Runnable() { public void run() { openSystemSettings(); } }); } });
            btIc = statusIcon(st, "bluetooth", new Runnable() { public void run() { toggleBt(); } },
                new Runnable() { public void run() {
                    if (clwBt) openSlot(1);
                    else openSettingsPage(Settings.ACTION_BLUETOOTH_SETTINGS, new Runnable() { public void run() { openSlot(1); } });
                } });
            right.addView(st);
        }
        right.addView(weatherBox);
        greetTv = tv("", 15, SOFT, false);
        greetTv.setPadding((int) (14 * s), 0, 0, 0);
        right.addView(greetTv);
        // sin la tarjeta del vehículo, la velocidad y el aceite ocupan la barra de arriba: el saludo se oculta
        if (!showCar || vertical) greetTv.setVisibility(View.GONE);
        place(board, right, ox + 400 + ex - (noDock ? 50 : 0), 14, 552, 32);
        if (noDock) {
            View appsBtn = circleIcon("apps", 40, 22, CIRCLE);
            place(board, appsBtn, ox + 914 + ex, 12, 40, 40);
            appsBtn.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { openDrawer(); } });
        }
        View gear = circleIcon("settings", 40, 22, CIRCLE);
        place(board, gear, ox + 964 + ex, 12, 40, 40);
        gear.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { openSettings(); }
        });
        greetTv.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { openSettings(); }
        });
    }

    private ImageView statusIcon(LinearLayout parent, String name, final Runnable tap, final Runnable hold) {
        FrameLayout f = new FrameLayout(this);
        ImageView iv = icon(name, 20);
        iv.setTag(name);
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams((int) (20 * s), (int) (20 * s));
        lp.gravity = Gravity.CENTER;
        f.addView(iv, lp);
        parent.addView(f, new LinearLayout.LayoutParams((int) (36 * s), (int) (32 * s)));
        f.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { tap.run(); } });
        f.setOnLongClickListener(new View.OnLongClickListener() { public boolean onLongClick(View v) { hold.run(); return true; } });
        return iv;
    }

    private void setStatusIcon(ImageView iv, int state, String on, String off, String connected) {
        View box = (View) iv.getParent();
        if (state < 0) { box.setVisibility(View.GONE); return; }
        box.setVisibility(View.VISIBLE);
        String name = state == 0 ? off : state == 2 ? connected : on;
        if (!name.equals(iv.getTag())) {
            iv.setImageBitmap(asset("ic/" + name + ".png"));
            iv.setTag(name);
        }
        iv.setAlpha(state == 2 ? 1f : 0.45f);
    }

    /** Arriba: Wi-Fi y Bluetooth (atenuado = encendido sin conexión; tachado = apagado). */
    private void updateStatusIcons() {
        if (wifiIc != null) setStatusIcon(wifiIc, wifiState(), "wifi", "wifi_off", "wifi");
        if (btIc != null) setStatusIcon(btIc, btState(), "bluetooth", "bluetooth_disabled", "bluetooth_connected");
    }

    private final Runnable statusRefresh = new Runnable() { public void run() { updateStatusIcons(); } };

    private android.net.wifi.WifiManager wifiMgr() {
        try { return (android.net.wifi.WifiManager) getApplicationContext().getSystemService(Context.WIFI_SERVICE); }
        catch (Throwable e) { return null; }
    }

    /** -1 sin Wi-Fi, 0 apagado, 1 encendido sin conexión, 2 conectado. */
    private int wifiState() {
        try {
            android.net.wifi.WifiManager wm = wifiMgr();
            if (wm == null) return -1;
            if (!wm.isWifiEnabled()) return 0;
            android.net.ConnectivityManager cm = (android.net.ConnectivityManager) getSystemService(CONNECTIVITY_SERVICE);
            android.net.NetworkInfo ni = cm != null ? cm.getNetworkInfo(android.net.ConnectivityManager.TYPE_WIFI) : null;
            return ni != null && ni.isConnected() ? 2 : 1;
        } catch (Throwable e) { return -1; }
    }

    /**
     * -1 sin Bluetooth, 0 apagado, 1 encendido sin celular, 2 celular conectado. En pantallas Clinkway el Bluetooth es
     * un módulo aparte de Android: el estado sale de su servicio (nunca «apagado»).
     */
    private int btState() {
        try {
            if (clwBt) {
                Boolean a = bt != null ? bt.a2dp() : null;
                return a != null && a ? 2 : 1;
            }
            android.bluetooth.BluetoothAdapter ad = android.bluetooth.BluetoothAdapter.getDefaultAdapter();
            if (ad == null) return -1;
            if (!ad.isEnabled()) return 0;
            for (int p : new int[]{2 /* A2DP */, 1 /* HEADSET */, 11 /* A2DP_SINK */, 16 /* HEADSET_CLIENT */}) {
                try { if (ad.getProfileConnectionState(p) == android.bluetooth.BluetoothProfile.STATE_CONNECTED) return 2; }
                catch (Throwable ignored) { }
            }
            return 1;
        } catch (Throwable e) { return -1; }
    }

    private void toggleWifi() {
        final android.net.wifi.WifiManager wm = wifiMgr();
        if (wm == null) return;
        final boolean on = wm.isWifiEnabled();
        if (on && wifiState() == 2) {
            new TB(this, dlg()).setTitle("Turn off Wi-Fi?")
                .setMessage("The screen will lose internet (live map, weather and updates).")
                .setPositiveButton("Turn off", new DialogInterface.OnClickListener() { public void onClick(DialogInterface d, int w) { setWifi(wm, false); } })
                .setNegativeButton("Cancel", null).show();
        } else setWifi(wm, !on);
    }

    private void setWifi(android.net.wifi.WifiManager wm, boolean v) {
        boolean ok = false;
        try { ok = wm.setWifiEnabled(v); } catch (Throwable ignored) { }
        if (!ok) {
            toast("This screen doesn't let other apps change Wi-Fi: opening its settings");
            openSettingsPage(Settings.ACTION_WIFI_SETTINGS, new Runnable() { public void run() { openSystemSettings(); } });
        } else toast(v ? "Turning on Wi-Fi…" : "Wi-Fi off");
        h.postDelayed(statusRefresh, 800);
        h.postDelayed(statusRefresh, 3000);
    }

    private void toggleBt() {
        if (clwBt) { openSlot(1); return; }
        final android.bluetooth.BluetoothAdapter ad;
        try { ad = android.bluetooth.BluetoothAdapter.getDefaultAdapter(); } catch (Throwable e) { return; }
        if (ad == null) return;
        final boolean on = ad.isEnabled();
        if (on && btState() == 2) {
            new TB(this, dlg()).setTitle("Turn off Bluetooth?")
                .setMessage("Your phone will disconnect (music and calls).")
                .setPositiveButton("Turn off", new DialogInterface.OnClickListener() { public void onClick(DialogInterface d, int w) { setBt(ad, false); } })
                .setNegativeButton("Cancel", null).show();
        } else setBt(ad, !on);
    }

    private void setBt(android.bluetooth.BluetoothAdapter ad, boolean v) {
        boolean ok = false;
        try { ok = v ? ad.enable() : ad.disable(); } catch (Throwable ignored) { }
        if (!ok) {
            toast("This screen doesn't let other apps change Bluetooth: opening its settings");
            openSettingsPage(Settings.ACTION_BLUETOOTH_SETTINGS, new Runnable() { public void run() { openSlot(1); } });
        } else toast(v ? "Turning on Bluetooth…" : "Bluetooth off");
        h.postDelayed(statusRefresh, 800);
        h.postDelayed(statusRefresh, 3000);
    }

    /**
     * Abre una pantalla de los Ajustes de Android (Wi-Fi, Bluetooth). En Android 10+, si el launcher de fábrica no
     * muestra los Ajustes de Android, no se abren (lección de la TS10: quedaba todo en negro) y se usa la alternativa.
     */
    private void openSettingsPage(String action, Runnable fallback) {
        if (SDK >= 29) {
            boolean aospVisible = false;
            for (ResolveInfo r : apps) if ("com.android.settings".equals(r.activityInfo.packageName)) { aospVisible = true; break; }
            if (!aospVisible) { fallback.run(); return; }
        }
        try { startActivity(new Intent(action).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); }
        catch (Throwable e) { fallback.run(); }
    }

    private void buildCarCard() {
        afnonMihrab = null;
        afnonQiblaView = null;
        afnonPrayerTv = null;
        afnonCountdownTv = null;
        afnonHijriTv = null;
        afnonBadgeTv = null;
        afnonQiblaTv = null;
        afnonSpeedTv = null;
        if (Faith.showInCard(prefs)) {
            buildCompanionCard();
            return;
        }
        final FrameLayout card = card(carX, rowY, 300, cardH, CARD);
        carCard = card;
        // barra de abajo compacta: la foto crece y la velocidad baja; sin velocidad (carros sin GPS) la foto llena el resto
        // 2.20: velocímetro analógico o mixto: el recuadro de la velocidad crece 70 y la foto se achica lo mismo
        final int speedo = carSpeed ? prefs.getInt("speedo", 0) : 0;
        // 2.20.1: el velocímetro analógico ocupa todo el ancho y el mantenimiento va debajo, dentro del arco
        // el recuadro y la foto quedan del tamaño de la 2.20; adentro, velocímetro centrado y barrita de mantenimiento abajo
        final float gx = speedo > 0 ? 70 : 0;
        final float dy = cardH - 380 + (carSpeed ? 0 : 130) - gx;
        carTv = tv(prefs.getString("car_name", "My vehicle"), 20, TEXT, true);
        place(card, carTv, 20, 16, 260, 26);
        TextView chip = tv(prefs.getString("car_tag", ""), 11, Color.WHITE, true);
        chipTv = chip;
        chip.setPadding((int) (8 * s), (int) (3 * s), (int) (8 * s), (int) (3 * s));
        chip.setBackground(round(RED, 8));
        chip.setVisibility(prefs.getString("car_tag", "").trim().length() == 0 ? View.GONE : View.VISIBLE);
        placeWrap(card, chip, 20, 46);

        Bitmap photo = CarPhoto.load(this);
        if (photo != null) {
            ImageView car = new ImageView(this);
            // 2.18: una foto con fondo (sin recortar) llena el recuadro con esquinas redondas; la recortada, como siempre
            boolean cutout = false;
            try { cutout = CarPhoto.hasTransparency(photo); } catch (Throwable ignored) { }
            if (cutout) car.setImageBitmap(photo);
            else car.setImageBitmap(CarPhoto.cardCrop(photo, (int) (264 * s), (int) ((160 + dy) * s), 16 * s));
            car.setScaleType(ImageView.ScaleType.FIT_CENTER);
            place(card, car, 18, 78, 264, 160 + dy);
            car.setOnLongClickListener(new View.OnLongClickListener() {
                public boolean onLongClick(View v) { photoMenu(); return true; }
            });
        } else {
            LinearLayout ph = new LinearLayout(this);
            ph.setOrientation(LinearLayout.VERTICAL);
            ph.setGravity(Gravity.CENTER);
            ph.setBackground(round(INNER, 16));
            ImageView ic = icon("directions_car", 72);
            ic.setAlpha(0.35f);
            ph.addView(ic, new LinearLayout.LayoutParams((int) (72 * s), (int) (72 * s)));
            TextView t = tv("Tap to add a photo of your vehicle", 12, MUTED, false);
            t.setSingleLine(false);   // con fuentes anchas (Samsung) se salía por la izquierda
            t.setMaxLines(2);
            t.setGravity(Gravity.CENTER);
            t.setPadding((int) (12 * s), (int) (6 * s), (int) (12 * s), 0);
            ph.addView(t, new LinearLayout.LayoutParams(-1, -2));
            if (152 + dy < 110) t.setVisibility(View.GONE);   // con el velocímetro analógico el recuadro es bajo
            place(card, ph, 18, 82, 264, 152 + dy);
            ph.setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) { pickPhoto(); }
            });
        }

        FrameLayout box = new FrameLayout(this);
        box.setBackground(round(INNER, 16));
        place(card, box, 12, 250 + dy, 276, 118 + gx);
        if (!carSpeed) box.setVisibility(View.GONE);   // se arma igual: setGps y el kilometraje siguen funcionando
        box.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { showTripDialog(); }
        });

        LinearLayout lbl = new LinearLayout(this);
        lbl.setGravity(Gravity.CENTER_VERTICAL);
        ImageView sp = icon("speed", 16);
        sp.setAlpha(0.6f);
        lbl.addView(sp, new LinearLayout.LayoutParams((int) (16 * s), (int) (16 * s)));
        TextView vl = tv("Speed", 13, MUTED, false);
        vl.setPadding((int) (6 * s), 0, 0, 0);
        lbl.addView(vl);
        placeWrap(box, lbl, 16, 12);

        LinearLayout g = new LinearLayout(this);
        g.setGravity(Gravity.CENTER_VERTICAL);
        gpsDot = new View(this);
        gpsDot.setBackground(round(MUTED, 4));
        g.addView(gpsDot, new LinearLayout.LayoutParams((int) (8 * s), (int) (8 * s)));
        gpsTv = tv("GPS", 11, MUTED, false);
        gpsTv.setPadding((int) (6 * s), 0, 0, 0);
        g.addView(gpsTv);
        g.setGravity(Gravity.RIGHT | Gravity.CENTER_VERTICAL);
        place(box, g, 120, 12, 140, 18);

        LinearLayout sv = new LinearLayout(this);
        sv.setBaselineAligned(true);
        speedTv = tv("0", 56, TEXT, true);
        TextView kmh = tv(useMph() ? "mph" : "km/h", 15, MUTED, false);
        kmh.setPadding((int) (8 * s), 0, 0, 0);
        sv.addView(speedTv);
        sv.addView(kmh);
        placeWrap(box, sv, 16, 34);
        carGauge = null;
        if (speedo > 0) {
            lbl.setVisibility(View.GONE);
            sv.setVisibility(View.GONE);
            carGauge = new Gauge(this, s);
            carGauge.setColors(RED, TEXT, SOFT);
            carGauge.setUnit(useMph());
            carGauge.setNumber(speedo == 2);
            // Velocímetro centrado, lo más grande que quepa; debajo (afuera del velocímetro) la barrita del mantenimiento
            float bh = 118 + gx, barH = 32, gaugeH = oilHome ? bh - barH - 8 : bh - 6;
            carGauge.setCompact(true);
            place(box, carGauge, 4, 3, 268, gaugeH);
            g.setGravity(Gravity.RIGHT | Gravity.CENTER_VERTICAL);
            gpsTv.setTextSize(TypedValue.COMPLEX_UNIT_PX, gpsTv.getTextSize() * 10f / 11f);
            box.removeView(g);   // ya estaba puesto: se vuelve a poner en la esquina de arriba a la derecha, fuera del aro
            place(box, g, 178, 4, 90, 16);
            if (oilHome) buildOilStrip(box, 10, bh - barH - 6, 256, barH);
        }
        if (oilHome && speedo == 0) buildOilBadge(box, 0, 0);
        if (!oilHome) { oilValTv = null; oilBar = null; oilBarBg = null; oilLblTv = null; oilIc = null; }
        // Oculta: se arma igual (la velocidad y el aceite siguen actualizándose sin fallar) pero no se muestra.
        if (!showCar) board.removeView(card);
        setGps(false, 0);
    }

    // ───────────────────────── recordatorio de cambio de aceite ─────────────────────────
    // StradaOS no puede leer el odómetro del tablero, así que lo estima: el usuario escribe el kilometraje una vez
    // y StradaOS le suma la distancia recorrida que mide el GPS. Todo se guarda en km; se muestra en km o millas.

    private TextView oilValTv, oilLblTv;
    private ImageView oilIc;
    private View oilBar, oilBarBg;
    private Location odoLast;
    private float odoPending;
    private long odoSavedAt;

    private float odoKm() { return prefs.getFloat("odo_base_km", 0) + prefs.getFloat("odo_gps_m", 0) / 1000f; }
    private boolean oilOn() { return prefs.getBoolean("oil_on", false); }
    private float oilNextKm() { return prefs.getFloat("oil_last_km", 0) + prefs.getFloat("oil_interval_km", 5000); }
    private float toUnit(float km) { return useMph() ? km * 0.621371f : km; }
    private float fromUnit(float v) { return useMph() ? v / 0.621371f : v; }
    private String unit() { return useMph() ? "mi" : "km"; }
    private String fmtDist(float km) {
        return I18n.integer(Math.round(toUnit(km))) + " " + unit();
    }

    /** Distancia medida por el GPS (también con StradaOS detrás de otras apps). */
    private final LocationListener odoListener = new LocationListener() {
        public void onLocationChanged(Location l) {
            try { odoStep(l); } catch (Throwable ignored) { }
        }
        public void onStatusChanged(String p, int st, Bundle e) { }
        public void onProviderEnabled(String p) { }
        public void onProviderDisabled(String p) { }
    };

    private Location tripLastLoc;
    private long tripLastFixMs, tripPrevTickMs, tripFlushedAt;
    private float tripDistM, tripTotalM, tripMaxKmh;
    private double tripTimeS;
    private boolean tripLoaded, tripDirty;

    private void ensureTripLoaded() {
        if (tripLoaded || prefs == null) return;
        tripLoaded = true;
        tripDistM = prefs.getFloat("trip_dist_m", 0f);
        tripTotalM = prefs.getFloat("trip_total_m", 0f);
        tripMaxKmh = prefs.getFloat("trip_max_kmh", 0f);
        tripTimeS = prefs.getFloat("trip_time_s", 0f);
    }

    private void flushTripPrefs() {
        if (!tripDirty || prefs == null) return;
        prefs.edit()
            .putFloat("trip_dist_m", tripDistM)
            .putFloat("trip_total_m", tripTotalM)
            .putFloat("trip_max_kmh", tripMaxKmh)
            .putFloat("trip_time_s", (float) tripTimeS)
            .apply();
        tripDirty = false;
        tripFlushedAt = SystemClock.elapsedRealtime();
    }

    private void recordTripFix(Location l) {
        if (l == null || (l.hasAccuracy() && l.getAccuracy() > 40)) return;
        ensureTripLoaded();
        long tMs = l.getTime() > 0 ? l.getTime() : System.currentTimeMillis();
        if (tMs <= tripLastFixMs) return;
        tripLastFixMs = tMs;

        float instKmh = l.hasSpeed() ? l.getSpeed() * 3.6f : 0f;
        if (instKmh >= 5f && instKmh <= 250f && instKmh > tripMaxKmh) {
            tripMaxKmh = instKmh;
            tripDirty = true;
        }
        if (tripPrevTickMs > 0) {
            double dtTick = (tMs - tripPrevTickMs) / 1000.0;
            if (dtTick > 0 && dtTick <= 15.0 && (l.hasSpeed() && l.getSpeed() >= 0.8f)) {
                tripTimeS += dtTick;
                tripDirty = true;
            }
        }
        tripPrevTickMs = tMs;

        if (tripLastLoc == null) {
            tripLastLoc = l;
        } else {
            float d = tripLastLoc.distanceTo(l);
            double dt = Math.max(1.0, (tMs - tripLastLoc.getTime()) / 1000.0);
            if (dt > 120.0) {
                tripLastLoc = l;
            } else if (d / dt > 70.0) {
                tripLastLoc = l;
            } else if (d >= 15f) {
                tripDistM += d;
                tripTotalM += d;
                tripLastLoc = l;
                tripDirty = true;
            }
        }

        long now = SystemClock.elapsedRealtime();
        if (tripDirty && now - tripFlushedAt > 60000) flushTripPrefs();
    }

    private String fmtTripDist(float meters) {
        double val = useMph() ? meters / 1609.344 : meters / 1000.0;
        String u = useMph() ? "mi" : "km";
        if (val < 100) return String.format(I18n.num, "%.1f %s", val, u);
        return I18n.integer(Math.round(val)) + " " + u;
    }

    private String fmtTripDuration(double secs) {
        long sTotal = Math.max(0L, Math.round(secs));
        long h = sTotal / 3600L;
        long m = (sTotal % 3600L) / 60L;
        long sec = sTotal % 60L;
        if (h > 0) return h + " h " + m + " min";
        if (m > 0) return m + " min " + sec + " s";
        return sec + " s";
    }

    private String fmtTripSpeed(double kmh) {
        double v = useMph() ? kmh * 0.621371 : kmh;
        return I18n.integer(Math.round(v)) + " " + (useMph() ? "mph" : "km/h");
    }

    private void resetTrip() {
        ensureTripLoaded();
        tripDistM = 0f;
        tripTimeS = 0.0;
        tripMaxKmh = 0f;
        tripLastLoc = null;
        tripDirty = true;
        flushTripPrefs();
    }

    private void showTripDialog() {
        ensureTripLoaded();
        double avgKmh = tripTimeS >= 5.0 ? (tripDistM / 1000.0) / (tripTimeS / 3600.0) : 0.0;
        LinearLayout lay = new LinearLayout(this);
        lay.setOrientation(LinearLayout.VERTICAL);
        lay.setPadding((int) (22 * s), (int) (10 * s), (int) (22 * s), (int) (6 * s));
        String[][] rows = {
            {"Trip distance", fmtTripDist(tripDistM)},
            {"Driving time", fmtTripDuration(tripTimeS)},
            {"Average speed", fmtTripSpeed(avgKmh)},
            {"Top speed", fmtTripSpeed(tripMaxKmh)},
            {"Total distance", fmtTripDist(tripTotalM)},
        };
        for (int i = 0; i < rows.length; i++) {
            LinearLayout r = new LinearLayout(this);
            r.setGravity(Gravity.CENTER_VERTICAL);
            r.setPadding(0, (int) (8 * s), 0, (int) (8 * s));
            TextView k = tv(rows[i][0], 14, MUTED, false);
            k.setPadding(0, 0, (int) (12 * s), 0);
            TextView v = tv("", 15, i == 0 ? RED : TEXT, true);
            v.setText(rows[i][1]);
            r.addView(k, new LinearLayout.LayoutParams(0, -2, 1));
            r.addView(v);
            lay.addView(r);
        }
        new TB(this, dlg()).wide()
            .setTitle("Trip computer")
            .setView(lay)
            .setPositiveButton("Close", null)
            .setNeutralButton("Reset trip", new DialogInterface.OnClickListener() {
                public void onClick(DialogInterface d, int w) {
                    resetTrip();
                    toast("Trip reset");
                }
            })
            .show();
    }

    private void odoStep(Location l) {
        if (l == null) return;
        recordTripFix(l);
        if (!odoNeeded()) return;
        if (l.hasAccuracy() && l.getAccuracy() > 40) return;
        if (odoLast == null) { odoLast = l; return; }
        float d = odoLast.distanceTo(l);
        float dt = Math.max(1, (l.getTime() - odoLast.getTime()) / 1000f);
        if (d < 20) return;                                 // ruido del GPS con el carro quieto
        if (d / dt > 70) { odoLast = l; return; }           // salto imposible (> 250 km/h): se descarta
        odoLast = l;
        odoPending += d;
        long now = SystemClock.elapsedRealtime();
        if (odoPending >= 200 || now - odoSavedAt > 60000) {
            prefs.edit().putFloat("odo_gps_m", prefs.getFloat("odo_gps_m", 0) + odoPending).apply();
            odoPending = 0;
            odoSavedAt = now;
            updateOilBadge();
        }
    }

    private boolean odoRunning;

    /** Solo escucha el GPS en segundo plano si el recordatorio está activo. */
    private void startOdo() {
        boolean want = odoNeeded();
        if (want == odoRunning) return;
        try {
            if (want) lm.requestLocationUpdates(LocationManager.GPS_PROVIDER, 2000, 10, odoListener);
            else lm.removeUpdates(odoListener);
            odoRunning = want;
        } catch (Throwable ignored) { }
        odoLast = null;
    }

    private void buildOilBadge(FrameLayout box, float oy, float ox) {
        View sep = new View(this);
        sep.setBackgroundColor(BTN);
        place(box, sep, 166 + ox, 40 + oy, 1, 62);
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        LinearLayout top = new LinearLayout(this);
        top.setGravity(Gravity.CENTER_VERTICAL);
        ImageView ic = icon("water_drop", 13);
        ic.setAlpha(0.6f);
        top.addView(ic, new LinearLayout.LayoutParams((int) (13 * s), (int) (13 * s)));
        TextView t = tv("Oil", 11, MUTED, false);
        t.setPadding((int) (4 * s), 0, 0, 0);
        t.setEllipsize(android.text.TextUtils.TruncateAt.END);
        top.addView(t, new LinearLayout.LayoutParams(0, -2, 1));
        oilLblTv = t;
        oilIc = ic;
        col.addView(top);
        oilValTv = tv("", 14, TEXT, true);
        oilValTv.setPadding(0, (int) (5 * s), 0, (int) (6 * s));
        col.addView(oilValTv);
        FrameLayout bar = new FrameLayout(this);
        oilBarBg = bar;
        bar.setBackground(round(BTN, 2));
        oilBar = new View(this);
        bar.addView(oilBar, new FrameLayout.LayoutParams(0, -1));
        col.addView(bar, new LinearLayout.LayoutParams(-1, (int) (4 * s)));
        place(box, col, 176 + ox, 44 + oy, 88 - ox, 58);
        col.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { badgeMenu(); } });
        updateOilBadge();
    }

    /** Barrita del mantenimiento debajo del velocímetro analógico o mixto (2.20.1): ícono, nombre, lo que falta y la barra. */
    private void buildOilStrip(FrameLayout box, float x, float y, float w, float h) {
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setBackground(round(BTN, 9));
        col.setPadding((int) (10 * s), (int) (4 * s), (int) (10 * s), (int) (5 * s));
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        ImageView ic = icon("water_drop", 14);
        ic.setAlpha(0.7f);
        row.addView(ic, new LinearLayout.LayoutParams((int) (14 * s), (int) (14 * s)));
        TextView t = tv("Oil", 12, MUTED, false);
        t.setPadding((int) (6 * s), 0, (int) (6 * s), 0);
        t.setSingleLine(true);
        t.setEllipsize(android.text.TextUtils.TruncateAt.END);
        row.addView(t, new LinearLayout.LayoutParams(0, -2, 1));
        oilLblTv = t;
        oilIc = ic;
        oilValTv = tv("", 13, TEXT, true);
        oilValTv.setSingleLine(true);
        row.addView(oilValTv, new LinearLayout.LayoutParams(-2, -2));
        col.addView(row, new LinearLayout.LayoutParams(-1, 0, 1));
        FrameLayout bar = new FrameLayout(this);
        oilBarBg = bar;
        bar.setBackground(round(CARD, 2));
        oilBar = new View(this);
        bar.addView(oilBar, new FrameLayout.LayoutParams(0, -1));
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(-1, (int) (3 * s));
        blp.topMargin = (int) (2 * s);
        col.addView(bar, blp);
        place(box, col, x, y, w, h);
        col.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { badgeMenu(); } });
        updateOilBadge();
    }

    private void updateOilBadge() {
        startOdo();
        // 2.20: con mantenimientos propios, el recuadro y la barra de arriba muestran el más próximo
        int ni = nearestMaint();
        badgeTask = ni;
        if (ni >= 0) { showTaskBadge(ni); return; }
        if (oilLblTv != null) { oilLblTv.setText(I18n.t("Oil")); oilIc.setImageBitmap(asset("ic/water_drop.png")); }
        setTopIcon("water_drop");
        if (topOilTv != null) {
            float l = oilNextKm() - odoKm();
            float iv = Math.max(1, prefs.getFloat("oil_interval_km", 5000));
            if (!oilOn()) { topOilTv.setText(I18n.t("Oil: set up")); topOilTv.setTextColor(MUTED); }
            else if (Math.round(toUnit(l)) <= 0) { topOilTv.setText(I18n.t("Change the oil!")); topOilTv.setTextColor(RED); }
            else { topOilTv.setText(I18n.t("Oil: " + fmtDist(l))); topOilTv.setTextColor(l < iv * 0.1f ? RED : TEXT); }
        }
        if (oilValTv == null) return;
        if (!oilOn()) {
            oilValTv.setText(I18n.t("Set up"));
            oilValTv.setTextColor(MUTED);
            oilBarBg.setVisibility(View.INVISIBLE);
            return;
        }
        float left = oilNextKm() - odoKm();
        float interval = Math.max(1, prefs.getFloat("oil_interval_km", 5000));
        oilBarBg.setVisibility(View.VISIBLE);
        if (Math.round(toUnit(left)) <= 0) {          // también si falta menos de medio km (no mostrar «0 km»)
            oilValTv.setText(I18n.t("Change it!"));
            oilValTv.setTextColor(RED);
        } else {
            oilValTv.setText(fmtDist(left));
            oilValTv.setTextColor(left < interval * 0.1f ? RED : TEXT);
        }
        final float used = Math.max(0, Math.min(1, 1 - left / interval));
        oilBarBg.post(new Runnable() { public void run() {
            ViewGroup.LayoutParams lp = oilBar.getLayoutParams();
            lp.width = Math.max((int) (2 * s), (int) (oilBarBg.getWidth() * used));
            oilBar.setLayoutParams(lp);
            oilBar.setBackground(round(used >= 0.9f ? RED : 0xFF2DBE6C, 2));
        }});
    }

    /** Toca el recuadro de aceite (o Ajustes → Tu vehículo). */
    private void oilMenu() {
        if (!oilOn()) { oilSetup(); return; }
        float left = oilNextKm() - odoKm();
        String head = I18n.t("Estimated odometer") + ": ≈ " + fmtDist(odoKm()) + "\n"
            + I18n.t("Last change") + ": " + fmtDist(prefs.getFloat("oil_last_km", 0)) + "\n"
            + I18n.t("Next change") + ": " + fmtDist(oilNextKm())
            + "\n" + (Math.round(toUnit(left)) > 0 ? I18n.t(fmtDist(left) + " to go") : I18n.t("It's due!"));
        LinearLayout ht = new LinearLayout(this);
        ht.setOrientation(LinearLayout.VERTICAL);
        int hp = (int) (22 * s);
        ht.setPadding(hp, hp, hp, (int) (6 * s));
        ht.addView(tv("Oil change", 19, TEXT, true));
        TextView hs = tv(head, 14, MUTED, false);
        hs.setSingleLine(false);
        hs.setMaxLines(5);
        hs.setLineSpacing(3 * s, 1f);
        hs.setPadding(0, (int) (6 * s), 0, 0);
        ht.addView(hs);
        new TB(this, dlg())
            .setCustomTitle(ht)
            .setItems(new String[]{"I've done the oil change", "Correct the current odometer", "Correct the last change", "Change how often it's done", "Turn off the reminder"},
                new DialogInterface.OnClickListener() { public void onClick(DialogInterface d, int w) {
                    if (w == 0) oilDone();
                    else if (w == 1) askOdo(null);
                    else if (w == 2) askLast(null);
                    else if (w == 3) askInterval(null);
                    else { prefs.edit().putBoolean("oil_on", false).apply(); updateOilBadge(); if (settingsView != null) showSettings(settingsCat); }
                }})
            .setNegativeButton("Close", null)
            .show();
    }

    /** Primera vez: kilometraje actual, cada cuánto y cuándo fue el último cambio. */
    private void oilSetup() {
        new TB(this, dlg())
            .setTitle("Oil change reminder")
            .setMessage("Crux cannot read the car's dashboard odometer. Enter it once and Crux will add the distance you drive using GPS, so it can remind you when it is due.\n\nNow and then you can update it with the real dashboard reading.")
            .setPositiveButton("Start", new DialogInterface.OnClickListener() { public void onClick(DialogInterface d, int w) {
                askOilUnit(new Runnable() { public void run() {
                    askOdo(new Runnable() { public void run() {
                        askInterval(new Runnable() { public void run() {
                            askLast(new Runnable() { public void run() {
                                prefs.edit().putBoolean("oil_on", true).apply();
                                updateOilBadge();
                                toast(I18n.t("Next change") + ": " + fmtDist(oilNextKm()));
                                if (settingsView != null) showSettings(settingsCat);
                            }});
                        }});
                    }});
                }});
            }})
            .setNegativeButton("Cancel", null)
            .show();
    }

    /**
     * Unidad del tablero. En automático se decide por el idioma del sistema y casi todas las pantallas chinas vienen en
     * inglés de EE. UU. (= millas): por eso, antes de pedir números, se pregunta una vez y queda fija (issue #7).
     */
    private void askOilUnit(final Runnable next) {
        if (!"auto".equals(prefs.getString("speed_unit", "auto"))) { next.run(); return; }
        new TB(this, dlg())
            .setTitle("Does your dashboard show kilometers or miles?")
            .setItems(new String[]{"Kilometers (km)", "Miles (mi)"}, new DialogInterface.OnClickListener() { public void onClick(DialogInterface d, int w) {
                prefs.edit().putString("speed_unit", w == 1 ? "mph" : "kmh").apply();
                next.run();
            }})
            .setNegativeButton("Cancel", null)
            .show();
    }

    /** Kilometraje del último cambio de aceite, sin tocar el kilometraje actual. Avisa si queda por encima del actual. */
    private void askLast(final Runnable next) {
        float def = prefs.contains("oil_last_km") ? toUnit(prefs.getFloat("oil_last_km", 0)) : toUnit(odoKm());
        askNumber(I18n.t("Odometer at the last oil change (" + unit() + ")"), def, new NumCb() { public void on(float v) {
            saveLast(fromUnit(v), next);
        }});
    }

    private void saveLast(final float km, final Runnable next) {
        final Runnable save = new Runnable() { public void run() {
            prefs.edit().putFloat("oil_last_km", km).putFloat("oil_snooze_km", 0).apply();
            updateOilBadge();
            if (next != null) next.run();
            else {
                toast(I18n.t("Next change") + ": " + fmtDist(oilNextKm()));
                if (settingsView != null) showSettings(settingsCat);
            }
        }};
        // Más de 100 km por encima del kilometraje actual: casi seguro es un error de unidad o de dígitos.
        if (prefs.contains("odo_base_km") && km > odoKm() + 100) {
            new TB(Main.this, dlg())
                .setTitle("Check the last change")
                .setMessage(I18n.t("The last change (" + fmtDist(km) + ") is higher than the current odometer (" + fmtDist(odoKm()) + "). Did you type it in a different unit?"))
                .setPositiveButton("Correct", new DialogInterface.OnClickListener() { public void onClick(DialogInterface d, int w) { askLast(next); } })
                .setNegativeButton("Save anyway", new DialogInterface.OnClickListener() { public void onClick(DialogInterface d, int w) { save.run(); } })
                .show();
        } else save.run();
    }

    private void askOdo(final Runnable next) {
        askNumber(I18n.t("Current dashboard odometer") + " (" + unit() + ")", prefs.contains("odo_base_km") ? toUnit(odoKm()) : -1, new NumCb() { public void on(float v) {
            prefs.edit().putFloat("odo_base_km", fromUnit(v)).putFloat("odo_gps_m", 0).apply();
            odoPending = 0;
            updateOilBadge();
            if (next != null) next.run(); else if (settingsView != null) showSettings(settingsCat);
        }});
    }

    private void askInterval(final Runnable next) {
        float def = prefs.contains("oil_interval_km") ? toUnit(prefs.getFloat("oil_interval_km", 5000)) : (useMph() ? 3000 : 5000);
        askNumber(I18n.t("How many " + unit() + " between oil changes?"), def, new NumCb() { public void on(float v) {
            if (v < 100) { toast("Enter a valid number"); return; }
            prefs.edit().putFloat("oil_interval_km", fromUnit(v)).putFloat("oil_snooze_km", 0).apply();
            updateOilBadge();
            if (next != null) next.run(); else if (settingsView != null) showSettings(settingsCat);
        }});
    }

    /** «Ya lo hice»: confirma el kilometraje real y reinicia el conteo. */
    private void oilDone() {
        askNumber(I18n.t("Dashboard odometer at the change") + " (" + unit() + ")", toUnit(odoKm()), new NumCb() { public void on(float v) {
            float km = fromUnit(v);
            prefs.edit().putFloat("odo_base_km", km).putFloat("odo_gps_m", 0).putFloat("oil_last_km", km).putFloat("oil_snooze_km", 0).apply();
            odoPending = 0;
            updateOilBadge();
            toast(I18n.t("Next change") + ": " + fmtDist(oilNextKm()));
            if (settingsView != null) showSettings(settingsCat);
        }});
    }

    /** Aviso en el inicio cuando toca el cambio. «Aún no» lo vuelve a mostrar tras 100 km (60 mi). */
    private android.app.Dialog oilDlg;
    private static boolean oilLater;   // cerró el aviso sin elegir: se vuelve a mostrar la próxima vez que abra StradaOS

    private boolean oilAlert() {
        if (oilLater || (oilDlg != null && oilDlg.isShowing())) return false;
        if (!oilOn() || !prefs.contains("odo_base_km")) return false;
        float now = odoKm();
        if (now < oilNextKm() || now < prefs.getFloat("oil_snooze_km", 0)) return false;
        oilDlg = new TB(this, dlg())
            .setTitle("Time for an oil change")
            .setMessage(I18n.t("The estimated odometer is ≈ " + fmtDist(now) + " and the oil change is due (every " + fmtDist(prefs.getFloat("oil_interval_km", 5000)) + ").")
                + "\n\n" + I18n.t("Have you done it?"))
            .setPositiveButton("Done", new DialogInterface.OnClickListener() { public void onClick(DialogInterface d, int w) { oilDone(); } })
            .setNegativeButton("Not yet", new DialogInterface.OnClickListener() { public void onClick(DialogInterface d, int w) {
                prefs.edit().putFloat("oil_snooze_km", odoKm() + (useMph() ? 60 / 0.621371f : 100)).apply();
            }})
            .setOnCancelListener(new DialogInterface.OnCancelListener() { public void onCancel(DialogInterface d) { oilLater = true; } })
            .show();
        return true;
    }

    // ───────────────────────── mantenimientos a medida (2.20) ─────────────────────────
    // Tareas propias además del aceite: cada X km, cada N meses o lo que llegue primero. Se guardan como JSON en
    // «maint»: t (plantilla) o n (nombre propio), km (intervalo, 0 = no), mo (meses, 0 = no), lkm (km de la última
    // vez), ld (fecha de la última vez, ms), sz / sd (aviso pospuesto hasta ese km / esa fecha).
    // 2.20.1: también cada N días o semanas: dd (intervalo en días) y tu ("d" o "w"); en ese caso mo = 0.
    // Por meses se sigue guardando en «mo» como antes, así que lo ya configurado no cambia.
    // En las plantillas, la columna de tiempo es meses ("12") o lleva unidad ("2w" = cada 2 semanas, "10d").

    static final String[][] MAINT_TEMPLATES = {
        {"air", "Air filter", "15000", "12", "air"},
        {"fuelfilter", "Fuel filter", "40000", "0", "filter_alt"},
        {"plugs", "Spark plugs", "30000", "0", "electric_bolt"},
        {"brakes", "Brake pads", "25000", "0", "album"},
        {"brakefluid", "Brake fluid", "0", "24", "opacity"},
        {"coolant", "Coolant", "40000", "24", "severe_cold"},
        {"belt", "Timing belt", "60000", "60", "settings"},
        {"rotation", "Tire rotation", "10000", "0", "autorenew"},
        {"align", "Alignment and balancing", "10000", "6", "tire_repair"},
        {"battery", "Battery check", "0", "12", "battery_charging_full"},
        {"ac", "Air conditioning", "0", "12", "ac_unit"},
        {"insurance", "Mandatory insurance", "0", "12", "verified_user"},
        {"inspection", "Vehicle inspection", "0", "12", "fact_check"},
        {"wash", "Car wash", "0", "2w", "local_car_wash"},
    };
    /** Íconos para elegir al crear un mantenimiento. */
    static final String[] MAINT_ICONS = {"build", "car_repair", "oil_barrel", "air", "filter_alt", "electric_bolt", "album", "opacity",
        "severe_cold", "thermostat", "settings", "autorenew", "tire_repair", "battery_charging_full", "ac_unit", "lightbulb",
        "local_gas_station", "local_car_wash", "cleaning_services", "handyman", "verified_user", "fact_check", "water_drop", "speed"};
    private static final double MONTH_MS = 30.44 * 86400000d;
    private int badgeTask = -1;
    private static boolean maintLater;

    private List<org.json.JSONObject> maint() {
        List<org.json.JSONObject> out = new ArrayList<org.json.JSONObject>();
        try {
            org.json.JSONArray a = new org.json.JSONArray(prefs.getString("maint", "[]"));
            for (int i = 0; i < a.length(); i++) out.add(a.getJSONObject(i));
        } catch (Throwable ignored) { }
        return out;
    }

    private void saveMaint(List<org.json.JSONObject> l) {
        org.json.JSONArray a = new org.json.JSONArray();
        for (org.json.JSONObject o : l) a.put(o);
        prefs.edit().putString("maint", a.toString()).apply();
        updateOilBadge();
    }

    private String taskIcon(org.json.JSONObject o) {
        String ic = o.optString("ic", "");
        if (ic.length() > 0) return ic;
        String t = o.optString("t", "");
        for (String[] tp : MAINT_TEMPLATES) if (tp[0].equals(t)) return tp[4];
        return "build";
    }

    interface StrCb { void on(String v); }

    /** Cuadrícula de íconos de mantenimiento (2.20, Andrés): para reconocer cada uno sin leer. */
    private void pickIcon(String cur, final StrCb cb) {
        final android.app.AlertDialog[] dref = new android.app.AlertDialog[1];
        LinearLayout grid = new LinearLayout(this);
        grid.setOrientation(LinearLayout.VERTICAL);
        int pad = (int) (16 * s);
        grid.setPadding(pad, pad / 2, pad, pad / 2);
        LinearLayout rowL = null;
        for (int i = 0; i < MAINT_ICONS.length; i++) {
            if (i % 6 == 0) { rowL = new LinearLayout(this); rowL.setGravity(Gravity.CENTER); grid.addView(rowL); }
            final String ic = MAINT_ICONS[i];
            FrameLayout cell = new FrameLayout(this);
            cell.setBackground(round(ic.equals(cur) ? RED : BTN, 14));
            ImageView iv = icon(ic, 26);
            if (ic.equals(cur)) iv.setColorFilter(Color.WHITE);
            FrameLayout.LayoutParams ilp = new FrameLayout.LayoutParams((int) (26 * s), (int) (26 * s));
            ilp.gravity = Gravity.CENTER;
            cell.addView(iv, ilp);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams((int) (52 * s), (int) (52 * s));
            lp.setMargins((int) (5 * s), (int) (5 * s), (int) (5 * s), (int) (5 * s));
            rowL.addView(cell, lp);
            cell.setOnClickListener(new View.OnClickListener() { public void onClick(View v) {
                if (dref[0] != null) try { dref[0].dismiss(); } catch (Throwable ignored) { }
                cb.on(ic);
            }});
        }
        android.widget.ScrollView sv = new android.widget.ScrollView(this);
        sv.addView(grid);
        dref[0] = new TB(this, dlg()).setTitle("Choose an icon").setView(sv).setNegativeButton("Cancel", null).show();
    }

    private String taskName(org.json.JSONObject o) {
        String n = o.optString("n", "");
        if (n.length() > 0) return n;
        String t = o.optString("t", "");
        for (String[] tp : MAINT_TEMPLATES) if (tp[0].equals(t)) return I18n.t(tp[1]);
        return I18n.t("Maintenance");
    }

    /** El odómetro estimado se necesita para el aceite o para alguna tarea por kilómetros. */
    private boolean odoNeeded() {
        if (oilOn()) return true;
        for (org.json.JSONObject o : maint()) if (o.optDouble("km", 0) > 0) return true;
        return false;
    }

    private double taskKmLeft(org.json.JSONObject o) { return o.optDouble("lkm", 0) + o.optDouble("km", 0) - odoKm(); }
    private double taskDaysLeft(org.json.JSONObject o) {
        return (o.optLong("ld", 0) + taskDays(o) * 86400000d - System.currentTimeMillis()) / 86400000d;
    }

    /** Intervalo de tiempo en días (0 = no va por tiempo). */
    private double taskDays(org.json.JSONObject o) {
        double dd = o.optDouble("dd", 0);
        return dd > 0 ? dd : o.optDouble("mo", 0) * MONTH_MS / 86400000d;
    }
    /** Unidad con la que se configuró: 'd' días, 'w' semanas, 'm' meses. */
    private char taskUnit(org.json.JSONObject o) {
        if (o.optDouble("dd", 0) <= 0) return 'm';
        return "w".equals(o.optString("tu", "")) ? 'w' : 'd';
    }
    /** El número que escribió el usuario (en su unidad). */
    private long taskTimeN(org.json.JSONObject o) {
        char u = taskUnit(o);
        return Math.round(u == 'm' ? o.optDouble("mo", 0) : u == 'w' ? o.optDouble("dd", 0) / 7 : o.optDouble("dd", 0));
    }
    private void setTaskTime(org.json.JSONObject o, double n, char u) {
        try {
            o.remove("dd"); o.remove("tu");
            if (n <= 0) { o.put("mo", 0); return; }
            if (u == 'm') { o.put("mo", n); return; }
            o.put("mo", 0).put("dd", u == 'w' ? n * 7 : n).put("tu", String.valueOf(u));
        } catch (Throwable ignored) { }
    }
    /** Tiempo de una plantilla: "12" (meses), "2w" (semanas) o "10d" (días). */
    private void setTaskTime(org.json.JSONObject o, String tp) {
        char u = 'm';
        if (tp.endsWith("w") || tp.endsWith("d")) { u = tp.charAt(tp.length() - 1); tp = tp.substring(0, tp.length() - 1); }
        setTaskTime(o, Double.parseDouble(tp), u);
    }
    private static String timeText(long n, char u) {
        if (u == 'd') return n == 1 ? "every day" : "every " + n + " days";
        if (u == 'w') return n == 1 ? "every week" : "every " + n + " weeks";
        return n == 1 ? "every month" : "every " + n + " months";
    }

    /** Qué tan cerca está (1 = recién hecho, 0 o menos = ya toca), por km o por fecha, lo que llegue primero. */
    private double taskFrac(org.json.JSONObject o) {
        double f = 9;
        double km = o.optDouble("km", 0), days = taskDays(o);
        if (km > 0 && prefs.contains("odo_base_km")) f = Math.min(f, taskKmLeft(o) / km);
        if (days > 0) f = Math.min(f, taskDaysLeft(o) / days);
        return f;
    }

    private String taskLeftText(org.json.JSONObject o) {
        double km = o.optDouble("km", 0), days = taskDays(o);
        boolean byKm = km > 0 && prefs.contains("odo_base_km");
        boolean useKm = byKm && (days <= 0 || taskKmLeft(o) / km <= taskDaysLeft(o) / days);
        if (taskFrac(o) <= 0) return I18n.t("It's due!");
        if (useKm) return fmtDist((float) taskKmLeft(o));
        long d = Math.round(Math.ceil(taskDaysLeft(o)));
        if (d >= 60) return I18n.t(I18n.integer(Math.round(d / 30.44)) + " meses");
        return I18n.t(I18n.integer(d) + (d == 1 ? " day" : " days"));
    }

    private String taskEvery(org.json.JSONObject o) {
        double km = o.optDouble("km", 0);
        String a = km > 0 ? I18n.t("Every " + fmtDist((float) km)) : "";
        long tn = taskTimeN(o);
        String b = taskDays(o) > 0 ? I18n.t(timeText(tn, taskUnit(o)).replace(String.valueOf(tn), I18n.integer(tn))) : "";
        if (a.length() > 0 && b.length() > 0) return a + " · " + b + " " + I18n.t("(whichever first)");
        return a.length() > 0 ? a : b.length() > 0 ? Character.toUpperCase(b.charAt(0)) + b.substring(1) : "";
    }

    /**
     * El mantenimiento que más se acerca (índice), o -1 si es el aceite o no hay tareas. El aceite compite con la
     * misma medida (fracción que falta), así que sin tareas propias todo se ve exactamente como antes.
     */
    private int nearestMaint() {
        List<org.json.JSONObject> l = maint();
        if (l.isEmpty()) return -1;
        double best = oilOn() ? (oilNextKm() - odoKm()) / Math.max(1, prefs.getFloat("oil_interval_km", 5000)) : 99;
        int bi = -1;
        for (int i = 0; i < l.size(); i++) {
            double f = taskFrac(l.get(i));
            if (f < best) { best = f; bi = i; }
        }
        return bi;
    }

    /** Ícono de la píldora de arriba (aceite o el mantenimiento que se esté mostrando). */
    private String topIconName;
    private void setTopIcon(String name) {
        if (topOilTv == null || name.equals(topIconName) && topOilTv.getCompoundDrawables()[0] != null) return;
        topIconName = name;
        android.graphics.drawable.BitmapDrawable di = new android.graphics.drawable.BitmapDrawable(getResources(), asset("ic/" + name + ".png"));
        di.setBounds(0, 0, (int) (14 * s), (int) (14 * s));
        if (ICON != 0xFFFFFFFF) di.setColorFilter(ICON, android.graphics.PorterDuff.Mode.SRC_IN);
        topOilTv.setCompoundDrawables(di, null, null, null);
    }

    private void showTaskBadge(int i) {
        org.json.JSONObject o = maint().get(i);
        double f = taskFrac(o);
        String left = taskLeftText(o);
        boolean due = f <= 0, warn = f < 0.1;
        if (topOilTv != null) {
            setTopIcon(taskIcon(o));
            topOilTv.setText(due ? I18n.t("Due: " + taskName(o) + "!") : taskName(o) + ": " + left);
            topOilTv.setTextColor(warn ? RED : TEXT);
        }
        if (oilValTv == null) return;
        oilLblTv.setText(taskName(o));
        oilIc.setImageBitmap(asset("ic/" + taskIcon(o) + ".png"));
        oilValTv.setText(left);
        oilValTv.setTextColor(warn ? RED : TEXT);
        oilBarBg.setVisibility(View.VISIBLE);
        final float used = (float) Math.max(0, Math.min(1, 1 - f));
        oilBarBg.post(new Runnable() { public void run() {
            ViewGroup.LayoutParams lp = oilBar.getLayoutParams();
            lp.width = Math.max((int) (2 * s), (int) (oilBarBg.getWidth() * used));
            oilBar.setLayoutParams(lp);
            oilBar.setBackground(round(used >= 0.9f ? RED : 0xFF2DBE6C, 2));
        }});
    }

    /** Toque en el recuadro del inicio: el aceite o el mantenimiento que se esté mostrando. */
    private void badgeMenu() {
        if (badgeTask >= 0 && badgeTask < maint().size()) taskMenu(badgeTask);
        else oilMenu();
    }

    /** Aviso en el inicio cuando toca una tarea. «Aún no»: otra vez en 100 km o en 7 días. */
    private boolean maintAlert() {
        if (maintLater || oilLater || (oilDlg != null && oilDlg.isShowing())) return false;
        final List<org.json.JSONObject> l = maint();
        long now = System.currentTimeMillis();
        for (int i = 0; i < l.size(); i++) {
            final org.json.JSONObject o = l.get(i);
            if (taskFrac(o) > 0) continue;
            if (o.optDouble("sz", 0) > odoKm() || o.optLong("sd", 0) > now) continue;
            final int idx = i;
            oilDlg = new TB(this, dlg())
                .setTitle(I18n.t("Time for: " + taskName(o)))
                .setMessage(I18n.t(taskEvery(o)) + "\n\n" + I18n.t("Have you done it?"))
                .setPositiveButton("Done", new DialogInterface.OnClickListener() { public void onClick(DialogInterface d, int w) { taskDone(idx, null); } })
                .setNegativeButton("Not yet", new DialogInterface.OnClickListener() { public void onClick(DialogInterface d, int w) {
                    try {
                        List<org.json.JSONObject> l2 = maint();
                        org.json.JSONObject t = l2.get(idx);
                        t.put("sz", odoKm() + (useMph() ? 60 / 0.621371f : 100));
                        t.put("sd", System.currentTimeMillis() + 7 * 86400000L);
                        saveMaint(l2);
                    } catch (Throwable ignored) { }
                }})
                .setOnCancelListener(new DialogInterface.OnCancelListener() { public void onCancel(DialogInterface d) { maintLater = true; } })
                .show();
            return true;
        }
        return false;
    }

    /** Ajustes → Tu vehículo → Otros mantenimientos. */
    private void maintSection(LinearLayout body) {
        LinearLayout m = section(body, "Other maintenance");
        List<org.json.JSONObject> l = maint();
        for (int i = 0; i < l.size(); i++) {
            final int idx = i;
            org.json.JSONObject o = l.get(i);
            rowIc(m, taskIcon(o), taskName(o), taskEvery(o), taskLeftText(o), new Runnable() { public void run() { taskMenu(idx); } });
        }
        rowIc(m, "add_circle", "Add maintenance", "Filters, spark plugs, brakes, belt, insurance… Reminds you by distance, by time or whichever comes first", null,
            new Runnable() { public void run() { addTask(); } });
    }

    private void addTask() {
        final String[] names = new String[MAINT_TEMPLATES.length + 1];
        for (int i = 0; i < MAINT_TEMPLATES.length; i++) names[i] = I18n.t(MAINT_TEMPLATES[i][1]);
        names[MAINT_TEMPLATES.length] = I18n.t("Other (type the name)");
        new TB(this, dlg()).raw()
            .setTitle(I18n.t("Add maintenance"))
            .setItems(names, new DialogInterface.OnClickListener() { public void onClick(DialogInterface d, int w) {
                final org.json.JSONObject o = new org.json.JSONObject();
                try {
                    if (w < MAINT_TEMPLATES.length) {
                        String[] tp = MAINT_TEMPLATES[w];
                        o.put("t", tp[0]).put("km", Double.parseDouble(tp[2]));
                        setTaskTime(o, tp[3]);
                        pickIcon(tp[4], new StrCb() { public void on(String ic) {
                            try { o.put("ic", ic); } catch (Throwable ignored) { }
                            taskSchedule(o, -1);
                        }});
                    } else {
                        askText(I18n.t("Maintenance name"), "", new TextCb() { public void on(String v) {
                            if (v.trim().length() == 0) return;
                            try { o.put("n", v.trim()).put("km", 10000).put("mo", 12); } catch (Throwable ignored) { }
                            pickIcon("build", new StrCb() { public void on(String ic) {
                                try { o.put("ic", ic); } catch (Throwable ignored) { }
                                taskSchedule(o, -1);
                            }});
                        }});
                    }
                } catch (Throwable ignored) { }
            }})
            .setNegativeButton(I18n.t("Cancel"), null)
            .show();
    }

    /** Cada cuánto: por km, por tiempo o lo que llegue primero; después, la última vez. idx = -1 si es nueva. */
    private void taskSchedule(final org.json.JSONObject o, final int idx) {
        final double km0 = o.optDouble("km", 0), mo0 = taskDays(o);
        final long n0 = taskTimeN(o);
        final char u0 = taskUnit(o);
        int sel = km0 > 0 && mo0 > 0 ? 2 : mo0 > 0 ? 1 : 0;
        String[] opts = {I18n.t("By distance"), I18n.t("By time"), I18n.t("Whichever comes first")};
        new TB(this, dlg()).raw()
            .setTitle(taskName(o))
            .setSingleChoiceItems(opts, sel, new DialogInterface.OnClickListener() { public void onClick(DialogInterface d, final int w) {
                d.dismiss();
                final Runnable askMonths = new Runnable() { public void run() {
                    if (w == 0) { setTaskTime(o, 0, 'm'); taskLast(o, idx); return; }
                    askTime(I18n.t("How often?"), mo0 > 0 ? n0 : 12, mo0 > 0 ? u0 : 'm', new TimeCb() { public void on(long n, char u) {
                        setTaskTime(o, n, u);
                        taskLast(o, idx);
                    }});
                }};
                if (w == 1) { try { o.put("km", 0); } catch (Throwable ignored) { } askMonths.run(); return; }
                final Runnable askKm = new Runnable() { public void run() {
                    askNumber(I18n.t("Every how many " + unit() + "?"), km0 > 0 ? toUnit((float) km0) : (useMph() ? 6000 : 10000), new NumCb() { public void on(float v) {
                        if (v < 100) { toast("Enter a valid number"); return; }
                        try { o.put("km", fromUnit(v)); } catch (Throwable ignored) { }
                        askMonths.run();
                    }});
                }};
                // las tareas por km necesitan el kilometraje del tablero (el mismo del aceite)
                if (!prefs.contains("odo_base_km")) {
                    new TB(Main.this, dlg())
                        .setTitle("Dashboard odometer")
                        .setMessage("Crux can't read the car's odometer. Type it once and Crux adds what you drive using GPS.")
                        .setPositiveButton("Type it", new DialogInterface.OnClickListener() { public void onClick(DialogInterface dd, int ww) {
                            askOilUnit(new Runnable() { public void run() { askOdo(askKm); } });
                        }})
                        .setNegativeButton("Cancel", null)
                        .show();
                } else askKm.run();
            }})
            .show();
    }

    /** Última vez: kilometraje (si va por km) y fecha (si va por tiempo). */
    private void taskLast(final org.json.JSONObject o, final int idx) {
        // En Android 4.x el selector de fecha avisa dos veces (al tocar Listo y al cerrarse): se guarda una sola vez
        final boolean[] saved = {false};
        final Runnable finish = new Runnable() { public void run() {
            if (saved[0]) return;
            saved[0] = true;
            try { o.remove("sz"); o.remove("sd"); } catch (Throwable ignored) { }
            List<org.json.JSONObject> l = maint();
            if (idx >= 0 && idx < l.size()) l.set(idx, o); else l.add(o);
            saveMaint(l);
            toast(taskName(o) + ": " + taskLeftText(o));
            if (settingsView != null) showSettings(settingsCat);
        }};
        final Runnable askDate = new Runnable() { public void run() {
            if (taskDays(o) <= 0) { finish.run(); return; }
            pickDate("When was the last time?", o.optLong("ld", 0), new LongCb() { public void on(long when) {
                try { o.put("ld", Math.min(System.currentTimeMillis(), when)); } catch (Throwable ignored) { }
                finish.run();
            }});
        }};
        if (o.optDouble("km", 0) > 0) {
            float def = o.has("lkm") ? toUnit((float) o.optDouble("lkm", 0)) : toUnit(odoKm());
            askNumber(I18n.t("At how many " + unit() + " was the last time?"), def, new NumCb() { public void on(float v) {
                try { o.put("lkm", fromUnit(v)); } catch (Throwable ignored) { }
                askDate.run();
            }});
        } else askDate.run();
    }

    private void taskMenu(final int idx) {
        final List<org.json.JSONObject> l = maint();
        if (idx < 0 || idx >= l.size()) return;
        final org.json.JSONObject o = l.get(idx);
        StringBuilder head = new StringBuilder(taskEvery(o));
        if (o.optDouble("km", 0) > 0) head.append("\n").append(I18n.t("Last time")).append(": ").append(fmtDist((float) o.optDouble("lkm", 0)));
        if (taskDays(o) > 0 && o.optLong("ld", 0) > 0)
            head.append(o.optDouble("km", 0) > 0 ? " · " : "\n" + I18n.t("Last time") + ": ").append(I18n.sdf("d MMM yyyy").format(new Date(o.optLong("ld", 0))));
        head.append("\n").append(taskFrac(o) <= 0 ? I18n.t("It's due!") : I18n.t(taskLeftText(o) + " to go"));
        LinearLayout ht = new LinearLayout(this);
        ht.setOrientation(LinearLayout.VERTICAL);
        int hp = (int) (22 * s);
        ht.setPadding(hp, hp, hp, (int) (6 * s));
        LinearLayout tt = new LinearLayout(this);
        tt.setGravity(Gravity.CENTER_VERTICAL);
        ImageView ti = icon(taskIcon(o), 24);
        ti.setColorFilter(RED);
        tt.addView(ti, new LinearLayout.LayoutParams((int) (24 * s), (int) (24 * s)));
        TextView tn = tv(taskName(o), 19, TEXT, true);
        tn.setPadding((int) (10 * s), 0, 0, 0);
        tt.addView(tn);
        ht.addView(tt);
        TextView hs = tv(head.toString(), 14, MUTED, false);
        hs.setSingleLine(false);
        hs.setMaxLines(5);
        hs.setLineSpacing(3 * s, 1f);
        hs.setPadding(0, (int) (6 * s), 0, 0);
        ht.addView(hs);
        new TB(this, dlg())
            .setCustomTitle(ht)
            .setItems(new String[]{"Done", "Change how often", "Fix the last time", "Rename", "Change the icon", "Clear"},
                new DialogInterface.OnClickListener() { public void onClick(DialogInterface d, int w) {
                    if (w == 0) taskDone(idx, null);
                    else if (w == 1) taskSchedule(o, idx);
                    else if (w == 2) taskLast(o, idx);
                    else if (w == 3) askText(I18n.t("Maintenance name"), taskName(o), new TextCb() { public void on(String v) {
                        if (v.trim().length() == 0) return;
                        try { o.put("n", v.trim()); } catch (Throwable ignored) { }
                        l.set(idx, o); saveMaint(l); if (settingsView != null) showSettings(settingsCat);
                    }});
                    else if (w == 4) pickIcon(taskIcon(o), new StrCb() { public void on(String ic) {
                        try { o.put("ic", ic); } catch (Throwable ignored) { }
                        l.set(idx, o); saveMaint(l); if (settingsView != null) showSettings(settingsCat);
                    }});
                    else new TB(Main.this, dlg())
                        .setTitle(I18n.t("Delete \"" + taskName(o) + "\"?"))
                        .setPositiveButton("Clear", new DialogInterface.OnClickListener() { public void onClick(DialogInterface dd, int ww) {
                            l.remove(idx); saveMaint(l); if (settingsView != null) showSettings(settingsCat);
                        }})
                        .setNegativeButton("Cancel", null)
                        .show();
                }})
            .setNegativeButton("Close", null)
            .show();
    }

    /** «Ya lo hice»: si va por km confirma el kilometraje; la fecha es hoy. */
    private void taskDone(final int idx, final Runnable next) {
        final List<org.json.JSONObject> l = maint();
        if (idx < 0 || idx >= l.size()) return;
        final org.json.JSONObject o = l.get(idx);
        final Runnable save = new Runnable() { public void run() {
            try { o.put("ld", System.currentTimeMillis()); o.remove("sz"); o.remove("sd"); } catch (Throwable ignored) { }
            l.set(idx, o);
            saveMaint(l);
            toast(taskName(o) + ": " + taskLeftText(o));
            if (settingsView != null) showSettings(settingsCat);
            if (next != null) next.run();
        }};
        if (o.optDouble("km", 0) > 0) {
            askNumber(I18n.t("Dashboard odometer when done") + " (" + unit() + ")", toUnit(odoKm()), new NumCb() { public void on(float v) {
                float km = fromUnit(v);
                try { o.put("lkm", km); } catch (Throwable ignored) { }
                // de paso corrige el kilometraje estimado con el real del tablero
                prefs.edit().putFloat("odo_base_km", km).putFloat("odo_gps_m", 0).apply();
                odoPending = 0;
                save.run();
            }});
        } else save.run();
    }

    interface NumCb { void on(float v); }

    /**
     * Campo de texto para las ventanas. La actividad usa un tema oscuro y las ventanas siguen el tema de StradaOS:
     * en modo claro el texto y la pista salían blancos sobre fondo blanco (visto en la 2.13 de prueba).
     */
    private android.widget.EditText field() {
        android.widget.EditText et = new android.widget.EditText(this);
        et.setTextColor(LIGHT ? 0xFF1A1A1A : Color.WHITE);
        et.setHintTextColor(LIGHT ? 0xFF7A808A : 0xFFA0A6B0);
        // 2.21: recuadro redondeado del color del tema (antes, la raya del sistema, distinta en cada Android)
        et.setBackground(round(INNER, 14));
        et.setPadding((int) (16 * s), (int) (12 * s), (int) (16 * s), (int) (12 * s));
        et.setTextSize(TypedValue.COMPLEX_UNIT_PX, 18 * s * FONT);
        return et;
    }

    interface TimeCb { void on(long n, char unit); }

    /** Número + unidad (días, semanas o meses) en un solo diálogo. */
    private void askTime(String title, long def, char unit, final TimeCb cb) {
        final android.widget.EditText et = field();
        et.setSingleLine(true);
        et.setInputType(android.text.InputType.TYPE_CLASS_NUMBER);
        et.setText(String.valueOf(def));
        et.setSelection(et.getText().length());
        final android.widget.RadioGroup rg = new android.widget.RadioGroup(this);
        rg.setOrientation(LinearLayout.HORIZONTAL);
        final char[] units = {'d', 'w', 'm'};
        String[] names = {"Days", "Weeks", "Months"};
        for (int i = 0; i < 3; i++) {
            android.widget.RadioButton rb = new android.widget.RadioButton(new android.view.ContextThemeWrapper(this,
                LIGHT ? android.R.style.Theme_DeviceDefault_Light : android.R.style.Theme_DeviceDefault));
            rb.setId(1000 + i);
            rb.setText(I18n.t(names[i]));
            rb.setTextColor(LIGHT ? 0xFF1A1A1A : Color.WHITE);
            rb.setTextSize(TypedValue.COMPLEX_UNIT_PX, 15 * s * FONT);
            rb.setPadding(rb.getPaddingLeft(), 0, (int) (14 * s), 0);
            rg.addView(rb, new android.widget.RadioGroup.LayoutParams(-2, -2));
            if (units[i] == unit) rb.setChecked(true);
        }
        if (rg.getCheckedRadioButtonId() == -1) rg.check(1002);
        LinearLayout wrap = new LinearLayout(this);
        wrap.setOrientation(LinearLayout.VERTICAL);
        int pad = (int) (20 * s);
        wrap.setPadding(pad, pad / 2, pad, 0);
        wrap.addView(et, new LinearLayout.LayoutParams(-1, -2));
        LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(-1, -2);
        rlp.topMargin = (int) (10 * s);
        wrap.addView(rg, rlp);
        new TB(this, dlg())
            .setTitle(title)
            .setView(wrap)
            .setPositiveButton("Save", new DialogInterface.OnClickListener() { public void onClick(DialogInterface d, int w) {
                try {
                    long v = Long.parseLong(et.getText().toString().replaceAll("[^0-9]", ""));
                    int i = Math.max(0, Math.min(2, rg.getCheckedRadioButtonId() - 1000));
                    char u = units[i];
                    long maxV = u == 'd' ? 3650 : u == 'w' ? 520 : 240;
                    if (v < 1 || v > maxV) throw new NumberFormatException();
                    cb.on(v, u);
                } catch (Throwable e) { toast("Enter a valid number"); }
            }})
            .setNegativeButton("Cancel", null)
            .show();
    }

    private void askNumber(String title, float def, final NumCb cb) {
        final android.widget.EditText et = field();
        et.setSingleLine(true);
        et.setInputType(android.text.InputType.TYPE_CLASS_NUMBER);
        if (def >= 0) { et.setText(String.valueOf(Math.round(def))); et.setSelection(et.getText().length()); }
        FrameLayout wrap = new FrameLayout(this);
        int pad = (int) (20 * s);
        wrap.setPadding(pad, pad / 2, pad, 0);
        wrap.addView(et);
        new TB(this, dlg())
            .setTitle(title)
            .setView(wrap)
            .setPositiveButton("Save", new DialogInterface.OnClickListener() { public void onClick(DialogInterface d, int w) {
                try {
                    float v = Float.parseFloat(et.getText().toString().replaceAll("[^0-9]", ""));
                    if (v < 0 || v > 5000000) throw new NumberFormatException();
                    cb.on(v);
                } catch (Throwable e) { toast("Enter a valid number"); }
            }})
            .setNegativeButton("Cancel", null)
            .show();
    }

    private void buildAaCard() {
        if (!showMap) {
            liveMap = null; navHud = null; navTurnIc = null; navDistTv = null; navStepTv = null;
            navEtaTv = null; navLaneBox = null; navLaneView = null; speedSignTv = null; camBadgeTv = null;
            mapTagBox = null; mapTagTv = null; navSearchBtn = null; aaBtnTv = null; aaSubTv = null;
            cpSubTv = null; mapGauge = null; mapGaugeBox = null; panelWx = null;
            seedLastLocation();
            return;
        }
        FrameLayout card = new FrameLayout(this);
        place(board, card, mapX, mapY, mapW, mapH);
        // fondo decorativo mientras no hay GPS; encima, el mapa en vivo
        card.addView(new MapView(this, s, 20 * s), new FrameLayout.LayoutParams(-1, -1));
        if (!prefs.getBoolean("map_live", true)) { liveMap = null; seedLastLocation(); buildAaCardRest(card); return; }
        liveMap = new LiveMapView(this, s, 20 * s);
        card.addView(liveMap, new FrameLayout.LayoutParams(-1, -1));
        liveMap.setVisibility(View.INVISIBLE);
        liveMap.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { liveMap.cycleZoom(); }
        });
        liveMap.setOnLongClickListener(new View.OnLongClickListener() {
            public boolean onLongClick(View v) {
                showMapDiag();
                return true;
            }
        });
        seedLastLocation();

        buildAaCardRest(card);
    }

    private void buildAaCardRest(FrameLayout card) {
        LinearLayout topRow = new LinearLayout(this);
        topRow.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout tag = new LinearLayout(this);
        tag.setGravity(Gravity.CENTER_VERTICAL);
        tag.setBackground(round((CARD & 0x00FFFFFF) | 0xE0000000, 12));
        tag.setPadding((int) (12 * s), (int) (7 * s), (int) (12 * s), (int) (7 * s));
        tag.addView(icon("my_location", 16), new LinearLayout.LayoutParams((int) (16 * s), (int) (16 * s)));
        mapTagTv = tv("Searching for GPS…", 13, TEXT, true);
        mapTagTv.setPadding((int) (8 * s), 0, 0, 0);
        tag.addView(mapTagTv);
        topRow.addView(tag);
        tag.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { fixGps(); }
        });

        LinearLayout goBtn = new LinearLayout(this);
        goBtn.setGravity(Gravity.CENTER_VERTICAL);
        goBtn.setBackground(round((CARD & 0x00FFFFFF) | 0xE0000000, 12));
        goBtn.setPadding((int) (10 * s), (int) (7 * s), (int) (12 * s), (int) (7 * s));
        ImageView goIc = icon("navigation", 16);
        goIc.setColorFilter(RED);
        goBtn.addView(goIc, new LinearLayout.LayoutParams((int) (16 * s), (int) (16 * s)));
        TextView goTv = tv("Go to…", 13, TEXT, true);
        goTv.setPadding((int) (6 * s), 0, 0, 0);
        goBtn.addView(goTv);
        LinearLayout.LayoutParams glp = new LinearLayout.LayoutParams(-2, -2);
        glp.leftMargin = (int) (8 * s);
        topRow.addView(goBtn, glp);
        goBtn.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { openNavSearch(); }
        });
        if (!prefs.getBoolean("map_live", true) || !"internal".equals(prefs.getString("nav_app", null))) goBtn.setVisibility(View.GONE);
        navSearchBtn = goBtn;
        mapTagBox = topRow;
        placeWrap(card, topRow, 16, 16);

        LinearLayout hud = new LinearLayout(this);
        hud.setOrientation(LinearLayout.HORIZONTAL);
        hud.setGravity(Gravity.CENTER_VERTICAL);
        hud.setBackground(round((CARD & 0x00FFFFFF) | 0xEB000000, 16));
        hud.setPadding((int) (10 * s), (int) (8 * s), (int) (10 * s), (int) (8 * s));
        FrameLayout turnBox = new FrameLayout(this);
        turnBox.setBackground(round(RED, 12));
        navTurnIc = new Nav.ManeuverView(this);
        turnBox.addView(navTurnIc, new FrameLayout.LayoutParams(-1, -1));
        hud.addView(turnBox, new LinearLayout.LayoutParams((int) (48 * s), (int) (48 * s)));
        LinearLayout hudMid = new LinearLayout(this);
        hudMid.setOrientation(LinearLayout.VERTICAL);
        hudMid.setPadding((int) (12 * s), 0, (int) (8 * s), 0);
        LinearLayout hudTop = new LinearLayout(this);
        hudTop.setGravity(Gravity.CENTER_VERTICAL);
        navDistTv = tv("", 19, TEXT, true);
        hudTop.addView(navDistTv, new LinearLayout.LayoutParams(0, -2, 1));
        navEtaTv = tv("", 12, MUTED, false);
        navEtaTv.setGravity(Gravity.RIGHT);
        navEtaTv.setPadding((int) (8 * s), (int) (2 * s), (int) (4 * s), (int) (2 * s));
        navEtaTv.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                boolean clock = !prefs.getBoolean("nav_eta_clock", false);
                prefs.edit().putBoolean("nav_eta_clock", clock).apply();
                updateNavHud();
                toast(clock ? "Showing arrival time" : "Showing remaining time");
            }
        });
        hudTop.addView(navEtaTv);
        hudMid.addView(hudTop);
        navStepTv = tv("", 13, SOFT, false);
        navStepTv.setSingleLine(false);
        navStepTv.setMaxLines(2);
        navStepTv.setPadding(0, (int) (2 * s), 0, 0);
        hudMid.addView(navStepTv);
        hud.addView(hudMid, new LinearLayout.LayoutParams(0, -2, 1));
        TextView stopBtn = tv("✕", 14, TEXT, true);
        stopBtn.setGravity(Gravity.CENTER);
        stopBtn.setBackground(round(BTN, 17));
        hud.addView(stopBtn, new LinearLayout.LayoutParams((int) (34 * s), (int) (34 * s)));
        stopBtn.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { stopInternalNav(); }
        });
        hud.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { openNavMenu(); }
        });
        navHud = hud;
        place(card, hud, 12, 12, mapW - 24, 72);

        // 2.18: qué botones de conexión se ven (Reinaldo, MIGSGx #12). Con uno o ninguno, el clima usa el espacio libre.
        String cm = prefs.getString("conn_buttons", "both");
        boolean showAa = "both".equals(cm) || "aa".equals(cm), showCp = "both".equals(cm) || "cp".equals(cm);
        int nBtn = (showAa ? 1 : 0) + (showCp ? 1 : 0);
        boolean wx = nBtn < 2 && prefs.getBoolean("weather_on", true);
        boolean hasPanel = nBtn > 0 || wx;
        final float panelY = hasPanel ? mapH - 96 : mapH, panelW = mapW - 24 - insL - insR;
        final FrameLayout panel = new FrameLayout(this);
        panel.setBackground(round((CARD & 0x00FFFFFF) | 0xEB000000, 16));
        place(card, panel, 12 + insL, panelY, panelW, 84);
        if (!hasPanel) panel.setVisibility(View.GONE);

        // botón redondo del navegador: tamaño, lado u oculto (Tinoyevski #18, Andrés). Normal = el de siempre.
        int nbSize = prefs.getInt("nav_btn_size", 0);   // 0 normal, 1 grande, 2 muy grande, 3 oculto
        float nb = nbSize == 1 ? 68 : nbSize == 2 ? 84 : 52;
        String nbSide = prefs.getString("nav_btn_side", "auto");
        boolean nbLeft = "left".equals(nbSide) || ("auto".equals(nbSide) && playerLeft);
        final View navBtn = circleIcon("map", nb, nb / 2, (CARD & 0x00FFFFFF) | 0xEB000000);
        place(card, navBtn, nbLeft ? 12 + insL : mapW - 12 - nb - insR, panelY - 12 - nb, nb, nb);
        if (nbSize == 3) navBtn.setVisibility(View.GONE);
        // 2.20 (Daniel): mini velocímetro sobre el mapa cuando la tarjeta del vehículo está oculta
        mapGauge = null;
        boolean gaugeTopLeft = false;
        if (!showCar && carSpeed && prefs.getBoolean("map_gauge", false)) {
            FrameLayout gb = new FrameLayout(this);
            gb.setBackground(round((CARD & 0x00FFFFFF) | 0xE0000000, 66));
            mapGauge = new Gauge(this, s);
            mapGauge.setColors(RED, TEXT, SOFT);
            mapGauge.setUnit(useMph());
            mapGauge.setSmall(true);
            gb.addView(mapGauge, new FrameLayout.LayoutParams(-1, -1));
            // tamaño (pequeño/normal/grande) limitado para que en pantallas bajas no tape el mapa
            int gsz = prefs.getInt("map_gauge_size", 1);
            float gs = gsz == 0 ? 108 : gsz == 2 ? 160 : 132;
            gs = Math.min(gs, Math.min(mapH * 0.45f, mapW * 0.42f));
            gb.setBackground(round((CARD & 0x00FFFFFF) | 0xE0000000, gs / 2));
            // esquina: automático = arriba, en el lado contrario al botón del navegador (como antes)
            String corner = prefs.getString("map_gauge_corner", "auto");
            if ("auto".equals(corner)) corner = nbLeft ? "tr" : "tl";
            boolean gLeft = corner.endsWith("l"), gBottom = corner.startsWith("b");
            gaugeTopLeft = gLeft && !gBottom;
            float gx = gLeft ? 12 : mapW - 12 - gs, gy = 52;
            if (gBottom) gx = gLeft ? 12 + insL : mapW - 12 - gs - insR;
            if (gBottom) {
                gy = Math.max(52, panelY - 12 - gs);
                // abajo del mismo lado que el botón del navegador: se corre hacia adentro para no taparlo
                if (nbSize != 3 && gLeft == nbLeft) gx = gLeft ? 12 + insL + nb + 12 : mapW - 12 - gs - insR - nb - 12;
                mapGaugeBox = gb;
            } else mapGaugeBox = null;
            place(card, gb, gx, gy, gs, gs);
        } else mapGaugeBox = null;

        FrameLayout laneBox = new FrameLayout(this);
        laneBox.setBackground(round((CARD & 0x00FFFFFF) | 0xEB000000, 10));
        laneBox.setPadding((int) (6 * s), (int) (4 * s), (int) (6 * s), (int) (4 * s));
        navLaneView = new Nav.LaneStripView(this);
        navLaneView.setColors(TEXT, (MUTED & 0x00FFFFFF) | 0x66000000, BTN);
        laneBox.addView(navLaneView, new FrameLayout.LayoutParams(-1, -1));
        laneBox.setVisibility(View.GONE);
        navLaneBox = laneBox;
        float laneW = Math.min(184, Math.max(110, mapW - 140));
        place(card, laneBox, (mapW - laneW) * 0.5f, 92, laneW, 30);

        speedSignTv = tv("", 15, 0xFF181A1F, true);
        speedSignTv.setGravity(Gravity.CENTER);
        speedSignTv.setVisibility(View.GONE);
        float sdx = gaugeTopLeft ? mapW - 58 : 12;
        place(card, speedSignTv, sdx, 92, 46, 46);

        camBadgeTv = tv("", 11, Color.WHITE, true);
        camBadgeTv.setBackground(round(0xFFD92B2B, 10));
        camBadgeTv.setPadding((int) (8 * s), (int) (3 * s), (int) (8 * s), (int) (3 * s));
        camBadgeTv.setVisibility(View.GONE);
        placeWrap(card, camBadgeTv, gaugeTopLeft ? Math.max(12, mapW - 108) : 12, 144);

        updateNavHud();
        navBtn.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { openNavApp(); }
        });
        navBtn.setOnLongClickListener(new View.OnLongClickListener() {
            public boolean onLongClick(View v) { pickFor("nav_app", "Navigation"); return true; }
        });

        float slotW = (panelW - 28) / 2, fullW = panelW - 20;
        View aa = null, cp = null;
        aaBtnTv = null; aaSubTv = null; cpSubTv = null;
        float x = 10;
        if (showAa) {
            aa = projButton("navigation", "Android Auto", RED, true);
            aaBtnTv = (TextView) aa.getTag();
            float w = nBtn == 2 || wx ? slotW : fullW;
            place(panel, aa, x, 10, w, 64);
            x += w + 8;
        }
        if (showCp) {
            cp = projButton("phone_iphone", "CarPlay", BTN, false);
            cpSubTv = (TextView) cp.getTag();
            float w = nBtn == 2 || wx ? slotW : fullW;
            place(panel, cp, x, 10, w, 64);
            x += w + 8;
        }
        aaSubTv = aaBtnTv;
        panelWx = null;
        if (wx) buildPanelWeather(panel, x, nBtn == 0 ? fullW : slotW, nBtn == 0);

        // Android Auto / CarPlay plegables: una flechita los esconde para ver todo el mapa (Druids07, idea de Andrés).
        // Tocar o deslizar la flechita hacia arriba los muestra; hacia abajo (o deslizar los botones) los esconde.
        final FrameLayout handle = new FrameLayout(this);
        handle.setBackground(round((CARD & 0x00FFFFFF) | 0xEB000000, 11));
        final ImageView chev = icon("chevron_right", 18);
        FrameLayout.LayoutParams clp = new FrameLayout.LayoutParams((int) (18 * s), (int) (18 * s));
        clp.gravity = Gravity.CENTER;
        handle.addView(chev, clp);
        place(card, handle, 12 + insL + (panelW - 64) / 2, panelY - 28, 64, 24);
        final float shift = 96 * s;
        final View[] moving = mapGaugeBox != null ? new View[]{panel, navBtn, handle, mapGaugeBox} : new View[]{panel, navBtn, handle};
        if (!hasPanel) handle.setVisibility(View.GONE);
        final boolean open0 = prefs.getBoolean("aa_panel_open", true);
        for (View v : moving) v.setTranslationY(open0 ? 0 : shift);
        chev.setRotation(open0 ? 90 : -90);
        final Runnable[] setOpen = new Runnable[2];   // [0] mostrar, [1] esconder
        for (int k = 0; k < 2; k++) {
            final boolean show = k == 0;
            setOpen[k] = new Runnable() { public void run() {
                prefs.edit().putBoolean("aa_panel_open", show).apply();
                for (View v : moving) v.animate().translationY(show ? 0 : shift).setDuration(220);
                chev.animate().rotation(show ? 90 : -90).setDuration(220);
            }};
        }
        handle.setOnTouchListener(new View.OnTouchListener() {
            float y0;
            public boolean onTouch(View v, MotionEvent e) {
                if (e.getActionMasked() == MotionEvent.ACTION_DOWN) { y0 = e.getRawY(); return true; }
                if (e.getActionMasked() != MotionEvent.ACTION_UP) return true;
                float d = e.getRawY() - y0;
                boolean isOpen = prefs.getBoolean("aa_panel_open", true);
                if (d < -12 * s) setOpen[0].run();
                else if (d > 12 * s) setOpen[1].run();
                else setOpen[isOpen ? 1 : 0].run();
                return true;
            }
        });
        View.OnTouchListener swipeDown = new View.OnTouchListener() {
            float x0, y0;
            public boolean onTouch(View v, MotionEvent e) {
                if (e.getActionMasked() == MotionEvent.ACTION_DOWN) { x0 = e.getRawX(); y0 = e.getRawY(); return false; }
                if (e.getActionMasked() != MotionEvent.ACTION_UP) return false;
                float dx = e.getRawX() - x0, d = e.getRawY() - y0;
                if (d < 30 * s || d < 2 * Math.abs(dx)) return false;
                MotionEvent c = MotionEvent.obtain(e);
                c.setAction(MotionEvent.ACTION_CANCEL);
                v.onTouchEvent(c);   // que no abra Android Auto/CarPlay
                c.recycle();
                setOpen[1].run();
                return true;
            }
        };
        if (panelWx != null) panelWx.setOnTouchListener(swipeDown);
        if (aa != null) {
            aa.setOnTouchListener(swipeDown);
            aa.setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) { openAndroidAuto(); }
            });
            aa.setOnLongClickListener(new View.OnLongClickListener() {
                public boolean onLongClick(View v) { chooseConnection(null); return true; }
            });
        }
        if (cp != null) {
            cp.setOnTouchListener(swipeDown);
            cp.setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) { openCarPlay(); }
            });
            cp.setOnLongClickListener(new View.OnLongClickListener() {
                public boolean onLongClick(View v) { pickFor("carplay", "CarPlay"); return true; }
            });
        }
        updateMapTag();
    }

    /**
     * Clima en el panel del mapa (2.18, Reinaldo): ícono, temperatura, estado y máx/mín. A todo el ancho (sin botones
     * de conexión) también muestra las próximas horas. Tocarlo abre el detalle.
     */
    private void buildPanelWeather(FrameLayout panel, float x, float w, boolean wide) {
        LinearLayout b = new LinearLayout(this);
        b.setGravity(Gravity.CENTER_VERTICAL);
        b.setBackground(round(BTN, 14));
        b.setPadding((int) (12 * s), 0, (int) (10 * s), 0);
        panelWxIc = icon("cloud", 30);
        b.addView(panelWxIc, new LinearLayout.LayoutParams((int) (30 * s), (int) (30 * s)));
        panelWxTemp = tv("--°", 22, TEXT, true);
        panelWxTemp.setPadding((int) (8 * s), 0, (int) (8 * s), 0);
        b.addView(panelWxTemp);
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        panelWxDesc = tv("Weather", 13, TEXT, true);
        panelWxHiLo = tv("", 11, MUTED, false);
        panelWxHiLo.setPadding(0, (int) (3 * s), 0, 0);
        col.addView(panelWxDesc);
        col.addView(panelWxHiLo);
        b.addView(col, new LinearLayout.LayoutParams(0, -2, 1));
        panelWxHours = null;
        if (wide) {
            panelWxHours = new LinearLayout(this);
            panelWxHours.setGravity(Gravity.CENTER_VERTICAL | Gravity.RIGHT);
            b.addView(panelWxHours, new LinearLayout.LayoutParams(-2, -1));
        }
        place(panel, b, x, 10, w, 64);
        b.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { showWeatherDetail(); } });
        panelWx = b;
        showPanelWeather();
    }

    private String deg(double t) { return I18n.integer(Math.round(t)) + "°"; }

    private String hourLabel(int hh) {
        String fmt = prefs.getString("clock", "auto");
        boolean h24 = "24".equals(fmt) || ("auto".equals(fmt) && android.text.format.DateFormat.is24HourFormat(this));
        Calendar c = Calendar.getInstance();
        c.set(Calendar.HOUR_OF_DAY, hh);
        c.set(Calendar.MINUTE, 0);
        return I18n.sdf(h24 ? "HH:mm" : "h a").format(c.getTime());
    }

    private void showPanelWeather() {
        if (panelWx == null) return;
        Weather.Now n = weatherNow;
        if (n == null) {
            panelWxIc.setImageBitmap(asset("ic/cloud.png"));
            panelWxTemp.setText("--°");
            panelWxDesc.setText(I18n.t("Weather"));
            panelWxHiLo.setText(I18n.t(Double.isNaN(wLat) ? "Waiting for location…" : "Loading…"));
            if (panelWxHours != null) panelWxHours.removeAllViews();
            return;
        }
        panelWxIc.setImageBitmap(asset("ic/" + Weather.icon(n.code, n.day) + ".png"));
        panelWxTemp.setText(deg(n.temp));
        panelWxDesc.setText(I18n.t(Weather.describe(n.code)));
        Weather.Day d = n.today();
        String hl = d != null ? I18n.t("High " + deg(d.hi) + " · Low " + deg(d.lo)) : (n.city != null ? n.city : "");
        panelWxHiLo.setText(hl);
        if (panelWxHours != null) {
            panelWxHours.removeAllViews();
            for (int i = 1; i < n.hours.size() && i <= 3; i++) {
                Weather.Hour hr = n.hours.get(i);
                LinearLayout c = new LinearLayout(this);
                c.setOrientation(LinearLayout.VERTICAL);
                c.setGravity(Gravity.CENTER_HORIZONTAL);
                c.addView(tv(hourLabel(hr.hour), 10, MUTED, false));
                ImageView ic = icon(Weather.icon(hr.code, hr.day), 16);
                c.addView(ic, new LinearLayout.LayoutParams((int) (16 * s), (int) (16 * s)));
                c.addView(tv(deg(hr.temp), 12, TEXT, true));
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams((int) (52 * s), -2);
                panelWxHours.addView(c, lp);
            }
        }
    }

    /** Probabilidad de lluvia con el ícono del paraguas (vacío si no va a llover). */
    private View rainView(int pct, float size, int gravity) {
        LinearLayout l = new LinearLayout(this);
        l.setGravity(gravity);
        if (pct > 0) {
            ImageView u = icon("umbrella", size);
            u.setAlpha(0.6f);
            l.addView(u, new LinearLayout.LayoutParams((int) (size * s), (int) (size * s)));
            TextView t = tv(I18n.integer(pct) + "%", size, MUTED, false);
            t.setPadding((int) (3 * s), 0, 0, 0);
            l.addView(t);
        } else l.addView(tv(" ", size, MUTED, false));
        return l;
    }

    /** Detalle del clima: ahora, próximas horas y los próximos días (tocando el clima de arriba o el del panel). */
    private void showWeatherDetail() {
        final Weather.Now n = weatherNow;
        if (!prefs.getBoolean("weather_on", true)) { toast("Weather is off in Settings → Map & weather"); return; }
        if (n == null) { toast(Double.isNaN(wLat) ? "Waiting for location to get the weather…" : "Loading the weather…"); refreshWeatherNow(); return; }
        int pad = (int) (20 * s);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(pad, pad / 2, pad, pad / 2);

        LinearLayout head = new LinearLayout(this);
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.addView(icon(Weather.icon(n.code, n.day), 48), new LinearLayout.LayoutParams((int) (48 * s), (int) (48 * s)));
        TextView big = tv(deg(n.temp) + n.unit, 40, TEXT, true);
        big.setPadding((int) (14 * s), 0, (int) (16 * s), 0);
        head.addView(big);
        LinearLayout hc = new LinearLayout(this);
        hc.setOrientation(LinearLayout.VERTICAL);
        hc.addView(tv(Weather.describe(n.code), 17, TEXT, true));
        StringBuilder extra = new StringBuilder();
        if (!Double.isNaN(n.feels)) extra.append(I18n.t("Feels like " + deg(n.feels)));
        if (n.humidity >= 0) extra.append(extra.length() > 0 ? " · " : "").append(I18n.t("Humidity " + I18n.integer(n.humidity) + "%"));
        if (!Double.isNaN(n.wind)) extra.append(extra.length() > 0 ? " · " : "").append(I18n.t("Wind " + I18n.integer(Math.round(n.wind)) + " " + n.windUnit));
        TextView ex2 = tv(extra.toString(), 13, MUTED, false);
        ex2.setSingleLine(false);
        ex2.setPadding(0, (int) (4 * s), 0, 0);
        hc.addView(ex2);
        head.addView(hc, new LinearLayout.LayoutParams(0, -2, 1));
        box.addView(head);

        if (!n.hours.isEmpty()) {
            TextView ht = tv("NEXT HOURS", 11, MUTED, true);
            ht.setPadding(0, (int) (16 * s), 0, (int) (6 * s));
            box.addView(ht);
            android.widget.HorizontalScrollView hs = new android.widget.HorizontalScrollView(this);
            hs.setHorizontalScrollBarEnabled(false);
            LinearLayout hrow = new LinearLayout(this);
            for (int i = 0; i < n.hours.size(); i++) {
                Weather.Hour hr = n.hours.get(i);
                LinearLayout c = new LinearLayout(this);
                c.setOrientation(LinearLayout.VERTICAL);
                c.setGravity(Gravity.CENTER_HORIZONTAL);
                c.addView(tv(i == 0 ? I18n.t("Now") : hourLabel(hr.hour), 11, MUTED, false));
                c.addView(icon(Weather.icon(hr.code, hr.day), 22), new LinearLayout.LayoutParams((int) (22 * s), (int) (22 * s)));
                c.addView(tv(deg(hr.temp), 14, TEXT, true));
                c.addView(rainView(hr.rain, 10, Gravity.CENTER_HORIZONTAL));
                hrow.addView(c, new LinearLayout.LayoutParams((int) (64 * s), -2));
            }
            hs.addView(hrow);
            box.addView(hs);
        }
        if (n.days.size() > 1) {
            TextView dt = tv("NEXT DAYS", 11, MUTED, true);
            dt.setPadding(0, (int) (14 * s), 0, (int) (4 * s));
            box.addView(dt);
            java.text.SimpleDateFormat in = new java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US);
            for (int i = 0; i < n.days.size(); i++) {
                Weather.Day d = n.days.get(i);
                String name;
                if (i == 0) name = I18n.t("Today");
                else {
                    try { name = I18n.sdf("EEEE").format(in.parse(d.date)); } catch (Throwable e) { name = d.date; }
                    if (name.length() > 0) name = Character.toUpperCase(name.charAt(0)) + name.substring(1);
                }
                LinearLayout r = new LinearLayout(this);
                r.setGravity(Gravity.CENTER_VERTICAL);
                r.setPadding(0, (int) (4 * s), 0, (int) (4 * s));
                r.addView(tv(name, 14, TEXT, false), new LinearLayout.LayoutParams(0, -2, 1));
                r.addView(icon(Weather.icon(d.code, true), 20), new LinearLayout.LayoutParams((int) (20 * s), (int) (20 * s)));
                r.addView(rainView(d.rain, 12, Gravity.RIGHT | Gravity.CENTER_VERTICAL), new LinearLayout.LayoutParams((int) (64 * s), -2));
                TextView t = tv(deg(d.hi) + " / " + deg(d.lo), 14, TEXT, true);
                t.setGravity(Gravity.RIGHT);
                r.addView(t, new LinearLayout.LayoutParams((int) (100 * s), -2));
                box.addView(r);
            }
        }
        android.widget.ScrollView sv = new android.widget.ScrollView(this);
        sv.addView(box);
        new TB(this, dlg())
            .setTitle(n.city != null ? n.city : I18n.t("Weather"))
            .setView(sv)
            .setPositiveButton("Close", null)
            .show();
    }

    /** Botón de proyección: ícono + título + subtítulo (el subtítulo se guarda en getTag()). */
    private View projButton(String ic, String title, int color, boolean filled) {
        LinearLayout b = new LinearLayout(this);
        b.setGravity(Gravity.CENTER_VERTICAL);
        b.setBackground(round(color, 14));
        b.setPadding((int) (12 * s), 0, (int) (8 * s), 0);
        ImageView pic = icon(ic, 26);
        if (filled) pic.clearColorFilter();
        b.addView(pic, new LinearLayout.LayoutParams((int) (26 * s), (int) (26 * s)));
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding((int) (10 * s), 0, 0, 0);
        col.addView(tv(title, 15, filled ? Color.WHITE : TEXT, true));
        TextView sub = tv("", 11, filled ? 0xD9FFFFFF : MUTED, false);
        sub.setPadding(0, (int) (3 * s), 0, 0);
        col.addView(sub);
        b.addView(col, new LinearLayout.LayoutParams(-1, -2));
        b.setTag(sub);
        return b;
    }

    // ── mapa en vivo ──

    private void seedLastLocation() {
        Location best = null;
        for (String p : new String[]{LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER, "passive"}) {
            try {
                Location l = lm.getLastKnownLocation(p);
                if (l != null && (best == null || l.getTime() > best.getTime())) best = l;
            } catch (Throwable ignored) { }
        }
        if (best != null) feedMap(best);
    }

    private void feedMap(Location l) {
        if (l != null) {
            wLat = l.getLatitude(); wLon = l.getLongitude();
            saveSunCoord(wLat, wLon);
            float kmh = l.hasSpeed() ? l.getSpeed() * 3.6f : 0f;
            boolean hasBr = l.hasBearing() && kmh > 3f;
            if (hasBr) curHeadingDeg = l.getBearing();
            Prayer.saveCoord(prefs, wLat, wLon, curHeadingDeg, hasBr);
            if (!autoDuaSafarDone && Faith.isEnabled(prefs) && prefs.getBoolean("auto_dua_safar", false) && kmh >= 15f) {
                autoDuaSafarDone = true;
                triggerAutoTravelPrayer();
            }
            if (Nav.active != null) {
                Nav.onLocation(this, l, useMph(), new Runnable() {
                    public void run() {
                        if (Nav.active == null) {
                            LiveMapView.headingUp = prefs.getBoolean("map_heading", false);
                            toast("You have arrived at your destination");
                        }
                        updateNavHud();
                        if (liveMap != null) liveMap.invalidate();
                    }
                });
                updateNavHud();
            }
        }
        if (liveMap == null || l == null) return;
        float kmh = l.hasSpeed() ? l.getSpeed() * 3.6f : 0;
        liveMap.setPosition(l.getLatitude(), l.getLongitude(), l.hasBearing() && kmh > 4 ? l.getBearing() : Float.NaN, kmh);
        liveMap.setVisibility(View.VISIBLE);
        updateMapTag();
    }

    /** km/h o mph: lo elegido, o mph en EE. UU., Reino Unido, Liberia y Birmania. */
    private boolean useMph() {
        String u = prefs.getString("speed_unit", "auto");
        if ("mph".equals(u)) return true;
        if ("kmh".equals(u)) return false;
        String c = java.util.Locale.getDefault().getCountry();
        return "US".equals(c) || "GB".equals(c) || "LR".equals(c) || "MM".equals(c);
    }

    /** 0 = bien (o buscando señal), 1 = StradaOS sin permiso de ubicación, 2 = ubicación del equipo apagada. */
    private int gpsState() {
        try {
            if (SDK >= 23 && checkSelfPermission(android.Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) return 1;
        } catch (Throwable ignored) { }
        try {
            boolean gps = lm.isProviderEnabled(LocationManager.GPS_PROVIDER);
            boolean net = false;
            try { net = lm.isProviderEnabled(LocationManager.NETWORK_PROVIDER); } catch (Throwable ignored) { }
            if (!gps && !net) return 2;
        } catch (Throwable ignored) { }
        return 0;
    }

    /** Toca el letrero del mapa: pide el permiso o abre los ajustes de ubicación según la causa. */
    private void fixGps() {
        int st = gpsState();
        if (st == 1) {
            boolean asked = false;
            if (!prefs.getBoolean("loc_asked", false)) {
                try { asked = !Modern.ensurePermissions(this, 78); } catch (Throwable ignored) { }
            }
            if (!asked) {
                try {
                    startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + getPackageName()))
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
                    toast("Permissions → Location → Allow");
                } catch (Throwable e) { toast("Turn on location for Crux in the screen's settings"); }
            }
            prefs.edit().putBoolean("loc_asked", true).apply();
        } else if (st == 2) {
            try {
                startActivity(new Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
                toast("Turn on location (GPS)");
            } catch (Throwable e) { toast("Turn on location (GPS) in the screen's settings"); }
        } else {
            showMapDiag();
        }
    }

    /** Diagnóstico del mapa con la causa del GPS arriba. */
    private String mapDiag() {
        int st = gpsState();
        boolean gpsOn = false, netOn = false;
        try { gpsOn = lm.isProviderEnabled(LocationManager.GPS_PROVIDER); } catch (Throwable ignored) { }
        try { netOn = lm.isProviderEnabled(LocationManager.NETWORK_PROVIDER); } catch (Throwable ignored) { }
        boolean hasGps = false;
        try { hasGps = lm.getProvider(LocationManager.GPS_PROVIDER) != null; } catch (Throwable ignored) { }
        long ago = lastFixAny > 0 ? (SystemClock.elapsedRealtime() - lastFixAny) / 1000 : -1;
        String head = "Location permission: " + (st == 1 ? "NO (tap the map label)" : "yes")
            + "\nHead unit GPS: " + (!hasGps ? "not found" : gpsOn ? "on" : "off")
            + " · network location: " + (netOn ? "on" : "off")
            + "\nLast signal: " + (ago < 0 ? "none since Crux opened" : ago < 120 ? "hace " + ago + " s" : "hace " + (ago / 60) + " min")
            + (gpsStartAt > 0 ? "\nSearching for " + ((SystemClock.elapsedRealtime() - gpsStartAt) / 60000) + " min" : "");
        return I18n.lines(head + "\n\n" + (liveMap != null ? liveMap.diag() : "Live map off"));
    }

    private void showMapDiag() {
        new TB(this, dlg()).diag().setTitle("Map diagnostics").setMessage(mapDiag()).setPositiveButton("OK", null).show();
    }

    private void updateMapTag() {
        if (mapTagTv == null) return;
        boolean live = lastFix > 0;
        int st = gpsState();
        if (!prefs.getBoolean("map_live", true)) mapTagTv.setText(I18n.t("Live map off"));
        else if (!live && st == 1) mapTagTv.setText(I18n.t("No location permission · tap here"));
        else if (!live && st == 2) mapTagTv.setText(I18n.t("Location off · tap here"));
        else if (liveMap == null || !liveMap.hasFix())
            mapTagTv.setText(I18n.t(gpsStartAt > 0 && SystemClock.elapsedRealtime() - gpsStartAt > 180000 ? "No GPS signal · tap here" : "Searching for GPS…"));
        else if (liveMap.usingFile()) mapTagTv.setText(I18n.t(live ? "Offline map" : "No GPS signal · offline map"));
        else if (liveMap.offline()) mapTagTv.setText(I18n.t(live ? "Live · offline" : "No GPS signal or internet"));
        else mapTagTv.setText(I18n.t(live ? "Live map" : "No GPS signal · last position"));
    }

    private void updateNavHud() {
        Nav.Route r = Nav.active;
        boolean mph = useMph();
        Nav.Step st = Nav.currentStep();
        if (topNavPill != null) {
            boolean showPill = r != null && (!showMap || !prefs.getBoolean("map_live", true));
            topNavPill.setVisibility(showPill ? View.VISIBLE : View.GONE);
            if (showPill) {
                if (topNavIc != null) topNavIc.setIcon(st != null ? st.icon : 0);
                if (topNavDistTv != null) {
                    String td = Nav.rerouting ? I18n.t("Rerouting…")
                        : Nav.offlineOffRoute ? Nav.fmtStepDist(Nav.offRouteM, mph)
                        : Nav.fmtStepDist(Nav.distToStepM, mph);
                    topNavDistTv.setText(td);
                }
            }
        }
        if (navHud == null || mapTagBox == null) return;
        if (r == null) {
            navHud.setVisibility(View.GONE);
            if (navLaneBox != null) navLaneBox.setVisibility(View.GONE);
            if (speedSignTv != null) speedSignTv.setVisibility(View.GONE);
            if (camBadgeTv != null) camBadgeTv.setVisibility(View.GONE);
            mapTagBox.setVisibility(View.VISIBLE);
            return;
        }
        mapTagBox.setVisibility(View.GONE);
        navHud.setVisibility(View.VISIBLE);
        if (navTurnIc != null) navTurnIc.setIcon(st != null ? st.icon : 0);
        if (navEtaTv != null) {
            String eta = Nav.fmtEta(this, Nav.remDurS, Nav.remDistM, mph);
            if ("map".equals(r.source) && r.offline) eta = eta + " · " + I18n.t("approximate");
            int dMin = (int) Math.round(Nav.trafficDelayS / 60.0);
            if (dMin >= 1) {
                eta = eta + " (+" + dMin + " min)";
                navEtaTv.setTextColor(dMin >= 8 ? RED : 0xFFF5A623);
            } else {
                navEtaTv.setTextColor(MUTED);
            }
            navEtaTv.setText(eta);
        }
        if (navLaneBox != null && navLaneView != null) {
            if (st != null && st.lanes != null && st.lanes.length > 0 && Nav.distToStepM <= 1200) {
                navLaneView.setLanes(st.lanes);
                navLaneBox.setVisibility(View.VISIBLE);
            } else {
                navLaneBox.setVisibility(View.GONE);
            }
        }
        if (speedSignTv != null) {
            if (Nav.curSpeedLimitKmh > 0 && prefs.getBoolean("nav_speed_alert", true)) {
                int val = mph ? Math.max(5, (int) (Math.round((Nav.curSpeedLimitKmh / 1.60934) / 5.0) * 5)) : Nav.curSpeedLimitKmh;
                GradientDrawable sg = new GradientDrawable();
                sg.setShape(GradientDrawable.OVAL);
                if (Nav.speedingAlert) {
                    sg.setColor(0xFFD92B2B);
                    speedSignTv.setTextColor(Color.WHITE);
                } else {
                    sg.setColor(0xFFFDFDFE);
                    sg.setStroke(Math.max(2, (int) (4 * s)), 0xFFD92B2B);
                    speedSignTv.setTextColor(0xFF181A1F);
                }
                speedSignTv.setBackground(sg);
                speedSignTv.setText(String.valueOf(val));
                speedSignTv.setVisibility(View.VISIBLE);
            } else {
                speedSignTv.setVisibility(View.GONE);
            }
        }
        if (camBadgeTv != null) {
            if (Nav.nearbyCamera != null && Nav.nearbyCameraDistM >= 0 && prefs.getBoolean("nav_speed_cams", true)) {
                camBadgeTv.setText(I18n.t("Speed camera") + " · " + Nav.fmtStepDist(Nav.nearbyCameraDistM, mph));
                camBadgeTv.setVisibility(View.VISIBLE);
            } else {
                camBadgeTv.setVisibility(View.GONE);
            }
        }
        String stepTxt = st != null && st.instruction != null ? I18n.t(st.instruction) : (r.destName != null ? r.destName : "");
        if (Nav.rerouting) {
            if (navDistTv != null) navDistTv.setText(I18n.t("Rerouting…"));
            if (navStepTv != null) navStepTv.setText(stepTxt);
        } else if (Nav.offlineOffRoute) {
            if (navDistTv != null) navDistTv.setText(Nav.fmtStepDist(Nav.offRouteM, mph));
            if (navStepTv != null) navStepTv.setText(I18n.t("Offline · return to route"));
        } else {
            if (navDistTv != null) navDistTv.setText(Nav.fmtStepDist(Nav.distToStepM, mph));
            if (navStepTv != null) navStepTv.setText(stepTxt);
        }
    }

    private void buildAudioCard() {
        final FrameLayout card = card(audX, rowY, audW, cardH, CARD);
        // contenido centrado: la tarjeta es más ancha sin la del vehículo y más alta con la barra compacta
        final float dx = (audW - 248) / 2, dy = (cardH - 380) / 2;
        final TextView audioLbl = tv("AUDIO", 11, MUTED, true);
        placeWrap(card, audioLbl, 18, 14);
        sourceTv = tv("", 11, RED, true);
        sourceTv.setGravity(Gravity.RIGHT);
        sourceTv.setSingleLine(true);
        sourceTv.setPadding(0, 0, (int) (4 * s), 0);   // la última letra en negrita se recortaba en Android 11
        place(card, sourceTv, 110, 14, audW - 128, 18);   // ancho de sobra: en Android 11 «BLUETOOTH» salía cortado
        TextView volBtn = tv("Vol", 10, SOFT, true);
        volBtn.setBackground(round(CIRCLE, 9));
        volBtn.setPadding((int) (8 * s), (int) (3 * s), (int) (8 * s), (int) (3 * s));
        volBtn.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { showVolumeDialog(); }
        });
        if (vertical && cardH < 240) placeWrap(card, volBtn, audW - 56, 12);
        else placeWrap(card, volBtn, 68, 11);
        playerArt = new PlayerArt(this, s, asset("ic/music_note.png"));
        // Tarjeta alta (barra lateral): diseño vertical que llena el alto en vez de dejar espacio vacío (Andrés, Picanto)
        tallPlayer = cardH - 380 >= 60;
        final View prev, play, next;
        if (vertical && cardH < 240) {
            // Franja ancha (vertical sin la tarjeta del vehículo): carátula a la izquierda, canción al centro y
            // botones grandes a la derecha
            tallPlayer = false;
            float A = cardH - 28, tx = 14 + A + 18, bs = 60, ps = 78, gap = 10;
            float bx = audW - 18 - (bs * 2 + ps + gap * 2), tw = bx - tx - 12;
            place(card, playerArt, 14, 14, A, A);
            card.removeView(audioLbl);
            card.removeView(sourceTv);
            sourceTv.setGravity(Gravity.LEFT);
            place(card, sourceTv, tx, 22, tw, 18);
            trackTv = tv("Nothing playing", 20, TEXT, true);
            place(card, trackTv, tx, 46, tw, 30);
            artistTv = tv("Radio, Bluetooth or USB", 14, MUTED, false);
            place(card, artistTv, tx, 80, tw, 22);
            timePosTv = tv("", 13, MUTED, false);
            place(card, timePosTv, tx, 108, tw, 20);
            prev = circleIcon("skip_previous", bs, bs / 2, BTN);
            play = circleIcon("play_arrow", ps, ps * 0.47f, RED);
            next = circleIcon("skip_next", bs, bs / 2, BTN);
            place(card, prev, bx, (cardH - bs) / 2, bs, bs);
            place(card, play, bx + bs + gap, (cardH - ps) / 2, ps, ps);
            place(card, next, bx + bs + gap + ps + gap, (cardH - bs) / 2, bs, bs);
        } else if (tallPlayer) {
            boolean big = audW >= 290;
            float bs = big ? 66 : 60, ps = big ? 86 : 76, gap = big ? 12 : 10;
            float yb = cardH - 22 - ps;                 // botones abajo
            float yt = yb - 18 - 18;                    // tiempo (el avance lo muestra el anillo de la carátula)
            float ya = yt - 6 - 20;                     // artista
            float yti = ya - 28;                        // canción
            float area = yti - 10 - 38;
            float A = Math.min(audW - 56, area);
            place(card, playerArt, (audW - A) / 2, 38 + (area - A) / 2, A, A);
            trackTv = tv("Nothing playing", 19, TEXT, true);
            trackTv.setGravity(Gravity.CENTER_HORIZONTAL);
            trackTv.setSingleLine(true);
            trackTv.setEllipsize(android.text.TextUtils.TruncateAt.END);
            place(card, trackTv, 18, yti, audW - 36, 26);
            artistTv = tv("Radio, Bluetooth or USB", 14, MUTED, false);
            artistTv.setGravity(Gravity.CENTER_HORIZONTAL);
            artistTv.setSingleLine(true);
            artistTv.setEllipsize(android.text.TextUtils.TruncateAt.END);
            place(card, artistTv, 18, ya, audW - 36, 20);
            timePosTv = tv("", 13, MUTED, false);
            timePosTv.setGravity(Gravity.CENTER_HORIZONTAL);
            place(card, timePosTv, 18, yt, audW - 36, 18);
            prev = circleIcon("skip_previous", bs, bs / 2, BTN);
            play = circleIcon("play_arrow", ps, ps * 0.47f, RED);
            next = circleIcon("skip_next", bs, bs / 2, BTN);
            float x0 = (audW - (bs * 2 + ps + gap * 2)) / 2;
            place(card, prev, x0, yb + (ps - bs) / 2, bs, bs);
            place(card, play, x0 + bs + gap, yb, ps, ps);
            place(card, next, x0 + bs + gap + ps + gap, yb + (ps - bs) / 2, bs, bs);
        } else {
        // carátula un poco más chica y textos más arriba y más altos: con fuentes de sistema altas (Android 13+)
        // la última línea quedaba cortada contra el botón ▶ (issue #18)
        place(card, playerArt, 38 + dx, 32 + dy, 172, 172);
        trackTv = tv("Nothing playing", 17, TEXT, true);
        trackTv.setGravity(Gravity.CENTER);
        place(card, trackTv, 14, 210 + dy, audW - 28, 28);
        artistTv = tv("Radio, Bluetooth or USB", 13, MUTED, false);
        artistTv.setGravity(Gravity.CENTER);
        place(card, artistTv, 14, 240 + dy, audW - 28, 22);
        timePosTv = tv("", 12, MUTED, false);
        timePosTv.setGravity(Gravity.CENTER);
        place(card, timePosTv, 14, 264 + dy, audW - 28, 20);
        // botones más grandes (antes 52/64): se tocan mejor con el carro en marcha
        prev = circleIcon("skip_previous", 60, 30, BTN);
        play = circleIcon("play_arrow", 74, 36, RED);
        next = circleIcon("skip_next", 60, 30, BTN);
        place(card, prev, 20 + dx, 300 + dy, 60, 60);
        place(card, play, 87 + dx, 293 + dy, 74, 74);
        place(card, next, 168 + dx, 300 + dy, 60, 60);
        }
        playIc = (ImageView) ((FrameLayout) play).getChildAt(0);
        final View.OnClickListener goPrev = mediaClick(KeyEvent.KEYCODE_MEDIA_PREVIOUS), goNext = mediaClick(KeyEvent.KEYCODE_MEDIA_NEXT);
        prev.setOnClickListener(goPrev);
        play.setOnClickListener(mediaClick(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE));
        next.setOnClickListener(goNext);
        // deslizar sobre la tarjeta: ← siguiente canción, → anterior (como pasar páginas)
        card.setOnTouchListener(new View.OnTouchListener() {
            float x0, y0;
            public boolean onTouch(View v, MotionEvent e) {
                if (e.getActionMasked() == MotionEvent.ACTION_DOWN) { x0 = e.getX(); y0 = e.getY(); return false; }
                if (e.getActionMasked() != MotionEvent.ACTION_UP) return false;
                float dx = e.getX() - x0, dy = e.getY() - y0;
                if (Math.abs(dx) < 60 * s || Math.abs(dx) < 2 * Math.abs(dy)) return false;
                MotionEvent c = MotionEvent.obtain(e);
                c.setAction(MotionEvent.ACTION_CANCEL);
                v.onTouchEvent(c);   // que no cuente como toque (abrir la app) ni como toque largo
                c.recycle();
                final boolean nextSong = dx < 0;
                (nextSong ? goNext : goPrev).onClick(v);
                playerArt.animate().translationX((nextSong ? -24 : 24) * s).setDuration(120).withEndAction(new Runnable() {
                    public void run() { playerArt.animate().translationX(0).setDuration(160); }
                });
                return true;
            }
        });
        card.setOnLongClickListener(new View.OnLongClickListener() {
            public boolean onLongClick(View v) { showPlayerDiag(); return true; }
        });
        card.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { openMusicApp(); }
        });
        renderTrack();
        // Oculta (2.18): se arma igual (la música sigue actualizándose sin fallar) pero no se muestra
        if (!showPlayer) board.removeView(card);
    }

    private void buildWebCard() {
        FrameLayout card = card(760 + ex, 260, 248, 184, CARD);
        FrameLayout ic = new FrameLayout(this);
        ic.setBackground(round(RED_DARK, 16));
        ImageView g = icon("public", 30);
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams((int) (30 * s), (int) (30 * s));
        lp.gravity = Gravity.CENTER;
        ic.addView(g, lp);
        place(card, ic, 18, 20, 56, 56);
        placeWrap(card, tv("Browser", 18, TEXT, true), 18, 94);
        placeWrap(card, tv("Internet on the screen", 12, MUTED, false), 18, 122);
        TextView arrow = tv("›", 26, RED, false);
        placeWrap(card, arrow, 214, 130);
        card.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { openBrowser(); }
        });
        card.setOnLongClickListener(new View.OnLongClickListener() {
            public boolean onLongClick(View v) { pickFor("web", "Browser"); return true; }
        });
    }

    // ───────────────────────── barra inferior personalizable ─────────────────────────
    // Cada botón guarda en "dock_N" una app ("app:paquete/Actividad") o una función ("fn:id"), y en "dock_N_name"
    // un nombre propio opcional. Sin nada guardado, cada botón hace lo de siempre (DOCK_DEFAULT).

    static final String[] DOCK_DEFAULT = {"radio", "bt", "cam", "web", "files", "settings", "apps"};
    /** Funciones que puede tener un botón: id, nombre, ícono. */
    static final String[][] DOCK_FNS = {
        {"radio", "Radio", "radio"}, {"bt", "Bluetooth", "bluetooth"}, {"cam", "Camera", "photo_camera"},
        {"music", "Music", "music_note"}, {"nav", "Navigation", "map"}, {"aa", "Android Auto", "navigation"},
        {"carplay", "CarPlay", "phone_iphone"}, {"web", "Web browser", "public"}, {"files", "Files", "folder"},
        {"nav_home", "Navigate Home", "location_on"}, {"nav_work", "Navigate Work", "directions_car"},
        {"prayer", "Schedule & Compass", "nights_stay"}, {"quran", "Devotional Radio", "music_note"},
        {"dua_safar", "Travel Prayer", "navigation"}, {"masjid", "Nearest Worship", "location_on"},
        {"vol", "Volume", "tune"}, {"settings", "Settings", "settings"}, {"apps", "Apps", "apps"},
    };

    /** Función de fábrica del botón i según la cantidad de botones: «Apps» siempre al final (2.19). Con 7, lo de siempre. */
    private String dockDefault(int i) {
        if (i == dockCount - 1) return "apps";
        if (i < 6) return DOCK_DEFAULT[i];
        String[] extra = {"music", "nav", "aa"};
        return extra[Math.min(extra.length - 1, i - 6)];
    }

    private String[] dockFn(String id) {
        for (String[] f : DOCK_FNS) if (f[0].equals(id)) return f;
        return DOCK_FNS[DOCK_FNS.length - 1];
    }

    /** Lo que hace el botón N: "app:…" o "fn:…". Si la app elegida ya no está instalada, vuelve a lo de siempre. */
    private String dockTarget(int i) {
        String t = prefs.getString("dock_" + i, null);
        if (t != null && t.startsWith("app:")) {
            ComponentName cn = ComponentName.unflattenFromString(t.substring(4));
            if (cn != null && installed(cn.getPackageName())) return t;
            t = null;
        }
        return t != null ? t : "fn:" + dockDefault(i);
    }

    private String dockName(int i) {
        String custom = prefs.getString("dock_" + i + "_name", "").trim();
        if (custom.length() > 0) return custom;
        String t = dockTarget(i);
        if (t.startsWith("app:")) return labelOf(t.substring(4));
        String id = t.substring(3);
        return "web".equals(id) ? "Browser" : dockFn(id)[1];
    }

    /** Pack de íconos elegido (2.19); null = íconos de siempre. */
    private IconPack iconPack() {
        String p = prefs.getString("icon_pack", "");
        if (p.length() == 0) return null;
        IconPack ip = IconPack.get(this, p);
        if (ip == null && !installed(p)) prefs.edit().remove("icon_pack").apply();
        return ip;
    }

    /** Ícono de una app de la lista: el del pack si lo trae, si no el de siempre. */
    private Drawable iconOf(ResolveInfo r) {
        try {
            IconPack ip = iconPack();
            if (ip != null) {
                Drawable d = ip.icon(new ComponentName(r.activityInfo.packageName, r.activityInfo.name));
                if (d != null) return d;
            }
        } catch (Throwable ignored) { }
        return r.loadIcon(getPackageManager());
    }

    /**
     * Con «Íconos de las apps» (2.19, Reinaldo, Lucas Cacciola): la app que abre cada función (radio, Bluetooth,
     * cámara, archivos, navegación, música) con su propio ícono. null = se queda el ícono redondo de StradaOS.
     */
    private Drawable fnAppIcon(String id) {
        try {
            String saved = null;
            int slot = -1;
            if ("radio".equals(id)) slot = 0;
            else if ("bt".equals(id)) slot = 1;
            else if ("cam".equals(id)) slot = 2;
            else if ("files".equals(id)) slot = 3;
            else if ("nav".equals(id)) { saved = prefs.getString("nav_app", null); if ("internal".equals(saved)) saved = null; }
            else if ("music".equals(id)) saved = prefs.getString("music_app", null);
            else return null;
            if (slot >= 0) {
                saved = prefs.getString(SLOTS[slot][0], null);
                if (saved == null) {
                    ResolveInfo r = find(SLOTS[slot][2], SLOTS[slot][3]);
                    return r != null ? iconOf(r) : null;
                }
            }
            return saved != null ? appIcon(saved) : null;
        } catch (Throwable e) { return null; }
    }

    private Drawable appIcon(String component) {
        try {
            IconPack ip = iconPack();
            if (ip != null) {
                Drawable d = ip.icon(ComponentName.unflattenFromString(component));
                if (d != null) return d;
            }
        } catch (Throwable ignored) { }
        try {
            return getPackageManager().getActivityIcon(ComponentName.unflattenFromString(component));
        } catch (Throwable e) {
            try { return getPackageManager().getApplicationIcon(ComponentName.unflattenFromString(component).getPackageName()); }
            catch (Throwable e2) { return null; }
        }
    }

    private void buildDock() {
        // tamaños según la barra: normal (como siempre), compacta (menos alta) o lateral (botones al costado)
        // 2.19: cantidad de botones (4 a 10) y tamaño de los íconos (Tinoyevski #18, MIGSGx #12). 7 y normal = lo de siempre.
        final int n = dockCount;
        int isz = prefs.getInt("dock_icon_size", 1);
        float ik = isz == 0 ? 0.82f : isz == 2 ? 1.2f : 1f;
        final float railX = railLeft ? 16 : 1016 + ex, step = (boardH - 24) / (float) n;
        float cs0 = (sideDock ? (dockLabels ? 40 : 48) : compactDock ? 50 : 64) * ik;
        if (sideDock) cs0 = Math.min(cs0, step - (dockLabels ? 18 : 6));          // que quepan en la barra lateral
        final float lblSize = sideDock ? 10 : compactDock ? 12 : 13, lblPad = sideDock ? 2 : compactDock ? 2 : 8;
        final boolean appStyle = "apps".equals(prefs.getString("dock_style", "circle"));
        // botones a lo ancho: con 7 se usan las posiciones de siempre; con otra cantidad se reparten parejo
        final float slotW = n == 7 && !vertical ? 138 + ex / 6 : (948 + ex) / (float) n, itemW = Math.min(120, slotW - 4);
        final float x0 = n == 7 && !vertical ? 38 : 38 + (slotW - itemW) / 2;
        if (vertical) cs0 = Math.min(cs0, slotW - 10);                            // con muchos botones, que no se monten
        final float cs = cs0;          // círculo
        if (sideDock) {
            View rail = new View(this);
            rail.setBackground(round(DOCK, 20));
            place(board, rail, railX, 12, RAIL, boardH - 24);
        }
        for (int i = 0; i < n; i++) {
            final int idx = i;
            String t = dockTarget(i);
            LinearLayout b = new LinearLayout(this);
            b.setOrientation(LinearLayout.VERTICAL);
            b.setGravity(Gravity.CENTER_HORIZONTAL);
            Drawable appIc = t.startsWith("app:") ? appIcon(t.substring(4)) : appStyle ? fnAppIcon(t.substring(3)) : null;
            if (appIc != null) {
                FrameLayout f = new FrameLayout(this);
                GradientDrawable g = new GradientDrawable();
                g.setShape(GradientDrawable.OVAL);
                g.setColor(CIRCLE);
                f.setBackground(g);
                ImageView iv = new ImageView(this);
                iv.setImageDrawable(appIc);
                iv.setScaleType(ImageView.ScaleType.FIT_CENTER);
                FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams((int) (cs * 0.69f * s), (int) (cs * 0.69f * s));
                lp.gravity = Gravity.CENTER;
                f.addView(iv, lp);
                b.addView(f, new LinearLayout.LayoutParams((int) (cs * s), (int) (cs * s)));
            } else {
                String id = t.startsWith("fn:") ? t.substring(3) : dockDefault(i);
                b.addView(circleIcon(dockFn(id)[2], cs, cs * 0.44f, CIRCLE), new LinearLayout.LayoutParams((int) (cs * s), (int) (cs * s)));
            }
            if (dockLabels) {
                TextView l = tv(dockName(i), lblSize, SOFT, false);
                l.setGravity(Gravity.CENTER_HORIZONTAL);
                l.setSingleLine(true);
                l.setEllipsize(android.text.TextUtils.TruncateAt.END);
                l.setPadding(0, (int) (lblPad * s), 0, 0);
                b.addView(l, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            } else {
                b.setGravity(Gravity.CENTER);   // sin nombres: el círculo queda centrado en la franja
            }
            if (sideDock) { b.setGravity(Gravity.CENTER); place(board, b, railX, 12 + step * i, RAIL, step); }
            else if (compactDock) { b.setGravity(Gravity.CENTER); place(board, b, x0 + slotW * i, dockTop + 4, itemW, boardH - dockTop - 8); }
            else place(board, b, x0 + slotW * i, dockTop + (dockLabels ? 18 : 6), itemW, dockLabels ? 110 : 132);
            b.setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) { runDock(idx); }
            });
            b.setOnLongClickListener(new View.OnLongClickListener() {
                public boolean onLongClick(View v) { dockMenu(idx, null); return true; }
            });
        }
    }

    private void runDock(int i) {
        String t = dockTarget(i);
        if (t.startsWith("app:")) {
            try {
                Intent it = new Intent(Intent.ACTION_MAIN);
                it.addCategory(Intent.CATEGORY_LAUNCHER);
                it.setComponent(ComponentName.unflattenFromString(t.substring(4)));
                it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED);
                startActivity(it);
            } catch (Throwable e) {
                toast("Couldn't open “" + dockName(i) + "”. Long-press it to choose another app.");
            }
            return;
        }
        runFn(t.substring(3));
    }

    private void runFn(String id) {
        if ("radio".equals(id)) openSlot(0);
        else if ("bt".equals(id)) openSlot(1);
        else if ("cam".equals(id)) openSlot(2);
        else if ("files".equals(id)) openSlot(3);
        else if ("settings".equals(id)) openSlot(4);
        else if ("web".equals(id)) openBrowser();
        else if ("music".equals(id)) openMusicApp();
        else if ("nav".equals(id)) openNavApp();
        else if ("aa".equals(id)) openAndroidAuto();
        else if ("carplay".equals(id)) openCarPlay();
        else if ("nav_home".equals(id)) navigateSavedSlot("nav_home", "Home");
        else if ("nav_work".equals(id)) navigateSavedSlot("nav_work", "Work");
        else if ("prayer".equals(id)) showCompanionDialog();
        else if ("quran".equals(id)) showFaithRadioDialog();
        else if ("dua_safar".equals(id)) openTravelPrayerDialog();
        else if ("masjid".equals(id)) findNearestWorship();
        else if ("vol".equals(id)) showVolumeDialog();
        else openDrawer();
    }

    private void navigateSavedSlot(String key, String label) {
        Nav.Place p = Nav.savedPlace(this, key);
        if (p == null) {
            toast("Set up “" + label + "” first in Navigation");
            if (prefs.getBoolean("map_live", true)) openNavSearch();
            return;
        }
        startInternalNav(p);
    }

    private void showVolumeDialog() {
        final AudioManager am = (AudioManager) getSystemService(AUDIO_SERVICE);
        if (am == null) { toast("Audio unavailable"); return; }
        final int max = Math.max(1, am.getStreamMaxVolume(AudioManager.STREAM_MUSIC));
        final int[] lastNonZero = {Math.max(1, am.getStreamVolume(AudioManager.STREAM_MUSIC))};

        LinearLayout lay = new LinearLayout(this);
        lay.setOrientation(LinearLayout.VERTICAL);
        lay.setPadding((int) (24 * s), (int) (14 * s), (int) (24 * s), (int) (10 * s));

        final TextView pctTv = tv("", 26, TEXT, true);
        pctTv.setGravity(Gravity.CENTER);
        lay.addView(pctTv, new LinearLayout.LayoutParams(-1, -2));

        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, (int) (14 * s), 0, (int) (14 * s));

        TextView minusBtn = tv("−", 22, TEXT, true);
        minusBtn.setGravity(Gravity.CENTER);
        minusBtn.setBackground(round(BTN, 12));
        row.addView(minusBtn, new LinearLayout.LayoutParams((int) (48 * s), (int) (44 * s)));

        final SeekBar bar = new SeekBar(this);
        bar.setMax(max);
        bar.setProgress(am.getStreamVolume(AudioManager.STREAM_MUSIC));
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(0, -2, 1);
        slp.leftMargin = (int) (10 * s);
        slp.rightMargin = (int) (10 * s);
        row.addView(bar, slp);

        TextView plusBtn = tv("+", 22, TEXT, true);
        plusBtn.setGravity(Gravity.CENTER);
        plusBtn.setBackground(round(BTN, 12));
        row.addView(plusBtn, new LinearLayout.LayoutParams((int) (48 * s), (int) (44 * s)));
        lay.addView(row, new LinearLayout.LayoutParams(-1, -2));

        final TextView muteBtn = tv("", 13, SOFT, true);
        muteBtn.setGravity(Gravity.CENTER);
        muteBtn.setBackground(round(INNER, 12));
        muteBtn.setPadding((int) (14 * s), (int) (10 * s), (int) (14 * s), (int) (10 * s));
        lay.addView(muteBtn, new LinearLayout.LayoutParams(-1, -2));

        final Runnable refresh = new Runnable() {
            public void run() {
                int v = am.getStreamVolume(AudioManager.STREAM_MUSIC);
                if (v > 0) lastNonZero[0] = v;
                bar.setProgress(v);
                int pct = (int) Math.round(100.0 * v / max);
                pctTv.setText(v == 0 ? I18n.t("Muted") : pct + "% (" + v + "/" + max + ")");
                muteBtn.setText(I18n.t(v == 0 ? "Unmute" : "Mute"));
                muteBtn.setTextColor(v == 0 ? RED : SOFT);
            }
        };
        refresh.run();

        bar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                if (fromUser) {
                    am.setStreamVolume(AudioManager.STREAM_MUSIC, progress, 0);
                    refresh.run();
                }
            }
            public void onStartTrackingTouch(SeekBar seekBar) { }
            public void onStopTrackingTouch(SeekBar seekBar) { }
        });
        minusBtn.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                int cur = am.getStreamVolume(AudioManager.STREAM_MUSIC);
                am.setStreamVolume(AudioManager.STREAM_MUSIC, Math.max(0, cur - 1), 0);
                refresh.run();
            }
        });
        plusBtn.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                int cur = am.getStreamVolume(AudioManager.STREAM_MUSIC);
                am.setStreamVolume(AudioManager.STREAM_MUSIC, Math.min(max, cur + 1), 0);
                refresh.run();
            }
        });
        muteBtn.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                int cur = am.getStreamVolume(AudioManager.STREAM_MUSIC);
                int target = cur == 0 ? lastNonZero[0] : 0;
                am.setStreamVolume(AudioManager.STREAM_MUSIC, target, 0);
                refresh.run();
            }
        });

        new TB(this, dlg())
            .setTitle("Media volume")
            .setView(lay)
            .setPositiveButton("Done", null)
            .show();
    }

    /** Menú del botón N: cambiar app o función, cambiar nombre, volver a lo de siempre. */
    private void dockMenu(final int i, final Runnable after) {
        final String def = dockFn(dockDefault(i))[1];
        new TB(this, dlg())
            .setTitle("Button " + (i + 1) + " · " + dockName(i))
            .setItems(new String[]{"Change app or function", "Rename", "Reset (" + ("web".equals(dockDefault(i)) ? "Browser" : def) + ")"},
                new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int w) {
                        if (w == 0) pickDock(i, after);
                        else if (w == 1) renameDock(i, after);
                        else {
                            prefs.edit().remove("dock_" + i).remove("dock_" + i + "_name").apply();
                            toast("Button reset");
                            dockChanged(after);
                        }
                    }
                })
            .setNegativeButton("Close", null)
            .show();
    }

    private void dockChanged(Runnable after) {
        rebuild();
        if (after != null) after.run();
    }

    private void pickDock(final int i, final Runnable after) {
        final TargetCb save = new TargetCb() { public void on(String target) {
            prefs.edit().putString("dock_" + i, target).remove("dock_" + i + "_name").apply();
            toast("Saved: " + dockName(i));
            dockChanged(after);
        }};
        final List<String[]> extra = new ArrayList<String[]>();
        extra.add(new String[]{"fns", "★  Crux functions (Music, Navigation, Android Auto…)", "apps"});
        pickApp("What does button " + (i + 1) + " open?", extra, null, true, new TargetCb() { public void on(String target) {
            if (!"fns".equals(target)) { save.on(target); return; }
            List<String[]> fns = new ArrayList<String[]>();
            for (String[] f : DOCK_FNS) fns.add(new String[]{"fn:" + f[0], f[1], f[2]});
            pickApp("Button " + (i + 1) + " function", fns, null, false, save);
        }});
    }

    private void renameDock(final int i, final Runnable after) {
        final android.widget.EditText et = field();
        et.setSingleLine(true);
        et.setText(dockName(i));
        et.setSelection(et.getText().length());
        FrameLayout wrap = new FrameLayout(this);
        int pad = (int) (20 * s);
        wrap.setPadding(pad, pad / 2, pad, 0);
        wrap.addView(et);
        new TB(this, dlg())
            .setTitle("Button " + (i + 1) + " name (empty = the app's name)")
            .setView(wrap)
            .setPositiveButton("Save", new DialogInterface.OnClickListener() { public void onClick(DialogInterface d, int w) {
                prefs.edit().putString("dock_" + i + "_name", et.getText().toString().trim()).apply();
                dockChanged(after);
            }})
            .setNegativeButton("Cancel", null)
            .show();
    }

    interface TargetCb { void on(String target); }

    /**
     * Lista para elegir una app, con su ícono. `extra`: opciones fijas arriba ({valor, texto, ícono}).
     * `pin`: paquetes que van primero (p. ej. apps de navegación). Devuelve "app:paquete/Actividad" o el valor extra.
     */
    private void pickApp(String title, final List<String[]> extra, String[] pin, boolean withApps, final TargetCb cb) {
        final PackageManager pm = getPackageManager();
        final List<ResolveInfo> list = new ArrayList<ResolveInfo>();
        if (withApps) {
            if (pin != null) for (String p : pin) for (ResolveInfo r : apps) if (r.activityInfo.packageName.equals(p)) list.add(r);
            for (ResolveInfo r : apps) if (!list.contains(r)) list.add(r);
        }
        final int nx = extra == null ? 0 : extra.size();
        final HashMap<Integer, Drawable> icons = new HashMap<Integer, Drawable>();
        BaseAdapter ad = new BaseAdapter() {
            public int getCount() { return nx + list.size(); }
            public Object getItem(int pos) { return pos; }
            public long getItemId(int pos) { return pos; }
            public View getView(int pos, View cv, ViewGroup parent) {
                LinearLayout row = new LinearLayout(Main.this);
                row.setGravity(Gravity.CENTER_VERTICAL);
                row.setPadding((int) (20 * s), (int) (10 * s), (int) (20 * s), (int) (10 * s));
                TextView t;
                if (pos < nx) {
                    String[] e = extra.get(pos);
                    View ic = e[2] != null ? icon(e[2], 28) : new View(Main.this);
                    row.addView(ic, new LinearLayout.LayoutParams((int) (36 * s), (int) (28 * s)));
                    t = tv(e[1], 17, LIGHT ? 0xFF1A1A1A : Color.WHITE, true);
                } else {
                    ResolveInfo r = list.get(pos - nx);
                    Drawable d = icons.get(pos);
                    if (d == null) { try { d = iconOf(r); } catch (Throwable e) { d = null; } if (d != null) icons.put(pos, d); }
                    ImageView iv = new ImageView(Main.this);
                    iv.setImageDrawable(d);
                    iv.setScaleType(ImageView.ScaleType.FIT_CENTER);
                    row.addView(iv, new LinearLayout.LayoutParams((int) (36 * s), (int) (36 * s)));
                    t = tv(String.valueOf(r.loadLabel(pm)), 17, LIGHT ? 0xFF1A1A1A : Color.WHITE, false);
                }
                t.setPadding((int) (16 * s), 0, 0, 0);
                row.addView(t, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
                return row;
            }
        };
        new TB(this, dlg())
            .setTitle(title)
            .setAdapter(ad, new DialogInterface.OnClickListener() {
                public void onClick(DialogInterface d, int which) {
                    if (which < nx) { cb.on(extra.get(which)[0]); return; }
                    ResolveInfo r = list.get(which - nx);
                    cb.on("app:" + new ComponentName(r.activityInfo.packageName, r.activityInfo.name).flattenToString());
                }
            })
            .setNegativeButton("Cancel", null)
            .show();
    }

    // ── apps preferidas ──

    static final String[] MUSIC_PKGS = {"com.spotify.music", "in.krosbits.musicolet", "com.google.android.apps.youtube.music",
        "com.maxrave.simpmusic", "com.maxmpz.audioplayer", "org.videolan.vlc", "deezer.android.app", "com.amazon.mp3",
        "com.apple.android.music", "com.soundcloud.android", "com.google.android.youtube", "com.aspiro.tidal", "com.zionhuang.music",
        "it.vfsfitvnm.vimusic", "app.vitune.android", "com.kapp.youtube.final"};
    static final String[] NAV_PKGS = {"com.waze", "com.google.android.apps.maps", "com.google.android.apps.mapslite", "com.sygic.aura",
        "net.osmand", "net.osmand.plus", "app.organicmaps", "com.mapswithme.maps.pro", "com.here.app.maps", "ru.yandex.yandexnavi",
        "com.huawei.maps.app", "cz.seznam.mapy", "com.tomtom.gplay.navapp", "com.navitel", "com.magicearth.app"};

    private String firstInstalled(String[] pkgs) {
        for (String p : pkgs) if (getPackageManager().getLaunchIntentForPackage(p) != null) return p;
        return null;
    }

    /** Toca el reproductor: la app de música elegida; si no hay, la de la fuente que suena. */
    private void openMusicApp() {
        if (FaithRadio.isActive()) { showFaithRadioDialog(); return; }
        if (launchSaved("music_app")) return;
        if ("Android Auto".equals(curSource) && launchPkg(PKG_HUR)) return;
        if ("Bluetooth".equals(curSource)) { ComponentName cn = btMusicApp(); if (cn != null && launchComponent(cn)) return; }
        String p = firstInstalled(MUSIC_PKGS);
        if (p != null && launchPkg(p)) return;
        toast("Choose your music app");
        pickFor("music_app", "Music", null);
    }

    /** App de navegación elegida; si se elige integrada en el mapa, abre búsqueda/menú interno. */
    private void openNavApp() {
        String navPref = prefs.getString("nav_app", null);
        if (prefs.getBoolean("map_live", true) && "internal".equals(navPref)) {
            if (Nav.active != null) openNavMenu();
            else openNavSearch();
            return;
        }
        openExternalNavApp();
    }

    private void openExternalNavApp() {
        String navPref = prefs.getString("nav_app", null);
        if (navPref != null && !"internal".equals(navPref) && launchSaved("nav_app")) return;
        String p = firstInstalled(NAV_PKGS);
        if (p != null && launchPkg(p)) return;
        toast("Choose your navigation app");
        pickFor("nav_app", "Navigation", null);
    }

    private void openNavSearch() {
        openNavSearch(false);
    }

    private void openNavSearch(final boolean insertActive) {
        if (!prefs.getBoolean("map_live", true)) { toast("Turn on Live map in Settings → Map & weather"); return; }
        final android.app.AlertDialog[] dref = new android.app.AlertDialog[1];
        final boolean[] addStopMode = {false};
        LinearLayout wrap = new LinearLayout(this);
        wrap.setOrientation(LinearLayout.VERTICAL);
        int pad = (int) (20 * s);
        wrap.setPadding(pad, pad / 2, pad, 0);

        final android.widget.EditText et = field();
        et.setSingleLine(true);
        et.setHint(I18n.t(insertActive ? "Search stop along route" : "Type an address or place"));
        et.setImeOptions(android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH);
        et.setOnEditorActionListener(new TextView.OnEditorActionListener() {
            public boolean onEditorAction(TextView v, int actionId, KeyEvent event) {
                if (actionId == android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH
                        || (event != null && event.getKeyCode() == KeyEvent.KEYCODE_ENTER && event.getAction() == KeyEvent.ACTION_DOWN)) {
                    if (dref[0] != null) try { dref[0].dismiss(); } catch (Throwable ignored) { }
                    searchNav(et.getText().toString(), insertActive, addStopMode[0]);
                    return true;
                }
                return false;
            }
        });
        wrap.addView(et, new LinearLayout.LayoutParams(-1, -2));

        android.widget.ScrollView sc = new android.widget.ScrollView(this);
        LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(0, (int) (10 * s), 0, 0);

        if (!insertActive && !pendingStops.isEmpty()) {
            LinearLayout hdrRow = new LinearLayout(this);
            hdrRow.setGravity(Gravity.CENTER_VERTICAL);
            TextView stHdr = tv(I18n.t("STOPS") + " (" + pendingStops.size() + ")", 11, RED, true);
            hdrRow.addView(stHdr, new LinearLayout.LayoutParams(0, -2, 1));
            TextView clrBtn = tv("Clear", 11, MUTED, true);
            clrBtn.setPadding((int) (8 * s), (int) (4 * s), (int) (4 * s), (int) (4 * s));
            clrBtn.setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) {
                    pendingStops.clear();
                    if (dref[0] != null) try { dref[0].dismiss(); } catch (Throwable ignored) { }
                    openNavSearch(false);
                }
            });
            hdrRow.addView(clrBtn);
            body.addView(hdrRow);
            for (int i = 0; i < pendingStops.size(); i++) {
                final int stopIdx = i;
                Nav.Place st = pendingStops.get(i);
                LinearLayout sRow = new LinearLayout(this);
                sRow.setGravity(Gravity.CENTER_VERTICAL);
                sRow.setBackground(round(INNER, 10));
                sRow.setPadding((int) (12 * s), (int) (8 * s), (int) (12 * s), (int) (8 * s));
                TextView sTv = tv("", 13, TEXT, true);
                sTv.setText((i + 1) + ". " + st.name);
                sRow.addView(sTv, new LinearLayout.LayoutParams(0, -2, 1));
                TextView del = tv("✕", 13, MUTED, true);
                del.setPadding((int) (10 * s), (int) (2 * s), (int) (2 * s), (int) (2 * s));
                del.setOnClickListener(new View.OnClickListener() {
                    public void onClick(View v) {
                        if (stopIdx < pendingStops.size()) pendingStops.remove(stopIdx);
                        if (dref[0] != null) try { dref[0].dismiss(); } catch (Throwable ignored) { }
                        openNavSearch(false);
                    }
                });
                sRow.addView(del);
                LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(-1, -2);
                slp.topMargin = (int) (4 * s);
                slp.bottomMargin = (int) (4 * s);
                body.addView(sRow, slp);
            }
        }

        if (!insertActive) {
            final TextView addStopPill = tv("+ Add stop along route", 12, SOFT, true);
            addStopPill.setGravity(Gravity.CENTER);
            addStopPill.setBackground(round(INNER, 10));
            addStopPill.setPadding((int) (12 * s), (int) (7 * s), (int) (12 * s), (int) (7 * s));
            addStopPill.setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) {
                    addStopMode[0] = !addStopMode[0];
                    addStopPill.setBackground(round(addStopMode[0] ? RED : INNER, 10));
                    addStopPill.setTextColor(addStopMode[0] ? Color.WHITE : SOFT);
                    addStopPill.setText(I18n.t(addStopMode[0] ? "Stop mode active: pick a stop" : "+ Add stop along route"));
                }
            });
            LinearLayout.LayoutParams alp = new LinearLayout.LayoutParams(-1, -2);
            alp.bottomMargin = (int) (8 * s);
            body.addView(addStopPill, alp);
        }

        LinearLayout quickRow = new LinearLayout(this);
        quickRow.setOrientation(LinearLayout.HORIZONTAL);
        addQuickSlot(quickRow, "nav_home", "Home", true, dref, insertActive, addStopMode);
        addQuickSlot(quickRow, "nav_work", "Work", false, dref, insertActive, addStopMode);
        LinearLayout.LayoutParams qlp = new LinearLayout.LayoutParams(-1, -2);
        qlp.bottomMargin = (int) (8 * s);
        body.addView(quickRow, qlp);

        final Nav.Place parked = Nav.getParkedCar(this);
        if (parked != null) {
            LinearLayout pRow = new LinearLayout(this);
            pRow.setGravity(Gravity.CENTER_VERTICAL);
            pRow.setBackground(round(INNER, 12));
            pRow.setPadding((int) (12 * s), (int) (9 * s), (int) (12 * s), (int) (9 * s));
            ImageView pIc = icon("directions_car", 20);
            pIc.setColorFilter(RED);
            pRow.addView(pIc, new LinearLayout.LayoutParams((int) (20 * s), (int) (20 * s)));
            LinearLayout pCol = new LinearLayout(this);
            pCol.setOrientation(LinearLayout.VERTICAL);
            pCol.setPadding((int) (10 * s), 0, 0, 0);
            TextView pTit = tv("Parked car", 14, TEXT, true);
            pCol.addView(pTit);
            if (parked.sub != null && parked.sub.length() > 0) {
                TextView pSub = tv("", 11, MUTED, false);
                pSub.setText(parked.sub);
                pCol.addView(pSub);
            }
            pRow.addView(pCol, new LinearLayout.LayoutParams(0, -2, 1));
            LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(-1, -2);
            plp.bottomMargin = (int) (8 * s);
            body.addView(pRow, plp);
            pRow.setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) {
                    if (dref[0] != null) try { dref[0].dismiss(); } catch (Throwable ignored) { }
                    handlePickedPlace(parked, insertActive, addStopMode[0]);
                }
            });
            pRow.setOnLongClickListener(new View.OnLongClickListener() {
                public boolean onLongClick(View v) {
                    if (dref[0] != null) try { dref[0].dismiss(); } catch (Throwable ignored) { }
                    String[] opts = {I18n.t("Go now"), I18n.t("Add as stop"), I18n.t("Clear")};
                    new TB(Main.this, dlg()).raw()
                        .setTitle(parked.name)
                        .setItems(opts, new DialogInterface.OnClickListener() {
                            public void onClick(DialogInterface d, int w) {
                                if (w == 0) startInternalNav(parked);
                                else if (w == 1) handlePickedPlace(parked, insertActive, true);
                                else {
                                    Nav.clearParkedCar(Main.this);
                                    toast("Removed");
                                    openNavSearch(insertActive);
                                }
                            }
                        })
                        .setNegativeButton("Cancel", null)
                        .show();
                    return true;
                }
            });
        }

        if (LiveMapView.fileMap != null || Faith.isEnabled(prefs)) {
            LinearLayout catRow = new LinearLayout(this);
            catRow.setOrientation(LinearLayout.HORIZONTAL);
            String worshipCat = Faith.worshipCategory(prefs);
            String worshipShort = Faith.worshipShortLabel(prefs);
            String[][] cats = LiveMapView.fileMap != null
                ? (worshipCat != null
                    ? new String[][]{{"fuel", "Fuel"}, {"health", "Health"}, {"parking", "Parking"}, {"food", "Food"}, {worshipCat, worshipShort}}
                    : new String[][]{{"fuel", "Fuel"}, {"health", "Health"}, {"parking", "Parking"}, {"food", "Food"}})
                : new String[][]{{worshipCat, "Nearest " + worshipShort}};
            for (int i = 0; i < cats.length; i++) {
                final String cKey = cats[i][0];
                final String cLbl = cats[i][1];
                TextView pill = tv(cLbl, 12, TEXT, true);
                pill.setGravity(Gravity.CENTER);
                pill.setBackground(round(INNER, 10));
                pill.setPadding((int) (6 * s), (int) (8 * s), (int) (6 * s), (int) (8 * s));
                LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(0, -2, 1);
                if (i + 1 < cats.length) plp.rightMargin = (int) (6 * s);
                catRow.addView(pill, plp);
                pill.setOnClickListener(new View.OnClickListener() {
                    public void onClick(View v) {
                        if (dref[0] != null) try { dref[0].dismiss(); } catch (Throwable ignored) { }
                        searchNavCategory(cKey, cLbl, insertActive, addStopMode[0]);
                    }
                });
            }
            LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(-1, -2);
            clp.bottomMargin = (int) (6 * s);
            body.addView(catRow, clp);
        }

        addPlaceSection(body, "FAVORITES", Nav.favorites(this), dref, insertActive, addStopMode);
        addPlaceSection(body, "RECENTS", Nav.recents(this), dref, insertActive, addStopMode);

        sc.addView(body, new LinearLayout.LayoutParams(-1, -2));
        wrap.addView(sc, new LinearLayout.LayoutParams(-1, -2));

        TB b = new TB(this, dlg()).wide()
            .setTitle(insertActive ? "Add stop along route" : (!pendingStops.isEmpty() ? "Choose final destination" : "Where to?"))
            .setView(wrap)
            .setPositiveButton("Search", new DialogInterface.OnClickListener() {
                public void onClick(DialogInterface d, int w) { searchNav(et.getText().toString(), insertActive, addStopMode[0]); }
            })
            .setNegativeButton("Cancel", null);
        if (!insertActive && Nav.active != null) {
            b.setNeutralButton("Stop", new DialogInterface.OnClickListener() {
                public void onClick(DialogInterface d, int w) { stopInternalNav(); }
            });
        }
        dref[0] = b.show();
    }

    private void addQuickSlot(LinearLayout parent, final String key, final String label, boolean leftMarginRight,
                              final android.app.AlertDialog[] dref, final boolean insertActive, final boolean[] addStopMode) {
        final Nav.Place saved = Nav.savedPlace(this, key);
        LinearLayout slot = new LinearLayout(this);
        slot.setOrientation(LinearLayout.VERTICAL);
        slot.setBackground(round(INNER, 12));
        slot.setPadding((int) (12 * s), (int) (9 * s), (int) (12 * s), (int) (9 * s));
        slot.addView(tv(label, 14, TEXT, true));
        TextView sub = tv("", 11, saved != null ? SOFT : MUTED, false);
        sub.setText(saved != null ? saved.name : I18n.t("Tap to save current GPS"));
        sub.setPadding(0, (int) (2 * s), 0, 0);
        slot.addView(sub);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, -2, 1);
        if (leftMarginRight) lp.rightMargin = (int) (8 * s);
        parent.addView(slot, lp);
        slot.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                if (dref[0] != null) try { dref[0].dismiss(); } catch (Throwable ignored) { }
                if (saved != null) {
                    handlePickedPlace(saved, insertActive, addStopMode != null && addStopMode[0]);
                } else if (saveCurrentGpsAs(key, label)) {
                    openNavSearch(insertActive);
                }
            }
        });
        if (saved != null) {
            slot.setOnLongClickListener(new View.OnLongClickListener() {
                public boolean onLongClick(View v) {
                    if (dref[0] != null) try { dref[0].dismiss(); } catch (Throwable ignored) { }
                    String[] items = {
                        I18n.t("Go now"),
                        I18n.t("Add as stop"),
                        I18n.t("Update with current GPS"),
                        I18n.t("Clear")
                    };
                    new TB(Main.this, dlg()).raw()
                        .setTitle(I18n.t(label))
                        .setItems(items, new DialogInterface.OnClickListener() {
                            public void onClick(DialogInterface d, int w) {
                                if (w == 0) startInternalNav(saved);
                                else if (w == 1) handlePickedPlace(saved, insertActive, true);
                                else if (w == 2) { if (saveCurrentGpsAs(key, label)) openNavSearch(insertActive); }
                                else {
                                    Nav.setSavedPlace(Main.this, key, null);
                                    toast("Removed");
                                    openNavSearch(insertActive);
                                }
                            }
                        })
                        .setNegativeButton("Cancel", null)
                        .show();
                    return true;
                }
            });
        }
    }

    private boolean saveCurrentGpsAs(String key, String label) {
        if (Double.isNaN(wLat) || Double.isNaN(wLon)) seedLastLocation();
        if (Double.isNaN(wLat) || Double.isNaN(wLon)) {
            toast("Waiting for GPS signal to save location");
            return false;
        }
        Nav.Place p = new Nav.Place();
        p.name = I18n.t(label);
        p.sub = String.format(java.util.Locale.US, "%.5f, %.5f", wLat, wLon);
        p.lat = wLat;
        p.lon = wLon;
        Nav.setSavedPlace(this, key, p);
        toast("nav_home".equals(key) ? "Saved as Home" : "Saved as Work");
        return true;
    }

    private void addPlaceSection(LinearLayout body, String title, List<Nav.Place> items,
                                 final android.app.AlertDialog[] dref, final boolean insertActive, final boolean[] addStopMode) {
        if (items == null || items.isEmpty()) return;
        TextView hdr = tv(title, 11, MUTED, true);
        hdr.setPadding(0, (int) (8 * s), 0, (int) (6 * s));
        body.addView(hdr);
        for (int i = 0; i < items.size(); i++) {
            final Nav.Place p = items.get(i);
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.VERTICAL);
            row.setBackground(round(INNER, 12));
            row.setPadding((int) (14 * s), (int) (10 * s), (int) (14 * s), (int) (10 * s));
            TextView nt = tv("", 15, TEXT, true);
            nt.setText(p.name);
            row.addView(nt);
            if (p.sub != null && p.sub.length() > 0) {
                TextView st = tv("", 12, MUTED, false);
                st.setText(p.sub);
                st.setPadding(0, (int) (2 * s), 0, 0);
                row.addView(st);
            }
            LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(-1, -2);
            rlp.bottomMargin = (int) (6 * s);
            body.addView(row, rlp);
            row.setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) {
                    if (dref[0] != null) try { dref[0].dismiss(); } catch (Throwable ignored) { }
                    handlePickedPlace(p, insertActive, addStopMode != null && addStopMode[0]);
                }
            });
            row.setOnLongClickListener(new View.OnLongClickListener() {
                public boolean onLongClick(View v) {
                    if (dref[0] != null) try { dref[0].dismiss(); } catch (Throwable ignored) { }
                    openPlaceOptions(p);
                    return true;
                }
            });
        }
    }

    private void openPlaceOptions(final Nav.Place p) {
        final boolean fav = Nav.isFavorite(this, p);
        String[] items = {
            I18n.t("Go now"),
            I18n.t("Add as stop"),
            I18n.t(fav ? "Remove from favorites" : "Add to favorites"),
            I18n.t("Save as Home"),
            I18n.t("Save as Work")
        };
        new TB(this, dlg()).raw()
            .setTitle(p.name)
            .setItems(items, new DialogInterface.OnClickListener() {
                public void onClick(DialogInterface d, int w) {
                    if (w == 0) startInternalNav(p);
                    else if (w == 1) handlePickedPlace(p, false, true);
                    else if (w == 2) {
                        boolean added = Nav.toggleFavorite(Main.this, p);
                        toast(added ? "Added to favorites" : "Removed from favorites");
                    } else if (w == 3) {
                        Nav.setSavedPlace(Main.this, "nav_home", p);
                        toast("Saved as Home");
                    } else {
                        Nav.setSavedPlace(Main.this, "nav_work", p);
                        toast("Saved as Work");
                    }
                }
            })
            .setNegativeButton("Close", null)
            .show();
    }

    private void handlePickedPlace(Nav.Place p, boolean insertActive, boolean asStop) {
        if (p == null) return;
        if (insertActive) {
            insertStopIntoActive(p);
            return;
        }
        if (asStop) {
            pendingStops.add(p);
            toast(I18n.t("Stop added") + ": " + p.name);
            openNavSearch(false);
            return;
        }
        startInternalNav(p);
    }

    private void insertStopIntoActive(Nav.Place stop) {
        Nav.Route cur = Nav.active;
        if (cur == null) { startInternalNav(stop); return; }
        List<Nav.Place> stops = new ArrayList<Nav.Place>();
        if (cur.waypoints != null) stops.addAll(cur.waypoints);
        stops.add(stop);
        Nav.Place dest = new Nav.Place();
        dest.name = cur.destName != null && cur.destName.length() > 0
                ? cur.destName : String.format(java.util.Locale.US, "%.5f, %.5f", cur.destLat, cur.destLon);
        dest.lat = cur.destLat;
        dest.lon = cur.destLon;
        stops.add(dest);
        startRouteWithStops(stops, dest, false);
    }

    private void searchNav(String query, final boolean insertActive, final boolean asStop) {
        final String q = query == null ? "" : query.trim();
        if (q.length() == 0) { toast("Type an address or place"); return; }
        toast("Searching…");
        Nav.search(this, q, wLat, wLon, useMph(), new Nav.SearchCb() {
            public void onResult(List<Nav.Place> places, String error) {
                if (isFinishing()) return;
                if (places == null) { toast(error != null ? error : "Couldn't search"); return; }
                if (places.isEmpty()) { toast("No results found"); return; }
                String pfx = I18n.t(insertActive || asStop ? "Pick a stop" : "Results");
                showSearchResults(pfx + ": " + q, places, insertActive, asStop);
            }
        });
    }

    private void searchNavCategory(String cat, final String label, final boolean insertActive, final boolean asStop) {
        if (Double.isNaN(wLat) || Double.isNaN(wLon)) seedLastLocation();
        toast("Searching…");
        Nav.searchCategory(this, cat, wLat, wLon, useMph(), new Nav.SearchCb() {
            public void onResult(List<Nav.Place> places, String error) {
                if (isFinishing()) return;
                if (places == null || places.isEmpty()) {
                    toast(error != null ? error : "No results found");
                    return;
                }
                String tit = insertActive || asStop ? I18n.t("Pick a stop") + " · " + I18n.t(label) : I18n.t(label);
                showSearchResults(tit, places, insertActive, asStop);
            }
        });
    }

    private void showSearchResults(String title, final List<Nav.Place> places, final boolean insertActive, final boolean asStop) {
        BaseAdapter ad = new BaseAdapter() {
            public int getCount() { return places.size(); }
            public Object getItem(int pos) { return places.get(pos); }
            public long getItemId(int pos) { return pos; }
            public View getView(int pos, View cv, ViewGroup parent) {
                Nav.Place p = places.get(pos);
                LinearLayout row = new LinearLayout(Main.this);
                row.setOrientation(LinearLayout.VERTICAL);
                row.setPadding((int) (22 * s), (int) (12 * s), (int) (22 * s), (int) (12 * s));
                TextView t = tv("", 16, TEXT, true);
                t.setText(p.name);
                row.addView(t);
                if (p.sub != null && p.sub.length() > 0) {
                    TextView sub = tv("", 13, MUTED, false);
                    sub.setText(p.sub);
                    sub.setPadding(0, (int) (2 * s), 0, 0);
                    row.addView(sub);
                }
                return row;
            }
        };
        new TB(Main.this, dlg()).raw()
            .setTitle(title)
            .setAdapter(ad, new DialogInterface.OnClickListener() {
                public void onClick(DialogInterface d, int w) { handlePickedPlace(places.get(w), insertActive, asStop); }
            })
            .setNegativeButton(I18n.t("Cancel"), null)
            .show();
    }

    private void startInternalNav(final Nav.Place dest) {
        List<Nav.Place> stops = new ArrayList<Nav.Place>(pendingStops.size() + 1);
        stops.addAll(pendingStops);
        stops.add(dest);
        boolean wantAlt = stops.size() == 1 && prefs.getBoolean("nav_alternatives", true);
        startRouteWithStops(stops, dest, wantAlt);
    }

    private void startRouteWithStops(final List<Nav.Place> stops, final Nav.Place dest, boolean wantAlt) {
        if (Double.isNaN(wLat) || Double.isNaN(wLon)) seedLastLocation();
        if (Double.isNaN(wLat) || Double.isNaN(wLon)) {
            toast("Waiting for GPS signal to calculate the route");
            return;
        }
        Nav.saveRecent(this, dest);
        if (Nav.active == null) Nav.savedHeadingUp = prefs.getBoolean("map_heading", false);
        toast("Calculating route…");
        Nav.fetchRoutes(this, wLat, wLon, stops, wantAlt && stops.size() == 1, new Nav.RoutesCb() {
            public void onRoutes(List<Nav.Route> routes, String error) {
                if (isFinishing()) return;
                if (routes == null || routes.isEmpty()) {
                    toast(error != null ? error : "Couldn't calculate route");
                    return;
                }
                pendingStops.clear();
                if (routes.size() == 1) activateChosenRoute(routes.get(0));
                else showRouteChooser(routes);
            }
        });
    }

    private void activateChosenRoute(Nav.Route r) {
        Nav.activate(this, r);
        Nav.announceStart(this, r);
        LiveMapView.headingUp = true;
        updateNavHud();
        if (liveMap != null) liveMap.invalidate();
        if (!r.incidents.isEmpty()) {
            toast(r.incidents.size() + " " + I18n.t(r.incidents.size() == 1 ? "incident on route" : "incidents on route"));
        } else if ("cache".equals(r.source)) {
            toast("Saved route (offline)");
        } else if (r.offline) {
            toast("Approximate route (local offline map)");
        }
    }

    private void showRouteChooser(final List<Nav.Route> routes) {
        final Nav.Route prevActive = Nav.active;
        Nav.active = routes.get(0);
        Nav.altRoutes = new ArrayList<Nav.Route>(routes.subList(1, routes.size()));
        if (liveMap != null) liveMap.invalidate();

        final boolean mph = useMph();
        BaseAdapter ad = new BaseAdapter() {
            public int getCount() { return routes.size(); }
            public Object getItem(int pos) { return routes.get(pos); }
            public long getItemId(int pos) { return pos; }
            public View getView(int pos, View cv, ViewGroup parent) {
                Nav.Route rt = routes.get(pos);
                LinearLayout row = new LinearLayout(Main.this);
                row.setOrientation(LinearLayout.VERTICAL);
                row.setPadding((int) (22 * s), (int) (12 * s), (int) (22 * s), (int) (12 * s));
                TextView t = tv("", 16, pos == 0 ? RED : TEXT, true);
                t.setText(I18n.t("Route") + " " + (pos + 1) + (pos == 0 ? " · " + I18n.t("Fastest") : ""));
                row.addView(t);
                String detail = Nav.fmtEta(Main.this, rt.totalDurS, rt.totalDistM, mph);
                int dMin = (int) Math.round(rt.trafficDelayS / 60.0);
                if (dMin >= 1) detail += " (+" + dMin + " min)";
                if (!rt.incidents.isEmpty()) {
                    detail += " · " + rt.incidents.size() + " " + I18n.t(rt.incidents.size() == 1 ? "incident" : "incidents");
                }
                TextView sub = tv("", 13, MUTED, false);
                sub.setText(detail);
                sub.setPadding(0, (int) (2 * s), 0, 0);
                row.addView(sub);
                return row;
            }
        };
        final boolean[] chosen = {false};
        new TB(Main.this, dlg()).raw()
            .setTitle(I18n.t("Choose route"))
            .setAdapter(ad, new DialogInterface.OnClickListener() {
                public void onClick(DialogInterface d, int w) {
                    chosen[0] = true;
                    activateChosenRoute(routes.get(w));
                }
            })
            .setNegativeButton("Cancel", new DialogInterface.OnClickListener() {
                public void onClick(DialogInterface d, int w) {
                    if (!chosen[0]) {
                        Nav.active = prevActive;
                        Nav.altRoutes = null;
                        updateNavHud();
                        if (liveMap != null) liveMap.invalidate();
                    }
                }
            })
            .setOnCancelListener(new DialogInterface.OnCancelListener() {
                public void onCancel(DialogInterface d) {
                    if (!chosen[0]) {
                        Nav.active = prevActive;
                        Nav.altRoutes = null;
                        updateNavHud();
                        if (liveMap != null) liveMap.invalidate();
                    }
                }
            })
            .show();
    }

    private void showIncidentsDialog(Nav.Route r) {
        if (r == null || r.incidents.isEmpty()) return;
        LinearLayout lay = new LinearLayout(this);
        lay.setOrientation(LinearLayout.VERTICAL);
        lay.setPadding((int) (20 * s), (int) (8 * s), (int) (20 * s), (int) (8 * s));
        for (int i = 0; i < r.incidents.size(); i++) {
            Nav.Incident inc = r.incidents.get(i);
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.VERTICAL);
            row.setBackground(round(INNER, 10));
            row.setPadding((int) (12 * s), (int) (9 * s), (int) (12 * s), (int) (9 * s));
            TextView t = tv("", 14, TEXT, true);
            t.setSingleLine(false);
            t.setText(inc.desc != null && inc.desc.length() > 0 ? inc.desc : Nav.incidentLabel(inc.category));
            row.addView(t);
            if (inc.delayS >= 60) {
                TextView sub = tv("", 12, 0xFFF5A623, false);
                sub.setText("+" + Math.round(inc.delayS / 60.0) + " min");
                sub.setPadding(0, (int) (2 * s), 0, 0);
                row.addView(sub);
            }
            LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(-1, -2);
            rlp.bottomMargin = (int) (6 * s);
            lay.addView(row, rlp);
        }
        android.widget.ScrollView sc = new android.widget.ScrollView(this);
        sc.addView(lay);
        new TB(this, dlg()).wide()
            .setTitle("Route incidents")
            .setView(sc)
            .setPositiveButton("Close", null)
            .show();
    }

    private void stopInternalNav() {
        Nav.stop(this);
        LiveMapView.headingUp = prefs.getBoolean("map_heading", false);
        updateNavHud();
        if (liveMap != null) liveMap.invalidate();
    }

    private void openNavMenu() {
        final Nav.Route r = Nav.active;
        if (r == null) { openNavSearch(); return; }
        final boolean voice = prefs.getBoolean("nav_voice", true);
        final boolean clockEta = prefs.getBoolean("nav_eta_clock", false);
        final boolean heading = LiveMapView.headingUp;
        final Nav.Place curDest = new Nav.Place();
        curDest.name = r.destName != null && r.destName.length() > 0
                ? r.destName : String.format(java.util.Locale.US, "%.5f, %.5f", r.destLat, r.destLon);
        curDest.lat = r.destLat;
        curDest.lon = r.destLon;
        final boolean favNow = Nav.isFavorite(this, curDest);

        final java.util.List<String> labels = new java.util.ArrayList<String>();
        final java.util.List<Runnable> actions = new java.util.ArrayList<Runnable>();
        if (!r.incidents.isEmpty()) {
            labels.add(I18n.t("Route incidents") + " (" + r.incidents.size() + ")");
            actions.add(new Runnable() { public void run() { showIncidentsDialog(r); } });
        }
        labels.add(I18n.t("Change destination"));
        actions.add(new Runnable() { public void run() { openNavSearch(false); } });
        labels.add(I18n.t("Add stop along route"));
        actions.add(new Runnable() { public void run() { openNavSearch(true); } });
        labels.add(I18n.t(clockEta ? "Show remaining time" : "Show arrival time"));
        actions.add(new Runnable() {
            public void run() {
                prefs.edit().putBoolean("nav_eta_clock", !clockEta).apply();
                updateNavHud();
            }
        });
        labels.add(I18n.t(voice ? "Mute voice guidance" : "Turn on voice guidance"));
        actions.add(new Runnable() {
            public void run() {
                prefs.edit().putBoolean("nav_voice", !voice).apply();
                toast(!voice ? "Voice on" : "Voice muted");
            }
        });
        labels.add(I18n.t(heading ? "North up view" : "Direction of travel view"));
        actions.add(new Runnable() {
            public void run() {
                LiveMapView.headingUp = !heading;
                if (liveMap != null) liveMap.invalidate();
            }
        });
        labels.add(I18n.t("Recalculate route"));
        actions.add(new Runnable() {
            public void run() {
                List<Nav.Place> stops = new ArrayList<Nav.Place>();
                if (r.waypoints != null) stops.addAll(r.waypoints);
                stops.add(curDest);
                startRouteWithStops(stops, curDest, false);
            }
        });
        labels.add(I18n.t(favNow ? "Remove from favorites" : "Add to favorites"));
        actions.add(new Runnable() {
            public void run() {
                boolean added = Nav.toggleFavorite(Main.this, curDest);
                toast(added ? "Added to favorites" : "Removed from favorites");
            }
        });
        labels.add(I18n.t("Save as Home"));
        actions.add(new Runnable() {
            public void run() {
                Nav.setSavedPlace(Main.this, "nav_home", curDest);
                toast("Saved as Home");
            }
        });
        labels.add(I18n.t("Save as Work"));
        actions.add(new Runnable() {
            public void run() {
                Nav.setSavedPlace(Main.this, "nav_work", curDest);
                toast("Saved as Work");
            }
        });
        labels.add(I18n.t("Open in another app"));
        actions.add(new Runnable() { public void run() { openExternalNavApp(); } });
        labels.add(I18n.t("Stop navigation"));
        actions.add(new Runnable() { public void run() { stopInternalNav(); } });

        String title = r.destName != null && r.destName.length() > 0 ? r.destName : I18n.t("Map navigation");
        if ("cache".equals(r.source)) title = title + " (" + I18n.t("saved route") + ")";
        else if (r.offline) title = title + " (" + I18n.t("offline · approximate") + ")";
        else if ("tomtom".equals(r.source)) title = title + " (" + I18n.t("with traffic") + ")";
        new TB(this, dlg()).raw()
            .setTitle(title)
            .setItems(labels.toArray(new String[0]), new DialogInterface.OnClickListener() {
                public void onClick(DialogInterface d, int w) {
                    if (w >= 0 && w < actions.size()) actions.get(w).run();
                }
            })
            .setNegativeButton("Close", null)
            .show();
    }

    private boolean launchComponent(ComponentName cn) {
        try {
            Intent i = new Intent(Intent.ACTION_MAIN);
            i.addCategory(Intent.CATEGORY_LAUNCHER);
            i.setComponent(cn);
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED);
            startActivity(i);
            return true;
        } catch (Throwable e) { return false; }
    }

    private String autoLabel(String key, String[] pkgs, String none) {
        String c = prefs.getString(key, null);
        if ("nav_app".equals(key) && "internal".equals(c)) {
            return I18n.t("On Crux map");
        }
        if (c != null) return labelOf(c);
        String p = firstInstalled(pkgs);
        return p != null ? "Automatic · " + labelOf(p) : none;
    }

    // ───────────────────────── helpers de UI ─────────────────────────

    private TextView tv(String t, float size, int color, boolean medium) {
        TextView v = new TextView(this);
        v.setText(I18n.t(t));
        v.setTextColor(color);
        v.setTextSize(TypedValue.COMPLEX_UNIT_PX, size * s * FONT);
        v.setIncludeFontPadding(false);
        v.setSingleLine(true);
        v.setEllipsize(TextUtils.TruncateAt.END);
        v.setTypeface(Typeface.create(medium ? "sans-serif-medium" : "sans-serif", Typeface.NORMAL));
        return v;
    }

    private GradientDrawable round(int color, float r) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(color);
        d.setCornerRadius(r * s);
        return d;
    }

    private void place(ViewGroup parent, View v, float x, float y, float w, float hh) {
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams((int) (w * s), (int) (hh * s));
        lp.gravity = Gravity.TOP | Gravity.LEFT;
        lp.leftMargin = (int) (x * s);
        lp.topMargin = (int) (y * s);
        parent.addView(v, lp);
    }

    private void placeWrap(ViewGroup parent, View v, float x, float y) {
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(-2, -2);
        lp.gravity = Gravity.TOP | Gravity.LEFT;
        lp.leftMargin = (int) (x * s);
        lp.topMargin = (int) (y * s);
        parent.addView(v, lp);
    }

    private FrameLayout card(float x, float y, float w, float hh, int color) {
        FrameLayout c = new FrameLayout(this);
        c.setBackground(round(color, 20));
        place(board, c, x, y, w, hh);
        return c;
    }

    private ImageView icon(String name, float size) {
        ImageView v = new ImageView(this);
        v.setImageBitmap(asset("ic/" + name + ".png"));
        v.setScaleType(ImageView.ScaleType.FIT_CENTER);
        if (ICON != 0xFFFFFFFF) v.setColorFilter(ICON);
        return v;
    }

    private FrameLayout circleIcon(String name, float d, float ic, int color) {
        FrameLayout f = new FrameLayout(this);
        GradientDrawable g = new GradientDrawable();
        g.setShape(GradientDrawable.OVAL);
        g.setColor(color);
        f.setBackground(g);
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams((int) (ic * s), (int) (ic * s));
        lp.gravity = Gravity.CENTER;
        ImageView iv = icon(name, ic);
        if (color == RED) iv.clearColorFilter();
        f.addView(iv, lp);
        return f;
    }

    private Bitmap asset(String path) {
        Bitmap b = iconCache.get(path);
        if (b != null) return b;
        try {
            InputStream in = getAssets().open(path);
            b = BitmapFactory.decodeStream(in);
            in.close();
            iconCache.put(path, b);
        } catch (Exception e) {
            b = Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888);
        }
        return b;
    }

    private void toast(String m) {
        Toast.makeText(this, I18n.t(m), Toast.LENGTH_LONG).show();
    }

    // ───────────────────────── reloj, GPS, audio ─────────────────────────

    private void updateClock() {
        if (timeTv == null) return;
        Date now = new Date();
        String fmt = prefs.getString("clock", "auto");
        boolean h24 = "24".equals(fmt) || ("auto".equals(fmt) && android.text.format.DateFormat.is24HourFormat(this));
        timeTv.setText(I18n.sdf(h24 ? "HH:mm" : "h:mm a").format(now));
        String d = I18n.sdf(vertical ? "EEE d MMM" : I18n.datePattern()).format(now);
        String gStr = d.substring(0, 1).toUpperCase(I18n.loc) + d.substring(1);
        if (Faith.ISLAM.equals(Faith.mode(prefs)) && prefs.getBoolean("hijri_on", true)) {
            Prayer.HijriDate hd = Prayer.hijriDate(Calendar.getInstance(), prefs.getInt("hijri_adj", 0));
            dateTv.setText(gStr + "  ·  " + hd.formatShort());
        } else {
            dateTv.setText(gStr);
        }
        updatePrayerUi();
        int hr = Calendar.getInstance().get(Calendar.HOUR_OF_DAY);
        String saludo = I18n.t(hr >= 5 && hr < 12 ? "Good morning" : (hr >= 12 && hr < 19 ? "Good afternoon" : "Good evening"));
        String nombre = prefs.getString("user_name", "").trim();
        greetTv.setText(nombre.length() > 0 ? saludo + ", " + nombre : saludo);
    }

    private final LocationListener gpsListener = new LocationListener() {
        public void onLocationChanged(Location l) {
            lastFix = SystemClock.elapsedRealtime();
            lastFixAny = lastFix;
            recordTripFix(l);
            setGps(true, l.hasSpeed() ? l.getSpeed() * 3.6f : 0);
            feedMap(l);
        }
        public void onStatusChanged(String p, int st, Bundle e) { }
        public void onProviderEnabled(String p) { }
        public void onProviderDisabled(String p) { setGps(false, 0); }
    };

    /** Ubicación por red (WiFi/datos): solo para ubicar el mapa mientras llega el GPS. */
    private final LocationListener netListener = new LocationListener() {
        public void onLocationChanged(Location l) { if (lastFix == 0) feedMap(l); }
        public void onStatusChanged(String p, int st, Bundle e) { }
        public void onProviderEnabled(String p) { }
        public void onProviderDisabled(String p) { }
    };

    private void startGps() {
        if (gpsStartAt == 0) gpsStartAt = SystemClock.elapsedRealtime();
        try {
            lm.requestLocationUpdates(LocationManager.GPS_PROVIDER, 1000, 0, gpsListener);
            try { lm.requestLocationUpdates(LocationManager.NETWORK_PROVIDER, 10000, 0, netListener); } catch (Throwable ignored) { }
        } catch (Exception e) {
            setGps(false, 0);
        }
    }

    private void stopGps() {
        try { lm.removeUpdates(gpsListener); } catch (Exception ignored) { }
        try { lm.removeUpdates(netListener); } catch (Exception ignored) { }
    }

    private void setGps(boolean ok, float kmh) {
        if (!ok) lastFix = 0;
        float v = speedFix(useMph() ? kmh * 0.621371f : kmh);
        String spdStr = ok ? String.valueOf(Math.round(kmh < 2 ? 0 : v)) : "--";
        if (speedTv != null) speedTv.setText(spdStr);
        if (afnonSpeedTv != null) afnonSpeedTv.setText(spdStr + " " + (useMph() ? "mph" : "km/h"));
        if (carGauge != null) carGauge.setSpeed(kmh < 2 ? 0 : v, ok);
        if (mapGauge != null) mapGauge.setSpeed(kmh < 2 ? 0 : v, ok);
        if (topSpeedTv != null) topSpeedTv.setText(spdStr + " " + (useMph() ? "mph" : "km/h"));
        int gs = ok ? 0 : gpsState();
        if (gpsTv != null) gpsTv.setText(ok ? "GPS" : I18n.t(gs == 1 ? "No permission" : gs == 2 ? "GPS off" : "Searching GPS"));
        if (gpsDot != null) gpsDot.setBackground(round(ok ? 0xFF3DDC84 : MUTED, 4));
        updateMapTag();
    }

    private View.OnClickListener mediaClick(final int code) {
        return new View.OnClickListener() {
            public void onClick(View v) {
                if (FaithRadio.isActive()) {
                    if (code == KeyEvent.KEYCODE_MEDIA_NEXT) FaithRadio.next(Main.this);
                    else if (code == KeyEvent.KEYCODE_MEDIA_PREVIOUS) FaithRadio.prev(Main.this);
                    else FaithRadio.toggle(Main.this);
                    return;
                }
                int which = code == KeyEvent.KEYCODE_MEDIA_NEXT ? 1 : code == KeyEvent.KEYCODE_MEDIA_PREVIOUS ? -1 : 0;
                boolean done = false;

                if (mediaWatcher != null && "ms".equals(curOrigin)) {
                    try { done = mediaWatcher.command(which); } catch (Throwable ignored) { }
                }
                if (!done && which == 0) done = startMusicApp();
                if (!done && !sendBtCommand(code)) sendMediaKey(code);
                h.postDelayed(new Runnable() { public void run() { updatePlayIcon(); } }, 600);
            }
        };
    }

    /**
     * ▶ sin nada sonando ni ninguna app de música activa (Android 5+, issue #2): le pide reproducir a la app de música
     * preferida con su receptor de teclas multimedia y, si en 2,5 s no suena nada, la abre. En Android 4 no se usa:
     * ahí ▶ es lo que pasa el sonido de la radio al Bluetooth.
     */
    private boolean startMusicApp() {
        if (SDK < 21 || "Bluetooth".equals(curSource) || "Android Auto".equals(curSource)) return false;
        if (mediaWatcher != null && mediaWatcher.hasSession()) return false;
        final AudioManager am = (AudioManager) getSystemService(AUDIO_SERVICE);
        if (am.isMusicActive()) return false;
        String saved = prefs.getString("music_app", null);
        ComponentName cn = saved != null ? ComponentName.unflattenFromString(saved) : null;
        final String pkg = cn != null ? cn.getPackageName() : firstInstalled(MUSIC_PKGS);
        if (pkg == null) return false;
        long t = SystemClock.uptimeMillis();
        for (int a : new int[]{KeyEvent.ACTION_DOWN, KeyEvent.ACTION_UP}) {
            Intent i = new Intent(Intent.ACTION_MEDIA_BUTTON);
            i.setPackage(pkg);
            i.putExtra(Intent.EXTRA_KEY_EVENT, new KeyEvent(t, t, a, KeyEvent.KEYCODE_MEDIA_PLAY, 0));
            try { sendBroadcast(i); } catch (Throwable ignored) { }
        }
        h.postDelayed(new Runnable() { public void run() {
            if (am.isMusicActive()) return;
            if (!launchSaved("music_app")) launchPkg(pkg);
        }}, 2500);
        return true;
    }

    /** Si suena Bluetooth, controla directamente la app Bluetooth de fábrica (com.clw.btmusic). */
    private boolean sendBtCommand(int code) {
        if (!"Bluetooth".equals(curSource)) return false;
        if (bt != null && bt.command(code == KeyEvent.KEYCODE_MEDIA_NEXT ? 1 : code == KeyEvent.KEYCODE_MEDIA_PREVIOUS ? -1 : 0)) {
            h.postDelayed(new Runnable() { public void run() { if (bt != null) bt.refresh(); } }, 700);
            return true;
        }
        String a = code == KeyEvent.KEYCODE_MEDIA_NEXT ? "com.clw.btmusic.next"
                : code == KeyEvent.KEYCODE_MEDIA_PREVIOUS ? "com.clw.btmusic.previous" : "com.clw.btmusic.togglepause";
        try {
            Intent i = new Intent(a);
            i.setClassName("com.clw.btmusic", "com.clw.btmusic.BTPlaybackService");
            return startService(i) != null;
        } catch (Throwable e) {
            return false;
        }
    }

    private void sendMediaKey(int code) {
        long t = SystemClock.uptimeMillis();
        KeyEvent down = new KeyEvent(t, t, KeyEvent.ACTION_DOWN, code, 0);
        KeyEvent up = new KeyEvent(t, t, KeyEvent.ACTION_UP, code, 0);
        AudioManager am = (AudioManager) getSystemService(AUDIO_SERVICE);
        try {
            java.lang.reflect.Method m = AudioManager.class.getMethod("dispatchMediaKeyEvent", KeyEvent.class);
            m.invoke(am, down);
            m.invoke(am, up);
            return;
        } catch (Throwable ignored) { }
        Intent i1 = new Intent(Intent.ACTION_MEDIA_BUTTON);
        i1.putExtra(Intent.EXTRA_KEY_EVENT, down);
        sendOrderedBroadcast(i1, null);
        Intent i2 = new Intent(Intent.ACTION_MEDIA_BUTTON);
        i2.putExtra(Intent.EXTRA_KEY_EVENT, up);
        sendOrderedBroadcast(i2, null);
    }

    private void updatePlayIcon() {
        if (playIc == null) return;
        if (FaithRadio.isActive()) {
            boolean qOn = FaithRadio.isPlaying() || FaithRadio.isBuffering();
            playIc.setImageBitmap(asset(qOn ? "ic/pause.png" : "ic/play_arrow.png"));
            return;
        }
        AudioManager am = (AudioManager) getSystemService(AUDIO_SERVICE);
        boolean on = playingState != null ? playingState : am.isMusicActive();
        playIc.setImageBitmap(asset(on ? "ic/pause.png" : "ic/play_arrow.png"));
    }

    // ───────────────────────── pista en reproducción ─────────────────────────

    private void showTrack(NowPlaying.Track t) {
        long now = SystemClock.elapsedRealtime();
        boolean hasContent = t.title != null || t.artist != null;
        // Un aviso sin pista de otra fuente (p. ej. el sistema cuando entra la cámara de reversa)
        // no debe borrar ni pausar lo que muestra la fuente actual.
        if (curOrigin != null && !curOrigin.equals(t.origin) && !hasContent) return;
        // Con Android Auto conectado el celular manda la misma canción también por Bluetooth (AVRCP), a cada segundo
        // y a veces sin título (solo tiempo o estado). Mientras Android Auto sea la fuente, Bluetooth solo aporta
        // tiempo y estado: nunca cambia la etiqueta ni borra la pista. Antes esos avisos sin título ponían
        // «Bluetooth» y la notificación de Open Headunit volvía a poner «Android Auto»: la etiqueta titilaba.
        boolean aaOwns = "rcc".equals(curOrigin) || ("Android Auto".equals(curSource) && aaRunning());
        if (aaOwns && "bt".equals(t.origin)) {
            if (t.clear) return;
            if (t.polled && Boolean.FALSE.equals(t.playing)) t.playing = null; // estado local del servicio, no el real
            if (t.title == null || sameTitle(t.title, curTitle)) {
                t.title = null;
                t.source = null;
                t.artist = null;
                hasContent = false;
            } else if ("Android Auto".equals(curSource)) {
                // Canción nueva: la notificación de Open Headunit suele llegar un instante después.
                // Se mantiene «Android Auto» unos segundos; si no llega, pasa a Bluetooth.
                t.source = null;
                aaWaitTitle = t.title;
                h.removeCallbacks(aaWait);
                h.postDelayed(aaWait, 5000);
            }
        }
        if (hasContent && !t.clear) curOrigin = t.origin;
        if (t.clear) {
            curOrigin = null;
            curTitle = curArtist = curSource = null;
            curArt = null;
            durMs = -1;
            posKnown = false;
            playingState = false;
            renderTrack();
            return;
        }
        boolean newTrack = t.title != null && !t.title.equals(curTitle);
        if (newTrack) {
            posBaseMs = 0;
            posBaseAt = now;
            posKnown = true;
            durMs = -1;
            if (!t.artSet) curArt = null;
            // ¿La notificación de Open Headunit ya trae la carátula de esta canción?
            if (!t.artSet && NotifArt.lastArt != null && textsMatch(NotifArt.lastTexts, t.title)) {
                curArt = NotifArt.lastArt;
                t.source = "Android Auto";
                aaWaitTitle = null;
                h.removeCallbacks(aaWait);
            }
        }
        if (t.title != null) curTitle = t.title;
        if (t.artist != null) curArtist = t.artist;
        if (t.source != null) curSource = t.source;
        if (t.durationMs > 0) durMs = t.durationMs;
        if (t.artSet) curArt = t.art;
        long pos = currentPos();
        if (t.positionMs >= 0) { pos = t.positionMs; posKnown = true; }
        if (t.playing != null) {
            playingState = t.playing;
        }
        posBaseMs = pos;
        posBaseAt = now;
        renderTrack();
    }

    /** Misma canción aunque una fuente la mande recortada o con otras mayúsculas. */
    private static boolean sameTitle(String a, String b) {
        if (a == null || b == null) return false;
        String x = a.trim().toLowerCase(ES), y = b.trim().toLowerCase(ES);
        if (x.equals(y)) return true;
        return Math.min(x.length(), y.length()) > 8 && (x.startsWith(y) || y.startsWith(x));
    }

    /**
     * Android Auto sigue conectado: Open Headunit corriendo y, además, el celular conectado por USB en modo
     * Android Auto (o, si nunca se vio por USB, p. ej. inalámbrico, una notificación de Open Headunit reciente).
     * Open Headunit sigue corriendo después de quitar el cable, así que el proceso solo no basta.
     * Se revisa cada 3 s como máximo.
     */
    private boolean aaRunning() {
        long now = SystemClock.elapsedRealtime();
        if (now - aaCheckedAt > 3000) {
            aaCheckedAt = now;
            boolean alive = processRunning(PKG_HUR);
            if (alive) {
                int usb = aaUsbState();
                if (usb == 1) aaUsbSeen = true;
                else if (usb == 0) alive = !aaUsbSeen && NotifArt.lastAt > 0 && now - NotifArt.lastAt < 15000;
            }
            aaRunningCached = alive;
        }
        return aaRunningCached;
    }

    /** 1 = hay un celular por USB en modo Android Auto (accesorio de Google), 0 = no hay, -1 = no se puede saber. */
    private int aaUsbState() {
        try {
            android.hardware.usb.UsbManager um = (android.hardware.usb.UsbManager) getSystemService(USB_SERVICE);
            if (um == null) return -1;
            java.util.HashMap<String, android.hardware.usb.UsbDevice> list = um.getDeviceList();
            if (list == null) return -1;
            for (android.hardware.usb.UsbDevice d : list.values())
                if (d.getVendorId() == 0x18D1 && d.getProductId() >= 0x2D00 && d.getProductId() <= 0x2D05) return 1;
            return 0;
        } catch (Throwable e) {
            return -1;
        }
    }
    private boolean aaUsbSeen;

    /**
     * Si Android Auto tenía la canción y se desconectó (se quitó el cable), la fuente pasa a Bluetooth y, si está
     * activado, abre un instante la app de música Bluetooth para que el sonido vuelva al Bluetooth.
     */
    private void checkAaGone(boolean now) {
        if (!"Android Auto".equals(curSource) || "rcc".equals(curOrigin)) return;
        if (now) aaCheckedAt = 0;
        if (aaRunning()) return;
        BtBridge.log("Android Auto disconnected");
        aaWaitTitle = null;
        h.removeCallbacks(aaWait);
        curSource = "Bluetooth";
        curArt = null;
        renderTrack();
        if (bt != null && bt.isConnected()) bt.refresh();
        if (prefs.getBoolean("aa_off_bt", true) && (clwBt || btMusicApp() != null)) {
            btRouted = false;
            openBtAudioApp(false);
        }
    }

    private final BroadcastReceiver usbOffReceiver = new BroadcastReceiver() {
        public void onReceive(Context c, Intent i) {
            h.postDelayed(new Runnable() { public void run() { checkAaGone(true); } }, 1500);
        }
    };
    private long aaCheckedAt;
    private boolean aaRunningCached;
    private String aaWaitTitle;

    /** Si la canción nueva no llegó por la notificación de Android Auto, la fuente pasa a Bluetooth. */
    private final Runnable aaWait = new Runnable() {
        public void run() {
            String w = aaWaitTitle;
            aaWaitTitle = null;
            if (w == null || !"Android Auto".equals(curSource) || !sameTitle(w, curTitle)) return;
            curSource = "Bluetooth";
            curArt = null;
            renderTrack();
        }
    };

    private static boolean textsMatch(java.util.List<String> texts, String title) {
        if (texts == null || title == null) return false;
        String tt = title.trim().toLowerCase(ES);
        for (String s : texts) {
            if (s == null) continue;
            String x = s.trim().toLowerCase(ES);
            if (x.equals(tt) || (tt.length() > 3 && x.contains(tt))) return true;
        }
        return false;
    }

    /** Carátula de Android Auto leída de la notificación de Open Headunit. */
    private void applyAaNotif(Bitmap art, java.util.List<String> texts) {
        if (art == null || curTitle == null) return;
        if (!textsMatch(texts, curTitle)) return;
        if (aaWaitTitle != null && sameTitle(aaWaitTitle, curTitle)) { aaWaitTitle = null; h.removeCallbacks(aaWait); }
        curArt = art;
        curSource = "Android Auto";
        renderTrack();
    }

    private void showPlayerDiag() {
        String msg = "Source: " + (curOrigin != null ? curOrigin : "—") + " / " + (curSource != null ? curSource : "—")
                + "\nTrack: " + curTitle + " — " + curArtist
                + "\nAlbum art: " + (curArt != null ? curArt.getWidth() + "x" + curArt.getHeight() : "no")
                + "\n\nNotification reader (accessibility): " + (NotifArt.running ? "ACTIVE" : "off")
                + "\nLast Open Headunit notification: " + (NotifArt.lastAt == 0 ? "none"
                    : ((SystemClock.elapsedRealtime() - NotifArt.lastAt) / 1000) + " s, album art "
                    + (NotifArt.lastArt != null ? "yes" : "no") + ", texts " + NotifArt.lastTexts)
                + "\nOpen Headunit running: " + (processRunning(PKG_HUR) ? "yes" : "no")
                + " · phone on USB in Android Auto mode: " + (aaUsbState() == 1 ? "yes" : aaUsbState() == 0 ? "no" : "unknown")
                + "\nAndroid Auto connected (for Crux): " + (aaRunning() ? "yes" : "no")
                + "\nBluetooth app connected: " + (bt != null && bt.isConnected() ? "yes" : "no")
                + "\nAutomatic Bluetooth audio: " + (clwBt ? (btAutoOn() ? "on" : "off") : "not applicable (other brand)")
                + (clwBt ? "" : "\nBluetooth music app: " + (btMusicApp() != null ? btMusicApp().getPackageName() : "not found")
                    + " · open on connect: " + (prefs.getBoolean("bt_open_connect", false) ? "yes" : "no"))
                + "\nSound on Bluetooth (estimated): " + (btRouted ? "yes" : "no") + " · app in front: " + topPackage()
                + "\nActivations: " + BtBridge.activations
                + "\n\nBluetooth events:\n" + BtBridge.logText();
        new TB(this, dlg()).diag()
            .setTitle("Player diagnostics")
            .setMessage(msg)
            .setPositiveButton("OK", null)
            .setNeutralButton("Accessibility", new DialogInterface.OnClickListener() {
                public void onClick(DialogInterface d, int w) { openAccessibility(); }
            })
            .show();
    }

    private void openAccessibility() {
        try {
            startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            toast("Turn on “Android Auto album art” (Crux)");
        } catch (Throwable e) {
            toast("Couldn't open Accessibility");
        }
    }

    private long currentPos() {
        long p = posBaseMs;
        if (playingState != null && playingState) p += SystemClock.elapsedRealtime() - posBaseAt;
        if (durMs > 0 && p > durMs) p = durMs;
        return p;
    }

    private static String fmt(long ms) {
        long sec = Math.max(0, ms / 1000);
        return (sec / 60) + ":" + (sec % 60 < 10 ? "0" : "") + (sec % 60);
    }

    private void renderTrack() {
        if (trackTv == null) return;
        if (FaithRadio.isActive()) {
            FaithRadio.Station st = FaithRadio.currentStation(this);
            trackTv.setText(st != null ? st.name : "");
            artistTv.setText(FaithRadio.isBuffering() ? I18n.t("Connecting…")
                    : FaithRadio.lastError() != null ? FaithRadio.lastError()
                    : (st != null ? st.subtitle : ""));
            sourceTv.setText(I18n.t(FaithRadio.radioTitle(FaithRadio.activeMode())).toUpperCase(I18n.loc));
            timePosTv.setText(FaithRadio.isPlaying() ? I18n.t("LIVE") : FaithRadio.isBuffering() ? "…" : I18n.t("Paused"));
            playerArt.setArt(null);
            playerArt.setProgress(-1);
            if (playIc != null) playIc.setImageBitmap(asset(FaithRadio.isPlaying() || FaithRadio.isBuffering() ? "ic/pause.png" : "ic/play_arrow.png"));
            return;
        }
        if (curTitle == null && curArtist == null) {
            trackTv.setText(I18n.t("Nothing playing"));
            artistTv.setText(I18n.t("Radio, Bluetooth or USB"));
            sourceTv.setText("");
            timePosTv.setText("");
            playerArt.setArt(null);
            playerArt.setProgress(-1);
        } else {
            boolean aaOff = curSource != null && curSource.toLowerCase(ES).contains("headunit")
                    && ("Conectado".equalsIgnoreCase(curArtist) || "Connected".equalsIgnoreCase(curArtist));
            trackTv.setText(curTitle != null ? curTitle : (curSource != null ? I18n.t(curSource) : ""));
            artistTv.setText(aaOff ? I18n.t("Turn on “AA current track” in Open Headunit") : (curArtist != null ? curArtist : ""));
            sourceTv.setText(curSource != null ? I18n.t(curSource).toUpperCase(I18n.loc) : "");
            playerArt.setArt(curArt);
            updateProgress();
        }
        if (playIc != null) {
            boolean on = playingState != null ? playingState
                    : ((AudioManager) getSystemService(AUDIO_SERVICE)).isMusicActive();
            playIc.setImageBitmap(asset(on ? "ic/pause.png" : "ic/play_arrow.png"));
        }
    }

    private void updateProgress() {
        if (playerArt == null || (curTitle == null && curArtist == null)) return;
        if (durMs > 0 && posKnown) {
            long p = currentPos();
            playerArt.setProgress(p / (float) durMs);
            timePosTv.setText(fmt(p) + "  /  " + fmt(durMs));
        } else if (durMs > 0) {
            playerArt.setProgress(-1);
            timePosTv.setText(fmt(durMs));
        } else {
            playerArt.setProgress(-1);
            timePosTv.setText("");
        }
    }

    private final Runnable progressTick = new Runnable() {
        public void run() {
            updateProgress();
            h.postDelayed(this, 1000);
        }
    };

    // ───────────────────────── configuración ─────────────────────────

    private void openSettings() { showSettings(C_VEHICLE); }

    private void usbHelp() {
        new TB(this, dlg())
            .setTitle("“No installed apps work with this USB accessory”")
            .setMessage("This prompt is caused by a factory mirror app (EasyConnection/CarbitLink) claiming the USB connection before the app you chose.\n\n1. Unplug your phone.\n2. Settings → Apps → EasyConnection → Clear data.\n3. Restart the vehicle.\n4. In Open Headunit → USB, if your phone appears as \"Ignored\", tap it to allow it.")
            .setPositiveButton("Open EasyConnection", new DialogInterface.OnClickListener() {
                public void onClick(DialogInterface d, int w) {
                    for (String p : USB_HOGS) if (installed(p)) {
                        try { startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + p)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); } catch (Throwable ignored) { }
                        return;
                    }
                    toast("No mirroring apps installed");
                }
            })
            .setNegativeButton("Close", null).show();
    }

    private void runDiag() {
        toast("Exporting… this can take a minute");
        new Thread(new Runnable() {
            public void run() {
                final String r = Diag.export(Main.this);
                runOnUiThread(new Runnable() {
                    public void run() {
                        new TB(Main.this, dlg())
                            .setTitle("Diagnostics ready")
                            .setMessage("Saved to:\n" + r + "\n\nCopy the CruxDiag folder to a USB drive and attach it to an issue in the Crux repository on GitHub.")
                            .setPositiveButton("OK", null).show();
                    }
                });
            }
        }).start();
    }

    private String clockLabel() {
        String c = prefs.getString("clock", "auto");
        return "12".equals(c) ? "12 hours" : "24".equals(c) ? "24 hours" : "Automatic";
    }

    private void chooseClock() {
        final String[] opts = {"Automatic", "12 hours (a.m./p.m.)", "24 hours"};
        final String[] vals = {"auto", "12", "24"};
        new TB(this, dlg())
            .setTitle("Time format")
            .setItems(opts, new DialogInterface.OnClickListener() {
                public void onClick(DialogInterface d, int w) {
                    prefs.edit().putString("clock", vals[w]).apply();
                    updateClock();
                }
            }).show();
    }

    interface TextCb { void on(String v); }

    /** Texto libre en una ventana (nombre de un mantenimiento, etc.). */
    private void askText(String title, String def, final TextCb cb) {
        final android.widget.EditText et = field();
        et.setSingleLine(true);
        et.setText(def);
        et.setSelection(et.getText().length());
        FrameLayout wrap = new FrameLayout(this);
        int pad = (int) (20 * s);
        wrap.setPadding(pad, pad / 2, pad, 0);
        wrap.addView(et);
        new TB(this, dlg())
            .setTitle(title)
            .setView(wrap)
            .setPositiveButton("Save", new DialogInterface.OnClickListener() {
                public void onClick(DialogInterface d, int w) { cb.on(et.getText().toString()); }
            })
            .setNegativeButton("Cancel", null)
            .show();
    }

    private void editText(final String key, String title, String def) {
        final android.widget.EditText et = field();
        et.setSingleLine(true);
        et.setText(prefs.getString(key, def));
        et.setSelection(et.getText().length());
        FrameLayout wrap = new FrameLayout(this);
        int pad = (int) (20 * s);
        wrap.setPadding(pad, pad / 2, pad, 0);
        wrap.addView(et);
        new TB(this, dlg())
            .setTitle(title)
            .setView(wrap)
            .setPositiveButton("Save", new DialogInterface.OnClickListener() {
                public void onClick(DialogInterface d, int w) {
                    prefs.edit().putString(key, et.getText().toString().trim()).apply();
                    if ("city_manual".equals(key)) refreshWeatherNow();
                    if ("map_url".equals(key)) toast("Applies when Crux restarts");
                    if ("tomtom_key".equals(key) || "traffic_url".equals(key)) {
                        if ("tomtom_key".equals(key) && et.getText().toString().trim().length() > 0) {
                            prefs.edit().putBoolean("map_traffic", true).apply();
                            toast("Live traffic enabled");
                        }
                        LiveMapView.clearTrafficCache();
                        if (liveMap != null) liveMap.invalidate();
                    }
                    if ("extra_actions".equals(key)) {
                        try { nowPlaying.stop(); nowPlaying.start(); } catch (Throwable ignored) { }
                    }
                    builtW = 0;
                    build(root.getWidth(), root.getHeight());
                }
            })
            .setNegativeButton("Cancel", null)
            .show();
    }

    // ───────────────────────── universal: asistente, color, foto, CarPlay ─────────────────────────

    static final String[] ACCENT_NAMES = {"Crux", "Red", "Orange", "Yellow", "Afnon Gold", "Emerald", "Green", "Teal", "Blue", "Purple", "Pink", "Silver"};
    static final int[] ACCENT_COLORS = {0xFFFE3211, 0xFFE3262F, 0xFFFF7A1A, 0xFFF5B800, 0xFFD4AF37, 0xFF10B981, 0xFF2DBE6C, 0xFF14B8B0, 0xFF2F7CF6, 0xFF8E5CF7, 0xFFE8457C, 0xFF9AA3AF};
    static final String[] CARPLAY_PKGS = {"com.zjinnova.zlink", "com.zjinnova.zlink5", "com.autokit", "cn.manstep.phonemirrorBox",
            "cn.manstep.phonemirrorBox.nomap", "com.suding.speedplay", "com.tlink.carplay", "com.syu.carlink", "com.carlinkit.autokit"};

    private void rebuild() {
        builtW = 0;
        if (root.getWidth() > 0) build(root.getWidth(), root.getHeight());
    }

    private void applyAccent() {
        RED = prefs.getInt("accent", 0xFFFE3211);
        int r = (RED >> 16) & 255, g = (RED >> 8) & 255, b = RED & 255;
        int br = (BG >> 16) & 255, bgc = (BG >> 8) & 255, bb = BG & 255, pct = LIGHT ? 16 : 18;
        RED_DARK = 0xFF000000 | ((r * pct / 100 + br * (100 - pct) / 100) << 16) | ((g * pct / 100 + bgc * (100 - pct) / 100) << 8) | (b * pct / 100 + bb * (100 - pct) / 100);
    }

    /** Usuario que actualiza desde una versión anterior: conserva su carro. Usuario nuevo: asistente. */
    private void migrateOrSetup() {
        if (prefs.getBoolean("setup_done", false)) return;
        boolean upgrade = false;
        try {
            android.content.pm.PackageInfo pi = getPackageManager().getPackageInfo(getPackageName(), 0);
            upgrade = pi.lastUpdateTime - pi.firstInstallTime > 60000;
        } catch (Throwable ignored) { }
        if (upgrade) {
            prefs.edit().putBoolean("setup_done", true).apply();
        } else {
            h.postDelayed(new Runnable() { public void run() { wizard(); } }, 600);
        }
    }

    /** Cambia el idioma («auto», «es», «en», «pt», «it», «de», «ms», «ar») y reconstruye la pantalla. */
    private void setLanguage(String code) {
        prefs.edit().putString("lang", code).apply();
        I18n.set(this, "auto".equals(code) ? I18n.system() : code);
        rebuild();
    }

    /** Primer paso del asistente: idioma (preseleccionado el del sistema). */
    private void wizard() {
        int sel = Math.max(0, java.util.Arrays.asList(I18n.CODES).indexOf(I18n.lang));
        wizardDlg = new TB(this, dlg()).raw()
            .setTitle("Language · Idioma · العربية · اردو · Bahasa · हिन्दी · Русский · 中文 · Langue · Sprache")
            .setSingleChoiceItems(I18n.NAMES, sel, new DialogInterface.OnClickListener() {
                public void onClick(DialogInterface d, int w) {
                    d.dismiss();
                    setLanguage(I18n.CODES[w]);
                    wizardWelcome();
                }
            })
            .setCancelable(false)
            .show();
    }
    private android.app.Dialog wizardDlg;

    private void wizardWelcome() {
        new TB(this, dlg())
            .setTitle("Welcome to Crux")
            .setMessage("Let's set up the launcher your way: your name, your vehicle, the color and the photo. It takes less than a minute and you can change it later with the gear ⚙.")
            .setPositiveButton("Start", new DialogInterface.OnClickListener() {
                public void onClick(DialogInterface d, int w) {
                    ask("user_name", "What's your name?", "", new Runnable() { public void run() {
                    ask("car_name", "Vehicle name (e.g. Mazda 2, Spark GT)", "My vehicle", new Runnable() { public void run() {
                    ask("car_tag", "Short tag (trim or plate). Leave it empty if you don't want one", "", new Runnable() { public void run() {
                    chooseAccent(new Runnable() { public void run() {
                    chooseFontSize(new Runnable() { public void run() {
                        prefs.edit().putBoolean("setup_done", true).apply();
                        rebuild();
                        reviewShortcuts(new Runnable() { public void run() {
                            if (!askDefaultHome(new Runnable() { public void run() { pickPhoto(); } })) pickPhoto();
                        } });
                    }});
                    }});
                    }});
                    }});
                    }});
                }
            })
            .setNegativeButton("Later", new DialogInterface.OnClickListener() {
                public void onClick(DialogInterface d, int w) { prefs.edit().putBoolean("setup_done", true).apply(); }
            })
            .show();
    }

    // ── asistente: revisar qué app abre cada botón ──

    static final String[][] REVIEW = {{"radio", "Radio"}, {"bt", "Bluetooth"}, {"btaudio", "Bluetooth music"}, {"cam", "Camera"}, {"files", "Files"}, {"aa", "Android Auto"}};

    /** Qué app abre cada botón en esta pantalla: la elegida o la que StradaOS detectó. */
    private String shortcutLabel(String key) {
        String c = prefs.getString(key, null);
        if (c != null) return labelOf(c);
        if ("btaudio".equals(key)) { ComponentName cn = btMusicApp(); return cn != null ? "Automatic · " + labelOf(cn.flattenToString()) : "Not found"; }
        if ("aa".equals(key)) {
            String p = prefs.getString("conn_app", null);
            if (p != null) return labelOf(p);
            List<String> cand = connCandidates();
            return cand.isEmpty() ? "Not found" : "Automatic · " + labelOf(cand.get(0));
        }
        for (String[] sl : SLOTS) if (sl[0].equals(key)) {
            ResolveInfo r = find(sl[2], sl[3]);
            return r != null ? "Automatic · " + r.loadLabel(getPackageManager()) : "Not found";
        }
        return "Automatic";
    }

    /** Lista de botones con su app; tocar uno deja elegir otra. Funciona igual en cualquier versión de Android. */
    private void reviewShortcuts(final Runnable next) {
        final String[] items = new String[REVIEW.length];
        for (int i = 0; i < REVIEW.length; i++) items[i] = REVIEW[i][1] + "\n    → " + shortcutLabel(REVIEW[i][0]);
        new TB(this, dlg())
            .setTitle("Which app does each button open?")
            .setItems(items, new DialogInterface.OnClickListener() {
                public void onClick(DialogInterface d, final int w) {
                    pickFor(REVIEW[w][0], REVIEW[w][1], new Runnable() { public void run() { reviewShortcuts(next); } });
                }
            })
            .setCancelable(false)
            .setPositiveButton("Looks good", new DialogInterface.OnClickListener() {
                public void onClick(DialogInterface d, int w) { refreshStates(); if (next != null) next.run(); }
            })
            .show();
    }

    private void ask(final String key, String title, String def, final Runnable next) {
        final android.widget.EditText et = field();
        et.setSingleLine(true);
        et.setText(prefs.getString(key, def));
        et.setSelection(et.getText().length());
        FrameLayout wrap = new FrameLayout(this);
        int pad = (int) (20 * s);
        wrap.setPadding(pad, pad / 2, pad, 0);
        wrap.addView(et);
        new TB(this, dlg())
            .setTitle(title)
            .setView(wrap)
            .setCancelable(false)
            .setPositiveButton("Next", new DialogInterface.OnClickListener() {
                public void onClick(DialogInterface d, int w) {
                    prefs.edit().putString(key, et.getText().toString().trim()).apply();
                    if (next != null) next.run();
                }
            })
            .show();
    }

    /** Asistente (2.19): tamaño de la letra. */
    private void chooseFontSize(final Runnable next) {
        String[] o = {I18n.t("Small"), I18n.t("Normal"), I18n.t("Large"), I18n.t("Extra large")};
        new TB(this, dlg()).raw()
            .setTitle(I18n.t("Text size"))
            .setSingleChoiceItems(o, prefs.getInt("font_size", 1), new DialogInterface.OnClickListener() { public void onClick(DialogInterface d, int w) {
                d.dismiss();
                prefs.edit().putInt("font_size", w).apply();
                rebuild();
                next.run();
            }})
            .setCancelable(false)
            .show();
    }

    private void chooseAccent(final Runnable next) {
        new TB(this, dlg())
            .setTitle("Accent color")
            .setAdapter(new BaseAdapter() {
                public int getCount() { return ACCENT_NAMES.length; }
                public Object getItem(int p) { return ACCENT_NAMES[p]; }
                public long getItemId(int p) { return p; }
                public View getView(int p, View cv, ViewGroup parent) {
                    LinearLayout row = new LinearLayout(Main.this);
                    row.setGravity(Gravity.CENTER_VERTICAL);
                    int pad = (int) (14 * s);
                    row.setPadding(pad * 2, pad, pad, pad);
                    View dot = new View(Main.this);
                    GradientDrawable g = new GradientDrawable();
                    g.setShape(GradientDrawable.OVAL);
                    g.setColor(ACCENT_COLORS[p]);
                    dot.setBackground(g);
                    row.addView(dot, new LinearLayout.LayoutParams((int) (28 * s), (int) (28 * s)));
                    TextView t = tv(ACCENT_NAMES[p], 17, TEXT, false);
                    t.setPadding(pad, 0, 0, 0);
                    row.addView(t);
                    return row;
                }
            }, new DialogInterface.OnClickListener() {
                public void onClick(DialogInterface d, int w) {
                    prefs.edit().putInt("accent", ACCENT_COLORS[w]).apply();
                    applyAccent();
                    if (next != null) next.run(); else rebuild();
                }
            })
            .setCancelable(next == null)
            .show();
    }

    // ── foto del vehículo ──

    private static final int REQ_PHOTO = 41;

    private void photoMenu() {
        final boolean has = CarPhoto.load(this) != null;
        String[] opts = has ? new String[]{"Choose another photo", "Remove the photo"} : new String[]{"Choose photo"};
        new TB(this, dlg())
            .setTitle("Vehicle photo")
            .setItems(opts, new DialogInterface.OnClickListener() {
                public void onClick(DialogInterface d, int w) {
                    if (w == 0) pickPhoto();
                    else { CarPhoto.delete(Main.this); rebuild(); }
                }
            }).show();
    }

    private void pickPhoto() {
        new TB(this, dlg())
            .setTitle("Where should we get the photo from?")
            .setMessage("Tip: use a side or front photo of the car on a plain background (white, gray or sky). The background is removed automatically.")
            .setPositiveButton("Storage / USB", new DialogInterface.OnClickListener() {
                public void onClick(DialogInterface d, int w) { browseImages(); }
            })
            .setNeutralButton("Gallery", new DialogInterface.OnClickListener() {
                public void onClick(DialogInterface d, int w) {
                    try {
                        Intent i = new Intent(Intent.ACTION_GET_CONTENT);
                        i.setType("image/*");
                        startActivityForResult(Intent.createChooser(i, "Choose the photo"), REQ_PHOTO);
                    } catch (Throwable e) { browseImages(); }
                }
            })
            .setNegativeButton("Cancel", null)
            .show();
    }

    @Override
    protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (req == REQ_HOME) { homeResult(); return; }
        if (req == REQ_BACKUP_CREATE || req == REQ_BACKUP_OPEN) {
            if (res == RESULT_OK && data != null && data.getData() != null) backupDocument(data.getData(), req == REQ_BACKUP_CREATE);
            return;
        }
        if (req != REQ_PHOTO || res != RESULT_OK || data == null || data.getData() == null) return;
        final Uri uri = data.getData();
        processPhoto(new CarPhoto.Opener() {
            public InputStream open() throws Exception { return getContentResolver().openInputStream(uri); }
        });
    }

    private void browseImages() {
        final ProgressDialogLite pd = new ProgressDialogLite("Looking for photos…");
        new Thread(new Runnable() {
            public void run() {
                final List<File> found = new ArrayList<File>();
                File ext = android.os.Environment.getExternalStorageDirectory();
                String[] roots = {ext.getAbsolutePath(), "/mnt", "/storage", "/udisk", "/mnt/usb_storage"};
                for (String r : roots) scanImages(new File(r), 4, found);
                Collections.sort(found, new Comparator<File>() {
                    public int compare(File a, File b) { long x = b.lastModified() - a.lastModified(); return x > 0 ? 1 : x < 0 ? -1 : 0; }
                });
                runOnUiThread(new Runnable() {
                    public void run() {
                        pd.dismiss();
                        if (found.isEmpty()) {
                            toast("No photos found (.jpg/.png). Copy them to the USB drive or to Download.");
                            return;
                        }
                        final int n = Math.min(found.size(), 80);
                        String[] names = new String[n];
                        for (int i = 0; i < n; i++) names[i] = found.get(i).getName() + "  ·  " + found.get(i).getParentFile().getName();
                        new TB(Main.this, dlg())
                            .setTitle("Choose the photo")
                            .setItems(names, new DialogInterface.OnClickListener() {
                                public void onClick(DialogInterface d, int w) {
                                    final File f = found.get(w);
                                    processPhoto(new CarPhoto.Opener() {
                                        public InputStream open() throws Exception { return new java.io.FileInputStream(f); }
                                    });
                                }
                            }).setNegativeButton("Cancel", null).show();
                    }
                });
            }
        }).start();
    }

    private final java.util.HashSet<String> scanned = new java.util.HashSet<String>();

    private void scanImages(File dir, int depth, List<File> out) {
        if (depth < 0 || dir == null || out.size() > 400) return;
        try {
            String canon = dir.getCanonicalPath();
            if (!scanned.add(canon) && depth < 4) return;
        } catch (Throwable ignored) { }
        File[] fs = dir.listFiles();
        if (fs == null) return;
        for (File f : fs) {
            String n = f.getName().toLowerCase(ES);
            if (f.isFile() && (n.endsWith(".jpg") || n.endsWith(".jpeg") || n.endsWith(".png") || n.endsWith(".webp"))
                    && f.length() > 15000 && !n.startsWith(".")) out.add(f);
        }
        for (File f : fs) {
            String n = f.getName();
            if (f.isDirectory() && !n.startsWith(".") && !"Android".equals(n) && !"LOST.DIR".equals(n)
                    && !n.equalsIgnoreCase("thumbnails") && !"CruxDiag".equals(n)) scanImages(f, depth - 1, out);
        }
    }

    private void processPhoto(final CarPhoto.Opener opener) {
        // 2.18 (Andrés): ya no se quita el fondo solo; la foto se usa tal cual (derecha) y quitarlo es opcional
        final ProgressDialogLite pd = new ProgressDialogLite("Opening the photo…");
        new Thread(new Runnable() {
            public void run() {
                Bitmap src = null;
                String err = null;
                boolean already = false;
                try {
                    src = CarPhoto.decode(opener);
                    already = CarPhoto.hasTransparency(src);
                } catch (Throwable e) {
                    err = e.getMessage();
                }
                final Bitmap fsrc = src;
                final String ferr = err;
                final boolean falready = already;
                runOnUiThread(new Runnable() {
                    public void run() {
                        pd.dismiss();
                        if (fsrc == null) { toast("Couldn't open the image" + (ferr != null ? ": " + ferr : "")); return; }
                        previewPhoto(fsrc, null, 0, falready);
                    }
                });
            }
        }).start();
    }

    /**
     * Vista previa de la foto. Sin recortar: se guarda tal cual (achicada). «Quitar el fondo» es opcional y se puede
     * repetir con más fuerza; «Usar la foto original» vuelve a la foto completa.
     */
    private void previewPhoto(final Bitmap src, final Bitmap cut, final int strength, final boolean already) {
        final Bitmap shown = cut != null ? CarPhoto.fitToCard(cut) : already ? CarPhoto.fitToCard(src) : CarPhoto.scaled(src, 900);
        FrameLayout box = new FrameLayout(this);
        box.setBackgroundColor(CARD);
        int pad = (int) (16 * s);
        box.setPadding(pad, pad, pad, pad);
        ImageView iv = new ImageView(this);
        iv.setImageBitmap(shown);
        iv.setScaleType(ImageView.ScaleType.FIT_CENTER);
        FrameLayout.LayoutParams ivlp = new FrameLayout.LayoutParams((int) (396 * s), (int) (240 * s));
        ivlp.gravity = Gravity.CENTER;   // en pantallas anchas la foto quedaba pegada a la izquierda
        box.addView(iv, ivlp);
        String title = already ? "The photo already has a transparent background"
                : cut == null ? "Preview"
                : "Background removed · level " + (strength + 1) + " of 4" + (strength >= 2 ? " (also removes the floor reflection)" : "");
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.addView(box);
        final AlertDialog[] dref = new AlertDialog[1];
        if (cut != null) {
            // botón de verdad (no un letrero): volver a la foto completa
            TextView back = tv("Use the original photo, with background", 14, TEXT, true);
            back.setGravity(Gravity.CENTER);
            back.setBackground(round(BTN, 12));
            back.setPadding(pad, (int) (12 * s), pad, (int) (12 * s));
            back.setOnClickListener(new View.OnClickListener() { public void onClick(View v) {
                if (dref[0] != null) try { dref[0].dismiss(); } catch (Throwable ignored) { }
                previewPhoto(src, null, 0, false);
            }});
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
            lp.setMargins(pad, pad / 2, pad, 0);
            col.addView(back, lp);
        }
        AlertDialog.Builder b = new TB(this, dlg())
            .setTitle(title)
            .setView(col)
            .setPositiveButton("Use this one", new DialogInterface.OnClickListener() {
                public void onClick(DialogInterface d, int w) {
                    if (CarPhoto.save(Main.this, shown)) { toast("Photo saved"); rebuild(); }
                    else toast("Couldn't save the photo");
                }
            })
            .setNegativeButton("Cancel", null);
        if (!already && strength < 3) {
            b.setNeutralButton(cut == null ? "Remove background" : "Remove more background", new DialogInterface.OnClickListener() {
                public void onClick(DialogInterface d, int w) {
                    final int next = cut == null ? 1 : strength + 1;
                    final ProgressDialogLite pd = new ProgressDialogLite("Removing the background…");
                    new Thread(new Runnable() {
                        public void run() {
                            Bitmap c2 = null;
                            try { c2 = CarPhoto.removeBackground(src, next); } catch (Throwable ignored) { }
                            final Bitmap fc2 = c2;
                            runOnUiThread(new Runnable() {
                                public void run() {
                                    pd.dismiss();
                                    if (fc2 == null && cut == null) { toast("No plain background found: the photo is used as is"); previewPhoto(src, null, 0, false); }
                                    else previewPhoto(src, fc2 != null ? fc2 : cut, fc2 != null ? next : strength, false);
                                }
                            });
                        }
                    }).start();
                }
            });
        }
        dref[0] = b.show();
    }

    /** Diálogo de espera simple (compatible con Android 4.1). */
    private class ProgressDialogLite {
        private final AlertDialog d;
        ProgressDialogLite(String msg) {
            LinearLayout l = new LinearLayout(Main.this);
            l.setGravity(Gravity.CENTER_VERTICAL);
            int pad = (int) (22 * s);
            l.setPadding(pad, pad, pad, pad);
            l.addView(new android.widget.ProgressBar(Main.this));
            TextView t = tv(msg, 16, TEXT, false);
            t.setPadding(pad, 0, 0, 0);
            l.addView(t);
            d = new TB(Main.this, dlg()).setView(l).setCancelable(false).create();
            d.show();
        }
        void dismiss() { try { d.dismiss(); } catch (Throwable ignored) { } }
    }

    // ── CarPlay (requiere adaptador USB con su app) ──

    /** App de proyección integrada en la pantalla (ZLink, CarLink, TLink, AutoKit…): suele manejar Android Auto y CarPlay. */
    private String nativeProjectionApp() {
        for (String p : CARPLAY_PKGS) if (installed(p)) return p;
        ResolveInfo r = find("carplay|zlink|carlink|autokit|tlink|speedplay", "carplay|zlink|carlink|autokit|tlink");
        // EasyConnection/Carbit es solo espejo de pantalla: no es Android Auto ni CarPlay
        if (r != null && r.activityInfo.packageName.startsWith("net.easyconn")) return null;
        return r != null ? r.activityInfo.packageName : null;
    }

    private String carPlayApp() {
        String saved = prefs.getString("carplay", null);
        if (saved != null) return saved;
        return nativeProjectionApp();
    }

    /** Nombre visible de un paquete o de un componente guardado. */
    private String labelOf(String pkgOrComponent) {
        try {
            String pkg = pkgOrComponent.contains("/") ? ComponentName.unflattenFromString(pkgOrComponent).getPackageName() : pkgOrComponent;
            PackageManager pm = getPackageManager();
            return String.valueOf(pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)));
        } catch (Throwable e) {
            return "Chosen app";
        }
    }

    private void openCarPlay() {
        if (launchSaved("carplay")) return;
        String p = nativeProjectionApp();
        if (p != null && launchPkg(p)) return;
        new TB(this, dlg())
            .setTitle("Apple CarPlay")
            .setMessage("CarPlay requires an Apple authentication chip inside the head unit, so an app alone cannot enable it.\n\n• If your head unit has built-in CarPlay, long-press this button and choose its app (ZLink, CarLink, TLink…).\n• Otherwise, you can use a USB CarPlay adapter for Android head units (e.g. Carlinkit/AutoKit): install its app and this button will launch it.")
            .setPositiveButton("Got it", null)
            .setNeutralButton("Choose app", new DialogInterface.OnClickListener() {
                public void onClick(DialogInterface d, int w) { pickFor("carplay", "CarPlay"); }
            }).show();
    }

    // ───────────────────────── tema (oscuro / claro / automático) ─────────────────────────

    static int dlg() { return LIGHT ? AlertDialog.THEME_DEVICE_DEFAULT_LIGHT : AlertDialog.THEME_DEVICE_DEFAULT_DARK; }

    private void applyTheme() {
        String mode = prefs.getString("theme", "dark");
        if ("afnon".equals(mode)) {
            LIGHT = false;
            BG = 0xFF0B1612; CARD = 0xFF11221B; INNER = 0xFF172E25; BTN = 0xFF1E3A2F; DOCK = 0xFF07100D;
            TEXT = 0xFFF3F6F4; MUTED = 0xFF8FA89C; SOFT = 0xFFC5D5CD; CIRCLE = 0xFF162B23; ICON = 0xFFFFFFFF;
            return;
        }
        LIGHT = "light".equals(mode)
                || ("auto".equals(mode) && !darkHours())
                || ("sun".equals(mode) && !sunNight())
                || ("system".equals(mode) && !systemNight());
        if (LIGHT) {
            BG = 0xFFE9ECF1; CARD = 0xFFFFFFFF; INNER = 0xFFF1F3F7; BTN = 0xFFE2E6EC; DOCK = 0xFFDDE1E8;
            TEXT = 0xFF14161B; MUTED = 0xFF6B7280; SOFT = 0xFF3A404C; CIRCLE = 0xFFFFFFFF; ICON = 0xFF2B303A;
        } else {
            BG = 0xFF15171C; CARD = 0xFF1E2128; INNER = 0xFF262A33; BTN = 0xFF2A2E37; DOCK = 0xFF0D0E11;
            TEXT = 0xFFF2F3F5; MUTED = 0xFF8B9099; SOFT = 0xFFC5C8CE; CIRCLE = 0xFF23262E; ICON = 0xFFFFFFFF;
        }
    }

    /** Modo automático: ¿estamos en el horario oscuro? (por defecto de 6 p. m. a 6 a. m., como siempre). */
    private boolean darkHours() {
        Calendar c = Calendar.getInstance();
        int m = c.get(Calendar.HOUR_OF_DAY) * 60 + c.get(Calendar.MINUTE);
        int a = prefs.getInt("dark_start", 18 * 60), b = prefs.getInt("dark_end", 6 * 60);
        if (a == b) return false;
        return a < b ? (m >= a && m < b) : (m >= a || m < b);
    }

    /** Modo «Sistema»: sigue el modo oscuro de la pantalla (algunas lo activan al encender las luces del carro). */
    private boolean systemNight() {
        try {
            return (getResources().getConfiguration().uiMode & android.content.res.Configuration.UI_MODE_NIGHT_MASK)
                    == android.content.res.Configuration.UI_MODE_NIGHT_YES;
        } catch (Throwable e) { return false; }
    }

    private void saveSunCoord(double lat, double lon) {
        if (prefs == null || Double.isNaN(lat) || Double.isNaN(lon)) return;
        if (Math.abs(lat) > 90.0 || (Math.abs(lat) < 0.001 && Math.abs(lon) < 0.001)) return;
        String sLa = prefs.getString("sun_lat", null), sLo = prefs.getString("sun_lon", null);
        if (sLa != null && sLo != null) {
            try {
                if (Math.abs(Double.parseDouble(sLa) - lat) < 0.05 && Math.abs(Double.parseDouble(sLo) - lon) < 0.05) return;
            } catch (Throwable ignored) { }
        }
        prefs.edit().putString("sun_lat", Double.toString(lat)).putString("sun_lon", Double.toString(lon)).apply();
    }

    private int[] sunTimes() {
        double lat = wLat, lon = wLon;
        if ((Double.isNaN(lat) || Double.isNaN(lon)) && prefs != null) {
            try {
                String sLa = prefs.getString("sun_lat", null), sLo = prefs.getString("sun_lon", null);
                if (sLa != null && sLo != null) { lat = Double.parseDouble(sLa); lon = Double.parseDouble(sLo); }
            } catch (Throwable ignored) { }
        }
        if (Double.isNaN(lat) || Double.isNaN(lon) || (Math.abs(lat) < 0.001 && Math.abs(lon) < 0.001)) return null;

        Calendar cal = Calendar.getInstance();
        int doy = cal.get(Calendar.DAY_OF_YEAR);
        int yr = cal.get(Calendar.YEAR);
        int tzMin = (cal.get(Calendar.ZONE_OFFSET) + cal.get(Calendar.DST_OFFSET)) / 60000;
        String cacheKey = yr + ":" + doy + ":" + Math.round(lat * 10.0) + ":" + Math.round(lon * 10.0) + ":" + tzMin;
        if (prefs != null && cacheKey.equals(prefs.getString("sun_key", null))) {
            int r = prefs.getInt("sun_rise_m", -1), sM = prefs.getInt("sun_set_m", -1);
            if (r >= 0 && sM >= 0) return new int[]{r, sM};
        }
        double tzH = tzMin / 60.0;
        int riseM = calcSunMinutes(doy, lat, lon, tzH, true);
        int setM = calcSunMinutes(doy, lat, lon, tzH, false);
        if (prefs != null) {
            prefs.edit().putString("sun_key", cacheKey).putInt("sun_rise_m", riseM).putInt("sun_set_m", setM).apply();
        }
        return new int[]{riseM, setM};
    }

    private static int calcSunMinutes(int doy, double lat, double lon, double tzHours, boolean sunrise) {
        double lngHour = lon / 15.0;
        double t = doy + ((sunrise ? 6.0 : 18.0) - lngHour) / 24.0;
        double m = (0.9856 * t) - 3.289;
        double l = m + 1.916 * Math.sin(Math.toRadians(m)) + 0.020 * Math.sin(Math.toRadians(2.0 * m)) + 282.634;
        l = ((l % 360.0) + 360.0) % 360.0;
        double ra = Math.toDegrees(Math.atan(0.91764 * Math.tan(Math.toRadians(l))));
        ra = ((ra % 360.0) + 360.0) % 360.0;
        double lQuad = Math.floor(l / 90.0) * 90.0;
        double raQuad = Math.floor(ra / 90.0) * 90.0;
        ra = (ra + (lQuad - raQuad)) / 15.0;
        double sinDec = 0.39782 * Math.sin(Math.toRadians(l));
        double cosDec = Math.cos(Math.asin(sinDec));
        double cosH = (Math.cos(Math.toRadians(90.833)) - sinDec * Math.sin(Math.toRadians(lat)))
                / (cosDec * Math.cos(Math.toRadians(lat)));
        if (cosH > 1.0) return sunrise ? 1440 : 0;   // noche polar
        if (cosH < -1.0) return sunrise ? 0 : 1440;  // sol de medianoche
        double hDeg = sunrise ? 360.0 - Math.toDegrees(Math.acos(cosH)) : Math.toDegrees(Math.acos(cosH));
        double H = hDeg / 15.0;
        double T = H + ra - (0.06571 * t) - 6.622;
        double ut = ((T - lngHour) % 24.0 + 24.0) % 24.0;
        double localT = ((ut + tzHours) % 24.0 + 24.0) % 24.0;
        return Math.max(0, Math.min(1440, (int) Math.round(localT * 60.0)));
    }

    private boolean sunNight() {
        int[] rs = sunTimes();
        if (rs == null) return darkHours();
        int riseM = rs[0], setM = rs[1];
        Calendar c = Calendar.getInstance();
        int m = c.get(Calendar.HOUR_OF_DAY) * 60 + c.get(Calendar.MINUTE);
        return riseM < setM ? (m < riseM || m >= setM) : (m >= setM && m < riseM);
    }

    /** Hora del día (minutos) con el formato elegido en Ajustes → Reloj. */
    private String fmtMinutes(int m) {
        String fmt = prefs.getString("clock", "auto");
        boolean h24 = "24".equals(fmt) || ("auto".equals(fmt) && android.text.format.DateFormat.is24HourFormat(this));
        Calendar c = Calendar.getInstance();
        c.set(Calendar.HOUR_OF_DAY, m / 60);
        c.set(Calendar.MINUTE, m % 60);
        return I18n.sdf(h24 ? "HH:mm" : "h:mm a").format(c.getTime());
    }

    private void askDarkTime(final String key, int def, String title) {
        int cur = prefs.getInt(key, def);
        String fmt = prefs.getString("clock", "auto");
        boolean h24 = "24".equals(fmt) || ("auto".equals(fmt) && android.text.format.DateFormat.is24HourFormat(this));
        pickTime(title, cur, h24, new IntCb() { public void on(int minutes) {
            prefs.edit().putInt(key, minutes).apply();
            boolean was = LIGHT;
            applyTheme();
            if (was != LIGHT) { applyAccent(); rebuild(); }
            showSettings(settingsCat);
        }});
    }

    interface LongCb { void on(long v); }

    /**
     * Columna «▲ valor ▼» para elegir un número con el dedo (ventanas de hora y fecha, 2.21). Mantener presionado
     * repite. Reemplaza a los selectores del sistema, que cambian con cada versión de Android y no siguen el tema.
     */
    private LinearLayout stepper(final Runnable up, final Runnable down, TextView value, float w) {
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setGravity(Gravity.CENTER_HORIZONTAL);
        for (int k = 0; k < 2; k++) {
            final Runnable act = k == 0 ? up : down;
            final FrameLayout b = circleIcon("chevron_right", 50, 26, BTN);
            b.getChildAt(0).setRotation(k == 0 ? -90 : 90);
            b.setOnTouchListener(new View.OnTouchListener() {
                final Runnable rep = new Runnable() { public void run() {
                    if (b.getWindowToken() == null) return;   // la ventana se cerró con el dedo puesto
                    act.run();
                    h.postDelayed(this, 110);
                }};
                public boolean onTouch(View v, MotionEvent e) {
                    int a = e.getActionMasked();
                    if (a == MotionEvent.ACTION_DOWN) { act.run(); h.postDelayed(rep, 450); v.setAlpha(0.6f); }
                    else if (a == MotionEvent.ACTION_UP || a == MotionEvent.ACTION_CANCEL) { h.removeCallbacks(rep); v.setAlpha(1f); }
                    return true;
                }
            });
            if (k == 1) col.addView(value, new LinearLayout.LayoutParams((int) (w * s), (int) (58 * s)));
            col.addView(b, new LinearLayout.LayoutParams((int) (50 * s), (int) (50 * s)));
        }
        return col;
    }

    /** Ventana para elegir una hora del día (devuelve los minutos desde la medianoche). Los minutos van de 5 en 5. */
    private void pickTime(String title, int minutes, final boolean h24, final IntCb cb) {
        final int[] v = {Math.max(0, Math.min(23, minutes / 60)), Math.max(0, Math.min(55, (minutes % 60) / 5 * 5))};
        final TextView hv = tv("", 34, TEXT, true), mv = tv("", 34, TEXT, true);
        hv.setGravity(Gravity.CENTER);
        mv.setGravity(Gravity.CENTER);
        final Runnable show = new Runnable() { public void run() {
            hv.setText(h24 ? String.format(Locale.US, "%02d", v[0]) : ((v[0] + 11) % 12 + 1) + (v[0] < 12 ? " AM" : " PM"));
            mv.setText(String.format(Locale.US, "%02d", v[1]));
        }};
        show.run();
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER);
        row.setPadding(0, (int) (6 * s), 0, (int) (2 * s));
        row.addView(stepper(new Runnable() { public void run() { v[0] = (v[0] + 1) % 24; show.run(); } },
            new Runnable() { public void run() { v[0] = (v[0] + 23) % 24; show.run(); } }, hv, h24 ? 110 : 170));
        TextView colon = tv(":", 34, MUTED, true);
        colon.setGravity(Gravity.CENTER);
        row.addView(colon, new LinearLayout.LayoutParams((int) (28 * s), -2));
        row.addView(stepper(new Runnable() { public void run() { v[1] = (v[1] + 5) % 60; show.run(); } },
            new Runnable() { public void run() { v[1] = (v[1] + 55) % 60; show.run(); } }, mv, 110));
        new TB(this, dlg())
            .setTitle(title)
            .setView(row)
            .setPositiveButton("Save", new DialogInterface.OnClickListener() { public void onClick(DialogInterface d, int w) { cb.on(v[0] * 60 + v[1]); } })
            .setNegativeButton("Cancel", null)
            .show();
    }

    /** Ventana para elegir una fecha (día, mes y año) que no pase de hoy. */
    private void pickDate(String title, long when, final LongCb cb) {
        final Calendar c = Calendar.getInstance();
        if (when > 0) c.setTimeInMillis(when);
        c.set(Calendar.HOUR_OF_DAY, 12);
        c.set(Calendar.MINUTE, 0);
        c.set(Calendar.SECOND, 0);
        String[] names;
        try { names = new java.text.DateFormatSymbols(I18n.loc).getShortMonths(); } catch (Throwable e) { names = null; }
        final String[] months = names;
        final TextView dv = tv("", 32, TEXT, true), mv = tv("", 26, TEXT, true), yv = tv("", 32, TEXT, true);
        final TextView[] tvs = {dv, mv, yv};
        for (TextView t : tvs) t.setGravity(Gravity.CENTER);
        final Runnable show = new Runnable() { public void run() {
            long now = System.currentTimeMillis();
            if (c.getTimeInMillis() > now) c.setTimeInMillis(now);
            if (c.get(Calendar.YEAR) < 1990) c.set(Calendar.YEAR, 1990);
            int m = c.get(Calendar.MONTH);
            dv.setText(String.valueOf(c.get(Calendar.DAY_OF_MONTH)));
            mv.setText(months != null && m < months.length && months[m].length() > 0 ? months[m].replace(".", "") : String.valueOf(m + 1));
            yv.setText(String.valueOf(c.get(Calendar.YEAR)));
        }};
        show.run();
        final int[] fields = {Calendar.DAY_OF_MONTH, Calendar.MONTH, Calendar.YEAR};
        final float[] widths = {96, 120, 124};
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER);
        row.setPadding(0, (int) (6 * s), 0, (int) (2 * s));
        // en inglés el mes va primero (Nov 14 2026); en los demás idiomas, el día
        int[] order = "en".equals(I18n.lang) ? new int[]{1, 0, 2} : new int[]{0, 1, 2};
        for (final int i : order) {
            LinearLayout col = stepper(new Runnable() { public void run() { c.add(fields[i], 1); show.run(); } },
                new Runnable() { public void run() { c.add(fields[i], -1); show.run(); } }, tvs[i], widths[i]);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
            lp.leftMargin = lp.rightMargin = (int) (6 * s);
            row.addView(col, lp);
        }
        new TB(this, dlg())
            .setTitle(title)
            .setView(row)
            .setPositiveButton("Save", new DialogInterface.OnClickListener() { public void onClick(DialogInterface d, int w) { cb.on(c.getTimeInMillis()); } })
            .setNegativeButton("Cancel", null)
            .show();
    }

    // ───────────────────────── clima ─────────────────────────

    private void maybeWeather() {
        if (!prefs.getBoolean("weather_on", true) || Double.isNaN(wLat)) { showWeather(); return; }
        if (SystemClock.elapsedRealtime() - weatherAt < 30 * 60 * 1000L && weatherNow != null) return;
        weatherAt = SystemClock.elapsedRealtime();
        Weather.fetch(this, wLat, wLon, new Weather.Listener() {
            public void onWeather(final Weather.Now n, String err) {
                h.post(new Runnable() { public void run() {
                    if (n != null) weatherNow = n; else weatherAt = SystemClock.elapsedRealtime() - 25 * 60 * 1000L; // reintenta en 5 min
                    showWeather();
                }});
            }
        });
    }

    private void refreshWeatherNow() { weatherAt = 0; weatherNow = null; maybeWeather(); }

    private void showWeather() {
        showPanelWeather();
        if (weatherBox == null) return;
        if (!prefs.getBoolean("weather_on", true) || weatherNow == null) { weatherBox.setVisibility(View.GONE); return; }
        weatherBox.setVisibility(View.VISIBLE);
        weatherIc.setImageBitmap(asset("ic/" + Weather.icon(weatherNow.code, weatherNow.day) + ".png"));
        weatherTv.setText(Math.round(weatherNow.temp) + "°" + weatherNow.unit);
        weatherCityTv.setText(weatherNow.city != null ? weatherNow.city : I18n.t(Weather.describe(weatherNow.code)));
    }

    // ───────────────────────── panel de ajustes ─────────────────────────

    interface IntCb { void on(int i); }

    // 2.20: Ajustes reordenados (Andrés): cada opción en el apartado donde uno la busca
    static final String[] CAT_NAMES = {"Back to home", "Your vehicle", "Maintenance", "Home screen", "App bar", "Appearance",
        "Connection", "Map & weather", "Music", "System", "About", "Companion"};
    static final String[] CAT_ICONS = {"arrow_back", "directions_car", "car_repair", "dehaze", "apps", "palette", "usb", "map", "music_note", "tune", "info", "nights_stay"};
    static final int C_VEHICLE = 1, C_MAINT = 2, C_HOME = 3, C_DOCK = 4, C_LOOK = 5, C_CONN = 6, C_MAP = 7, C_MUSIC = 8, C_SYS = 9, C_ABOUT = 10, C_ISLAMIC = 11;

    private android.widget.ScrollView settingsScroll;
    private int settingsScrollCat = -1;
    private int settingsPendingY = -1;   // posición por restaurar en una página que aún no se ha acomodado

    private void closeSettings() {
        settingsCat = -1;
        settingsScroll = null; settingsScrollCat = -1; settingsPendingY = -1;
        if (settingsView != null) { root.removeView(settingsView); settingsView = null; }
    }

    private void showSettings(int cat) {
        float keep = s;
        s = uiS;
        try { showSettings0(cat); } finally { s = keep; }
    }

    private void showSettings0(int cat) {
        if (cat == 0) { closeSettings(); return; }
        // al cambiar un ajuste se redibuja la página: que se quede donde estaba, no que vuelva arriba
        // (algunos ajustes redibujan dos veces seguidas: la segunda vez la página anterior aún no se acomodó y su
        // posición sigue pendiente; se usa esa y no un 0)
        final int keepY = settingsScroll == null || settingsScrollCat != cat ? 0
                : settingsPendingY >= 0 ? settingsPendingY : settingsScroll.getScrollY();
        settingsPendingY = keepY > 0 ? keepY : -1;
        settingsCat = cat;
        if (settingsView != null) root.removeView(settingsView);
        settingsView = new FrameLayout(this);
        settingsView.setBackgroundColor(BG);
        settingsView.setClickable(true);
        root.addView(settingsView, new FrameLayout.LayoutParams(-1, -1));

        FrameLayout panel = new FrameLayout(this);
        FrameLayout.LayoutParams plp = new FrameLayout.LayoutParams((int) ((vertical ? 720 : 1024) * s), (int) ((vertical ? boardH : 600) * s));
        plp.gravity = Gravity.CENTER;
        settingsView.addView(panel, plp);

        if (vertical) settingsTabs(panel, cat);
        else {
        // barra lateral
        LinearLayout side = new LinearLayout(this);
        side.setOrientation(LinearLayout.VERTICAL);
        side.setPadding((int) (10 * s), (int) (12 * s), (int) (10 * s), (int) (12 * s));
        android.widget.ScrollView sideSc = new android.widget.ScrollView(this);
        sideSc.setVerticalScrollBarEnabled(false);
        sideSc.setBackground(round(CARD, 20));
        sideSc.addView(side, new FrameLayout.LayoutParams(-1, -2));
        place(panel, sideSc, 16, 16, 240, 568);
        LinearLayout brand = new LinearLayout(this);
        brand.setGravity(Gravity.CENTER_VERTICAL);
        brand.setPadding((int) (8 * s), 0, 0, (int) (8 * s));
        ImageView logo = new ImageView(this);
        logo.setImageBitmap(asset("logo.png"));
        brand.addView(logo, new LinearLayout.LayoutParams((int) (30 * s), (int) (30 * s)));
        TextView bt = tv("Crux", 18, TEXT, true);
        bt.setPadding((int) (10 * s), 0, 0, 0);
        brand.addView(bt);
        side.addView(brand);
        for (int i = 0; i < CAT_NAMES.length; i++) {
            final int idx = i;
            boolean sel = i == cat;
            LinearLayout it = new LinearLayout(this);
            it.setGravity(Gravity.CENTER_VERTICAL);
            it.setPadding((int) (12 * s), 0, (int) (8 * s), 0);
            if (sel) it.setBackground(round(RED_DARK, 12));
            ImageView ic = icon(CAT_ICONS[i], 20);
            if (sel) ic.setColorFilter(RED);
            else if (ICON == 0xFFFFFFFF) ic.setAlpha(0.7f);
            it.addView(ic, new LinearLayout.LayoutParams((int) (20 * s), (int) (20 * s)));
            TextView lt = tv(CAT_NAMES[i], 14, sel ? RED : SOFT, sel);
            lt.setPadding((int) (12 * s), 0, 0, 0);
            it.addView(lt);
            LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(-1, (int) (40 * s));
            ilp.bottomMargin = (int) (3 * s);
            side.addView(it, ilp);
            if (i == 0) {
                View d = new View(this);
                d.setBackgroundColor(BTN);
                LinearLayout.LayoutParams dl = new LinearLayout.LayoutParams(-1, Math.max(1, (int) s));
                dl.topMargin = (int) (2 * s);
                dl.bottomMargin = (int) (8 * s);
                side.addView(d, dl);
            }
            it.setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) { showSettings(idx); }
            });
        }
        }

        // contenido
        // La posición anterior se pone durante el acomodo (onLayout), antes del primer dibujo: si se pusiera después
        // (con post), se vería un cuadro con la página arriba y luego el salto a su sitio (un parpadeo).
        final android.widget.ScrollView sc = new android.widget.ScrollView(this) {
            private boolean restored = keepY <= 0;
            @Override protected void onLayout(boolean changed, int l, int t, int r, int b) {
                super.onLayout(changed, l, t, r, b);
                if (!restored && getChildCount() > 0 && getChildAt(0).getHeight() > 0) {
                    restored = true;
                    scrollTo(0, keepY);   // ScrollView lo limita solo si la página quedó más corta
                    if (settingsScroll == this) settingsPendingY = -1;
                }
            }
        };
        sc.setVerticalScrollBarEnabled(false);
        if (vertical) place(panel, sc, 16, 84, 688, boardH - 96);
        else place(panel, sc, 272, 16, 736, 568);
        settingsScroll = sc; settingsScrollCat = cat;
        LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding((int) (8 * s), (int) (6 * s), (int) (8 * s), (int) (24 * s));
        sc.addView(body, new FrameLayout.LayoutParams(-1, -2));
        TextView title = tv(CAT_NAMES[cat], 24, TEXT, true);
        title.setPadding((int) (4 * s), 0, 0, (int) (14 * s));
        body.addView(title);

        switch (cat) {
            case C_VEHICLE: catVehicle(body); break;
            case C_MAINT: catMaint(body); break;
            case C_HOME: catHome(body); break;
            case C_DOCK: catDock(body); break;
            case C_LOOK: catLook(body); break;
            case C_CONN: catConnection(body); break;
            case C_MAP: catMapWeather(body); break;
            case C_MUSIC: catMusic(body); break;
            case C_SYS: catSystem(body); break;
            case C_ABOUT: catAbout(body); break;
            case C_ISLAMIC: catCompanion(body); break;
        }
    }

    /** Ajustes en vertical: las categorías van arriba, en una fila que se desliza, con la elegida a la vista. */
    private void settingsTabs(FrameLayout panel, final int cat) {
        final LinearLayout tabs = new LinearLayout(this);
        tabs.setGravity(Gravity.CENTER_VERTICAL);
        final View[] chosen = new View[1];
        for (int i = 0; i < CAT_NAMES.length; i++) {
            final int idx = i;
            boolean sel = i == cat;
            LinearLayout it = new LinearLayout(this);
            it.setGravity(Gravity.CENTER_VERTICAL);
            it.setPadding((int) (14 * s), 0, (int) (16 * s), 0);
            it.setBackground(round(sel ? RED_DARK : CARD, 16));
            ImageView ic = icon(CAT_ICONS[i], 20);
            if (sel) ic.setColorFilter(RED);
            else if (ICON == 0xFFFFFFFF) ic.setAlpha(0.7f);
            it.addView(ic, new LinearLayout.LayoutParams((int) (20 * s), (int) (20 * s)));
            if (i > 0) {   // «Volver al inicio» es solo la flecha
                TextView lt = tv(CAT_NAMES[i], 14, sel ? RED : SOFT, sel);
                lt.setPadding((int) (10 * s), 0, 0, 0);
                it.addView(lt);
            }
            LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(-2, (int) (48 * s));
            ilp.rightMargin = (int) (8 * s);
            tabs.addView(it, ilp);
            if (sel) chosen[0] = it;
            it.setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) { showSettings(idx); }
            });
        }
        // la categoría elegida se deja a la vista durante el acomodo, antes de dibujar (sin salto)
        android.widget.HorizontalScrollView hs = new android.widget.HorizontalScrollView(this) {
            private boolean placed;
            @Override protected void onLayout(boolean changed, int l, int t, int r, int b) {
                super.onLayout(changed, l, t, r, b);
                if (!placed && chosen[0] != null && chosen[0].getWidth() > 0) {
                    placed = true;
                    scrollTo(Math.max(0, chosen[0].getLeft() - (getWidth() - chosen[0].getWidth()) / 2), 0);
                }
            }
        };
        hs.setHorizontalScrollBarEnabled(false);
        hs.addView(tabs, new FrameLayout.LayoutParams(-2, -1));
        place(panel, hs, 16, 18, 688, 52);
    }

    // ── piezas de diseño ──

    private LinearLayout section(LinearLayout body, String name) {
        TextView h2 = tv(I18n.t(name).toUpperCase(I18n.loc), 11, MUTED, true);
        h2.setPadding((int) (6 * s), (int) (10 * s), 0, (int) (8 * s));
        body.addView(h2);
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(round(CARD, 16));
        card.setPadding((int) (18 * s), (int) (4 * s), (int) (18 * s), (int) (4 * s));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.bottomMargin = (int) (10 * s);
        body.addView(card, lp);
        return card;
    }

    private LinearLayout rowBase(LinearLayout card, String title, String sub) {
        if (card.getChildCount() > 0) {
            View d = new View(this);
            d.setBackgroundColor(BTN);
            card.addView(d, new LinearLayout.LayoutParams(-1, Math.max(1, (int) s)));
        }
        LinearLayout r = new LinearLayout(this);
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.setPadding(0, (int) (12 * s), 0, (int) (12 * s));
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        // separación con el control de la derecha: con letra XL el texto quedaba pegado a los botones (2.19)
        col.setPadding(0, 0, (int) (16 * s), 0);
        TextView t = tv(title, 15, TEXT, true);
        t.setSingleLine(false);
        col.addView(t);
        if (sub != null && sub.length() > 0) {
            TextView st = tv(sub, 12, MUTED, false);
            st.setSingleLine(false);
            st.setPadding(0, (int) (3 * s), 0, 0);
            col.addView(st);
        }
        r.addView(col, new LinearLayout.LayoutParams(0, -2, 1f));
        card.addView(r, new LinearLayout.LayoutParams(-1, -2));
        return r;
    }

    private void row(LinearLayout card, String title, String sub, String value, final Runnable onClick) {
        LinearLayout r = rowBase(card, title, sub);
        if (value != null) {
            TextView v = tv(value, 14, MUTED, false);
            v.setGravity(Gravity.RIGHT);
            v.setPadding((int) (12 * s), 0, (int) (4 * s), 0);
            r.addView(v, new LinearLayout.LayoutParams((int) (220 * s), -2));
        }
        if (onClick != null) {
            ImageView ch = icon("chevron_right", 20);
            ch.setAlpha(0.6f);
            r.addView(ch, new LinearLayout.LayoutParams((int) (20 * s), (int) (20 * s)));
            r.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { onClick.run(); } });
        }
    }

    /** Fila que muestra la opción elegida y abre una lista para cambiarla (cuando las opciones no caben en botones). */
    private void choice(LinearLayout card, final String title, String sub, final String[] opts, final int sel, final IntCb cb) {
        row(card, title, sub, I18n.t(opts[Math.max(0, Math.min(opts.length - 1, sel))]), new Runnable() { public void run() {
            String[] tr = new String[opts.length];
            for (int i = 0; i < opts.length; i++) tr[i] = I18n.t(opts[i]);
            new TB(Main.this, dlg()).raw()
                .setTitle(I18n.t(title))
                .setSingleChoiceItems(tr, sel, new DialogInterface.OnClickListener() { public void onClick(DialogInterface d, int w) {
                    d.dismiss();
                    cb.on(w);
                }})
                .show();
        }});
    }

    private void segmented(LinearLayout card, String title, String sub, String[] opts, int sel, final IntCb cb) {
        LinearLayout r = rowBase(card, title, sub);
        LinearLayout g = new LinearLayout(this);
        g.setBackground(round(BTN, 18));
        int p = (int) (3 * s);
        g.setPadding(p, p, p, p);
        for (int i = 0; i < opts.length; i++) {
            final int idx = i;
            TextView o = tv(opts[i], 13, i == sel ? Color.WHITE : SOFT, i == sel);
            o.setGravity(Gravity.CENTER);
            // en Android 11+ la «o» final salía cortada («Clarc»): un espacio al final le da aire a la última letra
            o.setText(o.getText() + " ");
            o.setEllipsize(null);
            o.setPadding((int) (15 * s), (int) (7 * s), (int) (12 * s), (int) (7 * s));
            if (i == sel) o.setBackground(round(RED, 15));
            o.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { cb.on(idx); } });
            g.addView(o);
        }
        r.addView(g);
    }

    private void toggle(LinearLayout card, String title, String sub, final boolean on, final IntCb cb) {
        LinearLayout r = rowBase(card, title, sub);
        FrameLayout sw = new FrameLayout(this);
        sw.setBackground(round(on ? RED : BTN, 14));
        View knob = new View(this);
        GradientDrawable k = new GradientDrawable();
        k.setShape(GradientDrawable.OVAL);
        k.setColor(Color.WHITE);
        knob.setBackground(k);
        FrameLayout.LayoutParams klp = new FrameLayout.LayoutParams((int) (22 * s), (int) (22 * s));
        klp.gravity = (on ? Gravity.RIGHT : Gravity.LEFT) | Gravity.CENTER_VERTICAL;
        klp.leftMargin = klp.rightMargin = (int) (3 * s);
        sw.addView(knob, klp);
        r.addView(sw, new LinearLayout.LayoutParams((int) (50 * s), (int) (28 * s)));
        r.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { cb.on(on ? 0 : 1); } });
    }

    private String appLabel(String key, String def) {
        String c = prefs.getString(key, null);
        return c == null ? def : labelOf(c);
    }

    private Runnable edit(final String key, final String title, final String def) {
        return new Runnable() { public void run() { editText(key, title, def); } };
    }

    // ── categorías ──

    private void catVehicle(LinearLayout body) {
        LinearLayout c = section(body, "Details");
        row(c, "Your name", "Shown in the home screen greeting", prefs.getString("user_name", ""), edit("user_name", "Your name", ""));
        row(c, "Vehicle name", null, prefs.getString("car_name", "My vehicle"), edit("car_name", "Vehicle name", "My vehicle"));
        row(c, "Tag", "Trim or plate. Leave it empty to hide it", prefs.getString("car_tag", ""), edit("car_tag", "Tag (empty to hide it)", ""));
        LinearLayout f = section(body, "Photo");
        row(f, "Vehicle photo", "Used as is; you can remove the background if you want", CarPhoto.load(this) != null ? "Set" : "No photo",
            new Runnable() { public void run() { photoMenu(); } });
        LinearLayout un = section(body, "Units");
        String su = prefs.getString("speed_unit", "auto");
        segmented(un, "Speed", "Automatic: mph in the US and UK", new String[]{"Auto", "km/h", "mph"}, "kmh".equals(su) ? 1 : "mph".equals(su) ? 2 : 0,
            new IntCb() { public void on(int i) {
                prefs.edit().putString("speed_unit", i == 1 ? "kmh" : i == 2 ? "mph" : "auto").apply(); rebuild(); showSettings(settingsCat);
            }});
        final String unitLbl = useMph() ? " mph" : " km/h";
        String[] offLbl = new String[SPEED_OFFSETS.length];
        for (int i = 0; i < offLbl.length; i++)
            offLbl[i] = i == 0 ? I18n.t("None") : SPEED_OFFSETS[i].endsWith("%") ? SPEED_OFFSETS[i].replace("%", " %") : SPEED_OFFSETS[i] + unitLbl;
        choice(un, "Speedometer correction", "Adds or subtracts from the GPS speed so it matches your car's dashboard",
            offLbl, Math.max(0, java.util.Arrays.asList(SPEED_OFFSETS).indexOf(prefs.getString("speed_offset", "0"))), new IntCb() { public void on(int i) {
                prefs.edit().putString("speed_offset", SPEED_OFFSETS[i]).apply(); rebuild(); showSettings(settingsCat);
            }});
        ensureTripLoaded();
        LinearLayout tr = section(body, "Trip");
        rowIc(tr, "speed", "Trip computer", "GPS trip distance, driving time, and speeds", fmtTripDist(tripDistM),
            new Runnable() { public void run() { showTripDialog(); } });
        LinearLayout mt = section(body, "Maintenance");
        row(mt, "Oil, filters, insurance and more", "They now have their own section", null, new Runnable() { public void run() { showSettings(C_MAINT); } });
    }

    /** Mantenimientos (2.20): el kilometraje, el aceite de siempre (sin perder lo configurado) y los demás. */
    private void catMaint(LinearLayout body) {
        LinearLayout k = section(body, "Odometer");
        if (prefs.contains("odo_base_km"))
            rowIc(k, "speed", "Current odometer", "Estimated with GPS. Correct it with the dashboard reading anytime", "≈ " + fmtDist(odoKm()),
                new Runnable() { public void run() { askOdo(null); } });
        else
            rowIc(k, "speed", "Dashboard odometer", "Type it once and Crux adds what you drive using GPS", I18n.t("Set up"),
                new Runnable() { public void run() { askOilUnit(new Runnable() { public void run() { askOdo(null); } }); } });
        LinearLayout o = section(body, "Oil change");
        toggle(o, "Oil change reminder", "Reminds you when the change is due", oilOn(), new IntCb() { public void on(int i) {
            if (i == 1 && !prefs.contains("odo_base_km")) { oilSetup(); return; }
            prefs.edit().putBoolean("oil_on", i == 1).apply(); updateOilBadge(); showSettings(settingsCat);
        }});
        if (oilOn()) {
            row(o, "How often", null, fmtDist(prefs.getFloat("oil_interval_km", 5000)), new Runnable() { public void run() { askInterval(null); } });
            row(o, "Last change", "Dashboard odometer when it was done", fmtDist(prefs.getFloat("oil_last_km", 0)), new Runnable() { public void run() { askLast(null); } });
            row(o, "Next change", null, fmtDist(oilNextKm()), new Runnable() { public void run() { oilMenu(); } });
            row(o, "I've done the oil change", null, null, new Runnable() { public void run() { oilDone(); } });
        }
        addIcon(o, 0, "oil_barrel");
        maintSection(body);
        LinearLayout h = section(body, "On the home screen");
        if (carSpeed)
            toggle(h, "Maintenance on the home screen", "Next to the speed you see the closest one (oil or another). Alerts still show up even if you hide it",
                prefs.getBoolean("oil_home", true), new IntCb() { public void on(int i) {
                    prefs.edit().putBoolean("oil_home", i == 1).apply(); rebuild();
                }});
        else
            row(h, "Maintenance on the home screen", "Shown next to the speed: turn on \"Speed and service\" in Home screen", null,
                new Runnable() { public void run() { showSettings(C_HOME); } });
    }

    /** Ícono al comienzo de la fila «n» de una tarjeta de Ajustes (las filas van separadas por líneas). */
    private void addIcon(LinearLayout card, int rowIndex, String ic) {
        try {
            int seen = -1;
            for (int i = 0; i < card.getChildCount(); i++) {
                View v = card.getChildAt(i);
                if (!(v instanceof LinearLayout)) continue;
                if (++seen != rowIndex) continue;
                ImageView iv = icon(ic, 22);
                iv.setColorFilter(RED);
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams((int) (22 * s), (int) (22 * s));
                lp.rightMargin = (int) (14 * s);
                ((LinearLayout) v).addView(iv, 0, lp);
                return;
            }
        } catch (Throwable ignored) { }
    }

    private void rowIc(LinearLayout card, String ic, String title, String sub, String value, Runnable onClick) {
        int before = 0;
        for (int i = 0; i < card.getChildCount(); i++) if (card.getChildAt(i) instanceof LinearLayout) before++;
        row(card, title, sub, value, onClick);
        addIcon(card, before, ic);
    }

    private void catLook(LinearLayout body) {
        LinearLayout c = section(body, "Theme");
        String t = prefs.getString("theme", "dark");
        final String[] themes = {"dark", "light", "auto", "sun", "system", "afnon"};
        choice(c, "Mode", "Afnon: emerald night. Auto: fixed hours. Sun: sunrise/sunset from GPS. System: headlights or display",
            new String[]{"Dark", "Light", "Auto", "Sun", "System", "Afnon (Emerald)"},
            Math.max(0, java.util.Arrays.asList(themes).indexOf(t)), new IntCb() { public void on(int i) {
                prefs.edit().putString("theme", themes[i]).apply();
                if ("afnon".equals(themes[i]) && prefs.getInt("accent", 0xFFFE3211) == 0xFFFE3211) {
                    prefs.edit().putInt("accent", 0xFFD4AF37).apply();
                }
                applyTheme(); applyAccent(); rebuild(); showSettings(settingsCat);
            }});
        if ("auto".equals(t)) {
            row(c, "Dark from", null, fmtMinutes(prefs.getInt("dark_start", 18 * 60)), new Runnable() { public void run() {
                askDarkTime("dark_start", 18 * 60, "Dark from");
            }});
            row(c, "Light from", null, fmtMinutes(prefs.getInt("dark_end", 6 * 60)), new Runnable() { public void run() {
                askDarkTime("dark_end", 6 * 60, "Light from");
            }});
        } else if ("sun".equals(t)) {
            int[] rs = sunTimes();
            String desc = rs != null
                    ? I18n.t("Sunrise") + " " + fmtMinutes(rs[0]) + " · " + I18n.t("Sunset") + " " + fmtMinutes(rs[1])
                    : I18n.t("No GPS fix yet (using fixed hours until signal)");
            row(c, "Today's solar schedule", desc, null, new Runnable() { public void run() { showSettings(settingsCat); } });
        }
        LinearLayout a = section(body, "Accent color");
        LinearLayout r = rowBase(a, "Color", "Buttons, player ring, route and tags");
        LinearLayout dots = new LinearLayout(this);
        int cur = prefs.getInt("accent", 0xFFFE3211);
        for (int i = 0; i < ACCENT_COLORS.length; i++) {
            final int col = ACCENT_COLORS[i];
            View d = new View(this);
            GradientDrawable g = new GradientDrawable();
            g.setShape(GradientDrawable.OVAL);
            g.setColor(col);
            if (col == cur) g.setStroke((int) (3 * s), TEXT);
            d.setBackground(g);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams((int) (28 * s), (int) (28 * s));
            lp.leftMargin = (int) (8 * s);
            dots.addView(d, lp);
            d.setOnClickListener(new View.OnClickListener() { public void onClick(View v) {
                prefs.edit().putInt("accent", col).apply(); applyAccent(); rebuild();
            }});
        }
        r.addView(dots);
        LinearLayout tx = section(body, "Text");
        segmented(tx, "Text size", "To read better from afar or fit more", new String[]{"S", "M", "L", "XL"}, prefs.getInt("font_size", 1), new IntCb() { public void on(int i) {
            prefs.edit().putInt("font_size", i).apply(); rebuild(); showSettings(settingsCat);
        }});
        LinearLayout ic = section(body, "Icons");
        boolean appStyle = "apps".equals(prefs.getString("dock_style", "circle"));
        segmented(ic, "Bar icons", "Apps: the icon of the app each button opens (radio, camera…)", new String[]{"Crux", "Apps"}, appStyle ? 1 : 0, new IntCb() { public void on(int i) {
            prefs.edit().putString("dock_style", i == 1 ? "apps" : "circle").apply(); rebuild(); showSettings(settingsCat);
        }});
        final List<String[]> packs = IconPack.installed(this);
        String curPack = prefs.getString("icon_pack", "");
        String curLabel = I18n.t("None");
        for (String[] pk : packs) if (pk[0].equals(curPack)) curLabel = pk[1];
        row(ic, "Icon pack", packs.isEmpty() ? "Install one (Nova or ADW packs work) and pick it here" : "Changes the icons of the bar and the app drawer",
            curLabel, new Runnable() { public void run() {
                if (packs.isEmpty()) { toast("No icon packs installed"); return; }
                String[] names = new String[packs.size() + 1];
                names[0] = I18n.t("None (default icons)");
                int sel = 0;
                String cp = prefs.getString("icon_pack", "");
                for (int i = 0; i < packs.size(); i++) { names[i + 1] = packs.get(i)[1]; if (packs.get(i)[0].equals(cp)) sel = i + 1; }
                new TB(Main.this, dlg()).raw()
                    .setTitle(I18n.t("Icon pack"))
                    .setSingleChoiceItems(names, sel, new DialogInterface.OnClickListener() { public void onClick(DialogInterface d, int w) {
                        d.dismiss();
                        if (w == 0) prefs.edit().remove("icon_pack").apply();
                        else {
                            String pk = packs.get(w - 1)[0];
                            IconPack ip = IconPack.get(Main.this, pk);
                            if (ip == null) { toast("That pack has no icon list (appfilter)"); return; }
                            prefs.edit().putString("icon_pack", pk).apply();
                            if (!"apps".equals(prefs.getString("dock_style", "circle"))) prefs.edit().putString("dock_style", "apps").apply();
                            toast(I18n.t("Pack ready: {} icons").replace("{}", String.valueOf(ip.size())));
                        }
                        rebuild(); showSettings(settingsCat);
                    }})
                    .show();
            }});
    }

    /** Pantalla de inicio: qué tarjetas se ven, el mapa y la barra de arriba. */
    private void catHome(LinearLayout body) {
        LinearLayout lay = section(body, "Cards");
        segmented(lay, "Music player", "Put it on the driver's side to keep it within reach", new String[]{"Right", "Left"},
            playerLeft ? 1 : 0, new IntCb() { public void on(int i) {
                prefs.edit().putString("player_side", i == 1 ? "left" : "right").apply(); rebuild();
            }});
        toggle(lay, "Player card", "If you hide it, the map gets more space", showPlayer, new IntCb() { public void on(int i) {
            prefs.edit().putBoolean("show_player", i == 1).apply(); rebuild();
        }});
        toggle(lay, "Vehicle card", "If you hide it, the speed moves to the top and the map and player get more room", showCar, new IntCb() { public void on(int i) {
            prefs.edit().putBoolean("show_car", i == 1).apply(); rebuild();
        }});
        toggle(lay, "Map card", "When hidden, next turn appears in top bar and other cards expand", showMap, new IntCb() { public void on(int i) {
            prefs.edit().putBoolean("show_map", i == 1).apply(); rebuild();
        }});
        toggle(lay, "Speed and service", "On the vehicle card (or at the top if you hide it). Turn it off if your car or screen has no GPS: the photo takes that space",
            carSpeed, new IntCb() { public void on(int i) {
                prefs.edit().putBoolean("car_speed", i == 1).apply(); rebuild();
            }});
        if (carSpeed && showCar) {
            segmented(lay, "Speedometer", "On the vehicle card. Uses the accent color", new String[]{"Digital", "Analog", "Mixed"},
                prefs.getInt("speedo", 0), new IntCb() { public void on(int i) {
                    prefs.edit().putInt("speedo", i).apply(); rebuild();
                }});
        }
        LinearLayout mp = section(body, "Map");
        final String[] connKeys = {"both", "aa", "cp", "none"};
        choice(mp, "Connection buttons", "With one or none, the weather fills the free space on the map",
            new String[]{"Android Auto and CarPlay", "Android Auto only", "CarPlay only", "None"},
            Math.max(0, java.util.Arrays.asList(connKeys).indexOf(prefs.getString("conn_buttons", "both"))), new IntCb() { public void on(int i) {
                prefs.edit().putString("conn_buttons", connKeys[i]).apply(); rebuild();
            }});
        final int nbSize = prefs.getInt("nav_btn_size", 0);
        choice(mp, "Navigation button", "The round map button that opens your navigation app",
            new String[]{"Normal", "Large", "Extra large", "Hidden"}, nbSize, new IntCb() { public void on(int i) {
                prefs.edit().putInt("nav_btn_size", i).apply(); rebuild();
            }});
        if (nbSize != 3) {
            final String[] sideKeys = {"auto", "left", "right"};
            segmented(mp, "Navigation button side", "Automatic: on the player's side (the driver's side)",
                new String[]{"Automatic", "Left", "Right"},
                Math.max(0, java.util.Arrays.asList(sideKeys).indexOf(prefs.getString("nav_btn_side", "auto"))), new IntCb() { public void on(int i) {
                    prefs.edit().putString("nav_btn_side", sideKeys[i]).apply(); rebuild();
                }});
        }
        if (carSpeed && !showCar) {
            final boolean mg = prefs.getBoolean("map_gauge", false);
            toggle(mp, "Speedometer on the map", "Round, in a corner of the map (instead of the speed at the top)", mg, new IntCb() { public void on(int i) {
                prefs.edit().putBoolean("map_gauge", i == 1).apply(); rebuild();
            }});
            if (mg) {
                final String[] corners = {"auto", "tl", "tr", "bl", "br"};
                choice(mp, "Speedometer corner", "Automatic: top, opposite the navigation button",
                    new String[]{"Automatic", "Top left", "Top right", "Bottom left", "Bottom right"},
                    Math.max(0, java.util.Arrays.asList(corners).indexOf(prefs.getString("map_gauge_corner", "auto"))), new IntCb() { public void on(int i) {
                        prefs.edit().putString("map_gauge_corner", corners[i]).apply(); rebuild();
                    }});
                segmented(mp, "Speedometer size", "On short screens it's limited so it doesn't cover the map", new String[]{"Small", "Normal", "Large"},
                    prefs.getInt("map_gauge_size", 1), new IntCb() { public void on(int i) {
                        prefs.edit().putInt("map_gauge_size", i).apply(); rebuild();
                    }});
            }
        }
        LinearLayout top = section(body, "Top bar");
        toggle(top, "Wi-Fi and Bluetooth icons", "At the top, next to the weather. Tap to turn on or off; press and hold to open its settings",
            prefs.getBoolean("status_icons", true), new IntCb() { public void on(int i) {
                prefs.edit().putBoolean("status_icons", i == 1).apply(); rebuild();
            }});
        String ck = prefs.getString("clock", "auto");
        segmented(top, "Time format", null, new String[]{"Auto", "12 h", "24 h"}, "12".equals(ck) ? 1 : "24".equals(ck) ? 2 : 0,
            new IntCb() { public void on(int i) {
                prefs.edit().putString("clock", i == 1 ? "12" : i == 2 ? "24" : "auto").apply(); updateClock(); showSettings(settingsCat);
            }});
        if (SDK >= 19) {
            LinearLayout scr = section(body, "Full screen");
            toggle(scr, "Hide the system bar", "Also hides your screen's navigation bar (bottom or side). Swipe from the edge to see it for a moment",
                prefs.getBoolean("hide_navbar", false), new IntCb() { public void on(int i) {
                    prefs.edit().putBoolean("hide_navbar", i == 1).apply();
                    noImmersive = false; stormCount = 0;
                    immersive(); rebuild(); showSettings(settingsCat);
                }});
        }
        LinearLayout isl = section(body, "Faith Companion");
        String curMode = Faith.mode(prefs);
        int mIdx = 0;
        for (int i = 0; i < Faith.MODE_KEYS.length; i++) if (Faith.MODE_KEYS[i].equals(curMode)) mIdx = i;
        choice(isl, "Faith Companion", "Prayer/devotion schedules, sacred calendars, direction compass, travel prayer, and live radio",
            Faith.MODE_NAMES, mIdx, new IntCb() { public void on(int i) {
                String mk = Faith.MODE_KEYS[i];
                prefs.edit().putString("companion_mode", mk).putBoolean("islamic_on", !Faith.OFF.equals(mk)).apply();
                rebuild(); showSettings(settingsCat);
            }});
        if (Faith.isEnabled(prefs)) {
            row(isl, "Companion settings", "Countdown placement, calculation options, compass, and radio", null,
                new Runnable() { public void run() { showSettings(C_ISLAMIC); } });
        }
    }

    private void catConnection(LinearLayout body) {
        LinearLayout c = section(body, "Phone");
        String chosen = prefs.getString("conn_app", null);
        row(c, "How to connect the phone", "The app that opens when connecting via USB", chosen != null ? labelOf(chosen) : "Ask",
            new Runnable() { public void run() { chooseConnection(null); } });
        row(c, "Android Auto app", "Orange button on the center card", appLabel("aa", "Automatic"),
            new Runnable() { public void run() { pickFor("aa", "Android Auto"); } });
        row(c, "CarPlay app", "Needs a screen with CarPlay or an adapter", appLabel("carplay", carPlayApp() != null ? labelOf(carPlayApp()) : "None"),
            new Runnable() { public void run() { pickFor("carplay", "CarPlay"); } });
        LinearLayout hl = section(body, "Help");
        row(hl, "The phone says “No installed apps work…”", "How to stop EasyConnection from grabbing the USB", null,
            new Runnable() { public void run() { usbHelp(); } });
    }

    /** Barra de apps: cómo se ve la barra, qué abre cada botón y el cajón. */
    private void catDock(LinearLayout body) {
        LinearLayout lay = section(body, "Bar layout");
        segmented(lay, "Button bar", "Side: buttons go on the side and everything looks bigger on short screens like 1280×480. Hidden: the Apps button goes at the top", new String[]{"Normal", "Compact", "Side", "Hidden"},
            noDock ? 3 : sideDock ? 2 : compactDock ? 1 : 0, new IntCb() { public void on(int i) {
                prefs.edit().putString("dock_mode", i == 3 ? "none" : i == 2 ? "side" : i == 1 ? "compact" : "normal").apply(); rebuild();
            }});
        if (!noDock) {
            if (sideDock) {
                String rs = prefs.getString("rail_side", "auto");
                segmented(lay, "Side bar position", "Automatic: on the player's side", new String[]{"Automatic", "Left", "Right"},
                    "left".equals(rs) ? 1 : "right".equals(rs) ? 2 : 0, new IntCb() { public void on(int i) {
                        prefs.edit().putString("rail_side", i == 1 ? "left" : i == 2 ? "right" : "auto").apply(); rebuild();
                    }});
            }
            toggle(lay, "Button names", "Under each icon in the bar", dockLabels, new IntCb() { public void on(int i) {
                prefs.edit().putBoolean("dock_labels", i == 1).apply(); rebuild();
            }});
            final String[] counts = {"4", "5", "6", "7", "8", "9", "10"};
            choice(lay, "Number of buttons", "\"Apps\" always stays last", counts, dockCount - 4, new IntCb() { public void on(int i) {
                prefs.edit().putInt("dock_count", i + 4).apply(); rebuild(); showSettings(settingsCat);
            }});
            segmented(lay, "Icon size", null, new String[]{"Small", "Normal", "Large"}, prefs.getInt("dock_icon_size", 1), new IntCb() { public void on(int i) {
                prefs.edit().putInt("dock_icon_size", i).apply(); rebuild(); showSettings(settingsCat);
            }});
            LinearLayout c = section(body, "Buttons (press and hold them on the home screen to change them)");
        for (int i = 0; i < dockCount; i++) {
            final int idx = i;
            String t = dockTarget(i);
            String what = t.startsWith("app:") ? "App: " + labelOf(t.substring(4)) : "Function: " + ("web".equals(t.substring(3)) ? "Web browser" : dockFn(t.substring(3))[1]);
            row(c, "Button " + (i + 1) + " · " + dockName(i), what, null, new Runnable() { public void run() {
                dockMenu(idx, new Runnable() { public void run() { if (settingsView != null) showSettings(settingsCat); } });
            }});
        }
        row(c, "Review all buttons", "Quick list of what each one opens, like in the setup wizard", null, new Runnable() { public void run() {
            reviewShortcuts(new Runnable() { public void run() { if (settingsView != null) showSettings(settingsCat); } });
        }});
        }
        LinearLayout fa = section(body, "App for each function");
        String[][] items = {{"radio", "Radio"}, {"bt", "Bluetooth"}, {"cam", "Camera"}, {"web", "Web browser"}, {"files", "Files"}};
        for (final String[] it : items) {
            row(fa, it[1], null, "web".equals(it[0]) ? appLabel(it[0], "Automatic") : shortcutLabel(it[0]), new Runnable() { public void run() { pickFor(it[0], it[1]); } });
        }
        row(fa, "Bluetooth music", "The app that plays Bluetooth audio (used to switch the sound)", shortcutLabel("btaudio"), new Runnable() { public void run() { pickFor("btaudio", "Bluetooth music"); } });
        LinearLayout dw = section(body, "App drawer");
        int nh = hiddenApps().size();
        row(dw, "Hidden apps", "Not shown in the drawer, but still installed and available for the buttons", nh == 0 ? I18n.t("None") : String.valueOf(nh),
            new Runnable() { public void run() { manageHidden(new Runnable() { public void run() { if (settingsView != null) showSettings(settingsCat); } }); } });
        LinearLayout r = section(body, "Reset");
        row(r, "Reset shortcuts", "The bar goes back to default and factory apps are searched again", null, new Runnable() { public void run() {
            SharedPreferences.Editor e = prefs.edit();
            for (String k : new String[]{"radio", "bt", "cam", "files", "settings", "aa", "web", "carplay", "music_app", "nav_app"}) e.remove(k);
            for (int i = 0; i < 10; i++) e.remove("dock_" + i).remove("dock_" + i + "_name");
            e.apply();
            toast("Shortcuts reset");
            refreshStates();
            rebuild();
            showSettings(settingsCat);
        }});
    }

    private void catMapWeather(LinearLayout body) {
        LinearLayout w = section(body, "Weather");
        toggle(w, "Show the weather", "At the top, next to the greeting (needs internet)", prefs.getBoolean("weather_on", true), new IntCb() { public void on(int i) {
            prefs.edit().putBoolean("weather_on", i == 1).apply(); refreshWeatherNow(); showSettings(settingsCat);
        }});
        segmented(w, "Unit", null, new String[]{"°C", "°F"}, "F".equals(prefs.getString("temp_unit", "C")) ? 1 : 0, new IntCb() { public void on(int i) {
            prefs.edit().putString("temp_unit", i == 1 ? "F" : "C").apply(); refreshWeatherNow(); showSettings(settingsCat);
        }});
        String manual = prefs.getString("city_manual", "");
        row(w, "City", "Empty = automatic via GPS", manual.length() > 0 ? manual : (weatherNow != null && weatherNow.city != null ? weatherNow.city + " (GPS)" : "Automatic"),
            edit("city_manual", "City (empty = automatic via GPS)", ""));
        LinearLayout mo = section(body, "Map");
        LinearLayout ml = mo, nv = mo;
        segmented(mo, "Map points", "Direction of travel: turns with the car while you drive", new String[]{"North up", "Direction of travel"},
            prefs.getBoolean("map_heading", false) ? 1 : 0, new IntCb() { public void on(int i) {
                prefs.edit().putBoolean("map_heading", i == 1).apply(); LiveMapView.headingUp = i == 1;
                if (liveMap != null) liveMap.invalidate(); showSettings(settingsCat);
            }});
        toggle(ml, "Live map", "Turn it off if the screen is slow: a decorative map stays and the speedometer keeps working", prefs.getBoolean("map_live", true), new IntCb() { public void on(int i) {
            prefs.edit().putBoolean("map_live", i == 1).apply(); rebuild(); showSettings(settingsCat);
        }});
        row(nv, "Preferred navigation app", "Opens with the map button (Waze, Maps, OsmAnd… or built-in on map)", autoLabel("nav_app", NAV_PKGS, "Tap to choose"),
            new Runnable() { public void run() { pickFor("nav_app", "Navigation"); } });
        toggle(nv, "Navigation voice", "Spoken turn-by-turn directions during the trip", prefs.getBoolean("nav_voice", true), new IntCb() { public void on(int i) {
            prefs.edit().putBoolean("nav_voice", i == 1).apply(); showSettings(settingsCat);
        }});
        toggle(nv, "Live traffic", "Shows road congestion on the map and avoids jams (uses free TomTom key)", prefs.getBoolean("map_traffic", false), new IntCb() { public void on(int i) {
            prefs.edit().putBoolean("map_traffic", i == 1).apply();
            LiveMapView.clearTrafficCache();
            if (liveMap != null) liveMap.invalidate();
            showSettings(settingsCat);
        }});
        String ttKey = prefs.getString("tomtom_key", "").trim();
        row(nv, "Free TomTom key", "For live traffic layers and traffic-aware routes (free sign-up at developer.tomtom.com)",
            ttKey.length() > 0 ? "Set" : "None",
            edit("tomtom_key", "Free TomTom API key", ""));
        LinearLayout m = mo;
        segmented(m, "Map brightness", "Dark mode only", new String[]{"Low", "Medium", "High"}, prefs.getInt("map_bright", 1), new IntCb() { public void on(int i) {
            prefs.edit().putInt("map_bright", i).apply(); rebuild();
        }});
        LinearLayout nvp = section(body, "Navigation & alerts");
        toggle(nvp, "Avoid tolls", "Try to avoid toll roads when routing", prefs.getBoolean("nav_avoid_tolls", false), new IntCb() { public void on(int i) {
            prefs.edit().putBoolean("nav_avoid_tolls", i == 1).apply(); showSettings(settingsCat);
        }});
        toggle(nvp, "Avoid highways", "Try to avoid motorways or freeways", prefs.getBoolean("nav_avoid_motorways", false), new IntCb() { public void on(int i) {
            prefs.edit().putBoolean("nav_avoid_motorways", i == 1).apply(); showSettings(settingsCat);
        }});
        toggle(nvp, "Alternative routes", "Show 2 or 3 route options before starting", prefs.getBoolean("nav_alternatives", true), new IntCb() { public void on(int i) {
            prefs.edit().putBoolean("nav_alternatives", i == 1).apply(); showSettings(settingsCat);
        }});
        toggle(nvp, "Show arrival time", "Show estimated arrival clock time instead of remaining duration", prefs.getBoolean("nav_eta_clock", false), new IntCb() { public void on(int i) {
            prefs.edit().putBoolean("nav_eta_clock", i == 1).apply(); updateNavHud(); showSettings(settingsCat);
        }});
        toggle(nvp, "Route incidents", "Check closures or accidents once when routing (TomTom)", prefs.getBoolean("nav_incidents", true), new IntCb() { public void on(int i) {
            prefs.edit().putBoolean("nav_incidents", i == 1).apply(); showSettings(settingsCat);
        }});
        boolean spdOn = prefs.getBoolean("nav_speed_alert", true);
        toggle(nvp, "Speed limit & alert", "Show speed limit sign on the map and alert when exceeding it", spdOn, new IntCb() { public void on(int i) {
            prefs.edit().putBoolean("nav_speed_alert", i == 1).apply(); updateNavHud(); showSettings(settingsCat);
        }});
        if (spdOn) {
            final int[] tols = {5, 8, 15};
            int curTol = prefs.getInt("nav_speed_tol", 8);
            int selTol = curTol <= 5 ? 0 : curTol >= 15 ? 2 : 1;
            String[] tolLbl = useMph() ? new String[]{"+3 mph", "+5 mph", "+10 mph"} : new String[]{"+5 km/h", "+8 km/h", "+15 km/h"};
            segmented(nvp, "Overspeed threshold", "Margin above speed limit before triggering alert", tolLbl, selTol, new IntCb() { public void on(int i) {
                prefs.edit().putInt("nav_speed_tol", tols[i]).apply(); showSettings(settingsCat);
            }});
            toggle(nvp, "Speeding alert sound", "Play a beep when exceeding the threshold", prefs.getBoolean("nav_speed_sound", true), new IntCb() { public void on(int i) {
                prefs.edit().putBoolean("nav_speed_sound", i == 1).apply(); showSettings(settingsCat);
            }});
        }
        toggle(nvp, "Offline speed camera alerts", "Alert when approaching speed cameras in the local .map file", prefs.getBoolean("nav_speed_cams", true), new IntCb() { public void on(int i) {
            prefs.edit().putBoolean("nav_speed_cams", i == 1).apply(); updateNavHud(); showSettings(settingsCat);
        }});
        LinearLayout off = section(body, "Offline map");
        LiveMapView.loadFile(this);
        String mf = prefs.getString("map_file", "");
        row(off, "Map file", "A .map file (e.g. colombia.map) in the screen's storage or on a USB drive: the map works without internet",
            mf.length() == 0 ? "None" : LiveMapView.fileMap != null ? new File(mf).getName() : "Error",
            new Runnable() { public void run() { pickMapFile(); } });
        if (mf.length() > 0) {
            row(off, LiveMapView.fileMap != null ? LiveMapView.fileMap.describe() : I18n.t("Couldn't open: " + LiveMapView.fileErr),
                "Tap to stop using or delete it", null, new Runnable() { public void run() { mapFileOptions(); } });
        }
        row(off, "Download a map", "Choose your country: it downloads free from OpenStreetMap (mapsforge) and works without internet", null,
            new Runnable() { public void run() {
                if (MapDownload.running || MapDownload.paused(Main.this)) downloadOptions(); else chooseMapToDownload("");
            }});
        dlStatusTv = tv("", 13, RED, true);
        dlStatusTv.setPadding((int) (18 * s), (int) (4 * s), (int) (18 * s), (int) (12 * s));
        off.addView(dlStatusTv);
        refreshDownloadStatus();
        row(off, "Where do I get the map?", "Free OpenStreetMap maps by country", null, new Runnable() { public void run() { mapHowTo(); } });
        m = section(body, "Advanced");
        row(m, "Map diagnostics", "Sources tried and errors", null, new Runnable() { public void run() {
            new TB(Main.this, dlg()).setTitle("Map diagnostics")
                .setMessage(mapDiag()).setPositiveButton("OK", null).show();
        }});
        row(m, "Map source (advanced)", "Custom URL with {z}/{x}/{y}", prefs.getString("map_url", "").length() > 0 ? "Custom" : "Automatic",
            edit("map_url", "Tile URL {z}/{x}/{y} (empty = automatic)", ""));
        row(m, "Custom traffic layer (advanced)", "Transparent traffic tile URL with {z}/{x}/{y}", prefs.getString("traffic_url", "").trim().length() > 0 ? "Custom" : "Automatic",
            edit("traffic_url", "Traffic layer URL {z}/{x}/{y} (empty = automatic)", ""));
        row(m, "OSRM routing server (advanced)", "Custom OSRM-compatible URL (empty = automatic)",
            prefs.getString("nav_route_url", "").trim().length() > 0 ? "Custom" : "Automatic",
            edit("nav_route_url", "OSRM server URL (empty = automatic)", ""));
        toggle(m, "TLS compatibility for routing", "For older head units where HTTPS routing or search fails",
            prefs.getBoolean("nav_tls_compat", false), new IntCb() { public void on(int i) {
                prefs.edit().putBoolean("nav_tls_compat", i == 1).apply(); showSettings(settingsCat);
            }});
    }

    private TextView dlStatusTv;
    private final Runnable dlTicker = new Runnable() { public void run() { refreshDownloadStatus(); } };

    /** Muestra el avance de la descarga debajo de «Descargar un mapa» (se actualiza cada segundo). */
    private void refreshDownloadStatus() {
        h.removeCallbacks(dlTicker);
        if (dlStatusTv == null || settingsView == null || dlStatusTv.getParent() == null) return;
        String st = MapDownload.status(this);
        dlStatusTv.setText(st == null ? "" : st);
        dlStatusTv.setVisibility(st == null ? View.GONE : View.VISIBLE);
        if (MapDownload.running) h.postDelayed(dlTicker, 1000);
    }

    /** Lista de continentes / países del servidor de mapas. */
    private boolean askedWrite;

    private void chooseMapToDownload(final String folder) {
        // Android 6–9: permiso para guardar en Download/StradaOS (se pide una sola vez). Android 10+ no lo tiene para
        // StradaOS: el mapa va a la carpeta propia de la app, sin pedir nada.
        if (folder.length() == 0 && SDK >= 23 && SDK <= 28 && !askedWrite
                && checkSelfPermission(android.Manifest.permission.WRITE_EXTERNAL_STORAGE) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            askedWrite = true;
            requestPermissions(new String[]{android.Manifest.permission.WRITE_EXTERNAL_STORAGE}, REQ_STORAGE_W);
            return;
        }
        toast("Loading the list of maps…");
        new Thread(new Runnable() { public void run() {
            Net.init(Main.this);
            java.util.List<MapDownload.Entry> list = null;
            String err = null;
            try { list = MapDownload.list(folder); } catch (Throwable e) { err = e instanceof java.net.UnknownHostException ? I18n.t("no internet") : String.valueOf(e.getMessage()); }
            final java.util.List<MapDownload.Entry> fl = list;
            final String fe = err;
            h.post(new Runnable() { public void run() {
                if (isFinishing()) return;
                if (fl == null) {
                    new TB(Main.this, dlg()).setTitle("Couldn't load the list of maps")
                        .setMessage(fe + "\n\n" + I18n.t("Check your internet connection and try again."))
                        .setPositiveButton("OK", null).show();
                    return;
                }
                showMapList(folder, fl);
            }});
        }}).start();
    }

    private void showMapList(final String folder, final java.util.List<MapDownload.Entry> list) {
        String[] items = new String[list.size()];
        java.text.DateFormat df = I18n.latin(java.text.DateFormat.getDateInstance(java.text.DateFormat.SHORT, I18n.loc));
        for (int i = 0; i < items.length; i++) {
            MapDownload.Entry e = list.get(i);
            if (e.dir) items[i] = e.name + (folder.length() > 0 ? "  ·  " + I18n.t("by region") : "") + "  ›";
            else {
                String date = e.date;
                try { date = df.format(new SimpleDateFormat("yyyy-MM-dd", Locale.US).parse(e.date)); } catch (Throwable ignored) { }
                items[i] = e.name + "  ·  " + MapDownload.mb(e.size) + "  ·  " + date;
            }
        }
        android.app.AlertDialog.Builder b = new TB(this, dlg()).setTitle(folder.length() == 0 ? "Choose the continent" : "Choose the map")
            .setItems(items, new DialogInterface.OnClickListener() { public void onClick(DialogInterface d, int w) {
                MapDownload.Entry e = list.get(w);
                if (e.dir) chooseMapToDownload(e.path); else confirmDownload(e);
            }});
        b.setNegativeButton("Cancel", null);
        b.show();
    }

    private void confirmDownload(final MapDownload.Entry e) {
        File dir = MapDownload.folder(this);
        long free = MapDownload.free(dir.getParentFile() != null && !dir.exists() ? dir.getParentFile() : dir);
        String where = dir.getAbsolutePath().replace(android.os.Environment.getExternalStorageDirectory().getAbsolutePath(), I18n.t("storage"));
        String msg = I18n.t("Size") + ": " + MapDownload.mb(e.size) + "\n" + I18n.t("Saved to") + ": " + where
            + (free >= 0 ? "\n" + I18n.t("Free space") + ": " + MapDownload.mb(free) : "")
            + "\n\n" + I18n.t("Uses data: best on WiFi or a generous plan. You can keep using the screen; if the signal drops or you turn it off, the download resumes later.");
        boolean noRoom = free >= 0 && free < e.size + 20L * 1024 * 1024;
        android.app.AlertDialog.Builder b = new TB(this, dlg()).setTitle(I18n.t("Download") + " " + e.name).setMessage(noRoom ? msg + "\n\n⚠ " + I18n.t("There isn't enough free storage.") : msg)
            .setNegativeButton("Cancel", null);
        if (!noRoom) b.setPositiveButton("Download", new DialogInterface.OnClickListener() { public void onClick(DialogInterface d, int w) {
            prefs.edit().putBoolean("map_dl_user_paused", false).apply();
            MapDownload.start(Main.this, e.path, e.name);
            toast("Downloading the map… you can keep using the screen");
            refreshDownloadStatus();
        }});
        b.show();
    }

    /** Descarga en curso o en pausa: pausar, continuar o cancelar. */
    private void downloadOptions() {
        final boolean run = MapDownload.running;
        android.app.AlertDialog.Builder b = new TB(this, dlg()).setTitle(run ? "Download in progress" : "Download paused").setMessage(MapDownload.status(this));
        if (run) b.setPositiveButton("Pause", new DialogInterface.OnClickListener() { public void onClick(DialogInterface d, int w) {
            prefs.edit().putBoolean("map_dl_user_paused", true).apply();
            MapDownload.stop(false);
        }});
        else b.setPositiveButton("Resume", new DialogInterface.OnClickListener() { public void onClick(DialogInterface d, int w) {
            prefs.edit().putBoolean("map_dl_user_paused", false).apply();
            MapDownload.resume(Main.this);
            refreshDownloadStatus();
        }});
        b.setNeutralButton("Cancel download", new DialogInterface.OnClickListener() { public void onClick(DialogInterface d, int w) {
            if (MapDownload.running) MapDownload.stop(true);
            else {
                String dest = prefs.getString("map_dl_dest", "");
                if (dest.length() > 0) new File(dest + ".part").delete();
                prefs.edit().remove("map_dl_path").remove("map_dl_name").remove("map_dl_dest").remove("map_dl_etag").remove("map_dl_total").apply();
                MapDownload.error = null;
            }
            toast("Download canceled");
            if (settingsView != null) { rebuild(); showSettings(settingsCat); }
        }});
        b.setNegativeButton("Close", null);
        b.show();
    }

    /** Mapa en uso: dejar de usarlo o, si lo descargó StradaOS, borrarlo. */
    private void mapFileOptions() {
        final File f = new File(prefs.getString("map_file", ""));
        File dir = MapDownload.folder(this);
        boolean ours = f.getParentFile() != null && f.getParentFile().equals(dir);
        android.app.AlertDialog.Builder b = new TB(this, dlg()).setTitle(f.getName())
            .setMessage(ours ? "Crux downloaded this map. You can stop using it or delete it to free up space." : "You can stop using this map (the file isn't deleted).")
            .setPositiveButton("Stop using it", new DialogInterface.OnClickListener() { public void onClick(DialogInterface d, int w) {
                prefs.edit().remove("map_file").apply();
                LiveMapView.loadFile(Main.this);
                toast("Offline map removed");
                rebuild(); showSettings(settingsCat);
            }})
            .setNegativeButton("Cancel", null);
        if (ours) b.setNeutralButton("Delete the file", new DialogInterface.OnClickListener() { public void onClick(DialogInterface d, int w) {
            prefs.edit().remove("map_file").apply();
            LiveMapView.loadFile(Main.this);
            f.delete();
            toast("Map deleted");
            rebuild(); showSettings(settingsCat);
        }});
        b.show();
    }

    /** Fin de una descarga (correcta o con error). */
    private void onMapDownloadFinished() {
        if (MapDownload.error != null) {
            toast(I18n.t("Download paused") + ": " + MapDownload.error);
        } else if (MapDownload.finishedOk && LiveMapView.fileMap != null) {
            MapDownload.finishedOk = false;
            toast("Map downloaded and ready: " + LiveMapView.fileMap.file.getName());
            rebuild();
            if (settingsView != null) showSettings(settingsCat);
            return;
        }
        refreshDownloadStatus();
    }

    /** Ayuda: de dónde bajar un mapa .map y dónde ponerlo. */
    private void mapHowTo() {
        new TB(this, dlg()).setTitle("Offline map")
            .setMessage("1. On a computer or phone, download your country map (mapsforge format, free):\ndownload.mapsforge.org/maps/v5\n\n2. Copy it to a USB drive or the head unit's Download folder.\n\n3. In Settings → Map & weather → Offline map, tap \"Map file\" and pick it.\n\nThe map is used on the home screen even when online. To update it, download a new one and replace the file.")
            .setPositiveButton("OK", null).show();
    }

    private static final int REQ_STORAGE = 79, REQ_STORAGE_W = 80;

    /** Busca archivos .map en la memoria y en las USB, y deja elegir uno. */
    private void pickMapFile() {
        if (SDK >= 23 && checkSelfPermission(android.Manifest.permission.READ_EXTERNAL_STORAGE) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{android.Manifest.permission.READ_EXTERNAL_STORAGE}, REQ_STORAGE);
            return;
        }
        toast("Looking for maps…");
        new Thread(new Runnable() { public void run() {
            final java.util.List<File> found = findMapFiles();
            h.post(new Runnable() { public void run() { showMapFiles(found); } });
        }}).start();
    }

    private void showMapFiles(final java.util.List<File> found) {
        if (isFinishing()) return;
        if (found.isEmpty()) {
            new TB(this, dlg()).setTitle("No map found")
                .setMessage("There are no .map files in the screen's storage or on connected USB drives. Tap “How to get it” to see where to download one.")
                .setPositiveButton("How to get it", new DialogInterface.OnClickListener() { public void onClick(DialogInterface d, int w) { mapHowTo(); } })
                .setNegativeButton("Close", null).show();
            return;
        }
        String[] items = new String[found.size()];
        for (int i = 0; i < items.length; i++) {
            File f = found.get(i);
            items[i] = f.getName() + "  ·  " + (f.length() / (1024 * 1024)) + " MB\n" + f.getParent();
        }
        new TB(this, dlg()).setTitle("Choose the map")
            .setItems(items, new DialogInterface.OnClickListener() { public void onClick(DialogInterface d, int w) {
                File f = found.get(w);
                prefs.edit().putString("map_file", f.getAbsolutePath()).apply();
                LiveMapView.loadFile(Main.this);
                if (LiveMapView.fileMap == null) {
                    prefs.edit().remove("map_file").apply();
                    new TB(Main.this, dlg()).setTitle("This file can't be used")
                        .setMessage(LiveMapView.fileErr + "\n\n" + I18n.t("It must be a mapsforge map (.map), copied completely."))
                        .setPositiveButton("OK", null).show();
                    return;
                }
                toast("Offline map ready: " + f.getName());
                rebuild();
                if (settingsView != null) showSettings(settingsCat);
            }})
            .setNegativeButton("Cancel", null).show();
    }

    /** Archivos .map de más de 1 MB en la memoria interna, tarjetas y USB (hasta 4 carpetas de profundidad). */
    private java.util.List<File> findMapFiles() {
        java.util.LinkedHashSet<String> roots = new java.util.LinkedHashSet<String>();
        roots.add(android.os.Environment.getExternalStorageDirectory().getAbsolutePath());
        String sec = System.getenv("SECONDARY_STORAGE");
        if (sec != null) for (String r : sec.split(":")) if (r.length() > 0) roots.add(r);
        roots.add("/storage");
        roots.add("/mnt");
        java.util.ArrayList<File> out = new java.util.ArrayList<File>();
        java.util.HashSet<String> seen = new java.util.HashSet<String>();
        int[] budget = {4000};
        for (String r : roots) scanMaps(new File(r), 0, out, seen, budget);
        java.util.Collections.sort(out, new java.util.Comparator<File>() {
            public int compare(File a, File b) { return a.getName().compareToIgnoreCase(b.getName()); }
        });
        return out;
    }

    private void scanMaps(File d, int depth, java.util.List<File> out, java.util.Set<String> seen, int[] budget) {
        if (depth > 4 || budget[0]-- <= 0) return;
        String canon;
        try { canon = d.getCanonicalPath(); } catch (Throwable e) { return; }
        if (!seen.add(canon)) return;
        File[] fs;
        try { fs = d.listFiles(); } catch (Throwable e) { return; }
        if (fs == null) return;
        for (File f : fs) {
            String n = f.getName();
            if (n.startsWith(".")) continue;
            if (f.isDirectory()) {
                if (n.equals("Android") || n.equals("obb") || n.equals("asec") || n.equals("secure") || n.equals("runtime")) continue;
                scanMaps(f, depth + 1, out, seen, budget);
            } else if (n.toLowerCase(java.util.Locale.US).endsWith(".map") && f.length() > 1024 * 1024) {
                String c;
                try { c = f.getCanonicalPath(); } catch (Throwable e) { c = f.getAbsolutePath(); }
                if (seen.add(c)) out.add(f);
            }
        }
    }

    private void catMusic(LinearLayout body) {
        LinearLayout ma = section(body, "Music app");
        row(ma, "Preferred music app", "Opens when you tap the player on the home screen", autoLabel("music_app", MUSIC_PKGS, "Tap to choose"),
            new Runnable() { public void run() { pickFor("music_app", "Music"); } });
        LinearLayout c = section(body, "Now playing");
        row(c, "Android Auto album art", "Reads the Open Headunit notification (accessibility)", NotifArt.running ? "On" : "Off",
            new Runnable() { public void run() { openAccessibility(); } });
        if (SDK >= 18) row(c, "Music from any app", "Android 5+: notification access", MediaListener.connected ? "On" : "Off",
            new Runnable() { public void run() {
                try { startActivity(new Intent("android.settings.ACTION_NOTIFICATION_LISTENER_SETTINGS").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); }
                catch (Throwable e) { toast("Couldn't open the setting"); }
            }});
        row(c, "Player diagnostics", "Active source, notification reader and Bluetooth", null, new Runnable() { public void run() { showPlayerDiag(); } });
        LinearLayout b = section(body, "Bluetooth audio");
        row(b, "Bluetooth music cuts out or doesn't show?", "What to do in each case", null, new Runnable() { public void run() { btHelp(); } });
        toggle(b, "Back to Bluetooth when Android Auto disconnects", "When the cable is unplugged, briefly opens the Bluetooth music app so the sound keeps playing over Bluetooth",
            prefs.getBoolean("aa_off_bt", true), new IntCb() { public void on(int i) {
                prefs.edit().putBoolean("aa_off_bt", i == 1).apply(); showSettings(settingsCat);
            }});
        if (clwBt) {
            row(b, "Listen to Bluetooth", "On this screen, tap ▶ on the home screen: Crux switches the sound to Bluetooth (for example, coming from the radio)", null, null);
            toggle(b, "Switch to Bluetooth when you press play on the phone (beta)", "Briefly opens “Bluetooth audio” and comes back. Some screens don't detect play from the phone",
                prefs.getBoolean("bt_auto3", false), new IntCb() { public void on(int i) {
                    prefs.edit().putBoolean("bt_auto3", i == 1).apply(); showSettings(settingsCat);
                }});
            row(b, "Try now", "Briefly opens “Bluetooth audio” and returns home", null,
                new Runnable() { public void run() { closeSettings(); openBtAudioApp(true); } });
        } else {
            toggle(b, "Open the Bluetooth music app when the phone connects", "For screens that only play Bluetooth with their app open: opens it for a moment and returns home",
                prefs.getBoolean("bt_open_connect", false), new IntCb() { public void on(int i) {
                    prefs.edit().putBoolean("bt_open_connect", i == 1).apply(); showSettings(settingsCat);
                }});
            ComponentName cn = btMusicApp();
            row(b, "Bluetooth music app", "The one that plays Bluetooth on this screen",
                cn != null ? labelOf(cn.flattenToString()) : "Not found",
                new Runnable() { public void run() { pickFor("btaudio", "Bluetooth music"); } });
            segmented(b, "Time before returning home", "Raise it if the audio cuts out when returning", new String[]{"1,5 s", "2,5 s", "4 s"},
                prefs.getInt("bt_return_ms", 2500) <= 1500 ? 0 : prefs.getInt("bt_return_ms", 2500) >= 4000 ? 2 : 1, new IntCb() { public void on(int i) {
                    prefs.edit().putInt("bt_return_ms", i == 0 ? 1500 : i == 2 ? 4000 : 2500).apply(); showSettings(settingsCat);
                }});
            row(b, "Try now", "Opens the Bluetooth music app and returns home", null,
                new Runnable() { public void run() { closeSettings(); openBtAudioApp(true); } });
        }
        LinearLayout a = section(body, "Advanced");
        row(a, "Extra music broadcasts", "Broadcast names from other head units", prefs.getString("extra_actions", "").length() > 0 ? "Set" : "None",
            edit("extra_actions", "Extra broadcast actions (comma separated)", ""));
    }

    private void catSystem(LinearLayout body) {
        LinearLayout lg = section(body, "Language");
        String lpref = I18n.pref(prefs);
        int li = java.util.Arrays.asList(I18n.CODES).indexOf(lpref);
        row(lg, "Language", "Automatic: the system's language", li >= 0 ? I18n.NAMES[li] : I18n.t("Automatic"), new Runnable() { public void run() {
            final String[] opts = new String[I18n.NAMES.length + 1];
            opts[0] = I18n.t("Automatic");
            System.arraycopy(I18n.NAMES, 0, opts, 1, I18n.NAMES.length);
            int sel = java.util.Arrays.asList(I18n.CODES).indexOf(I18n.pref(prefs)) + 1;
            new TB(Main.this, dlg()).raw()
                .setTitle(I18n.t("Language"))
                .setSingleChoiceItems(opts, sel, new DialogInterface.OnClickListener() { public void onClick(DialogInterface d, int w) {
                    d.dismiss();
                    setLanguage(w == 0 ? "auto" : I18n.CODES[w - 1]);
                    showSettings(settingsCat);
                }})
                .show();
        }});
        LinearLayout bk = section(body, "Backup");
        long lastBk = prefs.getLong("backup_last", 0);
        row(bk, "Save a backup", "Settings, maintenance, odometer and the vehicle photo in one file, on the screen or on a USB drive. Nothing is uploaded to the internet",
            lastBk > 0 ? I18n.sdf("d MMM, HH:mm").format(new Date(lastBk)) : null, new Runnable() { public void run() { backupSave(); } });
        row(bk, "Restore a backup", "Get everything back after resetting the screen, or move it to another screen", null, new Runnable() { public void run() { backupRestore(); } });
        toggle(bk, "Automatic backup", "Every time you change something, a backup is updated on the screen and on the connected USB drive", prefs.getBoolean("backup_auto", false), new IntCb() { public void on(int i) {
            prefs.edit().putBoolean("backup_auto", i == 1).apply();
            if (i == 1) { h.removeCallbacks(autoBackup); h.postDelayed(autoBackup, 500); }
            showSettings(settingsCat);
        }});
        LinearLayout hm = section(body, "At startup");
        final boolean def = isDefaultHome();
        row(hm, "Default launcher", "The one that shows at startup and when you tap Home", def ? "Crux ✓" : "Another · tap to change", new Runnable() { public void run() {
            if (isDefaultHome()) homeHelp(); else makeDefaultHome();
        }});
        toggle(hm, "Open Crux at startup", "For screens that always start on their factory menu (Android 4 to 9)", prefs.getBoolean("boot_open", false), new IntCb() { public void on(int i) {
            prefs.edit().putBoolean("boot_open", i == 1).apply(); showSettings(settingsCat);
        }});
        // 2.21 (rvilonen-spec, #15): abrir una app al encender (la radio, para que empiece a sonar) y volver al inicio
        String bootApp = prefs.getString("boot_app", "");
        row(hm, "Open an app at startup", "Crux opens it for a moment when it starts (for example the radio, so it starts playing) and returns home",
            bootApp.length() > 0 ? labelOf(bootApp) : I18n.t("None"), new Runnable() { public void run() {
                List<String[]> extra = new ArrayList<String[]>();
                extra.add(new String[]{"none", "None", null});
                pickApp("Open an app at startup", extra, null, true, new TargetCb() { public void on(String t) {
                    if (t.startsWith("app:")) prefs.edit().putString("boot_app", t.substring(4)).apply();
                    else prefs.edit().remove("boot_app").apply();
                    showSettings(settingsCat);
                }});
            }});
        // Salidas (issue #9): una pantalla Android 11 quedó atrapada en StradaOS tras elegirlo como launcher desde su
        // modo fábrica (toda app, incluso la ventana de desinstalar, se abría y volvía a StradaOS).
        LinearLayout out = section(body, "Exit Crux");
        row(out, "Open the factory launcher", "Leaves Crux without uninstalling it", null, new Runnable() { public void run() { openFactoryLauncher(); } });
        row(out, "Disable Crux", "If the screen got stuck on Crux: it turns itself off, with no Android pop-ups", null, new Runnable() { public void run() { confirmDisableSelf(); } });
        row(out, "Uninstall Crux", "Android asks for confirmation", null, new Runnable() { public void run() { uninstallSelf(); } });
        if (getPackageName().endsWith(".debug")) {
            LinearLayout sm = section(body, "Test version");
            choice(sm, "Simulate screen", "To try other sizes on a tablet or phone", new String[]{"Real", "1024×600", "1280×720", "1920×720", "2000×1200", "1280×480", "768×1024", "1080×1920"},
                prefs.getInt("sim_screen", 0), new IntCb() { public void on(int i) {
                    prefs.edit().putInt("sim_screen", i).apply(); rebuild(); showSettings(settingsCat);
                }});
        }
        LinearLayout c = section(body, "Head unit");
        row(c, "Head unit settings", "The screen's settings (the brand's own, if any)", null, new Runnable() { public void run() {
            openSystemSettings();
        }});
        row(c, "Setup wizard", "Name, vehicle, color and photo", null, new Runnable() { public void run() { closeSettings(); wizard(); } });
        LinearLayout k = section(body, "Compatibility");
        row(k, "What works on this screen", "Each feature, the Android version it needs and its status here", null, new Runnable() { public void run() { showCompat(); } });
        LinearLayout d = section(body, "Support");
        row(d, "Export diagnostics", "Saves information about the audio apps to internal storage", null, new Runnable() { public void run() { runDiag(); } });
    }

    // ───────────────────────── copia de seguridad (2.21) ─────────────────────────
    // Idea de ashoksoft (Reddit): su pantalla hay que restablecerla de fábrica cada tanto y perdía el cambio de aceite,
    // el seguro y los mantenimientos. Todo va a un archivo en la memoria de la pantalla o en una USB; nada a la nube.

    private static final int REQ_BACKUP_W = 81, REQ_BACKUP_R = 82, REQ_BACKUP_CREATE = 83, REQ_BACKUP_OPEN = 84;
    private boolean askedBackupRead;

    /** Selector de archivos de Android (4.4+), para guardar o abrir la copia en cualquier carpeta o memoria. */
    private Intent backupDocIntent(boolean create) {
        if (SDK < 19) return null;
        Intent i = new Intent(create ? "android.intent.action.CREATE_DOCUMENT" : "android.intent.action.OPEN_DOCUMENT");
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType(create ? "application/json" : "*/*");
        if (create) i.putExtra(Intent.EXTRA_TITLE, Backup.name());
        try { return getPackageManager().resolveActivity(i, 0) != null ? i : null; } catch (Throwable e) { return null; }
    }

    private void backupSave() {
        // Android 6 a 9: permiso para escribir en la memoria (en Android 10+ se usa el selector de archivos)
        if (SDK >= 23 && SDK <= 28 && checkSelfPermission(android.Manifest.permission.WRITE_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{android.Manifest.permission.WRITE_EXTERNAL_STORAGE}, REQ_BACKUP_W);
            return;
        }
        backupSave0();
    }

    private void backupSave0() {
        if (isFinishing()) return;
        final List<File> roots = new ArrayList<File>();
        final List<String> items = new ArrayList<String>();
        roots.add(Backup.primary());
        items.add(I18n.t("Screen storage") + "\n" + new File(Backup.primary(), "Crux").getAbsolutePath());
        for (File u : Backup.removable(this)) {
            roots.add(u);
            items.add(I18n.t("USB drive") + "  ·  " + u.getName() + "\n" + u.getAbsolutePath());
        }
        final Intent doc = backupDocIntent(true);
        if (doc != null) items.add(I18n.t("Choose another folder…"));
        if (items.size() == 1) { backupWrite(roots.get(0)); return; }
        new TB(this, dlg()).raw().wide()
            .setTitle(I18n.t("Where should the backup be saved?"))
            .setItems(items.toArray(new String[0]), new DialogInterface.OnClickListener() { public void onClick(DialogInterface d, int w) {
                if (w < roots.size()) backupWrite(roots.get(w));
                else try { startActivityForResult(doc, REQ_BACKUP_CREATE); } catch (Throwable e) { toast("Couldn't open the file picker"); }
            }})
            .setNegativeButton(I18n.t("Cancel"), null)
            .show();
    }

    private void backupWrite(final File root) {
        new Thread(new Runnable() { public void run() {
            File f = null;
            String err = null;
            try { f = Backup.save(Main.this, root, Backup.name(), Backup.build(Main.this)); }
            catch (Throwable e) { err = String.valueOf(e.getMessage() != null ? e.getMessage() : e); }
            final File ff = f;
            final String fe = err;
            h.post(new Runnable() { public void run() { backupSaved(ff != null ? ff.getAbsolutePath() : null, fe, root.equals(Backup.primary())); } });
        }}).start();
    }

    private void backupSaved(String where, String err, boolean onScreen) {
        if (isFinishing()) return;
        if (where == null) {
            new TB(this, dlg()).raw()
                .setTitle(I18n.t("Couldn't save the backup"))
                .setMessage(I18n.t("That storage didn't allow writing the file. Try another one or “Choose another folder…”.") + "\n\n" + err)
                .setPositiveButton("OK", null).show();
            return;
        }
        prefs.edit().putLong("backup_last", System.currentTimeMillis()).apply();
        new TB(this, dlg()).raw()
            .setTitle(I18n.t("Backup saved"))
            .setMessage(I18n.t("Saved to:") + "\n" + where + (onScreen
                ? "\n\n" + I18n.t("A factory reset of the screen can also erase its storage: keep another backup on a USB drive to be safe.")
                : ""))
            .setPositiveButton("OK", null).show();
        if (settingsView != null) showSettings(settingsCat);
    }

    /** Guardar o abrir la copia con el selector de archivos de Android. */
    private void backupDocument(final Uri uri, final boolean create) {
        new Thread(new Runnable() { public void run() {
            String text = null, err = null;
            try {
                if (create) Backup.write(getContentResolver().openOutputStream(uri), Backup.build(Main.this));
                else text = new String(Backup.readAll(getContentResolver().openInputStream(uri)), "UTF-8");
            } catch (Throwable e) { err = String.valueOf(e.getMessage() != null ? e.getMessage() : e); }
            final String ft = text, fe = err;
            h.post(new Runnable() { public void run() {
                if (isFinishing()) return;
                if (fe != null) {
                    new TB(Main.this, dlg()).raw().setTitle(I18n.t(create ? "Couldn't save the backup" : "Couldn't read the file"))
                        .setMessage(fe).setPositiveButton("OK", null).show();
                } else if (create) {
                    prefs.edit().putLong("backup_last", System.currentTimeMillis()).apply();
                    toast("Backup saved");
                    if (settingsView != null) showSettings(settingsCat);
                } else confirmRestore(ft);
            }});
        }}).start();
    }

    private void backupRestore() {
        if (SDK >= 23 && !askedBackupRead && checkSelfPermission(android.Manifest.permission.READ_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED) {
            askedBackupRead = true;
            requestPermissions(new String[]{android.Manifest.permission.READ_EXTERNAL_STORAGE}, REQ_BACKUP_R);
            return;
        }
        backupRestore0();
    }

    private void backupRestore0() {
        if (isFinishing()) return;
        toast("Looking for backups…");
        new Thread(new Runnable() { public void run() {
            final List<Backup.Info> found = Backup.find(Main.this);
            h.post(new Runnable() { public void run() { showBackups(found); } });
        }}).start();
    }

    private void showBackups(final List<Backup.Info> found) {
        if (isFinishing()) return;
        final Intent doc = backupDocIntent(false);
        if (found.isEmpty() && doc == null) {
            new TB(this, dlg())
                .setTitle("No backup found")
                .setMessage("There are no Crux backups in the screen's storage or on connected USB drives. The file is called “Crux-backup” and ends in .json.")
                .setPositiveButton("OK", null).show();
            return;
        }
        List<String> items = new ArrayList<String>();
        java.text.DateFormat df = I18n.sdf("d MMM yyyy, HH:mm");
        for (Backup.Info i : found) {
            items.add(df.format(new Date(i.created)) + "  ·  Crux " + i.version
                + (Backup.AUTO.equals(i.file.getName()) ? "  ·  " + I18n.t("automatic") : "") + "\n" + i.file.getParent());
        }
        if (doc != null) items.add(I18n.t("Browse for the file…"));
        new TB(this, dlg()).raw().wide()
            .setTitle(I18n.t(found.isEmpty() ? "No backup found" : "Choose the backup"))
            .setItems(items.toArray(new String[0]), new DialogInterface.OnClickListener() { public void onClick(DialogInterface d, int w) {
                if (w >= found.size()) {
                    try { startActivityForResult(doc, REQ_BACKUP_OPEN); } catch (Throwable e) { toast("Couldn't open the file picker"); }
                    return;
                }
                try { confirmRestore(new String(Backup.readAll(new java.io.FileInputStream(found.get(w).file)), "UTF-8")); }
                catch (Throwable e) { toast("Couldn't read the file"); }
            }})
            .setNegativeButton(I18n.t("Cancel"), null)
            .show();
    }

    private void confirmRestore(final String json) {
        Backup.Info i = json == null ? null : Backup.peek(json);
        if (i == null) {
            new TB(this, dlg()).setTitle("Couldn't restore")
                .setMessage("This file is not a Crux backup").setPositiveButton("OK", null).show();
            return;
        }
        String when = i.created > 0 ? I18n.sdf("d MMM yyyy, HH:mm").format(new Date(i.created)) : "—";
        String msg = I18n.t("Backup from") + " " + when + "  ·  Crux " + i.version
            + (i.device.length() > 0 ? "\n" + I18n.t("Screen:") + " " + i.device : "")
            + "\n" + I18n.t("Settings saved:") + " " + i.settings + (i.photo ? "  ·  " + I18n.t("with the vehicle photo") : "")
            + "\n\n" + I18n.t("All current Crux settings are replaced with the ones in the backup.");
        new TB(this, dlg()).raw()
            .setTitle(I18n.t("Restore this backup?"))
            .setMessage(msg)
            .setPositiveButton(I18n.t("Restore"), new DialogInterface.OnClickListener() { public void onClick(DialogInterface d, int w) {
                String err = Backup.apply(Main.this, json);
                if (err != null) {
                    new TB(Main.this, dlg()).setTitle("Couldn't restore").setMessage(err).setPositiveButton("OK", null).show();
                    return;
                }
                reloadAll();
                toast("Backup restored");
            }})
            .setNegativeButton(I18n.t("Cancel"), null)
            .show();
    }

    /** Después de restaurar: idioma, tema, color, odómetro y pantalla se vuelven a armar con lo restaurado. */
    private void reloadAll() {
        I18n.init(this, prefs);
        LiveMapView.headingUp = prefs.getBoolean("map_heading", false);
        applyTheme();
        applyAccent();
        try { lm.removeUpdates(odoListener); } catch (Throwable ignored) { }
        odoRunning = false;
        startOdo();
        weatherAt = 0;
        rebuild();
        maybeWeather();
    }

    /** Copia automática: se actualiza poco después de cada cambio (y cada media hora si solo avanzó el kilometraje). */
    private long backupDue;
    private final Runnable autoBackup = new Runnable() { public void run() {
        backupDue = 0;
        if (!prefs.getBoolean("backup_auto", false)) return;
        new Thread(new Runnable() { public void run() {
            if (Backup.auto(Main.this) > 0) prefs.edit().putLong("backup_last", System.currentTimeMillis()).apply();
        }}).start();
    }};
    private final SharedPreferences.OnSharedPreferenceChangeListener backupWatch = new SharedPreferences.OnSharedPreferenceChangeListener() {
        public void onSharedPreferenceChanged(SharedPreferences sp, String key) {
            if (key == null || Backup.skip(key) || !sp.getBoolean("backup_auto", false)) return;
            long delay = "odo_gps_m".equals(key) ? 30 * 60000L : 8000L, due = SystemClock.uptimeMillis() + delay;
            if (backupDue != 0 && backupDue <= due) return;   // ya hay una programada para antes
            backupDue = due;
            h.removeCallbacks(autoBackup);
            h.postDelayed(autoBackup, delay);
        }
    };

    // ───────────────────────── app al encender (2.21, #15) ─────────────────────────

    private static boolean bootAppDone;

    /**
     * Abre la app elegida un momento y vuelve al inicio. Solo al encender la pantalla (los primeros minutos desde
     * que arrancó Android): si StradaOS se reinicia más tarde (una actualización, un cierre) no se abre nada.
     */
    private void maybeBootApp() {
        if (bootAppDone) return;
        bootAppDone = true;
        if (SystemClock.elapsedRealtime() > 4 * 60000L) return;
        runBootApp(2000);
    }

    /**
     * Muchas pantallas no se apagan del todo con el carro: se duermen. Al despertar después de un buen rato
     * (el carro estuvo apagado) también cuenta como «encender», si StradaOS es lo que está a la vista.
     */
    private long screenOffAt;
    private final BroadcastReceiver screenReceiver = new BroadcastReceiver() {
        public void onReceive(Context c, Intent i) {
            String act = i != null ? i.getAction() : null;
            if (Intent.ACTION_POWER_DISCONNECTED.equals(act)) { flushTripPrefs(); saveParkedLocationNow(); return; }
            if (Intent.ACTION_SCREEN_OFF.equals(act)) { screenOffAt = SystemClock.elapsedRealtime(); flushTripPrefs(); saveParkedLocationNow(); return; }
            if (screenOffAt > 0 && SystemClock.elapsedRealtime() - screenOffAt > 5 * 60000L && hasWindowFocus()) runBootApp(1500);
            screenOffAt = 0;
        }
    };

    private void saveParkedLocationNow() {
        if (!Double.isNaN(wLat) && !Double.isNaN(wLon)) {
            Nav.saveParkedCar(this, wLat, wLon);
        }
    }

    private void runBootApp(long delay) {
        final String comp = prefs.getString("boot_app", "");
        if (comp.length() == 0 || !prefs.getBoolean("setup_done", false)) return;
        h.postDelayed(new Runnable() { public void run() {
            if (isFinishing()) return;
            final ComponentName cn = ComponentName.unflattenFromString(comp);
            if (cn == null || !launchComponent(cn)) return;
            h.postDelayed(new Runnable() { public void run() {
                // si el usuario ya abrió otra cosa, no se le quita
                String now = topPackage();
                if (now != null && !now.equals(cn.getPackageName()) && !now.equals(getPackageName())) return;
                try {
                    startActivity(new Intent(Main.this, Main.class)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_REORDER_TO_FRONT));
                } catch (Throwable ignored) { }
            }}, 3500);
        }}, delay);
    }

    /** Tabla de compatibilidad: qué función sirve desde qué Android o marca de pantalla, y cómo está aquí. */
    private void showCompat() {
        StringBuilder b = new StringBuilder();
        b.append(I18n.t("This screen:")).append(" Android ").append(android.os.Build.VERSION.RELEASE).append(" (API ").append(SDK).append(")")
         .append(" · ").append(android.os.Build.MANUFACTURER).append(" ").append(android.os.Build.MODEL).append("\n");
        if (!android.os.Build.VERSION.RELEASE.startsWith(androidName(SDK).split(" ")[0]))
            b.append(I18n.t("Note: the screen says Android " + android.os.Build.VERSION.RELEASE + ", but inside it's " + androidName(SDK) + ".")).append("\n");
        b.append("\n");
        compatLine(b, "Home, map, weather, speedometer", "Android 4.1+", true, null);
        compatLine(b, "Track and album art over Bluetooth", "Android 4.1+", true, clwBt ? "factory Bluetooth app detected" : "depends on the brand");
        compatLine(b, "Home ▶ button switches the sound to Bluetooth", "Clinkway / Autochips screens", clwBt, clwBt ? "works even coming from the radio" : "on other brands: “Open the Bluetooth music app when the phone connects”");
        compatLine(b, "Switch to Bluetooth when you press play on the phone (beta)", "Clinkway / Autochips screens", clwBt, clwBt ? (btAutoOn() ? "on" : "off; some screens don't detect play from the phone") : null);
        compatLine(b, "Android Auto album art (Open Headunit)", "Android 4.1+ · accessibility", true, NotifArt.running ? "on" : "accessibility not turned on yet");
        compatLine(b, "Music from any app (Spotify, YouTube…)", "Android 5+", SDK >= 21, SDK >= 21 ? (MediaListener.connected ? "on" : "notification access not granted yet") : "not available on " + androidName(SDK));
        compatLine(b, "Android Auto with Open Headunit", "Android 4.1+ · USB cable", true, installed(PKG_HUR) ? "Open Headunit installed" : "Open Headunit not installed yet");
        compatLine(b, "Screen's own Android Auto / CarPlay", "If the screen has it", nativeProjectionApp() != null, nativeProjectionApp() != null ? labelOf(nativeProjectionApp()) : "not detected");
        compatLine(b, "CarPlay", "Screen with CarPlay or USB adapter", carPlayApp() != null, carPlayApp() != null ? labelOf(carPlayApp()) : "not detected");
        compatLine(b, "Map with secure internet (TLS 1.2)", "Android 4.1+ (Crux enables it)", true, SDK < 20 ? "on Android 4.x only some map servers respond" : null);
        compatLine(b, "Install updates from the app", "Android 4.1+", true, SDK >= 26 ? "asks for “Install unknown apps” permission" : null);
        compatLine(b, "Wi-Fi and Bluetooth icons at the top", "Android 4.1+", true, clwBt ? "Bluetooth: phone status from the factory app; tap to open it" : null);
        compatLine(b, "Theme that follows the system dark mode", "Screens that switch it (e.g. with the headlights)", true,
            systemNight() ? "the system is in dark mode" : "the system is in light mode");
        compatLine(b, "Backup to a file (screen or USB)", "Android 4.1+", true, SDK >= 29 ? "on Android 10+ you choose the folder with the file picker" : null);
        compatLine(b, "Portrait layout", "Portrait screens (Tesla style)", true, vertical ? "in use" : "this screen is landscape");
        new TB(this, dlg()).diag().setTitle("Compatibility").setMessage(b.toString().trim()).setPositiveButton("OK", null).show();
    }

    private static void compatLine(StringBuilder b, String name, String needs, boolean ok, String note) {
        b.append(ok ? "✓ " : "✗ ").append(I18n.t(name)).append("\n     ").append(I18n.t("Requires:")).append(" ").append(I18n.t(needs));
        if (note != null) b.append("\n     ").append(I18n.t("Here:")).append(" ").append(I18n.t(note));
        b.append("\n\n");
    }

    static String androidName(int api) {
        String[] n = {"4.1", "4.2", "4.3", "4.4", "4.4W", "5.0", "5.1", "6.0", "7.0", "7.1", "8.0", "8.1", "9", "10", "11", "12", "12L", "13", "14", "15", "16", "17"};
        int i = api - 16;
        return i >= 0 && i < n.length ? "Android " + n[i] : "API " + api;
    }

    private void btHelp() {
        new TB(this, dlg())
            .setTitle("Bluetooth music")
            .setMessage("• Audio stops when leaving the Bluetooth app: exit with the Home button, not Back. Back closes the factory app and its audio.\n\n• No sound until you open the Bluetooth app: turn on \"Open the Bluetooth music app when the phone connects\" right here. It opens the app briefly and returns home.\n\n• Song doesn't appear on home screen (Android 5+): turn on \"Music from any app\" above and grant notification access to Crux.\n\n• Check in Settings → Shortcuts & apps that \"Bluetooth music\" points to your head unit's Bluetooth app.")
            .setPositiveButton("Got it", null)
            .show();
    }

    private void showGuardLog() {
        String t = Guard.read(this);
        if (t == null) { toast("No crashes logged"); return; }
        if (t.length() > 6000) t = "…" + t.substring(t.length() - 6000);
        // el registro es para quien desarrolla StradaOS: los avisos se guardan en español, sea cual sea el idioma elegido
        TextView v = tv(I18n.t("Technical log to send to the developer (saved in English).") + "\n\n" + t, 12, TEXT, false);
        v.setSingleLine(false);
        v.setTextIsSelectable(true);
        v.setPadding((int) (16 * s), (int) (8 * s), (int) (16 * s), (int) (8 * s));
        android.widget.ScrollView sv = new android.widget.ScrollView(this);
        sv.addView(v);
        new TB(this, dlg())
            .setTitle("Crash log")
            .setView(sv)
            .setPositiveButton("OK", null)
            .setNeutralButton("Clear", new DialogInterface.OnClickListener() { public void onClick(DialogInterface d, int w) {
                Guard.clear(Main.this); toast("Log cleared"); if (settingsView != null) showSettings(settingsCat); } })
            .show();
    }

    // ───────────────────────── Faith Companion ─────────────────────────

    private double[] prayerCoord() {
        if (!Double.isNaN(wLat) && !Double.isNaN(wLon)) return new double[]{wLat, wLon};
        return Prayer.savedCoord(prefs);
    }

    private void buildCompanionCard() {
        final FrameLayout card = card(carX, rowY, 300, cardH, CARD);
        carCard = card;
        carTv = null;
        chipTv = null;
        carGauge = null;
        oilValTv = null;
        oilBar = null;
        oilBarBg = null;
        oilLblTv = null;
        oilIc = null;

        double[] coord = prayerCoord();
        Faith.Snapshot s0 = Faith.snapshot(this, prefs, coord != null ? coord[0] : Double.NaN, coord != null ? coord[1] : Double.NaN);
        String mode = Faith.mode(prefs);
        boolean isIslam = Faith.ISLAM.equals(mode);

        float archH = Math.max(150f, cardH - 122f);
        if (isIslam) {
            afnonMihrab = new Prayer.MihrabView(this);
            afnonMihrab.setColors(RED, INNER);
            place(card, afnonMihrab, 10, 10, 280, archH);
        } else {
            afnonMihrab = null;
            View boxBg = new View(this);
            boxBg.setBackground(round(INNER, 16));
            place(card, boxBg, 10, 10, 280, archH);
        }

        LinearLayout archBox = new LinearLayout(this);
        archBox.setOrientation(LinearLayout.VERTICAL);
        archBox.setGravity(Gravity.CENTER);
        archBox.setPadding((int) (18 * s), (int) (16 * s), (int) (18 * s), (int) (10 * s));

        afnonBadgeTv = tv("", 10, Color.WHITE, true);
        afnonBadgeTv.setBackground(round(RED, 8));
        afnonBadgeTv.setPadding((int) (8 * s), (int) (2 * s), (int) (8 * s), (int) (2 * s));
        archBox.addView(afnonBadgeTv, new LinearLayout.LayoutParams(-2, -2));

        afnonPrayerTv = tv("", 17, SOFT, true);
        afnonPrayerTv.setGravity(Gravity.CENTER);
        afnonPrayerTv.setPadding(0, (int) (6 * s), 0, 0);
        archBox.addView(afnonPrayerTv);

        afnonCountdownTv = tv("--:--:--", 34, TEXT, true);
        afnonCountdownTv.setGravity(Gravity.CENTER);
        afnonCountdownTv.setPadding(0, (int) (2 * s), 0, (int) (2 * s));
        archBox.addView(afnonCountdownTv);

        afnonHijriTv = tv("", 12, MUTED, false);
        afnonHijriTv.setGravity(Gravity.CENTER);
        archBox.addView(afnonHijriTv);

        place(card, archBox, 10, 10, 280, archH);
        archBox.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { showCompanionDialog(); }
        });
        archBox.setOnLongClickListener(new View.OnLongClickListener() {
            public boolean onLongClick(View v) { showSettings(C_ISLAMIC); return true; }
        });

        // Strip: Direction compass / sacred summary (left) + GPS Speed (right)
        float stripY = 10 + archH + 8;
        LinearLayout qBox = new LinearLayout(this);
        qBox.setGravity(Gravity.CENTER_VERTICAL);
        qBox.setBackground(round(INNER, 12));
        qBox.setPadding((int) (8 * s), (int) (4 * s), (int) (8 * s), (int) (4 * s));
        afnonQiblaView = new Prayer.QiblaCompassView(this);
        qBox.addView(afnonQiblaView, new LinearLayout.LayoutParams((int) (36 * s), (int) (36 * s)));
        afnonQiblaTv = tv("", 11, TEXT, true);
        afnonQiblaTv.setSingleLine(false);
        afnonQiblaTv.setMaxLines(2);
        afnonQiblaTv.setPadding((int) (6 * s), 0, 0, 0);
        qBox.addView(afnonQiblaTv, new LinearLayout.LayoutParams(0, -2, 1));
        qBox.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { showCompanionDialog(); }
        });
        place(card, qBox, 10, stripY, carSpeed ? 168 : 280, 52);

        speedTv = null;
        if (carSpeed) {
            LinearLayout spBox = new LinearLayout(this);
            spBox.setOrientation(LinearLayout.VERTICAL);
            spBox.setGravity(Gravity.CENTER);
            spBox.setBackground(round(INNER, 12));
            spBox.setPadding((int) (6 * s), (int) (4 * s), (int) (6 * s), (int) (4 * s));
            afnonSpeedTv = tv("-- " + (useMph() ? "mph" : "km/h"), 13, TEXT, true);
            afnonSpeedTv.setGravity(Gravity.CENTER);
            spBox.addView(afnonSpeedTv);
            LinearLayout gRow = new LinearLayout(this);
            gRow.setGravity(Gravity.CENTER);
            gpsDot = new View(this);
            gpsDot.setBackground(round(MUTED, 4));
            gRow.addView(gpsDot, new LinearLayout.LayoutParams((int) (6 * s), (int) (6 * s)));
            gpsTv = tv("GPS", 10, MUTED, false);
            gpsTv.setPadding((int) (4 * s), 0, 0, 0);
            gRow.addView(gpsTv);
            spBox.addView(gRow);
            spBox.setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) { showTripDialog(); }
            });
            place(card, spBox, 184, stripY, 106, 52);
        } else {
            gpsTv = null;
            gpsDot = null;
        }

        // Bottom 3 quick actions: Travel Prayer, Place of Worship, Live Faith Radio
        float btnY = stripY + 60;
        String travelLbl = s0 != null ? I18n.t(s0.travelBtnLabel) : I18n.t("Prayer");
        String worshipLbl = I18n.t(Faith.worshipShortLabel(prefs));
        String radioLbl = s0 != null ? I18n.t(s0.radioBtnLabel) : I18n.t("Radio");
        String[][] acts = {
            {travelLbl, "dua"},
            {worshipLbl, "worship"},
            {radioLbl, "radio"}
        };
        for (int i = 0; i < acts.length; i++) {
            final String act = acts[i][1];
            TextView b = tv(acts[i][0], 11, TEXT, true);
            b.setGravity(Gravity.CENTER);
            b.setBackground(round(BTN, 10));
            b.setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) {
                    if ("dua".equals(act)) openTravelPrayerDialog();
                    else if ("worship".equals(act)) findNearestWorship();
                    else showFaithRadioDialog();
                }
            });
            place(card, b, 10 + i * 95, btnY, 90, 36);
        }

        if (!showCar) board.removeView(card);
        updatePrayerUi();
        setGps(lastFix > 0, 0);
    }

    private void updatePrayerUi() {
        if (prefs == null || !Faith.isEnabled(prefs)) return;
        double[] coord = prayerCoord();
        Faith.Snapshot sn = Faith.snapshot(this, prefs,
                coord != null ? coord[0] : Double.NaN,
                coord != null ? coord[1] : Double.NaN);
        if (sn == null) return;

        if (topPrayerTv != null) {
            topPrayerTv.setText(coord == null ? sn.topShortTitle : (sn.topShortTitle + " · " + sn.countdown));
        }
        if (afnonPrayerTv != null) afnonPrayerTv.setText(sn.nextTitle);
        if (afnonCountdownTv != null) afnonCountdownTv.setText(sn.countdown);
        if (afnonHijriTv != null) afnonHijriTv.setText(sn.calendarLine != null ? sn.calendarLine : "");
        if (afnonBadgeTv != null) afnonBadgeTv.setText(sn.badge != null ? sn.badge : Faith.modeDisplayName(sn.mode));

        if (afnonQiblaView != null) {
            if (sn.hasCompass) {
                afnonQiblaView.setVisibility(View.VISIBLE);
                float heading = !Float.isNaN(curHeadingDeg) ? curHeadingDeg : prefs.getFloat("last_heading_deg", -1f);
                float relDeg = Prayer.carRelativeAngle(sn.compassDeg, heading);
                afnonQiblaView.setState(relDeg, RED, MUTED, CIRCLE);
            } else {
                afnonQiblaView.setVisibility(View.GONE);
            }
        }
        if (afnonQiblaTv != null) {
            if (sn.hasCompass) {
                double dispDist = useMph() ? sn.compassDistKm * 0.621371 : sn.compassDistKm;
                String du = useMph() ? "mi" : "km";
                afnonQiblaTv.setText(I18n.t(sn.compassTargetName) + " " + Math.round(sn.compassDeg) + "° " + Prayer.compassText(sn.compassDeg)
                        + "\n" + I18n.integer(Math.round(dispDist)) + " " + du);
            } else if (coord == null && (Faith.ISLAM.equals(sn.mode) || Faith.JUDAISM.equals(sn.mode))) {
                afnonQiblaTv.setText(I18n.t(sn.compassTargetName) + " · GPS");
            } else {
                afnonQiblaTv.setText(Faith.modeDisplayName(sn.mode) + "\n" + I18n.t("Tap for details"));
            }
        }
    }

    private void checkPrayerAlerts() {
        if (prefs == null || !Faith.ISLAM.equals(Faith.mode(prefs))) return;
        int alertMode = prefs.getInt("prayer_alert", 1);
        int preMin = prefs.getInt("prayer_pre_min", 0);
        if (alertMode <= 0) return;
        double[] coord = prayerCoord();
        if (coord == null) return;
        Calendar now = Calendar.getInstance();
        Prayer.DayTimes dt = Prayer.today(prefs, coord[0], coord[1]);
        if (!dt.valid) return;
        int nowMin = now.get(Calendar.HOUR_OF_DAY) * 60 + now.get(Calendar.MINUTE);
        String dayKey = now.get(Calendar.YEAR) + "-" + now.get(Calendar.DAY_OF_YEAR);
        int[] order = {0, 2, 3, 4, 5};
        for (int idx : order) {
            int pMin = dt.mins[idx];
            String kind = null;
            String msg = null;
            if (nowMin == pMin) {
                kind = "now";
                msg = I18n.t("Prayer time") + ": " + I18n.t(Prayer.PRAYER_KEYS[idx]);
            } else if (preMin > 0 && pMin - nowMin == preMin) {
                kind = "pre" + preMin;
                msg = I18n.t(Prayer.PRAYER_KEYS[idx]) + " " + I18n.f("in %d min", preMin);
            }
            if (kind != null) {
                String token = dayKey + "-" + idx + "-" + kind;
                if (!token.equals(prefs.getString("prayer_alerted_key", ""))) {
                    prefs.edit().putString("prayer_alerted_key", token).apply();
                    toast(msg);
                    Prayer.playPrayerAlert(this, alertMode, msg);
                }
                return;
            }
        }
    }

    private void triggerAutoTravelPrayer() {
        Faith.Snapshot sn = Faith.snapshot(this, prefs, Double.NaN, Double.NaN);
        if (sn == null) return;
        toast(I18n.t(sn.prayerTitle));
        if (prefs.getInt("prayer_alert", 1) == 2 || prefs.getBoolean("auto_dua_safar_tts", true)) {
            Nav.speakRaw(this, sn.prayerTranslit);
        }
    }

    private void showCompanionDialog() {
        double[] coord = prayerCoord();
        Faith.Snapshot sn = Faith.snapshot(this, prefs,
                coord != null ? coord[0] : Double.NaN,
                coord != null ? coord[1] : Double.NaN);
        if (sn == null) {
            showSettings(C_ISLAMIC);
            return;
        }

        LinearLayout lay = new LinearLayout(this);
        lay.setOrientation(LinearLayout.VERTICAL);
        lay.setPadding((int) (20 * s), (int) (8 * s), (int) (20 * s), (int) (6 * s));

        String hdrText = (sn.calendarLine != null ? sn.calendarLine : Faith.modeDisplayName(sn.mode))
                + (sn.badge != null && !sn.badge.equals(sn.calendarLine) ? "  ·  " + sn.badge : "");
        TextView hdr = tv(hdrText, 13, RED, true);
        hdr.setPadding(0, 0, 0, (int) (10 * s));
        lay.addView(hdr);

        if (coord == null) {
            TextView noGps = tv(I18n.t("Waiting for GPS signal to calculate local times."), 14, MUTED, false);
            noGps.setSingleLine(false);
            lay.addView(noGps);
        } else {
            if (sn.hasCompass) {
                float heading = !Float.isNaN(curHeadingDeg) ? curHeadingDeg : prefs.getFloat("last_heading_deg", -1f);
                float relDeg = Prayer.carRelativeAngle(sn.compassDeg, heading);

                LinearLayout qCard = new LinearLayout(this);
                qCard.setGravity(Gravity.CENTER_VERTICAL);
                qCard.setBackground(round(INNER, 14));
                qCard.setPadding((int) (12 * s), (int) (10 * s), (int) (12 * s), (int) (10 * s));
                Prayer.QiblaCompassView qv = new Prayer.QiblaCompassView(this);
                qv.setState(relDeg, RED, MUTED, CIRCLE);
                qCard.addView(qv, new LinearLayout.LayoutParams((int) (58 * s), (int) (58 * s)));
                LinearLayout qCol = new LinearLayout(this);
                qCol.setOrientation(LinearLayout.VERTICAL);
                qCol.setPadding((int) (12 * s), 0, 0, 0);
                double dispDist = useMph() ? sn.compassDistKm * 0.621371 : sn.compassDistKm;
                qCol.addView(tv(I18n.t(sn.compassTitle) + ": " + Math.round(sn.compassDeg) + "° " + Prayer.compassText(sn.compassDeg), 14, TEXT, true));
                qCol.addView(tv(I18n.t(sn.compassTargetName) + ": " + I18n.integer(Math.round(dispDist)) + " " + (useMph() ? "mi" : "km"), 12, MUTED, false));
                qCol.addView(tv(heading >= 0 ? I18n.t("Arrow points relative to the vehicle heading") : I18n.t("Arrow points relative to North (drive to calibrate heading)"), 11, SOFT, false));
                qCard.addView(qCol, new LinearLayout.LayoutParams(0, -2, 1));
                LinearLayout.LayoutParams qlp = new LinearLayout.LayoutParams(-1, -2);
                qlp.bottomMargin = (int) (10 * s);
                lay.addView(qCard, qlp);
            }

            for (int i = 0; i < sn.rows.size(); i++) {
                Faith.Row rw = sn.rows.get(i);
                LinearLayout row = new LinearLayout(this);
                row.setGravity(Gravity.CENTER_VERTICAL);
                if (rw.active) row.setBackground(round(RED_DARK, 10));
                row.setPadding((int) (12 * s), (int) (7 * s), (int) (12 * s), (int) (7 * s));
                TextView k = tv(rw.label, 14, rw.active ? RED : TEXT, rw.active);
                row.addView(k, new LinearLayout.LayoutParams(0, -2, 1));
                if (rw.note != null && rw.note.length() > 0) {
                    TextView nTv = tv(rw.note, 11, MUTED, false);
                    nTv.setPadding(0, 0, (int) (10 * s), 0);
                    row.addView(nTv);
                }
                TextView v = tv(rw.time, 14, rw.active ? RED : TEXT, true);
                row.addView(v);
                lay.addView(row);
            }
            if (sn.footerNote != null && sn.footerNote.length() > 0) {
                TextView jam = tv(sn.footerNote, 11, MUTED, false);
                jam.setSingleLine(false);
                jam.setPadding((int) (4 * s), (int) (8 * s), (int) (4 * s), 0);
                lay.addView(jam);
            }
        }

        LinearLayout actRow = new LinearLayout(this);
        actRow.setOrientation(LinearLayout.HORIZONTAL);
        actRow.setPadding(0, (int) (12 * s), 0, 0);
        final AlertDialog[] dref = new AlertDialog[1];
        String[][] btns = {
            {I18n.t(sn.travelBtnLabel), "dua"},
            {I18n.t(sn.worshipLabel), "worship"},
            {I18n.t(FaithRadio.radioTitle(sn.mode)), "radio"}
        };
        for (int i = 0; i < btns.length; i++) {
            final String bId = btns[i][1];
            TextView b = tv(btns[i][0], 12, TEXT, true);
            b.setGravity(Gravity.CENTER);
            b.setBackground(round(BTN, 10));
            b.setPadding((int) (6 * s), (int) (9 * s), (int) (6 * s), (int) (9 * s));
            LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(0, -2, 1);
            if (i + 1 < btns.length) blp.rightMargin = (int) (6 * s);
            actRow.addView(b, blp);
            b.setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) {
                    if (dref[0] != null) try { dref[0].dismiss(); } catch (Throwable ignored) { }
                    if ("dua".equals(bId)) openTravelPrayerDialog();
                    else if ("worship".equals(bId)) findNearestWorship();
                    else showFaithRadioDialog();
                }
            });
        }
        lay.addView(actRow);

        android.widget.ScrollView sv = new android.widget.ScrollView(this);
        sv.addView(lay);
        dref[0] = new TB(this, dlg()).raw().wide()
            .setTitle(Faith.modeDisplayName(sn.mode) + " · " + I18n.t("Companion"))
            .setView(sv)
            .setPositiveButton(I18n.t("Close"), null)
            .setNeutralButton(I18n.t("Settings"), new DialogInterface.OnClickListener() {
                public void onClick(DialogInterface d, int w) { showSettings(C_ISLAMIC); }
            })
            .show();
    }

    private void openTravelPrayerDialog() {
        final Faith.Snapshot sn = Faith.snapshot(this, prefs, Double.NaN, Double.NaN);
        final String title = sn != null ? sn.prayerTitle : Prayer.DUA_SAFAR_EN;
        final String script = sn != null ? sn.prayerScript : Prayer.DUA_SAFAR_AR;
        final String translit = sn != null ? sn.prayerTranslit : Prayer.DUA_SAFAR_TRANSLIT;
        final String translation = sn != null ? sn.prayerTranslation : Prayer.DUA_SAFAR_EN;

        LinearLayout lay = new LinearLayout(this);
        lay.setOrientation(LinearLayout.VERTICAL);
        lay.setPadding((int) (20 * s), (int) (10 * s), (int) (20 * s), (int) (10 * s));

        if (script != null && script.length() > 0) {
            TextView ar = tv(script, 17, TEXT, true);
            ar.setSingleLine(false);
            ar.setGravity(Gravity.CENTER_HORIZONTAL);
            ar.setPadding(0, 0, 0, (int) (12 * s));
            lay.addView(ar);
        }

        if (translit != null && translit.length() > 0) {
            TextView tr = tv(translit, 13, RED, false);
            tr.setSingleLine(false);
            tr.setPadding(0, 0, 0, (int) (10 * s));
            lay.addView(tr);
        }

        TextView en = tv(translation, 13, SOFT, false);
        en.setSingleLine(false);
        lay.addView(en);

        android.widget.ScrollView sv = new android.widget.ScrollView(this);
        sv.addView(lay);
        new TB(this, dlg()).raw().wide()
            .setTitle(I18n.t(title))
            .setView(sv)
            .setPositiveButton(I18n.t("Listen (Voice)"), new DialogInterface.OnClickListener() {
                public void onClick(DialogInterface d, int w) {
                    Nav.speakRaw(Main.this, translit != null && translit.length() > 0 ? translit : translation);
                }
            })
            .setNegativeButton(I18n.t("Close"), null)
            .show();
    }

    private void showFaithRadioDialog() {
        final String mode = FaithRadio.isActive() ? FaithRadio.activeMode() : Faith.mode(prefs);
        final FaithRadio.Station[] list = FaithRadio.stationsFor(mode);
        int cur = FaithRadio.currentIndex(this, mode);
        String[] items = new String[list.length];
        for (int i = 0; i < list.length; i++) {
            FaithRadio.Station st = list[i];
            String prefix = (FaithRadio.isActive() && cur == i) ? "▶  " : "";
            items[i] = prefix + st.name + "  ·  " + st.subtitle;
        }
        TB b = new TB(this, dlg()).raw()
            .setTitle(I18n.t(FaithRadio.radioTitle(mode)))
            .setItems(items, new DialogInterface.OnClickListener() {
                public void onClick(DialogInterface d, int w) {
                    FaithRadio.play(Main.this, mode, w);
                    toast(list[w].name);
                }
            })
            .setNegativeButton(I18n.t("Close"), null);
        if (FaithRadio.isActive()) {
            b.setNeutralButton(I18n.t("Stop"), new DialogInterface.OnClickListener() {
                public void onClick(DialogInterface d, int w) { FaithRadio.stop(); }
            });
        }
        b.show();
    }

    private void findNearestWorship() {
        String worshipCat = Faith.worshipCategory(prefs);
        if (worshipCat == null) worshipCat = "masjid";
        Faith.Snapshot sn = Faith.snapshot(this, prefs, Double.NaN, Double.NaN);
        String lbl = sn != null ? sn.worshipLabel : "Nearest Place of Worship";
        searchNavCategory(worshipCat, lbl, Nav.active != null, false);
    }

    private void catCompanion(LinearLayout body) {
        String mode = Faith.mode(prefs);
        boolean enabled = !Faith.OFF.equals(mode);

        LinearLayout gen = section(body, "Faith Companion");
        int mIdx = 0;
        for (int i = 0; i < Faith.MODE_KEYS.length; i++) if (Faith.MODE_KEYS[i].equals(mode)) mIdx = i;
        choice(gen, "Active tradition", "Prayer/devotion schedules, sacred calendars, direction compass, travel prayer, and live radio",
            Faith.MODE_NAMES, mIdx, new IntCb() { public void on(int i) {
                String mk = Faith.MODE_KEYS[i];
                prefs.edit().putString("companion_mode", mk).putBoolean("islamic_on", !Faith.OFF.equals(mk)).apply();
                rebuild(); showSettings(settingsCat);
            }});
        if (enabled) {
            final String[] cdKeys = {"both", "top", "card", "off"};
            choice(gen, "Schedule countdown", "Show in the top bar, on the home card, or both",
                new String[]{"Top bar and home card", "Top bar only", "Home card only", "Hidden"},
                Math.max(0, java.util.Arrays.asList(cdKeys).indexOf(Faith.countdownMode(prefs))),
                new IntCb() { public void on(int i) {
                    prefs.edit().putString("companion_countdown", cdKeys[i]).putString("islamic_countdown", cdKeys[i]).apply();
                    rebuild(); showSettings(settingsCat);
                }});
            toggle(gen, "Travel prayer on departure", "Announces the travel prayer when driving faster than 15 km/h",
                prefs.getBoolean("auto_dua_safar", false), new IntCb() { public void on(int i) {
                    prefs.edit().putBoolean("auto_dua_safar", i == 1).apply();
                    showSettings(settingsCat);
                }});
        }

        if (Faith.ISLAM.equals(mode)) {
            toggle(gen, "Hijri date in top bar", "Displays the Islamic calendar beside the date",
                prefs.getBoolean("hijri_on", true), new IntCb() { public void on(int i) {
                    prefs.edit().putBoolean("hijri_on", i == 1).apply();
                    updateClock(); showSettings(settingsCat);
                }});
            final int[] adjVals = {-2, -1, 0, 1, 2};
            String[] adjLbls = {"-2 days", "-1 day", "0 (Standard)", "+1 day", "+2 days"};
            int curAdj = prefs.getInt("hijri_adj", 0);
            int adjIdx = 2;
            for (int i = 0; i < adjVals.length; i++) if (adjVals[i] == curAdj) adjIdx = i;
            choice(gen, "Hijri date adjustment", "Match your local lunar sighting", adjLbls, adjIdx,
                new IntCb() { public void on(int i) {
                    prefs.edit().putInt("hijri_adj", adjVals[i]).apply();
                    updateClock(); showSettings(settingsCat);
                }});
            toggle(gen, "Ramadan & Jumu'ah badges", "Shows Iftar/Suhoor during Ramadan and Friday reminder",
                prefs.getBoolean("islamic_occasions", true), new IntCb() { public void on(int i) {
                    prefs.edit().putBoolean("islamic_occasions", i == 1).apply();
                    updatePrayerUi(); showSettings(settingsCat);
                }});

            LinearLayout calc = section(body, "Prayer calculation & alerts");
            choice(calc, "Calculation method", "100% offline astronomical calculation", Prayer.METHOD_NAMES,
                Math.max(0, Math.min(Prayer.METHOD_NAMES.length - 1, prefs.getInt("prayer_method", 0))),
                new IntCb() { public void on(int i) {
                    prefs.edit().putInt("prayer_method", i).apply();
                    updatePrayerUi(); showSettings(settingsCat);
                }});
            segmented(calc, "Asr juristic school", null, new String[]{"Standard", "Hanafi"},
                prefs.getBoolean("prayer_hanafi", false) ? 1 : 0, new IntCb() { public void on(int i) {
                    prefs.edit().putBoolean("prayer_hanafi", i == 1).apply();
                    updatePrayerUi(); showSettings(settingsCat);
                }});
            segmented(calc, "Alert at prayer time", "Briefly ducks music for the chime or voice",
                new String[]{"Off", "Tone", "Voice"}, prefs.getInt("prayer_alert", 1),
                new IntCb() { public void on(int i) {
                    prefs.edit().putInt("prayer_alert", i).apply();
                    showSettings(settingsCat);
                }});
            final int[] preVals = {0, 10, 15};
            int curPre = prefs.getInt("prayer_pre_min", 0);
            segmented(calc, "Advance reminder", "Minutes before each prayer",
                new String[]{"Off", "10 min", "15 min"}, curPre == 10 ? 1 : curPre == 15 ? 2 : 0,
                new IntCb() { public void on(int i) {
                    prefs.edit().putInt("prayer_pre_min", preVals[i]).apply();
                    showSettings(settingsCat);
                }});

            LinearLayout trv = section(body, "Travel (Safar)");
            final String[] sfKeys = {"auto", "on", "off"};
            segmented(trv, "Traveler mode (Qasr > 80 km)", "Detects long routes or distance from Home",
                new String[]{"Auto", "Active", "Off"},
                Math.max(0, java.util.Arrays.asList(sfKeys).indexOf(prefs.getString("safar_mode", "auto"))),
                new IntCb() { public void on(int i) {
                    prefs.edit().putString("safar_mode", sfKeys[i]).apply();
                    updatePrayerUi(); showSettings(settingsCat);
                }});
        }

        if (enabled) {
            Faith.Snapshot sn = Faith.snapshot(this, prefs, Double.NaN, Double.NaN);
            boolean supportsCompass = Faith.ISLAM.equals(mode) || Faith.JUDAISM.equals(mode);
            LinearLayout tools = section(body, "Tools");
            rowIc(tools, "nights_stay", supportsCompass ? "Schedule & compass" : "Daily schedule",
                supportsCompass ? "View times and direction to " + (sn != null ? sn.compassTargetName : "sacred site") : "View daily schedule and sacred calendar", null,
                new Runnable() { public void run() { showCompanionDialog(); } });
            rowIc(tools, "navigation", sn != null ? sn.prayerTitle : "Travel prayer", "Sacred text, translation, and voice playback", null,
                new Runnable() { public void run() { openTravelPrayerDialog(); } });
            rowIc(tools, "music_note", FaithRadio.radioTitle(mode), FaithRadio.stationsFor(mode).length + " live devotional stations", null,
                new Runnable() { public void run() { showFaithRadioDialog(); } });
            rowIc(tools, "location_on", sn != null ? sn.worshipLabel : "Nearest place of worship", "Offline (.map) or online search", null,
                new Runnable() { public void run() { findNearestWorship(); } });
        }
    }

    private void catAbout(LinearLayout body) {
        LinearLayout c = section(body, "Crux");
        LinearLayout r = rowBase(c, "Crux · Auto Head Unit UI", "Free and open source. A new life for Android car head units.");
        ImageView logo = new ImageView(this);
        logo.setImageBitmap(asset("logo.png"));
        r.addView(logo, 0, new LinearLayout.LayoutParams((int) (56 * s), (int) (56 * s)));
        ((LinearLayout.LayoutParams) r.getChildAt(1).getLayoutParams()).leftMargin = (int) (14 * s);
        row(c, "Version", null, Updates.currentVersion(this), null);
        row(c, "Based on StradaOS", "Upstream project by lordnordic-debug (GPL-3.0)", "github.com/lordnordic-debug/StradaOS",
            new Runnable() { public void run() { linkDialog("Based on StradaOS", "Crux builds on StradaOS by lordnordic-debug, licensed under GNU GPL-3.0.", "https://github.com/lordnordic-debug/StradaOS"); } });
        row(c, "Head unit Android version", "Actual: " + androidName(SDK) + " · see what works here", android.os.Build.VERSION.RELEASE + " (API " + SDK + ")", new Runnable() { public void run() { showCompat(); } });
        row(c, "Crash log", "Unexpected crashes or freezes of Crux on this screen", Guard.read(this) == null ? "No crashes" : "View",
            new Runnable() { public void run() { showGuardLog(); } });

        LinearLayout u = section(body, "Updates");
        final boolean fd = Updates.fromFdroid(this);
        if (fd) row(u, "Installed from " + Updates.storeName(this), "Updates arrive through that app", null, null);
        toggle(u, fd ? "Also notify about GitHub releases" : "Check for updates automatically",
            fd ? "Optional: GitHub downloads do not go through store review" : "When Crux opens with internet, once a day",
            prefs.getBoolean("auto_update", !fd), new IntCb() { public void on(final int i) {
                if (i == 1 && fd) {
                    new TB(Main.this, dlg()).setTitle("Updates from GitHub")
                        .setMessage("You installed Crux from " + Updates.storeName(Main.this) + ". If you turn this on, Crux will check releases at github.com/" + Updates.OWNER + "/" + Updates.REPO + " once a day and offer to download them directly.\n\nThose downloads bypass store review and may be available earlier than the store.")
                        .setPositiveButton("Enable", new DialogInterface.OnClickListener() { public void onClick(DialogInterface d, int w) {
                            prefs.edit().putBoolean("auto_update", true).apply(); showSettings(settingsCat); } })
                        .setNegativeButton("Cancel", new DialogInterface.OnClickListener() { public void onClick(DialogInterface d, int w) { showSettings(settingsCat); } })
                        .show();
                    return;
                }
                prefs.edit().putBoolean("auto_update", i == 1).apply(); showSettings(settingsCat);
            }});
        row(u, "Update channel", null, fd ? Updates.storeName(this) : "GitHub Releases", null);
        long last = prefs.getLong("upd_last", 0);
        row(u, "Check for updates", last == 0 ? "Not checked yet"
                : "Last check: " + new SimpleDateFormat("yyyy-MM-dd HH:mm", ES).format(new Date(last)), null,
            new Runnable() { public void run() { checkUpdates(true); } });

        LinearLayout k = section(body, "Community");
        row(k, "Star on GitHub", "Help more drivers discover Crux", "★",
            new Runnable() { public void run() { linkDialog("Star on GitHub ⭐", "Open the repository and tap Star. Thank you!", Updates.REPO_URL); } });
        row(k, "Report a bug or suggest a feature", "Open a GitHub issue (attach diagnostics)", null,
            new Runnable() { public void run() { linkDialog("Report an issue", "Share your head unit model and Android version. You can attach the CruxDiag folder (System → Export diagnostics).", Updates.ISSUES_URL); } });
        row(k, "Source code", Updates.REPO_URL.replace("https://", ""), null,
            new Runnable() { public void run() { linkDialog("Source code", "GPL-3.0 license", Updates.REPO_URL); } });

        LinearLayout l = section(body, "Credits & licenses");
        row(l, "License", "GNU General Public License v3.0", null, null);
        row(l, "Upstream", "StradaOS by lordnordic-debug (GPL-3.0)", null, null);
        row(l, "Maps", "© OpenStreetMap contributors, OpenTopoMap, Esri", null, null);
        row(l, "Weather", "Open-Meteo.com (CC BY 4.0)", null, null);
        row(l, "Android Auto", "Open Headunit (GPL-3.0) · Android Auto is a trademark of Google", null, null);
        row(l, "QR codes", "QR Code generator library · Project Nayuki (MIT)", null, null);
        row(l, "Icons", "Material Symbols (Apache 2.0)", null, null);
        row(l, "Root certificates", "Mozilla CA (certifi, MPL-2.0)", null, null);
    }

    // ───────────────────────── actualizaciones, estrella y donaciones ─────────────────────────

    private boolean updBusy, promptShown;

    /** Al volver al inicio: busca versión nueva (1 vez al día) o, si toca, el recuadro «¿Te gusta StradaOS?». */
    private void autoChecks() {
        if (!hasWindowFocus() || settingsView != null || drawer != null) return;
        if (!homeAsked && prefs.getBoolean("setup_done", false) && !prefs.getBoolean("home_never", false) && askDefaultHome(null)) return;
        if (oilAlert()) return;
        if (maintAlert()) return;
        long now = System.currentTimeMillis();
        boolean auto = prefs.getBoolean("auto_update", !Updates.fromFdroid(this));
        if (getPackageName().endsWith(".debug")) auto = false;   // la versión de prueba no ofrece actualizar a la normal
        if (auto && now - prefs.getLong("upd_last", 0) > 20L * 3600 * 1000) { checkUpdates(false); return; }
        // recuadro tipo SimpMusic: tras 5 días de uso y 15 aperturas, y luego cada 45 días si eligió «Más tarde»
        int opens = prefs.getInt("opens", 0) + 1;
        long first = prefs.getLong("first_use", 0);
        SharedPreferences.Editor e = prefs.edit().putInt("opens", opens);
        if (first == 0) e.putLong("first_use", first = now);
        e.apply();
        long next = prefs.getLong("enjoy_next", first + 5L * 24 * 3600 * 1000);
        if (!promptShown && opens >= 15 && now >= next && !prefs.getBoolean("enjoy_done", false)) {
            promptShown = true;
            enjoyDialog();
        }
    }

    private void checkUpdates(final boolean manual) {
        if (updBusy) return;
        updBusy = true;
        if (manual) toast("Checking for updates…");
        Updates.check(this, new Updates.Listener() {
            public void onResult(final Updates.Release r, final String err) {
                h.post(new Runnable() { public void run() {
                    updBusy = false;
                    if (settingsView != null && settingsCat == C_ABOUT) showSettings(C_ABOUT);
                    if (r != null) {
                        if (manual || !r.version.equals(prefs.getString("upd_skip", ""))) updateDialog(r);
                    } else if (manual) {
                        if (err != null) linkDialog("Couldn't check", "This screen couldn't connect to GitHub (" + shortNetErr(err) + "). You can check releases from your phone:", Updates.RELEASES_URL);
                        else new TB(Main.this, dlg()).setTitle("You have the latest version (" + Updates.currentVersion(Main.this) + ")")
                            .setMessage("Sources checked:\n" + Updates.lastReport).setPositiveButton("OK", null).show();
                    }
                }});
            }
        });
    }

    private static String shortNetErr(String e) {
        if (e.contains("SSL") || e.contains("handshake")) return "incompatible encryption";
        if (e.contains("UnknownHost")) return "no internet";
        if (e.contains("Timeout")) return "timed out";
        return "network error";
    }

    private void updateDialog(final Updates.Release r) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        int pad = (int) (20 * s);
        box.setPadding(pad, pad / 2, pad, 0);
        TextView v = tv("You have " + Updates.currentVersion(this) + " · new: " + r.version, 13, MUTED, false);
        box.addView(v);
        android.widget.ScrollView sc = new android.widget.ScrollView(this);
        TextView notes = tv(Updates.plain(r.notes).length() > 0 ? Updates.plain(r.notes) : "Improvements and fixes.", 14, TEXT, false);
        notes.setSingleLine(false);
        notes.setPadding(0, (int) (10 * s), 0, (int) (10 * s));
        sc.addView(notes);
        box.addView(sc, new LinearLayout.LayoutParams(-1, (int) (200 * s)));
        AlertDialog.Builder b = new TB(this, dlg())
            .setTitle("New Crux version")
            .setView(box);
        if (Updates.fromFdroid(this) && !prefs.getBoolean("auto_update", false)) {
            // installed from a store: updates arrive there; GitHub remains an explicit option
            v.setText(I18n.t("You have " + Updates.currentVersion(this) + " · on GitHub: " + r.version
                + "\nUpdate from " + Updates.storeName(this) + " when it arrives. Downloading from GitHub skips the store's review."));
            b.setPositiveButton("Got it", null)
             .setNeutralButton("View on GitHub", new DialogInterface.OnClickListener() {
                 public void onClick(DialogInterface d, int w) { linkDialog("Crux " + r.version, "Download from GitHub:", r.pageUrl); } })
             .show();
            return;
        }
        b
            .setPositiveButton(r.apkUrl != null ? "Download and install" : "View on GitHub", new DialogInterface.OnClickListener() {
                public void onClick(DialogInterface d, int w) {
                    if (r.apkUrl != null) downloadUpdate(r); else linkDialog("Crux " + r.version, "Download the new version from:", r.pageUrl);
                }
            })
            .setNeutralButton("Skip this version", new DialogInterface.OnClickListener() {
                public void onClick(DialogInterface d, int w) { prefs.edit().putString("upd_skip", r.version).apply(); }
            })
            .setNegativeButton("Later", null);
        b.show();
    }

    /** Descarga el APK y abre el instalador; si esta pantalla no puede conectarse, muestra el código QR. */
    private void downloadUpdate(final Updates.Release r) {
        if (!unknownSourcesOk()) return;
        final ProgressDialogLite pd = new ProgressDialogLite("Downloading Crux " + r.version + "…");
        new Thread(new Runnable() { public void run() {
            File out = null;
            try {
                if (r.apkUrl == null || !r.apkUrl.startsWith(Updates.APK_PREFIX)) throw new Exception("origen no permitido");
                byte[] data = Net.get(r.apkUrl, 60000);
                File dir = getExternalFilesDir(null);
                if (dir == null) dir = getFilesDir();
                dir.mkdirs();
                out = new File(dir, "Crux-" + r.version + ".apk");
                java.io.FileOutputStream os = new java.io.FileOutputStream(out);
                os.write(data);
                os.close();
                out.setReadable(true, false);
                if (!verifyApk(out)) {
                    Guard.log("Update rejected: the downloaded APK is not Crux signed with the same key.");
                    out.delete();
                    out = null;
                }
            } catch (Throwable e) { out = null; }
            final File f = out;
            runOnUiThread(new Runnable() { public void run() {
                pd.dismiss();
                if (f != null) installFile(f, "Crux " + r.version);
                else linkDialog("Download it from your phone", "This screen couldn't download the file. Scan the code, download the APK and copy it via USB.", r.pageUrl);
            }});
        }}).start();
    }

    private void enjoyDialog() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setGravity(Gravity.CENTER_HORIZONTAL);
        int pad = (int) (22 * s);
        box.setPadding(pad, pad, pad, (int) (6 * s));
        ImageView logo = new ImageView(this);
        logo.setImageBitmap(asset("logo.png"));
        box.addView(logo, new LinearLayout.LayoutParams((int) (64 * s), (int) (64 * s)));
        TextView t = tv("Enjoying Crux?", 20, TEXT, true);
        t.setGravity(Gravity.CENTER);
        t.setPadding(0, (int) (14 * s), 0, (int) (8 * s));
        box.addView(t);
        TextView m = tv("If you like using Crux, give it a star on GitHub. And if it brought your screen back to life, consider buying me a coffee ☕", 14, SOFT, false);
        m.setSingleLine(false);
        m.setGravity(Gravity.CENTER);
        box.addView(m);
        new TB(this, dlg())
            .setView(box)
            .setPositiveButton("Give a star", new DialogInterface.OnClickListener() {
                public void onClick(DialogInterface d, int w) {
                    prefs.edit().putBoolean("enjoy_done", true).apply();
                    linkDialog("Give it a star ⭐", "Open the repository and tap “Star”. Thanks!", Updates.REPO_URL);
                }
            })
            .setNeutralButton("Donate", new DialogInterface.OnClickListener() {
                public void onClick(DialogInterface d, int w) {
                    prefs.edit().putBoolean("enjoy_done", true).apply();
                    linkDialog("Support the project ☕", "Crux is free. Donations help maintain it.", Updates.donateUrl(Main.this));
                }
            })
            .setNegativeButton("Later", new DialogInterface.OnClickListener() {
                public void onClick(DialogInterface d, int w) {
                    prefs.edit().putLong("enjoy_next", System.currentTimeMillis() + 45L * 24 * 3600 * 1000).apply();
                }
            })
            .show();
    }

    /** Enlace con código QR: en pantallas viejas el navegador no abre GitHub, pero el celular sí. */
    private void linkDialog(String title, String msg, final String url) {
        LinearLayout box = new LinearLayout(this);
        box.setGravity(Gravity.CENTER_VERTICAL);
        int pad = (int) (20 * s);
        box.setPadding(pad, pad, pad, (int) (6 * s));
        ImageView qr = new ImageView(this);
        qr.setImageBitmap(qrBitmap(url, (int) (200 * s)));
        box.addView(qr, new LinearLayout.LayoutParams((int) (200 * s), (int) (200 * s)));
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding((int) (20 * s), 0, 0, 0);
        TextView m = tv(msg, 14, SOFT, false);
        m.setSingleLine(false);
        col.addView(m);
        TextView hint = tv("Scan it with your phone's camera or go to:", 12, MUTED, false);
        hint.setSingleLine(false);
        hint.setPadding(0, (int) (12 * s), 0, (int) (4 * s));
        col.addView(hint);
        TextView link = tv(url.replace("https://", ""), 13, RED, true);
        link.setSingleLine(false);
        col.addView(link);
        box.addView(col, new LinearLayout.LayoutParams(0, -2, 1f));
        new TB(this, dlg())
            .setTitle(title)
            .setView(box)
            .setPositiveButton("Open here", new DialogInterface.OnClickListener() {
                public void onClick(DialogInterface d, int w) {
                    try { startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); }
                    catch (Throwable e) { toast("No browser available"); }
                }
            })
            .setNegativeButton("Close", null)
            .show();
    }

    private static Bitmap qrBitmap(String text, int size) {
        io.nayuki.qrcodegen.QrCode q = io.nayuki.qrcodegen.QrCode.encodeText(text, io.nayuki.qrcodegen.QrCode.Ecc.MEDIUM);
        int border = 2, n = q.size + border * 2;
        int scale = Math.max(1, size / n);
        Bitmap b = Bitmap.createBitmap(n * scale, n * scale, Bitmap.Config.RGB_565);
        b.eraseColor(Color.WHITE);
        android.graphics.Canvas c = new android.graphics.Canvas(b);
        android.graphics.Paint p = new android.graphics.Paint();
        p.setColor(Color.BLACK);
        for (int y = 0; y < q.size; y++)
            for (int x = 0; x < q.size; x++)
                if (q.getModule(x, y)) c.drawRect((x + border) * scale, (y + border) * scale, (x + border + 1) * scale, (y + border + 1) * scale, p);
        return b;
    }

    // ───────────────────────── apps ─────────────────────────

    private void loadApps() {
        apps.clear();
        Intent i = new Intent(Intent.ACTION_MAIN);
        i.addCategory(Intent.CATEGORY_LAUNCHER);
        final PackageManager pm = getPackageManager();
        for (ResolveInfo r : pm.queryIntentActivities(i, 0)) {
            if (!getPackageName().equals(r.activityInfo.packageName)) apps.add(r);
        }
        final HashMap<ResolveInfo, String> labels = new HashMap<ResolveInfo, String>();
        for (ResolveInfo r : apps) labels.put(r, String.valueOf(r.loadLabel(pm)));
        Collections.sort(apps, new Comparator<ResolveInfo>() {
            public int compare(ResolveInfo a, ResolveInfo b) {
                return labels.get(a).compareToIgnoreCase(labels.get(b));
            }
        });
    }

    private boolean installed(String pkg) {
        try {
            getPackageManager().getPackageInfo(pkg, 0);
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    private void refreshStates() {
        if (navSearchBtn != null) {
            boolean showGo = prefs.getBoolean("map_live", true) && "internal".equals(prefs.getString("nav_app", null));
            navSearchBtn.setVisibility(showGo ? View.VISIBLE : View.GONE);
        }
        if (aaBtnTv == null && cpSubTv == null) return;
        if (aaBtnTv != null) {   // 2.18: con «Solo CarPlay» no hay botón de Android Auto
            String nat = nativeProjectionApp();
            String aaSaved = prefs.getString("aa", null);
            String chosen = prefs.getString("conn_app", null);
            if (aaSaved != null) aaBtnTv.setText(labelOf(aaSaved));
            else if (chosen != null && installed(chosen)) aaBtnTv.setText(labelOf(chosen));
            else if (connCandidates().size() > 1) aaBtnTv.setText(I18n.t("Tap to choose"));
            else if (nat != null) aaBtnTv.setText(labelOf(nat));
            else if (installed(PKG_HUR)) aaBtnTv.setText("Open Headunit · USB");
            else aaBtnTv.setText(I18n.t("Tap to install"));
        }
        String cpApp = carPlayApp();
        if (cpSubTv != null) cpSubTv.setText(cpApp != null ? labelOf(cpApp) : I18n.t("Screen or adapter"));
        updatePlayIcon();
    }

    private ResolveInfo find(String labelKeys, String pkgKeys) {
        PackageManager pm = getPackageManager();
        if (labelKeys.length() > 0) {
            for (String k : labelKeys.split("\\|")) {
                for (ResolveInfo r : apps) {
                    String l = String.valueOf(r.loadLabel(pm)).toLowerCase(ES);
                    if (k.length() <= 2 ? l.equals(k) || l.startsWith(k + " ") : l.contains(k)) return r;
                }
            }
        }
        if (pkgKeys.length() > 0) {
            for (String k : pkgKeys.split("\\|")) {
                for (ResolveInfo r : apps) {
                    if (r.activityInfo.packageName.toLowerCase(ES).contains(k)) return r;
                }
            }
        }
        return null;
    }

    private boolean launchSaved(String key) {
        String c = prefs.getString(key, null);
        if (c == null) return false;
        try {
            Intent i = new Intent(Intent.ACTION_MAIN);
            i.addCategory(Intent.CATEGORY_LAUNCHER);
            i.setComponent(ComponentName.unflattenFromString(c));
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED);
            startActivity(i);
            return true;
        } catch (Exception e) {
            prefs.edit().remove(key).apply();
            return false;
        }
    }

    private void launch(ResolveInfo r) {
        Intent i = new Intent(Intent.ACTION_MAIN);
        i.addCategory(Intent.CATEGORY_LAUNCHER);
        i.setComponent(new ComponentName(r.activityInfo.packageName, r.activityInfo.name));
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED);
        try {
            startActivity(i);
        } catch (Exception e) {
            toast("Couldn't open the app");
        }
    }

    private boolean launchPkg(String pkg) {
        Intent i = getPackageManager().getLaunchIntentForPackage(pkg);
        if (i == null) return false;
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED);
        try {
            startActivity(i);
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    /**
     * Ajustes del equipo. En pantallas con Android 10 o más nuevo, la marca suele traer su propia app de ajustes
     * (la que muestra su launcher) y deja los Ajustes de Android ocultos y sin adaptar. Abrir esos Ajustes ocultos
     * dejó en negro una TS10 con Android 14 (todas las apps y la cámara en negro hasta reiniciar), así que en esas
     * pantallas se abre la app de ajustes de la marca; los Ajustes de Android solo si el launcher de fábrica los
     * muestra. En Android 4–9 se mantiene como siempre.
     */
    private void openSystemSettings() {
        PackageManager pm = getPackageManager();
        ResolveInfo vendor = null;
        int best = 0;
        boolean aospVisible = false;
        for (ResolveInfo r : apps) {
            String pkg = r.activityInfo.packageName;
            if ("com.android.settings".equals(pkg)) { aospVisible = true; continue; }
            String l = String.valueOf(r.loadLabel(pm)).toLowerCase(ES).trim();
            String pl = pkg.toLowerCase(ES);
            if (pl.contains("bluetooth") || l.contains("bluetooth") || l.contains("wifi") || l.contains("wi-fi")) continue;
            int score = 0;
            if (l.equals("ajustes") || l.equals("configuración") || l.equals("configuracion") || l.equals("settings")
                    || l.equals("setting") || l.equals("设置") || l.equals("car settings") || l.equals("carsetting")
                    || l.equals("ajustes del coche") || l.equals("ajustes del vehículo") || l.equals("ajustes del carro")) score = 3;
            else if (pl.contains("carsetting") || pl.contains("car.setting") || pl.endsWith(".settings") || pl.endsWith(".setting")) score = 2;
            else if (l.startsWith("ajustes") || l.startsWith("configuraci") || l.contains("settings") || pl.contains("setting")) score = 1;
            if (score > best) { best = score; vendor = r; }
        }
        if (SDK >= 29) {
            if (vendor != null) { launch(vendor); return; }
            if (!aospVisible) {
                toast("Choose your screen's settings app");
                pickFor("settings", "Settings");
                return;
            }
        }
        try {
            startActivity(new Intent(Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        } catch (Throwable e) {
            toast("Couldn't open settings");
        }
    }

    // ───────────────────────── pantalla de inicio predeterminada ─────────────────────────

    static final int REQ_HOME = 77;
    private boolean homeAsked, homeFixing;

    /** Otras pantallas de inicio instaladas (el launcher de fábrica), sin StradaOS ni la de emergencia de Ajustes. */
    private List<ResolveInfo> otherHomes() {
        List<ResolveInfo> out = new ArrayList<ResolveInfo>();
        try {
            Intent i = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME);
            for (ResolveInfo r : getPackageManager().queryIntentActivities(i, 0)) {
                String p = r.activityInfo.packageName, n = r.activityInfo.name;
                if (getPackageName().equals(p) || p.startsWith("com.crux.") || n.endsWith("FallbackHome")
                        || "com.android.provision".equals(p) || r.priority < 0) continue;
                out.add(r);
            }
        } catch (Throwable ignored) { }
        return out;
    }

    /** Abre el launcher de fábrica y deja de ser la elegida «Siempre» (si hay varias, pregunta cuál). */
    private void openFactoryLauncher() {
        final List<ResolveInfo> homes = otherHomes();
        if (homes.isEmpty()) { toast("I couldn't find another home screen on this device"); return; }
        if (homes.size() == 1) { goHome(homes.get(0)); return; }
        PackageManager pm = getPackageManager();
        String[] names = new String[homes.size()];
        for (int k = 0; k < names.length; k++) names[k] = String.valueOf(homes.get(k).loadLabel(pm));
        new TB(this, dlg()).setTitle("Which one is the factory launcher?")
            .setItems(names, new DialogInterface.OnClickListener() { public void onClick(DialogInterface d, int w) { goHome(homes.get(w)); } })
            .setNegativeButton("Cancel", null).show();
    }

    private void goHome(ResolveInfo r) {
        try { getPackageManager().clearPackagePreferredActivities(getPackageName()); } catch (Throwable ignored) { }
        try {
            startActivity(new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
                .setComponent(new ComponentName(r.activityInfo.packageName, r.activityInfo.name))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED));
        } catch (Throwable e) { toast("Couldn't open it"); }
    }

    private void confirmDisableSelf() {
        final List<ResolveInfo> homes = otherHomes();
        if (homes.isEmpty()) {
            // sin otra pantalla de inicio, desactivar dejaría el equipo sin inicio
            toast("I couldn't find another home screen: Crux can't be disabled on this device");
            return;
        }
        new TB(this, dlg())
            .setTitle("Disable Crux?")
            .setMessage("Crux stops being the home screen, no longer opens at startup, and the factory launcher returns. It asks no Android confirmations, so it works even if the screen was stuck.\n\nTo use it again later: uninstall it from system settings and reinstall it.")
            .setPositiveButton("Disable", new DialogInterface.OnClickListener() { public void onClick(DialogInterface d, int w) { disableSelf(homes.get(0)); } })
            .setNegativeButton("Cancel", null)
            .show();
    }

    /**
     * Apaga StradaOS sin ventanas del sistema: desactiva sus componentes (una app puede hacerlo con los suyos sin
     * permisos) para que Android y el firmware ya no puedan abrirlo, borra la elección «Siempre» y abre el de fábrica.
     */
    private void disableSelf(ResolveInfo home) {
        PackageManager pm = getPackageManager();
        try { pm.clearPackagePreferredActivities(getPackageName()); } catch (Throwable ignored) { }
        goHome(home);
        for (Class<?> c : new Class<?>[]{BootReceiver.class, FakeHome.class, Main.class}) {
            try {
                pm.setComponentEnabledSetting(new ComponentName(this, c), PackageManager.COMPONENT_ENABLED_STATE_DISABLED, PackageManager.DONT_KILL_APP);
            } catch (Throwable ignored) { }
        }
        h.postDelayed(new Runnable() { public void run() { finish(); } }, 800);
    }

    private void uninstallSelf() {
        try {
            startActivity(new Intent(Intent.ACTION_DELETE, Uri.parse("package:" + getPackageName())).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        } catch (Throwable e) { toast("Couldn't open the setting"); }
    }

    /** true si StradaOS es la app que abre Android al encender y al tocar Inicio. */
    private boolean isDefaultHome() {
        try {
            Intent i = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME);
            ResolveInfo r = getPackageManager().resolveActivity(i, PackageManager.MATCH_DEFAULT_ONLY);
            return r != null && r.activityInfo != null && getPackageName().equals(r.activityInfo.packageName);
        } catch (Throwable e) {
            return true;
        }
    }

    /** Aviso: StradaOS no es la pantalla de inicio (por eso al encender aparece el menú de fábrica). */
    private boolean askDefaultHome(final Runnable after) {
        if (isDefaultHome()) return false;
        homeAsked = true;
        new TB(this, dlg())
            .setTitle("Crux isn't your home screen yet")
            .setMessage("That is why the factory menu appears when starting the car or pressing Home.\n\nTap \"Set now\", choose Crux, then tap \"Always\".")
            .setPositiveButton("Set now", new DialogInterface.OnClickListener() { public void onClick(DialogInterface d, int w) { makeDefaultHome(); if (after != null) after.run(); } })
            .setNegativeButton("Not now", new DialogInterface.OnClickListener() { public void onClick(DialogInterface d, int w) { if (after != null) after.run(); } })
            .setNeutralButton("Don't ask again", new DialogInterface.OnClickListener() { public void onClick(DialogInterface d, int w) {
                prefs.edit().putBoolean("home_never", true).apply(); if (after != null) after.run(); } })
            .show();
        return true;
    }

    /** Android 10+: ventana del sistema para elegir la app de inicio. Android 4–9: lista «¿Qué app usar?». */
    private void makeDefaultHome() {
        homeFixing = true;
        if (SDK >= 29) {
            try { if (Modern.requestHomeRole(this, REQ_HOME)) return; } catch (Throwable ignored) { }
        }
        toast("Choose Crux and tap “Always”");
        PackageManager pm = getPackageManager();
        ComponentName fake = new ComponentName(this, FakeHome.class);
        try {
            pm.setComponentEnabledSetting(fake, PackageManager.COMPONENT_ENABLED_STATE_ENABLED, PackageManager.DONT_KILL_APP);
            startActivity(new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        } catch (Throwable e) {
            homeFixing = false;
            homeHelp();
        } finally {
            try { pm.setComponentEnabledSetting(fake, PackageManager.COMPONENT_ENABLED_STATE_DISABLED, PackageManager.DONT_KILL_APP); } catch (Throwable ignored) { }
        }
    }

    /** Al volver de elegir: confirma o explica cómo hacerlo a mano. */
    private void homeResult() {
        if (!homeFixing) return;
        homeFixing = false;
        if (isDefaultHome()) toast("Done: Crux is your home screen");
        else homeHelp();
    }

    private void homeHelp() {
        new TB(this, dlg())
            .setTitle("Set Crux manually")
            .setMessage("Some head units do not show the chooser list. Try this:\n\n1. Press the Home button on the screen. If it asks which app to use, choose Crux → Always.\n2. If it doesn't ask: in system settings go to Apps → Default apps → Home screen and choose Crux.\n3. On Android 10 or newer, do not pick it inside factory settings (\"Launcher\", \"Interface\" or \"UI\"): on some brands that blocks opening other apps. On Android 4 to 9 that option is safe.\n\nIf your unit always boots to its factory menu, enable \"Open Crux at startup\" in Settings → System.")
            .setPositiveButton("Got it", null)
            .show();
    }

    private void openSlot(int idx) {
        String key = SLOTS[idx][0];
        if (launchSaved(key)) return;
        if ("settings".equals(key)) {
            openSystemSettings();
            return;
        }
        ResolveInfo r = find(SLOTS[idx][2], SLOTS[idx][3]);
        if (r != null) {
            launch(r);
        } else {
            toast("Couldn't find the " + SLOTS[idx][1] + " app. Choose it from the list.");
            pickFor(key, SLOTS[idx][1]);
        }
    }

    private void pickFor(final String key, String name) { pickFor(key, name, null); }

    private void pickFor(final String key, String name, final Runnable after) {
        List<String[]> extra = new ArrayList<String[]>();
        extra.add(new String[]{"auto", "↺  Automatic (default)", "restart_alt"});
        if ("nav_app".equals(key)) extra.add(new String[]{"internal", "★  On Crux map (built-in)", "navigation"});
        String[] pin = "nav_app".equals(key) ? NAV_PKGS : "music_app".equals(key) ? MUSIC_PKGS : null;
        pickApp("Which app opens “" + name + "»?", extra, pin, true, new TargetCb() { public void on(String target) {
            if ("auto".equals(target)) {
                prefs.edit().remove(key).apply();
                toast("Reset");
            } else if ("internal".equals(target)) {
                prefs.edit().putString(key, "internal").apply();
                toast("Saved: Map navigation");
            } else {
                String c = target.substring(4);
                prefs.edit().putString(key, c).apply();
                toast("Saved: " + labelOf(c));
            }
            refreshStates();
            if (after != null) after.run();
            else if (settingsView != null) showSettings(settingsCat);
        }});
    }

    private void openAndroidAuto() {
        if (launchSaved("aa")) return;
        String chosen = prefs.getString("conn_app", null);
        if (chosen != null && launchPkg(chosen)) return;
        List<String> c = connCandidates();
        if (chosen == null && c.size() > 1) {
            chooseConnection(new Runnable() { public void run() { openAndroidAuto(); } });
            return;
        }
        if (c.size() == 1 && launchPkg(c.get(0))) return;
        File apk = findApkOnUsb("revived");
        if (apk != null && compatible(apk)) {
            installFile(apk, "Open Headunit");
            return;
        }
        new TB(this, dlg())
            .setTitle("Android Auto")
            .setMessage("This head unit does not have built-in Android Auto.\n\nInstall the free “Open Headunit” app (github.com/andreknieriem/headunit-revived): copy its APK to a USB drive or Download and tap the button again. Then connect your phone via USB cable.")
            .setPositiveButton("Got it", null)
            .setNeutralButton("Choose app", new DialogInterface.OnClickListener() {
                public void onClick(DialogInterface d, int w) { pickFor("aa", "Android Auto"); }
            }).show();
    }

    // ── método de conexión del celular (lo elige el usuario) ──

    /** Apps de esta pantalla que pueden conectar el celular, en orden sugerido. */
    private List<String> connCandidates() {
        List<String> out = new ArrayList<String>();
        if (installed(PKG_HUR)) out.add(PKG_HUR);
        String nat = nativeProjectionApp();
        if (nat != null && !out.contains(nat)) out.add(nat);
        for (String p : CARPLAY_PKGS) if (installed(p) && !out.contains(p)) out.add(p);
        for (String p : USB_HOGS) if (installed(p) && !out.contains(p)) out.add(p);
        return out;
    }

    private String connDescription(String pkg) {
        if (PKG_HUR.equals(pkg)) return "Android Auto via USB cable (needs the Android Auto app on the phone)";
        if (pkg.startsWith("net.easyconn") || pkg.startsWith("com.carbit")) return "Screen mirroring (needs the CarbitLink app on the phone)";
        return "Android Auto / CarPlay built into the screen";
    }

    private void chooseConnection(final Runnable after) {
        final List<String> c = connCandidates();
        final List<String> items = new ArrayList<String>();
        for (String p : c) items.add(labelOf(p) + "\n" + connDescription(p));
        items.add("Another app…");
        new TB(this, dlg())
            .setTitle("How do you want to connect your phone?")
            .setItems(items.toArray(new String[0]), new DialogInterface.OnClickListener() {
                public void onClick(DialogInterface d, int w) {
                    if (w == c.size()) { pickFor("aa", "Android Auto"); return; }
                    prefs.edit().putString("conn_app", c.get(w)).remove("aa").apply();
                    usbWarned = false;
                    toast("Connection: " + labelOf(c.get(w)) + ". Change it by long-pressing the button.");
                    refreshStates();
                    if (settingsView != null) showSettings(settingsCat);
                    if (!USB_HOG_SET.contains(c.get(w))) guardUsb();
                    if (after != null) after.run();
                }
            })
            .setNegativeButton("Cancel", null)
            .show();
    }


    private void openBrowser() {
        if (launchSaved("web")) return;
        for (String p : new String[]{"org.mozilla.firefox", "org.mozilla.fennec_fdroid", "com.opera.mini.native",
                "com.opera.browser", PKG_WEB}) {
            if (launchPkg(p)) return;
        }
        File apk = findApkOnUsb("firefox", "navegador", "browser", "opera");
        if (apk != null && compatible(apk)) {
            installFile(apk, "the browser");
            return;
        }
        if (apk != null) toast("«" + apk.getName() + "” needs a newer Android than this screen has. Opening the factory browser.");
        if (launchPkg("com.android.browser")) return;
        ResolveInfo r = find("navegador|browser|internet", "browser");
        if (r != null) { launch(r); return; }
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse("http://www.google.com"))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        } catch (Exception e) {
            toast("No browser found. Long-press it to choose one.");
        }
    }

    /** true si el APK se puede instalar en esta versión de Android. */
    private boolean compatible(File apk) {
        try {
            return getPackageManager().getPackageArchiveInfo(apk.getAbsolutePath(), 0) != null;
        } catch (Throwable e) {
            return true;
        }
    }

    private boolean unknownSourcesOk() {
        if (SDK >= 26) {
            try {
                if (Modern.canInstall(this)) return true;
                toast("Allow “Install unknown apps” for Crux and tap again.");
                return false;
            } catch (Throwable e) { return true; }
        }
        try {
            if (Settings.Secure.getInt(getContentResolver(), Settings.Secure.INSTALL_NON_MARKET_APPS) == 1) return true;
        } catch (Exception e) {
            return true; // si no se puede leer, deja que el instalador decida
        }
        toast("Turn on “Unknown sources” and tap again.");
        try {
            startActivity(new Intent(Settings.ACTION_SECURITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        } catch (Exception ignored) { }
        return false;
    }

    private void installFromAsset(final String asset, final String name) {
        if (installing || !unknownSourcesOk()) return;
        installing = true;
        toast("Preparing " + name + "…");
        new Thread(new Runnable() {
            public void run() {
                File out = null;
                try {
                    File dir = getExternalFilesDir(null);
                    if (dir == null) dir = getFilesDir();
                    dir.mkdirs();
                    out = new File(dir, new File(asset).getName());
                    InputStream in = getAssets().open(asset);
                    OutputStream os = new FileOutputStream(out);
                    byte[] buf = new byte[65536];
                    int n;
                    while ((n = in.read(buf)) > 0) os.write(buf, 0, n);
                    os.close();
                    in.close();
                    out.setReadable(true, false);
                    dir.setExecutable(true, false);
                } catch (Exception e) {
                    out = null;
                }
                final File f = out;
                runOnUiThread(new Runnable() {
                    public void run() {
                        installing = false;
                        if (f == null) toast("Couldn't prepare " + name);
                        else installFile(f, name);
                    }
                });
            }
        }).start();
    }

    /**
     * true si el APK es StradaOS (mismo paquete) y, cuando el equipo deja leer la firma, está firmado con la misma
     * llave que la app instalada. Si la firma no se puede leer, Android igual exige la misma llave para actualizar
     * un paquete ya instalado, así que basta con que el paquete coincida.
     */
    boolean verifyApk(File f) {
        try {
            PackageManager pm = getPackageManager();
            android.content.pm.PackageInfo a = pm.getPackageArchiveInfo(f.getAbsolutePath(), PackageManager.GET_SIGNATURES);
            if (a == null || !getPackageName().equals(a.packageName)) return false;
            if (a.signatures == null || a.signatures.length == 0) return true;
            android.content.pm.PackageInfo me = pm.getPackageInfo(getPackageName(), PackageManager.GET_SIGNATURES);
            if (me.signatures == null || me.signatures.length == 0) return true;
            java.util.HashSet<String> mine = new java.util.HashSet<String>();
            for (android.content.pm.Signature sg : me.signatures) mine.add(sg.toCharsString());
            java.util.HashSet<String> theirs = new java.util.HashSet<String>();
            for (android.content.pm.Signature sg : a.signatures) theirs.add(sg.toCharsString());
            return mine.equals(theirs);
        } catch (Throwable e) {
            return false;
        }
    }

    private void installFile(File f, String name) {
        if (!unknownSourcesOk()) return;
        try {
            Intent i = new Intent(Intent.ACTION_VIEW);
            if (SDK >= 24) {
                i.setDataAndType(ApkProvider.share(f), "application/vnd.android.package-archive");
                i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            } else {
                i.setDataAndType(Uri.fromFile(f), "application/vnd.android.package-archive");
            }
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(i);
        } catch (Exception e) {
            toast("Couldn't open the installer for " + name);
        }
    }

    private File findApkOnUsb(String... keys) {
        String[] roots = {"/storage", "/mnt", "/mnt/media_rw", "/mnt/usb_storage", "/udisk", "/sdcard"};
        File dl = new File(android.os.Environment.getExternalStorageDirectory(), "Download");
        File hit0 = scanDir(dl, keys, 0);
        if (hit0 != null) return hit0;
        for (String r : roots) {
            File[] vols = new File(r).listFiles();
            if (vols == null) continue;
            for (File v : vols) {
                File hit = scanDir(v, keys, 2);
                if (hit != null) return hit;
            }
        }
        return null;
    }

    private File scanDir(File dir, String[] keys, int depth) {
        if (depth < 0 || dir == null || !dir.isDirectory()) return null;
        File[] fs = dir.listFiles();
        if (fs == null) return null;
        for (File f : fs) {
            String n = f.getName().toLowerCase(ES);
            if (f.isFile() && n.endsWith(".apk")) {
                for (String k : keys) if (n.contains(k)) return f;
            }
        }
        for (File f : fs) {
            if (f.isDirectory() && !f.getName().startsWith(".") && !"Android".equals(f.getName())) {
                File hit = scanDir(f, keys, depth - 1);
                if (hit != null) return hit;
            }
        }
        return null;
    }

    // ───────────────────────── cajón de apps ─────────────────────────

    private void openDrawer() {
        float keep = s;
        s = uiS;
        try { openDrawer0(); } finally { s = keep; }
    }

    private void openDrawer0() {
        if (drawer != null) return;
        loadApps();
        drawer = new FrameLayout(this);
        drawer.setBackgroundColor((BG & 0x00FFFFFF) | 0xF5000000);
        drawer.setClickable(true);

        TextView title = tv("Apps  ·  Android " + android.os.Build.VERSION.RELEASE + " (API " + android.os.Build.VERSION.SDK_INT + ")", 18, TEXT, true);
        FrameLayout.LayoutParams tlp = new FrameLayout.LayoutParams(-2, -2);
        tlp.leftMargin = (int) (28 * s);
        tlp.topMargin = (int) (20 * s);
        drawer.addView(title, tlp);

        // Apps ocultas (issue #6): no se muestran aquí, pero siguen instaladas y se pueden elegir para los botones.
        final java.util.HashSet<String> hidden = hiddenApps();
        final List<ResolveInfo> shown = new ArrayList<ResolveInfo>();
        for (ResolveInfo r : apps) if (!hidden.contains(compKey(r))) shown.add(r);
        int nHidden = apps.size() - shown.size();

        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        if (nHidden > 0) {
            TextView hid = tv(I18n.t("Hidden: " + nHidden), 15, SOFT, false);
            hid.setGravity(Gravity.CENTER);
            hid.setBackground(round(BTN, 18));
            hid.setPadding((int) (16 * s), (int) (8 * s), (int) (16 * s), (int) (8 * s));
            LinearLayout.LayoutParams hlp = new LinearLayout.LayoutParams(-2, -2);
            hlp.rightMargin = (int) (10 * s);
            bar.addView(hid, hlp);
            hid.setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) { manageHidden(new Runnable() { public void run() { closeDrawer(); openDrawer(); } }); }
            });
        }
        TextView close = tv("Close  ✕", 15, SOFT, false);
        close.setGravity(Gravity.CENTER);
        close.setBackground(round(BTN, 18));
        close.setPadding((int) (16 * s), (int) (8 * s), (int) (16 * s), (int) (8 * s));
        bar.addView(close, new LinearLayout.LayoutParams(-2, -2));
        FrameLayout.LayoutParams clp = new FrameLayout.LayoutParams(-2, -2);
        clp.gravity = Gravity.TOP | Gravity.RIGHT;
        clp.rightMargin = (int) (24 * s);
        clp.topMargin = (int) (16 * s);
        drawer.addView(bar, clp);
        close.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { closeDrawer(); }
        });

        final PackageManager pm = getPackageManager();
        GridView grid = new GridView(this);
        grid.setNumColumns(vertical ? 4 : 6);
        grid.setVerticalSpacing((int) (18 * s));
        grid.setSelector(new ColorDrawable(Color.TRANSPARENT));
        grid.setAdapter(new BaseAdapter() {
            public int getCount() { return shown.size(); }
            public Object getItem(int p) { return shown.get(p); }
            public long getItemId(int p) { return p; }
            public View getView(int p, View cv, ViewGroup parent) {
                LinearLayout cell;
                ImageView im;
                TextView lb;
                if (cv == null) {
                    float keep = s;
                    s = uiS;   // las celdas se crean después de abrir el cajón: mismo tamaño que el resto del cajón
                    cell = new LinearLayout(Main.this);
                    cell.setOrientation(LinearLayout.VERTICAL);
                    cell.setGravity(Gravity.CENTER_HORIZONTAL);
                    cell.setPadding(0, (int) (6 * s), 0, (int) (6 * s));
                    im = new ImageView(Main.this);
                    cell.addView(im, new LinearLayout.LayoutParams((int) (56 * s), (int) (56 * s)));
                    lb = tv("", 13, SOFT, false);
                    lb.setGravity(Gravity.CENTER);
                    lb.setPadding((int) (4 * s), (int) (8 * s), (int) (4 * s), 0);
                    cell.addView(lb, new LinearLayout.LayoutParams(-1, -2));
                    s = keep;
                } else {
                    cell = (LinearLayout) cv;
                    im = (ImageView) cell.getChildAt(0);
                    lb = (TextView) cell.getChildAt(1);
                }
                ResolveInfo r = shown.get(p);
                Drawable d = iconOf(r);
                im.setImageDrawable(d);
                lb.setText(r.loadLabel(pm));
                return cell;
            }
        });
        grid.setOnItemClickListener(new AdapterView.OnItemClickListener() {
            public void onItemClick(AdapterView<?> a, View v, int p, long id) {
                launch(shown.get(p));
            }
        });
        // Dejar presionada una app: ocultarla del cajón o abrir su información en Android.
        grid.setOnItemLongClickListener(new AdapterView.OnItemLongClickListener() {
            public boolean onItemLongClick(AdapterView<?> a, View v, int p, long id) {
                final ResolveInfo r = shown.get(p);
                new TB(Main.this, dlg())
                    .setTitle(String.valueOf(r.loadLabel(pm)))
                    .setItems(new String[]{"Hide from the drawer", "Uninstall", "App info"}, new DialogInterface.OnClickListener() {
                        public void onClick(DialogInterface d, int w) {
                            if (w == 0) {
                                java.util.HashSet<String> h = hiddenApps();
                                h.add(compKey(r));
                                saveHidden(h);
                                toast("Hidden. To show it again: Settings → Shortcuts & apps → Hidden apps");
                                closeDrawer();
                                openDrawer();
                            } else if (w == 1) {
                                // Android pide confirmar; las apps del sistema no se pueden quitar (Android lo avisa)
                                try {
                                    startActivity(new Intent(Intent.ACTION_DELETE, Uri.parse("package:" + r.activityInfo.packageName))
                                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
                                    closeDrawer();
                                } catch (Throwable e) { toast("Couldn't open the setting"); }
                            } else {
                                try {
                                    startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                        Uri.parse("package:" + r.activityInfo.packageName)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
                                } catch (Throwable e) { toast("Couldn't open the setting"); }
                            }
                        }
                    })
                    .setNegativeButton("Cancel", null)
                    .show();
                return true;
            }
        });
        FrameLayout.LayoutParams glp = new FrameLayout.LayoutParams(-1, -1);
        glp.topMargin = (int) (76 * s);
        glp.leftMargin = (int) (16 * s);
        glp.rightMargin = (int) (16 * s);
        drawer.addView(grid, glp);

        root.addView(drawer, new FrameLayout.LayoutParams(-1, -1));
    }

    // ── apps ocultas del cajón ──

    /** Clave de una app del cajón: paquete/actividad (una app puede tener varios íconos). */
    private static String compKey(ResolveInfo r) { return r.activityInfo.packageName + "/" + r.activityInfo.name; }

    private java.util.HashSet<String> hiddenApps() {
        java.util.HashSet<String> out = new java.util.HashSet<String>();
        for (String k : prefs.getString("hidden_apps", "").split("\n")) if (k.length() > 0) out.add(k);
        return out;
    }

    private void saveHidden(java.util.Set<String> set) {
        StringBuilder b = new StringBuilder();
        for (String k : set) { if (b.length() > 0) b.append('\n'); b.append(k); }
        prefs.edit().putString("hidden_apps", b.toString()).apply();
    }

    /** Lista de todas las apps con casillas y buscador para elegir cuáles se ocultan del cajón. */
    private void manageHidden(final Runnable after) {
        float keep = s;
        s = uiS;
        try { manageHidden0(after); } finally { s = keep; }
    }

    private void manageHidden0(final Runnable after) {
        loadApps();
        final PackageManager pm = getPackageManager();
        final java.util.HashSet<String> sel = hiddenApps();
        final HashMap<ResolveInfo, String> labels = new HashMap<ResolveInfo, String>();
        for (ResolveInfo r : apps) labels.put(r, String.valueOf(r.loadLabel(pm)));
        // primero las que ya están ocultas, luego el resto (ya vienen en orden alfabético)
        final List<ResolveInfo> all = new ArrayList<ResolveInfo>();
        for (ResolveInfo r : apps) if (sel.contains(compKey(r))) all.add(r);
        for (ResolveInfo r : apps) if (!sel.contains(compKey(r))) all.add(r);
        final List<ResolveInfo> view = new ArrayList<ResolveInfo>(all);
        final HashMap<String, Drawable> icons = new HashMap<String, Drawable>();
        final int fg = LIGHT ? 0xFF1A1A1A : Color.WHITE;

        final BaseAdapter ad = new BaseAdapter() {
            public int getCount() { return view.size(); }
            public Object getItem(int p) { return view.get(p); }
            public long getItemId(int p) { return p; }
            public View getView(int p, View cv, ViewGroup parent) {
                float keep = s;
                s = uiS;
                try { return row(p); } finally { s = keep; }
            }
            private View row(int p) {
                ResolveInfo r = view.get(p);
                String k = compKey(r);
                LinearLayout row = new LinearLayout(Main.this);
                row.setGravity(Gravity.CENTER_VERTICAL);
                row.setPadding((int) (8 * s), (int) (8 * s), (int) (8 * s), (int) (8 * s));
                Drawable d = icons.get(k);
                if (d == null) { try { d = iconOf(r); } catch (Throwable e) { d = null; } if (d != null) icons.put(k, d); }
                ImageView iv = new ImageView(Main.this);
                iv.setImageDrawable(d);
                iv.setScaleType(ImageView.ScaleType.FIT_CENTER);
                row.addView(iv, new LinearLayout.LayoutParams((int) (34 * s), (int) (34 * s)));
                TextView t = new TextView(Main.this);
                t.setText(labels.get(r));
                t.setTextColor(fg);
                t.setTextSize(TypedValue.COMPLEX_UNIT_PX, 17 * s);
                t.setSingleLine(true);
                t.setPadding((int) (14 * s), 0, (int) (8 * s), 0);
                row.addView(t, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
                android.widget.CheckBox cb = new android.widget.CheckBox(Main.this);
                cb.setChecked(sel.contains(k));
                cb.setClickable(false);
                cb.setFocusable(false);
                row.addView(cb, new LinearLayout.LayoutParams(-2, -2));
                return row;
            }
        };

        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        int pad = (int) (16 * s);
        box.setPadding(pad, pad / 2, pad, 0);
        final android.widget.EditText q = field();
        q.setSingleLine(true);
        q.setHint(I18n.t("Search apps"));
        box.addView(q, new LinearLayout.LayoutParams(-1, -2));
        android.widget.ListView lv = new android.widget.ListView(this);
        lv.setAdapter(ad);
        lv.setOnItemClickListener(new AdapterView.OnItemClickListener() {
            public void onItemClick(AdapterView<?> a, View v, int p, long id) {
                String k = compKey(view.get(p));
                if (!sel.remove(k)) sel.add(k);
                ad.notifyDataSetChanged();
            }
        });
        box.addView(lv, new LinearLayout.LayoutParams(-1, (int) (250 * s)));
        q.addTextChangedListener(new android.text.TextWatcher() {
            public void beforeTextChanged(CharSequence c, int a, int b, int d) { }
            public void onTextChanged(CharSequence c, int a, int b, int d) { }
            public void afterTextChanged(android.text.Editable e) {
                String f = e.toString().trim().toLowerCase(I18n.loc);
                view.clear();
                for (ResolveInfo r : all) if (f.length() == 0 || labels.get(r).toLowerCase(I18n.loc).contains(f)) view.add(r);
                ad.notifyDataSetChanged();
            }
        });

        new TB(this, dlg())
            .setTitle("Apps hidden from the drawer")
            .setView(box)
            .setPositiveButton("Save", new DialogInterface.OnClickListener() { public void onClick(DialogInterface d, int w) {
                // conserva las ocultas que ya no están instaladas (si se reinstalan, siguen ocultas)
                saveHidden(sel);
                toast(sel.isEmpty() ? I18n.t("All apps are shown") : I18n.t("Hidden apps: " + sel.size()));
                if (after != null) after.run();
            }})
            .setNegativeButton("Cancel", null)
            .show();
    }

    private void closeDrawer() {
        if (drawer != null) {
            root.removeView(drawer);
            drawer = null;
        }
    }
}
