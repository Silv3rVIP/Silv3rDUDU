package com.passatb7.headunit.ui;

import android.app.AlertDialog;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.text.InputFilter;
import android.text.InputType;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import com.passatb7.headunit.AssistantHttpServer;
import com.passatb7.headunit.CarTelemetry;
import com.passatb7.headunit.FirebaseCloudClient;
import com.passatb7.headunit.GitHubUpdater;
import com.passatb7.headunit.HeadunitMasterService;
import com.passatb7.headunit.IgnitionLockOverlayController;
import com.passatb7.headunit.ObdMonitor;
import com.passatb7.headunit.OemOverlayState;
import com.passatb7.headunit.OemVehiclePopupController;
import com.passatb7.headunit.RemoteRelayClient;
import com.passatb7.headunit.SmartDockOverlayController;
import com.passatb7.headunit.TripDatabase;
import com.passatb7.headunit.UiKit;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Unified Settings & System Configuration Drawer (Replaces scattered Settings/Logs + Phone->Setup).
 *  1. Vehicle & Fuel Calibration
 *  2. Overlays, Voice & Protection (HUD, TTS, Curb Cam, Notif Bubbles, Valet, Park Guard)
 *  3. Hardware, Cloud & Phone Sync (OBD2 Adapter, Firebase Cloud, 4G Relay, BT Sync, Permissions)
 *  4. System Updates, Wi-Fi Debug & Event Activity Log
 */
public final class SettingsDrawerView extends LinearLayout {
    public interface Listener {
        void onClose();
        void onOpenObdPicker();
        void onOpenCloudDialog();
        void onOpenRelayDialog();
        void onOpenOtaDialog();
    }

    private final Listener listener;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final ExecutorService bgExec = Executors.newSingleThreadExecutor();
    private final SimpleDateFormat logFmt = new SimpleDateFormat("MM-dd HH:mm:ss", Locale.getDefault());

    private final TextView tvSysSummary;
    private final TextView tvLogsText;
    private final Button btnHud, btnTts, btnCurb, btnBubbles, btnSuppress, btnValet, btnSentry, btnGala;
    private final Button btnDock, btnDockStyle, btnOemPopups, btnIgnLock;
    private final Button btnNavMix;
    private final TextView tvCalibSummary;

    private HeadunitMasterService service;
    private boolean logsExpanded = false;

    private void runBgSafe(Runnable r) {
        if (r == null || bgExec.isShutdown()) return;
        try { bgExec.execute(r); } catch (Throwable ignored) {}
    }

    public void shutdown() {
        bgExec.shutdownNow();
        ui.removeCallbacksAndMessages(null);
    }

    public SettingsDrawerView(Context ctx, final Listener listener) {
        super(ctx);
        this.listener = listener;
        setOrientation(VERTICAL);
        setPadding(UiKit.dp(ctx, 14), UiKit.dp(ctx, 12), UiKit.dp(ctx, 14), UiKit.dp(ctx, 12));
        setBackground(UiKit.roundRect(ctx, UiKit.BG_PANEL, 16f, UiKit.BORDER_SUBTLE, 1f));

        LinearLayout hdr = new LinearLayout(ctx);
        hdr.setOrientation(HORIZONTAL);
        hdr.setGravity(Gravity.CENTER_VERTICAL);
        TextView title = new TextView(ctx);
        title.setText("System Settings, Overlays & Diagnostics");
        title.setTextColor(UiKit.TEXT_PRIMARY);
        title.setTextSize(17);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        hdr.addView(title, new LayoutParams(0, -2, 1f));

        Button btnClose = UiKit.makeBtn(ctx, "✕ Back to App", UiKit.ACCENT_BLUE, UiKit.ACCENT_CYAN);
        btnClose.setOnClickListener(new OnClickListener() {
            @Override public void onClick(View v) { if (listener != null) listener.onClose(); }
        });
        hdr.addView(btnClose, new LayoutParams(-2, UiKit.dp(ctx, 42)));
        addView(hdr);

        ScrollView sv = new ScrollView(ctx);
        LinearLayout body = new LinearLayout(ctx);
        body.setOrientation(VERTICAL);
        body.setPadding(0, UiKit.dp(ctx, 10), 0, UiKit.dp(ctx, 10));
        sv.addView(body, new LayoutParams(-1, -2));
        LayoutParams svLp = new LayoutParams(-1, 0, 1f);
        svLp.topMargin = UiKit.dp(ctx, 8);
        addView(sv, svLp);

        // 1. Hardware & Connectivity Summary
        tvSysSummary = new TextView(ctx);
        tvSysSummary.setTextColor(UiKit.TEXT_SECONDARY);
        tvSysSummary.setTextSize(13);
        tvSysSummary.setPadding(UiKit.dp(ctx, 12), UiKit.dp(ctx, 10), UiKit.dp(ctx, 12), UiKit.dp(ctx, 10));
        tvSysSummary.setBackground(UiKit.roundRect(ctx, UiKit.BG_CARD, 12f, UiKit.BORDER_SUBTLE, 1f));
        body.addView(tvSysSummary);

        // 2. Overlays, Voice & Protection
        addSection(body, "AUTOMATION, OVERLAYS & SECURITY");
        LinearLayout rowA = makeBtnRow(ctx);
        btnHud = addRowBtn(rowA, "Floating HUD: OFF", false, new OnClickListener() {
            @Override public void onClick(View v) {
                if (service != null) { service.toggleHud(); refresh(service); }
            }
        });
        btnTts = addRowBtn(rowA, "Voice Alerts: ON", true, new OnClickListener() {
            @Override public void onClick(View v) {
                if (service != null) { service.toggleTts(); refresh(service); }
            }
        });
        btnCurb = addRowBtn(rowA, "Auto Curb Cam: OFF", true, new OnClickListener() {
            @Override public void onClick(View v) {
                if (service != null) { service.toggleCurbCam(); refresh(service); }
            }
        });
        btnBubbles = addRowBtn(rowA, "Notif Bubbles: ON", true, new OnClickListener() {
            @Override public void onClick(View v) {
                if (service != null && service.getNotifBubbles() != null) {
                    service.getNotifBubbles().setEnabled(!service.getNotifBubbles().isEnabled());
                    refresh(service);
                }
            }
        });
        body.addView(rowA);

        LinearLayout rowB = makeBtnRow(ctx);
        btnValet = addRowBtn(rowB, "Valet Mode: OFF", false, new OnClickListener() {
            @Override public void onClick(View v) {
                if (service != null && service.getTripDb() != null) {
                    boolean next = !HeadunitMasterService.TELEMETRY.valetActive;
                    service.getTripDb().setValetMode(next, HeadunitMasterService.TELEMETRY);
                    refresh(service);
                }
            }
        });
        btnSentry = addRowBtn(rowB, "Park Guard: OFF", true, new OnClickListener() {
            @Override public void onClick(View v) {
                if (service != null && service.getRemoteRelay() != null) {
                    RemoteRelayClient rc = service.getRemoteRelay();
                    rc.setSentryLoop(!rc.isSentryLoopActive(), 15);
                    refresh(service);
                }
            }
        });
        btnSuppress = addRowBtn(rowB, "Hide Stock Popup: ON", true, new OnClickListener() {
            @Override public void onClick(View v) {
                if (service != null) {
                    service.getStore().setSuppressStockPopup(!service.getStore().isSuppressStockPopup());
                    refresh(service);
                }
            }
        });
        btnGala = addRowBtn(rowB, "GALA Speed Vol: ON", true, new OnClickListener() {
            @Override public void onClick(View v) {
                HeadunitMasterService.TELEMETRY.galaEnabled = !HeadunitMasterService.TELEMETRY.galaEnabled;
                if (service != null) service.saveCarConfig();
                refresh(service);
            }
        });
        body.addView(rowB);

        LinearLayout rowOem = makeBtnRow(ctx);
        btnDock = addRowBtn(rowOem, "Silv3rDrive: ON", false, new OnClickListener() {
            @Override public void onClick(View v) {
                if (service != null) {
                    boolean on = service.toggleSmartDock();
                    Toast.makeText(getContext(), on ? "Silv3rDrive Bar ON (visible outside app)" : "Silv3rDrive Bar OFF", Toast.LENGTH_SHORT).show();
                    refresh(service);
                }
            }
        });
        btnDockStyle = addRowBtn(rowOem, "Bar Style", true, new OnClickListener() {
            @Override public void onClick(View v) { showDockStyleDialog(); }
        });
        btnOemPopups = addRowBtn(rowOem, "OEM Popups: OFF", true, new OnClickListener() {
            @Override public void onClick(View v) {
                if (service != null) {
                    boolean on = service.toggleOemPopups();
                    if (on) {
                        Toast.makeText(getContext(),
                                "OEM Car Popups ON — tip: disable stock AC/Door popups in NWD Car Settings to avoid duplicates",
                                Toast.LENGTH_LONG).show();
                    }
                    refresh(service);
                }
            }
        });
        btnIgnLock = addRowBtn(rowOem, "Ignition PIN: OFF", true, new OnClickListener() {
            @Override public void onClick(View v) { showIgnitionLockDialog(); }
        });
        body.addView(rowOem);

        // 2b. Audio, Persistent Navigation Volume Mix & ViPER4Android / DSP Quick Controls
        addSection(body, "AUDIO, NAV VOLUME MIX & VIPER4ANDROID");
        LinearLayout rowAudio = makeBtnRow(ctx);
        btnNavMix = addRowBtn(rowAudio, "Nav Mix: 8", false, new OnClickListener() {
            @Override public void onClick(View v) { showNavMixDialog(); }
        });
        addRowBtn(rowAudio, "ViPER4Android + Presets", true, new OnClickListener() {
            @Override public void onClick(View v) { syncPresetsAndOpenViper(); }
        });
        addRowBtn(rowAudio, "Open AudioSet DSP", true, new OnClickListener() {
            @Override public void onClick(View v) { launchExternalApp("com.nwd.audioset", "AudioSet DSP"); }
        });
        body.addView(rowAudio);

        // 3. Hardware, Cloud & Phone Sync
        addSection(body, "HARDWARE, CLOUD & PHONE SETUP");
        LinearLayout rowC = makeBtnRow(ctx);
        addRowBtn(rowC, "OBD2 Adapter", false, new OnClickListener() {
            @Override public void onClick(View v) { if (listener != null) listener.onOpenObdPicker(); }
        });
        addRowBtn(rowC, "Cloud Backup", true, new OnClickListener() {
            @Override public void onClick(View v) { if (listener != null) listener.onOpenCloudDialog(); }
        });
        addRowBtn(rowC, "4G Pairing Key", true, new OnClickListener() {
            @Override public void onClick(View v) { if (listener != null) listener.onOpenRelayDialog(); }
        });
        addRowBtn(rowC, "Sync Contacts", true, new OnClickListener() {
            @Override public void onClick(View v) {
                if (service != null) {
                    service.syncContacts();
                    Toast.makeText(getContext(), "Syncing Bluetooth phonebook...", Toast.LENGTH_SHORT).show();
                }
            }
        });
        body.addView(rowC);

        LinearLayout rowD = makeBtnRow(ctx);
        addRowBtn(rowD, "Overlay / Notif Permissions", false, new OnClickListener() {
            @Override public void onClick(View v) {
                if (!Settings.canDrawOverlays(getContext())) {
                    getContext().startActivity(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                            Uri.parse("package:" + getContext().getPackageName())).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
                } else {
                    getContext().startActivity(new Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
                }
            }
        });
        addRowBtn(rowD, "Preview Call & Msg Popups", true, new OnClickListener() {
            @Override public void onClick(View v) {
                if (service != null) {
                    service.previewMessengerIncomingCall();
                    service.previewNotificationBubble();
                }
            }
        });
        addRowBtn(rowD, "Unmute All Notif Apps", true, new OnClickListener() {
            @Override public void onClick(View v) {
                if (service != null && service.getNotifBubbles() != null) {
                    service.getNotifBubbles().clearMutedPackages();
                    Toast.makeText(getContext(), "All notification apps unmuted", Toast.LENGTH_SHORT).show();
                }
            }
        });
        addRowBtn(rowD, "Test Voice Alert", true, new OnClickListener() {
            @Override public void onClick(View v) {
                if (service != null) {
                    String st = service.testVoiceAlert();
                    Toast.makeText(getContext(), "Voice Test: " + st, Toast.LENGTH_LONG).show();
                    refresh(service);
                }
            }
        });
        body.addView(rowD);

        // 4. Vehicle & Fuel Calibration
        addSection(body, "VEHICLE & FUEL CALIBRATION");
        LinearLayout calibCard = UiKit.makeCard(ctx, UiKit.BG_CARD, UiKit.BORDER_SUBTLE, 10);
        tvCalibSummary = new TextView(ctx);
        tvCalibSummary.setTextColor(UiKit.TEXT_PRIMARY);
        tvCalibSummary.setTextSize(13);
        calibCard.addView(tvCalibSummary);
        Button btnCalib = UiKit.makeBtn(ctx, "Edit Calibration & Speed Limit", UiKit.BG_CARD_ALT, UiKit.BORDER_SUBTLE);
        btnCalib.setOnClickListener(new OnClickListener() {
            @Override public void onClick(View v) { showCalibrationDialog(); }
        });
        LayoutParams clp = new LayoutParams(-2, UiKit.dp(ctx, 42));
        clp.topMargin = UiKit.dp(ctx, 8);
        calibCard.addView(btnCalib, clp);
        body.addView(calibCard);

        // 5. System, OTA & Activity Log
        addSection(body, "SYSTEM UPDATES, DEBUG & ACTIVITY LOG");
        LinearLayout rowE = makeBtnRow(ctx);
        addRowBtn(rowE, "OTA Updates & Reboot", false, new OnClickListener() {
            @Override public void onClick(View v) { if (listener != null) listener.onOpenOtaDialog(); }
        });
        addRowBtn(rowE, "Enable Wi-Fi ADB :5555", true, new OnClickListener() {
            @Override public void onClick(View v) {
                Toast.makeText(getContext(), "Starting Wi-Fi ADB...", Toast.LENGTH_SHORT).show();
                runBgSafe(new Runnable() {
                    @Override public void run() {
                        final JSONObject r = GitHubUpdater.enableWifiAdb();
                        ui.post(new Runnable() {
                            @Override public void run() {
                                boolean ok = r != null && r.optBoolean("ok");
                                String[] ips = AssistantHttpServer.resolveIps();
                                Toast.makeText(getContext(),
                                        ok ? ("Wi-Fi ADB ready at " + ips[0] + ":5555") : "Wi-Fi ADB failed (root needed)",
                                        Toast.LENGTH_LONG).show();
                                refresh(service);
                            }
                        });
                    }
                });
            }
        });
        final Button btnToggleLogs = addRowBtn(rowE, "Show Event Log", true, null);
        Button btnClrLogs = addRowBtn(rowE, "Clear Logs", true, new OnClickListener() {
            @Override public void onClick(View v) {
                if (service != null && service.getTripDb() != null) service.getTripDb().clearLogs();
                refresh(service);
            }
        });
        body.addView(rowE);

        tvLogsText = new TextView(ctx);
        tvLogsText.setTextColor(0xFFCBD5E1);
        tvLogsText.setTextSize(12);
        tvLogsText.setTypeface(Typeface.MONOSPACE);
        tvLogsText.setPadding(UiKit.dp(ctx, 10), UiKit.dp(ctx, 10), UiKit.dp(ctx, 10), UiKit.dp(ctx, 10));
        tvLogsText.setBackground(UiKit.roundRect(ctx, 0xFF0A0F17, 10f, UiKit.BORDER_SUBTLE, 1f));
        tvLogsText.setVisibility(GONE);
        LayoutParams ltp = new LayoutParams(-1, -2);
        ltp.topMargin = UiKit.dp(ctx, 8);
        body.addView(tvLogsText, ltp);

        btnToggleLogs.setOnClickListener(new OnClickListener() {
            @Override public void onClick(View v) {
                logsExpanded = !logsExpanded;
                btnToggleLogs.setText(logsExpanded ? "Hide Event Log" : "Show Event Log");
                tvLogsText.setVisibility(logsExpanded ? VISIBLE : GONE);
                if (logsExpanded) refresh(service);
            }
        });
    }

    public void refresh(HeadunitMasterService svc) {
        this.service = svc;
        Context c = getContext();
        CarTelemetry t = HeadunitMasterService.TELEMETRY;
        String[] ips = AssistantHttpServer.resolveIps();
        String fb = FirebaseCloudClient.isSignedIn(c)
                ? ("Signed in (" + FirebaseCloudClient.getEmail(c) + " · " + FirebaseCloudClient.sLastCloudStatus + ")")
                : "Not signed in";
        String obdMac = ObdMonitor.getSavedMac(c);
        String obdStr = TextUtils.isEmpty(obdMac) ? t.obdStatus : (t.obdStatus + " (" + obdMac + ")");
        String ttsSt = (svc != null && svc.getTtsAnnouncer() != null) ? svc.getTtsAnnouncer().getDiagStatus() : "--";
        tvSysSummary.setText(
                "Software: v" + GitHubUpdater.getInstalledVersionName(c) + "  ·  Cloud: " + fb + "\n"
                + "OBD2: " + obdStr + "  ·  4G Relay: " + t.remoteRelayStatus + "\n"
                + "GPS: " + HeadunitMasterService.sLastGpsStatus + "  ·  TTS: " + ttsSt + "  ·  IP: " + ips[0]);

        tvCalibSummary.setText(String.format(Locale.US,
                "Engine: %.1fL %s  ·  Tank: %.0fL (Offset %+.1f%%)  ·  Fuel Cal: %.2fx\nDefault Fuel Price: %.2f %s (%s)  ·  Speed Limit Alert: %s",
                t.engineDisplacementL, t.isDiesel ? "Diesel" : "Petrol",
                t.tankCapacityL, t.tankCalOffsetPct, t.fuelCalFactor,
                t.defaultFuelPrice, t.currencySymbol, t.currencyCode,
                t.speedLimitWarnKmh >= 30 ? (t.speedLimitWarnKmh + " km/h") : "OFF"));

        btnHud.setText("Floating HUD: " + (t.hudEnabled ? "ON" : "OFF"));
        btnTts.setText("Voice Alerts: " + (t.ttsEnabled ? "ON" : "OFF"));
        btnCurb.setText("Auto Curb Cam: " + (t.curbCamEnabled ? "ON" : "OFF"));
        btnValet.setText("Valet Mode: " + (t.valetActive ? ("ON (" + t.valetAlerts + ")") : "OFF"));
        btnGala.setText("GALA Speed Vol: " + (t.galaEnabled ? "ON" : "OFF"));
        if (svc != null) {
            if (svc.getNotifBubbles() != null) {
                btnBubbles.setText("Notif Bubbles: " + (svc.getNotifBubbles().isEnabled() ? "ON" : "OFF"));
            }
            if (svc.getRemoteRelay() != null) {
                btnSentry.setText("Park Guard: " + (svc.getRemoteRelay().isSentryLoopActive() ? "ON" : "OFF"));
            }
            btnSuppress.setText("Hide Stock Popup: " + (svc.getStore().isSuppressStockPopup() ? "ON" : "OFF"));
        }
        boolean dockOn = SmartDockOverlayController.isEnabled(c);
        btnDock.setText("Silv3rDrive: " + (dockOn ? "ON" : "OFF"));
        String posTxt = SmartDockOverlayController.getPosition(c) == SmartDockOverlayController.POS_LEFT ? "Left" : "Bottom";
        String szTxt = SmartDockOverlayController.getSizePreset(c) == SmartDockOverlayController.SIZE_COMPACT ? "Compact" : "Std";
        btnDockStyle.setText("Bar: " + posTxt + " · " + szTxt);
        btnOemPopups.setText("OEM Popups: " + (OemVehiclePopupController.isEnabled(c) ? "ON" : "OFF"));
        btnIgnLock.setText("Ignition PIN: " + (IgnitionLockOverlayController.isArmed(c) ? "ARMED" : "OFF"));
        int navMix = GitHubUpdater.readNavMixLevel(c);
        btnNavMix.setText("Nav Mix: " + (navMix < 0 ? "OFF" : String.valueOf(navMix)));

        if (logsExpanded && svc != null && svc.getTripDb() != null) {
            final TripDatabase db = svc.getTripDb();
            runBgSafe(new Runnable() {
                @Override public void run() {
                    JSONArray arr = db.listEventLogsJson(160, 0L);
                    final StringBuilder sb = new StringBuilder();
                    for (int i = 0; i < arr.length(); i++) {
                        JSONObject o = arr.optJSONObject(i);
                        if (o == null) continue;
                        sb.append(String.format(Locale.US, "%s [%s/%s] %s\n",
                                logFmt.format(new Date(o.optLong("ts"))),
                                o.optString("level"), o.optString("tag"), o.optString("msg")));
                    }
                    if (arr.length() == 0) sb.append("No event logs recorded yet.");
                    ui.post(new Runnable() {
                        @Override public void run() { tvLogsText.setText(sb.toString()); }
                    });
                }
            });
        }
    }

    private void showNavMixDialog() {
        final Context c = getContext();
        final int cur = GitHubUpdater.readNavMixLevel(c);
        final int[] vals = {8, 9, 10, 7, 6, 5, -1};
        String[] opts = new String[] {
                "Level 8 — Recommended (Clear Nav + Music)",
                "Level 9 — Loud Music Under Nav",
                "Level 10 — Full Music Volume (No Ducking)",
                "Level 7 — Moderate Ducking",
                "Level 6 — Stronger Ducking",
                "Level 5 — Stock NWD Factory Default",
                "Disable Auto-Lock (OFF — Keep Manual Slider)"
        };
        for (int i = 0; i < vals.length; i++) {
            if (vals[i] == cur) opts[i] = "✓ " + opts[i];
        }
        new AlertDialog.Builder(c)
                .setTitle("Navigation Volume Mixing (Boot Persistent)")
                .setItems(opts, new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface dialog, final int which) {
                        final int target = vals[which];
                        runBgSafe(new Runnable() {
                            @Override public void run() {
                                final JSONObject res = GitHubUpdater.applyNavMixLevel(c, target);
                                ui.post(new Runnable() {
                                    @Override public void run() {
                                        boolean ok = res != null && res.optBoolean("ok", false);
                                        String lbl = target < 0 ? "OFF" : String.valueOf(target);
                                        Toast.makeText(c,
                                                ok ? ("Navigation volume mix locked to " + lbl + " across reboots")
                                                   : ("Saved Nav Mix " + lbl + " (root needed to persist /data/adb/pb7_nav_mix)"),
                                                Toast.LENGTH_SHORT).show();
                                        refresh(service);
                                    }
                                });
                            }
                        });
                    }
                })
                .setNegativeButton("Close", null)
                .show();
    }

    private void syncPresetsAndOpenViper() {
        final Context c = getContext();
        runBgSafe(new Runnable() {
            @Override public void run() {
                final JSONObject res = GitHubUpdater.syncViperPresetsToSdcard();
                ui.post(new Runnable() {
                    @Override public void run() {
                        int n = res != null ? res.optInt("copied", 0) : 0;
                        Toast.makeText(c,
                                n > 0 ? ("Synced " + n + " presets to Downloads/ViPER4Android (K4811_Direct & Direct_Warm)")
                                      : "Opening ViPER4Android (presets in Downloads/ViPER4Android)",
                                Toast.LENGTH_LONG).show();
                        launchExternalApp("com.llsl.viper4android", "ViPER4Android");
                    }
                });
            }
        });
    }

    private void launchExternalApp(String pkg, String label) {
        try {
            Intent launch = getContext().getPackageManager().getLaunchIntentForPackage(pkg);
            if (launch != null) {
                launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                getContext().startActivity(launch);
            } else {
                Toast.makeText(getContext(), label + " is not installed (" + pkg + ")", Toast.LENGTH_SHORT).show();
            }
        } catch (Throwable t) {
            Toast.makeText(getContext(), "Cannot open " + label + ": " + t.getMessage(), Toast.LENGTH_SHORT).show();
        }
    }

    private void showDockStyleDialog() {
        final Context c = getContext();
        final int pos = SmartDockOverlayController.getPosition(c);
        final int sz = SmartDockOverlayController.getSizePreset(c);
        final boolean locked = SmartDockOverlayController.isEditLocked(c);
        String[] opts = new String[] {
                "Position: Bottom (Horizontal)",
                "Position: Left Edge (Vertical)",
                "Size: Standard (58 dp)",
                "Size: Compact (48 dp)",
                locked ? "Unlock App Slot Long-Press Editing" : "Lock App Slot Long-Press Editing",
                "Reset Default App Slots"
        };
        new AlertDialog.Builder(c)
                .setTitle("Silv3rDrive Bar Style")
                .setItems(opts, new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface dialog, int which) {
                        SmartDockOverlayController dock = service != null ? service.getSmartDock() : null;
                        if (which == 0) {
                            if (dock != null) dock.applyStyle(SmartDockOverlayController.POS_BOTTOM, sz);
                            else SmartDockOverlayController.setPosition(c, SmartDockOverlayController.POS_BOTTOM);
                        } else if (which == 1) {
                            if (dock != null) dock.applyStyle(SmartDockOverlayController.POS_LEFT, sz);
                            else SmartDockOverlayController.setPosition(c, SmartDockOverlayController.POS_LEFT);
                        } else if (which == 2) {
                            if (dock != null) dock.applyStyle(pos, SmartDockOverlayController.SIZE_STANDARD);
                            else SmartDockOverlayController.setSizePreset(c, SmartDockOverlayController.SIZE_STANDARD);
                        } else if (which == 3) {
                            if (dock != null) dock.applyStyle(pos, SmartDockOverlayController.SIZE_COMPACT);
                            else SmartDockOverlayController.setSizePreset(c, SmartDockOverlayController.SIZE_COMPACT);
                        } else if (which == 4) {
                            SmartDockOverlayController.setEditLocked(c, !locked);
                        } else if (which == 5) {
                            SmartDockOverlayController.resetDefaultSlots(c);
                            if (dock != null) dock.applyStyle(pos, sz);
                        }
                        refresh(service);
                    }
                })
                .setNegativeButton("Close", null)
                .show();
    }

    private void showIgnitionLockDialog() {
        final Context c = getContext();
        final boolean hasPin = IgnitionLockOverlayController.hasPin(c);
        final boolean armed = IgnitionLockOverlayController.isArmed(c);
        String[] opts = hasPin
                ? new String[] {
                        armed ? "Disarm Ignition PIN Lock" : "Arm Ignition PIN Lock (locks after >60s sleep)",
                        "Change 4-Digit PIN",
                        "Test Lock Screen Now (Preview)",
                        "Clear PIN & Disable Lock"
                }
                : new String[] {
                        "Set 4-Digit PIN & Enable Lock"
                };
        new AlertDialog.Builder(c)
                .setTitle("Ignition Sleep PIN Lock")
                .setItems(opts, new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface dialog, int which) {
                        if (!hasPin || which == 1) {
                            promptSetPin(!hasPin);
                        } else if (which == 0) {
                            IgnitionLockOverlayController.setArmed(c, !armed);
                            refresh(service);
                        } else if (which == 2) {
                            if (service != null && service.getIgnitionLock() != null) {
                                service.getIgnitionLock().showPreview();
                            }
                        } else if (which == 3) {
                            IgnitionLockOverlayController.clearPinAndDisable(c);
                            if (service != null) service.unlockIgnitionPin();
                            refresh(service);
                        }
                    }
                })
                .setNegativeButton("Close", null)
                .show();
    }

    private void promptSetPin(final boolean armAfter) {
        final Context c = getContext();
        final EditText et = new EditText(c);
        et.setHint("4-digit PIN (e.g. 1234)");
        et.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_VARIATION_PASSWORD);
        et.setFilters(new InputFilter[] { new InputFilter.LengthFilter(4) });
        et.setSingleLine(true);
        new AlertDialog.Builder(c)
                .setTitle("Set Ignition 4-Digit PIN")
                .setMessage("Remote recovery: POST /api/unlock_pin or ADB broadcast ACTION_UNLOCK_PIN.")
                .setView(et)
                .setPositiveButton("Save PIN", new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface dialog, int which) {
                        String pin = et.getText().toString().trim();
                        if (!OemOverlayState.isValidPin(pin)) {
                            Toast.makeText(c, "PIN must be exactly 4 digits (0-9)", Toast.LENGTH_SHORT).show();
                            return;
                        }
                        if (IgnitionLockOverlayController.setPin(c, pin)) {
                            if (armAfter) IgnitionLockOverlayController.setArmed(c, true);
                            Toast.makeText(c, armAfter ? "Ignition PIN saved & armed" : "Ignition PIN updated", Toast.LENGTH_SHORT).show();
                            refresh(service);
                        }
                    }
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void showCalibrationDialog() {
        Context c = getContext();
        final CarTelemetry t = HeadunitMasterService.TELEMETRY;
        LinearLayout box = new LinearLayout(c);
        box.setOrientation(VERTICAL);
        box.setPadding(UiKit.dp(c, 18), UiKit.dp(c, 10), UiKit.dp(c, 18), UiKit.dp(c, 10));

        final EditText etPrice = addField(box, "Default Fuel Price", String.format(Locale.US, "%.2f", t.defaultFuelPrice));
        final EditText etCur = addField(box, "Currency (BAM, EUR, USD, GBP)", t.currencyCode);
        etCur.setInputType(InputType.TYPE_CLASS_TEXT);
        final EditText etTank = addField(box, "Tank Capacity (L)", String.format(Locale.US, "%.0f", t.tankCapacityL));
        final EditText etOff = addField(box, "Tank Calibration Offset (%)", String.format(Locale.US, "%.1f", t.tankCalOffsetPct));
        final EditText etCal = addField(box, "Fuel Consumption Factor (0.6–1.5)", String.format(Locale.US, "%.2f", t.fuelCalFactor));
        final EditText etLim = addField(box, "Speed Limit Warning (km/h, 0=Off)", String.valueOf(t.speedLimitWarnKmh));
        final CheckBox cbDiesel = new CheckBox(c);
        cbDiesel.setText("Diesel Engine (TDI)");
        cbDiesel.setChecked(t.isDiesel);
        box.addView(cbDiesel);

        ScrollView sv = new ScrollView(c);
        sv.addView(box);
        new AlertDialog.Builder(c)
                .setTitle("Vehicle & Fuel Calibration")
                .setView(sv)
                .setPositiveButton("Save", new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface d, int w) {
                        t.defaultFuelPrice = parseF(etPrice.getText().toString(), t.defaultFuelPrice);
                        String up = etCur.getText().toString().trim().toUpperCase(Locale.US);
                        if (!up.isEmpty()) {
                            t.currencyCode = up;
                            if ("BAM".equals(up) || "KM".equals(up)) { t.currencyCode = "BAM"; t.currencySymbol = "KM"; }
                            else if ("EUR".equals(up)) t.currencySymbol = "€";
                            else if ("USD".equals(up)) t.currencySymbol = "$";
                            else if ("GBP".equals(up)) t.currencySymbol = "£";
                            else t.currencySymbol = up;
                        }
                        t.tankCapacityL = Math.max(20f, Math.min(120f, parseF(etTank.getText().toString(), t.tankCapacityL)));
                        t.tankCalOffsetPct = Math.max(-25f, Math.min(25f, parseF(etOff.getText().toString(), t.tankCalOffsetPct)));
                        t.fuelCalFactor = Math.max(0.6f, Math.min(1.5f, parseF(etCal.getText().toString(), t.fuelCalFactor)));
                        t.speedLimitWarnKmh = Math.max(0, Math.round(parseF(etLim.getText().toString(), t.speedLimitWarnKmh)));
                        t.isDiesel = cbDiesel.isChecked();
                        if (service != null) service.saveCarConfig();
                        refresh(service);
                    }
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private EditText addField(LinearLayout parent, String hint, String val) {
        EditText et = new EditText(parent.getContext());
        et.setHint(hint);
        et.setText(val);
        et.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL | InputType.TYPE_NUMBER_FLAG_SIGNED);
        et.setSingleLine(true);
        parent.addView(et);
        return et;
    }

    private static float parseF(String s, float def) {
        try { return TextUtils.isEmpty(s) ? def : Float.parseFloat(s.trim().replace(',', '.')); }
        catch (Throwable ignored) { return def; }
    }

    private void addSection(LinearLayout body, String title) {
        TextView tv = UiKit.makeSectionHeader(getContext(), title, UiKit.ACCENT_CYAN);
        LayoutParams lp = new LayoutParams(-1, -2);
        lp.topMargin = UiKit.dp(getContext(), 12);
        lp.bottomMargin = UiKit.dp(getContext(), 6);
        body.addView(tv, lp);
    }

    private LinearLayout makeBtnRow(Context ctx) {
        LinearLayout row = new LinearLayout(ctx);
        row.setOrientation(HORIZONTAL);
        LayoutParams lp = new LayoutParams(-1, UiKit.dp(ctx, 46));
        lp.bottomMargin = UiKit.dp(ctx, 8);
        row.setLayoutParams(lp);
        return row;
    }

    private Button addRowBtn(LinearLayout row, String text, boolean leftMargin, OnClickListener click) {
        Button b = UiKit.makeBtn(getContext(), text, UiKit.BG_CARD, UiKit.BORDER_SUBTLE);
        if (click != null) b.setOnClickListener(click);
        LayoutParams lp = new LayoutParams(0, -1, 1f);
        if (leftMargin) lp.leftMargin = UiKit.dp(getContext(), 8);
        row.addView(b, lp);
        return b;
    }
}
