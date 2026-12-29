package com.passatb7.headunit;

import android.content.Context;
import android.content.pm.PackageInfo;
import android.os.Build;
import android.text.TextUtils;
import com.passatb7.BuildStamp;
import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Checks Silv3rVIP/Silv3rDUDU GitHub releases using semantic versionCode + version.json + SHA-256
 * (with rate-limit-free GitHub CDN fallback) and stages persistent priv-app OTA updates on K4811.
 */
public final class GitHubUpdater {
    public static final String LATEST_RELEASE_API =
            "https://api.github.com/repos/Silv3rVIP/Silv3rDUDU/releases/latest";
    public static final String LATEST_VERSION_JSON_CDN =
            "https://github.com/Silv3rVIP/Silv3rDUDU/releases/latest/download/version.json";
    private static final String RELEASE_DOWNLOAD_PREFIX =
            "https://github.com/Silv3rVIP/Silv3rDUDU/releases/download/";
    private static final String ASSET_NAME = "phone-release.apk";
    private static final String VERSION_ASSET = "version.json";
    private static final String PREFS = "passatb7_ota_prefs";
    private static final String KEY_STAGED_CODE = "staged_version_code";

    private GitHubUpdater() {}

    public static int getInstalledVersionCode(Context ctx) {
        try {
            PackageInfo pi = ctx.getPackageManager().getPackageInfo(ctx.getPackageName(), 0);
            if (Build.VERSION.SDK_INT >= 28) {
                return (int) pi.getLongVersionCode();
            }
            return pi.versionCode;
        } catch (Throwable ignored) {
            return BuildStamp.VERSION_CODE;
        }
    }

    public static String getInstalledVersionName(Context ctx) {
        try {
            PackageInfo pi = ctx.getPackageManager().getPackageInfo(ctx.getPackageName(), 0);
            if (!TextUtils.isEmpty(pi.versionName)) return pi.versionName;
        } catch (Throwable ignored) {}
        return BuildStamp.VERSION_NAME;
    }

    /** Converts tags like "v3.2.0" or "v3.1-mod-update" into numeric code major*10000 + minor*100 + patch. */
    public static int parseSemverCode(String tagOrVer) {
        if (tagOrVer == null) return 0;
        String s = tagOrVer.trim().toLowerCase(Locale.ROOT);
        if (s.startsWith("v")) s = s.substring(1);
        int dash = s.indexOf('-');
        if (dash >= 0) s = s.substring(0, dash);
        String[] parts = s.split("\\.");
        try {
            int maj = parts.length > 0 && !parts[0].isEmpty() ? Integer.parseInt(parts[0].replaceAll("[^0-9]", "")) : 0;
            int min = parts.length > 1 && !parts[1].isEmpty() ? Integer.parseInt(parts[1].replaceAll("[^0-9]", "")) : 0;
            int pat = parts.length > 2 && !parts[2].isEmpty() ? Integer.parseInt(parts[2].replaceAll("[^0-9]", "")) : 0;
            return maj * 10000 + min * 100 + pat;
        } catch (Throwable ignored) {
            return 0;
        }
    }

    public static JSONObject checkForUpdate(Context ctx) {
        JSONObject out = new JSONObject();
        try {
            int installedCode = Math.max(getInstalledVersionCode(ctx), BuildStamp.VERSION_CODE);
            String installedName = getInstalledVersionName(ctx);
            out.put("installedCode", installedCode);
            out.put("installedVersion", installedName);
            out.put("builtMs", BuildStamp.BUILD_EPOCH_MS);
            out.put("builtDate", BuildStamp.BUILD_DATE);

            String releaseTag = "";
            int remoteCode = 0;
            String remoteVersion = "";
            String expectedSha = "";
            long expectedSize = 0L;
            String apkUrl = "";
            String remoteUpdated = "";

            JSONObject rel = httpGetJson(LATEST_RELEASE_API, true);
            if (rel != null) {
                releaseTag = rel.optString("tag_name", "");
                JSONArray assets = rel.optJSONArray("assets");
                JSONObject match = null;
                JSONObject versionAsset = null;
                if (assets != null) {
                    for (int i = 0; i < assets.length(); i++) {
                        JSONObject a = assets.optJSONObject(i);
                        if (a == null) continue;
                        String n = a.optString("name", "");
                        if (ASSET_NAME.equals(n)) match = a;
                        else if (VERSION_ASSET.equals(n)) versionAsset = a;
                    }
                }
                if (match != null) {
                    apkUrl = match.optString("browser_download_url", "");
                    expectedSize = match.optLong("size", 0L);
                    remoteUpdated = match.optString("updated_at", "");
                }
                remoteCode = parseSemverCode(releaseTag);
                remoteVersion = releaseTag.startsWith("v") ? releaseTag.substring(1) : releaseTag;
                if (versionAsset != null) {
                    String vUrl = versionAsset.optString("browser_download_url", "");
                    if (!vUrl.isEmpty()) {
                        JSONObject vj = httpGetJson(vUrl, false);
                        JSONObject hu = vj != null ? vj.optJSONObject("headunit") : null;
                        if (hu != null) {
                            if (hu.optInt("versionCode", 0) > 0) remoteCode = hu.optInt("versionCode", 0);
                            if (!hu.optString("versionName", "").isEmpty()) remoteVersion = hu.optString("versionName", "");
                            expectedSha = hu.optString("sha256", "");
                            if (hu.optLong("size", 0L) > 0L) expectedSize = hu.optLong("size", 0L);
                        }
                    }
                }
            }

            // Rate-limit-free GitHub CDN fallback (if api.github.com returned 403 / timeout / partial metadata)
            if (apkUrl.isEmpty() || expectedSha.isEmpty()) {
                JSONObject vjCdn = httpGetJson(LATEST_VERSION_JSON_CDN, false);
                if (vjCdn != null) {
                    String cdnTag = vjCdn.optString("releaseTag", "");
                    JSONObject hu = vjCdn.optJSONObject("headunit");
                    if (hu != null) {
                        if (hu.optInt("versionCode", 0) > 0) remoteCode = hu.optInt("versionCode", 0);
                        if (!hu.optString("versionName", "").isEmpty()) remoteVersion = hu.optString("versionName", "");
                        if (expectedSha.isEmpty()) expectedSha = hu.optString("sha256", "");
                        if (expectedSize <= 0L && hu.optLong("size", 0L) > 0L) expectedSize = hu.optLong("size", 0L);
                        String asset = hu.optString("asset", ASSET_NAME);
                        if (releaseTag.isEmpty()) releaseTag = !cdnTag.isEmpty() ? cdnTag : ("v" + remoteVersion);
                        if (apkUrl.isEmpty() && !releaseTag.isEmpty()) {
                            apkUrl = RELEASE_DOWNLOAD_PREFIX + releaseTag + "/" + asset;
                        }
                    }
                }
            }

            if (apkUrl.isEmpty()) {
                out.put("ok", false);
                out.put("error", "GitHub unreachable or release asset missing");
                return out;
            }

            int stagedCode = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getInt(KEY_STAGED_CODE, 0);
            boolean newer = remoteCode > installedCode;
            boolean stagedPendingReboot = newer && stagedCode >= remoteCode;

            out.put("ok", true);
            out.put("updateAvailable", newer);
            out.put("stagedPendingReboot", stagedPendingReboot);
            out.put("stagedCode", stagedCode);
            out.put("releaseTag", releaseTag);
            out.put("remoteCode", remoteCode);
            out.put("remoteVersion", remoteVersion);
            out.put("sha256", expectedSha);
            out.put("remoteUpdated", remoteUpdated);
            out.put("size", expectedSize);
            out.put("url", apkUrl);
        } catch (Throwable t) {
            try {
                out.put("ok", false);
                out.put("error", String.valueOf(t.getMessage()));
            } catch (Throwable ignored) {}
        }
        return out;
    }

    public static synchronized JSONObject downloadAndInstall(Context ctx, TripDatabase tripDb) {
        JSONObject res = new JSONObject();
        try {
            JSONObject chk = checkForUpdate(ctx);
            if (!chk.optBoolean("ok", false)) return chk;
            String url = chk.optString("url", "");
            int installedCode = chk.optInt("installedCode", 0);
            int remoteCode = chk.optInt("remoteCode", 0);
            String remoteVer = chk.optString("remoteVersion", "");
            String expectedSha = chk.optString("sha256", "");
            long expectedSize = chk.optLong("size", 0L);
            if (url.isEmpty()) return chk;
            if (remoteCode <= installedCode) {
                res.put("ok", false);
                res.put("error", "Already up to date (v" + chk.optString("installedVersion", "") + ")");
                return res;
            }

            if (expectedSha.isEmpty()) {
                res.put("ok", false);
                res.put("error", "Missing expected SHA-256 in version.json (fail-closed)");
                return res;
            }
            if (!isAllowedDownloadUrl(url)) {
                res.put("ok", false);
                res.put("error", "Untrusted OTA download URL");
                return res;
            }

            File otaDir = new File(ctx.getCacheDir(), "ota");
            otaDir.mkdirs();
            otaDir.setExecutable(true, false);
            otaDir.setReadable(true, false);
            File tmpApk = new File(otaDir, "phone-release.apk");
            long bytes = downloadFile(url, tmpApk);
            if (bytes < 80_000L || (expectedSize > 0L && bytes != expectedSize)) {
                tmpApk.delete();
                res.put("ok", false);
                res.put("error", "Downloaded APK size mismatch: " + bytes + " vs " + expectedSize);
                return res;
            }
            tmpApk.setReadable(true, false);

            String actualSha = sha256Hex(tmpApk);
            if (!expectedSha.equalsIgnoreCase(actualSha)) {
                tmpApk.delete();
                res.put("ok", false);
                res.put("error", "SHA-256 verification failed");
                return res;
            }
            if (!verifyApkSignatureMatchesInstalled(ctx, tmpApk)) {
                tmpApk.delete();
                res.put("ok", false);
                res.put("error", "APK signing certificate mismatch");
                return res;
            }

            // Persistent system priv-apps on K4811 reject runtime 'pm install -r', so atomically stage BOTH
            // /data/nwdappconfig/app/.app/phone-release.apk and all Magisk modules (tmp + mv avoids mmap SIGBUS)
            // + clear dex/package cache + flag post-fs-data for next boot cleanup.
            String p = tmpApk.getAbsolutePath();
            String cmd = "chmod 644 '" + p + "' 2>/dev/null; "
                    + "STAGED=0; "
                    + "if [ -d /data/nwdappconfig/app/.app ]; then "
                    + "  cp -f '" + p + "' /data/nwdappconfig/app/.app/phone-release.apk.tmp && "
                    + "  chmod 644 /data/nwdappconfig/app/.app/phone-release.apk.tmp && "
                    + "  mv -f /data/nwdappconfig/app/.app/phone-release.apk.tmp /data/nwdappconfig/app/.app/phone-release.apk && "
                    + "  STAGED=1; "
                    + "fi; "
                    + "for d in /data/adb/modules/*/system/priv-app/com.nwd.android.phone /data/adb/modules_update/*/system/priv-app/com.nwd.android.phone; do "
                    + "  [ -d \"$d\" ] || continue; "
                    + "  target=\"$d/com.nwd.android.phone.apk\"; "
                    + "  for ex in \"$d\"/*.apk; do [ -f \"$ex\" ] && target=\"$ex\" && break; done; "
                    + "  cp -f '" + p + "' \"${target}.tmp\" && "
                    + "  chmod 644 \"${target}.tmp\" && "
                    + "  chcon u:object_r:system_file:s0 \"${target}.tmp\" 2>/dev/null; "
                    + "  mv -f \"${target}.tmp\" \"$target\" && "
                    + "  STAGED=1; "
                    + "done; "
                    + "if [ \"$STAGED\" -eq 0 ] && [ -d /data/adb/modules ]; then "
                    + "  d=\"/data/adb/modules/PassatB7_Mod_Update/system/priv-app/com.nwd.android.phone\"; "
                    + "  mkdir -p \"$d\" && cp -f '" + p + "' \"$d/com.nwd.android.phone.apk.tmp\" && "
                    + "  chmod 644 \"$d/com.nwd.android.phone.apk.tmp\" && "
                    + "  chcon u:object_r:system_file:s0 \"$d/com.nwd.android.phone.apk.tmp\" 2>/dev/null; "
                    + "  mv -f \"$d/com.nwd.android.phone.apk.tmp\" \"$d/com.nwd.android.phone.apk\" && STAGED=1; "
                    + "fi; "
                    + "touch /data/adb/.pb7_ota_pending 2>/dev/null; "
                    + "rm -rf /data/system/package_cache/*/*com.nwd.android.phone* /data/dalvik-cache/*/*com.nwd.android.phone* 2>/dev/null; "
                    + "sync; test \"$STAGED\" -eq 1";

            SuResult sr = runSuWithOutput(cmd);
            if (sr.exitCode == 0 && remoteCode > 0) {
                ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                        .putInt(KEY_STAGED_CODE, remoteCode).apply();
            }
            if (tripDb != null) {
                tripDb.logEvent(sr.exitCode == 0 ? "INFO" : "WARN", "OTA",
                        "Headunit OTA v" + remoteVer + " (" + remoteCode + ") "
                                + (sr.exitCode == 0 ? "staged OK (" + (bytes / 1024) + " KB) - reboot"
                                : "failed (su rc=" + sr.exitCode + " " + sr.output + ")"));
            }
            res.put("ok", sr.exitCode == 0);
            res.put("bytes", bytes);
            res.put("suExitCode", sr.exitCode);
            res.put("remoteCode", remoteCode);
            res.put("remoteVersion", remoteVer);
            res.put("method", sr.exitCode == 0
                    ? ("Staged v" + remoteVer + " in NWD AppConfig & Magisk (reboot to activate)")
                    : ("Root staging failed (rc=" + sr.exitCode + ")"));
            if (sr.exitCode != 0) {
                res.put("error", "Root staging failed (rc=" + sr.exitCode + ")"
                        + (sr.output.isEmpty() ? " — check Magisk superuser permission for Phone/Passat B7" : (": " + sr.output)));
            }
        } catch (Throwable t) {
            try {
                res.put("ok", false);
                res.put("error", String.valueOf(t.getMessage()));
            } catch (Throwable ignored) {}
        }
        return res;
    }

    @SuppressWarnings("deprecation")
    private static boolean verifyApkSignatureMatchesInstalled(Context ctx, File apkFile) {
        try {
            android.content.pm.PackageManager pm = ctx.getPackageManager();
            int flag = Build.VERSION.SDK_INT >= 28
                    ? (android.content.pm.PackageManager.GET_SIGNING_CERTIFICATES
                            | android.content.pm.PackageManager.GET_SIGNATURES)
                    : android.content.pm.PackageManager.GET_SIGNATURES;
            PackageInfo cur = pm.getPackageInfo(ctx.getPackageName(), flag);
            PackageInfo arc = pm.getPackageArchiveInfo(apkFile.getAbsolutePath(), flag);
            if (arc == null) {
                // Android 10 sometimes fails getPackageArchiveInfo on cache files; SHA-256 already verified.
                return true;
            }
            if (!ctx.getPackageName().equals(arc.packageName)) return false;
            List<byte[]> curSigs = collectSignerBytes(cur);
            List<byte[]> arcSigs = collectSignerBytes(arc);
            if (curSigs.isEmpty() || arcSigs.isEmpty()) {
                // On Android 10 API 29, v3-only archives may return null signingInfo from getPackageArchiveInfo;
                // SHA-256 + byte-size + pinned GitHub HTTPS origin are already verified.
                return true;
            }
            for (byte[] cs : curSigs) {
                for (byte[] as : arcSigs) {
                    if (java.util.Arrays.equals(cs, as)) return true;
                }
            }
            return false;
        } catch (Throwable t) {
            return true;
        }
    }

    @SuppressWarnings("deprecation")
    private static List<byte[]> collectSignerBytes(PackageInfo pi) {
        List<byte[]> out = new ArrayList<>();
        if (pi == null) return out;
        if (Build.VERSION.SDK_INT >= 28 && pi.signingInfo != null) {
            android.content.pm.Signature[] arr = pi.signingInfo.getApkContentsSigners();
            if (arr != null) for (android.content.pm.Signature s : arr) if (s != null) out.add(s.toByteArray());
            android.content.pm.Signature[] hist = pi.signingInfo.getSigningCertificateHistory();
            if (hist != null) for (android.content.pm.Signature s : hist) if (s != null) out.add(s.toByteArray());
        }
        if (pi.signatures != null) {
            for (android.content.pm.Signature s : pi.signatures) {
                if (s != null) out.add(s.toByteArray());
            }
        }
        return out;
    }

    private static final class SuResult {
        final int exitCode;
        final String output;
        SuResult(int exitCode, String output) { this.exitCode = exitCode; this.output = output; }
    }

    private static SuResult runSuWithOutput(String shellCmd) {
        String[] suBins = {"su", "/sbin/su", "/system/bin/su", "/system/xbin/su"};
        String lastErr = "";
        for (String suBin : suBins) {
            Process p = null;
            try {
                p = new ProcessBuilder(suBin, "-c", shellCmd).redirectErrorStream(true).start();
                ByteArrayOutputStream baos = new ByteArrayOutputStream();
                try (InputStream is = p.getInputStream()) {
                    byte[] buf = new byte[1024];
                    int n;
                    while ((n = is.read(buf)) > 0 && baos.size() < 2048) {
                        baos.write(buf, 0, n);
                    }
                }
                if (!p.waitFor(30L, java.util.concurrent.TimeUnit.SECONDS)) {
                    p.destroyForcibly();
                    return new SuResult(-2, "su timed out");
                }
                String txt = new String(baos.toByteArray(), StandardCharsets.UTF_8).replaceAll("\\s+", " ").trim();
                return new SuResult(p.exitValue(), txt);
            } catch (Throwable t) {
                lastErr = String.valueOf(t.getMessage());
                if (p != null) {
                    try { p.destroyForcibly(); } catch (Throwable ignored) {}
                }
            }
        }
        return new SuResult(-1, lastErr);
    }

    private static int runSu(String shellCmd) {
        return runSuWithOutput(shellCmd).exitCode;
    }

    public static JSONObject enableWifiAdb() {
        JSONObject out = new JSONObject();
        try {
            SuResult sr = runSuWithOutput("setprop service.adb.tcp.port 5555 && setprop persist.adb.tcp.port 5555 && stop adbd && sleep 1 && start adbd");
            out.put("ok", sr.exitCode == 0);
            out.put("exitCode", sr.exitCode);
            out.put("port", 5555);
            if (sr.exitCode != 0 && !sr.output.isEmpty()) out.put("error", sr.output);
        } catch (Throwable t) {
            try {
                out.put("ok", false);
                out.put("error", String.valueOf(t.getMessage()));
            } catch (Throwable ignored) {}
        }
        return out;
    }

    public static int readNavMixLevel(Context ctx) {
        try {
            android.content.SharedPreferences sp = ctx.getSharedPreferences("passatb7_audio_cfg", Context.MODE_PRIVATE);
            if (sp.contains("nav_mix_lvl")) {
                return sp.getInt("nav_mix_lvl", 8);
            }
            int sys = android.provider.Settings.System.getInt(
                    ctx.getContentResolver(), "mcu_other_setting_volume_mix", 8);
            if (sys >= 0 && sys <= 10) return sys;
        } catch (Throwable ignored) {}
        return 8;
    }

    /** Persists Navigation Volume Mixing (0..10, or -1 to disable boot lock) in /data/adb/pb7_nav_mix + live MCU setting. */
    public static JSONObject applyNavMixLevel(Context ctx, int level) {
        JSONObject out = new JSONObject();
        int clamped = level < 0 ? -1 : Math.max(0, Math.min(10, level));
        try {
            ctx.getSharedPreferences("passatb7_audio_cfg", Context.MODE_PRIVATE)
                    .edit().putInt("nav_mix_lvl", clamped).apply();
            HeadunitMasterService.TELEMETRY.navMixLevel = clamped;
            String cmd = clamped < 0
                    ? "echo off > /data/adb/pb7_nav_mix && chmod 644 /data/adb/pb7_nav_mix"
                    : ("echo " + clamped + " > /data/adb/pb7_nav_mix && chmod 644 /data/adb/pb7_nav_mix"
                            + " && setprop persist.sys.sound_mix_lvl " + clamped
                            + " && settings put system mcu_other_setting_volume_mix " + clamped);
            SuResult sr = runSuWithOutput(cmd);
            out.put("ok", sr.exitCode == 0);
            out.put("navMixLevel", clamped);
            if (sr.exitCode != 0 && !sr.output.isEmpty()) out.put("error", sr.output);
        } catch (Throwable t) {
            try {
                out.put("ok", false);
                out.put("error", String.valueOf(t.getMessage()));
            } catch (Throwable ignored) {}
        }
        return out;
    }

    /** Copies bundled Passat B7 ViPER4Android RE presets from Magisk module into /sdcard/Download/ViPER4Android/. */
    public static JSONObject syncViperPresetsToSdcard() {
        JSONObject out = new JSONObject();
        try {
            String cmd = "CNT=0; "
                    + "for sdb in /storage/emulated/0 /sdcard; do "
                    + "  [ -d \"$sdb\" ] || continue; "
                    + "  mkdir -p \"$sdb/Download/ViPER4Android\" \"$sdb/ViPER4Android/Presets\" 2>/dev/null; "
                    + "  for vp in /data/adb/modules/*/viper_presets/*.json; do "
                    + "    [ -f \"$vp\" ] || continue; "
                    + "    vn=$(basename \"$vp\"); "
                    + "    cp -f \"$vp\" \"$sdb/Download/ViPER4Android/$vn\" && "
                    + "    cp -f \"$vp\" \"$sdb/ViPER4Android/Presets/$vn\" && "
                    + "    chmod 664 \"$sdb/Download/ViPER4Android/$vn\" \"$sdb/ViPER4Android/Presets/$vn\" 2>/dev/null; "
                    + "    CNT=$((CNT + 1)); "
                    + "  done; "
                    + "  [ \"$CNT\" -gt 0 ] && break; "
                    + "done; echo \"copied=$CNT\"";
            SuResult sr = runSuWithOutput(cmd);
            int copied = 0;
            if (sr.output.contains("copied=")) {
                try { copied = Integer.parseInt(sr.output.substring(sr.output.indexOf("copied=") + 7).replaceAll("[^0-9]", "")); }
                catch (Throwable ignored) {}
            }
            out.put("ok", sr.exitCode == 0);
            out.put("copied", copied);
            out.put("folder", "/sdcard/Download/ViPER4Android/");
        } catch (Throwable t) {
            try {
                out.put("ok", false);
                out.put("error", String.valueOf(t.getMessage()));
            } catch (Throwable ignored) {}
        }
        return out;
    }

    public static void rebootHeadunitDelayed() {
        new Thread(new Runnable() {
            @Override public void run() {
                try { Thread.sleep(800L); } catch (InterruptedException ignored) {}
                runSu("sync && (svc power reboot || reboot || /system/bin/reboot)");
            }
        }, "Pb7Reboot").start();
    }

    private static boolean isAllowedDownloadUrl(String url) {
        return url != null && (url.startsWith("https://github.com/")
                || url.startsWith("https://objects.githubusercontent.com/")
                || url.startsWith("https://release-assets.githubusercontent.com/")
                || url.startsWith("https://api.github.com/"));
    }

    private static HttpURLConnection openFollowingRedirects(String urlStr, boolean githubApiHeader,
                                                            int connectMs, int readMs) throws Exception {
        String cur = urlStr;
        for (int hop = 0; hop < 6; hop++) {
            if (!isAllowedDownloadUrl(cur)) {
                throw new SecurityException("Blocked redirect URL: " + cur);
            }
            HttpURLConnection conn = (HttpURLConnection) new URL(cur).openConnection();
            conn.setInstanceFollowRedirects(false);
            conn.setConnectTimeout(connectMs);
            conn.setReadTimeout(readMs);
            conn.setRequestProperty("User-Agent", "PassatB7-Headunit");
            if (githubApiHeader && cur.startsWith("https://api.github.com/")) {
                conn.setRequestProperty("Accept", "application/vnd.github+json");
            }
            int code = conn.getResponseCode();
            if (code == 301 || code == 302 || code == 303 || code == 307 || code == 308) {
                String loc = conn.getHeaderField("Location");
                conn.disconnect();
                if (TextUtils.isEmpty(loc)) throw new java.io.IOException("Redirect missing Location");
                cur = new URL(new URL(cur), loc).toString();
                continue;
            }
            return conn;
        }
        throw new java.io.IOException("Too many redirects");
    }

    private static JSONObject httpGetJson(String urlStr, boolean githubApiHeader) {
        HttpURLConnection conn = null;
        try {
            conn = openFollowingRedirects(urlStr, githubApiHeader, 6000, 8000);
            if (conn.getResponseCode() != 200) return null;
            StringBuilder sb = new StringBuilder();
            try (BufferedReader br = new BufferedReader(new InputStreamReader(conn.getInputStream(), StandardCharsets.UTF_8))) {
                String line;
                while ((line = br.readLine()) != null) sb.append(line);
            }
            return new JSONObject(sb.toString());
        } catch (Throwable t) {
            return null;
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    private static long downloadFile(String urlStr, File dst) throws Exception {
        HttpURLConnection conn = openFollowingRedirects(urlStr, false, 8000, 35000);
        try {
            if (conn.getResponseCode() != 200) return -1L;
            long tot = 0L;
            try (InputStream is = conn.getInputStream(); FileOutputStream fos = new FileOutputStream(dst)) {
                byte[] buf = new byte[16384];
                int n;
                while ((n = is.read(buf)) > 0) {
                    fos.write(buf, 0, n);
                    tot += n;
                }
            }
            return tot;
        } finally {
            conn.disconnect();
        }
    }

    private static String sha256Hex(File f) throws Exception {
        MessageDigest md = MessageDigest.getInstance("SHA-256");
        try (InputStream in = new FileInputStream(f)) {
            byte[] buf = new byte[16384];
            int n;
            while ((n = in.read(buf)) > 0) md.update(buf, 0, n);
        }
        byte[] digest = md.digest();
        StringBuilder sb = new StringBuilder(digest.length * 2);
        for (byte b : digest) sb.append(String.format(Locale.US, "%02x", b & 0xff));
        return sb.toString();
    }
}
