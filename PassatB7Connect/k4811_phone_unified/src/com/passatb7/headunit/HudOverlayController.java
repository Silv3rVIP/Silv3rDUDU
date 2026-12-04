package com.passatb7.headunit;

import android.content.Context;
import android.graphics.PixelFormat;
import android.graphics.Typeface;
import android.os.Build;
import android.provider.Settings;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.util.Locale;

/**
 * Floating draggable Speedometer HUD Pill for Android Headunit (stays visible over Waze/Maps/Spotify).
 * Automatically adapts day/night brightness & amber tint from CANbus headlight state.
 */
public final class HudOverlayController {
    private static final String PREFS = "passatb7_hud_prefs";

    private final Context ctx;
    private final WindowManager wm;
    private WindowManager.LayoutParams lp;
    private LinearLayout root;
    private TextView tvMain, tvSub;
    private volatile boolean visible = false;

    public HudOverlayController(Context ctx) {
        this.ctx = ctx.getApplicationContext();
        this.wm = (WindowManager) this.ctx.getSystemService(Context.WINDOW_SERVICE);
        if (isEnabled(this.ctx)) {
            show();
        }
    }

    public static boolean isEnabled(Context ctx) {
        return ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean("hud_enabled", false);
    }

    public static void setEnabled(Context ctx, boolean en) {
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean("hud_enabled", en).apply();
    }

    public boolean isVisible() {
        return visible;
    }

    public synchronized boolean toggle() {
        if (visible) {
            setEnabled(ctx, false);
            hide();
            return false;
        } else {
            setEnabled(ctx, true);
            show();
            return true;
        }
    }

    public synchronized void show() {
        if (visible || wm == null || !Settings.canDrawOverlays(ctx)) return;
        try {
            root = new LinearLayout(ctx);
            root.setOrientation(LinearLayout.VERTICAL);
            int p = UiKit.dp(ctx, 10);
            root.setPadding(p, UiKit.dp(ctx, 6), p, UiKit.dp(ctx, 6));
            root.setBackground(UiKit.roundRect(ctx, 0xCC0A111D, 14f, 0xFF38BDF8, 1.5f));

            tvMain = new TextView(ctx);
            tvMain.setText("0 km/h · P");
            tvMain.setTextColor(0xFFFFFFFF);
            tvMain.setTextSize(16);
            tvMain.setTypeface(Typeface.DEFAULT_BOLD);
            root.addView(tvMain);

            tvSub = new TextView(ctx);
            tvSub.setText("-- RPM · -- °C · -- L/100");
            tvSub.setTextColor(0xFF94A3B8);
            tvSub.setTextSize(11);
            root.addView(tvSub);

            int type = Build.VERSION.SDK_INT >= 26
                    ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                    : WindowManager.LayoutParams.TYPE_PHONE;
            lp = new WindowManager.LayoutParams(
                    WindowManager.LayoutParams.WRAP_CONTENT,
                    WindowManager.LayoutParams.WRAP_CONTENT,
                    type,
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                    PixelFormat.TRANSLUCENT);
            lp.gravity = Gravity.TOP | Gravity.START;
            lp.x = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getInt("hud_x", 24);
            lp.y = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getInt("hud_y", 72);

            root.setOnTouchListener(new View.OnTouchListener() {
                private int startX, startY;
                private float touchX, touchY;
                @Override public boolean onTouch(View v, MotionEvent ev) {
                    if (lp == null) return false;
                    switch (ev.getActionMasked()) {
                        case MotionEvent.ACTION_DOWN:
                            startX = lp.x; startY = lp.y;
                            touchX = ev.getRawX(); touchY = ev.getRawY();
                            return true;
                        case MotionEvent.ACTION_MOVE:
                            lp.x = startX + Math.round(ev.getRawX() - touchX);
                            lp.y = startY + Math.round(ev.getRawY() - touchY);
                            try { wm.updateViewLayout(root, lp); } catch (Throwable ignored) {}
                            return true;
                        case MotionEvent.ACTION_UP:
                            ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                                    .putInt("hud_x", lp.x).putInt("hud_y", lp.y).apply();
                            return true;
                    }
                    return false;
                }
            });
            wm.addView(root, lp);
            visible = true;
        } catch (Throwable ignored) {
            root = null;
            visible = false;
        }
    }

    public synchronized void hide() {
        visible = false;
        if (root != null && wm != null) {
            try { wm.removeView(root); } catch (Throwable ignored) {}
        }
        root = null;
    }

    public void update(CarTelemetry t) {
        if (!visible || root == null || t == null) return;
        boolean night = t.effectiveNightMode();
        float spd = t.effectiveSpeedKmh();
        int rpm = t.effectiveRpm();
        Object[] gearInfo = t.computeGearTelemetry();
        int g = (Integer) gearInfo[0];
        String gLbl = g > 0 ? ("D" + g) : String.valueOf(gearInfo[3]);
        float boostBar = t.obdMapKpa > 100 ? (t.obdMapKpa - (t.obdBaroKpa > 60 ? t.obdBaroKpa : 101.3f)) / 100f : 0f;
        float cool = t.effectiveCoolantC();
        float inst = t.effectiveInstantFuelL100();
        boolean overSpd = t.speedLimitWarnKmh >= 30 && spd > t.speedLimitWarnKmh;

        int bg = overSpd ? 0xDD450A0A : (night ? 0xD805070B : 0xCC0D1626);
        int stroke = overSpd || t.dpfRegenActive ? 0xFFEF4444 : (night ? 0xFFF59E0B : 0xFF38BDF8);
        root.setBackground(UiKit.roundRect(ctx, bg, 14f, stroke, 1.5f));
        tvMain.setTextColor(overSpd ? 0xFFFCA5A5 : (night ? 0xFFFDE68A : 0xFFFFFFFF));
        String badge = overSpd ? ("⚠ >" + t.speedLimitWarnKmh)
                : (t.dpfRegenActive ? "🔥 REGEN"
                : (t.estHp >= 15f ? String.format(Locale.US, "%.0f HP", t.estHp)
                : (boostBar > 0.1f ? String.format(Locale.US, "+%.1fb", boostBar) : "")));
        tvMain.setText(String.format(Locale.US, "%.0f km/h · %s  %s", spd, gLbl, badge));
        tvSub.setText(String.format(Locale.US, "%s RPM · %s°C · %s L/100 · %.2f L/h",
                rpm >= 0 ? String.valueOf(rpm) : "--",
                cool > -100f ? String.format(Locale.US, "%.0f", cool) : "--",
                inst > 0f ? String.format(Locale.US, "%.1f", inst) : "--",
                t.computeInstantLitersPerHour()));
    }
}
