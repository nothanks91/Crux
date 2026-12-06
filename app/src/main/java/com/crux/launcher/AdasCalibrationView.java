package com.crux.launcher;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.DashPathEffect;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.io.InputStream;
import java.util.Locale;

/**
 * Interactive touch calibration overlay for camera preview:
 * draggable Horizon ({@code adas_horizon_y}), Hood ({@code adas_hood_y}), Center crosshair
 * ({@code adas_center_x}), FOV preset pills (90/110/120/130/150), and Save / Reset actions
 * persisted to {@code SharedPreferences("launcher")}.
 */
final class AdasCalibrationView extends FrameLayout {
    static final String PREF_HORIZON_Y = "adas_horizon_y";
    static final String PREF_HOOD_Y = "adas_hood_y";
    static final String PREF_CENTER_X = "adas_center_x";
    static final String PREF_FOV_DEG = "adas_fov_deg";

    static final float DEF_HORIZON_Y = 0.44f;
    static final float DEF_HOOD_Y = 0.86f;
    static final float DEF_CENTER_X = 0.50f;
    static final int DEF_FOV_DEG = 120;

    private static final int[] FOV_PRESETS = {90, 110, 120, 130, 150};

    private static final int DRAG_NONE = 0;
    private static final int DRAG_HORIZON = 1;
    private static final int DRAG_HOOD = 2;
    private static final int DRAG_CENTER = 3;

    private final float density;
    private float horizonY = DEF_HORIZON_Y;
    private float hoodY = DEF_HOOD_Y;
    private float centerX = DEF_CENTER_X;
    private int fovDeg = DEF_FOV_DEG;

    private final GuideCanvas guideCanvas;
    private final TextView[] fovButtons = new TextView[FOV_PRESETS.length];
    private Runnable onDone;
    private Runnable onChanged;

    AdasCalibrationView(Context context) {
        this(context, null);
    }

    AdasCalibrationView(Context context, Runnable onDone) {
        super(context);
        this.onDone = onDone;
        this.density = context.getResources().getDisplayMetrics().density;

        reloadFromPrefs();

        guideCanvas = new GuideCanvas(context);
        addView(guideCanvas, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));

        buildTopHint(context);
        buildBottomControls(context);
        refreshFovPills();
    }

    static AdasTypes.Calibration loadCalibration(Context c) {
        SharedPreferences p = c.getSharedPreferences("launcher", Context.MODE_PRIVATE);
        float hy = clamp(p.getFloat(PREF_HORIZON_Y, DEF_HORIZON_Y), 0.15f, 0.70f);
        float hd = clamp(p.getFloat(PREF_HOOD_Y, DEF_HOOD_Y), hy + 0.12f, 0.96f);
        float cx = clamp(p.getFloat(PREF_CENTER_X, DEF_CENTER_X), 0.25f, 0.75f);
        int fov = p.getInt(PREF_FOV_DEG, DEF_FOV_DEG);
        if (fov < 60 || fov > 165) fov = DEF_FOV_DEG;
        return new AdasTypes.Calibration(hy, hd, cx, fov);
    }

    static void saveCalibration(Context c, AdasTypes.Calibration cal) {
        if (c == null || cal == null) return;
        SharedPreferences p = c.getSharedPreferences("launcher", Context.MODE_PRIVATE);
        p.edit()
                .putFloat(PREF_HORIZON_Y, clamp(cal.horizonY, 0.15f, 0.70f))
                .putFloat(PREF_HOOD_Y, clamp(cal.hoodY, cal.horizonY + 0.12f, 0.96f))
                .putFloat(PREF_CENTER_X, clamp(cal.centerX, 0.25f, 0.75f))
                .putInt(PREF_FOV_DEG, cal.fovDeg)
                .apply();
    }

    void reloadFromPrefs() {
        AdasTypes.Calibration cal = loadCalibration(getContext());
        horizonY = cal.horizonY;
        hoodY = cal.hoodY;
        centerX = cal.centerX;
        fovDeg = cal.fovDeg;
        if (guideCanvas != null) guideCanvas.invalidate();
        refreshFovPills();
    }

    void setOnDone(Runnable onDone) {
        this.onDone = onDone;
    }

    void setOnCalibrationChanged(Runnable onChanged) {
        this.onChanged = onChanged;
    }

    AdasTypes.Calibration getCalibration() {
        return new AdasTypes.Calibration(horizonY, hoodY, centerX, fovDeg);
    }

    private void buildTopHint(Context ctx) {
        LinearLayout top = new LinearLayout(ctx);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.CENTER_VERTICAL);
        int padH = dp(12), padV = dp(7);
        top.setPadding(padH, padV, padH, padV);
        top.setBackground(pillBg(0xC012151B, dp(16), 0x44FFFFFF, dp(1)));

        Bitmap tuneBmp = loadAssetIcon(ctx, "ic/tune.png");
        if (tuneBmp != null) {
            ImageView iv = new ImageView(ctx);
            iv.setImageBitmap(tuneBmp);
            iv.setColorFilter(0xFF38BDF8);
            LinearLayout.LayoutParams ip = new LinearLayout.LayoutParams(dp(16), dp(16));
            ip.rightMargin = dp(8);
            top.addView(iv, ip);
        }

        TextView tv = new TextView(ctx);
        tv.setText(I18n.t("Drag horizon, hood & center to align"));
        tv.setTextColor(0xFFF2F3F5);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        tv.setTypeface(Typeface.DEFAULT_BOLD);
        top.addView(tv);

        LayoutParams lp = new LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT);
        lp.gravity = Gravity.TOP | Gravity.CENTER_HORIZONTAL;
        lp.topMargin = dp(10);
        addView(top, lp);
    }

    private void buildBottomControls(Context ctx) {
        LinearLayout bar = new LinearLayout(ctx);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setPadding(dp(10), dp(6), dp(10), dp(6));
        bar.setBackground(pillBg(0xD812151B, dp(18), 0x44FFFFFF, dp(1)));

        TextView fovLbl = new TextView(ctx);
        fovLbl.setText(I18n.t("FOV"));
        fovLbl.setTextColor(0xFF9CA3AF);
        fovLbl.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        fovLbl.setTypeface(Typeface.DEFAULT_BOLD);
        LinearLayout.LayoutParams flp = new LinearLayout.LayoutParams(
                LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT);
        flp.rightMargin = dp(6);
        bar.addView(fovLbl, flp);

        for (int i = 0; i < FOV_PRESETS.length; i++) {
            final int deg = FOV_PRESETS[i];
            TextView pill = new TextView(ctx);
            pill.setText(deg + "°");
            pill.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
            pill.setTypeface(Typeface.DEFAULT_BOLD);
            pill.setGravity(Gravity.CENTER);
            pill.setPadding(dp(9), dp(5), dp(9), dp(5));
            pill.setOnClickListener(new OnClickListener() {
                @Override public void onClick(View v) {
                    fovDeg = deg;
                    refreshFovPills();
                    guideCanvas.invalidate();
                    if (onChanged != null) onChanged.run();
                }
            });
            LinearLayout.LayoutParams pp = new LinearLayout.LayoutParams(
                    LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT);
            pp.rightMargin = dp(4);
            fovButtons[i] = pill;
            bar.addView(pill, pp);
        }

        View sep = new View(ctx);
        sep.setBackgroundColor(0x33FFFFFF);
        LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(dp(1), dp(20));
        sp.leftMargin = dp(4);
        sp.rightMargin = dp(8);
        bar.addView(sep, sp);

        TextView resetBtn = makeActionButton(ctx, I18n.t("Reset"), 0xFF2A2E37, 0xFFF2F3F5);
        resetBtn.setOnClickListener(new OnClickListener() {
            @Override public void onClick(View v) {
                horizonY = DEF_HORIZON_Y;
                hoodY = DEF_HOOD_Y;
                centerX = DEF_CENTER_X;
                fovDeg = DEF_FOV_DEG;
                refreshFovPills();
                guideCanvas.invalidate();
                if (onChanged != null) onChanged.run();
            }
        });
        LinearLayout.LayoutParams rp = new LinearLayout.LayoutParams(
                LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT);
        rp.rightMargin = dp(6);
        bar.addView(resetBtn, rp);

        TextView saveBtn = makeActionButton(ctx, I18n.t("Save"), Main.RED, 0xFFFFFFFF);
        saveBtn.setOnClickListener(new OnClickListener() {
            @Override public void onClick(View v) {
                saveCalibration(getContext(), getCalibration());
                if (onChanged != null) onChanged.run();
                if (onDone != null) onDone.run();
            }
        });
        bar.addView(saveBtn);

        LayoutParams blp = new LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT);
        blp.gravity = Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL;
        blp.bottomMargin = dp(10);
        addView(bar, blp);
    }

    private TextView makeActionButton(Context ctx, String label, int bgColor, int fgColor) {
        TextView tv = new TextView(ctx);
        tv.setText(label);
        tv.setTextColor(fgColor);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        tv.setTypeface(Typeface.DEFAULT_BOLD);
        tv.setGravity(Gravity.CENTER);
        tv.setPadding(dp(12), dp(6), dp(12), dp(6));
        tv.setBackground(pillBg(bgColor, dp(14), 0, 0));
        return tv;
    }

    private void refreshFovPills() {
        for (int i = 0; i < FOV_PRESETS.length; i++) {
            TextView b = fovButtons[i];
            if (b == null) continue;
            boolean active = FOV_PRESETS[i] == fovDeg;
            b.setTextColor(active ? 0xFFFFFFFF : 0xFFC5C8CE);
            b.setBackground(pillBg(active ? 0xFF0EA5E9 : 0xFF232730, dp(12), 0, 0));
        }
    }

    private GradientDrawable pillBg(int fill, int radius, int strokeColor, int strokeW) {
        GradientDrawable gd = new GradientDrawable();
        gd.setColor(fill);
        gd.setCornerRadius(radius);
        if (strokeW > 0) gd.setStroke(strokeW, strokeColor);
        return gd;
    }

    private int dp(int v) {
        return Math.round(v * density);
    }

    private static float clamp(float v, float lo, float hi) {
        return v < lo ? lo : (v > hi ? hi : v);
    }

    private static Bitmap loadAssetIcon(Context ctx, String path) {
        InputStream is = null;
        try {
            is = ctx.getAssets().open(path);
            return BitmapFactory.decodeStream(is);
        } catch (Throwable ignored) {
            return null;
        } finally {
            if (is != null) try { is.close(); } catch (Throwable ignored) { }
        }
    }

    /** Zero-allocation interactive Canvas drawing and dragging Horizon, Hood, and Center guides. */
    private final class GuideCanvas extends View {
        private final Paint dimPaint = new Paint();
        private final Paint horizonPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint hoodPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint centerPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint rayPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint handleFill = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint handleStroke = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint labelBg = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint labelText = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF tagRect = new RectF();
        private final Path rayPath = new Path();

        private int dragTarget = DRAG_NONE;
        private final String horizonTitle = I18n.t("Horizon");
        private final String hoodTitle = I18n.t("Hood");
        private final String centerTitle = I18n.t("Center");

        GuideCanvas(Context c) {
            super(c);
            dimPaint.setColor(0x44000000);

            DashPathEffect dash = new DashPathEffect(new float[]{dp(8), dp(6)}, 0);

            horizonPaint.setColor(0xFF38BDF8);
            horizonPaint.setStrokeWidth(dp(2));
            horizonPaint.setStyle(Paint.Style.STROKE);
            horizonPaint.setPathEffect(dash);

            hoodPaint.setColor(0xFFF97316);
            hoodPaint.setStrokeWidth(dp(2));
            hoodPaint.setStyle(Paint.Style.STROKE);

            centerPaint.setColor(0xFFFACC15);
            centerPaint.setStrokeWidth(dp(2));
            centerPaint.setStyle(Paint.Style.STROKE);
            centerPaint.setPathEffect(dash);

            rayPaint.setColor(0x8822C55E);
            rayPaint.setStrokeWidth(dp(2));
            rayPaint.setStyle(Paint.Style.STROKE);

            handleFill.setStyle(Paint.Style.FILL);
            handleStroke.setStyle(Paint.Style.STROKE);
            handleStroke.setStrokeWidth(dp(2));
            handleStroke.setColor(0xFFFFFFFF);

            labelBg.setColor(0xCC11141A);
            labelText.setColor(0xFFFFFFFF);
            labelText.setTextSize(11f * density);
            labelText.setTypeface(Typeface.DEFAULT_BOLD);
        }

        @Override protected void onDraw(Canvas cv) {
            int w = getWidth();
            int h = getHeight();
            if (w <= 0 || h <= 0) return;

            cv.drawRect(0, 0, w, h, dimPaint);

            float hy = horizonY * h;
            float hd = hoodY * h;
            float cx = centerX * w;

            // Perspective lane guide rays from vanishing point (cx, hy) down to hood line
            float halfLaneW = w * (0.28f * (120f / Math.max(80f, fovDeg)));
            rayPath.reset();
            rayPath.moveTo(cx - dp(10), hy);
            rayPath.lineTo(cx - halfLaneW, hd);
            rayPath.moveTo(cx + dp(10), hy);
            rayPath.lineTo(cx + halfLaneW, hd);
            cv.drawPath(rayPath, rayPaint);

            // Horizon horizontal dashed line (using Path so DashPathEffect works with HW accel)
            rayPath.reset();
            rayPath.moveTo(0, hy);
            rayPath.lineTo(w, hy);
            cv.drawPath(rayPath, horizonPaint);

            // Hood solid line
            cv.drawLine(0, hd, w, hd, hoodPaint);

            // Center vertical dashed line
            rayPath.reset();
            rayPath.moveTo(cx, Math.max(dp(44), hy - dp(60)));
            rayPath.lineTo(cx, hd);
            cv.drawPath(rayPath, centerPaint);

            // Crosshair target at (cx, hy)
            float r = dragTarget == DRAG_CENTER ? dp(14) : dp(11);
            handleFill.setColor(0x66FACC15);
            cv.drawCircle(cx, hy, r, handleFill);
            handleStroke.setColor(0xFFFACC15);
            cv.drawCircle(cx, hy, r, handleStroke);
            cv.drawCircle(cx, hy, dp(3), handleStroke);

            // Left grab handle for Horizon
            float hHandleX = dp(28);
            handleFill.setColor(0xFF38BDF8);
            handleStroke.setColor(0xFFFFFFFF);
            cv.drawCircle(hHandleX, hy, dragTarget == DRAG_HORIZON ? dp(12) : dp(9), handleFill);
            cv.drawCircle(hHandleX, hy, dragTarget == DRAG_HORIZON ? dp(12) : dp(9), handleStroke);

            // Right grab handle for Hood
            float hdHandleX = w - dp(28);
            handleFill.setColor(0xFFF97316);
            cv.drawCircle(hdHandleX, hd, dragTarget == DRAG_HOOD ? dp(12) : dp(9), handleFill);
            cv.drawCircle(hdHandleX, hd, dragTarget == DRAG_HOOD ? dp(12) : dp(9), handleStroke);

            // Compact inline tags
            drawTag(cv, hHandleX + dp(16), hy - dp(11),
                    horizonTitle + " " + Math.round(horizonY * 100f) + "%", 0xFF38BDF8, true);
            drawTag(cv, hdHandleX - dp(16), hd - dp(24),
                    hoodTitle + " " + Math.round(hoodY * 100f) + "%", 0xFFF97316, false);
            drawTag(cv, cx + dp(14), hy + dp(8),
                    centerTitle + " " + Math.round(centerX * 100f) + "%", 0xFFFACC15, true);
        }

        private void drawTag(Canvas cv, float anchorX, float topY, String text, int accent, boolean leftAligned) {
            float tw = labelText.measureText(text);
            float padH = dp(7);
            float boxW = tw + padH * 2;
            float boxH = dp(20);
            float left = leftAligned ? anchorX : (anchorX - boxW);
            left = clamp(left, dp(6), Math.max(dp(6), getWidth() - boxW - dp(6)));
            float top = clamp(topY, dp(6), Math.max(dp(6), getHeight() - boxH - dp(6)));

            tagRect.set(left, top, left + boxW, top + boxH);
            cv.drawRoundRect(tagRect, dp(8), dp(8), labelBg);
            labelText.setColor(accent);
            cv.drawText(text, left + padH, top + dp(14), labelText);
        }

        @Override public boolean onTouchEvent(MotionEvent ev) {
            int w = getWidth();
            int h = getHeight();
            if (w <= 0 || h <= 0) return false;

            float x = ev.getX();
            float y = ev.getY();
            float hitR = dp(34);

            switch (ev.getActionMasked()) {
                case MotionEvent.ACTION_DOWN: {
                    float hy = horizonY * h;
                    float hd = hoodY * h;
                    float cx = centerX * w;

                    float dCenter = (float) Math.hypot(x - cx, y - hy);
                    float dHor = Math.abs(y - hy);
                    float dHood = Math.abs(y - hd);
                    float dVertCenter = Math.abs(x - cx);

                    if (dCenter <= hitR) {
                        dragTarget = DRAG_CENTER;
                    } else if (dHood <= hitR && dHood <= dHor) {
                        dragTarget = DRAG_HOOD;
                    } else if (dHor <= hitR) {
                        dragTarget = DRAG_HORIZON;
                    } else if (dVertCenter <= hitR && y >= hy - dp(30) && y <= hd) {
                        dragTarget = DRAG_CENTER;
                    } else {
                        dragTarget = DRAG_NONE;
                        return false;
                    }
                    getParent().requestDisallowInterceptTouchEvent(true);
                    invalidate();
                    return true;
                }
                case MotionEvent.ACTION_MOVE: {
                    if (dragTarget == DRAG_NONE) return false;
                    if (dragTarget == DRAG_HORIZON) {
                        horizonY = clamp(y / h, 0.15f, Math.min(0.70f, hoodY - 0.12f));
                    } else if (dragTarget == DRAG_HOOD) {
                        hoodY = clamp(y / h, Math.max(0.60f, horizonY + 0.12f), 0.96f);
                    } else if (dragTarget == DRAG_CENTER) {
                        centerX = clamp(x / w, 0.25f, 0.75f);
                        horizonY = clamp(y / h, 0.15f, Math.min(0.70f, hoodY - 0.12f));
                    }
                    invalidate();
                    if (onChanged != null) onChanged.run();
                    return true;
                }
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL: {
                    dragTarget = DRAG_NONE;
                    getParent().requestDisallowInterceptTouchEvent(false);
                    invalidate();
                    return true;
                }
            }
            return super.onTouchEvent(ev);
        }
    }
}
