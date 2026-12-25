package com.passatb7.headunit;

import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.text.TextUtils;
import android.util.Base64;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import org.json.JSONObject;

/**
 * Headunit-side Mobile 4G/5G E2E Encrypted Cloud Relay:
 * Allows Phone Assistant (anywhere on Mobile Network, zero extra APKs) to view 360 AVM cameras,
 * fetch live telemetry, trips, DTC/DPF status, and receive Park Guard / Sentry alerts.
 */
public final class RemoteRelayClient implements MqttLightClient.Listener {
    private static final String PREFS = "passatb7_remote_relay";
    private static final String KEY_SECRET = "pairing_secret";
    private static final String KEY_ENABLED = "relay_enabled";
    private static final String KEY_BROKER = "broker_spec";
    private static final String ACTION_AVM_CONTROL = "com.passatb7.avm.RTSP_CONTROL";

    private final Context ctx;
    private final CarTelemetry telemetry;
    private final TripDatabase tripDb;

    private volatile String secretKey;
    private volatile String brokerSpec;
    private volatile boolean enabled;
    private volatile MqttLightClient mqtt;
    private volatile String topicC2P = "";
    private volatile String topicP2C = "";

    private volatile long lastBeatMs = 0L;
    private volatile double alertAnchorLat = 0.0;
    private volatile double alertAnchorLon = 0.0;
    private volatile int movedOutStreak = 0;
    private volatile long lastMoveAlertMs = 0L;
    private final java.util.concurrent.ExecutorService beatExec =
            java.util.concurrent.Executors.newSingleThreadExecutor(new java.util.concurrent.ThreadFactory() {
                @Override public Thread newThread(Runnable r) {
                    Thread t = new Thread(r, "Pb7RelayBeat");
                    t.setDaemon(true);
                    return t;
                }
            });
    private final java.util.concurrent.ThreadPoolExecutor rpcExec =
            new java.util.concurrent.ThreadPoolExecutor(
                    1, 4, 30L, java.util.concurrent.TimeUnit.SECONDS,
                    new java.util.concurrent.ArrayBlockingQueue<Runnable>(24),
                    new java.util.concurrent.ThreadFactory() {
                        @Override public Thread newThread(Runnable r) {
                            Thread t = new Thread(r, "Pb7RelayRpc");
                            t.setDaemon(true);
                            return t;
                        }
                    },
                    new java.util.concurrent.ThreadPoolExecutor.DiscardPolicy());
    private final java.util.LinkedHashMap<String, Long> seenRpcNonces =
            new java.util.LinkedHashMap<String, Long>(64, 0.75f, true) {
                @Override protected boolean removeEldestEntry(java.util.Map.Entry<String, Long> eldest) {
                    return size() > 128;
                }
            };
    private volatile boolean lastBattAlert = false;
    private volatile boolean lastDoorAlert = false;
    private volatile boolean lastMilAlert = false;
    private volatile String liveShareToken = "";
    private volatile long lastSharePushMs = 0L;
    private volatile long sentryUntilMs = 0L;
    private volatile long lastSentrySnapMs = 0L;
    private final java.util.List<JSONObject> sentryFrames = new java.util.ArrayList<>();

    public RemoteRelayClient(Context ctx, CarTelemetry telemetry, TripDatabase tripDb) {
        this.ctx = ctx.getApplicationContext();
        this.telemetry = telemetry;
        this.tripDb = tripDb;
        loadConfig();
    }

    private void loadConfig() {
        SharedPreferences sp = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        secretKey = sp.getString(KEY_SECRET, "");
        if (TextUtils.isEmpty(secretKey)) {
            secretKey = RemoteCrypto.generatePairingKey();
            sp.edit().putString(KEY_SECRET, secretKey).apply();
        }
        enabled = sp.getBoolean(KEY_ENABLED, true);
        brokerSpec = sp.getString(KEY_BROKER, "auto");
        telemetry.remoteKey = secretKey;
        telemetry.remoteEnabled = enabled;
        telemetry.remoteRelayStatus = enabled ? "Connecting relay..." : "Disabled";
    }

    public String getSecretKey() { return secretKey; }
    public boolean isEnabled() { return enabled; }
    public String getBrokerSpec() { return brokerSpec; }

    public synchronized void configure(boolean en, String newKey, String broker) {
        SharedPreferences.Editor ed = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit();
        ed.putBoolean(KEY_ENABLED, en);
        if (!TextUtils.isEmpty(newKey)) {
            secretKey = newKey.trim();
            ed.putString(KEY_SECRET, secretKey);
        }
        if (broker != null) {
            brokerSpec = broker.trim().isEmpty() ? "auto" : broker.trim();
            ed.putString(KEY_BROKER, brokerSpec);
        }
        ed.apply();
        enabled = en;
        telemetry.remoteEnabled = enabled;
        telemetry.remoteKey = secretKey;
        stop();
        if (enabled) start();
        else telemetry.remoteRelayStatus = "Disabled";
    }

    public synchronized void start() {
        if (!enabled || mqtt != null) return;
        String prefix = RemoteCrypto.topicPrefix(secretKey);
        topicC2P = prefix + "/c2p";
        topicP2C = prefix + "/p2c";
        String cid = "pb7_car_" + Integer.toHexString((prefix + System.currentTimeMillis()).hashCode());
        MqttLightClient c = new MqttLightClient(ctx, cid, topicP2C, this);
        c.setBrokerSpec(brokerSpec);
        mqtt = c;
        telemetry.remoteRelayStatus = "Connecting 4G Relay...";
        c.start();
    }

    public synchronized void stop() {
        MqttLightClient c = mqtt;
        mqtt = null;
        if (c != null) c.stop();
    }

    public synchronized void shutdown() {
        stop();
        beatExec.shutdownNow();
        rpcExec.shutdownNow();
    }

    private long lastRelayLogMs = 0L;
    private String lastRelayLogBroker = "";

    @Override
    public void onConnected(String broker) {
        telemetry.remoteRelayStatus = "ONLINE (" + broker + ")";
        long now = System.currentTimeMillis();
        if (tripDb != null && (!broker.equals(lastRelayLogBroker) || now - lastRelayLogMs > 1_800_000L)) {
            lastRelayLogMs = now;
            lastRelayLogBroker = broker;
            tripDb.logEvent("INFO", "RELAY", "Mobile 4G Relay connected: " + broker);
        }
        publishHeartbeat(true);
    }

    @Override
    public void onDisconnected(String reason) {
        if (enabled) telemetry.remoteRelayStatus = "Reconnecting (" + reason + ")";
    }

    private boolean acceptReplayWindow(String nonce, long tsMs) {
        long now = System.currentTimeMillis();
        if (tsMs <= 0L || Math.abs(now - tsMs) > 90_000L) return false;
        if (TextUtils.isEmpty(nonce)) return false;
        synchronized (seenRpcNonces) {
            if (seenRpcNonces.containsKey(nonce)) return false;
            seenRpcNonces.put(nonce, now);
            return true;
        }
    }

    @Override
    public void onMessage(String topic, final byte[] payload) {
        try {
            byte[] plain = RemoteCrypto.decrypt(secretKey, "p2c", payload);
            if (plain == null) return;
            final JSONObject req = new JSONObject(new String(plain, StandardCharsets.UTF_8));
            String type = req.optString("type");
            if ("rpc".equalsIgnoreCase(type)) {
                String nonce = req.optString("nonce", req.optString("id", ""));
                long ts = req.optLong("ts", 0L);
                if (!acceptReplayWindow(nonce, ts)) return;
                if (!rpcExec.isShutdown()) {
                    rpcExec.execute(new Runnable() {
                        @Override public void run() { handleRpc(req); }
                    });
                }
            } else if ("ping".equalsIgnoreCase(type)) {
                publishHeartbeat(true);
            }
        } catch (Throwable ignored) {}
    }

    private void handleRpc(JSONObject req) {
        String id = req.optString("id", "");
        String path = req.optString("path", "/api/live");
        String method = req.optString("method", "GET");
        String reqBody = req.optString("body", "");
        int maxW = req.optInt("maxw", 768);
        int jpgQ = req.optInt("q", 62);

        JSONObject resp = new JSONObject();
        HttpURLConnection conn = null;
        try {
            resp.put("type", "rpc_resp");
            resp.put("id", id);

            URL targetUrl;
            boolean isJpg = false;
            if (path.startsWith("/avm/dvr/chunk")) {
                handleDvrChunkRpc(path, resp);
                publishEncrypted(resp.toString().getBytes(StandardCharsets.UTF_8));
                return;
            }
            if (path.startsWith("/avm/")) {
                String avmPath = path.substring(4);
                isJpg = avmPath.startsWith("/snap.jpg");
                if (isJpg) {
                    wakeAvmCamera(extractView(avmPath));
                }
                targetUrl = VoipReceiverServer.buildSafeLoopbackUrl(8555, avmPath);
            } else if (path.startsWith("/api/camera/snap")) {
                isJpg = true;
                String view = extractView(path);
                wakeAvmCamera(view);
                String q = TextUtils.isEmpty(view) ? "" : ("?view=" + java.net.URLEncoder.encode(view, "UTF-8"));
                targetUrl = VoipReceiverServer.buildSafeLoopbackUrl(8555, "/snap.jpg" + q);
            } else {
                isJpg = "/api/park/snap.jpg".equals(path);
                targetUrl = VoipReceiverServer.buildSafeLoopbackUrl(48112, path);
            }

            conn = (HttpURLConnection) targetUrl.openConnection();
            conn.setRequestMethod("POST".equalsIgnoreCase(method) ? "POST" : "GET");
            conn.setConnectTimeout(2500);
            conn.setReadTimeout(5000);
            String tok = RemoteCrypto.httpAuthToken(secretKey);
            if (!TextUtils.isEmpty(tok)) conn.setRequestProperty("X-PB7-Token", tok);
            if ("POST".equalsIgnoreCase(method) && !TextUtils.isEmpty(reqBody)) {
                conn.setDoOutput(true);
                conn.setRequestProperty("Content-Type", "application/json; charset=utf-8");
                try (OutputStream os = conn.getOutputStream()) {
                    os.write(reqBody.getBytes(StandardCharsets.UTF_8));
                }
            }
            int code = conn.getResponseCode();
            resp.put("code", code);
            InputStream is = code >= 400 ? conn.getErrorStream() : conn.getInputStream();
            if (is != null) {
                try (InputStream autoIs = is) {
                    byte[] bytes = readAll(autoIs);
                    if (isJpg && code == 200 && bytes.length > 512) {
                        byte[] optimized = optimizeJpegForCellular(bytes, maxW, jpgQ);
                        resp.put("b64", Base64.encodeToString(optimized, Base64.NO_WRAP));
                    } else {
                        resp.put("body", new String(bytes, StandardCharsets.UTF_8));
                    }
                }
            }
        } catch (Throwable t) {
            try {
                resp.put("code", 502);
                resp.put("error", String.valueOf(t.getMessage()));
            } catch (Throwable ignored) {}
        } finally {
            if (conn != null) conn.disconnect();
        }
        publishEncrypted(resp.toString().getBytes(StandardCharsets.UTF_8));
    }

    private void wakeAvmCamera(String view) {
        if (telemetry != null && telemetry.canGear == OemOverlayState.GEAR_REVERSE) {
            return;
        }
        try {
            Intent i = new Intent(ACTION_AVM_CONTROL);
            i.setPackage("com.ivicar.avm");
            i.putExtra("cmd", "start");
            if (!TextUtils.isEmpty(view)) i.putExtra("view", view);
            ctx.sendBroadcast(i);
        } catch (Throwable ignored) {}
    }

    private static String extractView(String path) {
        int qi = path.indexOf('?');
        if (qi < 0) return "";
        for (String p : path.substring(qi + 1).split("&")) {
            int eq = p.indexOf('=');
            if (eq > 0 && ("view".equals(p.substring(0, eq)) || "mode".equals(p.substring(0, eq)))) {
                return p.substring(eq + 1);
            }
        }
        return "";
    }

    private static byte[] optimizeJpegForCellular(byte[] rawJpeg, int maxWidth, int quality) {
        if (maxWidth <= 0 || rawJpeg.length <= 42_000) return rawJpeg;
        try {
            BitmapFactory.Options opt = new BitmapFactory.Options();
            Bitmap src = BitmapFactory.decodeByteArray(rawJpeg, 0, rawJpeg.length, opt);
            if (src == null) return rawJpeg;
            int w = src.getWidth();
            int h = src.getHeight();
            Bitmap scaled = src;
            if (w > maxWidth && w > 0) {
                int nh = Math.max(1, Math.round((h * (float) maxWidth) / w));
                scaled = Bitmap.createScaledBitmap(src, maxWidth, nh, true);
            }
            ByteArrayOutputStream baos = new ByteArrayOutputStream(32768);
            scaled.compress(Bitmap.CompressFormat.JPEG, Math.max(35, Math.min(85, quality)), baos);
            if (scaled != src) scaled.recycle();
            src.recycle();
            return baos.toByteArray();
        } catch (Throwable ignored) {
            return rawJpeg;
        }
    }

    public void onTelemetryTick(CarTelemetry t) {
        if (!enabled || mqtt == null || !mqtt.isConnected()) return;
        long now = System.currentTimeMillis();
        boolean moving = t.effectiveSpeedKmh() >= 2f || t.effectiveRpm() > 300;

        // Park Guard / Sentry alerts
        float v = t.effectiveVoltage();
        if (v > 4f && v < 11.7f && !lastBattAlert) {
            lastBattAlert = true;
            sendSentryAlert("BAT_LOW", String.format(java.util.Locale.US, "Car battery low: %.1f V!", v));
        } else if (v >= 12.1f) {
            lastBattAlert = false;
        }

        boolean doorNow = t.doorMask != 0 && t.canAccOn == 0 && t.effectiveSpeedKmh() < 1f;
        if (doorNow && !lastDoorAlert) {
            lastDoorAlert = true;
            sendSentryAlert("DOOR_OPEN", "Door/Trunk opened while parked!");
        } else if (t.doorMask == 0) {
            lastDoorAlert = false;
        }

        if (t.obdMilOn && !lastMilAlert) {
            lastMilAlert = true;
            sendSentryAlert("MIL_ON", "Check Engine / DTC active: " + t.obdDtcStored);
        } else if (!t.obdMilOn) {
            lastMilAlert = false;
        }

        boolean ignitionOffParked = t.canAccOn == 0 && t.effectiveRpm() <= 0
                && (v <= 4f || v < 13.3f) && t.effectiveSpeedKmh() < 12f;
        boolean goodGps = (t.lat != 0.0 || t.lon != 0.0) && t.gpsAccuracyM > 0f && t.gpsAccuracyM <= 35f;
        if (ignitionOffParked && goodGps) {
            if (alertAnchorLat == 0.0 && alertAnchorLon == 0.0) {
                alertAnchorLat = t.lat;
                alertAnchorLon = t.lon;
                movedOutStreak = 0;
            } else if (TripDatabase.haversineMeters(alertAnchorLat, alertAnchorLon, t.lat, t.lon) > 80.0) {
                movedOutStreak++;
                if (movedOutStreak >= 2 && (now - lastMoveAlertMs) >= 120_000L) {
                    lastMoveAlertMs = now;
                    movedOutStreak = 0;
                    sendSentryAlert("CAR_MOVED", "Car moved >80m while ignition is OFF!");
                    alertAnchorLat = t.lat;
                    alertAnchorLon = t.lon;
                }
            } else {
                movedOutStreak = 0;
            }
        } else if (moving || t.canAccOn == 1 || v >= 13.4f) {
            movedOutStreak = 0;
            if (t.lat != 0.0 || t.lon != 0.0) {
                alertAnchorLat = t.lat;
                alertAnchorLon = t.lon;
            }
        }

        long interval = moving ? 15000L : 75000L;
        if (now - lastBeatMs >= interval) {
            lastBeatMs = now;
            publishHeartbeat(false);
        }
        String tok = liveShareToken;
        if (!TextUtils.isEmpty(tok) && (now - lastSharePushMs) >= (moving ? 5000L : 30000L)) {
            lastSharePushMs = now;
            publishLiveSharePin(tok);
        }
        if (sentryUntilMs > 0L) {
            if (now > sentryUntilMs) {
                setSentryLoop(false, 0);
            } else if (now - lastSentrySnapMs >= 20_000L) {
                lastSentrySnapMs = now;
                captureSentryFrameAsync("INTERVAL");
            }
        }
    }

    public boolean isSentryLoopActive() {
        return sentryUntilMs > System.currentTimeMillis();
    }

    public void setSentryLoop(boolean on, int minutes) {
        if (on) {
            int mins = Math.max(2, Math.min(30, minutes > 0 ? minutes : 10));
            sentryUntilMs = System.currentTimeMillis() + mins * 60_000L;
            telemetry.sentryActive = true;
            lastSentrySnapMs = 0L;
            captureSentryFrameAsync("ARMED");
            if (tripDb != null) tripDb.logEvent("INFO", "SENTRY", "Armed 360 Sentry Loop (" + mins + " min)");
        } else {
            sentryUntilMs = 0L;
            telemetry.sentryActive = false;
            if (tripDb != null) tripDb.logEvent("INFO", "SENTRY", "Disarmed 360 Sentry Loop");
        }
    }

    public void onSentryMotion(float deltaG) {
        if (!isSentryLoopActive()) return;
        captureSentryFrameAsync(String.format(java.util.Locale.US, "MOTION %.2fG", deltaG));
        sendSentryAlert("SENTRY_MOTION", String.format(java.util.Locale.US, "Sentry watch captured motion frame (%.2f G)", deltaG));
    }

    public JSONObject getSentryStatusJson() {
        JSONObject o = new JSONObject();
        try {
            o.put("active", isSentryLoopActive());
            o.put("remainingSec", Math.max(0L, (sentryUntilMs - System.currentTimeMillis()) / 1000L));
            org.json.JSONArray arr = new org.json.JSONArray();
            synchronized (sentryFrames) {
                for (JSONObject f : sentryFrames) arr.put(f);
            }
            o.put("frames", arr);
        } catch (Throwable ignored) {}
        return o;
    }

    private void captureSentryFrameAsync(final String reason) {
        if (rpcExec.isShutdown()) return;
        rpcExec.execute(new Runnable() {
            @Override public void run() {
                HttpURLConnection conn = null;
                try {
                    wakeAvmCamera("quad");
                    Thread.sleep(320L);
                    conn = (HttpURLConnection) new URL("http://127.0.0.1:8555/snap.jpg?view=quad").openConnection();
                    conn.setConnectTimeout(1800);
                    conn.setReadTimeout(3000);
                    if (conn.getResponseCode() == 200) {
                        byte[] raw;
                        try (InputStream is = conn.getInputStream()) {
                            raw = readAll(is);
                        }
                        if (raw != null && raw.length > 512) {
                            byte[] opt = optimizeJpegForCellular(raw, 480, 52);
                            JSONObject f = new JSONObject();
                            f.put("ts", System.currentTimeMillis());
                            f.put("reason", reason);
                            f.put("b64", Base64.encodeToString(opt, Base64.NO_WRAP));
                            synchronized (sentryFrames) {
                                sentryFrames.add(0, f);
                                while (sentryFrames.size() > 16) sentryFrames.remove(sentryFrames.size() - 1);
                                telemetry.sentryFrameCount = sentryFrames.size();
                            }
                            if (FirebaseCloudClient.isSignedIn(ctx)) {
                                String fn = "sentry_" + System.currentTimeMillis() + ".jpg";
                                FirebaseCloudClient.uploadToStorage(ctx, "sentry", fn, "image/jpeg", opt, "sentry_" + reason);
                            }
                        }
                    }
                } catch (Throwable ignored) {
                } finally {
                    if (conn != null) conn.disconnect();
                }
            }
        });
    }

    public void setLiveShareToken(String token) {
        this.liveShareToken = token == null ? "" : token.trim();
        telemetry.liveShareToken = this.liveShareToken;
        if (!this.liveShareToken.isEmpty()) {
            publishLiveSharePin(this.liveShareToken);
        }
    }

    public String getLiveShareToken() {
        return liveShareToken;
    }

    private void publishLiveSharePin(final String tok) {
        final MqttLightClient c = mqtt;
        if (c == null || !c.isConnected() || TextUtils.isEmpty(tok)) return;
        beatExec.execute(new Runnable() {
            @Override public void run() {
                try {
                    JSONObject pin = new JSONObject();
                    pin.put("ts", System.currentTimeMillis());
                    pin.put("lat", telemetry.lat);
                    pin.put("lon", telemetry.lon);
                    pin.put("spd", telemetry.effectiveSpeedKmh());
                    pin.put("heading", telemetry.bearing);
                    pin.put("zone", telemetry.activeGeofence);
                    byte[] enc = RemoteCrypto.encrypt(tok, "live_share", pin.toString().getBytes(StandardCharsets.UTF_8));
                    // Share public topic matches browser Follow-My-Drive WSS subscriber
                    String shareTopic = RemoteCrypto.topicPrefix("share:" + tok) + "/live";
                    c.publish(shareTopic, enc);
                } catch (Throwable ignored) {}
            }
        });
    }

    public void sendExternalAlert(String kind, String msg) {
        sendSentryAlert(kind, msg);
    }

    public void captureAndUploadIncidentClip(final String reason) {
        new Thread(new Runnable() {
            @Override public void run() {
                try {
                    if (!FirebaseCloudClient.isSignedIn(ctx)) return;
                    HttpURLConnection lConn = (HttpURLConnection) new URL("http://127.0.0.1:8555/dvr/list").openConnection();
                    lConn.setConnectTimeout(1500);
                    lConn.setReadTimeout(2500);
                    if (lConn.getResponseCode() != 200) { lConn.disconnect(); return; }
                    String raw = new String(readAll(lConn.getInputStream()), StandardCharsets.UTF_8);
                    lConn.disconnect();
                    org.json.JSONArray arr = raw.trim().startsWith("[") ? new org.json.JSONArray(raw)
                            : new JSONObject(raw).optJSONArray("files");
                    if (arr == null || arr.length() == 0) return;
                    JSONObject last = arr.optJSONObject(arr.length() - 1);
                    String path = last != null ? last.optString("path", last.optString("name", "")) : "";
                    if (TextUtils.isEmpty(path)) return;
                    HttpURLConnection fConn = (HttpURLConnection) new URL("http://127.0.0.1:8555/dvr/file?path=" + java.net.URLEncoder.encode(path, "UTF-8")).openConnection();
                    fConn.setConnectTimeout(2000);
                    fConn.setReadTimeout(8000);
                    if (fConn.getResponseCode() == 200) {
                        InputStream is = fConn.getInputStream();
                        ByteArrayOutputStream baos = new ByteArrayOutputStream();
                        byte[] buf = new byte[16384];
                        int n, total = 0;
                        while ((n = is.read(buf)) > 0 && total < 1_800_000) {
                            baos.write(buf, 0, n);
                            total += n;
                        }
                        byte[] clip = baos.toByteArray();
                        if (clip.length > 2048) {
                            String fn = "incident_" + System.currentTimeMillis() + ".ts";
                            FirebaseCloudClient.uploadToStorage(ctx, "incidents", fn, "video/mp2t", clip, reason);
                            if (tripDb != null) tripDb.logEvent("INFO", "INCIDENT", "Uploaded DVR incident clip (" + (clip.length / 1024) + " KB)");
                        }
                    }
                    fConn.disconnect();
                } catch (Throwable ignored) {}
            }
        }, "Pb7IncidentClip").start();
    }

    public org.json.JSONObject captureWalkaroundBurstJson() {
        org.json.JSONObject out = new org.json.JSONObject();
        org.json.JSONArray arr = new org.json.JSONArray();
        String[] views = {"quad", "front", "rear", "left", "right"};
        try {
            for (String vw : views) {
                wakeAvmCamera(vw);
                Thread.sleep(420L);
                HttpURLConnection conn = (HttpURLConnection) new URL("http://127.0.0.1:8555/snap.jpg?view=" + vw).openConnection();
                conn.setConnectTimeout(1800);
                conn.setReadTimeout(3000);
                if (conn.getResponseCode() == 200) {
                    byte[] raw = readAll(conn.getInputStream());
                    if (raw != null && raw.length > 512) {
                        byte[] opt = optimizeJpegForCellular(raw, 640, 62);
                        org.json.JSONObject f = new org.json.JSONObject();
                        f.put("view", vw);
                        f.put("b64", Base64.encodeToString(opt, Base64.NO_WRAP));
                        arr.put(f);
                    }
                }
                conn.disconnect();
            }
            out.put("ok", arr.length() > 0);
            out.put("ts", System.currentTimeMillis());
            out.put("frames", arr);
        } catch (Throwable ignored) {}
        return out;
    }

    public void captureAndPushParkSnap() {
        if (telemetry != null && telemetry.canGear == OemOverlayState.GEAR_REVERSE) {
            return;
        }
        new Thread(new Runnable() {
            @Override public void run() {
                try {
                    HttpURLConnection conn = null;
                    try {
                        wakeAvmCamera("quad");
                        Thread.sleep(350L);
                        conn = (HttpURLConnection) new URL("http://127.0.0.1:8555/snap.jpg?view=quad").openConnection();
                        conn.setConnectTimeout(2000);
                        conn.setReadTimeout(3500);
                        if (conn.getResponseCode() == 200) {
                            byte[] raw;
                            try (InputStream is = conn.getInputStream()) {
                                raw = readAll(is);
                            }
                            if (raw != null && raw.length > 512) {
                                byte[] opt = optimizeJpegForCellular(raw, 768, 68);
                                long now = System.currentTimeMillis();
                                java.io.File outF = new java.io.File(ctx.getFilesDir(), "last_park_360.jpg");
                                java.io.File tmpF = new java.io.File(ctx.getFilesDir(), "last_park_360.jpg.tmp");
                                try (java.io.FileOutputStream fos = new java.io.FileOutputStream(tmpF)) {
                                    fos.write(opt);
                                }
                                if (!tmpF.renameTo(outF)) {
                                    try (java.io.FileOutputStream fos = new java.io.FileOutputStream(outF)) {
                                        fos.write(opt);
                                    }
                                    tmpF.delete();
                                }
                                telemetry.lastParkSnapTs = now;
                                ctx.getSharedPreferences("passatb7_parked_state", Context.MODE_PRIVATE).edit()
                                        .putLong("park_snap_ts", now).apply();

                                JSONObject msg = new JSONObject();
                                msg.put("type", "park_snap");
                                msg.put("ts", now);
                                msg.put("lat", telemetry.lat);
                                msg.put("lon", telemetry.lon);
                                msg.put("b64", Base64.encodeToString(opt, Base64.NO_WRAP));
                                publishEncrypted(msg.toString().getBytes(StandardCharsets.UTF_8));
                                if (FirebaseCloudClient.isSignedIn(ctx)) {
                                    String fn = "park_360_" + now + ".jpg";
                                    FirebaseCloudClient.uploadToStorage(ctx, "sentry", fn, "image/jpeg", opt, "park_360");
                                }
                                if (tripDb != null) tripDb.logEvent("INFO", "CAM", "Saved & pushed Last-Park 360 snapshot (" + (opt.length / 1024) + " KB)");
                            }
                        }
                    } finally {
                        if (conn != null) conn.disconnect();
                    }
                } catch (Throwable ignored) {}
            }
        }, "Pb7ParkSnap").start();
    }

    private void handleDvrChunkRpc(String path, JSONObject resp) {
        HttpURLConnection conn = null;
        try {
            String rawDvr = java.net.URLDecoder.decode(extractQuery(path, "path"), "UTF-8");
            long offset = 0L;
            int wantLen = 98304;
            try { offset = Long.parseLong(extractQuery(path, "offset")); } catch (Throwable ignored) {}
            try { wantLen = Math.min(131072, Math.max(4096, Integer.parseInt(extractQuery(path, "len")))); } catch (Throwable ignored) {}
            String safePath = "/dvr/file?path=" + java.net.URLEncoder.encode(rawDvr, "UTF-8");
            conn = (HttpURLConnection) VoipReceiverServer.buildSafeLoopbackUrl(8555, safePath).openConnection();
            conn.setConnectTimeout(2500);
            conn.setReadTimeout(12000);
            int code = conn.getResponseCode();
            resp.put("code", code);
            if (code == 200) {
                long totalSize = conn.getContentLengthLong();
                try (InputStream is = conn.getInputStream()) {
                    long remSkip = offset;
                    byte[] skipBuf = new byte[16384];
                    while (remSkip > 0) {
                        int n = is.read(skipBuf, 0, (int) Math.min(skipBuf.length, remSkip));
                        if (n < 0) break;
                        remSkip -= n;
                    }
                    ByteArrayOutputStream baos = new ByteArrayOutputStream(wantLen);
                    byte[] buf = new byte[8192];
                    int left = wantLen;
                    while (left > 0) {
                        int n = is.read(buf, 0, Math.min(buf.length, left));
                        if (n < 0) break;
                        baos.write(buf, 0, n);
                        left -= n;
                    }
                    byte[] chunk = baos.toByteArray();
                    resp.put("totalSize", totalSize);
                    resp.put("offset", offset);
                    resp.put("chunkLen", chunk.length);
                    resp.put("b64", Base64.encodeToString(chunk, Base64.NO_WRAP));
                }
            }
        } catch (Throwable t) {
            try {
                resp.put("code", 502);
                resp.put("error", String.valueOf(t.getMessage()));
            } catch (Throwable ignored) {}
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    private static String extractQuery(String path, String key) {
        int qi = path.indexOf('?');
        if (qi < 0) return "";
        for (String p : path.substring(qi + 1).split("&")) {
            int eq = p.indexOf('=');
            if (eq > 0 && key.equals(p.substring(0, eq))) return p.substring(eq + 1);
        }
        return "";
    }

    private void sendSentryAlert(final String kind, final String msg) {
        beatExec.execute(new Runnable() {
            @Override public void run() {
                try {
                    JSONObject o = new JSONObject();
                    o.put("type", "sentry_alert");
                    o.put("kind", kind);
                    o.put("msg", msg);
                    o.put("ts", System.currentTimeMillis());
                    o.put("lat", telemetry.lat);
                    o.put("lon", telemetry.lon);
                    o.put("volt", telemetry.effectiveVoltage());
                    publishEncrypted(o.toString().getBytes(StandardCharsets.UTF_8));
                    if (tripDb != null) tripDb.logEvent("WARN", "SENTRY", msg);
                } catch (Throwable ignored) {}
            }
        });
    }

    private void publishHeartbeat(final boolean immediate) {
        beatExec.execute(new Runnable() {
            @Override public void run() {
                try {
                    String[] ips = AssistantHttpServer.resolveIps();
                    JSONObject live = telemetry.toJson(
                            tripDb != null ? tripDb.getSummary(telemetry) : null,
                            tripDb != null ? tripDb.getGarageSummary(telemetry) : null,
                            ips[0], ips[1], ips[2]);
                    JSONObject msg = new JSONObject();
                    msg.put("type", "live_push");
                    msg.put("immediate", immediate);
                    msg.put("data", live);
                    publishEncrypted(msg.toString().getBytes(StandardCharsets.UTF_8));
                } catch (Throwable ignored) {}
            }
        });
    }

    private void publishEncrypted(byte[] plain) {
        MqttLightClient c = mqtt;
        if (c == null || !c.isConnected()) return;
        try {
            byte[] enc = RemoteCrypto.encrypt(secretKey, "c2p", plain);
            c.publish(topicC2P, enc);
        } catch (Throwable ignored) {}
    }

    private static byte[] readAll(InputStream is) throws Exception {
        byte[] tmp = new byte[8192];
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        int n;
        while ((n = is.read(tmp)) > 0) baos.write(tmp, 0, n);
        return baos.toByteArray();
    }
}
