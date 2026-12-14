package com.passatb7.headunit;

import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothServerSocket;
import android.bluetooth.BluetoothSocket;
import android.text.TextUtils;
import android.util.Base64;
import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.HttpURLConnection;
import java.net.InetSocketAddress;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import org.json.JSONObject;

/**
 * Bidirectional Bluetooth RFCOMM SPP + Wi-Fi UDP server on the Passat B7 headunit:
 * - Requires paired (BOND_BONDED) BT device + shared pairing token for RFCOMM/UDP RPC & control packets
 * - Strictly validates loopback RPC target paths to prevent URL authority SSRF
 * - Uses bounded executors and closes all sockets/connections cleanly in finally blocks
 */
public class VoipReceiverServer {
    public static final int UDP_PORT = 48110;
    public static final UUID SPP_UUID = UUID.fromString("8f3c6a10-4b2e-4f88-9b7a-481100000001");
    private static final String SPP_NAME = "PassatB7CallerSync";

    public interface Callback {
        void onVoipEvent(String appName, String callerName, String number, String state);
        void onPhoneNotification(String pkg, String appName, String title, String text, long timeMs);
    }

    private final Callback callback;
    private volatile boolean running = false;
    private Thread udpThread;
    private Thread sppThread;
    private volatile DatagramSocket udpSocket;
    private volatile BluetoothServerSocket sppServer;
    private volatile OutputStream activeSppOut;
    private volatile Object activeSppLock;
    private final ThreadPoolExecutor rpcPool = new ThreadPoolExecutor(
            2, 6, 30L, TimeUnit.SECONDS,
            new ArrayBlockingQueue<Runnable>(32),
            new ThreadFactory() {
                @Override public Thread newThread(Runnable r) {
                    Thread t = new Thread(r, "Pb7BtRpc");
                    t.setDaemon(true);
                    return t;
                }
            },
            new ThreadPoolExecutor.DiscardPolicy());

    public VoipReceiverServer(Callback callback) {
        this.callback = callback;
    }

    public synchronized void start() {
        if (running) return;
        running = true;
        udpThread = new Thread(new Runnable() {
            @Override public void run() { runUdpLoop(); }
        }, "VoipUdpServer");
        udpThread.setDaemon(true);
        udpThread.start();

        sppThread = new Thread(new Runnable() {
            @Override public void run() { runSppLoop(); }
        }, "VoipSppServer");
        sppThread.setDaemon(true);
        sppThread.start();
    }

    public synchronized void stop() {
        running = false;
        DatagramSocket ds = udpSocket;
        udpSocket = null;
        try { if (ds != null) ds.close(); } catch (Throwable ignored) {}
        BluetoothServerSocket ss = sppServer;
        sppServer = null;
        try { if (ss != null) ss.close(); } catch (Throwable ignored) {}
        rpcPool.shutdownNow();
    }

    private static boolean hasValidToken(JSONObject obj) {
        String expected = RemoteCrypto.httpAuthToken(HeadunitMasterService.TELEMETRY.remoteKey);
        if (TextUtils.isEmpty(expected)) return false;
        String provided = obj != null ? obj.optString("token", "") : "";
        return RemoteCrypto.constantTimeEquals(expected, provided);
    }

    static URL buildSafeLoopbackUrl(int port, String rawPath) throws Exception {
        if (TextUtils.isEmpty(rawPath) || !rawPath.startsWith("/")) {
            throw new IllegalArgumentException("RPC path must start with /");
        }
        if (rawPath.contains("@") || rawPath.contains("\\") || rawPath.contains("\r") || rawPath.contains("\n") || rawPath.contains("..")) {
            throw new IllegalArgumentException("Invalid characters in RPC path");
        }
        URL url = new URL("http", "127.0.0.1", port, rawPath);
        if (!"127.0.0.1".equals(url.getHost()) || url.getPort() != port) {
            throw new IllegalArgumentException("Loopback host/port check failed");
        }
        return url;
    }

    private void runUdpLoop() {
        byte[] buf = new byte[8192];
        while (running) {
            DatagramSocket s = null;
            try {
                s = new DatagramSocket(null);
                s.setReuseAddress(true);
                s.setBroadcast(true);
                s.bind(new InetSocketAddress(UDP_PORT));
                udpSocket = s;
                while (running && !s.isClosed()) {
                    DatagramPacket pkt = new DatagramPacket(buf, buf.length);
                    s.receive(pkt);
                    String raw = new String(pkt.getData(), 0, pkt.getLength(), StandardCharsets.UTF_8).trim();
                    handleUdpPacket(s, pkt, raw);
                }
            } catch (Throwable ignored) {
                if (!running) break;
                try { Thread.sleep(2000L); } catch (InterruptedException ie) { break; }
            } finally {
                if (s != null) {
                    try { s.close(); } catch (Throwable ignored) {}
                }
                if (udpSocket == s) udpSocket = null;
            }
        }
    }

    private void handleUdpPacket(DatagramSocket s, DatagramPacket pkt, String raw) {
        try {
            JSONObject obj = new JSONObject(raw);
            if (!hasValidToken(obj)) return;
            if ("discover".equalsIgnoreCase(obj.optString("type"))) {
                String[] ips = AssistantHttpServer.resolveIps();
                JSONObject reply = new JSONObject();
                reply.put("type", "here");
                reply.put("port", AssistantHttpServer.PORT);
                reply.put("avmPort", 8555);
                reply.put("hostIp", ips[0]);
                reply.put("tailscaleIp", ips[1]);
                reply.put("hotspotIp", ips[2]);
                byte[] out = (reply.toString() + "\n").getBytes(StandardCharsets.UTF_8);
                s.send(new DatagramPacket(out, out.length, pkt.getAddress(), pkt.getPort()));
                return;
            }
            handlePayload(obj, null, null);
        } catch (Throwable ignored) {}
    }

    private void runSppLoop() {
        while (running) {
            BluetoothServerSocket ss = null;
            try {
                BluetoothAdapter adapter = BluetoothAdapter.getDefaultAdapter();
                if (adapter == null || !adapter.isEnabled()) {
                    Thread.sleep(3000L);
                    continue;
                }
                // Insecure RFCOMM avoids SDP pairing renegotiation that disrupts HFP/A2DP on BC03;
                // peer authentication is enforced via BOND_BONDED check + shared pairing token below.
                ss = adapter.listenUsingInsecureRfcommWithServiceRecord(SPP_NAME, SPP_UUID);
                sppServer = ss;
                while (running && sppServer == ss) {
                    final BluetoothSocket sock = ss.accept();
                    if (sock != null) {
                        BluetoothDevice dev = sock.getRemoteDevice();
                        if (dev == null || dev.getBondState() != BluetoothDevice.BOND_BONDED) {
                            try { sock.close(); } catch (Throwable ignored) {}
                            continue;
                        }
                        if (!rpcPool.isShutdown()) {
                            rpcPool.execute(new Runnable() {
                                @Override public void run() { handleSppClient(sock); }
                            });
                        } else {
                            try { sock.close(); } catch (Throwable ignored) {}
                        }
                    }
                }
            } catch (Throwable ignored) {
                if (!running) break;
                try { Thread.sleep(3000L); } catch (InterruptedException ie) { break; }
            } finally {
                if (ss != null) {
                    try { ss.close(); } catch (Throwable ignored) {}
                }
                if (sppServer == ss) sppServer = null;
            }
        }
    }

    private void handleSppClient(BluetoothSocket sock) {
        try {
            BufferedReader reader = new BufferedReader(
                    new InputStreamReader(sock.getInputStream(), StandardCharsets.UTF_8), 16384);
            final OutputStream os = sock.getOutputStream();
            final Object writeLock = new Object();
            activeSppOut = os;
            activeSppLock = writeLock;
            String line;
            while ((line = reader.readLine()) != null) {
                String trimmed = line.trim();
                if (trimmed.isEmpty()) continue;
                try {
                    JSONObject obj = new JSONObject(trimmed);
                    if (!hasValidToken(obj)) {
                        if ("rpc".equalsIgnoreCase(obj.optString("type"))) {
                            sendRpcError(obj.optString("id", ""), 401, "Unauthorized", os, writeLock);
                        }
                        continue;
                    }
                    handlePayload(obj, os, writeLock);
                } catch (Throwable ignored) {}
            }
        } catch (Throwable ignored) {
        } finally {
            if (activeSppOut != null) {
                activeSppOut = null;
                activeSppLock = null;
            }
            try { sock.close(); } catch (Throwable ignored) {}
        }
    }

    /** Pushes a control command (e.g. hangup_call, sync_calllog) over the open BT SPP link to the companion phone. */
    public boolean sendControlToPhone(final String action) {
        final OutputStream os = activeSppOut;
        final Object lock = activeSppLock;
        if (os == null || lock == null || TextUtils.isEmpty(action) || rpcPool.isShutdown()) return false;
        try {
            rpcPool.execute(new Runnable() {
                @Override public void run() {
                    try {
                        JSONObject msg = new JSONObject();
                        msg.put("type", "ctrl");
                        msg.put("action", action);
                        msg.put("ts", System.currentTimeMillis());
                        byte[] outBytes = (msg.toString() + "\n").getBytes(StandardCharsets.UTF_8);
                        synchronized (lock) {
                            os.write(outBytes);
                            os.flush();
                        }
                    } catch (Throwable ignored) {}
                }
            });
            return true;
        } catch (Throwable ignored) {
            return false;
        }
    }

    private void handlePayload(final JSONObject obj, final OutputStream replyOut, final Object writeLock) {
        if (obj == null) return;
        try {
            String type = obj.optString("type", "call");
            if ("notif".equalsIgnoreCase(type)) {
                callback.onPhoneNotification(
                        obj.optString("pkg", ""),
                        obj.optString("app", "Phone"),
                        obj.optString("title", ""),
                        obj.optString("text", ""),
                        obj.optLong("ts", System.currentTimeMillis()));
                return;
            }
            if ("rpc".equalsIgnoreCase(type) && replyOut != null) {
                if (!rpcPool.isShutdown()) {
                    rpcPool.execute(new Runnable() {
                        @Override public void run() { executeLocalRpc(obj, replyOut, writeLock); }
                    });
                }
                return;
            }
            String app = obj.optString("app", "VoIP");
            String name = obj.optString("name", "");
            String num = obj.optString("number", "");
            String state = obj.optString("state", "RINGING");
            if (!TextUtils.isEmpty(name) || "END".equalsIgnoreCase(state)) {
                callback.onVoipEvent(app, name, num, state);
            }
        } catch (Throwable ignored) {}
    }

    private static void sendRpcError(String id, int code, String err, OutputStream replyOut, Object writeLock) {
        try {
            JSONObject resp = new JSONObject();
            resp.put("type", "rpc_resp");
            resp.put("id", id);
            resp.put("code", code);
            resp.put("error", err);
            byte[] outBytes = (resp.toString() + "\n").getBytes(StandardCharsets.UTF_8);
            synchronized (writeLock) {
                replyOut.write(outBytes);
                replyOut.flush();
            }
        } catch (Throwable ignored) {}
    }

    private void executeLocalRpc(JSONObject req, OutputStream replyOut, Object writeLock) {
        String id = req.optString("id", "");
        String path = req.optString("path", "/api/live");
        String method = req.optString("method", "GET");
        String reqBody = req.optString("body", "");
        JSONObject resp = new JSONObject();
        HttpURLConnection conn = null;
        try {
            resp.put("type", "rpc_resp");
            resp.put("id", id);

            URL targetUrl;
            boolean binary = false;
            if (path.startsWith("/avm/")) {
                String avmPath = path.substring(4);
                binary = avmPath.startsWith("/snap.jpg");
                targetUrl = buildSafeLoopbackUrl(8555, avmPath);
            } else {
                binary = "/api/park/snap.jpg".equals(path);
                targetUrl = buildSafeLoopbackUrl(48112, path);
            }

            conn = (HttpURLConnection) targetUrl.openConnection();
            conn.setRequestMethod("POST".equalsIgnoreCase(method) ? "POST" : "GET");
            conn.setConnectTimeout(2500);
            conn.setReadTimeout(4500);
            String tok = RemoteCrypto.httpAuthToken(HeadunitMasterService.TELEMETRY.remoteKey);
            if (!TextUtils.isEmpty(tok)) conn.setRequestProperty("X-PB7-Token", tok);
            if ("POST".equalsIgnoreCase(method) && !TextUtils.isEmpty(reqBody)) {
                conn.setDoOutput(true);
                conn.setRequestProperty("Content-Type", "application/json; charset=utf-8");
                try (OutputStream out = conn.getOutputStream()) {
                    out.write(reqBody.getBytes(StandardCharsets.UTF_8));
                }
            }
            int code = conn.getResponseCode();
            resp.put("code", code);
            InputStream is = code >= 400 ? conn.getErrorStream() : conn.getInputStream();
            if (is != null) {
                try (InputStream autoIs = is) {
                    byte[] bytes = readAll(autoIs);
                    if (binary) {
                        resp.put("b64", Base64.encodeToString(bytes, Base64.NO_WRAP));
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

        try {
            byte[] outBytes = (resp.toString() + "\n").getBytes(StandardCharsets.UTF_8);
            synchronized (writeLock) {
                replyOut.write(outBytes);
                replyOut.flush();
            }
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
