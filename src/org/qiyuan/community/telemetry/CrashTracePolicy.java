package org.qiyuan.community.telemetry;

import org.json.JSONArray;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

final class CrashTracePolicy {
    static final int MAX_FRAMES = 60;
    static final int MAX_TRACE_CHARS = 8192;
    static final int MAX_TRACE_BYTES = 32768;
    private static final Pattern JAVA_FRAME = Pattern.compile("^\\s*at ([A-Za-z0-9_.$<>-]{1,180})\\((Native Method|Unknown Source|[A-Za-z0-9_.$-]{1,120}(?::[0-9]{1,8})?)\\)\\s*$");
    private static final Pattern NATIVE_FRAME = Pattern.compile("^\\s*#([0-9]{1,2})\\s+pc\\s+([0-9a-fA-F]{1,16})\\s+([^\\s()]{1,300})(?:\\s+\\(([^()]*)\\))?\\s*$");
    private static final Pattern TOKEN = Pattern.compile("[A-Za-z0-9_.$<>-]{1,180}");

    private CrashTracePolicy() {}

    static String exceptionType(Throwable error) {
        String name = error.getClass().getName();
        return exceptionTypeName(name) ? name : "java.lang.Throwable";
    }

    static boolean exceptionTypeName(String name) {
        return name != null && TOKEN.matcher(name).matches();
    }

    static JSONArray throwableFrames(Throwable error) {
        JSONArray frames = new JSONArray();
        int chars = 0;
        int causes = 0;
        for (Throwable cause = error; cause != null && frames.length() < MAX_FRAMES && causes++ < 4; cause = cause.getCause()) {
            for (StackTraceElement element : cause.getStackTrace()) {
                if (frames.length() >= MAX_FRAMES) break;
                String className = safeToken(element.getClassName());
                String method = safeToken(element.getMethodName());
                if (className == null || method == null) continue;
                String file = element.getFileName();
                String location;
                if (element.isNativeMethod()) location = "Native Method";
                else if (file == null) location = "Unknown Source";
                else if (file.matches("[A-Za-z0-9_.$-]{1,120}")) {
                    int line = element.getLineNumber();
                    location = line >= 0 && line <= 99999999 ? file + ":" + line : file;
                } else continue;
                String frame = "at " + className + "." + method + "(" + location + ")";
                if (frame.length() > 240) continue;
                if (chars + frame.length() > MAX_TRACE_CHARS) return frames;
                frames.put(frame);
                chars += frame.length();
            }
            if (cause.getCause() == cause) break;
        }
        return frames;
    }

    static JSONArray traceFrames(InputStream input) throws IOException {
        JSONArray frames = new JSONArray();
        if (input == null) return frames;
        byte[] bytes;
        try (InputStream stream = input; ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            byte[] buffer = new byte[2048];
            int total = 0;
            int count;
            while ((count = stream.read(buffer, 0, Math.min(buffer.length, MAX_TRACE_BYTES - total))) != -1) {
                if (count <= 0) break;
                total += count;
                out.write(buffer, 0, count);
                if (total >= MAX_TRACE_BYTES) break;
            }
            bytes = out.toByteArray();
        }
        String trace = new String(bytes, StandardCharsets.UTF_8);
        int chars = 0;
        for (String line : trace.split("\\r?\\n")) {
            String frame = javaFrame(line);
            if (frame == null) frame = nativeFrame(line);
            if (frame == null || frame.length() > 240 || chars + frame.length() > MAX_TRACE_CHARS || frames.length() >= MAX_FRAMES) continue;
            frames.put(frame);
            chars += frame.length();
        }
        return frames;
    }

    private static String javaFrame(String line) {
        Matcher match = JAVA_FRAME.matcher(line);
        if (!match.matches()) return null;
        String location = match.group(2);
        if (!location.equals("Native Method") && !location.equals("Unknown Source")
                && !location.matches("[A-Za-z0-9_.$-]{1,120}(?::[0-9]{1,8})?")) return null;
        return "at " + match.group(1) + "(" + location + ")";
    }

    private static String nativeFrame(String line) {
        Matcher match = NATIVE_FRAME.matcher(line);
        if (!match.matches()) return null;
        String path = match.group(3);
        int slash = Math.max(path.lastIndexOf('/'), path.lastIndexOf('\\'));
        String library = slash < 0 ? path : path.substring(slash + 1);
        if (!library.matches("[A-Za-z0-9_.$+-]{1,120}")) return null;
        String symbol = match.group(4);
        if (symbol != null && !symbol.matches("[A-Za-z0-9_.$+ -]{1,160}")) symbol = null;
        return "#" + String.format(java.util.Locale.ROOT, "%02d", Integer.parseInt(match.group(1)))
                + " pc 0x" + match.group(2).toLowerCase(java.util.Locale.ROOT) + " " + library
                + (symbol == null ? "" : " (" + symbol + ")");
    }

    static boolean isThrowableFrame(String frame) {
        return frame != null && frame.length() <= 240 && JAVA_FRAME.matcher(frame).matches();
    }

    private static String safeToken(String value) {
        return value != null && TOKEN.matcher(value).matches() ? value : null;
    }
}
