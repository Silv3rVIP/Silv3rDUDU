package com.passatb7.headunit;

import android.content.Context;
import android.content.SharedPreferences;
import android.text.TextUtils;
import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.Iterator;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.atomic.AtomicBoolean;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Headunit Firebase Cloud sync client (Firestore REST + Firebase Auth + Storage + Crash Logs + Remote Config).
 * Works cleanly on rooted K4811 without needing Google Play Services / Gradle SDK bloat.
 */
public final class FirebaseCloudClient {
    public static final String PROJECT_ID = "passatb7-car-cloud";
    public static final String DATABASE_ID = "(default)";
    public static final String API_KEY = "AIzaSyCpXuvVcp3ga3TBznDoUaw_xxo_L1toqm8";
    public static final String APP_ID = "1:1027842534100:android:371b45775f1fa8119ee941";
    public static final String STORAGE_BUCKET = "passatb7-car-cloud.firebasestorage.app";

    private static final String PREFS = "passatb7_headunit_firebase";
    private static final Object TOKEN_LOCK = new Object();
    private static final ExecutorService CLOUD_EXEC = Executors.newSingleThreadExecutor(new ThreadFactory() {
        @Override public Thread newThread(Runnable r) {
            Thread t = new Thread(r, "Pb7HeadunitCloud");
            t.setDaemon(true);
            return t;
        }
    });
    private static final ExecutorService LIVE_EXEC = Executors.newSingleThreadExecutor(new ThreadFactory() {
        @Override public Thread newThread(Runnable r) {
            Thread t = new Thread(r, "Pb7HeadunitLive");
            t.setDaemon(true);
            return t;
        }
    });
    private static volatile boolean crashInstalled = false;
    private static volatile long lastTelemetryPushMs = 0L;
    private static volatile long lastHistoryPushMs = 0L;
    private static volatile long lastPullMs = 0L;
    private static volatile long lastCmdPollMs = 0L;
    private static volatile long lastSyncReqMs = 0L;
    private static volatile long sBackoffUntilMs = 0L;
    private static volatile int sFailStreak = 0;
    private static volatile boolean sWasOffline = false;
    private static volatile boolean sInitialPullDone = false;
    private static volatile boolean sSyncRequested = false;
    private static volatile boolean sPullRequested = false;
    private static volatile boolean sCatchupPending = false;
    private static final AtomicBoolean sSyncRunning = new AtomicBoolean(false);
    private static final AtomicBoolean sLiveRunning = new AtomicBoolean(false);
    private static volatile String lastSettingsHash = "";
    private static volatile String lastProfileHash = "";
    private static volatile String lastTiresHash = "";
    private static volatile String lastDocsHash = "";
    private static volatile String lastTotalsHash = "";
    private static volatile String lastSvcHash = "";
    private static volatile String lastZonesHash = "";
    private static volatile String lastHazardsHash = "";
    private static volatile String lastDriversHash = "";
    private static volatile Context sAppCtx = null;
    private static volatile long sLastErrLogMs = 0L;
    private static volatile String sLastErrKey = "";
    public static volatile String sLastCloudStatus = "Not signed in";

    private FirebaseCloudClient() {}

    private static Context rememberCtx(Context ctx) {
        if (ctx != null && sAppCtx == null) sAppCtx = ctx.getApplicationContext();
        return sAppCtx;
    }

    private static String trunc(String s, int maxLen) {
        if (s == null) return "";
        return s.length() > maxLen ? s.substring(0, maxLen) : s;
    }

    public static boolean isSignedIn(Context ctx) {
        SharedPreferences sp = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        return !TextUtils.isEmpty(sp.getString("uid", "")) && !TextUtils.isEmpty(sp.getString("refresh_token", ""));
    }

    public static String getUid(Context ctx) {
        return ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString("uid", "");
    }

    public static String getEmail(Context ctx) {
        return ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString("email", "");
    }

    public static long getLastSyncWallMs(Context ctx) {
        return ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getLong("last_cloud_sync_wall", 0L);
    }

    public static void signOut(Context ctx) {
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().clear().apply();
        sLastCloudStatus = "Signed out";
    }

    public static JSONObject signInEmailPassword(Context ctx, String email, String pass) {
        return authRequest(ctx,
                "https://identitytoolkit.googleapis.com/v1/accounts:signInWithPassword?key=" + API_KEY,
                email, pass);
    }

    public static JSONObject signUpEmailPassword(Context ctx, String email, String pass) {
        return authRequest(ctx,
                "https://identitytoolkit.googleapis.com/v1/accounts:signUp?key=" + API_KEY,
                email, pass);
    }

    public static void adoptTokensFromPhone(Context ctx, String uid, String email, String idToken, String refreshToken) {
        synchronized (TOKEN_LOCK) {
            ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                    .putString("uid", uid)
                    .putString("email", email == null ? "" : email)
                    .putString("id_token", idToken == null ? "" : idToken)
                    .putString("refresh_token", refreshToken == null ? "" : refreshToken)
                    .putLong("exp_ms", 0L)
                    .apply();
        }
    }

    private static JSONObject authRequest(Context ctx, String urlStr, String email, String pass) {
        JSONObject out = new JSONObject();
        try {
            JSONObject body = new JSONObject();
            body.put("email", email);
            body.put("password", pass);
            body.put("returnSecureToken", true);
            JSONObject resp = httpJson("POST", urlStr, null, body.toString(), 8000);
            if (resp != null && !resp.has("error") && !TextUtils.isEmpty(resp.optString("idToken"))) {
                saveTokens(ctx, resp.optString("localId"), resp.optString("email", email),
                        resp.optString("idToken"), resp.optString("refreshToken"), resp.optLong("expiresIn", 3600L));
                out.put("ok", true);
                out.put("uid", resp.optString("localId"));
            } else {
                out.put("ok", false);
                out.put("error", resp != null && resp.has("error") ? resp.optJSONObject("error").optString("message") : "Network error");
            }
        } catch (Throwable t) {
            try { out.put("ok", false); out.put("error", String.valueOf(t.getMessage())); } catch (Throwable ignored) {}
        }
        return out;
    }

    private static void saveTokens(Context ctx, String uid, String email, String idTok, String refTok, long expSec) {
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                .putString("uid", uid)
                .putString("email", email)
                .putString("id_token", idTok)
                .putString("refresh_token", refTok)
                .putLong("exp_ms", System.currentTimeMillis() + (Math.max(300L, expSec - 120L) * 1000L))
                .apply();
    }

    private static void invalidateIdToken(Context ctx) {
        synchronized (TOKEN_LOCK) {
            ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putLong("exp_ms", 0L).apply();
        }
    }

    public static String ensureIdToken(Context ctx) {
        synchronized (TOKEN_LOCK) {
            SharedPreferences sp = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
            String tok = sp.getString("id_token", "");
            String ref = sp.getString("refresh_token", "");
            long exp = sp.getLong("exp_ms", 0L);
            long now = System.currentTimeMillis();
            if (!TextUtils.isEmpty(tok) && now < exp && (exp - now) <= 3600_000L) return tok;
            if (TextUtils.isEmpty(ref)) return "";
            try {
                String form = "grant_type=refresh_token&refresh_token=" + URLEncoder.encode(ref, "UTF-8");
                JSONObject r = httpForm("https://securetoken.googleapis.com/v1/token?key=" + API_KEY, form);
                if (r != null && !TextUtils.isEmpty(r.optString("id_token"))) {
                    saveTokens(ctx, sp.getString("uid", ""), sp.getString("email", ""),
                            r.optString("id_token"), r.optString("refresh_token", ref), r.optLong("expires_in", 3600L));
                    return r.optString("id_token");
                }
            } catch (Throwable ignored) {}
            return "";
        }
    }

    public static void requestCloudSyncSoon(final Context ctx, final CarTelemetry t, final TripDatabase tripDb) {
        if (ctx == null || tripDb == null) return;
        sSyncRequested = true;
        final long now = System.currentTimeMillis();
        if (!isSignedIn(ctx) || (now - lastSyncReqMs) < 1500L) return;
        if (t != null && "Offline".equals(t.networkType)) {
            sWasOffline = true;
            return;
        }
        lastSyncReqMs = now;
        if (!sSyncRunning.compareAndSet(false, true)) return;
        CLOUD_EXEC.execute(new Runnable() {
            @Override public void run() {
                try {
                    JSONObject r = syncAllToCloudBlocking(ctx.getApplicationContext(), tripDb,
                            t != null ? t : HeadunitMasterService.TELEMETRY, false);
                    if (r != null && r.optBoolean("ok", false)) {
                        sSyncRequested = false;
                        sWasOffline = false;
                        sFailStreak = 0;
                        sBackoffUntilMs = 0L;
                        lastHistoryPushMs = System.currentTimeMillis();
                    }
                } catch (Throwable ignored) {
                } finally {
                    sSyncRunning.set(false);
                }
            }
        });
    }

    public static void requestCloudPullNow(final Context ctx, final CarTelemetry t, final TripDatabase tripDb) {
        if (ctx == null || tripDb == null || !isSignedIn(ctx)) return;
        sPullRequested = true;
        if (!sSyncRunning.compareAndSet(false, true)) return;
        CLOUD_EXEC.execute(new Runnable() {
            @Override public void run() {
                try {
                    JSONObject sr = syncAllToCloudBlocking(ctx.getApplicationContext(), tripDb,
                            t != null ? t : HeadunitMasterService.TELEMETRY, false);
                    JSONObject rr = restoreAllFromCloudBlocking(ctx.getApplicationContext(), tripDb,
                            t != null ? t : HeadunitMasterService.TELEMETRY);
                    if (rr != null && rr.optBoolean("ok", false)) {
                        sPullRequested = false;
                        sInitialPullDone = true;
                        lastPullMs = System.currentTimeMillis();
                    }
                    if (sr != null && sr.optBoolean("ok", false)) {
                        sSyncRequested = false;
                    }
                } catch (Throwable ignored) {
                } finally {
                    sSyncRunning.set(false);
                }
            }
        });
    }

    public static void onTelemetryTick(final Context ctx, final CarTelemetry t, final TripDatabase tripDb) {
        onTelemetryTick(ctx, t, tripDb, HeadunitMasterService.sInstance);
    }

    public static void onTelemetryTick(final Context ctx, final CarTelemetry t, final TripDatabase tripDb, final HeadunitMasterService svc) {
        rememberCtx(ctx);
        if (t == null || tripDb == null || !isSignedIn(ctx)) return;
        if ("Offline".equals(t.networkType)) {
            sWasOffline = true;
            return;
        }
        final long now = System.currentTimeMillis();
        if (now < sBackoffUntilMs) return;

        final boolean pollCmds = (now - lastCmdPollMs) >= 12_000L;
        long telInterval = t.effectiveSpeedKmh() >= 2.0f ? 15_000L : 60_000L;
        final boolean pushLive = (now - lastTelemetryPushMs) >= telInterval;

        if ((pollCmds || pushLive) && sLiveRunning.compareAndSet(false, true)) {
            if (pollCmds) lastCmdPollMs = now;
            if (pushLive) lastTelemetryPushMs = now;
            LIVE_EXEC.execute(new Runnable() {
                @Override public void run() {
                    try {
                        String uid = getUid(ctx);
                        String tok = ensureIdToken(ctx);
                        if (TextUtils.isEmpty(uid) || TextUtils.isEmpty(tok)) {
                            recordBackoffFailure();
                            return;
                        }
                        if (pushLive) {
                            TripDatabase.ActiveTripSummary s = tripDb.getSummary(t);
                            JSONObject live = buildCompactLiveJson(t, s);
                            if (!patchRawDocWithRetry(ctx, tok, "users/" + uid + "/telemetry/live", live, tripDb)) {
                                recordBackoffFailure();
                            } else {
                                sFailStreak = 0;
                                sBackoffUntilMs = 0L;
                            }
                        }
                        if (pollCmds && svc != null) {
                            pollAndExecuteCommands(ctx, uid, ensureIdToken(ctx), svc, tripDb, t);
                        }
                    } catch (Throwable ignored) {
                    } finally {
                        sLiveRunning.set(false);
                    }
                }
            });
        }

        final boolean pushHistory = sWasOffline || sSyncRequested || sCatchupPending || !sInitialPullDone || (now - lastHistoryPushMs) >= 90_000L;
        final boolean pullCloud = sWasOffline || sPullRequested || !sInitialPullDone || (now - lastPullMs) >= 300_000L;
        if ((pushHistory || pullCloud) && sSyncRunning.compareAndSet(false, true)) {
            CLOUD_EXEC.execute(new Runnable() {
                @Override public void run() {
                    try {
                        String uid = getUid(ctx);
                        String tok = ensureIdToken(ctx);
                        if (TextUtils.isEmpty(uid) || TextUtils.isEmpty(tok)) {
                            recordBackoffFailure();
                            return;
                        }
                        boolean pushedOk = true;
                        boolean bootPullFirst = pullCloud && !sInitialPullDone && !sWasOffline && !sSyncRequested;
                        if (bootPullFirst) {
                            JSONObject rr = restoreAllFromCloudBlocking(ctx, tripDb, t);
                            if (rr != null && rr.optBoolean("ok", false)) {
                                sInitialPullDone = true;
                                sPullRequested = false;
                                lastPullMs = System.currentTimeMillis();
                            }
                        }
                        if (pushHistory) {
                            JSONObject sr = syncAllToCloudBlocking(ctx, tripDb, t, false);
                            pushedOk = sr != null && sr.optBoolean("ok", false);
                            if (pushedOk) {
                                lastHistoryPushMs = System.currentTimeMillis();
                            } else {
                                recordBackoffFailure();
                            }
                        }
                        if (pushedOk && pullCloud && !bootPullFirst) {
                            JSONObject rr = restoreAllFromCloudBlocking(ctx, tripDb, t);
                            if (rr != null && rr.optBoolean("ok", false)) {
                                sInitialPullDone = true;
                                sPullRequested = false;
                                lastPullMs = System.currentTimeMillis();
                            }
                        }
                        if (pushedOk) {
                            sWasOffline = false;
                            sSyncRequested = false;
                            sFailStreak = 0;
                            sBackoffUntilMs = 0L;
                        }
                    } catch (Throwable ignored) {
                    } finally {
                        sSyncRunning.set(false);
                    }
                }
            });
        }
    }

    private static void recordBackoffFailure() {
        int streak = Math.min(6, ++sFailStreak);
        long delayMs = Math.min(120_000L, 5000L * (1L << Math.max(0, streak - 1)));
        sBackoffUntilMs = System.currentTimeMillis() + delayMs;
    }

    private static void pollAndExecuteCommands(Context ctx, String uid, String tok,
                                               HeadunitMasterService svc, TripDatabase tripDb, CarTelemetry t) {
        try {
            if (TextUtils.isEmpty(tok)) return;
            JSONArray docs = listRawDocsOrdered(tok, "users/" + uid, "commands", "createdMs", true, 25);
            if (docs == null) return;
            long pruneCutoff = System.currentTimeMillis() - (7L * 24L * 3600_000L);
            for (int i = 0; i < docs.length(); i++) {
                JSONObject c = docs.optJSONObject(i);
                if (c == null) continue;
                String docId = c.optString("_docId", "");
                if (TextUtils.isEmpty(docId)) continue;
                String st = c.optString("status", "");
                if ("DONE".equalsIgnoreCase(st) && c.optLong("executedMs", c.optLong("createdMs", Long.MAX_VALUE)) < pruneCutoff) {
                    deleteRawDoc(tok, "users/" + uid + "/commands/" + docId);
                    continue;
                }
                if (!"PENDING".equalsIgnoreCase(st)) continue;
                String act = c.optString("action", "").toUpperCase(java.util.Locale.US);
                String result = executeCloudCommand(svc, tripDb, t, act, c);
                c.put("status", "DONE");
                long now = System.currentTimeMillis();
                c.put("executedMs", now);
                c.put("updatedMs", now);
                c.put("result", result);
                patchRawDoc(tok, "users/" + uid + "/commands/" + docId, c);
                tripDb.logEvent("INFO", "CLOUD_CMD", act + " -> " + result);
            }
        } catch (Throwable ignored) {}
    }

    private static String executeCloudCommand(HeadunitMasterService svc, TripDatabase tripDb, CarTelemetry t, String act, JSONObject c) {
        try {
            if ("SNAP_360".equals(act)) {
                if (svc.getRemoteRelay() != null) svc.getRemoteRelay().captureAndPushParkSnap();
                return "360 park snapshot captured & uploaded";
            }
            if ("SCAN_DTC".equals(act)) {
                if (svc.getObdMonitor() != null) svc.getObdMonitor().requestDtcScan();
                return "OBD2 DTC scan queued";
            }
            if ("SENTRY_ON".equals(act)) {
                if (svc.getRemoteRelay() != null) svc.getRemoteRelay().setSentryLoop(true, 15);
                return "Sentry armed 15m";
            }
            if ("SENTRY_OFF".equals(act)) {
                if (svc.getRemoteRelay() != null) svc.getRemoteRelay().setSentryLoop(false, 0);
                return "Sentry disarmed";
            }
            if ("VALET_ON".equals(act)) {
                tripDb.setValetMode(true, t);
                return "Valet mode armed (50 km/h / 3000 RPM / 500m)";
            }
            if ("VALET_OFF".equals(act)) {
                tripDb.setValetMode(false, t);
                return "Valet mode disarmed";
            }
            if ("NAV_PUSH".equals(act)) {
                boolean ok = svc.launchCarNavigation(c.optDouble("lat", 0.0), c.optDouble("lon", 0.0), c.optString("label", "Destination"));
                return ok ? "Navigation launched" : "Navigation failed";
            }
            if ("TOGGLE_DOCK".equals(act)) {
                boolean on = svc.toggleSmartDock();
                return "Silv3rDrive Bar " + (on ? "ON" : "OFF");
            }
            if ("UNLOCK_PIN".equals(act)) {
                svc.unlockIgnitionPin();
                return "Ignition PIN unlocked";
            }
            if ("SET_NAV_MIX".equals(act)) {
                String raw = c.optString("params", "8").trim();
                int lvl = "off".equalsIgnoreCase(raw) ? -1 : Integer.parseInt(raw);
                GitHubUpdater.applyNavMixLevel(svc, lvl);
                return "Nav mix set to " + (lvl < 0 ? "OFF" : lvl);
            }
            if ("BACKUP_ALL".equals(act)) {
                JSONObject r = syncAllToCloudBlocking(svc, tripDb, t, true);
                return "Cloud sync +" + r.optInt("uploaded", 0) + " docs";
            }
            if ("RESTORE_ALL".equals(act)) {
                JSONObject r = restoreAllFromCloudBlocking(svc, tripDb, t);
                return "Cloud restore +" + r.optInt("restored", 0) + " docs";
            }
            return "Unknown action: " + act;
        } catch (Throwable e) {
            return "Error: " + e.getMessage();
        }
    }

    public static JSONObject uploadToStorage(Context ctx, String folder, String fileName, String contentType, byte[] data, String slot) {
        JSONObject out = new JSONObject();
        HttpURLConnection conn = null;
        try {
            String uid = getUid(ctx);
            String tok = ensureIdToken(ctx);
            if (TextUtils.isEmpty(uid) || TextUtils.isEmpty(tok) || data == null) return out;
            String objPath = "users/" + uid + "/" + folder + "/" + fileName;
            String encObj = URLEncoder.encode(objPath, "UTF-8");
            String url = "https://firebasestorage.googleapis.com/v0/b/" + STORAGE_BUCKET + "/o?uploadType=media&name=" + encObj;
            int code = 0;
            String resp = "";
            for (int attempt = 0; attempt < 2; attempt++) {
                conn = (HttpURLConnection) new URL(url).openConnection();
                conn.setRequestMethod("POST");
                conn.setDoOutput(true);
                conn.setConnectTimeout(8000);
                conn.setReadTimeout(20000);
                conn.setRequestProperty("Authorization", "Firebase " + tok);
                conn.setRequestProperty("Content-Type", contentType == null ? "image/jpeg" : contentType);
                try (OutputStream os = conn.getOutputStream()) { os.write(data); }
                code = conn.getResponseCode();
                resp = readStream(code >= 400 ? conn.getErrorStream() : conn.getInputStream());
                conn.disconnect();
                conn = null;
                if (code == 401 && attempt == 0) {
                    invalidateIdToken(ctx);
                    String fresh = ensureIdToken(ctx);
                    if (!TextUtils.isEmpty(fresh)) { tok = fresh; continue; }
                }
                break;
            }
            if (code >= 200 && code < 300) {
                JSONObject meta = new JSONObject(resp);
                String dlTok = meta.optString("downloadTokens", "");
                String firstTok = dlTok.contains(",") ? dlTok.substring(0, dlTok.indexOf(',')) : dlTok;
                String dlUrl = "https://firebasestorage.googleapis.com/v0/b/" + STORAGE_BUCKET
                        + "/o/" + encObj + "?alt=media&token=" + firstTok;
                String safeSlot = TextUtils.isEmpty(slot) ? fileName : slot.trim();
                if (safeSlot.isEmpty()) safeSlot = "media";
                if (safeSlot.length() > 64) safeSlot = safeSlot.substring(0, 64);
                JSONObject idx = new JSONObject();
                idx.put("name", fileName);
                idx.put("slot", safeSlot);
                idx.put("folder", folder);
                idx.put("storagePath", objPath);
                idx.put("size", data.length);
                idx.put("downloadUrl", dlUrl);
                idx.put("updatedMs", System.currentTimeMillis());
                String docId = fileName.replaceAll("[^a-zA-Z0-9_-]", "_");
                patchRawDoc(tok, "users/" + uid + "/media_index/" + docId, idx);
                out.put("ok", true);
                out.put("downloadUrl", dlUrl);
                out.put("storagePath", objPath);
            }
        } catch (Throwable ignored) {
        } finally {
            if (conn != null) conn.disconnect();
        }
        return out;
    }

    public static synchronized JSONObject syncAllToCloudBlocking(Context ctx, TripDatabase tripDb, CarTelemetry t, boolean fullScan) {
        rememberCtx(ctx);
        JSONObject res = new JSONObject();
        int uploaded = 0;
        try {
            String uid = getUid(ctx);
            String tok = ensureIdToken(ctx);
            if (TextUtils.isEmpty(uid) || TextUtils.isEmpty(tok) || tripDb == null) {
                res.put("ok", false);
                res.put("error", "Not signed in to Firebase");
                return res;
            }
            SharedPreferences sp = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
            if (fullScan) {
                sp.edit().putLong("max_trip_id", 0).putLong("max_refuel_id", 0).putLong("max_exp_id", 0)
                        .putLong("max_dtc_id", 0).putLong("max_dpf_id", 0).putLong("max_perf_id", 0)
                        .putLong("max_log_id", 0).apply();
            }

            java.util.List<String> pendingDels = tripDb.popPendingCloudDeletes();
            boolean pendingDeletesCleared = true;
            if (!pendingDels.isEmpty()) {
                java.util.ArrayList<String> failedDels = new java.util.ArrayList<>();
                for (String relDel : pendingDels) {
                    if (!deleteRawDoc(tok, "users/" + uid + "/" + relDel)) {
                        failedDels.add(relDel);
                    } else {
                        uploaded++;
                    }
                }
                if (!failedDels.isEmpty()) {
                    tripDb.requeuePendingCloudDeletes(failedDels);
                    pendingDeletesCleared = false;
                }
            }

            if (tripDb.getGarageSummary(t).expenseCount == 0) {
                JSONArray cloudExps = listAllRawDocs(tok, "users/" + uid + "/expenses", 400);
                if (cloudExps != null && cloudExps.length() > 0) {
                    tripDb.restoreFromCloudData(null, null, null, null, null, null, cloudExps,
                            null, null, null, null, null, null, t);
                    JSONArray importedExps = tripDb.listExpensesAfterIdJson(0L, 400);
                    long maxImp = sp.getLong("max_exp_id", 0L);
                    for (int i = 0; i < importedExps.length(); i++) {
                        JSONObject ie = importedExps.optJSONObject(i);
                        if (ie != null && ie.optLong("id") > maxImp) maxImp = ie.optLong("id");
                    }
                    sp.edit().putLong("max_exp_id", maxImp).apply();
                }
            }

            // Only push Headunit settings/profile/singletons if initial cloud pull already succeeded AND content actually changed
            if (sInitialPullDone || fullScan) {
                JSONObject cfgJ = tripDb.getCarSettingsJson(t);
                String cfgH = cfgJ.toString();
                if (!cfgH.equals(lastSettingsHash) && patchRawDoc(tok, "users/" + uid + "/settings/car_config", cfgJ)) {
                    lastSettingsHash = cfgH; uploaded++;
                }
                JSONObject vpJ = tripDb.getVehicleProfileJson();
                String vpH = vpJ.toString();
                if (!vpH.equals(lastProfileHash) && patchRawDoc(tok, "users/" + uid + "/profile/vehicle", vpJ)) {
                    lastProfileHash = vpH; uploaded++;
                }
                JSONObject tiJ = tripDb.getTiresJson();
                String tiH = tiJ.toString();
                if (!tiH.equals(lastTiresHash) && patchRawDoc(tok, "users/" + uid + "/profile/tires", tiJ)) {
                    lastTiresHash = tiH; uploaded++;
                }
                JSONObject dcJ = tripDb.getDocsJson();
                String dcH = dcJ.toString();
                if (!dcH.equals(lastDocsHash) && patchRawDoc(tok, "users/" + uid + "/profile/docs", dcJ)) {
                    lastDocsHash = dcH; uploaded++;
                }
            }
            JSONObject totJ = tripDb.getCloudTotalsJson(t);
            String totHashKey = new JSONObject(totJ.toString()).put("updatedMs", 0L).toString();
            if (fullScan || !totHashKey.equals(lastTotalsHash)) {
                if (patchRawDocWithRetry(ctx, tok, "users/" + uid + "/summary/totals", totJ, tripDb)) {
                    lastTotalsHash = totHashKey; uploaded++;
                }
            }

            long mTrip = sp.getLong("max_trip_id", 0L);
            long tripCursor = fullScan ? 0L : sp.getLong("last_push_trip_ms", 0L);
            long tripIdCursor = fullScan ? 0L : sp.getLong("last_push_trip_id", 0L);
            int tripBatchLim = fullScan ? 5000 : 80;
            JSONArray trips = tripDb.listTripsUpdatedSinceJson(tripCursor, tripIdCursor, tripBatchLim);
            long maxTripUms = tripCursor;
            long maxTripUId = tripIdCursor;
            boolean tripBlocked = false;
            for (int i = 0; i < trips.length(); i++) {
                JSONObject o = trips.optJSONObject(i);
                if (o == null) continue;
                long id = o.optLong("id");
                if ("Import".equalsIgnoreCase(o.optString("odoSource", "")) || id >= 20000000L) continue;
                String tDoc = !TextUtils.isEmpty(o.optString("_docId", "")) ? o.optString("_docId") : ("t_" + id);
                if (patchRawDocWithRetry(ctx, tok, "users/" + uid + "/trips/" + tDoc, o, tripDb)) {
                    tripDb.setCloudDocId("trips", id, tDoc);
                    uploaded++;
                    if (id > mTrip) mTrip = id;
                    if (!tripBlocked) {
                        long u = o.optLong("updatedMs", 0L);
                        if (u > maxTripUms || (u == maxTripUms && id > maxTripUId)) {
                            maxTripUms = u;
                            maxTripUId = id;
                        }
                    }
                    JSONObject route = tripDb.getCompactTripRouteJson(id, 220);
                    if (route.optInt("count", 0) > 0) {
                        if (patchRawDocWithRetry(ctx, tok, "users/" + uid + "/trip_routes/r_" + id, route, tripDb)) uploaded++;
                    }
                } else {
                    tripBlocked = true;
                }
            }
            sCatchupPending = (!tripBlocked && trips.length() >= tripBatchLim);

            long mRef = sp.getLong("max_refuel_id", 0L);
            long refCursor = fullScan ? 0L : sp.getLong("last_push_ref_ms", 0L);
            JSONArray refs = tripDb.listRefuelsUpdatedSinceJson(refCursor, fullScan ? 400 : 60);
            long maxRefUms = refCursor;
            boolean refBlocked = false;
            for (int i = 0; i < refs.length(); i++) {
                JSONObject r = refs.optJSONObject(i);
                if (r == null) continue;
                long id = r.optLong("id");
                String docId = !TextUtils.isEmpty(r.optString("_docId", "")) ? r.optString("_docId") : ("r_" + id);
                if (patchRawDocWithRetry(ctx, tok, "users/" + uid + "/refuels/" + docId, r, tripDb)) {
                    tripDb.setCloudDocId("refuels", id, docId);
                    uploaded++;
                    if (id > mRef) mRef = id;
                    if (!refBlocked) {
                        long u = r.optLong("updatedMs", 0L);
                        if (u > maxRefUms) maxRefUms = u;
                    }
                } else {
                    refBlocked = true;
                }
            }

            long mExp = sp.getLong("max_exp_id", 0L);
            long expCursor = fullScan ? 0L : sp.getLong("last_push_exp_ms", 0L);
            JSONArray exps = tripDb.listExpensesUpdatedSinceJson(expCursor, fullScan ? 400 : 60);
            long maxExpUms = expCursor;
            boolean expBlocked = false;
            for (int i = 0; i < exps.length(); i++) {
                JSONObject e = exps.optJSONObject(i);
                if (e == null) continue;
                long id = e.optLong("id");
                String docId = !TextUtils.isEmpty(e.optString("_docId", "")) ? e.optString("_docId") : ("e_" + id);
                if (patchRawDocWithRetry(ctx, tok, "users/" + uid + "/expenses/" + docId, e, tripDb)) {
                    tripDb.setCloudDocId("expenses", id, docId);
                    uploaded++;
                    if (id > mExp) mExp = id;
                    if (!expBlocked) {
                        long u = e.optLong("updatedMs", 0L);
                        if (u > maxExpUms) maxExpUms = u;
                    }
                } else {
                    expBlocked = true;
                }
            }

            if (sInitialPullDone || fullScan) {
                JSONObject svc = tripDb.listServiceChecklistJson(t);
                JSONArray svcArr = svc.optJSONArray("items");
                if (svcArr != null) {
                    String svcH = svcArr.toString();
                    if (fullScan || !svcH.equals(lastSvcHash)) {
                        boolean allSvcOk = true;
                        for (int i = 0; i < svcArr.length(); i++) {
                            JSONObject s = svcArr.optJSONObject(i);
                            if (s == null || TextUtils.isEmpty(s.optString("title"))) continue;
                            String sDoc = !TextUtils.isEmpty(s.optString("_docId", "")) ? s.optString("_docId") : ("s_" + s.optLong("id"));
                            if (patchRawDoc(tok, "users/" + uid + "/service_items/" + sDoc, s)) {
                                tripDb.setCloudDocId("service_items", s.optLong("id"), sDoc);
                                uploaded++;
                            } else {
                                allSvcOk = false;
                            }
                        }
                        if (allSvcOk) lastSvcHash = svcH;
                    }
                }
            }

            long mDtc = sp.getLong("max_dtc_id", 0L);
            JSONArray dtcs = tripDb.listDtcAfterIdJson(mDtc, fullScan ? 300 : 60);
            for (int i = 0; i < dtcs.length(); i++) {
                JSONObject d = dtcs.optJSONObject(i);
                if (d == null) continue;
                long id = d.optLong("id");
                if (patchRawDoc(tok, "users/" + uid + "/dtc_history/d_" + id, d)) {
                    uploaded++;
                    if (id > mDtc) mDtc = id;
                } else break;
            }

            long dpfCursor = fullScan ? 0L : sp.getLong("last_push_dpf_ms", 0L);
            JSONArray dpfs = tripDb.listDpfUpdatedSinceJson(dpfCursor, fullScan ? 200 : 40);
            long maxDpfUms = dpfCursor;
            long mDpf = sp.getLong("max_dpf_id", 0L);
            boolean dpfBlocked = false;
            for (int i = 0; i < dpfs.length(); i++) {
                JSONObject p = dpfs.optJSONObject(i);
                if (p == null) continue;
                long id = p.optLong("id");
                if (patchRawDoc(tok, "users/" + uid + "/dpf_regens/p_" + id, p)) {
                    uploaded++;
                    if (id > mDpf) mDpf = id;
                    if (!dpfBlocked) {
                        long u = p.optLong("updatedMs", 0L);
                        if (u > maxDpfUms) maxDpfUms = u;
                    }
                } else {
                    dpfBlocked = true;
                }
            }

            long mPerf = sp.getLong("max_perf_id", 0L);
            JSONArray perfs = tripDb.listPerfAfterIdJson(mPerf, fullScan ? 200 : 40);
            for (int i = 0; i < perfs.length(); i++) {
                JSONObject pr = perfs.optJSONObject(i);
                if (pr == null) continue;
                long id = pr.optLong("id");
                if (patchRawDoc(tok, "users/" + uid + "/perf_runs/pr_" + id, pr)) {
                    uploaded++;
                    if (id > mPerf) mPerf = id;
                } else break;
            }

            JSONArray zones = tripDb.listGeofencesJson();
            String zHash = zones.toString();
            if (fullScan || !zHash.equals(lastZonesHash)) {
                boolean allZOk = true;
                for (int i = 0; i < zones.length(); i++) {
                    JSONObject z = zones.optJSONObject(i);
                    if (z == null || TextUtils.isEmpty(z.optString("name"))) continue;
                    String zDoc = !TextUtils.isEmpty(z.optString("_docId", "")) ? z.optString("_docId") : ("g_" + z.optLong("id"));
                    if (patchRawDoc(tok, "users/" + uid + "/geofences/" + zDoc, z)) {
                        tripDb.setCloudDocId("geofences", z.optLong("id"), zDoc);
                        uploaded++;
                    } else {
                        allZOk = false;
                    }
                }
                if (allZOk) lastZonesHash = zHash;
            }

            if (sInitialPullDone || fullScan) {
                JSONArray hz = tripDb.getHazardCamerasJson();
                String hHash = hz.toString();
                if (fullScan || !hHash.equals(lastHazardsHash)) {
                    boolean okHz = true;
                    for (int i = 0; i < hz.length(); i++) {
                        JSONObject cam = hz.optJSONObject(i);
                        if (cam == null || TextUtils.isEmpty(cam.optString("name"))) continue;
                        String hid = cam.optString("_docId", "");
                        if (TextUtils.isEmpty(hid)) {
                            hid = "h_" + Math.abs((cam.optString("name") + "_" + Math.round(cam.optDouble("lat", 0.0) * 10000)).hashCode());
                        }
                        if (patchRawDoc(tok, "users/" + uid + "/hazards/" + hid, cam)) uploaded++;
                        else okHz = false;
                    }
                    if (okHz) lastHazardsHash = hHash;
                }
                JSONArray drv = tripDb.listDriversJson();
                String dHash = drv.toString();
                if (fullScan || !dHash.equals(lastDriversHash)) {
                    boolean okDrv = true;
                    for (int i = 0; i < drv.length(); i++) {
                        JSONObject dr = drv.optJSONObject(i);
                        if (dr == null || TextUtils.isEmpty(dr.optString("mac"))) continue;
                        String did = "d_" + dr.optString("mac").replaceAll("[^A-Za-z0-9]", "");
                        if (patchRawDoc(tok, "users/" + uid + "/drivers/" + did, dr)) uploaded++;
                        else okDrv = false;
                    }
                    if (okDrv) lastDriversHash = dHash;
                }
            }

            long mLog = sp.getLong("max_log_id", 0L);
            JSONArray logs = tripDb.listEventLogsAfterIdJson(mLog, fullScan ? 300 : 80);
            for (int i = 0; i < logs.length(); i++) {
                JSONObject l = logs.optJSONObject(i);
                if (l == null) continue;
                long id = l.optLong("id");
                if (patchRawDoc(tok, "users/" + uid + "/event_logs/l_" + id, l)) {
                    uploaded++;
                    if (id > mLog) mLog = id;
                } else break;
            }

            flushPendingCrash(ctx);
            long now = System.currentTimeMillis();
            sp.edit().putLong("max_trip_id", mTrip).putLong("max_refuel_id", mRef)
                    .putLong("max_exp_id", mExp).putLong("max_dtc_id", mDtc)
                    .putLong("max_dpf_id", mDpf).putLong("max_perf_id", mPerf)
                    .putLong("max_log_id", mLog)
                    .putLong("last_push_trip_ms", maxTripUms)
                    .putLong("last_push_trip_id", maxTripUId)
                    .putLong("last_push_ref_ms", maxRefUms)
                    .putLong("last_push_exp_ms", maxExpUms)
                    .putLong("last_push_dpf_ms", maxDpfUms)
                    .putLong("last_cloud_sync_wall", now).apply();
            sLastCloudStatus = "Synced +" + uploaded + " docs";
            res.put("ok", pendingDeletesCleared);
            res.put("uploaded", uploaded);
        } catch (Throwable e) {
            try { res.put("ok", false); res.put("error", String.valueOf(e.getMessage())); } catch (Throwable ignored) {}
        }
        return res;
    }

    public static synchronized JSONObject restoreAllFromCloudBlocking(Context ctx, TripDatabase tripDb, CarTelemetry t) {
        JSONObject res = new JSONObject();
        try {
            String uid = getUid(ctx);
            String tok = ensureIdToken(ctx);
            if (TextUtils.isEmpty(uid) || TextUtils.isEmpty(tok) || tripDb == null) {
                res.put("ok", false);
                res.put("error", "Not signed in to Firebase");
                return res;
            }
            JSONObject settings = getRawDoc(tok, "users/" + uid + "/settings/car_config");
            JSONObject profile = getRawDoc(tok, "users/" + uid + "/profile/vehicle");
            JSONObject tires = getRawDoc(tok, "users/" + uid + "/profile/tires");
            JSONObject docs = getRawDoc(tok, "users/" + uid + "/profile/docs");
            if (tires != null && tires.length() > 0) tripDb.saveTiresJson(tires, t, true);
            if (docs != null && docs.length() > 0) tripDb.saveDocsJson(docs, true);
            JSONObject totals = getRawDoc(tok, "users/" + uid + "/summary/totals");

            SharedPreferences sp = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
            long pullCursor = sp.getLong("last_cloud_pull_ms", 0L);
            boolean fullPull = (pullCursor <= 0L) || sPullRequested || sWasOffline;

            JSONArray trips = fullPull
                    ? listAllRawDocsStrict(tok, "users/" + uid + "/trips", 5000)
                    : listRawDocsUpdatedSince(tok, "users/" + uid, "trips", pullCursor, 500);
            JSONArray routes = fullPull ? listRawDocsOrdered(tok, "users/" + uid, "trip_routes", "updatedMs", true, 60) : null;
            JSONArray refuels = listAllRawDocsStrict(tok, "users/" + uid + "/refuels", 1000);
            JSONArray expenses = listAllRawDocsStrict(tok, "users/" + uid + "/expenses", 1000);
            JSONArray services = listAllRawDocsStrict(tok, "users/" + uid + "/service_items", 200);
            JSONArray dtcs = fullPull
                    ? listRawDocsOrdered(tok, "users/" + uid, "dtc_history", "ts", true, 400)
                    : listRawDocsOrdered(tok, "users/" + uid, "dtc_history", "ts", true, 40);
            JSONArray dpfs = listRawDocsOrdered(tok, "users/" + uid, "dpf_regens", "startMs", true, 100);
            JSONArray perfs = listRawDocsOrdered(tok, "users/" + uid, "perf_runs", "ts", true, 100);
            JSONArray zones = listAllRawDocsStrict(tok, "users/" + uid + "/geofences", 200);
            JSONArray logs = fullPull
                    ? listRawDocsOrdered(tok, "users/" + uid, "event_logs", "ts", true, 250)
                    : listRawDocsOrdered(tok, "users/" + uid, "event_logs", "ts", true, 60);
            JSONArray hazards = listAllRawDocsStrict(tok, "users/" + uid + "/hazards", 200);
            JSONArray drivers = listAllRawDocsStrict(tok, "users/" + uid + "/drivers", 50);

            int cnt = tripDb.restoreFromCloudData(settings, profile, totals, trips, routes,
                    refuels, expenses, services, dtcs, dpfs, perfs, zones, logs, hazards, drivers, t);
            // Reconcile deletions ONLY when full, non-truncated collections succeeded and no local deletes are pending
            if (refuels != null && expenses != null && zones != null && tripDb.hasNoPendingCloudDeletes()) {
                tripDb.reconcileCloudDeletions(refuels, expenses, zones);
            }
            if (trips != null) {
                sp.edit().putLong("last_cloud_pull_ms", System.currentTimeMillis()).apply();
            }
            sLastCloudStatus = "Restored " + cnt + " records from Cloud";
            res.put("ok", true);
            res.put("restored", cnt);
        } catch (Throwable e) {
            try { res.put("ok", false); res.put("error", String.valueOf(e.getMessage())); } catch (Throwable ignored) {}
        }
        return res;
    }

    private static JSONObject httpJsonWith401Retry(String method, String url, String tok, String body, int timeoutMs) {
        JSONObject res = httpJson(method, url, "Bearer " + tok, body, timeoutMs);
        if (res != null && res.has("error") && sAppCtx != null) {
            JSONObject err = res.optJSONObject("error");
            if (err != null && err.optInt("code", 0) == 401) {
                invalidateIdToken(sAppCtx);
                String fresh = ensureIdToken(sAppCtx);
                if (!TextUtils.isEmpty(fresh)) {
                    res = httpJson(method, url, "Bearer " + fresh, body, timeoutMs);
                }
            }
        }
        return res;
    }

    private static JSONObject getRawDoc(String tok, String docPath) {
        try {
            String url = "https://firestore.googleapis.com/v1/projects/" + PROJECT_ID
                    + "/databases/" + URLEncoder.encode(DATABASE_ID, "UTF-8") + "/documents/" + docPath;
            JSONObject res = httpJsonWith401Retry("GET", url, tok, null, 8000);
            if (res == null || res.has("error") || !res.has("fields")) return null;
            return fromFirestoreFields(res.optJSONObject("fields"));
        } catch (Throwable ignored) { return null; }
    }

    private static JSONArray listAllRawDocs(String tok, String colPath, int limit) {
        JSONArray res = listAllRawDocsStrict(tok, colPath, limit);
        return res != null ? res : new JSONArray();
    }

    private static JSONArray listAllRawDocsStrict(String tok, String colPath, int limit) {
        JSONArray out = new JSONArray();
        try {
            String pageTok = "";
            while (true) {
                int remaining = limit - out.length();
                if (remaining <= 0) {
                    // Truncated at limit: caller must NOT treat as full snapshot for deletion reconciliation
                    return out;
                }
                int pageSz = Math.max(1, Math.min(300, remaining));
                String url = "https://firestore.googleapis.com/v1/projects/" + PROJECT_ID
                        + "/databases/" + URLEncoder.encode(DATABASE_ID, "UTF-8") + "/documents/" + colPath
                        + "?pageSize=" + pageSz + (TextUtils.isEmpty(pageTok) ? "" : ("&pageToken=" + URLEncoder.encode(pageTok, "UTF-8")));
                JSONObject res = httpJsonWith401Retry("GET", url, tok, null, 10000);
                if (res == null || res.has("error")) return null;
                JSONArray docs = res.optJSONArray("documents");
                if (docs != null) {
                    for (int i = 0; i < docs.length(); i++) {
                        JSONObject d = docs.optJSONObject(i);
                        if (d != null && d.has("fields")) {
                            JSONObject item = fromFirestoreFields(d.optJSONObject("fields"));
                            String fullName = d.optString("name", "");
                            if (fullName.contains("/")) {
                                try { item.put("_docId", fullName.substring(fullName.lastIndexOf('/') + 1)); } catch (Throwable ignored) {}
                            }
                            out.put(item);
                        }
                    }
                }
                pageTok = res.optString("nextPageToken", "");
                if (TextUtils.isEmpty(pageTok)) break;
                if (out.length() >= limit) return null; // truncated pagination: abort strict delete reconciliation
            }
            return out;
        } catch (Throwable ignored) { return null; }
    }

    private static JSONArray listRawDocsOrdered(String tok, String parentPath, String colId, String orderField, boolean desc, int limit) {
        return runCollectionQuery(tok, parentPath, colId, null, 0L, orderField, desc, limit);
    }

    private static JSONArray listRawDocsUpdatedSince(String tok, String parentPath, String colId, long sinceMs, int limit) {
        return runCollectionQuery(tok, parentPath, colId, "updatedMs", sinceMs, "updatedMs", false, limit);
    }

    private static JSONArray runCollectionQuery(String tok, String parentPath, String colId,
                                                String gtField, long gtVal, String orderField, boolean desc, int limit) {
        HttpURLConnection conn = null;
        try {
            String url = "https://firestore.googleapis.com/v1/projects/" + PROJECT_ID
                    + "/databases/" + URLEncoder.encode(DATABASE_ID, "UTF-8")
                    + "/documents/" + parentPath + ":runQuery";
            JSONObject sq = new JSONObject()
                    .put("from", new JSONArray().put(new JSONObject().put("collectionId", colId)))
                    .put("limit", Math.max(1, limit));
            if (!TextUtils.isEmpty(gtField)) {
                JSONObject ff = new JSONObject()
                        .put("field", new JSONObject().put("fieldPath", gtField))
                        .put("op", "GREATER_THAN")
                        .put("value", new JSONObject().put("integerValue", String.valueOf(gtVal)));
                sq.put("where", new JSONObject().put("fieldFilter", ff));
            }
            if (!TextUtils.isEmpty(orderField)) {
                sq.put("orderBy", new JSONArray().put(new JSONObject()
                        .put("field", new JSONObject().put("fieldPath", orderField))
                        .put("direction", desc ? "DESCENDING" : "ASCENDING")));
            }
            String body = new JSONObject().put("structuredQuery", sq).toString();
            String useTok = tok;
            int code = 0;
            String resp = "";
            for (int attempt = 0; attempt < 2; attempt++) {
                conn = (HttpURLConnection) new URL(url).openConnection();
                conn.setRequestMethod("POST");
                conn.setDoOutput(true);
                conn.setConnectTimeout(10000);
                conn.setReadTimeout(12000);
                conn.setRequestProperty("Content-Type", "application/json; charset=utf-8");
                conn.setRequestProperty("Authorization", "Bearer " + useTok);
                try (OutputStream os = conn.getOutputStream()) { os.write(body.getBytes(StandardCharsets.UTF_8)); }
                code = conn.getResponseCode();
                resp = readStream(code >= 400 ? conn.getErrorStream() : conn.getInputStream());
                conn.disconnect();
                conn = null;
                if (code == 401 && attempt == 0 && sAppCtx != null) {
                    invalidateIdToken(sAppCtx);
                    String fresh = ensureIdToken(sAppCtx);
                    if (!TextUtils.isEmpty(fresh)) { useTok = fresh; continue; }
                }
                break;
            }
            if (code < 200 || code >= 300 || TextUtils.isEmpty(resp)) return null;
            JSONArray rows = new JSONArray(resp);
            JSONArray out = new JSONArray();
            for (int i = 0; i < rows.length(); i++) {
                JSONObject r = rows.optJSONObject(i);
                JSONObject d = r != null ? r.optJSONObject("document") : null;
                if (d != null && d.has("fields")) {
                    JSONObject item = fromFirestoreFields(d.optJSONObject("fields"));
                    String fullName = d.optString("name", "");
                    if (fullName.contains("/")) {
                        try { item.put("_docId", fullName.substring(fullName.lastIndexOf('/') + 1)); } catch (Throwable ignored) {}
                    }
                    out.put(item);
                }
            }
            return out;
        } catch (Throwable ignored) {
            return null;
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    private static boolean patchRawDocWith401Retry(Context ctx, String uid, String tok, String docPath, JSONObject data) {
        return patchRawDocWithRetry(ctx, tok, docPath, data, null);
    }

    private static boolean patchRawDocWithRetry(Context ctx, String tok, String docPath, JSONObject data, TripDatabase tripDb) {
        Context appCtx = ctx != null ? ctx.getApplicationContext() : sAppCtx;
        try {
            String url = "https://firestore.googleapis.com/v1/projects/" + PROJECT_ID
                    + "/databases/" + URLEncoder.encode(DATABASE_ID, "UTF-8") + "/documents/" + docPath;
            JSONObject body = new JSONObject();
            body.put("fields", toFirestoreFields(data));
            JSONObject res = httpJson("PATCH", url, "Bearer " + tok, body.toString(), 7000);
            if (res != null && res.has("error") && appCtx != null) {
                JSONObject err = res.optJSONObject("error");
                if (err != null && err.optInt("code", 0) == 401) {
                    invalidateIdToken(appCtx);
                    String fresh = ensureIdToken(appCtx);
                    if (!TextUtils.isEmpty(fresh)) {
                        res = httpJson("PATCH", url, "Bearer " + fresh, body.toString(), 7000);
                    }
                }
            }
            if (res != null && !res.has("error") && res.has("name")) return true;
            if (res != null && res.has("error")) {
                JSONObject err = res.optJSONObject("error");
                int code = err != null ? err.optInt("code", 0) : 0;
                String msg = err != null ? err.optString("message", "") : "";
                String shortPath = docPath.contains("/documents/") ? docPath : docPath;
                if (shortPath.startsWith("users/")) {
                    int s1 = shortPath.indexOf('/', 6);
                    if (s1 > 0) shortPath = shortPath.substring(s1 + 1);
                }
                sLastCloudStatus = "Sync err " + code + " (" + shortPath + ")";
                long now = System.currentTimeMillis();
                String key = code + ":" + (shortPath.contains("/") ? shortPath.substring(0, shortPath.indexOf('/')) : shortPath);
                if (tripDb != null && !shortPath.startsWith("event_logs/")
                        && (!key.equals(sLastErrKey) || (now - sLastErrLogMs) >= 180_000L)) {
                    sLastErrKey = key;
                    sLastErrLogMs = now;
                    tripDb.logEvent("WARN", "CLOUD", "Firestore PATCH " + code + " on " + shortPath + ": " + trunc(msg, 180));
                }
            }
            return false;
        } catch (Throwable t) {
            return false;
        }
    }

    private static boolean deleteRawDoc(String idToken, String docPath) {
        HttpURLConnection conn = null;
        try {
            String url = "https://firestore.googleapis.com/v1/projects/" + PROJECT_ID
                    + "/databases/" + URLEncoder.encode(DATABASE_ID, "UTF-8") + "/documents/" + docPath;
            String useTok = idToken;
            for (int attempt = 0; attempt < 2; attempt++) {
                conn = (HttpURLConnection) new URL(url).openConnection();
                conn.setRequestMethod("DELETE");
                conn.setConnectTimeout(7000);
                conn.setReadTimeout(7000);
                conn.setRequestProperty("Authorization", "Bearer " + useTok);
                int code = conn.getResponseCode();
                conn.disconnect();
                conn = null;
                if (code == 401 && attempt == 0 && sAppCtx != null) {
                    invalidateIdToken(sAppCtx);
                    String fresh = ensureIdToken(sAppCtx);
                    if (!TextUtils.isEmpty(fresh)) { useTok = fresh; continue; }
                }
                return (code >= 200 && code < 300) || code == 404;
            }
            return false;
        } catch (Throwable t) {
            return false;
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    private static JSONObject fromFirestoreFields(JSONObject fields) {
        JSONObject out = new JSONObject();
        if (fields == null) return out;
        try {
            Iterator<String> it = fields.keys();
            while (it.hasNext()) {
                String k = it.next();
                JSONObject fv = fields.optJSONObject(k);
                if (fv == null) continue;
                if (fv.has("stringValue")) out.put(k, fv.optString("stringValue"));
                else if (fv.has("integerValue")) out.put(k, Long.parseLong(fv.optString("integerValue", "0")));
                else if (fv.has("doubleValue")) out.put(k, fv.optDouble("doubleValue", 0.0));
                else if (fv.has("booleanValue")) out.put(k, fv.optBoolean("booleanValue", false));
            }
        } catch (Throwable ignored) {}
        return out;
    }

    public static void installCrashHandler(final Context ctx, final String buildDate) {
        if (crashInstalled) return;
        crashInstalled = true;
        final Context appCtx = ctx.getApplicationContext();
        final Thread.UncaughtExceptionHandler prev = Thread.getDefaultUncaughtExceptionHandler();
        Thread.setDefaultUncaughtExceptionHandler(new Thread.UncaughtExceptionHandler() {
            @Override public void uncaughtException(Thread t, Throwable e) {
                try {
                    StringWriter sw = new StringWriter();
                    e.printStackTrace(new PrintWriter(sw));
                    String trace = sw.toString();
                    if (trace.length() > 3500) trace = trace.substring(0, 3500);
                    JSONObject c = new JSONObject();
                    c.put("ts", System.currentTimeMillis());
                    c.put("device", "headunit");
                    c.put("buildDate", buildDate);
                    c.put("thread", t != null ? t.getName() : "main");
                    String msg = String.valueOf(e.getMessage());
                    if (msg.length() > 3500) msg = msg.substring(0, 3500);
                    c.put("message", msg);
                    c.put("stackTrace", trace);
                    appCtx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                            .putString("pending_crash", c.toString()).commit();
                } catch (Throwable ignored) {}
                if (prev != null) prev.uncaughtException(t, e);
            }
        });
    }

    public static void flushPendingCrash(Context ctx) {
        try {
            SharedPreferences sp = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
            String raw = sp.getString("pending_crash", "");
            if (TextUtils.isEmpty(raw) || !isSignedIn(ctx)) return;
            String uid = getUid(ctx), tok = ensureIdToken(ctx);
            if (TextUtils.isEmpty(tok)) return;
            JSONObject c = new JSONObject(raw);
            if (patchRawDoc(tok, "users/" + uid + "/crash_logs/c_" + c.optLong("ts", System.currentTimeMillis()), c)) {
                sp.edit().remove("pending_crash").apply();
            }
        } catch (Throwable ignored) {}
    }

    private static JSONObject buildCompactLiveJson(CarTelemetry t, TripDatabase.ActiveTripSummary s) throws Exception {
        JSONObject j = new JSONObject();
        j.put("updatedMs", System.currentTimeMillis());
        j.put("speed", t.effectiveSpeedKmh());
        j.put("rpm", t.effectiveRpm());
        Object[] gear = t.computeGearTelemetry();
        j.put("shiftHint", gear != null && gear.length > 3 ? String.valueOf(gear[3]) : "P");
        j.put("coolantC", t.effectiveCoolantC());
        j.put("obdOilTempC", t.obdOilTempC);
        j.put("volt", t.effectiveVoltage());
        j.put("bestOdoKm", s != null && s.bestOdoKm > 0 ? s.bestOdoKm : t.canTotalMileageKm);
        j.put("doorMask", t.doorMask);
        j.put("canHandbrake", (int) t.canHandbrake);
        j.put("lat", t.lat);
        j.put("lon", t.lon);
        j.put("bearing", t.bearing);
        j.put("parkedLat", t.parkedLat);
        j.put("parkedLon", t.parkedLon);
        j.put("parkedValid", t.parkedValid);
        j.put("dpfRegenActive", t.dpfRegenActive);
        j.put("dpfTempC", t.effectiveDpfTempC());
        float boost = t.obdMapKpa > 100 ? (t.obdMapKpa - (t.obdBaroKpa > 60 ? t.obdBaroKpa : 101.3f)) / 100f : 0f;
        j.put("boostBar", boost);
        j.put("fuelRateLh", t.computeInstantLitersPerHour());
        if (t.dpfSootMassG >= 0f && t.dpfSootMassG <= 500f) j.put("dpfSootMassG", t.dpfSootMassG);
        if (t.dpfSootMeasuredG >= 0f && t.dpfSootMeasuredG <= 500f) j.put("dpfSootMeasuredG", t.dpfSootMeasuredG);
        if (t.dpfOilAshL >= 0f && t.dpfOilAshL <= 10f) j.put("dpfOilAshL", t.dpfOilAshL);
        if (t.tankCapacityL >= 1f && t.tankCapacityL <= 200f) j.put("tankCapacityL", t.tankCapacityL);
        double calTank = t.calibratedTankLiters();
        if (calTank >= 0.0 && calTank <= 200.0) j.put("tankLitersRemaining", calTank);
        if (t.obdFuelLevelPct >= 0f && t.obdFuelLevelPct <= 100f) j.put("obdFuelLevelPct", t.obdFuelLevelPct);
        if (t.glowPreHeatMinV > 0f && t.glowPreHeatMinV <= 30f) j.put("glowPreHeatMinV", t.glowPreHeatMinV);
        if (t.crankDurationMs > 0L && t.crankDurationMs <= 60000L) j.put("crankDurationMs", t.crankDurationMs);
        j.put("glowHealthSummary", trunc(t.glowHealthSummary, 200));
        j.put("vntStatus", trunc(t.vntStatus, 200));
        j.put("valetActive", t.valetActive);
        j.put("valetAlerts", Math.max(0, Math.min(100000, t.valetAlerts)));
        if (t.dsgOilTempC > -100f && t.dsgOilTempC <= 300f) j.put("dsgOilTempC", t.dsgOilTempC);
        if (t.dsgK1Bar >= 0f && t.dsgK1Bar <= 100f) j.put("dsgK1Bar", t.dsgK1Bar);
        if (t.dsgK2Bar >= 0f && t.dsgK2Bar <= 100f) j.put("dsgK2Bar", t.dsgK2Bar);
        j.put("dsgHealthSummary", trunc(t.dsgHealthSummary, 200));
        if (!TextUtils.isEmpty(t.injDevCsv)) j.put("injDevCsv", trunc(t.injDevCsv, 200));
        j.put("injBalanceStatus", trunc(t.injBalanceStatus, 200));
        if (t.bemSohPct >= 0 && t.bemSohPct <= 100) j.put("bemSohPct", t.bemSohPct);
        j.put("bemSohSummary", trunc(t.bemSohSummary, 200));
        if (!TextUtils.isEmpty(t.hazardAlert)) j.put("hazardAlert", trunc(t.hazardAlert, 200));
        j.put("tpmsDiffPct", Math.max(0f, Math.min(100f, t.tpmsDiffPct)));
        j.put("tpmsStatus", trunc(t.tpmsStatus, 200));
        j.put("brakeDragStatus", trunc(t.brakeDragStatus, 200));
        j.put("egrSwirlStatus", trunc(t.egrSwirlStatus, 200));
        j.put("curbCamEnabled", t.curbCamEnabled);
        j.put("activeDriverName", trunc(t.activeDriverName, 120));
        if (!TextUtils.isEmpty(t.currentCountry)) j.put("currentCountry", trunc(t.currentCountry, 16));
        if (!TextUtils.isEmpty(t.borderVignetteAlert)) j.put("borderVignetteAlert", trunc(t.borderVignetteAlert, 200));
        if (s != null) {
            j.put("tripKm", s.distanceKm);
            j.put("totalDistanceKm", s.totalKm);
            j.put("totalDriveSec", s.totalDriveSec);
            j.put("totalIdleSec", s.totalIdleSec);
            j.put("totalFuelLiters", s.totalFuelLiters);
            j.put("totalTrips", s.totalTrips);
        }
        return j;
    }

    private static boolean patchRawDoc(String idToken, String docPath, JSONObject data) {
        return patchRawDocWithRetry(sAppCtx, idToken, docPath, data, null);
    }

    private static JSONObject toFirestoreFields(JSONObject src) throws Exception {
        JSONObject fields = new JSONObject();
        Iterator<String> it = src.keys();
        while (it.hasNext()) {
            String k = it.next();
            if ("_docId".equals(k) || "_kind".equals(k) || "cloudDocId".equals(k)) continue;
            Object v = src.get(k);
            if (v == null || v == JSONObject.NULL) continue;
            JSONObject fv = new JSONObject();
            if (v instanceof Boolean) fv.put("booleanValue", (Boolean) v);
            else if (v instanceof Integer || v instanceof Long) fv.put("integerValue", String.valueOf(((Number) v).longValue()));
            else if (v instanceof Double || v instanceof Float) {
                double d = ((Number) v).doubleValue();
                if (!Double.isNaN(d) && !Double.isInfinite(d)) fv.put("doubleValue", d);
                else continue;
            } else if (v instanceof JSONObject || v instanceof JSONArray) {
                fv.put("stringValue", v.toString());
            } else {
                fv.put("stringValue", String.valueOf(v));
            }
            fields.put(k, fv);
        }
        return fields;
    }

    private static JSONObject httpJson(String method, String urlStr, String authHdr, String body, int timeoutMs) {
        HttpURLConnection conn = null;
        try {
            conn = (HttpURLConnection) new URL(urlStr).openConnection();
            conn.setRequestMethod(method);
            conn.setConnectTimeout(timeoutMs);
            conn.setReadTimeout(timeoutMs);
            conn.setRequestProperty("Content-Type", "application/json; charset=utf-8");
            if (!TextUtils.isEmpty(authHdr)) conn.setRequestProperty("Authorization", authHdr);
            if (body != null) {
                conn.setDoOutput(true);
                try (OutputStream os = conn.getOutputStream()) { os.write(body.getBytes(StandardCharsets.UTF_8)); }
            }
            int code = conn.getResponseCode();
            String s = readStream(code >= 400 ? conn.getErrorStream() : conn.getInputStream());
            return s.isEmpty() ? null : new JSONObject(s);
        } catch (Throwable t) {
            return null;
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    private static JSONObject httpForm(String urlStr, String form) {
        HttpURLConnection conn = null;
        try {
            conn = (HttpURLConnection) new URL(urlStr).openConnection();
            conn.setRequestMethod("POST");
            conn.setDoOutput(true);
            conn.setConnectTimeout(7000);
            conn.setReadTimeout(7000);
            conn.setRequestProperty("Content-Type", "application/x-www-form-urlencoded");
            try (OutputStream os = conn.getOutputStream()) { os.write(form.getBytes(StandardCharsets.UTF_8)); }
            int code = conn.getResponseCode();
            String s = readStream(code >= 400 ? conn.getErrorStream() : conn.getInputStream());
            return s.isEmpty() ? null : new JSONObject(s);
        } catch (Throwable t) {
            return null;
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    private static String readStream(InputStream is) throws Exception {
        if (is == null) return "";
        try (BufferedReader br = new BufferedReader(new InputStreamReader(is, StandardCharsets.UTF_8))) {
            StringBuilder sb = new StringBuilder();
            String line;
            while ((line = br.readLine()) != null) sb.append(line);
            return sb.toString();
        }
    }
}
