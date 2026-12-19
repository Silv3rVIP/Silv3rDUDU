package com.passatb7.headunit.ui;

import android.content.Context;
import android.graphics.Typeface;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;
import com.passatb7.headunit.CarTelemetry;
import com.passatb7.headunit.FirebaseCloudClient;
import com.passatb7.headunit.HeadunitMasterService;
import com.passatb7.headunit.UiKit;

/** Slim persistent top status rail showing driver identity, hardware links, and quick driving utilities. */
public final class TopStatusRailView extends LinearLayout {
    public interface Listener {
        void onOpenPhone();
        void onOpenObdPicker();
        void onOpenSettings();
        void onToggleHud();
        void onToggleDock();
        void onSpeakBrief();
    }

    private final TextView tvTitle;
    private final TextView tvDriverBadge;
    private final TextView tvBtPill;
    private final TextView tvCanDot;
    private final TextView tvObdDot;
    private final TextView tvGpsDot;
    private final TextView tvNetDot;
    private final Button btnHud;
    private final Button btnDock;

    public TopStatusRailView(Context ctx, final Listener listener) {
        super(ctx);
        setOrientation(HORIZONTAL);
        setGravity(Gravity.CENTER_VERTICAL);
        setPadding(UiKit.dp(ctx, 12), UiKit.dp(ctx, 6), UiKit.dp(ctx, 12), UiKit.dp(ctx, 6));
        setBackground(UiKit.roundRect(ctx, UiKit.BG_PANEL, 12f, UiKit.BORDER_SUBTLE, 1f));

        tvTitle = new TextView(ctx);
        tvTitle.setText("PASSAT B7");
        tvTitle.setTextColor(UiKit.TEXT_PRIMARY);
        tvTitle.setTextSize(15);
        tvTitle.setTypeface(Typeface.DEFAULT_BOLD);
        addView(tvTitle);

        tvDriverBadge = UiKit.makePillBadge(ctx, "Default", UiKit.BG_CARD_ALT, UiKit.ACCENT_CYAN);
        LayoutParams dlp = new LayoutParams(-2, -2);
        dlp.leftMargin = UiKit.dp(ctx, 8);
        addView(tvDriverBadge, dlp);

        tvCanDot = makeLinkDot(ctx, "CAN");
        tvObdDot = makeLinkDot(ctx, "OBD");
        tvGpsDot = makeLinkDot(ctx, "GPS");
        tvNetDot = makeLinkDot(ctx, "4G");

        tvObdDot.setOnClickListener(new OnClickListener() {
            @Override public void onClick(View v) { if (listener != null) listener.onOpenObdPicker(); }
        });
        tvNetDot.setOnClickListener(new OnClickListener() {
            @Override public void onClick(View v) { if (listener != null) listener.onOpenSettings(); }
        });

        LayoutParams dotLp = new LayoutParams(-2, -2);
        dotLp.leftMargin = UiKit.dp(ctx, 6);
        addView(tvCanDot, dotLp);
        addView(tvObdDot, dotLp);
        addView(tvGpsDot, dotLp);
        addView(tvNetDot, dotLp);

        View spacer = new View(ctx);
        addView(spacer, new LayoutParams(0, 1, 1f));

        tvBtPill = UiKit.makePillBadge(ctx, "BT Waiting", UiKit.ACCENT_AMBER, 0xFFFFFFFF);
        tvBtPill.setOnClickListener(new OnClickListener() {
            @Override public void onClick(View v) { if (listener != null) listener.onOpenPhone(); }
        });
        addView(tvBtPill);

        btnHud = UiKit.makeBtn(ctx, "HUD", UiKit.BG_CARD, UiKit.BORDER_SUBTLE);
        btnHud.setTextSize(12);
        btnHud.setMinimumHeight(UiKit.dp(ctx, 36));
        btnHud.setOnClickListener(new OnClickListener() {
            @Override public void onClick(View v) { if (listener != null) listener.onToggleHud(); }
        });
        LayoutParams hLp = new LayoutParams(-2, UiKit.dp(ctx, 36));
        hLp.leftMargin = UiKit.dp(ctx, 6);
        addView(btnHud, hLp);

        btnDock = UiKit.makeBtn(ctx, "Silv3rDrive", UiKit.BG_CARD, UiKit.BORDER_SUBTLE);
        btnDock.setTextSize(12);
        btnDock.setMinimumHeight(UiKit.dp(ctx, 36));
        btnDock.setOnClickListener(new OnClickListener() {
            @Override public void onClick(View v) { if (listener != null) listener.onToggleDock(); }
        });
        addView(btnDock, hLp);

        Button btnBrief = UiKit.makeBtn(ctx, "🔊 Brief", UiKit.BG_CARD, UiKit.BORDER_SUBTLE);
        btnBrief.setTextSize(12);
        btnBrief.setMinimumHeight(UiKit.dp(ctx, 36));
        btnBrief.setOnClickListener(new OnClickListener() {
            @Override public void onClick(View v) { if (listener != null) listener.onSpeakBrief(); }
        });
        addView(btnBrief, hLp);

        Button btnSettings = UiKit.makeBtn(ctx, "⚙", UiKit.BG_CARD_ALT, UiKit.BORDER_SUBTLE);
        btnSettings.setTextSize(15);
        btnSettings.setMinimumHeight(UiKit.dp(ctx, 36));
        btnSettings.setOnClickListener(new OnClickListener() {
            @Override public void onClick(View v) { if (listener != null) listener.onOpenSettings(); }
        });
        addView(btnSettings, hLp);
    }

    private TextView makeLinkDot(Context ctx, String label) {
        return UiKit.makePillBadge(ctx, label, UiKit.BG_CARD, UiKit.TEXT_MUTED);
    }

    public void update(Context ctx, HeadunitMasterService service, CarTelemetry t) {
        if (t == null) return;
        String drv = TextUtils.isEmpty(t.activeDriverName) ? "Default" : t.activeDriverName;
        tvDriverBadge.setText(drv + (t.valetActive ? " · VALET" : ""));
        tvDriverBadge.setBackground(UiKit.roundRect(ctx,
                t.valetActive ? 0xFF4C1D95 : UiKit.BG_CARD_ALT, 10f, 0, 0));

        styleDot(ctx, tvCanDot, t.canConnected, "CAN");
        styleDot(ctx, tvObdDot, t.obdConnected, "OBD");
        boolean gpsOk = (System.currentTimeMillis() - t.gpsTimeMs) < 15_000L && (t.lat != 0.0 || t.lon != 0.0);
        styleDot(ctx, tvGpsDot, gpsOk, "GPS");
        boolean online = !"Offline".equalsIgnoreCase(t.networkType) && !TextUtils.isEmpty(t.networkType);
        boolean cloudOk = FirebaseCloudClient.isSignedIn(ctx);
        styleDot(ctx, tvNetDot, online, cloudOk ? "CLOUD" : "NET");

        if (service != null) {
            boolean hfp = service.isHfpConnected();
            String dev = service.getDeviceName();
            tvBtPill.setText(hfp ? (TextUtils.isEmpty(dev) ? "Phone Ready" : dev) : "BT Waiting");
            tvBtPill.setBackground(UiKit.roundRect(ctx, hfp ? UiKit.ACCENT_GREEN : UiKit.ACCENT_AMBER, 10f, 0, 0));
        }
        btnHud.setText(t.hudEnabled ? "HUD: ON" : "HUD");
        btnHud.setBackground(UiKit.rippleRect(ctx,
                t.hudEnabled ? 0xFF0F766E : UiKit.BG_CARD, 0x44FFFFFF, 10f,
                t.hudEnabled ? 0xFF2DD4BF : UiKit.BORDER_SUBTLE, 1f));
        boolean dockOn = service != null && service.isSmartDockEnabled();
        btnDock.setText(dockOn ? "Silv3rDrive: ON" : "Silv3rDrive");
        btnDock.setBackground(UiKit.rippleRect(ctx,
                dockOn ? UiKit.ACCENT_BLUE : UiKit.BG_CARD, 0x44FFFFFF, 10f,
                dockOn ? UiKit.ACCENT_CYAN : UiKit.BORDER_SUBTLE, 1f));
    }

    private void styleDot(Context ctx, TextView tv, boolean ok, String label) {
        tv.setText((ok ? "● " : "○ ") + label);
        tv.setTextColor(ok ? 0xFFD1FAE5 : UiKit.TEXT_MUTED);
        tv.setBackground(UiKit.roundRect(ctx, ok ? 0xFF064E3B : UiKit.BG_CARD, 10f, 0, 0));
    }
}
