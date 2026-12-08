package com.passatb7.callersync;

import android.content.Context;
import android.text.TextUtils;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import org.json.JSONObject;

/**
 * Dispatches VoIP caller identity & phone notification bubbles to the Passat B7 headunit
 * over authenticated Bluetooth RFCOMM SPP and unicast LAN HTTP/UDP (never blind-broadcasts
 * private notifications across untrusted Wi-Fi networks).
 */
public final class CarDispatcher {
    public static final int UDP_PORT = 48110;
    private static final String PREFS = "callersync_prefs";
    private static final String KEY_CAR_MAC = "car_bt_mac";
    private static final String KEY_CAR_NAME = "car_bt_name";
    private static final String KEY_NOTIF_FWD = "notif_forward_enabled";
    public static volatile String sLastStatus = "Ready";

    private static final ThreadPoolExecutor EXEC = new ThreadPoolExecutor(
            1, 2, 30L, TimeUnit.SECONDS,
            new ArrayBlockingQueue<Runnable>(32),
            new ThreadFactory() {
                @Override public Thread newThread(Runnable r) {
                    Thread t = new Thread(r, "CarDispatcher");
                    t.setDaemon(true);
                    return t;
                }
            },
            new ThreadPoolExecutor.DiscardOldestPolicy());

    private CarDispatcher() {}

    public static void saveTargetDevice(Context ctx, String name, String mac) {
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                .putString(KEY_CAR_NAME, name == null ? "" : name)
                .putString(KEY_CAR_MAC, mac == null ? "" : mac)
                .apply();
    }

    public static String getTargetMac(Context ctx) {
        return ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY_CAR_MAC, "");
    }

    public static String getTargetName(Context ctx) {
        return ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY_CAR_NAME, "");
    }

    public static boolean isNotifForwardEnabled(Context ctx) {
        return ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY_NOTIF_FWD, false);
    }

    public static void setNotifForwardEnabled(Context ctx, boolean en) {
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                .putBoolean(KEY_NOTIF_FWD, en).apply();
    }

    private static boolean canSendToCar(Context ctx) {
        String key = RemoteRelayClient.getPairingKey(ctx);
        if (TextUtils.isEmpty(key)) return false;
        if (BluetoothRpcClient.getInstance().isConnected()) return true;
        return AssistantApiClient.isDirectLanMode(ctx) && !TextUtils.isEmpty(AssistantApiClient.getSavedHost(ctx));
    }

    public static void sendAsync(final Context ctx, final String appName, final String callerName,
                                 final String number, final String state) {
        final Context appCtx = ctx.getApplicationContext();
        EXEC.execute(new Runnable() {
            @Override
            public void run() {
                try {
                    if (!canSendToCar(appCtx)) return;
                    String tok = RemoteCrypto.httpAuthToken(RemoteRelayClient.getPairingKey(appCtx));
                    JSONObject obj = new JSONObject();
                    obj.put("type", "call");
                    obj.put("token", tok);
                    obj.put("app", appName == null ? "VoIP" : appName);
                    obj.put("name", callerName == null ? "" : callerName);
                    obj.put("number", number == null ? "" : number);
                    obj.put("state", state == null ? "RINGING" : state);
                    boolean btOk = BluetoothRpcClient.getInstance().sendPacket(appCtx, obj);
                    boolean udpOk = false;
                    boolean httpOk = false;
                    if (AssistantApiClient.isDirectLanMode(appCtx)) {
                        udpOk = sendUdpUnicast(appCtx, (obj.toString() + "\n").getBytes(StandardCharsets.UTF_8));
                        httpOk = postHttpFast(appCtx, "/api/voip", obj);
                    }
                    sLastStatus = state + " " + appName + " -> " + callerName
                            + " [HTTP:" + (httpOk ? "OK" : "-") + " UDP:" + (udpOk ? "OK" : "-") + " BT:" + (btOk ? "OK" : "-") + "]";
                } catch (Throwable ignored) {}
            }
        });
    }

    public static void sendNotificationAsync(final Context ctx, final String pkg, final String appName,
                                             final String title, final String text, final long ts) {
        final Context appCtx = ctx.getApplicationContext();
        EXEC.execute(new Runnable() {
            @Override
            public void run() {
                try {
                    if (!canSendToCar(appCtx)) return;
                    String tok = RemoteCrypto.httpAuthToken(RemoteRelayClient.getPairingKey(appCtx));
                    JSONObject obj = new JSONObject();
                    obj.put("type", "notif");
                    obj.put("token", tok);
                    obj.put("pkg", pkg == null ? "" : pkg);
                    obj.put("app", appName == null ? "Phone" : appName);
                    obj.put("title", title == null ? "" : title);
                    obj.put("text", text == null ? "" : text);
                    obj.put("ts", ts);
                    boolean btOk = BluetoothRpcClient.getInstance().sendPacket(appCtx, obj);
                    boolean udpOk = false;
                    boolean httpOk = false;
                    if (!btOk && AssistantApiClient.isDirectLanMode(appCtx)) {
                        udpOk = sendUdpUnicast(appCtx, (obj.toString() + "\n").getBytes(StandardCharsets.UTF_8));
                        httpOk = postHttpFast(appCtx, "/api/notif", obj);
                    }
                    sLastStatus = "Notif " + appName + ": " + (TextUtils.isEmpty(title) ? text : title)
                            + " [HTTP:" + (httpOk ? "OK" : "-") + " UDP:" + (udpOk ? "OK" : "-") + " BT:" + (btOk ? "OK" : "-") + "]";
                } catch (Throwable ignored) {}
            }
        });
    }

    private static boolean postHttpFast(Context ctx, String path, JSONObject payload) {
        try {
            String host = AssistantApiClient.getSavedHost(ctx);
            if (TextUtils.isEmpty(host)) return false;
            JSONObject r = AssistantApiClient.postJson(ctx, host, path, payload);
            return r != null && r.optBoolean("ok", false);
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static boolean sendUdpUnicast(Context ctx, byte[] bytes) {
        String host = AssistantApiClient.getSavedHost(ctx);
        if (TextUtils.isEmpty(host)) return false;
        try (DatagramSocket sock = new DatagramSocket()) {
            android.net.Network wifiNet = AssistantApiClient.findWifiNetwork(ctx);
            if (wifiNet != null && !host.startsWith("100.")) {
                try { wifiNet.bindSocket(sock); } catch (Throwable ignored) {}
            }
            sock.send(new DatagramPacket(bytes, bytes.length, InetAddress.getByName(host), UDP_PORT));
            return true;
        } catch (Throwable ignored) {
            return false;
        }
    }
}
