package com.crux.launcher;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.SurfaceTexture;
import android.os.Build;
import android.view.Surface;
import android.view.SurfaceHolder;
import android.view.SurfaceView;
import android.view.TextureView;
import android.view.View;
import android.widget.FrameLayout;

/**
 * Camera Mode host view.
 * Layers:
 * 1. TextureView (API 19+) or SurfaceView fallback (API 16-18) for Camera1/Camera2 preview.
 * 2. Zero-allocation BitmapBlitView for UVC MJPEG/YUY2 and Demo simulation Bitmaps.
 * 3. AdasHudOverlay for real-time lane corridor, detections, TTC, speed, and alerts.
 */
public class AdasCameraView extends FrameLayout {

    public interface SurfaceListener {
        void onSurfaceAvailable();
        void onSurfaceDestroyed();
    }

    private final TextureView textureView;
    private final SurfaceView surfaceView;
    private final BitmapBlitView bitmapView;
    private final AdasHudOverlay hudOverlay;

    private SurfaceListener surfaceListener;
    private SurfaceTexture activeSurfaceTexture;
    private SurfaceHolder activeSurfaceHolder;
    private Surface activeSurface;
    private boolean surfaceReady;

    public AdasCameraView(Context context) {
        super(context);
        setBackgroundColor(0xFF0B0D12);

        LayoutParams match = new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT);

        if (Build.VERSION.SDK_INT >= 19) {
            surfaceView = null;
            textureView = new TextureView(context);
            textureView.setSurfaceTextureListener(new TextureView.SurfaceTextureListener() {
                @Override
                public void onSurfaceTextureAvailable(SurfaceTexture surface, int width, int height) {
                    activeSurfaceTexture = surface;
                    releaseSurfaceObj();
                    activeSurface = new Surface(surface);
                    surfaceReady = true;
                    if (surfaceListener != null) surfaceListener.onSurfaceAvailable();
                }

                @Override
                public void onSurfaceTextureSizeChanged(SurfaceTexture surface, int width, int height) {
                    // Matrix adjustment handled automatically by TextureView scaling
                }

                @Override
                public boolean onSurfaceTextureDestroyed(SurfaceTexture surface) {
                    surfaceReady = false;
                    activeSurfaceTexture = null;
                    if (surfaceListener != null) surfaceListener.onSurfaceDestroyed();
                    releaseSurfaceObj();
                    return true;
                }

                @Override
                public void onSurfaceTextureUpdated(SurfaceTexture surface) {
                }
            });
            addView(textureView, match);
        } else {
            textureView = null;
            surfaceView = new SurfaceView(context);
            surfaceView.getHolder().addCallback(new SurfaceHolder.Callback() {
                @Override
                public void surfaceCreated(SurfaceHolder holder) {
                    activeSurfaceHolder = holder;
                    activeSurface = holder.getSurface();
                    surfaceReady = true;
                    if (surfaceListener != null) surfaceListener.onSurfaceAvailable();
                }

                @Override
                public void surfaceChanged(SurfaceHolder holder, int format, int width, int height) {
                    activeSurfaceHolder = holder;
                    activeSurface = holder.getSurface();
                }

                @Override
                public void surfaceDestroyed(SurfaceHolder holder) {
                    surfaceReady = false;
                    activeSurfaceHolder = null;
                    activeSurface = null;
                    if (surfaceListener != null) surfaceListener.onSurfaceDestroyed();
                }
            });
            addView(surfaceView, match);
        }

        hudOverlay = new AdasHudOverlay(context);
        bitmapView = new BitmapBlitView(context, hudOverlay);
        bitmapView.setVisibility(View.GONE);
        addView(bitmapView, match);
        addView(hudOverlay, match);
    }

    private void releaseSurfaceObj() {
        if (textureView != null && activeSurface != null) {
            try { activeSurface.release(); } catch (Throwable ignored) { }
            activeSurface = null;
        }
    }

    public void setSurfaceListener(SurfaceListener listener) {
        this.surfaceListener = listener;
        if (surfaceReady && listener != null) {
            listener.onSurfaceAvailable();
        }
    }

    public boolean isSurfaceReady() {
        return surfaceReady;
    }

    public TextureView getTextureView() {
        return textureView;
    }

    public SurfaceView getSurfaceView() {
        return surfaceView;
    }

    public SurfaceTexture getSurfaceTexture() {
        return activeSurfaceTexture;
    }

    public SurfaceHolder getSurfaceHolder() {
        return activeSurfaceHolder;
    }

    public Surface getSurface() {
        return activeSurface;
    }

    public void onPreviewBitmap(Bitmap bmp) {
        if (bmp == null) return;
        bitmapView.setBitmap(bmp);
        if (bitmapView.getVisibility() != View.VISIBLE) {
            post(new Runnable() {
                @Override
                public void run() {
                    bitmapView.setVisibility(View.VISIBLE);
                }
            });
        }
    }

    public void clearPreviewBitmap() {
        bitmapView.setBitmap(null);
        hudOverlay.setContentRect(0f, 0f, getWidth(), getHeight());
        if (bitmapView.getVisibility() != View.GONE) {
            post(new Runnable() {
                @Override
                public void run() {
                    bitmapView.setVisibility(View.GONE);
                }
            });
        }
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        if (bitmapView.getVisibility() != View.VISIBLE && w > 0 && h > 0) {
            hudOverlay.setContentRect(0f, 0f, w, h);
        }
    }

    public void setFrameState(AdasTypes.FrameState state) {
        hudOverlay.setFrameState(state);
    }

    public void setCalibration(AdasTypes.Calibration cal) {
        hudOverlay.setCalibration(cal);
    }

    public void setTopInsetPx(int px) {
        hudOverlay.setTopInsetPx(px);
    }

    public AdasHudOverlay getHudOverlay() {
        return hudOverlay;
    }

    public void release() {
        surfaceListener = null;
        bitmapView.setBitmap(null);
        releaseSurfaceObj();
    }

    private static final class BitmapBlitView extends View {
        private final Object lock = new Object();
        private final Paint paint = new Paint(Paint.FILTER_BITMAP_FLAG);
        private final Matrix matrix = new Matrix();
        private final AdasHudOverlay overlay;
        private Bitmap bmp;
        private int lastBw, lastBh, lastVw, lastVh;

        BitmapBlitView(Context context, AdasHudOverlay overlay) {
            super(context);
            this.overlay = overlay;
            setBackgroundColor(0xFF0B0D12);
        }

        void setBitmap(Bitmap b) {
            synchronized (lock) {
                this.bmp = b;
                if (b == null) {
                    lastBw = 0;
                    lastBh = 0;
                }
            }
            postInvalidate();
        }

        @Override
        protected void onDraw(Canvas canvas) {
            int vw = getWidth(), vh = getHeight();
            if (vw <= 0 || vh <= 0) return;
            synchronized (lock) {
                Bitmap b = this.bmp;
                if (b == null || b.isRecycled()) return;
                int bw = b.getWidth(), bh = b.getHeight();
                if (bw <= 0 || bh <= 0) return;
                if (bw != lastBw || bh != lastBh || vw != lastVw || vh != lastVh) {
                    final float scale = Math.max((float) vw / bw, (float) vh / bh);
                    final float drawW = bw * scale;
                    final float drawH = bh * scale;
                    final float dx = (vw - drawW) * 0.5f;
                    final float dy = (vh - drawH) * 0.5f;
                    matrix.reset();
                    matrix.postScale(scale, scale);
                    matrix.postTranslate(dx, dy);
                    lastBw = bw;
                    lastBh = bh;
                    lastVw = vw;
                    lastVh = vh;
                    if (overlay != null) {
                        overlay.setContentRect(dx, dy, drawW, drawH);
                    }
                }
                canvas.drawBitmap(b, matrix, paint);
            }
        }
    }
}
