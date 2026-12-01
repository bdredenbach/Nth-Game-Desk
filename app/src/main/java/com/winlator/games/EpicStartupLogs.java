package com.winlator.games;

import java.io.File;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.time.DateTimeException;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.Arrays;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Reads saved startup evidence on demand. Only fixed descriptions and recognized codes leave the drive. */
final class EpicStartupLogs {
    static final long STARTUP_MS = 120_000;
    private static final int BLOCK = 256 * 1024;
    private static final Pattern ENGINE = Pattern.compile("^\\[(\\d{4}\\.\\d{2}\\.\\d{2}-\\d{2}\\.\\d{2}\\.\\d{2}:\\d{3})\\]");
    private static final DateTimeFormatter ENGINE_TIME = DateTimeFormatter.ofPattern("uuuu.MM.dd-HH.mm.ss:SSS", Locale.ROOT).withResolverStyle(java.time.format.ResolverStyle.STRICT);
    private static final Pattern CHROME = Pattern.compile("^\\[(?:\\d+:\\d+:)?(\\d{2})(\\d{2})/(\\d{2})(\\d{2})(\\d{2})(?:\\.(\\d{1,6}))?:");
    private static final Pattern BROWSER_SOURCE = Pattern.compile(
            "^\\[(?:\\d+:\\d+:)?\\d{4}/[0-9.]+:(ERROR|FATAL):(?:[a-zA-Z0-9_./-]+/)?([a-zA-Z0-9_-]{1,60}\\.cc)(?:\\(([0-9]{1,6})\\)|:([0-9]{1,6}))\\]");
    private static final Pattern NET_ERROR = Pattern.compile("\\b(net::)?(ERR_(?:NAME_NOT_RESOLVED|CONNECTION_(?:RESET|REFUSED|CLOSED|TIMED_OUT)|TIMED_OUT|INTERNET_DISCONNECTED|CERT_(?:AUTHORITY_INVALID|DATE_INVALID|COMMON_NAME_INVALID)|PROXY_CONNECTION_FAILED))\\b");
    private static final Pattern TLS_ERROR = Pattern.compile("\\bnet_error (-?[0-9]{1,4})\\b");
    private static final Pattern CURL_ERROR = Pattern.compile("libcurl error: (\\d{1,3})\\b", Pattern.CASE_INSENSITIVE);
    private final long start, end;
    private final ZoneId local;
    private boolean launcherEntries, browserEntries, unverifiedBrowserTime;
    private long lastBrowserErrorTime = -1;
    private String lastBrowserSource;
    private final Map<String, Long> events = new LinkedHashMap<>();

    private EpicStartupLogs(long start, long end, ZoneId local) {
        this.start = start;
        this.end = end;
        this.local = local;
    }

    static String inspect(File drive, long start, long end, ZoneId local) {
        if (start <= 0 || end < start) return "The saved report has no matching startup time.";
        EpicStartupLogs scan = new EpicStartupLogs(start, Math.min(end, start + STARTUP_MS), local);
        try {
            File saved = new File(drive.getCanonicalFile(), "users/xuser/AppData/Local/EpicGamesLauncher/Saved");
            File logs = new File(saved, "Logs");
            if (safeDirectory(logs)) {
                scan.readLogs(logs, false);
                scan.readLogs(logs, true);
            }
            File crashes = new File(saved, "Crashes");
            if (safeDirectory(crashes)) scan.readCrashes(crashes);
        } catch (IOException | SecurityException unavailable) {
            return "The saved Epic diagnostic folders could not be read.";
        }
        StringBuilder out = new StringBuilder("Saved startup evidence · launcher log entries ")
                .append(scan.launcherEntries ? "found" : "not found").append(", browser log entries ")
                .append(scan.browserEntries ? "found" : "not found").append('.');
        if (scan.unverifiedBrowserTime)
            out.append("\nA saved browser log could not be matched to its clock.");
        if (scan.lastBrowserSource != null) scan.note(scan.lastBrowserSource, scan.lastBrowserErrorTime);
        scan.events.entrySet().stream().sorted(Map.Entry.comparingByValue()).forEach(entry ->
                out.append("\n+").append((entry.getValue() - start) / 1000).append(" s · ").append(entry.getKey()));
        if (scan.events.isEmpty()) out.append("\nNo recognized sign-in or crash details were found in the saved startup interval.");
        return out.toString();
    }

    private static boolean safeDirectory(File dir) throws IOException {
        return dir.isDirectory() && dir.equals(dir.getCanonicalFile());
    }

    private boolean inWindow(long time) { return time >= start && time <= end; }

    private void note(String event, long time) {
        events.merge(event, time, Math::min);
    }

    private void readLogs(File dir, boolean browser) {
        File[] files = dir.listFiles((parent, name) -> {
            String n = name.toLowerCase(Locale.ROOT);
            return browser ? n.matches("(?:cef3|chrome_debug|debug)(?:-backup-[a-z0-9_.-]+)?\\.log")
                    : n.equals("epicgameslauncher.log") || n.startsWith("epicgameslauncher-backup-") && n.endsWith(".log");
        });
        if (files == null) return;
        Arrays.sort(files, Comparator.comparingLong(File::lastModified).reversed());
        for (int i = 0; i < Math.min(files.length, 12); i++) {
            File f = files[i];
            if (f.lastModified() < start || !Files.isRegularFile(f.toPath(), LinkOption.NOFOLLOW_LINKS)) continue;
            try (RandomAccessFile log = new RandomAccessFile(f, "r")) {
                long size = log.length();
                String head = block(log, 0, (int)(size <= 2L * BLOCK ? size : BLOCK));
                String tail = "";
                if (size > 2L * BLOCK) {
                    long offset = size - BLOCK;
                    tail = block(log, offset, (int)(size - offset));
                }
                ZoneId clock = browser ? browserClock(tail.isEmpty() ? head : tail, f.lastModified()) : ZoneOffset.UTC;
                if (clock == null) {
                    unverifiedBrowserTime = true;
                    continue;
                }
                readLines(head, browser, clock);
                readLines(tail, browser, clock);
            } catch (IOException ignored) { /* A rotated file may already be gone. */ }
        }
    }

    private static String block(RandomAccessFile file, long offset, int count) throws IOException {
        // Do not interpret a fragment at either edge of a bounded read as a complete line.
        boolean startsInsideLine = false;
        if (offset > 0) {
            file.seek(offset - 1);
            startsInsideLine = file.read() != '\n';
        }
        byte[] bytes = new byte[count];
        file.seek(offset);
        file.readFully(bytes);
        String text = new String(bytes, StandardCharsets.UTF_8);
        int from = startsInsideLine ? text.indexOf('\n') + 1 : 0;
        if (startsInsideLine && from == 0) return "";
        int to = offset + count < file.length() ? text.lastIndexOf('\n') + 1 : text.length();
        return to > from ? text.substring(from, to) : "";
    }

    private void readLines(String text, boolean browser, ZoneId clock) {
        for (String line : text.split("\n")) {
            long time = timestamp(line, browser, clock, start);
            if (!inWindow(time)) continue;
            if (browser) browserEntries = true; else launcherEntries = true;
            if (browser && time >= lastBrowserErrorTime) {
                Matcher source = BROWSER_SOURCE.matcher(line);
                if (source.find()) {
                    String number = source.group(3) != null ? source.group(3) : source.group(4);
                    lastBrowserSource = "Last browser " + source.group(1).toLowerCase(Locale.ROOT)
                            + " entry came from " + source.group(2) + " line " + number + ".";
                    lastBrowserErrorTime = time;
                }
            }
            String s = line.toLowerCase(Locale.ROOT);
            if (!browser && s.contains("loghttp:") && s.contains("/account/api/oauth/token"))
                note("Epic logged a request to its account token service.", time);
            if (!browser && s.contains("websessionserviceproxy->signin() failed"))
                note("Epic reported that web sign-in failed.", time);
            if (!browser && (s.contains("loaderror: routing to url:") || s.contains("loaderror: already routed to load-error view")))
                note("Epic routed the browser to its page-load error screen.", time);
            if (s.contains("gpu process exited unexpectedly") || s.contains("gpu process isn't usable") || s.contains("gpu process launch failed"))
                note("The browser reported a GPU process failure.", time);
            if (s.contains("render process gone") || s.contains("renderer process crashed") || s.contains("renderer process terminated unexpectedly"))
                note("The browser reported that a renderer process stopped unexpectedly.", time);
            if (browser && s.contains("network service crashed"))
                note("Chromium reported that its network service crashed.", time);
            if (browser && s.contains("handshake failed")) {
                Matcher tls = TLS_ERROR.matcher(s);
                note(tls.find() ? "Browser TLS handshake failed with network code " + tls.group(1) + "."
                        : "The browser reported a TLS handshake failure.", time);
            }
            if (s.contains("ran out of memory allocating") || s.contains("fatal process out of memory"))
                note("The Windows runtime log reported an out-of-memory error.", time);
            Matcher net = NET_ERROR.matcher(line);
            if ((browser || s.contains("logwebbrowser:")) && net.find())
                note("Browser network error " + net.group(2) + ".", time);
            Matcher curl = CURL_ERROR.matcher(line);
            if (!browser && s.contains("loghttp:") && curl.find())
                note("Epic HTTP request failed with curl code " + curl.group(1) + ".", time);
        }
    }

    // A browser log uses one clock throughout. Match its last stamped line to the file's write
    // time before comparing earlier entries, so a session several hours earlier cannot match too.
    private ZoneId browserClock(String tail, long modified) {
        String[] lines = tail.split("\n");
        for (int i = lines.length - 1; i >= 0; i--) {
            if (!CHROME.matcher(lines[i]).find()) continue;
            long localDelta = Math.abs(modified - timestamp(lines[i], true, local, modified));
            long utcDelta = Math.abs(modified - timestamp(lines[i], true, ZoneOffset.UTC, modified));
            if (Math.min(localDelta, utcDelta) > 300_000) return null;
            return localDelta <= utcDelta ? local : ZoneOffset.UTC;
        }
        return null;
    }

    private static long timestamp(String line, boolean browser, ZoneId clock, long reference) {
        try {
            if (!browser) {
                Matcher m = ENGINE.matcher(line);
                return m.find() ? LocalDateTime.parse(m.group(1), ENGINE_TIME).toInstant(ZoneOffset.UTC).toEpochMilli() : -1;
            }
            Matcher m = CHROME.matcher(line);
            if (!m.find()) return -1;
            int year = Instant.ofEpochMilli(reference).atZone(clock).getYear();
            int millis = m.group(6) == null ? 0 : Integer.parseInt((m.group(6) + "000").substring(0, 3));
            LocalDateTime t = LocalDateTime.of(year, Integer.parseInt(m.group(1)), Integer.parseInt(m.group(2)),
                    Integer.parseInt(m.group(3)), Integer.parseInt(m.group(4)), Integer.parseInt(m.group(5)), millis * 1_000_000);
            int refMonth = Instant.ofEpochMilli(reference).atZone(clock).getMonthValue();
            if (refMonth == 1 && t.getMonthValue() == 12) t = t.minusYears(1);
            if (refMonth == 12 && t.getMonthValue() == 1) t = t.plusYears(1);
            long nearest = -1;
            for (ZoneOffset offset : clock.getRules().getValidOffsets(t)) {
                long time = t.toInstant(offset).toEpochMilli();
                if (nearest < 0 || Math.abs(time - reference) < Math.abs(nearest - reference)) nearest = time;
            }
            return nearest;
        } catch (DateTimeException ignored) { return -1; }
    }

    private void readCrashes(File dir) throws IOException {
        File[] dirs = dir.listFiles((parent, name) -> name.startsWith("UE") && !name.contains(".."));
        if (dirs == null) return;
        Arrays.sort(dirs, Comparator.comparingLong(File::lastModified).reversed());
        for (int i = 0; i < Math.min(dirs.length, 16); i++) {
            File folder = dirs[i];
            if (!safeDirectory(folder)) continue;
            File xml = new File(folder, "CrashContext.runtime-xml");
            long time = xml.lastModified();
            if (!inWindow(time) || !Files.isRegularFile(xml.toPath(), LinkOption.NOFOLLOW_LINKS)) continue;
            try (RandomAccessFile file = new RandomAccessFile(xml, "r")) {
                byte[] bytes = new byte[(int)Math.min(BLOCK, file.length())];
                file.readFully(bytes);
                boolean wide = bytes.length >= 2 && (bytes[0] == (byte)0xff || bytes[1] == 0);
                String body = new String(bytes, wide ? StandardCharsets.UTF_16LE : StandardCharsets.UTF_8);
                if (!body.contains("<FGenericCrashContext>")) continue;
                note("Epic wrote an Unreal crash report.", time);
                if (body.contains("EXCEPTION_ACCESS_VIOLATION")) note("The crash report records an access violation.", time);
                if (body.contains("<MemoryStats.bIsOOM>1</MemoryStats.bIsOOM>") || body.contains("<MemoryStats.bIsOOM>true</MemoryStats.bIsOOM>")
                        || body.contains("Ran out of memory allocating"))
                    note("The crash report records an out-of-memory error.", time);
            } catch (IOException ignored) { /* The crash reporter may have moved the file. */ }
        }
    }
}
