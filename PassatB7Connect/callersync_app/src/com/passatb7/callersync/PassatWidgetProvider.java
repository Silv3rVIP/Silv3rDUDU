package com.passatb7.callersync;

import android.app.PendingIntent;
import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProvider;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.text.TextUtils;
import android.widget.RemoteViews;
import com.passatb7.callersync.R;
import java.util.Locale;
import org.json.JSONObject;

/** 4x2 Home Screen Live Car Widget for VW Passat B7. */
public class PassatWidgetProvider extends AppWidgetProvider {
    public static final String ACTION_REFRESH = "com.passatb7.callersync.WIDGET_REFRESH";

    @Override
    public void onUpdate(Context context, AppWidgetManager mgr, int[] appWidgetIds) {
        for (int id : appWidgetIds) {
            updateOne(context, mgr, id);
        }
    }

    @Override
    public void onReceive(final Context context, Intent intent) {
        super.onReceive(context, intent);
        if (ACTION_REFRESH.equals(intent != null ? intent.getAction() : "")) {
            final PendingResult pr = goAsync();
            new Thread(new Runnable() {
                @Override public void run() {
                    try {
                        JSONObject live = AssistantApiClient.fetchLive(context, AssistantApiClient.getEffectiveHost(context));
                        if (live == null && FirebaseCloudClient.isSignedIn(context)) {
                            live = FirebaseCloudClient.getUserDoc(context, "telemetry/live");
                        }
                        if (live != null) {
                            PhoneCacheDb.get(context).putMeta("last_live_json", live.toString());
                        }
                        refreshAll(context);
                    } catch (Throwable ignored) {
                    } finally {
                        if (pr != null) try { pr.finish(); } catch (Throwable ignored) {}
                    }
                }
            }, "Pb7WidgetRefresh").start();
        }
    }

    public static void refreshAll(Context context) {
        try {
            AppWidgetManager mgr = AppWidgetManager.getInstance(context);
            int[] ids = mgr.getAppWidgetIds(new ComponentName(context, PassatWidgetProvider.class));
            for (int id : ids) updateOne(context, mgr, id);
        } catch (Throwable ignored) {}
    }

    private static void updateOne(Context ctx, AppWidgetManager mgr, int widgetId) {
        RemoteViews rv = new RemoteViews(ctx.getPackageName(), R.layout.widget_car);
        String raw = PhoneCacheDb.get(ctx).getMeta("last_live_json", "");
        double volt = 0, spd = 0, odo = 0, todayL = 0, pLat = 0, pLon = 0;
        int range = -1, doors = 0;
        String zone = "";
        boolean valet = false;
        if (!TextUtils.isEmpty(raw)) {
            try {
                JSONObject d = new JSONObject(raw);
                volt = d.optDouble("volt", 0);
                spd = d.optDouble("speed", 0);
                odo = d.optDouble("bestOdoKm", d.optDouble("canMileageKm", 0));
                todayL = d.optDouble("todayFuelLiters", 0);
                range = d.optInt("canRangeKm", -1);
                doors = d.optInt("doorMask", 0);
                pLat = d.optDouble("parkedLat", d.optDouble("lat", 0));
                pLon = d.optDouble("parkedLon", d.optDouble("lon", 0));
                zone = d.optString("activeGeofence", "");
                valet = d.optBoolean("valetActive", false);
            } catch (Throwable ignored) {}
        }
        String st = spd >= 2.0 ? String.format(Locale.US, "DRIVING %.0f km/h", spd)
                : (zone.isEmpty() ? "PARKED" : ("PARKED · " + zone));
        if (valet) st = "VALET · " + st;
        rv.setTextViewText(R.id.w_status, st);
        String battTxt = volt > 1 ? String.format(Locale.US, (volt < 11.7 ? "LOW %.1f V!" : "%.1f V"), volt) : "-- V";
        rv.setTextViewText(R.id.w_kpis, String.format(Locale.US, "%s  |  %s  |  %s",
                battTxt,
                range >= 0 ? (range + " km") : "-- km",
                doors == 0 ? "Locked/Closed" : "DOOR OPEN!"));
        String coordSub = (pLat != 0 || pLon != 0)
                ? String.format(Locale.US, "  |  %.4f,%.4f", pLat, pLon) : "";
        rv.setTextViewText(R.id.w_sub, String.format(Locale.US, "Odo %.0f km  |  Today: %.2f L%s", odo, todayL, coordSub));

        int flags = PendingIntent.FLAG_UPDATE_CURRENT | (Build.VERSION.SDK_INT >= 23 ? PendingIntent.FLAG_IMMUTABLE : 0);

        Intent openMain = new Intent(ctx, MainActivity.class);
        openMain.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        rv.setOnClickPendingIntent(R.id.widget_root, PendingIntent.getActivity(ctx, 1, openMain, flags));

        Intent openCam = new Intent(ctx, MainActivity.class);
        openCam.putExtra("extra_tab", 4);
        openCam.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        rv.setOnClickPendingIntent(R.id.w_btn_cam, PendingIntent.getActivity(ctx, 2, openCam, flags));

        Intent findCar;
        if (pLat != 0 || pLon != 0) {
            findCar = new Intent(Intent.ACTION_VIEW, Uri.parse(String.format(Locale.US, "geo:%f,%f?q=%f,%f(VW+Passat+B7)", pLat, pLon, pLat, pLon)));
            findCar.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        } else {
            findCar = new Intent(ctx, MainActivity.class);
            findCar.putExtra("extra_tab", 3);
            findCar.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        }
        rv.setOnClickPendingIntent(R.id.w_btn_find, PendingIntent.getActivity(ctx, 3, findCar, flags));

        Intent syncInt = new Intent(ctx, PassatWidgetProvider.class);
        syncInt.setAction(ACTION_REFRESH);
        rv.setOnClickPendingIntent(R.id.w_btn_sync, PendingIntent.getBroadcast(ctx, 4, syncInt, flags));

        mgr.updateAppWidget(widgetId, rv);
    }
}
