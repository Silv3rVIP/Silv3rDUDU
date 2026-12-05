package com.passatb7.headunit;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.graphics.drawable.StateListDrawable;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

/** Shared dark-glass VW Discover Pro UI styling helpers. */
public final class UiKit {
    public static final int BG_ROOT = 0xFF0B1018;
    public static final int BG_ROOT_DAY = 0xFF141E2E;
    public static final int BG_PANEL = 0xFF131B26;
    public static final int BG_CARD = 0xFF192332;
    public static final int BG_CARD_ALT = 0xFF1F2B3D;
    public static final int BORDER_SUBTLE = 0xFF2B3A50;
    public static final int ACCENT_BLUE = 0xFF2979FF;
    public static final int ACCENT_CYAN = 0xFF38BDF8;
    public static final int ACCENT_GREEN = 0xFF10B981;
    public static final int ACCENT_RED = 0xFFEF4444;
    public static final int ACCENT_AMBER = 0xFFF59E0B;
    public static final int ACCENT_PURPLE = 0xFFA78BFA;
    public static final int TEXT_PRIMARY = 0xFFF8FAFC;
    public static final int TEXT_SECONDARY = 0xFF94A3B8;
    public static final int TEXT_MUTED = 0xFF64748B;

    private UiKit() {}

    public static int dp(Context ctx, float dp) {
        return Math.round(dp * ctx.getResources().getDisplayMetrics().density);
    }

    public static GradientDrawable roundRect(Context ctx, int fillColor, float radiusDp, int strokeColor, float strokeDp) {
        GradientDrawable gd = new GradientDrawable();
        gd.setShape(GradientDrawable.RECTANGLE);
        gd.setColor(fillColor);
        gd.setCornerRadius(dp(ctx, radiusDp));
        if (strokeColor != 0 && strokeDp > 0) {
            gd.setStroke(Math.max(1, dp(ctx, strokeDp)), strokeColor);
        }
        return gd;
    }

    public static Drawable rippleRect(Context ctx, int fillColor, int rippleColor, float radiusDp, int strokeColor, float strokeDp) {
        GradientDrawable base = roundRect(ctx, fillColor, radiusDp, strokeColor, strokeDp);
        return new RippleDrawable(ColorStateList.valueOf(rippleColor), base, roundRect(ctx, 0xFFFFFFFF, radiusDp, 0, 0));
    }

    public static GradientDrawable circle(Context ctx, int fillColor, int strokeColor, float strokeDp) {
        GradientDrawable gd = new GradientDrawable();
        gd.setShape(GradientDrawable.OVAL);
        gd.setColor(fillColor);
        if (strokeColor != 0 && strokeDp > 0) {
            gd.setStroke(Math.max(1, dp(ctx, strokeDp)), strokeColor);
        }
        return gd;
    }

    public static Drawable rippleCircle(Context ctx, int fillColor, int strokeColor, float strokeDp) {
        GradientDrawable base = circle(ctx, fillColor, strokeColor, strokeDp);
        GradientDrawable mask = circle(ctx, 0xFFFFFFFF, 0, 0);
        return new RippleDrawable(ColorStateList.valueOf(0x44FFFFFF), base, mask);
    }

    public static StateListDrawable togglePill(Context ctx, int normalFill, int activeFill, float radiusDp) {
        StateListDrawable sld = new StateListDrawable();
        sld.addState(new int[]{android.R.attr.state_selected}, roundRect(ctx, activeFill, radiusDp, ACCENT_CYAN, 1f));
        sld.addState(new int[]{android.R.attr.state_pressed}, roundRect(ctx, activeFill, radiusDp, 0, 0));
        sld.addState(new int[]{}, roundRect(ctx, normalFill, radiusDp, BORDER_SUBTLE, 1f));
        return sld;
    }

    public static int resolveAppBadgeColor(String appSource) {
        if (appSource == null) return ACCENT_BLUE;
        String l = appSource.toLowerCase();
        if (l.contains("messenger")) return 0xFF0084FF;
        if (l.contains("whatsapp")) return 0xFF16A34A;
        if (l.contains("viber")) return 0xFF7C3AED;
        if (l.contains("telegram")) return 0xFF0284C7;
        return ACCENT_BLUE;
    }

    public static LinearLayout makeCard(Context ctx, int fillColor, int borderColor, int padDp) {
        LinearLayout card = new LinearLayout(ctx);
        card.setOrientation(LinearLayout.VERTICAL);
        int p = dp(ctx, padDp);
        card.setPadding(p, p, p, p);
        card.setBackground(roundRect(ctx, fillColor, 14f, borderColor, 1f));
        return card;
    }

    public static Button makeBtn(Context ctx, String text, int fillColor, int strokeColor) {
        Button b = new Button(ctx);
        b.setText(text);
        b.setAllCaps(false);
        b.setTextColor(TEXT_PRIMARY);
        b.setTextSize(13);
        b.setTypeface(Typeface.DEFAULT_BOLD);
        b.setPadding(dp(ctx, 12), 0, dp(ctx, 12), 0);
        b.setMinimumHeight(dp(ctx, 44));
        b.setBackground(rippleRect(ctx, fillColor, 0x44FFFFFF, 10f, strokeColor, 1f));
        return b;
    }

    public static TextView makeSectionHeader(Context ctx, String title, int color) {
        TextView tv = new TextView(ctx);
        tv.setText(title);
        tv.setTextColor(color);
        tv.setTextSize(11);
        tv.setTypeface(Typeface.DEFAULT_BOLD);
        return tv;
    }

    public static TextView makePillBadge(Context ctx, String text, int fillColor, int textColor) {
        TextView tv = new TextView(ctx);
        tv.setText(text);
        tv.setTextSize(11);
        tv.setTypeface(Typeface.DEFAULT_BOLD);
        tv.setTextColor(textColor);
        tv.setPadding(dp(ctx, 9), dp(ctx, 4), dp(ctx, 9), dp(ctx, 4));
        tv.setBackground(roundRect(ctx, fillColor, 10f, 0, 0));
        return tv;
    }

    /** Creates a compact KPI tile with label + dynamic value TextView (accessible via tile.findViewWithTag("val")). */
    public static LinearLayout makeStatTile(Context ctx, String label, int accentColor) {
        LinearLayout tile = makeCard(ctx, BG_CARD, BORDER_SUBTLE, 10);
        TextView lbl = new TextView(ctx);
        lbl.setText(label);
        lbl.setTextColor(TEXT_SECONDARY);
        lbl.setTextSize(10);
        lbl.setTypeface(Typeface.DEFAULT_BOLD);
        lbl.setSingleLine(true);
        tile.addView(lbl);

        TextView val = new TextView(ctx);
        val.setTag("val");
        val.setText("--");
        val.setTextColor(accentColor);
        val.setTextSize(16);
        val.setTypeface(Typeface.DEFAULT_BOLD);
        val.setSingleLine(true);
        val.setEllipsize(TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams vlp = new LinearLayout.LayoutParams(-1, -2);
        vlp.topMargin = dp(ctx, 2);
        tile.addView(val, vlp);

        TextView sub = new TextView(ctx);
        sub.setTag("sub");
        sub.setText("");
        sub.setTextColor(TEXT_MUTED);
        sub.setTextSize(11);
        sub.setSingleLine(true);
        sub.setEllipsize(TextUtils.TruncateAt.END);
        sub.setVisibility(View.GONE);
        tile.addView(sub);
        return tile;
    }

    public static void setStatTile(LinearLayout tile, String value, String subText, int accentColor) {
        if (tile == null) return;
        View v = tile.findViewWithTag("val");
        if (v instanceof TextView) {
            ((TextView) v).setText(value);
            if (accentColor != 0) ((TextView) v).setTextColor(accentColor);
        }
        View s = tile.findViewWithTag("sub");
        if (s instanceof TextView) {
            TextView stv = (TextView) s;
            if (TextUtils.isEmpty(subText)) {
                stv.setVisibility(View.GONE);
            } else {
                stv.setText(subText);
                stv.setVisibility(View.VISIBLE);
            }
        }
    }

    public static void styleTabButtons(Context ctx, Button[] btns, int activeIdx) {
        for (int i = 0; i < btns.length; i++) {
            if (btns[i] == null) continue;
            boolean act = i == activeIdx;
            btns[i].setBackground(roundRect(ctx,
                    act ? ACCENT_BLUE : BG_CARD, 10f,
                    act ? ACCENT_CYAN : BORDER_SUBTLE, 1f));
            btns[i].setTextColor(act ? 0xFFFFFFFF : TEXT_SECONDARY);
        }
    }
}
