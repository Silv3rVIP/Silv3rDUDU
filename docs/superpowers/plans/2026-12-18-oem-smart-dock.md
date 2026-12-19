# OEM Smart Driving Dock & Contextual Car Overlays Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Add a DUDUOS 3.8 / VW MIB3-inspired frosted-glass **Smart Driving Dock**, opt-in **Contextual OEM Climatronic & Door Popups**, and an opt-in **Ignition Wake PIN Lock** to `PassatB7Connect/k4811_phone_unified` (`phone-release.apk`), with effortless 1-tap collapse and turn-off controls.

**Architecture:** Extract all pure state-machine logic (Climatronic/door delta detection, dock visibility/yield resolution, PIN hashing & wake-arm/safety-yield rules) into a zero-Android-dependency helper (`OemOverlayState.java`) covered by deterministic JVM tests. Build three focused `TYPE_APPLICATION_OVERLAY` controllers (`OemVehiclePopupController`, `IgnitionLockOverlayController`, `SmartDockOverlayController`) matching `UiKit.java`, and wire them into `HeadunitMasterService`, `CanBusMonitor` (instant `< 50 ms` AC/door callbacks), `MainActivity`, `TopStatusRailView`, `SettingsDrawerView`, `NotificationBubbleController`, and `AssistantHttpServer`.

**Tech Stack:** Pure Java 8 (`javac -source 1.8 -target 1.8`), Android SDK `android-34/android.jar`, `d8 --min-api 26`, `aapt2`, `apksigner` via `build_tools.py`. Zero Gradle, AndroidX, or external dependencies.

**Spec:** `docs/superpowers/specs/2026-12-18-oem-smart-dock-design.md`

## Global Constraints
- Zero-dependency Java 8 Android SDK build (`PassatB7Connect/k4811_phone_unified` compiled by `python build_tools.py PassatB7Connect/k4811_phone_unified K4811_APKs_Mod/phone-release.apk`).
- Main-Thread Network Rule: `HeadunitMasterService.sampleAndLog()` runs on the main UI `Looper`; never perform synchronous network/socket/disk I/O or icon decoding on the main thread.
- Firestore Key-Count Invariant: Do NOT add new keys to `CarTelemetry.toJson()` or `FirebaseCloudClient` Firestore telemetry maps (`<= 75` keys cap preserved) and do NOT modify `firestore.rules`.
- Single-APK deployment (`phone-release.apk` only; do not modify `CanRuleConfig_mod.xml` or Magisk scripts).
- Exact defaults: `Smart Dock = ON` (Bottom, Standard 58 dp, edit unlocked = false / locked = false), `OEM Car Popups = OFF`, `Ignition PIN Lock = OFF`.
- Reverse gear is `canGear == 1` (verified in `CarTelemetry.java:386`).
- Decode ONLY verified `AirConditionState` fields (`acOn`, `acAuto`, `acFrontDefog`, `acRearDefog`, `acDual`, `acFanLevel`, `acSeatHeatL`, `acSeatHeatR`, `acLeftTemp`, `acRightTemp`); keep the 5 unverified `insideOut..down` bytes skipped.

## Review Focus
1. **Spurious startup popups:** The very first CANBUS AC snapshot or initial `doorMask` read after service boot must prime baseline state without firing an automatic Climatronic or Door banner.
2. **Moving-car CAN glitch during Ignition PIN Lock:** If `canAccOn` flickers `0 -> 1` or `ACTION_SCREEN_ON` fires while `effectiveSpeedKmh() > 1.0f`, `IgnitionLockOverlayController` must NEVER arm or show the lock screen.
3. **Reverse gear & active call yield:** Shifting into Reverse (`canGear == 1`) or receiving/having an active call (`CallOverlayController.isShowing()`) must immediately hide both the Smart Dock and any active Ignition PIN Lock without mutating the user's persisted enabled preferences, and restore cleanly once cleared.
4. **MainActivity bottom-bar occlusion:** Opening `MainActivity` must temporarily yield/hide the Smart Dock (`hostActivityVisible == true`) so `MainActivity`'s 48 dp bottom tab bar (`Drive | Phone | Health | Garage`) is never blocked; leaving `MainActivity` restores the dock.
5. **PIN recovery & bad input resilience:** Malformed/short PIN inputs (`""`, `"12"`, `"abcd"`) must be rejected cleanly without throwing; `unlockIgnitionPin()` (via `POST /api/unlock_pin` or `ACTION_UNLOCK_PIN`) must dismiss an active lock immediately without disabling the user's saved PIN hash.

---

## File Structure

| File | Action | Responsibility |
|---|---|---|
| `PassatB7Connect/k4811_phone_unified/src/com/passatb7/headunit/OemOverlayState.java` | Create | Pure-Java state machines: Climatronic/Door delta detection, Smart Dock yield resolver, Ignition PIN SHA-256 salted hashing & wake/safety-yield evaluator |
| `PassatB7Connect/k4811_phone_unified/test/OemOverlayStateTest.java` | Create | Standalone JVM unit test suite verifying all state machines and Review Focus edge cases |
| `PassatB7Connect/k4811_phone_unified/src/com/passatb7/headunit/CarTelemetry.java` | Modify | Add volatile local-only AC fields (`acAuto`, `acDual`, `acFrontDefog`, `acRearDefog`, `acSeatHeatL`, `acSeatHeatR`, `acUpdateMs`) without touching `toJson()` |
| `PassatB7Connect/k4811_phone_unified/src/com/passatb7/headunit/CanBusMonitor.java` | Modify | Decode verified AC bytes in `parseAcStateParcel()`, add `EventListener` (`onAcStateUpdated`, `onDoorStateUpdated`) invoked on main Looper |
| `PassatB7Connect/k4811_phone_unified/src/com/passatb7/headunit/OemVehiclePopupController.java` | Create | Top-center frosted-glass 3.2 s Climatronic banner & Door/Trunk/Hood open banner (default OFF, manual trigger supported) |
| `PassatB7Connect/k4811_phone_unified/src/com/passatb7/headunit/IgnitionLockOverlayController.java` | Create | Full-screen dark-glass 4-digit Ignition PIN Lock overlay (default OFF), sleep-wake arming (> 60 s), safety yields, preview mode, remote/ADB unlock |
| `PassatB7Connect/k4811_phone_unified/src/com/passatb7/headunit/SmartDockOverlayController.java` | Create | Persistent frosted-glass Bottom/Left Smart Driving Dock, Standard/Compact presets, editable 6+Home app slots with async icon cache, Climatronic pill, Media/Volume popover, Vitals pill, Clock+Unread badge, `[▾]` collapse dot & long-press Turn Off menu |
| `PassatB7Connect/k4811_phone_unified/src/com/passatb7/headunit/NotificationBubbleController.java` | Modify | Expose `public int getUnreadCount()` |
| `PassatB7Connect/k4811_phone_unified/src/com/passatb7/headunit/AssistantHttpServer.java` | Modify | Add `POST /api/unlock_pin` (in `isPrivilegedMutator`) and `/api/dock/toggle` |
| `PassatB7Connect/k4811_phone_unified/src/com/passatb7/headunit/HeadunitMasterService.java` | Modify | Own lifecycle, 1 Hz ticks, CAN instant callbacks, screen/MCU/unlock receivers, host-visibility tracking, and public toggles/getters for all 3 controllers |
| `PassatB7Connect/k4811_phone_unified/src/com/passatb7/headunit/MainActivity.java` | Modify | Report `onResume`/`onPause` host visibility to service, handle `open_page` extra in `onCreate`/`onNewIntent`, wire `TopStatusRailView` Dock toggle |
| `PassatB7Connect/k4811_phone_unified/src/com/passatb7/headunit/ui/TopStatusRailView.java` | Modify | Add 1-tap `Dock` pill toggle next to `HUD` |
| `PassatB7Connect/k4811_phone_unified/src/com/passatb7/headunit/ui/SettingsDrawerView.java` | Modify | Add Smart Dock, Dock Style, OEM Car Popups, and Ignition PIN Lock controls |

---

### Task 1: Pure-Java Overlay State Machine (`OemOverlayState`), Verified AC Telemetry & Instant CAN Callbacks

**Files:**
- Create: `PassatB7Connect/k4811_phone_unified/src/com/passatb7/headunit/OemOverlayState.java`
- Create: `PassatB7Connect/k4811_phone_unified/test/OemOverlayStateTest.java`
- Modify: `PassatB7Connect/k4811_phone_unified/src/com/passatb7/headunit/CarTelemetry.java:57-62`
- Modify: `PassatB7Connect/k4811_phone_unified/src/com/passatb7/headunit/CanBusMonitor.java:39-138,319-340`

**Interfaces:**
- Produces:
  - `OemOverlayState.AcSnapshot` (immutable value holder: `boolean acOn, acAuto, acDual, acFrontDefog, acRearDefog; int fan, seatL, seatR; float leftTemp, rightTemp`) + `static AcSnapshot from(CarTelemetry t)` + `equals(Object)`
  - `OemOverlayState.AcDeltaTracker`: `public boolean onSample(AcSnapshot next)` (returns `false` on first snapshot to suppress boot spam; `true` only on subsequent changes)
  - `OemOverlayState.DoorDeltaTracker`: `public int onSample(int nextMask)` (returns `0` on first snapshot; returns newly opened bits `nextMask & ~prevMask` when any door opens, or `0` otherwise; `public boolean isAllClosed()` when `nextMask == 0`) + `public static String formatDoorMask(int mask)` (human-readable labels for bits `1=Front Left`, `2=Front Right`, `4=Rear Left`, `8=Rear Right`, `16=Trunk`, `32=Hood`)
  - `OemOverlayState.shouldShowDock(boolean enabled, boolean hostActivityVisible, boolean callShowing, int canGear, boolean ignitionLocked)` -> `boolean`
  - `OemOverlayState.shouldYieldIgnitionLock(boolean callShowing, int canGear, float speedKmh)` -> `boolean`
  - `OemOverlayState.shouldArmOnWake(boolean armed, boolean hasPinHash, long sleepDurationMs, float speedKmh)` -> `boolean` (requires `armed && hasPinHash && sleepDurationMs >= 60_000L && speedKmh <= 1.0f`)
  - `OemOverlayState.isValidPin(String pin)` -> `boolean` (exactly 4 ASCII digits `0-9`)
  - `OemOverlayState.hashPin(String salt, String pin)` -> `String` (hex SHA-256 of `salt + ":" + pin`)
  - `OemOverlayState.verifyPin(String salt, String expectedHash, String candidate)` -> `boolean` (constant-time compare)
  - `CanBusMonitor.EventListener`: `void onAcStateUpdated(); void onDoorStateUpdated();` + `public void setEventListener(EventListener l)`
  - `CarTelemetry` volatile fields: `acAuto`, `acDual`, `acFrontDefog`, `acRearDefog`, `acSeatHeatL`, `acSeatHeatR`, `acUpdateMs`

- [ ] **Step 1: Write the failing JVM unit test suite in `PassatB7Connect/k4811_phone_unified/test/OemOverlayStateTest.java`**

Cover all 5 Review Focus conditions plus core state transitions:
- `testAcDeltaSuppressesFirstBootSnapshotAndFiresOnChange()`: first snapshot returns `false`, identical repeat returns `false`, changing `leftTemp` / `fan` / `acAuto` / `seatL` returns `true`.
- `testDoorDeltaSuppressesInitialMaskAndFormatsOpenPanels()`: initial non-zero mask returns `0`; transitioning `0 -> 1|16` returns `1|16`; `formatDoorMask(1|16)` equals `"Front Left · Trunk"`; closing back to `0` returns `0`.
- `testDockYieldRules()`: returns `false` when `enabled=false`, `hostActivityVisible=true`, `callShowing=true`, `canGear==1` (Reverse), or `ignitionLocked=true`; returns `true` when `enabled=true` and all yield flags clear (`canGear==0`, `canGear==2`, `canGear==-1`).
- `testIgnitionArmingAndSafetyYield()`: `shouldArmOnWake` returns `false` if `sleepDurationMs < 60000L` (59999 ms) or `speedKmh > 1.0f` (1.5 km/h) or `!hasPinHash`; returns `true` at `60000L` and `0.0f`; `shouldYieldIgnitionLock` returns `true` for `canGear==1`, `callShowing=true`, or `speedKmh > 1.0f`.
- `testPinValidationAndSaltedSha256()`: `isValidPin` rejects `null`, `""`, `"12"`, `"12345"`, `"12ab"`, accepts `"0429"`; `hashPin`/`verifyPin` matches exact PIN and rejects wrong PIN or mismatched salt.

- [ ] **Step 2: Run test compile to verify it fails**

Run:
```pwsh
javac -encoding UTF-8 -source 1.8 -target 1.8 -d C:\Users\silvio.suljic\.gemini\antigravity\brain\772bacc1-137a-4360-b1ed-faa1d1911a24\scratch\test_classes PassatB7Connect\k4811_phone_unified\test\OemOverlayStateTest.java
```
Expected: FAIL (`cannot find symbol: class OemOverlayState`).

- [ ] **Step 3: Implement `OemOverlayState.java`, extend `CarTelemetry.java`, and update `CanBusMonitor.java`**

1. Create `OemOverlayState.java` implementing all interfaces above using `java.security.MessageDigest` (`SHA-256`) and constant-time equality; keep it pure Java 8 with zero `android.*` imports except optional `CarTelemetry` reference (so `CarTelemetry.java` compiles cleanly alongside it on JVM without `android.jar`? Note: `CarTelemetry` imports `org.json.JSONObject` from `android.jar`, so pass `C:\Developer\sdk\platforms\android-34\android.jar` on `-cp` when compiling tests, and keep `OemOverlayState.AcSnapshot` constructible via both explicit args and `from(CarTelemetry)`).
2. In `CarTelemetry.java` (lines 58–62), add the 7 `public volatile` local-only AC fields (`acAuto`, `acDual`, `acFrontDefog`, `acRearDefog`, `acSeatHeatL`, `acSeatHeatR`, `acUpdateMs`). Verify `toJson()` is NOT modified.
3. In `CanBusMonitor.java`:
   - Add `public interface EventListener { void onAcStateUpdated(); void onDoorStateUpdated(); }` and `public void setEventListener(EventListener l)`.
   - In `parseAcStateParcel(Parcel p)` (lines 326–339), capture `auto`, `frontDefog`, `backDefog`, `dual`, `seatHeatL` (clamped `0..3`), `seatHeatR` (clamped `0..3`), set `telemetry.acUpdateMs = System.currentTimeMillis()`, leave bytes 1–3 and the 5 `insideOut..down` bytes skipped, and dispatch `listener.onAcStateUpdated()` on `handler`.
   - In `canReceiver.onReceive()` (lines 108–118) and `parseCarInfoParcel()` when `doorMask` updates, dispatch `listener.onDoorStateUpdated()` on `handler`.

- [ ] **Step 4: Run JVM unit tests and verify all pass**

Run:
```pwsh
javac -encoding UTF-8 -source 1.8 -target 1.8 -cp C:\Developer\sdk\platforms\android-34\android.jar -d C:\Users\silvio.suljic\.gemini\antigravity\brain\772bacc1-137a-4360-b1ed-faa1d1911a24\scratch\test_classes PassatB7Connect\k4811_phone_unified\src\com\passatb7\headunit\CarTelemetry.java PassatB7Connect\k4811_phone_unified\src\com\passatb7\headunit\OemOverlayState.java PassatB7Connect\k4811_phone_unified\test\OemOverlayStateTest.java && java -cp "C:\Users\silvio.suljic\.gemini\antigravity\brain\772bacc1-137a-4360-b1ed-faa1d1911a24\scratch\test_classes;C:\Developer\sdk\platforms\android-34\android.jar" OemOverlayStateTest
```
Expected: PASS (`All OemOverlayStateTest assertions passed`).

- [ ] **Step 5: Commit Task 1**

```bash
git add PassatB7Connect/k4811_phone_unified/src/com/passatb7/headunit/OemOverlayState.java PassatB7Connect/k4811_phone_unified/src/com/passatb7/headunit/CarTelemetry.java PassatB7Connect/k4811_phone_unified/src/com/passatb7/headunit/CanBusMonitor.java PassatB7Connect/k4811_phone_unified/test/OemOverlayStateTest.java
git commit -m "feat(k4811): add OEM overlay state machine, verified AC telemetry, and instant CAN callbacks"
```

---

### Task 2: Contextual OEM Vehicle Popups (`OemVehiclePopupController`)

**Files:**
- Create: `PassatB7Connect/k4811_phone_unified/src/com/passatb7/headunit/OemVehiclePopupController.java`

**Interfaces:**
- Consumes: `CarTelemetry`, `OemOverlayState.AcSnapshot`, `OemOverlayState.AcDeltaTracker`, `OemOverlayState.DoorDeltaTracker`, `UiKit`
- Produces:
  - `public final class OemVehiclePopupController`
  - `public OemVehiclePopupController(Context ctx)`
  - `public static boolean isEnabled(Context ctx)` (default `false` in `SharedPreferences` `"pb7_oem_popups"`, key `"popups_enabled"`)
  - `public static void setEnabled(Context ctx, boolean en)`
  - `public boolean toggle()`
  - `public void onAcUpdate(CarTelemetry t)` (checks `AcDeltaTracker`; shows 3.2 s Climatronic banner only if enabled and changed)
  - `public void showClimateManual(CarTelemetry t)` (shows 4.0 s Climatronic banner immediately regardless of auto-popup pref—called when user taps Climatronic strip on Smart Dock)
  - `public void onDoorUpdate(CarTelemetry t)` (checks `DoorDeltaTracker`; shows Door/Trunk/Hood banner if enabled and new bits opened; schedules 2.0 s dismiss when `doorMask == 0`)
  - `public void hideAll()`

- [ ] **Step 1: Implement `OemVehiclePopupController.java`**

Build two sleek top-center (`Gravity.TOP | Gravity.CENTER_HORIZONTAL`, `y = UiKit.dp(ctx, 20)`, `TYPE_APPLICATION_OVERLAY`, `FLAG_NOT_FOCUSABLE | FLAG_NOT_TOUCH_MODAL | FLAG_LAYOUT_IN_SCREEN`) frosted-glass banners:
1. **Climatronic Banner:**
   - Dark-glass card (`0xEE0A111D` night / `0xE8101A2B` day, `16dp` radius, cyan/amber subtle border, elevation `12dp`).
   - Left temp (`21.0°`) and Right temp (`22.0°`) rendered at `28sp` bold with temperature-adaptive color (`< 20°C` cyan `#38BDF8`, `20–23°C` white `#F8FAFC`, `> 23°C` warm amber `#F59E0B`; `"OFF"` muted when `!acOn`).
   - Center column: 7-segment visual fan bar (`acFanLevel`, `0..7` lit cyan segments) + compact glowing chips for active flags (`AUTO`, `DUAL`, `FRONT DEFOG`, `REAR DEFOG`, `SEAT L/R` if `> 0`).
   - Tap anywhere on banner dismisses immediately; auto-dismisses `3200 ms` after last update (`4000 ms` for manual trigger). Always runs `WindowManager` mutations on main `Handler`.
2. **Door / Trunk / Hood Banner:**
   - Dark-glass warning card (`0xF01C0E12`, red/amber border `#EF4444`, `14dp` radius) displaying `"VEHICLE OPEN"` header + `OemOverlayState.formatDoorMask(t.doorMask)`.
   - Auto-dismisses `2000 ms` after `doorMask == 0`, after `5000 ms` max timeout, or on tap.

- [ ] **Step 2: Compile-verify `phone-release.apk` builds cleanly with the new class**

Run:
```pwsh
python build_tools.py PassatB7Connect/k4811_phone_unified K4811_APKs_Mod/phone-release.apk
```
Expected: Exit code `0`, `Verified using v1 scheme ... v2 scheme ... v3 scheme`.

- [ ] **Step 3: Commit Task 2**

```bash
git add PassatB7Connect/k4811_phone_unified/src/com/passatb7/headunit/OemVehiclePopupController.java
git commit -m "feat(k4811): add OEM Climatronic and Door contextual popup banners"
```

---

### Task 3: Opt-In Ignition Wake PIN Lock (`IgnitionLockOverlayController`)

**Files:**
- Create: `PassatB7Connect/k4811_phone_unified/src/com/passatb7/headunit/IgnitionLockOverlayController.java`

**Interfaces:**
- Consumes: `CarTelemetry`, `OemOverlayState` (`isValidPin`, `hashPin`, `verifyPin`, `shouldArmOnWake`, `shouldYieldIgnitionLock`), `UiKit`
- Produces:
  - `public final class IgnitionLockOverlayController`
  - `public interface Listener { void onLockStateChanged(boolean locked); }`
  - `public IgnitionLockOverlayController(Context ctx, Listener listener)`
  - `public static boolean isArmed(Context ctx)` (default `false` in prefs `"pb7_ign_lock"`, requires non-empty `pin_hash`)
  - `public static boolean hasPin(Context ctx)`
  - `public static boolean setPin(Context ctx, String pin4)` (generates random hex salt if absent, stores SHA-256 hash; returns `false` if invalid)
  - `public static void clearPinAndDisable(Context ctx)`
  - `public static void setArmed(Context ctx, boolean armed)` (refuses to arm if `!hasPin(ctx)`)
  - `public boolean isLocked()` (whether lock is currently active/pending unlock)
  - `public boolean isOverlayShowing()`
  - `public void onSleepStart()` (records `SystemClock.elapsedRealtime()` sleep start timestamp)
  - `public void onWakeEvent(CarTelemetry t, boolean callShowing)` (checks `shouldArmOnWake`; shows lock overlay if eligible and not yielding)
  - `public void onColdBoot(CarTelemetry t, boolean callShowing)` (locks if armed, `hasPin`, and stationary `effectiveSpeedKmh() <= 1.0f`)
  - `public void showPreview()` (explicit preview mode from Settings so user verifies unlock)
  - `public void updateYieldState(CarTelemetry t, boolean callShowing)` (immediately hides overlay while `shouldYieldIgnitionLock` is true; re-shows only if still `locked` and stationary/clear)
  - `public void forceUnlock()` (clears `locked` and dismisses overlay — called by `POST /api/unlock_pin` and `ACTION_UNLOCK_PIN`)
  - `public void hide()` (cleanup for `onDestroy()`)

- [ ] **Step 1: Implement `IgnitionLockOverlayController.java`**

Build a full-screen dark-glass OEM overlay (`MATCH_PARENT x MATCH_PARENT`, `TYPE_APPLICATION_OVERLAY`, focusable without `FLAG_NOT_FOCUSABLE`, `FLAG_LAYOUT_IN_SCREEN | FLAG_FULLSCREEN`):
- Header: `"PASSAT B7 · IGNITION LOCK"` + live `HH:mm` clock.
- 4 circular PIN indicator dots (filled cyan as digits entered, brief red shake/message `"Incorrect PIN"` + clear on mismatch).
- Large glove-friendly `3x4` numeric keypad (`1–9`, `Clear`, `0`, `⌫`) built with `UiKit.rippleRect` (`minHeight >= 56dp`).
- Entering the 4th digit verifies immediately via `OemOverlayState.verifyPin`; on match, dismisses overlay and invokes `listener.onLockStateChanged(false)`.
- `updateYieldState` ensures `canGear == 1`, `callShowing == true`, or `effectiveSpeedKmh() > 1.0f` immediately removes the overlay view without losing `locked` state (except moving `> 1.0f` during a wake glitch never locks in the first place).

- [ ] **Step 2: Compile-verify `phone-release.apk`**

Run:
```pwsh
python build_tools.py PassatB7Connect/k4811_phone_unified K4811_APKs_Mod/phone-release.apk
```
Expected: Exit code `0`.

- [ ] **Step 3: Commit Task 3**

```bash
git add PassatB7Connect/k4811_phone_unified/src/com/passatb7/headunit/IgnitionLockOverlayController.java
git commit -m "feat(k4811): add opt-in Ignition Wake PIN lock with safety yields"
```

---

### Task 4: Persistent Frosted-Glass Smart Driving Dock (`SmartDockOverlayController`)

**Files:**
- Create: `PassatB7Connect/k4811_phone_unified/src/com/passatb7/headunit/SmartDockOverlayController.java`

**Interfaces:**
- Consumes: `CarTelemetry`, `OemOverlayState.shouldShowDock`, `UiKit`
- Produces:
  - `public final class SmartDockOverlayController`
  - `public interface Callbacks`:
    - `void onOpenMainPage(int pageIndex);` (`0 = Drive`, `1 = Phone`, `2 = Health`)
    - `void onOpenNotifications();`
    - `void onTapClimate(CarTelemetry t);`
    - `void onDockEnabledChanged(boolean enabled);`
    - `int getUnreadNotifCount();`
  - `public static final int POS_BOTTOM = 0; public static final int POS_LEFT = 1;`
  - `public static final int SIZE_STANDARD = 0; public static final int SIZE_COMPACT = 1;`
  - `public SmartDockOverlayController(Context ctx, Callbacks callbacks)`
  - `public static boolean isEnabled(Context ctx)` (default `true` in prefs `"pb7_smart_dock"`, key `"dock_enabled"`)
  - `public static void setEnabled(Context ctx, boolean en)`
  - `public static int getPosition(Context ctx)` / `setPosition(Context ctx, int pos)`
  - `public static int getSizePreset(Context ctx)` / `setSizePreset(Context ctx, int size)`
  - `public static boolean isEditLocked(Context ctx)` / `setEditLocked(Context ctx, boolean locked)`
  - `public boolean toggle()`
  - `public void applyStyle(int pos, int size)` (persists and rebuilds overlay cleanly if showing)
  - `public void setHostActivityVisible(boolean visible)`
  - `public void update(CarTelemetry t, boolean callShowing, boolean ignitionLocked)` (called at 1 Hz and on instant CAN callbacks; evaluates `shouldShowDock`, attaches/detaches view as needed, and dirty-checks text/color updates)
  - `public void hide()` (cleanup + shuts down background icon executor)

- [ ] **Step 1: Implement `SmartDockOverlayController.java`**

Implement all spec requirements cleanly in pure Java 8:
1. **Default App Slots & Async Icon Cache:**
   - Home button (fixed slot 0, `ACTION_MAIN` + `CATEGORY_HOME`) + 6 customizable slots stored in `SharedPreferences` (`slot_pkg_0..5`):
     - Default slot 0 (Nav): first installed of `com.waze`, `com.google.android.apps.maps`
     - Default slot 1 (Music): first installed of `com.vivi.vivimusic`, `it.vfsfitvnm.vimusic`, `com.spotify.music`, `com.nwd.bt.music`
     - Default slot 2 (Phone): special token `"@pb7:phone"` -> `callbacks.onOpenMainPage(1)`
     - Default slot 3 (360° AVM): first installed of `com.ivicar.avm`, `com.nwd.carkit360camera`
     - Default slot 4 (DSP): `com.nwd.audioset`
     - Default slot 5 (Cockpit): special token `"@pb7:drive"` -> `callbacks.onOpenMainPage(0)`
   - Load/scale installed app icons on a dedicated single-thread `ExecutorService` (`iconExec`) and post `Bitmap`s back to main `Handler` (fallback to crisp styled glyph badges if package not installed).
   - Long-pressing any customizable slot when `!isEditLocked` opens an `AlertDialog` (`TYPE_APPLICATION_OVERLAY`) listing launchable installed apps (+ special Passat Phone/Cockpit targets) to reassign that slot.
2. **Bottom Mode (`58dp` Standard / `48dp` Compact, `6dp` floating margin) & Left Mode (`64dp` / `54dp` vertical rail):**
   - Frosted dark-glass rounded bar (`0xEB0A101A` night / `0xE6111B2B` day, specular `1dp` border, elevation `10dp`, `FLAG_NOT_FOCUSABLE | FLAG_NOT_TOUCH_MODAL | FLAG_LAYOUT_IN_SCREEN`).
   - **Climatronic Pill:** Shows `L° · [AUTO/AC] · fan bars · R°` (or `AC OFF`). Tapping calls `callbacks.onTapClimate(lastTelemetry)`.
   - **Media & Volume Control (Bottom mode):** Compact ellipsized `mediaTrack` (tap launches Music slot) + `🔊` button opening a dismissible floating volume popover (`SeekBar` + Mute toggle for `AudioManager.STREAM_MUSIC`, auto-hides after 4 s idle).
   - **Vitals Pill:** Live `km/h` + DQ250 gear badge (`P/R/N/D1..D6`), ambient temp (`canOutTemp`), dynamic alert accent (red for `dpfRegenActive`, over-speed, or `doorMask != 0`; amber for headlights/night). Tapping opens `PAGE_HEALTH` if warning active else `PAGE_DRIVE`.
   - **Clock + Unread Dot:** `HH:mm` + red badge dot when `callbacks.getUnreadNotifCount() > 0`. Tapping calls `callbacks.onOpenNotifications()`.
   - **`[▾]` Collapse Button:** Collapses the bar into a draggable `42x42 dp` translucent floating **VW / Speed dot** persisted at `(dot_x, dot_y)`. Tapping dot expands back to the bar.
   - **Long-Press Quick Menu** (on dot OR clock/bar background): Overlay dialog with:
     1. `Turn Off Smart Dock` (calls `setEnabled(ctx, false)`, hides immediately, notifies `callbacks.onDockEnabledChanged(false)`)
     2. `Switch Position (Bottom ↔ Left)`
     3. `Switch Size (Standard ↔ Compact)`
     4. `Lock / Unlock App Editing`
     5. `Reset Default App Slots`
3. **Dirty Checking:** Cache last rendered strings (`lastSpeedGear`, `lastClimate`, `lastMedia`, `lastClock`, `lastNight`, `lastAlert`, `lastUnread`) so 1 Hz ticks only call `setText`/`setBackground` on actual changes.

- [ ] **Step 2: Compile-verify `phone-release.apk`**

Run:
```pwsh
python build_tools.py PassatB7Connect/k4811_phone_unified K4811_APKs_Mod/phone-release.apk
```
Expected: Exit code `0`.

- [ ] **Step 3: Commit Task 4**

```bash
git add PassatB7Connect/k4811_phone_unified/src/com/passatb7/headunit/SmartDockOverlayController.java
git commit -m "feat(k4811): add frosted-glass Smart Driving Dock overlay with collapse and app customization"
```

---

### Task 5: Wire Service, UI Controls, Remote Unlock & Verify Full Build + Tests

**Files:**
- Modify: `PassatB7Connect/k4811_phone_unified/src/com/passatb7/headunit/NotificationBubbleController.java:68-100`
- Modify: `PassatB7Connect/k4811_phone_unified/src/com/passatb7/headunit/AssistantHttpServer.java:165-177,488-496`
- Modify: `PassatB7Connect/k4811_phone_unified/src/com/passatb7/headunit/HeadunitMasterService.java:85-100,290-425,520-535,740-765,1325-1340`
- Modify: `PassatB7Connect/k4811_phone_unified/src/com/passatb7/headunit/MainActivity.java:120-210`
- Modify: `PassatB7Connect/k4811_phone_unified/src/com/passatb7/headunit/ui/TopStatusRailView.java:18-135`
- Modify: `PassatB7Connect/k4811_phone_unified/src/com/passatb7/headunit/ui/SettingsDrawerView.java:60-185,330-420`

**Interfaces:**
- Consumes: `SmartDockOverlayController`, `OemVehiclePopupController`, `IgnitionLockOverlayController`, `CanBusMonitor.EventListener`
- Produces:
  - `NotificationBubbleController.getUnreadCount()` -> `int`
  - `HeadunitMasterService`:
    - `public static final String ACTION_UNLOCK_PIN = "com.passatb7.headunit.ACTION_UNLOCK_PIN";`
    - `public boolean toggleSmartDock()` / `public boolean isSmartDockEnabled()`
    - `public boolean toggleOemPopups()` / `public boolean isOemPopupsEnabled()`
    - `public void setHostActivityVisible(boolean visible)`
    - `public void unlockIgnitionPin()`
    - `public SmartDockOverlayController getSmartDock()`
    - `public OemVehiclePopupController getOemPopups()`
    - `public IgnitionLockOverlayController getIgnitionLock()`
  - `AssistantHttpServer`: `POST /api/unlock_pin` (privileged mutator) and `/api/dock/toggle`
  - `MainActivity`: `public static final String EXTRA_OPEN_PAGE = "open_page";`

- [ ] **Step 1: Add `getUnreadCount()` to `NotificationBubbleController.java` and routes to `AssistantHttpServer.java`**

1. In `NotificationBubbleController.java`, add `public int getUnreadCount() { return unreadCount; }`.
2. In `AssistantHttpServer.java`:
   - Add `|| "/api/unlock_pin".equals(path)` to `isPrivilegedMutator`.
   - Handle `/api/unlock_pin`: calls `HeadunitMasterService.sInstance.unlockIgnitionPin()` and responds `{"ok":true,"unlocked":true}`.
   - Handle `/api/dock/toggle`: calls `HeadunitMasterService.sInstance.toggleSmartDock()` and responds `{"ok":true,"enabled":<bool>}`.

- [ ] **Step 2: Wire all 3 controllers into `HeadunitMasterService.java`**

1. Instantiate `oemPopups`, `ignitionLock`, and `smartDock` in `onCreate()` (after `notifBubbles`, `overlay`, `canMonitor`).
2. Register `canMonitor.setEventListener(...)`:
   - `onAcStateUpdated()`: calls `oemPopups.onAcUpdate(TELEMETRY)` and refreshes `smartDock`.
   - `onDoorStateUpdated()`: calls `oemPopups.onDoorUpdate(TELEMETRY)` and refreshes `smartDock`.
3. Register dynamic `BroadcastReceiver` in `onCreate()` (and unregister in `onDestroy()`) for `Intent.ACTION_SCREEN_OFF` (`ignitionLock.onSleepStart()`), `Intent.ACTION_SCREEN_ON` (`ignitionLock.onWakeEvent(...)`), and `ACTION_UNLOCK_PIN` (`unlockIgnitionPin()`).
4. In `onStartCommand()`'s `ACTION_MCU_STATE_CHANGE` handler: call `ignitionLock.onSleepStart()` when `isSleep`, and `ignitionLock.onWakeEvent(TELEMETRY, isCallOverlayShowing())` on wake.
5. In `sampleAndLog()`: track `canAccOn` `0 -> 1` transitions (`onSleepStart` when `canAccOn == 0`, `onWakeEvent` on `0 -> 1`), call `ignitionLock.updateYieldState(TELEMETRY, isCallOverlayShowing())`, and call `smartDock.update(TELEMETRY, isCallOverlayShowing(), ignitionLock.isLocked())`.
6. Clean up `smartDock.hide()`, `oemPopups.hideAll()`, `ignitionLock.hide()`, and unregister screen receiver in `onDestroy()`.
7. Add public toggle/getter/host-visibility/unlock methods and broadcast `ACTION_UI_STATE_CHANGED` when dock state changes from dock long-press menu.

- [ ] **Step 3: Wire `MainActivity.java`, `TopStatusRailView.java`, and `SettingsDrawerView.java`**

1. **`MainActivity.java`:**
   - Add `EXTRA_OPEN_PAGE = "open_page"` handling in `onCreate()` and `onNewIntent()` (`selectPage(p)` for valid `0..3`).
   - In `onResume()` / `onPause()` (and `onServiceConnected`), call `service.setHostActivityVisible(isResumed)` so Smart Dock automatically yields while `MainActivity` is open.
   - Implement `TopStatusRailView.Listener.onToggleDock()` calling `service.toggleSmartDock()` and refreshing the top rail.
2. **`TopStatusRailView.java`:**
   - Add `void onToggleDock();` to `Listener`.
   - Add compact `Dock` button right next to `HUD`; style highlighted (`ACCENT_BLUE` / `ACCENT_CYAN` border) when `service.isSmartDockEnabled()`.
3. **`SettingsDrawerView.java`:**
   - Under `AUTOMATION, OVERLAYS & SECURITY`, add a clean row for:
     - `Smart Dock: ON/OFF`
     - `Dock Style` (opens dialog to pick Bottom/Left, Standard/Compact, Edit Lock, or Reset Slots)
     - `OEM Car Popups: ON/OFF` (with toast tip on enable noting stock NWD AC/Door popups can be turned off in NWD Car Settings to avoid duplicates)
     - `Ignition PIN Lock: OFF/Armed` (opens dialog to Set 4-Digit PIN, Arm/Disarm toggle, Test Lock Preview, or Clear PIN)

- [ ] **Step 4: Run full JVM test suite, Firestore key-count check, and full `phone-release.apk` build**

Run:
```pwsh
javac -encoding UTF-8 -source 1.8 -target 1.8 -cp C:\Developer\sdk\platforms\android-34\android.jar -d C:\Users\silvio.suljic\.gemini\antigravity\brain\772bacc1-137a-4360-b1ed-faa1d1911a24\scratch\test_classes PassatB7Connect\k4811_phone_unified\src\com\passatb7\headunit\CarTelemetry.java PassatB7Connect\k4811_phone_unified\src\com\passatb7\headunit\OemOverlayState.java PassatB7Connect\k4811_phone_unified\test\OemOverlayStateTest.java && java -cp "C:\Users\silvio.suljic\.gemini\antigravity\brain\772bacc1-137a-4360-b1ed-faa1d1911a24\scratch\test_classes;C:\Developer\sdk\platforms\android-34\android.jar" OemOverlayStateTest && python build_tools.py PassatB7Connect/k4811_phone_unified K4811_APKs_Mod/phone-release.apk
```
Expected:
- `All OemOverlayStateTest assertions passed`
- `build_tools.py` exits `0` and verifies v1/v2/v3 signatures on `K4811_APKs_Mod/phone-release.apk`
- `git diff PassatB7Connect/firebase_cloud/firestore.rules` is empty (no rules drift) and `CarTelemetry.toJson()` key count is unchanged.

- [ ] **Step 5: Commit Task 5**

```bash
git add PassatB7Connect/k4811_phone_unified/src/com/passatb7/headunit/
git commit -m "feat(k4811): wire Smart Dock, OEM Car Popups, Ignition PIN Lock into service and UI"
```
