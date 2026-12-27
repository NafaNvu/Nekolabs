package nafa.nekolabs.launcher;

import android.app.Activity;
import android.graphics.BitmapFactory;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.Drawable;
import java.util.Collections;
import android.content.res.ColorStateList;
import android.graphics.Typeface;
import android.text.Editable;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.view.Gravity;
import android.widget.EditText;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.ProgressBar;
import java.util.Locale;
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
        String name, desc, pkg, repo, category;
        String version, apkUrl, notes, date, status = "Mengecek rilis…";
        long size;
        boolean link;
        int progress = -1;
    }

    private final ExecutorService io = Executors.newFixedThreadPool(3);
    private final List<App> apps = new ArrayList<>();
    private static final int BG = 0xFF0F1115, SURFACE = 0xFF1A1D24, ACCENT = 0xFFFF9F43;
    private static final int TEXT = 0xFFF2F2F5, MUTED = 0xFF9AA0AB;
    private static final int TAB_APPS = 0, TAB_UPDATES = 1, TAB_INSTALLED = 2;

    private LinearLayout header, content, nav;
    private TextView title;
    private EditText search;
    private HorizontalScrollView chipScroll;
    private LinearLayout chips;
    private ScrollView scroll;
    private int tab = TAB_APPS, listScroll;
    private String query = "", category = "Semua", detail;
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
        buildShell();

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
                for (App app : result) if (!app.link) io.execute(() -> fetchRelease(app));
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
            app.link = "link".equals(o.optString("type"));
            if (app.link) app.status = "Untuk PC";
            app.category = o.optString("category", "Lainnya");
            out.add(app);
        }
        return out;
    }

    private void fetchRelease(App app) {
        String version = null, url = null, notes = null, date = null, status = "Belum ada rilis APK";
        long size = 0;
        try {
            JSONObject release = new JSONObject(get("https://api.github.com/repos/" + app.repo + "/releases/latest"));
            JSONArray assets = release.getJSONArray("assets");
            for (int i = 0; i < assets.length(); i++) {
                JSONObject asset = assets.getJSONObject(i);
                String name = asset.getString("name");
                // utamakan APK non-debug kalau ada lebih dari satu
                if (name.endsWith(".apk") && (url == null || !name.contains("debug"))) {
                    url = asset.getString("browser_download_url");
                    size = asset.optLong("size");
                }
            }
            if (url != null) {
                version = release.getString("tag_name");
                String published = release.optString("published_at");
                date = published.length() >= 10 ? published.substring(0, 10) : null;
                notes = release.isNull("body") ? "" : release.optString("body");
                status = null;
            }
        } catch (HttpError e) {
            if (e.code == 403 || e.code == 429) status = "Batas GitHub tercapai, coba lagi nanti";
            else if (e.code != 404) status = "Gagal mengecek (" + e.code + ")";
        } catch (Exception e) {
            status = "Tidak ada koneksi";
        }
        final String v = version, u = url, n = notes, d = date, s = status;
        final long bytes = size;
        runOnUiThread(() -> {
            app.version = v;
            app.apkUrl = u;
            app.notes = n;
            app.date = d;
            app.size = bytes;
            app.status = s;
            render();
        });
    }

    private void buildShell() {
        LinearLayout root = column();
        root.setBackgroundColor(BG);
        root.setFitsSystemWindows(true);

        header = column();
        header.setPadding(dp(16), dp(12), dp(16), dp(4));
        LinearLayout bar = row();
        title = text("NekoLabs", 28, TEXT);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        bar.addView(title, new LinearLayout.LayoutParams(0, -2, 1));
        ImageView reload = new ImageView(this);
        reload.setImageResource(R.drawable.ic_refresh);
        reload.setColorFilter(TEXT);
        reload.setContentDescription("Muat ulang");
        reload.setBackground(round(SURFACE, 22));
        reload.setPadding(dp(10), dp(10), dp(10), dp(10));
        reload.setOnClickListener(v -> {
            for (App app : apps) if (app.progress >= 0) return;
            refresh();
        });
        bar.addView(reload, new LinearLayout.LayoutParams(dp(44), dp(44)));
        header.addView(bar);

        search = new EditText(this);
        search.setHint("Cari aplikasi");
        search.setSingleLine(true);
        search.setTextSize(15);
        search.setTextColor(TEXT);
        search.setHintTextColor(MUTED);
        search.setBackground(round(SURFACE, 28));
        search.setPadding(dp(20), dp(12), dp(20), dp(12));
        search.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence c, int a, int b, int d) {}
            @Override public void onTextChanged(CharSequence c, int a, int b, int d) {}
            @Override public void afterTextChanged(Editable e) {
                query = e.toString().trim().toLowerCase(Locale.ROOT);
                render();
            }
        });
        header.addView(search, margins(-1, -2, 0, 12, 0, 0));

        chips = row();
        chipScroll = new HorizontalScrollView(this);
        chipScroll.setHorizontalScrollBarEnabled(false);
        chipScroll.addView(chips);
        header.addView(chipScroll, margins(-1, -2, 0, 10, 0, 0));
        root.addView(header);

        content = column();
        content.setPadding(dp(16), dp(4), dp(16), dp(16));
        scroll = new ScrollView(this);
        scroll.addView(content);
        root.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));

        nav = row();
        nav.setBackgroundColor(SURFACE);
        nav.setPadding(dp(8), dp(8), dp(8), dp(8));
        root.addView(nav);
        setContentView(root);
    }

    @Override
    public void onBackPressed() {
        if (detail != null) closeDetail();
        else if (tab != TAB_APPS) selectTab(TAB_APPS);
        else super.onBackPressed();
    }

    private void selectTab(int next) {
        tab = next;
        detail = null;
        render();
        scroll.scrollTo(0, 0);
    }

    private void openDetail(App app) {
        listScroll = scroll.getScrollY();
        detail = app.pkg;
        render();
        scroll.scrollTo(0, 0);
    }

    private void closeDetail() {
        detail = null;
        render();
        scroll.post(() -> scroll.scrollTo(0, listScroll));
    }

    private boolean hasUpdate(App app) {
        String installed = installedVersion(app.pkg);
        return app.apkUrl != null && installed != null && Versions.isNewer(app.version, installed);
    }

    private void render() {
        if (content == null) return;
        content.removeAllViews();
        App selected = null;
        for (App app : apps) if (app.pkg.equals(detail)) selected = app;
        header.setVisibility(selected == null ? View.VISIBLE : View.GONE);
        nav.setVisibility(selected == null ? View.VISIBLE : View.GONE);
        if (selected != null) {
            renderDetail(selected);
            return;
        }
        renderChips();
        renderNav();
        if (tab == TAB_APPS && query.isEmpty() && category.equals("Semua")) renderRecent();
        int shown = 0;
        for (App app : apps) {
            if (!category.equals("Semua") && !category.equals(app.category)) continue;
            if (!query.isEmpty() && !(app.name + " " + app.desc).toLowerCase(Locale.ROOT).contains(query)) continue;
            if (tab == TAB_UPDATES && !hasUpdate(app)) continue;
            if (tab == TAB_INSTALLED && installedVersion(app.pkg) == null) continue;
            content.addView(appRow(app));
            shown++;
        }
        if (shown == 0) {
            String message = apps.isEmpty() ? "Memuat…"
                    : tab == TAB_UPDATES ? "Semua aplikasi sudah terbaru" : "Tidak ada aplikasi";
            TextView empty = text(message, 15, MUTED);
            empty.setGravity(Gravity.CENTER);
            content.addView(empty, margins(-1, -2, 0, 64, 0, 0));
        }
    }

    private void renderChips() {
        chips.removeAllViews();
        List<String> names = new ArrayList<>();
        names.add("Semua");
        for (App app : apps) if (!names.contains(app.category)) names.add(app.category);
        for (String name : names) {
            chips.addView(pill(name, name.equals(category), () -> {
                category = name;
                render();
            }), margins(-2, -2, 0, 0, 8, 0));
        }
    }

    /** Deretan ikon aplikasi yang paling baru dirilis. */
    private void renderRecent() {
        List<App> recent = new ArrayList<>();
        for (App app : apps) if (app.date != null) recent.add(app);
        if (recent.isEmpty()) return;
        Collections.sort(recent, (a, b) -> b.date.compareTo(a.date));
        content.addView(heading("Baru dirilis"), margins(-1, -2, 0, 8, 0, 8));
        LinearLayout strip = row();
        strip.setGravity(Gravity.TOP);
        for (App app : recent) {
            LinearLayout tile = column();
            tile.setGravity(Gravity.CENTER_HORIZONTAL);
            tile.addView(icon(app, 64));
            TextView name = text(app.name, 12, TEXT);
            name.setGravity(Gravity.CENTER);
            name.setMaxLines(2);
            tile.addView(name, margins(-1, -2, 0, 6, 0, 0));
            tile.setOnClickListener(v -> openDetail(app));
            strip.addView(tile, margins(dp(80), -2, 0, 0, 10, 0));
        }
        HorizontalScrollView pane = new HorizontalScrollView(this);
        pane.setHorizontalScrollBarEnabled(false);
        pane.addView(strip);
        content.addView(pane);
        content.addView(heading("Semua aplikasi"), margins(-1, -2, 0, 20, 0, 0));
    }

    private TextView heading(String value) {
        TextView t = text(value, 17, TEXT);
        t.setTypeface(Typeface.DEFAULT_BOLD);
        return t;
    }

    private void renderNav() {
        nav.removeAllViews();
        int updates = 0;
        for (App app : apps) if (hasUpdate(app)) updates++;
        String[] labels = {"Aplikasi", updates > 0 ? "Update (" + updates + ")" : "Update", "Terpasang"};
        int[] icons = {R.drawable.nav_apps, R.drawable.nav_update, R.drawable.nav_installed};
        for (int i = 0; i < labels.length; i++) {
            final int index = i;
            boolean on = tab == i;
            LinearLayout item = column();
            item.setGravity(Gravity.CENTER_HORIZONTAL);
            item.setOnClickListener(v -> selectTab(index));
            ImageView image = new ImageView(this);
            image.setImageResource(icons[i]);
            image.setColorFilter(on ? ACCENT : MUTED);
            image.setPadding(dp(18), dp(4), dp(18), dp(4));
            if (on) image.setBackground(round(0x33FF9F43, 16));
            item.addView(image, new LinearLayout.LayoutParams(dp(60), dp(32)));
            item.addView(text(labels[i], 12, on ? TEXT : MUTED), margins(-2, -2, 0, 4, 0, 0));
            nav.addView(item, new LinearLayout.LayoutParams(0, -2, 1));
        }
    }

    private View appRow(App app) {
        LinearLayout item = column();
        item.setPadding(0, dp(12), 0, dp(12));
        item.setOnClickListener(v -> openDetail(app));

        LinearLayout line = row();
        line.addView(icon(app, 56));
        LinearLayout labels = column();
        labels.addView(heading(app.name));
        TextView desc = text(app.desc, 13, MUTED);
        desc.setMaxLines(2);
        desc.setEllipsize(TextUtils.TruncateAt.END);
        labels.addView(desc);
        String info = app.version != null ? app.version + " • " + size(app.size) : app.status;
        labels.addView(text(info == null ? "" : info, 12, MUTED));
        LinearLayout.LayoutParams middle = new LinearLayout.LayoutParams(0, -2, 1);
        middle.setMargins(dp(14), 0, dp(10), 0);
        line.addView(labels, middle);

        if (app.progress < 0) {
            TextView action = mainAction(app);
            if (action == null) {
                // selalu tampilkan sesuatu di kanan supaya tombol tidak terlihat hilang
                boolean installed = installedVersion(app.pkg) != null;
                action = text(installed ? "Terpasang" : "Belum rilis", 12, MUTED);
            }
            line.addView(action);
        }
        item.addView(line);
        if (app.progress >= 0) item.addView(progress(app), margins(-1, -2, 0, 8, 0, 0));
        return item;
    }

    /** Tombol utama: Update, Pasang, atau Buka. Null kalau belum ada yang bisa dilakukan. */
    private TextView mainAction(App app) {
        if (app.link) return pill("Lihat", false, () -> browse(app));
        if (hasUpdate(app)) return pill("Update", true, () -> install(app));
        if (installedVersion(app.pkg) != null) {
            return app.pkg.equals(getPackageName()) ? null : pill("Buka", false, () -> open(app.pkg));
        }
        return app.apkUrl == null ? null : pill("Pasang", true, () -> install(app));
    }

    private void renderDetail(App app) {
        String installed = installedVersion(app.pkg);
        content.addView(pill("‹ Kembali", false, this::closeDetail), margins(-2, -2, 0, 8, 0, 16));

        LinearLayout head = row();
        head.addView(icon(app, 80));
        LinearLayout labels = column();
        TextView name = text(app.name, 22, TEXT);
        name.setTypeface(Typeface.DEFAULT_BOLD);
        labels.addView(name);
        labels.addView(text("NekoLabs", 14, ACCENT));
        labels.addView(text(app.category, 13, MUTED));
        LinearLayout.LayoutParams side = new LinearLayout.LayoutParams(0, -2, 1);
        side.setMargins(dp(16), 0, 0, 0);
        head.addView(labels, side);
        content.addView(head);

        if (app.progress >= 0) {
            content.addView(progress(app), margins(-1, -2, 0, 20, 0, 0));
        } else {
            LinearLayout actions = row();
            TextView main = mainAction(app);
            if (main != null && !app.link) addWide(actions, main);
            // saat ada update, aplikasi lama tetap bisa dibuka
            if (hasUpdate(app) && !app.pkg.equals(getPackageName())) {
                addWide(actions, pill("Buka", false, () -> open(app.pkg)));
            }
            if (installed != null && !app.pkg.equals(getPackageName())) {
                addWide(actions, pill("Copot", false, () -> startActivity(
                        new Intent(Intent.ACTION_DELETE, Uri.parse("package:" + app.pkg)))));
            }
            content.addView(actions, margins(-1, -2, 0, 20, 0, 0));
        }

        section("Tentang", app.desc);
        if (app.link) {
            content.addView(pill("Buka halaman proyek", true, () -> browse(app)), margins(-1, -2, 0, 12, 0, 0));
            return;
        }
        if (app.notes != null && !app.notes.isEmpty()) section("Yang baru", app.notes);
        String info = "Versi terbaru: " + (app.version == null ? app.status : app.version)
                + "\nTerpasang: " + (installed == null ? "belum" : installed)
                + (app.version == null ? "" : "\nUkuran: " + size(app.size))
                + (app.date == null ? "" : "\nDirilis: " + app.date)
                + "\nPaket: " + app.pkg;
        section("Informasi", info);
        content.addView(pill("Lihat kode sumber", false, () -> browse(app)), margins(-1, -2, 0, 12, 0, 0));
    }

    private void browse(App app) {
        startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse("https://github.com/" + app.repo)));
    }

    private void addWide(LinearLayout parent, TextView button) {
        button.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, -2, 1);
        lp.setMargins(dp(4), 0, dp(4), 0);
        parent.addView(button, lp);
    }

    private void section(String heading, String body) {
        LinearLayout card = column();
        card.setBackground(round(SURFACE, 18));
        card.setPadding(dp(16), dp(14), dp(16), dp(14));
        TextView h = text(heading, 15, TEXT);
        h.setTypeface(Typeface.DEFAULT_BOLD);
        card.addView(h);
        card.addView(text(body, 14, MUTED), margins(-1, -2, 0, 6, 0, 0));
        content.addView(card, margins(-1, -2, 0, 12, 0, 0));
    }

    /** Ikon bawaan launcher, lalu ikon aplikasi terpasang, terakhir huruf awal nama. */
    private View icon(App app, int size) {
        Drawable picture = null;
        try (InputStream in = getAssets().open("icons/" + app.pkg + ".png")) {
            picture = new BitmapDrawable(getResources(), BitmapFactory.decodeStream(in));
        } catch (IOException bundledMissing) {
            try {
                picture = getPackageManager().getApplicationIcon(app.pkg);
            } catch (PackageManager.NameNotFoundException notInstalled) {
                // pakai huruf
            }
        }
        View view;
        if (picture != null) {
            ImageView image = new ImageView(this);
            image.setImageDrawable(picture);
            image.setBackground(round(SURFACE, size / 4));
            image.setClipToOutline(true);
            view = image;
        } else {
            TextView letter = text(app.name.isEmpty() ? "?" : app.name.substring(0, 1), size / 2, 0xFFFFFFFF);
            letter.setGravity(Gravity.CENTER);
            letter.setBackground(round(0xFF5B8DEF, size / 4));
            view = letter;
        }
        view.setLayoutParams(new LinearLayout.LayoutParams(dp(size), dp(size)));
        return view;
    }

    private View progress(App app) {
        LinearLayout box = column();
        ProgressBar bar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        bar.setProgressTintList(ColorStateList.valueOf(ACCENT));
        bar.setIndeterminate(app.progress >= 100);
        bar.setProgress(app.progress);
        box.addView(bar, new LinearLayout.LayoutParams(-1, -2));
        box.addView(text(app.progress >= 100 ? "Menyiapkan pemasangan…" : "Mengunduh " + app.progress + "%", 12, MUTED));
        return box;
    }

    private static String size(long bytes) {
        return bytes < 1048576 ? Math.max(1, bytes / 1024) + " KB"
                : String.format(Locale.ROOT, "%.1f MB", bytes / 1048576.0);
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

    private TextView pill(String label, boolean filled, Runnable action) {
        TextView b = text(label, 13, filled ? 0xFF1A1206 : TEXT);
        b.setTypeface(Typeface.DEFAULT_BOLD);
        b.setBackground(round(filled ? ACCENT : 0xFF2A2E38, 20));
        b.setPadding(dp(16), dp(8), dp(16), dp(8));
        b.setOnClickListener(v -> action.run());
        return b;
    }

    private GradientDrawable round(int color, int radius) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(color);
        d.setCornerRadius(dp(radius));
        return d;
    }

    private LinearLayout column() {
        LinearLayout l = new LinearLayout(this);
        l.setOrientation(LinearLayout.VERTICAL);
        return l;
    }

    private LinearLayout row() {
        LinearLayout l = new LinearLayout(this);
        l.setGravity(Gravity.CENTER_VERTICAL);
        return l;
    }

    private LinearLayout.LayoutParams margins(int w, int h, int left, int top, int right, int bottom) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(w, h);
        lp.setMargins(dp(left), dp(top), dp(right), dp(bottom));
        return lp;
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
