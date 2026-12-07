package org.qiyuan.community.telemetry;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;

import org.json.JSONObject;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.UUID;

/**
 * Durable, app-private outbox for telemetry events.
 * Rows are removed only after the ingest server confirms an accepted/idempotent event.
 */
final class UploadQueue extends SQLiteOpenHelper {
    private static final String DATABASE = "telemetry_upload_queue.db";
    private static final int VERSION = 1;

    static final int MAX_ROWS = 10000;
    static final long MAX_BYTES = 256L * 1024L * 1024L;
    static final int MAX_EVENT_BYTES = 360 * 1024;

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
                "last_error TEXT)");
        db.execSQL("CREATE INDEX upload_queue_order ON upload_queue(_id)");
    }

    @Override public void onUpgrade(SQLiteDatabase db, int oldVersion, int newVersion) {
        // Queue schema is intentionally append-only and versioned.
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
            int boundedDeadline = Math.max(3000, Math.min(30000, deadlineMs));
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

    synchronized Item first() {
        SQLiteDatabase db = getReadableDatabase();
        try (Cursor c = db.query("upload_queue",
                new String[]{"_id", "jti", "payload", "deadline_ms", "attempts"},
                null, null, null, null, "_id ASC", "1")) {
            if (!c.moveToFirst()) return null;
            return new Item(c.getLong(0), c.getString(1), c.getString(2),
                    c.getInt(3), c.getInt(4));
        }
    }

    synchronized void remove(long id) {
        getWritableDatabase().delete("upload_queue", "_id=?", new String[]{Long.toString(id)});
    }

    synchronized void failed(long id, String reason) {
        String safe = reason == null ? "network_error" : reason;
        if (safe.length() > 160) safe = safe.substring(0, 160);
        ContentValues values = new ContentValues();
        values.put("attempts", "attempts + 1");
        values.put("last_error", safe);
        values.put("last_attempt_at", System.currentTimeMillis());
        SQLiteDatabase db = getWritableDatabase();
        // Keep retry metadata even across process restarts.
        try {
            db.execSQL("UPDATE upload_queue SET attempts=attempts+1,last_error=?,last_attempt_at=? WHERE _id=?",
                    new Object[]{safe, System.currentTimeMillis(), id});
        } catch (RuntimeException ignored) {
            db.update("upload_queue", values, "_id=?", new String[]{Long.toString(id)});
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
