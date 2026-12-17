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
import android.os.SystemClock;
import android.view.MotionEvent;
import android.view.View;

import java.util.Locale;

/**
 * Zero-allocation Canvas HUD overlay for Camera Mode.
 * Renders lane corridor polygon (with pulsing LDW alert), corner-bracketed
 * class-colored bounding boxes, TTC/distance pill, speed + speed-limit sign,
 * LVDA departure banner, one-tap auto-horizon suggestion, watermark, and
 * critical FCW edge vignette.
 */
public class AdasHudOverlay extends View {

    public interface OnHorizonAcceptListener {
        void onAcceptHorizon(float suggestedHorizonY);
    }

    private static final int MAX_BOXES = 16;

    private final float dp;
    private boolean mph;

    private AdasTypes.FrameState state;
    private AdasTypes.Calibration cal = new AdasTypes.Calibration(0.44f, 0.86f, 0.50f, 120);
    private int topInsetPx;
    private boolean seamlessMode, glassMode;
    private float contentLeft, contentTop, contentW, contentH;
    private OnHorizonAcceptListener horizonListener;
    private float dismissedHorizonY = Float.NaN;

    // Pre-formatted strings (updated only in setFrameState, never in onDraw)
    private final String[] boxBadges = new String[MAX_BOXES];
    private final int[] boxColors = new int[MAX_BOXES];
    private String pillText = "";
    private String speedNumStr = "0";
    private String speedUnitStr = "km/h";
    private String limitStr = "";
    private String lvdaStr = "Lead vehicle moving";
    private String horizonStr = "Horizon drift · Tap to calibrate";
    private String watermarkStr = "ADAS · Assist Only";
    private String brakeStr = "BRAKE!";
    private String thermalStr = "Thermal pause";
    private String noteStr = "";

    // Reusable drawing primitives (zero allocation in onDraw)
    private final Paint pFill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pStroke = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pText = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pTextBold = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pVigTop = new Paint();
    private final Paint pVigBot = new Paint();
    private final Paint pVigLeft = new Paint();
    private final Paint pVigRight = new Paint();

    private final Path lanePath = new Path();
    private final Path leftEdgePath = new Path();
    private final Path rightEdgePath = new Path();
    private final RectF rect = new RectF();
    private final RectF horizonBannerRect = new RectF();
    private boolean horizonBannerVisible;

    private float vigThick;

    public AdasHudOverlay(Context context) {
        super(context);
        dp = context.getResources().getDisplayMetrics().density;
        SharedPreferences prefs = context.getSharedPreferences("launcher", Context.MODE_PRIVATE);
        mph = prefs != null && prefs.getBoolean("mph", false);
        speedUnitStr = mph ? "mph" : "km/h";

        pFill.setStyle(Paint.Style.FILL);
        pStroke.setStyle(Paint.Style.STROKE);
        pStroke.setStrokeCap(Paint.Cap.ROUND);
        pStroke.setStrokeJoin(Paint.Join.ROUND);

        pText.setTypeface(Typeface.create("sans-serif", Typeface.NORMAL));
        pTextBold.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));

        refreshTranslations();
        pillText = I18n.t("Clear");
    }

    public void refreshTranslations() {
        lvdaStr = I18n.t("Lead vehicle moving");
        horizonStr = I18n.t("Horizon drift · Tap to calibrate");
        watermarkStr = I18n.t("ADAS · Assist Only");
        brakeStr = I18n.t("BRAKE!");
        thermalStr = I18n.t("Thermal pause");
        SharedPreferences prefs = getContext().getSharedPreferences("launcher", Context.MODE_PRIVATE);
        mph = prefs != null && prefs.getBoolean("mph", false);
        speedUnitStr = mph ? "mph" : "km/h";
    }

    public void setTopInsetPx(int px) {
        if (topInsetPx != px) {
            topInsetPx = px;
            invalidate();
        }
    }

    public void setVisualStyle(boolean seamless, boolean glass) {
        if (seamlessMode == seamless && glassMode == glass) return;
        seamlessMode = seamless;
        glassMode = glass;
        invalidate();
    }

    public void setContentRect(float left, float top, float width, float height) {
        if (Math.abs(contentLeft - left) > 0.5f
                || Math.abs(contentTop - top) > 0.5f
                || Math.abs(contentW - width) > 0.5f
                || Math.abs(contentH - height) > 0.5f) {
            contentLeft = left;
            contentTop = top;
            contentW = width;
            contentH = height;
            postInvalidate();
        }
    }

    private float mapX(float nx) {
        float cw = contentW > 0f ? contentW : getWidth();
        float cl = contentW > 0f ? contentLeft : 0f;
        return cl + nx * cw;
    }

    private float mapY(float ny) {
        float ch = contentH > 0f ? contentH : getHeight();
        float ct = contentH > 0f ? contentTop : 0f;
        return ct + ny * ch;
    }

    public void setCalibration(AdasTypes.Calibration calibration) {
        if (calibration != null) {
            this.cal = calibration;
            invalidate();
        }
    }

    public void setOnHorizonAcceptListener(OnHorizonAcceptListener l) {
        this.horizonListener = l;
    }

    public void setFrameState(AdasTypes.FrameState fs) {
        this.state = fs;
        if (fs == null) {
            pillText = I18n.t("Clear");
            invalidate();
            return;
        }

        // Pre-format speed & limit
        float dispSpd = mph ? (fs.speedKmh * 0.621371f) : fs.speedKmh;
        speedNumStr = String.valueOf(Math.max(0, Math.round(dispSpd)));
        if (fs.speedLimitKmh > 0) {
            int dispLim = mph ? Math.round(fs.speedLimitKmh * 0.621371f) : fs.speedLimitKmh;
            limitStr = String.valueOf(dispLim);
        } else {
            limitStr = "";
        }

        // Pre-format lead TTC & distance pill with AI/CV mode tag
        String modeTag = seamlessMode ? "" : (fs.tier2Active ? "AI · " : "CV · ");
        if (!Float.isNaN(fs.leadDistM) && fs.leadDistM > 0f && fs.leadDistM < 250f) {
            if (!Float.isNaN(fs.leadTtcS) && fs.leadTtcS > 0f && fs.leadTtcS < 30f) {
                pillText = modeTag + String.format(Locale.US, "%.1f m · TTC %.1f s", fs.leadDistM, fs.leadTtcS);
            } else {
                pillText = modeTag + String.format(Locale.US, "%.1f m", fs.leadDistM);
            }
        } else {
            pillText = modeTag + I18n.t("Clear");
        }

        noteStr = fs.statusNote != null ? fs.statusNote : "";

        // Pre-format object badges & colors
        AdasTypes.DetectedObject[] objs = fs.objects;
        if (objs != null) {
            int n = Math.min(objs.length, MAX_BOXES);
            for (int i = 0; i < n; i++) {
                AdasTypes.DetectedObject o = objs[i];
                if (o == null) {
                    boxBadges[i] = null;
                    continue;
                }
                boxColors[i] = colorForObject(o, fs.fcwLevel);
                String tag = tagForClass(o.cls);
                if (o.zMeters > 0.5f && o.zMeters < 200f) {
                    if (o.zMeters < 10f) {
                        boxBadges[i] = String.format(Locale.US, "%s %.1fm", tag, o.zMeters);
                    } else {
                        boxBadges[i] = tag + " " + Math.round(o.zMeters) + "m";
                    }
                } else {
                    boxBadges[i] = tag;
                }
            }
        }
        invalidate();
    }

    private static String tagForClass(int cls) {
        switch (cls) {
            case AdasTypes.CLS_TRUCK: return "TRK";
            case AdasTypes.CLS_BUS: return "BUS";
            case AdasTypes.CLS_MOTORCYCLE: return "MOTO";
            case AdasTypes.CLS_BICYCLE: return "BIKE";
            case AdasTypes.CLS_PERSON: return "PED";
            case AdasTypes.CLS_CAR:
            default: return "CAR";
        }
    }

    private static int colorForObject(AdasTypes.DetectedObject o, int fcwLevel) {
        if (o.inCorridor && fcwLevel == AdasTypes.FCW_CRITICAL) return 0xFFFF3B30;
        if (o.inCorridor && fcwLevel == AdasTypes.FCW_WARN) return 0xFFFF9F0A;
        switch (o.cls) {
            case AdasTypes.CLS_PERSON:
                return o.inCorridor ? 0xFFFF375F : 0xFFF472B6;
            case AdasTypes.CLS_BICYCLE:
            case AdasTypes.CLS_MOTORCYCLE:
                return o.inCorridor ? 0xFFFF9F0A : 0xFF2DD4BF;
            case AdasTypes.CLS_TRUCK:
            case AdasTypes.CLS_BUS:
                return o.inCorridor ? 0xFFFBBF24 : 0xFF60A5FA;
            case AdasTypes.CLS_CAR:
            default:
                return o.inCorridor ? 0xFF34D399 : 0xFF38BDF8;
        }
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        if (w <= 0 || h <= 0) return;
        vigThick = Math.max(22f * dp, Math.min(w, h) * 0.11f);
        pVigTop.setShader(new LinearGradient(0, 0, 0, vigThick, 0xCCFF2D20, 0x00FF2D20, Shader.TileMode.CLAMP));
        pVigBot.setShader(new LinearGradient(0, h, 0, h - vigThick, 0xCCFF2D20, 0x00FF2D20, Shader.TileMode.CLAMP));
        pVigLeft.setShader(new LinearGradient(0, 0, vigThick, 0, 0xCCFF2D20, 0x00FF2D20, Shader.TileMode.CLAMP));
        pVigRight.setShader(new LinearGradient(w, 0, w - vigThick, 0, 0xCCFF2D20, 0x00FF2D20, Shader.TileMode.CLAMP));
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        if (horizonBannerVisible && event.getAction() == MotionEvent.ACTION_UP) {
            float x = event.getX(), y = event.getY();
            if (horizonBannerRect.contains(x, y) && state != null && !Float.isNaN(state.autoHorizonSuggestionY)) {
                float suggested = state.autoHorizonSuggestionY;
                dismissedHorizonY = suggested;
                horizonBannerVisible = false;
                if (horizonListener != null) {
                    horizonListener.onAcceptHorizon(suggested);
                }
                invalidate();
                return true;
            }
        }
        return super.onTouchEvent(event);
    }

    @Override
    protected void onDraw(Canvas c) {
        int w = getWidth(), h = getHeight();
        if (w <= 0 || h <= 0) return;

        long now = SystemClock.uptimeMillis();
        float pulse = 0.5f + 0.5f * (float) Math.sin(now * 0.015);
        boolean animateNext = false;

        AdasTypes.FrameState fs = this.state;

        // 1. Critical FCW red edge vignette
        if (fs != null && fs.fcwLevel == AdasTypes.FCW_CRITICAL) {
            int alpha = (int) (130 + 115 * pulse);
            pVigTop.setAlpha(alpha);
            pVigBot.setAlpha(alpha);
            pVigLeft.setAlpha(alpha);
            pVigRight.setAlpha(alpha);
            c.drawRect(0, 0, w, vigThick, pVigTop);
            c.drawRect(0, h - vigThick, w, h, pVigBot);
            c.drawRect(0, 0, vigThick, h, pVigLeft);
            c.drawRect(w - vigThick, 0, w, h, pVigRight);
            animateNext = true;
        }

        // 2. Perspective lane corridor polygon
        if (fs != null && fs.lane != null && fs.lane.valid) {
            drawLaneCorridor(c, w, h, fs.lane, fs.ldwSide, pulse);
            if (fs.ldwSide != AdasTypes.LDW_NONE) animateNext = true;
        }

        // 3. Corner-bracketed class-colored bounding boxes
        if (fs != null && fs.objects != null && fs.objects.length > 0) {
            int n = Math.min(fs.objects.length, MAX_BOXES);
            for (int i = 0; i < n; i++) {
                AdasTypes.DetectedObject o = fs.objects[i];
                if (o == null) continue;
                drawDetectionBox(c, w, h, o, boxColors[i], boxBadges[i]);
            }
        }

        // 4. Top-right TTC & distance pill
        drawTtcPill(c, w, h, fs);

        // 5. Speed + speed-limit circle (bottom-left)
        drawSpeedWidget(c, w, h, fs);

        // 6. Critical FCW center brake alert or LVDA banner
        if (fs != null && fs.fcwLevel == AdasTypes.FCW_CRITICAL) {
            drawAlertBanner(c, w, topInsetPx + 14f * dp, brakeStr, 0xEBFF2D20);
        } else if (fs != null && fs.lvdaDeparted) {
            drawAlertBanner(c, w, topInsetPx + 14f * dp, lvdaStr, 0xE610B981);
        }

        // 7. One-tap auto-horizon suggestion banner
        horizonBannerVisible = false;
        if (fs != null && !Float.isNaN(fs.autoHorizonSuggestionY)) {
            float sug = fs.autoHorizonSuggestionY;
            if (Math.abs(sug - cal.horizonY) > 0.025f
                    && (Float.isNaN(dismissedHorizonY) || Math.abs(sug - dismissedHorizonY) > 0.02f)) {
                drawHorizonBanner(c, w, h);
                horizonBannerVisible = true;
            }
        }

        // 8. Watermark & optional thermal status (bottom-right)
        drawWatermark(c, w, h, fs);

        if (animateNext) {
            postInvalidateOnAnimation();
        }
    }

    private void drawLaneCorridor(Canvas c, int w, int h, AdasTypes.LaneState lane, int ldwSide, float pulse) {
        float cw = contentW > 0f ? contentW : w;
        float topY = mapY(Math.max(0.15f, Math.min(0.75f, cal.horizonY)));
        float botY = Math.max(topY + 24f * dp, mapY(Math.max(0.40f, Math.min(0.98f, cal.hoodY))));
        float midY = (topY + botY) * 0.5f;

        float ltX = mapX(clamp(lane.leftTopX, -0.35f, 1.35f));
        float lbX = mapX(clamp(lane.leftBotX, -0.35f, 1.35f));
        float rtX = mapX(clamp(lane.rightTopX, -0.35f, 1.35f));
        float rbX = mapX(clamp(lane.rightBotX, -0.35f, 1.35f));

        // Subtle curve bend based on lane.curvature
        float bend = Math.max(-cw * 0.08f, Math.min(cw * 0.08f, lane.curvature * cw * 0.15f));
        float lMidX = (ltX + lbX) * 0.5f + bend;
        float rMidX = (rtX + rbX) * 0.5f + bend;

        lanePath.rewind();
        lanePath.moveTo(ltX, topY);
        lanePath.quadTo(lMidX, midY, lbX, botY);
        lanePath.lineTo(rbX, botY);
        lanePath.quadTo(rMidX, midY, rtX, topY);
        lanePath.close();

        boolean ldw = ldwSide != AdasTypes.LDW_NONE;
        if (ldw) {
            int alpha = (int) (36 + 52 * pulse);
            pFill.setColor((alpha << 24) | 0xFF5722);
        } else {
            pFill.setColor(0x2822C55E);
        }
        c.drawPath(lanePath, pFill);

        leftEdgePath.rewind();
        leftEdgePath.moveTo(ltX, topY);
        leftEdgePath.quadTo(lMidX, midY, lbX, botY);

        rightEdgePath.rewind();
        rightEdgePath.moveTo(rtX, topY);
        rightEdgePath.quadTo(rMidX, midY, rbX, botY);

        // Left lane edge
        if (ldwSide == AdasTypes.LDW_LEFT) {
            pStroke.setColor(pulse > 0.5f ? 0xFFFF3B30 : 0xFFFF9F0A);
            pStroke.setStrokeWidth(4.5f * dp);
        } else {
            pStroke.setColor(ldw ? 0x99FF9F0A : 0xCC34D399);
            pStroke.setStrokeWidth(2.6f * dp);
        }
        c.drawPath(leftEdgePath, pStroke);

        // Right lane edge
        if (ldwSide == AdasTypes.LDW_RIGHT) {
            pStroke.setColor(pulse > 0.5f ? 0xFFFF3B30 : 0xFFFF9F0A);
            pStroke.setStrokeWidth(4.5f * dp);
        } else {
            pStroke.setColor(ldw ? 0x99FF9F0A : 0xCC34D399);
            pStroke.setStrokeWidth(2.6f * dp);
        }
        c.drawPath(rightEdgePath, pStroke);
    }

    private void drawDetectionBox(Canvas c, int w, int h, AdasTypes.DetectedObject o, int color, String badge) {
        float x1 = mapX(clamp01(o.x1));
        float y1 = mapY(clamp01(o.y1));
        float x2 = mapX(clamp01(o.x2));
        float y2 = mapY(clamp01(o.y2));
        if (x2 < -12f * dp || x1 > w + 12f * dp || y2 < -12f * dp || y1 > h + 12f * dp) return;
        x1 = Math.max(0f, x1);
        y1 = Math.max(0f, y1);
        x2 = Math.min(w, x2);
        y2 = Math.min(h, y2);
        if (x2 - x1 < 10f * dp) {
            float cx = (x1 + x2) * 0.5f;
            x1 = cx - 5f * dp;
            x2 = cx + 5f * dp;
        }
        if (y2 - y1 < 10f * dp) {
            float cy = (y1 + y2) * 0.5f;
            y1 = cy - 5f * dp;
            y2 = cy + 5f * dp;
        }

        // Subtle fill inside bounding box
        pFill.setColor((0x18 << 24) | (color & 0x00FFFFFF));
        c.drawRect(x1, y1, x2, y2, pFill);

        // Corner brackets
        float bw = x2 - x1, bh = y2 - y1;
        float len = Math.max(7f * dp, Math.min(20f * dp, Math.min(bw, bh) * 0.28f));
        pStroke.setColor(color);
        pStroke.setStrokeWidth(2.4f * dp);

        // Top-left
        c.drawLine(x1, y1, x1 + len, y1, pStroke);
        c.drawLine(x1, y1, x1, y1 + len, pStroke);
        // Top-right
        c.drawLine(x2 - len, y1, x2, y1, pStroke);
        c.drawLine(x2, y1, x2, y1 + len, pStroke);
        // Bottom-left
        c.drawLine(x1, y2 - len, x1, y2, pStroke);
        c.drawLine(x1, y2, x1 + len, y2, pStroke);
        // Bottom-right
        c.drawLine(x2 - len, y2, x2, y2, pStroke);
        c.drawLine(x2, y2 - len, x2, y2, pStroke);

        // Distance / class badge
        if (badge != null && badge.length() > 0) {
            pTextBold.setTextSize(10.5f * dp);
            pTextBold.setTextAlign(Paint.Align.LEFT);
            float tw = pTextBold.measureText(badge);
            float padH = 5f * dp;
            float bhBadge = 16f * dp;
            float bx = Math.max(4f * dp, Math.min(w - tw - padH * 2f - 4f * dp, x1));
            float by = y1 - bhBadge - 3f * dp;
            if (by < topInsetPx + 4f * dp) by = y1 + 3f * dp;

            rect.set(bx, by, bx + tw + padH * 2f, by + bhBadge);
            pFill.setColor(0xC8111318);
            c.drawRoundRect(rect, 5f * dp, 5f * dp, pFill);
            pStroke.setStrokeWidth(1f * dp);
            pStroke.setColor(color);
            c.drawRoundRect(rect, 5f * dp, 5f * dp, pStroke);

            pTextBold.setColor(0xFFF5F7FA);
            float ty = rect.centerY() - (pTextBold.ascent() + pTextBold.descent()) * 0.5f;
            c.drawText(badge, bx + padH, ty, pTextBold);
        }
    }

    private void drawTtcPill(Canvas c, int w, int h, AdasTypes.FrameState fs) {
        pTextBold.setTextSize((seamlessMode ? 11f : 12f) * dp);
        pTextBold.setTextAlign(Paint.Align.LEFT);
        float tw = pTextBold.measureText(pillText);
        float dotR = (seamlessMode ? 4f : 4.5f) * dp;
        float padX = (seamlessMode ? 9f : 11f) * dp;
        float pillW = tw + padX * 2f + dotR * 2f + 7f * dp;
        float pillH = (seamlessMode ? 24f : 28f) * dp;
        float right = w - (seamlessMode ? 36f : 12f) * dp;
        float top = seamlessMode ? 11f * dp : topInsetPx + 8f * dp;
        rect.set(right - pillW, top, right, top + pillH);

        pFill.setColor(seamlessMode ? (glassMode ? 0x6B0F172A : 0xB812141A) : 0xCC12141A);
        c.drawRoundRect(rect, pillH * 0.5f, pillH * 0.5f, pFill);

        int fcw = fs != null ? fs.fcwLevel : AdasTypes.FCW_NONE;
        int dotColor = fcw == AdasTypes.FCW_CRITICAL ? 0xFFFF3B30
                : fcw == AdasTypes.FCW_WARN ? 0xFFFF9F0A
                : 0xFF30D158;

        pStroke.setStrokeWidth(1.2f * dp);
        pStroke.setColor(fcw > 0 ? dotColor : 0x33FFFFFF);
        c.drawRoundRect(rect, pillH * 0.5f, pillH * 0.5f, pStroke);

        pFill.setColor(dotColor);
        c.drawCircle(rect.left + padX + dotR, rect.centerY(), dotR, pFill);

        pTextBold.setColor(0xFFF2F3F5);
        float ty = rect.centerY() - (pTextBold.ascent() + pTextBold.descent()) * 0.5f;
        c.drawText(pillText, rect.left + padX + dotR * 2f + 7f * dp, ty, pTextBold);
    }

    private void drawSpeedWidget(Canvas c, int w, int h, AdasTypes.FrameState fs) {
        float left = 12f * dp;
        float bot = h - 12f * dp;
        float pillH = (seamlessMode ? 36f : 44f) * dp;
        pTextBold.setTextSize((seamlessMode ? 19f : 20f) * dp);
        pTextBold.setTextAlign(Paint.Align.LEFT);
        float numW = pTextBold.measureText(speedNumStr);

        pText.setTextSize(10f * dp);
        pText.setTextAlign(Paint.Align.LEFT);
        float unitW = pText.measureText(speedUnitStr);

        float padX = 12f * dp;
        float pillW = padX * 2f + numW + 5f * dp + unitW;
        rect.set(left, bot - pillH, left + pillW, bot);

        pFill.setColor(0xCC12141A);
        c.drawRoundRect(rect, 12f * dp, 12f * dp, pFill);
        pStroke.setStrokeWidth(1f * dp);
        pStroke.setColor(0x28FFFFFF);
        c.drawRoundRect(rect, 12f * dp, 12f * dp, pStroke);

        pTextBold.setColor(0xFFF5F7FA);
        float numY = rect.centerY() - (pTextBold.ascent() + pTextBold.descent()) * 0.5f;
        c.drawText(speedNumStr, left + padX, numY, pTextBold);

        pText.setColor(0xFFB0B6C2);
        c.drawText(speedUnitStr, left + padX + numW + 5f * dp, numY, pText);

        // Speed-limit circle
        if (fs != null && fs.speedLimitKmh > 0 && limitStr.length() > 0) {
            float rr = pillH * 0.45f;
            float cx = rect.right + 10f * dp + rr;
            float cy = rect.centerY();
            boolean over = fs.speedKmh > fs.speedLimitKmh + 2;

            pFill.setColor(0xFFF8F9FA);
            c.drawCircle(cx, cy, rr, pFill);

            pStroke.setStrokeWidth(3.2f * dp);
            pStroke.setColor(over ? 0xFFFF2D20 : 0xFFE53935);
            c.drawCircle(cx, cy, rr - 1.6f * dp, pStroke);

            pTextBold.setTextAlign(Paint.Align.CENTER);
            pTextBold.setTextSize(limitStr.length() >= 3 ? 11.5f * dp : 13.5f * dp);
            pTextBold.setColor(0xFF14161A);
            float ly = cy - (pTextBold.ascent() + pTextBold.descent()) * 0.5f;
            c.drawText(limitStr, cx, ly, pTextBold);
            pTextBold.setTextAlign(Paint.Align.LEFT);
        }
    }

    private void drawAlertBanner(Canvas c, int w, float top, String msg, int bgColor) {
        pTextBold.setTextSize(13f * dp);
        pTextBold.setTextAlign(Paint.Align.CENTER);
        float tw = pTextBold.measureText(msg);
        float bw = Math.min(w - 24f * dp, tw + 28f * dp);
        float bh = 30f * dp;
        float cx = w * 0.5f;
        rect.set(cx - bw * 0.5f, top, cx + bw * 0.5f, top + bh);

        pFill.setColor(bgColor);
        c.drawRoundRect(rect, bh * 0.5f, bh * 0.5f, pFill);

        pTextBold.setColor(0xFFFFFFFF);
        float ty = rect.centerY() - (pTextBold.ascent() + pTextBold.descent()) * 0.5f;
        c.drawText(msg, cx, ty, pTextBold);
        pTextBold.setTextAlign(Paint.Align.LEFT);
    }

    private void drawHorizonBanner(Canvas c, int w, int h) {
        pTextBold.setTextSize(11.5f * dp);
        pTextBold.setTextAlign(Paint.Align.CENTER);
        float tw = pTextBold.measureText(horizonStr);
        float bw = Math.min(w - 32f * dp, tw + 24f * dp);
        float bh = 28f * dp;
        float cx = w * 0.5f;
        float bot = h - 14f * dp;
        horizonBannerRect.set(cx - bw * 0.5f, bot - bh, cx + bw * 0.5f, bot);

        pFill.setColor(0xDD1A2234);
        c.drawRoundRect(horizonBannerRect, bh * 0.5f, bh * 0.5f, pFill);
        pStroke.setStrokeWidth(1.2f * dp);
        pStroke.setColor(0xFF38BDF8);
        c.drawRoundRect(horizonBannerRect, bh * 0.5f, bh * 0.5f, pStroke);

        pTextBold.setColor(0xFFE0F2FE);
        float ty = horizonBannerRect.centerY() - (pTextBold.ascent() + pTextBold.descent()) * 0.5f;
        c.drawText(horizonStr, cx, ty, pTextBold);
        pTextBold.setTextAlign(Paint.Align.LEFT);
    }

    private void drawWatermark(Canvas c, int w, int h, AdasTypes.FrameState fs) {
        pText.setTextSize(10f * dp);
        pText.setTextAlign(Paint.Align.RIGHT);
        float right = w - 12f * dp;
        float bot = h - 10f * dp;

        pText.setColor(0x99E5E7EB);
        c.drawText(watermarkStr, right, bot, pText);

        if (fs != null && fs.thermalPaused) {
            pTextBold.setTextSize(10f * dp);
            pTextBold.setTextAlign(Paint.Align.RIGHT);
            pTextBold.setColor(0xFFFF9F0A);
            c.drawText(thermalStr, right, bot - 14f * dp, pTextBold);
            pTextBold.setTextAlign(Paint.Align.LEFT);
        } else if (noteStr.length() > 0) {
            pText.setColor(0xB39CA3AF);
            c.drawText(noteStr, right, bot - 13f * dp, pText);
        }
        pText.setTextAlign(Paint.Align.LEFT);
    }

    private static float clamp(float v, float lo, float hi) {
        return v < lo ? lo : (v > hi ? hi : v);
    }

    private static float clamp01(float v) {
        return v < 0f ? 0f : (v > 1f ? 1f : v);
    }
}
