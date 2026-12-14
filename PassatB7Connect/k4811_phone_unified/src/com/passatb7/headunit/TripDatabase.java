package com.passatb7.headunit;

import android.content.ContentValues;
import android.content.Context;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;
import android.text.TextUtils;
import com.passatb7.shared.FuelCalcBinder;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.List;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Persistent SQLite engine for unified Passat B7 Headunit:
 * 1) GPS + CAN/OBD Offline Trip Logs & Breadcrumb Routes
 * 2) Refuel Log & True Tank-to-Tank Fuel Economy (L/100km)
 * 3) Service & Car Expenses + Upcoming Maintenance Intervals
 * 4) Persistent Local Event & Sync Logs + Parked Location
 */
public final class TripDatabase extends SQLiteOpenHelper {
    public interface EventCallbacks {
        void onRequestParkSnap(CarTelemetry t);
        void onZoneOrDoorAlert(String kind, String msg);
    }

    private static final String DB_NAME = "passatb7_trips.db";
    private static final int DB_VER = 11;
    private static final String PARK_PREFS = "passatb7_parked_state";
    private static final long MIN_SANE_EPOCH_MS = 1793500000000L; // ~2026-10-31 (guards pre-NTP boot RTC resets)

    public static final class ActiveTripSummary {
        public long tripId = -1L;
        public boolean active = false;
        public double distanceKm = 0.0;
        public double startOdoKm = 0.0;
        public double endOdoKm = 0.0;
        public double bestOdoKm = 0.0;
        public String odoSource = "Est";
        public float maxSpeedKmh = 0f;
        public float avgSpeedKmh = 0f;
        public long durationSec = 0L;
        public long driveSec = 0L;
        public long idleSec = 0L;
        public int maxRpm = 0;
        public float minVolt = 0f;
        public float maxCoolantC = -999f;
        public float avgFuelL100 = 0f;
        public double fuelUsedLiters = 0.0;
        public double driveFuelLiters = 0.0;
        public double idleFuelLiters = 0.0;
        public int drivingScore = 100;
        public int hardBrakes = 0;
        public int hardAccels = 0;
        public double todayKm = 0.0;
        public double todayFuelLiters = 0.0;
        public double todayDriveFuelLiters = 0.0;
        public double todayIdleFuelLiters = 0.0;
        public long todayDriveSec = 0L;
        public long todayIdleSec = 0L;
        public double totalKm = 0.0;
        public double totalFuelLiters = 0.0;
        public double totalDriveFuelLiters = 0.0;
        public double totalIdleFuelLiters = 0.0;
        public long totalDriveSec = 0L;
        public long totalIdleSec = 0L;
        public int totalTrips = 0;
        public float allTimeMaxSpeed = 0f;
    }

    public static final class GarageSummary {
        public double totalLiters = 0.0;
        public double totalFuelCost = 0.0;
        public double totalServiceCost = 0.0;
        public double avgL100 = 0.0;
        public double fuelCostPer100Km = 0.0;
        public double totalCostPerKm = 0.0;
        public double latestOdometerKm = 0.0;
        public int refuelCount = 0;
        public int expenseCount = 0;
        public String nextServiceTitle = "";
        public double nextServiceKmLeft = -1.0;
    }

    private final Context ctx;
    private volatile EventCallbacks eventCallbacks;
    private long activeTripId = -1L;
    private long activeStartMs = 0L;
    private long lastTickMs = 0L;
    private long activeDurationMs = 0L;
    private long activeDriveMs = 0L;
    private long activeIdleMs = 0L;
    private double activeDistanceKm = 0.0;
    private double activeDriveFuelL = 0.0;
    private double activeIdleFuelL = 0.0;
    private float prevSampleSpeedKmh = -1f;
    private int activeHardBrakes = 0;
    private int activeHardAccels = 0;
    private long activeColdRevMs = 0L;
    private float activeMaxSpeed = 0f;
    private int activeMaxRpm = 0;
    private float activeMaxCoolant = -999f;
    private float activeMinVolt = 99f;
    private float activeMaxVolt = 0f;
    private float activeMaxBoostKpa = 0f;
    private double fuelSum = 0.0;
    private int fuelSamples = 0;

    private double lastGpsLat = 0.0;
    private double lastGpsLon = 0.0;
    private boolean hasLastGps = false;
    private long lastGpsFixMs = 0L;
    private int gpsJumpStreak = 0;
    private double gpsJumpCandLat = 0.0;
    private double gpsJumpCandLon = 0.0;
    private long gpsJumpCandMs = 0L;
    private long lastPointSavedMs = 0L;
    private double lastPointLat = 0.0;
    private double lastPointLon = 0.0;
    private long lastMovedMs = 0L;

    private double activeStartOdoKm = 0.0;
    private double activeEndOdoKm = 0.0;
    private String activeOdoSource = "Est";
    private double runningOdoKm = 0.0;
    private String runningOdoSource = "Est";
    private boolean activeStartedPreSync = false;
    private float refuelBaselineL = -1f;
    private long refuelStableSinceMs = 0L;
    private float refuelCandidateL = -1f;
    private long lastAutoRefuelMs = 0L;

    private String lastStoredDtcSnapshot = "";
    private String lastPendingDtcSnapshot = "";
    private String lastPermDtcSnapshot = "";
    private String lastCanWarnSnapshot = "OK";

    private long activeRegenId = -1L;
    private long activeRegenStartMs = 0L;
    private long highTempSinceMs = 0L;
    private long lowTempSinceMs = 0L;
    private double activeRegenStartOdoKm = 0.0;
    private float activeRegenPeakTempC = -999f;
    private float activeRegenStartTempC = -999f;

    // Performance Timer, Cranking, Cooldown, Event Pin & Geofence state
    private String pendingPointEvt = "";
    private boolean launchReady = false;
    private long launchStartMs = 0L;
    private float launchStartSpeed = 0f;
    private int launchRpm = 0;
    private double launchLat = 0.0, launchLon = 0.0;
    private double launchDistM = 0.0;
    private boolean hit0100InRun = false;
    private boolean hitQtrInRun = false;
    private float runPeakBoostBar = 0f;
    private int runPeakRpm = 0;
    private long ov80StartMs = 0L;
    private boolean ov80Active = false;

    private int prevCrankRpm = 0;
    private float lowestDipV = 99f;
    private long hotTurboUntilMs = 0L;
    private long parkedDoorCheckSinceMs = 0L;
    private boolean parkedDoorAlertSent = false;
    private String lastZoneName = "";
    private String startZoneName = "";
    private String endZoneName = "";
    private double prevGpsAlt = Double.NaN;
    private double activeElevGainM = 0.0;
    private int prevIdleRpm = -1;
    private float prevColdRailBar = -1f;
    private float coldJitterSum = 0f;
    private float coldRailRippleSum = 0f;
    private int coldIdleSamples = 0;

    private float activePeakHp = 0f;
    private float activePeakNm = 0f;
    private int activeColdBoosts = 0;
    private long lastColdBoostTs = 0L;
    private int turboLeakStreak = 0;
    private final float[] altVoltRing = new float[6];
    private int altVoltIdx = 0;
    private int altVoltCnt = 0;
    private boolean hit060InRun = false;
    private boolean brakeActive = false;
    private long brakeStartMs = 0L;
    private double brakeDistM = 0.0;
    private float brakePeakG = 0f;
    private float lastBrakeSpd = 0f;

    public void setEventCallbacks(EventCallbacks cb) {
        this.eventCallbacks = cb;
    }

    public TripDatabase(Context context) {
        super(context.getApplicationContext(), DB_NAME, null, DB_VER);
        this.ctx = context.getApplicationContext();
        restorePersistentCarMeta();
        finalizeOrphanTrips();
        repairLegacyTripsAndSpamLogs();
    }

    @Override
    public void onConfigure(SQLiteDatabase db) {
        super.onConfigure(db);
        try { db.enableWriteAheadLogging(); } catch (Throwable ignored) {}
    }

    @Override
    public void onOpen(SQLiteDatabase db) {
        super.onOpen(db);
        try { db.execSQL("ALTER TABLE trips ADD COLUMN peak_hp REAL DEFAULT 0"); } catch (Throwable ignored) {}
        try { db.execSQL("ALTER TABLE trips ADD COLUMN peak_nm REAL DEFAULT 0"); } catch (Throwable ignored) {}
        try { db.execSQL("ALTER TABLE trips ADD COLUMN cold_boosts INTEGER DEFAULT 0"); } catch (Throwable ignored) {}
        try { db.execSQL("ALTER TABLE trips ADD COLUMN updated_ms INTEGER DEFAULT 0"); } catch (Throwable ignored) {}
        try { db.execSQL("ALTER TABLE trips ADD COLUMN cloud_doc_id TEXT DEFAULT ''"); } catch (Throwable ignored) {}
        try { db.execSQL("ALTER TABLE refuels ADD COLUMN cloud_doc_id TEXT DEFAULT ''"); } catch (Throwable ignored) {}
        try { db.execSQL("ALTER TABLE refuels ADD COLUMN updated_ms INTEGER DEFAULT 0"); } catch (Throwable ignored) {}
        try { db.execSQL("ALTER TABLE expenses ADD COLUMN cloud_doc_id TEXT DEFAULT ''"); } catch (Throwable ignored) {}
        try { db.execSQL("ALTER TABLE expenses ADD COLUMN updated_ms INTEGER DEFAULT 0"); } catch (Throwable ignored) {}
        try { db.execSQL("ALTER TABLE geofences ADD COLUMN cloud_doc_id TEXT DEFAULT ''"); } catch (Throwable ignored) {}
        try { db.execSQL("ALTER TABLE geofences ADD COLUMN updated_ms INTEGER DEFAULT 0"); } catch (Throwable ignored) {}
        try { db.execSQL("ALTER TABLE service_items ADD COLUMN cloud_doc_id TEXT DEFAULT ''"); } catch (Throwable ignored) {}
        try { db.execSQL("ALTER TABLE service_items ADD COLUMN updated_ms INTEGER DEFAULT 0"); } catch (Throwable ignored) {}
        try { db.execSQL("ALTER TABLE dpf_regens ADD COLUMN updated_ms INTEGER DEFAULT 0"); } catch (Throwable ignored) {}
        try { db.execSQL("CREATE TABLE IF NOT EXISTS kv_store (k TEXT PRIMARY KEY, v TEXT)"); } catch (Throwable ignored) {}
    }

    @Override
    public void onCreate(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE IF NOT EXISTS trips ("
                + "id INTEGER PRIMARY KEY AUTOINCREMENT,"
                + "start_ms INTEGER, end_ms INTEGER, distance_km REAL,"
                + "max_speed REAL, avg_speed REAL, duration_sec INTEGER, drive_sec INTEGER, idle_sec INTEGER,"
                + "max_rpm INTEGER, max_coolant REAL, min_volt REAL, max_volt REAL,"
                + "avg_fuel REAL, drive_fuel_l REAL, idle_fuel_l REAL, fuel_l REAL,"
                + "driving_score INTEGER, hard_brakes INTEGER, hard_accels INTEGER,"
                + "max_boost_kpa REAL, tag TEXT DEFAULT '', elev_gain REAL DEFAULT 0,"
                + "peak_hp REAL DEFAULT 0, peak_nm REAL DEFAULT 0, cold_boosts INTEGER DEFAULT 0,"
                + "start_lat REAL, start_lon REAL, end_lat REAL, end_lon REAL,"
                + "start_odo_km REAL, end_odo_km REAL, odo_source TEXT, active INTEGER)");
        db.execSQL("CREATE TABLE IF NOT EXISTS points ("
                + "id INTEGER PRIMARY KEY AUTOINCREMENT, trip_id INTEGER, ts INTEGER,"
                + "lat REAL, lon REAL, alt REAL DEFAULT 0, speed REAL, bearing REAL, rpm INTEGER,"
                + "coolant REAL, volt REAL, boost_kpa REAL, throttle REAL, evt TEXT DEFAULT '')");
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_points_trip ON points(trip_id, ts)");
        createGarageTables(db);
        createLogTable(db);
        createDiagTables(db);
        createV6Tables(db);
        createV8Tables(db);
    }

    private void createV6Tables(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE IF NOT EXISTS perf_runs ("
                + "id INTEGER PRIMARY KEY AUTOINCREMENT,"
                + "ts INTEGER, run_type TEXT, time_sec REAL, peak_spd REAL,"
                + "peak_rpm INTEGER, peak_boost_bar REAL, launch_rpm INTEGER,"
                + "lat REAL, lon REAL, meta TEXT DEFAULT '')");
        db.execSQL("CREATE TABLE IF NOT EXISTS geofences ("
                + "id INTEGER PRIMARY KEY AUTOINCREMENT,"
                + "name TEXT, lat REAL, lon REAL, radius_m REAL, created_ts INTEGER)");
    }

    private void createV8Tables(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE IF NOT EXISTS kv_store (k TEXT PRIMARY KEY, v TEXT)");
        db.execSQL("CREATE TABLE IF NOT EXISTS service_items ("
                + "id INTEGER PRIMARY KEY AUTOINCREMENT,"
                + "title TEXT, interval_km REAL, last_odo_km REAL, next_due_km REAL, due_date TEXT DEFAULT '', notes TEXT DEFAULT '')");
        try (Cursor c = db.rawQuery("SELECT COUNT(*) FROM service_items", null)) {
            if (c.moveToFirst() && c.getInt(0) == 0) {
                seedDefaultServiceItem(db, "Engine Oil & Filter (VW 507.00)", 15000, 0, 0, "", "5W-30 LL3 (4.3 L)");
                seedDefaultServiceItem(db, "DSG6 DQ250 Oil & Filter", 60000, 0, 0, "", "G 052 182 A2 (5.5 L)");
                seedDefaultServiceItem(db, "Air & Fuel Filters", 30000, 0, 0, "", "Mann / Bosch CR diesel");
                seedDefaultServiceItem(db, "Timing Belt & Water Pump", 210000, 0, 0, "", "CFGC 2.0 TDI kit");
                seedDefaultServiceItem(db, "Technical Inspection / Reg", 0, 0, 0, "", "Annual renewal date");
            }
        } catch (Throwable ignored) {}
    }

    private static void seedDefaultServiceItem(SQLiteDatabase db, String title, double ivKm, double lastKm, double dueKm, String dueDt, String notes) {
        ContentValues cv = new ContentValues();
        cv.put("title", title); cv.put("interval_km", ivKm);
        cv.put("last_odo_km", lastKm); cv.put("next_due_km", dueKm);
        cv.put("due_date", dueDt); cv.put("notes", notes);
        db.insert("service_items", null, cv);
    }

    private void createGarageTables(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE IF NOT EXISTS refuels ("
                + "id INTEGER PRIMARY KEY AUTOINCREMENT,"
                + "ts INTEGER, odometer_km REAL, liters REAL, price_per_liter REAL, total_cost REAL,"
                + "full_tank INTEGER, fuel_type TEXT, station TEXT, notes TEXT)");
        db.execSQL("CREATE TABLE IF NOT EXISTS expenses ("
                + "id INTEGER PRIMARY KEY AUTOINCREMENT,"
                + "ts INTEGER, category TEXT, title TEXT, odometer_km REAL, cost REAL,"
                + "next_due_km REAL, next_due_ts INTEGER, notes TEXT, photo_path TEXT DEFAULT '')");
    }

    private void createLogTable(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE IF NOT EXISTS event_logs ("
                + "id INTEGER PRIMARY KEY AUTOINCREMENT,"
                + "ts INTEGER, level TEXT, tag TEXT, msg TEXT)");
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_logs_ts ON event_logs(ts)");
    }

    private void createDiagTables(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE IF NOT EXISTS dtc_history ("
                + "id INTEGER PRIMARY KEY AUTOINCREMENT,"
                + "ts INTEGER, code TEXT, status TEXT, mil_on INTEGER,"
                + "odometer_km REAL, rpm INTEGER, speed REAL, coolant_c REAL, note TEXT, freeze_frame TEXT DEFAULT '')");
        db.execSQL("CREATE TABLE IF NOT EXISTS dpf_regens ("
                + "id INTEGER PRIMARY KEY AUTOINCREMENT,"
                + "start_ts INTEGER, end_ts INTEGER, start_odo_km REAL, end_odo_km REAL,"
                + "distance_km REAL, duration_sec INTEGER, peak_temp_c REAL,"
                + "start_egt_c REAL, end_egt_c REAL, status TEXT, trigger_reason TEXT)");
    }

    @Override
    public void onUpgrade(SQLiteDatabase db, int oldVersion, int newVersion) {
        if (oldVersion < 2) createGarageTables(db);
        if (oldVersion < 3) createLogTable(db);
        if (oldVersion < 4) {
            try { db.execSQL("ALTER TABLE trips ADD COLUMN start_odo_km REAL DEFAULT 0"); } catch (Throwable ignored) {}
            try { db.execSQL("ALTER TABLE trips ADD COLUMN end_odo_km REAL DEFAULT 0"); } catch (Throwable ignored) {}
            try { db.execSQL("ALTER TABLE trips ADD COLUMN odo_source TEXT DEFAULT 'Est'"); } catch (Throwable ignored) {}
            createDiagTables(db);
        }
        if (oldVersion < 5) {
            try { db.execSQL("ALTER TABLE trips ADD COLUMN drive_sec INTEGER DEFAULT 0"); } catch (Throwable ignored) {}
            try { db.execSQL("ALTER TABLE trips ADD COLUMN drive_fuel_l REAL DEFAULT 0"); } catch (Throwable ignored) {}
            try { db.execSQL("ALTER TABLE trips ADD COLUMN idle_fuel_l REAL DEFAULT 0"); } catch (Throwable ignored) {}
            try { db.execSQL("ALTER TABLE trips ADD COLUMN fuel_l REAL DEFAULT 0"); } catch (Throwable ignored) {}
            try { db.execSQL("ALTER TABLE trips ADD COLUMN driving_score INTEGER DEFAULT 100"); } catch (Throwable ignored) {}
            try { db.execSQL("ALTER TABLE trips ADD COLUMN hard_brakes INTEGER DEFAULT 0"); } catch (Throwable ignored) {}
            try { db.execSQL("ALTER TABLE trips ADD COLUMN hard_accels INTEGER DEFAULT 0"); } catch (Throwable ignored) {}
        }
        if (oldVersion < 6) {
            try { db.execSQL("ALTER TABLE points ADD COLUMN evt TEXT DEFAULT ''"); } catch (Throwable ignored) {}
            createV6Tables(db);
        }
        if (oldVersion < 7) {
            try { db.execSQL("ALTER TABLE points ADD COLUMN alt REAL DEFAULT 0"); } catch (Throwable ignored) {}
            try { db.execSQL("ALTER TABLE trips ADD COLUMN tag TEXT DEFAULT ''"); } catch (Throwable ignored) {}
            try { db.execSQL("ALTER TABLE trips ADD COLUMN elev_gain REAL DEFAULT 0"); } catch (Throwable ignored) {}
            try { db.execSQL("ALTER TABLE expenses ADD COLUMN photo_path TEXT DEFAULT ''"); } catch (Throwable ignored) {}
        }
        if (oldVersion < 8) {
            try { db.execSQL("ALTER TABLE trips ADD COLUMN peak_hp REAL DEFAULT 0"); } catch (Throwable ignored) {}
            try { db.execSQL("ALTER TABLE trips ADD COLUMN peak_nm REAL DEFAULT 0"); } catch (Throwable ignored) {}
            try { db.execSQL("ALTER TABLE trips ADD COLUMN cold_boosts INTEGER DEFAULT 0"); } catch (Throwable ignored) {}
            try { db.execSQL("ALTER TABLE dtc_history ADD COLUMN freeze_frame TEXT DEFAULT ''"); } catch (Throwable ignored) {}
            try { db.execSQL("ALTER TABLE perf_runs ADD COLUMN meta TEXT DEFAULT ''"); } catch (Throwable ignored) {}
            createV8Tables(db);
        }
        if (oldVersion < 9) {
            // One-time cleanup of false-positive ELM response-echo artifacts from pre-v9 DTC framing bug
            try {
                db.execSQL("DELETE FROM dtc_history WHERE mil_on=0 AND code IN "
                        + "('C0300','C0700','C0105','C010C','C0110','C010B','C010D','P0D1F','P0B9C','P0041','P0047','P0567','P13D0','P13D4','C2741')");
            } catch (Throwable ignored) {}
        }
    }

    private void restorePersistentCarMeta() {
        SharedPreferences sp = ctx.getSharedPreferences(PARK_PREFS, Context.MODE_PRIVATE);
        runningOdoKm = Double.longBitsToDouble(sp.getLong("running_odo_bits", 0L));
        runningOdoSource = sp.getString("running_odo_src", "Est");
    }

    private void persistRunningOdo() {
        ctx.getSharedPreferences(PARK_PREFS, Context.MODE_PRIVATE).edit()
                .putLong("running_odo_bits", Double.doubleToRawLongBits(runningOdoKm))
                .putString("running_odo_src", runningOdoSource)
                .apply();
    }

    public void restoreLastParked(CarTelemetry t) {
        if (t == null) return;
        SharedPreferences sp = ctx.getSharedPreferences(PARK_PREFS, Context.MODE_PRIVATE);
        double lat = Double.longBitsToDouble(sp.getLong("lat", 0L));
        double lon = Double.longBitsToDouble(sp.getLong("lon", 0L));
        long ts = sp.getLong("ts", 0L);
        if (lat != 0.0 || lon != 0.0) {
            t.parkedValid = true;
            t.parkedLat = lat;
            t.parkedLon = lon;
            t.parkedTimeMs = ts;
        }
        t.dpfLastRegenMs = sp.getLong("dpf_last_regen_ms", 0L);
        t.dpfLastRegenOdoKm = Double.longBitsToDouble(sp.getLong("dpf_last_regen_odo_bits", 0L));
        t.dpfRegenCount = sp.getInt("dpf_regen_count", 0);
        t.lastCrankMinVolt = sp.getFloat("crank_min_v", -1f);
        t.lastCrankTs = sp.getLong("crank_ts", 0L);
        if (t.lastCrankMinVolt > 1f) {
            t.crankHealth = t.lastCrankMinVolt >= 10.2f ? "HEALTHY"
                    : (t.lastCrankMinVolt >= 9.5f ? "FAIR" : "WEAK (<9.5V)");
        }
        t.best060Sec = sp.getFloat("best_060", -1f);
        t.best0100Sec = sp.getFloat("best_0100", -1f);
        t.best80120Sec = sp.getFloat("best_80120", -1f);
        t.bestQtrSec = sp.getFloat("best_qtr", -1f);
        t.bestBrakeDistM = sp.getFloat("best_brake", -1f);
        t.lastParkSnapTs = sp.getLong("park_snap_ts", 0L);
    }

    private void persistParked(double lat, double lon, long ts) {
        if (lat == 0.0 && lon == 0.0) return;
        ctx.getSharedPreferences(PARK_PREFS, Context.MODE_PRIVATE).edit()
                .putLong("lat", Double.doubleToRawLongBits(lat))
                .putLong("lon", Double.doubleToRawLongBits(lon))
                .putLong("ts", ts)
                .apply();
    }

    private String lastLogKey = "";
    private long lastLogWallMs = 0L;

    public synchronized void logEvent(String level, String tag, String msg) {
        try {
            String tStr = tag == null ? "SYS" : tag;
            String mStr = msg == null ? "" : msg;
            long now = System.currentTimeMillis();
            boolean noisyTag = "GARAGE".equals(tStr) || "SYNC".equals(tStr) || "RELAY".equals(tStr)
                    || "CALL".equals(tStr) || "SENTRY".equals(tStr) || "BT".equals(tStr) || "BOOT".equals(tStr);
            if (!"TRIP".equals(tStr) && !"FUEL".equals(tStr) && !"PERF".equals(tStr)
                    && !"DTC".equals(tStr) && !"DPF".equals(tStr)) {
                String k = tStr + "|" + mStr;
                long window = noisyTag ? 180_000L : 60_000L;
                if (k.equals(lastLogKey) && Math.abs(now - lastLogWallMs) < window) return;
                try (Cursor dup = getReadableDatabase().rawQuery(
                        "SELECT ts FROM event_logs WHERE tag=? AND msg=? ORDER BY id DESC LIMIT 1",
                        new String[]{tStr, mStr})) {
                    if (dup.moveToFirst() && Math.abs(now - dup.getLong(0)) < window) {
                        lastLogKey = k;
                        lastLogWallMs = dup.getLong(0);
                        return;
                    }
                } catch (Throwable ignored) {}
                lastLogKey = k;
                lastLogWallMs = now;
            }
            SQLiteDatabase db = getWritableDatabase();
            ContentValues cv = new ContentValues();
            cv.put("ts", now);
            cv.put("level", level == null ? "INFO" : level);
            cv.put("tag", tStr);
            cv.put("msg", mStr);
            db.insert("event_logs", null, cv);
            db.execSQL("DELETE FROM event_logs WHERE id NOT IN (SELECT id FROM event_logs ORDER BY id DESC LIMIT 1500)");
        } catch (Throwable ignored) {}
    }

    private void finalizeOrphanTrips() {
        try {
            long now = System.currentTimeMillis();
            SQLiteDatabase db = getWritableDatabase();
            db.execSQL("UPDATE trips SET active=0, "
                    + "updated_ms=CASE WHEN ? > COALESCE(updated_ms,0) THEN ? "
                    + "ELSE MAX(COALESCE(updated_ms,0), COALESCE(NULLIF(end_ms,0), NULLIF(start_ms,0), 1)) END "
                    + "WHERE active=1", new Object[]{now, now});
            db.execSQL("UPDATE dpf_regens SET status='INTERRUPTED', "
                    + "updated_ms=MAX(COALESCE(updated_ms,0), COALESCE(NULLIF(end_ts,0), NULLIF(start_ts,0), ?)) "
                    + "WHERE status='ACTIVE'", new Object[]{now});
        } catch (Throwable ignored) {}
    }

    public static boolean isValidCoord(double lat, double lon) {
        return !Double.isNaN(lat) && !Double.isNaN(lon)
                && Math.abs(lat) <= 90.0 && Math.abs(lon) <= 180.0
                && (Math.abs(lat) > 0.0001 || Math.abs(lon) > 0.0001);
    }

    private static boolean isPlausibleStep(double lat1, double lon1, long ts1, double lat2, double lon2, long ts2) {
        if (!isValidCoord(lat1, lon1) || !isValidCoord(lat2, lon2)) return false;
        double dtSec = ts2 > ts1 ? Math.max(0.5, (ts2 - ts1) / 1000.0) : 1.0;
        double distM = haversineMeters(lat1, lon1, lat2, lon2);
        return distM <= Math.max(250.0, dtSec * 70.0);
    }

    private void repairLegacyTripsAndSpamLogs() {
        try {
            SQLiteDatabase db = getWritableDatabase();
            if (!"done".equals(getKv("migration_v10_recalc", ""))) {
            int prunedLogs = 0;
            try {
                prunedLogs += db.delete("event_logs",
                        "tag='SENTRY' AND msg LIKE 'Car moved >65m while ignition is OFF%'", null);
                prunedLogs += db.delete("event_logs",
                        "tag='RELAY' AND msg LIKE 'Mobile 4G Relay connected:%' AND id NOT IN "
                        + "(SELECT id FROM event_logs WHERE tag='RELAY' ORDER BY id DESC LIMIT 5)", null);
            } catch (Throwable ignored) {}

            int repairedTrips = 0;
            try (Cursor tc = db.rawQuery(
                    "SELECT id, duration_sec, drive_sec, fuel_l, avg_fuel, start_odo_km, end_odo_km "
                    + "FROM trips WHERE active=0 AND distance_km < 0.05 AND (drive_sec >= 20 OR end_odo_km > start_odo_km)",
                    null)) {
                while (tc.moveToNext()) {
                    long tid = tc.getLong(0);
                    long durSec = tc.getLong(1);
                    double fuelL = tc.getDouble(3);
                    double oldAvgFuel = tc.getDouble(4);
                    double sOdo = tc.getDouble(5);
                    double eOdo = tc.getDouble(6);

                    double recKm = 0.0;
                    double pLat = 0.0, pLon = 0.0;
                    long pTs = 0L;
                    boolean hasPt = false;
                    try (Cursor pc = db.rawQuery(
                            "SELECT lat, lon, ts, speed FROM points WHERE trip_id=? ORDER BY ts ASC",
                            new String[]{String.valueOf(tid)})) {
                        while (pc.moveToNext()) {
                            double lat = pc.getDouble(0);
                            double lon = pc.getDouble(1);
                            long ts = pc.getLong(2);
                            float spd = pc.getFloat(3);
                            if (lat == 0.0 && lon == 0.0) continue;
                            if (!hasPt) {
                                pLat = lat; pLon = lon; pTs = ts; hasPt = true;
                                continue;
                            }
                            long dtMs = Math.max(500L, ts - pTs);
                            double dMeters = haversineMeters(pLat, pLon, lat, lon);
                            double maxPlausible = Math.max(120.0, (dtMs / 1000.0) * 90.0);
                            if (dMeters >= 3.0 && dMeters <= maxPlausible) {
                                recKm += dMeters / 1000.0;
                            } else if (dMeters > maxPlausible && spd >= 2.0f && dtMs <= 30_000L) {
                                recKm += spd * (dtMs / 3600000.0);
                            }
                            pLat = lat; pLon = lon; pTs = ts;
                        }
                    }
                    double odoDelta = (sOdo > 0.0 && eOdo > sOdo && (eOdo - sOdo) <= 500.0) ? (eOdo - sOdo) : 0.0;
                    if (recKm < 0.05 && odoDelta >= 0.2) recKm = odoDelta;
                    if (recKm >= 0.05) {
                        double hrs = durSec / 3600.0;
                        float avgSpd = hrs > 0.0005 ? (float) (recKm / hrs) : 0f;
                        double newAvgFuel = oldAvgFuel;
                        if (fuelL > 0.0 && recKm >= 0.1) {
                            newAvgFuel = Math.min(45.0, (fuelL / recKm) * 100.0);
                        }
                        ContentValues ucv = new ContentValues();
                        ucv.put("distance_km", recKm);
                        ucv.put("avg_speed", avgSpd);
                        ucv.put("avg_fuel", newAvgFuel);
                        db.update("trips", ucv, "id=?", new String[]{String.valueOf(tid)});
                        repairedTrips++;
                    }
                }
            }
            if (repairedTrips > 0) {
                // Rewind Firebase trip cursor so repaired trips overwrite stale 0.00 km cloud docs
                ctx.getSharedPreferences("passatb7_headunit_firebase", Context.MODE_PRIVATE).edit()
                        .putLong("max_trip_id", 0L).apply();
            }
            putKv("migration_v10_recalc", "done");
            if (repairedTrips > 0 || prunedLogs > 0) {
                logEvent("INFO", "SYS", String.format(java.util.Locale.US,
                        "DB maintenance: repaired %d historical 0.00km trips, pruned %d spam logs",
                        repairedTrips, prunedLogs));
            }
            }
            repairLegacyGpsJumps(db);
            repairLegacyOutliersAndClock(db);
            repairDedupeV13(db);
            repairUnsyncedTripsV14(db);
            repairSyncAndDedupeV15(db);
        } catch (Throwable ignored) {}
    }

    /** v3.4.2 one-time repair: ensures trips finalized as orphans (updated_ms=0) or blocked by v3.4.0 rules/cursor upload cleanly. */
    private void repairUnsyncedTripsV14(SQLiteDatabase db) {
        try {
            if ("done".equals(getKv("migration_v14_trip_resync", ""))) return;
            long now = System.currentTimeMillis();
            long bumpTs = Math.max(now, 1796370000000L);
            db.execSQL("UPDATE trips SET updated_ms=? "
                    + "WHERE active=0 AND COALESCE(odo_source,'') != 'Import' AND id < 20000000 "
                    + "AND (COALESCE(updated_ms,0)=0 OR (COALESCE(cloud_doc_id,'')='' AND start_ms >= 1796242500000)) "
                    + "AND (distance_km >= 0.05 OR drive_sec >= 15 OR end_odo_km > start_odo_km + 0.05)",
                    new Object[]{bumpTs});
            ctx.getSharedPreferences("passatb7_headunit_firebase", Context.MODE_PRIVATE).edit()
                    .putLong("last_push_trip_ms", Math.min(
                            ctx.getSharedPreferences("passatb7_headunit_firebase", Context.MODE_PRIVATE).getLong("last_push_trip_ms", 0L),
                            1796242500000L))
                    .apply();
            putKv("migration_v14_trip_resync", "done");
        } catch (Throwable ignored) {}
    }

    /** v3.5.0 one-time repair: fixes SQLite expression affinity duplicates in refuels/expenses and resets recent/unsynced trip cursors. */
    private void repairSyncAndDedupeV15(SQLiteDatabase db) {
        try {
            if ("done".equals(getKv("migration_v15_affinity_repair", ""))) return;
            try {
                db.execSQL("DELETE FROM refuels WHERE id NOT IN ("
                        + "SELECT MIN(id) FROM refuels GROUP BY CAST(ts/60000 AS INTEGER), CAST(ROUND(liters*100) AS INTEGER))");
            } catch (Throwable ignored) {}
            try {
                db.execSQL("DELETE FROM expenses WHERE id NOT IN ("
                        + "SELECT MIN(id) FROM expenses GROUP BY CAST(ts/60000 AS INTEGER), LOWER(TRIM(title)))");
            } catch (Throwable ignored) {}
            long baseTs = Math.max(System.currentTimeMillis(), 1796412000000L);
            try {
                db.execSQL("UPDATE trips SET cloud_doc_id='', updated_ms=? + id "
                        + "WHERE active=0 AND COALESCE(odo_source,'') != 'Import' AND id < 20000000 "
                        + "AND (COALESCE(updated_ms,0)=0 OR COALESCE(cloud_doc_id,'')='' OR start_ms >= 1796166000000) "
                        + "AND (distance_km >= 0.05 OR drive_sec >= 15 OR end_odo_km > start_odo_km + 0.05)",
                        new Object[]{baseTs});
            } catch (Throwable ignored) {}
            ctx.getSharedPreferences("passatb7_headunit_firebase", Context.MODE_PRIVATE).edit()
                    .putLong("last_push_trip_ms", 0L)
                    .putLong("last_push_trip_id", 0L)
                    .putLong("last_push_ref_ms", 0L)
                    .putLong("last_push_exp_ms", 0L)
                    .putLong("last_push_dpf_ms", 0L)
                    .apply();
            putKv("migration_v15_affinity_repair", "done");
        } catch (Throwable ignored) {}
    }

    /** v3.2.3 one-time SQLite dedupe: separates Import trips from trips sequence, drops <0.05km ghosts,
     *  removes phantom P0Cxx-P0Fxx DTCs, deduplicates expenses/refuels, and prunes spam event logs. */
    private void repairDedupeV13(SQLiteDatabase db) {
        try {
            if ("done".equals(getKv("migration_v13_dedupe", ""))) return;
            // Preserve any existing Import trips in kv_store before cleaning them out of SQLite trips
            if (TextUtils.isEmpty(getKv("cloud_hist_trips_json", ""))) {
                JSONArray histOut = new JSONArray();
                try (Cursor hc = db.rawQuery(
                        "SELECT id,start_ms,end_ms,distance_km,max_speed,avg_speed,duration_sec,drive_sec,idle_sec,"
                                + "avg_fuel,drive_fuel_l,idle_fuel_l,fuel_l,start_odo_km,end_odo_km,odo_source "
                                + "FROM trips WHERE odo_source='Import' OR id >= 20000000 ORDER BY start_ms DESC", null)) {
                    while (hc.moveToNext()) {
                        JSONObject o = new JSONObject();
                        o.put("id", hc.getLong(0)); o.put("startMs", hc.getLong(1)); o.put("endMs", hc.getLong(2));
                        o.put("distanceKm", hc.getDouble(3)); o.put("maxSpeed", hc.getFloat(4));
                        o.put("avgSpeed", hc.getFloat(5)); o.put("durationSec", hc.getLong(6));
                        o.put("driveSec", hc.getLong(7)); o.put("idleSec", hc.getLong(8));
                        o.put("avgFuel", hc.getFloat(9)); o.put("driveFuelL", hc.getDouble(10));
                        o.put("idleFuelL", hc.getDouble(11)); o.put("fuelLiters", hc.getDouble(12));
                        o.put("startOdoKm", hc.getDouble(13)); o.put("endOdoKm", hc.getDouble(14));
                        o.put("odoSource", "Import"); o.put("active", false);
                        histOut.put(o);
                    }
                } catch (Throwable ignored) {}
                if (histOut.length() > 0) putKv("cloud_hist_trips_json", histOut.toString());
            }
            try { db.delete("trips", "odo_source='Import' OR id >= 20000000", null); } catch (Throwable ignored) {}
            try { db.delete("trips", "active=0 AND distance_km < 0.05", null); } catch (Throwable ignored) {}
            try {
                db.delete("dtc_history",
                        "SUBSTR(UPPER(code),1,3) IN ('P0C','P0D','P0E','P0F')", null);
            } catch (Throwable ignored) {}
            try {
                db.execSQL("DELETE FROM expenses WHERE id NOT IN ("
                        + "SELECT MIN(id) FROM expenses GROUP BY CAST(ts/60000 AS INTEGER), LOWER(TRIM(title)))");
            } catch (Throwable ignored) {}
            try {
                db.execSQL("DELETE FROM refuels WHERE id NOT IN ("
                        + "SELECT MIN(id) FROM refuels GROUP BY CAST(ts/60000 AS INTEGER), ROUND(liters*100))");
            } catch (Throwable ignored) {}
            try {
                db.delete("event_logs",
                        "tag='GARAGE' AND msg LIKE 'Updated Vehicle Profile%' AND id NOT IN "
                        + "(SELECT id FROM event_logs WHERE tag='GARAGE' AND msg LIKE 'Updated Vehicle Profile%' ORDER BY id DESC LIMIT 1)",
                        null);
                db.delete("event_logs",
                        "tag='SYNC' AND msg LIKE 'Phone synced offline logs%' AND id NOT IN "
                        + "(SELECT id FROM event_logs WHERE tag='SYNC' AND msg LIKE 'Phone synced offline logs%' ORDER BY id DESC LIMIT 3)",
                        null);
                db.delete("event_logs",
                        "tag='RELAY' AND msg LIKE 'Mobile 4G Relay connected:%' AND id NOT IN "
                        + "(SELECT id FROM event_logs WHERE tag='RELAY' AND msg LIKE 'Mobile 4G Relay connected:%' ORDER BY id DESC LIMIT 3)",
                        null);
                db.delete("event_logs",
                        "tag='SENTRY' AND msg LIKE 'Car moved >65m%' AND id NOT IN "
                        + "(SELECT id FROM event_logs WHERE tag='SENTRY' AND msg LIKE 'Car moved >65m%' ORDER BY id DESC LIMIT 2)",
                        null);
                java.util.HashMap<String, Long> seenLogTs = new java.util.HashMap<>();
                java.util.ArrayList<String> delIds = new java.util.ArrayList<>();
                try (Cursor lc = db.rawQuery("SELECT id, ts, tag, msg FROM event_logs ORDER BY id DESC", null)) {
                    while (lc.moveToNext()) {
                        long lid = lc.getLong(0);
                        long lts = lc.getLong(1);
                        String lk = (lc.getString(2) == null ? "" : lc.getString(2)) + "|"
                                + (lc.getString(3) == null ? "" : lc.getString(3));
                        Long prevTs = seenLogTs.get(lk);
                        if (prevTs != null && Math.abs(prevTs - lts) < 60_000L) {
                            delIds.add(String.valueOf(lid));
                        } else {
                            seenLogTs.put(lk, lts);
                        }
                    }
                }
                for (int i = 0; i < delIds.size(); i += 100) {
                    int end = Math.min(delIds.size(), i + 100);
                    StringBuilder ph = new StringBuilder();
                    String[] args = new String[end - i];
                    for (int j = i; j < end; j++) {
                        if (j > i) ph.append(',');
                        ph.append('?');
                        args[j - i] = delIds.get(j);
                    }
                    db.delete("event_logs", "id IN (" + ph + ")", args);
                }
            } catch (Throwable ignored) {}
            putKv("migration_v13_dedupe", "done");
        } catch (Throwable ignored) {}
    }

    /** Cleans v3.2.2 legacy 0km ghosts, fuel >45L/100 outliers, pre-NTP boot timestamps, and phantom DTCs. */
    private void repairLegacyOutliersAndClock(SQLiteDatabase db) {
        try {
            if ("done".equals(getKv("migration_v12_clean", ""))) return;
            int ghosts = 0, fixedFuel = 0, fixedClk = 0, purgedDtcs = 0;
            try {
                ghosts = db.delete("trips", "active=0 AND distance_km < 0.03 AND drive_sec < 15", null);
            } catch (Throwable ignored) {}
            try {
                purgedDtcs = db.delete("dtc_history",
                        "mil_on=0 AND code IN ('P0D1B','P0D6C','P0CF0','C0300','C0700','C0105','C010C','C0110','P0D1F','P0B9C','P0041','P0047','P0567','P13D0','P13D4','C2741')",
                        null);
            } catch (Throwable ignored) {}
            try (Cursor c = db.rawQuery(
                    "SELECT id, start_ms, end_ms, duration_sec, distance_km, fuel_l, avg_fuel, drive_sec, idle_sec FROM trips WHERE active=0",
                    null)) {
                while (c.moveToNext()) {
                    long tid = c.getLong(0);
                    long sm = c.getLong(1), em = c.getLong(2), dur = c.getLong(3);
                    double dist = c.getDouble(4), fuelL = c.getDouble(5), avgF = c.getDouble(6);
                    long drvS = c.getLong(7), idlS = c.getLong(8);
                    ContentValues cv = new ContentValues();
                    if (em > sm + 86_400_000L && dur > 0 && dur < 86_400L) {
                        cv.put("start_ms", em - dur * 1000L);
                        fixedClk++;
                    }
                    double maxPlausibleFuel = Math.max(2.0, dist * 0.45 + (idlS / 3600.0) * 1.5);
                    if (avgF > 45.0 || fuelL > maxPlausibleFuel) {
                        double estFuel = Math.min(maxPlausibleFuel, (dist * 0.075) + (idlS / 3600.0) * 0.8);
                        double estAvg = dist >= 0.1 ? Math.min(45.0, (estFuel / dist) * 100.0) : 0.0;
                        cv.put("fuel_l", estFuel);
                        cv.put("drive_fuel_l", Math.max(0.0, estFuel - (idlS / 3600.0) * 0.8));
                        cv.put("idle_fuel_l", Math.min(estFuel, (idlS / 3600.0) * 0.8));
                        cv.put("avg_fuel", estAvg);
                        fixedFuel++;
                    }
                    if (cv.size() > 0) {
                        db.update("trips", cv, "id=?", new String[]{String.valueOf(tid)});
                    }
                }
            }
            if (ghosts > 0 || fixedFuel > 0 || fixedClk > 0) {
                ctx.getSharedPreferences("passatb7_headunit_firebase", Context.MODE_PRIVATE).edit()
                        .putLong("max_trip_id", 0L).apply();
            }
            putKv("migration_v12_clean", "done");
            if (ghosts > 0 || fixedFuel > 0 || fixedClk > 0 || purgedDtcs > 0) {
                logEvent("INFO", "SYS", String.format(java.util.Locale.US,
                        "DB v12 cleanup: -%d ghost trips, %d fuel outliers fixed, %d clock-reset trips repaired, -%d phantom DTCs",
                        ghosts, fixedFuel, fixedClk, purgedDtcs));
            }
        } catch (Throwable ignored) {}
    }

    /** Strips impossible GPS spike points from stored trips and rewinds cloud sync if cleaned. */
    private void repairLegacyGpsJumps(SQLiteDatabase db) {
        try {
            if ("done".equals(getKv("migration_v11_gps_clean", ""))) return;
            int tripsCleaned = 0;
            int pointsRemoved = 0;
            try (Cursor tc = db.rawQuery(
                    "SELECT id, duration_sec, fuel_l, distance_km FROM trips WHERE active=0", null)) {
                while (tc.moveToNext()) {
                    long tid = tc.getLong(0);
                    long durSec = tc.getLong(1);
                    double fuelL = tc.getDouble(2);
                    double oldDistKm = tc.getDouble(3);

                    List<Long> allIds = new ArrayList<>();
                    List<Long> allTs = new ArrayList<>();
                    List<Double> allLat = new ArrayList<>();
                    List<Double> allLon = new ArrayList<>();
                    List<Float> allSpd = new ArrayList<>();
                    try (Cursor pc = db.rawQuery(
                            "SELECT id, ts, lat, lon, speed FROM points WHERE trip_id=? ORDER BY ts ASC",
                            new String[]{String.valueOf(tid)})) {
                        while (pc.moveToNext()) {
                            allIds.add(pc.getLong(0));
                            allTs.add(pc.getLong(1));
                            allLat.add(pc.getDouble(2));
                            allLon.add(pc.getDouble(3));
                            allSpd.add(pc.getFloat(4));
                        }
                    }
                    if (allIds.isEmpty()) continue;

                    List<Long> badIds = new ArrayList<>();
                    List<Integer> keptIdx = new ArrayList<>();
                    for (int i = 0; i < allIds.size(); i++) {
                        double lat = allLat.get(i), lon = allLon.get(i);
                        long ts = allTs.get(i);
                        if (!isValidCoord(lat, lon)) {
                            badIds.add(allIds.get(i));
                            continue;
                        }
                        if (keptIdx.isEmpty()) {
                            // Ensure the very first point isn't a single-point jump far from the next 2 points
                            if (allIds.size() >= 3 && isValidCoord(allLat.get(1), allLon.get(1))
                                    && isValidCoord(allLat.get(2), allLon.get(2))
                                    && !isPlausibleStep(lat, lon, ts, allLat.get(1), allLon.get(1), allTs.get(1))
                                    && isPlausibleStep(allLat.get(1), allLon.get(1), allTs.get(1), allLat.get(2), allLon.get(2), allTs.get(2))) {
                                badIds.add(allIds.get(i));
                                continue;
                            }
                            keptIdx.add(i);
                            continue;
                        }
                        int prev = keptIdx.get(keptIdx.size() - 1);
                        if (isPlausibleStep(allLat.get(prev), allLon.get(prev), allTs.get(prev), lat, lon, ts)) {
                            keptIdx.add(i);
                        } else {
                            // Check if next point confirms a real relocation after a long tunnel/gap; otherwise outlier
                            boolean confirmedNext = (i + 1 < allIds.size())
                                    && (allTs.get(i) - allTs.get(prev)) >= 20_000L
                                    && isPlausibleStep(lat, lon, ts, allLat.get(i + 1), allLon.get(i + 1), allTs.get(i + 1));
                            if (confirmedNext) {
                                keptIdx.add(i);
                            } else {
                                badIds.add(allIds.get(i));
                            }
                        }
                    }

                    if (!badIds.isEmpty()) {
                        db.beginTransaction();
                        try {
                            for (Long bid : badIds) {
                                db.delete("points", "id=?", new String[]{String.valueOf(bid)});
                            }
                            if (!keptIdx.isEmpty()) {
                                double recKm = 0.0;
                                for (int k = 1; k < keptIdx.size(); k++) {
                                    int pIdx = keptIdx.get(k - 1), cIdx = keptIdx.get(k);
                                    double dM = haversineMeters(allLat.get(pIdx), allLon.get(pIdx), allLat.get(cIdx), allLon.get(cIdx));
                                    double dtS = Math.max(0.5, (allTs.get(cIdx) - allTs.get(pIdx)) / 1000.0);
                                    if (dM >= 3.0 && dM <= Math.max(250.0, dtS * 70.0)) recKm += dM / 1000.0;
                                }
                                int fIdx = keptIdx.get(0), lIdx = keptIdx.get(keptIdx.size() - 1);
                                ContentValues ucv = new ContentValues();
                                ucv.put("start_lat", allLat.get(fIdx));
                                ucv.put("start_lon", allLon.get(fIdx));
                                ucv.put("end_lat", allLat.get(lIdx));
                                ucv.put("end_lon", allLon.get(lIdx));
                                if (oldDistKm > recKm + 2.0 && recKm >= 0.05) {
                                    ucv.put("distance_km", recKm);
                                    double hrs = durSec / 3600.0;
                                    if (hrs > 0.0005) ucv.put("avg_speed", (float) (recKm / hrs));
                                    if (fuelL > 0.0 && recKm >= 0.1) ucv.put("avg_fuel", Math.min(45.0, (fuelL / recKm) * 100.0));
                                }
                                db.update("trips", ucv, "id=?", new String[]{String.valueOf(tid)});
                            }
                            db.setTransactionSuccessful();
                            tripsCleaned++;
                            pointsRemoved += badIds.size();
                        } finally {
                            db.endTransaction();
                        }
                    }
                }
            }
            if (tripsCleaned > 0) {
                ctx.getSharedPreferences("passatb7_headunit_firebase", Context.MODE_PRIVATE).edit()
                        .putLong("max_trip_id", 0L).apply();
                logEvent("INFO", "GPS", String.format(java.util.Locale.US,
                        "Cleaned %d GPS spike points across %d historical trips", pointsRemoved, tripsCleaned));
            }
            putKv("migration_v11_gps_clean", "done");
        } catch (Throwable ignored) {}
    }

    private double resolveLiveOdometer(CarTelemetry t) {
        if (t != null) {
            if (t.obdOdoKm > runningOdoKm) {
                runningOdoKm = t.obdOdoKm;
                runningOdoSource = "OBD";
            }
            if (t.canTotalMileageKm > runningOdoKm) {
                runningOdoKm = t.canTotalMileageKm;
                runningOdoSource = "CAN";
            }
        }
        return runningOdoKm;
    }

    private boolean isClockSane(long nowMs) {
        long lastKnown = ctx.getSharedPreferences(PARK_PREFS, Context.MODE_PRIVATE).getLong("last_sane_wall_ms", 0L);
        long floor = Math.max(MIN_SANE_EPOCH_MS, lastKnown - 7L * 86_400_000L);
        if (nowMs >= floor) {
            if (nowMs > lastKnown + 60_000L) {
                ctx.getSharedPreferences(PARK_PREFS, Context.MODE_PRIVATE).edit()
                        .putLong("last_sane_wall_ms", nowMs).apply();
            }
            return true;
        }
        return false;
    }

    public synchronized void startNewTrip(CarTelemetry t) {
        if (activeTripId >= 0) finishActiveTrip(t);
        long now = System.currentTimeMillis();
        activeStartedPreSync = !isClockSane(now);
        double startOdo = resolveLiveOdometer(t);
        if (startOdo <= 0.0) {
            GarageSummary g = getGarageSummary(t);
            if (g.latestOdometerKm > 0.0) {
                runningOdoKm = g.latestOdometerKm;
                runningOdoSource = "Est";
                startOdo = runningOdoKm;
            }
        }
        activeStartOdoKm = startOdo;
        activeEndOdoKm = startOdo;
        activeOdoSource = runningOdoSource;

        ContentValues cv = new ContentValues();
        cv.put("start_ms", now); cv.put("end_ms", now);
        cv.put("distance_km", 0.0); cv.put("max_speed", 0.0); cv.put("avg_speed", 0.0);
        cv.put("duration_sec", 0); cv.put("drive_sec", 0); cv.put("idle_sec", 0);
        cv.put("max_rpm", 0); cv.put("max_coolant", -999.0);
        cv.put("min_volt", 0.0); cv.put("max_volt", 0.0);
        cv.put("avg_fuel", 0.0); cv.put("drive_fuel_l", 0.0); cv.put("idle_fuel_l", 0.0); cv.put("fuel_l", 0.0);
        cv.put("driving_score", 100); cv.put("hard_brakes", 0); cv.put("hard_accels", 0);
        cv.put("max_boost_kpa", 0.0);
        cv.put("start_lat", t != null ? t.lat : 0.0); cv.put("start_lon", t != null ? t.lon : 0.0);
        cv.put("end_lat", t != null ? t.lat : 0.0); cv.put("end_lon", t != null ? t.lon : 0.0);
        cv.put("start_odo_km", activeStartOdoKm); cv.put("end_odo_km", activeEndOdoKm);
        cv.put("odo_source", activeOdoSource);
        cv.put("active", 1);
        activeTripId = getWritableDatabase().insert("trips", null, cv);
        activeStartMs = now;
        lastTickMs = now;
        lastMovedMs = now;
        activeDurationMs = 0L;
        activeDriveMs = 0L;
        activeIdleMs = 0L;
        activeDistanceKm = 0.0;
        activeDriveFuelL = 0.0;
        activeIdleFuelL = 0.0;
        prevSampleSpeedKmh = -1f;
        activeHardBrakes = 0;
        activeHardAccels = 0;
        activeColdRevMs = 0L;
        startZoneName = t != null ? t.activeGeofence : "";
        endZoneName = startZoneName;
        prevGpsAlt = (t != null && t.altitude != 0.0) ? t.altitude : Double.NaN;
        activeElevGainM = 0.0;
        prevIdleRpm = -1;
        prevColdRailBar = -1f;
        coldJitterSum = 0f;
        coldRailRippleSum = 0f;
        coldIdleSamples = 0;
        activePeakHp = 0f;
        activePeakNm = 0f;
        activeColdBoosts = 0;
        turboLeakStreak = 0;
        if (t != null) t.coldBoostCount = 0;
        activeMaxSpeed = 0f;
        activeMaxRpm = 0;
        activeMaxCoolant = -999f;
        activeMinVolt = 99f;
        activeMaxVolt = 0f;
        activeMaxBoostKpa = 0f;
        fuelSum = 0.0;
        fuelSamples = 0;
        hasLastGps = t != null && isValidCoord(t.lat, t.lon);
        lastGpsLat = hasLastGps ? t.lat : 0.0;
        lastGpsLon = hasLastGps ? t.lon : 0.0;
        lastGpsFixMs = hasLastGps ? now : 0L;
        gpsJumpStreak = 0;
        lastPointSavedMs = 0L;
        lastPointLat = 0.0;
        lastPointLon = 0.0;
        activeCustomTag = "";
        logEvent("INFO", "TRIP", String.format("Started offline trip #%d (Odo %.0f km %s)",
                activeTripId, activeStartOdoKm, activeOdoSource));
    }

    public synchronized void finishActiveTrip(CarTelemetry t) {
        if (activeRegenId >= 0) {
            finalizeRegenRow(t, "INTERRUPTED", "Engine stopped before regen completed");
        }
        if (activeTripId < 0) return;
        flushActiveRow(t, false);
        persistRunningOdo();
        long endedId = activeTripId;
        try {
            ContentValues ucv = new ContentValues();
            ucv.put("updated_ms", System.currentTimeMillis());
            getWritableDatabase().update("trips", ucv, "id=?", new String[]{String.valueOf(endedId)});
        } catch (Throwable ignored) {}
        // Drop trivial 0.00 km driveway ignition-on ghost trips
        if (activeDistanceKm < 0.05 && activeDriveMs < 15_000L && activeEndOdoKm <= activeStartOdoKm + 0.05) {
            try {
                SQLiteDatabase db = getWritableDatabase();
                db.delete("points", "trip_id=?", new String[]{String.valueOf(endedId)});
                db.delete("trips", "id=?", new String[]{String.valueOf(endedId)});
            } catch (Throwable ignored) {}
            activeTripId = -1L;
            return;
        }
        if (t != null && (t.lat != 0.0 || t.lon != 0.0)) {
            t.parkedValid = true;
            t.parkedLat = t.lat;
            t.parkedLon = t.lon;
            t.parkedTimeMs = System.currentTimeMillis();
            persistParked(t.lat, t.lon, t.parkedTimeMs);
        }
        activeTripId = -1L;
        activeCustomTag = "";
        persistTireTotalsNow();
        // Keep SQLite points table bounded: prune raw GPS points older than 180 days from completed trips
        try {
            long cutoffMs = System.currentTimeMillis() - 180L * 86400_000L;
            getWritableDatabase().delete("points", "ts < ? AND trip_id != ?",
                    new String[]{String.valueOf(cutoffMs), String.valueOf(endedId)});
        } catch (Throwable ignored) {}
        EventCallbacks cb = eventCallbacks;
        if (cb != null) {
            try { cb.onRequestParkSnap(t); } catch (Throwable ignored) {}
        }
        logEvent("INFO", "TRIP", String.format("Finished trip #%d: %.2f km, Odo %.0f->%.0f km, max %.0f km/h",
                endedId, activeDistanceKm, activeStartOdoKm, activeEndOdoKm, activeMaxSpeed));
        FirebaseCloudClient.requestCloudSyncSoon(ctx, t, this);
    }

    private void checkAutoRefuelDelta(CarTelemetry t, float spd, long now) {
        if (t == null) return;
        float tankL = t.calibratedTankLiters();
        if (tankL < 0f || tankL > t.tankCapacityL + 2f) return;
        if (spd >= 2.0f || t.effectiveRpm() > 0) {
            refuelBaselineL = tankL;
            refuelStableSinceMs = 0L;
            refuelCandidateL = -1f;
            return;
        }
        if (refuelBaselineL < 0f) {
            refuelBaselineL = tankL;
            return;
        }
        float delta = tankL - refuelBaselineL;
        if (delta >= 6.0f && (now - lastAutoRefuelMs) > 300_000L) {
            if (refuelCandidateL < 0f || Math.abs(tankL - refuelCandidateL) > 1.5f) {
                refuelCandidateL = tankL;
                refuelStableSinceMs = now;
            } else if ((now - refuelStableSinceMs) >= 10_000L) {
                if (!existsRow(getReadableDatabase(), "refuels", "ts > CAST(? AS INTEGER)", new String[]{String.valueOf(now - 1_800_000L)})) {
                    double odo = Math.max(resolveLiveOdometer(t), runningOdoKm);
                    boolean fullTank = tankL >= (t.tankCapacityL * 0.90f);
                    double ppl = t.defaultFuelPrice > 0.2 ? t.defaultFuelPrice : 2.45;
                    addRefuelAt(now, odo, delta, ppl, delta * ppl, fullTank, "Diesel", "Auto-Detected",
                            String.format(java.util.Locale.US, "Tank %.1fL -> %.1fL", refuelBaselineL, tankL));
                }
                lastAutoRefuelMs = now;
                refuelBaselineL = tankL;
                refuelStableSinceMs = 0L;
                refuelCandidateL = -1f;
            }
        } else if (delta < 1.0f) {
            refuelBaselineL = tankL;
            refuelStableSinceMs = 0L;
            refuelCandidateL = -1f;
        }
    }

    public synchronized void onTelemetrySample(CarTelemetry t, boolean hasNewGpsFix) {
        long now = System.currentTimeMillis();
        float spd = t.effectiveSpeedKmh();
        checkAutoRefuelDelta(t, spd, now);
        boolean gpsMovedFar = hasNewGpsFix && hasLastGps && (t.lat != 0.0 || t.lon != 0.0)
                && haversineMeters(lastGpsLat, lastGpsLon, t.lat, t.lon) >= 15.0;

        if (activeTripId < 0) {
            if (spd >= 2.0f || t.effectiveRpm() > 350 || gpsMovedFar) {
                startNewTrip(t);
            } else {
                if (hasNewGpsFix && (t.lat != 0.0 || t.lon != 0.0)) {
                    lastGpsLat = t.lat;
                    lastGpsLon = t.lon;
                    hasLastGps = true;
                }
                return;
            }
        }
        if (activeStartedPreSync && isClockSane(now) && now > activeStartMs + 86_400_000L) {
            long correctedStart = now - activeDurationMs;
            activeStartMs = correctedStart;
            lastTickMs = now - 1000L;
            lastMovedMs = now;
            activeStartedPreSync = false;
            try {
                ContentValues cvClk = new ContentValues();
                cvClk.put("start_ms", correctedStart);
                getWritableDatabase().update("trips", cvClk, "id=?", new String[]{String.valueOf(activeTripId)});
                logEvent("INFO", "CLOCK", "NTP synced mid-trip; corrected start_ms for trip #" + activeTripId);
            } catch (Throwable ignored) {}
        }
        long dt = Math.max(0L, Math.min(10000L, now - lastTickMs));
        lastTickMs = now;
        activeDurationMs += dt;
        boolean movingNow = spd >= 1.5f;
        if (movingNow) {
            activeDriveMs += dt;
            lastMovedMs = now;
        } else {
            activeIdleMs += dt;
        }

        // Integrate actual fuel burn in liters separately for Driving vs Idling
        float rateLh = t.computeInstantLitersPerHour();
        if (rateLh > 0f && dt > 0L) {
            double dFuelL = (rateLh * (dt / 3600000.0));
            if (movingNow) activeDriveFuelL += dFuelL;
            else activeIdleFuelL += dFuelL;
        }

        // Eco & Safety Driving Score dynamics (Hard Braking / Hard Accel / Cold Revving) + Event Pin Tagging
        if (prevSampleSpeedKmh >= 0f && dt >= 500L && dt <= 3500L) {
            double dvPerSec = (spd - prevSampleSpeedKmh) / (dt / 1000.0);
            if (dvPerSec <= -12.0 && prevSampleSpeedKmh >= 15f) {
                activeHardBrakes++;
                pendingPointEvt = "BRAKE";
            } else if (dvPerSec >= 11.0 && spd >= 15f) {
                activeHardAccels++;
                pendingPointEvt = "ACCEL";
            }
        }
        prevSampleSpeedKmh = spd;

        if (spd > activeMaxSpeed && spd < 320f) {
            activeMaxSpeed = spd;
            if (spd >= 50f) pendingPointEvt = "PEAK";
        }
        int rpm = t.effectiveRpm();
        if (rpm > activeMaxRpm) activeMaxRpm = rpm;
        float cool = t.effectiveCoolantC();
        if (cool > -100f && cool > activeMaxCoolant) activeMaxCoolant = cool;
        if (cool > -40f && cool < 65f && rpm > 2400) activeColdRevMs += dt;
        float volt = t.effectiveVoltage();

        // Starter Cranking Health & Alternator Check
        if (volt > 4f) {
            if (rpm <= 200 && volt < lowestDipV && volt < 12.1f) lowestDipV = volt;
            if (prevCrankRpm <= 200 && rpm >= 350) {
                float dip = Math.min(lowestDipV, volt);
                if (dip > 4f && dip < 11.8f) {
                    t.lastCrankMinVolt = dip;
                    t.lastCrankTs = now;
                    t.crankHealth = dip >= 10.2f ? "HEALTHY" : (dip >= 9.5f ? "FAIR" : "WEAK (<9.5V)");
                    ctx.getSharedPreferences(PARK_PREFS, Context.MODE_PRIVATE).edit()
                            .putFloat("crank_min_v", dip).putLong("crank_ts", now).apply();
                    float amb = t.obdAmbientTempC > -100f ? t.obdAmbientTempC : (float) parseDoubleSafe(t.canOutTemp == null ? "" : t.canOutTemp.replaceAll("[^0-9.-]", ""), 15.0);
                    recordCrankForBemSoh(dip, t.crankDurationMs, amb, t);
                    logEvent(dip < 9.5f ? "WARN" : "INFO", "BATT", String.format("Starter crank dip: %.1f V (%s)", dip, t.crankHealth));
                }
                lowestDipV = 99f;
            }
            if (rpm >= 600) {
                altVoltRing[altVoltIdx % altVoltRing.length] = volt;
                altVoltIdx++;
                if (altVoltCnt < altVoltRing.length) altVoltCnt++;
                float minA = 99f, maxA = 0f;
                for (int i = 0; i < altVoltCnt; i++) {
                    if (altVoltRing[i] < minA) minA = altVoltRing[i];
                    if (altVoltRing[i] > maxA) maxA = altVoltRing[i];
                }
                t.altRippleV = Math.max(0f, maxA - minA);
                t.altStatus = volt >= 13.7f ? String.format(java.util.Locale.US, "Alt OK (%.1fV · ~%.0fmV)", volt, t.altRippleV * 1000f)
                        : (volt >= 13.1f ? "Smart Alt (" + String.format("%.1fV", volt) + ")" : "LOW CHARGE!");
            } else {
                t.altStatus = String.format("Key ON (%.1fV)", volt);
            }
        }
        prevCrankRpm = rpm;

        // Turbo Cooldown, Safe-to-Boost Oil Guard, Boost-Leak Watchdog & Dyno HP/Nm Estimator
        float dpfT = t.effectiveDpfTempC();
        float boostBar = t.obdMapKpa > 100 ? (t.obdMapKpa - (t.obdBaroKpa > 60 ? t.obdBaroKpa : 101.3f)) / 100f : 0f;
        float effOil = t.obdOilTempC > -40f ? t.obdOilTempC : (cool > -40f ? cool - 6f : -999f);
        t.oilWarmupState = (effOil <= -40f || effOil < 55f) ? "Cold"
                : (effOil < 75f ? "Warming" : "Boost Ready >=75°C");

        if ("Cold".equals(t.oilWarmupState) && (boostBar >= 0.85f || rpm > 2500)) {
            if (now - lastColdBoostTs >= 8000L) {
                lastColdBoostTs = now;
                activeColdBoosts++;
                t.coldBoostCount = activeColdBoosts;
            }
        }
        // Estimated Power (HP) & Torque (Nm) calibrated for 2.0 TDI 130kW CFGC
        if (rpm >= 650 && t.obdConnected) {
            float mafPower = t.obdMafGs > 1.5f ? (t.obdMafGs * 0.94f)
                    : (t.obdLoadPct > 5f ? (t.obdLoadPct / 100f) * 177f * Math.min(1f, rpm / 3800f) : 0f);
            t.estHp = Math.max(0f, Math.min(195f, mafPower));
            t.estNm = rpm > 650 ? Math.max(0f, Math.min(400f, (t.estHp * 7023f) / rpm)) : 0f;
            if (t.estHp > activePeakHp) activePeakHp = t.estHp;
            if (t.estNm > activePeakNm) activePeakNm = t.estNm;
        } else {
            t.estHp = 0f;
            t.estNm = 0f;
        }
        // Turbo Boost-Leak / VNT Watchdog (high throttle + RPM should produce positive boost on 2.0 TDI)
        if (t.obdConnected && t.obdThrottlePct > 65f && rpm >= 1900 && rpm <= 4200 && t.obdMapKpa > 40) {
            float expectedMinBar = Math.min(1.1f, (t.obdLoadPct > 60f ? 0.55f : 0.30f));
            if (boostBar < expectedMinBar) {
                turboLeakStreak++;
                if (turboLeakStreak >= 4) {
                    t.turboHealth = String.format(java.util.Locale.US, "Underboost Risk (%.2fb)", boostBar);
                }
            } else if (boostBar > 1.85f) {
                t.turboHealth = String.format(java.util.Locale.US, "Overboost Spike (%.2fb)", boostBar);
            } else {
                turboLeakStreak = 0;
                t.turboHealth = "OK";
            }
        }
        // Passive DPF Regen Coach
        double dpfSince = (runningOdoKm > 0 || activeEndOdoKm > 0) && t.dpfLastRegenOdoKm > 0
                ? Math.max(activeEndOdoKm, runningOdoKm) - t.dpfLastRegenOdoKm : 0.0;
        if (!t.dpfRegenActive && spd >= 65f && dpfT >= 250f && dpfT < 420f && (dpfSince >= 280.0 || t.dpfEstNextKmLeft >= 0 && t.dpfEstNextKmLeft <= 120.0)) {
            t.dpfPassiveHint = "Passive clean possible: hold >2000 RPM (S4/M4)";
        } else {
            t.dpfPassiveHint = "";
        }

        if (dpfT >= 360f || boostBar >= 0.9f || t.dpfRegenActive) {
            hotTurboUntilMs = now + 90_000L;
        }
        if (!movingNow && rpm > 350 && hotTurboUntilMs > now) {
            t.tdiCoachLevel = 3;
            t.turboCooldownSec = (int) ((hotTurboUntilMs - now) / 1000L);
            t.tdiCoachStatus = "Turbo Cooldown: wait " + t.turboCooldownSec + "s";
        } else {
            t.turboCooldownSec = 0;
            boolean cold = (cool > -40f && cool < 75f) || "Cold".equals(t.oilWarmupState);
            if (cold && (rpm > 2350 || boostBar >= 0.85f)) {
                t.tdiCoachLevel = 2;
                t.tdiCoachStatus = "COLD ENGINE — Ease boost & <2300 RPM!";
            } else if (cold) {
                t.tdiCoachLevel = 1;
                t.tdiCoachStatus = "Warming Up (" + t.oilWarmupState + ")";
            } else {
                t.tdiCoachLevel = 0;
                t.tdiCoachStatus = "Boost Ready (" + t.oilWarmupState + ")";
            }
        }

        // Dragy-Style Performance Timer (0-100, 80-120, 1/4 Mile)
        updatePerfTimer(t, spd, rpm, boostBar, now, dt);
        updateGeofencesAndDoorAlert(t, now);
        if (!TextUtils.isEmpty(t.activeGeofence)) {
            if (TextUtils.isEmpty(startZoneName) && activeDistanceKm < 0.25) startZoneName = t.activeGeofence;
            endZoneName = t.activeGeofence;
        }
        // Cold-Start Fuel Injector / Idle Smoothness Watch
        if (!movingNow && rpm >= 450 && rpm <= 1250 && cool > -40f && cool < 58f) {
            if (prevIdleRpm > 0) {
                coldJitterSum += Math.abs(rpm - prevIdleRpm);
                if (t.obdRailBar > 50f && prevColdRailBar > 50f) {
                    coldRailRippleSum += Math.abs(t.obdRailBar - prevColdRailBar);
                }
                coldIdleSamples++;
                t.coldIdleJitterRpm = coldJitterSum / coldIdleSamples;
                t.coldRailRippleBar = coldRailRippleSum / coldIdleSamples;
                if (t.coldIdleJitterRpm > 45f || t.coldRailRippleBar > 28f) t.injectorStatus = "CHECK INJECTORS";
                else if (t.coldIdleJitterRpm > 24f) t.injectorStatus = "SLIGHT ROUGHNESS";
                else t.injectorStatus = "SMOOTH";
            }
            prevIdleRpm = rpm;
            prevColdRailBar = t.obdRailBar;
        } else {
            prevIdleRpm = -1;
            prevColdRailBar = -1f;
        }
        // Altitude / Elevation gain tracking
        if (hasNewGpsFix && t.altitude != 0.0) {
            if (!Double.isNaN(prevGpsAlt)) {
                double dAlt = t.altitude - prevGpsAlt;
                if (dAlt > 1.5 && dAlt < 40.0) activeElevGainM += dAlt;
            }
            prevGpsAlt = t.altitude;
        }
        if (volt > 4f) {
            if (volt < activeMinVolt) activeMinVolt = volt;
            if (volt > activeMaxVolt) activeMaxVolt = volt;
        }
        if (t.obdMapKpa > activeMaxBoostKpa) activeMaxBoostKpa = t.obdMapKpa;
        float instFuel = t.effectiveInstantFuelL100();
        if (instFuel > 0.1f && instFuel < 50f) {
            fuelSum += instFuel;
            fuelSamples++;
        }

        boolean addedGpsDistance = false;
        boolean gpsAccOk = (t.gpsAccuracyM <= 50.0f || t.gpsAccuracyM >= 990f);
        boolean gpsStepValid = false;
        if (hasNewGpsFix && isValidCoord(t.lat, t.lon) && gpsAccOk) {
            if (hasLastGps) {
                long gpsElapsedMs = lastGpsFixMs > 0L ? Math.max(500L, now - lastGpsFixMs) : Math.max(1000L, dt);
                double dMeters = haversineMeters(lastGpsLat, lastGpsLon, t.lat, t.lon);
                double maxPlausible = Math.max(200.0, (gpsElapsedMs / 1000.0) * 70.0);
                if (dMeters <= maxPlausible) {
                    gpsJumpStreak = 0;
                    gpsStepValid = true;
                    if (dMeters >= 3.0 && (spd >= 1.2f || dMeters >= 10.0)) {
                        double dKm = dMeters / 1000.0;
                        activeDistanceKm += dKm;
                        addActiveTireKm(dKm, t);
                        if (t.canTotalMileageKm <= 0 && t.obdOdoKm <= 0.0 && runningOdoKm > 0.0) {
                            runningOdoKm += dKm;
                        }
                        lastGpsLat = t.lat;
                        lastGpsLon = t.lon;
                        lastGpsFixMs = now;
                        lastMovedMs = now;
                        addedGpsDistance = true;
                    }
                } else {
                    // Require 2 consecutive consistent fixes before re-anchoring after a tunnel/jump
                    long candDt = gpsJumpCandMs > 0L ? Math.max(500L, now - gpsJumpCandMs) : 999_000L;
                    if (gpsJumpCandMs > 0L && (now - gpsJumpCandMs) <= 20_000L
                            && haversineMeters(gpsJumpCandLat, gpsJumpCandLon, t.lat, t.lon) <= Math.max(150.0, (candDt / 1000.0) * 70.0)) {
                        gpsJumpStreak++;
                    } else {
                        gpsJumpStreak = 1;
                    }
                    gpsJumpCandLat = t.lat;
                    gpsJumpCandLon = t.lon;
                    gpsJumpCandMs = now;
                    if (gpsJumpStreak >= 2) {
                        lastGpsLat = t.lat;
                        lastGpsLon = t.lon;
                        lastGpsFixMs = now;
                        gpsJumpStreak = 0;
                        gpsStepValid = true;
                    }
                }
            } else {
                lastGpsLat = t.lat;
                lastGpsLon = t.lon;
                lastGpsFixMs = now;
                hasLastGps = true;
                gpsStepValid = true;
            }
            if (gpsStepValid) {
                t.parkedValid = true;
                t.parkedLat = t.lat;
                t.parkedLon = t.lon;
                t.parkedTimeMs = now;
                if ((now / 15000L) != ((now - dt) / 15000L)) {
                    persistParked(t.lat, t.lon, now);
                    persistRunningOdo();
                }
            }
        }
        // Speed-based distance fallback ONLY when no valid GPS fix was available on this tick (tunnel / cold GPS / jump)
        if (!addedGpsDistance && spd >= 2.0f && dt > 0L && (!hasNewGpsFix || !gpsStepValid)) {
            double dKm = spd * (dt / 3600000.0);
            activeDistanceKm += dKm;
            addActiveTireKm(dKm, t);
            if (t.canTotalMileageKm <= 0 && t.obdOdoKm <= 0.0 && runningOdoKm > 0.0) {
                runningOdoKm += dKm;
            }
            lastMovedMs = now;
        }

        double liveOdo = resolveLiveOdometer(t);
        if (liveOdo > 0.0) {
            if (activeStartOdoKm <= 0.0 || (!"CAN".equals(activeOdoSource) && !"OBD".equals(activeOdoSource)
                    && ("CAN".equals(runningOdoSource) || "OBD".equals(runningOdoSource)))) {
                activeStartOdoKm = Math.max(0.0, liveOdo - activeDistanceKm);
                activeOdoSource = runningOdoSource;
            }
            activeEndOdoKm = Math.max(liveOdo, activeStartOdoKm + activeDistanceKm);
        } else {
            activeEndOdoKm = activeStartOdoKm + activeDistanceKm;
        }

        updateDpfRegenState(t, now);
        updateValetWatchdog(t, now);
        updateHazardProximity(t);
        updateBrakeDragAndBorder(t, spd, dt, now);
        checkDiagnosticsChange(t);

        boolean ptPlausible = isValidCoord(t.lat, t.lon) && gpsAccOk
                && (lastPointSavedMs == 0L || isPlausibleStep(lastPointLat, lastPointLon, lastPointSavedMs, t.lat, t.lon, now));
        boolean shouldLogPoint = ptPlausible
                && (lastPointSavedMs == 0L
                || (now - lastPointSavedMs >= 3000L && spd >= 2f)
                || haversineMeters(lastPointLat, lastPointLon, t.lat, t.lon) >= 15.0
                || (now - lastPointSavedMs >= 20000L));
        if (shouldLogPoint) {
            if (t.dpfRegenActive && pendingPointEvt.isEmpty()) pendingPointEvt = "DPF";
            else if (!movingNow && (now - lastMovedMs) > 45_000L && pendingPointEvt.isEmpty()) pendingPointEvt = "IDLE";
            ContentValues pv = new ContentValues();
            pv.put("trip_id", activeTripId); pv.put("ts", now);
            pv.put("lat", t.lat); pv.put("lon", t.lon); pv.put("alt", t.altitude);
            pv.put("speed", spd); pv.put("bearing", t.bearing);
            pv.put("rpm", rpm); pv.put("coolant", cool);
            pv.put("volt", volt); pv.put("boost_kpa", t.obdMapKpa);
            pv.put("throttle", t.obdThrottlePct);
            pv.put("evt", pendingPointEvt);
            getWritableDatabase().insert("points", null, pv);
            pendingPointEvt = "";
            lastPointSavedMs = now;
            lastPointLat = t.lat;
            lastPointLon = t.lon;
        }

        if (now - lastMovedMs > 180_000L && t.effectiveRpm() <= 0 && t.canAccOn != 1) {
            finishActiveTrip(t);
        } else if ((now / 5000L) != ((now - dt) / 5000L)) {
            flushActiveRow(t, true);
        }
    }

    private int computeCurrentScore() {
        int score = 100;
        score -= activeHardBrakes * 4;
        score -= activeHardAccels * 3;
        score -= activeColdBoosts * 3;
        score -= (int) ((activeColdRevMs / 5000L) * 2L);
        if (activeDurationMs > 60_000L) {
            double idleFrac = (double) activeIdleMs / (double) activeDurationMs;
            if (idleFrac > 0.35) score -= (int) Math.min(15.0, (idleFrac - 0.35) * 35.0);
        }
        return Math.max(20, Math.min(100, score));
    }

    public synchronized void logIncidentBookmark(String msg) {
        if (activeTripId < 0) return;
        pendingPointEvt = "INCIDENT";
        logEvent("WARN", "INCIDENT", msg);
    }

    private String activeCustomTag = "";

    private static String escHtml(String s) {
        if (s == null) return "";
        return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
                .replace("\"", "&quot;").replace("'", "&#39;");
    }

    private static String truncStr(String s, int maxLen) {
        if (s == null) return "";
        return s.length() <= maxLen ? s : s.substring(0, maxLen);
    }

    private String computeAutoTag() {
        if (!TextUtils.isEmpty(activeCustomTag)) return activeCustomTag;
        if (!TextUtils.isEmpty(startZoneName) && !TextUtils.isEmpty(endZoneName) && !startZoneName.equals(endZoneName)) {
            return startZoneName + " → " + endZoneName;
        }
        if (activeMaxSpeed >= 105f && activeDistanceKm >= 8.0) return "Highway Cruise";
        if (activeDistanceKm > 0.1 && activeDistanceKm < 3.5 && activeMaxCoolant > -40f && activeMaxCoolant < 72f) return "Cold Short Trip";
        java.util.Calendar cal = java.util.Calendar.getInstance();
        int hr = cal.get(java.util.Calendar.HOUR_OF_DAY);
        if (hr >= 22 || hr < 5) return "Night Drive";
        if (!TextUtils.isEmpty(startZoneName)) return "From " + startZoneName;
        return activeDistanceKm >= 5.0 ? "Intercity" : "City Drive";
    }

    private void flushActiveRow(CarTelemetry t, boolean stillActive) {
        if (activeTripId < 0) return;
        long now = System.currentTimeMillis();
        long durSec = Math.max(1L, activeDurationMs / 1000L);
        double hrs = activeDurationMs / 3600000.0;
        float avgSpd = hrs > 0.0005 ? (float) (activeDistanceKm / hrs) : 0f;
        double totalFuelL = activeDriveFuelL + activeIdleFuelL;
        float avgFuel = (activeDistanceKm >= 0.05 && totalFuelL > 0.0)
                ? (float) ((totalFuelL / activeDistanceKm) * 100.0)
                : (fuelSamples > 0 ? (float) (fuelSum / fuelSamples)
                : (t != null && t.canAvgFuelL100 > 0 ? t.canAvgFuelL100 : 0f));
        if (avgFuel > 45f) {
            avgFuel = activeDistanceKm < 0.3 && fuelSamples > 0
                    ? Math.min(45f, (float) (fuelSum / fuelSamples))
                    : 45f;
        }
        if (avgFuel < 0f) avgFuel = 0f;
        ContentValues cv = new ContentValues();
        cv.put("end_ms", now); cv.put("distance_km", activeDistanceKm);
        cv.put("max_speed", activeMaxSpeed); cv.put("avg_speed", avgSpd);
        cv.put("duration_sec", durSec); cv.put("drive_sec", activeDriveMs / 1000L); cv.put("idle_sec", activeIdleMs / 1000L);
        cv.put("max_rpm", activeMaxRpm); cv.put("max_coolant", activeMaxCoolant);
        cv.put("min_volt", activeMinVolt > 50f ? 0f : activeMinVolt);
        cv.put("max_volt", activeMaxVolt); cv.put("avg_fuel", avgFuel);
        cv.put("drive_fuel_l", activeDriveFuelL); cv.put("idle_fuel_l", activeIdleFuelL); cv.put("fuel_l", totalFuelL);
        cv.put("driving_score", computeCurrentScore()); cv.put("hard_brakes", activeHardBrakes); cv.put("hard_accels", activeHardAccels);
        cv.put("max_boost_kpa", activeMaxBoostKpa);
        cv.put("peak_hp", activePeakHp);
        cv.put("peak_nm", activePeakNm);
        cv.put("cold_boosts", activeColdBoosts);
        cv.put("tag", computeAutoTag());
        cv.put("elev_gain", activeElevGainM);
        if (t != null && (t.lat != 0.0 || t.lon != 0.0)) {
            cv.put("end_lat", t.lat); cv.put("end_lon", t.lon);
        }
        cv.put("start_odo_km", activeStartOdoKm);
        cv.put("end_odo_km", activeEndOdoKm);
        cv.put("odo_source", activeOdoSource);
        cv.put("active", stillActive ? 1 : 0);
        if (!stillActive) cv.put("updated_ms", now);
        getWritableDatabase().update("trips", cv, "id=?", new String[]{String.valueOf(activeTripId)});
    }

    public synchronized ActiveTripSummary getSummary(CarTelemetry t) {
        ActiveTripSummary s = new ActiveTripSummary();
        s.tripId = activeTripId;
        s.active = activeTripId >= 0;
        s.distanceKm = activeDistanceKm;
        double liveOdo = resolveLiveOdometer(t);
        s.bestOdoKm = liveOdo > 0.0 ? liveOdo : (activeEndOdoKm > 0.0 ? activeEndOdoKm : 0.0);
        s.odoSource = runningOdoSource;
        s.startOdoKm = activeTripId >= 0 ? activeStartOdoKm : s.bestOdoKm;
        s.endOdoKm = activeTripId >= 0 ? Math.max(activeEndOdoKm, s.bestOdoKm) : s.bestOdoKm;
        s.maxSpeedKmh = activeMaxSpeed;
        s.durationSec = activeTripId >= 0 ? Math.max(1L, activeDurationMs / 1000L) : 0L;
        s.driveSec = activeDriveMs / 1000L;
        s.idleSec = activeIdleMs / 1000L;
        double hrs = activeDurationMs / 3600000.0;
        s.avgSpeedKmh = (activeTripId >= 0 && hrs > 0.0005) ? (float) (activeDistanceKm / hrs) : 0f;
        s.maxRpm = activeMaxRpm;
        s.minVolt = activeMinVolt > 50f ? 0f : activeMinVolt;
        s.maxCoolantC = activeMaxCoolant;
        s.driveFuelLiters = activeDriveFuelL;
        s.idleFuelLiters = activeIdleFuelL;
        double totalTripL = activeDriveFuelL + activeIdleFuelL;
        s.avgFuelL100 = (s.distanceKm >= 0.08 && totalTripL > 0.0)
                ? (float) Math.min(45.0, (totalTripL / s.distanceKm) * 100.0)
                : (fuelSamples > 0 ? (float) (fuelSum / fuelSamples)
                : (t != null && t.canAvgFuelL100 > 0 ? t.canAvgFuelL100 : 0f));
        s.fuelUsedLiters = totalTripL > 0.0 ? totalTripL
                : ((s.avgFuelL100 > 0f && s.distanceKm > 0.0) ? (s.distanceKm * s.avgFuelL100 / 100.0) : 0.0);
        s.drivingScore = activeTripId >= 0 ? computeCurrentScore() : 100;
        s.hardBrakes = activeHardBrakes;
        s.hardAccels = activeHardAccels;

        Calendar cal = Calendar.getInstance();
        cal.set(Calendar.HOUR_OF_DAY, 0); cal.set(Calendar.MINUTE, 0);
        cal.set(Calendar.SECOND, 0); cal.set(Calendar.MILLISECOND, 0);
        long dayStart = cal.getTimeInMillis();

        try {
            SQLiteDatabase db = getReadableDatabase();
            try (Cursor c = db.rawQuery(
                    "SELECT COUNT(*), COALESCE(SUM(distance_km),0), COALESCE(MAX(max_speed),0),"
                            + " COALESCE(SUM(fuel_l),0), COALESCE(SUM(drive_fuel_l),0), COALESCE(SUM(idle_fuel_l),0),"
                            + " COALESCE(SUM(drive_sec),0), COALESCE(SUM(idle_sec),0)"
                            + " FROM trips WHERE distance_km >= 0.02 OR fuel_l > 0.01", null)) {
                if (c.moveToFirst()) {
                    s.totalTrips = c.getInt(0);
                    s.totalKm = c.getDouble(1);
                    s.allTimeMaxSpeed = c.getFloat(2);
                    s.totalFuelLiters = c.getDouble(3);
                    s.totalDriveFuelLiters = c.getDouble(4);
                    s.totalIdleFuelLiters = c.getDouble(5);
                    s.totalDriveSec = c.getLong(6);
                    s.totalIdleSec = c.getLong(7);
                }
            }
            try (Cursor c = db.rawQuery(
                    "SELECT COALESCE(SUM(distance_km),0), COALESCE(SUM(fuel_l),0), COALESCE(SUM(drive_fuel_l),0),"
                            + " COALESCE(SUM(idle_fuel_l),0), COALESCE(SUM(drive_sec),0), COALESCE(SUM(idle_sec),0)"
                            + " FROM trips WHERE start_ms >= ?", new String[]{String.valueOf(dayStart)})) {
                if (c.moveToFirst()) {
                    s.todayKm = c.getDouble(0);
                    s.todayFuelLiters = c.getDouble(1);
                    s.todayDriveFuelLiters = c.getDouble(2);
                    s.todayIdleFuelLiters = c.getDouble(3);
                    s.todayDriveSec = c.getLong(4);
                    s.todayIdleSec = c.getLong(5);
                }
            }
            if (activeTripId >= 0 && activeMaxSpeed > s.allTimeMaxSpeed) s.allTimeMaxSpeed = activeMaxSpeed;
            updateDpfPrediction(t, s.bestOdoKm);
        } catch (Throwable ignored) {}
        return s;
    }

    public synchronized JSONArray listTripsJson(int limit) {
        JSONArray arr = new JSONArray();
        try (Cursor c = getReadableDatabase().rawQuery(
                "SELECT id,start_ms,end_ms,distance_km,max_speed,avg_speed,duration_sec,drive_sec,idle_sec,"
                        + "max_rpm,max_coolant,min_volt,max_volt,avg_fuel,drive_fuel_l,idle_fuel_l,fuel_l,"
                        + "driving_score,hard_brakes,hard_accels,max_boost_kpa,tag,elev_gain,start_lat,start_lon,end_lat,end_lon,"
                        + "start_odo_km,end_odo_km,odo_source,active,COALESCE(peak_hp,0),COALESCE(peak_nm,0),COALESCE(cold_boosts,0) FROM trips ORDER BY start_ms DESC LIMIT ?",
                new String[]{String.valueOf(limit)})) {
            while (c.moveToNext()) {
                JSONObject o = new JSONObject();
                double distKm = c.getDouble(3);
                long durS = c.getLong(6);
                long drvS = c.getLong(7);
                long idlS = c.getLong(8);
                if (drvS == 0 && durS > idlS) drvS = durS - idlS;
                float avgF = c.getFloat(13);
                double dFuel = c.getDouble(14);
                double iFuel = c.getDouble(15);
                double totFuel = c.getDouble(16);
                if (totFuel <= 0.0 && avgF > 0f && distKm > 0.0) {
                    totFuel = (distKm * avgF) / 100.0;
                    dFuel = totFuel;
                }
                o.put("id", c.getLong(0)); o.put("startMs", c.getLong(1)); o.put("endMs", c.getLong(2));
                o.put("distanceKm", distKm); o.put("maxSpeed", c.getFloat(4)); o.put("avgSpeed", c.getFloat(5));
                o.put("durationSec", durS); o.put("driveSec", drvS); o.put("idleSec", idlS);
                o.put("maxRpm", c.getInt(9)); o.put("maxCoolant", c.getFloat(10));
                o.put("minVolt", c.getFloat(11)); o.put("maxVolt", c.getFloat(12));
                o.put("avgFuel", avgF); o.put("driveFuelL", dFuel); o.put("idleFuelL", iFuel); o.put("fuelLiters", totFuel);
                o.put("drivingScore", c.getInt(17) > 0 ? c.getInt(17) : 100);
                o.put("hardBrakes", c.getInt(18)); o.put("hardAccels", c.getInt(19));
                o.put("maxBoostKpa", c.getFloat(20));
                o.put("tag", c.getString(21) == null ? "" : c.getString(21));
                o.put("elevGainM", c.getDouble(22));
                o.put("startLat", c.getDouble(23)); o.put("startLon", c.getDouble(24));
                o.put("endLat", c.getDouble(25)); o.put("endLon", c.getDouble(26));
                o.put("startOdoKm", c.getDouble(27)); o.put("endOdoKm", c.getDouble(28));
                o.put("odoSource", c.getString(29) == null ? "Est" : c.getString(29));
                o.put("active", c.getInt(30) == 1);
                o.put("peakHp", c.getFloat(31));
                o.put("peakNm", c.getFloat(32));
                o.put("coldBoosts", c.getInt(33));
                arr.put(o);
            }
        } catch (Throwable ignored) {}
        appendCloudHistTrips(arr, limit);
        return arr;
    }

    private void appendCloudHistTrips(JSONArray arr, int limit) {
        try {
            String rawHist = getKv("cloud_hist_trips_json", "");
            if (TextUtils.isEmpty(rawHist)) return;
            JSONArray hist = new JSONArray(rawHist);
            if (hist.length() == 0) return;
            java.text.SimpleDateFormat df = new java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US);
            java.util.HashSet<String> realDays = new java.util.HashSet<>();
            java.util.ArrayList<JSONObject> merged = new java.util.ArrayList<>();
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.optJSONObject(i);
                if (o == null) continue;
                merged.add(o);
                long sm = o.optLong("startMs", 0L);
                if (sm > 0L && !"Import".equalsIgnoreCase(o.optString("odoSource", ""))) {
                    realDays.add(df.format(new java.util.Date(sm)));
                }
            }
            for (int i = 0; i < hist.length(); i++) {
                JSONObject h = hist.optJSONObject(i);
                if (h == null) continue;
                long sm = h.optLong("startMs", 0L);
                if (sm <= 0L) continue;
                if (realDays.contains(df.format(new java.util.Date(sm)))) continue;
                merged.add(h);
            }
            java.util.Collections.sort(merged, new java.util.Comparator<JSONObject>() {
                @Override public int compare(JSONObject a, JSONObject b) {
                    return Long.compare(b.optLong("startMs", 0L), a.optLong("startMs", 0L));
                }
            });
            while (arr.length() > 0) arr.remove(arr.length() - 1);
            int max = Math.min(limit, merged.size());
            for (int i = 0; i < max; i++) arr.put(merged.get(i));
        } catch (Throwable ignored) {}
    }

    public synchronized JSONObject getTripDetailJson(long tripId) {
        JSONObject out = new JSONObject();
        try {
            try (Cursor c = getReadableDatabase().rawQuery(
                    "SELECT id,start_ms,end_ms,distance_km,max_speed,avg_speed,duration_sec,drive_sec,idle_sec,"
                            + "max_rpm,max_coolant,min_volt,max_volt,avg_fuel,drive_fuel_l,idle_fuel_l,fuel_l,"
                            + "driving_score,hard_brakes,hard_accels,max_boost_kpa,tag,elev_gain,start_lat,start_lon,end_lat,end_lon,"
                            + "start_odo_km,end_odo_km,odo_source,active,COALESCE(peak_hp,0),COALESCE(peak_nm,0),COALESCE(cold_boosts,0) FROM trips WHERE id=?",
                    new String[]{String.valueOf(tripId)})) {
                if (c.moveToFirst()) {
                    double distKm = c.getDouble(3);
                    long durS = c.getLong(6);
                    long drvS = c.getLong(7);
                    long idlS = c.getLong(8);
                    if (drvS == 0 && durS > idlS) drvS = durS - idlS;
                    float avgF = c.getFloat(13);
                    double dFuel = c.getDouble(14);
                    double iFuel = c.getDouble(15);
                    double totFuel = c.getDouble(16);
                    if (totFuel <= 0.0 && avgF > 0f && distKm > 0.0) {
                        totFuel = (distKm * avgF) / 100.0;
                        dFuel = totFuel;
                    }
                    out.put("id", c.getLong(0)); out.put("startMs", c.getLong(1)); out.put("endMs", c.getLong(2));
                    out.put("distanceKm", distKm); out.put("maxSpeed", c.getFloat(4)); out.put("avgSpeed", c.getFloat(5));
                    out.put("durationSec", durS); out.put("driveSec", drvS); out.put("idleSec", idlS);
                    out.put("maxRpm", c.getInt(9)); out.put("maxCoolant", c.getFloat(10));
                    out.put("minVolt", c.getFloat(11)); out.put("maxVolt", c.getFloat(12));
                    out.put("avgFuel", avgF); out.put("driveFuelL", dFuel); out.put("idleFuelL", iFuel); out.put("fuelLiters", totFuel);
                    out.put("drivingScore", c.getInt(17) > 0 ? c.getInt(17) : 100);
                    out.put("hardBrakes", c.getInt(18)); out.put("hardAccels", c.getInt(19));
                    out.put("maxBoostKpa", c.getFloat(20));
                    out.put("tag", c.getString(21) == null ? "" : c.getString(21));
                    out.put("elevGainM", c.getDouble(22));
                    out.put("startLat", c.getDouble(23)); out.put("startLon", c.getDouble(24));
                    out.put("endLat", c.getDouble(25)); out.put("endLon", c.getDouble(26));
                    out.put("startOdoKm", c.getDouble(27)); out.put("endOdoKm", c.getDouble(28));
                    out.put("odoSource", c.getString(29) == null ? "Est" : c.getString(29));
                    out.put("active", c.getInt(30) == 1);
                    out.put("peakHp", c.getFloat(31));
                    out.put("peakNm", c.getFloat(32));
                    out.put("coldBoosts", c.getInt(33));
                }
            }
            JSONArray pts = new JSONArray();
            try (Cursor p = getReadableDatabase().rawQuery(
                    "SELECT ts,lat,lon,alt,speed,bearing,rpm,coolant,volt,boost_kpa,throttle,evt FROM points WHERE trip_id=? ORDER BY ts ASC",
                    new String[]{String.valueOf(tripId)})) {
                while (p.moveToNext()) {
                    JSONObject pt = new JSONObject();
                    pt.put("ts", p.getLong(0)); pt.put("lat", p.getDouble(1)); pt.put("lon", p.getDouble(2));
                    pt.put("alt", p.getDouble(3));
                    pt.put("speed", p.getFloat(4)); pt.put("bearing", p.getFloat(5)); pt.put("rpm", p.getInt(6));
                    pt.put("coolant", p.getFloat(7)); pt.put("volt", p.getFloat(8));
                    pt.put("boostKpa", p.getFloat(9)); pt.put("throttle", p.getFloat(10));
                    pt.put("evt", p.getString(11) == null ? "" : p.getString(11));
                    pts.put(pt);
                }
            }
            out.put("points", pts);
        } catch (Throwable ignored) {}
        return out;
    }

    public synchronized JSONArray listEventLogsJson(int limit, long sinceMs) {
        JSONArray arr = new JSONArray();
        try (Cursor c = getReadableDatabase().rawQuery(
                "SELECT id,ts,level,tag,msg FROM event_logs WHERE ts >= ? ORDER BY id DESC LIMIT ?",
                new String[]{String.valueOf(sinceMs), String.valueOf(limit)})) {
            while (c.moveToNext()) {
                JSONObject o = new JSONObject();
                o.put("id", c.getLong(0));
                o.put("ts", c.getLong(1));
                o.put("level", c.getString(2));
                o.put("tag", c.getString(3));
                o.put("msg", c.getString(4));
                arr.put(o);
            }
        } catch (Throwable ignored) {}
        return arr;
    }

    public synchronized void clearLogs() {
        try { getWritableDatabase().delete("event_logs", null, null); } catch (Throwable ignored) {}
    }

    /** Full delta sync bundle fetched whenever Phone Assistant connects (Wi-Fi or BT SPP). */
    public synchronized JSONObject getSyncPayloadJson(long sinceMs, CarTelemetry t) {
        JSONObject out = new JSONObject();
        try {
            out.put("serverTs", System.currentTimeMillis());
            JSONArray fullTrips = new JSONArray();
            try (Cursor c = getReadableDatabase().rawQuery(
                    "SELECT id FROM trips WHERE end_ms >= ? OR active=1 ORDER BY start_ms DESC LIMIT 40",
                    new String[]{String.valueOf(sinceMs)})) {
                while (c.moveToNext()) {
                    fullTrips.put(getTripDetailJson(c.getLong(0)));
                }
            }
            out.put("trips", fullTrips);
            out.put("garage", getGarageJson(t));
            out.put("eventLogs", listEventLogsJson(80, sinceMs));
            out.put("dtc", getDtcSummaryJson(t, sinceMs));
            out.put("dpf", getDpfSummaryJson(t, sinceMs));
            out.put("perf", getPerfSummaryJson(t));
            out.put("analytics", getAnalyticsJson(t));
            out.put("geofences", listGeofencesJson());
            out.put("vehicleProfile", getVehicleProfileJson());
        } catch (Throwable ignored) {}
        return out;
    }

    // ---- Performance Timer (Passive Auto-Logger: 0-100, 80-120, 1/4 Mile, 100-0) ----
    public synchronized void armPerfTimer(CarTelemetry t) {
        launchReady = t != null && t.effectiveSpeedKmh() < 2.5f;
        launchStartMs = 0L;
        launchDistM = 0.0;
        hit0100InRun = false;
        hitQtrInRun = false;
        if (t != null) {
            t.perfArmed = launchReady;
            t.perfStatus = launchReady ? "Auto-ready · Launch to record 0-100 & 1/4mi" : "Auto-ready at standstill";
        }
    }

    private void updatePerfTimer(CarTelemetry t, float spd, int rpm, float boostBar, long now, long dt) {
        if (spd < 1.8f) {
            if (brakeActive && brakeDistM >= 15.0 && brakeDistM <= 180.0 && (now - brakeStartMs) <= 9000L) {
                float bDist = (float) brakeDistM;
                float bSec = (now - brakeStartMs) / 1000f;
                recordPerfRun(t, "100-0", bDist, bSec);
            }
            brakeActive = false;
            launchReady = true;
            launchStartMs = 0L;
            launchDistM = 0.0;
            hit060InRun = false;
            hit0100InRun = false;
            hitQtrInRun = false;
            runPeakBoostBar = 0f;
            runPeakRpm = 0;
            t.perfArmed = true;
            t.perfStatus = "Auto-ready · Launch to record 0-100 & 1/4mi";
        } else if (launchReady && launchStartMs == 0L && spd >= 2.8f) {
            launchStartMs = now - Math.min(400L, dt / 2L);
            launchStartSpeed = spd;
            launchRpm = rpm;
            launchLat = t.lat;
            launchLon = t.lon;
            launchDistM = (spd / 3.6) * (dt / 1000.0) * 0.5;
            t.perfStatus = "Recording launch...";
        } else if (launchStartMs > 0L) {
            if (boostBar > runPeakBoostBar) runPeakBoostBar = boostBar;
            if (rpm > runPeakRpm) runPeakRpm = rpm;
            launchDistM += (spd / 3.6) * (dt / 1000.0);
            float elapsed = (now - launchStartMs) / 1000f;
            if (!hit060InRun && spd >= 60f) {
                hit060InRun = true;
                recordPerfRun(t, "0-60", elapsed, spd);
            }
            if (!hit0100InRun && spd >= 100f) {
                hit0100InRun = true;
                recordPerfRun(t, "0-100", elapsed, spd);
            }
            if (!hitQtrInRun && launchDistM >= 402.336) {
                hitQtrInRun = true;
                t.lastQtrTrapKmh = spd;
                recordPerfRun(t, "1/4-MILE", elapsed, spd);
            }
            if (elapsed > 32f || (spd < prevSampleSpeedKmh - 12f && spd < 35f)) {
                launchReady = false;
                launchStartMs = 0L;
                t.perfArmed = false;
                t.perfStatus = t.last0100Sec > 0 ? String.format("Last 0-100: %.2fs", t.last0100Sec) : "Standstill resets timer";
            }
        }

        // 100->0 km/h Braking Distance Detector
        if (!brakeActive && lastBrakeSpd >= 96f && spd < lastBrakeSpd - 6f) {
            brakeActive = true;
            brakeStartMs = now;
            brakeDistM = ((lastBrakeSpd + spd) * 0.5 / 3.6) * (dt / 1000.0);
        } else if (brakeActive) {
            brakeDistM += ((lastBrakeSpd + spd) * 0.5 / 3.6) * (dt / 1000.0);
            if (spd > lastBrakeSpd + 4f || (now - brakeStartMs) > 10_000L) {
                brakeActive = false;
            }
        }
        lastBrakeSpd = spd;

        // 80-120 km/h Passing Sprint Timer
        if (spd >= 76f && spd < 81f && !ov80Active) {
            ov80Active = true;
            ov80StartMs = now;
        } else if (ov80Active) {
            if (spd < 72f || (now - ov80StartMs) > 25_000L) {
                ov80Active = false;
            } else if (spd >= 120f) {
                float ovSec = (now - ov80StartMs) / 1000f;
                ov80Active = false;
                if (ovSec >= 2.0f && ovSec <= 25.0f) {
                    recordPerfRun(t, "80-120", ovSec, spd);
                }
            }
        }
    }

    private void recordPerfRun(CarTelemetry t, String type, float val, float auxSpdOrSec) {
        if (val <= 0.8f || val > 250.0f) return;
        try {
            ContentValues cv = new ContentValues();
            cv.put("ts", System.currentTimeMillis());
            cv.put("run_type", type);
            cv.put("time_sec", val);
            cv.put("peak_spd", auxSpdOrSec);
            cv.put("peak_rpm", runPeakRpm);
            cv.put("peak_boost_bar", runPeakBoostBar);
            cv.put("launch_rpm", launchRpm);
            cv.put("lat", launchLat);
            cv.put("lon", launchLon);
            cv.put("meta", "100-0".equals(type) ? String.format(java.util.Locale.US, "%.1fm in %.2fs", val, auxSpdOrSec)
                    : String.format(java.util.Locale.US, "Peak %.0fkm/h · %.0fHP", auxSpdOrSec, activePeakHp));
            getWritableDatabase().insert("perf_runs", null, cv);

            SharedPreferences.Editor ed = ctx.getSharedPreferences(PARK_PREFS, Context.MODE_PRIVATE).edit();
            if ("0-60".equals(type)) {
                t.last060Sec = val;
                if (t.best060Sec <= 0f || val < t.best060Sec) { t.best060Sec = val; ed.putFloat("best_060", val); }
            } else if ("0-100".equals(type)) {
                t.last0100Sec = val;
                if (t.best0100Sec <= 0f || val < t.best0100Sec) {
                    t.best0100Sec = val;
                    ed.putFloat("best_0100", val);
                }
            } else if ("80-120".equals(type)) {
                t.last80120Sec = val;
                if (t.best80120Sec <= 0f || val < t.best80120Sec) {
                    t.best80120Sec = val;
                    ed.putFloat("best_80120", val);
                }
            } else if ("1/4-MILE".equals(type)) {
                t.lastQtrSec = val;
                if (t.bestQtrSec <= 0f || val < t.bestQtrSec) {
                    t.bestQtrSec = val;
                    ed.putFloat("best_qtr", val);
                }
            } else if ("100-0".equals(type)) {
                t.lastBrakeDistM = val;
                if (t.bestBrakeDistM <= 0f || val < t.bestBrakeDistM) {
                    t.bestBrakeDistM = val;
                    ed.putFloat("best_brake", val);
                }
            }
            ed.apply();
            logEvent("INFO", "PERF", String.format("%s: %.2f (%.0f · %.2fb)", type, val, auxSpdOrSec, runPeakBoostBar));
            FirebaseCloudClient.requestCloudSyncSoon(ctx, t, this);
        } catch (Throwable ignored) {}
    }

    public synchronized JSONObject getPerfSummaryJson(CarTelemetry t) {
        JSONObject out = new JSONObject();
        try {
            out.put("best060", t != null ? t.best060Sec : -1f);
            out.put("best0100", t != null ? t.best0100Sec : -1f);
            out.put("last0100", t != null ? t.last0100Sec : -1f);
            out.put("best80120", t != null ? t.best80120Sec : -1f);
            out.put("last80120", t != null ? t.last80120Sec : -1f);
            out.put("bestQtr", t != null ? t.bestQtrSec : -1f);
            out.put("lastQtr", t != null ? t.lastQtrSec : -1f);
            out.put("bestBrakeDistM", t != null ? t.bestBrakeDistM : -1f);
            JSONArray runs = new JSONArray();
            try (Cursor c = getReadableDatabase().rawQuery(
                    "SELECT id,ts,run_type,time_sec,peak_spd,peak_rpm,peak_boost_bar,launch_rpm,COALESCE(meta,'') FROM perf_runs ORDER BY id DESC LIMIT 30", null)) {
                while (c.moveToNext()) {
                    JSONObject o = new JSONObject();
                    o.put("id", c.getLong(0)); o.put("ts", c.getLong(1));
                    o.put("type", c.getString(2)); o.put("timeSec", c.getFloat(3));
                    o.put("peakSpd", c.getFloat(4)); o.put("peakRpm", c.getInt(5));
                    o.put("peakBoostBar", c.getFloat(6)); o.put("launchRpm", c.getInt(7));
                    o.put("meta", c.getString(8));
                    runs.put(o);
                }
            }
            out.put("runs", runs);
        } catch (Throwable ignored) {}
        return out;
    }

    // ---- DPF Prediction Countdown ----
    private void updateDpfPrediction(CarTelemetry t, double bestOdo) {
        if (t == null) return;
        try {
            java.util.List<Double> completedOdos = new java.util.ArrayList<>();
            int interruptedStreak = 0;
            try (Cursor c = getReadableDatabase().rawQuery(
                    "SELECT end_odo_km, status FROM dpf_regens ORDER BY id DESC LIMIT 12", null)) {
                boolean countStreak = true;
                while (c.moveToNext()) {
                    String st = c.getString(1);
                    if ("COMPLETED".equals(st) || "MANUAL".equals(st)) {
                        countStreak = false;
                        double eo = c.getDouble(0);
                        if (eo > 0.0) completedOdos.add(eo);
                    } else if (countStreak && "INTERRUPTED".equals(st)) {
                        interruptedStreak++;
                    }
                }
            }
            double avgInt = 500.0;
            if (completedOdos.size() >= 2) {
                double sum = 0.0;
                int cnt = 0;
                for (int i = 0; i < completedOdos.size() - 1; i++) {
                    double diff = completedOdos.get(i) - completedOdos.get(i + 1);
                    if (diff >= 120.0 && diff <= 1400.0) {
                        sum += diff;
                        cnt++;
                    }
                }
                if (cnt > 0) avgInt = sum / cnt;
            }
            t.dpfAvgIntervalKm = avgInt;
            if (bestOdo > 0.0 && t.dpfLastRegenOdoKm > 0.0 && bestOdo >= t.dpfLastRegenOdoKm) {
                double since = bestOdo - t.dpfLastRegenOdoKm;
                t.dpfEstNextKmLeft = Math.max(0.0, avgInt - since);
                if (interruptedStreak >= 2) t.dpfAdvisorHint = interruptedStreak + "x Aborted! Drive >70 km/h 15m";
                else if (t.dpfEstNextKmLeft <= 75.0) t.dpfAdvisorHint = "Regen due soon (Highway run)";
                else t.dpfAdvisorHint = String.format("~%.0f km left (Avg %.0f km)", t.dpfEstNextKmLeft, avgInt);
            } else {
                t.dpfEstNextKmLeft = -1.0;
                t.dpfAdvisorHint = interruptedStreak > 0 ? (interruptedStreak + "x interrupted") : "Calibrating interval";
            }
        } catch (Throwable ignored) {}
    }

    // ---- Daily & Monthly Fuel/Idle/Cost Analytics ----
    public synchronized JSONObject getAnalyticsJson(CarTelemetry t) {
        JSONObject out = new JSONObject();
        try {
            double price = t != null && t.defaultFuelPrice > 0.2f ? t.defaultFuelPrice : 2.45;
            java.text.SimpleDateFormat dfDay = new java.text.SimpleDateFormat("MM-dd", java.util.Locale.US);
            java.text.SimpleDateFormat dfMon = new java.text.SimpleDateFormat("yyyy-MM", java.util.Locale.US);
            java.util.LinkedHashMap<String, double[]> dayMap = new java.util.LinkedHashMap<>();
            java.util.LinkedHashMap<String, double[]> monMap = new java.util.LinkedHashMap<>();

            try (Cursor c = getReadableDatabase().rawQuery(
                    "SELECT start_ms, distance_km, drive_fuel_l, idle_fuel_l, fuel_l, drive_sec, idle_sec, driving_score "
                            + "FROM trips WHERE distance_km >= 0.02 OR fuel_l > 0.01 ORDER BY start_ms ASC", null)) {
                while (c.moveToNext()) {
                    long ms = c.getLong(0);
                    double km = c.getDouble(1);
                    double df = c.getDouble(2);
                    double ifl = c.getDouble(3);
                    double tf = c.getDouble(4);
                    double ds = c.getDouble(5);
                    double is = c.getDouble(6);
                    double sc = c.getDouble(7);
                    String dKey = dfDay.format(new java.util.Date(ms));
                    String mKey = dfMon.format(new java.util.Date(ms));
                    double[] dv = dayMap.computeIfAbsent(dKey, k -> new double[8]);
                    dv[0] += km; dv[1] += df; dv[2] += ifl; dv[3] += tf; dv[4] += ds; dv[5] += is; dv[6] += sc; dv[7] += 1.0;
                    double[] mv = monMap.computeIfAbsent(mKey, k -> new double[8]);
                    mv[0] += km; mv[1] += df; mv[2] += ifl; mv[3] += tf; mv[4] += ds; mv[5] += is; mv[6] += sc; mv[7] += 1.0;
                }
            }

            JSONArray days = new JSONArray();
            java.util.List<String> dkList = new java.util.ArrayList<>(dayMap.keySet());
            int dStart = Math.max(0, dkList.size() - 14);
            for (int i = dStart; i < dkList.size(); i++) {
                String k = dkList.get(i);
                double[] v = dayMap.get(k);
                JSONObject o = new JSONObject();
                o.put("label", k); o.put("km", v[0]);
                o.put("driveFuelL", v[1]); o.put("idleFuelL", v[2]); o.put("fuelL", v[3]);
                o.put("cost", v[3] * price);
                o.put("driveSec", (long) v[4]); o.put("idleSec", (long) v[5]);
                o.put("avgScore", v[7] > 0 ? Math.round(v[6] / v[7]) : 100);
                days.put(o);
            }

            JSONArray months = new JSONArray();
            java.util.List<String> mkList = new java.util.ArrayList<>(monMap.keySet());
            int mStart = Math.max(0, mkList.size() - 6);
            for (int i = mStart; i < mkList.size(); i++) {
                String k = mkList.get(i);
                double[] v = monMap.get(k);
                JSONObject o = new JSONObject();
                o.put("label", k); o.put("km", v[0]);
                o.put("driveFuelL", v[1]); o.put("idleFuelL", v[2]); o.put("fuelL", v[3]);
                o.put("cost", v[3] * price);
                o.put("driveSec", (long) v[4]); o.put("idleSec", (long) v[5]);
                o.put("avgScore", v[7] > 0 ? Math.round(v[6] / v[7]) : 100);
                months.put(o);
            }
            out.put("days", days);
            out.put("months", months);
            long nowMs = System.currentTimeMillis();
            long wCut1 = nowMs - 7L * 86400_000L;
            long wCut2 = nowMs - 14L * 86400_000L;
            long mCut1 = nowMs - 30L * 86400_000L;
            long mCut2 = nowMs - 60L * 86400_000L;
            out.put("weekNow", queryPeriodDigest(wCut1, nowMs, price));
            out.put("weekPrev", queryPeriodDigest(wCut2, wCut1, price));
            out.put("monthNow", queryPeriodDigest(mCut1, nowMs, price));
            out.put("monthPrev", queryPeriodDigest(mCut2, mCut1, price));
        } catch (Throwable ignored) {}
        return out;
    }

    private JSONObject queryPeriodDigest(long fromMs, long toMs, double price) {
        JSONObject o = new JSONObject();
        try (Cursor c = getReadableDatabase().rawQuery(
                "SELECT COALESCE(SUM(distance_km),0), COALESCE(SUM(fuel_l),0), COALESCE(SUM(drive_sec),0), "
                        + "COALESCE(SUM(idle_sec),0), COALESCE(AVG(driving_score),100) FROM trips WHERE start_ms >= ? AND start_ms < ?",
                new String[]{String.valueOf(fromMs), String.valueOf(toMs)})) {
            if (c.moveToFirst()) {
                double km = c.getDouble(0);
                double fl = c.getDouble(1);
                long ds = c.getLong(2);
                long is = c.getLong(3);
                long totS = ds + is;
                o.put("km", km);
                o.put("fuelL", fl);
                o.put("cost", fl * price);
                o.put("idlePct", totS > 0 ? Math.round((is * 100.0) / totS) : 0);
                o.put("ecoAvg", Math.round(c.getDouble(4)));
            }
        } catch (Throwable ignored) {}
        return o;
    }

    // ---- Geofence Zones + Forgot Door Open Alert ----
    public synchronized long addGeofence(String name, double lat, double lon, double radiusM) {
        if (lat == 0.0 && lon == 0.0) return -1L;
        long now = System.currentTimeMillis();
        ContentValues cv = new ContentValues();
        cv.put("name", (name == null || name.trim().isEmpty()) ? "Zone" : name.trim());
        cv.put("lat", lat); cv.put("lon", lon);
        cv.put("radius_m", Math.max(50.0, radiusM));
        cv.put("created_ts", now);
        cv.put("updated_ms", now);
        long id = getWritableDatabase().insert("geofences", null, cv);
        logEvent("INFO", "ZONE", "Added Geofence '" + cv.getAsString("name") + "' (" + Math.round(radiusM) + "m)");
        FirebaseCloudClient.requestCloudSyncSoon(ctx, null, this);
        return id;
    }

    public synchronized void deleteGeofence(long id) {
        String docId = getRowCloudDocId("geofences", id);
        getWritableDatabase().delete("geofences", "id=?", new String[]{String.valueOf(id)});
        enqueuePendingCloudDelete("geofences/" + (!TextUtils.isEmpty(docId) ? docId : ("g_" + id)));
        FirebaseCloudClient.requestCloudSyncSoon(ctx, null, this);
    }

    public synchronized JSONArray listGeofencesJson() {
        JSONArray arr = new JSONArray();
        try (Cursor c = getReadableDatabase().rawQuery(
                "SELECT id,name,lat,lon,radius_m,created_ts,COALESCE(cloud_doc_id,'') FROM geofences ORDER BY id DESC LIMIT 30", null)) {
            while (c.moveToNext()) {
                JSONObject o = new JSONObject();
                o.put("id", c.getLong(0)); o.put("name", c.getString(1));
                o.put("lat", c.getDouble(2)); o.put("lon", c.getDouble(3));
                o.put("radiusM", c.getDouble(4)); o.put("createdTs", c.getLong(5));
                String cd = c.getString(6);
                if (!TextUtils.isEmpty(cd)) o.put("_docId", cd);
                arr.put(o);
            }
        } catch (Throwable ignored) {}
        return arr;
    }

    private void updateGeofencesAndDoorAlert(CarTelemetry t, long now) {
        if (t == null) return;
        EventCallbacks cb = eventCallbacks;
        if (t.lat != 0.0 || t.lon != 0.0) {
            String curZone = "";
            try (Cursor c = getReadableDatabase().rawQuery("SELECT name,lat,lon,radius_m FROM geofences", null)) {
                while (c.moveToNext()) {
                    if (haversineMeters(t.lat, t.lon, c.getDouble(1), c.getDouble(2)) <= c.getDouble(3)) {
                        curZone = c.getString(0);
                        break;
                    }
                }
            } catch (Throwable ignored) {}
            if (!curZone.equals(lastZoneName)) {
                String msg = curZone.isEmpty() ? ("Left Geofence: " + lastZoneName) : ("Entered Geofence: " + curZone);
                logEvent("INFO", "ZONE", msg);
                if (cb != null) try { cb.onZoneOrDoorAlert("GEOFENCE", msg); } catch (Throwable ignored) {}
                lastZoneName = curZone;
            }
            t.activeGeofence = curZone;
        }
        // Alert if door/trunk stays open 25s after stopping
        if (t.doorMask != 0 && t.effectiveSpeedKmh() < 1f && t.effectiveRpm() <= 0) {
            if (parkedDoorCheckSinceMs == 0L) parkedDoorCheckSinceMs = now;
            if (!parkedDoorAlertSent && (now - parkedDoorCheckSinceMs) >= 25_000L) {
                parkedDoorAlertSent = true;
                if (cb != null) try { cb.onZoneOrDoorAlert("DOOR_LEFT", "Door or Trunk left OPEN after parking!"); } catch (Throwable ignored) {}
            }
        } else {
            parkedDoorCheckSinceMs = 0L;
            parkedDoorAlertSent = false;
        }
    }

    // ---- Automatic DTC Logger & DPF Regeneration Tracker ----
    public synchronized void checkDiagnosticsChange(CarTelemetry t) {
        if (t == null) return;
        String stored = t.obdDtcStored == null ? "" : t.obdDtcStored;
        String pending = t.obdDtcPending == null ? "" : t.obdDtcPending;
        String perm = t.obdDtcPermanent == null ? "" : t.obdDtcPermanent;
        String canW = t.buildCanWarningsSummary();

        if (!stored.equals(lastStoredDtcSnapshot)) {
            if (!stored.isEmpty()) recordDtcCodes(t, stored, "STORED");
            else if (!lastStoredDtcSnapshot.isEmpty()) insertDtcRow(t, lastStoredDtcSnapshot, "CLEARED", "Stored DTCs cleared");
            lastStoredDtcSnapshot = stored;
        }
        if (!pending.equals(lastPendingDtcSnapshot)) {
            if (!pending.isEmpty()) recordDtcCodes(t, pending, "PENDING");
            lastPendingDtcSnapshot = pending;
        }
        if (!perm.equals(lastPermDtcSnapshot)) {
            if (!perm.isEmpty()) recordDtcCodes(t, perm, "PERMANENT");
            lastPermDtcSnapshot = perm;
        }
        if (!canW.equals(lastCanWarnSnapshot)) {
            if (!"OK".equals(canW)) insertDtcRow(t, canW, "CAN_WARN", "Cluster CAN warning active");
            else if (!"OK".equals(lastCanWarnSnapshot)) insertDtcRow(t, lastCanWarnSnapshot, "CLEARED", "Cluster CAN warnings cleared");
            lastCanWarnSnapshot = canW;
        }
    }

    private void recordDtcCodes(CarTelemetry t, String csv, String status) {
        for (String code : csv.split(",")) {
            String c = code.trim();
            if (!c.isEmpty()) insertDtcRow(t, c, status, "OBD2 Mode " + ("STORED".equals(status) ? "03" : ("PENDING".equals(status) ? "07" : "0A")));
        }
    }

    private void insertDtcRow(CarTelemetry t, String code, String status, String note) {
        try {
            double odo = Math.max(resolveLiveOdometer(t), activeEndOdoKm);
            ContentValues cv = new ContentValues();
            cv.put("ts", System.currentTimeMillis());
            cv.put("code", code);
            cv.put("status", status);
            cv.put("mil_on", (t != null && t.obdMilOn) ? 1 : 0);
            cv.put("odometer_km", odo);
            cv.put("rpm", t != null ? t.effectiveRpm() : -1);
            cv.put("speed", t != null ? t.effectiveSpeedKmh() : 0f);
            cv.put("coolant_c", t != null ? t.effectiveCoolantC() : -999f);
            cv.put("note", note == null ? "" : note);
            cv.put("freeze_frame", (t != null && !TextUtils.isEmpty(t.obdFreezeFrame)) ? t.obdFreezeFrame
                    : (t != null ? String.format(java.util.Locale.US, "%d RPM %.0f km/h Cool %.0f°C Rail %.0fbar",
                    t.effectiveRpm(), t.effectiveSpeedKmh(), t.effectiveCoolantC(), t.obdRailBar) : ""));
            getWritableDatabase().insert("dtc_history", null, cv);
            logEvent("CLEARED".equals(status) ? "INFO" : "WARN", "DTC",
                    status + ": " + code + " @ " + String.format("%.0f", odo) + " km (" + note + ")");
            FirebaseCloudClient.requestCloudSyncSoon(ctx, t, this);
        } catch (Throwable ignored) {}
    }

    private void updateDpfRegenState(CarTelemetry t, long now) {
        if (t == null) return;
        float dpfTemp = t.effectiveDpfTempC();
        float dpfOutlet = (t.obdDpfTempInC > -40f) ? t.obdDpfTempInC
                : (t.obdEgt3C > -40f ? t.obdEgt3C : (t.obdEgt2C > -40f ? t.obdEgt2C : t.obdEgt1C));
        int rpm = t.effectiveRpm();
        float spd = t.effectiveSpeedKmh();
        float cool = t.effectiveCoolantC();

        // Active regen detection: DPF temp >= 530 C OR warm idle ~880-1080 rpm + elevated EGT >= 460 C
        boolean highThermal = dpfOutlet >= 530f || dpfTemp >= 550f
                || (cool >= 65f && spd <= 3f && rpm >= 880 && rpm <= 1080 && dpfTemp >= 460f);

        if (activeRegenId < 0) {
            if (highThermal) {
                if (highTempSinceMs == 0L) highTempSinceMs = now;
                if (now - highTempSinceMs >= 20_000L) {
                    String reason = dpfOutlet >= 530f ? String.format("Active EGT %.0f°C", dpfOutlet)
                            : String.format("High-Idle Regen (%.0f rpm, %.0f°C)", (float) rpm, dpfTemp);
                    startRegenRow(t, dpfTemp, reason);
                    lowTempSinceMs = 0L;
                }
            } else {
                highTempSinceMs = 0L;
            }
        } else {
            if (dpfTemp > activeRegenPeakTempC && dpfTemp < 1200f) {
                activeRegenPeakTempC = dpfTemp;
                t.dpfPeakTempC = dpfTemp;
            }
            if (rpm <= 0 && (now - activeRegenStartMs) > 10_000L) {
                finalizeRegenRow(t, "INTERRUPTED", "Engine shut down during active regen");
                highTempSinceMs = 0L;
                lowTempSinceMs = 0L;
                return;
            }
            if (!highThermal && dpfTemp < 450f) {
                if (lowTempSinceMs == 0L) lowTempSinceMs = now;
                if (now - lowTempSinceMs >= 25_000L && (now - activeRegenStartMs) >= 90_000L) {
                    finalizeRegenRow(t, "COMPLETED", "Exhaust temp cooled < 450°C");
                    highTempSinceMs = 0L;
                    lowTempSinceMs = 0L;
                }
            } else {
                lowTempSinceMs = 0L;
            }
        }
    }

    private void startRegenRow(CarTelemetry t, float tempC, String reason) {
        long now = System.currentTimeMillis();
        double odo = Math.max(resolveLiveOdometer(t), activeEndOdoKm);
        activeRegenStartMs = now;
        activeRegenStartOdoKm = odo;
        activeRegenPeakTempC = tempC;
        activeRegenStartTempC = tempC;
        ContentValues cv = new ContentValues();
        cv.put("start_ts", now); cv.put("end_ts", now);
        cv.put("start_odo_km", odo); cv.put("end_odo_km", odo);
        cv.put("distance_km", 0.0); cv.put("duration_sec", 0);
        cv.put("peak_temp_c", tempC); cv.put("start_egt_c", tempC); cv.put("end_egt_c", tempC);
        cv.put("status", "ACTIVE"); cv.put("trigger_reason", reason);
        cv.put("updated_ms", now);
        activeRegenId = getWritableDatabase().insert("dpf_regens", null, cv);
        t.dpfRegenActive = true;
        t.dpfRegenReason = reason;
        t.dpfPeakTempC = tempC;
        logEvent("WARN", "DPF", "DPF Regeneration STARTED (" + reason + ") @ " + String.format("%.0f km", odo));
    }

    private void finalizeRegenRow(CarTelemetry t, String status, String endNote) {
        if (activeRegenId < 0) return;
        long now = System.currentTimeMillis();
        double endOdo = Math.max(resolveLiveOdometer(t), activeEndOdoKm);
        double distKm = (endOdo > activeRegenStartOdoKm && activeRegenStartOdoKm > 0)
                ? (endOdo - activeRegenStartOdoKm) : 0.0;
        long durSec = Math.max(1L, (now - activeRegenStartMs) / 1000L);
        float endTemp = t != null ? t.effectiveDpfTempC() : -999f;

        ContentValues cv = new ContentValues();
        cv.put("end_ts", now); cv.put("end_odo_km", endOdo);
        cv.put("distance_km", distKm); cv.put("duration_sec", durSec);
        cv.put("peak_temp_c", activeRegenPeakTempC); cv.put("end_egt_c", endTemp);
        cv.put("status", status);
        cv.put("updated_ms", now);
        getWritableDatabase().update("dpf_regens", cv, "id=?", new String[]{String.valueOf(activeRegenId)});

        if (t != null) {
            t.dpfRegenActive = false;
            t.dpfRegenReason = "Idle (" + status + ")";
            if ("COMPLETED".equals(status) || "MANUAL".equals(status)) {
                t.dpfLastRegenMs = now;
                t.dpfLastRegenOdoKm = endOdo;
                t.dpfRegenCount++;
                ctx.getSharedPreferences(PARK_PREFS, Context.MODE_PRIVATE).edit()
                        .putLong("dpf_last_regen_ms", now)
                        .putLong("dpf_last_regen_odo_bits", Double.doubleToRawLongBits(endOdo))
                        .putInt("dpf_regen_count", t.dpfRegenCount)
                        .apply();
            }
        }
        logEvent("COMPLETED".equals(status) ? "INFO" : "WARN", "DPF",
                String.format("DPF Regen %s: %d min, %.1f km, peak %.0f°C (%s)",
                        status, durSec / 60L, distKm, activeRegenPeakTempC, endNote));
        activeRegenId = -1L;
        FirebaseCloudClient.requestCloudSyncSoon(ctx, t, this);
    }

    public synchronized JSONObject markManualRegen(CarTelemetry t, String action) {
        if ("start".equalsIgnoreCase(action)) {
            if (activeRegenId < 0) startRegenRow(t, t != null ? t.effectiveDpfTempC() : -999f, "Manual Start");
        } else if ("stop".equalsIgnoreCase(action) || "finish".equalsIgnoreCase(action)) {
            if (activeRegenId >= 0) finalizeRegenRow(t, "COMPLETED", "User marked completed");
        } else {
            // Instant manual regen completion entry
            double odo = Math.max(resolveLiveOdometer(t), activeEndOdoKm);
            long now = System.currentTimeMillis();
            float tempC = t != null ? t.effectiveDpfTempC() : -999f;
            ContentValues cv = new ContentValues();
            cv.put("start_ts", now); cv.put("end_ts", now);
            cv.put("start_odo_km", odo); cv.put("end_odo_km", odo);
            cv.put("distance_km", 0.0); cv.put("duration_sec", 0);
            cv.put("peak_temp_c", tempC); cv.put("start_egt_c", tempC); cv.put("end_egt_c", tempC);
            cv.put("status", "MANUAL"); cv.put("trigger_reason", "User logged regen");
            getWritableDatabase().insert("dpf_regens", null, cv);
            if (t != null) {
                t.dpfLastRegenMs = now;
                t.dpfLastRegenOdoKm = odo;
                t.dpfRegenCount++;
                ctx.getSharedPreferences(PARK_PREFS, Context.MODE_PRIVATE).edit()
                        .putLong("dpf_last_regen_ms", now)
                        .putLong("dpf_last_regen_odo_bits", Double.doubleToRawLongBits(odo))
                        .putInt("dpf_regen_count", t.dpfRegenCount)
                        .apply();
            }
            logEvent("INFO", "DPF", String.format("Logged manual DPF regen @ %.0f km", odo));
            FirebaseCloudClient.requestCloudSyncSoon(ctx, t, this);
        }
        return getDpfSummaryJson(t, 0L);
    }

    public synchronized JSONObject getDtcSummaryJson(CarTelemetry t, long sinceMs) {
        JSONObject out = new JSONObject();
        try {
            out.put("milOn", t != null && t.obdMilOn);
            out.put("dtcCount", t != null ? t.obdDtcCount : -1);
            out.put("stored", t != null ? t.obdDtcStored : "");
            out.put("pending", t != null ? t.obdDtcPending : "");
            out.put("permanent", t != null ? t.obdDtcPermanent : "");
            out.put("canWarnings", t != null ? t.buildCanWarningsSummary() : "OK");
            out.put("distSinceClearKm", t != null ? t.obdDistSinceClearKm : -1);
            out.put("distMilKm", t != null ? t.obdDistMilKm : -1);
            out.put("readinessSummary", t != null ? t.obdReadinessSummary : "");
            out.put("readinessReady", t != null && t.obdReadinessReady);
            out.put("injectorStatus", t != null ? t.injectorStatus : "");
            out.put("storedDesc", t != null ? DtcLookup.describeCsv(t.obdDtcStored) : "");
            out.put("pendingDesc", t != null ? DtcLookup.describeCsv(t.obdDtcPending) : "");
            JSONArray arr = new JSONArray();
            try (Cursor c = getReadableDatabase().rawQuery(
                    "SELECT id,ts,code,status,mil_on,odometer_km,rpm,speed,coolant_c,note,COALESCE(freeze_frame,'') FROM dtc_history WHERE ts >= ? ORDER BY id DESC LIMIT 100",
                    new String[]{String.valueOf(sinceMs)})) {
                while (c.moveToNext()) {
                    JSONObject o = new JSONObject();
                    String codeStr = c.getString(2);
                    o.put("id", c.getLong(0)); o.put("ts", c.getLong(1));
                    o.put("code", codeStr); o.put("status", c.getString(3));
                    o.put("desc", DtcLookup.describe(codeStr));
                    o.put("milOn", c.getInt(4) == 1); o.put("odometerKm", c.getDouble(5));
                    o.put("rpm", c.getInt(6)); o.put("speed", c.getFloat(7));
                    o.put("coolantC", c.getFloat(8)); o.put("note", c.getString(9));
                    o.put("freezeFrame", c.getString(10));
                    arr.put(o);
                }
            }
            out.put("history", arr);
            out.put("freezeFrame", t != null ? t.obdFreezeFrame : "");
        } catch (Throwable ignored) {}
        return out;
    }

    public synchronized JSONObject getDpfSummaryJson(CarTelemetry t, long sinceMs) {
        JSONObject out = new JSONObject();
        try {
            double bestOdo = resolveLiveOdometer(t);
            double lastOdo = t != null ? t.dpfLastRegenOdoKm : 0.0;
            out.put("regenActive", t != null && t.dpfRegenActive);
            out.put("regenReason", t != null ? t.dpfRegenReason : "Idle");
            out.put("dpfTempC", t != null ? t.effectiveDpfTempC() : -999f);
            out.put("diffPressKpa", t != null ? t.obdDpfDiffPressKpa : -999f);
            out.put("peakTempC", t != null ? t.dpfPeakTempC : -999f);
            out.put("lastRegenMs", t != null ? t.dpfLastRegenMs : 0L);
            out.put("lastRegenOdoKm", lastOdo);
            out.put("kmSinceRegen", (bestOdo > 0 && lastOdo > 0 && bestOdo >= lastOdo) ? (bestOdo - lastOdo) : -1.0);
            out.put("regenCount", t != null ? t.dpfRegenCount : 0);
            JSONArray arr = new JSONArray();
            try (Cursor c = getReadableDatabase().rawQuery(
                    "SELECT id,start_ts,end_ts,start_odo_km,end_odo_km,distance_km,duration_sec,peak_temp_c,status,trigger_reason FROM dpf_regens WHERE end_ts >= ? ORDER BY id DESC LIMIT 60",
                    new String[]{String.valueOf(sinceMs)})) {
                while (c.moveToNext()) {
                    JSONObject o = new JSONObject();
                    o.put("id", c.getLong(0)); o.put("startMs", c.getLong(1)); o.put("endMs", c.getLong(2));
                    o.put("startOdoKm", c.getDouble(3)); o.put("endOdoKm", c.getDouble(4));
                    o.put("distanceKm", c.getDouble(5)); o.put("durationSec", c.getLong(6));
                    o.put("peakTempC", c.getFloat(7)); o.put("status", c.getString(8));
                    o.put("reason", c.getString(9));
                    arr.put(o);
                }
            }
            out.put("regens", arr);
        } catch (Throwable ignored) {}
        return out;
    }

    // ---- Fuel Refuel & Maintenance Expenses Ledger ----
    public synchronized long addRefuel(double odoKm, double liters, double pricePerL, double totalCost,
                                       boolean fullTank, String fuelType, String station, String notes) {
        return addRefuelAt(System.currentTimeMillis(), odoKm, liters, pricePerL, totalCost, fullTank, fuelType, station, notes);
    }

    public synchronized long addRefuelAt(long tsMs, double odoKm, double liters, double pricePerL, double totalCost,
                                         boolean fullTank, String fuelType, String station, String notes) {
        long cleanTs = tsMs > 0 ? tsMs : System.currentTimeMillis();
        double[] resolved = FuelCalcBinder.resolveRefuelTriple(liters, pricePerL, totalCost);
        double lit = resolved[0], p = resolved[1], tot = resolved[2];
        SQLiteDatabase db = getWritableDatabase();
        try (Cursor dup = db.rawQuery(
                "SELECT id FROM refuels WHERE CAST(ts/60000 AS INTEGER)=CAST(? AS INTEGER) AND CAST(ROUND(liters*100) AS INTEGER)=CAST(? AS INTEGER) LIMIT 1",
                new String[]{String.valueOf(cleanTs / 60000L), String.valueOf(Math.round(lit * 100.0))})) {
            if (dup.moveToFirst()) return dup.getLong(0);
        } catch (Throwable ignored) {}
        ContentValues cv = new ContentValues();
        cv.put("ts", cleanTs);
        cv.put("odometer_km", odoKm);
        cv.put("liters", lit);
        cv.put("price_per_liter", p);
        cv.put("total_cost", tot);
        cv.put("full_tank", fullTank ? 1 : 0);
        cv.put("fuel_type", fuelType == null ? "Diesel" : fuelType);
        cv.put("station", station == null ? "" : station);
        cv.put("notes", notes == null ? "" : notes);
        cv.put("updated_ms", System.currentTimeMillis());
        long id = db.insert("refuels", null, cv);
        if (p > 0.2 && !"Auto-Detected".equalsIgnoreCase(station)) {
            ctx.getSharedPreferences("passatb7_car_cfg", Context.MODE_PRIVATE)
                    .edit().putFloat("fuel_price", (float) p).apply();
        }
        if (odoKm > runningOdoKm) {
            runningOdoKm = odoKm;
            persistRunningOdo();
        }
        logEvent("INFO", "FUEL", String.format("Refuel %.1f L @ %.0f km (%.2f)", lit, odoKm, tot));
        FirebaseCloudClient.requestCloudSyncSoon(ctx, null, this);
        return id;
    }

    public synchronized void deleteRefuel(long id) {
        String docId = getRowCloudDocId("refuels", id);
        getWritableDatabase().delete("refuels", "id=?", new String[]{String.valueOf(id)});
        enqueuePendingCloudDelete("refuels/" + (!TextUtils.isEmpty(docId) ? docId : ("r_" + id)));
        FirebaseCloudClient.requestCloudSyncSoon(ctx, null, this);
    }

    private synchronized double estimateOdoAtMs(long targetTs) {
        try {
            if (targetTs <= 0L) return runningOdoKm;
            long dayEnd = targetTs;
            java.util.Calendar cal = java.util.Calendar.getInstance();
            cal.setTimeInMillis(targetTs);
            cal.set(java.util.Calendar.HOUR_OF_DAY, 23);
            cal.set(java.util.Calendar.MINUTE, 59);
            cal.set(java.util.Calendar.SECOND, 59);
            dayEnd = Math.max(targetTs, cal.getTimeInMillis());
            SQLiteDatabase db = getReadableDatabase();
            java.util.List<long[]> tList = new java.util.ArrayList<>();
            java.util.List<Double> dList = new java.util.ArrayList<>();
            try (Cursor c = db.rawQuery("SELECT start_ms, distance_km FROM trips WHERE start_ms > 0 ORDER BY start_ms ASC", null)) {
                double cum = 0.0;
                while (c.moveToNext()) {
                    tList.add(new long[]{c.getLong(0)});
                    cum += Math.max(0.0, c.getDouble(1));
                    dList.add(cum);
                }
            }
            java.util.List<double[]> anchors = new java.util.ArrayList<>();
            try (Cursor c = db.rawQuery("SELECT ts, odometer_km FROM refuels WHERE ts > 0 AND odometer_km > 0", null)) {
                while (c.moveToNext()) anchors.add(new double[]{c.getLong(0), c.getDouble(1), 1.0});
            }
            try (Cursor c = db.rawQuery("SELECT ts, odometer_km FROM expenses WHERE ts > 0 AND odometer_km > 0", null)) {
                while (c.moveToNext()) anchors.add(new double[]{c.getLong(0), c.getDouble(1), 0.0});
            }
            try (Cursor c = db.rawQuery(
                    "SELECT CASE WHEN end_ms>0 THEN end_ms ELSE start_ms END, end_odo_km FROM trips "
                            + "WHERE end_odo_km > 0 AND UPPER(COALESCE(odo_source,'')) IN ('CAN','OBD')", null)) {
                while (c.moveToNext()) anchors.add(new double[]{c.getLong(0), c.getDouble(1), 1.0});
            }
            if (runningOdoKm > 0.0) anchors.add(new double[]{System.currentTimeMillis(), runningOdoKm, 1.0});
            java.util.Collections.sort(anchors, new java.util.Comparator<double[]>() {
                @Override public int compare(double[] a, double[] b) {
                    int cp = Double.compare(a[0], b[0]);
                    return cp != 0 ? cp : Double.compare(a[1], b[1]);
                }
            });
            double minLaterTrusted = Double.MAX_VALUE;
            boolean[] drop = new boolean[anchors.size()];
            for (int i = anchors.size() - 1; i >= 0; i--) {
                double[] a = anchors.get(i);
                if (a[2] < 0.5 && a[1] > minLaterTrusted + 5.0) drop[i] = true;
                else if (a[2] > 0.5 && a[1] < minLaterTrusted) minLaterTrusted = a[1];
            }
            java.util.List<double[]> clean = new java.util.ArrayList<>();
            double fl = 0.0;
            for (int i = 0; i < anchors.size(); i++) {
                if (drop[i]) continue;
                double[] a = anchors.get(i);
                if (a[1] + 5.0 < fl) continue;
                clean.add(a);
                if (a[1] > fl) fl = a[1];
            }
            if (clean.isEmpty()) return runningOdoKm;
            double cumAtTarget = 0.0;
            for (int i = 0; i < tList.size(); i++) {
                if (tList.get(i)[0] <= dayEnd) cumAtTarget = dList.get(i);
                else break;
            }
            if (dayEnd <= (long) clean.get(0)[0]) return Math.round(clean.get(0)[1]);
            double[] last = clean.get(clean.size() - 1);
            if (dayEnd >= (long) last[0]) return Math.round(last[1]);
            for (int i = 0; i < clean.size() - 1; i++) {
                double[] a = clean.get(i), b = clean.get(i + 1);
                if (dayEnd <= (long) b[0]) {
                    double cumA = 0.0, cumB = 0.0;
                    for (int j = 0; j < tList.size(); j++) {
                        long tms = tList.get(j)[0];
                        if (tms <= (long) a[0]) cumA = dList.get(j);
                        if (tms <= (long) b[0]) cumB = dList.get(j);
                        else break;
                    }
                    double tsp = cumB - cumA;
                    double osp = Math.max(0.0, b[1] - a[1]);
                    double res = tsp > 0.1 ? a[1] + osp * ((cumAtTarget - cumA) / tsp) : a[1];
                    return Math.round(res);
                }
            }
            return Math.round(runningOdoKm);
        } catch (Throwable ignored) {}
        return runningOdoKm;
    }

    public synchronized long addExpense(String category, String title, double odoKm, double cost,
                                        double nextDueKm, String notes, String photoPath) {
        return addExpenseAt(System.currentTimeMillis(), category, title, odoKm, cost, nextDueKm, notes, photoPath);
    }

    public synchronized long addExpenseAt(long tsMs, String category, String title, double odoKm, double cost,
                                          double nextDueKm, String notes, String photoPath) {
        long cleanTs = tsMs > 0 ? tsMs : System.currentTimeMillis();
        if (odoKm <= 0.0) odoKm = estimateOdoAtMs(cleanTs);
        String cleanTitle = title == null ? "" : title.trim();
        SQLiteDatabase db = getWritableDatabase();
        try (Cursor dup = db.rawQuery(
                "SELECT id FROM expenses WHERE CAST(ts/60000 AS INTEGER)=CAST(? AS INTEGER) AND LOWER(TRIM(title))=LOWER(TRIM(?)) LIMIT 1",
                new String[]{String.valueOf(cleanTs / 60000L), cleanTitle})) {
            if (dup.moveToFirst()) return dup.getLong(0);
        } catch (Throwable ignored) {}
        ContentValues cv = new ContentValues();
        cv.put("ts", cleanTs);
        cv.put("category", category == null ? "Service" : category);
        cv.put("title", cleanTitle);
        cv.put("odometer_km", odoKm);
        cv.put("cost", cost);
        cv.put("next_due_km", nextDueKm);
        cv.put("next_due_ts", 0L);
        cv.put("notes", notes == null ? "" : notes);
        cv.put("photo_path", photoPath == null ? "" : photoPath);
        cv.put("updated_ms", System.currentTimeMillis());
        long id = db.insert("expenses", null, cv);
        if (odoKm > runningOdoKm) {
            runningOdoKm = odoKm;
            persistRunningOdo();
        }
        logEvent("INFO", "GARAGE", "Expense [" + category + "] " + cleanTitle + " = " + cost);
        FirebaseCloudClient.requestCloudSyncSoon(ctx, null, this);
        return id;
    }

    public synchronized void deleteExpense(long id) {
        String docId = getRowCloudDocId("expenses", id);
        getWritableDatabase().delete("expenses", "id=?", new String[]{String.valueOf(id)});
        enqueuePendingCloudDelete("expenses/" + (!TextUtils.isEmpty(docId) ? docId : ("e_" + id)));
        FirebaseCloudClient.requestCloudSyncSoon(ctx, null, this);
    }

    public synchronized GarageSummary getGarageSummary(CarTelemetry t) {
        GarageSummary g = new GarageSummary();
        SQLiteDatabase db = getReadableDatabase();
        double maxOdo = 0.0;
        double fuelForSpan = 0.0;
        double costForSpan = 0.0;
        double firstOdo = -1.0;

        try (Cursor c = db.rawQuery(
                "SELECT odometer_km, liters, total_cost, full_tank FROM refuels ORDER BY odometer_km ASC, ts ASC", null)) {
            while (c.moveToNext()) {
                double odo = c.getDouble(0);
                double lit = c.getDouble(1);
                double cost = c.getDouble(2);
                g.refuelCount++;
                g.totalLiters += lit;
                g.totalFuelCost += cost;
                if (odo > 0) {
                    if (odo > maxOdo) maxOdo = odo;
                    if (firstOdo < 0) firstOdo = odo;
                    else {
                        fuelForSpan += lit;
                        costForSpan += cost;
                    }
                }
            }
        } catch (Throwable ignored) {}

        if (t != null && t.canTotalMileageKm > maxOdo) maxOdo = t.canTotalMileageKm;
        g.latestOdometerKm = maxOdo;
        if (firstOdo > 0 && maxOdo > firstOdo) {
            double spanKm = maxOdo - firstOdo;
            if (spanKm >= 10.0) {
                g.avgL100 = (fuelForSpan / spanKm) * 100.0;
                g.fuelCostPer100Km = (costForSpan / spanKm) * 100.0;
            }
        }

        try (Cursor c = db.rawQuery("SELECT COUNT(*), COALESCE(SUM(cost),0) FROM expenses", null)) {
            if (c.moveToFirst()) {
                g.expenseCount = c.getInt(0);
                g.totalServiceCost = c.getDouble(1);
            }
        } catch (Throwable ignored) {}
        if (firstOdo > 0 && maxOdo > firstOdo + 10.0) {
            g.totalCostPerKm = (costForSpan + g.totalServiceCost) / (maxOdo - firstOdo);
        } else if (g.fuelCostPer100Km > 0) {
            g.totalCostPerKm = g.fuelCostPer100Km / 100.0;
        }

        try (Cursor c = db.rawQuery(
                "SELECT title, next_due_km FROM expenses WHERE next_due_km > 0 ORDER BY next_due_km ASC LIMIT 1", null)) {
            if (c.moveToFirst()) {
                g.nextServiceTitle = c.getString(0);
                double due = c.getDouble(1);
                g.nextServiceKmLeft = g.latestOdometerKm > 0 ? (due - g.latestOdometerKm) : due;
            }
        } catch (Throwable ignored) {}
        try (Cursor c = db.rawQuery(
                "SELECT title, next_due_km FROM service_items WHERE next_due_km > 0 ORDER BY next_due_km ASC LIMIT 1", null)) {
            if (c.moveToFirst()) {
                double due = c.getDouble(1);
                double left = g.latestOdometerKm > 0 ? (due - g.latestOdometerKm) : due;
                if (g.nextServiceTitle.isEmpty() || left < g.nextServiceKmLeft) {
                    g.nextServiceTitle = c.getString(0);
                    g.nextServiceKmLeft = left;
                }
            }
        } catch (Throwable ignored) {}
        return g;
    }

    public synchronized JSONObject getGarageJson(CarTelemetry t) {
        JSONObject out = new JSONObject();
        try {
            GarageSummary s = getGarageSummary(t);
            out.put("totalLiters", s.totalLiters);
            out.put("totalFuelCost", s.totalFuelCost);
            out.put("totalServiceCost", s.totalServiceCost);
            out.put("avgL100", s.avgL100);
            out.put("fuelCostPer100", s.fuelCostPer100Km);
            out.put("totalCostPerKm", s.totalCostPerKm);
            out.put("latestOdometerKm", s.latestOdometerKm);
            out.put("refuelCount", s.refuelCount);
            out.put("expenseCount", s.expenseCount);
            out.put("nextServiceTitle", s.nextServiceTitle);
            out.put("nextServiceKmLeft", s.nextServiceKmLeft);

            // All-time tracking totals since start (GPS/OBD Trips)
            int tCnt = 0;
            long tFirst = 0L, tDrvSec = 0L, tIdlSec = 0L;
            double tDistKm = 0.0, tFuelL = 0.0, tDrvFuelL = 0.0, tIdlFuelL = 0.0;
            try (Cursor tc = getReadableDatabase().rawQuery(
                    "SELECT COUNT(*), COALESCE(MIN(start_ms),0), COALESCE(SUM(distance_km),0), "
                            + "COALESCE(SUM(CASE WHEN drive_sec > 0 THEN drive_sec WHEN duration_sec > idle_sec THEN duration_sec - idle_sec ELSE 0 END),0), "
                            + "COALESCE(SUM(idle_sec),0), COALESCE(SUM(fuel_l),0), COALESCE(SUM(drive_fuel_l),0), COALESCE(SUM(idle_fuel_l),0) FROM trips", null)) {
                if (tc.moveToFirst()) {
                    tCnt = tc.getInt(0);
                    tFirst = tc.getLong(1);
                    tDistKm = tc.getDouble(2);
                    tDrvSec = tc.getLong(3);
                    tIdlSec = tc.getLong(4);
                    tFuelL = tc.getDouble(5);
                    tDrvFuelL = tc.getDouble(6);
                    tIdlFuelL = tc.getDouble(7);
                }
            } catch (Throwable ignored) {}
            try {
                String rawHist = getKv("cloud_hist_trips_json", "");
                if (!TextUtils.isEmpty(rawHist)) {
                    JSONArray hist = new JSONArray(rawHist);
                    java.text.SimpleDateFormat df = new java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US);
                    java.util.HashSet<String> realDays = new java.util.HashSet<>();
                    try (Cursor dc = getReadableDatabase().rawQuery("SELECT start_ms FROM trips WHERE start_ms > 0", null)) {
                        while (dc.moveToNext()) realDays.add(df.format(new java.util.Date(dc.getLong(0))));
                    } catch (Throwable ignored) {}
                    for (int i = 0; i < hist.length(); i++) {
                        JSONObject h = hist.optJSONObject(i);
                        if (h == null) continue;
                        long sm = h.optLong("startMs", 0L);
                        if (sm <= 0L || realDays.contains(df.format(new java.util.Date(sm)))) continue;
                        tCnt++;
                        tDistKm += Math.max(0.0, h.optDouble("distanceKm", 0.0));
                        tDrvSec += Math.max(0L, h.optLong("driveSec", h.optLong("durationSec", 0L)));
                        tIdlSec += Math.max(0L, h.optLong("idleSec", 0L));
                        tFuelL += Math.max(0.0, h.optDouble("fuelLiters", 0.0));
                        tDrvFuelL += Math.max(0.0, h.optDouble("driveFuelL", h.optDouble("fuelLiters", 0.0)));
                        tIdlFuelL += Math.max(0.0, h.optDouble("idleFuelL", 0.0));
                        if (tFirst == 0L || sm < tFirst) tFirst = sm;
                    }
                }
            } catch (Throwable ignored) {}
            out.put("trackTrips", tCnt);
            out.put("trackFirstTs", tFirst);
            out.put("trackDistanceKm", tDistKm);
            out.put("trackDriveSec", tDrvSec);
            out.put("trackIdleSec", tIdlSec);
            out.put("trackFuelLiters", tFuelL);
            out.put("trackDriveFuelL", tDrvFuelL);
            out.put("trackIdleFuelL", tIdlFuelL);
            out.put("trackAvgL100", tDistKm > 0.1 && tFuelL > 0 ? (tFuelL / tDistKm) * 100.0 : 0.0);
            out.put("trackKmPerL", tFuelL > 0.01 && tDistKm > 0 ? (tDistKm / tFuelL) : 0.0);
            out.put("vehicleProfile", getVehicleProfileJson());

            // Auto Fuel-Multiplier Calibration comparing >=2 Full-Tank refuels vs logged OBD fuel
            double firstFullOdo = -1.0, lastFullOdo = -1.0, fullSpanLiters = 0.0;
            try (Cursor c = getReadableDatabase().rawQuery(
                    "SELECT odometer_km, liters FROM refuels WHERE full_tank=1 AND odometer_km > 0 ORDER BY odometer_km ASC, ts ASC", null)) {
                while (c.moveToNext()) {
                    double odo = c.getDouble(0);
                    double lit = c.getDouble(1);
                    if (firstFullOdo < 0) firstFullOdo = odo;
                    else {
                        fullSpanLiters += lit;
                        lastFullOdo = odo;
                    }
                }
            } catch (Throwable ignored) {}
            if (firstFullOdo > 0 && lastFullOdo > firstFullOdo + 50.0 && fullSpanLiters > 2.0) {
                try (Cursor tc = getReadableDatabase().rawQuery(
                        "SELECT COALESCE(SUM(fuel_l),0) FROM trips WHERE end_odo_km >= ? AND start_odo_km <= ?",
                        new String[]{String.valueOf(firstFullOdo), String.valueOf(lastFullOdo)})) {
                    if (tc.moveToFirst()) {
                        double obdSpanL = tc.getDouble(0);
                        if (obdSpanL >= 3.0) {
                            double ratio = fullSpanLiters / obdSpanL;
                            if (ratio >= 0.70 && ratio <= 1.40) {
                                out.put("suggestedFuelCal", ratio);
                                out.put("pumpSpanLiters", fullSpanLiters);
                                out.put("obdSpanLiters", obdSpanL);
                            }
                        }
                    }
                } catch (Throwable ignored) {}
            }

            JSONArray refuels = new JSONArray();
            double prevOdo = -1.0;
            try (Cursor c = getReadableDatabase().rawQuery(
                    "SELECT id,ts,odometer_km,liters,price_per_liter,total_cost,full_tank,fuel_type,station,notes,COALESCE(cloud_doc_id,'') FROM refuels ORDER BY ts DESC LIMIT 80", null)) {
                while (c.moveToNext()) {
                    JSONObject r = new JSONObject();
                    r.put("id", c.getLong(0)); r.put("ts", c.getLong(1));
                    r.put("odometerKm", c.getDouble(2)); r.put("liters", c.getDouble(3));
                    r.put("pricePerL", c.getDouble(4)); r.put("totalCost", c.getDouble(5));
                    r.put("fullTank", c.getInt(6) == 1); r.put("fuelType", c.getString(7));
                    r.put("station", c.getString(8)); r.put("notes", c.getString(9));
                    String cd = c.getString(10);
                    if (!TextUtils.isEmpty(cd)) r.put("_docId", cd);
                    refuels.put(r);
                }
            }
            for (int i = refuels.length() - 1; i >= 0; i--) {
                JSONObject r = refuels.getJSONObject(i);
                double odo = r.optDouble("odometerKm", 0.0);
                double lit = r.optDouble("liters", 0.0);
                double l100 = 0.0;
                if (prevOdo > 0 && odo > prevOdo + 5.0 && lit > 0) {
                    l100 = (lit / (odo - prevOdo)) * 100.0;
                }
                r.put("calcL100", l100);
                if (odo > 0) prevOdo = odo;
            }
            out.put("refuels", refuels);

            JSONArray expenses = new JSONArray();
            try (Cursor c = getReadableDatabase().rawQuery(
                    "SELECT id,ts,category,title,odometer_km,cost,next_due_km,notes,photo_path,COALESCE(cloud_doc_id,'') FROM expenses ORDER BY ts DESC LIMIT 80", null)) {
                while (c.moveToNext()) {
                    JSONObject e = new JSONObject();
                    e.put("id", c.getLong(0)); e.put("ts", c.getLong(1));
                    e.put("category", c.getString(2)); e.put("title", c.getString(3));
                    e.put("odometerKm", c.getDouble(4)); e.put("cost", c.getDouble(5));
                    e.put("nextDueKm", c.getDouble(6)); e.put("notes", c.getString(7));
                    e.put("photoPath", c.getString(8) == null ? "" : c.getString(8));
                    String cd = c.getString(9);
                    if (!TextUtils.isEmpty(cd)) e.put("_docId", cd);
                    expenses.put(e);
                }
            }
            out.put("expenses", expenses);
        } catch (Throwable ignored) {}
        return out;
    }

    private void putKv(String k, String v) {
        ContentValues cv = new ContentValues();
        cv.put("k", k);
        cv.put("v", v == null ? "" : v);
        getWritableDatabase().insertWithOnConflict("kv_store", null, cv, SQLiteDatabase.CONFLICT_REPLACE);
    }

    private String getKv(String k, String def) {
        try (Cursor c = getReadableDatabase().rawQuery("SELECT v FROM kv_store WHERE k=?", new String[]{k})) {
            if (c.moveToFirst()) return c.getString(0);
        } catch (Throwable ignored) {}
        return def;
    }

    public synchronized JSONObject getVehicleProfileJson() {
        JSONObject p = new JSONObject();
        try {
            String raw = getKv("vehicle_profile", "");
            if (!TextUtils.isEmpty(raw)) p = new JSONObject(raw);
            if (!p.has("makeModel") || TextUtils.isEmpty(p.optString("makeModel"))) {
                p.put("makeModel", "VW Passat B7 2.0 TDI 130kW DSG");
            }
            if (!p.has("year")) p.put("year", "2013");
            if (!p.has("engineCode") || TextUtils.isEmpty(p.optString("engineCode"))) {
                p.put("engineCode", "CFGC 1968 ccm · 130 kW · Euro 5");
            }
            if (!p.has("color")) p.put("color", "Black");
            if (!p.has("curbWeightKg")) p.put("curbWeightKg", 1484);
        } catch (Throwable ignored) {}
        return p;
    }

    public synchronized JSONObject saveVehicleProfileJson(JSONObject in) {
        return saveVehicleProfileJson(in, true);
    }

    public synchronized JSONObject saveVehicleProfileJson(JSONObject in, boolean logChange) {
        JSONObject cur = getVehicleProfileJson();
        if (in != null) {
            try {
                boolean changed = false;
                java.util.Iterator<String> it = in.keys();
                while (it.hasNext()) {
                    String k = it.next();
                    if ("updatedMs".equals(k) || "ok".equals(k)) continue;
                    Object nv = in.get(k);
                    Object ov = cur.opt(k);
                    if (!String.valueOf(nv).equals(String.valueOf(ov))) {
                        changed = true;
                    }
                    cur.put(k, nv);
                }
                if (changed || !cur.has("updatedMs")) {
                    cur.put("updatedMs", System.currentTimeMillis());
                    putKv("vehicle_profile", cur.toString());
                    if (logChange) {
                        logEvent("INFO", "GARAGE", "Updated Vehicle Profile & Purchase History");
                        FirebaseCloudClient.requestCloudSyncSoon(ctx, null, this);
                    }
                }
            } catch (Throwable ignored) {}
        }
        return cur;
    }

    public synchronized void syncObdVinIfEmpty(String vin) {
        if (TextUtils.isEmpty(vin) || vin.trim().length() < 10) return;
        try {
            JSONObject cur = getVehicleProfileJson();
            if (TextUtils.isEmpty(cur.optString("vin", "").trim())) {
                cur.put("vin", vin.trim().toUpperCase(java.util.Locale.US));
                saveVehicleProfileJson(cur, false);
            }
        } catch (Throwable ignored) {}
    }

    public synchronized JSONObject importHistoryJsonOrCsv(JSONObject payload) {
        JSONObject res = new JSONObject();
        int cnt = 0;
        try {
            if (payload == null) {
                res.put("ok", false);
                res.put("imported", 0);
                return res;
            }
            if (payload.has("profile")) {
                saveVehicleProfileJson(payload.optJSONObject("profile"));
                cnt++;
            }
            if (payload.has("trips") || payload.has("garage")) {
                cnt += restoreBackupJson(payload);
            }
            JSONArray refs = payload.optJSONArray("refuels");
            if (refs != null) {
                for (int i = 0; i < refs.length(); i++) {
                    JSONObject r = refs.optJSONObject(i);
                    if (r == null) continue;
                    long ts = r.optLong("ts", 0L);
                    if (ts <= 0) ts = parseFlexibleDateMs(r.optString("date", ""));
                    addRefuelAt(ts, r.optDouble("odometerKm", 0.0), r.optDouble("liters", 0.0),
                            r.optDouble("pricePerL", 0.0), r.optDouble("totalCost", 0.0),
                            r.optBoolean("fullTank", true), r.optString("fuelType", "Diesel"),
                            r.optString("station", ""), r.optString("notes", "Imported"));
                    cnt++;
                }
            }
            JSONArray exps = payload.optJSONArray("expenses");
            if (exps != null) {
                for (int i = 0; i < exps.length(); i++) {
                    JSONObject e = exps.optJSONObject(i);
                    if (e == null) continue;
                    long ts = e.optLong("ts", 0L);
                    if (ts <= 0) ts = parseFlexibleDateMs(e.optString("date", ""));
                    addExpenseAt(ts, e.optString("category", "Service"), e.optString("title", "History Entry"),
                            e.optDouble("odometerKm", 0.0), e.optDouble("cost", 0.0),
                            e.optDouble("nextDueKm", 0.0), e.optString("notes", ""), e.optString("photoPath", ""));
                    cnt++;
                }
            }
            JSONArray hist = payload.optJSONArray("history");
            if (hist != null) {
                for (int i = 0; i < hist.length(); i++) {
                    JSONObject h = hist.optJSONObject(i);
                    if (h == null) continue;
                    String type = h.optString("type", "service").toLowerCase(java.util.Locale.US);
                    long ts = h.optLong("ts", 0L);
                    if (ts <= 0) ts = parseFlexibleDateMs(h.optString("date", ""));
                    if ("purchase".equals(type)) {
                        JSONObject prof = new JSONObject();
                        prof.put("purchaseDate", h.optString("date", ""));
                        prof.put("purchasePrice", h.optDouble("cost", 0.0));
                        prof.put("purchaseOdoKm", h.optDouble("odometerKm", 0.0));
                        prof.put("purchasePlace", h.optString("location", h.optString("station", "")));
                        prof.put("notes", h.optString("notes", ""));
                        saveVehicleProfileJson(prof);
                        if (h.optDouble("cost", 0.0) > 0) {
                            addExpenseAt(ts, "Purchase", h.optString("title", "Vehicle Purchase"),
                                    h.optDouble("odometerKm", 0.0), h.optDouble("cost", 0.0), 0.0,
                                    h.optString("location", "") + " " + h.optString("notes", ""), "");
                        }
                        cnt++;
                    } else if ("refuel".equals(type)) {
                        addRefuelAt(ts, h.optDouble("odometerKm", 0.0), h.optDouble("liters", 0.0),
                                h.optDouble("pricePerL", 0.0), h.optDouble("cost", 0.0), true,
                                h.optString("category", "Diesel"), h.optString("location", h.optString("station", "")),
                                h.optString("notes", ""));
                        cnt++;
                    } else {
                        addExpenseAt(ts, h.optString("category", "Service"), h.optString("title", type),
                                h.optDouble("odometerKm", 0.0), h.optDouble("cost", 0.0),
                                h.optDouble("nextDueKm", 0.0),
                                (h.optString("location", "") + " " + h.optString("notes", "")).trim(), "");
                        cnt++;
                    }
                }
            }
            String csv = payload.optString("csv", "");
            if (!TextUtils.isEmpty(csv)) {
                String[] lines = csv.split("\\r?\\n");
                for (String rawLine : lines) {
                    String line = rawLine.trim();
                    if (line.isEmpty() || line.startsWith("#")) continue;
                    if (line.toLowerCase(java.util.Locale.US).startsWith("date,") || line.toLowerCase(java.util.Locale.US).startsWith("date;")) continue;
                    String sep = line.contains(";") && !line.contains(",") ? ";" : ",";
                    String[] cols = line.split(sep, -1);
                    if (cols.length < 3) continue;
                    String dt = cols[0].trim();
                    long ts = parseFlexibleDateMs(dt);
                    String type = cols.length > 1 ? cols[1].trim().toLowerCase(java.util.Locale.US) : "service";
                    String cat = cols.length > 2 ? cols[2].trim() : "Service";
                    String title = cols.length > 3 ? cols[3].trim() : "Imported Entry";
                    double odo = cols.length > 4 ? parseDoubleSafe(cols[4], 0.0) : 0.0;
                    double lit = cols.length > 5 ? parseDoubleSafe(cols[5], 0.0) : 0.0;
                    double cost = cols.length > 6 ? parseDoubleSafe(cols[6], 0.0) : 0.0;
                    String loc = cols.length > 7 ? cols[7].trim() : "";
                    double due = cols.length > 8 ? parseDoubleSafe(cols[8], 0.0) : 0.0;
                    String notes = cols.length > 9 ? cols[9].trim() : "";
                    if ("purchase".equals(type)) {
                        JSONObject prof = new JSONObject();
                        if (!dt.isEmpty()) prof.put("purchaseDate", dt);
                        if (cost > 0) prof.put("purchasePrice", cost);
                        if (odo > 0) prof.put("purchaseOdoKm", odo);
                        if (!loc.isEmpty()) prof.put("purchasePlace", loc);
                        if (!notes.isEmpty()) prof.put("notes", notes);
                        saveVehicleProfileJson(prof);
                        if (cost > 0) {
                            addExpenseAt(ts, "Purchase", title.isEmpty() ? "Vehicle Purchase" : title, odo, cost, 0.0,
                                    (loc + " " + notes).trim(), "");
                        }
                        cnt++;
                    } else if ("refuel".equals(type)) {
                        addRefuelAt(ts, odo, lit, 0.0, cost, true, cat.isEmpty() ? "Diesel" : cat, loc, notes);
                        cnt++;
                    } else {
                        addExpenseAt(ts, cat.isEmpty() ? "Service" : cat, title, odo, cost, due,
                                (loc.isEmpty() ? notes : (loc + (notes.isEmpty() ? "" : " · " + notes))), "");
                        cnt++;
                    }
                }
            }
            res.put("ok", true);
            res.put("imported", cnt);
            res.put("profile", getVehicleProfileJson());
        } catch (Throwable t) {
            try {
                res.put("ok", false);
                res.put("error", String.valueOf(t.getMessage()));
            } catch (Throwable ignored) {}
        }
        return res;
    }

    private static double parseDoubleSafe(String s, double def) {
        try {
            String clean = s == null ? "" : s.trim().replace(" ", "");
            return clean.isEmpty() ? def : Double.parseDouble(clean);
        } catch (Throwable ignored) { return def; }
    }

    public static long parseFlexibleDateMs(String s) {
        if (TextUtils.isEmpty(s)) return System.currentTimeMillis();
        String t = s.trim();
        try {
            if (t.matches("\\d{12,14}")) return Long.parseLong(t);
        } catch (Throwable ignored) {}
        String[] fmts = {"yyyy-MM-dd HH:mm", "yyyy-MM-dd", "dd.MM.yyyy HH:mm", "dd.MM.yyyy", "yyyy/MM/dd", "dd/MM/yyyy"};
        for (String f : fmts) {
            try {
                java.text.SimpleDateFormat sdf = new java.text.SimpleDateFormat(f, java.util.Locale.US);
                java.util.Date d = sdf.parse(t);
                if (d != null) return d.getTime();
            } catch (Throwable ignored) {}
        }
        return System.currentTimeMillis();
    }

    public synchronized boolean deleteTrip(long id) {
        SQLiteDatabase db = getWritableDatabase();
        db.beginTransaction();
        try {
            String docId = getRowCloudDocId("trips", id);
            db.delete("points", "trip_id=?", new String[]{String.valueOf(id)});
            int n = db.delete("trips", "id=?", new String[]{String.valueOf(id)});
            db.setTransactionSuccessful();
            if (n > 0) {
                enqueuePendingCloudDelete("trips/" + (!TextUtils.isEmpty(docId) ? docId : ("t_" + id)));
                enqueuePendingCloudDelete("trip_routes/r_" + id);
                FirebaseCloudClient.requestCloudSyncSoon(ctx, null, this);
                return true;
            }
        } catch (Throwable ignored) {
        } finally {
            db.endTransaction();
        }
        return false;
    }

    public synchronized void clearAll() {
        SQLiteDatabase db = getWritableDatabase();
        db.beginTransaction();
        try {
            try (Cursor c = db.rawQuery("SELECT id, COALESCE(cloud_doc_id,'') FROM trips", null)) {
                while (c.moveToNext()) {
                    long tid = c.getLong(0);
                    String cid = c.getString(1);
                    enqueuePendingCloudDelete("trips/" + (!TextUtils.isEmpty(cid) ? cid : ("t_" + tid)));
                    enqueuePendingCloudDelete("trip_routes/r_" + tid);
                }
            }
            db.delete("points", null, null);
            db.delete("trips", null, null);
            db.setTransactionSuccessful();
        } catch (Throwable ignored) {
        } finally {
            db.endTransaction();
        }
        activeTripId = -1L;
        activeCustomTag = "";
        logEvent("WARN", "TRIP", "Cleared all trips");
        FirebaseCloudClient.requestCloudSyncSoon(ctx, null, this);
    }

    /** Full JSON Backup Export (Trips summary + Refuels + Expenses + DPF + DTC + Perf + Geofences). */
    public synchronized JSONObject getBackupJson(CarTelemetry t) {
        JSONObject root = new JSONObject();
        try {
            root.put("version", DB_VER);
            root.put("exportedMs", System.currentTimeMillis());
            root.put("runningOdoKm", runningOdoKm);
            root.put("trips", listTripsJson(200));
            root.put("garage", getGarageJson(t));
            root.put("dpf", getDpfSummaryJson(t, 0L));
            root.put("dtc", getDtcSummaryJson(t, 0L));
            root.put("perf", getPerfSummaryJson(t));
            root.put("geofences", listGeofencesJson());
            root.put("vehicleProfile", getVehicleProfileJson());
        } catch (Throwable ignored) {}
        return root;
    }

    public synchronized int restoreBackupJson(JSONObject root) {
        if (root == null) return 0;
        int count = 0;
        SQLiteDatabase db = getWritableDatabase();
        db.beginTransaction();
        try {
            JSONArray trips = root.optJSONArray("trips");
            if (trips != null) {
                for (int i = 0; i < trips.length(); i++) {
                    JSONObject o = trips.optJSONObject(i);
                    if (o == null) continue;
                    boolean isImp = "Import".equalsIgnoreCase(o.optString("odoSource", "")) || o.optLong("id", 0L) >= 20000000L;
                    if (isImp) continue;
                    long sm = o.optLong("startMs");
                    if (sm > 0L && existsRow(db, "trips", "start_ms=?", new String[]{String.valueOf(sm)})) continue;
                    ContentValues cv = new ContentValues();
                    cv.put("start_ms", sm); cv.put("end_ms", o.optLong("endMs"));
                    cv.put("distance_km", o.optDouble("distanceKm")); cv.put("max_speed", o.optDouble("maxSpeed"));
                    cv.put("avg_speed", o.optDouble("avgSpeed")); cv.put("duration_sec", o.optLong("durationSec"));
                    cv.put("drive_sec", o.optLong("driveSec")); cv.put("idle_sec", o.optLong("idleSec"));
                    cv.put("max_rpm", o.optInt("maxRpm")); cv.put("max_coolant", o.optDouble("maxCoolant", -999));
                    cv.put("min_volt", o.optDouble("minVolt")); cv.put("max_volt", o.optDouble("maxVolt"));
                    cv.put("avg_fuel", o.optDouble("avgFuel")); cv.put("drive_fuel_l", o.optDouble("driveFuelL"));
                    cv.put("idle_fuel_l", o.optDouble("idleFuelL")); cv.put("fuel_l", o.optDouble("fuelLiters"));
                    cv.put("driving_score", o.optInt("drivingScore", 100));
                    cv.put("tag", o.optString("tag", "")); cv.put("elev_gain", o.optDouble("elevGainM", 0));
                    cv.put("start_odo_km", o.optDouble("startOdoKm")); cv.put("end_odo_km", o.optDouble("endOdoKm"));
                    cv.put("odo_source", o.optString("odoSource", "Backup"));
                    cv.put("active", 0);
                    db.insert("trips", null, cv);
                    count++;
                }
            }
            JSONObject gar = root.optJSONObject("garage");
            long restoreNow = System.currentTimeMillis();
            if (gar != null) {
                JSONArray refs = gar.optJSONArray("refuels");
                if (refs != null) {
                    for (int i = 0; i < refs.length(); i++) {
                        JSONObject r = refs.optJSONObject(i);
                        if (r == null) continue;
                        long rTs = r.optLong("ts");
                        if (rTs > 0L && existsRow(db, "refuels", "ts=?", new String[]{String.valueOf(rTs)})) continue;
                        ContentValues cv = new ContentValues();
                        cv.put("ts", rTs); cv.put("odometer_km", r.optDouble("odometerKm"));
                        cv.put("liters", r.optDouble("liters")); cv.put("price_per_liter", r.optDouble("pricePerL"));
                        cv.put("total_cost", r.optDouble("totalCost")); cv.put("full_tank", r.optBoolean("fullTank") ? 1 : 0);
                        cv.put("fuel_type", r.optString("fuelType", "Diesel"));
                        cv.put("station", r.optString("station", "")); cv.put("notes", r.optString("notes", ""));
                        cv.put("updated_ms", r.optLong("updatedMs", restoreNow));
                        db.insert("refuels", null, cv);
                        count++;
                    }
                }
                JSONArray exps = gar.optJSONArray("expenses");
                if (exps != null) {
                    for (int i = 0; i < exps.length(); i++) {
                        JSONObject e = exps.optJSONObject(i);
                        if (e == null) continue;
                        long eTs = e.optLong("ts");
                        String eTitle = e.optString("title", "");
                        if (eTs > 0L && existsRow(db, "expenses", "ts=? AND title=?", new String[]{String.valueOf(eTs), eTitle})) continue;
                        ContentValues cv = new ContentValues();
                        cv.put("ts", eTs); cv.put("category", e.optString("category", "Service"));
                        cv.put("title", eTitle); cv.put("odometer_km", e.optDouble("odometerKm"));
                        cv.put("cost", e.optDouble("cost")); cv.put("next_due_km", e.optDouble("nextDueKm"));
                        cv.put("notes", e.optString("notes", "")); cv.put("photo_path", e.optString("photoPath", ""));
                        cv.put("updated_ms", e.optLong("updatedMs", restoreNow));
                        db.insert("expenses", null, cv);
                        count++;
                    }
                }
            }
            JSONArray zs = root.optJSONArray("geofences");
            if (zs != null) {
                for (int i = 0; i < zs.length(); i++) {
                    JSONObject z = zs.optJSONObject(i);
                    if (z == null) continue;
                    String zName = z.optString("name", "Zone");
                    if (existsRow(db, "geofences", "name=?", new String[]{zName})) continue;
                    ContentValues cv = new ContentValues();
                    cv.put("name", zName); cv.put("lat", z.optDouble("lat"));
                    cv.put("lon", z.optDouble("lon")); cv.put("radius_m", z.optDouble("radiusM", 180));
                    cv.put("created_ts", z.optLong("createdTs", restoreNow));
                    cv.put("updated_ms", z.optLong("updatedMs", restoreNow));
                    db.insert("geofences", null, cv);
                    count++;
                }
            }
            if (root.has("vehicleProfile")) {
                saveVehicleProfileJson(root.optJSONObject("vehicleProfile"), false);
                count++;
            }
            db.setTransactionSuccessful();
        } catch (Throwable ignored) {
        } finally {
            db.endTransaction();
        }
        logEvent("INFO", "BACKUP", "Restored " + count + " records from JSON backup");
        return count;
    }

    public synchronized JSONObject listServiceChecklistJson(CarTelemetry t) {
        JSONObject out = new JSONObject();
        try {
            double odo = Math.max(resolveLiveOdometer(t), getGarageSummary(t).latestOdometerKm);
            out.put("odometerKm", odo);
            JSONArray arr = new JSONArray();
            try (Cursor c = getReadableDatabase().rawQuery(
                    "SELECT id,title,interval_km,last_odo_km,next_due_km,due_date,notes,COALESCE(updated_ms,0),COALESCE(cloud_doc_id,'') FROM service_items ORDER BY id ASC", null)) {
                while (c.moveToNext()) {
                    JSONObject o = new JSONObject();
                    double due = c.getDouble(4);
                    o.put("id", c.getLong(0));
                    o.put("title", c.getString(1));
                    o.put("intervalKm", c.getDouble(2));
                    o.put("lastOdoKm", c.getDouble(3));
                    o.put("nextDueKm", due);
                    o.put("kmLeft", (due > 0 && odo > 0) ? (due - odo) : -999999.0);
                    o.put("dueDate", c.getString(5));
                    o.put("notes", c.getString(6));
                    o.put("updatedMs", c.getLong(7));
                    String cd = c.getString(8);
                    if (!TextUtils.isEmpty(cd)) o.put("_docId", cd);
                    arr.put(o);
                }
            }
            out.put("items", arr);
        } catch (Throwable ignored) {}
        return out;
    }

    public synchronized JSONObject markServiceDoneJson(long id, String title, double odoKm, double intervalKm, double cost, String dueDate) {
        SQLiteDatabase db = getWritableDatabase();
        double curOdo = odoKm > 0 ? odoKm : runningOdoKm;
        double nextDue = intervalKm > 0 && curOdo > 0 ? (curOdo + intervalKm) : (intervalKm > 0 ? intervalKm : 0.0);
        ContentValues cv = new ContentValues();
        if (curOdo > 0) cv.put("last_odo_km", curOdo);
        cv.put("interval_km", intervalKm);
        cv.put("next_due_km", nextDue);
        if (dueDate != null) cv.put("due_date", dueDate);
        cv.put("updated_ms", System.currentTimeMillis());
        if (id > 0) {
            if (!TextUtils.isEmpty(title)) cv.put("title", title);
            db.update("service_items", cv, "id=?", new String[]{String.valueOf(id)});
        } else if (!TextUtils.isEmpty(title)) {
            cv.put("title", title);
            cv.put("notes", "");
            db.insert("service_items", null, cv);
        }
        if (cost > 0) {
            addExpense("Service / Checklist", TextUtils.isEmpty(title) ? "Scheduled Maintenance" : title, curOdo, cost, nextDue, "Service checklist", "");
        }
        FirebaseCloudClient.requestCloudSyncSoon(ctx, null, this);
        return listServiceChecklistJson(null);
    }

    public synchronized boolean deleteServiceItem(long id) {
        try {
            String docId = getRowCloudDocId("service_items", id);
            int n = getWritableDatabase().delete("service_items", "id=?", new String[]{String.valueOf(id)});
            if (n > 0) {
                enqueuePendingCloudDelete("service_items/" + (!TextUtils.isEmpty(docId) ? docId : ("s_" + id)));
                FirebaseCloudClient.requestCloudSyncSoon(ctx, null, this);
                return true;
            }
        } catch (Throwable ignored) {}
        return false;
    }

    public synchronized String getMechanicReportHtml(CarTelemetry t) {
        StringBuilder sb = new StringBuilder();
        double odo = t != null ? Math.max(resolveLiveOdometer(t), getGarageSummary(t).latestOdometerKm) : runningOdoKm;
        sb.append("<!doctype html><html><head><meta charset='utf-8'><meta name='viewport' content='width=device-width,initial-scale=1'>")
          .append("<title>VW Passat B7 2.0 TDI CFGC - Mechanic Report</title><style>")
          .append("body{font-family:system-ui,-apple-system,sans-serif;background:#f8fafc;color:#0f172a;margin:20px;line-height:1.45}")
          .append("h1{margin:0 0 4px;font-size:20px}h2{font-size:14px;text-transform:uppercase;color:#1e40af;border-bottom:1px solid #cbd5e1;padding-bottom:4px;margin-top:20px}")
          .append("table{width:100%;border-collapse:collapse;font-size:12px}th,td{border:1px solid #cbd5e1;padding:6px 8px;text-align:left}th{background:#e2e8f0}")
          .append(".ok{color:#047857;font-weight:700}.warn{color:#b91c1c;font-weight:700}</style></head><body>");
        sb.append("<h1>VW Passat B7 (2.0 TDI 130kW CFGC DSG) Diagnostic Health Report</h1>")
          .append("<div>Generated: ").append(new java.text.SimpleDateFormat("yyyy-MM-dd HH:mm", java.util.Locale.US).format(new java.util.Date()))
          .append(" &nbsp;|&nbsp; Odometer: <b>").append(String.format(java.util.Locale.US, "%.0f km", odo))
          .append("</b> &nbsp;|&nbsp; VIN: <b>").append(escHtml(t != null && !t.obdVin.isEmpty() ? t.obdVin : "--")).append("</b></div>");
        if (t != null) {
            sb.append("<h2>Live Engine, Turbo, DPF & Electrical</h2><table>")
              .append("<tr><th>ECU Readiness</th><td class='").append(t.obdReadinessReady ? "ok" : "warn").append("'>").append(escHtml(t.obdReadinessSummary)).append("</td></tr>")
              .append("<tr><th>MIL / DTCs</th><td class='").append(t.obdMilOn ? "warn" : "ok").append("'>MIL ").append(t.obdMilOn ? "ON" : "OFF")
              .append(" · Stored: ").append(escHtml(t.obdDtcStored.isEmpty() ? "None" : t.obdDtcStored))
              .append(" · Pending: ").append(escHtml(t.obdDtcPending.isEmpty() ? "None" : t.obdDtcPending)).append("</td></tr>")
              .append("<tr><th>Mode 02 Freeze-Frame</th><td>").append(escHtml(t.obdFreezeFrame.isEmpty() ? "None" : t.obdFreezeFrame)).append("</td></tr>")
              .append("<tr><th>Turbo / Boost Health</th><td>").append(escHtml(t.turboHealth)).append("</td></tr>")
              .append("<tr><th>DPF Status & Count</th><td>").append(t.dpfRegenCount).append(" regens · Last @ ")
              .append(String.format(java.util.Locale.US, "%.0f km", t.dpfLastRegenOdoKm)).append(" · ").append(escHtml(t.dpfAdvisorHint)).append("</td></tr>")
              .append("<tr><th>Cold Injector Watch</th><td>").append(escHtml(t.injectorStatus))
              .append(t.coldIdleJitterRpm >= 0 ? String.format(java.util.Locale.US, " (Jitter ±%.1f RPM, Rail ±%.1f bar)", t.coldIdleJitterRpm, t.coldRailRippleBar) : "").append("</td></tr>")
              .append("<tr><th>Battery Crank / Alt</th><td>Crank Min: ").append(t.lastCrankMinVolt > 1 ? String.format(java.util.Locale.US, "%.1f V (%s)", t.lastCrankMinVolt, escHtml(t.crankHealth)) : "--")
              .append(" · ").append(escHtml(t.altStatus)).append("</td></tr>")
              .append("</table>");
        }
        sb.append("<h2>DTC Fault Logger History</h2><table><tr><th>Date</th><th>Code</th><th>Description</th><th>Status</th><th>Odo</th><th>Freeze Frame</th></tr>");
        try (Cursor c = getReadableDatabase().rawQuery(
                "SELECT ts,code,status,odometer_km,COALESCE(freeze_frame,'') FROM dtc_history ORDER BY id DESC LIMIT 30", null)) {
            java.text.SimpleDateFormat df = new java.text.SimpleDateFormat("yyyy-MM-dd HH:mm", java.util.Locale.US);
            while (c.moveToNext()) {
                String code = c.getString(1);
                sb.append("<tr><td>").append(df.format(new java.util.Date(c.getLong(0)))).append("</td><td><b>").append(escHtml(code)).append("</b></td><td>")
                  .append(escHtml(DtcLookup.describe(code))).append("</td><td>").append(escHtml(c.getString(2))).append("</td><td>")
                  .append(String.format(java.util.Locale.US, "%.0f km", c.getDouble(3))).append("</td><td>")
                  .append(escHtml(c.getString(4))).append("</td></tr>");
            }
        } catch (Throwable ignored) {}
        sb.append("</table><h2>DPF Regens (Latest 15)</h2><table><tr><th>Date</th><th>Status</th><th>Start -> End Odo</th><th>Dist</th><th>Peak °C</th></tr>");
        try (Cursor c = getReadableDatabase().rawQuery(
                "SELECT start_ts,status,start_odo_km,end_odo_km,distance_km,peak_temp_c FROM dpf_regens ORDER BY id DESC LIMIT 15", null)) {
            java.text.SimpleDateFormat df = new java.text.SimpleDateFormat("yyyy-MM-dd HH:mm", java.util.Locale.US);
            while (c.moveToNext()) {
                sb.append("<tr><td>").append(df.format(new java.util.Date(c.getLong(0)))).append("</td><td>").append(escHtml(c.getString(1))).append("</td><td>")
                  .append(String.format(java.util.Locale.US, "%.0f -> %.0f km", c.getDouble(2), c.getDouble(3))).append("</td><td>")
                  .append(String.format(java.util.Locale.US, "%.1f km", c.getDouble(4))).append("</td><td>")
                  .append(c.getFloat(5) > -40 ? String.format(java.util.Locale.US, "%.0f°C", c.getFloat(5)) : "--").append("</td></tr>");
            }
        } catch (Throwable ignored) {}
        sb.append("</table></body></html>");
        return sb.toString();
    }

    // ---- Complete Cloud Export & Idempotent Restore Helpers ----
    public synchronized JSONObject getCarSettingsJson(CarTelemetry t) {
        JSONObject o = new JSONObject();
        try {
            SharedPreferences sp = ctx.getSharedPreferences("passatb7_car_cfg", Context.MODE_PRIVATE);
            o.put("currencyCode", sp.getString("currency_code", "BAM"));
            o.put("currencySymbol", sp.getString("currency_sym", "KM"));
            o.put("fuelPrice", (double) sp.getFloat("fuel_price", 2.45f));
            o.put("tankCapacityL", (double) sp.getFloat("tank_l", 70.0f));
            o.put("tankCalOffsetPct", (double) sp.getFloat("tank_cal", 0.0f));
            o.put("fuelCalFactor", (double) sp.getFloat("fuel_cal", 1.0f));
            o.put("galaEnabled", sp.getBoolean("gala_on", true));
            o.put("speedLimitWarnKmh", sp.getInt("spd_lim", 0));
            o.put("engineDisplacementL", (double) sp.getFloat("disp_l", 2.0f));
            o.put("isDiesel", sp.getBoolean("diesel", true));
            o.put("obdMac", ObdMonitor.getSavedMac(ctx));
            o.put("ttsEnabled", TtsAnnouncer.isEnabled(ctx));
            o.put("hudEnabled", t != null && t.hudEnabled);
            o.put("runningOdoKm", runningOdoKm);
            o.put("updatedMs", sp.getLong("cfg_updated_ms", System.currentTimeMillis()));
        } catch (Throwable ignored) {}
        return o;
    }

    public synchronized void applyCarSettingsJson(JSONObject s, CarTelemetry t) {
        applyCarSettingsJson(s, t, false);
    }

    public synchronized void applyCarSettingsJson(JSONObject s, CarTelemetry t, boolean fromCloud) {
        if (s == null) return;
        SharedPreferences sp = ctx.getSharedPreferences("passatb7_car_cfg", Context.MODE_PRIVATE);
        long localTs = sp.getLong("cfg_updated_ms", 0L);
        long cloudTs = s.optLong("updatedMs", 0L);
        if (fromCloud && localTs > 0L && cloudTs > 0L && cloudTs < localTs) return;
        long nextTs = fromCloud && cloudTs > 0L ? cloudTs : System.currentTimeMillis();
        sp.edit()
                .putString("currency_code", s.optString("currencyCode", sp.getString("currency_code", "BAM")))
                .putString("currency_sym", s.optString("currencySymbol", sp.getString("currency_sym", "KM")))
                .putFloat("fuel_price", (float) s.optDouble("fuelPrice", sp.getFloat("fuel_price", 2.45f)))
                .putFloat("tank_l", (float) s.optDouble("tankCapacityL", sp.getFloat("tank_l", 70.0f)))
                .putFloat("tank_cal", (float) s.optDouble("tankCalOffsetPct", sp.getFloat("tank_cal", 0.0f)))
                .putFloat("fuel_cal", (float) s.optDouble("fuelCalFactor", sp.getFloat("fuel_cal", 1.0f)))
                .putBoolean("gala_on", s.optBoolean("galaEnabled", sp.getBoolean("gala_on", true)))
                .putInt("spd_lim", s.optInt("speedLimitWarnKmh", sp.getInt("spd_lim", 0)))
                .putFloat("disp_l", (float) s.optDouble("engineDisplacementL", sp.getFloat("disp_l", 2.0f)))
                .putBoolean("diesel", s.optBoolean("isDiesel", sp.getBoolean("diesel", true)))
                .putLong("cfg_updated_ms", nextTs)
                .apply();
        if (!fromCloud) FirebaseCloudClient.requestCloudSyncSoon(ctx, t, this);
        if (s.has("ttsEnabled")) TtsAnnouncer.setEnabled(ctx, s.optBoolean("ttsEnabled", true));
        double rodo = s.optDouble("runningOdoKm", 0.0);
        if (rodo > runningOdoKm) { runningOdoKm = rodo; persistRunningOdo(); }
        if (t != null) {
            t.currencyCode = sp.getString("currency_code", "BAM");
            t.currencySymbol = sp.getString("currency_sym", "KM");
            t.defaultFuelPrice = sp.getFloat("fuel_price", 2.45f);
            t.tankCapacityL = sp.getFloat("tank_l", 70.0f);
            t.tankCalOffsetPct = sp.getFloat("tank_cal", 0.0f);
            t.fuelCalFactor = sp.getFloat("fuel_cal", 1.0f);
            t.galaEnabled = sp.getBoolean("gala_on", true);
            t.speedLimitWarnKmh = sp.getInt("spd_lim", 0);
            t.engineDisplacementL = sp.getFloat("disp_l", 2.0f);
            t.isDiesel = sp.getBoolean("diesel", true);
        }
    }

    public synchronized JSONObject getCloudTotalsJson(CarTelemetry t) {
        JSONObject out = new JSONObject();
        try {
            JSONObject gar = getGarageJson(t);
            String[] copyKeys = {"trackTrips", "trackFirstTs", "trackDistanceKm", "trackDriveSec", "trackIdleSec",
                    "trackFuelLiters", "trackDriveFuelL", "trackIdleFuelL", "trackAvgL100", "trackKmPerL",
                    "totalLiters", "totalFuelCost", "totalServiceCost", "avgL100", "fuelCostPer100", "totalCostPerKm",
                    "nextServiceTitle", "nextServiceKmLeft", "latestOdometerKm", "refuelCount", "expenseCount"};
            for (String k : copyKeys) {
                if (gar.has(k)) out.put(k, gar.opt(k));
            }
            out.put("runningOdoKm", runningOdoKm);
            out.put("best060", t != null ? t.best060Sec : -1f);
            out.put("best0100", t != null ? t.best0100Sec : -1f);
            out.put("best80120", t != null ? t.best80120Sec : -1f);
            out.put("bestQtr", t != null ? t.bestQtrSec : -1f);
            out.put("bestBrakeDistM", t != null ? t.bestBrakeDistM : -1f);
            out.put("dpfRegenCount", t != null ? t.dpfRegenCount : 0);
            out.put("dpfLastRegenMs", t != null ? t.dpfLastRegenMs : 0L);
            out.put("dpfLastRegenOdoKm", t != null ? t.dpfLastRegenOdoKm : 0.0);
            out.put("lastCrankMinVolt", t != null ? t.lastCrankMinVolt : -1f);
            if (t != null && t.bemSohPct >= 0) out.put("bemSohPct", t.bemSohPct);
            JSONObject bem = getBemSohJson(t);
            JSONArray bemHist = bem != null ? bem.optJSONArray("history") : null;
            out.put("bemHistoryJson", bemHist != null ? bemHist.toString() : "[]");
            String stStats = getStationRankingJson().toString();
            String tgTotals = getTripTagSummaryJson().toString();
            out.put("stationStatsJson", stStats.length() <= 32000 ? stStats : "[]");
            out.put("tagTotalsJson", tgTotals.length() <= 4800 ? tgTotals : "{}");
            out.put("updatedMs", System.currentTimeMillis());
        } catch (Throwable ignored) {}
        return out;
    }

    public synchronized JSONArray listTripsAfterIdJson(long afterId, int limit) {
        return queryTripsJson("active=0 AND id > ? AND odo_source != 'Import' AND (distance_km >= 0.05 OR drive_sec >= 15 OR end_odo_km > start_odo_km + 0.05)",
                new String[]{String.valueOf(afterId), String.valueOf(limit)}, "id ASC");
    }

    public synchronized JSONArray listTripsUpdatedSinceJson(long sinceMs, int limit) {
        return listTripsUpdatedSinceJson(sinceMs, 0L, limit);
    }

    public synchronized JSONArray listTripsUpdatedSinceJson(long sinceMs, long sinceId, int limit) {
        return queryTripsJson("active=0 AND odo_source != 'Import' AND (distance_km >= 0.05 OR drive_sec >= 15 OR end_odo_km > start_odo_km + 0.05) "
                        + "AND (COALESCE(cloud_doc_id,'')='' OR COALESCE(NULLIF(updated_ms,0), end_ms, start_ms) > CAST(? AS INTEGER) "
                        + "OR (COALESCE(NULLIF(updated_ms,0), end_ms, start_ms) = CAST(? AS INTEGER) AND id > CAST(? AS INTEGER)))",
                new String[]{String.valueOf(sinceMs), String.valueOf(sinceMs), String.valueOf(sinceId), String.valueOf(limit)},
                "COALESCE(NULLIF(updated_ms,0), end_ms, start_ms) ASC, id ASC");
    }

    private JSONArray queryTripsJson(String whereClause, String[] args, String orderClause) {
        JSONArray arr = new JSONArray();
        try (Cursor c = getReadableDatabase().rawQuery(
                "SELECT id,start_ms,end_ms,distance_km,max_speed,avg_speed,duration_sec,drive_sec,idle_sec,"
                        + "max_rpm,max_coolant,min_volt,max_volt,avg_fuel,drive_fuel_l,idle_fuel_l,fuel_l,"
                        + "driving_score,hard_brakes,hard_accels,max_boost_kpa,tag,elev_gain,start_lat,start_lon,end_lat,end_lon,"
                        + "start_odo_km,end_odo_km,odo_source,active,COALESCE(peak_hp,0),COALESCE(peak_nm,0),COALESCE(cold_boosts,0),"
                        + "COALESCE(NULLIF(updated_ms,0),end_ms,start_ms),COALESCE(cloud_doc_id,'') "
                        + "FROM trips WHERE " + whereClause + " ORDER BY " + orderClause + " LIMIT ?",
                args)) {
            while (c.moveToNext()) {
                JSONObject o = new JSONObject();
                o.put("id", c.getLong(0)); o.put("startMs", Math.max(0L, c.getLong(1))); o.put("endMs", Math.max(0L, c.getLong(2)));
                o.put("distanceKm", Math.max(0.0, c.getDouble(3)));
                o.put("maxSpeed", Math.max(0f, Math.min(500f, c.getFloat(4))));
                o.put("avgSpeed", Math.max(0f, Math.min(500f, c.getFloat(5))));
                o.put("durationSec", Math.max(0L, c.getLong(6))); o.put("driveSec", Math.max(0L, c.getLong(7)));
                o.put("idleSec", Math.max(0L, c.getLong(8)));
                o.put("maxRpm", Math.max(0, Math.min(20000, c.getInt(9))));
                float maxCool = c.getFloat(10);
                if (maxCool >= -100f && maxCool <= 300f) o.put("maxCoolant", maxCool);
                o.put("minVolt", Math.max(0f, Math.min(100f, c.getFloat(11))));
                o.put("maxVolt", Math.max(0f, Math.min(100f, c.getFloat(12))));
                o.put("avgFuel", Math.max(0f, Math.min(999f, c.getFloat(13))));
                o.put("driveFuelL", Math.max(0.0, c.getDouble(14)));
                o.put("idleFuelL", Math.max(0.0, c.getDouble(15)));
                o.put("fuelLiters", Math.max(0.0, c.getDouble(16)));
                o.put("drivingScore", c.getInt(17) > 0 ? Math.min(100, c.getInt(17)) : 100);
                o.put("hardBrakes", Math.max(0, c.getInt(18))); o.put("hardAccels", Math.max(0, c.getInt(19)));
                o.put("maxBoostKpa", Math.max(-100f, Math.min(1000f, c.getFloat(20))));
                String tagStr = c.getString(21) == null ? "" : c.getString(21);
                o.put("tag", tagStr.length() > 64 ? tagStr.substring(0, 64) : tagStr);
                o.put("elevGainM", Math.max(-10000.0, Math.min(1000000.0, c.getDouble(22))));
                double sLat = c.getDouble(23), sLon = c.getDouble(24), eLat = c.getDouble(25), eLon = c.getDouble(26);
                if (Math.abs(sLat) <= 90.0 && Math.abs(sLon) <= 180.0) { o.put("startLat", sLat); o.put("startLon", sLon); }
                if (Math.abs(eLat) <= 90.0 && Math.abs(eLon) <= 180.0) { o.put("endLat", eLat); o.put("endLon", eLon); }
                o.put("startOdoKm", Math.max(0.0, c.getDouble(27))); o.put("endOdoKm", Math.max(0.0, c.getDouble(28)));
                String odoSrc = c.getString(29) == null ? "Est" : c.getString(29);
                o.put("odoSource", odoSrc.length() > 32 ? odoSrc.substring(0, 32) : odoSrc);
                o.put("active", false);
                o.put("peakHp", Math.max(0f, Math.min(9999f, c.getFloat(31))));
                o.put("peakNm", Math.max(0f, Math.min(9999f, c.getFloat(32))));
                o.put("coldBoosts", Math.max(0, c.getInt(33)));
                o.put("updatedMs", Math.max(0L, c.getLong(34)));
                String cd = c.getString(35);
                if (!TextUtils.isEmpty(cd)) o.put("_docId", cd);
                arr.put(o);
            }
        } catch (Throwable ignored) {}
        return arr;
    }

    public synchronized JSONObject getCompactTripRouteJson(long tripId, int maxPts) {
        JSONObject out = new JSONObject();
        try {
            JSONArray raw = new JSONArray();
            double prevLat = 0.0, prevLon = 0.0;
            long prevTs = 0L;
            boolean hasPrev = false;
            try (Cursor p = getReadableDatabase().rawQuery(
                    "SELECT ts,lat,lon,speed,rpm FROM points WHERE trip_id=? ORDER BY ts ASC",
                    new String[]{String.valueOf(tripId)})) {
                while (p.moveToNext()) {
                    long ts = p.getLong(0);
                    double lat = p.getDouble(1);
                    double lon = p.getDouble(2);
                    if (!isValidCoord(lat, lon)) continue;
                    if (hasPrev && !isPlausibleStep(prevLat, prevLon, prevTs, lat, lon, ts)) continue;
                    prevTs = ts; prevLat = lat; prevLon = lon; hasPrev = true;
                    JSONArray pt = new JSONArray();
                    pt.put(ts);
                    pt.put(Math.round(lat * 100000.0) / 100000.0);
                    pt.put(Math.round(lon * 100000.0) / 100000.0);
                    pt.put(Math.round(p.getFloat(3) * 10.0) / 10.0);
                    pt.put(p.getInt(4));
                    raw.put(pt);
                }
            }
            JSONArray kept = new JSONArray();
            int n = raw.length();
            if (n <= maxPts || maxPts <= 0) {
                kept = raw;
            } else {
                double step = (double) (n - 1) / (maxPts - 1);
                for (int i = 0; i < maxPts; i++) kept.put(raw.get((int) Math.round(i * step)));
            }
            out.put("tripId", tripId);
            if (kept.length() > 0) {
                JSONArray first = kept.optJSONArray(0);
                if (first != null && first.length() > 0) out.put("startMs", first.optLong(0, 0L));
            }
            out.put("count", kept.length());
            out.put("pointsJson", kept.toString());
            out.put("updatedMs", System.currentTimeMillis());
        } catch (Throwable ignored) {}
        return out;
    }

    public synchronized JSONArray listRefuelsAfterIdJson(long afterId, int limit) {
        return queryRefuelsJson("id > ?", new String[]{String.valueOf(afterId), String.valueOf(limit)}, "id ASC");
    }

    public synchronized JSONArray listRefuelsUpdatedSinceJson(long sinceMs, int limit) {
        return queryRefuelsJson("COALESCE(cloud_doc_id,'')='' OR COALESCE(NULLIF(updated_ms,0), ts) > CAST(? AS INTEGER)",
                new String[]{String.valueOf(sinceMs), String.valueOf(limit)}, "COALESCE(NULLIF(updated_ms,0), ts) ASC, id ASC");
    }

    private JSONArray queryRefuelsJson(String whereClause, String[] args, String orderClause) {
        JSONArray arr = new JSONArray();
        java.util.HashMap<Long, Double> odoL100Map = new java.util.HashMap<>();
        try (Cursor oc = getReadableDatabase().rawQuery(
                "SELECT id, odometer_km, liters FROM refuels WHERE odometer_km > 0 ORDER BY odometer_km ASC, ts ASC", null)) {
            double prevOdo = -1.0;
            while (oc.moveToNext()) {
                long rid = oc.getLong(0);
                double odo = oc.getDouble(1);
                double lit = oc.getDouble(2);
                if (prevOdo > 0 && odo > prevOdo + 5.0 && lit > 0) {
                    odoL100Map.put(rid, (lit / (odo - prevOdo)) * 100.0);
                }
                if (odo > 0) prevOdo = odo;
            }
        } catch (Throwable ignored) {}
        try (Cursor c = getReadableDatabase().rawQuery(
                "SELECT id,ts,odometer_km,liters,price_per_liter,total_cost,full_tank,fuel_type,station,notes,COALESCE(cloud_doc_id,''),COALESCE(NULLIF(updated_ms,0),ts) FROM refuels WHERE " + whereClause + " ORDER BY " + orderClause + " LIMIT ?",
                args)) {
            while (c.moveToNext()) {
                JSONObject r = new JSONObject();
                long id = c.getLong(0);
                r.put("id", id); r.put("ts", c.getLong(1));
                r.put("odometerKm", Math.max(0.0, c.getDouble(2)));
                r.put("liters", Math.max(0.0, c.getDouble(3)));
                r.put("pricePerL", Math.max(0.0, c.getDouble(4)));
                r.put("totalCost", Math.max(0.0, c.getDouble(5)));
                r.put("fullTank", c.getInt(6) == 1);
                r.put("fuelType", truncStr(TextUtils.isEmpty(c.getString(7)) ? "Diesel" : c.getString(7), 64));
                r.put("station", truncStr(c.getString(8), 200));
                r.put("notes", truncStr(c.getString(9), 2000));
                Double cl = odoL100Map.get(id);
                if (cl != null && cl > 0.0 && cl <= 500.0) r.put("calcL100", cl);
                String cd = c.getString(10);
                if (!TextUtils.isEmpty(cd)) r.put("_docId", cd);
                r.put("updatedMs", c.getLong(11));
                arr.put(r);
            }
        } catch (Throwable ignored) {}
        return arr;
    }

    public synchronized JSONArray listExpensesAfterIdJson(long afterId, int limit) {
        return queryExpensesJson("id > ?", new String[]{String.valueOf(afterId), String.valueOf(limit)}, "id ASC");
    }

    public synchronized JSONArray listExpensesUpdatedSinceJson(long sinceMs, int limit) {
        return queryExpensesJson("COALESCE(cloud_doc_id,'')='' OR COALESCE(NULLIF(updated_ms,0), ts) > CAST(? AS INTEGER)",
                new String[]{String.valueOf(sinceMs), String.valueOf(limit)}, "COALESCE(NULLIF(updated_ms,0), ts) ASC, id ASC");
    }

    private JSONArray queryExpensesJson(String whereClause, String[] args, String orderClause) {
        JSONArray arr = new JSONArray();
        try (Cursor c = getReadableDatabase().rawQuery(
                "SELECT id,ts,category,title,odometer_km,cost,next_due_km,notes,photo_path,COALESCE(cloud_doc_id,''),COALESCE(NULLIF(updated_ms,0),ts) FROM expenses WHERE " + whereClause + " ORDER BY " + orderClause + " LIMIT ?",
                args)) {
            while (c.moveToNext()) {
                JSONObject e = new JSONObject();
                String cat = c.getString(2), ttl = c.getString(3);
                e.put("id", c.getLong(0)); e.put("ts", c.getLong(1));
                e.put("category", truncStr(TextUtils.isEmpty(cat) ? "Service" : cat, 64));
                e.put("title", truncStr(TextUtils.isEmpty(ttl) ? "Maintenance" : ttl, 200));
                e.put("odometerKm", Math.max(0.0, c.getDouble(4)));
                e.put("cost", Math.max(0.0, c.getDouble(5)));
                e.put("nextDueKm", Math.max(0.0, c.getDouble(6)));
                e.put("notes", truncStr(c.getString(7), 2000));
                e.put("photoPath", truncStr(c.getString(8), 500));
                String cd = c.getString(9);
                if (!TextUtils.isEmpty(cd)) e.put("_docId", cd);
                e.put("updatedMs", c.getLong(10));
                arr.put(e);
            }
        } catch (Throwable ignored) {}
        return arr;
    }

    public synchronized JSONArray listDtcAfterIdJson(long afterId, int limit) {
        JSONArray arr = new JSONArray();
        try (Cursor c = getReadableDatabase().rawQuery(
                "SELECT id,ts,code,status,mil_on,odometer_km,rpm,speed,coolant_c,note,COALESCE(freeze_frame,'') FROM dtc_history WHERE id > ? ORDER BY id ASC LIMIT ?",
                new String[]{String.valueOf(afterId), String.valueOf(limit)})) {
            while (c.moveToNext()) {
                JSONObject o = new JSONObject();
                String code = TextUtils.isEmpty(c.getString(2)) ? "UNKNOWN" : c.getString(2);
                String st = TextUtils.isEmpty(c.getString(3)) ? "LOG" : c.getString(3);
                o.put("id", c.getLong(0)); o.put("ts", c.getLong(1));
                o.put("code", code); o.put("status", st);
                o.put("desc", DtcLookup.describe(code));
                o.put("milOn", c.getInt(4) == 1); o.put("odometerKm", Math.max(0.0, c.getDouble(5)));
                o.put("rpm", c.getInt(6)); o.put("speed", c.getFloat(7));
                o.put("coolantC", c.getFloat(8)); o.put("note", c.getString(9) == null ? "" : c.getString(9));
                o.put("freezeFrame", c.getString(10));
                arr.put(o);
            }
        } catch (Throwable ignored) {}
        return arr;
    }

    public synchronized JSONArray listDpfAfterIdJson(long afterId, int limit) {
        return queryDpfJson("id > ?", new String[]{String.valueOf(afterId), String.valueOf(limit)}, "id ASC");
    }

    public synchronized JSONArray listDpfUpdatedSinceJson(long sinceMs, int limit) {
        return queryDpfJson("COALESCE(NULLIF(updated_ms,0), end_ts, start_ts) > CAST(? AS INTEGER)",
                new String[]{String.valueOf(sinceMs), String.valueOf(limit)}, "COALESCE(NULLIF(updated_ms,0), end_ts, start_ts) ASC, id ASC");
    }

    private JSONArray queryDpfJson(String whereClause, String[] args, String orderClause) {
        JSONArray arr = new JSONArray();
        try (Cursor c = getReadableDatabase().rawQuery(
                "SELECT id,start_ts,end_ts,start_odo_km,end_odo_km,distance_km,duration_sec,peak_temp_c,status,trigger_reason,COALESCE(NULLIF(updated_ms,0),end_ts,start_ts) FROM dpf_regens WHERE " + whereClause + " ORDER BY " + orderClause + " LIMIT ?",
                args)) {
            while (c.moveToNext()) {
                JSONObject o = new JSONObject();
                o.put("id", c.getLong(0)); o.put("startMs", c.getLong(1)); o.put("endMs", c.getLong(2));
                o.put("startOdoKm", c.getDouble(3)); o.put("endOdoKm", c.getDouble(4));
                o.put("distanceKm", c.getDouble(5)); o.put("durationSec", c.getLong(6));
                o.put("peakTempC", c.getFloat(7));
                o.put("status", TextUtils.isEmpty(c.getString(8)) ? "COMPLETED" : c.getString(8));
                o.put("reason", c.getString(9) == null ? "" : c.getString(9));
                o.put("updatedMs", c.getLong(10));
                arr.put(o);
            }
        } catch (Throwable ignored) {}
        return arr;
    }

    public synchronized JSONArray listPerfAfterIdJson(long afterId, int limit) {
        JSONArray arr = new JSONArray();
        try (Cursor c = getReadableDatabase().rawQuery(
                "SELECT id,ts,run_type,time_sec,peak_spd,peak_rpm,peak_boost_bar,launch_rpm,COALESCE(meta,'') FROM perf_runs WHERE id > ? ORDER BY id ASC LIMIT ?",
                new String[]{String.valueOf(afterId), String.valueOf(limit)})) {
            while (c.moveToNext()) {
                JSONObject o = new JSONObject();
                o.put("id", c.getLong(0)); o.put("ts", c.getLong(1));
                o.put("type", TextUtils.isEmpty(c.getString(2)) ? "RUN" : c.getString(2));
                o.put("timeSec", Math.max(0f, c.getFloat(3))); o.put("peakSpd", Math.max(0f, c.getFloat(4)));
                o.put("peakRpm", Math.max(0, c.getInt(5))); o.put("peakBoostBar", c.getFloat(6));
                o.put("launchRpm", Math.max(0, c.getInt(7))); o.put("meta", truncStr(c.getString(8), 500));
                arr.put(o);
            }
        } catch (Throwable ignored) {}
        return arr;
    }

    public synchronized JSONArray listEventLogsAfterIdJson(long afterId, int limit) {
        JSONArray arr = new JSONArray();
        try (Cursor c = getReadableDatabase().rawQuery(
                "SELECT id,ts,level,tag,msg FROM event_logs WHERE id > ? ORDER BY id ASC LIMIT ?",
                new String[]{String.valueOf(afterId), String.valueOf(limit)})) {
            while (c.moveToNext()) {
                JSONObject o = new JSONObject();
                o.put("id", c.getLong(0)); o.put("ts", c.getLong(1));
                o.put("level", TextUtils.isEmpty(c.getString(2)) ? "INFO" : c.getString(2));
                o.put("tag", TextUtils.isEmpty(c.getString(3)) ? "SYS" : c.getString(3));
                o.put("msg", truncStr(c.getString(4), 2000));
                arr.put(o);
            }
        } catch (Throwable ignored) {}
        return arr;
    }

    public synchronized int restoreFromCloudData(
            JSONObject settings, JSONObject profile, JSONObject totals,
            JSONArray trips, JSONArray routes, JSONArray refuels, JSONArray expenses,
            JSONArray services, JSONArray dtcs, JSONArray dpfs, JSONArray perfs,
            JSONArray zones, JSONArray logs, CarTelemetry t) {
        return restoreFromCloudData(settings, profile, totals, trips, routes, refuels, expenses,
                services, dtcs, dpfs, perfs, zones, logs, null, null, t);
    }

    public synchronized int restoreFromCloudData(
            JSONObject settings, JSONObject profile, JSONObject totals,
            JSONArray trips, JSONArray routes, JSONArray refuels, JSONArray expenses,
            JSONArray services, JSONArray dtcs, JSONArray dpfs, JSONArray perfs,
            JSONArray zones, JSONArray logs, JSONArray hazards, JSONArray drivers, CarTelemetry t) {
        int restored = 0;
        SQLiteDatabase db = getWritableDatabase();
        db.beginTransaction();
        try {
            if (settings != null && settings.length() > 0) {
                try { applyCarSettingsJson(settings, t, true); restored++; } catch (Throwable ignored) {}
            }
            if (profile != null && profile.length() > 0) {
                try {
                    long locP = getVehicleProfileJson().optLong("updatedMs", 0L);
                    long cldP = profile.optLong("updatedMs", 0L);
                    if (cldP >= locP || locP == 0L) { saveVehicleProfileJson(profile, false); restored++; }
                } catch (Throwable ignored) {}
            }
            if (totals != null) {
                try {
                    double ro = totals.optDouble("runningOdoKm", 0.0);
                    if (ro > runningOdoKm) { runningOdoKm = ro; persistRunningOdo(); }
                    String bHist = totals.optString("bemHistoryJson", "");
                    if (!TextUtils.isEmpty(bHist) && !"[]".equals(bHist) && TextUtils.isEmpty(getKv("battery_soh_history", ""))) {
                        putKv("battery_soh_history", bHist);
                    }
                    if (t != null) {
                        SharedPreferences.Editor ed = ctx.getSharedPreferences(PARK_PREFS, Context.MODE_PRIVATE).edit();
                        if (totals.optDouble("best060", -1) > 0) { t.best060Sec = (float) totals.optDouble("best060"); ed.putFloat("best_060", t.best060Sec); }
                        if (totals.optDouble("best0100", -1) > 0) { t.best0100Sec = (float) totals.optDouble("best0100"); ed.putFloat("best_0100", t.best0100Sec); }
                        if (totals.optDouble("best80120", -1) > 0) { t.best80120Sec = (float) totals.optDouble("best80120"); ed.putFloat("best_80120", t.best80120Sec); }
                        if (totals.optDouble("bestQtr", -1) > 0) { t.bestQtrSec = (float) totals.optDouble("bestQtr"); ed.putFloat("best_qtr", t.bestQtrSec); }
                        if (totals.optDouble("bestBrakeDistM", -1) > 0) { t.bestBrakeDistM = (float) totals.optDouble("bestBrakeDistM"); ed.putFloat("best_brake", t.bestBrakeDistM); }
                        if (totals.optInt("dpfRegenCount", 0) > t.dpfRegenCount) {
                            t.dpfRegenCount = totals.optInt("dpfRegenCount");
                            t.dpfLastRegenMs = totals.optLong("dpfLastRegenMs");
                            t.dpfLastRegenOdoKm = totals.optDouble("dpfLastRegenOdoKm");
                            ed.putInt("dpf_regen_count", t.dpfRegenCount)
                              .putLong("dpf_last_regen_ms", t.dpfLastRegenMs)
                              .putLong("dpf_last_regen_odo_bits", Double.doubleToRawLongBits(t.dpfLastRegenOdoKm));
                        }
                        ed.apply();
                    }
                } catch (Throwable ignored) {}
            }
            java.util.HashMap<Long, Long> remoteToLocalTrip = new java.util.HashMap<>();
            if (trips != null) {
                JSONArray histArr = new JSONArray();
                for (int i = 0; i < trips.length(); i++) {
                    try {
                        JSONObject o = trips.optJSONObject(i);
                        if (o == null) continue;
                        long sm = o.optLong("startMs", 0L);
                        if (sm <= 0) continue;
                        boolean isImp = "Import".equalsIgnoreCase(o.optString("odoSource", "")) || o.optLong("id", 0L) >= 20000000L;
                        if (isImp) {
                            histArr.put(o);
                            restored++;
                            continue;
                        }
                        if (o.optDouble("distanceKm", 0.0) < 0.05) continue;
                        String tDoc = o.optString("_docId", "");
                        long remUpd = o.optLong("updatedMs", 0L);
                        if (!existsRow(db, "trips", "start_ms=?", new String[]{String.valueOf(sm)})) {
                            ContentValues cv = new ContentValues();
                            cv.put("start_ms", sm); cv.put("end_ms", o.optLong("endMs"));
                            cv.put("distance_km", o.optDouble("distanceKm")); cv.put("max_speed", o.optDouble("maxSpeed"));
                            cv.put("avg_speed", o.optDouble("avgSpeed")); cv.put("duration_sec", o.optLong("durationSec"));
                            cv.put("drive_sec", o.optLong("driveSec")); cv.put("idle_sec", o.optLong("idleSec"));
                            cv.put("max_rpm", o.optInt("maxRpm")); cv.put("max_coolant", o.optDouble("maxCoolant", -999));
                            cv.put("min_volt", o.optDouble("minVolt")); cv.put("max_volt", o.optDouble("maxVolt"));
                            cv.put("avg_fuel", o.optDouble("avgFuel")); cv.put("drive_fuel_l", o.optDouble("driveFuelL"));
                            cv.put("idle_fuel_l", o.optDouble("idleFuelL")); cv.put("fuel_l", o.optDouble("fuelLiters"));
                            cv.put("driving_score", o.optInt("drivingScore", 100));
                            cv.put("tag", o.optString("tag", "")); cv.put("elev_gain", o.optDouble("elevGainM", 0));
                            cv.put("start_odo_km", o.optDouble("startOdoKm")); cv.put("end_odo_km", o.optDouble("endOdoKm"));
                            cv.put("odo_source", o.optString("odoSource", "Cloud"));
                            cv.put("peak_hp", o.optDouble("peakHp", 0)); cv.put("peak_nm", o.optDouble("peakNm", 0));
                            cv.put("cold_boosts", o.optInt("coldBoosts", 0));
                            cv.put("updated_ms", remUpd);
                            if (!TextUtils.isEmpty(tDoc)) cv.put("cloud_doc_id", tDoc);
                            cv.put("active", 0);
                            long newId = db.insert("trips", null, cv);
                            if (newId > 0 && o.optLong("id") > 0) remoteToLocalTrip.put(o.optLong("id"), newId);
                            restored++;
                        } else if (remUpd > 0L) {
                            ContentValues ucv = new ContentValues();
                            if (o.has("tag")) ucv.put("tag", o.optString("tag", ""));
                            ucv.put("updated_ms", remUpd);
                            if (!TextUtils.isEmpty(tDoc)) ucv.put("cloud_doc_id", tDoc);
                            db.update("trips", ucv, "start_ms=? AND COALESCE(updated_ms,0) < CAST(? AS INTEGER)",
                                    new String[]{String.valueOf(sm), String.valueOf(remUpd)});
                        }
                    } catch (Throwable ignored) {}
                }
                if (histArr.length() > 0) putKv("cloud_hist_trips_json", histArr.toString());
            }
            if (routes != null) {
                for (int i = 0; i < routes.length(); i++) {
                    try {
                        JSONObject rt = routes.optJSONObject(i);
                        if (rt == null) continue;
                        Long localTid = remoteToLocalTrip.get(rt.optLong("tripId"));
                        if (localTid == null) continue;
                        JSONArray pts = new JSONArray(rt.optString("pointsJson", "[]"));
                        for (int j = 0; j < pts.length(); j++) {
                            JSONArray pt = pts.optJSONArray(j);
                            if (pt == null || pt.length() < 4) continue;
                            ContentValues pv = new ContentValues();
                            pv.put("trip_id", localTid); pv.put("ts", pt.optLong(0));
                            pv.put("lat", pt.optDouble(1)); pv.put("lon", pt.optDouble(2));
                            pv.put("speed", pt.optDouble(3)); pv.put("rpm", pt.optInt(4, 0));
                            db.insert("points", null, pv);
                        }
                    } catch (Throwable ignored) {}
                }
            }
            if (refuels != null) {
                for (int i = 0; i < refuels.length(); i++) {
                    try {
                        JSONObject r = refuels.optJSONObject(i);
                        if (r == null) continue;
                        long ts = r.optLong("ts", 0L);
                        String docId = r.optString("_docId", "");
                        String minKey = String.valueOf(ts / 60000L);
                        String litKey = String.valueOf(Math.round(r.optDouble("liters") * 100.0));
                        boolean hasRef = (!TextUtils.isEmpty(docId) && existsRow(db, "refuels", "cloud_doc_id=?", new String[]{docId}))
                                || existsRow(db, "refuels", "CAST(ts/60000 AS INTEGER)=CAST(? AS INTEGER) AND CAST(ROUND(liters*100) AS INTEGER)=CAST(? AS INTEGER)",
                                new String[]{minKey, litKey});
                        if (!hasRef) {
                            ContentValues cv = new ContentValues();
                            cv.put("ts", ts); cv.put("odometer_km", r.optDouble("odometerKm"));
                            cv.put("liters", r.optDouble("liters")); cv.put("price_per_liter", r.optDouble("pricePerLiter", r.optDouble("pricePerL", 0.0)));
                            cv.put("total_cost", r.optDouble("totalCost")); cv.put("full_tank", r.optBoolean("fullTank") ? 1 : 0);
                            cv.put("fuel_type", r.optString("fuelType", "Diesel"));
                            cv.put("station", r.optString("station", "")); cv.put("notes", r.optString("notes", ""));
                            cv.put("updated_ms", r.optLong("updatedMs", ts));
                            if (!TextUtils.isEmpty(docId)) cv.put("cloud_doc_id", docId);
                            db.insert("refuels", null, cv);
                            restored++;
                        } else if (!TextUtils.isEmpty(docId)) {
                            ContentValues cv = new ContentValues();
                            cv.put("cloud_doc_id", docId);
                            db.update("refuels", cv, "CAST(ts/60000 AS INTEGER)=CAST(? AS INTEGER) AND CAST(ROUND(liters*100) AS INTEGER)=CAST(? AS INTEGER) AND COALESCE(cloud_doc_id,'')=''",
                                    new String[]{minKey, litKey});
                        }
                    } catch (Throwable ignored) {}
                }
            }
            if (expenses != null) {
                for (int i = 0; i < expenses.length(); i++) {
                    try {
                        JSONObject e = expenses.optJSONObject(i);
                        if (e == null) continue;
                        long ts = e.optLong("ts", 0L);
                        String docId = e.optString("_docId", "");
                        String expMinKey = String.valueOf(ts / 60000L);
                        String expTitle = e.optString("title", "");
                        boolean hasExp = (!TextUtils.isEmpty(docId) && existsRow(db, "expenses", "cloud_doc_id=?", new String[]{docId}))
                                || existsRow(db, "expenses", "CAST(ts/60000 AS INTEGER)=CAST(? AS INTEGER) AND LOWER(TRIM(title))=LOWER(TRIM(?))",
                                new String[]{expMinKey, expTitle});
                        if (!hasExp) {
                            ContentValues cv = new ContentValues();
                            cv.put("ts", ts); cv.put("category", e.optString("category", "Service"));
                            cv.put("title", expTitle); cv.put("odometer_km", e.optDouble("odometerKm"));
                            cv.put("cost", e.optDouble("cost")); cv.put("next_due_km", e.optDouble("nextDueKm"));
                            cv.put("notes", e.optString("notes", "")); cv.put("photo_path", e.optString("photoPath", ""));
                            cv.put("updated_ms", e.optLong("updatedMs", ts));
                            if (!TextUtils.isEmpty(docId)) cv.put("cloud_doc_id", docId);
                            db.insert("expenses", null, cv);
                            restored++;
                        } else if (!TextUtils.isEmpty(docId)) {
                            ContentValues cv = new ContentValues();
                            cv.put("cloud_doc_id", docId);
                            db.update("expenses", cv, "CAST(ts/60000 AS INTEGER)=CAST(? AS INTEGER) AND LOWER(TRIM(title))=LOWER(TRIM(?)) AND COALESCE(cloud_doc_id,'')=''",
                                    new String[]{expMinKey, expTitle});
                        }
                    } catch (Throwable ignored) {}
                }
            }
            if (services != null) {
                for (int i = 0; i < services.length(); i++) {
                    try {
                        JSONObject s = services.optJSONObject(i);
                        if (s == null) continue;
                        String ttl = s.optString("title", "");
                        if (ttl.isEmpty()) continue;
                        long remUpd = s.optLong("updatedMs", 0L);
                        String sDoc = s.optString("_docId", "");
                        ContentValues cv = new ContentValues();
                        cv.put("interval_km", s.optDouble("intervalKm")); cv.put("last_odo_km", s.optDouble("lastOdoKm"));
                        cv.put("next_due_km", s.optDouble("nextDueKm")); cv.put("due_date", s.optString("dueDate", ""));
                        cv.put("notes", s.optString("notes", ""));
                        cv.put("updated_ms", remUpd);
                        if (!TextUtils.isEmpty(sDoc)) cv.put("cloud_doc_id", sDoc);
                        int u = 0;
                        if (!TextUtils.isEmpty(sDoc)) {
                            u = db.update("service_items", cv, "cloud_doc_id=? AND COALESCE(updated_ms,0) <= CAST(? AS INTEGER)",
                                    new String[]{sDoc, String.valueOf(remUpd > 0 ? remUpd : Long.MAX_VALUE)});
                        }
                        if (u == 0) {
                            u = db.update("service_items", cv, "title=? AND COALESCE(updated_ms,0) <= CAST(? AS INTEGER)",
                                    new String[]{ttl, String.valueOf(remUpd > 0 ? remUpd : Long.MAX_VALUE)});
                        }
                        if (u == 0 && !existsRow(db, "service_items", "title=?", new String[]{ttl})) {
                            cv.put("title", ttl);
                            db.insert("service_items", null, cv);
                            restored++;
                        }
                    } catch (Throwable ignored) {}
                }
            }
            if (dtcs != null) {
                for (int i = 0; i < dtcs.length(); i++) {
                    try {
                        JSONObject d = dtcs.optJSONObject(i);
                        if (d == null) continue;
                        long ts = d.optLong("ts", 0L);
                        String code = d.optString("code", "").toUpperCase(java.util.Locale.US);
                        if (code.startsWith("P0C") || code.startsWith("P0D") || code.startsWith("P0E") || code.startsWith("P0F")) continue;
                        if (!existsRow(db, "dtc_history", "ts=? AND code=?", new String[]{String.valueOf(ts), code})) {
                            ContentValues cv = new ContentValues();
                            cv.put("ts", ts); cv.put("code", code); cv.put("status", d.optString("status", "STORED"));
                            cv.put("mil_on", d.optBoolean("milOn") ? 1 : 0); cv.put("odometer_km", d.optDouble("odometerKm"));
                            cv.put("rpm", d.optInt("rpm", -1)); cv.put("speed", d.optDouble("speed", 0));
                            cv.put("coolant_c", d.optDouble("coolantC", -999)); cv.put("note", d.optString("note", ""));
                            cv.put("freeze_frame", d.optString("freezeFrame", ""));
                            db.insert("dtc_history", null, cv);
                            restored++;
                        }
                    } catch (Throwable ignored) {}
                }
            }
            if (dpfs != null) {
                for (int i = 0; i < dpfs.length(); i++) {
                    try {
                        JSONObject p = dpfs.optJSONObject(i);
                        if (p == null) continue;
                        long sm = p.optLong("startMs", 0L);
                        ContentValues cv = new ContentValues();
                        cv.put("start_ts", sm); cv.put("end_ts", p.optLong("endMs"));
                        cv.put("start_odo_km", p.optDouble("startOdoKm")); cv.put("end_odo_km", p.optDouble("endOdoKm"));
                        cv.put("distance_km", p.optDouble("distanceKm")); cv.put("duration_sec", p.optLong("durationSec"));
                        cv.put("peak_temp_c", p.optDouble("peakTempC", -999));
                        cv.put("status", p.optString("status", "COMPLETED")); cv.put("trigger_reason", p.optString("reason", ""));
                        cv.put("updated_ms", p.optLong("updatedMs", p.optLong("endMs", sm)));
                        if (!existsRow(db, "dpf_regens", "start_ts=?", new String[]{String.valueOf(sm)})) {
                            db.insert("dpf_regens", null, cv);
                            restored++;
                        } else if (!"ACTIVE".equalsIgnoreCase(p.optString("status"))) {
                            db.update("dpf_regens", cv, "start_ts=? AND status='ACTIVE'", new String[]{String.valueOf(sm)});
                        }
                    } catch (Throwable ignored) {}
                }
            }
            if (perfs != null) {
                for (int i = 0; i < perfs.length(); i++) {
                    try {
                        JSONObject pr = perfs.optJSONObject(i);
                        if (pr == null) continue;
                        long ts = pr.optLong("ts", 0L);
                        if (!existsRow(db, "perf_runs", "ts=?", new String[]{String.valueOf(ts)})) {
                            ContentValues cv = new ContentValues();
                            cv.put("ts", ts); cv.put("run_type", pr.optString("type", ""));
                            cv.put("time_sec", pr.optDouble("timeSec")); cv.put("peak_spd", pr.optDouble("peakSpd"));
                            cv.put("peak_rpm", pr.optInt("peakRpm")); cv.put("peak_boost_bar", pr.optDouble("peakBoostBar"));
                            cv.put("launch_rpm", pr.optInt("launchRpm")); cv.put("meta", pr.optString("meta", ""));
                            db.insert("perf_runs", null, cv);
                            restored++;
                        }
                    } catch (Throwable ignored) {}
                }
            }
            if (zones != null) {
                for (int i = 0; i < zones.length(); i++) {
                    try {
                        JSONObject z = zones.optJSONObject(i);
                        if (z == null) continue;
                        String nm = z.optString("name", "");
                        String zDoc = z.optString("_docId", "");
                        if (!nm.isEmpty() && !existsRow(db, "geofences", "name=?", new String[]{nm})) {
                            ContentValues cv = new ContentValues();
                            cv.put("name", nm); cv.put("lat", z.optDouble("lat")); cv.put("lon", z.optDouble("lon"));
                            cv.put("radius_m", z.optDouble("radiusM", 180)); cv.put("created_ts", z.optLong("createdTs", System.currentTimeMillis()));
                            cv.put("updated_ms", z.optLong("updatedMs", z.optLong("createdTs", System.currentTimeMillis())));
                            if (!TextUtils.isEmpty(zDoc)) cv.put("cloud_doc_id", zDoc);
                            db.insert("geofences", null, cv);
                            restored++;
                        } else if (!nm.isEmpty() && !TextUtils.isEmpty(zDoc)) {
                            ContentValues cv = new ContentValues();
                            cv.put("cloud_doc_id", zDoc);
                            db.update("geofences", cv, "name=? AND COALESCE(cloud_doc_id,'')=''", new String[]{nm});
                        }
                    } catch (Throwable ignored) {}
                }
            }
            if (logs != null) {
                for (int i = 0; i < logs.length(); i++) {
                    try {
                        JSONObject l = logs.optJSONObject(i);
                        if (l == null) continue;
                        long ts = l.optLong("ts", 0L);
                        if (!existsRow(db, "event_logs", "ts=? AND msg=?", new String[]{String.valueOf(ts), l.optString("msg", "")})) {
                            ContentValues cv = new ContentValues();
                            cv.put("ts", ts); cv.put("level", l.optString("level", "INFO"));
                            cv.put("tag", l.optString("tag", "SYS")); cv.put("msg", l.optString("msg", ""));
                            db.insert("event_logs", null, cv);
                            restored++;
                        }
                    } catch (Throwable ignored) {}
                }
            }
            if (hazards != null && hazards.length() > 0) {
                try { putKv("speed_cameras", hazards.toString()); restored += hazards.length(); } catch (Throwable ignored) {}
            }
            if (drivers != null && drivers.length() > 0) {
                try { putKv("driver_profiles", drivers.toString()); restored += drivers.length(); } catch (Throwable ignored) {}
            }
            db.setTransactionSuccessful();
        } catch (Throwable ignored) {
        } finally {
            db.endTransaction();
        }
        logEvent("INFO", "CLOUD", "Restored " + restored + " records from Firestore Cloud");
        return restored;
    }

    public synchronized boolean hasNoPendingCloudDeletes() {
        try {
            JSONArray arr = new JSONArray(getKv("pending_cloud_deletes", "[]"));
            return arr.length() == 0;
        } catch (Throwable ignored) { return true; }
    }

    public synchronized void flushOnSleepBlocking(CarTelemetry t) {
        try {
            persistRunningOdo();
            persistTireTotalsNow();
            if (activeTripId >= 0) {
                finishActiveTrip(t);
            }
            logEvent("INFO", "SYS", "MCU ACC OFF / Sleep flush complete");
        } catch (Throwable ignored) {}
    }

    private String getRowCloudDocId(String table, long id) {
        try (Cursor c = getReadableDatabase().rawQuery(
                "SELECT COALESCE(cloud_doc_id,'') FROM " + table + " WHERE id=? LIMIT 1",
                new String[]{String.valueOf(id)})) {
            if (c.moveToFirst()) return c.getString(0);
        } catch (Throwable ignored) {}
        return "";
    }

    public synchronized void setCloudDocId(String table, long id, String docId) {
        if (TextUtils.isEmpty(docId)) return;
        try {
            ContentValues cv = new ContentValues();
            cv.put("cloud_doc_id", docId);
            getWritableDatabase().update(table, cv, "id=?", new String[]{String.valueOf(id)});
        } catch (Throwable ignored) {}
    }

    private synchronized void enqueuePendingCloudDelete(String relPath) {
        if (TextUtils.isEmpty(relPath)) return;
        try {
            String raw = getKv("pending_cloud_deletes", "[]");
            JSONArray arr = new JSONArray(raw);
            for (int i = 0; i < arr.length(); i++) {
                if (relPath.equals(arr.optString(i))) return;
            }
            arr.put(relPath);
            putKv("pending_cloud_deletes", arr.toString());
        } catch (Throwable ignored) {}
    }

    public synchronized java.util.List<String> popPendingCloudDeletes() {
        java.util.List<String> out = new java.util.ArrayList<>();
        try {
            String raw = getKv("pending_cloud_deletes", "[]");
            JSONArray arr = new JSONArray(raw);
            for (int i = 0; i < arr.length(); i++) {
                String s = arr.optString(i, "");
                if (!s.isEmpty()) out.add(s);
            }
            if (!out.isEmpty()) putKv("pending_cloud_deletes", "[]");
        } catch (Throwable ignored) {}
        return out;
    }

    public synchronized void requeuePendingCloudDeletes(java.util.List<String> relPaths) {
        if (relPaths == null) return;
        for (String p : relPaths) enqueuePendingCloudDelete(p);
    }

    public synchronized void reconcileCloudDeletions(JSONArray cloudRefs, JSONArray cloudExps, JSONArray cloudZones) {
        try {
            SQLiteDatabase db = getWritableDatabase();
            reconcileTableCloudDeletes(db, "refuels", cloudRefs);
            reconcileTableCloudDeletes(db, "expenses", cloudExps);
            reconcileTableCloudDeletes(db, "geofences", cloudZones);
        } catch (Throwable ignored) {}
    }

    private void reconcileTableCloudDeletes(SQLiteDatabase db, String table, JSONArray cloudArr) {
        if (cloudArr == null) return;
        java.util.HashSet<String> keepIds = new java.util.HashSet<>();
        for (int i = 0; i < cloudArr.length(); i++) {
            JSONObject o = cloudArr.optJSONObject(i);
            if (o != null && !TextUtils.isEmpty(o.optString("_docId"))) keepIds.add(o.optString("_docId"));
        }
        try (Cursor c = db.rawQuery("SELECT id, cloud_doc_id FROM " + table + " WHERE COALESCE(cloud_doc_id,'') != ''", null)) {
            while (c.moveToNext()) {
                long lid = c.getLong(0);
                String cid = c.getString(1);
                if (!keepIds.contains(cid)) {
                    db.delete(table, "id=?", new String[]{String.valueOf(lid)});
                }
            }
        } catch (Throwable ignored) {}
    }

    private static boolean existsRow(SQLiteDatabase db, String tbl, String where, String[] args) {
        try (Cursor c = db.rawQuery("SELECT 1 FROM " + tbl + " WHERE " + where + " LIMIT 1", args)) {
            return c.moveToFirst();
        } catch (Throwable ignored) { return false; }
    }

    public static double haversineMeters(double lat1, double lon1, double lat2, double lon2) {
        if ((lat1 == 0.0 && lon1 == 0.0) || (lat2 == 0.0 && lon2 == 0.0)) return 0.0;
        double R = 6371000.0;
        double dLat = Math.toRadians(lat2 - lat1);
        double dLon = Math.toRadians(lon2 - lon1);
        double a = Math.sin(dLat / 2) * Math.sin(dLat / 2)
                + Math.cos(Math.toRadians(lat1)) * Math.cos(Math.toRadians(lat2))
                * Math.sin(dLon / 2) * Math.sin(dLon / 2);
        return R * 2.0 * Math.atan2(Math.sqrt(a), Math.sqrt(1.0 - a));
    }

    // ---- Valet / Mechanic Mode ----
    private long lastValetAlertMs = 0L;

    public synchronized void setValetMode(boolean on, CarTelemetry t) {
        if (t == null) return;
        t.valetActive = on;
        if (on) {
            t.valetLat = (t.lat != 0.0 || t.lon != 0.0) ? t.lat : t.parkedLat;
            t.valetLon = (t.lat != 0.0 || t.lon != 0.0) ? t.lon : t.parkedLon;
            t.valetAlerts = 0;
            putKv("valet_state", "{\"active\":true,\"lat\":" + t.valetLat + ",\"lon\":" + t.valetLon + "}");
            logEvent("WARN", "VALET", "Valet / Mechanic Mode ARMED (Limit: 50 km/h, 3000 RPM, 500m radius)");
        } else {
            putKv("valet_state", "{\"active\":false}");
            logEvent("INFO", "VALET", "Valet / Mechanic Mode DISARMED");
        }
    }

    public synchronized void restoreValetAndTires(CarTelemetry t) {
        if (t == null) return;
        try {
            String vs = getKv("valet_state", "");
            if (!TextUtils.isEmpty(vs)) {
                JSONObject vo = new JSONObject(vs);
                t.valetActive = vo.optBoolean("active", false);
                t.valetLat = vo.optDouble("lat", 0.0);
                t.valetLon = vo.optDouble("lon", 0.0);
            }
            JSONObject tires = getTiresJson();
            t.activeTireSet = tires.optString("activeSet", "Summer");
            t.activeTireKm = "Winter".equalsIgnoreCase(t.activeTireSet)
                    ? tires.optDouble("winterKm", 0.0) : tires.optDouble("summerKm", 0.0);
        } catch (Throwable ignored) {}
    }

    private void updateValetWatchdog(CarTelemetry t, long now) {
        if (!t.valetActive) return;
        if (t.valetLat == 0.0 && t.valetLon == 0.0 && (t.lat != 0.0 || t.lon != 0.0)) {
            t.valetLat = t.lat;
            t.valetLon = t.lon;
        }
        String reason = "";
        float spd = t.effectiveSpeedKmh();
        int rpm = t.effectiveRpm();
        double distM = (t.valetLat != 0.0 && t.lat != 0.0) ? haversineMeters(t.valetLat, t.valetLon, t.lat, t.lon) : 0.0;
        if (spd > 50f) reason = String.format(java.util.Locale.US, "Valet speed %.0f km/h (>50)", spd);
        else if (rpm > 3000) reason = "Valet RPM " + rpm + " (>3000)";
        else if (distM > 500.0) reason = String.format(java.util.Locale.US, "Valet left 500m fence (%.0fm)", distM);
        if (!reason.isEmpty() && (now - lastValetAlertMs) >= 45_000L) {
            lastValetAlertMs = now;
            t.valetAlerts++;
            logEvent("WARN", "VALET", reason);
            EventCallbacks cb = eventCallbacks;
            if (cb != null) {
                try { cb.onZoneOrDoorAlert("VALET_ALERT", reason); } catch (Throwable ignored) {}
            }
        }
    }

    // ---- Auto Route Commute Leaderboard ----
    public synchronized JSONArray getCommutesJson() {
        JSONArray out = new JSONArray();
        try {
            java.util.Map<String, double[]> stats = new java.util.LinkedHashMap<>();
            java.util.Map<String, String> labels = new java.util.HashMap<>();
            SQLiteDatabase db = getReadableDatabase();
            try (Cursor c = db.rawQuery(
                    "SELECT t.id, t.distance_km, t.duration_sec, t.avg_speed, t.avg_fuel, t.fuel_l, t.driving_score, t.tag,"
                            + " (SELECT lat FROM points p1 WHERE p1.trip_id=t.id ORDER BY p1.id ASC LIMIT 1) AS slat,"
                            + " (SELECT lon FROM points p2 WHERE p2.trip_id=t.id ORDER BY p2.id ASC LIMIT 1) AS slon,"
                            + " (SELECT lat FROM points p3 WHERE p3.trip_id=t.id ORDER BY p3.id DESC LIMIT 1) AS elat,"
                            + " (SELECT lon FROM points p4 WHERE p4.trip_id=t.id ORDER BY p4.id DESC LIMIT 1) AS elon"
                            + " FROM trips t WHERE t.active=0 AND t.distance_km>=0.5 ORDER BY t.id DESC LIMIT 180", null)) {
                while (c.moveToNext()) {
                    double dist = c.getDouble(1);
                    long dur = Math.max(1L, c.getLong(2));
                    double avgSpd = c.getDouble(3);
                    double avgFuel = c.getDouble(4);
                    double fuelL = c.getDouble(5);
                    int score = c.getInt(6);
                    String tag = c.getString(7);
                    double slat = c.isNull(8) ? 0.0 : c.getDouble(8);
                    double slon = c.isNull(9) ? 0.0 : c.getDouble(9);
                    double elat = c.isNull(10) ? 0.0 : c.getDouble(10);
                    double elon = c.isNull(11) ? 0.0 : c.getDouble(11);
                    if (slat == 0.0 && slon == 0.0 && TextUtils.isEmpty(tag)) continue;
                    String key = (slat != 0.0)
                            ? String.format(java.util.Locale.US, "%.2f,%.2f->%.2f,%.2f", slat, slon, elat, elon)
                            : ("tag:" + tag.trim());
                    String label = !TextUtils.isEmpty(tag) ? tag.trim()
                            : String.format(java.util.Locale.US, "Route %.2f,%.2f → %.2f,%.2f", slat, slon, elat, elon);
                    double[] a = stats.get(key);
                    if (a == null) {
                        // [count, sumDist, bestL100, sumL100, bestTimeSec, sumSpd, lastFuelL, lastScore, lastDist]
                        a = new double[]{0, 0, 999.0, 0, 999999.0, 0, fuelL, score, dist};
                        stats.put(key, a);
                        labels.put(key, label);
                    }
                    a[0] += 1;
                    a[1] += dist;
                    if (avgFuel > 0.5 && avgFuel < a[2]) a[2] = avgFuel;
                    a[3] += avgFuel;
                    if (dur < a[4]) a[4] = dur;
                    a[5] += avgSpd;
                }
            }
            java.util.List<JSONObject> rows = new java.util.ArrayList<>();
            for (java.util.Map.Entry<String, double[]> en : stats.entrySet()) {
                double[] a = en.getValue();
                int cnt = (int) a[0];
                if (cnt < 2) continue;
                JSONObject o = new JSONObject();
                o.put("routeKey", en.getKey());
                o.put("routeName", labels.get(en.getKey()));
                o.put("tripsCount", cnt);
                o.put("avgDistKm", a[1] / cnt);
                o.put("bestL100", a[2] < 900 ? a[2] : 0.0);
                o.put("avgL100", a[3] / cnt);
                o.put("bestTimeSec", (long) a[4]);
                o.put("avgSpeed", a[5] / cnt);
                o.put("lastFuelL", a[6]);
                o.put("lastScore", (int) a[7]);
                rows.add(o);
            }
            java.util.Collections.sort(rows, new java.util.Comparator<JSONObject>() {
                @Override public int compare(JSONObject x, JSONObject y) {
                    return Integer.compare(y.optInt("tripsCount"), x.optInt("tripsCount"));
                }
            });
            for (int i = 0; i < Math.min(20, rows.size()); i++) out.put(rows.get(i));
        } catch (Throwable ignored) {}
        return out;
    }

    // ---- Tire Set Mileage Tracker & BiH Nov 15 Winter Law ----
    private double pendingTireKmAccum = 0.0;

    private void addActiveTireKm(double dKm, CarTelemetry t) {
        if (dKm <= 0.0 || dKm > 50.0) return;
        pendingTireKmAccum += dKm;
        if (t != null) t.activeTireKm += dKm;
        if (pendingTireKmAccum >= 1.0) {
            persistTireTotalsNow();
        }
    }

    private synchronized void persistTireTotalsNow() {
        if (pendingTireKmAccum <= 0.001) return;
        try {
            JSONObject tires = getTiresJson();
            String act = tires.optString("activeSet", "Summer");
            if ("Winter".equalsIgnoreCase(act)) {
                tires.put("winterKm", tires.optDouble("winterKm", 0.0) + pendingTireKmAccum);
            } else {
                tires.put("summerKm", tires.optDouble("summerKm", 0.0) + pendingTireKmAccum);
            }
            tires.put("updatedMs", System.currentTimeMillis());
            putKv("tire_sets", tires.toString());
            pendingTireKmAccum = 0.0;
        } catch (Throwable ignored) {}
    }

    public synchronized JSONObject getTiresJson() {
        JSONObject o = new JSONObject();
        try {
            String raw = getKv("tire_sets", "");
            if (!TextUtils.isEmpty(raw)) o = new JSONObject(raw);
            if (!o.has("activeSet")) o.put("activeSet", "Summer");
            if (!o.has("summerKm")) o.put("summerKm", 0.0);
            if (!o.has("winterKm")) o.put("winterKm", 0.0);
            if (!o.has("summerTreadMm")) o.put("summerTreadMm", 6.5);
            if (!o.has("winterTreadMm")) o.put("winterTreadMm", 7.0);
            if (!o.has("swapOdoKm")) o.put("swapOdoKm", runningOdoKm);
            if (!o.has("lastSwapMs")) o.put("lastSwapMs", System.currentTimeMillis());

            java.util.Calendar cal = java.util.Calendar.getInstance();
            int m = cal.get(java.util.Calendar.MONTH);
            int d = cal.get(java.util.Calendar.DAY_OF_MONTH);
            boolean winterLaw = (m == java.util.Calendar.NOVEMBER && d >= 15)
                    || m == java.util.Calendar.DECEMBER
                    || m == java.util.Calendar.JANUARY
                    || m == java.util.Calendar.FEBRUARY
                    || m == java.util.Calendar.MARCH
                    || (m == java.util.Calendar.APRIL && d <= 15);
            String act = o.optString("activeSet", "Summer");
            boolean due = winterLaw && !"Winter".equalsIgnoreCase(act);
            o.put("winterLawActive", winterLaw);
            o.put("winterLawDue", due);
            o.put("winterLawHint", due
                    ? "BiH Winter Equipment Mandatory (15 Nov - 15 Apr)! Swap to Winter Set."
                    : (winterLaw ? "BiH Winter Law Active · Winter Set Equipped" : "Seasonal OK (" + act + ")"));
        } catch (Throwable ignored) {}
        return o;
    }

    public synchronized JSONObject saveTiresJson(JSONObject in, CarTelemetry t) {
        return saveTiresJson(in, t, false);
    }

    public synchronized JSONObject saveTiresJson(JSONObject in, CarTelemetry t, boolean fromCloud) {
        JSONObject cur = getTiresJson();
        if (in != null) {
            try {
                long locTs = cur.optLong("updatedMs", 0L);
                long cldTs = in.optLong("updatedMs", 0L);
                if (fromCloud && locTs > 0L && cldTs > 0L && cldTs < locTs) return cur;
                if (in.has("activeSet")) {
                    String nextSet = in.optString("activeSet", "Summer");
                    if (!fromCloud && !nextSet.equalsIgnoreCase(cur.optString("activeSet", "Summer"))) {
                        cur.put("lastSwapMs", System.currentTimeMillis());
                        cur.put("swapOdoKm", runningOdoKm > 0 ? runningOdoKm : cur.optDouble("swapOdoKm", 0.0));
                        logEvent("INFO", "TIRES", "Swapped active tire set to " + nextSet);
                    }
                    cur.put("activeSet", nextSet);
                }
                if (in.has("lastSwapMs") && fromCloud) cur.put("lastSwapMs", in.optLong("lastSwapMs", cur.optLong("lastSwapMs", 0L)));
                if (in.has("swapOdoKm") && fromCloud) cur.put("swapOdoKm", in.optDouble("swapOdoKm", cur.optDouble("swapOdoKm", 0.0)));
                if (in.has("summerKm")) cur.put("summerKm", in.optDouble("summerKm", 0.0));
                if (in.has("winterKm")) cur.put("winterKm", in.optDouble("winterKm", 0.0));
                if (in.has("summerTreadMm")) cur.put("summerTreadMm", in.optDouble("summerTreadMm", 6.5));
                if (in.has("winterTreadMm")) cur.put("winterTreadMm", in.optDouble("winterTreadMm", 7.0));
                if (in.has("notes")) cur.put("notes", in.optString("notes", ""));
                cur.put("updatedMs", fromCloud && cldTs > 0L ? cldTs : System.currentTimeMillis());
                putKv("tire_sets", cur.toString());
                cur = getTiresJson();
                if (t != null) {
                    t.activeTireSet = cur.optString("activeSet", "Summer");
                    t.activeTireKm = "Winter".equalsIgnoreCase(t.activeTireSet)
                            ? cur.optDouble("winterKm", 0.0) : cur.optDouble("summerKm", 0.0);
                }
                if (!fromCloud) FirebaseCloudClient.requestCloudSyncSoon(ctx, t, this);
            } catch (Throwable ignored) {}
        }
        return cur;
    }

    // ---- BiH Registration, Green Card & Vignettes Tracker ----
    public synchronized JSONObject getDocsJson() {
        JSONObject o = new JSONObject();
        try {
            String raw = getKv("car_docs", "");
            if (!TextUtils.isEmpty(raw)) o = new JSONObject(raw);
            if (!o.has("regExpiry") || "2026-09-10".equals(o.optString("regExpiry"))) {
                String pReg = getVehicleProfileJson().optString("regExpiryDate", "");
                if (pReg.matches("\\d{2}\\.\\d{2}\\.\\d{4}")) {
                    String[] pts = pReg.split("\\.");
                    o.put("regExpiry", pts[2] + "-" + pts[1] + "-" + pts[0]);
                } else if (!o.has("regExpiry")) {
                    o.put("regExpiry", "2027-10-11");
                }
            }
            if (!o.has("greenCardExpiry") || "2026-09-10".equals(o.optString("greenCardExpiry"))) {
                o.put("greenCardExpiry", o.optString("regExpiry", "2027-10-11"));
            }
            if (!o.has("vignetteExpiry")) o.put("vignetteExpiry", "");
            if (!o.has("vignetteCountry")) o.put("vignetteCountry", "HR / SI / AT");
            if (!o.has("serviceBookNotes")) o.put("serviceBookNotes", "BiH Potvrda o registraciji + Green Card");
            o.put("regDaysLeft", daysUntilIsoDate(o.optString("regExpiry", "")));
            o.put("greenCardDaysLeft", daysUntilIsoDate(o.optString("greenCardExpiry", "")));
            o.put("vignetteDaysLeft", daysUntilIsoDate(o.optString("vignetteExpiry", "")));
        } catch (Throwable ignored) {}
        return o;
    }

    public synchronized JSONObject saveDocsJson(JSONObject in) {
        return saveDocsJson(in, false);
    }

    public synchronized JSONObject saveDocsJson(JSONObject in, boolean fromCloud) {
        JSONObject cur = getDocsJson();
        if (in != null) {
            try {
                long locTs = cur.optLong("updatedMs", 0L);
                long cldTs = in.optLong("updatedMs", 0L);
                if (fromCloud && locTs > 0L && cldTs > 0L && cldTs < locTs) return cur;
                if (in.has("regExpiry")) cur.put("regExpiry", in.optString("regExpiry", ""));
                if (in.has("greenCardExpiry")) cur.put("greenCardExpiry", in.optString("greenCardExpiry", ""));
                if (in.has("vignetteExpiry")) cur.put("vignetteExpiry", in.optString("vignetteExpiry", ""));
                if (in.has("vignetteCountry")) cur.put("vignetteCountry", in.optString("vignetteCountry", ""));
                if (in.has("serviceBookNotes")) cur.put("serviceBookNotes", in.optString("serviceBookNotes", ""));
                cur.put("updatedMs", fromCloud && cldTs > 0L ? cldTs : System.currentTimeMillis());
                putKv("car_docs", cur.toString());
                if (!fromCloud) {
                    logEvent("INFO", "DOCS", "Updated Registration / Green Card / Vignette dates");
                    FirebaseCloudClient.requestCloudSyncSoon(ctx, null, this);
                }
                cur = getDocsJson();
            } catch (Throwable ignored) {}
        }
        return cur;
    }

    private static long daysUntilIsoDate(String dateStr) {
        if (TextUtils.isEmpty(dateStr)) return -9999L;
        long ms = parseFlexibleDateMs(dateStr.trim());
        long diff = ms - System.currentTimeMillis();
        return Math.round(diff / 86_400_000.0);
    }

    // ---- Expiring Public Service & Health Passport Snapshot ----
    public synchronized JSONObject buildPassportShareJson(CarTelemetry t, String ownerUid, int hoursValid) {
        JSONObject p = new JSONObject();
        try {
            long now = System.currentTimeMillis();
            JSONObject prof = getVehicleProfileJson();
            GarageSummary g = getGarageSummary(t);
            ActiveTripSummary s = getSummary(t);
            JSONObject svc = listServiceChecklistJson(t);
            p.put("type", "passport");
            p.put("ownerUid", ownerUid);
            p.put("active", true);
            p.put("createdMs", now);
            p.put("updatedMs", now);
            p.put("expiresMs", now + Math.max(1, Math.min(720, hoursValid)) * 3600_000L);
            p.put("title", prof.optString("makeModel", "VW Passat B7 2.0 TDI"));
            p.put("makeModel", prof.optString("makeModel", "VW Passat B7 2.0 TDI 130kW DSG"));
            String yrDigits = prof.optString("year", "2013").replaceAll("[^0-9]", "");
            int parsedYr = 2013;
            try { if (!yrDigits.isEmpty()) parsedYr = Integer.parseInt(yrDigits); } catch (Throwable ignored) {}
            p.put("year", parsedYr);
            p.put("engineCode", prof.optString("engineCode", "CFGC 1968 ccm · 130 kW"));
            p.put("plate", prof.optString("plate", "J78-E-684"));
            p.put("latestOdometerKm", g.latestOdometerKm > 0 ? g.latestOdometerKm : (s != null ? s.bestOdoKm : 0.0));
            p.put("trackDistanceKm", s != null ? s.totalKm : 0.0);
            p.put("avgL100", g.avgL100);
            p.put("dpfRegenCount", t != null ? t.dpfRegenCount : 0);
            p.put("expensesCount", getGarageJson(t).optJSONArray("expenses") != null ? getGarageJson(t).optJSONArray("expenses").length() : 0);
            p.put("milOn", t != null && t.obdMilOn);
            p.put("vntStatus", t != null ? t.vntStatus : "OK");
            p.put("glowHealthSummary", t != null ? t.glowHealthSummary : "");
            if (svc != null && svc.has("items")) {
                p.put("serviceItemsJson", svc.optJSONArray("items").toString());
            }
            p.put("tiresJson", getTiresJson().toString());
        } catch (Throwable ignored) {}
        return p;
    }

    // ---- Battery Energy Management (BEM) SOH Estimator ----
    private synchronized void recordCrankForBemSoh(float dipV, long durMs, float tempC, CarTelemetry t) {
        try {
            JSONArray hist = new JSONArray(getKv("battery_soh_history", "[]"));
            JSONObject e = new JSONObject();
            e.put("ts", System.currentTimeMillis());
            e.put("minV", dipV);
            e.put("durMs", durMs);
            e.put("tempC", tempC > -60f && tempC < 80f ? tempC : 15f);
            JSONArray next = new JSONArray();
            next.put(e);
            for (int i = 0; i < Math.min(19, hist.length()); i++) next.put(hist.get(i));
            putKv("battery_soh_history", next.toString());
            refreshBemSohStats(t);
        } catch (Throwable ignored) {}
    }

    public synchronized JSONObject getBemSohJson(CarTelemetry t) {
        JSONObject out = new JSONObject();
        try {
            JSONArray hist = new JSONArray(getKv("battery_soh_history", "[]"));
            double weightedSum = 0.0;
            int cnt = Math.min(8, hist.length());
            for (int i = 0; i < cnt; i++) {
                JSONObject e = hist.optJSONObject(i);
                if (e == null) continue;
                double minV = e.optDouble("minV", 10.5);
                double tempC = e.optDouble("tempC", 15.0);
                // Cold-weather compensation: +0.018V per °C below 15°C
                double compV = minV + Math.max(0.0, 15.0 - tempC) * 0.018;
                double pct = Math.max(15.0, Math.min(100.0, ((compV - 8.8) / 2.2) * 100.0));
                weightedSum += pct;
            }
            int soh = cnt > 0 ? (int) Math.round(weightedSum / cnt) : (t != null && t.lastCrankMinVolt > 5f ? (int) Math.round(Math.max(20.0, Math.min(100.0, ((t.lastCrankMinVolt - 8.8) / 2.2) * 100.0))) : -1);
            String state = soh < 0 ? "Waiting Cold Starts" : (soh >= 80 ? "Healthy" : (soh >= 60 ? "Degrading" : "Winter Risk — Test/Replace"));
            if (t != null && soh >= 0) {
                t.bemSohPct = soh;
                t.bemSohSummary = soh + "% (" + state + ")";
            }
            out.put("sohPct", soh);
            out.put("status", state);
            out.put("history", hist);
        } catch (Throwable ignored) {}
        return out;
    }

    private void refreshBemSohStats(CarTelemetry t) {
        getBemSohJson(t);
    }

    // ---- Offline Speed Camera / Hazard Overlay ----
    public synchronized JSONArray getHazardCamerasJson() {
        try {
            String raw = getKv("speed_cameras", "");
            if (TextUtils.isEmpty(raw)) {
                JSONArray def = new JSONArray();
                def.put(new JSONObject().put("name", "Tuzla M4 Radar Irac").put("lat", 44.5396).put("lon", 18.6627).put("limitKmh", 60));
                def.put(new JSONObject().put("name", "Tuzla Sjenjak/Slavinovici").put("lat", 44.5304).put("lon", 18.6989).put("limitKmh", 60));
                def.put(new JSONObject().put("name", "Sicki Brod Junction M4/M18").put("lat", 44.5256).put("lon", 18.5988).put("limitKmh", 60));
                def.put(new JSONObject().put("name", "Zivinice M18 Radar").put("lat", 44.4489).put("lon", 18.6512).put("limitKmh", 60));
                putKv("speed_cameras", def.toString());
                return def;
            }
            return new JSONArray(raw);
        } catch (Throwable ignored) { return new JSONArray(); }
    }

    public synchronized JSONArray addHazardCameraJson(JSONObject cam) {
        JSONArray arr = getHazardCamerasJson();
        if (cam != null && cam.optDouble("lat", 0.0) != 0.0) {
            try {
                if (!cam.has("updatedMs")) cam.put("updatedMs", System.currentTimeMillis());
            } catch (Throwable ignored) {}
            arr.put(cam);
            putKv("speed_cameras", arr.toString());
            FirebaseCloudClient.requestCloudSyncSoon(ctx, null, this);
        }
        return arr;
    }

    public synchronized boolean deleteHazardCamera(long id) {
        JSONArray arr = getHazardCamerasJson();
        JSONArray next = new JSONArray();
        boolean removed = false;
        for (int i = 0; i < arr.length(); i++) {
            JSONObject c = arr.optJSONObject(i);
            if (c == null) continue;
            if (c.optLong("id", -1L) == id) {
                removed = true;
                continue;
            }
            next.put(c);
        }
        if (removed) {
            putKv("speed_cameras", next.toString());
            enqueuePendingCloudDelete("hazards/h_" + id);
            FirebaseCloudClient.requestCloudSyncSoon(ctx, null, this);
        }
        return removed;
    }

    private void updateHazardProximity(CarTelemetry t) {
        if (t == null || (t.lat == 0.0 && t.lon == 0.0)) {
            if (t != null) t.hazardAlert = "";
            return;
        }
        JSONArray cams = getHazardCamerasJson();
        String best = "";
        double bestDist = 420.0;
        for (int i = 0; i < cams.length(); i++) {
            JSONObject c = cams.optJSONObject(i);
            if (c == null) continue;
            double d = haversineMeters(t.lat, t.lon, c.optDouble("lat"), c.optDouble("lon"));
            int lim = c.optInt("limitKmh", 60);
            if (d <= bestDist && t.effectiveSpeedKmh() >= Math.max(15f, lim - 10f)) {
                bestDist = d;
                best = String.format(java.util.Locale.US, "⚠️ %s %.0fm (%d km/h)", c.optString("name", "Radar"), d, lim);
            }
        }
        t.hazardAlert = best;
    }

    // ---- Trip Business / Private / Cross-Border Tags ----
    public synchronized boolean setTripTag(long tripId, String tag) {
        try {
            String clean = tag == null ? "" : tag.trim();
            if (tripId == activeTripId) activeCustomTag = clean;
            ContentValues cv = new ContentValues();
            cv.put("tag", clean);
            cv.put("updated_ms", System.currentTimeMillis());
            int u = getWritableDatabase().update("trips", cv, "id=?", new String[]{String.valueOf(tripId)});
            if (u > 0) FirebaseCloudClient.requestCloudSyncSoon(ctx, null, this);
            return u > 0;
        } catch (Throwable ignored) { return false; }
    }

    public synchronized JSONObject getTripTagSummaryJson() {
        JSONObject out = new JSONObject();
        try (Cursor c = getReadableDatabase().rawQuery(
                "SELECT CASE WHEN tag IS NULL OR TRIM(tag)='' THEN 'Untagged' ELSE TRIM(tag) END AS tg,"
                        + " COUNT(*), COALESCE(SUM(distance_km),0), COALESCE(SUM(fuel_l),0)"
                        + " FROM trips GROUP BY tg", null)) {
            while (c.moveToNext()) {
                JSONObject row = new JSONObject();
                row.put("trips", c.getInt(1));
                row.put("km", c.getDouble(2));
                row.put("liters", c.getDouble(3));
                out.put(c.getString(0), row);
            }
        } catch (Throwable ignored) {}
        return out;
    }

    // ---- Fuel Station Price Comparison & Best-Station Ranking ----
    public synchronized JSONArray getStationRankingJson() {
        JSONArray out = new JSONArray();
        try {
            java.util.Map<String, double[]> map = new java.util.LinkedHashMap<>();
            java.util.List<double[]> odoPts = new java.util.ArrayList<>();
            java.util.List<String> stNames = new java.util.ArrayList<>();
            try (Cursor c = getReadableDatabase().rawQuery(
                    "SELECT odometer_km, liters, price_per_liter, total_cost, full_tank, COALESCE(station,'') FROM refuels ORDER BY odometer_km ASC, ts ASC", null)) {
                while (c.moveToNext()) {
                    odoPts.add(new double[]{c.getDouble(0), c.getDouble(1), c.getDouble(2), c.getDouble(3), c.getInt(4)});
                    stNames.add(c.getString(5));
                }
            }
            for (int i = 0; i < odoPts.size(); i++) {
                String st = stNames.get(i).trim();
                if (st.isEmpty()) st = "Unspecified Station";
                double[] r = odoPts.get(i);
                double l100 = 0.0;
                if (i > 0 && r[4] == 1.0 && r[0] > odoPts.get(i - 1)[0]) {
                    double dk = r[0] - odoPts.get(i - 1)[0];
                    if (dk >= 30.0 && dk <= 2000.0 && r[1] > 1.0) l100 = (r[1] / dk) * 100.0;
                }
                double[] agg = map.get(st);
                if (agg == null) {
                    // [count, sumL, sumCost, sumPricePerL, l100Sum, l100Cnt]
                    agg = new double[]{0, 0, 0, 0, 0, 0};
                    map.put(st, agg);
                }
                agg[0] += 1; agg[1] += r[1]; agg[2] += r[3];
                if (r[2] > 0.1) agg[3] += r[2];
                if (l100 > 1.0 && l100 < 25.0) { agg[4] += l100; agg[5] += 1; }
            }
            for (java.util.Map.Entry<String, double[]> en : map.entrySet()) {
                double[] a = en.getValue();
                JSONObject o = new JSONObject();
                o.put("station", en.getKey());
                o.put("fills", (int) a[0]);
                o.put("liters", a[1]);
                o.put("cost", a[2]);
                o.put("avgPricePerL", a[0] > 0 ? (a[3] / a[0]) : 0.0);
                o.put("avgL100", a[5] > 0 ? (a[4] / a[5]) : 0.0);
                out.put(o);
            }
        } catch (Throwable ignored) {}
        return out;
    }

    // ---- Printable Monthly Expense & Economy HTML Report ----
    public synchronized String buildMonthlyReportHtml(CarTelemetry t) {
        StringBuilder sb = new StringBuilder();
        try {
            JSONObject prof = getVehicleProfileJson();
            GarageSummary g = getGarageSummary(t);
            JSONObject bem = getBemSohJson(t);
            JSONObject tires = getTiresJson();
            JSONObject tags = getTripTagSummaryJson();
            JSONArray stations = getStationRankingJson();
            String sym = t != null ? t.currencySymbol : "KM";
            sb.append("<!doctype html><html><head><meta charset='utf-8'><meta name='viewport' content='width=device-width,initial-scale=1'>")
              .append("<title>Passat B7 Monthly Report</title><style>body{font-family:system-ui,sans-serif;background:#fff;color:#0f172a;margin:20px;line-height:1.45}h1,h2{margin:10px 0 6px}table{border-collapse:collapse;width:100%;margin:8px 0 18px;font-size:13px}th,td{border:1px solid #cbd5e1;padding:6px 8px;text-align:left}th{background:#f1f5f9}.kpi{display:flex;gap:12px;flex-wrap:wrap;margin-bottom:14px}.box{border:1px solid #cbd5e1;border-radius:8px;padding:10px 14px;min-width:160px}</style></head><body>")
              .append("<h1>VW Passat B7 2.0 TDI — Ownership &amp; Economy Report</h1>")
              .append("<p><b>Vehicle:</b> ").append(escHtml(prof.optString("makeModel", "VW Passat B7"))).append(" · <b>Plate:</b> ").append(escHtml(prof.optString("plate", "J78-E-684")))
              .append(" · <b>VIN:</b> ").append(escHtml(prof.optString("vin", "WVWZZZ3CZEP001469"))).append("</p>")
              .append("<div class='kpi'>")
              .append("<div class='box'><b>Odometer</b><br>").append(String.format(java.util.Locale.US, "%.0f km", g.latestOdometerKm)).append("</div>")
              .append("<div class='box'><b>Avg Economy</b><br>").append(String.format(java.util.Locale.US, "%.2f L/100", g.avgL100)).append("</div>")
              .append("<div class='box'><b>Fuel Total</b><br>").append(String.format(java.util.Locale.US, "%.2f %s (%.1f L)", g.totalFuelCost, escHtml(sym), g.totalLiters)).append("</div>")
              .append("<div class='box'><b>Service Total</b><br>").append(String.format(java.util.Locale.US, "%.2f %s", g.totalServiceCost, escHtml(sym))).append("</div>")
              .append("<div class='box'><b>12V Battery BEM</b><br>").append(bem.optInt("sohPct", -1) >= 0 ? (bem.optInt("sohPct") + "% " + escHtml(bem.optString("status"))) : "--").append("</div>")
              .append("<div class='box'><b>Active Tires</b><br>").append(escHtml(tires.optString("activeSet", "Summer"))).append(String.format(java.util.Locale.US, " (S:%.0f / W:%.0f km)", tires.optDouble("summerKm"), tires.optDouble("winterKm"))).append("</div>")
              .append("</div>");
            sb.append("<h2>Monthly Breakdown (Trips &amp; Fuel)</h2><table><tr><th>Month</th><th>Trips</th><th>Distance</th><th>Fuel</th><th>Cost (").append(escHtml(sym)).append(")</th></tr>");
            try (Cursor c = getReadableDatabase().rawQuery(
                    "SELECT strftime('%Y-%m', datetime(start_ms/1000,'unixepoch','localtime')) AS ym, COUNT(*), COALESCE(SUM(distance_km),0), COALESCE(SUM(fuel_l),0) FROM trips GROUP BY ym ORDER BY ym DESC LIMIT 24", null)) {
                while (c.moveToNext()) {
                    double fl = c.getDouble(3);
                    double estCost = fl * (t != null ? t.defaultFuelPrice : 2.45);
                    sb.append("<tr><td>").append(escHtml(c.getString(0))).append("</td><td>").append(c.getInt(1))
                      .append("</td><td>").append(String.format(java.util.Locale.US, "%.1f km", c.getDouble(2)))
                      .append("</td><td>").append(String.format(java.util.Locale.US, "%.2f L", fl))
                      .append("</td><td>").append(String.format(java.util.Locale.US, "%.2f", estCost)).append("</td></tr>");
                }
            }
            sb.append("</table>");
            sb.append("<h2>Trip Category Tags</h2><table><tr><th>Category</th><th>Trips</th><th>Distance</th><th>Fuel</th></tr>");
            java.util.Iterator<String> it = tags.keys();
            while (it.hasNext()) {
                String k = it.next();
                JSONObject r = tags.optJSONObject(k);
                if (r == null) continue;
                sb.append("<tr><td>").append(escHtml(k)).append("</td><td>").append(r.optInt("trips"))
                  .append("</td><td>").append(String.format(java.util.Locale.US, "%.1f km", r.optDouble("km")))
                  .append("</td><td>").append(String.format(java.util.Locale.US, "%.2f L", r.optDouble("liters"))).append("</td></tr>");
            }
            sb.append("</table>");
            if (stations.length() > 0) {
                sb.append("<h2>Fuel Station Ranking</h2><table><tr><th>Station</th><th>Fills</th><th>Liters</th><th>Avg Price/L</th><th>Avg L/100</th></tr>");
                for (int i = 0; i < stations.length(); i++) {
                    JSONObject s = stations.optJSONObject(i);
                    sb.append("<tr><td>").append(escHtml(s.optString("station"))).append("</td><td>").append(s.optInt("fills"))
                      .append("</td><td>").append(String.format(java.util.Locale.US, "%.1f L", s.optDouble("liters")))
                      .append("</td><td>").append(String.format(java.util.Locale.US, "%.3f", s.optDouble("avgPricePerL")))
                      .append("</td><td>").append(s.optDouble("avgL100") > 0 ? String.format(java.util.Locale.US, "%.2f", s.optDouble("avgL100")) : "--").append("</td></tr>");
                }
                sb.append("</table>");
            }
            sb.append("<script>window.onload=function(){}</script></body></html>");
        } catch (Throwable ignored) {}
        return sb.toString();
    }

    // ---- Coast-Down Sticky Brake / EPB Caliper Check + Border Crossing & Vignette Auto-Guard ----
    private long coastStartMs = 0L;
    private float coastStartSpd = 0f;
    private double coastStartAlt = 0.0;
    private String prevCountryCode = "";

    private void updateBrakeDragAndBorder(CarTelemetry t, float spd, long dt, long now) {
        if (t == null) return;
        // 1) Coast-down caliper check when dropping 85 -> 45 km/h off-throttle
        if (spd >= 45f && spd <= 88f && t.obdThrottlePct >= 0f && t.obdThrottlePct < 4.5f && t.effectiveRpm() <= 1350) {
            if (coastStartMs == 0L) {
                coastStartMs = now;
                coastStartSpd = spd;
                coastStartAlt = t.altitude;
            } else if ((now - coastStartMs) >= 4000L && spd < coastStartSpd - 8f) {
                double dAlt = Math.abs(t.altitude - coastStartAlt);
                if (dAlt < 2.0) {
                    double decel = ((coastStartSpd - spd) / 3.6) / ((now - coastStartMs) / 1000.0);
                    t.brakeDragStatus = decel > 0.72
                            ? String.format(java.util.Locale.US, "⚠️ Drag Alert (%.2f m/s² — Check EPB/Caliper)", decel)
                            : String.format(java.util.Locale.US, "Clean Coast (%.2f m/s²)", decel);
                }
                coastStartMs = 0L;
            }
        } else {
            coastStartMs = 0L;
        }

        // 2) Country / Border & Vignette Auto-Guard
        if (t.lat != 0.0 || t.lon != 0.0) {
            String cc = detectCountryCode(t.lat, t.lon);
            t.currentCountry = cc;
            if (!cc.isEmpty() && !cc.equals(prevCountryCode) && !prevCountryCode.isEmpty()) {
                logEvent("INFO", "BORDER", "Crossed border: " + prevCountryCode + " -> " + cc);
                if (activeTripId >= 0) setTripTag(activeTripId, "Cross-Border");
            }
            prevCountryCode = cc;
            if (!cc.isEmpty() && !"BIH".equals(cc)) {
                JSONObject docs = getDocsJson();
                long gcLeft = docs.optLong("greenCardDaysLeft", 999L);
                long vigLeft = docs.optLong("vignetteDaysLeft", -9999L);
                String vc = docs.optString("vignetteCountry", "");
                if (gcLeft <= 7) {
                    t.borderVignetteAlert = "⚠️ Entered " + cc + ": Green Card expires in " + gcLeft + "d!";
                } else if (("SI".equals(cc) || "AT".equals(cc) || "HU".equals(cc)) && (vigLeft <= 0 || !vc.toUpperCase(java.util.Locale.US).contains(cc))) {
                    t.borderVignetteAlert = "⚠️ Entered " + cc + ": Check/Buy " + cc + " Vignette!";
                } else {
                    t.borderVignetteAlert = "Border OK (" + cc + ")";
                }
            } else {
                t.borderVignetteAlert = "";
            }
        }
    }

    private static String detectCountryCode(double lat, double lon) {
        if (lat >= 42.55 && lat <= 45.27 && lon >= 15.72 && lon <= 19.62) return "BIH";
        if (lat >= 45.42 && lat <= 46.88 && lon >= 13.38 && lon <= 16.60) return "SI";
        if (lat >= 46.37 && lat <= 49.02 && lon >= 9.53 && lon <= 17.16) return "AT";
        if (lat >= 42.40 && lat <= 46.55 && lon >= 13.49 && lon <= 19.45) return "HR";
        if (lat >= 42.18 && lat <= 46.19 && lon >= 18.84 && lon <= 23.01) return "RS";
        if (lat >= 41.85 && lat <= 43.56 && lon >= 18.43 && lon <= 20.36) return "ME";
        if (lat >= 45.74 && lat <= 48.59 && lon >= 16.11 && lon <= 22.90) return "HU";
        if (lat >= 47.27 && lat <= 55.06 && lon >= 5.87 && lon <= 15.04) return "DE";
        return "";
    }

    // ---- Multi-Driver BT HFP MAC Profiles ----
    public synchronized JSONArray listDriversJson() {
        try {
            return new JSONArray(getKv("driver_profiles", "[]"));
        } catch (Throwable ignored) { return new JSONArray(); }
    }

    public synchronized JSONArray saveDriverProfileJson(JSONObject in) {
        JSONArray arr = listDriversJson();
        if (in != null && !TextUtils.isEmpty(in.optString("mac"))) {
            String mac = in.optString("mac").trim().toUpperCase(java.util.Locale.US);
            JSONArray next = new JSONArray();
            try { in.put("mac", mac); in.put("updatedMs", System.currentTimeMillis()); } catch (Throwable ignored) {}
            next.put(in);
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.optJSONObject(i);
                if (o != null && !mac.equalsIgnoreCase(o.optString("mac"))) next.put(o);
            }
            putKv("driver_profiles", next.toString());
            FirebaseCloudClient.requestCloudSyncSoon(ctx, null, this);
            return next;
        }
        return arr;
    }

    public synchronized void applyDriverProfileForMac(String mac, String btName, CarTelemetry t, android.content.Context c) {
        if (t == null) return;
        t.activeDriverMac = mac == null ? "" : mac;
        t.activeDriverName = !TextUtils.isEmpty(btName) ? btName : "Default";
        JSONArray arr = listDriversJson();
        for (int i = 0; i < arr.length(); i++) {
            JSONObject o = arr.optJSONObject(i);
            if (o != null && !TextUtils.isEmpty(mac) && mac.equalsIgnoreCase(o.optString("mac"))) {
                t.activeDriverName = o.optString("name", btName);
                int spd = o.optInt("speedLimitWarnKmh", -1);
                if (spd >= 0) t.speedLimitWarnKmh = spd;
                if (o.has("ttsEnabled")) {
                    boolean tts = o.optBoolean("ttsEnabled", true);
                    t.ttsEnabled = tts;
                    TtsAnnouncer.setEnabled(c, tts);
                }
                if (activeTripId >= 0 && !TextUtils.isEmpty(o.optString("defaultTag"))) {
                    setTripTag(activeTripId, o.optString("defaultTag"));
                }
                logEvent("INFO", "DRIVER", "Active Driver Profile: " + t.activeDriverName + " (" + mac + ")");
                return;
            }
        }
    }

    // ---- Built-In Passat B7 CFGC + DQ250 OEM Parts & Torque Spec Sheet ----
    public synchronized JSONArray getOemPartsSpecJson() {
        JSONArray arr = new JSONArray();
        try {
            arr.put(new JSONObject().put("part", "Engine Oil (CFGC 2.0 TDI)").put("oem", "VW 507.00 5W-30 LongLife III").put("spec", "4.3 L · Drain plug 30 Nm · 15,000 km"));
            arr.put(new JSONObject().put("part", "Oil Filter").put("oem", "03L 115 562 (Mann HU 7008 z)").put("spec", "Cap torque 20 Nm · Replace o-rings"));
            arr.put(new JSONObject().put("part", "Fuel Filter (Diesel)").put("oem", "3C0 127 434 (Mann PU 825 x)").put("spec", "30,000 km · Prime with VCDS/ignition before crank!"));
            arr.put(new JSONObject().put("part", "DQ250 6-Speed DSG Oil & Filter").put("oem", "G 052 182 A2 (6L) + Filter 02E 305 051 C").put("spec", "Every 60,000 km · Filter cap 20 Nm · Level check @ 35-45°C"));
            arr.put(new JSONObject().put("part", "Timing Belt + Water Pump").put("oem", "03L 198 119 F (Conti CT1139WP2)").put("spec", "210,000 km or 6-7 years · Stretch bolt torque critical"));
            arr.put(new JSONObject().put("part", "Coolant").put("oem", "G13 / TL 774-J").put("spec", "-35°C mix · 8.4 L total"));
            arr.put(new JSONObject().put("part", "Brakes & Rear EPB").put("oem", "Front 312mm · Rear 282mm (TRW)").put("spec", "Lug bolts 120 Nm · Rear caliper requires VCDS EPB open!"));
            arr.put(new JSONObject().put("part", "Battery (Start/Stop AGM/EFB)").put("oem", "000 915 105 CC (68-72Ah 680A AGM)").put("spec", "Code BEM/serial via VCDS on replacement"));
        } catch (Throwable ignored) {}
        return arr;
    }

    // ---- Reimburse / Expense Split CSV Export ----
    public synchronized String buildReimburseCsv(String filterTag, CarTelemetry t) {
        StringBuilder sb = new StringBuilder("TripID,Date,Tag,DistanceKm,StartOdoKm,EndOdoKm,FuelLiters,FuelCost,Currency,AvgL100,AvgKmh\n");
        java.text.SimpleDateFormat df = new java.text.SimpleDateFormat("yyyy-MM-dd HH:mm", java.util.Locale.US);
        String sym = t != null ? t.currencySymbol : "KM";
        double price = t != null ? t.defaultFuelPrice : 2.45;
        double sumKm = 0.0, sumL = 0.0, sumCost = 0.0;
        try {
            String sql = TextUtils.isEmpty(filterTag)
                    ? "SELECT id,start_ms,COALESCE(tag,''),distance_km,start_odo_km,end_odo_km,fuel_l,avg_fuel,avg_speed FROM trips WHERE active=0 ORDER BY start_ms DESC LIMIT 5000"
                    : "SELECT id,start_ms,COALESCE(tag,''),distance_km,start_odo_km,end_odo_km,fuel_l,avg_fuel,avg_speed FROM trips WHERE active=0 AND LOWER(COALESCE(tag,''))=LOWER(?) ORDER BY start_ms DESC LIMIT 5000";
            String[] args = TextUtils.isEmpty(filterTag) ? null : new String[]{filterTag.trim()};
            try (Cursor c = getReadableDatabase().rawQuery(sql, args)) {
                while (c.moveToNext()) {
                    double km = c.getDouble(3), fl = c.getDouble(6), cost = fl * price;
                    sumKm += km; sumL += fl; sumCost += cost;
                    sb.append(c.getLong(0)).append(',')
                      .append(df.format(new java.util.Date(c.getLong(1)))).append(',')
                      .append('"').append(c.getString(2).replace("\"", "")).append('"').append(',')
                      .append(String.format(java.util.Locale.US, "%.2f", km)).append(',')
                      .append(String.format(java.util.Locale.US, "%.1f", c.getDouble(4))).append(',')
                      .append(String.format(java.util.Locale.US, "%.1f", c.getDouble(5))).append(',')
                      .append(String.format(java.util.Locale.US, "%.2f", fl)).append(',')
                      .append(String.format(java.util.Locale.US, "%.2f", cost)).append(',')
                      .append(sym).append(',')
                      .append(String.format(java.util.Locale.US, "%.2f", c.getDouble(7))).append(',')
                      .append(String.format(java.util.Locale.US, "%.1f", c.getDouble(8))).append('\n');
                }
            }
            sb.append(String.format(java.util.Locale.US, "TOTAL,,\"%s\",%.2f,,,%.2f,%.2f,%s,,\n",
                    TextUtils.isEmpty(filterTag) ? "ALL" : filterTag, sumKm, sumL, sumCost, sym));
        } catch (Throwable ignored) {}
        return sb.toString();
    }
}
