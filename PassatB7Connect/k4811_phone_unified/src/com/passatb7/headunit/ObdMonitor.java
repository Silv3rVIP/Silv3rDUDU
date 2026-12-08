package com.passatb7.headunit;

import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothGatt;
import android.bluetooth.BluetoothGattCallback;
import android.bluetooth.BluetoothGattCharacteristic;
import android.bluetooth.BluetoothGattDescriptor;
import android.bluetooth.BluetoothGattService;
import android.bluetooth.BluetoothProfile;
import android.bluetooth.BluetoothSocket;
import android.content.Context;
import android.os.Build;
import android.text.TextUtils;
import android.util.Log;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

/**
 * ELM327 OBD2 monitor supporting both Bluetooth Classic SPP and BLE (OBDBLE) adapters.
 */
public final class ObdMonitor {
    private static final String TAG = "PassatB7Obd";
    private static final UUID SPP_UUID = UUID.fromString("00001101-0000-1000-8000-00805F9B34FB");
    private static final UUID CCCD_UUID = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb");

    private static final String PREFS = "passatb7_assistant_prefs";
    private static final String KEY_OBD_MAC = "obd_mac";
    private static final String KEY_OBD_NAME = "obd_name";
    private static final String KEY_OBD_BLE = "obd_force_ble";
    private static final String KEY_OBD_ENABLED = "obd_enabled";
    private static final String KEY_OBD_USER_DISABLED = "obd_user_disabled";

    private final Context ctx;
    private final CarTelemetry telemetry;
    private final java.util.Set<Integer> supportedPids = java.util.Collections.synchronizedSet(new java.util.HashSet<Integer>());
    private volatile boolean pidsDiscovered = false;
    private volatile boolean pendingDtcScan = true;
    private volatile boolean pendingDtcClear = false;
    private volatile boolean running = false;
    private volatile Thread worker;
    private volatile BluetoothSocket sppSock;
    private volatile BluetoothGatt gatt;

    public ObdMonitor(Context ctx, CarTelemetry telemetry) {
        this.ctx = ctx.getApplicationContext();
        this.telemetry = telemetry;
    }

    public void requestDtcScan() {
        pendingDtcScan = true;
    }

    public void requestClearDtcs() {
        pendingDtcClear = true;
    }

    public static void saveConfig(Context ctx, String mac, boolean enabled) {
        saveConfig(ctx, mac, "", false, enabled);
    }

    public static void saveConfig(Context ctx, String mac, String name, boolean forceBle, boolean enabled) {
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                .putString(KEY_OBD_MAC, mac == null ? "" : mac)
                .putString(KEY_OBD_NAME, name == null ? "" : name)
                .putBoolean(KEY_OBD_BLE, forceBle)
                .putBoolean(KEY_OBD_ENABLED, enabled)
                .putBoolean(KEY_OBD_USER_DISABLED, !enabled)
                .apply();
    }

    public static String getSavedMac(Context ctx) {
        return ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY_OBD_MAC, "");
    }

    public static String getSavedName(Context ctx) {
        return ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY_OBD_NAME, "");
    }

    public static boolean isForceBle(Context ctx) {
        return ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY_OBD_BLE, false);
    }

    public static boolean isEnabled(Context ctx) {
        return ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY_OBD_ENABLED, false);
    }

    public static boolean isUserDisabled(Context ctx) {
        return ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY_OBD_USER_DISABLED, false);
    }

    public synchronized void startIfEnabled() {
        if (isUserDisabled(ctx)) {
            telemetry.obdConnected = false;
            telemetry.obdStatus = "Paused in Settings";
            return;
        }
        if (!isEnabled(ctx) && TextUtils.isEmpty(getSavedMac(ctx)) && findTargetDevice() == null) {
            telemetry.obdConnected = false;
            telemetry.obdStatus = "No paired OBD2 adapter";
            return;
        }
        start();
    }

    public synchronized void start() {
        if (running && worker != null && worker.isAlive()) return;
        running = true;
        final Thread nextWorker = new Thread(new Runnable() {
            @Override
            public void run() {
                loop();
            }
        }, "PassatB7ObdLoop");
        worker = nextWorker;
        nextWorker.setDaemon(true);
        nextWorker.start();
    }

    public synchronized void stop() {
        running = false;
        Thread w = worker;
        worker = null;
        if (w != null) w.interrupt();
        telemetry.obdConnected = false;
        telemetry.obdStatus = "Stopped";
        closeTransport();
    }

    private void closeTransport() {
        BluetoothSocket s = sppSock;
        sppSock = null;
        if (s != null) {
            try { s.close(); } catch (Throwable ignored) {}
        }
        BluetoothGatt g = gatt;
        gatt = null;
        if (g != null) {
            try { g.disconnect(); } catch (Throwable ignored) {}
            try { g.close(); } catch (Throwable ignored) {}
        }
    }

    private BluetoothDevice findTargetDevice() {
        BluetoothAdapter adapter = BluetoothAdapter.getDefaultAdapter();
        if (adapter == null || !adapter.isEnabled()) return null;
        String savedMac = getSavedMac(ctx);
        if (!TextUtils.isEmpty(savedMac)) {
            try {
                return adapter.getRemoteDevice(savedMac);
            } catch (Throwable ignored) {}
        }
        BluetoothDevice fallbackClassic = null;
        try {
            for (BluetoothDevice d : adapter.getBondedDevices()) {
                String n = d.getName() == null ? "" : d.getName().toUpperCase();
                if (n.contains("OBD") || n.contains("ELM") || n.contains("VGATE")
                        || n.contains("KONNWEI") || n.contains("CARISTA") || n.contains("V-LINK") || n.contains("BLE")) {
                    // Always prefer BLE OBD adapters so Classic HFP/A2DP stays free for the phone
                    if (d.getType() == BluetoothDevice.DEVICE_TYPE_LE || n.contains("BLE")) {
                        return d;
                    }
                    if (fallbackClassic == null) fallbackClassic = d;
                }
            }
        } catch (Throwable ignored) {}
        return fallbackClassic;
    }

    private void loop() {
        final Thread self = Thread.currentThread();
        while (running && worker == self) {
            try {
                BluetoothDevice dev = findTargetDevice();
                if (dev == null) {
                    telemetry.obdConnected = false;
                    telemetry.obdStatus = "No OBD selected (tap Pair / Toggle OBD2)";
                    Thread.sleep(5000L);
                    continue;
                }
                String dName = dev.getName();
                if (TextUtils.isEmpty(dName)) dName = getSavedName(ctx);
                telemetry.obdDeviceName = TextUtils.isEmpty(dName) ? dev.getAddress() : dName;
                int type = dev.getType();
                boolean useBle = isForceBle(ctx)
                        || type == BluetoothDevice.DEVICE_TYPE_LE
                        || telemetry.obdDeviceName.toUpperCase().contains("BLE");
                if (useBle) {
                    runBleSession(dev);
                } else {
                    if (!runSppSession(dev) && running) {
                        runBleSession(dev);
                    }
                }
            } catch (Throwable t) {
                Log.w(TAG, "OBD loop err", t);
            }
            closeTransport();
            telemetry.obdConnected = false;
            try { Thread.sleep(4000L); } catch (InterruptedException ignored) {}
        }
    }

    private boolean runSppSession(BluetoothDevice dev) {
        try {
            telemetry.obdStatus = "Connecting SPP...";
            BluetoothSocket sock = dev.createRfcommSocketToServiceRecord(SPP_UUID);
            sock.connect();
            sppSock = sock;
            final InputStream is = sock.getInputStream();
            final OutputStream os = sock.getOutputStream();
            IoBridge bridge = new IoBridge() {
                private int emptyTimeouts = 0;

                @Override
                public String exchange(String cmd) throws Exception {
                    while (is.available() > 0) is.read();
                    os.write((cmd + "\r").getBytes(StandardCharsets.US_ASCII));
                    os.flush();
                    StringBuilder sb = new StringBuilder();
                    long deadline = System.currentTimeMillis() + 1800L;
                    boolean gotPrompt = false;
                    while (System.currentTimeMillis() < deadline) {
                        if (is.available() > 0) {
                            int b = is.read();
                            if (b < 0) throw new java.io.EOFException("OBD SPP disconnected");
                            if (b == '>') { gotPrompt = true; break; }
                            sb.append((char) b);
                        } else {
                            Thread.sleep(20L);
                        }
                    }
                    if (!gotPrompt && sb.length() == 0) {
                        emptyTimeouts++;
                        if (emptyTimeouts >= 4) throw new java.io.IOException("OBD SPP unresponsive");
                    } else {
                        emptyTimeouts = 0;
                    }
                    return sb.toString();
                }
            };
            pollElmLoop(bridge);
            return true;
        } catch (Throwable t) {
            telemetry.obdStatus = "SPP err: " + t.getMessage();
            return false;
        } finally {
            closeTransport();
        }
    }

    private void runBleSession(BluetoothDevice dev) {
        telemetry.obdStatus = "Connecting BLE...";
        final LinkedBlockingQueue<String> rxQueue = new LinkedBlockingQueue<>();
        final StringBuilder rxAccum = new StringBuilder();
        final BluetoothGattCharacteristic[] writeCharHolder = new BluetoothGattCharacteristic[1];
        final boolean[] ready = {false, false}; // [0]=ready, [1]=failed

        BluetoothGattCallback cb = new BluetoothGattCallback() {
            @Override
            public void onConnectionStateChange(BluetoothGatt g, int status, int newState) {
                if (newState == BluetoothProfile.STATE_CONNECTED) {
                    try { g.requestConnectionPriority(BluetoothGatt.CONNECTION_PRIORITY_HIGH); } catch (Throwable ignored) {}
                    if (Build.VERSION.SDK_INT >= 21) {
                        if (!g.requestMtu(247)) g.discoverServices();
                    } else {
                        g.discoverServices();
                    }
                } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                    synchronized (ready) { ready[1] = true; ready.notifyAll(); }
                    rxQueue.offer("\0EOF");
                }
            }

            @Override
            public void onMtuChanged(BluetoothGatt g, int mtu, int status) {
                g.discoverServices();
            }

            @Override
            public void onServicesDiscovered(BluetoothGatt g, int status) {
                if (status != BluetoothGatt.GATT_SUCCESS) {
                    synchronized (ready) { ready[1] = true; ready.notifyAll(); }
                    return;
                }
                BluetoothGattCharacteristic notifyChar = null;
                BluetoothGattCharacteristic writeChar = null;
                List<BluetoothGattService> svcs = g.getServices();
                for (BluetoothGattService svc : svcs) {
                    String su = svc.getUuid().toString().toLowerCase();
                    if (su.startsWith("0000fff0") || su.startsWith("0000ffe0")
                            || su.startsWith("0000ae00") || su.startsWith("000018f0")
                            || su.startsWith("0000fefb") || su.startsWith("0000ff00")
                            || su.contains("e7810a71")) {
                        for (BluetoothGattCharacteristic c : svc.getCharacteristics()) {
                            int props = c.getProperties();
                            if ((props & (BluetoothGattCharacteristic.PROPERTY_NOTIFY
                                    | BluetoothGattCharacteristic.PROPERTY_INDICATE)) != 0 && notifyChar == null) {
                                notifyChar = c;
                            }
                            if ((props & (BluetoothGattCharacteristic.PROPERTY_WRITE
                                    | BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE)) != 0 && writeChar == null) {
                                writeChar = c;
                            }
                        }
                    }
                }
                if (notifyChar == null || writeChar == null) {
                    for (BluetoothGattService svc : svcs) {
                        String su = svc.getUuid().toString().toLowerCase();
                        if (su.startsWith("00001800") || su.startsWith("00001801") || su.startsWith("0000180a")) continue;
                        for (BluetoothGattCharacteristic c : svc.getCharacteristics()) {
                            int props = c.getProperties();
                            if ((props & (BluetoothGattCharacteristic.PROPERTY_NOTIFY
                                    | BluetoothGattCharacteristic.PROPERTY_INDICATE)) != 0 && notifyChar == null) {
                                notifyChar = c;
                            }
                            if ((props & (BluetoothGattCharacteristic.PROPERTY_WRITE
                                    | BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE)) != 0 && writeChar == null) {
                                writeChar = c;
                            }
                        }
                    }
                }
                if (notifyChar == null || writeChar == null) {
                    synchronized (ready) { ready[1] = true; ready.notifyAll(); }
                    return;
                }
                int wProps = writeChar.getProperties();
                if ((wProps & BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE) != 0
                        && (wProps & BluetoothGattCharacteristic.PROPERTY_WRITE) == 0) {
                    writeChar.setWriteType(BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE);
                }
                writeCharHolder[0] = writeChar;
                g.setCharacteristicNotification(notifyChar, true);
                BluetoothGattDescriptor desc = notifyChar.getDescriptor(CCCD_UUID);
                if (desc != null) {
                    desc.setValue(BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE);
                    g.writeDescriptor(desc);
                } else {
                    synchronized (ready) { ready[0] = true; ready.notifyAll(); }
                }
            }

            @Override
            public void onDescriptorWrite(BluetoothGatt g, BluetoothGattDescriptor descriptor, int status) {
                synchronized (ready) {
                    if (status == BluetoothGatt.GATT_SUCCESS) ready[0] = true;
                    else ready[1] = true;
                    ready.notifyAll();
                }
            }

            @Override
            public void onCharacteristicChanged(BluetoothGatt g, BluetoothGattCharacteristic c) {
                byte[] val = c.getValue();
                if (val == null) return;
                String s = new String(val, StandardCharsets.US_ASCII);
                synchronized (rxAccum) {
                    if (rxAccum.length() + s.length() > 8192) rxAccum.setLength(0);
                    rxAccum.append(s);
                    int idx = rxAccum.indexOf(">");
                    if (idx >= 0) {
                        String resp = rxAccum.substring(0, idx);
                        rxAccum.delete(0, idx + 1);
                        rxQueue.offer(resp);
                    }
                }
            }
        };

        try {
            if (Build.VERSION.SDK_INT >= 23) {
                gatt = dev.connectGatt(ctx, false, cb, BluetoothDevice.TRANSPORT_LE);
            } else {
                gatt = dev.connectGatt(ctx, false, cb);
            }
            synchronized (ready) {
                long end = System.currentTimeMillis() + 8000L;
                while (!ready[0] && !ready[1] && System.currentTimeMillis() < end) {
                    ready.wait(500L);
                }
            }
            if (!ready[0] || writeCharHolder[0] == null || gatt == null) {
                telemetry.obdStatus = "BLE service not ready";
                return;
            }
            final BluetoothGatt g = gatt;
            final BluetoothGattCharacteristic wc = writeCharHolder[0];
            IoBridge bridge = new IoBridge() {
                @Override
                public String exchange(String cmd) throws Exception {
                    rxQueue.clear();
                    synchronized (rxAccum) { rxAccum.setLength(0); }
                    wc.setValue((cmd + "\r").getBytes(StandardCharsets.US_ASCII));
                    if (!g.writeCharacteristic(wc)) {
                        telemetry.obdConnected = false;
                        throw new IllegalStateException("BLE write failed");
                    }
                    String r = rxQueue.poll(1800L, TimeUnit.MILLISECONDS);
                    if ("\0EOF".equals(r)) {
                        telemetry.obdConnected = false;
                        throw new IllegalStateException("BLE disconnected");
                    }
                    return r == null ? "" : r;
                }
            };
            pollElmLoop(bridge);
        } catch (Throwable t) {
            telemetry.obdStatus = "BLE err: " + t.getMessage();
        } finally {
            closeTransport();
        }
    }

    private interface IoBridge {
        String exchange(String cmd) throws Exception;
    }

    private void pollElmLoop(IoBridge io) throws Exception {
        io.exchange("ATZ");
        io.exchange("ATE0");
        io.exchange("ATL0");
        io.exchange("ATS0");
        io.exchange("ATH0");
        io.exchange("ATSP0");

        telemetry.obdConnected = true;
        telemetry.obdStatus = "Connected (" + telemetry.obdDeviceName + ")";
        supportedPids.clear();
        pidsDiscovered = false;
        pendingDtcScan = true;
        boolean ecuVoltSupported = false;

        discoverSupportedPids(io);
        queryVin(io);

        int cycle = 0;
        int prevDtcCount = -1;
        long crankStartMs = 0L;
        float glowMinV = 99f;
        int underboostStreak = 0;
        int overboostStreak = 0;

        while (running && telemetry.obdConnected) {
            if (pendingDtcClear) {
                pendingDtcClear = false;
                String clr = io.exchange("04");
                if (clr != null && clr.toUpperCase().contains("44")) {
                    telemetry.obdDtcCount = 0;
                    telemetry.obdMilOn = false;
                    telemetry.obdDtcStored = "";
                    telemetry.obdDtcPending = "";
                }
                pendingDtcScan = true;
            }

            parsePid("010C", io.exchange("010C")); // RPM
            parsePid("010D", io.exchange("010D")); // Speed
            parsePid("010B", io.exchange("010B")); // Boost / MAP kPa
            parsePid("0111", io.exchange("0111")); // Throttle %
            if (isPidSupported(0x10)) parsePid("0110", io.exchange("0110")); // MAF g/s
            if (isPidSupported(0x23)) parsePid("0123", io.exchange("0123")); // Rail Pressure kPa -> Bar

            // Cold-Start Glow Plug & Starter Crank Analyzer
            int rpmNow = telemetry.obdRpm;
            float voltNow = telemetry.effectiveVoltage();
            long nowMs = System.currentTimeMillis();
            if (rpmNow >= 0 && rpmNow <= 40 && voltNow > 5f && voltNow < glowMinV) {
                glowMinV = voltNow;
                telemetry.glowPreHeatMinV = glowMinV;
            }
            if (rpmNow >= 40 && rpmNow < 580 && crankStartMs == 0L) {
                crankStartMs = nowMs;
            } else if (rpmNow >= 600 && crankStartMs > 0L) {
                long dur = Math.max(180L, Math.min(12000L, nowMs - crankStartMs));
                telemetry.crankDurationMs = dur;
                float gV = glowMinV < 50f ? glowMinV : voltNow;
                String rating = (dur <= 1100L && gV >= 10.5f) ? "Fast"
                        : ((dur <= 1800L && gV >= 9.6f) ? "Fair" : "Slow/Weak");
                telemetry.glowHealthSummary = String.format(java.util.Locale.US,
                        "Crank %dms · Glow %.1fV (%s)", dur, gV, rating);
                crankStartMs = 0L;
                glowMinV = 99f;
            } else if (rpmNow < 30 && crankStartMs > 0L && (nowMs - crankStartMs) > 8000L) {
                crankStartMs = 0L;
            }

            // Boost / VNT Turbo Health Curve under load
            if (rpmNow >= 1800 && telemetry.obdLoadPct >= 65f && telemetry.obdMapKpa > 105) {
                float baro = telemetry.obdBaroKpa > 60 ? telemetry.obdBaroKpa : 101.3f;
                float boost = (telemetry.obdMapKpa - baro) / 100f;
                if (boost > telemetry.peakBoostBar && boost < 2.6f) telemetry.peakBoostBar = boost;
                float expected = rpmNow < 2500 ? 1.30f : 1.45f;
                if (boost < expected - 0.38f) {
                    underboostStreak++;
                    overboostStreak = 0;
                    if (underboostStreak >= 6) telemetry.vntStatus = "Underboost (Check VNT/Vac)";
                } else if (boost > 1.75f) {
                    overboostStreak++;
                    underboostStreak = 0;
                    if (overboostStreak >= 4) telemetry.vntStatus = "Overboost Spike (VNT Stick)";
                } else {
                    underboostStreak = Math.max(0, underboostStreak - 1);
                    overboostStreak = Math.max(0, overboostStreak - 1);
                    telemetry.vntStatus = String.format(java.util.Locale.US,
                            "Healthy (Peak %.2f bar)", telemetry.peakBoostBar);
                }
            }

            if (cycle % 3 == 0) {
                parsePid("0105", io.exchange("0105")); // Coolant C
                if (isPidSupported(0x5C)) parsePid("015C", io.exchange("015C")); // Oil Temp C
                parsePid("0104", io.exchange("0104")); // Engine load %
                if (isPidSupported(0x42)) {
                    String r42 = io.exchange("0142");
                    if (extractElmPayloadHex(r42, "4142") != null) {
                        ecuVoltSupported = true;
                        parsePid("0142", r42);
                    }
                }
                if (!ecuVoltSupported) {
                    parseAtrv(io.exchange("ATRV")); // Fallback only when ECU 0142 unavailable
                }
                if (isPidSupported(0x78)) parsePid("0178", io.exchange("0178")); // EGT Bank 1 (Sensors 1-4)
                if (isPidSupported(0x7C)) parsePid("017C", io.exchange("017C")); // DPF Temperature
                if (isPidSupported(0x7A)) parsePid("017A", io.exchange("017A")); // DPF Delta Pressure
            }
            if (cycle % 10 == 0) {
                parsePid("010F", io.exchange("010F")); // Intake temp C
                if (isPidSupported(0x2F)) parsePid("012F", io.exchange("012F")); // Fuel level %
                if (isPidSupported(0x46)) parsePid("0146", io.exchange("0146")); // Ambient C
                if (isPidSupported(0x33)) parsePid("0133", io.exchange("0133")); // Baro kPa
                if (isPidSupported(0x1F)) parsePid("011F", io.exchange("011F")); // Engine run time sec
                if (isPidSupported(0x21)) parsePid("0121", io.exchange("0121")); // Dist w/ MIL km
                if (isPidSupported(0x31)) parsePid("0131", io.exchange("0131")); // Dist since DTC clear km
                if (isPidSupported(0xA6)) parsePid("01A6", io.exchange("01A6")); // OBD Odometer km
                parsePid("0101", io.exchange("0101")); // MIL & DTC count
            }
            if (cycle % 90 == 12) {
                pollVagUdsExtended(io);
            }

            if (pendingDtcScan || telemetry.obdDtcCount != prevDtcCount || (cycle % 60 == 5)) {
                pendingDtcScan = false;
                prevDtcCount = telemetry.obdDtcCount;
                String stored1 = parseDtcResponse(io.exchange("03"), "43");
                if (!stored1.isEmpty() && !telemetry.obdMilOn && telemetry.obdDtcCount == 0) {
                    Thread.sleep(150L);
                    String stored2 = parseDtcResponse(io.exchange("03"), "43");
                    stored1 = stored2.equals(stored1) ? stored1 : "";
                }
                String pend1 = parseDtcResponse(io.exchange("07"), "47");
                if (!pend1.isEmpty() && !telemetry.obdMilOn && telemetry.obdDtcCount == 0) {
                    Thread.sleep(150L);
                    String pend2 = parseDtcResponse(io.exchange("07"), "47");
                    pend1 = pend2.equals(pend1) ? pend1 : "";
                }
                telemetry.obdDtcStored = stored1;
                telemetry.obdDtcPending = pend1;
                telemetry.obdDtcPermanent = parseDtcResponse(io.exchange("0A"), "4A");
                if (!telemetry.obdDtcStored.isEmpty() || !telemetry.obdDtcPending.isEmpty() || telemetry.obdMilOn) {
                    queryFreezeFrame(io);
                } else {
                    telemetry.obdFreezeFrame = "";
                }
                telemetry.obdLastDtcScanMs = System.currentTimeMillis();
            }

            telemetry.obdUpdateMs = System.currentTimeMillis();
            cycle++;
            Thread.sleep(220L);
        }
    }

    private void queryFreezeFrame(IoBridge io) {
        try {
            StringBuilder ff = new StringBuilder();
            String rpmH = extractElmPayloadHex(io.exchange("020C00"), "420C");
            if (rpmH != null && rpmH.length() >= 6) {
                int rpm = (hexByte(rpmH, 1) * 256 + hexByte(rpmH, 2)) / 4;
                ff.append(rpm).append(" RPM ");
            }
            String spdH = extractElmPayloadHex(io.exchange("020D00"), "420D");
            if (spdH != null && spdH.length() >= 4) {
                ff.append(hexByte(spdH, 1)).append(" km/h ");
            }
            String coolH = extractElmPayloadHex(io.exchange("020500"), "4205");
            if (coolH != null && coolH.length() >= 4) {
                ff.append("Cool ").append(hexByte(coolH, 1) - 40).append("°C ");
            }
            String loadH = extractElmPayloadHex(io.exchange("020400"), "4204");
            if (loadH != null && loadH.length() >= 4) {
                ff.append("Load ").append(Math.round((hexByte(loadH, 1) * 100f) / 255f)).append("% ");
            }
            String railH = extractElmPayloadHex(io.exchange("022300"), "4223");
            if (railH != null && railH.length() >= 6) {
                float bar = ((hexByte(railH, 1) * 256 + hexByte(railH, 2)) * 10f) / 100f;
                ff.append(String.format(java.util.Locale.US, "Rail %.0f bar", bar));
            }
            String s = ff.toString().trim();
            if (!s.isEmpty()) telemetry.obdFreezeFrame = s;
        } catch (Throwable ignored) {}
    }

    private boolean isPidSupported(int pid) {
        return !pidsDiscovered || supportedPids.isEmpty() || supportedPids.contains(pid);
    }

    private void discoverSupportedPids(IoBridge io) {
        try {
            int[] bases = {0x00, 0x20, 0x40, 0x60, 0x80, 0xA0};
            StringBuilder summary = new StringBuilder();
            for (int base : bases) {
                String cmd = String.format("01%02X", base);
                String prefix = String.format("41%02X", base);
                long mergedMask = 0L;
                boolean anyHit = false;
                for (String msg : splitElmMessages(io.exchange(cmd))) {
                    if (!msg.startsWith(prefix)) continue;
                    String payload = msg.substring(prefix.length());
                    if (payload.length() < 8) continue;
                    mergedMask |= Long.parseLong(payload.substring(0, 8), 16);
                    anyHit = true;
                }
                if (!anyHit) break;
                for (int bit = 0; bit < 32; bit++) {
                    if (((mergedMask >>> (31 - bit)) & 1L) != 0L) {
                        int p = base + bit + 1;
                        if (supportedPids.add(p)) {
                            if (summary.length() > 0) summary.append(',');
                            summary.append(String.format("%02X", p));
                        }
                    }
                }
                if ((mergedMask & 1L) == 0L) break; // PID +0x20 support bit not set
            }
            if (!supportedPids.isEmpty()) {
                pidsDiscovered = true;
                telemetry.obdSupportedPids = summary.toString();
            }
        } catch (Throwable ignored) {}
    }

    private void queryVin(IoBridge io) {
        try {
            String p = extractElmPayloadHex(io.exchange("0902"), "4902");
            if (p != null && p.length() >= 36) {
                // Skip 01 message-count byte if present
                int start = p.startsWith("01") && p.length() >= 36 ? 2 : 0;
                StringBuilder vin = new StringBuilder();
                for (int i = start; i + 2 <= p.length(); i += 2) {
                    int b = Integer.parseInt(p.substring(i, i + 2), 16);
                    if (b >= 48 && b <= 90) vin.append((char) b);
                }
                if (vin.length() >= 10) telemetry.obdVin = vin.toString();
            }
        } catch (Throwable ignored) {}
    }

    private static void flushIsoTpMsg(java.util.List<String> msgs, StringBuilder isoBuf, int expectedBytes) {
        if (isoBuf.length() == 0) return;
        String s = isoBuf.toString();
        if (expectedBytes > 0 && expectedBytes * 2 < s.length()) {
            s = s.substring(0, expectedBytes * 2);
        }
        msgs.add(s);
        isoBuf.setLength(0);
    }

    /** Splits an ELM327 response into distinct ECU/ISO-TP messages, honoring ISO-TP byte-length prefixes to strip CAN padding. */
    private static java.util.List<String> splitElmMessages(String resp) {
        java.util.List<String> msgs = new java.util.ArrayList<>();
        if (resp == null || resp.contains("NO DATA") || resp.contains("ERROR") || resp.contains("?")) return msgs;
        StringBuilder isoBuf = new StringBuilder();
        boolean inIsoTp = false;
        int expectedIsoBytes = -1;
        for (String rawLine : resp.split("[\\r\\n]+")) {
            String line = rawLine.trim().toUpperCase().replace(" ", "");
            if (line.isEmpty() || line.startsWith("SEARCHING") || line.startsWith("BUS") || line.startsWith("STOPPED")) continue;
            int colon = line.indexOf(':');
            if (colon > 0 && colon <= 2) {
                String seq = line.substring(0, colon);
                String part = line.substring(colon + 1);
                if ("0".equals(seq)) {
                    if (inIsoTp) flushIsoTpMsg(msgs, isoBuf, expectedIsoBytes);
                    inIsoTp = true;
                }
                if (inIsoTp && part.matches("^[0-9A-F]+$")) isoBuf.append(part);
            } else {
                if (inIsoTp) {
                    flushIsoTpMsg(msgs, isoBuf, expectedIsoBytes);
                    inIsoTp = false;
                    expectedIsoBytes = -1;
                }
                if (line.length() == 3 && line.matches("^[0-9A-F]{3}$")) {
                    try { expectedIsoBytes = Integer.parseInt(line, 16); } catch (Throwable ignored) { expectedIsoBytes = -1; }
                    continue;
                }
                if (line.matches("^[0-9A-F]+$") && line.length() >= 4) {
                    msgs.add(line);
                }
            }
        }
        if (inIsoTp) flushIsoTpMsg(msgs, isoBuf, expectedIsoBytes);
        return msgs;
    }

    /** Matches only messages that start cleanly with the expected service+PID response header. */
    private static String extractElmPayloadHex(String resp, String expectedPrefixUpper) {
        for (String msg : splitElmMessages(resp)) {
            if (msg.startsWith(expectedPrefixUpper)) {
                return msg.substring(expectedPrefixUpper.length());
            }
        }
        return null;
    }

    private static String parseDtcResponse(String resp, String expectedServiceHex) {
        java.util.Set<String> codes = new java.util.LinkedHashSet<>();
        char[] prefix = {'P', 'C', 'B', 'U'};
        for (String msg : splitElmMessages(resp)) {
            if (!msg.startsWith(expectedServiceHex)) continue;
            String payload = msg.substring(expectedServiceHex.length());
            if (payload.length() < 4 && !payload.equals("00")) continue;
            int start = 0;
            int maxPairs = payload.length() / 4;
            if (payload.length() % 4 == 2) {
                int cnt = hexByte(payload, 0);
                if (cnt == 0) continue; // ISO-15765 zero DTCs in this ECU
                start = 2;
                maxPairs = Math.min(cnt, (payload.length() - 2) / 4);
            }
            for (int k = 0; k < maxPairs; k++) {
                int off = start + k * 4;
                if (off + 4 > payload.length()) break;
                String pair = payload.substring(off, off + 4);
                if ("0000".equals(pair) || "4300".equals(pair) || "4700".equals(pair) || "4A00".equals(pair)) continue;
                try {
                    int b0 = Integer.parseInt(pair.substring(0, 2), 16);
                    char ch = prefix[(b0 >> 6) & 0x03];
                    int d1 = (b0 >> 4) & 0x03;
                    int d2 = b0 & 0x0F;
                    // Reject SAE hybrid/EV reserved P0Cxx-P0Fxx false positives from stale 010C RPM frames
                    if (ch == 'P' && d1 == 0 && d2 >= 0x0C) continue;
                    codes.add("" + ch + d1 + Integer.toHexString(d2).toUpperCase() + pair.substring(2, 4));
                } catch (Throwable ignored) {}
            }
        }
        return TextUtils.join(",", codes);
    }

    private void parseAtrv(String resp) {
        if (resp == null) return;
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("(\\d{1,2}\\.\\d{1,2})\\s*V", java.util.regex.Pattern.CASE_INSENSITIVE).matcher(resp);
        if (m.find()) {
            try {
                float v = Float.parseFloat(m.group(1));
                if (v >= 6.0f && v <= 15.8f) telemetry.obdVolt = v;
            } catch (Throwable ignored) {}
        }
    }

    private void parsePid(String pid, String resp) {
        if ("0101".equals(pid)) {
            boolean anyMil = false;
            int totalDtcs = 0;
            String bestReadiness = null;
            boolean bestAllOk = true;
            boolean matched = false;
            for (String msg : splitElmMessages(resp)) {
                if (!msg.startsWith("4101")) continue;
                String d1 = msg.substring(4);
                if (d1.length() < 2) continue;
                matched = true;
                int a = hexByte(d1, 0);
                if ((a & 0x80) != 0) anyMil = true;
                totalDtcs += (a & 0x7F);
                if (bestReadiness == null && d1.length() >= 8) {
                    int b = hexByte(d1, 1);
                    int c = hexByte(d1, 2);
                    int dv = hexByte(d1, 3);
                    boolean diesel = (b & 0x08) != 0;
                    StringBuilder r = new StringBuilder();
                    boolean allOk = true;
                    if ((b & 0x01) != 0) { boolean inc = (b & 0x10) != 0; if (inc) allOk = false; r.append("Mis").append(inc ? "…" : "✓").append(" "); }
                    if ((b & 0x02) != 0) { boolean inc = (b & 0x20) != 0; if (inc) allOk = false; r.append("Fuel").append(inc ? "…" : "✓").append(" "); }
                    if ((b & 0x04) != 0) { boolean inc = (b & 0x40) != 0; if (inc) allOk = false; r.append("Comp").append(inc ? "…" : "✓").append(" "); }
                    if (diesel) {
                        int[] bits = {0x01, 0x02, 0x20, 0x40, 0x80};
                        String[] names = {"Cat", "NOx", "Boost", "DPF", "EGR"};
                        for (int k = 0; k < bits.length; k++) {
                            if ((c & bits[k]) != 0) {
                                boolean inc = (dv & bits[k]) != 0;
                                if (inc) allOk = false;
                                r.append(names[k]).append(inc ? "…" : "✓").append(" ");
                            }
                        }
                    } else if ((c & 0x01) != 0) {
                        boolean inc = (dv & 0x01) != 0;
                        if (inc) allOk = false;
                        r.append("Cat").append(inc ? "…" : "✓");
                    }
                    bestReadiness = r.toString().trim();
                    bestAllOk = allOk;
                }
            }
            if (matched) {
                telemetry.obdMilOn = anyMil;
                telemetry.obdDtcCount = totalDtcs;
                if (bestReadiness != null) {
                    telemetry.obdReadinessSummary = bestReadiness;
                    telemetry.obdReadinessReady = bestAllOk;
                }
            }
            return;
        }
        String d = extractElmPayloadHex(resp, "41" + pid.substring(2).toUpperCase());
        if (d == null) return;
        try {
            if ("010C".equals(pid) && d.length() >= 4) {
                telemetry.obdRpm = (hexByte(d, 0) * 256 + hexByte(d, 1)) / 4;
            } else if ("010D".equals(pid) && d.length() >= 2) {
                telemetry.obdSpeedKmh = hexByte(d, 0);
            } else if ("0105".equals(pid) && d.length() >= 2) {
                telemetry.obdCoolantC = hexByte(d, 0) - 40f;
            } else if ("015C".equals(pid) && d.length() >= 2) {
                telemetry.obdOilTempC = hexByte(d, 0) - 40f;
            } else if ("010F".equals(pid) && d.length() >= 2) {
                telemetry.obdIntakeTempC = hexByte(d, 0) - 40f;
            } else if ("0146".equals(pid) && d.length() >= 2) {
                telemetry.obdAmbientTempC = hexByte(d, 0) - 40f;
            } else if ("010B".equals(pid) && d.length() >= 2) {
                telemetry.obdMapKpa = hexByte(d, 0);
            } else if ("0133".equals(pid) && d.length() >= 2) {
                telemetry.obdBaroKpa = hexByte(d, 0);
            } else if ("0110".equals(pid) && d.length() >= 4) {
                telemetry.obdMafGs = (hexByte(d, 0) * 256 + hexByte(d, 1)) / 100f;
            } else if ("0123".equals(pid) && d.length() >= 4) {
                telemetry.obdRailBar = ((hexByte(d, 0) * 256 + hexByte(d, 1)) * 10f) / 100f; // kPa -> bar
            } else if ("0104".equals(pid) && d.length() >= 2) {
                telemetry.obdLoadPct = (hexByte(d, 0) * 100f) / 255f;
            } else if ("0111".equals(pid) && d.length() >= 2) {
                telemetry.obdThrottlePct = (hexByte(d, 0) * 100f) / 255f;
            } else if ("012F".equals(pid) && d.length() >= 2) {
                telemetry.obdFuelLevelPct = (hexByte(d, 0) * 100f) / 255f;
            } else if ("0142".equals(pid) && d.length() >= 4) {
                float v = (hexByte(d, 0) * 256 + hexByte(d, 1)) / 1000f;
                if (v > 4f && v < 25f) telemetry.obdVolt = v;
            } else if ("011F".equals(pid) && d.length() >= 4) {
                telemetry.obdRuntimeSec = hexByte(d, 0) * 256 + hexByte(d, 1);
            } else if ("0121".equals(pid) && d.length() >= 4) {
                telemetry.obdDistMilKm = hexByte(d, 0) * 256 + hexByte(d, 1);
            } else if ("0131".equals(pid) && d.length() >= 4) {
                telemetry.obdDistSinceClearKm = hexByte(d, 0) * 256 + hexByte(d, 1);
            } else if ("01A6".equals(pid) && d.length() >= 8) {
                long raw = ((long) hexByte(d, 0) << 24) | ((long) hexByte(d, 1) << 16)
                        | ((long) hexByte(d, 2) << 8) | (long) hexByte(d, 3);
                double km = raw / 10.0;
                if (km > 0.0 && km < 2000000.0) telemetry.obdOdoKm = km;
            } else if ("0101".equals(pid) && d.length() >= 2) {
                int a = hexByte(d, 0);
                telemetry.obdMilOn = (a & 0x80) != 0;
                telemetry.obdDtcCount = a & 0x7F;
                if (d.length() >= 8) {
                    int b = hexByte(d, 1);
                    int c = hexByte(d, 2);
                    int dv = hexByte(d, 3);
                    boolean diesel = (b & 0x08) != 0;
                    StringBuilder r = new StringBuilder();
                    boolean allOk = true;
                    String[] baseNames = {"Misfire", "Fuel", "Comp"};
                    for (int k = 0; k < 3; k++) {
                        if ((b & (1 << k)) != 0) {
                            boolean inc = (b & (1 << (k + 4))) != 0;
                            if (inc) allOk = false;
                            r.append(baseNames[k]).append(inc ? "…" : "✓").append(' ');
                        }
                    }
                    if (diesel) {
                        int[] cBits = {0, 1, 3, 5, 6, 7};
                        String[] cNames = {"Cat", "NOx", "Boost", "EGT", "PM/DPF", "EGR"};
                        for (int k = 0; k < cBits.length; k++) {
                            int bit = 1 << cBits[k];
                            if ((c & bit) != 0) {
                                boolean inc = (dv & bit) != 0;
                                if (inc) allOk = false;
                                r.append(cNames[k]).append(inc ? "…" : "✓").append(' ');
                            }
                        }
                    } else if ((c & 0x01) != 0) {
                        boolean inc = (dv & 0x01) != 0;
                        if (inc) allOk = false;
                        r.append("Cat").append(inc ? "…" : "✓");
                    }
                    telemetry.obdReadinessSummary = r.toString().trim();
                    telemetry.obdReadinessReady = allOk;
                }
            } else if ("0178".equals(pid) && d.length() >= 6) {
                int mask = hexByte(d, 0);
                if ((mask & 0x01) != 0 && d.length() >= 6) telemetry.obdEgt1C = decodeTemp16(d, 1);
                if ((mask & 0x02) != 0 && d.length() >= 10) telemetry.obdEgt2C = decodeTemp16(d, 3);
                if ((mask & 0x04) != 0 && d.length() >= 14) telemetry.obdEgt3C = decodeTemp16(d, 5);
                if ((mask & 0x08) != 0 && d.length() >= 18) telemetry.obdEgt4C = decodeTemp16(d, 7);
            } else if ("017C".equals(pid) && d.length() >= 4) {
                if (d.length() == 4) {
                    telemetry.obdDpfTempInC = decodeTemp16(d, 0);
                } else if (d.length() >= 6) {
                    int mask = hexByte(d, 0);
                    if ((mask & 0x01) != 0 && d.length() >= 6) telemetry.obdDpfTempInC = decodeTemp16(d, 1);
                    if ((mask & 0x02) != 0 && d.length() >= 10) telemetry.obdDpfTempOutC = decodeTemp16(d, 3);
                }
            } else if ("017A".equals(pid) && d.length() >= 6) {
                int mask = hexByte(d, 0);
                if ((mask & 0x01) != 0 && d.length() >= 6) {
                    int raw = (short) ((hexByte(d, 1) << 8) | hexByte(d, 2));
                    telemetry.obdDpfDiffPressKpa = raw * 0.01f;
                }
            }
        } catch (Throwable ignored) {}
    }

    private static int hexByte(String hex, int byteIdx) {
        return Integer.parseInt(hex.substring(byteIdx * 2, byteIdx * 2 + 2), 16);
    }

    private static float decodeTemp16(String hex, int byteIdx) {
        return ((hexByte(hex, byteIdx) * 256 + hexByte(hex, byteIdx + 1)) / 10f) - 40f;
    }

    /** VAG EDC17 (7E0) & DQ250 DSG (7E1) UDS Mode 22 probe with guaranteed `ATSH 7DF` restore. */
    private void pollVagUdsExtended(IoBridge io) {
        try {
            // 1) Engine ECU (7E0): DPF Soot / Oil Ash + Injector Cylinder Deviations
            String sw = io.exchange("ATSH 7E0");
            if (sw != null && !sw.toUpperCase().contains("ERROR")) {
                String calcHex = extractElmPayloadHex(io.exchange("22114E"), "62114E");
                if (calcHex != null && calcHex.length() >= 4) {
                    float g = (hexByte(calcHex, 0) * 256 + hexByte(calcHex, 1)) * 0.01f;
                    if (g >= 0f && g <= 120f) telemetry.dpfSootMassG = g;
                }
                String measHex = extractElmPayloadHex(io.exchange("22114F"), "62114F");
                if (measHex != null && measHex.length() >= 4) {
                    int raw = (short) ((hexByte(measHex, 0) << 8) | hexByte(measHex, 1));
                    float g = raw * 0.01f;
                    if (g >= -10f && g <= 120f) telemetry.dpfSootMeasuredG = g;
                }
                String ashHex = extractElmPayloadHex(io.exchange("22178C"), "62178C");
                if (ashHex == null) ashHex = extractElmPayloadHex(io.exchange("22114B"), "62114B");
                if (ashHex != null && ashHex.length() >= 4) {
                    int raw = hexByte(ashHex, 0) * 256 + hexByte(ashHex, 1);
                    float liters = raw > 0 ? (raw * 0.001f) : 0f;
                    if (liters >= 0f && liters <= 2.5f) telemetry.dpfOilAshL = liters;
                }
                // Injector cylinder balance at idle
                if (telemetry.obdRpm >= 620 && telemetry.obdRpm <= 1050 && telemetry.effectiveCoolantC() >= 55f) {
                    String[] dids = {"1073", "1074", "1075", "1076"};
                    StringBuilder csv = new StringBuilder();
                    float maxAbs = 0f;
                    int okCnt = 0;
                    for (int c = 0; c < 4; c++) {
                        String h = extractElmPayloadHex(io.exchange("22" + dids[c]), "62" + dids[c]);
                        if (h == null) {
                            String fb = String.format(java.util.Locale.US, "124%d", c);
                            h = extractElmPayloadHex(io.exchange("22" + fb), "62" + fb);
                        }
                        if (h != null && h.length() >= 4) {
                            int raw = (short) ((hexByte(h, 0) << 8) | hexByte(h, 1));
                            float mg = raw * 0.01f;
                            if (Math.abs(mg) <= 5.0f) {
                                if (csv.length() > 0) csv.append(',');
                                csv.append(String.format(java.util.Locale.US, "%+.2f", mg));
                                maxAbs = Math.max(maxAbs, Math.abs(mg));
                                okCnt++;
                            }
                        }
                    }
                    if (okCnt >= 2) {
                        telemetry.injDevCsv = csv.toString() + " mg";
                        telemetry.injBalanceStatus = maxAbs >= 1.5f
                                ? String.format(java.util.Locale.US, "Wear Warning (%.2f mg)", maxAbs)
                                : (maxAbs >= 0.7f
                                ? String.format(java.util.Locale.US, "Fair (Max %.2f mg)", maxAbs)
                                : String.format(java.util.Locale.US, "Balanced (Max %.2f mg)", maxAbs));
                    }
                }
                // EGR duty & Intake Manifold Swirl Flap Watchdog
                String egrH = extractElmPayloadHex(io.exchange("221140"), "621140");
                String swlH = extractElmPayloadHex(io.exchange("221163"), "621163");
                if (egrH != null && egrH.length() >= 2) {
                    float egrPct = (hexByte(egrH, 0) * 100f) / 255f;
                    float swlPct = (swlH != null && swlH.length() >= 2) ? ((hexByte(swlH, 0) * 100f) / 255f) : -1f;
                    boolean risk = swlPct >= 0f && (swlPct > 97f || (swlPct < 4f && telemetry.obdRpm > 1200));
                    telemetry.egrSwirlStatus = risk
                            ? String.format(java.util.Locale.US, "Swirl Flap Alert %.0f%% (Check Intake)", swlPct)
                            : String.format(java.util.Locale.US, "EGR %.0f%%%s", egrPct, swlPct >= 0 ? String.format(java.util.Locale.US, " · Swirl %.0f%%", swlPct) : "");
                }
            }

            // 2) DQ250 DSG TCM (7E1): Oil Temp & K1/K2 Clutch Adaptation Pressure
            String swTcm = io.exchange("ATSH 7E1");
            if (swTcm != null && !swTcm.toUpperCase().contains("ERROR")) {
                String[] tempDids = {"1013", "1110", "F405"};
                for (String td : tempDids) {
                    String th = extractElmPayloadHex(io.exchange("22" + td), "62" + td);
                    if (th != null && th.length() >= 2) {
                        float tC = th.length() >= 4
                                ? (((hexByte(th, 0) * 256 + hexByte(th, 1)) * 0.1f) - 50f)
                                : (hexByte(th, 0) - 40f);
                        if (tC >= -20f && tC <= 180f) {
                            telemetry.dsgOilTempC = tC;
                            break;
                        }
                    }
                }
                String k1 = extractElmPayloadHex(io.exchange("221115"), "621115");
                if (k1 != null && k1.length() >= 4) {
                    float b = (hexByte(k1, 0) * 256 + hexByte(k1, 1)) * 0.01f;
                    if (b >= 0f && b <= 30f) telemetry.dsgK1Bar = b;
                }
                String k2 = extractElmPayloadHex(io.exchange("221116"), "621116");
                if (k2 != null && k2.length() >= 4) {
                    float b = (hexByte(k2, 0) * 256 + hexByte(k2, 1)) * 0.01f;
                    if (b >= 0f && b <= 30f) telemetry.dsgK2Bar = b;
                }
                if (telemetry.dsgOilTempC > -100f || telemetry.dsgK1Bar >= 0f) {
                    telemetry.dsgHealthSummary = String.format(java.util.Locale.US,
                            "Oil %s · K1 %s · K2 %s (%s)",
                            telemetry.dsgOilTempC > -100f ? String.format(java.util.Locale.US, "%.0f°C", telemetry.dsgOilTempC) : "--",
                            telemetry.dsgK1Bar >= 0f ? String.format(java.util.Locale.US, "%.1fb", telemetry.dsgK1Bar) : "--",
                            telemetry.dsgK2Bar >= 0f ? String.format(java.util.Locale.US, "%.1fb", telemetry.dsgK2Bar) : "--",
                            telemetry.dsgOilTempC >= 135f ? "HOT!" : "OK");
                }
            }

            // 3) ABS/ESP Module (713): Indirect TPMS 4-Wheel Speed Variance during straight rolling
            if (telemetry.obdSpeedKmh >= 22 && Math.abs(telemetry.canSteerDeg) <= 22) {
                String swAbs = io.exchange("ATSH 713");
                if (swAbs != null && !swAbs.toUpperCase().contains("ERROR")) {
                    String wHex = extractElmPayloadHex(io.exchange("221001"), "621001");
                    if (wHex == null) wHex = extractElmPayloadHex(io.exchange("221002"), "621002");
                    if (wHex != null && wHex.length() >= 16) {
                        double[] ws = new double[4];
                        double minW = 999, maxW = 0, sumW = 0;
                        int valid = 0;
                        for (int k = 0; k < 4; k++) {
                            ws[k] = (hexByte(wHex, k * 2) * 256 + hexByte(wHex, k * 2 + 1)) * 0.01;
                            if (ws[k] >= 15.0 && ws[k] <= 260.0) {
                                minW = Math.min(minW, ws[k]);
                                maxW = Math.max(maxW, ws[k]);
                                sumW += ws[k];
                                valid++;
                            }
                        }
                        if (valid == 4 && sumW > 60.0) {
                            float diffPct = (float) (((maxW - minW) / (sumW / 4.0)) * 100.0);
                            telemetry.tpmsDiffPct = diffPct;
                            telemetry.tpmsStatus = diffPct >= 1.8f
                                    ? String.format(java.util.Locale.US, "⚠️ Wheel Diff %.1f%% (Low Tire?)", diffPct)
                                    : String.format(java.util.Locale.US, "4 Wheels OK (Δ %.1f%%)", diffPct);
                        }
                    }
                }
            }
        } catch (IllegalStateException e) {
            telemetry.obdConnected = false;
            telemetry.obdStatus = e.getMessage();
        } catch (Throwable ignored) {
        } finally {
            try { io.exchange("ATSH 7DF"); } catch (Throwable ignored) {}
        }
    }
}
