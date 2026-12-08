package com.passatb7.shared;

import android.content.Context;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.os.Build;
import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.EOFException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import javax.net.ssl.HttpsURLConnection;
import javax.net.ssl.SSLHandshakeException;
import javax.net.ssl.SSLParameters;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.SSLSocketFactory;

/**
 * Shared pure-Java MQTT v3.1.1 over TLS client (zero external dependencies).
 * Enforces strict TLS hostname verification, bounded outbound write queue, and clean socket/thread cleanup.
 */
public class SharedMqttClient {
    public interface Listener {
        void onConnected(String broker);
        void onDisconnected(String reason);
        void onMessage(String topic, byte[] payload);
    }

    private static final int KEEP_ALIVE_SEC = 45;

    private final Context ctx;
    private final String clientId;
    private final String subTopic;
    private final Listener listener;
    private final String threadPrefix;
    private final AtomicInteger pktSeq = new AtomicInteger(1);
    private final Object writeLock = new Object();

    private volatile boolean running = false;
    private volatile boolean connected = false;
    private volatile Socket socket;
    private volatile OutputStream out;
    private volatile String activeBroker = "";
    private volatile String brokerSpec = "auto";
    private Thread ioThread;
    private Thread pingThread;
    private final ThreadPoolExecutor writeExec;

    public SharedMqttClient(Context ctx, String clientId, String subTopic, Listener listener, final String threadPrefix) {
        this.ctx = ctx.getApplicationContext();
        this.clientId = clientId;
        this.subTopic = subTopic;
        this.listener = listener;
        this.threadPrefix = (threadPrefix == null || threadPrefix.isEmpty()) ? "Pb7Mqtt" : threadPrefix;
        this.writeExec = new ThreadPoolExecutor(
                1, 1, 0L, TimeUnit.MILLISECONDS,
                new ArrayBlockingQueue<Runnable>(24),
                new ThreadFactory() {
                    @Override public Thread newThread(Runnable r) {
                        Thread t = new Thread(r, SharedMqttClient.this.threadPrefix + "Write");
                        t.setDaemon(true);
                        return t;
                    }
                },
                new ThreadPoolExecutor.DiscardOldestPolicy());
    }

    public void setBrokerSpec(String spec) {
        this.brokerSpec = (spec == null || spec.trim().isEmpty()) ? "auto" : spec.trim();
    }

    public boolean isConnected() {
        return connected && socket != null && !socket.isClosed();
    }

    public String getActiveBroker() {
        return activeBroker;
    }

    public synchronized void start() {
        if (running) return;
        running = true;
        ioThread = new Thread(new Runnable() {
            @Override public void run() { runLoop(); }
        }, threadPrefix + "Io");
        ioThread.setDaemon(true);
        ioThread.start();

        pingThread = new Thread(new Runnable() {
            @Override public void run() { pingLoop(); }
        }, threadPrefix + "Ping");
        pingThread.setDaemon(true);
        pingThread.start();
    }

    public synchronized void stop() {
        running = false;
        closeSocket();
        Thread it = ioThread;
        ioThread = null;
        if (it != null) it.interrupt();
        Thread pt = pingThread;
        pingThread = null;
        if (pt != null) pt.interrupt();
        writeExec.shutdownNow();
    }

    public void reconnectNow() {
        closeSocket();
    }

    public boolean publish(String topic, byte[] payload) {
        if (!isConnected() || topic == null || payload == null) return false;
        try {
            byte[] tb = topic.getBytes(StandardCharsets.UTF_8);
            int remLen = 2 + tb.length + payload.length;
            ByteArrayOutputStream pkt = new ByteArrayOutputStream(remLen + 8);
            pkt.write(0x30); // PUBLISH QoS 0
            writeVarLen(pkt, remLen);
            writeUtf8(pkt, tb);
            pkt.write(payload);
            final byte[] raw = pkt.toByteArray();
            if (writeExec.isShutdown()) return false;
            writeExec.execute(new Runnable() {
                @Override public void run() {
                    if (!isConnected()) return;
                    try {
                        synchronized (writeLock) {
                            OutputStream os = out;
                            if (os == null) return;
                            os.write(raw);
                            os.flush();
                        }
                    } catch (Throwable t) {
                        closeSocket();
                    }
                }
            });
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    private void runLoop() {
        String[] defaults = {"broker.emqx.io:8883", "broker.hivemq.com:8883"};
        int idx = 0;
        long backoffMs = 2000L;
        while (running) {
            String target = "auto".equalsIgnoreCase(brokerSpec) ? defaults[idx % defaults.length] : brokerSpec;
            idx++;
            try {
                String[] hp = target.split(":");
                String host = hp[0].trim();
                int port = hp.length > 1 ? Integer.parseInt(hp[1].trim()) : 8883;
                boolean useTls = port != 1883;

                Socket s = openBestInternetSocket(host, port, useTls, 8000);
                s.setSoTimeout(75000);
                socket = s;
                out = s.getOutputStream();
                DataInputStream dis = new DataInputStream(new BufferedInputStream(s.getInputStream(), 65536));

                sendConnect();
                byte[] connAck = readPacket(dis);
                if (connAck == null || (connAck[0] & 0xF0) != 0x20 || connAck.length < 3 || connAck[2] != 0) {
                    throw new RuntimeException("MQTT CONNACK rejected");
                }
                sendSubscribe(subTopic);

                connected = true;
                activeBroker = host + ":" + port;
                backoffMs = 2000L;
                if (listener != null) listener.onConnected(activeBroker);

                while (running && !s.isClosed()) {
                    byte[] frame = readPacket(dis);
                    if (frame == null) break;
                    int type = frame[0] & 0xF0;
                    if (type == 0x30) {
                        handlePublish(frame);
                    }
                }
            } catch (Throwable t) {
                if (listener != null && running) {
                    listener.onDisconnected(t.getMessage() == null ? t.getClass().getSimpleName() : t.getMessage());
                }
            } finally {
                closeSocket();
            }
            if (!running) break;
            try { Thread.sleep(backoffMs); } catch (InterruptedException ie) { break; }
            backoffMs = Math.min(15000L, backoffMs + 2000L);
        }
    }

    private void pingLoop() {
        while (running) {
            try {
                Thread.sleep(35000L);
                if (isConnected()) {
                    synchronized (writeLock) {
                        if (out != null) {
                            out.write(new byte[]{(byte) 0xC0, 0x00}); // PINGREQ
                            out.flush();
                        }
                    }
                }
            } catch (InterruptedException ie) {
                break;
            } catch (Throwable ignored) {
                closeSocket();
            }
        }
    }

    private Socket openBestInternetSocket(String host, int port, boolean useTls, int timeoutMs) throws Exception {
        Socket raw = null;
        try {
            if (Build.VERSION.SDK_INT >= 23) {
                ConnectivityManager cm = (ConnectivityManager) ctx.getSystemService(Context.CONNECTIVITY_SERVICE);
                if (cm != null) {
                    Network best = cm.getActiveNetwork();
                    NetworkCapabilities activeNc = best != null ? cm.getNetworkCapabilities(best) : null;
                    boolean activeValid = activeNc != null
                            && activeNc.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                            && activeNc.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED);
                    if (!activeValid && Build.VERSION.SDK_INT < 31) {
                        @SuppressWarnings("deprecation")
                        Network[] all = cm.getAllNetworks();
                        for (Network n : all) {
                            NetworkCapabilities nc = cm.getNetworkCapabilities(n);
                            if (nc != null && nc.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)) {
                                if (nc.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)) {
                                    best = n;
                                    if (nc.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)) break;
                                } else if (best == null) {
                                    best = n;
                                }
                            }
                        }
                    }
                    if (best != null) {
                        raw = best.getSocketFactory().createSocket();
                    }
                }
            }
        } catch (Throwable ignored) {}
        if (raw == null) raw = new Socket();
        boolean handoff = false;
        try {
            raw.setTcpNoDelay(true);
            raw.connect(new InetSocketAddress(host, port), timeoutMs);
            if (!useTls) {
                handoff = true;
                return raw;
            }
            SSLSocket ssl = (SSLSocket) ((SSLSocketFactory) SSLSocketFactory.getDefault())
                    .createSocket(raw, host, port, true);
            try {
                SSLParameters params = ssl.getSSLParameters();
                params.setEndpointIdentificationAlgorithm("HTTPS");
                ssl.setSSLParameters(params);
            } catch (Throwable ignored) {}
            ssl.setSoTimeout(timeoutMs);
            ssl.startHandshake();
            if (!HttpsURLConnection.getDefaultHostnameVerifier().verify(host, ssl.getSession())) {
                try { ssl.close(); } catch (Throwable ignored) {}
                throw new SSLHandshakeException("TLS hostname mismatch for " + host);
            }
            handoff = true;
            return ssl;
        } finally {
            if (!handoff) {
                try { raw.close(); } catch (Throwable ignored) {}
            }
        }
    }

    private void sendConnect() throws Exception {
        byte[] cid = clientId.getBytes(StandardCharsets.UTF_8);
        int remLen = 10 + 2 + cid.length;
        ByteArrayOutputStream pkt = new ByteArrayOutputStream(remLen + 4);
        pkt.write(0x10); // CONNECT
        writeVarLen(pkt, remLen);
        pkt.write(0x00); pkt.write(0x04);
        pkt.write('M'); pkt.write('Q'); pkt.write('T'); pkt.write('T');
        pkt.write(0x04); // MQTT 3.1.1
        pkt.write(0x02); // Clean session
        pkt.write((KEEP_ALIVE_SEC >> 8) & 0xFF);
        pkt.write(KEEP_ALIVE_SEC & 0xFF);
        writeUtf8(pkt, cid);
        synchronized (writeLock) {
            out.write(pkt.toByteArray());
            out.flush();
        }
    }

    private void sendSubscribe(String topic) throws Exception {
        byte[] tb = topic.getBytes(StandardCharsets.UTF_8);
        int pid = pktSeq.getAndIncrement() & 0xFFFF;
        if (pid == 0) pid = 1;
        int remLen = 2 + 2 + tb.length + 1;
        ByteArrayOutputStream pkt = new ByteArrayOutputStream(remLen + 4);
        pkt.write(0x82); // SUBSCRIBE QoS 1
        writeVarLen(pkt, remLen);
        pkt.write((pid >> 8) & 0xFF);
        pkt.write(pid & 0xFF);
        writeUtf8(pkt, tb);
        pkt.write(0x00); // QoS 0
        synchronized (writeLock) {
            out.write(pkt.toByteArray());
            out.flush();
        }
    }

    private void handlePublish(byte[] frame) throws Exception {
        int hdr = frame[0] & 0xFF;
        int qos = (hdr >> 1) & 0x03;
        int pos = 1;
        if (pos + 2 > frame.length) return;
        int tLen = ((frame[pos] & 0xFF) << 8) | (frame[pos + 1] & 0xFF);
        pos += 2;
        if (pos + tLen > frame.length) return;
        String topic = new String(frame, pos, tLen, StandardCharsets.UTF_8);
        pos += tLen;
        if (qos > 0) {
            if (pos + 2 > frame.length) return;
            int pidHi = frame[pos] & 0xFF;
            int pidLo = frame[pos + 1] & 0xFF;
            pos += 2;
            if (qos == 1) {
                synchronized (writeLock) {
                    if (out != null) {
                        out.write(new byte[]{0x40, 0x02, (byte) pidHi, (byte) pidLo}); // PUBACK
                        out.flush();
                    }
                }
            }
        }
        byte[] payload = new byte[Math.max(0, frame.length - pos)];
        if (payload.length > 0) System.arraycopy(frame, pos, payload, 0, payload.length);
        if (listener != null) listener.onMessage(topic, payload);
    }

    private static byte[] readPacket(DataInputStream dis) throws Exception {
        int first = dis.read();
        if (first < 0) return null;
        int mult = 1;
        int remLen = 0;
        int loops = 0;
        int b;
        do {
            b = dis.read();
            if (b < 0) throw new EOFException();
            remLen += (b & 127) * mult;
            mult *= 128;
            loops++;
            if (loops > 4) throw new RuntimeException("Malformed MQTT varlen");
        } while ((b & 128) != 0);
        if (remLen > 4_194_304) throw new RuntimeException("MQTT packet too large: " + remLen);
        byte[] frame = new byte[1 + remLen];
        frame[0] = (byte) first;
        if (remLen > 0) dis.readFully(frame, 1, remLen);
        return frame;
    }

    private static void writeVarLen(ByteArrayOutputStream out, int len) {
        int x = len;
        do {
            int enc = x % 128;
            x /= 128;
            if (x > 0) enc |= 128;
            out.write(enc);
        } while (x > 0);
    }

    private static void writeUtf8(ByteArrayOutputStream out, byte[] utf8) {
        out.write((utf8.length >> 8) & 0xFF);
        out.write(utf8.length & 0xFF);
        out.write(utf8, 0, utf8.length);
    }

    private void closeSocket() {
        connected = false;
        activeBroker = "";
        Socket s = socket;
        socket = null;
        out = null;
        if (s != null) {
            try { s.close(); } catch (Throwable ignored) {}
        }
    }
}
