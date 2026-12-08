package com.passatb7.shared;

import android.text.TextUtils;
import java.util.HashMap;
import java.util.Map;

/**
 * Shared offline VW / VAG 2.0 TDI CR (CFGC) + Generic SAE OBD2 DTC Fault Code Lookup.
 */
public final class SharedDtcLookup {
    private static final Map<String, String> CODES = new HashMap<>();

    static {
        CODES.put("P2015", "Intake Manifold Runner Position Sensor/Switch Circuit Range/Performance");
        CODES.put("P2002", "DPF Efficiency Below Threshold (Bank 1)");
        CODES.put("P2463", "DPF Soot Accumulation Excessive (Filter Restricted)");
        CODES.put("P2458", "DPF Regeneration Duration Excessive");
        CODES.put("P2459", "DPF Regeneration Frequency Incorrect");
        CODES.put("P2452", "DPF Differential Pressure Sensor A Circuit");
        CODES.put("P2453", "DPF Differential Pressure Sensor A Range/Performance");
        CODES.put("P2454", "DPF Differential Pressure Sensor A Low");
        CODES.put("P2455", "DPF Differential Pressure Sensor A High");
        CODES.put("P242A", "Exhaust Gas Temp Sensor B1 S3 Circuit");
        CODES.put("P2080", "EGT Sensor 1 Circuit Range/Performance");
        CODES.put("P2084", "EGT Sensor 2 Circuit Range/Performance");
        CODES.put("P0401", "EGR Flow Insufficient Detected");
        CODES.put("P0402", "EGR Flow Excessive Detected");
        CODES.put("P0403", "EGR Control Circuit");
        CODES.put("P0405", "EGR Sensor A Circuit Low");
        CODES.put("P0299", "Turbocharger Underboost Condition");
        CODES.put("P0234", "Turbocharger Overboost Condition");
        CODES.put("P0236", "Turbocharger Boost Sensor A Range/Performance");
        CODES.put("P2563", "Turbocharger Boost Control Position Sensor Range/Performance");
        CODES.put("P0087", "Common-Rail Fuel Pressure Too Low");
        CODES.put("P0088", "Common-Rail Fuel Pressure Too High");
        CODES.put("P0090", "Fuel Pressure Regulator 1 Control Circuit");
        CODES.put("P0101", "Mass Air Flow (MAF) Circuit Range/Performance");
        CODES.put("P0102", "MAF Sensor Circuit Low Input");
        CODES.put("P0113", "Intake Air Temp Sensor 1 Circuit High");
        CODES.put("P0118", "Engine Coolant Temp Sensor 1 High Input");
        CODES.put("P0128", "Coolant Thermostat Below Regulating Temp");
        CODES.put("P0191", "Fuel Rail Pressure Sensor Range/Performance");
        CODES.put("P0300", "Random/Multiple Cylinder Misfire Detected");
        CODES.put("P0301", "Cylinder 1 Misfire Detected");
        CODES.put("P0302", "Cylinder 2 Misfire Detected");
        CODES.put("P0303", "Cylinder 3 Misfire Detected");
        CODES.put("P0304", "Cylinder 4 Misfire Detected");
        CODES.put("P0322", "Engine Speed Sensor (G28) No Signal");
        CODES.put("P0341", "Camshaft Position Sensor (G40) Implausible Signal");
        CODES.put("P0501", "Vehicle Speed Sensor Range/Performance");
        CODES.put("P0562", "System Voltage Low");
        CODES.put("P0671", "Cylinder 1 Glow Plug Circuit");
        CODES.put("P0672", "Cylinder 2 Glow Plug Circuit");
        CODES.put("P0673", "Cylinder 3 Glow Plug Circuit");
        CODES.put("P0674", "Cylinder 4 Glow Plug Circuit");
        CODES.put("P068A", "ECM/PCM Power Relay De-Energized Performance Early");
        CODES.put("P0700", "DSG Transmission Control System MIL Request");
        CODES.put("P17D8", "DSG Torque Limitation due to Clutch Temperature");
        CODES.put("U0100", "Lost Communication With ECM/PCM");
        CODES.put("U0101", "Lost Communication With DSG/TCM");
        CODES.put("U0121", "Lost Communication With ABS Control Module");
        CODES.put("U0155", "Lost Communication With Instrument Cluster");
    }

    private SharedDtcLookup() {}

    public static String describe(String code) {
        if (TextUtils.isEmpty(code)) return "";
        String k = code.trim().toUpperCase();
        String hit = CODES.get(k);
        if (hit != null) return hit;
        if (k.startsWith("P0")) return "Powertrain SAE Standard Fault";
        if (k.startsWith("P1") || k.startsWith("P2")) return "VW/VAG Diesel Powertrain Fault";
        if (k.startsWith("C")) return "Chassis / ABS / ESC / Steering Fault";
        if (k.startsWith("B")) return "Body / Airbag / Comfort CAN Fault";
        if (k.startsWith("U")) return "CANbus Network Communication Fault";
        return "Diagnostic Trouble Code";
    }

    public static String describeCsv(String csv) {
        if (TextUtils.isEmpty(csv)) return "";
        StringBuilder sb = new StringBuilder();
        for (String p : csv.split(",")) {
            String c = p.trim();
            if (c.isEmpty()) continue;
            if (sb.length() > 0) sb.append(" | ");
            sb.append(c).append(": ").append(describe(c));
        }
        return sb.toString();
    }
}
