import os
import shutil
import struct
import subprocess
import sys
import time
import xml.etree.ElementTree as ET
import zipfile

BASE_DIR = os.path.dirname(os.path.abspath(__file__))


def find_sdk():
    candidates = [
        os.environ.get("ANDROID_HOME"),
        os.environ.get("ANDROID_SDK_ROOT"),
        os.path.join(os.environ.get("LOCALAPPDATA", ""), "Android", "Sdk") if os.environ.get("LOCALAPPDATA") else None,
        os.path.expanduser("~/Android/Sdk"),
        os.path.expanduser("~/Library/Android/sdk"),
        r"C:\Developer\sdk",
    ]
    for path in candidates:
        if path and os.path.isdir(path):
            return path
    raise SystemExit("Android SDK not found. Set ANDROID_HOME or ANDROID_SDK_ROOT.")


def find_build_tools(sdk):
    bt_root = os.path.join(sdk, "build-tools")
    preferred = os.path.join(bt_root, "34.0.0")
    if os.path.isdir(preferred):
        return preferred
    if os.path.isdir(bt_root):
        versions = sorted(d for d in os.listdir(bt_root) if os.path.isdir(os.path.join(bt_root, d)))
        if versions:
            return os.path.join(bt_root, versions[-1])
    raise SystemExit(f"No Android build-tools found under {bt_root}")


def find_android_jar(sdk):
    preferred = os.path.join(sdk, "platforms", "android-34", "android.jar")
    if os.path.isfile(preferred):
        return preferred
    platforms_dir = os.path.join(sdk, "platforms")
    if os.path.isdir(platforms_dir):
        for name in sorted(os.listdir(platforms_dir), reverse=True):
            jar = os.path.join(platforms_dir, name, "android.jar")
            if os.path.isfile(jar):
                return jar
    raise SystemExit(f"No android.jar found under {platforms_dir}")


def sdk_tool(bt_dir, name, win_ext=".exe"):
    ext = win_ext if os.name == "nt" else ""
    return os.path.join(bt_dir, name + ext)


SDK = find_sdk()
BT = find_build_tools(SDK)
ANDROID_JAR = find_android_jar(SDK)
KEYS = os.path.join(BASE_DIR, "keys")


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


def strip_unnamed_method_params(data):
    """Strip MethodParameters attributes (JDK 21 emits <no name> entries that crash R8 8.2 d8)."""
    if len(data) < 10 or data[:4] != b"\xca\xfe\xba\xbe":
        return data
    pos = 8
    cp_count = struct.unpack_from(">H", data, pos)[0]
    pos += 2
    cp = [None]
    i = 1
    while i < cp_count:
        tag = data[pos]
        pos += 1
        if tag == 1:
            ln = struct.unpack_from(">H", data, pos)[0]
            pos += 2
            s = data[pos : pos + ln].decode("utf-8", "replace")
            pos += ln
            cp.append((tag, s))
        elif tag in (3, 4):
            pos += 4
            cp.append((tag, None))
        elif tag in (5, 6):
            pos += 8
            cp.append((tag, None))
            cp.append(None)
            i += 1
        elif tag in (7, 8, 16, 19, 20):
            pos += 2
            cp.append((tag, None))
        elif tag in (9, 10, 11, 12, 17, 18):
            pos += 4
            cp.append((tag, None))
        elif tag == 15:
            pos += 3
            cp.append((tag, None))
        else:
            return data
        i += 1
    pos += 6  # access_flags, this_class, super_class
    if_cnt = struct.unpack_from(">H", data, pos)[0]
    pos += 2 + if_cnt * 2
    field_cnt = struct.unpack_from(">H", data, pos)[0]
    pos += 2
    for _ in range(field_cnt):
        pos += 6
        ac = struct.unpack_from(">H", data, pos)[0]
        pos += 2
        for _ in range(ac):
            al = struct.unpack_from(">I", data, pos + 2)[0]
            pos += 6 + al
    mc = struct.unpack_from(">H", data, pos)[0]
    pos += 2
    out = bytearray(data[:pos])
    changed = False
    for _ in range(mc):
        hdr = data[pos : pos + 6]
        pos += 6
        ac = struct.unpack_from(">H", data, pos)[0]
        pos += 2
        kept = []
        for _ in range(ac):
            ni = struct.unpack_from(">H", data, pos)[0]
            al = struct.unpack_from(">I", data, pos + 2)[0]
            chunk = data[pos : pos + 6 + al]
            pos += 6 + al
            if 0 < ni < len(cp) and cp[ni] and cp[ni][0] == 1 and cp[ni][1] == "MethodParameters":
                changed = True
                continue
            kept.append(chunk)
        out += hdr + struct.pack(">H", len(kept)) + b"".join(kept)
    if not changed:
        return data
    out += data[pos:]
    return bytes(out)


def build_apk(proj_dir, out_apk, has_code=True):
    build = os.path.join(proj_dir, "build")
    if os.path.exists(build):
        shutil.rmtree(build)
    os.makedirs(build)

    res_dir = os.path.join(proj_dir, "res")
    assets_dir = os.path.join(proj_dir, "assets")
    manifest = os.path.join(proj_dir, "AndroidManifest.xml")
    base_apk = os.path.join(build, "base.apk")

    link_inputs = []
    if os.path.exists(res_dir):
        res_zip = os.path.join(build, "res.zip")
        run([sdk_tool(BT, "aapt2"), "compile", "--dir", res_dir, "-o", res_zip])
        link_inputs.append(res_zip)

    link_cmd = [
        sdk_tool(BT, "aapt2"),
        "link",
        "-o",
        base_apk,
        "-I",
        ANDROID_JAR,
        "--manifest",
        manifest,
        "--auto-add-overlay",
    ]
    if os.path.exists(assets_dir):
        link_cmd.extend(["-A", assets_dir])
    if has_code:
        gen_dir = os.path.join(build, "gen")
        os.makedirs(gen_dir)
        link_cmd.extend(["--java", gen_dir])
    link_cmd.extend(link_inputs)
    run(link_cmd)

    if has_code:
        stamp_dir = os.path.join(build, "gen", "com", "passatb7")
        os.makedirs(stamp_dir, exist_ok=True)
        now_ms = int(time.time() * 1000)
        now_str = time.strftime("%Y-%m-%d %H:%M UTC", time.gmtime(now_ms / 1000))
        android_ns = "{http://schemas.android.com/apk/res/android}"
        m_root = ET.parse(manifest).getroot()
        ver_code = int(m_root.attrib.get(android_ns + "versionCode", "1"))
        ver_name = m_root.attrib.get(android_ns + "versionName", "1.0.0")
        with open(os.path.join(stamp_dir, "BuildStamp.java"), "w", encoding="utf-8") as sf:
            sf.write(
                "package com.passatb7;\n"
                "public final class BuildStamp {\n"
                f"    public static final int VERSION_CODE = {ver_code};\n"
                f"    public static final String VERSION_NAME = \"{ver_name}\";\n"
                f"    public static final long BUILD_EPOCH_MS = {now_ms}L;\n"
                f"    public static final String BUILD_DATE = \"{now_str}\";\n"
                "}\n"
            )
        classes_dir = os.path.join(build, "classes")
        dex_dir = os.path.join(build, "dex")
        os.makedirs(classes_dir)
        os.makedirs(dex_dir)
        javas = []
        shared_src = os.path.join(BASE_DIR, "PassatB7Connect", "shared", "src")
        src_roots = [os.path.join(proj_dir, "src"), os.path.join(build, "gen")]
        if os.path.isdir(shared_src):
            src_roots.append(shared_src)
        for root in src_roots:
            for r, _, fs in os.walk(root):
                for f in fs:
                    if f.endswith(".java"):
                        javas.append(os.path.join(r, f))
        javac_bin = shutil.which("javac") or (os.path.join(os.environ.get("JAVA_HOME", ""), "bin", "javac" + (".exe" if os.name == "nt" else "")))
        run(
            [javac_bin, "-encoding", "UTF-8", "-source", "1.8", "-target", "1.8", "-cp", ANDROID_JAR, "-d", classes_dir]
            + javas
        )
        classes_jar = os.path.join(build, "classes.jar")
        with zipfile.ZipFile(classes_jar, "w", zipfile.ZIP_DEFLATED) as zc:
            for r, _, fs in os.walk(classes_dir):
                for f in sorted(fs):
                    if f.endswith(".class"):
                        full = os.path.join(r, f)
                        arc = os.path.relpath(full, classes_dir).replace("\\", "/")
                        zi = zipfile.ZipInfo(arc, date_time=(2026, 1, 1, 0, 0, 0))
                        zi.compress_type = zipfile.ZIP_DEFLATED
                        with open(full, "rb") as cf:
                            zc.writestr(zi, strip_unnamed_method_params(cf.read()))
        run([sdk_tool(BT, "d8", ".bat"), "--min-api", "26", "--lib", ANDROID_JAR, "--output", dex_dir, classes_jar])
        with zipfile.ZipFile(base_apk, "a", zipfile.ZIP_DEFLATED) as z:
            zi = zipfile.ZipInfo("classes.dex", date_time=(2026, 1, 1, 0, 0, 0))
            zi.compress_type = zipfile.ZIP_DEFLATED
            with open(os.path.join(dex_dir, "classes.dex"), "rb") as df:
                z.writestr(zi, df.read())

    aligned = os.path.join(build, "aligned.apk")
    run([sdk_tool(BT, "zipalign"), "-f", "-p", "4", base_apk, aligned])
    os.makedirs(os.path.dirname(os.path.abspath(out_apk)), exist_ok=True)
    sign_key = os.environ.get("PB7_SIGN_KEY") or os.path.join(KEYS, "testkey.pk8")
    sign_cert = os.environ.get("PB7_SIGN_CERT") or os.path.join(KEYS, "testkey.x509.pem")
    run(
        [
            sdk_tool(BT, "apksigner", ".bat"),
            "sign",
            "--v1-signing-enabled",
            "true",
            "--v2-signing-enabled",
            "true",
            "--v3-signing-enabled",
            "true",
            "--key",
            sign_key,
            "--cert",
            sign_cert,
            "--out",
            out_apk,
            aligned,
        ]
    )
    run([sdk_tool(BT, "apksigner", ".bat"), "verify", "--verbose", out_apk])
    idsig = out_apk + ".idsig"
    if os.path.exists(idsig):
        os.remove(idsig)


if __name__ == "__main__":
    if len(sys.argv) == 1 or sys.argv[1] == "--all":
        build_apk(
            os.path.join(BASE_DIR, "PassatB7Connect", "k4811_phone_unified"),
            os.path.join(BASE_DIR, "K4811_APKs_Mod", "phone-release.apk"),
            has_code=True,
        )
        build_apk(
            os.path.join(BASE_DIR, "PassatB7Connect", "callersync_app"),
            os.path.join(BASE_DIR, "K4811_APKs_Mod", "PassatB7_Phone_Assistant.apk"),
            has_code=True,
        )
    else:
        has_code = len(sys.argv) < 4 or sys.argv[3].lower() != "nocode"
        build_apk(sys.argv[1], sys.argv[2], has_code=has_code)
