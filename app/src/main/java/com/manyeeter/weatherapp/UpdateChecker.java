package com.manyeeter.weatherapp;

import android.app.Activity;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.content.pm.PackageInstaller;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Build;
import android.provider.Settings;
import android.view.Gravity;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.List;

/**
 * Checks GitHub Releases for a newer app version and installs the APK in-app
 * through the PackageInstaller session API.
 */
public final class UpdateChecker {

    public static final String RELEASES_API =
            "https://api.github.com/repos/Manyeeter/weatherapp/releases/latest";
    public static final String ACTION_INSTALL_STATUS =
            "com.manyeeter.weatherapp.action.INSTALL_STATUS";

    public static final class Release {
        public final String tag, title, notes, htmlUrl, apkUrl, apkName;
        public final long apkSize;

        Release(String tag, String title, String notes, String htmlUrl,
                String apkUrl, String apkName, long apkSize) {
            this.tag = tag;
            this.title = title;
            this.notes = notes;
            this.htmlUrl = htmlUrl;
            this.apkUrl = apkUrl;
            this.apkName = apkName;
            this.apkSize = apkSize;
        }

        public String version() {
            String v = tag != null ? tag.trim() : "";
            if (!v.isEmpty() && (v.charAt(0) == 'v' || v.charAt(0) == 'V')) v = v.substring(1);
            return v;
        }
    }

    public interface CheckCallback {
        void onResult(Release release, Exception error);
    }

    private UpdateChecker() {}

    // ---------------------------------------------------------------- release parsing

    public static Release fetchLatestRelease() throws Exception {
        String body = AppCore.httpGet(RELEASES_API, AppCore.USER_AGENT);
        FastJson f = new FastJson(body);
        if (!f.beginObject()) throw new IOException("Bad release data");
        String tag = "", title = "", notes = "", html = "", apkUrl = "", apkName = "";
        long apkSize = 0;
        boolean draft = false, prerelease = false;
        while (f.hasNextObjectEntry()) {
            switch (f.nextKey()) {
                case "tag_name": tag = f.nextString(""); break;
                case "name": title = f.nextString(""); break;
                case "body": notes = f.nextString(""); break;
                case "html_url": html = f.nextString(""); break;
                case "draft": draft = f.nextBoolean(false); break;
                case "prerelease": prerelease = f.nextBoolean(false); break;
                case "assets":
                    if (f.beginArray()) {
                        while (f.hasNextArrayElement()) {
                            if (!f.beginObject()) { f.skip(); continue; }
                            String an = "", au = "";
                            long as = 0;
                            while (f.hasNextObjectEntry()) {
                                switch (f.nextKey()) {
                                    case "name": an = f.nextString(""); break;
                                    case "browser_download_url": au = f.nextString(""); break;
                                    case "size": as = f.nextLong(0); break;
                                    default: f.skip();
                                }
                            }
                            if (apkUrl.isEmpty() && !an.isEmpty()
                                    && an.toLowerCase(java.util.Locale.US).endsWith(".apk")
                                    && !au.isEmpty()) {
                                apkUrl = au;
                                apkName = an;
                                apkSize = as;
                            }
                        }
                    } else f.skip();
                    break;
                default: f.skip();
            }
        }
        if (draft || prerelease) return null;
        if (tag.isEmpty() && title.isEmpty()) return null;
        return new Release(tag, title, notes, html, apkUrl, apkName, apkSize);
    }

    public static String currentVersion(Context ctx) {
        try {
            PackageInfo pi = ctx.getPackageManager().getPackageInfo(ctx.getPackageName(), 0);
            return pi.versionName != null ? pi.versionName : "0";
        } catch (Exception e) {
            return "0";
        }
    }

    static boolean isNewer(String latest, String current) {
        long[] a = versionParts(latest), b = versionParts(current);
        int n = Math.max(a.length, b.length);
        for (int i = 0; i < n; i++) {
            long av = i < a.length ? a[i] : 0, bv = i < b.length ? b[i] : 0;
            if (av != bv) return av > bv;
        }
        return false;
    }

    private static long[] versionParts(String v) {
        String s = v != null ? v.trim() : "";
        if (!s.isEmpty() && (s.charAt(0) == 'v' || s.charAt(0) == 'V')) s = s.substring(1);
        List<Long> parts = new ArrayList<>();
        int i = 0;
        while (i < s.length()) {
            if (Character.isDigit(s.charAt(i))) {
                long val = 0;
                while (i < s.length() && Character.isDigit(s.charAt(i))) {
                    if (val < 1_000_000_000L) val = val * 10 + (s.charAt(i) - '0');
                    i++;
                }
                parts.add(val);
            } else i++;
        }
        long[] out = new long[parts.size()];
        for (int j = 0; j < out.length; j++) out[j] = parts.get(j);
        return out;
    }

    // ---------------------------------------------------------------- check scheduling

    /** Runs a check if the configured interval has passed (or always when force is true). */
    public static void checkAsync(Context ctx, Prefs prefs, boolean force, CheckCallback cb) {
        Context appCtx = ctx.getApplicationContext();
        long freqMs = prefs.updateCheckMinutes() * 60_000L;
        long now = System.currentTimeMillis();
        if (!force && (freqMs <= 0 || now - prefs.updateLastCheckMs() < freqMs)) return;
        AppCore.IO.execute(() -> {
            try {
                Release release = fetchLatestRelease();
                String current = currentVersion(appCtx);
                Release newer = (release != null && isNewer(release.version(), current)) ? release : null;
                AppCore.MAIN.post(() -> {
                    prefs.setUpdateLastCheckMs(System.currentTimeMillis());
                    cb.onResult(newer, null);
                });
            } catch (Exception e) {
                AppCore.MAIN.post(() -> {
                    prefs.setUpdateLastCheckMs(System.currentTimeMillis());
                    cb.onResult(null, e);
                });
            }
        });
    }

    /** Automatic check on app open. Prompts once per new version. */
    public static void checkOnOpen(Activity activity, Prefs prefs, ThemeManager.Colors colors) {
        if (prefs.updateCheckMinutes() <= 0) return;
        checkAsync(activity, prefs, false, (release, error) -> {
            if (error != null || release == null || activity.isFinishing() || activity.isDestroyed()) return;
            if (release.version().equals(prefs.updateLastPrompted())) return;
            prefs.setUpdateLastPrompted(release.version());
            showUpdateDialog(activity, colors, release);
        });
    }

    // ---------------------------------------------------------------- update dialog

    public static void showUpdateDialog(Activity activity, ThemeManager.Colors colors, Release release) {
        if (activity.isFinishing() || activity.isDestroyed() || release == null) return;
        String current = currentVersion(activity);
        Ui.SheetViews sv = Ui.createSheetShell(activity, colors,
                activity.getString(R.string.update_available_title),
                activity.getString(R.string.update_available_hint, release.version(), current));
        sv.scroll.getLayoutParams().height = Ui.dp(activity, 220);

        if (release.notes != null && !release.notes.trim().isEmpty()) {
            TextView notes = Ui.label(activity, release.notes.trim(), colors.textSoft, 13, false);
            notes.setLineSpacing(0f, 1.25f);
            sv.list.addView(notes);
        }

        Button updateBtn = new Button(activity);
        updateBtn.setText(R.string.update_now);
        updateBtn.setAllCaps(false);
        updateBtn.setTypeface(null, Typeface.BOLD);
        updateBtn.setTextColor(colors.onAccent);
        updateBtn.setBackgroundResource(R.drawable.accent_button_bg);
        LinearLayout.LayoutParams ulp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, Ui.dp(activity, 44));
        ulp.topMargin = Ui.dp(activity, 12);
        updateBtn.setLayoutParams(ulp);
        updateBtn.setOnClickListener(v -> {
            sv.dialog.dismiss();
            if (release.apkUrl == null || release.apkUrl.isEmpty()) {
                Toast.makeText(activity, R.string.update_no_apk, Toast.LENGTH_LONG).show();
                return;
            }
            beginInstall(activity, release.apkUrl);
        });
        sv.list.addView(updateBtn);

        TextView later = Ui.label(activity, activity.getString(R.string.update_later),
                colors.accent, 14, true);
        later.setGravity(Gravity.CENTER);
        later.setPadding(0, Ui.dp(activity, 12), 0, Ui.dp(activity, 8));
        LinearLayout.LayoutParams llp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        later.setLayoutParams(llp);
        later.setOnClickListener(v -> sv.dialog.dismiss());
        sv.list.addView(later);

        sv.dialog.show();
    }

    // ---------------------------------------------------------------- install flow

    /** Starts the install, or sends the user to allow installs from this app first. */
    public static void beginInstall(Activity activity, String apkUrl) {
        if (!activity.getPackageManager().canRequestPackageInstalls()) {
            new Prefs(activity).setPendingUpdateUrl(apkUrl);
            Toast.makeText(activity, R.string.update_need_permission, Toast.LENGTH_LONG).show();
            try {
                Intent i = new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                        Uri.parse("package:" + activity.getPackageName()));
                activity.startActivity(i);
            } catch (Exception e) {
                Toast.makeText(activity, R.string.update_permission_failed, Toast.LENGTH_LONG).show();
            }
            return;
        }
        downloadAndInstall(activity, apkUrl);
    }

    /** Continues an update after the user returns from the install permission screen. */
    public static void resumePendingUpdate(Activity activity) {
        if (activity.isFinishing() || activity.isDestroyed()) return;
        Prefs prefs = new Prefs(activity);
        String url = prefs.pendingUpdateUrl();
        if (url == null || url.isEmpty()) return;
        if (!activity.getPackageManager().canRequestPackageInstalls()) return;
        prefs.setPendingUpdateUrl(null);
        downloadAndInstall(activity, url);
    }

    public static void downloadAndInstall(Context ctx, String apkUrl) {
        final Context app = ctx.getApplicationContext();
        AppCore.MAIN.post(() -> Toast.makeText(app, R.string.update_downloading, Toast.LENGTH_SHORT).show());
        AppCore.IO.execute(() -> {
            File apk;
            try {
                File dir = new File(app.getCacheDir(), "updates");
                if (!dir.exists() && !dir.mkdirs()) throw new IOException("No update dir");
                apk = new File(dir, "update.apk");
                if (apk.exists() && !apk.delete()) throw new IOException("Cannot replace update");
                downloadFile(apkUrl, apk);
            } catch (Exception e) {
                AppCore.MAIN.post(() -> Toast.makeText(app, R.string.update_download_failed, Toast.LENGTH_LONG).show());
                return;
            }
            try {
                installApk(app, apk);
            } catch (Exception e) {
                AppCore.MAIN.post(() -> Toast.makeText(app, R.string.update_install_failed, Toast.LENGTH_LONG).show());
            }
        });
    }

    private static void downloadFile(String urlStr, File out) throws IOException {
        String current = urlStr;
        for (int hop = 0; hop < 6; hop++) {
            HttpURLConnection conn = (HttpURLConnection) new URL(current).openConnection();
            conn.setConnectTimeout(15000);
            conn.setReadTimeout(30000);
            conn.setRequestMethod("GET");
            conn.setInstanceFollowRedirects(false);
            conn.setRequestProperty("User-Agent", AppCore.USER_AGENT);
            int code = conn.getResponseCode();
            if (code == 301 || code == 302 || code == 303 || code == 307 || code == 308) {
                String location = conn.getHeaderField("Location");
                conn.disconnect();
                if (location == null) throw new IOException("Redirect without location");
                current = new URL(new URL(current), location).toString();
                continue;
            }
            if (code != 200) {
                conn.disconnect();
                throw new IOException("HTTP " + code);
            }
            try (InputStream in = conn.getInputStream();
                 FileOutputStream fos = new FileOutputStream(out)) {
                byte[] buf = new byte[16384];
                int n;
                while ((n = in.read(buf)) != -1) fos.write(buf, 0, n);
            } finally {
                conn.disconnect();
            }
            return;
        }
        throw new IOException("Too many redirects");
    }

    private static void installApk(Context ctx, File apk) throws Exception {
        PackageInstaller installer = ctx.getPackageManager().getPackageInstaller();
        PackageInstaller.SessionParams params =
                new PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL);
        params.setAppPackageName(ctx.getPackageName());
        params.setSize(apk.length());
        int sessionId = installer.createSession(params);
        PackageInstaller.Session session = installer.openSession(sessionId);
        try {
            try (InputStream in = new FileInputStream(apk);
                 OutputStream out = session.openWrite("base.apk", 0, apk.length())) {
                byte[] buf = new byte[16384];
                int n;
                while ((n = in.read(buf)) != -1) out.write(buf, 0, n);
                session.fsync(out);
            }
            Intent status = new Intent(ctx, UpdateInstallReceiver.class)
                    .setAction(ACTION_INSTALL_STATUS);
            int flags = PendingIntent.FLAG_UPDATE_CURRENT;
            if (Build.VERSION.SDK_INT >= 31) flags |= PendingIntent.FLAG_MUTABLE;
            PendingIntent pi = PendingIntent.getBroadcast(ctx, sessionId, status, flags);
            session.commit(pi.getIntentSender());
        } finally {
            session.close();
        }
    }
}
