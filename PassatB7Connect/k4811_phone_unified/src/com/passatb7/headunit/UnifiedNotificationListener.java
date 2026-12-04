package com.passatb7.headunit;

import android.app.Notification;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.media.MediaMetadata;
import android.media.session.MediaController;
import android.media.session.MediaSessionManager;
import android.media.session.PlaybackState;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.service.notification.NotificationListenerService;
import android.service.notification.StatusBarNotification;
import android.text.TextUtils;
import java.util.List;

/**
 * Combined NotificationListenerService:
 * 1) Bridges ViVi Music / active media metadata to Passat B7 MFA+ cluster.
 * 2) Captures local VoIP incoming call names (Messenger/WhatsApp/Viber/Telegram).
 */
public class UnifiedNotificationListener extends NotificationListenerService
        implements MediaSessionManager.OnActiveSessionsChangedListener {

    private static final String ACTION_CHANGE_SOURCE = "com.nwd.action.ACTION_CHANGE_SOURCE";
    private static final String ACTION_SEND_MEDIA_PLAY_INFO = "com.nwd.action.send_media_play_info";
    private static final String ACTION_SEND_MEDIA_PLAY_TIME = "com.nwd.action.send_media_play_time";
    private static final String PREFERRED_PLAYER = "com.vivi.vivimusic";

    public static volatile String sLastTrackStatus = "Waiting for media session...";

    private Handler handler;
    private MediaSessionManager sessionManager;
    private MediaController activeController;
    private ComponentName componentName;
    private int trackCounter = 0;
    private String lastTrackKey = "";
    private boolean sourceAnnounced = false;

    private final MediaController.Callback controllerCallback = new MediaController.Callback() {
        @Override public void onPlaybackStateChanged(PlaybackState state) { dispatchMediaUpdate(true); }
        @Override public void onMetadataChanged(MediaMetadata metadata) { dispatchMediaUpdate(true); }
    };

    private final Runnable tickRunnable = new Runnable() {
        @Override
        public void run() {
            dispatchMediaUpdate(false);
            if (handler != null) handler.postDelayed(this, 1000L);
        }
    };

    @Override
    public void onCreate() {
        super.onCreate();
        handler = new Handler(Looper.getMainLooper());
        componentName = new ComponentName(this, UnifiedNotificationListener.class);
        ensureMasterRunning();
        initMediaBridge();
    }

    @Override
    public void onListenerConnected() {
        super.onListenerConnected();
        ensureMasterRunning();
        initMediaBridge();
    }

    private void ensureMasterRunning() {
        try {
            Intent svc = new Intent(this, HeadunitMasterService.class);
            if (Build.VERSION.SDK_INT >= 26) startForegroundService(svc);
            else startService(svc);
        } catch (Throwable ignored) {}
    }

    @Override
    public void onDestroy() {
        if (handler != null) handler.removeCallbacksAndMessages(null);
        if (sessionManager != null) {
            try { sessionManager.removeOnActiveSessionsChangedListener(this); } catch (Throwable ignored) {}
        }
        if (activeController != null) {
            try { activeController.unregisterCallback(controllerCallback); } catch (Throwable ignored) {}
        }
        super.onDestroy();
    }

    @Override
    public void onNotificationPosted(StatusBarNotification sbn) {
        if (sbn == null || sbn.getNotification() == null) return;
        String pkg = sbn.getPackageName();
        String appLabel = mapVoipPackage(pkg);
        if (appLabel == null) return;

        Notification n = sbn.getNotification();
        Bundle extras = n.extras;
        if (extras == null) return;

        String title = getText(extras, Notification.EXTRA_TITLE);
        String text = getText(extras, Notification.EXTRA_TEXT);
        boolean isCallLike = Notification.CATEGORY_CALL.equals(n.category)
                || containsCallHint(text)
                || containsCallHint(title)
                || (n.actions != null && n.actions.length >= 2 && containsAnswerAction(n));
        if (!isCallLike) return;

        String caller = !TextUtils.isEmpty(title) ? title : text;
        if (TextUtils.isEmpty(caller)) return;

        Intent i = new Intent(this, HeadunitMasterService.class);
        i.setAction(HeadunitMasterService.ACTION_LOCAL_VOIP_EVENT);
        i.putExtra("app", appLabel);
        i.putExtra("name", caller);
        i.putExtra("state", "RINGING");
        if (Build.VERSION.SDK_INT >= 26) startForegroundService(i);
        else startService(i);
    }

    private void initMediaBridge() {
        try {
            if (sessionManager == null) {
                sessionManager = (MediaSessionManager) getSystemService(Context.MEDIA_SESSION_SERVICE);
            }
            if (sessionManager != null) {
                sessionManager.removeOnActiveSessionsChangedListener(this);
                sessionManager.addOnActiveSessionsChangedListener(this, componentName, handler);
                onActiveSessionsChanged(sessionManager.getActiveSessions(componentName));
            }
        } catch (SecurityException e) {
            sLastTrackStatus = "Grant Notification Access for ViVi MFA+";
        } catch (Throwable t) {
            sLastTrackStatus = "Media bridge error: " + t.getMessage();
        }
        if (handler != null) {
            handler.removeCallbacks(tickRunnable);
            handler.postDelayed(tickRunnable, 1000L);
        }
    }

    @Override
    public void onActiveSessionsChanged(List<MediaController> controllers) {
        MediaController chosen = pickController(controllers);
        if (activeController != null && activeController != chosen) {
            try { activeController.unregisterCallback(controllerCallback); } catch (Throwable ignored) {}
        }
        activeController = chosen;
        if (activeController != null) {
            try { activeController.registerCallback(controllerCallback, handler); } catch (Throwable ignored) {}
            dispatchMediaUpdate(true);
        } else {
            sourceAnnounced = false;
            sLastTrackStatus = "No active media player";
            HeadunitMasterService.TELEMETRY.mediaTrack = "";
        }
    }

    private MediaController pickController(List<MediaController> controllers) {
        if (controllers == null || controllers.isEmpty()) return null;
        MediaController fallbackPlaying = null;
        MediaController preferredAny = null;
        for (MediaController mc : controllers) {
            String pkg = mc.getPackageName();
            PlaybackState st = mc.getPlaybackState();
            boolean playing = st != null && st.getState() == PlaybackState.STATE_PLAYING;
            if (PREFERRED_PLAYER.equals(pkg)) {
                if (playing) return mc;
                if (preferredAny == null) preferredAny = mc;
            } else if (playing && fallbackPlaying == null) {
                fallbackPlaying = mc;
            }
        }
        if (fallbackPlaying != null) return fallbackPlaying;
        if (preferredAny != null) return preferredAny;
        return controllers.get(0);
    }

    private void dispatchMediaUpdate(boolean forceInfo) {
        if (activeController == null) return;
        PlaybackState state = activeController.getPlaybackState();
        if (state == null || state.getState() != PlaybackState.STATE_PLAYING) return;
        MediaMetadata meta = activeController.getMetadata();
        String title = "";
        String artist = "";
        long duration = 0L;
        int queueIdx = -1;
        if (meta != null) {
            CharSequence t = meta.getText(MediaMetadata.METADATA_KEY_TITLE);
            CharSequence a = meta.getText(MediaMetadata.METADATA_KEY_ARTIST);
            if (t != null) title = t.toString();
            if (a != null) artist = a.toString();
            duration = meta.getLong(MediaMetadata.METADATA_KEY_DURATION);
            long num = meta.getLong(MediaMetadata.METADATA_KEY_TRACK_NUMBER);
            if (num > 0) queueIdx = (int) (num - 1);
        }
        if (title.isEmpty()) title = activeController.getPackageName();

        String trackKey = title + "\0" + artist;
        boolean trackChanged = !trackKey.equals(lastTrackKey);
        if (trackChanged) {
            lastTrackKey = trackKey;
            trackCounter = (queueIdx >= 0) ? queueIdx : ((trackCounter + 1) % 99);
        }
        int idx0 = (queueIdx >= 0) ? queueIdx : trackCounter;

        if (!sourceAnnounced) {
            Intent srcIntent = new Intent(ACTION_CHANGE_SOURCE);
            srcIntent.putExtra("extra_source_id", (byte) -128);
            sendBroadcast(srcIntent);
            sourceAnnounced = true;
        }

        if (trackChanged || forceInfo) {
            Intent infoIntent = new Intent(ACTION_SEND_MEDIA_PLAY_INFO);
            infoIntent.putExtra("extra_media_app_id", 0);
            infoIntent.putExtra("extra_media_current_position", idx0);
            infoIntent.putExtra("extra_media_total_size", 99);
            infoIntent.putExtra("extra_media_source", 2);
            infoIntent.putExtra("extra_media_name", title);
            infoIntent.putExtra("extra_media_artist", artist);
            sendBroadcast(infoIntent);
        }

        long posMs = state.getPosition();
        if (state.getLastPositionUpdateTime() > 0L) {
            long delta = SystemClock.elapsedRealtime() - state.getLastPositionUpdateTime();
            posMs += (long) (delta * state.getPlaybackSpeed());
        }
        if (posMs < 0L) posMs = 0L;
        if (duration > 0L && posMs > duration) posMs = duration;

        Intent timeIntent = new Intent(ACTION_SEND_MEDIA_PLAY_TIME);
        timeIntent.putExtra("extra_meida_duration", posMs);
        timeIntent.putExtra("extra_media_total_time", duration);
        sendBroadcast(timeIntent);

        long sec = posMs / 1000L;
        sLastTrackStatus = String.format("#%d %s - %s (%02d:%02d)",
                idx0 + 1, title, artist.isEmpty() ? "?" : artist, sec / 60L, sec % 60L);
        HeadunitMasterService.TELEMETRY.mediaTrack = (artist.isEmpty() ? "" : artist + " - ") + title;
    }

    private static String getText(Bundle b, String key) {
        CharSequence cs = b.getCharSequence(key);
        return cs == null ? "" : cs.toString().trim();
    }

    private static String mapVoipPackage(String pkg) {
        if ("com.facebook.orca".equals(pkg) || "com.facebook.mlite".equals(pkg)) return "Messenger";
        if ("com.whatsapp".equals(pkg) || "com.whatsapp.w4b".equals(pkg)) return "WhatsApp";
        if ("com.viber.voip".equals(pkg)) return "Viber";
        if ("org.telegram.messenger".equals(pkg)) return "Telegram";
        return null;
    }

    private static boolean containsCallHint(String s) {
        if (TextUtils.isEmpty(s)) return false;
        String l = s.toLowerCase();
        return l.contains("calling") || l.contains("incoming") || l.contains("video chat")
                || l.contains("voice call") || l.contains("poziv") || l.contains("zove");
    }

    private static boolean containsAnswerAction(Notification n) {
        for (Notification.Action a : n.actions) {
            if (a != null && a.title != null) {
                String t = a.title.toString().toLowerCase();
                if (t.contains("answer") || t.contains("accept") || t.contains("decline")
                        || t.contains("javi") || t.contains("odbij")) return true;
            }
        }
        return false;
    }
}
