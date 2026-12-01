package com.passatb7.headunit;

import android.content.Context;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Collections;
import java.util.Comparator;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Interactive monthly Driving Calendar widget for K4811 Headunit Trips screen.
 * Displays daily distance intensity cells, refuel badges, and selected-day breakdown.
 */
public final class DrivingCalendarView extends LinearLayout {
    private final TextView tvTitle;
    private final TextView tvMonthSummary;
    private final LinearLayout gridContainer;
    private final LinearLayout dayDetailsContainer;
    private final List<JSONObject> trips = new ArrayList<>();
    private final List<JSONObject> refuels = new ArrayList<>();
    private final SimpleDateFormat monthFmt = new SimpleDateFormat("MMMM yyyy", Locale.US);
    private final SimpleDateFormat timeFmt = new SimpleDateFormat("HH:mm", Locale.getDefault());

    private int calYear;
    private int calMonth;
    private String selectedDayKey;
    private boolean autoFocused = false;

    public DrivingCalendarView(Context ctx) {
        super(ctx);
        setOrientation(VERTICAL);
        setBackground(UiKit.roundRect(ctx, UiKit.BG_CARD, 12f, UiKit.BORDER_SUBTLE, 1f));
        setPadding(UiKit.dp(ctx, 10), UiKit.dp(ctx, 10), UiKit.dp(ctx, 10), UiKit.dp(ctx, 10));

        Calendar now = Calendar.getInstance();
        calYear = now.get(Calendar.YEAR);
        calMonth = now.get(Calendar.MONTH);
        selectedDayKey = dayKeyOf(now);

        LinearLayout hdrRow = new LinearLayout(ctx);
        hdrRow.setOrientation(HORIZONTAL);
        hdrRow.setGravity(Gravity.CENTER_VERTICAL);
        tvTitle = new TextView(ctx);
        tvTitle.setTextColor(UiKit.ACCENT_CYAN);
        tvTitle.setTextSize(14);
        tvTitle.setTypeface(Typeface.DEFAULT_BOLD);
        hdrRow.addView(tvTitle, new LayoutParams(0, -2, 1f));

        tvMonthSummary = new TextView(ctx);
        tvMonthSummary.setTextColor(UiKit.TEXT_SECONDARY);
        tvMonthSummary.setTextSize(12);
        tvMonthSummary.setTypeface(Typeface.DEFAULT_BOLD);
        hdrRow.addView(tvMonthSummary);
        addView(hdrRow);

        LinearLayout navRow = new LinearLayout(ctx);
        navRow.setOrientation(HORIZONTAL);
        navRow.setGravity(Gravity.CENTER_VERTICAL);
        LayoutParams navLp = new LayoutParams(-1, -2);
        navLp.topMargin = UiKit.dp(ctx, 6);
        navLp.bottomMargin = UiKit.dp(ctx, 6);

        Button btnPrev = navBtn(ctx, "< Prev", UiKit.BG_CARD_ALT);
        btnPrev.setOnClickListener(new OnClickListener() {
            @Override public void onClick(View v) {
                calMonth--;
                if (calMonth < 0) { calMonth = 11; calYear--; }
                render();
            }
        });
        Button btnToday = navBtn(ctx, "Today", UiKit.ACCENT_BLUE);
        btnToday.setOnClickListener(new OnClickListener() {
            @Override public void onClick(View v) {
                Calendar c = Calendar.getInstance();
                calYear = c.get(Calendar.YEAR);
                calMonth = c.get(Calendar.MONTH);
                selectedDayKey = dayKeyOf(c);
                render();
            }
        });
        Button btnNext = navBtn(ctx, "Next >", UiKit.BG_CARD_ALT);
        btnNext.setOnClickListener(new OnClickListener() {
            @Override public void onClick(View v) {
                calMonth++;
                if (calMonth > 11) { calMonth = 0; calYear++; }
                render();
            }
        });
        navRow.addView(btnPrev, new LayoutParams(0, UiKit.dp(ctx, 30), 1f));
        LayoutParams midLp = new LayoutParams(0, UiKit.dp(ctx, 30), 1f);
        midLp.leftMargin = UiKit.dp(ctx, 6);
        navRow.addView(btnToday, midLp);
        navRow.addView(btnNext, midLp);
        addView(navRow, navLp);

        LinearLayout wkRow = new LinearLayout(ctx);
        wkRow.setOrientation(HORIZONTAL);
        String[] wk = {"Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun"};
        for (String d : wk) {
            TextView tv = new TextView(ctx);
            tv.setText(d);
            tv.setTextColor(UiKit.TEXT_SECONDARY);
            tv.setTextSize(10);
            tv.setTypeface(Typeface.DEFAULT_BOLD);
            tv.setGravity(Gravity.CENTER);
            wkRow.addView(tv, new LayoutParams(0, -2, 1f));
        }
        addView(wkRow);

        gridContainer = new LinearLayout(ctx);
        gridContainer.setOrientation(VERTICAL);
        LayoutParams glp = new LayoutParams(-1, -2);
        glp.topMargin = UiKit.dp(ctx, 4);
        addView(gridContainer, glp);

        dayDetailsContainer = new LinearLayout(ctx);
        dayDetailsContainer.setOrientation(VERTICAL);
        LayoutParams dlp = new LayoutParams(-1, -2);
        dlp.topMargin = UiKit.dp(ctx, 8);
        addView(dayDetailsContainer, dlp);

        render();
    }

    public void setData(JSONArray tripsArr, JSONArray refuelsArr) {
        trips.clear();
        if (tripsArr != null) {
            for (int i = 0; i < tripsArr.length(); i++) {
                JSONObject o = tripsArr.optJSONObject(i);
                if (o != null && o.optLong("startMs", 0L) > 0L) trips.add(o);
            }
            Collections.sort(trips, new Comparator<JSONObject>() {
                @Override public int compare(JSONObject a, JSONObject b) {
                    return Long.compare(b.optLong("startMs", 0L), a.optLong("startMs", 0L));
                }
            });
        }
        refuels.clear();
        if (refuelsArr != null) {
            for (int i = 0; i < refuelsArr.length(); i++) {
                JSONObject r = refuelsArr.optJSONObject(i);
                if (r != null && r.optLong("ts", 0L) > 0L) refuels.add(r);
            }
        }
        if (!autoFocused && !trips.isEmpty()) {
            autoFocused = true;
            String curPrefix = String.format(Locale.US, "%04d-%02d", calYear, calMonth + 1);
            boolean hasCur = false;
            for (JSONObject t : trips) {
                if (dayKeyOfMs(t.optLong("startMs", 0L)).startsWith(curPrefix)) {
                    hasCur = true;
                    break;
                }
            }
            if (!hasCur) {
                String latest = dayKeyOfMs(trips.get(0).optLong("startMs", 0L));
                String[] parts = latest.split("-");
                if (parts.length == 3) {
                    try {
                        calYear = Integer.parseInt(parts[0]);
                        calMonth = Integer.parseInt(parts[1]) - 1;
                        selectedDayKey = latest;
                    } catch (Throwable ignored) {}
                }
            }
        }
        render();
    }

    private void render() {
        Context ctx = getContext();
        Calendar mStart = Calendar.getInstance();
        mStart.set(calYear, calMonth, 1, 12, 0, 0);
        mStart.set(Calendar.MILLISECOND, 0);
        tvTitle.setText("Driving Calendar · " + monthFmt.format(mStart.getTime()));

        Map<String, List<JSONObject>> byDayTrips = new HashMap<>();
        for (JSONObject t : trips) {
            String k = dayKeyOfMs(t.optLong("startMs", 0L));
            List<JSONObject> list = byDayTrips.get(k);
            if (list == null) { list = new ArrayList<>(); byDayTrips.put(k, list); }
            list.add(t);
        }
        Map<String, List<JSONObject>> byDayRefs = new HashMap<>();
        for (JSONObject r : refuels) {
            String k = dayKeyOfMs(r.optLong("ts", 0L));
            List<JSONObject> list = byDayRefs.get(k);
            if (list == null) { list = new ArrayList<>(); byDayRefs.put(k, list); }
            list.add(r);
        }

        int daysInMonth = mStart.getActualMaximum(Calendar.DAY_OF_MONTH);
        String monthPrefix = String.format(Locale.US, "%04d-%02d", calYear, calMonth + 1);
        double monthKm = 0.0, monthL = 0.0, maxDayKm = 1.0;
        int monthTrips = 0;
        for (int day = 1; day <= daysInMonth; day++) {
            String k = monthPrefix + "-" + String.format(Locale.US, "%02d", day);
            List<JSONObject> ts = byDayTrips.get(k);
            if (ts == null) continue;
            double dKm = 0.0;
            for (JSONObject t : ts) {
                dKm += t.optDouble("distanceKm", 0.0);
                monthL += t.optDouble("fuelLiters", 0.0);
            }
            monthKm += dKm;
            monthTrips += ts.size();
            if (dKm > maxDayKm) maxDayKm = dKm;
        }
        String avgTxt = (monthKm > 0.1 && monthL > 0.0)
                ? String.format(Locale.US, " · %.1f L/100", (monthL / monthKm) * 100.0) : "";
        tvMonthSummary.setText(String.format(Locale.US, "%.1f km · %d trips%s", monthKm, monthTrips, avgTxt));

        int dow = mStart.get(Calendar.DAY_OF_WEEK);
        int startPad = (dow + 5) % 7;
        String todayKey = dayKeyOf(Calendar.getInstance());

        gridContainer.removeAllViews();
        int totalCells = startPad + daysInMonth;
        int rows = (totalCells + 6) / 7;
        for (int r = 0; r < rows; r++) {
            LinearLayout row = new LinearLayout(ctx);
            row.setOrientation(HORIZONTAL);
            LayoutParams rlp = new LayoutParams(-1, -2);
            if (r > 0) rlp.topMargin = UiKit.dp(ctx, 4);
            for (int c = 0; c < 7; c++) {
                int idx = r * 7 + c;
                int day = idx - startPad + 1;
                LayoutParams clp = new LayoutParams(0, UiKit.dp(ctx, 42), 1f);
                if (c > 0) clp.leftMargin = UiKit.dp(ctx, 4);
                if (day < 1 || day > daysInMonth) {
                    View pad = new View(ctx);
                    pad.setBackground(UiKit.roundRect(ctx, 0xFF0B1018, 6f, 0, 0));
                    row.addView(pad, clp);
                    continue;
                }
                final String k = monthPrefix + "-" + String.format(Locale.US, "%02d", day);
                List<JSONObject> ts = byDayTrips.get(k);
                List<JSONObject> rs = byDayRefs.get(k);
                double dKm = 0.0;
                if (ts != null) {
                    for (JSONObject t : ts) dKm += t.optDouble("distanceKm", 0.0);
                }
                boolean isSelected = k.equals(selectedDayKey);
                boolean isToday = k.equals(todayKey);

                LinearLayout cell = new LinearLayout(ctx);
                cell.setOrientation(VERTICAL);
                cell.setPadding(UiKit.dp(ctx, 5), UiKit.dp(ctx, 3), UiKit.dp(ctx, 5), UiKit.dp(ctx, 3));
                cell.setGravity(Gravity.CENTER_VERTICAL);

                int alphaInt = dKm > 0.0 ? Math.min(140, (int) (32 + 100 * Math.min(1.0, dKm / maxDayKm))) : 12;
                int fill = Color.argb(alphaInt, 41, 121, 255);
                int stroke = isSelected ? UiKit.ACCENT_CYAN : (isToday ? UiKit.ACCENT_GREEN : UiKit.BORDER_SUBTLE);
                cell.setBackground(UiKit.roundRect(ctx, fill, 6f, stroke, (isSelected || isToday) ? 1.5f : 1f));

                TextView tvD = new TextView(ctx);
                tvD.setText(day + (rs != null && !rs.isEmpty() ? "⛽" : ""));
                tvD.setTextColor(UiKit.TEXT_PRIMARY);
                tvD.setTextSize(10);
                tvD.setTypeface(Typeface.DEFAULT_BOLD);
                cell.addView(tvD);

                TextView tvKm = new TextView(ctx);
                tvKm.setText(dKm > 0.0 ? String.format(Locale.US, dKm >= 100.0 ? "%.0f km" : "%.1f km", dKm) : "—");
                tvKm.setTextColor(dKm > 0.0 ? UiKit.ACCENT_CYAN : UiKit.TEXT_MUTED);
                tvKm.setTextSize(10);
                tvKm.setTypeface(Typeface.DEFAULT_BOLD);
                tvKm.setSingleLine(true);
                cell.addView(tvKm);

                cell.setOnClickListener(new OnClickListener() {
                    @Override public void onClick(View v) {
                        selectedDayKey = k;
                        render();
                    }
                });
                row.addView(cell, clp);
            }
            gridContainer.addView(row, rlp);
        }

        renderDayDetails(byDayTrips.get(selectedDayKey), byDayRefs.get(selectedDayKey));
    }

    private void renderDayDetails(List<JSONObject> dayTrips, List<JSONObject> dayRefs) {
        Context ctx = getContext();
        dayDetailsContainer.removeAllViews();
        int tCnt = dayTrips != null ? dayTrips.size() : 0;
        double kmSum = 0.0, lSum = 0.0;
        if (dayTrips != null) {
            for (JSONObject t : dayTrips) {
                kmSum += t.optDouble("distanceKm", 0.0);
                lSum += t.optDouble("fuelLiters", 0.0);
            }
        }
        String avg = (kmSum > 0.1 && lSum > 0.0)
                ? String.format(Locale.US, " (%.2f L/100)", (lSum / kmSum) * 100.0) : "";
        TextView hdr = new TextView(ctx);
        hdr.setText(String.format(Locale.US, "%s · %d trip%s · %.1f km · %.2f L%s%s",
                selectedDayKey, tCnt, tCnt == 1 ? "" : "s", kmSum, lSum, avg,
                (dayRefs != null && !dayRefs.isEmpty()) ? (" · ⛽ " + dayRefs.size()) : ""));
        hdr.setTextColor(UiKit.TEXT_PRIMARY);
        hdr.setTextSize(12);
        hdr.setTypeface(Typeface.DEFAULT_BOLD);
        dayDetailsContainer.addView(hdr);

        if (dayRefs != null) {
            for (JSONObject r : dayRefs) {
                TextView rv = new TextView(ctx);
                rv.setText(String.format(Locale.US, "⛽ %s · +%.2f L (%.2f) @ %.0f km · %s",
                        timeFmt.format(new Date(r.optLong("ts"))),
                        r.optDouble("liters", 0.0), r.optDouble("totalCost", 0.0),
                        r.optDouble("odometerKm", 0.0), r.optString("station", "Station")));
                rv.setTextColor(UiKit.ACCENT_GREEN);
                rv.setTextSize(11);
                rv.setPadding(0, UiKit.dp(ctx, 2), 0, UiKit.dp(ctx, 2));
                dayDetailsContainer.addView(rv);
            }
        }
        if (dayTrips != null && !dayTrips.isEmpty()) {
            for (JSONObject t : dayTrips) {
                TextView tv = new TextView(ctx);
                double dist = t.optDouble("distanceKm", 0.0);
                double fl = t.optDouble("fuelLiters", 0.0);
                String src = t.optString("odoSource", "");
                boolean imported = "Import".equalsIgnoreCase(src);
                String l100 = (dist > 0.1 && fl > 0.0)
                        ? String.format(Locale.US, " (%.1f L/100)", (fl / dist) * 100.0) : "";
                String tag = t.optString("tag", "");
                tv.setText(imported
                        ? String.format(Locale.US, "📅 Daily Summary · %.1f km [Imported]", dist)
                        : String.format(Locale.US, "🚗 %s · %.2f km · %.2f L%s · Max %.0f km/h%s",
                        timeFmt.format(new Date(t.optLong("startMs"))),
                        dist, fl, l100, t.optDouble("maxSpeed", 0.0),
                        TextUtils.isEmpty(tag) ? "" : (" [" + tag + "]")));
                tv.setTextColor(UiKit.ACCENT_CYAN);
                tv.setTextSize(11);
                tv.setPadding(0, UiKit.dp(ctx, 2), 0, 0);
                dayDetailsContainer.addView(tv);
            }
        } else if (dayRefs == null || dayRefs.isEmpty()) {
            TextView empty = new TextView(ctx);
            empty.setText("No drives or refuels logged on this day.");
            empty.setTextColor(UiKit.TEXT_MUTED);
            empty.setTextSize(11);
            empty.setPadding(0, UiKit.dp(ctx, 2), 0, 0);
            dayDetailsContainer.addView(empty);
        }
    }

    private Button navBtn(Context ctx, String txt, int fillColor) {
        Button b = new Button(ctx);
        b.setText(txt);
        b.setTextColor(Color.WHITE);
        b.setTextSize(11);
        b.setTypeface(Typeface.DEFAULT_BOLD);
        b.setAllCaps(false);
        b.setPadding(UiKit.dp(ctx, 8), 0, UiKit.dp(ctx, 8), 0);
        b.setBackground(UiKit.rippleRect(ctx, fillColor, 0x33FFFFFF, 8f, UiKit.BORDER_SUBTLE, 1f));
        return b;
    }

    private static String dayKeyOfMs(long ms) {
        Calendar c = Calendar.getInstance();
        c.setTimeInMillis(ms);
        return dayKeyOf(c);
    }

    private static String dayKeyOf(Calendar c) {
        return String.format(Locale.US, "%04d-%02d-%02d",
                c.get(Calendar.YEAR), c.get(Calendar.MONTH) + 1, c.get(Calendar.DAY_OF_MONTH));
    }
}
