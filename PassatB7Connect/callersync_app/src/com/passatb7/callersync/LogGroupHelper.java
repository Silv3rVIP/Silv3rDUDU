package com.passatb7.callersync;

import android.content.Context;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Shared expandable Year -> Month -> Date grouping renderer with calculated totals
 * for Trips, Garage (Refuels + Services/Expenses), and Event Logs.
 */
public final class LogGroupHelper {
    public static final int MODE_TRIPS = 1;
    public static final int MODE_GARAGE = 2;
    public static final int MODE_LOGS = 3;

    public interface ItemBinder {
        void bindItem(LinearLayout parent, JSONObject item);
    }

    private static final class Totals {
        int count = 0;
        double km = 0.0;
        double fuelL = 0.0;
        double driveFuelL = 0.0;
        double idleFuelL = 0.0;
        long driveSec = 0L;
        long idleSec = 0L;
        double fuelCost = 0.0;
        double svcCost = 0.0;
        int refuelCount = 0;
        int svcCount = 0;
        double l100Sum = 0.0;
        int l100Cnt = 0;
        int warns = 0;

        void add(JSONObject o, int mode) {
            count++;
            if (mode == MODE_TRIPS) {
                km += o.optDouble("distanceKm", 0.0);
                double fl = o.optDouble("fuelLiters", 0.0);
                fuelL += fl;
                driveFuelL += o.optDouble("driveFuelL", fl);
                idleFuelL += o.optDouble("idleFuelL", 0.0);
                long ds = o.optLong("driveSec", o.optLong("durationSec", 0L));
                long is = o.optLong("idleSec", 0L);
                driveSec += ds;
                idleSec += is;
            } else if (mode == MODE_GARAGE) {
                if ("refuel".equals(o.optString("_kind"))) {
                    refuelCount++;
                    fuelL += o.optDouble("liters", 0.0);
                    fuelCost += o.optDouble("totalCost", 0.0);
                    double c100 = o.optDouble("calcL100", 0.0);
                    if (c100 > 0) {
                        l100Sum += c100;
                        l100Cnt++;
                    }
                } else {
                    svcCount++;
                    svcCost += o.optDouble("cost", 0.0);
                }
            } else if (mode == MODE_LOGS) {
                String lvl = o.optString("level", "INFO");
                String tag = o.optString("tag", "");
                if ("WARN".equalsIgnoreCase(lvl) || "ERR".equalsIgnoreCase(lvl)
                        || "ERROR".equalsIgnoreCase(lvl) || "DTC".equalsIgnoreCase(tag)) {
                    warns++;
                }
            }
        }

        String summary(int mode, double fuelPrice, String curSym) {
            if (mode == MODE_TRIPS) {
                double avgL100 = km > 0.1 && fuelL > 0 ? (fuelL / km) * 100.0 : 0.0;
                double kmPerL = fuelL > 0.01 && km > 0 ? (km / fuelL) : 0.0;
                return String.format(Locale.US,
                        "%d trip%s · %.1f km · %.2f L (%.2f %s) · %.1f L/100 (%.1f km/L) · Drv %s / Idl %s",
                        count, count == 1 ? "" : "s", km, fuelL, fuelL * fuelPrice, curSym,
                        avgL100, kmPerL, fmtDur(driveSec), fmtDur(idleSec));
            }
            if (mode == MODE_GARAGE) {
                double tot = fuelCost + svcCost;
                String eco = l100Cnt > 0
                        ? String.format(Locale.US, " · %.2f L/100 (%.1f km/L)", l100Sum / l100Cnt, 100.0 / (l100Sum / l100Cnt))
                        : "";
                return String.format(Locale.US,
                        "%d entr%s (⛽%d / 🔧%d) · %.1f L · Fuel %.2f + Svc %.2f = %.2f %s%s",
                        count, count == 1 ? "y" : "ies", refuelCount, svcCount, fuelL, fuelCost, svcCost, tot, curSym, eco);
            }
            return count + " event" + (count == 1 ? "" : "s") + (warns > 0 ? (" · " + warns + " alert/DTC") : "");
        }
    }

    private static final class DayNode {
        final String key, label;
        final Totals totals = new Totals();
        final List<JSONObject> items = new ArrayList<>();
        DayNode(String k, String l) { key = k; label = l; }
    }

    private static final class MonthNode {
        final String key, label;
        final Totals totals = new Totals();
        final Map<String, DayNode> days = new LinkedHashMap<>();
        MonthNode(String k, String l) { key = k; label = l; }
    }

    private static final class YearNode {
        final String key, label;
        final Totals totals = new Totals();
        final Map<String, MonthNode> months = new LinkedHashMap<>();
        YearNode(String k, String l) { key = k; label = l; }
    }

    private LogGroupHelper() {}

    public static List<String> collectAllGroupKeys(List<JSONObject> items, String prefix, String tsKey) {
        List<String> keys = new ArrayList<>();
        if (items == null) return keys;
        SimpleDateFormat yf = new SimpleDateFormat("yyyy", Locale.US);
        SimpleDateFormat mf = new SimpleDateFormat("yyyy-MM", Locale.US);
        SimpleDateFormat df = new SimpleDateFormat("yyyy-MM-dd", Locale.US);
        for (JSONObject o : items) {
            if (o == null) continue;
            long ts = o.optLong(tsKey, 0L);
            Date d = new Date(ts > 0 ? ts : System.currentTimeMillis());
            keys.add(prefix + "Y:" + yf.format(d));
            keys.add(prefix + "M:" + mf.format(d));
            keys.add(prefix + "D:" + df.format(d));
        }
        return keys;
    }

    public static void renderGrouped(
            final Context ctx,
            final LinearLayout container,
            final List<JSONObject> items,
            final int mode,
            final String prefix,
            final String tsKey,
            final Set<String> expandedKeys,
            final double fuelPrice,
            final String curSym,
            final ItemBinder binder) {
        container.removeAllViews();
        if (items == null || items.isEmpty()) return;

        SimpleDateFormat yf = new SimpleDateFormat("yyyy", Locale.US);
        SimpleDateFormat mkf = new SimpleDateFormat("yyyy-MM", Locale.US);
        SimpleDateFormat mlf = new SimpleDateFormat("MMMM yyyy", Locale.US);
        SimpleDateFormat dkf = new SimpleDateFormat("yyyy-MM-dd", Locale.US);
        SimpleDateFormat dlf = new SimpleDateFormat("EEE, dd MMM yyyy", Locale.US);

        Map<String, YearNode> years = new LinkedHashMap<>();
        String firstY = null, firstM = null, firstD = null;

        for (JSONObject o : items) {
            if (o == null) continue;
            long ts = o.optLong(tsKey, 0L);
            Date dt = new Date(ts > 0 ? ts : System.currentTimeMillis());
            String yk = prefix + "Y:" + yf.format(dt);
            String mk = prefix + "M:" + mkf.format(dt);
            String dk = prefix + "D:" + dkf.format(dt);
            if (firstY == null) { firstY = yk; firstM = mk; firstD = dk; }

            YearNode yn = years.get(yk);
            if (yn == null) { yn = new YearNode(yk, yf.format(dt)); years.put(yk, yn); }
            MonthNode mn = yn.months.get(mk);
            if (mn == null) { mn = new MonthNode(mk, mlf.format(dt)); yn.months.put(mk, mn); }
            DayNode dn = mn.days.get(dk);
            if (dn == null) { dn = new DayNode(dk, dlf.format(dt)); mn.days.put(dk, dn); }

            yn.totals.add(o, mode);
            mn.totals.add(o, mode);
            dn.totals.add(o, mode);
            dn.items.add(o);
        }

        String initFlag = "__init_" + prefix;
        if (!expandedKeys.contains(initFlag) && firstY != null) {
            expandedKeys.add(initFlag);
            expandedKeys.add(firstY);
            expandedKeys.add(firstM);
            expandedKeys.add(firstD);
        }

        final float density = ctx.getResources().getDisplayMetrics().density;
        for (final YearNode yn : years.values()) {
            final boolean yOpen = expandedKeys.contains(yn.key);
            container.addView(groupHeader(ctx, density,
                    (yOpen ? "▼ " : "▶ ") + yn.label,
                    yn.totals.summary(mode, fuelPrice, curSym),
                    0xFF17253D, 0xFF38BDF8, 13, 0, new View.OnClickListener() {
                        @Override public void onClick(View v) {
                            toggle(expandedKeys, yn.key);
                            renderGrouped(ctx, container, items, mode, prefix, tsKey, expandedKeys, fuelPrice, curSym, binder);
                        }
                    }));
            if (!yOpen) continue;

            for (final MonthNode mn : yn.months.values()) {
                final boolean mOpen = expandedKeys.contains(mn.key);
                container.addView(groupHeader(ctx, density,
                        (mOpen ? "▼ " : "▶ ") + mn.label,
                        mn.totals.summary(mode, fuelPrice, curSym),
                        0xFF111C2E, 0xFF93C5FD, 12, Math.round(10 * density), new View.OnClickListener() {
                            @Override public void onClick(View v) {
                                toggle(expandedKeys, mn.key);
                                renderGrouped(ctx, container, items, mode, prefix, tsKey, expandedKeys, fuelPrice, curSym, binder);
                            }
                        }));
                if (!mOpen) continue;

                for (final DayNode dn : mn.days.values()) {
                    final boolean dOpen = expandedKeys.contains(dn.key);
                    container.addView(groupHeader(ctx, density,
                            (dOpen ? "▾ " : "▸ ") + dn.label,
                            dn.totals.summary(mode, fuelPrice, curSym),
                            0xFF0D1524, 0xFFE2E8F0, 11, Math.round(20 * density), new View.OnClickListener() {
                                @Override public void onClick(View v) {
                                    toggle(expandedKeys, dn.key);
                                    renderGrouped(ctx, container, items, mode, prefix, tsKey, expandedKeys, fuelPrice, curSym, binder);
                                }
                            }));
                    if (!dOpen) continue;

                    LinearLayout dayBody = new LinearLayout(ctx);
                    dayBody.setOrientation(LinearLayout.VERTICAL);
                    LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(-1, -2);
                    blp.leftMargin = Math.round(22 * density);
                    blp.bottomMargin = Math.round(6 * density);
                    for (JSONObject item : dn.items) {
                        binder.bindItem(dayBody, item);
                    }
                    container.addView(dayBody, blp);
                }
            }
        }
    }

    private static void toggle(Set<String> set, String key) {
        if (set.contains(key)) set.remove(key);
        else set.add(key);
    }

    private static View groupHeader(Context ctx, float d, String title, String sub,
                                    int bgCol, int fgCol, int titleSp, int leftMarginPx,
                                    View.OnClickListener onClick) {
        LinearLayout box = new LinearLayout(ctx);
        box.setOrientation(LinearLayout.VERTICAL);
        int p = Math.round(9 * d);
        box.setPadding(Math.round(11 * d), p, Math.round(11 * d), p);
        GradientDrawable gd = new GradientDrawable();
        gd.setColor(bgCol);
        gd.setCornerRadius(Math.round(12 * d));
        gd.setStroke(Math.max(1, Math.round(1 * d)), 0xFF23344D);
        box.setBackground(gd);

        TextView tvT = new TextView(ctx);
        tvT.setText(title);
        tvT.setTextColor(fgCol);
        tvT.setTextSize(titleSp);
        tvT.setTypeface(Typeface.DEFAULT_BOLD);
        box.addView(tvT);

        TextView tvS = new TextView(ctx);
        tvS.setText(sub);
        tvS.setTextColor(0xFF94A3B8);
        tvS.setTextSize(11);
        tvS.setPadding(0, Math.round(2 * d), 0, 0);
        box.addView(tvS);

        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.leftMargin = leftMarginPx;
        lp.topMargin = Math.round(5 * d);
        box.setLayoutParams(lp);
        box.setOnClickListener(onClick);
        return box;
    }

    private static String fmtDur(long sec) {
        long h = sec / 3600L;
        long m = (sec % 3600L) / 60L;
        return h > 0 ? String.format(Locale.US, "%dh %02dm", h, m) : String.format(Locale.US, "%dm", m);
    }
}
