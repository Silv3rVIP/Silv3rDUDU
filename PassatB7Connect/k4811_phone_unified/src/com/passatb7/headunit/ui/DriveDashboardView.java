package com.passatb7.headunit.ui;

import android.content.Context;
import android.graphics.Typeface;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;
import com.passatb7.headunit.CarTelemetry;
import com.passatb7.headunit.TripDatabase;
import com.passatb7.headunit.UiKit;
import java.util.Locale;

/**
 * Primary Glanceable Driving Screen (Zero-Scroll, Zero Admin Buttons).
 * Strictly reserved for live driving context:
 *  - Left: Digital Speed, DQ250 Gear, RPM Bar, Fuel Burn, Boost & Output
 *  - Center: Top-down Passat B7 Schematic (Doors, 8-Zone PDC, Steer, Lights), Climatronic, Contextual Alert Slot
 *  - Right: Active Auto-Trip Summary, Tank & Range Bar, 2x2 Critical Vitals (Coolant, Oil, DSG, Battery/BEM)
 */
public final class DriveDashboardView extends LinearLayout {
    public interface Listener {
        void onNavigateHealth(int subTab);
        void onNavigateGarage(int subTab);
    }

    private final TextView tvSpeed;
    private final TextView tvSpeedUnit;
    private final TextView tvSpeedLimit;
    private final TextView tvGearBadge;
    private final TextView tvShiftHint;
    private final TextView tvRpm;
    private final TextView tvWarmupTag;
    private final GaugeBarView barRpm;
    private final LinearLayout tileFuel;
    private final LinearLayout tilePower;

    private final PassatSchematicView schematicView;
    private final TextView tvClimate;
    private final LinearLayout alertCard;
    private final TextView tvAlertTitle;
    private final TextView tvAlertSub;
    private int alertTargetPage = 0; // 0=Health, 1=Garage

    private final TextView tvTripTitle;
    private final TextView tvTripMain;
    private final TextView tvTripSub;
    private final TextView tvTankLabel;
    private final GaugeBarView barTank;
    private final LinearLayout tileCoolant;
    private final LinearLayout tileOil;
    private final LinearLayout tileDsg;
    private final LinearLayout tileBattery;

    public DriveDashboardView(Context ctx, final Listener listener) {
        super(ctx);
        setOrientation(HORIZONTAL);

        // ---- LEFT COLUMN: Powertrain & Speed ----
        LinearLayout left = UiKit.makeCard(ctx, UiKit.BG_PANEL, UiKit.BORDER_SUBTLE, 14);
        LayoutParams leftLp = new LayoutParams(0, -1, 1.15f);
        leftLp.rightMargin = UiKit.dp(ctx, 10);
        addView(left, leftLp);

        LinearLayout spdRow = new LinearLayout(ctx);
        spdRow.setOrientation(HORIZONTAL);
        spdRow.setGravity(Gravity.BOTTOM);
        left.addView(spdRow);

        tvSpeed = new TextView(ctx);
        tvSpeed.setText("0");
        tvSpeed.setTextColor(UiKit.TEXT_PRIMARY);
        tvSpeed.setTextSize(54);
        tvSpeed.setTypeface(Typeface.DEFAULT_BOLD);
        spdRow.addView(tvSpeed);

        tvSpeedUnit = new TextView(ctx);
        tvSpeedUnit.setText(" km/h");
        tvSpeedUnit.setTextColor(UiKit.TEXT_SECONDARY);
        tvSpeedUnit.setTextSize(15);
        tvSpeedUnit.setPadding(UiKit.dp(ctx, 4), 0, 0, UiKit.dp(ctx, 10));
        spdRow.addView(tvSpeedUnit, new LayoutParams(0, -2, 1f));

        tvGearBadge = new TextView(ctx);
        tvGearBadge.setText("P");
        tvGearBadge.setTextColor(0xFFFFFFFF);
        tvGearBadge.setTextSize(26);
        tvGearBadge.setTypeface(Typeface.DEFAULT_BOLD);
        tvGearBadge.setGravity(Gravity.CENTER);
        tvGearBadge.setBackground(UiKit.roundRect(ctx, UiKit.ACCENT_BLUE, 12f, UiKit.ACCENT_CYAN, 1.5f));
        LayoutParams gearLp = new LayoutParams(UiKit.dp(ctx, 64), UiKit.dp(ctx, 52));
        spdRow.addView(tvGearBadge, gearLp);

        LinearLayout metaRow = new LinearLayout(ctx);
        metaRow.setOrientation(HORIZONTAL);
        metaRow.setGravity(Gravity.CENTER_VERTICAL);
        LayoutParams metaLp = new LayoutParams(-1, -2);
        metaLp.topMargin = UiKit.dp(ctx, 4);
        left.addView(metaRow, metaLp);

        tvShiftHint = new TextView(ctx);
        tvShiftHint.setText("DQ250 Ready");
        tvShiftHint.setTextColor(UiKit.ACCENT_CYAN);
        tvShiftHint.setTextSize(12);
        tvShiftHint.setTypeface(Typeface.DEFAULT_BOLD);
        metaRow.addView(tvShiftHint, new LayoutParams(0, -2, 1f));

        tvSpeedLimit = UiKit.makePillBadge(ctx, "", UiKit.BG_CARD, UiKit.TEXT_MUTED);
        tvSpeedLimit.setVisibility(GONE);
        metaRow.addView(tvSpeedLimit);

        // RPM bar
        LinearLayout rpmRow = new LinearLayout(ctx);
        rpmRow.setOrientation(HORIZONTAL);
        rpmRow.setGravity(Gravity.CENTER_VERTICAL);
        LayoutParams rpmRowLp = new LayoutParams(-1, -2);
        rpmRowLp.topMargin = UiKit.dp(ctx, 12);
        left.addView(rpmRow, rpmRowLp);

        tvRpm = new TextView(ctx);
        tvRpm.setText("-- RPM");
        tvRpm.setTextColor(UiKit.TEXT_PRIMARY);
        tvRpm.setTextSize(14);
        tvRpm.setTypeface(Typeface.DEFAULT_BOLD);
        rpmRow.addView(tvRpm, new LayoutParams(0, -2, 1f));

        tvWarmupTag = UiKit.makePillBadge(ctx, "Warming", UiKit.BG_CARD_ALT, UiKit.TEXT_SECONDARY);
        rpmRow.addView(tvWarmupTag);

        barRpm = new GaugeBarView(ctx);
        LayoutParams barLp = new LayoutParams(-1, UiKit.dp(ctx, 12));
        barLp.topMargin = UiKit.dp(ctx, 6);
        left.addView(barRpm, barLp);

        View leftSpacer = new View(ctx);
        left.addView(leftSpacer, new LayoutParams(1, 0, 1f));

        LinearLayout leftTiles = new LinearLayout(ctx);
        leftTiles.setOrientation(HORIZONTAL);
        tileFuel = UiKit.makeStatTile(ctx, "LIVE FUEL", UiKit.ACCENT_GREEN);
        tilePower = UiKit.makeStatTile(ctx, "OUTPUT & BOOST", UiKit.ACCENT_CYAN);
        LayoutParams t1Lp = new LayoutParams(0, -2, 1f);
        t1Lp.rightMargin = UiKit.dp(ctx, 8);
        leftTiles.addView(tileFuel, t1Lp);
        leftTiles.addView(tilePower, new LayoutParams(0, -2, 1f));
        left.addView(leftTiles);

        // ---- CENTER COLUMN: Vehicle Schematic & Contextual Alert ----
        LinearLayout center = UiKit.makeCard(ctx, UiKit.BG_PANEL, UiKit.BORDER_SUBTLE, 12);
        LayoutParams cenLp = new LayoutParams(0, -1, 1.0f);
        cenLp.rightMargin = UiKit.dp(ctx, 10);
        addView(center, cenLp);

        schematicView = new PassatSchematicView(ctx);
        center.addView(schematicView, new LayoutParams(-1, 0, 1f));

        tvClimate = new TextView(ctx);
        tvClimate.setText("Climatronic Standby");
        tvClimate.setTextColor(UiKit.TEXT_SECONDARY);
        tvClimate.setTextSize(12);
        tvClimate.setTypeface(Typeface.DEFAULT_BOLD);
        tvClimate.setGravity(Gravity.CENTER);
        tvClimate.setPadding(UiKit.dp(ctx, 8), UiKit.dp(ctx, 6), UiKit.dp(ctx, 8), UiKit.dp(ctx, 6));
        tvClimate.setBackground(UiKit.roundRect(ctx, UiKit.BG_CARD, 10f, UiKit.BORDER_SUBTLE, 1f));
        LayoutParams clLp = new LayoutParams(-1, -2);
        clLp.topMargin = UiKit.dp(ctx, 6);
        center.addView(tvClimate, clLp);

        alertCard = UiKit.makeCard(ctx, 0xFF3A1F18, UiKit.ACCENT_AMBER, 10);
        alertCard.setVisibility(GONE);
        tvAlertTitle = new TextView(ctx);
        tvAlertTitle.setTextColor(0xFFFFFFFF);
        tvAlertTitle.setTextSize(13);
        tvAlertTitle.setTypeface(Typeface.DEFAULT_BOLD);
        tvAlertTitle.setSingleLine(true);
        alertCard.addView(tvAlertTitle);
        tvAlertSub = new TextView(ctx);
        tvAlertSub.setTextColor(0xFFFDE68A);
        tvAlertSub.setTextSize(11);
        tvAlertSub.setMaxLines(2);
        alertCard.addView(tvAlertSub);
        alertCard.setOnClickListener(new OnClickListener() {
            @Override public void onClick(View v) {
                if (listener == null) return;
                if (alertTargetPage == 1) listener.onNavigateGarage(0);
                else listener.onNavigateHealth(0);
            }
        });
        LayoutParams alLp = new LayoutParams(-1, -2);
        alLp.topMargin = UiKit.dp(ctx, 8);
        center.addView(alertCard, alLp);

        // ---- RIGHT COLUMN: Auto-Trip, Tank & Critical Vitals ----
        LinearLayout right = UiKit.makeCard(ctx, UiKit.BG_PANEL, UiKit.BORDER_SUBTLE, 14);
        addView(right, new LayoutParams(0, -1, 1.15f));

        LinearLayout tripCard = UiKit.makeCard(ctx, UiKit.BG_CARD, UiKit.BORDER_SUBTLE, 12);
        tripCard.setOnClickListener(new OnClickListener() {
            @Override public void onClick(View v) { if (listener != null) listener.onNavigateGarage(0); }
        });
        tvTripTitle = UiKit.makeSectionHeader(ctx, "AUTO TRIP · STANDBY", UiKit.ACCENT_CYAN);
        tripCard.addView(tvTripTitle);

        tvTripMain = new TextView(ctx);
        tvTripMain.setText("0.0 km  ·  -- L/100");
        tvTripMain.setTextColor(UiKit.TEXT_PRIMARY);
        tvTripMain.setTextSize(18);
        tvTripMain.setTypeface(Typeface.DEFAULT_BOLD);
        LayoutParams tmLp = new LayoutParams(-1, -2);
        tmLp.topMargin = UiKit.dp(ctx, 4);
        tripCard.addView(tvTripMain, tmLp);

        tvTripSub = new TextView(ctx);
        tvTripSub.setText("Today: 0.0 km · Score 100");
        tvTripSub.setTextColor(UiKit.TEXT_SECONDARY);
        tvTripSub.setTextSize(12);
        LayoutParams tsLp = new LayoutParams(-1, -2);
        tsLp.topMargin = UiKit.dp(ctx, 2);
        tripCard.addView(tvTripSub, tsLp);
        right.addView(tripCard);

        // Tank & Range card
        LinearLayout tankCard = UiKit.makeCard(ctx, UiKit.BG_CARD, UiKit.BORDER_SUBTLE, 10);
        tankCard.setOnClickListener(new OnClickListener() {
            @Override public void onClick(View v) { if (listener != null) listener.onNavigateGarage(1); }
        });
        tvTankLabel = new TextView(ctx);
        tvTankLabel.setText("Tank -- L · Range -- km");
        tvTankLabel.setTextColor(UiKit.TEXT_PRIMARY);
        tvTankLabel.setTextSize(12);
        tvTankLabel.setTypeface(Typeface.DEFAULT_BOLD);
        tankCard.addView(tvTankLabel);
        barTank = new GaugeBarView(ctx);
        LayoutParams btLp = new LayoutParams(-1, UiKit.dp(ctx, 10));
        btLp.topMargin = UiKit.dp(ctx, 6);
        tankCard.addView(barTank, btLp);
        LayoutParams tcLp = new LayoutParams(-1, -2);
        tcLp.topMargin = UiKit.dp(ctx, 8);
        right.addView(tankCard, tcLp);

        View rightSpacer = new View(ctx);
        right.addView(rightSpacer, new LayoutParams(1, 0, 1f));

        // 2x2 Critical Vitals Grid
        LinearLayout vRow1 = new LinearLayout(ctx);
        vRow1.setOrientation(HORIZONTAL);
        tileCoolant = UiKit.makeStatTile(ctx, "COOLANT", UiKit.ACCENT_CYAN);
        tileOil = UiKit.makeStatTile(ctx, "ENGINE OIL", UiKit.ACCENT_GREEN);
        vRow1.addView(tileCoolant, t1Lp);
        vRow1.addView(tileOil, new LayoutParams(0, -2, 1f));
        right.addView(vRow1);

        LinearLayout vRow2 = new LinearLayout(ctx);
        vRow2.setOrientation(HORIZONTAL);
        tileDsg = UiKit.makeStatTile(ctx, "DSG DQ250", UiKit.ACCENT_PURPLE);
        tileBattery = UiKit.makeStatTile(ctx, "BATTERY 12V", UiKit.ACCENT_GREEN);
        vRow2.addView(tileDsg, t1Lp);
        vRow2.addView(tileBattery, new LayoutParams(0, -2, 1f));
        LayoutParams vr2Lp = new LayoutParams(-1, -2);
        vr2Lp.topMargin = UiKit.dp(ctx, 8);
        right.addView(vRow2, vr2Lp);

        OnClickListener openHealth = new OnClickListener() {
            @Override public void onClick(View v) { if (listener != null) listener.onNavigateHealth(2); }
        };
        tileCoolant.setOnClickListener(openHealth);
        tileOil.setOnClickListener(openHealth);
        tileDsg.setOnClickListener(openHealth);
        tileBattery.setOnClickListener(openHealth);
    }

    public void update(Context ctx, CarTelemetry t, TripDatabase.ActiveTripSummary trip) {
        if (t == null) return;
        float spd = t.effectiveSpeedKmh();
        boolean overLimit = t.speedLimitWarnKmh >= 30 && spd > t.speedLimitWarnKmh;
        tvSpeed.setText(String.format(Locale.US, "%.0f", spd));
        tvSpeed.setTextColor(overLimit ? UiKit.ACCENT_RED : UiKit.TEXT_PRIMARY);

        if (t.speedLimitWarnKmh >= 30) {
            tvSpeedLimit.setVisibility(VISIBLE);
            tvSpeedLimit.setText("LIM " + t.speedLimitWarnKmh);
            tvSpeedLimit.setBackground(UiKit.roundRect(ctx,
                    overLimit ? UiKit.ACCENT_RED : UiKit.BG_CARD, 10f, 0, 0));
            tvSpeedLimit.setTextColor(overLimit ? 0xFFFFFFFF : UiKit.TEXT_SECONDARY);
        } else {
            tvSpeedLimit.setVisibility(GONE);
        }

        Object[] gi = t.computeGearTelemetry();
        int gearNum = (Integer) gi[0];
        String gearHint = String.valueOf(gi[3]);
        tvGearBadge.setText(gearNum > 0 ? ("D" + gearNum) : (TextUtils.isEmpty(gearHint) ? "P" : gearHint));
        tvShiftHint.setText(gearNum > 0 ? gearHint : ("Parked · " + t.tdiCoachStatus));

        int rpm = t.effectiveRpm();
        tvRpm.setText(rpm >= 0 ? (rpm + " RPM") : "-- RPM");
        boolean cold = "Cold".equals(t.oilWarmupState);
        int rpmColor = (cold && rpm > 2350) || rpm > 4200 ? UiKit.ACCENT_RED
                : (rpm >= 1400 && rpm <= 2200 ? UiKit.ACCENT_GREEN : UiKit.ACCENT_CYAN);
        barRpm.setProgress(rpm > 0 ? (rpm / 5000f) : 0f, rpmColor, cold ? (2350f / 5000f) : -1f);

        tvWarmupTag.setText(t.oilWarmupState);
        int warmFill = cold ? 0xFF78350F : (t.oilWarmupState.startsWith("Warming") ? 0xFF1E3A8A : 0xFF064E3B);
        int warmText = cold ? 0xFFFDE68A : (t.oilWarmupState.startsWith("Warming") ? 0xFF93C5FD : 0xFF6EE7B7);
        tvWarmupTag.setBackground(UiKit.roundRect(ctx, warmFill, 10f, 0, 0));
        tvWarmupTag.setTextColor(warmText);

        float instL100 = t.effectiveInstantFuelL100();
        float lph = t.computeInstantLitersPerHour();
        String fuelMain = (spd >= 5f && instL100 > 0f)
                ? String.format(Locale.US, "%.1f L/100", instL100)
                : String.format(Locale.US, "%.2f L/h", lph);
        String fuelSub = (spd >= 5f) ? String.format(Locale.US, "%.2f L/h burn", lph) : "Idle burn";
        UiKit.setStatTile(tileFuel, fuelMain, fuelSub, UiKit.ACCENT_GREEN);

        float boostBar = t.obdMapKpa > 100 ? (t.obdMapKpa - (t.obdBaroKpa > 60 ? t.obdBaroKpa : 101.3f)) / 100f : 0f;
        String pwrMain = t.estHp >= 5f
                ? String.format(Locale.US, "%.0f HP · %.0f Nm", t.estHp, t.estNm)
                : (boostBar > 0.05f ? String.format(Locale.US, "+%.2f bar", boostBar) : "Standby");
        String pwrSub = String.format(Locale.US, "Boost %+.2fb · Rail %s",
                boostBar, t.obdRailBar > 0f ? String.format(Locale.US, "%.0fb", t.obdRailBar) : "--");
        UiKit.setStatTile(tilePower, pwrMain, pwrSub, UiKit.ACCENT_CYAN);

        schematicView.update(t);

        if (t.acLeftTemp > 0f || t.acRightTemp > 0f) {
            tvClimate.setText(String.format(Locale.US, "%s  ·  L %.1f°  |  R %.1f°  ·  Fan %d%s",
                    t.acOn ? "A/C ON" : "CLIMATE",
                    t.acLeftTemp > 0f ? t.acLeftTemp : 22f,
                    t.acRightTemp > 0f ? t.acRightTemp : 22f,
                    Math.max(0, t.acFanLevel),
                    TextUtils.isEmpty(t.canOutTemp) ? "" : ("  ·  Out " + t.canOutTemp)));
        } else if (!TextUtils.isEmpty(t.canOutTemp)) {
            tvClimate.setText("Outside " + t.canOutTemp);
        } else {
            tvClimate.setText("Vehicle Nominal");
        }

        updateAlertSlot(ctx, t, spd);

        if (trip != null) {
            tvTripTitle.setText(String.format(Locale.US, "AUTO TRIP #%d · %s",
                    trip.tripId > 0 ? trip.tripId : 0, trip.active ? "RECORDING" : "STANDBY"));
            tvTripTitle.setTextColor(trip.active ? UiKit.ACCENT_GREEN : UiKit.ACCENT_CYAN);
            tvTripMain.setText(String.format(Locale.US, "%.2f km  ·  %s",
                    trip.distanceKm,
                    trip.avgFuelL100 > 0f ? String.format(Locale.US, "%.1f L/100", trip.avgFuelL100) : "-- L/100"));
            tvTripSub.setText(String.format(Locale.US, "Today %.1f km · Drive %dm / Idle %dm · Score %d",
                    trip.todayKm, trip.driveSec / 60L, trip.idleSec / 60L, trip.drivingScore));
        }

        float tankL = t.calibratedTankLiters();
        float tankPct = (tankL >= 0f && t.tankCapacityL > 0f) ? (tankL / t.tankCapacityL) : 0f;
        tvTankLabel.setText(String.format(Locale.US, "Tank %s  ·  Range %s",
                tankL >= 0f ? String.format(Locale.US, "%.1f L", tankL) : "-- L",
                t.canRangeKm > 0 ? (t.canRangeKm + " km") : "-- km"));
        barTank.setProgress(tankPct, tankPct > 0.18f ? UiKit.ACCENT_BLUE : UiKit.ACCENT_RED, 0.14f);

        float cool = t.effectiveCoolantC();
        UiKit.setStatTile(tileCoolant,
                cool > -100f ? String.format(Locale.US, "%.0f °C", cool) : "-- °C",
                cool >= 102f ? "HIGH TEMP" : (cool >= 80f ? "Operating" : "Warming"),
                cool >= 102f ? UiKit.ACCENT_RED : UiKit.ACCENT_CYAN);

        UiKit.setStatTile(tileOil,
                t.obdOilTempC > -100f ? String.format(Locale.US, "%.0f °C", t.obdOilTempC) : "-- °C",
                t.dpfSootMassG >= 0f ? String.format(Locale.US, "Soot %.1fg", t.dpfSootMassG) : t.oilWarmupState,
                cold ? UiKit.ACCENT_AMBER : UiKit.ACCENT_GREEN);

        UiKit.setStatTile(tileDsg,
                t.dsgOilTempC > -100f ? String.format(Locale.US, "%.0f °C", t.dsgOilTempC) : "OK",
                (t.dsgK1Bar >= 0f && t.dsgK2Bar >= 0f)
                        ? String.format(Locale.US, "K1 %.1fb · K2 %.1fb", t.dsgK1Bar, t.dsgK2Bar)
                        : t.dsgHealthSummary,
                t.dsgOilTempC >= 135f ? UiKit.ACCENT_RED : UiKit.ACCENT_PURPLE);

        float volt = t.effectiveVoltage();
        UiKit.setStatTile(tileBattery,
                volt > 0f ? String.format(Locale.US, "%.1f V", volt) : "-- V",
                t.bemSohPct >= 0 ? ("SOH " + t.bemSohPct + "% · " + t.altStatus) : t.altStatus,
                (volt > 0f && volt < 12.0f) ? UiKit.ACCENT_RED : UiKit.ACCENT_GREEN);
    }

    private void updateAlertSlot(Context ctx, CarTelemetry t, float spd) {
        String title = "";
        String sub = "";
        int fill = 0xFF3A1F18;
        int stroke = UiKit.ACCENT_AMBER;
        alertTargetPage = 0;

        String canW = t.buildCanWarningsSummary();
        if (spd > 10f && t.doorMask != 0) {
            title = "⚠ DOOR / TRUNK OPEN";
            sub = "Vehicle in motion with open latch";
            fill = 0xFF450A0A; stroke = UiKit.ACCENT_RED;
        } else if (t.obdMilOn || !"OK".equals(canW)) {
            title = "⚠ VEHICLE WARNING";
            sub = t.obdMilOn ? ("MIL Active: " + (TextUtils.isEmpty(t.obdDtcStored) ? "Check Faults" : t.obdDtcStored)) : canW;
            fill = 0xFF450A0A; stroke = UiKit.ACCENT_RED;
        } else if (!TextUtils.isEmpty(t.hazardAlert)) {
            title = "SPEED / HAZARD ALERT";
            sub = t.hazardAlert;
            fill = 0xFF451A03; stroke = UiKit.ACCENT_AMBER;
        } else if (!TextUtils.isEmpty(t.borderVignetteAlert) && t.borderVignetteAlert.startsWith("⚠")) {
            title = "BORDER & VIGNETTE";
            sub = t.borderVignetteAlert;
            fill = 0xFF451A03; stroke = UiKit.ACCENT_AMBER;
            alertTargetPage = 1;
        } else if (t.dpfRegenActive) {
            float dt = t.effectiveDpfTempC();
            title = "🔥 DPF CLEANING ACTIVE";
            sub = (dt > -40f ? String.format(Locale.US, "Exhaust %.0f°C · ", dt) : "") + "Keep driving to finish cycle";
            fill = 0xFF431407; stroke = UiKit.ACCENT_AMBER;
        } else if (t.tdiCoachLevel == 2) {
            title = "COLD OIL PROTECTION";
            sub = "Keep RPM < 2300 and ease off boost until >55°C";
            fill = 0xFF1E3A8A; stroke = UiKit.ACCENT_CYAN;
        } else if (t.tdiCoachLevel == 3 && t.turboCooldownSec > 0) {
            title = "TURBO COOLDOWN";
            sub = "Idle " + t.turboCooldownSec + "s before shutoff to protect turbo bearings";
            fill = 0xFF3B0764; stroke = UiKit.ACCENT_PURPLE;
        } else if (!TextUtils.isEmpty(t.dpfPassiveHint)) {
            title = "DPF PASSIVE CLEAN WINDOW";
            sub = t.dpfPassiveHint;
            fill = 0xFF064E3B; stroke = UiKit.ACCENT_GREEN;
        }

        if (title.isEmpty()) {
            alertCard.setVisibility(GONE);
        } else {
            alertCard.setVisibility(VISIBLE);
            alertCard.setBackground(UiKit.roundRect(ctx, fill, 12f, stroke, 1.5f));
            tvAlertTitle.setText(title);
            tvAlertSub.setText(sub);
        }
    }
}
