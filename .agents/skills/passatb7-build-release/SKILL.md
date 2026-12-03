---
name: passatb7-build-release
description: >-
  Builds, signs, verifies, and publishes the Passat B7 K4811 Headunit APK,
  Phone Companion APK, split Magisk installer ZIPs, Firebase rules/hosting,
  and GitHub Release assets. Use when compiling APK changes, repackaging
  Magisk ZIPs, deploying firebase_cloud, or cutting a release update.
---

# Passat B7 Build, Package & Release Workflow

## Artifact & Source Locations
- **Workspace root**: `C:\Users\silv3\Downloads\PassatB7`
- **Signed output APKs**: `K4811_APKs_Mod\phone-release.apk` and `K4811_APKs_Mod\PassatB7_Phone_Assistant.apk`
- **Split Magisk ZIP outputs**: `PassatB7_1_Fresh_Install.zip` and `PassatB7_2_Mod_Update.zip`
- **Firebase project (`passatb7-car-cloud`)**: `firebase_cloud/` (`firestore.rules`, `public/index.html`, `firebase.json`)
- **Java source & Python/Java build helpers**: Located directly in the workspace root: `build_tools.py`, `build_split_zips.py`, `VerifyMagiskZip.java`, `keys/`, `k4811_phone_unified/`, and `callersync_app/`.

## Steps

1. **Compile & Sign APKs**
   - Build both APKs with `build_tools.py` (`aapt2.exe` + `javac` + `d8` + `zipalign` + `apksigner`).
   - Verify signatures on both outputs:
     `apksigner verify --verbose <apk_path>` (confirm v2/v3 signature verification passes).
   - Copy verified APKs to `K4811_APKs_Mod\phone-release.apk` and `K4811_APKs_Mod\PassatB7_Phone_Assistant.apk`.

2. **Package & Verify Split Magisk ZIPs**
   - Run `build_split_zips.py` to generate `PassatB7_1_Fresh_Install.zip` and `PassatB7_2_Mod_Update.zip`.
   - Validate both ZIPs with `VerifyMagiskZip` (ensure exit code `0` and expected Magisk `update-binary`, `post-fs-data.sh`, and APK entries).

3. **Deploy Firebase Rules & Web Dashboard**
   - From `firebase_cloud/`, deploy updated rules and hosting:
     `firebase deploy --only "firestore:rules,storage,hosting" --project passatb7-car-cloud`
   - Live hosting URL: `https://passatb7-car-cloud.web.app`.

4. **Upload GitHub Release Assets**
   - Upload all 6 release files (`K4811_APKs_Mod\phone-release.apk`, `K4811_APKs_Mod\PassatB7_Phone_Assistant.apk`, `K4811_APKs_Mod\version.json`, `K4811_APKs_Mod\avm_nowada_K4811_VP1.1.33_RTSP.apk`, `PassatB7_1_Fresh_Install.zip`, `PassatB7_2_Mod_Update.zip`) to the target release tag on `Silv3rVIP/Silv3rDUDU`:
     `gh release upload <tag> ... -R Silv3rVIP/Silv3rDUDU --clobber`
