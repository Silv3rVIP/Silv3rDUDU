import com.passatb7.headunit.CarTelemetry;
import com.passatb7.headunit.OemOverlayState;

public class OemOverlayStateTest {
    private static int passed = 0;

    private static void assertTrue(String name, boolean cond) {
        if (!cond) throw new AssertionError("FAIL [" + name + "]: expected true");
        passed++;
    }

    private static void assertFalse(String name, boolean cond) {
        if (cond) throw new AssertionError("FAIL [" + name + "]: expected false");
        passed++;
    }

    private static void assertEq(String name, Object expected, Object actual) {
        if (expected == null ? actual != null : !expected.equals(actual)) {
            throw new AssertionError("FAIL [" + name + "]: expected <" + expected + "> but got <" + actual + ">");
        }
        passed++;
    }

    private static void testAcDeltaSuppressesFirstBootSnapshotAndFiresOnChange() {
        OemOverlayState.AcDeltaTracker tracker = new OemOverlayState.AcDeltaTracker();
        CarTelemetry t = new CarTelemetry();
        t.acOn = true;
        t.acAuto = true;
        t.acDual = false;
        t.acFrontDefog = false;
        t.acRearDefog = false;
        t.acFanLevel = 3;
        t.acSeatHeatL = 0;
        t.acSeatHeatR = 0;
        t.acLeftTemp = 21.0f;
        t.acRightTemp = 21.0f;

        assertFalse("first AC boot snapshot suppressed", tracker.onSample(OemOverlayState.AcSnapshot.from(t)));
        assertFalse("identical AC repeat suppressed", tracker.onSample(OemOverlayState.AcSnapshot.from(t)));

        t.acLeftTemp = 21.5f;
        assertTrue("leftTemp change fires", tracker.onSample(OemOverlayState.AcSnapshot.from(t)));
        assertFalse("repeat after temp change suppressed", tracker.onSample(OemOverlayState.AcSnapshot.from(t)));

        t.acFanLevel = 4;
        assertTrue("fanLevel change fires", tracker.onSample(OemOverlayState.AcSnapshot.from(t)));

        t.acAuto = false;
        assertTrue("acAuto change fires", tracker.onSample(OemOverlayState.AcSnapshot.from(t)));

        t.acSeatHeatL = 2;
        assertTrue("seatHeatL change fires", tracker.onSample(OemOverlayState.AcSnapshot.from(t)));
    }

    private static void testDoorDeltaSuppressesInitialMaskAndFormatsOpenPanels() {
        OemOverlayState.DoorDeltaTracker tracker = new OemOverlayState.DoorDeltaTracker();
        assertEq("initial non-zero mask suppressed", 0, tracker.onSample(1));
        assertEq("same mask suppressed", 0, tracker.onSample(1));
        assertEq("closing back to 0 returns 0", 0, tracker.onSample(0));
        assertTrue("all closed after 0", tracker.isAllClosed());

        assertEq("opening FL+Trunk returns newly opened bits", 1 | 16, tracker.onSample(1 | 16));
        assertFalse("not all closed while doors open", tracker.isAllClosed());
        assertEq("opening additional Hood returns only Hood bit", 32, tracker.onSample(1 | 16 | 32));
        assertEq("closing one door returns 0 newly opened", 0, tracker.onSample(1 | 16));
        assertEq("formatDoorMask FL+Trunk", "Front Left \u00b7 Trunk", OemOverlayState.formatDoorMask(1 | 16));
        assertEq("formatDoorMask all 6 panels",
                "Front Left \u00b7 Front Right \u00b7 Rear Left \u00b7 Rear Right \u00b7 Trunk \u00b7 Hood",
                OemOverlayState.formatDoorMask(1 | 2 | 4 | 8 | 16 | 32));
        assertEq("formatDoorMask empty", "", OemOverlayState.formatDoorMask(0));

        // Review #4: priming closed at boot ensures first real door open is NOT swallowed
        OemOverlayState.DoorDeltaTracker primed = new OemOverlayState.DoorDeltaTracker();
        primed.primeClosedIfUninitialized();
        assertEq("first real door open after closed prime fires", 1, primed.onSample(1));
        assertEq("second call to primeClosedIfUninitialized is a no-op", 0, primed.onSample(1));
    }

    private static void testDockYieldRules() {
        assertFalse("disabled dock hidden", OemOverlayState.shouldShowDock(false, false, false, 0, false));
        assertFalse("host MainActivity hides dock", OemOverlayState.shouldShowDock(true, true, false, 0, false));
        assertFalse("active call hides dock", OemOverlayState.shouldShowDock(true, false, true, 0, false));
        assertFalse("reverse gear (canGear==1) hides dock", OemOverlayState.shouldShowDock(true, false, false, 1, false));
        assertFalse("ignition lock hides dock", OemOverlayState.shouldShowDock(true, false, false, 0, true));

        assertTrue("dock shown in Park/Drive", OemOverlayState.shouldShowDock(true, false, false, 0, false));
        assertTrue("dock shown in Neutral (canGear==2)", OemOverlayState.shouldShowDock(true, false, false, 2, false));
        assertTrue("dock shown when gear unknown (-1)", OemOverlayState.shouldShowDock(true, false, false, -1, false));
    }

    private static void testIgnitionArmingAndSafetyYield() {
        assertFalse("not armed", OemOverlayState.shouldArmOnWake(false, true, 120_000L, 0f));
        assertFalse("no PIN hash", OemOverlayState.shouldArmOnWake(true, false, 120_000L, 0f));
        assertFalse("sleep under 60s", OemOverlayState.shouldArmOnWake(true, true, 59_999L, 0f));
        assertFalse("moving car (> 1 km/h) never arms", OemOverlayState.shouldArmOnWake(true, true, 120_000L, 1.5f));
        assertTrue("arms at 60s standstill", OemOverlayState.shouldArmOnWake(true, true, 60_000L, 0f));
        assertTrue("arms at 1.0 km/h GPS jitter", OemOverlayState.shouldArmOnWake(true, true, 90_000L, 1.0f));

        assertTrue("yields on reverse (canGear==1)", OemOverlayState.shouldYieldIgnitionLock(false, 1, 0f));
        assertTrue("yields on active call", OemOverlayState.shouldYieldIgnitionLock(true, 0, 0f));
        assertTrue("yields when moving > 1 km/h", OemOverlayState.shouldYieldIgnitionLock(false, 0, 2.0f));
        assertFalse("stays locked at standstill", OemOverlayState.shouldYieldIgnitionLock(false, 0, 0f));

        // Review #1: cold boot must NOT arm before telemetry confirms standstill
        assertFalse("cold boot refuses to arm without fresh telemetry",
                OemOverlayState.shouldArmOnColdBoot(true, true, false, 0f));
        assertFalse("cold boot refuses to arm while moving",
                OemOverlayState.shouldArmOnColdBoot(true, true, true, 12.0f));
        assertTrue("cold boot arms once fresh telemetry confirms standstill",
                OemOverlayState.shouldArmOnColdBoot(true, true, true, 0f));

        // Review #2: unified overlay visibility enforces safety yields even for preview
        assertFalse("ignition overlay hidden on reverse", OemOverlayState.shouldShowIgnitionOverlay(true, false, 1, 0f));
        assertFalse("ignition overlay hidden on call", OemOverlayState.shouldShowIgnitionOverlay(true, true, 0, 0f));
        assertFalse("ignition overlay hidden when moving", OemOverlayState.shouldShowIgnitionOverlay(true, false, 0, 3.0f));
        assertTrue("ignition overlay shown when locked and safe", OemOverlayState.shouldShowIgnitionOverlay(true, false, 0, 0f));
        assertFalse("ignition overlay hidden when unlocked", OemOverlayState.shouldShowIgnitionOverlay(false, false, 0, 0f));
    }

    private static void testPinValidationAndSaltedSha256() {
        assertFalse("null PIN rejected", OemOverlayState.isValidPin(null));
        assertFalse("empty PIN rejected", OemOverlayState.isValidPin(""));
        assertFalse("short PIN rejected", OemOverlayState.isValidPin("12"));
        assertFalse("long PIN rejected", OemOverlayState.isValidPin("12345"));
        assertFalse("alpha PIN rejected", OemOverlayState.isValidPin("12ab"));
        assertTrue("4-digit PIN accepted", OemOverlayState.isValidPin("0429"));

        String hash = OemOverlayState.hashPin("saltA", "0429");
        assertTrue("SHA-256 hex length 64", hash != null && hash.length() == 64);
        assertTrue("exact PIN verifies", OemOverlayState.verifyPin("saltA", hash, "0429"));
        assertFalse("wrong PIN rejected", OemOverlayState.verifyPin("saltA", hash, "0428"));
        assertFalse("wrong salt rejected", OemOverlayState.verifyPin("saltB", hash, "0429"));
        assertFalse("malformed candidate rejected", OemOverlayState.verifyPin("saltA", hash, ""));
        assertFalse("null hash rejected", OemOverlayState.verifyPin("saltA", null, "0429"));
    }

    public static void main(String[] args) {
        testAcDeltaSuppressesFirstBootSnapshotAndFiresOnChange();
        testDoorDeltaSuppressesInitialMaskAndFormatsOpenPanels();
        testDockYieldRules();
        testIgnitionArmingAndSafetyYield();
        testPinValidationAndSaltedSha256();
        System.out.println("All OemOverlayStateTest assertions passed (" + passed + " checks)");
    }
}
