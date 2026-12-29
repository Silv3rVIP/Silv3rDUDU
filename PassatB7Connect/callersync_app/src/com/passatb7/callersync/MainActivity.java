package com.passatb7.callersync;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.text.InputType;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.MenuItem;
import android.view.View;
import android.webkit.WebView;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.PopupMenu;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.Toast;
import com.passatb7.shared.FuelCalcBinder;
import com.passatb7.shared.SharedFuelStationFinder;
import java.io.File;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * VW Passat B7 (2.0 TDI 130kW DSG) - Phone Assistant
 * Primary 3-Screen Architecture:
 *   0: Primary Drive View (Live Telemetry & Gauges only)
 *   1: Vehicle Health & Diagnostics (DTCs, Live UDS Streams, DPF Detail)
 *   2: Service & Expense Logs (Fuel Fill-Ups, Oil/Filter Service, Notes & Garage)
 * Secondary Views (Top Bar / Header Menu / Widget):
 *   3: Map & Trips, 4: 360 Cam, 5: Sync & Settings
 */
public class MainActivity extends Activity {
    private static final int BG_PAGE = CompanionUi.BG_PAGE;
    private static final int BG_CARD = CompanionUi.BG_CARD;
    private static final int BG_CARD_ALT = CompanionUi.BG_CARD_ALT;
    private static final int STROKE_CARD = CompanionUi.STROKE_SUBTLE;
    private static final int ACCENT_BLUE = CompanionUi.ACCENT_BLUE;
    private static final int ACCENT_CYAN = CompanionUi.ACCENT_CYAN;
    private static final int ACCENT_GREEN = CompanionUi.ACCENT_GREEN;
    private static final int ACCENT_AMBER = CompanionUi.ACCENT_AMBER;
    private static final int ACCENT_RED = CompanionUi.ACCENT_RED;
    private static final int TEXT_MUTED = CompanionUi.TEXT_SECONDARY;

    private static final int TAB_DRIVE = 0;
    private static final int TAB_DIAGNOSTICS = 1;
    private static final int TAB_SERVICE = 2;
    private static final int TAB_MAP = 3;
    private static final int TAB_CAM = 4;
    private static final int TAB_SYNC = 5;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private int currentTab = TAB_DRIVE;
    private boolean polling = true;
    private String activeCamView = "quad";

    private TextView tvHeaderConn, tvHeaderVolt;
    private Button btnHeaderSettings;
    private View[] tabPages = new View[6];
    private LinearLayout[] bottomNavItems = new LinearLayout[4];
    private LinearLayout mapCamSegMap, mapCamSegCam;

    // Screen 1: Car Home (Hero Overview + Live Cockpit Gauges)
    private LinearLayout driveOverviewBox, driveGaugesBox;
    private LinearLayout driveSegBar;
    private ImageView ivHeroCar;
    private TextView tvHeroStatus, tvHeroOdo, tvHeroRange, tvHeroDoors, tvHeroClimate;
    private SpeedGaugeView speedGauge;
    private TextView tvNowPlaying;
    private TextView tvDriveRpmVal, tvDriveRpmSub;
    private TextView tvDriveDsgVal, tvDriveDsgSub;
    private TextView tvDriveEgtVal, tvDriveEgtSub;
    private TextView tvDriveDpfVal, tvDriveDpfSub;
    private TextView tvCoolantCard, tvLiveFuel, tvTripKm, tvVoltCard;

    // Segmented sub-containers for Health & Garage tabs
    private LinearLayout diagSecFaults, diagSecUds, diagSecPower;
    private LinearLayout garageSecLog, garageSecHist, garageSecCar;
    private LinearLayout garageSegBar;

    // Screen 2: Vehicle Health & Diagnostics
    private OscilloscopeView diagScopeView;
    private TextView tvDtcDetails, tvDpfDetails, tvObdDetails;
    private TextView tvUdsBoostCard, tvUdsRailCard, tvUdsEgtBankCard, tvUdsDsgCard;
    private TextView tvOilRailCard, tvTurboInjCard, tvDpfSummary, tvDriveIdleCard, tvTdiCoachCard, tvPerfCard;

    // Screen 3: Service & Expense Logs (Inline Forms + Garage)
    private Button btnFormFuelTab, btnFormServiceTab;
    private int activeServiceForm = 1; // 0=collapsed, 1=fuel, 2=service/notes
    private LinearLayout inlineFuelFormBox, inlineServiceFormBox;
    private EditText etInlineFuelOdo, etInlineFuelLit, etInlineFuelPrice, etInlineFuelTot, etInlineFuelStation;
    private TextView tvInlineFuelCalc, tvInlineFuelStationHint;
    private LinearLayout inlineFuelStationsRow;
    private FuelCalcBinder inlineFuelCalcBinder;
    private CheckBox cbInlineFuelFull;
    private EditText pendingStationTarget = null;
    private TextView pendingStationHintTarget = null;
    private LinearLayout pendingStationChipsTarget = null;
    private JSONArray pendingStationRefsHistory = null;
    private Spinner spInlineSvcCat;
    private EditText etInlineSvcDate, etInlineSvcTitle, etInlineSvcCost, etInlineSvcOdo, etInlineSvcDue, etInlineSvcNotes;
    private String inlineReceiptPath = "";
    private TextView tvInlineReceiptLbl;
    private boolean receiptPickerForInline = false;

    private static final int REQ_RECEIPT_PHOTO = 301;
    private static final int REQ_BACKUP_RESTORE = 302;
    private static final int REQ_HISTORY_IMPORT = 303;
    private static final int REQ_CAR_PHOTO_UPLOAD = 304;
    private static final int REQ_CAR_3D_MODEL = 305;
    private static final int REQ_PERM_FUEL_LOC = 4812;

    private String pendingReceiptPath = "";
    private TextView tvPendingReceiptLbl;
    private OscilloscopeView liveScopeView;
    private String curSym = "KM";
    private double curFuelPrice = 2.45;
    private double curFuelCal = 1.00;
    private boolean curGalaOn = true;
    private int curSpeedLimKmh = 0;
    private int curNavMixLvl = 8;
    private boolean lastDockState = true;
    private LinearLayout tileSilv3rDrive;
    private boolean lastHudState = false, lastTtsState = true;
    private Button btnHudToggle, btnTtsToggle, btnCamToggle, btnCamSentry;
    private TextView tvFuelCalBanner;
    private double lastSuggestedFuelCal = 1.0;

    // Map & Trips
    private WebView mapWeb;
    private TextView tvMapCoords, tvReplayHud, tvMapScopeTitle;
    private TextView tvMapKpiDist, tvMapKpiFuel, tvMapKpiTime, tvMapKpiSpend;
    private DrivingCalendarView drivingCalendar;
    private LinearLayout replayBar;
    private boolean otaCheckedThisRun = false;
    private Button btnPlayPause, btnPlaySpeed, btnClearDayFilter;
    private SeekBar seekReplay;
    private int replayMult = 2;
    private boolean userSeeking = false;
    private JSONObject activeLoadedTrip;
    private String activeCalDayKey = null;
    private long dayLoadSeq = 0L;
    private double lastParkedLat = 0.0, lastParkedLon = 0.0, lastCarLat = 0.0, lastCarLon = 0.0;

    // 360 Cam
    private MjpegStreamView mjpegView;
    private TextView tvCamStatus, tvRtspUrl, tvLastParkMeta;
    private ImageView ivLastParkSnap;
    private LinearLayout dvrListContainer;

    // Garage (Fuel, Tracking Totals, History & 3D Showroom)
    private TextView tvGarAvgL100, tvGarCost100, tvGarFuelTot, tvGarSvcTot, tvGarOdo, tvGarNextSvc;
    private TextView tvGarTrackDist, tvGarTrackTime, tvGarTrackFuel, tvGarTrackEcon;
    private TextView tvVehicleProfileCard, tvCarGalleryStatus, tvTiresDocsCard;
    private Button btnValetToggle;
    private WebView car3dWeb;
    private FuelChartView fuelChart;
    private LinearLayout garageListContainer, carPhotosRow, syncLogsContainer;
    private double latestOdometerKm = 0.0;
    private int lastDoorMask = -1;
    private String pendingPhotoSlot = "custom";
    private final java.util.Set<String> expandedGroups = new java.util.HashSet<>();
    private JSONArray lastTripsArr = new JSONArray();
    private JSONObject lastGarageObj = null;

    // Sync & Bubbles & 4G Cloud Relay & Firebase Cloud
    private EditText etHostIp, etRelayKey, etRelayBroker;
    private Button btnTransportMode, btnNotifFwd, btnSentryToggle;
    private TextView tvSyncStatus, tvSyncedLogs, tvRelayStatus, tvFirebaseStatus;
    private PhoneCacheDb cacheDb;
    private volatile boolean wasConnected = false;
    private volatile boolean syncingNow = false;
    private volatile long lastSyncTryMs = 0L;
    private volatile long lastAutoDiscoverMs = 0L;
    private volatile long lastCloudLiveFetchMs = 0L;
    private volatile long lastTripsPullMs = 0L;
    private volatile long lastGaragePullMs = 0L;
    private volatile long lastWidgetRefreshMs = 0L;
    private final java.util.concurrent.atomic.AtomicBoolean liveFetchInFlight = new java.util.concurrent.atomic.AtomicBoolean(false);
    private final java.util.concurrent.ExecutorService ioPool = java.util.concurrent.Executors.newFixedThreadPool(4, new java.util.concurrent.ThreadFactory() {
        @Override public Thread newThread(Runnable r) {
            Thread t = new Thread(r, "Pb7PhoneIo");
            t.setDaemon(true);
            return t;
        }
    });
    private WebView activePrintWeb;

    private final SimpleDateFormat dfShort = new SimpleDateFormat("dd MMM HH:mm", Locale.getDefault());
    private final SimpleDateFormat dfDate = new SimpleDateFormat("dd MMM yyyy", Locale.getDefault());

    private final Runnable pollTask = new Runnable() {
        @Override
        public void run() {
            if (!polling) return;
            fetchLiveAsync();
            long delay = AssistantApiClient.sUsingBluetooth ? 1500L : ((currentTab <= TAB_DIAGNOSTICS || currentTab == TAB_MAP) ? 1000L : 2500L);
            handler.postDelayed(this, delay);
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        FirebaseCloudClient.installCrashHandler(this, "phone", com.passatb7.BuildStamp.BUILD_DATE);
        CloudAlertJobService.schedule(this);
        cacheDb = PhoneCacheDb.get(this);
        double cachedFp = parseD(cacheDb.getMeta("last_fuel_price", ""), 0.0);
        if (cachedFp > 0.2) curFuelPrice = cachedFp;
        buildShellUi();
        autoDetectHeadunitBt();
        requestEssentialPhonePermissions();
        restoreCachedOfflineState();
        initRelayClient();
        if (FirebaseCloudClient.isSignedIn(this)) {
            triggerAutoSync(AssistantApiClient.getEffectiveHost(this), false);
        }
        if (!handleShareNavIntent(getIntent())) {
            int initTab = getIntent() != null ? getIntent().getIntExtra("extra_tab", TAB_DRIVE) : TAB_DRIVE;
            switchTab(Math.max(0, Math.min(TAB_SYNC, initTab)));
        }
        handler.postDelayed(new Runnable() {
            @Override public void run() { maybeCheckOtaOnStart(); }
        }, 2500L);
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        if (!handleShareNavIntent(intent) && intent != null && intent.hasExtra("extra_tab")) {
            switchTab(Math.max(0, Math.min(TAB_SYNC, intent.getIntExtra("extra_tab", TAB_DRIVE))));
        }
    }

    private void runBg(Runnable r) {
        if (r == null || ioPool.isShutdown()) return;
        try { ioPool.execute(r); } catch (Throwable ignored) {}
    }

    private void postUiSafe(final Runnable r) {
        if (r == null || isFinishing() || isDestroyed()) return;
        handler.post(new Runnable() {
            @Override public void run() {
                if (!isFinishing() && !isDestroyed()) r.run();
            }
        });
    }

    private static double[] extractCoordsFromText(String text) {
        if (TextUtils.isEmpty(text)) return null;
        String decoded = text;
        try { decoded = java.net.URLDecoder.decode(text, "UTF-8"); } catch (Throwable ignored) {}
        java.util.regex.Matcher m3d = java.util.regex.Pattern
                .compile("!3d([-+]?\\d{1,2}\\.\\d{4,})!4d([-+]?\\d{1,3}\\.\\d{4,})")
                .matcher(decoded);
        if (m3d.find()) {
            try {
                return new double[]{ Double.parseDouble(m3d.group(1)), Double.parseDouble(m3d.group(2)) };
            } catch (Throwable ignored) {}
        }
        java.util.regex.Matcher mPair = java.util.regex.Pattern
                .compile("(?:@|q=|query=|ll=|center=|^|[,\\s(])([-+]?\\d{1,2}\\.\\d{4,})[,\\s]+([-+]?\\d{1,3}\\.\\d{4,})")
                .matcher(decoded);
        if (mPair.find()) {
            try {
                double la = Double.parseDouble(mPair.group(1));
                double lo = Double.parseDouble(mPair.group(2));
                if (Math.abs(la) <= 90.0 && Math.abs(lo) <= 180.0) return new double[]{ la, lo };
            } catch (Throwable ignored) {}
        }
        return null;
    }

    private static String expandMapsShortUrl(String urlStr) {
        String cur = urlStr;
        for (int hop = 0; hop < 4; hop++) {
            java.net.HttpURLConnection conn = null;
            try {
                conn = (java.net.HttpURLConnection) new java.net.URL(cur).openConnection();
                conn.setInstanceFollowRedirects(false);
                conn.setConnectTimeout(3000);
                conn.setReadTimeout(3000);
                conn.setRequestProperty("User-Agent", "Mozilla/5.0");
                int code = conn.getResponseCode();
                if (code == 301 || code == 302 || code == 303 || code == 307 || code == 308) {
                    String loc = conn.getHeaderField("Location");
                    if (TextUtils.isEmpty(loc)) break;
                    cur = new java.net.URL(new java.net.URL(cur), loc).toString();
                    if (extractCoordsFromText(cur) != null) return cur;
                    continue;
                }
                break;
            } catch (Throwable ignored) {
                break;
            } finally {
                if (conn != null) conn.disconnect();
            }
        }
        return cur;
    }

    private boolean handleShareNavIntent(Intent i) {
        if (i == null) return false;
        String act = i.getAction();
        String raw = "";
        if (Intent.ACTION_SEND.equals(act)) {
            raw = i.getStringExtra(Intent.EXTRA_TEXT);
        } else if (Intent.ACTION_VIEW.equals(act) && i.getData() != null) {
            raw = i.getData().toString();
        }
        if (TextUtils.isEmpty(raw)) return false;

        final String fRaw = raw.trim();
        final String host = AssistantApiClient.getEffectiveHost(this);
        Toast.makeText(this, "Pushing navigation destination to Passat B7...", Toast.LENGTH_SHORT).show();
        runBg(new Runnable() {
            @Override public void run() {
                try {
                    double lat = 0.0, lon = 0.0;
                    double[] direct = extractCoordsFromText(fRaw);
                    if (direct != null) {
                        lat = direct[0];
                        lon = direct[1];
                    }
                    String expandedUrl = "";
                    java.util.regex.Matcher urlM = java.util.regex.Pattern
                            .compile("(https?://[^\\s]+)")
                            .matcher(fRaw);
                    if ((lat == 0.0 && lon == 0.0) && urlM.find()) {
                        expandedUrl = expandMapsShortUrl(urlM.group(1));
                        double[] fromUrl = extractCoordsFromText(expandedUrl);
                        if (fromUrl != null) {
                            lat = fromUrl[0];
                            lon = fromUrl[1];
                        }
                    }
                    String cleanLabel = fRaw.replaceAll("https?://[^\\s]+", " ").replaceAll("\\s+", " ").trim();
                    if (cleanLabel.isEmpty() && !expandedUrl.isEmpty()) {
                        java.util.regex.Matcher placeM = java.util.regex.Pattern
                                .compile("/place/([^/@?]+)")
                                .matcher(expandedUrl);
                        if (placeM.find()) {
                            try {
                                cleanLabel = java.net.URLDecoder.decode(placeM.group(1).replace('+', ' '), "UTF-8").trim();
                            } catch (Throwable ignored) {}
                        }
                    }
                    if (cleanLabel.isEmpty()) cleanLabel = (lat != 0.0 || lon != 0.0) ? "Shared Pin" : fRaw;
                    if (cleanLabel.length() > 140) cleanLabel = cleanLabel.substring(0, 140);

                    JSONObject p = new JSONObject();
                    p.put("lat", lat);
                    p.put("lon", lon);
                    p.put("label", cleanLabel);
                    final JSONObject res = AssistantApiClient.postJson(MainActivity.this, host, "/api/nav/push", p);
                    boolean ok = res != null && res.optBoolean("ok");
                    if (!ok && FirebaseCloudClient.isSignedIn(MainActivity.this)) {
                        ok = enqueueCloudCommandSync("NAV_PUSH", lat, lon, cleanLabel);
                    }
                    final boolean finalOk = ok;
                    postUiSafe(new Runnable() {
                        @Override public void run() {
                            Toast.makeText(MainActivity.this,
                                    finalOk ? "Navigation pushed to Passat B7!" : "Failed to push destination (offline)",
                                    Toast.LENGTH_LONG).show();
                        }
                    });
                } catch (Throwable ignored) {}
            }
        });
        switchTab(TAB_MAP);
        return true;
    }

    private void initRelayClient() {
        RemoteRelayClient.getInstance().setEventListener(new RemoteRelayClient.EventListener() {
            @Override
            public void onLivePush(final JSONObject liveData) {
                handler.post(new Runnable() {
                    @Override public void run() {
                        if (AssistantApiClient.sUsingRelay || !wasConnected) {
                            AssistantApiClient.sUsingBluetooth = false;
                            AssistantApiClient.sUsingRelay = true;
                            AssistantApiClient.sLastTransport = "4G Cloud Relay (E2E)";
                            applyLiveData("relay", liveData, false);
                        }
                        if (currentTab == TAB_SYNC) refreshSyncStatus();
                    }
                });
            }

            @Override
            public void onSentryAlert(final String kind, final String msg, final JSONObject alertObj) {
                handler.post(new Runnable() {
                    @Override public void run() {
                        if (RemoteRelayClient.isSentryEnabled(MainActivity.this)) {
                            fireSentryNotification(kind, msg);
                        }
                        Toast.makeText(MainActivity.this, "Passat B7 Sentry: " + msg, Toast.LENGTH_LONG).show();
                    }
                });
            }

            @Override
            public void onParkSnap(final long ts, double lat, double lon, final byte[] jpg) {
                handler.post(new Runnable() {
                    @Override public void run() {
                        refreshLastParkSnapPreview();
                        Toast.makeText(MainActivity.this, "Received Last-Park 360° photo!", Toast.LENGTH_SHORT).show();
                    }
                });
            }
        });
        RemoteRelayClient.getInstance().ensureStarted(this);
        refreshLastParkSnapPreview();
    }

    private void fireSentryNotification(String kind, String msg) {
        try {
            if (Build.VERSION.SDK_INT >= 33
                    && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                return;
            }
            NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm == null || !nm.areNotificationsEnabled()) return;
            String ch = "passatb7_sentry";
            if (Build.VERSION.SDK_INT >= 26) {
                NotificationChannel nc = new NotificationChannel(ch, "Passat B7 Park Guard Alerts", NotificationManager.IMPORTANCE_HIGH);
                nm.createNotificationChannel(nc);
            }
            android.app.PendingIntent pi = android.app.PendingIntent.getActivity(
                    this, 48121, new Intent(this, MainActivity.class),
                    android.app.PendingIntent.FLAG_UPDATE_CURRENT | android.app.PendingIntent.FLAG_IMMUTABLE);
            Notification.Builder b = Build.VERSION.SDK_INT >= 26
                    ? new Notification.Builder(this, ch)
                    : new Notification.Builder(this);
            b.setSmallIcon(android.R.drawable.ic_dialog_alert)
                    .setContentTitle("Passat B7 Park Guard (" + kind + ")")
                    .setContentText(msg)
                    .setContentIntent(pi)
                    .setAutoCancel(true);
            nm.notify((int) (System.currentTimeMillis() & 0x7FFF), b.build());
        } catch (Throwable ignored) {}
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == 101 && grantResults != null && grantResults.length > 0
                && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
            pickHeadunitBtDevice();
        } else if (requestCode == REQ_PERM_FUEL_LOC && grantResults != null && grantResults.length > 0
                && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
            if (pendingStationTarget != null) {
                lookupStationsInto(pendingStationTarget, pendingStationHintTarget, pendingStationChipsTarget,
                        pendingStationRefsHistory, false, true);
            }
        }
    }

    private void requestEssentialPhonePermissions() {
        List<String> req = new ArrayList<>();
        if (Build.VERSION.SDK_INT >= 33
                && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            req.add(Manifest.permission.POST_NOTIFICATIONS);
        }
        if (checkSelfPermission(Manifest.permission.READ_CALL_LOG) != PackageManager.PERMISSION_GRANTED) {
            req.add(Manifest.permission.READ_CALL_LOG);
        }
        if (Build.VERSION.SDK_INT >= 28
                && checkSelfPermission(Manifest.permission.ANSWER_PHONE_CALLS) != PackageManager.PERMISSION_GRANTED) {
            req.add(Manifest.permission.ANSWER_PHONE_CALLS);
        }
        if (!req.isEmpty()) {
            try { requestPermissions(req.toArray(new String[0]), 4811); } catch (Throwable ignored) {}
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        polling = true;
        if (mapWeb != null) { try { mapWeb.onResume(); } catch (Throwable ignored) {} }
        if (car3dWeb != null) { try { car3dWeb.onResume(); } catch (Throwable ignored) {} }
        RemoteRelayClient.getInstance().ensureStarted(this);
        CallLogSyncHelper.syncNowAsync(this, false);
        refreshSyncStatus();
        handler.removeCallbacks(pollTask);
        handler.post(pollTask);
        if (currentTab == TAB_MAP) refreshTripsAsync();
        if (currentTab == TAB_SERVICE) refreshGarageAsync();
    }

    @Override
    protected void onPause() {
        polling = false;
        handler.removeCallbacks(pollTask);
        if (mjpegView != null) mjpegView.stopStream();
        if (mapWeb != null) { try { mapWeb.onPause(); } catch (Throwable ignored) {} }
        if (car3dWeb != null) { try { car3dWeb.onPause(); } catch (Throwable ignored) {} }
        super.onPause();
    }

    private static void destroyWebViewSafe(WebView wv, String jsInterfaceName) {
        if (wv == null) return;
        try {
            if (jsInterfaceName != null) wv.removeJavascriptInterface(jsInterfaceName);
            android.view.ViewParent vp = wv.getParent();
            if (vp instanceof android.view.ViewGroup) ((android.view.ViewGroup) vp).removeView(wv);
            wv.stopLoading();
            wv.onPause();
            wv.destroy();
        } catch (Throwable ignored) {}
    }

    @Override
    protected void onDestroy() {
        polling = false;
        RemoteRelayClient.getInstance().setEventListener(null);
        handler.removeCallbacksAndMessages(null);
        ioPool.shutdownNow();
        destroyWebViewSafe(mapWeb, "AndroidReplay");
        mapWeb = null;
        destroyWebViewSafe(car3dWeb, null);
        car3dWeb = null;
        destroyWebViewSafe(activePrintWeb, null);
        activePrintWeb = null;
        super.onDestroy();
    }

    private void buildShellUi() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(BG_PAGE);

        // Minimal OEM Header: Brand + Status Pills + Settings Gear + Overflow
        LinearLayout top = new LinearLayout(this);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.CENTER_VERTICAL);
        top.setBackgroundColor(CompanionUi.BG_BAR);
        top.setPadding(dp(14), dp(12), dp(12), dp(10));

        LinearLayout titleCol = new LinearLayout(this);
        titleCol.setOrientation(LinearLayout.VERTICAL);
        TextView tvBrand = new TextView(this);
        tvBrand.setText("SILV3RDRIVE · 2.0 TDI DSG");
        tvBrand.setTextColor(ACCENT_CYAN);
        tvBrand.setTextSize(10);
        tvBrand.setSingleLine(true);
        tvBrand.setEllipsize(TextUtils.TruncateAt.END);
        tvBrand.setTypeface(Typeface.DEFAULT_BOLD);
        titleCol.addView(tvBrand);

        TextView tvTitle = new TextView(this);
        tvTitle.setText("VW Passat B7");
        tvTitle.setTextColor(0xFFF8FAFC);
        tvTitle.setTextSize(18);
        tvTitle.setSingleLine(true);
        tvTitle.setEllipsize(TextUtils.TruncateAt.END);
        tvTitle.setTypeface(Typeface.DEFAULT_BOLD);
        titleCol.addView(tvTitle);
        top.addView(titleCol, new LinearLayout.LayoutParams(0, -2, 1f));

        tvHeaderVolt = pill("-- V", 0xFF121C2D, 0xFFE2E8F0);
        tvHeaderVolt.setSingleLine(true);
        LinearLayout.LayoutParams vlp = new LinearLayout.LayoutParams(-2, -2);
        vlp.rightMargin = dp(6);
        top.addView(tvHeaderVolt, vlp);

        tvHeaderConn = pill("OFFLINE", 0xFF121C2D, 0xFF94A3B8);
        tvHeaderConn.setSingleLine(true);
        tvHeaderConn.setMaxWidth(dp(106));
        tvHeaderConn.setEllipsize(TextUtils.TruncateAt.END);
        tvHeaderConn.setClickable(true);
        tvHeaderConn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                lastAutoDiscoverMs = 0L;
                Toast.makeText(MainActivity.this, "Reconnecting & syncing car...", Toast.LENGTH_SHORT).show();
                fetchLiveAsync();
                triggerAutoSync(AssistantApiClient.getEffectiveHost(MainActivity.this), true);
            }
        });
        tvHeaderConn.setOnLongClickListener(new View.OnLongClickListener() {
            @Override public boolean onLongClick(View v) {
                int next = (AssistantApiClient.getTransportMode(MainActivity.this) + 1) % 3;
                AssistantApiClient.setTransportMode(MainActivity.this, next);
                String lbl = next == AssistantApiClient.MODE_BT_ONLY ? "Bluetooth Only"
                        : (next == AssistantApiClient.MODE_REMOTE_RELAY ? "Remote 4G Relay" : "Auto (Wi-Fi → BT → 4G)");
                Toast.makeText(MainActivity.this, "Transport: " + lbl, Toast.LENGTH_SHORT).show();
                refreshSyncStatus();
                fetchLiveAsync();
                return true;
            }
        });
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(-2, -2);
        clp.rightMargin = dp(6);
        top.addView(tvHeaderConn, clp);

        btnHeaderSettings = chipBtn("\u2699", 0xFF121C2D, new View.OnClickListener() {
            @Override public void onClick(View v) {
                switchTab(currentTab == TAB_SYNC ? TAB_DRIVE : TAB_SYNC);
            }
        });
        btnHeaderSettings.setTextSize(16);
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(dp(36), dp(36));
        slp.rightMargin = dp(6);
        top.addView(btnHeaderSettings, slp);

        Button btnHeaderMenu = chipBtn("\u22EE", 0xFF121C2D, new View.OnClickListener() {
            @Override public void onClick(View v) { showHeaderMenu(v); }
        });
        btnHeaderMenu.setTextSize(17);
        top.addView(btnHeaderMenu, new LinearLayout.LayoutParams(dp(36), dp(36)));
        root.addView(top);

        View topHairline = new View(this);
        topHairline.setBackgroundColor(CompanionUi.STROKE_SUBTLE);
        root.addView(topHairline, new LinearLayout.LayoutParams(-1, 1));

        FrameLayout contentFrame = new FrameLayout(this);
        tabPages[TAB_DRIVE] = buildDriveTab();
        tabPages[TAB_DIAGNOSTICS] = buildDiagnosticsTab();
        tabPages[TAB_SERVICE] = buildServiceLogsTab();
        tabPages[TAB_MAP] = buildMapTripsTab();
        tabPages[TAB_CAM] = buildCameraTab();
        tabPages[TAB_SYNC] = buildSyncTab();
        for (View v : tabPages) {
            v.setVisibility(View.GONE);
            contentFrame.addView(v, new FrameLayout.LayoutParams(-1, -1));
        }
        root.addView(contentFrame, new LinearLayout.LayoutParams(-1, 0, 1f));

        View botHairline = new View(this);
        botHairline.setBackgroundColor(CompanionUi.STROKE_SUBTLE);
        root.addView(botHairline, new LinearLayout.LayoutParams(-1, 1));

        // Unified 4-Tab Modern Bottom Navigation Bar (Car · Trips · Health · Garage)
        LinearLayout nav = new LinearLayout(this);
        nav.setOrientation(LinearLayout.HORIZONTAL);
        nav.setBackgroundColor(CompanionUi.BG_BAR);
        nav.setPadding(dp(8), dp(6), dp(8), dp(8));
        String[][] navDefs = {
                {"\uD83D\uDE97", "Car"},
                {"\uD83D\uDDFA", "Trips"},
                {"\uD83E\uDE7A", "Health"},
                {"\uD83D\uDD27", "Garage"}
        };
        final int[] navTargets = {TAB_DRIVE, TAB_MAP, TAB_DIAGNOSTICS, TAB_SERVICE};
        for (int i = 0; i < 4; i++) {
            final int target = navTargets[i];
            LinearLayout item = CompanionUi.makeBottomNavItem(this, navDefs[i][0], navDefs[i][1], new View.OnClickListener() {
                @Override public void onClick(View v) { switchTab(target); }
            });
            bottomNavItems[i] = item;
            LinearLayout.LayoutParams nlp = new LinearLayout.LayoutParams(0, dp(54), 1f);
            nlp.leftMargin = dp(3);
            nlp.rightMargin = dp(3);
            nav.addView(item, nlp);
        }
        root.addView(nav);
        setContentView(root);
    }

    /** Screen 1: Modern Car Home (Passat B7 Hero + Quick Remote Actions + Live Gauges Toggle). */
    private View buildDriveTab() {
        ScrollView sv = new ScrollView(this);
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(dp(12), dp(10), dp(12), dp(18));
        sv.addView(col);

        driveSegBar = CompanionUi.makeSegmentedBar(this, new String[]{"Overview", "Live Gauges"}, 0,
                new CompanionUi.SegmentedListener() {
                    @Override public void onSelect(int index) {
                        if (driveOverviewBox != null) driveOverviewBox.setVisibility(index == 0 ? View.VISIBLE : View.GONE);
                        if (driveGaugesBox != null) driveGaugesBox.setVisibility(index == 1 ? View.VISIBLE : View.GONE);
                    }
                });
        col.addView(driveSegBar, cardLp(0));

        // ---- SUB-VIEW A: MODERN CAR OVERVIEW (HERO + QUICK ACTIONS + KEY VITALS) ----
        driveOverviewBox = new LinearLayout(this);
        driveOverviewBox.setOrientation(LinearLayout.VERTICAL);
        col.addView(driveOverviewBox, cardLp(dp(10)));

        // Hero Car Card
        LinearLayout heroCard = new LinearLayout(this);
        heroCard.setOrientation(LinearLayout.VERTICAL);
        heroCard.setPadding(dp(14), dp(14), dp(14), dp(14));
        heroCard.setBackground(CompanionUi.gradientCard(this, 0xFF101C30, 0xFF0A101D, 18f, CompanionUi.STROKE_ACCENT));

        LinearLayout heroTop = new LinearLayout(this);
        heroTop.setOrientation(LinearLayout.HORIZONTAL);
        heroTop.setGravity(Gravity.CENTER_VERTICAL);

        tvHeroStatus = pill("PARKED · READY", 0xFF0C4A6E, ACCENT_CYAN);
        heroTop.addView(tvHeroStatus);

        View hSpacer = new View(this);
        heroTop.addView(hSpacer, new LinearLayout.LayoutParams(0, 1, 1f));

        tvHeroOdo = new TextView(this);
        tvHeroOdo.setText("-- km");
        tvHeroOdo.setTextColor(0xFFE2E8F0);
        tvHeroOdo.setTextSize(12);
        tvHeroOdo.setTypeface(Typeface.DEFAULT_BOLD);
        heroTop.addView(tvHeroOdo);
        heroCard.addView(heroTop, new LinearLayout.LayoutParams(-1, -2));

        ivHeroCar = new ImageView(this);
        ivHeroCar.setScaleType(ImageView.ScaleType.CENTER_CROP);
        ivHeroCar.setBackground(CompanionUi.roundRect(this, 0xFF070C15, 14f, CompanionUi.STROKE_SUBTLE, 1f));
        ivHeroCar.setClipToOutline(true);
        LinearLayout.LayoutParams imgLp = new LinearLayout.LayoutParams(-1, dp(142));
        imgLp.topMargin = dp(10);
        imgLp.bottomMargin = dp(10);
        heroCard.addView(ivHeroCar, imgLp);
        loadHeroCarImageAsync();

        LinearLayout heroMeta = row2();
        tvHeroRange = addHeroMiniPill(heroMeta, "RANGE", "-- km", ACCENT_GREEN);
        tvHeroDoors = addHeroMiniPill(heroMeta, "DOORS", "Closed", 0xFFE2E8F0);
        tvHeroClimate = addHeroMiniPill(heroMeta, "CLIMATE", "Standby", ACCENT_CYAN);
        heroCard.addView(heroMeta, new LinearLayout.LayoutParams(-1, -2));

        tvNowPlaying = new TextView(this);
        tvNowPlaying.setText("Media: Idle");
        tvNowPlaying.setTextColor(TEXT_MUTED);
        tvNowPlaying.setTextSize(11);
        tvNowPlaying.setSingleLine(true);
        tvNowPlaying.setEllipsize(TextUtils.TruncateAt.END);
        tvNowPlaying.setGravity(Gravity.CENTER);
        tvNowPlaying.setPadding(0, dp(8), 0, 0);
        heroCard.addView(tvNowPlaying);
        driveOverviewBox.addView(heroCard, cardLp(0));

        // 2x3 Quick Remote Action Tiles (including Silv3rDrive Bar & Remote PIN Unlock!)
        LinearLayout qaRow1 = row2();
        tileSilv3rDrive = CompanionUi.makeQuickTile(this, "\u25A3", "Silv3rDrive", "ON · Active on car", ACCENT_CYAN,
                new View.OnClickListener() {
                    @Override public void onClick(View v) { toggleRemoteDockAsync(); }
                });
        CompanionUi.updateQuickTile(this, tileSilv3rDrive, "ON · Active on car", true, ACCENT_CYAN);
        LinearLayout tPin = CompanionUi.makeQuickTile(this, "\uD83D\uDD13", "Unlock PIN", "Clear headunit lock", ACCENT_AMBER,
                new View.OnClickListener() {
                    @Override public void onClick(View v) { sendPostUnlockPin(); }
                });
        qaRow1.addView(tileSilv3rDrive, tileLp(0));
        qaRow1.addView(tPin, tileLp(dp(8)));
        driveOverviewBox.addView(qaRow1, cardLp(dp(10)));

        LinearLayout qaRow2 = row2();
        LinearLayout tCam = CompanionUi.makeQuickTile(this, "\uD83D\uDCF7", "360\u00b0 Cam", "Live & last park", ACCENT_BLUE,
                new View.OnClickListener() {
                    @Override public void onClick(View v) { switchTab(TAB_CAM); }
                });
        LinearLayout tFind = CompanionUi.makeQuickTile(this, "\uD83D\uDCCD", "Find Car", "Navigate to Passat", ACCENT_GREEN,
                new View.OnClickListener() {
                    @Override public void onClick(View v) { openParkedNavigation(); }
                });
        qaRow2.addView(tCam, tileLp(0));
        qaRow2.addView(tFind, tileLp(dp(8)));
        driveOverviewBox.addView(qaRow2, cardLp(dp(8)));

        LinearLayout qaRow3 = row2();
        LinearLayout tFuel = CompanionUi.makeQuickTile(this, "\u26FD", "Log Fuel", "Quick diesel fill-up", ACCENT_GREEN,
                new View.OnClickListener() {
                    @Override public void onClick(View v) {
                        switchTab(TAB_SERVICE);
                        selectGarageSection(0);
                        setServiceFormMode(1);
                    }
                });
        LinearLayout tRem = CompanionUi.makeQuickTile(this, "\u26A1", "Remote Cmds", "360 snap · Valet · DTC", 0xFFEA580C,
                new View.OnClickListener() {
                    @Override public void onClick(View v) { showRemoteCommandsDialog(); }
                });
        qaRow3.addView(tFuel, tileLp(0));
        qaRow3.addView(tRem, tileLp(dp(8)));
        driveOverviewBox.addView(qaRow3, cardLp(dp(8)));

        // Secondary Read-Only Drive Essentials
        LinearLayout rowAux1 = row2();
        tvCoolantCard = addStatCard(rowAux1, "COOLANT / OIL TEMP", "-- °C · -- °C", 0xFF60A5FA);
        tvLiveFuel = addStatCard(rowAux1, "LIVE FUEL · RANGE", "-- L/100 · -- km", ACCENT_GREEN);
        driveOverviewBox.addView(rowAux1, cardLp(dp(10)));

        LinearLayout rowAux2 = row2();
        tvTripKm = addStatCard(rowAux2, "TRIP · AVG SPEED", "-- km · -- km/h", ACCENT_CYAN);
        tvVoltCard = addStatCard(rowAux2, "BATTERY · DOORS", "-- V · Closed", 0xFFE2E8F0);
        driveOverviewBox.addView(rowAux2, cardLp(dp(8)));

        // ---- SUB-VIEW B: LIVE COCKPIT GAUGES ----
        driveGaugesBox = new LinearLayout(this);
        driveGaugesBox.setOrientation(LinearLayout.VERTICAL);
        driveGaugesBox.setVisibility(View.GONE);
        col.addView(driveGaugesBox, cardLp(dp(10)));

        LinearLayout gaugeCard = cardLayout();
        gaugeCard.setPadding(dp(12), dp(10), dp(12), dp(12));
        speedGauge = new SpeedGaugeView(this);
        gaugeCard.addView(speedGauge, new LinearLayout.LayoutParams(-1, -2));
        driveGaugesBox.addView(gaugeCard, cardLp(0));

        LinearLayout rowCore1 = row2();
        TextView[] rpmPair = addDriveGaugeCard(rowCore1, "ENGINE RPM · GEAR", "-- RPM", "P · Standby", ACCENT_CYAN);
        tvDriveRpmVal = rpmPair[0];
        tvDriveRpmSub = rpmPair[1];
        TextView[] dsgPair = addDriveGaugeCard(rowCore1, "DSG FLUID TEMP", "-- °C", "DQ250 Wet Clutch", ACCENT_GREEN);
        tvDriveDsgVal = dsgPair[0];
        tvDriveDsgSub = dsgPair[1];
        driveGaugesBox.addView(rowCore1, cardLp(dp(10)));

        LinearLayout rowCore2 = row2();
        TextView[] egtPair = addDriveGaugeCard(rowCore2, "EGT (EXHAUST)", "-- °C", "Thermal standby", ACCENT_AMBER);
        tvDriveEgtVal = egtPair[0];
        tvDriveEgtSub = egtPair[1];
        TextView[] dpfPair = addDriveGaugeCard(rowCore2, "DPF SOOT MASS", "-- g", "Passive monitor", ACCENT_GREEN);
        tvDriveDpfVal = dpfPair[0];
        tvDriveDpfSub = dpfPair[1];
        driveGaugesBox.addView(rowCore2, cardLp(dp(10)));

        return sv;
    }

    private LinearLayout.LayoutParams tileLp(int leftMargin) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, dp(58), 1f);
        lp.leftMargin = leftMargin;
        return lp;
    }

    private TextView addHeroMiniPill(LinearLayout row, String label, String initVal, int valColor) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setGravity(Gravity.CENTER_HORIZONTAL);
        box.setPadding(dp(8), dp(6), dp(8), dp(6));
        box.setBackground(CompanionUi.roundRect(this, 0xFF0E1626, 11f, CompanionUi.STROKE_SUBTLE, 1f));
        TextView tl = new TextView(this);
        tl.setText(label);
        tl.setTextColor(TEXT_MUTED);
        tl.setTextSize(9);
        tl.setTypeface(Typeface.DEFAULT_BOLD);
        box.addView(tl);
        TextView tv = new TextView(this);
        tv.setText(initVal);
        tv.setTextColor(valColor);
        tv.setTextSize(12);
        tv.setTypeface(Typeface.DEFAULT_BOLD);
        tv.setSingleLine(true);
        tv.setEllipsize(TextUtils.TruncateAt.END);
        box.addView(tv);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, -2, 1f);
        if (row.getChildCount() > 0) lp.leftMargin = dp(6);
        row.addView(box, lp);
        return tv;
    }

    private void loadHeroCarImageAsync() {
        ioPool.execute(new Runnable() {
            @Override public void run() {
                try {
                    java.io.InputStream is = getAssets().open("car/car_front.jpg");
                    final Bitmap bmp = BitmapFactory.decodeStream(is);
                    is.close();
                    if (bmp != null) {
                        handler.post(new Runnable() {
                            @Override public void run() {
                                if (ivHeroCar != null) ivHeroCar.setImageBitmap(bmp);
                            }
                        });
                    }
                } catch (Throwable ignored) {}
            }
        });
    }

    private void toggleRemoteDockAsync() {
        final String host = AssistantApiClient.getEffectiveHost(this);
        runBg(new Runnable() {
            @Override public void run() {
                final JSONObject res = AssistantApiClient.triggerCommand(MainActivity.this, host, "/api/dock/toggle");
                final boolean directOk = res != null && res.optBoolean("ok", false);
                final boolean queuedCloud = !directOk && FirebaseCloudClient.isSignedIn(MainActivity.this)
                        && enqueueCloudCommandSync("TOGGLE_DOCK", 0.0, 0.0, "Silv3rDrive Toggle");
                postUiSafe(new Runnable() {
                    @Override public void run() {
                        if (directOk) {
                            lastDockState = res.optBoolean("dockEnabled", !lastDockState);
                            CompanionUi.updateQuickTile(MainActivity.this, tileSilv3rDrive,
                                    lastDockState ? "ON · Active on car" : "OFF · Tap to show",
                                    lastDockState, ACCENT_CYAN);
                            Toast.makeText(MainActivity.this,
                                    "Silv3rDrive Bar: " + (lastDockState ? "ON" : "OFF"),
                                    Toast.LENGTH_SHORT).show();
                            fetchLiveAsync();
                        } else if (queuedCloud) {
                            Toast.makeText(MainActivity.this, "Silv3rDrive toggle queued via Cloud (~12s)", Toast.LENGTH_SHORT).show();
                        } else {
                            Toast.makeText(MainActivity.this, "Car unreachable (command not delivered)", Toast.LENGTH_SHORT).show();
                        }
                    }
                });
            }
        });
    }

    private void sendPostUnlockPin() {
        final String host = AssistantApiClient.getEffectiveHost(this);
        runBg(new Runnable() {
            @Override public void run() {
                JSONObject res = AssistantApiClient.postJson(MainActivity.this, host, "/api/unlock_pin", new JSONObject());
                final boolean ok = res != null && res.optBoolean("ok", false);
                final boolean queuedCloud = !ok && FirebaseCloudClient.isSignedIn(MainActivity.this)
                        && enqueueCloudCommandSync("UNLOCK_PIN", 0.0, 0.0, "Remote PIN Unlock");
                postUiSafe(new Runnable() {
                    @Override public void run() {
                        Toast.makeText(MainActivity.this,
                                ok ? "Headunit Ignition PIN Unlocked"
                                   : (queuedCloud ? "Unlock PIN queued via Cloud (~12s)" : "Car unreachable (unlock not delivered)"),
                                Toast.LENGTH_SHORT).show();
                    }
                });
            }
        });
    }

    /** Screen 2: Vehicle Health & Diagnostics (Segmented: Faults & DPF | Live UDS | Powertrain). */
    private View buildDiagnosticsTab() {
        ScrollView sv = new ScrollView(this);
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(dp(12), dp(10), dp(12), dp(18));
        sv.addView(col);

        LinearLayout diagSeg = CompanionUi.makeSegmentedBar(this,
                new String[]{"Faults & DPF", "Live UDS", "Powertrain"}, 0,
                new CompanionUi.SegmentedListener() {
                    @Override public void onSelect(int idx) {
                        if (diagSecFaults != null) diagSecFaults.setVisibility(idx == 0 ? View.VISIBLE : View.GONE);
                        if (diagSecUds != null) diagSecUds.setVisibility(idx == 1 ? View.VISIBLE : View.GONE);
                        if (diagSecPower != null) diagSecPower.setVisibility(idx == 2 ? View.VISIBLE : View.GONE);
                    }
                });
        col.addView(diagSeg, cardLp(0));

        diagSecFaults = new LinearLayout(this);
        diagSecFaults.setOrientation(LinearLayout.VERTICAL);
        col.addView(diagSecFaults, cardLp(dp(10)));

        diagSecUds = new LinearLayout(this);
        diagSecUds.setOrientation(LinearLayout.VERTICAL);
        diagSecUds.setVisibility(View.GONE);
        col.addView(diagSecUds, cardLp(dp(10)));

        diagSecPower = new LinearLayout(this);
        diagSecPower.setOrientation(LinearLayout.VERTICAL);
        diagSecPower.setVisibility(View.GONE);
        col.addView(diagSecPower, cardLp(dp(10)));

        // 1. Fault Codes & Warnings Card
        LinearLayout dtcCard = cardLayout();
        TextView dtcHdr = new TextView(this);
        dtcHdr.setText("FAULT CODES & DASHBOARD WARNINGS");
        dtcHdr.setTextColor(ACCENT_AMBER);
        dtcHdr.setTextSize(12);
        dtcHdr.setTypeface(Typeface.DEFAULT_BOLD);
        dtcCard.addView(dtcHdr);

        tvDtcDetails = new TextView(this);
        tvDtcDetails.setText("No active faults reported");
        tvDtcDetails.setTextColor(0xFFF8FAFC);
        tvDtcDetails.setTextSize(14);
        tvDtcDetails.setLineSpacing(dp(3), 1.0f);
        tvDtcDetails.setPadding(0, dp(8), 0, dp(12));
        dtcCard.addView(tvDtcDetails);

        LinearLayout dtcBtns = row2();
        dtcBtns.addView(actionBtn("Fault History", 0xFF1E293B, new View.OnClickListener() {
            @Override public void onClick(View v) { showDtcHistoryDialog(); }
        }), btnLp(0));
        dtcBtns.addView(actionBtn("Clear Fault Codes", 0xFF991B1B, new View.OnClickListener() {
            @Override public void onClick(View v) { confirmClearDtcs(); }
        }), btnLp(dp(8)));
        dtcCard.addView(dtcBtns);
        diagSecFaults.addView(dtcCard, cardLp(0));

        // 2. DPF Status Detail Card
        LinearLayout dpfCard = cardLayout();
        LinearLayout dpfTop = row2();
        dpfTop.setGravity(Gravity.CENTER_VERTICAL);
        TextView dpfHdr = new TextView(this);
        dpfHdr.setText("DPF STATUS & REGENERATION DETAIL");
        dpfHdr.setTextColor(ACCENT_GREEN);
        dpfHdr.setTextSize(12);
        dpfHdr.setTypeface(Typeface.DEFAULT_BOLD);
        dpfTop.addView(dpfHdr, new LinearLayout.LayoutParams(0, -2, 1f));
        tvDpfSummary = pill("NORMAL", 0xFF064E3B, 0xFF6EE7B7);
        dpfTop.addView(tvDpfSummary);
        dpfCard.addView(dpfTop);

        tvDpfDetails = new TextView(this);
        tvDpfDetails.setText("Waiting for DPF telemetry...");
        tvDpfDetails.setTextColor(0xFFE2E8F0);
        tvDpfDetails.setTextSize(13);
        tvDpfDetails.setLineSpacing(dp(3), 1.0f);
        tvDpfDetails.setPadding(0, dp(8), 0, dp(12));
        dpfCard.addView(tvDpfDetails);

        dpfCard.addView(actionBtn("DPF Regeneration History (Auto-Logged)", 0xFF1E293B, new View.OnClickListener() {
            @Override public void onClick(View v) { showDpfHistoryDialog(); }
        }));
        diagSecFaults.addView(dpfCard, cardLp(dp(10)));

        // 3. Live UDS Sensor Streams & Oscilloscope Card
        LinearLayout udsCard = cardLayout();
        LinearLayout udsTop = row2();
        udsTop.setGravity(Gravity.CENTER_VERTICAL);
        TextView udsHdr = new TextView(this);
        udsHdr.setText("LIVE UDS SENSOR STREAMS");
        udsHdr.setTextColor(ACCENT_CYAN);
        udsHdr.setTextSize(12);
        udsHdr.setTypeface(Typeface.DEFAULT_BOLD);
        udsTop.addView(udsHdr, new LinearLayout.LayoutParams(0, -2, 1f));
        udsTop.addView(chipBtn("Full Scope", 0xFF0284C7, new View.OnClickListener() {
            @Override public void onClick(View v) { showOscilloscopeDialog(); }
        }), new LinearLayout.LayoutParams(-2, dp(34)));
        udsCard.addView(udsTop);

        diagScopeView = new OscilloscopeView(this);
        LinearLayout.LayoutParams scpLp = new LinearLayout.LayoutParams(-1, -2);
        scpLp.topMargin = dp(8);
        udsCard.addView(diagScopeView, scpLp);

        tvObdDetails = new TextView(this);
        tvObdDetails.setText("Engine adapter auto-connect active");
        tvObdDetails.setTextColor(0xFFE2E8F0);
        tvObdDetails.setTextSize(13);
        tvObdDetails.setLineSpacing(dp(2), 1.0f);
        tvObdDetails.setPadding(0, dp(8), 0, dp(8));
        udsCard.addView(tvObdDetails);

        LinearLayout u1 = row2();
        tvUdsBoostCard = addStatCard(u1, "BOOST · LOAD · THROTTLE", "-- bar · --%", ACCENT_CYAN);
        tvUdsRailCard = addStatCard(u1, "RAIL · MAF · INTAKE", "-- bar · -- g/s", 0xFFF472B6);
        udsCard.addView(u1, cardLp(dp(4)));

        LinearLayout u2 = row2();
        tvUdsEgtBankCard = addStatCard(u2, "EGT SENSORS (1–4)", "-- °C", ACCENT_AMBER);
        tvUdsDsgCard = addStatCard(u2, "DQ250 DSG UDS (7E1)", "-- °C · K1/K2 --", ACCENT_GREEN);
        udsCard.addView(u2, cardLp(dp(8)));

        LinearLayout u3 = row2();
        tvOilRailCard = addStatCard(u3, "OIL WARMUP & FLOW", "--", ACCENT_CYAN);
        tvTurboInjCard = addStatCard(u3, "TURBO · INJECTORS", "--", ACCENT_GREEN);
        udsCard.addView(u3, cardLp(dp(8)));
        diagSecUds.addView(udsCard, cardLp(0));

        // 4. Vehicle Systems Health, Headunit Controls & Passive Logs
        LinearLayout coachCard = cardLayout();
        TextView coachHdr = new TextView(this);
        coachHdr.setText("POWERTRAIN HEALTH & HEADUNIT CONTROLS");
        coachHdr.setTextColor(ACCENT_CYAN);
        coachHdr.setTextSize(12);
        coachHdr.setTypeface(Typeface.DEFAULT_BOLD);
        coachCard.addView(coachHdr);

        tvTdiCoachCard = new TextView(this);
        tvTdiCoachCard.setText("All vehicle systems standby");
        tvTdiCoachCard.setTextColor(0xFFE2E8F0);
        tvTdiCoachCard.setTextSize(13);
        tvTdiCoachCard.setLineSpacing(dp(3), 1.0f);
        tvTdiCoachCard.setPadding(0, dp(8), 0, dp(10));
        coachCard.addView(tvTdiCoachCard);

        LinearLayout obdBtns = row2();
        btnHudToggle = actionBtn("Headunit HUD: OFF", 0xFF0F766E, new View.OnClickListener() {
            @Override public void onClick(View v) { sendSimpleCmd("/api/hud/toggle", "Toggled Headunit Floating HUD"); }
        });
        obdBtns.addView(btnHudToggle, btnLp(0));
        btnTtsToggle = actionBtn("Voice Alerts: ON", 0xFF1E293B, new View.OnClickListener() {
            @Override public void onClick(View v) { sendSimpleCmd("/api/tts/toggle", "Toggled Headunit Voice Alerts"); }
        });
        obdBtns.addView(btnTtsToggle, btnLp(dp(8)));
        coachCard.addView(obdBtns);

        LinearLayout coachBtns = row2();
        btnValetToggle = actionBtn("Valet Mode: OFF", 0xFF4C1D95, new View.OnClickListener() {
            @Override public void onClick(View v) { toggleValetModeAsync(); }
        });
        coachBtns.addView(btnValetToggle, btnLp(0));
        coachBtns.addView(actionBtn("Remote Car Actions", 0xFFEA580C, new View.OnClickListener() {
            @Override public void onClick(View v) { showRemoteCommandsDialog(); }
        }), btnLp(dp(8)));
        coachCard.addView(coachBtns, cardLp(dp(8)));

        LinearLayout anaBtns = row2();
        anaBtns.addView(actionBtn("Analytics", 0xFF0F766E, new View.OnClickListener() {
            @Override public void onClick(View v) { showAnalyticsDialog(); }
        }), btnLp(0));
        anaBtns.addView(actionBtn("Commutes", 0xFF1E293B, new View.OnClickListener() {
            @Override public void onClick(View v) { showCommutesDialog(); }
        }), btnLp(dp(8)));
        coachCard.addView(anaBtns, cardLp(dp(8)));

        LinearLayout sdBtns = row2();
        sdBtns.addView(actionBtn("Silv3rDrive Bar", 0xFF0E7490, new View.OnClickListener() {
            @Override public void onClick(View v) { toggleRemoteDockAsync(); }
        }), btnLp(0));
        sdBtns.addView(actionBtn("Unlock Headunit PIN", 0xFFB45309, new View.OnClickListener() {
            @Override public void onClick(View v) { sendPostUnlockPin(); }
        }), btnLp(dp(8)));
        coachCard.addView(sdBtns, cardLp(dp(8)));
        diagSecPower.addView(coachCard, cardLp(0));

        // 5. Passive Trip & Performance Records (Auto-logged)
        LinearLayout perfCard = cardLayout();
        TextView perfHdr = new TextView(this);
        perfHdr.setText("DRIVE EFFICIENCY & PASSIVE RUN RECORDS");
        perfHdr.setTextColor(0xFFF472B6);
        perfHdr.setTextSize(12);
        perfHdr.setTypeface(Typeface.DEFAULT_BOLD);
        perfCard.addView(perfHdr);

        tvDriveIdleCard = new TextView(this);
        tvDriveIdleCard.setText("Trip: Drive -- (-- L) · Idle -- (-- L)");
        tvDriveIdleCard.setTextColor(0xFFE2E8F0);
        tvDriveIdleCard.setTextSize(12);
        tvDriveIdleCard.setLineSpacing(dp(2), 1.0f);
        tvDriveIdleCard.setPadding(0, dp(8), 0, dp(6));
        perfCard.addView(tvDriveIdleCard);

        tvPerfCard = new TextView(this);
        tvPerfCard.setText("Best 0-100: -- · 80-120: -- · 1/4 mi: --");
        tvPerfCard.setTextColor(0xFFCBD5E1);
        tvPerfCard.setTextSize(12);
        tvPerfCard.setPadding(0, dp(2), 0, dp(10));
        perfCard.addView(tvPerfCard);

        perfCard.addView(actionBtn("Performance Runs History (Auto-Logged)", 0xFF1E293B, new View.OnClickListener() {
            @Override public void onClick(View v) { showPerfHistoryDialog(); }
        }));
        diagSecPower.addView(perfCard, cardLp(dp(10)));
        return sv;
    }

    private View buildMapTripsTab() {
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);

        LinearLayout segWrap = new LinearLayout(this);
        segWrap.setOrientation(LinearLayout.VERTICAL);
        segWrap.setPadding(dp(12), dp(8), dp(12), dp(8));
        mapCamSegMap = CompanionUi.makeSegmentedBar(this, new String[]{"Map & Trips", "360\u00b0 Camera"}, 0,
                new CompanionUi.SegmentedListener() {
                    @Override public void onSelect(int idx) { switchTab(idx == 0 ? TAB_MAP : TAB_CAM); }
                });
        segWrap.addView(mapCamSegMap, new LinearLayout.LayoutParams(-1, -2));
        col.addView(segWrap);

        mapWeb = new WebView(this);
        MapWebHelper.setup(mapWeb, new MapWebHelper.ReplayListener() {
            @Override
            public void onReplayState(boolean playing, int idx, int total, float speedKmh, int rpm, long tsMs, double distKm) {
                if (btnPlayPause != null) btnPlayPause.setText(playing ? "⏸ Pause" : "▶ Play");
                if (seekReplay != null && total > 1 && !userSeeking) {
                    seekReplay.setMax(total - 1);
                    seekReplay.setProgress(Math.min(idx, total - 1));
                }
                if (tvReplayHud != null) {
                    String tm = tsMs > 0 ? dfShort.format(new Date(tsMs)) : "--";
                    tvReplayHud.setText(String.format(Locale.US,
                            "Sim %d/%d · %.0f km/h · RPM %d · %.2f km · %s",
                            idx + 1, Math.max(1, total), speedKmh, rpm, distKm, tm));
                }
            }

            @Override
            public void onSelectTrip(long tripId) {
                if (tripId > 0L) loadTripRouteAsync(tripId);
            }
        });
        col.addView(mapWeb, new LinearLayout.LayoutParams(-1, dp(245)));

        tvMapCoords = new TextView(this);
        tvMapCoords.setText("GPS: Waiting...");
        tvMapCoords.setTextColor(0xFF93C5FD);
        tvMapCoords.setTextSize(11);
        tvMapCoords.setSingleLine(true);
        tvMapCoords.setEllipsize(TextUtils.TruncateAt.END);
        tvMapCoords.setBackgroundColor(0xFF0B1322);
        tvMapCoords.setPadding(dp(12), dp(5), dp(12), dp(5));
        col.addView(tvMapCoords, new LinearLayout.LayoutParams(-1, -2));

        LinearLayout mapBar = row2();
        mapBar.setBackgroundColor(0xFF0E182A);
        mapBar.setPadding(dp(8), dp(6), dp(8), dp(6));
        mapBar.addView(actionBtn("Center", 0xFF1E293B, new View.OnClickListener() {
            @Override public void onClick(View v) { if (mapWeb != null) MapWebHelper.centerCar(mapWeb); }
        }), btnLp(0));
        mapBar.addView(actionBtn("Find Park", 0xFF0F766E, new View.OnClickListener() {
            @Override public void onClick(View v) { openParkedNavigation(); }
        }), btnLp(dp(6)));
        mapBar.addView(actionBtn("Zones", 0xFF1E293B, new View.OnClickListener() {
            @Override public void onClick(View v) { showGeofencesDialog(); }
        }), btnLp(dp(6)));
        mapBar.addView(actionBtn("Share Live", ACCENT_BLUE, new View.OnClickListener() {
            @Override public void onClick(View v) { shareLiveDriveHtml(); }
        }), btnLp(dp(6)));
        col.addView(mapBar, new LinearLayout.LayoutParams(-1, -2));

        // Drive Replay Simulation Controls (shown whenever a trip route is loaded)
        replayBar = new LinearLayout(this);
        replayBar.setOrientation(LinearLayout.VERTICAL);
        replayBar.setBackgroundColor(0xFF111C2D);
        replayBar.setPadding(dp(10), dp(6), dp(10), dp(6));
        replayBar.setVisibility(View.GONE);

        LinearLayout rTop = new LinearLayout(this);
        rTop.setOrientation(LinearLayout.HORIZONTAL);
        rTop.setGravity(Gravity.CENTER_VERTICAL);

        btnPlayPause = chipBtn("▶ Play", ACCENT_GREEN, new View.OnClickListener() {
            @Override public void onClick(View v) { MapWebHelper.togglePlay(mapWeb); }
        });
        rTop.addView(btnPlayPause, new LinearLayout.LayoutParams(-2, dp(34)));

        btnPlaySpeed = chipBtn("2x", 0xFF1E293B, new View.OnClickListener() {
            @Override public void onClick(View v) {
                replayMult = (replayMult == 1) ? 2 : (replayMult == 2 ? 5 : (replayMult == 5 ? 10 : 1));
                btnPlaySpeed.setText(replayMult + "x");
                MapWebHelper.setPlaySpeed(mapWeb, replayMult);
            }
        });
        LinearLayout.LayoutParams spLp = new LinearLayout.LayoutParams(-2, dp(34));
        spLp.leftMargin = dp(6);
        rTop.addView(btnPlaySpeed, spLp);

        seekReplay = new SeekBar(this);
        seekReplay.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar sb, int p, boolean fromUser) {
                if (fromUser) MapWebHelper.seekPlay(mapWeb, p);
            }
            @Override public void onStartTrackingTouch(SeekBar sb) { userSeeking = true; }
            @Override public void onStopTrackingTouch(SeekBar sb) { userSeeking = false; }
        });
        rTop.addView(seekReplay, new LinearLayout.LayoutParams(0, -2, 1f));

        Button btnCsv = actionBtn("Export / Elev", 0xFF0284C7, new View.OnClickListener() {
            @Override public void onClick(View v) { showTripExportMenu(); }
        });
        rTop.addView(btnCsv, spLp);
        replayBar.addView(rTop);

        tvReplayHud = new TextView(this);
        tvReplayHud.setText("Tap Play to simulate drive along Green/Yellow/Red speed line");
        tvReplayHud.setTextColor(ACCENT_CYAN);
        tvReplayHud.setTextSize(11);
        tvReplayHud.setPadding(dp(2), dp(4), dp(2), 0);
        replayBar.addView(tvReplayHud);
        col.addView(replayBar);

        ScrollView listScroll = new ScrollView(this);
        listScroll.setFillViewport(true);
        LinearLayout listBody = new LinearLayout(this);
        listBody.setOrientation(LinearLayout.VERTICAL);
        listBody.setPadding(dp(12), dp(8), dp(12), dp(14));

        LinearLayout kpiHdr = new LinearLayout(this);
        kpiHdr.setOrientation(LinearLayout.HORIZONTAL);
        kpiHdr.setGravity(Gravity.CENTER_VERTICAL);
        tvMapScopeTitle = new TextView(this);
        tvMapScopeTitle.setText("STATISTICS · WHOLE PERIOD");
        tvMapScopeTitle.setTextColor(ACCENT_CYAN);
        tvMapScopeTitle.setTextSize(11);
        tvMapScopeTitle.setTypeface(Typeface.DEFAULT_BOLD);
        kpiHdr.addView(tvMapScopeTitle, new LinearLayout.LayoutParams(0, -2, 1f));

        btnClearDayFilter = actionBtn("All Period", 0xFF1E293B, new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (drivingCalendar != null) drivingCalendar.clearSelection();
            }
        });
        btnClearDayFilter.setVisibility(View.GONE);
        kpiHdr.addView(btnClearDayFilter, new LinearLayout.LayoutParams(-2, dp(26)));
        listBody.addView(kpiHdr, new LinearLayout.LayoutParams(-1, -2));

        LinearLayout kRow1 = row2();
        tvMapKpiDist = addStatCard(kRow1, "DISTANCE · TRIPS", "-- km · 0", ACCENT_CYAN);
        tvMapKpiFuel = addStatCard(kRow1, "FUEL · ECONOMY", "-- L · --", ACCENT_GREEN);
        listBody.addView(kRow1, cardLp(dp(6)));

        LinearLayout kRow2 = row2();
        tvMapKpiTime = addStatCard(kRow2, "DRIVE / IDLE · MAX", "-- / --", Color.WHITE);
        tvMapKpiSpend = addStatCard(kRow2, "ODOMETER · SPEND", "-- km", ACCENT_AMBER);
        listBody.addView(kRow2, cardLp(dp(8)));

        drivingCalendar = new DrivingCalendarView(this);
        drivingCalendar.setOnTripClickListener(new DrivingCalendarView.OnTripClickListener() {
            @Override public void onTripClick(JSONObject trip) {
                if (trip == null) return;
                if ("Import".equalsIgnoreCase(trip.optString("odoSource", ""))) {
                    Toast.makeText(MainActivity.this,
                            String.format(Locale.US, "Imported daily summary: %.1f km", trip.optDouble("distanceKm", 0.0)),
                            Toast.LENGTH_SHORT).show();
                    return;
                }
                loadTripRouteAsync(trip.optLong("id"));
            }
        });
        drivingCalendar.setOnDaySelectedListener(new DrivingCalendarView.OnDaySelectedListener() {
            @Override
            public void onDaySelected(String dayKey, List<JSONObject> dayTrips, List<JSONObject> dayRefs,
                                      List<JSONObject> dayExps, double dayOdoKm) {
                onCalendarDaySelected(dayKey, dayTrips, dayRefs, dayExps, dayOdoKm);
            }
        });
        listBody.addView(drivingCalendar, cardLp(dp(10)));

        listScroll.addView(listBody, new FrameLayout.LayoutParams(-1, -2));
        col.addView(listScroll, new LinearLayout.LayoutParams(-1, 0, 1f));
        return col;
    }

    private void exportActiveTripCsv() {
        if (activeLoadedTrip == null) return;
        JSONArray pts = activeLoadedTrip.optJSONArray("points");
        if (pts == null || pts.length() == 0) {
            Toast.makeText(this, "No GPS/OBD points in this trip", Toast.LENGTH_SHORT).show();
            return;
        }
        StringBuilder sb = new StringBuilder("timestamp,lat,lon,speed_kmh,rpm,coolant_c,volt,boost_kpa,throttle_pct\n");
        for (int i = 0; i < pts.length(); i++) {
            JSONObject p = pts.optJSONObject(i);
            if (p == null) continue;
            sb.append(p.optLong("ts")).append(',')
                    .append(p.optDouble("lat")).append(',')
                    .append(p.optDouble("lon")).append(',')
                    .append(p.optDouble("speed")).append(',')
                    .append(p.optInt("rpm")).append(',')
                    .append(p.optDouble("coolant")).append(',')
                    .append(p.optDouble("volt")).append(',')
                    .append(p.optDouble("boostKpa")).append(',')
                    .append(p.optDouble("throttle")).append('\n');
        }
        Intent send = new Intent(Intent.ACTION_SEND);
        send.setType("text/csv");
        send.putExtra(Intent.EXTRA_SUBJECT, "PassatB7_Trip_" + activeLoadedTrip.optLong("id") + ".csv");
        send.putExtra(Intent.EXTRA_TEXT, sb.toString());
        try { startActivity(Intent.createChooser(send, "Share Trip CSV Log")); } catch (Throwable ignored) {}
    }

    private View buildCameraTab() {
        ScrollView sv = new ScrollView(this);
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(dp(12), dp(8), dp(12), dp(18));
        sv.addView(col);

        mapCamSegCam = CompanionUi.makeSegmentedBar(this, new String[]{"Map & Trips", "360\u00b0 Camera"}, 1,
                new CompanionUi.SegmentedListener() {
                    @Override public void onSelect(int idx) { switchTab(idx == 0 ? TAB_MAP : TAB_CAM); }
                });
        col.addView(mapCamSegCam, cardLp(0));

        LinearLayout camCard = cardLayout();
        camCard.setPadding(dp(8), dp(8), dp(8), dp(10));
        mjpegView = new MjpegStreamView(this);
        mjpegView.setStatusListener(new MjpegStreamView.StatusListener() {
            @Override public void onStreamStatus(String msg) { tvCamStatus.setText(msg); }
        });
        camCard.addView(mjpegView, new LinearLayout.LayoutParams(-1, dp(220)));

        tvCamStatus = new TextView(this);
        tvCamStatus.setText("Tap Connect to start 360° camera view");
        tvCamStatus.setTextColor(TEXT_MUTED);
        tvCamStatus.setTextSize(12);
        tvCamStatus.setPadding(dp(4), dp(8), dp(4), dp(4));
        camCard.addView(tvCamStatus);

        tvRtspUrl = new TextView(this);
        tvRtspUrl.setText("Video stream ready");
        tvRtspUrl.setTextColor(ACCENT_CYAN);
        tvRtspUrl.setTextSize(11);
        tvRtspUrl.setPadding(dp(4), 0, dp(4), dp(8));
        camCard.addView(tvRtspUrl);

        LinearLayout angles = row2();
        String[][] angleDefs = {{"quad", "360°"}, {"front", "Front"}, {"rear", "Rear"}, {"left", "Left"}, {"right", "Right"}};
        for (int i = 0; i < angleDefs.length; i++) {
            final String mode = angleDefs[i][0];
            Button ab = actionBtn(angleDefs[i][1], "quad".equals(mode) ? ACCENT_BLUE : 0xFF1E293B, new View.OnClickListener() {
                @Override public void onClick(View v) { startCameraStream(mode); }
            });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, dp(40), 1f);
            if (i > 0) lp.leftMargin = dp(4);
            angles.addView(ab, lp);
        }
        camCard.addView(angles);

        LinearLayout cBtns1 = row2();
        btnCamToggle = actionBtn("Connect Live", ACCENT_GREEN, new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (mjpegView.isStreaming()) {
                    mjpegView.stopStream();
                    tvCamStatus.setText("Live stream paused");
                    btnCamToggle.setText("Connect Live");
                } else {
                    startCameraStream(activeCamView);
                    btnCamToggle.setText("Stop Live");
                }
            }
        });
        cBtns1.addView(btnCamToggle, btnLp(0));
        cBtns1.addView(actionBtn("Save Photo", 0xFF0284C7, new View.OnClickListener() {
            @Override public void onClick(View v) { snapToGallery(); }
        }), btnLp(dp(8)));
        camCard.addView(cBtns1, cardLp(dp(8)));

        LinearLayout cBtns2 = row2();
        btnCamSentry = actionBtn("Park Guard", 0xFF9D174D, new View.OnClickListener() {
            @Override public void onClick(View v) { showSentryLoopDialog(); }
        });
        cBtns2.addView(btnCamSentry, btnLp(0));
        cBtns2.addView(actionBtn("Curb Auto-Cam", 0xFF155E75, new View.OnClickListener() {
            @Override public void onClick(View v) { sendSimpleCmd("/api/curb/toggle", "Toggled low-speed curb camera"); }
        }), btnLp(dp(8)));
        camCard.addView(cBtns2, cardLp(dp(8)));
        camCard.addView(actionBtn("Open External Stream", 0xFF334155, new View.OnClickListener() {
            @Override public void onClick(View v) { openExternalRtsp(); }
        }), cardLp(dp(8)));
        col.addView(camCard, cardLp(0));

        LinearLayout dvrCard = cardLayout();
        LinearLayout dvrTop = row2();
        TextView dvrTitle = new TextView(this);
        dvrTitle.setText("360 DVR RECORDINGS");
        dvrTitle.setTextColor(ACCENT_CYAN);
        dvrTitle.setTextSize(12);
        dvrTitle.setTypeface(Typeface.DEFAULT_BOLD);
        dvrTop.addView(dvrTitle, new LinearLayout.LayoutParams(0, -2, 1f));
        dvrTop.addView(chipBtn("5-Angle Burst", 0xFF0F766E, new View.OnClickListener() {
            @Override public void onClick(View v) { triggerWalkaroundBurst(); }
        }), new LinearLayout.LayoutParams(-2, dp(36)));
        LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(-2, dp(36));
        dlp.leftMargin = dp(6);
        dvrTop.addView(chipBtn("Load Clips", 0xFF1E293B, new View.OnClickListener() {
            @Override public void onClick(View v) { refreshDvrListAsync(); }
        }), dlp);
        dvrCard.addView(dvrTop);

        dvrListContainer = new LinearLayout(this);
        dvrListContainer.setOrientation(LinearLayout.VERTICAL);
        dvrListContainer.setPadding(0, dp(8), 0, 0);
        dvrCard.addView(dvrListContainer);
        col.addView(dvrCard, cardLp(dp(12)));

        // Auto Last-Park 360 Snapshot Card
        LinearLayout parkCard = cardLayout();
        LinearLayout parkTop = row2();
        TextView pkTitle = new TextView(this);
        pkTitle.setText("LAST-PARK 360° SNAPSHOT (AUTO ON ENGINE OFF)");
        pkTitle.setTextColor(ACCENT_GREEN);
        pkTitle.setTextSize(11);
        pkTitle.setTypeface(Typeface.DEFAULT_BOLD);
        parkTop.addView(pkTitle, new LinearLayout.LayoutParams(0, -2, 1f));
        parkTop.addView(chipBtn("Fetch from Car", 0xFF1E293B, new View.OnClickListener() {
            @Override public void onClick(View v) { fetchParkSnapAsync(); }
        }), new LinearLayout.LayoutParams(-2, dp(34)));
        parkCard.addView(parkTop);

        tvLastParkMeta = new TextView(this);
        tvLastParkMeta.setText("Captured automatically when parking");
        tvLastParkMeta.setTextColor(TEXT_MUTED);
        tvLastParkMeta.setTextSize(11);
        tvLastParkMeta.setPadding(0, dp(4), 0, dp(6));
        parkCard.addView(tvLastParkMeta);

        ivLastParkSnap = new ImageView(this);
        ivLastParkSnap.setBackgroundColor(Color.BLACK);
        ivLastParkSnap.setScaleType(ImageView.ScaleType.FIT_CENTER);
        ivLastParkSnap.setVisibility(View.GONE);
        parkCard.addView(ivLastParkSnap, new LinearLayout.LayoutParams(-1, dp(180)));
        col.addView(parkCard, cardLp(dp(12)));
        return sv;
    }

    /** Screen 3: Garage (Segmented: Quick Log | History & Charts | Car & 3D). */
    private View buildServiceLogsTab() {
        ScrollView sv = new ScrollView(this);
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(dp(12), dp(10), dp(12), dp(18));
        sv.addView(col);

        garageSegBar = CompanionUi.makeSegmentedBar(this,
                new String[]{"Quick Log", "History & Charts", "Car & 3D"}, 0,
                new CompanionUi.SegmentedListener() {
                    @Override public void onSelect(int idx) { selectGarageSection(idx); }
                });
        col.addView(garageSegBar, cardLp(0));

        garageSecLog = new LinearLayout(this);
        garageSecLog.setOrientation(LinearLayout.VERTICAL);
        col.addView(garageSecLog, cardLp(dp(10)));

        garageSecHist = new LinearLayout(this);
        garageSecHist.setOrientation(LinearLayout.VERTICAL);
        garageSecHist.setVisibility(View.GONE);
        col.addView(garageSecHist, cardLp(dp(10)));

        garageSecCar = new LinearLayout(this);
        garageSecCar.setOrientation(LinearLayout.VERTICAL);
        garageSecCar.setVisibility(View.GONE);
        col.addView(garageSecCar, cardLp(dp(10)));

        // Structured Form Mode Switcher (Fuel Fill-Up vs Oil/Filter Service & Notes)
        LinearLayout modeRow = row2();
        btnFormFuelTab = actionBtn("Fuel Fill-Up", ACCENT_GREEN, new View.OnClickListener() {
            @Override public void onClick(View v) { setServiceFormMode(activeServiceForm == 1 ? 0 : 1); }
        });
        modeRow.addView(btnFormFuelTab, btnLp(0));
        btnFormServiceTab = actionBtn("Oil / Service & Notes", 0xFF151E2E, new View.OnClickListener() {
            @Override public void onClick(View v) { setServiceFormMode(activeServiceForm == 2 ? 0 : 2); }
        });
        modeRow.addView(btnFormServiceTab, btnLp(dp(8)));
        garageSecLog.addView(modeRow, cardLp(0));

        // Structured Form A: Fuel Fill-Up
        inlineFuelFormBox = cardLayout();
        inlineFuelFormBox.setPadding(dp(14), dp(12), dp(14), dp(14));
        LinearLayout fHdrRow = row2();
        fHdrRow.setGravity(Gravity.CENTER_VERTICAL);
        TextView fHdr = new TextView(this);
        fHdr.setText("NEW FUEL FILL-UP (DIESEL)");
        fHdr.setTextColor(ACCENT_GREEN);
        fHdr.setTextSize(12);
        fHdr.setTypeface(Typeface.DEFAULT_BOLD);
        fHdrRow.addView(fHdr, new LinearLayout.LayoutParams(0, -2, 1f));
        fHdrRow.addView(chipBtn("Hide", 0xFF151E2E, new View.OnClickListener() {
            @Override public void onClick(View v) { setServiceFormMode(0); }
        }), new LinearLayout.LayoutParams(-2, dp(28)));
        inlineFuelFormBox.addView(fHdrRow);

        LinearLayout fRow1 = row2();
        etInlineFuelOdo = inlineField(fRow1, "Odometer (km)", InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL, "", 0);
        etInlineFuelLit = inlineField(fRow1, "Liters", InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL, "", dp(8));
        inlineFuelFormBox.addView(fRow1, cardLp(dp(8)));

        LinearLayout fRow2 = row2();
        etInlineFuelPrice = inlineField(fRow2, "Price / Liter (" + curSym + ")", InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL,
                String.format(Locale.US, "%.2f", curFuelPrice), 0);
        etInlineFuelTot = inlineField(fRow2, "Total Cost (" + curSym + ")", InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL, "", dp(8));
        inlineFuelFormBox.addView(fRow2, cardLp(dp(8)));

        tvInlineFuelCalc = new TextView(this);
        tvInlineFuelCalc.setText("Enter any 2 of: Liters, Price/L, Total — 3rd calculates live");
        tvInlineFuelCalc.setTextColor(TEXT_MUTED);
        tvInlineFuelCalc.setTextSize(11);
        tvInlineFuelCalc.setTypeface(Typeface.DEFAULT_BOLD);
        tvInlineFuelCalc.setPadding(dp(4), dp(8), dp(4), dp(2));
        inlineFuelFormBox.addView(tvInlineFuelCalc);

        LinearLayout stRow = new LinearLayout(this);
        stRow.setOrientation(LinearLayout.HORIZONTAL);
        stRow.setGravity(Gravity.BOTTOM);
        etInlineFuelStation = inlineField(stRow, "Station (auto-detect or tap chip)", InputType.TYPE_CLASS_TEXT, "", 0);
        Button btnFindSt = chipBtn("📍 Nearest", 0xFF1E3A8A, new View.OnClickListener() {
            @Override public void onClick(View v) {
                JSONArray refsHist = getCachedRefuelsArray();
                lookupStationsInto(etInlineFuelStation, tvInlineFuelStationHint, inlineFuelStationsRow, refsHist, true, true);
            }
        });
        LinearLayout.LayoutParams bsLp = new LinearLayout.LayoutParams(-2, dp(44));
        bsLp.leftMargin = dp(8);
        stRow.addView(btnFindSt, bsLp);
        inlineFuelFormBox.addView(stRow, cardLp(dp(6)));

        tvInlineFuelStationHint = new TextView(this);
        tvInlineFuelStationHint.setText("Tap 📍 Nearest or start typing to auto-detect station & odometer");
        tvInlineFuelStationHint.setTextColor(TEXT_MUTED);
        tvInlineFuelStationHint.setTextSize(10);
        tvInlineFuelStationHint.setPadding(dp(2), dp(6), dp(2), dp(4));
        inlineFuelFormBox.addView(tvInlineFuelStationHint);

        HorizontalScrollView stChipScroll = new HorizontalScrollView(this);
        stChipScroll.setHorizontalScrollBarEnabled(false);
        inlineFuelStationsRow = new LinearLayout(this);
        inlineFuelStationsRow.setOrientation(LinearLayout.HORIZONTAL);
        stChipScroll.addView(inlineFuelStationsRow);
        inlineFuelFormBox.addView(stChipScroll, new LinearLayout.LayoutParams(-1, -2));

        cbInlineFuelFull = new CheckBox(this);
        cbInlineFuelFull.setText("Full Tank Fill-Up (calculates L/100km)");
        cbInlineFuelFull.setTextColor(0xFFF8FAFC);
        cbInlineFuelFull.setTextSize(13);
        cbInlineFuelFull.setChecked(true);
        if (Build.VERSION.SDK_INT >= 21) {
            cbInlineFuelFull.setButtonTintList(android.content.res.ColorStateList.valueOf(ACCENT_GREEN));
        }
        cbInlineFuelFull.setPadding(dp(4), dp(10), 0, dp(10));
        inlineFuelFormBox.addView(cbInlineFuelFull);

        inlineFuelCalcBinder = FuelCalcBinder.attach(
                etInlineFuelLit, etInlineFuelPrice, etInlineFuelTot,
                etInlineFuelOdo, cbInlineFuelFull, tvInlineFuelCalc,
                curSym, getLastFullRefuelOdoKm(null), 0xFFF8FAFC, ACCENT_GREEN);

        View.OnFocusChangeListener fuelFocusPrep = new View.OnFocusChangeListener() {
            @Override public void onFocusChange(View v, boolean hasFocus) {
                if (hasFocus) ensureInlineFuelDefaults(TextUtils.isEmpty(etInlineFuelStation.getText().toString().trim()));
            }
        };
        etInlineFuelOdo.setOnFocusChangeListener(fuelFocusPrep);
        etInlineFuelLit.setOnFocusChangeListener(fuelFocusPrep);
        etInlineFuelPrice.setOnFocusChangeListener(fuelFocusPrep);
        etInlineFuelTot.setOnFocusChangeListener(fuelFocusPrep);
        etInlineFuelStation.setOnFocusChangeListener(fuelFocusPrep);

        inlineFuelFormBox.addView(actionBtn("Save Fuel Fill-Up", ACCENT_GREEN, new View.OnClickListener() {
            @Override public void onClick(View v) { submitInlineFuelForm(); }
        }), new LinearLayout.LayoutParams(-1, dp(48)));
        garageSecLog.addView(inlineFuelFormBox, cardLp(dp(10)));

        // Structured Form B: Oil / Filter Service & Maintenance Notes
        inlineServiceFormBox = cardLayout();
        inlineServiceFormBox.setPadding(dp(14), dp(12), dp(14), dp(14));
        inlineServiceFormBox.setVisibility(View.GONE);
        LinearLayout sHdrRow = row2();
        sHdrRow.setGravity(Gravity.CENTER_VERTICAL);
        TextView sHdr = new TextView(this);
        sHdr.setText("OIL / FILTER SERVICE & MAINTENANCE NOTES");
        sHdr.setTextColor(ACCENT_CYAN);
        sHdr.setTextSize(12);
        sHdr.setTypeface(Typeface.DEFAULT_BOLD);
        sHdrRow.addView(sHdr, new LinearLayout.LayoutParams(0, -2, 1f));
        sHdrRow.addView(chipBtn("Hide", 0xFF151E2E, new View.OnClickListener() {
            @Override public void onClick(View v) { setServiceFormMode(0); }
        }), new LinearLayout.LayoutParams(-2, dp(28)));
        inlineServiceFormBox.addView(sHdrRow);

        // Quick-fill preset chips for common VW 2.0 TDI DSG services
        HorizontalScrollView presetScroll = new HorizontalScrollView(this);
        LinearLayout presetRow = new LinearLayout(this);
        presetRow.setOrientation(LinearLayout.HORIZONTAL);
        final String[][] presets = {
                {"Oil & Filter 5W-30", "0", "Engine Oil 5W-30 + Oil Filter"},
                {"DSG Oil + Filter", "1", "DQ250 DSG Oil + Filter (60k)"},
                {"Fuel Filter", "0", "Diesel Fuel Filter Replacement"},
                {"Air & Cabin Filter", "0", "Air + Cabin Charcoal Filter"},
                {"Brakes / Note", "2", "Brake Inspection / Pads"}
        };
        for (int i = 0; i < presets.length; i++) {
            final String[] pr = presets[i];
            Button pb = chipBtn(pr[0], 0xFF151E2E, new View.OnClickListener() {
                @Override public void onClick(View v) {
                    try { spInlineSvcCat.setSelection(Integer.parseInt(pr[1])); } catch (Throwable ignored) {}
                    etInlineSvcTitle.setText(pr[2]);
                }
            });
            LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(-2, dp(34));
            if (i > 0) plp.leftMargin = dp(6);
            presetRow.addView(pb, plp);
        }
        presetScroll.addView(presetRow);
        inlineServiceFormBox.addView(presetScroll, cardLp(dp(8)));

        TextView catLbl = new TextView(this);
        catLbl.setText("SERVICE CATEGORY");
        catLbl.setTextColor(TEXT_MUTED);
        catLbl.setTextSize(10);
        catLbl.setTypeface(Typeface.DEFAULT_BOLD);
        catLbl.setPadding(0, dp(8), 0, dp(3));
        inlineServiceFormBox.addView(catLbl);

        spInlineSvcCat = new Spinner(this);
        String[] cats = {"Service / Oil", "DSG Service", "Brakes", "Tires", "Timing / Engine", "Insurance / Reg", "Wash / Care", "Repair", "Other"};
        spInlineSvcCat.setAdapter(new ArrayAdapter<>(this, android.R.layout.simple_spinner_dropdown_item, cats));
        GradientDrawable spBg = new GradientDrawable();
        spBg.setColor(BG_CARD_ALT);
        spBg.setCornerRadius(dp(10));
        spBg.setStroke(1, STROKE_CARD);
        spInlineSvcCat.setBackground(spBg);
        inlineServiceFormBox.addView(spInlineSvcCat, new LinearLayout.LayoutParams(-1, dp(44)));

        final String todayIso = new SimpleDateFormat("yyyy-MM-dd", Locale.US).format(new Date());
        LinearLayout sRow1 = row2();
        etInlineSvcDate = inlineField(sRow1, "Date (YYYY-MM-DD)", InputType.TYPE_CLASS_TEXT, todayIso, 0);
        etInlineSvcCost = inlineField(sRow1, "Total Cost (" + curSym + ")", InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL, "", dp(8));
        inlineServiceFormBox.addView(sRow1, cardLp(dp(8)));

        LinearLayout sRowTitle = new LinearLayout(this);
        sRowTitle.setOrientation(LinearLayout.HORIZONTAL);
        etInlineSvcTitle = inlineField(sRowTitle, "Service Title (e.g. Castrol 5W-30 + Mann Filter)", InputType.TYPE_CLASS_TEXT, "", 0);
        inlineServiceFormBox.addView(sRowTitle, cardLp(dp(8)));

        LinearLayout sRow2 = row2();
        etInlineSvcOdo = inlineField(sRow2, "Odometer (km)", InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL, "", 0);
        etInlineSvcDue = inlineField(sRow2, "Next Due (km, opt.)", InputType.TYPE_CLASS_NUMBER, "", dp(8));
        inlineServiceFormBox.addView(sRow2, cardLp(dp(8)));

        LinearLayout sRowNotes = new LinearLayout(this);
        sRowNotes.setOrientation(LinearLayout.HORIZONTAL);
        etInlineSvcNotes = inlineField(sRowNotes, "Maintenance Notes (parts, mechanic, viscosity...)", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE, "", 0);
        inlineServiceFormBox.addView(sRowNotes, cardLp(dp(8)));

        LinearLayout recRow = row2();
        recRow.setGravity(Gravity.CENTER_VERTICAL);
        tvInlineReceiptLbl = new TextView(this);
        tvInlineReceiptLbl.setText("Receipt: None attached");
        tvInlineReceiptLbl.setTextColor(TEXT_MUTED);
        tvInlineReceiptLbl.setTextSize(12);
        recRow.addView(tvInlineReceiptLbl, new LinearLayout.LayoutParams(0, -2, 1f));
        recRow.addView(chipBtn("Attach Receipt", 0xFF334155, new View.OnClickListener() {
            @Override public void onClick(View v) {
                receiptPickerForInline = true;
                Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
                i.addCategory(Intent.CATEGORY_OPENABLE);
                i.setType("image/*");
                try { startActivityForResult(i, REQ_RECEIPT_PHOTO); } catch (Throwable ignored) {}
            }
        }), new LinearLayout.LayoutParams(-2, dp(36)));
        inlineServiceFormBox.addView(recRow, cardLp(dp(10)));

        LinearLayout.LayoutParams saveSvcLp = new LinearLayout.LayoutParams(-1, dp(48));
        saveSvcLp.topMargin = dp(10);
        inlineServiceFormBox.addView(actionBtn("Save Service / Note", ACCENT_BLUE, new View.OnClickListener() {
            @Override public void onClick(View v) { submitInlineServiceForm(); }
        }), saveSvcLp);
        garageSecLog.addView(inlineServiceFormBox, cardLp(dp(10)));

        LinearLayout garTools = row2();
        garTools.addView(actionBtn("Settings & GALA+", 0xFF151E2E, new View.OnClickListener() {
            @Override public void onClick(View v) { showCarSettingsDialog(); }
        }), btnLp(0));
        garTools.addView(actionBtn("Service Checklist", 0xFF0F766E, new View.OnClickListener() {
            @Override public void onClick(View v) { showServiceChecklistDialog(); }
        }), btnLp(dp(8)));
        garageSecLog.addView(garTools, cardLp(dp(10)));

        tvFuelCalBanner = actionBtn("", 0xFF065F46, new View.OnClickListener() {
            @Override public void onClick(View v) { applySuggestedFuelCalibration(); }
        });
        tvFuelCalBanner.setVisibility(View.GONE);
        garageSecLog.addView(tvFuelCalBanner, cardLp(dp(8)));

        // Garage KPI grid
        LinearLayout k1 = row2();
        tvGarAvgL100 = addStatCard(k1, "TANK AVG ECONOMY", "-- L/100", ACCENT_GREEN);
        tvGarCost100 = addStatCard(k1, "COST / 100KM & /KM", "-- KM", ACCENT_CYAN);
        garageSecHist.addView(k1, cardLp(0));

        LinearLayout k2 = row2();
        tvGarFuelTot = addStatCard(k2, "TOTAL FUEL SPENT", "-- KM", ACCENT_AMBER);
        tvGarSvcTot = addStatCard(k2, "SERVICES & EXPENSES", "-- KM", 0xFFF472B6);
        garageSecHist.addView(k2, cardLp(dp(8)));

        LinearLayout k3 = row2();
        tvGarOdo = addStatCard(k3, "LAST ODOMETER", "-- km", Color.WHITE);
        tvGarNextSvc = addStatCard(k3, "NEXT SERVICE DUE (TAP)", "--", ACCENT_AMBER);
        ((View) tvGarNextSvc.getParent()).setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { showServiceChecklistDialog(); }
        });
        garageSecHist.addView(k3, cardLp(dp(8)));

        // Fuel Economy Chart
        LinearLayout chartCard = cardLayout();
        TextView cTitle = new TextView(this);
        cTitle.setText("FUEL ECONOMY TREND (L/100km)");
        cTitle.setTextColor(ACCENT_CYAN);
        cTitle.setTextSize(11);
        cTitle.setTypeface(Typeface.DEFAULT_BOLD);
        chartCard.addView(cTitle);
        fuelChart = new FuelChartView(this);
        chartCard.addView(fuelChart, new LinearLayout.LayoutParams(-1, -2));
        garageSecHist.addView(chartCard, cardLp(dp(10)));

        // History header & Grouped List
        LinearLayout hdr = row2();
        hdr.setGravity(Gravity.CENTER_VERTICAL);
        TextView hTxt = new TextView(this);
        hTxt.setText("LOGGED REFUELS & SERVICES");
        hTxt.setTextColor(ACCENT_CYAN);
        hTxt.setTextSize(11);
        hTxt.setTypeface(Typeface.DEFAULT_BOLD);
        hdr.addView(hTxt, new LinearLayout.LayoutParams(0, -2, 1f));
        hdr.addView(chipBtn("+ All", 0xFF1E293B, new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (lastGarageObj != null) {
                    expandedGroups.addAll(LogGroupHelper.collectAllGroupKeys(combineGarageItems(lastGarageObj), "G:", "ts"));
                    renderGarage(lastGarageObj);
                }
            }
        }), new LinearLayout.LayoutParams(-2, dp(32)));
        Button bFoldGar = chipBtn("- Fold", 0xFF1E293B, new View.OnClickListener() {
            @Override public void onClick(View v) {
                removeKeysWithPrefix("G:");
                if (lastGarageObj != null) renderGarage(lastGarageObj);
            }
        });
        LinearLayout.LayoutParams fglp = new LinearLayout.LayoutParams(-2, dp(32));
        fglp.leftMargin = dp(5);
        hdr.addView(bFoldGar, fglp);
        Button bRefGar = chipBtn("Refresh", ACCENT_BLUE, new View.OnClickListener() {
            @Override public void onClick(View v) { refreshGarageAsync(); }
        });
        LinearLayout.LayoutParams rglp = new LinearLayout.LayoutParams(-2, dp(32));
        rglp.leftMargin = dp(5);
        hdr.addView(bRefGar, rglp);
        garageSecHist.addView(hdr, cardLp(dp(12)));

        garageListContainer = new LinearLayout(this);
        garageListContainer.setOrientation(LinearLayout.VERTICAL);
        garageSecHist.addView(garageListContainer, cardLp(dp(8)));

        // All-Time Tracking Totals (Since Start)
        LinearLayout trackCard = cardLayout();
        TextView trkTitle = new TextView(this);
        trkTitle.setText("ALL-TIME TRACKING TOTALS (SINCE START)");
        trkTitle.setTextColor(ACCENT_CYAN);
        trkTitle.setTextSize(11);
        trkTitle.setTypeface(Typeface.DEFAULT_BOLD);
        trackCard.addView(trkTitle);

        LinearLayout tk1 = row2();
        tvGarTrackDist = addStatCard(tk1, "TRACKED DISTANCE", "-- km", Color.WHITE);
        tvGarTrackTime = addStatCard(tk1, "DRIVE vs IDLE HOURS", "-- h", ACCENT_CYAN);
        trackCard.addView(tk1, cardLp(dp(8)));

        LinearLayout tk2 = row2();
        tvGarTrackFuel = addStatCard(tk2, "TOTAL FUEL CONSUMED", "-- L", ACCENT_AMBER);
        tvGarTrackEcon = addStatCard(tk2, "TRACKED ECONOMY", "-- L/100 · -- km/L", ACCENT_GREEN);
        trackCard.addView(tk2, cardLp(dp(8)));
        garageSecHist.addView(trackCard, cardLp(dp(10)));

        // Vehicle Identity, Purchase History & Import
        LinearLayout vpCard = cardLayout();
        LinearLayout vpTop = row2();
        TextView vpTitle = new TextView(this);
        vpTitle.setText("VEHICLE PROFILE & PURCHASE HISTORY");
        vpTitle.setTextColor(ACCENT_CYAN);
        vpTitle.setTextSize(11);
        vpTitle.setTypeface(Typeface.DEFAULT_BOLD);
        vpTop.addView(vpTitle, new LinearLayout.LayoutParams(0, -2, 1f));
        vpTop.addView(chipBtn("Edit / Purchase", ACCENT_BLUE, new View.OnClickListener() {
            @Override public void onClick(View v) { showVehicleProfileDialog(); }
        }), new LinearLayout.LayoutParams(-2, dp(32)));
        vpCard.addView(vpTop);

        tvVehicleProfileCard = new TextView(this);
        tvVehicleProfileCard.setTextColor(0xFFE2E8F0);
        tvVehicleProfileCard.setTextSize(12);
        tvVehicleProfileCard.setPadding(0, dp(6), 0, dp(6));
        vpCard.addView(tvVehicleProfileCard);

        LinearLayout impRow = row2();
        impRow.addView(actionBtn("Import Full History (CSV/JSON)", 0xFF0F766E, new View.OnClickListener() {
            @Override public void onClick(View v) { showImportHistoryDialog(); }
        }), btnLp(0));
        impRow.addView(actionBtn("Copy CSV Template", 0xFF334155, new View.OnClickListener() {
            @Override public void onClick(View v) { copySampleHistoryCsv(); }
        }), btnLp(dp(8)));
        vpCard.addView(impRow, cardLp(dp(4)));
        garageSecCar.addView(vpCard, cardLp(0));

        // Tires, Documents, Reports & Vehicle Folder
        LinearLayout tdCard = cardLayout();
        TextView tdTitle = new TextView(this);
        tdTitle.setText("VEHICLE FOLDER · TIRES, DOCS & REPORTS");
        tdTitle.setTextColor(ACCENT_GREEN);
        tdTitle.setTextSize(11);
        tdTitle.setTypeface(Typeface.DEFAULT_BOLD);
        tdCard.addView(tdTitle);
        tvTiresDocsCard = new TextView(this);
        tvTiresDocsCard.setText("Loading tires and document expiries...");
        tvTiresDocsCard.setTextColor(0xFFE2E8F0);
        tvTiresDocsCard.setTextSize(12);
        tvTiresDocsCard.setLineSpacing(dp(2), 1.0f);
        tvTiresDocsCard.setPadding(0, dp(6), 0, dp(10));
        tdCard.addView(tvTiresDocsCard);
        LinearLayout tdRow = row2();
        tdRow.addView(actionBtn("Tire Sets", 0xFF1E293B, new View.OnClickListener() {
            @Override public void onClick(View v) { showTiresDialog(); }
        }), btnLp(0));
        tdRow.addView(actionBtn("Documents", 0xFF1E293B, new View.OnClickListener() {
            @Override public void onClick(View v) { showDocsDialog(); }
        }), btnLp(dp(8)));
        tdCard.addView(tdRow);
        LinearLayout tdRow2 = row2();
        tdRow2.addView(actionBtn("Service History Link", 0xFF047857, new View.OnClickListener() {
            @Override public void onClick(View v) { publishServicePassport(); }
        }), btnLp(0));
        tdRow2.addView(actionBtn("Stations & Tags", 0xFF0F766E, new View.OnClickListener() {
            @Override public void onClick(View v) { showStationsAndTagsDialog(); }
        }), btnLp(dp(8)));
        tdCard.addView(tdRow2, cardLp(dp(8)));
        LinearLayout tdRow3 = row2();
        tdRow3.addView(actionBtn("PDF Ownership Report", 0xFF1D4ED8, new View.OnClickListener() {
            @Override public void onClick(View v) { openMonthlyPdfReport(); }
        }), btnLp(0));
        tdRow3.addView(actionBtn("Speed Radars", 0xFF7C2D12, new View.OnClickListener() {
            @Override public void onClick(View v) { showHazardsDialog(); }
        }), btnLp(dp(8)));
        tdCard.addView(tdRow3, cardLp(dp(8)));
        LinearLayout tdRow4 = row2();
        tdRow4.addView(actionBtn("OEM Service Specs", 0xFF334155, new View.OnClickListener() {
            @Override public void onClick(View v) { showOemPartsDialog(); }
        }), btnLp(0));
        tdRow4.addView(actionBtn("Driver Profiles", 0xFF4C1D95, new View.OnClickListener() {
            @Override public void onClick(View v) { showDriversDialog(); }
        }), btnLp(dp(8)));
        tdCard.addView(tdRow4, cardLp(dp(8)));
        garageSecCar.addView(tdCard, cardLp(dp(10)));

        // Interactive 3D Car Showroom + Custom Photo & 3D Model Upload
        LinearLayout studioCard = cardLayout();
        LinearLayout stTop = row2();
        TextView stTitle = new TextView(this);
        stTitle.setText("3D CAR SHOWROOM & PHOTOS");
        stTitle.setTextColor(ACCENT_CYAN);
        stTitle.setTextSize(11);
        stTitle.setTypeface(Typeface.DEFAULT_BOLD);
        stTop.addView(stTitle, new LinearLayout.LayoutParams(0, -2, 1f));
        stTop.addView(chipBtn("Fullscreen", 0xFF1E293B, new View.OnClickListener() {
            @Override public void onClick(View v) { openFullscreen3DStudio(); }
        }), new LinearLayout.LayoutParams(-2, dp(30)));
        studioCard.addView(stTop);

        car3dWeb = new WebView(this);
        Car3DWebHelper.init(car3dWeb, this);
        studioCard.addView(car3dWeb, new LinearLayout.LayoutParams(-1, dp(245)));

        LinearLayout mediaBtns = row2();
        mediaBtns.addView(actionBtn("Upload Car Photo", ACCENT_BLUE, new View.OnClickListener() {
            @Override public void onClick(View v) { showPhotoUploadPicker(); }
        }), btnLp(0));
        mediaBtns.addView(actionBtn("Upload 3D Model", 0xFF7C3AED, new View.OnClickListener() {
            @Override public void onClick(View v) { pickCustom3DModel(); }
        }), btnLp(dp(8)));
        studioCard.addView(mediaBtns, cardLp(dp(8)));

        tvCarGalleryStatus = new TextView(this);
        tvCarGalleryStatus.setText("Tap any photo below to preview or replace (Passat B7 photos bundled)");
        tvCarGalleryStatus.setTextColor(TEXT_MUTED);
        tvCarGalleryStatus.setTextSize(11);
        tvCarGalleryStatus.setPadding(0, dp(6), 0, dp(4));
        studioCard.addView(tvCarGalleryStatus);

        HorizontalScrollView galScroll = new HorizontalScrollView(this);
        carPhotosRow = new LinearLayout(this);
        carPhotosRow.setOrientation(LinearLayout.HORIZONTAL);
        galScroll.addView(carPhotosRow);
        studioCard.addView(galScroll, new LinearLayout.LayoutParams(-1, -2));
        garageSecCar.addView(studioCard, cardLp(dp(10)));
        refreshCarPhotoGallery();
        renderVehicleProfileCard(cacheDb != null ? cacheDb.getCachedVehicleProfile() : new JSONObject(), null);
        return sv;
    }

    private void selectGarageSection(int idx) {
        CompanionUi.selectSegment(this, garageSegBar, idx);
        if (garageSecLog != null) garageSecLog.setVisibility(idx == 0 ? View.VISIBLE : View.GONE);
        if (garageSecHist != null) garageSecHist.setVisibility(idx == 1 ? View.VISIBLE : View.GONE);
        if (garageSecCar != null) garageSecCar.setVisibility(idx == 2 ? View.VISIBLE : View.GONE);
    }

    private void setServiceFormMode(int mode) {
        activeServiceForm = mode;
        if (inlineFuelFormBox != null) inlineFuelFormBox.setVisibility(mode == 1 ? View.VISIBLE : View.GONE);
        if (inlineServiceFormBox != null) inlineServiceFormBox.setVisibility(mode == 2 ? View.VISIBLE : View.GONE);
        if (btnFormFuelTab != null) {
            GradientDrawable bg = new GradientDrawable();
            bg.setCornerRadius(dp(12));
            bg.setColor(mode == 1 ? ACCENT_GREEN : 0xFF151E2E);
            btnFormFuelTab.setBackground(bg);
            btnFormFuelTab.setTextColor(mode == 1 ? Color.WHITE : 0xFFCBD5E1);
        }
        if (btnFormServiceTab != null) {
            GradientDrawable bg = new GradientDrawable();
            bg.setCornerRadius(dp(12));
            bg.setColor(mode == 2 ? ACCENT_BLUE : 0xFF151E2E);
            btnFormServiceTab.setBackground(bg);
            btnFormServiceTab.setTextColor(mode == 2 ? Color.WHITE : 0xFFCBD5E1);
        }
        if (mode == 1) {
            ensureInlineFuelDefaults(true);
        }
    }

    private EditText inlineField(LinearLayout parentRow, String label, int inputType, String def, int leftMarginPx) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        TextView lbl = new TextView(this);
        lbl.setText(label);
        lbl.setTextColor(TEXT_MUTED);
        lbl.setTextSize(10);
        lbl.setSingleLine(true);
        lbl.setEllipsize(TextUtils.TruncateAt.END);
        lbl.setTypeface(Typeface.DEFAULT_BOLD);
        lbl.setPadding(dp(2), 0, dp(2), dp(4));
        box.addView(lbl);

        EditText et = new EditText(this);
        et.setHint(label);
        et.setHintTextColor(0xFF475569);
        et.setTextColor(0xFFF8FAFC);
        et.setTextSize(14);
        et.setInputType(inputType);
        if ((inputType & InputType.TYPE_TEXT_FLAG_MULTI_LINE) == 0) {
            et.setSingleLine(true);
        }
        et.setMinHeight(dp(44));
        et.setPadding(dp(12), dp(10), dp(12), dp(10));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(BG_CARD_ALT);
        bg.setCornerRadius(dp(10));
        bg.setStroke(1, STROKE_CARD);
        et.setBackground(bg);
        if (!TextUtils.isEmpty(def)) et.setText(def);
        box.addView(et, new LinearLayout.LayoutParams(-1, -2));

        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, -2, 1f);
        lp.leftMargin = leftMarginPx;
        parentRow.addView(box, lp);
        return et;
    }

    private void submitInlineFuelForm() {
        try {
            double odo = parseD(etInlineFuelOdo.getText().toString(), 0);
            if (odo <= 0) odo = getBestCurrentOdometerKm();
            double rawLit = parseD(etInlineFuelLit.getText().toString(), 0);
            double rawPpl = parseD(etInlineFuelPrice.getText().toString(), curFuelPrice);
            double rawTot = etInlineFuelTot != null ? parseD(etInlineFuelTot.getText().toString(), 0) : 0.0;
            double[] resolved = FuelCalcBinder.resolveRefuelTriple(rawLit, rawPpl, rawTot);
            double lit = resolved[0], ppl = resolved[1], tot = resolved[2];
            if (lit <= 0 && odo <= 0 && tot <= 0) {
                Toast.makeText(this, "Enter liters or total cost", Toast.LENGTH_SHORT).show();
                return;
            }
            if (ppl > 0.2) {
                curFuelPrice = ppl;
                if (cacheDb != null) cacheDb.putMeta("last_fuel_price", String.valueOf(ppl));
            }
            JSONObject payload = new JSONObject();
            payload.put("odometerKm", odo);
            payload.put("liters", lit);
            payload.put("pricePerL", ppl);
            payload.put("totalCost", tot > 0 ? tot : (lit * ppl));
            payload.put("fullTank", cbInlineFuelFull != null && cbInlineFuelFull.isChecked());
            payload.put("fuelType", "Diesel");
            payload.put("station", etInlineFuelStation.getText().toString().trim());
            postGarageCmd("/api/refuel/add", payload, "Fuel fill-up saved!");
            if (inlineFuelCalcBinder != null) {
                inlineFuelCalcBinder.resetManualState(curFuelPrice);
            } else {
                etInlineFuelLit.setText("");
                if (etInlineFuelTot != null) etInlineFuelTot.setText("");
            }
            etInlineFuelStation.setText("");
            ensureInlineFuelDefaults(false);
        } catch (Throwable ignored) {}
    }

    private double getBestCurrentOdometerKm() {
        double best = latestOdometerKm;
        if (drivingCalendar != null && drivingCalendar.getTotalCalcOdoKm() > best) {
            best = drivingCalendar.getTotalCalcOdoKm();
        }
        JSONObject g = lastGarageObj != null ? lastGarageObj : (cacheDb != null ? cacheDb.getCachedGarage() : null);
        if (g != null) {
            best = Math.max(best, Math.max(g.optDouble("latestOdometerKm", 0.0), g.optDouble("runningOdoKm", 0.0)));
            JSONArray refs = g.optJSONArray("refuels");
            if (refs != null) {
                for (int i = 0; i < refs.length(); i++) {
                    JSONObject r = refs.optJSONObject(i);
                    if (r != null) best = Math.max(best, r.optDouble("odometerKm", 0.0));
                }
            }
        }
        if (lastTripsArr != null) {
            for (int i = 0; i < Math.min(20, lastTripsArr.length()); i++) {
                JSONObject tr = lastTripsArr.optJSONObject(i);
                if (tr != null) {
                    best = Math.max(best, Math.max(tr.optDouble("endOdoKm", 0.0), tr.optDouble("startOdoKm", 0.0)));
                }
            }
        }
        return best > 0.0 ? Math.round(best) : 0.0;
    }

    private JSONArray getCachedRefuelsArray() {
        JSONObject g = lastGarageObj != null ? lastGarageObj : (cacheDb != null ? cacheDb.getCachedGarage() : null);
        return g != null ? g.optJSONArray("refuels") : new JSONArray();
    }

    private double getLastFullRefuelOdoKm(JSONObject excluding) {
        JSONArray refs = getCachedRefuelsArray();
        if (refs == null) return 0.0;
        long exId = excluding != null ? excluding.optLong("id", -1L) : -1L;
        String exDoc = excluding != null ? excluding.optString("_docId", "") : "";
        double best = 0.0;
        for (int i = 0; i < refs.length(); i++) {
            JSONObject r = refs.optJSONObject(i);
            if (r == null) continue;
            if (exId > 0 && r.optLong("id", -1L) == exId) continue;
            if (!exDoc.isEmpty() && exDoc.equals(r.optString("_docId", ""))) continue;
            if (r.optBoolean("fullTank", true) && r.optDouble("odometerKm", 0.0) > best) {
                best = r.optDouble("odometerKm", 0.0);
            }
        }
        return best;
    }

    private double[] getBestFuelCoords() {
        if (SharedFuelStationFinder.isValidCoords(lastCarLat, lastCarLon)) {
            return new double[]{lastCarLat, lastCarLon};
        }
        if (SharedFuelStationFinder.isValidCoords(lastParkedLat, lastParkedLon)) {
            return new double[]{lastParkedLat, lastParkedLon};
        }
        if (lastTripsArr != null && lastTripsArr.length() > 0) {
            JSONObject latest = lastTripsArr.optJSONObject(0);
            if (latest != null) {
                double eLat = latest.optDouble("endLat", 0.0), eLon = latest.optDouble("endLon", 0.0);
                if (SharedFuelStationFinder.isValidCoords(eLat, eLon)) return new double[]{eLat, eLon};
                double sLat = latest.optDouble("startLat", 0.0), sLon = latest.optDouble("startLon", 0.0);
                if (SharedFuelStationFinder.isValidCoords(sLat, sLon)) return new double[]{sLat, sLon};
            }
        }
        return new double[]{0.0, 0.0};
    }

    private void ensureInlineFuelDefaults(boolean refreshStations) {
        double bestOdo = getBestCurrentOdometerKm();
        if (bestOdo > 0 && etInlineFuelOdo != null && TextUtils.isEmpty(etInlineFuelOdo.getText().toString().trim())) {
            etInlineFuelOdo.setText(String.format(Locale.US, "%.0f", bestOdo));
        }
        if (etInlineFuelPrice != null && TextUtils.isEmpty(etInlineFuelPrice.getText().toString().trim()) && curFuelPrice > 0.2) {
            etInlineFuelPrice.setText(String.format(Locale.US, "%.2f", curFuelPrice));
        }
        if (inlineFuelCalcBinder != null) {
            inlineFuelCalcBinder.updateContext(getLastFullRefuelOdoKm(null), curSym);
        }
        if (refreshStations && etInlineFuelStation != null) {
            lookupStationsInto(etInlineFuelStation, tvInlineFuelStationHint, inlineFuelStationsRow,
                    getCachedRefuelsArray(), false, true);
        }
    }

    private void lookupStationsInto(final EditText etStation, final TextView tvHint,
                                    final LinearLayout chipsRow, final JSONArray refsHistory,
                                    final boolean forceRefresh, final boolean autoFillIfBlank) {
        if (etStation == null || chipsRow == null) return;
        double[] hintCoords = getBestFuelCoords();
        double[] resolved = SharedFuelStationFinder.resolveCoordinates(this, hintCoords[0], hintCoords[1]);
        if (forceRefresh && !SharedFuelStationFinder.isValidCoords(resolved[0], resolved[1])
                && checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED
                && checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
            pendingStationTarget = etStation;
            pendingStationHintTarget = tvHint;
            pendingStationChipsTarget = chipsRow;
            pendingStationRefsHistory = refsHistory;
            try {
                requestPermissions(new String[]{
                        Manifest.permission.ACCESS_FINE_LOCATION,
                        Manifest.permission.ACCESS_COARSE_LOCATION
                }, REQ_PERM_FUEL_LOC);
            } catch (Throwable ignored) {}
        }

        populateStationChips(chipsRow, etStation,
                SharedFuelStationFinder.extractRecentStations(refsHistory, 4));
        if (tvHint != null) {
            tvHint.setText(SharedFuelStationFinder.isValidCoords(resolved[0], resolved[1])
                    ? "Looking up nearest gas station to your location..."
                    : "Showing recent stations (connect to car or allow GPS for nearest pump)");
        }

        SharedFuelStationFinder.findStationsAsync(this, hintCoords[0], hintCoords[1], refsHistory, forceRefresh,
                new SharedFuelStationFinder.Callback() {
                    @Override public void onResult(SharedFuelStationFinder.LookupResult res) {
                        if (isFinishing() || isDestroyed()) return;
                        populateStationChips(chipsRow, etStation, res.stations);
                        String curSt = etStation.getText().toString().trim();
                        boolean blankOrAuto = curSt.isEmpty() || "Auto-Detected".equalsIgnoreCase(curSt);
                        SharedFuelStationFinder.StationCandidate top = res.stations.isEmpty() ? null : res.stations.get(0);
                        if (autoFillIfBlank && blankOrAuto && top != null && top.fromMap && top.distanceM <= 2000.0) {
                            etStation.setText(top.name);
                            if (tvHint != null) {
                                tvHint.setText("Auto-selected nearest: " + top.displayChip());
                            }
                        } else if (tvHint != null) {
                            if (top != null && top.fromMap) {
                                tvHint.setText("Nearest: " + top.displayChip() + " · tap any chip below");
                            } else if (!res.stations.isEmpty()) {
                                tvHint.setText("Recent stations — tap to fill");
                            } else if (!res.hasCoords) {
                                tvHint.setText("No GPS fix yet — tap 📍 Nearest to enable location or type station");
                            } else {
                                tvHint.setText("No mapped stations nearby — type station name");
                            }
                        }
                    }
                });
    }

    private void populateStationChips(LinearLayout chipsRow, final EditText target,
                                      List<SharedFuelStationFinder.StationCandidate> items) {
        if (chipsRow == null || target == null) return;
        chipsRow.removeAllViews();
        if (items == null) return;
        for (int i = 0; i < items.size(); i++) {
            final SharedFuelStationFinder.StationCandidate sc = items.get(i);
            Button chip = chipBtn(sc.displayChip(), sc.fromMap && i == 0 ? 0xFF065F46 : 0xFF1E293B,
                    new View.OnClickListener() {
                        @Override public void onClick(View v) {
                            target.setText(sc.name);
                            target.setSelection(sc.name.length());
                        }
                    });
            chip.setTextSize(11);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, dp(32));
            if (i > 0) lp.leftMargin = dp(6);
            chipsRow.addView(chip, lp);
        }
    }

    private void submitInlineServiceForm() {
        try {
            String rawTitle = etInlineSvcTitle.getText().toString().trim();
            double costVal = parseD(etInlineSvcCost.getText().toString(), 0);
            String notes = etInlineSvcNotes.getText().toString().trim();
            if (rawTitle.isEmpty() && costVal <= 0 && notes.isEmpty()) {
                Toast.makeText(this, "Enter service title, cost, or notes", Toast.LENGTH_SHORT).show();
                return;
            }
            if (rawTitle.isEmpty()) rawTitle = "Maintenance Note";
            if (rawTitle.length() > 200) rawTitle = rawTitle.substring(0, 200);
            if (notes.length() > 1500) notes = notes.substring(0, 1500);

            String dtStr = etInlineSvcDate.getText().toString().trim();
            long chosenTs = System.currentTimeMillis();
            if (!dtStr.isEmpty()) {
                try {
                    Date parsedD = new SimpleDateFormat("yyyy-MM-dd", Locale.US).parse(dtStr);
                    if (parsedD != null) {
                        java.util.Calendar c = java.util.Calendar.getInstance();
                        c.setTime(parsedD);
                        c.set(java.util.Calendar.HOUR_OF_DAY, 12);
                        chosenTs = c.getTimeInMillis();
                    }
                } catch (Throwable ignored) {}
            }
            double odoVal = parseD(etInlineSvcOdo.getText().toString(), 0);
            if (odoVal <= 0.0) odoVal = estimateOdoForDateStr(dtStr, latestOdometerKm);

            JSONObject payload = new JSONObject();
            payload.put("ts", chosenTs);
            payload.put("category", String.valueOf(spInlineSvcCat.getSelectedItem()));
            payload.put("title", rawTitle);
            payload.put("cost", costVal);
            payload.put("odometerKm", odoVal);
            payload.put("nextDueKm", parseD(etInlineSvcDue.getText().toString(), 0));
            payload.put("notes", notes);
            payload.put("photoPath", inlineReceiptPath);
            postGarageCmd("/api/expense/add", payload, "Service log saved!");

            etInlineSvcTitle.setText("");
            etInlineSvcCost.setText("");
            etInlineSvcDue.setText("");
            etInlineSvcNotes.setText("");
            inlineReceiptPath = "";
            if (tvInlineReceiptLbl != null) tvInlineReceiptLbl.setText("Receipt: None attached");
        } catch (Throwable ignored) {}
    }

    private View buildSyncTab() {
        ScrollView sv = new ScrollView(this);
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(dp(14), dp(12), dp(14), dp(18));
        sv.addView(col);

        LinearLayout backRow = row2();
        backRow.setGravity(Gravity.CENTER_VERTICAL);
        TextView sHdr = new TextView(this);
        sHdr.setText("SYNC, CLOUD & SETTINGS");
        sHdr.setTextColor(ACCENT_CYAN);
        sHdr.setTextSize(12);
        sHdr.setTypeface(Typeface.DEFAULT_BOLD);
        backRow.addView(sHdr, new LinearLayout.LayoutParams(0, -2, 1f));
        backRow.addView(chipBtn("\u2190 Back to Car", 0xFF152033, new View.OnClickListener() {
            @Override public void onClick(View v) { switchTab(TAB_DRIVE); }
        }), new LinearLayout.LayoutParams(-2, dp(34)));
        col.addView(backRow, cardLp(0));

        // Transport Mode + Host Card
        LinearLayout hostCard = cardLayout();
        TextView hTitle = new TextView(this);
        hTitle.setText("CONNECTION TRANSPORT (AUTO WI-FI -> BLUETOOTH FALLBACK)");
        hTitle.setTextColor(ACCENT_CYAN);
        hTitle.setTextSize(11);
        hTitle.setTypeface(Typeface.DEFAULT_BOLD);
        hostCard.addView(hTitle);

        btnTransportMode = actionBtn("", ACCENT_BLUE, new View.OnClickListener() {
            @Override public void onClick(View v) {
                int cur = AssistantApiClient.getTransportMode(MainActivity.this);
                int next = (cur + 1) % 3;
                AssistantApiClient.setTransportMode(MainActivity.this, next);
                refreshSyncStatus();
                fetchLiveAsync();
            }
        });
        hostCard.addView(btnTransportMode, cardLp(dp(8)));

        etHostIp = new EditText(this);
        etHostIp.setHint("e.g. 192.168.43.1 (Hotspot) or 100.x.x.x (Tailscale)");
        etHostIp.setText(AssistantApiClient.getEffectiveHost(this));
        etHostIp.setTextColor(Color.WHITE);
        etHostIp.setHintTextColor(0xFF64748B);
        etHostIp.setSingleLine(true);
        hostCard.addView(etHostIp);

        LinearLayout hBtns = row2();
        hBtns.addView(actionBtn("Auto-Discover", ACCENT_BLUE, new View.OnClickListener() {
            @Override public void onClick(View v) { autoDiscoverAsync(); }
        }), btnLp(0));
        hBtns.addView(actionBtn("Save Host IP", ACCENT_GREEN, new View.OnClickListener() {
            @Override public void onClick(View v) {
                String ip = etHostIp.getText().toString().trim();
                AssistantApiClient.saveHost(MainActivity.this, ip);
                Toast.makeText(MainActivity.this, "Saved " + ip, Toast.LENGTH_SHORT).show();
                fetchLiveAsync();
            }
        }), btnLp(dp(8)));
        hostCard.addView(hBtns, cardLp(dp(8)));
        col.addView(hostCard, cardLp(0));

        // Remote Access Relay
        LinearLayout relayCard = cardLayout();
        TextView rTitle = new TextView(this);
        rTitle.setText("REMOTE CAR ACCESS (4G / CELLULAR)");
        rTitle.setTextColor(0xFFC084FC);
        rTitle.setTextSize(11);
        rTitle.setTypeface(Typeface.DEFAULT_BOLD);
        relayCard.addView(rTitle);

        tvRelayStatus = new TextView(this);
        tvRelayStatus.setTextColor(0xFFE2E8F0);
        tvRelayStatus.setTextSize(12);
        tvRelayStatus.setPadding(0, dp(6), 0, dp(6));
        relayCard.addView(tvRelayStatus);

        etRelayKey = new EditText(this);
        etRelayKey.setHint("Pairing Key (syncs automatically on car Wi-Fi)");
        etRelayKey.setText(RemoteRelayClient.getPairingKey(this));
        etRelayKey.setTextColor(Color.WHITE);
        etRelayKey.setHintTextColor(0xFF64748B);
        etRelayKey.setSingleLine(true);
        relayCard.addView(etRelayKey);

        etRelayBroker = new EditText(this);
        etRelayBroker.setHint("Relay Server (leave 'auto')");
        etRelayBroker.setText(RemoteRelayClient.getBrokerSpec(this));
        etRelayBroker.setTextColor(0xFFCBD5E1);
        etRelayBroker.setHintTextColor(0xFF64748B);
        etRelayBroker.setSingleLine(true);
        relayCard.addView(etRelayBroker);

        LinearLayout rBtns = row2();
        rBtns.addView(actionBtn("Connect Remotely", 0xFF7C3AED, new View.OnClickListener() {
            @Override public void onClick(View v) {
                RemoteRelayClient.savePairingKey(MainActivity.this, etRelayKey.getText().toString().trim());
                RemoteRelayClient.saveBrokerSpec(MainActivity.this, etRelayBroker.getText().toString().trim());
                RemoteRelayClient.getInstance().restartIfConfigured(MainActivity.this);
                Toast.makeText(MainActivity.this, "Connecting remote link...", Toast.LENGTH_SHORT).show();
                refreshSyncStatus();
            }
        }), btnLp(0));
        rBtns.addView(actionBtn("Copy Key", 0xFF1E293B, new View.OnClickListener() {
            @Override public void onClick(View v) {
                String k = etRelayKey.getText().toString().trim();
                ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
                if (cm != null && !k.isEmpty()) {
                    cm.setPrimaryClip(ClipData.newPlainText("PassatB7 Key", k));
                    Toast.makeText(MainActivity.this, "Copied Pairing Key", Toast.LENGTH_SHORT).show();
                }
            }
        }), btnLp(dp(8)));
        relayCard.addView(rBtns, cardLp(dp(8)));

        btnSentryToggle = actionBtn("", 0xFF047857, new View.OnClickListener() {
            @Override public void onClick(View v) {
                RemoteRelayClient.setSentryEnabled(MainActivity.this, !RemoteRelayClient.isSentryEnabled(MainActivity.this));
                refreshSyncStatus();
            }
        });
        relayCard.addView(btnSentryToggle, cardLp(dp(8)));
        col.addView(relayCard, cardLp(dp(12)));

        // Backups & Software Updates Card
        LinearLayout updCard = cardLayout();
        TextView updTitle = new TextView(this);
        updTitle.setText("BACKUPS & APP UPDATES");
        updTitle.setTextColor(ACCENT_GREEN);
        updTitle.setTextSize(11);
        updTitle.setTypeface(Typeface.DEFAULT_BOLD);
        updCard.addView(updTitle);

        LinearLayout bkRow = row2();
        bkRow.addView(actionBtn("Export Backup File", 0xFF0F766E, new View.OnClickListener() {
            @Override public void onClick(View v) { exportFullBackupAsync(); }
        }), btnLp(0));
        bkRow.addView(actionBtn("Restore from File", 0xFF334155, new View.OnClickListener() {
            @Override public void onClick(View v) {
                Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
                i.addCategory(Intent.CATEGORY_OPENABLE);
                i.setType("*/*");
                try { startActivityForResult(i, REQ_BACKUP_RESTORE); } catch (Throwable ignored) {}
            }
        }), btnLp(dp(8)));
        updCard.addView(bkRow, cardLp(dp(8)));
        updCard.addView(actionBtn("Check for Updates (v" + com.passatb7.BuildStamp.VERSION_NAME + ")", 0xFF1D4ED8, new View.OnClickListener() {
            @Override public void onClick(View v) { checkAndShowOtaDialog(true); }
        }), cardLp(dp(8)));
        col.addView(updCard, cardLp(dp(12)));

        // Cloud Account & Sync Card
        LinearLayout fbCard = cardLayout();
        TextView fbTitle = new TextView(this);
        fbTitle.setText("CLOUD ACCOUNT & WEB DASHBOARD");
        fbTitle.setTextColor(0xFFFB923C);
        fbTitle.setTextSize(11);
        fbTitle.setTypeface(Typeface.DEFAULT_BOLD);
        fbCard.addView(fbTitle);

        tvFirebaseStatus = new TextView(this);
        tvFirebaseStatus.setTextColor(0xFFE2E8F0);
        tvFirebaseStatus.setTextSize(12);
        tvFirebaseStatus.setPadding(0, dp(6), 0, dp(6));
        fbCard.addView(tvFirebaseStatus);

        LinearLayout fbBtns = row2();
        fbBtns.addView(actionBtn("Cloud Account", 0xFFEA580C, new View.OnClickListener() {
            @Override public void onClick(View v) { showFirebaseAuthDialog(); }
        }), btnLp(0));
        fbBtns.addView(actionBtn("Sync & Web Dashboard", ACCENT_BLUE, new View.OnClickListener() {
            @Override public void onClick(View v) { syncAndOpenFirebaseWeb(); }
        }), btnLp(dp(8)));
        fbCard.addView(fbBtns, cardLp(dp(4)));

        LinearLayout fbCarBtns = row2();
        fbCarBtns.addView(actionBtn("Backup Car -> Cloud", 0xFF047857, new View.OnClickListener() {
            @Override public void onClick(View v) { triggerHeadunitCloudBackupOrRestore(false); }
        }), btnLp(0));
        fbCarBtns.addView(actionBtn("Restore Car <- Cloud", 0xFF334155, new View.OnClickListener() {
            @Override public void onClick(View v) { triggerHeadunitCloudBackupOrRestore(true); }
        }), btnLp(dp(8)));
        fbCard.addView(fbCarBtns, cardLp(dp(6)));
        col.addView(fbCard, cardLp(dp(12)));

        // Notification Bubble Forwarder + VoIP Call Sync
        LinearLayout syncCard = cardLayout();
        TextView sTitle = new TextView(this);
        sTitle.setText("NOTIFICATION BUBBLES & VOIP CALL SYNC (BLUETOOTH)");
        sTitle.setTextColor(ACCENT_CYAN);
        sTitle.setTextSize(11);
        sTitle.setTypeface(Typeface.DEFAULT_BOLD);
        syncCard.addView(sTitle);

        tvSyncStatus = new TextView(this);
        tvSyncStatus.setTextColor(0xFFE2E8F0);
        tvSyncStatus.setTextSize(13);
        tvSyncStatus.setPadding(0, dp(8), 0, dp(10));
        syncCard.addView(tvSyncStatus);

        btnNotifFwd = actionBtn("", ACCENT_GREEN, new View.OnClickListener() {
            @Override public void onClick(View v) {
                CarDispatcher.setNotifForwardEnabled(MainActivity.this,
                        !CarDispatcher.isNotifForwardEnabled(MainActivity.this));
                refreshSyncStatus();
            }
        });
        syncCard.addView(btnNotifFwd, cardLp(dp(4)));

        syncCard.addView(actionBtn("1. Enable Notification Access", ACCENT_BLUE, new View.OnClickListener() {
            @Override public void onClick(View v) {
                startActivity(new Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS));
            }
        }), cardLp(dp(8)));
        syncCard.addView(actionBtn("2. Select Paired Car Headunit (Bluetooth)", 0xFF1E293B, new View.OnClickListener() {
            @Override public void onClick(View v) { pickHeadunitBtDevice(); }
        }), cardLp(dp(8)));

        LinearLayout testRow = row2();
        testRow.addView(actionBtn("Test Bubble Notif", 0xFF0284C7, new View.OnClickListener() {
            @Override public void onClick(View v) {
                CarDispatcher.sendNotificationAsync(MainActivity.this, "com.whatsapp", "WhatsApp",
                        "Passat B7 Test", "Floating notification bubble works over Bluetooth!", System.currentTimeMillis());
                Toast.makeText(MainActivity.this, "Sent test Notification Bubble!", Toast.LENGTH_SHORT).show();
            }
        }), btnLp(0));
        testRow.addView(actionBtn("Test Messenger Call", ACCENT_GREEN, new View.OnClickListener() {
            @Override public void onClick(View v) {
                CarDispatcher.sendAsync(MainActivity.this, "Messenger", "Test Caller (Phone)", "", "RINGING");
                Toast.makeText(MainActivity.this, "Sent test VoIP call modal!", Toast.LENGTH_SHORT).show();
            }
        }), btnLp(dp(8)));
        syncCard.addView(testRow, cardLp(dp(8)));

        col.addView(syncCard, cardLp(dp(12)));

        // Synced Offline Headunit Event Logs
        LinearLayout logCard = cardLayout();
        LinearLayout lh = row2();
        lh.setGravity(Gravity.CENTER_VERTICAL);
        TextView lTitle = new TextView(this);
        lTitle.setText("HEADUNIT LOCAL LOGS (GROUPED)");
        lTitle.setTextColor(ACCENT_CYAN);
        lTitle.setTextSize(11);
        lTitle.setTypeface(Typeface.DEFAULT_BOLD);
        lh.addView(lTitle, new LinearLayout.LayoutParams(0, -2, 1f));
        lh.addView(chipBtn("+ All", 0xFF1E293B, new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (cacheDb != null) {
                    expandedGroups.addAll(LogGroupHelper.collectAllGroupKeys(jsonArrayToList(cacheDb.getCachedLogs(150)), "L:", "ts"));
                    refreshSyncStatus();
                }
            }
        }), new LinearLayout.LayoutParams(-2, dp(28)));
        Button bFoldLog = chipBtn("- Fold", 0xFF1E293B, new View.OnClickListener() {
            @Override public void onClick(View v) {
                removeKeysWithPrefix("L:");
                refreshSyncStatus();
            }
        });
        LinearLayout.LayoutParams lflp = new LinearLayout.LayoutParams(-2, dp(28));
        lflp.leftMargin = dp(5);
        lh.addView(bFoldLog, lflp);
        Button bSyncNow = chipBtn("Sync", ACCENT_BLUE, new View.OnClickListener() {
            @Override public void onClick(View v) {
                triggerAutoSync(AssistantApiClient.getEffectiveHost(MainActivity.this), true);
            }
        });
        LinearLayout.LayoutParams lslp = new LinearLayout.LayoutParams(-2, dp(28));
        lslp.leftMargin = dp(5);
        lh.addView(bSyncNow, lslp);
        logCard.addView(lh);

        tvSyncedLogs = new TextView(this);
        tvSyncedLogs.setTextColor(0xFFCBD5E1);
        tvSyncedLogs.setTextSize(11);
        tvSyncedLogs.setTypeface(Typeface.MONOSPACE);
        tvSyncedLogs.setPadding(0, dp(8), 0, dp(4));
        logCard.addView(tvSyncedLogs);

        syncLogsContainer = new LinearLayout(this);
        syncLogsContainer.setOrientation(LinearLayout.VERTICAL);
        logCard.addView(syncLogsContainer, new LinearLayout.LayoutParams(-1, -2));
        col.addView(logCard, cardLp(dp(12)));
        return sv;
    }

    private void switchTab(int idx) {
        currentTab = idx;
        for (int i = 0; i < tabPages.length; i++) {
            tabPages[i].setVisibility(i == idx ? View.VISIBLE : View.GONE);
        }
        int activeNav = (idx == TAB_DRIVE) ? 0
                : ((idx == TAB_MAP || idx == TAB_CAM) ? 1
                : (idx == TAB_DIAGNOSTICS ? 2
                : (idx == TAB_SERVICE ? 3 : -1)));
        for (int i = 0; i < bottomNavItems.length; i++) {
            CompanionUi.styleBottomNavItem(this, bottomNavItems[i], i == activeNav);
        }
        if (btnHeaderSettings != null) {
            boolean inSync = (idx == TAB_SYNC);
            btnHeaderSettings.setBackground(CompanionUi.rippleRect(this,
                    inSync ? ACCENT_BLUE : 0xFF121C2D, 0x44FFFFFF, 11f,
                    inSync ? ACCENT_CYAN : CompanionUi.STROKE_SUBTLE, 1f));
        }
        if (idx == TAB_MAP) CompanionUi.selectSegment(this, mapCamSegMap, 0);
        if (idx == TAB_CAM) CompanionUi.selectSegment(this, mapCamSegCam, 1);
        if (idx == TAB_MAP) {
            refreshTripsAsync();
            if (lastGarageObj == null) refreshGarageAsync();
            refreshGeofencesAsync();
        } else if (mapWeb != null) {
            MapWebHelper.pausePlay(mapWeb);
        }
        if (idx == TAB_CAM) {
            refreshDvrListAsync();
            refreshLastParkSnapPreview();
        } else if (mjpegView != null) {
            mjpegView.stopStream();
        }
        if (idx == TAB_SERVICE) {
            refreshGarageAsync();
            if (activeServiceForm == 1) ensureInlineFuelDefaults(true);
        }
        if (idx == TAB_DIAGNOSTICS) refreshCloudDiagnosticsAsync();
        if (idx == TAB_SYNC) {
            refreshSyncStatus();
            refreshCloudDiagnosticsAsync();
        }
    }

    private void fetchLiveAsync() {
        if (!liveFetchInFlight.compareAndSet(false, true)) return;
        final String host = AssistantApiClient.getEffectiveHost(this);
        if (ioPool.isShutdown()) {
            liveFetchInFlight.set(false);
            return;
        }
        ioPool.execute(new Runnable() {
            @Override
            public void run() {
                try {
                    String activeHost = host;
                    JSONObject d = AssistantApiClient.fetchLive(MainActivity.this, activeHost);
                    if (d == null && AssistantApiClient.getTransportMode(MainActivity.this) != AssistantApiClient.MODE_BT_ONLY) {
                        long now = System.currentTimeMillis();
                        if (now - lastAutoDiscoverMs >= 15000L) {
                            lastAutoDiscoverMs = now;
                            String found = AssistantApiClient.autoDiscoverHost(MainActivity.this);
                            if (!TextUtils.isEmpty(found) && !found.equals(activeHost)) {
                                activeHost = found;
                                d = AssistantApiClient.fetchLive(MainActivity.this, activeHost);
                            }
                        }
                        if (d == null && FirebaseCloudClient.isSignedIn(MainActivity.this)
                                && (now - lastCloudLiveFetchMs) >= 15000L) {
                            lastCloudLiveFetchMs = now;
                            JSONObject fbLive = FirebaseCloudClient.getUserDoc(MainActivity.this, "telemetry/live");
                            if (fbLive != null && fbLive.length() > 0) {
                                try { fbLive.put("_fromCloudLive", true); } catch (Throwable ignored) {}
                                d = fbLive;
                            }
                        }
                    }
                    final String finalHost = activeHost;
                    final JSONObject finalData = d;
                    handler.post(new Runnable() {
                        @Override public void run() {
                            if (isFinishing() || isDestroyed()) return;
                            if (finalData != null && etHostIp != null && !finalHost.equals(etHostIp.getText().toString().trim())) {
                                etHostIp.setText(finalHost);
                            }
                            applyLiveData(finalHost, finalData);
                        }
                    });
                } finally {
                    liveFetchInFlight.set(false);
                }
            }
        });
    }

    private void restoreCachedOfflineState() {
        try {
            String liveStr = cacheDb.getMeta("last_live_json", "");
            if (!TextUtils.isEmpty(liveStr)) {
                applyLiveData(AssistantApiClient.getEffectiveHost(this), new JSONObject(liveStr), true);
            }
            JSONArray cachedTrips = cacheDb.getCachedTrips();
            if (cachedTrips.length() > 0) renderTrips(cachedTrips);
            JSONObject cachedGar = cacheDb.getCachedGarage();
            if (cachedGar != null) renderGarage(cachedGar);
        } catch (Throwable ignored) {}
    }

    private void triggerAutoSync(final String host, final boolean showToast) {
        long now = System.currentTimeMillis();
        if (syncingNow) return;
        if (!showToast && (now - lastSyncTryMs) < 20000L) return;
        syncingNow = true;
        lastSyncTryMs = now;
        new Thread(new Runnable() {
            @Override public void run() {
                try {
                    final boolean fbOn = FirebaseCloudClient.isSignedIn(MainActivity.this);
                    for (PhoneCacheDb.PendingOp op : cacheDb.getPendingOps()) {
                        boolean ok = false;
                        boolean permanentErr = false;
                        try {
                            if (op.path != null && op.path.startsWith("fb_patch_mask:")) {
                                if (fbOn) {
                                    String rest = op.path.substring(14);
                                    int sep = rest.indexOf(':');
                                    if (sep > 0) {
                                        String[] masks = rest.substring(0, sep).split(",");
                                        String rel = rest.substring(sep + 1);
                                        ok = FirebaseCloudClient.patchUserDoc(MainActivity.this, rel, new JSONObject(op.payload), masks);
                                        int code = FirebaseCloudClient.getLastHttpCode();
                                        if (!ok && (code == 400 || code == 403)) permanentErr = true;
                                    } else {
                                        permanentErr = true;
                                    }
                                }
                            } else if (op.path != null && op.path.startsWith("fb_patch:")) {
                                if (fbOn) {
                                    ok = FirebaseCloudClient.patchUserDoc(MainActivity.this, op.path.substring(9), new JSONObject(op.payload));
                                    int code = FirebaseCloudClient.getLastHttpCode();
                                    if (!ok && (code == 400 || code == 403)) permanentErr = true;
                                }
                            } else if (op.path != null && op.path.startsWith("fb_delete:")) {
                                if (fbOn) {
                                    ok = FirebaseCloudClient.deleteUserDoc(MainActivity.this, op.path.substring(10));
                                }
                            } else {
                                JSONObject res = AssistantApiClient.postJson(MainActivity.this, host, op.path, new JSONObject(op.payload));
                                ok = res != null && (res.optBoolean("ok", false)
                                        || ("/api/vehicle/profile".equals(op.path) && (res.has("makeModel") || res.has("updatedMs"))));
                            }
                        } catch (org.json.JSONException badJson) {
                            permanentErr = true;
                        } catch (Throwable ignored) {}
                        if (ok || permanentErr || op.attempts >= 20) {
                            cacheDb.deletePendingOp(op.id);
                        } else {
                            cacheDb.bumpPendingAttempt(op.id, "http:" + FirebaseCloudClient.getLastHttpCode());
                        }
                    }

                    if (fbOn) {
                        int syncedCount = 0;
                        boolean anyCloudOk = false;
                        long lastPullMs = 0L;
                        try { lastPullMs = Long.parseLong(cacheDb.getMeta("last_cloud_pull_ms", "0")); } catch (Throwable ignored) {}
                        boolean fullPull = showToast || lastPullMs <= 0L || (System.currentTimeMillis() - lastPullMs) >= 1800_000L;
                        long safeSinceMs = Math.max(0L, lastPullMs - 120_000L);
                        JSONArray cTrips = fullPull
                                ? FirebaseCloudClient.listUserCollectionStrict(MainActivity.this, "trips", 5000)
                                : FirebaseCloudClient.listUserCollectionIncrementalStrict(MainActivity.this, "trips", safeSinceMs, 200);
                        long maxPullTripUpd = lastPullMs;
                        if (cTrips != null) {
                            if (fullPull) cacheDb.replaceTripsFromCloud(cTrips);
                            else cacheDb.upsertTripsDeltaFromCloud(cTrips);
                            syncedCount = cTrips.length();
                            for (int ti = 0; ti < cTrips.length(); ti++) {
                                JSONObject to = cTrips.optJSONObject(ti);
                                if (to != null) {
                                    long u = to.optLong("updatedMs", 0L);
                                    if (u > maxPullTripUpd) maxPullTripUpd = u;
                                }
                            }
                            anyCloudOk = true;
                        }
                        JSONObject fg = fetchCloudGarageSnapshot();
                        if (fg != null) {
                            cacheDb.cacheGarage(fg);
                            anyCloudOk = true;
                        }
                        JSONObject ft = FirebaseCloudClient.getUserDoc(MainActivity.this, "profile/tires");
                        JSONObject fd = FirebaseCloudClient.getUserDoc(MainActivity.this, "profile/docs");
                        JSONArray gz = FirebaseCloudClient.listUserCollectionStrict(MainActivity.this, "geofences", 100);
                        if (gz != null) {
                            cacheDb.saveCachedGeofences(gz);
                            anyCloudOk = true;
                        }
                        JSONArray evs = FirebaseCloudClient.listUserCollectionOrderedStrict(MainActivity.this, "event_logs", "ts", true, 120);
                        if (evs != null) {
                            cacheDb.replaceLogsFromCloud(evs);
                            anyCloudOk = true;
                        }
                        JSONArray dtcs = FirebaseCloudClient.listUserCollectionOrderedStrict(MainActivity.this, "dtc_history", "ts", true, 40);
                        if (dtcs != null) {
                            cacheDb.replaceDtcFromCloud(dtcs);
                            anyCloudOk = true;
                        }
                        JSONArray dpfs = FirebaseCloudClient.listUserCollectionOrderedStrict(MainActivity.this, "dpf_regens", "startMs", true, 25);
                        if (dpfs != null) {
                            cacheDb.replaceDpfFromCloud(dpfs);
                            anyCloudOk = true;
                        }
                        JSONArray perfs = FirebaseCloudClient.listUserCollectionOrderedStrict(MainActivity.this, "perf_runs", "ts", true, 40);
                        if (perfs != null) {
                            saveCachedPerfWithTotals(fg, perfs);
                            anyCloudOk = true;
                        }
                        JSONArray hz = FirebaseCloudClient.listUserCollectionStrict(MainActivity.this, "hazards", 200);
                        if (hz != null) cacheDb.putMeta("hazards_json", hz.toString());
                        JSONArray drvs = FirebaseCloudClient.listUserCollectionStrict(MainActivity.this, "drivers", 50);
                        if (drvs != null) cacheDb.putMeta("drivers_json", drvs.toString());
                        FirebaseCloudClient.syncGarageAndTripsToCloud(MainActivity.this, cacheDb);
                        if (anyCloudOk) {
                            long wNow = System.currentTimeMillis();
                            cacheDb.putMeta("last_phone_sync_wall", String.valueOf(wNow));
                            if (cTrips != null && maxPullTripUpd > 0L && (fullPull || cTrips.length() < 200)) {
                                cacheDb.putMeta("last_cloud_pull_ms", String.valueOf(maxPullTripUpd));
                            }
                        }
                        final int finalCount = syncedCount;
                        final JSONObject finalTires = ft;
                        final JSONObject finalDocs = fd;
                        handler.post(new Runnable() {
                            @Override public void run() {
                                JSONObject latestGar = cacheDb.getCachedGarage();
                                if (latestGar != null) lastGarageObj = latestGar;
                                if (currentTab == TAB_MAP) {
                                    renderTrips(cacheDb.getCachedTrips());
                                    if (mapWeb != null) MapWebHelper.showGeofences(mapWeb, cacheDb.getCachedGeofences());
                                }
                                if (currentTab == TAB_SERVICE) {
                                    renderGarage(latestGar);
                                    if (finalTires != null || finalDocs != null) renderTiresAndDocsCard(finalTires, finalDocs);
                                }
                                if (currentTab == TAB_SYNC) refreshSyncStatus();
                                if (showToast) {
                                    Toast.makeText(MainActivity.this, "Synced " + finalCount + " trips + logs + garage from Firebase", Toast.LENGTH_SHORT).show();
                                }
                            }
                        });
                    } else {
                        CallLogSyncHelper.syncBlocking(MainActivity.this, showToast);
                        long since = cacheDb.getLastSyncMs();
                        final JSONObject sync = AssistantApiClient.fetchSync(MainActivity.this, host, since);
                        if (sync != null) {
                            cacheDb.applySyncPayload(sync);
                            handler.post(new Runnable() {
                                @Override public void run() {
                                    JSONObject latestGar = cacheDb.getCachedGarage();
                                    if (latestGar != null) lastGarageObj = latestGar;
                                    if (currentTab == TAB_MAP) renderTrips(cacheDb.getCachedTrips());
                                    if (currentTab == TAB_SERVICE) renderGarage(latestGar);
                                    if (currentTab == TAB_SYNC) refreshSyncStatus();
                                    if (showToast) {
                                        int n = sync.optJSONArray("trips") != null ? sync.optJSONArray("trips").length() : 0;
                                        Toast.makeText(MainActivity.this, "Synced " + n + " trips + logs + garage", Toast.LENGTH_SHORT).show();
                                    }
                                }
                            });
                        }
                    }
                } catch (Throwable ignored) {
                } finally {
                    syncingNow = false;
                }
            }
        }).start();
    }

    private void applyLiveData(String host, JSONObject d) {
        applyLiveData(host, d, false);
    }

    private void applyLiveData(String host, JSONObject d, boolean fromCache) {
        if (d == null) {
            wasConnected = false;
            String ls = cacheDb != null ? cacheDb.getMeta("last_phone_sync_wall", "") : "";
            String badge = "OFFLINE";
            if (!TextUtils.isEmpty(ls)) {
                try { badge = "CACHED"; } catch (Throwable ignored) {}
            }
            setPill(tvHeaderConn, badge, 0xFF3F1D2B, 0xFFFCA5A5);
            speedGauge.update(0f, 0f, -1, "P", "Parked / Offline", false);
            if (tvDriveRpmVal != null) { tvDriveRpmVal.setText("-- RPM"); tvDriveRpmSub.setText("P · Offline"); }
            if (tvDriveDsgVal != null) { tvDriveDsgVal.setText("-- °C"); tvDriveDsgSub.setText("DQ250 Standby"); }
            if (tvDriveEgtVal != null) { tvDriveEgtVal.setText("-- °C"); tvDriveEgtSub.setText("Exhaust Standby"); }
            if (tvDriveDpfVal != null) { tvDriveDpfVal.setText("-- g"); tvDriveDpfSub.setText("DPF Standby"); }
            return;
        }
        if (!fromCache && !d.optBoolean("_fromCloudLive", false)) {
            final String liveSnapStr = d.toString();
            if (!ioPool.isShutdown()) {
                ioPool.execute(new Runnable() {
                    @Override public void run() { if (cacheDb != null) cacheDb.putMeta("last_live_json", liveSnapStr); }
                });
            }
            if (!wasConnected || (System.currentTimeMillis() - lastSyncTryMs) >= 180_000L) {
                wasConnected = true;
                triggerAutoSync(host, false);
            }
            String tr = AssistantApiClient.sLastTransport;
            int pillBg = AssistantApiClient.sUsingRelay ? 0xFF4C1D95
                    : (AssistantApiClient.sUsingBluetooth ? 0xFF1E3A8A : 0xFF064E3B);
            int pillFg = AssistantApiClient.sUsingRelay ? 0xFFE9D5FF
                    : (AssistantApiClient.sUsingBluetooth ? 0xFF93C5FD : 0xFF6EE7B7);
            setPill(tvHeaderConn, tr, pillBg, pillFg);
        } else if (d.optBoolean("_fromCloudLive", false)) {
            final String liveSnapStr = d.toString();
            if (!ioPool.isShutdown()) {
                ioPool.execute(new Runnable() {
                    @Override public void run() { if (cacheDb != null) cacheDb.putMeta("last_live_json", liveSnapStr); }
                });
            }
            setPill(tvHeaderConn, "CLOUD LIVE", 0xFF1E3A8A, 0xFF93C5FD);
        } else {
            setPill(tvHeaderConn, "CACHED SNAPSHOT", 0xFF334155, 0xFFE2E8F0);
        }

        float volt = (float) d.optDouble("volt", -1.0);
        if (volt > 1f) {
            setPill(tvHeaderVolt, String.format(Locale.US, "%.1f V", volt),
                    volt < 11.8f ? 0xFF7F1D1D : 0xFF151E2E, volt < 11.8f ? 0xFFFCA5A5 : ACCENT_GREEN);
        } else {
            setPill(tvHeaderVolt, "-- V", 0xFF151E2E, TEXT_MUTED);
        }

        float spd = (float) d.optDouble("speed", 0.0);
        float maxSpd = (float) d.optDouble("tripMaxSpeed", 0.0);
        float avgSpd = (float) d.optDouble("tripAvgSpeed", 0.0);
        double tripKm = d.optDouble("tripKm", 0.0);
        long durSec = d.optLong("tripDurationSec", 0L);
        int rpm = d.optInt("rpm", -1);
        int estGear = d.optInt("estGear", 0);
        int canGear = d.optInt("canGear", -1);
        float ratio = (float) d.optDouble("gearRatio", 0.0);
        String shiftHint = d.optString("shiftHint", "P");
        String gearLabel = estGear > 0 ? ("D" + estGear) : gearLabel(canGear);

        speedGauge.update(spd, maxSpd, rpm, gearLabel,
                estGear > 0 ? String.format(Locale.US, "Ratio %.2f · %s", ratio, shiftHint) : "2.0 TDI 130kW DQ250", true);

        if (tvHeroStatus != null) {
            boolean valetNow = d.optBoolean("valetActive", false);
            String zoneNow = d.optString("activeGeofence", "");
            String hStatus = spd >= 2.0f
                    ? String.format(Locale.US, "DRIVING %.0f km/h · %s", spd, gearLabel)
                    : (TextUtils.isEmpty(zoneNow) ? "PARKED · READY" : ("PARKED · " + zoneNow));
            if (valetNow) hStatus = "VALET · " + hStatus;
            int hBg = valetNow ? 0xFF4C1D95 : (spd >= 2.0f ? 0xFF064E3B : 0xFF0C4A6E);
            int hFg = valetNow ? 0xFFE9D5FF : (spd >= 2.0f ? 0xFF6EE7B7 : ACCENT_CYAN);
            setPill(tvHeroStatus, hStatus, hBg, hFg);
        }

        double estHp = d.optDouble("estHp", 0.0);
        double estNm = d.optDouble("estNm", 0.0);
        if (tvDriveRpmVal != null) {
            tvDriveRpmVal.setText(rpm >= 0 ? String.format(Locale.US, "%,d RPM", rpm) : "-- RPM");
            tvDriveRpmVal.setTextColor(rpm > 4000 ? ACCENT_RED : (rpm >= 1400 && rpm <= 2300 ? ACCENT_GREEN : ACCENT_CYAN));
            tvDriveRpmSub.setText((estGear > 0 ? String.format(Locale.US, "D%d (%.2f:1)", estGear, ratio) : gearLabel)
                    + (estHp >= 12 ? String.format(Locale.US, " · %.0fHP/%.0fNm", estHp, estNm) : (" · " + shiftHint)));
        }

        curSym = d.optString("currencySymbol", curSym);
        if (curSym.isEmpty()) curSym = "KM";
        if (d.optDouble("fuelPrice", 0.0) > 0.2) curFuelPrice = d.optDouble("fuelPrice");
        if (d.optDouble("fuelCalFactor", 0.0) > 0.5) curFuelCal = d.optDouble("fuelCalFactor");
        curGalaOn = d.optBoolean("galaEnabled", curGalaOn);
        curSpeedLimKmh = d.optInt("speedLimitWarnKmh", curSpeedLimKmh);
        curNavMixLvl = d.optInt("navMixLevel", curNavMixLvl);
        if (d.has("dockEnabled")) {
            lastDockState = d.optBoolean("dockEnabled", lastDockState);
            CompanionUi.updateQuickTile(this, tileSilv3rDrive,
                    lastDockState ? "ON · Active on car" : "OFF · Tap to show",
                    lastDockState, ACCENT_CYAN);
        }
        lastHudState = d.optBoolean("hudEnabled", lastHudState);
        lastTtsState = d.optBoolean("ttsEnabled", lastTtsState);
        if (btnHudToggle != null) btnHudToggle.setText("Headunit HUD: " + (lastHudState ? "ON" : "OFF"));
        if (btnTtsToggle != null) btnTtsToggle.setText("Voice Alerts: " + (lastTtsState ? "ON" : "OFF"));
        if (btnCamToggle != null) btnCamToggle.setText(mjpegView.isStreaming() ? "Stop Live" : "Connect Live");
        if (btnCamSentry != null) {
            boolean senAct = d.optBoolean("sentryActive", false);
            int senCnt = d.optInt("sentryFrameCount", 0);
            btnCamSentry.setText(senAct ? ("Park Guard (" + senCnt + ")") : "Park Guard");
        }
        if (mjpegView != null) {
            mjpegView.updateOverlays(d.optInt("canSteerDeg", 0), d.optString("canRadar", ""));
        }

        double instL100 = d.optDouble("instantFuelL100", -1.0);
        double fuelRateLh = d.optDouble("fuelRateLh", 0.0);
        double tripLiters = d.optDouble("tripFuelLiters", 0.0);
        double tripDrvL = d.optDouble("tripDriveFuelL", tripLiters);
        double tripIdlL = d.optDouble("tripIdleFuelL", 0.0);
        long drvSec = d.optLong("tripDriveSec", Math.max(0L, durSec - d.optLong("tripIdleSec", 0L)));
        long idlSec = d.optLong("tripIdleSec", 0L);

        int rng = d.optInt("canRangeKm", -1);
        double tankL = d.optDouble("tankLitersRemaining", -1.0);
        tvLiveFuel.setText((instL100 > 0 ? String.format(Locale.US, "%.1f L/100", instL100) : String.format(Locale.US, "%.2f L/h", fuelRateLh))
                + " · " + (rng >= 0 ? (rng + " km") : (tankL > 0 ? String.format(Locale.US, "%.0fL", tankL) : "--")));
        if (tvHeroRange != null) {
            tvHeroRange.setText(rng >= 0 ? (rng + " km") : (tankL > 0 ? String.format(Locale.US, "%.0f L", tankL) : "-- km"));
        }
        if (tvHeroDoors != null) {
            int dm = d.optInt("doorMask", 0);
            tvHeroDoors.setText(dm == 0 ? "All Closed" : "OPEN!");
            tvHeroDoors.setTextColor(dm == 0 ? ACCENT_GREEN : ACCENT_RED);
        }
        if (tvHeroClimate != null) {
            boolean acOn = d.optBoolean("acOn", false);
            double acL = d.optDouble("acLeftTemp", -1.0);
            double acR = d.optDouble("acRightTemp", -1.0);
            String outT = d.optString("canOutTemp", "");
            if (acOn && acL > 5.0) {
                tvHeroClimate.setText(String.format(Locale.US, "%.1f° / %.1f°", acL, acR > 5.0 ? acR : acL));
            } else if (!TextUtils.isEmpty(outT)) {
                tvHeroClimate.setText("Out " + outT);
            } else {
                tvHeroClimate.setText("AC Off");
            }
        }
        tvTripKm.setText(String.format(Locale.US, "%.1f km · %.0f km/h · %s", tripKm, avgSpd, formatDuration(durSec)));

        if (tvDriveIdleCard != null) {
            long idlePct = durSec > 0 ? Math.round((idlSec * 100.0) / durSec) : 0;
            double todL = d.optDouble("todayFuelLiters", 0.0);
            double todDrvL = d.optDouble("todayDriveFuelL", 0.0);
            double todIdlL = d.optDouble("todayIdleFuelL", 0.0);
            long todDrvS = d.optLong("todayDriveSec", 0L);
            long todIdlS = d.optLong("todayIdleSec", 0L);
            double allL = d.optDouble("totalFuelLiters", 0.0);
            double allIdlL = d.optDouble("totalIdleFuelL", 0.0);
            long allDrvS = d.optLong("totalDriveSec", 0L);
            long allIdlS = d.optLong("totalIdleSec", 0L);
            int score = d.optInt("tripDrivingScore", 100);
            int brk = d.optInt("tripHardBrakes", 0);
            int acc = d.optInt("tripHardAccels", 0);
            tvDriveIdleCard.setText(String.format(Locale.US,
                    "Trip: Drive %s (%.2f L)  |  Idle %s (%.2f L · %d%%)\n"
                    + "Today: %.2f L (Drv %s / %.2fL · Idl %s / %.2fL)\n"
                    + "All-Time: %.1f L (Drv %s · Idl %s / %.2f L)  |  Score %d/100 (%d↓ %d↑)",
                    formatDuration(drvSec), tripDrvL, formatDuration(idlSec), tripIdlL, idlePct,
                    todL, formatDuration(todDrvS), todDrvL, formatDuration(todIdlS), todIdlL,
                    allL, formatDuration(allDrvS), formatDuration(allIdlS), allIdlL,
                    score, brk, acc));
        }

        int doors = d.optInt("doorMask", 0);
        int hb = d.optInt("canHandbrake", -1);
        tvVoltCard.setText((volt > 1f ? String.format(Locale.US, "%.1f V", volt) : "-- V")
                + " · " + (doors == 0 ? "Closed" : "DOOR OPEN!") + (hb == 1 ? " (P)" : ""));
        tvVoltCard.setTextColor(doors != 0 ? ACCENT_RED : (volt > 1f && volt < 11.8f ? ACCENT_AMBER : 0xFFE2E8F0));

        float cool = (float) d.optDouble("coolantC", -999.0);
        double oilC = d.optDouble("obdOilTempC", -999.0);
        tvCoolantCard.setText((cool > -100f ? String.format(Locale.US, "%.0f°C", cool) : "--°C")
                + " · Oil " + (oilC > -100 ? String.format(Locale.US, "%.0f°C", oilC) : "--°C"));

        if (car3dWeb != null && doors != lastDoorMask) {
            lastDoorMask = doors;
            Car3DWebHelper.setDoorsState(car3dWeb, doors != 0);
        }

        String track = d.optString("mediaTrack", "");
        tvNowPlaying.setText(track.isEmpty() ? "Media: Idle" : ("Now Playing: " + track));

        double odo = d.optDouble("bestOdoKm", d.optDouble("latestOdometerKm", 0.0));
        double canMile = d.optDouble("canMileageKm", 0.0);
        if (canMile > odo) odo = canMile;
        if (odo > 0) {
            latestOdometerKm = odo;
            if (tvHeroOdo != null) {
                tvHeroOdo.setText(String.format(Locale.US, "%,.0f km", odo));
            }
            String odoStr = String.format(Locale.US, "%.0f", odo);
            if (etInlineFuelOdo != null && TextUtils.isEmpty(etInlineFuelOdo.getText().toString().trim())) {
                etInlineFuelOdo.setText(odoStr);
            }
            if (etInlineSvcOdo != null && TextUtils.isEmpty(etInlineSvcOdo.getText().toString().trim())) {
                etInlineSvcOdo.setText(odoStr);
            }
            if (inlineFuelCalcBinder != null) {
                inlineFuelCalcBinder.updateContext(getLastFullRefuelOdoKm(null), curSym);
            }
        }

        // DSG Fluid Temp, K1/K2 Clutch Pressures & EGT / DPF Soot Mass
        double dsgOilC = d.optDouble("dsgOilTempC", -999.0);
        double dsgK1 = d.optDouble("dsgK1Bar", -1.0);
        double dsgK2 = d.optDouble("dsgK2Bar", -1.0);
        String dsgSt = d.optString("dsgHealthSummary", "Ready").replace(" (ATSH 7E1)", "").replace(" (7E1)", "");
        if (tvDriveDsgVal != null) {
            tvDriveDsgVal.setText(dsgOilC > -100 ? String.format(Locale.US, "%.0f °C", dsgOilC) : "-- °C");
            int dsgCol = dsgOilC <= -100 ? TEXT_MUTED
                    : (dsgOilC >= 130 ? ACCENT_RED : (dsgOilC >= 115 ? ACCENT_AMBER : (dsgOilC >= 50 ? ACCENT_GREEN : ACCENT_CYAN)));
            tvDriveDsgVal.setTextColor(dsgCol);
            tvDriveDsgSub.setText((dsgK1 >= 0 || dsgK2 >= 0)
                    ? String.format(Locale.US, "K1 %.1fb · K2 %.1fb", Math.max(0, dsgK1), Math.max(0, dsgK2))
                    : dsgSt);
        }

        double dpfTemp = d.optDouble("dpfTempC", -999.0);
        double egt1 = d.optDouble("obdEgt1C", -999.0);
        double egt2 = d.optDouble("obdEgt2C", -999.0);
        double egt3 = d.optDouble("obdEgt3C", -999.0);
        double egt4 = d.optDouble("obdEgt4C", -999.0);
        double egtBest = dpfTemp > -40 ? dpfTemp : (egt1 > -40 ? egt1 : (egt2 > -40 ? egt2 : (egt3 > -40 ? egt3 : egt4)));
        boolean regenAct = d.optBoolean("dpfRegenActive", false);
        double kmSinceRegen = d.optDouble("dpfKmSinceRegen", -1.0);
        double dpfSoot = d.optDouble("dpfSootMassG", -1.0);
        double dpfAsh = d.optDouble("dpfOilAshL", -1.0);

        if (tvDriveEgtVal != null) {
            tvDriveEgtVal.setText(egtBest > -40 ? String.format(Locale.US, "%.0f °C", egtBest) : "-- °C");
            int egtCol = egtBest <= -40 ? TEXT_MUTED
                    : (egtBest >= 530 ? ACCENT_RED : (egtBest >= 350 ? ACCENT_AMBER : (egtBest >= 250 ? ACCENT_GREEN : ACCENT_CYAN)));
            tvDriveEgtVal.setTextColor(egtCol);
            String zone = d.optString("dpfThermalZone", "");
            tvDriveEgtSub.setText(!zone.isEmpty() ? zone : (regenAct ? "Active Regen Hot" : "Exhaust Temp"));
        }

        if (tvDriveDpfVal != null) {
            tvDriveDpfVal.setText(dpfSoot >= 0 ? String.format(Locale.US, "%.1f g", dpfSoot) : "-- g");
            int sootCol = (regenAct || dpfSoot >= 24.0) ? ACCENT_RED : (dpfSoot >= 18.0 ? ACCENT_AMBER : ACCENT_GREEN);
            tvDriveDpfVal.setTextColor(dpfSoot >= 0 || regenAct ? sootCol : TEXT_MUTED);
            tvDriveDpfSub.setText(regenAct ? "REGENERATING NOW"
                    : (kmSinceRegen >= 0 ? String.format(Locale.US, "%.0f km since regen", kmSinceRegen)
                    : (dpfAsh >= 0 ? String.format(Locale.US, "Ash %.2f L", dpfAsh) : "Soot Load")));
        }

        double railBar = d.optDouble("obdRailBar", -1.0);
        double mafGs = d.optDouble("obdMafGs", -1.0);
        String oilSt = d.optString("oilWarmupState", "Cold");
        if (tvOilRailCard != null) {
            tvOilRailCard.setText((oilC > -100 ? String.format(Locale.US, "%.0f°C", oilC) : "--°C")
                    + " (" + oilSt + ") · " + (railBar > 0 ? String.format(Locale.US, "%.0fb", railBar) : "--"));
        }
        if (tvTurboInjCard != null) {
            tvTurboInjCard.setText(d.optString("turboHealth", "OK") + " · " + d.optString("injBalanceStatus", "Balanced"));
        }

        if (tvDpfSummary != null) {
            setPill(tvDpfSummary,
                    regenAct ? "REGEN ACTIVE" : (kmSinceRegen >= 0 ? String.format(Locale.US, "%.0f KM AGO", kmSinceRegen) : "NORMAL"),
                    regenAct ? 0xFF7F1D1D : 0xFF064E3B,
                    regenAct ? 0xFFFCA5A5 : 0xFF6EE7B7);
        }

        double dpfDp = d.optDouble("obdDpfDiffPressKpa", -999.0);
        double dpfSootMeas = d.optDouble("dpfSootMeasuredG", -999.0);
        double startOdo = d.optDouble("startOdoKm", 0.0);
        double endOdo = d.optDouble("endOdoKm", 0.0);
        long lastRegenTs = d.optLong("dpfLastRegenMs", 0L);
        String dpfHint = d.optString("dpfAdvisorHint", "");
        tvDpfDetails.setText(String.format(Locale.US,
                "Status: %s · Exhaust: %s°C (Peak %s°C)\nSoot Calc: %s · Measured: %s · Ash: %s · ΔP: %s kPa\nLast Regen: %s (%d total) · Avg Interval: %s · Trip %.0f -> %.0f km%s",
                regenAct ? "Regenerating Now" : "Normal",
                dpfTemp > -40 ? String.format(Locale.US, "%.0f", dpfTemp) : "--",
                d.optDouble("dpfPeakTempC", -999.0) > -40 ? String.format(Locale.US, "%.0f", d.optDouble("dpfPeakTempC")) : "--",
                dpfSoot >= 0 ? String.format(Locale.US, "%.1fg", dpfSoot) : "--",
                dpfSootMeas > -50 ? String.format(Locale.US, "%.1fg", dpfSootMeas) : "--",
                dpfAsh >= 0 ? String.format(Locale.US, "%.2fL", dpfAsh) : "--",
                dpfDp > -900 ? String.format(Locale.US, "%.1f", dpfDp) : "--",
                lastRegenTs > 0 ? dfShort.format(new Date(lastRegenTs)) : "None logged",
                d.optInt("dpfRegenCount", 0),
                d.optDouble("dpfAvgIntervalKm", 0.0) > 0 ? String.format(Locale.US, "%.0f km", d.optDouble("dpfAvgIntervalKm")) : "--",
                startOdo, endOdo,
                dpfHint.isEmpty() ? "" : ("\n" + dpfHint)));

        if (tvTdiCoachCard != null) {
            int cLvl = d.optInt("tdiCoachLevel", 0);
            double cDip = d.optDouble("lastCrankMinVolt", -1.0);
            String turboH = d.optString("turboHealth", "OK");
            String vntSt = d.optString("vntStatus", "Ready");
            String glowSt = d.optString("glowHealthSummary", "Waiting Cold Start");
            String injSt = d.optString("injBalanceStatus", "Balanced");
            String bemSt = d.optString("bemSohSummary", "Awaiting Start");
            String hazSt = d.optString("hazardAlert", "");
            String tpmsSt = d.optString("tpmsStatus", "OK");
            String drvNm = d.optString("activeDriverName", "Default");
            String brdSt = d.optString("borderVignetteAlert", "");
            String dpfPas = d.optString("dpfPassiveHint", "");
            boolean valAct = d.optBoolean("valetActive", false);
            int valAlt = d.optInt("valetAlerts", 0);
            tvTdiCoachCard.setText(String.format(Locale.US,
                    "Engine Advice: %s\nCrank Battery: %s · Health %s · Glow: %s\nTurbo: %s (%s) · Gearbox: %s\nInjectors: %s · Tires/TPMS: %s\nDriver: %s · Valet: %s%s%s%s",
                    d.optString("tdiCoachStatus", "Normal"),
                    cDip > 1.0 ? String.format(Locale.US, "%.1f V", cDip) : "--",
                    bemSt, glowSt,
                    turboH, vntSt, dsgSt,
                    injSt, tpmsSt,
                    drvNm, valAct ? ("Armed (" + valAlt + " alerts)") : "Off",
                    hazSt.isEmpty() ? "" : ("\n" + hazSt),
                    brdSt.isEmpty() ? "" : ("\n" + brdSt),
                    dpfPas.isEmpty() ? "" : ("\nTip: " + dpfPas)));
            tvTdiCoachCard.setTextColor((cLvl >= 2 || !"OK".equals(turboH) || valAct || !hazSt.isEmpty() || brdSt.startsWith("⚠️")) ? ACCENT_AMBER : (cLvl == 0 ? ACCENT_GREEN : 0xFFE2E8F0));
        }
        if (btnValetToggle != null) {
            boolean va = d.optBoolean("valetActive", false);
            btnValetToggle.setText(va ? "Valet Mode: ON (" + d.optInt("valetAlerts", 0) + ")" : "Valet Mode: OFF");
        }

        if (tvPerfCard != null) {
            double b060 = d.optDouble("best060Sec", -1.0);
            double b0100 = d.optDouble("best0100Sec", -1.0);
            double b80120 = d.optDouble("best80120Sec", -1.0);
            double bQtr = d.optDouble("bestQtrSec", -1.0);
            double bBrk = d.optDouble("bestBrakeDistM", -1.0);
            tvPerfCard.setText(String.format(Locale.US,
                    "Status: %s\n0-60: %s · 0-100: %s · 80-120: %s · ¼mi: %s · 100-0: %s",
                    d.optString("perfStatus", "Standstill to Auto-Arm"),
                    b060 > 0 ? String.format(Locale.US, "%.2fs", b060) : "--",
                    b0100 > 0 ? String.format(Locale.US, "%.2fs", b0100) : "--",
                    b80120 > 0 ? String.format(Locale.US, "%.2fs", b80120) : "--",
                    bQtr > 0 ? String.format(Locale.US, "%.2fs", bQtr) : "--",
                    bBrk > 0 ? String.format(Locale.US, "%.1fm", bBrk) : "--"));
        }
        if (!fromCache) {
            long nowW = System.currentTimeMillis();
            if (nowW - lastWidgetRefreshMs >= 30_000L && !ioPool.isShutdown()) {
                lastWidgetRefreshMs = nowW;
                final Context appCtx = getApplicationContext();
                ioPool.execute(new Runnable() {
                    @Override public void run() { PassatWidgetProvider.refreshAll(appCtx); }
                });
            }
        }

        boolean mil = d.optBoolean("obdMilOn", false);
        String storedDtc = d.optString("obdDtcStored", "");
        String pendDtc = d.optString("obdDtcPending", "");
        String permDtc = d.optString("obdDtcPermanent", "");
        String canWarn = d.optString("canWarnings", "OK");
        String stDesc = d.optString("obdDtcStoredDesc", "");
        tvDtcDetails.setText(String.format(Locale.US,
                "Check Engine Light: %s (%d alerts)\nStored Faults: %s%s\nPending: %s · Permanent: %s\nDashboard Warnings: %s",
                mil ? "ON" : "Off", d.optInt("obdDtc", 0),
                storedDtc.isEmpty() ? "None" : storedDtc,
                stDesc.isEmpty() ? "" : (" (" + stDesc + ")"),
                pendDtc.isEmpty() ? "None" : pendDtc,
                permDtc.isEmpty() ? "None" : permDtc,
                canWarn));
        tvDtcDetails.setTextColor((mil || !storedDtc.isEmpty() || !"OK".equals(canWarn)) ? 0xFFFCA5A5 : 0xFFE2E8F0);

        float scopeT = dpfTemp > -40 ? (float) dpfTemp : (cool > -40 ? cool : 0f);
        float boostBar = (float) d.optDouble("obdBoostBar", 0.0);
        if (liveScopeView != null) {
            liveScopeView.addSample(boostBar, rpm > 0 ? rpm : 0, scopeT, (float) railBar);
        }
        if (diagScopeView != null) {
            diagScopeView.addSample(boostBar, rpm > 0 ? rpm : 0, scopeT, (float) railBar);
        }

        boolean obdOn = d.optBoolean("obdConnected", false);
        String obdSt = d.optString("obdStatus", "Auto-scanning");
        String rdn = d.optString("obdReadinessSummary", "--");
        if (obdOn) {
            tvObdDetails.setText(String.format(Locale.US,
                    "Connected · %d RPM · Boost %.2f bar · Readiness: %s",
                    d.optInt("obdRpm", 0), boostBar, rdn));
        } else {
            tvObdDetails.setText("Engine Adapter: " + obdSt);
        }
        if (tvUdsBoostCard != null) {
            tvUdsBoostCard.setText(String.format(Locale.US, "%.2fb · L %.0f%% · T %.0f%%",
                    boostBar, d.optDouble("obdLoadPct", 0.0), d.optDouble("obdThrottlePct", 0.0)));
        }
        if (tvUdsRailCard != null) {
            tvUdsRailCard.setText((railBar > 0 ? String.format(Locale.US, "%.0fb", railBar) : "--")
                    + " · " + (mafGs > 0 ? String.format(Locale.US, "%.1fg/s", mafGs) : "--")
                    + String.format(Locale.US, " · %.0f°C", d.optDouble("obdIntakeC", 0.0)));
        }
        if (tvUdsEgtBankCard != null) {
            tvUdsEgtBankCard.setText(String.format(Locale.US, "%s / %s / %s / %s°C",
                    egt1 > -40 ? String.format(Locale.US, "%.0f", egt1) : "--",
                    egt2 > -40 ? String.format(Locale.US, "%.0f", egt2) : "--",
                    egt3 > -40 ? String.format(Locale.US, "%.0f", egt3) : "--",
                    egt4 > -40 ? String.format(Locale.US, "%.0f", egt4) : "--"));
        }
        if (tvUdsDsgCard != null) {
            tvUdsDsgCard.setText((dsgOilC > -100 ? String.format(Locale.US, "%.0f°C", dsgOilC) : "--°C")
                    + " · K1 " + (dsgK1 >= 0 ? String.format(Locale.US, "%.1fb", dsgK1) : "--")
                    + " · K2 " + (dsgK2 >= 0 ? String.format(Locale.US, "%.1fb", dsgK2) : "--"));
        }

        double lat = d.optDouble("lat", 0.0);
        double lon = d.optDouble("lon", 0.0);
        double pLat = d.optDouble("parkedLat", 0.0);
        double pLon = d.optDouble("parkedLon", 0.0);
        boolean pValid = d.optBoolean("parkedValid", false);
        lastCarLat = lat; lastCarLon = lon;
        if (pValid) { lastParkedLat = pLat; lastParkedLon = pLon; }
        else if (lat != 0.0 || lon != 0.0) { lastParkedLat = lat; lastParkedLon = lon; }

        if (mapWeb != null) {
            MapWebHelper.updateCar(mapWeb, lat, lon, (float) d.optDouble("bearing", 0.0), pValid, lastParkedLat, lastParkedLon);
            tvMapCoords.setText(String.format(Locale.US, "GPS %.5f, %.5f · %.0f km/h", lat, lon, spd));
        }
        if (currentTab == TAB_MAP && lastTripsArr.length() == 0 && d.optInt("totalTrips", 0) > 0
                && (System.currentTimeMillis() - lastTripsPullMs) > 15_000L) {
            refreshTripsAsync();
        }

        double liveTotKm = d.optDouble("totalDistanceKm", 0.0);
        if (liveTotKm > 0 && tvGarTrackDist != null) {
            updateGarageTrackingTotalsUi(
                    d.optInt("totalTrips", 0), 0L, liveTotKm,
                    d.optLong("totalDriveSec", 0L), d.optLong("totalIdleSec", 0L),
                    d.optDouble("totalFuelLiters", 0.0), d.optDouble("totalDriveFuelL", 0.0), d.optDouble("totalIdleFuelL", 0.0));
        }

        String rtsp = d.optString("rtspUrl", "");
        if (!rtsp.isEmpty() && tvRtspUrl != null) tvRtspUrl.setText("RTSP: " + rtsp);
    }

    private void refreshTripsAsync() {
        renderTrips(cacheDb.getCachedTrips());
        long now = System.currentTimeMillis();
        if ((now - lastTripsPullMs) < 10_000L) return;
        lastTripsPullMs = now;
        final String host = AssistantApiClient.getEffectiveHost(this);
        runBg(new Runnable() {
            @Override public void run() {
                boolean cloudOk = false;
                if (FirebaseCloudClient.isSignedIn(MainActivity.this)) {
                    JSONArray cloudTrips = FirebaseCloudClient.listUserCollectionStrict(MainActivity.this, "trips", 5000);
                    if (cloudTrips != null) {
                        cacheDb.replaceTripsFromCloud(cloudTrips);
                        cloudOk = true;
                    }
                }
                if (!cloudOk) {
                    JSONArray arr = AssistantApiClient.fetchTrips(MainActivity.this, host);
                    if (arr != null && arr.length() > 0) {
                        cacheDb.cacheTripsList(arr);
                    }
                }
                final JSONArray merged = cacheDb.getCachedTrips();
                postUiSafe(new Runnable() { @Override public void run() { renderTrips(merged); } });
            }
        });
    }

    private void showHeaderMenu(View anchor) {
        PopupMenu pm = new PopupMenu(this, anchor);
        pm.getMenu().add(0, 1, 0, "Center Car on Map");
        pm.getMenu().add(0, 2, 1, "Navigate to Parked Car");
        pm.getMenu().add(0, 3, 2, "Share Live Drive Link");
        pm.getMenu().add(0, 4, 3, "Set Geofence Zone Here");
        pm.getMenu().add(0, 5, 4, "View Geofence Zones");
        pm.getMenu().add(0, 6, 5, "Last-Park 360° Snapshot");
        pm.getMenu().add(0, 7, 6, "Export Reimburse CSV");
        pm.getMenu().add(0, 8, 7, "Refresh Trips & Routes");
        pm.getMenu().add(0, 9, 8, "Tag / Delete Day Trips");
        pm.setOnMenuItemClickListener(new PopupMenu.OnMenuItemClickListener() {
            @Override public boolean onMenuItemClick(MenuItem item) {
                switch (item.getItemId()) {
                    case 1: switchTab(TAB_MAP); MapWebHelper.centerCar(mapWeb); return true;
                    case 2: openParkedNavigation(); return true;
                    case 3: shareLiveDriveHtml(); return true;
                    case 4: showAddGeofenceDialog(); return true;
                    case 5: showGeofencesDialog(); return true;
                    case 6: showLastParkSnapDialog(); return true;
                    case 7: exportReimburseCsv(); return true;
                    case 8: refreshTripsAsync(); return true;
                    case 9: showManageDayTripsDialog(); return true;
                    default: return false;
                }
            }
        });
        pm.show();
    }

    private void renderTrips(JSONArray arr) {
        lastTripsArr = arr != null ? arr : new JSONArray();
        if (drivingCalendar != null) {
            JSONObject gar = lastGarageObj != null ? lastGarageObj : (cacheDb != null ? cacheDb.getCachedGarage() : null);
            double calOdo = Math.max(latestOdometerKm, gar != null
                    ? Math.max(gar.optDouble("latestOdometerKm", 0.0), gar.optDouble("runningOdoKm", 0.0)) : 0.0);
            drivingCalendar.setData(
                    lastTripsArr,
                    gar != null ? gar.optJSONArray("refuels") : null,
                    gar != null ? gar.optJSONArray("expenses") : null,
                    calOdo,
                    curSym);
        } else {
            updateMapKpis(null, null, null, null, latestOdometerKm);
        }
    }

    private void updateMapKpis(String dayKey, List<JSONObject> dayTrips, List<JSONObject> dayRefs,
                               List<JSONObject> dayExps, double dayOdoKm) {
        if (tvMapScopeTitle == null) return;
        boolean isDay = !TextUtils.isEmpty(dayKey);
        if (btnClearDayFilter != null) {
            btnClearDayFilter.setVisibility(isDay ? View.VISIBLE : View.GONE);
        }
        tvMapScopeTitle.setText(isDay ? ("STATISTICS · " + dayKey) : "STATISTICS · WHOLE PERIOD");

        int tripCnt = 0;
        double kmSum = 0.0, fuelSum = 0.0, maxSpd = 0.0;
        long drvSec = 0L, idlSec = 0L;
        if (isDay) {
            if (dayTrips != null) {
                tripCnt = dayTrips.size();
                for (JSONObject t : dayTrips) {
                    kmSum += t.optDouble("distanceKm", 0.0);
                    fuelSum += t.optDouble("fuelLiters", 0.0);
                    drvSec += t.optLong("driveSec", t.optLong("durationSec", 0L));
                    idlSec += t.optLong("idleSec", 0L);
                    double ms = t.optDouble("maxSpeed", 0.0);
                    if (ms > maxSpd) maxSpd = ms;
                }
            }
        } else {
            tripCnt = lastTripsArr.length();
            for (int i = 0; i < lastTripsArr.length(); i++) {
                JSONObject t = lastTripsArr.optJSONObject(i);
                if (t == null) continue;
                kmSum += t.optDouble("distanceKm", 0.0);
                fuelSum += t.optDouble("fuelLiters", 0.0);
                drvSec += t.optLong("driveSec", t.optLong("durationSec", 0L));
                idlSec += t.optLong("idleSec", 0L);
                double ms = t.optDouble("maxSpeed", 0.0);
                if (ms > maxSpd) maxSpd = ms;
            }
        }

        double refCost = 0.0, svcCost = 0.0;
        if (isDay) {
            if (dayRefs != null) for (JSONObject r : dayRefs) refCost += r.optDouble("totalCost", 0.0);
            if (dayExps != null) for (JSONObject e : dayExps) svcCost += e.optDouble("cost", 0.0);
        } else {
            JSONObject gar = lastGarageObj != null ? lastGarageObj : (cacheDb != null ? cacheDb.getCachedGarage() : null);
            if (gar != null) {
                refCost = gar.optDouble("totalFuelCost", 0.0);
                svcCost = gar.optDouble("totalServiceCost", 0.0);
                if (refCost <= 0.0) {
                    JSONArray rs = gar.optJSONArray("refuels");
                    if (rs != null) for (int i = 0; i < rs.length(); i++) {
                        JSONObject r = rs.optJSONObject(i);
                        if (r != null) refCost += r.optDouble("totalCost", 0.0);
                    }
                }
                if (svcCost <= 0.0) {
                    JSONArray es = gar.optJSONArray("expenses");
                    if (es != null) for (int i = 0; i < es.length(); i++) {
                        JSONObject e = es.optJSONObject(i);
                        if (e != null) svcCost += e.optDouble("cost", 0.0);
                    }
                }
            }
        }

        double avgL100 = (kmSum > 0.1 && fuelSum > 0.0) ? (fuelSum / kmSum) * 100.0 : 0.0;
        double odoShown = dayOdoKm > 0.0 ? dayOdoKm : (drivingCalendar != null ? drivingCalendar.getTotalCalcOdoKm() : latestOdometerKm);
        double spend = refCost + svcCost;

        tvMapKpiDist.setText(String.format(Locale.US, "%.1f km · %d trip%s", kmSum, tripCnt, tripCnt == 1 ? "" : "s"));
        tvMapKpiFuel.setText(fuelSum > 0.0
                ? String.format(Locale.US, "%.2f L%s", fuelSum, avgL100 > 0.0 ? String.format(Locale.US, " (%.1f L/100)", avgL100) : "")
                : "-- L");
        tvMapKpiTime.setText(String.format(Locale.US, "%s / %s · %.0f km/h", formatDuration(drvSec), formatDuration(idlSec), maxSpd));
        tvMapKpiSpend.setText(String.format(Locale.US, "%s · %.0f %s",
                odoShown > 0.0 ? String.format(Locale.US, "%.0f km", odoShown) : "-- km", spend, curSym));
    }

    private void onCalendarDaySelected(String dayKey, List<JSONObject> dayTrips, List<JSONObject> dayRefs,
                                       List<JSONObject> dayExps, double dayOdoKm) {
        activeCalDayKey = dayKey;
        updateMapKpis(dayKey, dayTrips, dayRefs, dayExps, dayOdoKm);
        if (replayBar != null) replayBar.setVisibility(View.GONE);
        if (TextUtils.isEmpty(dayKey) || dayTrips == null || dayTrips.isEmpty()) {
            dayLoadSeq++;
            MapWebHelper.clearDayTrips(mapWeb);
            return;
        }
        final List<JSONObject> sorted = new ArrayList<>();
        for (JSONObject t : dayTrips) {
            if (t == null || "Import".equalsIgnoreCase(t.optString("odoSource", ""))) continue;
            sorted.add(t);
        }
        if (sorted.isEmpty()) {
            dayLoadSeq++;
            MapWebHelper.clearDayTrips(mapWeb);
            return;
        }
        java.util.Collections.sort(sorted, new java.util.Comparator<JSONObject>() {
            @Override public int compare(JSONObject a, JSONObject b) {
                return Long.compare(a.optLong("startMs", 0L), b.optLong("startMs", 0L));
            }
        });

        final long seq = ++dayLoadSeq;
        final List<Long> missingIds = new ArrayList<>();
        JSONArray initialPayload = buildDayTripsMapPayload(sorted, missingIds);
        MapWebHelper.showDayTrips(mapWeb, initialPayload);
        if (missingIds.isEmpty()) return;

        new Thread(new Runnable() {
            @Override public void run() {
                java.util.concurrent.ExecutorService pool = java.util.concurrent.Executors.newFixedThreadPool(4);
                java.util.List<java.util.concurrent.Future<Boolean>> futs = new ArrayList<>();
                for (final Long tid : missingIds) {
                    futs.add(pool.submit(new java.util.concurrent.Callable<Boolean>() {
                        @Override public Boolean call() {
                            if (seq != dayLoadSeq) return false;
                            JSONObject detail = fetchTripDetailWithCloudFallback(tid);
                            return detail != null && detail.optJSONArray("points") != null && detail.optJSONArray("points").length() > 0;
                        }
                    }));
                }
                pool.shutdown();
                boolean anyLoaded = false;
                for (java.util.concurrent.Future<Boolean> f : futs) {
                    try { if (Boolean.TRUE.equals(f.get())) anyLoaded = true; } catch (Throwable ignored) {}
                }
                if (anyLoaded && seq == dayLoadSeq) {
                    final JSONArray fullPayload = buildDayTripsMapPayload(sorted, null);
                    handler.post(new Runnable() {
                        @Override public void run() {
                            if (seq == dayLoadSeq) MapWebHelper.showDayTrips(mapWeb, fullPayload);
                        }
                    });
                }
            }
        }).start();
    }

    private JSONArray buildDayTripsMapPayload(List<JSONObject> ascTrips, List<Long> missingOut) {
        JSONArray out = new JSONArray();
        int num = 0;
        for (JSONObject t : ascTrips) {
            num++;
            long id = t.optLong("id", 0L);
            JSONObject item = new JSONObject();
            try {
                item.put("num", num);
                item.put("id", id);
                item.put("time", new SimpleDateFormat("HH:mm", Locale.getDefault()).format(new Date(t.optLong("startMs", 0L))));
                item.put("distanceKm", t.optDouble("distanceKm", 0.0));
                item.put("fuelLiters", t.optDouble("fuelLiters", 0.0));
                item.put("maxSpeed", t.optDouble("maxSpeed", 0.0));
                item.put("startLat", t.optDouble("startLat", 0.0));
                item.put("startLon", t.optDouble("startLon", 0.0));
                item.put("endLat", t.optDouble("endLat", 0.0));
                item.put("endLon", t.optDouble("endLon", 0.0));
                JSONObject cached = id > 0L ? cacheDb.getCachedTripDetail(id) : null;
                if (cached != null && cached.optJSONArray("points") != null && cached.optJSONArray("points").length() > 0) {
                    item.put("points", cached.optJSONArray("points"));
                } else if (missingOut != null && id > 0L) {
                    missingOut.add(id);
                }
                out.put(item);
            } catch (Throwable ignored) {}
        }
        return out;
    }

    private JSONObject fetchTripDetailWithCloudFallback(long id) {
        JSONObject detail = null;
        if (FirebaseCloudClient.isSignedIn(this)) {
            JSONObject rDoc = FirebaseCloudClient.getUserDoc(this, "trip_routes/r_" + id);
            if (rDoc != null && rDoc.has("pointsJson")) {
                try {
                    JSONArray compact = new JSONArray(rDoc.optString("pointsJson", "[]"));
                    JSONArray pts = new JSONArray();
                    for (int i = 0; i < compact.length(); i++) {
                        JSONArray p = compact.optJSONArray(i);
                        if (p == null || p.length() < 3) continue;
                        JSONObject o = new JSONObject();
                        o.put("ts", p.optLong(0, 0L));
                        o.put("lat", p.optDouble(1, 0.0));
                        o.put("lon", p.optDouble(2, 0.0));
                        o.put("speed", p.length() > 3 ? p.optDouble(3, 0.0) : 0.0);
                        o.put("rpm", p.length() > 4 ? p.optInt(4, 0) : 0);
                        pts.put(o);
                    }
                    if (pts.length() > 0) {
                        detail = new JSONObject();
                        detail.put("id", id);
                        detail.put("points", pts);
                    }
                } catch (Throwable ignored) {}
            }
        }
        if (detail == null) {
            final String host = AssistantApiClient.getEffectiveHost(this);
            detail = AssistantApiClient.fetchTripDetail(this, host, id);
        }
        if (detail != null) {
            cacheDb.cacheTripDetail(id, detail);
        }
        return detail;
    }

    private void loadTripRouteAsync(final long id) {
        JSONObject cached = cacheDb.getCachedTripDetail(id);
        if (cached != null) {
            applyLoadedTripRoute(id, cached);
        } else {
            Toast.makeText(this, "Loading route #" + id + "...", Toast.LENGTH_SHORT).show();
        }
        new Thread(new Runnable() {
            @Override public void run() {
                final JSONObject detail = fetchTripDetailWithCloudFallback(id);
                if (detail != null) {
                    handler.post(new Runnable() {
                        @Override public void run() { applyLoadedTripRoute(id, detail); }
                    });
                }
            }
        }).start();
    }

    private void applyLoadedTripRoute(long id, JSONObject detail) {
        activeLoadedTrip = detail;
        JSONArray pts = detail.optJSONArray("points");
        if (pts != null && pts.length() > 0) {
            MapWebHelper.showTripPoints(mapWeb, pts);
            if (replayBar != null) replayBar.setVisibility(View.VISIBLE);
            if (btnPlayPause != null) btnPlayPause.setText("▶ Play");
            Toast.makeText(this, "Loaded trip #" + id + " (" + pts.length() + " pts) — tap Play!", Toast.LENGTH_SHORT).show();
        } else {
            if (replayBar != null) replayBar.setVisibility(View.GONE);
            Toast.makeText(this, "Trip #" + id + " has no GPS points recorded", Toast.LENGTH_SHORT).show();
        }
    }

    // ---- Garage (Refuels, Fuel Economy Chart & Maintenance Expenses) ----
    private JSONObject fetchCloudGarageSnapshot() {
        if (!FirebaseCloudClient.isSignedIn(this)) return null;
        try {
            JSONArray cRefs = FirebaseCloudClient.listUserCollectionStrict(this, "refuels", 400);
            JSONArray cExps = FirebaseCloudClient.listUserCollectionStrict(this, "expenses", 400);
            JSONObject cTot = FirebaseCloudClient.getUserDoc(this, "summary/totals");
            JSONObject cProf = FirebaseCloudClient.getUserDoc(this, "profile/vehicle");
            if (cRefs == null && cExps == null && cTot == null) return null;

            JSONObject g = cTot != null ? cTot : new JSONObject();
            double maxOdo = g.optDouble("latestOdometerKm", 0.0);
            double firstOdo = -1.0, fuelSpanL = 0.0, costSpan = 0.0;
            if (cRefs != null) {
                java.util.List<JSONObject> sortedRefs = jsonArrayToList(cRefs);
                java.util.Collections.sort(sortedRefs, new java.util.Comparator<JSONObject>() {
                    @Override public int compare(JSONObject a, JSONObject b) {
                        int c = Double.compare(a.optDouble("odometerKm", 0.0), b.optDouble("odometerKm", 0.0));
                        return c != 0 ? c : Long.compare(a.optLong("ts", 0L), b.optLong("ts", 0L));
                    }
                });
                double fTot = 0.0, litTot = 0.0, prevOdo = -1.0;
                for (JSONObject r : sortedRefs) {
                    double ro = r.optDouble("odometerKm", 0.0);
                    double lit = r.optDouble("liters", 0.0);
                    double cost = r.optDouble("totalCost", 0.0);
                    fTot += cost;
                    litTot += lit;
                    if (ro > maxOdo) maxOdo = ro;
                    if (ro > 0.0) {
                        if (firstOdo < 0) firstOdo = ro;
                        else { fuelSpanL += lit; costSpan += cost; }
                        if (prevOdo > 0 && ro > prevOdo + 5.0 && lit > 0 && r.optDouble("calcL100", 0.0) <= 0.0) {
                            r.put("calcL100", (lit / (ro - prevOdo)) * 100.0);
                        }
                        prevOdo = ro;
                    }
                }
                g.put("refuels", cRefs);
                g.put("refuelCount", cRefs.length());
                g.put("totalFuelCost", fTot);
                g.put("totalLiters", litTot);
            }
            if (cExps != null) {
                g.put("expenses", cExps);
                double sTot = 0.0;
                for (int i = 0; i < cExps.length(); i++) {
                    JSONObject e = cExps.optJSONObject(i);
                    if (e == null) continue;
                    sTot += e.optDouble("cost", 0.0);
                    double eo = e.optDouble("odometerKm", 0.0);
                    if (eo > maxOdo) maxOdo = eo;
                }
                g.put("expenseCount", cExps.length());
                g.put("totalServiceCost", sTot);
            }
            if (maxOdo > 0) g.put("latestOdometerKm", maxOdo);
            if (firstOdo > 0 && maxOdo > firstOdo + 10.0) {
                double span = maxOdo - firstOdo;
                if (g.optDouble("avgL100", 0.0) <= 0.0 && fuelSpanL > 0) g.put("avgL100", (fuelSpanL / span) * 100.0);
                if (g.optDouble("fuelCostPer100", 0.0) <= 0.0 && costSpan > 0) g.put("fuelCostPer100", (costSpan / span) * 100.0);
                g.put("totalCostPerKm", (costSpan + g.optDouble("totalServiceCost", 0.0)) / span);
            }
            if (TextUtils.isEmpty(g.optString("nextServiceTitle", ""))) {
                JSONArray cSvc = FirebaseCloudClient.listUserCollectionStrict(this, "service_items", 50);
                if (cSvc != null && maxOdo > 0) {
                    String bestTtl = "";
                    double bestLeft = Double.MAX_VALUE;
                    for (int i = 0; i < cSvc.length(); i++) {
                        JSONObject s = cSvc.optJSONObject(i);
                        if (s == null) continue;
                        double due = s.optDouble("nextDueKm", 0.0);
                        if (due > 0) {
                            double left = due - maxOdo;
                            if (left < bestLeft) { bestLeft = left; bestTtl = s.optString("title", ""); }
                        }
                    }
                    if (!bestTtl.isEmpty()) {
                        g.put("nextServiceTitle", bestTtl);
                        g.put("nextServiceKmLeft", bestLeft);
                    }
                }
            }
            if (cProf != null && cProf.length() > 0) g.put("vehicleProfile", cProf);
            return g;
        } catch (Throwable ignored) {}
        return null;
    }

    private void saveCachedPerfWithTotals(JSONObject gar, JSONArray runs) {
        try {
            JSONObject p = new JSONObject();
            if (gar != null) {
                p.put("best060", gar.optDouble("best060", -1));
                p.put("best0100", gar.optDouble("best0100", -1));
                p.put("best80120", gar.optDouble("best80120", -1));
                p.put("bestQtr", gar.optDouble("bestQtr", -1));
                p.put("bestBrakeDistM", gar.optDouble("bestBrakeDistM", -1));
            }
            if (runs != null) p.put("runs", runs);
            cacheDb.saveCachedPerf(p);
        } catch (Throwable ignored) {}
    }

    private void pingHeadunitCloudPullAsync() {
        final String host = AssistantApiClient.getEffectiveHost(this);
        runBg(new Runnable() {
            @Override public void run() {
                try { AssistantApiClient.triggerCommand(MainActivity.this, host, "/api/cloud/pull"); } catch (Throwable ignored) {}
            }
        });
    }

    private void refreshCloudDiagnosticsAsync() {
        if (!FirebaseCloudClient.isSignedIn(this)) return;
        runBg(new Runnable() {
            @Override public void run() {
                try {
                    boolean changed = false;
                    JSONArray evs = FirebaseCloudClient.listUserCollectionOrderedStrict(MainActivity.this, "event_logs", "ts", true, 120);
                    if (evs != null) { cacheDb.replaceLogsFromCloud(evs); changed = true; }
                    JSONArray dtcs = FirebaseCloudClient.listUserCollectionOrderedStrict(MainActivity.this, "dtc_history", "ts", true, 40);
                    if (dtcs != null) { cacheDb.replaceDtcFromCloud(dtcs); changed = true; }
                    JSONArray dpfs = FirebaseCloudClient.listUserCollectionOrderedStrict(MainActivity.this, "dpf_regens", "startMs", true, 25);
                    if (dpfs != null) { cacheDb.replaceDpfFromCloud(dpfs); changed = true; }
                    JSONArray perfs = FirebaseCloudClient.listUserCollectionOrderedStrict(MainActivity.this, "perf_runs", "ts", true, 40);
                    if (perfs != null) { saveCachedPerfWithTotals(cacheDb.getCachedGarage(), perfs); changed = true; }
                    if (changed) {
                        cacheDb.putMeta("last_phone_sync_wall", String.valueOf(System.currentTimeMillis()));
                        postUiSafe(new Runnable() { @Override public void run() { if (currentTab == TAB_SYNC) refreshSyncStatus(); } });
                    }
                } catch (Throwable ignored) {}
            }
        });
    }

    private void refreshGarageAsync() {
        JSONObject cached = cacheDb.getCachedGarage();
        if (cached != null) renderGarage(cached);
        final String host = AssistantApiClient.getEffectiveHost(this);
        runBg(new Runnable() {
            @Override public void run() {
                JSONObject g = null;
                JSONObject tr = null;
                JSONObject dc = null;
                if (FirebaseCloudClient.isSignedIn(MainActivity.this)) {
                    g = fetchCloudGarageSnapshot();
                    tr = FirebaseCloudClient.getUserDoc(MainActivity.this, "profile/tires");
                    dc = FirebaseCloudClient.getUserDoc(MainActivity.this, "profile/docs");
                }
                if (g == null) g = AssistantApiClient.fetchGarage(MainActivity.this, host);
                if (tr == null) tr = AssistantApiClient.fetchTires(MainActivity.this, host);
                if (dc == null) dc = AssistantApiClient.fetchDocs(MainActivity.this, host);
                final JSONObject fg = g;
                final JSONObject ft = tr;
                final JSONObject fd = dc;
                postUiSafe(new Runnable() {
                    @Override public void run() {
                        if (fg != null) {
                            cacheDb.cacheGarage(fg);
                            renderGarage(fg);
                        }
                        if (ft != null || fd != null) renderTiresAndDocsCard(ft, fd);
                    }
                });
            }
        });
    }

    private void renderGarage(JSONObject g) {
        lastGarageObj = g;
        garageListContainer.removeAllViews();
        if (g == null) {
            TextView tv = new TextView(this);
            tv.setText("Connect to headunit (Wi-Fi or Bluetooth) to load Fuel & Service logs.");
            tv.setTextColor(TEXT_MUTED);
            garageListContainer.addView(tv);
            return;
        }
        double avgL = g.optDouble("avgL100", 0.0);
        double cost100 = g.optDouble("fuelCostPer100", 0.0);
        double costKm = g.optDouble("totalCostPerKm", 0.0);
        double fTot = g.optDouble("totalFuelCost", 0.0);
        double sTot = g.optDouble("totalServiceCost", 0.0);
        int expCnt = g.optInt("expenseCount", 0);
        JSONArray expArr = g.optJSONArray("expenses");
        if (expArr != null && expArr.length() > 0 && (expCnt <= 0 || sTot <= 0.0)) {
            double sum = 0.0;
            for (int i = 0; i < expArr.length(); i++) {
                JSONObject e = expArr.optJSONObject(i);
                if (e != null) sum += e.optDouble("cost", 0.0);
            }
            if (expCnt <= 0) expCnt = expArr.length();
            if (sTot <= 0.0) sTot = sum;
        }
        double odo = g.optDouble("latestOdometerKm", 0.0);
        if (odo <= 0.0) odo = g.optDouble("runningOdoKm", 0.0);
        if (odo > 0) {
            latestOdometerKm = odo;
            if (tvHeroOdo != null) {
                tvHeroOdo.setText(String.format(Locale.US, "%,.0f km", odo));
            }
            String odoStr = String.format(Locale.US, "%.0f", odo);
            if (etInlineFuelOdo != null && TextUtils.isEmpty(etInlineFuelOdo.getText().toString().trim())) {
                etInlineFuelOdo.setText(odoStr);
            }
            if (etInlineSvcOdo != null && TextUtils.isEmpty(etInlineSvcOdo.getText().toString().trim())) {
                etInlineSvcOdo.setText(odoStr);
            }
            if (inlineFuelCalcBinder != null) {
                inlineFuelCalcBinder.updateContext(getLastFullRefuelOdoKm(null), curSym);
            }
        }
        String nextTitle = g.optString("nextServiceTitle", "");
        double nextKm = g.optDouble("nextServiceKmLeft", -1.0);

        tvGarAvgL100.setText(avgL > 0 ? String.format(Locale.US, "%.2f L/100 (%.1f km/L)", avgL, 100.0 / avgL) : "-- L/100");
        tvGarCost100.setText(cost100 > 0 ? String.format(Locale.US, "%.2f %s/100 · %.2f/km", cost100, curSym, costKm) : ("-- " + curSym));
        tvGarFuelTot.setText(String.format(Locale.US, "%.2f %s (%.0fL)", fTot, curSym, g.optDouble("totalLiters", 0.0)));
        tvGarSvcTot.setText(String.format(Locale.US, "%.2f %s (%d)", sTot, curSym, expCnt));
        tvGarOdo.setText(odo > 0 ? String.format(Locale.US, "%.0f km", odo) : "-- km");
        tvGarNextSvc.setText(!nextTitle.isEmpty()
                ? (nextTitle + String.format(Locale.US, " (%.0f km)", nextKm)) : "Tap for Checklist");

        if (g.has("trackDistanceKm") || g.has("trackTrips")) {
            updateGarageTrackingTotalsUi(
                    g.optInt("trackTrips", 0), g.optLong("trackFirstTs", 0L),
                    g.optDouble("trackDistanceKm", 0.0), g.optLong("trackDriveSec", 0L),
                    g.optLong("trackIdleSec", 0L), g.optDouble("trackFuelLiters", 0.0),
                    g.optDouble("trackDriveFuelL", 0.0), g.optDouble("trackIdleFuelL", 0.0));
        }
        JSONObject prof = g.has("vehicleProfile") ? g.optJSONObject("vehicleProfile")
                : (cacheDb != null ? cacheDb.getCachedVehicleProfile() : new JSONObject());
        renderVehicleProfileCard(prof, g);

        double sugCal = g.optDouble("suggestedFuelCal", 0.0);
        if (tvFuelCalBanner != null) {
            if (sugCal >= 0.7 && sugCal <= 1.4 && Math.abs(sugCal - curFuelCal) >= 0.025) {
                lastSuggestedFuelCal = sugCal;
                tvFuelCalBanner.setText(String.format(Locale.US,
                        "Tap to Auto-Calibrate OBD Fuel ×%.3f (Pump %.1fL vs OBD %.1fL)",
                        sugCal, g.optDouble("pumpSpanLiters"), g.optDouble("obdSpanLiters")));
                tvFuelCalBanner.setVisibility(View.VISIBLE);
            } else {
                tvFuelCalBanner.setVisibility(View.GONE);
            }
        }

        JSONArray refuels = g.optJSONArray("refuels");
        fuelChart.setRefuels(refuels);
        if (drivingCalendar != null) {
            double calOdo = Math.max(latestOdometerKm, Math.max(g.optDouble("latestOdometerKm", 0.0), g.optDouble("runningOdoKm", 0.0)));
            drivingCalendar.setData(lastTripsArr, refuels, g.optJSONArray("expenses"), calOdo, curSym);
        }

        List<JSONObject> combined = combineGarageItems(g);
        if (combined.isEmpty()) {
            TextView tv = new TextView(this);
            tv.setText("No refuels or services logged yet.");
            tv.setTextColor(TEXT_MUTED);
            garageListContainer.addView(tv);
            return;
        }
        LogGroupHelper.renderGrouped(this, garageListContainer, combined,
                LogGroupHelper.MODE_GARAGE, "G:", "ts", expandedGroups, curFuelPrice, curSym,
                new LogGroupHelper.ItemBinder() {
                    @Override public void bindItem(LinearLayout parent, JSONObject item) {
                        addGarageItemCardTo(parent, item);
                    }
                });
    }

    private List<JSONObject> combineGarageItems(JSONObject g) {
        List<JSONObject> list = new ArrayList<>();
        if (g == null) return list;
        java.util.HashSet<String> seenRefs = new java.util.HashSet<>();
        JSONArray refuels = g.optJSONArray("refuels");
        if (refuels != null) {
            for (int i = 0; i < refuels.length(); i++) {
                JSONObject r = refuels.optJSONObject(i);
                if (r == null) continue;
                String dId = r.optString("_docId", "");
                String rKey = !TextUtils.isEmpty(dId) ? dId
                        : (r.optLong("ts", 0L) + "|" + Math.round(r.optDouble("liters", 0.0) * 100.0));
                if (!seenRefs.add(rKey)) continue;
                try { r.put("_kind", "refuel"); } catch (Throwable ignored) {}
                list.add(r);
            }
        }
        java.util.HashSet<String> seenExps = new java.util.HashSet<>();
        JSONArray expenses = g.optJSONArray("expenses");
        if (expenses != null) {
            for (int i = 0; i < expenses.length(); i++) {
                JSONObject e = expenses.optJSONObject(i);
                if (e == null) continue;
                String dId = e.optString("_docId", "");
                String eKey = !TextUtils.isEmpty(dId) ? dId
                        : (e.optLong("ts", 0L) + "|" + e.optString("title", "").trim().toLowerCase(Locale.US));
                if (!seenExps.add(eKey)) continue;
                try { e.put("_kind", "expense"); } catch (Throwable ignored) {}
                list.add(e);
            }
        }
        java.util.Collections.sort(list, new java.util.Comparator<JSONObject>() {
            @Override public int compare(JSONObject a, JSONObject b) {
                return Long.compare(b.optLong("ts", 0L), a.optLong("ts", 0L));
            }
        });
        return list;
    }

    private void addGarageItemCardTo(LinearLayout parent, JSONObject item) {
        if ("refuel".equals(item.optString("_kind"))) {
            final long rid = item.optLong("id");
            LinearLayout card = cardLayout();
            card.setPadding(dp(12), dp(10), dp(12), dp(10));
            double l100 = item.optDouble("calcL100", 0.0);
            TextView t1 = new TextView(this);
            t1.setText(String.format(Locale.US, "⛽ %.2f L %s · %.2f %s %s",
                    item.optDouble("liters"), item.optString("fuelType", "Diesel"), item.optDouble("totalCost"), curSym,
                    l100 > 0 ? String.format(Locale.US, "· %.2f L/100 (%.1f km/L)", l100, 100.0 / l100) : ""));
            t1.setTextColor(ACCENT_GREEN);
            t1.setTextSize(14);
            t1.setTypeface(Typeface.DEFAULT_BOLD);
            card.addView(t1);

            TextView t2 = new TextView(this);
            t2.setText(String.format(Locale.US, "%s · Odo %.0f km · %.3f %s/L · %s",
                    dfDate.format(new Date(item.optLong("ts"))), item.optDouble("odometerKm"),
                    item.optDouble("pricePerL"), curSym, item.optString("station", "")));
            t2.setTextColor(TEXT_MUTED);
            t2.setTextSize(12);
            card.addView(t2);

            final String rDocId = item.optString("_docId", "");
            final JSONObject rItem = item;
            card.setOnLongClickListener(new View.OnLongClickListener() {
                @Override public boolean onLongClick(View v) {
                    new AlertDialog.Builder(MainActivity.this)
                            .setTitle("Refuel Entry")
                            .setItems(new String[]{"✏️ Edit Refuel", "🗑️ Delete Refuel"}, new DialogInterface.OnClickListener() {
                                @Override public void onClick(DialogInterface d, int w) {
                                    if (w == 0) showEditRefuelDialog(rItem);
                                    else confirmDelete("refuels", rid, rItem.optLong("ts", 0L), rDocId,
                                            "/api/refuel/del?id=" + rid, "Delete refuel entry?");
                                }
                            }).show();
                    return true;
                }
            });
            parent.addView(card, cardLp(dp(6)));
        } else {
            final long eid = item.optLong("id");
            LinearLayout card = cardLayout();
            card.setPadding(dp(12), dp(10), dp(12), dp(10));
            TextView t1 = new TextView(this);
            final String pPath = item.optString("photoPath", "");
            t1.setText(String.format(Locale.US, "🔧 [%s] %s · %.2f %s%s",
                    item.optString("category"), item.optString("title"), item.optDouble("cost"), curSym,
                    pPath.isEmpty() ? "" : " 🧾"));
            t1.setTextColor(0xFFF472B6);
            t1.setTextSize(14);
            t1.setTypeface(Typeface.DEFAULT_BOLD);
            card.addView(t1);

            double due = item.optDouble("nextDueKm", 0.0);
            double eOdo = item.optDouble("odometerKm", 0.0);
            String eNotes = item.optString("notes", "").trim();
            TextView t2 = new TextView(this);
            t2.setText(String.format(Locale.US, "%s%s%s%s",
                    dfDate.format(new Date(item.optLong("ts"))),
                    eOdo > 0 ? String.format(Locale.US, " · Odo %.0f km", eOdo) : "",
                    due > 0 ? String.format(Locale.US, " · Next due %.0f km", due) : "",
                    eNotes.isEmpty() ? "" : (" · " + eNotes)));
            t2.setTextColor(TEXT_MUTED);
            t2.setTextSize(12);
            card.addView(t2);

            if (!pPath.isEmpty()) {
                card.setOnClickListener(new View.OnClickListener() {
                    @Override public void onClick(View v) { viewReceiptPhoto(pPath); }
                });
            }
            final String eDocId = item.optString("_docId", "");
            final JSONObject eItem = item;
            card.setOnLongClickListener(new View.OnLongClickListener() {
                @Override public boolean onLongClick(View v) {
                    new AlertDialog.Builder(MainActivity.this)
                            .setTitle("Expense Entry")
                            .setItems(new String[]{"✏️ Edit Expense", "🗑️ Delete Expense"}, new DialogInterface.OnClickListener() {
                                @Override public void onClick(DialogInterface d, int w) {
                                    if (w == 0) showEditExpenseDialog(eItem);
                                    else confirmDelete("expenses", eid, eItem.optLong("ts", 0L), eDocId,
                                            "/api/expense/del?id=" + eid, "Delete service/expense entry?");
                                }
                            }).show();
                    return true;
                }
            });
            parent.addView(card, cardLp(dp(6)));
        }
    }

    private void showRefuelDialog() {
        showRefuelFormDialog(null);
    }

    private void showEditRefuelDialog(JSONObject existing) {
        showRefuelFormDialog(existing);
    }

    private void showRefuelFormDialog(final JSONObject existing) {
        final boolean isEdit = existing != null;
        LinearLayout form = new LinearLayout(this);
        form.setOrientation(LinearLayout.VERTICAL);
        form.setPadding(dp(18), dp(12), dp(18), dp(4));

        double bestOdo = getBestCurrentOdometerKm();
        String odoInit = isEdit
                ? (existing.optDouble("odometerKm", 0.0) > 0 ? String.format(Locale.US, "%.0f", existing.optDouble("odometerKm")) : (bestOdo > 0 ? String.format(Locale.US, "%.0f", bestOdo) : ""))
                : (bestOdo > 0 ? String.format(Locale.US, "%.0f", bestOdo) : "");
        String litInit = isEdit && existing.optDouble("liters", 0.0) > 0 ? String.format(Locale.US, "%.2f", existing.optDouble("liters")) : "";
        String pplInit = isEdit && existing.optDouble("pricePerL", 0.0) > 0
                ? String.format(Locale.US, "%.3f", existing.optDouble("pricePerL"))
                : String.format(Locale.US, "%.2f", curFuelPrice);
        String totInit = isEdit && existing.optDouble("totalCost", 0.0) > 0
                ? String.format(Locale.US, "%.2f", existing.optDouble("totalCost")) : "";
        String stInit = isEdit && !"Auto-Detected".equalsIgnoreCase(existing.optString("station", ""))
                ? existing.optString("station", "") : "";

        final EditText etOdo = dlgField(form, "Odometer (km)", InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL, odoInit);
        final EditText etLit = dlgField(form, "Liters (auto if Price & Total entered)", InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL, litInit);
        final EditText etPrice = dlgField(form, "Price per Liter (" + curSym + "/L)", InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL, pplInit);
        final EditText etTot = dlgField(form, "Total Cost (" + curSym + " — auto if Liters & Price entered)", InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL, totInit);

        TextView tvPreview = new TextView(this);
        tvPreview.setTextSize(12);
        tvPreview.setTypeface(Typeface.DEFAULT_BOLD);
        tvPreview.setPadding(dp(2), dp(6), dp(2), dp(4));
        form.addView(tvPreview);

        LinearLayout stRow = new LinearLayout(this);
        stRow.setOrientation(LinearLayout.HORIZONTAL);
        stRow.setGravity(Gravity.BOTTOM);
        LinearLayout stBox = new LinearLayout(this);
        stBox.setOrientation(LinearLayout.VERTICAL);
        final EditText etStation = dlgField(stBox, "Station", InputType.TYPE_CLASS_TEXT, stInit);
        stRow.addView(stBox, new LinearLayout.LayoutParams(0, -2, 1f));
        Button btnDlgSt = chipBtn("📍 Nearest", 0xFF1E3A8A, null);
        LinearLayout.LayoutParams bdLp = new LinearLayout.LayoutParams(-2, dp(40));
        bdLp.leftMargin = dp(8);
        stRow.addView(btnDlgSt, bdLp);
        form.addView(stRow);

        final TextView tvStHint = new TextView(this);
        tvStHint.setTextColor(0xFF64748B);
        tvStHint.setTextSize(11);
        tvStHint.setPadding(dp(2), dp(4), dp(2), dp(4));
        form.addView(tvStHint);

        HorizontalScrollView chipsScroll = new HorizontalScrollView(this);
        chipsScroll.setHorizontalScrollBarEnabled(false);
        final LinearLayout chipsRow = new LinearLayout(this);
        chipsRow.setOrientation(LinearLayout.HORIZONTAL);
        chipsScroll.addView(chipsRow);
        form.addView(chipsScroll, new LinearLayout.LayoutParams(-1, -2));

        final JSONArray refsHist = getCachedRefuelsArray();
        btnDlgSt.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                lookupStationsInto(etStation, tvStHint, chipsRow, refsHist, true, true);
            }
        });

        final CheckBox cbFull = new CheckBox(this);
        cbFull.setText("Full Tank Fill-Up");
        cbFull.setChecked(!isEdit || existing.optBoolean("fullTank", true));
        form.addView(cbFull);

        FuelCalcBinder.attach(etLit, etPrice, etTot, etOdo, cbFull, tvPreview,
                curSym, getLastFullRefuelOdoKm(existing), etLit.getCurrentTextColor(), ACCENT_GREEN);
        lookupStationsInto(etStation, tvStHint, chipsRow, refsHist, false, TextUtils.isEmpty(stInit));

        ScrollView sv = new ScrollView(this);
        sv.addView(form);
        new AlertDialog.Builder(this)
                .setTitle(isEdit ? "Edit Refuel (Diesel)" : "Log Refuel (Diesel)")
                .setView(sv)
                .setPositiveButton(isEdit ? "Update Refuel" : "Save Refuel", new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface d, int w) {
                        try {
                            double odo = parseD(etOdo.getText().toString(), 0);
                            double[] resolved = FuelCalcBinder.resolveRefuelTriple(
                                    parseD(etLit.getText().toString(), 0),
                                    parseD(etPrice.getText().toString(), 0),
                                    parseD(etTot.getText().toString(), 0));
                            double lit = resolved[0], ppl = resolved[1], tot = resolved[2];
                            if (lit <= 0 && odo <= 0 && tot <= 0) {
                                Toast.makeText(MainActivity.this, "Enter liters or total cost", Toast.LENGTH_SHORT).show();
                                return;
                            }
                            if (ppl > 0.2) {
                                curFuelPrice = ppl;
                                if (cacheDb != null) cacheDb.putMeta("last_fuel_price", String.valueOf(ppl));
                            }
                            final JSONObject payload = new JSONObject();
                            if (isEdit) {
                                if (existing.optLong("id", 0L) > 0) payload.put("id", existing.optLong("id"));
                                if (existing.optLong("ts", 0L) > 0) payload.put("ts", existing.optLong("ts"));
                                String docId = existing.optString("_docId", "");
                                if (!TextUtils.isEmpty(docId)) payload.put("_docId", docId);
                            }
                            payload.put("odometerKm", odo);
                            payload.put("liters", lit);
                            payload.put("pricePerL", ppl);
                            payload.put("totalCost", tot > 0 ? tot : (lit * ppl));
                            payload.put("fullTank", cbFull.isChecked());
                            payload.put("fuelType", isEdit ? existing.optString("fuelType", "Diesel") : "Diesel");
                            payload.put("station", etStation.getText().toString().trim());
                            postGarageCmd("/api/refuel/add", payload, isEdit ? "Refuel updated!" : "Refuel saved!");
                        } catch (Throwable ignored) {}
                    }
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void showExpenseDialog() {
        showExpenseFormDialog(null);
    }

    private void showEditExpenseDialog(JSONObject existing) {
        showExpenseFormDialog(existing);
    }

    private double estimateOdoForDateStr(String dateStr, double fallbackOdo) {
        try {
            if (!TextUtils.isEmpty(dateStr)) {
                Date d = new SimpleDateFormat("yyyy-MM-dd", Locale.US).parse(dateStr.trim());
                if (d != null) {
                    java.util.Calendar cal = java.util.Calendar.getInstance();
                    cal.setTime(d);
                    cal.set(java.util.Calendar.HOUR_OF_DAY, 23);
                    cal.set(java.util.Calendar.MINUTE, 59);
                    cal.set(java.util.Calendar.SECOND, 59);
                    if (drivingCalendar != null) {
                        double est = drivingCalendar.estimateOdoAtMs(cal.getTimeInMillis());
                        if (est > 0.0) return Math.round(est);
                    }
                }
            }
        } catch (Throwable ignored) {}
        if (drivingCalendar != null && drivingCalendar.getTotalCalcOdoKm() > 0.0) {
            return Math.round(drivingCalendar.getTotalCalcOdoKm());
        }
        return fallbackOdo > 0.0 ? Math.round(fallbackOdo) : 0.0;
    }

    private void showExpenseFormDialog(final JSONObject existing) {
        final boolean isEdit = existing != null;
        LinearLayout form = new LinearLayout(this);
        form.setOrientation(LinearLayout.VERTICAL);
        form.setPadding(dp(18), dp(12), dp(18), dp(4));

        final Spinner spCat = new Spinner(this);
        String[] cats = {"Service / Oil", "DSG Service", "Brakes", "Tires", "Timing / Engine", "Insurance / Reg", "Wash / Care", "Repair", "Other"};
        spCat.setAdapter(new ArrayAdapter<>(this, android.R.layout.simple_spinner_dropdown_item, cats));
        if (isEdit) {
            String curCat = existing.optString("category", "");
            for (int i = 0; i < cats.length; i++) {
                if (cats[i].equalsIgnoreCase(curCat)) { spCat.setSelection(i); break; }
            }
        }
        form.addView(spCat);

        pendingReceiptPath = isEdit ? existing.optString("photoPath", "") : "";
        final SimpleDateFormat isoDate = new SimpleDateFormat("yyyy-MM-dd", Locale.US);
        final String initDate = isEdit && existing.optLong("ts", 0L) > 0L
                ? isoDate.format(new Date(existing.optLong("ts")))
                : isoDate.format(new Date());
        final EditText etDate = dlgField(form, "Date (YYYY-MM-DD)", InputType.TYPE_CLASS_TEXT, initDate);
        final EditText etTitle = dlgField(form, "Title (e.g. DSG Oil + Filter, Castrol 5W-30)", InputType.TYPE_CLASS_TEXT,
                isEdit ? existing.optString("title", "") : "");
        final EditText etCost = dlgField(form, "Total Cost (" + curSym + ")", InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL,
                isEdit && existing.optDouble("cost", 0.0) > 0 ? String.format(Locale.US, "%.2f", existing.optDouble("cost")) : "");
        double existingOdo = isEdit ? existing.optDouble("odometerKm", 0.0) : 0.0;
        double initOdo = existingOdo > 0 ? existingOdo : estimateOdoForDateStr(initDate, latestOdometerKm);
        final EditText etOdo = dlgField(form, "Odometer (km · auto from day if 0)", InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL,
                initOdo > 0 ? String.format(Locale.US, "%.0f", initOdo) : "");
        etDate.setOnFocusChangeListener(new View.OnFocusChangeListener() {
            @Override public void onFocusChange(View v, boolean hasFocus) {
                if (!hasFocus && (!isEdit || existing.optDouble("odometerKm", 0.0) <= 0.0)) {
                    double dOdo = estimateOdoForDateStr(etDate.getText().toString(), latestOdometerKm);
                    if (dOdo > 0) etOdo.setText(String.format(Locale.US, "%.0f", dOdo));
                }
            }
        });
        final EditText etDue = dlgField(form, "Next Service Due km (optional, e.g. 245000)", InputType.TYPE_CLASS_NUMBER,
                isEdit && existing.optDouble("nextDueKm", 0.0) > 0 ? String.format(Locale.US, "%.0f", existing.optDouble("nextDueKm")) : "");
        final EditText etNotes = dlgField(form, "Notes (optional)", InputType.TYPE_CLASS_TEXT,
                isEdit ? existing.optString("notes", "") : "");
        tvPendingReceiptLbl = new TextView(this);
        tvPendingReceiptLbl.setText(TextUtils.isEmpty(pendingReceiptPath) ? "Receipt: None attached" : "Receipt: Attached ✓");
        tvPendingReceiptLbl.setTextColor(TEXT_MUTED);
        tvPendingReceiptLbl.setTextSize(12);
        form.addView(tvPendingReceiptLbl);
        form.addView(actionBtn("Attach Receipt Photo 🧾", 0xFF334155, new View.OnClickListener() {
            @Override public void onClick(View v) {
                receiptPickerForInline = false;
                Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
                i.addCategory(Intent.CATEGORY_OPENABLE);
                i.setType("image/*");
                try { startActivityForResult(i, REQ_RECEIPT_PHOTO); } catch (Throwable ignored) {}
            }
        }), cardLp(dp(6)));

        new AlertDialog.Builder(this)
                .setTitle((isEdit ? "Edit " : "Add ") + "Service / Car Expense (" + curSym + ")")
                .setView(form)
                .setPositiveButton(isEdit ? "Update Expense" : "Save Expense", new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface d, int w) {
                        try {
                            String rawTitle = etTitle.getText().toString().trim();
                            double costVal = parseD(etCost.getText().toString(), 0);
                            if (rawTitle.isEmpty() && costVal <= 0) {
                                Toast.makeText(MainActivity.this, "Enter expense title or cost", Toast.LENGTH_SHORT).show();
                                return;
                            }
                            if (rawTitle.isEmpty()) rawTitle = "Maintenance";
                            if (rawTitle.length() > 200) rawTitle = rawTitle.substring(0, 200);
                            String notes = etNotes.getText().toString().trim();
                            if (notes.length() > 1500) notes = notes.substring(0, 1500);
                            String dtStr = etDate.getText().toString().trim();
                            long chosenTs = isEdit ? existing.optLong("ts", System.currentTimeMillis()) : System.currentTimeMillis();
                            if (!dtStr.isEmpty() && (!isEdit || !dtStr.equals(initDate))) {
                                try {
                                    Date parsedD = isoDate.parse(dtStr);
                                    if (parsedD != null) {
                                        java.util.Calendar c = java.util.Calendar.getInstance();
                                        c.setTime(parsedD);
                                        c.set(java.util.Calendar.HOUR_OF_DAY, 12);
                                        chosenTs = c.getTimeInMillis();
                                    }
                                } catch (Throwable ignored) {}
                            }
                            double odoVal = parseD(etOdo.getText().toString(), 0);
                            if (odoVal <= 0.0) odoVal = estimateOdoForDateStr(dtStr, latestOdometerKm);
                            JSONObject payload = new JSONObject();
                            if (isEdit) {
                                if (existing.optLong("id", 0L) > 0) payload.put("id", existing.optLong("id"));
                                String docId = existing.optString("_docId", "");
                                if (!TextUtils.isEmpty(docId)) payload.put("_docId", docId);
                            }
                            payload.put("ts", chosenTs);
                            payload.put("category", String.valueOf(spCat.getSelectedItem()));
                            payload.put("title", rawTitle);
                            payload.put("cost", costVal);
                            payload.put("odometerKm", odoVal);
                            payload.put("nextDueKm", parseD(etDue.getText().toString(), 0));
                            payload.put("notes", notes);
                            payload.put("photoPath", pendingReceiptPath);
                            postGarageCmd("/api/expense/add", payload, isEdit ? "Expense updated!" : "Expense saved!");
                        } catch (Throwable ignored) {}
                    }
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void showDpfHistoryDialog() {
        JSONArray regs = cacheDb != null ? cacheDb.getCachedDpfRegens(30) : new JSONArray();
        java.util.List<String[]> rows = new java.util.ArrayList<>();
        for (int i = 0; i < regs.length(); i++) {
            JSONObject r = regs.optJSONObject(i);
            if (r == null) continue;
            String hdr = String.format(Locale.US, "%s · %s", dfShort.format(new Date(r.optLong("startMs"))), r.optString("status"));
            String sub = String.format(Locale.US, "Odo %.0f -> %.0f km (%.1f km · %d min · Peak %.0f°C)%s",
                    r.optDouble("startOdoKm"), r.optDouble("endOdoKm"),
                    r.optDouble("distanceKm"), r.optLong("durationSec") / 60L,
                    r.optDouble("peakTempC", -999.0) > -40 ? r.optDouble("peakTempC") : 0.0,
                    TextUtils.isEmpty(r.optString("reason", "")) ? "" : (" · " + r.optString("reason")));
            rows.add(new String[]{hdr, sub});
        }
        showStyledCardsDialog("DPF Regeneration History", rows,
                "No DPF regenerations logged yet. Auto-triggers during active filter cleaning or tap '+ Log Regen'.",
                null, null);
    }

    private void showDtcHistoryDialog() {
        JSONArray hist = cacheDb != null ? cacheDb.getCachedDtcHistory(40) : new JSONArray();
        java.util.List<String[]> rows = new java.util.ArrayList<>();
        for (int i = 0; i < hist.length(); i++) {
            JSONObject h = hist.optJSONObject(i);
            if (h == null) continue;
            String code = h.optString("code");
            String desc = h.optString("desc", DtcLookup.describe(code));
            String ff = h.optString("freezeFrame", "");
            String hdr = String.format(Locale.US, "%s · %s [%s] @ %.0f km",
                    dfShort.format(new Date(h.optLong("ts"))), code, h.optString("status"), h.optDouble("odometerKm"));
            String sub = desc + (ff.isEmpty() ? "" : ("\nSnapshot: " + ff));
            rows.add(new String[]{hdr, sub});
        }
        showStyledCardsDialog("Engine Fault History", rows, "No fault codes recorded.",
                "Mechanic Report", new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface d, int w) { exportMechanicReportHtml(); }
                });
    }

    private void confirmClearDtcs() {
        new AlertDialog.Builder(this)
                .setTitle("Clear Engine Fault Codes?")
                .setMessage("This asks the engine computer to clear stored fault codes and turn off the Check Engine light.")
                .setPositiveButton("Clear Codes", new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface d, int w) {
                        sendSimpleCmd("/api/dtc/clear", "Requested fault code reset");
                    }
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void confirmDelete(final String path, String msg) {
        confirmDelete("", 0L, 0L, "", path, msg);
    }

    private void confirmDelete(final String colName, final long rowId, final long itemTs,
                               final String explicitDocId, final String path, String msg) {
        new AlertDialog.Builder(this)
                .setMessage(msg)
                .setPositiveButton("Delete", new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface d, int w) {
                        final String host = AssistantApiClient.getEffectiveHost(MainActivity.this);
                        new Thread(new Runnable() {
                            @Override public void run() {
                                boolean fbOn = FirebaseCloudClient.isSignedIn(MainActivity.this);
                                if (fbOn && !TextUtils.isEmpty(colName)) {
                                    String docId = explicitDocId;
                                    if (TextUtils.isEmpty(docId)) {
                                        docId = (colName.equals("refuels") ? "r_" : (colName.equals("expenses") ? "e_" : ""))
                                                + (rowId > 0L ? rowId : itemTs);
                                    }
                                    boolean delOk = FirebaseCloudClient.deleteUserDoc(MainActivity.this, colName + "/" + docId);
                                    if (!delOk) {
                                        cacheDb.enqueueOp("fb_delete:" + colName + "/" + docId, new JSONObject());
                                    }
                                    removeLocalCachedGarageItem(colName, rowId, itemTs, docId);
                                    pingHeadunitCloudPullAsync();
                                } else {
                                    AssistantApiClient.triggerCommand(MainActivity.this, host, path);
                                }
                                handler.post(new Runnable() { @Override public void run() { refreshGarageAsync(); } });
                            }
                        }).start();
                    }
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void recomputeGarageCacheTotals(JSONObject g) {
        try {
            if (g == null) return;
            JSONArray refs = g.optJSONArray("refuels");
            JSONArray exps = g.optJSONArray("expenses");
            double fTot = 0.0, litTot = 0.0, sTot = 0.0, maxOdo = g.optDouble("latestOdometerKm", 0.0);
            double firstOdo = -1.0, fuelSpanL = 0.0, costSpan = 0.0;
            if (refs != null) {
                java.util.List<JSONObject> sorted = jsonArrayToList(refs);
                java.util.Collections.sort(sorted, new java.util.Comparator<JSONObject>() {
                    @Override public int compare(JSONObject a, JSONObject b) {
                        int c = Double.compare(a.optDouble("odometerKm", 0.0), b.optDouble("odometerKm", 0.0));
                        return c != 0 ? c : Long.compare(a.optLong("ts", 0L), b.optLong("ts", 0L));
                    }
                });
                double prevOdo = -1.0;
                for (JSONObject r : sorted) {
                    double ro = r.optDouble("odometerKm", 0.0);
                    double lit = r.optDouble("liters", 0.0);
                    double cost = r.optDouble("totalCost", 0.0);
                    fTot += cost;
                    litTot += lit;
                    if (ro > maxOdo) maxOdo = ro;
                    if (ro > 0.0) {
                        if (firstOdo < 0) firstOdo = ro;
                        else { fuelSpanL += lit; costSpan += cost; }
                        if (prevOdo > 0 && ro > prevOdo + 5.0 && lit > 0) {
                            r.put("calcL100", (lit / (ro - prevOdo)) * 100.0);
                        }
                        prevOdo = ro;
                    }
                }
                g.put("refuelCount", refs.length());
                g.put("totalFuelCost", fTot);
                g.put("totalLiters", litTot);
            }
            if (exps != null) {
                for (int i = 0; i < exps.length(); i++) {
                    JSONObject e = exps.optJSONObject(i);
                    if (e == null) continue;
                    sTot += e.optDouble("cost", 0.0);
                    double eo = e.optDouble("odometerKm", 0.0);
                    if (eo > maxOdo) maxOdo = eo;
                }
                g.put("expenseCount", exps.length());
                g.put("totalServiceCost", sTot);
            }
            if (maxOdo > 0) g.put("latestOdometerKm", maxOdo);
            if (firstOdo > 0 && maxOdo > firstOdo + 10.0) {
                double span = maxOdo - firstOdo;
                if (fuelSpanL > 0) g.put("avgL100", (fuelSpanL / span) * 100.0);
                if (costSpan > 0) g.put("fuelCostPer100", (costSpan / span) * 100.0);
                g.put("totalCostPerKm", (costSpan + sTot) / span);
            }
        } catch (Throwable ignored) {}
    }

    private void upsertLocalCachedGarageItem(String colName, String docId, JSONObject item) {
        try {
            JSONObject g = cacheDb.getCachedGarage();
            if (g == null) g = new JSONObject();
            JSONArray arr = g.optJSONArray(colName);
            if (arr == null) arr = new JSONArray();
            JSONObject copy = new JSONObject(item.toString());
            if (!TextUtils.isEmpty(docId)) copy.put("_docId", docId);
            long idVal = copy.optLong("id", 0L);
            long tsVal = copy.optLong("ts", 0L);
            JSONArray next = new JSONArray();
            next.put(copy);
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.optJSONObject(i);
                if (o == null) continue;
                boolean sameDoc = !TextUtils.isEmpty(docId) && docId.equals(o.optString("_docId", ""));
                boolean sameId = idVal > 0L && o.optLong("id", -1L) == idVal;
                boolean sameTs = tsVal > 0L && o.optLong("ts", -1L) == tsVal;
                if (sameDoc || sameId || sameTs) continue;
                next.put(o);
            }
            g.put(colName, next);
            recomputeGarageCacheTotals(g);
            cacheDb.cacheGarage(g);
        } catch (Throwable ignored) {}
    }

    private void removeLocalCachedGarageItem(String colName, long rowId, long itemTs, String docId) {
        try {
            JSONObject g = cacheDb.getCachedGarage();
            if (g == null) return;
            JSONArray arr = g.optJSONArray(colName);
            if (arr == null) return;
            JSONArray next = new JSONArray();
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.optJSONObject(i);
                if (o == null) continue;
                boolean matchDoc = !TextUtils.isEmpty(docId) && docId.equals(o.optString("_docId", ""));
                boolean matchId = rowId > 0L && o.optLong("id", -1L) == rowId;
                boolean matchTs = itemTs > 0L && o.optLong("ts", -1L) == itemTs;
                if (matchDoc || matchId || matchTs) continue;
                next.put(o);
            }
            g.put(colName, next);
            recomputeGarageCacheTotals(g);
            cacheDb.cacheGarage(g);
        } catch (Throwable ignored) {}
    }

    private void postGarageCmd(final String path, final JSONObject payload, final String msg) {
        final String host = AssistantApiClient.getEffectiveHost(this);
        new Thread(new Runnable() {
            @Override public void run() {
                final boolean fbOn = FirebaseCloudClient.isSignedIn(MainActivity.this);
                boolean synced = false;
                if (fbOn && payload != null) {
                    try {
                        long nowTs = System.currentTimeMillis();
                        String targetPath = null;
                        JSONObject targetDoc = null;
                        String cacheCol = null;
                        String docIdOnly = "";
                        if ("/api/vehicle/profile".equals(path)) {
                            targetDoc = new JSONObject(payload.toString());
                            targetDoc.put("updatedMs", nowTs);
                            targetPath = "profile/vehicle";
                            cacheDb.saveCachedVehicleProfile(targetDoc);
                        } else if ("/api/refuel/add".equals(path)) {
                            targetDoc = new JSONObject(payload.toString());
                            String explicitDocId = targetDoc.optString("_docId", "");
                            targetDoc.remove("_docId");
                            if (!targetDoc.has("ts")) targetDoc.put("ts", nowTs);
                            long docTs = targetDoc.optLong("ts", nowTs);
                            long rid = targetDoc.optLong("id", 0L);
                            targetDoc.put("updatedMs", nowTs);
                            docIdOnly = !TextUtils.isEmpty(explicitDocId) ? explicitDocId : ("r_" + (rid > 0 ? rid : docTs));
                            targetPath = "refuels/" + docIdOnly;
                            cacheCol = "refuels";
                        } else if ("/api/expense/add".equals(path)) {
                            targetDoc = new JSONObject(payload.toString());
                            String explicitDocId = targetDoc.optString("_docId", "");
                            targetDoc.remove("_docId");
                            if (!targetDoc.has("ts")) targetDoc.put("ts", nowTs);
                            long docTs = targetDoc.optLong("ts", nowTs);
                            long eid = targetDoc.optLong("id", 0L);
                            targetDoc.put("updatedMs", nowTs);
                            docIdOnly = !TextUtils.isEmpty(explicitDocId) ? explicitDocId : ("e_" + (eid > 0 ? eid : docTs));
                            targetPath = "expenses/" + docIdOnly;
                            cacheCol = "expenses";
                        } else if ("/api/geofence/add".equals(path)) {
                            targetDoc = new JSONObject();
                            targetDoc.put("name", payload.optString("name", "Zone"));
                            targetDoc.put("lat", payload.optDouble("lat", 0.0));
                            targetDoc.put("lon", payload.optDouble("lon", 0.0));
                            targetDoc.put("radiusM", payload.optDouble("radiusM", 180.0));
                            targetDoc.put("createdTs", nowTs);
                            targetDoc.put("updatedMs", nowTs);
                            targetPath = "geofences/g_" + nowTs;
                        } else if ("/api/service/update".equals(path)) {
                            long sid = payload.optLong("id", 0L);
                            String explicitDocId = payload.optString("_docId", "");
                            double odoKm = payload.optDouble("odoKm", 0.0);
                            double iv = payload.optDouble("intervalKm", 0.0);
                            double nextDue = (odoKm > 0 && iv > 0) ? (odoKm + iv) : 0.0;
                            targetDoc = new JSONObject();
                            if (sid > 0) targetDoc.put("id", sid);
                            targetDoc.put("title", payload.optString("title"));
                            targetDoc.put("intervalKm", iv);
                            targetDoc.put("lastOdoKm", odoKm);
                            targetDoc.put("nextDueKm", nextDue);
                            targetDoc.put("dueDate", payload.optString("dueDate", ""));
                            targetDoc.put("updatedMs", nowTs);
                            String sKey = !TextUtils.isEmpty(explicitDocId) ? explicitDocId : (sid > 0 ? ("s_" + sid) : ("s_" + nowTs));
                            targetPath = "service_items/" + sKey;
                            double cost = payload.optDouble("cost", 0.0);
                            if (cost > 0.0) {
                                JSONObject exDoc = new JSONObject();
                                exDoc.put("ts", nowTs);
                                exDoc.put("category", "Service / Checklist");
                                exDoc.put("title", TextUtils.isEmpty(payload.optString("title")) ? "Scheduled Maintenance" : payload.optString("title"));
                                exDoc.put("cost", cost);
                                exDoc.put("odometerKm", odoKm);
                                exDoc.put("nextDueKm", nextDue);
                                exDoc.put("notes", "Service checklist");
                                exDoc.put("updatedMs", nowTs);
                                String exPath = "expenses/e_" + nowTs;
                                if (!FirebaseCloudClient.patchUserDoc(MainActivity.this, exPath, exDoc)) {
                                    cacheDb.enqueueOp("fb_patch:" + exPath, exDoc);
                                }
                                upsertLocalCachedGarageItem("expenses", "e_" + nowTs, exDoc);
                            }
                        }
                        if (targetPath != null && targetDoc != null) {
                            if (cacheCol != null) upsertLocalCachedGarageItem(cacheCol, docIdOnly, targetDoc);
                            synced = FirebaseCloudClient.patchUserDoc(MainActivity.this, targetPath, targetDoc);
                            if (!synced) cacheDb.enqueueOp("fb_patch:" + targetPath, targetDoc);
                            pingHeadunitCloudPullAsync();
                        }
                    } catch (Throwable ignored) {}
                } else {
                    JSONObject cleanPayload = payload;
                    try {
                        if (payload != null && payload.has("_docId")) {
                            cleanPayload = new JSONObject(payload.toString());
                            cleanPayload.remove("_docId");
                        }
                    } catch (Throwable ignored) {}
                    JSONObject res = AssistantApiClient.postJson(MainActivity.this, host, path, cleanPayload);
                    synced = res != null && (res.optBoolean("ok", false)
                            || ("/api/vehicle/profile".equals(path) && (res.has("makeModel") || res.has("updatedMs"))));
                    if (!synced) cacheDb.enqueueOp(path, cleanPayload);
                }
                final boolean finalSynced = synced;
                handler.post(new Runnable() {
                    @Override public void run() {
                        Toast.makeText(MainActivity.this,
                                finalSynced ? msg : (fbOn ? "Queued offline — will sync to Firebase when online" : "Saved on Phone (will auto-sync to car on connect)"),
                                Toast.LENGTH_LONG).show();
                        refreshGarageAsync();
                        if ("/api/geofence/add".equals(path)) refreshGeofencesAsync();
                    }
                });
            }
        }).start();
    }

    private void startCameraStream(final String viewMode) {
        activeCamView = viewMode;
        final String host = AssistantApiClient.getEffectiveHost(this);
        mjpegView.startSmartStream(MainActivity.this, host, viewMode);
        if (AssistantApiClient.getTransportMode(this) == AssistantApiClient.MODE_AUTO && !AssistantApiClient.sUsingRelay) {
            new Thread(new Runnable() {
                @Override public void run() {
                    AssistantApiClient.triggerCommand(MainActivity.this, host, "/api/camera/start?view=" + viewMode);
                }
            }).start();
        }
    }

    private void snapToGallery() {
        final String host = AssistantApiClient.getEffectiveHost(this);
        new Thread(new Runnable() {
            @Override public void run() {
                final String res = AssistantApiClient.saveSnapshotToGallery(MainActivity.this, host, activeCamView);
                handler.post(new Runnable() {
                    @Override public void run() { Toast.makeText(MainActivity.this, res, Toast.LENGTH_LONG).show(); }
                });
            }
        }).start();
    }

    private void openExternalRtsp() {
        final String host = AssistantApiClient.getEffectiveHost(this);
        final String rtsp = "rtsp://" + host + ":" + AssistantApiClient.AVM_RTSP_PORT + "/ivicar";
        new Thread(new Runnable() {
            @Override public void run() {
                AssistantApiClient.triggerCommand(MainActivity.this, host, "/api/camera/start?view=" + activeCamView);
            }
        }).start();
        try {
            ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
            if (cm != null) cm.setPrimaryClip(ClipData.newPlainText("RTSP", rtsp));
        } catch (Throwable ignored) {}
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(rtsp)));
        } catch (Throwable t) {
            Toast.makeText(this, "Copied RTSP URL (open in VLC): " + rtsp, Toast.LENGTH_LONG).show();
        }
    }

    private void refreshDvrListAsync() {
        final String host = AssistantApiClient.getEffectiveHost(this);
        new Thread(new Runnable() {
            @Override public void run() {
                final JSONArray arr = AssistantApiClient.fetchDvrList(MainActivity.this, host);
                handler.post(new Runnable() { @Override public void run() { renderDvrList(host, arr); } });
            }
        }).start();
    }

    private void renderDvrList(final String host, JSONArray arr) {
        dvrListContainer.removeAllViews();
        if (arr == null || arr.length() == 0) {
            TextView tv = new TextView(this);
            tv.setText("No 360 DVR clips found or AVM HTTP offline.");
            tv.setTextColor(TEXT_MUTED);
            dvrListContainer.addView(tv);
            return;
        }
        for (int i = 0; i < Math.min(20, arr.length()); i++) {
            JSONObject o = arr.optJSONObject(i);
            if (o == null) continue;
            final String path = o.optString("path");
            final String clipName = o.optString("name");
            final long clipSize = o.optLong("size");
            long kb = clipSize / 1024L;
            TextView row = new TextView(this);
            row.setText(clipName + " (" + (kb > 1024 ? (kb / 1024) + " MB" : kb + " KB") + ")  ⬇");
            row.setTextColor(0xFFE2E8F0);
            row.setTextSize(13);
            row.setPadding(0, dp(8), 0, dp(8));
            row.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    if (AssistantApiClient.getTransportMode(MainActivity.this) == AssistantApiClient.MODE_AUTO
                            && !AssistantApiClient.sUsingRelay && !AssistantApiClient.sUsingBluetooth) {
                        try {
                            String u = "http://" + host + ":" + AssistantApiClient.AVM_HTTP_PORT + "/dvr/file?path=" + Uri.encode(path);
                            startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(u)));
                            return;
                        } catch (Throwable ignored) {}
                    }
                    downloadDvrClipAsync(host, path, clipName, clipSize);
                }
            });
            dvrListContainer.addView(row);
        }
    }

    private void downloadDvrClipAsync(final String host, final String path, final String name, final long size) {
        Toast.makeText(this, "Downloading " + name + " via 4G Relay...", Toast.LENGTH_SHORT).show();
        new Thread(new Runnable() {
            @Override public void run() {
                final String res = AssistantApiClient.downloadDvrClipToDownloads(MainActivity.this, host, path, name, size);
                handler.post(new Runnable() {
                    @Override public void run() { Toast.makeText(MainActivity.this, res, Toast.LENGTH_LONG).show(); }
                });
            }
        }).start();
    }

    private void refreshLastParkSnapPreview() {
        try {
            java.io.File f = new java.io.File(getFilesDir(), "last_park_360.jpg");
            if (f.isFile() && f.length() > 512 && ivLastParkSnap != null) {
                Bitmap bmp = BitmapFactory.decodeFile(f.getAbsolutePath());
                if (bmp != null) {
                    ivLastParkSnap.setImageBitmap(bmp);
                    ivLastParkSnap.setVisibility(View.VISIBLE);
                    String tsStr = cacheDb != null ? cacheDb.getMeta("last_park_snap_ts", "") : "";
                    if (tvLastParkMeta != null && !TextUtils.isEmpty(tsStr)) {
                        tvLastParkMeta.setText("Captured: " + dfShort.format(new Date(Long.parseLong(tsStr))));
                    }
                }
            }
        } catch (Throwable ignored) {}
    }

    private void fetchParkSnapAsync() {
        final String host = AssistantApiClient.getEffectiveHost(this);
        Toast.makeText(this, "Fetching saved park photo from car...", Toast.LENGTH_SHORT).show();
        new Thread(new Runnable() {
            @Override public void run() {
                byte[] jpg = AssistantApiClient.fetchParkSnapBytes(MainActivity.this, host);
                if (jpg != null && jpg.length > 512) {
                    try {
                        java.io.File outF = new java.io.File(getFilesDir(), "last_park_360.jpg");
                        try (java.io.FileOutputStream fos = new java.io.FileOutputStream(outF)) { fos.write(jpg); }
                        cacheDb.putMeta("last_park_snap_ts", String.valueOf(System.currentTimeMillis()));
                    } catch (Throwable ignored) {}
                    handler.post(new Runnable() {
                        @Override public void run() { refreshLastParkSnapPreview(); }
                    });
                } else {
                    handler.post(new Runnable() {
                        @Override public void run() { Toast.makeText(MainActivity.this, "No Last-Park photo saved on car yet", Toast.LENGTH_SHORT).show(); }
                    });
                }
            }
        }).start();
    }

    private void showLastParkSnapDialog() {
        java.io.File f = new java.io.File(getFilesDir(), "last_park_360.jpg");
        if (!f.isFile() || f.length() < 512) {
            fetchParkSnapAsync();
            return;
        }
        ImageView iv = new ImageView(this);
        iv.setImageBitmap(BitmapFactory.decodeFile(f.getAbsolutePath()));
        iv.setAdjustViewBounds(true);
        new AlertDialog.Builder(this)
                .setTitle("Last-Park 360° Snapshot")
                .setView(iv)
                .setPositiveButton("Refresh from Car", new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface d, int w) { fetchParkSnapAsync(); }
                })
                .setNegativeButton("Close", null)
                .show();
    }

    private void showAnalyticsDialog() {
        JSONObject cached = cacheDb != null ? cacheDb.getCachedAnalytics() : null;
        if (cached == null) cached = computeAnalyticsFromCachedTrips();
        final AnalyticsChartView[] chartRef = new AnalyticsChartView[1];
        final TextView[] metaRef = new TextView[1];
        final JSONArray[] daysRef = new JSONArray[1];
        final JSONArray[] monthsRef = new JSONArray[1];
        renderAnalyticsModal(cached, chartRef, metaRef, daysRef, monthsRef);
        final String host = AssistantApiClient.getEffectiveHost(this);
        new Thread(new Runnable() {
            @Override public void run() {
                final JSONObject liveA = AssistantApiClient.fetchAnalytics(MainActivity.this, host);
                final JSONObject src = liveA != null ? liveA : computeAnalyticsFromCachedTrips();
                if (src != null && cacheDb != null) {
                    cacheDb.putMeta("last_analytics_json", src.toString());
                    handler.post(new Runnable() {
                        @Override public void run() {
                            if (chartRef[0] != null && metaRef[0] != null) {
                                daysRef[0] = src.optJSONArray("days") != null ? src.optJSONArray("days") : new JSONArray();
                                monthsRef[0] = src.optJSONArray("months") != null ? src.optJSONArray("months") : new JSONArray();
                                chartRef[0].setData(daysRef[0]);
                                updateAnaSummary(metaRef[0], daysRef[0]);
                            }
                        }
                    });
                }
            }
        }).start();
    }

    private JSONObject computeAnalyticsFromCachedTrips() {
        JSONObject out = new JSONObject();
        try {
            JSONArray trips = cacheDb != null ? cacheDb.getCachedTrips() : lastTripsArr;
            if (trips == null) trips = new JSONArray();
            SimpleDateFormat dfDay = new SimpleDateFormat("yyyy-MM-dd", Locale.US);
            SimpleDateFormat dfMon = new SimpleDateFormat("yyyy-MM", Locale.US);
            java.util.TreeMap<String, double[]> dMap = new java.util.TreeMap<>();
            java.util.TreeMap<String, double[]> mMap = new java.util.TreeMap<>();
            long now = System.currentTimeMillis();
            double wNowKm = 0, wNowL = 0, wPrevKm = 0, wPrevL = 0;
            long wNowDrv = 0, wNowIdl = 0;
            double mNowKm = 0, mNowL = 0, mPrevKm = 0;
            long mEcoSum = 0, mEcoCnt = 0;
            for (int i = 0; i < trips.length(); i++) {
                JSONObject t = trips.optJSONObject(i);
                if (t == null) continue;
                long sm = t.optLong("startMs", 0L);
                if (sm <= 0L) continue;
                double km = Math.max(0.0, t.optDouble("distanceKm", 0.0));
                double fl = Math.max(0.0, t.optDouble("fuelLiters", 0.0));
                double dl = Math.max(0.0, t.optDouble("driveFuelL", fl));
                double il = Math.max(0.0, t.optDouble("idleFuelL", 0.0));
                long ds = Math.max(0L, t.optLong("driveSec", t.optLong("durationSec", 0L)));
                long is = Math.max(0L, t.optLong("idleSec", 0L));
                String dk = dfDay.format(new Date(sm));
                String mk = dfMon.format(new Date(sm));
                double[] da = dMap.get(dk); if (da == null) { da = new double[5]; dMap.put(dk, da); }
                da[0] += km; da[1] += dl; da[2] += il; da[3] += ds; da[4] += is;
                double[] ma = mMap.get(mk); if (ma == null) { ma = new double[5]; mMap.put(mk, ma); }
                ma[0] += km; ma[1] += dl; ma[2] += il; ma[3] += ds; ma[4] += is;
                long ageDays = (now - sm) / 86400_000L;
                if (ageDays < 7) { wNowKm += km; wNowL += fl; wNowDrv += ds; wNowIdl += is; }
                else if (ageDays < 14) { wPrevKm += km; wPrevL += fl; }
                if (ageDays < 30) { mNowKm += km; mNowL += fl; mEcoSum += t.optInt("drivingScore", 100); mEcoCnt++; }
                else if (ageDays < 60) { mPrevKm += km; }
            }
            JSONArray days = new JSONArray();
            java.util.List<String> dKeys = new ArrayList<>(dMap.keySet());
            for (int i = Math.max(0, dKeys.size() - 14); i < dKeys.size(); i++) {
                String k = dKeys.get(i); double[] a = dMap.get(k);
                days.put(new JSONObject().put("label", k.substring(5)).put("km", a[0]).put("driveFuelL", a[1])
                        .put("idleFuelL", a[2]).put("driveSec", (long) a[3]).put("idleSec", (long) a[4])
                        .put("cost", (a[1] + a[2]) * curFuelPrice));
            }
            JSONArray months = new JSONArray();
            java.util.List<String> mKeys = new ArrayList<>(mMap.keySet());
            for (int i = Math.max(0, mKeys.size() - 6); i < mKeys.size(); i++) {
                String k = mKeys.get(i); double[] a = mMap.get(k);
                months.put(new JSONObject().put("label", k).put("km", a[0]).put("driveFuelL", a[1])
                        .put("idleFuelL", a[2]).put("driveSec", (long) a[3]).put("idleSec", (long) a[4])
                        .put("cost", (a[1] + a[2]) * curFuelPrice));
            }
            out.put("days", days);
            out.put("months", months);
            out.put("weekNow", new JSONObject().put("km", wNowKm).put("fuelL", wNowL).put("cost", wNowL * curFuelPrice)
                    .put("idlePct", (wNowDrv + wNowIdl) > 0 ? Math.round((wNowIdl * 100.0) / (wNowDrv + wNowIdl)) : 0));
            out.put("weekPrev", new JSONObject().put("km", wPrevKm).put("cost", wPrevL * curFuelPrice));
            out.put("monthNow", new JSONObject().put("km", mNowKm).put("fuelL", mNowL).put("cost", mNowL * curFuelPrice)
                    .put("ecoAvg", mEcoCnt > 0 ? (int) (mEcoSum / mEcoCnt) : 100));
            out.put("monthPrev", new JSONObject().put("km", mPrevKm).put("cost", (mPrevKm * 0.065) * curFuelPrice));
        } catch (Throwable ignored) {}
        return out;
    }

    private void renderAnalyticsModal(final JSONObject ana, final AnalyticsChartView[] chartRef, final TextView[] metaRef,
                                      final JSONArray[] daysRef, final JSONArray[] monthsRef) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(14), dp(10), dp(14), dp(10));
        box.setBackgroundColor(BG_PAGE);

        final AnalyticsChartView chart = new AnalyticsChartView(this);
        final TextView tvMeta = new TextView(this);
        tvMeta.setTextColor(0xFFE2E8F0);
        tvMeta.setTextSize(12);
        tvMeta.setPadding(0, dp(8), 0, 0);

        daysRef[0] = ana != null && ana.optJSONArray("days") != null ? ana.optJSONArray("days") : new JSONArray();
        monthsRef[0] = ana != null && ana.optJSONArray("months") != null ? ana.optJSONArray("months") : new JSONArray();
        chartRef[0] = chart;
        metaRef[0] = tvMeta;
        chart.setData(daysRef[0]);

        if (ana != null && ana.has("weekNow")) {
            JSONObject wn = ana.optJSONObject("weekNow"), wp = ana.optJSONObject("weekPrev");
            JSONObject mn = ana.optJSONObject("monthNow"), mp = ana.optJSONObject("monthPrev");
            TextView tvDigest = new TextView(this);
            tvDigest.setTextColor(ACCENT_CYAN);
            tvDigest.setTextSize(11);
            tvDigest.setPadding(0, 0, 0, dp(8));
            tvDigest.setText(String.format(Locale.US,
                    "7d Now: %.1f km · %.1fL (%.1f %s · Idle %d%%)  vs Prev 7d: %.1f km · %.1f %s\n"
                    + "30d Now: %.1f km · %.1fL (%.1f %s · Eco %d)  vs Prev 30d: %.1f km · %.1f %s",
                    wn != null ? wn.optDouble("km") : 0, wn != null ? wn.optDouble("fuelL") : 0,
                    wn != null ? wn.optDouble("cost") : 0, curSym, wn != null ? wn.optInt("idlePct") : 0,
                    wp != null ? wp.optDouble("km") : 0, wp != null ? wp.optDouble("cost") : 0, curSym,
                    mn != null ? mn.optDouble("km") : 0, mn != null ? mn.optDouble("fuelL") : 0,
                    mn != null ? mn.optDouble("cost") : 0, curSym, mn != null ? mn.optInt("ecoAvg", 100) : 100,
                    mp != null ? mp.optDouble("km") : 0, mp != null ? mp.optDouble("cost") : 0, curSym));
            box.addView(tvDigest);
        }

        LinearLayout toggleRow = row2();
        toggleRow.addView(actionBtn("Daily (14d)", ACCENT_GREEN, new View.OnClickListener() {
            @Override public void onClick(View v) { chart.setData(daysRef[0]); updateAnaSummary(tvMeta, daysRef[0]); }
        }), btnLp(0));
        toggleRow.addView(actionBtn("Monthly (6m)", ACCENT_BLUE, new View.OnClickListener() {
            @Override public void onClick(View v) { chart.setData(monthsRef[0]); updateAnaSummary(tvMeta, monthsRef[0]); }
        }), btnLp(dp(8)));
        box.addView(toggleRow);
        box.addView(chart, cardLp(dp(8)));
        updateAnaSummary(tvMeta, daysRef[0]);
        box.addView(tvMeta);

        new AlertDialog.Builder(this)
                .setTitle("Fuel (Green=Drive · Amber=Idle) Analytics")
                .setView(box)
                .setPositiveButton("Close", null)
                .show();
    }

    private void updateAnaSummary(TextView tv, JSONArray arr) {
        if (arr == null || arr.length() == 0) {
            tv.setText("No logged analytics yet.");
            return;
        }
        double km = 0, dL = 0, iL = 0, cost = 0;
        long dS = 0, iS = 0;
        for (int i = 0; i < arr.length(); i++) {
            JSONObject o = arr.optJSONObject(i);
            if (o == null) continue;
            km += o.optDouble("km"); dL += o.optDouble("driveFuelL");
            iL += o.optDouble("idleFuelL"); cost += o.optDouble("cost");
            dS += o.optLong("driveSec"); iS += o.optLong("idleSec");
        }
        tv.setText(String.format(Locale.US,
                "Range Total: %.1f km · %.2f L (%.2f %s)\nDrive: %s (%.2f L)  |  Idle Waste: %s (%.2f L)",
                km, dL + iL, cost, curSym, formatDuration(dS), dL, formatDuration(iS), iL));
    }

    private void showPerfHistoryDialog() {
        JSONObject p = cacheDb != null ? cacheDb.getCachedPerf() : null;
        java.util.List<String[]> rows = new java.util.ArrayList<>();
        if (p != null) {
            rows.add(new String[]{"Personal Records", String.format(Locale.US,
                    "0–60: %s · 0–100: %s · 80–120: %s · 1/4 mi: %s · 100–0: %s",
                    p.optDouble("best060") > 0 ? String.format(Locale.US, "%.2fs", p.optDouble("best060")) : "--",
                    p.optDouble("best0100") > 0 ? String.format(Locale.US, "%.2fs", p.optDouble("best0100")) : "--",
                    p.optDouble("best80120") > 0 ? String.format(Locale.US, "%.2fs", p.optDouble("best80120")) : "--",
                    p.optDouble("bestQtr") > 0 ? String.format(Locale.US, "%.2fs", p.optDouble("bestQtr")) : "--",
                    p.optDouble("bestBrakeDistM") > 0 ? String.format(Locale.US, "%.1fm", p.optDouble("bestBrakeDistM")) : "--")});
            JSONArray runs = p.optJSONArray("runs");
            if (runs != null) {
                for (int i = 0; i < runs.length(); i++) {
                    JSONObject r = runs.optJSONObject(i);
                    String tp = r.optString("type");
                    String meta = r.optString("meta", "");
                    rows.add(new String[]{
                            String.format(Locale.US, "%s · %.2f%s", tp, r.optDouble("timeSec"), "100-0".equals(tp) ? " m" : " s"),
                            dfShort.format(new Date(r.optLong("ts"))) + " · " + (meta.isEmpty() ? String.format(Locale.US, "%.0f km/h · %d RPM", r.optDouble("peakSpd"), r.optInt("peakRpm")) : meta)
                    });
                }
            }
        }
        showStyledCardsDialog("Performance Runs", rows,
                "No acceleration or braking runs recorded yet. Stop briefly to arm the timer.", null, null);
    }

    private void showAddGeofenceDialog() {
        final double lat = lastCarLat != 0.0 ? lastCarLat : lastParkedLat;
        final double lon = lastCarLon != 0.0 ? lastCarLon : lastParkedLon;
        if (lat == 0.0 && lon == 0.0) {
            Toast.makeText(this, "Need car GPS location first", Toast.LENGTH_SHORT).show();
            return;
        }
        LinearLayout form = new LinearLayout(this);
        form.setOrientation(LinearLayout.VERTICAL);
        form.setPadding(dp(18), dp(12), dp(18), dp(4));
        final EditText etName = dlgField(form, "Zone Name (Home, Work, Garage)", InputType.TYPE_CLASS_TEXT, "Home");
        final EditText etRad = dlgField(form, "Radius (meters)", InputType.TYPE_CLASS_NUMBER, "180");
        new AlertDialog.Builder(this)
                .setTitle("Create Car Geofence Zone")
                .setView(form)
                .setPositiveButton("Save Zone", new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface d, int w) {
                        try {
                            String zName = etName.getText().toString().trim();
                            if (zName.isEmpty()) zName = "Zone";
                            if (zName.length() > 120) zName = zName.substring(0, 120);
                            JSONObject p = new JSONObject();
                            p.put("name", zName);
                            p.put("lat", lat); p.put("lon", lon);
                            p.put("radiusM", parseD(etRad.getText().toString(), 180.0));
                            postGarageCmd("/api/geofence/add", p, "Geofence saved!");
                            refreshGeofencesAsync();
                        } catch (Throwable ignored) {}
                    }
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void showGeofencesDialog() {
        refreshGeofencesAsync();
        JSONArray zs = cacheDb != null ? cacheDb.getCachedGeofences() : new JSONArray();
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < zs.length(); i++) {
            JSONObject z = zs.optJSONObject(i);
            if (z == null) continue;
            sb.append(String.format(Locale.US, "• %s (%.0fm radius) @ %.4f, %.4f\n",
                    z.optString("name"), z.optDouble("radiusM"), z.optDouble("lat"), z.optDouble("lon")));
        }
        if (sb.length() == 0) sb.append("No geofence zones configured yet. Tap '+ Set Geofence' near your car.");
        new AlertDialog.Builder(this).setTitle("Geofence Zones").setMessage(sb.toString()).setPositiveButton("Close", null).show();
    }

    private void refreshGeofencesAsync() {
        if (mapWeb != null && cacheDb != null) {
            MapWebHelper.showGeofences(mapWeb, cacheDb.getCachedGeofences());
        }
        final String host = AssistantApiClient.getEffectiveHost(this);
        new Thread(new Runnable() {
            @Override public void run() {
                JSONArray zs = null;
                if (FirebaseCloudClient.isSignedIn(MainActivity.this)) {
                    zs = FirebaseCloudClient.listUserCollectionStrict(MainActivity.this, "geofences", 100);
                }
                if (zs == null) {
                    zs = AssistantApiClient.fetchGeofences(MainActivity.this, host);
                }
                final JSONArray fzs = zs;
                if (fzs != null && cacheDb != null) {
                    cacheDb.saveCachedGeofences(fzs);
                    handler.post(new Runnable() {
                        @Override public void run() { if (mapWeb != null) MapWebHelper.showGeofences(mapWeb, fzs); }
                    });
                }
            }
        }).start();
    }

    private void showOscilloscopeDialog() {
        liveScopeView = new OscilloscopeView(this);
        new AlertDialog.Builder(this)
                .setTitle("Live TDI Sensor Oscilloscope")
                .setView(liveScopeView)
                .setPositiveButton("Close", new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface d, int w) { liveScopeView = null; }
                })
                .setOnDismissListener(new DialogInterface.OnDismissListener() {
                    @Override public void onDismiss(DialogInterface d) { liveScopeView = null; }
                })
                .show();
    }

    private void showTripExportMenu() {
        if (activeLoadedTrip == null) return;
        String[] opts = {"Elevation & Speed Slope Chart", "Export CSV Telemetry", "Export GPX Track", "Export Google Earth KML",
                "🏷️ Tag Trip...", "🗑️ Delete Trip"};
        new AlertDialog.Builder(this)
                .setTitle("Trip Tools & Export")
                .setItems(opts, new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface d, int which) {
                        if (which == 0) showElevationChartDialog();
                        else if (which == 1) exportActiveTripCsv();
                        else if (which == 2) exportActiveTripGpx();
                        else if (which == 3) exportActiveTripKml();
                        else if (which == 4) showTripTagPicker(activeLoadedTrip.optLong("id"), activeLoadedTrip.optString("tag", ""));
                        else confirmDeleteTrip(activeLoadedTrip.optLong("id"));
                    }
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void showElevationChartDialog() {
        ElevationChartView ec = new ElevationChartView(this);
        ec.setPoints(activeLoadedTrip != null ? activeLoadedTrip.optJSONArray("points") : new JSONArray());
        new AlertDialog.Builder(this)
                .setTitle(String.format(Locale.US, "Elevation Gain: +%.0f m",
                        activeLoadedTrip != null ? activeLoadedTrip.optDouble("elevGainM", 0.0) : 0.0))
                .setView(ec)
                .setPositiveButton("Close", null)
                .show();
    }

    private void exportActiveTripGpx() {
        JSONArray pts = activeLoadedTrip != null ? activeLoadedTrip.optJSONArray("points") : null;
        if (pts == null || pts.length() == 0) return;
        StringBuilder sb = new StringBuilder("<?xml version=\"1.0\" encoding=\"UTF-8\"?><gpx version=\"1.1\" creator=\"PassatB7\"><trk><name>PassatB7 Trip</name><trkseg>\n");
        SimpleDateFormat iso = new SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US);
        for (int i = 0; i < pts.length(); i++) {
            JSONObject p = pts.optJSONObject(i);
            if (p == null) continue;
            sb.append(String.format(Locale.US, "<trkpt lat=\"%f\" lon=\"%f\"><ele>%.1f</ele><time>%s</time></trkpt>\n",
                    p.optDouble("lat"), p.optDouble("lon"), p.optDouble("alt", 0.0), iso.format(new Date(p.optLong("ts")))));
        }
        sb.append("</trkseg></trk></gpx>");
        shareTextFile("PassatB7_Trip_" + activeLoadedTrip.optLong("id") + ".gpx", sb.toString());
    }

    private void exportActiveTripKml() {
        JSONArray pts = activeLoadedTrip != null ? activeLoadedTrip.optJSONArray("points") : null;
        if (pts == null || pts.length() == 0) return;
        StringBuilder sb = new StringBuilder("<?xml version=\"1.0\" encoding=\"UTF-8\"?><kml xmlns=\"http://www.opengis.net/kml/2.2\"><Document><Placemark><name>PassatB7 Route</name><LineString><coordinates>\n");
        for (int i = 0; i < pts.length(); i++) {
            JSONObject p = pts.optJSONObject(i);
            if (p != null) sb.append(String.format(Locale.US, "%f,%f,%.1f ", p.optDouble("lon"), p.optDouble("lat"), p.optDouble("alt", 0.0)));
        }
        sb.append("\n</coordinates></LineString></Placemark></Document></kml>");
        shareTextFile("PassatB7_Trip_" + activeLoadedTrip.optLong("id") + ".kml", sb.toString());
    }

    private void shareTextFile(String subject, String body) {
        Intent send = new Intent(Intent.ACTION_SEND);
        send.setType("text/plain");
        send.putExtra(Intent.EXTRA_SUBJECT, subject);
        send.putExtra(Intent.EXTRA_TEXT, body);
        try { startActivity(Intent.createChooser(send, "Share " + subject)); } catch (Throwable ignored) {}
    }

    private void shareLiveDriveHtml() {
        final String host = AssistantApiClient.getEffectiveHost(this);
        Toast.makeText(this, "Creating encrypted Follow-My-Drive HTML tracker...", Toast.LENGTH_SHORT).show();
        new Thread(new Runnable() {
            @Override public void run() {
                JSONObject res = AssistantApiClient.triggerCommand(MainActivity.this, host, "/api/share/start");
                final String tok = res != null ? res.optString("token", "") : "";
                handler.post(new Runnable() {
                    @Override public void run() {
                        if (tok.isEmpty()) {
                            Toast.makeText(MainActivity.this, "Connect to car first to activate Live Share", Toast.LENGTH_SHORT).show();
                            return;
                        }
                        String html = LiveShareHtml.build(tok);
                        String fname = "PassatB7_FollowLive_" + System.currentTimeMillis() + ".html";
                        try {
                            android.content.ContentValues cv = new android.content.ContentValues();
                            cv.put(android.provider.MediaStore.MediaColumns.DISPLAY_NAME, fname);
                            cv.put(android.provider.MediaStore.MediaColumns.MIME_TYPE, "text/html");
                            if (Build.VERSION.SDK_INT >= 29) {
                                cv.put(android.provider.MediaStore.MediaColumns.RELATIVE_PATH, android.os.Environment.DIRECTORY_DOWNLOADS + "/PassatB7_Live");
                                android.net.Uri u = getContentResolver().insert(android.provider.MediaStore.Downloads.EXTERNAL_CONTENT_URI, cv);
                                if (u != null) {
                                    try (java.io.OutputStream os = getContentResolver().openOutputStream(u)) {
                                        os.write(html.getBytes(java.nio.charset.StandardCharsets.UTF_8));
                                    }
                                    Toast.makeText(MainActivity.this, "Live Token: " + tok + " · Saved Downloads/PassatB7_Live/" + fname, Toast.LENGTH_LONG).show();
                                    Intent send = new Intent(Intent.ACTION_SEND);
                                    send.setType("text/html");
                                    send.putExtra(Intent.EXTRA_STREAM, u);
                                    send.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                                    try { startActivity(Intent.createChooser(send, "Share Live Tracker HTML")); } catch (Throwable ignored) {}
                                    return;
                                }
                            }
                        } catch (Throwable ignored) {}
                        Toast.makeText(MainActivity.this, "Live Share Token Active: " + tok, Toast.LENGTH_LONG).show();
                    }
                });
            }
        }).start();
    }

    private void triggerWalkaroundBurst() {
        final String host = AssistantApiClient.getEffectiveHost(this);
        Toast.makeText(this, "Capturing 5-Angle 360° Walkaround Burst...", Toast.LENGTH_SHORT).show();
        new Thread(new Runnable() {
            @Override public void run() {
                final JSONObject res = AssistantApiClient.fetchWalkaround(MainActivity.this, host);
                handler.post(new Runnable() {
                    @Override public void run() { showWalkaroundGallery(res); }
                });
            }
        }).start();
    }

    private void showWalkaroundGallery(JSONObject res) {
        JSONArray frames = res != null ? res.optJSONArray("frames") : null;
        if (frames == null || frames.length() == 0) {
            Toast.makeText(this, "Walkaround unavailable (AVM cameras must have power)", Toast.LENGTH_SHORT).show();
            return;
        }
        ScrollView sv = new ScrollView(this);
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(dp(12), dp(8), dp(12), dp(8));
        for (int i = 0; i < frames.length(); i++) {
            JSONObject f = frames.optJSONObject(i);
            if (f == null) continue;
            TextView lbl = new TextView(this);
            lbl.setText("View: " + f.optString("view", "").toUpperCase(Locale.US));
            lbl.setTextColor(ACCENT_CYAN);
            lbl.setTypeface(Typeface.DEFAULT_BOLD);
            lbl.setPadding(0, dp(6), 0, dp(4));
            col.addView(lbl);
            byte[] b = android.util.Base64.decode(f.optString("b64", ""), android.util.Base64.DEFAULT);
            Bitmap bmp = BitmapFactory.decodeByteArray(b, 0, b.length);
            if (bmp != null) {
                ImageView iv = new ImageView(this);
                iv.setImageBitmap(bmp);
                iv.setAdjustViewBounds(true);
                col.addView(iv, new LinearLayout.LayoutParams(-1, dp(180)));
            }
        }
        sv.addView(col);
        new AlertDialog.Builder(this).setTitle("360° Walkaround Burst (" + frames.length() + " Angles)").setView(sv).setPositiveButton("Close", null).show();
    }

    private void showCarSettingsDialog() {
        LinearLayout form = new LinearLayout(this);
        form.setOrientation(LinearLayout.VERTICAL);
        form.setPadding(dp(18), dp(12), dp(18), dp(4));
        final Spinner spCur = new Spinner(this);
        final String[] curs = {"BAM", "EUR", "USD", "GBP"};
        spCur.setAdapter(new ArrayAdapter<>(this, android.R.layout.simple_spinner_dropdown_item, curs));
        form.addView(spCur);
        final EditText etPrice = dlgField(form, "Diesel Price per Liter (" + curSym + ")", InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL,
                String.format(Locale.US, "%.2f", curFuelPrice));
        final EditText etTank = dlgField(form, "Tank Capacity (Liters)", InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL, "70");
        final EditText etCal = dlgField(form, "Gauge Calibration Offset (% e.g. 0 or -3)", InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_SIGNED | InputType.TYPE_NUMBER_FLAG_DECIMAL, "0");
        final EditText etFCal = dlgField(form, "OBD Fuel Multiplier (e.g. 1.00)", InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL,
                String.format(Locale.US, "%.3f", curFuelCal));
        final EditText etSpdLim = dlgField(form, "Offline Speed Limit TTS Alert (km/h, 0 = Off)", InputType.TYPE_CLASS_NUMBER,
                String.valueOf(curSpeedLimKmh));
        final EditText etNavMix = dlgField(form, "Navigation Volume Mix (0-10, -1 = Off, Default 8)",
                InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_SIGNED,
                String.valueOf(curNavMixLvl));
        final CheckBox cbGala = new CheckBox(this);
        cbGala.setText("GALA+ Speed-Sensitive Headunit Volume");
        cbGala.setChecked(curGalaOn);
        form.addView(cbGala);

        ScrollView cfgScroll = new ScrollView(this);
        cfgScroll.addView(form);

        new AlertDialog.Builder(this)
                .setTitle("Currency (BAM / KM), Tank, Nav Mix & Alerts")
                .setView(cfgScroll)
                .setPositiveButton("Apply", new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface d, int w) {
                        String sel = String.valueOf(spCur.getSelectedItem());
                        double fp = parseD(etPrice.getText().toString(), 2.45);
                        double tk = parseD(etTank.getText().toString(), 70.0);
                        double cal = parseD(etCal.getText().toString(), 0.0);
                        double fCal = parseD(etFCal.getText().toString(), 1.0);
                        int lim = (int) Math.round(parseD(etSpdLim.getText().toString(), 0.0));
                        int navMix = (int) Math.round(parseD(etNavMix.getText().toString(), 8.0));
                        boolean gala = cbGala.isChecked();
                        saveCarSettingsToCloudOrCar(sel, fp, tk, cal, fCal, lim, gala, "Saved Car Config, Nav Mix & GALA+!");
                        applyRemoteNavMixAsync(navMix);
                    }
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void applyRemoteNavMixAsync(final int level) {
        final int clamped = level < 0 ? -1 : Math.max(0, Math.min(10, level));
        curNavMixLvl = clamped;
        final String host = AssistantApiClient.getEffectiveHost(this);
        runBg(new Runnable() {
            @Override public void run() {
                try {
                    JSONObject p = new JSONObject();
                    p.put("level", clamped < 0 ? "off" : String.valueOf(clamped));
                    JSONObject res = AssistantApiClient.postJson(MainActivity.this, host, "/api/audio/nav_mix", p);
                    if ((res == null || !res.optBoolean("ok", false)) && FirebaseCloudClient.isSignedIn(MainActivity.this)) {
                        enqueueCloudCommandSync("SET_NAV_MIX", 0.0, 0.0, "Nav Mix " + clamped,
                                clamped < 0 ? "off" : String.valueOf(clamped));
                    }
                } catch (Throwable ignored) {}
            }
        });
    }

    private void applySuggestedFuelCalibration() {
        saveCarSettingsToCloudOrCar("BAM".equals(curSym) ? "BAM" : curSym, curFuelPrice, 70.0, 0.0,
                lastSuggestedFuelCal, curSpeedLimKmh, curGalaOn,
                String.format(Locale.US, "Calibrated OBD fuel ×%.3f!", lastSuggestedFuelCal));
        if (tvFuelCalBanner != null) tvFuelCalBanner.setVisibility(View.GONE);
    }

    private void saveCarSettingsToCloudOrCar(final String sel, final double fp, final double tk, final double cal,
                                             final double fCal, final int lim, final boolean gala, final String msg) {
        final String host = AssistantApiClient.getEffectiveHost(this);
        new Thread(new Runnable() {
            @Override public void run() {
                boolean ok = false;
                if (FirebaseCloudClient.isSignedIn(MainActivity.this)) {
                    try {
                        JSONObject cfg = new JSONObject();
                        cfg.put("currencyCode", sel);
                        cfg.put("currencySymbol", "BAM".equals(sel) ? "KM" : ("EUR".equals(sel) ? "€" : ("GBP".equals(sel) ? "£" : "$")));
                        cfg.put("fuelPrice", fp);
                        cfg.put("tankCapacityL", tk);
                        cfg.put("tankCalOffsetPct", cal);
                        cfg.put("fuelCalFactor", fCal);
                        cfg.put("speedLimitWarnKmh", lim);
                        cfg.put("galaEnabled", gala);
                        cfg.put("updatedMs", System.currentTimeMillis());
                        ok = FirebaseCloudClient.patchUserDoc(MainActivity.this, "settings/car_config", cfg);
                        if (!ok) { cacheDb.enqueueOp("fb_patch:settings/car_config", cfg); ok = true; }
                        pingHeadunitCloudPullAsync();
                    } catch (Throwable ignored) {}
                } else {
                    String path = "/api/config?currency=" + sel + "&fuelPrice=" + fp + "&tankL=" + tk
                            + "&tankCal=" + cal + "&fuelCal=" + fCal + "&speedLimit=" + lim + "&gala=" + (gala ? "1" : "0");
                    JSONObject r = AssistantApiClient.triggerCommand(MainActivity.this, host, path);
                    ok = r != null && r.optBoolean("ok", true);
                }
                final boolean fOk = ok;
                handler.post(new Runnable() {
                    @Override public void run() {
                        Toast.makeText(MainActivity.this, fOk ? msg : "Connect to car or Firebase to save config", Toast.LENGTH_SHORT).show();
                    }
                });
            }
        }).start();
    }

    private String buildOfflineReportHtml(boolean mechanicMode) {
        try {
            SimpleDateFormat dfLocal = new SimpleDateFormat("dd MMM HH:mm", Locale.getDefault());
            JSONObject gar = lastGarageObj != null ? lastGarageObj : (cacheDb != null ? cacheDb.getCachedGarage() : null);
            JSONObject prof = cacheDb != null ? cacheDb.getCachedVehicleProfile() : null;
            JSONArray dtcs = cacheDb != null ? cacheDb.getCachedDtcHistory(40) : new JSONArray();
            JSONArray regs = cacheDb != null ? cacheDb.getCachedDpfRegens(30) : new JSONArray();
            JSONArray trips = cacheDb != null ? cacheDb.getCachedTrips() : lastTripsArr;
            String title = mechanicMode ? "VW Passat B7 — Mechanic & DTC Health Report" : "VW Passat B7 — Monthly Summary & Expense Report";
            String mm = prof != null ? prof.optString("makeModel", "VW Passat B7 2.0 TDI 130kW DSG") : "VW Passat B7 2.0 TDI 130kW DSG";
            String plate = prof != null ? prof.optString("plate", "--") : "--";
            String vin = prof != null ? prof.optString("vin", "--") : "--";
            double odo = Math.max(latestOdometerKm, gar != null ? gar.optDouble("latestOdometerKm", 0.0) : 0.0);
            StringBuilder h = new StringBuilder();
            h.append("<!doctype html><html><head><meta charset='utf-8'><title>").append(TextUtils.htmlEncode(title))
             .append("</title><style>body{font-family:sans-serif;max-width:860px;margin:24px auto;color:#0f172a;line-height:1.45}h1{font-size:20px;border-bottom:2px solid #cbd5e1;padding-bottom:6px}h2{font-size:15px;margin-top:20px;color:#1e293b}table{width:100%;border-collapse:collapse;font-size:13px;margin-top:8px}th,td{border:1px solid #cbd5e1;padding:6px 8px;text-align:left}th{background:#f1f5f9}.kpi{display:inline-block;margin:6px 12px 6px 0;padding:8px 12px;background:#f8fafc;border:1px solid #cbd5e1;border-radius:6px}</style></head><body>");
            h.append("<h1>").append(TextUtils.htmlEncode(title)).append("</h1>");
            h.append("<p><b>Vehicle:</b> ").append(TextUtils.htmlEncode(mm)).append(" · <b>Plate:</b> ").append(TextUtils.htmlEncode(plate))
             .append(" · <b>VIN:</b> ").append(TextUtils.htmlEncode(vin)).append(" · <b>Odometer:</b> ").append(String.format(Locale.US, "%.0f km", odo))
             .append(" · <b>Generated:</b> ").append(TextUtils.htmlEncode(dfLocal.format(new Date()))).append("</p>");
            if (gar != null) {
                h.append("<div><span class='kpi'><b>Avg Fuel:</b> ").append(String.format(Locale.US, "%.2f L/100km", gar.optDouble("avgL100", 0.0)))
                 .append("</span><span class='kpi'><b>Fuel Spend:</b> ").append(String.format(Locale.US, "%.2f %s", gar.optDouble("totalFuelCost", 0.0), TextUtils.htmlEncode(curSym)))
                 .append("</span><span class='kpi'><b>Service Spend:</b> ").append(String.format(Locale.US, "%.2f %s", gar.optDouble("totalServiceCost", 0.0), TextUtils.htmlEncode(curSym)))
                 .append("</span></div>");
            }
            if (mechanicMode) {
                h.append("<h2>DTC Fault History (").append(dtcs != null ? dtcs.length() : 0).append(")</h2><table><tr><th>Date</th><th>Status</th><th>Code</th><th>Odo</th><th>Description</th></tr>");
                if (dtcs != null) {
                    for (int i = 0; i < dtcs.length(); i++) {
                        JSONObject d = dtcs.optJSONObject(i);
                        if (d == null) continue;
                        String code = d.optString("code");
                        h.append("<tr><td>").append(TextUtils.htmlEncode(dfLocal.format(new Date(d.optLong("ts")))))
                         .append("</td><td>").append(TextUtils.htmlEncode(d.optString("status")))
                         .append("</td><td>").append(TextUtils.htmlEncode(code))
                         .append("</td><td>").append(String.format(Locale.US, "%.0f km", d.optDouble("odometerKm")))
                         .append("</td><td>").append(TextUtils.htmlEncode(d.optString("desc", DtcLookup.describe(code))))
                         .append("</td></tr>");
                    }
                }
                h.append("</table><h2>DPF Regenerations (").append(regs != null ? regs.length() : 0).append(")</h2><table><tr><th>Date</th><th>Status</th><th>Dist</th><th>Dur</th><th>Peak Temp</th></tr>");
                if (regs != null) {
                    for (int i = 0; i < regs.length(); i++) {
                        JSONObject r = regs.optJSONObject(i);
                        if (r == null) continue;
                        h.append("<tr><td>").append(TextUtils.htmlEncode(dfLocal.format(new Date(r.optLong("startMs")))))
                         .append("</td><td>").append(TextUtils.htmlEncode(r.optString("status")))
                         .append("</td><td>").append(String.format(Locale.US, "%.1f km", r.optDouble("distanceKm")))
                         .append("</td><td>").append(r.optLong("durationSec") / 60L).append(" min")
                         .append("</td><td>").append(String.format(Locale.US, "%.0f °C", r.optDouble("peakTempC", 0.0)))
                         .append("</td></tr>");
                    }
                }
                h.append("</table>");
            } else {
                h.append("<h2>Recent Trips (").append(trips != null ? trips.length() : 0).append(")</h2><table><tr><th>Date</th><th>Tag</th><th>Dist</th><th>Fuel</th><th>Avg Spd</th><th>Score</th></tr>");
                if (trips != null) {
                    int lim = Math.min(trips.length(), 150);
                    for (int i = 0; i < lim; i++) {
                        JSONObject t = trips.optJSONObject(i);
                        if (t == null) continue;
                        h.append("<tr><td>").append(TextUtils.htmlEncode(dfLocal.format(new Date(t.optLong("startMs")))))
                         .append("</td><td>").append(TextUtils.htmlEncode(t.optString("tag", "")))
                         .append("</td><td>").append(String.format(Locale.US, "%.1f km", t.optDouble("distanceKm")))
                         .append("</td><td>").append(String.format(Locale.US, "%.2f L", t.optDouble("fuelLiters")))
                         .append("</td><td>").append(String.format(Locale.US, "%.0f km/h", t.optDouble("avgSpeed")))
                         .append("</td><td>").append(t.optInt("drivingScore", 0)).append("</td></tr>");
                    }
                }
                h.append("</table>");
            }
            h.append("</body></html>");
            return h.toString();
        } catch (Throwable ignored) {}
        return "";
    }

    private void exportMechanicReportHtml() {
        final String host = AssistantApiClient.getEffectiveHost(this);
        Toast.makeText(this, "Generating VW Passat B7 Mechanic Report...", Toast.LENGTH_SHORT).show();
        new Thread(new Runnable() {
            @Override public void run() {
                String tmpHtml = AssistantApiClient.fetchMechanicReportHtml(MainActivity.this, host);
                if (TextUtils.isEmpty(tmpHtml)) tmpHtml = buildOfflineReportHtml(true);
                final String html = tmpHtml;
                handler.post(new Runnable() {
                    @Override public void run() {
                        if (TextUtils.isEmpty(html)) {
                            Toast.makeText(MainActivity.this, "No vehicle data cached yet for HTML report", Toast.LENGTH_SHORT).show();
                            return;
                        }
                        try {
                            String fname = "PassatB7_HealthReport_" + new SimpleDateFormat("yyyyMMdd_HHmm", Locale.US).format(new Date()) + ".html";
                            if (Build.VERSION.SDK_INT >= 29) {
                                android.content.ContentValues cv = new android.content.ContentValues();
                                cv.put(android.provider.MediaStore.MediaColumns.DISPLAY_NAME, fname);
                                cv.put(android.provider.MediaStore.MediaColumns.MIME_TYPE, "text/html");
                                cv.put(android.provider.MediaStore.MediaColumns.RELATIVE_PATH, android.os.Environment.DIRECTORY_DOWNLOADS + "/PassatB7_Reports");
                                Uri u = getContentResolver().insert(android.provider.MediaStore.Downloads.EXTERNAL_CONTENT_URI, cv);
                                if (u != null) {
                                    try (java.io.OutputStream os = getContentResolver().openOutputStream(u)) {
                                        os.write(html.getBytes(java.nio.charset.StandardCharsets.UTF_8));
                                    }
                                    Intent send = new Intent(Intent.ACTION_SEND);
                                    send.setType("text/html");
                                    send.putExtra(Intent.EXTRA_STREAM, u);
                                    send.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                                    Toast.makeText(MainActivity.this, "Saved Downloads/PassatB7_Reports/" + fname, Toast.LENGTH_LONG).show();
                                    try { startActivity(Intent.createChooser(send, "Share Mechanic Health Report")); } catch (Throwable ignored) {}
                                    return;
                                }
                            }
                        } catch (Throwable ignored) {}
                        shareTextFile("PassatB7_MechanicReport.html", html);
                    }
                });
            }
        }).start();
    }

    private void showServiceChecklistDialog() {
        final String host = AssistantApiClient.getEffectiveHost(this);
        new Thread(new Runnable() {
            @Override public void run() {
                JSONObject tmpRes = null;
                boolean cloudChecked = false;
                if (FirebaseCloudClient.isSignedIn(MainActivity.this)) {
                    JSONArray cItems = FirebaseCloudClient.listUserCollectionStrict(MainActivity.this, "service_items", 50);
                    if (cItems != null) {
                        cloudChecked = true;
                        try {
                            JSONObject cTot = FirebaseCloudClient.getUserDoc(MainActivity.this, "summary/totals");
                            double odo = Math.max(latestOdometerKm, cTot != null ? cTot.optDouble("latestOdometerKm", 0.0) : 0.0);
                            for (int i = 0; i < cItems.length(); i++) {
                                JSONObject s = cItems.optJSONObject(i);
                                if (s == null) continue;
                                double due = s.optDouble("nextDueKm", 0.0);
                                s.put("kmLeft", (due > 0 && odo > 0) ? (due - odo) : -999999.0);
                            }
                            tmpRes = new JSONObject();
                            tmpRes.put("odometerKm", odo);
                            tmpRes.put("items", cItems);
                        } catch (Throwable ignored) {}
                    }
                }
                if (tmpRes == null) {
                    tmpRes = AssistantApiClient.fetchServiceChecklist(MainActivity.this, host);
                }
                final boolean fCloudChecked = cloudChecked;
                final JSONObject res = tmpRes;
                handler.post(new Runnable() {
                    @Override public void run() {
                        final JSONArray items = res != null ? res.optJSONArray("items") : new JSONArray();
                        if (res == null && !fCloudChecked) {
                            Toast.makeText(MainActivity.this, "Connect to car or Firebase to load service checklist", Toast.LENGTH_SHORT).show();
                            return;
                        }
                        final double curOdo = res != null ? res.optDouble("odometerKm", latestOdometerKm) : latestOdometerKm;
                        String[] labels = new String[Math.max(1, items.length())];
                        if (items.length() == 0) {
                            labels[0] = "No service items yet — tap '+ Add Item' below";
                        } else {
                            for (int i = 0; i < items.length(); i++) {
                                JSONObject it = items.optJSONObject(i);
                                double left = it.optDouble("kmLeft", -999999.0);
                                String dt = it.optString("dueDate", "");
                                String st = left > -900000.0 ? String.format(Locale.US, "due in %.0f km", left)
                                        : (!dt.isEmpty() ? ("date " + dt) : "Tap to set baseline");
                                labels[i] = it.optString("title") + " — " + st;
                            }
                        }
                        new AlertDialog.Builder(MainActivity.this)
                                .setTitle("Passat B7 Maintenance Checklist")
                                .setItems(labels, new DialogInterface.OnClickListener() {
                                    @Override public void onClick(DialogInterface d, int w) {
                                        if (items.length() == 0) {
                                            showAddServiceItemDialog(curOdo);
                                            return;
                                        }
                                        final JSONObject it = items.optJSONObject(w);
                                        if (it == null) return;
                                        new AlertDialog.Builder(MainActivity.this)
                                                .setTitle(it.optString("title"))
                                                .setItems(new String[]{"✓ Log Completed / Edit", "🗑️ Delete Service Item"}, new DialogInterface.OnClickListener() {
                                                    @Override public void onClick(DialogInterface dd, int act) {
                                                        if (act == 1) {
                                                            long sid = it.optLong("id", 0L);
                                                            String docId = it.optString("_docId", sid > 0 ? ("s_" + sid) : "");
                                                            confirmDelete("service_items", sid, 0L, docId,
                                                                    "/api/service/del?id=" + sid, "Delete service item '" + it.optString("title") + "'?");
                                                            return;
                                                        }
                                                        LinearLayout f = new LinearLayout(MainActivity.this);
                                                        f.setOrientation(LinearLayout.VERTICAL);
                                                        f.setPadding(dp(18), dp(12), dp(18), dp(4));
                                                        final EditText etOdo = dlgField(f, "Done at Odometer (km)", InputType.TYPE_CLASS_NUMBER,
                                                                curOdo > 0 ? String.format(Locale.US, "%.0f", curOdo) : "");
                                                        final EditText etIv = dlgField(f, "Next Interval (km, e.g. 15000 / 60000)", InputType.TYPE_CLASS_NUMBER,
                                                                String.format(Locale.US, "%.0f", it.optDouble("intervalKm", 15000)));
                                                        final EditText etCost = dlgField(f, "Service Cost (" + curSym + ", optional)", InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL, "0");
                                                        final EditText etDate = dlgField(f, "Expiry / Due Date (optional, yyyy-mm-dd)", InputType.TYPE_CLASS_TEXT, it.optString("dueDate", ""));
                                                        new AlertDialog.Builder(MainActivity.this)
                                                                .setTitle("Log: " + it.optString("title"))
                                                                .setView(f)
                                                                .setPositiveButton("Mark Completed", new DialogInterface.OnClickListener() {
                                                                    @Override public void onClick(DialogInterface ddd, int ww) {
                                                                        try {
                                                                            JSONObject p = new JSONObject();
                                                                            p.put("id", it.optLong("id"));
                                                                            String docId = it.optString("_docId", "");
                                                                            if (!TextUtils.isEmpty(docId)) p.put("_docId", docId);
                                                                            p.put("title", it.optString("title"));
                                                                            p.put("odoKm", parseD(etOdo.getText().toString(), curOdo));
                                                                            p.put("intervalKm", parseD(etIv.getText().toString(), it.optDouble("intervalKm", 15000)));
                                                                            p.put("cost", parseD(etCost.getText().toString(), 0));
                                                                            p.put("dueDate", etDate.getText().toString().trim());
                                                                            postGarageCmd("/api/service/update", p, "Updated service checklist!");
                                                                        } catch (Throwable ignored) {}
                                                                    }
                                                                })
                                                                .setNegativeButton("Cancel", null)
                                                                .show();
                                                    }
                                                })
                                                .show();
                                    }
                                })
                                .setNeutralButton("+ Add Item", new DialogInterface.OnClickListener() {
                                    @Override public void onClick(DialogInterface d, int w) { showAddServiceItemDialog(curOdo); }
                                })
                                .setPositiveButton("Close", null)
                                .show();
                    }
                });
            }
        }).start();
    }

    private void showAddServiceItemDialog(final double curOdo) {
        LinearLayout f = new LinearLayout(this);
        f.setOrientation(LinearLayout.VERTICAL);
        f.setPadding(dp(18), dp(12), dp(18), dp(4));
        final EditText etTitle = dlgField(f, "Service Title (e.g. DSG Oil + Filter, Brake Fluid)", InputType.TYPE_CLASS_TEXT, "");
        final EditText etOdo = dlgField(f, "Last Done Odometer (km)", InputType.TYPE_CLASS_NUMBER,
                curOdo > 0 ? String.format(Locale.US, "%.0f", curOdo) : "");
        final EditText etIv = dlgField(f, "Interval (km, e.g. 15000)", InputType.TYPE_CLASS_NUMBER, "15000");
        final EditText etDate = dlgField(f, "Due Date (optional, yyyy-mm-dd)", InputType.TYPE_CLASS_TEXT, "");
        new AlertDialog.Builder(this)
                .setTitle("Add Maintenance Item")
                .setView(f)
                .setPositiveButton("Save Item", new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface d, int w) {
                        String ttl = etTitle.getText().toString().trim();
                        if (ttl.isEmpty()) {
                            Toast.makeText(MainActivity.this, "Enter service item title", Toast.LENGTH_SHORT).show();
                            return;
                        }
                        try {
                            JSONObject p = new JSONObject();
                            p.put("id", System.currentTimeMillis());
                            p.put("title", ttl);
                            p.put("odoKm", parseD(etOdo.getText().toString(), curOdo));
                            p.put("intervalKm", parseD(etIv.getText().toString(), 15000));
                            p.put("cost", 0.0);
                            p.put("dueDate", etDate.getText().toString().trim());
                            postGarageCmd("/api/service/update", p, "Added service item!");
                        } catch (Throwable ignored) {}
                    }
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void showSentryLoopDialog() {
        final String host = AssistantApiClient.getEffectiveHost(this);
        new Thread(new Runnable() {
            @Override public void run() {
                final JSONObject st = AssistantApiClient.fetchSentryStatus(MainActivity.this, host, "");
                handler.post(new Runnable() {
                    @Override public void run() {
                        boolean active = st != null && st.optBoolean("active", false);
                        long rem = st != null ? st.optLong("remainingSec", 0L) : 0L;
                        JSONArray frames = st != null ? st.optJSONArray("frames") : null;
                        ScrollView sv = new ScrollView(MainActivity.this);
                        LinearLayout col = new LinearLayout(MainActivity.this);
                        col.setOrientation(LinearLayout.VERTICAL);
                        col.setPadding(dp(12), dp(8), dp(12), dp(8));
                        TextView tv = new TextView(MainActivity.this);
                        tv.setText(active ? ("Sentry Loop ACTIVE (" + (rem / 60) + "m " + (rem % 60) + "s left) — snaps on micro-vibration or every 20s")
                                : "Sentry Loop Idle — arm for 10 min remote 360° frame watch over Wi-Fi / 4G.");
                        tv.setPadding(0, 0, 0, dp(8));
                        col.addView(tv);
                        if (frames != null) {
                            for (int i = 0; i < frames.length(); i++) {
                                JSONObject f = frames.optJSONObject(i);
                                if (f == null) continue;
                                TextView lbl = new TextView(MainActivity.this);
                                lbl.setText(dfShort.format(new Date(f.optLong("ts"))) + " · " + f.optString("reason"));
                                lbl.setTextSize(11);
                                col.addView(lbl);
                                byte[] b = android.util.Base64.decode(f.optString("b64", ""), android.util.Base64.DEFAULT);
                                Bitmap bmp = BitmapFactory.decodeByteArray(b, 0, b.length);
                                if (bmp != null) {
                                    ImageView iv = new ImageView(MainActivity.this);
                                    iv.setImageBitmap(bmp);
                                    iv.setAdjustViewBounds(true);
                                    col.addView(iv, new LinearLayout.LayoutParams(-1, dp(160)));
                                }
                            }
                        }
                        sv.addView(col);
                        new AlertDialog.Builder(MainActivity.this)
                                .setTitle("Remote 360° Sentry Loop")
                                .setView(sv)
                                .setPositiveButton(active ? "Disarm Sentry" : "Arm 10 Min", new DialogInterface.OnClickListener() {
                                    @Override public void onClick(DialogInterface d, int w) {
                                        sendSimpleCmd(active ? "/api/camera/sentry?action=stop" : "/api/camera/sentry?action=start&min=10",
                                                active ? "Sentry Disarmed" : "Sentry Loop Armed (10 min)!");
                                    }
                                })
                                .setNegativeButton("Close", null)
                                .show();
                    }
                });
            }
        }).start();
    }

    private JSONObject buildCloudOrCachedBackup() {
        try {
            JSONObject out = new JSONObject();
            out.put("exportedAtMs", System.currentTimeMillis());
            out.put("source", FirebaseCloudClient.isSignedIn(this) ? "firebase_cloud" : "phone_cache");
            boolean fb = FirebaseCloudClient.isSignedIn(this);
            JSONArray trips = fb ? FirebaseCloudClient.listUserCollectionStrict(this, "trips", 5000) : null;
            if (trips == null && cacheDb != null) trips = cacheDb.getCachedTrips();
            JSONArray refs = fb ? FirebaseCloudClient.listUserCollectionStrict(this, "refuels", 500) : null;
            JSONArray exps = fb ? FirebaseCloudClient.listUserCollectionStrict(this, "expenses", 500) : null;
            JSONObject gar = cacheDb != null ? cacheDb.getCachedGarage() : null;
            if (refs == null && gar != null) refs = gar.optJSONArray("refuels");
            if (exps == null && gar != null) exps = gar.optJSONArray("expenses");
            JSONArray geos = fb ? FirebaseCloudClient.listUserCollectionStrict(this, "geofences", 100) : null;
            if (geos == null && cacheDb != null) geos = cacheDb.getCachedGeofences();
            JSONArray svc = fb ? FirebaseCloudClient.listUserCollectionStrict(this, "service_items", 100) : null;
            JSONArray dtcs = fb ? FirebaseCloudClient.listUserCollectionStrict(this, "dtc_history", 200) : null;
            if (dtcs == null && cacheDb != null) dtcs = cacheDb.getCachedDtcHistory(200);
            JSONArray dpf = fb ? FirebaseCloudClient.listUserCollectionStrict(this, "dpf_regens", 100) : null;
            if (dpf == null && cacheDb != null) dpf = cacheDb.getCachedDpfRegens(100);
            JSONObject prof = fb ? FirebaseCloudClient.getUserDoc(this, "profile/vehicle") : null;
            if (prof == null && cacheDb != null) prof = cacheDb.getCachedVehicleProfile();
            JSONObject tires = fb ? FirebaseCloudClient.getUserDoc(this, "profile/tires") : lastTiresObj;
            JSONObject docs = fb ? FirebaseCloudClient.getUserDoc(this, "profile/docs") : lastDocsObj;
            out.put("trips", trips != null ? trips : new JSONArray());
            out.put("refuels", refs != null ? refs : new JSONArray());
            out.put("expenses", exps != null ? exps : new JSONArray());
            out.put("geofences", geos != null ? geos : new JSONArray());
            out.put("service_items", svc != null ? svc : new JSONArray());
            out.put("dtc_history", dtcs != null ? dtcs : new JSONArray());
            out.put("dpf_regens", dpf != null ? dpf : new JSONArray());
            if (prof != null) out.put("vehicleProfile", prof);
            if (tires != null) out.put("tires", tires);
            if (docs != null) out.put("docs", docs);
            return out;
        } catch (Throwable ignored) {}
        return null;
    }

    private void exportFullBackupAsync() {
        final String host = AssistantApiClient.getEffectiveHost(this);
        Toast.makeText(this, "Exporting full JSON database backup...", Toast.LENGTH_SHORT).show();
        new Thread(new Runnable() {
            @Override public void run() {
                JSONObject tmpBk = FirebaseCloudClient.isSignedIn(MainActivity.this)
                        ? buildCloudOrCachedBackup() : null;
                if (tmpBk == null) tmpBk = AssistantApiClient.fetchBackup(MainActivity.this, host);
                if (tmpBk == null) tmpBk = buildCloudOrCachedBackup();
                final JSONObject bk = tmpBk;
                handler.post(new Runnable() {
                    @Override public void run() {
                        if (bk == null) {
                            Toast.makeText(MainActivity.this, "No vehicle data available to export", Toast.LENGTH_SHORT).show();
                            return;
                        }
                        try {
                            String fname = "PassatB7_Backup_" + new SimpleDateFormat("yyyyMMdd_HHmm", Locale.US).format(new Date()) + ".json";
                            android.content.ContentValues cv = new android.content.ContentValues();
                            cv.put(android.provider.MediaStore.MediaColumns.DISPLAY_NAME, fname);
                            cv.put(android.provider.MediaStore.MediaColumns.MIME_TYPE, "application/json");
                            if (Build.VERSION.SDK_INT >= 29) {
                                cv.put(android.provider.MediaStore.MediaColumns.RELATIVE_PATH, android.os.Environment.DIRECTORY_DOWNLOADS + "/PassatB7_Backups");
                                Uri u = getContentResolver().insert(android.provider.MediaStore.Downloads.EXTERNAL_CONTENT_URI, cv);
                                if (u != null) {
                                    try (java.io.OutputStream os = getContentResolver().openOutputStream(u)) {
                                        os.write(bk.toString(2).getBytes(java.nio.charset.StandardCharsets.UTF_8));
                                    }
                                    Toast.makeText(MainActivity.this, "Saved Downloads/PassatB7_Backups/" + fname, Toast.LENGTH_LONG).show();
                                    return;
                                }
                            }
                            shareTextFile(fname, bk.toString());
                        } catch (Throwable t) {
                            Toast.makeText(MainActivity.this, "Backup err: " + t.getMessage(), Toast.LENGTH_LONG).show();
                        }
                    }
                });
            }
        }).start();
    }

    private void viewReceiptPhoto(String pathOrUri) {
        try {
            Bitmap bmp = null;
            if (pathOrUri.startsWith("content://")) {
                try (java.io.InputStream is = getContentResolver().openInputStream(Uri.parse(pathOrUri))) {
                    bmp = BitmapFactory.decodeStream(is);
                }
            } else {
                bmp = BitmapFactory.decodeFile(pathOrUri);
            }
            if (bmp == null) {
                Toast.makeText(this, "Receipt image unavailable on this device", Toast.LENGTH_SHORT).show();
                return;
            }
            ImageView iv = new ImageView(this);
            iv.setImageBitmap(bmp);
            iv.setAdjustViewBounds(true);
            new AlertDialog.Builder(this).setTitle("Service Receipt Photo").setView(iv).setPositiveButton("Close", null).show();
        } catch (Throwable ignored) {}
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (resultCode != RESULT_OK || data == null || data.getData() == null) return;
        final Uri uri = data.getData();
        if (requestCode == REQ_RECEIPT_PHOTO) {
            try {
                getContentResolver().takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION);
            } catch (Throwable ignored) {}
            if (receiptPickerForInline) {
                inlineReceiptPath = uri.toString();
                if (tvInlineReceiptLbl != null) tvInlineReceiptLbl.setText("Receipt attached ✓");
            } else {
                pendingReceiptPath = uri.toString();
                if (tvPendingReceiptLbl != null) tvPendingReceiptLbl.setText("Receipt attached ✓");
            }
        } else if (requestCode == REQ_BACKUP_RESTORE) {
            new Thread(new Runnable() {
                @Override public void run() {
                    try (java.io.InputStream is = getContentResolver().openInputStream(uri)) {
                        java.io.ByteArrayOutputStream baos = new java.io.ByteArrayOutputStream();
                        byte[] buf = new byte[8192];
                        int n;
                        while ((n = is.read(buf)) > 0) baos.write(buf, 0, n);
                        JSONObject bk = new JSONObject(new String(baos.toByteArray(), java.nio.charset.StandardCharsets.UTF_8));
                        int restoredCount = 0;
                        boolean restoreOk = false;
                        if (FirebaseCloudClient.isSignedIn(MainActivity.this)) {
                            long nowMs = System.currentTimeMillis();
                            String[][] cols = {{"trips", "t_"}, {"refuels", "r_"}, {"expenses", "e_"}, {"geofences", "g_"}, {"service_items", "s_"}};
                            for (String[] spec : cols) {
                                JSONArray arr = bk.optJSONArray(spec[0]);
                                if (arr == null) continue;
                                for (int i = 0; i < arr.length(); i++) {
                                    JSONObject item = arr.optJSONObject(i);
                                    if (item == null) continue;
                                    JSONObject copy = new JSONObject(item.toString());
                                    String docId = copy.optString("_docId", "");
                                    copy.remove("_docId");
                                    copy.put("updatedMs", nowMs);
                                    if (TextUtils.isEmpty(docId)) {
                                        long idv = copy.optLong("id", 0L);
                                        long tsv = copy.optLong("ts", copy.optLong("startMs", nowMs + i));
                                        docId = spec[1] + (idv > 0 ? idv : tsv);
                                    }
                                    String path = spec[0] + "/" + docId;
                                    if (FirebaseCloudClient.patchUserDoc(MainActivity.this, path, copy)) restoredCount++;
                                    else cacheDb.enqueueOp("fb_patch:" + path, copy);
                                }
                            }
                            if (bk.has("vehicleProfile") && bk.optJSONObject("vehicleProfile") != null) {
                                JSONObject vp = new JSONObject(bk.optJSONObject("vehicleProfile").toString());
                                vp.put("updatedMs", nowMs);
                                if (FirebaseCloudClient.patchUserDoc(MainActivity.this, "profile/vehicle", vp)) restoredCount++;
                            }
                            restoreOk = restoredCount > 0;
                            pingHeadunitCloudPullAsync();
                        } else {
                            JSONObject res = AssistantApiClient.postJson(MainActivity.this,
                                    AssistantApiClient.getEffectiveHost(MainActivity.this), "/api/backup/restore", bk);
                            restoreOk = res != null && res.optBoolean("ok");
                            restoredCount = res != null ? res.optInt("restored") : 0;
                        }
                        final boolean fOk = restoreOk;
                        final int fCount = restoredCount;
                        handler.post(new Runnable() {
                            @Override public void run() {
                                Toast.makeText(MainActivity.this,
                                        fOk ? ("Restored " + fCount + " records!") : "Restore failed (connect to Firebase or car)",
                                        Toast.LENGTH_LONG).show();
                                refreshTripsAsync();
                                refreshGarageAsync();
                            }
                        });
                    } catch (Throwable t) {
                        handler.post(new Runnable() {
                            @Override public void run() { Toast.makeText(MainActivity.this, "Invalid backup file", Toast.LENGTH_SHORT).show(); }
                        });
                    }
                }
            }).start();
        } else if (requestCode == REQ_HISTORY_IMPORT) {
            importHistoryFromUri(uri);
        } else if (requestCode == REQ_CAR_PHOTO_UPLOAD) {
            savePickedCarPhoto(uri);
        } else if (requestCode == REQ_CAR_3D_MODEL) {
            savePicked3DModel(uri);
        }
    }

    private void openParkedNavigation() {
        double lat = lastParkedLat != 0.0 ? lastParkedLat : lastCarLat;
        double lon = lastParkedLon != 0.0 ? lastParkedLon : lastCarLon;
        if (lat == 0.0 && lon == 0.0) {
            Toast.makeText(this, "No parked GPS location recorded yet", Toast.LENGTH_SHORT).show();
            return;
        }
        Uri uri = Uri.parse(String.format(Locale.US, "geo:%f,%f?q=%f,%f(VW+Passat+B7)", lat, lon, lat, lon));
        try { startActivity(new Intent(Intent.ACTION_VIEW, uri)); } catch (Throwable ignored) {}
    }

    private void autoDiscoverAsync() {
        Toast.makeText(this, "Scanning Hotspot / Wi-Fi / Tailscale...", Toast.LENGTH_SHORT).show();
        new Thread(new Runnable() {
            @Override public void run() {
                final String found = AssistantApiClient.autoDiscoverHost(MainActivity.this);
                handler.post(new Runnable() {
                    @Override public void run() { etHostIp.setText(found); fetchLiveAsync(); }
                });
            }
        }).start();
    }

    private void sendSimpleCmd(final String path, final String toastMsg) {
        final String host = AssistantApiClient.getEffectiveHost(this);
        runBg(new Runnable() {
            @Override public void run() {
                JSONObject res = AssistantApiClient.triggerCommand(MainActivity.this, host, path);
                final boolean ok = res != null && res.optBoolean("ok", true);
                postUiSafe(new Runnable() {
                    @Override public void run() {
                        Toast.makeText(MainActivity.this,
                                ok ? toastMsg : "Car unreachable (command not delivered)",
                                Toast.LENGTH_SHORT).show();
                        if (ok) fetchLiveAsync();
                    }
                });
            }
        });
    }

    private boolean hasBtPerm() {
        return Build.VERSION.SDK_INT < 31
                || checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED;
    }

    private void autoDetectHeadunitBt() {
        if (!TextUtils.isEmpty(CarDispatcher.getTargetMac(this)) || !hasBtPerm()) return;
        try {
            BluetoothAdapter a = BluetoothAdapter.getDefaultAdapter();
            if (a == null) return;
            for (BluetoothDevice d : a.getBondedDevices()) {
                String n = d.getName() == null ? "" : d.getName().toLowerCase();
                if (n.contains("k4811") || n.contains("car") || n.contains("vw") || n.contains("nwd") || n.contains("bt")) {
                    CarDispatcher.saveTargetDevice(this, d.getName(), d.getAddress());
                    break;
                }
            }
        } catch (Throwable ignored) {}
    }

    private void pickHeadunitBtDevice() {
        if (!hasBtPerm()) {
            requestPermissions(new String[]{Manifest.permission.BLUETOOTH_CONNECT}, 101);
            return;
        }
        BluetoothAdapter a = BluetoothAdapter.getDefaultAdapter();
        if (a == null) return;
        java.util.Set<BluetoothDevice> bonded = a.getBondedDevices();
        if (bonded == null || bonded.isEmpty()) {
            Toast.makeText(this, "No paired Bluetooth devices found", Toast.LENGTH_SHORT).show();
            return;
        }
        final List<BluetoothDevice> devs = new ArrayList<>(bonded);
        String[] labels = new String[devs.size()];
        for (int i = 0; i < devs.size(); i++) labels[i] = devs.get(i).getName() + " (" + devs.get(i).getAddress() + ")";
        new AlertDialog.Builder(this)
                .setTitle("Select Paired Headunit Bluetooth")
                .setItems(labels, new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface d, int w) {
                        BluetoothDevice chosen = devs.get(w);
                        CarDispatcher.saveTargetDevice(MainActivity.this, chosen.getName(), chosen.getAddress());
                        refreshSyncStatus();
                    }
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void refreshSyncStatus() {
        if (btnTransportMode != null) {
            int m = AssistantApiClient.getTransportMode(this);
            btnTransportMode.setText(m == AssistantApiClient.MODE_BT_ONLY
                    ? "Connection: Bluetooth Only"
                    : (m == AssistantApiClient.MODE_REMOTE_RELAY
                    ? "Connection: Remote 4G Relay"
                    : "Connection: Auto (Wi-Fi → Bluetooth → 4G)"));
        }
        if (tvRelayStatus != null) {
            String key = RemoteRelayClient.getPairingKey(this);
            tvRelayStatus.setText("Status: " + RemoteRelayClient.sStatus
                    + "\nPairing Key: " + (TextUtils.isEmpty(key) ? "Auto-pairs when connected to car Wi-Fi" : key));
        }
        if (etRelayKey != null && TextUtils.isEmpty(etRelayKey.getText().toString().trim())) {
            String key = RemoteRelayClient.getPairingKey(this);
            if (!TextUtils.isEmpty(key)) etRelayKey.setText(key);
        }
        if (btnSentryToggle != null) {
            boolean sen = RemoteRelayClient.isSentryEnabled(this);
            btnSentryToggle.setText("Remote Park Guard Alerts: " + (sen ? "ON" : "OFF"));
        }
        if (btnNotifFwd != null) {
            boolean nf = CarDispatcher.isNotifForwardEnabled(this);
            btnNotifFwd.setText(nf ? "Show Phone Notifications on Car: ON" : "Show Phone Notifications on Car: OFF");
        }
        if (tvFirebaseStatus != null) {
            boolean fbOn = FirebaseCloudClient.isSignedIn(this);
            tvFirebaseStatus.setText(fbOn
                    ? ("Signed in as " + FirebaseCloudClient.getEmail(this) + "\nWeb: " + FirebaseCloudClient.DASHBOARD_URL)
                    : "Sign in to sync trips, garage logs, and cloud backups across devices.");
        }
        if (tvSyncStatus == null) return;
        String flat = Settings.Secure.getString(getContentResolver(), "enabled_notification_listeners");
        boolean hasNotif = flat != null && flat.contains(getPackageName());
        String btName = CarDispatcher.getTargetName(this);
        String btMac = CarDispatcher.getTargetMac(this);
        String syncWall = cacheDb != null ? cacheDb.getMeta("last_phone_sync_wall", "") : "";
        String syncTxt = "Not synced yet";
        if (!TextUtils.isEmpty(syncWall)) {
            try { syncTxt = dfShort.format(new Date(Long.parseLong(syncWall))); } catch (Throwable ignored) {}
        }
        int pend = cacheDb != null ? cacheDb.getPendingOps().size() : 0;
        tvSyncStatus.setText(
                "Notification Access: " + (hasNotif ? "Ready" : "Required — tap Step 1")
                + "\nCar Bluetooth: " + (TextUtils.isEmpty(btMac) ? "Not selected" : btName)
                + "\nBluetooth Link: " + (BluetoothRpcClient.getInstance().isConnected() ? "Connected" : "Standby")
                + "\nLast Cloud Sync: " + syncTxt + (pend > 0 ? (" · " + pend + " queued") : ""));

        if (tvSyncedLogs != null && cacheDb != null) {
            JSONArray logs = cacheDb.getCachedLogs(150);
            StringBuilder sb = new StringBuilder();
            JSONArray dtcs = cacheDb.getCachedDtcHistory(10);
            if (dtcs.length() > 0) {
                sb.append("=== SYNCED DTC FAULTS ===\n");
                for (int i = 0; i < dtcs.length(); i++) {
                    JSONObject h = dtcs.optJSONObject(i);
                    if (h == null) continue;
                    sb.append(String.format(Locale.US, "%s [%s] %s @ %.0f km\n",
                            dfShort.format(new Date(h.optLong("ts"))), h.optString("status"),
                            h.optString("code"), h.optDouble("odometerKm")));
                }
                sb.append("\n");
            }
            JSONArray regs = cacheDb.getCachedDpfRegens(8);
            if (regs.length() > 0) {
                sb.append("=== SYNCED DPF REGENS ===\n");
                for (int i = 0; i < regs.length(); i++) {
                    JSONObject r = regs.optJSONObject(i);
                    if (r == null) continue;
                    sb.append(String.format(Locale.US, "%s [%s] %.0f->%.0f km (%d min · Peak %.0f°C)\n",
                            dfShort.format(new Date(r.optLong("startMs"))), r.optString("status"),
                            r.optDouble("startOdoKm"), r.optDouble("endOdoKm"),
                            r.optLong("durationSec") / 60L,
                            r.optDouble("peakTempC") > -40 ? r.optDouble("peakTempC") : 0.0));
                }
            }
            tvSyncedLogs.setVisibility(sb.length() == 0 ? View.GONE : View.VISIBLE);
            tvSyncedLogs.setText(sb.toString());

            if (syncLogsContainer != null) {
                List<JSONObject> logList = jsonArrayToList(logs);
                if (logList.isEmpty()) {
                    syncLogsContainer.removeAllViews();
                    TextView tv = new TextView(this);
                    tv.setText("No synced logs yet. Connects automatically over Wi-Fi or Bluetooth.");
                    tv.setTextColor(TEXT_MUTED);
                    syncLogsContainer.addView(tv);
                } else {
                    LogGroupHelper.renderGrouped(this, syncLogsContainer, logList,
                            LogGroupHelper.MODE_LOGS, "L:", "ts", expandedGroups, curFuelPrice, curSym,
                            new LogGroupHelper.ItemBinder() {
                                @Override public void bindItem(LinearLayout parent, JSONObject o) {
                                    TextView tv = new TextView(MainActivity.this);
                                    tv.setText(String.format(Locale.US, "%s [%s/%s] %s",
                                            dfShort.format(new Date(o.optLong("ts"))),
                                            o.optString("level", "INFO"), o.optString("tag"), o.optString("msg")));
                                    String lvl = o.optString("level", "INFO");
                                    tv.setTextColor("WARN".equalsIgnoreCase(lvl) || "ERR".equalsIgnoreCase(lvl) ? 0xFFFCA5A5 : 0xFFCBD5E1);
                                    tv.setTextSize(11);
                                    tv.setTypeface(Typeface.MONOSPACE);
                                    tv.setPadding(dp(4), dp(3), dp(4), dp(3));
                                    parent.addView(tv);
                                }
                            });
                }
            }
        }
    }

    private void showStyledCardsDialog(String title, java.util.List<String[]> rows, String emptyMsg, String neutralLbl, DialogInterface.OnClickListener neutralAct) {
        ScrollView sv = new ScrollView(this);
        sv.setBackgroundColor(BG_PAGE);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(12), dp(10), dp(12), dp(10));
        if (rows == null || rows.isEmpty()) {
            TextView tv = new TextView(this);
            tv.setText(emptyMsg);
            tv.setTextColor(TEXT_MUTED);
            tv.setTextSize(13);
            tv.setPadding(dp(4), dp(8), dp(4), dp(8));
            box.addView(tv);
        } else {
            for (String[] r : rows) {
                LinearLayout c = cardLayout();
                TextView t1 = new TextView(this);
                t1.setText(r[0]);
                t1.setTextColor(Color.WHITE);
                t1.setTextSize(13);
                t1.setTypeface(Typeface.DEFAULT_BOLD);
                c.addView(t1);
                if (r.length > 1 && !TextUtils.isEmpty(r[1])) {
                    TextView t2 = new TextView(this);
                    t2.setText(r[1]);
                    t2.setTextColor(0xFF94A3B8);
                    t2.setTextSize(12);
                    t2.setPadding(0, dp(3), 0, 0);
                    c.addView(t2);
                }
                box.addView(c, cardLp(dp(6)));
            }
        }
        sv.addView(box);
        AlertDialog.Builder b = new AlertDialog.Builder(this).setTitle(title).setView(sv).setPositiveButton("Close", null);
        if (!TextUtils.isEmpty(neutralLbl) && neutralAct != null) b.setNeutralButton(neutralLbl, neutralAct);
        b.show();
    }

    private EditText dlgField(LinearLayout form, String label, int inputType, String def) {
        TextView lbl = new TextView(this);
        lbl.setText(label);
        lbl.setTextColor(0xFF94A3B8);
        lbl.setTextSize(11);
        lbl.setTypeface(Typeface.DEFAULT_BOLD);
        lbl.setPadding(dp(2), dp(8), dp(2), dp(2));
        form.addView(lbl);
        EditText et = new EditText(this);
        et.setHint(label);
        et.setInputType(inputType);
        if (!TextUtils.isEmpty(def)) et.setText(def);
        form.addView(et);
        return et;
    }

    private static double parseD(String s, double def) {
        return FuelCalcBinder.parseDecimal(s, def);
    }

    private int dp(int v) { return Math.round(v * getResources().getDisplayMetrics().density); }

    private LinearLayout cardLayout() {
        LinearLayout ll = new LinearLayout(this);
        ll.setOrientation(LinearLayout.VERTICAL);
        ll.setPadding(dp(14), dp(12), dp(14), dp(12));
        ll.setBackground(CompanionUi.roundRect(this, BG_CARD, 18f, STROKE_CARD, 1f));
        return ll;
    }

    private LinearLayout.LayoutParams cardLp(int topMargin) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.topMargin = topMargin;
        return lp;
    }

    private LinearLayout row2() {
        LinearLayout ll = new LinearLayout(this);
        ll.setOrientation(LinearLayout.HORIZONTAL);
        return ll;
    }

    private LinearLayout.LayoutParams btnLp(int leftMargin) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, dp(48), 1f);
        lp.leftMargin = leftMargin;
        return lp;
    }

    private TextView[] addDriveGaugeCard(LinearLayout row, String label, String initVal, String initSub, int valColor) {
        LinearLayout card = cardLayout();
        card.setPadding(dp(14), dp(12), dp(14), dp(12));
        TextView tLbl = new TextView(this);
        tLbl.setText(label);
        tLbl.setTextColor(TEXT_MUTED);
        tLbl.setTextSize(10);
        tLbl.setTypeface(Typeface.DEFAULT_BOLD);
        card.addView(tLbl);

        TextView tVal = new TextView(this);
        tVal.setText(initVal);
        tVal.setTextColor(valColor);
        tVal.setTextSize(23);
        tVal.setTypeface(Typeface.DEFAULT_BOLD);
        tVal.setPadding(0, dp(4), 0, dp(2));
        card.addView(tVal);

        TextView tSub = new TextView(this);
        tSub.setText(initSub);
        tSub.setTextColor(0xFFCBD5E1);
        tSub.setTextSize(11);
        tSub.setSingleLine(true);
        tSub.setEllipsize(TextUtils.TruncateAt.END);
        card.addView(tSub);

        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, -1, 1f);
        if (row.getChildCount() > 0) lp.leftMargin = dp(8);
        row.addView(card, lp);
        return new TextView[]{tVal, tSub};
    }

    private TextView addStatCard(LinearLayout row, String label, String initVal, int valColor) {
        LinearLayout card = cardLayout();
        TextView tLbl = new TextView(this);
        tLbl.setText(label);
        tLbl.setTextColor(TEXT_MUTED);
        tLbl.setTextSize(10);
        tLbl.setTypeface(Typeface.DEFAULT_BOLD);
        card.addView(tLbl);

        TextView tVal = new TextView(this);
        tVal.setText(initVal);
        tVal.setTextColor(valColor);
        tVal.setTextSize(15);
        tVal.setTypeface(Typeface.DEFAULT_BOLD);
        tVal.setPadding(0, dp(4), 0, 0);
        card.addView(tVal);

        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, -1, 1f);
        if (row.getChildCount() > 0) lp.leftMargin = dp(8);
        row.addView(card, lp);
        return tVal;
    }

    private Button actionBtn(String text, int color, View.OnClickListener l) {
        return CompanionUi.makeModernActionBtn(this, text, color, l);
    }

    private Button chipBtn(String text, int color, View.OnClickListener l) {
        return CompanionUi.makeModernChipBtn(this, text, color, l);
    }

    private TextView pill(String txt, int bgCol, int fgCol) {
        TextView tv = new TextView(this);
        setPill(tv, txt, bgCol, fgCol);
        tv.setTextSize(11);
        tv.setTypeface(Typeface.DEFAULT_BOLD);
        tv.setPadding(dp(10), dp(4), dp(10), dp(4));
        return tv;
    }

    private void setPill(TextView tv, String txt, int bgCol, int fgCol) {
        tv.setText(txt);
        tv.setTextColor(fgCol);
        GradientDrawable g = new GradientDrawable();
        g.setColor(bgCol);
        g.setCornerRadius(dp(20));
        tv.setBackground(g);
    }

    private static String formatDuration(long sec) {
        long h = sec / 3600L;
        long m = (sec % 3600L) / 60L;
        long s = sec % 60L;
        return h > 0 ? String.format(Locale.US, "%dh %02dm", h, m) : String.format(Locale.US, "%02d:%02d", m, s);
    }

    private static String gearLabel(int g) {
        if (g < 0) return "P";
        if (g == 0) return "P";
        if (g == 1) return "R";
        if (g == 2) return "N";
        if (g == 3) return "D";
        if (g == 4) return "S";
        return String.valueOf(g);
    }

    private void maybeCheckOtaOnStart() {
        if (otaCheckedThisRun) return;
        otaCheckedThisRun = true;
        long last = getSharedPreferences("passatb7_phone_ota", MODE_PRIVATE).getLong("last_prompt_ms", 0L);
        if ((System.currentTimeMillis() - last) < (4L * 3600_000L)) return;
        checkAndShowOtaDialog(false);
    }

    private void checkAndShowOtaDialog(final boolean userInitiated) {
        if (userInitiated) {
            Toast.makeText(this, "Checking GitHub for updates...", Toast.LENGTH_SHORT).show();
        }
        final String host = AssistantApiClient.getEffectiveHost(this);
        runBg(new Runnable() {
            @Override public void run() {
                final JSONObject rel = GitHubUpdater.checkRelease(MainActivity.this);
                final JSONObject car = AssistantApiClient.checkCarUpdate(MainActivity.this, host);
                postUiSafe(new Runnable() {
                    @Override public void run() {
                        if (!rel.optBoolean("ok", false)) {
                            if (userInitiated) {
                                Toast.makeText(MainActivity.this, "Update check failed: " + rel.optString("error", "Offline"), Toast.LENGTH_LONG).show();
                            }
                            return;
                        }
                        final boolean phoneNew = rel.optBoolean("phoneNewer", false);
                        final boolean carNew = car != null && car.optBoolean("updateAvailable", false);
                        if (!userInitiated && !phoneNew && !carNew) return;
                        if (!userInitiated) {
                            getSharedPreferences("passatb7_phone_ota", MODE_PRIVATE).edit()
                                    .putLong("last_prompt_ms", System.currentTimeMillis()).apply();
                        }

                        StringBuilder msg = new StringBuilder();
                        msg.append("Phone App (v").append(rel.optString("phoneInstalledVersion", com.passatb7.BuildStamp.VERSION_NAME))
                           .append(" · ").append(rel.optString("phoneBuiltDate", "--")).append("): ")
                           .append(phoneNew ? ("NEW v" + rel.optString("phoneRemoteVersion", "--") + " READY!") : "Up to date")
                           .append("\nLatest Release: ").append(rel.optString("releaseTag", "--"))
                           .append(" (v").append(rel.optString("phoneRemoteVersion", "--")).append(")")
                           .append("\n\nHeadunit App (phone-release.apk): ");
                        if (car != null && car.optBoolean("ok", false)) {
                            String carInst = car.optString("installedVersion", "--");
                            String carRem = car.optString("remoteVersion", "--");
                            boolean carStaged = car.optBoolean("stagedPendingReboot", false);
                            msg.append(carStaged ? ("STAGED v" + carRem + " (reboot car!)") : (carNew ? ("NEW v" + carRem + " READY!") : "Up to date"))
                               .append(" (Car v").append(carInst).append(" · ").append(car.optString("builtDate", "--")).append(")");
                        } else {
                            msg.append("Car offline — connect to update headunit directly.");
                        }

                        AlertDialog.Builder ab = new AlertDialog.Builder(MainActivity.this)
                                .setTitle(phoneNew || carNew ? "Passat B7 OTA Update Available" : "Passat B7 Up To Date")
                                .setMessage(msg.toString());
                        if (phoneNew || userInitiated) {
                            final String pUrl = rel.optString("phoneUrl", "");
                            final String pSha = rel.optString("phoneSha256", "");
                            final long pSize = rel.optLong("phoneSize", 0L);
                            ab.setPositiveButton(phoneNew ? "Update Phone App" : "Reinstall Phone APK", new DialogInterface.OnClickListener() {
                                @Override public void onClick(DialogInterface d, int w) {
                                    Toast.makeText(MainActivity.this, "Downloading Phone APK...", Toast.LENGTH_SHORT).show();
                                    new Thread(new Runnable() {
                                        @Override public void run() {
                                            final String st = GitHubUpdater.downloadAndPromptPhoneInstall(MainActivity.this, pUrl, pSha, pSize);
                                            handler.post(new Runnable() {
                                                @Override public void run() {
                                                    Toast.makeText(MainActivity.this, st, Toast.LENGTH_LONG).show();
                                                }
                                            });
                                        }
                                    }).start();
                                }
                            });
                        }
                        if (car != null && car.optBoolean("ok", false) && (carNew || userInitiated)) {
                            ab.setNeutralButton(carNew ? "Update Headunit Now" : "Reinstall Headunit", new DialogInterface.OnClickListener() {
                                @Override public void onClick(DialogInterface d, int w) {
                                    Toast.makeText(MainActivity.this, "Triggering Headunit OTA download & install...", Toast.LENGTH_SHORT).show();
                                    new Thread(new Runnable() {
                                        @Override public void run() {
                                            final JSONObject res = AssistantApiClient.applyCarUpdate(MainActivity.this, host);
                                            handler.post(new Runnable() {
                                                @Override public void run() {
                                                    String m = (res != null && res.optBoolean("ok", false))
                                                            ? ("Headunit OTA OK: " + res.optString("method", "Installed"))
                                                            : ("Headunit OTA failed: " + (res == null ? "No response" : res.optString("error", "err")));
                                                    Toast.makeText(MainActivity.this, m, Toast.LENGTH_LONG).show();
                                                }
                                            });
                                        }
                                    }).start();
                                }
                            });
                        }
                        ab.setNegativeButton("Close", null).show();
                    }
                });
            }
        });
    }

    private List<JSONObject> jsonArrayToList(JSONArray arr) {
        List<JSONObject> out = new ArrayList<>();
        if (arr == null) return out;
        for (int i = 0; i < arr.length(); i++) {
            JSONObject o = arr.optJSONObject(i);
            if (o != null) out.add(o);
        }
        return out;
    }

    private void removeKeysWithPrefix(String prefix) {
        java.util.Iterator<String> it = expandedGroups.iterator();
        while (it.hasNext()) {
            String k = it.next();
            if (k.startsWith(prefix)) it.remove();
        }
    }

    private void updateGarageTrackingTotalsUi(int trips, long firstTs, double km, long driveSec, long idleSec,
                                              double fuelL, double driveFuelL, double idleFuelL) {
        if (tvGarTrackDist == null) return;
        String since = firstTs > 0 ? dfDate.format(new Date(firstTs)) : "Start";
        tvGarTrackDist.setText(String.format(Locale.US, "%.1f km (%d trips · since %s)", km, trips, since));

        double drvH = driveSec / 3600.0;
        double idlH = idleSec / 3600.0;
        long totSec = driveSec + idleSec;
        long idlPct = totSec > 0 ? Math.round((idleSec * 100.0) / totSec) : 0;
        tvGarTrackTime.setText(String.format(Locale.US, "Drv %.1fh (%s) · Idl %.1fh (%d%%)",
                drvH, formatDuration(driveSec), idlH, idlPct));

        tvGarTrackFuel.setText(String.format(Locale.US, "%.2f L (%.2f %s · Idl %.2fL)",
                fuelL, fuelL * curFuelPrice, curSym, idleFuelL));

        double avgL100 = km > 0.1 && fuelL > 0 ? (fuelL / km) * 100.0 : 0.0;
        double kmPerL = fuelL > 0.01 && km > 0 ? (km / fuelL) : 0.0;
        tvGarTrackEcon.setText(avgL100 > 0
                ? String.format(Locale.US, "%.2f L/100 · %.1f km/L", avgL100, kmPerL)
                : "-- L/100 · -- km/L");
    }

    private void renderVehicleProfileCard(JSONObject p, JSONObject g) {
        if (tvVehicleProfileCard == null) return;
        if (p == null) p = new JSONObject();
        String model = p.optString("makeModel", "VW Passat B7 2.0 TDI 130kW DSG");
        String plate = p.optString("plate", "--");
        String vin = p.optString("vin", "--");
        String eng = p.optString("engineCode", "CFGC 1968 ccm · 130 kW");
        String buyDate = p.optString("purchaseDate", "");
        double buyPrice = p.optDouble("purchasePrice", 0.0);
        double buyOdo = p.optDouble("purchaseOdoKm", 0.0);
        String buyPlace = p.optString("purchasePlace", "");
        String regExp = p.optString("regExpiryDate", "");
        double drivenSinceBuy = (latestOdometerKm > 0 && buyOdo > 0 && latestOdometerKm >= buyOdo) ? (latestOdometerKm - buyOdo) : 0.0;
        double fuelPlusSvc = g != null ? (g.optDouble("totalFuelCost", 0.0) + g.optDouble("totalServiceCost", 0.0)) : 0.0;
        StringBuilder sb = new StringBuilder();
        sb.append(model).append(" (").append(p.optString("year", "2013")).append(")\n");
        sb.append("Plate: ").append(plate.isEmpty() ? "Tap Edit" : plate)
          .append("  |  VIN: ").append(vin.isEmpty() ? "--" : vin).append("\n");
        sb.append("Engine: ").append(eng).append("\n");
        if (!buyDate.isEmpty() || buyPrice > 0 || !buyPlace.isEmpty()) {
            sb.append(String.format(Locale.US, "Bought: %s · %.0f %s @ %.0f km\nWhere: %s",
                    buyDate.isEmpty() ? "--" : buyDate, buyPrice, curSym, buyOdo,
                    buyPlace.isEmpty() ? "--" : buyPlace));
            if (drivenSinceBuy > 0) {
                sb.append(String.format(Locale.US, "  (Driven %.0f km since buy)", drivenSinceBuy));
            }
            if (buyPrice > 0) {
                sb.append(String.format(Locale.US, "\nTotal Ownership Cost: %.0f %s", buyPrice + fuelPlusSvc, curSym));
            }
        } else {
            sb.append("Purchase History: Tap 'Edit / Purchase' or 'Import Full History' to add when/price/where bought.");
        }
        if (!regExp.isEmpty()) sb.append("\nReg Expiry: ").append(regExp);
        tvVehicleProfileCard.setText(sb.toString());
    }

    private void showVehicleProfileDialog() {
        JSONObject p = cacheDb != null ? cacheDb.getCachedVehicleProfile() : new JSONObject();
        ScrollView sv = new ScrollView(this);
        LinearLayout form = new LinearLayout(this);
        form.setOrientation(LinearLayout.VERTICAL);
        form.setPadding(dp(16), dp(10), dp(16), dp(6));
        sv.addView(form);

        final EditText etPlate = dlgField(form, "License Plate (e.g. J78-E-684)", InputType.TYPE_CLASS_TEXT, p.optString("plate", ""));
        final EditText etVin = dlgField(form, "VIN / Chassis Number", InputType.TYPE_CLASS_TEXT, p.optString("vin", ""));
        final EditText etBuyDate = dlgField(form, "Purchase Date (YYYY-MM-DD, e.g. 2024-06-15)", InputType.TYPE_CLASS_TEXT, p.optString("purchaseDate", ""));
        final EditText etBuyPrice = dlgField(form, "Purchase Price (" + curSym + ")", InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL,
                p.optDouble("purchasePrice", 0) > 0 ? String.format(Locale.US, "%.0f", p.optDouble("purchasePrice")) : "");
        final EditText etBuyOdo = dlgField(form, "Odometer at Purchase (km)", InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL,
                p.optDouble("purchaseOdoKm", 0) > 0 ? String.format(Locale.US, "%.0f", p.optDouble("purchaseOdoKm")) : "");
        final EditText etBuyPlace = dlgField(form, "Where Bought (Dealer / City / Seller)", InputType.TYPE_CLASS_TEXT, p.optString("purchasePlace", ""));
        final EditText etFirstReg = dlgField(form, "First Registration Date", InputType.TYPE_CLASS_TEXT, p.optString("firstRegDate", ""));
        final EditText etRegExp = dlgField(form, "Registration Expiry Date", InputType.TYPE_CLASS_TEXT, p.optString("regExpiryDate", ""));
        final EditText etIns = dlgField(form, "Insurance / Policy Info", InputType.TYPE_CLASS_TEXT, p.optString("insuranceInfo", ""));
        final EditText etNotes = dlgField(form, "Ownership Notes", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE, p.optString("notes", ""));

        new AlertDialog.Builder(this)
                .setTitle("Vehicle Profile & Purchase History")
                .setView(sv)
                .setPositiveButton("Save Profile", new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface d, int w) {
                        try {
                            JSONObject upd = cacheDb != null ? cacheDb.getCachedVehicleProfile() : new JSONObject();
                            upd.put("plate", etPlate.getText().toString().trim());
                            upd.put("vin", etVin.getText().toString().trim());
                            upd.put("purchaseDate", etBuyDate.getText().toString().trim());
                            upd.put("purchasePrice", parseD(etBuyPrice.getText().toString(), 0));
                            upd.put("purchaseOdoKm", parseD(etBuyOdo.getText().toString(), 0));
                            upd.put("purchasePlace", etBuyPlace.getText().toString().trim());
                            upd.put("firstRegDate", etFirstReg.getText().toString().trim());
                            upd.put("regExpiryDate", etRegExp.getText().toString().trim());
                            upd.put("insuranceInfo", etIns.getText().toString().trim());
                            upd.put("notes", etNotes.getText().toString().trim());
                            if (cacheDb != null) cacheDb.saveCachedVehicleProfile(upd);
                            renderVehicleProfileCard(upd, lastGarageObj);
                            postGarageCmd("/api/vehicle/profile", upd, "Vehicle profile saved & synced!");
                        } catch (Throwable ignored) {}
                    }
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void copySampleHistoryCsv() {
        String sample = "date,type,category,title,odometer_km,liters,cost,location_or_station,next_due_km,notes\n"
                + "2024-05-12,purchase,Purchase,Bought VW Passat B7,182000,,18500,Tuzla Auto Salon,,2.0 TDI 130kW DSG\n"
                + "2024-05-20,service,Timing,Timing Belt & Water Pump,182450,,680,Bosch Car Service,392450,INA + Contitech\n"
                + "2024-06-01,service,Oil,Engine Oil + Filters,183100,,210,Castrol LL3 5W-30,198100,\n"
                + "2024-06-15,refuel,Diesel,Full Tank,183850,54.2,132.8,Energopetrol Tuzla,,\n";
        ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
        if (cm != null) cm.setPrimaryClip(ClipData.newPlainText("PassatB7_History_CSV", sample));
        Toast.makeText(this, "Copied CSV template to clipboard!", Toast.LENGTH_LONG).show();
    }

    private void showImportHistoryDialog() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(16), dp(10), dp(16), dp(6));

        TextView tip = new TextView(this);
        tip.setText("Paste CSV (date,type,category,title,odo,liters,cost,location,due_km,notes) or JSON, OR pick a .csv/.json file:");
        tip.setTextSize(12);
        box.addView(tip);

        final EditText etPaste = new EditText(this);
        etPaste.setHint("Paste CSV or JSON car history here...");
        etPaste.setMinLines(6);
        etPaste.setGravity(Gravity.TOP | Gravity.START);
        box.addView(etPaste, cardLp(dp(6)));

        new AlertDialog.Builder(this)
                .setTitle("Import Full Car History")
                .setView(box)
                .setPositiveButton("Import Pasted Text", new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface d, int w) {
                        String raw = etPaste.getText().toString().trim();
                        if (!raw.isEmpty()) submitHistoryImportString(raw);
                    }
                })
                .setNeutralButton("Pick CSV / JSON File", new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface d, int w) {
                        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
                        i.addCategory(Intent.CATEGORY_OPENABLE);
                        i.setType("*/*");
                        try { startActivityForResult(i, REQ_HISTORY_IMPORT); } catch (Throwable ignored) {}
                    }
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void importHistoryFromUri(final Uri uri) {
        new Thread(new Runnable() {
            @Override public void run() {
                try (java.io.InputStream is = getContentResolver().openInputStream(uri)) {
                    java.io.ByteArrayOutputStream baos = new java.io.ByteArrayOutputStream();
                    byte[] buf = new byte[8192];
                    int n;
                    while ((n = is.read(buf)) > 0) baos.write(buf, 0, n);
                    final String txt = new String(baos.toByteArray(), java.nio.charset.StandardCharsets.UTF_8);
                    handler.post(new Runnable() { @Override public void run() { submitHistoryImportString(txt); } });
                } catch (Throwable t) {
                    handler.post(new Runnable() { @Override public void run() {
                        Toast.makeText(MainActivity.this, "Cannot read file", Toast.LENGTH_SHORT).show();
                    }});
                }
            }
        }).start();
    }

    private void submitHistoryImportString(final String raw) {
        final String host = AssistantApiClient.getEffectiveHost(this);
        Toast.makeText(this, "Importing car history...", Toast.LENGTH_SHORT).show();
        new Thread(new Runnable() {
            @Override public void run() {
                try {
                    String trimmed = raw != null ? raw.trim() : "";
                    if (FirebaseCloudClient.isSignedIn(MainActivity.this)) {
                        int count = 0;
                        long nowMs = System.currentTimeMillis();
                        JSONObject profObj = null;
                        if (trimmed.startsWith("{")) {
                            JSONObject root = new JSONObject(trimmed);
                            if (root.has("vehicleProfile") && root.optJSONObject("vehicleProfile") != null) {
                                profObj = root.optJSONObject("vehicleProfile");
                                profObj.put("updatedMs", nowMs);
                                FirebaseCloudClient.patchUserDoc(MainActivity.this, "profile/vehicle", profObj);
                                count++;
                            }
                            JSONArray refs = root.optJSONArray("refuels");
                            if (refs != null) {
                                for (int i = 0; i < refs.length(); i++) {
                                    JSONObject r = refs.optJSONObject(i);
                                    if (r == null) continue;
                                    r.put("updatedMs", nowMs);
                                    long rts = r.optLong("ts", nowMs + i);
                                    if (FirebaseCloudClient.patchUserDoc(MainActivity.this, "refuels/r_" + rts, r)) count++;
                                }
                            }
                            JSONArray exps = root.optJSONArray("expenses");
                            if (exps != null) {
                                for (int i = 0; i < exps.length(); i++) {
                                    JSONObject e = exps.optJSONObject(i);
                                    if (e == null) continue;
                                    e.put("updatedMs", nowMs);
                                    long ets = e.optLong("ts", nowMs + i);
                                    if (FirebaseCloudClient.patchUserDoc(MainActivity.this, "expenses/e_" + ets, e)) count++;
                                }
                            }
                            JSONArray trips = root.optJSONArray("trips");
                            if (trips != null) {
                                SimpleDateFormat df = new SimpleDateFormat("yyyy-MM-dd", Locale.US);
                                for (int i = 0; i < trips.length(); i++) {
                                    JSONObject t = trips.optJSONObject(i);
                                    if (t == null) continue;
                                    if (!t.has("startMs") && t.has("date")) {
                                        try { t.put("startMs", df.parse(t.optString("date")).getTime() + 12L * 3600_000L); } catch (Throwable ignored) {}
                                    }
                                    if (!t.has("distanceKm") && t.has("distance_km")) t.put("distanceKm", t.optDouble("distance_km"));
                                    long sms = t.optLong("startMs", nowMs + i);
                                    long tid = t.optLong("id", sms / 1000L);
                                    t.put("id", tid);
                                    t.put("startMs", sms);
                                    t.put("updatedMs", nowMs);
                                    if (!t.has("odoSource")) t.put("odoSource", "Import");
                                    if (!t.has("fuelLiters")) t.put("fuelLiters", 0.0);
                                    if (!t.has("maxSpeed")) t.put("maxSpeed", 0.0);
                                    if (FirebaseCloudClient.patchUserDoc(MainActivity.this, "trips/t_" + tid, t)) count++;
                                }
                            }
                        } else {
                            // CSV rows: date,type,title_or_station,liters_or_cost,odoKm
                            String[] lines = trimmed.split("\\r?\\n");
                            SimpleDateFormat df = new SimpleDateFormat("yyyy-MM-dd", Locale.US);
                            for (int i = 0; i < lines.length; i++) {
                                String ln = lines[i].trim();
                                if (ln.isEmpty() || ln.toLowerCase(Locale.US).startsWith("date,")) continue;
                                String[] cols = ln.split(",");
                                if (cols.length < 2) continue;
                                long ts = nowMs + i;
                                try { ts = df.parse(cols[0].trim()).getTime() + 12L * 3600_000L; } catch (Throwable ignored) {}
                                String typ = cols[1].trim().toLowerCase(Locale.US);
                                if ("refuel".equals(typ) || "fuel".equals(typ)) {
                                    JSONObject r = new JSONObject();
                                    r.put("ts", ts);
                                    r.put("station", cols.length > 2 ? cols[2].trim() : "");
                                    r.put("liters", cols.length > 3 ? parseD(cols[3], 0) : 0);
                                    r.put("odometerKm", cols.length > 4 ? parseD(cols[4], 0) : 0);
                                    r.put("totalCost", cols.length > 5 ? parseD(cols[5], 0) : 0);
                                    r.put("updatedMs", nowMs);
                                    if (FirebaseCloudClient.patchUserDoc(MainActivity.this, "refuels/r_" + ts, r)) count++;
                                } else {
                                    JSONObject e = new JSONObject();
                                    e.put("ts", ts);
                                    e.put("category", cols.length > 1 ? cols[1].trim() : "Service");
                                    e.put("title", cols.length > 2 ? cols[2].trim() : "Imported Entry");
                                    e.put("cost", cols.length > 3 ? parseD(cols[3], 0) : 0);
                                    e.put("odometerKm", cols.length > 4 ? parseD(cols[4], 0) : 0);
                                    e.put("updatedMs", nowMs);
                                    if (FirebaseCloudClient.patchUserDoc(MainActivity.this, "expenses/e_" + ts, e)) count++;
                                }
                            }
                        }
                        pingHeadunitCloudPullAsync();
                        final int fCount = count;
                        final JSONObject fProf = profObj;
                        handler.post(new Runnable() {
                            @Override public void run() {
                                if (fProf != null && cacheDb != null) cacheDb.saveCachedVehicleProfile(fProf);
                                Toast.makeText(MainActivity.this, "Imported " + fCount + " records to Cloud!", Toast.LENGTH_LONG).show();
                                refreshTripsAsync();
                                refreshGarageAsync();
                            }
                        });
                        return;
                    }
                    JSONObject payload = trimmed.startsWith("{") ? new JSONObject(trimmed) : new JSONObject().put("csv", trimmed);
                    final JSONObject res = AssistantApiClient.importVehicleHistory(MainActivity.this, host, payload);
                    handler.post(new Runnable() {
                        @Override public void run() {
                            if (res != null && res.optBoolean("ok", false)) {
                                if (res.has("profile") && cacheDb != null) {
                                    cacheDb.saveCachedVehicleProfile(res.optJSONObject("profile"));
                                }
                                Toast.makeText(MainActivity.this, "Imported " + res.optInt("imported") + " car history records!", Toast.LENGTH_LONG).show();
                                refreshGarageAsync();
                            } else {
                                Toast.makeText(MainActivity.this, "Import queued/failed (connect to car)", Toast.LENGTH_LONG).show();
                            }
                        }
                    });
                } catch (Throwable t) {
                    handler.post(new Runnable() {
                        @Override public void run() { Toast.makeText(MainActivity.this, "Import error: " + t.getMessage(), Toast.LENGTH_LONG).show(); }
                    });
                }
            }
        }).start();
    }

    private void showPhotoUploadPicker() {
        final String[] labels = {
                "Front View", "Rear View", "Side Profile",
                "Top View (Closed)", "Top View (Doors Open)",
                "Registration / Documents", "Custom Gallery Photo"
        };
        final String[] slots = {"front.jpg", "rear.jpg", "side.png", "top.png", "top_open.png", "doc_" + System.currentTimeMillis() + ".jpg", "custom_" + System.currentTimeMillis() + ".jpg"};
        new AlertDialog.Builder(this)
                .setTitle("Select Car Photo Slot to Upload")
                .setItems(labels, new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface d, int w) {
                        pendingPhotoSlot = slots[w];
                        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
                        i.addCategory(Intent.CATEGORY_OPENABLE);
                        i.setType("image/*");
                        try { startActivityForResult(i, REQ_CAR_PHOTO_UPLOAD); } catch (Throwable ignored) {}
                    }
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void pickCustom3DModel() {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType("*/*");
        Toast.makeText(this, "Pick .glb, .obj, or .stl 3D car model", Toast.LENGTH_SHORT).show();
        try { startActivityForResult(i, REQ_CAR_3D_MODEL); } catch (Throwable ignored) {}
    }

    private void savePickedCarPhoto(final Uri uri) {
        final String slot = pendingPhotoSlot;
        final String fileName = (slot.startsWith("doc_") || slot.startsWith("custom_")) ? slot : ("slot_" + slot);
        new Thread(new Runnable() {
            @Override public void run() {
                File dir = new File(getFilesDir(), "car_media");
                dir.mkdirs();
                final File dst = new File(dir, fileName);
                final byte[] data = copyUriToFile(uri, dst, 6 * 1024 * 1024);
                if (data != null && data.length > 0) {
                    String host = AssistantApiClient.getEffectiveHost(MainActivity.this);
                    AssistantApiClient.uploadVehicleMedia(MainActivity.this, host, fileName,
                            android.util.Base64.encodeToString(data, android.util.Base64.NO_WRAP));
                    if (FirebaseCloudClient.isSignedIn(MainActivity.this)) {
                        FirebaseCloudClient.uploadToStorage(MainActivity.this, "photos", fileName,
                                fileName.endsWith(".png") ? "image/png" : "image/jpeg", data, slot);
                    }
                }
                handler.post(new Runnable() {
                    @Override public void run() {
                        if (data != null) {
                            Toast.makeText(MainActivity.this, "Saved photo: " + fileName, Toast.LENGTH_SHORT).show();
                            Car3DWebHelper.pushSavedMedia(car3dWeb, MainActivity.this);
                            refreshCarPhotoGallery();
                        } else {
                            Toast.makeText(MainActivity.this, "Photo upload failed", Toast.LENGTH_SHORT).show();
                        }
                    }
                });
            }
        }).start();
    }

    private void savePicked3DModel(final Uri uri) {
        new Thread(new Runnable() {
            @Override public void run() {
                String origName = queryDisplayName(uri).toLowerCase(Locale.US);
                String ext = origName.endsWith(".obj") ? "obj" : (origName.endsWith(".stl") ? "stl" : "glb");
                File dir = new File(getFilesDir(), "car_media");
                dir.mkdirs();
                for (File old : dir.listFiles() != null ? dir.listFiles() : new File[0]) {
                    if (old.getName().startsWith("custom_model.")) old.delete();
                }
                final File dst = new File(dir, "custom_model." + ext);
                final byte[] data = copyUriToFile(uri, dst, 16 * 1024 * 1024);
                if (data != null && data.length > 0 && data.length < 10 * 1024 * 1024) {
                    String host = AssistantApiClient.getEffectiveHost(MainActivity.this);
                    AssistantApiClient.uploadVehicleMedia(MainActivity.this, host, dst.getName(),
                            android.util.Base64.encodeToString(data, android.util.Base64.NO_WRAP));
                }
                if (data != null && data.length > 0 && FirebaseCloudClient.isSignedIn(MainActivity.this)) {
                    FirebaseCloudClient.uploadToStorage(MainActivity.this, "models", dst.getName(),
                            "model/gltf-binary", data, "3d_model");
                }
                handler.post(new Runnable() {
                    @Override public void run() {
                        if (data != null) {
                            Toast.makeText(MainActivity.this, "Loaded 3D Model (" + (data.length / 1024) + " KB)!", Toast.LENGTH_LONG).show();
                            Car3DWebHelper.loadModelFileIntoWebView(car3dWeb, dst);
                        } else {
                            Toast.makeText(MainActivity.this, "Failed reading 3D model (max 16 MB)", Toast.LENGTH_LONG).show();
                        }
                    }
                });
            }
        }).start();
    }

    private byte[] copyUriToFile(Uri uri, File dst, int maxBytes) {
        try (java.io.InputStream is = getContentResolver().openInputStream(uri);
             java.io.ByteArrayOutputStream baos = new java.io.ByteArrayOutputStream();
             java.io.FileOutputStream fos = new java.io.FileOutputStream(dst)) {
            byte[] buf = new byte[16384];
            int n, tot = 0;
            while ((n = is.read(buf)) > 0) {
                if (tot + n > maxBytes) return null;
                baos.write(buf, 0, n);
                fos.write(buf, 0, n);
                tot += n;
            }
            return baos.toByteArray();
        } catch (Throwable t) {
            return null;
        }
    }

    private String queryDisplayName(Uri uri) {
        try (android.database.Cursor c = getContentResolver().query(uri, null, null, null, null)) {
            if (c != null && c.moveToFirst()) {
                int idx = c.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME);
                if (idx >= 0) return c.getString(idx);
            }
        } catch (Throwable ignored) {}
        String s = uri != null ? uri.getLastPathSegment() : "";
        return s == null ? "" : s;
    }

    private void refreshCarPhotoGallery() {
        if (carPhotosRow == null) return;
        carPhotosRow.removeAllViews();
        File dir = new File(getFilesDir(), "car_media");
        String[][] builtIns = {
                {"Side", "slot_side.png", "car/car_side.png"},
                {"Front", "slot_front.jpg", "car/car_front.jpg"},
                {"Rear", "slot_rear.jpg", "car/car_rear.jpg"},
                {"Top", "slot_top.png", "car/car_top.png"},
                {"Doors Open", "slot_top_open.png", "car/car_top_open.png"}
        };
        for (final String[] b : builtIns) {
            File custom = new File(dir, b[1]);
            Bitmap bmp = decodeThumb(custom.isFile() ? custom : null, b[2]);
            addPhotoThumb(b[0], bmp, custom.isFile() ? custom : null, b[2]);
        }
        File[] extras = dir.exists() ? dir.listFiles() : null;
        if (extras != null) {
            for (final File f : extras) {
                String n = f.getName();
                if (!n.startsWith("doc_") && !n.startsWith("custom_")) continue;
                Bitmap bmp = decodeThumb(f, null);
                addPhotoThumb(n.startsWith("doc_") ? "Doc" : "Custom", bmp, f, null);
            }
        }
    }

    private Bitmap decodeThumb(File file, String assetPath) {
        try {
            BitmapFactory.Options opts = new BitmapFactory.Options();
            opts.inSampleSize = 4;
            if (file != null && file.isFile()) return BitmapFactory.decodeFile(file.getAbsolutePath(), opts);
            if (assetPath != null) {
                try (java.io.InputStream is = getAssets().open(assetPath)) {
                    return BitmapFactory.decodeStream(is, null, opts);
                }
            }
        } catch (Throwable ignored) {}
        return null;
    }

    private void addPhotoThumb(final String label, Bitmap bmp, final File file, final String assetPath) {
        LinearLayout tile = new LinearLayout(this);
        tile.setOrientation(LinearLayout.VERTICAL);
        tile.setGravity(Gravity.CENTER);
        tile.setPadding(dp(4), dp(4), dp(4), dp(4));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(0xFF0F172A);
        bg.setCornerRadius(dp(10));
        bg.setStroke(2, 0xFF26354D);
        tile.setBackground(bg);

        ImageView iv = new ImageView(this);
        iv.setScaleType(ImageView.ScaleType.FIT_CENTER);
        if (bmp != null) iv.setImageBitmap(bmp);
        tile.addView(iv, new LinearLayout.LayoutParams(dp(92), dp(64)));

        TextView tv = new TextView(this);
        tv.setText(label);
        tv.setTextColor(0xFFCBD5E1);
        tv.setTextSize(10);
        tv.setGravity(Gravity.CENTER);
        tile.addView(tv);

        tile.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                ImageView full = new ImageView(MainActivity.this);
                full.setAdjustViewBounds(true);
                full.setScaleType(ImageView.ScaleType.FIT_CENTER);
                full.setBackgroundColor(0xFF070B12);
                try {
                    if (file != null && file.isFile()) full.setImageBitmap(BitmapFactory.decodeFile(file.getAbsolutePath()));
                    else if (assetPath != null) try (java.io.InputStream is = getAssets().open(assetPath)) {
                        full.setImageBitmap(BitmapFactory.decodeStream(is));
                    }
                } catch (Throwable ignored) {}
                AlertDialog.Builder ab = new AlertDialog.Builder(MainActivity.this)
                        .setTitle("VW Passat B7 — " + label)
                        .setView(full)
                        .setPositiveButton("Close", null);
                if (file != null && (file.getName().startsWith("doc_") || file.getName().startsWith("custom_"))) {
                    ab.setNegativeButton("Delete", new DialogInterface.OnClickListener() {
                        @Override public void onClick(DialogInterface d, int w) {
                            file.delete();
                            refreshCarPhotoGallery();
                        }
                    });
                }
                ab.show();
            }
        });
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
        lp.rightMargin = dp(8);
        carPhotosRow.addView(tile, lp);
    }

    private void openFullscreen3DStudio() {
        final WebView full3d = new WebView(this);
        Car3DWebHelper.init(full3d, this);
        int h = Math.round(getResources().getDisplayMetrics().heightPixels * 0.65f);
        full3d.setLayoutParams(new LinearLayout.LayoutParams(-1, h));
        new AlertDialog.Builder(this)
                .setTitle("Passat B7 — 3D Studio & Model Viewer")
                .setView(full3d)
                .setPositiveButton("Close", null)
                .setOnDismissListener(new DialogInterface.OnDismissListener() {
                    @Override public void onDismiss(DialogInterface dialog) {
                        try { full3d.destroy(); } catch (Throwable ignored) {}
                    }
                })
                .show();
    }

    private void showFirebaseAuthDialog() {
        LinearLayout form = new LinearLayout(this);
        form.setOrientation(LinearLayout.VERTICAL);
        form.setPadding(dp(18), dp(10), dp(18), dp(6));
        final EditText etEmail = dlgField(form, "Email (e.g. you@gmail.com)", InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS, FirebaseCloudClient.getEmail(this));
        final EditText etPass = dlgField(form, "Password (min 6 chars)", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD, "");

        new AlertDialog.Builder(this)
                .setTitle("Passat B7 Firebase Cloud Auth")
                .setMessage("Sign in or create an account. Credentials automatically pair your connected Car Headunit too.")
                .setView(form)
                .setPositiveButton("Sign In", new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface d, int w) {
                        performFirebaseAuth(etEmail.getText().toString().trim(), etPass.getText().toString(), false);
                    }
                })
                .setNeutralButton("Create Account", new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface d, int w) {
                        performFirebaseAuth(etEmail.getText().toString().trim(), etPass.getText().toString(), true);
                    }
                })
                .setNegativeButton("Sign Out", new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface d, int w) {
                        FirebaseCloudClient.signOut(MainActivity.this);
                        refreshSyncStatus();
                    }
                })
                .show();
    }

    private void performFirebaseAuth(final String email, final String pass, final boolean createNew) {
        if (email.isEmpty() || pass.length() < 6) {
            Toast.makeText(this, "Enter email and 6+ char password", Toast.LENGTH_SHORT).show();
            return;
        }
        Toast.makeText(this, "Authenticating with Firebase...", Toast.LENGTH_SHORT).show();
        final String host = AssistantApiClient.getEffectiveHost(this);
        new Thread(new Runnable() {
            @Override public void run() {
                final JSONObject res = createNew
                        ? FirebaseCloudClient.signUpEmailPassword(MainActivity.this, email, pass)
                        : FirebaseCloudClient.signInEmailPassword(MainActivity.this, email, pass);
                if (res != null && res.optBoolean("ok", false)) {
                    // Push Firebase session to Headunit so user never types password on the car screen!
                    try {
                        android.content.SharedPreferences sp = getSharedPreferences("passatb7_firebase_cloud", MODE_PRIVATE);
                        JSONObject pair = new JSONObject();
                        pair.put("uid", sp.getString("uid", ""));
                        pair.put("email", sp.getString("email", ""));
                        pair.put("idToken", sp.getString("id_token", ""));
                        pair.put("refreshToken", sp.getString("refresh_token", ""));
                        AssistantApiClient.postJson(MainActivity.this, host, "/api/firebase/auth", pair);
                    } catch (Throwable ignored) {}
                    FirebaseCloudClient.syncGarageAndTripsToCloud(MainActivity.this, cacheDb);
                    JSONArray cloudTrips = FirebaseCloudClient.listUserCollectionPaged(MainActivity.this, "trips", 5000);
                    if (cloudTrips != null && cloudTrips.length() > 0) {
                        cacheDb.cacheTripsList(cloudTrips);
                    }
                }
                handler.post(new Runnable() {
                    @Override public void run() {
                        renderTrips(cacheDb.getCachedTrips());
                        refreshSyncStatus();
                        String msg = (res != null && res.optBoolean("ok", false))
                                ? "Cloud Connected! (" + res.optString("email") + ")"
                                : ("Auth error: " + (res != null ? res.optString("error") : "failed"));
                        Toast.makeText(MainActivity.this, msg, Toast.LENGTH_LONG).show();
                    }
                });
            }
        }).start();
    }

    private void syncAndOpenFirebaseWeb() {
        if (FirebaseCloudClient.isSignedIn(this)) {
            Toast.makeText(this, "Syncing Garage & Trips to Firestore...", Toast.LENGTH_SHORT).show();
            new Thread(new Runnable() {
                @Override public void run() {
                    FirebaseCloudClient.syncGarageAndTripsToCloud(MainActivity.this, cacheDb);
                    handler.post(new Runnable() {
                        @Override public void run() {
                            Toast.makeText(MainActivity.this, "Firestore Cloud Synced!", Toast.LENGTH_SHORT).show();
                        }
                    });
                }
            }).start();
        }
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(FirebaseCloudClient.DASHBOARD_URL)));
        } catch (Throwable ignored) {}
    }

    private void triggerHeadunitCloudBackupOrRestore(final boolean restore) {
        final String host = AssistantApiClient.getEffectiveHost(this);
        Toast.makeText(this, restore ? "Restoring Headunit from Firestore..." : "Backing up ALL Headunit tables to Firestore...", Toast.LENGTH_SHORT).show();
        new Thread(new Runnable() {
            @Override public void run() {
                final JSONObject res = AssistantApiClient.triggerCommand(MainActivity.this, host,
                        restore ? "/api/firebase/restore" : "/api/firebase/sync?full=1");
                handler.post(new Runnable() {
                    @Override public void run() {
                        String msg;
                        if (res != null && res.optBoolean("ok", false)) {
                            msg = restore
                                    ? ("Restored " + res.optInt("restored") + " records on Headunit!")
                                    : ("Backed up " + res.optInt("uploaded") + " cloud docs from Headunit!");
                            refreshTripsAsync();
                            refreshGarageAsync();
                        } else {
                            msg = "Headunit cloud op failed (ensure connected & signed in): " + (res == null ? "No response" : res.optString("error", "err"));
                        }
                        Toast.makeText(MainActivity.this, msg, Toast.LENGTH_LONG).show();
                    }
                });
            }
        }).start();
    }

    private void toggleValetModeAsync() {
        final String host = AssistantApiClient.getEffectiveHost(this);
        final boolean next = btnValetToggle == null || !btnValetToggle.getText().toString().contains("ON");
        new Thread(new Runnable() {
            @Override public void run() {
                JSONObject res = AssistantApiClient.setValet(MainActivity.this, host, next);
                boolean queuedCloud = false;
                if ((res == null || !res.optBoolean("ok", false)) && FirebaseCloudClient.isSignedIn(MainActivity.this)) {
                    queuedCloud = enqueueCloudCommandSync(next ? "VALET_ON" : "VALET_OFF", 0.0, 0.0, "");
                }
                final boolean q = queuedCloud;
                final JSONObject fr = res;
                handler.post(new Runnable() {
                    @Override public void run() {
                        if (fr != null && fr.optBoolean("ok", false)) {
                            boolean act = fr.optBoolean("active", next);
                            if (btnValetToggle != null) btnValetToggle.setText(act ? "🔑 Valet: ON" : "🔑 Valet: OFF");
                            Toast.makeText(MainActivity.this, act ? "Valet Mode ARMED!" : "Valet Mode Disarmed", Toast.LENGTH_SHORT).show();
                        } else if (q) {
                            Toast.makeText(MainActivity.this, "Valet command queued via Firestore Cloud!", Toast.LENGTH_LONG).show();
                        } else {
                            Toast.makeText(MainActivity.this, "Connect to car or sign in to Firebase", Toast.LENGTH_SHORT).show();
                        }
                    }
                });
            }
        }).start();
    }

    private boolean enqueueCloudCommandSync(String action, double lat, double lon, String label) {
        return enqueueCloudCommandSync(action, lat, lon, label, "");
    }

    private boolean enqueueCloudCommandSync(String action, double lat, double lon, String label, String params) {
        try {
            if (!FirebaseCloudClient.isSignedIn(this)) return false;
            long now = System.currentTimeMillis();
            JSONObject c = new JSONObject();
            c.put("action", action);
            c.put("status", "PENDING");
            c.put("createdMs", now);
            c.put("updatedMs", now);
            c.put("source", "phone_app");
            if (lat != 0.0 || lon != 0.0) { c.put("lat", lat); c.put("lon", lon); }
            if (!TextUtils.isEmpty(label)) c.put("label", label);
            if (!TextUtils.isEmpty(params)) c.put("params", params);
            return FirebaseCloudClient.patchUserDoc(this, "commands/cmd_" + now, c);
        } catch (Throwable ignored) { return false; }
    }

    private void showRemoteCommandsDialog() {
        final String[] labels = {
                "🎛️ Toggle Silv3rDrive Bar",
                "🔓 Unlock Headunit PIN",
                "🔊 Lock Nav Volume Mix = 8",
                "📸 Snap 360° & Upload",
                "🔍 Scan OBD2 DTCs",
                "👁 Sentry Watch ON (15m)",
                "👁 Sentry Watch OFF",
                "🔑 Arm Valet Mode",
                "🔑 Disarm Valet Mode",
                "☁️ Backup All Headunit DB"
        };
        final String[] directPaths = {
                "/api/dock/toggle",
                "POST:/api/unlock_pin",
                "POST_MIX:8",
                "/api/camera/walkaround",
                "/api/dtc/scan",
                "/api/camera/sentry?action=start&min=15",
                "/api/camera/sentry?action=stop",
                "/api/valet?active=1",
                "/api/valet?active=0",
                "/api/firebase/sync?full=1"
        };
        final String[] cloudActions = {
                "TOGGLE_DOCK", "UNLOCK_PIN", "SET_NAV_MIX",
                "SNAP_360", "SCAN_DTC", "SENTRY_ON", "SENTRY_OFF", "VALET_ON", "VALET_OFF", "BACKUP_ALL"
        };
        new AlertDialog.Builder(this)
                .setTitle("Remote Car Commands (Direct + Cloud)")
                .setItems(labels, new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface d, final int which) {
                        if (which == 0) { toggleRemoteDockAsync(); return; }
                        if (which == 1) { sendPostUnlockPin(); return; }
                        final String host = AssistantApiClient.getEffectiveHost(MainActivity.this);
                        runBg(new Runnable() {
                            @Override public void run() {
                                boolean directOk = false;
                                try {
                                    String dp = directPaths[which];
                                    JSONObject r;
                                    if ("POST_MIX:8".equals(dp)) {
                                        JSONObject p = new JSONObject();
                                        p.put("level", "8");
                                        r = AssistantApiClient.postJson(MainActivity.this, host, "/api/audio/nav_mix", p);
                                    } else if (dp.startsWith("POST:")) {
                                        r = AssistantApiClient.postJson(MainActivity.this, host, dp.substring(5), new JSONObject());
                                    } else {
                                        r = AssistantApiClient.triggerCommand(MainActivity.this, host, dp);
                                    }
                                    directOk = r != null && (r.optBoolean("ok", false) || r.has("frames") || r.has("active"));
                                } catch (Throwable ignored) {}
                                final boolean fDirect = directOk;
                                final boolean fCloud = !directOk && FirebaseCloudClient.isSignedIn(MainActivity.this)
                                        && enqueueCloudCommandSync(cloudActions[which], 0.0, 0.0, labels[which],
                                                "SET_NAV_MIX".equals(cloudActions[which]) ? "8" : "");
                                postUiSafe(new Runnable() {
                                    @Override public void run() {
                                        if (fDirect) {
                                            if (which == 2) curNavMixLvl = 8;
                                            Toast.makeText(MainActivity.this, "Executed on car: " + labels[which], Toast.LENGTH_SHORT).show();
                                            fetchLiveAsync();
                                        } else if (fCloud) {
                                            Toast.makeText(MainActivity.this,
                                                    "Queued via Cloud: " + labels[which] + " (~12s)",
                                                    Toast.LENGTH_LONG).show();
                                        } else {
                                            Toast.makeText(MainActivity.this,
                                                    "Car offline — connect via Wi-Fi/BT/Relay or sign in to Cloud",
                                                    Toast.LENGTH_LONG).show();
                                        }
                                    }
                                });
                            }
                        });
                    }
                })
                .setNegativeButton("Close", null)
                .show();
    }

    private static double haversineM(double lat1, double lon1, double lat2, double lon2) {
        double dLat = Math.toRadians(lat2 - lat1);
        double dLon = Math.toRadians(lon2 - lon1);
        double a = Math.sin(dLat / 2.0) * Math.sin(dLat / 2.0)
                + Math.cos(Math.toRadians(lat1)) * Math.cos(Math.toRadians(lat2))
                * Math.sin(dLon / 2.0) * Math.sin(dLon / 2.0);
        return 6371000.0 * 2.0 * Math.atan2(Math.sqrt(a), Math.sqrt(Math.max(0.0, 1.0 - a)));
    }

    private JSONArray buildOfflineCommutes() {
        JSONArray out = new JSONArray();
        try {
            JSONArray trips = lastTripsArr != null && lastTripsArr.length() > 0 ? lastTripsArr
                    : (cacheDb != null ? cacheDb.getCachedTrips() : null);
            if (trips == null || trips.length() < 2) return out;
            java.util.List<double[]> centers = new java.util.ArrayList<>();
            java.util.List<java.util.List<JSONObject>> buckets = new java.util.ArrayList<>();
            for (int i = 0; i < trips.length(); i++) {
                JSONObject t = trips.optJSONObject(i);
                if (t == null) continue;
                double sLat = t.optDouble("startLat", 0.0), sLon = t.optDouble("startLon", 0.0);
                double eLat = t.optDouble("endLat", 0.0), eLon = t.optDouble("endLon", 0.0);
                if (Math.abs(sLat) < 0.1 || Math.abs(eLat) < 0.1) continue;
                int found = -1;
                for (int b = 0; b < centers.size(); b++) {
                    double[] c = centers.get(b);
                    if (haversineM(sLat, sLon, c[0], c[1]) < 650.0
                            && haversineM(eLat, eLon, c[2], c[3]) < 650.0) {
                        found = b;
                        break;
                    }
                }
                if (found < 0) {
                    centers.add(new double[]{sLat, sLon, eLat, eLon});
                    java.util.List<JSONObject> list = new java.util.ArrayList<>();
                    list.add(t);
                    buckets.add(list);
                } else {
                    buckets.get(found).add(t);
                }
            }
            for (int b = 0; b < buckets.size(); b++) {
                java.util.List<JSONObject> grp = buckets.get(b);
                if (grp.size() < 2) continue;
                double distSum = 0.0, lSum = 0.0, bestL100 = 999.0;
                long bestTime = Long.MAX_VALUE;
                JSONObject latest = grp.get(0);
                for (JSONObject t : grp) {
                    double km = t.optDouble("distanceKm", 0.0);
                    double fl = t.optDouble("fuelLiters", 0.0);
                    long dur = t.optLong("durationSec", 0L);
                    distSum += km;
                    if (km > 0.3 && fl > 0) {
                        double l100 = (fl / km) * 100.0;
                        lSum += l100;
                        if (l100 < bestL100) bestL100 = l100;
                    }
                    if (dur > 0 && dur < bestTime) bestTime = dur;
                    if (t.optLong("startMs", 0L) > latest.optLong("startMs", 0L)) latest = t;
                }
                double[] c = centers.get(b);
                JSONObject r = new JSONObject();
                String rName = latest.optString("routeSummary", "");
                if (TextUtils.isEmpty(rName)) rName = String.format(Locale.US, "%.3f,%.3f -> %.3f,%.3f", c[0], c[1], c[2], c[3]);
                r.put("routeName", rName);
                r.put("tripsCount", grp.size());
                r.put("avgDistKm", distSum / grp.size());
                r.put("bestL100", bestL100 < 900 ? bestL100 : 0.0);
                r.put("avgL100", lSum / grp.size());
                r.put("bestTimeSec", bestTime < Long.MAX_VALUE ? bestTime : 0L);
                r.put("lastFuelL", latest.optDouble("fuelLiters", 0.0));
                r.put("lastScore", latest.optInt("drivingScore", 0));
                out.put(r);
            }
        } catch (Throwable ignored) {}
        return out;
    }

    private void showCommutesDialog() {
        final String host = AssistantApiClient.getEffectiveHost(this);
        Toast.makeText(this, "Loading recurring commutes...", Toast.LENGTH_SHORT).show();
        new Thread(new Runnable() {
            @Override public void run() {
                final JSONObject co = AssistantApiClient.fetchCommutes(MainActivity.this, host);
                final JSONArray fallbackArr = (co == null || co.optJSONArray("routes") == null || co.optJSONArray("routes").length() == 0)
                        ? buildOfflineCommutes() : null;
                handler.post(new Runnable() {
                    @Override public void run() {
                        JSONArray arr = co != null ? co.optJSONArray("routes") : null;
                        if (arr == null || arr.length() == 0) arr = fallbackArr;
                        java.util.List<String[]> rows = new java.util.ArrayList<>();
                        if (arr != null) {
                            for (int i = 0; i < arr.length(); i++) {
                                JSONObject r = arr.optJSONObject(i);
                                if (r == null) continue;
                                long bt = r.optLong("bestTimeSec", 0L);
                                rows.add(new String[]{
                                        String.format(Locale.US, "#%d %s (%d trips)", i + 1, r.optString("routeName"), r.optInt("tripsCount")),
                                        String.format(Locale.US, "%.1f km · Best %.2f L/100 (Avg %.2f) · %dm %ds · Score %d",
                                                r.optDouble("avgDistKm"), r.optDouble("bestL100"), r.optDouble("avgL100"),
                                                bt / 60L, bt % 60L, r.optInt("lastScore"))
                                });
                            }
                        }
                        showStyledCardsDialog("Recurring Commutes", rows,
                                "No recurring routes detected yet (drive the same route at least twice).", null, null);
                    }
                });
            }
        }).start();
    }

    private JSONObject lastTiresObj = new JSONObject();
    private JSONObject lastDocsObj = new JSONObject();

    private void renderTiresAndDocsCard(JSONObject tires, JSONObject docs) {
        if (tires != null) lastTiresObj = tires;
        if (docs != null) lastDocsObj = docs;
        if (tvTiresDocsCard == null) return;
        String activeSet = lastTiresObj.optString("activeSet", "Summer");
        double sumKm = lastTiresObj.optDouble("summerKm", 0.0);
        double winKm = lastTiresObj.optDouble("winterKm", 0.0);
        String lawHint = lastTiresObj.optString("winterLawHint", "BiH Winter Law 15 Nov - 15 Apr");
        long regD = lastDocsObj.optLong("regDaysLeft", -9999L);
        long gcD = lastDocsObj.optLong("greenCardDaysLeft", -9999L);
        long vigD = lastDocsObj.optLong("vignetteDaysLeft", -9999L);
        tvTiresDocsCard.setText(String.format(Locale.US,
                "Active Tires: %s  |  Summer: %.0f km (%.1fmm)  |  Winter: %.0f km (%.1fmm)\n%s\nReg: %s (%s)  |  Green Card: %s (%s)%s",
                activeSet, sumKm, lastTiresObj.optDouble("summerTreadMm", 6.5),
                winKm, lastTiresObj.optDouble("winterTreadMm", 7.0),
                lawHint,
                lastDocsObj.optString("regExpiry", "--"), regD > -9000 ? (regD + "d") : "--",
                lastDocsObj.optString("greenCardExpiry", "--"), gcD > -9000 ? (gcD + "d") : "--",
                vigD > -9000 ? String.format(Locale.US, "\nVignette (%s): %s (%dd)",
                        lastDocsObj.optString("vignetteCountry", ""), lastDocsObj.optString("vignetteExpiry", ""), vigD) : ""));
        tvTiresDocsCard.setTextColor(lastTiresObj.optBoolean("winterLawDue", false) || (regD > -9000 && regD <= 21)
                ? ACCENT_AMBER : 0xFFE2E8F0);
    }

    private void showTiresDialog() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(18), dp(10), dp(18), dp(6));
        final EditText etSumKm = new EditText(this);
        etSumKm.setHint("Summer Set km");
        etSumKm.setText(String.format(Locale.US, "%.0f", lastTiresObj.optDouble("summerKm", 0.0)));
        box.addView(etSumKm);
        final EditText etSumT = new EditText(this);
        etSumT.setHint("Summer Tread mm (e.g. 6.5)");
        etSumT.setText(String.format(Locale.US, "%.1f", lastTiresObj.optDouble("summerTreadMm", 6.5)));
        box.addView(etSumT);
        final EditText etWinKm = new EditText(this);
        etWinKm.setHint("Winter Set km");
        etWinKm.setText(String.format(Locale.US, "%.0f", lastTiresObj.optDouble("winterKm", 0.0)));
        box.addView(etWinKm);
        final EditText etWinT = new EditText(this);
        etWinT.setHint("Winter Tread mm (e.g. 7.0)");
        etWinT.setText(String.format(Locale.US, "%.1f", lastTiresObj.optDouble("winterTreadMm", 7.0)));
        box.addView(etWinT);
        final boolean curWinter = "Winter".equalsIgnoreCase(lastTiresObj.optString("activeSet", "Summer"));
        new AlertDialog.Builder(this)
                .setTitle("Tire Sets (Active: " + (curWinter ? "Winter" : "Summer") + ")")
                .setView(box)
                .setPositiveButton("Save Current", new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface d, int w) {
                        saveTiresEdit(curWinter ? "Winter" : "Summer", etSumKm, etSumT, etWinKm, etWinT);
                    }
                })
                .setNeutralButton(curWinter ? "Swap -> Summer" : "Swap -> Winter", new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface d, int w) {
                        saveTiresEdit(curWinter ? "Summer" : "Winter", etSumKm, etSumT, etWinKm, etWinT);
                    }
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void saveTiresEdit(final String activeSet, EditText etSK, EditText etST, EditText etWK, EditText etWT) {
        final JSONObject p = new JSONObject();
        try {
            p.put("activeSet", activeSet);
            p.put("summerKm", Double.parseDouble(etSK.getText().toString().trim()));
            p.put("summerTreadMm", Double.parseDouble(etST.getText().toString().trim()));
            p.put("winterKm", Double.parseDouble(etWK.getText().toString().trim()));
            p.put("winterTreadMm", Double.parseDouble(etWT.getText().toString().trim()));
            p.put("updatedMs", System.currentTimeMillis());
        } catch (Throwable ignored) {}
        final String host = AssistantApiClient.getEffectiveHost(this);
        new Thread(new Runnable() {
            @Override public void run() {
                boolean fbOn = FirebaseCloudClient.isSignedIn(MainActivity.this);
                JSONObject fr = p;
                if (fbOn) {
                    boolean ok = FirebaseCloudClient.patchUserDoc(MainActivity.this, "profile/tires", p);
                    if (!ok) cacheDb.enqueueOp("fb_patch:profile/tires", p);
                    pingHeadunitCloudPullAsync();
                } else {
                    JSONObject r = AssistantApiClient.saveTires(MainActivity.this, host, p);
                    if (r != null) fr = r;
                }
                final JSONObject outTires = fr;
                handler.post(new Runnable() {
                    @Override public void run() {
                        renderTiresAndDocsCard(outTires, null);
                        Toast.makeText(MainActivity.this, "Tire sets updated (" + activeSet + ")", Toast.LENGTH_SHORT).show();
                    }
                });
            }
        }).start();
    }

    private void showDocsDialog() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(18), dp(10), dp(18), dp(6));
        final EditText etReg = new EditText(this);
        etReg.setHint("Registration Expiry (YYYY-MM-DD)");
        etReg.setText(lastDocsObj.optString("regExpiry", "2027-10-11"));
        box.addView(etReg);
        final EditText etGc = new EditText(this);
        etGc.setHint("Green Card Expiry (YYYY-MM-DD)");
        etGc.setText(lastDocsObj.optString("greenCardExpiry", "2027-10-11"));
        box.addView(etGc);
        final EditText etVig = new EditText(this);
        etVig.setHint("Vignette Expiry (YYYY-MM-DD)");
        etVig.setText(lastDocsObj.optString("vignetteExpiry", ""));
        box.addView(etVig);
        final EditText etVigC = new EditText(this);
        etVigC.setHint("Vignette Country (e.g. SI / AT / HU)");
        etVigC.setText(lastDocsObj.optString("vignetteCountry", "HR / SI / AT"));
        box.addView(etVigC);
        new AlertDialog.Builder(this)
                .setTitle("BiH Registration, Green Card & Vignettes")
                .setView(box)
                .setPositiveButton("Save", new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface d, int w) {
                        final JSONObject p = new JSONObject();
                        try {
                            p.put("regExpiry", etReg.getText().toString().trim());
                            p.put("greenCardExpiry", etGc.getText().toString().trim());
                            p.put("vignetteExpiry", etVig.getText().toString().trim());
                            p.put("vignetteCountry", etVigC.getText().toString().trim());
                            p.put("updatedMs", System.currentTimeMillis());
                        } catch (Throwable ignored) {}
                        final String host = AssistantApiClient.getEffectiveHost(MainActivity.this);
                        new Thread(new Runnable() {
                            @Override public void run() {
                                boolean fbOn = FirebaseCloudClient.isSignedIn(MainActivity.this);
                                JSONObject fd = p;
                                if (fbOn) {
                                    boolean ok = FirebaseCloudClient.patchUserDoc(MainActivity.this, "profile/docs", p);
                                    if (!ok) cacheDb.enqueueOp("fb_patch:profile/docs", p);
                                    pingHeadunitCloudPullAsync();
                                } else {
                                    JSONObject r = AssistantApiClient.saveDocs(MainActivity.this, host, p);
                                    if (r != null) fd = r;
                                }
                                final JSONObject outDocs = fd;
                                handler.post(new Runnable() {
                                    @Override public void run() {
                                        renderTiresAndDocsCard(null, outDocs);
                                        Toast.makeText(MainActivity.this, "Saved document expiry reminders!", Toast.LENGTH_SHORT).show();
                                    }
                                });
                            }
                        }).start();
                    }
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void publishServicePassport() {
        if (!FirebaseCloudClient.isSignedIn(this)) {
            Toast.makeText(this, "Sign in to Firebase Cloud in Sync tab to publish a Service Passport link!", Toast.LENGTH_LONG).show();
            return;
        }
        Toast.makeText(this, "Creating 48h Service & Health Passport link...", Toast.LENGTH_SHORT).show();
        final String host = AssistantApiClient.getEffectiveHost(this);
        new Thread(new Runnable() {
            @Override public void run() {
                try {
                    long now = System.currentTimeMillis();
                    String sid = "pass_" + RemoteCrypto.randomHex(16);
                    JSONObject g = fetchCloudGarageSnapshot();
                    if (g == null) g = AssistantApiClient.fetchGarage(MainActivity.this, host);
                    if (g == null) g = cacheDb.getCachedGarage();
                    JSONArray svcArr = FirebaseCloudClient.listUserCollectionStrict(MainActivity.this, "service_items", 50);
                    if (svcArr == null) {
                        JSONObject svc = AssistantApiClient.fetchServiceChecklist(MainActivity.this, host);
                        svcArr = svc != null ? svc.optJSONArray("items") : null;
                    }
                    String rawLive = cacheDb.getMeta("last_live_json", "");
                    JSONObject live = !TextUtils.isEmpty(rawLive) ? new JSONObject(rawLive) : null;
                    JSONObject prof = FirebaseCloudClient.getUserDoc(MainActivity.this, "profile/vehicle");
                    if (prof == null) prof = cacheDb.getCachedVehicleProfile();
                    JSONObject tires = FirebaseCloudClient.getUserDoc(MainActivity.this, "profile/tires");
                    if (tires == null) tires = lastTiresObj;
                    JSONObject share = new JSONObject();
                    share.put("type", "passport");
                    share.put("ownerUid", FirebaseCloudClient.getUid(MainActivity.this));
                    share.put("active", true);
                    share.put("createdMs", now);
                    share.put("updatedMs", now);
                    share.put("expiresMs", now + 48L * 3600_000L);
                    String mm = prof != null ? prof.optString("makeModel", "VW Passat B7 2.0 TDI 130kW DSG") : "VW Passat B7 2.0 TDI 130kW DSG";
                    share.put("title", mm);
                    share.put("makeModel", mm);
                    share.put("year", 2013);
                    share.put("engineCode", prof != null ? prof.optString("engineCode", "CFGC 1968 ccm · 130 kW") : "CFGC 1968 ccm · 130 kW");
                    share.put("plate", prof != null ? prof.optString("plate", "--") : "--");
                    if (g != null) {
                        share.put("latestOdometerKm", g.optDouble("latestOdometerKm", 0.0));
                        share.put("trackDistanceKm", g.optDouble("trackDistanceKm", 0.0));
                        share.put("avgL100", g.optDouble("avgL100", 0.0));
                        share.put("expensesCount", g.optInt("expenseCount", 0));
                    }
                    if (live != null) {
                        share.put("dpfRegenCount", live.optInt("dpfRegenCount", 0));
                        share.put("milOn", live.optBoolean("obdMilOn", false));
                        share.put("vntStatus", live.optString("vntStatus", "OK"));
                        share.put("glowHealthSummary", live.optString("glowHealthSummary", ""));
                    }
                    if (svcArr != null && svcArr.length() > 0) {
                        share.put("serviceItemsJson", svcArr.toString());
                    }
                    if (tires != null && tires.length() > 0) {
                        share.put("tiresJson", tires.toString());
                    }
                    final boolean ok = FirebaseCloudClient.patchShareDoc(MainActivity.this, sid, share);
                    final String url = FirebaseCloudClient.DASHBOARD_URL + "/?passport=" + sid;
                    handler.post(new Runnable() {
                        @Override public void run() {
                            if (ok) {
                                ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
                                if (cm != null) cm.setPrimaryClip(ClipData.newPlainText("PassatB7 Passport", url));
                                new AlertDialog.Builder(MainActivity.this)
                                        .setTitle("Service History Link Ready (48h)")
                                        .setMessage("Link copied to clipboard — safe for sharing with a buyer or mechanic:\n\n" + url)
                                        .setPositiveButton("Open in Browser", new DialogInterface.OnClickListener() {
                                            @Override public void onClick(DialogInterface d, int w) {
                                                try { startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url))); } catch (Throwable ignored) {}
                                            }
                                        })
                                        .setNegativeButton("Done", null)
                                        .show();
                            } else {
                                Toast.makeText(MainActivity.this, "Failed publishing passport to Firestore", Toast.LENGTH_SHORT).show();
                            }
                        }
                    });
                } catch (Throwable ignored) {}
            }
        }).start();
    }

    private String findTripDocId(long tripId) {
        if (lastTripsArr != null) {
            for (int i = 0; i < lastTripsArr.length(); i++) {
                JSONObject t = lastTripsArr.optJSONObject(i);
                if (t != null && t.optLong("id", -1L) == tripId) {
                    String did = t.optString("_docId", "");
                    if (!TextUtils.isEmpty(did)) return did;
                }
            }
        }
        return "t_" + tripId;
    }

    private void showManageDayTripsDialog() {
        JSONArray src = lastTripsArr != null && lastTripsArr.length() > 0 ? lastTripsArr
                : (cacheDb != null ? cacheDb.getCachedTrips() : null);
        if (src == null || src.length() == 0) {
            Toast.makeText(this, "No trips loaded yet", Toast.LENGTH_SHORT).show();
            return;
        }
        String dayKey = drivingCalendar != null ? drivingCalendar.getSelectedDayKey() : null;
        final java.util.List<JSONObject> picked = new java.util.ArrayList<>();
        SimpleDateFormat dayFmt = new SimpleDateFormat("yyyy-MM-dd", Locale.US);
        for (int i = 0; i < src.length(); i++) {
            JSONObject t = src.optJSONObject(i);
            if (t == null) continue;
            if (!TextUtils.isEmpty(dayKey)) {
                String k = dayFmt.format(new Date(t.optLong("startMs", 0L)));
                if (!dayKey.equals(k)) continue;
            }
            picked.add(t);
            if (picked.size() >= 40) break;
        }
        if (picked.isEmpty()) {
            for (int i = 0; i < Math.min(25, src.length()); i++) {
                JSONObject t = src.optJSONObject(i);
                if (t != null) picked.add(t);
            }
        }
        String[] labels = new String[picked.size()];
        for (int i = 0; i < picked.size(); i++) {
            JSONObject t = picked.get(i);
            String tag = t.optString("tag", "");
            labels[i] = String.format(Locale.US, "%s · %.1f km%s",
                    dfShort.format(new Date(t.optLong("startMs", 0L))),
                    t.optDouble("distanceKm", 0.0),
                    TextUtils.isEmpty(tag) ? "" : (" [" + tag + "]"));
        }
        new AlertDialog.Builder(this)
                .setTitle(!TextUtils.isEmpty(dayKey) ? ("Trips on " + dayKey) : "Recent Trips (Tag / Delete)")
                .setItems(labels, new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface d, int w) {
                        final JSONObject t = picked.get(w);
                        final long tid = t.optLong("id");
                        new AlertDialog.Builder(MainActivity.this)
                                .setTitle("Trip #" + tid)
                                .setItems(new String[]{"🏷️ Tag Trip...", "🗑️ Delete Trip"}, new DialogInterface.OnClickListener() {
                                    @Override public void onClick(DialogInterface dd, int act) {
                                        if (act == 0) showTripTagPicker(tid, t.optString("tag", ""));
                                        else confirmDeleteTrip(tid);
                                    }
                                }).show();
                    }
                })
                .setNegativeButton("Close", null)
                .show();
    }

    private void confirmDeleteTrip(final long tripId) {
        new AlertDialog.Builder(this)
                .setTitle("Delete Trip #" + tripId + "?")
                .setMessage("Removes trip summary and GPS route from car, phone cache, and Firebase Cloud.")
                .setPositiveButton("Delete", new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface d, int w) {
                        final String docId = findTripDocId(tripId);
                        final String host = AssistantApiClient.getEffectiveHost(MainActivity.this);
                        new Thread(new Runnable() {
                            @Override public void run() {
                                boolean ok = false;
                                if (FirebaseCloudClient.isSignedIn(MainActivity.this)) {
                                    boolean d1 = FirebaseCloudClient.deleteUserDoc(MainActivity.this, "trips/" + docId);
                                    if (!d1) cacheDb.enqueueOp("fb_delete:trips/" + docId, new JSONObject());
                                    FirebaseCloudClient.deleteUserDoc(MainActivity.this, "trip_routes/r_" + tripId);
                                    pingHeadunitCloudPullAsync();
                                    ok = true;
                                } else {
                                    JSONObject r = AssistantApiClient.triggerCommand(MainActivity.this, host, "/api/trip/del?id=" + tripId);
                                    ok = r != null && r.optBoolean("ok", false);
                                }
                                cacheDb.removeTripLocal(tripId);
                                final boolean finalOk = ok;
                                handler.post(new Runnable() {
                                    @Override public void run() {
                                        Toast.makeText(MainActivity.this,
                                                finalOk ? "Trip deleted!" : "Deleted locally; connect to sync deletion",
                                                Toast.LENGTH_SHORT).show();
                                        refreshTripsAsync();
                                    }
                                });
                            }
                        }).start();
                    }
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void showTripTagPicker(final long tripId, String curTag) {
        final String[] opts = {"Business", "Private", "Cross-Border", "Commute", ""};
        final String[] labels = {"💼 Business", "🏠 Private", "🛂 Cross-Border", "🚗 Commute", "Clear Tag"};
        final String docId = findTripDocId(tripId);
        new AlertDialog.Builder(this)
                .setTitle("Tag Trip #" + tripId + (TextUtils.isEmpty(curTag) ? "" : (" [" + curTag + "]")))
                .setItems(labels, new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface d, final int w) {
                        final String chosen = opts[w];
                        final String host = AssistantApiClient.getEffectiveHost(MainActivity.this);
                        new Thread(new Runnable() {
                            @Override public void run() {
                                boolean ok = false;
                                cacheDb.updateTripTagLocal(tripId, chosen);
                                if (FirebaseCloudClient.isSignedIn(MainActivity.this)) {
                                    try {
                                        JSONObject patch = new JSONObject();
                                        patch.put("id", tripId);
                                        patch.put("tag", chosen);
                                        patch.put("updatedMs", System.currentTimeMillis());
                                        String tPath = "trips/" + docId;
                                        ok = FirebaseCloudClient.patchUserDoc(MainActivity.this, tPath, patch, "tag", "updatedMs");
                                        if (!ok) {
                                            cacheDb.enqueueOp("fb_patch_mask:tag,updatedMs:" + tPath, patch);
                                            ok = true;
                                        }
                                        pingHeadunitCloudPullAsync();
                                    } catch (Throwable ignored) {}
                                } else {
                                    JSONObject r = AssistantApiClient.setTripTag(MainActivity.this, host, tripId, chosen);
                                    ok = r != null && r.optBoolean("ok");
                                }
                                final boolean finalOk = ok;
                                handler.post(new Runnable() {
                                    @Override public void run() {
                                        if (finalOk) {
                                            Toast.makeText(MainActivity.this,
                                                    chosen.isEmpty() ? "Cleared trip tag" : ("Tagged as " + chosen),
                                                    Toast.LENGTH_SHORT).show();
                                            refreshTripsAsync();
                                        } else {
                                            Toast.makeText(MainActivity.this, "Connect to car or Firebase to update trip tag", Toast.LENGTH_SHORT).show();
                                        }
                                    }
                                });
                            }
                        }).start();
                    }
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void showStationsAndTagsDialog() {
        final String host = AssistantApiClient.getEffectiveHost(this);
        Toast.makeText(this, "Ranking fuel stations & trip categories...", Toast.LENGTH_SHORT).show();
        new Thread(new Runnable() {
            @Override public void run() {
                JSONObject res = null;
                if (FirebaseCloudClient.isSignedIn(MainActivity.this)) {
                    res = buildStationsAndTagsFromCloud();
                }
                if (res == null) {
                    res = AssistantApiClient.fetchStations(MainActivity.this, host);
                }
                final JSONObject finalRes = res;
                handler.post(new Runnable() {
                    @Override public void run() {
                        java.util.List<String[]> rows = new java.util.ArrayList<>();
                        JSONArray st = finalRes != null ? finalRes.optJSONArray("stations") : null;
                        if (st != null) {
                            for (int i = 0; i < st.length(); i++) {
                                JSONObject o = st.optJSONObject(i);
                                rows.add(new String[]{
                                        String.format(Locale.US, "%s (%d fills)", o.optString("station"), o.optInt("fills")),
                                        String.format(Locale.US, "%.1f L · %.2f %s · Avg %.3f/L · %s",
                                                o.optDouble("liters"), o.optDouble("cost"), curSym, o.optDouble("avgPricePerL"),
                                                o.optDouble("avgL100") > 0 ? String.format(Locale.US, "%.2f L/100", o.optDouble("avgL100")) : "--")
                                });
                            }
                        }
                        JSONObject tags = finalRes != null ? finalRes.optJSONObject("tags") : null;
                        if (tags != null && tags.length() > 0) {
                            java.util.Iterator<String> it = tags.keys();
                            while (it.hasNext()) {
                                String k = it.next();
                                JSONObject r = tags.optJSONObject(k);
                                if (r == null) continue;
                                rows.add(new String[]{
                                        "Category: " + k,
                                        String.format(Locale.US, "%d trips · %.1f km · %.2f L",
                                                r.optInt("trips"), r.optDouble("km"), r.optDouble("liters"))
                                });
                            }
                        }
                        showStyledCardsDialog("Fuel Stations & Trip Categories", rows,
                                "Log refuels with station names or tag trips to see station & category summaries.", null, null);
                    }
                });
            }
        }).start();
    }

    private void openMonthlyPdfReport() {
        final String host = AssistantApiClient.getEffectiveHost(this);
        Toast.makeText(this, "Generating printable Monthly Car Report...", Toast.LENGTH_SHORT).show();
        new Thread(new Runnable() {
            @Override public void run() {
                String tmpHtml = AssistantApiClient.fetchMonthlyReportHtml(MainActivity.this, host);
                if (TextUtils.isEmpty(tmpHtml)) tmpHtml = buildOfflineReportHtml(false);
                final String html = tmpHtml;
                handler.post(new Runnable() {
                    @Override public void run() {
                        if (isFinishing() || isDestroyed()) return;
                        if (TextUtils.isEmpty(html)) {
                            Toast.makeText(MainActivity.this, "No vehicle data cached yet to print", Toast.LENGTH_SHORT).show();
                            return;
                        }
                        try {
                            destroyWebViewSafe(activePrintWeb, null);
                            WebView pw = new WebView(MainActivity.this);
                            activePrintWeb = pw;
                            pw.setWebViewClient(new android.webkit.WebViewClient() {
                                @Override public void onPageFinished(WebView view, String url) {
                                    if (isFinishing() || isDestroyed()) return;
                                    android.print.PrintManager pm = (android.print.PrintManager) getSystemService(Context.PRINT_SERVICE);
                                    if (pm != null) {
                                        pm.print("PassatB7_Monthly_Report", view.createPrintDocumentAdapter("PassatB7_Report"), null);
                                    }
                                }
                            });
                            pw.loadDataWithBaseURL(null, html, "text/html", "UTF-8", null);
                        } catch (Throwable t) {
                            Toast.makeText(MainActivity.this, "Print err: " + t.getMessage(), Toast.LENGTH_SHORT).show();
                        }
                    }
                });
            }
        }).start();
    }

    private void showHazardsDialog() {
        final String host = AssistantApiClient.getEffectiveHost(this);
        new Thread(new Runnable() {
            @Override public void run() {
                JSONArray tmp = null;
                boolean fbOn = FirebaseCloudClient.isSignedIn(MainActivity.this);
                if (fbOn) {
                    tmp = FirebaseCloudClient.listUserCollectionStrict(MainActivity.this, "hazards", 150);
                    if (tmp != null && cacheDb != null) cacheDb.putMeta("hazards_json", tmp.toString());
                }
                if (tmp == null) tmp = AssistantApiClient.fetchHazards(MainActivity.this, host);
                if (tmp == null && cacheDb != null) {
                    String cached = cacheDb.getMeta("hazards_json", "");
                    if (!TextUtils.isEmpty(cached)) {
                        try { tmp = new JSONArray(cached); } catch (Throwable ignored) {}
                    }
                }
                final JSONArray arr = tmp;
                handler.post(new Runnable() {
                    @Override public void run() {
                        if (isFinishing() || isDestroyed()) return;
                        String[] labels;
                        if (arr != null && arr.length() > 0) {
                            labels = new String[arr.length()];
                            for (int i = 0; i < arr.length(); i++) {
                                JSONObject c = arr.optJSONObject(i);
                                labels[i] = String.format(Locale.US, "%s (%d km/h) · %.5f, %.5f",
                                        c.optString("name"), c.optInt("limitKmh", 60), c.optDouble("lat"), c.optDouble("lon"));
                            }
                        } else {
                            labels = new String[]{"No hazards recorded yet — tap '+ Add Here' to add one"};
                        }
                        new AlertDialog.Builder(MainActivity.this)
                                .setTitle("Offline Speed Cameras & Hazards")
                                .setItems(labels, new DialogInterface.OnClickListener() {
                                    @Override public void onClick(DialogInterface d, int w) {
                                        if (arr == null || arr.length() == 0) {
                                            addHazardAtCarDialog();
                                            return;
                                        }
                                        final JSONObject c = arr.optJSONObject(w);
                                        if (c == null) return;
                                        final String docId = c.optString("_docId", "h_" + c.optLong("id", c.optLong("createdMs", 0L)));
                                        confirmDelete("hazards", c.optLong("id", 0L), c.optLong("createdMs", 0L), docId,
                                                "/api/hazards/del?id=" + c.optLong("id", 0L),
                                                "Delete speed camera / hazard '" + c.optString("name") + "'?");
                                    }
                                })
                                .setPositiveButton("+ Add Here", new DialogInterface.OnClickListener() {
                                    @Override public void onClick(DialogInterface d, int w) { addHazardAtCarDialog(); }
                                })
                                .setNegativeButton("Close", null)
                                .show();
                    }
                });
            }
        }).start();
    }

    private void addHazardAtCarDialog() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(18), dp(10), dp(18), dp(6));
        final EditText etName = new EditText(this);
        etName.setHint("Camera / Hazard Name");
        etName.setText("Speed Radar");
        box.addView(etName);
        final EditText etLim = new EditText(this);
        etLim.setHint("Speed Limit km/h");
        etLim.setText("60");
        box.addView(etLim);
        new AlertDialog.Builder(this)
                .setTitle("Add Hazard at Current Car GPS")
                .setView(box)
                .setPositiveButton("Save", new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface d, int w) {
                        try {
                            String nm = etName.getText().toString().trim();
                            if (nm.isEmpty()) nm = "Speed Radar";
                            double lat = lastCarLat != 0.0 ? lastCarLat : lastParkedLat;
                            double lon = lastCarLon != 0.0 ? lastCarLon : lastParkedLon;
                            if (Math.abs(lat) < 0.01 && Math.abs(lon) < 0.01) {
                                Toast.makeText(MainActivity.this, "No car GPS coordinates cached yet", Toast.LENGTH_SHORT).show();
                                return;
                            }
                            long nowMs = System.currentTimeMillis();
                            final JSONObject cam = new JSONObject();
                            cam.put("id", nowMs);
                            cam.put("name", nm);
                            cam.put("lat", lat);
                            cam.put("lon", lon);
                            cam.put("limitKmh", (int) Math.round(parseD(etLim.getText().toString(), 60.0)));
                            cam.put("createdMs", nowMs);
                            cam.put("updatedMs", nowMs);
                            final String host = AssistantApiClient.getEffectiveHost(MainActivity.this);
                            new Thread(new Runnable() {
                                @Override public void run() {
                                    boolean synced = false;
                                    if (FirebaseCloudClient.isSignedIn(MainActivity.this)) {
                                        String hPath = "hazards/h_" + cam.optLong("id");
                                        synced = FirebaseCloudClient.patchUserDoc(MainActivity.this, hPath, cam);
                                        if (!synced && cacheDb != null) cacheDb.enqueueOp("fb_patch:" + hPath, cam);
                                        pingHeadunitCloudPullAsync();
                                    } else {
                                        JSONArray r = AssistantApiClient.addHazard(MainActivity.this, host, cam);
                                        synced = r != null;
                                    }
                                    final boolean fSynced = synced;
                                    handler.post(new Runnable() {
                                        @Override public void run() {
                                            Toast.makeText(MainActivity.this,
                                                    fSynced ? "Saved radar point!" : "Queued offline — will sync when online",
                                                    Toast.LENGTH_SHORT).show();
                                        }
                                    });
                                }
                            }).start();
                        } catch (Throwable ignored) {}
                    }
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void showOemPartsDialog() {
        final String host = AssistantApiClient.getEffectiveHost(this);
        new Thread(new Runnable() {
            @Override public void run() {
                final JSONArray arr = AssistantApiClient.fetchOemParts(MainActivity.this, host);
                handler.post(new Runnable() {
                    @Override public void run() {
                        java.util.List<String[]> rows = new java.util.ArrayList<>();
                        if (arr != null && arr.length() > 0) {
                            for (int i = 0; i < arr.length(); i++) {
                                JSONObject o = arr.optJSONObject(i);
                                rows.add(new String[]{
                                        o.optString("part") + " (" + o.optString("oem") + ")",
                                        o.optString("spec")
                                });
                            }
                        } else {
                            rows.add(new String[]{"Engine Oil (VW 507.00)", "5W-30 · 4.3 L · Drain plug 30 Nm"});
                            rows.add(new String[]{"Oil Filter (03L 115 562)", "20 Nm housing torque"});
                            rows.add(new String[]{"Fuel Filter (3C0 127 434)", "Prime fuel pump via diagnostics"});
                            rows.add(new String[]{"DSG6 Gearbox Oil (G 052 182 A2)", "6.0 L + Filter 02E 305 051 C (20 Nm)"});
                            rows.add(new String[]{"Timing Belt Kit (03L 198 119 F)", "Interval 210,000 km"});
                            rows.add(new String[]{"Wheels & Brakes", "Wheel bolts 120 Nm · Rear caliper requires service mode"});
                        }
                        showStyledCardsDialog("Passat B7 OEM Parts & Specs", rows, "", null, null);
                    }
                });
            }
        }).start();
    }

    private void showDriversDialog() {
        final String host = AssistantApiClient.getEffectiveHost(this);
        new Thread(new Runnable() {
            @Override public void run() {
                JSONArray tmp = null;
                boolean fbOn = FirebaseCloudClient.isSignedIn(MainActivity.this);
                if (fbOn) {
                    tmp = FirebaseCloudClient.listUserCollectionStrict(MainActivity.this, "drivers", 50);
                    if (tmp != null && cacheDb != null) cacheDb.putMeta("drivers_json", tmp.toString());
                }
                if (tmp == null) tmp = AssistantApiClient.fetchDrivers(MainActivity.this, host);
                if (tmp == null && cacheDb != null) {
                    String cached = cacheDb.getMeta("drivers_json", "");
                    if (!TextUtils.isEmpty(cached)) {
                        try { tmp = new JSONArray(cached); } catch (Throwable ignored) {}
                    }
                }
                JSONObject tmpLive = AssistantApiClient.fetchLive(MainActivity.this, host);
                if (tmpLive == null && cacheDb != null) {
                    String rawL = cacheDb.getMeta("last_live_json", "");
                    if (!TextUtils.isEmpty(rawL)) {
                        try { tmpLive = new JSONObject(rawL); } catch (Throwable ignored) {}
                    }
                }
                final JSONArray arr = tmp;
                final JSONObject live = tmpLive;
                handler.post(new Runnable() {
                    @Override public void run() {
                        if (isFinishing() || isDestroyed()) return;
                        LinearLayout box = new LinearLayout(MainActivity.this);
                        box.setOrientation(LinearLayout.VERTICAL);
                        box.setPadding(dp(18), dp(10), dp(18), dp(6));
                        StringBuilder ex = new StringBuilder("Configured Profiles:\n");
                        if (arr != null && arr.length() > 0) {
                            for (int i = 0; i < arr.length(); i++) {
                                JSONObject o = arr.optJSONObject(i);
                                ex.append("• ").append(o.optString("name")).append(" [").append(o.optString("mac")).append("] · Tag: ")
                                  .append(o.optString("defaultTag")).append(" · Lim: ").append(o.optInt("speedLimitWarnKmh")).append("\n");
                            }
                        } else ex.append("None yet — save your connected phone MAC below.\n");
                        TextView tv = new TextView(MainActivity.this);
                        tv.setText(ex.toString());
                        tv.setTextSize(12);
                        box.addView(tv);
                        final EditText etMac = dlgField(box, "Phone BT MAC (from HFP)", InputType.TYPE_CLASS_TEXT,
                                live != null ? live.optString("activeDriverMac", "") : "");
                        final EditText etNm = dlgField(box, "Driver Name", InputType.TYPE_CLASS_TEXT,
                                live != null ? live.optString("activeDriverName", "Driver 1") : "Driver 1");
                        final EditText etTag = dlgField(box, "Auto Trip Tag (Business/Private)", InputType.TYPE_CLASS_TEXT, "Private");
                        final EditText etLim = dlgField(box, "Speed Warn km/h (0=off)", InputType.TYPE_CLASS_NUMBER, "0");
                        new AlertDialog.Builder(MainActivity.this)
                                .setTitle("Multi-Driver BT HFP Profiles")
                                .setView(box)
                                .setPositiveButton("Save Profile", new DialogInterface.OnClickListener() {
                                    @Override public void onClick(DialogInterface d, int w) {
                                        try {
                                            String mac = etMac.getText().toString().trim();
                                            String nm = etNm.getText().toString().trim();
                                            if (mac.isEmpty()) {
                                                Toast.makeText(MainActivity.this, "Phone BT MAC is required", Toast.LENGTH_SHORT).show();
                                                return;
                                            }
                                            long nowMs = System.currentTimeMillis();
                                            final JSONObject p = new JSONObject();
                                            p.put("mac", mac);
                                            p.put("name", nm.isEmpty() ? "Driver" : nm);
                                            p.put("defaultTag", etTag.getText().toString().trim());
                                            p.put("speedLimitWarnKmh", (int) Math.round(parseD(etLim.getText().toString(), 0.0)));
                                            p.put("ttsEnabled", true);
                                            p.put("updatedMs", nowMs);
                                            new Thread(new Runnable() {
                                                @Override public void run() {
                                                    boolean synced = false;
                                                    if (FirebaseCloudClient.isSignedIn(MainActivity.this)) {
                                                        String key = (!TextUtils.isEmpty(p.optString("mac")) ? p.optString("mac") : p.optString("name"))
                                                                .replace(":", "_").replaceAll("[^A-Za-z0-9_\\-]", "_");
                                                        String dPath = "drivers/d_" + key;
                                                        synced = FirebaseCloudClient.patchUserDoc(MainActivity.this, dPath, p);
                                                        if (!synced && cacheDb != null) cacheDb.enqueueOp("fb_patch:" + dPath, p);
                                                        pingHeadunitCloudPullAsync();
                                                    } else {
                                                        JSONArray r = AssistantApiClient.saveDriver(MainActivity.this, host, p);
                                                        synced = r != null;
                                                    }
                                                    final boolean fSynced = synced;
                                                    handler.post(new Runnable() {
                                                        @Override public void run() {
                                                            Toast.makeText(MainActivity.this,
                                                                    fSynced ? "Driver profile saved!" : "Queued offline — will sync when online",
                                                                    Toast.LENGTH_SHORT).show();
                                                        }
                                                    });
                                                }
                                            }).start();
                                        } catch (Throwable ignored) {}
                                    }
                                })
                                .setNegativeButton("Cancel", null)
                                .show();
                    }
                });
            }
        }).start();
    }

    private JSONObject buildStationsAndTagsFromCloud() {
        try {
            JSONArray refs = FirebaseCloudClient.listUserCollectionStrict(this, "refuels", 400);
            if (refs == null) {
                JSONObject g = cacheDb.getCachedGarage();
                refs = g != null ? g.optJSONArray("refuels") : new JSONArray();
            }
            JSONArray trips = FirebaseCloudClient.listUserCollectionStrict(this, "trips", 5000);
            if (trips == null) trips = cacheDb.getCachedTrips();

            java.util.HashMap<String, double[]> stMap = new java.util.HashMap<>();
            if (refs != null) {
                for (int i = 0; i < refs.length(); i++) {
                    JSONObject r = refs.optJSONObject(i);
                    if (r == null) continue;
                    String st = r.optString("station", "").trim();
                    if (st.isEmpty()) st = "Unknown";
                    double[] agg = stMap.get(st);
                    if (agg == null) { agg = new double[5]; stMap.put(st, agg); }
                    agg[0] += 1;
                    agg[1] += r.optDouble("liters", 0.0);
                    agg[2] += r.optDouble("totalCost", 0.0);
                    double l100 = r.optDouble("calcL100", 0.0);
                    if (l100 > 0) { agg[3] += l100; agg[4] += 1; }
                }
            }
            JSONArray stArr = new JSONArray();
            for (java.util.Map.Entry<String, double[]> e : stMap.entrySet()) {
                double[] a = e.getValue();
                JSONObject o = new JSONObject();
                o.put("station", e.getKey());
                o.put("fills", (int) a[0]);
                o.put("liters", a[1]);
                o.put("cost", a[2]);
                o.put("avgPricePerL", a[1] > 0 ? a[2] / a[1] : 0.0);
                o.put("avgL100", a[4] > 0 ? a[3] / a[4] : 0.0);
                stArr.put(o);
            }
            JSONObject tagMap = new JSONObject();
            if (trips != null) {
                for (int i = 0; i < trips.length(); i++) {
                    JSONObject t = trips.optJSONObject(i);
                    if (t == null) continue;
                    String tag = t.optString("tag", "").trim();
                    if (tag.isEmpty()) continue;
                    JSONObject cur = tagMap.optJSONObject(tag);
                    if (cur == null) cur = new JSONObject();
                    cur.put("trips", cur.optInt("trips", 0) + 1);
                    cur.put("km", cur.optDouble("km", 0.0) + t.optDouble("distanceKm", 0.0));
                    cur.put("liters", cur.optDouble("liters", 0.0) + t.optDouble("fuelLiters", 0.0));
                    tagMap.put(tag, cur);
                }
            }
            JSONObject out = new JSONObject();
            out.put("stations", stArr);
            out.put("tags", tagMap);
            return out;
        } catch (Throwable ignored) {}
        return null;
    }

    private String buildReimburseCsvFromCloud(String filterTag) {
        try {
            JSONArray trips = FirebaseCloudClient.listUserCollectionStrict(this, "trips", 5000);
            if (trips == null) trips = cacheDb.getCachedTrips();
            if (trips == null || trips.length() == 0) return "";
            StringBuilder sb = new StringBuilder("ID,Date,Tag,DistanceKm,DurationSec,FuelLiters,AvgKmh,MaxKmh,Score,StartOdo,EndOdo\n");
            SimpleDateFormat iso = new SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US);
            for (int i = 0; i < trips.length(); i++) {
                JSONObject t = trips.optJSONObject(i);
                if (t == null) continue;
                String tag = t.optString("tag", "");
                if (!TextUtils.isEmpty(filterTag) && !filterTag.equalsIgnoreCase(tag)) continue;
                sb.append(t.optLong("id")).append(",")
                  .append(iso.format(new Date(t.optLong("startMs", 0L)))).append(",")
                  .append(tag.replace(",", " ")).append(",")
                  .append(String.format(Locale.US, "%.2f", t.optDouble("distanceKm", 0.0))).append(",")
                  .append(t.optLong("durationSec", 0L)).append(",")
                  .append(String.format(Locale.US, "%.2f", t.optDouble("fuelLiters", 0.0))).append(",")
                  .append(String.format(Locale.US, "%.1f", t.optDouble("avgSpeed", 0.0))).append(",")
                  .append(String.format(Locale.US, "%.1f", t.optDouble("maxSpeed", 0.0))).append(",")
                  .append(t.optInt("drivingScore", t.optInt("driverScore", 0))).append(",")
                  .append(String.format(Locale.US, "%.1f", t.optDouble("startOdoKm", 0.0))).append(",")
                  .append(String.format(Locale.US, "%.1f", t.optDouble("endOdoKm", 0.0))).append("\n");
            }
            return sb.toString();
        } catch (Throwable ignored) {}
        return "";
    }

    private void exportReimburseCsv() {
        final String[] tags = {"", "Business", "Cross-Border", "Private", "Commute"};
        final String[] labels = {"All Trips", "💼 Business Only", "🛂 Cross-Border Only", "🏠 Private Only", "🚗 Commute Only"};
        new AlertDialog.Builder(this)
                .setTitle("Export Expense & Journey CSV")
                .setItems(labels, new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface d, final int w) {
                        final String host = AssistantApiClient.getEffectiveHost(MainActivity.this);
                        new Thread(new Runnable() {
                            @Override public void run() {
                                String csv = FirebaseCloudClient.isSignedIn(MainActivity.this)
                                        ? buildReimburseCsvFromCloud(tags[w])
                                        : "";
                                if (TextUtils.isEmpty(csv)) {
                                    csv = AssistantApiClient.fetchReimburseCsv(MainActivity.this, host, tags[w]);
                                }
                                final String finalCsv = csv;
                                handler.post(new Runnable() {
                                    @Override public void run() {
                                        if (TextUtils.isEmpty(finalCsv)) {
                                            Toast.makeText(MainActivity.this, "No trips found to export", Toast.LENGTH_SHORT).show();
                                            return;
                                        }
                                        shareTextFile("PassatB7_Trips_" + (tags[w].isEmpty() ? "All" : tags[w]) + ".csv", finalCsv);
                                    }
                                });
                            }
                        }).start();
                    }
                })
                .setNegativeButton("Cancel", null)
                .show();
    }
}
