package com.passatb7.headunit;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.PixelFormat;
import android.graphics.Typeface;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.Settings;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.GridLayout;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.security.SecureRandom;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * Opt-in DUDUOS 3.8-style Ignition Wake PIN Lock Overlay.
 *  - Default OFF; requires a 4-digit PIN (salted SHA-256) before arming.
 *  - Arms on wake after >= 60 s sleep or cold boot ONLY while stationary (<= 1.0 km/h).
 *  - Immediately yields (hides temporarily) during Reverse gear (canGear == 1), active calls,
 *    or vehicle motion (> 1.0 km/h).
 *  - Anti-brick recovery via forceUnlock() (called from POST /api/unlock_pin and ACTION_UNLOCK_PIN).
 */
public final class IgnitionLockOverlayController {
    private static final String PREFS = "pb7_ign_lock";
    private static final String KEY_ARMED = "lock_armed";
    private static final String KEY_SALT = "pin_salt";
    private static final String KEY_HASH = "pin_hash";

    public interface Listener {
        void onLockStateChanged(boolean locked);
    }

    private final Context ctx;
    private final WindowManager wm;
    private final Listener listener;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final SimpleDateFormat clockFmt = new SimpleDateFormat("HH:mm", Locale.getDefault());

    private volatile boolean locked = false;
    private volatile boolean previewMode = false;
    private volatile boolean pendingColdBootCheck = false;
    private volatile long sleepStartElapsedMs = 0L;

    private View rootView;
    private TextView tvClock, tvStatus;
    private final View[] dots = new View[4];
    private final StringBuilder entered = new StringBuilder(4);
    private int failedAttempts = 0;
    private long lockoutUntilElapsedMs = 0L;

    public IgnitionLockOverlayController(Context context, Listener listener) {
        this.ctx = context.getApplicationContext();
        this.wm = (WindowManager) this.ctx.getSystemService(Context.WINDOW_SERVICE);
        this.listener = listener;
    }

    public static boolean hasPin(Context ctx) {
        SharedPreferences sp = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        return !TextUtils.isEmpty(sp.getString(KEY_HASH, ""))
                && !TextUtils.isEmpty(sp.getString(KEY_SALT, ""));
    }

    public static boolean isArmed(Context ctx) {
        return hasPin(ctx) && ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY_ARMED, false);
    }

    public static boolean setPin(Context ctx, String pin4) {
        if (!OemOverlayState.isValidPin(pin4)) return false;
        SharedPreferences sp = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        byte[] buf = new byte[16];
        new SecureRandom().nextBytes(buf);
        StringBuilder sb = new StringBuilder(32);
        for (byte b : buf) {
            sb.append(Character.forDigit((b >>> 4) & 0x0F, 16));
            sb.append(Character.forDigit(b & 0x0F, 16));
        }
        String salt = sb.toString();
        String hash = OemOverlayState.hashPin(salt, pin4);
        if (TextUtils.isEmpty(hash)) return false;
        sp.edit().putString(KEY_SALT, salt).putString(KEY_HASH, hash).apply();
        return true;
    }

    public static boolean setArmed(Context ctx, boolean armed) {
        if (armed && !hasPin(ctx)) return false;
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(KEY_ARMED, armed).apply();
        return armed;
    }

    public static void clearPinAndDisable(Context ctx) {
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                .putBoolean(KEY_ARMED, false)
                .remove(KEY_HASH)
                .remove(KEY_SALT)
                .apply();
    }

    public boolean isLocked() {
        return locked;
    }

    public boolean isOverlayShowing() {
        return rootView != null;
    }

    public void onSleepStart() {
        if (sleepStartElapsedMs == 0L) {
            sleepStartElapsedMs = SystemClock.elapsedRealtime();
        }
    }

    public void onWakeEvent(CarTelemetry t, boolean callShowing) {
        long slept = sleepStartElapsedMs > 0L ? (SystemClock.elapsedRealtime() - sleepStartElapsedMs) : 0L;
        sleepStartElapsedMs = 0L;
        float speed = t != null ? t.effectiveSpeedKmh() : 0f;
        int gear = t != null ? t.canGear : -1;
        if (OemOverlayState.shouldArmOnWake(isArmed(ctx), hasPin(ctx), slept, speed)) {
            engageLock(false, callShowing, gear, speed);
        }
    }

    /** Defers cold-boot locking until fresh CAN/OBD/GPS telemetry confirms standstill. */
    public void scheduleColdBootCheck() {
        pendingColdBootCheck = isArmed(ctx) && hasPin(ctx);
    }

    public void showPreview() {
        if (!hasPin(ctx)) return;
        engageLock(true, false, 0, 0f);
    }

    public void updateYieldState(final CarTelemetry t, final boolean callShowing) {
        final int gear = t != null ? t.canGear : -1;
        final float speed = t != null ? t.effectiveSpeedKmh() : 0f;
        if (pendingColdBootCheck && t != null) {
            boolean freshGps = t.gpsTimeMs > 0L && (System.currentTimeMillis() - t.gpsTimeMs) < 10_000L;
            boolean hasFreshTelemetry = t.canConnected || t.obdConnected || freshGps;
            if (hasFreshTelemetry) {
                pendingColdBootCheck = false;
                if (OemOverlayState.shouldArmOnColdBoot(isArmed(ctx), hasPin(ctx), true, speed)) {
                    engageLock(false, callShowing, gear, speed);
                    return;
                }
            }
        }
        if (!locked) return;
        final boolean showNow = OemOverlayState.shouldShowIgnitionOverlay(locked, callShowing, gear, speed);
        ui.post(new Runnable() {
            @Override public void run() {
                if (!locked) return;
                if (!showNow) {
                    detachOverlayView();
                } else if (rootView == null) {
                    attachOverlayView();
                } else if (tvClock != null) {
                    tvClock.setText(clockFmt.format(new Date()));
                }
            }
        });
    }

    public void forceUnlock() {
        locked = false;
        previewMode = false;
        pendingColdBootCheck = false;
        ui.post(new Runnable() {
            @Override public void run() {
                entered.setLength(0);
                detachOverlayView();
                if (listener != null) listener.onLockStateChanged(false);
            }
        });
    }

    public void hide() {
        locked = false;
        previewMode = false;
        pendingColdBootCheck = false;
        Runnable tearDown = new Runnable() {
            @Override public void run() { detachOverlayView(); }
        };
        if (Looper.myLooper() == Looper.getMainLooper()) {
            tearDown.run();
        } else {
            ui.post(tearDown);
        }
    }

    private void engageLock(final boolean preview, final boolean callShowing, final int gear, final float speed) {
        locked = true;
        previewMode = preview;
        final boolean showNow = OemOverlayState.shouldShowIgnitionOverlay(true, callShowing, gear, speed);
        ui.post(new Runnable() {
            @Override public void run() {
                entered.setLength(0);
                if (listener != null) listener.onLockStateChanged(true);
                if (showNow) {
                    attachOverlayView();
                } else {
                    detachOverlayView();
                }
            }
        });
    }

    private void attachOverlayView() {
        if (rootView != null) return;
        if (wm == null || !Settings.canDrawOverlays(ctx)) {
            abortFailedLockAttach();
            return;
        }
        try {
            LinearLayout root = new LinearLayout(ctx);
            root.setOrientation(LinearLayout.VERTICAL);
            root.setGravity(Gravity.CENTER);
            root.setBackgroundColor(0xF5070B12);
            root.setPadding(UiKit.dp(ctx, 24), UiKit.dp(ctx, 20), UiKit.dp(ctx, 24), UiKit.dp(ctx, 20));

            LinearLayout card = new LinearLayout(ctx);
            card.setOrientation(LinearLayout.VERTICAL);
            card.setGravity(Gravity.CENTER_HORIZONTAL);
            int pad = UiKit.dp(ctx, 24);
            card.setPadding(pad, UiKit.dp(ctx, 20), pad, UiKit.dp(ctx, 20));
            card.setBackground(UiKit.roundRect(ctx, 0xFF101826, 20f, 0xFF334E73, 1.5f));
            card.setElevation(UiKit.dp(ctx, 16));
            root.addView(card, new LinearLayout.LayoutParams(UiKit.dp(ctx, 360), -2));

            TextView tvTitle = new TextView(ctx);
            tvTitle.setText(previewMode ? "SILV3RDRIVE \u00b7 PIN LOCK PREVIEW" : "SILV3RDRIVE \u00b7 IGNITION LOCK");
            tvTitle.setTextColor(UiKit.ACCENT_CYAN);
            tvTitle.setTextSize(12);
            tvTitle.setTypeface(Typeface.DEFAULT_BOLD);
            card.addView(tvTitle);

            tvClock = new TextView(ctx);
            tvClock.setText(clockFmt.format(new Date()));
            tvClock.setTextColor(UiKit.TEXT_PRIMARY);
            tvClock.setTextSize(34);
            tvClock.setTypeface(Typeface.DEFAULT_BOLD);
            LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(-2, -2);
            clp.topMargin = UiKit.dp(ctx, 4);
            card.addView(tvClock, clp);

            LinearLayout dotsRow = new LinearLayout(ctx);
            dotsRow.setOrientation(LinearLayout.HORIZONTAL);
            dotsRow.setGravity(Gravity.CENTER);
            LinearLayout.LayoutParams drLp = new LinearLayout.LayoutParams(-2, -2);
            drLp.topMargin = UiKit.dp(ctx, 14);
            card.addView(dotsRow, drLp);

            int dotSz = UiKit.dp(ctx, 16);
            for (int i = 0; i < 4; i++) {
                View d = new View(ctx);
                d.setBackground(UiKit.circle(ctx, 0x3364748B, UiKit.BORDER_SUBTLE, 1.5f));
                LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(dotSz, dotSz);
                dlp.leftMargin = UiKit.dp(ctx, 8);
                dlp.rightMargin = UiKit.dp(ctx, 8);
                dotsRow.addView(d, dlp);
                dots[i] = d;
            }

            tvStatus = new TextView(ctx);
            tvStatus.setText("Enter 4-digit PIN");
            tvStatus.setTextColor(UiKit.TEXT_SECONDARY);
            tvStatus.setTextSize(12);
            LinearLayout.LayoutParams stLp = new LinearLayout.LayoutParams(-2, -2);
            stLp.topMargin = UiKit.dp(ctx, 10);
            stLp.bottomMargin = UiKit.dp(ctx, 14);
            card.addView(tvStatus, stLp);

            GridLayout grid = new GridLayout(ctx);
            grid.setColumnCount(3);
            grid.setRowCount(4);
            String[] labels = {"1", "2", "3", "4", "5", "6", "7", "8", "9", "CLR", "0", "\u232B"};
            int btnW = UiKit.dp(ctx, 88);
            int btnH = UiKit.dp(ctx, 56);
            int gap = UiKit.dp(ctx, 6);
            for (final String lbl : labels) {
                Button b = new Button(ctx);
                b.setText(lbl);
                b.setAllCaps(false);
                b.setTextColor(UiKit.TEXT_PRIMARY);
                b.setTextSize(lbl.length() == 1 ? 20 : 14);
                b.setTypeface(Typeface.DEFAULT_BOLD);
                b.setBackground(UiKit.rippleRect(ctx, UiKit.BG_CARD_ALT, 0x4438BDF8, 12f, UiKit.BORDER_SUBTLE, 1f));
                b.setOnClickListener(new View.OnClickListener() {
                    @Override public void onClick(View v) { onKeyPressed(lbl); }
                });
                GridLayout.LayoutParams glp = new GridLayout.LayoutParams();
                glp.width = btnW;
                glp.height = btnH;
                glp.setMargins(gap, gap, gap, gap);
                grid.addView(b, glp);
            }
            card.addView(grid);

            int type = Build.VERSION.SDK_INT >= 26
                    ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                    : WindowManager.LayoutParams.TYPE_PHONE;
            WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
                    WindowManager.LayoutParams.MATCH_PARENT,
                    WindowManager.LayoutParams.MATCH_PARENT,
                    type,
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                            | WindowManager.LayoutParams.FLAG_FULLSCREEN,
                    PixelFormat.TRANSLUCENT);
            lp.gravity = Gravity.CENTER;
            rootView = root;
            wm.addView(rootView, lp);
            refreshDots();
        } catch (Throwable ignored) {
            rootView = null;
            abortFailedLockAttach();
        }
    }

    private void abortFailedLockAttach() {
        locked = false;
        previewMode = false;
        if (listener != null) listener.onLockStateChanged(false);
    }

    private void detachOverlayView() {
        if (rootView != null && wm != null) {
            try { wm.removeViewImmediate(rootView); } catch (Throwable ignored) {}
            rootView = null;
        }
    }

    private void onKeyPressed(String key) {
        if ("CLR".equals(key)) {
            entered.setLength(0);
            if (tvStatus != null) {
                tvStatus.setText("Enter 4-digit PIN");
                tvStatus.setTextColor(UiKit.TEXT_SECONDARY);
            }
            refreshDots();
            return;
        }
        if ("\u232B".equals(key)) {
            if (entered.length() > 0) entered.deleteCharAt(entered.length() - 1);
            refreshDots();
            return;
        }
        if (entered.length() >= 4) return;
        long now = SystemClock.elapsedRealtime();
        if (now < lockoutUntilElapsedMs) {
            long remSec = Math.max(1L, (lockoutUntilElapsedMs - now + 999L) / 1000L);
            if (tvStatus != null) {
                tvStatus.setText("Wait " + remSec + "s before retry");
                tvStatus.setTextColor(UiKit.ACCENT_AMBER);
            }
            return;
        }
        entered.append(key);
        refreshDots();
        if (entered.length() == 4) {
            SharedPreferences sp = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
            String salt = sp.getString(KEY_SALT, "");
            String hash = sp.getString(KEY_HASH, "");
            if (OemOverlayState.verifyPin(salt, hash, entered.toString())) {
                failedAttempts = 0;
                lockoutUntilElapsedMs = 0L;
                forceUnlock();
            } else {
                failedAttempts++;
                entered.setLength(0);
                refreshDots();
                if (failedAttempts >= 3) {
                    long delaySec = Math.min(30L, 5L * (failedAttempts - 2));
                    lockoutUntilElapsedMs = SystemClock.elapsedRealtime() + delaySec * 1000L;
                    if (tvStatus != null) {
                        tvStatus.setText("Incorrect PIN · wait " + delaySec + "s");
                        tvStatus.setTextColor(UiKit.ACCENT_RED);
                    }
                } else if (tvStatus != null) {
                    tvStatus.setText("Incorrect PIN");
                    tvStatus.setTextColor(UiKit.ACCENT_RED);
                }
            }
        }
    }

    private void refreshDots() {
        int n = entered.length();
        for (int i = 0; i < 4; i++) {
            if (dots[i] != null) {
                dots[i].setBackground(UiKit.circle(ctx,
                        i < n ? UiKit.ACCENT_CYAN : 0x3364748B,
                        i < n ? 0xFFFFFFFF : UiKit.BORDER_SUBTLE, 1.5f));
            }
        }
    }
}
