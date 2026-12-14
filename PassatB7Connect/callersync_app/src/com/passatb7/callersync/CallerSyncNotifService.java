package com.passatb7.callersync;

import android.Manifest;
import android.app.Notification;
import android.app.PendingIntent;
import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.service.notification.NotificationListenerService;
import android.service.notification.StatusBarNotification;
import android.telecom.TelecomManager;
import android.text.TextUtils;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/**
 * Listens for BOTH:
 * 1) Active VoIP/Phone calls -> Car Caller Modal + Hangup Action Intent cache
 * 2) Regular phone notifications -> Car Bubble Overlay over Bluetooth/UDP
 */
public class CallerSyncNotifService extends NotificationListenerService {
    private final Map<String, String> activeCallKeys = new HashMap<>();
    private static final Map<String, PendingIntent> ACTIVE_END_INTENTS = new HashMap<>();
    private final Handler handler = new Handler(Looper.getMainLooper());
    private String lastNotifSig = "";
    private long lastNotifMs = 0L;

    private static final Set<String> IGNORED_PKGS = new HashSet<>();
    static {
        IGNORED_PKGS.add("android");
        IGNORED_PKGS.add("com.android.systemui");
        IGNORED_PKGS.add("com.android.providers.downloads");
        IGNORED_PKGS.add("com.google.android.gms");
        IGNORED_PKGS.add("com.passatb7.callersync");
        IGNORED_PKGS.add("com.tailscale.ipn");
    }

    @Override
    public void onNotificationPosted(StatusBarNotification sbn) {
        if (sbn == null || sbn.getNotification() == null) return;
        String pkg = sbn.getPackageName();
        Notification n = sbn.getNotification();
        Bundle ex = n.extras;
        if (ex == null) return;

        String title = getStr(ex, Notification.EXTRA_TITLE);
        String text = getStr(ex, Notification.EXTRA_TEXT);
        if (TextUtils.isEmpty(text)) text = getStr(ex, Notification.EXTRA_BIG_TEXT);

        // 1) Handle incoming / ongoing VoIP & Cellular calls first
        String voipApp = resolveSupportedCallApp(pkg, n);
        if (voipApp != null && isCallNotification(n, title, text)) {
            PendingIntent endPi = findEndCallAction(n);
            if (endPi != null) {
                synchronized (ACTIVE_END_INTENTS) { ACTIVE_END_INTENTS.put(sbn.getKey(), endPi); }
            }
            String caller = cleanCallerName(title, text);
            boolean isIncomingRing = isIncomingRingNotification(n, title, text);
            activeCallKeys.put(sbn.getKey(), voipApp);
            if (isIncomingRing && !TextUtils.isEmpty(caller)) {
                CarDispatcher.sendAsync(this, voipApp, caller, "", "RINGING");
            }
            return;
        }

        // 2) Forward regular notifications as floating Car Bubbles over Bluetooth/UDP
        if (!CarDispatcher.isNotifForwardEnabled(this)) return;
        if (IGNORED_PKGS.contains(pkg)) return;
        if (n.visibility == Notification.VISIBILITY_PRIVATE || n.visibility == Notification.VISIBILITY_SECRET) return;
        if ((n.flags & Notification.FLAG_ONGOING_EVENT) != 0) return;
        if ((n.flags & Notification.FLAG_FOREGROUND_SERVICE) != 0) return;
        if (Notification.CATEGORY_TRANSPORT.equals(n.category)
                || Notification.CATEGORY_PROGRESS.equals(n.category)
                || Notification.CATEGORY_SERVICE.equals(n.category)) return;
        if (TextUtils.isEmpty(title) && TextUtils.isEmpty(text)) return;

        long now = System.currentTimeMillis();
        String sig = pkg + "\0" + title + "\0" + text;
        if (sig.equals(lastNotifSig) && (now - lastNotifMs) < 3500L) return;
        lastNotifSig = sig;
        lastNotifMs = now;

        String label = resolveAppLabel(pkg);
        CarDispatcher.sendNotificationAsync(this, pkg, label, title, text, sbn.getPostTime());
    }

    @Override
    public void onNotificationRemoved(StatusBarNotification sbn) {
        if (sbn == null) return;
        synchronized (ACTIVE_END_INTENTS) { ACTIVE_END_INTENTS.remove(sbn.getKey()); }
        String appName = activeCallKeys.remove(sbn.getKey());
        if (appName != null && activeCallKeys.isEmpty()) {
            CarDispatcher.sendAsync(this, appName, "", "", "END");
            handler.postDelayed(new Runnable() {
                @Override public void run() { CallLogSyncHelper.syncNowAsync(CallerSyncNotifService.this, true); }
            }, 1800L);
        }
    }

    /** Ends active cellular or VoIP call on the phone via TelecomManager and/or call notification action. */
    public static boolean tryEndActiveCall(Context ctx) {
        boolean ended = false;
        if (Build.VERSION.SDK_INT >= 28 && ctx != null
                && ctx.checkSelfPermission(Manifest.permission.ANSWER_PHONE_CALLS) == PackageManager.PERMISSION_GRANTED) {
            try {
                TelecomManager tm = (TelecomManager) ctx.getSystemService(Context.TELECOM_SERVICE);
                if (tm != null && tm.isInCall()) {
                    ended = tm.endCall();
                }
            } catch (Throwable ignored) {}
        }
        synchronized (ACTIVE_END_INTENTS) {
            for (PendingIntent pi : ACTIVE_END_INTENTS.values()) {
                if (pi != null) {
                    try {
                        pi.send();
                        ended = true;
                    } catch (Throwable ignored) {}
                }
            }
        }
        return ended;
    }

    private String resolveAppLabel(String pkg) {
        try {
            PackageManager pm = getPackageManager();
            ApplicationInfo ai = pm.getApplicationInfo(pkg, 0);
            CharSequence l = pm.getApplicationLabel(ai);
            if (l != null && l.length() > 0) return l.toString();
        } catch (Throwable ignored) {}
        return pkg;
    }

    private static String getStr(Bundle b, String key) {
        CharSequence cs = b.getCharSequence(key);
        return cs == null ? "" : cs.toString().trim();
    }

    private static String resolveSupportedCallApp(String pkg, Notification n) {
        if ("com.facebook.orca".equals(pkg) || "com.facebook.mlite".equals(pkg)) return "Messenger";
        if ("com.whatsapp".equals(pkg) || "com.whatsapp.w4b".equals(pkg)) return "WhatsApp";
        if ("com.viber.voip".equals(pkg)) return "Viber";
        if ("org.telegram.messenger".equals(pkg) || "org.telegram.plus".equals(pkg)) return "Telegram";
        if ("org.thoughtcrime.securesms".equals(pkg)) return "Signal";
        if ("com.skype.raider".equals(pkg)) return "Skype";
        if (Notification.CATEGORY_CALL.equals(n.category)) return "Phone";
        return null;
    }

    private static PendingIntent findEndCallAction(Notification n) {
        if (n == null || n.actions == null) return null;
        for (Notification.Action a : n.actions) {
            if (a == null || a.title == null || a.actionIntent == null) continue;
            String t = a.title.toString().toLowerCase();
            if (t.contains("decline") || t.contains("reject") || t.contains("hang")
                    || t.contains("end") || t.contains("dismiss")
                    || t.contains("odbij") || t.contains("prekini") || t.contains("zavr")) {
                return a.actionIntent;
            }
        }
        return null;
    }

    private static boolean isIncomingRingNotification(Notification n, String title, String text) {
        String combined = (title + " " + text).toLowerCase();
        if (combined.contains("dialing") || combined.contains("ongoing") || combined.contains("u toku")
                || combined.contains("pozivanje")) {
            return false;
        }
        if (n.actions != null && n.actions.length >= 2) {
            for (Notification.Action a : n.actions) {
                if (a != null && a.title != null) {
                    String t = a.title.toString().toLowerCase();
                    if (t.contains("answer") || t.contains("accept") || t.contains("javi")) return true;
                }
            }
        }
        return combined.contains("incoming") || combined.contains("is calling")
                || combined.contains("dolazni poziv") || combined.contains("ringing");
    }

    private static boolean isCallNotification(Notification n, String title, String text) {
        if (Notification.CATEGORY_CALL.equals(n.category)) return true;
        if (n.actions != null && n.actions.length >= 1) {
            for (Notification.Action a : n.actions) {
                if (a != null && a.title != null) {
                    String t = a.title.toString().toLowerCase();
                    if (t.contains("answer") || t.contains("accept") || t.contains("decline")
                            || t.contains("reject") || t.contains("hang") || t.contains("end call")
                            || t.contains("javi") || t.contains("odbij") || t.contains("prekini")) {
                        return true;
                    }
                }
            }
        }
        String combined = (title + " " + text).toLowerCase();
        return combined.contains("incoming call") || combined.contains("incoming voice")
                || combined.contains("incoming video") || combined.contains("calling...")
                || combined.contains("is calling") || combined.contains("dolazni poziv")
                || combined.contains("ongoing call") || combined.contains("dialing")
                || combined.contains("poziv u toku");
    }

    private static String cleanCallerName(String title, String text) {
        String candidate = !TextUtils.isEmpty(title) ? title : text;
        if (candidate.startsWith("Incoming call from ")) {
            candidate = candidate.substring("Incoming call from ".length());
        }
        if (candidate.endsWith(" is calling")) {
            candidate = candidate.substring(0, candidate.length() - " is calling".length());
        }
        return candidate.trim();
    }
}
