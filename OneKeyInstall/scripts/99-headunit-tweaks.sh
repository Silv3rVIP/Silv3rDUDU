#!/system/bin/sh
# Wait for Android to finish booting
while [ "$(getprop sys.boot_completed)" != "1" ]; do
    sleep 3
done

# Sleep an extra 3 seconds to let NWD system server finish initializing
sleep 3

# Complete any pending APK installs flagged during Magisk recovery/flash
for flag in /data/adb/modules/PassatB7_Mod_Update/.install_apks_on_boot /data/adb/modules/PassatB7_Fresh_Install/.install_apks_on_boot; do
    if [ -f "$flag" ]; then
        mdir=$(dirname "$flag")
        for apk in "$mdir"/apks/*.apk; do
            [ -f "$apk" ] || continue
            sz=$(wc -c < "$apk" 2>/dev/null | tr -dc '0-9')
            if [ -n "$sz" ] && [ "$sz" -gt 0 ]; then
                cmd package install -r -g -S "$sz" < "$apk" >/dev/null 2>&1 || pm install -r -g -S "$sz" < "$apk" >/dev/null 2>&1
            else
                pm install -r -g "$apk" >/dev/null 2>&1
            fi
        done
        rm -f "$flag"
    fi
done

# Memory & I/O performance tuning for 6GB RAM
echo 20 > /proc/sys/vm/swappiness 2>/dev/null
echo 60 > /proc/sys/vm/vfs_cache_pressure 2>/dev/null

# Lock K4811 panel to 1280x720 landscape (ROTATION_90) against desk/G-sensor flips
settings put system accelerometer_rotation 0
settings put system user_rotation 1

# Window manager settings for DUDU PiP & multi-window
settings put global enable_freeform_support 1
settings put global force_resizable_activities 1

# Ensure Radarbot & ViVi Music are in NWD Small Window list for PiP docking
CUR_LIST=$(settings get system nwd_smallwindowlist)
[ "$CUR_LIST" = "null" ] && CUR_LIST=""
for entry in \
    "com.vialsoft.radarbot_free,com.vialsoft.radarbot.MainActivity" \
    "com.vialsoft.radarbot_free,com.vialsoft.radarbot.Splash" \
    "com.vivi.vivimusic,com.music.vivi.MainActivity" \
    "com.vivi.vivimusic,com.music.vivi.WelcomeActivity"; do
    case ";${CUR_LIST};" in
        *";${entry};"*) ;;
        *)
            if [ -n "$CUR_LIST" ]; then
                CUR_LIST="${CUR_LIST};${entry}"
            else
                CUR_LIST="${entry}"
            fi
            ;;
    esac
done
settings put system nwd_smallwindowlist "$CUR_LIST"

appops set com.vialsoft.radarbot_free PICTURE_IN_PICTURE allow 2>/dev/null
appops set com.vialsoft.radarbot_free SYSTEM_ALERT_WINDOW allow 2>/dev/null
appops set com.vivi.vivimusic PICTURE_IN_PICTURE allow 2>/dev/null
appops set com.vivi.vivimusic SYSTEM_ALERT_WINDOW allow 2>/dev/null
appops set com.dudu.autoui PICTURE_IN_PICTURE allow 2>/dev/null
appops set com.dudu.autoui SYSTEM_ALERT_WINDOW allow 2>/dev/null

# SystemUI & Top Navigation / Pull-Down Panel Tuning (Native NWD/AOSP hooks, no signature patch)
# Show live car battery voltage from CANBUS in top status bar
settings put system nwd_statusbar_voltage_display 1
# Keep SIM & Hotspot options visible (unit uses active SIM + Hotspot)
settings put system hide_sim_options 0
settings put system jump_to_cloud_sim_disabled 0
# 1 = Single-pull K4811 panel with brightness, volume, clock & 8 tiles immediately (set 0 for 2-stage pull)
settings put system only_header_enable 1
# Keep top bar icons clean (hide redundant rotation / work profile clutter, keep SIM signal)
settings put secure icon_blacklist "rotate,managed_profile,work"

# Ensure Passat B7 SystemUI overlay is active if mounted via Magisk or vendor overlay
cmd overlay enable --user 0 com.passatb7.systemui.plugin.overlay 2>/dev/null

# Maintain active standby buckets & grant unified Passat B7 (com.nwd.android.phone) permissions
for p in android.permission.ACCESS_FINE_LOCATION android.permission.ACCESS_COARSE_LOCATION android.permission.ACCESS_BACKGROUND_LOCATION android.permission.READ_CONTACTS android.permission.CALL_PHONE; do
    pm grant com.nwd.android.phone "$p" 2>/dev/null
done
appops set com.nwd.android.phone SYSTEM_ALERT_WINDOW allow 2>/dev/null
cmd notification allow_listener com.nwd.android.phone/com.passatb7.headunit.UnifiedNotificationListener 2>/dev/null

am set-standby-bucket com.dudu.autoui active 2>/dev/null
am set-standby-bucket com.vialsoft.radarbot_free active 2>/dev/null
am set-standby-bucket com.vivi.vivimusic active 2>/dev/null
am set-standby-bucket com.llsl.viper4android active 2>/dev/null
am set-standby-bucket com.nwd.android.phone active 2>/dev/null
am set-standby-bucket com.ivicar.avm active 2>/dev/null
dumpsys deviceidle whitelist +com.nwd.android.phone 2>/dev/null
dumpsys deviceidle whitelist +com.ivicar.avm 2>/dev/null
dumpsys deviceidle whitelist +com.vialsoft.radarbot_free 2>/dev/null
dumpsys deviceidle whitelist +com.dudu.autoui 2>/dev/null

# Grant 360 AVM runtime permissions & keep DaemonService alive for Reverse + :8554/:8555
for p in android.permission.CAMERA android.permission.READ_EXTERNAL_STORAGE android.permission.WRITE_EXTERNAL_STORAGE android.permission.ACCESS_FINE_LOCATION android.permission.ACCESS_COARSE_LOCATION android.permission.READ_PHONE_STATE; do
    pm grant com.ivicar.avm "$p" 2>/dev/null
done
appops set com.ivicar.avm SYSTEM_ALERT_WINDOW allow 2>/dev/null

# Auto-whitelist any installed ADAS / Traffic / DVR camera app so NWD never blocks background recording
ADAS_PKGS=$(pm list packages 2>/dev/null | sed 's/^package://' | grep -iE 'traf|adas|dvr|cardvr|fvision|dashcam|ucam|roadcam' | sort -u)
for apkg in $ADAS_PKGS; do
    [ -n "$apkg" ] || continue
    if [ -f /data/nwdappconfig/app/DisableWakeAppSelfStart.xml ] && ! grep -q "name=\"$apkg\"" /data/nwdappconfig/app/DisableWakeAppSelfStart.xml 2>/dev/null; then
        sed -i "s|</packages>|    <package_third_except id=\"90\" name=\"$apkg\"/>\n</packages>|" /data/nwdappconfig/app/DisableWakeAppSelfStart.xml 2>/dev/null
    fi
    if [ -f /data/nwdappconfig/app/AllowSleepAppSelfStart.xml ] && ! grep -q "name=\"$apkg\"" /data/nwdappconfig/app/AllowSleepAppSelfStart.xml 2>/dev/null; then
        sed -i "s|</packages>|    <package id=\"90\" name=\"$apkg\"/>\n</packages>|" /data/nwdappconfig/app/AllowSleepAppSelfStart.xml 2>/dev/null
    fi
    if [ -f /data/nwdappconfig/app/OneClearConfig.xml ] && ! grep -q "$apkg" /data/nwdappconfig/app/OneClearConfig.xml 2>/dev/null; then
        sed -i "s|</ProcessList>|    <ProcessItem PackName=\"powernotkill.$apkg\"/>\n</ProcessList>|" /data/nwdappconfig/app/OneClearConfig.xml 2>/dev/null
    fi
    if [ -f /data/nwdappconfig/app/TaskWhitelist.xml ] && ! grep -q "name=\"$apkg\"" /data/nwdappconfig/app/TaskWhitelist.xml 2>/dev/null; then
        sed -i "s|</packages>|    <package id=\"290\" name=\"$apkg\"/>\n</packages>|" /data/nwdappconfig/app/TaskWhitelist.xml 2>/dev/null
    fi
    if [ -f /data/nwdappconfig/app/BackgroundManager.ini ] && ! grep -q "white:$apkg" /data/nwdappconfig/app/BackgroundManager.ini 2>/dev/null; then
        echo "white:$apkg" >> /data/nwdappconfig/app/BackgroundManager.ini 2>/dev/null
    fi
    if [ -f /data/nwdappconfig/app/PromotionAppAdjList.ini ] && ! grep -q "^$apkg$" /data/nwdappconfig/app/PromotionAppAdjList.ini 2>/dev/null; then
        echo "$apkg" >> /data/nwdappconfig/app/PromotionAppAdjList.ini 2>/dev/null
    fi
    dumpsys deviceidle whitelist +"$apkg" 2>/dev/null
    am set-standby-bucket "$apkg" active 2>/dev/null
    appops set "$apkg" RUN_IN_BACKGROUND allow 2>/dev/null
    appops set "$apkg" RUN_ANY_IN_BACKGROUND allow 2>/dev/null
    for p in android.permission.CAMERA android.permission.RECORD_AUDIO android.permission.READ_EXTERNAL_STORAGE android.permission.WRITE_EXTERNAL_STORAGE android.permission.ACCESS_FINE_LOCATION android.permission.ACCESS_COARSE_LOCATION; do
        pm grant "$apkg" "$p" 2>/dev/null
    done
    am broadcast -a android.intent.action.BOOT_COMPLETED -p "$apkg" 2>/dev/null
done

# Keep heavy background-only Google apps from hogging boot RAM
for bgpkg in com.google.android.youtube com.google.android.googlequicksearchbox; do
    appops set "$bgpkg" RUN_IN_BACKGROUND ignore 2>/dev/null
    appops set "$bgpkg" RUN_ANY_IN_BACKGROUND ignore 2>/dev/null
done

# Disable NWD 5-second exit kill timer
setprop sys.whitelist.enable false

# Ensure ViPER4Android, 360 AVM DaemonService & unified Passat B7 Master Service stay alive on boot
am broadcast -a android.intent.action.BOOT_COMPLETED -p com.llsl.viper4android 2>/dev/null
am start-foreground-service -n com.nwd.android.phone/com.passatb7.headunit.HeadunitMasterService 2>/dev/null
am start-foreground-service -n com.ivicar.avm/com.ivicar.core.DaemonService 2>/dev/null

# Sync bundled Passat B7 ViPER4Android RE presets (K4811 Direct, Direct Warm, PERTORS) to /sdcard once storage is mounted
if [ -d /sdcard/Download ] || [ -d /storage/emulated/0/Download ]; then
    SD_BASE="/sdcard"
    [ -d /storage/emulated/0/Download ] && SD_BASE="/storage/emulated/0"
    mkdir -p "$SD_BASE/Download/ViPER4Android" "$SD_BASE/ViPER4Android/Presets" 2>/dev/null
    for vp in /data/adb/modules/*/viper_presets/*.json; do
        [ -f "$vp" ] || continue
        vname=$(basename "$vp")
        cp -f "$vp" "$SD_BASE/Download/ViPER4Android/$vname" 2>/dev/null
        cp -f "$vp" "$SD_BASE/ViPER4Android/Presets/$vname" 2>/dev/null
        chmod 664 "$SD_BASE/Download/ViPER4Android/$vname" "$SD_BASE/ViPER4Android/Presets/$vname" 2>/dev/null
    done
fi

# Navigation volume mixing persistence (NWD key mcu_other_setting_volume_mix = MCUSystemSetting.getGpsMix, 0-10).
# Target level lives in /data/adb/pb7_nav_mix (default 8). Write "off" into that file to disable this block.
# NaviSound.ini apps marked "appset" use this global level when navigation speaks.
NAV_MIX=$(cat /data/adb/pb7_nav_mix 2>/dev/null | tr -dc '0-9a-z')
[ -z "$NAV_MIX" ] && NAV_MIX=8
if [ "$NAV_MIX" != "off" ] && [ "$NAV_MIX" -ge 0 ] 2>/dev/null && [ "$NAV_MIX" -le 10 ] 2>/dev/null; then
    # Retire the legacy level-9 UART persister so the two never fight
    if [ -f /data/adb/service.d/sound_mix_persister.sh ]; then
        mv -f /data/adb/service.d/sound_mix_persister.sh /data/adb/service.d/sound_mix_persister.sh.disabled 2>/dev/null
    fi
    OLD_MIX_PID=$(cat /data/local/tmp/sound_mix.pid 2>/dev/null)
    [ -n "$OLD_MIX_PID" ] && [ -d "/proc/$OLD_MIX_PID" ] && kill "$OLD_MIX_PID" 2>/dev/null
    setprop persist.sys.sound_mix_lvl "$NAV_MIX" 2>/dev/null
    (
        n=0
        while true; do
            cur=$(settings get system mcu_other_setting_volume_mix 2>/dev/null)
            if [ "$n" -lt 12 ]; then
                # First ~2 min after boot: MCU handshake may reset the level, so enforce the target
                [ "$cur" != "$NAV_MIX" ] && settings put system mcu_other_setting_volume_mix "$NAV_MIX" 2>/dev/null
                n=$((n + 1))
                sleep 10
            else
                # Afterwards only undo the MCU factory default (5 / empty) e.g. after ACC sleep-wake;
                # any other manual slider change in Car Settings is respected for the session
                case "$cur" in
                    5|null|"") [ "$NAV_MIX" != "5" ] && settings put system mcu_other_setting_volume_mix "$NAV_MIX" 2>/dev/null ;;
                esac
                sleep 20
            fi
        done
    ) &
fi

# Enable ADB over TCP/IP on port 5555 automatically on boot
setprop service.adb.tcp.port 5555
setprop persist.adb.tcp.port 5555
stop adbd
sleep 1
start adbd

# Background watcher: guarantee port 5555 stays open without N-Remote
(
    for i in 1 2 3 4 5 6; do
        sleep 10
        if ! netstat -tlpn 2>/dev/null | grep -q ":5555"; then
            setprop service.adb.tcp.port 5555
            stop adbd
            sleep 1
            start adbd
        fi
    done
) &
