package com.passatb7.callersync;

import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.net.Uri;
import android.os.Build;
import android.provider.Settings;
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
 * for both PassatB7_Phone_Assistant.apk and headunit phone-release.apk.
 */
public final class GitHubUpdater {
    public static final String LATEST_RELEASE_API =
            "https://api.github.com/repos/Silv3rVIP/Silv3rDUDU/releases/latest";
    public static final String LATEST_VERSION_JSON_CDN =
            "https://github.com/Silv3rVIP/Silv3rDUDU/releases/latest/download/version.json";
    private static final String RELEASE_DOWNLOAD_PREFIX =
            "https://github.com/Silv3rVIP/Silv3rDUDU/releases/download/";
    private static final String PHONE_ASSET = "PassatB7_Phone_Assistant.apk";
    private static final String HEADUNIT_ASSET = "phone-release.apk";
    private static final String VERSION_ASSET = "version.json";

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

    public static JSONObject checkRelease(Context ctx) {
        JSONObject out = new JSONObject();
        try {
            int installedCode = Math.max(getInstalledVersionCode(ctx), BuildStamp.VERSION_CODE);
            String installedName = getInstalledVersionName(ctx);
            out.put("phoneInstalledCode", installedCode);
            out.put("phoneInstalledVersion", installedName);
            out.put("phoneBuiltMs", BuildStamp.BUILD_EPOCH_MS);
            out.put("phoneBuiltDate", BuildStamp.BUILD_DATE);

            String releaseTag = "";
            int phoneRemoteCode = 0;
            String phoneRemoteVer = "";
            String phoneSha = "";
            long phoneSize = 0L;
            String phoneUrl = "";
            String phoneUpdated = "";
            int huRemoteCode = 0;
            String huRemoteVer = "";
            long huSize = 0L;
            String huUrl = "";
            String huUpdated = "";

            JSONObject rel = httpGetJson(LATEST_RELEASE_API, true);
            if (rel != null) {
                releaseTag = rel.optString("tag_name", "");
                int fallbackCode = parseSemverCode(releaseTag);
                String fallbackName = releaseTag.startsWith("v") ? releaseTag.substring(1) : releaseTag;
                phoneRemoteCode = fallbackCode;
                phoneRemoteVer = fallbackName;
                huRemoteCode = fallbackCode;
                huRemoteVer = fallbackName;

                JSONArray assets = rel.optJSONArray("assets");
                JSONObject versionAsset = null;
                JSONObject phoneAsset = null;
                JSONObject huAsset = null;
                if (assets != null) {
                    for (int i = 0; i < assets.length(); i++) {
                        JSONObject a = assets.optJSONObject(i);
                        if (a == null) continue;
                        String name = a.optString("name", "");
                        if (VERSION_ASSET.equals(name)) versionAsset = a;
                        else if (PHONE_ASSET.equals(name)) phoneAsset = a;
                        else if (HEADUNIT_ASSET.equals(name)) huAsset = a;
                    }
                }
                if (phoneAsset != null) {
                    phoneSize = phoneAsset.optLong("size", 0L);
                    phoneUrl = phoneAsset.optString("browser_download_url", "");
                    phoneUpdated = phoneAsset.optString("updated_at", "");
                }
                if (huAsset != null) {
                    huSize = huAsset.optLong("size", 0L);
                    huUrl = huAsset.optString("browser_download_url", "");
                    huUpdated = huAsset.optString("updated_at", "");
                }
                if (versionAsset != null) {
                    String vUrl = versionAsset.optString("browser_download_url", "");
                    if (!vUrl.isEmpty()) {
                        JSONObject vj = httpGetJson(vUrl, false);
                        if (vj != null) {
                            JSONObject ph = vj.optJSONObject("phone");
                            if (ph != null) {
                                if (ph.optInt("versionCode", 0) > 0) phoneRemoteCode = ph.optInt("versionCode", 0);
                                if (!ph.optString("versionName", "").isEmpty()) phoneRemoteVer = ph.optString("versionName", "");
                                phoneSha = ph.optString("sha256", "");
                                if (phoneSize <= 0L && ph.optLong("size", 0L) > 0L) phoneSize = ph.optLong("size", 0L);
                            }
                            JSONObject hu = vj.optJSONObject("headunit");
                            if (hu != null) {
                                if (hu.optInt("versionCode", 0) > 0) huRemoteCode = hu.optInt("versionCode", 0);
                                if (!hu.optString("versionName", "").isEmpty()) huRemoteVer = hu.optString("versionName", "");
                                if (huSize <= 0L && hu.optLong("size", 0L) > 0L) huSize = hu.optLong("size", 0L);
                            }
                        }
                    }
                }
            }

            if (phoneUrl.isEmpty() || phoneSha.isEmpty()) {
                JSONObject vjCdn = httpGetJson(LATEST_VERSION_JSON_CDN, false);
                if (vjCdn != null) {
                    String cdnTag = vjCdn.optString("releaseTag", "");
                    if (releaseTag.isEmpty()) releaseTag = cdnTag;
                    JSONObject ph = vjCdn.optJSONObject("phone");
                    if (ph != null) {
                        if (ph.optInt("versionCode", 0) > 0) phoneRemoteCode = ph.optInt("versionCode", 0);
                        if (!ph.optString("versionName", "").isEmpty()) phoneRemoteVer = ph.optString("versionName", "");
                        if (phoneSha.isEmpty()) phoneSha = ph.optString("sha256", "");
                        if (phoneSize <= 0L && ph.optLong("size", 0L) > 0L) phoneSize = ph.optLong("size", 0L);
                        String tagUse = !releaseTag.isEmpty() ? releaseTag : ("v" + phoneRemoteVer);
                        if (phoneUrl.isEmpty() && !tagUse.isEmpty()) {
                            phoneUrl = RELEASE_DOWNLOAD_PREFIX + tagUse + "/" + ph.optString("asset", PHONE_ASSET);
                        }
                    }
                    JSONObject hu = vjCdn.optJSONObject("headunit");
                    if (hu != null) {
                        if (hu.optInt("versionCode", 0) > 0) huRemoteCode = hu.optInt("versionCode", 0);
                        if (!hu.optString("versionName", "").isEmpty()) huRemoteVer = hu.optString("versionName", "");
                        if (huSize <= 0L && hu.optLong("size", 0L) > 0L) huSize = hu.optLong("size", 0L);
                        String tagUse = !releaseTag.isEmpty() ? releaseTag : ("v" + huRemoteVer);
                        if (huUrl.isEmpty() && !tagUse.isEmpty()) {
                            huUrl = RELEASE_DOWNLOAD_PREFIX + tagUse + "/" + hu.optString("asset", HEADUNIT_ASSET);
                        }
                    }
                }
            }

            if (phoneUrl.isEmpty() && huUrl.isEmpty()) {
                out.put("ok", false);
                out.put("error", "GitHub offline or rate-limited");
                return out;
            }
            out.put("releaseTag", releaseTag);
            if (!phoneUrl.isEmpty()) {
                out.put("phoneNewer", phoneRemoteCode > installedCode);
                out.put("phoneRemoteCode", phoneRemoteCode);
                out.put("phoneRemoteVersion", phoneRemoteVer);
                out.put("phoneSha256", phoneSha);
                out.put("phoneRemoteUpdated", phoneUpdated);
                out.put("phoneSize", phoneSize);
                out.put("phoneUrl", phoneUrl);
            }
            if (!huUrl.isEmpty()) {
                out.put("headunitRemoteCode", huRemoteCode);
                out.put("headunitRemoteVersion", huRemoteVer);
                out.put("headunitRemoteUpdated", huUpdated);
                out.put("headunitSize", huSize);
                out.put("headunitUrl", huUrl);
            }
            out.put("ok", true);
        } catch (Throwable t) {
            try {
                out.put("ok", false);
                out.put("error", String.valueOf(t.getMessage()));
            } catch (Throwable ignored) {}
        }
        return out;
    }

    public static boolean canInstallUnknownApps(Context ctx) {
        if (Build.VERSION.SDK_INT < 26) return true;
        try {
            return ctx.getPackageManager().canRequestPackageInstalls();
        } catch (Throwable ignored) {
            return true;
        }
    }

    public static String downloadAndPromptPhoneInstall(Context ctx, String url, String expectedSha256) {
        return downloadAndPromptPhoneInstall(ctx, url, expectedSha256, 0L);
    }

    public static String downloadAndPromptPhoneInstall(Context ctx, String url, String expectedSha256, long expectedSize) {
        try {
            if (!canInstallUnknownApps(ctx)) {
                Intent perm = new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                        Uri.parse("package:" + ctx.getPackageName()));
                perm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                ctx.startActivity(perm);
                return "Allow 'Install unknown apps' for Passat B7, then tap Update again";
            }
            if (url == null || url.isEmpty()) return "Missing APK URL";
            if (!url.startsWith("https://github.com/") && !url.startsWith("https://objects.githubusercontent.com/")
                    && !url.startsWith("https://release-assets.githubusercontent.com/")) {
                return "Untrusted OTA URL blocked";
            }
            if (TextUtils.isEmpty(expectedSha256)) {
                return "Missing SHA-256 in version.json — update aborted";
            }
            File dir = new File(ctx.getCacheDir(), "ota");
            dir.mkdirs();
            File dst = new File(dir, "PassatB7_Phone_Assistant_update.apk");
            long bytes = downloadFile(url, dst);
            if (bytes < 80_000L || (expectedSize > 0L && bytes != expectedSize)) {
                dst.delete();
                return "Download failed / size mismatch (" + bytes + " bytes)";
            }
            String actualSha = sha256Hex(dst);
            if (!expectedSha256.equalsIgnoreCase(actualSha)) {
                dst.delete();
                return "SHA-256 verification failed — update aborted";
            }
            Uri apkUri = ApkFileProvider.uriFor(dst);
            Intent intent = new Intent(Intent.ACTION_VIEW);
            intent.setDataAndType(apkUri, "application/vnd.android.package-archive");
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_GRANT_READ_URI_PERMISSION);
            ctx.startActivity(intent);
            return "Downloaded " + (bytes / 1024) + " KB — opening installer";
        } catch (Throwable t) {
            return "Update err: " + t.getMessage();
        }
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
            conn.setRequestProperty("User-Agent", "PassatB7-PhoneAssistant");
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
            try (BufferedReader br = new BufferedReader(new InputStreamReader(conn.getInputStream(), StandardCharsets.UTF_8))) {
                StringBuilder sb = new StringBuilder();
                String line;
                while ((line = br.readLine()) != null) sb.append(line);
                return new JSONObject(sb.toString());
            }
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
