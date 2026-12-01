package com.passatb7.callersync;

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
 * Interactive monthly Driving Calendar widget for Phone Assistant.
 * Renders daily distance heatmap cells, refuel badges, and per-day trip drilldown.
 */
public final class DrivingCalendarView extends LinearLayout {
    public interface OnTripClickListener {
        void onTripClick(JSONObject trip);
    }

    private final TextView tvTitle;
    private final TextView tvMonthSummary;
    private final LinearLayout gridContainer;
    private final LinearLayout dayDetailsContainer;
    private final List<JSONObject> trips = new ArrayList<>();
    private final List<JSONObject> refuels = new ArrayList<>();
    private final SimpleDateFormat monthFmt = new SimpleDateFormat("MMMM yyyy", Locale.US);
    private final SimpleDateFormat timeFmt = new SimpleDateFormat("HH:mm", Locale.getDefault());

    private int calYear;
    private int calMonth; // 0-based
    private String selectedDayKey;
    private boolean autoFocused = false;
    private OnTripClickListener tripClickListener;

    public DrivingCalendarView(Context ctx) {
        super(ctx);
        setOrientation(VERTICAL);
        GradientDrawable cardBg = new GradientDrawable();
        cardBg.setColor(0xFF111827);
        cardBg.setCornerRadius(dp(12));
        cardBg.setStroke(Math.max(1, dp(1)), 0xFF1F2D42);
        setBackground(cardBg);
        setPadding(dp(10), dp(10), dp(10), dp(10));

        Calendar now = Calendar.getInstance();
        calYear = now.get(Calendar.YEAR);
        calMonth = now.get(Calendar.MONTH);
        selectedDayKey = dayKeyOf(now);

        LinearLayout hdrRow = new LinearLayout(ctx);
        hdrRow.setOrientation(HORIZONTAL);
        hdrRow.setGravity(Gravity.CENTER_VERTICAL);
        tvTitle = new TextView(ctx);
        tvTitle.setTextColor(0xFF38BDF8);
        tvTitle.setTextSize(13);
        tvTitle.setTypeface(Typeface.DEFAULT_BOLD);
        hdrRow.addView(tvTitle, new LayoutParams(0, -2, 1f));

        tvMonthSummary = new TextView(ctx);
        tvMonthSummary.setTextColor(0xFF94A3B8);
        tvMonthSummary.setTextSize(11);
        tvMonthSummary.setTypeface(Typeface.DEFAULT_BOLD);
        hdrRow.addView(tvMonthSummary);
        addView(hdrRow);

        LinearLayout navRow = new LinearLayout(ctx);
        navRow.setOrientation(HORIZONTAL);
        navRow.setGravity(Gravity.CENTER_VERTICAL);
        LayoutParams navLp = new LayoutParams(-1, -2);
        navLp.topMargin = dp(6);
        navLp.bottomMargin = dp(6);

        Button btnPrev = navBtn("< Prev", 0xFF1E293B);
        btnPrev.setOnClickListener(new OnClickListener() {
            @Override public void onClick(View v) {
                calMonth--;
                if (calMonth < 0) { calMonth = 11; calYear--; }
                render();
            }
        });
        Button btnToday = navBtn("Today", 0xFF1D4ED8);
        btnToday.setOnClickListener(new OnClickListener() {
            @Override public void onClick(View v) {
                Calendar c = Calendar.getInstance();
                calYear = c.get(Calendar.YEAR);
                calMonth = c.get(Calendar.MONTH);
                selectedDayKey = dayKeyOf(c);
                render();
            }
        });
        Button btnNext = navBtn("Next >", 0xFF1E293B);
        btnNext.setOnClickListener(new OnClickListener() {
            @Override public void onClick(View v) {
                calMonth++;
                if (calMonth > 11) { calMonth = 0; calYear++; }
                render();
            }
        });
        navRow.addView(btnPrev, new LayoutParams(0, dp(30), 1f));
        LayoutParams midLp = new LayoutParams(0, dp(30), 1f);
        midLp.leftMargin = dp(6);
        navRow.addView(btnToday, midLp);
        navRow.addView(btnNext, midLp);
        addView(navRow, navLp);

        LinearLayout wkRow = new LinearLayout(ctx);
        wkRow.setOrientation(HORIZONTAL);
        String[] wk = {"Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun"};
        for (String d : wk) {
            TextView tv = new TextView(ctx);
            tv.setText(d);
            tv.setTextColor(0xFF94A3B8);
            tv.setTextSize(10);
            tv.setTypeface(Typeface.DEFAULT_BOLD);
            tv.setGravity(Gravity.CENTER);
            wkRow.addView(tv, new LayoutParams(0, -2, 1f));
        }
        addView(wkRow);

        gridContainer = new LinearLayout(ctx);
        gridContainer.setOrientation(VERTICAL);
        LayoutParams glp = new LayoutParams(-1, -2);
        glp.topMargin = dp(4);
        addView(gridContainer, glp);

        dayDetailsContainer = new LinearLayout(ctx);
        dayDetailsContainer.setOrientation(VERTICAL);
        LayoutParams dlp = new LayoutParams(-1, -2);
        dlp.topMargin = dp(8);
        addView(dayDetailsContainer, dlp);

        render();
    }

    public void setOnTripClickListener(OnTripClickListener listener) {
        this.tripClickListener = listener;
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
        Calendar mStart = Calendar.getInstance();
        mStart.set(calYear, calMonth, 1, 12, 0, 0);
        mStart.set(Calendar.MILLISECOND, 0);
        tvTitle.setText("Calendar · " + monthFmt.format(mStart.getTime()));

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

        int dow = mStart.get(Calendar.DAY_OF_WEEK); // Sun=1..Sat=7
        int startPad = (dow + 5) % 7; // Mon=0..Sun=6
        String todayKey = dayKeyOf(Calendar.getInstance());

        gridContainer.removeAllViews();
        int totalCells = startPad + daysInMonth;
        int rows = (totalCells + 6) / 7;
        for (int r = 0; r < rows; r++) {
            LinearLayout row = new LinearLayout(getContext());
            row.setOrientation(HORIZONTAL);
            LayoutParams rlp = new LayoutParams(-1, -2);
            if (r > 0) rlp.topMargin = dp(4);
            for (int c = 0; c < 7; c++) {
                int idx = r * 7 + c;
                int day = idx - startPad + 1;
                LayoutParams clp = new LayoutParams(0, dp(46), 1f);
                if (c > 0) clp.leftMargin = dp(4);
                if (day < 1 || day > daysInMonth) {
                    View pad = new View(getContext());
                    GradientDrawable gd = new GradientDrawable();
                    gd.setColor(0xFF080E1A);
                    gd.setCornerRadius(dp(6));
                    pad.setBackground(gd);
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

                LinearLayout cell = new LinearLayout(getContext());
                cell.setOrientation(VERTICAL);
                cell.setPadding(dp(4), dp(3), dp(4), dp(3));
                cell.setGravity(Gravity.CENTER_VERTICAL);

                int alphaInt = dKm > 0.0 ? Math.min(130, (int) (30 + 95 * Math.min(1.0, dKm / maxDayKm))) : 10;
                int fill = Color.argb(alphaInt, 37, 99, 235);
                int stroke = isSelected ? 0xFF38BDF8 : (isToday ? 0xFF10B981 : 0xFF1E2D44);
                GradientDrawable cbg = new GradientDrawable();
                cbg.setColor(fill);
                cbg.setCornerRadius(dp(6));
                cbg.setStroke(dp(isSelected || isToday ? 1.5f : 1f), stroke);
                cell.setBackground(cbg);

                TextView tvD = new TextView(getContext());
                tvD.setText(day + (rs != null && !rs.isEmpty() ? "⛽" : ""));
                tvD.setTextColor(0xFFE2E8F0);
                tvD.setTextSize(10);
                tvD.setTypeface(Typeface.DEFAULT_BOLD);
                cell.addView(tvD);

                TextView tvKm = new TextView(getContext());
                tvKm.setText(dKm > 0.0 ? String.format(Locale.US, dKm >= 100.0 ? "%.0f" : "%.1f", dKm) : "—");
                tvKm.setTextColor(dKm > 0.0 ? 0xFF38BDF8 : 0xFF475569);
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
        TextView hdr = new TextView(getContext());
        hdr.setText(String.format(Locale.US, "%s · %d trip%s · %.1f km · %.2f L%s%s",
                selectedDayKey, tCnt, tCnt == 1 ? "" : "s", kmSum, lSum, avg,
                (dayRefs != null && !dayRefs.isEmpty()) ? (" · ⛽ " + dayRefs.size()) : ""));
        hdr.setTextColor(0xFFCBD5E1);
        hdr.setTextSize(12);
        hdr.setTypeface(Typeface.DEFAULT_BOLD);
        dayDetailsContainer.addView(hdr);

        if (dayRefs != null) {
            for (JSONObject r : dayRefs) {
                TextView rv = new TextView(getContext());
                rv.setText(String.format(Locale.US, "⛽ %s · +%.2f L (%.2f) @ %.0f km · %s",
                        timeFmt.format(new Date(r.optLong("ts"))),
                        r.optDouble("liters", 0.0), r.optDouble("totalCost", 0.0),
                        r.optDouble("odometerKm", 0.0), r.optString("station", "Station")));
                rv.setTextColor(0xFF10B981);
                rv.setTextSize(11);
                rv.setPadding(0, dp(3), 0, dp(2));
                dayDetailsContainer.addView(rv);
            }
        }
        if (dayTrips != null && !dayTrips.isEmpty()) {
            for (final JSONObject t : dayTrips) {
                TextView tv = new TextView(getContext());
                double dist = t.optDouble("distanceKm", 0.0);
                double fl = t.optDouble("fuelLiters", 0.0);
                String src = t.optString("odoSource", "");
                boolean imported = "Import".equalsIgnoreCase(src);
                String l100 = (dist > 0.1 && fl > 0.0)
                        ? String.format(Locale.US, " (%.1f L/100)", (fl / dist) * 100.0) : "";
                String tag = t.optString("tag", "");
                String prefix = imported ? "📅 Daily Log" : ("🚗 " + timeFmt.format(new Date(t.optLong("startMs"))));
                String meta = imported
                        ? String.format(Locale.US, " · %.1f km [Imported]", dist)
                        : String.format(Locale.US, " · %.2f km · %.2f L%s · Max %.0f km/h%s",
                        dist, fl, l100, t.optDouble("maxSpeed", 0.0),
                        TextUtils.isEmpty(tag) ? "" : (" [" + tag + "]"));
                tv.setText(prefix + meta);
                tv.setTextColor(0xFF93C5FD);
                tv.setTextSize(11);
                GradientDrawable ibg = new GradientDrawable();
                ibg.setColor(0xFF0B1322);
                ibg.setCornerRadius(dp(6));
                ibg.setStroke(1, 0xFF1A273D);
                tv.setBackground(ibg);
                tv.setPadding(dp(8), dp(6), dp(8), dp(6));
                LayoutParams lp = new LayoutParams(-1, -2);
                lp.topMargin = dp(4);
                tv.setOnClickListener(new OnClickListener() {
                    @Override public void onClick(View v) {
                        if (tripClickListener != null) tripClickListener.onTripClick(t);
                    }
                });
                dayDetailsContainer.addView(tv, lp);
            }
        } else if (dayRefs == null || dayRefs.isEmpty()) {
            TextView empty = new TextView(getContext());
            empty.setText("No drives or refuels logged on this day.");
            empty.setTextColor(0xFF64748B);
            empty.setTextSize(11);
            empty.setPadding(0, dp(3), 0, 0);
            dayDetailsContainer.addView(empty);
        }
    }

    private Button navBtn(String txt, int color) {
        Button b = new Button(getContext());
        b.setText(txt);
        b.setTextColor(Color.WHITE);
        b.setTextSize(11);
        b.setTypeface(Typeface.DEFAULT_BOLD);
        b.setAllCaps(false);
        b.setPadding(dp(6), 0, dp(6), 0);
        GradientDrawable gd = new GradientDrawable();
        gd.setColor(color);
        gd.setCornerRadius(dp(8));
        b.setBackground(gd);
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

    private int dp(float v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }
}
