package org.qiyuan.community.telemetry;

import android.content.Context;
import android.content.SharedPreferences;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.os.Handler;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.atomic.AtomicBoolean;

import javax.net.ssl.SSLParameters;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.SSLSocketFactory;

/** Persistent FIFO uploader. A row is deleted only after a 2xx server response. */
final class TelemetryUploader {
    private static final long UPLOAD_GAP_MS = 2100L; // server accepts 30 events/minute
    private static final long OFFLINE_RECHECK_MS = 30000L;
    private static final long MAX_RETRY_MS = 300000L;
    private static final int ATTEMPT_LOG_LIMIT = 25;

    private final Context context;
    private final Handler main;
    private final Runnable changed;
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final AtomicBoolean drainQueued = new AtomicBoolean(false);
    private final UploadQueue queue;
    private final ConnectivityManager connectivity;
    private final ConnectivityManager.NetworkCallback networkCallback;

    private volatile boolean occupied, closed;
    private volatile long generation;
    private volatile java.net.Socket socket;
    private volatile String status = "Отправка выключена";
    private volatile long lastSuccess;
    private DeviceIdentity identity;
    private volatile Runnable activeTimeout;
    private long retryDelayMs = 5000L; // worker thread only
    private long nextAllowedAt;        // worker thread only

    private final Runnable retryTask = this::submitDrain;

    TelemetryUploader(Context c, Handler h, Runnable cb) {
        context = c.getApplicationContext();
        main = h;
        changed = cb;
        queue = new UploadQueue(context);
        lastSuccess = prefs().getLong("last_success", 0L);
        connectivity = (ConnectivityManager) context.getSystemService(Context.CONNECTIVITY_SERVICE);
        networkCallback = new ConnectivityManager.NetworkCallback() {
            @Override public void onAvailable(Network network) {
                main.post(() -> {
                    if (hasValidatedNetwork()) {
                        updateQueuedStatus();
                        requestDrain(0);
                    }
                });
            }

            @Override public void onCapabilitiesChanged(Network network, NetworkCapabilities caps) {
                boolean ready = caps != null
                        && caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                        && caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED);
                main.post(() -> {
                    if (ready) {
                        updateQueuedStatus();
                        requestDrain(0);
                    }
                });
            }

            @Override public void onLost(Network network) {
                main.post(() -> {
                    if (!hasValidatedNetwork()) {
                        closeSocket();
                        updateQueuedStatus();
                    }
                });
            }
        };
        try {
            if (connectivity != null) connectivity.registerDefaultNetworkCallback(networkCallback);
        } catch (RuntimeException ignored) {
            // Periodic retries still work if the platform refuses network callbacks.
        }
        requestDrain(0);
    }

    private SharedPreferences prefs() {
        return context.getSharedPreferences("upload", Context.MODE_PRIVATE);
    }

    boolean busy() { return occupied; }
    boolean enabled() { return prefs().getBoolean("enabled", false); }

    static URL endpoint(String value) throws Exception {
        URL u = new URL(value);
        if (!"https".equals(u.getProtocol()) || u.getUserInfo() != null
                || u.getQuery() != null || u.getRef() != null
                || !"/v1/ingest".equals(u.getPath()) || u.getHost().isEmpty()
                || value.length() > 300) {
            throw new IllegalArgumentException("HTTPS /v1/ingest required");
        }
        return u;
    }

    void configure(String address, boolean enabled) throws Exception {
        if (enabled || !address.isEmpty()) endpoint(address);
        cancel();
        prefs().edit().putString("endpoint", address).putBoolean("enabled", enabled).apply();
        status = enabled
                ? "Синхронизация включена · проверяю очередь"
                : "Отправка выключена · очередь сохранена";
        publish();
        if (enabled) requestDrain(0);
    }

    JSONObject state() throws Exception {
        UploadQueue.Stats stats = queue.stats();
        return new JSONObject()
                .put("enabled", enabled())
                .put("endpoint", prefs().getString("endpoint", ""))
                .put("status", status)
                .put("last_success", lastSuccess)
                .put("busy", occupied)
                .put("network_available", hasValidatedNetwork())
                .put("queue_count", stats.count)
                .put("queue_bytes", stats.bytes)
                .put("oldest_queued_at", stats.oldestCreatedAt)
                .put("recent_attempts", recentAttempts());
    }

    void export(java.util.function.Consumer<String> callback) {
        if (occupied || closed) {
            callback.accept(null);
            return;
        }
        occupied = true;
        try {
            worker.execute(() -> {
                String data = null;
                try {
                    if (identity == null) identity = new DeviceIdentity();
                    data = identity.export();
                } catch (Exception ignored) {
                } finally {
                    occupied = false;
                }
                final String result = data;
                main.post(() -> {
                    if (!closed) callback.accept(result);
                });
            });
        } catch (RejectedExecutionException e) {
            occupied = false;
            callback.accept(null);
        }
    }

    void sendNow() {
        if (closed) return;
        if (!enabled()) {
            status = "Отправка выключена · включи её в настройках";
            publish();
            return;
        }
        try {
            worker.execute(() -> {
                if (closed || !enabled()) return;
                retryDelayMs = 5000L;
                nextAllowedAt = 0L;
                try {
                    status = queue.stats().count == 0
                            ? "Очередь отправки пуста"
                            : "Запускаю отправку очереди…";
                } catch (RuntimeException e) {
                    status = "Не удалось прочитать очередь синхронизации";
                }
                publish();
                requestDrain(0);
            });
        } catch (RejectedExecutionException ignored) {
        }
    }

    /** Persist first; network availability only controls when the FIFO is drained. */
    void send(JSONObject event, int deadlineMs) {
        if (!enabled() || closed) return;
        try {
            queue.enqueue(new JSONObject(event.toString()), deadlineMs);
            UploadQueue.Stats stats = queue.stats();
            status = hasValidatedNetwork()
                    ? "Снимок в очереди · ожидает отправки: " + stats.count
                    : "Нет интернета · сохранено в очереди: " + stats.count;
            publish();
            requestDrain(0);
        } catch (Exception e) {
            status = e.getMessage() != null && e.getMessage().contains("очередь заполнена")
                    ? e.getMessage()
                    : "Не удалось сохранить снимок в локальную очередь";
            publish();
        }
    }

    private boolean hasValidatedNetwork() {
        if (connectivity == null) return false;
        try {
            Network active = connectivity.getActiveNetwork();
            if (active == null) return false;
            NetworkCapabilities caps = connectivity.getNetworkCapabilities(active);
            return caps != null
                    && caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                    && caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED);
        } catch (RuntimeException ignored) {
            return false;
        }
    }

    private void updateQueuedStatus() {
        try {
            UploadQueue.Stats stats = queue.stats();
            if (!enabled()) {
                status = stats.count == 0 ? "Отправка выключена"
                        : "Отправка выключена · в очереди: " + stats.count;
            } else if (!hasValidatedNetwork()) {
                status = stats.count == 0 ? "Нет проверенного интернет-соединения"
                        : "Нет интернета · в очереди: " + stats.count;
            } else if (stats.count > 0 && !occupied) {
                status = "Ожидает синхронизации: " + stats.count;
            }
        } catch (RuntimeException ignored) {
            status = "Не удалось прочитать локальную очередь";
        }
        publish();
    }

    private void requestDrain(long delayMs) {
        if (closed) return;
        main.removeCallbacks(retryTask);
        if (delayMs <= 0) main.post(retryTask);
        else main.postDelayed(retryTask, delayMs);
    }

    private void submitDrain() {
        if (closed || !enabled() || !drainQueued.compareAndSet(false, true)) return;
        try {
            worker.execute(() -> {
                drainQueued.set(false);
                drainOne();
            });
        } catch (RejectedExecutionException e) {
            drainQueued.set(false);
        }
    }

    /** Upload one row only, then pace the next request under the server's per-device rate limit. */
    private void drainOne() {
        if (closed || !enabled()) {
            updateQueuedStatus();
            return;
        }

        long wait = nextAllowedAt - android.os.SystemClock.elapsedRealtime();
        if (wait > 0) {
            requestDrain(wait);
            return;
        }

        UploadQueue.Item item;
        try {
            item = queue.first();
        } catch (RuntimeException e) {
            status = "Не удалось прочитать очередь синхронизации";
            publish();
            requestDrain(MAX_RETRY_MS);
            return;
        }
        if (item == null) {
            status = "Синхронизация завершена";
            publish();
            return;
        }
        if (!hasValidatedNetwork()) {
            status = "Нет интернета · в очереди: " + queue.stats().count;
            publish();
            requestDrain(OFFLINE_RECHECK_MS);
            return;
        }

        final long ticket = ++generation;
        occupied = true;
        status = "Передача накопленных данных…";
        publish();

        Runnable timeout = () -> {
            if (generation == ticket) {
                generation++;
                closeSocket();
                status = "Таймаут · снимок сохранён в очереди";
                publish();
            }
        };
        activeTimeout = timeout;
        main.postDelayed(timeout, item.deadlineMs);

        Attempt result = post(item, ticket);

        main.removeCallbacks(timeout);
        if (activeTimeout == timeout) activeTimeout = null;
        occupied = false;

        if (closed) return;
        if (result.code >= 200 && result.code < 300 && generation == ticket) {
            try {
                queue.remove(item.id);
                lastSuccess = System.currentTimeMillis();
                prefs().edit().putLong("last_success", lastSuccess).apply();
                retryDelayMs = 5000L;
                nextAllowedAt = android.os.SystemClock.elapsedRealtime() + UPLOAD_GAP_MS;
                UploadQueue.Stats remaining = queue.stats();
                status = remaining.count == 0
                        ? "Синхронизация завершена · сервер принял все снимки"
                        : "Передано · осталось в очереди: " + remaining.count;
                recordAttempt(item, result, remaining.count);
                publish();
                if (remaining.count > 0) requestDrain(UPLOAD_GAP_MS);
            } catch (RuntimeException e) {
                // Leave the row in place. The server will idempotently acknowledge it on retry.
                status = "Сервер ответил, подтверждение сохранения будет повторено";
                publish();
                requestDrain(5000L);
            }
            return;
        }

        String error = result.message == null ? "network_error" : result.message;
        try { queue.failed(item.id, error); } catch (RuntimeException ignored) {}
        UploadQueue.Stats stats;
        try { stats = queue.stats(); } catch (RuntimeException e) { stats = new UploadQueue.Stats(1, 0, 0); }

        recordAttempt(item, result, stats.count);

        if (result.code == 429) {
            status = "Сервер ограничил скорость · очередь сохранена: " + stats.count;
            retryDelayMs = 60000L;
        } else if (result.code == 0 || result.code == 408 || result.code >= 500) {
            status = hasValidatedNetwork()
                    ? "Ошибка связи с сервером · очередь сохранена: " + stats.count
                    : "Нет интернета · очередь сохранена: " + stats.count;
            retryDelayMs = Math.min(MAX_RETRY_MS, Math.max(5000L, retryDelayMs * 2));
        } else {
            // Do not discard a 4xx packet. Keep the FIFO intact and retry slowly
            // after a server/configuration correction.
            status = "HTTP " + result.code + " · очередь сохранена: " + stats.count;
            retryDelayMs = MAX_RETRY_MS;
        }
        nextAllowedAt = android.os.SystemClock.elapsedRealtime() + retryDelayMs;
        publish();
        requestDrain(retryDelayMs);
    }

    private org.json.JSONArray recentAttempts() {
        try {
            String saved = prefs().getString("recent_attempts", "[]");
            return new org.json.JSONArray(saved);
        } catch (Exception ignored) {
            return new org.json.JSONArray();
        }
    }

    private void recordAttempt(UploadQueue.Item item, Attempt result, int queueCount) {
        org.json.JSONArray attempts = recentAttempts();
        org.json.JSONObject entry = new org.json.JSONObject();
        try {
            entry.put("at", System.currentTimeMillis())
                    .put("code", result.code)
                    .put("attempt", item.attempts + 1)
                    .put("queue_count", queueCount);
            if (result.code == 0) entry.put("error", errorCategory(result.message));
            attempts.put(entry);
            while (attempts.length() > ATTEMPT_LOG_LIMIT) attempts.remove(0);
            prefs().edit().putString("recent_attempts", attempts.toString()).apply();
        } catch (Exception ignored) {
        }
    }

    private static String errorCategory(String message) {
        if (message == null || message.isEmpty()) return "network_error";
        int separator = message.indexOf(':');
        String category = separator < 0 ? message : message.substring(0, separator);
        return category.matches("[A-Za-z]{1,48}") ? category : "network_error";
    }

    private static final class Attempt {
        final int code;
        final String message;
        Attempt(int code, String message) { this.code = code; this.message = message; }
    }

    private Attempt post(UploadQueue.Item item, long ticket) {
        try {
            if (identity == null) identity = new DeviceIdentity();

            JSONObject packet = new JSONObject(item.payload);
            long now = System.currentTimeMillis() / 1000L;
            packet.put("iss", identity.deviceId)
                    .put("aud", "qiyuan-telemetry-ingest-v1")
                    .put("jti", item.jti)
                    .put("iat", now)
                    .put("exp", now + 120);

            byte[] body = identity.sign(packet).getBytes(StandardCharsets.US_ASCII);
            if (body.length > 512 * 1024) throw new IOException("size");
            String address = prefs().getString("endpoint", "");
            URL u = endpoint(address);
            InetAddress ip = InetAddress.getByName(u.getHost());
            check(ticket);

            int port = u.getPort() < 0 ? 443 : u.getPort();
            java.net.Socket raw = new java.net.Socket();
            socket = raw;
            check(ticket);
            raw.connect(new InetSocketAddress(ip, port), item.deadlineMs);
            check(ticket);

            SSLSocket ssl = (SSLSocket) ((SSLSocketFactory) SSLSocketFactory.getDefault())
                    .createSocket(raw, u.getHost(), port, true);
            socket = ssl;
            SSLParameters parameters = ssl.getSSLParameters();
            parameters.setEndpointIdentificationAlgorithm("HTTPS");
            ssl.setSSLParameters(parameters);
            ssl.setSoTimeout(item.deadlineMs);
            check(ticket);
            ssl.startHandshake();
            check(ticket);

            String host = u.getHost() + (port == 443 ? "" : ":" + port);
            byte[] head = ("POST /v1/ingest HTTP/1.1\r\nHost: " + host
                    + "\r\nContent-Type: application/jose\r\nContent-Length: " + body.length
                    + "\r\nConnection: close\r\n\r\n").getBytes(StandardCharsets.US_ASCII);
            OutputStream out = ssl.getOutputStream();
            out.write(head);
            out.write(body);
            out.flush();
            check(ticket);

            InputStream in = ssl.getInputStream();
            ByteArrayOutputStream line = new ByteArrayOutputStream();
            for (int i = 0; i < 1024; i++) {
                int b = in.read();
                if (b < 0) throw new EOFException();
                if (b == '\n') break;
                line.write(b);
            }
            String first = line.toString("US-ASCII");
            if (!first.matches("HTTP/1\\.[01] [0-9]{3} .*\\r")) throw new IOException("response");
            int code = Integer.parseInt(first.substring(9, 12));
            return new Attempt(code, "HTTP " + code);
        } catch (Exception e) {
            String message = e.getClass().getSimpleName();
            if (e.getMessage() != null && !e.getMessage().isEmpty()) message += ": " + e.getMessage();
            return new Attempt(0, message);
        } finally {
            closeSocket();
        }
    }

    private void check(long ticket) throws IOException {
        if (closed || generation != ticket) throw new IOException("cancelled");
    }

    private void closeSocket() {
        java.net.Socket s = socket;
        socket = null;
        if (s != null) try { s.close(); } catch (IOException ignored) {}
    }

    private void publish() {
        if (closed) return;
        main.post(() -> { if (!closed) changed.run(); });
    }

    void cancel() {
        generation++;
        Runnable timeout = activeTimeout;
        activeTimeout = null;
        if (timeout != null) main.removeCallbacks(timeout);
        closeSocket();
        if (occupied) {
            status = "Передача прервана · снимки сохранены в очереди";
            publish();
        }
    }

    void close() {
        closed = true;
        cancel();
        main.removeCallbacks(retryTask);
        if (connectivity != null) {
            try { connectivity.unregisterNetworkCallback(networkCallback); }
            catch (RuntimeException ignored) {}
        }
        worker.shutdownNow();
        try { worker.awaitTermination(500, java.util.concurrent.TimeUnit.MILLISECONDS); }
        catch (InterruptedException e) { Thread.currentThread().interrupt(); }
        queue.close();
    }
}
