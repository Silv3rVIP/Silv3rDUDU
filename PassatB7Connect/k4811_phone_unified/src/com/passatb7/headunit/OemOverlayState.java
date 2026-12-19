package com.passatb7.headunit;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;

/**
 * Pure-Java state machines for OEM Smart Driving Dock, Contextual Car Popups,
 * and Ignition Wake PIN Lock. Zero Android runtime dependencies so all rules
 * are deterministically verifiable on the desktop JVM.
 */
public final class OemOverlayState {
    public static final int GEAR_REVERSE = 1;
    public static final long MIN_SLEEP_ARM_MS = 60_000L;
    public static final float MAX_STATIONARY_KMH = 1.0f;

    private OemOverlayState() {}

    /** Immutable snapshot of verified PQ46 Climatronic fields. */
    public static final class AcSnapshot {
        public final boolean acOn;
        public final boolean acAuto;
        public final boolean acDual;
        public final boolean acFrontDefog;
        public final boolean acRearDefog;
        public final int fan;
        public final int seatL;
        public final int seatR;
        public final float leftTemp;
        public final float rightTemp;

        public AcSnapshot(boolean acOn, boolean acAuto, boolean acDual,
                          boolean acFrontDefog, boolean acRearDefog,
                          int fan, int seatL, int seatR,
                          float leftTemp, float rightTemp) {
            this.acOn = acOn;
            this.acAuto = acAuto;
            this.acDual = acDual;
            this.acFrontDefog = acFrontDefog;
            this.acRearDefog = acRearDefog;
            this.fan = fan;
            this.seatL = seatL;
            this.seatR = seatR;
            this.leftTemp = leftTemp;
            this.rightTemp = rightTemp;
        }

        public static AcSnapshot from(CarTelemetry t) {
            if (t == null) {
                return new AcSnapshot(false, false, false, false, false, -1, 0, 0, -1f, -1f);
            }
            return new AcSnapshot(
                    t.acOn,
                    t.acAuto,
                    t.acDual,
                    t.acFrontDefog,
                    t.acRearDefog,
                    t.acFanLevel,
                    t.acSeatHeatL,
                    t.acSeatHeatR,
                    t.acLeftTemp,
                    t.acRightTemp);
        }

        @Override
        public boolean equals(Object o) {
            if (this == o) return true;
            if (!(o instanceof AcSnapshot)) return false;
            AcSnapshot other = (AcSnapshot) o;
            return acOn == other.acOn
                    && acAuto == other.acAuto
                    && acDual == other.acDual
                    && acFrontDefog == other.acFrontDefog
                    && acRearDefog == other.acRearDefog
                    && fan == other.fan
                    && seatL == other.seatL
                    && seatR == other.seatR
                    && Float.compare(other.leftTemp, leftTemp) == 0
                    && Float.compare(other.rightTemp, rightTemp) == 0;
        }

        @Override
        public int hashCode() {
            int r = (acOn ? 1 : 0);
            r = 31 * r + (acAuto ? 1 : 0);
            r = 31 * r + (acDual ? 1 : 0);
            r = 31 * r + (acFrontDefog ? 1 : 0);
            r = 31 * r + (acRearDefog ? 1 : 0);
            r = 31 * r + fan;
            r = 31 * r + seatL;
            r = 31 * r + seatR;
            r = 31 * r + Float.floatToIntBits(leftTemp);
            r = 31 * r + Float.floatToIntBits(rightTemp);
            return r;
        }
    }

    /** Suppresses the initial boot snapshot and fires only on subsequent AC changes. */
    public static final class AcDeltaTracker {
        private AcSnapshot last;

        public synchronized boolean onSample(AcSnapshot next) {
            if (next == null) return false;
            if (last == null) {
                last = next;
                return false;
            }
            if (last.equals(next)) return false;
            last = next;
            return true;
        }

        public synchronized void reset() {
            last = null;
        }
    }

    /** Suppresses the initial doorMask snapshot and reports newly opened door bits. */
    public static final class DoorDeltaTracker {
        private boolean initialized = false;
        private int lastMask = 0;

        public synchronized int onSample(int nextMask) {
            int clean = nextMask & 0x3F;
            if (!initialized) {
                initialized = true;
                lastMask = clean;
                return 0;
            }
            int opened = clean & ~lastMask;
            lastMask = clean;
            return opened;
        }

        public synchronized boolean isAllClosed() {
            return initialized && lastMask == 0;
        }

        public synchronized void primeClosedIfUninitialized() {
            if (!initialized) {
                initialized = true;
                lastMask = 0;
            }
        }

        public synchronized void reset() {
            initialized = false;
            lastMask = 0;
        }
    }

    public static String formatDoorMask(int mask) {
        StringBuilder sb = new StringBuilder();
        appendBit(sb, mask, 1, "Front Left");
        appendBit(sb, mask, 2, "Front Right");
        appendBit(sb, mask, 4, "Rear Left");
        appendBit(sb, mask, 8, "Rear Right");
        appendBit(sb, mask, 16, "Trunk");
        appendBit(sb, mask, 32, "Hood");
        return sb.toString();
    }

    private static void appendBit(StringBuilder sb, int mask, int bit, String label) {
        if ((mask & bit) != 0) {
            if (sb.length() > 0) sb.append(" \u00b7 ");
            sb.append(label);
        }
    }

    /** Smart Dock is visible only when enabled and not yielding to host UI, calls, reverse, or lock. */
    public static boolean shouldShowDock(boolean enabled, boolean hostActivityVisible,
                                         boolean callShowing, int canGear, boolean ignitionLocked) {
        return enabled
                && !hostActivityVisible
                && !callShowing
                && canGear != GEAR_REVERSE
                && !ignitionLocked;
    }

    /** Ignition PIN Lock must yield immediately to reverse camera, active calls, or vehicle motion. */
    public static boolean shouldYieldIgnitionLock(boolean callShowing, int canGear, float speedKmh) {
        return callShowing || canGear == GEAR_REVERSE || speedKmh > MAX_STATIONARY_KMH;
    }

    /** Unified overlay visibility gate for both real lock and preview mode. */
    public static boolean shouldShowIgnitionOverlay(boolean locked, boolean callShowing,
                                                    int canGear, float speedKmh) {
        return locked && !shouldYieldIgnitionLock(callShowing, canGear, speedKmh);
    }

    /** Arms Ignition PIN Lock on cold boot only once fresh telemetry confirms standstill. */
    public static boolean shouldArmOnColdBoot(boolean armed, boolean hasPinHash,
                                              boolean hasFreshTelemetry, float speedKmh) {
        return armed
                && hasPinHash
                && hasFreshTelemetry
                && speedKmh <= MAX_STATIONARY_KMH;
    }

    /** Arms Ignition PIN Lock on wake only after >= 60 s sleep while stationary. */
    public static boolean shouldArmOnWake(boolean armed, boolean hasPinHash,
                                          long sleepDurationMs, float speedKmh) {
        return armed
                && hasPinHash
                && sleepDurationMs >= MIN_SLEEP_ARM_MS
                && speedKmh <= MAX_STATIONARY_KMH;
    }

    public static boolean isValidPin(String pin) {
        if (pin == null || pin.length() != 4) return false;
        for (int i = 0; i < 4; i++) {
            char c = pin.charAt(i);
            if (c < '0' || c > '9') return false;
        }
        return true;
    }

    public static String hashPin(String salt, String pin) {
        if (salt == null || !isValidPin(pin)) return "";
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] digest = md.digest((salt + ":" + pin).getBytes(StandardCharsets.UTF_8));
            StringBuilder hex = new StringBuilder(digest.length * 2);
            for (byte b : digest) {
                hex.append(Character.forDigit((b >>> 4) & 0x0F, 16));
                hex.append(Character.forDigit(b & 0x0F, 16));
            }
            return hex.toString();
        } catch (Throwable t) {
            return "";
        }
    }

    public static boolean verifyPin(String salt, String expectedHash, String candidate) {
        if (salt == null || expectedHash == null || expectedHash.length() != 64 || !isValidPin(candidate)) {
            return false;
        }
        String actual = hashPin(salt, candidate);
        if (actual.length() != expectedHash.length()) return false;
        int diff = 0;
        for (int i = 0; i < expectedHash.length(); i++) {
            diff |= expectedHash.charAt(i) ^ actual.charAt(i);
        }
        return diff == 0;
    }
}
