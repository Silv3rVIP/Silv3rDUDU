package com.passatb7.callersync;

import android.content.Context;
import android.text.TextUtils;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.InterfaceAddress;
import java.net.NetworkInterface;
import java.nio.charset.StandardCharsets;
import java.util.Enumeration;
import org.json.JSONObject;

/**
 * Dispatches VoIP caller identity & phone notification bubbles to the Passat B7 headunit
 * over BOTH persistent Bluetooth RFCOMM SPP and Wi-Fi local UDP broadcast.
 */
public final class CarDispatcher {
    public static final int UDP_PORT = 48110;
    private static final String PREFS = "callersync_prefs";
    private static final String KEY_CAR_MAC = "car_bt_mac";
    private static final String KEY_CAR_NAME = "car_bt_name";
    private static final String KEY_NOTIF_FWD = "notif_forward_enabled";
    public static volatile String sLastStatus = "Ready";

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
        return ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY_NOTIF_FWD, true);
    }

    public static void setNotifForwardEnabled(Context ctx, boolean en) {
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                .putBoolean(KEY_NOTIF_FWD, en).apply();
    }

    public static void sendAsync(final Context ctx, final String appName, final String callerName,
                                 final String number, final String state) {
        final Context appCtx = ctx.getApplicationContext();
        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    JSONObject obj = new JSONObject();
                    obj.put("type", "call");
                    obj.put("app", appName == null ? "VoIP" : appName);
                    obj.put("name", callerName == null ? "" : callerName);
                    obj.put("number", number == null ? "" : number);
                    obj.put("state", state == null ? "RINGING" : state);
                    boolean btOk = BluetoothRpcClient.getInstance().sendPacket(appCtx, obj);
                    boolean udpOk = sendUdpBroadcasts(appCtx, (obj.toString() + "\n").getBytes(StandardCharsets.UTF_8));
                    boolean httpOk = postHttpFast(appCtx, "/api/voip", obj);
                    sLastStatus = state + " " + appName + " -> " + callerName
                            + " [HTTP:" + (httpOk ? "OK" : "-") + " UDP:" + (udpOk ? "OK" : "-") + " BT:" + (btOk ? "OK" : "-") + "]";
                } catch (Throwable ignored) {}
            }
        }, "CarDispatcherCall").start();
    }

    public static void sendNotificationAsync(final Context ctx, final String pkg, final String appName,
                                             final String title, final String text, final long ts) {
        final Context appCtx = ctx.getApplicationContext();
        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    JSONObject obj = new JSONObject();
                    obj.put("type", "notif");
                    obj.put("pkg", pkg == null ? "" : pkg);
                    obj.put("app", appName == null ? "Phone" : appName);
                    obj.put("title", title == null ? "" : title);
                    obj.put("text", text == null ? "" : text);
                    obj.put("ts", ts);
                    boolean btOk = BluetoothRpcClient.getInstance().sendPacket(appCtx, obj);
                    boolean udpOk = sendUdpBroadcasts(appCtx, (obj.toString() + "\n").getBytes(StandardCharsets.UTF_8));
                    boolean httpOk = false;
                    if (!btOk && (udpOk || AssistantApiClient.isDirectLanMode(appCtx))) {
                        httpOk = postHttpFast(appCtx, "/api/notif", obj);
                    }
                    sLastStatus = "Notif " + appName + ": " + (TextUtils.isEmpty(title) ? text : title)
                            + " [HTTP:" + (httpOk ? "OK" : "-") + " UDP:" + (udpOk ? "OK" : "-") + " BT:" + (btOk ? "OK" : "-") + "]";
                } catch (Throwable ignored) {}
            }
        }, "CarDispatcherNotif").start();
    }

    private static boolean postHttpFast(Context ctx, String path, JSONObject payload) {
        try {
            String host = AssistantApiClient.getEffectiveHost(ctx);
            JSONObject r = AssistantApiClient.postJson(ctx, host, path, payload);
            return r != null && r.optBoolean("ok", false);
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static boolean sendUdpBroadcasts(Context ctx, byte[] bytes) {
        boolean any = false;
        try (DatagramSocket sock = new DatagramSocket()) {
            sock.setBroadcast(true);
            android.net.Network wifiNet = AssistantApiClient.findWifiNetwork(ctx);
            if (wifiNet != null) {
                try { wifiNet.bindSocket(sock); } catch (Throwable ignored) {}
            }
            String host = AssistantApiClient.getSavedHost(ctx);
            if (!TextUtils.isEmpty(host)) {
                try {
                    sock.send(new DatagramPacket(bytes, bytes.length, InetAddress.getByName(host), UDP_PORT));
                    any = true;
                } catch (Throwable ignored) {}
            }
            String[] fallbacks = {"255.255.255.255", "192.168.43.255", "192.168.137.255"};
            for (String ip : fallbacks) {
                try {
                    sock.send(new DatagramPacket(bytes, bytes.length, InetAddress.getByName(ip), UDP_PORT));
                    any = true;
                } catch (Throwable ignored) {}
            }
            Enumeration<NetworkInterface> ifaces = NetworkInterface.getNetworkInterfaces();
            while (ifaces != null && ifaces.hasMoreElements()) {
                NetworkInterface ni = ifaces.nextElement();
                if (!ni.isUp() || ni.isLoopback()) continue;
                for (InterfaceAddress ia : ni.getInterfaceAddresses()) {
                    InetAddress bcast = ia.getBroadcast();
                    if (bcast != null) {
                        try {
                            sock.send(new DatagramPacket(bytes, bytes.length, bcast, UDP_PORT));
                            any = true;
                        } catch (Throwable ignored) {}
                    }
                }
            }
        } catch (Throwable ignored) {}
        return any;
    }
}
