package com.crux.launcher;

import android.annotation.TargetApi;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.hardware.usb.UsbDevice;
import android.hardware.usb.UsbDeviceConnection;
import android.hardware.usb.UsbInterface;
import android.hardware.usb.UsbManager;
import android.os.Build;
import android.os.IBinder;
import android.os.ParcelFileDescriptor;

import java.io.FileInputStream;
import java.io.IOException;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/**
 * Bridges ISOC-only USB UVC dashcams (most aftermarket car DVRs like XCDVR1/eOWLRCDMARE,
 * Novatek, Generalplus, Sunplus) to the Companion Engine's native Linux usbdevfs ISOC streamer.
 * Works on Android 5.0+ whenever Crux ADAS Engine APK is installed (even without Tier 2 models).
 */
@TargetApi(21)
final class AdasIsocBridge implements AdasCameraSource.IsocOpener {
    private static final int MAX_FRAME_BYTES = 768 * 1024;
    private static final long BIND_WAIT_MS = 1200L;

    private final Context app;
    private final AdasFramePool pool;

    private volatile boolean running;
    private Thread readerThread;
    private UsbDeviceConnection activeConn;
    private UsbInterface activeVc;
    private UsbInterface activeVs;
    private ParcelFileDescriptor readPipePfd;
    private IBinder activeBinder;
    private ServiceConnection activeServiceConn;
    private AdasUvcStream decoderHelper;

    AdasIsocBridge(Context context, AdasFramePool pool) {
        this.app = context.getApplicationContext();
        this.pool = pool;
    }

    @Override
    public synchronized boolean openIsoc(final UsbDevice dev, final AdasTypes.FrameSink sink) {
        if (dev == null || sink == null || Build.VERSION.SDK_INT < 21) return false;
        String pkg = AdasNeuralClient.findCompanionPackage(app);
        if (pkg == null) {
            sink.onCameraStatus(I18n.t("USB camera needs Crux ADAS Engine APK (Settings → ADAS)"), true);
            return false;
        }
        stop();

        UsbManager usbMgr = (UsbManager) app.getSystemService(Context.USB_SERVICE);
        if (usbMgr == null || !usbMgr.hasPermission(dev)) {
            return false;
        }

        // Bind to Companion Engine service on a worker thread (we are already on AdasUvcStream thread)
        final CountDownLatch latch = new CountDownLatch(1);
        final IBinder[] binderBox = new IBinder[1];
        ServiceConnection sc = new ServiceConnection() {
            @Override public void onServiceConnected(ComponentName name, IBinder service) {
                binderBox[0] = service;
                latch.countDown();
            }

            @Override public void onServiceDisconnected(ComponentName name) {
                activeBinder = null;
            }
        };

        Intent intent = new Intent(AdasNeuralClient.ACTION_ENGINE).setPackage(pkg);
        boolean bound = false;
        try {
            bound = app.bindService(intent, sc, Context.BIND_AUTO_CREATE);
            if (!bound || !latch.await(BIND_WAIT_MS, TimeUnit.MILLISECONDS) || binderBox[0] == null) {
                if (bound) try { app.unbindService(sc); } catch (Throwable ignored) { }
                return false;
            }
        } catch (Throwable t) {
            if (bound) try { app.unbindService(sc); } catch (Throwable ignored) { }
            Guard.log("AdasIsocBridge bind failed: " + t);
            return false;
        }

        IBinder binder = binderBox[0];
        UsbDeviceConnection conn = null;
        UsbInterface vcIface = null;
        UsbInterface vsIface = null;
        ParcelFileDescriptor[] pipe = null;
        ParcelFileDescriptor usbDup = null;

        try {
            conn = usbMgr.openDevice(dev);
            if (conn == null) {
                app.unbindService(sc);
                return false;
            }

            for (int i = 0; i < dev.getInterfaceCount(); i++) {
                UsbInterface iface = dev.getInterface(i);
                if (iface.getInterfaceClass() != AdasUvcStream.USB_CLASS_VIDEO) continue;
                int sub = iface.getInterfaceSubclass();
                if (sub == 0x01 && vcIface == null) vcIface = iface;
                else if (sub == 0x02 && vsIface == null) vsIface = iface;
            }
            if (vsIface == null) {
                conn.close();
                app.unbindService(sc);
                return false;
            }

            byte[] rawDesc = null;
            try { rawDesc = conn.getRawDescriptors(); } catch (Throwable ignored) { }
            AdasUvcStream.DescriptorInfo desc = AdasUvcStream.parseDescriptors(rawDesc);
            final AdasUvcStream.Mode mode = desc.pickBestMode();

            if (vcIface != null) conn.claimInterface(vcIface, true);
            if (!conn.claimInterface(vsIface, true)) {
                if (vcIface != null) try { conn.releaseInterface(vcIface); } catch (Throwable ignored) { }
                conn.close();
                app.unbindService(sc);
                sink.onCameraStatus(I18n.t("USB camera busy (close other DVR app)"), true);
                return false;
            }

            int vsIfaceId = vsIface.getId();
            int maxPayload = AdasUvcStream.negotiateProbeCommitPayload(conn, vsIfaceId, mode);
            if (maxPayload < 0) {
                conn.releaseInterface(vsIface);
                if (vcIface != null) try { conn.releaseInterface(vcIface); } catch (Throwable ignored) { }
                conn.close();
                app.unbindService(sc);
                sink.onCameraStatus(I18n.t("USB camera negotiation failed"), true);
                return false;
            }

            AdasUvcStream.IsocAlt alt = desc.pickIsocAlt(vsIfaceId, maxPayload);
            if (alt == null) {
                conn.releaseInterface(vsIface);
                if (vcIface != null) try { conn.releaseInterface(vcIface); } catch (Throwable ignored) { }
                conn.close();
                app.unbindService(sc);
                return false;
            }

            pipe = ParcelFileDescriptor.createPipe();
            usbDup = ParcelFileDescriptor.fromFd(conn.getFileDescriptor());

            AdasNeuralIpc.IsocResult res = AdasNeuralIpc.transactStartUvcIsoc(
                    binder, usbDup, pipe[1], vsIfaceId, alt.altSetting, alt.epAddr,
                    alt.maxPacketSize, mode.mjpeg);

            try { usbDup.close(); } catch (Throwable ignored) { }
            usbDup = null;
            try { pipe[1].close(); } catch (Throwable ignored) { }
            pipe[1] = null;

            if (res.status != 0) {
                try { pipe[0].close(); } catch (Throwable ignored) { }
                conn.releaseInterface(vsIface);
                if (vcIface != null) try { conn.releaseInterface(vcIface); } catch (Throwable ignored) { }
                conn.close();
                app.unbindService(sc);
                Guard.log("AdasIsocBridge start failed: status=" + res.status + " msg=" + res.message);
                sink.onCameraStatus(I18n.t("Update Crux ADAS Engine APK (Settings → ADAS)"), true);
                return false;
            }

            activeConn = conn;
            activeVc = vcIface;
            activeVs = vsIface;
            readPipePfd = pipe[0];
            activeBinder = binder;
            activeServiceConn = sc;
            decoderHelper = new AdasUvcStream(app, pool, sink);
            running = true;

            sink.onCameraStatus("USB ISOC · " + mode.width + "x" + mode.height + (mode.mjpeg ? " MJPEG" : " YUY2"), false);

            final ParcelFileDescriptor rPfd = readPipePfd;
            final AdasUvcStream dec = decoderHelper;
            readerThread = new Thread(new Runnable() {
                @Override public void run() {
                    readLoop(rPfd, dec, mode, sink);
                }
            }, "AdasIsocReader");
            readerThread.setPriority(Thread.NORM_PRIORITY + 1);
            readerThread.start();
            return true;
        } catch (Throwable t) {
            Guard.log("AdasIsocBridge openIsoc crash: " + t);
            if (usbDup != null) try { usbDup.close(); } catch (Throwable ignored) { }
            if (pipe != null) {
                if (pipe[0] != null) try { pipe[0].close(); } catch (Throwable ignored) { }
                if (pipe[1] != null) try { pipe[1].close(); } catch (Throwable ignored) { }
            }
            if (conn != null) {
                try { if (vsIface != null) conn.releaseInterface(vsIface); } catch (Throwable ignored) { }
                try { if (vcIface != null) conn.releaseInterface(vcIface); } catch (Throwable ignored) { }
                try { conn.close(); } catch (Throwable ignored) { }
            }
            try { app.unbindService(sc); } catch (Throwable ignored) { }
            return false;
        }
    }

    private void readLoop(ParcelFileDescriptor rPfd, AdasUvcStream dec,
                          AdasUvcStream.Mode mode, AdasTypes.FrameSink sink) {
        byte[] hdr = new byte[4];
        byte[] frameBuf = new byte[MAX_FRAME_BYTES];
        FileInputStream fis = new FileInputStream(rPfd.getFileDescriptor());
        try {
            while (running) {
                if (!readFully(fis, hdr, 4)) break;
                int len = (hdr[0] & 0xFF)
                        | ((hdr[1] & 0xFF) << 8)
                        | ((hdr[2] & 0xFF) << 16)
                        | ((hdr[3] & 0xFF) << 24);
                if (len <= 0 || len > frameBuf.length) break;
                if (!readFully(fis, frameBuf, len)) break;
                if (running) {
                    dec.decodeAndEmit(frameBuf, len, mode);
                }
            }
        } catch (Throwable t) {
            if (running) {
                Guard.log("AdasIsocBridge readLoop ended: " + t);
                sink.onCameraStatus(I18n.t("USB camera disconnected"), true);
            }
        } finally {
            try { fis.close(); } catch (Throwable ignored) { }
            dec.releaseDecoders();
            running = false;
        }
    }

    private static boolean readFully(FileInputStream fis, byte[] buf, int len) throws IOException {
        int got = 0;
        while (got < len) {
            int n = fis.read(buf, got, len - got);
            if (n <= 0) return false;
            got += n;
        }
        return true;
    }

    @Override
    public synchronized void stop() {
        running = false;
        IBinder b = activeBinder;
        activeBinder = null;
        if (b != null && b.isBinderAlive()) {
            try { AdasNeuralIpc.transactStopUvcIsoc(b); } catch (Throwable ignored) { }
        }
        if (readPipePfd != null) {
            try { readPipePfd.close(); } catch (Throwable ignored) { }
            readPipePfd = null;
        }
        Thread t = readerThread;
        readerThread = null;
        if (t != null) {
            t.interrupt();
            try { t.join(600); } catch (InterruptedException ignored) { }
        }
        if (decoderHelper != null) {
            decoderHelper.releaseDecoders();
            decoderHelper = null;
        }
        if (activeConn != null) {
            try { if (activeVs != null) activeConn.releaseInterface(activeVs); } catch (Throwable ignored) { }
            try { if (activeVc != null) activeConn.releaseInterface(activeVc); } catch (Throwable ignored) { }
            try { activeConn.close(); } catch (Throwable ignored) { }
            activeConn = null;
            activeVs = null;
            activeVc = null;
        }
        if (activeServiceConn != null) {
            try { app.unbindService(activeServiceConn); } catch (Throwable ignored) { }
            activeServiceConn = null;
        }
    }
}
