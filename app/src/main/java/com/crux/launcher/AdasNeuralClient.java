package com.crux.launcher;

import android.annotation.TargetApi;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.content.SharedPreferences;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.IBinder;
import android.os.Looper;
import android.os.ParcelFileDescriptor;

import java.io.File;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/**
 * Tier 2 ADAS neural detector client communicating with the standalone Companion Engine APK
 * over explicit Binder transactions + SharedMemory/MemoryFile frame buffer.
 * Guarded for API 21+ and gracefully marks itself unavailable if unbound or missing.
 */
@TargetApi(21)
public class AdasNeuralClient implements AdasTypes.Detector {
    static final String PKG_COMPANION = "com.crux.launcher.adas";
    static final String PKG_COMPANION_DEBUG = "com.crux.launcher.adas.debug";
    static final String ACTION_ENGINE = "com.crux.launcher.adas.ENGINE";

    private static final int SHM_CAPACITY = AdasTypes.VisionFrame.NN_W * AdasTypes.VisionFrame.NN_H * 3;
    private static final long BIND_WAIT_MS = 3000L;

    private final Context app;
    private final Object lock = new Object();

    private volatile IBinder binder;
    private volatile boolean bound;
    private volatile boolean connecting;
    private volatile boolean initialized;
    private volatile boolean unavailable;
    private volatile String engineLabel = "";
    private volatile String lastDiag = "init";
    private int consecutiveDetErrors;

    private AdasNeuralIpc.SharedFrameBuffer sharedBuf;
    private CountDownLatch connectLatch;

    private final ServiceConnection conn = new ServiceConnection() {
        @Override
        public void onServiceConnected(ComponentName name, final IBinder service) {
            synchronized (lock) {
                binder = service;
                lastDiag = "connected";
            }
            new Thread(new Runnable() {
                @Override public void run() {
                    boolean ok = initRemoteSession(service);
                    synchronized (lock) {
                        connecting = false;
                        initialized = ok;
                        unavailable = !ok;
                        if (connectLatch != null) connectLatch.countDown();
                    }
                }
            }, "AdasNeuralInit").start();
        }

        @Override
        public void onServiceDisconnected(ComponentName name) {
            synchronized (lock) {
                binder = null;
                connecting = false;
                initialized = false;
                unavailable = true;
                lastDiag = "disconnected";
                if (connectLatch != null) connectLatch.countDown();
            }
        }
    };

    public AdasNeuralClient(Context context) {
        this.app = context.getApplicationContext();
        if (!canAttemptTier2(app)) {
            unavailable = true;
            return;
        }
        startBindAndWaitIfOffMain();
    }

    static boolean isSupported() {
        return Build.VERSION.SDK_INT >= 21;
    }

    static String findCompanionPackage(Context c) {
        if (c == null || !isSupported()) return null;
        PackageManager pm = c.getApplicationContext().getPackageManager();
        if (pm == null) return null;
        boolean debugApp = c.getPackageName().endsWith(".debug");
        String first = debugApp ? PKG_COMPANION_DEBUG : PKG_COMPANION;
        String second = debugApp ? PKG_COMPANION : PKG_COMPANION_DEBUG;
        if (isPkgInstalled(pm, first)) return first;
        if (isPkgInstalled(pm, second)) return second;
        return null;
    }

    public static boolean isCompanionInstalled(Context c) {
        return findCompanionPackage(c) != null;
    }

    static int companionVersionCode(Context c) {
        String pkg = findCompanionPackage(c);
        if (pkg == null) return 0;
        try {
            PackageInfo pi = c.getApplicationContext().getPackageManager().getPackageInfo(pkg, 0);
            return pi.versionCode;
        } catch (Throwable e) {
            return 0;
        }
    }

    /** Human-readable Companion Engine status for ADAS settings. */
    public static String companionStatus(Context c) {
        if (c == null) return "";
        if (!isSupported()) return I18n.t("Requires Android 5.0+");
        String pkg = findCompanionPackage(c);
        if (pkg == null) return I18n.t("Companion app not installed");
        try {
            PackageInfo pi = c.getApplicationContext().getPackageManager().getPackageInfo(pkg, 0);
            String ver = pi.versionName != null ? pi.versionName : "1.0";
            return I18n.t("Installed") + " (v" + ver + ")";
        } catch (Throwable e) {
            return I18n.t("Installed");
        }
    }

    private static boolean isPkgInstalled(PackageManager pm, String pkg) {
        try {
            pm.getPackageInfo(pkg, 0);
            return true;
        } catch (PackageManager.NameNotFoundException e) {
            return false;
        } catch (Throwable e) {
            return false;
        }
    }

    private static boolean canAttemptTier2(Context c) {
        return c != null && isSupported() && isCompanionInstalled(c) && AdasDownload.isReady(c);
    }

    public String getDiag() {
        return lastDiag;
    }

    public boolean isConnecting() {
        return connecting;
    }

    private void startBindAndWaitIfOffMain() {
        String pkg = findCompanionPackage(app);
        if (pkg == null) {
            lastDiag = "no-pkg";
            unavailable = true;
            return;
        }
        synchronized (lock) {
            if (bound && binder != null && binder.isBinderAlive()) return;
            connecting = true;
            unavailable = false;
            lastDiag = "binding";
            Intent intent = new Intent(ACTION_ENGINE);
            intent.setComponent(new ComponentName(pkg, "com.crux.launcher.adas.AdasEngineService"));
            intent.addFlags(Intent.FLAG_INCLUDE_STOPPED_PACKAGES);
            try {
                boolean requested = app.bindService(intent, conn, Context.BIND_AUTO_CREATE);
                bound = requested;
                if (!requested) {
                    connecting = false;
                    unavailable = true;
                    lastDiag = "bind=false";
                    return;
                }
            } catch (Throwable e) {
                Guard.log("AdasNeuralClient bind failed: " + e);
                bound = false;
                connecting = false;
                unavailable = true;
                lastDiag = "bind-ex:" + e.getClass().getSimpleName();
                return;
            }
        }
    }

    private boolean initRemoteSession(IBinder service) {
        if (service == null || !service.isBinderAlive()) return false;
        ParcelFileDescriptor detPfd = null;
        ParcelFileDescriptor lanePfd = null;
        try {
            File detFile = AdasDownload.detModelFile(app);
            File laneFile = AdasDownload.laneModelFile(app);
            if (!detFile.isFile() || !laneFile.isFile()) return false;

            detPfd = ParcelFileDescriptor.open(detFile, ParcelFileDescriptor.MODE_READ_ONLY);
            lanePfd = ParcelFileDescriptor.open(laneFile, ParcelFileDescriptor.MODE_READ_ONLY);

            String detSha = AdasDownload.detSha(app);
            String laneSha = AdasDownload.laneSha(app);

            synchronized (lock) {
                if (sharedBuf != null) sharedBuf.close();
                sharedBuf = AdasNeuralIpc.SharedFrameBuffer.create("crux_adas_frame", SHM_CAPACITY);
            }

            AdasNeuralIpc.InitResult initRes = AdasNeuralIpc.transactInit(
                    service,
                    detPfd,
                    lanePfd,
                    detSha,
                    laneSha,
                    AdasTypes.VisionFrame.NN_W,
                    AdasTypes.VisionFrame.NN_H,
                    3,
                    sharedBuf
            );
            if (initRes.status != 0) {
                lastDiag = "init=" + initRes.status + "(" + initRes.engineInfo + ")";
                Guard.log("AdasNeuralClient TX_INIT error status=" + initRes.status + " info=" + initRes.engineInfo);
                return false;
            }
            engineLabel = initRes.engineInfo != null ? initRes.engineInfo : "companion";
            lastDiag = "ok:" + engineLabel;
            consecutiveDetErrors = 0;
            return true;
        } catch (Throwable e) {
            lastDiag = "init-ex:" + e.getClass().getSimpleName();
            Guard.log("AdasNeuralClient initRemoteSession failed: " + e);
            return false;
        } finally {
            if (detPfd != null) try { detPfd.close(); } catch (Throwable ignored) { }
            if (lanePfd != null) try { lanePfd.close(); } catch (Throwable ignored) { }
        }
    }

    @Override
    public boolean isAvailable() {
        if (unavailable || !canAttemptTier2(app)) return false;
        IBinder b = binder;
        return initialized && b != null && b.isBinderAlive();
    }

    @Override
    public boolean isNeural() {
        return isAvailable();
    }

    @Override
    public void detect(AdasTypes.VisionFrame frame, AdasTypes.Calibration cal,
                       float speedKmh, AdasTypes.FrameState out) {
        if (out == null) return;
        if (frame == null || !isAvailable()) {
            out.tier2Active = false;
            return;
        }

        IBinder service = binder;
        AdasNeuralIpc.SharedFrameBuffer buf = sharedBuf;
        if (service == null || !service.isBinderAlive() || buf == null) {
            unavailable = true;
            out.tier2Active = false;
            return;
        }

        try {
            byte[] payload;
            int w;
            int h;
            int fmt;
            if (frame.rgb320 != null && frame.rgb320.length >= AdasTypes.VisionFrame.NN_W * AdasTypes.VisionFrame.NN_H * 3) {
                payload = frame.rgb320;
                w = AdasTypes.VisionFrame.NN_W;
                h = AdasTypes.VisionFrame.NN_H;
                fmt = AdasNeuralIpc.FMT_RGB888;
            } else {
                payload = frame.y8;
                w = AdasTypes.VisionFrame.W;
                h = AdasTypes.VisionFrame.H;
                fmt = AdasNeuralIpc.FMT_GRAY8;
            }

            int byteLen = Math.min(payload.length, buf.capacity);
            buf.writeFrame(payload, 0, byteLen);

            AdasNeuralIpc.DetectResult res = AdasNeuralIpc.transactDetect(
                    service, buf, byteLen, w, h, fmt, cal, speedKmh, frame.timestampMs
            );
            if (res.status != 0) {
                lastDiag = "det=" + res.status;
                if (!service.isBinderAlive() || ++consecutiveDetErrors >= 3) {
                    unavailable = true;
                }
                out.tier2Active = false;
                return;
            }
            consecutiveDetErrors = 0;

            out.tier2Active = true;
            out.procMs = res.procMs;
            out.objects = res.objects != null ? res.objects : new AdasTypes.DetectedObject[0];
            if (out.lane == null) out.lane = new AdasTypes.LaneState();
            out.lane.valid = res.laneValid;
            if (res.laneValid) {
                out.lane.confidence = res.laneConfidence;
                out.lane.leftTopX = res.leftTopX;
                out.lane.leftBotX = res.leftBotX;
                out.lane.rightTopX = res.rightTopX;
                out.lane.rightBotX = res.rightBotX;
                out.lane.curvature = res.curvature;
            }
            if (engineLabel.length() > 0 && (out.statusNote == null || out.statusNote.length() == 0)) {
                out.statusNote = engineLabel;
            }
        } catch (Throwable e) {
            lastDiag = "det-ex:" + e.getClass().getSimpleName();
            Guard.log("AdasNeuralClient detect failed: " + e);
            if (!service.isBinderAlive() || ++consecutiveDetErrors >= 3) {
                unavailable = true;
            }
            out.tier2Active = false;
        }
    }

    /**
     * Bridges an ISOC-only USB UVC camera file descriptor to the Companion Engine's native libuvc hook.
     * Returns true if the Companion accepted and opened the ISOC stream.
     */
    public boolean openIsocCamera(int usbFd, int vid, int pid, int width, int height, int fps) {
        if (!isAvailable() || usbFd < 0) return false;
        IBinder service = binder;
        if (service == null || !service.isBinderAlive()) {
            unavailable = true;
            return false;
        }
        ParcelFileDescriptor pfd = null;
        try {
            pfd = ParcelFileDescriptor.fromFd(usbFd);
            AdasNeuralIpc.IsocResult res = AdasNeuralIpc.transactOpenUvcIsoc(
                    service, pfd, vid, pid, width, height, fps
            );
            return res.status == 0;
        } catch (Throwable e) {
            Guard.log("AdasNeuralClient openIsocCamera failed: " + e);
            return false;
        } finally {
            if (pfd != null) try { pfd.close(); } catch (Throwable ignored) { }
        }
    }

    /** Queries Companion Engine metadata over TX_GET_INFO, or returns null if unbound. */
    public AdasNeuralIpc.EngineInfo queryInfo() {
        IBinder service = binder;
        if (service == null || !service.isBinderAlive()) return null;
        try {
            return AdasNeuralIpc.transactGetInfo(service);
        } catch (Throwable e) {
            return null;
        }
    }

    @Override
    public void release() {
        IBinder b;
        synchronized (lock) {
            b = binder;
            binder = null;
            initialized = false;
            unavailable = true;
            if (sharedBuf != null) {
                sharedBuf.close();
                sharedBuf = null;
            }
        }
        if (b != null && b.isBinderAlive()) {
            try { AdasNeuralIpc.transactRelease(b); } catch (Throwable ignored) { }
        }
        if (bound) {
            bound = false;
            try { app.unbindService(conn); } catch (Throwable ignored) { }
        }
    }
}
