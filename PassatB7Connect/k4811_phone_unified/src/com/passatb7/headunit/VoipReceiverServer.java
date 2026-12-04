package com.passatb7.headunit;

import android.bluetooth.BluetoothAdapter;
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
import org.json.JSONObject;

/**
 * Bidirectional Bluetooth RFCOMM SPP + Wi-Fi UDP server on the Passat B7 headunit:
 * - VoIP Caller Modal packets (Messenger/WhatsApp/Viber/Telegram)
 * - All Phone Notification forwarder packets -> floating Bubble overlay
 * - Transparent HTTP-over-Bluetooth RPC proxy to :48112 (Assistant) & :8555 (360 AVM snap/control)
 *   so everything works over Bluetooth ONLY even when Hotspot is off.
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
    private DatagramSocket udpSocket;
    private BluetoothServerSocket sppServer;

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
        try { if (udpSocket != null) udpSocket.close(); } catch (Throwable ignored) {}
        try { if (sppServer != null) sppServer.close(); } catch (Throwable ignored) {}
        udpSocket = null;
        sppServer = null;
    }

    private void runUdpLoop() {
        byte[] buf = new byte[8192];
        while (running) {
            try {
                DatagramSocket s = new DatagramSocket(null);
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
            }
        }
    }

    private void handleUdpPacket(DatagramSocket s, DatagramPacket pkt, String raw) {
        try {
            JSONObject obj = new JSONObject(raw);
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
        } catch (Throwable ignored) {}
        handlePayload(raw, null, null);
    }

    private void runSppLoop() {
        while (running) {
            try {
                BluetoothAdapter adapter = BluetoothAdapter.getDefaultAdapter();
                if (adapter == null || !adapter.isEnabled()) {
                    Thread.sleep(3000L);
                    continue;
                }
                // Insecure RFCOMM avoids SDP pairing renegotiation that disrupts HFP/A2DP on BC03
                sppServer = adapter.listenUsingInsecureRfcommWithServiceRecord(SPP_NAME, SPP_UUID);
                while (running && sppServer != null) {
                    final BluetoothSocket sock = sppServer.accept();
                    if (sock != null) {
                        new Thread(new Runnable() {
                            @Override public void run() { handleSppClient(sock); }
                        }, "Pb7SppClient").start();
                    }
                }
            } catch (Throwable ignored) {
                if (!running) break;
                try { Thread.sleep(3000L); } catch (InterruptedException ie) { break; }
            }
        }
    }

    private void handleSppClient(BluetoothSocket sock) {
        try {
            BufferedReader reader = new BufferedReader(
                    new InputStreamReader(sock.getInputStream(), StandardCharsets.UTF_8), 16384);
            final OutputStream os = sock.getOutputStream();
            final Object writeLock = new Object();
            String line;
            while ((line = reader.readLine()) != null) {
                handlePayload(line.trim(), os, writeLock);
            }
        } catch (Throwable ignored) {
        } finally {
            try { sock.close(); } catch (Throwable ignored) {}
        }
    }

    private void handlePayload(String raw, final OutputStream replyOut, final Object writeLock) {
        if (TextUtils.isEmpty(raw)) return;
        try {
            final JSONObject obj = new JSONObject(raw);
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
                new Thread(new Runnable() {
                    @Override public void run() { executeLocalRpc(obj, replyOut, writeLock); }
                }, "Pb7BtRpc").start();
                return;
            }
            // Default: VoIP Call modal
            String app = obj.optString("app", "VoIP");
            String name = obj.optString("name", "");
            String num = obj.optString("number", "");
            String state = obj.optString("state", "RINGING");
            if (!TextUtils.isEmpty(name) || "END".equalsIgnoreCase(state)) {
                callback.onVoipEvent(app, name, num, state);
            }
        } catch (Throwable ignored) {}
    }

    private void executeLocalRpc(JSONObject req, OutputStream replyOut, Object writeLock) {
        String id = req.optString("id", "");
        String path = req.optString("path", "/api/live");
        String method = req.optString("method", "GET");
        String reqBody = req.optString("body", "");
        JSONObject resp = new JSONObject();
        try {
            resp.put("type", "rpc_resp");
            resp.put("id", id);

            String urlStr;
            boolean binary = false;
            if (path.startsWith("/avm/")) {
                String avmPath = path.substring(4);
                binary = avmPath.startsWith("/snap.jpg");
                urlStr = "http://127.0.0.1:8555" + avmPath;
            } else {
                urlStr = "http://127.0.0.1:48112" + path;
            }

            HttpURLConnection conn = (HttpURLConnection) new URL(urlStr).openConnection();
            conn.setRequestMethod("POST".equalsIgnoreCase(method) ? "POST" : "GET");
            conn.setConnectTimeout(2500);
            conn.setReadTimeout(4500);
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
                byte[] bytes = readAll(is);
                if (binary) {
                    resp.put("b64", Base64.encodeToString(bytes, Base64.NO_WRAP));
                } else {
                    resp.put("body", new String(bytes, StandardCharsets.UTF_8));
                }
            }
            conn.disconnect();
        } catch (Throwable t) {
            try {
                resp.put("code", 502);
                resp.put("error", String.valueOf(t.getMessage()));
            } catch (Throwable ignored) {}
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
