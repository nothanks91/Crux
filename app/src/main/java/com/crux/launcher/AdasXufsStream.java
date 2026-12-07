package com.crux.launcher;

import android.content.Context;
import android.hardware.usb.UsbConstants;
import android.hardware.usb.UsbDevice;
import android.hardware.usb.UsbDeviceConnection;
import android.hardware.usb.UsbEndpoint;
import android.hardware.usb.UsbInterface;
import android.hardware.usb.UsbManager;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Pure-Java USB Mass Storage (FAT32 / SCSI READ(10)) live MJPEG streamer for Generalplus / XCDVR1
 * dashcams (VID 0x1B3F, PID 0x8301, e.g. eOWLRCDMARE-ASMC).
 *
 * Protocol (matching XCDVR1's XUsbMassStorageDevice + libxufscamera):
 * 1. Claims the USB Mass Storage BOT interface (class 0x08, subclass 0x06, protocol 0x50).
 * 2. Initializes SCSI block access (GET_MAX_LUN, TEST UNIT READY, READ CAPACITY(10)).
 * 3. Parses MBR + FAT32 boot sector to locate the virtual root file "elen1" and its cluster chain.
 * 4. Each frame: reads sector 0 (512 B) of "elen1":
 *    - bytes 0..3: uint32_le frameSize (JPEG length, up to ~300 KB)
 *    - bytes 4..5: 2-byte tag ('S','K' = skip, 'D','L' = download, 0x55/0xAA at 0..1 = cmd reply)
 *    - bytes 16..511: first 496 bytes of JPEG payload
 *    - sectors 1..N: remaining (frameSize - 496) bytes of JPEG payload
 * 5. Feeds complete JPEG frames into {@link AdasUvcStream#decodeAndEmit} for live preview + ADAS.
 */
final class AdasXufsStream {
    static final int VID_GENERALPLUS = 0x1B3F;
    static final int PID_GENERALPLUS_MSDC = 0x8301;
    private static final int USB_CLASS_MASS_STORAGE = 0x08;
    private static final int USB_SUBCLASS_SCSI = 0x06;
    private static final int USB_PROTOCOL_BOT = 0x50;

    private static final int MAX_FRAME_BYTES = 320 * 1024;
    private static final int MAX_SECTORS_PER_READ = 32; // 16 KB per SCSI READ(10), safe on all Android kernels

    private final Context ctx;
    private final AdasFramePool pool;
    private final AdasTypes.FrameSink sink;
    private final AdasUvcStream decoder;

    private volatile boolean running;
    private Thread thread;
    private UsbDevice activeDevice;
    private int cbwTag = 1;

    AdasXufsStream(Context ctx, AdasFramePool pool, AdasTypes.FrameSink sink) {
        this.ctx = ctx.getApplicationContext();
        this.pool = pool;
        this.sink = sink;
        this.decoder = new AdasUvcStream(this.ctx, pool, sink);
    }

    static boolean isXufsDevice(UsbDevice d) {
        if (d == null) return false;
        if (d.getVendorId() != VID_GENERALPLUS || d.getProductId() != PID_GENERALPLUS_MSDC) return false;
        return findBotInterface(d) != null;
    }

    static UsbDevice findDevice(Context c) {
        try {
            UsbManager m = (UsbManager) c.getSystemService(Context.USB_SERVICE);
            if (m == null || m.getDeviceList() == null) return null;
            for (UsbDevice d : m.getDeviceList().values()) {
                if (isXufsDevice(d)) return d;
            }
        } catch (Throwable ignored) { }
        return null;
    }

    private static UsbInterface findBotInterface(UsbDevice d) {
        for (int i = 0; i < d.getInterfaceCount(); i++) {
            UsbInterface iface = d.getInterface(i);
            if (iface.getInterfaceClass() == USB_CLASS_MASS_STORAGE
                    && iface.getInterfaceSubclass() == USB_SUBCLASS_SCSI
                    && iface.getInterfaceProtocol() == USB_PROTOCOL_BOT) {
                return iface;
            }
        }
        for (int i = 0; i < d.getInterfaceCount(); i++) {
            UsbInterface iface = d.getInterface(i);
            if (iface.getInterfaceClass() == USB_CLASS_MASS_STORAGE) return iface;
        }
        return null;
    }

    synchronized boolean start(final UsbDevice device) {
        if (device == null || !isXufsDevice(device)) return false;
        stop();
        activeDevice = device;
        running = true;
        thread = new Thread(new Runnable() {
            @Override public void run() {
                runLoop(device);
            }
        }, "AdasXufsStream");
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
            try { t.join(700); } catch (InterruptedException ignored) { }
        }
        activeDevice = null;
        decoder.releaseDecoders();
    }

    boolean isRunning() {
        return running;
    }

    UsbDevice getActiveDevice() {
        return activeDevice;
    }

    private void runLoop(UsbDevice device) {
        UsbManager usbMgr = (UsbManager) ctx.getSystemService(Context.USB_SERVICE);
        if (usbMgr == null || !usbMgr.hasPermission(device)) {
            notifyStatus("USB dashcam permission required", true);
            running = false;
            return;
        }

        UsbInterface iface = findBotInterface(device);
        if (iface == null) {
            notifyStatus("USB dashcam interface not found", true);
            running = false;
            return;
        }

        UsbEndpoint epIn = null;
        UsbEndpoint epOut = null;
        for (int i = 0; i < iface.getEndpointCount(); i++) {
            UsbEndpoint ep = iface.getEndpoint(i);
            if (ep.getType() == UsbConstants.USB_ENDPOINT_XFER_BULK) {
                if (ep.getDirection() == UsbConstants.USB_DIR_IN && epIn == null) epIn = ep;
                else if (ep.getDirection() == UsbConstants.USB_DIR_OUT && epOut == null) epOut = ep;
            }
        }
        if (epIn == null || epOut == null) {
            notifyStatus("USB dashcam bulk endpoints missing", true);
            running = false;
            return;
        }

        UsbDeviceConnection conn = null;
        try {
            conn = usbMgr.openDevice(device);
            if (conn == null) {
                notifyStatus("Could not open USB dashcam", true);
                running = false;
                return;
            }
            if (!conn.claimInterface(iface, true)) {
                notifyStatus("USB dashcam busy (close XCDVR1)", true);
                running = false;
                return;
            }

            // Standard BOT GET_MAX_LUN
            byte[] lunBuf = new byte[1];
            conn.controlTransfer(0xA1, 0xFE, 0, iface.getId(), lunBuf, 1, 3000);

            // Wait for TEST UNIT READY
            for (int i = 0; i < 6 && running; i++) {
                if (scsiTestUnitReady(conn, epOut, epIn)) break;
                try { Thread.sleep(100); } catch (InterruptedException e) { return; }
            }

            // Read sector 0 (MBR or FAT32 VBR)
            byte[] sec0 = new byte[512];
            if (!scsiRead10(conn, epOut, epIn, 0, 1, sec0, 0)) {
                notifyStatus("USB dashcam sector 0 read failed", true);
                running = false;
                return;
            }

            long partStart = 0;
            if (!isFat32BootSector(sec0)) {
                // Parse MBR partition entries (4 entries at 446, 16 bytes each)
                long found = -1;
                for (int p = 0; p < 4; p++) {
                    int off = 446 + p * 16;
                    int pType = sec0[off + 4] & 0xFF;
                    long lba = u32le(sec0, off + 8) & 0xFFFFFFFFL;
                    if (pType != 0 && lba > 0) {
                        found = lba;
                        break;
                    }
                }
                if (found < 0) {
                    notifyStatus("USB dashcam FAT32 partition not found", true);
                    running = false;
                    return;
                }
                partStart = found;
                if (!scsiRead10(conn, epOut, epIn, partStart, 1, sec0, 0)) {
                    notifyStatus("USB dashcam boot sector read failed", true);
                    running = false;
                    return;
                }
            }

            int bytesPerSector = u16le(sec0, 11);
            int sectorsPerCluster = sec0[13] & 0xFF;
            int reservedSectors = u16le(sec0, 14);
            int numFats = sec0[16] & 0xFF;
            long sectorsPerFat = u32le(sec0, 36) & 0xFFFFFFFFL;
            long rootCluster = u32le(sec0, 44) & 0xFFFFFFFFL;
            if (bytesPerSector != 512 || sectorsPerCluster <= 0 || sectorsPerFat <= 0 || rootCluster < 2) {
                notifyStatus("Unsupported USB dashcam filesystem", true);
                running = false;
                return;
            }

            long fatStart = partStart + reservedSectors;
            long dataStart = fatStart + numFats * sectorsPerFat;

            // Scan root directory for "elen1"
            long elenCluster = findFileCluster(conn, epOut, epIn, fatStart, dataStart,
                    sectorsPerCluster, rootCluster, "ELEN1");
            if (elenCluster < 2) {
                notifyStatus("USB dashcam stream file (elen1) not found", true);
                running = false;
                return;
            }

            // Build cluster chain for elen1 (up to 64 clusters, plenty for >300 KB frames)
            long[] clusterChain = readClusterChain(conn, epOut, epIn, fatStart, elenCluster, 128);
            if (clusterChain.length == 0) {
                notifyStatus("USB dashcam elen1 cluster chain empty", true);
                running = false;
                return;
            }

            Guard.log("AdasXufsStream: opened elen1 on " + AdasUvcStream.label(device)
                    + " part=" + partStart + " spc=" + sectorsPerCluster + " firstCluster=" + elenCluster
                    + " clusters=" + clusterChain.length);
            notifyStatus("USB DVR · " + AdasUvcStream.label(device), false);

            AdasUvcStream.Mode mjpegMode = new AdasUvcStream.Mode();
            mjpegMode.mjpeg = true;
            mjpegMode.width = 1280;
            mjpegMode.height = 720;

            byte[] hdrSec = new byte[512];
            byte[] jpgBuf = new byte[MAX_FRAME_BYTES];
            byte[] chunkBuf = new byte[MAX_SECTORS_PER_READ * 512];
            int errStreak = 0;

            while (running) {
                // Step 1: read sector 0 of elen1 (512 bytes)
                long firstSec = dataStart + (clusterChain[0] - 2L) * sectorsPerCluster;
                if (!scsiRead10(conn, epOut, epIn, firstSec, 1, hdrSec, 0)) {
                    if (++errStreak >= 10) {
                        notifyStatus("USB dashcam disconnected", true);
                        break;
                    }
                    try { Thread.sleep(30); } catch (InterruptedException e) { break; }
                    continue;
                }
                errStreak = 0;

                // Skip 0x55 0xAA command replies
                if ((hdrSec[0] & 0xFF) == 0x55 && (hdrSec[1] & 0xFF) == 0xAA) {
                    try { Thread.sleep(15); } catch (InterruptedException e) { break; }
                    continue;
                }

                int frameSize = u32le(hdrSec, 0);
                int tag0 = hdrSec[4] & 0xFF;
                int tag1 = hdrSec[5] & 0xFF;
                if (tag0 == 'S' && tag1 == 'K') {
                    try { Thread.sleep(15); } catch (InterruptedException e) { break; }
                    continue;
                }
                if (tag0 == 'D' && tag1 == 'L') {
                    frameSize -= 16;
                }
                if (frameSize < 512 || frameSize > MAX_FRAME_BYTES) {
                    try { Thread.sleep(15); } catch (InterruptedException e) { break; }
                    continue;
                }

                // First 496 bytes of JPEG start at hdrSec[16..511]
                System.arraycopy(hdrSec, 16, jpgBuf, 0, 496);
                if ((jpgBuf[0] & 0xFF) != 0xFF || (jpgBuf[1] & 0xFF) != 0xD8) {
                    try { Thread.sleep(15); } catch (InterruptedException e) { break; }
                    continue;
                }

                // Step 2: read remaining sectors starting at file sector 1
                int remaining = frameSize - 496;
                int dstOff = 496;
                int fileSecIdx = 1;
                boolean ok = true;

                while (remaining > 0 && running) {
                    int clusterIdx = fileSecIdx / sectorsPerCluster;
                    int secInCluster = fileSecIdx % sectorsPerCluster;
                    long lba;
                    int availInCluster;
                    if (clusterIdx < clusterChain.length) {
                        lba = dataStart + (clusterChain[clusterIdx] - 2L) * sectorsPerCluster + secInCluster;
                        availInCluster = sectorsPerCluster - secInCluster;
                    } else {
                        long lastCl = clusterChain[clusterChain.length - 1];
                        lba = dataStart + (lastCl - 2L + (clusterIdx - clusterChain.length + 1)) * sectorsPerCluster + secInCluster;
                        availInCluster = MAX_SECTORS_PER_READ;
                    }
                    int needSecs = (remaining + 511) / 512;
                    int toRead = Math.min(needSecs, Math.min(availInCluster, MAX_SECTORS_PER_READ));

                    if (!scsiRead10(conn, epOut, epIn, lba, toRead, chunkBuf, 0)) {
                        ok = false;
                        break;
                    }
                    int copyLen = Math.min(remaining, toRead * 512);
                    System.arraycopy(chunkBuf, 0, jpgBuf, dstOff, copyLen);
                    dstOff += copyLen;
                    remaining -= copyLen;
                    fileSecIdx += toRead;
                }

                if (ok && running) {
                    decoder.decodeAndEmit(jpgBuf, frameSize, mjpegMode);
                }
            }
        } catch (Throwable t) {
            Guard.log("AdasXufsStream crash: " + t);
            notifyStatus("USB dashcam error", true);
        } finally {
            running = false;
            if (conn != null) {
                try { conn.releaseInterface(iface); } catch (Throwable ignored) { }
                try { conn.close(); } catch (Throwable ignored) { }
            }
            decoder.releaseDecoders();
        }
    }

    private long findFileCluster(UsbDeviceConnection conn, UsbEndpoint epOut, UsbEndpoint epIn,
                                 long fatStart, long dataStart, int sectorsPerCluster,
                                 long dirCluster, String targetShortName) {
        long[] chain = readClusterChain(conn, epOut, epIn, fatStart, dirCluster, 16);
        byte[] sec = new byte[512];
        for (long cl : chain) {
            long baseLba = dataStart + (cl - 2L) * sectorsPerCluster;
            for (int s = 0; s < sectorsPerCluster; s++) {
                if (!scsiRead10(conn, epOut, epIn, baseLba + s, 1, sec, 0)) return -1;
                for (int off = 0; off < 512; off += 32) {
                    int first = sec[off] & 0xFF;
                    if (first == 0x00) return -1;
                    if (first == 0xE5) continue;
                    int attr = sec[off + 11] & 0xFF;
                    if ((attr & 0x0F) == 0x0F || (attr & 0x18) != 0) continue; // skip LFN, vol label, dir
                    String name = parseShortName(sec, off);
                    if (targetShortName.equalsIgnoreCase(name)) {
                        int hi = u16le(sec, off + 20);
                        int lo = u16le(sec, off + 26);
                        return ((hi & 0xFFFFL) << 16) | (lo & 0xFFFFL);
                    }
                }
            }
        }
        return -1;
    }

    private static String parseShortName(byte[] sec, int off) {
        StringBuilder sb = new StringBuilder(12);
        for (int i = 0; i < 8; i++) {
            int c = sec[off + i] & 0xFF;
            if (c == ' ' || c == 0) break;
            sb.append((char) c);
        }
        StringBuilder ext = new StringBuilder(3);
        for (int i = 8; i < 11; i++) {
            int c = sec[off + i] & 0xFF;
            if (c == ' ' || c == 0) break;
            ext.append((char) c);
        }
        if (ext.length() > 0) sb.append('.').append(ext);
        return sb.toString();
    }

    private long[] readClusterChain(UsbDeviceConnection conn, UsbEndpoint epOut, UsbEndpoint epIn,
                                    long fatStart, long startCluster, int maxClusters) {
        List<Long> list = new ArrayList<Long>();
        byte[] fatSec = new byte[512];
        long cachedFatLba = -1;
        long cur = startCluster;
        while (cur >= 2 && cur < 0x0FFFFFF8L && list.size() < maxClusters) {
            list.add(cur);
            long fatOffset = cur * 4L;
            long fatLba = fatStart + (fatOffset / 512L);
            int offInSec = (int) (fatOffset % 512L);
            if (fatLba != cachedFatLba) {
                if (!scsiRead10(conn, epOut, epIn, fatLba, 1, fatSec, 0)) break;
                cachedFatLba = fatLba;
            }
            cur = u32le(fatSec, offInSec) & 0x0FFFFFFFL;
        }
        long[] out = new long[list.size()];
        for (int i = 0; i < list.size(); i++) out[i] = list.get(i);
        return out;
    }

    private boolean scsiTestUnitReady(UsbDeviceConnection conn, UsbEndpoint epOut, UsbEndpoint epIn) {
        byte[] cbw = new byte[31];
        writeCbwHeader(cbw, 0, (byte) 0x00, (byte) 6);
        if (conn.bulkTransfer(epOut, cbw, 31, 1500) != 31) return false;
        byte[] csw = new byte[13];
        int n = conn.bulkTransfer(epIn, csw, 13, 1500);
        return n == 13 && csw[12] == 0;
    }

    private boolean scsiRead10(UsbDeviceConnection conn, UsbEndpoint epOut, UsbEndpoint epIn,
                               long lba, int sectorCount, byte[] dst, int dstOff) {
        int byteLen = sectorCount * 512;
        byte[] cbw = new byte[31];
        writeCbwHeader(cbw, byteLen, (byte) 0x80, (byte) 10);
        cbw[15] = 0x28; // READ(10)
        cbw[17] = (byte) ((lba >> 24) & 0xFF);
        cbw[18] = (byte) ((lba >> 16) & 0xFF);
        cbw[19] = (byte) ((lba >> 8) & 0xFF);
        cbw[20] = (byte) (lba & 0xFF);
        cbw[22] = (byte) ((sectorCount >> 8) & 0xFF);
        cbw[23] = (byte) (sectorCount & 0xFF);

        if (conn.bulkTransfer(epOut, cbw, 31, 1500) != 31) return false;

        int got = 0;
        while (got < byteLen) {
            int chunk = Math.min(byteLen - got, 16384);
            int n;
            if (dstOff == 0 && got == 0 && chunk == byteLen) {
                n = conn.bulkTransfer(epIn, dst, chunk, 2000);
            } else {
                byte[] tmp = new byte[chunk];
                n = conn.bulkTransfer(epIn, tmp, chunk, 2000);
                if (n > 0) System.arraycopy(tmp, 0, dst, dstOff + got, n);
            }
            if (n <= 0) return false;
            got += n;
        }

        byte[] csw = new byte[13];
        int cn = conn.bulkTransfer(epIn, csw, 13, 1500);
        return cn == 13 && csw[0] == 0x55 && csw[1] == 0x53 && csw[2] == 0x42 && csw[3] == 0x53 && csw[12] == 0;
    }

    private void writeCbwHeader(byte[] cbw, int dataLen, byte flags, byte cbLen) {
        int tag = cbwTag++;
        cbw[0] = 0x55; cbw[1] = 0x53; cbw[2] = 0x42; cbw[3] = 0x43; // "USBC"
        cbw[4] = (byte) (tag & 0xFF);
        cbw[5] = (byte) ((tag >> 8) & 0xFF);
        cbw[6] = (byte) ((tag >> 16) & 0xFF);
        cbw[7] = (byte) ((tag >> 24) & 0xFF);
        cbw[8] = (byte) (dataLen & 0xFF);
        cbw[9] = (byte) ((dataLen >> 8) & 0xFF);
        cbw[10] = (byte) ((dataLen >> 16) & 0xFF);
        cbw[11] = (byte) ((dataLen >> 24) & 0xFF);
        cbw[12] = flags;
        cbw[13] = 0; // LUN 0
        cbw[14] = cbLen;
    }

    private static boolean isFat32BootSector(byte[] b) {
        if (b == null || b.length < 512) return false;
        if ((b[510] & 0xFF) != 0x55 || (b[511] & 0xFF) != 0xAA) return false;
        return b[82] == 'F' && b[83] == 'A' && b[84] == 'T' && b[85] == '3' && b[86] == '2';
    }

    private static int u16le(byte[] b, int o) {
        return (b[o] & 0xFF) | ((b[o + 1] & 0xFF) << 8);
    }

    private static int u32le(byte[] b, int o) {
        return (b[o] & 0xFF)
                | ((b[o + 1] & 0xFF) << 8)
                | ((b[o + 2] & 0xFF) << 16)
                | ((b[o + 3] & 0xFF) << 24);
    }

    private void notifyStatus(String msg, boolean err) {
        if (sink != null) sink.onCameraStatus(msg, err);
    }
}
