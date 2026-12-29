package com.passatb7.callersync;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * Modern VW MIB4 / Silv3rDrive dark-glass UI design system for the Phone Companion app.
 * Pure Android SDK (min-API 26) — zero external dependencies, crisp Material ripples,
 * subtle specular borders, segmented pill switchers, and quick-action tiles.
 */
public final class CompanionUi {
    public static final int BG_PAGE = 0xFF05080F;
    public static final int BG_BAR = 0xFF0A101C;
    public static final int BG_CARD = 0xFF0E1522;
    public static final int BG_CARD_ALT = 0xFF152033;
    public static final int BG_TILE = 0xFF121C2D;
    public static final int STROKE_SUBTLE = 0xFF1F2E46;
    public static final int STROKE_ACCENT = 0x5538BDF8;
    public static final int ACCENT_BLUE = 0xFF2563EB;
    public static final int ACCENT_CYAN = 0xFF38BDF8;
    public static final int ACCENT_GREEN = 0xFF10B981;
    public static final int ACCENT_AMBER = 0xFFF59E0B;
    public static final int ACCENT_RED = 0xFFEF4444;
    public static final int TEXT_PRIMARY = 0xFFF8FAFC;
    public static final int TEXT_SECONDARY = 0xFF94A3B8;

    private CompanionUi() {}

    public static int dp(Context ctx, float dp) {
        return Math.round(dp * ctx.getResources().getDisplayMetrics().density);
    }

    public static GradientDrawable roundRect(Context ctx, int fill, float radiusDp, int stroke, float strokeDp) {
        GradientDrawable gd = new GradientDrawable();
        gd.setShape(GradientDrawable.RECTANGLE);
        gd.setColor(fill);
        gd.setCornerRadius(dp(ctx, radiusDp));
        if (stroke != 0 && strokeDp > 0) {
            gd.setStroke(Math.max(1, dp(ctx, strokeDp)), stroke);
        }
        return gd;
    }

    public static GradientDrawable gradientCard(Context ctx, int topColor, int bottomColor, float radiusDp, int stroke) {
        GradientDrawable gd = new GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                new int[] { topColor, bottomColor });
        gd.setCornerRadius(dp(ctx, radiusDp));
        if (stroke != 0) {
            gd.setStroke(Math.max(1, dp(ctx, 1f)), stroke);
        }
        return gd;
    }

    public static Drawable rippleRect(Context ctx, int fill, int ripple, float radiusDp, int stroke, float strokeDp) {
        GradientDrawable content = roundRect(ctx, fill, radiusDp, stroke, strokeDp);
        GradientDrawable mask = roundRect(ctx, Color.WHITE, radiusDp, 0, 0);
        return new RippleDrawable(ColorStateList.valueOf(ripple), content, mask);
    }

    /** Modern pill segmented control returning the bar and wiring active pill styling automatically. */
    public static LinearLayout makeSegmentedBar(final Context ctx, String[] labels, int initialIndex,
                                                final SegmentedListener listener) {
        LinearLayout bar = new LinearLayout(ctx);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setPadding(dp(ctx, 4), dp(ctx, 4), dp(ctx, 4), dp(ctx, 4));
        bar.setBackground(roundRect(ctx, 0xFF0C1320, 14f, STROKE_SUBTLE, 1f));

        final TextView[] btns = new TextView[labels.length];
        for (int i = 0; i < labels.length; i++) {
            final int idx = i;
            TextView tv = new TextView(ctx);
            tv.setText(labels[i]);
            tv.setTextSize(12);
            tv.setTypeface(Typeface.DEFAULT_BOLD);
            tv.setGravity(Gravity.CENTER);
            tv.setSingleLine(true);
            tv.setEllipsize(TextUtils.TruncateAt.END);
            tv.setPadding(dp(ctx, 8), dp(ctx, 9), dp(ctx, 8), dp(ctx, 9));
            tv.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    styleSegmentedButtons(ctx, btns, idx);
                    if (listener != null) listener.onSelect(idx);
                }
            });
            btns[i] = tv;
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, -2, 1f);
            if (i > 0) lp.leftMargin = dp(ctx, 4);
            bar.addView(tv, lp);
        }
        styleSegmentedButtons(ctx, btns, initialIndex);
        bar.setTag(btns);
        return bar;
    }

    public static void selectSegment(Context ctx, LinearLayout bar, int idx) {
        if (bar == null || !(bar.getTag() instanceof TextView[])) return;
        styleSegmentedButtons(ctx, (TextView[]) bar.getTag(), idx);
    }

    private static void styleSegmentedButtons(Context ctx, TextView[] btns, int activeIdx) {
        for (int i = 0; i < btns.length; i++) {
            boolean act = (i == activeIdx);
            btns[i].setTextColor(act ? TEXT_PRIMARY : TEXT_SECONDARY);
            btns[i].setBackground(act
                    ? rippleRect(ctx, ACCENT_BLUE, 0x44FFFFFF, 10f, 0x6660A5FA, 1f)
                    : rippleRect(ctx, 0x00000000, 0x22FFFFFF, 10f, 0, 0));
        }
    }

    public interface SegmentedListener {
        void onSelect(int index);
    }

    /** Modern quick-action frosted tile with large icon, bold title, and muted subtitle. */
    public static LinearLayout makeQuickTile(Context ctx, String icon, String title, String sub,
                                             int accentColor, View.OnClickListener click) {
        LinearLayout tile = new LinearLayout(ctx);
        tile.setOrientation(LinearLayout.VERTICAL);
        tile.setGravity(Gravity.CENTER_VERTICAL);
        tile.setPadding(dp(ctx, 12), dp(ctx, 11), dp(ctx, 12), dp(ctx, 11));
        tile.setBackground(rippleRect(ctx, BG_TILE, 0x3338BDF8, 15f, STROKE_SUBTLE, 1f));
        tile.setClickable(true);
        tile.setOnClickListener(click);

        LinearLayout top = new LinearLayout(ctx);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.CENTER_VERTICAL);

        TextView tvIcon = new TextView(ctx);
        tvIcon.setText(icon);
        tvIcon.setTextSize(17);
        tvIcon.setGravity(Gravity.CENTER);
        tvIcon.setBackground(roundRect(ctx, (accentColor & 0x00FFFFFF) | 0x26000000, 10f,
                (accentColor & 0x00FFFFFF) | 0x55000000, 1f));
        top.addView(tvIcon, new LinearLayout.LayoutParams(dp(ctx, 34), dp(ctx, 34)));

        LinearLayout texts = new LinearLayout(ctx);
        texts.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(0, -2, 1f);
        tlp.leftMargin = dp(ctx, 10);

        TextView tvT = new TextView(ctx);
        tvT.setText(title);
        tvT.setTextColor(TEXT_PRIMARY);
        tvT.setTextSize(13);
        tvT.setTypeface(Typeface.DEFAULT_BOLD);
        tvT.setSingleLine(true);
        tvT.setEllipsize(TextUtils.TruncateAt.END);
        texts.addView(tvT);

        TextView tvS = new TextView(ctx);
        tvS.setText(sub);
        tvS.setTextColor(TEXT_SECONDARY);
        tvS.setTextSize(10);
        tvS.setSingleLine(true);
        tvS.setEllipsize(TextUtils.TruncateAt.END);
        texts.addView(tvS);

        top.addView(texts, tlp);
        tile.addView(top, new LinearLayout.LayoutParams(-1, -2));
        tile.setTag(new TextView[] { tvIcon, tvT, tvS });
        return tile;
    }

    /** Updates a quick-action tile's subtitle and active highlight state dynamically. */
    public static void updateQuickTile(Context ctx, LinearLayout tile, String sub, boolean active, int accentColor) {
        if (tile == null) return;
        tile.setBackground(rippleRect(ctx,
                active ? 0xFF13233A : BG_TILE,
                0x3338BDF8, 15f,
                active ? ((accentColor & 0x00FFFFFF) | 0x88000000) : STROKE_SUBTLE, 1f));
        if (tile.getTag() instanceof TextView[]) {
            TextView[] refs = (TextView[]) tile.getTag();
            if (refs.length > 2 && refs[2] != null && sub != null) {
                refs[2].setText(sub);
                refs[2].setTextColor(active ? accentColor : TEXT_SECONDARY);
            }
        }
    }

    /** Modern bottom navigation item (icon + label with active pill indicator). */
    public static LinearLayout makeBottomNavItem(Context ctx, String icon, String label, View.OnClickListener click) {
        LinearLayout item = new LinearLayout(ctx);
        item.setOrientation(LinearLayout.VERTICAL);
        item.setGravity(Gravity.CENTER);
        item.setPadding(dp(ctx, 4), dp(ctx, 6), dp(ctx, 4), dp(ctx, 6));
        item.setClickable(true);
        item.setOnClickListener(click);

        TextView tvIcon = new TextView(ctx);
        tvIcon.setText(icon);
        tvIcon.setTextSize(17);
        tvIcon.setGravity(Gravity.CENTER);
        item.addView(tvIcon);

        TextView tvLbl = new TextView(ctx);
        tvLbl.setText(label);
        tvLbl.setTextSize(11);
        tvLbl.setTypeface(Typeface.DEFAULT_BOLD);
        tvLbl.setGravity(Gravity.CENTER);
        tvLbl.setSingleLine(true);
        LinearLayout.LayoutParams llp = new LinearLayout.LayoutParams(-2, -2);
        llp.topMargin = dp(ctx, 2);
        item.addView(tvLbl, llp);

        item.setTag(new TextView[] { tvIcon, tvLbl });
        return item;
    }

    public static void styleBottomNavItem(Context ctx, LinearLayout item, boolean active) {
        if (item == null) return;
        item.setBackground(active
                ? rippleRect(ctx, 0x2E2563EB, 0x4438BDF8, 14f, 0x6638BDF8, 1f)
                : rippleRect(ctx, 0x00000000, 0x22FFFFFF, 14f, 0, 0));
        if (item.getTag() instanceof TextView[]) {
            TextView[] pair = (TextView[]) item.getTag();
            pair[0].setAlpha(active ? 1.0f : 0.65f);
            pair[1].setTextColor(active ? TEXT_PRIMARY : TEXT_SECONDARY);
        }
    }

    public static Button makeModernActionBtn(Context ctx, String text, int fill, View.OnClickListener click) {
        Button b = new Button(ctx);
        b.setText(text);
        b.setAllCaps(false);
        b.setMinWidth(0);
        b.setMinimumWidth(0);
        b.setMinHeight(dp(ctx, 46));
        b.setMinimumHeight(dp(ctx, 46));
        b.setTextColor(Color.WHITE);
        b.setTextSize(13);
        b.setTypeface(Typeface.DEFAULT_BOLD);
        b.setBackground(rippleRect(ctx, fill, 0x44FFFFFF, 13f, 0x22FFFFFF, 1f));
        b.setPadding(dp(ctx, 12), dp(ctx, 10), dp(ctx, 12), dp(ctx, 10));
        b.setOnClickListener(click);
        return b;
    }

    public static Button makeModernChipBtn(Context ctx, String text, int fill, View.OnClickListener click) {
        Button b = new Button(ctx);
        b.setText(text);
        b.setAllCaps(false);
        b.setMinWidth(0);
        b.setMinimumWidth(0);
        b.setMinHeight(0);
        b.setMinimumHeight(0);
        b.setTextColor(Color.WHITE);
        b.setTextSize(11);
        b.setTypeface(Typeface.DEFAULT_BOLD);
        b.setBackground(rippleRect(ctx, fill, 0x44FFFFFF, 11f, STROKE_SUBTLE, 1f));
        b.setPadding(dp(ctx, 10), 0, dp(ctx, 10), 0);
        b.setOnClickListener(click);
        return b;
    }
}
