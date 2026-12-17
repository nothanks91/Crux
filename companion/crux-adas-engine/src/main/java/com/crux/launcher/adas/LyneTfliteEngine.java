package com.crux.launcher.adas;

import android.os.ParcelFileDescriptor;
import android.os.SystemClock;

import org.tensorflow.lite.DataType;
import org.tensorflow.lite.Interpreter;
import org.tensorflow.lite.Tensor;

import java.io.FileInputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;
import java.nio.channels.FileChannel;
import java.util.Arrays;

/**
 * Pure-Java TensorFlow Lite engine inside Crux ADAS Companion running Lyne-ADAS
 * (MIT-licensed YOLOv8n INT8 detector + TwinLiteNet drivable-area segmentation).
 *
 * Preallocates all tensor scratch buffers once on init so per-frame detect() is zero-GC
 * and compatible with Java 8 / 2 GB head units.
 */
final class LyneTfliteEngine {
    private static final int CLS_CAR = 0;
    private static final int CLS_TRUCK = 1;
    private static final int CLS_BUS = 2;
    private static final int CLS_MOTORCYCLE = 3;
    private static final int CLS_BICYCLE = 4;
    private static final int CLS_PERSON = 5;

    private static final int[] LYNE_CLASS_MAP = {
            CLS_PERSON,      // 0: person
            CLS_MOTORCYCLE,  // 1: rider
            CLS_BICYCLE,     // 2: bicycle
            CLS_MOTORCYCLE,  // 3: motorcycle
            CLS_CAR,         // 4: autorickshaw
            CLS_CAR,         // 5: car
            CLS_TRUCK,       // 6: truck
            CLS_BUS,         // 7: bus
            CLS_PERSON       // 8: animal
    };

    private static final int MAX_OUT_OBJECTS = 16;
    private static final float DET_SCORE_THR = 0.22f;
    private static final float NMS_IOU_THR = 0.45f;

    private Interpreter detInterp;
    private int detInW, detInH;
    private DataType detInType, detOutType;
    private float detInScale, detOutScale;
    private int detInZp, detOutZp;
    private ByteBuffer detInBuf, detOutBuf;
    private boolean detChannelsFirst;
    private int detChannels, detBoxes, detClasses, detElemCount;
    private float[] detScratch;
    private byte[] detByteLut;
    private byte[] detByteTmp;
    private float[] detFloatLut;
    private float[] detFloatTmp;

    // Candidate scratch buffers reused every frame (up to 64 pre-NMS candidates)
    private static final int MAX_CAND = 64;
    private final int[] cCls = new int[MAX_CAND];
    private final float[] cScore = new float[MAX_CAND];
    private final float[] cX1 = new float[MAX_CAND];
    private final float[] cY1 = new float[MAX_CAND];
    private final float[] cX2 = new float[MAX_CAND];
    private final float[] cY2 = new float[MAX_CAND];
    private final int[] cOrder = new int[MAX_CAND];
    private final boolean[] cDrop = new boolean[MAX_CAND];

    private Interpreter laneInterp;
    private int laneInW, laneInH;
    private DataType laneInType, laneOutType;
    private float laneInScale, laneOutScale;
    private int laneInZp, laneOutZp;
    private ByteBuffer laneInBuf, laneOutBuf;
    private boolean laneNhwc;
    private int laneOutH, laneOutW, laneElemCount;
    private float[] laneScratch;
    private byte[] laneByteLut;
    private byte[] laneByteTmp;
    private float[] laneFloatLut;
    private float[] laneFloatTmp;

    private static final int MASK_W = 80;
    private static final int MASK_H = 45;
    private static final float LANE_TEMPORAL_SMOOTH = 0.5f;
    private final byte[] laneMask = new byte[MASK_W * MASK_H];
    private final byte[] prevLaneMask = new byte[MASK_W * MASK_H];
    private boolean hasPrevLaneMask;

    private int frameCounter;
    private int laneMissStreak;
    private boolean smoothLaneValid;
    private float smoothLaneConf;
    private float smoothLeftTop = Float.NaN, smoothLeftBot = Float.NaN;
    private float smoothRightTop = Float.NaN, smoothRightBot = Float.NaN;
    private float smoothCurvature;

    private final float[] packed = new float[10 + MAX_OUT_OBJECTS * 9];

    /**
     * Checks TFLite FlatBuffer magic bytes ("TFL3" at offset 4) without advancing the FD offset.
     */
    static boolean isTflitePfd(ParcelFileDescriptor pfd) {
        if (pfd == null) return false;
        FileInputStream fis = new FileInputStream(pfd.getFileDescriptor());
        try {
            FileChannel ch = fis.getChannel();
            ByteBuffer hdr = ByteBuffer.allocate(8);
            int n = ch.read(hdr, 0L);
            if (n < 8) return false;
            byte[] b = hdr.array();
            return b[4] == 'T' && b[5] == 'F' && b[6] == 'L' && b[7] == '3';
        } catch (Throwable ignored) {
            return false;
        }
        // Intentionally do not close fis — caller owns and closes ParcelFileDescriptor.
    }

    synchronized int init(ParcelFileDescriptor detPfd, ParcelFileDescriptor lanePfd) {
        release();
        if (detPfd == null) return -1;
        try {
            ByteBuffer detModel = readFdFully(detPfd);
            if (detModel == null) return -2;

            Interpreter.Options opts = new Interpreter.Options();
            int threads = Math.min(4, Math.max(2, Runtime.getRuntime().availableProcessors() / 2));
            opts.setNumThreads(threads);
            detInterp = new Interpreter(detModel, opts);

            Tensor inT = detInterp.getInputTensor(0);
            int[] inShape = inT.shape();
            if (inShape.length < 4) {
                release();
                return -3;
            }
            detInH = inShape[1];
            detInW = inShape[2];
            detInType = inT.dataType();
            Tensor.QuantizationParams inQp = inT.quantizationParams();
            detInScale = inQp.getScale() > 0f ? inQp.getScale() : (1f / 255f);
            detInZp = inQp.getZeroPoint();
            int detPxCount = inShape[0] * detInH * detInW * 3;
            detInBuf = ByteBuffer.allocateDirect(detPxCount * typeBytes(detInType))
                    .order(ByteOrder.nativeOrder());
            if (detInType == DataType.FLOAT32) {
                detFloatLut = buildFloatLut();
                detFloatTmp = new float[detPxCount];
            } else {
                detByteLut = buildByteLut(detInType, detInScale, detInZp);
                detByteTmp = new byte[detPxCount];
            }

            Tensor outT = detInterp.getOutputTensor(0);
            int[] outShape = outT.shape();
            if (outShape.length < 3) {
                release();
                return -4;
            }
            detChannelsFirst = outShape[1] <= outShape[2];
            detChannels = detChannelsFirst ? outShape[1] : outShape[2];
            detBoxes = detChannelsFirst ? outShape[2] : outShape[1];
            detClasses = Math.max(1, detChannels - 4);
            detOutType = outT.dataType();
            Tensor.QuantizationParams outQp = outT.quantizationParams();
            detOutScale = outQp.getScale() > 0f ? outQp.getScale() : (1f / 255f);
            detOutZp = outQp.getZeroPoint();
            detElemCount = 1;
            for (int d : outShape) detElemCount *= d;
            detOutBuf = ByteBuffer.allocateDirect(detElemCount * typeBytes(detOutType))
                    .order(ByteOrder.nativeOrder());
            detScratch = new float[detElemCount];

            if (lanePfd != null && isTflitePfd(lanePfd)) {
                initLaneLocked(lanePfd);
            }
            return 0;
        } catch (Throwable e) {
            release();
            return -5;
        }
    }

    private void initLaneLocked(ParcelFileDescriptor lanePfd) {
        try {
            ByteBuffer laneModel = readFdFully(lanePfd);
            if (laneModel == null) return;
            Interpreter.Options opts = new Interpreter.Options();
            opts.setNumThreads(2);
            Interpreter interp = new Interpreter(laneModel, opts);

            Tensor inT = interp.getInputTensor(0);
            int[] inShape = inT.shape();
            Tensor outT = interp.getOutputTensor(0);
            int[] outShape = outT.shape();
            if (inShape.length < 4 || outShape.length < 4) {
                interp.close();
                return;
            }
            laneInterp = interp;
            laneInH = inShape[1];
            laneInW = inShape[2];
            laneInType = inT.dataType();
            Tensor.QuantizationParams inQp = inT.quantizationParams();
            laneInScale = inQp.getScale() > 0f ? inQp.getScale() : (1f / 255f);
            laneInZp = inQp.getZeroPoint();
            int lanePxCount = inShape[0] * laneInH * laneInW * 3;
            laneInBuf = ByteBuffer.allocateDirect(lanePxCount * typeBytes(laneInType))
                    .order(ByteOrder.nativeOrder());
            if (laneInType == DataType.FLOAT32) {
                laneFloatLut = buildFloatLut();
                laneFloatTmp = new float[lanePxCount];
            } else {
                laneByteLut = buildByteLut(laneInType, laneInScale, laneInZp);
                laneByteTmp = new byte[lanePxCount];
            }

            laneNhwc = outShape[3] == 2 || outShape[3] < outShape[1];
            laneOutH = laneNhwc ? outShape[1] : outShape[2];
            laneOutW = laneNhwc ? outShape[2] : outShape[3];
            laneOutType = outT.dataType();
            Tensor.QuantizationParams outQp = outT.quantizationParams();
            laneOutScale = outQp.getScale() > 0f ? outQp.getScale() : (1f / 255f);
            laneOutZp = outQp.getZeroPoint();
            laneElemCount = 1;
            for (int d : outShape) laneElemCount *= d;
            laneOutBuf = ByteBuffer.allocateDirect(laneElemCount * typeBytes(laneOutType))
                    .order(ByteOrder.nativeOrder());
            laneScratch = new float[laneElemCount];
        } catch (Throwable ignored) {
            if (laneInterp != null) {
                try { laneInterp.close(); } catch (Throwable ignored2) { }
                laneInterp = null;
            }
            laneInBuf = null;
            laneOutBuf = null;
            laneScratch = null;
        }
    }

    private static ByteBuffer readFdFully(ParcelFileDescriptor pfd) throws IOException {
        FileInputStream fis = new FileInputStream(pfd.getFileDescriptor());
        FileChannel ch = fis.getChannel();
        long sizeL = ch.size();
        if (sizeL <= 0L || sizeL > 64L * 1024L * 1024L) return null;
        int size = (int) sizeL;
        ByteBuffer buf = ByteBuffer.allocateDirect(size).order(ByteOrder.nativeOrder());
        long pos = 0L;
        while (pos < sizeL) {
            int n = ch.read(buf, pos);
            if (n <= 0) break;
            pos += n;
        }
        buf.flip();
        return buf;
    }

    synchronized String getBackendName() {
        return laneInterp != null ? "lyne-tflite-int8+twinlite" : "lyne-tflite-int8";
    }

    synchronized float[] detect(byte[] rgb, int byteLen, int width, int height,
                                float horizonY, float hoodY, float centerX, int fovDeg, float speedKmh) {
        if (detInterp == null || rgb == null || width <= 0 || height <= 0) return null;
        int need = width * height * 3;
        if (byteLen < need || rgb.length < need) return null;

        long t0 = SystemClock.elapsedRealtime();

        fillInputRgb(rgb, width, height, detInBuf, detInW, detInH, detInType, detByteLut, detByteTmp, detFloatLut, detFloatTmp);
        detOutBuf.rewind();
        detInterp.run(detInBuf, detOutBuf);
        dequantize(detOutBuf, detOutType, detOutScale, detOutZp, detScratch, detElemCount);

        int nCand = 0;
        for (int b = 0; b < detBoxes; b++) {
            int bestCls = -1;
            float bestScore = DET_SCORE_THR;
            for (int c = 0; c < detClasses; c++) {
                float sc = detAt(4 + c, b);
                if (sc > bestScore) {
                    bestScore = sc;
                    bestCls = c;
                }
            }
            if (bestCls < 0) continue;

            float xc = detAt(0, b);
            float yc = detAt(1, b);
            float bw = detAt(2, b);
            float bh = detAt(3, b);
            if (xc > 1.5f || bw > 1.5f) {
                xc /= detInW;
                bw /= detInW;
                yc /= detInH;
                bh /= detInH;
            }
            float x1 = clamp01(xc - bw * 0.5f);
            float y1 = clamp01(yc - bh * 0.5f);
            float x2 = clamp01(xc + bw * 0.5f);
            float y2 = clamp01(yc + bh * 0.5f);
            if (x2 <= x1 || y2 <= y1) continue;
            // Ignore bottom dashboard / hood / windshield reflections
            if (y2 >= 0.95f && y1 >= 0.78f) continue;

            if (nCand < MAX_CAND) {
                cCls[nCand] = mapLyneClass(bestCls);
                cScore[nCand] = bestScore;
                cX1[nCand] = x1;
                cY1[nCand] = y1;
                cX2[nCand] = x2;
                cY2[nCand] = y2;
                cOrder[nCand] = nCand;
                nCand++;
            } else {
                int worstPos = 0;
                for (int k = 1; k < nCand; k++) {
                    if (cScore[k] < cScore[worstPos]) worstPos = k;
                }
                if (bestScore > cScore[worstPos]) {
                    cCls[worstPos] = mapLyneClass(bestCls);
                    cScore[worstPos] = bestScore;
                    cX1[worstPos] = x1;
                    cY1[worstPos] = y1;
                    cX2[worstPos] = x2;
                    cY2[worstPos] = y2;
                }
            }
        }

        // Insertion sort candidate indices descending by confidence score
        for (int i = 1; i < nCand; i++) {
            int key = cOrder[i];
            float ks = cScore[key];
            int j = i - 1;
            while (j >= 0 && cScore[cOrder[j]] < ks) {
                cOrder[j + 1] = cOrder[j];
                j--;
            }
            cOrder[j + 1] = key;
        }
        Arrays.fill(cDrop, 0, nCand, false);

        double halfRad = Math.toRadians(Math.max(60, Math.min(165, fovDeg)) * 0.5);
        float fNorm = (float) (0.5 / Math.tan(halfRad));

        int outCount = 0;
        for (int oi = 0; oi < nCand && outCount < MAX_OUT_OBJECTS; oi++) {
            int i = cOrder[oi];
            if (cDrop[i]) continue;
            int cls = cCls[i];
            int grpI = nmsGroup(cls);
            for (int oj = oi + 1; oj < nCand; oj++) {
                int j = cOrder[oj];
                if (cDrop[j] || nmsGroup(cCls[j]) != grpI) continue;
                if (iou(cX1[i], cY1[i], cX2[i], cY2[i], cX1[j], cY1[j], cX2[j], cY2[j]) > NMS_IOU_THR) {
                    cDrop[j] = true;
                }
            }

            float bw = Math.max(0.015f, cX2[i] - cX1[i]);
            float zMeters;
            if (cls == CLS_PERSON) {
                float bh = Math.max(0.02f, cY2[i] - cY1[i]);
                float fNormV = fNorm * (width / (float) height);
                zMeters = Math.max(1.5f, Math.min(85f, (1.68f * fNormV) / bh));
            } else {
                float realW = cls == CLS_TRUCK || cls == CLS_BUS ? 2.5f
                        : cls == CLS_MOTORCYCLE ? 0.8f
                        : cls == CLS_BICYCLE ? 0.7f : 1.8f;
                zMeters = Math.max(1.5f, Math.min(85f, (realW * fNorm) / bw));
            }
            float objCx = (cX1[i] + cX2[i]) * 0.5f;
            float xMeters = ((objCx - centerX) / fNorm) * zMeters;

            int base = 10 + outCount * 9;
            packed[base] = 0f;          // id (tracker assigns stable track IDs)
            packed[base + 1] = cls;
            packed[base + 2] = cScore[i];
            packed[base + 3] = cX1[i];
            packed[base + 4] = cY1[i];
            packed[base + 5] = cX2[i];
            packed[base + 6] = cY2[i];
            packed[base + 7] = xMeters;
            packed[base + 8] = zMeters;
            outCount++;
        }

        if (laneInterp != null && (frameCounter++ % 3 == 0)) {
            runLaneSegmentation(rgb, width, height, horizonY, hoodY);
        }

        float procMs = Math.max(1f, (float) (SystemClock.elapsedRealtime() - t0));
        packed[0] = 0f;
        packed[1] = procMs;
        packed[2] = smoothLaneValid ? 1f : 0f;
        packed[3] = smoothLaneValid ? smoothLaneConf : 0f;
        packed[4] = smoothLaneValid ? smoothLeftTop : 0f;
        packed[5] = smoothLaneValid ? smoothLeftBot : 0f;
        packed[6] = smoothLaneValid ? smoothRightTop : 0f;
        packed[7] = smoothLaneValid ? smoothRightBot : 0f;
        packed[8] = smoothLaneValid ? smoothCurvature : 0f;
        packed[9] = outCount;
        return packed;
    }

    private void runLaneSegmentation(byte[] rgb, int width, int height, float horizonY, float hoodY) {
        if (laneInterp == null || laneInBuf == null || laneOutBuf == null || laneScratch == null) return;
        fillInputRgb(rgb, width, height, laneInBuf, laneInW, laneInH, laneInType, laneByteLut, laneByteTmp, laneFloatLut, laneFloatTmp);
        laneOutBuf.rewind();
        laneInterp.run(laneInBuf, laneOutBuf);
        dequantize(laneOutBuf, laneOutType, laneOutScale, laneOutZp, laneScratch, laneElemCount);

        int drivable = 0;
        for (int my = 0; my < MASK_H; my++) {
            int oy = Math.min(laneOutH - 1, (my * (laneOutH - 1)) / (MASK_H - 1));
            int rowBase = my * MASK_W;
            for (int mx = 0; mx < MASK_W; mx++) {
                int ox = Math.min(laneOutW - 1, (mx * (laneOutW - 1)) / (MASK_W - 1));
                float bg = laneAt(oy, ox, 0);
                float dr = laneAt(oy, ox, 1);
                byte v = (dr > bg) ? (byte) 1 : (byte) 0;
                if (v == 0 && hasPrevLaneMask && prevLaneMask[rowBase + mx] == 1 && dr > bg - LANE_TEMPORAL_SMOOTH) {
                    v = 1;
                }
                laneMask[rowBase + mx] = v;
                if (v == 1) drivable++;
            }
        }
        System.arraycopy(laneMask, 0, prevLaneMask, 0, laneMask.length);
        hasPrevLaneMask = true;

        float coverage = drivable / (float) laneMask.length;
        if (coverage < 0.02f || coverage > 0.97f) {
            if (++laneMissStreak >= 3) {
                smoothLaneValid = false;
                smoothLaneConf = 0f;
            } else {
                smoothLaneConf *= 0.90f;
            }
            return;
        }

        float spanY = Math.max(0.10f, hoodY - horizonY);
        float yTop = clamp01(horizonY + 0.12f * spanY);
        float yBot = clamp01(hoodY - 0.08f * spanY);
        int topRow = Math.max(0, Math.min(MASK_H - 1, Math.round(yTop * (MASK_H - 1))));
        int botRow = Math.max(0, Math.min(MASK_H - 1, Math.round(yBot * (MASK_H - 1))));

        float[] topSpan = rowSpan(topRow);
        float[] botSpan = rowSpan(botRow);
        if (topSpan == null || botSpan == null) {
            if (++laneMissStreak >= 3) {
                smoothLaneValid = false;
                smoothLaneConf = 0f;
            } else {
                smoothLaneConf *= 0.90f;
            }
            return;
        }
        laneMissStreak = 0;

        float conf = Math.min(0.97f, 0.50f + coverage);
        final float alpha = 0.35f;
        if (Float.isNaN(smoothLeftTop) || Float.isNaN(smoothRightBot)) {
            smoothLeftTop = topSpan[0];
            smoothRightTop = topSpan[1];
            smoothLeftBot = botSpan[0];
            smoothRightBot = botSpan[1];
        } else {
            smoothLeftTop += alpha * (topSpan[0] - smoothLeftTop);
            smoothRightTop += alpha * (topSpan[1] - smoothRightTop);
            smoothLeftBot += alpha * (botSpan[0] - smoothLeftBot);
            smoothRightBot += alpha * (botSpan[1] - smoothRightBot);
        }
        float midTop = (smoothLeftTop + smoothRightTop) * 0.5f;
        float midBot = (smoothLeftBot + smoothRightBot) * 0.5f;
        smoothCurvature = (midTop - midBot) * 2.0f;
        smoothLaneConf = conf;
        smoothLaneValid = true;
    }

    private float[] rowSpan(int centerRow) {
        int r0 = Math.max(0, centerRow - 1);
        int r1 = Math.min(MASK_H - 1, centerRow + 1);
        float sumL = 0f, sumR = 0f;
        int hits = 0;
        for (int r = r0; r <= r1; r++) {
            int base = r * MASK_W;
            int minX = -1, maxX = -1;
            for (int x = 0; x < MASK_W; x++) {
                if (laneMask[base + x] == 1) {
                    if (minX < 0) minX = x;
                    maxX = x;
                }
            }
            if (minX >= 0 && maxX > minX) {
                float lx = minX / (float) (MASK_W - 1);
                float rx = maxX / (float) (MASK_W - 1);
                if (rx - lx >= 0.08f) {
                    sumL += lx;
                    sumR += rx;
                    hits++;
                }
            }
        }
        if (hits == 0) return null;
        return new float[]{sumL / hits, sumR / hits};
    }

    private float detAt(int channel, int box) {
        return detChannelsFirst
                ? detScratch[channel * detBoxes + box]
                : detScratch[box * detChannels + channel];
    }

    private float laneAt(int y, int x, int c) {
        return laneNhwc
                ? laneScratch[(y * laneOutW + x) * 2 + c]
                : laneScratch[(c * laneOutH + y) * laneOutW + x];
    }

    private static float[] buildFloatLut() {
        float[] lut = new float[256];
        for (int i = 0; i < 256; i++) lut[i] = i / 255f;
        return lut;
    }

    private static byte[] buildByteLut(DataType type, float scale, int zp) {
        byte[] lut = new byte[256];
        float s = scale > 0f ? scale : (1f / 255f);
        if (type == DataType.UINT8) {
            for (int i = 0; i < 256; i++) {
                int q = Math.round((i / 255f) / s) + zp;
                lut[i] = (byte) Math.max(0, Math.min(255, q));
            }
        } else {
            for (int i = 0; i < 256; i++) {
                int q = Math.round((i / 255f) / s) + zp;
                lut[i] = (byte) Math.max(-128, Math.min(127, q));
            }
        }
        return lut;
    }

    private static void fillInputRgb(byte[] rgb, int srcW, int srcH,
                                     ByteBuffer dst, int dstW, int dstH,
                                     DataType type,
                                     byte[] byteLut, byte[] byteTmp,
                                     float[] floatLut, float[] floatTmp) {
        dst.rewind();
        if (type == DataType.FLOAT32 && floatLut != null && floatTmp != null) {
            int out = 0;
            for (int dy = 0; dy < dstH; dy++) {
                int sy = (dy * srcH) / dstH;
                int rowOff = sy * srcW;
                for (int dx = 0; dx < dstW; dx++) {
                    int sIdx = (rowOff + (dx * srcW) / dstW) * 3;
                    floatTmp[out++] = floatLut[rgb[sIdx] & 0xFF];
                    floatTmp[out++] = floatLut[rgb[sIdx + 1] & 0xFF];
                    floatTmp[out++] = floatLut[rgb[sIdx + 2] & 0xFF];
                }
            }
            dst.asFloatBuffer().put(floatTmp, 0, out);
        } else if (byteLut != null && byteTmp != null) {
            int out = 0;
            for (int dy = 0; dy < dstH; dy++) {
                int sy = (dy * srcH) / dstH;
                int rowOff = sy * srcW;
                for (int dx = 0; dx < dstW; dx++) {
                    int sIdx = (rowOff + (dx * srcW) / dstW) * 3;
                    byteTmp[out++] = byteLut[rgb[sIdx] & 0xFF];
                    byteTmp[out++] = byteLut[rgb[sIdx + 1] & 0xFF];
                    byteTmp[out++] = byteLut[rgb[sIdx + 2] & 0xFF];
                }
            }
            dst.put(byteTmp, 0, out);
        }
        dst.rewind();
    }

    private static void dequantize(ByteBuffer buf, DataType type, float scale, int zp, float[] out, int count) {
        buf.rewind();
        if (type == DataType.FLOAT32) {
            FloatBuffer fb = buf.asFloatBuffer();
            for (int i = 0; i < count; i++) out[i] = fb.get();
        } else if (type == DataType.UINT8) {
            for (int i = 0; i < count; i++) out[i] = ((buf.get() & 0xFF) - zp) * scale;
        } else {
            for (int i = 0; i < count; i++) out[i] = (buf.get() - zp) * scale;
        }
        buf.rewind();
    }

    private static int mapLyneClass(int idx) {
        if (idx >= 0 && idx < LYNE_CLASS_MAP.length) return LYNE_CLASS_MAP[idx];
        return CLS_CAR;
    }

    private static int nmsGroup(int cls) {
        if (cls == CLS_CAR || cls == CLS_TRUCK || cls == CLS_BUS) return 1;
        if (cls == CLS_MOTORCYCLE || cls == CLS_BICYCLE) return 2;
        return 10 + cls;
    }

    private static float iou(float ax1, float ay1, float ax2, float ay2,
                             float bx1, float by1, float bx2, float by2) {
        float ix1 = Math.max(ax1, bx1);
        float iy1 = Math.max(ay1, by1);
        float ix2 = Math.min(ax2, bx2);
        float iy2 = Math.min(ay2, by2);
        float iw = Math.max(0f, ix2 - ix1);
        float ih = Math.max(0f, iy2 - iy1);
        float inter = iw * ih;
        if (inter <= 0f) return 0f;
        float union = (ax2 - ax1) * (ay2 - ay1) + (bx2 - bx1) * (by2 - by1) - inter;
        return union > 0f ? inter / union : 0f;
    }

    private static int typeBytes(DataType type) {
        return type == DataType.FLOAT32 || type == DataType.INT32 ? 4 : 1;
    }

    private static float clamp01(float v) {
        return v < 0f ? 0f : (v > 1f ? 1f : v);
    }

    synchronized void release() {
        if (detInterp != null) {
            try { detInterp.close(); } catch (Throwable ignored) { }
            detInterp = null;
        }
        if (laneInterp != null) {
            try { laneInterp.close(); } catch (Throwable ignored) { }
            laneInterp = null;
        }
        detInBuf = null;
        detOutBuf = null;
        detScratch = null;
        detByteLut = null;
        detByteTmp = null;
        detFloatLut = null;
        detFloatTmp = null;
        laneInBuf = null;
        laneOutBuf = null;
        laneScratch = null;
        laneByteLut = null;
        laneByteTmp = null;
        laneFloatLut = null;
        laneFloatTmp = null;
        Arrays.fill(prevLaneMask, (byte) 0);
        hasPrevLaneMask = false;
        frameCounter = 0;
        laneMissStreak = 0;
        smoothLaneValid = false;
        smoothLaneConf = 0f;
        smoothLeftTop = Float.NaN;
        smoothLeftBot = Float.NaN;
        smoothRightTop = Float.NaN;
        smoothRightBot = Float.NaN;
        smoothCurvature = 0f;
    }
}
