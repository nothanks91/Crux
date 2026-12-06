package com.crux.launcher;

import android.content.Context;
import android.content.SharedPreferences;
import android.media.AudioManager;
import android.media.ToneGenerator;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;

/**
 * Enforces per-alert cooldowns and plays ToneGenerator chimes + optional Nav TTS
 * according to SharedPreferences("launcher") toggles.
 */
final class AdasAlertManager {

    private static final long COOLDOWN_FCW_MS  = 2500L;
    private static final long COOLDOWN_LDW_MS  = 4000L;
    private static final long COOLDOWN_PED_MS  = 2000L;
    private static final long COOLDOWN_LVDA_MS = 6000L;

    private final Context appContext;
    private final SharedPreferences prefs;
    private final Handler uiHandler = new Handler(Looper.getMainLooper());

    private ToneGenerator toneGen;
    private boolean toneInitFailed;

    private long lastFcwMs;
    private long lastLdwMs;
    private long lastPedMs;
    private long lastLvdaMs;

    AdasAlertManager(Context context) {
        this.appContext = context.getApplicationContext();
        this.prefs = appContext.getSharedPreferences("launcher", Context.MODE_PRIVATE);
    }

    void process(AdasTypes.FrameState state) {
        if (state == null) return;
        if (prefs.getBoolean("adas_mute", false)) return;

        final long now = SystemClock.elapsedRealtime();
        final boolean voice = prefs.getBoolean("adas_voice", true);

        // 1. Critical FCW (highest priority)
        if (state.fcwLevel == AdasTypes.FCW_CRITICAL && prefs.getBoolean("adas_fcw", true)) {
            if (now - lastFcwMs >= COOLDOWN_FCW_MS) {
                lastFcwMs = now;
                playTone(ToneGenerator.TONE_CDMA_ALERT_CALL_GUARD, 260);
                if (voice) {
                    speak("Brake! Vehicle ahead");
                }
            }
            return;
        }

        // 2. Pedestrian / Cyclist in safety corridor
        if (AdasTracker.hasPedestrianCorridorAlert(state) && prefs.getBoolean("adas_ped", true)) {
            if (now - lastPedMs >= COOLDOWN_PED_MS) {
                lastPedMs = now;
                playTone(ToneGenerator.TONE_CDMA_ALERT_CALL_GUARD, 220);
                if (voice) {
                    speak("Pedestrian ahead");
                }
            }
            return;
        }

        // 3. FCW Pre-Warning
        if (state.fcwLevel == AdasTypes.FCW_WARN && prefs.getBoolean("adas_fcw", true)) {
            if (now - lastFcwMs >= COOLDOWN_FCW_MS) {
                lastFcwMs = now;
                playTone(ToneGenerator.TONE_PROP_BEEP, 140);
            }
        }

        // 4. Lane Departure Warning (speed-gated >= 45 km/h in AdasTracker)
        if (state.ldwSide != AdasTypes.LDW_NONE && prefs.getBoolean("adas_ldw", true)) {
            if (now - lastLdwMs >= COOLDOWN_LDW_MS) {
                lastLdwMs = now;
                playTone(ToneGenerator.TONE_PROP_BEEP2, 180);
            }
        }

        // 5. Lead-Vehicle Departure Alert (stoplight)
        if (state.lvdaDeparted && prefs.getBoolean("adas_lvda", true)) {
            if (now - lastLvdaMs >= COOLDOWN_LVDA_MS) {
                lastLvdaMs = now;
                playTone(ToneGenerator.TONE_PROP_ACK, 180);
                if (voice) {
                    speak("Lead vehicle moving");
                }
            }
        }
    }

    private void playTone(int toneType, int durationMs) {
        if (toneInitFailed) return;
        try {
            if (toneGen == null) {
                toneGen = new ToneGenerator(AudioManager.STREAM_MUSIC, 85);
            }
            toneGen.startTone(toneType, durationMs);
        } catch (Throwable t) {
            toneInitFailed = true;
            releaseTone();
        }
    }

    private void speak(final String englishKey) {
        final String msg = I18n.t(englishKey);
        if (msg == null || msg.length() == 0) return;
        uiHandler.post(new Runnable() {
            @Override
            public void run() {
                try {
                    Nav.speakRaw(appContext, msg);
                } catch (Throwable ignored) { }
            }
        });
    }

    private void releaseTone() {
        if (toneGen != null) {
            try {
                toneGen.release();
            } catch (Throwable ignored) { }
            toneGen = null;
        }
    }

    void resetCooldowns() {
        lastFcwMs = 0L;
        lastLdwMs = 0L;
        lastPedMs = 0L;
        lastLvdaMs = 0L;
    }

    void release() {
        uiHandler.removeCallbacksAndMessages(null);
        releaseTone();
    }
}
