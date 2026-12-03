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
 * Displays daily distance intensity cells, middle refuel badges, upper-right service/expense badges,
 * calculated daily & total odometer km, and selected-day breakdown.
 */
public final class DrivingCalendarView extends LinearLayout {
    private static final class OdoAnchor {
        final long ts;
        final double odoKm;
        final boolean trusted;
        OdoAnchor(long ts, double odoKm, boolean trusted) {
            this.ts = ts;
            this.odoKm = odoKm;
            this.trusted = trusted;
        }
    }

    private final TextView tvTitle;
    private final TextView tvOdoTotal;
    private final TextView tvMonthSummary;
    private final LinearLayout gridContainer;
    private final LinearLayout dayDetailsContainer;
    private final List<JSONObject> trips = new ArrayList<>();
    private final List<JSONObject> refuels = new ArrayList<>();
    private final List<JSONObject> expenses = new ArrayList<>();
    private final List<JSONObject> ascTrips = new ArrayList<>();
    private final List<OdoAnchor> odoAnchors = new ArrayList<>();
    private double[] ascCumDist = new double[0];
    private long[] ascStartMs = new long[0];
    private double latestOdoKm = 0.0;
    private String currencySym = "KM";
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

        tvOdoTotal = new TextView(ctx);
        tvOdoTotal.setTextColor(UiKit.ACCENT_AMBER);
        tvOdoTotal.setTextSize(13);
        tvOdoTotal.setTypeface(Typeface.DEFAULT_BOLD);
        hdrRow.addView(tvOdoTotal);
        addView(hdrRow);

        tvMonthSummary = new TextView(ctx);
        tvMonthSummary.setTextColor(UiKit.TEXT_SECONDARY);
        tvMonthSummary.setTextSize(12);
        tvMonthSummary.setTypeface(Typeface.DEFAULT_BOLD);
        LayoutParams sumLp = new LayoutParams(-1, -2);
        sumLp.topMargin = UiKit.dp(ctx, 2);
        addView(tvMonthSummary, sumLp);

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
        setData(tripsArr, refuelsArr, null, 0.0, "KM");
    }

    public void setData(JSONArray tripsArr, JSONArray refuelsArr, JSONArray expensesArr, double latestOdometerKm, String curSym) {
        trips.clear();
        if (tripsArr != null) {
            java.util.HashMap<Long, JSONObject> byStart = new java.util.HashMap<>();
            for (int i = 0; i < tripsArr.length(); i++) {
                JSONObject o = tripsArr.optJSONObject(i);
                if (o == null) continue;
                long sm = o.optLong("startMs", 0L);
                if (sm <= 0L) continue;
                boolean imp = "Import".equalsIgnoreCase(o.optString("odoSource", "")) || o.optLong("id", 0L) >= 20000000L;
                if (!imp && !o.optBoolean("active", false) && o.optDouble("distanceKm", 0.0) < 0.05) continue;
                JSONObject prev = byStart.get(sm);
                if (prev == null || ("Import".equalsIgnoreCase(prev.optString("odoSource", "")) && !imp)) {
                    byStart.put(sm, o);
                }
            }
            trips.addAll(byStart.values());
            Collections.sort(trips, new Comparator<JSONObject>() {
                @Override public int compare(JSONObject a, JSONObject b) {
                    return Long.compare(b.optLong("startMs", 0L), a.optLong("startMs", 0L));
                }
            });
        }
        refuels.clear();
        if (refuelsArr != null) {
            java.util.HashSet<String> seenR = new java.util.HashSet<>();
            for (int i = 0; i < refuelsArr.length(); i++) {
                JSONObject r = refuelsArr.optJSONObject(i);
                if (r == null || r.optLong("ts", 0L) <= 0L) continue;
                String rk = (r.optLong("ts", 0L) / 60000L) + "|" + Math.round(r.optDouble("liters", 0.0) * 100.0);
                if (seenR.add(rk)) refuels.add(r);
            }
        }
        expenses.clear();
        if (expensesArr != null) {
            java.util.HashSet<String> seenE = new java.util.HashSet<>();
            for (int i = 0; i < expensesArr.length(); i++) {
                JSONObject e = expensesArr.optJSONObject(i);
                if (e == null || e.optLong("ts", 0L) <= 0L) continue;
                String ek = (e.optLong("ts", 0L) / 60000L) + "|" + e.optString("title", "").trim().toLowerCase(Locale.US);
                if (seenE.add(ek)) expenses.add(e);
            }
        }
        this.latestOdoKm = Math.max(0.0, latestOdometerKm);
        this.currencySym = TextUtils.isEmpty(curSym) ? "KM" : curSym;
        rebuildOdoModel();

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

    private void rebuildOdoModel() {
        ascTrips.clear();
        ascTrips.addAll(trips);
        Collections.sort(ascTrips, new Comparator<JSONObject>() {
            @Override public int compare(JSONObject a, JSONObject b) {
                return Long.compare(a.optLong("startMs", 0L), b.optLong("startMs", 0L));
            }
        });
        int n = ascTrips.size();
        ascStartMs = new long[n];
        ascCumDist = new double[n];
        double cum = 0.0;
        for (int i = 0; i < n; i++) {
            JSONObject t = ascTrips.get(i);
            ascStartMs[i] = t.optLong("startMs", 0L);
            cum += Math.max(0.0, t.optDouble("distanceKm", 0.0));
            ascCumDist[i] = cum;
        }

        odoAnchors.clear();
        double maxTrustedOdo = 0.0;
        for (JSONObject r : refuels) {
            double odo = r.optDouble("odometerKm", 0.0);
            long ts = r.optLong("ts", 0L);
            if (odo > 0.0 && ts > 0L) {
                odoAnchors.add(new OdoAnchor(ts, odo, true));
                if (odo > maxTrustedOdo) maxTrustedOdo = odo;
            }
        }
        for (JSONObject e : expenses) {
            double odo = e.optDouble("odometerKm", 0.0);
            long ts = e.optLong("ts", 0L);
            if (odo > 0.0 && ts > 0L) {
                odoAnchors.add(new OdoAnchor(ts, odo, false));
                if (odo > maxTrustedOdo) maxTrustedOdo = odo;
            }
        }
        for (JSONObject t : ascTrips) {
            double endOdo = t.optDouble("endOdoKm", 0.0);
            String src = t.optString("odoSource", "");
            if (endOdo > 0.0 && ("CAN".equalsIgnoreCase(src) || "OBD".equalsIgnoreCase(src))) {
                long ts = t.optLong("endMs", 0L);
                if (ts <= 0L) ts = t.optLong("startMs", 0L);
                odoAnchors.add(new OdoAnchor(ts, endOdo, true));
                if (endOdo > maxTrustedOdo) maxTrustedOdo = endOdo;
            }
        }
        if (latestOdoKm > maxTrustedOdo + 0.5) {
            long lastTripTs = n > 0 ? Math.max(ascTrips.get(n - 1).optLong("endMs", 0L), ascStartMs[n - 1]) : 0L;
            odoAnchors.add(new OdoAnchor(Math.max(System.currentTimeMillis(), lastTripTs), latestOdoKm, true));
        }
        if (odoAnchors.isEmpty()) {
            for (JSONObject t : ascTrips) {
                double endOdo = t.optDouble("endOdoKm", 0.0);
                if (endOdo > 0.0) {
                    long ts = t.optLong("endMs", 0L);
                    if (ts <= 0L) ts = t.optLong("startMs", 0L);
                    odoAnchors.add(new OdoAnchor(ts, endOdo, false));
                }
            }
            if (odoAnchors.isEmpty() && latestOdoKm > 0.0) {
                odoAnchors.add(new OdoAnchor(System.currentTimeMillis(), latestOdoKm, false));
            }
        }

        Collections.sort(odoAnchors, new Comparator<OdoAnchor>() {
            @Override public int compare(OdoAnchor a, OdoAnchor b) {
                int c = Long.compare(a.ts, b.ts);
                return c != 0 ? c : Double.compare(a.odoKm, b.odoKm);
            }
        });

        boolean[] drop = new boolean[odoAnchors.size()];
        double minLaterTrusted = Double.MAX_VALUE;
        for (int i = odoAnchors.size() - 1; i >= 0; i--) {
            OdoAnchor a = odoAnchors.get(i);
            if (!a.trusted && a.odoKm > minLaterTrusted + 5.0) {
                drop[i] = true;
            } else if (a.trusted && a.odoKm < minLaterTrusted) {
                minLaterTrusted = a.odoKm;
            }
        }

        List<OdoAnchor> clean = new ArrayList<>();
        double peak = 0.0;
        for (int i = 0; i < odoAnchors.size(); i++) {
            if (!drop[i] && odoAnchors.get(i).odoKm > peak) peak = odoAnchors.get(i).odoKm;
        }
        double runningFloor = 0.0;
        for (int i = 0; i < odoAnchors.size(); i++) {
            if (drop[i]) continue;
            OdoAnchor a = odoAnchors.get(i);
            if (peak > 5000.0 && a.odoKm < 50.0) continue;
            if (a.odoKm + 5.0 < runningFloor) continue;
            if (!clean.isEmpty() && clean.get(clean.size() - 1).ts == a.ts) {
                if (a.odoKm > clean.get(clean.size() - 1).odoKm) {
                    clean.set(clean.size() - 1, a);
                }
            } else {
                clean.add(a);
            }
            if (a.odoKm > runningFloor) runningFloor = a.odoKm;
        }
        odoAnchors.clear();
        odoAnchors.addAll(clean);
    }

    private double cumDistAt(long ts) {
        int n = ascStartMs.length;
        if (n == 0 || ts < ascStartMs[0]) return 0.0;
        int lo = 0, hi = n - 1, ans = -1;
        while (lo <= hi) {
            int mid = (lo + hi) >>> 1;
            if (ascStartMs[mid] <= ts) {
                ans = mid;
                lo = mid + 1;
            } else {
                hi = mid - 1;
            }
        }
        return ans >= 0 ? ascCumDist[ans] : 0.0;
    }

    private double calcOdoAt(long ts) {
        int m = odoAnchors.size();
        if (m == 0) return cumDistAt(ts);
        OdoAnchor first = odoAnchors.get(0);
        if (ts <= first.ts) {
            double delta = cumDistAt(first.ts) - cumDistAt(ts);
            return Math.max(0.0, first.odoKm - delta);
        }
        OdoAnchor last = odoAnchors.get(m - 1);
        if (ts >= last.ts) {
            double delta = cumDistAt(ts) - cumDistAt(last.ts);
            return last.odoKm + delta;
        }
        for (int i = 0; i < m - 1; i++) {
            OdoAnchor a = odoAnchors.get(i);
            OdoAnchor b = odoAnchors.get(i + 1);
            if (ts <= b.ts) {
                double odoSpan = Math.max(0.0, b.odoKm - a.odoKm);
                double tripSpan = cumDistAt(b.ts) - cumDistAt(a.ts);
                double tripPart = cumDistAt(ts) - cumDistAt(a.ts);
                if (tripSpan > 0.1) {
                    return a.odoKm + odoSpan * (tripPart / tripSpan);
                }
                return a.odoKm;
            }
        }
        return last.odoKm;
    }

    private static long dayEndMs(int year, int month0, int day) {
        Calendar c = Calendar.getInstance();
        c.set(year, month0, day, 23, 59, 59);
        c.set(Calendar.MILLISECOND, 999);
        return c.getTimeInMillis();
    }

    private static long dayEndMsFromKey(String key) {
        if (TextUtils.isEmpty(key)) return System.currentTimeMillis();
        String[] parts = key.split("-");
        if (parts.length == 3) {
            try {
                return dayEndMs(Integer.parseInt(parts[0]), Integer.parseInt(parts[1]) - 1, Integer.parseInt(parts[2]));
            } catch (Throwable ignored) {}
        }
        return System.currentTimeMillis();
    }

    private void render() {
        Context ctx = getContext();
        Calendar mStart = Calendar.getInstance();
        mStart.set(calYear, calMonth, 1, 12, 0, 0);
        mStart.set(Calendar.MILLISECOND, 0);
        tvTitle.setText("Driving Calendar · " + monthFmt.format(mStart.getTime()));

        long headTs = Math.max(System.currentTimeMillis(),
                ascStartMs.length > 0 ? ascStartMs[ascStartMs.length - 1] : 0L);
        double totalCalcOdo = Math.max(latestOdoKm, calcOdoAt(headTs));
        tvOdoTotal.setText(totalCalcOdo > 0.0 ? String.format(Locale.US, "Odo %.0f km", totalCalcOdo) : "Odo -- km");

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
        Map<String, List<JSONObject>> byDayExps = new HashMap<>();
        for (JSONObject e : expenses) {
            String k = dayKeyOfMs(e.optLong("ts", 0L));
            List<JSONObject> list = byDayExps.get(k);
            if (list == null) { list = new ArrayList<>(); byDayExps.put(k, list); }
            list.add(e);
        }

        int daysInMonth = mStart.getActualMaximum(Calendar.DAY_OF_MONTH);
        String monthPrefix = String.format(Locale.US, "%04d-%02d", calYear, calMonth + 1);
        double monthKm = 0.0, monthL = 0.0, maxDayKm = 1.0;
        int monthTrips = 0, monthRefs = 0, monthExps = 0;
        for (int day = 1; day <= daysInMonth; day++) {
            String k = monthPrefix + "-" + String.format(Locale.US, "%02d", day);
            List<JSONObject> ts = byDayTrips.get(k);
            if (ts != null) {
                double dKm = 0.0;
                for (JSONObject t : ts) {
                    dKm += t.optDouble("distanceKm", 0.0);
                    monthL += t.optDouble("fuelLiters", 0.0);
                }
                monthKm += dKm;
                monthTrips += ts.size();
                if (dKm > maxDayKm) maxDayKm = dKm;
            }
            List<JSONObject> rs = byDayRefs.get(k);
            if (rs != null) monthRefs += rs.size();
            List<JSONObject> es = byDayExps.get(k);
            if (es != null) monthExps += es.size();
        }
        String avgTxt = (monthKm > 0.1 && monthL > 0.0)
                ? String.format(Locale.US, " · %.1f L/100", (monthL / monthKm) * 100.0) : "";
        String refTxt = monthRefs > 0 ? (" · ⛽ " + monthRefs) : "";
        String expTxt = monthExps > 0 ? (" · 🔧 " + monthExps) : "";
        tvMonthSummary.setText(String.format(Locale.US, "%.1f km · %d trips%s%s%s",
                monthKm, monthTrips, avgTxt, refTxt, expTxt));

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
                LayoutParams clp = new LayoutParams(0, UiKit.dp(ctx, 54), 1f);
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
                List<JSONObject> es = byDayExps.get(k);
                double dKm = 0.0;
                if (ts != null) {
                    for (JSONObject t : ts) dKm += t.optDouble("distanceKm", 0.0);
                }
                boolean hasRef = rs != null && !rs.isEmpty();
                boolean hasExp = es != null && !es.isEmpty();
                boolean isSelected = k.equals(selectedDayKey);
                boolean isToday = k.equals(todayKey);
                double dayOdo = calcOdoAt(dayEndMs(calYear, calMonth, day));
                boolean showDayOdo = dayOdo > 0.0 && (dKm > 0.0 || hasRef || hasExp || isToday);

                LinearLayout cell = new LinearLayout(ctx);
                cell.setOrientation(VERTICAL);
                cell.setPadding(UiKit.dp(ctx, 4), UiKit.dp(ctx, 2), UiKit.dp(ctx, 4), UiKit.dp(ctx, 2));
                cell.setGravity(Gravity.CENTER_VERTICAL);

                int alphaInt = dKm > 0.0 ? Math.min(140, (int) (32 + 100 * Math.min(1.0, dKm / maxDayKm))) : 12;
                int fill = Color.argb(alphaInt, 41, 121, 255);
                int stroke = isSelected ? UiKit.ACCENT_CYAN : (isToday ? UiKit.ACCENT_GREEN : UiKit.BORDER_SUBTLE);
                cell.setBackground(UiKit.roundRect(ctx, fill, 6f, stroke, (isSelected || isToday) ? 1.5f : 1f));

                LinearLayout topRow = new LinearLayout(ctx);
                topRow.setOrientation(HORIZONTAL);
                topRow.setGravity(Gravity.CENTER_VERTICAL);

                TextView tvD = new TextView(ctx);
                tvD.setText(String.valueOf(day));
                tvD.setTextColor(UiKit.TEXT_PRIMARY);
                tvD.setTextSize(10);
                tvD.setTypeface(Typeface.DEFAULT_BOLD);
                topRow.addView(tvD);

                TextView tvFuel = new TextView(ctx);
                tvFuel.setText(hasRef ? "⛽" : "");
                tvFuel.setTextColor(UiKit.ACCENT_GREEN);
                tvFuel.setTextSize(10);
                tvFuel.setGravity(Gravity.CENTER);
                tvFuel.setSingleLine(true);
                topRow.addView(tvFuel, new LayoutParams(0, -2, 1f));

                TextView tvSvc = new TextView(ctx);
                tvSvc.setText(hasExp ? "🔧" : "");
                tvSvc.setTextColor(0xFFF472B6);
                tvSvc.setTextSize(10);
                tvSvc.setGravity(Gravity.END);
                tvSvc.setSingleLine(true);
                topRow.addView(tvSvc);
                cell.addView(topRow, new LayoutParams(-1, -2));

                TextView tvKm = new TextView(ctx);
                tvKm.setText(dKm > 0.0 ? String.format(Locale.US, dKm >= 100.0 ? "%.0f km" : "%.1f km", dKm) : "—");
                tvKm.setTextColor(dKm > 0.0 ? UiKit.ACCENT_CYAN : UiKit.TEXT_MUTED);
                tvKm.setTextSize(10);
                tvKm.setTypeface(Typeface.DEFAULT_BOLD);
                tvKm.setSingleLine(true);
                cell.addView(tvKm);

                TextView tvOdo = new TextView(ctx);
                tvOdo.setText(showDayOdo ? String.format(Locale.US, "%.0f km", dayOdo) : "");
                tvOdo.setTextColor(UiKit.ACCENT_AMBER);
                tvOdo.setTextSize(9);
                tvOdo.setTypeface(Typeface.DEFAULT_BOLD);
                tvOdo.setSingleLine(true);
                cell.addView(tvOdo);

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

        renderDayDetails(byDayTrips.get(selectedDayKey), byDayRefs.get(selectedDayKey), byDayExps.get(selectedDayKey));
    }

    private void renderDayDetails(List<JSONObject> dayTrips, List<JSONObject> dayRefs, List<JSONObject> dayExps) {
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
        double selOdo = calcOdoAt(dayEndMsFromKey(selectedDayKey));
        String avg = (kmSum > 0.1 && lSum > 0.0)
                ? String.format(Locale.US, " (%.2f L/100)", (lSum / kmSum) * 100.0) : "";
        String odoTxt = selOdo > 0.0 ? String.format(Locale.US, " · Odo %.0f km", selOdo) : "";
        TextView hdr = new TextView(ctx);
        hdr.setText(String.format(Locale.US, "%s · %d trip%s · %.1f km · %.2f L%s%s%s%s",
                selectedDayKey, tCnt, tCnt == 1 ? "" : "s", kmSum, lSum, avg, odoTxt,
                (dayRefs != null && !dayRefs.isEmpty()) ? (" · ⛽ " + dayRefs.size()) : "",
                (dayExps != null && !dayExps.isEmpty()) ? (" · 🔧 " + dayExps.size()) : ""));
        hdr.setTextColor(UiKit.TEXT_PRIMARY);
        hdr.setTextSize(12);
        hdr.setTypeface(Typeface.DEFAULT_BOLD);
        dayDetailsContainer.addView(hdr);

        if (dayRefs != null) {
            for (JSONObject r : dayRefs) {
                TextView rv = new TextView(ctx);
                rv.setText(String.format(Locale.US, "⛽ %s · +%.2f L (%.2f %s) @ %.0f km · %s",
                        timeFmt.format(new Date(r.optLong("ts"))),
                        r.optDouble("liters", 0.0), r.optDouble("totalCost", 0.0), currencySym,
                        r.optDouble("odometerKm", 0.0), r.optString("station", "Station")));
                rv.setTextColor(UiKit.ACCENT_GREEN);
                rv.setTextSize(11);
                rv.setPadding(0, UiKit.dp(ctx, 2), 0, UiKit.dp(ctx, 2));
                dayDetailsContainer.addView(rv);
            }
        }
        if (dayExps != null) {
            for (JSONObject e : dayExps) {
                TextView ev = new TextView(ctx);
                double eOdo = e.optDouble("odometerKm", 0.0);
                String notes = e.optString("notes", "").trim();
                ev.setText(String.format(Locale.US, "🔧 %s · [%s] %s · %.2f %s%s%s",
                        timeFmt.format(new Date(e.optLong("ts"))),
                        e.optString("category", "Service"),
                        e.optString("title", "Service"),
                        e.optDouble("cost", 0.0), currencySym,
                        eOdo > 0.0 ? String.format(Locale.US, " @ %.0f km", eOdo) : "",
                        notes.isEmpty() ? "" : (" · " + notes)));
                ev.setTextColor(0xFFF472B6);
                ev.setTextSize(11);
                ev.setPadding(0, UiKit.dp(ctx, 2), 0, UiKit.dp(ctx, 2));
                dayDetailsContainer.addView(ev);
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
        } else if ((dayRefs == null || dayRefs.isEmpty()) && (dayExps == null || dayExps.isEmpty())) {
            TextView empty = new TextView(ctx);
            empty.setText("No drives, refuels, or services logged on this day.");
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
