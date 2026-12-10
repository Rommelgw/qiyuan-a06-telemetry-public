package org.qiyuan.community.telemetry;

import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.provider.Settings;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.net.URL;
import java.net.URLConnection;
import java.security.MessageDigest;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import javax.net.ssl.HttpsURLConnection;
import org.json.JSONObject;

final class UpdateManager implements AutoCloseable {
    private static final String MANIFEST_URL = "https://info.n0d3.lol/a06-update/manifest.json";
    private static final String HOST = "info.n0d3.lol";
    private static final String PATH_PREFIX = "/a06-update/";
    private static final long MAX_MANIFEST_BYTES = 32 * 1024L;
    private static final long MAX_APK_BYTES = 200L * 1024L * 1024L;
    private static final int CONNECT_TIMEOUT_MS = 10_000;
    private static final int READ_TIMEOUT_MS = 30_000;

    interface Listener {
        void status(String text);
        void available(String versionName, String notes);
        void progress(long received, long total);
        void ready(String versionName);
        void failed(String text);
        void launchInstaller(Intent intent);
    }

    private final Context context;
    private final Listener listener;
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final AtomicBoolean busy = new AtomicBoolean();
    private volatile Release release;

    UpdateManager(Context context, Listener listener) {
        this.context = context.getApplicationContext();
        this.listener = listener;
    }

    void check() {
        if (!busy.compareAndSet(false, true)) return;
        listener.status("Проверяю обновления…");
        worker.execute(() -> {
            try {
                Release found = loadRelease();
                if (found.versionCode <= installedVersionCode()) {
                    release = null;
                    listener.status("Установлена актуальная версия.");
                } else {
                    release = found;
                    listener.available(found.versionName, found.notes);
                    listener.status("Доступна версия " + found.versionName + ".");
                }
            } catch (Exception ignored) {
                release = null;
                listener.status("Не удалось проверить обновления. Проверь подключение к интернету.");
            } finally {
                busy.set(false);
            }
        });
    }

    void download() {
        Release candidate = release;
        if (candidate == null) {
            listener.status("Сначала проверь наличие обновления.");
            return;
        }
        if (!busy.compareAndSet(false, true)) return;
        listener.status("Загружаю обновление…");
        listener.progress(0, candidate.apkBytes);
        worker.execute(() -> {
            boolean completed = false;
            try {
                File apk = download(candidate);
                verifyArchive(apk, candidate);
                completed = true;
            } catch (Exception ignored) {
                UpdateFileProvider.apkFile(context).delete();
                listener.failed("Не удалось загрузить обновление. Файл не сохранён.");
            } finally {
                busy.set(false);
            }
            if (completed) {
                listener.ready(candidate.versionName);
                listener.status("Версия " + candidate.versionName + " загружена. Открываю системную установку Android.");
            }
        });
    }

    void install() {
        Release candidate = release;
        File apk = UpdateFileProvider.apkFile(context);
        if (candidate == null || !apk.isFile()) {
            listener.failed("Не удалось подготовить установку. Загрузи обновление заново.");
            return;
        }
        if (!busy.compareAndSet(false, true)) return;
        listener.status("Проверяю загруженный файл…");
        worker.execute(() -> {
            try {
                verifyArchive(apk, candidate);
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !context.getPackageManager().canRequestPackageInstalls()) {
                    Intent settings = new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                            Uri.parse("package:" + context.getPackageName()));
                    settings.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                    listener.launchInstaller(settings);
                } else {
                    Intent installer = new Intent(Intent.ACTION_VIEW)
                            .setDataAndType(UpdateFileProvider.apkUri(), "application/vnd.android.package-archive")
                            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK);
                    listener.launchInstaller(installer);
                }
            } catch (Exception ignored) {
                listener.failed("Не удалось открыть системную установку. Загрузи обновление заново.");
            } finally {
                busy.set(false);
            }
        });
    }

    @Override public void close() {
        worker.shutdownNow();
    }

    private Release loadRelease() throws Exception {
        byte[] body = readUrl(new URL(MANIFEST_URL), MAX_MANIFEST_BYTES);
        JSONObject json = new JSONObject(new String(body, java.nio.charset.StandardCharsets.UTF_8));
        long versionCode = json.getLong("version_code");
        String versionName = bounded(json.getString("version_name"), 64);
        String apkUrl = bounded(json.getString("apk_url"), 512);
        long apkBytes = json.getLong("apk_bytes");
        String sha256 = bounded(json.getString("sha256"), 64).toLowerCase(Locale.ROOT);
        String notes = json.optString("release_notes", "");
        if (versionCode < 1 || apkBytes < 1 || apkBytes > MAX_APK_BYTES || !sha256.matches("[0-9a-f]{64}")) {
            throw new IOException("Invalid release metadata");
        }
        if (notes.length() > 4_000) throw new IOException("Release notes too long");
        validateApkUrl(apkUrl);
        return new Release(versionCode, versionName, new URL(apkUrl), apkBytes, sha256, notes);
    }

    private File download(Release candidate) throws Exception {
        File destination = UpdateFileProvider.apkFile(context);
        File temporary = new File(context.getCacheDir(), "a06-update.apk.part");
        destination.delete();
        temporary.delete();
        HttpURLConnection connection = connection(candidate.apkUrl);
        try {
            if (connection.getResponseCode() != HttpURLConnection.HTTP_OK) throw new IOException("Download failed");
            long length = connection.getContentLengthLong();
            if (length != candidate.apkBytes) throw new IOException("Unexpected APK size");
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            long received = 0;
            long reported = 0;
            try (InputStream input = connection.getInputStream(); FileOutputStream output = new FileOutputStream(temporary)) {
                byte[] buffer = new byte[32 * 1024];
                for (int read; (read = input.read(buffer)) != -1;) {
                    received += read;
                    if (received > candidate.apkBytes) throw new IOException("APK exceeds expected size");
                    digest.update(buffer, 0, read);
                    output.write(buffer, 0, read);
                    if (received - reported >= 256 * 1024 || received == candidate.apkBytes) {
                        reported = received;
                        listener.progress(received, candidate.apkBytes);
                    }
                }
            }
            if (received != candidate.apkBytes || !hex(digest.digest()).equals(candidate.sha256)) {
                throw new IOException("APK verification failed");
            }
            if (!temporary.renameTo(destination)) throw new IOException("Cannot save APK");
            return destination;
        } finally {
            connection.disconnect();
            temporary.delete();
        }
    }

    private void verifyArchive(File apk, Release candidate) throws IOException {
        PackageInfo archive = context.getPackageManager().getPackageArchiveInfo(apk.getAbsolutePath(), 0);
        if (archive == null || !context.getPackageName().equals(archive.packageName)
                || versionCode(archive) != candidate.versionCode || candidate.versionCode <= installedVersionCode()) {
            throw new IOException("Unexpected APK");
        }
        try (InputStream input = new FileInputStream(apk)) {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] buffer = new byte[32 * 1024];
            for (int read; (read = input.read(buffer)) != -1;) digest.update(buffer, 0, read);
            if (!hex(digest.digest()).equals(candidate.sha256)) throw new IOException("APK changed");
        } catch (java.security.GeneralSecurityException e) {
            throw new IOException("SHA-256 unavailable", e);
        }
    }

    private long installedVersionCode() throws IOException {
        try {
            return versionCode(context.getPackageManager().getPackageInfo(context.getPackageName(), 0));
        } catch (PackageManager.NameNotFoundException e) {
            throw new IOException("Installed package unavailable", e);
        }
    }

    private static long versionCode(PackageInfo info) {
        return Build.VERSION.SDK_INT >= 28 ? info.getLongVersionCode() : info.versionCode;
    }

    private static HttpURLConnection connection(URL url) throws IOException {
        URLConnection raw = url.openConnection();
        if (!(raw instanceof HttpsURLConnection)) throw new IOException("HTTPS required");
        HttpsURLConnection connection = (HttpsURLConnection) raw;
        connection.setInstanceFollowRedirects(false);
        connection.setConnectTimeout(CONNECT_TIMEOUT_MS);
        connection.setReadTimeout(READ_TIMEOUT_MS);
        connection.setUseCaches(false);
        return connection;
    }

    private static byte[] readUrl(URL url, long limit) throws IOException {
        HttpURLConnection connection = connection(url);
        try {
            if (connection.getResponseCode() != HttpURLConnection.HTTP_OK) throw new IOException("Manifest unavailable");
            long length = connection.getContentLengthLong();
            if (length < 1 || length > limit) throw new IOException("Manifest size");
            try (InputStream input = connection.getInputStream(); ByteArrayOutputStream output = new ByteArrayOutputStream((int) length)) {
                byte[] buffer = new byte[4096];
                for (int read; (read = input.read(buffer)) != -1;) {
                    if (output.size() + read > limit) throw new IOException("Manifest too large");
                    output.write(buffer, 0, read);
                }
                return output.toByteArray();
            }
        } finally {
            connection.disconnect();
        }
    }

    private static void validateApkUrl(String value) throws Exception {
        URI uri = new URI(value);
        String host = uri.getHost();
        if (!"https".equalsIgnoreCase(uri.getScheme()) || host == null || !HOST.equalsIgnoreCase(host)
                || (uri.getPort() != -1 && uri.getPort() != 443) || uri.getRawQuery() != null || uri.getRawFragment() != null
                || uri.getUserInfo() != null || !uri.getPath().startsWith(PATH_PREFIX) || !uri.getPath().endsWith(".apk")
                || uri.normalize().getPath().contains("..")) {
            throw new IOException("Unexpected APK location");
        }
    }

    private static String bounded(String value, int limit) throws IOException {
        if (value == null || value.isEmpty() || value.length() > limit) throw new IOException("Invalid release text");
        return value;
    }

    private static String hex(byte[] value) {
        StringBuilder text = new StringBuilder(value.length * 2);
        for (byte b : value) text.append(String.format(Locale.ROOT, "%02x", b & 0xff));
        return text.toString();
    }

    private static final class Release {
        final long versionCode;
        final String versionName;
        final URL apkUrl;
        final long apkBytes;
        final String sha256;
        final String notes;

        Release(long versionCode, String versionName, URL apkUrl, long apkBytes, String sha256, String notes) {
            this.versionCode = versionCode;
            this.versionName = versionName;
            this.apkUrl = apkUrl;
            this.apkBytes = apkBytes;
            this.sha256 = sha256;
            this.notes = notes;
        }
    }
}
