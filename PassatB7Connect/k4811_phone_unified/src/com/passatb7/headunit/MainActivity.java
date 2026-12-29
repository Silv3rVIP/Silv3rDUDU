package com.passatb7.headunit;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.le.BluetoothLeScanner;
import android.bluetooth.le.ScanCallback;
import android.bluetooth.le.ScanResult;
import android.bluetooth.le.ScanSettings;
import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.ServiceConnection;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.text.InputType;
import android.text.TextUtils;
import android.view.View;
import android.view.ViewGroup;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;
import android.widget.Toast;
import com.passatb7.headunit.ui.DriveDashboardView;
import com.passatb7.headunit.ui.GarageHubView;
import com.passatb7.headunit.ui.HealthDiagnosticsView;
import com.passatb7.headunit.ui.PhoneDialerView;
import com.passatb7.headunit.ui.SettingsDrawerView;
import com.passatb7.headunit.ui.TopStatusRailView;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.json.JSONObject;

/**
 * Unified Passat B7 Headunit Shell:
 *  - Primary Glanceable Screen: Drive (Default)
 *  - Secondary Views: Phone | Health | Garage + Slide-Over Settings Drawer
 *  - Persistent HeadunitMasterService stays alive in background on exit/Back.
 */
public class MainActivity extends Activity {
    public static final String EXTRA_OPEN_PAGE = "open_page";
    private static final int PAGE_DRIVE = 0;
    private static final int PAGE_PHONE = 1;
    private static final int PAGE_HEALTH = 2;
    private static final int PAGE_GARAGE = 3;

    private HeadunitMasterService service;
    private boolean bound = false;
    private boolean activityResumed = false;
    private int currentPage = PAGE_DRIVE;
    private boolean settingsOpen = false;
    private boolean lastAppliedNightMode = true;
    private int tickStep = 0;

    private final Handler uiHandler = new Handler(Looper.getMainLooper());
    private final ExecutorService bgExec = Executors.newSingleThreadExecutor();
    private final SimpleDateFormat logFmt = new SimpleDateFormat("MM-dd HH:mm:ss", Locale.getDefault());

    private LinearLayout rootLayout;
    private TopStatusRailView topRail;
    private DriveDashboardView driveView;
    private PhoneDialerView phoneView;
    private HealthDiagnosticsView healthView;
    private GarageHubView garageView;
    private SettingsDrawerView settingsView;
    private final Button[] dockBtns = new Button[4];

    private final BroadcastReceiver uiReceiver = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) { refreshActiveUi(); }
    };

    private final Runnable liveTick = new Runnable() {
        @Override public void run() {
            tickStep++;
            applyDayNightBackground();
            if (topRail != null) {
                topRail.update(MainActivity.this, service, HeadunitMasterService.TELEMETRY);
            }
            if (!settingsOpen) {
                if (currentPage == PAGE_DRIVE) {
                    refreshDriveAsync();
                } else if (currentPage == PAGE_HEALTH && (tickStep % 2 == 0) && healthView != null) {
                    healthView.refresh(service);
                }
            }
            uiHandler.postDelayed(this, 500L);
        }
    };

    private final ServiceConnection conn = new ServiceConnection() {
        @Override public void onServiceConnected(ComponentName name, IBinder binder) {
            service = ((HeadunitMasterService.LocalBinder) binder).getService();
            bound = true;
            if (service != null) service.setHostActivityVisible(activityResumed);
            refreshActiveUi();
        }
        @Override public void onServiceDisconnected(ComponentName name) {
            service = null;
            bound = false;
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        startAndBindMaster();
        buildUi();
        applyOpenPageIntent(getIntent());
        requestPermissionsIfNeeded();
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        applyOpenPageIntent(intent);
    }

    private void applyOpenPageIntent(Intent intent) {
        if (intent == null || !intent.hasExtra(EXTRA_OPEN_PAGE)) return;
        int p = intent.getIntExtra(EXTRA_OPEN_PAGE, PAGE_DRIVE);
        if (p >= PAGE_DRIVE && p <= PAGE_GARAGE) {
            toggleSettings(false);
            switchPage(p);
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        activityResumed = true;
        HeadunitMasterService svc = service != null ? service : HeadunitMasterService.sInstance;
        if (svc != null) svc.setHostActivityVisible(true);
    }

    @Override
    protected void onPause() {
        activityResumed = false;
        HeadunitMasterService svc = service != null ? service : HeadunitMasterService.sInstance;
        if (svc != null) svc.setHostActivityVisible(false);
        super.onPause();
    }

    @Override
    protected void onStart() {
        super.onStart();
        registerReceiver(uiReceiver, new IntentFilter(HeadunitMasterService.ACTION_UI_STATE_CHANGED));
        if (!bound) startAndBindMaster();
        uiHandler.removeCallbacks(liveTick);
        uiHandler.postDelayed(liveTick, 350L);
        refreshActiveUi();
    }

    @Override
    protected void onStop() {
        uiHandler.removeCallbacks(liveTick);
        try { unregisterReceiver(uiReceiver); } catch (Throwable ignored) {}
        if (bound) {
            try { unbindService(conn); } catch (Throwable ignored) {}
            bound = false;
        }
        super.onStop();
    }

    @Override
    protected void onDestroy() {
        bgExec.shutdownNow();
        if (garageView != null) garageView.shutdown();
        if (healthView != null) healthView.shutdown();
        if (settingsView != null) settingsView.shutdown();
        super.onDestroy();
    }

    @Override
    public void onBackPressed() {
        if (settingsOpen) {
            toggleSettings(false);
            return;
        }
        if (currentPage != PAGE_DRIVE) {
            switchPage(PAGE_DRIVE);
            return;
        }
        moveTaskToBack(true);
    }

    private void startAndBindMaster() {
        Intent svc = new Intent(this, HeadunitMasterService.class);
        if (Build.VERSION.SDK_INT >= 26) startForegroundService(svc);
        else startService(svc);
        bindService(svc, conn, Context.BIND_AUTO_CREATE);
    }

    private void requestPermissionsIfNeeded() {
        List<String> req = new ArrayList<>();
        String[] perms = {
                Manifest.permission.READ_CONTACTS,
                Manifest.permission.ACCESS_FINE_LOCATION,
                Manifest.permission.ACCESS_COARSE_LOCATION
        };
        for (String p : perms) {
            if (checkSelfPermission(p) != PackageManager.PERMISSION_GRANTED) req.add(p);
        }
        if (!req.isEmpty()) requestPermissions(req.toArray(new String[0]), 201);
    }

    private void buildUi() {
        rootLayout = new LinearLayout(this);
        rootLayout.setOrientation(LinearLayout.VERTICAL);
        rootLayout.setBackgroundColor(UiKit.BG_ROOT);
        rootLayout.setPadding(UiKit.dp(this, 12), UiKit.dp(this, 8), UiKit.dp(this, 12), UiKit.dp(this, 8));

        topRail = new TopStatusRailView(this, new TopStatusRailView.Listener() {
            @Override public void onOpenPhone() { toggleSettings(false); switchPage(PAGE_PHONE); }
            @Override public void onOpenObdPicker() { showObdPicker(); }
            @Override public void onOpenSettings() { toggleSettings(!settingsOpen); }
            @Override public void onToggleHud() {
                if (service != null) {
                    boolean on = service.toggleHud();
                    Toast.makeText(MainActivity.this, on ? "Floating HUD on" : "Floating HUD off", Toast.LENGTH_SHORT).show();
                    topRail.update(MainActivity.this, service, HeadunitMasterService.TELEMETRY);
                }
            }
            @Override public void onToggleDock() {
                if (service != null) {
                    boolean on = service.toggleSmartDock();
                    Toast.makeText(MainActivity.this, on ? "Silv3rDrive Bar ON (visible outside app)" : "Silv3rDrive Bar OFF", Toast.LENGTH_SHORT).show();
                    topRail.update(MainActivity.this, service, HeadunitMasterService.TELEMETRY);
                }
            }
            @Override public void onSpeakBrief() {
                if (service != null) {
                    runBgSafe(new Runnable() {
                        @Override public void run() {
                            final HeadunitMasterService svc = service;
                            final String txt = svc != null ? svc.speakVoiceBrief() : "";
                            postUiSafe(new Runnable() {
                                @Override public void run() {
                                    Toast.makeText(MainActivity.this, TextUtils.isEmpty(txt) ? "Voice alerts muted" : txt, Toast.LENGTH_LONG).show();
                                }
                            });
                        }
                    });
                }
            }
        });
        rootLayout.addView(topRail, new LinearLayout.LayoutParams(-1, -2));

        FrameLayout contentStack = new FrameLayout(this);
        LinearLayout.LayoutParams stackLp = new LinearLayout.LayoutParams(-1, 0, 1f);
        stackLp.topMargin = UiKit.dp(this, 8);
        stackLp.bottomMargin = UiKit.dp(this, 8);
        rootLayout.addView(contentStack, stackLp);

        driveView = new DriveDashboardView(this, new DriveDashboardView.Listener() {
            @Override public void onNavigateHealth(int subTab) {
                toggleSettings(false);
                switchPage(PAGE_HEALTH);
                healthView.setSubTab(subTab);
            }
            @Override public void onNavigateGarage(int subTab) {
                toggleSettings(false);
                switchPage(PAGE_GARAGE);
                garageView.setSubTab(subTab);
            }
        });
        phoneView = new PhoneDialerView(this);
        healthView = new HealthDiagnosticsView(this);
        garageView = new GarageHubView(this);
        settingsView = new SettingsDrawerView(this, new SettingsDrawerView.Listener() {
            @Override public void onClose() { toggleSettings(false); }
            @Override public void onOpenObdPicker() { showObdPicker(); }
            @Override public void onOpenCloudDialog() { showHeadunitCloudDialog(); }
            @Override public void onOpenRelayDialog() { showRemoteRelayDialog(); }
            @Override public void onOpenOtaDialog() { showOtaRebootDialog(); }
        });

        contentStack.addView(driveView, new FrameLayout.LayoutParams(-1, -1));
        contentStack.addView(phoneView, new FrameLayout.LayoutParams(-1, -1));
        contentStack.addView(healthView, new FrameLayout.LayoutParams(-1, -1));
        contentStack.addView(garageView, new FrameLayout.LayoutParams(-1, -1));
        contentStack.addView(settingsView, new FrameLayout.LayoutParams(-1, -1));

        // Bottom 4-Tab Navigation Dock
        LinearLayout dock = new LinearLayout(this);
        dock.setOrientation(LinearLayout.HORIZONTAL);
        dock.setPadding(UiKit.dp(this, 6), UiKit.dp(this, 6), UiKit.dp(this, 6), UiKit.dp(this, 6));
        dock.setBackground(UiKit.roundRect(this, UiKit.BG_PANEL, 14f, UiKit.BORDER_SUBTLE, 1f));
        String[] dockTitles = {"Drive", "Phone", "Health", "Garage"};
        for (int i = 0; i < 4; i++) {
            final int idx = i;
            Button b = UiKit.makeBtn(this, dockTitles[i], UiKit.BG_CARD, UiKit.BORDER_SUBTLE);
            b.setTextSize(14);
            b.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    toggleSettings(false);
                    switchPage(idx);
                }
            });
            LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(0, UiKit.dp(this, 48), 1f);
            if (i > 0) blp.leftMargin = UiKit.dp(this, 8);
            dock.addView(b, blp);
            dockBtns[i] = b;
        }
        rootLayout.addView(dock, new LinearLayout.LayoutParams(-1, -2));

        setContentView(rootLayout);
        switchPage(PAGE_DRIVE);
    }

    private void switchPage(int page) {
        currentPage = page;
        updateStackVisibility();
        UiKit.styleTabButtons(this, dockBtns, settingsOpen ? -1 : currentPage);
        refreshActiveUi();
    }

    private void toggleSettings(boolean open) {
        settingsOpen = open;
        updateStackVisibility();
        UiKit.styleTabButtons(this, dockBtns, settingsOpen ? -1 : currentPage);
        if (settingsOpen && settingsView != null) {
            settingsView.refresh(service);
        } else {
            refreshActiveUi();
        }
    }

    private void updateStackVisibility() {
        driveView.setVisibility(!settingsOpen && currentPage == PAGE_DRIVE ? View.VISIBLE : View.GONE);
        phoneView.setVisibility(!settingsOpen && currentPage == PAGE_PHONE ? View.VISIBLE : View.GONE);
        healthView.setVisibility(!settingsOpen && currentPage == PAGE_HEALTH ? View.VISIBLE : View.GONE);
        garageView.setVisibility(!settingsOpen && currentPage == PAGE_GARAGE ? View.VISIBLE : View.GONE);
        settingsView.setVisibility(settingsOpen ? View.VISIBLE : View.GONE);
    }

    private void applyDayNightBackground() {
        boolean night = HeadunitMasterService.TELEMETRY.effectiveNightMode();
        if (rootLayout != null && night != lastAppliedNightMode) {
            lastAppliedNightMode = night;
            rootLayout.setBackgroundColor(night ? UiKit.BG_ROOT : UiKit.BG_ROOT_DAY);
        }
    }

    private void refreshActiveUi() {
        applyDayNightBackground();
        if (topRail != null) topRail.update(this, service, HeadunitMasterService.TELEMETRY);
        if (settingsOpen) {
            if (settingsView != null) settingsView.refresh(service);
            return;
        }
        if (currentPage == PAGE_DRIVE) refreshDriveAsync();
        else if (currentPage == PAGE_PHONE && phoneView != null) phoneView.refresh(service);
        else if (currentPage == PAGE_HEALTH && healthView != null) healthView.refresh(service);
        else if (currentPage == PAGE_GARAGE && garageView != null) garageView.refresh(service);
    }

    private void runBgSafe(Runnable task) {
        if (task == null || bgExec.isShutdown() || isFinishing() || isDestroyed()) return;
        try { bgExec.execute(task); } catch (Throwable ignored) {}
    }

    private void postUiSafe(final Runnable task) {
        if (task == null || isFinishing() || isDestroyed()) return;
        uiHandler.post(new Runnable() {
            @Override public void run() {
                if (!isFinishing() && !isDestroyed()) task.run();
            }
        });
    }

    private void refreshDriveAsync() {
        final CarTelemetry t = HeadunitMasterService.TELEMETRY;
        final TripDatabase db = service != null ? service.getTripDb() : null;
        if (db == null) {
            driveView.update(this, t, null);
            return;
        }
        runBgSafe(new Runnable() {
            @Override public void run() {
                final TripDatabase.ActiveTripSummary s = db.getSummary(t);
                postUiSafe(new Runnable() {
                    @Override public void run() {
                        if (!settingsOpen && currentPage == PAGE_DRIVE && driveView != null) {
                            driveView.update(MainActivity.this, t, s);
                        }
                    }
                });
            }
        });
    }

    // ---- Connectivity, Cloud & OTA Hardware Dialogs ----

    private void showRemoteRelayDialog() {
        if (service == null || service.getRemoteRelay() == null) return;
        final RemoteRelayClient rc = service.getRemoteRelay();
        final EditText et = new EditText(this);
        et.setText(rc.getSecretKey());
        et.setSingleLine(true);
        new AlertDialog.Builder(this)
                .setTitle("4G Remote Pairing Key")
                .setMessage("Status: " + HeadunitMasterService.TELEMETRY.remoteRelayStatus
                        + "\n\nEnter this same pairing key in your Phone App -> Settings to enable remote access over mobile data.")
                .setView(et)
                .setPositiveButton("Save & Reconnect", new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface d, int w) {
                        String k = et.getText().toString().trim();
                        if (!k.isEmpty()) rc.configure(true, k, rc.getBrokerSpec());
                        refreshActiveUi();
                    }
                })
                .setNeutralButton(rc.isEnabled() ? "Disable Relay" : "Enable Relay", new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface d, int w) {
                        rc.configure(!rc.isEnabled(), rc.getSecretKey(), rc.getBrokerSpec());
                        refreshActiveUi();
                    }
                })
                .setNegativeButton("Close", null)
                .show();
    }

    private void showHeadunitCloudDialog() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(UiKit.dp(this, 18), UiKit.dp(this, 10), UiKit.dp(this, 18), UiKit.dp(this, 8));

        boolean signedIn = FirebaseCloudClient.isSignedIn(this);
        long lastWall = FirebaseCloudClient.getLastSyncWallMs(this);
        TextView info = new TextView(this);
        info.setTextColor(UiKit.TEXT_SECONDARY);
        info.setTextSize(14);
        info.setText((signedIn
                ? ("Signed in as " + FirebaseCloudClient.getEmail(this))
                : "Sign in or create an account to back up trips, fuel logs, and service history.")
                + "\nLast Cloud Sync: " + (lastWall > 0 ? logFmt.format(new Date(lastWall)) : "Never")
                + "\nStatus: " + FirebaseCloudClient.sLastCloudStatus);
        box.addView(info);

        final EditText etEmail = new EditText(this);
        etEmail.setHint("Email (e.g. you@gmail.com)");
        etEmail.setText(FirebaseCloudClient.getEmail(this));
        etEmail.setSingleLine(true);

        final EditText etPass = new EditText(this);
        etPass.setHint("Password (min 6 chars)");
        etPass.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        etPass.setSingleLine(true);

        if (!signedIn) {
            box.addView(etEmail);
            box.addView(etPass);
        } else {
            LinearLayout actRow = new LinearLayout(this);
            actRow.setOrientation(LinearLayout.HORIZONTAL);
            Button bUp = UiKit.makeBtn(this, "Back Up All Data", UiKit.ACCENT_GREEN, 0xFF34D399);
            bUp.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    Toast.makeText(MainActivity.this, "Backing up trips and logs to cloud...", Toast.LENGTH_SHORT).show();
                    runBgSafe(new Runnable() {
                        @Override public void run() {
                            final JSONObject r = service != null ? FirebaseCloudClient.syncAllToCloudBlocking(
                                    MainActivity.this, service.getTripDb(), HeadunitMasterService.TELEMETRY, true) : null;
                            postUiSafe(new Runnable() {
                                @Override public void run() {
                                    String msg = (r != null && r.optBoolean("ok"))
                                            ? ("Cloud backup complete (" + r.optInt("uploaded") + " items synced)")
                                            : ("Backup error: " + (r != null ? r.optString("error") : "Service offline"));
                                    Toast.makeText(MainActivity.this, msg, Toast.LENGTH_LONG).show();
                                    refreshActiveUi();
                                }
                            });
                        }
                    });
                }
            });
            actRow.addView(bUp, new LinearLayout.LayoutParams(0, UiKit.dp(this, 44), 1f));

            Button bDown = UiKit.makeBtn(this, "Restore from Cloud", UiKit.ACCENT_BLUE, UiKit.ACCENT_CYAN);
            bDown.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    Toast.makeText(MainActivity.this, "Restoring trips and logs from cloud...", Toast.LENGTH_SHORT).show();
                    runBgSafe(new Runnable() {
                        @Override public void run() {
                            final JSONObject r = service != null ? FirebaseCloudClient.restoreAllFromCloudBlocking(
                                    MainActivity.this, service.getTripDb(), HeadunitMasterService.TELEMETRY) : null;
                            postUiSafe(new Runnable() {
                                @Override public void run() {
                                    String msg = (r != null && r.optBoolean("ok"))
                                            ? ("Restored " + r.optInt("restored") + " records from cloud")
                                            : ("Restore error: " + (r != null ? r.optString("error") : "Service offline"));
                                    Toast.makeText(MainActivity.this, msg, Toast.LENGTH_LONG).show();
                                    refreshActiveUi();
                                }
                            });
                        }
                    });
                }
            });
            LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(0, UiKit.dp(this, 44), 1f);
            dlp.leftMargin = UiKit.dp(this, 8);
            actRow.addView(bDown, dlp);
            LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(-1, -2);
            rlp.topMargin = UiKit.dp(this, 10);
            box.addView(actRow, rlp);
        }

        AlertDialog.Builder dlgB = new AlertDialog.Builder(this)
                .setTitle("Cloud Backup & Sync")
                .setView(box);
        if (signedIn) {
            dlgB.setPositiveButton("Close", null)
                    .setNegativeButton("Sign Out", new DialogInterface.OnClickListener() {
                        @Override public void onClick(DialogInterface d, int w) {
                            FirebaseCloudClient.signOut(MainActivity.this);
                            Toast.makeText(MainActivity.this, "Signed out", Toast.LENGTH_SHORT).show();
                            refreshActiveUi();
                        }
                    });
        } else {
            dlgB.setPositiveButton("Sign In", new DialogInterface.OnClickListener() {
                        @Override public void onClick(DialogInterface d, int w) {
                            performHeadunitCloudAuth(etEmail.getText().toString().trim(), etPass.getText().toString(), false);
                        }
                    })
                    .setNeutralButton("Create Account", new DialogInterface.OnClickListener() {
                        @Override public void onClick(DialogInterface d, int w) {
                            performHeadunitCloudAuth(etEmail.getText().toString().trim(), etPass.getText().toString(), true);
                        }
                    })
                    .setNegativeButton("Close", null);
        }
        dlgB.show();
    }

    private void performHeadunitCloudAuth(final String email, final String pass, final boolean createNew) {
        if (email.isEmpty() || pass.length() < 6) {
            Toast.makeText(this, "Enter email and 6+ char password", Toast.LENGTH_SHORT).show();
            return;
        }
        Toast.makeText(this, "Signing in to Firebase...", Toast.LENGTH_SHORT).show();
        runBgSafe(new Runnable() {
            @Override public void run() {
                final JSONObject r = createNew
                        ? FirebaseCloudClient.signUpEmailPassword(MainActivity.this, email, pass)
                        : FirebaseCloudClient.signInEmailPassword(MainActivity.this, email, pass);
                if (r != null && r.optBoolean("ok") && service != null && service.getTripDb() != null) {
                    FirebaseCloudClient.syncAllToCloudBlocking(MainActivity.this, service.getTripDb(), HeadunitMasterService.TELEMETRY, false);
                }
                postUiSafe(new Runnable() {
                    @Override public void run() {
                        String msg = (r != null && r.optBoolean("ok"))
                                ? "Firebase Connected & Synced!"
                                : ("Auth error: " + (r != null ? r.optString("error") : "failed"));
                        Toast.makeText(MainActivity.this, msg, Toast.LENGTH_LONG).show();
                        refreshActiveUi();
                    }
                });
            }
        });
    }

    private void showOtaRebootDialog() {
        final String buildInfo = "Installed Version: v" + GitHubUpdater.getInstalledVersionName(this)
                + " (" + GitHubUpdater.getInstalledVersionCode(this) + ") · " + com.passatb7.BuildStamp.BUILD_DATE;
        final TextView tv = new TextView(this);
        tv.setTextColor(0xFFE2E8F0);
        tv.setBackgroundColor(0xFF0F1623);
        tv.setTextSize(14);
        tv.setPadding(UiKit.dp(this, 18), UiKit.dp(this, 14), UiKit.dp(this, 18), UiKit.dp(this, 14));
        tv.setText(buildInfo + "\nChecking for software updates...");

        final AlertDialog dlg = new AlertDialog.Builder(this)
                .setTitle("Headunit Software Updates")
                .setView(tv)
                .setPositiveButton("Install Update", null)
                .setNeutralButton("Restart Unit", new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface d, int w) {
                        if (service != null && service.getTripDb() != null) {
                            service.getTripDb().logEvent("WARN", "SYS", "Manual headunit restart requested");
                        }
                        Toast.makeText(MainActivity.this, "Restarting headunit...", Toast.LENGTH_LONG).show();
                        GitHubUpdater.rebootHeadunitDelayed();
                    }
                })
                .setNegativeButton("Close", null)
                .create();
        dlg.show();

        final Button posBtn = dlg.getButton(DialogInterface.BUTTON_POSITIVE);
        posBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                posBtn.setEnabled(false);
                posBtn.setText("Updating...");
                tv.setText(buildInfo + "\nDownloading, verifying SHA-256 & staging update...\nPlease wait (do not turn off ignition)...");
                runBgSafe(new Runnable() {
                    @Override public void run() {
                        final JSONObject res = GitHubUpdater.downloadAndInstall(
                                MainActivity.this, service != null ? service.getTripDb() : null);
                        postUiSafe(new Runnable() {
                            @Override public void run() {
                                if (!dlg.isShowing()) return;
                                if (res != null && res.optBoolean("ok")) {
                                    tv.setText(buildInfo
                                            + "\n\nUpdate staged: v" + res.optString("remoteVersion", "--")
                                            + " (" + (res.optLong("bytes", 0L) / 1024L) + " KB)"
                                            + "\n" + res.optString("method", "Ready")
                                            + "\n\nTap 'Restart Now' to apply the update.");
                                    posBtn.setText("Restart Now");
                                    posBtn.setEnabled(true);
                                    posBtn.setOnClickListener(new View.OnClickListener() {
                                        @Override public void onClick(View v2) {
                                            Toast.makeText(MainActivity.this, "Restarting headunit...", Toast.LENGTH_LONG).show();
                                            GitHubUpdater.rebootHeadunitDelayed();
                                        }
                                    });
                                } else {
                                    String err = res != null ? res.optString("error", "Unknown error") : "Error";
                                    tv.setText(buildInfo + "\n\nUpdate failed:\n" + err);
                                    posBtn.setText("Retry Install");
                                    posBtn.setEnabled(true);
                                }
                                refreshActiveUi();
                            }
                        });
                    }
                });
            }
        });

        runBgSafe(new Runnable() {
            @Override public void run() {
                final JSONObject chk = GitHubUpdater.checkForUpdate(MainActivity.this);
                postUiSafe(new Runnable() {
                    @Override public void run() {
                        if (!dlg.isShowing()) return;
                        if (chk != null && chk.optBoolean("ok")) {
                            boolean avail = chk.optBoolean("updateAvailable", false);
                            boolean staged = chk.optBoolean("stagedPendingReboot", false);
                            String rVer = chk.optString("remoteVersion", chk.optString("releaseTag", "--"));
                            String statusLine = staged
                                    ? ("v" + rVer + " downloaded — restart headunit to apply")
                                    : (avail ? ("New version v" + rVer + " available") : "Your software is up to date");
                            tv.setText(buildInfo
                                    + "\nLatest Release: v" + rVer + " (" + (chk.optLong("size", 0L) / 1024L) + " KB)"
                                    + "\nStatus: " + statusLine);
                            if (staged) {
                                posBtn.setText("Restart Now");
                                posBtn.setOnClickListener(new View.OnClickListener() {
                                    @Override public void onClick(View v2) {
                                        Toast.makeText(MainActivity.this, "Restarting headunit...", Toast.LENGTH_LONG).show();
                                        GitHubUpdater.rebootHeadunitDelayed();
                                    }
                                });
                            }
                        } else {
                            tv.setText(buildInfo + "\nUpdate check: " + (chk != null ? chk.optString("error") : "Offline"));
                        }
                    }
                });
            }
        });
    }

    private void showObdPicker() {
        final BluetoothAdapter ba = BluetoothAdapter.getDefaultAdapter();
        if (ba == null || !ba.isEnabled()) {
            Toast.makeText(this, "Enable Bluetooth first", Toast.LENGTH_SHORT).show();
            return;
        }
        if (Build.VERSION.SDK_INT >= 23 && checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.ACCESS_FINE_LOCATION}, 202);
        }

        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(UiKit.dp(this, 14), UiKit.dp(this, 10), UiKit.dp(this, 14), UiKit.dp(this, 8));

        final TextView tvScan = new TextView(this);
        tvScan.setTextColor(UiKit.ACCENT_CYAN);
        tvScan.setTextSize(12);
        tvScan.setText("Searching for Bluetooth OBD2 adapters nearby...");
        box.addView(tvScan);

        final ListView lv = new ListView(this);
        box.addView(lv, new LinearLayout.LayoutParams(-1, UiKit.dp(this, 260)));

        final List<String> macs = new ArrayList<>();
        final List<String> names = new ArrayList<>();
        final List<Boolean> isBles = new ArrayList<>();
        final List<String> labels = new ArrayList<>();
        final ArrayAdapter<String> adapter = new ArrayAdapter<String>(
                this, android.R.layout.simple_list_item_1, labels) {
            @Override public View getView(int pos, View conv, ViewGroup parent) {
                TextView tv = (TextView) super.getView(pos, conv, parent);
                tv.setTextColor(pos < isBles.size() && isBles.get(pos) ? 0xFF34D399 : 0xFFE2E8F0);
                tv.setTextSize(13);
                return tv;
            }
        };
        lv.setAdapter(adapter);

        final Set<String> seenMacs = new HashSet<>();
        try {
            if (ba.getBondedDevices() != null) {
                for (BluetoothDevice d : ba.getBondedDevices()) {
                    String addr = d.getAddress();
                    if (seenMacs.contains(addr)) continue;
                    seenMacs.add(addr);
                    String nm = TextUtils.isEmpty(d.getName()) ? "BT Device" : d.getName();
                    boolean ble = d.getType() == BluetoothDevice.DEVICE_TYPE_LE || nm.toUpperCase(Locale.US).contains("BLE");
                    macs.add(addr);
                    names.add(nm);
                    isBles.add(ble);
                    labels.add((ble ? "[Direct BLE] " : "[Paired] ") + nm + " (" + addr + ")");
                }
                adapter.notifyDataSetChanged();
            }
        } catch (Throwable ignored) {}

        final BluetoothLeScanner scanner = Build.VERSION.SDK_INT >= 21 ? ba.getBluetoothLeScanner() : null;
        final ScanCallback scanCb = Build.VERSION.SDK_INT >= 21 ? new ScanCallback() {
            @Override public void onScanResult(int callbackType, final ScanResult r) {
                final BluetoothDevice dev = r.getDevice();
                if (dev == null) return;
                String nm = dev.getName();
                if (TextUtils.isEmpty(nm) && r.getScanRecord() != null) nm = r.getScanRecord().getDeviceName();
                final String rawUpper = nm == null ? "" : nm.trim().toUpperCase(Locale.US);
                boolean hasObdSvcUuid = false;
                if (r.getScanRecord() != null && r.getScanRecord().getServiceUuids() != null) {
                    for (android.os.ParcelUuid pu : r.getScanRecord().getServiceUuids()) {
                        String u = pu.toString().toLowerCase(Locale.US);
                        if (u.startsWith("0000fff0") || u.startsWith("0000ffe0")
                                || u.startsWith("0000ae00") || u.startsWith("000018f0")) {
                            hasObdSvcUuid = true;
                            break;
                        }
                    }
                }
                final boolean looksObd = hasObdSvcUuid || rawUpper.contains("OBD") || rawUpper.equals("BLE")
                        || rawUpper.contains("OBDBLE") || rawUpper.contains("BLE-OBD") || rawUpper.contains("VGATE")
                        || rawUpper.contains("V-LINK") || rawUpper.contains("VLINK") || rawUpper.contains("ELM")
                        || rawUpper.contains("KONNWEI") || rawUpper.contains("CARISTA")
                        || rawUpper.contains("VEEPEAK") || rawUpper.contains("TONWON");
                if (!looksObd && TextUtils.isEmpty(nm)) return;
                final String fName = TextUtils.isEmpty(nm) ? "OBDBLE Device" : nm;
                final String addr = dev.getAddress();
                final int rssi = r.getRssi();
                uiHandler.post(new Runnable() {
                    @Override public void run() {
                        if (seenMacs.contains(addr)) return;
                        seenMacs.add(addr);
                        int pos = looksObd ? 0 : macs.size();
                        macs.add(pos, addr);
                        names.add(pos, fName);
                        isBles.add(pos, true);
                        labels.add(pos, (looksObd ? "★ [OBD2 BLE] " : "[BLE] ") + fName + " (" + addr + ", " + rssi + " dBm)");
                        adapter.notifyDataSetChanged();
                        tvScan.setText("Found " + macs.size() + " devices — tap your OBD2 adapter to auto-connect.");
                    }
                });
            }
        } : null;

        final Runnable stopScanTask = new Runnable() {
            @Override public void run() {
                try { if (scanner != null && scanCb != null) scanner.stopScan(scanCb); } catch (Throwable ignored) {}
            }
        };
        try {
            if (scanner != null && scanCb != null) {
                scanner.startScan(null, new ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build(), scanCb);
                uiHandler.postDelayed(stopScanTask, 20000L);
            }
        } catch (Throwable t) {
            tvScan.setText("BLE scan notice: " + t.getMessage());
        }

        final AlertDialog dlg = new AlertDialog.Builder(this)
                .setTitle("OBD2 Adapter Auto-Connect")
                .setView(box)
                .setNegativeButton("Close", null)
                .setNeutralButton("Pause OBD2", new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface d, int w) {
                        if (service != null && service.getObdMonitor() != null) {
                            ObdMonitor.saveConfig(MainActivity.this, ObdMonitor.getSavedMac(MainActivity.this), "", false, false);
                            service.getObdMonitor().stop();
                            refreshActiveUi();
                        }
                    }
                })
                .create();
        dlg.setOnDismissListener(new DialogInterface.OnDismissListener() {
            @Override public void onDismiss(DialogInterface d) {
                uiHandler.removeCallbacks(stopScanTask);
                stopScanTask.run();
            }
        });
        lv.setOnItemClickListener(new AdapterView.OnItemClickListener() {
            @Override public void onItemClick(AdapterView<?> p, View v, int pos, long id) {
                if (pos < 0 || pos >= macs.size() || service == null || service.getObdMonitor() == null) return;
                String mac = macs.get(pos);
                String nm = names.get(pos);
                boolean ble = isBles.get(pos);
                service.getObdMonitor().stop();
                ObdMonitor.saveConfig(MainActivity.this, mac, nm, ble, true);
                service.getObdMonitor().start();
                Toast.makeText(MainActivity.this, "Connecting " + (ble ? "BLE: " : "SPP: ") + nm, Toast.LENGTH_LONG).show();
                dlg.dismiss();
                refreshActiveUi();
            }
        });
        dlg.show();
    }
}
