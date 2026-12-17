package com.crux.launcher;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.DialogInterface;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.io.InputStream;
import java.util.List;

/**
 * Unified ADAS container controller hosting:
 * - Mode 0: Camera View + zero-alloc HUD overlay
 * - Mode 1: 3D Road pure-Canvas perspective renderer
 * - Mode 2: Reality Mode fusing OfflineMap + Nav route + 3D detections
 * - Inline AdasCalibrationView
 * Works both embedded inside the home map card and fullscreen, with top pill bar,
 * source picker, mute toggle, status banner, and first-use Safety Disclaimer modal.
 */
public class AdasContainerView extends FrameLayout {

    public interface HostCallbacks {
        void onCloseRequested();
        void onExpandRequested();
        void onCameraPermissionRequested();
    }

    private static final String PREF_DISCLAIMER = "adas_disclaimer_ok";
    private static final String PREF_MODE = "adas_mode";
    private static final String PREF_SOURCE = "adas_source";
    private static final String PREF_MUTE = "adas_mute";

    private final Context ctx;
    private final SharedPreferences prefs;
    private final float dp;
    private final Handler uiHandler = new Handler(Looper.getMainLooper());

    private final AdasCameraView cameraView;
    private final Adas3dRoadView road3dView;
    private final AdasRealityView realityView;
    private final AdasCalibrationView calibrationView;

    private final AdasWorker worker;
    private final AdasCameraSource cameraSource;

    // Top control bar
    private final HorizontalScrollView topBarScroll;
    private final LinearLayout topBar;
    private final ImageView backBtn;
    private final TextView[] modeTabs = new TextView[3];
    private final View barDivider;
    private final LinearLayout sourceBtn;
    private final ImageView sourceIcon;
    private final TextView sourceBtnLabel;
    private final ImageView calBtn;
    private final MuteIcon muteIcon;
    private final View expandBtn;
    private final View moreBtn;

    private boolean seamlessStyle, glassStyle;
    private int stageBgColor = 0xFF0B0D12;
    private AdasTypes.FrameState lastFrameState;

    // Status banner
    private final LinearLayout statusBanner;
    private final TextView statusTv;

    private HostCallbacks hostCallbacks;
    private Runnable onCloseRunnable;
    private Runnable onExpandRunnable;
    private Runnable onPermRunnable;

    private boolean embedded;
    private int mode;
    private String sourceId;
    private boolean muted;
    private boolean calibrating;
    private boolean started;
    private boolean released;
    private boolean disclaimerShowing;
    private boolean lastErrorStatus;

    private final Runnable hideStatusRunnable = new Runnable() {
        @Override
        public void run() {
            if (!lastErrorStatus && statusBanner != null) {
                statusBanner.setVisibility(View.GONE);
            }
        }
    };

    public AdasContainerView(Context context) {
        this(context, false);
    }

    public AdasContainerView(Context context, boolean embedded) {
        super(context);
        this.ctx = context;
        this.embedded = embedded;
        this.prefs = context.getSharedPreferences("launcher", Context.MODE_PRIVATE);
        this.dp = context.getResources().getDisplayMetrics().density;

        this.mode = clampMode(prefs.getInt(PREF_MODE, AdasTypes.MODE_CAMERA));
        this.sourceId = prefs.getString(PREF_SOURCE, AdasTypes.SRC_AUTO);
        this.muted = prefs.getBoolean(PREF_MUTE, false);

        setBackgroundColor(0xFF0B0D12);

        // 1. Child mode views
        LayoutParams match = new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT);

        cameraView = new AdasCameraView(context);
        addView(cameraView, match);

        road3dView = new Adas3dRoadView(context);
        addView(road3dView, match);

        realityView = new AdasRealityView(context);
        addView(realityView, match);

        calibrationView = new AdasCalibrationView(context, new Runnable() {
            @Override
            public void run() {
                closeCalibration();
            }
        });
        calibrationView.setVisibility(View.GONE);
        addView(calibrationView, match);

        // 2. Top control pill bar
        topBarScroll = new HorizontalScrollView(context);
        topBarScroll.setHorizontalScrollBarEnabled(false);
        topBarScroll.setOverScrollMode(OVER_SCROLL_NEVER);

        topBar = new LinearLayout(context);
        topBar.setOrientation(LinearLayout.HORIZONTAL);
        topBar.setGravity(Gravity.CENTER_VERTICAL);
        topBar.setPadding(dp(6), dp(4), dp(6), dp(4));
        topBar.setBackground(pillBg(0xD812151C, dp(20), 0x33FFFFFF, dp(1)));

        // Close / Back button (fullscreen)
        backBtn = makeIconButton("ic/arrow_back.png", 0xFFF2F3F5);
        backBtn.setOnClickListener(new OnClickListener() {
            @Override
            public void onClick(View v) {
                if (hostCallbacks != null) hostCallbacks.onCloseRequested();
                if (onCloseRunnable != null) onCloseRunnable.run();
            }
        });
        topBar.addView(backBtn, iconLp(dp(30), dp(30), dp(4)));

        // Mode tabs: Camera · 3D Road · Reality
        String[] tabLabels = {I18n.t("Camera"), I18n.t("3D Road"), I18n.t("Reality")};
        for (int i = 0; i < 3; i++) {
            final int targetMode = i;
            TextView tab = new TextView(context);
            tab.setText(tabLabels[i]);
            tab.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
            tab.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
            tab.setSingleLine(true);
            tab.setGravity(Gravity.CENTER);
            tab.setPadding(dp(10), dp(5), dp(10), dp(5));
            tab.setOnClickListener(new OnClickListener() {
                @Override
                public void onClick(View v) {
                    setMode(targetMode);
                }
            });
            modeTabs[i] = tab;
            LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(
                    LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT);
            tlp.rightMargin = dp(3);
            topBar.addView(tab, tlp);
        }

        // Divider
        barDivider = new View(context);
        barDivider.setBackgroundColor(0x28FFFFFF);
        LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(dp(1), dp(18));
        dlp.leftMargin = dp(4);
        dlp.rightMargin = dp(4);
        topBar.addView(barDivider, dlp);

        // Source button
        sourceBtn = new LinearLayout(context);
        sourceBtn.setOrientation(LinearLayout.HORIZONTAL);
        sourceBtn.setGravity(Gravity.CENTER_VERTICAL);
        sourceBtn.setPadding(dp(8), dp(4), dp(8), dp(4));
        sourceBtn.setBackground(pillBg(0xFF222630, dp(14), 0, 0));
        sourceBtn.setOnClickListener(new OnClickListener() {
            @Override
            public void onClick(View v) {
                showSourcePicker();
            }
        });

        sourceIcon = new ImageView(context);
        sourceIcon.setScaleType(ImageView.ScaleType.FIT_CENTER);
        sourceIcon.setImageBitmap(loadAsset("ic/photo_camera.png"));
        sourceIcon.setColorFilter(0xFFE2E8F0);
        LinearLayout.LayoutParams silp = new LinearLayout.LayoutParams(dp(15), dp(15));
        silp.rightMargin = dp(4);
        sourceBtn.addView(sourceIcon, silp);

        sourceBtnLabel = new TextView(context);
        sourceBtnLabel.setText(shortSourceLabel(sourceId));
        sourceBtnLabel.setTextColor(0xFFE2E8F0);
        sourceBtnLabel.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        sourceBtnLabel.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        sourceBtnLabel.setSingleLine(true);
        sourceBtn.addView(sourceBtnLabel);

        LinearLayout.LayoutParams sblp = new LinearLayout.LayoutParams(
                LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT);
        sblp.rightMargin = dp(4);
        topBar.addView(sourceBtn, sblp);

        // Calibrate button
        calBtn = makeIconButton("ic/tune.png", 0xFFE2E8F0);
        calBtn.setBackground(pillBg(0xFF222630, dp(14), 0, 0));
        calBtn.setOnClickListener(new OnClickListener() {
            @Override
            public void onClick(View v) {
                openCalibration();
            }
        });
        topBar.addView(calBtn, iconLp(dp(28), dp(28), dp(4)));

        // Mute toggle button
        muteIcon = new MuteIcon(context);
        muteIcon.setMuted(muted);
        muteIcon.setBackground(pillBg(0xFF222630, dp(14), 0, 0));
        muteIcon.setOnClickListener(new OnClickListener() {
            @Override
            public void onClick(View v) {
                toggleMute();
            }
        });
        topBar.addView(muteIcon, iconLp(dp(28), dp(28), dp(4)));

        // Expand button (embedded mode)
        ExpandIcon expView = new ExpandIcon(context);
        expView.setBackground(pillBg(0xFF222630, dp(14), 0, 0));
        expView.setOnClickListener(new OnClickListener() {
            @Override
            public void onClick(View v) {
                if (hostCallbacks != null) hostCallbacks.onExpandRequested();
                if (onExpandRunnable != null) onExpandRunnable.run();
            }
        });
        expandBtn = expView;
        topBar.addView(expView, iconLp(dp(28), dp(28), 0));

        // Compact quick menu button (seamless embedded style)
        ImageView mb = makeIconButton("ic/tune.png", 0xFFE2E8F0);
        mb.setBackground(pillBg(0x33FFFFFF, dp(12), 0, 0));
        mb.setVisibility(View.GONE);
        mb.setOnClickListener(new OnClickListener() {
            @Override
            public void onClick(View v) {
                showQuickMenu();
            }
        });
        moreBtn = mb;
        topBar.addView(mb, iconLp(dp(24), dp(24), 0));

        topBarScroll.addView(topBar);
        LayoutParams tblp = new LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT);
        tblp.gravity = Gravity.TOP | Gravity.CENTER_HORIZONTAL;
        tblp.topMargin = dp(8);
        tblp.leftMargin = dp(8);
        tblp.rightMargin = dp(8);
        addView(topBarScroll, tblp);

        // 3. Camera status banner
        statusBanner = new LinearLayout(context);
        statusBanner.setOrientation(LinearLayout.HORIZONTAL);
        statusBanner.setGravity(Gravity.CENTER_VERTICAL);
        statusBanner.setPadding(dp(12), dp(6), dp(12), dp(6));
        statusBanner.setBackground(pillBg(0xDC14171F, dp(16), 0x44FFFFFF, dp(1)));
        statusBanner.setVisibility(View.GONE);
        statusBanner.setOnClickListener(new OnClickListener() {
            @Override
            public void onClick(View v) {
                if (lastErrorStatus) {
                    showSourcePicker();
                } else {
                    statusBanner.setVisibility(View.GONE);
                }
            }
        });

        statusTv = new TextView(context);
        statusTv.setTextColor(0xFFF2F3F5);
        statusTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
        statusTv.setSingleLine(true);
        statusTv.setEllipsize(TextUtils.TruncateAt.END);
        statusBanner.addView(statusTv);

        LayoutParams stlp = new LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT);
        stlp.gravity = Gravity.TOP | Gravity.CENTER_HORIZONTAL;
        stlp.topMargin = dp(52);
        stlp.leftMargin = dp(16);
        stlp.rightMargin = dp(16);
        addView(statusBanner, stlp);

        // 4. Core worker + camera source wiring
        worker = new AdasWorker(context);
        cameraSource = new AdasCameraSource(context);
        if (Build.VERSION.SDK_INT >= 21) {
            cameraSource.setIsocOpener(new AdasIsocBridge(context, cameraSource.getPool()));
        }
        cameraSource.setFrameSink(worker);

        cameraView.setCalibration(calibrationView.getCalibration());
        cameraView.getHudOverlay().setOnHorizonAcceptListener(new AdasHudOverlay.OnHorizonAcceptListener() {
            @Override
            public void onAcceptHorizon(float suggestedHorizonY) {
                AdasTypes.Calibration cur = calibrationView.getCalibration();
                AdasTypes.Calibration updated = new AdasTypes.Calibration(
                        suggestedHorizonY, cur.hoodY, cur.centerX, cur.fovDeg);
                AdasCalibrationView.saveCalibration(ctx, updated);
                calibrationView.reloadFromPrefs();
                worker.setCalibration(updated);
                cameraView.setCalibration(updated);
                showStatusBanner(I18n.t("Horizon updated"), false);
            }
        });

        calibrationView.setOnCalibrationChanged(new Runnable() {
            @Override
            public void run() {
                AdasTypes.Calibration cal = calibrationView.getCalibration();
                worker.setCalibration(cal);
                cameraView.setCalibration(cal);
            }
        });

        cameraView.setSurfaceListener(new AdasCameraView.SurfaceListener() {
            @Override
            public void onSurfaceAvailable() {
                cameraSource.setSurface(cameraView.getSurfaceTexture(), cameraView.getSurfaceHolder());
            }

            @Override
            public void onSurfaceDestroyed() {
                cameraSource.setSurface(null, null);
            }
        });

        cameraSource.setPermissionListener(new AdasCameraSource.PermissionListener() {
            @Override
            public void onCameraPermissionNeeded() {
                uiHandler.post(new Runnable() {
                    @Override
                    public void run() {
                        if (hostCallbacks != null) {
                            hostCallbacks.onCameraPermissionRequested();
                        } else if (onPermRunnable != null) {
                            onPermRunnable.run();
                        } else if (ctx instanceof Activity) {
                            AdasCameraSource.requestCameraPermission((Activity) ctx, 710);
                        }
                    }
                });
            }
        });

        worker.setListener(new AdasWorker.Listener() {
            @Override
            public void onFrameState(AdasTypes.FrameState state) {
                if (released) return;
                lastFrameState = state;
                if (mode == AdasTypes.MODE_CAMERA || calibrating) {
                    cameraView.setFrameState(state);
                } else if (mode == AdasTypes.MODE_ROAD_3D) {
                    road3dView.setFrameState(state);
                } else if (mode == AdasTypes.MODE_REALITY) {
                    realityView.setFrameState(state);
                }
            }

            @Override
            public void onPreviewBitmap(Bitmap bmp) {
                if (released) return;
                cameraView.onPreviewBitmap(bmp);
            }

            @Override
            public void onCameraStatus(String status, boolean error) {
                if (released) return;
                String active = cameraSource.getActiveSource();
                if (AdasTypes.SRC_CAM1.equals(active) || AdasTypes.SRC_CAM2.equals(active)) {
                    cameraView.clearPreviewBitmap();
                }
                updateSourcePill();
                showStatusBanner(status, error);
            }
        });

        int topInset = dp(46);
        cameraView.setTopInsetPx(topInset);
        road3dView.setTopInsetPx(topInset);
        realityView.setTopInsetPx(topInset);

        updateEmbeddedState();
        applyModeVisibility();
    }

    public void setHostCallbacks(HostCallbacks callbacks) {
        this.hostCallbacks = callbacks;
        updateEmbeddedState();
    }

    public void setOnClose(Runnable r) {
        this.onCloseRunnable = r;
        updateEmbeddedState();
    }

    public void setOnExpand(Runnable r) {
        this.onExpandRunnable = r;
        updateEmbeddedState();
    }

    public void setOnCameraPermissionNeeded(Runnable r) {
        this.onPermRunnable = r;
    }

    public void setEmbedded(boolean embedded) {
        if (this.embedded != embedded) {
            this.embedded = embedded;
            updateEmbeddedState();
        }
    }

    public boolean isEmbedded() {
        return embedded;
    }

    public void setVisualStyle(boolean seamless, boolean glass, int stageBg, boolean topSpeed) {
        seamlessStyle = seamless;
        glassStyle = glass;
        stageBgColor = stageBg;
        road3dView.setVisualStyle(seamless, glass, stageBg, topSpeed);
        realityView.setVisualStyle(seamless, glass, stageBg, topSpeed);
        cameraView.getHudOverlay().setVisualStyle(seamless, glass);
        String[] shortLabs = {I18n.t("Cam"), I18n.t("3D"), I18n.t("AR")};
        String[] fullLabs = {I18n.t("Camera"), I18n.t("3D Road"), I18n.t("Reality")};
        for (int i = 0; i < 3; i++) {
            modeTabs[i].setText(seamless ? shortLabs[i] : fullLabs[i]);
            modeTabs[i].setPadding(dp(seamless ? 8 : 10), dp(seamless ? 3 : 5), dp(seamless ? 8 : 10), dp(seamless ? 3 : 5));
        }
        barDivider.setVisibility(seamless ? View.GONE : View.VISIBLE);
        sourceBtn.setVisibility(seamless ? View.GONE : View.VISIBLE);
        calBtn.setVisibility(seamless ? View.GONE : View.VISIBLE);
        muteIcon.setVisibility(seamless ? View.GONE : View.VISIBLE);
        moreBtn.setVisibility(seamless ? View.VISIBLE : View.GONE);
        updateEmbeddedState();
        LayoutParams tblp = (LayoutParams) topBarScroll.getLayoutParams();
        if (tblp != null) {
            tblp.gravity = seamless ? (Gravity.TOP | Gravity.LEFT) : (Gravity.TOP | Gravity.CENTER_HORIZONTAL);
            tblp.topMargin = dp(seamless ? 10 : 8);
            tblp.leftMargin = dp(seamless ? 10 : 8);
            tblp.rightMargin = dp(seamless ? 40 : 8);
            topBarScroll.setLayoutParams(tblp);
        }
        topBar.setPadding(dp(seamless ? 4 : 6), dp(seamless ? 3 : 4), dp(seamless ? 4 : 6), dp(seamless ? 3 : 4));
        topBar.setBackground(pillBg(
                seamless ? (glass ? 0x6B0F172A : 0xB812151C) : 0xD812151C,
                dp(20),
                seamless ? 0x26FFFFFF : 0x33FFFFFF,
                dp(1)));
        int inset = dp(seamless ? 36 : 46);
        cameraView.setTopInsetPx(inset);
        road3dView.setTopInsetPx(inset);
        realityView.setTopInsetPx(inset);
        syncContainerBackground();
    }

    private void syncContainerBackground() {
        boolean transMode = (mode == AdasTypes.MODE_ROAD_3D || mode == AdasTypes.MODE_REALITY) && !calibrating;
        if (glassStyle && transMode) {
            setBackgroundColor(0x00000000);
        } else if (seamlessStyle && transMode) {
            setBackgroundColor(stageBgColor);
        } else {
            setBackgroundColor(0xFF0B0D12);
        }
    }

    private void updateEmbeddedState() {
        boolean showBack = !embedded && (hostCallbacks != null || onCloseRunnable != null);
        boolean showExpand = !seamlessStyle && embedded && (hostCallbacks != null || onExpandRunnable != null);
        backBtn.setVisibility(showBack ? View.VISIBLE : View.GONE);
        expandBtn.setVisibility(showExpand ? View.VISIBLE : View.GONE);
    }

    public void setMode(int newMode) {
        int m = clampMode(newMode);
        if (mode != m) {
            mode = m;
            prefs.edit().putInt(PREF_MODE, m).apply();
        }
        applyModeVisibility();
        AdasTypes.FrameState cached = lastFrameState;
        if (cached != null) {
            if (mode == AdasTypes.MODE_CAMERA || calibrating) {
                cameraView.setFrameState(cached);
            } else if (mode == AdasTypes.MODE_ROAD_3D) {
                road3dView.setFrameState(cached);
            } else if (mode == AdasTypes.MODE_REALITY) {
                realityView.setFrameState(cached);
            }
        }
        if (started && !calibrating) {
            syncActiveRendererLoops();
        }
    }

    public int getMode() {
        return mode;
    }

    public void setSource(String newSourceId) {
        if (newSourceId == null || newSourceId.length() == 0) newSourceId = AdasTypes.SRC_AUTO;
        sourceId = newSourceId;
        prefs.edit().putString(PREF_SOURCE, newSourceId).apply();
        updateSourcePill();
        if (AdasTypes.SRC_CAM1.equals(newSourceId) || AdasTypes.SRC_CAM2.equals(newSourceId)) {
            cameraView.clearPreviewBitmap();
        }
        if (started) {
            cameraSource.start(sourceId);
        }
    }

    public String getSource() {
        return sourceId;
    }

    public void setSpeed(float kmh, int speedLimitKmh) {
        worker.setContextData(kmh, speedLimitKmh);
    }

    public void setMapBridge(AdasTypes.MapBridge bridge) {
        realityView.setMapBridge(bridge);
    }

    public void reloadDetector() {
        worker.reloadDetector();
    }

    public void reloadPrefs() {
        muted = prefs.getBoolean(PREF_MUTE, false);
        muteIcon.setMuted(muted);
        calibrationView.reloadFromPrefs();
        AdasTypes.Calibration cal = calibrationView.getCalibration();
        worker.setCalibration(cal);
        cameraView.setCalibration(cal);
        cameraView.getHudOverlay().refreshTranslations();
        road3dView.refreshTranslations();
        realityView.refreshTranslations();
        worker.reloadDetector();
    }

    public void onCameraPermissionResult(boolean granted) {
        if (granted && started) {
            cameraView.clearPreviewBitmap();
            cameraSource.start(sourceId);
        } else if (!granted) {
            showStatusBanner(I18n.t("Camera permission denied — tap to switch source"), true);
        }
    }

    public void openCalibration() {
        calibrating = true;
        calibrationView.reloadFromPrefs();
        calibrationView.setVisibility(View.VISIBLE);
        topBarScroll.setVisibility(View.GONE);
        statusBanner.setVisibility(View.GONE);
        syncContainerBackground();
        road3dView.stop();
        realityView.stop();
        cameraView.setVisibility(View.VISIBLE);
        road3dView.setVisibility(View.GONE);
        realityView.setVisibility(View.GONE);
        cameraView.getHudOverlay().setVisibility(View.GONE);
        if (!started && prefs.getBoolean(PREF_DISCLAIMER, false)) {
            startInternal();
        }
    }

    public void closeCalibration() {
        calibrating = false;
        calibrationView.setVisibility(View.GONE);
        topBarScroll.setVisibility(View.VISIBLE);
        cameraView.getHudOverlay().setVisibility(View.VISIBLE);
        AdasTypes.Calibration cal = calibrationView.getCalibration();
        worker.setCalibration(cal);
        cameraView.setCalibration(cal);
        applyModeVisibility();
        if (started) {
            syncActiveRendererLoops();
        }
        syncContainerBackground();
    }

    public boolean isCalibrating() {
        return calibrating;
    }

    public void start() {
        if (released) return;
        if (!prefs.getBoolean(PREF_DISCLAIMER, false)) {
            showDisclaimerModal();
            return;
        }
        startInternal();
    }

    private void startInternal() {
        if (released) return;
        started = true;
        reloadPrefs();
        if (cameraView.isSurfaceReady()) {
            cameraSource.setSurface(cameraView.getSurfaceTexture(), cameraView.getSurfaceHolder());
        }
        cameraSource.start(sourceId);
        syncActiveRendererLoops();
    }

    public void stop() {
        started = false;
        uiHandler.removeCallbacks(hideStatusRunnable);
        cameraSource.stop();
        road3dView.stop();
        realityView.stop();
    }

    public void release() {
        if (released) return;
        released = true;
        stop();
        uiHandler.removeCallbacksAndMessages(null);
        cameraSource.release();
        worker.release();
        cameraView.release();
    }

    private void syncActiveRendererLoops() {
        if (mode == AdasTypes.MODE_ROAD_3D && !calibrating) {
            road3dView.start();
            realityView.stop();
        } else if (mode == AdasTypes.MODE_REALITY && !calibrating) {
            road3dView.stop();
            realityView.start();
        } else {
            road3dView.stop();
            realityView.stop();
        }
    }

    private void applyModeVisibility() {
        if (calibrating) return;
        cameraView.setVisibility(mode == AdasTypes.MODE_CAMERA ? View.VISIBLE : View.GONE);
        road3dView.setVisibility(mode == AdasTypes.MODE_ROAD_3D ? View.VISIBLE : View.GONE);
        realityView.setVisibility(mode == AdasTypes.MODE_REALITY ? View.VISIBLE : View.GONE);

        for (int i = 0; i < 3; i++) {
            boolean active = (i == mode);
            modeTabs[i].setTextColor(active ? 0xFFFFFFFF : 0xFFB0B6C2);
            modeTabs[i].setBackground(active ? pillBg(Main.RED, dp(14), 0, 0) : null);
        }
        syncContainerBackground();
    }

    private void showQuickMenu() {
        if (!(ctx instanceof Activity) || ((Activity) ctx).isFinishing()) return;
        String active = cameraSource.getActiveSource();
        String shown = (active != null && active.length() > 0) ? active : sourceId;
        CharSequence[] items = {
                I18n.t("Camera Source") + " (" + shortSourceLabel(shown) + ")",
                I18n.t("Calibrate horizon"),
                I18n.t(muted ? "Unmute ADAS alerts" : "Mute ADAS alerts"),
                I18n.t("Open fullscreen ADAS")
        };
        new TB(ctx, Main.dlg())
                .raw()
                .setTitle(I18n.t("ADAS Controls"))
                .setItems(items, new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        if (which == 0) showSourcePicker();
                        else if (which == 1) openCalibration();
                        else if (which == 2) toggleMute();
                        else if (which == 3) {
                            if (hostCallbacks != null) hostCallbacks.onExpandRequested();
                            if (onExpandRunnable != null) onExpandRunnable.run();
                        }
                    }
                })
                .setNegativeButton(I18n.t("Close"), null)
                .show();
    }

    private void toggleMute() {
        muted = !muted;
        prefs.edit().putBoolean(PREF_MUTE, muted).apply();
        muteIcon.setMuted(muted);
        showStatusBanner(I18n.t(muted ? "ADAS alerts muted" : "ADAS alerts active"), false);
    }

    private void updateSourcePill() {
        String active = cameraSource.getActiveSource();
        String shown = (active != null && active.length() > 0) ? active : sourceId;
        sourceBtnLabel.setText(shortSourceLabel(shown));
        boolean isUvc = AdasTypes.SRC_UVC.equals(shown);
        sourceIcon.setImageBitmap(loadAsset(isUvc ? "ic/usb.png" : "ic/photo_camera.png"));
    }

    private String shortSourceLabel(String id) {
        if (AdasTypes.SRC_UVC.equals(id)) return I18n.t("USB");
        if (AdasTypes.SRC_CAM2.equals(id)) return I18n.t("Cam2");
        if (AdasTypes.SRC_CAM1.equals(id)) return I18n.t("Cam");
        if (AdasTypes.SRC_DEMO.equals(id)) return I18n.t("Demo");
        return I18n.t("Auto");
    }

    private void showStatusBanner(final String msg, final boolean error) {
        uiHandler.post(new Runnable() {
            @Override
            public void run() {
                if (released || msg == null || msg.length() == 0) return;
                updateSourcePill();
                lastErrorStatus = error;
                statusTv.setText(msg);
                statusTv.setTextColor(error ? 0xFFFFD6D6 : 0xFFF2F3F5);
                statusBanner.setBackground(pillBg(
                        error ? 0xE62E1216 : 0xDC14171F,
                        dp(16),
                        error ? 0xAAFF453A : 0x33FFFFFF,
                        dp(1)
                ));
                statusBanner.setVisibility(View.VISIBLE);
                uiHandler.removeCallbacks(hideStatusRunnable);
                if (!error) {
                    uiHandler.postDelayed(hideStatusRunnable, 3500L);
                }
            }
        });
    }

    private void showSourcePicker() {
        if (!(ctx instanceof Activity)) return;
        Activity act = (Activity) ctx;
        if (act.isFinishing()) return;

        final List<AdasCameraSource.SourceChoice> choices = AdasCameraSource.listSources(ctx);
        CharSequence[] items = new CharSequence[choices.size()];
        int checked = 0;
        for (int i = 0; i < choices.size(); i++) {
            AdasCameraSource.SourceChoice ch = choices.get(i);
            items[i] = ch.available ? ch.label : (ch.label + " (" + I18n.t("Unavailable") + ")");
            if (ch.id.equals(sourceId)) checked = i;
        }

        new TB(ctx, Main.dlg())
                .raw()
                .setTitle(I18n.t("Camera Source"))
                .setSingleChoiceItems(items, checked, new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        dialog.dismiss();
                        if (which >= 0 && which < choices.size()) {
                            setSource(choices.get(which).id);
                        }
                    }
                })
                .setNegativeButton(I18n.t("Cancel"), null)
                .show();
    }

    private void showDisclaimerModal() {
        if (disclaimerShowing) return;
        if (!(ctx instanceof Activity) || ((Activity) ctx).isFinishing()) {
            startInternal();
            return;
        }
        disclaimerShowing = true;
        AlertDialog dlg = new TB(ctx, Main.dlg())
                .setTitle("ADAS · Assist Only")
                .setMessage("ADAS is a driving aid only. Camera vision may miss vehicles, lanes, or pedestrians in poor weather, glare, or night conditions. Always keep your eyes on the road and stay in full control of your vehicle.")
                .setCancelable(false)
                .setPositiveButton("I Understand", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        disclaimerShowing = false;
                        prefs.edit().putBoolean(PREF_DISCLAIMER, true).apply();
                        startInternal();
                    }
                })
                .setNegativeButton("Cancel", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        disclaimerShowing = false;
                        stop();
                        if (!embedded) {
                            if (hostCallbacks != null) hostCallbacks.onCloseRequested();
                            if (onCloseRunnable != null) onCloseRunnable.run();
                        }
                    }
                })
                .create();
        dlg.show();
    }

    private static int clampMode(int m) {
        return (m < 0 || m > 2) ? AdasTypes.MODE_CAMERA : m;
    }

    private int dp(int v) {
        return Math.round(v * dp);
    }

    private LinearLayout.LayoutParams iconLp(int w, int h, int rightMargin) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(w, h);
        lp.rightMargin = rightMargin;
        return lp;
    }

    private ImageView makeIconButton(String assetPath, int tint) {
        ImageView iv = new ImageView(ctx);
        iv.setImageBitmap(loadAsset(assetPath));
        iv.setColorFilter(tint);
        iv.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
        iv.setPadding(dp(6), dp(6), dp(6), dp(6));
        return iv;
    }

    private GradientDrawable pillBg(int fill, int radius, int strokeColor, int strokeW) {
        GradientDrawable gd = new GradientDrawable();
        gd.setColor(fill);
        gd.setCornerRadius(radius);
        if (strokeW > 0) gd.setStroke(strokeW, strokeColor);
        return gd;
    }

    private Bitmap loadAsset(String path) {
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

    /** Crisp vector speaker/mute toggle icon (zero missing PNGs). */
    private static final class MuteIcon extends View {
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path speaker = new Path();
        private boolean isMuted;

        MuteIcon(Context context) {
            super(context);
        }

        void setMuted(boolean muted) {
            this.isMuted = muted;
            invalidate();
        }

        @Override
        protected void onDraw(Canvas c) {
            int w = getWidth(), h = getHeight();
            if (w <= 0 || h <= 0) return;
            float cx = w * 0.5f, cy = h * 0.5f;
            float s = Math.min(w, h) * 0.26f;

            speaker.rewind();
            speaker.moveTo(cx - s * 0.9f, cy - s * 0.42f);
            speaker.lineTo(cx - s * 0.35f, cy - s * 0.42f);
            speaker.lineTo(cx + s * 0.28f, cy - s * 0.95f);
            speaker.lineTo(cx + s * 0.28f, cy + s * 0.95f);
            speaker.lineTo(cx - s * 0.35f, cy + s * 0.42f);
            speaker.lineTo(cx - s * 0.9f, cy + s * 0.42f);
            speaker.close();

            p.setStyle(Paint.Style.FILL);
            p.setColor(isMuted ? 0xFFFF6B6B : 0xFFE2E8F0);
            c.drawPath(speaker, p);

            p.setStyle(Paint.Style.STROKE);
            p.setStrokeCap(Paint.Cap.ROUND);
            p.setStrokeWidth(Math.max(1.5f, s * 0.24f));

            if (isMuted) {
                p.setColor(0xFFFF453A);
                c.drawLine(cx - s * 0.85f, cy - s * 0.85f, cx + s * 0.95f, cy + s * 0.95f, p);
            } else {
                p.setColor(0xFF34D399);
                c.drawLine(cx + s * 0.65f, cy - s * 0.45f, cx + s * 0.85f, cy, p);
                c.drawLine(cx + s * 0.85f, cy, cx + s * 0.65f, cy + s * 0.45f, p);
            }
        }
    }

    /** Crisp vector expand-corners icon for embedded-to-fullscreen toggle. */
    private static final class ExpandIcon extends View {
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);

        ExpandIcon(Context context) {
            super(context);
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeCap(Paint.Cap.ROUND);
            p.setStrokeJoin(Paint.Join.ROUND);
            p.setColor(0xFFE2E8F0);
        }

        @Override
        protected void onDraw(Canvas c) {
            int w = getWidth(), h = getHeight();
            if (w <= 0 || h <= 0) return;
            float pad = Math.min(w, h) * 0.28f;
            float len = Math.min(w, h) * 0.16f;
            p.setStrokeWidth(Math.max(1.5f, Math.min(w, h) * 0.065f));
            float l = pad, t = pad, r = w - pad, b = h - pad;
            c.drawLine(l, t + len, l, t, p); c.drawLine(l, t, l + len, t, p);
            c.drawLine(r - len, t, r, t, p); c.drawLine(r, t, r, t + len, p);
            c.drawLine(l, b - len, l, b, p); c.drawLine(l, b, l + len, b, p);
            c.drawLine(r - len, b, r, b, p); c.drawLine(r, b, r, b - len, p);
        }
    }
}
