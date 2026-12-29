package com.passatb7.headunit;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.PixelFormat;
import android.graphics.Typeface;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Floating Bubble Notification System for the Passat B7 K4811 headunit.
 * Shows incoming phone notifications in a non-intrusive dark-glass card that auto-collapses
 * to a compact draggable orb bubble showing unread count; tapping the orb opens recent feed.
 */
public final class NotificationBubbleController {
    private static final String PREFS = "pb7_notif_bubble";
    private static final String KEY_MUTED = "muted_pkgs";
    private static final String KEY_ENABLED = "bubbles_enabled";
    private static final long AUTO_COLLAPSE_MS = 8500L;

    public static final class NotifEntry {
        public final String pkg;
        public final String appName;
        public final String title;
        public final String text;
        public final long timeMs;

        NotifEntry(String pkg, String appName, String title, String text, long timeMs) {
            this.pkg = pkg == null ? "" : pkg;
            this.appName = appName == null ? "App" : appName;
            this.title = title == null ? "" : title;
            this.text = text == null ? "" : text;
            this.timeMs = timeMs <= 0 ? System.currentTimeMillis() : timeMs;
        }
    }

    private final Context ctx;
    private final WindowManager wm;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final List<NotifEntry> history = new ArrayList<>();
    private final SimpleDateFormat df = new SimpleDateFormat("HH:mm", Locale.getDefault());

    private View bannerView;
    private WindowManager.LayoutParams bannerLp;
    private View orbView;
    private WindowManager.LayoutParams orbLp;
    private TextView orbCountTv;
    private View drawerView;

    private int unreadCount = 0;
    private Runnable unreadListener;

    public void setOnUnreadChangedListener(Runnable r) {
        this.unreadListener = r;
    }

    private void notifyUnreadChanged() {
        if (unreadListener != null) {
            try { unreadListener.run(); } catch (Throwable ignored) {}
        }
    }

    private final Runnable collapseTask = new Runnable() {
        @Override
        public void run() {
            hideBanner();
            if (unreadCount > 0) showOrb();
        }
    };

    public NotificationBubbleController(Context context) {
        this.ctx = context.getApplicationContext();
        this.wm = (WindowManager) ctx.getSystemService(Context.WINDOW_SERVICE);
    }

    public boolean isEnabled() {
        return ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY_ENABLED, true);
    }

    public int getUnreadCount() {
        return unreadCount;
    }

    public void setEnabled(boolean en) {
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(KEY_ENABLED, en).apply();
        if (!en) hideAll();
    }

    public Set<String> getMutedPackages() {
        return new HashSet<>(ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .getStringSet(KEY_MUTED, new HashSet<String>()));
    }

    public void mutePackage(String pkg) {
        if (TextUtils.isEmpty(pkg)) return;
        Set<String> s = getMutedPackages();
        s.add(pkg);
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putStringSet(KEY_MUTED, s).apply();
    }

    public void clearMutedPackages() {
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().remove(KEY_MUTED).apply();
    }

    public void onPhoneNotification(String pkg, String appName, String title, String text, long timeMs) {
        if (!isEnabled() || !Settings.canDrawOverlays(ctx)) return;
        if (!TextUtils.isEmpty(pkg) && getMutedPackages().contains(pkg)) return;

        // Avoid exact consecutive duplicate spam within 4 seconds
        if (!history.isEmpty()) {
            NotifEntry top = history.get(0);
            if (top.pkg.equals(pkg) && top.title.equals(title) && top.text.equals(text)
                    && Math.abs(timeMs - top.timeMs) < 4000L) {
                return;
            }
        }

        final NotifEntry entry = new NotifEntry(pkg, appName, title, text, timeMs);
        history.add(0, entry);
        if (history.size() > 25) history.remove(history.size() - 1);
        unreadCount++;
        notifyUnreadChanged();

        showBanner(entry);
    }

    public void clearAll() {
        history.clear();
        unreadCount = 0;
        notifyUnreadChanged();
        hideAll();
    }

    public void hideAll() {
        handler.removeCallbacks(collapseTask);
        hideBanner();
        hideOrb();
        hideDrawer();
    }

    private void showBanner(final NotifEntry e) {
        hideBanner();
        hideDrawer();
        handler.removeCallbacks(collapseTask);

        LinearLayout card = new LinearLayout(ctx);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(UiKit.dp(ctx, 16), UiKit.dp(ctx, 12), UiKit.dp(ctx, 16), UiKit.dp(ctx, 12));
        card.setBackground(UiKit.roundRect(ctx, 0xF2101722, 18f, 0xFF334E73, 1.5f));
        card.setElevation(UiKit.dp(ctx, 12));

        LinearLayout top = new LinearLayout(ctx);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.CENTER_VERTICAL);

        int badgeColor = resolveNotifColor(e.appName);
        TextView avatar = new TextView(ctx);
        String ch = TextUtils.isEmpty(e.appName) ? "N" : e.appName.substring(0, 1).toUpperCase();
        avatar.setText(ch);
        avatar.setTextColor(0xFFFFFFFF);
        avatar.setTextSize(15);
        avatar.setTypeface(Typeface.DEFAULT_BOLD);
        avatar.setGravity(Gravity.CENTER);
        avatar.setBackground(UiKit.circle(ctx, badgeColor, 0x55FFFFFF, 1f));
        LinearLayout.LayoutParams avLp = new LinearLayout.LayoutParams(UiKit.dp(ctx, 34), UiKit.dp(ctx, 34));
        avLp.rightMargin = UiKit.dp(ctx, 10);
        top.addView(avatar, avLp);

        TextView tvApp = new TextView(ctx);
        tvApp.setText(e.appName + "  ·  " + df.format(new Date(e.timeMs)));
        tvApp.setTextColor(UiKit.ACCENT_CYAN);
        tvApp.setTextSize(12);
        tvApp.setTypeface(Typeface.DEFAULT_BOLD);
        top.addView(tvApp, new LinearLayout.LayoutParams(0, -2, 1f));

        Button bHide = smallPillBtn("Minimize", 0xFF1E293B);
        bHide.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                hideBanner();
                showOrb();
            }
        });
        top.addView(bHide, new LinearLayout.LayoutParams(-2, UiKit.dp(ctx, 36)));

        if (!TextUtils.isEmpty(e.pkg)) {
            Button bMute = smallPillBtn("Mute App", 0xFF3F1D2B);
            LinearLayout.LayoutParams mlp = new LinearLayout.LayoutParams(-2, UiKit.dp(ctx, 36));
            mlp.leftMargin = UiKit.dp(ctx, 6);
            bMute.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    mutePackage(e.pkg);
                    unreadCount = Math.max(0, unreadCount - 1);
                    notifyUnreadChanged();
                    hideBanner();
                    if (unreadCount > 0) showOrb();
                }
            });
            top.addView(bMute, mlp);
        }

        card.addView(top);

        if (!TextUtils.isEmpty(e.title)) {
            TextView tvTitle = new TextView(ctx);
            tvTitle.setText(e.title);
            tvTitle.setTextColor(UiKit.TEXT_PRIMARY);
            tvTitle.setTextSize(16);
            tvTitle.setTypeface(Typeface.DEFAULT_BOLD);
            tvTitle.setSingleLine(true);
            tvTitle.setEllipsize(TextUtils.TruncateAt.END);
            LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(-1, -2);
            tlp.topMargin = UiKit.dp(ctx, 8);
            card.addView(tvTitle, tlp);
        }

        if (!TextUtils.isEmpty(e.text)) {
            TextView tvBody = new TextView(ctx);
            tvBody.setText(e.text);
            tvBody.setTextColor(0xFFCBD5E1);
            tvBody.setTextSize(14);
            tvBody.setMaxLines(3);
            tvBody.setEllipsize(TextUtils.TruncateAt.END);
            LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(-1, -2);
            blp.topMargin = UiKit.dp(ctx, 4);
            card.addView(tvBody, blp);
        }

        card.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                hideBanner();
                showDrawer();
            }
        });

        int type = Build.VERSION.SDK_INT >= 26
                ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                : WindowManager.LayoutParams.TYPE_PHONE;
        bannerLp = new WindowManager.LayoutParams(
                UiKit.dp(ctx, 440),
                WindowManager.LayoutParams.WRAP_CONTENT,
                type,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT);
        bannerLp.gravity = Gravity.TOP | Gravity.END;
        bannerLp.x = UiKit.dp(ctx, 20);
        bannerLp.y = UiKit.dp(ctx, 74);

        try {
            wm.addView(card, bannerLp);
            bannerView = card;
            hideOrb();
            handler.postDelayed(collapseTask, AUTO_COLLAPSE_MS);
        } catch (Throwable ignored) {}
    }

    private void showOrb() {
        if (orbView != null || !Settings.canDrawOverlays(ctx)) return;
        LinearLayout orb = new LinearLayout(ctx);
        orb.setOrientation(LinearLayout.HORIZONTAL);
        orb.setGravity(Gravity.CENTER);
        orb.setPadding(UiKit.dp(ctx, 12), UiKit.dp(ctx, 8), UiKit.dp(ctx, 12), UiKit.dp(ctx, 8));
        orb.setBackground(UiKit.roundRect(ctx, 0xEE1D4ED8, 24f, 0xFF60A5FA, 1.5f));
        orb.setElevation(UiKit.dp(ctx, 10));

        orbCountTv = new TextView(ctx);
        orbCountTv.setText(unreadCount + " Notif" + (unreadCount == 1 ? "" : "s"));
        orbCountTv.setTextColor(0xFFFFFFFF);
        orbCountTv.setTextSize(13);
        orbCountTv.setTypeface(Typeface.DEFAULT_BOLD);
        orb.addView(orbCountTv);

        int type = Build.VERSION.SDK_INT >= 26
                ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                : WindowManager.LayoutParams.TYPE_PHONE;
        orbLp = new WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                type,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT);
        orbLp.gravity = Gravity.TOP | Gravity.END;
        orbLp.x = UiKit.dp(ctx, 18);
        orbLp.y = UiKit.dp(ctx, 86);

        orb.setOnTouchListener(new View.OnTouchListener() {
            private int startX, startY;
            private float downX, downY;
            private boolean moved;
            @Override
            public boolean onTouch(View v, MotionEvent ev) {
                if (ev.getAction() == MotionEvent.ACTION_DOWN) {
                    startX = orbLp.x; startY = orbLp.y;
                    downX = ev.getRawX(); downY = ev.getRawY();
                    moved = false;
                    return true;
                } else if (ev.getAction() == MotionEvent.ACTION_MOVE) {
                    float dx = downX - ev.getRawX();
                    float dy = ev.getRawY() - downY;
                    if (Math.abs(dx) > 10 || Math.abs(dy) > 10) moved = true;
                    orbLp.x = Math.max(0, startX + Math.round(dx));
                    orbLp.y = Math.max(0, startY + Math.round(dy));
                    try { wm.updateViewLayout(v, orbLp); } catch (Throwable ignored) {}
                    return true;
                } else if (ev.getAction() == MotionEvent.ACTION_UP) {
                    if (!moved) {
                        hideOrb();
                        showDrawer();
                    }
                    return true;
                }
                return false;
            }
        });

        try {
            wm.addView(orb, orbLp);
            orbView = orb;
        } catch (Throwable ignored) {}
    }

    public void showDrawer() {
        handler.removeCallbacks(collapseTask);
        hideBanner();
        hideOrb();
        hideDrawer();
        if (unreadCount != 0) {
            unreadCount = 0;
            notifyUnreadChanged();
        }
        if (!Settings.canDrawOverlays(ctx)) return;

        LinearLayout panel = new LinearLayout(ctx);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setPadding(UiKit.dp(ctx, 18), UiKit.dp(ctx, 14), UiKit.dp(ctx, 18), UiKit.dp(ctx, 16));
        panel.setBackground(UiKit.roundRect(ctx, 0xF50B111B, 20f, 0xFF2B3A50, 1.5f));
        panel.setElevation(UiKit.dp(ctx, 16));

        LinearLayout hdr = new LinearLayout(ctx);
        hdr.setOrientation(LinearLayout.HORIZONTAL);
        hdr.setGravity(Gravity.CENTER_VERTICAL);
        TextView title = new TextView(ctx);
        title.setText("Phone Notifications (" + history.size() + ")");
        title.setTextColor(0xFFFFFFFF);
        title.setTextSize(17);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        hdr.addView(title, new LinearLayout.LayoutParams(0, -2, 1f));

        Button bClear = smallPillBtn("Clear All", 0xFF334155);
        bClear.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { clearAll(); }
        });
        hdr.addView(bClear, new LinearLayout.LayoutParams(-2, UiKit.dp(ctx, 40)));

        Button bClose = smallPillBtn("Close", 0xFF1D4ED8);
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(-2, UiKit.dp(ctx, 40));
        clp.leftMargin = UiKit.dp(ctx, 8);
        bClose.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                unreadCount = 0;
                hideDrawer();
            }
        });
        hdr.addView(bClose, clp);
        panel.addView(hdr);

        ScrollView sv = new ScrollView(ctx);
        LinearLayout listCol = new LinearLayout(ctx);
        listCol.setOrientation(LinearLayout.VERTICAL);
        listCol.setPadding(0, UiKit.dp(ctx, 10), 0, 0);
        sv.addView(listCol);

        if (history.isEmpty()) {
            TextView empty = new TextView(ctx);
            empty.setText("No phone notifications yet.");
            empty.setTextColor(UiKit.TEXT_SECONDARY);
            empty.setPadding(0, UiKit.dp(ctx, 18), 0, UiKit.dp(ctx, 18));
            listCol.addView(empty);
        } else {
            for (final NotifEntry e : history) {
                LinearLayout row = new LinearLayout(ctx);
                row.setOrientation(LinearLayout.VERTICAL);
                row.setPadding(UiKit.dp(ctx, 12), UiKit.dp(ctx, 10), UiKit.dp(ctx, 12), UiKit.dp(ctx, 10));
                row.setBackground(UiKit.roundRect(ctx, 0xFF151E2C, 12f, 0xFF233247, 1f));
                TextView r1 = new TextView(ctx);
                r1.setText(e.appName + " · " + df.format(new Date(e.timeMs))
                        + (TextUtils.isEmpty(e.title) ? "" : (" — " + e.title)));
                r1.setTextColor(UiKit.ACCENT_CYAN);
                r1.setTextSize(13);
                r1.setTypeface(Typeface.DEFAULT_BOLD);
                row.addView(r1);
                if (!TextUtils.isEmpty(e.text)) {
                    TextView r2 = new TextView(ctx);
                    r2.setText(e.text);
                    r2.setTextColor(0xFFE2E8F0);
                    r2.setTextSize(13);
                    row.addView(r2);
                }
                LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(-1, -2);
                rlp.bottomMargin = UiKit.dp(ctx, 8);
                listCol.addView(row, rlp);
            }
        }
        panel.addView(sv, new LinearLayout.LayoutParams(-1, UiKit.dp(ctx, 320)));

        int type = Build.VERSION.SDK_INT >= 26
                ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                : WindowManager.LayoutParams.TYPE_PHONE;
        WindowManager.LayoutParams dlp = new WindowManager.LayoutParams(
                UiKit.dp(ctx, 500),
                WindowManager.LayoutParams.WRAP_CONTENT,
                type,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT);
        dlp.gravity = Gravity.TOP | Gravity.END;
        dlp.x = UiKit.dp(ctx, 20);
        dlp.y = UiKit.dp(ctx, 74);

        try {
            wm.addView(panel, dlp);
            drawerView = panel;
        } catch (Throwable ignored) {}
    }

    private void hideBanner() {
        if (bannerView != null) {
            try { wm.removeViewImmediate(bannerView); } catch (Throwable ignored) {}
            bannerView = null;
        }
    }

    private void hideOrb() {
        if (orbView != null) {
            try { wm.removeViewImmediate(orbView); } catch (Throwable ignored) {}
            orbView = null;
            orbCountTv = null;
        }
    }

    private void hideDrawer() {
        if (drawerView != null) {
            try { wm.removeViewImmediate(drawerView); } catch (Throwable ignored) {}
            drawerView = null;
        }
    }

    private Button smallPillBtn(String text, int bgColor) {
        Button b = new Button(ctx);
        b.setText(text);
        b.setAllCaps(false);
        b.setTextColor(0xFFFFFFFF);
        b.setTextSize(11);
        b.setTypeface(Typeface.DEFAULT_BOLD);
        b.setPadding(UiKit.dp(ctx, 10), 0, UiKit.dp(ctx, 10), 0);
        b.setBackground(UiKit.roundRect(ctx, bgColor, 12f, 0, 0));
        return b;
    }

    private static int resolveNotifColor(String app) {
        if (app == null) return UiKit.ACCENT_BLUE;
        String l = app.toLowerCase();
        if (l.contains("whatsapp")) return 0xFF16A34A;
        if (l.contains("messenger")) return 0xFF0084FF;
        if (l.contains("viber")) return 0xFF7C3AED;
        if (l.contains("telegram")) return 0xFF0284C7;
        if (l.contains("instagram")) return 0xFFDB2777;
        if (l.contains("mail") || l.contains("gmail")) return 0xFFDC2626;
        if (l.contains("sms") || l.contains("messages")) return 0xFF0D9488;
        return UiKit.ACCENT_BLUE;
    }
}
