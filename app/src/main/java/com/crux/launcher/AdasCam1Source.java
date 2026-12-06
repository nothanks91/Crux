package com.crux.launcher;

import android.graphics.ImageFormat;
import android.graphics.SurfaceTexture;
import android.hardware.Camera;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.SystemClock;
import android.view.SurfaceHolder;

import java.util.List;

/**
 * Legacy android.hardware.Camera (API 16+) source using {@code setPreviewCallbackWithBuffer}
 * and two pre-allocated NV21 frame buffers for zero-GC streaming across Android 4.1+ head units.
 */
@SuppressWarnings("deprecation")
final class AdasCam1Source {
    private static final int TARGET_W = 640;
    private static final int TARGET_H = 480;

    private final AdasTypes.FrameSink sink;
    private volatile boolean running;
    private Camera camera;
    private HandlerThread thread;
    private Handler handler;

    private SurfaceTexture extTex;
    private SurfaceHolder extHolder;
    private SurfaceTexture dummyTex;

    private int previewW = TARGET_W;
    private int previewH = TARGET_H;

    AdasCam1Source(AdasTypes.FrameSink sink) {
        this.sink = sink;
    }

    static boolean hasAnyCamera() {
        try {
            return Camera.getNumberOfCameras() > 0;
        } catch (Throwable ignored) {
            return false;
        }
    }

    static int cameraCount() {
        try {
            return Camera.getNumberOfCameras();
        } catch (Throwable ignored) {
            return 0;
        }
    }

    synchronized void setSurface(SurfaceTexture st, SurfaceHolder sh) {
        extTex = st;
        extHolder = sh;
        if (running && handler != null) {
            handler.post(new Runnable() {
                @Override public void run() {
                    if (camera != null && running) {
                        try { camera.stopPreview(); } catch (Throwable ignored) { }
                        attachSurfaceLocked();
                        try {
                            camera.setPreviewCallbackWithBuffer(previewCb);
                            camera.startPreview();
                        } catch (Throwable t) {
                            Guard.log("AdasCam1Source restartPreview: " + t);
                        }
                    }
                }
            });
        }
    }

    synchronized boolean start() {
        if (running) return true;
        if (!hasAnyCamera()) {
            notifyStatus("No legacy camera detected", true);
            return false;
        }
        running = true;
        thread = new HandlerThread("AdasCam1");
        thread.start();
        handler = new Handler(thread.getLooper());
        handler.post(new Runnable() {
            @Override public void run() {
                openAndStart();
            }
        });
        return true;
    }

    synchronized void stop() {
        running = false;
        final HandlerThread t = thread;
        Handler h = handler;
        thread = null;
        handler = null;
        if (h != null) {
            h.post(new Runnable() {
                @Override public void run() {
                    closeInternal();
                    if (t != null) t.quit();
                }
            });
            try { t.join(800); } catch (InterruptedException ignored) { }
        } else {
            closeInternal();
        }
    }

    boolean isRunning() {
        return running;
    }

    int getPreviewWidth() {
        return previewW;
    }

    int getPreviewHeight() {
        return previewH;
    }

    private void openAndStart() {
        if (!running) return;
        int camId = pickCameraId();
        if (camId < 0) {
            notifyStatus("No camera available", true);
            running = false;
            return;
        }
        try {
            camera = Camera.open(camId);
            Camera.Parameters params = camera.getParameters();
            Camera.Size best = pickBestSize(params.getSupportedPreviewSizes());
            previewW = best != null ? best.width : TARGET_W;
            previewH = best != null ? best.height : TARGET_H;

            params.setPreviewSize(previewW, previewH);
            params.setPreviewFormat(ImageFormat.NV21);
            List<String> focusModes = params.getSupportedFocusModes();
            if (focusModes != null) {
                if (focusModes.contains(Camera.Parameters.FOCUS_MODE_CONTINUOUS_VIDEO)) {
                    params.setFocusMode(Camera.Parameters.FOCUS_MODE_CONTINUOUS_VIDEO);
                } else if (focusModes.contains(Camera.Parameters.FOCUS_MODE_FIXED)) {
                    params.setFocusMode(Camera.Parameters.FOCUS_MODE_FIXED);
                }
            }
            try {
                camera.setParameters(params);
            } catch (Throwable ignored) {
                // Some head unit HALs reject focus or format mutations; keep default params
                Camera.Size actual = camera.getParameters().getPreviewSize();
                if (actual != null) {
                    previewW = actual.width;
                    previewH = actual.height;
                }
            }

            int bufSize = (previewW * previewH * ImageFormat.getBitsPerPixel(ImageFormat.NV21)) / 8;
            if (bufSize <= 0) bufSize = previewW * previewH * 3 / 2;
            camera.addCallbackBuffer(new byte[bufSize]);
            camera.addCallbackBuffer(new byte[bufSize]);
            camera.setPreviewCallbackWithBuffer(previewCb);

            attachSurfaceLocked();
            camera.startPreview();
            notifyStatus("Camera1 · " + previewW + "x" + previewH, false);
        } catch (Throwable t) {
            Guard.log("AdasCam1Source open failed: " + t);
            notifyStatus("Camera open failed", true);
            closeInternal();
            running = false;
        }
    }

    private void attachSurfaceLocked() {
        if (camera == null) return;
        try {
            if (extTex != null) {
                camera.setPreviewTexture(extTex);
            } else if (extHolder != null) {
                camera.setPreviewDisplay(extHolder);
            } else {
                if (dummyTex == null) {
                    dummyTex = new SurfaceTexture(0);
                }
                camera.setPreviewTexture(dummyTex);
            }
        } catch (Throwable t) {
            Guard.log("AdasCam1Source attachSurface: " + t);
        }
    }

    private final Camera.PreviewCallback previewCb = new Camera.PreviewCallback() {
        @Override public void onPreviewFrame(byte[] data, Camera cam) {
            if (!running || data == null) return;
            try {
                if (sink != null) {
                    AdasTypes.VisionFrame vf = sink.acquireVisionFrame();
                    if (vf != null) {
                        AdasFramePool.downsampleNV21(data, previewW, previewH, vf.y8);
                        if (vf.rgb320 != null) {
                            AdasFramePool.fillRgb320FromNV21(data, previewW, previewH, vf.rgb320);
                        }
                        vf.srcW = previewW;
                        vf.srcH = previewH;
                        vf.timestampMs = SystemClock.elapsedRealtime();
                        sink.onVisionFrame(vf);
                    }
                }
            } finally {
                if (running && cam != null) {
                    try { cam.addCallbackBuffer(data); } catch (Throwable ignored) { }
                }
            }
        }
    };

    private void closeInternal() {
        Camera c = camera;
        camera = null;
        if (c != null) {
            try { c.setPreviewCallbackWithBuffer(null); } catch (Throwable ignored) { }
            try { c.stopPreview(); } catch (Throwable ignored) { }
            try { c.release(); } catch (Throwable ignored) { }
        }
        SurfaceTexture dt = dummyTex;
        dummyTex = null;
        if (dt != null) {
            try { dt.release(); } catch (Throwable ignored) { }
        }
    }

    private static int pickCameraId() {
        int n = cameraCount();
        if (n <= 0) return -1;
        Camera.CameraInfo info = new Camera.CameraInfo();
        for (int i = 0; i < n; i++) {
            Camera.getCameraInfo(i, info);
            if (info.facing == Camera.CameraInfo.CAMERA_FACING_BACK) return i;
        }
        return 0;
    }

    private static Camera.Size pickBestSize(List<Camera.Size> sizes) {
        if (sizes == null || sizes.isEmpty()) return null;
        Camera.Size best = null;
        int bestScore = Integer.MAX_VALUE;
        for (Camera.Size s : sizes) {
            if (s.width <= 0 || s.height <= 0 || s.width > 1280 || s.height > 720) continue;
            int score = Math.abs(s.width - TARGET_W) + Math.abs(s.height - TARGET_H);
            if (best == null || score < bestScore) {
                best = s;
                bestScore = score;
            }
        }
        return best != null ? best : sizes.get(0);
    }

    private void notifyStatus(String msg, boolean err) {
        if (sink != null) sink.onCameraStatus(msg, err);
    }
}
