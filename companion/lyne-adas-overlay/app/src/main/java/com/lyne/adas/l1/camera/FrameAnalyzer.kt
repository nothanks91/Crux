package com.lyne.adas.l1.camera

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import com.lyne.adas.l1.inference.CameraFrame
import com.lyne.adas.l1.inference.InferenceScheduler
import com.lyne.adas.l1.logging.Log
import com.lyne.adas.l1.perf.PerfMonitor

/**
 * CameraX + USB UVC analyzer. Accepts ImageProxy frames from CameraX or decoded Bitmaps
 * from [UsbUvcDashcamSource], copies into pooled bitmaps, and submits without blocking.
 */
class FrameAnalyzer(
    private val pool: ImageBuffers,
    private val scheduler: InferenceScheduler,
    private val perf: PerfMonitor,
    /** Optional per-frame image-health hook (camera self-check); called on the analyzer thread. */
    private val onStats: ((FrameStats) -> Unit)? = null,
) : ImageAnalysis.Analyzer {

    private val converter = FrameConverter()
    private val usbCanvas = Canvas()
    private val usbPaint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val usbSrcRect = Rect()
    private val usbDstRect = Rect()
    private var frameId = 0L
    private val stats = FrameStats()
    @Volatile private var usbWidth = 0
    @Volatile private var usbHeight = 0

    val displayWidth: Int get() = if (usbWidth > 0) usbWidth else converter.displayWidth
    val displayHeight: Int get() = if (usbHeight > 0) usbHeight else converter.displayHeight

    override fun analyze(image: ImageProxy) {
        usbWidth = 0
        usbHeight = 0
        val id = frameId++
        val ts = image.imageInfo.timestamp.takeIf { it > 0L } ?: System.nanoTime()
        if (onStats != null) {
            try {
                val plane = image.planes[0]
                stats.compute(plane.buffer, image.width, image.height, plane.rowStride, plane.pixelStride)
                onStats.invoke(stats)
            } catch (t: Throwable) { Log.w("FrameAnalyzer", "stats failed", t) }
        }
        if (!scheduler.wantsFrame()) { image.close(); return }
        val dst = pool.acquire()
        if (dst == null) {
            perf.frameDropped()
            image.close()
            return
        }
        try {
            converter.convert(image, dst, image.imageInfo.rotationDegrees)
        } catch (t: Throwable) {
            Log.e("FrameAnalyzer", "convert failed", t)
            pool.release(dst)
            image.close()
            return
        } finally {
            image.close()
        }

        val frame = CameraFrame(dst, timestampNs = ts, rotationDegrees = 0, frameId = id)
        if (!scheduler.submit(frame)) {
            pool.release(dst)
        }
    }

    /** Submits a decoded USB UVC Bitmap directly into the pooled inference pipeline. */
    fun submitBitmap(src: Bitmap) {
        usbWidth = src.width
        usbHeight = src.height
        val id = frameId++
        val ts = System.nanoTime()
        if (!scheduler.wantsFrame()) return
        val dst = pool.acquire()
        if (dst == null) {
            perf.frameDropped()
            return
        }
        try {
            usbSrcRect.set(0, 0, src.width, src.height)
            usbDstRect.set(0, 0, dst.width, dst.height)
            usbCanvas.setBitmap(dst)
            usbCanvas.drawBitmap(src, usbSrcRect, usbDstRect, usbPaint)
            usbCanvas.setBitmap(null)
        } catch (t: Throwable) {
            Log.e("FrameAnalyzer", "usb bitmap copy failed", t)
            pool.release(dst)
            return
        }
        val frame = CameraFrame(dst, timestampNs = ts, rotationDegrees = 0, frameId = id)
        if (!scheduler.submit(frame)) {
            pool.release(dst)
        }
    }

    fun recycle() = converter.recycle()
}
