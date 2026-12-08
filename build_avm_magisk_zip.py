"""
Packages K4811_APKs_Mod/avm_nowada_K4811_VP1.1.17_RTSP.apk into a standalone
Magisk module ZIP (PassatB7_AVM_VP1.1.17_RTSP_Magisk.zip) that:
  1. Auto-detects the ROM's stock com.ivicar.avm system path (e.g.
     /system/app/avm_nowada_K4811_VP1.1.33/avm_nowada_K4811_VP1.1.33.apk) and
     systemlessly mounts VP1.1.17_RTSP + its arm64 native libs over it.
  2. Clears any stale /data/app/com.ivicar.avm* downgrade/signature-conflict
     copy, package_cache, dalvik-cache, and packages.xml signature lock on boot.
  3. Starts com.ivicar.avm/com.ivicar.core.DaemonService on boot with Doze
     whitelist and required runtime permissions so :8554 RTSP & :8555 HTTP
     are ready for Phone Assistant & k4811_phone_unified.
"""

import os
import shutil
import sys
import tempfile
import zipfile

BASE_DIR = os.path.dirname(os.path.abspath(__file__))
DEFAULT_APK = os.path.join(BASE_DIR, "K4811_APKs_Mod", "avm_nowada_K4811_VP1.1.17_RTSP.apk")
DEFAULT_ZIP = os.path.join(BASE_DIR, "PassatB7_AVM_VP1.1.17_RTSP_Magisk.zip")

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

MODULE_PROP = (
    "id=PassatB7_AVM_RTSP\n"
    "name=Passat B7 360 AVM RTSP + HTTP Bridge (VP1.1.17)\n"
    "version=v1.1.17-rtsp2\n"
    "versionCode=20260811\n"
    "author=PassatB7_Mod\n"
    "description=Systemlessly mounts VP1.1.17_RTSP (com.ivicar.avm, :8554 RTSP + :8555 HTTP + RTSP_CONTROL) over stock system AVM, offloads encoding off render thread, and fixes car color & line persistence.\n"
)

CUSTOMIZE_SH = r"""SKIPUNZIP=0

ui_print "***********************************************"
ui_print "*  Passat B7 360 AVM RTSP + HTTP (VP1.1.17)   *"
ui_print "***********************************************"

if ! ls /data/adb/modules/*lsposed* >/dev/null 2>&1 && ! ls /data/adb/lspd* >/dev/null 2>&1 && ! ls /data/adb/modules/*corepatch* >/dev/null 2>&1; then
    ui_print "! WARNING: LSPosed/CorePatch not detected under /data/adb!"
    ui_print "! com.ivicar.avm uses android.uid.system; ensure CorePatch"
    ui_print "! (System Framework scope + Disable sig check) is active."
fi

# Detect exact stock com.ivicar.avm APK path on /system (e.g. /system/app/avm_nowada_K4811_VP1.1.33/...)
STOCK_APK=""
for p in /system/app/avm_nowada*/*.apk /system/priv-app/avm_nowada*/*.apk /system/app/*avm*/*.apk /system/priv-app/*avm*/*.apk; do
    if [ -f "$p" ]; then
        STOCK_APK="$p"
        break
    fi
done

if [ -z "$STOCK_APK" ] && $BOOTMODE; then
    for p in $(pm path com.ivicar.avm 2>/dev/null | sed 's/^package://'); do
        case "$p" in
            /system/*|/product/*|/vendor/*)
                if [ -f "$p" ]; then
                    STOCK_APK="$p"
                    break
                fi
                ;;
        esac
    done
fi

if [ -z "$STOCK_APK" ]; then
    STOCK_APK="/system/app/avm_nowada_K4811_VP1.1.33/avm_nowada_K4811_VP1.1.33.apk"
    ui_print "- Stock AVM path not found; using default: $STOCK_APK"
else
    ui_print "- Detected stock AVM path: $STOCK_APK"
fi

case "$STOCK_APK" in
    /system/*)
        REL_APK="${STOCK_APK#/}"
        ;;
    /product/*|/vendor/*)
        REL_APK="system/${STOCK_APK#/}"
        ;;
    *)
        REL_APK="system/app/avm_nowada_K4811_VP1.1.33/avm_nowada_K4811_VP1.1.33.apk"
        ;;
esac

DST_APK="$MODPATH/$REL_APK"
DST_DIR="$(dirname "$DST_APK")"
STOCK_DIR="$(dirname "$STOCK_APK")"
mkdir -p "$DST_DIR/lib/arm64"

ui_print "- Staging VP1.1.17_RTSP APK -> /$REL_APK"
cp -f "$MODPATH/payload/avm_rtsp.apk" "$DST_APK"
chmod 755 "$DST_DIR" "$DST_DIR/lib" "$DST_DIR/lib/arm64" 2>/dev/null
chmod 644 "$DST_APK"
chcon u:object_r:system_file:s0 "$DST_APK" 2>/dev/null

# Replace any stock arm64 native libs & oat files so VP1.1.17 Java/JNI match cleanly
if [ -d "$MODPATH/payload/lib/arm64" ]; then
    cp -f "$MODPATH/payload/lib/arm64/"*.so "$DST_DIR/lib/arm64/" 2>/dev/null
    chmod 644 "$DST_DIR/lib/arm64/"*.so 2>/dev/null
    chcon -R u:object_r:system_file:s0 "$DST_DIR/lib" 2>/dev/null
    [ -d "$STOCK_DIR/lib/arm64" ] && touch "$DST_DIR/lib/arm64/.replace"
fi
if [ -d "$STOCK_DIR/oat" ]; then
    mkdir -p "$DST_DIR/oat"
    chmod 755 "$DST_DIR/oat" 2>/dev/null
    touch "$DST_DIR/oat/.replace"
fi

rm -rf "$MODPATH/payload"

ui_print "- Cleaning stale /data/app & package caches for com.ivicar.avm..."
rm -rf /data/app/*com.ivicar.avm* /data/app/*/com.ivicar.avm* 2>/dev/null
rm -rf /data/system/package_cache/*/*com.ivicar.avm* 2>/dev/null
rm -rf /data/dalvik-cache/*/*com.ivicar.avm* 2>/dev/null

chmod 755 "$MODPATH/post-fs-data.sh" "$MODPATH/service.sh" 2>/dev/null

ui_print "***********************************************"
ui_print "*  Installed! Reboot headunit to apply!       *"
ui_print "***********************************************"
"""

POST_FS_DATA_SH = r"""#!/system/bin/sh
MODDIR=${0%/*}

# Always ensure no stale /data/app update collides with the systemless mount
HAD_DATA_APP=0
if ls -d /data/app/*com.ivicar.avm* /data/app/*/com.ivicar.avm* >/dev/null 2>&1; then
    HAD_DATA_APP=1
    rm -rf /data/app/*com.ivicar.avm* /data/app/*/com.ivicar.avm* 2>/dev/null
fi

MARKER="$MODDIR/.avm_sig_reset_v2"
[ -f "$MARKER" ] && exit 0

rm -rf /data/system/package_cache/*/*com.ivicar.avm* 2>/dev/null
rm -rf /data/dalvik-cache/*/*com.ivicar.avm* 2>/dev/null

PKGXML="/data/system/packages.xml"
BB="/data/adb/magisk/busybox"
# Only reset packages.xml if an older/data-app registration exists (not already 20260810 systemless)
NEED_RESET=0
if [ "$HAD_DATA_APP" -eq 1 ]; then
    NEED_RESET=1
elif [ -f "$PKGXML" ] && grep -q 'name="com.ivicar.avm"' "$PKGXML" && ! grep 'name="com.ivicar.avm"' "$PKGXML" | grep -q 'version="20260810"'; then
    NEED_RESET=1
fi

if [ "$NEED_RESET" -eq 1 ] && [ -f "$PKGXML" ] && grep -q 'name="com.ivicar.avm"' "$PKGXML"; then
    cp -f "$PKGXML" "${PKGXML}.avm_bak" 2>/dev/null
    TMPXML="${PKGXML}.tmp_avm"
    if [ -x "$BB" ]; then
        "$BB" awk '
        BEGIN { skip=0 }
        /<package[^>]*name="com\.ivicar\.avm"/ {
            if ($0 ~ /\/>[ \t]*$/) { next }
            skip=1; next
        }
        skip && /<\/package>/ { skip=0; next }
        !skip { print }
        ' "$PKGXML" > "$TMPXML" 2>/dev/null
    else
        awk '
        BEGIN { skip=0 }
        /<package[^>]*name="com\.ivicar\.avm"/ {
            if ($0 ~ /\/>[ \t]*$/) { next }
            skip=1; next
        }
        skip && /<\/package>/ { skip=0; next }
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
touch "$MARKER"
"""

SERVICE_SH = r"""#!/system/bin/sh
while [ "$(getprop sys.boot_completed)" != "1" ]; do
    sleep 3
done
sleep 5

for p in \
    android.permission.CAMERA \
    android.permission.READ_EXTERNAL_STORAGE \
    android.permission.WRITE_EXTERNAL_STORAGE \
    android.permission.ACCESS_FINE_LOCATION \
    android.permission.ACCESS_COARSE_LOCATION \
    android.permission.READ_PHONE_STATE; do
    pm grant com.ivicar.avm "$p" 2>/dev/null
done

appops set com.ivicar.avm SYSTEM_ALERT_WINDOW allow 2>/dev/null
dumpsys deviceidle whitelist +com.ivicar.avm </dev/null >/dev/null 2>&1
am set-standby-bucket com.ivicar.avm active </dev/null >/dev/null 2>&1

# Ensure DaemonService (and LocalRtspBridge :8554 / :8555) is running even before opening 360 UI
am start-foreground-service -n com.ivicar.avm/com.ivicar.core.DaemonService >/dev/null 2>&1
"""


def write_lf(path, text):
    os.makedirs(os.path.dirname(path), exist_ok=True)
    with open(path, "w", encoding="utf-8", newline="\n") as f:
        f.write(text)


def build_magisk_zip(apk_path=DEFAULT_APK, out_zip=DEFAULT_ZIP):
    if not os.path.isfile(apk_path):
        raise FileNotFoundError(f"Patched AVM APK not found: {apk_path}")

    stage = tempfile.mkdtemp(prefix="avm_magisk_stage_")
    try:
        write_lf(os.path.join(stage, "META-INF", "com", "google", "android", "update-binary"), OFFICIAL_UPDATE_BINARY)
        write_lf(os.path.join(stage, "META-INF", "com", "google", "android", "updater-script"), "#MAGISK\n")
        write_lf(os.path.join(stage, "module.prop"), MODULE_PROP)
        write_lf(os.path.join(stage, "customize.sh"), CUSTOMIZE_SH)
        write_lf(os.path.join(stage, "post-fs-data.sh"), POST_FS_DATA_SH)
        write_lf(os.path.join(stage, "service.sh"), SERVICE_SH)

        payload_dir = os.path.join(stage, "payload")
        lib_dir = os.path.join(payload_dir, "lib", "arm64")
        os.makedirs(lib_dir, exist_ok=True)
        shutil.copy2(apk_path, os.path.join(payload_dir, "avm_rtsp.apk"))

        with zipfile.ZipFile(apk_path, "r") as zapk:
            for name in zapk.namelist():
                if name.startswith("lib/arm64-v8a/") and name.endswith(".so"):
                    so_name = os.path.basename(name)
                    with open(os.path.join(lib_dir, so_name), "wb") as out_so:
                        out_so.write(zapk.read(name))

        priority_files = [
            "META-INF/com/google/android/updater-script",
            "META-INF/com/google/android/update-binary",
            "module.prop",
            "customize.sh",
            "post-fs-data.sh",
            "service.sh",
        ]
        dir_entries = set()
        file_entries = []
        for r, dirs, files in os.walk(stage):
            for d in sorted(dirs):
                rel_d = os.path.relpath(os.path.join(r, d), stage).replace("\\", "/").rstrip("/") + "/"
                dir_entries.add(rel_d)
            for fn in sorted(files):
                full = os.path.join(r, fn)
                rel = os.path.relpath(full, stage).replace("\\", "/")
                file_entries.append((rel, full))

        priority_dirs = ["META-INF/", "META-INF/com/", "META-INF/com/google/", "META-INF/com/google/android/"]
        ordered_dirs = [d for d in priority_dirs if d in dir_entries] + sorted(
            d for d in dir_entries if d not in priority_dirs
        )
        file_map = dict(file_entries)
        ordered_files = [(p, file_map[p]) for p in priority_files if p in file_map] + sorted(
            (rel, full) for rel, full in file_entries if rel not in priority_files
        )

        if os.path.exists(out_zip):
            os.remove(out_zip)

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
            if bad is not None:
                raise RuntimeError(f"Corrupt zip entry: {bad}")
    finally:
        shutil.rmtree(stage, ignore_errors=True)


if __name__ == "__main__":
    apk = sys.argv[1] if len(sys.argv) > 1 else DEFAULT_APK
    out = sys.argv[2] if len(sys.argv) > 2 else DEFAULT_ZIP
    build_magisk_zip(apk, out)
