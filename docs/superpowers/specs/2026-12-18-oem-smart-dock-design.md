# Passat B7 K4811 — OEM Smart Driving Dock & Contextual Car Overlays

**Date:** 2026-12-18  
**Target Module:** `PassatB7Connect/k4811_phone_unified` (`com.nwd.android.phone` / `phone-release.apk`)  
**Status:** Ready for user approval (builder-reviewed)

---

## 1. Intent & Why

The K4811 headunit already has deep VW Passat B7 PQ46 hardware integration inside `HeadunitMasterService` (1 Hz CANBUS + OBD2 + DQ250 gear + dual-zone Climatronic + 8-zone PDC + DPF regen + curb camera + notification bubbles), alongside Dudu Launcher `1.016020` for home-screen PiP maps.

However, the moment the driver leaves `MainActivity` for Waze, Google Maps, ViViMusic, or YouTube, the modern OEM car cockpit experience disappears—leaving raw Android 10 chrome plus a tiny floating speed pill (`HudOverlayController`). The user wants the **modern, factory-integrated automotive UI aesthetic of DUDUOS 3.8** across the whole headunit, **with zero friction to disable** if they decide they don't like it.

---

## 2. Goals, Non-Goals & Anti-Goals

### Goals
1. **Cohesive OEM Look Across Every App:** A persistent, frosted-dark-glass VW MIB3 / DUDUOS 3.8-inspired **Smart Driving Dock** anchored to the bottom or left screen edge, adapting automatically to CANBUS headlights / astro night mode.
2. **Zero-Friction Turn-Off & Collapse (User Requirement):**
   - Instant 1-tap toggle right in `TopStatusRailView` (`Dock` pill) and `SettingsDrawerView`.
   - Instant 1-tap `[▾]` collapse on the dock itself (shrinks to a tiny draggable translucent VW dot) + long-press **"Turn Off Smart Dock"** action right at the top of the dock's quick menu.
   - **Never blocks critical UI or safety views:** Automatically yields (hides temporarily without altering the user's enabled preference) whenever `MainActivity` is resumed (so it never covers `MainActivity`'s 48 dp bottom tab bar), whenever `CallOverlayController` is showing an active call modal, or whenever reverse gear (`canGear == 1`) is engaged.
3. **Live Passat B7 Vehicle Integration in the Dock:**
   - Editable Quick-App rail (Home, Navigation, Music, Phone, 360° AVM, AK7604 DSP, Passat Cockpit) with long-press edit/lock toggle (inspired by DUDUOS 3.8).
   - Live Dual-Zone Climatronic strip (`21.0°` · `AUTO` · Fan bars · `22.0°`) driven directly by `CanBusMonitor`.
   - Live OEM Vehicle Status strip (Speed + DQ250 Gear badge `D4`, outside temp, active alert tint for DPF Regen / Speed Limit / Door Open, compact Media & Volume control, and a Clock pill that opens `NotificationBubbleController.showDrawer()`).
4. **Contextual OEM Popups (Independent Opt-In Toggle):**
   - Sleek 3-second glassmorphic **Climatronic Banner** that slides in smoothly whenever the driver turns the physical Passat Climatronic dials (temp, fan, AUTO, DUAL, defog, seat heat).
   - Sleek **Door / Trunk / Hood Open Banner** whenever a door/trunk/hood opens.
5. **Optional Ignition / ACC Wake PIN Lock (Independent Opt-In Toggle, Default OFF):**
   - DUDUOS 3.8-style dark-glass OEM numeric keypad lock shown when ignition wakes after sleep, with strict driving-safety yield rules and a remote/ADB unlock safety valve.

### Non-Goals
- Replacing Dudu Launcher `1.016020` as the Android `HOME` activity (keeps existing PiP map support intact).
- Low-Speed PDC proximity popup card (cut — 360° AVM, `CurbCamOverlayController`, stock NWD radar, and `DriveDashboardView` already cover parking/PDC; adding another overlay would cause parking-screen clutter).
- Modifying `CanRuleConfig_mod.xml` or shipping a new Magisk ZIP (this stays a clean **single-APK** update to `phone-release.apk`).
- Writing Climatronic commands back to the PQ46 CANBUS (Raise PQ46 Climatronic CANBUS is read-only from Android).
- Modifying `firestore.rules` or adding new keys to the Firestore `telemetry` document (must preserve `<= 75` key cap).
- Introducing Gradle, AndroidX, or any third-party UI libraries (strictly zero-dependency Java 8 + Android SDK API 26–34).

### Anti-Goals (Failure Modes to Avoid)
- **Touch Deadlock / Covered Controls:** Dock must NEVER consume touches outside its own compact bounds (`FLAG_NOT_FOCUSABLE | FLAG_NOT_TOUCH_MODAL`) and must auto-hide inside `MainActivity` so the bottom 4-tab bar is always 100% accessible.
- **Duplicate Popups by Surprise:** Because `CanRuleConfig_mod.xml` currently leaves stock NWD Climatronic/Door popups active (`air_switch="1"`, `door_not_show="2"`), `OEM Car Popups` defaults to **OFF** on upgrade so the user never gets duplicate popups unexpectedly.
- **Unsafe Lockout:** Ignition PIN Lock must NEVER appear while driving (`effectiveSpeedKmh() > 1.0f`), must always yield to Reverse (`canGear == 1`) and incoming/active calls, and must always have a remote/ADB unlock recovery path.
- **Main-Thread Stalls or Network Calls:** All UI updates from `HeadunitMasterService.sampleAndLog()` must dirty-check cached values and never touch disk/network synchronously on the main Looper.

---

## 3. Approaches Considered

| Approach | Description | Tradeoffs | Decision |
|---|---|---|---|
| **1. Persistent OEM Smart Driving Dock + Contextual Car Popups** | Add a frosted-glass bottom/left overlay dock, live Climatronic/Door popups, and optional Ignition PIN lock inside `HeadunitMasterService` (`phone-release.apk`). Keeps Dudu Launcher `1.016020` for home/PiP. | Uses ~54–58 dp edge space over 3rd-party apps when expanded (mitigated by 1-tap `[▾]` collapse dot + 1-tap turn-off + auto-hide inside `MainActivity`). PQ46 AC is read-only display. | **Selected** — highest visual & daily impact across *every* app, zero risk to Dudu PiP, single-APK deployment. |
| **2. Full Passat B7 Smart Driving Home Launcher** | Make `MainActivity` a `CATEGORY_HOME` launcher replacing Dudu Launcher entirely. | Loses Dudu Launcher's working live embedded PiP maps; much larger scope and maintenance burden. | Rejected |
| **3. Non-Intrusive Pill Polish + Utility Pack** | Keep apps 100% full-screen; only redesign the small `HudOverlayController` pill + add popups and a split-APK installer. | Zero edge space used, but lacks the unmistakable always-on OEM car infotainment dock feel. | Rejected |

---

## 4. Detailed Architecture & Component Design

All new code lives inside `PassatB7Connect/k4811_phone_unified/src/com/passatb7/headunit/` and compiles cleanly via `build_tools.py` (`aapt2` + `javac` + `d8` min-API 26 + `apksigner`).

### 4.1 Verified In-Memory Climatronic Fields (`CarTelemetry.java` & `CanBusMonitor.java`)
`CanBusMonitor.parseAcStateParcel(Parcel p)` already reads the known head layout of `com.nwd.can.sdk.data.AirConditionState`. Capture ONLY the verified fields (leaving the 5 unverified `insideOut..down` vent/recirc bytes skipped so polarity is never guessed):
- Byte 0: `acOn` (`boolean`, already captured)
- Bytes 1–3: skipped (`acMode`, `ptc`, `econ`)
- Byte 4: `acAuto` (`boolean`, `!= 0`)
- Byte 5: `acFrontDefog` (`boolean`, `!= 0`)
- Byte 6: `acRearDefog` (`boolean`, `!= 0`)
- Byte 7: `acDual` (`boolean`, `!= 0`)
- Bytes 8–12: skipped (`insideOut..down` — 5 bytes, unverified order/polarity)
- Byte 13: `acFanLevel` (`int`, already captured)
- Byte 14: `acSeatHeatL` (`int`, `0..3` clamped)
- Byte 15: `acSeatHeatR` (`int`, `0..3` clamped)
- Float 16: `acLeftTemp` (`float`, already captured)
- Float 20: `acRightTemp` (`float`, already captured)
- Plus `acUpdateMs` (`long`)

**Callbacks:** Add an optional `EventListener` interface on `CanBusMonitor` (`onAcStateUpdated()`, `onDoorStateUpdated()`) invoked on the main Looper so `SmartDockOverlayController` and `OemVehiclePopupController` react in **< 50 ms** when the driver turns a Climatronic dial or opens a door, instead of waiting for the 1 Hz `sampleAndLog()` tick.

**Firestore Cap Invariant:** Store all newly captured AC fields as `public volatile` on `CarTelemetry` for local UI **only**—do **NOT** serialize them in `CarTelemetry.toJson()` or `FirebaseCloudClient` Firestore maps (`<= 75` keys preserved).

### 4.2 `SmartDockOverlayController.java` (New)
Persistent `WindowManager` overlay (`TYPE_APPLICATION_OVERLAY`, `FLAG_NOT_FOCUSABLE | FLAG_NOT_TOUCH_MODAL | FLAG_LAYOUT_IN_SCREEN`) managed by `HeadunitMasterService`.

#### Visual Layout (Bottom Mode — default; Left-Side Vertical Mode also supported)
```text
┌──────────────────────────────────────────────────────────────────────────────────┐
│ [⌂][🗺][🎵][📞][360][DSP][🚗] │ 21.0° ❄ ▓▓▓░░ 22.0° │ ♪ Track  🔊 │ 64 D4 │ 14° │ 22:15 [▾] │
└──────────────────────────────────────────────────────────────────────────────────┘
```
* **Styling:** Layered dark-glass bar (`#EB0A101A` night / `#E6111B2B` day, subtle specular top border `#33FFFFFF` with cyan day accent or amber night accent matching headlights/`astroNight`, `14dp` rounded floating container with `6dp` edge margin so it looks like VW MIB3 / DUDUOS 3.8 rather than a flat Android navbar).
* **Size Presets:** `Compact` (48 dp) and `Standard` (58 dp, default).
* **Dock Position:** `Bottom` (default) or `Left` (vertical rail; hides wide media track title to fit cleanly).
* **Collapse & Easy Turn-Off:**
  - `[▾]` button collapses the dock into a compact, draggable `42x42 dp` translucent floating **VW / Speed dot** parked at the screen edge.
  - Tap dot → expand dock immediately.
  - Long-press dot OR long-press clock/empty region of dock → crisp **Quick Dock Menu** dialog:
    1. **Turn Off Smart Dock** (disables immediately, persists `dock_enabled = false`)
    2. **Switch Position (Bottom ↔ Left)**
    3. **Switch Size (Standard ↔ Compact)**
    4. **Lock / Unlock App Editing** (prevents accidental slot edits while driving)
    5. **Reset Default App Slots**
* **Interactive Zones:**
  - **Quick App Slots (Home + 6 customizable slots):**
    1. `Home` (`ACTION_MAIN` + `CATEGORY_HOME`)
    2. `Nav` (auto-resolves `com.waze` → `com.google.android.apps.maps`)
    3. `Music` (auto-resolves `com.vivi.vivimusic` → `it.vfsfitvnm.vimusic` → `com.spotify.music` → `com.nwd.bt.music`)
    4. `Phone` (`MainActivity` with Intent extra `open_page = 1`)
    5. `360°` (`com.ivicar.avm` → fallback `com.nwd.carkit360camera`)
    6. `DSP` (`com.nwd.audioset`)
    7. `Cockpit` (`MainActivity` with Intent extra `open_page = 0`)
    - Long-pressing a customizable slot (when edit-unlocked) opens an installed-app picker dialog to reassign it (persisted in `SharedPreferences`).
    - No `PACKAGE_USAGE_STATS` permission is added; when fullscreen apps like manual 360° AVM or YouTube are opened, the user can 1-tap `[▾]` to collapse out of the way.
  - **Live Climatronic Pill:** Shows `L temp` · `AUTO`/`AC` · 7-segment fan bar · `R temp` (or dimmed `AC OFF`). Tapping triggers the expanded Climatronic OEM banner for 4 s (even if automatic `OEM Car Popups` is OFF).
  - **Media & Volume Mini-Control:** Truncated `mediaTrack` (tap launches Music slot) + `🔊` button opening a crisp floating volume slider / mute popover bound to `AudioManager.STREAM_MUSIC`.
  - **Vehicle Status Pill:** Live `km/h` + DQ250 gear badge (`P/R/N/D1..D6/S`), outside temp (`canOutTemp`), dynamic alert accent (red for DPF Regen / Speed Limit / Door Open; amber night tint with headlights). Tapping opens `MainActivity` (`PAGE_DRIVE`, or `PAGE_HEALTH` if warning active).
  - **Clock + Unread Dot:** Live `HH:mm` + red unread dot when `NotificationBubbleController` has unread items (`getUnreadCount() > 0`). Tapping calls `NotificationBubbleController.showDrawer()`.
* **Automatic Yield Rules (Temporary Hide — preserves enabled pref):**
  - `MainActivity` is resumed (`setHostActivityVisible(true/false)` notified by `MainActivity.onResume()` / `onPause()`) → prevents covering `MainActivity`'s 48 dp bottom tab bar.
  - `CallOverlayController` is visible (incoming/active call modal).
  - Reverse gear is active (`canGear == 1`).
  - `IgnitionLockOverlayController` is locked.

### 4.3 `OemVehiclePopupController.java` (New, Default OFF)
Independent overlay controller (separately toggleable in `SettingsDrawerView`, independent of Smart Dock) rendering **3.2-second auto-dismissing VW/DUDUOS 3.8-style banners** anchored at top-center (`Gravity.TOP | Gravity.CENTER_HORIZONTAL`, `y = 24dp`, `FLAG_NOT_FOCUSABLE | FLAG_NOT_TOUCH_MODAL`):
1. **Climatronic Change Banner:**
   - Fires on any verified delta in `acOn`, `acLeftTemp`, `acRightTemp`, `acFanLevel`, `acAuto`, `acDual`, `acFrontDefog`, `acRearDefog`, `acSeatHeatL`, `acSeatHeatR` (ignores first snapshot after boot/connect so startup never spams). Also supports manual trigger when tapping the Smart Dock Climatronic pill.
   - Displays dual-zone temps (cool cyan `< 20°C`, crisp white `20–23°C`, warm amber/red `> 23°C`), 7-segment fan bar, and glowing status chips (`AUTO`, `DUAL`, `DEFOG`, `REAR`, `SEAT L/R`). Dismisses after 3.2 s of inactivity or on tap.
2. **Door / Trunk / Hood Open Banner:**
   - Fires when `doorMask` gains any newly opened bit (`(newMask & ~prevMask) != 0`), listing the open panels (e.g., `Front Left · Trunk Open`) with a crisp warning border. Auto-dismisses 2 s after `doorMask == 0`, after 5 s timeout, or on tap.
3. **Coexistence with Stock NWD Popups:** Defaults to **OFF** so it never collides with stock `CanAllInOne` popups (`air_switch="1"`). Enabling it in `SettingsDrawerView` shows a brief note that stock NWD AC/Door popups can be toggled off in NWD Car Settings to avoid duplicates.

### 4.4 `IgnitionLockOverlayController.java` (New, Default OFF)
Opt-in DUDUOS 3.8-style Ignition Sleep PIN Lock:
- Configured in `SettingsDrawerView` (`Ignition PIN Lock: OFF / Armed`); requires setting a 4-digit PIN (stored as SHA-256 hash + salt in `SharedPreferences`) before arming, with an immediate **"Test Lock Now"** preview button.
- **Wake Triggers:** Arms only when stationary (`effectiveSpeedKmh() <= 1.0f`) upon:
  1. `com.nwd.action.ACTION_MCU_STATE_CHANGE` / `canAccOn` transitioning `0 → 1` after > 60 s ACC-off, OR
  2. `Intent.ACTION_SCREEN_ON` after > 60 s screen-off, OR
  3. Cold service start when armed and stationary.
- **Hard Safety Yield Rules:**
  - **Never** locks while `effectiveSpeedKmh() > 1.0f` (protects against spurious CAN glitches while driving).
  - Temporarily hides immediately if `canGear == 1` (Reverse camera) or `CallOverlayController` is active, resuming lock only once back at standstill if not yet unlocked.
- **Recovery / Anti-Brick Escape Hatches:**
  - Remote unlock via `AssistantHttpServer` (`POST /api/unlock_pin` with existing auth header / remote relay command `unlock_pin`) so the user's Phone Companion app can unlock the headunit remotely if the PIN is forgotten.
  - Local ADB/root unlock broadcast (`com.passatb7.headunit.ACTION_UNLOCK_PIN`) for bench recovery.

### 4.5 Defaults & Turn-Off Summary
- **Default states on first launch after update:**
  - `Smart Dock`: **ON** (Bottom, Standard 58 dp) — immediately visible on 3rd-party apps/launcher, auto-hidden inside `MainActivity`, 1-tap off from `TopStatusRailView` (`Dock` button), `SettingsDrawerView`, or dock long-press menu (`Turn Off Smart Dock`), plus 1-tap `[▾]` collapse dot.
  - `OEM Car Popups`: **OFF** (independent toggle in `SettingsDrawerView`, avoids duplicate NWD popups until user opts in).
  - `Ignition PIN Lock`: **OFF** (independent opt-in after setting 4-digit PIN).
- **`HudOverlayController`:** Remains completely independent and untouched; user can toggle `HUD` and `Dock` separately in 1 tap.

### 4.6 Integration Hooks
- **`HeadunitMasterService.java`:** Instantiate all 3 controllers in `onCreate()`, tear down in `onDestroy()`, pass 1 Hz ticks from `sampleAndLog()`, wire `CanBusMonitor.EventListener` for instant AC/door updates, track `hostActivityVisible`, `CallOverlayController.isVisible()`, and `canGear == 1` yield states, register `ACTION_SCREEN_ON` / `ACTION_SCREEN_OFF` / `ACTION_UNLOCK_PIN`, and expose toggle/getter methods.
- **`MainActivity.java`:** Notify `service.setHostActivityVisible(true/false)` in `onResume()`/`onPause()`, and handle `open_page` extra in `onCreate()` and `onNewIntent()`.
- **`TopStatusRailView.java`:** Add 1-tap `Dock` toggle button right beside `HUD`.
- **`SettingsDrawerView.java`:** Add `Smart Dock: ON/OFF`, `Dock Style`, `OEM Car Popups: ON/OFF`, and `Ignition PIN Lock` controls under `AUTOMATION, OVERLAYS & SECURITY`.
- **`NotificationBubbleController.java`:** Expose `public int getUnreadCount()`.
- **`CallOverlayController.java`:** Expose `public boolean isVisible()` (if not already public).
- **`AssistantHttpServer.java`:** Add `POST /api/unlock_pin` endpoint calling `HeadunitMasterService.sInstance.unlockIgnitionPin()`.

---

## 5. What's Left to the Builder
- Exact dp spacing, corner radii, gradient stops, and vector/Unicode iconography inside the 3 new overlay controllers (matching `UiKit.java` dark-glass VW palette).
- Value-caching / dirty-checking inside `SmartDockOverlayController.update()` so 1 Hz ticks only touch Views when displayed values actually change.
- Async app icon loading & bitmap caching (background executor) for quick-app slots so overlay creation never janks the main thread.
- Exact `SharedPreferences` key names and verification build via `build_tools.py` (`phone-release.apk`).

---

## 6. Designer Calls Made (Please Confirm or Correct)
1. **Default on first update:** `Smart Dock = ON`, `OEM Car Popups = OFF` (to avoid clashing with stock NWD `CanAllInOne` popups until you choose them), `Ignition PIN Lock = OFF`.
2. **Coexistence with `MainActivity`:** Smart Dock auto-hides while `MainActivity` is in the foreground so it never covers your bottom `Drive | Phone | Health | Garage` tabs, and stays active across Waze, Maps, ViViMusic, YouTube, and Dudu Launcher.
3. **Low-Speed PDC popup cut:** Kept `OemVehiclePopupController` strictly to Climatronic + Door/Trunk/Hood banners so it doesn't clutter or overlap your 360° AVM / `CurbCamOverlayController` while parking.
4. **Verified Climatronic fields only:** Decodes only the 100%-verified `AirConditionState` fields (`acOn`, `acAuto`, `acDual`, `acFrontDefog`, `acRearDefog`, `acFanLevel`, `acSeatHeatL/R`, `acLeftTemp`, `acRightTemp`) and skips the unverified `insideOut..down` vent bytes rather than guessing.
5. **PIN Lock anti-brick safety:** Never arms while moving (`> 1 km/h`), always yields to Reverse (`canGear == 1`) and incoming calls, and includes a remote unlock endpoint (`POST /api/unlock_pin`) + ADB recovery broadcast.
