package com.bratan.bouncekeys;

import android.app.Activity;
import android.app.PendingIntent;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.content.pm.PackageInstaller;
import android.net.Uri;
import android.os.Build;
import android.provider.Settings;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;

/** Проверка и установка обновлений из GitHub Releases. */
final class Updater {

    static final String REPO = "dejure-xvii/bounce-keyboard";
    private static final String API = "https://api.github.com/repos/" + REPO + "/releases/latest";

    interface Ui {
        void status(String text);
        void done(boolean updateAvailable);
    }

    static final class Release {
        int version;
        String name;
        String apkUrl;
    }

    private final Activity act;
    private final Ui ui;
    private volatile boolean busy;

    Updater(Activity act, Ui ui) {
        this.act = act;
        this.ui = ui;
    }

    static long localVersion(Activity a) {
        try {
            PackageInfo pi = a.getPackageManager().getPackageInfo(a.getPackageName(), 0);
            return Build.VERSION.SDK_INT >= 28 ? pi.getLongVersionCode() : pi.versionCode;
        } catch (Exception e) {
            return 0;
        }
    }

    static String localVersionName(Activity a) {
        try {
            return a.getPackageManager().getPackageInfo(a.getPackageName(), 0).versionName;
        } catch (Exception e) {
            return "?";
        }
    }

    private void post(String s) {
        act.runOnUiThread(() -> ui.status(s));
    }

    private void finish(boolean available) {
        busy = false;
        act.runOnUiThread(() -> ui.done(available));
    }

    private static HttpURLConnection open(String url) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setConnectTimeout(15000);
        c.setReadTimeout(30000);
        c.setInstanceFollowRedirects(true);
        c.setRequestProperty("User-Agent", "BounceKeyboard");
        return c;
    }

    private static Release fetchLatest() throws Exception {
        HttpURLConnection c = open(API);
        c.setRequestProperty("Accept", "application/vnd.github+json");
        int code = c.getResponseCode();
        if (code == 404) return null;
        if (code != 200) throw new Exception("GitHub ответил " + code);
        ByteArrayOutputStream bo = new ByteArrayOutputStream();
        try (InputStream in = c.getInputStream()) {
            byte[] b = new byte[8192];
            int n;
            while ((n = in.read(b)) > 0) bo.write(b, 0, n);
        }
        JSONObject o = new JSONObject(bo.toString("UTF-8"));
        Release r = new Release();
        String tag = o.optString("tag_name", "");
        String digits = tag.replaceAll("\\D", "");
        r.version = digits.isEmpty() ? 0 : Integer.parseInt(digits);
        r.name = o.optString("name", tag);
        JSONArray assets = o.optJSONArray("assets");
        if (assets != null) {
            for (int i = 0; i < assets.length(); i++) {
                JSONObject a = assets.getJSONObject(i);
                if (a.optString("name").endsWith(".apk")) {
                    r.apkUrl = a.optString("browser_download_url");
                    break;
                }
            }
        }
        return r;
    }

    /** Только проверить, есть ли новая версия. */
    void check() {
        if (busy) return;
        busy = true;
        post("Проверяю обновления…");
        new Thread(() -> {
            try {
                Release r = fetchLatest();
                if (r == null || r.version <= localVersion(act) || r.apkUrl == null) {
                    post("У тебя последняя версия ✅");
                    finish(false);
                } else {
                    post("Доступна новая версия: " + r.name);
                    finish(true);
                }
            } catch (Exception e) {
                post("Не получилось проверить: " + e.getMessage());
                finish(false);
            }
        }, "update-check").start();
    }

    /** Проверить, скачать и установить. */
    void update() {
        if (busy) return;
        if (!act.getPackageManager().canRequestPackageInstalls()) {
            post("Разреши установку из этого приложения и нажми «Обновить» ещё раз");
            act.startActivity(new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                    Uri.parse("package:" + act.getPackageName())));
            return;
        }
        busy = true;
        post("Проверяю обновления…");
        new Thread(() -> {
            try {
                Release r = fetchLatest();
                if (r == null || r.version <= localVersion(act) || r.apkUrl == null) {
                    post("У тебя последняя версия ✅");
                    finish(false);
                    return;
                }
                File apk = download(r);
                post("Устанавливаю…");
                install(apk);
                post("Подтверди установку в окне системы");
                finish(false);
            } catch (Exception e) {
                post("Ошибка обновления: " + e.getMessage());
                finish(false);
            }
        }, "update").start();
    }

    private File download(Release r) throws Exception {
        File out = new File(act.getCacheDir(), "update.apk");
        HttpURLConnection c = open(r.apkUrl);
        int code = c.getResponseCode();
        if (code != 200) throw new Exception("скачивание: код " + code);
        long total = c.getContentLengthLong();
        long done = 0;
        int lastPct = -1;
        try (InputStream in = c.getInputStream(); OutputStream os = new FileOutputStream(out)) {
            byte[] b = new byte[64 * 1024];
            int n;
            while ((n = in.read(b)) > 0) {
                os.write(b, 0, n);
                done += n;
                if (total > 0) {
                    int pct = (int) (done * 100 / total);
                    if (pct != lastPct) {
                        lastPct = pct;
                        post("Скачиваю " + r.name + "… " + pct + "%");
                    }
                }
            }
        }
        return out;
    }

    private void install(File apk) throws Exception {
        PackageInstaller pi = act.getPackageManager().getPackageInstaller();
        PackageInstaller.SessionParams params =
                new PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL);
        params.setAppPackageName(act.getPackageName());
        int id = pi.createSession(params);
        try (PackageInstaller.Session s = pi.openSession(id)) {
            try (InputStream in = new FileInputStream(apk);
                 OutputStream os = s.openWrite("bounce.apk", 0, apk.length())) {
                byte[] b = new byte[64 * 1024];
                int n;
                while ((n = in.read(b)) > 0) os.write(b, 0, n);
                s.fsync(os);
            }
            Intent i = new Intent(act, UpdateReceiver.class);
            int flags = PendingIntent.FLAG_UPDATE_CURRENT;
            if (Build.VERSION.SDK_INT >= 31) flags |= PendingIntent.FLAG_MUTABLE;
            PendingIntent p = PendingIntent.getBroadcast(act, id, i, flags);
            s.commit(p.getIntentSender());
        }
    }
}
