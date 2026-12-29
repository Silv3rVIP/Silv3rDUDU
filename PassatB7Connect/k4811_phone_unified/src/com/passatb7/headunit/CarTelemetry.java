package com.passatb7.headunit;

import org.json.JSONObject;

/** Holds latest combined GPS, CANbus, OBD2, Gear Ratio, and Fuel Economy telemetry snapshot. */
public final class CarTelemetry {
    public volatile double lat = 0.0;
    public volatile double lon = 0.0;
    public volatile double altitude = 0.0;
    public volatile float bearing = 0f;
    public volatile float gpsAccuracyM = 999f;
    public volatile float gpsSpeedKmh = 0f;
    public volatile long gpsTimeMs = 0L;

    public volatile boolean parkedValid = false;
    public volatile double parkedLat = 0.0;
    public volatile double parkedLon = 0.0;
    public volatile long parkedTimeMs = 0L;

    // CANbus (CanAllInOne AIDL)
    public volatile boolean canConnected = false;
    public volatile long canUpdateMs = 0L;
    public volatile int canRpm = -1;
    public volatile int canSpeedKmh = -1;
    public volatile float canCoolantC = -999f;
    public volatile float canBatteryVolt = -1f;
    public volatile String canOutTemp = "";
    public volatile float canAvgFuelL100 = -1f;
    public volatile float canInstantFuelL100 = -1f;
    public volatile float canFuelRemaining = -1f;
    public volatile int canRangeKm = -1;
    public volatile int canTotalMileageKm = -1;
    public volatile float canTripAKm = -1f;
    public volatile int canEquallySpeed = -1;
    public volatile int canDriverTimeMin = -1;
    public volatile byte canAccOn = -1;
    public volatile byte canHandbrake = -1;
    public volatile byte canSafetyBelt = -1;
    public volatile byte canDoorOpen = -1;
    public volatile byte canCheckEngine = -1;
    public volatile byte canOilLowWarning = -1;
    public volatile byte canWasherLow = -1;
    public volatile byte canBattWarn = -1;
    public volatile byte canAbsWarn = -1;
    public volatile byte canAirbagWarn = -1;
    public volatile byte canEspWarn = -1;
    public volatile byte canEpsWarn = -1;
    public volatile byte canBrakeWarn = -1;
    public volatile int canOilCheckMile = -1;
    public volatile int canOilCheckDay = -1;
    public volatile int canCarCheckMile = -1;
    public volatile int canCarCheckDay = -1;
    public volatile byte canGear = -1;
    private volatile int lastEstGear = 0;
    public volatile boolean canLowBeam = false;
    public volatile boolean canHighBeam = false;
    public volatile int doorMask = 0;
    public volatile boolean acOn = false;
    public volatile float acLeftTemp = -1f;
    public volatile float acRightTemp = -1f;
    public volatile int acFanLevel = -1;
    // Local-only Climatronic flags (not serialized to Firestore telemetry doc to preserve <=75 key cap)
    public volatile boolean acAuto = false;
    public volatile boolean acDual = false;
    public volatile boolean acFrontDefog = false;
    public volatile boolean acRearDefog = false;
    public volatile int acSeatHeatL = 0;
    public volatile int acSeatHeatR = 0;
    public volatile long acUpdateMs = 0L;

    // OBD2 (ELM327 BLE/SPP)
    public volatile boolean obdConnected = false;
    public volatile String obdStatus = "Auto-scanning paired OBD2...";
    public volatile String obdDeviceName = "";
    public volatile String obdVin = "";
    public volatile String obdSupportedPids = "";
    public volatile int obdRpm = -1;
    public volatile int obdSpeedKmh = -1;
    public volatile float obdCoolantC = -999f;
    public volatile float obdOilTempC = -999f;
    public volatile float obdIntakeTempC = -999f;
    public volatile float obdAmbientTempC = -999f;
    public volatile int obdMapKpa = -1;
    public volatile int obdBaroKpa = -1;
    public volatile float obdMafGs = -1f;
    public volatile float obdRailBar = -1f;
    public volatile float obdLoadPct = -1f;
    public volatile float obdThrottlePct = -1f;
    public volatile float obdFuelLevelPct = -1f;
    public volatile float obdVolt = -1f;
    public volatile double obdOdoKm = -1.0;
    public volatile int obdDistMilKm = -1;
    public volatile int obdDistSinceClearKm = -1;
    public volatile int obdRuntimeSec = -1;
    public volatile boolean obdMilOn = false;
    public volatile int obdDtcCount = -1;
    public volatile String obdDtcStored = "";
    public volatile String obdDtcPending = "";
    public volatile String obdDtcPermanent = "";
    public volatile long obdLastDtcScanMs = 0L;
    public volatile long obdUpdateMs = 0L;

    // DPF & Exhaust Temperature Monitoring
    public volatile float obdEgt1C = -999f;
    public volatile float obdEgt2C = -999f;
    public volatile float obdEgt3C = -999f;
    public volatile float obdEgt4C = -999f;
    public volatile float obdDpfTempInC = -999f;
    public volatile float obdDpfTempOutC = -999f;
    public volatile float obdDpfDiffPressKpa = -999f;
    public volatile boolean dpfRegenActive = false;
    public volatile String dpfRegenReason = "Idle";
    public volatile float dpfPeakTempC = -999f;
    public volatile long dpfLastRegenMs = 0L;
    public volatile double dpfLastRegenOdoKm = 0.0;
    public volatile int dpfRegenCount = 0;

    // Configurable vehicle baseline & Currency (default: BAM / KM)
    public volatile float engineDisplacementL = 2.0f;
    public volatile boolean isDiesel = true;
    public volatile float defaultFuelPrice = 2.45f;
    public volatile String currencyCode = "BAM";
    public volatile String currencySymbol = "KM";
    public volatile float tankCapacityL = 70.0f;
    public volatile float tankCalOffsetPct = 0.0f;
    public volatile float fuelCalFactor = 1.0f;
    public volatile boolean galaEnabled = true;
    public volatile int speedLimitWarnKmh = 0;

    // Headunit media / SIM / network / remote relay / share
    public volatile String mediaTrack = "";
    public volatile int simSignalDbm = -999;
    public volatile String networkType = "";
    public volatile String hotspotStatus = "Standby";
    public volatile String remoteKey = "";
    public volatile boolean remoteEnabled = true;
    public volatile String remoteRelayStatus = "Standby";
    public volatile String liveShareToken = "";

    // OBD2 Readiness, Injector Roughness, Freeze-Frame, Turbo & Power
    public volatile String obdReadinessSummary = "Not polled";
    public volatile boolean obdReadinessReady = false;
    public volatile String obdFreezeFrame = "";
    public volatile String injectorStatus = "Waiting Cold Idle";
    public volatile float coldIdleJitterRpm = -1f;
    public volatile float coldRailRippleBar = -1f;
    public volatile boolean hudEnabled = false;
    public volatile boolean ttsEnabled = true;
    public volatile boolean dockEnabled = true;
    public volatile int navMixLevel = 8;
    public volatile float estHp = 0f;
    public volatile float estNm = 0f;
    public volatile String oilWarmupState = "Cold";
    public volatile int coldBoostCount = 0;
    public volatile String turboHealth = "OK";
    public volatile float altRippleV = 0f;
    public volatile boolean astroNight = false;
    public volatile boolean sentryActive = false;
    public volatile int sentryFrameCount = 0;

    // Steering Angle & 8-Zone PDC Radar (CANbus)
    public volatile int canSteerDeg = 0;
    public volatile byte canRadarFl = -1, canRadarFml = -1, canRadarFmr = -1, canRadarFr = -1;
    public volatile byte canRadarBl = -1, canRadarBml = -1, canRadarBmr = -1, canRadarBr = -1;

    // Performance Timer (Passive Auto-Logger)
    public volatile boolean perfArmed = false;
    public volatile String perfStatus = "Auto-ready at standstill";
    public volatile float best060Sec = -1f;
    public volatile float last060Sec = -1f;
    public volatile float best0100Sec = -1f;
    public volatile float last0100Sec = -1f;
    public volatile float best80120Sec = -1f;
    public volatile float last80120Sec = -1f;
    public volatile float bestQtrSec = -1f;
    public volatile float lastQtrSec = -1f;
    public volatile float lastQtrTrapKmh = -1f;
    public volatile float bestBrakeDistM = -1f;
    public volatile float lastBrakeDistM = -1f;

    // TDI Coach, Cranking Battery & DPF Countdown
    public volatile float lastCrankMinVolt = -1f;
    public volatile long lastCrankTs = 0L;
    public volatile String crankHealth = "Awaiting Start";
    public volatile String altStatus = "--";
    public volatile String tdiCoachStatus = "Normal";
    public volatile int tdiCoachLevel = 0; // 0=OK, 1=Warmup, 2=ColdRevWarn, 3=Cooldown
    public volatile int turboCooldownSec = 0;
    public volatile double dpfAvgIntervalKm = 500.0;
    public volatile double dpfEstNextKmLeft = -1.0;
    public volatile String dpfAdvisorHint = "";
    public volatile String dpfPassiveHint = "";
    public volatile long lastParkSnapTs = 0L;
    public volatile String activeGeofence = "";

    // VAG UDS Extended DPF, Cold-Start Glow/Crank, VNT Boost Health, Valet Mode & Active Tires
    public volatile float dpfSootMassG = -1f;
    public volatile float dpfSootMeasuredG = -1f;
    public volatile float dpfOilAshL = -1f;
    public volatile float glowPreHeatMinV = -1f;
    public volatile long crankDurationMs = -1L;
    public volatile String glowHealthSummary = "Awaiting Cold Start";
    public volatile float peakBoostBar = 0f;
    public volatile String vntStatus = "Ready (Awaiting Load)";
    public volatile boolean valetActive = false;
    public volatile double valetLat = 0.0;
    public volatile double valetLon = 0.0;
    public volatile int valetAlerts = 0;
    public volatile String activeTireSet = "Summer";
    public volatile double activeTireKm = 0.0;

    // Next-Wave: DSG DQ250 UDS, Injector Balance, Battery BEM SOH & Hazard/Radar Overlay
    public volatile float dsgOilTempC = -999f;
    public volatile float dsgK1Bar = -1f;
    public volatile float dsgK2Bar = -1f;
    public volatile String dsgHealthSummary = "Standby";
    public volatile String injDevCsv = "";
    public volatile String injBalanceStatus = "Awaiting Warm Idle";
    public volatile int bemSohPct = -1;
    public volatile String bemSohSummary = "Awaiting Cold Starts";
    public volatile String hazardAlert = "";

    // All-10 Wave: ABS Indirect TPMS, Coast-Down Brake Drag, EGR/Swirl, Curb Cam, Driver Profiles & Border Guard
    public volatile float tpmsDiffPct = 0f;
    public volatile String tpmsStatus = "Calibrating";
    public volatile String brakeDragStatus = "Ready";
    public volatile String egrSwirlStatus = "Ready";
    public volatile boolean curbCamEnabled = false;
    public volatile String activeDriverName = "Default";
    public volatile String activeDriverMac = "";
    public volatile String currentCountry = "";
    public volatile String borderVignetteAlert = "";

    public boolean effectiveNightMode() {
        return canLowBeam || canHighBeam || astroNight;
    }

    public float effectiveSpeedKmh() {
        if (obdConnected && obdSpeedKmh >= 0 && gpsSpeedKmh < 1f) return obdSpeedKmh;
        if (gpsSpeedKmh >= 0f && (System.currentTimeMillis() - gpsTimeMs) < 10000L) return gpsSpeedKmh;
        if (obdConnected && obdSpeedKmh >= 0) return obdSpeedKmh;
        if (canConnected && canSpeedKmh >= 0) return canSpeedKmh;
        return 0f;
    }

    public int effectiveRpm() {
        if (obdConnected && obdRpm >= 0) return obdRpm;
        if (canConnected && canRpm >= 0) return canRpm;
        return -1;
    }

    public float effectiveCoolantC() {
        if (obdConnected && obdCoolantC > -100f) return obdCoolantC;
        if (canConnected && canCoolantC > -100f) return canCoolantC;
        return -999f;
    }

    public float effectiveVoltage() {
        boolean canOk = canConnected && canBatteryVolt >= 6f && canBatteryVolt <= 15.8f;
        boolean obdOk = obdConnected && obdVolt >= 6f && obdVolt <= 15.8f;
        if (canOk && (!obdOk || Math.abs(obdVolt - canBatteryVolt) > 1.2f)) return canBatteryVolt;
        if (obdOk) return obdVolt;
        if (canOk) return canBatteryVolt;
        return -1f;
    }

    /** Instantaneous fuel consumption L/100km from CANbus, MAF, or Speed-Density OBD2 estimate. */
    public float effectiveInstantFuelL100() {
        if (canConnected && canInstantFuelL100 > 0.1f && canInstantFuelL100 < 50f) {
            return canInstantFuelL100;
        }
        float spd = effectiveSpeedKmh();
        float afr = isDiesel ? 19.5f : 14.7f;
        float density = isDiesel ? 835f : 745f;
        if (obdConnected && obdMafGs > 0.5f && spd >= 5f) {
            float litersPerHour = (obdMafGs * 3600f * fuelCalFactor) / (afr * density);
            float l100 = (litersPerHour / spd) * 100f;
            if (l100 > 0.5f && l100 < 45f) return l100;
        }
        int rpm = effectiveRpm();
        if (obdConnected && obdMapKpa > 20 && rpm > 400 && spd >= 5f) {
            float iatK = (obdIntakeTempC > -40f ? obdIntakeTempC : 25f) + 273.15f;
            float ve = 0.85f;
            float imap = rpm * (float) obdMapKpa / iatK;
            float mafGs = (imap / 120f) * ve * engineDisplacementL * 28.97f / 8.314f;
            float litersPerHour = (mafGs * 3600f * fuelCalFactor) / (afr * density);
            float l100 = (litersPerHour / spd) * 100f;
            if (l100 > 0.5f && l100 < 45f) return l100;
        }
        return -1f;
    }

    /** Instantaneous fuel burn in Liters/Hour (works both driving and idling!). */
    public float computeInstantLitersPerHour() {
        float spd = effectiveSpeedKmh();
        int rpm = effectiveRpm();
        float cool = effectiveCoolantC();
        boolean engineRunning = rpm > 250 || spd >= 1.5f || (canAccOn == 1 && obdRpm != 0);
        if (!engineRunning) return 0f;

        // VW MFD reports L/h directly when stationary (< 3 km/h) in ~0.2..3.5 range
        if (canConnected && spd < 3f && canInstantFuelL100 >= 0.2f && canInstantFuelL100 <= 3.5f) {
            return canInstantFuelL100;
        }
        // CAN instant L/100km while moving
        if (canConnected && spd >= 5f && canInstantFuelL100 > 0.2f && canInstantFuelL100 <= 45f) {
            return Math.max(0.3f, Math.min(30.0f, (canInstantFuelL100 * spd) / 100f));
        }
        // OBD2 MAF sensor (supports both driving & idling with diesel lambda estimation)
        float density = isDiesel ? 835f : 745f;
        if (obdConnected && obdMafGs > 0.3f) {
            float afr;
            if (isDiesel) {
                float load = obdLoadPct >= 0f ? obdLoadPct : (spd < 3f ? 18f : 45f);
                afr = Math.max(17.5f, Math.min(48f, 38f - (load * 0.20f)));
            } else {
                afr = 14.7f;
            }
            float lph = (obdMafGs * 3600f * fuelCalFactor) / (afr * density);
            if (spd < 3f) {
                if (lph >= 0.25f && lph <= 3.5f) return lph;
            } else if (lph >= 0.3f && lph <= 30.0f) {
                return lph;
            }
        }
        // Speed-density L/100km fallback while moving
        float instL100 = effectiveInstantFuelL100();
        if (spd >= 5f && instL100 > 0.2f && instL100 <= 45f) {
            return Math.max(0.3f, Math.min(30.0f, (instL100 * spd) / 100f));
        }
        // Realistic 2.0 TDI CFGC idle fuel rate map when MAF is absent or clamped
        if (spd < 3f) {
            float baseLph = isDiesel ? (engineDisplacementL * 0.29f) : (engineDisplacementL * 0.42f);
            if (acOn) baseLph += 0.18f;
            if (cool > -40f && cool < 60f) baseLph += 0.16f;
            if (dpfRegenActive) baseLph += 0.38f;
            return Math.max(0.25f, Math.min(3.5f, baseLph * fuelCalFactor));
        }
        return Math.max(0.3f, Math.min(30.0f, (engineDisplacementL * 3.2f) * (Math.max(10f, spd) / 60f) * fuelCalFactor));
    }

    /** Highest reliable exhaust / DPF temperature reading in °C, or -999 if unavailable. */
    public float effectiveDpfTempC() {
        float best = -999f;
        float[] cands = {obdDpfTempInC, obdDpfTempOutC, obdEgt3C, obdEgt4C, obdEgt2C, obdEgt1C};
        for (float v : cands) {
            if (v > -40f && v < 1200f && v > best) best = v;
        }
        return best;
    }

    /** Calibrated remaining fuel in liters for a 70L Passat B7 tank. */
    public float calibratedTankLiters() {
        if (canConnected && canFuelRemaining > 0f && canFuelRemaining <= tankCapacityL + 5f) {
            return Math.max(0f, Math.min(tankCapacityL, canFuelRemaining + (tankCalOffsetPct / 100f) * tankCapacityL));
        }
        if (obdConnected && obdFuelLevelPct >= 0f) {
            return Math.max(0f, Math.min(tankCapacityL, ((obdFuelLevelPct + tankCalOffsetPct) / 100f) * tankCapacityL));
        }
        return -1f;
    }

    /** DPF exhaust thermal cleaning regime. */
    public String dpfThermalZone() {
        float t = effectiveDpfTempC();
        if (t <= -40f) return "--";
        if (dpfRegenActive || t >= 530f) return "ACTIVE REGEN (>=530°C)";
        if (t >= 350f) return "PASSIVE CLEAN (350-529°C)";
        if (t >= 280f) return "WARM EXHAUST (280-349°C)";
        return "SOOT ACCUM (<280°C)";
    }

    /** Human-readable CAN dashboard warning summary ("OK" when all clear). */
    public String buildCanWarningsSummary() {
        StringBuilder sb = new StringBuilder();
        if (canCheckEngine == 1) sb.append("CheckEngine ");
        if (canOilLowWarning == 1) sb.append("LowOil ");
        if (canWasherLow == 1) sb.append("WasherLow ");
        if (canBrakeWarn == 1) sb.append("BrakeWarn ");
        if (canAbsWarn == 1) sb.append("ABS ");
        if (canEspWarn == 1) sb.append("ESP ");
        if (canEpsWarn == 1) sb.append("Steering ");
        if (canAirbagWarn == 1) sb.append("Airbag ");
        if (canBattWarn == 1) sb.append("BattLow ");
        String s = sb.toString().trim();
        return s.isEmpty() ? "OK" : s;
    }

    /**
     * VW Passat B7 2.0 TDI 130kW (CFGC) DQ250 (02E) 6-Speed Wet DSG gear & ratio calculator.
     * Uses synchronous CAN (or OBD2) RPM+Speed pairing to avoid GPS lag, dual final-drive
     * diesel thresholds (FD1=4.059 gears 1-4, FD2=3.136/3.043 gears 5-6), and hysteresis.
     * Returns [gearNumber(1..6,0=P/R/N), rpmPerKmh, dsgGearRatio, shiftHint].
     */
    public Object[] computeGearTelemetry() {
        if (canGear == 1) {
            lastEstGear = 0;
            return new Object[]{0, 0f, 0f, "R"};
        }
        if (canGear == 2) {
            lastEstGear = 0;
            return new Object[]{0, 0f, 0f, "N"};
        }

        long now = System.currentTimeMillis();
        int rpm;
        float spd;
        if (canConnected && (now - canUpdateMs) < 3000L && canRpm >= 350 && canSpeedKmh >= 4) {
            rpm = canRpm;
            spd = (float) canSpeedKmh;
        } else if (obdConnected && (now - obdUpdateMs) < 3000L && obdRpm >= 350 && obdSpeedKmh >= 4) {
            rpm = obdRpm;
            spd = (float) obdSpeedKmh;
        } else {
            rpm = effectiveRpm();
            spd = effectiveSpeedKmh();
        }

        if (rpm < 350 || spd < 4f) {
            lastEstGear = 0;
            String gStr = canGear == 1 ? "R" : (canGear == 2 ? "N" : "P");
            return new Object[]{0, 0f, 0f, gStr};
        }

        float rpmPerKmh = rpm / spd;
        // Raw VW Passat B7 2.0 TDI DQ250 thresholds (RPM per km/h):
        // D1 ~115 | D2 ~68.5 | D3 ~43.5 | D4 ~30.2 | D5 ~23.3 | D6 ~19.1
        int estGear = classifyDq250Gear(rpmPerKmh, lastEstGear);
        lastEstGear = estGear;

        float ratio;
        switch (estGear) {
            case 1: ratio = 3.46f; break;
            case 2: ratio = 2.05f; break;
            case 3: ratio = 1.30f; break;
            case 4: ratio = 0.90f; break;
            case 5: ratio = 0.91f; break;
            default: ratio = 0.76f; break;
        }

        String hint;
        if (rpm > 2400 && estGear < 6) hint = "DSG Shift Up ↑ (D" + (estGear + 1) + ")";
        else if (rpm < 1150 && estGear > 1 && spd > 18f) hint = "Downshift ↓ (D" + (estGear - 1) + ")";
        else if (rpm >= 1400 && rpm <= 2200) hint = "TDI Sweet Spot";
        else hint = "Optimal";
        return new Object[]{estGear, rpmPerKmh, ratio, hint};
    }

    private static int classifyDq250Gear(float rpmPerKmh, int prevGear) {
        final float t12 = 90.0f;
        final float t23 = 57.0f;
        final float t34 = 36.5f;
        final float t45 = 26.6f;
        final float t56 = 21.0f;

        if (prevGear >= 1 && prevGear <= 6) {
            if (prevGear == 1) return rpmPerKmh < (t12 - 1.5f) ? classifyDq250Gear(rpmPerKmh, 0) : 1;
            if (prevGear == 2) {
                if (rpmPerKmh >= (t12 + 1.5f)) return 1;
                if (rpmPerKmh < (t23 - 1.2f)) return classifyDq250Gear(rpmPerKmh, 0);
                return 2;
            }
            if (prevGear == 3) {
                if (rpmPerKmh >= (t23 + 1.2f)) return 2;
                if (rpmPerKmh < (t34 - 0.9f)) return classifyDq250Gear(rpmPerKmh, 0);
                return 3;
            }
            if (prevGear == 4) {
                if (rpmPerKmh >= (t34 + 0.9f)) return 3;
                if (rpmPerKmh < (t45 - 0.7f)) return classifyDq250Gear(rpmPerKmh, 0);
                return 4;
            }
            if (prevGear == 5) {
                if (rpmPerKmh >= (t45 + 0.7f)) return 4;
                if (rpmPerKmh < (t56 - 0.6f)) return 6;
                return 5;
            }
            // prevGear == 6
            if (rpmPerKmh >= (t56 + 0.6f)) return classifyDq250Gear(rpmPerKmh, 0);
            return 6;
        }

        if (rpmPerKmh >= t12) return 1;
        if (rpmPerKmh >= t23) return 2;
        if (rpmPerKmh >= t34) return 3;
        if (rpmPerKmh >= t45) return 4;
        if (rpmPerKmh >= t56) return 5;
        return 6;
    }

    public JSONObject toJson(TripDatabase.ActiveTripSummary trip, TripDatabase.GarageSummary garage,
                             String hostIp, String tailscaleIp, String hotspotIp) {
        JSONObject o = new JSONObject();
        try {
            o.put("ts", System.currentTimeMillis());
            o.put("lat", lat);
            o.put("lon", lon);
            o.put("alt", altitude);
            o.put("bearing", bearing);
            o.put("accuracy", gpsAccuracyM);
            o.put("gpsSpeed", gpsSpeedKmh);
            o.put("speed", effectiveSpeedKmh());
            o.put("rpm", effectiveRpm());
            o.put("coolantC", effectiveCoolantC());
            o.put("volt", effectiveVoltage());
            o.put("outTemp", canOutTemp);

            float instFuel = effectiveInstantFuelL100();
            float fuelLh = computeInstantLitersPerHour();
            o.put("instantFuelL100", instFuel);
            o.put("fuelRateLh", fuelLh);
            Object[] gearInfo = computeGearTelemetry();
            o.put("estGear", (Integer) gearInfo[0]);
            o.put("rpmPer100Kmh", Math.round(((Float) gearInfo[1]) * 100f));
            o.put("gearRatio", (Float) gearInfo[2]);
            o.put("shiftHint", (String) gearInfo[3]);

            o.put("canConnected", canConnected);
            o.put("canRpm", canRpm);
            o.put("canSpeed", canSpeedKmh);
            o.put("canVolt", canBatteryVolt);
            o.put("canCoolantC", canCoolantC);
            o.put("canAvgFuel", canAvgFuelL100);
            o.put("canInstantFuel", canInstantFuelL100);
            o.put("canRangeKm", canRangeKm);
            o.put("canMileageKm", canTotalMileageKm);
            o.put("canTripAKm", canTripAKm);
            o.put("canAccOn", canAccOn);
            o.put("canHandbrake", canHandbrake);
            o.put("canBelt", canSafetyBelt);
            o.put("canGear", canGear);
            o.put("canCheckEngine", canCheckEngine);
            o.put("canOilLowWarning", canOilLowWarning);
            o.put("canWasherLow", canWasherLow);
            o.put("canAbsWarn", canAbsWarn);
            o.put("canAirbagWarn", canAirbagWarn);
            o.put("canEspWarn", canEspWarn);
            o.put("canEpsWarn", canEpsWarn);
            o.put("canBrakeWarn", canBrakeWarn);
            o.put("canFuelRemaining", canFuelRemaining);
            o.put("canOilCheckMile", canOilCheckMile);
            o.put("canOilCheckDay", canOilCheckDay);
            o.put("canCarCheckMile", canCarCheckMile);
            o.put("canCarCheckDay", canCarCheckDay);
            o.put("canWarnings", buildCanWarningsSummary());
            o.put("canLowBeam", canLowBeam);
            o.put("canHighBeam", canHighBeam);
            o.put("doorMask", doorMask);
            o.put("acOn", acOn);
            o.put("acLeftTemp", acLeftTemp);
            o.put("acRightTemp", acRightTemp);
            o.put("acFan", acFanLevel);

            o.put("obdConnected", obdConnected);
            o.put("obdStatus", obdStatus);
            o.put("obdDevice", obdDeviceName);
            o.put("obdVin", obdVin);
            o.put("obdSupportedPids", obdSupportedPids);
            o.put("obdRpm", obdRpm);
            o.put("obdSpeed", obdSpeedKmh);
            o.put("obdCoolantC", obdCoolantC);
            o.put("obdOilTempC", obdOilTempC);
            o.put("obdIntakeC", obdIntakeTempC);
            o.put("obdAmbientC", obdAmbientTempC);
            o.put("obdMapKpa", obdMapKpa);
            o.put("obdBaroKpa", obdBaroKpa);
            o.put("obdBoostBar", obdMapKpa > 100 ? (obdMapKpa - (obdBaroKpa > 60 ? obdBaroKpa : 101.3f)) / 100f : 0f);
            o.put("obdMafGs", obdMafGs);
            o.put("obdRailBar", obdRailBar);
            o.put("obdLoadPct", obdLoadPct);
            o.put("obdThrottlePct", obdThrottlePct);
            o.put("obdFuelPct", obdFuelLevelPct);
            o.put("obdVolt", obdVolt);
            o.put("obdOdoKm", obdOdoKm);
            o.put("obdDistMilKm", obdDistMilKm);
            o.put("obdDistSinceClearKm", obdDistSinceClearKm);
            o.put("obdRuntimeSec", obdRuntimeSec);
            o.put("obdMilOn", obdMilOn);
            o.put("obdDtc", obdDtcCount);
            o.put("obdDtcStored", obdDtcStored);
            o.put("obdDtcPending", obdDtcPending);
            o.put("obdDtcPermanent", obdDtcPermanent);

            o.put("obdEgt1C", obdEgt1C);
            o.put("obdEgt2C", obdEgt2C);
            o.put("obdEgt3C", obdEgt3C);
            o.put("obdEgt4C", obdEgt4C);
            o.put("obdDpfTempInC", obdDpfTempInC);
            o.put("obdDpfTempOutC", obdDpfTempOutC);
            o.put("obdDpfDiffPressKpa", obdDpfDiffPressKpa);
            o.put("dpfTempC", effectiveDpfTempC());
            o.put("dpfRegenActive", dpfRegenActive);
            o.put("dpfRegenReason", dpfRegenReason);
            o.put("dpfPeakTempC", dpfPeakTempC);
            o.put("dpfLastRegenMs", dpfLastRegenMs);
            o.put("dpfLastRegenOdoKm", dpfLastRegenOdoKm);
            o.put("dpfRegenCount", dpfRegenCount);
            o.put("dpfThermalZone", dpfThermalZone());

            o.put("currencyCode", currencyCode);
            o.put("currencySymbol", currencySymbol);
            o.put("fuelPrice", defaultFuelPrice);
            o.put("tankCapacityL", tankCapacityL);
            o.put("tankCalOffsetPct", tankCalOffsetPct);
            o.put("fuelCalFactor", fuelCalFactor);
            o.put("galaEnabled", galaEnabled);
            o.put("speedLimitWarnKmh", speedLimitWarnKmh);
            o.put("tankLitersRemaining", calibratedTankLiters());
            o.put("nightMode", effectiveNightMode());
            o.put("astroNight", astroNight);
            o.put("hudEnabled", hudEnabled);
            o.put("ttsEnabled", ttsEnabled);
            o.put("hotspotStatus", hotspotStatus);
            o.put("liveShareToken", liveShareToken);
            o.put("obdReadinessSummary", obdReadinessSummary);
            o.put("obdReadinessReady", obdReadinessReady);
            o.put("obdFreezeFrame", obdFreezeFrame);
            o.put("injectorStatus", injectorStatus);
            o.put("coldIdleJitterRpm", coldIdleJitterRpm);
            o.put("coldRailRippleBar", coldRailRippleBar);
            o.put("estHp", estHp);
            o.put("estNm", estNm);
            o.put("oilWarmupState", oilWarmupState);
            o.put("coldBoostCount", coldBoostCount);
            o.put("turboHealth", turboHealth);
            o.put("altRippleV", altRippleV);
            o.put("sentryActive", sentryActive);
            o.put("sentryFrameCount", sentryFrameCount);
            o.put("canSteerDeg", canSteerDeg);
            o.put("canRadar", canRadarFl + "," + canRadarFml + "," + canRadarFmr + "," + canRadarFr + ","
                    + canRadarBl + "," + canRadarBml + "," + canRadarBmr + "," + canRadarBr);
            o.put("obdDtcStoredDesc", DtcLookup.describeCsv(obdDtcStored));
            o.put("obdDtcPendingDesc", DtcLookup.describeCsv(obdDtcPending));

            o.put("parkedValid", parkedValid);
            o.put("parkedLat", parkedLat);
            o.put("parkedLon", parkedLon);
            o.put("parkedTs", parkedTimeMs);
            o.put("mediaTrack", mediaTrack);
            o.put("networkType", networkType);
            o.put("simDbm", simSignalDbm);
            o.put("remoteEnabled", remoteEnabled);
            o.put("remoteRelayStatus", remoteRelayStatus);
            o.put("perfArmed", perfArmed);
            o.put("perfStatus", perfStatus);
            o.put("best060Sec", best060Sec);
            o.put("last060Sec", last060Sec);
            o.put("best0100Sec", best0100Sec);
            o.put("last0100Sec", last0100Sec);
            o.put("best80120Sec", best80120Sec);
            o.put("last80120Sec", last80120Sec);
            o.put("bestQtrSec", bestQtrSec);
            o.put("lastQtrSec", lastQtrSec);
            o.put("lastQtrTrapKmh", lastQtrTrapKmh);
            o.put("bestBrakeDistM", bestBrakeDistM);
            o.put("lastBrakeDistM", lastBrakeDistM);
            o.put("lastCrankMinVolt", lastCrankMinVolt);
            o.put("lastCrankTs", lastCrankTs);
            o.put("crankHealth", crankHealth);
            o.put("altStatus", altStatus);
            o.put("tdiCoachStatus", tdiCoachStatus);
            o.put("tdiCoachLevel", tdiCoachLevel);
            o.put("turboCooldownSec", turboCooldownSec);
            o.put("dpfAvgIntervalKm", dpfAvgIntervalKm);
            o.put("dpfEstNextKmLeft", dpfEstNextKmLeft);
            o.put("dpfAdvisorHint", dpfAdvisorHint);
            o.put("dpfPassiveHint", dpfPassiveHint);
            o.put("lastParkSnapTs", lastParkSnapTs);
            o.put("activeGeofence", activeGeofence);
            o.put("dpfSootMassG", dpfSootMassG);
            o.put("dpfSootMeasuredG", dpfSootMeasuredG);
            o.put("dpfOilAshL", dpfOilAshL);
            o.put("glowPreHeatMinV", glowPreHeatMinV);
            o.put("crankDurationMs", crankDurationMs);
            o.put("glowHealthSummary", glowHealthSummary);
            o.put("peakBoostBar", peakBoostBar);
            o.put("vntStatus", vntStatus);
            o.put("valetActive", valetActive);
            o.put("valetLat", valetLat);
            o.put("valetLon", valetLon);
            o.put("valetAlerts", valetAlerts);
            o.put("activeTireSet", activeTireSet);
            o.put("activeTireKm", activeTireKm);
            o.put("dsgOilTempC", dsgOilTempC);
            o.put("dsgK1Bar", dsgK1Bar);
            o.put("dsgK2Bar", dsgK2Bar);
            o.put("dsgHealthSummary", dsgHealthSummary);
            o.put("injDevCsv", injDevCsv);
            o.put("injBalanceStatus", injBalanceStatus);
            o.put("bemSohPct", bemSohPct);
            o.put("bemSohSummary", bemSohSummary);
            o.put("hazardAlert", hazardAlert);
            o.put("tpmsDiffPct", tpmsDiffPct);
            o.put("tpmsStatus", tpmsStatus);
            o.put("brakeDragStatus", brakeDragStatus);
            o.put("egrSwirlStatus", egrSwirlStatus);
            o.put("curbCamEnabled", curbCamEnabled);
            o.put("dockEnabled", dockEnabled);
            o.put("navMixLevel", navMixLevel);
            o.put("activeDriverName", activeDriverName);
            o.put("activeDriverMac", activeDriverMac);
            o.put("currentCountry", currentCountry);
            o.put("borderVignetteAlert", borderVignetteAlert);
            o.put("hostIp", hostIp);
            o.put("tailscaleIp", tailscaleIp);
            o.put("hotspotIp", hotspotIp);

            String streamIp = !tailscaleIp.isEmpty() ? tailscaleIp : (!hotspotIp.isEmpty() ? hotspotIp : hostIp);
            o.put("rtspUrl", "rtsp://" + streamIp + ":8554/ivicar");
            o.put("mjpegUrl", "http://" + streamIp + ":8555/stream.mjpeg");
            o.put("snapUrl", "http://" + streamIp + ":8555/snap.jpg");

            if (trip != null) {
                o.put("tripId", trip.tripId);
                o.put("tripActive", trip.active);
                o.put("tripKm", trip.distanceKm);
                o.put("startOdoKm", trip.startOdoKm);
                o.put("endOdoKm", trip.endOdoKm);
                o.put("bestOdoKm", trip.bestOdoKm);
                o.put("odoSource", trip.odoSource);
                o.put("dpfKmSinceRegen", (trip.bestOdoKm > 0 && dpfLastRegenOdoKm > 0 && trip.bestOdoKm >= dpfLastRegenOdoKm)
                        ? (trip.bestOdoKm - dpfLastRegenOdoKm) : -1.0);
                o.put("tripMaxSpeed", trip.maxSpeedKmh);
                o.put("tripAvgSpeed", trip.avgSpeedKmh);
                o.put("tripDurationSec", trip.durationSec);
                o.put("tripDriveSec", trip.driveSec);
                o.put("tripIdleSec", trip.idleSec);
                o.put("tripMaxRpm", trip.maxRpm);
                o.put("tripMinVolt", trip.minVolt);
                o.put("tripMaxCoolant", trip.maxCoolantC);
                o.put("tripAvgFuel", trip.avgFuelL100);
                o.put("tripFuelLiters", trip.fuelUsedLiters);
                o.put("tripDriveFuelL", trip.driveFuelLiters);
                o.put("tripIdleFuelL", trip.idleFuelLiters);
                o.put("tripFuelCost", trip.fuelUsedLiters * defaultFuelPrice);
                o.put("tripDrivingScore", trip.drivingScore);
                o.put("tripHardBrakes", trip.hardBrakes);
                o.put("tripHardAccels", trip.hardAccels);
                o.put("todayKm", trip.todayKm);
                o.put("todayFuelLiters", trip.todayFuelLiters);
                o.put("todayDriveFuelL", trip.todayDriveFuelLiters);
                o.put("todayIdleFuelL", trip.todayIdleFuelLiters);
                o.put("todayDriveSec", trip.todayDriveSec);
                o.put("todayIdleSec", trip.todayIdleSec);
                o.put("totalKm", trip.totalKm);
                o.put("totalFuelLiters", trip.totalFuelLiters);
                o.put("totalDriveFuelL", trip.totalDriveFuelLiters);
                o.put("totalIdleFuelL", trip.totalIdleFuelLiters);
                o.put("totalDriveSec", trip.totalDriveSec);
                o.put("totalIdleSec", trip.totalIdleSec);
                o.put("totalTrips", trip.totalTrips);
                o.put("allTimeMaxSpeed", trip.allTimeMaxSpeed);
            }
            if (garage != null) {
                o.put("realAvgL100", garage.avgL100);
                o.put("fuelCostPer100", garage.fuelCostPer100Km);
                o.put("totalFuelCost", garage.totalFuelCost);
                o.put("totalServiceCost", garage.totalServiceCost);
                o.put("latestOdometerKm", garage.latestOdometerKm);
                o.put("nextServiceTitle", garage.nextServiceTitle);
                o.put("nextServiceKmLeft", garage.nextServiceKmLeft);
            }
        } catch (Throwable ignored) {}
        return o;
    }
}
