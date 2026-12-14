package com.passatb7.shared;

import android.content.Context;
import android.location.Location;
import android.location.LocationManager;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadFactory;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Finds the nearest gas stations for the current GPS location using OpenStreetMap Overpass API
 * plus recent refuel station history, without external dependencies or Google Play Services.
 */
public final class SharedFuelStationFinder {

    public static final class StationCandidate {
        public final String name;
        public final double distanceM;
        public final boolean fromMap;

        public StationCandidate(String name, double distanceM, boolean fromMap) {
            this.name = name;
            this.distanceM = distanceM;
            this.fromMap = fromMap;
        }

        public String displayChip() {
            if (!fromMap || distanceM < 0.0) return name;
            if (distanceM < 950.0) {
                return String.format(Locale.US, "%s (%dm)", name, Math.round(distanceM));
            }
            return String.format(Locale.US, "%s (%.1fkm)", name, distanceM / 1000.0);
        }
    }

    public static final class LookupResult {
        public final List<StationCandidate> stations;
        public final boolean hasCoords;
        public final boolean mapLookupOk;

        public LookupResult(List<StationCandidate> stations, boolean hasCoords, boolean mapLookupOk) {
            this.stations = stations;
            this.hasCoords = hasCoords;
            this.mapLookupOk = mapLookupOk;
        }
    }

    public interface Callback {
        void onResult(LookupResult result);
    }

    private static final String[] OVERPASS_ENDPOINTS = {
            "https://overpass-api.de/api/interpreter",
            "https://overpass.kumi.systems/api/interpreter"
    };
    private static final long CACHE_TTL_MS = 120_000L;
    private static final double CACHE_RADIUS_M = 250.0;
    private static final Handler UI = new Handler(Looper.getMainLooper());
    private static final ExecutorService EXEC = Executors.newSingleThreadExecutor(new ThreadFactory() {
        @Override public Thread newThread(Runnable r) {
            Thread t = new Thread(r, "Pb7StationFinder");
            t.setDaemon(true);
            return t;
        }
    });

    private static double cachedLat = 0.0;
    private static double cachedLon = 0.0;
    private static long cachedMs = 0L;
    private static List<StationCandidate> cachedNearby = Collections.emptyList();

    private SharedFuelStationFinder() {}

    public static double[] resolveCoordinates(Context ctx, double hintLat, double hintLon) {
        if (isValidCoords(hintLat, hintLon)) {
            return new double[]{hintLat, hintLon};
        }
        if (ctx != null) {
            try {
                LocationManager lm = (LocationManager) ctx.getApplicationContext().getSystemService(Context.LOCATION_SERVICE);
                if (lm != null) {
                    Location best = null;
                    String[] providers = {
                            LocationManager.GPS_PROVIDER,
                            LocationManager.NETWORK_PROVIDER,
                            LocationManager.PASSIVE_PROVIDER
                    };
                    for (String p : providers) {
                        try {
                            Location loc = lm.getLastKnownLocation(p);
                            if (loc != null && isValidCoords(loc.getLatitude(), loc.getLongitude())) {
                                if (best == null || loc.getTime() > best.getTime()) {
                                    best = loc;
                                }
                            }
                        } catch (SecurityException ignored) {
                        } catch (Throwable ignored) {}
                    }
                    if (best != null) {
                        return new double[]{best.getLatitude(), best.getLongitude()};
                    }
                }
            } catch (Throwable ignored) {}
        }
        return new double[]{0.0, 0.0};
    }

    public static void findStationsAsync(final Context ctx, final double hintLat, final double hintLon,
                                         final JSONArray refuelsHistory, final boolean forceRefresh,
                                         final Callback cb) {
        if (cb == null) return;
        EXEC.execute(new Runnable() {
            @Override public void run() {
                final LookupResult res = findStations(ctx, hintLat, hintLon, refuelsHistory, forceRefresh);
                UI.post(new Runnable() {
                    @Override public void run() { cb.onResult(res); }
                });
            }
        });
    }

    public static LookupResult findStations(Context ctx, double hintLat, double hintLon,
                                            JSONArray refuelsHistory, boolean forceRefresh) {
        double[] coords = resolveCoordinates(ctx, hintLat, hintLon);
        double lat = coords[0], lon = coords[1];
        boolean hasCoords = isValidCoords(lat, lon);
        boolean mapOk = false;

        List<StationCandidate> combined = new ArrayList<>();
        Set<String> seenNames = new HashSet<>();

        if (hasCoords) {
            List<StationCandidate> mapStations = getNearbyMapStations(lat, lon, forceRefresh);
            if (mapStations != null) {
                mapOk = true;
                for (StationCandidate s : mapStations) {
                    String norm = normalizeName(s.name);
                    if (!norm.isEmpty() && seenNames.add(norm)) {
                        combined.add(s);
                    }
                }
            }
        }

        for (StationCandidate hist : extractRecentStations(refuelsHistory, 5)) {
            String norm = normalizeName(hist.name);
            if (!norm.isEmpty() && seenNames.add(norm)) {
                combined.add(hist);
            }
        }
        return new LookupResult(combined, hasCoords, mapOk);
    }

    public static List<StationCandidate> extractRecentStations(JSONArray refuelsHistory, int maxCount) {
        List<StationCandidate> out = new ArrayList<>();
        if (refuelsHistory == null || refuelsHistory.length() == 0) return out;
        final Map<String, Integer> counts = new HashMap<>();
        final Map<String, Long> latestTs = new HashMap<>();
        final Map<String, String> displayByNorm = new HashMap<>();
        for (int i = 0; i < refuelsHistory.length(); i++) {
            JSONObject r = refuelsHistory.optJSONObject(i);
            if (r == null) continue;
            String raw = r.optString("station", "").trim();
            if (raw.isEmpty() || "Auto-Detected".equalsIgnoreCase(raw) || "Station --".equalsIgnoreCase(raw)) {
                continue;
            }
            String norm = normalizeName(raw);
            if (norm.isEmpty()) continue;
            Integer curCount = counts.get(norm);
            counts.put(norm, (curCount == null ? 0 : curCount) + 1);
            long ts = r.optLong("ts", 0L);
            Long curTs = latestTs.get(norm);
            if (curTs == null || ts >= curTs) {
                latestTs.put(norm, ts);
                displayByNorm.put(norm, raw);
            }
        }
        List<String> norms = new ArrayList<>(counts.keySet());
        Collections.sort(norms, new Comparator<String>() {
            @Override public int compare(String a, String b) {
                long ta = latestTs.containsKey(a) ? latestTs.get(a) : 0L;
                long tb = latestTs.containsKey(b) ? latestTs.get(b) : 0L;
                int cmp = Long.compare(tb, ta);
                if (cmp != 0) return cmp;
                int ca = counts.containsKey(a) ? counts.get(a) : 0;
                int cb = counts.containsKey(b) ? counts.get(b) : 0;
                return Integer.compare(cb, ca);
            }
        });
        for (String norm : norms) {
            out.add(new StationCandidate(displayByNorm.get(norm), -1.0, false));
            if (out.size() >= maxCount) break;
        }
        return out;
    }

    private static synchronized List<StationCandidate> getNearbyMapStations(double lat, double lon, boolean force) {
        long now = System.currentTimeMillis();
        if (!force && (now - cachedMs) < CACHE_TTL_MS && isValidCoords(cachedLat, cachedLon)
                && haversineMeters(lat, lon, cachedLat, cachedLon) <= CACHE_RADIUS_M) {
            return cachedNearby;
        }
        List<StationCandidate> fresh = queryOverpassStations(lat, lon, 3000);
        if (fresh != null) {
            cachedLat = lat;
            cachedLon = lon;
            cachedMs = now;
            cachedNearby = fresh;
        }
        return fresh;
    }

    private static List<StationCandidate> queryOverpassStations(double lat, double lon, int radiusM) {
        String ql = String.format(Locale.US,
                "[out:json][timeout:6];(node[\"amenity\"=\"fuel\"](around:%d,%.6f,%.6f);"
                        + "way[\"amenity\"=\"fuel\"](around:%d,%.6f,%.6f););out center tags 18;",
                radiusM, lat, lon, radiusM, lat, lon);
        for (String endpoint : OVERPASS_ENDPOINTS) {
            HttpURLConnection c = null;
            try {
                c = (HttpURLConnection) new URL(endpoint).openConnection();
                c.setRequestMethod("POST");
                c.setConnectTimeout(5500);
                c.setReadTimeout(6500);
                c.setDoOutput(true);
                c.setRequestProperty("Content-Type", "application/x-www-form-urlencoded; charset=UTF-8");
                c.setRequestProperty("User-Agent", "PassatB7Connect/3.6");
                byte[] body = ("data=" + URLEncoder.encode(ql, "UTF-8")).getBytes(StandardCharsets.UTF_8);
                try (OutputStream os = c.getOutputStream()) {
                    os.write(body);
                }
                int code = c.getResponseCode();
                if (code < 200 || code >= 300) continue;
                String jsonStr = readUtf8(c.getInputStream());
                JSONObject root = new JSONObject(jsonStr);
                JSONArray els = root.optJSONArray("elements");
                if (els == null) continue;
                List<StationCandidate> parsed = parseOverpassElements(els, lat, lon);
                return parsed;
            } catch (Throwable ignored) {
            } finally {
                if (c != null) try { c.disconnect(); } catch (Throwable ignored) {}
            }
        }
        return null;
    }

    private static List<StationCandidate> parseOverpassElements(JSONArray els, double userLat, double userLon) {
        List<StationCandidate> raw = new ArrayList<>();
        for (int i = 0; i < els.length(); i++) {
            JSONObject el = els.optJSONObject(i);
            if (el == null) continue;
            JSONObject tags = el.optJSONObject("tags");
            double sLat = el.optDouble("lat", 0.0);
            double sLon = el.optDouble("lon", 0.0);
            if (!isValidCoords(sLat, sLon)) {
                JSONObject ctr = el.optJSONObject("center");
                if (ctr != null) {
                    sLat = ctr.optDouble("lat", 0.0);
                    sLon = ctr.optDouble("lon", 0.0);
                }
            }
            if (!isValidCoords(sLat, sLon)) continue;
            String label = buildStationName(tags);
            if (TextUtils.isEmpty(label)) continue;
            double distM = haversineMeters(userLat, userLon, sLat, sLon);
            raw.add(new StationCandidate(label, distM, true));
        }
        Collections.sort(raw, new Comparator<StationCandidate>() {
            @Override public int compare(StationCandidate a, StationCandidate b) {
                return Double.compare(a.distanceM, b.distanceM);
            }
        });
        // Keep closest instance of duplicate names (e.g., node + way for the same station)
        List<StationCandidate> deduped = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (StationCandidate sc : raw) {
            String key = normalizeName(sc.name);
            if (seen.add(key)) {
                deduped.add(sc);
                if (deduped.size() >= 6) break;
            }
        }
        return deduped;
    }

    private static String buildStationName(JSONObject tags) {
        if (tags == null) return "Gas Station";
        String name = tags.optString("name", "").trim();
        String brand = tags.optString("brand", "").trim();
        String operator = tags.optString("operator", "").trim();
        String street = tags.optString("addr:street", "").trim();

        String best;
        if (!name.isEmpty() && !brand.isEmpty()) {
            best = name.toLowerCase(Locale.US).contains(brand.toLowerCase(Locale.US))
                    ? name
                    : (brand + " · " + name);
        } else if (!name.isEmpty()) {
            best = name;
        } else if (!brand.isEmpty()) {
            best = street.isEmpty() ? brand : (brand + " (" + street + ")");
        } else if (!operator.isEmpty()) {
            best = operator;
        } else {
            best = street.isEmpty() ? "Gas Station" : ("Pump · " + street);
        }
        if (best.length() > 64) best = best.substring(0, 64).trim();
        return best;
    }

    public static boolean isValidCoords(double lat, double lon) {
        return !(Math.abs(lat) < 0.005 && Math.abs(lon) < 0.005)
                && Math.abs(lat) <= 90.0 && Math.abs(lon) <= 180.0;
    }

    public static double haversineMeters(double lat1, double lon1, double lat2, double lon2) {
        double r = 6371000.0;
        double dLat = Math.toRadians(lat2 - lat1);
        double dLon = Math.toRadians(lon2 - lon1);
        double a = Math.sin(dLat / 2.0) * Math.sin(dLat / 2.0)
                + Math.cos(Math.toRadians(lat1)) * Math.cos(Math.toRadians(lat2))
                * Math.sin(dLon / 2.0) * Math.sin(dLon / 2.0);
        return r * 2.0 * Math.atan2(Math.sqrt(a), Math.sqrt(1.0 - a));
    }

    private static String normalizeName(String s) {
        if (s == null) return "";
        return s.trim().toLowerCase(Locale.US).replaceAll("[^a-z0-9čćžšđ]+", " ").trim();
    }

    private static String readUtf8(InputStream is) throws Exception {
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        byte[] buf = new byte[4096];
        int n;
        while ((n = is.read(buf)) > 0) baos.write(buf, 0, n);
        return new String(baos.toByteArray(), StandardCharsets.UTF_8);
    }
}
