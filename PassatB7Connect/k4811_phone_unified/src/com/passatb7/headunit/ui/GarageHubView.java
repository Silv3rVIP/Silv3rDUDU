package com.passatb7.headunit.ui;

import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.DialogInterface;
import android.graphics.Typeface;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import com.passatb7.headunit.CarTelemetry;
import com.passatb7.headunit.DrivingCalendarView;
import com.passatb7.headunit.HeadunitMasterService;
import com.passatb7.headunit.TripDatabase;
import com.passatb7.headunit.UiKit;
import com.passatb7.shared.FuelCalcBinder;
import com.passatb7.shared.SharedFuelStationFinder;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Administrative & Ownership Hub (Trips, Fuel Receipts, Maintenance & Vehicle Folder).
 * All structured manual inputs live here — completely separated from the live Drive screen.
 */
public final class GarageHubView extends LinearLayout {
    public static final int SUB_TRIPS = 0;
    public static final int SUB_REFUELS = 1;
    public static final int SUB_SERVICE = 2;
    public static final int SUB_FOLDER = 3;

    private final Button[] subBtns = new Button[4];
    private final LinearLayout contentCol;
    private final DrivingCalendarView calendarView;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final ExecutorService bgExec = Executors.newSingleThreadExecutor();
    private final SimpleDateFormat df = new SimpleDateFormat("dd.MM.yy HH:mm", Locale.getDefault());

    private int currentSub = SUB_TRIPS;
    private HeadunitMasterService service;

    public void shutdown() {
        bgExec.shutdownNow();
        ui.removeCallbacksAndMessages(null);
    }

    public GarageHubView(Context ctx) {
        super(ctx);
        setOrientation(VERTICAL);
        setPadding(UiKit.dp(ctx, 12), UiKit.dp(ctx, 10), UiKit.dp(ctx, 12), UiKit.dp(ctx, 10));
        setBackground(UiKit.roundRect(ctx, UiKit.BG_PANEL, 16f, UiKit.BORDER_SUBTLE, 1f));

        LinearLayout tabBar = new LinearLayout(ctx);
        tabBar.setOrientation(HORIZONTAL);
        String[] titles = {"Calendar & Trips", "Refuels & Fuel", "Service & Expenses", "Vehicle Folder"};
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

        calendarView = new DrivingCalendarView(ctx);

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
        if (db == null) return;
        final int tabSnap = currentSub;

        if (bgExec.isShutdown()) return;
        try {
            bgExec.execute(new Runnable() {
                @Override public void run() {
                    final TripDatabase.GarageSummary gSum = db.getGarageSummary(t);
                    final TripDatabase.ActiveTripSummary aSum = db.getSummary(t);
                    final JSONObject gar = db.getGarageJson(t);
                    final JSONArray trips = tabSnap == SUB_TRIPS ? db.listTripsJson(200) : null;
                    final JSONArray stations = tabSnap == SUB_REFUELS ? db.getStationRankingJson() : null;
                    final JSONObject svcList = tabSnap == SUB_SERVICE ? db.listServiceChecklistJson(t) : null;
                    final JSONObject tires = tabSnap == SUB_FOLDER ? db.getTiresJson() : null;
                    final JSONObject docs = tabSnap == SUB_FOLDER ? db.getDocsJson() : null;
                    final JSONArray zones = tabSnap == SUB_FOLDER ? db.listGeofencesJson() : null;
                    final JSONArray drivers = tabSnap == SUB_FOLDER ? db.listDriversJson() : null;

                    ui.post(new Runnable() {
                        @Override public void run() {
                            if (!isAttachedToWindow() || tabSnap != currentSub) return;
                            contentCol.removeAllViews();
                            if (tabSnap == SUB_TRIPS) renderTrips(t, db, gSum, aSum, gar, trips);
                            else if (tabSnap == SUB_REFUELS) renderRefuels(t, db, gSum, gar, stations);
                            else if (tabSnap == SUB_SERVICE) renderService(t, db, gSum, gar, svcList);
                            else renderFolder(t, db, gar, tires, docs, zones, drivers);
                        }
                    });
                }
            });
        } catch (Throwable ignored) {}
    }

    private void renderTrips(final CarTelemetry t, final TripDatabase db,
                             TripDatabase.GarageSummary g, TripDatabase.ActiveTripSummary aSum,
                             JSONObject gar, JSONArray trips) {
        Context c = getContext();
        double calOdo = g.latestOdometerKm;
        if (aSum != null && aSum.bestOdoKm > calOdo) calOdo = aSum.bestOdoKm;
        if (t.canTotalMileageKm > calOdo) calOdo = t.canTotalMileageKm;
        calendarView.setData(
                trips,
                gar != null ? gar.optJSONArray("refuels") : null,
                gar != null ? gar.optJSONArray("expenses") : null,
                calOdo,
                t.currencySymbol);
        if (calendarView.getParent() instanceof LinearLayout) {
            ((LinearLayout) calendarView.getParent()).removeView(calendarView);
        }
        LayoutParams calLp = new LayoutParams(-1, -2);
        calLp.bottomMargin = UiKit.dp(c, 10);
        contentCol.addView(calendarView, calLp);

        LinearLayout hdr = new LinearLayout(c);
        hdr.setOrientation(HORIZONTAL);
        hdr.setGravity(Gravity.CENTER_VERTICAL);
        TextView title = UiKit.makeSectionHeader(c, "RECORDED TRIPS (TAP TO TAG OR INSPECT)", UiKit.TEXT_SECONDARY);
        hdr.addView(title, new LayoutParams(0, -2, 1f));

        Button btnCsv = UiKit.makeBtn(c, "Export Reimburse CSV", UiKit.BG_CARD_ALT, UiKit.BORDER_SUBTLE);
        btnCsv.setOnClickListener(new OnClickListener() {
            @Override public void onClick(View v) { showCsvExportDialog(db, t); }
        });
        hdr.addView(btnCsv, new LayoutParams(-2, UiKit.dp(c, 40)));
        contentCol.addView(hdr);

        if (trips == null || trips.length() == 0) {
            addEmpty("No trips recorded yet. Drives start and save automatically.");
            return;
        }
        int shown = 0;
        for (int i = 0; i < trips.length() && shown < 40; i++) {
            final JSONObject o = trips.optJSONObject(i);
            if (o == null) continue;
            shown++;
            LinearLayout card = UiKit.makeCard(c, UiKit.BG_CARD,
                    o.optBoolean("active") ? UiKit.ACCENT_GREEN : UiKit.BORDER_SUBTLE, 10);
            LayoutParams clp = new LayoutParams(-1, -2);
            clp.topMargin = UiKit.dp(c, 6);

            String tag = o.optString("tag", "");
            boolean isImp = "Import".equalsIgnoreCase(o.optString("odoSource", ""));
            TextView t1 = new TextView(c);
            t1.setText(isImp
                    ? String.format(Locale.US, "%s  ·  [Import]  %.1f km", df.format(new Date(o.optLong("startMs"))), o.optDouble("distanceKm"))
                    : String.format(Locale.US, "#%d  ·  %s  ·  %.2f km  ·  %.1f L/100%s",
                            o.optLong("id"), df.format(new Date(o.optLong("startMs"))),
                            o.optDouble("distanceKm"), o.optDouble("avgFuel"),
                            TextUtils.isEmpty(tag) ? "" : ("  [" + tag + "]")));
            t1.setTextColor(UiKit.TEXT_PRIMARY);
            t1.setTextSize(13);
            t1.setTypeface(Typeface.DEFAULT_BOLD);
            card.addView(t1);

            if (!isImp) {
                TextView t2 = new TextView(c);
                t2.setText(String.format(Locale.US, "Odo %.0f → %.0f km  ·  Drive %dm (%.2fL) / Idle %dm (%.2fL)  ·  Eco %d/100",
                        o.optDouble("startOdoKm"), o.optDouble("endOdoKm"),
                        o.optLong("driveSec") / 60L, o.optDouble("driveFuelL"),
                        o.optLong("idleSec") / 60L, o.optDouble("idleFuelL"),
                        o.optInt("drivingScore", 100)));
                t2.setTextColor(UiKit.TEXT_SECONDARY);
                t2.setTextSize(12);
                card.addView(t2);
                card.setOnClickListener(new OnClickListener() {
                    @Override public void onClick(View v) { showTripActionDialog(db, o); }
                });
            }
            contentCol.addView(card, clp);
        }
    }

    private void renderRefuels(final CarTelemetry t, final TripDatabase db,
                               TripDatabase.GarageSummary g, JSONObject gar, JSONArray stations) {
        Context c = getContext();
        String sym = t.currencySymbol;

        LinearLayout topRow = new LinearLayout(c);
        topRow.setOrientation(HORIZONTAL);
        Button btnAdd = UiKit.makeBtn(c, "+ Log Fuel Receipt", UiKit.ACCENT_GREEN, 0xFF34D399);
        btnAdd.setOnClickListener(new OnClickListener() {
            @Override public void onClick(View v) { showRefuelModal(db, t, null); }
        });
        topRow.addView(btnAdd, new LayoutParams(0, UiKit.dp(c, 46), 1f));
        contentCol.addView(topRow);

        // Check for Auto-Detected unreviewed refuels
        JSONArray refs = gar != null ? gar.optJSONArray("refuels") : null;
        if (refs != null) {
            for (int i = 0; i < Math.min(3, refs.length()); i++) {
                final JSONObject r = refs.optJSONObject(i);
                if (r != null && "Auto-Detected".equalsIgnoreCase(r.optString("station", ""))) {
                    LinearLayout banner = UiKit.makeCard(c, 0xFF1E3A8A, UiKit.ACCENT_CYAN, 10);
                    LayoutParams blp = new LayoutParams(-1, -2);
                    blp.topMargin = UiKit.dp(c, 8);
                    TextView bt = new TextView(c);
                    bt.setText(String.format(Locale.US, "Auto-Detected Fill: %.1f L @ %.0f km — Tap to add station & receipt price",
                            r.optDouble("liters"), r.optDouble("odometerKm")));
                    bt.setTextColor(0xFFFFFFFF);
                    bt.setTextSize(13);
                    bt.setTypeface(Typeface.DEFAULT_BOLD);
                    banner.addView(bt);
                    banner.setOnClickListener(new OnClickListener() {
                        @Override public void onClick(View v) { showRefuelModal(db, t, r); }
                    });
                    contentCol.addView(banner, blp);
                    break;
                }
            }
        }

        LinearLayout kpis = new LinearLayout(c);
        kpis.setOrientation(HORIZONTAL);
        LayoutParams klp = new LayoutParams(-1, -2);
        klp.topMargin = UiKit.dp(c, 10);
        addTile(kpis, "REAL ECONOMY", g.avgL100 > 0 ? String.format(Locale.US, "%.2f L/100", g.avgL100) : "--",
                g.fuelCostPer100Km > 0 ? String.format(Locale.US, "%.2f %s/100km", g.fuelCostPer100Km, sym) : "", UiKit.ACCENT_GREEN, true);
        addTile(kpis, "TOTAL FUEL", String.format(Locale.US, "%.1f L", g.totalLiters),
                String.format(Locale.US, "%d fills · %.2f %s", g.refuelCount, g.totalFuelCost, sym), UiKit.ACCENT_CYAN, true);
        addTile(kpis, "TOTAL COST / KM", g.totalCostPerKm > 0 ? String.format(Locale.US, "%.2f %s/km", g.totalCostPerKm, sym) : "--",
                "Fuel + Service", UiKit.ACCENT_AMBER, false);
        contentCol.addView(kpis, klp);

        if (stations != null && stations.length() > 0) {
            TextView stHdr = UiKit.makeSectionHeader(c, "FUEL STATION RANKING", UiKit.TEXT_SECONDARY);
            LayoutParams shLp = new LayoutParams(-1, -2);
            shLp.topMargin = UiKit.dp(c, 12);
            shLp.bottomMargin = UiKit.dp(c, 4);
            contentCol.addView(stHdr, shLp);
            for (int i = 0; i < Math.min(5, stations.length()); i++) {
                JSONObject s = stations.optJSONObject(i);
                if (s == null) continue;
                TextView row = new TextView(c);
                row.setText(String.format(Locale.US, "• %s  —  %d fills  ·  Avg %.3f %s/L  ·  %s L/100",
                        s.optString("station"), s.optInt("fills"), s.optDouble("avgPricePerL"), sym,
                        s.optDouble("avgL100") > 0 ? String.format(Locale.US, "%.2f", s.optDouble("avgL100")) : "--"));
                row.setTextColor(UiKit.TEXT_SECONDARY);
                row.setTextSize(12);
                row.setPadding(UiKit.dp(c, 4), UiKit.dp(c, 2), UiKit.dp(c, 4), UiKit.dp(c, 2));
                contentCol.addView(row);
            }
        }

        TextView lh = UiKit.makeSectionHeader(c, "FUEL RECEIPT LEDGER", UiKit.TEXT_SECONDARY);
        LayoutParams lhp = new LayoutParams(-1, -2);
        lhp.topMargin = UiKit.dp(c, 12);
        lhp.bottomMargin = UiKit.dp(c, 6);
        contentCol.addView(lh, lhp);

        if (refs == null || refs.length() == 0) {
            addEmpty("No fuel receipts logged yet.");
            return;
        }
        for (int i = 0; i < refs.length(); i++) {
            final JSONObject r = refs.optJSONObject(i);
            if (r == null) continue;
            LinearLayout card = UiKit.makeCard(c, UiKit.BG_CARD, UiKit.BORDER_SUBTLE, 10);
            LayoutParams clp = new LayoutParams(-1, -2);
            clp.bottomMargin = UiKit.dp(c, 6);
            TextView t1 = new TextView(c);
            double l100 = r.optDouble("calcL100", 0.0);
            t1.setText(String.format(Locale.US, "%s  ·  %.2f L  ·  %.2f %s%s",
                    df.format(new Date(r.optLong("ts"))), r.optDouble("liters"), r.optDouble("totalCost"), sym,
                    l100 > 0 ? String.format(Locale.US, "  (%.2f L/100)", l100) : ""));
            t1.setTextColor(UiKit.TEXT_PRIMARY);
            t1.setTextSize(13);
            t1.setTypeface(Typeface.DEFAULT_BOLD);
            card.addView(t1);

            TextView t2 = new TextView(c);
            t2.setText(String.format(Locale.US, "Odo %.0f km  ·  %s  ·  %.3f %s/L  ·  %s",
                    r.optDouble("odometerKm"),
                    TextUtils.isEmpty(r.optString("station")) ? "Station --" : r.optString("station"),
                    r.optDouble("pricePerL"), sym, r.optString("notes", "")));
            t2.setTextColor(UiKit.TEXT_SECONDARY);
            t2.setTextSize(12);
            card.addView(t2);

            card.setOnClickListener(new OnClickListener() {
                @Override public void onClick(View v) {
                    new AlertDialog.Builder(getContext())
                            .setTitle("Fuel Receipt")
                            .setMessage(String.format(Locale.US, "%.2f L @ %.0f km\nCost: %.2f %s\nStation: %s",
                                    r.optDouble("liters"), r.optDouble("odometerKm"), r.optDouble("totalCost"),
                                    t.currencySymbol, r.optString("station")))
                            .setPositiveButton("Edit / Replace", new DialogInterface.OnClickListener() {
                                @Override public void onClick(DialogInterface d, int w) { showRefuelModal(db, t, r); }
                            })
                            .setNeutralButton("Delete", new DialogInterface.OnClickListener() {
                                @Override public void onClick(DialogInterface d, int w) {
                                    db.deleteRefuel(r.optLong("id"));
                                    refresh(service);
                                }
                            })
                            .setNegativeButton("Close", null)
                            .show();
                }
            });
            contentCol.addView(card, clp);
        }
    }

    private void renderService(final CarTelemetry t, final TripDatabase db,
                               TripDatabase.GarageSummary g, JSONObject gar, JSONObject svcList) {
        Context c = getContext();
        String sym = t.currencySymbol;

        LinearLayout topBtns = new LinearLayout(c);
        topBtns.setOrientation(HORIZONTAL);
        Button btnExp = UiKit.makeBtn(c, "+ Add Service / Expense", UiKit.ACCENT_BLUE, UiKit.ACCENT_CYAN);
        btnExp.setOnClickListener(new OnClickListener() {
            @Override public void onClick(View v) { showExpenseModal(db, t); }
        });
        topBtns.addView(btnExp, new LayoutParams(0, UiKit.dp(c, 46), 1f));

        Button btnParts = UiKit.makeBtn(c, "OEM Parts & Torque Specs", UiKit.BG_CARD_ALT, UiKit.BORDER_SUBTLE);
        btnParts.setOnClickListener(new OnClickListener() {
            @Override public void onClick(View v) { showOemPartsDialog(db); }
        });
        LayoutParams plp = new LayoutParams(0, UiKit.dp(c, 46), 1f);
        plp.leftMargin = UiKit.dp(c, 8);
        topBtns.addView(btnParts, plp);
        contentCol.addView(topBtns);

        TextView chkHdr = UiKit.makeSectionHeader(c, "SCHEDULED MAINTENANCE CHECKLIST (TAP ITEM TO MARK DONE)", UiKit.ACCENT_CYAN);
        LayoutParams chLp = new LayoutParams(-1, -2);
        chLp.topMargin = UiKit.dp(c, 12);
        chLp.bottomMargin = UiKit.dp(c, 6);
        contentCol.addView(chkHdr, chLp);

        JSONArray items = svcList != null ? svcList.optJSONArray("items") : null;
        if (items != null && items.length() > 0) {
            for (int i = 0; i < items.length(); i++) {
                final JSONObject it = items.optJSONObject(i);
                if (it == null) continue;
                double leftKm = it.optDouble("kmLeft", -999999.0);
                boolean dueSoon = leftKm > -900000.0 && leftKm <= 1500.0;
                LinearLayout card = UiKit.makeCard(c, UiKit.BG_CARD, dueSoon ? UiKit.ACCENT_AMBER : UiKit.BORDER_SUBTLE, 10);
                LayoutParams clp = new LayoutParams(-1, -2);
                clp.bottomMargin = UiKit.dp(c, 6);
                TextView t1 = new TextView(c);
                String leftStr = leftKm > -900000.0 ? String.format(Locale.US, "%.0f km left", leftKm) : ("Every " + Math.round(it.optDouble("intervalKm")) + " km");
                t1.setText(it.optString("title") + "  ·  " + leftStr);
                t1.setTextColor(dueSoon ? UiKit.ACCENT_AMBER : UiKit.TEXT_PRIMARY);
                t1.setTextSize(13);
                t1.setTypeface(Typeface.DEFAULT_BOLD);
                card.addView(t1);
                TextView t2 = new TextView(c);
                t2.setText(String.format(Locale.US, "Last @ %.0f km  ·  Next @ %.0f km  ·  Due %s",
                        it.optDouble("lastOdoKm"), it.optDouble("nextDueKm"), it.optString("dueDate", "--")));
                t2.setTextColor(UiKit.TEXT_SECONDARY);
                t2.setTextSize(12);
                card.addView(t2);
                card.setOnClickListener(new OnClickListener() {
                    @Override public void onClick(View v) { showMarkServiceDoneModal(db, t, it); }
                });
                contentCol.addView(card, clp);
            }
        }

        TextView exHdr = UiKit.makeSectionHeader(c, String.format(Locale.US, "EXPENSE HISTORY (TOTAL %.2f %s)", g.totalServiceCost, sym), UiKit.TEXT_SECONDARY);
        LayoutParams ehLp = new LayoutParams(-1, -2);
        ehLp.topMargin = UiKit.dp(c, 12);
        ehLp.bottomMargin = UiKit.dp(c, 6);
        contentCol.addView(exHdr, ehLp);

        JSONArray exps = gar != null ? gar.optJSONArray("expenses") : null;
        if (exps == null || exps.length() == 0) {
            addEmpty("No service or expense entries logged yet.");
            return;
        }
        for (int i = 0; i < exps.length(); i++) {
            final JSONObject e = exps.optJSONObject(i);
            if (e == null) continue;
            LinearLayout card = UiKit.makeCard(c, UiKit.BG_CARD, UiKit.BORDER_SUBTLE, 10);
            LayoutParams clp = new LayoutParams(-1, -2);
            clp.bottomMargin = UiKit.dp(c, 6);
            TextView t1 = new TextView(c);
            t1.setText(String.format(Locale.US, "[%s] %s  ·  %.2f %s",
                    e.optString("category"), e.optString("title"), e.optDouble("cost"), sym));
            t1.setTextColor(UiKit.TEXT_PRIMARY);
            t1.setTextSize(13);
            t1.setTypeface(Typeface.DEFAULT_BOLD);
            card.addView(t1);
            TextView t2 = new TextView(c);
            t2.setText(String.format(Locale.US, "%s  ·  Odo %.0f km  ·  %s",
                    df.format(new Date(e.optLong("ts"))), e.optDouble("odometerKm"), e.optString("notes", "")));
            t2.setTextColor(UiKit.TEXT_SECONDARY);
            t2.setTextSize(12);
            card.addView(t2);
            card.setOnClickListener(new OnClickListener() {
                @Override public void onClick(View v) {
                    new AlertDialog.Builder(getContext())
                            .setTitle(e.optString("title"))
                            .setMessage(String.format(Locale.US, "Category: %s\nCost: %.2f %s\nOdometer: %.0f km\nNotes: %s",
                                    e.optString("category"), e.optDouble("cost"), t.currencySymbol, e.optDouble("odometerKm"), e.optString("notes")))
                            .setNeutralButton("Delete", new DialogInterface.OnClickListener() {
                                @Override public void onClick(DialogInterface d, int w) {
                                    db.deleteExpense(e.optLong("id"));
                                    refresh(service);
                                }
                            })
                            .setPositiveButton("Close", null)
                            .show();
                }
            });
            contentCol.addView(card, clp);
        }
    }

    private void renderFolder(final CarTelemetry t, final TripDatabase db, JSONObject gar,
                              final JSONObject tires, final JSONObject docs, JSONArray zones, JSONArray drivers) {
        Context c = getContext();
        final JSONObject prof = gar != null ? gar.optJSONObject("vehicleProfile") : db.getVehicleProfileJson();

        // 1. Vehicle Profile Card
        LinearLayout profCard = UiKit.makeCard(c, UiKit.BG_CARD, UiKit.BORDER_SUBTLE, 12);
        profCard.addView(UiKit.makeSectionHeader(c, "VEHICLE IDENTITY & OWNERSHIP", UiKit.ACCENT_CYAN));
        TextView pTxt = new TextView(c);
        pTxt.setText(String.format(Locale.US, "%s (%s)\nPlate: %s  ·  VIN: %s\nEngine: %s  ·  Purchase: %.0f km",
                prof.optString("makeModel"), prof.optString("year"),
                prof.optString("plate", "--"), prof.optString("vin", TextUtils.isEmpty(t.obdVin) ? "--" : t.obdVin),
                prof.optString("engineCode"), prof.optDouble("purchaseOdoKm", 0.0)));
        pTxt.setTextColor(UiKit.TEXT_PRIMARY);
        pTxt.setTextSize(13);
        pTxt.setPadding(0, UiKit.dp(c, 4), 0, UiKit.dp(c, 8));
        profCard.addView(pTxt);
        Button btnEditProf = UiKit.makeBtn(c, "Edit Vehicle Profile", UiKit.BG_CARD_ALT, UiKit.BORDER_SUBTLE);
        btnEditProf.setOnClickListener(new OnClickListener() {
            @Override public void onClick(View v) { showVehicleProfileModal(db, prof); }
        });
        profCard.addView(btnEditProf);
        contentCol.addView(profCard);

        // 2. Tires & Seasonal Swap Card
        LinearLayout tireCard = UiKit.makeCard(c, UiKit.BG_CARD,
                (tires != null && tires.optBoolean("winterLawDue")) ? UiKit.ACCENT_AMBER : UiKit.BORDER_SUBTLE, 12);
        LayoutParams tlp = new LayoutParams(-1, -2);
        tlp.topMargin = UiKit.dp(c, 8);
        tireCard.addView(UiKit.makeSectionHeader(c, "TIRES & SEASONAL LAW", UiKit.ACCENT_GREEN));
        final String actSet = tires != null ? tires.optString("activeSet", "Summer") : "Summer";
        TextView tTxt = new TextView(c);
        tTxt.setText(String.format(Locale.US, "Active: %s  ·  Summer: %.0f km (%.1fmm)  ·  Winter: %.0f km (%.1fmm)\n%s",
                actSet,
                tires != null ? tires.optDouble("summerKm") : 0.0, tires != null ? tires.optDouble("summerTreadMm") : 6.5,
                tires != null ? tires.optDouble("winterKm") : 0.0, tires != null ? tires.optDouble("winterTreadMm") : 7.0,
                tires != null ? tires.optString("winterLawHint") : ""));
        tTxt.setTextColor(UiKit.TEXT_PRIMARY);
        tTxt.setTextSize(13);
        tTxt.setPadding(0, UiKit.dp(c, 4), 0, UiKit.dp(c, 8));
        tireCard.addView(tTxt);
        Button btnSwap = UiKit.makeBtn(c, "Swap to " + ("Summer".equalsIgnoreCase(actSet) ? "Winter" : "Summer") + " Set",
                UiKit.ACCENT_BLUE, UiKit.ACCENT_CYAN);
        btnSwap.setOnClickListener(new OnClickListener() {
            @Override public void onClick(View v) {
                try {
                    JSONObject in = new JSONObject();
                    in.put("activeSet", "Summer".equalsIgnoreCase(actSet) ? "Winter" : "Summer");
                    db.saveTiresJson(in, t);
                    refresh(service);
                } catch (Throwable ignored) {}
            }
        });
        tireCard.addView(btnSwap);
        contentCol.addView(tireCard, tlp);

        // 3. Documents & Vignettes Card
        LinearLayout docCard = UiKit.makeCard(c, UiKit.BG_CARD, UiKit.BORDER_SUBTLE, 12);
        docCard.addView(UiKit.makeSectionHeader(c, "DOCUMENTS, GREEN CARD & VIGNETTES", UiKit.ACCENT_AMBER));
        TextView dTxt = new TextView(c);
        dTxt.setText(String.format(Locale.US, "Registration: %s (%d d)  ·  Green Card: %s (%d d)\nVignette (%s): %s  ·  Notes: %s",
                docs != null ? docs.optString("regExpiry") : "--", docs != null ? docs.optLong("regDaysLeft") : 0L,
                docs != null ? docs.optString("greenCardExpiry") : "--", docs != null ? docs.optLong("greenCardDaysLeft") : 0L,
                docs != null ? docs.optString("vignetteCountry") : "--",
                docs != null ? docs.optString("vignetteExpiry") : "None",
                docs != null ? docs.optString("serviceBookNotes") : ""));
        dTxt.setTextColor(UiKit.TEXT_PRIMARY);
        dTxt.setTextSize(13);
        dTxt.setPadding(0, UiKit.dp(c, 4), 0, UiKit.dp(c, 8));
        docCard.addView(dTxt);
        Button btnEditDocs = UiKit.makeBtn(c, "Edit Document & Vignette Dates", UiKit.BG_CARD_ALT, UiKit.BORDER_SUBTLE);
        btnEditDocs.setOnClickListener(new OnClickListener() {
            @Override public void onClick(View v) { showDocsModal(db, docs); }
        });
        docCard.addView(btnEditDocs);
        contentCol.addView(docCard, tlp);

        // 4. Quick Actions Row: Geofences, Hazards, Driver Profiles
        LinearLayout qRow = new LinearLayout(c);
        qRow.setOrientation(HORIZONTAL);
        Button bZone = UiKit.makeBtn(c, "Add GPS Geofence (" + (zones != null ? zones.length() : 0) + ")", UiKit.BG_CARD_ALT, UiKit.BORDER_SUBTLE);
        bZone.setOnClickListener(new OnClickListener() {
            @Override public void onClick(View v) { showAddGeofenceModal(db, t); }
        });
        qRow.addView(bZone, new LayoutParams(0, UiKit.dp(c, 44), 1f));

        Button bDrv = UiKit.makeBtn(c, "Driver Profiles (" + (drivers != null ? drivers.length() : 0) + ")", UiKit.BG_CARD_ALT, UiKit.BORDER_SUBTLE);
        bDrv.setOnClickListener(new OnClickListener() {
            @Override public void onClick(View v) { showAddDriverModal(db, t); }
        });
        LayoutParams dlp = new LayoutParams(0, UiKit.dp(c, 44), 1f);
        dlp.leftMargin = UiKit.dp(c, 8);
        qRow.addView(bDrv, dlp);
        contentCol.addView(qRow, tlp);
    }

    // ---- Structured Modals ----

    private void showRefuelModal(final TripDatabase db, final CarTelemetry t, final JSONObject existing) {
        final Context c = getContext();
        LinearLayout box = makeModalCol(c);
        final JSONObject gar = db.getGarageJson(t);
        final JSONArray refsHist = gar != null ? gar.optJSONArray("refuels") : new JSONArray();
        TripDatabase.ActiveTripSummary aSum = db.getSummary(t);
        double curOdo = Math.max(t.canTotalMileageKm, Math.max(db.getGarageSummary(t).latestOdometerKm, aSum != null ? aSum.bestOdoKm : 0.0));
        double initOdo = existing != null && existing.optDouble("odometerKm", 0.0) > 0
                ? existing.optDouble("odometerKm") : curOdo;
        String initLit = existing != null && existing.optDouble("liters", 0.0) > 0
                ? String.format(Locale.US, "%.2f", existing.optDouble("liters")) : "";
        String initPpl = existing != null && existing.optDouble("pricePerL", 0.0) > 0
                ? String.format(Locale.US, "%.3f", existing.optDouble("pricePerL"))
                : String.format(Locale.US, "%.2f", t.defaultFuelPrice);
        String initTot = existing != null && existing.optDouble("totalCost", 0.0) > 0
                ? String.format(Locale.US, "%.2f", existing.optDouble("totalCost")) : "";
        String initStation = existing != null && !"Auto-Detected".equalsIgnoreCase(existing.optString("station"))
                ? existing.optString("station") : "";

        final EditText etOdo = addField(box, "Odometer (km)", initOdo > 0 ? String.valueOf(Math.round(initOdo)) : "", InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL);
        final EditText etLit = addField(box, "Liters (auto if Price & Total entered)", initLit, InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL);
        final EditText etPpl = addField(box, "Price / L (" + t.currencySymbol + ")", initPpl, InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL);
        final EditText etTot = addField(box, "Total Cost (" + t.currencySymbol + " — auto if Liters & Price entered)", initTot, InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL);

        TextView tvPreview = new TextView(c);
        tvPreview.setTextSize(12);
        tvPreview.setTypeface(Typeface.DEFAULT_BOLD);
        tvPreview.setPadding(0, UiKit.dp(c, 6), 0, UiKit.dp(c, 4));
        box.addView(tvPreview);

        LinearLayout stRow = new LinearLayout(c);
        stRow.setOrientation(HORIZONTAL);
        stRow.setGravity(Gravity.BOTTOM);
        final EditText etStation = new EditText(c);
        etStation.setHint("Station (auto-detect or tap chip)");
        etStation.setText(initStation);
        etStation.setInputType(InputType.TYPE_CLASS_TEXT);
        etStation.setSingleLine(true);
        stRow.addView(etStation, new LayoutParams(0, -2, 1f));
        Button btnNearest = UiKit.makeBtn(c, "📍 Nearest", 0xFF1E3A8A, UiKit.ACCENT_CYAN);
        LayoutParams bnLp = new LayoutParams(-2, UiKit.dp(c, 40));
        bnLp.leftMargin = UiKit.dp(c, 8);
        stRow.addView(btnNearest, bnLp);
        box.addView(stRow);

        final TextView tvStHint = new TextView(c);
        tvStHint.setTextColor(UiKit.TEXT_SECONDARY);
        tvStHint.setTextSize(11);
        tvStHint.setPadding(0, UiKit.dp(c, 4), 0, UiKit.dp(c, 4));
        box.addView(tvStHint);

        HorizontalScrollView chipScroll = new HorizontalScrollView(c);
        chipScroll.setHorizontalScrollBarEnabled(false);
        final LinearLayout chipsRow = new LinearLayout(c);
        chipsRow.setOrientation(HORIZONTAL);
        chipScroll.addView(chipsRow);
        box.addView(chipScroll, new LayoutParams(-1, -2));

        final EditText etNotes = addField(box, "Notes", existing != null ? existing.optString("notes") : "", InputType.TYPE_CLASS_TEXT);
        final CheckBox cbFull = new CheckBox(c);
        cbFull.setText("Full Tank Fill");
        cbFull.setChecked(existing == null || existing.optBoolean("fullTank", true));
        box.addView(cbFull);

        double prevFullOdo = 0.0;
        long exId = existing != null ? existing.optLong("id", -1L) : -1L;
        if (refsHist != null) {
            for (int i = 0; i < refsHist.length(); i++) {
                JSONObject r = refsHist.optJSONObject(i);
                if (r == null || (exId > 0 && r.optLong("id", -1L) == exId)) continue;
                if (r.optBoolean("fullTank", true) && r.optDouble("odometerKm", 0.0) > prevFullOdo) {
                    prevFullOdo = r.optDouble("odometerKm", 0.0);
                }
            }
        }
        FuelCalcBinder.attach(etLit, etPpl, etTot, etOdo, cbFull, tvPreview,
                t.currencySymbol, prevFullOdo, etLit.getCurrentTextColor(), UiKit.ACCENT_GREEN);

        final Runnable runStationLookup = new Runnable() {
            @Override public void run() {
                tvStHint.setText("Finding nearest gas station...");
                SharedFuelStationFinder.findStationsAsync(c, t.lat, t.lon, refsHist, false,
                        new SharedFuelStationFinder.Callback() {
                            @Override public void onResult(SharedFuelStationFinder.LookupResult res) {
                                chipsRow.removeAllViews();
                                List<SharedFuelStationFinder.StationCandidate> items = res.stations;
                                for (int i = 0; i < items.size(); i++) {
                                    final SharedFuelStationFinder.StationCandidate sc = items.get(i);
                                    Button b = UiKit.makeBtn(c, sc.displayChip(),
                                            sc.fromMap && i == 0 ? 0xFF065F46 : 0xFF1E293B, UiKit.BORDER_SUBTLE);
                                    b.setTextSize(11);
                                    b.setOnClickListener(new OnClickListener() {
                                        @Override public void onClick(View v) {
                                            etStation.setText(sc.name);
                                            etStation.setSelection(sc.name.length());
                                        }
                                    });
                                    LayoutParams lp = new LayoutParams(-2, UiKit.dp(c, 34));
                                    if (i > 0) lp.leftMargin = UiKit.dp(c, 6);
                                    chipsRow.addView(b, lp);
                                }
                                String curSt = etStation.getText().toString().trim();
                                SharedFuelStationFinder.StationCandidate top = items.isEmpty() ? null : items.get(0);
                                if ((curSt.isEmpty() || "Auto-Detected".equalsIgnoreCase(curSt))
                                        && top != null && top.fromMap && top.distanceM <= 2000.0) {
                                    etStation.setText(top.name);
                                    tvStHint.setText("Auto-selected nearest: " + top.displayChip());
                                } else if (top != null && top.fromMap) {
                                    tvStHint.setText("Nearest: " + top.displayChip() + " · tap chip to fill");
                                } else if (!items.isEmpty()) {
                                    tvStHint.setText("Recent stations — tap chip to fill");
                                } else {
                                    tvStHint.setText("Waiting for GPS or enter station name");
                                }
                            }
                        });
            }
        };
        btnNearest.setOnClickListener(new OnClickListener() {
            @Override public void onClick(View v) { runStationLookup.run(); }
        });
        runStationLookup.run();

        ScrollView sv = new ScrollView(c);
        sv.addView(box);
        new AlertDialog.Builder(c)
                .setTitle(existing != null ? "Review / Edit Fuel Receipt" : "Log Fuel Receipt")
                .setView(sv)
                .setPositiveButton("Save", new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface d, int w) {
                        double odo = parseD(etOdo.getText().toString(), 0);
                        double[] resolved = FuelCalcBinder.resolveRefuelTriple(
                                parseD(etLit.getText().toString(), 0),
                                parseD(etPpl.getText().toString(), 0),
                                parseD(etTot.getText().toString(), 0));
                        double lit = resolved[0], ppl = resolved[1], tot = resolved[2];
                        if (lit <= 0.1 && tot <= 0.1) {
                            Toast.makeText(getContext(), "Enter liters or total cost", Toast.LENGTH_SHORT).show();
                            return;
                        }
                        if (ppl > 0.2) t.defaultFuelPrice = (float) ppl;
                        if (existing != null) db.deleteRefuel(existing.optLong("id"));
                        long ts = existing != null && existing.optLong("ts") > 0 ? existing.optLong("ts") : System.currentTimeMillis();
                        db.addRefuelAt(ts, odo, lit, ppl, tot, cbFull.isChecked(), "Diesel",
                                etStation.getText().toString().trim(), etNotes.getText().toString().trim());
                        refresh(service);
                    }
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void showExpenseModal(final TripDatabase db, final CarTelemetry t) {
        Context c = getContext();
        LinearLayout box = makeModalCol(c);
        double curOdo = Math.max(t.canTotalMileageKm, db.getGarageSummary(t).latestOdometerKm);
        final EditText etCat = addField(box, "Category (Service, Repair, Parts, Insurance)", "Service", InputType.TYPE_CLASS_TEXT);
        final EditText etTitle = addField(box, "Title (e.g. Oil + Filter Change)", "", InputType.TYPE_CLASS_TEXT);
        final EditText etOdo = addField(box, "Odometer (km)", String.valueOf(Math.round(curOdo)), InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL);
        final EditText etCost = addField(box, "Cost (" + t.currencySymbol + ")", "", InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL);
        final EditText etDue = addField(box, "Next Due Odometer (optional)", "", InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL);
        final EditText etNotes = addField(box, "Notes / Workshop", "", InputType.TYPE_CLASS_TEXT);

        ScrollView sv = new ScrollView(c);
        sv.addView(box);
        new AlertDialog.Builder(c)
                .setTitle("Add Service / Expense")
                .setView(sv)
                .setPositiveButton("Save", new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface d, int w) {
                        String ttl = etTitle.getText().toString().trim();
                        if (ttl.isEmpty()) { Toast.makeText(getContext(), "Title required", Toast.LENGTH_SHORT).show(); return; }
                        db.addExpense(etCat.getText().toString().trim(), ttl,
                                parseD(etOdo.getText().toString(), 0),
                                parseD(etCost.getText().toString(), 0),
                                parseD(etDue.getText().toString(), 0),
                                etNotes.getText().toString().trim(), "");
                        refresh(service);
                    }
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void showMarkServiceDoneModal(final TripDatabase db, final CarTelemetry t, final JSONObject it) {
        Context c = getContext();
        LinearLayout box = makeModalCol(c);
        double curOdo = Math.max(t.canTotalMileageKm, db.getGarageSummary(t).latestOdometerKm);
        final EditText etOdo = addField(box, "Service Odometer (km)", String.valueOf(Math.round(curOdo)), InputType.TYPE_CLASS_NUMBER);
        final EditText etInt = addField(box, "Next Interval (km)", String.valueOf(Math.round(it.optDouble("intervalKm", 15000))), InputType.TYPE_CLASS_NUMBER);
        final EditText etCost = addField(box, "Cost (" + t.currencySymbol + ", optional)", "", InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL);
        final EditText etDate = addField(box, "Next Due Date (YYYY-MM-DD, optional)", it.optString("dueDate", ""), InputType.TYPE_CLASS_TEXT);

        new AlertDialog.Builder(c)
                .setTitle("Mark Done: " + it.optString("title"))
                .setView(box)
                .setPositiveButton("Save", new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface d, int w) {
                        db.markServiceDoneJson(it.optLong("id"), it.optString("title"),
                                parseD(etOdo.getText().toString(), curOdo),
                                parseD(etInt.getText().toString(), 15000),
                                parseD(etCost.getText().toString(), 0),
                                etDate.getText().toString().trim());
                        refresh(service);
                    }
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void showTripActionDialog(final TripDatabase db, final JSONObject trip) {
        final long id = trip.optLong("id");
        final String[] presets = {"Commute", "Business", "Personal", "Cross-Border", "Highway"};
        final EditText etCustom = new EditText(getContext());
        etCustom.setHint("Or enter custom tag...");
        etCustom.setText(trip.optString("tag", ""));
        new AlertDialog.Builder(getContext())
                .setTitle("Trip #" + id + " (" + String.format(Locale.US, "%.2f km", trip.optDouble("distanceKm")) + ")")
                .setItems(presets, new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface d, int which) {
                        db.setTripTag(id, presets[which]);
                        refresh(service);
                    }
                })
                .setView(etCustom)
                .setPositiveButton("Save Tag", new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface d, int w) {
                        db.setTripTag(id, etCustom.getText().toString().trim());
                        refresh(service);
                    }
                })
                .setNeutralButton("Delete Trip", new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface d, int w) {
                        db.deleteTrip(id);
                        refresh(service);
                    }
                })
                .setNegativeButton("Close", null)
                .show();
    }

    private void showVehicleProfileModal(final TripDatabase db, JSONObject cur) {
        Context c = getContext();
        LinearLayout box = makeModalCol(c);
        final EditText etModel = addField(box, "Make & Model", cur.optString("makeModel"), InputType.TYPE_CLASS_TEXT);
        final EditText etPlate = addField(box, "License Plate", cur.optString("plate"), InputType.TYPE_CLASS_TEXT);
        final EditText etVin = addField(box, "VIN", cur.optString("vin"), InputType.TYPE_CLASS_TEXT);
        final EditText etEngine = addField(box, "Engine Code", cur.optString("engineCode"), InputType.TYPE_CLASS_TEXT);
        final EditText etBuyOdo = addField(box, "Purchase Odometer (km)", String.valueOf(Math.round(cur.optDouble("purchaseOdoKm", 0))), InputType.TYPE_CLASS_NUMBER);
        final EditText etNotes = addField(box, "Notes", cur.optString("notes"), InputType.TYPE_CLASS_TEXT);
        ScrollView sv = new ScrollView(c);
        sv.addView(box);
        new AlertDialog.Builder(c)
                .setTitle("Edit Vehicle Profile")
                .setView(sv)
                .setPositiveButton("Save", new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface d, int w) {
                        try {
                            JSONObject o = new JSONObject();
                            o.put("makeModel", etModel.getText().toString().trim());
                            o.put("plate", etPlate.getText().toString().trim());
                            o.put("vin", etVin.getText().toString().trim());
                            o.put("engineCode", etEngine.getText().toString().trim());
                            o.put("purchaseOdoKm", parseD(etBuyOdo.getText().toString(), 0));
                            o.put("notes", etNotes.getText().toString().trim());
                            db.saveVehicleProfileJson(o);
                            refresh(service);
                        } catch (Throwable ignored) {}
                    }
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void showDocsModal(final TripDatabase db, JSONObject cur) {
        Context c = getContext();
        LinearLayout box = makeModalCol(c);
        final EditText etReg = addField(box, "Registration Expiry (YYYY-MM-DD)", cur != null ? cur.optString("regExpiry") : "", InputType.TYPE_CLASS_TEXT);
        final EditText etGc = addField(box, "Green Card Expiry (YYYY-MM-DD)", cur != null ? cur.optString("greenCardExpiry") : "", InputType.TYPE_CLASS_TEXT);
        final EditText etVig = addField(box, "Vignette Expiry (YYYY-MM-DD)", cur != null ? cur.optString("vignetteExpiry") : "", InputType.TYPE_CLASS_TEXT);
        final EditText etVc = addField(box, "Vignette Countries (e.g. HR / SI / AT)", cur != null ? cur.optString("vignetteCountry") : "", InputType.TYPE_CLASS_TEXT);
        final EditText etNotes = addField(box, "Service Book Notes", cur != null ? cur.optString("serviceBookNotes") : "", InputType.TYPE_CLASS_TEXT);
        ScrollView sv = new ScrollView(c);
        sv.addView(box);
        new AlertDialog.Builder(c)
                .setTitle("Documents & Vignettes")
                .setView(sv)
                .setPositiveButton("Save", new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface d, int w) {
                        try {
                            JSONObject o = new JSONObject();
                            o.put("regExpiry", etReg.getText().toString().trim());
                            o.put("greenCardExpiry", etGc.getText().toString().trim());
                            o.put("vignetteExpiry", etVig.getText().toString().trim());
                            o.put("vignetteCountry", etVc.getText().toString().trim());
                            o.put("serviceBookNotes", etNotes.getText().toString().trim());
                            db.saveDocsJson(o);
                            refresh(service);
                        } catch (Throwable ignored) {}
                    }
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void showAddGeofenceModal(final TripDatabase db, final CarTelemetry t) {
        Context c = getContext();
        LinearLayout box = makeModalCol(c);
        final EditText etName = addField(box, "Zone Name (e.g. Home, Work)", "", InputType.TYPE_CLASS_TEXT);
        final EditText etRad = addField(box, "Radius (meters)", "180", InputType.TYPE_CLASS_NUMBER);
        new AlertDialog.Builder(c)
                .setTitle("Add Geofence at Current GPS")
                .setView(box)
                .setPositiveButton("Save", new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface d, int w) {
                        if (t.lat == 0.0 && t.lon == 0.0) {
                            Toast.makeText(getContext(), "Waiting for valid GPS fix", Toast.LENGTH_SHORT).show();
                            return;
                        }
                        db.addGeofence(etName.getText().toString().trim(), t.lat, t.lon, parseD(etRad.getText().toString(), 180));
                        refresh(service);
                    }
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void showAddDriverModal(final TripDatabase db, final CarTelemetry t) {
        Context c = getContext();
        LinearLayout box = makeModalCol(c);
        final EditText etMac = addField(box, "Phone BT MAC", t.activeDriverMac, InputType.TYPE_CLASS_TEXT);
        final EditText etName = addField(box, "Driver Name", t.activeDriverName, InputType.TYPE_CLASS_TEXT);
        final EditText etLim = addField(box, "Speed Limit Alert (0 = Off)", String.valueOf(t.speedLimitWarnKmh), InputType.TYPE_CLASS_NUMBER);
        final EditText etTag = addField(box, "Default Trip Tag (e.g. Commute)", "", InputType.TYPE_CLASS_TEXT);
        new AlertDialog.Builder(c)
                .setTitle("Save Driver Profile (BT MAC Auto-Switch)")
                .setView(box)
                .setPositiveButton("Save", new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface d, int w) {
                        try {
                            JSONObject o = new JSONObject();
                            o.put("mac", etMac.getText().toString().trim());
                            o.put("name", etName.getText().toString().trim());
                            o.put("speedLimitWarnKmh", (int) parseD(etLim.getText().toString(), 0));
                            o.put("defaultTag", etTag.getText().toString().trim());
                            db.saveDriverProfileJson(o);
                            refresh(service);
                        } catch (Throwable ignored) {}
                    }
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void showOemPartsDialog(TripDatabase db) {
        JSONArray arr = db.getOemPartsSpecJson();
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < arr.length(); i++) {
            JSONObject o = arr.optJSONObject(i);
            if (o == null) continue;
            sb.append("• ").append(o.optString("part")).append("\n  ")
              .append(o.optString("oem")).append("\n  ")
              .append(o.optString("spec")).append("\n\n");
        }
        new AlertDialog.Builder(getContext())
                .setTitle("Passat B7 CFGC + DQ250 OEM Parts & Specs")
                .setMessage(sb.toString())
                .setPositiveButton("Close", null)
                .show();
    }

    private void showCsvExportDialog(final TripDatabase db, final CarTelemetry t) {
        if (bgExec.isShutdown()) return;
        try {
            bgExec.execute(new Runnable() {
                @Override public void run() {
                    final String csv = db.buildReimburseCsv("", t);
                    ui.post(new Runnable() {
                        @Override public void run() {
                            if (!isAttachedToWindow()) return;
                            new AlertDialog.Builder(getContext())
                                    .setTitle("Reimburse CSV Preview")
                                    .setMessage(csv.length() > 1800 ? csv.substring(0, 1800) + "\n..." : csv)
                                    .setPositiveButton("Copy CSV", new DialogInterface.OnClickListener() {
                                        @Override public void onClick(DialogInterface d, int w) {
                                            ClipboardManager cm = (ClipboardManager) getContext().getSystemService(Context.CLIPBOARD_SERVICE);
                                            if (cm != null) {
                                                cm.setPrimaryClip(ClipData.newPlainText("PassatB7Trips", csv));
                                                Toast.makeText(getContext(), "CSV copied to clipboard", Toast.LENGTH_SHORT).show();
                                            }
                                        }
                                    })
                                    .setNegativeButton("Close", null)
                                    .show();
                        }
                    });
                }
            });
        } catch (Throwable ignored) {}
    }

    private LinearLayout makeModalCol(Context c) {
        LinearLayout box = new LinearLayout(c);
        box.setOrientation(VERTICAL);
        box.setPadding(UiKit.dp(c, 18), UiKit.dp(c, 10), UiKit.dp(c, 18), UiKit.dp(c, 10));
        return box;
    }

    private EditText addField(LinearLayout parent, String hint, String val, int inputType) {
        EditText et = new EditText(parent.getContext());
        et.setHint(hint);
        et.setText(val);
        et.setInputType(inputType);
        et.setSingleLine(true);
        parent.addView(et);
        return et;
    }

    private static double parseD(String s, double def) {
        try { return TextUtils.isEmpty(s) ? def : Double.parseDouble(s.trim().replace(',', '.')); }
        catch (Throwable ignored) { return def; }
    }

    private void addTile(LinearLayout row, String label, String val, String sub, int color, boolean mr) {
        LinearLayout tile = UiKit.makeStatTile(getContext(), label, color);
        UiKit.setStatTile(tile, val, sub, color);
        LayoutParams lp = new LayoutParams(0, -2, 1f);
        if (mr) lp.rightMargin = UiKit.dp(getContext(), 8);
        row.addView(tile, lp);
    }

    private void addEmpty(String msg) {
        TextView tv = new TextView(getContext());
        tv.setText(msg);
        tv.setTextColor(UiKit.TEXT_MUTED);
        tv.setTextSize(13);
        tv.setPadding(UiKit.dp(getContext(), 8), UiKit.dp(getContext(), 16), UiKit.dp(getContext(), 8), UiKit.dp(getContext(), 16));
        contentCol.addView(tv);
    }
}
