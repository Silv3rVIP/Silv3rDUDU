package com.passatb7.headunit;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.PixelFormat;
import android.graphics.Typeface;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;

/**
 * Floating Low-Speed Curb & Blind-Spot Camera Overlay fed by local 360 AVM snapshot endpoint (:8555).
 * Activates automatically at slow turning speeds (<14 km/h & sharp steering) when enabled.
 */
public final class CurbCamOverlayController {
    private static final String PREFS = "passatb7_curb_prefs";

    private final Context ctx;
    private final WindowManager wm;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private LinearLayout root;
    private ImageView ivFrame;
    private TextView tvHdr;
    private volatile boolean visible = false;
    private volatile boolean runningLoop = false;
    private volatile String activeView = "front";
    private long lastStopTs = 0L;
    private long dismissedUntilMs = 0L;

    public CurbCamOverlayController(Context ctx) {
        this.ctx = ctx.getApplicationContext();
        this.wm = (WindowManager) this.ctx.getSystemService(Context.WINDOW_SERVICE);
    }

    public static boolean isEnabled(Context ctx) {
        return ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean("curb_enabled", false);
    }

    public static void setEnabled(Context ctx, boolean en) {
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean("curb_enabled", en).apply();
    }

    public boolean toggle(CarTelemetry t) {
        boolean next = !isEnabled(ctx);
        setEnabled(ctx, next);
        if (t != null) t.curbCamEnabled = next;
        if (!next) hide();
        return next;
    }

    public void update(CarTelemetry t) {
        if (t == null) return;
        boolean enabled = isEnabled(ctx);
        t.curbCamEnabled = enabled;
        if (!enabled || t.canGear == OemOverlayState.GEAR_REVERSE || System.currentTimeMillis() < dismissedUntilMs) {
            if (visible) hide();
            return;
        }
        float spd = t.effectiveSpeedKmh();
        int steer = t.canSteerDeg;
        boolean sharpTurn = Math.abs(steer) >= 120;
        if (spd >= 1.5f && spd <= 14.0f && sharpTurn && t.effectiveRpm() > 350) {
            activeView = steer <= -120 ? "left" : (steer >= 120 ? "right" : "front");
            lastStopTs = 0L;
            if (!visible) show();
        } else if (spd > 18.0f) {
            if (visible) hide();
        } else if (spd < 1.0f && visible) {
            if (lastStopTs == 0L) lastStopTs = System.currentTimeMillis();
            else if (System.currentTimeMillis() - lastStopTs > 3500L) hide();
        }
    }

    private synchronized void show() {
        if (visible || wm == null || !Settings.canDrawOverlays(ctx)) return;
        ui.post(new Runnable() {
            @Override public void run() {
                if (visible) return;
                try {
                    root = new LinearLayout(ctx);
                    root.setOrientation(LinearLayout.VERTICAL);
                    root.setPadding(UiKit.dp(ctx, 6), UiKit.dp(ctx, 6), UiKit.dp(ctx, 6), UiKit.dp(ctx, 6));
                    root.setBackground(UiKit.roundRect(ctx, 0xEE0A111D, 14f, UiKit.ACCENT_CYAN, 2f));

                    LinearLayout bar = new LinearLayout(ctx);
                    bar.setOrientation(LinearLayout.HORIZONTAL);
                    tvHdr = new TextView(ctx);
                    tvHdr.setText("CURB CAM · " + activeView.toUpperCase());
                    tvHdr.setTextColor(UiKit.ACCENT_CYAN);
                    tvHdr.setTextSize(11);
                    tvHdr.setTypeface(Typeface.DEFAULT_BOLD);
                    bar.addView(tvHdr, new LinearLayout.LayoutParams(0, -2, 1f));

                    TextView btnClose = new TextView(ctx);
                    btnClose.setText("  ✕ Close  ");
                    btnClose.setTextColor(0xFFFCA5A5);
                    btnClose.setTextSize(14);
                    btnClose.setPadding(UiKit.dp(ctx, 10), UiKit.dp(ctx, 6), UiKit.dp(ctx, 10), UiKit.dp(ctx, 6));
                    btnClose.setTypeface(Typeface.DEFAULT_BOLD);
                    btnClose.setOnClickListener(new View.OnClickListener() {
                        @Override public void onClick(View v) {
                            dismissedUntilMs = System.currentTimeMillis() + 20_000L;
                            hide();
                        }
                    });
                    bar.addView(btnClose);
                    root.addView(bar);

                    ivFrame = new ImageView(ctx);
                    ivFrame.setScaleType(ImageView.ScaleType.FIT_CENTER);
                    root.addView(ivFrame, new LinearLayout.LayoutParams(UiKit.dp(ctx, 260), UiKit.dp(ctx, 165)));

                    int type = Build.VERSION.SDK_INT >= 26
                            ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                            : WindowManager.LayoutParams.TYPE_PHONE;
                    WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
                            WindowManager.LayoutParams.WRAP_CONTENT,
                            WindowManager.LayoutParams.WRAP_CONTENT,
                            type,
                            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
                            PixelFormat.TRANSLUCENT);
                    lp.gravity = Gravity.BOTTOM | Gravity.END;
                    lp.x = UiKit.dp(ctx, 20);
                    lp.y = UiKit.dp(ctx, 24);
                    wm.addView(root, lp);
                    visible = true;
                    startFrameLoop();
                } catch (Throwable ignored) {}
            }
        });
    }

    private synchronized void startFrameLoop() {
        if (runningLoop) return;
        runningLoop = true;
        new Thread(new Runnable() {
            @Override public void run() {
                try {
                    while (runningLoop && visible) {
                        HttpURLConnection conn = null;
                        try {
                            final String view = activeView;
                            conn = (HttpURLConnection) new URL("http://127.0.0.1:8555/snap.jpg?view=" + view).openConnection();
                            conn.setConnectTimeout(1000);
                            conn.setReadTimeout(1500);
                            if (conn.getResponseCode() == 200) {
                                try (InputStream is = conn.getInputStream()) {
                                    final Bitmap bmp = BitmapFactory.decodeStream(is);
                                    if (bmp != null) {
                                        ui.post(new Runnable() {
                                            @Override public void run() {
                                                if (ivFrame != null && visible && runningLoop) {
                                                    ivFrame.setImageBitmap(bmp);
                                                    if (tvHdr != null) tvHdr.setText("CURB CAM · " + view.toUpperCase());
                                                }
                                            }
                                        });
                                    }
                                }
                            }
                        } catch (Throwable ignored) {
                        } finally {
                            if (conn != null) conn.disconnect();
                        }
                        try { Thread.sleep(360L); } catch (InterruptedException ignored) { break; }
                    }
                } finally {
                    runningLoop = false;
                }
            }
        }, "Pb7CurbCam").start();
    }

    public synchronized void hide() {
        runningLoop = false;
        if (!visible) return;
        visible = false;
        ui.post(new Runnable() {
            @Override public void run() {
                if (root != null && wm != null) {
                    try { wm.removeView(root); } catch (Throwable ignored) {}
                    root = null;
                    ivFrame = null;
                }
            }
        });
    }
}
