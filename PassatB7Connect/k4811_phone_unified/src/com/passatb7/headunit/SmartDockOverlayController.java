package com.passatb7.headunit;

import android.app.AlertDialog;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.PixelFormat;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.media.AudioManager;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Persistent VW MIB3 / DUDUOS 3.8-inspired frosted-glass Smart Driving Dock overlay.
 *  - Bottom (horizontal) or Left (vertical) edge placement; Standard (58 dp) or Compact (48 dp).
 *  - Fixed Home button + 6 customizable quick-app slots with async icon cache and edit-lock toggle.
 *  - Live Dual-Zone Climatronic strip, Media/Volume popover, Speed+DQ250 Gear+Temp+Alert pill,
 *    and Clock + Notification unread dot.
 *  - Instant 1-tap collapse to draggable floating VW dot, plus 1-tap Turn Off in Quick Dock Menu.
 *  - Automatically yields during MainActivity, Reverse (canGear == 1), active calls, and PIN lock.
 */
public final class SmartDockOverlayController {
    public static final int POS_BOTTOM = 0;
    public static final int POS_LEFT = 1;
    public static final int SIZE_STANDARD = 0;
    public static final int SIZE_COMPACT = 1;

    private static final String PREFS = "pb7_smart_dock";
    private static final String KEY_ENABLED = "dock_enabled";
    private static final String KEY_POS = "dock_pos";
    private static final String KEY_SIZE = "dock_size";
    private static final String KEY_EDIT_LOCK = "dock_edit_lock";
    private static final String KEY_COLLAPSED = "dock_collapsed";
    private static final String KEY_DOT_X = "dot_x";
    private static final String KEY_DOT_Y = "dot_y";
    private static final String KEY_SLOT_PREFIX = "slot_pkg_";

    private static final String TOKEN_PHONE = "@pb7:phone";
    private static final String TOKEN_DRIVE = "@pb7:drive";
    private static final int SLOT_COUNT = 6;

    public interface Callbacks {
        void onOpenMainPage(int pageIndex);
        void onOpenNotifications();
        void onTapClimate(CarTelemetry t);
        void onDockEnabledChanged(boolean enabled);
        int getUnreadNotifCount();
    }

    private final Context ctx;
    private final WindowManager wm;
    private final Callbacks callbacks;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final ExecutorService iconExec = Executors.newSingleThreadExecutor();
    private final Map<String, Bitmap> iconCache = new HashMap<>();
    private final SimpleDateFormat clockFmt = new SimpleDateFormat("HH:mm", Locale.getDefault());

    private volatile boolean hostActivityVisible = false;
    private volatile boolean lastCallShowing = false;
    private volatile boolean lastIgnitionLocked = false;
    private volatile CarTelemetry lastTelemetry;
    private volatile boolean collapsed = false;
    private volatile boolean destroyed = false;

    private View barRoot;
    private View dotRoot;
    private View volRoot;
    private AlertDialog activeDialog;
    private TextView tvDotMain;
    private WindowManager.LayoutParams dotLp;

    private LinearLayout dockShell;
    private final ImageView[] slotIcons = new ImageView[SLOT_COUNT];
    private final TextView[] slotFallback = new TextView[SLOT_COUNT];
    private TextView tvClimate, tvMedia, tvVitals, tvAmb, tvClock;
    private View unreadDot;

    // Dirty-check cache to keep 1 Hz ticks lightweight
    private String prevClimate = "";
    private int prevClimateFan = -1;
    private boolean prevClimateAcOn = false;
    private String prevMedia = "";
    private String prevVitals = "";
    private String prevAmb = "";
    private String prevClock = "";
    private int prevUnread = -1;
    private int prevThemeState = -1;
    private int prevDotBorder = 0;
    private boolean prevAlertActive = false;
    private boolean lastWarningForTap = false;
    private LinearLayout climatePill;
    private TextView tvClimateLeft, tvClimateRight;
    private LinearLayout climateFanMini;

    private final Runnable hideVolTask = new Runnable() {
        @Override public void run() { hideVolumePopover(); }
    };

    public SmartDockOverlayController(Context context, Callbacks callbacks) {
        this.ctx = context.getApplicationContext();
        this.wm = (WindowManager) this.ctx.getSystemService(Context.WINDOW_SERVICE);
        this.callbacks = callbacks;
        this.collapsed = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY_COLLAPSED, false);
    }

    public static boolean isEnabled(Context ctx) {
        return ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY_ENABLED, true);
    }

    public static void setEnabled(Context ctx, boolean en) {
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(KEY_ENABLED, en).apply();
    }

    public static int getPosition(Context ctx) {
        return ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getInt(KEY_POS, POS_BOTTOM);
    }

    public static void setPosition(Context ctx, int pos) {
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                .putInt(KEY_POS, pos == POS_LEFT ? POS_LEFT : POS_BOTTOM).apply();
    }

    public static int getSizePreset(Context ctx) {
        return ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getInt(KEY_SIZE, SIZE_STANDARD);
    }

    public static void setSizePreset(Context ctx, int size) {
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                .putInt(KEY_SIZE, size == SIZE_COMPACT ? SIZE_COMPACT : SIZE_STANDARD).apply();
    }

    public static boolean isEditLocked(Context ctx) {
        return ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY_EDIT_LOCK, false);
    }

    public static void setEditLocked(Context ctx, boolean locked) {
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(KEY_EDIT_LOCK, locked).apply();
    }

    public static void resetDefaultSlots(Context ctx) {
        SharedPreferences.Editor ed = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit();
        for (int i = 0; i < SLOT_COUNT; i++) ed.remove(KEY_SLOT_PREFIX + i);
        ed.apply();
    }

    public boolean toggle() {
        boolean next = !isEnabled(ctx);
        setEnabled(ctx, next);
        if (next) {
            collapsed = false;
            ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(KEY_COLLAPSED, false).apply();
        }
        syncVisibility();
        if (callbacks != null) callbacks.onDockEnabledChanged(next);
        return next;
    }

    public void applyStyle(final int pos, final int size) {
        setPosition(ctx, pos);
        setSizePreset(ctx, size);
        ui.post(new Runnable() {
            @Override public void run() {
                dismissActiveDialog();
                detachBar();
                detachDot();
                hideVolumePopover();
                resetDirtyCache();
                syncVisibilityOnUi();
                if (lastTelemetry != null && (barRoot != null || dotRoot != null)) {
                    bindLiveData(lastTelemetry);
                }
            }
        });
    }

    public void setHostActivityVisible(boolean visible) {
        this.hostActivityVisible = visible;
        syncVisibility();
    }

    public void update(final CarTelemetry t, final boolean callShowing, final boolean ignitionLocked) {
        this.lastTelemetry = t;
        this.lastCallShowing = callShowing;
        this.lastIgnitionLocked = ignitionLocked;
        ui.post(new Runnable() {
            @Override public void run() {
                syncVisibilityOnUi();
                if (barRoot != null || dotRoot != null) {
                    bindLiveData(t);
                }
            }
        });
    }

    public void hide() {
        destroyed = true;
        Runnable tearDown = new Runnable() {
            @Override public void run() {
                dismissActiveDialog();
                detachBar();
                detachDot();
                hideVolumePopover();
            }
        };
        if (Looper.myLooper() == Looper.getMainLooper()) {
            tearDown.run();
        } else {
            ui.post(tearDown);
        }
        iconExec.shutdownNow();
    }

    private void syncVisibility() {
        ui.post(new Runnable() {
            @Override public void run() {
                syncVisibilityOnUi();
                if (lastTelemetry != null && (barRoot != null || dotRoot != null)) {
                    bindLiveData(lastTelemetry);
                }
            }
        });
    }

    private void syncVisibilityOnUi() {
        int gear = lastTelemetry != null ? lastTelemetry.canGear : -1;
        boolean shouldShow = OemOverlayState.shouldShowDock(
                isEnabled(ctx), hostActivityVisible, lastCallShowing, gear, lastIgnitionLocked);
        if (!shouldShow || !Settings.canDrawOverlays(ctx)) {
            dismissActiveDialog();
            detachBar();
            detachDot();
            hideVolumePopover();
            return;
        }
        if (collapsed) {
            detachBar();
            hideVolumePopover();
            if (dotRoot == null) attachDot();
        } else {
            detachDot();
            if (barRoot == null) attachBar();
        }
    }

    private void attachBar() {
        if (barRoot != null || wm == null || !Settings.canDrawOverlays(ctx)) return;
        try {
            int pos = getPosition(ctx);
            int sz = getSizePreset(ctx);
            boolean isLeft = (pos == POS_LEFT);
            boolean compact = (sz == SIZE_COMPACT);

            FrameLayout outer = new FrameLayout(ctx);
            int margin = UiKit.dp(ctx, 6);
            outer.setPadding(margin, margin, margin, margin);

            dockShell = new LinearLayout(ctx);
            dockShell.setOrientation(isLeft ? LinearLayout.VERTICAL : LinearLayout.HORIZONTAL);
            dockShell.setGravity(Gravity.CENTER);
            int padH = UiKit.dp(ctx, isLeft ? 5 : 10);
            int padV = UiKit.dp(ctx, isLeft ? 8 : 5);
            dockShell.setPadding(padH, padV, padH, padV);
            dockShell.setElevation(UiKit.dp(ctx, 12));
            dockShell.setOnLongClickListener(new View.OnLongClickListener() {
                @Override public boolean onLongClick(View v) { showQuickDockMenu(); return true; }
            });

            int iconBoxDp = compact ? 34 : 40;
            int iconBoxPx = UiKit.dp(ctx, iconBoxDp);

            // Scrollable app-slot container prevents overflow on 600dp vertical or high-DPI screens
            LinearLayout appsStrip = new LinearLayout(ctx);
            appsStrip.setOrientation(isLeft ? LinearLayout.VERTICAL : LinearLayout.HORIZONTAL);
            appsStrip.setGravity(Gravity.CENTER);

            // Fixed Home button
            View homeBtn = makeGlyphButton("\u2302", "Home", iconBoxPx, 0xFF1E293B, UiKit.TEXT_PRIMARY);
            homeBtn.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) { launchHome(); }
            });
            homeBtn.setOnLongClickListener(new View.OnLongClickListener() {
                @Override public boolean onLongClick(View v) { showQuickDockMenu(); return true; }
            });
            addWithGap(appsStrip, homeBtn, isLeft, UiKit.dp(ctx, 4));

            // 6 customizable app slots
            for (int i = 0; i < SLOT_COUNT; i++) {
                final int slotIdx = i;
                FrameLayout slotBox = makeAppSlotView(slotIdx, iconBoxPx);
                slotBox.setOnClickListener(new View.OnClickListener() {
                    @Override public void onClick(View v) { launchSlot(slotIdx); }
                });
                slotBox.setOnLongClickListener(new View.OnLongClickListener() {
                    @Override public boolean onLongClick(View v) {
                        if (isEditLocked(ctx)) {
                            showQuickDockMenu();
                        } else {
                            showSlotPickerDialog(slotIdx);
                        }
                        return true;
                    }
                });
                addWithGap(appsStrip, slotBox, isLeft, UiKit.dp(ctx, 4));
            }

            if (isLeft) {
                ScrollView sv = new ScrollView(ctx);
                sv.setVerticalScrollBarEnabled(false);
                sv.setOverScrollMode(View.OVER_SCROLL_NEVER);
                sv.addView(appsStrip, new FrameLayout.LayoutParams(-2, -2));
                dockShell.addView(sv, new LinearLayout.LayoutParams(-2, 0, 1f));
            } else {
                HorizontalScrollView hsv = new HorizontalScrollView(ctx);
                hsv.setHorizontalScrollBarEnabled(false);
                hsv.setOverScrollMode(View.OVER_SCROLL_NEVER);
                hsv.addView(appsStrip, new FrameLayout.LayoutParams(-2, -2));
                dockShell.addView(hsv, new LinearLayout.LayoutParams(0, -2, 1.45f));
            }

            addDivider(dockShell, isLeft);

            // Live Dual-Zone Climatronic pill (with 7-segment mini fan bar in Bottom mode)
            climatePill = new LinearLayout(ctx);
            climatePill.setOrientation(isLeft ? LinearLayout.VERTICAL : LinearLayout.HORIZONTAL);
            climatePill.setGravity(Gravity.CENTER);
            climatePill.setPadding(UiKit.dp(ctx, 8), UiKit.dp(ctx, 4), UiKit.dp(ctx, 8), UiKit.dp(ctx, 4));
            climatePill.setBackground(UiKit.rippleRect(ctx, 0x441E293B, 0x4438BDF8, 10f, 0x4438BDF8, 1f));
            climatePill.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    if (callbacks != null && lastTelemetry != null) callbacks.onTapClimate(lastTelemetry);
                }
            });
            climatePill.setOnLongClickListener(new View.OnLongClickListener() {
                @Override public boolean onLongClick(View v) { showQuickDockMenu(); return true; }
            });

            if (isLeft) {
                tvClimate = new TextView(ctx);
                tvClimate.setText("AC\nOFF");
                tvClimate.setTextColor(UiKit.TEXT_PRIMARY);
                tvClimate.setTextSize(compact ? 10 : 11);
                tvClimate.setTypeface(Typeface.DEFAULT_BOLD);
                tvClimate.setGravity(Gravity.CENTER);
                climatePill.addView(tvClimate);
                tvClimateLeft = null;
                tvClimateRight = null;
                climateFanMini = null;
            } else {
                tvClimate = null;
                tvClimateLeft = new TextView(ctx);
                tvClimateLeft.setText("AC");
                tvClimateLeft.setTextColor(UiKit.TEXT_PRIMARY);
                tvClimateLeft.setTextSize(compact ? 12 : 13);
                tvClimateLeft.setTypeface(Typeface.DEFAULT_BOLD);
                climatePill.addView(tvClimateLeft);

                climateFanMini = new LinearLayout(ctx);
                climateFanMini.setOrientation(LinearLayout.HORIZONTAL);
                climateFanMini.setGravity(Gravity.BOTTOM);
                LinearLayout.LayoutParams mfLp = new LinearLayout.LayoutParams(-2, UiKit.dp(ctx, 16));
                mfLp.leftMargin = UiKit.dp(ctx, 7);
                mfLp.rightMargin = UiKit.dp(ctx, 7);
                climatePill.addView(climateFanMini, mfLp);

                tvClimateRight = new TextView(ctx);
                tvClimateRight.setText("OFF");
                tvClimateRight.setTextColor(UiKit.TEXT_MUTED);
                tvClimateRight.setTextSize(compact ? 12 : 13);
                tvClimateRight.setTypeface(Typeface.DEFAULT_BOLD);
                climatePill.addView(tvClimateRight);
            }
            addWithGap(dockShell, climatePill, isLeft, UiKit.dp(ctx, 6));

            if (!isLeft) {
                // Media now-playing + comfortable 44dp volume button (Bottom horizontal mode)
                LinearLayout mediaGroup = new LinearLayout(ctx);
                mediaGroup.setOrientation(LinearLayout.HORIZONTAL);
                mediaGroup.setGravity(Gravity.CENTER_VERTICAL);
                mediaGroup.setPadding(UiKit.dp(ctx, 8), 0, UiKit.dp(ctx, 2), 0);
                mediaGroup.setBackground(UiKit.roundRect(ctx, 0x331E293B, 10f, 0x33475569, 1f));

                tvMedia = new TextView(ctx);
                tvMedia.setText("\u266A Ready");
                tvMedia.setTextColor(UiKit.TEXT_SECONDARY);
                tvMedia.setTextSize(compact ? 11 : 12);
                tvMedia.setSingleLine(true);
                tvMedia.setEllipsize(TextUtils.TruncateAt.END);
                tvMedia.setMaxWidth(UiKit.dp(ctx, 118));
                tvMedia.setOnClickListener(new View.OnClickListener() {
                    @Override public void onClick(View v) { launchSlot(1); }
                });
                mediaGroup.addView(tvMedia);

                TextView btnVol = new TextView(ctx);
                btnVol.setText("\uD83D\uDD0A");
                btnVol.setTextSize(15);
                btnVol.setGravity(Gravity.CENTER);
                btnVol.setBackground(UiKit.rippleRect(ctx, 0x00000000, 0x4438BDF8, 8f, 0, 0));
                btnVol.setOnClickListener(new View.OnClickListener() {
                    @Override public void onClick(View v) { toggleVolumePopover(); }
                });
                int volSz = UiKit.dp(ctx, compact ? 38 : 44);
                mediaGroup.addView(btnVol, new LinearLayout.LayoutParams(volSz, volSz));

                LinearLayout.LayoutParams mgLp = new LinearLayout.LayoutParams(-2, -2);
                mgLp.leftMargin = UiKit.dp(ctx, 6);
                mgLp.rightMargin = UiKit.dp(ctx, 6);
                dockShell.addView(mediaGroup, mgLp);
            } else {
                tvMedia = null;
                TextView btnVol = makeGlyphButton("\uD83D\uDD0A", "Vol", iconBoxPx, 0x331E293B, UiKit.TEXT_PRIMARY);
                btnVol.setOnClickListener(new View.OnClickListener() {
                    @Override public void onClick(View v) { toggleVolumePopover(); }
                });
                addWithGap(dockShell, btnVol, true, UiKit.dp(ctx, 5));
            }

            // Vehicle Status pill (Speed + Gear)
            tvVitals = new TextView(ctx);
            tvVitals.setText("0 \u00b7 P");
            tvVitals.setTextColor(UiKit.TEXT_PRIMARY);
            tvVitals.setTextSize(compact ? 12 : 13);
            tvVitals.setTypeface(Typeface.DEFAULT_BOLD);
            tvVitals.setGravity(Gravity.CENTER);
            tvVitals.setSingleLine(!isLeft);
            tvVitals.setPadding(UiKit.dp(ctx, 8), UiKit.dp(ctx, 5), UiKit.dp(ctx, 8), UiKit.dp(ctx, 5));
            tvVitals.setBackground(UiKit.rippleRect(ctx, 0x551E293B, 0x4438BDF8, 10f, 0x5538BDF8, 1f));
            tvVitals.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    if (callbacks != null) callbacks.onOpenMainPage(lastWarningForTap ? 2 : 0);
                }
            });
            addWithGap(dockShell, tvVitals, isLeft, UiKit.dp(ctx, 5));

            if (!isLeft) {
                tvAmb = new TextView(ctx);
                tvAmb.setText("--\u00b0");
                tvAmb.setTextColor(UiKit.TEXT_SECONDARY);
                tvAmb.setTextSize(compact ? 11 : 12);
                tvAmb.setTypeface(Typeface.DEFAULT_BOLD);
                tvAmb.setPadding(UiKit.dp(ctx, 6), 0, UiKit.dp(ctx, 6), 0);
                dockShell.addView(tvAmb);
            } else {
                tvAmb = null;
            }

            // Clock + Notification Unread Dot
            FrameLayout clockWrap = new FrameLayout(ctx);
            clockWrap.setPadding(UiKit.dp(ctx, 6), UiKit.dp(ctx, 4), UiKit.dp(ctx, 6), UiKit.dp(ctx, 4));
            clockWrap.setBackground(UiKit.rippleRect(ctx, 0x331E293B, 0x44FFFFFF, 10f, 0, 0));
            tvClock = new TextView(ctx);
            tvClock.setText(clockFmt.format(new Date()));
            tvClock.setTextColor(UiKit.TEXT_PRIMARY);
            tvClock.setTextSize(compact ? 12 : 13);
            tvClock.setTypeface(Typeface.DEFAULT_BOLD);
            tvClock.setGravity(Gravity.CENTER);
            clockWrap.addView(tvClock);

            unreadDot = new View(ctx);
            unreadDot.setBackground(UiKit.circle(ctx, UiKit.ACCENT_RED, 0xFFFFFFFF, 1f));
            unreadDot.setVisibility(View.GONE);
            FrameLayout.LayoutParams udLp = new FrameLayout.LayoutParams(UiKit.dp(ctx, 8), UiKit.dp(ctx, 8));
            udLp.gravity = Gravity.TOP | Gravity.END;
            clockWrap.addView(unreadDot, udLp);

            clockWrap.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    if (callbacks != null) callbacks.onOpenNotifications();
                }
            });
            clockWrap.setOnLongClickListener(new View.OnLongClickListener() {
                @Override public boolean onLongClick(View v) { showQuickDockMenu(); return true; }
            });
            addWithGap(dockShell, clockWrap, isLeft, UiKit.dp(ctx, 5));

            // 1-tap Collapse Button (automotive 42-44dp target)
            TextView btnCollapse = new TextView(ctx);
            btnCollapse.setText(isLeft ? "\u25C2" : "\u25BE");
            btnCollapse.setTextColor(UiKit.TEXT_SECONDARY);
            btnCollapse.setTextSize(16);
            btnCollapse.setTypeface(Typeface.DEFAULT_BOLD);
            btnCollapse.setGravity(Gravity.CENTER);
            btnCollapse.setBackground(UiKit.rippleRect(ctx, 0x441E293B, 0x44FFFFFF, 10f, 0x4464748B, 1f));
            btnCollapse.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) { setCollapsed(true); }
            });
            btnCollapse.setOnLongClickListener(new View.OnLongClickListener() {
                @Override public boolean onLongClick(View v) { showQuickDockMenu(); return true; }
            });
            int colSz = UiKit.dp(ctx, compact ? 38 : 44);
            LinearLayout.LayoutParams colLp = new LinearLayout.LayoutParams(colSz, colSz);
            if (isLeft) colLp.topMargin = UiKit.dp(ctx, 6);
            else colLp.leftMargin = UiKit.dp(ctx, 6);
            dockShell.addView(btnCollapse, colLp);

            int barDim = UiKit.dp(ctx, isLeft ? (compact ? 54 : 64) : (compact ? 48 : 58));
            FrameLayout.LayoutParams shellLp = isLeft
                    ? new FrameLayout.LayoutParams(barDim, -1)
                    : new FrameLayout.LayoutParams(-1, barDim);
            outer.addView(dockShell, shellLp);

            int type = Build.VERSION.SDK_INT >= 26
                    ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                    : WindowManager.LayoutParams.TYPE_PHONE;
            WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
                    isLeft ? WindowManager.LayoutParams.WRAP_CONTENT : WindowManager.LayoutParams.MATCH_PARENT,
                    isLeft ? WindowManager.LayoutParams.MATCH_PARENT : WindowManager.LayoutParams.WRAP_CONTENT,
                    type,
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                            | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
                            | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                    PixelFormat.TRANSLUCENT);
            lp.gravity = isLeft ? (Gravity.START | Gravity.CENTER_VERTICAL) : (Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);

            barRoot = outer;
            wm.addView(barRoot, lp);
            resetDirtyCache();
            loadSlotIconsAsync();
        } catch (Throwable ignored) {
            barRoot = null;
        }
    }

    private void detachBar() {
        if (barRoot != null && wm != null) {
            try { wm.removeViewImmediate(barRoot); } catch (Throwable ignored) {}
            barRoot = null;
            dockShell = null;
        }
    }

    private void attachDot() {
        if (dotRoot != null || wm == null || !Settings.canDrawOverlays(ctx)) return;
        try {
            int sz = UiKit.dp(ctx, 46);
            final int maxX = Math.max(0, ctx.getResources().getDisplayMetrics().widthPixels - sz);
            final int maxY = Math.max(0, ctx.getResources().getDisplayMetrics().heightPixels - sz);
            tvDotMain = new TextView(ctx);
            tvDotMain.setText("SD");
            tvDotMain.setTextColor(UiKit.TEXT_PRIMARY);
            tvDotMain.setTextSize(12);
            tvDotMain.setTypeface(Typeface.DEFAULT_BOLD);
            tvDotMain.setGravity(Gravity.CENTER);
            prevDotBorder = UiKit.ACCENT_CYAN;
            tvDotMain.setBackground(UiKit.circle(ctx, 0xDF0B1220, prevDotBorder, 1.5f));
            tvDotMain.setElevation(UiKit.dp(ctx, 10));

            int type = Build.VERSION.SDK_INT >= 26
                    ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                    : WindowManager.LayoutParams.TYPE_PHONE;
            dotLp = new WindowManager.LayoutParams(
                    sz, sz, type,
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                            | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
                            | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                    PixelFormat.TRANSLUCENT);
            dotLp.gravity = Gravity.BOTTOM | Gravity.END;
            SharedPreferences sp = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
            dotLp.x = Math.max(0, Math.min(maxX, sp.getInt(KEY_DOT_X, UiKit.dp(ctx, 16))));
            dotLp.y = Math.max(0, Math.min(maxY, sp.getInt(KEY_DOT_Y, UiKit.dp(ctx, 16))));

            tvDotMain.setOnTouchListener(new View.OnTouchListener() {
                private int startX, startY;
                private float downX, downY;
                private boolean dragged;
                private boolean longHandled;
                private final Runnable longPressTask = new Runnable() {
                    @Override public void run() {
                        if (!dragged) {
                            longHandled = true;
                            showQuickDockMenu();
                        }
                    }
                };

                @Override public boolean onTouch(View v, MotionEvent ev) {
                    if (dotLp == null) return false;
                    switch (ev.getActionMasked()) {
                        case MotionEvent.ACTION_DOWN:
                            startX = dotLp.x;
                            startY = dotLp.y;
                            downX = ev.getRawX();
                            downY = ev.getRawY();
                            dragged = false;
                            longHandled = false;
                            ui.postDelayed(longPressTask, 550L);
                            return true;
                        case MotionEvent.ACTION_MOVE:
                            float dx = ev.getRawX() - downX;
                            float dy = ev.getRawY() - downY;
                            if (Math.abs(dx) > 10 || Math.abs(dy) > 10) {
                                dragged = true;
                                ui.removeCallbacks(longPressTask);
                            }
                            if (dragged) {
                                dotLp.x = Math.max(0, Math.min(maxX, startX - Math.round(dx)));
                                dotLp.y = Math.max(0, Math.min(maxY, startY - Math.round(dy)));
                                try { wm.updateViewLayout(dotRoot, dotLp); } catch (Throwable ignored) {}
                            }
                            return true;
                        case MotionEvent.ACTION_UP:
                        case MotionEvent.ACTION_CANCEL:
                            ui.removeCallbacks(longPressTask);
                            if (dragged) {
                                ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                                        .putInt(KEY_DOT_X, dotLp.x).putInt(KEY_DOT_Y, dotLp.y).apply();
                            } else if (!longHandled) {
                                setCollapsed(false);
                            }
                            return true;
                    }
                    return false;
                }
            });

            dotRoot = tvDotMain;
            wm.addView(dotRoot, dotLp);
        } catch (Throwable ignored) {
            dotRoot = null;
        }
    }

    private void detachDot() {
        if (dotRoot != null && wm != null) {
            try { wm.removeViewImmediate(dotRoot); } catch (Throwable ignored) {}
            dotRoot = null;
            tvDotMain = null;
        }
    }

    private void setCollapsed(boolean next) {
        collapsed = next;
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(KEY_COLLAPSED, next).apply();
        syncVisibility();
    }

    private void bindLiveData(CarTelemetry t) {
        boolean night = t != null && t.effectiveNightMode();
        boolean overSpd = t != null && t.speedLimitWarnKmh >= 30 && t.effectiveSpeedKmh() > t.speedLimitWarnKmh;
        boolean alert = t != null && (t.dpfRegenActive || overSpd || t.doorMask != 0);
        lastWarningForTap = alert;

        int speedInt = t != null ? Math.round(t.effectiveSpeedKmh()) : 0;
        if (tvDotMain != null) {
            String dotTxt = speedInt > 0 ? String.valueOf(speedInt) : "SD";
            if (!dotTxt.equals(tvDotMain.getText().toString())) {
                tvDotMain.setText(dotTxt);
            }
            int dotBorder = alert ? UiKit.ACCENT_RED : (night ? UiKit.ACCENT_AMBER : UiKit.ACCENT_CYAN);
            if (dotBorder != prevDotBorder) {
                prevDotBorder = dotBorder;
                tvDotMain.setBackground(UiKit.circle(ctx, 0xDF0B1220, dotBorder, 1.5f));
            }
        }

        if (barRoot == null || dockShell == null) return;

        int themeState = (night ? 2 : 0) | (alert ? 1 : 0);
        if (themeState != prevThemeState) {
            prevThemeState = themeState;
            int bg = night ? 0xEB090E18 : 0xE6111B2B;
            int border = alert ? 0xCCEF4444 : (night ? 0x88F59E0B : 0x8838BDF8);
            dockShell.setBackground(UiKit.roundRect(ctx, bg, 16f, border, 1.2f));
        }

        boolean isLeft = (getPosition(ctx) == POS_LEFT);

        // Climatronic (with 7-segment mini fan bar in Bottom mode)
        boolean acOn = t != null && t.acOn;
        int fan = acOn ? Math.max(0, Math.min(7, t.acFanLevel)) : 0;
        String lStr = acOn ? formatShortTemp(t.acLeftTemp) : "AC";
        String rStr = acOn ? formatShortTemp(t.acRightTemp > 5f ? t.acRightTemp : t.acLeftTemp) : "OFF";
        String climKey = lStr + "|" + rStr + "|" + fan + "|" + acOn + "|" + (night ? 1 : 0);
        if (!climKey.equals(prevClimate)) {
            prevClimate = climKey;
            prevClimateFan = fan;
            prevClimateAcOn = acOn;
            if (isLeft && tvClimate != null) {
                tvClimate.setText(acOn ? (lStr + "\n" + rStr) : "AC\nOFF");
                tvClimate.setTextColor(acOn ? UiKit.TEXT_PRIMARY : UiKit.TEXT_MUTED);
            } else if (tvClimateLeft != null && tvClimateRight != null && climateFanMini != null) {
                tvClimateLeft.setText(lStr);
                tvClimateLeft.setTextColor(acOn ? tempTint(t.acLeftTemp) : UiKit.TEXT_MUTED);
                tvClimateRight.setText(rStr);
                tvClimateRight.setTextColor(acOn ? tempTint(t.acRightTemp > 5f ? t.acRightTemp : t.acLeftTemp) : UiKit.TEXT_MUTED);
                climateFanMini.removeAllViews();
                int lit = night ? UiKit.ACCENT_AMBER : UiKit.ACCENT_CYAN;
                for (int i = 1; i <= 7; i++) {
                    View seg = new View(ctx);
                    LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(UiKit.dp(ctx, 3.5f), UiKit.dp(ctx, 4 + i * 1.5f));
                    slp.leftMargin = UiKit.dp(ctx, 1);
                    slp.rightMargin = UiKit.dp(ctx, 1);
                    seg.setBackground(UiKit.roundRect(ctx, (acOn && i <= fan) ? lit : 0x3364748B, 1.5f, 0, 0));
                    climateFanMini.addView(seg, slp);
                }
            }
        }

        // Media track
        if (tvMedia != null) {
            String track = (t != null && !TextUtils.isEmpty(t.mediaTrack)) ? ("\u266A " + t.mediaTrack) : "\u266A Media";
            if (!track.equals(prevMedia)) {
                prevMedia = track;
                tvMedia.setText(track);
                tvMedia.setTextColor((t != null && !TextUtils.isEmpty(t.mediaTrack)) ? UiKit.TEXT_PRIMARY : UiKit.TEXT_SECONDARY);
            }
        }

        // Vitals (Speed + DQ250 Gear)
        String gearLbl = "P";
        if (t != null) {
            Object[] gi = t.computeGearTelemetry();
            int g = (Integer) gi[0];
            gearLbl = g > 0 ? ("D" + g) : String.valueOf(gi[3]);
        }
        String vitals = isLeft
                ? (speedInt + "\n" + gearLbl)
                : (speedInt + " km/h \u00b7 " + gearLbl + (t != null && t.dpfRegenActive ? " \uD83D\uDD25" : ""));
        if ((!vitals.equals(prevVitals) || alert != prevAlertActive) && tvVitals != null) {
            prevVitals = vitals;
            prevAlertActive = alert;
            tvVitals.setText(vitals);
            int vBg = alert ? 0xAA7F1D1D : 0x551E293B;
            int vBorder = alert ? UiKit.ACCENT_RED : (night ? 0x88F59E0B : 0x6638BDF8);
            tvVitals.setBackground(UiKit.rippleRect(ctx, vBg, 0x44FFFFFF, 10f, vBorder, 1f));
            tvVitals.setTextColor(alert ? 0xFFFCA5A5 : (night ? 0xFFFDE68A : UiKit.TEXT_PRIMARY));
        }

        // Ambient temp
        if (tvAmb != null) {
            String amb = (t != null && !TextUtils.isEmpty(t.canOutTemp)) ? t.canOutTemp : "--\u00b0";
            if (!amb.equals(prevAmb)) {
                prevAmb = amb;
                tvAmb.setText(amb);
            }
        }

        // Clock & unread badge
        String clk = clockFmt.format(new Date());
        if (!clk.equals(prevClock) && tvClock != null) {
            prevClock = clk;
            tvClock.setText(clk);
        }
        int unread = callbacks != null ? callbacks.getUnreadNotifCount() : 0;
        if (unread != prevUnread && unreadDot != null) {
            prevUnread = unread;
            unreadDot.setVisibility(unread > 0 ? View.VISIBLE : View.GONE);
        }
    }

    private void resetDirtyCache() {
        prevClimate = "";
        prevMedia = "";
        prevVitals = "";
        prevAmb = "";
        prevClock = "";
        prevUnread = -1;
        prevThemeState = -1;
    }

    private FrameLayout makeAppSlotView(int idx, int boxPx) {
        FrameLayout box = new FrameLayout(ctx);
        box.setBackground(UiKit.rippleRect(ctx, 0x441E293B, 0x4438BDF8, 10f, 0x3364748B, 1f));
        box.setLayoutParams(new LinearLayout.LayoutParams(boxPx, boxPx));

        ImageView iv = new ImageView(ctx);
        iv.setScaleType(ImageView.ScaleType.FIT_CENTER);
        int pad = UiKit.dp(ctx, 5);
        iv.setPadding(pad, pad, pad, pad);
        iv.setVisibility(View.GONE);
        box.addView(iv, new FrameLayout.LayoutParams(-1, -1));
        slotIcons[idx] = iv;

        TextView tv = new TextView(ctx);
        tv.setText(defaultGlyph(idx));
        tv.setTextColor(UiKit.TEXT_PRIMARY);
        tv.setTextSize(idx == 3 || idx == 4 ? 11 : 15);
        tv.setTypeface(Typeface.DEFAULT_BOLD);
        tv.setGravity(Gravity.CENTER);
        box.addView(tv, new FrameLayout.LayoutParams(-1, -1));
        slotFallback[idx] = tv;
        return box;
    }

    private TextView makeGlyphButton(String glyph, String desc, int boxPx, int bg, int fg) {
        TextView tv = new TextView(ctx);
        tv.setText(glyph);
        tv.setContentDescription(desc);
        tv.setTextColor(fg);
        tv.setTextSize(17);
        tv.setTypeface(Typeface.DEFAULT_BOLD);
        tv.setGravity(Gravity.CENTER);
        tv.setBackground(UiKit.rippleRect(ctx, bg, 0x4438BDF8, 10f, 0x4464748B, 1f));
        tv.setLayoutParams(new LinearLayout.LayoutParams(boxPx, boxPx));
        return tv;
    }

    private void addWithGap(LinearLayout parent, View child, boolean vertical, int gapPx) {
        LinearLayout.LayoutParams lp = child.getLayoutParams() instanceof LinearLayout.LayoutParams
                ? (LinearLayout.LayoutParams) child.getLayoutParams()
                : new LinearLayout.LayoutParams(-2, -2);
        if (parent.getChildCount() > 0) {
            if (vertical) lp.topMargin = gapPx;
            else lp.leftMargin = gapPx;
        }
        parent.addView(child, lp);
    }

    private void addDivider(LinearLayout parent, boolean vertical) {
        View div = new View(ctx);
        div.setBackgroundColor(0x4464748B);
        LinearLayout.LayoutParams lp = vertical
                ? new LinearLayout.LayoutParams(UiKit.dp(ctx, 32), UiKit.dp(ctx, 1))
                : new LinearLayout.LayoutParams(UiKit.dp(ctx, 1), UiKit.dp(ctx, 26));
        if (vertical) {
            lp.topMargin = UiKit.dp(ctx, 6);
            lp.bottomMargin = UiKit.dp(ctx, 2);
        } else {
            lp.leftMargin = UiKit.dp(ctx, 8);
            lp.rightMargin = UiKit.dp(ctx, 2);
        }
        parent.addView(div, lp);
    }

    private String resolveSlotTarget(int idx) {
        String saved = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY_SLOT_PREFIX + idx, "");
        if (!TextUtils.isEmpty(saved)) return saved;
        PackageManager pm = ctx.getPackageManager();
        switch (idx) {
            case 0: return firstInstalled(pm, "com.waze", "com.google.android.apps.maps");
            case 1: return firstInstalled(pm, "com.vivi.vivimusic", "it.vfsfitvnm.vimusic", "com.spotify.music", "com.nwd.bt.music");
            case 2: return TOKEN_PHONE;
            case 3: return firstInstalled(pm, "com.ivicar.avm", "com.nwd.carkit360camera");
            case 4: return firstInstalled(pm, "com.nwd.audioset");
            case 5: return TOKEN_DRIVE;
            default: return "";
        }
    }

    private static String firstInstalled(PackageManager pm, String... pkgs) {
        for (String p : pkgs) {
            try {
                if (pm.getLaunchIntentForPackage(p) != null) return p;
            } catch (Throwable ignored) {}
        }
        return pkgs.length > 0 ? pkgs[0] : "";
    }

    private static String defaultGlyph(int idx) {
        switch (idx) {
            case 0: return "\uD83D\uDDFA";
            case 1: return "\uD83C\uDFB5";
            case 2: return "\uD83D\uDCDE";
            case 3: return "360";
            case 4: return "DSP";
            case 5: return "\uD83D\uDE97";
            default: return "\u25CF";
        }
    }

    private void loadSlotIconsAsync() {
        final String[] targets = new String[SLOT_COUNT];
        for (int i = 0; i < SLOT_COUNT; i++) targets[i] = resolveSlotTarget(i);
        if (iconExec.isShutdown()) return;
        try {
            iconExec.execute(new Runnable() {
                @Override public void run() {
                    PackageManager pm = ctx.getPackageManager();
                    final Bitmap[] bitmaps = new Bitmap[SLOT_COUNT];
                    final String[] labels = new String[SLOT_COUNT];
                    int iconPx = UiKit.dp(ctx, 30);
                    for (int i = 0; i < SLOT_COUNT; i++) {
                        String pkg = targets[i];
                        labels[i] = defaultGlyph(i);
                        if (TextUtils.isEmpty(pkg) || pkg.startsWith("@pb7:")) {
                            if (TOKEN_PHONE.equals(pkg)) labels[i] = "\uD83D\uDCDE";
                            else if (TOKEN_DRIVE.equals(pkg)) labels[i] = "\uD83D\uDE97";
                            continue;
                        }
                        try {
                            CharSequence appLbl = pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0));
                            if (appLbl != null && appLbl.length() > 0) {
                                labels[i] = appLbl.toString().substring(0, Math.min(3, appLbl.length())).toUpperCase(Locale.US);
                            }
                        } catch (Throwable ignored) {}
                        Bitmap cached = iconCache.get(pkg);
                        if (cached != null) {
                            bitmaps[i] = cached;
                            continue;
                        }
                        try {
                            Drawable d = pm.getApplicationIcon(pkg);
                            Bitmap bmp = Bitmap.createBitmap(iconPx, iconPx, Bitmap.Config.ARGB_8888);
                            Canvas c = new Canvas(bmp);
                            d.setBounds(0, 0, iconPx, iconPx);
                            d.draw(c);
                            iconCache.put(pkg, bmp);
                            bitmaps[i] = bmp;
                        } catch (Throwable ignored) {}
                    }
                    ui.post(new Runnable() {
                        @Override public void run() {
                            if (barRoot == null) return;
                            for (int i = 0; i < SLOT_COUNT; i++) {
                                if (slotIcons[i] != null && slotFallback[i] != null) {
                                    if (bitmaps[i] != null) {
                                        slotIcons[i].setImageBitmap(bitmaps[i]);
                                        slotIcons[i].setVisibility(View.VISIBLE);
                                        slotFallback[i].setVisibility(View.GONE);
                                    } else {
                                        slotFallback[i].setText(labels[i]);
                                        slotIcons[i].setVisibility(View.GONE);
                                        slotFallback[i].setVisibility(View.VISIBLE);
                                    }
                                }
                            }
                        }
                    });
                }
            });
        } catch (Throwable ignored) {}
    }

    private void launchHome() {
        try {
            Intent home = new Intent(Intent.ACTION_MAIN);
            home.addCategory(Intent.CATEGORY_HOME);
            home.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            ctx.startActivity(home);
        } catch (Throwable ignored) {}
    }

    private void launchSlot(int idx) {
        String target = resolveSlotTarget(idx);
        if (TOKEN_PHONE.equals(target)) {
            if (callbacks != null) callbacks.onOpenMainPage(1);
            return;
        }
        if (TOKEN_DRIVE.equals(target)) {
            if (callbacks != null) callbacks.onOpenMainPage(0);
            return;
        }
        if (TextUtils.isEmpty(target)) {
            Toast.makeText(ctx, "Slot unassigned — long-press to pick app", Toast.LENGTH_SHORT).show();
            return;
        }
        try {
            Intent launch = ctx.getPackageManager().getLaunchIntentForPackage(target);
            if (launch != null) {
                launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                ctx.startActivity(launch);
            } else {
                Toast.makeText(ctx, "App not installed (" + target + ") — long-press to customize", Toast.LENGTH_SHORT).show();
            }
        } catch (Throwable t) {
            Toast.makeText(ctx, "Launch failed: " + t.getMessage(), Toast.LENGTH_SHORT).show();
        }
    }

    private void toggleVolumePopover() {
        if (volRoot != null) {
            hideVolumePopover();
            return;
        }
        if (wm == null || !Settings.canDrawOverlays(ctx)) return;
        try {
            final AudioManager am = (AudioManager) ctx.getSystemService(Context.AUDIO_SERVICE);
            if (am == null) return;
            final int max = Math.max(1, am.getStreamMaxVolume(AudioManager.STREAM_MUSIC));
            int cur = am.getStreamVolume(AudioManager.STREAM_MUSIC);

            LinearLayout box = new LinearLayout(ctx);
            box.setOrientation(LinearLayout.HORIZONTAL);
            box.setGravity(Gravity.CENTER_VERTICAL);
            box.setPadding(UiKit.dp(ctx, 14), UiKit.dp(ctx, 10), UiKit.dp(ctx, 14), UiKit.dp(ctx, 10));
            box.setBackground(UiKit.roundRect(ctx, 0xF20D1524, 14f, UiKit.ACCENT_CYAN, 1.2f));
            box.setElevation(UiKit.dp(ctx, 14));

            final TextView tvLbl = new TextView(ctx);
            tvLbl.setText("\uD83D\uDD0A " + cur + "/" + max);
            tvLbl.setTextColor(UiKit.TEXT_PRIMARY);
            tvLbl.setTextSize(12);
            tvLbl.setTypeface(Typeface.DEFAULT_BOLD);
            tvLbl.setMinWidth(UiKit.dp(ctx, 56));
            box.addView(tvLbl);

            SeekBar sb = new SeekBar(ctx);
            sb.setMax(max);
            sb.setProgress(cur);
            sb.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
                @Override public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                    if (fromUser) {
                        am.setStreamVolume(AudioManager.STREAM_MUSIC, progress, 0);
                        tvLbl.setText("\uD83D\uDD0A " + progress + "/" + max);
                        scheduleHideVolume();
                    }
                }
                @Override public void onStartTrackingTouch(SeekBar seekBar) { ui.removeCallbacks(hideVolTask); }
                @Override public void onStopTrackingTouch(SeekBar seekBar) { scheduleHideVolume(); }
            });
            box.addView(sb, new LinearLayout.LayoutParams(UiKit.dp(ctx, 180), -2));

            final TextView btnMute = new TextView(ctx);
            btnMute.setText(cur == 0 ? "Unmute" : "Mute");
            btnMute.setTextColor(UiKit.ACCENT_AMBER);
            btnMute.setTextSize(12);
            btnMute.setTypeface(Typeface.DEFAULT_BOLD);
            btnMute.setPadding(UiKit.dp(ctx, 10), UiKit.dp(ctx, 6), UiKit.dp(ctx, 6), UiKit.dp(ctx, 6));
            btnMute.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    int now = am.getStreamVolume(AudioManager.STREAM_MUSIC);
                    am.setStreamVolume(AudioManager.STREAM_MUSIC, now > 0 ? 0 : Math.max(1, max / 3), 0);
                    hideVolumePopover();
                }
            });
            box.addView(btnMute);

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
            if (getPosition(ctx) == POS_LEFT) {
                lp.gravity = Gravity.START | Gravity.CENTER_VERTICAL;
                lp.x = UiKit.dp(ctx, 78);
            } else {
                lp.gravity = Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL;
                lp.y = UiKit.dp(ctx, 76);
            }
            volRoot = box;
            wm.addView(volRoot, lp);
            scheduleHideVolume();
        } catch (Throwable ignored) {}
    }

    private void scheduleHideVolume() {
        ui.removeCallbacks(hideVolTask);
        ui.postDelayed(hideVolTask, 4000L);
    }

    private void hideVolumePopover() {
        ui.removeCallbacks(hideVolTask);
        if (volRoot != null && wm != null) {
            try { wm.removeViewImmediate(volRoot); } catch (Throwable ignored) {}
            volRoot = null;
        }
    }

    private void showQuickDockMenu() {
        final int pos = getPosition(ctx);
        final int size = getSizePreset(ctx);
        final boolean locked = isEditLocked(ctx);
        String[] items = new String[] {
                "\u23FB  Turn Off Silv3rDrive Bar",
                "Position: " + (pos == POS_BOTTOM ? "Bottom \u2192 Switch to Left" : "Left \u2192 Switch to Bottom"),
                "Size: " + (size == SIZE_STANDARD ? "Standard \u2192 Switch to Compact" : "Compact \u2192 Switch to Standard"),
                locked ? "\uD83D\uDD13  Unlock App Slot Editing" : "\uD83D\uDD12  Lock App Slot Editing",
                "Reset Default App Slots"
        };
        AlertDialog dlg = new AlertDialog.Builder(ctx, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle("Silv3rDrive Bar")
                .setItems(items, new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface dialog, int which) {
                        if (which == 0) {
                            setEnabled(ctx, false);
                            syncVisibility();
                            if (callbacks != null) callbacks.onDockEnabledChanged(false);
                            Toast.makeText(ctx, "Silv3rDrive Bar turned OFF (re-enable anytime from top bar or Settings)", Toast.LENGTH_SHORT).show();
                        } else if (which == 1) {
                            applyStyle(pos == POS_BOTTOM ? POS_LEFT : POS_BOTTOM, size);
                        } else if (which == 2) {
                            applyStyle(pos, size == SIZE_STANDARD ? SIZE_COMPACT : SIZE_STANDARD);
                        } else if (which == 3) {
                            setEditLocked(ctx, !locked);
                            Toast.makeText(ctx, !locked ? "Dock app slots locked" : "Long-press any app icon to customize", Toast.LENGTH_SHORT).show();
                        } else if (which == 4) {
                            resetDefaultSlots(ctx);
                            applyStyle(pos, size);
                        }
                    }
                })
                .setNegativeButton("Cancel", null)
                .create();
        attachOverlayDialogType(dlg);
        showTrackedDialog(dlg);
    }

    private void showSlotPickerDialog(final int slotIdx) {
        if (iconExec.isShutdown()) return;
        try {
            iconExec.execute(new Runnable() {
                @Override public void run() {
                    PackageManager pm = ctx.getPackageManager();
                    Intent main = new Intent(Intent.ACTION_MAIN, null);
                    main.addCategory(Intent.CATEGORY_LAUNCHER);
                    List<ResolveInfo> apps = pm.queryIntentActivities(main, 0);
                    final List<String> labels = new ArrayList<>();
                    final List<String> targets = new ArrayList<>();
                    labels.add("\uD83D\uDCDE Passat B7 Phone Dialer");
                    targets.add(TOKEN_PHONE);
                    labels.add("\uD83D\uDE97 Passat B7 Drive Cockpit");
                    targets.add(TOKEN_DRIVE);

                    java.util.HashSet<String> seen = new java.util.HashSet<>();
                    List<String[]> pairs = new ArrayList<>();
                    for (ResolveInfo ri : apps) {
                        if (ri.activityInfo == null) continue;
                        String pkg = ri.activityInfo.packageName;
                        if (!seen.add(pkg)) continue;
                        CharSequence lbl = ri.loadLabel(pm);
                        pairs.add(new String[] { lbl != null ? lbl.toString() : pkg, pkg });
                    }
                    Collections.sort(pairs, new Comparator<String[]>() {
                        @Override public int compare(String[] a, String[] b) {
                            return a[0].compareToIgnoreCase(b[0]);
                        }
                    });
                    for (String[] p : pairs) {
                        labels.add(p[0]);
                        targets.add(p[1]);
                    }

                    ui.post(new Runnable() {
                        @Override public void run() {
                            if (destroyed || barRoot == null) return;
                            AlertDialog dlg = new AlertDialog.Builder(ctx, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                                    .setTitle("Assign Silv3rDrive Slot #" + (slotIdx + 1))
                                    .setItems(labels.toArray(new String[0]), new DialogInterface.OnClickListener() {
                                        @Override public void onClick(DialogInterface dialog, int which) {
                                            ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                                                    .putString(KEY_SLOT_PREFIX + slotIdx, targets.get(which))
                                                    .apply();
                                            loadSlotIconsAsync();
                                        }
                                    })
                                    .setNegativeButton("Cancel", null)
                                    .create();
                            attachOverlayDialogType(dlg);
                            showTrackedDialog(dlg);
                        }
                    });
                }
            });
        } catch (Throwable ignored) {}
    }

    private void showTrackedDialog(AlertDialog dlg) {
        dismissActiveDialog();
        activeDialog = dlg;
        dlg.setOnDismissListener(new DialogInterface.OnDismissListener() {
            @Override public void onDismiss(DialogInterface dialog) {
                if (activeDialog == dialog) activeDialog = null;
            }
        });
        try {
            dlg.show();
        } catch (Throwable ignored) {
            activeDialog = null;
        }
    }

    private void dismissActiveDialog() {
        if (activeDialog != null) {
            try { activeDialog.dismiss(); } catch (Throwable ignored) {}
            activeDialog = null;
        }
    }

    private static void attachOverlayDialogType(AlertDialog dlg) {
        if (dlg.getWindow() != null) {
            dlg.getWindow().setType(Build.VERSION.SDK_INT >= 26
                    ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                    : WindowManager.LayoutParams.TYPE_PHONE);
        }
    }

    private static int tempTint(float temp) {
        if (temp <= 5f || temp >= 45f) return UiKit.TEXT_SECONDARY;
        if (temp < 20.0f) return UiKit.ACCENT_CYAN;
        if (temp > 23.0f) return UiKit.ACCENT_AMBER;
        return UiKit.TEXT_PRIMARY;
    }

    private static String formatShortTemp(float temp) {
        if (temp <= 5f || temp >= 45f) return "--\u00b0";
        if (temp <= 15.5f) return "LO";
        if (temp >= 29.5f) return "HI";
        return String.format(Locale.US, "%.1f\u00b0", temp);
    }
}
