package com.crux.launcher;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.ColorMatrixColorFilter;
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
import android.text.TextPaint;
import android.text.TextUtils;
import android.view.View;

import java.io.InputStream;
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
        boolean seenThisUpdate;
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
    private final boolean[] tmpObjMatched = new boolean[32];
    private int activeCount;

    // Pre-formatted strings
    private String speedStr = "0";
    private String unitStr = "km/h";
    private String limitStr = "";
    private String ttcStr = "Clear";
    private String hintStr = "Offline map & GPS needed for 3D buildings";
    private String hintCompactStr = "GPS + map for 3D";
    private String lvdaStr = "Lead vehicle moving";
    private String brakeStr = "BRAKE!";
    private String thermalStr = "Thermal pause";
    private String watermarkStr = "ADAS · Assist Only";
    private String cachedPillSrc = "";
    private String cachedPillText = "";
    private float cachedPillMaxW = -1f;

    // Pre-allocated drawing objects
    private boolean seamlessMode, glassMode, topSpeedMode;
    private int stageBgColor = 0xFF0D1117;
    private final Paint pAsphalt = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pHeadlight = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pCarBmp = new Paint(Paint.FILTER_BITMAP_FLAG | Paint.ANTI_ALIAS_FLAG);
    private final Paint pShadow = new Paint(Paint.FILTER_BITMAP_FLAG | Paint.ANTI_ALIAS_FLAG);
    private Bitmap egoCarBmp, egoShadowBmp;
    private String egoCarColor;
    private int egoCarW, egoCarH;
    private float headCacheBot = -1f, headCacheReach = -1f;

    private final Paint pSky = new Paint();
    private final Paint pGround = new Paint();
    private final Paint pHorizon = new Paint();
    private final Paint pFill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pStroke = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pText = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pTextBold = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final TextPaint pillTextPaint = new TextPaint(Paint.ANTI_ALIAS_FLAG);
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
        pillTextPaint.setTypeface(pTextBold.getTypeface());

        refreshTranslations();
        syncShadowFilter();
        ttcStr = I18n.t("Clear");
    }

    private void syncShadowFilter() {
        float shOp = Main.LIGHT ? 0.36f : (glassMode ? 0.52f : 0.68f);
        pShadow.setColorFilter(new ColorMatrixColorFilter(new float[]{
                0, 0, 0, 0, 0,
                0, 0, 0, 0, 0,
                0, 0, 0, 0, 0,
                shOp, 0, 0, 0, 0
        }));
    }

    public void setVisualStyle(boolean seamless, boolean glass, int stageBg, boolean topSpeed) {
        if (seamlessMode == seamless && glassMode == glass && stageBgColor == stageBg && topSpeedMode == topSpeed) return;
        seamlessMode = seamless;
        glassMode = glass;
        stageBgColor = stageBg;
        topSpeedMode = topSpeed;
        if (getWidth() > 0 && getHeight() > 0) rebuildShaders(getWidth(), getHeight());
        invalidate();
    }

    public void refreshTranslations() {
        hintStr = I18n.t("Offline map & GPS needed for 3D buildings");
        hintCompactStr = I18n.t("GPS + map for 3D");
        lvdaStr = I18n.t("Lead vehicle moving");
        brakeStr = I18n.t("BRAKE!");
        thermalStr = I18n.t("Thermal pause");
        watermarkStr = I18n.t("ADAS · Assist Only");
        cachedPillSrc = "";
        cachedPillText = "";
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

        String prefix = seamlessMode ? "" : (fs.tier2Active ? "AI · " : "CV · ");
        if (!Float.isNaN(fs.leadDistM) && fs.leadDistM > 0f && fs.leadDistM < 250f) {
            if (!Float.isNaN(fs.leadTtcS) && fs.leadTtcS > 0f && fs.leadTtcS < 30f) {
                ttcStr = prefix + String.format(Locale.US, "%.1f m · TTC %.1f s", fs.leadDistM, fs.leadTtcS);
            } else {
                ttcStr = prefix + String.format(Locale.US, "%.1f m", fs.leadDistM);
            }
        } else {
            ttcStr = prefix + I18n.t("Clear");
        }

        for (int i = 0; i < MAX_SLOTS; i++) {
            slots[i].seenThisUpdate = false;
        }

        AdasTypes.DetectedObject[] objs = fs.objects;
        if (objs != null && objs.length > 0) {
            int n = Math.min(objs.length, tmpObjMatched.length);
            for (int i = 0; i < n; i++) tmpObjMatched[i] = false;

            for (int i = 0; i < n; i++) {
                AdasTypes.DetectedObject o = objs[i];
                if (o == null || o.zMeters <= 0.5f || o.zMeters > Z_FAR || o.id <= 0) continue;
                TrackedSlot exact = findExactSlot(o.id);
                if (exact != null) {
                    applyTargetToSlot(exact, o, now);
                    tmpObjMatched[i] = true;
                }
            }
            for (int i = 0; i < n; i++) {
                if (tmpObjMatched[i]) continue;
                AdasTypes.DetectedObject o = objs[i];
                if (o == null || o.zMeters <= 0.5f || o.zMeters > Z_FAR) continue;
                TrackedSlot slot = findOrAllocateSlot(o);
                if (slot != null) {
                    applyTargetToSlot(slot, o, now);
                }
            }
        }
    }

    private void applyTargetToSlot(TrackedSlot slot, AdasTypes.DetectedObject o, long now) {
        slot.xStart = slot.active ? slot.xCur : o.xMeters;
        slot.zStart = slot.active ? slot.zCur : o.zMeters;
        slot.xTarget = o.xMeters;
        slot.zTarget = o.zMeters;
        slot.cls = o.cls;
        slot.relSpeedMps = o.relSpeedMps;
        slot.inCorridor = o.inCorridor;
        slot.animStartMs = now;
        slot.lastSeenMs = now;
        slot.seenThisUpdate = true;
        slot.active = true;
        slot.distLabel = o.zMeters < 10f
                ? String.format(Locale.US, "%.1fm", o.zMeters)
                : Math.round(o.zMeters) + "m";
    }

    private TrackedSlot findExactSlot(int id) {
        for (int i = 0; i < MAX_SLOTS; i++) {
            if (slots[i].active && !slots[i].seenThisUpdate && slots[i].id == id) {
                return slots[i];
            }
        }
        return null;
    }

    private static boolean sameCategory(int clsA, int clsB) {
        boolean vruA = clsA == AdasTypes.CLS_PERSON || clsA == AdasTypes.CLS_BICYCLE;
        boolean vruB = clsB == AdasTypes.CLS_PERSON || clsB == AdasTypes.CLS_BICYCLE;
        return vruA == vruB;
    }

    private TrackedSlot findOrAllocateSlot(AdasTypes.DetectedObject o) {
        TrackedSlot best = null;
        float bestDist = Float.MAX_VALUE;
        for (int i = 0; i < MAX_SLOTS; i++) {
            TrackedSlot s = slots[i];
            if (!s.active || s.seenThisUpdate || !sameCategory(s.cls, o.cls)) continue;
            float dx = Math.abs(s.xTarget - o.xMeters);
            float dz = Math.abs(s.zTarget - o.zMeters);
            if (dx < 2.6f && dz < 5.5f) {
                float d = dx + dz * 0.5f;
                if (d < bestDist) {
                    bestDist = d;
                    best = s;
                }
            }
        }
        if (best != null) {
            best.id = o.id;
            return best;
        }
        TrackedSlot oldest = null;
        for (int i = 0; i < MAX_SLOTS; i++) {
            if (!slots[i].active) {
                slots[i].id = o.id;
                slots[i].alpha = 0.05f;
                return slots[i];
            }
            if (!slots[i].seenThisUpdate && (oldest == null || slots[i].lastSeenMs < oldest.lastSeenMs)) {
                oldest = slots[i];
            }
        }
        if (oldest == null) oldest = slots[0];
        oldest.id = o.id;
        oldest.alpha = 0.05f;
        oldest.active = false;
        return oldest;
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        egoCarBmp = null;
        headCacheBot = -1f;
        cachedPillMaxW = -1f;
        rebuildShaders(w, h);
    }

    private void rebuildShaders(int w, int h) {
        if (w <= 0 || h <= 0) return;
        lastLight = Main.LIGHT;
        syncShadowFilter();
        vpX = w * 0.5f;
        vpY = seamlessMode ? (topSpeedMode ? h * 0.42f : glassMode ? h * 0.34f : h * 0.35f) : h * 0.34f;
        focalX = Math.max(w, h) * 0.62f;
        focalY = h * 1.05f;

        if (seamlessMode && glassMode) {
            if (Main.LIGHT) {
                pSky.setShader(new LinearGradient(0, 0, 0, vpY + 6f * dp,
                        new int[]{0x14FFFFFF, 0x2EE2E8F0, 0x3CE2E8F0},
                        new float[]{0f, 0.65f, 1f}, Shader.TileMode.CLAMP));
                pGround.setShader(new LinearGradient(0, vpY, 0, h,
                        new int[]{0x3CE2E8F0, 0x58CBD5E1, 0x70CBD5E1},
                        new float[]{0f, 0.45f, 1f}, Shader.TileMode.CLAMP));
                pHorizon.setShader(new LinearGradient(0, vpY - 12f * dp, 0, vpY + 18f * dp,
                        new int[]{0x00FFFFFF, 0x44FFFFFF, 0x00E2E8F0},
                        new float[]{0f, 0.5f, 1f}, Shader.TileMode.CLAMP));
                pAsphalt.setShader(new LinearGradient(0, vpY, 0, h,
                        new int[]{0x004B5563, 0x2E4B5563, 0x46334155},
                        new float[]{0f, 0.35f, 1f}, Shader.TileMode.CLAMP));
            } else {
                pSky.setShader(new LinearGradient(0, 0, 0, vpY + 6f * dp,
                        new int[]{0x0A080D16, 0x220D1524, 0x34111B2E},
                        new float[]{0f, 0.65f, 1f}, Shader.TileMode.CLAMP));
                pGround.setShader(new LinearGradient(0, vpY, 0, h,
                        new int[]{0x34101828, 0x4E0C121E, 0x68090D16},
                        new float[]{0f, 0.45f, 1f}, Shader.TileMode.CLAMP));
                pHorizon.setShader(new LinearGradient(0, vpY - 12f * dp, 0, vpY + 18f * dp,
                        new int[]{0x0038BDF8, 0x2638BDF8, 0x00101828},
                        new float[]{0f, 0.5f, 1f}, Shader.TileMode.CLAMP));
                pAsphalt.setShader(new LinearGradient(0, vpY, 0, h,
                        new int[]{0x00101826, 0x38131B2B, 0x52101724},
                        new float[]{0f, 0.35f, 1f}, Shader.TileMode.CLAMP));
            }
        } else if (seamlessMode) {
            int midTint = Main.LIGHT ? 0xFFE2E8F0 : 0xFF101827;
            pSky.setShader(new LinearGradient(0, 0, 0, vpY + 6f * dp,
                    new int[]{stageBgColor, stageBgColor, midTint},
                    new float[]{0f, 0.35f, 1f}, Shader.TileMode.CLAMP));
            pGround.setShader(new LinearGradient(0, vpY, 0, h,
                    new int[]{midTint, Main.LIGHT ? 0xFFD8E0EC : 0xFF0E1420, stageBgColor},
                    new float[]{0f, 0.55f, 1f}, Shader.TileMode.CLAMP));
            pHorizon.setShader(new LinearGradient(0, vpY - 12f * dp, 0, vpY + 18f * dp,
                    new int[]{0x0038BDF8, Main.LIGHT ? 0x44FFFFFF : 0x2438BDF8, 0x00101827},
                    new float[]{0f, 0.5f, 1f}, Shader.TileMode.CLAMP));
            pAsphalt.setShader(new LinearGradient(0, vpY, 0, h,
                    new int[]{0x00151C28, Main.LIGHT ? 0x664B5563 : 0xFF151C28, stageBgColor},
                    new float[]{0f, 0.4f, 0.96f}, Shader.TileMode.CLAMP));
        } else if (Main.LIGHT) {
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
        if (seamlessMode) {
            c.drawPath(pathA, pAsphalt);
        } else {
            pFill.setColor(light ? 0xFF4B5563 : 0xFF1A1F2B);
            c.drawPath(pathA, pFill);
        }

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
            if (now - s.lastSeenMs > 1400L) {
                s.alpha -= dt * 2.2f;
                if (s.alpha <= 0f) {
                    s.active = false;
                    continue;
                }
            } else {
                s.alpha = Math.min(1f, s.alpha + dt * 6f);
            }
            float t = Math.min(1f, Math.max(0f, (now - s.animStartMs) / 180f));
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
            projectRoad(x, 1.72f, z, ptBuf); float topY = ptBuf[1];
            float hPx = Math.max(16f * dp, gy - topY);
            float wPx = hPx * 0.34f;
            rect.set(gx - wPx * 1.4f, gy - wPx * 0.45f, gx + wPx * 1.4f, gy + wPx * 0.45f);
            pStroke.setColor(((a255 * 220 / 255) << 24) | (s.inCorridor ? 0xFF375F : 0xF472B6));
            pStroke.setStrokeWidth(2.2f * dp);
            c.drawOval(rect, pStroke);

            pStroke.setColor((a255 << 24) | 0xE2E8F0);
            pStroke.setStrokeWidth(Math.max(2f * dp, wPx * 0.22f));
            c.drawLine(gx - wPx * 0.22f, gy - hPx * 0.40f, gx - wPx * 0.32f, gy, pStroke);
            c.drawLine(gx + wPx * 0.22f, gy - hPx * 0.40f, gx + wPx * 0.32f, gy, pStroke);

            pFill.setColor((a255 << 24) | (s.inCorridor ? 0xFF375F : 0xF472B6));
            rect.set(gx - wPx * 0.46f, gy - hPx * 0.78f, gx + wPx * 0.46f, gy - hPx * 0.38f);
            c.drawRoundRect(rect, wPx * 0.25f, wPx * 0.25f, pFill);

            pFill.setColor((a255 << 24) | 0xFDE68A);
            c.drawCircle(gx, gy - hPx * 0.89f, wPx * 0.36f, pFill);

            if (s.distLabel != null && s.distLabel.length() > 0) {
                pTextBold.setTextAlign(Paint.Align.CENTER);
                pTextBold.setTextSize(10f * dp);
                pTextBold.setColor((a255 << 24) | (s.inCorridor ? 0xFF375F : 0xF472B6));
                c.drawText(s.distLabel, gx, topY - 4f * dp, pTextBold);
                pTextBold.setTextAlign(Paint.Align.LEFT);
            }
            return;
        }

        if (s.cls == AdasTypes.CLS_BICYCLE || s.cls == AdasTypes.CLS_MOTORCYCLE) {
            boolean moto = s.cls == AdasTypes.CLS_MOTORCYCLE;
            projectRoad(x, 0f, z, ptBuf); float gx = ptBuf[0], gy = ptBuf[1];
            projectRoad(x, 1.45f, z, ptBuf); float topY = ptBuf[1];
            float hPx = Math.max(14f * dp, gy - topY);
            float r = Math.max(4f * dp, hPx * 0.22f);

            if (s.inCorridor || z < 24f) {
                rect.set(gx - r * 2.2f, gy - r * 0.6f, gx + r * 2.2f, gy + r * 0.6f);
                pStroke.setColor(((a255 * 200 / 255) << 24) | (s.inCorridor ? 0xFF9F0A : 0x2DD4BF));
                pStroke.setStrokeWidth(2f * dp);
                c.drawOval(rect, pStroke);
            }

            pFill.setColor((a255 << 24) | 0x1E293B);
            c.drawCircle(gx, gy - r * 0.8f, r * 0.75f, pFill);

            pFill.setColor((a255 << 24) | (moto ? 0x14B8A6 : 0xF97316));
            rect.set(gx - r * 0.75f, gy - hPx * 0.78f, gx + r * 0.75f, gy - hPx * 0.28f);
            c.drawRoundRect(rect, r * 0.4f, r * 0.4f, pFill);

            pFill.setColor((a255 << 24) | 0xE2E8F0);
            c.drawCircle(gx, gy - hPx * 0.88f, r * 0.52f, pFill);

            if (s.distLabel != null && s.distLabel.length() > 0) {
                pTextBold.setTextAlign(Paint.Align.CENTER);
                pTextBold.setTextSize(10f * dp);
                pTextBold.setColor((a255 << 24) | (Main.LIGHT ? 0x1E293B : 0xF1F5F9));
                c.drawText(s.distLabel, gx, topY - 4f * dp, pTextBold);
                pTextBold.setTextAlign(Paint.Align.LEFT);
            }
            return;
        }

        // Full 3D vehicle silhouette matching Adas3dRoadView
        int fcw = fs != null ? fs.fcwLevel : 0;
        float halfW = (s.cls == AdasTypes.CLS_TRUCK || s.cls == AdasTypes.CLS_BUS) ? 0.96f : 0.74f;
        float len = (s.cls == AdasTypes.CLS_TRUCK || s.cls == AdasTypes.CLS_BUS) ? 3.8f : 2.4f;
        float bodyH = s.cls == AdasTypes.CLS_BUS ? 2.15f : s.cls == AdasTypes.CLS_TRUCK ? 2.00f : 0.74f;
        float roofH = (s.cls == AdasTypes.CLS_TRUCK || s.cls == AdasTypes.CLS_BUS) ? bodyH + 0.14f : 1.24f;

        projectRoad(x - halfW * 1.1f, 0f, z, ptBuf);
        float shL = ptBuf[0], shY = ptBuf[1];
        projectRoad(x + halfW * 1.1f, 0f, z, ptBuf);
        float shR = ptBuf[0];
        float shH = Math.max(3f * dp, (shR - shL) * 0.18f);
        rect.set(shL, shY - shH * 0.4f, shR, shY + shH * 0.6f);
        pFill.setColor(((a255 * 110 / 255) << 24));
        c.drawOval(rect, pFill);

        if (s.inCorridor) {
            int ringCol = fcw == AdasTypes.FCW_CRITICAL ? 0xFF3B30 : (fcw == AdasTypes.FCW_WARN ? 0xFF9F0A : 0x34D399);
            pStroke.setColor(((a255 * 180 / 255) << 24) | ringCol);
            pStroke.setStrokeWidth(Math.max(1.5f * dp, (shR - shL) * 0.045f));
            rect.inset(-3f * dp, -1.5f * dp);
            c.drawOval(rect, pStroke);
        }

        float zF = z + len * 0.65f;
        projectRoad(x - halfW, 0f, z, ptBuf); float blX = ptBuf[0], blY = ptBuf[1];
        projectRoad(x + halfW, 0f, z, ptBuf); float brX = ptBuf[0], brY = ptBuf[1];
        projectRoad(x - halfW, bodyH, z, ptBuf); float tlX = ptBuf[0], tlY = ptBuf[1];
        projectRoad(x + halfW, bodyH, z, ptBuf); float trX = ptBuf[0], trY = ptBuf[1];

        projectRoad(x - halfW, bodyH, zF, ptBuf); float ftlX = ptBuf[0], ftlY = ptBuf[1];
        projectRoad(x + halfW, bodyH, zF, ptBuf); float ftrX = ptBuf[0], ftrY = ptBuf[1];
        projectRoad(x - halfW, 0f, zF, ptBuf); float fblX = ptBuf[0], fblY = ptBuf[1];
        projectRoad(x + halfW, 0f, zF, ptBuf); float fbrX = ptBuf[0], fbrY = ptBuf[1];

        int col = s.cls == AdasTypes.CLS_TRUCK ? 0x64748B : s.cls == AdasTypes.CLS_BUS ? 0xD97706 : 0x3B82F6;
        int sideCol = s.cls == AdasTypes.CLS_TRUCK ? 0x475569 : s.cls == AdasTypes.CLS_BUS ? 0xB45309 : 0x2563EB;
        int roof = s.cls == AdasTypes.CLS_TRUCK ? 0x94A3B8 : s.cls == AdasTypes.CLS_BUS ? 0xF59E0B : 0x60A5FA;

        if (x > 0.25f) {
            pathA.rewind();
            pathA.moveTo(blX, blY); pathA.lineTo(fblX, fblY); pathA.lineTo(ftlX, ftlY); pathA.lineTo(tlX, tlY); pathA.close();
            pFill.setColor((a255 << 24) | sideCol);
            c.drawPath(pathA, pFill);
        } else if (x < -0.25f) {
            pathA.rewind();
            pathA.moveTo(brX, brY); pathA.lineTo(fbrX, fbrY); pathA.lineTo(ftrX, ftrY); pathA.lineTo(trX, trY); pathA.close();
            pFill.setColor((a255 << 24) | sideCol);
            c.drawPath(pathA, pFill);
        }

        pathA.rewind();
        pathA.moveTo(tlX, tlY); pathA.lineTo(trX, trY); pathA.lineTo(ftrX, ftrY); pathA.lineTo(ftlX, ftlY); pathA.close();
        pFill.setColor((a255 << 24) | roof);
        c.drawPath(pathA, pFill);

        float bw = brX - blX, bh = blY - tlY;
        rect.set(tlX, tlY, brX, blY);
        pFill.setColor((a255 << 24) | col);
        float cr = Math.max(2f * dp, bw * 0.08f);
        c.drawRoundRect(rect, cr, cr, pFill);

        if (s.cls == AdasTypes.CLS_CAR) {
            float insetW = halfW * 0.72f;
            projectRoad(x - insetW, roofH, z + 0.45f, ptBuf); float rlx = ptBuf[0], rly = ptBuf[1];
            projectRoad(x + insetW, roofH, z + 0.45f, ptBuf); float rrx = ptBuf[0], rry = ptBuf[1];
            projectRoad(x - insetW, roofH, zF - 0.55f, ptBuf); float frlx = ptBuf[0], frly = ptBuf[1];
            projectRoad(x + insetW, roofH, zF - 0.55f, ptBuf); float frrx = ptBuf[0], frry = ptBuf[1];

            pathA.rewind();
            pathA.moveTo(tlX + bw * 0.12f, tlY);
            pathA.lineTo(trX - bw * 0.12f, trY);
            pathA.lineTo(rrx, rry);
            pathA.lineTo(rlx, rly);
            pathA.close();
            pFill.setColor(((a255 * 215 / 255) << 24) | 0x0F172A);
            c.drawPath(pathA, pFill);

            pathA.rewind();
            pathA.moveTo(rlx, rly); pathA.lineTo(rrx, rry); pathA.lineTo(frrx, frry); pathA.lineTo(frlx, frly); pathA.close();
            pFill.setColor((a255 << 24) | roof);
            c.drawPath(pathA, pFill);
        }

        boolean braking = s.relSpeedMps < -1.0f || (s.inCorridor && fcw > 0);
        float lw = Math.max(3f * dp, bw * 0.18f), lh = Math.max(2f * dp, bh * 0.18f);
        float ly = tlY + bh * 0.25f;
        if (braking) {
            float glowR = Math.min(12f * dp, lw * 0.65f);
            pFill.setColor(((a255 * 110 / 255) << 24) | 0xFF2D20);
            c.drawCircle(tlX + bw * 0.06f + lw * 0.5f, ly + lh * 0.5f, glowR, pFill);
            c.drawCircle(trX - bw * 0.06f - lw * 0.5f, ly + lh * 0.5f, glowR, pFill);
        }
        pFill.setColor((a255 << 24) | (braking ? 0xFF3B30 : 0x991B1B));
        rect.set(tlX + bw * 0.06f, ly, tlX + bw * 0.06f + lw, ly + lh);
        c.drawRoundRect(rect, 2f * dp, 2f * dp, pFill);
        rect.set(trX - bw * 0.06f - lw, ly, trX - bw * 0.06f, ly + lh);
        c.drawRoundRect(rect, 2f * dp, 2f * dp, pFill);

        if (s.distLabel != null && s.distLabel.length() > 0 && bw > 14f * dp) {
            pTextBold.setTextAlign(Paint.Align.CENTER);
            pTextBold.setTextSize(Math.max(9.5f * dp, Math.min(12.5f * dp, bw * 0.22f)));
            pTextBold.setColor((a255 << 24) | (Main.LIGHT ? 0x1E293B : 0xF1F5F9));
            c.drawText(s.distLabel, (tlX + trX) * 0.5f, (s.cls == AdasTypes.CLS_CAR ? tlY - bh * 0.65f : tlY) - 5f * dp, pTextBold);
            pTextBold.setTextAlign(Paint.Align.LEFT);
        }
    }

    private void ensureEgoCar(int w, int h) {
        String col = Carbono.car(getContext().getSharedPreferences("launcher", Context.MODE_PRIVATE).getString("carb_car", "silver"));
        float carW = Math.min(w * 0.26f, Math.min(h * 0.21f, 84f * dp));
        float carH = carW / Carbono.CAR_ASPECT;
        if (carH > h * 0.33f) {
            carH = h * 0.33f;
            carW = carH * Carbono.CAR_ASPECT;
        }
        int cw = Math.max(1, Math.round(carW));
        int ch = Math.max(1, Math.round(carH));
        if (egoCarBmp != null && !egoCarBmp.isRecycled() && col.equals(egoCarColor) && cw == egoCarW && ch == egoCarH) return;
        egoCarColor = col;
        egoCarW = cw;
        egoCarH = ch;
        egoCarBmp = Carbono.carBitmap(getContext(), col, cw, ch);
        if (egoShadowBmp == null) {
            InputStream in = null;
            try {
                in = getContext().getAssets().open("carbono/shadow.png");
                egoShadowBmp = BitmapFactory.decodeStream(in);
            } catch (Throwable ignored) { } finally {
                if (in != null) try { in.close(); } catch (Throwable ignored) { }
            }
        }
    }

    private void drawEgoVehicle(Canvas c, int w, int h) {
        ensureEgoCar(w, h);
        if (egoCarBmp != null && !egoCarBmp.isRecycled()) {
            float cx = w * 0.5f;
            float bot = h - (topSpeedMode ? 36f : 12f) * dp;
            float cw = egoCarW, ch = egoCarH;
            float top = bot - ch;
            float left = cx - cw * 0.5f, right = cx + cw * 0.5f;
            float reach = Math.min(ch * 1.15f, Math.max(36f * dp, top - vpY));
            if (Math.abs(headCacheBot - top) > 0.5f || Math.abs(headCacheReach - reach) > 0.5f) {
                headCacheBot = top;
                headCacheReach = reach;
                pHeadlight.setShader(new LinearGradient(cx, top + ch * 0.08f, cx, top - reach,
                        new int[]{Main.LIGHT ? 0x44FFF4D6 : 0x5EFFF4D6, 0x1EFFF4D6, 0x00FFF4D6},
                        new float[]{0f, 0.45f, 1f}, Shader.TileMode.CLAMP));
            }
            float lampY = top + ch * 0.08f;
            float lLampX = cx - cw * 0.28f, rLampX = cx + cw * 0.28f;
            float spread = cw * 0.58f;
            pathA.rewind();
            pathA.moveTo(lLampX - cw * 0.06f, lampY);
            pathA.lineTo(lLampX - spread, top - reach);
            pathA.lineTo(lLampX + cw * 0.22f, top - reach);
            pathA.lineTo(lLampX + cw * 0.08f, lampY);
            pathA.close();
            c.drawPath(pathA, pHeadlight);

            pathA.rewind();
            pathA.moveTo(rLampX - cw * 0.08f, lampY);
            pathA.lineTo(rLampX - cw * 0.22f, top - reach);
            pathA.lineTo(rLampX + spread, top - reach);
            pathA.lineTo(rLampX + cw * 0.06f, lampY);
            pathA.close();
            c.drawPath(pathA, pHeadlight);

            pFill.setColor(egoBraking ? 0xCCFF2D20 : 0x62FF2D20);
            float tlY = bot - ch * 0.07f;
            float tlR = Math.max(8f * dp, cw * 0.16f);
            c.drawCircle(left + cw * 0.24f, tlY, tlR, pFill);
            c.drawCircle(right - cw * 0.24f, tlY, tlR, pFill);

            c.save();
            c.rotate(180f, cx, top + ch * 0.5f);
            if (egoShadowBmp != null && !egoShadowBmp.isRecycled()) {
                float px = cw * Carbono.SH_X, py = ch * Carbono.SH_Y;
                rect.set(left - px, top - py, right + px, bot + py);
                c.drawBitmap(egoShadowBmp, null, rect, pShadow);
            }
            rect.set(left, top, right, bot);
            c.drawBitmap(egoCarBmp, null, rect, pCarBmp);
            c.restore();
            return;
        }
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
        // Top-right TTC & distance pill (clear of top-right ⋮ edit icon in seamlessMode)
        pTextBold.setTextSize((seamlessMode ? 11f : 12f) * dp);
        pTextBold.setTextAlign(Paint.Align.LEFT);
        float tw = pTextBold.measureText(ttcStr);
        float dotR = (seamlessMode ? 4f : 4.5f) * dp;
        float padX = (seamlessMode ? 9f : 11f) * dp;
        float pillW = tw + padX * 2f + dotR * 2f + 7f * dp;
        float pillH = (seamlessMode ? 24f : 28f) * dp;
        float right = w - (seamlessMode ? 36f : 12f) * dp;
        float top = seamlessMode ? 11f * dp : topInsetPx + 8f * dp;
        rect.set(right - pillW, top, right, top + pillH);

        pFill.setColor(Main.LIGHT ? (glassMode ? 0x99FFFFFF : 0xD9FFFFFF) : (glassMode ? 0x6B0F172A : 0xCC12141A));
        c.drawRoundRect(rect, pillH * 0.5f, pillH * 0.5f, pFill);
        int fcw = fs != null ? fs.fcwLevel : 0;
        pFill.setColor(fcw == AdasTypes.FCW_CRITICAL ? 0xFFFF3B30
                : fcw == AdasTypes.FCW_WARN ? 0xFFFF9F0A : 0xFF30D158);
        c.drawCircle(rect.left + padX + dotR, rect.centerY(), dotR, pFill);
        pTextBold.setColor(Main.LIGHT ? 0xFF14161A : 0xFFF2F3F5);
        c.drawText(ttcStr, rect.left + padX + dotR * 2f + 7f * dp,
                rect.centerY() - (pTextBold.ascent() + pTextBold.descent()) * 0.5f, pTextBold);

        // Top street summary or GPS/map fallback pill (ellipsized cleanly without overlap)
        String rawMsg = null;
        boolean isHint = false;
        if (!snap.hasFix) {
            if (!seamlessMode || w >= 260f * dp) {
                rawMsg = seamlessMode ? hintCompactStr : hintStr;
                isHint = true;
            }
        } else if (snap.street != null && snap.street.length() > 0) {
            rawMsg = snap.street;
        }

        if (rawMsg != null && rawMsg.length() > 0) {
            float msgTextSize = (seamlessMode ? 10.5f : 11.5f) * dp;
            float left = 12f * dp;
            float msgTop = seamlessMode ? (topInsetPx + 6f * dp) : (topInsetPx + 8f * dp);
            float availW = seamlessMode ? (w - 24f * dp) : Math.max(48f * dp, (right - pillW) - left - 12f * dp);
            float maxTextW = Math.max(24f * dp, availW - 22f * dp);

            if (!rawMsg.equals(cachedPillSrc) || Math.abs(maxTextW - cachedPillMaxW) > 1f) {
                pillTextPaint.setTextSize(msgTextSize);
                cachedPillSrc = rawMsg;
                cachedPillMaxW = maxTextW;
                cachedPillText = TextUtils.ellipsize(rawMsg, pillTextPaint, maxTextW, TextUtils.TruncateAt.END).toString();
            }

            pTextBold.setTextSize(msgTextSize);
            pTextBold.setTextAlign(Paint.Align.LEFT);
            float mtw = Math.min(maxTextW, pTextBold.measureText(cachedPillText));
            float mPillW = mtw + 22f * dp;
            float mPillH = (seamlessMode ? 22f : 26f) * dp;
            rect.set(left, msgTop, left + mPillW, msgTop + mPillH);
            pFill.setColor(isHint ? (glassMode ? 0x991E293B : 0xD91E293B) : (Main.LIGHT ? 0xD9FFFFFF : 0xCC12141A));
            c.drawRoundRect(rect, mPillH * 0.5f, mPillH * 0.5f, pFill);
            if (isHint) {
                pStroke.setColor(0x6638BDF8);
                pStroke.setStrokeWidth(1f * dp);
                c.drawRoundRect(rect, mPillH * 0.5f, mPillH * 0.5f, pStroke);
                pTextBold.setColor(0xFFE0F2FE);
            } else {
                pTextBold.setColor(Main.LIGHT ? 0xFF14161A : 0xFFF2F3F5);
            }
            float ty = rect.centerY() - (pTextBold.ascent() + pTextBold.descent()) * 0.5f;
            c.drawText(cachedPillText, left + 11f * dp, ty, pTextBold);
        }

        if (seamlessMode && topSpeedMode) {
            float scx = w * 0.5f;
            float scy = Math.max(topInsetPx + 36f * dp, h * 0.21f);
            pTextBold.setTextAlign(Paint.Align.CENTER);
            pTextBold.setTextSize(42f * dp);
            pTextBold.setColor(Main.LIGHT ? 0xFF14161A : 0xFFF5F7FA);
            c.drawText(speedStr, scx, scy, pTextBold);
            pText.setTextAlign(Paint.Align.CENTER);
            pText.setTextSize(12f * dp);
            pText.setColor(Main.LIGHT ? 0xFF64748B : 0xFF94A3B8);
            c.drawText(unitStr, scx, scy + 16f * dp, pText);
            if (fs != null && fs.speedLimitKmh > 0 && limitStr.length() > 0) {
                float rr = 15f * dp;
                float lcx = scx + 48f * dp + rr;
                float lcy = scy - 12f * dp;
                pFill.setColor(0xFFF8F9FA);
                c.drawCircle(lcx, lcy, rr, pFill);
                pStroke.setColor(fs.speedKmh > fs.speedLimitKmh + 2 ? 0xFFFF2D20 : 0xFFE53935);
                pStroke.setStrokeWidth(2.6f * dp);
                c.drawCircle(lcx, lcy, rr - 1.3f * dp, pStroke);
                pTextBold.setTextSize(limitStr.length() >= 3 ? 10f * dp : 12f * dp);
                pTextBold.setColor(0xFF14161A);
                c.drawText(limitStr, lcx, lcy - (pTextBold.ascent() + pTextBold.descent()) * 0.5f, pTextBold);
            }
            pTextBold.setTextAlign(Paint.Align.LEFT);
            pText.setTextSize(10f * dp);
            pText.setTextAlign(Paint.Align.CENTER);
            pText.setColor(Main.LIGHT ? 0x99334155 : 0x88CBD5E1);
            c.drawText(watermarkStr, w * 0.5f, h - 10f * dp, pText);
            pText.setTextAlign(Paint.Align.LEFT);
        } else {
            // Speed bottom-left
            float left = 12f * dp;
            float bot = h - 12f * dp;
            float sH = seamlessMode ? 36f * dp : 42f * dp;
            pTextBold.setTextSize((seamlessMode ? 21f : 19f) * dp);
            float nw = pTextBold.measureText(speedStr);
            pText.setTextSize(10f * dp);
            float uw = pText.measureText(unitStr);
            rect.set(left, bot - sH, left + 22f * dp + nw + 5f * dp + uw, bot);
            if (!seamlessMode) {
                pFill.setColor(Main.LIGHT ? 0xD9FFFFFF : 0xCC12141A);
                c.drawRoundRect(rect, 12f * dp, 12f * dp, pFill);
            }
            pTextBold.setColor(Main.LIGHT ? 0xFF14161A : 0xFFF2F3F5);
            float sy = rect.centerY() - (pTextBold.ascent() + pTextBold.descent()) * 0.5f;
            c.drawText(speedStr, left + (seamlessMode ? 2f * dp : 11f * dp), sy, pTextBold);
            pText.setColor(Main.LIGHT ? 0xFF64748B : 0xFF9CA3AF);
            c.drawText(unitStr, left + (seamlessMode ? 2f * dp : 11f * dp) + nw + 5f * dp, sy, pText);

            if (fs != null && fs.speedLimitKmh > 0 && limitStr.length() > 0) {
                float rr = sH * 0.44f;
                float lcx = rect.right + (seamlessMode ? 0f : 10f * dp) + rr;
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

            pText.setTextSize(10f * dp);
            pText.setTextAlign(Paint.Align.RIGHT);
            pText.setColor(Main.LIGHT ? 0x99334155 : 0x99CBD5E1);
            c.drawText(watermarkStr, w - 12f * dp, h - 10f * dp, pText);
            if (fs != null && fs.thermalPaused && !seamlessMode) {
                pTextBold.setTextSize(10f * dp);
                pTextBold.setTextAlign(Paint.Align.RIGHT);
                pTextBold.setColor(0xFFFF9F0A);
                c.drawText(thermalStr, w - 12f * dp, h - 24f * dp, pTextBold);
                pTextBold.setTextAlign(Paint.Align.LEFT);
            }
            pText.setTextAlign(Paint.Align.LEFT);
        }

        if (fs != null && (fs.fcwLevel == AdasTypes.FCW_CRITICAL || fs.lvdaDeparted)) {
            String msg = fs.fcwLevel == AdasTypes.FCW_CRITICAL ? brakeStr : lvdaStr;
            int bg = fs.fcwLevel == AdasTypes.FCW_CRITICAL ? 0xEBFF2D20 : 0xE610B981;
            pTextBold.setTextSize(13f * dp);
            pTextBold.setTextAlign(Paint.Align.CENTER);
            float bw = Math.min(w - 24f * dp, pTextBold.measureText(msg) + 28f * dp);
            float bh = 28f * dp;
            float bannerTop = topInsetPx + (rawMsg != null ? 36f : 12f) * dp;
            rect.set(w * 0.5f - bw * 0.5f, bannerTop, w * 0.5f + bw * 0.5f, bannerTop + bh);
            pFill.setColor(bg);
            c.drawRoundRect(rect, bh * 0.5f, bh * 0.5f, pFill);
            pTextBold.setColor(0xFFFFFFFF);
            c.drawText(msg, w * 0.5f, rect.centerY() - (pTextBold.ascent() + pTextBold.descent()) * 0.5f, pTextBold);
            pTextBold.setTextAlign(Paint.Align.LEFT);
        }
    }
}
