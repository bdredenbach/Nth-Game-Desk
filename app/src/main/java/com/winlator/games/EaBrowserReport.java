package com.winlator.games;

import java.io.File;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Reads bounded excerpts locally and reports diagnostic fields without copying browser messages. */
final class EaBrowserReport {
    static final String CHANGED = "EA’s embedded browser log changed during this run.";
    private static final String CURRENT = "EA browser details for this run";
    private static final int LIMIT = 64 * 1024;
    private static final Pattern SOURCE = Pattern.compile(
            "(?i)^\\s*\\[[^\\]\\r\\n]{0,95}?\\b(FATAL|ERROR|WARNING):(?:[a-z0-9_./\\\\-]+[/\\\\])?(CONSOLE|[a-z_][a-z0-9_]{0,70}\\.(?:cc|cpp|c|h))(?::|\\()(\\d{1,7})\\)?\\]");
    private static final Pattern NET = Pattern.compile("\\b(?:net::)?(ERR_(?:NAME_NOT_RESOLVED|INTERNET_DISCONNECTED|CONNECTION_(?:TIMED_OUT|RESET|CLOSED|REFUSED)|CERT_(?:AUTHORITY_INVALID|DATE_INVALID|COMMON_NAME_INVALID)|PROXY_CONNECTION_FAILED|SSL_PROTOCOL_ERROR))\\b");
    private static final Pattern TLS_FAILURE = Pattern.compile(
            "(?i)handshake failed; returned -?\\d{1,10},\\s*SSL error code (\\d{1,5}),\\s*net_error (-?\\d{1,6})\\b");
    private static final Pattern GPU_EXIT = Pattern.compile("(?i)GPU process exited unexpectedly[^\\r\\n]{0,50}?exit[_ ]code[= :]+(-?\\d{1,10})");
    private static final Pattern EGL = Pattern.compile("\\b(EGL_(?:BAD_(?:ALLOC|CONFIG|CONTEXT|DISPLAY|MATCH|NATIVE_WINDOW|SURFACE)|NOT_INITIALIZED|CONTEXT_LOST))\\b");
    private static final Pattern X_ERROR = Pattern.compile("^X Error of failed request:\\s*(Bad[A-Za-z]{1,25}|[A-Za-z]{1,15}Bad[A-Za-z]{1,25})\\b");
    private static final Pattern OPCODE = Pattern.compile("^(Major|Minor) opcode of failed request:\\s*(\\d{1,3})\\b(?:\\s*\\(([A-Za-z0-9_-]{1,48})\\))?");

    private final File file;
    private final long length;
    private final long modified;
    private final byte[] boundary;

    EaBrowserReport(File drive) {
        file = new File(drive, "ProgramData/EA Desktop/Logs/cef.log");
        length = file.length();
        modified = file.lastModified();
        boundary = endBytes(file, length);
    }

    private static byte[] endBytes(File file, long length) {
        if (length == 0) return new byte[0];
        try (RandomAccessFile input = new RandomAccessFile(file, "r")) {
            byte[] bytes = new byte[(int)Math.min(96, length)];
            input.seek(length - bytes.length);
            input.readFully(bytes);
            return bytes;
        } catch (IOException | SecurityException ignored) {
            return null;
        }
    }

    String freshDetails() {
        long end = file.length();
        if (end == 0 || (end == length && file.lastModified() == modified)) return "";
        boolean appended = end > length && boundary != null && Arrays.equals(boundary, endBytes(file, length));
        return CHANGED + "\n" + CURRENT + "\n" + excerpt(file, appended ? length : 0);
    }

    static String withSavedLog(String last, File drive) {
        String[] header = last.split("\n", 4);
        if (header.length >= 3 && "Requested EAappInstaller.exe".equalsIgnoreCase(header[2].trim()))
            return EaInstallReport.append(last, drive);
        if (!last.contains(CHANGED) || last.contains(CURRENT)) return last;
        File file = new File(drive, "ProgramData/EA Desktop/Logs/cef.log");
        return last + "\n\nSaved EA browser details (may include earlier launches)\n" + excerpt(file, 0);
    }

    private static String excerpt(File file, long start) {
        try (RandomAccessFile in = new RandomAccessFile(file, "r")) {
            long end = in.length();
            if (end == 0) return "The saved browser log is empty.";
            long offset = Math.max(start, end - LIMIT);
            if (offset > end) return "The browser log changed while it was being read.";
            in.seek(offset);
            byte[] tail = new byte[(int)(end - offset)];
            in.readFully(tail);
            String log = new String(tail, StandardCharsets.UTF_8);
            // Ignore a partial first entry when the tail was limited.
            if (offset > start) {
                int newline = log.indexOf('\n');
                log = newline < 0 ? "" : log.substring(newline + 1);
            }
            Set<String> errors = new LinkedHashSet<>(), warnings = new LinkedHashSet<>();
            for (String line : log.split("\n")) {
                Matcher source = SOURCE.matcher(line);
                if (!source.find()) {
                    String x11 = xError(line);
                    if (!x11.isEmpty()) retain(errors, x11);
                    continue;
                }
                String detail = classify(source.group(2), line);
                String origin = "CONSOLE".equalsIgnoreCase(source.group(2)) ? "page console" : source.group(2);
                String report = source.group(1).toUpperCase(Locale.ROOT) + " · " + origin + " line " + source.group(3);
                if (!detail.isEmpty()) report += " · " + detail;
                Set<String> bucket = "WARNING".equalsIgnoreCase(source.group(1)) ? warnings : errors;
                retain(bucket, report);
            }
            errors.addAll(warnings);
            if (errors.isEmpty()) return "No recognized Chromium or X11 errors or warnings in the saved excerpt.";
            StringBuilder report = new StringBuilder();
            for (String item : errors) {
                if (report.length() + item.length() > 1110) break;
                if (report.length() != 0) report.append('\n');
                report.append(item);
            }
            return report.toString();
        } catch (IOException | SecurityException unavailable) {
            return "The saved browser log could not be read.";
        }
    }

    private static void retain(Set<String> bucket, String detail) {
        bucket.remove(detail);
        bucket.add(detail);
        if (bucket.size() > 8) bucket.remove(bucket.iterator().next());
    }

    private static String classify(String origin, String line) {
        if ("ssl_client_socket_impl.cc".equalsIgnoreCase(origin)) {
            Matcher tls = TLS_FAILURE.matcher(line);
            if (tls.find()) return "TLS handshake failed · SSL code " + tls.group(1) + " · Chromium net_error " + tls.group(2);
        }
        Matcher network = NET.matcher(line);
        if (network.find()) return network.group(1);
        Matcher egl = EGL.matcher(line);
        if (egl.find()) return egl.group(1);
        Matcher gpu = GPU_EXIT.matcher(line);
        if (gpu.find()) return "GPU process exit code " + gpu.group(1);
        String lower = line.toLowerCase(Locale.ROOT);
        if (lower.contains("failed to create") && lower.contains("context")) return "graphics context creation failed";
        if (lower.contains("gpu process isn't usable") || lower.contains("gpu process is not usable")) return "GPU process unavailable";
        if (lower.contains("renderer process") && lower.contains("crash")) return "renderer process crashed";
        if (lower.contains("uncaught typeerror")) return "JavaScript TypeError";
        if (lower.contains("uncaught referenceerror")) return "JavaScript ReferenceError";
        if (lower.contains("uncaught syntaxerror")) return "JavaScript SyntaxError";
        if (lower.contains("failed to load resource")) return "page resource failed to load";
        if (lower.contains("check failed:")) return "internal check failed";
        return "";
    }

    static String xError(String raw) {
        String line = raw.trim();
        Matcher error = X_ERROR.matcher(line);
        if (error.find()) return "X11 error · " + error.group(1);
        Matcher opcode = OPCODE.matcher(line);
        if (opcode.find()) return "X11 " + opcode.group(1).toLowerCase(Locale.ROOT) + " opcode · "
                + opcode.group(2) + (opcode.group(3) == null ? "" : " (" + opcode.group(3) + ")");
        return "";
    }
}
