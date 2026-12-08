package com.passatb7.callersync;

import android.Manifest;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.job.JobInfo;
import android.app.job.JobParameters;
import android.app.job.JobScheduler;
import android.app.job.JobService;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.os.Build;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Guaranteed Doze-resilient background JobService polling Firestore telemetry & critical alerts
 * (Shock, Valet breach, Low Battery <11.7V, Door Open) when Phone app & MQTT are closed.
 */
public class CloudAlertJobService extends JobService {
    private static final int JOB_ID = 48120;
    private static final String PREFS = "passatb7_bg_alerts";
    private static final java.util.concurrent.atomic.AtomicInteger NOTIF_SEQ = new java.util.concurrent.atomic.AtomicInteger(107);
    private volatile Thread worker;
    private volatile boolean cancelled = false;

    public static void schedule(Context ctx) {
        try {
            JobScheduler js = (JobScheduler) ctx.getSystemService(Context.JOB_SCHEDULER_SERVICE);
            if (js == null) return;
            if (js.getPendingJob(JOB_ID) != null) return;
            JobInfo.Builder b = new JobInfo.Builder(JOB_ID, new ComponentName(ctx, CloudAlertJobService.class))
                    .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                    .setPeriodic(15 * 60_000L)
                    .setPersisted(true);
            js.schedule(b.build());
        } catch (Throwable ignored) {}
    }

    @Override
    public boolean onStartJob(final JobParameters params) {
        cancelled = false;
        worker = new Thread(new Runnable() {
            @Override public void run() {
                try {
                    if (!cancelled && FirebaseCloudClient.isSignedIn(CloudAlertJobService.this)) {
                        SharedPreferences sp = getSharedPreferences(PREFS, MODE_PRIVATE);
                        JSONObject live = FirebaseCloudClient.getUserDoc(CloudAlertJobService.this, "telemetry/live");
                        if (!cancelled && live != null) {
                            double v = live.optDouble("volt", 0.0);
                            if (v > 4.0 && v < 11.7) {
                                long lastLow = sp.getLong("last_low_v_ms", 0L);
                                if (System.currentTimeMillis() - lastLow > 3600_000L) {
                                    sp.edit().putLong("last_low_v_ms", System.currentTimeMillis()).apply();
                                    pushAlert("Battery Low (" + String.format(java.util.Locale.US, "%.1f V", v) + ")",
                                            "Car battery dropped below 11.7V while parked.");
                                }
                            }
                            int curValet = live.optInt("valetAlerts", 0);
                            int prevValet = sp.getInt("last_valet_alerts", 0);
                            if (curValet == 0 && prevValet > 0) {
                                sp.edit().putInt("last_valet_alerts", 0).apply();
                            } else if (curValet > prevValet) {
                                sp.edit().putInt("last_valet_alerts", curValet).apply();
                                pushAlert("Valet Mode Alert (#" + curValet + ")",
                                        "Speed/RPM/Fence limit exceeded while in Valet Mode.");
                            }
                        }
                        if (cancelled) return;
                        JSONArray logs = FirebaseCloudClient.listUserCollectionOrderedStrict(
                                CloudAlertJobService.this, "event_logs", "ts", true, 15);
                        if (!cancelled && logs != null) {
                            long lastTs = sp.getLong("last_log_ts", 0L);
                            long maxTs = lastTs;
                            boolean firstSeed = (lastTs == 0L);
                            for (int i = 0; i < logs.length(); i++) {
                                JSONObject l = logs.optJSONObject(i);
                                if (l == null) continue;
                                long ts = l.optLong("ts", 0L);
                                String tag = l.optString("tag", "");
                                if (!firstSeed && ts > lastTs && ("SHOCK".equals(tag) || "VALET".equals(tag) || "SENTRY".equals(tag) || "WARN".equals(l.optString("level")))) {
                                    pushAlert("Passat B7 " + tag, l.optString("msg", "Alert logged"));
                                }
                                if (ts > maxTs) maxTs = ts;
                            }
                            if (maxTs > lastTs) sp.edit().putLong("last_log_ts", maxTs).apply();
                            else if (firstSeed) sp.edit().putLong("last_log_ts", System.currentTimeMillis()).apply();
                        }
                    }
                } catch (Throwable ignored) {
                } finally {
                    worker = null;
                    if (!cancelled) {
                        jobFinished(params, false);
                    }
                }
            }
        }, "Pb7CloudAlertJob");
        worker.start();
        return true;
    }

    @Override
    public boolean onStopJob(JobParameters params) {
        cancelled = true;
        Thread w = worker;
        worker = null;
        if (w != null) w.interrupt();
        return true;
    }

    private void pushAlert(String title, String body) {
        try {
            if (Build.VERSION.SDK_INT >= 33
                    && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                return;
            }
            NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm == null || !nm.areNotificationsEnabled()) return;
            String ch = "passatb7_bg_alerts";
            if (Build.VERSION.SDK_INT >= 26) {
                nm.createNotificationChannel(new NotificationChannel(ch, "Passat B7 Cloud Alerts", NotificationManager.IMPORTANCE_HIGH));
            }
            PendingIntent pi = PendingIntent.getActivity(this, 48120, new Intent(this, MainActivity.class),
                    PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
            Notification.Builder nb = Build.VERSION.SDK_INT >= 26 ? new Notification.Builder(this, ch) : new Notification.Builder(this);
            nb.setSmallIcon(R.drawable.ic_vw_logo)
                    .setContentTitle(title)
                    .setContentText(body)
                    .setAutoCancel(true)
                    .setContentIntent(pi);
            nm.notify(NOTIF_SEQ.incrementAndGet(), nb.build());
        } catch (Throwable ignored) {}
    }
}
