package com.crux.launcher;

import android.annotation.TargetApi;
import android.media.AudioAttributes;
import android.speech.tts.TextToSpeech;

/** 2.50 (#118): el saludo por voz como guía de navegación (Android 5+, API 21). Aparte para que Android 4 no cargue AudioAttributes. */
@TargetApi(21)
final class VoiceModern {
    private VoiceModern() { }

    static void nav(TextToSpeech tts) {
        tts.setAudioAttributes(new AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE)
            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build());
    }
}
