package com.crux.launcher;

import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.os.BatteryManager;
import android.os.Build;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Looper;
import android.os.PowerManager;
import android.os.Process;
import android.os.SystemClock;

import java.lang.reflect.Method;

/**
 * Off-UI ADAS vision pipeline worker (HandlerThread at THREAD_PRIORITY_MORE_FAVORABLE).
 * Implements {@link AdasTypes.FrameSink}, selects Tier 2 {@link AdasNeuralClient} when enabled
 * & available or falls back to Tier 1 {@link AdasLite}, runs {@link AdasTracker} and
 * {@link AdasAlertManager}, enforces adaptive thermal/CPU frame-pacing (15->12->8->5 FPS->pause),
 * and posts immutable {@link AdasTypes.FrameState} snapshots to the UI listener.
 */
public final class AdasWorker implements AdasTypes.FrameSink {

    public interface Listener {
        void onFrameState(AdasTypes.FrameState state);
        void onPreviewBitmap(Bitmap bmp);
        void onCameraStatus(String status, boolean error);
    }

    // Adaptive FPS governor steps: 15 -> 12 -> 8 -> 5 FPS -> thermal pause
    private static final int[] FPS_STEPS = {15, 12, 8, 5};
    private static final long[] STEP_INTERVAL_MS = {66L, 83L, 125L, 200L};
    private static final int STEP_PAUSE = 4;

    private static final long THERMAL_POLL_MS = 2000L;
    private static final long RECOVERY_HOLD_MS = 4000L;
    private static final int TEMP_WARN_TENTHS_C = 580;   // 58.0 C automotive headunit threshold
    private static final int TEMP_HIGH_TENTHS_C = 660;   // 66.0 C
    private static final int TEMP_PAUSE_TENTHS_C = 760;  // 76.0 C

    private final Context appContext;
    private final SharedPreferences prefs;
    private final Handler uiHandler = new Handler(Looper.getMainLooper());
    private final HandlerThread workerThread;
    private final Handler workerHandler;

    private final AdasFramePool framePool = new AdasFramePool();
    private final AdasLite liteDetector = new AdasLite();
    private final AdasTracker tracker = new AdasTracker();
    private final AdasAlertManager alertManager;
    private final AdasTypes.FrameState rawScratch = new AdasTypes.FrameState();

    // Reflective API 29+ PowerManager.getCurrentThermalStatus()
    private final PowerManager powerManager;
    private final Method thermalStatusMethod;

    private final Object frameLock = new Object();
    private AdasTypes.VisionFrame pendingFrame;
    private boolean processScheduled;

    private volatile Listener listener;
    private volatile float curSpeedKmh;
    private volatile int curSpeedLimitKmh;
    private volatile AdasTypes.Calibration calibration;
    private volatile boolean released;

    // Worker-thread-only detector & governor state
    private AdasNeuralClient neuralDetector;
    private boolean tier2Desired;
    private boolean lastUsedNeural;
    private int governorStep = 0; // 0=15fps, 1=12fps, 2=8fps, 3=5fps, 4=thermal paused
    private long lastThermalCheckMs;
    private long lastStepAdjustMs;
    private long lastProcessedMs;
    private long lastPauseHeartbeatMs;
    private long lastNeuralRetryMs;
    private float avgProcMs;
    private float measuredFps;
    private int lastTempTenths;
    private int lastThermalStatus;

    private final Runnable processTask = new Runnable() {
        @Override
        public void run() {
            AdasTypes.VisionFrame frame;
            synchronized (frameLock) {
                frame = pendingFrame;
                pendingFrame = null;
                processScheduled = false;
            }
            if (released || frame == null) return;
            processFrameOnWorker(frame);
        }
    };

    public AdasWorker(Context context) {
        this.appContext = context.getApplicationContext();
        this.prefs = appContext.getSharedPreferences("launcher", Context.MODE_PRIVATE);
        this.alertManager = new AdasAlertManager(appContext);
        this.calibration = loadCalibrationFromPrefs(prefs);

        PowerManager pm = null;
        Method m = null;
        if (Build.VERSION.SDK_INT >= 29) {
            try {
                pm = (PowerManager) appContext.getSystemService(Context.POWER_SERVICE);
                m = PowerManager.class.getMethod("getCurrentThermalStatus");
            } catch (Throwable ignored) {
                pm = null;
                m = null;
            }
        }
        this.powerManager = pm;
        this.thermalStatusMethod = m;

        this.workerThread = new HandlerThread("Crux-ADAS-Worker", Process.THREAD_PRIORITY_MORE_FAVORABLE);
        this.workerThread.start();
        this.workerHandler = new Handler(this.workerThread.getLooper());

        reloadDetector();
    }

    public void setListener(Listener listener) {
        this.listener = listener;
    }

    public void setContextData(float speedKmh, int speedLimitKmh) {
        this.curSpeedKmh = speedKmh;
        this.curSpeedLimitKmh = speedLimitKmh;
    }

    public void setCalibration(AdasTypes.Calibration cal) {
        if (cal != null) {
            this.calibration = cal;
        }
    }

    public void reloadCalibration() {
        this.calibration = loadCalibrationFromPrefs(prefs);
    }

    public void reloadDetector() {
        if (released) return;
        workerHandler.post(new Runnable() {
            @Override
            public void run() {
                if (released) return;
                reloadDetectorOnWorker();
            }
        });
    }

    public void resetTracking() {
        if (released) return;
        workerHandler.post(new Runnable() {
            @Override
            public void run() {
                tracker.reset();
                liteDetector.release();
                alertManager.resetCooldowns();
            }
        });
    }

    public boolean isNeuralActive() {
        AdasNeuralClient nc = neuralDetector;
        return tier2Desired && nc != null && nc.isAvailable();
    }

    @Override
    public AdasTypes.VisionFrame acquireVisionFrame() {
        if (released) return new AdasTypes.VisionFrame();
        return framePool.acquireVisionFrame();
    }

    @Override
    public void onVisionFrame(AdasTypes.VisionFrame frame) {
        if (released || frame == null) return;
        synchronized (frameLock) {
            pendingFrame = frame;
            if (!processScheduled) {
                processScheduled = true;
                workerHandler.post(processTask);
            }
        }
    }

    @Override
    public void onPreviewBitmap(Bitmap bmp) {
        if (released || bmp == null) return;
        Listener l = listener;
        if (l != null) {
            l.onPreviewBitmap(bmp);
        }
    }

    @Override
    public void onCameraStatus(final String status, final boolean error) {
        if (released) return;
        uiHandler.post(new Runnable() {
            @Override
            public void run() {
                if (released) return;
                Listener l = listener;
                if (l != null) {
                    l.onCameraStatus(status, error);
                }
            }
        });
    }

    public void release() {
        if (released) return;
        released = true;
        synchronized (frameLock) {
            pendingFrame = null;
            processScheduled = false;
        }
        uiHandler.removeCallbacksAndMessages(null);
        workerHandler.post(new Runnable() {
            @Override
            public void run() {
                releaseNeuralOnWorker();
                liteDetector.release();
                tracker.reset();
                alertManager.release();
                framePool.recycle();
                if (Build.VERSION.SDK_INT >= 18) {
                    workerThread.quitSafely();
                } else {
                    workerThread.quit();
                }
            }
        });
    }

    private void reloadDetectorOnWorker() {
        tier2Desired = prefs.getBoolean("adas_tier2", false)
                && Build.VERSION.SDK_INT >= 21
                && AdasDownload.isReady(appContext)
                && AdasNeuralClient.isCompanionInstalled(appContext);

        if (tier2Desired) {
            if (neuralDetector == null || !neuralDetector.isAvailable()) {
                releaseNeuralOnWorker();
                neuralDetector = new AdasNeuralClient(appContext);
            }
        } else {
            releaseNeuralOnWorker();
        }
    }

    private void releaseNeuralOnWorker() {
        if (neuralDetector != null) {
            try {
                neuralDetector.release();
            } catch (Throwable ignored) { }
            neuralDetector = null;
        }
    }

    private void processFrameOnWorker(AdasTypes.VisionFrame frame) {
        final long nowWall = SystemClock.elapsedRealtime();
        updateGovernorOnWorker(nowWall);

        final float speedKmh = curSpeedKmh;
        final int speedLimitKmh = curSpeedLimitKmh;
        final AdasTypes.Calibration cal = calibration;

        if (governorStep >= STEP_PAUSE) {
            if (nowWall - lastPauseHeartbeatMs >= 500L) {
                lastPauseHeartbeatMs = nowWall;
                AdasTypes.FrameState pausedSnap = new AdasTypes.FrameState();
                pausedSnap.timestampMs = frame.timestampMs > 0L ? frame.timestampMs : System.currentTimeMillis();
                pausedSnap.speedKmh = speedKmh;
                pausedSnap.speedLimitKmh = speedLimitKmh;
                pausedSnap.thermalPaused = true;
                pausedSnap.statusNote = I18n.t("ADAS paused: head unit hot");
                pausedSnap.fps = 0f;
                pausedSnap.procMs = avgProcMs;
                publishSnapshot(pausedSnap);
            }
            return;
        }

        final long minIntervalMs = STEP_INTERVAL_MS[governorStep];
        if (lastProcessedMs > 0L && (nowWall - lastProcessedMs) < minIntervalMs) {
            return;
        }

        if (lastProcessedMs > 0L) {
            long deltaMs = Math.max(1L, nowWall - lastProcessedMs);
            float instFps = 1000.0f / deltaMs;
            measuredFps = measuredFps <= 0.1f ? instFps : (measuredFps * 0.75f + instFps * 0.25f);
        }
        lastProcessedMs = nowWall;

        // Reset reusable raw scratch state
        rawScratch.timestampMs = frame.timestampMs > 0L ? frame.timestampMs : System.currentTimeMillis();
        rawScratch.tier2Active = false;
        rawScratch.statusNote = null;
        rawScratch.lvdaDeparted = false;
        rawScratch.autoHorizonSuggestionY = Float.NaN;
        rawScratch.objects = new AdasTypes.DetectedObject[0];
        rawScratch.lane.valid = false;

        final long t0 = SystemClock.elapsedRealtime();

        boolean usedNeural = false;
        if (tier2Desired) {
            if (neuralDetector != null && neuralDetector.isAvailable()) {
                neuralDetector.detect(frame, cal, speedKmh, rawScratch);
                usedNeural = rawScratch.tier2Active;
            } else if ((neuralDetector == null || !neuralDetector.isConnecting())
                    && nowWall - lastNeuralRetryMs >= 6000L) {
                lastNeuralRetryMs = nowWall;
                reloadDetectorOnWorker();
            }
        }
        if (!usedNeural) {
            liteDetector.detect(frame, cal, speedKmh, rawScratch);
            if (tier2Desired && neuralDetector != null) {
                rawScratch.statusNote = "T2:" + neuralDetector.getDiag();
            }
        }

        long dtProc = Math.max(1L, SystemClock.elapsedRealtime() - t0);
        avgProcMs = avgProcMs <= 0.1f ? dtProc : (avgProcMs * 0.80f + dtProc * 0.20f);
        lastUsedNeural = usedNeural;

        String note = rawScratch.statusNote;
        if (note == null && governorStep > 0) {
            note = "ADAS " + FPS_STEPS[governorStep] + " FPS";
        }

        AdasTypes.FrameState snapshot = tracker.update(
                rawScratch,
                cal,
                speedKmh,
                speedLimitKmh,
                usedNeural,
                false,
                note,
                measuredFps,
                avgProcMs
        );

        alertManager.process(snapshot);
        publishSnapshot(snapshot);
    }

    private void updateGovernorOnWorker(long nowWall) {
        if (nowWall - lastThermalCheckMs >= THERMAL_POLL_MS) {
            lastThermalCheckMs = nowWall;
            lastTempTenths = readBatteryTempTenths();
            lastThermalStatus = readPowerThermalStatus();
        }

        // Severe thermal pause check with hysteresis (allow warm automotive headunits up to ~76 C)
        if (lastTempTenths >= TEMP_PAUSE_TENTHS_C || lastThermalStatus >= 4) {
            governorStep = STEP_PAUSE;
            lastStepAdjustMs = nowWall;
            return;
        }
        if (governorStep >= STEP_PAUSE) {
            if ((lastTempTenths == 0 || lastTempTenths < TEMP_HIGH_TENTHS_C) && lastThermalStatus < 4) {
                governorStep = 2; // Resume gently at 8 FPS
                lastStepAdjustMs = nowWall;
            }
            return;
        }

        // Step down only on real thermal warnings or severe CPU stalls (neural models naturally run ~80-200 ms)
        float warnProcMs = lastUsedNeural ? 260.0f : 65.0f;
        float highProcMs = lastUsedNeural ? 380.0f : 95.0f;
        float recoverProcMs = lastUsedNeural ? 200.0f : 45.0f;

        boolean hotOrSlow = lastTempTenths >= TEMP_WARN_TENTHS_C
                || lastThermalStatus >= 3
                || avgProcMs > warnProcMs;
        boolean veryHotOrSlow = lastTempTenths >= TEMP_HIGH_TENTHS_C
                || avgProcMs > highProcMs;

        if (veryHotOrSlow && governorStep < 3 && (nowWall - lastStepAdjustMs >= THERMAL_POLL_MS)) {
            governorStep++;
            lastStepAdjustMs = nowWall;
        } else if (hotOrSlow && governorStep < 2 && (nowWall - lastStepAdjustMs >= THERMAL_POLL_MS)) {
            governorStep++;
            lastStepAdjustMs = nowWall;
        } else if (!hotOrSlow && avgProcMs < recoverProcMs && governorStep > 0
                && (nowWall - lastStepAdjustMs >= RECOVERY_HOLD_MS)) {
            governorStep--;
            lastStepAdjustMs = nowWall;
        }
    }

    private int readBatteryTempTenths() {
        try {
            Intent batt = appContext.registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
            if (batt != null) {
                return batt.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0);
            }
        } catch (Throwable ignored) { }
        return 0;
    }

    private int readPowerThermalStatus() {
        if (powerManager == null || thermalStatusMethod == null) return 0;
        try {
            Object val = thermalStatusMethod.invoke(powerManager);
            if (val instanceof Integer) {
                return (Integer) val;
            }
        } catch (Throwable ignored) { }
        return 0;
    }

    private void publishSnapshot(final AdasTypes.FrameState snapshot) {
        uiHandler.post(new Runnable() {
            @Override
            public void run() {
                if (released) return;
                Listener l = listener;
                if (l != null) {
                    l.onFrameState(snapshot);
                }
            }
        });
    }

    private static AdasTypes.Calibration loadCalibrationFromPrefs(SharedPreferences prefs) {
        float horizonY = prefs.getFloat("adas_horizon_y", 0.44f);
        float hoodY = prefs.getFloat("adas_hood_y", 0.86f);
        float centerX = prefs.getFloat("adas_center_x", 0.50f);
        int fovDeg = prefs.getInt("adas_fov_deg", 120);
        return new AdasTypes.Calibration(horizonY, hoodY, centerX, fovDeg);
    }
}
