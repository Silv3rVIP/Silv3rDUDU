package com.passatb7.headunit;

import android.Manifest;
import android.app.AlarmManager;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.content.pm.PackageManager;
import android.location.Location;
import android.location.LocationListener;
import android.location.LocationManager;
import android.net.ConnectivityManager;
import android.net.NetworkCapabilities;
import android.os.Binder;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;
import android.telephony.SignalStrength;
import android.telephony.TelephonyManager;
import android.text.TextUtils;
import com.bt.BTDevice;
import com.bt.BTFeatureProxy;
import com.bt.BTPIMCallback;
import com.nwd.android.phone.R;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Unkillable persistent master ForegroundService unifying:
 * - OEM Bluetooth HFP/PBAP Dialer + Favorites + Floating Caller Modal + Notification Bubbles
 * - Persistent BT SPP RPC Server + UDP :48110 VoIP Listener
 * - 1 Hz GPS + CanAllInOne CANbus + ELM327 OBD2 Trip Logger (offline SQLite + /api/sync)
 * - HTTP REST Server (:48112) & 360 AVM Control
 */
public class HeadunitMasterService extends Service implements LocationListener {
    public static final String ACTION_BT_BROADCAST = "com.passatb7.headunit.BT_BROADCAST";
    public static final String ACTION_LOCAL_VOIP_EVENT = "com.passatb7.headunit.LOCAL_VOIP";
    public static final String ACTION_UI_STATE_CHANGED = "com.passatb7.headunit.UI_STATE";
    public static final String ACTION_UNLOCK_PIN = "com.passatb7.headunit.ACTION_UNLOCK_PIN";
    public static final String EXTRA_ORIG_ACTION = "orig_action";
    private static final String ACTION_AUTONAVI_SEND = "AUTONAVI_STANDARD_BROADCAST_SEND";

    public static final int STATE_IDLE = 0;
    public static final int STATE_INCOMING = 3;
    public static final int STATE_OUTGOING = 4;
    public static final int STATE_ACTIVE = 5;

    private static final String CH_ID = "passatb7_master_bg";
    private static final int NOTIF_ID = 48112;
    private static final long VOIP_STICKY_MS = 30000L;

    public static final CarTelemetry TELEMETRY = new CarTelemetry();
    public static volatile String sLastGpsStatus = "Waiting for GPS...";
    public static volatile HeadunitMasterService sInstance;

    public class LocalBinder extends Binder {
        public HeadunitMasterService getService() { return HeadunitMasterService.this; }
    }

    private final IBinder localBinder = new LocalBinder();
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final ExecutorService contactIoExec = Executors.newSingleThreadExecutor();
    private final ExecutorService telemetryExec = Executors.newSingleThreadExecutor();
    private final java.util.concurrent.atomic.AtomicBoolean telemetryBusy = new java.util.concurrent.atomic.AtomicBoolean(false);
    private PowerManager.WakeLock wakeLock;

    // Phone & Overlay subsystems
    private PhoneStore store;
    private CallOverlayController overlay;
    private NotificationBubbleController notifBubbles;
    private VoipReceiverServer voipServer;
    private BTFeatureProxy btFeature;
    private boolean btBound = false;

    // Assistant & Telemetry subsystems
    private LocationManager locationManager;
    private CanBusMonitor canMonitor;
    private ObdMonitor obdMonitor;
    private TripDatabase tripDb;
    private AssistantHttpServer httpServer;
    private RemoteRelayClient remoteRelay;
    private HudOverlayController hudOverlay;
    private CurbCamOverlayController curbOverlay;
    private OemVehiclePopupController oemPopups;
    private IgnitionLockOverlayController ignitionLock;
    private SmartDockOverlayController smartDock;
    private TtsAnnouncer ttsAnnouncer;
    private SensorGuard sensorGuard;
    private long lastPerfCount = 0L;
    private byte prevCanAccOn = -1;
    private boolean screenReceiverRegistered = false;
    private boolean unlockReceiverRegistered = false;

    private final android.content.BroadcastReceiver screenPowerReceiver = new android.content.BroadcastReceiver() {
        @Override public void onReceive(android.content.Context context, Intent intent) {
            if (intent == null) return;
            String act = intent.getAction();
            if (Intent.ACTION_SCREEN_OFF.equals(act)) {
                if (ignitionLock != null) ignitionLock.onSleepStart();
            } else if (Intent.ACTION_SCREEN_ON.equals(act)) {
                if (ignitionLock != null) ignitionLock.onWakeEvent(TELEMETRY, isCallOverlayShowing());
            }
        }
    };

    private final android.content.BroadcastReceiver unlockPinReceiver = new android.content.BroadcastReceiver() {
        @Override public void onReceive(android.content.Context context, Intent intent) {
            if (intent != null && ACTION_UNLOCK_PIN.equals(intent.getAction())) {
                unlockIgnitionPin();
            }
        }
    };

    private volatile boolean hfpConnected = false;
    private volatile String deviceName = "";
    private volatile int callState = STATE_IDLE;
    private volatile String callNumber = "";
    private volatile String callName = "";
    private volatile String callAppSource = "Bluetooth Call";
    private volatile boolean phoneAudio = false;
    private volatile boolean micMuted = false;

    private volatile String voipApp = "";
    private volatile String voipCaller = "";
    private volatile String voipNumber = "";
    private volatile long voipTs = 0L;
    private volatile String lastVoipDebug = "BT SPP & UDP :48110 active";
    private volatile String lastVoipLogMsg = "";
    private volatile long lastVoipLogMs = 0L;
    private volatile long lastDialElapsedMs = 0L;
    private volatile long callStartedElapsedMs = 0L;
    private volatile boolean sawNonIdleBtState = false;
    private volatile int idlePollStreak = 0;
    private volatile long hangupSeq = 0L;
    private volatile long lastCallLogSyncMs = 0L;
    private volatile boolean watchdogScheduled = false;

    private int lastCompassSector = -1;
    private boolean gpsSeenThisTick = false;
    private double lastGpsAcceptLat = 0.0;
    private double lastGpsAcceptLon = 0.0;
    private long lastGpsAcceptMs = 0L;
    private double candGpsLat = 0.0;
    private double candGpsLon = 0.0;
    private long candGpsMs = 0L;
    private int candGpsStreak = 0;
    private boolean prevCanConnected = false;
    private boolean prevObdConnected = false;
    private int activeGalaBoost = 0;
    private long lastOtaCheckMs = 0L;
    private long lastNetCheckMs = 0L;
    private java.lang.reflect.Method wifiApMethod;
    private boolean wifiApMethodResolved = false;
    private volatile boolean otaChecking = false;

    private final Runnable sampleTick = new Runnable() {
        @Override
        public void run() {
            sampleAndLog();
            if (handler != null) handler.postDelayed(this, 1000L);
        }
    };

    private final Runnable debouncedUiNotify = new Runnable() {
        @Override public void run() { notifyUiChanged(); }
    };

    private final Runnable callWatchdogTick = new Runnable() {
        @Override public void run() {
            watchdogScheduled = false;
            if (callState == STATE_IDLE) return;
            contactIoExec.execute(new Runnable() {
                @Override public void run() {
                    int btState = -1;
                    boolean hfp = hfpConnected;
                    try {
                        if (btFeature != null && btFeature.isAlive()) {
                            hfp = btFeature.isConnectHFP();
                            btState = btFeature.getCallState();
                        }
                    } catch (Throwable ignored) {}
                    final int fBtState = btState;
                    final boolean fHfp = hfp;
                    handler.post(new Runnable() {
                        @Override public void run() {
                            onCallWatchdogSample(fHfp, fBtState);
                        }
                    });
                }
            });
        }
    };

    private final BTPIMCallback pimCallback = new BTPIMCallback.Stub() {
        @Override
        public void onGetContact(final String name, final String number) {
            store.addOrUpdateContact(name, number);
        }

        @Override
        public void onGetCallLog(int type, String number, String name, String date) {
            int mapped = PhoneStore.TYPE_OUTGOING;
            if (type == 0) mapped = PhoneStore.TYPE_INCOMING;
            else if (type == 2) mapped = PhoneStore.TYPE_MISSED;
            String resolved = !TextUtils.isEmpty(name) ? name : store.resolveName(number);
            long ts = PhoneStore.parseCallLogDateMs(date);
            store.upsertSyncedRecent(resolved, number, "Bluetooth Call", mapped, ts);
            handler.removeCallbacks(debouncedUiNotify);
            handler.postDelayed(debouncedUiNotify, 350L);
        }

        @Override public void onGetSMS(String sender, String body, int type) {}
        @Override public void onGetA2dpProgress(int pos, int total) {}
        @Override public void onGetA2dpCoverArt(int type, String path) {}
    };

    private final ServiceConnection btConn = new ServiceConnection() {
        @Override
        public void onServiceConnected(ComponentName name, IBinder service) {
            btFeature = new BTFeatureProxy(service);
            try {
                btFeature.registPIMCallback(pimCallback);
                hfpConnected = btFeature.isConnectHFP();
                if (hfpConnected) {
                    BTDevice dev = btFeature.getConnectDevice();
                    if (dev != null && !TextUtils.isEmpty(dev.getName())) {
                        deviceName = dev.getName();
                    }
                    if (dev != null && tripDb != null) {
                        tripDb.applyDriverProfileForMac(dev.getAddress(), dev.getName(), TELEMETRY, HeadunitMasterService.this);
                    }
                    int liveState = btFeature.getCallState();
                    if (liveState == STATE_INCOMING || liveState == STATE_OUTGOING || liveState == STATE_ACTIVE) {
                        callState = liveState;
                        sawNonIdleBtState = true;
                        callStartedElapsedMs = SystemClock.elapsedRealtime();
                        startCallWatchdog();
                    }
                    requestCallLogSync();
                }
                if (tripDb != null) {
                    tripDb.logEvent("INFO", "BT", "Bound BC03 BTService (HFP=" + hfpConnected + " " + deviceName + ")");
                }
            } catch (Throwable ignored) {}
            reloadContactsAsync(true);
            notifyUiChanged();
        }

        @Override
        public void onServiceDisconnected(ComponentName name) {
            btFeature = null;
            handler.postDelayed(new Runnable() {
                @Override public void run() { bindNwdBtService(); }
            }, 2500L);
        }
    };

    private final CallOverlayController.Actions overlayActions = new CallOverlayController.Actions() {
        @Override public void onAnswer() { answerCall(); }
        @Override public void onHangup() { hangupCall(); }
        @Override public void onToggleMute() { toggleMute(); }
        @Override public void onToggleAudio() { toggleAudioChannel(); }
        @Override public void onSendDtmf(char digit) { sendDtmf(digit); }
    };

    @Override
    public void onCreate() {
        super.onCreate();
        sInstance = this;
        startAsForeground();
        acquireWakeLock();

        tripDb = new TripDatabase(this);
        tripDb.restoreLastParked(TELEMETRY);
        tripDb.restoreValetAndTires(TELEMETRY);
        tripDb.getBemSohJson(TELEMETRY);
        tripDb.logEvent("INFO", "BOOT", "Unified Passat B7 Master Service started (persistent)");

        store = new PhoneStore(this);
        overlay = new CallOverlayController(this, store, overlayActions);
        notifBubbles = new NotificationBubbleController(this);
        reloadContactsAsync(false);
        bindNwdBtService();

        voipServer = new VoipReceiverServer(new VoipReceiverServer.Callback() {
            @Override
            public void onVoipEvent(final String appName, final String callerName, final String number, final String state) {
                handler.post(new Runnable() {
                    @Override public void run() { handleIncomingVoipPush(appName, callerName, number, state); }
                });
            }

            @Override
            public void onPhoneNotification(final String pkg, final String appName, final String title,
                                            final String text, final long timeMs) {
                handler.post(new Runnable() {
                    @Override
                    public void run() {
                        if (notifBubbles != null) {
                            notifBubbles.onPhoneNotification(pkg, appName, title, text, timeMs);
                        }
                        logDbAsync("INFO", "NOTIF", "[" + appName + "] " + title);
                    }
                });
            }
        });
        voipServer.start();

        canMonitor = new CanBusMonitor(this, TELEMETRY);
        obdMonitor = new ObdMonitor(this, TELEMETRY);
        FirebaseCloudClient.installCrashHandler(this, com.passatb7.BuildStamp.BUILD_DATE);
        httpServer = new AssistantHttpServer(this, TELEMETRY, tripDb, obdMonitor);
        remoteRelay = new RemoteRelayClient(this, TELEMETRY, tripDb);
        tripDb.setEventCallbacks(new TripDatabase.EventCallbacks() {
            @Override public void onRequestParkSnap(CarTelemetry t) {
                if (remoteRelay != null) remoteRelay.captureAndPushParkSnap();
            }
            @Override public void onZoneOrDoorAlert(String kind, String msg) {
                if (remoteRelay != null) remoteRelay.sendExternalAlert(kind, msg);
            }
        });
        loadCarConfig();
        TELEMETRY.dockEnabled = SmartDockOverlayController.isEnabled(this);
        TELEMETRY.navMixLevel = GitHubUpdater.readNavMixLevel(this);
        hudOverlay = new HudOverlayController(this);
        TELEMETRY.hudEnabled = hudOverlay.isVisible();
        curbOverlay = new CurbCamOverlayController(this);
        TELEMETRY.curbCamEnabled = CurbCamOverlayController.isEnabled(this);
        oemPopups = new OemVehiclePopupController(this);
        ignitionLock = new IgnitionLockOverlayController(this, new IgnitionLockOverlayController.Listener() {
            @Override public void onLockStateChanged(boolean locked) {
                if (smartDock != null) smartDock.update(TELEMETRY, isCallOverlayShowing(), locked);
            }
        });
        smartDock = new SmartDockOverlayController(this, new SmartDockOverlayController.Callbacks() {
            @Override public void onOpenMainPage(int pageIndex) {
                try {
                    Intent i = new Intent(HeadunitMasterService.this, MainActivity.class);
                    i.putExtra(MainActivity.EXTRA_OPEN_PAGE, pageIndex);
                    i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
                    startActivity(i);
                } catch (Throwable ignored) {}
            }
            @Override public void onOpenNotifications() {
                if (notifBubbles != null) notifBubbles.showDrawer();
            }
            @Override public void onTapClimate(CarTelemetry t) {
                if (oemPopups != null) oemPopups.showClimateManual(t);
            }
            @Override public void onDockEnabledChanged(boolean enabled) {
                TELEMETRY.dockEnabled = enabled;
                notifyUiChanged();
            }
            @Override public int getUnreadNotifCount() {
                return notifBubbles != null ? notifBubbles.getUnreadCount() : 0;
            }
        });
        notifBubbles.setOnUnreadChangedListener(new Runnable() {
            @Override public void run() {
                if (smartDock != null) smartDock.update(TELEMETRY, isCallOverlayShowing(), isIgnitionLocked());
            }
        });
        canMonitor.setEventListener(new CanBusMonitor.EventListener() {
            @Override public void onAcStateUpdated() {
                if (oemPopups != null) oemPopups.onAcUpdate(TELEMETRY, isCallOverlayShowing());
                if (smartDock != null) smartDock.update(TELEMETRY, isCallOverlayShowing(), isIgnitionLocked());
            }
            @Override public void onDoorStateUpdated() {
                if (oemPopups != null) oemPopups.onDoorUpdate(TELEMETRY);
                if (smartDock != null) smartDock.update(TELEMETRY, isCallOverlayShowing(), isIgnitionLocked());
            }
            @Override public void onDoorBaselineClosed() {
                if (oemPopups != null) oemPopups.onDoorBaselineClosed();
            }
            @Override public void onGearStateUpdated() {
                refreshOverlayYieldsNow();
            }
        });
        try {
            android.content.IntentFilter sf = new android.content.IntentFilter();
            sf.addAction(Intent.ACTION_SCREEN_OFF);
            sf.addAction(Intent.ACTION_SCREEN_ON);
            registerReceiver(screenPowerReceiver, sf);
            screenReceiverRegistered = true;
        } catch (Throwable ignored) {}
        try {
            // Restricted to DUMP permission (held by ADB shell and system/root) to block unprivileged apps
            registerReceiver(unlockPinReceiver, new android.content.IntentFilter(ACTION_UNLOCK_PIN),
                    Manifest.permission.DUMP, handler);
            unlockReceiverRegistered = true;
        } catch (Throwable ignored) {}
        ignitionLock.scheduleColdBootCheck();
        smartDock.update(TELEMETRY, isCallOverlayShowing(), isIgnitionLocked());
        ttsAnnouncer = new TtsAnnouncer(this);
        TELEMETRY.ttsEnabled = TtsAnnouncer.isEnabled(this);
        sensorGuard = new SensorGuard(this, new SensorGuard.Listener() {
            @Override public void onParkShockDetected(float deltaG) {
                String msg = String.format(java.util.Locale.US, "Parked impact / shock detected (%.2f G)!", deltaG);
                if (tripDb != null) tripDb.logEvent("WARN", "SHOCK", msg);
                if (remoteRelay != null) {
                    remoteRelay.sendExternalAlert("SHOCK_ALERT", msg);
                    remoteRelay.captureAndPushParkSnap();
                    remoteRelay.captureAndUploadIncidentClip("park_shock");
                }
            }

            @Override public void onDriveImpactDetected(float deltaG) {
                String msg = String.format(java.util.Locale.US, "Driving impact / hard-G event (%.2f G)!", deltaG);
                if (tripDb != null) tripDb.logIncidentBookmark(msg);
                if (remoteRelay != null) {
                    if (TELEMETRY.canGear != OemOverlayState.GEAR_REVERSE) {
                        remoteRelay.captureAndPushParkSnap();
                    }
                    remoteRelay.captureAndUploadIncidentClip("drive_impact");
                }
            }

            @Override public void onSentryMotionDetected(float deltaG) {
                if (remoteRelay != null) remoteRelay.onSentryMotion(deltaG);
            }
        });
        canMonitor.start();
        obdMonitor.startIfEnabled();
        httpServer.start();
        remoteRelay.start();
        initGps();
        handler.postDelayed(sampleTick, 1000L);
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        startAsForeground();
        if (intent != null) {
            String act = intent.getAction();
            if (ACTION_BT_BROADCAST.equals(act)) {
                handleBtBroadcast(intent.getStringExtra(EXTRA_ORIG_ACTION), intent);
            } else if ("com.nwd.action.ACTION_MCU_STATE_CHANGE".equals(act)
                    || Intent.ACTION_SHUTDOWN.equals(act)
                    || "android.intent.action.QUICKBOOT_POWEROFF".equals(act)) {
                boolean isSleep = Intent.ACTION_SHUTDOWN.equals(act)
                        || "android.intent.action.QUICKBOOT_POWEROFF".equals(act)
                        || intent.getIntExtra("mcu_state", -1) == 0
                        || intent.getIntExtra("state", -1) == 0
                        || !intent.getBooleanExtra("acc_on", true);
                if (isSleep) {
                    if (ignitionLock != null) ignitionLock.onSleepStart();
                    if (tripDb != null) tripDb.flushOnSleepBlocking(TELEMETRY);
                    if (wakeLock != null && wakeLock.isHeld()) {
                        try { wakeLock.release(); } catch (Throwable ignored) {}
                    }
                } else {
                    acquireWakeLock();
                    if (ignitionLock != null) ignitionLock.onWakeEvent(TELEMETRY, isCallOverlayShowing());
                }
            } else if (ACTION_LOCAL_VOIP_EVENT.equals(act)) {
                handleIncomingVoipPush(
                        intent.getStringExtra("app"),
                        intent.getStringExtra("name"),
                        intent.getStringExtra("number"),
                        intent.getStringExtra("state"));
            }
        }
        if (btFeature == null || !btFeature.isAlive()) {
            bindNwdBtService();
        }
        if (locationManager == null) {
            initGps();
        }
        return START_STICKY;
    }

    @Override
    public void onTaskRemoved(Intent rootIntent) {
        // Never allow swiping/exiting UI to kill background logging & overlays
        logDbAsync("INFO", "SYS", "UI task closed - keeping background logger & BT phone alive");
        scheduleWatchdogRestart();
        super.onTaskRemoved(rootIntent);
    }

    @Override
    public void onDestroy() {
        if (tripDb != null) {
            tripDb.finishActiveTrip(TELEMETRY);
            tripDb.logEvent("WARN", "SYS", "Master service onDestroy - scheduling restart");
        }
        handler.removeCallbacksAndMessages(null);
        contactIoExec.shutdownNow();
        telemetryExec.shutdownNow();
        if (locationManager != null) {
            try { locationManager.removeUpdates(this); } catch (Throwable ignored) {}
        }
        if (httpServer != null) httpServer.stop();
        if (remoteRelay != null) remoteRelay.shutdown();
        if (hudOverlay != null) hudOverlay.hide();
        if (curbOverlay != null) curbOverlay.hide();
        if (smartDock != null) smartDock.hide();
        if (oemPopups != null) oemPopups.hideAll();
        if (ignitionLock != null) ignitionLock.hide();
        if (screenReceiverRegistered) {
            try { unregisterReceiver(screenPowerReceiver); } catch (Throwable ignored) {}
            screenReceiverRegistered = false;
        }
        if (unlockReceiverRegistered) {
            try { unregisterReceiver(unlockPinReceiver); } catch (Throwable ignored) {}
            unlockReceiverRegistered = false;
        }
        if (ttsAnnouncer != null) ttsAnnouncer.shutdown();
        if (sensorGuard != null) sensorGuard.stop();
        if (obdMonitor != null) obdMonitor.stop();
        if (canMonitor != null) canMonitor.stop();
        if (voipServer != null) voipServer.stop();
        if (overlay != null) overlay.hide();
        if (notifBubbles != null) notifBubbles.hideAll();
        try {
            if (btFeature != null) btFeature.unregistPIMCallback(pimCallback);
        } catch (Throwable ignored) {}
        if (btBound) {
            try { unbindService(btConn); } catch (Throwable ignored) {}
            btBound = false;
        }
        if (wakeLock != null && wakeLock.isHeld()) {
            try { wakeLock.release(); } catch (Throwable ignored) {}
        }
        sInstance = null;
        scheduleWatchdogRestart();
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return localBinder;
    }

    private void scheduleWatchdogRestart() {
        try {
            Intent restart = new Intent(getApplicationContext(), HeadunitMasterService.class);
            PendingIntent pi = PendingIntent.getService(
                    getApplicationContext(), 48112, restart,
                    PendingIntent.FLAG_ONE_SHOT | PendingIntent.FLAG_IMMUTABLE);
            AlarmManager am = (AlarmManager) getSystemService(Context.ALARM_SERVICE);
            if (am != null) {
                am.set(AlarmManager.ELAPSED_REALTIME_WAKEUP, SystemClock.elapsedRealtime() + 1500L, pi);
            }
        } catch (Throwable ignored) {}
    }

    private void acquireWakeLock() {
        try {
            PowerManager pm = (PowerManager) getSystemService(Context.POWER_SERVICE);
            if (pm != null && wakeLock == null) {
                wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "PassatB7::MasterLogger");
                wakeLock.setReferenceCounted(false);
            }
            if (wakeLock != null && !wakeLock.isHeld()) {
                wakeLock.acquire();
            }
        } catch (Throwable ignored) {}
    }

    private void startAsForeground() {
        NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm != null && Build.VERSION.SDK_INT >= 26) {
            NotificationChannel ch = new NotificationChannel(CH_ID, "Passat B7 Phone & Assistant", NotificationManager.IMPORTANCE_LOW);
            nm.createNotificationChannel(ch);
        }
        Intent openIntent = new Intent(this, MainActivity.class);
        PendingIntent contentPi = PendingIntent.getActivity(
                this, 1, openIntent, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        Notification.Builder nb = Build.VERSION.SDK_INT >= 26
                ? new Notification.Builder(this, CH_ID)
                : new Notification.Builder(this);
        nb.setSmallIcon(R.drawable.ic_vw_logo)
                .setContentTitle("Passat B7 Assistant")
                .setContentText("Bluetooth phone, trip tracking & vehicle telemetry active")
                .setContentIntent(contentPi)
                .setOngoing(true);
        startForeground(NOTIF_ID, nb.build());
    }

    private void initGps() {
        try {
            if (checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
                sLastGpsStatus = "Grant Location permission";
                return;
            }
            if (locationManager == null) {
                locationManager = (LocationManager) getSystemService(Context.LOCATION_SERVICE);
            }
            if (locationManager != null && locationManager.isProviderEnabled(LocationManager.GPS_PROVIDER)) {
                locationManager.removeUpdates(this);
                locationManager.requestLocationUpdates(LocationManager.GPS_PROVIDER, 1000L, 1.0f, this, Looper.getMainLooper());
                Location last = locationManager.getLastKnownLocation(LocationManager.GPS_PROVIDER);
                if (last != null) {
                    double lLat = last.getLatitude();
                    double lLon = last.getLongitude();
                    long ageMs = Math.abs(System.currentTimeMillis() - last.getTime());
                    float acc = last.hasAccuracy() ? last.getAccuracy() : 50f;
                    if (TripDatabase.isValidCoord(lLat, lLon) && ageMs < 24L * 3600_000L && acc <= 80f) {
                        TELEMETRY.lat = lLat;
                        TELEMETRY.lon = lLon;
                        lastGpsAcceptLat = lLat;
                        lastGpsAcceptLon = lLon;
                        lastGpsAcceptMs = System.currentTimeMillis();
                        if (!TELEMETRY.parkedValid) {
                            TELEMETRY.parkedValid = true;
                            TELEMETRY.parkedLat = lLat;
                            TELEMETRY.parkedLon = lLon;
                            TELEMETRY.parkedTimeMs = last.getTime();
                        }
                    }
                }
                if ("Waiting for GPS...".equals(sLastGpsStatus)) {
                    sLastGpsStatus = "GPS + Offline Logger active";
                }
            }
        } catch (Throwable t) {
            sLastGpsStatus = "GPS error: " + t.getMessage();
        }
    }

    private void sampleAndLog() {
        try {
            if (TELEMETRY.canAccOn == 0 && prevCanAccOn != 0) {
                if (ignitionLock != null) ignitionLock.onSleepStart();
            } else if (TELEMETRY.canAccOn == 1 && prevCanAccOn == 0) {
                if (ignitionLock != null) ignitionLock.onWakeEvent(TELEMETRY, isCallOverlayShowing());
            }
            if (TELEMETRY.canAccOn >= 0) prevCanAccOn = TELEMETRY.canAccOn;
            if (ignitionLock != null) ignitionLock.updateYieldState(TELEMETRY, isCallOverlayShowing());
            if (smartDock != null) smartDock.update(TELEMETRY, isCallOverlayShowing(), isIgnitionLocked());
            if (hudOverlay != null) hudOverlay.update(TELEMETRY);
            if (curbOverlay != null) curbOverlay.update(TELEMETRY);
            if (ttsAnnouncer != null) ttsAnnouncer.checkTelemetryAlerts(TELEMETRY);
            maybeShowBootHealthToast();
            TELEMETRY.astroNight = computeAstroNight(TELEMETRY.lat, TELEMETRY.lon);
            updateGalaVolume(TELEMETRY.effectiveSpeedKmh());
            if (sensorGuard != null) {
                float spdNow = TELEMETRY.effectiveSpeedKmh();
                boolean parked = spdNow < 1f && TELEMETRY.effectiveRpm() <= 0 && TELEMETRY.canAccOn == 0;
                boolean driving = spdNow >= 15f;
                sensorGuard.updateState(parked, remoteRelay != null && remoteRelay.isSentryLoopActive(), driving);
            }
            if (telemetryBusy.compareAndSet(false, true)) {
                final boolean gpsFixNow = gpsSeenThisTick;
                gpsSeenThisTick = false;
                telemetryExec.execute(new Runnable() {
                    @Override public void run() {
                        try {
                            long nowMs = System.currentTimeMillis();
                            if ((nowMs - lastNetCheckMs) >= 5000L || TextUtils.isEmpty(TELEMETRY.networkType)) {
                                lastNetCheckMs = nowMs;
                                updateNetworkTelemetry();
                            }
                            if (TELEMETRY.canConnected != prevCanConnected) {
                                prevCanConnected = TELEMETRY.canConnected;
                                if (tripDb != null) {
                                    tripDb.logEvent("INFO", "CAN", prevCanConnected ? "CANbus connected" : "CANbus disconnected");
                                }
                            }
                            if (TELEMETRY.obdConnected != prevObdConnected) {
                                prevObdConnected = TELEMETRY.obdConnected;
                                if (tripDb != null) {
                                    tripDb.logEvent("INFO", "OBD", prevObdConnected
                                            ? ("OBD2 connected: " + TELEMETRY.obdDeviceName)
                                            : ("OBD2 disconnected: " + TELEMETRY.obdStatus));
                                }
                            }
                            if (tripDb != null) {
                                tripDb.onTelemetrySample(TELEMETRY, gpsFixNow);
                                tripDb.checkDiagnosticsChange(TELEMETRY);
                                if (!TextUtils.isEmpty(TELEMETRY.obdVin)) {
                                    tripDb.syncObdVinIfEmpty(TELEMETRY.obdVin);
                                }
                            }
                            if (remoteRelay != null) {
                                remoteRelay.onTelemetryTick(TELEMETRY);
                            }
                            FirebaseCloudClient.onTelemetryTick(HeadunitMasterService.this, TELEMETRY, tripDb, HeadunitMasterService.this);
                        } catch (Throwable ignored) {
                        } finally {
                            telemetryBusy.set(false);
                        }
                    }
                });
            }
        } catch (Throwable ignored) {}
    }

    private boolean bootHealthToastShown = false;

    private void maybeShowBootHealthToast() {
        if (bootHealthToastShown) return;
        CarTelemetry t = TELEMETRY;
        if (!t.canConnected && !t.obdConnected && t.effectiveRpm() <= 0) return;
        bootHealthToastShown = true;
        final String msg = String.format(java.util.Locale.US,
                "Passat B7 Ready · %.1fV (%s) · %s%s",
                t.effectiveVoltage() > 1f ? t.effectiveVoltage() : 0f,
                t.bemSohSummary,
                t.obdMilOn ? "⚠️ CHECK ENGINE" : "DTC OK",
                TextUtils.isEmpty(t.activeTireSet) ? "" : (" · " + t.activeTireSet));
        handler.post(new Runnable() {
            @Override public void run() {
                android.widget.Toast.makeText(getApplicationContext(), msg, android.widget.Toast.LENGTH_LONG).show();
            }
        });
    }

    private void updateGalaVolume(float spd) {
        try {
            int want = 0;
            if (TELEMETRY.galaEnabled && TELEMETRY.effectiveRpm() > 350) {
                if (spd >= 105f || (activeGalaBoost >= 2 && spd >= 98f)) want = 2;
                else if (spd >= 65f || (activeGalaBoost >= 1 && spd >= 58f)) want = 1;
            }
            if (want == activeGalaBoost) return;
            int delta = want - activeGalaBoost;
            android.media.AudioManager am = (android.media.AudioManager) getSystemService(Context.AUDIO_SERVICE);
            if (am != null) {
                int cur = am.getStreamVolume(android.media.AudioManager.STREAM_MUSIC);
                int max = am.getStreamMaxVolume(android.media.AudioManager.STREAM_MUSIC);
                int target = Math.max(1, Math.min(max, cur + delta));
                am.setStreamVolume(android.media.AudioManager.STREAM_MUSIC, target, 0);
            }
            activeGalaBoost = want;
        } catch (Throwable ignored) {}
    }

    private static boolean computeAstroNight(double lat, double lon) {
        java.util.Calendar utc = java.util.Calendar.getInstance(java.util.TimeZone.getTimeZone("UTC"));
        if (lat == 0.0 && lon == 0.0) {
            int hr = java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY);
            return hr >= 18 || hr < 6;
        }
        int doy = utc.get(java.util.Calendar.DAY_OF_YEAR);
        double utcHours = utc.get(java.util.Calendar.HOUR_OF_DAY) + utc.get(java.util.Calendar.MINUTE) / 60.0;
        double declRad = Math.toRadians(23.44) * Math.sin(Math.toRadians((360.0 / 365.0) * (doy - 81)));
        double latRad = Math.toRadians(lat);
        double solarTime = utcHours + lon / 15.0;
        double hourAngle = Math.toRadians(15.0 * (solarTime - 12.0));
        double sinElev = Math.sin(latRad) * Math.sin(declRad) + Math.cos(latRad) * Math.cos(declRad) * Math.cos(hourAngle);
        double elevDeg = Math.toDegrees(Math.asin(Math.max(-1.0, Math.min(1.0, sinElev))));
        return elevDeg < -2.0;
    }

    public boolean launchCarNavigation(double lat, double lon, String label) {
        try {
            String uri = (lat != 0.0 || lon != 0.0)
                    ? String.format(java.util.Locale.US, "google.navigation:q=%f,%f", lat, lon)
                    : ("geo:0,0?q=" + android.net.Uri.encode(label == null ? "" : label));
            Intent i = new Intent(Intent.ACTION_VIEW, android.net.Uri.parse(uri));
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(i);
            if (tripDb != null) tripDb.logEvent("INFO", "NAV", "Launched shared navigation: " + (TextUtils.isEmpty(label) ? uri : label));
            if (ttsAnnouncer != null) ttsAnnouncer.speak("nav", "Navigation started from phone", 3000L);
            return true;
        } catch (Throwable t) {
            try {
                String fallback = (lat != 0.0 || lon != 0.0)
                        ? String.format(java.util.Locale.US, "geo:%f,%f?q=%f,%f(%s)", lat, lon, lat, lon, android.net.Uri.encode(label == null ? "Destination" : label))
                        : ("geo:0,0?q=" + android.net.Uri.encode(label == null ? "" : label));
                Intent i2 = new Intent(Intent.ACTION_VIEW, android.net.Uri.parse(fallback));
                i2.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                startActivity(i2);
                return true;
            } catch (Throwable ignored) {}
        }
        return false;
    }

    private void updateNetworkTelemetry() {
        try {
            ConnectivityManager cm = (ConnectivityManager) getSystemService(Context.CONNECTIVITY_SERVICE);
            if (cm != null && Build.VERSION.SDK_INT >= 23) {
                NetworkCapabilities nc = cm.getNetworkCapabilities(cm.getActiveNetwork());
                if (nc != null) {
                    if (nc.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)) TELEMETRY.networkType = "SIM 4G/LTE";
                    else if (nc.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) TELEMETRY.networkType = "Wi-Fi";
                    else TELEMETRY.networkType = "Online";
                } else {
                    TELEMETRY.networkType = "Offline";
                }
            }
            TelephonyManager tm = (TelephonyManager) getSystemService(Context.TELEPHONY_SERVICE);
            if (tm != null && Build.VERSION.SDK_INT >= 28) {
                SignalStrength ss = tm.getSignalStrength();
                if (ss != null) {
                    List<?> infos = ss.getCellSignalStrengths();
                    if (infos != null && !infos.isEmpty()) TELEMETRY.simSignalDbm = ss.getLevel();
                }
            }
            android.net.wifi.WifiManager wm = (android.net.wifi.WifiManager) getApplicationContext().getSystemService(Context.WIFI_SERVICE);
            if (wm != null) {
                if (!wifiApMethodResolved) {
                    wifiApMethodResolved = true;
                    try { wifiApMethod = wm.getClass().getMethod("isWifiApEnabled"); } catch (Throwable ignored) {}
                }
                boolean ap = wifiApMethod != null && Boolean.TRUE.equals(wifiApMethod.invoke(wm));
                TELEMETRY.hotspotStatus = ap ? "Hotspot ON" : (wm.isWifiEnabled() ? "Wi-Fi Client" : "Wi-Fi Off");
            }
            maybeAutoCheckHeadunitOta();
        } catch (Throwable ignored) {}
    }

    private void maybeAutoCheckHeadunitOta() {
        long now = System.currentTimeMillis();
        if (otaChecking || (now - lastOtaCheckMs) < (6L * 3600_000L)) return;
        if ("Offline".equals(TELEMETRY.networkType)) return;
        if (TELEMETRY.effectiveSpeedKmh() >= 1.0f) return;
        lastOtaCheckMs = now;
        otaChecking = true;
        new Thread(new Runnable() {
            @Override public void run() {
                try {
                    org.json.JSONObject chk = GitHubUpdater.checkForUpdate(HeadunitMasterService.this);
                    if (chk.optBoolean("updateAvailable", false)
                            && !chk.optBoolean("stagedPendingReboot", false)
                            && TELEMETRY.effectiveSpeedKmh() < 1.0f) {
                        GitHubUpdater.downloadAndInstall(HeadunitMasterService.this, tripDb);
                    }
                } catch (Throwable ignored) {
                } finally {
                    otaChecking = false;
                }
            }
        }).start();
    }

    public void loadCarConfig() {
        android.content.SharedPreferences sp = getSharedPreferences("passatb7_car_cfg", MODE_PRIVATE);
        TELEMETRY.currencyCode = sp.getString("currency_code", "BAM");
        TELEMETRY.currencySymbol = sp.getString("currency_sym", "KM");
        TELEMETRY.defaultFuelPrice = sp.getFloat("fuel_price", 2.45f);
        TELEMETRY.tankCapacityL = sp.getFloat("tank_l", 70.0f);
        TELEMETRY.tankCalOffsetPct = sp.getFloat("tank_cal", 0.0f);
        TELEMETRY.fuelCalFactor = sp.getFloat("fuel_cal", 1.0f);
        TELEMETRY.galaEnabled = sp.getBoolean("gala_on", true);
        TELEMETRY.speedLimitWarnKmh = sp.getInt("spd_lim", 0);
        TELEMETRY.engineDisplacementL = sp.getFloat("disp_l", 2.0f);
        TELEMETRY.isDiesel = sp.getBoolean("diesel", true);
    }

    public void saveCarConfig() {
        getSharedPreferences("passatb7_car_cfg", MODE_PRIVATE).edit()
                .putString("currency_code", TELEMETRY.currencyCode)
                .putString("currency_sym", TELEMETRY.currencySymbol)
                .putFloat("fuel_price", TELEMETRY.defaultFuelPrice)
                .putFloat("tank_l", TELEMETRY.tankCapacityL)
                .putFloat("tank_cal", TELEMETRY.tankCalOffsetPct)
                .putFloat("fuel_cal", TELEMETRY.fuelCalFactor)
                .putBoolean("gala_on", TELEMETRY.galaEnabled)
                .putInt("spd_lim", TELEMETRY.speedLimitWarnKmh)
                .putFloat("disp_l", TELEMETRY.engineDisplacementL)
                .putBoolean("diesel", TELEMETRY.isDiesel)
                .apply();
    }

    public boolean toggleHud() {
        if (hudOverlay == null) return false;
        final boolean[] res = {false};
        if (Looper.myLooper() == Looper.getMainLooper()) {
            res[0] = hudOverlay.toggle();
            TELEMETRY.hudEnabled = res[0];
        } else {
            handler.post(new Runnable() {
                @Override public void run() { TELEMETRY.hudEnabled = hudOverlay.toggle(); }
            });
            res[0] = !TELEMETRY.hudEnabled;
        }
        return res[0];
    }

    public boolean toggleCurbCam() {
        return curbOverlay != null && curbOverlay.toggle(TELEMETRY);
    }

    public boolean toggleSmartDock() {
        if (smartDock == null) return false;
        boolean on = smartDock.toggle();
        TELEMETRY.dockEnabled = on;
        return on;
    }

    public boolean isSmartDockEnabled() {
        return SmartDockOverlayController.isEnabled(this);
    }

    public boolean toggleOemPopups() {
        return oemPopups != null && oemPopups.toggle();
    }

    public boolean isOemPopupsEnabled() {
        return OemVehiclePopupController.isEnabled(this);
    }

    public void setHostActivityVisible(boolean visible) {
        if (smartDock != null) smartDock.setHostActivityVisible(visible);
    }

    public void unlockIgnitionPin() {
        if (ignitionLock != null) ignitionLock.forceUnlock();
    }

    private void refreshOverlayYieldsNow() {
        boolean callNow = isCallOverlayShowing();
        if (ignitionLock != null) ignitionLock.updateYieldState(TELEMETRY, callNow);
        if (smartDock != null) smartDock.update(TELEMETRY, callNow, isIgnitionLocked());
    }

    private boolean isCallOverlayShowing() {
        return overlay != null && overlay.isShowing();
    }

    private boolean isIgnitionLocked() {
        return ignitionLock != null && ignitionLock.isLocked();
    }

    public boolean toggleTts() {
        boolean next = !TtsAnnouncer.isEnabled(this);
        TtsAnnouncer.setEnabled(this, next);
        TELEMETRY.ttsEnabled = next;
        if (next && ttsAnnouncer != null) ttsAnnouncer.speak("test", "Voice warnings enabled", 500L);
        return next;
    }

    public String testVoiceAlert() {
        if (ttsAnnouncer == null) return "Not initialized";
        TELEMETRY.ttsEnabled = true;
        String st = ttsAnnouncer.testAlertNow();
        if (tripDb != null) tripDb.logEvent("INFO", "TTS", "Manual voice test (" + st + ")");
        return st;
    }

    public String speakVoiceBrief() {
        CarTelemetry t = TELEMETRY;
        TripDatabase.ActiveTripSummary s = tripDb != null ? tripDb.getSummary(t) : null;
        StringBuilder sb = new StringBuilder();
        double fuelLeft = t.calibratedTankLiters();
        if (fuelLeft > 0) sb.append(String.format(java.util.Locale.US, "Fuel %.0f liters. ", fuelLeft));
        if (t.canRangeKm > 0) {
            sb.append(String.format(java.util.Locale.US, "Range %d kilometers. ", t.canRangeKm));
        } else if (fuelLeft > 0) {
            double avgL = (s != null && s.avgFuelL100 > 2.5f && s.avgFuelL100 < 20.0f) ? s.avgFuelL100 : 6.2;
            sb.append(String.format(java.util.Locale.US, "Estimated range %.0f kilometers. ", (fuelLeft / avgL) * 100.0));
        }
        float volt = t.effectiveVoltage();
        if (volt > 1f) sb.append(String.format(java.util.Locale.US, "Battery %.1f volts. ", volt));
        if (t.obdOilTempC > -40f) sb.append(String.format(java.util.Locale.US, "Oil %.0f degrees. ", t.obdOilTempC));
        if (t.dpfSootMassG >= 0f) sb.append(String.format(java.util.Locale.US, "DPF soot %.1f grams. ", t.dpfSootMassG));
        else if (t.dpfRegenActive) sb.append("DPF regeneration active. ");
        if (tripDb != null) {
            org.json.JSONObject tires = tripDb.getTiresJson();
            if (tires.optBoolean("winterLawDue", false)) sb.append("Winter tire swap is due for Bosnia law. ");
        }
        if (t.obdMilOn) sb.append("Warning, check engine light active. ");
        if (s != null && s.todayKm > 0.1) sb.append(String.format(java.util.Locale.US, "Today %.1f kilometers driven.", s.todayKm));
        String msg = sb.toString().trim();
        if (msg.isEmpty()) msg = "Passat B7 systems standing by.";
        if (ttsAnnouncer != null) ttsAnnouncer.speak("brief", msg, 1500L);
        return msg;
    }

    @Override
    public void onLocationChanged(Location location) {
        if (location == null) return;
        double lat = location.getLatitude();
        double lon = location.getLongitude();
        if (!TripDatabase.isValidCoord(lat, lon)) return;

        float acc = location.hasAccuracy() ? location.getAccuracy() : 999f;
        if (location.hasAccuracy() && acc > 50.0f) {
            return; // Ignore coarse cell/cold-acquisition GPS bounce
        }

        long now = System.currentTimeMillis();
        if (lastGpsAcceptMs > 0L) {
            double dtSec = Math.max(0.5, (now - lastGpsAcceptMs) / 1000.0);
            double jumpM = TripDatabase.haversineMeters(lastGpsAcceptLat, lastGpsAcceptLon, lat, lon);
            double maxStepM = Math.max(200.0, dtSec * 70.0); // ~252 km/h ceiling
            if (jumpM > maxStepM) {
                double candDtSec = candGpsMs > 0L ? Math.max(0.5, (now - candGpsMs) / 1000.0) : 999.0;
                if (candGpsMs > 0L && (now - candGpsMs) <= 20_000L
                        && TripDatabase.haversineMeters(candGpsLat, candGpsLon, lat, lon) <= Math.max(150.0, candDtSec * 70.0)) {
                    candGpsStreak++;
                } else {
                    candGpsStreak = 1;
                }
                candGpsLat = lat;
                candGpsLon = lon;
                candGpsMs = now;
                if (candGpsStreak < 2) {
                    return; // Reject isolated teleport spike unless 2 consecutive fixes confirm relocation
                }
            }
        }
        candGpsStreak = 0;
        lastGpsAcceptLat = lat;
        lastGpsAcceptLon = lon;
        lastGpsAcceptMs = now;

        TELEMETRY.lat = lat;
        TELEMETRY.lon = lon;
        TELEMETRY.altitude = location.hasAltitude() ? location.getAltitude() : 0.0;
        TELEMETRY.gpsAccuracyM = acc;
        float rawSpd = location.hasSpeed() ? (location.getSpeed() * 3.6f) : 0f;
        TELEMETRY.gpsSpeedKmh = (rawSpd >= 0f && rawSpd <= 280f) ? rawSpd : TELEMETRY.gpsSpeedKmh;
        TELEMETRY.gpsTimeMs = now;
        gpsSeenThisTick = true;

        if (location.hasBearing() && (!location.hasSpeed() || location.getSpeed() >= 1.5f)) {
            int deg = Math.round(location.getBearing()) % 360;
            if (deg < 0) deg += 360;
            TELEMETRY.bearing = deg;
            int sector = toSector(deg);
            if (sector != lastCompassSector) {
                lastCompassSector = sector;
                Intent navIntent = new Intent(ACTION_AUTONAVI_SEND);
                navIntent.putExtra("KEY_TYPE", 10001);
                navIntent.putExtra("CAR_DIRECTION", deg);
                sendBroadcast(navIntent);
            }
            sLastGpsStatus = String.format("%d° (%s) | %.0f km/h", deg, sectorName(sector), TELEMETRY.gpsSpeedKmh);
        }
    }

    private static int toSector(int i) {
        if (i <= 25 || i > 340) return 0;
        if (i <= 70) return 1;
        if (i <= 110) return 2;
        if (i <= 150) return 3;
        if (i <= 200) return 4;
        if (i <= 240) return 5;
        return (i <= 290) ? 6 : 7;
    }

    private static String sectorName(int s) {
        switch (s) {
            case 0: return "N";
            case 1: return "NE";
            case 2: return "E";
            case 3: return "SE";
            case 4: return "S";
            case 5: return "SW";
            case 6: return "W";
            default: return "NW";
        }
    }

    @Override public void onStatusChanged(String provider, int status, Bundle extras) {}
    @Override public void onProviderEnabled(String provider) {}
    @Override public void onProviderDisabled(String provider) {}

    // ---- BT HFP & Call Control ----
    private void bindNwdBtService() {
        try {
            Intent i = new Intent("com.bt.ACTION_START_SERVICE");
            i.setClassName("com.bt.bc03", "com.bt.bc03.BTService");
            btBound = bindService(i, btConn, Context.BIND_AUTO_CREATE);
        } catch (Throwable ignored) {}
    }

    private void handleBtBroadcast(String orig, Intent intent) {
        if (orig == null) return;
        if ("com.bt.ACTION_BT_HFP_ESTABLISHED".equals(orig)) {
            hfpConnected = true;
            refreshDeviceInfo();
            logDbAsync("INFO", "BT", "Phone HFP connected: " + deviceName);
            if (store.getContacts().isEmpty()) syncContacts();
            else requestCallLogSync();
        } else if ("com.bt.ACTION_BT_HFP_RELEASE".equals(orig)) {
            hfpConnected = false;
            deviceName = "";
            logDbAsync("INFO", "BT", "Phone HFP disconnected");
            clearCallState();
        } else if ("com.bt.ACTION_BT_CONNECTION_CHANGE".equals(orig)) {
            int ev = intent.getIntExtra("extra_bt_connection_event", -1);
            String dn = intent.getStringExtra("extra_bt_device_name");
            if (ev == 1) {
                hfpConnected = true;
                if (!TextUtils.isEmpty(dn)) deviceName = dn;
                requestCallLogSync();
            } else if (ev == 0) {
                hfpConnected = false;
                clearCallState();
            }
        } else if ("com.bt.ACTION_BT_PIM_SYNC_FINISH".equals(orig)) {
            reloadContactsAsync(false);
        } else if ("com.bt.ACTION_BT_INCOMING_CALL".equals(orig)) {
            callState = STATE_INCOMING;
            phoneAudio = false;
            micMuted = false;
            applyFreshVoipIfRelevant();
            showModalAndSuppressStock();
        } else if ("com.bt.ACTION_BT_INCOMING_NUMBER".equals(orig)) {
            String num = intent.getStringExtra("extra_phone_number");
            String nm = intent.getStringExtra("extra_phone_name");
            if (!TextUtils.isEmpty(num)) callNumber = num;
            if (!TextUtils.isEmpty(nm) && !nm.equals(num)) callName = nm;
            resolveBestCallerIdentity();
            if (callState == STATE_IDLE) callState = STATE_INCOMING;
            showModalAndSuppressStock();
        } else if ("com.bt.ACTION_BT_INCOMING_NAME".equals(orig)) {
            String nm = intent.getStringExtra("extra_phone_name");
            if (!TextUtils.isEmpty(nm)) callName = nm;
            resolveBestCallerIdentity();
            if (callState != STATE_IDLE) showModalAndSuppressStock();
        } else if ("com.bt.ACTION_BT_OUTGOING_CALL".equals(orig)) {
            callState = STATE_OUTGOING;
            callAppSource = "Bluetooth Call";
            sawNonIdleBtState = true;
            showModalAndSuppressStock();
        } else if ("com.bt.ACTION_BT_OUTGOING_NUMBER".equals(orig)) {
            String num = intent.getStringExtra("extra_phone_number");
            String nm = intent.getStringExtra("extra_phone_name");
            if (!TextUtils.isEmpty(num)) callNumber = num;
            if (!TextUtils.isEmpty(nm)) callName = nm;
            resolveBestCallerIdentity();
            if (callState == STATE_IDLE) callState = STATE_OUTGOING;
            showModalAndSuppressStock();
        } else if ("com.bt.ACTION_BT_OUTGOING_NAME".equals(orig)) {
            String nm = intent.getStringExtra("extra_phone_name");
            if (!TextUtils.isEmpty(nm)) callName = nm;
            resolveBestCallerIdentity();
            if (callState != STATE_IDLE) showModalAndSuppressStock();
        } else if ("com.bt.ACTION_BT_BEGIN_CALL_ONLINE".equals(orig)) {
            callState = STATE_ACTIVE;
            sawNonIdleBtState = true;
            applyFreshVoipIfRelevant();
            resolveBestCallerIdentity();
            showModalAndSuppressStock();
        } else if ("com.bt.ACTION_BT_END_CALL".equals(orig)) {
            recordFinishedCall();
            clearCallState();
            scheduleCallLogRefresh();
        } else if ("com.nwd.ACTION_BT_MIC_MUTE_STATE_CHANGE".equals(orig)) {
            micMuted = intent.getIntExtra("extra_bt_mic_mute_state", 0) == 1;
            if (callState != STATE_IDLE) showModalAndSuppressStock();
        } else if ("com.bt.ACTION_SOUND_CHANNEL_CHANGE".equals(orig)) {
            phoneAudio = intent.getIntExtra("extra_sound_channel", 0) == 1;
            if (callState != STATE_IDLE) showModalAndSuppressStock();
        }
        notifyUiChanged();
    }

    private void handleIncomingVoipPush(String appName, String callerName, String number, String state) {
        long now = System.currentTimeMillis();
        if ("END".equalsIgnoreCase(state)) {
            boolean matchesSource = TextUtils.isEmpty(appName)
                    || appName.equalsIgnoreCase(callAppSource)
                    || !"Bluetooth Call".equalsIgnoreCase(callAppSource)
                    || "Phone".equalsIgnoreCase(appName);
            if (callState == STATE_IDLE || matchesSource) {
                if (callState != STATE_IDLE) recordFinishedCall();
                clearCallState();
                scheduleCallLogRefresh();
            }
            voipTs = 0L;
            lastVoipDebug = "VoIP call ended (" + appName + ")";
            notifyUiChanged();
            return;
        }
        voipApp = TextUtils.isEmpty(appName) ? "VoIP" : appName.trim();
        voipCaller = callerName == null ? "" : callerName.trim();
        voipNumber = number == null ? "" : number.trim();
        voipTs = now;
        lastVoipDebug = "Received " + voipApp + ": " + (TextUtils.isEmpty(voipCaller) ? voipNumber : voipCaller);
        if (!lastVoipDebug.equals(lastVoipLogMsg) || (now - lastVoipLogMs) > 20_000L) {
            lastVoipLogMsg = lastVoipDebug;
            lastVoipLogMs = now;
            logDbAsync("INFO", "CALL", lastVoipDebug);
        }

        if (!TextUtils.isEmpty(voipCaller)) callName = voipCaller;
        if (!TextUtils.isEmpty(voipNumber)) callNumber = voipNumber;
        callAppSource = voipApp;
        if (callState == STATE_IDLE) callState = STATE_INCOMING;
        showModalAndSuppressStock();
        notifyUiChanged();
    }

    private void applyFreshVoipIfRelevant() {
        long age = System.currentTimeMillis() - voipTs;
        if (age >= 0 && age <= VOIP_STICKY_MS && !TextUtils.isEmpty(voipCaller)) {
            callAppSource = TextUtils.isEmpty(voipApp) ? "VoIP" : voipApp;
            if (TextUtils.isEmpty(callName) || "10000000".equals(callNumber) || callName.equals(callNumber)) {
                callName = voipCaller;
            }
            if (TextUtils.isEmpty(callNumber) && !TextUtils.isEmpty(voipNumber)) {
                callNumber = voipNumber;
            }
        }
    }

    private void resolveBestCallerIdentity() {
        if ("10000000".equals(callNumber)) {
            applyFreshVoipIfRelevant();
            return;
        }
        if (TextUtils.isEmpty(callName) || callName.equals(callNumber)) {
            String resolved = store.resolveName(callNumber);
            if (!TextUtils.isEmpty(resolved)) callName = resolved;
        }
        applyFreshVoipIfRelevant();
    }

    private void showModalAndSuppressStock() {
        if (callStartedElapsedMs == 0L) callStartedElapsedMs = SystemClock.elapsedRealtime();
        idlePollStreak = 0;
        overlay.showOrUpdate(callState, callName, callNumber, callAppSource, phoneAudio, micMuted);
        refreshOverlayYieldsNow();
        startCallWatchdog();
    }

    private void startCallWatchdog() {
        if (callState == STATE_IDLE || watchdogScheduled) return;
        watchdogScheduled = true;
        handler.postDelayed(callWatchdogTick, 500L);
    }

    private void onCallWatchdogSample(boolean hfp, int btState) {
        if (callState == STATE_IDLE) return;
        hfpConnected = hfp;
        if (!hfp) {
            recordFinishedCall();
            clearCallState();
            notifyUiChanged();
            return;
        }
        long elapsedNow = SystemClock.elapsedRealtime();
        if (btState == STATE_INCOMING || btState == STATE_OUTGOING || btState == STATE_ACTIVE) {
            sawNonIdleBtState = true;
            idlePollStreak = 0;
            if (btState == STATE_ACTIVE && callState != STATE_ACTIVE) {
                callState = STATE_ACTIVE;
                applyFreshVoipIfRelevant();
                resolveBestCallerIdentity();
                showModalAndSuppressStock();
                notifyUiChanged();
                return;
            }
        } else if (btState == STATE_IDLE) {
            boolean isHfpCall = "Bluetooth Call".equalsIgnoreCase(callAppSource)
                    || "Phone".equalsIgnoreCase(callAppSource);
            boolean pastDialGrace = (elapsedNow - lastDialElapsedMs) > 3200L;
            boolean voipExpired = !isHfpCall && (elapsedNow - callStartedElapsedMs) > 50_000L;
            if ((isHfpCall && (sawNonIdleBtState || pastDialGrace))
                    || (!isHfpCall && sawNonIdleBtState)
                    || voipExpired) {
                idlePollStreak++;
                if (idlePollStreak >= 2) {
                    recordFinishedCall();
                    clearCallState();
                    scheduleCallLogRefresh();
                    notifyUiChanged();
                    return;
                }
            }
        }
        if (callState != STATE_IDLE) startCallWatchdog();
    }

    private void recordFinishedCall() {
        if (!TextUtils.isEmpty(callName) || !TextUtils.isEmpty(callNumber)) {
            int type = callState == STATE_OUTGOING ? PhoneStore.TYPE_OUTGOING
                    : (callState == STATE_INCOMING ? PhoneStore.TYPE_MISSED : PhoneStore.TYPE_INCOMING);
            store.addRecent(callName, callNumber, callAppSource, type);
            if (tripDb != null) tripDb.logEvent("INFO", "CALL", callAppSource + ": " + callName + " " + callNumber);
        }
    }

    private void clearCallState() {
        callState = STATE_IDLE;
        callNumber = "";
        callName = "";
        callAppSource = "Bluetooth Call";
        phoneAudio = false;
        micMuted = false;
        callStartedElapsedMs = 0L;
        sawNonIdleBtState = false;
        idlePollStreak = 0;
        watchdogScheduled = false;
        handler.removeCallbacks(callWatchdogTick);
        overlay.hide();
        refreshOverlayYieldsNow();
    }

    private void refreshDeviceInfo() {
        try {
            if (btFeature != null) {
                hfpConnected = btFeature.isConnectHFP();
                BTDevice d = btFeature.getConnectDevice();
                if (d != null && !TextUtils.isEmpty(d.getName())) deviceName = d.getName();
                if (d != null && tripDb != null) tripDb.applyDriverProfileForMac(d.getAddress(), d.getName(), TELEMETRY, this);
            }
        } catch (Throwable ignored) {}
    }

    public void dialNumber(String rawNumber) {
        String clean = PhoneStore.stripNonDialChars(rawNumber);
        if (TextUtils.isEmpty(clean)) return;
        hangupSeq++;
        lastDialElapsedMs = SystemClock.elapsedRealtime();
        callStartedElapsedMs = lastDialElapsedMs;
        sawNonIdleBtState = false;
        idlePollStreak = 0;
        store.setLastDialed(clean);
        callNumber = clean;
        String resolved = store.resolveName(clean);
        callName = resolved != null ? resolved : clean;
        callAppSource = "Bluetooth Call";
        callState = STATE_OUTGOING;
        store.addRecent(callName, clean, "Phone", PhoneStore.TYPE_OUTGOING);
        if (tripDb != null) tripDb.logEvent("INFO", "CALL", "Dialing " + callName + " (" + clean + ")");
        showModalAndSuppressStock();
        try {
            if (btFeature != null) btFeature.dial(clean);
        } catch (Throwable ignored) {}
        notifyUiChanged();
    }

    public void answerCall() {
        try { if (btFeature != null) btFeature.answerCall(); } catch (Throwable ignored) {}
        callState = STATE_ACTIVE;
        sawNonIdleBtState = true;
        showModalAndSuppressStock();
        notifyUiChanged();
    }

    public void hangupCall() {
        final long seq = ++hangupSeq;
        final boolean quickHangup = (SystemClock.elapsedRealtime() - lastDialElapsedMs) < 4000L;
        recordFinishedCall();
        clearCallState();
        notifyUiChanged();

        if (voipServer != null) {
            voipServer.sendControlToPhone("hangup_call");
        }
        contactIoExec.execute(new Runnable() {
            @Override public void run() {
                int[] delaysMs = quickHangup ? new int[]{0, 300, 450, 650, 900} : new int[]{0, 350, 650};
                boolean sawActiveOrOutgoing = false;
                for (int i = 0; i < delaysMs.length; i++) {
                    if (hangupSeq != seq) break;
                    if (delaysMs[i] > 0) {
                        try { Thread.sleep(delaysMs[i]); } catch (InterruptedException ie) { break; }
                    }
                    if (hangupSeq != seq) break;
                    try { sendBroadcast(new Intent("com.nwd.BluetoothEndCall")); } catch (Throwable ignored) {}
                    try {
                        if (btFeature != null && btFeature.isAlive()) {
                            int stBefore = btFeature.getCallState();
                            if (stBefore != STATE_IDLE) sawActiveOrOutgoing = true;
                            btFeature.cancelCall();
                            int stAfter = btFeature.getCallState();
                            long sinceDial = SystemClock.elapsedRealtime() - lastDialElapsedMs;
                            if (stAfter == STATE_IDLE && (!quickHangup || sawActiveOrOutgoing || sinceDial >= 2400L)) {
                                break;
                            }
                        }
                    } catch (Throwable ignored) {}
                }
                handler.post(new Runnable() {
                    @Override public void run() { scheduleCallLogRefresh(); }
                });
            }
        });
    }

    private void scheduleCallLogRefresh() {
        handler.postDelayed(new Runnable() {
            @Override public void run() { requestCallLogSync(); }
        }, 1800L);
    }

    public void requestCallLogSync() {
        lastCallLogSyncMs = SystemClock.elapsedRealtime();
        try {
            if (btFeature != null && btFeature.isAlive() && hfpConnected) {
                btFeature.getCallLogCB();
            }
        } catch (Throwable ignored) {}
        if (voipServer != null) {
            voipServer.sendControlToPhone("sync_calllog");
        }
    }

    public void syncRecentsIfStale() {
        if ((SystemClock.elapsedRealtime() - lastCallLogSyncMs) > 15_000L) {
            requestCallLogSync();
        }
    }

    public int mergePhoneRecents(org.json.JSONArray arr) {
        if (store == null || arr == null) return 0;
        int n = store.mergeSyncedRecents(arr);
        if (n > 0) notifyUiChanged();
        return n;
    }

    public void toggleMute() {
        micMuted = !micMuted;
        try { if (btFeature != null) btFeature.setMute(micMuted); } catch (Throwable ignored) {}
        if (callState != STATE_IDLE) overlay.showOrUpdate(callState, callName, callNumber, callAppSource, phoneAudio, micMuted);
        notifyUiChanged();
    }

    public void toggleAudioChannel() {
        phoneAudio = !phoneAudio;
        try { if (btFeature != null) btFeature.changeSoundChannel(); } catch (Throwable ignored) {}
        if (callState != STATE_IDLE) overlay.showOrUpdate(callState, callName, callNumber, callAppSource, phoneAudio, micMuted);
        notifyUiChanged();
    }

    public void sendDtmf(char digit) {
        try { if (btFeature != null) btFeature.sendDTMF(digit); } catch (Throwable ignored) {}
    }

    /** Reloads phonebook providers off the main Looper to prevent ANR stalls during boot or PBAP sync. */
    private void reloadContactsAsync(final boolean syncBtOnEmpty) {
        if (store == null) return;
        contactIoExec.execute(new Runnable() {
            @Override
            public void run() {
                final int count = store.reloadFromProviders();
                handler.post(new Runnable() {
                    @Override
                    public void run() {
                        if (syncBtOnEmpty && count == 0 && hfpConnected) {
                            requestBtPhonebookSync();
                        }
                        notifyUiChanged();
                    }
                });
            }
        });
    }

    private void requestBtPhonebookSync() {
        try {
            if (btFeature != null) {
                btFeature.loadContactFromPhone();
                btFeature.getContactCB();
                btFeature.getCallLogCB();
            }
        } catch (Throwable ignored) {}
    }

    public void syncContacts() {
        reloadContactsAsync(false);
        requestBtPhonebookSync();
        notifyUiChanged();
    }

    public void previewMessengerIncomingCall() {
        handleIncomingVoipPush("Messenger", "Amir Kovačević", "", "RINGING");
    }

    public void previewNotificationBubble() {
        if (notifBubbles != null) {
            notifBubbles.onPhoneNotification("com.whatsapp", "WhatsApp", "Emir", "Stizes li za 10 min?", System.currentTimeMillis());
        }
    }

    public void pushPhoneNotifFromHttp(final String pkg, final String appName, final String title,
                                       final String text, final long timeMs) {
        handler.post(new Runnable() {
            @Override public void run() {
                if (notifBubbles != null) notifBubbles.onPhoneNotification(pkg, appName, title, text, timeMs);
                logDbAsync("INFO", "NOTIF", "[" + appName + "] " + title);
            }
        });
    }

    public void pushVoipFromHttp(final String appName, final String callerName,
                                 final String number, final String state) {
        handler.post(new Runnable() {
            @Override public void run() {
                handleIncomingVoipPush(appName, callerName, number, state);
            }
        });
    }

    public PhoneStore getStore() { return store; }
    public TripDatabase getTripDb() { return tripDb; }
    public ObdMonitor getObdMonitor() { return obdMonitor; }
    public RemoteRelayClient getRemoteRelay() { return remoteRelay; }
    public NotificationBubbleController getNotifBubbles() { return notifBubbles; }
    public HudOverlayController getHudOverlay() { return hudOverlay; }
    public CurbCamOverlayController getCurbOverlay() { return curbOverlay; }
    public SmartDockOverlayController getSmartDock() { return smartDock; }
    public OemVehiclePopupController getOemPopups() { return oemPopups; }
    public IgnitionLockOverlayController getIgnitionLock() { return ignitionLock; }
    public TtsAnnouncer getTtsAnnouncer() { return ttsAnnouncer; }
    public boolean isHfpConnected() { return hfpConnected; }
    public String getDeviceName() { return deviceName; }
    public int getCallState() { return callState; }
    public String getLastVoipDebug() { return lastVoipDebug; }
    public List<PhoneStore.ContactItem> getContacts() { return store.getContacts(); }

    private void logDbAsync(final String level, final String cat, final String msg) {
        final TripDatabase db = tripDb;
        if (db == null) return;
        try {
            if (!telemetryExec.isShutdown()) {
                telemetryExec.execute(new Runnable() {
                    @Override public void run() { db.logEvent(level, cat, msg); }
                });
            }
        } catch (Throwable ignored) {}
    }
    private void notifyUiChanged() {
        sendBroadcast(new Intent(ACTION_UI_STATE_CHANGED).setPackage(getPackageName()));
    }
}
