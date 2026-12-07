package com.crux.launcher;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.hardware.usb.UsbConfiguration;
import android.hardware.usb.UsbConstants;
import android.hardware.usb.UsbDevice;
import android.hardware.usb.UsbDeviceConnection;
import android.hardware.usb.UsbEndpoint;
import android.hardware.usb.UsbInterface;
import android.hardware.usb.UsbManager;
import android.os.Build;
import android.os.SystemClock;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Pure-Java USB Video Class (UVC 1.1) bulk streamer using Android USB Host APIs (API 16+, zero .so libs).
 * Explicitly skips ELM327/serial devices ({@link UsbSerial#chip(UsbDevice)} != 0), parses raw UVC
 * descriptors for MJPEG/YUY2 modes, runs VS_PROBE/VS_COMMIT control transfers, strips 2..12-byte
 * UVC payload headers, detects ISOC-only webcams cleanly, and handles 1500 ms USB brownout reclaim.
 */
final class AdasUvcStream {
    static final int USB_CLASS_VIDEO = 0x0E;
    static final int USB_CLASS_MISC_IAD = 0xEF;
    static final int USB_CLASS_MASS_STORAGE = 0x08;
    private static final int VID_GENERALPLUS = 0x1B3F;
    private static final int PID_GENERALPLUS_MSDC = 0x8301;
    private static final int VS_SUBCLASS_CONTROL = 0x01;
    private static final int VS_SUBCLASS_STREAMING = 0x02;

    private static final int CS_INTERFACE = 0x24;
    private static final int VS_INPUT_HEADER = 0x01;
    private static final int VS_FORMAT_UNCOMPRESSED = 0x04;
    private static final int VS_FRAME_UNCOMPRESSED = 0x05;
    private static final int VS_FORMAT_MJPEG = 0x06;
    private static final int VS_FRAME_MJPEG = 0x07;

    private static final int UVC_SET_CUR = 0x01;
    private static final int UVC_GET_CUR = 0x81;
    private static final int VS_PROBE_CONTROL = 0x0100;
    private static final int VS_COMMIT_CONTROL = 0x0200;

    private static final int BROWNOUT_WAIT_MS = 1500;
    private static final int MAX_RECLAIMS = 3;
    private static final int MAX_FRAME_BYTES = 768 * 1024;
    private static final int BULK_BUF_BYTES = 16 * 1024;

    interface IsocListener {
        void onIsocOnlyCamera(UsbDevice device);
    }

    static final class IsocAlt {
        int ifaceNum;
        int altSetting;
        int epAddr;
        int maxPacketSize;
    }

    static final class Mode {
        int formatIndex;
        int frameIndex;
        int width;
        int height;
        int interval100ns;
        boolean mjpeg;
    }

    private final Context ctx;
    private final AdasFramePool pool;
    private final AdasTypes.FrameSink sink;
    private IsocListener isocListener;

    private volatile boolean running;
    private Thread thread;
    private UsbDevice activeDevice;

    // Reusable buffers on the UVC worker thread
    private final Bitmap[] mjpegReuse = new Bitmap[2];
    private int mjpegReuseIdx;
    private byte[] mjpegDhtBuf;

    AdasUvcStream(Context ctx, AdasFramePool pool, AdasTypes.FrameSink sink) {
        this.ctx = ctx.getApplicationContext();
        this.pool = pool;
        this.sink = sink;
    }

    void setIsocListener(IsocListener listener) {
        this.isocListener = listener;
    }

    /**
     * Returns true if the USB device exposes a Video class (0x0E) interface on any configuration.
     */
    static boolean isUvcDevice(UsbDevice d) {
        if (d == null) return false;
        for (int i = 0; i < d.getInterfaceCount(); i++) {
            UsbInterface iface = d.getInterface(i);
            if (iface.getInterfaceClass() == USB_CLASS_VIDEO) return true;
        }
        if (Build.VERSION.SDK_INT >= 21) {
            try {
                int cfgCount = d.getConfigurationCount();
                for (int c = 0; c < cfgCount; c++) {
                    UsbConfiguration cfg = d.getConfiguration(c);
                    if (cfg == null) continue;
                    for (int i = 0; i < cfg.getInterfaceCount(); i++) {
                        if (cfg.getInterface(i).getInterfaceClass() == USB_CLASS_VIDEO) return true;
                    }
                }
            } catch (Throwable ignored) { }
        }
        return false;
    }

    /**
     * Returns true if the USB device is a known dual-mode USB DVR currently stuck in Mass Storage
     * (virtual CD-ROM / MSDC) mode (e.g. Generalplus 1B3F:8301 / eOWLRCDMARE-ASMC).
     */
    static boolean isModeSwitchDvr(UsbDevice d) {
        if (d == null || isUvcDevice(d)) return false;
        if (d.getVendorId() == VID_GENERALPLUS && d.getProductId() == PID_GENERALPLUS_MSDC) {
            for (int i = 0; i < d.getInterfaceCount(); i++) {
                if (d.getInterface(i).getInterfaceClass() == USB_CLASS_MASS_STORAGE) return true;
            }
        }
        return false;
    }

    static UsbDevice findModeSwitchDvr(Context c) {
        try {
            UsbManager m = (UsbManager) c.getSystemService(Context.USB_SERVICE);
            if (m == null || m.getDeviceList() == null) return null;
            for (UsbDevice d : m.getDeviceList().values()) {
                if (isModeSwitchDvr(d)) return d;
            }
        } catch (Throwable ignored) { }
        return null;
    }

    /**
     * Sends a standard SCSI START STOP UNIT (Eject: 0x1B 00 00 00 02 00) CBW over Bulk-Only
     * Transport to switch a dual-mode USB DVR out of Mass Storage / virtual CD-ROM mode into UVC.
     * Returns the CSW status byte (0 = success), or negative on transport error.
     */
    static int sendScsiEjectModeSwitch(Context c, UsbDevice d) {
        if (c == null || d == null) return -1;
        UsbManager m = (UsbManager) c.getSystemService(Context.USB_SERVICE);
        if (m == null || !m.hasPermission(d)) return -2;

        UsbInterface msIface = null;
        UsbEndpoint epOut = null;
        UsbEndpoint epIn = null;
        for (int i = 0; i < d.getInterfaceCount(); i++) {
            UsbInterface iface = d.getInterface(i);
            if (iface.getInterfaceClass() != USB_CLASS_MASS_STORAGE) continue;
            for (int e = 0; e < iface.getEndpointCount(); e++) {
                UsbEndpoint ep = iface.getEndpoint(e);
                if (ep.getType() == UsbConstants.USB_ENDPOINT_XFER_BULK) {
                    if (ep.getDirection() == UsbConstants.USB_DIR_OUT && epOut == null) epOut = ep;
                    else if (ep.getDirection() == UsbConstants.USB_DIR_IN && epIn == null) epIn = ep;
                }
            }
            if (epOut != null && epIn != null) {
                msIface = iface;
                break;
            }
            epOut = null;
            epIn = null;
        }
        if (msIface == null || epOut == null || epIn == null) return -3;

        UsbDeviceConnection conn = null;
        try {
            conn = m.openDevice(d);
            if (conn == null) return -4;
            if (!conn.claimInterface(msIface, true)) return -5;

            // 31-byte USB Mass Storage CBW: SCSI START STOP UNIT (0x1B) with LoEj=1, Start=0 (0x02)
            byte[] cbw = new byte[31];
            cbw[0] = 0x55; cbw[1] = 0x53; cbw[2] = 0x42; cbw[3] = 0x43; // "USBC"
            cbw[4] = 0x01; // dCBWTag
            cbw[14] = 0x06; // bCBWCBLength = 6
            cbw[15] = 0x1B; // SCSI START STOP UNIT
            cbw[19] = 0x02; // LoEj=1, Start=0 (Eject)

            int sent = conn.bulkTransfer(epOut, cbw, cbw.length, 1500);
            if (sent < 0) return -6;

            byte[] csw = new byte[13];
            int recvd = conn.bulkTransfer(epIn, csw, csw.length, 1500);
            int cswStatus = (recvd == 13 && csw[0] == 0x55 && csw[1] == 0x53 && csw[2] == 0x42 && csw[3] == 0x53)
                    ? (csw[12] & 0xFF) : 0;
            Guard.log("AdasUvcStream: SCSI eject sent to " + label(d) + " sent=" + sent + " recvd=" + recvd + " status=" + cswStatus);
            return cswStatus;
        } catch (Throwable t) {
            Guard.log("AdasUvcStream: SCSI eject error: " + t);
            return -7;
        } finally {
            if (conn != null) {
                try { conn.releaseInterface(msIface); } catch (Throwable ignored) { }
                try { conn.close(); } catch (Throwable ignored) { }
            }
        }
    }

    /** Returns all USB devices visible to Android's UsbManager (excluding USB hubs). */
    static List<UsbDevice> listAllUsbDevices(Context c) {
        List<UsbDevice> out = new ArrayList<UsbDevice>();
        try {
            UsbManager m = (UsbManager) c.getSystemService(Context.USB_SERVICE);
            if (m == null || m.getDeviceList() == null) return out;
            for (UsbDevice d : m.getDeviceList().values()) {
                if (d != null && d.getDeviceClass() != UsbConstants.USB_CLASS_HUB) {
                    out.add(d);
                }
            }
        } catch (Throwable ignored) { }
        return out;
    }

    /** Compact diagnostic string: ProductName (VVVV:PPPP c=XX i=AA,BB) */
    static String debugDescribe(UsbDevice d) {
        if (d == null) return "none";
        StringBuilder sb = new StringBuilder();
        sb.append(label(d));
        sb.append(String.format(Locale.US, " c=%02X i=", d.getDeviceClass() & 0xFF));
        for (int i = 0; i < d.getInterfaceCount(); i++) {
            if (i > 0) sb.append(',');
            sb.append(String.format(Locale.US, "%02X", d.getInterface(i).getInterfaceClass() & 0xFF));
        }
        return sb.toString();
    }

    static List<UsbDevice> findDevices(Context c) {
        List<UsbDevice> out = new ArrayList<UsbDevice>();
        try {
            UsbManager m = (UsbManager) c.getSystemService(Context.USB_SERVICE);
            if (m == null || m.getDeviceList() == null) return out;
            for (UsbDevice d : m.getDeviceList().values()) {
                if (isUvcDevice(d)) out.add(d);
            }
        } catch (Throwable ignored) { }
        return out;
    }

    static String label(UsbDevice d) {
        if (d == null) return "USB UVC";
        String n = null;
        try {
            if (Build.VERSION.SDK_INT >= 21) n = Modern.usbProductName(d);
        } catch (Throwable ignored) { }
        String base = (n != null && n.trim().length() > 0) ? n.trim() : "USB UVC";
        return String.format(Locale.US, "%s (%04X:%04X)", base, d.getVendorId(), d.getProductId());
    }

    synchronized boolean start(final UsbDevice device) {
        if (device == null || !isUvcDevice(device)) return false;
        stop();
        activeDevice = device;
        running = true;
        thread = new Thread(new Runnable() {
            @Override public void run() {
                runStream(device);
            }
        }, "AdasUvcStream");
        thread.setPriority(Thread.NORM_PRIORITY + 1);
        thread.start();
        return true;
    }

    synchronized void stop() {
        running = false;
        Thread t = thread;
        thread = null;
        if (t != null) {
            t.interrupt();
            try { t.join(600); } catch (InterruptedException ignored) { }
        }
        activeDevice = null;
        recycleMjpegBitmaps();
    }

    boolean isRunning() {
        return running;
    }

    UsbDevice getActiveDevice() {
        return activeDevice;
    }

    private void runStream(UsbDevice device) {
        UsbManager usbMgr = (UsbManager) ctx.getSystemService(Context.USB_SERVICE);
        if (usbMgr == null) {
            notifyStatus("USB host unavailable", true);
            running = false;
            return;
        }
        if (!usbMgr.hasPermission(device)) {
            notifyStatus("USB camera permission required", true);
            running = false;
            return;
        }

        UsbDeviceConnection conn = null;
        UsbInterface vcIface = null;
        UsbInterface vsIface = null;
        try {
            conn = usbMgr.openDevice(device);
            if (conn == null) {
                Guard.log("AdasUvcStream: openDevice returned null for " + label(device));
                notifyStatus("Could not open USB camera", true);
                running = false;
                return;
            }

            // Locate VideoControl + VideoStreaming interfaces & Bulk IN endpoint
            UsbEndpoint bulkIn = null;
            boolean sawIsoc = false;
            for (int i = 0; i < device.getInterfaceCount(); i++) {
                UsbInterface iface = device.getInterface(i);
                if (iface.getInterfaceClass() != USB_CLASS_VIDEO) continue;
                int sub = iface.getInterfaceSubclass();
                if (sub == VS_SUBCLASS_CONTROL && vcIface == null) {
                    vcIface = iface;
                } else if (sub == VS_SUBCLASS_STREAMING) {
                    UsbEndpoint b = findBulkIn(iface);
                    if (b != null && bulkIn == null) {
                        vsIface = iface;
                        bulkIn = b;
                    } else if (hasIsocIn(iface)) {
                        sawIsoc = true;
                        if (vsIface == null) vsIface = iface;
                    } else if (vsIface == null) {
                        vsIface = iface;
                    }
                }
            }

            byte[] rawDesc = null;
            try { rawDesc = conn.getRawDescriptors(); } catch (Throwable ignored) { }
            DescriptorInfo desc = parseDescriptors(rawDesc);
            if (bulkIn == null && (sawIsoc || desc.sawIsocOnly)) {
                Guard.log("AdasUvcStream: ISOC-only camera detected: " + label(device));
                notifyStatus("USB camera uses isochronous mode", false);
                IsocListener il = isocListener;
                if (il != null) il.onIsocOnlyCamera(device);
                running = false;
                return;
            }
            if (vsIface == null || bulkIn == null) {
                Guard.log("AdasUvcStream: no UVC bulk streaming endpoint on " + label(device));
                notifyStatus("Unsupported USB video interface", true);
                running = false;
                return;
            }

            if (vcIface != null) conn.claimInterface(vcIface, true);
            if (!conn.claimInterface(vsIface, true)) {
                Guard.log("AdasUvcStream: claimInterface failed for " + label(device));
                notifyStatus("USB camera busy", true);
                running = false;
                return;
            }

            Mode mode = desc.pickBestMode();
            int vsIfaceId = vsIface.getId();
            if (!negotiateProbeCommit(conn, vsIfaceId, mode)) {
                Guard.log("AdasUvcStream: VS_PROBE/COMMIT failed on " + label(device));
                notifyStatus("USB camera negotiation failed", true);
                running = false;
                return;
            }

            notifyStatus("USB UVC · " + mode.width + "x" + mode.height + (mode.mjpeg ? " MJPEG" : " YUY2"), false);

            byte[] pkt = new byte[BULK_BUF_BYTES];
            byte[] frameBuf = new byte[MAX_FRAME_BYTES];
            int frameLen = 0;
            int lastFid = -1;
            boolean frameBroken = false;
            int errStreak = 0;
            int reclaimCount = 0;

            while (running) {
                int n = conn.bulkTransfer(bulkIn, pkt, pkt.length, 1000);
                if (n < 0) {
                    errStreak++;
                    if (errStreak >= 5) {
                        if (reclaimCount >= MAX_RECLAIMS || !running) {
                            Guard.log("AdasUvcStream: bulk transfer lost after reclaims on " + label(device));
                            notifyStatus("USB camera disconnected", true);
                            break;
                        }
                        reclaimCount++;
                        errStreak = 0;
                        frameLen = 0;
                        frameBroken = false;
                        lastFid = -1;
                        Guard.log("AdasUvcStream: brownout detected, reclaiming interface in 1500 ms (#" + reclaimCount + ")");
                        notifyStatus("USB brownout — reconnecting…", true);
                        try { conn.releaseInterface(vsIface); } catch (Throwable ignored) { }
                        try { Thread.sleep(BROWNOUT_WAIT_MS); } catch (InterruptedException e) { break; }
                        if (!running) break;
                        if (!isAttached(usbMgr, device)) {
                            notifyStatus("USB camera unplugged", true);
                            break;
                        }
                        if (!conn.claimInterface(vsIface, true) || !negotiateProbeCommit(conn, vsIfaceId, mode)) {
                            notifyStatus("USB camera reconnect failed", true);
                            break;
                        }
                        notifyStatus("USB UVC · " + mode.width + "x" + mode.height, false);
                    }
                    continue;
                }
                errStreak = 0;
                if (n == 0) continue;

                // Some bulk UVC cams deliver multiple max-packet chunks or one payload per transfer;
                // each bulk transfer starts with a 2..12 byte UVC payload header.
                int hdrLen = pkt[0] & 0xFF;
                if (hdrLen < 2 || hdrLen > 12 || hdrLen > n) {
                    // Fallback: raw continuation chunk without header if frame already started
                    if (!frameBroken && frameLen > 0 && frameLen + n <= frameBuf.length) {
                        System.arraycopy(pkt, 0, frameBuf, frameLen, n);
                        frameLen += n;
                    }
                    continue;
                }

                int bfh = pkt[1] & 0xFF;
                int fid = bfh & 0x01;
                boolean eof = (bfh & 0x02) != 0;
                boolean err = (bfh & 0x40) != 0;

                if (lastFid != -1 && fid != lastFid) {
                    if (!frameBroken && frameLen > 0) {
                        decodeAndEmit(frameBuf, frameLen, mode);
                    }
                    frameLen = 0;
                    frameBroken = false;
                }
                lastFid = fid;

                if (err) {
                    frameLen = 0;
                    frameBroken = true;
                    continue;
                }

                int payloadLen = n - hdrLen;
                if (!frameBroken && payloadLen > 0) {
                    if (frameLen + payloadLen <= frameBuf.length) {
                        System.arraycopy(pkt, hdrLen, frameBuf, frameLen, payloadLen);
                        frameLen += payloadLen;
                    } else {
                        frameLen = 0;
                        frameBroken = true;
                    }
                }

                if (eof) {
                    if (!frameBroken && frameLen > 0) {
                        decodeAndEmit(frameBuf, frameLen, mode);
                    }
                    frameLen = 0;
                    frameBroken = false;
                }
            }
        } catch (Throwable t) {
            Guard.log("AdasUvcStream crash: " + t);
            notifyStatus("USB camera error", true);
        } finally {
            running = false;
            if (conn != null) {
                try { if (vsIface != null) conn.releaseInterface(vsIface); } catch (Throwable ignored) { }
                try { if (vcIface != null) conn.releaseInterface(vcIface); } catch (Throwable ignored) { }
                try { conn.close(); } catch (Throwable ignored) { }
            }
            recycleMjpegBitmaps();
        }
    }

    void decodeAndEmit(byte[] data, int len, Mode mode) {
        if (sink == null || len <= 0) return;
        long ts = SystemClock.elapsedRealtime();

        if (mode.mjpeg) {
            if (len < 4 || (data[0] & 0xFF) != 0xFF || (data[1] & 0xFF) != 0xD8) return;
            byte[] src = data;
            int srcLen = len;
            if (!hasDht(data, len)) {
                srcLen = injectStandardDht(data, len);
                if (srcLen <= 0) return;
                src = mjpegDhtBuf;
            }
            Bitmap bmp = decodeMjpeg(src, srcLen);
            if (bmp == null) return;
            int w = bmp.getWidth();
            int h = bmp.getHeight();
            int[] scratch = pool.acquireArgbScratch(w * h);
            AdasTypes.VisionFrame vf = sink.acquireVisionFrame();
            if (vf != null) {
                AdasFramePool.downsampleBitmapToY8(bmp, vf.y8, scratch);
                if (vf.rgb320 != null) {
                    AdasFramePool.fillRgb320FromArgb(scratch, w, h, vf.rgb320);
                }
                vf.srcW = w;
                vf.srcH = h;
                vf.timestampMs = ts;
                sink.onPreviewBitmap(bmp);
                sink.onVisionFrame(vf);
            } else {
                sink.onPreviewBitmap(bmp);
            }
        } else {
            int expected = mode.width * mode.height * 2;
            if (len < expected) return;
            Bitmap preview = pool.acquirePreviewBitmap(mode.width, mode.height);
            int[] scratch = pool.acquireArgbScratch(mode.width * mode.height);
            AdasFramePool.yuy2ToArgb(data, mode.width, mode.height, scratch);
            if (preview != null) {
                preview.setPixels(scratch, 0, mode.width, 0, 0, mode.width, mode.height);
                sink.onPreviewBitmap(preview);
            }
            AdasTypes.VisionFrame vf = sink.acquireVisionFrame();
            if (vf != null) {
                AdasFramePool.downsampleYUY2(data, mode.width, mode.height, vf.y8);
                if (vf.rgb320 != null) {
                    AdasFramePool.fillRgb320FromYUY2(data, mode.width, mode.height, vf.rgb320);
                }
                vf.srcW = mode.width;
                vf.srcH = mode.height;
                vf.timestampMs = ts;
                sink.onVisionFrame(vf);
            }
        }
    }

    private Bitmap decodeMjpeg(byte[] data, int len) {
        BitmapFactory.Options opts = new BitmapFactory.Options();
        opts.inMutable = true;
        opts.inSampleSize = 1;
        opts.inPreferredConfig = Bitmap.Config.ARGB_8888;
        if (Build.VERSION.SDK_INT >= 19) {
            Bitmap reuse = mjpegReuse[mjpegReuseIdx];
            if (reuse != null && !reuse.isRecycled()) {
                opts.inBitmap = reuse;
            }
        }
        Bitmap bmp = null;
        try {
            bmp = BitmapFactory.decodeByteArray(data, 0, len, opts);
        } catch (IllegalArgumentException e) {
            // inBitmap mismatch (e.g., resolution change); retry fresh decode
            opts.inBitmap = null;
            try {
                bmp = BitmapFactory.decodeByteArray(data, 0, len, opts);
            } catch (Throwable ignored) { }
        } catch (Throwable ignored) { }
        if (bmp != null && Build.VERSION.SDK_INT >= 19 && bmp.isMutable()) {
            mjpegReuse[mjpegReuseIdx] = bmp;
            mjpegReuseIdx = (mjpegReuseIdx + 1) & 1;
        }
        return bmp;
    }

    void releaseDecoders() {
        recycleMjpegBitmaps();
    }

    private void recycleMjpegBitmaps() {
        for (int i = 0; i < mjpegReuse.length; i++) {
            if (mjpegReuse[i] != null && !mjpegReuse[i].isRecycled()) {
                mjpegReuse[i].recycle();
            }
            mjpegReuse[i] = null;
        }
    }

    static int negotiateProbeCommitPayload(UsbDeviceConnection conn, int vsIfaceId, Mode mode) {
        // UVC 1.1 uses 34-byte probe/commit; UVC 1.0 uses 26-byte. Try 34 then 26.
        int p = tryProbeCommitPayload(conn, vsIfaceId, mode, 34);
        if (p >= 0) return p;
        return tryProbeCommitPayload(conn, vsIfaceId, mode, 26);
    }

    private boolean negotiateProbeCommit(UsbDeviceConnection conn, int vsIfaceId, Mode mode) {
        return negotiateProbeCommitPayload(conn, vsIfaceId, mode) >= 0;
    }

    private static int tryProbeCommitPayload(UsbDeviceConnection conn, int vsIfaceId, Mode mode, int structLen) {
        byte[] probe = new byte[structLen];
        probe[0] = 0x01; // bmHint: dwFrameInterval
        probe[1] = 0x00;
        probe[2] = (byte) mode.formatIndex;
        probe[3] = (byte) mode.frameIndex;
        int interval = mode.interval100ns > 0 ? mode.interval100ns : 333333;
        probe[4] = (byte) (interval & 0xFF);
        probe[5] = (byte) ((interval >> 8) & 0xFF);
        probe[6] = (byte) ((interval >> 16) & 0xFF);
        probe[7] = (byte) ((interval >> 24) & 0xFF);

        int r = conn.controlTransfer(0x21, UVC_SET_CUR, VS_PROBE_CONTROL, vsIfaceId, probe, structLen, 1000);
        if (r < 0) return -1;
        int g = conn.controlTransfer(0xA1, UVC_GET_CUR, VS_PROBE_CONTROL, vsIfaceId, probe, structLen, 1000);
        if (g < 26) return -1;
        int c = conn.controlTransfer(0x21, UVC_SET_CUR, VS_COMMIT_CONTROL, vsIfaceId, probe, g, 1000);
        if (c < 0) return -1;
        // dwMaxPayloadTransferSize is at bytes 22..25 (little-endian)
        int maxPayload = (probe[22] & 0xFF)
                | ((probe[23] & 0xFF) << 8)
                | ((probe[24] & 0xFF) << 16)
                | ((probe[25] & 0xFF) << 24);
        return Math.max(0, maxPayload);
    }

    private static UsbEndpoint findBulkIn(UsbInterface iface) {
        for (int i = 0; i < iface.getEndpointCount(); i++) {
            UsbEndpoint ep = iface.getEndpoint(i);
            if (ep.getType() == UsbConstants.USB_ENDPOINT_XFER_BULK && ep.getDirection() == UsbConstants.USB_DIR_IN) {
                return ep;
            }
        }
        return null;
    }

    private static boolean hasIsocIn(UsbInterface iface) {
        for (int i = 0; i < iface.getEndpointCount(); i++) {
            UsbEndpoint ep = iface.getEndpoint(i);
            if (ep.getType() == UsbConstants.USB_ENDPOINT_XFER_ISOC && ep.getDirection() == UsbConstants.USB_DIR_IN) {
                return true;
            }
        }
        return false;
    }

    private static boolean isAttached(UsbManager m, UsbDevice target) {
        try {
            if (m.getDeviceList() == null) return false;
            for (UsbDevice d : m.getDeviceList().values()) {
                if (d.getDeviceId() == target.getDeviceId()
                        || (d.getVendorId() == target.getVendorId() && d.getProductId() == target.getProductId())) {
                    return true;
                }
            }
        } catch (Throwable ignored) { }
        return false;
    }

    private void notifyStatus(String msg, boolean err) {
        if (sink != null) sink.onCameraStatus(msg, err);
    }

    // ── Raw UVC Descriptor Parser ──

    static final class DescriptorInfo {
        final List<Mode> modes = new ArrayList<Mode>();
        final List<IsocAlt> isocAlts = new ArrayList<IsocAlt>();
        boolean sawBulkIn;
        boolean sawIsocIn;
        boolean sawIsocOnly;

        /** Picks the smallest ISOC alt-setting that fits maxPayload (or largest available). */
        IsocAlt pickIsocAlt(int vsIfaceNum, int maxPayloadBytes) {
            IsocAlt smallestFit = null;
            IsocAlt largest = null;
            for (IsocAlt a : isocAlts) {
                if (vsIfaceNum >= 0 && a.ifaceNum != vsIfaceNum) continue;
                if (a.maxPacketSize <= 0 || a.altSetting <= 0) continue;
                if (largest == null || a.maxPacketSize > largest.maxPacketSize) {
                    largest = a;
                }
                if (maxPayloadBytes > 0 && a.maxPacketSize >= maxPayloadBytes) {
                    if (smallestFit == null || a.maxPacketSize < smallestFit.maxPacketSize) {
                        smallestFit = a;
                    }
                }
            }
            if (smallestFit != null) return smallestFit;
            if (largest != null) return largest;
            // Fallback across any VS interface if vsIfaceNum didn't match
            for (IsocAlt a : isocAlts) {
                if (a.maxPacketSize > 0 && a.altSetting > 0) {
                    if (largest == null || a.maxPacketSize > largest.maxPacketSize) largest = a;
                }
            }
            return largest;
        }

        Mode pickBestMode() {
            Mode best = null;
            int bestScore = Integer.MIN_VALUE;
            for (Mode m : modes) {
                if (m.width <= 0 || m.height <= 0 || m.width > 1280 || m.height > 720) continue;
                int score = m.mjpeg ? 10000 : 1000;
                // Prefer ~640x480 or 640x360
                int dist = Math.abs(m.width - 640) + Math.abs(m.height - 480);
                score -= dist;
                if (best == null || score > bestScore) {
                    best = m;
                    bestScore = score;
                }
            }
            if (best != null) return best;
            if (!modes.isEmpty()) return modes.get(0);
            Mode fallback = new Mode();
            fallback.formatIndex = 1;
            fallback.frameIndex = 1;
            fallback.width = 640;
            fallback.height = 480;
            fallback.interval100ns = 333333;
            fallback.mjpeg = true;
            return fallback;
        }
    }

    static DescriptorInfo parseDescriptors(byte[] raw) {
        DescriptorInfo info = new DescriptorInfo();
        if (raw == null || raw.length < 4) return info;

        int curClass = 0, curSubClass = 0;
        int curIfaceNum = -1, curAltSetting = 0;
        int curFormatIdx = 0;
        boolean curFormatMjpeg = false;
        boolean curFormatYuy2 = false;

        int off = 0;
        while (off + 2 <= raw.length) {
            int len = raw[off] & 0xFF;
            if (len < 2 || off + len > raw.length) break;
            int type = raw[off + 1] & 0xFF;

            if (type == 0x04 && len >= 9) {
                curIfaceNum = raw[off + 2] & 0xFF;
                curAltSetting = raw[off + 3] & 0xFF;
                curClass = raw[off + 5] & 0xFF;
                curSubClass = raw[off + 6] & 0xFF;
            } else if (type == 0x05 && len >= 7 && curClass == USB_CLASS_VIDEO && curSubClass == VS_SUBCLASS_STREAMING) {
                int addr = raw[off + 2] & 0xFF;
                int xfer = raw[off + 3] & 0x03;
                int rawMax = (raw[off + 4] & 0xFF) | ((raw[off + 5] & 0xFF) << 8);
                if ((addr & 0x80) != 0) {
                    if (xfer == 2) {
                        info.sawBulkIn = true;
                    } else if (xfer == 1) {
                        info.sawIsocIn = true;
                        int baseSz = rawMax & 0x07FF;
                        int mult = 1 + ((rawMax >> 11) & 0x03);
                        int pktSz = baseSz * mult;
                        if (pktSz > 0) {
                            IsocAlt alt = new IsocAlt();
                            alt.ifaceNum = curIfaceNum;
                            alt.altSetting = curAltSetting;
                            alt.epAddr = addr;
                            alt.maxPacketSize = pktSz;
                            info.isocAlts.add(alt);
                        }
                    }
                }
            } else if (type == CS_INTERFACE && len >= 4 && curClass == USB_CLASS_VIDEO && curSubClass == VS_SUBCLASS_STREAMING) {
                int subType = raw[off + 2] & 0xFF;
                if (subType == VS_FORMAT_MJPEG && len >= 11) {
                    curFormatIdx = raw[off + 3] & 0xFF;
                    curFormatMjpeg = true;
                    curFormatYuy2 = false;
                } else if (subType == VS_FORMAT_UNCOMPRESSED && len >= 27) {
                    curFormatIdx = raw[off + 3] & 0xFF;
                    curFormatMjpeg = false;
                    // Check GUID FourCC 'Y','U','Y','2'
                    curFormatYuy2 = (raw[off + 5] == 'Y' && raw[off + 6] == 'U' && raw[off + 7] == 'Y' && raw[off + 8] == '2');
                } else if ((subType == VS_FRAME_MJPEG || subType == VS_FRAME_UNCOMPRESSED) && len >= 25) {
                    if (curFormatIdx > 0 && ((subType == VS_FRAME_MJPEG && curFormatMjpeg) || (subType == VS_FRAME_UNCOMPRESSED && curFormatYuy2))) {
                        Mode m = new Mode();
                        m.formatIndex = curFormatIdx;
                        m.frameIndex = raw[off + 3] & 0xFF;
                        m.width = (raw[off + 5] & 0xFF) | ((raw[off + 6] & 0xFF) << 8);
                        m.height = (raw[off + 7] & 0xFF) | ((raw[off + 8] & 0xFF) << 8);
                        m.interval100ns = (raw[off + 21] & 0xFF)
                                | ((raw[off + 22] & 0xFF) << 8)
                                | ((raw[off + 23] & 0xFF) << 16)
                                | ((raw[off + 24] & 0xFF) << 24);
                        m.mjpeg = (subType == VS_FRAME_MJPEG);
                        info.modes.add(m);
                    }
                } else if (subType == VS_INPUT_HEADER) {
                    // Format descriptors follow VS_INPUT_HEADER
                    curFormatIdx = 0;
                }
            }
            off += len;
        }
        info.sawIsocOnly = info.sawIsocIn && !info.sawBulkIn;
        return info;
    }

    // ── Standard MJPEG DHT injection for UVC cameras omitting Huffman tables ──

    private static boolean hasDht(byte[] data, int len) {
        int limit = Math.min(len - 1, 1024);
        for (int i = 2; i < limit; i++) {
            if ((data[i] & 0xFF) == 0xFF && (data[i + 1] & 0xFF) == 0xC4) return true;
        }
        return false;
    }

    private int injectStandardDht(byte[] src, int len) {
        int sofPos = -1;
        int limit = Math.min(len - 1, 1024);
        for (int i = 2; i < limit; i++) {
            if ((src[i] & 0xFF) == 0xFF) {
                int marker = src[i + 1] & 0xFF;
                if (marker == 0xC0 || marker == 0xDA) {
                    sofPos = i;
                    break;
                }
            }
        }
        if (sofPos < 0) return -1;
        int total = len + STD_MJPEG_DHT.length;
        if (mjpegDhtBuf == null || mjpegDhtBuf.length < total) {
            mjpegDhtBuf = new byte[Math.max(total, MAX_FRAME_BYTES + STD_MJPEG_DHT.length)];
        }
        System.arraycopy(src, 0, mjpegDhtBuf, 0, sofPos);
        System.arraycopy(STD_MJPEG_DHT, 0, mjpegDhtBuf, sofPos, STD_MJPEG_DHT.length);
        System.arraycopy(src, sofPos, mjpegDhtBuf, sofPos + STD_MJPEG_DHT.length, len - sofPos);
        return total;
    }

    // Standard JPEG/MJPEG Huffman table segment (FF C4 ...)
    private static final byte[] STD_MJPEG_DHT = {
        (byte) 0xFF, (byte) 0xC4, 0x01, (byte) 0xA2,
        0x00, 0x00, 0x01, 0x05, 0x01, 0x01, 0x01, 0x01, 0x01, 0x01, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00,
        0x00, 0x01, 0x02, 0x03, 0x04, 0x05, 0x06, 0x07, 0x08, 0x09, 0x0A, 0x0B,
        0x01, 0x00, 0x03, 0x01, 0x01, 0x01, 0x01, 0x01, 0x01, 0x01, 0x01, 0x01, 0x00, 0x00, 0x00, 0x00, 0x00,
        0x00, 0x01, 0x02, 0x03, 0x04, 0x05, 0x06, 0x07, 0x08, 0x09, 0x0A, 0x0B,
        0x10, 0x00, 0x02, 0x01, 0x03, 0x03, 0x02, 0x04, 0x03, 0x05, 0x05, 0x04, 0x04, 0x00, 0x00, 0x01, 0x7D,
        0x01, 0x02, 0x03, 0x00, 0x04, 0x11, 0x05, 0x12, 0x21, 0x31, 0x41, 0x06, 0x13, 0x51, 0x61, 0x07,
        0x22, 0x71, 0x14, 0x32, (byte) 0x81, (byte) 0x91, (byte) 0xA1, 0x08, 0x23, 0x42, (byte) 0xB1, (byte) 0xC1,
        0x15, 0x52, (byte) 0xD1, (byte) 0xF0, 0x24, 0x33, 0x62, 0x72, (byte) 0x82, 0x09, 0x0A, 0x16, 0x17, 0x18,
        0x19, 0x1A, 0x25, 0x26, 0x27, 0x28, 0x29, 0x2A, 0x34, 0x35, 0x36, 0x37, 0x38, 0x39, 0x3A, 0x43, 0x44,
        0x45, 0x46, 0x47, 0x48, 0x49, 0x4A, 0x53, 0x54, 0x55, 0x56, 0x57, 0x58, 0x59, 0x5A, 0x63, 0x64, 0x65,
        0x66, 0x67, 0x68, 0x69, 0x6A, 0x73, 0x74, 0x75, 0x76, 0x77, 0x78, 0x79, 0x7A, (byte) 0x83, (byte) 0x84,
        (byte) 0x85, (byte) 0x86, (byte) 0x87, (byte) 0x88, (byte) 0x89, (byte) 0x8A, (byte) 0x92, (byte) 0x93,
        (byte) 0x94, (byte) 0x95, (byte) 0x96, (byte) 0x97, (byte) 0x98, (byte) 0x99, (byte) 0x9A, (byte) 0xA2,
        (byte) 0xA3, (byte) 0xA4, (byte) 0xA5, (byte) 0xA6, (byte) 0xA7, (byte) 0xA8, (byte) 0xA9, (byte) 0xAA,
        (byte) 0xB2, (byte) 0xB3, (byte) 0xB4, (byte) 0xB5, (byte) 0xB6, (byte) 0xB7, (byte) 0xB8, (byte) 0xB9,
        (byte) 0xBA, (byte) 0xC2, (byte) 0xC3, (byte) 0xC4, (byte) 0xC5, (byte) 0xC6, (byte) 0xC7, (byte) 0xC8,
        (byte) 0xC9, (byte) 0xCA, (byte) 0xD2, (byte) 0xD3, (byte) 0xD4, (byte) 0xD5, (byte) 0xD6, (byte) 0xD7,
        (byte) 0xD8, (byte) 0xD9, (byte) 0xDA, (byte) 0xE1, (byte) 0xE2, (byte) 0xE3, (byte) 0xE4, (byte) 0xE5,
        (byte) 0xE6, (byte) 0xE7, (byte) 0xE8, (byte) 0xE9, (byte) 0xEA, (byte) 0xF1, (byte) 0xF2, (byte) 0xF3,
        (byte) 0xF4, (byte) 0xF5, (byte) 0xF6, (byte) 0xF7, (byte) 0xF8, (byte) 0xF9, (byte) 0xFA,
        0x11, 0x00, 0x02, 0x01, 0x02, 0x04, 0x04, 0x03, 0x04, 0x07, 0x05, 0x04, 0x04, 0x00, 0x01, 0x02, 0x77,
        0x00, 0x01, 0x02, 0x03, 0x11, 0x04, 0x05, 0x21, 0x31, 0x06, 0x12, 0x41, 0x51, 0x07, 0x61, 0x71,
        0x13, 0x22, 0x32, (byte) 0x81, 0x08, 0x14, 0x42, (byte) 0x91, (byte) 0xA1, (byte) 0xB1, (byte) 0xC1,
        0x09, 0x23, 0x33, 0x52, (byte) 0xF0, 0x15, 0x62, 0x72, (byte) 0xD1, 0x0A, 0x16, 0x24, 0x34, (byte) 0xE1,
        0x25, (byte) 0xF1, 0x17, 0x18, 0x19, 0x1A, 0x26, 0x27, 0x28, 0x29, 0x2A, 0x35, 0x36, 0x37, 0x38, 0x39,
        0x3A, 0x43, 0x44, 0x45, 0x46, 0x47, 0x48, 0x49, 0x4A, 0x53, 0x54, 0x55, 0x56, 0x57, 0x58, 0x59, 0x5A,
        0x63, 0x64, 0x65, 0x66, 0x67, 0x68, 0x69, 0x6A, 0x73, 0x74, 0x75, 0x76, 0x77, 0x78, 0x79, 0x7A,
        (byte) 0x82, (byte) 0x83, (byte) 0x84, (byte) 0x85, (byte) 0x86, (byte) 0x87, (byte) 0x88, (byte) 0x89,
        (byte) 0x8A, (byte) 0x92, (byte) 0x93, (byte) 0x94, (byte) 0x95, (byte) 0x96, (byte) 0x97, (byte) 0x98,
        (byte) 0x99, (byte) 0x9A, (byte) 0xA2, (byte) 0xA3, (byte) 0xA4, (byte) 0xA5, (byte) 0xA6, (byte) 0xA7,
        (byte) 0xA8, (byte) 0xA9, (byte) 0xAA, (byte) 0xB2, (byte) 0xB3, (byte) 0xB4, (byte) 0xB5, (byte) 0xB6,
        (byte) 0xB7, (byte) 0xB8, (byte) 0xB9, (byte) 0xBA, (byte) 0xC2, (byte) 0xC3, (byte) 0xC4, (byte) 0xC5,
        (byte) 0xC6, (byte) 0xC7, (byte) 0xC8, (byte) 0xC9, (byte) 0xCA, (byte) 0xD2, (byte) 0xD3, (byte) 0xD4,
        (byte) 0xD5, (byte) 0xD6, (byte) 0xD7, (byte) 0xD8, (byte) 0xD9, (byte) 0xDA, (byte) 0xE2, (byte) 0xE3,
        (byte) 0xE4, (byte) 0xE5, (byte) 0xE6, (byte) 0xE7, (byte) 0xE8, (byte) 0xE9, (byte) 0xEA, (byte) 0xF2,
        (byte) 0xF3, (byte) 0xF4, (byte) 0xF5, (byte) 0xF6, (byte) 0xF7, (byte) 0xF8, (byte) 0xF9, (byte) 0xFA
    };
}
