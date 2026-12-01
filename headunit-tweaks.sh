#!/system/bin/sh
# Wait for Android to finish booting
while [ "$(getprop sys.boot_completed)" != "1" ]; do
    sleep 3
done

# Sleep an extra 3 seconds to let NWD system server finish initializing
sleep 3

# Memory & I/O performance tuning for 6GB RAM
echo 80 > /proc/sys/vm/swappiness 2>/dev/null
echo 80 > /proc/sys/vm/vfs_cache_pressure 2>/dev/null

# Window manager settings for DUDU PiP & multi-window
settings put global enable_freeform_support 1
settings put global force_resizable_activities 1

# Ensure Radarbot & ViVi Music are in NWD Small Window list for PiP docking
CUR_LIST=$(settings get system nwd_smallwindowlist)
case "$CUR_LIST" in
    *com.vialsoft.radarbot_free*) ;;
    *) settings put system nwd_smallwindowlist "${CUR_LIST};com.vialsoft.radarbot_free,com.vialsoft.radarbot.MainActivity;com.vialsoft.radarbot_free,com.vialsoft.radarbot.Splash;com.vivi.vivimusic,com.music.vivi.MainActivity;com.vivi.vivimusic,com.music.vivi.WelcomeActivity" ;;
esac

# Maintain active standby buckets for priority apps
am set-standby-bucket com.dudu.autoui active 2>/dev/null
am set-standby-bucket com.vialsoft.radarbot_free active 2>/dev/null
am set-standby-bucket com.vivi.vivimusic active 2>/dev/null
am set-standby-bucket com.llsl.viper4android active 2>/dev/null

# Disable NWD 5-second exit kill timer
setprop sys.whitelist.enable false

# Ensure ViPER4Android starts & receives boot completed
am broadcast -a android.intent.action.BOOT_COMPLETED -p com.llsl.viper4android 2>/dev/null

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
