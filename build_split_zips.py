import hashlib
import json
import os
import shutil
import tempfile
import xml.etree.ElementTree as ET
import zipfile

BASE_DIR = os.path.dirname(os.path.abspath(__file__))
WORKSPACE = BASE_DIR
STAGE_BASE = os.path.join(tempfile.gettempdir(), "passatb7_split_stage")
_V3_LOCAL = os.path.join(WORKSPACE, "PassatB7_Full_Restore_Module_v3.zip")
_V3_FALLBACK = os.path.join(os.path.dirname(WORKSPACE), "PassatB7", "PassatB7_Full_Restore_Module_v3.zip")
V3_ZIP = _V3_LOCAL if os.path.isfile(_V3_LOCAL) else _V3_FALLBACK
ONEKEY = os.path.join(WORKSPACE, "OneKeyInstall")
MOD_APKS = os.path.join(WORKSPACE, "K4811_APKs_Mod")

FRESH_ZIP = os.path.join(WORKSPACE, "PassatB7_1_Fresh_Install.zip")
MOD_ZIP = os.path.join(WORKSPACE, "PassatB7_2_Mod_Update.zip")
FIX_ALL_ZIP = os.path.join(WORKSPACE, "PassatB7_Fix_All_Mod.zip")

if os.path.exists(STAGE_BASE):
    shutil.rmtree(STAGE_BASE)

fresh_dir = os.path.join(STAGE_BASE, "fresh")
mod_dir = os.path.join(STAGE_BASE, "mod")
fix_dir = os.path.join(STAGE_BASE, "fix_all")
os.makedirs(fresh_dir)
os.makedirs(mod_dir)
os.makedirs(fix_dir)

OFFICIAL_UPDATE_BINARY = (
    "#!/sbin/sh\n\n"
    "#################\n"
    "# Initialization\n"
    "#################\n\n"
    "umask 022\n\n"
    "ui_print() { echo \"$1\"; }\n\n"
    "require_new_magisk() {\n"
    "  ui_print \"*******************************\"\n"
    "  ui_print \" Please install Magisk v20.4+! \"\n"
    "  ui_print \"*******************************\"\n"
    "  exit 1\n"
    "}\n\n"
    "OUTFD=$2\n"
    "ZIPFILE=$3\n\n"
    "mount /data 2>/dev/null\n\n"
    "[ -f /data/adb/magisk/util_functions.sh ] || require_new_magisk\n"
    ". /data/adb/magisk/util_functions.sh\n"
    "if [ -n \"$MAGISK_VER_CODE\" ] && [ \"$MAGISK_VER_CODE\" -eq \"$MAGISK_VER_CODE\" ] 2>/dev/null && [ \"$MAGISK_VER_CODE\" -lt 20400 ]; then\n"
    "  require_new_magisk\n"
    "fi\n\n"
    "install_module\n"
    "exit 0\n"
)

POST_FS_DATA_SH = """#!/system/bin/sh
MODDIR=${0%/*}
if [ -f /data/adb/.pb7_ota_pending ]; then
    rm -rf /data/system/package_cache/*/*com.nwd.android.phone* 2>/dev/null
    rm -rf /data/dalvik-cache/*/*com.nwd.android.phone* 2>/dev/null
    rm -f /data/adb/.pb7_ota_pending 2>/dev/null
fi
MARKER="$MODDIR/.phone_sig_reset_v3"
[ -f "$MARKER" ] && exit 0

rm -rf /data/system/package_cache/*/*com.nwd.android.phone* 2>/dev/null
rm -rf /data/app/*com.nwd.android.phone* 2>/dev/null
rm -rf /data/app/*/com.nwd.android.phone* 2>/dev/null
rm -rf /data/dalvik-cache/*/*com.nwd.android.phone* 2>/dev/null

PKGXML="/data/system/packages.xml"
BB="/data/adb/magisk/busybox"
if [ -f "$PKGXML" ] && grep -q 'name="com.nwd.android.phone"' "$PKGXML"; then
    cp -f "$PKGXML" "${PKGXML}.passat_bak" 2>/dev/null
    TMPXML="${PKGXML}.tmp_pb7"
    if [ -x "$BB" ]; then
        "$BB" awk '
        BEGIN { skip=0 }
        /<package[^>]*name="com\\.nwd\\.android\\.phone"/ {
            if ($0 ~ /\\/>[ \\t]*$/) { next }
            skip=1; next
        }
        skip && /<\\/package>/ { skip=0; next }
        !skip { print }
        ' "$PKGXML" > "$TMPXML" 2>/dev/null
    else
        awk '
        BEGIN { skip=0 }
        /<package[^>]*name="com\\.nwd\\.android\\.phone"/ {
            if ($0 ~ /\\/>[ \\t]*$/) { next }
            skip=1; next
        }
        skip && /<\\/package>/ { skip=0; next }
        !skip { print }
        ' "$PKGXML" > "$TMPXML" 2>/dev/null
    fi
if [ -s "$TMPXML" ] && grep -q '</packages>' "$TMPXML" && ! grep -q 'name="com.nwd.android.phone"' "$TMPXML"; then
        mv -f "$TMPXML" "$PKGXML"
        chmod 660 "$PKGXML" 2>/dev/null
        chown 1000:1000 "$PKGXML" 2>/dev/null
        chcon u:object_r:system_data_file:s0 "$PKGXML" 2>/dev/null
    else
        rm -f "$TMPXML" 2>/dev/null
    fi
fi
touch "$MARKER"

# Systemless 360 AVM cleanup (prevents stale /data/app or package_cache crashes on boot)
if ls -d "$MODDIR"/system/*/avm_nowada* "$MODDIR"/system/*/*avm* >/dev/null 2>&1; then
    HAD_AVM_DATA=0
    if ls -d /data/app/*com.ivicar.avm* /data/app/*/com.ivicar.avm* >/dev/null 2>&1; then
        HAD_AVM_DATA=1
        rm -rf /data/app/*com.ivicar.avm* /data/app/*/com.ivicar.avm* 2>/dev/null
    fi
    AVM_MARKER="$MODDIR/.avm_sig_reset_v2"
    if [ ! -f "$AVM_MARKER" ] || [ "$HAD_AVM_DATA" -eq 1 ]; then
        rm -rf /data/system/package_cache/*/*com.ivicar.avm* /data/dalvik-cache/*/*com.ivicar.avm* 2>/dev/null
        NEED_AVM_RESET=0
        if [ "$HAD_AVM_DATA" -eq 1 ]; then
            NEED_AVM_RESET=1
        elif [ -f "$PKGXML" ] && grep -q 'name="com.ivicar.avm"' "$PKGXML" && ! grep 'name="com.ivicar.avm"' "$PKGXML" | grep -q 'version="20260810"'; then
            NEED_AVM_RESET=1
        fi
        if [ "$NEED_AVM_RESET" -eq 1 ] && [ -f "$PKGXML" ] && grep -q 'name="com.ivicar.avm"' "$PKGXML"; then
            cp -f "$PKGXML" "${PKGXML}.avm_bak" 2>/dev/null
            TMPXML="${PKGXML}.tmp_avm"
            if [ -x "$BB" ]; then
                "$BB" awk '
                BEGIN { skip=0 }
                /<package[^>]*name="com\\.ivicar\\.avm"/ { if ($0 ~ /\\/>[ \\t]*$/) { next } skip=1; next }
                skip && /<\\/package>/ { skip=0; next }
                !skip { print }
                ' "$PKGXML" > "$TMPXML" 2>/dev/null
            else
                awk '
                BEGIN { skip=0 }
                /<package[^>]*name="com\\.ivicar\\.avm"/ { if ($0 ~ /\\/>[ \\t]*$/) { next } skip=1; next }
                skip && /<\\/package>/ { skip=0; next }
                !skip { print }
                ' "$PKGXML" > "$TMPXML" 2>/dev/null
            fi
            if [ -s "$TMPXML" ] && grep -q '</packages>' "$TMPXML" && ! grep -q 'name="com.ivicar.avm"' "$TMPXML"; then
                mv -f "$TMPXML" "$PKGXML"
                chmod 660 "$PKGXML" 2>/dev/null
                chown 1000:1000 "$PKGXML" 2>/dev/null
                chcon u:object_r:system_data_file:s0 "$PKGXML" 2>/dev/null
            else
                rm -f "$TMPXML" 2>/dev/null
            fi
        fi
        touch "$AVM_MARKER"
    fi
fi
"""

AVM_INSTALL_SNIPPET = r"""
if ls /data/adb/modules/*lsposed* >/dev/null 2>&1 || ls /data/adb/lspd* >/dev/null 2>&1 || ls /data/adb/modules/*corepatch* >/dev/null 2>&1 || [ -f /data/adb/enable_avm_rtsp ]; then
    ui_print "- CorePatch/LSPosed detected: staging 360 AVM RTSP (VP1.1.33 off-thread bridge)..."
    STOCK_AVM=""
    for p in /system/app/avm_nowada*/*.apk /system/priv-app/avm_nowada*/*.apk /system/app/*avm*/*.apk /system/priv-app/*avm*/*.apk; do
        if [ -f "$p" ]; then STOCK_AVM="$p"; break; fi
    done
    if [ -z "$STOCK_AVM" ] && $BOOTMODE; then
        for p in $(pm path com.ivicar.avm 2>/dev/null | sed 's/^package://'); do
            case "$p" in /system/*|/product/*|/vendor/*) [ -f "$p" ] && STOCK_AVM="$p" && break ;; esac
        done
    fi
    [ -z "$STOCK_AVM" ] && STOCK_AVM="/system/app/avm_nowada_K4811_VP1.1.33/avm_nowada_K4811_VP1.1.33.apk"
    case "$STOCK_AVM" in
        /system/*) REL_AVM="${STOCK_AVM#/}" ;;
        /product/*|/vendor/*) REL_AVM="system/${STOCK_AVM#/}" ;;
        *) REL_AVM="system/app/avm_nowada_K4811_VP1.1.33/avm_nowada_K4811_VP1.1.33.apk" ;;
    esac
    DST_AVM="$MODPATH/$REL_AVM"
    DST_AVM_DIR="$(dirname "$DST_AVM")"
    STOCK_AVM_DIR="$(dirname "$STOCK_AVM")"
    mkdir -p "$DST_AVM_DIR/lib/arm64"
    cp -f "$MODPATH/avm_mod/avm_nowada_K4811_VP1.1.33_RTSP.apk" "$DST_AVM"
    chmod 755 "$DST_AVM_DIR" "$DST_AVM_DIR/lib" "$DST_AVM_DIR/lib/arm64" 2>/dev/null
    chmod 644 "$DST_AVM" 2>/dev/null
    chcon u:object_r:system_file:s0 "$DST_AVM" 2>/dev/null
    if [ -d "$MODPATH/avm_mod/lib/arm64" ]; then
        cp -f "$MODPATH/avm_mod/lib/arm64/"*.so "$DST_AVM_DIR/lib/arm64/" 2>/dev/null
        chmod 644 "$DST_AVM_DIR/lib/arm64/"*.so 2>/dev/null
        chcon -R u:object_r:system_file:s0 "$DST_AVM_DIR/lib" 2>/dev/null
        [ -d "$STOCK_AVM_DIR/lib/arm64" ] && touch "$DST_AVM_DIR/lib/arm64/.replace"
    fi
    if [ -d "$STOCK_AVM_DIR/oat" ]; then
        mkdir -p "$DST_AVM_DIR/oat"
        chmod 755 "$DST_AVM_DIR/oat" 2>/dev/null
        touch "$DST_AVM_DIR/oat/.replace"
    fi
    rm -rf /data/app/*com.ivicar.avm* /data/app/*/com.ivicar.avm* 2>/dev/null
    rm -rf /data/system/package_cache/*/*com.ivicar.avm* /data/dalvik-cache/*/*com.ivicar.avm* 2>/dev/null
    [ -d /data/adb/modules/PassatB7_AVM_RTSP ] && touch /data/adb/modules/PassatB7_AVM_RTSP/remove 2>/dev/null
    if $BOOTMODE; then
        for p in android.permission.CAMERA android.permission.READ_EXTERNAL_STORAGE android.permission.WRITE_EXTERNAL_STORAGE android.permission.ACCESS_FINE_LOCATION android.permission.ACCESS_COARSE_LOCATION android.permission.READ_PHONE_STATE; do
            pm grant com.ivicar.avm "$p" </dev/null >/dev/null 2>&1
        done
        appops set com.ivicar.avm SYSTEM_ALERT_WINDOW allow </dev/null >/dev/null 2>&1
        dumpsys deviceidle whitelist +com.ivicar.avm </dev/null >/dev/null 2>&1
        am set-standby-bucket com.ivicar.avm active </dev/null >/dev/null 2>&1
        am start-foreground-service -n com.ivicar.avm/com.ivicar.core.DaemonService </dev/null >/dev/null 2>&1
    fi
else
    ui_print "- Note: Enable CorePatch (LSPosed) & touch /data/adb/enable_avm_rtsp to activate 360 RTSP (:8554)."
fi
rm -rf "$MODPATH/avm_mod" 2>/dev/null
"""

COMMON_RUNTIME_FIX_SH = r"""
if $BOOTMODE; then
    ui_print "- Fixing Radarbot PiP small-window list & permissions..."
    CUR_LIST=$(settings get system nwd_smallwindowlist </dev/null 2>/dev/null)
    [ "$CUR_LIST" = "null" ] && CUR_LIST=""
    for entry in \
        "com.vialsoft.radarbot_free,com.vialsoft.radarbot.MainActivity" \
        "com.vialsoft.radarbot_free,com.vialsoft.radarbot.Splash" \
        "com.vivi.vivimusic,com.music.vivi.MainActivity" \
        "com.vivi.vivimusic,com.music.vivi.WelcomeActivity"; do
        case ";${CUR_LIST};" in
            *";${entry};"*) ;;
            *) [ -n "$CUR_LIST" ] && CUR_LIST="${CUR_LIST};${entry}" || CUR_LIST="${entry}" ;;
        esac
    done
    settings put system nwd_smallwindowlist "$CUR_LIST" </dev/null 2>/dev/null
    for pkg in com.vialsoft.radarbot_free com.vivi.vivimusic com.dudu.autoui; do
        appops set "$pkg" PICTURE_IN_PICTURE allow </dev/null >/dev/null 2>&1
        appops set "$pkg" SYSTEM_ALERT_WINDOW allow </dev/null >/dev/null 2>&1
        dumpsys deviceidle whitelist +"$pkg" </dev/null >/dev/null 2>&1
        am set-standby-bucket "$pkg" active </dev/null >/dev/null 2>&1
    done
    if pm path com.vialsoft.radarbot_free >/dev/null 2>&1; then
        RB_DUMP=$(dumpsys package com.vialsoft.radarbot_free 2>/dev/null)
        case "$RB_DUMP" in
            *"allowEmbedded"*|*"ALLOW_EMBEDDED"*) ;;
            *) ui_print "! NOTE: Radarbot appears unpatched (Play Store update?); flash Fresh Install or disable Play auto-update for Radarbot if it still opens fullscreen." ;;
        esac
    fi

    ui_print "- Auto-whitelisting ADAS / Traffic / DVR apps for background recording..."
    ADAS_PKGS=$(pm list packages </dev/null 2>/dev/null | sed 's/^package://' | grep -iE 'traf|adas|dvr|cardvr|fvision|dashcam|ucam|roadcam' | sort -u)
    for apkg in $ADAS_PKGS; do
        [ -n "$apkg" ] || continue
        ui_print "  -> Whitelisting ADAS/DVR: $apkg"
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
        [ -f /data/nwdappconfig/app/BackgroundManager.ini ] && ! grep -q "white:$apkg" /data/nwdappconfig/app/BackgroundManager.ini 2>/dev/null && echo "white:$apkg" >> /data/nwdappconfig/app/BackgroundManager.ini 2>/dev/null
        [ -f /data/nwdappconfig/app/PromotionAppAdjList.ini ] && ! grep -q "^$apkg$" /data/nwdappconfig/app/PromotionAppAdjList.ini 2>/dev/null && echo "$apkg" >> /data/nwdappconfig/app/PromotionAppAdjList.ini 2>/dev/null
        dumpsys deviceidle whitelist +"$apkg" </dev/null >/dev/null 2>&1
        am set-standby-bucket "$apkg" active </dev/null >/dev/null 2>&1
        appops set "$apkg" RUN_IN_BACKGROUND allow </dev/null >/dev/null 2>&1
        appops set "$apkg" RUN_ANY_IN_BACKGROUND allow </dev/null >/dev/null 2>&1
        for p in android.permission.CAMERA android.permission.RECORD_AUDIO android.permission.READ_EXTERNAL_STORAGE android.permission.WRITE_EXTERNAL_STORAGE android.permission.ACCESS_FINE_LOCATION android.permission.ACCESS_COARSE_LOCATION; do
            pm grant "$apkg" "$p" </dev/null >/dev/null 2>&1
        done
        am broadcast -a android.intent.action.BOOT_COMPLETED -p "$apkg" </dev/null >/dev/null 2>&1
    done

    for p in android.permission.CAMERA android.permission.READ_EXTERNAL_STORAGE android.permission.WRITE_EXTERNAL_STORAGE android.permission.ACCESS_FINE_LOCATION android.permission.ACCESS_COARSE_LOCATION android.permission.READ_PHONE_STATE; do
        pm grant com.ivicar.avm "$p" </dev/null >/dev/null 2>&1
    done
    appops set com.ivicar.avm SYSTEM_ALERT_WINDOW allow </dev/null >/dev/null 2>&1
    dumpsys deviceidle whitelist +com.ivicar.avm </dev/null >/dev/null 2>&1
    am set-standby-bucket com.ivicar.avm active </dev/null >/dev/null 2>&1
fi

ui_print "- Navigation volume mixing: persistent level 8 (edit /data/adb/pb7_nav_mix, 'off' disables)..."
[ -f /data/adb/pb7_nav_mix ] || echo 8 > /data/adb/pb7_nav_mix
chmod 644 /data/adb/pb7_nav_mix 2>/dev/null
if [ -f /data/adb/service.d/sound_mix_persister.sh ]; then
    mv -f /data/adb/service.d/sound_mix_persister.sh /data/adb/service.d/sound_mix_persister.sh.disabled 2>/dev/null
fi
if $BOOTMODE; then
    PB7_MIX=$(cat /data/adb/pb7_nav_mix 2>/dev/null | tr -dc '0-9')
    [ -n "$PB7_MIX" ] && settings put system mcu_other_setting_volume_mix "$PB7_MIX" </dev/null 2>/dev/null
fi

if [ -d "$MODPATH/viper_presets" ]; then
    ui_print "- Installing Passat B7 ViPER4Android presets (K4811 Direct & Direct Warm)..."
    for sdb in /sdcard /storage/emulated/0; do
        if [ -d "$sdb" ]; then
            mkdir -p "$sdb/Download/ViPER4Android" "$sdb/ViPER4Android/Presets" 2>/dev/null
            cp -f "$MODPATH/viper_presets/"*.json "$sdb/Download/ViPER4Android/" 2>/dev/null
            cp -f "$MODPATH/viper_presets/"*.json "$sdb/ViPER4Android/Presets/" 2>/dev/null
            chmod 664 "$sdb/Download/ViPER4Android/"*.json "$sdb/ViPER4Android/Presets/"*.json 2>/dev/null
        fi
    done
fi
"""

INSTALL_HELPER_SH = r"""
run_pm_timeout() {
    TMO="$1"; OUTF="$2"; INPF="$3"; shift 3
    : > "$OUTF"
    if [ -n "$INPF" ]; then
        "$@" < "$INPF" > "$OUTF" 2>&1 &
    else
        "$@" </dev/null > "$OUTF" 2>&1 &
    fi
    CPID=$!
    I=0
    while [ "$I" -lt "$TMO" ]; do
        kill -0 "$CPID" 2>/dev/null || break
        sleep 1
        I=$((I + 1))
    done
    if kill -0 "$CPID" 2>/dev/null; then
        kill -9 "$CPID" 2>/dev/null
        wait "$CPID" 2>/dev/null
        echo "TIMEOUT" >> "$OUTF"
        return 124
    fi
    wait "$CPID" 2>/dev/null
    return $?
}

install_apk_safe() {
    APK="$1"
    [ -f "$APK" ] || return 0
    if ! $BOOTMODE; then
        ui_print "  -> Queued $(basename "$APK") for boot install"
        touch "$MODPATH/.install_apks_on_boot"
        return 0
    fi
    NAME=$(basename "$APK")
    SIZE=$(wc -c < "$APK" 2>/dev/null | tr -dc '0-9')
    PM_OUT="$TMPDIR/pm_install.out"
    ui_print "  -> Installing $NAME ($SIZE B)..."
    if [ -n "$SIZE" ] && [ "$SIZE" -gt 0 ]; then
        run_pm_timeout 35 "$PM_OUT" "$APK" cmd package install -r -d -g -S "$SIZE"
        OUT=$(tr '\r\n' ' ' < "$PM_OUT" 2>/dev/null)
        case "$OUT" in
            *Success*) ui_print "     OK ($NAME)"; return 0 ;;
        esac
        run_pm_timeout 35 "$PM_OUT" "$APK" pm install -r -d -g -S "$SIZE"
        OUT=$(tr '\r\n' ' ' < "$PM_OUT" 2>/dev/null)
        case "$OUT" in
            *Success*) ui_print "     OK ($NAME)"; return 0 ;;
        esac
    else
        run_pm_timeout 35 "$PM_OUT" "" pm install -r -d -g "$APK"
        OUT=$(tr '\r\n' ' ' < "$PM_OUT" 2>/dev/null)
        case "$OUT" in
            *Success*) ui_print "     OK ($NAME)"; return 0 ;;
        esac
    fi
    touch "$MODPATH/.install_apks_on_boot"
    ui_print "     Deferred ($NAME): $OUT"
    return 0
}
"""

def sync_common_mods(dst_dir, include_avm=False):
    # Systemlessly replace OEM /system/priv-app/com.nwd.android.phone with our unified app
    priv_dir = os.path.join(dst_dir, "system", "priv-app", "com.nwd.android.phone")
    os.makedirs(priv_dir, exist_ok=True)
    hu_src = os.path.join(MOD_APKS, "phone-release.apk")
    if not os.path.isfile(hu_src):
        raise FileNotFoundError(f"Missing freshly built Headunit APK: {hu_src} (run build_tools.py --all first)")
    shutil.copy2(hu_src, os.path.join(priv_dir, "com.nwd.android.phone.apk"))

    os.makedirs(os.path.join(dst_dir, "phone_companion"), exist_ok=True)
    ph_src = os.path.join(MOD_APKS, "PassatB7_Phone_Assistant.apk")
    if not os.path.isfile(ph_src):
        raise FileNotFoundError(f"Missing freshly built Phone APK: {ph_src} (run build_tools.py --all first)")
    shutil.copy2(ph_src, os.path.join(dst_dir, "phone_companion", "PassatB7_Phone_Assistant.apk"))

    avm_dst = os.path.join(dst_dir, "avm_mod")
    if os.path.exists(avm_dst):
        shutil.rmtree(avm_dst)
    if include_avm:
        os.makedirs(avm_dst, exist_ok=True)
        avm_src = os.path.join(MOD_APKS, "avm_nowada_K4811_VP1.1.33_RTSP.apk")
        if not os.path.isfile(avm_src):
            raise FileNotFoundError(f"Missing AVM APK: {avm_src}")
        shutil.copy2(avm_src, os.path.join(avm_dst, "avm_nowada_K4811_VP1.1.33_RTSP.apk"))
        avm_lib_dir = os.path.join(avm_dst, "lib", "arm64")
        os.makedirs(avm_lib_dir, exist_ok=True)
        with zipfile.ZipFile(avm_src, "r") as zapk:
            for nm in zapk.namelist():
                if nm.startswith("lib/arm64-v8a/") and nm.endswith(".so"):
                    with open(os.path.join(avm_lib_dir, os.path.basename(nm)), "wb") as out_so:
                        out_so.write(zapk.read(nm))

    ov_mount = os.path.join(dst_dir, "system", "vendor", "overlay")
    os.makedirs(ov_mount, exist_ok=True)
    shutil.copy2(
        os.path.join(ONEKEY, "overlays", "PassatB7_SystemUIPlugin_Overlay.apk"),
        os.path.join(ov_mount, "PassatB7_SystemUIPlugin_Overlay.apk"),
    )

    for sub in ("configs",):
        target = os.path.join(dst_dir, sub)
        if os.path.exists(target):
            shutil.rmtree(target)
        shutil.copytree(os.path.join(ONEKEY, sub), target)
    dsp_dir = os.path.join(dst_dir, "dsp")
    if os.path.exists(dsp_dir):
        shutil.rmtree(dsp_dir)

    viper_presets_dst = os.path.join(dst_dir, "viper_presets")
    if os.path.exists(viper_presets_dst):
        shutil.rmtree(viper_presets_dst)
    os.makedirs(viper_presets_dst, exist_ok=True)
    onekey_dsp = os.path.join(ONEKEY, "dsp")
    for fn in sorted(os.listdir(onekey_dsp)):
        if fn.endswith(".json"):
            shutil.copy2(os.path.join(onekey_dsp, fn), os.path.join(viper_presets_dst, fn))

    os.makedirs(os.path.join(dst_dir, "scripts"), exist_ok=True)
    shutil.copy2(
        os.path.join(ONEKEY, "scripts", "99-headunit-tweaks.sh"),
        os.path.join(dst_dir, "scripts", "99-headunit-tweaks.sh"),
    )


def write_magisk_meta(dst_dir):
    meta_dir = os.path.join(dst_dir, "META-INF", "com", "google", "android")
    os.makedirs(meta_dir, exist_ok=True)
    with open(os.path.join(meta_dir, "update-binary"), "w", encoding="utf-8", newline="\n") as f:
        f.write(OFFICIAL_UPDATE_BINARY)
    with open(os.path.join(meta_dir, "updater-script"), "w", encoding="utf-8", newline="\n") as f:
        f.write("#MAGISK\n")
    with open(os.path.join(dst_dir, "post-fs-data.sh"), "w", encoding="utf-8", newline="\n") as f:
        f.write(POST_FS_DATA_SH)


ANDROID_NS = "{http://schemas.android.com/apk/res/android}"


def read_manifest_version(manifest_path, default_code=30200, default_name="3.2.0"):
    if not os.path.exists(manifest_path):
        return default_code, default_name
    root = ET.parse(manifest_path).getroot()
    return (
        int(root.attrib.get(ANDROID_NS + "versionCode", str(default_code))),
        root.attrib.get(ANDROID_NS + "versionName", default_name),
    )


def file_sha256(path):
    h = hashlib.sha256()
    with open(path, "rb") as fp:
        for chunk in iter(lambda: fp.read(65536), b""):
            h.update(chunk)
    return h.hexdigest()


def sanitize_dudu_prefs_dir(prefs_dir):
    """Strip personal DUDU VIP auth tokens, device IDs, and cell-tower history before packaging."""
    if not os.path.isdir(prefs_dir):
        return
    for remove_name in ("LocationSDK.xml", "settings_temp.xml"):
        p = os.path.join(prefs_dir, remove_name)
        if os.path.isfile(p):
            os.remove(p)
    settings_xml = os.path.join(prefs_dir, "settings.xml")
    if os.path.isfile(settings_xml):
        lines = open(settings_xml, "r", encoding="utf-8", errors="replace").readlines()
        cleaned = [
            ln for ln in lines
            if 'name="LOGIN_USER_ID"' not in ln and 'name="LOGIN_USER_INFO"' not in ln
        ]
        with open(settings_xml, "w", encoding="utf-8", newline="\n") as sf:
            sf.writelines(cleaned)


def verify_apk_version_code(apk_path, expected_code):
    import subprocess
    sdk = (
        os.environ.get("ANDROID_HOME")
        or os.environ.get("ANDROID_SDK_ROOT")
        or (os.path.join(os.environ.get("LOCALAPPDATA", ""), "Android", "Sdk") if os.environ.get("LOCALAPPDATA") else "")
    )
    aapt2 = None
    if sdk and os.path.isdir(os.path.join(sdk, "build-tools")):
        versions = sorted(os.listdir(os.path.join(sdk, "build-tools")))
        if versions:
            cand = os.path.join(sdk, "build-tools", versions[-1], "aapt2.exe" if os.name == "nt" else "aapt2")
            if os.path.isfile(cand):
                aapt2 = cand
    if not aapt2:
        return
    out = subprocess.check_output([aapt2, "dump", "badging", apk_path], stderr=subprocess.STDOUT).decode("utf-8", "replace")
    needle = f"versionCode='{expected_code}'"
    if needle not in out:
        raise RuntimeError(f"{apk_path} does not match expected {needle}; rebuild APKs with build_tools.py --all first")


HU_VER_CODE, HU_VER_NAME = read_manifest_version(os.path.join(WORKSPACE, "PassatB7Connect", "k4811_phone_unified", "AndroidManifest.xml"))
PH_VER_CODE, PH_VER_NAME = read_manifest_version(os.path.join(WORKSPACE, "PassatB7Connect", "callersync_app", "AndroidManifest.xml"))
assert HU_VER_CODE == PH_VER_CODE, f"Version drift: headunit={HU_VER_CODE} vs phone={PH_VER_CODE}"
verify_apk_version_code(os.path.join(MOD_APKS, "phone-release.apk"), HU_VER_CODE)
verify_apk_version_code(os.path.join(MOD_APKS, "PassatB7_Phone_Assistant.apk"), PH_VER_CODE)
REL_VERSION_NAME = HU_VER_NAME
REL_VERSION_CODE = HU_VER_CODE
REL_TAG = f"v{REL_VERSION_NAME}"


# --- 1. PassatB7_1_Fresh_Install.zip = COMPLETE ALL-IN-ONE ---
with zipfile.ZipFile(V3_ZIP, "r") as zin:
    zin.extractall(fresh_dir)

sanitize_dudu_prefs_dir(os.path.join(fresh_dir, "dudu_prefs"))

for legacy_apk in ("PassatB7BtPhone.apk", "PassatB7MfdBridge.apk"):
    p = os.path.join(fresh_dir, "apks", legacy_apk)
    if os.path.exists(p):
        os.remove(p)

DUDU_PURE_APK = os.path.join(WORKSPACE, "dudulauncher_1.016020_vw_pure.apk")
if not os.path.isfile(DUDU_PURE_APK):
    raise FileNotFoundError(f"Missing DUDU Pure VW APK: {DUDU_PURE_APK}")
shutil.copy2(DUDU_PURE_APK, os.path.join(fresh_dir, "apks", "DUDU_Launcher.apk"))

sync_common_mods(fresh_dir, include_avm=True)
write_magisk_meta(fresh_dir)

with open(os.path.join(fresh_dir, "module.prop"), "w", encoding="utf-8", newline="\n") as f:
    f.write(
        "id=PassatB7_Fresh_Install\n"
        "name=Passat B7 Fresh Install (Complete All-in-One)\n"
        f"version={REL_TAG}\n"
        f"versionCode={REL_VERSION_CODE}\n"
        "author=PassatB7_Mod\n"
        "description=Complete restore + unified systemless BT Phone & Assistant (com.nwd.android.phone), DUDU Launcher, ViVi Music, Radarbot, ViPER4Android FX, SystemUI Dark Glass + Hotspot & 360 RTSP opt-in (preserves custom headunit DSP).\n"
    )

fresh_cust_path = os.path.join(fresh_dir, "customize.sh")
fresh_cust = open(fresh_cust_path, "r", encoding="utf-8").read()
if "run_pm_timeout()" not in fresh_cust:
    fresh_cust = fresh_cust.replace("SKIPUNZIP=0", "SKIPUNZIP=0\n" + INSTALL_HELPER_SH, 1)

LEGACY_BTPHONE_BLOCK = """ui_print "- Configuring Passat B7 BT Phone & VoIP Modal..."
appops set com.passatb7.btphone SYSTEM_ALERT_WINDOW allow 2>/dev/null
cmd notification allow_listener com.passatb7.btphone/com.passatb7.btphone.LocalVoipNotifService 2>/dev/null
dumpsys deviceidle whitelist +com.passatb7.btphone 2>/dev/null
am set-standby-bucket com.passatb7.btphone active 2>/dev/null"""

assert LEGACY_BTPHONE_BLOCK in fresh_cust, "Expected legacy btphone block in V3 customize.sh"
UNIFIED_PHONE_CONFIG_BLOCK = """ui_print "- Configuring unified Passat B7 Phone & Assistant (com.nwd.android.phone)..."
chmod 755 $MODPATH/system/priv-app $MODPATH/system/priv-app/com.nwd.android.phone $MODPATH/post-fs-data.sh 2>/dev/null
chmod 644 $MODPATH/system/priv-app/com.nwd.android.phone/com.nwd.android.phone.apk 2>/dev/null
chcon u:object_r:system_file:s0 $MODPATH/system/priv-app/com.nwd.android.phone/com.nwd.android.phone.apk 2>/dev/null
if [ -d /data/nwdappconfig/app/.app ]; then
    cp -f $MODPATH/system/priv-app/com.nwd.android.phone/com.nwd.android.phone.apk /data/nwdappconfig/app/.app/phone-release.apk.tmp 2>/dev/null
    chmod 644 /data/nwdappconfig/app/.app/phone-release.apk.tmp 2>/dev/null
    mv -f /data/nwdappconfig/app/.app/phone-release.apk.tmp /data/nwdappconfig/app/.app/phone-release.apk 2>/dev/null
fi
rm -rf /data/system/package_cache/*/*com.nwd.android.phone* /data/dalvik-cache/*/*com.nwd.android.phone* 2>/dev/null
if $BOOTMODE; then
    run_pm_timeout 8 "$TMPDIR/pm_rm1.out" "" pm uninstall com.passatb7.btphone
    run_pm_timeout 8 "$TMPDIR/pm_rm2.out" "" pm uninstall com.passatb7.mfdbridge
    for p in android.permission.ACCESS_FINE_LOCATION android.permission.ACCESS_COARSE_LOCATION android.permission.ACCESS_BACKGROUND_LOCATION android.permission.READ_CONTACTS android.permission.CALL_PHONE; do
        pm grant com.nwd.android.phone "$p" 2>/dev/null
    done
    appops set com.nwd.android.phone SYSTEM_ALERT_WINDOW allow 2>/dev/null
    cmd notification allow_listener com.nwd.android.phone/com.passatb7.headunit.UnifiedNotificationListener 2>/dev/null
    dumpsys deviceidle whitelist +com.nwd.android.phone 2>/dev/null
    am set-standby-bucket com.nwd.android.phone active 2>/dev/null
    settings put system accelerometer_rotation 0 </dev/null 2>/dev/null
    settings put system user_rotation 1 </dev/null 2>/dev/null
    for pkg in com.android.nfc com.google.android.apps.inputmethod.zhuyin com.nwd.check.appver com.nwd.filesharing com.nwd.guidebookskin com.nwd.whole.machine com.sprd.logmanager com.sprd.autoslt com.unisoc.storageclearmanager com.android.dreams.phototable com.android.bookmarkprovider; do
        pm disable-user --user 0 "$pkg" </dev/null >/dev/null 2>&1
    done
    cmd package compile -m speed -f com.nwd.android.phone </dev/null >/dev/null 2>&1
fi"""
LEGACY_DSP_BLOCK = """ui_print "- Restoring Passat B7 DSP 32-band EQ presets & Time Alignment..."
mkdir -p /data/nwdappconfig/app/eq3
cp -rf $MODPATH/dsp/eq3/* /data/nwdappconfig/app/eq3/ 2>/dev/null
cp -f $MODPATH/dsp/DspDefault.ini /data/nwdappconfig/app/DspDefault.ini 2>/dev/null
chmod 777 /data/nwdappconfig/app/eq3 /data/nwdappconfig/app/eq3/* /data/nwdappconfig/app/DspDefault.ini 2>/dev/null
mkdir -p /data/data/com.nwd.audioset/shared_prefs
cp -f $MODPATH/dsp/DspData.xml /data/data/com.nwd.audioset/shared_prefs/DspData.xml 2>/dev/null
chmod 660 /data/data/com.nwd.audioset/shared_prefs/DspData.xml 2>/dev/null"""
fresh_cust = fresh_cust.replace("\r\n", "\n")
fresh_cust = fresh_cust.replace(
    'for apk in $MODPATH/apks/*.apk; do\n    [ -f "$apk" ] && pm install -r -d -g "$apk" >/dev/null 2>&1\ndone',
    'am force-stop com.dudu.autoui </dev/null >/dev/null 2>&1\nfor apk in $MODPATH/apks/*.apk; do\n    install_apk_safe "$apk"\ndone',
    1,
)
fresh_cust = fresh_cust.replace(
    'ui_print "- Restoring DUDU Launcher settings & card configs..."',
    'ui_print "- Restoring DUDU Launcher settings & card configs..."\n$BOOTMODE && am force-stop com.dudu.autoui </dev/null >/dev/null 2>&1',
    1,
)
fresh_cust = fresh_cust.replace(LEGACY_BTPHONE_BLOCK, UNIFIED_PHONE_CONFIG_BLOCK + "\n" + AVM_INSTALL_SNIPPET + "\n" + COMMON_RUNTIME_FIX_SH, 1)
assert LEGACY_DSP_BLOCK in fresh_cust, "Expected legacy DSP block in V3 customize.sh"
fresh_cust = fresh_cust.replace(LEGACY_DSP_BLOCK, 'ui_print "- Preserving existing headunit DSP presets & EQ..."', 1)
fresh_cust = fresh_cust.replace("chmod 777 /data/nwdappconfig/app/.app/phone-release.apk.tmp", "chmod 644 /data/nwdappconfig/app/.app/phone-release.apk.tmp")
assert "LocalVoipNotifService" not in fresh_cust and "UnifiedNotificationListener" in fresh_cust
assert "DspData.xml" not in fresh_cust and "DspDefault.ini" not in fresh_cust and "/eq3" not in fresh_cust and "com.nwd.audioset" not in fresh_cust
with open(fresh_cust_path, "w", encoding="utf-8", newline="\n") as f:
    f.write(fresh_cust)

# --- 2. PassatB7_2_Mod_Update.zip = Unified BT Phone + Assistant Mod ONLY (no DUDU/ViVi/Radarbot/V4A/AVM) ---
sync_common_mods(mod_dir, include_avm=False)
write_magisk_meta(mod_dir)

with open(os.path.join(mod_dir, "module.prop"), "w", encoding="utf-8", newline="\n") as f:
    f.write(
        "id=PassatB7_Mod_Update\n"
        "name=Passat B7 Unified Phone & Assistant Mod\n"
        f"version={REL_TAG}\n"
        f"versionCode={REL_VERSION_CODE}\n"
        "author=PassatB7_Mod\n"
        "description=Replaces OEM BT Phone with unified persistent Passat B7 Phone & Assistant (Offline Trips/Logs, 2.0 TDI 130kW DQ250, Garage, Notification Bubbles, BT SPP RPC) & SystemUI Dark Glass + Hotspot (preserves custom headunit DSP).\n"
    )

# Preserve full OneKeyInstall/scripts/99-headunit-tweaks.sh (PiP smallwindowlist, .install_apks_on_boot, DUDU/ViVi/Radarbot/V4A policies)
shutil.copy2(os.path.join(ONEKEY, "scripts", "99-headunit-tweaks.sh"), os.path.join(mod_dir, "scripts", "99-headunit-tweaks.sh"))

mod_customize_sh = f"""SKIPUNZIP=0
{INSTALL_HELPER_SH}
ui_print "***********************************************"
ui_print "*  Passat B7 Unified BT Phone & Assistant     *"
ui_print "*  (Replaces OEM Dialer: com.nwd.android.phone)*"
ui_print "***********************************************"

ui_print "- Setting systemless priv-app permissions..."
chmod 755 $MODPATH/system/priv-app $MODPATH/system/priv-app/com.nwd.android.phone
chmod 644 $MODPATH/system/priv-app/com.nwd.android.phone/com.nwd.android.phone.apk
chcon u:object_r:system_file:s0 $MODPATH/system/priv-app/com.nwd.android.phone/com.nwd.android.phone.apk 2>/dev/null
chmod 755 $MODPATH/post-fs-data.sh
if [ -d /data/nwdappconfig/app/.app ]; then
    ui_print "- Syncing NWD /data/nwdappconfig/app/.app/phone-release.apk..."
    cp -f $MODPATH/system/priv-app/com.nwd.android.phone/com.nwd.android.phone.apk /data/nwdappconfig/app/.app/phone-release.apk.tmp 2>/dev/null
    chmod 644 /data/nwdappconfig/app/.app/phone-release.apk.tmp 2>/dev/null
    mv -f /data/nwdappconfig/app/.app/phone-release.apk.tmp /data/nwdappconfig/app/.app/phone-release.apk 2>/dev/null
fi
rm -rf /data/system/package_cache/*/*com.nwd.android.phone* /data/dalvik-cache/*/*com.nwd.android.phone* 2>/dev/null

if $BOOTMODE; then
    ui_print "- Removing legacy standalone PassatB7 APKs if present..."
    run_pm_timeout 8 "$TMPDIR/pm_rm1.out" "" pm uninstall com.passatb7.btphone
    run_pm_timeout 8 "$TMPDIR/pm_rm2.out" "" pm uninstall com.passatb7.mfdbridge
    for p in android.permission.ACCESS_FINE_LOCATION android.permission.ACCESS_COARSE_LOCATION android.permission.ACCESS_BACKGROUND_LOCATION android.permission.READ_CONTACTS android.permission.CALL_PHONE; do
        pm grant com.nwd.android.phone "$p" 2>/dev/null
    done
    appops set com.nwd.android.phone SYSTEM_ALERT_WINDOW allow 2>/dev/null
    cmd notification allow_listener com.nwd.android.phone/com.passatb7.headunit.UnifiedNotificationListener 2>/dev/null
fi

ui_print "- Restoring NWD OEM Whitelists & CAN rules..."
mkdir -p /data/nwdappconfig/app
cp -f $MODPATH/configs/* /data/nwdappconfig/app/ 2>/dev/null
chmod 777 /data/nwdappconfig/app/* 2>/dev/null
cp -f $MODPATH/configs/* /system/config/app/ 2>/dev/null
chmod 755 /system/config/app/* 2>/dev/null

ui_print "- Installing persistent boot service script..."
mkdir -p /data/adb/service.d
cp -f $MODPATH/scripts/99-headunit-tweaks.sh /data/adb/service.d/99-headunit-tweaks.sh 2>/dev/null
chmod 755 /data/adb/service.d/99-headunit-tweaks.sh 2>/dev/null

if $BOOTMODE; then
    ui_print "- Configuring SystemUI, landscape lock, Hotspot & standby policies..."
    settings put system accelerometer_rotation 0 </dev/null 2>/dev/null
    settings put system user_rotation 1 </dev/null 2>/dev/null
    settings put global enable_freeform_support 1 </dev/null 2>/dev/null
    settings put global force_resizable_activities 1 </dev/null 2>/dev/null
    settings put system nwd_statusbar_voltage_display 1 </dev/null 2>/dev/null
    settings put system hide_sim_options 0 </dev/null 2>/dev/null
    settings put system jump_to_cloud_sim_disabled 0 </dev/null 2>/dev/null
    settings put system only_header_enable 1 </dev/null 2>/dev/null
    settings put secure icon_blacklist "rotate,managed_profile,work" </dev/null 2>/dev/null

    dumpsys deviceidle whitelist +com.nwd.android.phone </dev/null >/dev/null 2>&1
    am set-standby-bucket com.nwd.android.phone active </dev/null >/dev/null 2>&1
    pm disable-user --user 0 com.nwd.carad.service </dev/null >/dev/null 2>&1
    pm disable-user --user 0 com.nwd.carstore.service </dev/null >/dev/null 2>&1
    for pkg in com.android.nfc com.google.android.apps.inputmethod.zhuyin com.nwd.check.appver com.nwd.filesharing com.nwd.guidebookskin com.nwd.whole.machine com.sprd.logmanager com.sprd.autoslt com.unisoc.storageclearmanager com.android.dreams.phototable com.android.bookmarkprovider; do
        pm disable-user --user 0 "$pkg" </dev/null >/dev/null 2>&1
    done
    cmd package compile -m speed -f com.nwd.android.phone </dev/null >/dev/null 2>&1
fi
{COMMON_RUNTIME_FIX_SH}
ui_print "- Preserving existing headunit DSP presets & EQ..."

chmod 644 $MODPATH/system/vendor/overlay/*.apk 2>/dev/null

ui_print "***********************************************"
ui_print "*  Unified Mod Ready! Reboot headunit now!    *"
ui_print "***********************************************"
"""
with open(os.path.join(mod_dir, "customize.sh"), "w", encoding="utf-8", newline="\n") as f:
    f.write(mod_customize_sh)

# --- 3. PassatB7_Fix_All_Mod.zip = All-in-one fix module (Phone + DUDU Pure VW restore + 360 AVM RTSP off-thread + ADAS auto-whitelist) ---
sync_common_mods(fix_dir, include_avm=True)
write_magisk_meta(fix_dir)
os.makedirs(os.path.join(fix_dir, "apks"), exist_ok=True)
shutil.copy2(DUDU_PURE_APK, os.path.join(fix_dir, "apks", "DUDU_Launcher.apk"))

with open(os.path.join(fix_dir, "module.prop"), "w", encoding="utf-8", newline="\n") as f:
    f.write(
        "id=PassatB7_Mod_Update\n"
        "name=Passat B7 Unified Fix-All Mod (Phone + DUDU VW + ADAS + 360 AVM)\n"
        f"version={REL_TAG}\n"
        f"versionCode={REL_VERSION_CODE}\n"
        "author=PassatB7_Mod\n"
        "description=Updates com.nwd.android.phone, restores DUDU 1.016020 Pure VW Edition + PiP small-window policy, auto-whitelists ADAS/Traffic DVR recording, and installs off-thread VP1.1.33 360 AVM RTSP bridge.\n"
    )

fix_customize_sh = f"""SKIPUNZIP=0
{INSTALL_HELPER_SH}
ui_print "***********************************************"
ui_print "*  Passat B7 Fix-All Mod ({REL_TAG})          *"
ui_print "*  DUDU PiP + ADAS Auto-Start + 360 AVM Fix   *"
ui_print "***********************************************"

ui_print "- Setting systemless priv-app permissions..."
chmod 755 $MODPATH/system/priv-app $MODPATH/system/priv-app/com.nwd.android.phone
chmod 644 $MODPATH/system/priv-app/com.nwd.android.phone/com.nwd.android.phone.apk
chcon u:object_r:system_file:s0 $MODPATH/system/priv-app/com.nwd.android.phone/com.nwd.android.phone.apk 2>/dev/null
chmod 755 $MODPATH/post-fs-data.sh
if [ -d /data/nwdappconfig/app/.app ]; then
    ui_print "- Syncing NWD /data/nwdappconfig/app/.app/phone-release.apk..."
    cp -f $MODPATH/system/priv-app/com.nwd.android.phone/com.nwd.android.phone.apk /data/nwdappconfig/app/.app/phone-release.apk.tmp 2>/dev/null
    chmod 644 /data/nwdappconfig/app/.app/phone-release.apk.tmp 2>/dev/null
    mv -f /data/nwdappconfig/app/.app/phone-release.apk.tmp /data/nwdappconfig/app/.app/phone-release.apk 2>/dev/null
fi
rm -rf /data/system/package_cache/*/*com.nwd.android.phone* /data/dalvik-cache/*/*com.nwd.android.phone* 2>/dev/null

if $BOOTMODE; then
    ui_print "- Restoring DUDU Launcher 1.016020 Pure VW Edition..."
    am force-stop com.dudu.autoui </dev/null >/dev/null 2>&1
    install_apk_safe "$MODPATH/apks/DUDU_Launcher.apk"
    rm -rf /data/system/package_cache/*/*com.dudu.autoui* /data/dalvik-cache/*/*com.dudu.autoui* 2>/dev/null
    for p in android.permission.ACCESS_FINE_LOCATION android.permission.ACCESS_COARSE_LOCATION android.permission.ACCESS_BACKGROUND_LOCATION android.permission.READ_CONTACTS android.permission.CALL_PHONE; do
        pm grant com.nwd.android.phone "$p" 2>/dev/null
    done
    appops set com.nwd.android.phone SYSTEM_ALERT_WINDOW allow 2>/dev/null
    cmd notification allow_listener com.nwd.android.phone/com.passatb7.headunit.UnifiedNotificationListener 2>/dev/null
else
    touch "$MODPATH/.install_apks_on_boot"
fi

{AVM_INSTALL_SNIPPET}

ui_print "- Restoring NWD OEM Whitelists (with ADAS/DVR auto-start) & CAN rules..."
mkdir -p /data/nwdappconfig/app
cp -f $MODPATH/configs/* /data/nwdappconfig/app/ 2>/dev/null
chmod 777 /data/nwdappconfig/app/* 2>/dev/null
cp -f $MODPATH/configs/* /system/config/app/ 2>/dev/null
chmod 755 /system/config/app/* 2>/dev/null

ui_print "- Installing persistent boot service script..."
mkdir -p /data/adb/service.d
cp -f $MODPATH/scripts/99-headunit-tweaks.sh /data/adb/service.d/99-headunit-tweaks.sh 2>/dev/null
chmod 755 /data/adb/service.d/99-headunit-tweaks.sh 2>/dev/null

if $BOOTMODE; then
    ui_print "- Configuring SystemUI, landscape lock, Hotspot & standby policies..."
    settings put system accelerometer_rotation 0 </dev/null 2>/dev/null
    settings put system user_rotation 1 </dev/null 2>/dev/null
    settings put global enable_freeform_support 1 </dev/null 2>/dev/null
    settings put global force_resizable_activities 1 </dev/null 2>/dev/null
    settings put system nwd_statusbar_voltage_display 1 </dev/null 2>/dev/null
    settings put system hide_sim_options 0 </dev/null 2>/dev/null
    settings put system jump_to_cloud_sim_disabled 0 </dev/null 2>/dev/null
    settings put system only_header_enable 1 </dev/null 2>/dev/null
    settings put secure icon_blacklist "rotate,managed_profile,work" </dev/null 2>/dev/null
    dumpsys deviceidle whitelist +com.nwd.android.phone </dev/null >/dev/null 2>&1
    am set-standby-bucket com.nwd.android.phone active </dev/null >/dev/null 2>&1
    cmd package compile -m speed -f com.nwd.android.phone </dev/null >/dev/null 2>&1
fi
{COMMON_RUNTIME_FIX_SH}
chmod 644 $MODPATH/system/vendor/overlay/*.apk 2>/dev/null

ui_print "***********************************************"
ui_print "*  Fix-All Mod Ready! Reboot headunit now!    *"
ui_print "***********************************************"
"""
with open(os.path.join(fix_dir, "customize.sh"), "w", encoding="utf-8", newline="\n") as f:
    f.write(fix_customize_sh)

for d in (fresh_dir, mod_dir, fix_dir):
    for root, _, files in os.walk(d):
        for fn in files:
            if fn.endswith(".sh"):
                p = os.path.join(root, fn)
                data = open(p, "rb").read().replace(b"\r\n", b"\n")
                open(p, "wb").write(data)


def make_zip(src_dir, out_zip):
    if os.path.exists(out_zip):
        os.remove(out_zip)

    priority_files = [
        "META-INF/com/google/android/updater-script",
        "META-INF/com/google/android/update-binary",
        "module.prop",
        "customize.sh",
        "post-fs-data.sh",
    ]
    dir_entries = set()
    file_entries = []
    for r, dirs, files in os.walk(src_dir):
        for d in sorted(dirs):
            rel_d = os.path.relpath(os.path.join(r, d), src_dir).replace("\\", "/").rstrip("/") + "/"
            dir_entries.add(rel_d)
        for fn in sorted(files):
            full = os.path.join(r, fn)
            rel = os.path.relpath(full, src_dir).replace("\\", "/")
            file_entries.append((rel, full))

    priority_dirs = ["META-INF/", "META-INF/com/", "META-INF/com/google/", "META-INF/com/google/android/"]
    ordered_dirs = [d for d in priority_dirs if d in dir_entries] + sorted(d for d in dir_entries if d not in priority_dirs)
    file_map = dict(file_entries)
    ordered_files = [(p, file_map[p]) for p in priority_files if p in file_map] + sorted(
        (rel, full) for rel, full in file_entries if rel not in priority_files
    )

    with zipfile.ZipFile(out_zip, "w", zipfile.ZIP_DEFLATED) as zout:
        for rel_d in ordered_dirs:
            zi = zipfile.ZipInfo(rel_d, date_time=(2026, 1, 1, 0, 0, 0))
            zi.create_system = 3
            zi.external_attr = (0o040755 << 16) | 0x10
            zout.writestr(zi, b"")
        for rel, full in ordered_files:
            mode = 0o100755 if (rel.endswith(".sh") or rel.endswith("update-binary")) else 0o100644
            zi = zipfile.ZipInfo(rel, date_time=(2026, 1, 1, 0, 0, 0))
            zi.create_system = 3
            zi.compress_type = zipfile.ZIP_DEFLATED
            zi.external_attr = mode << 16
            with open(full, "rb") as fp:
                zout.writestr(zi, fp.read(), compress_type=zipfile.ZIP_DEFLATED)

    with zipfile.ZipFile(out_zip, "r") as ztest:
        bad = ztest.testzip()
        print(f"BUILT {out_zip}: size={os.path.getsize(out_zip)} entries={len(ztest.namelist())} bad_crc={bad}")


make_zip(fresh_dir, FRESH_ZIP)
make_zip(mod_dir, MOD_ZIP)
make_zip(fix_dir, FIX_ALL_ZIP)

hu_apk = os.path.join(MOD_APKS, "phone-release.apk")
ph_apk = os.path.join(MOD_APKS, "PassatB7_Phone_Assistant.apk")
ver_manifest = {
    "releaseTag": REL_TAG,
    "headunit": {
        "versionCode": HU_VER_CODE,
        "versionName": HU_VER_NAME,
        "asset": "phone-release.apk",
        "sha256": file_sha256(hu_apk),
        "size": os.path.getsize(hu_apk),
    },
    "phone": {
        "versionCode": PH_VER_CODE,
        "versionName": PH_VER_NAME,
        "asset": "PassatB7_Phone_Assistant.apk",
        "sha256": file_sha256(ph_apk),
        "size": os.path.getsize(ph_apk),
    },
}
ver_json_path = os.path.join(MOD_APKS, "version.json")
with open(ver_json_path, "w", encoding="utf-8", newline="\n") as vf:
    json.dump(ver_manifest, vf, indent=2)
print(f"WROTE {ver_json_path}: headunit={HU_VER_NAME}({HU_VER_CODE}) phone={PH_VER_NAME}({PH_VER_CODE})")
