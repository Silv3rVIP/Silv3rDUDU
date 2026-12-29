package com.passatb7.headunit;

import android.content.Context;
import android.content.Intent;
import android.text.TextUtils;
import android.util.Log;
import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.ByteArrayOutputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.Enumeration;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadFactory;
import org.json.JSONObject;

/**
 * Embedded REST + Mobile Web Dashboard server on port 48112 exposing live GPS/CAN/OBD telemetry,
 * Gear Ratio & Fuel Economy, Offline SQLite Trips, Event Logs, Delta /api/sync, Garage & 360 AVM.
 * Accessible over Wi-Fi Hotspot/Tailscale AND locally over loopback via the BT SPP RPC proxy.
 */
public final class AssistantHttpServer {
    private static final String TAG = "PassatB7Http";
    public static final int PORT = 48112;
    private static final String ACTION_AVM_CONTROL = "com.passatb7.avm.RTSP_CONTROL";

    private final Context ctx;
    private final CarTelemetry telemetry;
    private final TripDatabase tripDb;
    private final ObdMonitor obdMonitor;
    private volatile boolean running = false;
    private volatile ServerSocket serverSocket;
    private volatile long lastSyncLogMs = 0L;
    private final ExecutorService clientPool = Executors.newFixedThreadPool(8, new ThreadFactory() {
        @Override public Thread newThread(Runnable r) {
            Thread t = new Thread(r, "PassatB7HttpWorker");
            t.setDaemon(true);
            return t;
        }
    });

    public AssistantHttpServer(Context ctx, CarTelemetry telemetry, TripDatabase tripDb, ObdMonitor obdMonitor) {
        this.ctx = ctx.getApplicationContext();
        this.telemetry = telemetry;
        this.tripDb = tripDb;
        this.obdMonitor = obdMonitor;
    }

    public synchronized void start() {
        if (running) return;
        running = true;
        Thread t = new Thread(new Runnable() {
            @Override public void run() { serveLoop(); }
        }, "PassatB7HttpServer");
        t.setDaemon(true);
        t.start();
    }

    public synchronized void stop() {
        running = false;
        ServerSocket ss = serverSocket;
        serverSocket = null;
        if (ss != null) {
            try { ss.close(); } catch (Throwable ignored) {}
        }
        clientPool.shutdownNow();
    }

    private void serveLoop() {
        while (running) {
            try (ServerSocket ss = new ServerSocket(PORT)) {
                ss.setReuseAddress(true);
                serverSocket = ss;
                Log.i(TAG, "Assistant API listening on :" + PORT);
                while (running) {
                    final Socket sock = ss.accept();
                    clientPool.execute(new Runnable() {
                        @Override public void run() { handleClient(sock); }
                    });
                }
            } catch (Throwable t) {
                if (running) {
                    try { Thread.sleep(2000L); } catch (InterruptedException ignored) {}
                }
            }
        }
    }

    private static String readHttpLine(BufferedInputStream bis) throws Exception {
        ByteArrayOutputStream baos = new ByteArrayOutputStream(128);
        int b;
        while ((b = bis.read()) != -1) {
            if (b == '\n') break;
            if (b != '\r') baos.write(b);
            if (baos.size() > 8192) break;
        }
        if (b == -1 && baos.size() == 0) return null;
        return new String(baos.toByteArray(), StandardCharsets.US_ASCII);
    }

    private boolean isAuthorized(Socket sock, String headerToken, String query) {
        InetAddress addr = sock.getInetAddress();
        if (addr != null && addr.isLoopbackAddress()) return true;
        String expected = RemoteCrypto.httpAuthToken(telemetry.remoteKey);
        if (TextUtils.isEmpty(expected)) return false;
        String provided = !TextUtils.isEmpty(headerToken) ? headerToken.trim() : param(query, "token").trim();
        return RemoteCrypto.constantTimeEquals(expected, provided);
    }

    private void handleClient(Socket sock) {
        OutputStream os = null;
        try {
            sock.setSoTimeout(12000);
            BufferedInputStream bis = new BufferedInputStream(sock.getInputStream());
            String reqLine = readHttpLine(bis);
            if (reqLine == null) return;
            int contentLen = 0;
            String authHeader = "";
            String line;
            while ((line = readHttpLine(bis)) != null && !line.isEmpty()) {
                if (line.regionMatches(true, 0, "content-length:", 0, 15)) {
                    try { contentLen = Integer.parseInt(line.substring(15).trim()); } catch (Throwable ignored) {}
                } else if (line.regionMatches(true, 0, "x-pb7-token:", 0, 12)) {
                    authHeader = line.substring(12).trim();
                }
            }
            if (contentLen < 0 || contentLen > 8388608) {
                os = new BufferedOutputStream(sock.getOutputStream());
                send(os, 413, "application/json", "{\"ok\":false,\"error\":\"Payload too large\"}");
                return;
            }
            String reqBody = "";
            if (contentLen > 0) {
                ByteArrayOutputStream bodyBuf = new ByteArrayOutputStream(Math.min(contentLen, 65536));
                byte[] chunk = new byte[8192];
                int remaining = contentLen;
                while (remaining > 0) {
                    int n = bis.read(chunk, 0, Math.min(chunk.length, remaining));
                    if (n < 0) break;
                    bodyBuf.write(chunk, 0, n);
                    remaining -= n;
                }
                reqBody = new String(bodyBuf.toByteArray(), StandardCharsets.UTF_8);
            }

            String[] parts = reqLine.split(" ");
            String method = parts.length > 0 ? parts[0].toUpperCase() : "GET";
            String target = parts.length > 1 ? parts[1] : "/";
            int qIdx = target.indexOf('?');
            String path = qIdx >= 0 ? target.substring(0, qIdx) : target;
            String query = qIdx >= 0 ? target.substring(qIdx + 1) : "";

            os = new BufferedOutputStream(sock.getOutputStream());

            if (path.startsWith("/api/") && !isAuthorized(sock, authHeader, query)) {
                send(os, 401, "application/json", "{\"ok\":false,\"error\":\"Unauthorized\"}");
                return;
            }

            boolean isPost = "POST".equals(method);
            boolean isPrivilegedMutator = "/api/system/adb".equals(path)
                    || "/api/system/reboot".equals(path)
                    || "/api/update/apply".equals(path)
                    || "/api/dtc/clear".equals(path)
                    || "/api/trips/clear".equals(path)
                    || "/api/logs/clear".equals(path)
                    || "/api/backup/restore".equals(path)
                    || "/api/unlock_pin".equals(path);
            if (isPrivilegedMutator && !isPost) {
                send(os, 405, "application/json", "{\"ok\":false,\"error\":\"POST required\"}");
                return;
            }

            if ("/api/live".equals(path)) {
                String[] ips = resolveIps();
                JSONObject json = telemetry.toJson(tripDb.getSummary(telemetry), tripDb.getGarageSummary(telemetry),
                        ips[0], ips[1], ips[2]);
                send(os, 200, "application/json", json.toString());
                return;
            }
            if ("/api/sync".equals(path)) {
                long sinceMs = 0L;
                try {
                    String s = param(query, "since");
                    if (!TextUtils.isEmpty(s)) sinceMs = Long.parseLong(s);
                } catch (Throwable ignored) {}
                long now = System.currentTimeMillis();
                if (now - lastSyncLogMs > 1_800_000L) {
                    lastSyncLogMs = now;
                    String rem = sock.getInetAddress() != null ? sock.getInetAddress().getHostAddress() : "";
                    String via = "127.0.0.1".equals(rem) ? "Bluetooth SPP" : "Wi-Fi/HTTP (" + rem + ")";
                    tripDb.logEvent("INFO", "SYNC", "Phone synced offline logs via " + via);
                }
                send(os, 200, "application/json", tripDb.getSyncPayloadJson(sinceMs, telemetry).toString());
                return;
            }
            if ("/api/logs".equals(path)) {
                int lim = 120;
                try {
                    String s = param(query, "limit");
                    if (!TextUtils.isEmpty(s)) lim = Integer.parseInt(s);
                } catch (Throwable ignored) {}
                send(os, 200, "application/json", tripDb.listEventLogsJson(lim, 0L).toString());
                return;
            }
            if ("/api/logs/clear".equals(path)) {
                tripDb.clearLogs();
                send(os, 200, "application/json", "{\"ok\":true}");
                return;
            }
            if ("/api/notif".equals(path)) {
                JSONObject b = reqBody.isEmpty() ? new JSONObject() : new JSONObject(reqBody);
                HeadunitMasterService ms = HeadunitMasterService.sInstance;
                if (ms != null) {
                    ms.pushPhoneNotifFromHttp(
                            b.optString("pkg", ""),
                            b.optString("app", "Phone"),
                            b.optString("title", ""),
                            b.optString("text", ""),
                            b.optLong("ts", System.currentTimeMillis()));
                }
                send(os, 200, "application/json", "{\"ok\":true}");
                return;
            }
            if ("/api/voip".equals(path)) {
                JSONObject b = reqBody.isEmpty() ? new JSONObject() : new JSONObject(reqBody);
                HeadunitMasterService ms = HeadunitMasterService.sInstance;
                if (ms != null) {
                    ms.pushVoipFromHttp(
                            b.optString("app", "VoIP"),
                            b.optString("name", ""),
                            b.optString("number", ""),
                            b.optString("state", "RINGING"));
                }
                send(os, 200, "application/json", "{\"ok\":true}");
                return;
            }
            if ("/api/phone/recents".equals(path)) {
                JSONObject b = reqBody.isEmpty() ? new JSONObject() : new JSONObject(reqBody);
                HeadunitMasterService ms = HeadunitMasterService.sInstance;
                int merged = 0;
                if (ms != null) {
                    merged = ms.mergePhoneRecents(b.optJSONArray("recents"));
                }
                send(os, 200, "application/json", "{\"ok\":true,\"merged\":" + merged + "}");
                return;
            }
            if ("/api/trips".equals(path)) {
                send(os, 200, "application/json", tripDb.listTripsJson(5000).toString());
                return;
            }
            if ("/api/trip".equals(path)) {
                long id = -1L;
                try { id = Long.parseLong(param(query, "id")); } catch (Throwable ignored) {}
                send(os, 200, "application/json", tripDb.getTripDetailJson(id).toString());
                return;
            }
            if ("/api/trip/new".equals(path)) {
                tripDb.startNewTrip(telemetry);
                send(os, 200, "application/json", "{\"ok\":true}");
                return;
            }
            if ("/api/trip/finish".equals(path)) {
                tripDb.finishActiveTrip(telemetry);
                send(os, 200, "application/json", "{\"ok\":true}");
                return;
            }
            if ("/api/trips/clear".equals(path)) {
                tripDb.clearAll();
                send(os, 200, "application/json", "{\"ok\":true}");
                return;
            }
            if ("/api/garage".equals(path)) {
                send(os, 200, "application/json", tripDb.getGarageJson(telemetry).toString());
                return;
            }
            if ("/api/refuel/add".equals(path)) {
                JSONObject b = reqBody.isEmpty() ? new JSONObject() : new JSONObject(reqBody);
                double odo = b.optDouble("odometerKm", optD(query, "odo", 0.0));
                double lit = b.optDouble("liters", optD(query, "liters", 0.0));
                double ppl = b.optDouble("pricePerL", optD(query, "price", 0.0));
                double tot = b.optDouble("totalCost", optD(query, "total", 0.0));
                boolean full = b.optBoolean("fullTank", true);
                String ft = b.optString("fuelType", "Diesel");
                String st = b.optString("station", "");
                String notes = b.optString("notes", "");
                long ts = b.optLong("ts", 0L);
                if (ts <= 0 && !b.optString("date", "").isEmpty()) ts = TripDatabase.parseFlexibleDateMs(b.optString("date", ""));
                long id = ts > 0 ? tripDb.addRefuelAt(ts, odo, lit, ppl, tot, full, ft, st, notes)
                        : tripDb.addRefuel(odo, lit, ppl, tot, full, ft, st, notes);
                send(os, 200, "application/json", "{\"ok\":true,\"id\":" + id + "}");
                return;
            }
            if ("/api/refuel/del".equals(path)) {
                long id = Long.parseLong(param(query, "id"));
                tripDb.deleteRefuel(id);
                send(os, 200, "application/json", "{\"ok\":true}");
                return;
            }
            if ("/api/expense/add".equals(path)) {
                JSONObject b = reqBody.isEmpty() ? new JSONObject() : new JSONObject(reqBody);
                String cat = b.optString("category", "Service");
                String title = b.optString("title", "Maintenance");
                double odo = b.optDouble("odometerKm", 0.0);
                double cost = b.optDouble("cost", 0.0);
                double dueKm = b.optDouble("nextDueKm", 0.0);
                String notes = b.optString("notes", "");
                String photoPath = b.optString("photoPath", "");
                long ts = b.optLong("ts", 0L);
                if (ts <= 0 && !b.optString("date", "").isEmpty()) ts = TripDatabase.parseFlexibleDateMs(b.optString("date", ""));
                long id = ts > 0 ? tripDb.addExpenseAt(ts, cat, title, odo, cost, dueKm, notes, photoPath)
                        : tripDb.addExpense(cat, title, odo, cost, dueKm, notes, photoPath);
                send(os, 200, "application/json", "{\"ok\":true,\"id\":" + id + "}");
                return;
            }
            if ("/api/vehicle/profile".equals(path)) {
                if (!reqBody.isEmpty()) {
                    JSONObject saved = tripDb.saveVehicleProfileJson(new JSONObject(reqBody));
                    try { saved.put("ok", true); } catch (Throwable ignored) {}
                    send(os, 200, "application/json", saved.toString());
                } else {
                    send(os, 200, "application/json", tripDb.getVehicleProfileJson().toString());
                }
                return;
            }
            if ("/api/vehicle/history/import".equals(path)) {
                JSONObject b = reqBody.isEmpty() ? new JSONObject() : new JSONObject(reqBody);
                send(os, 200, "application/json", tripDb.importHistoryJsonOrCsv(b).toString());
                return;
            }
            if ("/api/vehicle/media/upload".equals(path)) {
                JSONObject b = reqBody.isEmpty() ? new JSONObject() : new JSONObject(reqBody);
                String rawName = b.optString("name", "photo_" + System.currentTimeMillis() + ".jpg");
                String safeName = rawName.replaceAll("[^a-zA-Z0-9_.-]", "_");
                String b64 = b.optString("dataB64", "");
                if (safeName.isEmpty() || b64.isEmpty()) {
                    send(os, 400, "application/json", "{\"ok\":false,\"error\":\"empty\"}");
                    return;
                }
                byte[] raw = android.util.Base64.decode(b64, android.util.Base64.DEFAULT);
                java.io.File dir = new java.io.File(ctx.getFilesDir(), "vehicle_media");
                dir.mkdirs();
                java.io.File dst = new java.io.File(dir, safeName);
                try (java.io.FileOutputStream fos = new java.io.FileOutputStream(dst)) {
                    fos.write(raw);
                }
                JSONObject up = new JSONObject();
                up.put("ok", true);
                up.put("name", safeName);
                up.put("size", raw.length);
                send(os, 200, "application/json", up.toString());
                return;
            }
            if ("/api/vehicle/media/list".equals(path)) {
                java.io.File dir = new java.io.File(ctx.getFilesDir(), "vehicle_media");
                org.json.JSONArray arr = new org.json.JSONArray();
                java.io.File[] fs = dir.exists() ? dir.listFiles() : null;
                if (fs != null) {
                    for (java.io.File f : fs) {
                        if (!f.isFile()) continue;
                        JSONObject item = new JSONObject();
                        item.put("name", f.getName());
                        item.put("size", f.length());
                        item.put("modified", f.lastModified());
                        arr.put(item);
                    }
                }
                send(os, 200, "application/json", arr.toString());
                return;
            }
            if ("/api/vehicle/media/get".equals(path)) {
                String safeName = URLDecoder.decode(param(query, "name"), "UTF-8").replaceAll("[^a-zA-Z0-9_.-]", "_");
                java.io.File f = new java.io.File(new java.io.File(ctx.getFilesDir(), "vehicle_media"), safeName);
                if (!f.isFile()) {
                    send(os, 404, "application/json", "{\"ok\":false}");
                    return;
                }
                byte[] raw = new byte[(int) Math.min(f.length(), 12 * 1024 * 1024L)];
                try (java.io.FileInputStream fis = new java.io.FileInputStream(f)) {
                    int off = 0, n;
                    while (off < raw.length && (n = fis.read(raw, off, raw.length - off)) > 0) off += n;
                }
                JSONObject res = new JSONObject();
                res.put("ok", true);
                res.put("name", safeName);
                res.put("dataB64", android.util.Base64.encodeToString(raw, android.util.Base64.NO_WRAP));
                send(os, 200, "application/json", res.toString());
                return;
            }
            if ("/api/expense/del".equals(path)) {
                long id = Long.parseLong(param(query, "id"));
                tripDb.deleteExpense(id);
                send(os, 200, "application/json", "{\"ok\":true}");
                return;
            }
            if ("/api/config".equals(path)) {
                String d = param(query, "displacement");
                String diesel = param(query, "diesel");
                String fp = param(query, "fuelPrice");
                String cur = param(query, "currency");
                String tankL = param(query, "tankL");
                String tankCal = param(query, "tankCal");
                String fCal = param(query, "fuelCal");
                String gala = param(query, "gala");
                String spdLim = param(query, "speedLimit");
                if (!TextUtils.isEmpty(d)) telemetry.engineDisplacementL = Float.parseFloat(d);
                if (!TextUtils.isEmpty(diesel)) telemetry.isDiesel = "1".equals(diesel) || "true".equalsIgnoreCase(diesel);
                if (!TextUtils.isEmpty(fp)) telemetry.defaultFuelPrice = Float.parseFloat(fp);
                if (!TextUtils.isEmpty(tankL)) telemetry.tankCapacityL = Float.parseFloat(tankL);
                if (!TextUtils.isEmpty(tankCal)) telemetry.tankCalOffsetPct = Float.parseFloat(tankCal);
                if (!TextUtils.isEmpty(fCal)) telemetry.fuelCalFactor = Math.max(0.6f, Math.min(1.5f, Float.parseFloat(fCal)));
                if (!TextUtils.isEmpty(gala)) telemetry.galaEnabled = "1".equals(gala) || "true".equalsIgnoreCase(gala);
                if (!TextUtils.isEmpty(spdLim)) telemetry.speedLimitWarnKmh = Math.max(0, Integer.parseInt(spdLim));
                if (!TextUtils.isEmpty(cur)) {
                    String up = cur.toUpperCase();
                    telemetry.currencyCode = up;
                    if ("BAM".equals(up) || "KM".equals(up)) { telemetry.currencyCode = "BAM"; telemetry.currencySymbol = "KM"; }
                    else if ("EUR".equals(up)) telemetry.currencySymbol = "€";
                    else if ("USD".equals(up)) telemetry.currencySymbol = "$";
                    else if ("GBP".equals(up)) telemetry.currencySymbol = "£";
                    else telemetry.currencySymbol = up;
                }
                if (HeadunitMasterService.sInstance != null) HeadunitMasterService.sInstance.saveCarConfig();
                JSONObject cfgRes = new JSONObject();
                cfgRes.put("ok", true);
                cfgRes.put("currency", telemetry.currencySymbol);
                send(os, 200, "application/json", cfgRes.toString());
                return;
            }
            if ("/api/dtc/report.html".equals(path)) {
                send(os, 200, "text/html", tripDb.getMechanicReportHtml(telemetry));
                return;
            }
            if ("/api/service/list".equals(path)) {
                send(os, 200, "application/json", tripDb.listServiceChecklistJson(telemetry).toString());
                return;
            }
            if ("/api/service/update".equals(path)) {
                JSONObject b = reqBody.isEmpty() ? new JSONObject() : new JSONObject(reqBody);
                JSONObject res = tripDb.markServiceDoneJson(
                        b.optLong("id", 0L),
                        b.optString("title", ""),
                        b.optDouble("odoKm", 0.0),
                        b.optDouble("intervalKm", 15000.0),
                        b.optDouble("cost", 0.0),
                        b.optString("dueDate", ""));
                send(os, 200, "application/json", res.toString());
                return;
            }
            if ("/api/camera/sentry".equals(path)) {
                RemoteRelayClient rc = HeadunitMasterService.sInstance != null ? HeadunitMasterService.sInstance.getRemoteRelay() : null;
                String act = param(query, "action");
                if (rc != null) {
                    if ("start".equalsIgnoreCase(act)) {
                        int mins = 10;
                        try { mins = Integer.parseInt(param(query, "min")); } catch (Throwable ignored) {}
                        rc.setSentryLoop(true, mins);
                    } else if ("stop".equalsIgnoreCase(act)) {
                        rc.setSentryLoop(false, 0);
                    }
                    send(os, 200, "application/json", rc.getSentryStatusJson().toString());
                } else {
                    send(os, 200, "application/json", "{\"active\":false}");
                }
                return;
            }
            if ("/api/nav/push".equals(path)) {
                JSONObject b = reqBody.isEmpty() ? new JSONObject() : new JSONObject(reqBody);
                double nLat = b.optDouble("lat", optD(query, "lat", 0.0));
                double nLon = b.optDouble("lon", optD(query, "lon", 0.0));
                String lbl = b.optString("label", URLDecoder.decode(param(query, "label"), "UTF-8"));
                boolean ok = HeadunitMasterService.sInstance != null
                        && HeadunitMasterService.sInstance.launchCarNavigation(nLat, nLon, lbl);
                send(os, 200, "application/json", "{\"ok\":" + ok + "}");
                return;
            }
            if ("/api/update/check".equals(path)) {
                send(os, 200, "application/json", GitHubUpdater.checkForUpdate(ctx).toString());
                return;
            }
            if ("/api/update/apply".equals(path)) {
                send(os, 200, "application/json", GitHubUpdater.downloadAndInstall(ctx, tripDb).toString());
                return;
            }
            if ("/api/hud/toggle".equals(path)) {
                boolean on = HeadunitMasterService.sInstance != null && HeadunitMasterService.sInstance.toggleHud();
                send(os, 200, "application/json", "{\"ok\":true,\"hudEnabled\":" + on + "}");
                return;
            }
            if ("/api/dock/toggle".equals(path)) {
                boolean on = HeadunitMasterService.sInstance != null && HeadunitMasterService.sInstance.toggleSmartDock();
                send(os, 200, "application/json", "{\"ok\":true,\"dockEnabled\":" + on + "}");
                return;
            }
            if ("/api/audio/nav_mix".equals(path)) {
                if ("POST".equals(method)) {
                    String rawLvl = param(query, "level");
                    if (rawLvl.isEmpty() && !reqBody.isEmpty()) {
                        JSONObject b = new JSONObject(reqBody);
                        rawLvl = String.valueOf(b.opt("level"));
                    }
                    int lvl = "off".equalsIgnoreCase(rawLvl) ? -1 : Integer.parseInt(rawLvl.trim());
                    JSONObject res = GitHubUpdater.applyNavMixLevel(ctx, lvl);
                    if (tripDb != null) tripDb.logEvent("INFO", "AUDIO", "Navigation mix level set to " + (lvl < 0 ? "OFF" : lvl));
                    send(os, 200, "application/json", res.toString());
                } else {
                    JSONObject res = new JSONObject();
                    res.put("ok", true);
                    res.put("navMixLevel", GitHubUpdater.readNavMixLevel(ctx));
                    send(os, 200, "application/json", res.toString());
                }
                return;
            }
            if ("/api/audio/viper_presets".equals(path)) {
                send(os, 200, "application/json", GitHubUpdater.syncViperPresetsToSdcard().toString());
                return;
            }
            if ("/api/unlock_pin".equals(path)) {
                if (HeadunitMasterService.sInstance == null) {
                    send(os, 503, "application/json", "{\"ok\":false,\"error\":\"Service unavailable\"}");
                    return;
                }
                HeadunitMasterService.sInstance.unlockIgnitionPin();
                send(os, 200, "application/json", "{\"ok\":true,\"unlocked\":true}");
                return;
            }
            if ("/api/tts/toggle".equals(path)) {
                boolean on = HeadunitMasterService.sInstance != null && HeadunitMasterService.sInstance.toggleTts();
                send(os, 200, "application/json", "{\"ok\":true,\"ttsEnabled\":" + on + "}");
                return;
            }
            if ("/api/camera/walkaround".equals(path)) {
                RemoteRelayClient rc = HeadunitMasterService.sInstance != null ? HeadunitMasterService.sInstance.getRemoteRelay() : null;
                JSONObject res = rc != null ? rc.captureWalkaroundBurstJson() : new JSONObject("{\"ok\":false}");
                send(os, 200, "application/json", res.toString());
                return;
            }
            if ("/api/share/start".equals(path)) {
                RemoteRelayClient rc = HeadunitMasterService.sInstance != null ? HeadunitMasterService.sInstance.getRemoteRelay() : null;
                String tok = param(query, "token");
                if (TextUtils.isEmpty(tok)) tok = RemoteCrypto.generatePairingKey().replace("PB7-", "SH-");
                if (rc != null) rc.setLiveShareToken(tok);
                JSONObject sh = new JSONObject();
                sh.put("ok", true);
                sh.put("token", tok);
                send(os, 200, "application/json", sh.toString());
                return;
            }
            if ("/api/share/stop".equals(path)) {
                RemoteRelayClient rc = HeadunitMasterService.sInstance != null ? HeadunitMasterService.sInstance.getRemoteRelay() : null;
                if (rc != null) rc.setLiveShareToken("");
                send(os, 200, "application/json", "{\"ok\":true}");
                return;
            }
            if ("/api/watchdog".equals(path)) {
                JSONObject w = new JSONObject();
                w.put("networkType", telemetry.networkType);
                w.put("simDbm", telemetry.simSignalDbm);
                w.put("hotspotStatus", telemetry.hotspotStatus);
                w.put("relayStatus", telemetry.remoteRelayStatus);
                send(os, 200, "application/json", w.toString());
                return;
            }
            if ("/api/backup/export".equals(path)) {
                send(os, 200, "application/json", tripDb.getBackupJson(telemetry).toString());
                return;
            }
            if ("/api/backup/restore".equals(path)) {
                JSONObject b = reqBody.isEmpty() ? new JSONObject() : new JSONObject(reqBody);
                int cnt = tripDb.restoreBackupJson(b);
                send(os, 200, "application/json", "{\"ok\":true,\"restored\":" + cnt + "}");
                return;
            }
            if ("/api/camera/start".equals(path) || "/api/camera/view".equals(path)) {
                String view = param(query, "view");
                if (TextUtils.isEmpty(view)) view = param(query, "mode");
                Intent i = new Intent(ACTION_AVM_CONTROL);
                i.setPackage("com.ivicar.avm");
                i.putExtra("cmd", "start");
                if (!TextUtils.isEmpty(view)) i.putExtra("view", view);
                ctx.sendBroadcast(i);
                Intent i2 = new Intent(ACTION_AVM_CONTROL);
                i2.putExtra("cmd", "start");
                if (!TextUtils.isEmpty(view)) i2.putExtra("view", view);
                ctx.sendBroadcast(i2);
                send(os, 200, "application/json", "{\"ok\":true}");
                return;
            }
            if ("/api/camera/stop".equals(path)) {
                Intent i = new Intent(ACTION_AVM_CONTROL);
                i.setPackage("com.ivicar.avm");
                i.putExtra("cmd", "stop");
                ctx.sendBroadcast(i);
                send(os, 200, "application/json", "{\"ok\":true}");
                return;
            }
            if ("/api/obd/start".equals(path)) {
                String mac = URLDecoder.decode(param(query, "mac"), "UTF-8");
                boolean ble = "1".equals(param(query, "ble")) || "true".equalsIgnoreCase(param(query, "ble"));
                String useMac = mac.isEmpty() ? ObdMonitor.getSavedMac(ctx) : mac;
                obdMonitor.stop();
                ObdMonitor.saveConfig(ctx, useMac, "", ble || ObdMonitor.isForceBle(ctx), true);
                obdMonitor.start();
                tripDb.logEvent("INFO", "OBD", "OBD2 monitor started" + (mac.isEmpty() ? "" : " (" + mac + ")"));
                send(os, 200, "application/json", "{\"ok\":true}");
                return;
            }
            if ("/api/obd/stop".equals(path)) {
                ObdMonitor.saveConfig(ctx, ObdMonitor.getSavedMac(ctx), false);
                obdMonitor.stop();
                tripDb.logEvent("INFO", "OBD", "OBD2 monitor stopped");
                send(os, 200, "application/json", "{\"ok\":true}");
                return;
            }
            if ("/api/dtc".equals(path)) {
                send(os, 200, "application/json", tripDb.getDtcSummaryJson(telemetry, 0L).toString());
                return;
            }
            if ("/api/dtc/scan".equals(path)) {
                obdMonitor.requestDtcScan();
                tripDb.logEvent("INFO", "DTC", "Manual OBD2 DTC scan requested");
                send(os, 200, "application/json", "{\"ok\":true}");
                return;
            }
            if ("/api/dtc/clear".equals(path)) {
                if (telemetry.effectiveSpeedKmh() >= 2.0f) {
                    send(os, 409, "application/json", "{\"ok\":false,\"error\":\"Vehicle must be parked (<2 km/h) to clear DTCs\"}");
                    return;
                }
                obdMonitor.requestClearDtcs();
                tripDb.logEvent("WARN", "DTC", "OBD2 Mode 04 DTC clear requested");
                send(os, 200, "application/json", "{\"ok\":true}");
                return;
            }
            if ("/api/dpf".equals(path)) {
                send(os, 200, "application/json", tripDb.getDpfSummaryJson(telemetry, 0L).toString());
                return;
            }
            if ("/api/dpf/mark".equals(path)) {
                String act = param(query, "action");
                send(os, 200, "application/json", tripDb.markManualRegen(telemetry, act).toString());
                return;
            }
            if ("/api/perf".equals(path)) {
                send(os, 200, "application/json", tripDb.getPerfSummaryJson(telemetry).toString());
                return;
            }
            if ("/api/perf/arm".equals(path)) {
                tripDb.armPerfTimer(telemetry);
                send(os, 200, "application/json", "{\"ok\":true,\"armed\":" + telemetry.perfArmed + "}");
                return;
            }
            if ("/api/analytics".equals(path)) {
                send(os, 200, "application/json", tripDb.getAnalyticsJson(telemetry).toString());
                return;
            }
            if ("/api/geofences".equals(path)) {
                send(os, 200, "application/json", tripDb.listGeofencesJson().toString());
                return;
            }
            if ("/api/geofence/add".equals(path)) {
                JSONObject b = reqBody.isEmpty() ? new JSONObject() : new JSONObject(reqBody);
                String name = b.optString("name", URLDecoder.decode(param(query, "name"), "UTF-8"));
                double lat = b.optDouble("lat", optD(query, "lat", telemetry.lat));
                double lon = b.optDouble("lon", optD(query, "lon", telemetry.lon));
                double rad = b.optDouble("radiusM", optD(query, "radiusM", 180.0));
                long id = tripDb.addGeofence(name, lat, lon, rad);
                send(os, 200, "application/json", "{\"ok\":true,\"id\":" + id + "}");
                return;
            }
            if ("/api/geofence/del".equals(path)) {
                long id = Long.parseLong(param(query, "id"));
                tripDb.deleteGeofence(id);
                send(os, 200, "application/json", "{\"ok\":true}");
                return;
            }
            if ("/api/park/snap.jpg".equals(path)) {
                java.io.File snapF = new java.io.File(ctx.getFilesDir(), "last_park_360.jpg");
                if (snapF.isFile() && snapF.length() > 200) {
                    byte[] bytes = new byte[(int) snapF.length()];
                    try (java.io.FileInputStream fis = new java.io.FileInputStream(snapF)) {
                        int off = 0;
                        while (off < bytes.length) {
                            int n = fis.read(bytes, off, bytes.length - off);
                            if (n < 0) break;
                            off += n;
                        }
                    }
                    String hdr = "HTTP/1.1 200 OK\r\nContent-Type: image/jpeg\r\nContent-Length: " + bytes.length
                            + "\r\nCache-Control: no-store\r\nConnection: close\r\n\r\n";
                    os.write(hdr.getBytes(StandardCharsets.US_ASCII));
                    os.write(bytes);
                    os.flush();
                } else {
                    send(os, 404, "application/json", "{\"error\":\"No saved park snapshot\"}");
                }
                return;
            }
            if ("/api/remote/config".equals(path)) {
                HeadunitMasterService ms = HeadunitMasterService.sInstance;
                RemoteRelayClient rc = ms != null ? ms.getRemoteRelay() : null;
                if (rc != null) {
                    if (!reqBody.isEmpty()) {
                        JSONObject b = new JSONObject(reqBody);
                        boolean en = b.optBoolean("enabled", rc.isEnabled());
                        String key = b.optString("key", rc.getSecretKey());
                        String brk = b.optString("broker", rc.getBrokerSpec());
                        rc.configure(en, key, brk);
                    } else {
                        String key = param(query, "key");
                        String enStr = param(query, "enabled");
                        String brk = param(query, "broker");
                        boolean en = enStr.isEmpty() ? rc.isEnabled() : ("1".equals(enStr) || "true".equalsIgnoreCase(enStr));
                        if (!key.isEmpty() || !enStr.isEmpty() || !brk.isEmpty()) {
                            rc.configure(en, key.isEmpty() ? rc.getSecretKey() : key, brk.isEmpty() ? rc.getBrokerSpec() : brk);
                        }
                    }
                    JSONObject ro = new JSONObject();
                    ro.put("ok", true);
                    ro.put("enabled", rc.isEnabled());
                    ro.put("key", rc.getSecretKey());
                    ro.put("broker", rc.getBrokerSpec());
                    ro.put("status", telemetry.remoteRelayStatus);
                    send(os, 200, "application/json", ro.toString());
                } else {
                    send(os, 200, "application/json", "{\"ok\":false}");
                }
                return;
            }
            if ("/api/firebase/auth".equals(path)) {
                if (!reqBody.isEmpty()) {
                    JSONObject b = new JSONObject(reqBody);
                    FirebaseCloudClient.adoptTokensFromPhone(ctx, b.optString("uid", ""), b.optString("email", ""),
                            b.optString("idToken", ""), b.optString("refreshToken", ""));
                }
                JSONObject fo = new JSONObject();
                fo.put("ok", true);
                fo.put("signedIn", FirebaseCloudClient.isSignedIn(ctx));
                fo.put("uid", FirebaseCloudClient.getUid(ctx));
                fo.put("email", FirebaseCloudClient.getEmail(ctx));
                fo.put("lastSyncWallMs", FirebaseCloudClient.getLastSyncWallMs(ctx));
                fo.put("status", FirebaseCloudClient.sLastCloudStatus);
                send(os, 200, "application/json", fo.toString());
                return;
            }
            if ("/api/firebase/sync".equals(path)) {
                boolean full = "1".equals(param(query, "full")) || "true".equalsIgnoreCase(param(query, "full"));
                send(os, 200, "application/json", FirebaseCloudClient.syncAllToCloudBlocking(ctx, tripDb, telemetry, full).toString());
                return;
            }
            if ("/api/firebase/restore".equals(path)) {
                send(os, 200, "application/json", FirebaseCloudClient.restoreAllFromCloudBlocking(ctx, tripDb, telemetry).toString());
                return;
            }
            if ("/api/commutes".equals(path)) {
                JSONObject co = new JSONObject();
                co.put("routes", tripDb != null ? tripDb.getCommutesJson() : new org.json.JSONArray());
                send(os, 200, "application/json", co.toString());
                return;
            }
            if ("/api/valet".equals(path)) {
                if (!reqBody.isEmpty() || !param(query, "active").isEmpty()) {
                    boolean on = false;
                    if (!reqBody.isEmpty()) on = new JSONObject(reqBody).optBoolean("active", false);
                    else on = "1".equals(param(query, "active")) || "true".equalsIgnoreCase(param(query, "active"));
                    if (tripDb != null) tripDb.setValetMode(on, telemetry);
                }
                JSONObject vo = new JSONObject();
                vo.put("ok", true);
                vo.put("active", telemetry.valetActive);
                vo.put("lat", telemetry.valetLat);
                vo.put("lon", telemetry.valetLon);
                vo.put("alerts", telemetry.valetAlerts);
                send(os, 200, "application/json", vo.toString());
                return;
            }
            if ("/api/tires".equals(path)) {
                if (!reqBody.isEmpty() && tripDb != null) {
                    JSONObject saved = tripDb.saveTiresJson(new JSONObject(reqBody), telemetry);
                    send(os, 200, "application/json", saved.toString());
                } else {
                    send(os, 200, "application/json", tripDb != null ? tripDb.getTiresJson().toString() : "{}");
                }
                return;
            }
            if ("/api/cloud/pull".equals(path)) {
                FirebaseCloudClient.requestCloudPullNow(ctx, telemetry, tripDb);
                send(os, 200, "application/json", "{\"ok\":true}");
                return;
            }
            if ("/api/docs".equals(path)) {
                if (!reqBody.isEmpty() && tripDb != null) {
                    send(os, 200, "application/json", tripDb.saveDocsJson(new JSONObject(reqBody)).toString());
                } else {
                    send(os, 200, "application/json", tripDb != null ? tripDb.getDocsJson().toString() : "{}");
                }
                return;
            }
            if ("/api/voice/brief".equals(path)) {
                HeadunitMasterService ms = HeadunitMasterService.sInstance;
                String brief = ms != null ? ms.speakVoiceBrief() : "";
                JSONObject bo = new JSONObject();
                bo.put("ok", !brief.isEmpty());
                bo.put("brief", brief);
                send(os, 200, "application/json", bo.toString());
                return;
            }
            if ("/api/battery/soh".equals(path)) {
                send(os, 200, "application/json", tripDb != null ? tripDb.getBemSohJson(telemetry).toString() : "{}");
                return;
            }
            if ("/api/hazards".equals(path)) {
                if (!reqBody.isEmpty() && tripDb != null) {
                    JSONObject b = new JSONObject(reqBody);
                    send(os, 200, "application/json", tripDb.addHazardCameraJson(b).toString());
                } else {
                    send(os, 200, "application/json", tripDb != null ? tripDb.getHazardCamerasJson().toString() : "[]");
                }
                return;
            }
            if ("/api/hazards/del".equals(path)) {
                long id = Long.parseLong(param(query, "id"));
                boolean ok = tripDb != null && id > 0 && tripDb.deleteHazardCamera(id);
                send(os, 200, "application/json", "{\"ok\":" + ok + "}");
                return;
            }
            if ("/api/trip/tag".equals(path)) {
                long id = -1L;
                try { id = Long.parseLong(param(query, "id")); } catch (Throwable ignored) {}
                String tag = param(query, "tag");
                if (!reqBody.isEmpty()) {
                    JSONObject b = new JSONObject(reqBody);
                    if (b.has("id")) id = b.optLong("id", id);
                    if (b.has("tag")) tag = b.optString("tag", tag);
                }
                boolean ok = tripDb != null && id > 0 && tripDb.setTripTag(id, tag);
                send(os, 200, "application/json", "{\"ok\":" + ok + "}");
                return;
            }
            if ("/api/trip/del".equals(path)) {
                long id = -1L;
                try { id = Long.parseLong(param(query, "id")); } catch (Throwable ignored) {}
                boolean ok = tripDb != null && id > 0 && tripDb.deleteTrip(id);
                send(os, 200, "application/json", "{\"ok\":" + ok + "}");
                return;
            }
            if ("/api/service/del".equals(path)) {
                long id = -1L;
                try { id = Long.parseLong(param(query, "id")); } catch (Throwable ignored) {}
                boolean ok = tripDb != null && id > 0 && tripDb.deleteServiceItem(id);
                send(os, 200, "application/json", "{\"ok\":" + ok + "}");
                return;
            }
            if ("/api/stations".equals(path)) {
                JSONObject so = new JSONObject();
                so.put("stations", tripDb != null ? tripDb.getStationRankingJson() : new org.json.JSONArray());
                so.put("tags", tripDb != null ? tripDb.getTripTagSummaryJson() : new JSONObject());
                send(os, 200, "application/json", so.toString());
                return;
            }
            if ("/api/report/monthly.html".equals(path)) {
                String html = tripDb != null ? tripDb.buildMonthlyReportHtml(telemetry) : "<h1>No Data</h1>";
                send(os, 200, "text/html", html);
                return;
            }
            if ("/api/curb/toggle".equals(path)) {
                HeadunitMasterService ms = HeadunitMasterService.sInstance;
                boolean on = ms != null && ms.toggleCurbCam();
                send(os, 200, "application/json", "{\"ok\":true,\"enabled\":" + on + "}");
                return;
            }
            if ("/api/drivers".equals(path)) {
                if (!reqBody.isEmpty() && tripDb != null) {
                    send(os, 200, "application/json", tripDb.saveDriverProfileJson(new JSONObject(reqBody)).toString());
                } else {
                    send(os, 200, "application/json", tripDb != null ? tripDb.listDriversJson().toString() : "[]");
                }
                return;
            }
            if ("/api/parts".equals(path)) {
                send(os, 200, "application/json", tripDb != null ? tripDb.getOemPartsSpecJson().toString() : "[]");
                return;
            }
            if ("/api/trips/reimburse.csv".equals(path)) {
                String csv = tripDb != null ? tripDb.buildReimburseCsv(param(query, "tag"), telemetry) : "";
                send(os, 200, "text/csv", csv);
                return;
            }
            if ("/api/system/adb".equals(path)) {
                JSONObject res = GitHubUpdater.enableWifiAdb();
                if (tripDb != null) tripDb.logEvent("INFO", "SYS", "Wi-Fi ADB :5555 enabled (ok=" + res.optBoolean("ok") + ")");
                send(os, 200, "application/json", res.toString());
                return;
            }
            if ("/api/system/reboot".equals(path)) {
                if (tripDb != null) tripDb.logEvent("WARN", "SYS", "Reboot requested via API/UI");
                send(os, 200, "application/json", "{\"ok\":true,\"rebooting\":true}");
                GitHubUpdater.rebootHeadunitDelayed();
                return;
            }

            send(os, 200, "text/html", WEB_DASHBOARD_HTML);
        } catch (NumberFormatException | org.json.JSONException badReq) {
            if (os != null) {
                try {
                    JSONObject err = new JSONObject();
                    err.put("ok", false);
                    err.put("error", "Bad request: " + badReq.getMessage());
                    send(os, 400, "application/json", err.toString());
                } catch (Throwable ignored) {}
            }
        } catch (Throwable ignored) {
        } finally {
            try { sock.close(); } catch (Throwable ignored) {}
        }
    }

    private static double optD(String q, String k, double def) {
        String s = param(q, k);
        if (TextUtils.isEmpty(s)) return def;
        try { return Double.parseDouble(s); } catch (Throwable ignored) { return def; }
    }

    private static void send(OutputStream os, int code, String ctype, String body) throws Exception {
        byte[] b = body.getBytes(StandardCharsets.UTF_8);
        String reason = code == 200 ? "OK" : (code == 400 ? "Bad Request" : (code == 401 ? "Unauthorized"
                : (code == 404 ? "Not Found" : (code == 405 ? "Method Not Allowed" : (code == 409 ? "Conflict" : "Error")))));
        String hdr = "HTTP/1.1 " + code + " " + reason + "\r\n"
                + "Content-Type: " + ctype + "; charset=utf-8\r\n"
                + "X-Content-Type-Options: nosniff\r\n"
                + "Cache-Control: no-store\r\n"
                + "Content-Length: " + b.length
                + "\r\nConnection: close\r\n\r\n";
        os.write(hdr.getBytes(StandardCharsets.US_ASCII));
        os.write(b);
        os.flush();
    }

    private static String param(String q, String key) {
        if (TextUtils.isEmpty(q)) return "";
        for (String p : q.split("&")) {
            int eq = p.indexOf('=');
            if (eq > 0 && key.equals(p.substring(0, eq))) return p.substring(eq + 1);
        }
        return "";
    }

    public static String[] resolveIps() {
        String hostIp = "192.168.43.1";
        String tailscaleIp = "";
        String hotspotIp = "";
        try {
            Enumeration<NetworkInterface> ifaces = NetworkInterface.getNetworkInterfaces();
            while (ifaces != null && ifaces.hasMoreElements()) {
                NetworkInterface ni = ifaces.nextElement();
                if (!ni.isUp() || ni.isLoopback()) continue;
                String name = ni.getName() == null ? "" : ni.getName().toLowerCase();
                Enumeration<InetAddress> addrs = ni.getInetAddresses();
                while (addrs.hasMoreElements()) {
                    InetAddress a = addrs.nextElement();
                    String ha = a.getHostAddress();
                    if (ha == null || ha.contains(":") || ha.startsWith("127.")) continue;
                    if (name.contains("tun") || ha.startsWith("100.")) tailscaleIp = ha;
                    else if (name.contains("ap") || ha.startsWith("192.168.43.")) hotspotIp = ha;
                    else hostIp = ha;
                }
            }
        } catch (Throwable ignored) {}
        if (!hotspotIp.isEmpty() && "192.168.43.1".equals(hostIp)) hostIp = hotspotIp;
        return new String[]{hostIp, tailscaleIp, hotspotIp};
    }

    private static final String WEB_DASHBOARD_HTML = "<!doctype html><html><head><meta charset='utf-8'>"
            + "<meta name='viewport' content='width=device-width,initial-scale=1'>"
            + "<title>Passat B7 Assistant</title>"
            + "<style>body{background:#090d14;color:#e2e8f0;font-family:system-ui;margin:0;padding:16px}"
            + ".card{background:#121a26;border:1px solid #1e2d42;border-radius:16px;padding:16px;margin-bottom:14px}"
            + ".grid{display:grid;grid-template-columns:1fr 1fr;gap:10px}.val{font-size:24px;font-weight:700;color:#60a5fa}"
            + ".lbl{font-size:12px;color:#94a3b8}img{width:100%;border-radius:12px;background:#000}</style></head><body>"
            + "<h2>VW Passat B7 2.0 TDI 130kW DSG</h2>"
            + "<div class='card'><div class='grid'>"
            + "<div><div class='lbl'>Speed / DSG</div><div id='spd' class='val'>--</div></div>"
            + "<div><div class='lbl'>Trip / Avg Fuel</div><div id='km' class='val'>--</div></div>"
            + "<div><div class='lbl'>Max / Avg Spd</div><div id='maxavg' class='val'>--</div></div>"
            + "<div><div class='lbl'>Volt / Coolant</div><div id='vc' class='val'>--</div></div>"
            + "</div><p id='meta' class='lbl'></p></div>"
            + "<div class='card'><div class='lbl'>360 Live Stream (<span id='rtsp'></span>)</div>"
            + "<img id='cam' src='' alt='360 Stream'/></div>"
            + "<script>async function tick(){try{const r=await fetch('/api/live');const d=await r.json();"
            + "spd.textContent=d.speed.toFixed(0)+' km/h ('+(d.estGear>0?'D'+d.estGear:d.shiftHint)+')';"
            + "km.textContent=(d.tripKm||0).toFixed(2)+' km · '+(d.tripAvgFuel>0?d.tripAvgFuel.toFixed(1):'--')+'L';"
            + "maxavg.textContent=(d.tripMaxSpeed||0).toFixed(0)+' / '+(d.tripAvgSpeed||0).toFixed(0);"
            + "vc.textContent=(d.volt>0?d.volt.toFixed(1)+'V':'--')+' / '+(d.coolantC>-100?d.coolantC.toFixed(0)+'C':'--');"
            + "meta.textContent='RPM: '+d.rpm+' | Gear Ratio: '+(d.gearRatio||0).toFixed(2)+' ('+d.shiftHint+') | Today: '+(d.todayKm||0).toFixed(1)+' km';"
            + "rtsp.textContent=d.rtspUrl;"
            + "if(!cam.dataset.s){cam.dataset.s=1;cam.src='http://'+location.hostname+':8555/stream.mjpeg';}"
            + "}catch(e){}}setInterval(tick,1000);tick();</script></body></html>";
}
