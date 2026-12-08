package com.passatb7.callersync;

import android.content.Context;
import android.content.SharedPreferences;
import android.text.TextUtils;
import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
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
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Lightweight zero-dependency Firebase Cloud client for Passat B7 Phone Assistant:
 * - Firebase Auth (Email/Password + Anonymous + Token Refresh)
 * - Cloud Firestore REST Sync (Live telemetry, Trips, Refuels, Expenses, Profile, Shares, Crash Logs)
 * - Firebase Storage Upload (Custom Photos, Receipts, 3D Models, Sentry Snaps)
 * - Firebase Remote Config + Uncaught Crash Reporter
 */
public final class FirebaseCloudClient {
    public static final String PROJECT_ID = "passatb7-car-cloud";
    public static final String DATABASE_ID = "(default)";
    public static final String API_KEY = "AIzaSyCpXuvVcp3ga3TBznDoUaw_xxo_L1toqm8";
    public static final String APP_ID = "1:1027842534100:android:322b4f15a74d98119ee941";
    public static final String STORAGE_BUCKET = "passatb7-car-cloud.firebasestorage.app";
    public static final String DASHBOARD_URL = "https://passatb7-car-cloud.web.app";

    private static final String PREFS = "passatb7_firebase_cloud";
    private static final Object TOKEN_LOCK = new Object();
    private static volatile boolean crashInstalled = false;
    private static final ThreadLocal<Integer> TL_HTTP_CODE = new ThreadLocal<Integer>() {
        @Override protected Integer initialValue() { return 0; }
    };
    public static volatile int sLastHttpCode = 0;

    public static int getLastHttpCode() {
        Integer v = TL_HTTP_CODE.get();
        return v == null ? 0 : v;
    }

    private static void setLastHttpCode(int code) {
        TL_HTTP_CODE.set(code);
        sLastHttpCode = code;
    }

    private static void invalidateIdToken(Context ctx) {
        ctx.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit().putLong("exp_ms", 0L).apply();
    }

    private FirebaseCloudClient() {}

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

    public static JSONObject signInEmailPassword(Context ctx, String email, String pass) {
        return authRequest(ctx,
                "https://identitytoolkit.googleapis.com/v1/accounts:signInWithPassword?key=" + API_KEY,
                email, pass, false);
    }

    public static JSONObject signUpEmailPassword(Context ctx, String email, String pass) {
        return authRequest(ctx,
                "https://identitytoolkit.googleapis.com/v1/accounts:signUp?key=" + API_KEY,
                email, pass, false);
    }

    public static JSONObject signInAnonymous(Context ctx) {
        return authRequest(ctx,
                "https://identitytoolkit.googleapis.com/v1/accounts:signUp?key=" + API_KEY,
                "", "", true);
    }

    public static void signOut(Context ctx) {
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().clear().apply();
    }

    private static JSONObject authRequest(Context ctx, String urlStr, String email, String pass, boolean anon) {
        JSONObject out = new JSONObject();
        try {
            JSONObject body = new JSONObject();
            if (!anon) {
                body.put("email", email);
                body.put("password", pass);
            }
            body.put("returnSecureToken", true);
            JSONObject resp = httpJson("POST", urlStr, null, body.toString(), 8000);
            if (resp != null && !resp.has("error") && !TextUtils.isEmpty(resp.optString("idToken"))) {
                saveTokens(ctx, resp.optString("localId"), resp.optString("email", anon ? "anonymous" : email),
                        resp.optString("idToken"), resp.optString("refreshToken"), resp.optLong("expiresIn", 3600L));
                out.put("ok", true);
                out.put("uid", resp.optString("localId"));
                out.put("email", getEmail(ctx));
            } else {
                String err = resp != null && resp.has("error")
                        ? resp.optJSONObject("error").optString("message", "Auth failed")
                        : "Network error";
                out.put("ok", false);
                out.put("error", err);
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
                if (r != null && r.has("error")) {
                    String em = String.valueOf(r.opt("error"));
                    if (em.contains("TOKEN_EXPIRED") || em.contains("USER_DISABLED") || em.contains("INVALID_REFRESH_TOKEN")) {
                        sp.edit().remove("id_token").putLong("exp_ms", 0L).apply();
                    }
                }
            } catch (Throwable ignored) {}
            return "";
        }
    }

    public static boolean patchUserDoc(Context ctx, String relPath, JSONObject data, String... updateMaskFields) {
        String uid = getUid(ctx);
        String tok = ensureIdToken(ctx);
        if (TextUtils.isEmpty(uid) || TextUtils.isEmpty(tok) || data == null) {
            setLastHttpCode(0);
            return false;
        }
        boolean ok = patchRawDoc(tok, "users/" + uid + "/" + relPath, data, updateMaskFields);
        if (!ok && getLastHttpCode() == 401) {
            invalidateIdToken(ctx);
            tok = ensureIdToken(ctx);
            if (!TextUtils.isEmpty(tok)) ok = patchRawDoc(tok, "users/" + uid + "/" + relPath, data, updateMaskFields);
        }
        return ok;
    }

    public static boolean patchShareDoc(Context ctx, String shareId, JSONObject data) {
        String tok = ensureIdToken(ctx);
        if (TextUtils.isEmpty(tok) || TextUtils.isEmpty(shareId) || data == null) {
            setLastHttpCode(0);
            return false;
        }
        boolean ok = patchRawDoc(tok, "shares/" + shareId, data);
        if (!ok && getLastHttpCode() == 401) {
            invalidateIdToken(ctx);
            tok = ensureIdToken(ctx);
            if (!TextUtils.isEmpty(tok)) ok = patchRawDoc(tok, "shares/" + shareId, data);
        }
        return ok;
    }

    private static boolean patchRawDoc(String idToken, String docPath, JSONObject data, String... updateMaskFields) {
        try {
            StringBuilder url = new StringBuilder("https://firestore.googleapis.com/v1/projects/")
                    .append(PROJECT_ID).append("/databases/").append(URLEncoder.encode(DATABASE_ID, "UTF-8"))
                    .append("/documents/").append(docPath);
            if (updateMaskFields != null && updateMaskFields.length > 0) {
                for (int i = 0; i < updateMaskFields.length; i++) {
                    url.append(i == 0 ? "?" : "&")
                       .append("updateMask.fieldPaths=")
                       .append(URLEncoder.encode(updateMaskFields[i], "UTF-8"));
                }
            }
            JSONObject body = new JSONObject();
            body.put("fields", toFirestoreFields(data));
            JSONObject res = httpJson("PATCH", url.toString(), "Bearer " + idToken, body.toString(), 7000);
            return res != null && !res.has("error") && res.has("name");
        } catch (Throwable t) {
            return false;
        }
    }

    public static boolean deleteUserDoc(Context ctx, String relPath) {
        String uid = getUid(ctx);
        String tok = ensureIdToken(ctx);
        if (TextUtils.isEmpty(uid) || TextUtils.isEmpty(tok) || TextUtils.isEmpty(relPath)) return false;
        HttpURLConnection conn = null;
        try {
            String url = "https://firestore.googleapis.com/v1/projects/" + PROJECT_ID
                    + "/databases/" + URLEncoder.encode(DATABASE_ID, "UTF-8")
                    + "/documents/users/" + uid + "/" + relPath;
            for (int attempt = 0; attempt < 2; attempt++) {
                conn = (HttpURLConnection) new URL(url).openConnection();
                conn.setRequestMethod("DELETE");
                conn.setConnectTimeout(7000);
                conn.setReadTimeout(7000);
                conn.setRequestProperty("Authorization", "Bearer " + tok);
                int code = conn.getResponseCode();
                setLastHttpCode(code);
                conn.disconnect();
                conn = null;
                if (code == 401 && attempt == 0) {
                    invalidateIdToken(ctx);
                    String fresh = ensureIdToken(ctx);
                    if (!TextUtils.isEmpty(fresh)) { tok = fresh; continue; }
                }
                return (code >= 200 && code < 300) || code == 404;
            }
            return false;
        } catch (Throwable t) {
            setLastHttpCode(0);
            return false;
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    public static JSONObject getUserDoc(Context ctx, String relPath) {
        String uid = getUid(ctx);
        String tok = ensureIdToken(ctx);
        if (TextUtils.isEmpty(uid) || TextUtils.isEmpty(tok)) return null;
        try {
            String url = "https://firestore.googleapis.com/v1/projects/" + PROJECT_ID
                    + "/databases/" + URLEncoder.encode(DATABASE_ID, "UTF-8") + "/documents/users/" + uid + "/" + relPath;
            JSONObject res = httpJson("GET", url, "Bearer " + tok, null, 7000);
            if ((res == null || res.has("error")) && getLastHttpCode() == 401) {
                invalidateIdToken(ctx);
                String fresh = ensureIdToken(ctx);
                if (!TextUtils.isEmpty(fresh)) res = httpJson("GET", url, "Bearer " + fresh, null, 7000);
            }
            if (res == null || res.has("error")) return null;
            return fromFirestoreFields(res.optJSONObject("fields"));
        } catch (Throwable t) {
            return null;
        }
    }

    public static JSONArray listUserCollection(Context ctx, String colName, int pageSize) {
        return listUserCollectionPaged(ctx, colName, pageSize);
    }

    public static JSONArray listUserCollectionPaged(Context ctx, String colName, int maxItems) {
        JSONArray res = listUserCollectionStrict(ctx, colName, maxItems);
        return res != null ? res : new JSONArray();
    }

    public static JSONArray listUserCollectionStrict(Context ctx, String colName, int maxItems) {
        JSONArray out = new JSONArray();
        String uid = getUid(ctx);
        String tok = ensureIdToken(ctx);
        if (TextUtils.isEmpty(uid) || TextUtils.isEmpty(tok)) return null;
        try {
            String pageTok = "";
            int pageSz = Math.max(1, Math.min(300, maxItems));
            while (out.length() < maxItems) {
                String url = "https://firestore.googleapis.com/v1/projects/" + PROJECT_ID
                        + "/databases/" + URLEncoder.encode(DATABASE_ID, "UTF-8") + "/documents/users/" + uid + "/" + colName
                        + "?pageSize=" + pageSz
                        + (TextUtils.isEmpty(pageTok) ? "" : ("&pageToken=" + URLEncoder.encode(pageTok, "UTF-8")));
                JSONObject res = httpJson("GET", url, "Bearer " + tok, null, 10000);
                if ((res == null || res.has("error")) && getLastHttpCode() == 401) {
                    invalidateIdToken(ctx);
                    String fresh = ensureIdToken(ctx);
                    if (!TextUtils.isEmpty(fresh)) {
                        tok = fresh;
                        res = httpJson("GET", url, "Bearer " + tok, null, 10000);
                    }
                }
                if (res == null || res.has("error")) return null;
                JSONArray docs = res.optJSONArray("documents");
                if (docs != null) {
                    for (int i = 0; i < docs.length() && out.length() < maxItems; i++) {
                        JSONObject doc = docs.optJSONObject(i);
                        if (doc == null) continue;
                        JSONObject item = fromFirestoreFields(doc.optJSONObject("fields"));
                        if (item != null) {
                            String dName = doc.optString("name", "");
                            int sl = dName.lastIndexOf('/');
                            if (sl >= 0 && sl + 1 < dName.length()) {
                                try { item.put("_docId", dName.substring(sl + 1)); } catch (Throwable ignored) {}
                            }
                            out.put(item);
                        }
                    }
                }
                pageTok = res.optString("nextPageToken", "");
                if (TextUtils.isEmpty(pageTok)) break;
            }
            return out;
        } catch (Throwable ignored) {}
        return null;
    }

    public static JSONArray listUserCollectionOrderedStrict(Context ctx, String colName, String orderField, boolean desc, int limit) {
        String uid = getUid(ctx);
        String tok = ensureIdToken(ctx);
        if (TextUtils.isEmpty(uid) || TextUtils.isEmpty(tok)) return null;
        HttpURLConnection conn = null;
        try {
            String url = "https://firestore.googleapis.com/v1/projects/" + PROJECT_ID
                    + "/databases/" + URLEncoder.encode(DATABASE_ID, "UTF-8")
                    + "/documents/users/" + uid + ":runQuery";
            JSONObject from = new JSONObject().put("collectionId", colName);
            JSONObject order = new JSONObject()
                    .put("field", new JSONObject().put("fieldPath", orderField))
                    .put("direction", desc ? "DESCENDING" : "ASCENDING");
            JSONObject sq = new JSONObject()
                    .put("from", new JSONArray().put(from))
                    .put("orderBy", new JSONArray().put(order))
                    .put("limit", Math.max(1, limit));
            String body = new JSONObject().put("structuredQuery", sq).toString();
            int code = 0;
            String resp = "";
            for (int attempt = 0; attempt < 2; attempt++) {
                conn = (HttpURLConnection) new URL(url).openConnection();
                conn.setRequestMethod("POST");
                conn.setDoOutput(true);
                conn.setConnectTimeout(10000);
                conn.setReadTimeout(12000);
                conn.setRequestProperty("Content-Type", "application/json; charset=utf-8");
                conn.setRequestProperty("Authorization", "Bearer " + tok);
                try (OutputStream os = conn.getOutputStream()) { os.write(body.getBytes(StandardCharsets.UTF_8)); }
                code = conn.getResponseCode();
                setLastHttpCode(code);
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
            if (code < 200 || code >= 300 || TextUtils.isEmpty(resp)) return null;
            JSONArray rows = new JSONArray(resp);
            JSONArray out = new JSONArray();
            for (int i = 0; i < rows.length(); i++) {
                JSONObject r = rows.optJSONObject(i);
                JSONObject doc = r != null ? r.optJSONObject("document") : null;
                if (doc == null) continue;
                JSONObject item = fromFirestoreFields(doc.optJSONObject("fields"));
                if (item != null) {
                    String dName = doc.optString("name", "");
                    int sl = dName.lastIndexOf('/');
                    if (sl >= 0 && sl + 1 < dName.length()) {
                        try { item.put("_docId", dName.substring(sl + 1)); } catch (Throwable ignored) {}
                    }
                    out.put(item);
                }
            }
            return out;
        } catch (Throwable ignored) {
        } finally {
            if (conn != null) conn.disconnect();
        }
        return null;
    }

    public static JSONArray listUserCollectionIncrementalStrict(Context ctx, String colName, long sinceMs, int limit) {
        String uid = getUid(ctx);
        String tok = ensureIdToken(ctx);
        if (TextUtils.isEmpty(uid) || TextUtils.isEmpty(tok)) return null;
        HttpURLConnection conn = null;
        try {
            String url = "https://firestore.googleapis.com/v1/projects/" + PROJECT_ID
                    + "/databases/" + URLEncoder.encode(DATABASE_ID, "UTF-8")
                    + "/documents/users/" + uid + ":runQuery";
            JSONObject sq = new JSONObject()
                    .put("from", new JSONArray().put(new JSONObject().put("collectionId", colName)))
                    .put("where", new JSONObject().put("fieldFilter", new JSONObject()
                            .put("field", new JSONObject().put("fieldPath", "updatedMs"))
                            .put("op", "GREATER_THAN")
                            .put("value", new JSONObject().put("integerValue", String.valueOf(sinceMs)))))
                    .put("orderBy", new JSONArray().put(new JSONObject()
                            .put("field", new JSONObject().put("fieldPath", "updatedMs"))
                            .put("direction", "ASCENDING")))
                    .put("limit", Math.max(1, limit));
            String body = new JSONObject().put("structuredQuery", sq).toString();
            int code = 0;
            String resp = "";
            for (int attempt = 0; attempt < 2; attempt++) {
                conn = (HttpURLConnection) new URL(url).openConnection();
                conn.setRequestMethod("POST");
                conn.setDoOutput(true);
                conn.setConnectTimeout(10000);
                conn.setReadTimeout(12000);
                conn.setRequestProperty("Content-Type", "application/json; charset=utf-8");
                conn.setRequestProperty("Authorization", "Bearer " + tok);
                try (OutputStream os = conn.getOutputStream()) { os.write(body.getBytes(StandardCharsets.UTF_8)); }
                code = conn.getResponseCode();
                setLastHttpCode(code);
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
            if (code < 200 || code >= 300 || TextUtils.isEmpty(resp)) return null;
            JSONArray rows = new JSONArray(resp);
            JSONArray out = new JSONArray();
            for (int i = 0; i < rows.length(); i++) {
                JSONObject r = rows.optJSONObject(i);
                JSONObject doc = r != null ? r.optJSONObject("document") : null;
                if (doc == null) continue;
                JSONObject item = fromFirestoreFields(doc.optJSONObject("fields"));
                if (item != null) {
                    String dName = doc.optString("name", "");
                    int sl = dName.lastIndexOf('/');
                    if (sl >= 0 && sl + 1 < dName.length()) {
                        try { item.put("_docId", dName.substring(sl + 1)); } catch (Throwable ignored) {}
                    }
                    out.put(item);
                }
            }
            return out;
        } catch (Throwable ignored) {
        } finally {
            if (conn != null) conn.disconnect();
        }
        return null;
    }

    public static JSONObject uploadToStorage(Context ctx, String folder, String fileName, String contentType, byte[] data, String slot) {
        JSONObject out = new JSONObject();
        String uid = getUid(ctx);
        String tok = ensureIdToken(ctx);
        if (TextUtils.isEmpty(uid) || TextUtils.isEmpty(tok) || data == null) {
            try { out.put("ok", false); out.put("error", "Not signed in to Firebase"); } catch (Throwable ignored) {}
            return out;
        }
        HttpURLConnection conn = null;
        try {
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
                conn.setReadTimeout(25000);
                conn.setRequestProperty("Authorization", "Firebase " + tok);
                conn.setRequestProperty("Content-Type", contentType == null ? "application/octet-stream" : contentType);
                try (OutputStream os = conn.getOutputStream()) { os.write(data); }
                code = conn.getResponseCode();
                setLastHttpCode(code);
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
                patchUserDoc(ctx, "media_index/" + docId, idx);
                out.put("ok", true);
                out.put("downloadUrl", dlUrl);
                out.put("storagePath", objPath);
                return out;
            }
            out.put("ok", false);
            out.put("error", "HTTP " + code + ": " + resp);
        } catch (Throwable t) {
            try { out.put("ok", false); out.put("error", String.valueOf(t.getMessage())); } catch (Throwable ignored) {}
        } finally {
            if (conn != null) conn.disconnect();
        }
        return out;
    }

    public static void syncGarageAndTripsToCloud(Context ctx, PhoneCacheDb db) {
        if (!isSignedIn(ctx) || db == null) return;
        try {
            // Headunit (FirebaseCloudClient) owns authoritative Firestore uploads for trips, garage, DTC/DPF & event logs.
            // Phone only pushes explicit user edits immediately via MainActivity.postGarageCmd + crash reports here.
            flushPendingCrash(ctx);
        } catch (Throwable ignored) {}
    }

    public static void installCrashHandler(final Context ctx, final String deviceTag, final String buildDate) {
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
                    c.put("device", deviceTag);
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
        new Thread(new Runnable() {
            @Override public void run() {
                flushPendingCrash(appCtx);
                fetchRemoteDefaults(appCtx);
            }
        }).start();
    }

    public static void flushPendingCrash(Context ctx) {
        try {
            SharedPreferences sp = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
            String raw = sp.getString("pending_crash", "");
            if (TextUtils.isEmpty(raw) || !isSignedIn(ctx)) return;
            JSONObject c = new JSONObject(raw);
            if (patchUserDoc(ctx, "crash_logs/c_" + c.optLong("ts", System.currentTimeMillis()), c)) {
                sp.edit().remove("pending_crash").apply();
            }
        } catch (Throwable ignored) {}
    }

    public static void fetchRemoteDefaults(Context ctx) {
        try {
            String url = "https://firebaseremoteconfig.googleapis.com/v1/projects/" + PROJECT_ID
                    + "/namespaces/firebase:fetch?key=" + API_KEY;
            JSONObject body = new JSONObject();
            body.put("appId", APP_ID);
            body.put("appInstanceId", "passatb7-instance");
            JSONObject res = httpJson("POST", url, null, body.toString(), 5000);
            if (res != null && res.has("entries")) {
                ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                        .putString("remote_cfg_json", res.optJSONObject("entries").toString()).apply();
            }
        } catch (Throwable ignored) {}
    }

    public static String getRemoteParam(Context ctx, String key, String def) {
        try {
            String raw = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString("remote_cfg_json", "");
            if (!TextUtils.isEmpty(raw)) {
                JSONObject o = new JSONObject(raw);
                if (o.has(key)) return o.optString(key, def);
            }
        } catch (Throwable ignored) {}
        return def;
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
                else if (fv.has("timestampValue")) out.put(k, fv.optString("timestampValue"));
                else if (fv.has("mapValue")) {
                    JSONObject mv = fv.optJSONObject("mapValue");
                    if (mv != null && mv.has("fields")) out.put(k, fromFirestoreFields(mv.optJSONObject("fields")));
                } else if (fv.has("arrayValue")) {
                    JSONObject av = fv.optJSONObject("arrayValue");
                    JSONArray vals = av != null ? av.optJSONArray("values") : null;
                    if (vals != null) out.put(k, vals.toString());
                }
            }
        } catch (Throwable ignored) {}
        return out;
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
            setLastHttpCode(code);
            String s = readStream(code >= 400 ? conn.getErrorStream() : conn.getInputStream());
            return s.isEmpty() ? null : new JSONObject(s);
        } catch (Throwable t) {
            setLastHttpCode(0);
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
