package com.passatb7.callersync;

import android.Manifest;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothSocket;
import android.content.Context;
import android.content.pm.PackageManager;
import android.os.Build;
import android.text.TextUtils;
import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.json.JSONObject;

/**
 * Safe Bluetooth RFCOMM SPP client using insecure RFCOMM + conservative backoff
 * + pairing token auth so it NEVER hammers BC03 HFP/A2DP hardware.
 */
public final class BluetoothRpcClient {
    public static final UUID SPP_UUID = UUID.fromString("8f3c6a10-4b2e-4f88-9b7a-481100000001");
    private static final BluetoothRpcClient INSTANCE = new BluetoothRpcClient();

    private final Object connLock = new Object();
    private final Object writeLock = new Object();
    private final AtomicInteger seq = new AtomicInteger(1);
    private final ConcurrentHashMap<String, PendingCall> pending = new ConcurrentHashMap<>();

    private BluetoothSocket socket;
    private OutputStream outStream;
    private Thread readerThread;
    private volatile Context appCtx;
    private volatile boolean connected = false;
    private volatile long lastFailMs = 0L;
    public static volatile String sLastError = "";

    private static final class PendingCall {
        final CountDownLatch latch = new CountDownLatch(1);
        volatile JSONObject response;
    }

    private BluetoothRpcClient() {}

    public static BluetoothRpcClient getInstance() { return INSTANCE; }

    public boolean isConnected() { return connected && socket != null; }

    public void resetBackoff() {
        lastFailMs = 0L;
    }

    private static boolean hasBtPerm(Context ctx, String perm) {
        if (Build.VERSION.SDK_INT < 31) return true;
        return ctx.checkSelfPermission(perm) == PackageManager.PERMISSION_GRANTED;
    }

    private boolean ensureConnected(Context ctx, boolean forceRetry, long cooldownMs) {
        if (ctx != null) appCtx = ctx.getApplicationContext();
        if (connected && socket != null && outStream != null) return true;
        synchronized (connLock) {
            if (connected && socket != null && outStream != null) return true;
            long now = System.currentTimeMillis();
            if (!forceRetry && (now - lastFailMs) < cooldownMs) return false;
            String mac = CarDispatcher.getTargetMac(ctx);
            if (TextUtils.isEmpty(mac)) return false;
            if (!hasBtPerm(ctx, Manifest.permission.BLUETOOTH_CONNECT)) {
                sLastError = "BLUETOOTH_CONNECT permission required";
                return false;
            }
            BluetoothSocket s = null;
            boolean handedOff = false;
            try {
                BluetoothAdapter adapter = BluetoothAdapter.getDefaultAdapter();
                if (adapter == null || !adapter.isEnabled()) return false;
                if (hasBtPerm(ctx, Manifest.permission.BLUETOOTH_SCAN)) {
                    try {
                        if (adapter.isDiscovering()) adapter.cancelDiscovery();
                    } catch (Throwable ignored) {}
                }
                BluetoothDevice dev = adapter.getRemoteDevice(mac);
                s = dev.createInsecureRfcommSocketToServiceRecord(SPP_UUID);
                s.connect();
                OutputStream os = s.getOutputStream();
                final BufferedReader br = new BufferedReader(
                        new InputStreamReader(s.getInputStream(), StandardCharsets.UTF_8), 32768);
                final BluetoothSocket boundSock = s;
                socket = s;
                outStream = os;
                connected = true;
                handedOff = true;
                sLastError = "";
                readerThread = new Thread(new Runnable() {
                    @Override public void run() { readLoop(boundSock, br); }
                }, "Pb7BtSppRx");
                readerThread.setDaemon(true);
                readerThread.start();
                return true;
            } catch (Throwable t) {
                lastFailMs = System.currentTimeMillis();
                sLastError = t.getMessage() == null ? "RFCOMM unavailable on paired BT" : t.getMessage();
                if (!handedOff && s != null) {
                    try { s.close(); } catch (Throwable ignored) {}
                }
                closeInternal(s);
                return false;
            }
        }
    }

    private void readLoop(BluetoothSocket targetSock, BufferedReader br) {
        try {
            String line;
            while ((line = br.readLine()) != null) {
                if (line.isEmpty()) continue;
                try {
                    JSONObject obj = new JSONObject(line);
                    String type = obj.optString("type");
                    if ("rpc_resp".equals(type)) {
                        String id = obj.optString("id");
                        PendingCall p = pending.remove(id);
                        if (p != null) {
                            p.response = obj;
                            p.latch.countDown();
                        }
                    } else if ("ctrl".equals(type)) {
                        String act = obj.optString("action");
                        if ("hangup_call".equals(act)) {
                            CallerSyncNotifService.tryEndActiveCall(appCtx);
                        } else if ("sync_calllog".equals(act)) {
                            CallLogSyncHelper.syncNowAsync(appCtx, true);
                        }
                    }
                } catch (Throwable ignored) {}
            }
        } catch (Throwable ignored) {
        } finally {
            closeInternal(targetSock);
        }
    }

    private void closeInternal(BluetoothSocket targetSock) {
        synchronized (connLock) {
            if (targetSock != null && socket != targetSock) return;
            connected = false;
            BluetoothSocket s = socket;
            socket = null;
            outStream = null;
            if (s != null) {
                try { s.close(); } catch (Throwable ignored) {}
            }
            for (PendingCall p : pending.values()) {
                p.latch.countDown();
            }
            pending.clear();
        }
    }

    /** Sends packet ONLY if SPP is already open (or user explicitly forced BT Only mode) - never spams BC03. */
    public boolean sendPacket(Context ctx, JSONObject obj) {
        if (ctx != null) appCtx = ctx.getApplicationContext();
        if (!isConnected()) {
            if (AssistantApiClient.getTransportMode(ctx) != AssistantApiClient.MODE_BT_ONLY) {
                return false;
            }
            if (!ensureConnected(ctx, false, 30000L)) return false;
        }
        BluetoothSocket curSock = socket;
        try {
            if (obj != null && !obj.has("token")) {
                String tok = RemoteCrypto.httpAuthToken(RemoteRelayClient.getPairingKey(ctx));
                if (!TextUtils.isEmpty(tok)) obj.put("token", tok);
            }
            byte[] bytes = (obj.toString() + "\n").getBytes(StandardCharsets.UTF_8);
            synchronized (writeLock) {
                OutputStream os = outStream;
                if (os == null) return false;
                os.write(bytes);
                os.flush();
            }
            return true;
        } catch (Throwable t) {
            closeInternal(curSock);
            return false;
        }
    }

    public JSONObject requestRpc(Context ctx, String method, String path, String body, long timeoutMs) {
        if (!ensureConnected(ctx, false, 30000L)) return null;
        BluetoothSocket curSock = socket;
        String id = String.valueOf(seq.getAndIncrement());
        PendingCall call = new PendingCall();
        pending.put(id, call);
        try {
            String tok = RemoteCrypto.httpAuthToken(RemoteRelayClient.getPairingKey(ctx));
            JSONObject req = new JSONObject();
            req.put("type", "rpc");
            req.put("id", id);
            if (!TextUtils.isEmpty(tok)) req.put("token", tok);
            req.put("method", method);
            req.put("path", path);
            if (!TextUtils.isEmpty(body)) req.put("body", body);
            byte[] bytes = (req.toString() + "\n").getBytes(StandardCharsets.UTF_8);
            synchronized (writeLock) {
                OutputStream os = outStream;
                if (os == null) {
                    pending.remove(id);
                    return null;
                }
                os.write(bytes);
                os.flush();
            }
            call.latch.await(timeoutMs, TimeUnit.MILLISECONDS);
            return call.response;
        } catch (Throwable t) {
            closeInternal(curSock);
            return null;
        } finally {
            pending.remove(id);
        }
    }
}
