package org.qiyuan.community.telemetry;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

final class CaptureLog {
    private static final String PREFS = "capture_log";
    private static final String ENTRIES = "entries";
    private static final int LIMIT = 100;

    private final SharedPreferences prefs;

    CaptureLog(Context context) {
        prefs = context.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    synchronized void record(JSONObject event, String id, String delivery, String detail, int attempts) {
        if (!tracked(event)) return;
        JSONArray entries = read();
        JSONObject entry = new JSONObject();
        try {
            entry.put("id", id == null ? JSONObject.NULL : id)
                    .put("at", System.currentTimeMillis())
                    .put("kind", event.optString("event_kind", "snapshot"))
                    .put("delivery", delivery)
                    .put("attempts", Math.max(0, attempts));
            if (detail != null && !detail.isEmpty()) entry.put("detail", shorten(detail));
        } catch (Exception ignored) {
            return;
        }
        entries.put(entry);
        save(entries);
    }

    synchronized void update(String id, String delivery, String detail, int attempts) {
        if (id == null || id.isEmpty()) return;
        JSONArray entries = read();
        for (int index = entries.length() - 1; index >= 0; index--) {
            JSONObject entry = entries.optJSONObject(index);
            if (entry == null || !id.equals(entry.optString("id"))) continue;
            try {
                entry.put("delivery", delivery)
                        .put("attempts", Math.max(0, attempts))
                        .put("updated_at", System.currentTimeMillis());
                if (detail == null || detail.isEmpty()) entry.remove("detail");
                else entry.put("detail", shorten(detail));
            } catch (Exception ignored) {
                return;
            }
            save(entries);
            return;
        }
    }

    synchronized JSONArray entries() {
        try {
            return new JSONArray(read().toString());
        } catch (Exception ignored) {
            return new JSONArray();
        }
    }

    private static boolean tracked(JSONObject event) {
        return event != null && !"route".equals(event.optString("event_kind"));
    }

    private JSONArray read() {
        try {
            return new JSONArray(prefs.getString(ENTRIES, "[]"));
        } catch (Exception ignored) {
            return new JSONArray();
        }
    }

    private void save(JSONArray entries) {
        while (entries.length() > LIMIT) entries.remove(0);
        prefs.edit().putString(ENTRIES, entries.toString()).apply();
    }

    private static String shorten(String value) {
        return value.length() <= 160 ? value : value.substring(0, 160);
    }
}
