@echo off
setlocal enabledelayedexpansion
echo ============================================================
echo   Passat B7 (PQ46) - Complete Car Suite Installer
echo   (DSP + CAN/MFD + BT Phone Modal + SystemUI Dark Glass)
echo ============================================================
echo.
set "ADB=adb"
%ADB% get-state 1>nul 2>nul
if errorlevel 1 (
    echo [!] Connect to headunit via ADB first ^(e.g. adb connect ^<IP^>:5555^)
    pause
    exit /b 1
)

echo [1/6] Installing PassatB7MfdBridge.apk ^(Assistant Host + Trip Logger + MFD^)...
%ADB% install -r -g "%~dp0apks\PassatB7MfdBridge.apk"
%ADB% shell appops set com.passatb7.mfdbridge SYSTEM_ALERT_WINDOW allow
%ADB% shell cmd notification allow_listener com.passatb7.mfdbridge/com.passatb7.mfdbridge.BridgeNotificationService
%ADB% shell dumpsys deviceidle whitelist +com.passatb7.mfdbridge
%ADB% shell am set-standby-bucket com.passatb7.mfdbridge active
%ADB% shell am start-foreground-service -n com.passatb7.mfdbridge/com.passatb7.mfdbridge.HeadunitAssistantService

echo [2/6] Installing PassatB7BtPhone.apk ^(VW Dialer + Favorites + VoIP Modal^)...
%ADB% install -r -g "%~dp0apks\PassatB7BtPhone.apk"
%ADB% shell appops set com.passatb7.btphone SYSTEM_ALERT_WINDOW allow
%ADB% shell cmd notification allow_listener com.passatb7.btphone/com.passatb7.btphone.LocalVoipNotifService
%ADB% shell dumpsys deviceidle whitelist +com.passatb7.btphone
%ADB% shell am set-standby-bucket com.passatb7.btphone active
%ADB% shell am start-foreground-service -n com.passatb7.btphone/com.passatb7.btphone.BtServiceBridge

echo [3/6] Applying SystemUI Top Bar & Pull-Down Panel settings ^(keeping SIM/Hotspot^)...
%ADB% shell settings put system nwd_statusbar_voltage_display 1
%ADB% shell settings put system hide_sim_options 0
%ADB% shell settings put system jump_to_cloud_sim_disabled 0
%ADB% shell settings put system only_header_enable 1
%ADB% shell settings put secure icon_blacklist "rotate,managed_profile,work"

echo [4/6] Pushing Passat B7 32-band EQ presets and DspDefault.ini...
%ADB% shell "su -c 'mkdir -p /data/nwdappconfig/app/eq3'"
for %%f in ("%~dp0dsp\eq3\*") do (
    %ADB% push "%%f" "/data/local/tmp/eq3_%%~nxf"
    %ADB% shell "su -c 'cp -f /data/local/tmp/eq3_%%~nxf /data/nwdappconfig/app/eq3/%%~nxf && chmod 666 /data/nwdappconfig/app/eq3/%%~nxf && rm -f /data/local/tmp/eq3_%%~nxf'"
)
%ADB% push "%~dp0dsp\DspDefault.ini" /data/local/tmp/DspDefault.ini
%ADB% shell "su -c 'cp -f /data/local/tmp/DspDefault.ini /data/nwdappconfig/app/DspDefault.ini && chmod 666 /data/nwdappconfig/app/DspDefault.ini && rm -f /data/local/tmp/DspDefault.ini'"

echo [5/6] Applying DspData.xml ^(LHD time alignment + 63Hz/80Hz HPF^)...
%ADB% shell "su -c 'am force-stop com.nwd.audioset'"
%ADB% push "%~dp0dsp\DspData.xml" /data/local/tmp/DspData.xml
%ADB% shell "su -c 'mkdir -p /data/data/com.nwd.audioset/shared_prefs && cp -f /data/local/tmp/DspData.xml /data/data/com.nwd.audioset/shared_prefs/DspData.xml && chmod 660 /data/data/com.nwd.audioset/shared_prefs/DspData.xml && rm -f /data/local/tmp/DspData.xml'"

echo [6/6] Pushing CanRuleConfig.xml, sleep whitelist, and updated boot script...
%ADB% push "%~dp0configs\CanRuleConfig.xml" /data/local/tmp/CanRuleConfig.xml
%ADB% push "%~dp0configs\AllowSleepAppSelfStart.xml" /data/local/tmp/AllowSleepAppSelfStart.xml
%ADB% push "%~dp0scripts\99-headunit-tweaks.sh" /data/local/tmp/99-headunit-tweaks.sh
%ADB% shell "su -c 'cp -f /data/local/tmp/CanRuleConfig.xml /data/nwdappconfig/app/CanRuleConfig.xml && cp -f /data/local/tmp/AllowSleepAppSelfStart.xml /data/nwdappconfig/app/AllowSleepAppSelfStart.xml && chmod 777 /data/nwdappconfig/app/CanRuleConfig.xml /data/nwdappconfig/app/AllowSleepAppSelfStart.xml && cp -f /data/local/tmp/99-headunit-tweaks.sh /data/adb/service.d/99-headunit-tweaks.sh && chmod 755 /data/adb/service.d/99-headunit-tweaks.sh && rm -f /data/local/tmp/CanRuleConfig.xml /data/local/tmp/AllowSleepAppSelfStart.xml /data/local/tmp/99-headunit-tweaks.sh'"

echo.
echo ============================================================
echo   DONE! Also install phone_companion\PassatB7CallerSync_Phone.apk
echo   on your PHONE for Messenger / WhatsApp caller names!
echo   For the Dark Glass Quick Panel RRO theme, flash
echo   PassatB7_Full_Restore_Module_v3.zip in Magisk and reboot.
echo ============================================================
pause
