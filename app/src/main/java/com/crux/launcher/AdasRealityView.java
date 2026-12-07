package com.crux.launcher;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Process;
import android.os.SystemClock;
import android.view.View;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.Locale;

/**
 * Reality Mode 3D renderer (API 16+ safe, zero allocations inside onDraw).
 * Queries AdasTypes.MapBridge every ~500 ms on a background HandlerThread to project:
 * - 2.5D extruded buildings (Painter-sorted back-to-front)
 * - Nearby OSM roads colored by OfflineMap roadClass
 * - Active Nav 3D route ribbon + next street pill
 * Fused with interpolated live FrameState 3D objects, ego vehicle, and radar sweep.
 * Falls back gracefully to 3D Road + hint pill when no offline map / GPS fix is present.
 */
public class AdasRealityView extends View {

    private static final int MAX_SLOTS = 16;
    private static final float CAM_H = 2.2f;
    private static final float Z_NEAR = 2.2f;
    private static final float Z_FAR = 115f;
    private static final float LANE_HALF_W = 1.85f;
    private static final long QUERY_INTERVAL_MS = 500L;

    private static final class Snapshot {
        final boolean hasFix;
        final AdasTypes.RealityWay[] roads;
        final AdasTypes.RealityWay[] buildings;
        final float[] buildingHeights;
        final float[] routeXZ;
        final String street;

        Snapshot(boolean hasFix, AdasTypes.RealityWay[] roads, AdasTypes.RealityWay[] buildings,
                 float[] buildingHeights, float[] routeXZ, String street) {
            this.hasFix = hasFix;
            this.roads = roads;
            this.buildings = buildings;
            this.buildingHeights = buildingHeights;
            this.routeXZ = routeXZ;
            this.street = street;
        }
    }

    private static final class TrackedSlot {
        boolean active;
        int id;
        int cls;
        float xCur, zCur;
        float xStart, zStart;
        float xTarget, zTarget;
        float relSpeedMps;
        boolean inCorridor;
        float alpha;
        long animStartMs;
        long lastSeenMs;
        String distLabel = "";
    }

    private final float dp;
    private boolean mph;
    private boolean running;
    private boolean lastLight;
    private int topInsetPx;

    private AdasTypes.MapBridge mapBridge;
    private volatile Snapshot snapshot = new Snapshot(false, new AdasTypes.RealityWay[0],
            new AdasTypes.RealityWay[0], new float[0], null, null);
    private AdasTypes.FrameState state;

    private HandlerThread queryThread;
    private Handler queryHandler;

    // Smooth road / scroll state
    private float scrollMeters;
    private float curvSmooth;
    private long lastTickMs;
    private float lastSpeedKmh;
    private boolean egoBraking;

    private final TrackedSlot[] slots = new TrackedSlot[MAX_SLOTS];
    private final int[] sortOrder = new int[MAX_SLOTS];
    private int activeCount;

    // Pre-formatted strings
    private String speedStr = "0";
    private String unitStr = "km/h";
    private String limitStr = "";
    private String ttcStr = "Clear";
    private String hintStr = "Offline map & GPS needed for 3D buildings";
    private String lvdaStr = "Lead vehicle moving";
    private String brakeStr = "BRAKE!";
    private String watermarkStr = "ADAS · Assist Only";

    // Pre-allocated drawing objects
    private final Paint pSky = new Paint();
    private final Paint pGround = new Paint();
    private final Paint pHorizon = new Paint();
    private final Paint pFill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pStroke = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pText = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pTextBold = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pRadar = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pVig = new Paint();

    private final Path pathA = new Path();
    private final Path pathB = new Path();
    private final RectF rect = new RectF();
    private final float[] ptBuf = new float[2];
    private final float[] clipBuf = new float[4];

    private float vpX, vpY, focalX, focalY;

    private final Runnable frameLoop = new Runnable() {
        @Override
        public void run() {
            if (!running) return;
            invalidate();
            postDelayed(this, 33);
        }
    };

    private final Runnable queryLoop = new Runnable() {
        @Override
        public void run() {
            if (!running) return;
            pollMapBridge();
            Handler h = queryHandler;
            if (h != null && running) {
                h.postDelayed(this, QUERY_INTERVAL_MS);
            }
        }
    };

    public AdasRealityView(Context context) {
        super(context);
        dp = context.getResources().getDisplayMetrics().density;
        for (int i = 0; i < MAX_SLOTS; i++) slots[i] = new TrackedSlot();

        pFill.setStyle(Paint.Style.FILL);
        pStroke.setStyle(Paint.Style.STROKE);
        pStroke.setStrokeCap(Paint.Cap.ROUND);
        pStroke.setStrokeJoin(Paint.Join.ROUND);
        pText.setTypeface(Typeface.create("sans-serif", Typeface.NORMAL));
        pTextBold.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));

        refreshTranslations();
        ttcStr = I18n.t("Clear");
    }

    public void refreshTranslations() {
        hintStr = I18n.t("Offline map & GPS needed for 3D buildings");
        lvdaStr = I18n.t("Lead vehicle moving");
        brakeStr = I18n.t("BRAKE!");
        watermarkStr = I18n.t("ADAS · Assist Only");
        SharedPreferences prefs = getContext().getSharedPreferences("launcher", Context.MODE_PRIVATE);
        mph = prefs != null && prefs.getBoolean("mph", false);
        unitStr = mph ? "mph" : "km/h";
    }

    public void setTopInsetPx(int px) {
        topInsetPx = px;
    }

    public void setMapBridge(AdasTypes.MapBridge bridge) {
        this.mapBridge = bridge;
        Handler h = queryHandler;
        if (running && h != null) {
            h.removeCallbacks(queryLoop);
            h.post(queryLoop);
        }
    }

    public void start() {
        if (running) return;
        running = true;
        lastTickMs = SystemClock.uptimeMillis();
        startQueryThread();
        removeCallbacks(frameLoop);
        post(frameLoop);
    }

    public void stop() {
        running = false;
        removeCallbacks(frameLoop);
        stopQueryThread();
    }

    private void startQueryThread() {
        if (queryThread != null) return;
        queryThread = new HandlerThread("adas-reality", Process.THREAD_PRIORITY_BACKGROUND);
        queryThread.start();
        queryHandler = new Handler(queryThread.getLooper());
        queryHandler.post(queryLoop);
    }

    private void stopQueryThread() {
        Handler h = queryHandler;
        HandlerThread t = queryThread;
        queryHandler = null;
        queryThread = null;
        if (h != null) h.removeCallbacksAndMessages(null);
        if (t != null) t.quit();
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        if (running) {
            startQueryThread();
            removeCallbacks(frameLoop);
            post(frameLoop);
        }
    }

    @Override
    protected void onDetachedFromWindow() {
        removeCallbacks(frameLoop);
        stopQueryThread();
        super.onDetachedFromWindow();
    }

    private void pollMapBridge() {
        AdasTypes.MapBridge mb = this.mapBridge;
        if (mb == null || !mb.hasMapFix()) {
            snapshot = new Snapshot(false, new AdasTypes.RealityWay[0],
                    new AdasTypes.RealityWay[0], new float[0], null, null);
            return;
        }
        try {
            AdasTypes.RealityWay[] raw = mb.queryWays(115f);
            float[] route = mb.activeRouteXZ();
            String street = mb.nextStreetSummary();

            ArrayList<AdasTypes.RealityWay> roadList = new ArrayList<AdasTypes.RealityWay>();
            ArrayList<AdasTypes.RealityWay> bldList = new ArrayList<AdasTypes.RealityWay>();
            if (raw != null) {
                for (AdasTypes.RealityWay w : raw) {
                    if (w == null || w.xzMeters == null || w.xzMeters.length < 4) continue;
                    if (w.isBuilding) bldList.add(w);
                    else roadList.add(w);
                }
            }

            // Sort roads by roadClass ascending (minor -> motorway)
            Collections.sort(roadList, new Comparator<AdasTypes.RealityWay>() {
                @Override
                public int compare(AdasTypes.RealityWay a, AdasTypes.RealityWay b) {
                    return a.roadClass - b.roadClass;
                }
            });

            // Sort buildings far-to-near by centroid Z for Painter's algorithm
            Collections.sort(bldList, new Comparator<AdasTypes.RealityWay>() {
                @Override
                public int compare(AdasTypes.RealityWay a, AdasTypes.RealityWay b) {
                    return Float.compare(centroidZ(b.xzMeters), centroidZ(a.xzMeters));
                }
            });

            float[] bHeights = new float[bldList.size()];
            for (int i = 0; i < bldList.size(); i++) {
                float[] xz = bldList.get(i).xzMeters;
                int h = Math.abs((int) (xz[0] * 17f + xz[1] * 31f) + xz.length * 7);
                bHeights[i] = 7.5f + (h % 9); // 7.5m..15.5m varied heights
            }

            snapshot = new Snapshot(
                    true,
                    roadList.toArray(new AdasTypes.RealityWay[roadList.size()]),
                    bldList.toArray(new AdasTypes.RealityWay[bldList.size()]),
                    bHeights,
                    route,
                    street
            );
        } catch (Throwable ignored) {
            // Keep last valid snapshot on transient map read issue
        }
    }

    private static float centroidZ(float[] xz) {
        if (xz == null || xz.length < 2) return 0f;
        float sum = 0f;
        int count = 0;
        for (int i = 1; i < xz.length; i += 2) {
            sum += xz[i];
            count++;
        }
        return count > 0 ? sum / count : 0f;
    }

    public void setFrameState(AdasTypes.FrameState fs) {
        this.state = fs;
        long now = SystemClock.uptimeMillis();
        if (fs == null) {
            ttcStr = I18n.t("Clear");
            return;
        }

        egoBraking = fs.speedKmh < lastSpeedKmh - 1.2f || fs.fcwLevel == AdasTypes.FCW_CRITICAL;
        lastSpeedKmh = fs.speedKmh;

        float dispSpd = mph ? (fs.speedKmh * 0.621371f) : fs.speedKmh;
        speedStr = String.valueOf(Math.max(0, Math.round(dispSpd)));
        if (fs.speedLimitKmh > 0) {
            int dispLim = mph ? Math.round(fs.speedLimitKmh * 0.621371f) : fs.speedLimitKmh;
            limitStr = String.valueOf(dispLim);
        } else {
            limitStr = "";
        }

        if (!Float.isNaN(fs.leadDistM) && fs.leadDistM > 0f && fs.leadDistM < 250f) {
            if (!Float.isNaN(fs.leadTtcS) && fs.leadTtcS > 0f && fs.leadTtcS < 30f) {
                ttcStr = String.format(Locale.US, "%.1f m · TTC %.1f s", fs.leadDistM, fs.leadTtcS);
            } else {
                ttcStr = String.format(Locale.US, "%.1f m", fs.leadDistM);
            }
        } else {
            ttcStr = I18n.t("Clear");
        }

        AdasTypes.DetectedObject[] objs = fs.objects;
        if (objs != null) {
            for (int i = 0; i < objs.length; i++) {
                AdasTypes.DetectedObject o = objs[i];
                if (o == null || o.zMeters <= 0.5f || o.zMeters > Z_FAR) continue;
                TrackedSlot slot = findOrAllocateSlot(o, now);
                if (slot != null) {
                    slot.xStart = slot.active ? slot.xCur : o.xMeters;
                    slot.zStart = slot.active ? slot.zCur : o.zMeters;
                    slot.xTarget = o.xMeters;
                    slot.zTarget = o.zMeters;
                    slot.cls = o.cls;
                    slot.relSpeedMps = o.relSpeedMps;
                    slot.inCorridor = o.inCorridor;
                    slot.animStartMs = now;
                    slot.lastSeenMs = now;
                    slot.active = true;
                    slot.distLabel = o.zMeters < 10f
                            ? String.format(Locale.US, "%.1fm", o.zMeters)
                            : Math.round(o.zMeters) + "m";
                }
            }
        }
    }

    private TrackedSlot findOrAllocateSlot(AdasTypes.DetectedObject o, long now) {
        if (o.id > 0) {
            for (int i = 0; i < MAX_SLOTS; i++) {
                if (slots[i].active && slots[i].id == o.id) return slots[i];
            }
        }
        TrackedSlot best = null;
        float bestDist = 4.5f;
        for (int i = 0; i < MAX_SLOTS; i++) {
            TrackedSlot s = slots[i];
            if (!s.active) continue;
            if (o.id > 0 && s.id > 0) continue;
            float d = Math.abs(s.xTarget - o.xMeters) + Math.abs(s.zTarget - o.zMeters) * 0.5f;
            if (d < bestDist) {
                bestDist = d;
                best = s;
            }
        }
        if (best != null) {
            best.id = o.id;
            return best;
        }
        TrackedSlot oldest = slots[0];
        for (int i = 0; i < MAX_SLOTS; i++) {
            if (!slots[i].active) {
                slots[i].id = o.id;
                slots[i].alpha = 0.05f;
                return slots[i];
            }
            if (slots[i].lastSeenMs < oldest.lastSeenMs) oldest = slots[i];
        }
        oldest.id = o.id;
        oldest.alpha = 0.05f;
        oldest.active = false;
        return oldest;
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        rebuildShaders(w, h);
    }

    private void rebuildShaders(int w, int h) {
        if (w <= 0 || h <= 0) return;
        lastLight = Main.LIGHT;
        vpX = w * 0.5f;
        vpY = h * 0.34f;
        focalX = Math.max(w, h) * 0.62f;
        focalY = h * 1.05f;

        if (Main.LIGHT) {
            pSky.setShader(new LinearGradient(0, 0, 0, vpY + 6f * dp,
                    new int[]{0xFF9AC2E8, 0xFFD2E5F6, 0xFFEDF3FA},
                    new float[]{0f, 0.65f, 1f}, Shader.TileMode.CLAMP));
            pGround.setShader(new LinearGradient(0, vpY, 0, h,
                    new int[]{0xFFE3E7EC, 0xFFD0D6DE, 0xFFB8C1CC},
                    new float[]{0f, 0.35f, 1f}, Shader.TileMode.CLAMP));
            pHorizon.setShader(new LinearGradient(0, vpY - 12f * dp, 0, vpY + 18f * dp,
                    new int[]{0x00FFFFFF, 0x88FFFFFF, 0x00E3E7EC},
                    new float[]{0f, 0.5f, 1f}, Shader.TileMode.CLAMP));
        } else {
            pSky.setShader(new LinearGradient(0, 0, 0, vpY + 6f * dp,
                    new int[]{0xFF05070D, 0xFF0D1525, 0xFF152238},
                    new float[]{0f, 0.65f, 1f}, Shader.TileMode.CLAMP));
            pGround.setShader(new LinearGradient(0, vpY, 0, h,
                    new int[]{0xFF111622, 0xFF0B0F17, 0xFF07090E},
                    new float[]{0f, 0.35f, 1f}, Shader.TileMode.CLAMP));
            pHorizon.setShader(new LinearGradient(0, vpY - 10f * dp, 0, vpY + 18f * dp,
                    new int[]{0x00152238, 0x5538BDF8, 0x00111622},
                    new float[]{0f, 0.5f, 1f}, Shader.TileMode.CLAMP));
        }

        pRadar.setShader(new LinearGradient(0, h * 0.85f, 0, vpY + h * 0.08f,
                new int[]{Aurora.a(Main.RED, 0.25f), 0x2238BDF8, 0x0038BDF8},
                new float[]{0f, 0.45f, 1f}, Shader.TileMode.CLAMP));
    }

    @Override
    protected void onDraw(Canvas c) {
        int w = getWidth(), h = getHeight();
        if (w <= 0 || h <= 0) return;

        if (lastLight != Main.LIGHT) {
            rebuildShaders(w, h);
        }

        long now = SystemClock.uptimeMillis();
        float dt = lastTickMs == 0 ? 0.033f : Math.min(0.1f, Math.max(0f, (now - lastTickMs) / 1000f));
        lastTickMs = now;

        AdasTypes.FrameState fs = this.state;
        float speedMps = fs != null ? Math.max(0f, fs.speedKmh / 3.6f) : 0f;
        scrollMeters = (scrollMeters + speedMps * dt) % 12f;

        float targetCurv = (fs != null && fs.lane != null && fs.lane.valid) ? fs.lane.curvature : 0f;
        curvSmooth += (targetCurv - curvSmooth) * Math.min(1f, dt * 6f);

        // 1. Sky & Ground
        c.drawRect(0, 0, w, vpY + 2f, pSky);
        c.drawRect(0, vpY, w, h, pGround);
        c.drawRect(0, vpY - 12f * dp, w, vpY + 18f * dp, pHorizon);

        Snapshot snap = this.snapshot;
        boolean hasMap = snap.hasFix && (snap.roads.length > 0 || snap.buildings.length > 0);

        if (hasMap) {
            // 2A. Projected OSM roads
            drawRealityRoads(c, snap.roads);

            // 2B. Active Nav 3D route ribbon
            if (snap.routeXZ != null && snap.routeXZ.length >= 4) {
                drawRouteRibbon(c, snap.routeXZ);
            }

            // 2C. Subtle ego corridor overlay
            drawEgoCorridorGuides(c, fs, now);

            // 2D. 2.5D Extruded Buildings (far-to-near)
            drawBuildings(c, snap.buildings, snap.buildingHeights);
        } else {
            // Graceful fallback to 3D Road ground plane + lane splines
            drawFallbackRoad(c, fs, now);
        }

        // 3. Forward radar sweep
        drawRadarSweep(c, now);

        // 4. Interpolated live FrameState 3D objects
        updateAndSortSlots(now, dt);
        for (int i = 0; i < activeCount; i++) {
            drawTrackedObject(c, slots[sortOrder[i]], fs);
        }

        // 5. Stylized Ego Vehicle
        drawEgoVehicle(c, w, h);

        // 6. Critical FCW vignette
        if (fs != null && fs.fcwLevel == AdasTypes.FCW_CRITICAL) {
            float pulse = 0.5f + 0.5f * (float) Math.sin(now * 0.015);
            pVig.setStyle(Paint.Style.STROKE);
            pVig.setStrokeWidth(16f * dp);
            pVig.setColor(((int) (130 + 110 * pulse) << 24) | 0xFF2D20);
            c.drawRect(0, 0, w, h, pVig);
        }

        // 7. Street summary pill or Offline/GPS hint pill + HUD readouts
        drawHudReadouts(c, w, h, fs, snap);
    }

    private void projectWorld(float xM, float yM, float zM, float[] out) {
        float z = Math.max(Z_NEAR, zM);
        out[0] = vpX + (xM / z) * focalX;
        out[1] = vpY + ((CAM_H - yM) / z) * focalY;
    }

    private void projectRoad(float xM, float yM, float zM, float[] out) {
        float z = Math.max(Z_NEAR, zM);
        float curve = curvSmooth * z * z * 0.0045f;
        out[0] = vpX + ((xM + curve) / z) * focalX;
        out[1] = vpY + ((CAM_H - yM) / z) * focalY;
    }

    private boolean clipSegmentZ(float x0, float z0, float x1, float z1, float[] out) {
        if ((z0 < Z_NEAR && z1 < Z_NEAR) || (z0 > Z_FAR && z1 > Z_FAR)) return false;
        if (z0 < Z_NEAR) {
            float t = (Z_NEAR - z0) / (z1 - z0);
            x0 = x0 + t * (x1 - x0);
            z0 = Z_NEAR;
        } else if (z1 < Z_NEAR) {
            float t = (Z_NEAR - z1) / (z0 - z1);
            x1 = x1 + t * (x0 - x1);
            z1 = Z_NEAR;
        }
        if (z0 > Z_FAR) {
            float t = (Z_FAR - z0) / (z1 - z0);
            x0 = x0 + t * (x1 - x0);
            z0 = Z_FAR;
        } else if (z1 > Z_FAR) {
            float t = (Z_FAR - z1) / (z0 - z1);
            x1 = x1 + t * (x0 - x1);
            z1 = Z_FAR;
        }
        out[0] = x0; out[1] = z0; out[2] = x1; out[3] = z1;
        return true;
    }

    private void drawRealityRoads(Canvas c, AdasTypes.RealityWay[] roads) {
        boolean light = Main.LIGHT;
        int casingCol = light ? 0xFFB8C0CC : 0xFF1F2736;

        for (int i = 0; i < roads.length; i++) {
            AdasTypes.RealityWay r = roads[i];
            float[] xz = r.xzMeters;
            if (xz == null || xz.length < 4) continue;

            int rc = Math.max(0, Math.min(10, r.roadClass));
            int roadCol = roadColorForClass(rc, light);
            float baseW = (2.5f + rc * 0.55f) * dp;

            for (int j = 0; j + 3 < xz.length; j += 2) {
                if (!clipSegmentZ(xz[j], xz[j + 1], xz[j + 2], xz[j + 3], clipBuf)) continue;
                float midZ = (clipBuf[1] + clipBuf[3]) * 0.5f;
                float sw = Math.max(2f * dp, baseW * (22f / Math.max(4f, midZ)));

                projectWorld(clipBuf[0], 0f, clipBuf[1], ptBuf);
                float sx0 = ptBuf[0], sy0 = ptBuf[1];
                projectWorld(clipBuf[2], 0f, clipBuf[3], ptBuf);
                float sx1 = ptBuf[0], sy1 = ptBuf[1];

                pStroke.setColor(casingCol);
                pStroke.setStrokeWidth(sw + 2.5f * dp);
                c.drawLine(sx0, sy0, sx1, sy1, pStroke);

                pStroke.setColor(roadCol);
                pStroke.setStrokeWidth(sw);
                c.drawLine(sx0, sy0, sx1, sy1, pStroke);
            }
        }
    }

    private static int roadColorForClass(int rc, boolean light) {
        if (light) {
            if (rc >= 10) return 0xFFE892A2;
            if (rc >= 9) return 0xFFF9B29C;
            if (rc >= 8) return 0xFFFCD6A4;
            if (rc >= 7) return 0xFFF7FABF;
            return 0xFFFFFFFF;
        }
        if (rc >= 10) return 0xFFB8773E;
        if (rc >= 9) return 0xFFA2703F;
        if (rc >= 8) return 0xFF8A6D45;
        if (rc >= 7) return 0xFF5D6678;
        if (rc >= 6) return 0xFF4D5564;
        return 0xFF39404D;
    }

    private void drawRouteRibbon(Canvas c, float[] routeXZ) {
        int glowCol = Aurora.a(Main.RED, 0.35f);
        int coreCol = Main.RED;
        for (int j = 0; j + 3 < routeXZ.length; j += 2) {
            if (!clipSegmentZ(routeXZ[j], routeXZ[j + 1], routeXZ[j + 2], routeXZ[j + 3], clipBuf)) continue;
            float midZ = (clipBuf[1] + clipBuf[3]) * 0.5f;
            float sw = Math.max(3f * dp, 5.5f * dp * (20f / Math.max(4f, midZ)));

            projectWorld(clipBuf[0], 0.04f, clipBuf[1], ptBuf);
            float sx0 = ptBuf[0], sy0 = ptBuf[1];
            projectWorld(clipBuf[2], 0.04f, clipBuf[3], ptBuf);
            float sx1 = ptBuf[0], sy1 = ptBuf[1];

            pStroke.setColor(glowCol);
            pStroke.setStrokeWidth(sw * 2.1f);
            c.drawLine(sx0, sy0, sx1, sy1, pStroke);

            pStroke.setColor(coreCol);
            pStroke.setStrokeWidth(sw);
            c.drawLine(sx0, sy0, sx1, sy1, pStroke);
        }
    }

    private void drawBuildings(Canvas c, AdasTypes.RealityWay[] buildings, float[] heights) {
        boolean light = Main.LIGHT;
        int wallCol = light ? 0xD8CBD3DE : 0xD8242C3D;
        int wallEdge = light ? 0x8094A3B8 : 0x60475569;
        int roofCol = light ? 0xE8E2E8F0 : 0xE8323B4E;

        for (int i = 0; i < buildings.length; i++) {
            AdasTypes.RealityWay b = buildings[i];
            float[] xz = b.xzMeters;
            if (xz == null || xz.length < 6) continue;
            float bh = i < heights.length ? heights[i] : 10f;

            boolean anyVisible = false;
            pathB.rewind();
            int roofPts = 0;

            int nPts = xz.length / 2;
            for (int k = 0; k < nPts; k++) {
                int next = (k + 1) % nPts;
                float x0 = xz[k * 2], z0 = xz[k * 2 + 1];
                float x1 = xz[next * 2], z1 = xz[next * 2 + 1];

                if (!clipSegmentZ(x0, z0, x1, z1, clipBuf)) continue;
                anyVisible = true;

                // Ground edge
                projectWorld(clipBuf[0], 0f, clipBuf[1], ptBuf);
                float gx0 = ptBuf[0], gy0 = ptBuf[1];
                projectWorld(clipBuf[2], 0f, clipBuf[3], ptBuf);
                float gx1 = ptBuf[0], gy1 = ptBuf[1];

                // Roof edge
                projectWorld(clipBuf[0], bh, clipBuf[1], ptBuf);
                float rx0 = ptBuf[0], ry0 = ptBuf[1];
                projectWorld(clipBuf[2], bh, clipBuf[3], ptBuf);
                float rx1 = ptBuf[0], ry1 = ptBuf[1];

                // Side wall quad
                pathA.rewind();
                pathA.moveTo(gx0, gy0);
                pathA.lineTo(gx1, gy1);
                pathA.lineTo(rx1, ry1);
                pathA.lineTo(rx0, ry0);
                pathA.close();
                pFill.setColor(wallCol);
                c.drawPath(pathA, pFill);
                pStroke.setColor(wallEdge);
                pStroke.setStrokeWidth(1f * dp);
                c.drawPath(pathA, pStroke);

                if (roofPts == 0) {
                    pathB.moveTo(rx0, ry0);
                    pathB.lineTo(rx1, ry1);
                } else {
                    pathB.lineTo(rx0, ry0);
                    pathB.lineTo(rx1, ry1);
                }
                roofPts += 2;
            }

            if (anyVisible && roofPts >= 3) {
                pathB.close();
                pFill.setColor(roofCol);
                c.drawPath(pathB, pFill);
                pStroke.setColor(wallEdge);
                pStroke.setStrokeWidth(1f * dp);
                c.drawPath(pathB, pStroke);
            }
        }
    }

    private void drawEgoCorridorGuides(Canvas c, AdasTypes.FrameState fs, long now) {
        int ldw = fs != null ? fs.ldwSide : AdasTypes.LDW_NONE;
        float pulse = ldw != 0 ? (0.5f + 0.5f * (float) Math.sin(now * 0.015)) : 0f;

        for (int side = -1; side <= 1; side += 2) {
            boolean alert = (side == -1 && ldw == AdasTypes.LDW_LEFT) || (side == 1 && ldw == AdasTypes.LDW_RIGHT);
            pStroke.setColor(alert ? (pulse > 0.5f ? 0xFFFF3B30 : 0xFFFF9F0A) : 0x8834D399);
            pStroke.setStrokeWidth(alert ? 3.2f * dp : 1.8f * dp);

            projectRoad(side * LANE_HALF_W, 0.03f, 3.2f, ptBuf);
            float sx0 = ptBuf[0], sy0 = ptBuf[1];
            projectRoad(side * LANE_HALF_W, 0.03f, 36f, ptBuf);
            c.drawLine(sx0, sy0, ptBuf[0], ptBuf[1], pStroke);
        }
    }

    private void drawFallbackRoad(Canvas c, AdasTypes.FrameState fs, long now) {
        boolean light = Main.LIGHT;
        float roadHalf = LANE_HALF_W * 2.8f;

        pathA.rewind();
        int segs = 10;
        for (int i = 0; i <= segs; i++) {
            float t = i / (float) segs;
            float z = Z_NEAR + t * t * (85f - Z_NEAR);
            projectRoad(-roadHalf, 0f, z, ptBuf);
            if (i == 0) pathA.moveTo(ptBuf[0], ptBuf[1]);
            else pathA.lineTo(ptBuf[0], ptBuf[1]);
        }
        for (int i = segs; i >= 0; i--) {
            float t = i / (float) segs;
            float z = Z_NEAR + t * t * (85f - Z_NEAR);
            projectRoad(roadHalf, 0f, z, ptBuf);
            pathA.lineTo(ptBuf[0], ptBuf[1]);
        }
        pathA.close();
        pFill.setColor(light ? 0xFF4B5563 : 0xFF1A1F2B);
        c.drawPath(pathA, pFill);

        int ldw = fs != null ? fs.ldwSide : 0;
        for (int side = -1; side <= 1; side += 2) {
            boolean alert = (side == -1 && ldw == AdasTypes.LDW_LEFT) || (side == 1 && ldw == AdasTypes.LDW_RIGHT);
            pStroke.setColor(alert ? 0xFFFF453A : (light ? 0xEEFFFFFF : 0xCC34D399));
            for (float zb = -scrollMeters; zb < 85f; zb += 12f) {
                float z0 = Math.max(Z_NEAR, zb);
                float z1 = Math.min(85f, zb + 4.5f);
                if (z1 <= z0) continue;
                projectRoad(side * LANE_HALF_W, 0f, z0, ptBuf);
                float x0 = ptBuf[0], y0 = ptBuf[1];
                projectRoad(side * LANE_HALF_W, 0f, z1, ptBuf);
                pStroke.setStrokeWidth(Math.max(1.2f * dp, (12f / z0) * 2f * dp));
                c.drawLine(x0, y0, ptBuf[0], ptBuf[1], pStroke);
            }
        }
    }

    private void drawRadarSweep(Canvas c, long now) {
        float phase = (now % 2000L) / 2000f;
        float zReach = 10f + phase * 18f;

        pathA.rewind();
        projectWorld(-0.45f, 0.05f, 3.6f, ptBuf);
        pathA.moveTo(ptBuf[0], ptBuf[1]);
        projectWorld(-LANE_HALF_W * 1.05f, 0.05f, zReach, ptBuf);
        pathA.lineTo(ptBuf[0], ptBuf[1]);
        projectWorld(LANE_HALF_W * 1.05f, 0.05f, zReach, ptBuf);
        pathA.lineTo(ptBuf[0], ptBuf[1]);
        projectWorld(0.45f, 0.05f, 3.6f, ptBuf);
        pathA.lineTo(ptBuf[0], ptBuf[1]);
        pathA.close();

        pRadar.setAlpha((int) ((1f - phase) * 85f));
        c.drawPath(pathA, pRadar);
    }

    private void updateAndSortSlots(long now, float dt) {
        activeCount = 0;
        for (int i = 0; i < MAX_SLOTS; i++) {
            TrackedSlot s = slots[i];
            if (!s.active) continue;
            if (now - s.lastSeenMs > 450L) {
                s.alpha -= dt * 5f;
                if (s.alpha <= 0f) {
                    s.active = false;
                    continue;
                }
            } else {
                s.alpha = Math.min(1f, s.alpha + dt * 6f);
            }
            float t = Math.min(1f, Math.max(0f, (now - s.animStartMs) / 110f));
            t = t * t * (3f - 2f * t);
            s.xCur = s.xStart + (s.xTarget - s.xStart) * t;
            s.zCur = s.zStart + (s.zTarget - s.zStart) * t;
            sortOrder[activeCount++] = i;
        }
        for (int i = 1; i < activeCount; i++) {
            int keyIdx = sortOrder[i];
            float keyZ = slots[keyIdx].zCur;
            int j = i - 1;
            while (j >= 0 && slots[sortOrder[j]].zCur < keyZ) {
                sortOrder[j + 1] = sortOrder[j];
                j--;
            }
            sortOrder[j + 1] = keyIdx;
        }
    }

    private void drawTrackedObject(Canvas c, TrackedSlot s, AdasTypes.FrameState fs) {
        float x = s.xCur;
        float z = Math.max(Z_NEAR + 0.5f, s.zCur) + 7.5f;
        int a255 = Math.max(0, Math.min(255, (int) (s.alpha * 255f)));

        if (s.cls == AdasTypes.CLS_PERSON) {
            projectRoad(x, 0f, z, ptBuf); float gx = ptBuf[0], gy = ptBuf[1];
            projectRoad(x, 1.72f, z, ptBuf); float hPx = Math.max(15f * dp, gy - ptBuf[1]);
            float wPx = hPx * 0.34f;
            rect.set(gx - wPx * 1.4f, gy - wPx * 0.45f, gx + wPx * 1.4f, gy + wPx * 0.45f);
            pStroke.setColor(((a255 * 210 / 255) << 24) | (s.inCorridor ? 0xFF375F : 0xF472B6));
            pStroke.setStrokeWidth(2f * dp);
            c.drawOval(rect, pStroke);
            pFill.setColor((a255 << 24) | (s.inCorridor ? 0xFF375F : 0xF472B6));
            rect.set(gx - wPx * 0.44f, gy - hPx * 0.8f, gx + wPx * 0.44f, gy - hPx * 0.25f);
            c.drawRoundRect(rect, wPx * 0.2f, wPx * 0.2f, pFill);
            c.drawCircle(gx, gy - hPx * 0.9f, wPx * 0.35f, pFill);
            return;
        }

        if (s.cls == AdasTypes.CLS_BICYCLE || s.cls == AdasTypes.CLS_MOTORCYCLE) {
            projectRoad(x, 0f, z, ptBuf); float gx = ptBuf[0], gy = ptBuf[1];
            projectRoad(x, 1.45f, z, ptBuf); float hPx = Math.max(14f * dp, gy - ptBuf[1]);
            float r = Math.max(4f * dp, hPx * 0.22f);
            pFill.setColor((a255 << 24) | (s.cls == AdasTypes.CLS_MOTORCYCLE ? 0x14B8A6 : 0xF97316));
            rect.set(gx - r * 0.8f, gy - hPx * 0.8f, gx + r * 0.8f, gy - hPx * 0.25f);
            c.drawRoundRect(rect, r * 0.4f, r * 0.4f, pFill);
            c.drawCircle(gx, gy - hPx * 0.9f, r * 0.5f, pFill);
            return;
        }

        // Vehicle box
        float halfW = (s.cls == AdasTypes.CLS_TRUCK || s.cls == AdasTypes.CLS_BUS) ? 0.96f : 0.74f;
        float bodyH = s.cls == AdasTypes.CLS_BUS ? 2.15f : s.cls == AdasTypes.CLS_TRUCK ? 2.00f : 1.12f;
        float zF = z + 2.2f;

        projectRoad(x - halfW, 0f, z, ptBuf); float blX = ptBuf[0], blY = ptBuf[1];
        projectRoad(x + halfW, 0f, z, ptBuf); float brX = ptBuf[0];
        projectRoad(x - halfW, bodyH, z, ptBuf); float tlX = ptBuf[0], tlY = ptBuf[1];
        projectRoad(x + halfW, bodyH, z, ptBuf); float trX = ptBuf[0], trY = ptBuf[1];
        projectRoad(x - halfW, bodyH, zF, ptBuf); float ftlX = ptBuf[0], ftlY = ptBuf[1];
        projectRoad(x + halfW, bodyH, zF, ptBuf); float ftrX = ptBuf[0], ftrY = ptBuf[1];

        int col = s.cls == AdasTypes.CLS_TRUCK ? 0x64748B : s.cls == AdasTypes.CLS_BUS ? 0xD97706 : 0x3B82F6;
        int roof = s.cls == AdasTypes.CLS_TRUCK ? 0x94A3B8 : s.cls == AdasTypes.CLS_BUS ? 0xF59E0B : 0x60A5FA;

        pathA.rewind();
        pathA.moveTo(tlX, tlY); pathA.lineTo(trX, trY); pathA.lineTo(ftrX, ftrY); pathA.lineTo(ftlX, ftlY); pathA.close();
        pFill.setColor((a255 << 24) | roof);
        c.drawPath(pathA, pFill);

        rect.set(tlX, tlY, brX, blY);
        pFill.setColor((a255 << 24) | col);
        float bw = brX - tlX, bh = blY - tlY;
        c.drawRoundRect(rect, Math.max(2f * dp, bw * 0.08f), Math.max(2f * dp, bw * 0.08f), pFill);

        boolean braking = s.relSpeedMps < -1.0f || (s.inCorridor && fs != null && fs.fcwLevel > 0);
        pFill.setColor((a255 << 24) | (braking ? 0xFF3B30 : 0x991B1B));
        float lw = Math.max(3f * dp, bw * 0.18f), lh = Math.max(2f * dp, bh * 0.2f);
        rect.set(tlX + bw * 0.07f, tlY + bh * 0.28f, tlX + bw * 0.07f + lw, tlY + bh * 0.28f + lh);
        c.drawRoundRect(rect, 2f * dp, 2f * dp, pFill);
        rect.set(trX - bw * 0.07f - lw, tlY + bh * 0.28f, trX - bw * 0.07f, tlY + bh * 0.28f + lh);
        c.drawRoundRect(rect, 2f * dp, 2f * dp, pFill);

        if (s.distLabel != null && s.distLabel.length() > 0 && bw > 14f * dp) {
            pTextBold.setTextAlign(Paint.Align.CENTER);
            pTextBold.setTextSize(10.5f * dp);
            pTextBold.setColor((a255 << 24) | (Main.LIGHT ? 0x1E293B : 0xF1F5F9));
            c.drawText(s.distLabel, (tlX + trX) * 0.5f, tlY - 5f * dp, pTextBold);
            pTextBold.setTextAlign(Paint.Align.LEFT);
        }
    }

    private void drawEgoVehicle(Canvas c, int w, int h) {
        float cx = w * 0.5f;
        float bot = h - 8f * dp;
        float carW = Math.min(w * 0.20f, 88f * dp);
        float carH = Math.min(h * 0.13f, 48f * dp);
        float halfW = carW * 0.5f;

        pathA.rewind();
        pathA.moveTo(cx - halfW, bot - carH * 0.12f);
        pathA.lineTo(cx - halfW * 0.76f, bot - carH);
        pathA.lineTo(cx + halfW * 0.76f, bot - carH);
        pathA.lineTo(cx + halfW, bot - carH * 0.12f);
        pathA.close();
        pFill.setColor(Main.LIGHT ? 0xFFE2E8F0 : 0xFF283142);
        c.drawPath(pathA, pFill);
        pStroke.setColor(Main.LIGHT ? 0xFF94A3B8 : 0xFF475569);
        pStroke.setStrokeWidth(1.5f * dp);
        c.drawPath(pathA, pStroke);

        pFill.setColor(egoBraking ? 0xFFFF3B30 : Aurora.a(Main.RED, 0.85f));
        rect.set(cx - halfW * 0.88f, bot - carH * 0.24f, cx - halfW * 0.52f, bot - carH * 0.14f);
        c.drawRoundRect(rect, 2f * dp, 2f * dp, pFill);
        rect.set(cx + halfW * 0.52f, bot - carH * 0.24f, cx + halfW * 0.88f, bot - carH * 0.14f);
        c.drawRoundRect(rect, 2f * dp, 2f * dp, pFill);
    }

    private void drawHudReadouts(Canvas c, int w, int h, AdasTypes.FrameState fs, Snapshot snap) {
        // Top-left / center street summary or fallback hint pill
        String pillMsg = null;
        boolean isHint = false;
        if (!snap.hasFix) {
            pillMsg = hintStr;
            isHint = true;
        } else if (snap.street != null && snap.street.length() > 0) {
            pillMsg = snap.street;
        }

        if (pillMsg != null) {
            pTextBold.setTextSize(11.5f * dp);
            pTextBold.setTextAlign(Paint.Align.LEFT);
            float maxW = w * 0.55f;
            float tw = Math.min(maxW, pTextBold.measureText(pillMsg));
            float pillW = tw + 22f * dp;
            float pillH = 26f * dp;
            float left = 12f * dp;
            float top = topInsetPx + 8f * dp;
            rect.set(left, top, left + pillW, top + pillH);
            pFill.setColor(isHint ? 0xD91E293B : (Main.LIGHT ? 0xD9FFFFFF : 0xCC12141A));
            c.drawRoundRect(rect, pillH * 0.5f, pillH * 0.5f, pFill);
            if (isHint) {
                pStroke.setColor(0x6638BDF8);
                pStroke.setStrokeWidth(1f * dp);
                c.drawRoundRect(rect, pillH * 0.5f, pillH * 0.5f, pStroke);
                pTextBold.setColor(0xFFE0F2FE);
            } else {
                pTextBold.setColor(Main.LIGHT ? 0xFF14161A : 0xFFF2F3F5);
            }
            float ty = rect.centerY() - (pTextBold.ascent() + pTextBold.descent()) * 0.5f;
            c.drawText(pillMsg, left + 11f * dp, ty, pTextBold);
        }

        // Top-right TTC & distance pill
        pTextBold.setTextSize(12f * dp);
        pTextBold.setTextAlign(Paint.Align.LEFT);
        float tw = pTextBold.measureText(ttcStr);
        float dotR = 4.5f * dp;
        float padX = 11f * dp;
        float pillW = tw + padX * 2f + dotR * 2f + 7f * dp;
        float pillH = 28f * dp;
        float right = w - 12f * dp;
        float top = topInsetPx + 8f * dp;
        rect.set(right - pillW, top, right, top + pillH);

        pFill.setColor(Main.LIGHT ? 0xD9FFFFFF : 0xCC12141A);
        c.drawRoundRect(rect, pillH * 0.5f, pillH * 0.5f, pFill);
        int fcw = fs != null ? fs.fcwLevel : 0;
        pFill.setColor(fcw == AdasTypes.FCW_CRITICAL ? 0xFFFF3B30
                : fcw == AdasTypes.FCW_WARN ? 0xFFFF9F0A : 0xFF30D158);
        c.drawCircle(rect.left + padX + dotR, rect.centerY(), dotR, pFill);
        pTextBold.setColor(Main.LIGHT ? 0xFF14161A : 0xFFF2F3F5);
        c.drawText(ttcStr, rect.left + padX + dotR * 2f + 7f * dp,
                rect.centerY() - (pTextBold.ascent() + pTextBold.descent()) * 0.5f, pTextBold);

        // Speed bottom-left
        float left = 12f * dp;
        float bot = h - 12f * dp;
        float sH = 42f * dp;
        pTextBold.setTextSize(19f * dp);
        float nw = pTextBold.measureText(speedStr);
        pText.setTextSize(10f * dp);
        float uw = pText.measureText(unitStr);
        rect.set(left, bot - sH, left + 22f * dp + nw + 5f * dp + uw, bot);
        pFill.setColor(Main.LIGHT ? 0xD9FFFFFF : 0xCC12141A);
        c.drawRoundRect(rect, 12f * dp, 12f * dp, pFill);
        pTextBold.setColor(Main.LIGHT ? 0xFF14161A : 0xFFF2F3F5);
        float sy = rect.centerY() - (pTextBold.ascent() + pTextBold.descent()) * 0.5f;
        c.drawText(speedStr, left + 11f * dp, sy, pTextBold);
        pText.setColor(Main.LIGHT ? 0xFF64748B : 0xFF9CA3AF);
        c.drawText(unitStr, left + 11f * dp + nw + 5f * dp, sy, pText);

        if (fs != null && fs.speedLimitKmh > 0 && limitStr.length() > 0) {
            float rr = sH * 0.44f;
            float lcx = rect.right + 10f * dp + rr;
            float lcy = rect.centerY();
            pFill.setColor(0xFFF8F9FA);
            c.drawCircle(lcx, lcy, rr, pFill);
            pStroke.setColor(fs.speedKmh > fs.speedLimitKmh + 2 ? 0xFFFF2D20 : 0xFFE53935);
            pStroke.setStrokeWidth(3f * dp);
            c.drawCircle(lcx, lcy, rr - 1.5f * dp, pStroke);
            pTextBold.setTextAlign(Paint.Align.CENTER);
            pTextBold.setTextSize(limitStr.length() >= 3 ? 11f * dp : 13f * dp);
            pTextBold.setColor(0xFF14161A);
            c.drawText(limitStr, lcx, lcy - (pTextBold.ascent() + pTextBold.descent()) * 0.5f, pTextBold);
            pTextBold.setTextAlign(Paint.Align.LEFT);
        }

        if (fs != null && (fs.fcwLevel == AdasTypes.FCW_CRITICAL || fs.lvdaDeparted)) {
            String msg = fs.fcwLevel == AdasTypes.FCW_CRITICAL ? brakeStr : lvdaStr;
            int bg = fs.fcwLevel == AdasTypes.FCW_CRITICAL ? 0xEBFF2D20 : 0xE610B981;
            pTextBold.setTextSize(13f * dp);
            pTextBold.setTextAlign(Paint.Align.CENTER);
            float bw = Math.min(w - 24f * dp, pTextBold.measureText(msg) + 28f * dp);
            float bh = 28f * dp;
            float bannerTop = topInsetPx + 42f * dp;
            rect.set(w * 0.5f - bw * 0.5f, bannerTop, w * 0.5f + bw * 0.5f, bannerTop + bh);
            pFill.setColor(bg);
            c.drawRoundRect(rect, bh * 0.5f, bh * 0.5f, pFill);
            pTextBold.setColor(0xFFFFFFFF);
            c.drawText(msg, w * 0.5f, rect.centerY() - (pTextBold.ascent() + pTextBold.descent()) * 0.5f, pTextBold);
            pTextBold.setTextAlign(Paint.Align.LEFT);
        }

        pText.setTextSize(10f * dp);
        pText.setTextAlign(Paint.Align.RIGHT);
        pText.setColor(Main.LIGHT ? 0x99334155 : 0x99CBD5E1);
        c.drawText(watermarkStr, w - 12f * dp, h - 10f * dp, pText);
        pText.setTextAlign(Paint.Align.LEFT);
    }
}
