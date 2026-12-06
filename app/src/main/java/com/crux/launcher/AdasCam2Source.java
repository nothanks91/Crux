package com.crux.launcher;

import android.Manifest;
import android.annotation.TargetApi;
import android.content.Context;
import android.content.pm.PackageManager;
import android.graphics.ImageFormat;
import android.graphics.SurfaceTexture;
import android.hardware.camera2.CameraCaptureSession;
import android.hardware.camera2.CameraCharacteristics;
import android.hardware.camera2.CameraDevice;
import android.hardware.camera2.CameraManager;
import android.hardware.camera2.CaptureRequest;
import android.hardware.camera2.params.StreamConfigurationMap;
import android.media.Image;
import android.media.ImageReader;
import android.os.Build;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.SystemClock;
import android.util.Size;
import android.view.Surface;
import android.view.SurfaceHolder;

import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.List;

/**
 * Camera2 (API 21+) source prioritizing external USB cameras ({@code LENS_FACING == 2}),
 * then back and front cameras, streaming 640x480 YUV_420_888 via {@link ImageReader}.
 */
@TargetApi(21)
final class AdasCam2Source {
    private static final int TARGET_W = 640;
    private static final int TARGET_H = 480;
    private static final int LENS_FACING_EXTERNAL_COMPAT = 2;

    private final Context ctx;
    private final AdasTypes.FrameSink sink;

    private volatile boolean running;
    private HandlerThread thread;
    private Handler handler;

    private CameraDevice cameraDevice;
    private CameraCaptureSession captureSession;
    private ImageReader imageReader;

    private SurfaceTexture extTex;
    private SurfaceHolder extHolder;
    private Surface ownedTexSurface;

    private int streamW = TARGET_W;
    private int streamH = TARGET_H;
    private int chosenFacing = -1;

    AdasCam2Source(Context ctx, AdasTypes.FrameSink sink) {
        this.ctx = ctx.getApplicationContext();
        this.sink = sink;
    }

    static boolean hasAnyCamera(Context c) {
        if (Build.VERSION.SDK_INT < 21) return false;
        try {
            CameraManager cm = (CameraManager) c.getSystemService(Context.CAMERA_SERVICE);
            return cm != null && cm.getCameraIdList().length > 0;
        } catch (Throwable ignored) {
            return false;
        }
    }

    static String describeCameras(Context c) {
        if (Build.VERSION.SDK_INT < 21) return "";
        try {
            CameraManager cm = (CameraManager) c.getSystemService(Context.CAMERA_SERVICE);
            if (cm == null) return "";
            String[] ids = cm.getCameraIdList();
            int ext = 0, back = 0, front = 0;
            for (String id : ids) {
                CameraCharacteristics cc = cm.getCameraCharacteristics(id);
                Integer f = cc.get(CameraCharacteristics.LENS_FACING);
                if (f == null) continue;
                if (f == LENS_FACING_EXTERNAL_COMPAT) ext++;
                else if (f == CameraCharacteristics.LENS_FACING_BACK) back++;
                else if (f == CameraCharacteristics.LENS_FACING_FRONT) front++;
            }
            if (ext > 0) return "External USB";
            if (back > 0) return "Back";
            if (front > 0) return "Front";
            return ids.length > 0 ? ids.length + " cam" : "";
        } catch (Throwable ignored) {
            return "";
        }
    }

    synchronized void setSurface(SurfaceTexture st, SurfaceHolder sh) {
        extTex = st;
        extHolder = sh;
        if (running && handler != null) {
            handler.post(new Runnable() {
                @Override public void run() {
                    if (cameraDevice != null && running) {
                        createSessionLocked();
                    }
                }
            });
        }
    }

    synchronized boolean start() {
        if (running) return true;
        if (Build.VERSION.SDK_INT < 21) return false;
        if (Build.VERSION.SDK_INT >= 23 && ctx.checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            notifyStatus("Camera permission required", true);
            return false;
        }
        running = true;
        thread = new HandlerThread("AdasCam2");
        thread.start();
        handler = new Handler(thread.getLooper());
        handler.post(new Runnable() {
            @Override public void run() {
                openInternal();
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
                    if (t != null) t.quitSafely();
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

    int getStreamWidth() {
        return streamW;
    }

    int getStreamHeight() {
        return streamH;
    }

    private void openInternal() {
        if (!running) return;
        try {
            CameraManager cm = (CameraManager) ctx.getSystemService(Context.CAMERA_SERVICE);
            if (cm == null) {
                notifyStatus("Camera service unavailable", true);
                running = false;
                return;
            }
            String camId = pickBestCameraId(cm);
            if (camId == null) {
                notifyStatus("No Camera2 device found", true);
                running = false;
                return;
            }
            CameraCharacteristics cc = cm.getCameraCharacteristics(camId);
            Integer facing = cc.get(CameraCharacteristics.LENS_FACING);
            chosenFacing = facing != null ? facing : -1;

            Size chosen = new Size(TARGET_W, TARGET_H);
            StreamConfigurationMap map = cc.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP);
            if (map != null) {
                Size[] sizes = map.getOutputSizes(ImageFormat.YUV_420_888);
                Size best = pickBestSize(sizes);
                if (best != null) chosen = best;
            }
            streamW = chosen.getWidth();
            streamH = chosen.getHeight();

            imageReader = ImageReader.newInstance(streamW, streamH, ImageFormat.YUV_420_888, 2);
            imageReader.setOnImageAvailableListener(imageListener, handler);

            cm.openCamera(camId, stateCallback, handler);
        } catch (SecurityException se) {
            Guard.log("AdasCam2Source permission denied: " + se);
            notifyStatus("Camera permission required", true);
            closeInternal();
            running = false;
        } catch (Throwable t) {
            Guard.log("AdasCam2Source open failed: " + t);
            notifyStatus("Camera2 open failed", true);
            closeInternal();
            running = false;
        }
    }

    private final CameraDevice.StateCallback stateCallback = new CameraDevice.StateCallback() {
        @Override public void onOpened(CameraDevice camera) {
            if (!running) {
                camera.close();
                return;
            }
            cameraDevice = camera;
            createSessionLocked();
        }

        @Override public void onDisconnected(CameraDevice camera) {
            Guard.log("AdasCam2Source disconnected");
            notifyStatus("Camera disconnected", true);
            closeInternal();
            running = false;
        }

        @Override public void onError(CameraDevice camera, int error) {
            Guard.log("AdasCam2Source error " + error);
            notifyStatus("Camera error (" + error + ")", true);
            closeInternal();
            running = false;
        }
    };

    private void createSessionLocked() {
        if (cameraDevice == null || imageReader == null || !running) return;
        try {
            if (captureSession != null) {
                try { captureSession.close(); } catch (Throwable ignored) { }
                captureSession = null;
            }
            releaseOwnedSurface();

            List<Surface> targets = new ArrayList<Surface>(2);
            Surface readerSurface = imageReader.getSurface();
            targets.add(readerSurface);

            Surface previewSurface = resolvePreviewSurface();
            if (previewSurface != null && previewSurface.isValid()) {
                targets.add(previewSurface);
            } else {
                previewSurface = null;
            }

            final Surface finalPreview = previewSurface;
            cameraDevice.createCaptureSession(targets, new CameraCaptureSession.StateCallback() {
                @Override public void onConfigured(CameraCaptureSession session) {
                    if (!running || cameraDevice == null) {
                        session.close();
                        return;
                    }
                    captureSession = session;
                    try {
                        CaptureRequest.Builder req = cameraDevice.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW);
                        req.addTarget(imageReader.getSurface());
                        if (finalPreview != null && finalPreview.isValid()) {
                            req.addTarget(finalPreview);
                        }
                        req.set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_VIDEO);
                        session.setRepeatingRequest(req.build(), null, handler);
                        String label = chosenFacing == LENS_FACING_EXTERNAL_COMPAT ? "External USB"
                                : (chosenFacing == CameraCharacteristics.LENS_FACING_FRONT ? "Front" : "Back");
                        notifyStatus("Camera2 (" + label + ") · " + streamW + "x" + streamH, false);
                    } catch (Throwable t) {
                        Guard.log("AdasCam2Source repeating request: " + t);
                        notifyStatus("Camera2 stream failed", true);
                    }
                }

                @Override public void onConfigureFailed(CameraCaptureSession session) {
                    Guard.log("AdasCam2Source session configure failed");
                    notifyStatus("Camera2 configure failed", true);
                }
            }, handler);
        } catch (Throwable t) {
            Guard.log("AdasCam2Source createSession: " + t);
        }
    }

    private Surface resolvePreviewSurface() {
        if (extTex != null) {
            try {
                extTex.setDefaultBufferSize(streamW, streamH);
            } catch (Throwable ignored) { }
            ownedTexSurface = new Surface(extTex);
            return ownedTexSurface;
        }
        if (extHolder != null) {
            return extHolder.getSurface();
        }
        return null;
    }

    private void releaseOwnedSurface() {
        if (ownedTexSurface != null) {
            try { ownedTexSurface.release(); } catch (Throwable ignored) { }
            ownedTexSurface = null;
        }
    }

    private final ImageReader.OnImageAvailableListener imageListener = new ImageReader.OnImageAvailableListener() {
        @Override public void onImageAvailable(ImageReader reader) {
            Image img = null;
            try {
                img = reader.acquireLatestImage();
                if (img == null || !running || sink == null) return;
                Image.Plane[] planes = img.getPlanes();
                if (planes == null || planes.length == 0) return;

                int w = img.getWidth();
                int h = img.getHeight();
                AdasTypes.VisionFrame vf = sink.acquireVisionFrame();
                if (vf != null) {
                    Image.Plane yPlane = planes[0];
                    ByteBuffer yBuf = yPlane.getBuffer();
                    AdasFramePool.downsampleYPlane(yBuf, w, h, yPlane.getRowStride(), yPlane.getPixelStride(), vf.y8);
                    if (vf.rgb320 != null && planes.length >= 3) {
                        AdasFramePool.fillRgb320FromYuv420(
                                yBuf, yPlane.getRowStride(), yPlane.getPixelStride(),
                                planes[1].getBuffer(), planes[2].getBuffer(),
                                planes[1].getRowStride(), planes[1].getPixelStride(),
                                w, h, vf.rgb320);
                    }
                    vf.srcW = w;
                    vf.srcH = h;
                    vf.timestampMs = SystemClock.elapsedRealtime();
                    sink.onVisionFrame(vf);
                }
            } catch (Throwable ignored) {
            } finally {
                if (img != null) {
                    try { img.close(); } catch (Throwable ignored) { }
                }
            }
        }
    };

    private void closeInternal() {
        if (captureSession != null) {
            try { captureSession.close(); } catch (Throwable ignored) { }
            captureSession = null;
        }
        if (cameraDevice != null) {
            try { cameraDevice.close(); } catch (Throwable ignored) { }
            cameraDevice = null;
        }
        if (imageReader != null) {
            try { imageReader.close(); } catch (Throwable ignored) { }
            imageReader = null;
        }
        releaseOwnedSurface();
    }

    private static String pickBestCameraId(CameraManager cm) {
        try {
            String[] ids = cm.getCameraIdList();
            String extId = null, backId = null, frontId = null, anyId = null;
            for (String id : ids) {
                if (anyId == null) anyId = id;
                CameraCharacteristics cc = cm.getCameraCharacteristics(id);
                Integer f = cc.get(CameraCharacteristics.LENS_FACING);
                if (f == null) continue;
                if (f == LENS_FACING_EXTERNAL_COMPAT && extId == null) extId = id;
                else if (f == CameraCharacteristics.LENS_FACING_BACK && backId == null) backId = id;
                else if (f == CameraCharacteristics.LENS_FACING_FRONT && frontId == null) frontId = id;
            }
            if (extId != null) return extId;
            if (backId != null) return backId;
            if (frontId != null) return frontId;
            return anyId;
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static Size pickBestSize(Size[] sizes) {
        if (sizes == null || sizes.length == 0) return null;
        Size best = null;
        int bestScore = Integer.MAX_VALUE;
        for (Size s : sizes) {
            int w = s.getWidth(), h = s.getHeight();
            if (w <= 0 || h <= 0 || w > 1280 || h > 720) continue;
            int score = Math.abs(w - TARGET_W) + Math.abs(h - TARGET_H);
            if (best == null || score < bestScore) {
                best = s;
                bestScore = score;
            }
        }
        return best != null ? best : sizes[0];
    }

    private void notifyStatus(String msg, boolean err) {
        if (sink != null) sink.onCameraStatus(msg, err);
    }
}
