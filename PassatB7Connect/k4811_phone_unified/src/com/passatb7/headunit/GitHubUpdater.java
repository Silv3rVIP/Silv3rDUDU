package com.passatb7.headunit;

import android.content.Context;
import android.content.pm.PackageInfo;
import android.os.Build;
import android.text.TextUtils;
import com.passatb7.BuildStamp;
import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Locale;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Checks Silv3rVIP/Silv3rDUDU GitHub releases using semantic versionCode + version.json + SHA-256
 * (no fragile release-timestamp heuristics) and stages persistent priv-app OTA updates on K4811.
 */
public final class GitHubUpdater {
    public static final String LATEST_RELEASE_API =
            "https://api.github.com/repos/Silv3rVIP/Silv3rDUDU/releases/latest";
    public static final String FALLBACK_RELEASE_API =
            "https://api.github.com/repos/Silv3rVIP/Silv3rDUDU/releases/tags/v3.6.3";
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

            JSONObject rel = httpGetJson(LATEST_RELEASE_API);
            if (rel == null) rel = httpGetJson(FALLBACK_RELEASE_API);
            if (rel == null) {
                out.put("ok", false);
                out.put("error", "GitHub unreachable");
                return out;
            }
            String releaseTag = rel.optString("tag_name", "");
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
            if (match == null) {
                out.put("ok", false);
                out.put("error", "Asset phone-release.apk not found in " + releaseTag);
                return out;
            }

            int remoteCode = parseSemverCode(releaseTag);
            String remoteVersion = releaseTag.startsWith("v") ? releaseTag.substring(1) : releaseTag;
            String expectedSha = "";
            long expectedSize = match.optLong("size", 0L);
            if (versionAsset != null) {
                String vUrl = versionAsset.optString("browser_download_url", "");
                if (!vUrl.isEmpty()) {
                    JSONObject vj = httpGetJson(vUrl);
                    JSONObject hu = vj != null ? vj.optJSONObject("headunit") : null;
                    if (hu != null) {
                        if (hu.optInt("versionCode", 0) > 0) remoteCode = hu.optInt("versionCode", 0);
                        if (!hu.optString("versionName", "").isEmpty()) remoteVersion = hu.optString("versionName", "");
                        expectedSha = hu.optString("sha256", "");
                        if (hu.optLong("size", 0L) > 0L) expectedSize = hu.optLong("size", 0L);
                    }
                }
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
            out.put("remoteUpdated", match.optString("updated_at", ""));
            out.put("size", expectedSize);
            out.put("url", match.optString("browser_download_url", ""));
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
                res.put("error", "Already up to date (" + installedCode + " >= " + remoteCode + ")");
                return res;
            }

            if (expectedSha.isEmpty()) {
                res.put("ok", false);
                res.put("error", "Missing expected SHA-256 in version.json (fail-closed)");
                return res;
            }
            if (!url.startsWith("https://github.com/") && !url.startsWith("https://objects.githubusercontent.com/")
                    && !url.startsWith("https://release-assets.githubusercontent.com/")) {
                res.put("ok", false);
                res.put("error", "Untrusted OTA download URL");
                return res;
            }

            File otaDir = new File(ctx.getCacheDir(), "ota");
            otaDir.mkdirs();
            File tmpApk = new File(otaDir, "phone-release.apk");
            long bytes = downloadFile(url, tmpApk);
            if (bytes < 80_000L || (expectedSize > 0L && bytes != expectedSize)) {
                tmpApk.delete();
                res.put("ok", false);
                res.put("error", "Downloaded APK size mismatch: " + bytes + " vs " + expectedSize);
                return res;
            }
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
                res.put("error", "APK signing certificate does not match installed app");
                return res;
            }

            // Persistent system priv-apps on K4811 reject runtime 'pm install -r', so atomically stage BOTH
            // /data/nwdappconfig/app/.app/phone-release.apk and Magisk module (tmp + mv avoids mmap SIGBUS)
            // + apply SELinux context + clear dex/package cache.
            String p = tmpApk.getAbsolutePath();
            String cmd = "chmod 644 '" + p + "' && "
                    + "STAGED=0; "
                    + "if [ -d /data/nwdappconfig/app/.app ]; then "
                    + "  cp -f '" + p + "' /data/nwdappconfig/app/.app/phone-release.apk.tmp && "
                    + "  chmod 644 /data/nwdappconfig/app/.app/phone-release.apk.tmp && "
                    + "  mv -f /data/nwdappconfig/app/.app/phone-release.apk.tmp /data/nwdappconfig/app/.app/phone-release.apk && "
                    + "  STAGED=1; "
                    + "fi; "
                    + "for m in PassatB7_Mod_Update PassatB7_Fresh_Install; do "
                    + "  d=\"/data/adb/modules/$m/system/priv-app/com.nwd.android.phone\"; "
                    + "  if [ -d \"$d\" ]; then "
                    + "    cp -f '" + p + "' \"$d/com.nwd.android.phone.apk.tmp\" && "
                    + "    chmod 644 \"$d/com.nwd.android.phone.apk.tmp\" && "
                    + "    chcon u:object_r:system_file:s0 \"$d/com.nwd.android.phone.apk.tmp\" 2>/dev/null ; "
                    + "    mv -f \"$d/com.nwd.android.phone.apk.tmp\" \"$d/com.nwd.android.phone.apk\" && "
                    + "    STAGED=1; "
                    + "  fi; "
                    + "done; "
                    + "rm -rf /data/system/package_cache/*/*com.nwd.android.phone* /data/dalvik-cache/*/*com.nwd.android.phone* 2>/dev/null; "
                    + "sync; test \"$STAGED\" -eq 1";
            int rc = runSu(cmd);
            if (rc == 0 && remoteCode > 0) {
                ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                        .putInt(KEY_STAGED_CODE, remoteCode).apply();
            }
            if (tripDb != null) {
                tripDb.logEvent(rc == 0 ? "INFO" : "WARN", "OTA", "Headunit OTA v" + remoteVer + " (" + remoteCode + ") staged ("
                        + (bytes / 1024) + " KB, su rc=" + rc + ") - reboot headunit");
            }
            res.put("ok", rc == 0);
            res.put("bytes", bytes);
            res.put("suExitCode", rc);
            res.put("remoteCode", remoteCode);
            res.put("remoteVersion", remoteVer);
            res.put("method", rc == 0
                    ? ("Staged v" + remoteVer + " in NWD AppConfig & Magisk (reboot to activate)")
                    : "Root staging failed (rc=" + rc + ")");
            if (rc != 0) res.put("error", "su staging exited " + rc);
        } catch (Throwable t) {
            try {
                res.put("ok", false);
                res.put("error", String.valueOf(t.getMessage()));
            } catch (Throwable ignored) {}
        }
        return res;
    }

    private static boolean verifyApkSignatureMatchesInstalled(Context ctx, File apkFile) {
        try {
            android.content.pm.PackageManager pm = ctx.getPackageManager();
            int flag = Build.VERSION.SDK_INT >= 28
                    ? android.content.pm.PackageManager.GET_SIGNING_CERTIFICATES
                    : android.content.pm.PackageManager.GET_SIGNATURES;
            PackageInfo cur = pm.getPackageInfo(ctx.getPackageName(), flag);
            PackageInfo arc = pm.getPackageArchiveInfo(apkFile.getAbsolutePath(), flag);
            if (cur == null || arc == null || !ctx.getPackageName().equals(arc.packageName)) return false;
            android.content.pm.Signature[] curSigs = Build.VERSION.SDK_INT >= 28
                    ? (cur.signingInfo != null ? cur.signingInfo.getApkContentsSigners() : null)
                    : cur.signatures;
            android.content.pm.Signature[] arcSigs = Build.VERSION.SDK_INT >= 28
                    ? (arc.signingInfo != null ? arc.signingInfo.getApkContentsSigners() : null)
                    : arc.signatures;
            if (curSigs == null || arcSigs == null || curSigs.length == 0 || arcSigs.length == 0) return false;
            for (android.content.pm.Signature cs : curSigs) {
                for (android.content.pm.Signature as : arcSigs) {
                    if (java.util.Arrays.equals(cs.toByteArray(), as.toByteArray())) return true;
                }
            }
            return false;
        } catch (Throwable t) {
            return false;
        }
    }

    private static int runSu(String shellCmd) {
        Process p = null;
        try {
            p = new ProcessBuilder("su", "-c", shellCmd).redirectErrorStream(true).start();
            try (InputStream is = p.getInputStream()) {
                byte[] buf = new byte[1024];
                while (is.read(buf) > 0) {}
            }
            if (!p.waitFor(30L, java.util.concurrent.TimeUnit.SECONDS)) {
                p.destroyForcibly();
                return -2;
            }
            return p.exitValue();
        } catch (Throwable t) {
            if (p != null) {
                try { p.destroyForcibly(); } catch (Throwable ignored) {}
            }
            return -1;
        }
    }

    public static JSONObject enableWifiAdb() {
        JSONObject out = new JSONObject();
        try {
            int rc = runSu("setprop service.adb.tcp.port 5555 && setprop persist.adb.tcp.port 5555 && stop adbd && sleep 1 && start adbd");
            out.put("ok", rc == 0);
            out.put("exitCode", rc);
            out.put("port", 5555);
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
                runSu("sync && (svc power reboot || reboot)");
            }
        }, "Pb7Reboot").start();
    }

    private static JSONObject httpGetJson(String urlStr) {
        HttpURLConnection conn = null;
        try {
            conn = (HttpURLConnection) new URL(urlStr).openConnection();
            conn.setInstanceFollowRedirects(true);
            conn.setConnectTimeout(5000);
            conn.setReadTimeout(7000);
            conn.setRequestProperty("Accept", "application/vnd.github+json");
            conn.setRequestProperty("User-Agent", "PassatB7-Headunit");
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
        HttpURLConnection conn = (HttpURLConnection) new URL(urlStr).openConnection();
        conn.setInstanceFollowRedirects(true);
        conn.setConnectTimeout(8000);
        conn.setReadTimeout(30000);
        conn.setRequestProperty("User-Agent", "PassatB7-Headunit");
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
