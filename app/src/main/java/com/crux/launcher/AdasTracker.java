package com.crux.launcher;

import java.util.Arrays;

/**
 * Temporal IoU + center-distance + velocity-predicted multi-object tracker,
 * pinhole metric estimator, corridor classifier, and speed-gated FCW / LDW / Pedestrian evaluator.
 *
 * Uses score hysteresis (lower keep threshold than spawn threshold), class majority voting,
 * confirmed track coasting up to 8 missed frames / 1.5s line-of-sight hold, and lane persistence
 * so detected vehicles never vanish abruptly in 3D or AR modes.
 */
final class AdasTracker {

    private static final int MAX_TRACKS = 16;
    private static final int NUM_CLASSES = 6;
    private static final float MATCH_IOU_MIN = 0.16f;
    private static final float MATCH_SCORE_MIN = 0.05f;
    private static final float DEDUP_IOU_MAX = 0.55f;

    private static final int MIN_CONFIRM_CLASSIC = 3;
    private static final int MIN_CONFIRM_NEURAL = 2;
    private static final float FAST_CONFIRM_SCORE = 0.65f;

    private static final float MIN_SCORE_NEURAL_SPAWN = 0.35f;
    private static final float MIN_SCORE_NEURAL_KEEP = 0.20f;
    private static final float MIN_SCORE_CLASSIC = 0.52f;

    private static final float MAX_LATERAL_M = 14.0f;
    private static final float MAX_RANGE_M = 80.0f;
    private static final float POS_EMA_ALPHA = 0.45f;
    private static final float DIST_EMA_ALPHA = 0.35f;
    private static final float VEL_EMA_ALPHA = 0.30f;

    private static final int MAX_MISSED_UNCONFIRMED = 2;
    private static final int MAX_MISSED_CONFIRMED = 8;
    private static final int EMIT_MAX_MISSED = 6;
    private static final long MAX_TRACK_STALE_MS = 1800L;
    private static final long EMIT_MAX_STALE_MS = 1500L;

    private static final int MAX_LANE_HOLD_FRAMES = 5;
    private static final float LDW_MIN_SPEED_KMH = 45.0f;
    private static final float LDW_MIN_CONF = 0.45f;
    private static final float LDW_EDGE_RATIO = 0.18f;
    private static final int LDW_HYSTERESIS_FRAMES = 3;

    private static final float FCW_CRIT_MIN_KMH = 15.0f;
    private static final float FCW_WARN_MIN_KMH = 25.0f;
    private static final float PED_MIN_KMH = 8.0f;

    private static final class Track {
        boolean active;
        int id;
        int cls;
        final int[] classVotes = new int[NUM_CLASSES];
        float score;
        float x1, y1, x2, y2;
        float vx, vy;
        float xMeters;
        float zMeters;
        float relSpeedMps;
        float ttcSec;
        int hits;
        int missed;
        long lastTsMs;
    }

    private final Track[] tracks = new Track[MAX_TRACKS];
    private final float[] predBox = new float[4];
    private final AdasTypes.LaneState heldLane = new AdasTypes.LaneState();
    private int laneMissFrames;

    private int nextId = 1;
    private long prevUpdateMs;
    private int ldwLeftStreak;
    private int ldwRightStreak;

    AdasTracker() {
        for (int i = 0; i < MAX_TRACKS; i++) {
            tracks[i] = new Track();
        }
    }

    /**
     * Updates tracks from raw detector output and returns an immutable FrameState snapshot
     * safe to publish to UI views.
     */
    AdasTypes.FrameState update(AdasTypes.FrameState raw,
                                AdasTypes.Calibration cal,
                                float speedKmh,
                                int speedLimitKmh,
                                boolean tier2Active,
                                boolean thermalPaused,
                                String statusNote,
                                float fps,
                                float procMs) {
        if (cal == null) cal = new AdasTypes.Calibration(0.44f, 0.86f, 0.50f, 120);

        long nowMs = (raw != null && raw.timestampMs > 0L) ? raw.timestampMs : System.currentTimeMillis();
        float dtSec = (prevUpdateMs > 0L && nowMs > prevUpdateMs)
                ? clamp((nowMs - prevUpdateMs) * 0.001f, 0.015f, 0.50f)
                : 0.083f;
        prevUpdateMs = nowMs;

        AdasTypes.DetectedObject[] rawObjs = (raw != null && raw.objects != null)
                ? raw.objects : new AdasTypes.DetectedObject[0];
        int rawCount = rawObjs.length;
        boolean[] rawMatched = new boolean[rawCount];
        boolean[] trackMatched = new boolean[MAX_TRACKS];

        float minKeepScore = tier2Active ? MIN_SCORE_NEURAL_KEEP : MIN_SCORE_CLASSIC;
        float minSpawnScore = tier2Active ? MIN_SCORE_NEURAL_SPAWN : MIN_SCORE_CLASSIC;

        // Filter bottom hood/dashboard artifacts and sub-keep-threshold noise up front
        for (int r = 0; r < rawCount; r++) {
            AdasTypes.DetectedObject ro = rawObjs[r];
            if (ro == null || ro.score < minKeepScore || isEgoArtifact(ro)) {
                rawMatched[r] = true;
            }
        }

        // 1. Greedy IoU + predicted-center association between active tracks and detections
        while (true) {
            int bestT = -1;
            int bestR = -1;
            float bestScore = MATCH_SCORE_MIN;

            for (int t = 0; t < MAX_TRACKS; t++) {
                if (!tracks[t].active || trackMatched[t]) continue;
                predictBox(tracks[t], nowMs, predBox);
                for (int r = 0; r < rawCount; r++) {
                    if (rawMatched[r]) continue;
                    AdasTypes.DetectedObject ro = rawObjs[r];
                    if (!classCompatible(tracks[t].cls, ro.cls)) continue;
                    float m = matchScore(predBox[0], predBox[1], predBox[2], predBox[3], ro);
                    if (m > bestScore) {
                        bestScore = m;
                        bestT = t;
                        bestR = r;
                    }
                }
            }
            if (bestT < 0) break;

            trackMatched[bestT] = true;
            rawMatched[bestR] = true;
            updateMatchedTrack(tracks[bestT], rawObjs[bestR], cal, nowMs, dtSec);
        }

        // 2. Coast confirmed unmatched tracks smoothly within line of sight; drop stale ones
        for (int t = 0; t < MAX_TRACKS; t++) {
            Track tr = tracks[t];
            if (!tr.active || trackMatched[t]) continue;
            tr.missed++;
            boolean confirmed = isConfirmedHistory(tr, tier2Active);
            int maxMiss = confirmed ? MAX_MISSED_CONFIRMED : MAX_MISSED_UNCONFIRMED;
            if (tr.missed > maxMiss || (confirmed && nowMs - tr.lastTsMs > MAX_TRACK_STALE_MS)) {
                tr.active = false;
            } else {
                tr.relSpeedMps *= 0.80f;
                if (Math.abs(tr.relSpeedMps) > 0.8f) {
                    float dz = clamp(tr.relSpeedMps * dtSec, -1.5f, 1.5f);
                    tr.zMeters = clamp(tr.zMeters + dz, 1.5f, 140.0f);
                }
                tr.ttcSec = (tr.relSpeedMps < -0.25f)
                        ? clamp(tr.zMeters / (-tr.relSpeedMps), 0.1f, 99.9f)
                        : Float.NaN;
            }
        }

        // 3. Create new tracks for strong unmatched detections
        for (int r = 0; r < rawCount; r++) {
            if (rawMatched[r]) continue;
            AdasTypes.DetectedObject ro = rawObjs[r];
            if (ro == null || ro.score < minSpawnScore) continue;
            float zEst = estimateZ(ro, cal);
            float xEst = estimateX(ro, cal, zEst);
            if (Math.abs(xEst) > MAX_LATERAL_M || zEst <= 0.8f || zEst > MAX_RANGE_M) continue;

            boolean dup = false;
            for (int t = 0; t < MAX_TRACKS; t++) {
                if (!tracks[t].active) continue;
                if (!classCompatible(tracks[t].cls, ro.cls)) continue;
                if (iou(tracks[t].x1, tracks[t].y1, tracks[t].x2, tracks[t].y2,
                        ro.x1, ro.y1, ro.x2, ro.y2) > DEDUP_IOU_MAX) {
                    dup = true;
                    break;
                }
            }
            if (dup) continue;
            int slot = findFreeTrackSlot();
            if (slot < 0) break;
            initTrack(tracks[slot], ro, cal, nowMs);
        }

        // 4. Build immutable FrameState snapshot
        AdasTypes.FrameState out = new AdasTypes.FrameState();
        out.timestampMs = nowMs;
        out.speedKmh = speedKmh;
        out.speedLimitKmh = speedLimitKmh;
        out.tier2Active = tier2Active;
        out.thermalPaused = thermalPaused;
        out.statusNote = statusNote;
        out.fps = fps;
        out.procMs = procMs;
        out.lvdaDeparted = raw != null && raw.lvdaDeparted;
        out.autoHorizonSuggestionY = raw != null ? raw.autoHorizonSuggestionY : Float.NaN;

        boolean rawLaneOk = false;
        if (raw != null && raw.lane != null && raw.lane.valid) {
            float ltx = raw.lane.leftTopX, lbx = raw.lane.leftBotX;
            float rtx = raw.lane.rightTopX, rbx = raw.lane.rightBotX;
            boolean geomOk = (rtx - ltx >= 0.05f) && (rbx - lbx >= 0.16f)
                    && (lbx < ltx + 0.02f) && (rbx > rtx - 0.02f);
            if (geomOk) {
                rawLaneOk = true;
                copyLane(raw.lane, heldLane);
                laneMissFrames = 0;
                copyLane(raw.lane, out.lane);
            }
        }
        if (!rawLaneOk && heldLane.valid) {
            if (++laneMissFrames <= MAX_LANE_HOLD_FRAMES) {
                heldLane.confidence *= 0.88f;
                copyLane(heldLane, out.lane);
            } else {
                heldLane.valid = false;
            }
        }

        int emitCount = 0;
        for (int t = 0; t < MAX_TRACKS; t++) {
            if (isConfirmedTrack(tracks[t], tier2Active, nowMs)) {
                emitCount++;
            }
        }

        AdasTypes.DetectedObject[] outObjs = new AdasTypes.DetectedObject[emitCount];
        int oi = 0;
        AdasTypes.DetectedObject closestVehicleLead = null;

        for (int t = 0; t < MAX_TRACKS; t++) {
            Track tr = tracks[t];
            if (!isConfirmedTrack(tr, tier2Active, nowMs)) continue;

            AdasTypes.DetectedObject o = new AdasTypes.DetectedObject();
            o.id = tr.id;
            o.cls = tr.cls;
            o.score = tr.score;
            o.x1 = tr.x1;
            o.y1 = tr.y1;
            o.x2 = tr.x2;
            o.y2 = tr.y2;
            o.xMeters = tr.xMeters;
            o.zMeters = tr.zMeters;
            o.relSpeedMps = tr.relSpeedMps;
            o.ttcSec = tr.ttcSec;
            o.inCorridor = computeInCorridor(o, out.lane, cal);

            outObjs[oi++] = o;

            if (!isVulnerableRoadUser(o.cls) && o.inCorridor && o.zMeters > 0f) {
                if (closestVehicleLead == null || o.zMeters < closestVehicleLead.zMeters) {
                    closestVehicleLead = o;
                }
            }
        }
        out.objects = outObjs;

        // 5. Speed-gated FCW evaluation
        if (closestVehicleLead != null) {
            out.leadDistM = closestVehicleLead.zMeters;
            out.leadTtcS = closestVehicleLead.ttcSec;

            boolean closing = closestVehicleLead.relSpeedMps < -0.5f;
            boolean hasTtc = !Float.isNaN(closestVehicleLead.ttcSec);

            if (speedKmh >= FCW_CRIT_MIN_KMH &&
                    ((hasTtc && closestVehicleLead.ttcSec < 1.5f) ||
                     (closestVehicleLead.zMeters < 8.0f && closing))) {
                out.fcwLevel = AdasTypes.FCW_CRITICAL;
            } else if (speedKmh >= FCW_WARN_MIN_KMH &&
                    hasTtc && closestVehicleLead.ttcSec < 2.4f) {
                out.fcwLevel = AdasTypes.FCW_WARN;
            } else {
                out.fcwLevel = AdasTypes.FCW_NONE;
            }
        } else {
            out.fcwLevel = AdasTypes.FCW_NONE;
            out.leadDistM = Float.NaN;
            out.leadTtcS = Float.NaN;
        }

        // 6. Speed-gated LDW evaluation (>= 45 km/h, >= 3 frames within 18% of lane edge)
        if (speedKmh >= LDW_MIN_SPEED_KMH && out.lane.valid && out.lane.confidence >= LDW_MIN_CONF) {
            float laneW = out.lane.rightBotX - out.lane.leftBotX;
            if (laneW > 0.12f) {
                float margin = LDW_EDGE_RATIO * laneW;
                if (cal.centerX - out.lane.leftBotX < margin) {
                    ldwLeftStreak++;
                    ldwRightStreak = 0;
                } else if (out.lane.rightBotX - cal.centerX < margin) {
                    ldwRightStreak++;
                    ldwLeftStreak = 0;
                } else {
                    ldwLeftStreak = 0;
                    ldwRightStreak = 0;
                }
            } else {
                ldwLeftStreak = 0;
                ldwRightStreak = 0;
            }

            if (ldwLeftStreak >= LDW_HYSTERESIS_FRAMES) {
                out.ldwSide = AdasTypes.LDW_LEFT;
            } else if (ldwRightStreak >= LDW_HYSTERESIS_FRAMES) {
                out.ldwSide = AdasTypes.LDW_RIGHT;
            } else {
                out.ldwSide = AdasTypes.LDW_NONE;
            }
        } else {
            ldwLeftStreak = 0;
            ldwRightStreak = 0;
            out.ldwSide = AdasTypes.LDW_NONE;
        }

        return out;
    }

    private static boolean isConfirmedHistory(Track tr, boolean tier2Active) {
        if (tier2Active) {
            return tr.hits >= MIN_CONFIRM_NEURAL || (tr.hits >= 1 && tr.score >= FAST_CONFIRM_SCORE);
        }
        return tr.hits >= MIN_CONFIRM_CLASSIC;
    }

    private static boolean isConfirmedTrack(Track tr, boolean tier2Active, long nowMs) {
        if (!tr.active || tr.missed > EMIT_MAX_MISSED) return false;
        if (tr.missed > 0 && (nowMs - tr.lastTsMs) > EMIT_MAX_STALE_MS) return false;
        if (Math.abs(tr.xMeters) > MAX_LATERAL_M || tr.zMeters <= 0.8f || tr.zMeters > MAX_RANGE_M) return false;
        return isConfirmedHistory(tr, tier2Active);
    }

    /** Returns true if any pedestrian or cyclist is inside the active safety corridor at >= 8 km/h. */
    static boolean hasPedestrianCorridorAlert(AdasTypes.FrameState state) {
        if (state == null || state.speedKmh < PED_MIN_KMH || state.objects == null) return false;
        for (int i = 0; i < state.objects.length; i++) {
            AdasTypes.DetectedObject o = state.objects[i];
            if (o != null && isVulnerableRoadUser(o.cls) && o.inCorridor
                    && Math.abs(o.xMeters) < 1.6f && o.zMeters > 0f && o.zMeters < 22.0f) {
                return true;
            }
        }
        return false;
    }

    void reset() {
        for (int i = 0; i < MAX_TRACKS; i++) {
            tracks[i].active = false;
        }
        heldLane.valid = false;
        laneMissFrames = 0;
        prevUpdateMs = 0L;
        ldwLeftStreak = 0;
        ldwRightStreak = 0;
    }

    private void initTrack(Track tr, AdasTypes.DetectedObject raw, AdasTypes.Calibration cal, long nowMs) {
        tr.active = true;
        tr.id = nextId++;
        tr.cls = clampClass(raw.cls);
        Arrays.fill(tr.classVotes, 0);
        tr.classVotes[tr.cls] = 3;
        tr.score = raw.score;
        tr.x1 = raw.x1;
        tr.y1 = raw.y1;
        tr.x2 = raw.x2;
        tr.y2 = raw.y2;
        tr.vx = 0f;
        tr.vy = 0f;
        tr.zMeters = estimateZ(raw, cal);
        tr.xMeters = estimateX(raw, cal, tr.zMeters);
        tr.relSpeedMps = 0f;
        tr.ttcSec = Float.NaN;
        tr.hits = 1;
        tr.missed = 0;
        tr.lastTsMs = nowMs;
    }

    private void updateMatchedTrack(Track tr, AdasTypes.DetectedObject raw, AdasTypes.Calibration cal,
                                    long nowMs, float dtSec) {
        float dtm = (nowMs - tr.lastTsMs) * 0.001f;
        if (dtm >= 0.01f && dtm <= 0.60f) {
            float ocx = (tr.x1 + tr.x2) * 0.5f;
            float ocy = (tr.y1 + tr.y2) * 0.5f;
            float ncx = (raw.x1 + raw.x2) * 0.5f;
            float ncy = (raw.y1 + raw.y2) * 0.5f;
            tr.vx += 0.5f * ((ncx - ocx) / dtm - tr.vx);
            tr.vy += 0.5f * ((ncy - ocy) / dtm - tr.vy);
            tr.vx = clamp(tr.vx, -2.0f, 2.0f);
            tr.vy = clamp(tr.vy, -1.0f, 1.0f);
        }

        int rc = clampClass(raw.cls);
        tr.classVotes[rc]++;
        int bestCls = tr.cls;
        for (int c = 0; c < NUM_CLASSES; c++) {
            if (tr.classVotes[c] > tr.classVotes[bestCls]) bestCls = c;
        }
        tr.cls = bestCls;

        tr.score = 0.6f * tr.score + 0.4f * raw.score;
        tr.x1 += POS_EMA_ALPHA * (raw.x1 - tr.x1);
        tr.y1 += POS_EMA_ALPHA * (raw.y1 - tr.y1);
        tr.x2 += POS_EMA_ALPHA * (raw.x2 - tr.x2);
        tr.y2 += POS_EMA_ALPHA * (raw.y2 - tr.y2);

        float measZ = estimateZ(raw, cal);
        float measX = estimateX(raw, cal, measZ);
        float prevZ = tr.zMeters;

        tr.zMeters += DIST_EMA_ALPHA * (measZ - tr.zMeters);
        tr.xMeters += DIST_EMA_ALPHA * (measX - tr.xMeters);

        float instRelVel = (tr.zMeters - prevZ) / Math.max(0.02f, dtSec);
        instRelVel = clamp(instRelVel, -45.0f, 30.0f);
        if (tr.hits == 1) {
            tr.relSpeedMps = instRelVel * 0.5f;
        } else {
            tr.relSpeedMps += VEL_EMA_ALPHA * (instRelVel - tr.relSpeedMps);
        }

        tr.ttcSec = (tr.relSpeedMps < -0.25f) ? clamp(tr.zMeters / (-tr.relSpeedMps), 0.1f, 99.9f) : Float.NaN;
        tr.hits++;
        tr.missed = 0;
        tr.lastTsMs = nowMs;
    }

    private int findFreeTrackSlot() {
        int worstSlot = -1;
        int maxMissed = -1;
        for (int i = 0; i < MAX_TRACKS; i++) {
            if (!tracks[i].active) return i;
            if (tracks[i].missed > maxMissed) {
                maxMissed = tracks[i].missed;
                worstSlot = i;
            }
        }
        return worstSlot;
    }

    private static void predictBox(Track tr, long nowMs, float[] out) {
        float dt = clamp((nowMs - tr.lastTsMs) * 0.001f, 0f, 0.5f);
        if (dt <= 0f || tr.hits < 2) {
            out[0] = tr.x1; out[1] = tr.y1; out[2] = tr.x2; out[3] = tr.y2;
            return;
        }
        float dx = tr.vx * dt;
        float dy = tr.vy * dt;
        out[0] = tr.x1 + dx;
        out[1] = tr.y1 + dy;
        out[2] = tr.x2 + dx;
        out[3] = tr.y2 + dy;
    }

    private static float matchScore(float ax1, float ay1, float ax2, float ay2, AdasTypes.DetectedObject d) {
        float ov = iou(ax1, ay1, ax2, ay2, d.x1, d.y1, d.x2, d.y2);
        if (ov >= MATCH_IOU_MIN) return 0.20f + ov;
        float aw = Math.max(1e-3f, ax2 - ax1);
        float ah = Math.max(1e-3f, ay2 - ay1);
        float dw = Math.max(1e-3f, d.x2 - d.x1);
        float dh = Math.max(1e-3f, d.y2 - d.y1);
        float acx = (ax1 + ax2) * 0.5f;
        float acy = (ay1 + ay2) * 0.5f;
        float dcx = (d.x1 + d.x2) * 0.5f;
        float dcy = (d.y1 + d.y2) * 0.5f;
        float maxW = Math.max(aw, dw);
        float maxH = Math.max(ah, dh);
        float dist = (float) Math.hypot(acx - dcx, acy - dcy);
        float ratio = dw / aw;
        if (dist < 0.90f * maxW && ratio >= 0.55f && ratio <= 1.80f && Math.abs(acy - dcy) < 0.70f * maxH) {
            return 0.20f * (1f - dist / (0.90f * maxW));
        }
        return 0f;
    }

    private static boolean isEgoArtifact(AdasTypes.DetectedObject o) {
        return o.y2 >= 0.95f && o.y1 >= 0.78f;
    }

    private static void copyLane(AdasTypes.LaneState src, AdasTypes.LaneState dst) {
        dst.valid = src.valid;
        dst.confidence = src.confidence;
        dst.leftTopX = src.leftTopX;
        dst.leftBotX = src.leftBotX;
        dst.rightTopX = src.rightTopX;
        dst.rightBotX = src.rightBotX;
        dst.curvature = src.curvature;
    }

    private static int clampClass(int cls) {
        return (cls >= 0 && cls < NUM_CLASSES) ? cls : AdasTypes.CLS_CAR;
    }

    private static float estimateZ(AdasTypes.DetectedObject raw, AdasTypes.Calibration cal) {
        if (raw.zMeters > 0.5f && !Float.isNaN(raw.zMeters)) {
            return clamp(raw.zMeters, 1.5f, 140.0f);
        }
        float focalPx = cal.focalPx(AdasTypes.VisionFrame.W);
        if (raw.cls == AdasTypes.CLS_PERSON) {
            float hPx = Math.max(4.0f, (raw.y2 - raw.y1) * AdasTypes.VisionFrame.H);
            return clamp((1.68f * focalPx) / hPx, 1.5f, 100.0f);
        }
        float realW;
        switch (raw.cls) {
            case AdasTypes.CLS_TRUCK:      realW = 2.35f; break;
            case AdasTypes.CLS_BUS:        realW = 2.45f; break;
            case AdasTypes.CLS_MOTORCYCLE: realW = 0.80f; break;
            case AdasTypes.CLS_BICYCLE:    realW = 0.65f; break;
            default:                       realW = 1.75f; break;
        }
        float wPx = Math.max(3.0f, (raw.x2 - raw.x1) * AdasTypes.VisionFrame.W);
        return clamp((realW * focalPx) / wPx, 1.5f, 140.0f);
    }

    private static float estimateX(AdasTypes.DetectedObject raw, AdasTypes.Calibration cal, float zMeters) {
        if (!Float.isNaN(raw.xMeters) && raw.zMeters > 0.5f) {
            return raw.xMeters;
        }
        float focalPx = Math.max(20.0f, cal.focalPx(AdasTypes.VisionFrame.W));
        float cx = (raw.x1 + raw.x2) * 0.5f;
        return ((cx - cal.centerX) * AdasTypes.VisionFrame.W * zMeters) / focalPx;
    }

    private static boolean computeInCorridor(AdasTypes.DetectedObject o, AdasTypes.LaneState lane, AdasTypes.Calibration cal) {
        if (isVulnerableRoadUser(o.cls)) {
            return Math.abs(o.xMeters) < 1.6f && o.zMeters > 0f && o.zMeters < 22.0f;
        }
        if (Math.abs(o.xMeters) < 1.25f) return true;
        if (lane != null && lane.valid && lane.confidence >= 0.45f) {
            float hSpan = Math.max(0.05f, cal.hoodY - cal.horizonY);
            float t = clamp((o.y2 - cal.horizonY) / hSpan, 0f, 1f);
            float lEdge = lane.leftTopX + t * (lane.leftBotX - lane.leftTopX);
            float rEdge = lane.rightTopX + t * (lane.rightBotX - lane.rightTopX);
            float cx = (o.x1 + o.x2) * 0.5f;
            return cx >= lEdge && cx <= rEdge;
        }
        return false;
    }

    private static boolean isVulnerableRoadUser(int cls) {
        return cls == AdasTypes.CLS_PERSON || cls == AdasTypes.CLS_BICYCLE;
    }

    private static boolean classCompatible(int a, int b) {
        if (a == b) return true;
        return !isVulnerableRoadUser(a) && !isVulnerableRoadUser(b);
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

    private static float clamp(float v, float lo, float hi) {
        return v < lo ? lo : (v > hi ? hi : v);
    }
}
