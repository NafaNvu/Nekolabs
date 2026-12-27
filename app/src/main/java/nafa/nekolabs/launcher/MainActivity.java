package nafa.nekolabs.launcher;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageInfo;
import android.content.pm.PackageInstaller;
import android.content.pm.PackageManager;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class MainActivity extends Activity {
    private static final String CATALOG_URL =
            "https://raw.githubusercontent.com/NafaNvu/Nekolabs/main/app/src/main/assets/apps.json";
    private static final String ACTION_STATUS = "nafa.nekolabs.launcher.INSTALL_STATUS";

    static final class App {
        String name, desc, pkg, repo;
        String version, apkUrl, notes, status = "Mengecek rilis…";
        int progress = -1;
    }

    private final ExecutorService io = Executors.newFixedThreadPool(3);
    private final List<App> apps = new ArrayList<>();
    private LinearLayout list;
    private int generation;

    private final BroadcastReceiver installReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            int status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE);
            if (status == PackageInstaller.STATUS_PENDING_USER_ACTION) {
                Intent confirm = intent.getParcelableExtra(Intent.EXTRA_INTENT);
                if (confirm != null) startActivity(confirm);
            } else if (status == PackageInstaller.STATUS_SUCCESS) {
                toast("Terpasang");
                render();
            } else if (status == PackageInstaller.STATUS_FAILURE_CONFLICT) {
                dialog("Tanda tangan beda",
                        "APK ini ditandatangani dengan kunci lain. Hapus versi lama dulu, lalu pasang lagi. "
                                + "Data aplikasi lama akan ikut hilang.");
            } else if (status != PackageInstaller.STATUS_FAILURE_ABORTED) {
                dialog("Gagal memasang", intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE));
            }
        }
    };

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        list.setPadding(dp(16), dp(16), dp(16), dp(16));
        ScrollView scroll = new ScrollView(this);
        scroll.setFitsSystemWindows(true);
        scroll.addView(list);
        setContentView(scroll);

        IntentFilter filter = new IntentFilter(ACTION_STATUS);
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(installReceiver, filter, Context.RECEIVER_NOT_EXPORTED);
        else registerReceiver(installReceiver, filter);
        refresh();
    }

    @Override
    protected void onResume() {
        super.onResume();
        render();
    }

    @Override
    protected void onDestroy() {
        unregisterReceiver(installReceiver);
        io.shutdownNow();
        super.onDestroy();
    }

    private void refresh() {
        final int gen = ++generation;
        io.execute(() -> {
            List<App> loaded;
            try {
                loaded = parse(get(CATALOG_URL));
            } catch (Exception offline) {
                try (InputStream in = getAssets().open("apps.json")) {
                    loaded = parse(read(in));
                } catch (Exception e) {
                    runOnUiThread(() -> dialog("Katalog rusak", e.getMessage()));
                    return;
                }
            }
            final List<App> result = loaded;
            runOnUiThread(() -> {
                if (gen != generation) return;
                apps.clear();
                apps.addAll(result);
                render();
                for (App app : result) io.execute(() -> fetchRelease(app));
            });
        });
    }

    private static List<App> parse(String json) throws Exception {
        JSONArray array = new JSONArray(json);
        List<App> out = new ArrayList<>();
        for (int i = 0; i < array.length(); i++) {
            JSONObject o = array.getJSONObject(i);
            App app = new App();
            app.name = o.getString("name");
            app.desc = o.optString("desc");
            app.pkg = o.getString("package");
            app.repo = o.getString("repo");
            out.add(app);
        }
        return out;
    }

    private void fetchRelease(App app) {
        String version = null, url = null, notes = null, status = "Belum ada rilis APK";
        try {
            JSONObject release = new JSONObject(get("https://api.github.com/repos/" + app.repo + "/releases/latest"));
            JSONArray assets = release.getJSONArray("assets");
            for (int i = 0; i < assets.length(); i++) {
                JSONObject asset = assets.getJSONObject(i);
                String name = asset.getString("name");
                // utamakan APK non-debug kalau ada lebih dari satu
                if (name.endsWith(".apk") && (url == null || !name.contains("debug"))) {
                    url = asset.getString("browser_download_url");
                }
            }
            if (url != null) {
                version = release.getString("tag_name");
                notes = release.isNull("body") ? "" : release.optString("body");
                status = null;
            }
        } catch (HttpError e) {
            if (e.code == 403 || e.code == 429) status = "Batas GitHub tercapai, coba lagi nanti";
            else if (e.code != 404) status = "Gagal mengecek (" + e.code + ")";
        } catch (Exception e) {
            status = "Tidak ada koneksi";
        }
        final String v = version, u = url, n = notes, s = status;
        runOnUiThread(() -> {
            app.version = v;
            app.apkUrl = u;
            app.notes = n;
            app.status = s;
            render();
        });
    }

    private void render() {
        if (list == null) return;
        list.removeAllViews();
        list.addView(text("NekoLabs Launcher", 24, 0xFFFF9F43));
        Button reload = new Button(this);
        reload.setText("Muat ulang");
        reload.setOnClickListener(v -> {
            for (App app : apps) if (app.progress >= 0) return;
            refresh();
        });
        list.addView(reload);
        for (App app : apps) list.addView(card(app));
    }

    private View card(App app) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(16), dp(12), dp(16), dp(12));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(0xFF1C1C1E);
        bg.setCornerRadius(dp(14));
        card.setBackground(bg);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.topMargin = dp(12);
        card.setLayoutParams(lp);

        String installed = installedVersion(app.pkg);
        card.addView(text(app.name, 18, 0xFFFFFFFF));
        card.addView(text(app.desc, 14, 0xFFB0B0B0));
        String info = installed == null ? "Belum terpasang" : "Terpasang " + installed;
        if (app.version != null) info += " • Rilis " + app.version;
        if (app.status != null) info += " • " + app.status;
        card.addView(text(info, 12, 0xFF8A8A8A));

        LinearLayout buttons = new LinearLayout(this);
        boolean self = app.pkg.equals(getPackageName());
        if (app.progress >= 0) {
            buttons.addView(text("Mengunduh " + app.progress + "%", 14, 0xFFFF9F43));
        } else {
            if (app.apkUrl != null && installed == null) buttons.addView(button("Pasang", () -> install(app)));
            if (app.apkUrl != null && installed != null && Versions.isNewer(app.version, installed)) {
                buttons.addView(button("Update", () -> install(app)));
            }
            if (installed != null && !self) buttons.addView(button("Buka", () -> open(app.pkg)));
            if (app.notes != null && !app.notes.isEmpty()) {
                buttons.addView(button("Catatan", () -> dialog(app.name + " " + app.version, app.notes)));
            }
        }
        card.addView(buttons);
        return card;
    }

    private String installedVersion(String pkg) {
        try {
            PackageInfo info = getPackageManager().getPackageInfo(pkg, 0);
            return info.versionName == null ? "?" : info.versionName;
        } catch (PackageManager.NameNotFoundException e) {
            return null;
        }
    }

    private void open(String pkg) {
        Intent launch = getPackageManager().getLaunchIntentForPackage(pkg);
        if (launch != null) startActivity(launch);
        else toast("Aplikasi ini tidak bisa dibuka langsung");
    }

    private void install(App app) {
        if (!getPackageManager().canRequestPackageInstalls()) {
            toast("Izinkan pemasangan aplikasi, lalu tekan lagi");
            startActivity(new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                    Uri.parse("package:" + getPackageName())));
            return;
        }
        app.progress = 0;
        render();
        final String url = app.apkUrl;
        io.execute(() -> {
            File apk = new File(getCacheDir(), app.pkg + ".apk");
            try {
                download(url, apk, app);
                PackageInfo info = getPackageManager().getPackageArchiveInfo(apk.getPath(), 0);
                if (info == null || !info.packageName.equals(app.pkg)) {
                    throw new IOException("Isi APK tidak cocok dengan " + app.pkg);
                }
                commit(apk);
            } catch (Exception e) {
                runOnUiThread(() -> dialog("Gagal", e.getMessage()));
            } finally {
                apk.delete();
                runOnUiThread(() -> {
                    app.progress = -1;
                    render();
                });
            }
        });
    }

    private void download(String url, File target, App app) throws IOException {
        HttpURLConnection c = connect(url);
        long total = c.getContentLengthLong(), done = 0;
        int shown = 0;
        try (InputStream in = c.getInputStream(); OutputStream out = new FileOutputStream(target)) {
            byte[] buf = new byte[64 * 1024];
            for (int n; (n = in.read(buf)) > 0; ) {
                out.write(buf, 0, n);
                done += n;
                int percent = total > 0 ? (int) (done * 100 / total) : 0;
                if (percent >= shown + 5) {
                    final int p = shown = percent;
                    runOnUiThread(() -> {
                        app.progress = p;
                        render();
                    });
                }
            }
        } finally {
            c.disconnect();
        }
        if (total > 0 && done != total) throw new IOException("Unduhan terputus");
    }

    private void commit(File apk) throws IOException {
        PackageInstaller installer = getPackageManager().getPackageInstaller();
        int id = installer.createSession(
                new PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL));
        try (PackageInstaller.Session session = installer.openSession(id)) {
            try (InputStream in = new FileInputStream(apk);
                 OutputStream out = session.openWrite("app.apk", 0, apk.length())) {
                byte[] buf = new byte[64 * 1024];
                for (int n; (n = in.read(buf)) > 0; ) out.write(buf, 0, n);
                session.fsync(out);
            }
            int flags = PendingIntent.FLAG_UPDATE_CURRENT
                    | (Build.VERSION.SDK_INT >= 31 ? PendingIntent.FLAG_MUTABLE : 0);
            PendingIntent status = PendingIntent.getBroadcast(
                    this, id, new Intent(ACTION_STATUS).setPackage(getPackageName()), flags);
            session.commit(status.getIntentSender());
        } catch (IOException | RuntimeException e) {
            installer.abandonSession(id);
            throw e;
        }
    }

    static final class HttpError extends IOException {
        final int code;

        HttpError(int code) {
            super("Server menjawab " + code);
            this.code = code;
        }
    }

    private static HttpURLConnection connect(String url) throws IOException {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setConnectTimeout(15000);
        c.setReadTimeout(30000);
        c.setRequestProperty("User-Agent", "NekoLabsLauncher");
        int code = c.getResponseCode();
        if (code != 200) {
            c.disconnect();
            throw new HttpError(code);
        }
        return c;
    }

    private static String get(String url) throws IOException {
        HttpURLConnection c = connect(url);
        try (InputStream in = c.getInputStream()) {
            return read(in);
        } finally {
            c.disconnect();
        }
    }

    private static String read(InputStream in) throws IOException {
        java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        for (int n; (n = in.read(buf)) > 0; ) out.write(buf, 0, n);
        return new String(out.toByteArray(), StandardCharsets.UTF_8);
    }

    private TextView text(String value, int sp, int color) {
        TextView t = new TextView(this);
        t.setText(value);
        t.setTextSize(sp);
        t.setTextColor(color);
        return t;
    }

    private Button button(String label, Runnable action) {
        Button b = new Button(this);
        b.setText(label);
        b.setOnClickListener(v -> action.run());
        return b;
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    private void toast(String message) {
        Toast.makeText(this, message, Toast.LENGTH_LONG).show();
    }

    private void dialog(String title, String message) {
        if (isFinishing() || isDestroyed()) return;
        new AlertDialog.Builder(this).setTitle(title).setMessage(message).setPositiveButton("OK", null).show();
    }
}
