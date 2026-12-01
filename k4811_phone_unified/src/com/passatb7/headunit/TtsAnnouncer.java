package com.passatb7.headunit;

import android.content.Context;
import android.speech.tts.TextToSpeech;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

/** Spoken Headunit TTS Voice Alerts with per-topic anti-spam cooldowns. */
public final class TtsAnnouncer implements TextToSpeech.OnInitListener {
    private static final String PREFS = "passatb7_tts_prefs";

    private final Context ctx;
    private TextToSpeech tts;
    private volatile boolean ready = false;
    private final Map<String, Long> cooldowns = new HashMap<>();
    private boolean prevRegen = false;
    private boolean startupGreetDone = false;

    public TtsAnnouncer(Context ctx) {
        this.ctx = ctx.getApplicationContext();
        try {
            tts = new TextToSpeech(this.ctx, this);
        } catch (Throwable ignored) {}
    }

    public static boolean isEnabled(Context ctx) {
        return ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean("tts_enabled", true);
    }

    public static void setEnabled(Context ctx, boolean en) {
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean("tts_enabled", en).apply();
    }

    @Override
    public void onInit(int status) {
        if (status == TextToSpeech.SUCCESS && tts != null) {
            try { tts.setLanguage(Locale.US); } catch (Throwable ignored) {}
            ready = true;
        }
    }

    public void checkTelemetryAlerts(CarTelemetry t) {
        if (!isEnabled(ctx) || t == null) return;
        long now = System.currentTimeMillis();

        if (!startupGreetDone && (t.canAccOn == 1 || t.effectiveRpm() > 400)) {
            startupGreetDone = true;
            if (t.canWasherLow == 1) speak("washer", "Low windshield washer fluid", 300_000L);
            else if (t.canOilLowWarning == 1) speak("oil", "Warning, check engine oil level", 120_000L);
            else if (t.lastCrankMinVolt > 1f && t.lastCrankMinVolt < 9.5f) {
                speak("batt", "Battery cranking voltage weak", 300_000L);
            }
        }
        if (t.dpfRegenActive && !prevRegen) {
            speak("dpf", "Active DPF regeneration started. Keep driving if possible.", 600_000L);
        } else if (!t.dpfRegenActive && t.dpfPassiveHint != null && !t.dpfPassiveHint.isEmpty() && t.effectiveSpeedKmh() > 65f) {
            speak("dpf_passive", "Exhaust warm enough for passive DPF clean. Hold above 2000 RPM.", 900_000L);
        }
        prevRegen = t.dpfRegenActive;

        if (t.speedLimitWarnKmh >= 30 && t.effectiveSpeedKmh() > t.speedLimitWarnKmh + 2f) {
            speak("spd_lim", String.format(Locale.US, "Speed %.0f, over %d limit", t.effectiveSpeedKmh(), t.speedLimitWarnKmh), 18_000L);
        }
        if ("Cold".equals(t.oilWarmupState) && t.tdiCoachLevel == 2) {
            speak("cold_boost", "Engine oil still cold, ease off boost", 90_000L);
        }

        if (t.effectiveSpeedKmh() > 12f && t.doorMask != 0) {
            speak("door", "Warning, door is open while moving", 30_000L);
        }
        if (t.hazardAlert != null && !t.hazardAlert.isEmpty()) {
            speak("hazard", t.hazardAlert.replace("⚠️", "Caution,"), 35_000L);
        }
        if (t.borderVignetteAlert != null && t.borderVignetteAlert.startsWith("⚠️")) {
            speak("border", t.borderVignetteAlert.replace("⚠️", "Border alert,"), 600_000L);
        }
    }

    public synchronized void speak(String key, String text, long minCooldownMs) {
        if (!ready || tts == null || !isEnabled(ctx)) return;
        long now = System.currentTimeMillis();
        Long last = cooldowns.get(key);
        if (last != null && (now - last) < minCooldownMs) return;
        cooldowns.put(key, now);
        try {
            tts.speak(text, TextToSpeech.QUEUE_ADD, null, "pb7_" + key + "_" + now);
        } catch (Throwable ignored) {}
    }

    public synchronized void shutdown() {
        ready = false;
        if (tts != null) {
            try { tts.stop(); tts.shutdown(); } catch (Throwable ignored) {}
            tts = null;
        }
    }
}
