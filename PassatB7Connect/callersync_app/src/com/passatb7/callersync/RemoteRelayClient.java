package com.passatb7.callersync;

import android.content.Context;
import android.content.SharedPreferences;
import android.text.TextUtils;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.json.JSONObject;

/**
 * Phone-side Mobile 4G/5G E2E Encrypted Cloud Relay client.
 * Connects over TLS MQTT (:8883) using only this app (zero extra APKs) whenever Bluetooth & Wi-Fi are out of range.
 */
public final class RemoteRelayClient implements MqttLightClient.Listener {
    public interface EventListener {
        void onLivePush(JSONObject liveData);
        void onSentryAlert(String kind, String msg, JSONObject alertObj);
        void onParkSnap(long ts, double lat, double lon, byte[] jpg);
    }

    private static final RemoteRelayClient INSTANCE = new RemoteRelayClient();
    private static final String PREFS = "passatb7_phone_assistant";
    private static final String KEY_SECRET = "remote_pairing_key";
    private static final String KEY_BROKER = "remote_broker_spec";
    private static final String KEY_SENTRY = "remote_sentry_alerts";

    public static volatile String sStatus = "Not Paired Yet";

    private final AtomicInteger seq = new AtomicInteger(1);
    private final ConcurrentHashMap<String, PendingCall> pending = new ConcurrentHashMap<>();

    private Context appCtx;
    private MqttLightClient mqtt;
    private String currentKey = "";
    private String currentBroker = "auto";
    private String topicC2P = "";
    private String topicP2C = "";
    private EventListener eventListener;

    private volatile JSONObject lastLivePush;
    private volatile long lastLivePushMs = 0L;

    private static final class PendingCall {
        final CountDownLatch latch = new CountDownLatch(1);
        volatile JSONObject response;
    }

    private RemoteRelayClient() {}

    public static RemoteRelayClient getInstance() { return INSTANCE; }

    public void setEventListener(EventListener l) {
        this.eventListener = l;
    }

    public static String getPairingKey(Context ctx) {
        return ctx.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY_SECRET, "");
    }

    public static void savePairingKey(Context ctx, String key) {
        String clean = key == null ? "" : key.trim();
        if (clean.isEmpty()) return;
        String prev = getPairingKey(ctx);
        if (!clean.equals(prev)) {
            ctx.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                    .putString(KEY_SECRET, clean).apply();
            INSTANCE.restartIfConfigured(ctx);
        }
    }

    public static String getBrokerSpec(Context ctx) {
        return ctx.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY_BROKER, "auto");
    }

    public static void saveBrokerSpec(Context ctx, String spec) {
        String clean = (spec == null || spec.trim().isEmpty()) ? "auto" : spec.trim();
        ctx.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                .putString(KEY_BROKER, clean).apply();
        INSTANCE.restartIfConfigured(ctx);
    }

    public static boolean isSentryEnabled(Context ctx) {
        return ctx.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY_SENTRY, true);
    }

    public static void setSentryEnabled(Context ctx, boolean en) {
        ctx.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                .putBoolean(KEY_SENTRY, en).apply();
    }

    public boolean isConnected() {
        return mqtt != null && mqtt.isConnected();
    }

    public String getActiveBroker() {
        return mqtt != null ? mqtt.getActiveBroker() : "";
    }

    public JSONObject getFreshLivePush(long maxAgeMs) {
        if (lastLivePush != null && (System.currentTimeMillis() - lastLivePushMs) <= maxAgeMs) {
            return lastLivePush;
        }
        return null;
    }

    public synchronized void ensureStarted(Context ctx) {
        this.appCtx = ctx.getApplicationContext();
        String key = getPairingKey(appCtx);
        String broker = getBrokerSpec(appCtx);
        if (TextUtils.isEmpty(key)) {
            sStatus = "Pair locally once (or paste Key)";
            return;
        }
        if (mqtt != null && key.equals(currentKey) && broker.equals(currentBroker)) return;
        restartIfConfigured(appCtx);
    }

    public synchronized void restartIfConfigured(Context ctx) {
        stop();
        this.appCtx = ctx.getApplicationContext();
        currentKey = getPairingKey(appCtx);
        currentBroker = getBrokerSpec(appCtx);
        if (TextUtils.isEmpty(currentKey)) {
            sStatus = "Pair locally once (or paste Key)";
            return;
        }
        String prefix = RemoteCrypto.topicPrefix(currentKey);
        topicC2P = prefix + "/c2p";
        topicP2C = prefix + "/p2c";
        String cid = "pb7_phn_" + Integer.toHexString((prefix + System.currentTimeMillis()).hashCode());
        mqtt = new MqttLightClient(appCtx, cid, topicC2P, this);
        mqtt.setBrokerSpec(currentBroker);
        sStatus = "Connecting Cloud Relay...";
        mqtt.start();
    }

    public synchronized void stop() {
        if (mqtt != null) {
            mqtt.stop();
            mqtt = null;
        }
        for (PendingCall p : pending.values()) p.latch.countDown();
        pending.clear();
    }

    public JSONObject requestRpc(Context ctx, String method, String path, String body, int maxW, long timeoutMs) {
        ensureStarted(ctx);
        if (mqtt == null || !mqtt.isConnected()) {
            long waitDeadline = System.currentTimeMillis() + Math.min(2500L, timeoutMs / 2);
            while (System.currentTimeMillis() < waitDeadline && (mqtt == null || !mqtt.isConnected())) {
                try { Thread.sleep(100L); } catch (InterruptedException ie) { break; }
            }
            if (mqtt == null || !mqtt.isConnected()) return null;
        }

        String id = "r" + seq.getAndIncrement();
        PendingCall p = new PendingCall();
        pending.put(id, p);
        try {
            JSONObject req = new JSONObject();
            req.put("type", "rpc");
            req.put("id", id);
            req.put("nonce", RemoteCrypto.randomHex(8));
            req.put("ts", System.currentTimeMillis());
            req.put("method", method);
            req.put("path", path);
            if (!TextUtils.isEmpty(body)) req.put("body", body);
            if (maxW > 0) {
                req.put("maxw", maxW);
                req.put("q", 62);
            }
            byte[] enc = RemoteCrypto.encrypt(currentKey, "p2c", req.toString().getBytes(StandardCharsets.UTF_8));
            if (!mqtt.publish(topicP2C, enc)) {
                pending.remove(id);
                return null;
            }
            p.latch.await(timeoutMs, TimeUnit.MILLISECONDS);
            return p.response;
        } catch (Throwable t) {
            return null;
        } finally {
            pending.remove(id);
        }
    }

    @Override
    public void onConnected(String broker) {
        sStatus = "Relay READY (" + broker + ")";
        try {
            byte[] ping = RemoteCrypto.encrypt(currentKey, "p2c", "{\"type\":\"ping\"}".getBytes(StandardCharsets.UTF_8));
            if (mqtt != null) mqtt.publish(topicP2C, ping);
        } catch (Throwable ignored) {}
    }

    @Override
    public void onDisconnected(String reason) {
        sStatus = "Reconnecting (" + reason + ")";
    }

    @Override
    public void onMessage(String topic, byte[] payload) {
        try {
            byte[] plain = RemoteCrypto.decrypt(currentKey, "c2p", payload);
            if (plain == null) return;
            JSONObject obj = new JSONObject(new String(plain, StandardCharsets.UTF_8));
            String type = obj.optString("type", "");
            if ("rpc_resp".equalsIgnoreCase(type)) {
                String id = obj.optString("id", "");
                PendingCall p = pending.remove(id);
                if (p != null) {
                    p.response = obj;
                    p.latch.countDown();
                }
            } else if ("live_push".equalsIgnoreCase(type)) {
                JSONObject data = obj.optJSONObject("data");
                if (data != null) {
                    lastLivePush = data;
                    lastLivePushMs = System.currentTimeMillis();
                    if (eventListener != null) eventListener.onLivePush(data);
                }
            } else if ("sentry_alert".equalsIgnoreCase(type)) {
                if (eventListener != null) {
                    eventListener.onSentryAlert(obj.optString("kind"), obj.optString("msg"), obj);
                }
            } else if ("park_snap".equalsIgnoreCase(type)) {
                String b64 = obj.optString("b64", "");
                if (!TextUtils.isEmpty(b64) && appCtx != null) {
                    byte[] jpg = android.util.Base64.decode(b64, android.util.Base64.DEFAULT);
                    if (jpg != null && jpg.length > 512) {
                        java.io.File outF = new java.io.File(appCtx.getFilesDir(), "last_park_360.jpg");
                        java.io.File tmpF = new java.io.File(appCtx.getFilesDir(), "last_park_360.jpg.tmp");
                        try (java.io.FileOutputStream fos = new java.io.FileOutputStream(tmpF)) {
                            fos.write(jpg);
                        }
                        if (!tmpF.renameTo(outF)) {
                            try (java.io.FileOutputStream fos = new java.io.FileOutputStream(outF)) {
                                fos.write(jpg);
                            }
                            tmpF.delete();
                        }
                        long ts = obj.optLong("ts", System.currentTimeMillis());
                        PhoneCacheDb.get(appCtx).putMeta("last_park_snap_ts", String.valueOf(ts));
                        if (eventListener != null) {
                            eventListener.onParkSnap(ts, obj.optDouble("lat"), obj.optDouble("lon"), jpg);
                        }
                    }
                }
            }
        } catch (Throwable ignored) {}
    }
}
