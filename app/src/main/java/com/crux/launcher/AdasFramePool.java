package com.crux.launcher;

import android.graphics.Bitmap;

import java.nio.ByteBuffer;

/**
 * Zero-allocation frame pool and fast integer color/luma downsamplers for ADAS vision pipelines.
 * Keeps a 3-slot ring buffer of {@link AdasTypes.VisionFrame} and a 2-slot ring buffer of
 * preview Bitmaps so camera/UVC capture threads avoid per-frame GC stalls on head units.
 */
final class AdasFramePool {
    private static final int RING_VISION = 3;
    private static final int RING_BITMAP = 2;

    private final AdasTypes.VisionFrame[] visionRing = new AdasTypes.VisionFrame[RING_VISION];
    private int visionCursor;

    private final Bitmap[] previewRing = new Bitmap[RING_BITMAP];
    private int previewW, previewH;
    private int previewCursor;

    private int[] argbScratch;

    AdasFramePool() {
        for (int i = 0; i < RING_VISION; i++) {
            visionRing[i] = new AdasTypes.VisionFrame();
        }
    }

    /** Acquires the next reusable VisionFrame from the 3-slot ring buffer. */
    synchronized AdasTypes.VisionFrame acquireVisionFrame() {
        AdasTypes.VisionFrame vf = visionRing[visionCursor];
        visionCursor = (visionCursor + 1) % RING_VISION;
        vf.timestampMs = 0L;
        return vf;
    }

    /** Acquires a reusable mutable ARGB_8888 preview Bitmap of exact dimensions (w x h). */
    synchronized Bitmap acquirePreviewBitmap(int w, int h) {
        if (w <= 0 || h <= 0) return null;
        if (previewW != w || previewH != h) {
            recyclePreviewBitmaps();
            previewW = w;
            previewH = h;
        }
        Bitmap bmp = previewRing[previewCursor];
        if (bmp == null || bmp.isRecycled() || bmp.getWidth() != w || bmp.getHeight() != h) {
            bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
            previewRing[previewCursor] = bmp;
        }
        previewCursor = (previewCursor + 1) % RING_BITMAP;
        return bmp;
    }

    /** Returns a reusable int[] scratch buffer of at least minLen elements. */
    synchronized int[] acquireArgbScratch(int minLen) {
        if (argbScratch == null || argbScratch.length < minLen) {
            argbScratch = new int[minLen];
        }
        return argbScratch;
    }

    synchronized void recycle() {
        recyclePreviewBitmaps();
        argbScratch = null;
    }

    private void recyclePreviewBitmaps() {
        for (int i = 0; i < RING_BITMAP; i++) {
            if (previewRing[i] != null && !previewRing[i].isRecycled()) {
                previewRing[i].recycle();
            }
            previewRing[i] = null;
        }
    }

    // ── Fast integer downsamplers to 160x120 Y8 ──

    /** Downsamples an NV21 Y-plane (srcW x srcH) into dstY8 (VisionFrame.W x VisionFrame.H). */
    static void downsampleNV21(byte[] nv21, int srcW, int srcH, byte[] dstY8) {
        if (nv21 == null || dstY8 == null || srcW <= 0 || srcH <= 0) return;
        final int dw = AdasTypes.VisionFrame.W;
        final int dh = AdasTypes.VisionFrame.H;
        if (dstY8.length < dw * dh || nv21.length < srcW * srcH) return;

        final boolean box2 = srcW >= dw * 2 && srcH >= dh * 2;
        int out = 0;
        for (int dy = 0; dy < dh; dy++) {
            int sy = (dy * srcH) / dh;
            if (box2 && sy + 1 < srcH) {
                int r0 = sy * srcW;
                int r1 = r0 + srcW;
                for (int dx = 0; dx < dw; dx++) {
                    int sx = (dx * srcW) / dw;
                    if (sx + 1 < srcW) {
                        int sum = (nv21[r0 + sx] & 0xFF) + (nv21[r0 + sx + 1] & 0xFF)
                                + (nv21[r1 + sx] & 0xFF) + (nv21[r1 + sx + 1] & 0xFF);
                        dstY8[out++] = (byte) (sum >> 2);
                    } else {
                        dstY8[out++] = nv21[r0 + sx];
                    }
                }
            } else {
                int r0 = sy * srcW;
                for (int dx = 0; dx < dw; dx++) {
                    int sx = (dx * srcW) / dw;
                    dstY8[out++] = nv21[r0 + sx];
                }
            }
        }
    }

    /** Downsamples a Camera2 YUV_420_888 Y ByteBuffer into dstY8 (160x120). */
    static void downsampleYPlane(ByteBuffer yBuf, int srcW, int srcH, int rowStride, int pixelStride, byte[] dstY8) {
        if (yBuf == null || dstY8 == null || srcW <= 0 || srcH <= 0) return;
        final int dw = AdasTypes.VisionFrame.W;
        final int dh = AdasTypes.VisionFrame.H;
        if (dstY8.length < dw * dh) return;

        final int limit = yBuf.limit();
        final boolean box2 = srcW >= dw * 2 && srcH >= dh * 2;
        int out = 0;
        for (int dy = 0; dy < dh; dy++) {
            int sy = (dy * srcH) / dh;
            int row0 = sy * rowStride;
            int row1 = row0 + rowStride;
            if (box2 && sy + 1 < srcH && row1 + (srcW - 1) * pixelStride < limit) {
                for (int dx = 0; dx < dw; dx++) {
                    int sx = (dx * srcW) / dw;
                    int c0 = sx * pixelStride;
                    if (sx + 1 < srcW) {
                        int c1 = c0 + pixelStride;
                        int sum = (yBuf.get(row0 + c0) & 0xFF) + (yBuf.get(row0 + c1) & 0xFF)
                                + (yBuf.get(row1 + c0) & 0xFF) + (yBuf.get(row1 + c1) & 0xFF);
                        dstY8[out++] = (byte) (sum >> 2);
                    } else {
                        dstY8[out++] = yBuf.get(row0 + c0);
                    }
                }
            } else {
                for (int dx = 0; dx < dw; dx++) {
                    int sx = (dx * srcW) / dw;
                    int idx = row0 + sx * pixelStride;
                    dstY8[out++] = idx < limit ? yBuf.get(idx) : 0;
                }
            }
        }
    }

    /** Downsamples a packed YUY2 buffer (Y0 U Y1 V) into dstY8 (160x120). */
    static void downsampleYUY2(byte[] yuy2, int srcW, int srcH, byte[] dstY8) {
        if (yuy2 == null || dstY8 == null || srcW <= 0 || srcH <= 0) return;
        final int dw = AdasTypes.VisionFrame.W;
        final int dh = AdasTypes.VisionFrame.H;
        final int rowBytes = srcW << 1;
        if (dstY8.length < dw * dh || yuy2.length < rowBytes * srcH) return;

        final boolean box2 = srcW >= dw * 2 && srcH >= dh * 2;
        int out = 0;
        for (int dy = 0; dy < dh; dy++) {
            int sy = (dy * srcH) / dh;
            int r0 = sy * rowBytes;
            int r1 = r0 + rowBytes;
            if (box2 && sy + 1 < srcH) {
                for (int dx = 0; dx < dw; dx++) {
                    int sx = (dx * srcW) / dw;
                    int xOff = sx << 1;
                    if (sx + 1 < srcW) {
                        int sum = (yuy2[r0 + xOff] & 0xFF) + (yuy2[r0 + xOff + 2] & 0xFF)
                                + (yuy2[r1 + xOff] & 0xFF) + (yuy2[r1 + xOff + 2] & 0xFF);
                        dstY8[out++] = (byte) (sum >> 2);
                    } else {
                        dstY8[out++] = yuy2[r0 + xOff];
                    }
                }
            } else {
                for (int dx = 0; dx < dw; dx++) {
                    int sx = (dx * srcW) / dw;
                    dstY8[out++] = yuy2[r0 + (sx << 1)];
                }
            }
        }
    }

    /** Converts packed YUY2 (Y0 U Y1 V) into ARGB_8888 pixels using BT.601 integer math. */
    static void yuy2ToArgb(byte[] yuy2, int srcW, int srcH, int[] argbOut) {
        if (yuy2 == null || argbOut == null || srcW <= 0 || srcH <= 0) return;
        final int totalPairs = (srcW * srcH) >> 1;
        if (yuy2.length < totalPairs * 4 || argbOut.length < srcW * srcH) return;

        int in = 0;
        int out = 0;
        for (int i = 0; i < totalPairs; i++) {
            int y0 = (yuy2[in] & 0xFF) - 16;
            int u = (yuy2[in + 1] & 0xFF) - 128;
            int y1 = (yuy2[in + 2] & 0xFF) - 16;
            int v = (yuy2[in + 3] & 0xFF) - 128;
            in += 4;

            if (y0 < 0) y0 = 0;
            if (y1 < 0) y1 = 0;

            int rAdd = 409 * v + 128;
            int gSub = 100 * u + 208 * v - 128;
            int bAdd = 516 * u + 128;

            int c0 = 298 * y0;
            int r0 = (c0 + rAdd) >> 8;
            int g0 = (c0 - gSub) >> 8;
            int b0 = (c0 + bAdd) >> 8;
            argbOut[out++] = 0xFF000000 | (clamp255(r0) << 16) | (clamp255(g0) << 8) | clamp255(b0);

            int c1 = 298 * y1;
            int r1 = (c1 + rAdd) >> 8;
            int g1 = (c1 - gSub) >> 8;
            int b1 = (c1 + bAdd) >> 8;
            argbOut[out++] = 0xFF000000 | (clamp255(r1) << 16) | (clamp255(g1) << 8) | clamp255(b1);
        }
    }

    /** Downsamples an ARGB Bitmap to 160x120 Y8 using the pool's reusable scratch buffer. */
    void downsampleBitmapToY8(Bitmap bmp, byte[] dstY8) {
        if (bmp == null || dstY8 == null) return;
        int w = bmp.getWidth();
        int h = bmp.getHeight();
        if (w <= 0 || h <= 0) return;
        int[] scratch = acquireArgbScratch(w * h);
        downsampleBitmapToY8(bmp, dstY8, scratch);
    }

    /** Downsamples an ARGB Bitmap to 160x120 Y8 using the supplied scratch buffer (allocates if too small). */
    static void downsampleBitmapToY8(Bitmap bmp, byte[] dstY8, int[] scratch) {
        if (bmp == null || dstY8 == null) return;
        final int w = bmp.getWidth();
        final int h = bmp.getHeight();
        final int dw = AdasTypes.VisionFrame.W;
        final int dh = AdasTypes.VisionFrame.H;
        if (w <= 0 || h <= 0 || dstY8.length < dw * dh) return;
        if (scratch == null || scratch.length < w * h) {
            scratch = new int[w * h];
        }
        bmp.getPixels(scratch, 0, w, 0, 0, w, h);

        int out = 0;
        for (int dy = 0; dy < dh; dy++) {
            int sy = (dy * h) / dh;
            int row = sy * w;
            for (int dx = 0; dx < dw; dx++) {
                int sx = (dx * w) / dw;
                int px = scratch[row + sx];
                int r = (px >> 16) & 0xFF;
                int g = (px >> 8) & 0xFF;
                int b = px & 0xFF;
                dstY8[out++] = (byte) ((77 * r + 150 * g + 29 * b) >> 8);
            }
        }
    }

    // ── RGB 320x320 packed buffer builders for optional Tier 2 neural detector ──

    static byte[] ensureRgb320(AdasTypes.VisionFrame vf) {
        int need = AdasTypes.VisionFrame.NN_W * AdasTypes.VisionFrame.NN_H * 3;
        if (vf.rgb320 == null || vf.rgb320.length < need) {
            vf.rgb320 = new byte[need];
        }
        return vf.rgb320;
    }

    /** Fills packed 320x320x3 RGB bytes from a grayscale Y8 buffer (fallback when color source isn't used). */
    static void fillRgb320(byte[] y8, int srcW, int srcH, byte[] dstRgb320) {
        final int nw = AdasTypes.VisionFrame.NN_W;
        final int nh = AdasTypes.VisionFrame.NN_H;
        if (y8 == null || dstRgb320 == null || srcW <= 0 || srcH <= 0) return;
        if (y8.length < srcW * srcH || dstRgb320.length < nw * nh * 3) return;
        int out = 0;
        for (int dy = 0; dy < nh; dy++) {
            int row = ((dy * srcH) / nh) * srcW;
            for (int dx = 0; dx < nw; dx++) {
                byte y = y8[row + (dx * srcW) / nw];
                dstRgb320[out++] = y;
                dstRgb320[out++] = y;
                dstRgb320[out++] = y;
            }
        }
    }

    /** Fills packed 320x320x3 RGB bytes from an ARGB_8888 pixel array. */
    static void fillRgb320FromArgb(int[] argb, int srcW, int srcH, byte[] dstRgb320) {
        final int nw = AdasTypes.VisionFrame.NN_W;
        final int nh = AdasTypes.VisionFrame.NN_H;
        if (argb == null || dstRgb320 == null || srcW <= 0 || srcH <= 0) return;
        if (argb.length < srcW * srcH || dstRgb320.length < nw * nh * 3) return;
        int out = 0;
        for (int dy = 0; dy < nh; dy++) {
            int row = ((dy * srcH) / nh) * srcW;
            for (int dx = 0; dx < nw; dx++) {
                int px = argb[row + (dx * srcW) / nw];
                dstRgb320[out++] = (byte) ((px >> 16) & 0xFF);
                dstRgb320[out++] = (byte) ((px >> 8) & 0xFF);
                dstRgb320[out++] = (byte) (px & 0xFF);
            }
        }
    }

    /** Fills packed 320x320x3 RGB bytes from NV21 (Y + interleaved VU). */
    static void fillRgb320FromNV21(byte[] nv21, int srcW, int srcH, byte[] dstRgb320) {
        final int nw = AdasTypes.VisionFrame.NN_W;
        final int nh = AdasTypes.VisionFrame.NN_H;
        final int ySize = srcW * srcH;
        if (nv21 == null || dstRgb320 == null || srcW <= 0 || srcH <= 0) return;
        if (nv21.length < ySize + (ySize >> 1) || dstRgb320.length < nw * nh * 3) return;

        int out = 0;
        for (int dy = 0; dy < nh; dy++) {
            int sy = (dy * srcH) / nh;
            int yRow = sy * srcW;
            int uvRow = ySize + (sy >> 1) * srcW;
            for (int dx = 0; dx < nw; dx++) {
                int sx = (dx * srcW) / nw;
                int y = (nv21[yRow + sx] & 0xFF) - 16;
                if (y < 0) y = 0;
                int uvOff = uvRow + (sx & ~1);
                int v = (nv21[uvOff] & 0xFF) - 128;
                int u = (nv21[uvOff + 1] & 0xFF) - 128;
                int c = 298 * y;
                dstRgb320[out++] = (byte) clamp255((c + 409 * v + 128) >> 8);
                dstRgb320[out++] = (byte) clamp255((c - 100 * u - 208 * v + 128) >> 8);
                dstRgb320[out++] = (byte) clamp255((c + 516 * u + 128) >> 8);
            }
        }
    }

    /** Fills packed 320x320x3 RGB bytes from YUY2 (Y0 U Y1 V). */
    static void fillRgb320FromYUY2(byte[] yuy2, int srcW, int srcH, byte[] dstRgb320) {
        final int nw = AdasTypes.VisionFrame.NN_W;
        final int nh = AdasTypes.VisionFrame.NN_H;
        if (yuy2 == null || dstRgb320 == null || srcW <= 0 || srcH <= 0) return;
        final int rowBytes = srcW << 1;
        if (yuy2.length < rowBytes * srcH || dstRgb320.length < nw * nh * 3) return;

        int out = 0;
        for (int dy = 0; dy < nh; dy++) {
            int sy = (dy * srcH) / nh;
            int rOff = sy * rowBytes;
            for (int dx = 0; dx < nw; dx++) {
                int sx = (dx * srcW) / nw;
                int pair = rOff + ((sx & ~1) << 1);
                int y = (yuy2[rOff + (sx << 1)] & 0xFF) - 16;
                if (y < 0) y = 0;
                int u = (yuy2[pair + 1] & 0xFF) - 128;
                int v = (yuy2[pair + 3] & 0xFF) - 128;
                int c = 298 * y;
                dstRgb320[out++] = (byte) clamp255((c + 409 * v + 128) >> 8);
                dstRgb320[out++] = (byte) clamp255((c - 100 * u - 208 * v + 128) >> 8);
                dstRgb320[out++] = (byte) clamp255((c + 516 * u + 128) >> 8);
            }
        }
    }

    /** Fills packed 320x320x3 RGB bytes from Camera2 YUV_420_888 planes. */
    static void fillRgb320FromYuv420(
            ByteBuffer yBuf, int yRowStride, int yPixStride,
            ByteBuffer uBuf, ByteBuffer vBuf, int uvRowStride, int uvPixStride,
            int srcW, int srcH, byte[] dstRgb320) {
        final int nw = AdasTypes.VisionFrame.NN_W;
        final int nh = AdasTypes.VisionFrame.NN_H;
        if (yBuf == null || uBuf == null || vBuf == null || dstRgb320 == null) return;
        if (srcW <= 0 || srcH <= 0 || dstRgb320.length < nw * nh * 3) return;

        final int yLim = yBuf.limit();
        final int uLim = uBuf.limit();
        final int vLim = vBuf.limit();
        int out = 0;
        for (int dy = 0; dy < nh; dy++) {
            int sy = (dy * srcH) / nh;
            int yRow = sy * yRowStride;
            int uvRow = (sy >> 1) * uvRowStride;
            for (int dx = 0; dx < nw; dx++) {
                int sx = (dx * srcW) / nw;
                int yIdx = yRow + sx * yPixStride;
                int uvIdx = uvRow + (sx >> 1) * uvPixStride;
                int y = (yIdx < yLim ? (yBuf.get(yIdx) & 0xFF) : 16) - 16;
                if (y < 0) y = 0;
                int u = (uvIdx < uLim ? (uBuf.get(uvIdx) & 0xFF) : 128) - 128;
                int v = (uvIdx < vLim ? (vBuf.get(uvIdx) & 0xFF) : 128) - 128;
                int c = 298 * y;
                dstRgb320[out++] = (byte) clamp255((c + 409 * v + 128) >> 8);
                dstRgb320[out++] = (byte) clamp255((c - 100 * u - 208 * v + 128) >> 8);
                dstRgb320[out++] = (byte) clamp255((c + 516 * u + 128) >> 8);
            }
        }
    }

    private static int clamp255(int v) {
        return v < 0 ? 0 : (v > 255 ? 255 : v);
    }
}
