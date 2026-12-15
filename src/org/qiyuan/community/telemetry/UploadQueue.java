package org.qiyuan.community.telemetry;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.UUID;

/**
 * Durable, app-private outbox for telemetry events.
 * Rows are removed only after the ingest server confirms durable storage with HTTP 204.
 */
final class UploadQueue extends SQLiteOpenHelper {
    private static final String DATABASE = "telemetry_upload_queue.db";
    private static final int VERSION = 2;

    static final int MAX_ROWS = 10000;
    static final long MAX_BYTES = 256L * 1024L * 1024L;
    static final int MAX_EVENT_BYTES = 360 * 1024;
    private static final int MAX_FAILURE_DETAILS = 20;

    static final class Item {
        final long id;
        final String jti;
        final String payload;
        final int deadlineMs;
        final int attempts;

        Item(long id, String jti, String payload, int deadlineMs, int attempts) {
            this.id = id;
            this.jti = jti;
            this.payload = payload;
            this.deadlineMs = deadlineMs;
            this.attempts = attempts;
        }
    }

    static final class Stats {
        final int count;
        final long bytes;
        final long oldestCreatedAt;

        Stats(int count, long bytes, long oldestCreatedAt) {
            this.count = count;
            this.bytes = bytes;
            this.oldestCreatedAt = oldestCreatedAt;
        }
    }

    UploadQueue(Context context) {
        super(context.getApplicationContext(), DATABASE, null, VERSION);
    }

    @Override public void onCreate(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE upload_queue (" +
                "_id INTEGER PRIMARY KEY AUTOINCREMENT," +
                "jti TEXT NOT NULL UNIQUE," +
                "payload TEXT NOT NULL," +
                "created_at INTEGER NOT NULL," +
                "payload_bytes INTEGER NOT NULL," +
                "deadline_ms INTEGER NOT NULL," +
                "attempts INTEGER NOT NULL DEFAULT 0," +
                "last_error TEXT," +
                "last_attempt_at INTEGER," +
                "next_attempt_at INTEGER NOT NULL DEFAULT 0)");
        db.execSQL("CREATE INDEX upload_queue_order ON upload_queue(_id)");
        db.execSQL("CREATE INDEX upload_queue_ready ON upload_queue(next_attempt_at,_id)");
    }

    @Override public void onUpgrade(SQLiteDatabase db, int oldVersion, int newVersion) {
        if (oldVersion < 2) {
            db.execSQL("ALTER TABLE upload_queue ADD COLUMN next_attempt_at INTEGER NOT NULL DEFAULT 0");
            db.execSQL("CREATE INDEX upload_queue_ready ON upload_queue(next_attempt_at,_id)");
        }
    }

    synchronized Item enqueue(JSONObject event, int deadlineMs) throws Exception {
        String payload = event.toString();
        int payloadBytes = payload.getBytes(StandardCharsets.UTF_8).length;
        if (payloadBytes <= 0 || payloadBytes > MAX_EVENT_BYTES) {
            throw new IOException("Снимок слишком большой для очереди");
        }

        SQLiteDatabase db = getWritableDatabase();
        db.beginTransaction();
        try {
            int count;
            long totalBytes;
            try (Cursor c = db.rawQuery(
                    "SELECT COUNT(*), COALESCE(SUM(payload_bytes), 0) FROM upload_queue", null)) {
                if (!c.moveToFirst()) throw new IOException("Не удалось проверить очередь");
                count = c.getInt(0);
                totalBytes = c.getLong(1);
            }

            if (count >= MAX_ROWS || totalBytes + payloadBytes > MAX_BYTES) {
                throw new IOException("Локальная очередь заполнена; освободите место для синхронизации");
            }

            String jti = UUID.randomUUID().toString();
            int boundedDeadline = Math.max(10000, Math.min(30000, deadlineMs));
            ContentValues values = new ContentValues();
            values.put("jti", jti);
            values.put("payload", payload);
            values.put("created_at", System.currentTimeMillis());
            values.put("payload_bytes", payloadBytes);
            values.put("deadline_ms", boundedDeadline);
            long id = db.insertOrThrow("upload_queue", null, values);
            db.setTransactionSuccessful();
            return new Item(id, jti, payload, boundedDeadline, 0);
        } finally {
            db.endTransaction();
        }
    }

    synchronized Item firstReady(long now) {
        SQLiteDatabase db = getReadableDatabase();
        try (Cursor c = db.query("upload_queue",
                new String[]{"_id", "jti", "payload", "deadline_ms", "attempts"},
                "next_attempt_at<=?", new String[]{Long.toString(now)}, null, null, "_id ASC", "1")) {
            if (!c.moveToFirst()) return null;
            return new Item(c.getLong(0), c.getString(1), c.getString(2),
                    c.getInt(3), c.getInt(4));
        }
    }

    synchronized long nextAttemptAt() {
        try (Cursor c = getReadableDatabase().rawQuery(
                "SELECT COALESCE(MIN(next_attempt_at),0) FROM upload_queue", null)) {
            return c.moveToFirst() ? c.getLong(0) : 0L;
        }
    }

    synchronized void remove(long id) {
        getWritableDatabase().delete("upload_queue", "_id=?", new String[]{Long.toString(id)});
    }

    synchronized int removeRejected() {
        return getWritableDatabase().delete("upload_queue", "attempts>=? AND last_error LIKE ?",
                new String[]{"5", "HTTP 401%"});
    }

    synchronized void failed(long id, String reason, long nextAttemptAt) {
        String safe = reason == null ? "network_error" : reason;
        if (safe.length() > 160) safe = safe.substring(0, 160);
        getWritableDatabase().execSQL(
                "UPDATE upload_queue SET attempts=attempts+1,last_error=?,last_attempt_at=?,next_attempt_at=? WHERE _id=?",
                new Object[]{safe, System.currentTimeMillis(), nextAttemptAt, id});
    }

    synchronized int failedCount() {
        try (Cursor c = getReadableDatabase().rawQuery(
                "SELECT COUNT(*) FROM upload_queue WHERE attempts>0", null)) {
            return c.moveToFirst() ? c.getInt(0) : 0;
        }
    }

    synchronized JSONArray failedItems() throws Exception {
        JSONArray items = new JSONArray();
        try (Cursor c = getReadableDatabase().query("upload_queue",
                new String[]{"_id", "jti", "created_at", "payload_bytes", "attempts",
                        "last_error", "last_attempt_at", "next_attempt_at"},
                "attempts>0", null, null, null, "last_attempt_at DESC, _id DESC",
                Integer.toString(MAX_FAILURE_DETAILS))) {
            while (c.moveToNext()) {
                JSONObject item = new JSONObject()
                        .put("id", c.getLong(0))
                        .put("jti", c.getString(1))
                        .put("created_at", c.getLong(2))
                        .put("payload_bytes", c.getLong(3))
                        .put("attempts", c.getInt(4))
                        .put("last_error", c.isNull(5) ? JSONObject.NULL : c.getString(5))
                        .put("last_attempt_at", c.isNull(6) ? JSONObject.NULL : c.getLong(6))
                        .put("next_attempt_at", c.getLong(7));
                items.put(item);
            }
        }
        return items;
    }

    synchronized JSONObject failedItem(long id) throws Exception {
        if (id <= 0) return null;
        try (Cursor c = getReadableDatabase().query("upload_queue",
                new String[]{"_id", "payload"}, "_id=? AND attempts>0",
                new String[]{Long.toString(id)}, null, null, null, "1")) {
            if (!c.moveToFirst()) return null;
            return new JSONObject()
                    .put("id", c.getLong(0))
                    .put("event", new JSONObject(c.getString(1)));
        }
    }

    synchronized Stats stats() {
        SQLiteDatabase db = getReadableDatabase();
        try (Cursor c = db.rawQuery(
                "SELECT COUNT(*), COALESCE(SUM(payload_bytes),0), COALESCE(MIN(created_at),0) FROM upload_queue",
                null)) {
            if (!c.moveToFirst()) return new Stats(0, 0, 0);
            return new Stats(c.getInt(0), c.getLong(1), c.getLong(2));
        }
    }
}
