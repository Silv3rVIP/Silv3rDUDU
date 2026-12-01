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
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.provider.Settings;
import android.text.Editable;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.GridLayout;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Unified Passat B7 Headunit App (replaces factory com.nwd.android.phone):
 * - Top pages: [BT Phone] [Cockpit & OBD] [Offline Trips & Fuel] [Local Logs]
 * - Exiting or pressing Back keeps HeadunitMasterService alive permanently.
 */
public class MainActivity extends Activity {
    private static final int PAGE_PHONE = 0;
    private static final int PAGE_COCKPIT = 1;
    private static final int PAGE_TRIPS = 2;
    private static final int PAGE_LOGS = 3;

    private static final int TAB_FAV = 0;
    private static final int TAB_CONTACTS = 1;
    private static final int TAB_RECENTS = 2;
    private static final int TAB_VOIP = 3;

    private HeadunitMasterService service;
    private boolean bound = false;
    private int currentPage = PAGE_PHONE;
    private int currentPhoneTab = TAB_FAV;
    private final Handler uiHandler = new Handler(Looper.getMainLooper());

    private final Button[] topNavBtns = new Button[4];
    private final Button[] phoneTabBtns = new Button[4];
    private LinearLayout pagePhone, pageCockpit, pageTrips, pageLogs;
    private LinearLayout rootLayout;
    private boolean lastAppliedNightMode = true;

    private TextView tvBtPill, tvStatusSub, tvDialInput, tvMatchHint, tvVoipDiag;
    private TextView tvCockpitLive, tvCockpitDsg, tvCockpitTrip, tvCockpitDiag;
    private TextView tvTripsText, tvLogsText;
    private DrivingCalendarView drivingCalendar;
    private EditText etSearch;
    private ListView listView;
    private LinearLayout voipPanel;
    private Button btnSuppressStock;
    private final StringBuilder dialBuffer = new StringBuilder();
    private final SimpleDateFormat timeFmt = new SimpleDateFormat("dd.MM HH:mm", Locale.getDefault());
    private final SimpleDateFormat logFmt = new SimpleDateFormat("MM-dd HH:mm:ss", Locale.getDefault());

    private final List<Object> displayedRows = new ArrayList<>();
    private final RowAdapter rowAdapter = new RowAdapter();

    private final BroadcastReceiver uiReceiver = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) { refreshUi(); }
    };

    private final Runnable liveTick = new Runnable() {
        @Override public void run() {
            if (currentPage == PAGE_COCKPIT) refreshCockpit();
            uiHandler.postDelayed(this, 1000L);
        }
    };

    private final ServiceConnection conn = new ServiceConnection() {
        @Override public void onServiceConnected(ComponentName name, IBinder binder) {
            service = ((HeadunitMasterService.LocalBinder) binder).getService();
            bound = true;
            refreshUi();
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
        requestPermissionsIfNeeded();
    }

    @Override
    protected void onStart() {
        super.onStart();
        registerReceiver(uiReceiver, new IntentFilter(HeadunitMasterService.ACTION_UI_STATE_CHANGED));
        if (!bound) startAndBindMaster();
        uiHandler.removeCallbacks(liveTick);
        uiHandler.postDelayed(liveTick, 800L);
        refreshUi();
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
    public void onBackPressed() {
        // Move UI to background instead of destroying — keeps service, logger & dialer hot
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
        LinearLayout root = new LinearLayout(this);
        rootLayout = root;
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(UiKit.BG_ROOT);
        root.setPadding(UiKit.dp(this, 14), UiKit.dp(this, 10), UiKit.dp(this, 14), UiKit.dp(this, 10));

        // Top Unified Bar
        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setPadding(UiKit.dp(this, 14), UiKit.dp(this, 8), UiKit.dp(this, 14), UiKit.dp(this, 8));
        header.setBackground(UiKit.roundRect(this, UiKit.BG_PANEL, 14f, UiKit.BORDER_SUBTLE, 1f));
        root.addView(header, new LinearLayout.LayoutParams(-1, -2));

        LinearLayout titleCol = new LinearLayout(this);
        titleCol.setOrientation(LinearLayout.VERTICAL);
        TextView title = new TextView(this);
        title.setText("PASSAT B7  ·  UNIFIED PHONE & ASSISTANT");
        title.setTextColor(UiKit.TEXT_PRIMARY);
        title.setTextSize(15);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        titleCol.addView(title);

        tvStatusSub = new TextView(this);
        tvStatusSub.setText("Background logger & HFP service running");
        tvStatusSub.setTextColor(UiKit.TEXT_SECONDARY);
        tvStatusSub.setTextSize(11);
        titleCol.addView(tvStatusSub);
        header.addView(titleCol, new LinearLayout.LayoutParams(0, -2, 1f));

        String[] pageTitles = {"BT Phone", "Cockpit", "Trips & Fuel", "Logs"};
        for (int i = 0; i < 4; i++) {
            final int pIdx = i;
            Button b = makeActionBtn(pageTitles[i], UiKit.BG_CARD, UiKit.BORDER_SUBTLE);
            b.setTextSize(12);
            b.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) { switchPage(pIdx); }
            });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, UiKit.dp(this, 36));
            lp.leftMargin = UiKit.dp(this, 6);
            header.addView(b, lp);
            topNavBtns[i] = b;
        }

        tvBtPill = new TextView(this);
        tvBtPill.setText("HFP WAITING");
        tvBtPill.setTextSize(11);
        tvBtPill.setTypeface(Typeface.DEFAULT_BOLD);
        tvBtPill.setTextColor(0xFFFFFFFF);
        tvBtPill.setPadding(UiKit.dp(this, 10), UiKit.dp(this, 6), UiKit.dp(this, 10), UiKit.dp(this, 6));
        tvBtPill.setBackground(UiKit.roundRect(this, UiKit.ACCENT_AMBER, 10f, 0, 0));
        LinearLayout.LayoutParams pillLp = new LinearLayout.LayoutParams(-2, -2);
        pillLp.leftMargin = UiKit.dp(this, 8);
        header.addView(tvBtPill, pillLp);

        // Content Stack
        LinearLayout container = new LinearLayout(this);
        container.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams cLp = new LinearLayout.LayoutParams(-1, 0, 1f);
        cLp.topMargin = UiKit.dp(this, 10);
        root.addView(container, cLp);

        pagePhone = buildPhonePage();
        pageCockpit = buildCockpitPage();
        pageTrips = buildTripsPage();
        pageLogs = buildLogsPage();

        container.addView(pagePhone, new LinearLayout.LayoutParams(-1, -1));
        container.addView(pageCockpit, new LinearLayout.LayoutParams(-1, -1));
        container.addView(pageTrips, new LinearLayout.LayoutParams(-1, -1));
        container.addView(pageLogs, new LinearLayout.LayoutParams(-1, -1));

        setContentView(root);
        switchPage(PAGE_PHONE);
    }

    private void switchPage(int p) {
        currentPage = p;
        pagePhone.setVisibility(p == PAGE_PHONE ? View.VISIBLE : View.GONE);
        pageCockpit.setVisibility(p == PAGE_COCKPIT ? View.VISIBLE : View.GONE);
        pageTrips.setVisibility(p == PAGE_TRIPS ? View.VISIBLE : View.GONE);
        pageLogs.setVisibility(p == PAGE_LOGS ? View.VISIBLE : View.GONE);
        for (int i = 0; i < 4; i++) {
            boolean act = i == p;
            topNavBtns[i].setBackground(UiKit.roundRect(this,
                    act ? UiKit.ACCENT_BLUE : UiKit.BG_CARD,
                    10f, act ? UiKit.ACCENT_CYAN : UiKit.BORDER_SUBTLE, 1f));
        }
        refreshUi();
    }

    private LinearLayout buildPhonePage() {
        LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.HORIZONTAL);

        LinearLayout leftCard = new LinearLayout(this);
        leftCard.setOrientation(LinearLayout.VERTICAL);
        leftCard.setPadding(UiKit.dp(this, 12), UiKit.dp(this, 10), UiKit.dp(this, 12), UiKit.dp(this, 10));
        leftCard.setBackground(UiKit.roundRect(this, UiKit.BG_PANEL, 16f, UiKit.BORDER_SUBTLE, 1f));
        LinearLayout.LayoutParams leftLp = new LinearLayout.LayoutParams(0, -1, 1.38f);
        leftLp.rightMargin = UiKit.dp(this, 10);
        body.addView(leftCard, leftLp);

        LinearLayout tabRow = new LinearLayout(this);
        tabRow.setOrientation(LinearLayout.HORIZONTAL);
        leftCard.addView(tabRow, new LinearLayout.LayoutParams(-1, UiKit.dp(this, 40)));

        String[] tabNames = {"★ Favorites", "Contacts", "Recent", "VoIP / Setup"};
        for (int i = 0; i < 4; i++) {
            final int tabIdx = i;
            Button tb = new Button(this);
            tb.setText(tabNames[i]);
            tb.setAllCaps(false);
            tb.setTextSize(13);
            tb.setTypeface(Typeface.DEFAULT_BOLD);
            tb.setTextColor(UiKit.TEXT_PRIMARY);
            tb.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) { currentPhoneTab = tabIdx; refreshUi(); }
            });
            LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(0, -1, 1f);
            if (i > 0) tlp.leftMargin = UiKit.dp(this, 6);
            tabRow.addView(tb, tlp);
            phoneTabBtns[i] = tb;
        }

        etSearch = new EditText(this);
        etSearch.setHint("Search name or number...");
        etSearch.setHintTextColor(UiKit.TEXT_MUTED);
        etSearch.setTextColor(UiKit.TEXT_PRIMARY);
        etSearch.setTextSize(14);
        etSearch.setSingleLine(true);
        etSearch.setPadding(UiKit.dp(this, 14), UiKit.dp(this, 8), UiKit.dp(this, 14), UiKit.dp(this, 8));
        etSearch.setBackground(UiKit.roundRect(this, UiKit.BG_CARD, 10f, UiKit.BORDER_SUBTLE, 1f));
        etSearch.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void onTextChanged(CharSequence s, int a, int b, int c) { refreshList(); }
            @Override public void afterTextChanged(Editable s) {}
        });
        LinearLayout.LayoutParams sLp = new LinearLayout.LayoutParams(-1, UiKit.dp(this, 40));
        sLp.topMargin = UiKit.dp(this, 8);
        leftCard.addView(etSearch, sLp);

        listView = new ListView(this);
        listView.setDividerHeight(UiKit.dp(this, 6));
        listView.setDivider(null);
        listView.setAdapter(rowAdapter);
        LinearLayout.LayoutParams lvLp = new LinearLayout.LayoutParams(-1, 0, 1f);
        lvLp.topMargin = UiKit.dp(this, 8);
        leftCard.addView(listView, lvLp);

        voipPanel = buildVoipPanel();
        leftCard.addView(voipPanel, lvLp);

        // Right Dialpad
        LinearLayout rightCard = new LinearLayout(this);
        rightCard.setOrientation(LinearLayout.VERTICAL);
        rightCard.setPadding(UiKit.dp(this, 14), UiKit.dp(this, 12), UiKit.dp(this, 14), UiKit.dp(this, 12));
        rightCard.setBackground(UiKit.roundRect(this, UiKit.BG_PANEL, 16f, UiKit.BORDER_SUBTLE, 1f));
        body.addView(rightCard, new LinearLayout.LayoutParams(0, -1, 1.0f));

        LinearLayout dispBox = new LinearLayout(this);
        dispBox.setOrientation(LinearLayout.HORIZONTAL);
        dispBox.setGravity(Gravity.CENTER_VERTICAL);
        dispBox.setPadding(UiKit.dp(this, 12), UiKit.dp(this, 6), UiKit.dp(this, 8), UiKit.dp(this, 6));
        dispBox.setBackground(UiKit.roundRect(this, UiKit.BG_CARD, 12f, UiKit.BORDER_SUBTLE, 1f));
        rightCard.addView(dispBox, new LinearLayout.LayoutParams(-1, UiKit.dp(this, 56)));

        tvDialInput = new TextView(this);
        tvDialInput.setTextColor(UiKit.TEXT_PRIMARY);
        tvDialInput.setTextSize(24);
        tvDialInput.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
        tvDialInput.setSingleLine(true);
        tvDialInput.setEllipsize(TextUtils.TruncateAt.START);
        tvDialInput.setHint("Enter number");
        tvDialInput.setHintTextColor(UiKit.TEXT_MUTED);
        dispBox.addView(tvDialInput, new LinearLayout.LayoutParams(0, -2, 1f));

        Button btnDel = makeActionBtn("⌫", 0xFF263449, UiKit.BORDER_SUBTLE);
        btnDel.setTextSize(17);
        btnDel.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (dialBuffer.length() > 0) { dialBuffer.deleteCharAt(dialBuffer.length() - 1); updateDialDisplay(); }
            }
        });
        btnDel.setOnLongClickListener(new View.OnLongClickListener() {
            @Override public boolean onLongClick(View v) { dialBuffer.setLength(0); updateDialDisplay(); return true; }
        });
        dispBox.addView(btnDel, new LinearLayout.LayoutParams(UiKit.dp(this, 52), UiKit.dp(this, 40)));

        tvMatchHint = new TextView(this);
        tvMatchHint.setTextSize(12);
        tvMatchHint.setTextColor(UiKit.ACCENT_CYAN);
        tvMatchHint.setPadding(UiKit.dp(this, 4), UiKit.dp(this, 4), UiKit.dp(this, 4), UiKit.dp(this, 4));
        tvMatchHint.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                Object tag = v.getTag();
                if (tag instanceof String && !TextUtils.isEmpty((String) tag)) {
                    dialBuffer.setLength(0); dialBuffer.append((String) tag); updateDialDisplay();
                }
            }
        });
        rightCard.addView(tvMatchHint, new LinearLayout.LayoutParams(-1, UiKit.dp(this, 26)));

        GridLayout grid = new GridLayout(this);
        grid.setColumnCount(3); grid.setRowCount(4);
        rightCard.addView(grid, new LinearLayout.LayoutParams(-1, 0, 1f));
        String[] labels = {"1", "2", "3", "4", "5", "6", "7", "8", "9", "*", "0 / +", "#"};
        String[] sub = {"", "ABC", "DEF", "GHI", "JKL", "MNO", "PQRS", "TUV", "WXYZ", "", "+", ""};
        for (int i = 0; i < labels.length; i++) {
            final String mainDigit = i == 10 ? "0" : labels[i];
            Button kb = new Button(this);
            kb.setText(TextUtils.isEmpty(sub[i]) ? mainDigit : (mainDigit + "  " + sub[i]));
            kb.setAllCaps(false); kb.setTextSize(17); kb.setTypeface(Typeface.DEFAULT_BOLD); kb.setTextColor(UiKit.TEXT_PRIMARY);
            kb.setBackground(UiKit.rippleRect(this, UiKit.BG_CARD_ALT, 0x4438BDF8, 12f, UiKit.BORDER_SUBTLE, 1f));
            kb.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) { dialBuffer.append(mainDigit); updateDialDisplay(); }
            });
            if (i == 10) {
                kb.setOnLongClickListener(new View.OnLongClickListener() {
                    @Override public boolean onLongClick(View v) { dialBuffer.append("+"); updateDialDisplay(); return true; }
                });
            }
            GridLayout.LayoutParams kp = new GridLayout.LayoutParams(GridLayout.spec(i / 3, 1f), GridLayout.spec(i % 3, 1f));
            kp.width = 0; kp.height = 0;
            kp.setMargins(UiKit.dp(this, 4), UiKit.dp(this, 4), UiKit.dp(this, 4), UiKit.dp(this, 4));
            grid.addView(kb, kp);
        }

        Button btnCall = makeActionBtn("📞  Call via Paired Phone", UiKit.ACCENT_GREEN, 0xFF34D399);
        btnCall.setTextSize(16);
        btnCall.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                String num = dialBuffer.toString().trim();
                if (TextUtils.isEmpty(num) && service != null) {
                    String last = service.getStore().getLastDialed();
                    if (!TextUtils.isEmpty(last)) { dialBuffer.append(last); updateDialDisplay(); return; }
                }
                if (!TextUtils.isEmpty(num) && service != null) service.dialNumber(num);
            }
        });
        LinearLayout.LayoutParams callLp = new LinearLayout.LayoutParams(-1, UiKit.dp(this, 48));
        callLp.topMargin = UiKit.dp(this, 6);
        rightCard.addView(btnCall, callLp);
        return body;
    }

    private LinearLayout buildVoipPanel() {
        LinearLayout panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setPadding(UiKit.dp(this, 8), UiKit.dp(this, 6), UiKit.dp(this, 8), UiKit.dp(this, 6));
        panel.setVisibility(View.GONE);

        tvVoipDiag = new TextView(this);
        tvVoipDiag.setTextColor(UiKit.TEXT_SECONDARY);
        tvVoipDiag.setTextSize(13);
        panel.addView(tvVoipDiag);

        LinearLayout row1 = new LinearLayout(this);
        row1.setOrientation(LinearLayout.HORIZONTAL);
        Button btnSync = makeActionBtn("Sync Contacts", 0xFF1F2B3D, UiKit.BORDER_SUBTLE);
        btnSync.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { if (service != null) service.syncContacts(); }
        });
        row1.addView(btnSync, new LinearLayout.LayoutParams(0, UiKit.dp(this, 42), 1f));

        Button btnPerm = makeActionBtn("Permissions", 0xFF1F2B3D, UiKit.BORDER_SUBTLE);
        btnPerm.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (!Settings.canDrawOverlays(MainActivity.this)) {
                    startActivity(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:" + getPackageName())));
                } else {
                    startActivity(new Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS));
                }
            }
        });
        LinearLayout.LayoutParams p2 = new LinearLayout.LayoutParams(0, UiKit.dp(this, 42), 1f);
        p2.leftMargin = UiKit.dp(this, 8);
        row1.addView(btnPerm, p2);
        LinearLayout.LayoutParams r1Lp = new LinearLayout.LayoutParams(-1, -2);
        r1Lp.topMargin = UiKit.dp(this, 10);
        panel.addView(row1, r1Lp);

        Button btnPreview = makeActionBtn("Test Caller Modal & Notification Bubble", UiKit.ACCENT_BLUE, UiKit.ACCENT_CYAN);
        btnPreview.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (service != null) {
                    service.previewMessengerIncomingCall();
                    service.previewNotificationBubble();
                }
            }
        });
        LinearLayout.LayoutParams p3 = new LinearLayout.LayoutParams(-1, UiKit.dp(this, 44));
        p3.topMargin = UiKit.dp(this, 8);
        panel.addView(btnPreview, p3);

        btnSuppressStock = makeActionBtn("Suppress Stock Small Popup: ON", 0xFF1F2B3D, UiKit.BORDER_SUBTLE);
        btnSuppressStock.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (service != null) {
                    service.getStore().setSuppressStockPopup(!service.getStore().isSuppressStockPopup());
                    refreshUi();
                }
            }
        });
        LinearLayout.LayoutParams p4 = new LinearLayout.LayoutParams(-1, UiKit.dp(this, 42));
        p4.topMargin = UiKit.dp(this, 8);
        panel.addView(btnSuppressStock, p4);
        return panel;
    }

    private LinearLayout buildCockpitPage() {
        LinearLayout page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);

        LinearLayout cards = new LinearLayout(this);
        cards.setOrientation(LinearLayout.HORIZONTAL);
        page.addView(cards, new LinearLayout.LayoutParams(-1, 0, 1f));

        LinearLayout left = new LinearLayout(this);
        left.setOrientation(LinearLayout.VERTICAL);
        left.setPadding(UiKit.dp(this, 16), UiKit.dp(this, 14), UiKit.dp(this, 16), UiKit.dp(this, 14));
        left.setBackground(UiKit.roundRect(this, UiKit.BG_PANEL, 16f, UiKit.BORDER_SUBTLE, 1f));
        LinearLayout.LayoutParams lp1 = new LinearLayout.LayoutParams(0, -1, 1f);
        lp1.rightMargin = UiKit.dp(this, 10);
        cards.addView(left, lp1);

        tvCockpitDsg = new TextView(this);
        tvCockpitDsg.setTextColor(UiKit.ACCENT_CYAN);
        tvCockpitDsg.setTextSize(22);
        tvCockpitDsg.setTypeface(Typeface.DEFAULT_BOLD);
        left.addView(tvCockpitDsg);

        tvCockpitLive = new TextView(this);
        tvCockpitLive.setTextColor(UiKit.TEXT_PRIMARY);
        tvCockpitLive.setTextSize(15);
        tvCockpitLive.setPadding(0, UiKit.dp(this, 10), 0, 0);
        left.addView(tvCockpitLive);

        LinearLayout right = new LinearLayout(this);
        right.setOrientation(LinearLayout.VERTICAL);
        right.setPadding(UiKit.dp(this, 16), UiKit.dp(this, 14), UiKit.dp(this, 16), UiKit.dp(this, 14));
        right.setBackground(UiKit.roundRect(this, UiKit.BG_PANEL, 16f, UiKit.BORDER_SUBTLE, 1f));
        cards.addView(right, new LinearLayout.LayoutParams(0, -1, 1f));

        tvCockpitTrip = new TextView(this);
        tvCockpitTrip.setTextColor(UiKit.TEXT_PRIMARY);
        tvCockpitTrip.setTextSize(15);
        right.addView(tvCockpitTrip);

        tvCockpitDiag = new TextView(this);
        tvCockpitDiag.setTextColor(UiKit.TEXT_SECONDARY);
        tvCockpitDiag.setTextSize(13);
        tvCockpitDiag.setPadding(0, UiKit.dp(this, 12), 0, 0);
        right.addView(tvCockpitDiag);

        LinearLayout btnRow = new LinearLayout(this);
        btnRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams brLp = new LinearLayout.LayoutParams(-1, UiKit.dp(this, 46));
        brLp.topMargin = UiKit.dp(this, 10);
        page.addView(btnRow, brLp);

        Button btnObd = makeActionBtn("Pair / Toggle OBD2", UiKit.ACCENT_BLUE, UiKit.ACCENT_CYAN);
        btnObd.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { showObdPicker(); }
        });
        btnRow.addView(btnObd, new LinearLayout.LayoutParams(0, -1, 1f));

        Button btnFinishTrip = makeActionBtn("Finish Active Trip", 0xFF1F2B3D, UiKit.BORDER_SUBTLE);
        btnFinishTrip.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (service != null && service.getTripDb() != null) {
                    service.getTripDb().finishActiveTrip(HeadunitMasterService.TELEMETRY);
                    refreshCockpit();
                }
            }
        });
        LinearLayout.LayoutParams ftLp = new LinearLayout.LayoutParams(0, -1, 1f);
        ftLp.leftMargin = UiKit.dp(this, 8);
        btnRow.addView(btnFinishTrip, ftLp);

        Button btnScanDtc = makeActionBtn("Scan DTCs", 0xFF7C2D12, 0xFFF59E0B);
        btnScanDtc.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (service != null && service.getObdMonitor() != null) {
                    service.getObdMonitor().requestDtcScan();
                    Toast.makeText(MainActivity.this, "OBD2 DTC scan queued", Toast.LENGTH_SHORT).show();
                }
            }
        });
        btnRow.addView(btnScanDtc, ftLp);

        Button btnMarkDpf = makeActionBtn("Log DPF Regen", 0xFF14532D, 0xFF22C55E);
        btnMarkDpf.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (service != null && service.getTripDb() != null) {
                    service.getTripDb().markManualRegen(HeadunitMasterService.TELEMETRY, "log");
                    Toast.makeText(MainActivity.this, "Logged DPF regeneration", Toast.LENGTH_SHORT).show();
                    refreshCockpit();
                }
            }
        });
        btnRow.addView(btnMarkDpf, ftLp);

        Button btnRelayKey = makeActionBtn("4G Relay Key", 0xFF312E81, 0xFF818CF8);
        btnRelayKey.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { showRemoteRelayDialog(); }
        });
        btnRow.addView(btnRelayKey, ftLp);

        Button btnCloud = makeActionBtn("☁️ Cloud Login", 0xFF9A3412, 0xFFFB923C);
        btnCloud.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { showHeadunitCloudDialog(); }
        });
        btnRow.addView(btnCloud, ftLp);

        Button btnHud = makeActionBtn("HUD", 0xFF0F766E, 0xFF2DD4BF);
        btnHud.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (service != null) {
                    boolean on = service.toggleHud();
                    Toast.makeText(MainActivity.this, on ? "Floating HUD: ON" : "Floating HUD: OFF", Toast.LENGTH_SHORT).show();
                    refreshCockpit();
                }
            }
        });
        btnRow.addView(btnHud, ftLp);

        Button btnTts = makeActionBtn("Voice TTS", 0xFF1E293B, UiKit.BORDER_SUBTLE);
        btnTts.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (service != null) {
                    boolean on = service.toggleTts();
                    Toast.makeText(MainActivity.this, on ? "Voice TTS: ON" : "Voice TTS: OFF", Toast.LENGTH_SHORT).show();
                    refreshCockpit();
                }
            }
        });
        btnRow.addView(btnTts, ftLp);

        Button btnBrief = makeActionBtn("🔊 Brief", 0xFF1E3A8A, 0xFF60A5FA);
        btnBrief.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (service != null) {
                    String txt = service.speakVoiceBrief();
                    Toast.makeText(MainActivity.this, TextUtils.isEmpty(txt) ? "Voice brief muted" : txt, Toast.LENGTH_LONG).show();
                }
            }
        });
        btnRow.addView(btnBrief, ftLp);

        Button btnValet = makeActionBtn("🔑 Valet", 0xFF4C1D95, 0xFFA78BFA);
        btnValet.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (service != null && service.getTripDb() != null) {
                    boolean next = !HeadunitMasterService.TELEMETRY.valetActive;
                    service.getTripDb().setValetMode(next, HeadunitMasterService.TELEMETRY);
                    Toast.makeText(MainActivity.this, next ? "Valet Mode ARMED" : "Valet Mode DISARMED", Toast.LENGTH_SHORT).show();
                    refreshCockpit();
                }
            }
        });
        btnRow.addView(btnValet, ftLp);

        Button btnCurb = makeActionBtn("📷 Curb", 0xFF155E75, 0xFF22D3EE);
        btnCurb.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (service != null) {
                    boolean on = service.toggleCurbCam();
                    Toast.makeText(MainActivity.this, on ? "Curb Cam Auto-Overlay: ON" : "Curb Cam Auto-Overlay: OFF", Toast.LENGTH_SHORT).show();
                    refreshCockpit();
                }
            }
        });
        btnRow.addView(btnCurb, ftLp);
        return page;
    }

    private void showRemoteRelayDialog() {
        if (service == null || service.getRemoteRelay() == null) return;
        final RemoteRelayClient rc = service.getRemoteRelay();
        final EditText et = new EditText(this);
        et.setText(rc.getSecretKey());
        et.setSingleLine(true);
        new AlertDialog.Builder(this)
                .setTitle("Mobile 4G Cloud Relay (E2E Encrypted)")
                .setMessage("Status: " + HeadunitMasterService.TELEMETRY.remoteRelayStatus
                        + "\n\nUse the same Pairing Key in Phone Assistant -> Sync (auto-syncs when connected locally).")
                .setView(et)
                .setPositiveButton("Save & Reconnect", new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface d, int w) {
                        String k = et.getText().toString().trim();
                        if (!k.isEmpty()) rc.configure(true, k, rc.getBrokerSpec());
                        refreshCockpit();
                    }
                })
                .setNeutralButton(rc.isEnabled() ? "Disable Relay" : "Enable Relay", new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface d, int w) {
                        rc.configure(!rc.isEnabled(), rc.getSecretKey(), rc.getBrokerSpec());
                        refreshCockpit();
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
        info.setTextSize(13);
        info.setText((signedIn
                ? ("Signed In: " + FirebaseCloudClient.getEmail(this) + "\nUID: " + FirebaseCloudClient.getUid(this))
                : "Not signed in. Sign in or create your Passat B7 Cloud account below:")
                + "\nLast Cloud Backup: " + (lastWall > 0 ? logFmt.format(new Date(lastWall)) : "Never")
                + "\nStatus: " + FirebaseCloudClient.sLastCloudStatus);
        box.addView(info);

        final EditText etEmail = new EditText(this);
        etEmail.setHint("Email (e.g. you@gmail.com)");
        etEmail.setText(FirebaseCloudClient.getEmail(this));
        etEmail.setSingleLine(true);
        box.addView(etEmail);

        final EditText etPass = new EditText(this);
        etPass.setHint("Password (min 6 chars)");
        etPass.setInputType(android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD);
        etPass.setSingleLine(true);
        box.addView(etPass);

        if (signedIn) {
            LinearLayout actRow = new LinearLayout(this);
            actRow.setOrientation(LinearLayout.HORIZONTAL);
            Button bUp = makeActionBtn("Backup ALL to Cloud ⬆️", UiKit.ACCENT_GREEN, 0xFF34D399);
            bUp.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    Toast.makeText(MainActivity.this, "Backing up ALL DB tables to Firestore...", Toast.LENGTH_SHORT).show();
                    new Thread(new Runnable() {
                        @Override public void run() {
                            final JSONObject r = service != null ? FirebaseCloudClient.syncAllToCloudBlocking(
                                    MainActivity.this, service.getTripDb(), HeadunitMasterService.TELEMETRY, true) : null;
                            uiHandler.post(new Runnable() {
                                @Override public void run() {
                                    String msg = (r != null && r.optBoolean("ok"))
                                            ? ("Full Cloud Backup OK! (" + r.optInt("uploaded") + " docs)")
                                            : ("Backup error: " + (r != null ? r.optString("error") : "Service offline"));
                                    Toast.makeText(MainActivity.this, msg, Toast.LENGTH_LONG).show();
                                    refreshCockpit();
                                }
                            });
                        }
                    }).start();
                }
            });
            actRow.addView(bUp, new LinearLayout.LayoutParams(0, UiKit.dp(this, 42), 1f));

            Button bDown = makeActionBtn("Restore ALL from Cloud ⬇️", UiKit.ACCENT_BLUE, UiKit.ACCENT_CYAN);
            bDown.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    Toast.makeText(MainActivity.this, "Downloading ALL tables from Firestore...", Toast.LENGTH_SHORT).show();
                    new Thread(new Runnable() {
                        @Override public void run() {
                            final JSONObject r = service != null ? FirebaseCloudClient.restoreAllFromCloudBlocking(
                                    MainActivity.this, service.getTripDb(), HeadunitMasterService.TELEMETRY) : null;
                            uiHandler.post(new Runnable() {
                                @Override public void run() {
                                    String msg = (r != null && r.optBoolean("ok"))
                                            ? ("Restored " + r.optInt("restored") + " records from Cloud!")
                                            : ("Restore error: " + (r != null ? r.optString("error") : "Service offline"));
                                    Toast.makeText(MainActivity.this, msg, Toast.LENGTH_LONG).show();
                                    refreshUi();
                                }
                            });
                        }
                    }).start();
                }
            });
            LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(0, UiKit.dp(this, 42), 1f);
            dlp.leftMargin = UiKit.dp(this, 8);
            actRow.addView(bDown, dlp);
            LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(-1, -2);
            rlp.topMargin = UiKit.dp(this, 10);
            box.addView(actRow, rlp);
        }

        new AlertDialog.Builder(this)
                .setTitle("Passat B7 Firebase Cloud Sync")
                .setView(box)
                .setPositiveButton("Sign In", new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface d, int w) {
                        performHeadunitCloudAuth(etEmail.getText().toString().trim(), etPass.getText().toString(), false);
                    }
                })
                .setNeutralButton("Create Account", new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface d, int w) {
                        performHeadunitCloudAuth(etEmail.getText().toString().trim(), etPass.getText().toString(), true);
                    }
                })
                .setNegativeButton(signedIn ? "Sign Out" : "Close", new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface d, int w) {
                        if (FirebaseCloudClient.isSignedIn(MainActivity.this)) {
                            FirebaseCloudClient.signOut(MainActivity.this);
                            Toast.makeText(MainActivity.this, "Signed out of Firebase", Toast.LENGTH_SHORT).show();
                            refreshCockpit();
                        }
                    }
                })
                .show();
    }

    private void performHeadunitCloudAuth(final String email, final String pass, final boolean createNew) {
        if (email.isEmpty() || pass.length() < 6) {
            Toast.makeText(this, "Enter email and 6+ char password", Toast.LENGTH_SHORT).show();
            return;
        }
        Toast.makeText(this, "Signing in to Firebase...", Toast.LENGTH_SHORT).show();
        new Thread(new Runnable() {
            @Override public void run() {
                final JSONObject r = createNew
                        ? FirebaseCloudClient.signUpEmailPassword(MainActivity.this, email, pass)
                        : FirebaseCloudClient.signInEmailPassword(MainActivity.this, email, pass);
                if (r != null && r.optBoolean("ok") && service != null && service.getTripDb() != null) {
                    FirebaseCloudClient.syncAllToCloudBlocking(MainActivity.this, service.getTripDb(), HeadunitMasterService.TELEMETRY, false);
                }
                uiHandler.post(new Runnable() {
                    @Override public void run() {
                        String msg = (r != null && r.optBoolean("ok"))
                                ? ("Firebase Connected & Synced!")
                                : ("Auth error: " + (r != null ? r.optString("error") : "failed"));
                        Toast.makeText(MainActivity.this, msg, Toast.LENGTH_LONG).show();
                        refreshCockpit();
                    }
                });
            }
        }).start();
    }

    private LinearLayout buildTripsPage() {
        LinearLayout page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setPadding(UiKit.dp(this, 14), UiKit.dp(this, 12), UiKit.dp(this, 14), UiKit.dp(this, 12));
        page.setBackground(UiKit.roundRect(this, UiKit.BG_PANEL, 16f, UiKit.BORDER_SUBTLE, 1f));

        LinearLayout top = new LinearLayout(this);
        top.setOrientation(LinearLayout.HORIZONTAL);
        TextView hdr = new TextView(this);
        hdr.setText("Saved Offline SQLite Trips & Fuel/Service Ledger (Auto-syncs to Phone)");
        hdr.setTextColor(UiKit.TEXT_PRIMARY); hdr.setTextSize(15); hdr.setTypeface(Typeface.DEFAULT_BOLD);
        top.addView(hdr, new LinearLayout.LayoutParams(0, -2, 1f));
        Button btnRef = makeActionBtn("Refresh", UiKit.ACCENT_BLUE, UiKit.ACCENT_CYAN);
        btnRef.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { refreshTrips(); } });
        top.addView(btnRef, new LinearLayout.LayoutParams(-2, UiKit.dp(this, 36)));
        page.addView(top);

        ScrollView sv = new ScrollView(this);
        LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(0, UiKit.dp(this, 10), 0, UiKit.dp(this, 10));

        drivingCalendar = new DrivingCalendarView(this);
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(-1, -2);
        clp.bottomMargin = UiKit.dp(this, 10);
        body.addView(drivingCalendar, clp);

        tvTripsText = new TextView(this);
        tvTripsText.setTextColor(UiKit.TEXT_SECONDARY);
        tvTripsText.setTextSize(13);
        tvTripsText.setTypeface(Typeface.MONOSPACE);
        body.addView(tvTripsText);

        sv.addView(body);
        page.addView(sv, new LinearLayout.LayoutParams(-1, 0, 1f));
        return page;
    }

    private LinearLayout buildLogsPage() {
        LinearLayout page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setPadding(UiKit.dp(this, 14), UiKit.dp(this, 12), UiKit.dp(this, 14), UiKit.dp(this, 12));
        page.setBackground(UiKit.roundRect(this, UiKit.BG_PANEL, 16f, UiKit.BORDER_SUBTLE, 1f));

        LinearLayout top = new LinearLayout(this);
        top.setOrientation(LinearLayout.HORIZONTAL);
        TextView hdr = new TextView(this);
        hdr.setText("Event & Sync Logs");
        hdr.setTextColor(UiKit.TEXT_PRIMARY); hdr.setTextSize(15); hdr.setTypeface(Typeface.DEFAULT_BOLD);
        top.addView(hdr, new LinearLayout.LayoutParams(0, -2, 1f));

        Button btnRef = makeActionBtn("Refresh", UiKit.ACCENT_BLUE, UiKit.ACCENT_CYAN);
        btnRef.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { refreshLogs(); } });
        top.addView(btnRef, new LinearLayout.LayoutParams(-2, UiKit.dp(this, 36)));

        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(-2, UiKit.dp(this, 36));
        clp.leftMargin = UiKit.dp(this, 6);

        Button btnAdb = makeActionBtn("ADB :5555", 0xFF164E63, UiKit.ACCENT_CYAN);
        btnAdb.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                Toast.makeText(MainActivity.this, "Enabling Wi-Fi ADB :5555...", Toast.LENGTH_SHORT).show();
                new Thread(new Runnable() {
                    @Override public void run() {
                        final JSONObject r = GitHubUpdater.enableWifiAdb();
                        if (service != null && service.getTripDb() != null) {
                            service.getTripDb().logEvent("INFO", "SYS", "Wi-Fi ADB :5555 toggled (ok=" + (r != null && r.optBoolean("ok")) + ")");
                        }
                        uiHandler.post(new Runnable() {
                            @Override public void run() {
                                boolean ok = r != null && r.optBoolean("ok");
                                String[] ips = AssistantHttpServer.resolveIps();
                                Toast.makeText(MainActivity.this,
                                        ok ? ("ADB ready: " + ips[0] + ":5555") : "ADB enable failed (needs Magisk root)",
                                        Toast.LENGTH_LONG).show();
                                refreshLogs();
                            }
                        });
                    }
                }).start();
            }
        });
        top.addView(btnAdb, clp);

        Button btnOta = makeActionBtn("OTA / Reboot", 0xFF312E81, 0xFF818CF8);
        btnOta.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { showOtaRebootDialog(); }
        });
        top.addView(btnOta, clp);

        Button btnClr = makeActionBtn("Clear", 0xFF3A1F28, UiKit.ACCENT_RED);
        btnClr.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (service != null && service.getTripDb() != null) service.getTripDb().clearLogs();
                refreshLogs();
            }
        });
        top.addView(btnClr, clp);

        Button btnCloudLog = makeActionBtn("☁️ Cloud", 0xFF9A3412, 0xFFFB923C);
        btnCloudLog.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { showHeadunitCloudDialog(); }
        });
        top.addView(btnCloudLog, clp);
        page.addView(top);

        ScrollView sv = new ScrollView(this);
        tvLogsText = new TextView(this);
        tvLogsText.setTextColor(0xFFCBD5E1);
        tvLogsText.setTextSize(12);
        tvLogsText.setTypeface(Typeface.MONOSPACE);
        tvLogsText.setPadding(0, UiKit.dp(this, 10), 0, UiKit.dp(this, 10));
        sv.addView(tvLogsText);
        page.addView(sv, new LinearLayout.LayoutParams(-1, 0, 1f));
        return page;
    }

    private void showOtaRebootDialog() {
        final String buildInfo = "Installed: v" + GitHubUpdater.getInstalledVersionName(this)
                + " (code " + GitHubUpdater.getInstalledVersionCode(this)
                + " · " + com.passatb7.BuildStamp.BUILD_DATE + ")";
        final TextView tv = new TextView(this);
        tv.setTextColor(0xFFE2E8F0);
        tv.setTextSize(13);
        tv.setPadding(UiKit.dp(this, 18), UiKit.dp(this, 12), UiKit.dp(this, 18), UiKit.dp(this, 12));
        tv.setText(buildInfo + "\nChecking GitHub Releases...");

        final AlertDialog dlg = new AlertDialog.Builder(this)
                .setTitle("Headunit OTA & System Control")
                .setView(tv)
                .setPositiveButton("Download & Stage OTA", new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface d, int w) {
                        Toast.makeText(MainActivity.this, "Downloading & staging OTA from GitHub...", Toast.LENGTH_SHORT).show();
                        new Thread(new Runnable() {
                            @Override public void run() {
                                final JSONObject res = GitHubUpdater.downloadAndInstall(
                                        MainActivity.this, service != null ? service.getTripDb() : null);
                                uiHandler.post(new Runnable() {
                                    @Override public void run() {
                                        if (res != null && res.optBoolean("ok")) {
                                            new AlertDialog.Builder(MainActivity.this)
                                                    .setTitle("OTA Staged")
                                                    .setMessage(res.optString("method", "Update ready.") + "\n\nReboot headunit now to activate?")
                                                    .setPositiveButton("Reboot Now", new DialogInterface.OnClickListener() {
                                                        @Override public void onClick(DialogInterface d2, int w2) {
                                                            GitHubUpdater.rebootHeadunitDelayed();
                                                        }
                                                    })
                                                    .setNegativeButton("Later", null)
                                                    .show();
                                        } else {
                                            Toast.makeText(MainActivity.this,
                                                    "OTA failed: " + (res != null ? res.optString("error") : "error"),
                                                    Toast.LENGTH_LONG).show();
                                        }
                                        refreshLogs();
                                    }
                                });
                            }
                        }).start();
                    }
                })
                .setNeutralButton("Reboot HU Now", new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface d, int w) {
                        if (service != null && service.getTripDb() != null) {
                            service.getTripDb().logEvent("WARN", "SYS", "Manual headunit reboot requested");
                        }
                        Toast.makeText(MainActivity.this, "Rebooting headunit...", Toast.LENGTH_LONG).show();
                        GitHubUpdater.rebootHeadunitDelayed();
                    }
                })
                .setNegativeButton("Close", null)
                .create();
        dlg.show();

        new Thread(new Runnable() {
            @Override public void run() {
                final JSONObject chk = GitHubUpdater.checkForUpdate(MainActivity.this);
                uiHandler.post(new Runnable() {
                    @Override public void run() {
                        if (chk != null && chk.optBoolean("ok")) {
                            boolean avail = chk.optBoolean("updateAvailable", false);
                            boolean staged = chk.optBoolean("stagedPendingReboot", false);
                            String rVer = chk.optString("remoteVersion", chk.optString("releaseTag", "--"));
                            int rCode = chk.optInt("remoteCode", 0);
                            String statusLine = staged
                                    ? ("v" + rVer + " ALREADY STAGED — reboot headunit to activate!")
                                    : (avail ? ("NEW UPDATE AVAILABLE: v" + rVer + "!") : "Up to date (can still force re-stage/reboot).");
                            tv.setText(buildInfo
                                    + "\nGitHub Latest: v" + rVer + " (code " + rCode + " · "
                                    + (chk.optLong("size", 0L) / 1024L) + " KB)"
                                    + "\nStatus: " + statusLine);
                        } else {
                            tv.setText(buildInfo + "\nGitHub Check: " + (chk != null ? chk.optString("error") : "Offline"));
                        }
                    }
                });
            }
        }).start();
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
        tvScan.setText("Scanning directly for OBDBLE / BLE adapters (no Classic BT PIN pairing needed)...");
        box.addView(tvScan);

        final ListView lv = new ListView(this);
        box.addView(lv, new LinearLayout.LayoutParams(-1, UiKit.dp(this, 260)));

        final List<String> macs = new ArrayList<>();
        final List<String> names = new ArrayList<>();
        final List<Boolean> isBles = new ArrayList<>();
        final List<String> labels = new ArrayList<>();
        final android.widget.ArrayAdapter<String> adapter = new android.widget.ArrayAdapter<String>(
                this, android.R.layout.simple_list_item_1, labels) {
            @Override public View getView(int pos, View conv, ViewGroup parent) {
                TextView tv = (TextView) super.getView(pos, conv, parent);
                tv.setTextColor(pos < isBles.size() && isBles.get(pos) ? 0xFF34D399 : 0xFFE2E8F0);
                tv.setTextSize(13);
                return tv;
            }
        };
        lv.setAdapter(adapter);

        final java.util.Set<String> seenMacs = new java.util.HashSet<>();
        final Runnable addPairedFallback = new Runnable() {
            @Override public void run() {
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
                            labels.add((ble ? "[BLE · Phone-Safe] " : "[Paired Classic] ") + nm + " (" + addr + ")");
                        }
                        adapter.notifyDataSetChanged();
                    }
                } catch (Throwable ignored) {}
            }
        };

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
                        labels.add(pos, (looksObd ? "★ [OBDBLE Direct] " : "[BLE] ") + fName + " (" + addr + ", " + rssi + " dBm)");
                        adapter.notifyDataSetChanged();
                        tvScan.setText("Found " + macs.size() + " devices — tap OBDBLE to connect directly!");
                    }
                });
            }
        } : null;

        addPairedFallback.run();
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
            tvScan.setText("BLE scan notice: " + t.getMessage() + " (enable Location permission & GPS for BLE scan)");
        }

        final AlertDialog dlg = new AlertDialog.Builder(this)
                .setTitle("Direct BLE / OBD2 Scanner")
                .setView(box)
                .setNegativeButton("Close", null)
                .setNeutralButton("Stop OBD2", new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface d, int w) {
                        if (service != null && service.getObdMonitor() != null) {
                            ObdMonitor.saveConfig(MainActivity.this, ObdMonitor.getSavedMac(MainActivity.this), "", false, false);
                            service.getObdMonitor().stop();
                            refreshCockpit();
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
        lv.setOnItemClickListener(new android.widget.AdapterView.OnItemClickListener() {
            @Override public void onItemClick(android.widget.AdapterView<?> p, View v, int pos, long id) {
                if (pos < 0 || pos >= macs.size() || service == null || service.getObdMonitor() == null) return;
                String mac = macs.get(pos);
                String nm = names.get(pos);
                boolean ble = isBles.get(pos);
                service.getObdMonitor().stop();
                ObdMonitor.saveConfig(MainActivity.this, mac, nm, ble, true);
                service.getObdMonitor().start();
                Toast.makeText(MainActivity.this, "Connecting " + (ble ? "via Direct BLE: " : "via Classic SPP: ") + nm, Toast.LENGTH_LONG).show();
                dlg.dismiss();
                refreshCockpit();
            }
        });
        dlg.show();
    }

    private void refreshCockpit() {
        CarTelemetry t = HeadunitMasterService.TELEMETRY;
        boolean night = t.effectiveNightMode();
        if (rootLayout != null && night != lastAppliedNightMode) {
            lastAppliedNightMode = night;
            rootLayout.setBackgroundColor(night ? UiKit.BG_ROOT : 0xFF1E293B);
        }
        Object[] gi = t.computeGearTelemetry();
        int g = (Integer) gi[0];
        float ratio = (Float) gi[2];
        String hint = (String) gi[3];
        tvCockpitDsg.setText(String.format(Locale.US,
                "2.0 TDI 130kW · DQ250  |  %s  (Ratio %.2f) · %s",
                g > 0 ? "D" + g : hint, ratio, hint));

        TripDatabase.ActiveTripSummary s = (service != null && service.getTripDb() != null)
                ? service.getTripDb().getSummary(t) : null;
        float dpfT = t.effectiveDpfTempC();
        String dtcStr = !TextUtils.isEmpty(t.obdDtcStored) ? t.obdDtcStored
                : (!TextUtils.isEmpty(t.obdDtcPending) ? ("PND:" + t.obdDtcPending) : "None");
        tvCockpitLive.setText(String.format(Locale.US,
                "Speed: %.0f km/h    |    RPM: %s    |    Flow: %.2f L/h\n"
                + "Coolant: %s °C  |  Oil: %s °C (%s)  |  Volt: %s V (%s)\n"
                + "TDI Coach: %s  |  Turbo: %s  |  Dyno: %.0f HP / %.0f Nm\n"
                + "Fuel Inst: %s L/100  |  Rail: %s bar  |  MAF: %s g/s\n"
                + "DPF: %s (Temp: %s °C · ΔP: %s kPa · %s)\n"
                + "Dragy Best: 0-100 %s · 80-120 %s · 1/4mi %s · Brake %s  |  Tank: %s L\n"
                + "Readiness: %s  |  Injectors: %s (%s)\n"
                + "DSG DQ250: %s  |  Battery BEM: %s\n"
                + "UDS Soot: %s · Ash: %s  |  Glow/Crank: %s\n"
                + "TPMS: %s  |  Coast/Brakes: %s\n"
                + "EGR/Swirl: %s  |  Driver: %s  |  CurbCam: %s\n"
                + "VNT Curve: %s  |  Valet: %s  |  Tires: %s (%.0f km)%s%s\n"
                + "DTC (%s): %s  |  CAN: %s\n"
                + "Odo (%s): %s km   |   OBD2: %s",
                t.effectiveSpeedKmh(),
                t.effectiveRpm() >= 0 ? String.valueOf(t.effectiveRpm()) : "--",
                t.computeInstantLitersPerHour(),
                t.effectiveCoolantC() > -100f ? String.format(Locale.US, "%.0f", t.effectiveCoolantC()) : "--",
                t.obdOilTempC > -100f ? String.format(Locale.US, "%.0f", t.obdOilTempC) : "--",
                t.oilWarmupState,
                t.effectiveVoltage() > 0f ? String.format(Locale.US, "%.1f", t.effectiveVoltage()) : "--",
                t.altStatus,
                t.tdiCoachStatus,
                t.turboHealth,
                t.estHp, t.estNm,
                t.effectiveInstantFuelL100() > 0f ? String.format(Locale.US, "%.1f", t.effectiveInstantFuelL100()) : "--",
                t.obdRailBar > 0f ? String.format(Locale.US, "%.0f", t.obdRailBar) : "--",
                t.obdMafGs > 0f ? String.format(Locale.US, "%.1f", t.obdMafGs) : "--",
                t.dpfRegenActive ? "REGEN ACTIVE!" : ("Idle (" + t.dpfRegenCount + " logged)"),
                dpfT > -40f ? String.format(Locale.US, "%.0f", dpfT) : "--",
                t.obdDpfDiffPressKpa > -900f ? String.format(Locale.US, "%.1f", t.obdDpfDiffPressKpa) : "--",
                t.dpfPassiveHint.isEmpty() ? (t.dpfAdvisorHint.isEmpty() ? t.dpfThermalZone() : t.dpfAdvisorHint) : t.dpfPassiveHint,
                t.best0100Sec > 0 ? String.format(Locale.US, "%.2fs", t.best0100Sec) : "--",
                t.best80120Sec > 0 ? String.format(Locale.US, "%.2fs", t.best80120Sec) : "--",
                t.bestQtrSec > 0 ? String.format(Locale.US, "%.2fs", t.bestQtrSec) : "--",
                t.bestBrakeDistM > 0 ? String.format(Locale.US, "%.1fm", t.bestBrakeDistM) : "--",
                t.calibratedTankLiters() > 0 ? String.format(Locale.US, "%.1f", t.calibratedTankLiters()) : "--",
                t.obdReadinessSummary,
                t.injectorStatus,
                !TextUtils.isEmpty(t.injDevCsv) ? t.injDevCsv : t.injBalanceStatus,
                t.dsgHealthSummary,
                t.bemSohSummary,
                t.dpfSootMassG >= 0f ? String.format(Locale.US, "%.1fg", t.dpfSootMassG) : "--",
                t.dpfOilAshL >= 0f ? String.format(Locale.US, "%.3fL", t.dpfOilAshL) : "--",
                t.glowHealthSummary,
                t.tpmsStatus,
                t.brakeDragStatus,
                t.egrSwirlStatus,
                t.activeDriverName,
                t.curbCamEnabled ? "ON" : "OFF",
                t.vntStatus,
                t.valetActive ? ("ARMED (" + t.valetAlerts + " alerts)") : "Off",
                t.activeTireSet, t.activeTireKm,
                !TextUtils.isEmpty(t.hazardAlert) ? ("\n" + t.hazardAlert) : "",
                !TextUtils.isEmpty(t.borderVignetteAlert) ? ("\n" + t.borderVignetteAlert) : "",
                t.obdMilOn ? "MIL ON" : "OK",
                dtcStr,
                t.buildCanWarningsSummary(),
                s != null ? s.odoSource : "Est",
                (s != null && s.bestOdoKm > 0) ? String.format(Locale.US, "%.0f", s.bestOdoKm)
                        : (t.canTotalMileageKm > 0 ? String.valueOf(t.canTotalMileageKm) : "--"),
                t.obdStatus));

        if (s != null) {
            tvCockpitTrip.setText(String.format(Locale.US,
                    "Current Trip (#%d %s) · Score %d/100\n"
                    + "Odo: %.0f -> %.0f km  (Trip: %.2f km)\n"
                    + "Drive: %dm (%.2f L)  |  Idle: %dm (%.2f L)  |  Total: %.2f L\n"
                    + "Today: %.1f km · %.2f L (%dm drv / %dm idle)\n"
                    + "All-Time: %.0f km · %.1f L (%d trips · %.1f L idle)",
                    s.tripId, s.active ? "ACTIVE" : "IDLE", s.drivingScore,
                    s.startOdoKm, s.endOdoKm, s.distanceKm,
                    s.driveSec / 60L, s.driveFuelLiters, s.idleSec / 60L, s.idleFuelLiters, s.fuelUsedLiters,
                    s.todayKm, s.todayFuelLiters, s.todayDriveSec / 60L, s.todayIdleSec / 60L,
                    s.totalKm, s.totalFuelLiters, s.totalTrips, s.totalIdleFuelLiters));
        }
        String[] ips = AssistantHttpServer.resolveIps();
        String fbInfo = FirebaseCloudClient.isSignedIn(this)
                ? (FirebaseCloudClient.getEmail(this) + " (" + FirebaseCloudClient.sLastCloudStatus + ")")
                : "Not signed in (tap '☁️ Cloud Login' below)";
        tvCockpitDiag.setText(
                "GPS: " + HeadunitMasterService.sLastGpsStatus + "\n"
                + "Firebase Cloud: " + fbInfo + "\n"
                + "4G Cloud Relay: " + t.remoteRelayStatus + " (Key: " + t.remoteKey + ")\n"
                + "HTTP API: http://" + ips[0] + ":48112  "
                + (TextUtils.isEmpty(ips[1]) ? "" : "| Tailscale: " + ips[1]));
    }

    private void refreshTrips() {
        if (service == null || service.getTripDb() == null) return;
        TripDatabase db = service.getTripDb();
        TripDatabase.GarageSummary g = db.getGarageSummary(HeadunitMasterService.TELEMETRY);
        StringBuilder sb = new StringBuilder();
        String sym = HeadunitMasterService.TELEMETRY.currencySymbol;
        sb.append(String.format(Locale.US,
                "GARAGE SUMMARY: Avg %.2f L/100km | Refuels %d (%.1f L, %.2f %s) | Service %.2f %s | Cost/km %.2f %s\n",
                g.avgL100, g.refuelCount, g.totalLiters, g.totalFuelCost, sym, g.totalServiceCost, sym, g.totalCostPerKm, sym));
        if (!TextUtils.isEmpty(g.nextServiceTitle)) {
            sb.append(String.format(Locale.US, "NEXT SERVICE: %s (in %.0f km)\n", g.nextServiceTitle, g.nextServiceKmLeft));
        }
        sb.append("--------------------------------------------------------------------------------\n");
        JSONArray arr = db.listTripsJson(5000);
        if (drivingCalendar != null) {
            JSONObject gar = db.getGarageJson(HeadunitMasterService.TELEMETRY);
            double calOdo = g.latestOdometerKm;
            TripDatabase.ActiveTripSummary liveS = db.getSummary(HeadunitMasterService.TELEMETRY);
            if (liveS != null && liveS.bestOdoKm > calOdo) calOdo = liveS.bestOdoKm;
            if (HeadunitMasterService.TELEMETRY.canTotalMileageKm > calOdo) calOdo = HeadunitMasterService.TELEMETRY.canTotalMileageKm;
            drivingCalendar.setData(
                    arr,
                    gar != null ? gar.optJSONArray("refuels") : null,
                    gar != null ? gar.optJSONArray("expenses") : null,
                    calOdo,
                    sym);
        }
        java.text.SimpleDateFormat ymFmt = new java.text.SimpleDateFormat("yyyy · MMMM", Locale.US);
        java.text.SimpleDateFormat dayFmt = new java.text.SimpleDateFormat("yyyy-MM-dd (EEE)", Locale.US);
        String curYm = "", curDay = "";
        for (int i = 0; i < arr.length(); i++) {
            JSONObject o = arr.optJSONObject(i);
            if (o == null) continue;
            Date dt = new Date(o.optLong("startMs"));
            String ym = ymFmt.format(dt);
            String day = dayFmt.format(dt);
            if (!ym.equals(curYm)) {
                curYm = ym;
                sb.append("\n=== ").append(ym).append(" ===\n");
            }
            if (!day.equals(curDay)) {
                curDay = day;
                sb.append("  -- ").append(day).append(" --\n");
            }
            boolean isImport = "Import".equalsIgnoreCase(o.optString("odoSource", ""));
            if (isImport) {
                sb.append(String.format(Locale.US, "  [Daily Import]  %.1f km\n", o.optDouble("distanceKm")));
            } else {
                sb.append(String.format(Locale.US,
                        "  #%d  %s  |  %.2f km (Odo %.0f->%.0f km %s)  |  %.2f L (Drv %dm/%.2fL · Idl %dm/%.2fL)  |  Score %d  |  %.1f L/100 %s\n",
                        o.optLong("id"), logFmt.format(dt),
                        o.optDouble("distanceKm"), o.optDouble("startOdoKm"), o.optDouble("endOdoKm"),
                        o.optString("odoSource", ""),
                        o.optDouble("fuelLiters"), o.optLong("driveSec") / 60L, o.optDouble("driveFuelL"),
                        o.optLong("idleSec") / 60L, o.optDouble("idleFuelL"),
                        o.optInt("drivingScore", 100), o.optDouble("avgFuel"),
                        o.optBoolean("active") ? "[ACTIVE]" : ""));
            }
        }
        if (arr.length() == 0) sb.append("No trips logged yet. Drives start recording automatically offline.\n");

        JSONObject dpf = db.getDpfSummaryJson(HeadunitMasterService.TELEMETRY, 0L);
        JSONArray regs = dpf.optJSONArray("regens");
        sb.append("\n---------------- DPF REGENERATION HISTORY ----------------\n");
        if (regs != null && regs.length() > 0) {
            for (int i = 0; i < Math.min(15, regs.length()); i++) {
                JSONObject r = regs.optJSONObject(i);
                sb.append(String.format(Locale.US, "%s [%s] Odo %.0f->%.0f km (%.1f km · %d min · Peak %.0f°C) %s\n",
                        logFmt.format(new Date(r.optLong("startMs"))), r.optString("status"),
                        r.optDouble("startOdoKm"), r.optDouble("endOdoKm"),
                        r.optDouble("distanceKm"), r.optLong("durationSec") / 60L,
                        r.optDouble("peakTempC") > -40 ? r.optDouble("peakTempC") : 0.0,
                        r.optString("reason", "")));
            }
        } else {
            sb.append("No DPF regenerations logged yet.\n");
        }

        JSONObject dtc = db.getDtcSummaryJson(HeadunitMasterService.TELEMETRY, 0L);
        JSONArray dh = dtc.optJSONArray("history");
        sb.append("\n------------------- DTC & FAULT HISTORY ------------------\n");
        if (dh != null && dh.length() > 0) {
            for (int i = 0; i < Math.min(20, dh.length()); i++) {
                JSONObject h = dh.optJSONObject(i);
                sb.append(String.format(Locale.US, "%s [%s] %s @ %.0f km (%s)\n",
                        logFmt.format(new Date(h.optLong("ts"))), h.optString("status"),
                        h.optString("code"), h.optDouble("odometerKm"), h.optString("note", "")));
            }
        } else {
            sb.append("No DTC fault events logged yet.\n");
        }
        tvTripsText.setText(sb.toString());
    }

    private void refreshLogs() {
        if (service == null || service.getTripDb() == null) return;
        JSONArray arr = service.getTripDb().listEventLogsJson(250, 0L);
        StringBuilder sb = new StringBuilder();
        java.text.SimpleDateFormat ymFmt = new java.text.SimpleDateFormat("yyyy · MMMM", Locale.US);
        java.text.SimpleDateFormat dayFmt = new java.text.SimpleDateFormat("yyyy-MM-dd (EEE)", Locale.US);
        String curYm = "", curDay = "";
        for (int i = 0; i < arr.length(); i++) {
            JSONObject o = arr.optJSONObject(i);
            if (o == null) continue;
            Date dt = new Date(o.optLong("ts"));
            String ym = ymFmt.format(dt);
            String day = dayFmt.format(dt);
            if (!ym.equals(curYm)) { curYm = ym; sb.append("\n=== ").append(ym).append(" ===\n"); }
            if (!day.equals(curDay)) { curDay = day; sb.append("  -- ").append(day).append(" --\n"); }
            sb.append(String.format(Locale.US, "  %s [%s/%s] %s\n",
                    logFmt.format(dt), o.optString("level"), o.optString("tag"), o.optString("msg")));
        }
        if (arr.length() == 0) sb.append("No event logs recorded yet.");
        tvLogsText.setText(sb.toString());
    }

    private Button makeActionBtn(String text, int fill, int stroke) {
        Button b = new Button(this);
        b.setText(text); b.setAllCaps(false); b.setTextColor(UiKit.TEXT_PRIMARY);
        b.setTextSize(13); b.setTypeface(Typeface.DEFAULT_BOLD);
        b.setPadding(UiKit.dp(this, 12), 0, UiKit.dp(this, 12), 0);
        b.setBackground(UiKit.rippleRect(this, fill, 0x44FFFFFF, 10f, stroke, 1f));
        return b;
    }

    private void updateDialDisplay() {
        String num = dialBuffer.toString();
        tvDialInput.setText(num);
        if (service != null) {
            if (!TextUtils.isEmpty(num)) {
                List<PhoneStore.ContactItem> hits = service.getStore().searchContacts(num);
                if (!hits.isEmpty()) {
                    PhoneStore.ContactItem first = hits.get(0);
                    tvMatchHint.setText("Match: " + first.name + "  (" + first.number + ") — tap to fill");
                    tvMatchHint.setTag(first.number);
                    return;
                }
            } else {
                String last = service.getStore().getLastDialed();
                if (!TextUtils.isEmpty(last)) {
                    String ln = service.getStore().resolveName(last);
                    tvMatchHint.setText("Last dialed: " + (ln != null ? ln + " · " + last : last) + " (tap Call to redial)");
                    tvMatchHint.setTag(last);
                    return;
                }
            }
        }
        tvMatchHint.setText("");
        tvMatchHint.setTag(null);
    }

    private void refreshUi() {
        for (int i = 0; i < 4; i++) {
            boolean active = i == currentPhoneTab;
            phoneTabBtns[i].setBackground(UiKit.roundRect(this,
                    active ? UiKit.ACCENT_BLUE : UiKit.BG_CARD, 10f,
                    active ? UiKit.ACCENT_CYAN : UiKit.BORDER_SUBTLE, 1f));
        }
        if (service != null) {
            boolean connOk = service.isHfpConnected();
            String dev = service.getDeviceName();
            tvBtPill.setText(connOk ? (TextUtils.isEmpty(dev) ? "HFP CONNECTED" : dev) : "HFP WAITING");
            tvBtPill.setBackground(UiKit.roundRect(this, connOk ? UiKit.ACCENT_GREEN : UiKit.ACCENT_AMBER, 10f, 0, 0));
            tvStatusSub.setText(service.getStore().getContacts().size() + " contacts · "
                    + service.getStore().getFavorites().size() + " fav · Offline Logger & Bubbles ACTIVE (:48112)");
            btnSuppressStock.setText("Suppress Stock Small Popup: " + (service.getStore().isSuppressStockPopup() ? "ON" : "OFF"));
            tvVoipDiag.setText("Factory BT Phone replaced (com.nwd.android.phone).\n"
                    + "Unified persistent service handles HFP Dialer, VoIP Modal, Notification Bubbles,\n"
                    + "BT SPP RPC Tunnel, GPS Trips, CANbus/OBD2 & HTTP :48112.\n\n"
                    + "Listener: " + service.getLastVoipDebug());
        }
        etSearch.setVisibility(currentPhoneTab == TAB_CONTACTS ? View.VISIBLE : View.GONE);
        listView.setVisibility(currentPhoneTab == TAB_VOIP ? View.GONE : View.VISIBLE);
        voipPanel.setVisibility(currentPhoneTab == TAB_VOIP ? View.VISIBLE : View.GONE);

        updateDialDisplay();
        refreshList();
        if (currentPage == PAGE_COCKPIT) refreshCockpit();
        else if (currentPage == PAGE_TRIPS) refreshTrips();
        else if (currentPage == PAGE_LOGS) refreshLogs();
    }

    private void refreshList() {
        displayedRows.clear();
        if (service != null) {
            if (currentPhoneTab == TAB_FAV) displayedRows.addAll(service.getStore().getFavorites());
            else if (currentPhoneTab == TAB_CONTACTS) displayedRows.addAll(service.getStore().searchContacts(etSearch.getText().toString()));
            else if (currentPhoneTab == TAB_RECENTS) displayedRows.addAll(service.getStore().getRecents());
        }
        rowAdapter.notifyDataSetChanged();
    }

    private class RowAdapter extends BaseAdapter {
        @Override public int getCount() { return displayedRows.isEmpty() && currentPhoneTab != TAB_VOIP ? 1 : displayedRows.size(); }
        @Override public Object getItem(int pos) { return displayedRows.isEmpty() ? null : displayedRows.get(pos); }
        @Override public long getItemId(int pos) { return pos; }

        @Override public View getView(final int pos, View convertView, ViewGroup parent) {
            Context c = MainActivity.this;
            if (displayedRows.isEmpty()) {
                TextView empty = new TextView(c);
                empty.setTextColor(UiKit.TEXT_MUTED); empty.setTextSize(14); empty.setGravity(Gravity.CENTER);
                empty.setPadding(UiKit.dp(c, 20), UiKit.dp(c, 36), UiKit.dp(c, 20), UiKit.dp(c, 36));
                empty.setText(currentPhoneTab == TAB_FAV ? "No favorite contacts yet.\nOpen Contacts tab and tap ★ to pin."
                        : (currentPhoneTab == TAB_CONTACTS ? "No contacts synced yet.\nTap VoIP / Setup -> Sync Contacts." : "No recent calls yet."));
                return empty;
            }
            LinearLayout row = new LinearLayout(c);
            row.setOrientation(LinearLayout.HORIZONTAL); row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(UiKit.dp(c, 12), UiKit.dp(c, 9), UiKit.dp(c, 12), UiKit.dp(c, 9));
            row.setBackground(UiKit.rippleRect(c, UiKit.BG_CARD, 0x3338BDF8, 12f, UiKit.BORDER_SUBTLE, 1f));
            Object obj = displayedRows.get(pos);
            if (obj instanceof PhoneStore.ContactItem) bindContactRow(row, (PhoneStore.ContactItem) obj, currentPhoneTab == TAB_FAV, pos);
            else if (obj instanceof PhoneStore.RecentItem) bindRecentRow(row, (PhoneStore.RecentItem) obj);
            return row;
        }

        private void bindContactRow(LinearLayout row, final PhoneStore.ContactItem item, final boolean isFavTab, final int favIdx) {
            Context c = MainActivity.this;
            TextView av = new TextView(c);
            av.setText(item.initials); av.setGravity(Gravity.CENTER); av.setTextColor(0xFFFFFFFF);
            av.setTypeface(Typeface.DEFAULT_BOLD); av.setTextSize(14);
            av.setBackground(UiKit.circle(c, item.badgeColor, 0, 0));
            LinearLayout.LayoutParams avLp = new LinearLayout.LayoutParams(UiKit.dp(c, 40), UiKit.dp(c, 40));
            avLp.rightMargin = UiKit.dp(c, 10); row.addView(av, avLp);

            LinearLayout col = new LinearLayout(c); col.setOrientation(LinearLayout.VERTICAL);
            TextView t1 = new TextView(c); t1.setText(item.name); t1.setTextColor(UiKit.TEXT_PRIMARY); t1.setTextSize(14); t1.setTypeface(Typeface.DEFAULT_BOLD); t1.setSingleLine(true); col.addView(t1);
            TextView t2 = new TextView(c); t2.setText(item.number); t2.setTextColor(UiKit.TEXT_SECONDARY); t2.setTextSize(12); t2.setSingleLine(true); col.addView(t2);
            row.addView(col, new LinearLayout.LayoutParams(0, -2, 1f));

            Button btnStar = new Button(c);
            boolean fav = service != null && service.getStore().isFavorite(item.number);
            btnStar.setText(isFavTab ? "✕" : (fav ? "★" : "☆")); btnStar.setTextSize(17);
            btnStar.setTextColor(isFavTab ? UiKit.ACCENT_RED : (fav ? UiKit.ACCENT_AMBER : UiKit.TEXT_MUTED));
            btnStar.setBackground(UiKit.rippleCircle(c, 0xFF1F2B3D, 0, 0));
            btnStar.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    if (service == null) return;
                    if (isFavTab) service.getStore().removeFavorite(favIdx);
                    else {
                        boolean added = service.getStore().toggleFavorite(item);
                        Toast.makeText(MainActivity.this, added ? "Pinned: " + item.name : "Unpinned", Toast.LENGTH_SHORT).show();
                    }
                    refreshUi();
                }
            });
            LinearLayout.LayoutParams stLp = new LinearLayout.LayoutParams(UiKit.dp(c, 38), UiKit.dp(c, 38));
            stLp.rightMargin = UiKit.dp(c, 6); row.addView(btnStar, stLp);
            row.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { if (service != null) service.dialNumber(item.number); } });
        }

        private void bindRecentRow(LinearLayout row, final PhoneStore.RecentItem r) {
            Context c = MainActivity.this;
            TextView icon = new TextView(c);
            int colTint = r.callType == PhoneStore.TYPE_OUTGOING ? UiKit.ACCENT_CYAN : (r.callType == PhoneStore.TYPE_MISSED ? UiKit.ACCENT_RED : UiKit.ACCENT_GREEN);
            icon.setText(r.callType == PhoneStore.TYPE_OUTGOING ? "↗" : "↙");
            icon.setTextColor(colTint); icon.setTextSize(17); icon.setGravity(Gravity.CENTER);
            icon.setBackground(UiKit.circle(c, 0xFF1F2B3D, colTint, 1f));
            LinearLayout.LayoutParams icLp = new LinearLayout.LayoutParams(UiKit.dp(c, 38), UiKit.dp(c, 38));
            icLp.rightMargin = UiKit.dp(c, 10); row.addView(icon, icLp);

            LinearLayout col = new LinearLayout(c); col.setOrientation(LinearLayout.VERTICAL);
            TextView t1 = new TextView(c); t1.setText(r.name); t1.setTextColor(UiKit.TEXT_PRIMARY); t1.setTextSize(14); t1.setTypeface(Typeface.DEFAULT_BOLD); t1.setSingleLine(true); col.addView(t1);
            TextView t2 = new TextView(c); t2.setText((TextUtils.isEmpty(r.number) ? r.appSource : r.number + " · " + r.appSource) + " · " + timeFmt.format(new Date(r.timestampMs)));
            t2.setTextColor(UiKit.TEXT_SECONDARY); t2.setTextSize(11); t2.setSingleLine(true); col.addView(t2);
            row.addView(col, new LinearLayout.LayoutParams(0, -2, 1f));

            if (!TextUtils.isEmpty(r.number) && !"10000000".equals(r.number)) {
                row.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { if (service != null) service.dialNumber(r.number); } });
            }
        }
    }
}
