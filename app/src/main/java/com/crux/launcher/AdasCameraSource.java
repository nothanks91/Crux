package com.crux.launcher;

import android.Manifest;
import android.app.Activity;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.SurfaceTexture;
import android.hardware.usb.UsbDevice;
import android.hardware.usb.UsbManager;
import android.os.Build;
import android.os.SystemClock;
import android.view.SurfaceHolder;

import java.util.ArrayList;
import java.util.List;

/**
 * Unified ADAS camera lifecycle router across USB UVC (API 16+ pure Java), Camera2 (API 21+ with
 * External USB HAL priority), Legacy Camera1 (API 16+), and the synthetic 12 FPS Demo generator.
 */
final class AdasCameraSource {
    static final String ACTION_USB_PERMISSION = "com.crux.launcher.ADAS_USB_PERMISSION";
    private static final long USB_PERMISSION_COOLDOWN_MS = 5000L;

    private static long usbAskedAt;

    static final class SourceChoice {
        final String id;
        final String label;
        final boolean available;

        SourceChoice(String id, String label, boolean available) {
            this.id = id;
            this.label = label;
            this.available = available;
        }
    }

    interface PermissionListener {
        void onCameraPermissionNeeded();
    }

    interface IsocOpener {
        boolean openIsoc(UsbDevice dev, AdasTypes.FrameSink sink);
        void stop();
    }

    private final Context ctx;
    private final AdasFramePool pool = new AdasFramePool();
    private volatile AdasTypes.FrameSink outerSink;
    private volatile PermissionListener permissionListener;
    private volatile IsocOpener isocOpener;

    private final AdasUvcStream uvcStream;
    private final AdasCam1Source cam1Source;
    private final AdasCam2Source cam2Source;
    private final AdasDemoSource demoSource;

    private String requestedSource = AdasTypes.SRC_AUTO;
    private String activeSource = "";
    private volatile boolean started;
    private volatile boolean isocActive;
    private boolean receiverRegistered;

    private SurfaceTexture curTex;
    private SurfaceHolder curHolder;

    private final AdasTypes.FrameSink proxySink = new AdasTypes.FrameSink() {
        @Override public AdasTypes.VisionFrame acquireVisionFrame() {
            AdasTypes.FrameSink s = outerSink;
            AdasTypes.VisionFrame vf = s != null ? s.acquireVisionFrame() : null;
            return vf != null ? vf : pool.acquireVisionFrame();
        }

        @Override public void onVisionFrame(AdasTypes.VisionFrame frame) {
            AdasTypes.FrameSink s = outerSink;
            if (s != null && frame != null) s.onVisionFrame(frame);
        }

        @Override public void onPreviewBitmap(Bitmap bmp) {
            AdasTypes.FrameSink s = outerSink;
            if (s != null && bmp != null) s.onPreviewBitmap(bmp);
        }

        @Override public void onCameraStatus(String status, boolean error) {
            AdasTypes.FrameSink s = outerSink;
            if (s != null) s.onCameraStatus(status, error);
        }
    };

    AdasCameraSource(Context context) {
        this.ctx = context.getApplicationContext();
        this.uvcStream = new AdasUvcStream(ctx, pool, proxySink);
        this.cam1Source = new AdasCam1Source(proxySink);
        this.cam2Source = Build.VERSION.SDK_INT >= 21 ? new AdasCam2Source(ctx, proxySink) : null;
        this.demoSource = new AdasDemoSource(pool, proxySink);

        this.uvcStream.setIsocListener(new AdasUvcStream.IsocListener() {
            @Override public void onIsocOnlyCamera(UsbDevice device) {
                handleIsocFallback(device);
            }
        });
    }

    AdasFramePool getPool() {
        return pool;
    }

    void setFrameSink(AdasTypes.FrameSink sink) {
        this.outerSink = sink;
    }

    void setPermissionListener(PermissionListener listener) {
        this.permissionListener = listener;
    }

    void setIsocOpener(IsocOpener opener) {
        this.isocOpener = opener;
    }

    void setSurface(SurfaceTexture st, SurfaceHolder sh) {
        this.curTex = st;
        this.curHolder = sh;
        cam1Source.setSurface(st, sh);
        if (cam2Source != null && Build.VERSION.SDK_INT >= 21) {
            cam2Source.setSurface(st, sh);
        }
    }

    static boolean hasCameraPermission(Context c) {
        if (Build.VERSION.SDK_INT < 23) return true;
        try {
            return c.checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED;
        } catch (Throwable ignored) {
            return false;
        }
    }

    static void requestCameraPermission(Activity a, int reqCode) {
        if (a == null || Build.VERSION.SDK_INT < 23) return;
        Modern.requestPermissions(a, reqCode, Manifest.permission.CAMERA);
    }

    static List<SourceChoice> listSources(Context c) {
        List<SourceChoice> list = new ArrayList<SourceChoice>();
        List<UsbDevice> uvcDevs = AdasUvcStream.findDevices(c);
        UsbDevice switchDvr = uvcDevs.isEmpty() ? AdasUvcStream.findModeSwitchDvr(c) : null;
        boolean hasUvc = !uvcDevs.isEmpty() || switchDvr != null;
        boolean hasCam2 = Build.VERSION.SDK_INT >= 21 && AdasCam2Source.hasAnyCamera(c);
        boolean hasCam1 = AdasCam1Source.hasAnyCamera();

        list.add(new SourceChoice(AdasTypes.SRC_AUTO,
                I18n.t("Auto (USB UVC → System)"), true));

        String uvcLabel;
        if (!uvcDevs.isEmpty()) {
            uvcLabel = I18n.t("USB UVC") + " · " + AdasUvcStream.label(uvcDevs.get(0));
        } else if (switchDvr != null) {
            uvcLabel = I18n.t("USB DVR") + " · " + AdasUvcStream.label(switchDvr);
        } else {
            List<UsbDevice> allUsb = AdasUvcStream.listAllUsbDevices(c);
            if (!allUsb.isEmpty()) {
                uvcLabel = I18n.t("USB UVC Camera") + " [" + AdasUvcStream.debugDescribe(allUsb.get(0)) + "]";
            } else if (!hasCameraPermission(c)) {
                uvcLabel = I18n.t("USB UVC Camera") + " (" + I18n.t("Grant Camera permission") + ")";
            } else {
                uvcLabel = I18n.t("USB UVC Camera") + " (0 USB)";
            }
        }
        list.add(new SourceChoice(AdasTypes.SRC_UVC, uvcLabel, hasUvc));

        if (Build.VERSION.SDK_INT >= 21) {
            String desc = AdasCam2Source.describeCameras(c);
            String cam2Label = desc.length() > 0
                    ? I18n.t("System Camera") + " (" + I18n.t(desc) + ")"
                    : I18n.t("System Camera (Camera2)");
            list.add(new SourceChoice(AdasTypes.SRC_CAM2, cam2Label, hasCam2));
        }

        list.add(new SourceChoice(AdasTypes.SRC_CAM1,
                I18n.t("Legacy Camera (API 16)"), hasCam1));
        list.add(new SourceChoice(AdasTypes.SRC_DEMO,
                I18n.t("Demo Simulation (12 FPS)"), true));
        return list;
    }

    synchronized void start(String sourceId) {
        if (sourceId == null || sourceId.length() == 0) sourceId = AdasTypes.SRC_AUTO;
        requestedSource = sourceId;
        started = true;
        registerUsbReceiver();
        stopActiveStream();

        if (AdasTypes.SRC_DEMO.equals(sourceId)) {
            startDemo();
        } else if (AdasTypes.SRC_UVC.equals(sourceId)) {
            startUvc(true);
        } else if (AdasTypes.SRC_CAM2.equals(sourceId)) {
            startCam2();
        } else if (AdasTypes.SRC_CAM1.equals(sourceId)) {
            startCam1();
        } else {
            startAuto();
        }
    }

    synchronized void stop() {
        started = false;
        stopActiveStream();
        unregisterUsbReceiver();
    }

    synchronized void release() {
        stop();
        pool.recycle();
    }

    String getRequestedSource() {
        return requestedSource;
    }

    String getActiveSource() {
        return activeSource;
    }

    boolean isRunning() {
        return started && (uvcStream.isRunning() || isocActive || cam1Source.isRunning()
                || (cam2Source != null && cam2Source.isRunning()) || demoSource.isRunning());
    }

    private void startAuto() {
        List<UsbDevice> uvcDevs = AdasUvcStream.findDevices(ctx);
        if (!uvcDevs.isEmpty()) {
            UsbDevice dev = uvcDevs.get(0);
            UsbManager m = (UsbManager) ctx.getSystemService(Context.USB_SERVICE);
            if (m != null && m.hasPermission(dev)) {
                if (uvcStream.start(dev)) {
                    activeSource = AdasTypes.SRC_UVC;
                    return;
                }
            } else if (m != null) {
                askUsbPermission(dev, false);
                proxySink.onCameraStatus(I18n.t("Allow USB camera access…"), false);
                // Fall back to system camera meanwhile if available
                if (tryStartSystemCameraQuiet()) return;
                return;
            }
        } else {
            UsbDevice switchDvr = AdasUvcStream.findModeSwitchDvr(ctx);
            if (switchDvr != null) {
                startModeSwitchDvr(switchDvr, false);
                return;
            }
        }
        if (tryStartSystemCameraQuiet()) return;

        if ((Build.VERSION.SDK_INT >= 21 && AdasCam2Source.hasAnyCamera(ctx)) || AdasCam1Source.hasAnyCamera()) {
            if (!hasCameraPermission(ctx)) {
                proxySink.onCameraStatus(I18n.t("Camera permission required"), true);
                PermissionListener pl = permissionListener;
                if (pl != null) pl.onCameraPermissionNeeded();
                return;
            }
        }
        proxySink.onCameraStatus(I18n.t("No camera detected — select Demo or plug USB camera"), true);
    }

    private boolean tryStartSystemCameraQuiet() {
        if (!hasCameraPermission(ctx)) return false;
        if (cam2Source != null && Build.VERSION.SDK_INT >= 21 && AdasCam2Source.hasAnyCamera(ctx)) {
            cam2Source.setSurface(curTex, curHolder);
            if (cam2Source.start()) {
                activeSource = AdasTypes.SRC_CAM2;
                return true;
            }
        }
        if (AdasCam1Source.hasAnyCamera()) {
            cam1Source.setSurface(curTex, curHolder);
            if (cam1Source.start()) {
                activeSource = AdasTypes.SRC_CAM1;
                return true;
            }
        }
        return false;
    }

    private void startUvc(boolean explicit) {
        if (Build.VERSION.SDK_INT >= 28 && !hasCameraPermission(ctx)) {
            proxySink.onCameraStatus(I18n.t("Camera permission required for USB camera"), true);
            PermissionListener pl = permissionListener;
            if (pl != null) pl.onCameraPermissionNeeded();
            return;
        }
        List<UsbDevice> uvcDevs = AdasUvcStream.findDevices(ctx);
        if (uvcDevs.isEmpty()) {
            UsbDevice switchDvr = AdasUvcStream.findModeSwitchDvr(ctx);
            if (switchDvr != null) {
                startModeSwitchDvr(switchDvr, explicit);
                return;
            }
            List<UsbDevice> allUsb = AdasUvcStream.listAllUsbDevices(ctx);
            if (!allUsb.isEmpty()) {
                proxySink.onCameraStatus("USB seen (non-UVC): " + AdasUvcStream.debugDescribe(allUsb.get(0)), true);
            } else {
                proxySink.onCameraStatus(I18n.t("No USB UVC camera connected"), true);
            }
            return;
        }
        UsbDevice dev = uvcDevs.get(0);
        UsbManager m = (UsbManager) ctx.getSystemService(Context.USB_SERVICE);
        if (m == null) {
            proxySink.onCameraStatus(I18n.t("USB host unavailable"), true);
            return;
        }
        if (!m.hasPermission(dev)) {
            askUsbPermission(dev, explicit);
            proxySink.onCameraStatus(I18n.t("Waiting for USB camera permission…"), false);
            return;
        }
        if (uvcStream.start(dev)) {
            activeSource = AdasTypes.SRC_UVC;
        }
    }

    private void startModeSwitchDvr(final UsbDevice dev, boolean explicit) {
        UsbManager m = (UsbManager) ctx.getSystemService(Context.USB_SERVICE);
        if (m == null) {
            proxySink.onCameraStatus(I18n.t("USB host unavailable"), true);
            return;
        }
        if (!m.hasPermission(dev)) {
            askUsbPermission(dev, explicit);
            proxySink.onCameraStatus(I18n.t("Allow USB access to switch dashcam to video mode…"), false);
            return;
        }
        proxySink.onCameraStatus(I18n.t("Switching USB dashcam from storage to video mode…"), false);
        new Thread(new Runnable() {
            @Override public void run() {
                int st = AdasUvcStream.sendScsiEjectModeSwitch(ctx, dev);
                for (int i = 0; i < 12 && started; i++) {
                    try { Thread.sleep(400); } catch (InterruptedException e) { return; }
                    List<UsbDevice> uvc = AdasUvcStream.findDevices(ctx);
                    if (!uvc.isEmpty()) {
                        start(requestedSource);
                        return;
                    }
                }
                if (started) {
                    proxySink.onCameraStatus(
                            "Dashcam stayed in storage mode (1B3F:8301, csw=" + st + ") — uses proprietary XCDVR protocol", true);
                }
            }
        }, "AdasUsbSwitch").start();
    }

    private void startCam2() {
        if (cam2Source == null || Build.VERSION.SDK_INT < 21) {
            startCam1();
            return;
        }
        if (!hasCameraPermission(ctx)) {
            proxySink.onCameraStatus(I18n.t("Camera permission required"), true);
            PermissionListener pl = permissionListener;
            if (pl != null) pl.onCameraPermissionNeeded();
            return;
        }
        cam2Source.setSurface(curTex, curHolder);
        if (cam2Source.start()) {
            activeSource = AdasTypes.SRC_CAM2;
        }
    }

    private void startCam1() {
        if (!hasCameraPermission(ctx)) {
            proxySink.onCameraStatus(I18n.t("Camera permission required"), true);
            PermissionListener pl = permissionListener;
            if (pl != null) pl.onCameraPermissionNeeded();
            return;
        }
        cam1Source.setSurface(curTex, curHolder);
        if (cam1Source.start()) {
            activeSource = AdasTypes.SRC_CAM1;
        }
    }

    private void startDemo() {
        if (demoSource.start()) {
            activeSource = AdasTypes.SRC_DEMO;
        }
    }

    private void stopActiveStream() {
        uvcStream.stop();
        cam1Source.stop();
        if (cam2Source != null && Build.VERSION.SDK_INT >= 21) cam2Source.stop();
        demoSource.stop();
        IsocOpener iso = isocOpener;
        if (iso != null) {
            try { iso.stop(); } catch (Throwable ignored) { }
        }
        isocActive = false;
        activeSource = "";
    }

    private synchronized void handleIsocFallback(UsbDevice device) {
        if (!started) return;
        IsocOpener iso = isocOpener;
        if (iso != null && iso.openIsoc(device, proxySink)) {
            isocActive = true;
            activeSource = AdasTypes.SRC_UVC;
            return;
        }
        if (AdasTypes.SRC_AUTO.equals(requestedSource)) {
            if (tryStartSystemCameraQuiet()) return;
        }
        if (Build.VERSION.SDK_INT >= 21 && !AdasNeuralClient.isCompanionInstalled(ctx)) {
            proxySink.onCameraStatus(
                    I18n.t("USB camera needs Crux ADAS Engine APK (Settings → ADAS)"), true);
        } else {
            proxySink.onCameraStatus(
                    I18n.t("USB camera uses ISOC — update Crux ADAS Engine APK"), true);
        }
    }

    private void askUsbPermission(UsbDevice dev, boolean force) {
        long now = SystemClock.elapsedRealtime();
        if (!force && usbAskedAt != 0 && (now - usbAskedAt) < USB_PERMISSION_COOLDOWN_MS) {
            return;
        }
        try {
            UsbManager m = (UsbManager) ctx.getSystemService(Context.USB_SERVICE);
            if (m == null || m.hasPermission(dev)) return;
            usbAskedAt = now;
            Intent i = new Intent(ACTION_USB_PERMISSION).setPackage(ctx.getPackageName());
            int flags = (Canal.PLAY && Build.VERSION.SDK_INT >= 31) ? 0x02000000 /* FLAG_MUTABLE */ : 0;
            PendingIntent pi = PendingIntent.getBroadcast(ctx, 0, i, flags);
            m.requestPermission(dev, pi);
        } catch (Throwable ignored) { }
    }

    private void registerUsbReceiver() {
        if (receiverRegistered) return;
        try {
            IntentFilter f = new IntentFilter();
            f.addAction(ACTION_USB_PERMISSION);
            f.addAction(UsbManager.ACTION_USB_DEVICE_ATTACHED);
            f.addAction(UsbManager.ACTION_USB_DEVICE_DETACHED);
            if (Canal.PLAY && Build.VERSION.SDK_INT >= 33) {
                ctx.registerReceiver(usbReceiver, f, 2 /* RECEIVER_EXPORTED */);
            } else {
                ctx.registerReceiver(usbReceiver, f);
            }
            receiverRegistered = true;
        } catch (Throwable ignored) { }
    }

    private void unregisterUsbReceiver() {
        if (!receiverRegistered) return;
        try { ctx.unregisterReceiver(usbReceiver); } catch (Throwable ignored) { }
        receiverRegistered = false;
    }

    private final BroadcastReceiver usbReceiver = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) {
            if (!started || intent == null) return;
            String act = intent.getAction();
            UsbDevice dev = intent.getParcelableExtra(UsbManager.EXTRA_DEVICE);
            if (ACTION_USB_PERMISSION.equals(act)) {
                boolean granted = intent.getBooleanExtra(UsbManager.EXTRA_PERMISSION_GRANTED, false);
                if (granted && dev != null && AdasUvcStream.isUvcDevice(dev)
                        && (AdasTypes.SRC_AUTO.equals(requestedSource) || AdasTypes.SRC_UVC.equals(requestedSource))) {
                    stopActiveStream();
                    if (uvcStream.start(dev)) activeSource = AdasTypes.SRC_UVC;
                } else if (granted && dev != null && AdasUvcStream.isModeSwitchDvr(dev)
                        && (AdasTypes.SRC_AUTO.equals(requestedSource) || AdasTypes.SRC_UVC.equals(requestedSource))) {
                    startModeSwitchDvr(dev, true);
                } else if (!granted && AdasTypes.SRC_UVC.equals(requestedSource)) {
                    proxySink.onCameraStatus(I18n.t("USB camera permission denied"), true);
                }
            } else if (UsbManager.ACTION_USB_DEVICE_ATTACHED.equals(act)) {
                if (dev != null && AdasUvcStream.isUvcDevice(dev)
                        && (AdasTypes.SRC_AUTO.equals(requestedSource) || AdasTypes.SRC_UVC.equals(requestedSource))
                        && !AdasTypes.SRC_UVC.equals(activeSource)) {
                    start(requestedSource);
                }
            } else if (UsbManager.ACTION_USB_DEVICE_DETACHED.equals(act)) {
                UsbDevice cur = uvcStream.getActiveDevice();
                if ((cur != null && dev != null && cur.getDeviceId() == dev.getDeviceId())
                        || (isocActive && dev != null && AdasUvcStream.isUvcDevice(dev))) {
                    stopActiveStream();
                    if (AdasTypes.SRC_AUTO.equals(requestedSource)) {
                        if (!tryStartSystemCameraQuiet()) {
                            proxySink.onCameraStatus(I18n.t("USB camera unplugged"), true);
                        }
                    } else {
                        proxySink.onCameraStatus(I18n.t("USB camera unplugged"), true);
                    }
                }
            }
        }
    };
}
