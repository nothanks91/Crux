package com.crux.launcher;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.view.View;

/**
 * Animated Material 3 expressive squiggly media progress bar (API 16+ safe).
 * Renders a smooth sine wave along the active region while playing and
 * flattens smoothly into a clean track bar when paused.
 */
public final class M3WaveProgressView extends View {

    private final float s;
    private final Paint wavePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint trackPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint thumbPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path wavePath = new Path();
    private final RectF thumbRect = new RectF();

    private float progress = 0f;
    private boolean playing = false;
    private boolean attached = false;
    private float phase = 0f;
    private float ampFraction = 0f;
    private long lastFrameMs = 0L;

    public M3WaveProgressView(Context ctx, float scale) {
        super(ctx);
        this.s = Math.max(0.5f, scale);

        wavePaint.setStyle(Paint.Style.STROKE);
        wavePaint.setStrokeCap(Paint.Cap.ROUND);
        wavePaint.setStrokeJoin(Paint.Join.ROUND);
        wavePaint.setStrokeWidth(3.2f * s);
        wavePaint.setColor(0xFFFFFFFF);

        trackPaint.setStyle(Paint.Style.STROKE);
        trackPaint.setStrokeCap(Paint.Cap.ROUND);
        trackPaint.setStrokeWidth(3.0f * s);
        trackPaint.setColor(0x4DFFFFFF);

        thumbPaint.setStyle(Paint.Style.FILL);
        thumbPaint.setColor(0xFFFFFFFF);
    }

    public void setColors(int activeColor, int trackColor) {
        if (wavePaint.getColor() != activeColor || trackPaint.getColor() != trackColor) {
            wavePaint.setColor(activeColor);
            thumbPaint.setColor(activeColor);
            trackPaint.setColor(trackColor);
            invalidate();
        }
    }

    public void setProgress(float value) {
        float clamped = Math.max(0f, Math.min(1f, value));
        if (Math.abs(clamped - progress) > 0.0005f) {
            progress = clamped;
            invalidate();
        }
    }

    public void setPlaying(boolean isPlaying) {
        if (this.playing != isPlaying) {
            this.playing = isPlaying;
            lastFrameMs = 0L;
            invalidate();
        }
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        attached = true;
        lastFrameMs = 0L;
        if (playing) invalidate();
    }

    @Override
    protected void onDetachedFromWindow() {
        attached = false;
        super.onDetachedFromWindow();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        int w = getWidth();
        int h = getHeight();
        if (w <= 0 || h <= 0) return;

        long now = android.os.SystemClock.uptimeMillis();
        float dt = lastFrameMs > 0L ? Math.min(0.06f, (now - lastFrameMs) / 1000f) : 0.016f;
        lastFrameMs = now;

        boolean animating = false;
        if (playing && progress > 0f && attached && getVisibility() == VISIBLE) {
            phase += dt * 4.4f;
            if (phase > Math.PI * 200f) phase -= (float) (Math.PI * 200f);
            if (ampFraction < 1f) {
                ampFraction = Math.min(1f, ampFraction + dt * 5f);
            }
            animating = true;
        } else if (ampFraction > 0f) {
            ampFraction = Math.max(0f, ampFraction - dt * 5f);
            animating = ampFraction > 0f;
        }

        float cy = h * 0.5f;
        float padX = 4f * s;
        float span = Math.max(1f, w - padX * 2f);
        float activeX = padX + span * progress;
        float gap = 5f * s;

        // Right-hand inactive track
        float trackStart = progress > 0.01f ? Math.min(w - padX, activeX + gap) : padX;
        if (w - padX - trackStart > 1f) {
            canvas.drawLine(trackStart, cy, w - padX, cy, trackPaint);
        }

        // Left-hand wavy or straight active segment
        float activeEnd = Math.max(padX, activeX - gap);
        if (progress > 0.005f && activeEnd > padX + 1f) {
            float amp = 2.6f * s * ampFraction;
            if (amp < 0.25f) {
                canvas.drawLine(padX, cy, activeEnd, cy, wavePaint);
            } else {
                wavePath.reset();
                float waveLen = 22f * s;
                float step = Math.max(2f, 2.5f * s);
                wavePath.moveTo(padX, cy + (float) Math.sin(phase) * amp);
                for (float x = padX + step; x < activeEnd; x += step) {
                    float a = (x / waveLen) * (float) (Math.PI * 2.0) - phase;
                    wavePath.lineTo(x, cy + (float) Math.sin(a) * amp);
                }
                float endAngle = (activeEnd / waveLen) * (float) (Math.PI * 2.0) - phase;
                wavePath.lineTo(activeEnd, cy + (float) Math.sin(endAngle) * amp);
                canvas.drawPath(wavePath, wavePaint);
            }
        }

        // Vertical M3 pill handle
        float thumbW = 4f * s;
        float thumbH = Math.min(h - 2f * s, 14f * s);
        float tx = Math.max(padX, Math.min(w - padX, activeX));
        thumbRect.set(tx - thumbW * 0.5f, cy - thumbH * 0.5f, tx + thumbW * 0.5f, cy + thumbH * 0.5f);
        canvas.drawRoundRect(thumbRect, thumbW * 0.5f, thumbW * 0.5f, thumbPaint);

        if (animating) {
            postInvalidateDelayed(33);
        }
    }
}
