import hashlib
import json
import os
import shutil
import tempfile
import xml.etree.ElementTree as ET
import zipfile

BASE_DIR = os.path.dirname(os.path.abspath(__file__))
WORKSPACE = BASE_DIR if os.path.exists(os.path.join(BASE_DIR, "OneKeyInstall")) else r"C:\Users\silv3\Downloads\PassatB7"
STAGE_BASE = os.path.join(tempfile.gettempdir(), "passatb7_split_stage")
V3_ZIP = os.path.join(WORKSPACE, "PassatB7_Full_Restore_Module_v3.zip")
ONEKEY = os.path.join(WORKSPACE, "OneKeyInstall")
MOD_APKS = os.path.join(WORKSPACE, "K4811_APKs_Mod")

FRESH_ZIP = os.path.join(WORKSPACE, "PassatB7_1_Fresh_Install.zip")
MOD_ZIP = os.path.join(WORKSPACE, "PassatB7_2_Mod_Update.zip")

if os.path.exists(STAGE_BASE):
    shutil.rmtree(STAGE_BASE)

fresh_dir = os.path.join(STAGE_BASE, "fresh")
mod_dir = os.path.join(STAGE_BASE, "mod")
os.makedirs(fresh_dir)
os.makedirs(mod_dir)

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
"""

AVM_INSTALL_SNIPPET = """
if ls /data/adb/modules/*lsposed* >/dev/null 2>&1 || ls /data/adb/lspd* >/dev/null 2>&1 || ls /data/adb/modules/*corepatch* >/dev/null 2>&1 || [ -f /data/adb/enable_avm_rtsp ]; then
    ui_print "- CorePatch/LSPosed detected: enabling 360 AVM RTSP (:8554 / :8555)..."
    mkdir -p $MODPATH/system/app/avm_nowada_K4811_VP1.1.33
    cp -f $MODPATH/avm_mod/avm_nowada_K4811_VP1.1.33_RTSP.apk $MODPATH/system/app/avm_nowada_K4811_VP1.1.33/avm_nowada_K4811_VP1.1.33.apk
    chmod 644 $MODPATH/system/app/avm_nowada_K4811_VP1.1.33/avm_nowada_K4811_VP1.1.33.apk
    if $BOOTMODE; then
        dumpsys deviceidle whitelist +com.ivicar.avm </dev/null >/dev/null 2>&1
        am set-standby-bucket com.ivicar.avm active </dev/null >/dev/null 2>&1
    fi
else
    ui_print "- Note: Enable CorePatch (LSPosed) & touch /data/adb/enable_avm_rtsp to activate 360 RTSP (:8554)."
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
        run_pm_timeout 20 "$PM_OUT" "$APK" cmd package install -r -g -S "$SIZE"
        OUT=$(tr '\r\n' ' ' < "$PM_OUT" 2>/dev/null)
        case "$OUT" in
            *Success*) ui_print "     OK ($NAME)"; return 0 ;;
        esac
        run_pm_timeout 20 "$PM_OUT" "$APK" pm install -r -g -S "$SIZE"
        OUT=$(tr '\r\n' ' ' < "$PM_OUT" 2>/dev/null)
        case "$OUT" in
            *Success*) ui_print "     OK ($NAME)"; return 0 ;;
        esac
    else
        run_pm_timeout 20 "$PM_OUT" "" pm install -r -g "$APK"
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

def sync_common_mods(dst_dir, include_dudu_vivi_configs=False):
    # Systemlessly replace OEM /system/priv-app/com.nwd.android.phone with our unified app
    priv_dir = os.path.join(dst_dir, "system", "priv-app", "com.nwd.android.phone")
    os.makedirs(priv_dir, exist_ok=True)
    hu_src = os.path.join(MOD_APKS, "phone-release.apk")
    if not os.path.exists(hu_src):
        hu_src = os.path.join(ONEKEY, "apks", "phone-release.apk")
    shutil.copy2(hu_src, os.path.join(priv_dir, "com.nwd.android.phone.apk"))

    os.makedirs(os.path.join(dst_dir, "phone_companion"), exist_ok=True)
    ph_src = os.path.join(MOD_APKS, "PassatB7_Phone_Assistant.apk")
    if not os.path.exists(ph_src):
        ph_src = os.path.join(ONEKEY, "phone_companion", "PassatB7_Phone_Assistant.apk")
    shutil.copy2(ph_src, os.path.join(dst_dir, "phone_companion", "PassatB7_Phone_Assistant.apk"))

    os.makedirs(os.path.join(dst_dir, "avm_mod"), exist_ok=True)
    shutil.copy2(
        os.path.join(MOD_APKS, "avm_nowada_K4811_VP1.1.33_RTSP.apk"),
        os.path.join(dst_dir, "avm_mod", "avm_nowada_K4811_VP1.1.33_RTSP.apk"),
    )

    ov_mount = os.path.join(dst_dir, "system", "vendor", "overlay")
    os.makedirs(ov_mount, exist_ok=True)
    shutil.copy2(
        os.path.join(ONEKEY, "overlays", "PassatB7_SystemUIPlugin_Overlay.apk"),
        os.path.join(ov_mount, "PassatB7_SystemUIPlugin_Overlay.apk"),
    )

    for sub in ("dsp", "configs"):
        target = os.path.join(dst_dir, sub)
        if os.path.exists(target):
            shutil.rmtree(target)
        shutil.copytree(os.path.join(ONEKEY, sub), target)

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


HU_VER_CODE, HU_VER_NAME = read_manifest_version(os.path.join(WORKSPACE, "k4811_phone_unified", "AndroidManifest.xml"))
PH_VER_CODE, PH_VER_NAME = read_manifest_version(os.path.join(WORKSPACE, "callersync_app", "AndroidManifest.xml"))
REL_VERSION_NAME = HU_VER_NAME
REL_VERSION_CODE = HU_VER_CODE
REL_TAG = f"v{REL_VERSION_NAME}"


# --- 1. PassatB7_1_Fresh_Install.zip = COMPLETE ALL-IN-ONE ---
with zipfile.ZipFile(V3_ZIP, "r") as zin:
    zin.extractall(fresh_dir)

for legacy_apk in ("PassatB7BtPhone.apk", "PassatB7MfdBridge.apk"):
    p = os.path.join(fresh_dir, "apks", legacy_apk)
    if os.path.exists(p):
        os.remove(p)

sync_common_mods(fresh_dir, include_dudu_vivi_configs=True)
write_magisk_meta(fresh_dir)

with open(os.path.join(fresh_dir, "module.prop"), "w", encoding="utf-8", newline="\n") as f:
    f.write(
        "id=PassatB7_Fresh_Install\n"
        "name=Passat B7 Fresh Install (Complete All-in-One)\n"
        f"version={REL_TAG}\n"
        f"versionCode={REL_VERSION_CODE}\n"
        "author=PassatB7_Mod\n"
        "description=Complete restore + unified systemless BT Phone & Assistant (com.nwd.android.phone), DUDU Launcher, ViVi Music, Radarbot, ViPER4Android FX, SystemUI Dark Glass + Hotspot, 360 RTSP opt-in & DSP.\n"
    )

fresh_cust_path = os.path.join(fresh_dir, "customize.sh")
fresh_cust = open(fresh_cust_path, "r", encoding="utf-8").read()
if "run_pm_timeout()" not in fresh_cust:
    fresh_cust = fresh_cust.replace("SKIPUNZIP=0", "SKIPUNZIP=0\n" + INSTALL_HELPER_SH, 1)
fresh_cust = fresh_cust.replace(
    'for apk in $MODPATH/apks/*.apk; do\n    [ -f "$apk" ] && pm install -r -d -g "$apk" >/dev/null 2>&1\ndone',
    'for apk in $MODPATH/apks/*.apk; do\n    install_apk_safe "$apk"\ndone',
)
fresh_cust = fresh_cust.replace("settings put system hide_sim_options 1", "settings put system hide_sim_options 0")
fresh_cust = fresh_cust.replace("settings put system jump_to_cloud_sim_disabled 1", "settings put system jump_to_cloud_sim_disabled 0")
fresh_cust = fresh_cust.replace(
    'ui_print "- Installing Passat B7 MFD Bridge..."\npm install -r -d -g "$MODPATH/apks/PassatB7MfdBridge.apk" >/dev/null 2>&1\ncmd notification allow_listener com.passatb7.mfdbridge/com.passatb7.mfdbridge.BridgeNotificationService 2>/dev/null\ndumpsys deviceidle whitelist +com.passatb7.mfdbridge 2>/dev/null\nam set-standby-bucket com.passatb7.mfdbridge active 2>/dev/null',
    'ui_print "- Unified Passat B7 BT Phone + Assistant mounted at /system/priv-app/com.nwd.android.phone"\n'
    'chmod 644 $MODPATH/system/priv-app/com.nwd.android.phone/*.apk 2>/dev/null\n'
    'if [ -d /data/nwdappconfig/app/.app ]; then cp -f $MODPATH/system/priv-app/com.nwd.android.phone/com.nwd.android.phone.apk /data/nwdappconfig/app/.app/phone-release.apk.tmp 2>/dev/null && chmod 777 /data/nwdappconfig/app/.app/phone-release.apk.tmp 2>/dev/null && mv -f /data/nwdappconfig/app/.app/phone-release.apk.tmp /data/nwdappconfig/app/.app/phone-release.apk 2>/dev/null; fi\n'
    'rm -rf /data/system/package_cache/*/*com.nwd.android.phone* /data/dalvik-cache/*/*com.nwd.android.phone* 2>/dev/null\n'
    + AVM_INSTALL_SNIPPET
)
with open(fresh_cust_path, "w", encoding="utf-8", newline="\n") as f:
    f.write(fresh_cust)

# --- 2. PassatB7_2_Mod_Update.zip = Unified BT Phone + Assistant Mod ONLY (no DUDU/ViVi/Radarbot/V4A) ---
sync_common_mods(mod_dir, include_dudu_vivi_configs=False)
write_magisk_meta(mod_dir)

with open(os.path.join(mod_dir, "module.prop"), "w", encoding="utf-8", newline="\n") as f:
    f.write(
        "id=PassatB7_Mod_Update\n"
        "name=Passat B7 Unified Phone & Assistant Mod\n"
        f"version={REL_TAG}\n"
        f"versionCode={REL_VERSION_CODE}\n"
        "author=PassatB7_Mod\n"
        "description=Replaces OEM BT Phone with unified persistent Passat B7 Phone & Assistant (Offline Trips/Logs, 2.0 TDI 130kW DQ250, Garage, Notification Bubbles, BT SPP RPC), SystemUI Dark Glass + Hotspot & DSP.\n"
    )

mod_tweak_sh = """#!/system/bin/sh
while [ "$(getprop sys.boot_completed)" != "1" ]; do
    sleep 3
done
sleep 3

echo 20 > /proc/sys/vm/swappiness 2>/dev/null
echo 60 > /proc/sys/vm/vfs_cache_pressure 2>/dev/null

settings put system accelerometer_rotation 0
settings put system user_rotation 1
settings put global enable_freeform_support 1
settings put global force_resizable_activities 1
settings put system nwd_statusbar_voltage_display 1
settings put system hide_sim_options 0
settings put system jump_to_cloud_sim_disabled 0
settings put system only_header_enable 1
settings put secure icon_blacklist "rotate,managed_profile,work"

cmd overlay enable --user 0 com.passatb7.systemui.plugin.overlay 2>/dev/null

# Ensure unified com.nwd.android.phone has all required permissions & stays permanently alive
for p in android.permission.ACCESS_FINE_LOCATION android.permission.ACCESS_COARSE_LOCATION android.permission.ACCESS_BACKGROUND_LOCATION android.permission.READ_CONTACTS android.permission.CALL_PHONE; do
    pm grant com.nwd.android.phone "$p" 2>/dev/null
done
appops set com.nwd.android.phone SYSTEM_ALERT_WINDOW allow 2>/dev/null
cmd notification allow_listener com.nwd.android.phone/com.passatb7.headunit.UnifiedNotificationListener 2>/dev/null

for pkg in com.nwd.android.phone com.ivicar.avm; do
    am set-standby-bucket "$pkg" active 2>/dev/null
    dumpsys deviceidle whitelist +"$pkg" 2>/dev/null
done

for bgpkg in com.google.android.youtube com.google.android.googlequicksearchbox; do
    appops set "$bgpkg" RUN_IN_BACKGROUND ignore 2>/dev/null
    appops set "$bgpkg" RUN_ANY_IN_BACKGROUND ignore 2>/dev/null
done

setprop sys.whitelist.enable false
am start-foreground-service -n com.nwd.android.phone/com.passatb7.headunit.HeadunitMasterService 2>/dev/null

setprop service.adb.tcp.port 5555
setprop persist.adb.tcp.port 5555
stop adbd
sleep 1
start adbd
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
"""
with open(os.path.join(mod_dir, "scripts", "99-headunit-tweaks.sh"), "w", encoding="utf-8", newline="\n") as f:
    f.write(mod_tweak_sh)

mod_customize_sh = f"""SKIPUNZIP=0
{INSTALL_HELPER_SH}
ui_print "***********************************************"
ui_print "*  Passat B7 Unified BT Phone & Assistant     *"
ui_print "*  (Replaces OEM Dialer: com.nwd.android.phone)*"
ui_print "***********************************************"

ui_print "- Setting systemless priv-app permissions..."
chmod 755 $MODPATH/system/priv-app $MODPATH/system/priv-app/com.nwd.android.phone
chmod 644 $MODPATH/system/priv-app/com.nwd.android.phone/com.nwd.android.phone.apk
chmod 755 $MODPATH/post-fs-data.sh
if [ -d /data/nwdappconfig/app/.app ]; then
    ui_print "- Syncing NWD /data/nwdappconfig/app/.app/phone-release.apk..."
    cp -f $MODPATH/system/priv-app/com.nwd.android.phone/com.nwd.android.phone.apk /data/nwdappconfig/app/.app/phone-release.apk.tmp 2>/dev/null
    chmod 777 /data/nwdappconfig/app/.app/phone-release.apk.tmp 2>/dev/null
    mv -f /data/nwdappconfig/app/.app/phone-release.apk.tmp /data/nwdappconfig/app/.app/phone-release.apk 2>/dev/null
fi
rm -rf /data/system/package_cache/*/*com.nwd.android.phone* /data/dalvik-cache/*/*com.nwd.android.phone* 2>/dev/null

if $BOOTMODE; then
    ui_print "- Removing legacy standalone PassatB7 APKs if present..."
    run_pm_timeout 8 "$TMPDIR/pm_rm1.out" "" pm uninstall com.passatb7.btphone
    run_pm_timeout 8 "$TMPDIR/pm_rm2.out" "" pm uninstall com.passatb7.mfdbridge
fi

{AVM_INSTALL_SNIPPET}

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

ui_print "- Applying Passat B7 DSP 32-band EQ presets & Time Alignment..."
mkdir -p /data/nwdappconfig/app/eq3
cp -rf $MODPATH/dsp/eq3/* /data/nwdappconfig/app/eq3/ 2>/dev/null
cp -f $MODPATH/dsp/DspDefault.ini /data/nwdappconfig/app/DspDefault.ini 2>/dev/null
chmod 777 /data/nwdappconfig/app/eq3 /data/nwdappconfig/app/eq3/* /data/nwdappconfig/app/DspDefault.ini 2>/dev/null
$BOOTMODE && am force-stop com.nwd.audioset </dev/null 2>/dev/null
mkdir -p /data/data/com.nwd.audioset/shared_prefs
cp -f $MODPATH/dsp/DspData.xml /data/data/com.nwd.audioset/shared_prefs/DspData.xml 2>/dev/null
chmod 660 /data/data/com.nwd.audioset/shared_prefs/DspData.xml 2>/dev/null

chmod 644 $MODPATH/system/vendor/overlay/*.apk 2>/dev/null

ui_print "***********************************************"
ui_print "*  Unified Mod Ready! Reboot headunit now!    *"
ui_print "***********************************************"
"""
with open(os.path.join(mod_dir, "customize.sh"), "w", encoding="utf-8", newline="\n") as f:
    f.write(mod_customize_sh)

for d in (fresh_dir, mod_dir):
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
