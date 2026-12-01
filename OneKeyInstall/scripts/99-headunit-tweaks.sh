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
case "$CUR_LIST" in
    *com.vialsoft.radarbot_free*) ;;
    *) settings put system nwd_smallwindowlist "${CUR_LIST};com.vialsoft.radarbot_free,com.vialsoft.radarbot.MainActivity;com.vialsoft.radarbot_free,com.vialsoft.radarbot.Splash;com.vivi.vivimusic,com.music.vivi.MainActivity;com.vivi.vivimusic,com.music.vivi.WelcomeActivity" ;;
esac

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

# Keep heavy background-only Google apps from hogging boot RAM
for bgpkg in com.google.android.youtube com.google.android.googlequicksearchbox; do
    appops set "$bgpkg" RUN_IN_BACKGROUND ignore 2>/dev/null
    appops set "$bgpkg" RUN_ANY_IN_BACKGROUND ignore 2>/dev/null
done

# Disable NWD 5-second exit kill timer
setprop sys.whitelist.enable false

# Ensure ViPER4Android & unified Passat B7 Master Service stay alive on boot
am broadcast -a android.intent.action.BOOT_COMPLETED -p com.llsl.viper4android 2>/dev/null
am start-foreground-service -n com.nwd.android.phone/com.passatb7.headunit.HeadunitMasterService 2>/dev/null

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
