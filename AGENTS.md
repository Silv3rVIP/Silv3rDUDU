# Passat B7 Workspace Guidelines

## Architecture & Toolchain Constraints
- **Zero-Dependency Java 8 Android Builds**: Both `PassatB7Connect/k4811_phone_unified` (`phone-release.apk`) and `PassatB7Connect/callersync_app` (`PassatB7_Phone_Assistant.apk`) share pure-Java modules under `PassatB7Connect/shared/src` and compile directly against Android SDK `android-34/android.jar` (`d8` min-API 26) via `aapt2` + `javac` + `apksigner`, with **no Gradle, AndroidX, WorkManager, or Google Play Services**. Use native Android SDK APIs (`JobScheduler`, `HttpURLConnection`, `SQLiteOpenHelper`, etc.) and pure HTTPS REST clients instead.
- **UI Language**: Keep Android/headunit/companion strings consistent with the project's existing conventions (do not introduce external UI frameworks).
- **Main-Thread Network Rule**: `HeadunitMasterService.sampleAndLog()` runs on the main UI `Looper`. Never perform synchronous socket/HTTP writes (e.g., `MqttLightClient.publish`) directly on the calling/main thread; always offload writes to a background executor/thread to avoid `NetworkOnMainThreadException`.

## Hardware, K4811 Platform & Protocol Invariants
- **K4811 Persistent Priv-App OTA Path**: `com.nwd.android.phone` is `android:persistent="true"` on Android 10 (`uis8581a2h10_Automotive`), so `pm install -r` fails with `INSTALL_FAILED_INVALID_APK`, and NWD loads `/data/nwdappconfig/app/.app/phone-release.apk` ahead of `/system/priv-app/com.nwd.android.phone/`. Magisk installers and `GitHubUpdater` must atomically update **both** paths via `cp <src> <dst>.tmp && chmod ... && mv -f <dst>.tmp <dst>` (avoiding `O_TRUNC` `SIGBUS` on the live memory-mapped APK) and clear `/data/system/package_cache/*/*com.nwd.android.phone*` and `/data/dalvik-cache/*/*com.nwd.android.phone*`. Also, `setprop ctl.restart zygote` drops TCP ADB `:5555` (unlike full reboot, where `/data/adb/service.d/99-headunit-tweaks.sh` re-enables it).
- **ELM327 / VAG UDS Header Restoration**: Whenever switching the ELM327 CAN header for VAG UDS polling (`ATSH 7E0` Engine, `ATSH 7E1` DQ250 DSG, `ATSH 713` ABS), **always** restore `ATSH 7DF` inside a `finally` block so standard OBD-II PID polling never stays pointed at a single ECU.

## Firebase Cloud (`PassatB7Connect/firebase_cloud/`) & Security Rules
- **Firestore Rules Delegation**: Changes to `PassatB7Connect/firebase_cloud/firestore.rules` must follow the `firestore-rules-author` subagent requirement.
- **Strict Document Field & Size Contracts**: Whenever adding fields in `CarTelemetry.java`, `FirebaseCloudClient.java`, or companion sync payloads, verify `firestore.rules` key-count caps (`<= 75` keys on `telemetry`, `<= 60` keys on `profile` and `shares`) and never mutate `createdMs` or `ownerUid` after document creation.

## Versioning & Distribution
- Source is tracked in git (`Silv3rVIP/Silv3rDUDU`); compiled APKs and split Magisk ZIPs are distributed via GitHub Releases on `Silv3rVIP/Silv3rDUDU`. Optional private signing keys can be supplied via `PB7_SIGN_KEY` / `PB7_SIGN_CERT` environment variables in `build_tools.py`.
