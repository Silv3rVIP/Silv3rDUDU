package com.passatb7.callersync;

import android.content.ContentValues;
import android.content.Context;
import android.net.ConnectivityManager;
import android.net.LinkProperties;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.RouteInfo;
import android.net.wifi.WifiManager;
import android.os.Build;
import android.os.Environment;
import android.provider.MediaStore;
import android.text.TextUtils;
import android.util.Base64;
import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.HttpURLConnection;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.InterfaceAddress;
import java.net.NetworkInterface;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Enumeration;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Reliable Wi-Fi / Hotspot / Tailscale HTTP client (+ optional BT-only RPC):
 * - Binds local LAN/Hotspot URLs directly to Android's TRANSPORT_WIFI Network so cellular
 *   data (4G/5G) NEVER swallows connections to a no-internet car hotspot.
 * - Uses bidirectional UDP :48110 auto-discovery across Wi-Fi, Headunit AP & Phone AP.
 */
public final class AssistantApiClient {
    public static final int HEADUNIT_PORT = 48112;
    public static final int AVM_HTTP_PORT = 8555;
    public static final int AVM_RTSP_PORT = 8554;

    public static final int MODE_AUTO = 0;
    public static final int MODE_BT_ONLY = 1;
    public static final int MODE_REMOTE_RELAY = 2;

    private static final String PREFS = "passatb7_phone_assistant";
    private static final String KEY_HOST = "headunit_host";
    private static final String KEY_MODE = "transport_mode";

    public static volatile String sLastTransport = "Discovering...";
    public static volatile boolean sUsingBluetooth = false;
    public static volatile boolean sUsingRelay = false;

    private AssistantApiClient() {}

    public static void saveHost(Context ctx, String host) {
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                .putString(KEY_HOST, host == null ? "" : host.trim()).apply();
    }

    public static String getSavedHost(Context ctx) {
        return ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY_HOST, "");
    }

    public static void setTransportMode(Context ctx, int mode) {
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putInt(KEY_MODE, mode).apply();
    }

    public static int getTransportMode(Context ctx) {
        return ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getInt(KEY_MODE, MODE_AUTO);
    }

    public static String getEffectiveHost(Context ctx) {
        String h = getSavedHost(ctx);
        if (!TextUtils.isEmpty(h)) return h;
        String gw = getWifiGatewayIp(ctx);
        if (!TextUtils.isEmpty(gw)) return gw;
        return "192.168.43.1";
    }

    public static Network findWifiNetwork(Context ctx) {
        try {
            ConnectivityManager cm = (ConnectivityManager) ctx.getApplicationContext().getSystemService(Context.CONNECTIVITY_SERVICE);
            if (cm == null) return null;
            Network active = cm.getActiveNetwork();
            if (active != null) {
                NetworkCapabilities anc = cm.getNetworkCapabilities(active);
                if (anc != null && anc.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) {
                    return active;
                }
            }
            if (Build.VERSION.SDK_INT < 31) {
                @SuppressWarnings("deprecation")
                Network[] all = cm.getAllNetworks();
                for (Network n : all) {
                    NetworkCapabilities nc = cm.getNetworkCapabilities(n);
                    if (nc != null && nc.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) {
                        return n;
                    }
                }
            }
        } catch (Throwable ignored) {}
        return null;
    }

    public static HttpURLConnection openConnectionForUrl(Context ctx, String urlStr, String host) throws Exception {
        URL url = new URL(urlStr);
        boolean isTailscale = host != null && host.startsWith("100.");
        if (!isTailscale && ctx != null) {
            Network wifiNet = findWifiNetwork(ctx);
            if (wifiNet != null) {
                try {
                    return (HttpURLConnection) wifiNet.openConnection(url);
                } catch (Throwable ignored) {}
            }
        }
        return (HttpURLConnection) url.openConnection();
    }

    public static String getWifiGatewayIp(Context ctx) {
        try {
            ConnectivityManager cm = (ConnectivityManager) ctx.getApplicationContext().getSystemService(Context.CONNECTIVITY_SERVICE);
            Network wifiNet = findWifiNetwork(ctx);
            if (cm != null && wifiNet != null) {
                LinkProperties lp = cm.getLinkProperties(wifiNet);
                if (lp != null) {
                    for (RouteInfo r : lp.getRoutes()) {
                        InetAddress gw = r.getGateway();
                        if (gw instanceof Inet4Address && !gw.isLoopbackAddress() && !gw.isAnyLocalAddress()) {
                            return gw.getHostAddress();
                        }
                    }
                }
            }
        } catch (Throwable ignored) {}
        try {
            WifiManager wm = (WifiManager) ctx.getApplicationContext().getSystemService(Context.WIFI_SERVICE);
            if (wm != null && wm.getDhcpInfo() != null) {
                int gw = wm.getDhcpInfo().gateway;
                if (gw != 0) {
                    return String.format("%d.%d.%d.%d",
                            (gw & 0xff), (gw >> 8 & 0xff), (gw >> 16 & 0xff), (gw >> 24 & 0xff));
                }
            }
        } catch (Throwable ignored) {}
        return "";
    }

    /** Discovers headunit IP via UDP :48110 broadcast/unicast + LinkProperties gateway + ARP/common IPs. */
    public static String autoDiscoverHost(Context ctx) {
        Set<String> candidates = new LinkedHashSet<>();
        String saved = getSavedHost(ctx);
        if (!TextUtils.isEmpty(saved)) candidates.add(saved);
        String gw = getWifiGatewayIp(ctx);
        if (!TextUtils.isEmpty(gw)) candidates.add(gw);

        // 1) UDP auto-discovery (works for Headunit Hotspot, Phone Hotspot & Router)
        for (String uip : discoverOverUdp(ctx)) candidates.add(uip);

        // 2) Phone Hotspot connected ARP neighbors + standard gateways
        for (String arpIp : readArpIps()) candidates.add(arpIp);
        candidates.add("192.168.43.1");
        candidates.add("192.168.137.1");

        for (String c : candidates) {
            if (TextUtils.isEmpty(c)) continue;
            if (httpExchange(ctx, c, "GET", "http://" + c + ":" + HEADUNIT_PORT + "/api/live", null, 1100) != null) {
                saveHost(ctx, c);
                return c;
            }
        }
        return getEffectiveHost(ctx);
    }

    private static List<String> discoverOverUdp(Context ctx) {
        List<String> found = new ArrayList<>();
        try (DatagramSocket sock = new DatagramSocket()) {
            sock.setBroadcast(true);
            sock.setSoTimeout(700);
            Network wifiNet = findWifiNetwork(ctx);
            if (wifiNet != null) {
                try { wifiNet.bindSocket(sock); } catch (Throwable ignored) {}
            }
            String tok = RemoteCrypto.httpAuthToken(RemoteRelayClient.getPairingKey(ctx));
            JSONObject disc = new JSONObject();
            disc.put("type", "discover");
            if (!TextUtils.isEmpty(tok)) disc.put("token", tok);
            byte[] req = (disc.toString() + "\n").getBytes(StandardCharsets.UTF_8);
            Set<String> targets = new LinkedHashSet<>();
            targets.add("255.255.255.255");
            targets.add("192.168.43.255");
            targets.add("192.168.137.255");
            String gw = getWifiGatewayIp(ctx);
            if (!TextUtils.isEmpty(gw)) targets.add(gw);
            Enumeration<NetworkInterface> ifaces = NetworkInterface.getNetworkInterfaces();
            while (ifaces != null && ifaces.hasMoreElements()) {
                NetworkInterface ni = ifaces.nextElement();
                if (!ni.isUp() || ni.isLoopback()) continue;
                for (InterfaceAddress ia : ni.getInterfaceAddresses()) {
                    InetAddress bc = ia.getBroadcast();
                    if (bc != null) targets.add(bc.getHostAddress());
                }
            }
            for (String ip : targets) {
                try { sock.send(new DatagramPacket(req, req.length, InetAddress.getByName(ip), CarDispatcher.UDP_PORT)); }
                catch (Throwable ignored) {}
            }
            long end = System.currentTimeMillis() + 900L;
            byte[] buf = new byte[2048];
            while (System.currentTimeMillis() < end) {
                try {
                    DatagramPacket resp = new DatagramPacket(buf, buf.length);
                    sock.receive(resp);
                    if (resp.getAddress() != null) {
                        String src = resp.getAddress().getHostAddress();
                        if (!TextUtils.isEmpty(src)) found.add(src);
                    }
                    String txt = new String(resp.getData(), 0, resp.getLength(), StandardCharsets.UTF_8);
                    JSONObject j = new JSONObject(txt);
                    String h = j.optString("hostIp", "");
                    String hs = j.optString("hotspotIp", "");
                    String ts = j.optString("tailscaleIp", "");
                    if (!TextUtils.isEmpty(hs)) found.add(hs);
                    if (!TextUtils.isEmpty(h)) found.add(h);
                    if (!TextUtils.isEmpty(ts)) found.add(ts);
                } catch (Throwable ignored) {
                    break;
                }
            }
        } catch (Throwable ignored) {}
        return found;
    }

    private static List<String> readArpIps() {
        List<String> out = new ArrayList<>();
        if (Build.VERSION.SDK_INT >= 29) return out; // Blocked by SELinux on Android 10+
        try (BufferedReader br = new BufferedReader(new InputStreamReader(
                new java.io.FileInputStream("/proc/net/arp"), StandardCharsets.UTF_8))) {
            String line = br.readLine();
            while ((line = br.readLine()) != null) {
                String[] parts = line.trim().split("\\s+");
                if (parts.length > 0 && parts[0].contains(".")) out.add(parts[0]);
            }
        } catch (Throwable ignored) {}
        return out;
    }

    public static JSONObject fetchLive(Context ctx, String host) {
        JSONObject obj = exchangeJsonObj(ctx, host, "GET", "/api/live", null, 1400);
        if (obj != null) {
            String rk = obj.optString("remoteKey", "");
            if (!TextUtils.isEmpty(rk) && ctx != null) {
                RemoteRelayClient.savePairingKey(ctx, rk);
            }
            return obj;
        }
        int mode = getTransportMode(ctx);
        if (mode != MODE_BT_ONLY && RemoteRelayClient.getInstance().isConnected()) {
            JSONObject push = RemoteRelayClient.getInstance().getFreshLivePush(45_000L);
            if (push != null) {
                sUsingBluetooth = false;
                sUsingRelay = true;
                sLastTransport = "4G Cloud Relay (E2E)";
                return push;
            }
        }
        return null;
    }

    public static boolean isDirectLanMode(Context ctx) {
        return !sUsingRelay && !sUsingBluetooth;
    }

    public static JSONArray fetchTrips(Context ctx, String host) {
        return exchangeJsonArr(ctx, host, "GET", "/api/trips", 2500);
    }

    public static JSONObject fetchTripDetail(Context ctx, String host, long id) {
        return exchangeJsonObj(ctx, host, "GET", "/api/trip?id=" + id, null, 3000);
    }

    public static JSONObject fetchGarage(Context ctx, String host) {
        return exchangeJsonObj(ctx, host, "GET", "/api/garage", null, 2500);
    }

    public static JSONObject fetchSync(Context ctx, String host, long sinceMs) {
        return exchangeJsonObj(ctx, host, "GET", "/api/sync?since=" + sinceMs, null, 6000);
    }

    public static JSONObject fetchPerf(Context ctx, String host) {
        return exchangeJsonObj(ctx, host, "GET", "/api/perf", null, 3000);
    }

    public static JSONObject fetchAnalytics(Context ctx, String host) {
        return exchangeJsonObj(ctx, host, "GET", "/api/analytics", null, 3500);
    }

    public static JSONArray fetchGeofences(Context ctx, String host) {
        return exchangeJsonArr(ctx, host, "GET", "/api/geofences", 2500);
    }

    public static JSONObject fetchWalkaround(Context ctx, String host) {
        return exchangeJsonObj(ctx, host, "GET", "/api/camera/walkaround", null, 12000);
    }

    public static JSONObject fetchBackup(Context ctx, String host) {
        return exchangeJsonObj(ctx, host, "GET", "/api/backup/export", null, 8000);
    }

    public static JSONObject fetchVehicleProfile(Context ctx, String host) {
        return exchangeJsonObj(ctx, host, "GET", "/api/vehicle/profile", null, 3500);
    }

    public static JSONObject saveVehicleProfile(Context ctx, String host, JSONObject profile) {
        return postJson(ctx, host, "/api/vehicle/profile", profile);
    }

    public static JSONObject importVehicleHistory(Context ctx, String host, JSONObject payload) {
        return postJson(ctx, host, "/api/vehicle/history/import", payload);
    }

    public static JSONObject uploadVehicleMedia(Context ctx, String host, String name, String b64Data) {
        try {
            JSONObject p = new JSONObject();
            p.put("name", name);
            p.put("dataB64", b64Data);
            return postJson(ctx, host, "/api/vehicle/media/upload", p);
        } catch (Throwable t) {
            return null;
        }
    }

    public static JSONArray listVehicleMedia(Context ctx, String host) {
        return exchangeJsonArr(ctx, host, "GET", "/api/vehicle/media/list", 4000);
    }

    public static JSONObject checkCarUpdate(Context ctx, String host) {
        return exchangeJsonObj(ctx, host, "GET", "/api/update/check", null, 7000);
    }

    public static JSONObject applyCarUpdate(Context ctx, String host) {
        return exchangeJsonObj(ctx, host, "POST", "/api/update/apply", "{}", 35000);
    }

    public static JSONObject fetchServiceChecklist(Context ctx, String host) {
        return exchangeJsonObj(ctx, host, "GET", "/api/service/list", null, 3000);
    }

    public static JSONObject fetchCommutes(Context ctx, String host) {
        return exchangeJsonObj(ctx, host, "GET", "/api/commutes", null, 3500);
    }

    public static JSONObject fetchTires(Context ctx, String host) {
        return exchangeJsonObj(ctx, host, "GET", "/api/tires", null, 3000);
    }

    public static JSONObject saveTires(Context ctx, String host, JSONObject payload) {
        return postJson(ctx, host, "/api/tires", payload);
    }

    public static JSONObject fetchDocs(Context ctx, String host) {
        return exchangeJsonObj(ctx, host, "GET", "/api/docs", null, 3000);
    }

    public static JSONObject saveDocs(Context ctx, String host, JSONObject payload) {
        return postJson(ctx, host, "/api/docs", payload);
    }

    public static JSONObject setValet(Context ctx, String host, boolean active) {
        return exchangeJsonObj(ctx, host, "GET", "/api/valet?active=" + (active ? "1" : "0"), null, 3000);
    }

    public static JSONObject fetchBatterySoh(Context ctx, String host) {
        return exchangeJsonObj(ctx, host, "GET", "/api/battery/soh", null, 3000);
    }

    public static JSONObject fetchStations(Context ctx, String host) {
        return exchangeJsonObj(ctx, host, "GET", "/api/stations", null, 3500);
    }

    public static JSONArray fetchHazards(Context ctx, String host) {
        return exchangeJsonArr(ctx, host, "GET", "/api/hazards", 3000);
    }

    public static JSONArray addHazard(Context ctx, String host, JSONObject cam) {
        String raw = exchangeRaw(ctx, host, "POST", "/api/hazards", cam != null ? cam.toString() : "{}", 3000);
        try { return !TextUtils.isEmpty(raw) ? new JSONArray(raw) : null; } catch (Throwable ignored) { return null; }
    }

    public static JSONObject setTripTag(Context ctx, String host, long tripId, String tag) {
        try {
            JSONObject p = new JSONObject();
            p.put("id", tripId);
            p.put("tag", tag == null ? "" : tag);
            return postJson(ctx, host, "/api/trip/tag", p);
        } catch (Throwable ignored) { return null; }
    }

    public static String fetchMonthlyReportHtml(Context ctx, String host) {
        return exchangeRaw(ctx, host, "GET", "/api/report/monthly.html", null, 5000);
    }

    public static JSONArray fetchOemParts(Context ctx, String host) {
        return exchangeJsonArr(ctx, host, "GET", "/api/parts", 3000);
    }

    public static JSONArray fetchDrivers(Context ctx, String host) {
        return exchangeJsonArr(ctx, host, "GET", "/api/drivers", 3000);
    }

    public static JSONArray saveDriver(Context ctx, String host, JSONObject drv) {
        String raw = exchangeRaw(ctx, host, "POST", "/api/drivers", drv != null ? drv.toString() : "{}", 3000);
        try { return !TextUtils.isEmpty(raw) ? new JSONArray(raw) : null; } catch (Throwable ignored) { return null; }
    }

    public static String fetchReimburseCsv(Context ctx, String host, String tag) {
        String q = TextUtils.isEmpty(tag) ? "" : ("?tag=" + android.net.Uri.encode(tag));
        return exchangeRaw(ctx, host, "GET", "/api/trips/reimburse.csv" + q, null, 5000);
    }

    public static JSONObject fetchSentryStatus(Context ctx, String host, String query) {
        return exchangeJsonObj(ctx, host, "GET", "/api/camera/sentry" + (query == null ? "" : query), null, 4500);
    }

    public static String fetchMechanicReportHtml(Context ctx, String host) {
        return exchangeRaw(ctx, host, "GET", "/api/dtc/report.html", null, 5000);
    }

    public static byte[] fetchParkSnapBytes(Context ctx, String host) {
        int mode = getTransportMode(ctx);
        if (mode == MODE_AUTO) {
            byte[] hb = httpGetBytes(ctx, host, "http://" + host + ":" + HEADUNIT_PORT + "/api/park/snap.jpg", 2000);
            if (hb != null && hb.length > 512) return hb;
        }
        if (!TextUtils.isEmpty(RemoteRelayClient.getPairingKey(ctx))) {
            JSONObject rRpc = RemoteRelayClient.getInstance().requestRpc(ctx, "GET", "/api/park/snap.jpg", null, 768, 5000);
            if (rRpc != null && rRpc.optInt("code") == 200) {
                String b64 = rRpc.optString("b64", "");
                if (!TextUtils.isEmpty(b64)) return Base64.decode(b64, Base64.DEFAULT);
            }
        }
        return null;
    }

    public static String downloadDvrClipToDownloads(Context ctx, String host, String path, String name, long expectedSize) {
        try {
            String safeName = TextUtils.isEmpty(name) ? ("PassatB7_DVR_" + System.currentTimeMillis() + ".ts") : name;
            String mime = safeName.endsWith(".jpg") ? "image/jpeg" : "video/mp2t";
            android.net.Uri outUri;
            ContentValues cv = new ContentValues();
            cv.put(MediaStore.MediaColumns.DISPLAY_NAME, safeName);
            cv.put(MediaStore.MediaColumns.MIME_TYPE, mime);
            if (Build.VERSION.SDK_INT >= 29) {
                cv.put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/PassatB7_DVR");
                outUri = ctx.getContentResolver().insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, cv);
            } else {
                java.io.File dir = new java.io.File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), "PassatB7_DVR");
                dir.mkdirs();
                outUri = android.net.Uri.fromFile(new java.io.File(dir, safeName));
            }
            if (outUri == null) return "Failed creating Download entry";

            long totalWritten = 0L;
            try (OutputStream os = ctx.getContentResolver().openOutputStream(outUri)) {
                int mode = getTransportMode(ctx);
                boolean directDone = false;
                if (mode == MODE_AUTO) {
                    HttpURLConnection conn = null;
                    try {
                        String urlStr = "http://" + host + ":" + AVM_HTTP_PORT + "/dvr/file?path=" + android.net.Uri.encode(path);
                        conn = openConnectionForUrl(ctx, urlStr, host);
                        conn.setConnectTimeout(2000);
                        conn.setReadTimeout(15000);
                        if (conn.getResponseCode() == 200) {
                            byte[] buf = new byte[16384];
                            try (InputStream is = conn.getInputStream()) {
                                int n;
                                while ((n = is.read(buf)) > 0) {
                                    os.write(buf, 0, n);
                                    totalWritten += n;
                                }
                            }
                            directDone = true;
                        }
                    } catch (Throwable ignored) {
                    } finally {
                        if (conn != null) conn.disconnect();
                    }
                }
                if (!directDone) {
                    long offset = 0L;
                    long total = expectedSize > 0 ? expectedSize : Long.MAX_VALUE;
                    int chunkSize = 98304;
                    while (offset < total) {
                        String cp = "/avm/dvr/chunk?path=" + android.net.Uri.encode(path) + "&offset=" + offset + "&len=" + chunkSize;
                        JSONObject resp = (!TextUtils.isEmpty(RemoteRelayClient.getPairingKey(ctx)))
                                ? RemoteRelayClient.getInstance().requestRpc(ctx, "GET", cp, null, 0, 12000)
                                : null;
                        if (resp == null || resp.optInt("code") != 200) {
                            return "Remote DVR download interrupted at " + (totalWritten / 1024) + " KB";
                        }
                        long ts = resp.optLong("totalSize", 0L);
                        if (ts > 0) total = ts;
                        String b64 = resp.optString("b64", "");
                        if (TextUtils.isEmpty(b64)) break;
                        byte[] bytes = Base64.decode(b64, Base64.DEFAULT);
                        if (bytes.length == 0) break;
                        os.write(bytes);
                        offset += bytes.length;
                        totalWritten += bytes.length;
                        if (bytes.length < chunkSize && total == Long.MAX_VALUE) break;
                    }
                }
            }
            return "Saved Downloads/PassatB7_DVR/" + safeName + " (" + (totalWritten / 1024) + " KB)";
        } catch (Throwable t) {
            return "DVR download err: " + t.getMessage();
        }
    }

    public static JSONArray fetchDvrList(Context ctx, String host) {
        int mode = getTransportMode(ctx);
        if (mode == MODE_AUTO) {
            String s = httpExchange(ctx, host, "GET", "http://" + host + ":" + AVM_HTTP_PORT + "/dvr/list", null, 1800);
            if (s != null) {
                try { return new JSONArray(s); } catch (Throwable ignored) {}
            }
        }
        return exchangeJsonArr(ctx, host, "GET", "/avm/dvr/list", 3500);
    }

    public static JSONObject postJson(Context ctx, String host, String path, JSONObject payload) {
        return exchangeJsonObj(ctx, host, "POST", path, payload == null ? null : payload.toString(), 2500);
    }

    private static boolean requiresPost(String path) {
        if (path == null) return false;
        int q = path.indexOf('?');
        String base = q >= 0 ? path.substring(0, q) : path;
        return "/api/system/adb".equals(base)
                || "/api/system/reboot".equals(base)
                || "/api/update/apply".equals(base)
                || "/api/dtc/clear".equals(base)
                || "/api/trips/clear".equals(base)
                || "/api/logs/clear".equals(base)
                || "/api/backup/restore".equals(base);
    }

    public static JSONObject triggerCommand(Context ctx, String host, String path) {
        String method = requiresPost(path) ? "POST" : "GET";
        return exchangeJsonObj(ctx, host, method, path, "POST".equals(method) ? "{}" : null, 2500);
    }

    /** Fetches raw JPEG snapshot over HTTP (:8555), Bluetooth SPP, or Mobile 4G Cloud Relay (E2E). */
    public static byte[] fetchSnapshotBytes(Context ctx, String host, String viewMode) {
        int mode = getTransportMode(ctx);
        if (mode == MODE_AUTO) {
            byte[] httpBytes = httpGetBytes(ctx, host, "http://" + host + ":" + AVM_HTTP_PORT + "/snap.jpg?view=" + viewMode, 1800);
            if (httpBytes != null && httpBytes.length > 512) {
                sUsingBluetooth = false;
                sUsingRelay = false;
                return httpBytes;
            }
            if (BluetoothRpcClient.getInstance().isConnected()) {
                JSONObject rpc = BluetoothRpcClient.getInstance().requestRpc(
                        ctx, "GET", "/avm/snap.jpg?view=" + viewMode, null, 4500);
                if (rpc != null && rpc.optInt("code") == 200) {
                    String b64 = rpc.optString("b64", "");
                    if (!TextUtils.isEmpty(b64)) {
                        sUsingBluetooth = true;
                        sUsingRelay = false;
                        return Base64.decode(b64, Base64.DEFAULT);
                    }
                }
            }
            if (!TextUtils.isEmpty(RemoteRelayClient.getPairingKey(ctx))) {
                JSONObject rRpc = RemoteRelayClient.getInstance().requestRpc(
                        ctx, "GET", "/avm/snap.jpg?view=" + viewMode, null, 768, 5500);
                if (rRpc != null && rRpc.optInt("code") == 200) {
                    String b64 = rRpc.optString("b64", "");
                    if (!TextUtils.isEmpty(b64)) {
                        sUsingBluetooth = false;
                        sUsingRelay = true;
                        sLastTransport = "4G Cloud Relay (E2E)";
                        return Base64.decode(b64, Base64.DEFAULT);
                    }
                }
            }
            return null;
        }
        if (mode == MODE_BT_ONLY) {
            JSONObject rpc = BluetoothRpcClient.getInstance().requestRpc(
                    ctx, "GET", "/avm/snap.jpg?view=" + viewMode, null, 4500);
            if (rpc != null && rpc.optInt("code") == 200) {
                String b64 = rpc.optString("b64", "");
                if (!TextUtils.isEmpty(b64)) {
                    sUsingBluetooth = true;
                    sUsingRelay = false;
                    return Base64.decode(b64, Base64.DEFAULT);
                }
            }
            return null;
        }
        JSONObject rRpc = RemoteRelayClient.getInstance().requestRpc(
                ctx, "GET", "/avm/snap.jpg?view=" + viewMode, null, 768, 5500);
        if (rRpc != null && rRpc.optInt("code") == 200) {
            String b64 = rRpc.optString("b64", "");
            if (!TextUtils.isEmpty(b64)) {
                sUsingBluetooth = false;
                sUsingRelay = true;
                sLastTransport = "4G Cloud Relay (E2E)";
                return Base64.decode(b64, Base64.DEFAULT);
            }
        }
        return null;
    }

    public static String saveSnapshotToGallery(Context ctx, String host, String viewMode) {
        try {
            byte[] buf = fetchSnapshotBytes(ctx, host, viewMode);
            if (buf == null || buf.length < 512) return "No camera frame available";
            String name = "PassatB7_360_" + System.currentTimeMillis() + ".jpg";
            ContentValues cv = new ContentValues();
            cv.put(MediaStore.Images.Media.DISPLAY_NAME, name);
            cv.put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg");
            if (Build.VERSION.SDK_INT >= 29) {
                cv.put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/PassatB7");
            }
            android.net.Uri uri = ctx.getContentResolver().insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, cv);
            if (uri == null) return "Gallery insert failed";
            try (OutputStream os = ctx.getContentResolver().openOutputStream(uri)) {
                os.write(buf);
            }
            return "Saved Pictures/PassatB7/" + name;
        } catch (Throwable t) {
            return "Snapshot err: " + t.getMessage();
        }
    }

    private static JSONObject exchangeJsonObj(Context ctx, String host, String method, String path, String body, int timeoutMs) {
        String s = exchangeRaw(ctx, host, method, path, body, timeoutMs);
        if (s == null) return null;
        try { return new JSONObject(s); } catch (Throwable t) { return null; }
    }

    private static JSONArray exchangeJsonArr(Context ctx, String host, String method, String path, int timeoutMs) {
        String s = exchangeRaw(ctx, host, method, path, null, timeoutMs);
        if (s == null) return null;
        try { return new JSONArray(s); } catch (Throwable t) { return null; }
    }

    private static String exchangeRaw(Context ctx, String host, String method, String path, String body, int timeoutMs) {
        int mode = getTransportMode(ctx);
        if (mode == MODE_AUTO) {
            String http = httpExchange(ctx, host, method, "http://" + host + ":" + HEADUNIT_PORT + path, body, timeoutMs);
            if (http != null) {
                sUsingBluetooth = false;
                sUsingRelay = false;
                sLastTransport = (host != null && host.startsWith("100.")) ? "Tailscale" : "Wi-Fi / Hotspot";
                return http;
            }
            if (BluetoothRpcClient.getInstance().isConnected()) {
                JSONObject rpc = BluetoothRpcClient.getInstance().requestRpc(ctx, method, path, body, Math.max(2800L, timeoutMs + 1000L));
                if (rpc != null && rpc.optInt("code", 500) < 400) {
                    sUsingBluetooth = true;
                    sUsingRelay = false;
                    sLastTransport = "Bluetooth Only";
                    return rpc.optString("body", "");
                }
            }
            if (!TextUtils.isEmpty(RemoteRelayClient.getPairingKey(ctx))) {
                JSONObject rRpc = RemoteRelayClient.getInstance().requestRpc(ctx, method, path, body, 0, Math.max(4000L, timeoutMs + 2200L));
                if (rRpc != null && rRpc.optInt("code", 500) < 400) {
                    sUsingBluetooth = false;
                    sUsingRelay = true;
                    sLastTransport = "4G Cloud Relay (E2E)";
                    return rRpc.optString("body", "");
                }
            }
            return null;
        }
        if (mode == MODE_BT_ONLY) {
            JSONObject rpc = BluetoothRpcClient.getInstance().requestRpc(ctx, method, path, body, Math.max(2800L, timeoutMs + 1000L));
            if (rpc != null && rpc.optInt("code", 500) < 400) {
                sUsingBluetooth = true;
                sUsingRelay = false;
                sLastTransport = "Bluetooth Only";
                return rpc.optString("body", "");
            }
            return null;
        }
        // MODE_REMOTE_RELAY
        if (!TextUtils.isEmpty(RemoteRelayClient.getPairingKey(ctx))) {
            JSONObject rRpc = RemoteRelayClient.getInstance().requestRpc(ctx, method, path, body, 0, Math.max(4000L, timeoutMs + 2200L));
            if (rRpc != null && rRpc.optInt("code", 500) < 400) {
                sUsingBluetooth = false;
                sUsingRelay = true;
                sLastTransport = "4G Cloud Relay (E2E)";
                return rRpc.optString("body", "");
            }
        }
        return null;
    }

    private static String httpExchange(Context ctx, String host, String method, String urlStr, String body, int timeoutMs) {
        HttpURLConnection conn = null;
        try {
            conn = openConnectionForUrl(ctx, urlStr, host);
            conn.setRequestMethod(method);
            conn.setConnectTimeout(timeoutMs);
            conn.setReadTimeout(timeoutMs);
            String tok = ctx != null ? RemoteCrypto.httpAuthToken(RemoteRelayClient.getPairingKey(ctx)) : "";
            if (!TextUtils.isEmpty(tok)) conn.setRequestProperty("X-PB7-Token", tok);
            if ("POST".equals(method) && !TextUtils.isEmpty(body)) {
                conn.setDoOutput(true);
                conn.setRequestProperty("Content-Type", "application/json; charset=utf-8");
                try (OutputStream os = conn.getOutputStream()) {
                    os.write(body.getBytes(StandardCharsets.UTF_8));
                }
            }
            if (conn.getResponseCode() != 200) return null;
            try (BufferedReader br = new BufferedReader(new InputStreamReader(conn.getInputStream(), StandardCharsets.UTF_8))) {
                StringBuilder sb = new StringBuilder();
                String line;
                while ((line = br.readLine()) != null) sb.append(line);
                return sb.toString();
            }
        } catch (Throwable ignored) {
            return null;
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    private static byte[] httpGetBytes(Context ctx, String host, String urlStr, int timeoutMs) {
        HttpURLConnection conn = null;
        try {
            conn = openConnectionForUrl(ctx, urlStr, host);
            conn.setConnectTimeout(timeoutMs);
            conn.setReadTimeout(timeoutMs);
            String tok = ctx != null ? RemoteCrypto.httpAuthToken(RemoteRelayClient.getPairingKey(ctx)) : "";
            if (!TextUtils.isEmpty(tok)) conn.setRequestProperty("X-PB7-Token", tok);
            if (conn.getResponseCode() != 200) return null;
            byte[] tmp = new byte[8192];
            java.io.ByteArrayOutputStream baos = new java.io.ByteArrayOutputStream();
            try (InputStream is = conn.getInputStream()) {
                int n;
                while ((n = is.read(tmp)) > 0) baos.write(tmp, 0, n);
            }
            return baos.toByteArray();
        } catch (Throwable ignored) {
            return null;
        } finally {
            if (conn != null) conn.disconnect();
        }
    }
}
