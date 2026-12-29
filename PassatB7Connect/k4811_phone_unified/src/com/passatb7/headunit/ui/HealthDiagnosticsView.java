package com.passatb7.headunit.ui;

import android.app.AlertDialog;
import android.content.Context;
import android.content.DialogInterface;
import android.graphics.Typeface;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import com.passatb7.headunit.CarTelemetry;
import com.passatb7.headunit.DtcLookup;
import com.passatb7.headunit.HeadunitMasterService;
import com.passatb7.headunit.TripDatabase;
import com.passatb7.headunit.UiKit;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Automated Vehicle Health & Diagnostics Hub:
 *  - Tab 0: DPF & Exhaust (auto-tracked regens, soot/ash mass, thermal zone, countdown)
 *  - Tab 1: Faults & Readiness (auto-polled DTCs + DtcLookup + Freeze-Frame + Readiness + Clear Faults when parked)
 *  - Tab 2: Powertrain & Chassis (DSG DQ250, Injectors, VNT Turbo, EGR/Swirl, BEM Battery SOH, TPMS, Brake Drag)
 *  - Tab 3: Performance (passively auto-logged 0-60, 0-100, 80-120, 1/4-mile, 100-0 braking — zero ARM buttons)
 */
public final class HealthDiagnosticsView extends LinearLayout {
    public static final int SUB_DPF = 0;
    public static final int SUB_FAULTS = 1;
    public static final int SUB_POWERTRAIN = 2;
    public static final int SUB_PERF = 3;

    private final Button[] subBtns = new Button[4];
    private final LinearLayout contentCol;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final ExecutorService bgExec = Executors.newSingleThreadExecutor();
    private final SimpleDateFormat df = new SimpleDateFormat("dd.MM HH:mm", Locale.getDefault());

    private int currentSub = SUB_DPF;
    private HeadunitMasterService service;

    public void shutdown() {
        bgExec.shutdownNow();
        ui.removeCallbacksAndMessages(null);
    }

    public HealthDiagnosticsView(Context ctx) {
        super(ctx);
        setOrientation(VERTICAL);
        setPadding(UiKit.dp(ctx, 12), UiKit.dp(ctx, 10), UiKit.dp(ctx, 12), UiKit.dp(ctx, 10));
        setBackground(UiKit.roundRect(ctx, UiKit.BG_PANEL, 16f, UiKit.BORDER_SUBTLE, 1f));

        LinearLayout tabBar = new LinearLayout(ctx);
        tabBar.setOrientation(HORIZONTAL);
        String[] titles = {"DPF & Exhaust", "Faults & Readiness", "Powertrain & Chassis", "Performance (Auto)"};
        for (int i = 0; i < 4; i++) {
            final int idx = i;
            Button b = UiKit.makeBtn(ctx, titles[i], UiKit.BG_CARD, UiKit.BORDER_SUBTLE);
            b.setOnClickListener(new OnClickListener() {
                @Override public void onClick(View v) { setSubTab(idx); }
            });
            LayoutParams lp = new LayoutParams(0, UiKit.dp(ctx, 44), 1f);
            if (i > 0) lp.leftMargin = UiKit.dp(ctx, 8);
            tabBar.addView(b, lp);
            subBtns[i] = b;
        }
        addView(tabBar);

        ScrollView sv = new ScrollView(ctx);
        contentCol = new LinearLayout(ctx);
        contentCol.setOrientation(VERTICAL);
        contentCol.setPadding(0, UiKit.dp(ctx, 10), 0, UiKit.dp(ctx, 8));
        sv.addView(contentCol, new LayoutParams(-1, -2));
        LayoutParams svLp = new LayoutParams(-1, 0, 1f);
        svLp.topMargin = UiKit.dp(ctx, 6);
        addView(sv, svLp);

        UiKit.styleTabButtons(ctx, subBtns, currentSub);
    }

    public void setSubTab(int sub) {
        this.currentSub = Math.max(0, Math.min(3, sub));
        UiKit.styleTabButtons(getContext(), subBtns, currentSub);
        refresh(service);
    }

    public void refresh(final HeadunitMasterService svc) {
        this.service = svc;
        final CarTelemetry t = HeadunitMasterService.TELEMETRY;
        final TripDatabase db = svc != null ? svc.getTripDb() : null;
        final int tabSnap = currentSub;

        if (bgExec.isShutdown()) return;
        try {
            bgExec.execute(new Runnable() {
                @Override public void run() {
                    final JSONObject dpf = (tabSnap == SUB_DPF && db != null) ? db.getDpfSummaryJson(t, 0L) : null;
                    final JSONObject dtc = (tabSnap == SUB_FAULTS && db != null) ? db.getDtcSummaryJson(t, 0L) : null;
                    final JSONObject bem = (tabSnap == SUB_POWERTRAIN && db != null) ? db.getBemSohJson(t) : null;
                    final JSONObject perf = (tabSnap == SUB_PERF && db != null) ? db.getPerfSummaryJson(t) : null;
                    ui.post(new Runnable() {
                        @Override public void run() {
                            if (!isAttachedToWindow() || tabSnap != currentSub) return;
                            contentCol.removeAllViews();
                            if (tabSnap == SUB_DPF) renderDpf(t, db, dpf);
                            else if (tabSnap == SUB_FAULTS) renderFaults(t, db, dtc);
                            else if (tabSnap == SUB_POWERTRAIN) renderPowertrain(t, bem);
                            else renderPerformance(t, perf);
                        }
                    });
                }
            });
        } catch (Throwable ignored) {}
    }

    private void renderDpf(CarTelemetry t, final TripDatabase db, JSONObject dpf) {
        Context c = getContext();
        LinearLayout banner = UiKit.makeCard(c,
                t.dpfRegenActive ? 0xFF431407 : UiKit.BG_CARD,
                t.dpfRegenActive ? UiKit.ACCENT_AMBER : UiKit.BORDER_SUBTLE, 12);
        TextView bTitle = new TextView(c);
        bTitle.setText(t.dpfRegenActive ? "ACTIVE DPF REGENERATION IN PROGRESS" : ("DPF Regime: " + t.dpfThermalZone()));
        bTitle.setTextColor(t.dpfRegenActive ? UiKit.ACCENT_AMBER : UiKit.ACCENT_CYAN);
        bTitle.setTextSize(15);
        bTitle.setTypeface(Typeface.DEFAULT_BOLD);
        banner.addView(bTitle);

        TextView bSub = new TextView(c);
        String hint = !TextUtils.isEmpty(t.dpfPassiveHint) ? t.dpfPassiveHint : t.dpfAdvisorHint;
        bSub.setText(String.format(Locale.US, "Regens logged: %d  ·  Avg Interval: %.0f km  ·  %s",
                t.dpfRegenCount, t.dpfAvgIntervalKm, TextUtils.isEmpty(hint) ? "Passive monitoring active" : hint));
        bSub.setTextColor(UiKit.TEXT_SECONDARY);
        bSub.setTextSize(13);
        banner.addView(bSub);
        contentCol.addView(banner);

        LinearLayout row = new LinearLayout(c);
        row.setOrientation(HORIZONTAL);
        LayoutParams rLp = new LayoutParams(-1, -2);
        rLp.topMargin = UiKit.dp(c, 10);
        float dpfT = t.effectiveDpfTempC();
        addTileTo(row, "EXHAUST TEMP", dpfT > -40f ? String.format(Locale.US, "%.0f °C", dpfT) : "-- °C",
                "Peak: " + (t.dpfPeakTempC > -40f ? String.format(Locale.US, "%.0f°C", t.dpfPeakTempC) : "--"), UiKit.ACCENT_AMBER, true);
        addTileTo(row, "SOOT MASS", t.dpfSootMassG >= 0f ? String.format(Locale.US, "%.1f g", t.dpfSootMassG) : "-- g",
                t.dpfSootMeasuredG >= -5f ? String.format(Locale.US, "Meas %.1fg", t.dpfSootMeasuredG) : "UDS 7E0", UiKit.ACCENT_CYAN, true);
        addTileTo(row, "OIL ASH", t.dpfOilAshL >= 0f ? String.format(Locale.US, "%.3f L", t.dpfOilAshL) : "-- L",
                "Max ~0.175L", UiKit.ACCENT_PURPLE, true);
        addTileTo(row, "DIFF PRESS", t.obdDpfDiffPressKpa > -50f ? String.format(Locale.US, "%.1f kPa", t.obdDpfDiffPressKpa) : "-- kPa",
                t.dpfEstNextKmLeft >= 0 ? String.format(Locale.US, "Next ~%.0f km", t.dpfEstNextKmLeft) : "Calibrating", UiKit.ACCENT_GREEN, false);
        contentCol.addView(row, rLp);

        TextView hTitle = UiKit.makeSectionHeader(c, "AUTO-LOGGED REGENERATION HISTORY", UiKit.TEXT_SECONDARY);
        LayoutParams htLp = new LayoutParams(-1, -2);
        htLp.topMargin = UiKit.dp(c, 14);
        htLp.bottomMargin = UiKit.dp(c, 6);
        contentCol.addView(hTitle, htLp);

        JSONArray regs = dpf != null ? dpf.optJSONArray("regens") : null;
        if (regs == null || regs.length() == 0) {
            addEmptyNote("No DPF regenerations recorded yet. Cycles are detected and logged automatically.");
        } else {
            for (int i = 0; i < Math.min(20, regs.length()); i++) {
                JSONObject r = regs.optJSONObject(i);
                if (r == null) continue;
                LinearLayout card = UiKit.makeCard(c, UiKit.BG_CARD, UiKit.BORDER_SUBTLE, 10);
                LayoutParams clp = new LayoutParams(-1, -2);
                clp.bottomMargin = UiKit.dp(c, 6);
                String st = r.optString("status", "DONE");
                TextView t1 = new TextView(c);
                t1.setText(String.format(Locale.US, "%s  ·  [%s]  ·  %.1f km  ·  %d min",
                        df.format(new Date(r.optLong("startMs"))), st,
                        r.optDouble("distanceKm"), r.optLong("durationSec") / 60L));
                t1.setTextColor("COMPLETED".equals(st) ? UiKit.ACCENT_GREEN : ("INTERRUPTED".equals(st) ? UiKit.ACCENT_RED : UiKit.ACCENT_AMBER));
                t1.setTextSize(13);
                t1.setTypeface(Typeface.DEFAULT_BOLD);
                card.addView(t1);

                TextView t2 = new TextView(c);
                t2.setText(String.format(Locale.US, "Odo %.0f → %.0f km  ·  Peak %.0f°C  ·  %s",
                        r.optDouble("startOdoKm"), r.optDouble("endOdoKm"),
                        r.optDouble("peakTempC") > -40 ? r.optDouble("peakTempC") : 0.0,
                        r.optString("reason", "")));
                t2.setTextColor(UiKit.TEXT_SECONDARY);
                t2.setTextSize(12);
                card.addView(t2);
                contentCol.addView(card, clp);
            }
        }

        // Low-prominence manual fallback only for unplugged OBD edge cases
        Button btnFallback = UiKit.makeBtn(c, "Log Unplugged Past Regen", UiKit.BG_CARD_ALT, UiKit.BORDER_SUBTLE);
        btnFallback.setOnClickListener(new OnClickListener() {
            @Override public void onClick(View v) {
                if (db != null) {
                    db.markManualRegen(HeadunitMasterService.TELEMETRY, "log");
                    Toast.makeText(getContext(), "Unplugged DPF regen entry recorded", Toast.LENGTH_SHORT).show();
                    refresh(service);
                }
            }
        });
        LayoutParams fbLp = new LayoutParams(-2, UiKit.dp(c, 40));
        fbLp.topMargin = UiKit.dp(c, 6);
        contentCol.addView(btnFallback, fbLp);
    }

    private void renderFaults(final CarTelemetry t, final TripDatabase db, JSONObject dtc) {
        Context c = getContext();
        boolean hasActive = t.obdMilOn || !TextUtils.isEmpty(t.obdDtcStored) || !TextUtils.isEmpty(t.obdDtcPending);
        LinearLayout summary = UiKit.makeCard(c,
                hasActive ? 0xFF450A0A : UiKit.BG_CARD,
                hasActive ? UiKit.ACCENT_RED : UiKit.ACCENT_GREEN, 12);
        TextView st = new TextView(c);
        st.setText(hasActive ? "ACTIVE / PENDING FAULT CODES DETECTED" : "ALL SYSTEMS CLEAR — AUTO-SCAN ACTIVE");
        st.setTextColor(hasActive ? 0xFFFCA5A5 : UiKit.ACCENT_GREEN);
        st.setTextSize(15);
        st.setTypeface(Typeface.DEFAULT_BOLD);
        summary.addView(st);

        StringBuilder details = new StringBuilder();
        if (!TextUtils.isEmpty(t.obdDtcStored)) {
            details.append("Stored: ").append(DtcLookup.describeCsv(t.obdDtcStored)).append("\n");
        }
        if (!TextUtils.isEmpty(t.obdDtcPending)) {
            details.append("Pending: ").append(DtcLookup.describeCsv(t.obdDtcPending)).append("\n");
        }
        if (!TextUtils.isEmpty(t.obdDtcPermanent)) {
            details.append("Permanent: ").append(DtcLookup.describeCsv(t.obdDtcPermanent)).append("\n");
        }
        if (!TextUtils.isEmpty(t.obdFreezeFrame)) {
            details.append("Freeze-Frame: ").append(t.obdFreezeFrame).append("\n");
        }
        details.append("CAN Warnings: ").append(t.buildCanWarningsSummary())
                .append("  ·  Readiness: ").append(t.obdReadinessSummary);
        TextView sd = new TextView(c);
        sd.setText(details.toString());
        sd.setTextColor(UiKit.TEXT_PRIMARY);
        sd.setTextSize(13);
        sd.setPadding(0, UiKit.dp(c, 6), 0, 0);
        summary.addView(sd);
        contentCol.addView(summary);

        // Deliberate Parked-Only Actions (No Scan button needed — polling is automatic)
        LinearLayout actRow = new LinearLayout(c);
        actRow.setOrientation(HORIZONTAL);
        LayoutParams arLp = new LayoutParams(-1, UiKit.dp(c, 44));
        arLp.topMargin = UiKit.dp(c, 10);

        Button btnReport = UiKit.makeBtn(c, "Mechanic Report Summary", UiKit.ACCENT_BLUE, UiKit.ACCENT_CYAN);
        btnReport.setOnClickListener(new OnClickListener() {
            @Override public void onClick(View v) { showMechanicSummaryDialog(t, db); }
        });
        actRow.addView(btnReport, new LayoutParams(0, -1, 1f));

        Button btnClear = UiKit.makeBtn(c, "Clear Fault Codes (Mode 04)", 0xFF7F1D1D, UiKit.ACCENT_RED);
        btnClear.setOnClickListener(new OnClickListener() {
            @Override public void onClick(View v) {
                if (t.effectiveSpeedKmh() >= 2.0f) {
                    Toast.makeText(getContext(), "Stop vehicle before clearing fault codes", Toast.LENGTH_SHORT).show();
                    return;
                }
                new AlertDialog.Builder(getContext())
                        .setTitle("Clear OBD2 Fault Codes?")
                        .setMessage("This sends OBD2 Mode 04 to reset MIL and readiness monitors. Only clear faults after inspection.")
                        .setPositiveButton("Clear Codes", new DialogInterface.OnClickListener() {
                            @Override public void onClick(DialogInterface d, int w) {
                                if (service != null && service.getObdMonitor() != null) {
                                    service.getObdMonitor().requestClearDtcs();
                                    Toast.makeText(getContext(), "Mode 04 clear queued", Toast.LENGTH_SHORT).show();
                                }
                            }
                        })
                        .setNegativeButton("Cancel", null)
                        .show();
            }
        });
        LayoutParams clLp = new LayoutParams(0, -1, 1f);
        clLp.leftMargin = UiKit.dp(c, 8);
        actRow.addView(btnClear, clLp);
        contentCol.addView(actRow, arLp);

        TextView hTitle = UiKit.makeSectionHeader(c, "DTC & WARNING TIMELINE", UiKit.TEXT_SECONDARY);
        LayoutParams htLp = new LayoutParams(-1, -2);
        htLp.topMargin = UiKit.dp(c, 14);
        htLp.bottomMargin = UiKit.dp(c, 6);
        contentCol.addView(hTitle, htLp);

        JSONArray hist = dtc != null ? dtc.optJSONArray("history") : null;
        if (hist == null || hist.length() == 0) {
            addEmptyNote("No DTC events logged yet.");
        } else {
            for (int i = 0; i < Math.min(25, hist.length()); i++) {
                JSONObject h = hist.optJSONObject(i);
                if (h == null) continue;
                LinearLayout card = UiKit.makeCard(c, UiKit.BG_CARD, UiKit.BORDER_SUBTLE, 10);
                LayoutParams clp = new LayoutParams(-1, -2);
                clp.bottomMargin = UiKit.dp(c, 6);
                String status = h.optString("status", "");
                TextView t1 = new TextView(c);
                t1.setText(String.format(Locale.US, "%s  ·  [%s]  %s — %s",
                        df.format(new Date(h.optLong("ts"))), status,
                        h.optString("code"), h.optString("desc")));
                t1.setTextColor("CLEARED".equals(status) ? UiKit.ACCENT_GREEN : UiKit.ACCENT_AMBER);
                t1.setTextSize(13);
                t1.setTypeface(Typeface.DEFAULT_BOLD);
                card.addView(t1);

                TextView t2 = new TextView(c);
                t2.setText(String.format(Locale.US, "@ %.0f km  ·  %s  ·  %s",
                        h.optDouble("odometerKm"), h.optString("note", ""), h.optString("freezeFrame", "")));
                t2.setTextColor(UiKit.TEXT_SECONDARY);
                t2.setTextSize(12);
                card.addView(t2);
                contentCol.addView(card, clp);
            }
        }
    }

    private void renderPowertrain(CarTelemetry t, JSONObject bem) {
        Context c = getContext();
        LinearLayout r1 = new LinearLayout(c);
        r1.setOrientation(HORIZONTAL);
        addTileTo(r1, "DQ250 DSG", t.dsgOilTempC > -100f ? String.format(Locale.US, "%.0f °C", t.dsgOilTempC) : "Standby",
                t.dsgHealthSummary, UiKit.ACCENT_PURPLE, true);
        addTileTo(r1, "INJECTOR BALANCE", t.injBalanceStatus,
                TextUtils.isEmpty(t.injDevCsv) ? t.injectorStatus : t.injDevCsv, UiKit.ACCENT_CYAN, false);
        contentCol.addView(r1);

        LinearLayout r2 = new LinearLayout(c);
        r2.setOrientation(HORIZONTAL);
        LayoutParams r2Lp = new LayoutParams(-1, -2);
        r2Lp.topMargin = UiKit.dp(c, 8);
        addTileTo(r2, "VNT TURBO & BOOST", t.vntStatus,
                String.format(Locale.US, "Peak %.2f bar · %s", t.peakBoostBar, t.turboHealth), UiKit.ACCENT_GREEN, true);
        addTileTo(r2, "EGR & SWIRL FLAPS", t.egrSwirlStatus,
                String.format(Locale.US, "Rail %s · MAF %s",
                        t.obdRailBar > 0 ? String.format(Locale.US, "%.0f bar", t.obdRailBar) : "--",
                        t.obdMafGs > 0 ? String.format(Locale.US, "%.1f g/s", t.obdMafGs) : "--"), UiKit.ACCENT_AMBER, false);
        contentCol.addView(r2, r2Lp);

        LinearLayout r3 = new LinearLayout(c);
        r3.setOrientation(HORIZONTAL);
        int soh = bem != null ? bem.optInt("sohPct", t.bemSohPct) : t.bemSohPct;
        addTileTo(r3, "12V BATTERY BEM", soh >= 0 ? (soh + "% SOH") : t.bemSohSummary,
                t.glowHealthSummary + " · " + t.altStatus, soh >= 0 && soh < 65 ? UiKit.ACCENT_RED : UiKit.ACCENT_GREEN, true);
        addTileTo(r3, "INDIRECT TPMS & BRAKES", t.tpmsStatus,
                "Brake Drag: " + t.brakeDragStatus, t.tpmsDiffPct >= 1.8f ? UiKit.ACCENT_RED : UiKit.ACCENT_CYAN, false);
        contentCol.addView(r3, r2Lp);
    }

    private void renderPerformance(CarTelemetry t, JSONObject perf) {
        Context c = getContext();
        LinearLayout status = UiKit.makeCard(c, UiKit.BG_CARD, UiKit.ACCENT_CYAN, 10);
        TextView st = new TextView(c);
        st.setText("PASSIVE PERFORMANCE LOGGER: " + t.perfStatus);
        st.setTextColor(UiKit.ACCENT_CYAN);
        st.setTextSize(13);
        st.setTypeface(Typeface.DEFAULT_BOLD);
        status.addView(st);
        contentCol.addView(status);

        LinearLayout row = new LinearLayout(c);
        row.setOrientation(HORIZONTAL);
        LayoutParams rLp = new LayoutParams(-1, -2);
        rLp.topMargin = UiKit.dp(c, 10);
        addTileTo(row, "BEST 0-60", t.best060Sec > 0 ? String.format(Locale.US, "%.2f s", t.best060Sec) : "--",
                t.last060Sec > 0 ? String.format(Locale.US, "Last %.2fs", t.last060Sec) : "Auto", UiKit.ACCENT_CYAN, true);
        addTileTo(row, "BEST 0-100", t.best0100Sec > 0 ? String.format(Locale.US, "%.2f s", t.best0100Sec) : "--",
                t.last0100Sec > 0 ? String.format(Locale.US, "Last %.2fs", t.last0100Sec) : "Auto", UiKit.ACCENT_GREEN, true);
        addTileTo(row, "80-120 PASS", t.best80120Sec > 0 ? String.format(Locale.US, "%.2f s", t.best80120Sec) : "--",
                t.last80120Sec > 0 ? String.format(Locale.US, "Last %.2fs", t.last80120Sec) : "Auto", UiKit.ACCENT_AMBER, true);
        addTileTo(row, "1/4 MILE", t.bestQtrSec > 0 ? String.format(Locale.US, "%.2f s", t.bestQtrSec) : "--",
                t.bestBrakeDistM > 0 ? String.format(Locale.US, "100-0: %.1fm", t.bestBrakeDistM) : "Auto", UiKit.ACCENT_PURPLE, false);
        contentCol.addView(row, rLp);

        TextView hTitle = UiKit.makeSectionHeader(c, "RECORDED RUNS (AUTO-CAPTURED)", UiKit.TEXT_SECONDARY);
        LayoutParams htLp = new LayoutParams(-1, -2);
        htLp.topMargin = UiKit.dp(c, 14);
        htLp.bottomMargin = UiKit.dp(c, 6);
        contentCol.addView(hTitle, htLp);

        JSONArray runs = perf != null ? perf.optJSONArray("runs") : null;
        if (runs == null || runs.length() == 0) {
            addEmptyNote("No acceleration or braking runs recorded yet. Runs capture automatically on launch or 80→120 pull.");
        } else {
            for (int i = 0; i < runs.length(); i++) {
                JSONObject r = runs.optJSONObject(i);
                if (r == null) continue;
                LinearLayout card = UiKit.makeCard(c, UiKit.BG_CARD, UiKit.BORDER_SUBTLE, 10);
                LayoutParams clp = new LayoutParams(-1, -2);
                clp.bottomMargin = UiKit.dp(c, 6);
                String type = r.optString("type", "");
                TextView t1 = new TextView(c);
                t1.setText(String.format(Locale.US, "%s  ·  %.2f %s  ·  %s",
                        type, r.optDouble("timeSec"), "100-0".equals(type) ? "m" : "s",
                        df.format(new Date(r.optLong("ts")))));
                t1.setTextColor(UiKit.TEXT_PRIMARY);
                t1.setTextSize(14);
                t1.setTypeface(Typeface.DEFAULT_BOLD);
                card.addView(t1);

                TextView t2 = new TextView(c);
                t2.setText(String.format(Locale.US, "%s  ·  Peak %d RPM  ·  Boost %.2f bar",
                        r.optString("meta", ""), r.optInt("peakRpm"), r.optDouble("peakBoostBar")));
                t2.setTextColor(UiKit.TEXT_SECONDARY);
                t2.setTextSize(12);
                card.addView(t2);
                contentCol.addView(card, clp);
            }
        }
    }

    private void showMechanicSummaryDialog(CarTelemetry t, TripDatabase db) {
        StringBuilder sb = new StringBuilder();
        sb.append("VIN: ").append(TextUtils.isEmpty(t.obdVin) ? "--" : t.obdVin).append("\n");
        sb.append("Readiness: ").append(t.obdReadinessSummary).append("\n");
        sb.append("Stored DTC: ").append(TextUtils.isEmpty(t.obdDtcStored) ? "None" : DtcLookup.describeCsv(t.obdDtcStored)).append("\n");
        sb.append("Pending DTC: ").append(TextUtils.isEmpty(t.obdDtcPending) ? "None" : DtcLookup.describeCsv(t.obdDtcPending)).append("\n");
        sb.append("Freeze-Frame: ").append(TextUtils.isEmpty(t.obdFreezeFrame) ? "None" : t.obdFreezeFrame).append("\n");
        sb.append("DSG: ").append(t.dsgHealthSummary).append("\n");
        sb.append("Injectors: ").append(t.injBalanceStatus).append(" ").append(t.injDevCsv).append("\n");
        sb.append("Turbo/VNT: ").append(t.vntStatus).append("\n");
        sb.append("DPF: ").append(t.dpfRegenCount).append(" regens · Soot ").append(t.dpfSootMassG).append("g · Ash ").append(t.dpfOilAshL).append("L\n");
        sb.append("12V BEM: ").append(t.bemSohSummary).append(" · ").append(t.glowHealthSummary).append("\n");
        if (db != null) sb.append("\nWeb HTML report available on headunit :48112/api/dtc/report.html");
        new AlertDialog.Builder(getContext())
                .setTitle("Passat B7 Mechanic Diagnostic Summary")
                .setMessage(sb.toString())
                .setPositiveButton("Close", null)
                .show();
    }

    private void addTileTo(LinearLayout row, String label, String val, String sub, int color, boolean marginRight) {
        LinearLayout tile = UiKit.makeStatTile(getContext(), label, color);
        UiKit.setStatTile(tile, val, sub, color);
        LayoutParams lp = new LayoutParams(0, -2, 1f);
        if (marginRight) lp.rightMargin = UiKit.dp(getContext(), 8);
        row.addView(tile, lp);
    }

    private void addEmptyNote(String msg) {
        TextView tv = new TextView(getContext());
        tv.setText(msg);
        tv.setTextColor(UiKit.TEXT_MUTED);
        tv.setTextSize(13);
        tv.setPadding(UiKit.dp(getContext(), 8), UiKit.dp(getContext(), 16), UiKit.dp(getContext(), 8), UiKit.dp(getContext(), 16));
        contentCol.addView(tv);
    }
}
