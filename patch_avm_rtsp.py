"""
Patches a stock Nowada K4811 360 AVM APK (e.g. avm_nowada_K4811_VP1.1.17.apk)
with PassatB7 LocalRtspBridge (:8554 RTSP + :8555 HTTP MJPEG/Snap/DVR +
com.passatb7.avm.RTSP_CONTROL broadcast receiver) for Phone Assistant &
k4811_phone_unified integration.

Usage:
  python patch_avm_rtsp.py [input_apk] [output_apk]
Defaults:
  input_apk  = C:\\Users\\silv3\\Downloads\\avm_nowada_K4811_VP1.1.17.apk
  output_apk = <repo>\\K4811_APKs_Mod\\avm_nowada_K4811_VP1.1.17_RTSP.apk
"""

import os
import re
import shutil
import subprocess
import sys
import tempfile
import xml.etree.ElementTree as ET
import zipfile

from build_tools import ANDROID_JAR, BT, KEYS, sdk_tool, strip_unnamed_method_params

BASE_DIR = os.path.dirname(os.path.abspath(__file__))
BRIDGE_DIR = os.path.join(BASE_DIR, "PassatB7Connect", "avm_rtsp_bridge")
DEFAULT_IN = r"C:\Users\silv3\Downloads\avm_nowada_K4811_VP1.1.17.apk"
DEFAULT_OUT = os.path.join(BASE_DIR, "K4811_APKs_Mod", "avm_nowada_K4811_VP1.1.17_RTSP.apk")
MIN_VERSION_CODE = 20260810


def run(cmd):
    print("RUN:", " ".join(cmd))
    r = subprocess.run(cmd, capture_output=True)
    out = r.stdout.decode("utf-8", "replace")
    err = r.stderr.decode("utf-8", "replace")
    if out.strip():
        print(out.strip())
    if err.strip():
        print(err.strip())
    if r.returncode != 0:
        raise SystemExit(r.returncode)


def compile_bridge_dex(work_dir):
    classes_dir = os.path.join(work_dir, "bridge_classes")
    dex_dir = os.path.join(work_dir, "bridge_dex")
    os.makedirs(classes_dir, exist_ok=True)
    os.makedirs(dex_dir, exist_ok=True)

    javas = []
    for root_dir in (os.path.join(BRIDGE_DIR, "src"), os.path.join(BRIDGE_DIR, "stubs")):
        for r, _, fs in os.walk(root_dir):
            for f in sorted(fs):
                if f.endswith(".java"):
                    javas.append(os.path.join(r, f))

    javac_bin = shutil.which("javac") or os.path.join(
        os.environ.get("JAVA_HOME", ""), "bin", "javac" + (".exe" if os.name == "nt" else "")
    )
    run([javac_bin, "-encoding", "UTF-8", "-source", "1.8", "-target", "1.8", "-cp", ANDROID_JAR, "-d", classes_dir] + javas)

    # Package ONLY com/passatb7/avmrtsp/*.class (exclude compile-time stubs)
    bridge_jar = os.path.join(work_dir, "bridge.jar")
    pkg_dir = os.path.join(classes_dir, "com", "passatb7", "avmrtsp")
    with zipfile.ZipFile(bridge_jar, "w", zipfile.ZIP_DEFLATED) as zc:
        for fn in sorted(os.listdir(pkg_dir)):
            if fn.endswith(".class"):
                full = os.path.join(pkg_dir, fn)
                arc = f"com/passatb7/avmrtsp/{fn}"
                zi = zipfile.ZipInfo(arc, date_time=(2026, 1, 1, 0, 0, 0))
                zi.compress_type = zipfile.ZIP_DEFLATED
                with open(full, "rb") as cf:
                    zc.writestr(zi, strip_unnamed_method_params(cf.read()))

    run([sdk_tool(BT, "d8", ".bat"), "--min-api", "26", "--lib", ANDROID_JAR, "--output", dex_dir, bridge_jar])
    return os.path.join(dex_dir, "classes.dex")


def patch_smali_hook(path, marker, anchor, insertion, after=False):
    text = open(path, "r", encoding="utf-8").read()
    if marker in text:
        print(f"Hook already present in {os.path.basename(path)}")
        return
    if anchor not in text:
        raise RuntimeError(f"Anchor not found in {path}:\n{anchor}")
    rep = (anchor + insertion) if after else (insertion + anchor)
    patched = text.replace(anchor, rep, 1)
    with open(path, "w", encoding="utf-8", newline="\n") as f:
        f.write(patched)
    print(f"Patched smali hook in {os.path.basename(path)}")


def patch_manifest(manifest_path):
    ANDROID_NS = "http://schemas.android.com/apk/res/android"
    ET.register_namespace("android", ANDROID_NS)
    tree = ET.parse(manifest_path)
    root = tree.getroot()
    app = root.find("application")
    if app is None:
        raise RuntimeError("Missing <application> in AndroidManifest.xml")

    recv_name = "com.passatb7.avmrtsp.AvmControlReceiver"
    existing = [r for r in app.findall("receiver") if r.get(f"{{{ANDROID_NS}}}name") == recv_name]
    if not existing:
        recv = ET.SubElement(app, "receiver")
        recv.set(f"{{{ANDROID_NS}}}name", recv_name)
        recv.set(f"{{{ANDROID_NS}}}enabled", "true")
        recv.set(f"{{{ANDROID_NS}}}exported", "true")
        flt = ET.SubElement(recv, "intent-filter")
        act = ET.SubElement(flt, "action")
        act.set(f"{{{ANDROID_NS}}}name", "com.passatb7.avm.RTSP_CONTROL")
        tree.write(manifest_path, encoding="utf-8", xml_declaration=True)
        print("Added AvmControlReceiver to AndroidManifest.xml")
    else:
        print("AvmControlReceiver already in AndroidManifest.xml")


def bump_apktool_version_code(apktool_yml_path, min_code=MIN_VERSION_CODE):
    text = open(apktool_yml_path, "r", encoding="utf-8").read()
    m = re.search(r"^(\s*versionCode:\s*)(\d+)\s*$", text, re.MULTILINE)
    if not m:
        raise RuntimeError(f"versionCode not found in {apktool_yml_path}")
    cur = int(m.group(2))
    if cur < min_code:
        text = text[: m.start(2)] + str(min_code) + text[m.end(2) :]
        with open(apktool_yml_path, "w", encoding="utf-8", newline="\n") as f:
            f.write(text)
        print(f"Bumped versionCode {cur} -> {min_code} (prevents reboot downgrade deletion vs stock VP1.1.33 20260805)")
    else:
        print(f"Keeping versionCode {cur} (>= {min_code})")


def patch_settings_persistence(dec_dir):
    # 1. Fix OEM bug in CarSetting.setCarLineP(I)V (VP1.1.17): wrote to AVM_CAR_COLOR instead of CURR_TRACKTYPE
    try:
        car_setting = find_smali_file(dec_dir, os.path.join("com", "ivicar", "modules", "setting", "CarTypeSetting", "CarSetting.smali"))
        cs_text = open(car_setting, "r", encoding="utf-8").read()
        m = re.search(r"(\.method public setCarLineP\(I\)V[\s\S]*?\n\.end method)", cs_text)
        if m:
            method_body = m.group(1)
            if '"AVM_CAR_COLOR"' in method_body:
                fixed_body = method_body.replace('"AVM_CAR_COLOR"', '"CURR_TRACKTYPE"', 1)
                cs_text = cs_text[: m.start(1)] + fixed_body + cs_text[m.end(1) :]
                with open(car_setting, "w", encoding="utf-8", newline="\n") as f:
                    f.write(cs_text)
                print("Fixed CarSetting.setCarLineP -> CURR_TRACKTYPE")
        else:
            print("CarSetting.setCarLineP not present (VP1.1.33+ already uses setCarTraceType)")
    except FileNotFoundError:
        print("CarSetting.smali not found; skipping setCarLineP fix")

    # 2. Mirror car color, RGB picker, line/track type & model keys into Settings.System via SPUtils$1 (VP1.1.17)
    try:
        sp_map = find_smali_file(dec_dir, os.path.join("com", "ivicar", "modules", "setting", "settingUtils", "SPUtils$1.smali"))
        map_text = open(sp_map, "r", encoding="utf-8").read()
        if '"key_new_avm_car_color"' not in map_text:
            extra_pairs = [
                ("AVM_CAR_COLOR", "key_new_avm_car_color"),
                ("AVM_CAR_COLOR_RGB", "key_new_avm_car_color_rgb"),
                ("AVM_CAR_COLOR_LEFTX", "key_new_avm_car_color_leftx"),
                ("AVM_CAR_COLOR_LEFTY", "key_new_avm_car_color_lefty"),
                ("AVM_CAR_COLOR_RIGHTX", "key_new_avm_car_color_rightx"),
                ("AVM_CAR_COLOR_RIGHTY", "key_new_avm_car_color_righty"),
                ("CURR_TRACKTYPE", "key_new_avm_curr_tracktype"),
                ("CURR_CARMODEL", "key_new_avm_curr_carmodel"),
                ("AVM_CAR_MODE", "key_new_avm_car_mode"),
                ("AVM_WIDTH_LIMIT_MODE", "key_new_avm_width_limit_mode"),
                ("AVM_DELAY_OPEN_CAMERA_WHEN_ACC_ON", "key_new_avm_delay_open_cam"),
                ("DEFAULT_PATTERN", "key_new_avm_default_pattern"),
                ("CUR_D2_D3", "key_new_avm_cur_d2_d3"),
            ]
            ins = "".join(
                f'    const-string v0, "{k}"\n\n'
                f'    const-string v1, "{v}"\n\n'
                f'    invoke-virtual {{p0, v0, v1}}, Lcom/ivicar/modules/setting/settingUtils/SPUtils$1;->put(Ljava/lang/Object;Ljava/lang/Object;)Ljava/lang/Object;\n\n'
                for k, v in extra_pairs
            )
            anchor = "    return-void\n.end method"
            if anchor in map_text:
                map_text = map_text.replace(anchor, ins + anchor, 1)
                with open(sp_map, "w", encoding="utf-8", newline="\n") as f:
                    f.write(map_text)
                print("Added color/line/model Settings.System persistence keys to SPUtils$1")
    except FileNotFoundError:
        print("SPUtils$1.smali not present (VP1.1.33+); skipping SPUtils$1 map patch")

    # 3. Use synchronous commit() instead of async apply() in SPUtils.putSharedPrefsValue
    sp_utils = find_smali_file(dec_dir, os.path.join("com", "ivicar", "modules", "setting", "settingUtils", "SPUtils.smali"))
    sp_text = open(sp_utils, "r", encoding="utf-8").read()
    m_sp = re.search(r"(\.method private putSharedPrefsValue\(Ljava/lang/String;Ljava/lang/Object;\)V[\s\S]*?\n\.end method)", sp_text)
    if not m_sp:
        raise RuntimeError(f"putSharedPrefsValue not found in {sp_utils}")
    sp_body = m_sp.group(1)
    apply_call = "invoke-interface {v0}, Landroid/content/SharedPreferences$Editor;->apply()V"
    commit_call = "invoke-interface {v0}, Landroid/content/SharedPreferences$Editor;->commit()Z"
    if apply_call in sp_body:
        sp_text = sp_text[: m_sp.start(1)] + sp_body.replace(apply_call, commit_call, 1) + sp_text[m_sp.end(1) :]
        with open(sp_utils, "w", encoding="utf-8", newline="\n") as f:
            f.write(sp_text)
        print("Switched SPUtils.putSharedPrefsValue from apply() to synchronous commit()")


def find_smali_file(dec_dir, rel_suffix):
    for entry in sorted(os.listdir(dec_dir)):
        if entry.startswith("smali"):
            cand = os.path.join(dec_dir, entry, rel_suffix)
            if os.path.isfile(cand):
                return cand
    raise FileNotFoundError(f"Could not locate {rel_suffix} in {dec_dir}")


def next_classes_dex_name(dec_dir):
    max_idx = 1
    for entry in os.listdir(dec_dir):
        if entry == "smali":
            max_idx = max(max_idx, 1)
        elif entry.startswith("smali_classes"):
            try:
                max_idx = max(max_idx, int(entry.replace("smali_classes", "")))
            except ValueError:
                pass
    return f"classes{max_idx + 1}.dex"


def main():
    in_apk = sys.argv[1] if len(sys.argv) > 1 else DEFAULT_IN
    out_apk = sys.argv[2] if len(sys.argv) > 2 else DEFAULT_OUT
    if not os.path.isfile(in_apk):
        raise SystemExit(f"Input APK not found: {in_apk}")

    apktool_bin = shutil.which("apktool.cmd") or shutil.which("apktool")
    if not apktool_bin:
        raise SystemExit("apktool not found in PATH")

    work_dir = tempfile.mkdtemp(prefix="avm_rtsp_build_")
    print("Work dir:", work_dir)
    try:
        bridge_dex = compile_bridge_dex(work_dir)
        dec_dir = os.path.join(work_dir, "decoded")

        # Decompile WITHOUT baksmaling all 32 dexes (--no-src would skip all smali, so use normal decode
        # only for manifest + target smali, OR full decode via apktool d -f):
        run([apktool_bin, "d", "-f", in_apk, "-o", dec_dir])

        # 1. Hook CameraApplication.onCreate -> LocalRtspBridge.init(this)
        cam_app = find_smali_file(dec_dir, os.path.join("com", "ivicar", "app", "CameraApplication.smali"))
        patch_smali_hook(
            cam_app,
            "Lcom/passatb7/avmrtsp/LocalRtspBridge;->init(",
            "    invoke-static {}, Lcom/ivicar/common/third/amap/AMapManager;->getInstance()Lcom/ivicar/common/third/amap/AMapManager;",
            "    invoke-static {p0}, Lcom/passatb7/avmrtsp/LocalRtspBridge;->init(Landroid/content/Context;)V\n\n",
        )

        # 2. Hook GridCameraImageReader$OnPreviewFrame.onImageAvailable -> LocalRtspBridge.onCameraImage(image)
        on_frame = find_smali_file(
            dec_dir, os.path.join("com", "ivicar", "common", "camera", "GridCameraImageReader$OnPreviewFrame.smali")
        )
        patch_smali_hook(
            on_frame,
            "Lcom/passatb7/avmrtsp/LocalRtspBridge;->onCameraImage(",
            "    invoke-direct {p0, v0}, Lcom/ivicar/common/camera/GridCameraImageReader$OnPreviewFrame;->YUV_420_888(Landroid/media/Image;)V\n",
            "\n    invoke-static {v0}, Lcom/passatb7/avmrtsp/LocalRtspBridge;->onCameraImage(Landroid/media/Image;)V\n",
            after=True,
        )

        # 3. Register static BroadcastReceiver for com.passatb7.avm.RTSP_CONTROL
        patch_manifest(os.path.join(dec_dir, "AndroidManifest.xml"))

        # 3b. Bump versionCode > stock VP1.1.33 (20260805) so Android doesn't reject/delete as downgrade on reboot
        bump_apktool_version_code(os.path.join(dec_dir, "apktool.yml"))

        # 3c. Fix CarSetting.setCarLineP key bug + persist color/line/model settings synchronously across reboots
        patch_settings_persistence(dec_dir)

        # 4. Rebuild APK with apktool
        unsigned_apk = os.path.join(work_dir, "unsigned.apk")
        run([apktool_bin, "b", dec_dir, "-o", unsigned_apk])

        # 5. Inject compiled classes33.dex (stored uncompressed per Android Q+ / doNotCompress dex rule)
        dex_name = next_classes_dex_name(dec_dir)
        patched_zip = os.path.join(work_dir, "with_bridge_dex.apk")
        with zipfile.ZipFile(unsigned_apk, "r") as zin, zipfile.ZipFile(patched_zip, "w") as zout:
            for item in zin.infolist():
                if item.filename == dex_name:
                    continue
                data = zin.read(item.filename)
                zi = zipfile.ZipInfo(item.filename, date_time=(2026, 1, 1, 0, 0, 0))
                zi.compress_type = item.compress_type
                zi.external_attr = item.external_attr
                zout.writestr(zi, data, compress_type=item.compress_type)
            zi_dex = zipfile.ZipInfo(dex_name, date_time=(2026, 1, 1, 0, 0, 0))
            zi_dex.compress_type = zipfile.ZIP_STORED
            with open(bridge_dex, "rb") as df:
                zout.writestr(zi_dex, df.read(), compress_type=zipfile.ZIP_STORED)
        print(f"Injected {dex_name} ({os.path.getsize(bridge_dex)} bytes)")

        # 6. Zipalign & Sign with testkey (v1+v2+v3)
        aligned_apk = os.path.join(work_dir, "aligned.apk")
        run([sdk_tool(BT, "zipalign"), "-f", "-p", "4", patched_zip, aligned_apk])

        os.makedirs(os.path.dirname(os.path.abspath(out_apk)), exist_ok=True)
        run(
            [
                sdk_tool(BT, "apksigner", ".bat"),
                "sign",
                "--min-sdk-version",
                "21",
                "--v1-signing-enabled",
                "true",
                "--v2-signing-enabled",
                "true",
                "--v3-signing-enabled",
                "true",
                "--key",
                os.path.join(KEYS, "testkey.pk8"),
                "--cert",
                os.path.join(KEYS, "testkey.x509.pem"),
                "--out",
                out_apk,
                aligned_apk,
            ]
        )
        run([sdk_tool(BT, "apksigner", ".bat"), "verify", "--verbose", "--min-sdk-version", "21", out_apk])
        idsig = out_apk + ".idsig"
        if os.path.exists(idsig):
            os.remove(idsig)
        print("SUCCESS:", out_apk, "size:", os.path.getsize(out_apk))
    finally:
        shutil.rmtree(work_dir, ignore_errors=True)


if __name__ == "__main__":
    main()
