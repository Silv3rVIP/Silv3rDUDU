@echo off
setlocal enabledelayedexpansion
title Passat B7 Headunit - 1-Click Restore & Installer
color 0A

echo ================================================================
echo       PASSAT B7 K4811 NWD - 1-CLICK COMPLETE RESTORE TOOL
echo ================================================================
echo.
echo This tool will restore your complete custom setup onto the headunit:
echo   - DUDU Launcher + Flyme Night Theme
echo   - ViVi Music Player
echo   - Radarbot Navigation
echo   - ViPER4Android FX DSP (Magisk module + app)
echo   - NWD OEM background-killer whitelists (no 5s kill)
echo   - DUDU PiP / Floating Window configuration
echo   - Autonomous ADB over Wi-Fi (no N-Remote needed)
echo   - AOT Speed compilation
echo.

:: Check ADB connection
echo [*] Checking for connected ADB devices...
adb get-state >nul 2>&1
if errorlevel 1 (
    echo [!] No device detected via default ADB.
    set /p IP="Enter Headunit IP (or press Enter for 192.168.0.57): "
    if "!IP!"=="" set IP=192.168.0.57
    echo [*] Connecting to !IP!:5555...
    adb connect !IP!:5555
    adb -s !IP!:5555 wait-for-device
    set TARGET_DEV=-s !IP!:5555
) else (
    set TARGET_DEV=
)

echo [*] Device connected!
echo.

:: 1. Install APKs
echo [1/6] Installing Applications...
for %%f in ("%~dp0apks\*.apk") do (
    echo     - Installing %%~nxf...
    adb %TARGET_DEV% install -r -d -g "%%f"
)

:: 2. Restore NWD Whitelists & Configs
echo.
echo [2/6] Restoring NWD OEM Whitelist Configurations...
adb %TARGET_DEV% shell "su -c 'mkdir -p /data/nwdappconfig/app'"
adb %TARGET_DEV% push "%~dp0configs\*" /data/local/tmp/
adb %TARGET_DEV% shell "su -c 'cp /data/local/tmp/* /data/nwdappconfig/app/ && chmod 777 /data/nwdappconfig/app/*'"
adb %TARGET_DEV% shell "su -c 'cp /data/local/tmp/* /system/config/app/ 2>/dev/null && chmod 755 /system/config/app/* 2>/dev/null'"
adb %TARGET_DEV% shell "su -c 'rm -f /data/local/tmp/*.xml /data/local/tmp/*.ini'"

:: 3. Restore DUDU Launcher Preferences
echo.
echo [3/6] Restoring DUDU Launcher Card & PiP Preferences...
adb %TARGET_DEV% shell "su -c 'mkdir -p /data/data/com.dudu.autoui/shared_prefs'"
adb %TARGET_DEV% push "%~dp0dudu_prefs\dudu_prefs\*" /data/local/tmp/
adb %TARGET_DEV% shell "su -c 'cp /data/local/tmp/* /data/data/com.dudu.autoui/shared_prefs/ && chown -R 1000:1000 /data/data/com.dudu.autoui/shared_prefs && chmod 660 /data/data/com.dudu.autoui/shared_prefs/*'"
adb %TARGET_DEV% shell "su -c 'rm -rf /data/local/tmp/*.xml'"

:: 4. Restore ViPER4Android Magisk Module & Boot Script
echo.
echo [4/6] Restoring ViPER4Android DSP & Boot Service Script...
adb %TARGET_DEV% shell "su -c 'mkdir -p /data/adb/modules/ViPER4Android-RE /data/adb/service.d'"
adb %TARGET_DEV% push "%~dp0viper_module\viper_module\*" /data/local/tmp/
adb %TARGET_DEV% shell "su -c 'cp -r /data/local/tmp/* /data/adb/modules/ViPER4Android-RE/ && chmod -R 755 /data/adb/modules/ViPER4Android-RE/'"
adb %TARGET_DEV% shell "su -c 'rm -rf /data/local/tmp/*'"

adb %TARGET_DEV% push "%~dp0scripts\99-headunit-tweaks.sh" /data/local/tmp/99-headunit-tweaks.sh
adb %TARGET_DEV% shell "su -c 'cp /data/local/tmp/99-headunit-tweaks.sh /data/adb/service.d/99-headunit-tweaks.sh && chmod 755 /data/adb/service.d/99-headunit-tweaks.sh && rm /data/local/tmp/99-headunit-tweaks.sh'"

:: 5. Set System Settings, AppOps & PiP Whitelists
echo.
echo [5/6] Setting Window Manager, PiP & Standby Parameters...
adb %TARGET_DEV% shell "settings put global enable_freeform_support 1"
adb %TARGET_DEV% shell "settings put global force_resizable_activities 1"
adb %TARGET_DEV% shell "su -c 'settings put system nwd_smallwindowlist \"$(settings get system nwd_smallwindowlist);com.vialsoft.radarbot_free,com.vialsoft.radarbot.MainActivity;com.vialsoft.radarbot_free,com.vialsoft.radarbot.Splash;com.vivi.vivimusic,com.music.vivi.MainActivity;com.vivi.vivimusic,com.music.vivi.WelcomeActivity\"'"

adb %TARGET_DEV% shell "appops set com.vialsoft.radarbot_free PICTURE_IN_PICTURE allow"
adb %TARGET_DEV% shell "appops set com.vialsoft.radarbot_free SYSTEM_ALERT_WINDOW allow"
adb %TARGET_DEV% shell "appops set com.vivi.vivimusic PICTURE_IN_PICTURE allow"
adb %TARGET_DEV% shell "appops set com.vivi.vivimusic SYSTEM_ALERT_WINDOW allow"
adb %TARGET_DEV% shell "appops set com.dudu.autoui PICTURE_IN_PICTURE allow"
adb %TARGET_DEV% shell "appops set com.dudu.autoui SYSTEM_ALERT_WINDOW allow"

adb %TARGET_DEV% shell "dumpsys deviceidle whitelist +com.dudu.autoui"
adb %TARGET_DEV% shell "dumpsys deviceidle whitelist +com.vialsoft.radarbot_free"
adb %TARGET_DEV% shell "dumpsys deviceidle whitelist +com.vivi.vivimusic"
adb %TARGET_DEV% shell "dumpsys deviceidle whitelist +com.llsl.viper4android"

adb %TARGET_DEV% shell "am set-standby-bucket com.dudu.autoui active"
adb %TARGET_DEV% shell "am set-standby-bucket com.vialsoft.radarbot_free active"
adb %TARGET_DEV% shell "am set-standby-bucket com.vivi.vivimusic active"
adb %TARGET_DEV% shell "am set-standby-bucket com.llsl.viper4android active"

adb %TARGET_DEV% shell "pm disable-user --user 0 com.nwd.carad.service 2>nul"
adb %TARGET_DEV% shell "pm disable-user --user 0 com.nwd.carstore.service 2>nul"
for %%p in (com.android.nfc com.google.android.apps.inputmethod.zhuyin com.nwd.check.appver com.nwd.filesharing com.nwd.guidebookskin com.nwd.whole.machine com.sprd.logmanager com.sprd.autoslt com.unisoc.storageclearmanager com.android.dreams.phototable com.android.bookmarkprovider) do (
    adb %TARGET_DEV% shell "pm disable-user --user 0 %%p 2>nul"
)

:: 6. Ahead-of-Time Bytecode Compilation
echo.
echo [6/6] Pre-compiling Applications (AOT speed filter)...
adb %TARGET_DEV% shell "cmd package compile -m speed -f com.dudu.autoui"
adb %TARGET_DEV% shell "cmd package compile -m speed -f com.vialsoft.radarbot_free"
adb %TARGET_DEV% shell "cmd package compile -m speed -f com.vivi.vivimusic"
adb %TARGET_DEV% shell "cmd package compile -m speed -f com.llsl.viper4android"

echo.
echo ================================================================
echo       RESTORE COMPLETED SUCCESSFULLY!
echo ================================================================
echo Rebooting the headunit now...
adb %TARGET_DEV% reboot
echo Done. Press any key to exit.
pause >nul
