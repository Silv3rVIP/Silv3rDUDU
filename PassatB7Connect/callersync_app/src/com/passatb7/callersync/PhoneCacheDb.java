package com.passatb7.callersync;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;
import android.text.TextUtils;
import java.util.ArrayList;
import java.util.List;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Local SQLite cache on the Phone Assistant:
 * - Persists synced offline Trips, GPS Route Breadcrumbs, Garage Refuels/Services,
 *   Headunit Event Logs & Last Parked GPS across disconnects/away-from-car usage.
 * - Queues Refuels/Expenses added while offline to push on reconnect.
 */
public final class PhoneCacheDb extends SQLiteOpenHelper {
    private static final String DB_NAME = "passatb7_phone_cache.db";
    private static final int DB_VER = 5;
    private static volatile PhoneCacheDb sInstance;

    public static synchronized PhoneCacheDb get(Context ctx) {
        if (sInstance == null) sInstance = new PhoneCacheDb(ctx.getApplicationContext());
        return sInstance;
    }

    public static final class PendingOp {
        public final long id;
        public final String path;
        public final String payload;
        public final int attempts;

        public PendingOp(long id, String path, String payload, int attempts) {
            this.id = id;
            this.path = path;
            this.payload = payload;
            this.attempts = attempts;
        }
    }

    private PhoneCacheDb(Context context) {
        super(context.getApplicationContext(), DB_NAME, null, DB_VER);
    }

    @Override
    public void onCreate(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE IF NOT EXISTS trips_cache (id INTEGER PRIMARY KEY, json TEXT, start_ms INTEGER, end_ms INTEGER)");
        db.execSQL("CREATE TABLE IF NOT EXISTS points_cache (trip_id INTEGER PRIMARY KEY, points_json TEXT)");
        db.execSQL("CREATE TABLE IF NOT EXISTS garage_cache (id INTEGER PRIMARY KEY, json TEXT, ts INTEGER)");
        db.execSQL("CREATE TABLE IF NOT EXISTS logs_cache (id INTEGER PRIMARY KEY, json TEXT)");
        db.execSQL("CREATE TABLE IF NOT EXISTS dtc_cache (id INTEGER PRIMARY KEY, json TEXT)");
        db.execSQL("CREATE TABLE IF NOT EXISTS dpf_cache (id INTEGER PRIMARY KEY, json TEXT)");
        db.execSQL("CREATE TABLE IF NOT EXISTS kv_meta (k TEXT PRIMARY KEY, v TEXT)");
        db.execSQL("CREATE TABLE IF NOT EXISTS pending_ops (id INTEGER PRIMARY KEY AUTOINCREMENT, path TEXT, payload TEXT, ts INTEGER, attempts INTEGER DEFAULT 0, last_error TEXT DEFAULT '')");
    }

    @Override
    public void onUpgrade(SQLiteDatabase db, int oldVersion, int newVersion) {
        if (oldVersion < 2) {
            db.execSQL("CREATE TABLE IF NOT EXISTS dtc_cache (id INTEGER PRIMARY KEY, json TEXT)");
            db.execSQL("CREATE TABLE IF NOT EXISTS dpf_cache (id INTEGER PRIMARY KEY, json TEXT)");
        }
        if (oldVersion < 3) {
            try { db.execSQL("DELETE FROM dtc_cache"); } catch (Throwable ignored) {}
        }
        if (oldVersion < 4) {
            try { db.execSQL("DELETE FROM trips_cache"); } catch (Throwable ignored) {}
            try { db.execSQL("DELETE FROM logs_cache"); } catch (Throwable ignored) {}
            try { db.execSQL("DELETE FROM dtc_cache"); } catch (Throwable ignored) {}
            try { db.execSQL("DELETE FROM pending_ops WHERE path='/api/vehicle/profile'"); } catch (Throwable ignored) {}
        }
        if (oldVersion < 5) {
            try { db.execSQL("ALTER TABLE pending_ops ADD COLUMN attempts INTEGER DEFAULT 0"); } catch (Throwable ignored) {}
            try { db.execSQL("ALTER TABLE pending_ops ADD COLUMN last_error TEXT DEFAULT ''"); } catch (Throwable ignored) {}
            try { db.execSQL("DELETE FROM pending_ops WHERE payload='' OR payload IS NULL"); } catch (Throwable ignored) {}
        }
    }

    public synchronized void putMeta(String k, String v) {
        ContentValues cv = new ContentValues();
        cv.put("k", k);
        cv.put("v", v == null ? "" : v);
        getWritableDatabase().insertWithOnConflict("kv_meta", null, cv, SQLiteDatabase.CONFLICT_REPLACE);
    }

    public synchronized String getMeta(String k, String def) {
        try (Cursor c = getReadableDatabase().rawQuery("SELECT v FROM kv_meta WHERE k=?", new String[]{k})) {
            if (c.moveToFirst()) return c.getString(0);
        } catch (Throwable ignored) {}
        return def;
    }

    public long getLastSyncMs() {
        try { return Long.parseLong(getMeta("last_sync_ms", "0")); } catch (Throwable ignored) { return 0L; }
    }

    public synchronized void applySyncPayload(JSONObject sync) {
        if (sync == null) return;
        SQLiteDatabase db = getWritableDatabase();
        db.beginTransaction();
        try {
            JSONArray trips = sync.optJSONArray("trips");
            if (trips != null) {
                for (int i = 0; i < trips.length(); i++) {
                    JSONObject full = trips.optJSONObject(i);
                    if (full == null) continue;
                    long id = full.optLong("id", -1L);
                    if (id < 0) continue;
                    JSONArray pts = full.optJSONArray("points");
                    if (pts != null) {
                        ContentValues pv = new ContentValues();
                        pv.put("trip_id", id);
                        pv.put("points_json", pts.toString());
                        db.insertWithOnConflict("points_cache", null, pv, SQLiteDatabase.CONFLICT_REPLACE);
                        full.remove("points");
                    }
                    long sm = full.optLong("startMs", 0L);
                    if (sm > 0L && !"Import".equalsIgnoreCase(full.optString("odoSource", ""))) {
                        db.delete("trips_cache", "start_ms=? AND id!=?", new String[]{String.valueOf(sm), String.valueOf(id)});
                    }
                    ContentValues tv = new ContentValues();
                    tv.put("id", id);
                    tv.put("json", full.toString());
                    tv.put("start_ms", sm);
                    tv.put("end_ms", full.optLong("endMs", 0L));
                    db.insertWithOnConflict("trips_cache", null, tv, SQLiteDatabase.CONFLICT_REPLACE);
                }
            }
            JSONObject garage = sync.optJSONObject("garage");
            if (garage != null) {
                ContentValues gv = new ContentValues();
                gv.put("id", 1);
                gv.put("json", garage.toString());
                gv.put("ts", System.currentTimeMillis());
                db.insertWithOnConflict("garage_cache", null, gv, SQLiteDatabase.CONFLICT_REPLACE);
            }
            JSONArray logs = sync.optJSONArray("eventLogs");
            if (logs != null) {
                for (int i = 0; i < logs.length(); i++) {
                    JSONObject lo = logs.optJSONObject(i);
                    if (lo == null) continue;
                    ContentValues lv = new ContentValues();
                    lv.put("id", lo.optLong("id", System.currentTimeMillis() + i));
                    lv.put("json", lo.toString());
                    db.insertWithOnConflict("logs_cache", null, lv, SQLiteDatabase.CONFLICT_REPLACE);
                }
                db.execSQL("DELETE FROM logs_cache WHERE id NOT IN (SELECT id FROM logs_cache ORDER BY id DESC LIMIT 200)");
            }
            JSONObject dtcObj = sync.optJSONObject("dtc");
            if (dtcObj != null) {
                ContentValues dmv = new ContentValues();
                dmv.put("k", "last_dtc_summary");
                dmv.put("v", dtcObj.toString());
                db.insertWithOnConflict("kv_meta", null, dmv, SQLiteDatabase.CONFLICT_REPLACE);
                JSONArray dh = dtcObj.optJSONArray("history");
                if (dh != null) {
                    for (int i = 0; i < dh.length(); i++) {
                        JSONObject row = dh.optJSONObject(i);
                        if (row == null) continue;
                        ContentValues dv = new ContentValues();
                        dv.put("id", row.optLong("id", System.currentTimeMillis() + i));
                        dv.put("json", row.toString());
                        db.insertWithOnConflict("dtc_cache", null, dv, SQLiteDatabase.CONFLICT_REPLACE);
                    }
                    db.execSQL("DELETE FROM dtc_cache WHERE id NOT IN (SELECT id FROM dtc_cache ORDER BY id DESC LIMIT 120)");
                }
            }
            JSONObject dpfObj = sync.optJSONObject("dpf");
            if (dpfObj != null) {
                ContentValues pmv = new ContentValues();
                pmv.put("k", "last_dpf_summary");
                pmv.put("v", dpfObj.toString());
                db.insertWithOnConflict("kv_meta", null, pmv, SQLiteDatabase.CONFLICT_REPLACE);
                JSONArray regs = dpfObj.optJSONArray("regens");
                if (regs != null) {
                    for (int i = 0; i < regs.length(); i++) {
                        JSONObject row = regs.optJSONObject(i);
                        if (row == null) continue;
                        ContentValues pv = new ContentValues();
                        pv.put("id", row.optLong("id", System.currentTimeMillis() + i));
                        pv.put("json", row.toString());
                        db.insertWithOnConflict("dpf_cache", null, pv, SQLiteDatabase.CONFLICT_REPLACE);
                    }
                    db.execSQL("DELETE FROM dpf_cache WHERE id NOT IN (SELECT id FROM dpf_cache ORDER BY id DESC LIMIT 80)");
                }
            }
            JSONObject perfObj = sync.optJSONObject("perf");
            if (perfObj != null) {
                ContentValues v = new ContentValues();
                v.put("k", "last_perf_json"); v.put("v", perfObj.toString());
                db.insertWithOnConflict("kv_meta", null, v, SQLiteDatabase.CONFLICT_REPLACE);
            }
            JSONObject anaObj = sync.optJSONObject("analytics");
            if (anaObj != null) {
                ContentValues v = new ContentValues();
                v.put("k", "last_analytics_json"); v.put("v", anaObj.toString());
                db.insertWithOnConflict("kv_meta", null, v, SQLiteDatabase.CONFLICT_REPLACE);
            }
            JSONArray geoArr = sync.optJSONArray("geofences");
            if (geoArr != null) {
                ContentValues v = new ContentValues();
                v.put("k", "last_geofences_json"); v.put("v", geoArr.toString());
                db.insertWithOnConflict("kv_meta", null, v, SQLiteDatabase.CONFLICT_REPLACE);
            }
            JSONObject vpObj = sync.optJSONObject("vehicleProfile");
            if (vpObj != null) {
                ContentValues v = new ContentValues();
                v.put("k", "vehicle_profile_json"); v.put("v", vpObj.toString());
                db.insertWithOnConflict("kv_meta", null, v, SQLiteDatabase.CONFLICT_REPLACE);
            }
            db.setTransactionSuccessful();
        } catch (Throwable ignored) {
        } finally {
            db.endTransaction();
        }
        long serverTs = sync.optLong("serverTs", System.currentTimeMillis());
        putMeta("last_sync_ms", String.valueOf(Math.max(0L, serverTs - 5000L)));
        putMeta("last_phone_sync_wall", String.valueOf(System.currentTimeMillis()));
    }

    public synchronized void cacheTripsList(JSONArray arr) {
        if (arr == null) return;
        SQLiteDatabase db = getWritableDatabase();
        db.beginTransaction();
        try {
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.optJSONObject(i);
                if (o == null) continue;
                long id = o.optLong("id", -1L);
                if (id < 0) continue;
                long sm = o.optLong("startMs", 0L);
                boolean isImp = "Import".equalsIgnoreCase(o.optString("odoSource", "")) || id >= 20000000L;
                if (!isImp && !o.optBoolean("active", false) && o.optDouble("distanceKm", 0.0) < 0.05) {
                    continue;
                }
                if (sm > 0L) {
                    if (isImp) {
                        // Do not shadow real CAN/Est trips or prior Import copies with identical start_ms
                        try (Cursor ex = db.rawQuery("SELECT 1 FROM trips_cache WHERE start_ms=? AND id!=? LIMIT 1",
                                new String[]{String.valueOf(sm), String.valueOf(id)})) {
                            if (ex.moveToFirst()) continue;
                        }
                    } else {
                        db.delete("trips_cache", "start_ms=? AND id!=?", new String[]{String.valueOf(sm), String.valueOf(id)});
                    }
                }
                ContentValues tv = new ContentValues();
                tv.put("id", id);
                tv.put("json", o.toString());
                tv.put("start_ms", sm);
                tv.put("end_ms", o.optLong("endMs", 0L));
                db.insertWithOnConflict("trips_cache", null, tv, SQLiteDatabase.CONFLICT_REPLACE);
            }
            db.setTransactionSuccessful();
        } catch (Throwable ignored) {
        } finally {
            db.endTransaction();
        }
    }

    public synchronized void cacheTripDetail(long tripId, JSONObject detail) {
        if (detail == null) return;
        JSONArray pts = detail.optJSONArray("points");
        if (pts == null) return;
        ContentValues pv = new ContentValues();
        pv.put("trip_id", tripId);
        pv.put("points_json", pts.toString());
        getWritableDatabase().insertWithOnConflict("points_cache", null, pv, SQLiteDatabase.CONFLICT_REPLACE);
    }

    public synchronized void cacheGarage(JSONObject g) {
        if (g == null) return;
        ContentValues gv = new ContentValues();
        gv.put("id", 1);
        gv.put("json", g.toString());
        gv.put("ts", System.currentTimeMillis());
        getWritableDatabase().insertWithOnConflict("garage_cache", null, gv, SQLiteDatabase.CONFLICT_REPLACE);
        if (g.has("vehicleProfile")) {
            saveCachedVehicleProfile(g.optJSONObject("vehicleProfile"));
        }
    }

    public synchronized void saveCachedVehicleProfile(JSONObject p) {
        if (p == null) return;
        putMeta("vehicle_profile_json", p.toString());
    }

    public synchronized JSONObject getCachedVehicleProfile() {
        try {
            String s = getMeta("vehicle_profile_json", "");
            if (!TextUtils.isEmpty(s)) return new JSONObject(s);
        } catch (Throwable ignored) {}
        JSONObject def = new JSONObject();
        try {
            def.put("makeModel", "VW Passat B7 2.0 TDI 130kW DSG");
            def.put("year", "2013");
            def.put("engineCode", "CFGC 1968 ccm · 130 kW · Euro 5");
            def.put("color", "Black");
            def.put("curbWeightKg", 1484);
        } catch (Throwable ignored) {}
        return def;
    }

    public synchronized JSONArray getCachedTrips() {
        JSONArray arr = new JSONArray();
        try (Cursor c = getReadableDatabase().rawQuery(
                "SELECT json FROM trips_cache ORDER BY start_ms DESC LIMIT 5000", null)) {
            while (c.moveToNext()) {
                try { arr.put(new JSONObject(c.getString(0))); } catch (Throwable ignored) {}
            }
        } catch (Throwable ignored) {}
        return arr;
    }

    public synchronized void saveCachedPerf(JSONObject p) {
        if (p != null) putMeta("last_perf_json", p.toString());
    }

    public synchronized void saveCachedGeofences(JSONArray arr) {
        if (arr != null) putMeta("last_geofences_json", arr.toString());
    }

    public synchronized void replaceTripsFromCloud(JSONArray arr) {
        if (arr == null) return;
        SQLiteDatabase db = getWritableDatabase();
        db.beginTransaction();
        try {
            db.delete("trips_cache", null, null);
            insertTripsInternal(db, arr);
            db.execSQL("DELETE FROM points_cache WHERE trip_id NOT IN (SELECT id FROM trips_cache)");
            db.setTransactionSuccessful();
        } catch (Throwable ignored) {
        } finally {
            db.endTransaction();
        }
    }

    public synchronized void upsertTripsDeltaFromCloud(JSONArray arr) {
        if (arr == null || arr.length() == 0) return;
        SQLiteDatabase db = getWritableDatabase();
        db.beginTransaction();
        try {
            insertTripsInternal(db, arr);
            db.setTransactionSuccessful();
        } catch (Throwable ignored) {
        } finally {
            db.endTransaction();
        }
    }

    private void insertTripsInternal(SQLiteDatabase db, JSONArray arr) {
        for (int i = 0; i < arr.length(); i++) {
            JSONObject o = arr.optJSONObject(i);
            if (o == null) continue;
            long id = o.optLong("id", -1L);
            if (id < 0) continue;
            long sm = o.optLong("startMs", 0L);
            boolean isImp = "Import".equalsIgnoreCase(o.optString("odoSource", "")) || id >= 20000000L;
            if (!isImp && !o.optBoolean("active", false) && o.optDouble("distanceKm", 0.0) < 0.05) {
                continue;
            }
            if (sm > 0L) {
                if (isImp) {
                    try (Cursor ex = db.rawQuery("SELECT 1 FROM trips_cache WHERE start_ms=? AND id!=? LIMIT 1",
                            new String[]{String.valueOf(sm), String.valueOf(id)})) {
                        if (ex.moveToFirst()) continue;
                    }
                } else {
                    db.delete("trips_cache", "start_ms=? AND id!=?", new String[]{String.valueOf(sm), String.valueOf(id)});
                }
            }
            ContentValues tv = new ContentValues();
            tv.put("id", id);
            tv.put("json", o.toString());
            tv.put("start_ms", sm);
            tv.put("end_ms", o.optLong("endMs", 0L));
            db.insertWithOnConflict("trips_cache", null, tv, SQLiteDatabase.CONFLICT_REPLACE);
        }
    }

    public synchronized void removeTripLocal(long id) {
        SQLiteDatabase db = getWritableDatabase();
        db.delete("trips_cache", "id=?", new String[]{String.valueOf(id)});
        db.delete("points_cache", "trip_id=?", new String[]{String.valueOf(id)});
    }

    public synchronized void updateTripTagLocal(long id, String tag) {
        try {
            SQLiteDatabase db = getWritableDatabase();
            String json = null;
            long sm = 0L, em = 0L;
            try (Cursor c = db.rawQuery("SELECT json, start_ms, end_ms FROM trips_cache WHERE id=?", new String[]{String.valueOf(id)})) {
                if (c.moveToFirst()) { json = c.getString(0); sm = c.getLong(1); em = c.getLong(2); }
            }
            if (json != null) {
                JSONObject o = new JSONObject(json);
                o.put("tag", tag == null ? "" : tag);
                o.put("updatedMs", System.currentTimeMillis());
                ContentValues tv = new ContentValues();
                tv.put("id", id); tv.put("json", o.toString()); tv.put("start_ms", sm); tv.put("end_ms", em);
                db.insertWithOnConflict("trips_cache", null, tv, SQLiteDatabase.CONFLICT_REPLACE);
            }
        } catch (Throwable ignored) {}
    }

    public synchronized void replaceLogsFromCloud(JSONArray logs) {
        if (logs == null) return;
        SQLiteDatabase db = getWritableDatabase();
        db.beginTransaction();
        try {
            db.delete("logs_cache", null, null);
            for (int i = 0; i < logs.length(); i++) {
                JSONObject lo = logs.optJSONObject(i);
                if (lo == null) continue;
                ContentValues lv = new ContentValues();
                lv.put("id", lo.optLong("id", lo.optLong("ts", System.currentTimeMillis()) + i));
                lv.put("json", lo.toString());
                db.insertWithOnConflict("logs_cache", null, lv, SQLiteDatabase.CONFLICT_REPLACE);
            }
            db.execSQL("DELETE FROM logs_cache WHERE id NOT IN (SELECT id FROM logs_cache ORDER BY id DESC LIMIT 200)");
            db.setTransactionSuccessful();
        } catch (Throwable ignored) {
        } finally {
            db.endTransaction();
        }
    }

    public synchronized void replaceDtcFromCloud(JSONArray dh) {
        if (dh == null) return;
        SQLiteDatabase db = getWritableDatabase();
        db.beginTransaction();
        try {
            db.delete("dtc_cache", null, null);
            for (int i = 0; i < dh.length(); i++) {
                JSONObject row = dh.optJSONObject(i);
                if (row == null) continue;
                String code = row.optString("code", "");
                if (!row.optBoolean("milOn", false) && ("P0C00".equals(code) || "P0D00".equals(code)
                        || "P0E00".equals(code) || "P0F00".equals(code))) continue;
                ContentValues dv = new ContentValues();
                dv.put("id", row.optLong("id", row.optLong("ts", System.currentTimeMillis()) + i));
                dv.put("json", row.toString());
                db.insertWithOnConflict("dtc_cache", null, dv, SQLiteDatabase.CONFLICT_REPLACE);
            }
            db.setTransactionSuccessful();
        } catch (Throwable ignored) {
        } finally {
            db.endTransaction();
        }
    }

    public synchronized void replaceDpfFromCloud(JSONArray regs) {
        if (regs == null) return;
        SQLiteDatabase db = getWritableDatabase();
        db.beginTransaction();
        try {
            db.delete("dpf_cache", null, null);
            for (int i = 0; i < regs.length(); i++) {
                JSONObject row = regs.optJSONObject(i);
                if (row == null) continue;
                ContentValues pv = new ContentValues();
                pv.put("id", row.optLong("id", row.optLong("endMs", row.optLong("startMs", System.currentTimeMillis())) + i));
                pv.put("json", row.toString());
                db.insertWithOnConflict("dpf_cache", null, pv, SQLiteDatabase.CONFLICT_REPLACE);
            }
            db.setTransactionSuccessful();
        } catch (Throwable ignored) {
        } finally {
            db.endTransaction();
        }
    }

    public synchronized JSONObject getCachedPerf() {
        try {
            String s = getMeta("last_perf_json", "");
            if (!TextUtils.isEmpty(s)) return new JSONObject(s);
        } catch (Throwable ignored) {}
        return null;
    }

    public synchronized JSONObject getCachedAnalytics() {
        try {
            String s = getMeta("last_analytics_json", "");
            if (!TextUtils.isEmpty(s)) return new JSONObject(s);
        } catch (Throwable ignored) {}
        return null;
    }

    public synchronized JSONArray getCachedGeofences() {
        try {
            String s = getMeta("last_geofences_json", "");
            if (!TextUtils.isEmpty(s)) return new JSONArray(s);
        } catch (Throwable ignored) {}
        return new JSONArray();
    }

    public synchronized JSONObject getCachedTripDetail(long tripId) {
        JSONObject out = new JSONObject();
        try (Cursor c = getReadableDatabase().rawQuery(
                "SELECT points_json FROM points_cache WHERE trip_id=?", new String[]{String.valueOf(tripId)})) {
            if (c.moveToFirst()) {
                out.put("id", tripId);
                out.put("points", new JSONArray(c.getString(0)));
                return out;
            }
        } catch (Throwable ignored) {}
        return null;
    }

    public synchronized JSONObject getCachedGarage() {
        try (Cursor c = getReadableDatabase().rawQuery("SELECT json FROM garage_cache WHERE id=1", null)) {
            if (c.moveToFirst()) return new JSONObject(c.getString(0));
        } catch (Throwable ignored) {}
        return null;
    }

    public synchronized JSONArray getCachedLogs(int limit) {
        JSONArray arr = new JSONArray();
        java.util.HashMap<String, Long> lastSeen = new java.util.HashMap<>();
        try (Cursor c = getReadableDatabase().rawQuery(
                "SELECT json FROM logs_cache ORDER BY id DESC LIMIT ?", new String[]{String.valueOf(Math.max(limit * 3, limit))})) {
            while (c.moveToNext() && arr.length() < limit) {
                try {
                    JSONObject lo = new JSONObject(c.getString(0));
                    String key = lo.optString("tag", "") + "|" + lo.optString("msg", "");
                    long ts = lo.optLong("ts", 0L);
                    Long prev = lastSeen.get(key);
                    if (prev != null && Math.abs(prev - ts) < 180_000L) continue;
                    lastSeen.put(key, ts);
                    arr.put(lo);
                } catch (Throwable ignored) {}
            }
        } catch (Throwable ignored) {}
        return arr;
    }

    public synchronized JSONArray getCachedDtcHistory(int limit) {
        JSONArray arr = new JSONArray();
        try (Cursor c = getReadableDatabase().rawQuery(
                "SELECT json FROM dtc_cache ORDER BY id DESC LIMIT ?", new String[]{String.valueOf(limit)})) {
            while (c.moveToNext()) {
                try { arr.put(new JSONObject(c.getString(0))); } catch (Throwable ignored) {}
            }
        } catch (Throwable ignored) {}
        return arr;
    }

    public synchronized JSONArray getCachedDpfRegens(int limit) {
        JSONArray arr = new JSONArray();
        try (Cursor c = getReadableDatabase().rawQuery(
                "SELECT json FROM dpf_cache ORDER BY id DESC LIMIT ?", new String[]{String.valueOf(limit)})) {
            while (c.moveToNext()) {
                try { arr.put(new JSONObject(c.getString(0))); } catch (Throwable ignored) {}
            }
        } catch (Throwable ignored) {}
        return arr;
    }

    public synchronized void enqueueOp(String path, JSONObject payload) {
        if (TextUtils.isEmpty(path) || payload == null) return;
        ContentValues cv = new ContentValues();
        cv.put("path", path);
        cv.put("payload", payload.toString());
        cv.put("ts", System.currentTimeMillis());
        cv.put("attempts", 0);
        cv.put("last_error", "");
        getWritableDatabase().insert("pending_ops", null, cv);
    }

    public synchronized List<PendingOp> getPendingOps() {
        List<PendingOp> out = new ArrayList<>();
        try (Cursor c = getReadableDatabase().rawQuery("SELECT id,path,payload,COALESCE(attempts,0) FROM pending_ops ORDER BY id ASC", null)) {
            while (c.moveToNext()) {
                out.add(new PendingOp(c.getLong(0), c.getString(1), c.getString(2), c.getInt(3)));
            }
        } catch (Throwable ignored) {}
        return out;
    }

    public synchronized void bumpPendingAttempt(long id, String err) {
        try {
            getWritableDatabase().execSQL("UPDATE pending_ops SET attempts = COALESCE(attempts,0) + 1, last_error = ? WHERE id = ?",
                    new Object[]{err == null ? "" : err, id});
        } catch (Throwable ignored) {}
    }

    public synchronized void deletePendingOp(long id) {
        getWritableDatabase().delete("pending_ops", "id=?", new String[]{String.valueOf(id)});
    }
}
