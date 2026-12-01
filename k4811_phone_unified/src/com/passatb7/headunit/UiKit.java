package com.passatb7.headunit;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.graphics.drawable.StateListDrawable;

/** Shared dark-glass VW Discover Pro UI styling helpers. */
public final class UiKit {
    public static final int BG_ROOT = 0xFF0B1018;
    public static final int BG_PANEL = 0xFF131B26;
    public static final int BG_CARD = 0xFF192332;
    public static final int BG_CARD_ALT = 0xFF1F2B3D;
    public static final int BORDER_SUBTLE = 0xFF2B3A50;
    public static final int ACCENT_BLUE = 0xFF2979FF;
    public static final int ACCENT_CYAN = 0xFF38BDF8;
    public static final int ACCENT_GREEN = 0xFF10B981;
    public static final int ACCENT_RED = 0xFFEF4444;
    public static final int ACCENT_AMBER = 0xFFF59E0B;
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
}
