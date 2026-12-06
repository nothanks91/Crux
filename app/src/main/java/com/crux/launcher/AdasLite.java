package com.crux.launcher;

import java.util.Arrays;

/**
 * Tier 1 pure-Java classical CV detector (API 16+, zero per-frame heap allocations).
 * Runs at 160x120 8-bit luminance:
 *  1) Vanishing-point-constrained 3x3 Sobel + 36x40 Hough lane tracker + auto-horizon check.
 *  2) Stationary stoplight Lead-Vehicle Departure Alert (LVDA) via 32x24 normalized patch MAD + centroid shift.
 *  3) Under-chassis dark shadow bar + vertical edge symmetry + bumper/taillight gradient ratio vehicle detector.
 */
final class AdasLite implements AdasTypes.Detector {

    private static final int W = AdasTypes.VisionFrame.W; // 160
    private static final int H = AdasTypes.VisionFrame.H; // 120

    // Hough configuration: 18 left angles (20..75 deg) + 18 right angles (105..160 deg) = 36
    private static final int ANG_SIDE = 18;
    private static final int ANG_BINS = 36;
    private static final int OFF_BINS = 40;
    private static final int OFF_RANGE_HALF = 40; // [-40..+38] px around nominal vpX, 2 px/bin
    private static final int SOBEL_EDGE_THRESH = 88;
    private static final float LANE_EMA_ALPHA = 0.25f;
    private static final float HORIZON_EMA_ALPHA = 0.01f;

    // LVDA 32x24 patch constants
    private static final int LVDA_W = 32;
    private static final int LVDA_H = 24;
    private static final int LVDA_N = LVDA_W * LVDA_H;
    private static final long LVDA_STATIONARY_ARM_MS = 2000L;
    private static final long LVDA_HOLD_MS = 400L;

    // Vehicle candidate pool limits
    private static final int MAX_CANDS = 16;
    private static final int MAX_OUT_OBJS = 4;

    // Precomputed trig tables (Q8 fixed point) for Hough bins
    private final int[] sinQ = new int[ANG_BINS];
    private final int[] cosQ = new int[ANG_BINS];
    private final int[] cotQ = new int[ANG_BINS];
    private final float[] cotF = new float[ANG_BINS];

    // Pre-allocated Sobel buffers & Hough accumulator (zero per-frame alloc)
    private final short[] gxBuf = new short[W * H];
    private final short[] gyBuf = new short[W * H];
    private final int[] hough = new int[ANG_BINS * OFF_BINS];

    // Pre-allocated candidate scratch buffers for vehicle NMS
    private final float[] candX1 = new float[MAX_CANDS];
    private final float[] candY1 = new float[MAX_CANDS];
    private final float[] candX2 = new float[MAX_CANDS];
    private final float[] candY2 = new float[MAX_CANDS];
    private final float[] candScore = new float[MAX_CANDS];
    private final boolean[] candSuppressed = new boolean[MAX_CANDS];

    // Pre-allocated output object array buckets (sizes 0..4)
    private final AdasTypes.DetectedObject[][] objPools = new AdasTypes.DetectedObject[MAX_OUT_OBJS + 1][];

    // Lane EMA state
    private boolean hasLaneEma;
    private float emaLeftTopX, emaLeftBotX, emaRightTopX, emaRightBotX;
    private float emaLaneConf;
    private float autoHorizonEmaY = Float.NaN;

    // LVDA state
    private long prevTsMs;
    private long stationaryMs;
    private boolean hasLvdaRef;
    private final float[] lvdaRef = new float[LVDA_N];
    private final float[] lvdaCur = new float[LVDA_N];
    private float lvdaRefCentroidY;
    private float lvdaRefGlobalLum;
    private long lvdaChangeMs;
    private boolean lvdaFired;

    AdasLite() {
        // Left angles: 20..75 deg (step ~3.235 deg)
        for (int i = 0; i < ANG_SIDE; i++) {
            double deg = 20.0 + (55.0 * i) / (ANG_SIDE - 1);
            initAngleBin(i, deg);
        }
        // Right angles: 105..160 deg (step ~3.235 deg)
        for (int i = 0; i < ANG_SIDE; i++) {
            double deg = 105.0 + (55.0 * i) / (ANG_SIDE - 1);
            initAngleBin(ANG_SIDE + i, deg);
        }
        for (int k = 0; k <= MAX_OUT_OBJS; k++) {
            objPools[k] = new AdasTypes.DetectedObject[k];
            for (int j = 0; j < k; j++) {
                objPools[k][j] = new AdasTypes.DetectedObject();
            }
        }
    }

    private void initAngleBin(int idx, double deg) {
        double rad = Math.toRadians(deg);
        double s = Math.sin(rad);
        double c = Math.cos(rad);
        double cot = c / s;
        sinQ[idx] = (int) Math.round(s * 256.0);
        cosQ[idx] = (int) Math.round(c * 256.0);
        cotQ[idx] = (int) Math.round(cot * 256.0);
        cotF[idx] = (float) cot;
    }

    @Override
    public boolean isAvailable() {
        return true;
    }

    @Override
    public boolean isNeural() {
        return false;
    }

    @Override
    public void detect(AdasTypes.VisionFrame frame, AdasTypes.Calibration cal, float speedKmh, AdasTypes.FrameState out) {
        if (frame == null || frame.y8 == null || frame.y8.length < W * H || out == null) return;
        if (cal == null) cal = new AdasTypes.Calibration(0.44f, 0.86f, 0.50f, 120);

        final byte[] y8 = frame.y8;
        final float normHoriz = clamp(cal.horizonY, 0.20f, 0.70f);
        final float normHood = clamp(cal.hoodY, normHoriz + 0.14f, 0.98f);
        final float normCx = clamp(cal.centerX, 0.25f, 0.75f);

        final int horizPx = clampInt(Math.round(normHoriz * H), 12, H - 24);
        final int hoodPx = clampInt(Math.round(normHood * H), horizPx + 14, H - 2);
        final int vpX0 = Math.round(normCx * W);

        final int roiTop = Math.max(1, horizPx + 4);
        final int roiBot = Math.min(H - 2, hoodPx - 2);

        // 1. Single-pass integer 3x3 Sobel across active ROI (used by both Lane Hough & Vehicle Symmetry)
        computeSobelAndHough(y8, roiTop, roiBot, horizPx, vpX0);

        // 2. Lane extraction & EMA + auto-horizon suggestion
        extractLanes(horizPx, hoodPx, vpX0, normHoriz, normHood, speedKmh, out);

        // 3. Stoplight LVDA detection
        long dtMs = 0L;
        if (prevTsMs > 0L && frame.timestampMs > prevTsMs) {
            dtMs = Math.min(500L, frame.timestampMs - prevTsMs);
        }
        prevTsMs = frame.timestampMs;
        updateLvda(y8, horizPx, hoodPx, vpX0, speedKmh, dtMs, out);

        // 4. Vehicle ahead detection (shadow bar + vertical symmetry + bumper/taillight gradient ratio)
        detectVehicles(y8, cal, horizPx, hoodPx, out);
    }

    private void computeSobelAndHough(byte[] y8, int roiTop, int roiBot, int horizPx, int vpX0) {
        Arrays.fill(hough, 0);

        for (int y = roiTop; y <= roiBot; y++) {
            final int rowOff = y * W;
            final int rowUp = rowOff - W;
            final int rowDn = rowOff + W;
            final int dy = y - horizPx;
            // Slightly higher weight near the bottom of the road where lane markings are clearer
            final int rowWeight = dy > 20 ? 3 : 2;

            for (int x = 1; x < W - 1; x++) {
                final int p00 = y8[rowUp + x - 1] & 0xFF;
                final int p01 = y8[rowUp + x] & 0xFF;
                final int p02 = y8[rowUp + x + 1] & 0xFF;
                final int p10 = y8[rowOff + x - 1] & 0xFF;
                final int p12 = y8[rowOff + x + 1] & 0xFF;
                final int p20 = y8[rowDn + x - 1] & 0xFF;
                final int p21 = y8[rowDn + x] & 0xFF;
                final int p22 = y8[rowDn + x + 1] & 0xFF;

                final int gx = -p00 + p02 - (p10 << 1) + (p12 << 1) - p20 + p22;
                final int gy = -p00 - (p01 << 1) - p02 + p20 + (p21 << 1) + p22;

                final int idx = rowOff + x;
                gxBuf[idx] = (short) gx;
                gyBuf[idx] = (short) gy;

                if (dy <= 2) continue;
                final int agx = gx < 0 ? -gx : gx;
                final int agy = gy < 0 ? -gy : gy;
                final int mag = agx + agy;
                if (mag <= SOBEL_EDGE_THRESH) continue;

                // Determine side via gradient sign product:
                // Left lane lines (20..75 deg): gx and gy share sign (gx*gy >= 0)
                // Right lane lines (105..160 deg): gx and gy have opposite signs (gx*gy <= 0)
                final int aStart = ((gx ^ gy) >= 0) ? 0 : ANG_SIDE;
                final int aEnd = aStart + ANG_SIDE;
                final int vote = Math.min(12, (mag >> 5)) * rowWeight;

                for (int a = aStart; a < aEnd; a++) {
                    // Check gradient perpendicularity to candidate line: |gx*sin + gy*cos| > 2 * |gx*cos - gy*sin|
                    final int proj = Math.abs(gx * sinQ[a] + gy * cosQ[a]);
                    final int perp = Math.abs(gx * cosQ[a] - gy * sinQ[a]);
                    if (proj <= (perp << 1)) continue;

                    final int xHoriz = x + ((dy * cotQ[a]) >> 8);
                    final int off = xHoriz - vpX0;
                    final int bin = (off + OFF_RANGE_HALF) >> 1;
                    if (bin >= 0 && bin < OFF_BINS) {
                        hough[a * OFF_BINS + bin] += vote;
                    }
                }
            }
        }
    }

    private void extractLanes(int horizPx, int hoodPx, int vpX0,
                              float normHoriz, float normHood, float speedKmh,
                              AdasTypes.FrameState out) {
        int bestLA = -1, bestLB = -1, bestLV = 0;
        for (int a = 0; a < ANG_SIDE; a++) {
            int row = a * OFF_BINS;
            for (int b = 0; b < OFF_BINS; b++) {
                int v = hough[row + b];
                if (v > bestLV) {
                    bestLV = v;
                    bestLA = a;
                    bestLB = b;
                }
            }
        }

        int bestRA = -1, bestRB = -1, bestRV = 0;
        for (int a = ANG_SIDE; a < ANG_BINS; a++) {
            int row = a * OFF_BINS;
            for (int b = 0; b < OFF_BINS; b++) {
                int v = hough[row + b];
                if (v > bestRV) {
                    bestRV = v;
                    bestRA = a;
                    bestRB = b;
                }
            }
        }

        // Minimum vote thresholds scaled to ROI height
        final int roiH = Math.max(10, hoodPx - horizPx);
        final int minVotes = Math.max(45, roiH * 2);

        boolean leftOk = bestLA >= 0 && bestLV >= minVotes;
        boolean rightOk = bestRA >= 0 && bestRV >= minVotes;

        float curLT = 0f, curLB = 0f, curRT = 0f, curRB = 0f;
        if (leftOk) {
            float vpL = vpX0 + (bestLB * 2 - OFF_RANGE_HALF + 0.5f);
            float botL = vpL - roiH * cotF[bestLA];
            curLT = clamp(vpL / W, 0.05f, 0.90f);
            curLB = clamp(botL / W, -0.35f, 0.85f);
        }
        if (rightOk) {
            float vpR = vpX0 + (bestRB * 2 - OFF_RANGE_HALF + 0.5f);
            float botR = vpR - roiH * cotF[bestRA];
            curRT = clamp(vpR / W, 0.10f, 0.95f);
            curRB = clamp(botR / W, 0.15f, 1.35f);
        }

        // Geometry sanity check: bottom lane width must be reasonable and lines cannot wildly cross
        if (leftOk && rightOk) {
            if (curRB - curLB < 0.16f || curLT > curRT + 0.06f) {
                if (bestLV >= bestRV) rightOk = false;
                else leftOk = false;
            }
        }

        float frameConf = 0f;
        if (leftOk && rightOk) {
            float normVotes = Math.min(1.0f, (bestLV + bestRV) / (float) (minVotes * 5));
            frameConf = clamp(0.45f + 0.55f * normVotes, 0f, 1f);
        } else if (leftOk || rightOk) {
            float v = leftOk ? bestLV : bestRV;
            frameConf = clamp(0.25f + 0.35f * Math.min(1f, v / (float) (minVotes * 3)), 0f, 0.60f);
        }

        if (leftOk && rightOk) {
            if (!hasLaneEma) {
                emaLeftTopX = curLT;
                emaLeftBotX = curLB;
                emaRightTopX = curRT;
                emaRightBotX = curRB;
                emaLaneConf = frameConf;
                hasLaneEma = true;
            } else {
                emaLeftTopX += LANE_EMA_ALPHA * (curLT - emaLeftTopX);
                emaLeftBotX += LANE_EMA_ALPHA * (curLB - emaLeftBotX);
                emaRightTopX += LANE_EMA_ALPHA * (curRT - emaRightTopX);
                emaRightBotX += LANE_EMA_ALPHA * (curRB - emaRightBotX);
                emaLaneConf += LANE_EMA_ALPHA * (frameConf - emaLaneConf);
            }
        } else if (hasLaneEma) {
            if (leftOk) {
                emaLeftTopX += LANE_EMA_ALPHA * (curLT - emaLeftTopX);
                emaLeftBotX += LANE_EMA_ALPHA * (curLB - emaLeftBotX);
            }
            if (rightOk) {
                emaRightTopX += LANE_EMA_ALPHA * (curRT - emaRightTopX);
                emaRightBotX += LANE_EMA_ALPHA * (curRB - emaRightBotX);
            }
            emaLaneConf = emaLaneConf * 0.85f + frameConf * 0.15f;
            if (emaLaneConf < 0.15f) hasLaneEma = false;
        }

        AdasTypes.LaneState lane = out.lane;
        lane.valid = hasLaneEma && emaLaneConf >= 0.30f;
        lane.confidence = emaLaneConf;
        lane.leftTopX = emaLeftTopX;
        lane.leftBotX = emaLeftBotX;
        lane.rightTopX = emaRightTopX;
        lane.rightBotX = emaRightBotX;
        lane.curvature = lane.valid ? ((emaLeftTopX + emaRightTopX) * 0.5f - (vpX0 / (float) W)) : 0f;

        // Auto-horizon suggestion when driving at highway speeds with high lane confidence
        out.autoHorizonSuggestionY = Float.NaN;
        if (speedKmh >= 50.0f && lane.valid && emaLaneConf >= 0.65f) {
            float denom = (emaLeftBotX - emaLeftTopX) - (emaRightBotX - emaRightTopX);
            if (Math.abs(denom) > 0.08f) {
                float t = (emaRightTopX - emaLeftTopX) / denom;
                float vpY = normHoriz + t * (normHood - normHoriz);
                if (vpY >= 0.20f && vpY <= 0.70f) {
                    if (Float.isNaN(autoHorizonEmaY)) {
                        autoHorizonEmaY = normHoriz;
                    }
                    autoHorizonEmaY += HORIZON_EMA_ALPHA * (vpY - autoHorizonEmaY);
                    if (Math.abs(autoHorizonEmaY - normHoriz) > 0.04f) {
                        out.autoHorizonSuggestionY = clamp(autoHorizonEmaY, 0.22f, 0.65f);
                    }
                }
            }
        }
    }

    private void updateLvda(byte[] y8, int horizPx, int hoodPx, int vpX0,
                            float speedKmh, long dtMs, AdasTypes.FrameState out) {
        out.lvdaDeparted = false;
        if (speedKmh > 2.0f) {
            stationaryMs = 0L;
            hasLvdaRef = false;
            lvdaChangeMs = 0L;
            lvdaFired = false;
            return;
        }

        stationaryMs += dtMs;
        if (stationaryMs < LVDA_STATIONARY_ARM_MS) {
            return;
        }

        // Center 32x24 forward patch between horizon and hood
        int px0 = clampInt(vpX0 - (LVDA_W >> 1), 2, W - LVDA_W - 2);
        int py0 = clampInt(((horizPx + hoodPx) >> 1) - (LVDA_H >> 1), 2, H - LVDA_H - 2);

        // Global luminance over sky strip and hood strip (outside patch) for flash/cloud rejection
        float globalLum = computeGlobalLum(y8, horizPx, hoodPx);
        float curCentroidY = sampleMeanNormalizedPatch(y8, px0, py0, lvdaCur);

        if (!hasLvdaRef) {
            System.arraycopy(lvdaCur, 0, lvdaRef, 0, LVDA_N);
            lvdaRefCentroidY = curCentroidY;
            lvdaRefGlobalLum = globalLum;
            lvdaChangeMs = 0L;
            lvdaFired = false;
            hasLvdaRef = true;
            return;
        }

        if (lvdaFired) {
            return;
        }

        float dGlobal = Math.abs(globalLum - lvdaRefGlobalLum);
        if (dGlobal > 18.0f) {
            // Sudden global illumination change (cloud shadow / headlight flash / AE jump) -> re-anchor
            System.arraycopy(lvdaCur, 0, lvdaRef, 0, LVDA_N);
            lvdaRefCentroidY = curCentroidY;
            lvdaRefGlobalLum = globalLum;
            lvdaChangeMs = 0L;
            return;
        }

        float madSum = 0f;
        for (int i = 0; i < LVDA_N; i++) {
            float d = lvdaCur[i] - lvdaRef[i];
            madSum += d < 0f ? -d : d;
        }
        float madNorm = madSum / LVDA_N;
        float dY = Math.abs(curCentroidY - lvdaRefCentroidY);

        if (madNorm > 13.5f && (dY > 0.70f || madNorm > 21.0f)) {
            lvdaChangeMs += dtMs;
            if (lvdaChangeMs >= LVDA_HOLD_MS) {
                out.lvdaDeparted = true;
                lvdaFired = true;
            }
        } else {
            lvdaChangeMs = Math.max(0L, lvdaChangeMs - (dtMs >> 1));
        }
    }

    private float computeGlobalLum(byte[] y8, int horizPx, int hoodPx) {
        int sum = 0;
        int cnt = 0;
        int skyEnd = Math.max(4, Math.min(horizPx - 2, 18));
        for (int y = 2; y < skyEnd; y += 2) {
            int row = y * W;
            for (int x = 8; x < W - 8; x += 4) {
                sum += (y8[row + x] & 0xFF);
                cnt++;
            }
        }
        int hoodStart = Math.max(hoodPx, H - 14);
        for (int y = hoodStart; y < H - 1; y += 2) {
            int row = y * W;
            for (int x = 8; x < W - 8; x += 4) {
                sum += (y8[row + x] & 0xFF);
                cnt++;
            }
        }
        return cnt > 0 ? (sum / (float) cnt) : 128f;
    }

    private float sampleMeanNormalizedPatch(byte[] y8, int px0, int py0, float[] dst) {
        int sum = 0;
        int idx = 0;
        for (int dy = 0; dy < LVDA_H; dy++) {
            int row = (py0 + dy) * W + px0;
            for (int dx = 0; dx < LVDA_W; dx++) {
                int v = y8[row + dx] & 0xFF;
                dst[idx++] = v;
                sum += v;
            }
        }
        float mean = sum / (float) LVDA_N;
        float wSum = 0f;
        float wySum = 0f;
        idx = 0;
        for (int dy = 0; dy < LVDA_H; dy++) {
            int row = (py0 + dy) * W + px0;
            for (int dx = 0; dx < LVDA_W; dx++) {
                float norm = dst[idx] - mean;
                dst[idx] = norm;
                idx++;
                int edge = Math.abs(gxBuf[row + dx]) + Math.abs(gyBuf[row + dx]);
                if (edge > 40) {
                    wSum += edge;
                    wySum += edge * dy;
                }
            }
        }
        return wSum > 0f ? (wySum / wSum) : (LVDA_H * 0.5f);
    }

    private void detectVehicles(byte[] y8, AdasTypes.Calibration cal, int horizPx, int hoodPx, AdasTypes.FrameState out) {
        int candCount = 0;
        final int scanTop = Math.max(6, horizPx + 6);
        final int scanBot = Math.min(H - 4, hoodPx - 2);
        final float focalPx = cal.focalPx(W);

        for (int y = scanTop; y <= scanBot && candCount < MAX_CANDS; y += 2) {
            final int rowOff = y * W;
            int rowSum = 0;
            for (int x = 10; x < W - 10; x++) {
                rowSum += (y8[rowOff + x] & 0xFF);
            }
            final float rowMean = rowSum / (float) (W - 20);
            final int shadowThresh = clampInt(Math.round(rowMean * 0.55f), 14, 92);

            int x = 10;
            while (x < W - 10 && candCount < MAX_CANDS) {
                if ((y8[rowOff + x] & 0xFF) < shadowThresh) {
                    int runStart = x;
                    int gaps = 0;
                    int runEnd = x;
                    x++;
                    while (x < W - 10) {
                        if ((y8[rowOff + x] & 0xFF) < shadowThresh) {
                            runEnd = x;
                            gaps = 0;
                        } else {
                            gaps++;
                            if (gaps > 2) break;
                        }
                        x++;
                    }
                    int wPx = runEnd - runStart + 1;
                    if (wPx >= 12 && wPx <= 90) {
                        float score = scoreVehicleCandidate(y8, runStart, runEnd, y, wPx);
                        if (score >= 0.44f) {
                            int hPx = clampInt(Math.round(wPx * 0.72f), 10, 82);
                            int y1 = Math.max(2, y - hPx);
                            candX1[candCount] = runStart / (float) W;
                            candY1[candCount] = y1 / (float) H;
                            candX2[candCount] = (runEnd + 1) / (float) W;
                            candY2[candCount] = y / (float) H;
                            candScore[candCount] = score;
                            candSuppressed[candCount] = false;
                            candCount++;
                        }
                    }
                } else {
                    x++;
                }
            }
        }

        if (candCount == 0) {
            out.objects = objPools[0];
            return;
        }

        // Greedy NMS emitting up to MAX_OUT_OBJS (4) objects without allocations
        int emitted = 0;
        AdasTypes.DetectedObject[] tempBucket = objPools[MAX_OUT_OBJS];

        while (emitted < MAX_OUT_OBJS) {
            int bestIdx = -1;
            float bestSc = -1f;
            for (int i = 0; i < candCount; i++) {
                if (!candSuppressed[i] && candScore[i] > bestSc) {
                    bestSc = candScore[i];
                    bestIdx = i;
                }
            }
            if (bestIdx < 0) break;

            candSuppressed[bestIdx] = true;
            float bx1 = candX1[bestIdx];
            float by1 = candY1[bestIdx];
            float bx2 = candX2[bestIdx];
            float by2 = candY2[bestIdx];

            // Suppress overlapping candidates (IoU > 0.30)
            for (int i = 0; i < candCount; i++) {
                if (!candSuppressed[i] && iou(bx1, by1, bx2, by2, candX1[i], candY1[i], candX2[i], candY2[i]) > 0.30f) {
                    candSuppressed[i] = true;
                }
            }

            float boxWidthPx = Math.max(4.0f, (bx2 - bx1) * W);
            float zMeters = clamp((1.75f * focalPx) / boxWidthPx, 2.0f, 120.0f);
            float boxCxNorm = (bx1 + bx2) * 0.5f;
            float xMeters = ((boxCxNorm - cal.centerX) * W * zMeters) / Math.max(20.0f, focalPx);

            AdasTypes.DetectedObject obj = tempBucket[emitted];
            obj.id = 0; // assigned by AdasTracker
            obj.cls = AdasTypes.CLS_CAR;
            obj.score = bestSc;
            obj.x1 = bx1;
            obj.y1 = by1;
            obj.x2 = bx2;
            obj.y2 = by2;
            obj.xMeters = xMeters;
            obj.zMeters = zMeters;
            obj.relSpeedMps = 0f;
            obj.ttcSec = Float.NaN;
            obj.inCorridor = false;
            emitted++;
        }

        if (emitted == MAX_OUT_OBJS) {
            out.objects = tempBucket;
        } else {
            AdasTypes.DetectedObject[] exact = objPools[emitted];
            for (int i = 0; i < emitted; i++) {
                copyObject(tempBucket[i], exact[i]);
            }
            out.objects = exact;
        }
    }

    private float scoreVehicleCandidate(byte[] y8, int x1, int x2, int shadowY, int wPx) {
        int hPx = clampInt(Math.round(wPx * 0.72f), 10, 82);
        int y1 = Math.max(2, shadowY - hPx);
        int midY = y1 + ((shadowY - y1) >> 1);

        int halfW = wPx >> 1;
        if (halfW < 4) return 0f;

        long symDiff = 0L;
        long symSum = 0L;
        long horizBumperGrad = 0L;
        long vertBodyGrad = 0L;
        int samples = 0;

        // Sample interior box on 2px grid in Y for fast CPU budget
        for (int yy = y1 + 1; yy < shadowY; yy += 2) {
            int row = yy * W;
            boolean lowerHalf = yy >= midY;
            for (int dx = 1; dx < halfW; dx++) {
                int lx = x1 + dx;
                int rx = x2 - dx;
                if (lx < 1 || rx >= W - 1) continue;

                int lgx = Math.abs(gxBuf[row + lx]);
                int rgx = Math.abs(gxBuf[row + rx]);
                symDiff += Math.abs(lgx - rgx);
                symSum += (lgx + rgx);

                int lgy = Math.abs(gyBuf[row + lx]);
                int rgy = Math.abs(gyBuf[row + rx]);
                if (lowerHalf) {
                    horizBumperGrad += (lgy + rgy);
                }
                vertBodyGrad += (lgx + rgx);
                samples++;
            }
        }

        if (samples < 12 || symSum < samples * 16L) {
            return 0f;
        }

        // 1) Vertical edge symmetry [0..1]
        float symScore = 1.0f - (symDiff / (float) (symSum + 1L));
        if (symScore < 0.35f) return 0f;

        // 2) Horizontal bumper/taillight gradient ratio in lower half vs overall body
        float bumperRatio = horizBumperGrad / (float) (vertBodyGrad + 1L);
        float bumperScore = clamp(bumperRatio / 0.85f, 0f, 1f);

        // 3) Shadow contrast below chassis vs body luminance above shadow
        int bodyLum = 0;
        int bodyCnt = 0;
        int bodyRow = Math.max(2, shadowY - (hPx >> 2)) * W;
        for (int x = x1 + 2; x <= x2 - 2; x += 2) {
            bodyLum += (y8[bodyRow + x] & 0xFF);
            bodyCnt++;
        }
        int shadowLum = 0;
        int shCnt = 0;
        int shRow = shadowY * W;
        for (int x = x1 + 2; x <= x2 - 2; x += 2) {
            shadowLum += (y8[shRow + x] & 0xFF);
            shCnt++;
        }
        float contrastScore = 0f;
        if (bodyCnt > 0 && shCnt > 0) {
            float diff = (bodyLum / (float) bodyCnt) - (shadowLum / (float) shCnt);
            contrastScore = clamp(diff / 42.0f, 0f, 1f);
        }

        return clamp(0.45f * symScore + 0.35f * bumperScore + 0.20f * contrastScore, 0f, 1f);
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
        float areaA = Math.max(0f, ax2 - ax1) * Math.max(0f, ay2 - ay1);
        float areaB = Math.max(0f, bx2 - bx1) * Math.max(0f, by2 - by1);
        return inter / Math.max(1e-6f, areaA + areaB - inter);
    }

    private static void copyObject(AdasTypes.DetectedObject src, AdasTypes.DetectedObject dst) {
        dst.id = src.id;
        dst.cls = src.cls;
        dst.score = src.score;
        dst.x1 = src.x1;
        dst.y1 = src.y1;
        dst.x2 = src.x2;
        dst.y2 = src.y2;
        dst.xMeters = src.xMeters;
        dst.zMeters = src.zMeters;
        dst.relSpeedMps = src.relSpeedMps;
        dst.ttcSec = src.ttcSec;
        dst.inCorridor = src.inCorridor;
    }

    private static float clamp(float v, float lo, float hi) {
        return v < lo ? lo : (v > hi ? hi : v);
    }

    private static int clampInt(int v, int lo, int hi) {
        return v < lo ? lo : (v > hi ? hi : v);
    }

    @Override
    public void release() {
        hasLaneEma = false;
        hasLvdaRef = false;
        stationaryMs = 0L;
        lvdaChangeMs = 0L;
        lvdaFired = false;
        autoHorizonEmaY = Float.NaN;
    }
}
