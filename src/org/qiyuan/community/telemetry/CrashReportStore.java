package org.qiyuan.community.telemetry;

import android.content.Context;
import android.util.AtomicFile;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

final class CrashReportStore {
    private static final String PREFIX = "crash-evidence-";
    private static final int MAX_FILE_BYTES = CrashTracePolicy.MAX_TRACE_CHARS + 4096;

    static final class Pending {
        final JSONArray reports = new JSONArray();
        final List<Entry> entries = new ArrayList<>();
    }

    private static final class Entry {
        final File file;
        final byte[] content;
        final JSONObject report;
        Entry(File file, byte[] content, JSONObject report) { this.file = file; this.content = content; this.report = report; }
    }

    private CrashReportStore() {}

    static void write(Context context, Throwable error) {
        String process = android.app.Application.getProcessName();
        if (!DiagnosticPolicy.processMatches("org.qiyuan.community.telemetry", process)) return;
        String fileProcess = process.replace(':', '_');
        File file = new File(context.getFilesDir(), PREFIX + fileProcess + ".json");
        AtomicFile atomic = new AtomicFile(file);
        FileOutputStream output = null;
        try {
            JSONObject report = new JSONObject()
                    .put("process_name", process)
                    .put("time", StartupDiagnostics.stamp(System.currentTimeMillis()))
                    .put("source", "uncaught")
                    .put("exception_type", CrashTracePolicy.exceptionType(error))
                    .put("frames", CrashTracePolicy.throwableFrames(error));
            byte[] bytes = report.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8);
            if (bytes.length > MAX_FILE_BYTES) return;
            output = atomic.startWrite();
            output.write(bytes);
            output.getFD().sync();
            atomic.finishWrite(output);
        } catch (Exception ignored) {
            if (output != null) atomic.failWrite(output);
        }
    }

    static Pending readPending(Context context) {
        Pending pending = new Pending();
        File[] files = context.getFilesDir().listFiles((dir, name) -> name.startsWith(PREFIX) && name.endsWith(".json"));
        if (files == null) return pending;
        Arrays.sort(files, (a, b) -> a.getName().compareTo(b.getName()));
        for (File file : files) {
            try {
                byte[] bytes = readBounded(new AtomicFile(file));
                JSONObject report = new JSONObject(new String(bytes, java.nio.charset.StandardCharsets.UTF_8));
                if (!validLocalReport(report)) continue;
                pending.reports.put(report);
                pending.entries.add(new Entry(file, bytes, report));
            } catch (Exception ignored) {
            }
        }
        return pending;
    }

    static void acknowledge(Pending pending, JSONArray includedReports) {
        if (pending == null || includedReports == null) return;
        for (Entry entry : pending.entries) {
            boolean included = false;
            for (int i = 0; i < includedReports.length(); i++) {
                JSONObject report = includedReports.optJSONObject(i);
                try {
                    if (report != null && sameReport(report, entry.report)) { included = true; break; }
                } catch (JSONException ignored) {
                }
            }
            if (!included) continue;
            try {
                byte[] current = readBounded(new AtomicFile(entry.file));
                if (Arrays.equals(current, entry.content)) new AtomicFile(entry.file).delete();
            } catch (Exception ignored) {
            }
        }
    }

    private static boolean sameReport(JSONObject left, JSONObject right) throws JSONException {
        if (left.length() != 5 || right.length() != 5) return false;
        for (String key : new String[]{"process_name", "time", "source", "exception_type"}) {
            if (!left.getString(key).equals(right.getString(key))) return false;
        }
        JSONArray leftFrames = left.getJSONArray("frames");
        JSONArray rightFrames = right.getJSONArray("frames");
        if (leftFrames.length() != rightFrames.length()) return false;
        for (int i = 0; i < leftFrames.length(); i++) {
            if (!leftFrames.getString(i).equals(rightFrames.getString(i))) return false;
        }
        return true;
    }

    private static byte[] readBounded(AtomicFile atomic) throws IOException {
        try (FileInputStream input = atomic.openRead(); ByteArrayOutputStream output = new ByteArrayOutputStream()) {
            byte[] buffer = new byte[2048];
            int count;
            while ((count = input.read(buffer)) != -1) {
                if (output.size() + count > MAX_FILE_BYTES) throw new IOException("Crash report too large");
                output.write(buffer, 0, count);
            }
            return output.toByteArray();
        }
    }

    private static boolean validLocalReport(JSONObject report) throws JSONException {
        String process = report.getString("process_name");
        JSONArray frames = report.getJSONArray("frames");
        if (report.length() != 5
                || !DiagnosticPolicy.processMatches("org.qiyuan.community.telemetry", process)
                || !"uncaught".equals(report.getString("source"))
                || !CrashTracePolicy.exceptionTypeName(report.getString("exception_type"))
                || report.getString("time").length() > 40
                || frames.length() > CrashTracePolicy.MAX_FRAMES) return false;
        for (int i = 0; i < frames.length(); i++) {
            if (!CrashTracePolicy.isThrowableFrame(frames.optString(i, null))) return false;
        }
        return true;
    }
}
