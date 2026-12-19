package com.passatb7.headunit;

import android.content.Context;
import android.graphics.PixelFormat;
import android.graphics.Typeface;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.util.Locale;

/**
 * Contextual VW MIB3 / DUDUOS 3.8-style floating OEM banners anchored top-center:
 *  - Dual-zone Climatronic banner (3.2 s auto-dismiss on dial change, or 4.0 s manual tap)
 *  - Door / Trunk / Hood Open warning banner (2.0 s after closing, 5.0 s max, or tap)
 *
 * Defaults to OFF so it never duplicates stock NWD CanAllInOne popups unless enabled.
 */
public final class OemVehiclePopupController {
    private static final String PREFS = "pb7_oem_popups";
    private static final String KEY_ENABLED = "popups_enabled";
    private static final long AC_AUTO_DISMISS_MS = 3200L;
    private static final long AC_MANUAL_DISMISS_MS = 4000L;
    private static final long DOOR_MAX_DISMISS_MS = 5000L;
    private static final long DOOR_CLOSE_DISMISS_MS = 2000L;

    private final Context ctx;
    private final WindowManager wm;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final OemOverlayState.AcDeltaTracker acTracker = new OemOverlayState.AcDeltaTracker();
    private final OemOverlayState.DoorDeltaTracker doorTracker = new OemOverlayState.DoorDeltaTracker();

    private View acRoot;
    private TextView tvAcLeft, tvAcRight, tvAcTitle;
    private LinearLayout fanBarRow, chipsRow;

    private View doorRoot;
    private TextView tvDoorTitle, tvDoorBody;

    private final Runnable dismissAcTask = new Runnable() {
        @Override public void run() { hideAcBanner(); }
    };

    private final Runnable dismissDoorTask = new Runnable() {
        @Override public void run() { hideDoorBanner(); }
    };

    public OemVehiclePopupController(Context context) {
        this.ctx = context.getApplicationContext();
        this.wm = (WindowManager) this.ctx.getSystemService(Context.WINDOW_SERVICE);
    }

    public static boolean isEnabled(Context ctx) {
        return ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY_ENABLED, false);
    }

    public static void setEnabled(Context ctx, boolean en) {
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(KEY_ENABLED, en).apply();
    }

    public boolean toggle() {
        boolean next = !isEnabled(ctx);
        setEnabled(ctx, next);
        if (!next) hideAll();
        return next;
    }

    public void onAcUpdate(final CarTelemetry t, final boolean yieldActive) {
        if (t == null) return;
        final OemOverlayState.AcSnapshot snap = OemOverlayState.AcSnapshot.from(t);
        boolean changed = acTracker.onSample(snap);
        if (!changed || !isEnabled(ctx) || yieldActive || t.canGear == OemOverlayState.GEAR_REVERSE) return;
        final boolean night = t.effectiveNightMode();
        ui.post(new Runnable() {
            @Override public void run() { showAcBanner(snap, night, AC_AUTO_DISMISS_MS); }
        });
    }

    /** Always displays the expanded Climatronic banner when triggered manually (e.g. tapping Smart Dock AC pill). */
    public void showClimateManual(final CarTelemetry t) {
        if (t == null) return;
        final OemOverlayState.AcSnapshot snap = OemOverlayState.AcSnapshot.from(t);
        final boolean night = t.effectiveNightMode();
        ui.post(new Runnable() {
            @Override public void run() { showAcBanner(snap, night, AC_MANUAL_DISMISS_MS); }
        });
    }

    /** Primes DoorDeltaTracker with all-closed baseline when CAN reports doorOpen==0 at boot. */
    public void onDoorBaselineClosed() {
        doorTracker.primeClosedIfUninitialized();
    }

    public void onDoorUpdate(final CarTelemetry t) {
        if (t == null) return;
        final int mask = t.doorMask & 0x3F;
        final int newlyOpened = doorTracker.onSample(mask);
        if (!isEnabled(ctx)) return;
        ui.post(new Runnable() {
            @Override public void run() {
                if (newlyOpened != 0) {
                    showDoorBanner(mask, DOOR_MAX_DISMISS_MS);
                } else if (mask == 0 && doorRoot != null) {
                    if (tvDoorBody != null) tvDoorBody.setText("All Doors Closed");
                    ui.removeCallbacks(dismissDoorTask);
                    ui.postDelayed(dismissDoorTask, DOOR_CLOSE_DISMISS_MS);
                } else if (mask != 0 && doorRoot != null) {
                    showDoorBanner(mask, DOOR_MAX_DISMISS_MS);
                }
            }
        });
    }

    public void hideAll() {
        Runnable tearDown = new Runnable() {
            @Override public void run() {
                hideAcBanner();
                hideDoorBanner();
            }
        };
        if (Looper.myLooper() == Looper.getMainLooper()) {
            tearDown.run();
        } else {
            ui.post(tearDown);
        }
    }

    private void showAcBanner(OemOverlayState.AcSnapshot s, boolean night, long durationMs) {
        if (wm == null || !Settings.canDrawOverlays(ctx)) return;
        try {
            if (acRoot == null) {
                LinearLayout card = new LinearLayout(ctx);
                card.setOrientation(LinearLayout.VERTICAL);
                int padH = UiKit.dp(ctx, 18);
                int padV = UiKit.dp(ctx, 12);
                card.setPadding(padH, padV, padH, padV);
                card.setElevation(UiKit.dp(ctx, 12));
                card.setOnClickListener(new View.OnClickListener() {
                    @Override public void onClick(View v) { hideAcBanner(); }
                });

                tvAcTitle = new TextView(ctx);
                tvAcTitle.setText("CLIMATRONIC");
                tvAcTitle.setTextSize(10);
                tvAcTitle.setTypeface(Typeface.DEFAULT_BOLD);
                tvAcTitle.setGravity(Gravity.CENTER_HORIZONTAL);
                card.addView(tvAcTitle);

                LinearLayout mainRow = new LinearLayout(ctx);
                mainRow.setOrientation(LinearLayout.HORIZONTAL);
                mainRow.setGravity(Gravity.CENTER_VERTICAL);
                LinearLayout.LayoutParams mrLp = new LinearLayout.LayoutParams(-2, -2);
                mrLp.topMargin = UiKit.dp(ctx, 4);
                card.addView(mainRow, mrLp);

                tvAcLeft = new TextView(ctx);
                tvAcLeft.setTextSize(28);
                tvAcLeft.setTypeface(Typeface.DEFAULT_BOLD);
                tvAcLeft.setGravity(Gravity.CENTER);
                tvAcLeft.setMinWidth(UiKit.dp(ctx, 84));
                mainRow.addView(tvAcLeft);

                LinearLayout centerCol = new LinearLayout(ctx);
                centerCol.setOrientation(LinearLayout.VERTICAL);
                centerCol.setGravity(Gravity.CENTER_HORIZONTAL);
                LinearLayout.LayoutParams cLp = new LinearLayout.LayoutParams(-2, -2);
                cLp.leftMargin = UiKit.dp(ctx, 14);
                cLp.rightMargin = UiKit.dp(ctx, 14);
                mainRow.addView(centerCol, cLp);

                fanBarRow = new LinearLayout(ctx);
                fanBarRow.setOrientation(LinearLayout.HORIZONTAL);
                fanBarRow.setGravity(Gravity.CENTER);
                centerCol.addView(fanBarRow);

                chipsRow = new LinearLayout(ctx);
                chipsRow.setOrientation(LinearLayout.HORIZONTAL);
                chipsRow.setGravity(Gravity.CENTER);
                LinearLayout.LayoutParams chLp = new LinearLayout.LayoutParams(-2, -2);
                chLp.topMargin = UiKit.dp(ctx, 6);
                centerCol.addView(chipsRow, chLp);

                tvAcRight = new TextView(ctx);
                tvAcRight.setTextSize(28);
                tvAcRight.setTypeface(Typeface.DEFAULT_BOLD);
                tvAcRight.setGravity(Gravity.CENTER);
                tvAcRight.setMinWidth(UiKit.dp(ctx, 84));
                mainRow.addView(tvAcRight);

                WindowManager.LayoutParams lp = makeBannerLp(UiKit.dp(ctx, 20));
                acRoot = card;
                wm.addView(acRoot, lp);
            }

            int bg = night ? 0xEE090E18 : 0xE8101A2B;
            int border = night ? 0xCCF59E0B : 0xCC38BDF8;
            acRoot.setBackground(UiKit.roundRect(ctx, bg, 16f, border, 1.5f));
            tvAcTitle.setTextColor(night ? 0xFFFDE68A : UiKit.ACCENT_CYAN);

            if (!s.acOn) {
                tvAcLeft.setText("OFF");
                tvAcLeft.setTextColor(UiKit.TEXT_MUTED);
                tvAcRight.setText("OFF");
                tvAcRight.setTextColor(UiKit.TEXT_MUTED);
            } else {
                tvAcLeft.setText(formatTemp(s.leftTemp));
                tvAcLeft.setTextColor(tempColor(s.leftTemp));
                float rTemp = s.rightTemp > 5f ? s.rightTemp : s.leftTemp;
                tvAcRight.setText(formatTemp(rTemp));
                tvAcRight.setTextColor(tempColor(rTemp));
            }

            fanBarRow.removeAllViews();
            int fan = s.acOn ? Math.max(0, Math.min(7, s.fan)) : 0;
            int litColor = night ? UiKit.ACCENT_AMBER : UiKit.ACCENT_CYAN;
            for (int i = 1; i <= 7; i++) {
                View seg = new View(ctx);
                int h = UiKit.dp(ctx, 8 + i * 2);
                LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(UiKit.dp(ctx, 10), h);
                slp.leftMargin = UiKit.dp(ctx, 2);
                slp.rightMargin = UiKit.dp(ctx, 2);
                slp.gravity = Gravity.BOTTOM;
                seg.setBackground(UiKit.roundRect(ctx, i <= fan ? litColor : 0x4464748B, 3f, 0, 0));
                fanBarRow.addView(seg, slp);
            }

            chipsRow.removeAllViews();
            if (!s.acOn) {
                addChip(chipsRow, "CLIMATE OFF", 0xFF1E293B, UiKit.TEXT_MUTED);
            } else {
                if (s.acAuto) addChip(chipsRow, "AUTO", 0xFF0C4A6E, UiKit.ACCENT_CYAN);
                if (s.acDual) addChip(chipsRow, "DUAL", 0xFF1E3A5F, 0xFF93C5FD);
                if (s.acFrontDefog) addChip(chipsRow, "MAX DEFOG", 0xFF78350F, 0xFFFDE68A);
                if (s.acRearDefog) addChip(chipsRow, "REAR", 0xFF78350F, 0xFFFDE68A);
                if (s.seatL > 0) addChip(chipsRow, "L SEAT " + s.seatL, 0xFF7F1D1D, 0xFFFCA5A5);
                if (s.seatR > 0) addChip(chipsRow, "R SEAT " + s.seatR, 0xFF7F1D1D, 0xFFFCA5A5);
                if (chipsRow.getChildCount() == 0) {
                    addChip(chipsRow, "FAN " + fan, 0xFF1E293B, UiKit.TEXT_SECONDARY);
                }
            }

            ui.removeCallbacks(dismissAcTask);
            ui.postDelayed(dismissAcTask, durationMs);
        } catch (Throwable ignored) {}
    }

    private void showDoorBanner(int mask, long durationMs) {
        if (wm == null || !Settings.canDrawOverlays(ctx)) return;
        String desc = OemOverlayState.formatDoorMask(mask);
        if (TextUtils.isEmpty(desc)) return;
        try {
            if (doorRoot == null) {
                LinearLayout card = new LinearLayout(ctx);
                card.setOrientation(LinearLayout.VERTICAL);
                int padH = UiKit.dp(ctx, 18);
                int padV = UiKit.dp(ctx, 10);
                card.setPadding(padH, padV, padH, padV);
                card.setBackground(UiKit.roundRect(ctx, 0xF0220D12, 14f, UiKit.ACCENT_RED, 1.5f));
                card.setElevation(UiKit.dp(ctx, 12));
                card.setOnClickListener(new View.OnClickListener() {
                    @Override public void onClick(View v) { hideDoorBanner(); }
                });

                tvDoorTitle = new TextView(ctx);
                tvDoorTitle.setText("\u26A0 VEHICLE OPEN");
                tvDoorTitle.setTextColor(0xFFFCA5A5);
                tvDoorTitle.setTextSize(11);
                tvDoorTitle.setTypeface(Typeface.DEFAULT_BOLD);
                tvDoorTitle.setGravity(Gravity.CENTER_HORIZONTAL);
                card.addView(tvDoorTitle);

                tvDoorBody = new TextView(ctx);
                tvDoorBody.setTextColor(0xFFFFFFFF);
                tvDoorBody.setTextSize(16);
                tvDoorBody.setTypeface(Typeface.DEFAULT_BOLD);
                tvDoorBody.setGravity(Gravity.CENTER_HORIZONTAL);
                LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(-2, -2);
                blp.topMargin = UiKit.dp(ctx, 2);
                card.addView(tvDoorBody, blp);

                int yOff = (acRoot != null) ? UiKit.dp(ctx, 120) : UiKit.dp(ctx, 20);
                WindowManager.LayoutParams lp = makeBannerLp(yOff);
                doorRoot = card;
                wm.addView(doorRoot, lp);
            }
            tvDoorBody.setText(desc);
            ui.removeCallbacks(dismissDoorTask);
            ui.postDelayed(dismissDoorTask, durationMs);
        } catch (Throwable ignored) {}
    }

    private void hideAcBanner() {
        ui.removeCallbacks(dismissAcTask);
        if (acRoot != null && wm != null) {
            try { wm.removeViewImmediate(acRoot); } catch (Throwable ignored) {}
            acRoot = null;
        }
        if (doorRoot != null && wm != null) {
            try {
                WindowManager.LayoutParams lp = (WindowManager.LayoutParams) doorRoot.getLayoutParams();
                if (lp != null) {
                    lp.y = UiKit.dp(ctx, 20);
                    wm.updateViewLayout(doorRoot, lp);
                }
            } catch (Throwable ignored) {}
        }
    }

    private void hideDoorBanner() {
        ui.removeCallbacks(dismissDoorTask);
        if (doorRoot != null && wm != null) {
            try { wm.removeViewImmediate(doorRoot); } catch (Throwable ignored) {}
            doorRoot = null;
        }
    }

    private WindowManager.LayoutParams makeBannerLp(int yOff) {
        int type = Build.VERSION.SDK_INT >= 26
                ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                : WindowManager.LayoutParams.TYPE_PHONE;
        WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                type,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT);
        lp.gravity = Gravity.TOP | Gravity.CENTER_HORIZONTAL;
        lp.y = yOff;
        return lp;
    }

    private void addChip(LinearLayout parent, String label, int bg, int fg) {
        TextView tv = new TextView(ctx);
        tv.setText(label);
        tv.setTextColor(fg);
        tv.setTextSize(10);
        tv.setTypeface(Typeface.DEFAULT_BOLD);
        tv.setPadding(UiKit.dp(ctx, 7), UiKit.dp(ctx, 2), UiKit.dp(ctx, 7), UiKit.dp(ctx, 2));
        tv.setBackground(UiKit.roundRect(ctx, bg, 8f, 0, 0));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
        lp.leftMargin = UiKit.dp(ctx, 3);
        lp.rightMargin = UiKit.dp(ctx, 3);
        parent.addView(tv, lp);
    }

    private static String formatTemp(float temp) {
        if (temp <= 5f || temp >= 45f) return "--\u00b0";
        if (temp <= 15.5f) return "LO";
        if (temp >= 29.5f) return "HI";
        return String.format(Locale.US, "%.1f\u00b0", temp);
    }

    private static int tempColor(float temp) {
        if (temp <= 5f || temp >= 45f) return UiKit.TEXT_SECONDARY;
        if (temp < 20.0f) return UiKit.ACCENT_CYAN;
        if (temp > 23.0f) return UiKit.ACCENT_AMBER;
        return UiKit.TEXT_PRIMARY;
    }
}
