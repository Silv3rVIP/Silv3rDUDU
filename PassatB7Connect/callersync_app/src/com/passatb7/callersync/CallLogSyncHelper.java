package com.passatb7.callersync;

import android.Manifest;
import android.content.Context;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.provider.CallLog;
import android.text.TextUtils;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadFactory;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Reads recent cellular call log entries from the paired phone and syncs them
 * to the headunit's /api/phone/recents endpoint over LAN HTTP or BT SPP RPC.
 */
public final class CallLogSyncHelper {
    private static final ExecutorService EXEC = Executors.newSingleThreadExecutor(new ThreadFactory() {
        @Override public Thread newThread(Runnable r) {
            Thread t = new Thread(r, "Pb7CallLogSync");
            t.setDaemon(true);
            return t;
        }
    });
    private static volatile String lastPushedSig = "";
    private static volatile long lastPushMs = 0L;

    private CallLogSyncHelper() {}

    public static boolean hasPermission(Context ctx) {
        return ctx.checkSelfPermission(Manifest.permission.READ_CALL_LOG) == PackageManager.PERMISSION_GRANTED;
    }

    public static void syncNowAsync(final Context ctx, final boolean force) {
        if (ctx == null) return;
        final Context appCtx = ctx.getApplicationContext();
        EXEC.execute(new Runnable() {
            @Override public void run() { syncBlocking(appCtx, force); }
        });
    }

    public static void syncBlocking(Context ctx, boolean force) {
        if (!hasPermission(ctx)) return;
        long now = System.currentTimeMillis();
        if (!force && (now - lastPushMs) < 20_000L) return;

        JSONArray arr = new JSONArray();
        String sig = "";
        Cursor c = null;
        try {
            c = ctx.getContentResolver().query(
                    CallLog.Calls.CONTENT_URI,
                    new String[]{
                            CallLog.Calls.CACHED_NAME,
                            CallLog.Calls.NUMBER,
                            CallLog.Calls.TYPE,
                            CallLog.Calls.DATE
                    },
                    null, null, CallLog.Calls.DATE + " DESC");
            if (c != null) {
                int count = 0;
                while (c.moveToNext() && count < 40) {
                    String name = c.getString(0);
                    String num = c.getString(1);
                    int rawType = c.getInt(2);
                    long ts = c.getLong(3);
                    if (TextUtils.isEmpty(num) && TextUtils.isEmpty(name)) continue;
                    int mapped = 1; // incoming
                    if (rawType == CallLog.Calls.OUTGOING_TYPE) mapped = 2;
                    else if (rawType == CallLog.Calls.MISSED_TYPE || rawType == CallLog.Calls.REJECTED_TYPE) mapped = 3;

                    JSONObject o = new JSONObject();
                    o.put("name", name == null ? "" : name.trim());
                    o.put("number", num == null ? "" : num.trim());
                    o.put("type", mapped);
                    o.put("ts", ts);
                    o.put("app", "Phone");
                    arr.put(o);
                    if (count == 0) sig = ts + "|" + num;
                    count++;
                }
            }
        } catch (Throwable ignored) {
        } finally {
            if (c != null) {
                try { c.close(); } catch (Throwable ignored) {}
            }
        }
        if (arr.length() == 0) return;
        sig = sig + "|" + arr.length();
        if (!force && sig.equals(lastPushedSig)) return;

        try {
            JSONObject payload = new JSONObject();
            payload.put("recents", arr);
            boolean ok = false;
            if (BluetoothRpcClient.getInstance().isConnected()
                    || AssistantApiClient.getTransportMode(ctx) == AssistantApiClient.MODE_BT_ONLY) {
                JSONObject resp = BluetoothRpcClient.getInstance().requestRpc(
                        ctx, "POST", "/api/phone/recents", payload.toString(), 4500L);
                ok = resp != null && resp.optInt("code", 0) == 200;
            }
            if (!ok && AssistantApiClient.isDirectLanMode(ctx)) {
                String host = AssistantApiClient.getEffectiveHost(ctx);
                if (!TextUtils.isEmpty(host)) {
                    JSONObject resp = AssistantApiClient.postJson(ctx, host, "/api/phone/recents", payload);
                    ok = resp != null && resp.optBoolean("ok", false);
                }
            }
            if (ok) {
                lastPushedSig = sig;
                lastPushMs = System.currentTimeMillis();
            }
        } catch (Throwable ignored) {}
    }
}
