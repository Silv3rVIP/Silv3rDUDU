package com.passatb7.headunit;

import android.content.Context;
import android.media.AudioAttributes;
import android.media.AudioFocusRequest;
import android.media.AudioFormat;
import android.media.AudioManager;
import android.media.AudioTrack;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.speech.tts.TextToSpeech;
import android.speech.tts.UtteranceProgressListener;
import android.text.TextUtils;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadFactory;

/**
 * Spoken Headunit TTS Voice Alerts routed explicitly through K4811 STREAM_MUSIC + AudioFocus,
 * with automatic multi-engine discovery/retry and PCM AudioTrack chime fallback when TTS data is absent.
 */
public final class TtsAnnouncer implements TextToSpeech.OnInitListener {
    private static final String PREFS = "passatb7_tts_prefs";

    private final Context ctx;
    private final AudioManager audioMgr;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final ExecutorService audioExec = Executors.newSingleThreadExecutor(new ThreadFactory() {
        @Override public Thread newThread(Runnable r) {
            Thread t = new Thread(r, "Pb7TtsAudio");
            t.setDaemon(true);
            return t;
        }
    });

    private TextToSpeech tts;
    private volatile boolean ready = false;
    private volatile boolean initializing = false;
    private volatile long lastInitAttemptMs = 0L;
    private volatile String activeEnginePkg = "";
    private volatile String activeLocaleStr = "";
    private volatile String diagStatus = "Initializing";
    private final Set<String> failedEngines = new HashSet<>();
    private final Map<String, Long> cooldowns = new HashMap<>();
    private boolean prevRegen = false;
    private boolean startupGreetDone = false;

    private String pendingText = null;
    private String pendingKey = null;
    private AudioFocusRequest focusReq = null;
    private final Runnable releaseFocusTask = new Runnable() {
        @Override public void run() { abandonAudioFocus(); }
    };

    public TtsAnnouncer(Context ctx) {
        this.ctx = ctx.getApplicationContext();
        this.audioMgr = (AudioManager) this.ctx.getSystemService(Context.AUDIO_SERVICE);
        initTtsEngine(null);
    }

    public static boolean isEnabled(Context ctx) {
        return ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean("tts_enabled", true);
    }

    public static void setEnabled(Context ctx, boolean en) {
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean("tts_enabled", en).apply();
    }

    public String getDiagStatus() {
        return diagStatus;
    }

    private void initTtsEngine(final String explicitEnginePkg) {
        long now = System.currentTimeMillis();
        if (initializing && (now - lastInitAttemptMs) < 12_000L) return;
        initializing = true;
        lastInitAttemptMs = now;

        Runnable initRun = new Runnable() {
            @Override public void run() {
                try {
                    if (tts != null) {
                        try { tts.stop(); tts.shutdown(); } catch (Throwable ignored) {}
                        tts = null;
                    }
                    ready = false;
                    activeEnginePkg = explicitEnginePkg != null ? explicitEnginePkg : "";
                    diagStatus = explicitEnginePkg != null
                            ? ("Binding " + shortPkg(explicitEnginePkg))
                            : "Binding TTS";
                    tts = (explicitEnginePkg != null && !explicitEnginePkg.isEmpty())
                            ? new TextToSpeech(ctx, TtsAnnouncer.this, explicitEnginePkg)
                            : new TextToSpeech(ctx, TtsAnnouncer.this);
                } catch (Throwable t) {
                    initializing = false;
                    ready = false;
                    diagStatus = "TTS unavailable (chime active)";
                }
            }
        };
        if (Looper.myLooper() == Looper.getMainLooper()) {
            initRun.run();
        } else {
            mainHandler.post(initRun);
        }
    }

    @Override
    public void onInit(int status) {
        initializing = false;
        if (status != TextToSpeech.SUCCESS || tts == null) {
            if (!activeEnginePkg.isEmpty()) failedEngines.add(activeEnginePkg);
            tryNextAvailableEngine("Init failed (" + status + ")");
            return;
        }

        String curDef = "";
        try { curDef = tts.getDefaultEngine(); } catch (Throwable ignored) {}
        if (activeEnginePkg.isEmpty() && curDef != null) activeEnginePkg = curDef;

        Locale[] locales = {Locale.US, Locale.UK, Locale.ENGLISH, Locale.getDefault()};
        boolean langOk = false;
        for (Locale loc : locales) {
            if (loc == null) continue;
            try {
                int r = tts.setLanguage(loc);
                if (r != TextToSpeech.LANG_MISSING_DATA && r != TextToSpeech.LANG_NOT_SUPPORTED) {
                    activeLocaleStr = loc.toLanguageTag();
                    langOk = true;
                    break;
                }
            } catch (Throwable ignored) {}
        }

        if (!langOk) {
            if (!activeEnginePkg.isEmpty()) failedEngines.add(activeEnginePkg);
            tryNextAvailableEngine("Missing voice data");
            return;
        }

        try {
            if (Build.VERSION.SDK_INT >= 21) {
                AudioAttributes aa = new AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build();
                tts.setAudioAttributes(aa);
            }
            tts.setSpeechRate(1.0f);
            tts.setPitch(1.0f);
            tts.setOnUtteranceProgressListener(new UtteranceProgressListener() {
                @Override public void onStart(String utteranceId) {}
                @Override public void onDone(String utteranceId) {
                    mainHandler.removeCallbacks(releaseFocusTask);
                    mainHandler.postDelayed(releaseFocusTask, 250L);
                }
                @Override public void onError(String utteranceId) {
                    mainHandler.removeCallbacks(releaseFocusTask);
                    mainHandler.postDelayed(releaseFocusTask, 250L);
                    playChimeAsync(true);
                }
            });
        } catch (Throwable ignored) {}

        ready = true;
        diagStatus = "Ready (" + shortPkg(activeEnginePkg)
                + (activeLocaleStr.isEmpty() ? "" : (" " + activeLocaleStr)) + ")";

        String pTxt = pendingText;
        String pKey = pendingKey;
        pendingText = null;
        pendingKey = null;
        if (pTxt != null && !pTxt.isEmpty() && isEnabled(ctx)) {
            speak(pKey != null ? pKey : "queued", pTxt, 0L);
        }
    }

    private void tryNextAvailableEngine(String reason) {
        String nextPkg = null;
        try {
            if (tts != null) {
                List<TextToSpeech.EngineInfo> engines = tts.getEngines();
                List<String> preferred = new ArrayList<>();
                List<String> others = new ArrayList<>();
                for (TextToSpeech.EngineInfo info : engines) {
                    if (info == null || TextUtils.isEmpty(info.name)) continue;
                    if (failedEngines.contains(info.name)) continue;
                    if (info.name.contains("google") || info.name.contains("pico") || info.name.contains("samsung")) {
                        preferred.add(info.name);
                    } else {
                        others.add(info.name);
                    }
                }
                if (!preferred.isEmpty()) nextPkg = preferred.get(0);
                else if (!others.isEmpty()) nextPkg = others.get(0);
            }
        } catch (Throwable ignored) {}

        if (nextPkg != null) {
            initTtsEngine(nextPkg);
        } else {
            ready = false;
            diagStatus = reason + " — chime fallback active";
        }
    }

    public void checkTelemetryAlerts(CarTelemetry t) {
        if (!isEnabled(ctx) || t == null) return;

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
        if (!isEnabled(ctx) || text == null || text.trim().isEmpty()) return;
        long now = System.currentTimeMillis();
        Long last = cooldowns.get(key);
        if (minCooldownMs > 0L && last != null && (now - last) < minCooldownMs) return;
        cooldowns.put(key, now);

        boolean urgent = "oil".equals(key) || "door".equals(key) || "hazard".equals(key)
                || "spd_lim".equals(key) || "dpf".equals(key) || "cold_boost".equals(key);

        if (!ready || tts == null) {
            pendingKey = key;
            pendingText = text;
            playChimeAsync(urgent);
            if (!initializing && (now - lastInitAttemptMs) >= 8_000L) {
                failedEngines.clear();
                initTtsEngine(null);
            }
            return;
        }

        try {
            requestDuckFocus();
            if (urgent) {
                playChimeAsync(true);
            }
            Bundle params = new Bundle();
            params.putInt(TextToSpeech.Engine.KEY_PARAM_STREAM, AudioManager.STREAM_MUSIC);
            params.putFloat(TextToSpeech.Engine.KEY_PARAM_VOLUME, 1.0f);
            String uttId = "pb7_" + key + "_" + now;
            int rc = tts.speak(text, TextToSpeech.QUEUE_ADD, params, uttId);
            if (rc != TextToSpeech.SUCCESS) {
                playChimeAsync(urgent);
                ready = false;
                initTtsEngine(null);
            } else {
                mainHandler.removeCallbacks(releaseFocusTask);
                mainHandler.postDelayed(releaseFocusTask, 7_000L);
            }
        } catch (Throwable ignored) {
            playChimeAsync(urgent);
        }
    }

    public String testAlertNow() {
        if (!isEnabled(ctx)) {
            setEnabled(ctx, true);
            HeadunitMasterService.TELEMETRY.ttsEnabled = true;
        }
        playChimeAsync(false);
        if (ready && tts != null) {
            speak("manual_test", "Passat B7 voice alerts are active.", 0L);
        } else {
            pendingKey = "manual_test";
            pendingText = "Passat B7 voice alerts are active.";
            failedEngines.clear();
            initTtsEngine(null);
        }
        return diagStatus;
    }

    private void requestDuckFocus() {
        if (audioMgr == null) return;
        try {
            if (Build.VERSION.SDK_INT >= 26) {
                if (focusReq == null) {
                    AudioAttributes aa = new AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_MEDIA)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                            .build();
                    focusReq = new AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
                            .setAudioAttributes(aa)
                            .build();
                }
                audioMgr.requestAudioFocus(focusReq);
            } else {
                audioMgr.requestAudioFocus(null, AudioManager.STREAM_MUSIC, AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK);
            }
        } catch (Throwable ignored) {}
    }

    private void abandonAudioFocus() {
        if (audioMgr == null) return;
        try {
            if (Build.VERSION.SDK_INT >= 26 && focusReq != null) {
                audioMgr.abandonAudioFocusRequest(focusReq);
            } else {
                audioMgr.abandonAudioFocus(null);
            }
        } catch (Throwable ignored) {}
    }

    private void playChimeAsync(final boolean urgent) {
        if (audioExec.isShutdown()) return;
        audioExec.execute(new Runnable() {
            @Override public void run() {
                AudioTrack track = null;
                try {
                    requestDuckFocus();
                    int sampleRate = 24000;
                    double[] freqs = urgent ? new double[]{880.0, 660.0, 880.0} : new double[]{660.0, 880.0};
                    int toneMs = urgent ? 85 : 95;
                    int gapMs = 25;
                    int totalMs = freqs.length * (toneMs + gapMs);
                    int numSamples = (sampleRate * totalMs) / 1000;
                    short[] pcm = new short[numSamples];
                    int pos = 0;
                    for (double f : freqs) {
                        int toneSamples = (sampleRate * toneMs) / 1000;
                        int gapSamples = (sampleRate * gapMs) / 1000;
                        int fade = Math.max(1, toneSamples / 8);
                        for (int i = 0; i < toneSamples && pos < numSamples; i++, pos++) {
                            double env = 1.0;
                            if (i < fade) env = (double) i / fade;
                            else if (i > toneSamples - fade) env = (double) (toneSamples - i) / fade;
                            double s = Math.sin(2.0 * Math.PI * f * i / sampleRate) * env;
                            pcm[pos] = (short) (s * 20000.0);
                        }
                        pos = Math.min(numSamples, pos + gapSamples);
                    }
                    int bytes = pcm.length * 2;
                    AudioAttributes aa = new AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_MEDIA)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                            .build();
                    AudioFormat fmt = new AudioFormat.Builder()
                            .setSampleRate(sampleRate)
                            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                            .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                            .build();
                    track = new AudioTrack(aa, fmt, bytes, AudioTrack.MODE_STATIC, AudioManager.AUDIO_SESSION_ID_GENERATE);
                    track.write(pcm, 0, pcm.length);
                    track.play();
                    Thread.sleep(totalMs + 60L);
                } catch (Throwable ignored) {
                } finally {
                    if (track != null) {
                        try { track.stop(); } catch (Throwable ignored) {}
                        try { track.release(); } catch (Throwable ignored) {}
                    }
                    mainHandler.removeCallbacks(releaseFocusTask);
                    mainHandler.postDelayed(releaseFocusTask, 400L);
                }
            }
        });
    }

    private static String shortPkg(String pkg) {
        if (pkg == null || pkg.isEmpty()) return "System";
        if (pkg.contains("google")) return "Google TTS";
        if (pkg.contains("pico")) return "Pico TTS";
        if (pkg.contains("iflytek")) return "iFlytek";
        int dot = pkg.lastIndexOf('.');
        return dot >= 0 && dot + 1 < pkg.length() ? pkg.substring(dot + 1) : pkg;
    }

    public synchronized void shutdown() {
        ready = false;
        mainHandler.removeCallbacksAndMessages(null);
        abandonAudioFocus();
        audioExec.shutdownNow();
        if (tts != null) {
            try { tts.stop(); tts.shutdown(); } catch (Throwable ignored) {}
            tts = null;
        }
    }
}
