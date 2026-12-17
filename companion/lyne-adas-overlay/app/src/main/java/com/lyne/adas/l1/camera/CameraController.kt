package com.lyne.adas.l1.camera

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.usb.UsbManager
import android.os.Build
import android.util.Size
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.Preview
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.video.Recorder
import androidx.camera.video.VideoCapture
import androidx.camera.view.PreviewView
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleOwner
import com.lyne.adas.l1.logging.Log
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

/**
 * Binds either a USB UVC dashcam ([UsbUvcDashcamSource]) or CameraX Preview + ImageAnalysis
 * (with automatic fallback from back camera to any available external/head-unit camera).
 */
class CameraController(
    private val context: Context,
    private val lifecycleOwner: LifecycleOwner,
) {
    private val analyzerExecutor: ExecutorService =
        Executors.newSingleThreadExecutor { r -> Thread(r, "lyne-analyzer") }
    private var provider: ProcessCameraProvider? = null
    private var usbSource: UsbUvcDashcamSource? = null
    private var attachReceiver: BroadcastReceiver? = null
    private var lastParams: StartParams? = null

    private data class StartParams(
        val previewView: PreviewView?,
        val analyzer: ImageAnalysis.Analyzer,
        val analysisTarget: Size,
        val videoCapture: VideoCapture<Recorder>?,
        val onReady: () -> Unit,
        val onError: (Throwable) -> Unit,
        val onDashcamBound: (Boolean) -> Unit,
    )

    fun start(
        previewView: PreviewView?,
        analyzer: ImageAnalysis.Analyzer,
        analysisTarget: Size = Size(640, 480),
        videoCapture: VideoCapture<Recorder>? = null,
        onReady: () -> Unit = {},
        onError: (Throwable) -> Unit = {},
        onDashcamBound: (Boolean) -> Unit = {},
    ) {
        stop()
        val params = StartParams(previewView, analyzer, analysisTarget, videoCapture, onReady, onError, onDashcamBound)
        lastParams = params
        registerUsbAttachReceiver()

        if (analyzer is FrameAnalyzer && UsbUvcDashcamSource.hasUvcCamera(context)) {
            Log.i(TAG, "USB dashcam detected; starting USB XUFS/UVC pipeline")
            val uvc = UsbUvcDashcamSource(
                context = context,
                previewView = previewView,
                onFrame = { bmp -> analyzer.submitBitmap(bmp) },
                onReady = {
                    onReady()
                    onDashcamBound(false)
                },
                onError = { err ->
                    usbSource?.stop()
                    usbSource = null
                    if (err is SecurityException || !UsbUvcDashcamSource.hasUvcCamera(context)) {
                        Log.w(TAG, "USB dashcam unavailable/denied; falling back to CameraX", err)
                        startCameraX(previewView, analyzer, analysisTarget, videoCapture, onReady, onError, onDashcamBound)
                    } else {
                        Log.e(TAG, "USB dashcam stream failed while device still attached", err)
                        onError(err)
                    }
                },
            )
            usbSource = uvc
            uvc.start()
            return
        }

        startCameraX(previewView, analyzer, analysisTarget, videoCapture, onReady, onError, onDashcamBound)
    }

    private fun registerUsbAttachReceiver() {
        unregisterUsbAttachReceiver()
        val rec = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context?, intent: Intent?) {
                if (intent?.action != UsbManager.ACTION_USB_DEVICE_ATTACHED) return
                val dev = UsbUvcDashcamSource.getUsbDeviceExtra(intent)
                val p = lastParams ?: return
                if (usbSource == null && UsbUvcDashcamSource.isSupportedUsbDashcam(dev) && p.analyzer is FrameAnalyzer) {
                    Log.i(TAG, "USB dashcam hot-plugged; switching from CameraX to USB pipeline")
                    start(p.previewView, p.analyzer, p.analysisTarget, p.videoCapture, p.onReady, p.onError, p.onDashcamBound)
                }
            }
        }
        attachReceiver = rec
        val filter = IntentFilter(UsbManager.ACTION_USB_DEVICE_ATTACHED)
        try {
            val app = context.applicationContext
            if (Build.VERSION.SDK_INT >= 33) {
                app.registerReceiver(rec, filter, Context.RECEIVER_EXPORTED)
            } else {
                @Suppress("DEPRECATION")
                app.registerReceiver(rec, filter)
            }
        } catch (_: Throwable) {
            attachReceiver = null
        }
    }

    private fun unregisterUsbAttachReceiver() {
        val rec = attachReceiver ?: return
        attachReceiver = null
        try { context.applicationContext.unregisterReceiver(rec) } catch (_: Throwable) { }
    }

    private fun startCameraX(
        previewView: PreviewView?,
        analyzer: ImageAnalysis.Analyzer,
        analysisTarget: Size,
        videoCapture: VideoCapture<Recorder>?,
        onReady: () -> Unit,
        onError: (Throwable) -> Unit,
        onDashcamBound: (Boolean) -> Unit,
    ) {
        val future = ProcessCameraProvider.getInstance(context)
        future.addListener({
            try {
                val cp = future.get()
                provider = cp

                val preview = Preview.Builder().build().also { p ->
                    previewView?.let { p.surfaceProvider = it.surfaceProvider }
                }

                val resolution = ResolutionSelector.Builder()
                    .setResolutionStrategy(
                        ResolutionStrategy(analysisTarget, ResolutionStrategy.FALLBACK_RULE_CLOSEST_LOWER_THEN_HIGHER)
                    ).build()

                val analysis = ImageAnalysis.Builder()
                    .setResolutionSelector(resolution)
                    .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                    .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_RGBA_8888)
                    .build()
                    .also { it.setAnalyzer(analyzerExecutor, analyzer) }

                val selector = if (cp.hasCamera(CameraSelector.DEFAULT_BACK_CAMERA)) {
                    CameraSelector.DEFAULT_BACK_CAMERA
                } else {
                    CameraSelector.Builder()
                        .addCameraFilter { infos -> if (infos.isNotEmpty()) listOf(infos[0]) else emptyList() }
                        .build()
                }
                cp.unbindAll()
                var dashcamBound = false
                if (videoCapture != null) {
                    try {
                        cp.bindToLifecycle(lifecycleOwner, selector, preview, analysis, videoCapture)
                        dashcamBound = true
                        Log.i(TAG, "camera bound WITH dashcam; analysis target=$analysisTarget")
                    } catch (t: Throwable) {
                        Log.w(TAG, "3-use-case bind failed; retrying without dashcam", t)
                        cp.unbindAll()
                        cp.bindToLifecycle(lifecycleOwner, selector, preview, analysis)
                        Log.i(TAG, "camera bound (no dashcam); analysis target=$analysisTarget")
                    }
                } else {
                    cp.bindToLifecycle(lifecycleOwner, selector, preview, analysis)
                    Log.i(TAG, "camera bound; analysis target=$analysisTarget")
                }
                onReady()
                onDashcamBound(dashcamBound)
            } catch (t: Throwable) {
                Log.e(TAG, "camera start failed", t)
                onError(t)
            }
        }, ContextCompat.getMainExecutor(context))
    }

    fun stop() {
        unregisterUsbAttachReceiver()
        try { usbSource?.stop() } catch (t: Throwable) { Log.w(TAG, "usb stop failed", t) }
        usbSource = null
        try { provider?.unbindAll() } catch (t: Throwable) { Log.w(TAG, "unbind failed", t) }
    }

    fun shutdown() {
        lastParams = null
        stop()
        analyzerExecutor.shutdown()
    }

    companion object { private const val TAG = "CameraController" }
}
