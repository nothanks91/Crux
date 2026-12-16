package com.lyne.adas.l1.camera

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.hardware.usb.UsbConstants
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbDeviceConnection
import android.hardware.usb.UsbEndpoint
import android.hardware.usb.UsbInterface
import android.hardware.usb.UsbManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import androidx.camera.view.PreviewView
import com.lyne.adas.l1.logging.Log

/**
 * Pure-Kotlin USB UVC Bulk/MJPEG dashcam streamer for Android head units where
 * CameraX cannot access the USB DVR / dashcam (or where the dashcam starts in
 * Generalplus MSDC virtual-CD mode 0x1B3F:0x8301).
 */
class UsbUvcDashcamSource(
    private val context: Context,
    private val previewView: PreviewView?,
    private val onFrame: (Bitmap) -> Unit,
    private val onReady: () -> Unit,
    private val onError: (Throwable) -> Unit,
) {
    private val app = context.applicationContext
    private val usbMgr = app.getSystemService(Context.USB_SERVICE) as? UsbManager
    private val mainHandler = Handler(Looper.getMainLooper())

    @Volatile private var running = false
    private var worker: Thread? = null
    private var previewIv: ImageView? = null
    private var permReceiver: BroadcastReceiver? = null

    fun start() {
        if (running) return
        running = true
        val dev = findUvcOrModeSwitchDevice(app)
        if (dev == null) {
            running = false
            onError(IllegalStateException("No USB UVC dashcam found"))
            return
        }
        val mgr = usbMgr
        if (mgr == null) {
            running = false
            onError(IllegalStateException("UsbManager unavailable"))
            return
        }
        if (mgr.hasPermission(dev)) {
            launchWorker(dev)
        } else {
            requestPermissionAndStart(mgr, dev)
        }
    }

    fun stop() {
        running = false
        unregisterPermReceiver()
        try {
            worker?.interrupt()
        } catch (_: Throwable) { }
        worker = null
        mainHandler.post {
            val iv = previewIv
            previewIv = null
            if (iv != null) {
                (iv.parent as? ViewGroup)?.removeView(iv)
            }
        }
    }

    private fun requestPermissionAndStart(mgr: UsbManager, dev: UsbDevice) {
        val action = "${app.packageName}.USB_PERMISSION_LYNE"
        val filter = IntentFilter(action)
        val rec = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context?, intent: Intent?) {
                if (intent?.action != action) return
                unregisterPermReceiver()
                if (!running) return
                val granted = intent.getBooleanExtra(UsbManager.EXTRA_PERMISSION_GRANTED, false)
                val target = findUvcOrModeSwitchDevice(app) ?: dev
                if (granted && mgr.hasPermission(target)) {
                    launchWorker(target)
                } else {
                    running = false
                    onError(SecurityException("USB dashcam permission denied"))
                }
            }
        }
        permReceiver = rec
        if (Build.VERSION.SDK_INT >= 33) {
            app.registerReceiver(rec, filter, Context.RECEIVER_NOT_EXPORTED)
        } else {
            @Suppress("DEPRECATION")
            app.registerReceiver(rec, filter)
        }
        val flags = if (Build.VERSION.SDK_INT >= 31) {
            PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        } else {
            PendingIntent.FLAG_UPDATE_CURRENT
        }
        val pi = PendingIntent.getBroadcast(app, 0, Intent(action).setPackage(app.packageName), flags)
        try {
            mgr.requestPermission(dev, pi)
        } catch (t: Throwable) {
            unregisterPermReceiver()
            running = false
            onError(t)
        }
    }

    private fun unregisterPermReceiver() {
        val rec = permReceiver ?: return
        permReceiver = null
        try { app.unregisterReceiver(rec) } catch (_: Throwable) { }
    }

    private fun launchWorker(initialDev: UsbDevice) {
        attachPreviewImageView()
        worker = Thread({
            var target: UsbDevice? = initialDev
            if (isModeSwitchDvr(target)) {
                sendScsiEject(usbMgr, target!!)
                val deadline = System.currentTimeMillis() + 6000L
                target = null
                while (running && System.currentTimeMillis() < deadline) {
                    try { Thread.sleep(350L) } catch (_: InterruptedException) { break }
                    val switched = findUvcDevice(app)
                    if (switched != null) {
                        target = switched
                        break
                    }
                }
            }
            val cam = target
            if (!running || cam == null) {
                running = false
                mainHandler.post { onError(IllegalStateException("USB dashcam did not enter UVC mode")) }
                return@Thread
            }
            if (usbMgr?.hasPermission(cam) != true) {
                mainHandler.post { if (running) usbMgr?.let { requestPermissionAndStart(it, cam) } }
                return@Thread
            }
            streamUvcBulk(cam)
        }, "lyne-usb-uvc").also { it.start() }
    }

    private fun attachPreviewImageView() {
        val pv = previewView ?: return
        mainHandler.post {
            if (!running || previewIv != null) return@post
            val iv = ImageView(pv.context).apply {
                scaleType = ImageView.ScaleType.CENTER_CROP
            }
            pv.addView(
                iv,
                FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT
                )
            )
            previewIv = iv
        }
    }

    private fun streamUvcBulk(dev: UsbDevice) {
        val mgr = usbMgr ?: return
        var conn: UsbDeviceConnection? = null
        var vsIface: UsbInterface? = null
        var vcIface: UsbInterface? = null
        try {
            conn = mgr.openDevice(dev)
            if (conn == null) {
                mainHandler.post { onError(IllegalStateException("Cannot open USB dashcam")) }
                return
            }

            var bulkIn: UsbEndpoint? = null
            var vsIfaceId = -1
            for (i in 0 until dev.interfaceCount) {
                val iface = dev.getInterface(i)
                if (iface.interfaceClass == USB_CLASS_VIDEO && iface.interfaceSubclass == 1 && vcIface == null) {
                    vcIface = iface
                } else if (iface.interfaceClass == USB_CLASS_VIDEO && iface.interfaceSubclass == 2) {
                    val ep = findBulkIn(iface)
                    if (ep != null && vsIface == null) {
                        vsIface = iface
                        bulkIn = ep
                        vsIfaceId = iface.id
                    }
                }
            }
            if (vsIface == null || bulkIn == null) {
                for (i in 0 until dev.interfaceCount) {
                    val iface = dev.getInterface(i)
                    val ep = findBulkIn(iface)
                    if (iface.interfaceClass == USB_CLASS_VIDEO && ep != null) {
                        vsIface = iface
                        bulkIn = ep
                        vsIfaceId = iface.id
                        break
                    }
                }
            }
            if (vsIface == null || bulkIn == null) {
                mainHandler.post { onError(IllegalStateException("No USB UVC Bulk streaming interface found")) }
                return
            }

            vcIface?.let { try { conn.claimInterface(it, true) } catch (_: Throwable) { } }
            if (!conn.claimInterface(vsIface, true)) {
                mainHandler.post { onError(IllegalStateException("Failed to claim USB video interface")) }
                return
            }

            val modes = parseMjpegModes(conn.rawDescriptors)
            val bestMode = modes.minByOrNull { kotlin.math.abs(it.width - 640) + kotlin.math.abs(it.height - 480) }
                ?: UvcMode(1, 1, 640, 480, 333333)
            negotiateProbeCommit(conn, vsIfaceId.coerceAtLeast(1), bestMode)

            mainHandler.post { if (running) onReady() }
            Log.i(TAG, "USB UVC streaming ${bestMode.width}x${bestMode.height} iface=$vsIfaceId")

            val pkt = ByteArray(16 * 1024)
            val frameBuf = ByteArray(768 * 1024)
            var frameLen = 0
            var frameBroken = false
            var lastFid = -1
            var errStreak = 0
            val decodeOpts = BitmapFactory.Options().apply {
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }

            while (running) {
                val n = conn.bulkTransfer(bulkIn, pkt, pkt.size, 800)
                if (n < 0) {
                    if (++errStreak >= 6) {
                        errStreak = 0
                        frameLen = 0
                        frameBroken = false
                        lastFid = -1
                        try { conn.releaseInterface(vsIface) } catch (_: Throwable) { }
                        try { Thread.sleep(1200L) } catch (_: InterruptedException) { break }
                        if (!running || !isAttached(mgr, dev)) break
                        if (!conn.claimInterface(vsIface, true)) break
                        negotiateProbeCommit(conn, vsIfaceId.coerceAtLeast(1), bestMode)
                    }
                    continue
                }
                errStreak = 0
                if (n == 0) continue

                val hdrLen = pkt[0].toInt() and 0xFF
                if (hdrLen < 2 || hdrLen > 12 || hdrLen > n) {
                    if (!frameBroken && frameLen > 0 && frameLen + n <= frameBuf.size) {
                        System.arraycopy(pkt, 0, frameBuf, frameLen, n)
                        frameLen += n
                    }
                    continue
                }
                val bfh = pkt[1].toInt() and 0xFF
                val fid = bfh and 0x01
                val eof = (bfh and 0x02) != 0
                val err = (bfh and 0x40) != 0

                if (lastFid != -1 && fid != lastFid) {
                    if (!frameBroken && frameLen > 0) emitMjpeg(frameBuf, frameLen, decodeOpts)
                    frameLen = 0
                    frameBroken = false
                }
                lastFid = fid

                if (err) {
                    frameLen = 0
                    frameBroken = true
                    continue
                }
                val payload = n - hdrLen
                if (!frameBroken && payload > 0) {
                    if (frameLen + payload <= frameBuf.size) {
                        System.arraycopy(pkt, hdrLen, frameBuf, frameLen, payload)
                        frameLen += payload
                    } else {
                        frameLen = 0
                        frameBroken = true
                    }
                }
                if (eof) {
                    if (!frameBroken && frameLen > 0) emitMjpeg(frameBuf, frameLen, decodeOpts)
                    frameLen = 0
                    frameBroken = false
                }
            }
        } catch (t: Throwable) {
            Log.e(TAG, "USB UVC stream error", t)
            mainHandler.post { if (running) onError(t) }
        } finally {
            running = false
            try { if (vsIface != null) conn?.releaseInterface(vsIface) } catch (_: Throwable) { }
            try { if (vcIface != null) conn?.releaseInterface(vcIface) } catch (_: Throwable) { }
            try { conn?.close() } catch (_: Throwable) { }
        }
    }

    private fun emitMjpeg(buf: ByteArray, len: Int, opts: BitmapFactory.Options) {
        if (len < 4 || (buf[0].toInt() and 0xFF) != 0xFF || (buf[1].toInt() and 0xFF) != 0xD8) return
        val bmp = try { BitmapFactory.decodeByteArray(buf, 0, len, opts) } catch (_: Throwable) { null } ?: return
        try {
            onFrame(bmp)
        } catch (_: Throwable) { }
        val iv = previewIv
        if (iv != null && running) {
            mainHandler.post {
                if (running) iv.setImageBitmap(bmp)
            }
        }
    }

    private data class UvcMode(
        val formatIndex: Int,
        val frameIndex: Int,
        val width: Int,
        val height: Int,
        val interval100ns: Int,
    )

    private fun negotiateProbeCommit(conn: UsbDeviceConnection, vsIfaceId: Int, mode: UvcMode): Boolean {
        for (structLen in intArrayOf(34, 26)) {
            val probe = ByteArray(structLen)
            probe[0] = 0x01
            probe[2] = mode.formatIndex.toByte()
            probe[3] = mode.frameIndex.toByte()
            val itv = if (mode.interval100ns > 0) mode.interval100ns else 333333
            probe[4] = (itv and 0xFF).toByte()
            probe[5] = ((itv shr 8) and 0xFF).toByte()
            probe[6] = ((itv shr 16) and 0xFF).toByte()
            probe[7] = ((itv shr 24) and 0xFF).toByte()
            if (conn.controlTransfer(0x21, 0x01, 0x0100, vsIfaceId, probe, structLen, 1000) < 0) continue
            val got = conn.controlTransfer(0xA1, 0x81, 0x0100, vsIfaceId, probe, structLen, 1000)
            if (got < 26) continue
            if (conn.controlTransfer(0x21, 0x01, 0x0200, vsIfaceId, probe, got, 1000) >= 0) return true
        }
        return false
    }

    private fun parseMjpegModes(raw: ByteArray?): List<UvcMode> {
        val out = ArrayList<UvcMode>()
        if (raw == null || raw.size < 4) return out
        var curClass = 0
        var curSub = 0
        var curFmtIdx = 0
        var curMjpeg = false
        var off = 0
        while (off + 2 <= raw.size) {
            val len = raw[off].toInt() and 0xFF
            if (len < 2 || off + len > raw.size) break
            val type = raw[off + 1].toInt() and 0xFF
            if (type == 0x04 && len >= 9) {
                curClass = raw[off + 5].toInt() and 0xFF
                curSub = raw[off + 6].toInt() and 0xFF
            } else if (type == 0x24 && len >= 4 && curClass == USB_CLASS_VIDEO && curSub == 2) {
                val subType = raw[off + 2].toInt() and 0xFF
                if (subType == 0x06 && len >= 11) {
                    curFmtIdx = raw[off + 3].toInt() and 0xFF
                    curMjpeg = true
                } else if (subType == 0x04) {
                    curMjpeg = false
                } else if (subType == 0x07 && len >= 25 && curMjpeg && curFmtIdx > 0) {
                    val frameIdx = raw[off + 3].toInt() and 0xFF
                    val w = (raw[off + 5].toInt() and 0xFF) or ((raw[off + 6].toInt() and 0xFF) shl 8)
                    val h = (raw[off + 7].toInt() and 0xFF) or ((raw[off + 8].toInt() and 0xFF) shl 8)
                    val itv = (raw[off + 21].toInt() and 0xFF) or
                        ((raw[off + 22].toInt() and 0xFF) shl 8) or
                        ((raw[off + 23].toInt() and 0xFF) shl 16) or
                        ((raw[off + 24].toInt() and 0xFF) shl 24)
                    if (w in 160..1280 && h in 120..720) {
                        out.add(UvcMode(curFmtIdx, frameIdx, w, h, itv))
                    }
                }
            }
            off += len
        }
        return out
    }

    private fun findBulkIn(iface: UsbInterface): UsbEndpoint? {
        for (i in 0 until iface.endpointCount) {
            val ep = iface.getEndpoint(i)
            if (ep.type == UsbConstants.USB_ENDPOINT_XFER_BULK && ep.direction == UsbConstants.USB_DIR_IN) {
                return ep
            }
        }
        return null
    }

    private fun isAttached(mgr: UsbManager, dev: UsbDevice): Boolean = try {
        mgr.deviceList?.values?.any {
            it.deviceId == dev.deviceId || (it.vendorId == dev.vendorId && it.productId == dev.productId)
        } ?: false
    } catch (_: Throwable) { false }

    private fun sendScsiEject(mgr: UsbManager?, d: UsbDevice) {
        if (mgr == null || !mgr.hasPermission(d)) return
        var msIface: UsbInterface? = null
        var epOut: UsbEndpoint? = null
        var epIn: UsbEndpoint? = null
        for (i in 0 until d.interfaceCount) {
            val iface = d.getInterface(i)
            if (iface.interfaceClass != UsbConstants.USB_CLASS_MASS_STORAGE) continue
            var o: UsbEndpoint? = null
            var inp: UsbEndpoint? = null
            for (e in 0 until iface.endpointCount) {
                val ep = iface.getEndpoint(e)
                if (ep.type == UsbConstants.USB_ENDPOINT_XFER_BULK) {
                    if (ep.direction == UsbConstants.USB_DIR_OUT && o == null) o = ep
                    else if (ep.direction == UsbConstants.USB_DIR_IN && inp == null) inp = ep
                }
            }
            if (o != null && inp != null) { msIface = iface; epOut = o; epIn = inp; break }
        }
        if (msIface == null || epOut == null || epIn == null) return
        val conn = mgr.openDevice(d) ?: return
        try {
            if (!conn.claimInterface(msIface, true)) return
            val cbw = ByteArray(31)
            cbw[0] = 0x55; cbw[1] = 0x53; cbw[2] = 0x42; cbw[3] = 0x43
            cbw[4] = 0x01; cbw[14] = 0x06; cbw[15] = 0x1B; cbw[19] = 0x02
            conn.bulkTransfer(epOut, cbw, cbw.size, 1500)
            val csw = ByteArray(13)
            conn.bulkTransfer(epIn, csw, csw.size, 1500)
        } catch (_: Throwable) {
        } finally {
            try { conn.releaseInterface(msIface) } catch (_: Throwable) { }
            try { conn.close() } catch (_: Throwable) { }
        }
    }

    companion object {
        private const val TAG = "UsbUvcDashcamSource"
        private const val USB_CLASS_VIDEO = 0x0E

        fun hasUvcCamera(c: Context): Boolean = findUvcOrModeSwitchDevice(c) != null

        private fun isUvcDevice(d: UsbDevice?): Boolean {
            if (d == null) return false
            for (i in 0 until d.interfaceCount) {
                if (d.getInterface(i).interfaceClass == USB_CLASS_VIDEO) return true
            }
            return false
        }

        private fun isModeSwitchDvr(d: UsbDevice?): Boolean {
            if (d == null || isUvcDevice(d)) return false
            return d.vendorId == 0x1B3F && d.productId == 0x8301
        }

        private fun findUvcDevice(c: Context): UsbDevice? {
            val mgr = c.getSystemService(Context.USB_SERVICE) as? UsbManager ?: return null
            return mgr.deviceList?.values?.firstOrNull { isUvcDevice(it) }
        }

        private fun findUvcOrModeSwitchDevice(c: Context): UsbDevice? {
            val mgr = c.getSystemService(Context.USB_SERVICE) as? UsbManager ?: return null
            val list = mgr.deviceList?.values ?: return null
            return list.firstOrNull { isUvcDevice(it) } ?: list.firstOrNull { isModeSwitchDvr(it) }
        }
    }
}
