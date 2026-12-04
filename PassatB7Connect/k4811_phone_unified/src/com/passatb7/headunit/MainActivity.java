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
    private TextView tvCockpitLive, tvCockpitDsg, tvCockpitTrip, tvCockpitDiag, tvCockpitSys;
    private TextView tvTripsText, tvLogsText, tvSettingsSummary;
    private DrivingCalendarView drivingCalendar;
    private EditText etSearch;
    private ListView listView;
    private LinearLayout voipPanel;
    private Button btnSuppressStock;
    private Button btnCockpitHud, btnCockpitTts, btnCockpitCurb, btnCockpitValet;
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
        title.setText("PASSAT B7  ·  DRIVER CONSOLE");
        title.setTextColor(UiKit.TEXT_PRIMARY);
        title.setTextSize(16);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        titleCol.addView(title);

        tvStatusSub = new TextView(this);
        tvStatusSub.setText("Phone, trip tracker & vehicle health ready");
        tvStatusSub.setTextColor(UiKit.TEXT_SECONDARY);
        tvStatusSub.setTextSize(12);
        titleCol.addView(tvStatusSub);
        header.addView(titleCol, new LinearLayout.LayoutParams(0, -2, 1f));

        String[] pageTitles = {"Phone", "Drive", "Trips & Fuel", "Settings"};
        for (int i = 0; i < 4; i++) {
            final int pIdx = i;
            Button b = makeActionBtn(pageTitles[i], UiKit.BG_CARD, UiKit.BORDER_SUBTLE);
            b.setTextSize(13);
            b.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) { switchPage(pIdx); }
            });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, UiKit.dp(this, 44));
            lp.leftMargin = UiKit.dp(this, 6);
            header.addView(b, lp);
            topNavBtns[i] = b;
        }

        tvBtPill = new TextView(this);
        tvBtPill.setText("BT Waiting");
        tvBtPill.setTextSize(12);
        tvBtPill.setTypeface(Typeface.DEFAULT_BOLD);
        tvBtPill.setTextColor(0xFFFFFFFF);
        tvBtPill.setPadding(UiKit.dp(this, 12), UiKit.dp(this, 8), UiKit.dp(this, 12), UiKit.dp(this, 8));
        tvBtPill.setBackground(UiKit.roundRect(this, UiKit.ACCENT_AMBER, 12f, 0, 0));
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
        leftCard.addView(tabRow, new LinearLayout.LayoutParams(-1, UiKit.dp(this, 44)));

        String[] tabNames = {"Favorites", "Contacts", "Recent", "Setup"};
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

        Button btnPerm = makeActionBtn("System Permissions", 0xFF1F2B3D, UiKit.BORDER_SUBTLE);
        btnPerm.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (!Settings.canDrawOverlays(MainActivity.this)) {
                    startActivity(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:" + getPackageName())));
                } else {
                    startActivity(new Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS));
                }
            }
        });
        LinearLayout.LayoutParams p2 = new LinearLayout.LayoutParams(0, UiKit.dp(this, 44), 1f);
        p2.leftMargin = UiKit.dp(this, 8);
        row1.addView(btnPerm, p2);
        LinearLayout.LayoutParams r1Lp = new LinearLayout.LayoutParams(-1, -2);
        r1Lp.topMargin = UiKit.dp(this, 10);
        panel.addView(row1, r1Lp);

        Button btnPreview = makeActionBtn("Preview Call & Message Popups", UiKit.ACCENT_BLUE, UiKit.ACCENT_CYAN);
        btnPreview.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (service != null) {
                    service.previewMessengerIncomingCall();
                    service.previewNotificationBubble();
                }
            }
        });
        LinearLayout.LayoutParams p3 = new LinearLayout.LayoutParams(-1, UiKit.dp(this, 46));
        p3.topMargin = UiKit.dp(this, 8);
        panel.addView(btnPreview, p3);

        btnSuppressStock = makeActionBtn("Hide Factory Popup: ON", 0xFF1F2B3D, UiKit.BORDER_SUBTLE);
        btnSuppressStock.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (service != null) {
                    service.getStore().setSuppressStockPopup(!service.getStore().isSuppressStockPopup());
                    refreshUi();
                }
            }
        });
        LinearLayout.LayoutParams p4 = new LinearLayout.LayoutParams(-1, UiKit.dp(this, 44));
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

        // Left Card: Hero Driving & Engine Systems
        ScrollView leftScroll = new ScrollView(this);
        LinearLayout left = new LinearLayout(this);
        left.setOrientation(LinearLayout.VERTICAL);
        left.setPadding(UiKit.dp(this, 16), UiKit.dp(this, 14), UiKit.dp(this, 16), UiKit.dp(this, 14));
        left.setBackground(UiKit.roundRect(this, UiKit.BG_PANEL, 16f, UiKit.BORDER_SUBTLE, 1f));
        leftScroll.addView(left, new LinearLayout.LayoutParams(-1, -2));
        LinearLayout.LayoutParams lp1 = new LinearLayout.LayoutParams(0, -1, 1f);
        lp1.rightMargin = UiKit.dp(this, 10);
        cards.addView(leftScroll, lp1);

        tvCockpitDsg = new TextView(this);
        tvCockpitDsg.setTextColor(UiKit.ACCENT_CYAN);
        tvCockpitDsg.setTextSize(21);
        tvCockpitDsg.setTypeface(Typeface.DEFAULT_BOLD);
        left.addView(tvCockpitDsg);

        tvCockpitLive = new TextView(this);
        tvCockpitLive.setTextColor(UiKit.TEXT_PRIMARY);
        tvCockpitLive.setTextSize(15);
        tvCockpitLive.setLineSpacing(UiKit.dp(this, 3), 1f);
        tvCockpitLive.setPadding(0, UiKit.dp(this, 10), 0, 0);
        left.addView(tvCockpitLive);

        tvCockpitSys = new TextView(this);
        tvCockpitSys.setTextColor(UiKit.TEXT_SECONDARY);
        tvCockpitSys.setTextSize(13);
        tvCockpitSys.setLineSpacing(UiKit.dp(this, 3), 1f);
        tvCockpitSys.setPadding(0, UiKit.dp(this, 10), 0, 0);
        left.addView(tvCockpitSys);

        // Right Card: Active Trip, Today & Vehicle Connectivity
        ScrollView rightScroll = new ScrollView(this);
        LinearLayout right = new LinearLayout(this);
        right.setOrientation(LinearLayout.VERTICAL);
        right.setPadding(UiKit.dp(this, 16), UiKit.dp(this, 14), UiKit.dp(this, 16), UiKit.dp(this, 14));
        right.setBackground(UiKit.roundRect(this, UiKit.BG_PANEL, 16f, UiKit.BORDER_SUBTLE, 1f));
        rightScroll.addView(right, new LinearLayout.LayoutParams(-1, -2));
        cards.addView(rightScroll, new LinearLayout.LayoutParams(0, -1, 1f));

        tvCockpitTrip = new TextView(this);
        tvCockpitTrip.setTextColor(UiKit.TEXT_PRIMARY);
        tvCockpitTrip.setTextSize(15);
        tvCockpitTrip.setLineSpacing(UiKit.dp(this, 3), 1f);
        right.addView(tvCockpitTrip);

        tvCockpitDiag = new TextView(this);
        tvCockpitDiag.setTextColor(UiKit.TEXT_SECONDARY);
        tvCockpitDiag.setTextSize(13);
        tvCockpitDiag.setLineSpacing(UiKit.dp(this, 3), 1f);
        tvCockpitDiag.setPadding(0, UiKit.dp(this, 12), 0, 0);
        right.addView(tvCockpitDiag);

        // Bottom Controls: 2 comfortable automotive rows (46dp high) instead of 11 cramped buttons
        LinearLayout row1 = new LinearLayout(this);
        row1.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams r1Lp = new LinearLayout.LayoutParams(-1, UiKit.dp(this, 46));
        r1Lp.topMargin = UiKit.dp(this, 10);
        page.addView(row1, r1Lp);

        Button btnFinishTrip = makeActionBtn("End Current Trip", 0xFF1F2B3D, UiKit.BORDER_SUBTLE);
        btnFinishTrip.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (service != null && service.getTripDb() != null) {
                    service.getTripDb().finishActiveTrip(HeadunitMasterService.TELEMETRY);
                    Toast.makeText(MainActivity.this, "Trip saved", Toast.LENGTH_SHORT).show();
                    refreshCockpit();
                }
            }
        });
        row1.addView(btnFinishTrip, new LinearLayout.LayoutParams(0, -1, 1f));

        LinearLayout.LayoutParams ftLp = new LinearLayout.LayoutParams(0, -1, 1f);
        ftLp.leftMargin = UiKit.dp(this, 8);

        Button btnScanDtc = makeActionBtn("Check Faults", 0xFF7C2D12, 0xFFF59E0B);
        btnScanDtc.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (service != null && service.getObdMonitor() != null) {
                    service.getObdMonitor().requestDtcScan();
                    Toast.makeText(MainActivity.this, "Vehicle fault scan started", Toast.LENGTH_SHORT).show();
                }
            }
        });
        row1.addView(btnScanDtc, ftLp);

        Button btnMarkDpf = makeActionBtn("Log DPF Regen", 0xFF14532D, 0xFF22C55E);
        btnMarkDpf.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (service != null && service.getTripDb() != null) {
                    service.getTripDb().markManualRegen(HeadunitMasterService.TELEMETRY, "log");
                    Toast.makeText(MainActivity.this, "DPF cleaning logged", Toast.LENGTH_SHORT).show();
                    refreshCockpit();
                }
            }
        });
        row1.addView(btnMarkDpf, ftLp);

        btnCockpitValet = makeActionBtn("Valet Mode: OFF", 0xFF4C1D95, 0xFFA78BFA);
        btnCockpitValet.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (service != null && service.getTripDb() != null) {
                    boolean next = !HeadunitMasterService.TELEMETRY.valetActive;
                    service.getTripDb().setValetMode(next, HeadunitMasterService.TELEMETRY);
                    Toast.makeText(MainActivity.this, next ? "Valet alerts turned on" : "Valet alerts turned off", Toast.LENGTH_SHORT).show();
                    refreshCockpit();
                }
            }
        });
        row1.addView(btnCockpitValet, ftLp);

        LinearLayout row2 = new LinearLayout(this);
        row2.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams r2Lp = new LinearLayout.LayoutParams(-1, UiKit.dp(this, 46));
        r2Lp.topMargin = UiKit.dp(this, 8);
        page.addView(row2, r2Lp);

        btnCockpitHud = makeActionBtn("Floating HUD: OFF", 0xFF0F766E, 0xFF2DD4BF);
        btnCockpitHud.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (service != null) {
                    boolean on = service.toggleHud();
                    Toast.makeText(MainActivity.this, on ? "Floating HUD on" : "Floating HUD off", Toast.LENGTH_SHORT).show();
                    refreshCockpit();
                }
            }
        });
        row2.addView(btnCockpitHud, new LinearLayout.LayoutParams(0, -1, 1f));

        btnCockpitTts = makeActionBtn("Voice Alerts: ON", 0xFF1E293B, UiKit.BORDER_SUBTLE);
        btnCockpitTts.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (service != null) {
                    boolean on = service.toggleTts();
                    Toast.makeText(MainActivity.this, on ? "Voice alerts on" : "Voice alerts muted", Toast.LENGTH_SHORT).show();
                    refreshCockpit();
                }
            }
        });
        row2.addView(btnCockpitTts, ftLp);

        btnCockpitCurb = makeActionBtn("Curb Cam: OFF", 0xFF155E75, 0xFF22D3EE);
        btnCockpitCurb.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (service != null) {
                    boolean on = service.toggleCurbCam();
                    Toast.makeText(MainActivity.this, on ? "Auto curb camera on" : "Auto curb camera off", Toast.LENGTH_SHORT).show();
                    refreshCockpit();
                }
            }
        });
        row2.addView(btnCockpitCurb, ftLp);

        Button btnBrief = makeActionBtn("Speak Summary", 0xFF1E3A8A, 0xFF60A5FA);
        btnBrief.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (service != null) {
                    String txt = service.speakVoiceBrief();
                    Toast.makeText(MainActivity.this, TextUtils.isEmpty(txt) ? "Voice alerts are muted" : txt, Toast.LENGTH_LONG).show();
                }
            }
        });
        row2.addView(btnBrief, ftLp);
        return page;
    }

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
        etPass.setInputType(android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD);
        etPass.setSingleLine(true);

        if (!signedIn) {
            box.addView(etEmail);
            box.addView(etPass);
        }

        if (signedIn) {
            LinearLayout actRow = new LinearLayout(this);
            actRow.setOrientation(LinearLayout.HORIZONTAL);
            Button bUp = makeActionBtn("Back Up All Data", UiKit.ACCENT_GREEN, 0xFF34D399);
            bUp.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    Toast.makeText(MainActivity.this, "Backing up trips and logs to cloud...", Toast.LENGTH_SHORT).show();
                    new Thread(new Runnable() {
                        @Override public void run() {
                            final JSONObject r = service != null ? FirebaseCloudClient.syncAllToCloudBlocking(
                                    MainActivity.this, service.getTripDb(), HeadunitMasterService.TELEMETRY, true) : null;
                            uiHandler.post(new Runnable() {
                                @Override public void run() {
                                    String msg = (r != null && r.optBoolean("ok"))
                                            ? ("Cloud backup complete (" + r.optInt("uploaded") + " items synced)")
                                            : ("Backup error: " + (r != null ? r.optString("error") : "Service offline"));
                                    Toast.makeText(MainActivity.this, msg, Toast.LENGTH_LONG).show();
                                    refreshCockpit();
                                }
                            });
                        }
                    }).start();
                }
            });
            actRow.addView(bUp, new LinearLayout.LayoutParams(0, UiKit.dp(this, 44), 1f));

            Button bDown = makeActionBtn("Restore from Cloud", UiKit.ACCENT_BLUE, UiKit.ACCENT_CYAN);
            bDown.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    Toast.makeText(MainActivity.this, "Restoring trips and logs from cloud...", Toast.LENGTH_SHORT).show();
                    new Thread(new Runnable() {
                        @Override public void run() {
                            final JSONObject r = service != null ? FirebaseCloudClient.restoreAllFromCloudBlocking(
                                    MainActivity.this, service.getTripDb(), HeadunitMasterService.TELEMETRY) : null;
                            uiHandler.post(new Runnable() {
                                @Override public void run() {
                                    String msg = (r != null && r.optBoolean("ok"))
                                            ? ("Restored " + r.optInt("restored") + " records from cloud")
                                            : ("Restore error: " + (r != null ? r.optString("error") : "Service offline"));
                                    Toast.makeText(MainActivity.this, msg, Toast.LENGTH_LONG).show();
                                    refreshUi();
                                }
                            });
                        }
                    }).start();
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
                            refreshCockpit();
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
        top.setGravity(Gravity.CENTER_VERTICAL);
        TextView hdr = new TextView(this);
        hdr.setText("Trip Calendar & Fuel History");
        hdr.setTextColor(UiKit.TEXT_PRIMARY); hdr.setTextSize(16); hdr.setTypeface(Typeface.DEFAULT_BOLD);
        top.addView(hdr, new LinearLayout.LayoutParams(0, -2, 1f));
        Button btnRef = makeActionBtn("Refresh", UiKit.ACCENT_BLUE, UiKit.ACCENT_CYAN);
        btnRef.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { refreshTrips(); } });
        top.addView(btnRef, new LinearLayout.LayoutParams(-2, UiKit.dp(this, 42)));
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
        tvTripsText.setTextSize(14);
        tvTripsText.setLineSpacing(UiKit.dp(this, 3), 1f);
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

        // Top Summary Card: Connectivity & System Status
        TextView hdr = new TextView(this);
        hdr.setText("Vehicle Settings, Connectivity & System Activity");
        hdr.setTextColor(UiKit.TEXT_PRIMARY); hdr.setTextSize(16); hdr.setTypeface(Typeface.DEFAULT_BOLD);
        page.addView(hdr);

        tvSettingsSummary = new TextView(this);
        tvSettingsSummary.setTextColor(UiKit.TEXT_SECONDARY);
        tvSettingsSummary.setTextSize(13);
        tvSettingsSummary.setLineSpacing(UiKit.dp(this, 2), 1f);
        tvSettingsSummary.setPadding(UiKit.dp(this, 12), UiKit.dp(this, 10), UiKit.dp(this, 12), UiKit.dp(this, 10));
        tvSettingsSummary.setBackground(UiKit.roundRect(this, UiKit.BG_CARD, 12f, UiKit.BORDER_SUBTLE, 1f));
        LinearLayout.LayoutParams sumLp = new LinearLayout.LayoutParams(-1, -2);
        sumLp.topMargin = UiKit.dp(this, 8);
        page.addView(tvSettingsSummary, sumLp);

        // Settings Action Row (46dp high automotive touch buttons)
        LinearLayout toolsRow = new LinearLayout(this);
        toolsRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams trLp = new LinearLayout.LayoutParams(-1, UiKit.dp(this, 46));
        trLp.topMargin = UiKit.dp(this, 8);
        page.addView(toolsRow, trLp);

        Button btnObd = makeActionBtn("OBD2 Adapter", UiKit.ACCENT_BLUE, UiKit.ACCENT_CYAN);
        btnObd.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { showObdPicker(); }
        });
        toolsRow.addView(btnObd, new LinearLayout.LayoutParams(0, -1, 1f));

        LinearLayout.LayoutParams tl = new LinearLayout.LayoutParams(0, -1, 1f);
        tl.leftMargin = UiKit.dp(this, 8);

        Button btnCloudLog = makeActionBtn("Cloud Backup", 0xFF9A3412, 0xFFFB923C);
        btnCloudLog.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { showHeadunitCloudDialog(); }
        });
        toolsRow.addView(btnCloudLog, tl);

        Button btnRelayKey = makeActionBtn("4G Pairing Key", 0xFF312E81, 0xFF818CF8);
        btnRelayKey.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { showRemoteRelayDialog(); }
        });
        toolsRow.addView(btnRelayKey, tl);

        Button btnOta = makeActionBtn("Updates & Reboot", 0xFF1F2B3D, UiKit.BORDER_SUBTLE);
        btnOta.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { showOtaRebootDialog(); }
        });
        toolsRow.addView(btnOta, tl);

        // Activity Log Controls Row
        LinearLayout logBar = new LinearLayout(this);
        logBar.setOrientation(LinearLayout.HORIZONTAL);
        logBar.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams lbLp = new LinearLayout.LayoutParams(-1, UiKit.dp(this, 42));
        lbLp.topMargin = UiKit.dp(this, 10);
        page.addView(logBar, lbLp);

        TextView logTitle = new TextView(this);
        logTitle.setText("Activity Log");
        logTitle.setTextColor(UiKit.TEXT_PRIMARY);
        logTitle.setTextSize(14);
        logTitle.setTypeface(Typeface.DEFAULT_BOLD);
        logBar.addView(logTitle, new LinearLayout.LayoutParams(0, -2, 1f));

        Button btnAdb = makeActionBtn("Wi-Fi Debug", 0xFF164E63, UiKit.ACCENT_CYAN);
        btnAdb.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                Toast.makeText(MainActivity.this, "Starting wireless debug...", Toast.LENGTH_SHORT).show();
                new Thread(new Runnable() {
                    @Override public void run() {
                        final JSONObject r = GitHubUpdater.enableWifiAdb();
                        if (service != null && service.getTripDb() != null) {
                            service.getTripDb().logEvent("INFO", "SYS", "Wi-Fi debug toggled (ok=" + (r != null && r.optBoolean("ok")) + ")");
                        }
                        uiHandler.post(new Runnable() {
                            @Override public void run() {
                                boolean ok = r != null && r.optBoolean("ok");
                                String[] ips = AssistantHttpServer.resolveIps();
                                Toast.makeText(MainActivity.this,
                                        ok ? ("Wi-Fi debug ready at " + ips[0] + ":5555") : "Could not enable Wi-Fi debug (root access needed)",
                                        Toast.LENGTH_LONG).show();
                                refreshLogs();
                            }
                        });
                    }
                }).start();
            }
        });
        logBar.addView(btnAdb, new LinearLayout.LayoutParams(-2, UiKit.dp(this, 40)));

        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(-2, UiKit.dp(this, 40));
        clp.leftMargin = UiKit.dp(this, 8);

        Button btnRef = makeActionBtn("Refresh", UiKit.ACCENT_BLUE, UiKit.ACCENT_CYAN);
        btnRef.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { refreshLogs(); } });
        logBar.addView(btnRef, clp);

        Button btnClr = makeActionBtn("Clear Logs", 0xFF3A1F28, UiKit.ACCENT_RED);
        btnClr.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (service != null && service.getTripDb() != null) service.getTripDb().clearLogs();
                refreshLogs();
            }
        });
        logBar.addView(btnClr, clp);

        ScrollView sv = new ScrollView(this);
        tvLogsText = new TextView(this);
        tvLogsText.setTextColor(0xFFCBD5E1);
        tvLogsText.setTextSize(12);
        tvLogsText.setTypeface(Typeface.MONOSPACE);
        tvLogsText.setPadding(0, UiKit.dp(this, 8), 0, UiKit.dp(this, 10));
        sv.addView(tvLogsText);
        page.addView(sv, new LinearLayout.LayoutParams(-1, 0, 1f));
        return page;
    }

    private void showOtaRebootDialog() {
        final String buildInfo = "Installed Version: v" + GitHubUpdater.getInstalledVersionName(this)
                + " · " + com.passatb7.BuildStamp.BUILD_DATE;
        final TextView tv = new TextView(this);
        tv.setTextColor(0xFFE2E8F0);
        tv.setTextSize(14);
        tv.setPadding(UiKit.dp(this, 18), UiKit.dp(this, 12), UiKit.dp(this, 18), UiKit.dp(this, 12));
        tv.setText(buildInfo + "\nChecking for software updates...");

        final AlertDialog dlg = new AlertDialog.Builder(this)
                .setTitle("Headunit Software Updates")
                .setView(tv)
                .setPositiveButton("Install Update", new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface d, int w) {
                        Toast.makeText(MainActivity.this, "Downloading update...", Toast.LENGTH_SHORT).show();
                        new Thread(new Runnable() {
                            @Override public void run() {
                                final JSONObject res = GitHubUpdater.downloadAndInstall(
                                        MainActivity.this, service != null ? service.getTripDb() : null);
                                uiHandler.post(new Runnable() {
                                    @Override public void run() {
                                        if (res != null && res.optBoolean("ok")) {
                                            new AlertDialog.Builder(MainActivity.this)
                                                    .setTitle("Update Ready")
                                                    .setMessage(res.optString("method", "Update ready to install.") + "\n\nRestart the headunit now to finish updating?")
                                                    .setPositiveButton("Restart Now", new DialogInterface.OnClickListener() {
                                                        @Override public void onClick(DialogInterface d2, int w2) {
                                                            GitHubUpdater.rebootHeadunitDelayed();
                                                        }
                                                    })
                                                    .setNegativeButton("Later", null)
                                                    .show();
                                        } else {
                                            Toast.makeText(MainActivity.this,
                                                    "Update failed: " + (res != null ? res.optString("error") : "error"),
                                                    Toast.LENGTH_LONG).show();
                                        }
                                        refreshLogs();
                                    }
                                });
                            }
                        }).start();
                    }
                })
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

        new Thread(new Runnable() {
            @Override public void run() {
                final JSONObject chk = GitHubUpdater.checkForUpdate(MainActivity.this);
                uiHandler.post(new Runnable() {
                    @Override public void run() {
                        if (chk != null && chk.optBoolean("ok")) {
                            boolean avail = chk.optBoolean("updateAvailable", false);
                            boolean staged = chk.optBoolean("stagedPendingReboot", false);
                            String rVer = chk.optString("remoteVersion", chk.optString("releaseTag", "--"));
                            String statusLine = staged
                                    ? ("v" + rVer + " downloaded — restart headunit to apply")
                                    : (avail ? ("New version v" + rVer + " available") : "Your software is up to date");
                            tv.setText(buildInfo
                                    + "\nLatest Release: v" + rVer + " ("
                                    + (chk.optLong("size", 0L) / 1024L) + " KB)"
                                    + "\nStatus: " + statusLine);
                        } else {
                            tv.setText(buildInfo + "\nUpdate check: " + (chk != null ? chk.optString("error") : "Offline"));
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
        tvScan.setText("Searching for Bluetooth OBD2 adapters nearby...");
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
                            labels.add((ble ? "[Direct BLE] " : "[Paired] ") + nm + " (" + addr + ")");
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
                        labels.add(pos, (looksObd ? "★ [OBD2 BLE] " : "[BLE] ") + fName + " (" + addr + ", " + rssi + " dBm)");
                        adapter.notifyDataSetChanged();
                        tvScan.setText("Found " + macs.size() + " devices — tap your OBD2 adapter to connect.");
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
                .setTitle("OBD2 Adapter Connection")
                .setView(box)
                .setNegativeButton("Close", null)
                .setNeutralButton("Disconnect OBD2", new DialogInterface.OnClickListener() {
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
                : (!TextUtils.isEmpty(t.obdDtcPending) ? ("Pending: " + t.obdDtcPending) : "No Faults");

        String gearLabel = g > 0 ? ("Gear D" + g) : (TextUtils.isEmpty(hint) ? "Parked" : hint);
        String instFuel = t.effectiveInstantFuelL100() > 0f ? String.format(Locale.US, "%.1f L/100", t.effectiveInstantFuelL100()) : "-- L/100";
        String tankStr = t.calibratedTankLiters() > 0 ? String.format(Locale.US, "%.1f L", t.calibratedTankLiters()) : "-- L";
        tvCockpitDsg.setText(String.format(Locale.US, "%.0f km/h  ·  %s  ·  %s  ·  Tank %s",
                t.effectiveSpeedKmh(), gearLabel, instFuel, tankStr));

        tvCockpitLive.setText(String.format(Locale.US,
                "RPM: %s   ·   Fuel Flow: %.2f L/h   ·   Coach: %s\n"
                + "Coolant: %s °C   ·   Oil: %s °C (%s)   ·   Battery: %s V (%s)\n"
                + "Output: %.0f HP / %.0f Nm   ·   Turbo: %s   ·   Rail: %s bar\n"
                + "DPF Filter: %s   ·   Exhaust Temp: %s °C   ·   Soot: %s · Ash: %s\n"
                + "Best Performance: 0-100 %s · 80-120 %s · Brake %s\n"
                + "Odometer: %s km   ·   OBD2: %s   ·   Faults: %s",
                t.effectiveRpm() >= 0 ? String.valueOf(t.effectiveRpm()) : "--",
                t.computeInstantLitersPerHour(),
                t.tdiCoachStatus,
                t.effectiveCoolantC() > -100f ? String.format(Locale.US, "%.0f", t.effectiveCoolantC()) : "--",
                t.obdOilTempC > -100f ? String.format(Locale.US, "%.0f", t.obdOilTempC) : "--",
                t.oilWarmupState,
                t.effectiveVoltage() > 0f ? String.format(Locale.US, "%.1f", t.effectiveVoltage()) : "--",
                t.altStatus,
                t.estHp, t.estNm, t.turboHealth,
                t.obdRailBar > 0f ? String.format(Locale.US, "%.0f", t.obdRailBar) : "--",
                t.dpfRegenActive ? "Cleaning Active" : ("Normal (" + t.dpfRegenCount + " logged)"),
                dpfT > -40f ? String.format(Locale.US, "%.0f", dpfT) : "--",
                t.dpfSootMassG >= 0f ? String.format(Locale.US, "%.1fg", t.dpfSootMassG) : "--",
                t.dpfOilAshL >= 0f ? String.format(Locale.US, "%.3fL", t.dpfOilAshL) : "--",
                t.best0100Sec > 0 ? String.format(Locale.US, "%.2fs", t.best0100Sec) : "--",
                t.best80120Sec > 0 ? String.format(Locale.US, "%.2fs", t.best80120Sec) : "--",
                t.bestBrakeDistM > 0 ? String.format(Locale.US, "%.1fm", t.bestBrakeDistM) : "--",
                (s != null && s.bestOdoKm > 0) ? String.format(Locale.US, "%.0f", s.bestOdoKm)
                        : (t.canTotalMileageKm > 0 ? String.valueOf(t.canTotalMileageKm) : "--"),
                t.obdStatus,
                dtcStr));

        if (tvCockpitSys != null) {
            String alerts = "";
            if (!TextUtils.isEmpty(t.hazardAlert)) alerts += "\n" + t.hazardAlert;
            if (!TextUtils.isEmpty(t.borderVignetteAlert)) alerts += "\n" + t.borderVignetteAlert;
            tvCockpitSys.setText(String.format(Locale.US,
                    "Systems & Health\n"
                    + "Transmission: %s   ·   Injectors: %s\n"
                    + "Battery Monitor: %s   ·   Glow/Crank: %s\n"
                    + "Intake & Swirl: %s   ·   Tires (%s): %.0f km\n"
                    + "Driver: %s   ·   TPMS: %s   ·   CAN Warnings: %s%s",
                    t.dsgHealthSummary, t.injectorStatus,
                    t.bemSohSummary, t.glowHealthSummary,
                    t.egrSwirlStatus, t.activeTireSet, t.activeTireKm,
                    t.activeDriverName, t.tpmsStatus, t.buildCanWarningsSummary(), alerts));
        }

        if (s != null) {
            tvCockpitTrip.setText(String.format(Locale.US,
                    "Trip #%d (%s)   ·   Eco Score %d/100\n"
                    + "Trip Distance: %.2f km   (Odo %.0f -> %.0f km)\n"
                    + "Drive: %d min (%.2f L)   ·   Idle: %d min (%.2f L)   ·   Used: %.2f L\n"
                    + "Today: %.1f km · %.2f L   (%d min drive / %d min idle)\n"
                    + "Lifetime Total: %.0f km · %.1f L (%d trips)",
                    s.tripId, s.active ? "Recording" : "Standby", s.drivingScore,
                    s.distanceKm, s.startOdoKm, s.endOdoKm,
                    s.driveSec / 60L, s.driveFuelLiters, s.idleSec / 60L, s.idleFuelLiters, s.fuelUsedLiters,
                    s.todayKm, s.todayFuelLiters, s.todayDriveSec / 60L, s.todayIdleSec / 60L,
                    s.totalKm, s.totalFuelLiters, s.totalTrips));
        }

        String fbInfo = FirebaseCloudClient.isSignedIn(this)
                ? (FirebaseCloudClient.getEmail(this) + " (" + FirebaseCloudClient.sLastCloudStatus + ")")
                : "Not signed in (open Settings -> Cloud Backup)";
        String relayConfigured = !TextUtils.isEmpty(t.remoteKey) ? "Paired" : "Not Set";
        tvCockpitDiag.setText(
                "GPS Signal: " + HeadunitMasterService.sLastGpsStatus + "\n"
                + "Cloud Backup: " + fbInfo + "\n"
                + "4G Remote Access: " + t.remoteRelayStatus + " (" + relayConfigured + ")\n"
                + "Emission Readiness: " + t.obdReadinessSummary);

        if (btnCockpitValet != null) {
            btnCockpitValet.setText(t.valetActive ? ("Valet Mode: ON (" + t.valetAlerts + ")") : "Valet Mode: OFF");
        }
        if (btnCockpitHud != null) {
            btnCockpitHud.setText(t.hudEnabled ? "Floating HUD: ON" : "Floating HUD: OFF");
        }
        if (btnCockpitTts != null) {
            btnCockpitTts.setText(t.ttsEnabled ? "Voice Alerts: ON" : "Voice Alerts: OFF");
        }
        if (btnCockpitCurb != null) {
            btnCockpitCurb.setText(t.curbCamEnabled ? "Curb Cam: ON" : "Curb Cam: OFF");
        }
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
        if (tvSettingsSummary != null) {
            CarTelemetry t = HeadunitMasterService.TELEMETRY;
            String[] ips = AssistantHttpServer.resolveIps();
            String fb = FirebaseCloudClient.isSignedIn(this)
                    ? ("Signed in (" + FirebaseCloudClient.getEmail(this) + " · " + FirebaseCloudClient.sLastCloudStatus + ")")
                    : "Not signed in";
            String obdMac = ObdMonitor.getSavedMac(this);
            String obdStr = TextUtils.isEmpty(obdMac) ? "Not paired" : (t.obdStatus + " (" + obdMac + ")");
            tvSettingsSummary.setText(
                    "Software Version: v" + GitHubUpdater.getInstalledVersionName(this)
                    + "  ·  Cloud Backup: " + fb + "\n"
                    + "OBD2 Adapter: " + obdStr
                    + "  ·  4G Relay: " + t.remoteRelayStatus + (!TextUtils.isEmpty(t.remoteKey) ? " (Paired)" : " (Not Set)") + "\n"
                    + "GPS: " + HeadunitMasterService.sLastGpsStatus
                    + "  ·  Headunit Network: " + ips[0] + (TextUtils.isEmpty(ips[1]) ? "" : " / " + ips[1]));
        }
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
            tvBtPill.setText(connOk ? (TextUtils.isEmpty(dev) ? "Phone Connected" : dev) : "BT Waiting");
            tvBtPill.setBackground(UiKit.roundRect(this, connOk ? UiKit.ACCENT_GREEN : UiKit.ACCENT_AMBER, 12f, 0, 0));
            tvStatusSub.setText(service.getStore().getContacts().size() + " contacts · "
                    + service.getStore().getFavorites().size() + " favorites · Vehicle tracking active");
            btnSuppressStock.setText("Hide Factory Popup: " + (service.getStore().isSuppressStockPopup() ? "ON" : "OFF"));
            tvVoipDiag.setText("Phone calls, caller popups, and notification banners are active.\n"
                    + "Notification access: " + service.getLastVoipDebug());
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
