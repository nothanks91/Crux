package com.crux.launcher;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Shader;
import android.os.SystemClock;

/**
 * Synthetic 12 FPS animated highway scene generator producing 640x360 preview Bitmaps and
 * 160x120 {@link AdasTypes.VisionFrame}s so Camera, 3D Road, Reality, FCW, LDW, pedestrian, and
 * LVDA pipelines can be tested offline without a physical camera.
 */
final class AdasDemoSource {
    static final int W = 640;
    static final int H = 360;
    private static final long FRAME_PERIOD_MS = 83L; // ~12 FPS

    private final AdasFramePool pool;
    private final AdasTypes.FrameSink sink;

    private volatile boolean running;
    private Thread thread;

    // Pre-allocated drawing primitives for zero-GC 12 FPS rendering
    private final Canvas canvas = new Canvas();
    private final Paint skyPaint = new Paint();
    private final Paint hillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint grassPaint = new Paint();
    private final Paint roadPaint = new Paint();
    private final Paint linePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint strokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path polyPath = new Path();
    private final RectF rectF = new RectF();

    AdasDemoSource(AdasFramePool pool, AdasTypes.FrameSink sink) {
        this.pool = pool;
        this.sink = sink;
        initPaints();
    }

    private void initPaints() {
        int horizonY = Math.round(H * 0.44f);
        skyPaint.setShader(new LinearGradient(0, 0, 0, horizonY,
                0xFF2B4C7E, 0xFF8DB6D8, Shader.TileMode.CLAMP));
        hillPaint.setColor(0xFF33474F);
        grassPaint.setColor(0xFF2A3B2C);
        roadPaint.setColor(0xFF2D3138);
        linePaint.setColor(0xFFF0F4F8);
        linePaint.setStyle(Paint.Style.FILL);
        strokePaint.setStyle(Paint.Style.STROKE);
    }

    synchronized boolean start() {
        if (running) return true;
        running = true;
        thread = new Thread(new Runnable() {
            @Override public void run() {
                runLoop();
            }
        }, "AdasDemoSource");
        thread.start();
        return true;
    }

    synchronized void stop() {
        running = false;
        Thread t = thread;
        thread = null;
        if (t != null) {
            t.interrupt();
            try { t.join(500); } catch (InterruptedException ignored) { }
        }
    }

    boolean isRunning() {
        return running;
    }

    private void runLoop() {
        if (sink != null) {
            sink.onCameraStatus("Demo Simulation · 12 FPS", false);
        }
        long startMs = SystemClock.elapsedRealtime();
        float scrollOffset = 0f;
        long prevMs = startMs;

        while (running) {
            long frameStart = SystemClock.elapsedRealtime();
            float dt = Math.max(0.01f, Math.min(0.25f, (frameStart - prevMs) * 0.001f));
            prevMs = frameStart;
            float elapsedSec = (frameStart - startMs) * 0.001f;

            // 20-second stop-and-go cycle:
            // 0..13s cruising (speed > 0, oscillating lead vehicle)
            // 13..15s braking for red light
            // 15..18s stopped at red light
            // 18..20s light turns green, lead car pulls away (LVDA)
            float cycle = elapsedSec % 20f;
            float speedFactor;
            boolean redLight = false;
            boolean greenGo = false;
            float leadDistM;

            if (cycle < 13f) {
                speedFactor = 1.0f;
                // Smooth oscillation from 28m down to 8.5m and back
                leadDistM = 18.2f + 9.8f * (float) Math.cos(cycle * (Math.PI * 2.0 / 13.0));
            } else if (cycle < 15f) {
                float k = (cycle - 13f) * 0.5f;
                speedFactor = 1f - k;
                redLight = true;
                leadDistM = 22f - 12f * k;
            } else if (cycle < 18f) {
                speedFactor = 0f;
                redLight = true;
                leadDistM = 10f;
            } else {
                float k = (cycle - 18f) * 0.5f;
                speedFactor = 0.15f + 0.65f * k;
                greenGo = true;
                leadDistM = 10f + 18f * k;
            }

            scrollOffset = (scrollOffset + dt * speedFactor * 1.8f) % 1f;

            Bitmap bmp = pool.acquirePreviewBitmap(W, H);
            if (bmp != null && sink != null) {
                renderScene(bmp, elapsedSec, cycle, scrollOffset, leadDistM, redLight, greenGo);

                AdasTypes.VisionFrame vf = sink.acquireVisionFrame();
                if (vf != null) {
                    int[] scratch = pool.acquireArgbScratch(W * H);
                    AdasFramePool.downsampleBitmapToY8(bmp, vf.y8, scratch);
                    if (vf.rgb320 != null) {
                        AdasFramePool.fillRgb320FromArgb(scratch, W, H, vf.rgb320);
                    }
                    vf.srcW = W;
                    vf.srcH = H;
                    vf.timestampMs = frameStart;
                    sink.onPreviewBitmap(bmp);
                    sink.onVisionFrame(vf);
                } else {
                    sink.onPreviewBitmap(bmp);
                }
            }

            long spent = SystemClock.elapsedRealtime() - frameStart;
            long sleep = FRAME_PERIOD_MS - spent;
            if (sleep > 2) {
                try { Thread.sleep(sleep); } catch (InterruptedException e) { break; }
            }
        }
    }

    private void renderScene(
            Bitmap bmp, float elapsedSec, float cycle, float scrollOffset,
            float leadDistM, boolean redLight, boolean greenGo) {
        canvas.setBitmap(bmp);

        final float horY = H * 0.44f;
        final float vpX = W * 0.50f;

        // Sky & ground
        canvas.drawRect(0, 0, W, horY, skyPaint);
        canvas.drawRect(0, horY, W, H, grassPaint);

        // Distant hills along horizon
        polyPath.reset();
        polyPath.moveTo(0, horY);
        polyPath.lineTo(W * 0.15f, horY - 18f);
        polyPath.lineTo(W * 0.34f, horY - 8f);
        polyPath.lineTo(W * 0.55f, horY - 22f);
        polyPath.lineTo(W * 0.78f, horY - 10f);
        polyPath.lineTo(W, horY - 16f);
        polyPath.lineTo(W, horY);
        polyPath.close();
        canvas.drawPath(polyPath, hillPaint);

        // Asphalt road trapezoid
        polyPath.reset();
        polyPath.moveTo(vpX - 24f, horY);
        polyPath.lineTo(vpX + 24f, horY);
        polyPath.lineTo(W * 1.08f, H);
        polyPath.lineTo(-W * 0.08f, H);
        polyPath.close();
        canvas.drawPath(polyPath, roadPaint);

        // Subtle shoulder stripes
        linePaint.setAlpha(205);
        drawPerspectiveLine(vpX - 18f, horY, W * 0.06f, H, 2f, 8f);
        drawPerspectiveLine(vpX + 18f, horY, W * 0.94f, H, 2f, 8f);

        // Ego-lane dashed markers (high contrast for Sobel + Hough lane detector)
        linePaint.setAlpha(245);
        int numDashes = 7;
        for (int i = 0; i < numDashes; i++) {
            float t0 = ((i + scrollOffset) / numDashes);
            float t1 = t0 + 0.075f;
            if (t0 > 1f) continue;
            if (t1 > 1f) t1 = 1f;
            // Perspective foreshortening: quadratic mapping from horizon to bottom
            float p0 = t0 * t0;
            float p1 = t1 * t1;
            float y0 = horY + p0 * (H - horY);
            float y1 = horY + p1 * (H - horY);
            if (y1 - y0 < 2f) continue;

            float lx0 = lerp(vpX - 9f, W * 0.22f, p0);
            float lx1 = lerp(vpX - 9f, W * 0.22f, p1);
            drawPerspectiveLine(lx0, y0, lx1, y1, 2f + 3f * p0, 2f + 3f * p1);

            float rx0 = lerp(vpX + 9f, W * 0.78f, p0);
            float rx1 = lerp(vpX + 9f, W * 0.78f, p1);
            drawPerspectiveLine(rx0, y0, rx1, y1, 2f + 3f * p0, 2f + 3f * p1);
        }

        // Overhead traffic gantry during stoplight phase (12.5s..20s)
        if (cycle >= 12.5f) {
            drawTrafficGantry(horY, vpX, redLight, greenGo);
        }

        // Occasional crossing pedestrian/cyclist on right shoulder (6s..10s of each cycle)
        if (cycle >= 6f && cycle <= 10.5f) {
            float pk = (cycle - 6f) / 4.5f;
            float px = lerp(W * 0.88f, W * 0.62f, pk);
            float py = H * 0.72f;
            drawPedestrian(px, py, 34f);
        }

        // Lead vehicle ahead (dark shadow bar + crisp bumper/taillights for symmetry verifier)
        float laneSway = (float) Math.sin(elapsedSec * 0.55) * 0.025f;
        drawLeadVehicle(vpX + laneSway * W, horY, leadDistM, redLight || leadDistM < 13f);
    }

    private void drawPerspectiveLine(float x0, float y0, float x1, float y1, float w0, float w1) {
        polyPath.reset();
        polyPath.moveTo(x0 - w0, y0);
        polyPath.lineTo(x0 + w0, y0);
        polyPath.lineTo(x1 + w1, y1);
        polyPath.lineTo(x1 - w1, y1);
        polyPath.close();
        canvas.drawPath(polyPath, linePaint);
    }

    private void drawLeadVehicle(float cx, float horY, float distM, boolean braking) {
        // Pinhole projection matching 120-deg FOV on 640px width (f ~ 185 px)
        float focal = 185f;
        float carW = Math.max(24f, Math.min(240f, (1.75f * focal) / Math.max(5f, distM)));
        float carH = carW * 0.76f;
        float groundY = horY + (1.45f * focal) / Math.max(5f, distM) * 0.85f;
        groundY = Math.min(H - 22f, Math.max(horY + 12f, groundY));

        float x1 = cx - carW * 0.5f;
        float x2 = cx + carW * 0.5f;
        float y2 = groundY;
        float y1 = y2 - carH;

        // 1. Dark under-chassis shadow bar (detected by AdasLite shadow verifier)
        fillPaint.setColor(0xFF090B0E);
        rectF.set(x1 - carW * 0.05f, y2 - carH * 0.08f, x2 + carW * 0.05f, y2 + carH * 0.07f);
        canvas.drawRoundRect(rectF, 4f, 4f, fillPaint);

        // 2. Tires
        fillPaint.setColor(0xFF14171C);
        float tireW = carW * 0.16f;
        float tireH = carH * 0.16f;
        rectF.set(x1 + carW * 0.04f, y2 - tireH * 0.7f, x1 + carW * 0.04f + tireW, y2 + tireH * 0.2f);
        canvas.drawRect(rectF, fillPaint);
        rectF.set(x2 - carW * 0.04f - tireW, y2 - tireH * 0.7f, x2 - carW * 0.04f, y2 + tireH * 0.2f);
        canvas.drawRect(rectF, fillPaint);

        // 3. Lower body
        fillPaint.setColor(0xFF4B5563);
        rectF.set(x1, y1 + carH * 0.36f, x2, y2 - carH * 0.06f);
        canvas.drawRoundRect(rectF, carW * 0.07f, carW * 0.07f, fillPaint);

        // 4. Cabin trapezoid
        polyPath.reset();
        polyPath.moveTo(x1 + carW * 0.16f, y1);
        polyPath.lineTo(x2 - carW * 0.16f, y1);
        polyPath.lineTo(x2 - carW * 0.04f, y1 + carH * 0.40f);
        polyPath.lineTo(x1 + carW * 0.04f, y1 + carH * 0.40f);
        polyPath.close();
        fillPaint.setColor(0xFF64748B);
        canvas.drawPath(polyPath, fillPaint);

        // 5. Rear windshield
        polyPath.reset();
        polyPath.moveTo(x1 + carW * 0.20f, y1 + carH * 0.06f);
        polyPath.lineTo(x2 - carW * 0.20f, y1 + carH * 0.06f);
        polyPath.lineTo(x2 - carW * 0.10f, y1 + carH * 0.36f);
        polyPath.lineTo(x1 + carW * 0.10f, y1 + carH * 0.36f);
        polyPath.close();
        fillPaint.setColor(0xFF182230);
        canvas.drawPath(polyPath, fillPaint);

        // 6. Taillights (bright red when braking)
        fillPaint.setColor(braking ? 0xFFFF2419 : 0xFFB82018);
        float lightW = carW * 0.19f;
        float lightH = carH * 0.12f;
        float lightY = y1 + carH * 0.44f;
        rectF.set(x1 + carW * 0.06f, lightY, x1 + carW * 0.06f + lightW, lightY + lightH);
        canvas.drawRoundRect(rectF, 3f, 3f, fillPaint);
        rectF.set(x2 - carW * 0.06f - lightW, lightY, x2 - carW * 0.06f, lightY + lightH);
        canvas.drawRoundRect(rectF, 3f, 3f, fillPaint);

        // 7. License plate
        fillPaint.setColor(0xFFE5E7EB);
        rectF.set(cx - carW * 0.13f, y1 + carH * 0.56f, cx + carW * 0.13f, y1 + carH * 0.69f);
        canvas.drawRect(rectF, fillPaint);
    }

    private void drawTrafficGantry(float horY, float vpX, boolean red, boolean green) {
        float barY = horY - 76f;
        fillPaint.setColor(0xFF1F2937);
        canvas.drawRect(vpX - 160f, barY, vpX + 160f, barY + 6f, fillPaint);
        canvas.drawRect(vpX - 156f, barY, vpX - 150f, horY, fillPaint);
        canvas.drawRect(vpX + 150f, barY, vpX + 156f, horY, fillPaint);

        // Signal housing
        rectF.set(vpX - 12f, barY - 2f, vpX + 12f, barY + 34f);
        canvas.drawRoundRect(rectF, 4f, 4f, fillPaint);
        fillPaint.setColor(red ? 0xFFFF2E1F : 0xFF3A1818);
        canvas.drawCircle(vpX, barY + 8f, 5f, fillPaint);
        fillPaint.setColor(green ? 0xFF1FE86A : 0xFF183A22);
        canvas.drawCircle(vpX, barY + 24f, 5f, fillPaint);
    }

    private void drawPedestrian(float cx, float footY, float h) {
        fillPaint.setColor(0xFFF59E0B); // High-vis jacket
        canvas.drawCircle(cx, footY - h * 0.85f, h * 0.12f, fillPaint);
        rectF.set(cx - h * 0.14f, footY - h * 0.72f, cx + h * 0.14f, footY - h * 0.35f);
        canvas.drawRoundRect(rectF, 3f, 3f, fillPaint);
        fillPaint.setColor(0xFF1E293B);
        canvas.drawRect(cx - h * 0.11f, footY - h * 0.35f, cx - h * 0.02f, footY, fillPaint);
        canvas.drawRect(cx + h * 0.02f, footY - h * 0.35f, cx + h * 0.11f, footY, fillPaint);
    }

    private static float lerp(float a, float b, float t) {
        return a + (b - a) * t;
    }
}
