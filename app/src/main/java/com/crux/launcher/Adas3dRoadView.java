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
import android.os.SystemClock;
import android.view.View;

import java.io.InputStream;
import java.util.Locale;

/**
 * 30 FPS pure-Canvas 3D perspective ADAS road renderer (API 16+ safe, zero allocations in onDraw).
 * Features:
 * - Main.LIGHT / dark sky and ground gradients
 * - Speed-synced scrolling dashed lane splines with curvature
 * - Interpolated tracked objects between vision ticks
 * - Painter's-algorithm sorted 3D cars/SUVs/trucks/buses with dynamic brake taillights
 * - Motorcycle, bicycle, and pedestrian silhouettes with ground corridor halos
 * - Stylized ego vehicle and forward radar sweep
 */
public class Adas3dRoadView extends View {

    private static final int MAX_SLOTS = 16;
    private static final float CAM_H = 1.48f;
    private static final float LANE_HALF_W = 1.85f;
    private static final float Z_MIN = 2.6f;
    private static final float Z_CHASE_OFFSET = 7.5f;
    private static final float Z_MAX = 95f;

    private static final class TrackedSlot {
        boolean active;
        int id;
        int cls;
        float xCur, zCur;
        float xStart, zStart;
        float xTarget, zTarget;
        float relSpeedMps;
        boolean inCorridor;
        float alpha;          // 0..1 fade in/out
        long animStartMs;
        long lastSeenMs;
        boolean seenThisUpdate;
        String distLabel = "";
    }

    private final float dp;
    private boolean mph;
    private boolean running;
    private boolean lastLight;

    private AdasTypes.FrameState state;
    private int topInsetPx;

    // Smooth lane & scroll state
    private float scrollMeters;
    private float curvSmooth;
    private float egoOffsetSmooth;
    private long lastTickMs;
    private float lastSpeedKmh;
    private boolean egoBraking;

    // Interpolation pool
    private final TrackedSlot[] slots = new TrackedSlot[MAX_SLOTS];
    private final int[] sortOrder = new int[MAX_SLOTS];
    private final boolean[] tmpObjMatched = new boolean[32];
    private int activeCount;

    // Pre-formatted HUD strings
    private String speedStr = "0";
    private String unitStr = "km/h";
    private String limitStr = "";
    private String ttcStr = "Clear";
    private String lvdaStr = "Lead vehicle moving";
    private String brakeStr = "BRAKE!";
    private String thermalStr = "Thermal pause";
    private String watermarkStr = "ADAS · Assist Only";

    // Reusable Paints, Paths, Rects (zero allocation in onDraw)
    private boolean seamlessMode, glassMode, topSpeedMode;
    private int stageBgColor = 0xFF0B0E14;
    private final Paint pAsphalt = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pHeadlight = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pCarBmp = new Paint(Paint.FILTER_BITMAP_FLAG | Paint.ANTI_ALIAS_FLAG);
    private final Paint pShadow = new Paint(Paint.FILTER_BITMAP_FLAG | Paint.ANTI_ALIAS_FLAG);
    private Bitmap egoCarBmp, egoShadowBmp;
    private String egoCarColor;
    private int egoCarW, egoCarH;
    private float headCacheBot, headCacheReach;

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
    private final Path pathC = new Path();
    private final RectF rect = new RectF();

    private float vpX, vpY, focalX, focalY;
    private final float[] ptBuf = new float[2];

    private final Runnable frameLoop = new Runnable() {
        @Override
        public void run() {
            if (!running) return;
            invalidate();
            postDelayed(this, 33);
        }
    };

    public Adas3dRoadView(Context context) {
        super(context);
        dp = context.getResources().getDisplayMetrics().density;
        for (int i = 0; i < MAX_SLOTS; i++) slots[i] = new TrackedSlot();

        pStroke.setStyle(Paint.Style.STROKE);
        pStroke.setStrokeCap(Paint.Cap.ROUND);
        pStroke.setStrokeJoin(Paint.Join.ROUND);
        pFill.setStyle(Paint.Style.FILL);
        pText.setTypeface(Typeface.create("sans-serif", Typeface.NORMAL));
        pTextBold.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));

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

    public void refreshTranslations() {
        lvdaStr = I18n.t("Lead vehicle moving");
        brakeStr = I18n.t("BRAKE!");
        thermalStr = I18n.t("Thermal pause");
        watermarkStr = I18n.t("ADAS · Assist Only");
        SharedPreferences prefs = getContext().getSharedPreferences("launcher", Context.MODE_PRIVATE);
        mph = prefs != null && prefs.getBoolean("mph", false);
        unitStr = mph ? "mph" : "km/h";
    }

    public void setTopInsetPx(int px) {
        topInsetPx = px;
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

    public void start() {
        if (running) return;
        running = true;
        lastTickMs = SystemClock.uptimeMillis();
        removeCallbacks(frameLoop);
        post(frameLoop);
    }

    public void stop() {
        running = false;
        removeCallbacks(frameLoop);
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        if (running) {
            removeCallbacks(frameLoop);
            post(frameLoop);
        }
    }

    @Override
    protected void onDetachedFromWindow() {
        removeCallbacks(frameLoop);
        super.onDetachedFromWindow();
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

        // Two-pass interpolation target update (exact track ID first, then nearest compatible unseen slot)
        AdasTypes.DetectedObject[] objs = fs.objects;
        if (objs != null && objs.length > 0) {
            int n = Math.min(objs.length, tmpObjMatched.length);
            for (int i = 0; i < n; i++) tmpObjMatched[i] = false;

            for (int i = 0; i < n; i++) {
                AdasTypes.DetectedObject o = objs[i];
                if (o == null || o.zMeters <= 0.5f || o.zMeters > Z_MAX || o.id <= 0) continue;
                TrackedSlot exact = findExactSlot(o.id);
                if (exact != null) {
                    applyTargetToSlot(exact, o, now);
                    tmpObjMatched[i] = true;
                }
            }
            for (int i = 0; i < n; i++) {
                if (tmpObjMatched[i]) continue;
                AdasTypes.DetectedObject o = objs[i];
                if (o == null || o.zMeters <= 0.5f || o.zMeters > Z_MAX) continue;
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
        // Fallback nearest unseen slot of compatible class when track ID is new or recreated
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
        // Allocate free or oldest unseen slot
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
        rebuildShaders(w, h);
    }

    private void rebuildShaders(int w, int h) {
        if (w <= 0 || h <= 0) return;
        lastLight = Main.LIGHT;
        syncShadowFilter();
        vpX = w * 0.5f;
        vpY = seamlessMode ? (topSpeedMode ? h * 0.42f : glassMode ? h * 0.34f : h * 0.35f) : h * 0.36f;
        focalX = Math.max(w, h) * 0.62f;
        focalY = h * 1.02f;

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
                    new int[]{0xFF9EC5E8, 0xFFD2E5F7, 0xFFEDF4FB},
                    new float[]{0f, 0.65f, 1f}, Shader.TileMode.CLAMP));
            pGround.setShader(new LinearGradient(0, vpY, 0, h,
                    new int[]{0xFFCFD6DF, 0xFFB8C2CE, 0xFF9BA6B5},
                    new float[]{0f, 0.35f, 1f}, Shader.TileMode.CLAMP));
            pHorizon.setShader(new LinearGradient(0, vpY - 12f * dp, 0, vpY + 18f * dp,
                    new int[]{0x00FFFFFF, 0x88FFFFFF, 0x00CFD6DF},
                    new float[]{0f, 0.5f, 1f}, Shader.TileMode.CLAMP));
        } else {
            pSky.setShader(new LinearGradient(0, 0, 0, vpY + 6f * dp,
                    new int[]{0xFF06080E, 0xFF0E1626, 0xFF162238},
                    new float[]{0f, 0.65f, 1f}, Shader.TileMode.CLAMP));
            pGround.setShader(new LinearGradient(0, vpY, 0, h,
                    new int[]{0xFF10151F, 0xFF0C1018, 0xFF080A0F},
                    new float[]{0f, 0.35f, 1f}, Shader.TileMode.CLAMP));
            pHorizon.setShader(new LinearGradient(0, vpY - 10f * dp, 0, vpY + 18f * dp,
                    new int[]{0x00162238, 0x5538BDF8, 0x0010151F},
                    new float[]{0f, 0.5f, 1f}, Shader.TileMode.CLAMP));
        }

        pRadar.setShader(new LinearGradient(0, h * 0.85f, 0, vpY + h * 0.08f,
                new int[]{Aurora.a(Main.RED, 0.28f), 0x2238BDF8, 0x0038BDF8},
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
        float speedKmh = fs != null ? fs.speedKmh : 0f;
        float speedMps = Math.max(0f, speedKmh / 3.6f);
        scrollMeters = (scrollMeters + speedMps * dt) % 12f;

        // Smooth lane curvature and ego lateral offset
        float targetCurv = (fs != null && fs.lane != null && fs.lane.valid) ? fs.lane.curvature : 0f;
        curvSmooth += (targetCurv - curvSmooth) * Math.min(1f, dt * 6f);

        float targetOff = 0f;
        if (fs != null && fs.lane != null && fs.lane.valid) {
            float laneMidBot = (fs.lane.leftBotX + fs.lane.rightBotX) * 0.5f;
            targetOff = Math.max(-0.9f, Math.min(0.9f, (0.5f - laneMidBot) * 3.5f));
        }
        egoOffsetSmooth += (targetOff - egoOffsetSmooth) * Math.min(1f, dt * 6f);

        // 1. Sky & Ground
        c.drawRect(0, 0, w, vpY + 2f, pSky);
        c.drawRect(0, vpY, w, h, pGround);
        c.drawRect(0, vpY - 12f * dp, w, vpY + 18f * dp, pHorizon);

        // 2. Road surface + 3-lane markings + LDW glow
        drawRoadSurface(c, w, h, fs, now);

        // 3. Forward radar sweep
        drawRadarSweep(c, w, h, now);

        // 4. Interpolate & Painter-sort tracked objects (far -> near)
        updateAndSortSlots(now, dt);
        for (int i = 0; i < activeCount; i++) {
            TrackedSlot s = slots[sortOrder[i]];
            drawTrackedObject(c, s, fs);
        }

        // 5. Stylized Ego Vehicle at bottom center
        drawEgoVehicle(c, w, h, fs);

        // 6. Critical FCW edge vignette
        if (fs != null && fs.fcwLevel == AdasTypes.FCW_CRITICAL) {
            float pulse = 0.5f + 0.5f * (float) Math.sin(now * 0.015);
            pVig.setStyle(Paint.Style.STROKE);
            pVig.setStrokeWidth(16f * dp);
            pVig.setColor(((int) (130 + 110 * pulse) << 24) | 0xFF2D20);
            c.drawRect(0, 0, w, h, pVig);
        }

        // 7. Compact HUD readouts (TTC pill, speed, LVDA/Brake banner, watermark)
        drawHudReadouts(c, w, h, fs);
    }

    private void project(float xM, float yM, float zM, float[] out) {
        float z = Math.max(1.2f, zM);
        float curve = curvSmooth * z * z * 0.0045f;
        float x = xM + curve + egoOffsetSmooth * Math.max(0f, 1f - z / 40f);
        out[0] = vpX + (x / z) * focalX;
        out[1] = vpY + ((CAM_H - yM) / z) * focalY;
    }

    private void drawRoadSurface(Canvas c, int w, int h, AdasTypes.FrameState fs, long now) {
        boolean light = Main.LIGHT;
        float roadHalf = LANE_HALF_W * 3.0f; // 3 lanes total width

        // Asphalt surface polygon (segmented for smooth curvature)
        pathA.rewind();
        pathB.rewind();
        int segs = 12;
        for (int i = 0; i <= segs; i++) {
            float t = i / (float) segs;
            float z = Z_MIN + t * t * (Z_MAX - Z_MIN);
            project(-roadHalf, 0f, z, ptBuf);
            float lx = ptBuf[0], ly = ptBuf[1];
            project(roadHalf, 0f, z, ptBuf);
            float rx = ptBuf[0], ry = ptBuf[1];
            if (i == 0) {
                pathA.moveTo(lx, ly);
                pathB.moveTo(rx, ry);
            } else {
                pathA.lineTo(lx, ly);
                pathB.lineTo(rx, ry);
            }
        }
        // Build closed road polygon from near-left -> far-left -> far-right -> near-right
        pathC.rewind();
        for (int i = 0; i <= segs; i++) {
            float t = i / (float) segs;
            float z = Z_MIN + t * t * (Z_MAX - Z_MIN);
            project(-roadHalf, 0f, z, ptBuf);
            if (i == 0) pathC.moveTo(ptBuf[0], ptBuf[1]);
            else pathC.lineTo(ptBuf[0], ptBuf[1]);
        }
        for (int i = segs; i >= 0; i--) {
            float t = i / (float) segs;
            float z = Z_MIN + t * t * (Z_MAX - Z_MIN);
            project(roadHalf, 0f, z, ptBuf);
            pathC.lineTo(ptBuf[0], ptBuf[1]);
        }
        pathC.close();

        if (seamlessMode) {
            c.drawPath(pathC, pAsphalt);
        } else {
            pFill.setColor(light ? 0xFF4B5563 : 0xFF1A1F2B);
            c.drawPath(pathC, pFill);
        }

        // Ego lane corridor highlight
        pathC.rewind();
        for (int i = 0; i <= segs; i++) {
            float t = i / (float) segs;
            float z = Z_MIN + t * t * (48f - Z_MIN);
            project(-LANE_HALF_W, 0f, z, ptBuf);
            if (i == 0) pathC.moveTo(ptBuf[0], ptBuf[1]);
            else pathC.lineTo(ptBuf[0], ptBuf[1]);
        }
        for (int i = segs; i >= 0; i--) {
            float t = i / (float) segs;
            float z = Z_MIN + t * t * (48f - Z_MIN);
            project(LANE_HALF_W, 0f, z, ptBuf);
            pathC.lineTo(ptBuf[0], ptBuf[1]);
        }
        pathC.close();

        int ldw = fs != null ? fs.ldwSide : AdasTypes.LDW_NONE;
        if (ldw != AdasTypes.LDW_NONE) {
            float pulse = 0.5f + 0.5f * (float) Math.sin(now * 0.015);
            pFill.setColor(((int) (30 + 45 * pulse) << 24) | 0xFF5722);
        } else {
            pFill.setColor(light ? 0x2210B981 : 0x1A34D399);
        }
        c.drawPath(pathC, pFill);

        // Outer road shoulder lines
        pStroke.setColor(light ? 0xAAE5E7EB : 0x6694A3B8);
        pStroke.setStrokeWidth(2.0f * dp);
        c.drawPath(pathA, pStroke);
        c.drawPath(pathB, pStroke);

        // Ego lane dashed lines (left = -LANE_HALF_W, right = +LANE_HALF_W)
        float dashPeriod = 12f; // 4.5m dash + 7.5m gap
        float dashLen = 4.5f;
        for (int side = -1; side <= 1; side += 2) {
            float laneX = side * LANE_HALF_W;
            boolean alertSide = (side == -1 && ldw == AdasTypes.LDW_LEFT) || (side == 1 && ldw == AdasTypes.LDW_RIGHT);
            int dashColor = alertSide ? 0xFFFF453A : (light ? 0xEEFFFFFF : 0xCC34D399);

            for (float zBase = -scrollMeters; zBase < Z_MAX; zBase += dashPeriod) {
                float z0 = Math.max(Z_MIN, zBase);
                float z1 = Math.min(Z_MAX, zBase + dashLen);
                if (z1 <= z0) continue;

                project(laneX, 0f, z0, ptBuf);
                float x0 = ptBuf[0], y0 = ptBuf[1];
                project(laneX, 0f, z1, ptBuf);
                float x1 = ptBuf[0], y1 = ptBuf[1];

                float perspW = Math.max(1.2f * dp, (10f / Math.max(3f, z0)) * 2.2f * dp);
                pStroke.setColor(dashColor);
                pStroke.setStrokeWidth(alertSide ? perspW * 1.4f : perspW);
                c.drawLine(x0, y0, x1, y1, pStroke);
            }
        }
    }

    private void drawRadarSweep(Canvas c, int w, int h, long now) {
        float phase = (now % 2000L) / 2000f;
        float zReach = 10f + phase * 18f;

        pathA.rewind();
        project(-0.45f, 0.05f, 3.6f, ptBuf);
        pathA.moveTo(ptBuf[0], ptBuf[1]);
        project(-LANE_HALF_W * 1.05f, 0.05f, zReach, ptBuf);
        pathA.lineTo(ptBuf[0], ptBuf[1]);
        project(LANE_HALF_W * 1.05f, 0.05f, zReach, ptBuf);
        pathA.lineTo(ptBuf[0], ptBuf[1]);
        project(0.45f, 0.05f, 3.6f, ptBuf);
        pathA.lineTo(ptBuf[0], ptBuf[1]);
        pathA.close();

        int alpha = (int) ((1f - phase) * 90f);
        pRadar.setAlpha(alpha);
        c.drawPath(pathA, pRadar);
    }

    private void updateAndSortSlots(long now, float dt) {
        activeCount = 0;
        for (int i = 0; i < MAX_SLOTS; i++) {
            TrackedSlot s = slots[i];
            if (!s.active) continue;

            long age = now - s.lastSeenMs;
            if (age > 1400L) {
                s.alpha -= dt * 2.2f;
                if (s.alpha <= 0f) {
                    s.active = false;
                    continue;
                }
            } else {
                s.alpha = Math.min(1f, s.alpha + dt * 6f);
            }

            float t = Math.min(1f, Math.max(0f, (now - s.animStartMs) / 180f));
            // Smoothstep interpolation
            t = t * t * (3f - 2f * t);
            s.xCur = s.xStart + (s.xTarget - s.xStart) * t;
            s.zCur = s.zStart + (s.zTarget - s.zStart) * t;

            sortOrder[activeCount++] = i;
        }

        // Insertion sort far-to-near (Painter's algorithm)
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
        float z = Math.max(Z_MIN + 0.5f, s.zCur) + Z_CHASE_OFFSET;
        int a255 = Math.max(0, Math.min(255, (int) (s.alpha * 255f)));

        if (s.cls == AdasTypes.CLS_PERSON) {
            drawPedestrian3D(c, x, z, s.inCorridor, a255, s.distLabel);
        } else if (s.cls == AdasTypes.CLS_BICYCLE || s.cls == AdasTypes.CLS_MOTORCYCLE) {
            drawTwoWheeler3D(c, x, z, s.cls == AdasTypes.CLS_MOTORCYCLE, s.inCorridor, a255, s.distLabel);
        } else {
            boolean braking = s.relSpeedMps < -1.0f || (s.inCorridor && fs != null && fs.fcwLevel > 0);
            drawVehicle3D(c, x, z, s.cls, s.inCorridor, braking, a255, s.distLabel, fs != null ? fs.fcwLevel : 0);
        }
    }

    private void drawVehicle3D(Canvas c, float x, float z, int cls, boolean inCorridor, boolean braking, int a255, String distLabel, int fcw) {
        float halfW = (cls == AdasTypes.CLS_TRUCK || cls == AdasTypes.CLS_BUS) ? 0.96f : 0.74f;
        float len = (cls == AdasTypes.CLS_TRUCK || cls == AdasTypes.CLS_BUS) ? 3.8f : 2.4f;
        float bodyH = cls == AdasTypes.CLS_BUS ? 2.15f : cls == AdasTypes.CLS_TRUCK ? 2.00f : 0.74f;
        float roofH = (cls == AdasTypes.CLS_TRUCK || cls == AdasTypes.CLS_BUS) ? bodyH + 0.14f : 1.24f;

        // Ground shadow
        project(x - halfW * 1.1f, 0f, z, ptBuf);
        float shL = ptBuf[0], shY = ptBuf[1];
        project(x + halfW * 1.1f, 0f, z, ptBuf);
        float shR = ptBuf[0];
        float shH = Math.max(3f * dp, (shR - shL) * 0.18f);
        rect.set(shL, shY - shH * 0.4f, shR, shY + shH * 0.6f);
        pFill.setColor(((a255 * 110 / 255) << 24));
        c.drawOval(rect, pFill);

        // Corridor highlight ring if in corridor
        if (inCorridor) {
            int ringCol = fcw == AdasTypes.FCW_CRITICAL ? 0xFF3B30 : (fcw == AdasTypes.FCW_WARN ? 0xFF9F0A : 0x34D399);
            pStroke.setColor(((a255 * 180 / 255) << 24) | ringCol);
            pStroke.setStrokeWidth(Math.max(1.5f * dp, (shR - shL) * 0.045f));
            rect.inset(-3f * dp, -1.5f * dp);
            c.drawOval(rect, pStroke);
        }

        // Front & rear corners
        float zF = z + len * 0.65f;
        project(x - halfW, 0f, z, ptBuf); float blX = ptBuf[0], blY = ptBuf[1];
        project(x + halfW, 0f, z, ptBuf); float brX = ptBuf[0], brY = ptBuf[1];
        project(x - halfW, bodyH, z, ptBuf); float tlX = ptBuf[0], tlY = ptBuf[1];
        project(x + halfW, bodyH, z, ptBuf); float trX = ptBuf[0], trY = ptBuf[1];

        project(x - halfW, bodyH, zF, ptBuf); float ftlX = ptBuf[0], ftlY = ptBuf[1];
        project(x + halfW, bodyH, zF, ptBuf); float ftrX = ptBuf[0], ftrY = ptBuf[1];
        project(x - halfW, 0f, zF, ptBuf); float fblX = ptBuf[0], fblY = ptBuf[1];
        project(x + halfW, 0f, zF, ptBuf); float fbrX = ptBuf[0], fbrY = ptBuf[1];

        int bodyColor = cls == AdasTypes.CLS_TRUCK ? 0x64748B : cls == AdasTypes.CLS_BUS ? 0xD97706 : 0x3B82F6;
        int sideColor = cls == AdasTypes.CLS_TRUCK ? 0x475569 : cls == AdasTypes.CLS_BUS ? 0xB45309 : 0x2563EB;
        int roofColor = cls == AdasTypes.CLS_TRUCK ? 0x94A3B8 : cls == AdasTypes.CLS_BUS ? 0xF59E0B : 0x60A5FA;

        // Visible side face (left or right depending on ego-relative X)
        if (x > 0.25f) {
            pathA.rewind();
            pathA.moveTo(blX, blY); pathA.lineTo(fblX, fblY); pathA.lineTo(ftlX, ftlY); pathA.lineTo(tlX, tlY); pathA.close();
            pFill.setColor((a255 << 24) | sideColor);
            c.drawPath(pathA, pFill);
        } else if (x < -0.25f) {
            pathA.rewind();
            pathA.moveTo(brX, brY); pathA.lineTo(fbrX, fbrY); pathA.lineTo(ftrX, ftrY); pathA.lineTo(trX, trY); pathA.close();
            pFill.setColor((a255 << 24) | sideColor);
            c.drawPath(pathA, pFill);
        }

        // Top deck / hood
        pathA.rewind();
        pathA.moveTo(tlX, tlY); pathA.lineTo(trX, trY); pathA.lineTo(ftrX, ftrY); pathA.lineTo(ftlX, ftlY); pathA.close();
        pFill.setColor((a255 << 24) | roofColor);
        c.drawPath(pathA, pFill);

        // Rear face
        float bw = brX - blX;
        float bh = blY - tlY;
        rect.set(tlX, tlY, brX, blY);
        pFill.setColor((a255 << 24) | bodyColor);
        float cr = Math.max(2f * dp, bw * 0.08f);
        c.drawRoundRect(rect, cr, cr, pFill);

        // Cabin / rear window for passenger cars
        if (cls == AdasTypes.CLS_CAR) {
            float insetW = halfW * 0.72f;
            project(x - insetW, roofH, z + 0.45f, ptBuf); float rlx = ptBuf[0], rly = ptBuf[1];
            project(x + insetW, roofH, z + 0.45f, ptBuf); float rrx = ptBuf[0], rry = ptBuf[1];
            project(x - insetW, roofH, zF - 0.55f, ptBuf); float frlx = ptBuf[0], frly = ptBuf[1];
            project(x + insetW, roofH, zF - 0.55f, ptBuf); float frrx = ptBuf[0], frry = ptBuf[1];

            // Rear windshield
            pathA.rewind();
            pathA.moveTo(tlX + bw * 0.12f, tlY);
            pathA.lineTo(trX - bw * 0.12f, trY);
            pathA.lineTo(rrx, rry);
            pathA.lineTo(rlx, rly);
            pathA.close();
            pFill.setColor(((a255 * 215 / 255) << 24) | 0x0F172A);
            c.drawPath(pathA, pFill);

            // Roof
            pathA.rewind();
            pathA.moveTo(rlx, rly); pathA.lineTo(rrx, rry); pathA.lineTo(frrx, frry); pathA.lineTo(frlx, frly); pathA.close();
            pFill.setColor((a255 << 24) | roofColor);
            c.drawPath(pathA, pFill);
        }

        // Dynamic brake taillights
        float lightW = Math.max(3f * dp, bw * 0.18f);
        float lightH = Math.max(2f * dp, bh * 0.18f);
        float lightY = tlY + bh * 0.25f;

        if (braking) {
            float glowR = Math.min(12f * dp, lightW * 0.65f);
            pFill.setColor(((a255 * 110 / 255) << 24) | 0xFF2D20);
            c.drawCircle(tlX + bw * 0.06f + lightW * 0.5f, lightY + lightH * 0.5f, glowR, pFill);
            c.drawCircle(trX - bw * 0.06f - lightW * 0.5f, lightY + lightH * 0.5f, glowR, pFill);
        }
        pFill.setColor((a255 << 24) | (braking ? 0xFF3B30 : 0x991B1B));
        rect.set(tlX + bw * 0.06f, lightY, tlX + bw * 0.06f + lightW, lightY + lightH);
        c.drawRoundRect(rect, 2f * dp, 2f * dp, pFill);
        rect.set(trX - bw * 0.06f - lightW, lightY, trX - bw * 0.06f, lightY + lightH);
        c.drawRoundRect(rect, 2f * dp, 2f * dp, pFill);

        // Distance label above vehicle
        if (distLabel != null && distLabel.length() > 0 && bw > 14f * dp) {
            pTextBold.setTextAlign(Paint.Align.CENTER);
            pTextBold.setTextSize(Math.max(9.5f * dp, Math.min(12.5f * dp, bw * 0.22f)));
            pTextBold.setColor((a255 << 24) | (Main.LIGHT ? 0x1E293B : 0xF1F5F9));
            c.drawText(distLabel, (tlX + trX) * 0.5f, (cls == AdasTypes.CLS_CAR ? tlY - bh * 0.65f : tlY) - 5f * dp, pTextBold);
            pTextBold.setTextAlign(Paint.Align.LEFT);
        }
    }

    private void drawTwoWheeler3D(Canvas c, float x, float z, boolean moto, boolean inCorridor, int a255, String distLabel) {
        project(x, 0f, z, ptBuf);
        float gx = ptBuf[0], gy = ptBuf[1];
        project(x, 1.45f, z, ptBuf);
        float topY = ptBuf[1];
        float hPx = Math.max(14f * dp, gy - topY);
        float r = Math.max(4f * dp, hPx * 0.22f);

        // Corridor halo
        if (inCorridor || z < 24f) {
            rect.set(gx - r * 2.2f, gy - r * 0.6f, gx + r * 2.2f, gy + r * 0.6f);
            pStroke.setColor(((a255 * 200 / 255) << 24) | (inCorridor ? 0xFF9F0A : 0x2DD4BF));
            pStroke.setStrokeWidth(2f * dp);
            c.drawOval(rect, pStroke);
        }

        // Rear wheel
        pFill.setColor((a255 << 24) | 0x1E293B);
        c.drawCircle(gx, gy - r * 0.8f, r * 0.75f, pFill);

        // Rider torso
        pFill.setColor((a255 << 24) | (moto ? 0x14B8A6 : 0xF97316));
        rect.set(gx - r * 0.75f, gy - hPx * 0.78f, gx + r * 0.75f, gy - hPx * 0.28f);
        c.drawRoundRect(rect, r * 0.4f, r * 0.4f, pFill);

        // Helmet / head
        pFill.setColor((a255 << 24) | 0xE2E8F0);
        c.drawCircle(gx, gy - hPx * 0.88f, r * 0.52f, pFill);

        if (distLabel != null && distLabel.length() > 0) {
            pTextBold.setTextAlign(Paint.Align.CENTER);
            pTextBold.setTextSize(10f * dp);
            pTextBold.setColor((a255 << 24) | (Main.LIGHT ? 0x1E293B : 0xF1F5F9));
            c.drawText(distLabel, gx, topY - 4f * dp, pTextBold);
            pTextBold.setTextAlign(Paint.Align.LEFT);
        }
    }

    private void drawPedestrian3D(Canvas c, float x, float z, boolean inCorridor, int a255, String distLabel) {
        project(x, 0f, z, ptBuf);
        float gx = ptBuf[0], gy = ptBuf[1];
        project(x, 1.72f, z, ptBuf);
        float topY = ptBuf[1];
        float hPx = Math.max(16f * dp, gy - topY);
        float wPx = hPx * 0.34f;

        // Ground corridor halo
        rect.set(gx - wPx * 1.4f, gy - wPx * 0.45f, gx + wPx * 1.4f, gy + wPx * 0.45f);
        pStroke.setColor(((a255 * 220 / 255) << 24) | (inCorridor ? 0xFF375F : 0xF472B6));
        pStroke.setStrokeWidth(2.2f * dp);
        c.drawOval(rect, pStroke);

        // Legs
        pStroke.setColor((a255 << 24) | 0xE2E8F0);
        pStroke.setStrokeWidth(Math.max(2f * dp, wPx * 0.22f));
        c.drawLine(gx - wPx * 0.22f, gy - hPx * 0.40f, gx - wPx * 0.32f, gy, pStroke);
        c.drawLine(gx + wPx * 0.22f, gy - hPx * 0.40f, gx + wPx * 0.32f, gy, pStroke);

        // Torso
        pFill.setColor((a255 << 24) | (inCorridor ? 0xFF375F : 0xF472B6));
        rect.set(gx - wPx * 0.46f, gy - hPx * 0.78f, gx + wPx * 0.46f, gy - hPx * 0.38f);
        c.drawRoundRect(rect, wPx * 0.25f, wPx * 0.25f, pFill);

        // Head
        pFill.setColor((a255 << 24) | 0xFDE68A);
        c.drawCircle(gx, gy - hPx * 0.89f, wPx * 0.36f, pFill);

        if (distLabel != null && distLabel.length() > 0) {
            pTextBold.setTextAlign(Paint.Align.CENTER);
            pTextBold.setTextSize(10f * dp);
            pTextBold.setColor((a255 << 24) | (inCorridor ? 0xFF375F : 0xF472B6));
            c.drawText(distLabel, gx, topY - 4f * dp, pTextBold);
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

    private void drawEgoVehicle(Canvas c, int w, int h, AdasTypes.FrameState fs) {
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
            // Warm headlight beam cones sweeping forward into the lane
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

            // Soft red taillight glow at rear corners
            pFill.setColor(egoBraking ? 0xCCFF2D20 : 0x62FF2D20);
            float tlY = bot - ch * 0.07f;
            float tlR = Math.max(8f * dp, cw * 0.16f);
            c.drawCircle(left + cw * 0.24f, tlY, tlR, pFill);
            c.drawCircle(right - cw * 0.24f, tlY, tlR, pFill);

            // Carbono car assets point downward; rotate 180 deg so hood & headlights face forward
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
        float carW = Math.min(w * 0.22f, 96f * dp);
        float carH = Math.min(h * 0.14f, 54f * dp);
        float halfW = carW * 0.5f;

        // Shadow
        rect.set(cx - halfW * 1.12f, bot - carH * 0.28f, cx + halfW * 1.12f, bot + 4f * dp);
        pFill.setColor(0x66000000);
        c.drawOval(rect, pFill);

        // Body silhouette (trapezoid tapering forward)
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

        // Rear windshield
        pathA.rewind();
        pathA.moveTo(cx - halfW * 0.74f, bot - carH * 0.34f);
        pathA.lineTo(cx - halfW * 0.62f, bot - carH * 0.72f);
        pathA.lineTo(cx + halfW * 0.62f, bot - carH * 0.72f);
        pathA.lineTo(cx + halfW * 0.74f, bot - carH * 0.34f);
        pathA.close();
        pFill.setColor(0xFF0F172A);
        c.drawPath(pathA, pFill);

        // Ego brake / tail lights
        pFill.setColor(egoBraking ? 0xFFFF3B30 : Aurora.a(Main.RED, 0.85f));
        rect.set(cx - halfW * 0.88f, bot - carH * 0.24f, cx - halfW * 0.52f, bot - carH * 0.14f);
        c.drawRoundRect(rect, 2f * dp, 2f * dp, pFill);
        rect.set(cx + halfW * 0.52f, bot - carH * 0.24f, cx + halfW * 0.88f, bot - carH * 0.14f);
        c.drawRoundRect(rect, 2f * dp, 2f * dp, pFill);
    }

    private void drawHudReadouts(Canvas c, int w, int h, AdasTypes.FrameState fs) {
        // Top-right TTC & distance pill
        pTextBold.setTextSize(seamlessMode ? 11f * dp : 12f * dp);
        pTextBold.setTextAlign(Paint.Align.LEFT);
        float tw = pTextBold.measureText(ttcStr);
        float dotR = 4f * dp;
        float padX = (seamlessMode ? 9f : 11f) * dp;
        float pillW = tw + padX * 2f + dotR * 2f + 6f * dp;
        float pillH = (seamlessMode ? 24f : 28f) * dp;
        float right = w - (seamlessMode ? 36f : 12f) * dp;
        float top = seamlessMode ? 11f * dp : topInsetPx + 8f * dp;
        rect.set(right - pillW, top, right, top + pillH);

        pFill.setColor(Main.LIGHT ? (glassMode ? 0x99FFFFFF : 0xD9FFFFFF) : (glassMode ? 0x6B0F172A : 0xCC12141A));
        c.drawRoundRect(rect, pillH * 0.5f, pillH * 0.5f, pFill);
        int fcw = fs != null ? fs.fcwLevel : 0;
        int dotCol = fcw == AdasTypes.FCW_CRITICAL ? 0xFFFF3B30
                : fcw == AdasTypes.FCW_WARN ? 0xFFFF9F0A : 0xFF30D158;
        pFill.setColor(dotCol);
        c.drawCircle(rect.left + padX + dotR, rect.centerY(), dotR, pFill);
        pTextBold.setColor(Main.LIGHT ? 0xFF14161A : 0xFFF2F3F5);
        float ty = rect.centerY() - (pTextBold.ascent() + pTextBold.descent()) * 0.5f;
        c.drawText(ttcStr, rect.left + padX + dotR * 2f + 6f * dp, ty, pTextBold);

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
            // Speed + limit bottom-left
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

            // Watermark & thermal pause indicator
            pText.setTextSize(10f * dp);
            pText.setTextAlign(Paint.Align.RIGHT);
            pText.setColor(Main.LIGHT ? 0x99334155 : 0x88CBD5E1);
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

        // Alert banner
        if (fs != null && (fs.fcwLevel == AdasTypes.FCW_CRITICAL || fs.lvdaDeparted)) {
            String msg = fs.fcwLevel == AdasTypes.FCW_CRITICAL ? brakeStr : lvdaStr;
            int bg = fs.fcwLevel == AdasTypes.FCW_CRITICAL ? 0xEBFF2D20 : 0xE610B981;
            pTextBold.setTextSize(13f * dp);
            pTextBold.setTextAlign(Paint.Align.CENTER);
            float bw = Math.min(w - 24f * dp, pTextBold.measureText(msg) + 28f * dp);
            float bh = 28f * dp;
            rect.set(w * 0.5f - bw * 0.5f, topInsetPx + 12f * dp, w * 0.5f + bw * 0.5f, topInsetPx + 12f * dp + bh);
            pFill.setColor(bg);
            c.drawRoundRect(rect, bh * 0.5f, bh * 0.5f, pFill);
            pTextBold.setColor(0xFFFFFFFF);
            c.drawText(msg, w * 0.5f, rect.centerY() - (pTextBold.ascent() + pTextBold.descent()) * 0.5f, pTextBold);
            pTextBold.setTextAlign(Paint.Align.LEFT);
        }
    }
}
