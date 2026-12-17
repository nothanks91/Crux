package com.lyne.adas.l1.camera

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.hardware.usb.UsbConfiguration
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
import kotlin.math.abs

/**
 * Pure-Kotlin USB dashcam streamer supporting:
 * 1) Generalplus / XCDVR1 Mass-Storage XUFS ("ELEN1" FAT32/SCSI READ(10)) live MJPEG (0x1B3F:0x8301),
 * 2) SCSI Eject mode-switch fallback from MSDC -> USB UVC,
 * 3) Standard USB UVC Bulk MJPEG (with Huffman DHT injection) and YUY2 uncompressed video.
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
    private var detachReceiver: BroadcastReceiver? = null
    private var mjpegDhtBuf: ByteArray? = null
    private var cbwTag = 1

    fun start() {
        if (running) return
        running = true
        val dev = findUvcOrModeSwitchDevice(app)
        if (dev == null) {
            running = false
            onError(IllegalStateException("No USB UVC/XUFS dashcam found"))
            return
        }
        val mgr = usbMgr
        if (mgr == null) {
            running = false
            onError(IllegalStateException("UsbManager unavailable"))
            return
        }
        registerDetachReceiver(dev)
        if (mgr.hasPermission(dev)) {
            launchWorker(dev)
        } else {
            requestPermissionAndStart(mgr, dev)
        }
    }

    fun stop() {
        running = false
        unregisterPermReceiver()
        unregisterDetachReceiver()
        val t = worker
        worker = null
        if (t != null) {
            try { t.interrupt() } catch (_: Throwable) { }
            try { t.join(500L) } catch (_: InterruptedException) { }
        }
        mainHandler.post {
            val iv = previewIv
            previewIv = null
            if (iv != null) {
                iv.setImageDrawable(null)
                (iv.parent as? ViewGroup)?.removeView(iv)
            }
        }
    }

    private fun registerDetachReceiver(dev: UsbDevice) {
        unregisterDetachReceiver()
        val rec = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context?, intent: Intent?) {
                if (intent?.action != UsbManager.ACTION_USB_DEVICE_DETACHED || !running) return
                val detached = getUsbDeviceExtra(intent) ?: return
                if (detached.deviceId == dev.deviceId ||
                    (detached.vendorId == dev.vendorId && detached.productId == dev.productId)
                ) {
                    Log.w(TAG, "USB dashcam detached: ${detached.vendorId}:${detached.productId}")
                    running = false
                    mainHandler.post { onError(IllegalStateException("USB dashcam unplugged")) }
                }
            }
        }
        detachReceiver = rec
        val filter = IntentFilter(UsbManager.ACTION_USB_DEVICE_DETACHED)
        try {
            if (Build.VERSION.SDK_INT >= 33) {
                app.registerReceiver(rec, filter, Context.RECEIVER_EXPORTED)
            } else {
                @Suppress("DEPRECATION")
                app.registerReceiver(rec, filter)
            }
        } catch (_: Throwable) {
            detachReceiver = null
        }
    }

    private fun unregisterDetachReceiver() {
        val rec = detachReceiver ?: return
        detachReceiver = null
        try { app.unregisterReceiver(rec) } catch (_: Throwable) { }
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
            app.registerReceiver(rec, filter, Context.RECEIVER_EXPORTED)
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
            if (isUvcDevice(initialDev)) {
                streamUvcBulk(initialDev)
                return@Thread
            }

            if (isModeSwitchDvr(initialDev)) {
                // First try Generalplus / XCDVR1 Mass-Storage XUFS protocol ("ELEN1") directly.
                val xufsResult = streamXufsMjpeg(initialDev)
                if (!running || xufsResult == XufsOutcome.STREAMED_OR_DETACHED) {
                    return@Thread
                }

                // Otherwise try SCSI Eject mode switch -> UVC interface.
                sendScsiEject(usbMgr, initialDev)
                val deadline = System.currentTimeMillis() + 6000L
                var switched: UsbDevice? = null
                while (running && System.currentTimeMillis() < deadline) {
                    try { Thread.sleep(350L) } catch (_: InterruptedException) { break }
                    switched = findUvcDevice(app)
                    if (switched != null) break
                }
                if (!running) return@Thread
                if (switched == null) {
                    running = false
                    mainHandler.post { onError(IllegalStateException("USB dashcam did not enter XUFS or UVC mode")) }
                    return@Thread
                }
                if (usbMgr?.hasPermission(switched) != true) {
                    mainHandler.post { if (running) usbMgr?.let { requestPermissionAndStart(it, switched) } }
                    return@Thread
                }
                streamUvcBulk(switched)
                return@Thread
            }

            running = false
            mainHandler.post { onError(IllegalStateException("Unsupported USB dashcam interface")) }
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
                    ViewGroup.LayoutParams.MATCH_PARENT,
                ),
            )
            previewIv = iv
        }
    }

    // ── Path 1: Generalplus / XCDVR1 XUFS ("ELEN1" FAT32 / SCSI READ(10)) live MJPEG ──

    private enum class XufsOutcome { NOT_XUFS, STREAMED_OR_DETACHED }

    private fun streamXufsMjpeg(dev: UsbDevice): XufsOutcome {
        val mgr = usbMgr ?: return XufsOutcome.NOT_XUFS
        val iface = findBotInterface(dev) ?: return XufsOutcome.NOT_XUFS

        var epIn: UsbEndpoint? = null
        var epOut: UsbEndpoint? = null
        for (i in 0 until iface.endpointCount) {
            val ep = iface.getEndpoint(i)
            if (ep.type == UsbConstants.USB_ENDPOINT_XFER_BULK) {
                if (ep.direction == UsbConstants.USB_DIR_IN && epIn == null) epIn = ep
                else if (ep.direction == UsbConstants.USB_DIR_OUT && epOut == null) epOut = ep
            }
        }
        if (epIn == null || epOut == null) return XufsOutcome.NOT_XUFS

        var conn: UsbDeviceConnection? = null
        try {
            conn = openWithRetries(mgr, dev)
            if (conn == null) {
                if (running) mainHandler.post { onError(IllegalStateException("Cannot open USB XUFS dashcam")) }
                return XufsOutcome.STREAMED_OR_DETACHED
            }
            if (!claimWithRetries(conn, iface)) {
                if (running) mainHandler.post { onError(IllegalStateException("USB dashcam interface busy (close other DVR app)")) }
                return XufsOutcome.STREAMED_OR_DETACHED
            }

            // Standard BOT GET_MAX_LUN
            val lunBuf = ByteArray(1)
            conn.controlTransfer(0xA1, 0xFE, 0, iface.id, lunBuf, 1, 3000)

            for (i in 0 until 6) {
                if (!running) return XufsOutcome.STREAMED_OR_DETACHED
                if (scsiTestUnitReady(conn, epOut, epIn)) break
                try { Thread.sleep(100L) } catch (_: InterruptedException) { return XufsOutcome.STREAMED_OR_DETACHED }
            }

            val sec0 = ByteArray(512)
            if (!scsiRead10(conn, epOut, epIn, 0L, 1, sec0, 0)) {
                return XufsOutcome.NOT_XUFS
            }

            var partStart = 0L
            if (!isFat32BootSector(sec0)) {
                var found = -1L
                for (p in 0 until 4) {
                    val off = 446 + p * 16
                    val pType = sec0[off + 4].toInt() and 0xFF
                    val lba = u32le(sec0, off + 8).toLong() and 0xFFFFFFFFL
                    if (pType != 0 && lba > 0L) {
                        found = lba
                        break
                    }
                }
                if (found < 0L) return XufsOutcome.NOT_XUFS
                partStart = found
                if (!scsiRead10(conn, epOut, epIn, partStart, 1, sec0, 0)) {
                    return XufsOutcome.NOT_XUFS
                }
            }

            val bytesPerSector = u16le(sec0, 11)
            val sectorsPerCluster = sec0[13].toInt() and 0xFF
            val reservedSectors = u16le(sec0, 14)
            val numFats = sec0[16].toInt() and 0xFF
            val sectorsPerFat = u32le(sec0, 36).toLong() and 0xFFFFFFFFL
            val rootCluster = u32le(sec0, 44).toLong() and 0xFFFFFFFFL
            if (bytesPerSector != 512 || sectorsPerCluster <= 0 || sectorsPerFat <= 0L || rootCluster < 2L) {
                return XufsOutcome.NOT_XUFS
            }

            val fatStart = partStart + reservedSectors
            val dataStart = fatStart + numFats * sectorsPerFat

            val elenCluster = findFileCluster(conn, epOut, epIn, fatStart, dataStart, sectorsPerCluster, rootCluster, "ELEN1")
            if (elenCluster < 2L) {
                Log.w(TAG, "XUFS elen1 stream file not found; will check UVC mode switch")
                return XufsOutcome.NOT_XUFS
            }

            val clusterChain = readClusterChain(conn, epOut, epIn, fatStart, elenCluster, 128)
            if (clusterChain.isEmpty()) return XufsOutcome.NOT_XUFS

            Log.i(TAG, "XUFS streaming elen1 on ${dev.vendorId}:${dev.productId} part=$partStart spc=$sectorsPerCluster clusters=${clusterChain.size}")
            mainHandler.post { if (running) onReady() }

            val hdrSec = ByteArray(512)
            val jpgBuf = ByteArray(MAX_XUFS_FRAME_BYTES)
            val chunkBuf = ByteArray(MAX_SECTORS_PER_READ * 512)
            var errStreak = 0

            while (running) {
                val firstSec = dataStart + (clusterChain[0] - 2L) * sectorsPerCluster
                if (!scsiRead10(conn, epOut, epIn, firstSec, 1, hdrSec, 0)) {
                    if (++errStreak >= 10) {
                        throw IllegalStateException("USB XUFS dashcam disconnected")
                    }
                    try { Thread.sleep(30L) } catch (_: InterruptedException) { break }
                    continue
                }
                errStreak = 0

                if ((hdrSec[0].toInt() and 0xFF) == 0x55 && (hdrSec[1].toInt() and 0xFF) == 0xAA) {
                    try { Thread.sleep(15L) } catch (_: InterruptedException) { break }
                    continue
                }

                var frameSize = u32le(hdrSec, 0)
                val tag0 = hdrSec[4].toInt() and 0xFF
                val tag1 = hdrSec[5].toInt() and 0xFF
                if (tag0 == 'S'.code && tag1 == 'K'.code) {
                    try { Thread.sleep(15L) } catch (_: InterruptedException) { break }
                    continue
                }
                if (tag0 == 'D'.code && tag1 == 'L'.code) {
                    frameSize -= 16
                }
                if (frameSize < 512 || frameSize > MAX_XUFS_FRAME_BYTES) {
                    try { Thread.sleep(15L) } catch (_: InterruptedException) { break }
                    continue
                }

                System.arraycopy(hdrSec, 16, jpgBuf, 0, 496)
                if ((jpgBuf[0].toInt() and 0xFF) != 0xFF || (jpgBuf[1].toInt() and 0xFF) != 0xD8) {
                    try { Thread.sleep(15L) } catch (_: InterruptedException) { break }
                    continue
                }

                var remaining = frameSize - 496
                var dstOff = 496
                var fileSecIdx = 1
                var ok = true

                while (remaining > 0 && running) {
                    val clusterIdx = fileSecIdx / sectorsPerCluster
                    val secInCluster = fileSecIdx % sectorsPerCluster
                    val lba: Long
                    val availInCluster: Int
                    if (clusterIdx < clusterChain.size) {
                        lba = dataStart + (clusterChain[clusterIdx] - 2L) * sectorsPerCluster + secInCluster
                        availInCluster = sectorsPerCluster - secInCluster
                    } else {
                        val lastCl = clusterChain[clusterChain.size - 1]
                        lba = dataStart + (lastCl - 2L + (clusterIdx - clusterChain.size + 1)) * sectorsPerCluster + secInCluster
                        availInCluster = MAX_SECTORS_PER_READ
                    }
                    val needSecs = (remaining + 511) / 512
                    val toRead = minOf(needSecs, availInCluster, MAX_SECTORS_PER_READ)
                    if (!scsiRead10(conn, epOut, epIn, lba, toRead, chunkBuf, 0)) {
                        ok = false
                        break
                    }
                    val copyLen = minOf(remaining, toRead * 512)
                    System.arraycopy(chunkBuf, 0, jpgBuf, dstOff, copyLen)
                    dstOff += copyLen
                    remaining -= copyLen
                    fileSecIdx += toRead
                }

                if (ok && running) {
                    emitMjpeg(jpgBuf, frameSize)
                }
            }
            return XufsOutcome.STREAMED_OR_DETACHED
        } catch (t: Throwable) {
            Log.e(TAG, "USB XUFS stream error", t)
            if (running) {
                running = false
                mainHandler.post { onError(t) }
            }
            return XufsOutcome.STREAMED_OR_DETACHED
        } finally {
            try { conn?.releaseInterface(iface) } catch (_: Throwable) { }
            try { conn?.close() } catch (_: Throwable) { }
        }
    }

    // ── Path 2: Standard USB UVC Bulk (MJPEG + YUY2) ──

    private fun streamUvcBulk(dev: UsbDevice) {
        val mgr = usbMgr ?: return
        var conn: UsbDeviceConnection? = null
        var vsIface: UsbInterface? = null
        var vcIface: UsbInterface? = null
        try {
            conn = openWithRetries(mgr, dev)
            if (conn == null) {
                if (running) mainHandler.post { onError(IllegalStateException("Cannot open USB dashcam")) }
                return
            }

            var bulkIn: UsbEndpoint? = null
            var sawIsoc = false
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
                    } else if (hasIsocIn(iface)) {
                        sawIsoc = true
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
                val msg = if (sawIsoc) {
                    "USB camera uses isochronous UVC (not supported without native libuvc)"
                } else {
                    "No USB UVC Bulk streaming interface found"
                }
                if (running) mainHandler.post { onError(IllegalStateException(msg)) }
                return
            }

            vcIface?.let { try { conn.claimInterface(it, true) } catch (_: Throwable) { } }
            if (!claimWithRetries(conn, vsIface)) {
                if (running) mainHandler.post { onError(IllegalStateException("Failed to claim USB video interface")) }
                return
            }

            val modes = parseUvcModes(conn.rawDescriptors)
            val bestMode = modes.maxByOrNull { m ->
                (if (m.mjpeg) 10000 else 1000) - (abs(m.width - 640) + abs(m.height - 480))
            } ?: UvcMode(1, 1, 640, 480, 333333, true)
            negotiateProbeCommit(conn, vsIfaceId.coerceAtLeast(1), bestMode)

            mainHandler.post { if (running) onReady() }
            Log.i(TAG, "USB UVC streaming ${bestMode.width}x${bestMode.height} mjpeg=${bestMode.mjpeg} iface=$vsIfaceId")

            val pkt = ByteArray(16 * 1024)
            val frameBuf = ByteArray(768 * 1024)
            var frameLen = 0
            var frameBroken = false
            var lastFid = -1
            var errStreak = 0

            while (running) {
                val n = conn.bulkTransfer(bulkIn, pkt, pkt.size, 800)
                if (n < 0) {
                    if (++errStreak >= 6) {
                        errStreak = 0
                        frameLen = 0
                        frameBroken = false
                        lastFid = -1
                        try { conn.releaseInterface(vsIface) } catch (_: Throwable) { }
                        try { Thread.sleep(1500L) } catch (_: InterruptedException) { break }
                        if (!running || !isAttached(mgr, dev)) break
                        if (!claimWithRetries(conn, vsIface)) break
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
                    if (!frameBroken && frameLen > 0) emitUvcFrame(frameBuf, frameLen, bestMode)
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
                    if (!frameBroken && frameLen > 0) emitUvcFrame(frameBuf, frameLen, bestMode)
                    frameLen = 0
                    frameBroken = false
                }
            }
        } catch (t: Throwable) {
            Log.e(TAG, "USB UVC stream error", t)
            if (running) {
                running = false
                mainHandler.post { onError(t) }
            }
        } finally {
            running = false
            try { if (vsIface != null) conn?.releaseInterface(vsIface) } catch (_: Throwable) { }
            try { if (vcIface != null) conn?.releaseInterface(vcIface) } catch (_: Throwable) { }
            try { conn?.close() } catch (_: Throwable) { }
        }
    }

    private fun openWithRetries(mgr: UsbManager, dev: UsbDevice): UsbDeviceConnection? {
        for (attempt in 0 until 5) {
            if (!running) return null
            val c = try { mgr.openDevice(dev) } catch (_: Throwable) { null }
            if (c != null) return c
            try { Thread.sleep(300L) } catch (_: InterruptedException) { return null }
        }
        return null
    }

    private fun claimWithRetries(conn: UsbDeviceConnection, iface: UsbInterface): Boolean {
        for (attempt in 0 until 5) {
            if (!running) return false
            if (try { conn.claimInterface(iface, true) } catch (_: Throwable) { false }) return true
            try { Thread.sleep(350L) } catch (_: InterruptedException) { return false }
        }
        return false
    }

    private fun emitUvcFrame(buf: ByteArray, len: Int, mode: UvcMode) {
        if (mode.mjpeg) {
            emitMjpeg(buf, len)
        } else {
            emitYuy2(buf, len, mode.width, mode.height)
        }
    }

    private fun emitMjpeg(buf: ByteArray, len: Int) {
        if (len < 4 || (buf[0].toInt() and 0xFF) != 0xFF || (buf[1].toInt() and 0xFF) != 0xD8) return
        var src = buf
        var srcLen = len
        if (!hasDht(buf, len)) {
            srcLen = injectStandardDht(buf, len)
            if (srcLen <= 0) return
            src = mjpegDhtBuf ?: return
        }
        val opts = BitmapFactory.Options().apply {
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        val bmp = try { BitmapFactory.decodeByteArray(src, 0, srcLen, opts) } catch (_: Throwable) { null } ?: return
        dispatchDecodedBitmap(bmp)
    }

    private fun emitYuy2(buf: ByteArray, len: Int, w: Int, h: Int) {
        if (w <= 0 || h <= 0) return
        val totalPairs = (w * h) shr 1
        if (len < totalPairs * 4) return
        val argb = IntArray(w * h)
        var inOff = 0
        var outOff = 0
        for (i in 0 until totalPairs) {
            var y0 = (buf[inOff].toInt() and 0xFF) - 16
            val u = (buf[inOff + 1].toInt() and 0xFF) - 128
            var y1 = (buf[inOff + 2].toInt() and 0xFF) - 16
            val v = (buf[inOff + 3].toInt() and 0xFF) - 128
            inOff += 4
            if (y0 < 0) y0 = 0
            if (y1 < 0) y1 = 0

            val rAdd = 409 * v + 128
            val gSub = 100 * u + 208 * v - 128
            val bAdd = 516 * u + 128

            val c0 = 298 * y0
            argb[outOff++] = (0xFF shl 24) or (clamp255((c0 + rAdd) shr 8) shl 16) or
                (clamp255((c0 - gSub) shr 8) shl 8) or clamp255((c0 + bAdd) shr 8)

            val c1 = 298 * y1
            argb[outOff++] = (0xFF shl 24) or (clamp255((c1 + rAdd) shr 8) shl 16) or
                (clamp255((c1 - gSub) shr 8) shl 8) or clamp255((c1 + bAdd) shr 8)
        }
        val bmp = try {
            Bitmap.createBitmap(argb, w, h, Bitmap.Config.ARGB_8888)
        } catch (_: Throwable) {
            null
        } ?: return
        dispatchDecodedBitmap(bmp)
    }

    private fun dispatchDecodedBitmap(bmp: Bitmap) {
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

    private fun hasDht(data: ByteArray, len: Int): Boolean {
        val limit = minOf(len - 1, 1024)
        for (i in 2 until limit) {
            if ((data[i].toInt() and 0xFF) == 0xFF && (data[i + 1].toInt() and 0xFF) == 0xC4) return true
        }
        return false
    }

    private fun injectStandardDht(src: ByteArray, len: Int): Int {
        var sofPos = -1
        val limit = minOf(len - 1, 1024)
        for (i in 2 until limit) {
            if ((src[i].toInt() and 0xFF) == 0xFF) {
                val marker = src[i + 1].toInt() and 0xFF
                if (marker == 0xC0 || marker == 0xDA) {
                    sofPos = i
                    break
                }
            }
        }
        if (sofPos < 0) return -1
        val total = len + STD_MJPEG_DHT.size
        var buf = mjpegDhtBuf
        if (buf == null || buf.size < total) {
            buf = ByteArray(maxOf(total, MAX_XUFS_FRAME_BYTES + STD_MJPEG_DHT.size))
            mjpegDhtBuf = buf
        }
        System.arraycopy(src, 0, buf, 0, sofPos)
        System.arraycopy(STD_MJPEG_DHT, 0, buf, sofPos, STD_MJPEG_DHT.size)
        System.arraycopy(src, sofPos, buf, sofPos + STD_MJPEG_DHT.size, len - sofPos)
        return total
    }

    private data class UvcMode(
        val formatIndex: Int,
        val frameIndex: Int,
        val width: Int,
        val height: Int,
        val interval100ns: Int,
        val mjpeg: Boolean,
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

    private fun parseUvcModes(raw: ByteArray?): List<UvcMode> {
        val out = ArrayList<UvcMode>()
        if (raw == null || raw.size < 4) return out
        var curClass = 0
        var curSub = 0
        var curFmtIdx = 0
        var curMjpeg = false
        var curYuy2 = false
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
                    curYuy2 = false
                } else if (subType == 0x04 && len >= 27) {
                    curFmtIdx = raw[off + 3].toInt() and 0xFF
                    curMjpeg = false
                    curYuy2 = (raw[off + 5] == 'Y'.code.toByte() && raw[off + 6] == 'U'.code.toByte() &&
                        raw[off + 7] == 'Y'.code.toByte() && raw[off + 8] == '2'.code.toByte())
                } else if ((subType == 0x07 || subType == 0x05) && len >= 25 && curFmtIdx > 0) {
                    val isMjpegFrame = (subType == 0x07 && curMjpeg)
                    val isYuy2Frame = (subType == 0x05 && curYuy2)
                    if (isMjpegFrame || isYuy2Frame) {
                        val frameIdx = raw[off + 3].toInt() and 0xFF
                        val w = (raw[off + 5].toInt() and 0xFF) or ((raw[off + 6].toInt() and 0xFF) shl 8)
                        val h = (raw[off + 7].toInt() and 0xFF) or ((raw[off + 8].toInt() and 0xFF) shl 8)
                        val itv = (raw[off + 21].toInt() and 0xFF) or
                            ((raw[off + 22].toInt() and 0xFF) shl 8) or
                            ((raw[off + 23].toInt() and 0xFF) shl 16) or
                            ((raw[off + 24].toInt() and 0xFF) shl 24)
                        if (w in 160..1280 && h in 120..720) {
                            out.add(UvcMode(curFmtIdx, frameIdx, w, h, itv, isMjpegFrame))
                        }
                    }
                } else if (subType == 0x01) {
                    curFmtIdx = 0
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

    private fun hasIsocIn(iface: UsbInterface): Boolean {
        for (i in 0 until iface.endpointCount) {
            val ep = iface.getEndpoint(i)
            if (ep.type == UsbConstants.USB_ENDPOINT_XFER_ISOC && ep.direction == UsbConstants.USB_DIR_IN) {
                return true
            }
        }
        return false
    }

    private fun isAttached(mgr: UsbManager, dev: UsbDevice): Boolean = try {
        mgr.deviceList?.values?.any {
            it.deviceId == dev.deviceId || (it.vendorId == dev.vendorId && it.productId == dev.productId)
        } ?: false
    } catch (_: Throwable) { false }

    // ── SCSI / FAT32 Helpers for XUFS ──

    private fun findFileCluster(
        conn: UsbDeviceConnection,
        epOut: UsbEndpoint,
        epIn: UsbEndpoint,
        fatStart: Long,
        dataStart: Long,
        sectorsPerCluster: Int,
        dirCluster: Long,
        targetShortName: String,
    ): Long {
        val chain = readClusterChain(conn, epOut, epIn, fatStart, dirCluster, 16)
        val sec = ByteArray(512)
        for (cl in chain) {
            val baseLba = dataStart + (cl - 2L) * sectorsPerCluster
            for (s in 0 until sectorsPerCluster) {
                if (!scsiRead10(conn, epOut, epIn, baseLba + s, 1, sec, 0)) return -1L
                var off = 0
                while (off < 512) {
                    val first = sec[off].toInt() and 0xFF
                    if (first == 0x00) return -1L
                    if (first != 0xE5) {
                        val attr = sec[off + 11].toInt() and 0xFF
                        if ((attr and 0x0F) != 0x0F && (attr and 0x18) == 0) {
                            val name = parseShortName(sec, off)
                            if (targetShortName.equals(name, ignoreCase = true)) {
                                val hi = u16le(sec, off + 20)
                                val lo = u16le(sec, off + 26)
                                return ((hi.toLong() and 0xFFFFL) shl 16) or (lo.toLong() and 0xFFFFL)
                            }
                        }
                    }
                    off += 32
                }
            }
        }
        return -1L
    }

    private fun parseShortName(sec: ByteArray, off: Int): String {
        val sb = StringBuilder(12)
        for (i in 0 until 8) {
            val c = sec[off + i].toInt() and 0xFF
            if (c == ' '.code || c == 0) break
            sb.append(c.toChar())
        }
        val ext = StringBuilder(3)
        for (i in 8 until 11) {
            val c = sec[off + i].toInt() and 0xFF
            if (c == ' '.code || c == 0) break
            ext.append(c.toChar())
        }
        if (ext.isNotEmpty()) sb.append('.').append(ext)
        return sb.toString()
    }

    private fun readClusterChain(
        conn: UsbDeviceConnection,
        epOut: UsbEndpoint,
        epIn: UsbEndpoint,
        fatStart: Long,
        startCluster: Long,
        maxClusters: Int,
    ): LongArray {
        val list = ArrayList<Long>()
        val fatSec = ByteArray(512)
        var cachedFatLba = -1L
        var cur = startCluster
        while (cur in 2L until 0x0FFFFFF8L && list.size < maxClusters) {
            list.add(cur)
            val fatOffset = cur * 4L
            val fatLba = fatStart + (fatOffset / 512L)
            val offInSec = (fatOffset % 512L).toInt()
            if (fatLba != cachedFatLba) {
                if (!scsiRead10(conn, epOut, epIn, fatLba, 1, fatSec, 0)) break
                cachedFatLba = fatLba
            }
            cur = u32le(fatSec, offInSec).toLong() and 0x0FFFFFFFL
        }
        return list.toLongArray()
    }

    private fun scsiTestUnitReady(conn: UsbDeviceConnection, epOut: UsbEndpoint, epIn: UsbEndpoint): Boolean {
        val cbw = ByteArray(31)
        writeCbwHeader(cbw, 0, 0x00, 6)
        if (conn.bulkTransfer(epOut, cbw, 31, 1500) != 31) return false
        val csw = ByteArray(13)
        val n = conn.bulkTransfer(epIn, csw, 13, 1500)
        return n == 13 && csw[12].toInt() == 0
    }

    private fun scsiRead10(
        conn: UsbDeviceConnection,
        epOut: UsbEndpoint,
        epIn: UsbEndpoint,
        lba: Long,
        sectorCount: Int,
        dst: ByteArray,
        dstOff: Int,
    ): Boolean {
        val byteLen = sectorCount * 512
        val cbw = ByteArray(31)
        writeCbwHeader(cbw, byteLen, 0x80.toByte(), 10)
        cbw[15] = 0x28
        cbw[17] = ((lba shr 24) and 0xFF).toByte()
        cbw[18] = ((lba shr 16) and 0xFF).toByte()
        cbw[19] = ((lba shr 8) and 0xFF).toByte()
        cbw[20] = (lba and 0xFF).toByte()
        cbw[22] = ((sectorCount shr 8) and 0xFF).toByte()
        cbw[23] = (sectorCount and 0xFF).toByte()

        if (conn.bulkTransfer(epOut, cbw, 31, 1500) != 31) return false

        var got = 0
        while (got < byteLen) {
            val chunk = minOf(byteLen - got, 16384)
            val n = if (dstOff == 0 && got == 0 && chunk == byteLen) {
                conn.bulkTransfer(epIn, dst, chunk, 2000)
            } else {
                val tmp = ByteArray(chunk)
                val read = conn.bulkTransfer(epIn, tmp, chunk, 2000)
                if (read > 0) System.arraycopy(tmp, 0, dst, dstOff + got, read)
                read
            }
            if (n <= 0) return false
            got += n
        }

        val csw = ByteArray(13)
        val cn = conn.bulkTransfer(epIn, csw, 13, 1500)
        return cn == 13 && csw[0] == 0x55.toByte() && csw[1] == 0x53.toByte() &&
            csw[2] == 0x42.toByte() && csw[3] == 0x53.toByte() && csw[12].toInt() == 0
    }

    private fun writeCbwHeader(cbw: ByteArray, dataLen: Int, flags: Byte, cbLen: Byte) {
        val tag = cbwTag++
        cbw[0] = 0x55; cbw[1] = 0x53; cbw[2] = 0x42; cbw[3] = 0x43
        cbw[4] = (tag and 0xFF).toByte()
        cbw[5] = ((tag shr 8) and 0xFF).toByte()
        cbw[6] = ((tag shr 16) and 0xFF).toByte()
        cbw[7] = ((tag shr 24) and 0xFF).toByte()
        cbw[8] = (dataLen and 0xFF).toByte()
        cbw[9] = ((dataLen shr 8) and 0xFF).toByte()
        cbw[10] = ((dataLen shr 16) and 0xFF).toByte()
        cbw[11] = ((dataLen shr 24) and 0xFF).toByte()
        cbw[12] = flags
        cbw[13] = 0
        cbw[14] = cbLen
    }

    private fun sendScsiEject(mgr: UsbManager?, d: UsbDevice) {
        if (mgr == null || !mgr.hasPermission(d)) return
        val msIface = findBotInterface(d) ?: return
        var epOut: UsbEndpoint? = null
        var epIn: UsbEndpoint? = null
        for (e in 0 until msIface.endpointCount) {
            val ep = msIface.getEndpoint(e)
            if (ep.type == UsbConstants.USB_ENDPOINT_XFER_BULK) {
                if (ep.direction == UsbConstants.USB_DIR_OUT && epOut == null) epOut = ep
                else if (ep.direction == UsbConstants.USB_DIR_IN && epIn == null) epIn = ep
            }
        }
        if (epOut == null || epIn == null) return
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
        private const val USB_CLASS_MASS_STORAGE = 0x08
        private const val USB_SUBCLASS_SCSI = 0x06
        private const val USB_PROTOCOL_BOT = 0x50
        private const val MAX_XUFS_FRAME_BYTES = 320 * 1024
        private const val MAX_SECTORS_PER_READ = 32

        fun hasUvcCamera(c: Context): Boolean = findUvcOrModeSwitchDevice(c) != null

        @Suppress("DEPRECATION")
        fun getUsbDeviceExtra(intent: Intent?): UsbDevice? {
            if (intent == null) return null
            return if (Build.VERSION.SDK_INT >= 33) {
                intent.getParcelableExtra(UsbManager.EXTRA_DEVICE, UsbDevice::class.java)
            } else {
                intent.getParcelableExtra(UsbManager.EXTRA_DEVICE)
            }
        }

        fun isSupportedUsbDashcam(d: UsbDevice?): Boolean = isUvcDevice(d) || isModeSwitchDvr(d)

        private fun isUvcDevice(d: UsbDevice?): Boolean {
            if (d == null) return false
            for (i in 0 until d.interfaceCount) {
                if (d.getInterface(i).interfaceClass == USB_CLASS_VIDEO) return true
            }
            if (Build.VERSION.SDK_INT >= 21) {
                try {
                    for (c in 0 until d.configurationCount) {
                        val cfg: UsbConfiguration = d.getConfiguration(c) ?: continue
                        for (i in 0 until cfg.interfaceCount) {
                            if (cfg.getInterface(i).interfaceClass == USB_CLASS_VIDEO) return true
                        }
                    }
                } catch (_: Throwable) { }
            }
            return false
        }

        private fun isModeSwitchDvr(d: UsbDevice?): Boolean {
            if (d == null || isUvcDevice(d)) return false
            return d.vendorId == 0x1B3F && d.productId == 0x8301 && findBotInterface(d) != null
        }

        private fun findBotInterface(d: UsbDevice): UsbInterface? {
            for (i in 0 until d.interfaceCount) {
                val iface = d.getInterface(i)
                if (iface.interfaceClass == USB_CLASS_MASS_STORAGE &&
                    iface.interfaceSubclass == USB_SUBCLASS_SCSI &&
                    iface.interfaceProtocol == USB_PROTOCOL_BOT
                ) {
                    return iface
                }
            }
            for (i in 0 until d.interfaceCount) {
                val iface = d.getInterface(i)
                if (iface.interfaceClass == USB_CLASS_MASS_STORAGE) return iface
            }
            return null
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

        private fun isFat32BootSector(b: ByteArray): Boolean {
            if (b.size < 512) return false
            if ((b[510].toInt() and 0xFF) != 0x55 || (b[511].toInt() and 0xFF) != 0xAA) return false
            return b[82] == 'F'.code.toByte() && b[83] == 'A'.code.toByte() &&
                b[84] == 'T'.code.toByte() && b[85] == '3'.code.toByte() && b[86] == '2'.code.toByte()
        }

        private fun u16le(b: ByteArray, o: Int): Int =
            (b[o].toInt() and 0xFF) or ((b[o + 1].toInt() and 0xFF) shl 8)

        private fun u32le(b: ByteArray, o: Int): Int =
            (b[o].toInt() and 0xFF) or
                ((b[o + 1].toInt() and 0xFF) shl 8) or
                ((b[o + 2].toInt() and 0xFF) shl 16) or
                ((b[o + 3].toInt() and 0xFF) shl 24)

        private fun clamp255(v: Int): Int = if (v < 0) 0 else if (v > 255) 255 else v

        private val STD_MJPEG_DHT = byteArrayOf(
            0xFF.toByte(), 0xC4.toByte(), 0x01, 0xA2.toByte(),
            0x00, 0x00, 0x01, 0x05, 0x01, 0x01, 0x01, 0x01, 0x01, 0x01, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00,
            0x00, 0x01, 0x02, 0x03, 0x04, 0x05, 0x06, 0x07, 0x08, 0x09, 0x0A, 0x0B,
            0x01, 0x00, 0x03, 0x01, 0x01, 0x01, 0x01, 0x01, 0x01, 0x01, 0x01, 0x01, 0x00, 0x00, 0x00, 0x00, 0x00,
            0x00, 0x01, 0x02, 0x03, 0x04, 0x05, 0x06, 0x07, 0x08, 0x09, 0x0A, 0x0B,
            0x10, 0x00, 0x02, 0x01, 0x03, 0x03, 0x02, 0x04, 0x03, 0x05, 0x05, 0x04, 0x04, 0x00, 0x00, 0x01, 0x7D,
            0x01, 0x02, 0x03, 0x00, 0x04, 0x11, 0x05, 0x12, 0x21, 0x31, 0x41, 0x06, 0x13, 0x51, 0x61, 0x07,
            0x22, 0x71, 0x14, 0x32, 0x81.toByte(), 0x91.toByte(), 0xA1.toByte(), 0x08, 0x23, 0x42, 0xB1.toByte(), 0xC1.toByte(),
            0x15, 0x52, 0xD1.toByte(), 0xF0.toByte(), 0x24, 0x33, 0x62, 0x72, 0x82.toByte(), 0x09, 0x0A, 0x16, 0x17, 0x18,
            0x19, 0x1A, 0x25, 0x26, 0x27, 0x28, 0x29, 0x2A, 0x34, 0x35, 0x36, 0x37, 0x38, 0x39, 0x3A, 0x43, 0x44,
            0x45, 0x46, 0x47, 0x48, 0x49, 0x4A, 0x53, 0x54, 0x55, 0x56, 0x57, 0x58, 0x59, 0x5A, 0x63, 0x64, 0x65,
            0x66, 0x67, 0x68, 0x69, 0x6A, 0x73, 0x74, 0x75, 0x76, 0x77, 0x78, 0x79, 0x7A, 0x83.toByte(), 0x84.toByte(),
            0x85.toByte(), 0x86.toByte(), 0x87.toByte(), 0x88.toByte(), 0x89.toByte(), 0x8A.toByte(), 0x92.toByte(), 0x93.toByte(),
            0x94.toByte(), 0x95.toByte(), 0x96.toByte(), 0x97.toByte(), 0x98.toByte(), 0x99.toByte(), 0x9A.toByte(), 0xA2.toByte(),
            0xA3.toByte(), 0xA4.toByte(), 0xA5.toByte(), 0xA6.toByte(), 0xA7.toByte(), 0xA8.toByte(), 0xA9.toByte(), 0xAA.toByte(),
            0xB2.toByte(), 0xB3.toByte(), 0xB4.toByte(), 0xB5.toByte(), 0xB6.toByte(), 0xB7.toByte(), 0xB8.toByte(), 0xB9.toByte(),
            0xBA.toByte(), 0xC2.toByte(), 0xC3.toByte(), 0xC4.toByte(), 0xC5.toByte(), 0xC6.toByte(), 0xC7.toByte(), 0xC8.toByte(),
            0xC9.toByte(), 0xCA.toByte(), 0xD2.toByte(), 0xD3.toByte(), 0xD4.toByte(), 0xD5.toByte(), 0xD6.toByte(), 0xD7.toByte(),
            0xD8.toByte(), 0xD9.toByte(), 0xDA.toByte(), 0xE1.toByte(), 0xE2.toByte(), 0xE3.toByte(), 0xE4.toByte(), 0xE5.toByte(),
            0xE6.toByte(), 0xE7.toByte(), 0xE8.toByte(), 0xE9.toByte(), 0xEA.toByte(), 0xF1.toByte(), 0xF2.toByte(), 0xF3.toByte(),
            0xF4.toByte(), 0xF5.toByte(), 0xF6.toByte(), 0xF7.toByte(), 0xF8.toByte(), 0xF9.toByte(), 0xFA.toByte(),
            0x11, 0x00, 0x02, 0x01, 0x02, 0x04, 0x04, 0x03, 0x04, 0x07, 0x05, 0x04, 0x04, 0x00, 0x01, 0x02, 0x77,
            0x00, 0x01, 0x02, 0x03, 0x11, 0x04, 0x05, 0x21, 0x31, 0x06, 0x12, 0x41, 0x51, 0x07, 0x61, 0x71,
            0x13, 0x22, 0x32, 0x81.toByte(), 0x08, 0x14, 0x42, 0x91.toByte(), 0xA1.toByte(), 0xB1.toByte(), 0xC1.toByte(),
            0x09, 0x23, 0x33, 0x52, 0xF0.toByte(), 0x15, 0x62, 0x72, 0xD1.toByte(), 0x0A, 0x16, 0x24, 0x34, 0xE1.toByte(),
            0x25, 0xF1.toByte(), 0x17, 0x18, 0x19, 0x1A, 0x26, 0x27, 0x28, 0x29, 0x2A, 0x35, 0x36, 0x37, 0x38, 0x39,
            0x3A, 0x43, 0x44, 0x45, 0x46, 0x47, 0x48, 0x49, 0x4A, 0x53, 0x54, 0x55, 0x56, 0x57, 0x58, 0x59, 0x5A,
            0x63, 0x64, 0x65, 0x66, 0x67, 0x68, 0x69, 0x6A, 0x73, 0x74, 0x75, 0x76, 0x77, 0x78, 0x79, 0x7A,
            0x82.toByte(), 0x83.toByte(), 0x84.toByte(), 0x85.toByte(), 0x86.toByte(), 0x87.toByte(), 0x88.toByte(), 0x89.toByte(),
            0x8A.toByte(), 0x92.toByte(), 0x93.toByte(), 0x94.toByte(), 0x95.toByte(), 0x96.toByte(), 0x97.toByte(), 0x98.toByte(),
            0x99.toByte(), 0x9A.toByte(), 0xA2.toByte(), 0xA3.toByte(), 0xA4.toByte(), 0xA5.toByte(), 0xA6.toByte(), 0xA7.toByte(),
            0xA8.toByte(), 0xA9.toByte(), 0xAA.toByte(), 0xB2.toByte(), 0xB3.toByte(), 0xB4.toByte(), 0xB5.toByte(), 0xB6.toByte(),
            0xB7.toByte(), 0xB8.toByte(), 0xB9.toByte(), 0xBA.toByte(), 0xC2.toByte(), 0xC3.toByte(), 0xC4.toByte(), 0xC5.toByte(),
            0xC6.toByte(), 0xC7.toByte(), 0xC8.toByte(), 0xC9.toByte(), 0xCA.toByte(), 0xD2.toByte(), 0xD3.toByte(), 0xD4.toByte(),
            0xD5.toByte(), 0xD6.toByte(), 0xD7.toByte(), 0xD8.toByte(), 0xD9.toByte(), 0xDA.toByte(), 0xE2.toByte(), 0xE3.toByte(),
            0xE4.toByte(), 0xE5.toByte(), 0xE6.toByte(), 0xE7.toByte(), 0xE8.toByte(), 0xE9.toByte(), 0xEA.toByte(), 0xF2.toByte(),
            0xF3.toByte(), 0xF4.toByte(), 0xF5.toByte(), 0xF6.toByte(), 0xF7.toByte(), 0xF8.toByte(), 0xF9.toByte(), 0xFA.toByte(),
        )
    }
}
