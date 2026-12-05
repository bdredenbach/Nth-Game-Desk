package com.winlator.games;

import android.content.Context;
import com.winlator.xenvironment.RootFS;

import java.io.File;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;
import java.text.DateFormat;
import java.text.ParseException;
import java.text.SimpleDateFormat;
import java.util.Arrays;
import java.util.Comparator;
import java.util.Date;
import java.util.Locale;
import java.util.TimeZone;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Report recognized events only. Blizzard logs may also contain private account data. */
final class BattleSignInLogs {
    private static final int BLOCK = 128 * 1024;
    private static final String DUPLICATE = "Leaving because another instance of battle.net is running";
    private static final Pattern LOGIN_RESULT = Pattern.compile("UAuth: finished loading\\. statusCode=(-?\\d{1,4}) state=Login\\b");

    private BattleSignInLogs() {}

    private static final String SOFTWARE_STAGE = "Requested software drawing for Battle.net";
    private static final String DETAILS = "\n\nBlizzard sign-in details";

    static void rememberSoftwareRun(Context app, File drive, String previous) {
        if (!previous.contains(SOFTWARE_STAGE)) return;
        String result = report(previous, drive);
        int details = result.indexOf(DETAILS);
        if (details < 0) return;
        String snapshot = previous.substring(0, previous.indexOf('\n')) + result.substring(details + DETAILS.length());
        app.getSharedPreferences("battle-software-reports", Context.MODE_PRIVATE)
                .edit().putString(drive.getAbsolutePath(), snapshot).apply();
    }

    static String shelfReport(Context app, File drive, String previous) {
        String result = report(previous, drive);
        if (previous.contains(SOFTWARE_STAGE) || !result.contains(DETAILS)) return result;
        String software = app.getSharedPreferences("battle-software-reports", Context.MODE_PRIVATE)
                .getString(drive.getAbsolutePath(), "");
        return software.isEmpty() ? result : result + "\n\nPrevious software sign-in · " + software;
    }

    static String report(String previous, File drive) {
        if (!previous.contains("\nRequested Battle.net Launcher.exe\n")) return previous;
        int newline = previous.indexOf('\n');
        Date started;
        try {
            started = DateFormat.getDateTimeInstance().parse(previous.substring(0, newline));
        } catch (ParseException invalidDate) {
            return previous;
        }
        SimpleDateFormat utc = new SimpleDateFormat("yyyyMMdd'T'HHmmss", Locale.US);
        utc.setTimeZone(TimeZone.getTimeZone("UTC"));
        String from = utc.format(started);
        File logs = new File(drive, "users/" + RootFS.USER + "/AppData/Local/Battle.net/Logs");
        File[] files = logs.listFiles((dir, name) -> name.matches("(?:battle\\.net|libcef)-[0-9]{8}T[0-9]{6}(?:\\.[0-9]+)?\\.log"));
        StringBuilder details = new StringBuilder(previous).append(DETAILS);
        if (files == null) files = new File[0];
        Arrays.sort(files, Comparator.comparing(BattleSignInLogs::timestamp));
        String primary = null, browser = null;
        int duplicates = 0;
        for (File file : files) {
            String name = file.getName();
            String stamp = timestamp(file);
            if (stamp.compareTo(from) < 0 || !file.isFile()) continue;
            boolean client = name.startsWith("battle.net-");
            if (!client && browser != null) continue;
            try {
                String content = sample(file);
                if (client && content.contains(DUPLICATE)) duplicates++;
                else if (client && !content.isEmpty()) {
                    // A later full client log belongs to another launch, possibly from Explorer.
                    if (primary != null) break;
                    primary = content;
                }
                else if (!client && !content.isEmpty()) browser = content;
            } catch (IOException ignored) { /* Blizzard may be rotating the file. */ }
        }
        if (duplicates > 0) details.append("\nBlizzard reported that another copy was already running.");
        if (primary == null) details.append("\nNo primary Battle.net startup log found for this run.");
        else {
            details.append("\nRead the primary Battle.net startup log.");
            if (primary.contains("Loaded initial catalog")) details.append("\nBlizzard loaded its startup catalog.");
            if (primary.contains("Reporting process: TrackingInfo(uid=battle.net")) details.append("\nThe update agent saw Battle.net running.");
            if (primary.contains("AgentClient failed to connect, CURL error=7"))
                details.append("\nThe client reported an unsuccessful connection to its update agent (curl 7).");
            if (primary.contains("EnableNonClientDpiScaling() failed")) details.append("\nQt reported an unavailable Windows DPI function.");
            if (primary.contains("UAuth: begin loading:")) details.append("\nBlizzard’s sign-in browser began loading a page.");
            Matcher login = LOGIN_RESULT.matcher(primary);
            String status = null;
            while (login.find()) status = login.group(1);
            if ("200".equals(status)) details.append("\nBlizzard reported that the sign-in page loaded (HTTP 200).");
            else if (status != null) details.append("\nBlizzard’s sign-in browser finished with status ").append(status).append('.');
            else details.append("\nThe inspected entries contain no confirmation that the sign-in page loaded.");
        }
        if (browser == null) details.append("\nNo browser log entries found for this run.");
        else {
            details.append("\nBlizzard’s embedded browser wrote a log.");
            if (browser.contains("Internal Vulkan error (-4)"))
                details.append("\nThe embedded browser lost its Vulkan device (error -4).");
            else if (browser.contains("Internal Vulkan error (-7)"))
                details.append("\nThe embedded browser reported an unsupported Vulkan extension (error -7).");
            if (browser.contains("eglInitialize SwANGLE failed") || browser.contains("Failed to create shared context"))
                details.append("\nThe browser reported a graphics context initialization error.");
            if (browser.contains("ssl_client_socket_impl") && browser.contains("handshake failed"))
                details.append("\nThe browser reported a TLS handshake error.");
        }
        return details.toString();
    }

    private static String timestamp(File file) {
        String name = file.getName();
        return name.substring(name.indexOf('-') + 1, name.length() - 4);
    }

    private static String sample(File file) throws IOException {
        try (RandomAccessFile in = new RandomAccessFile(file, "r")) {
            long length = in.length();
            byte[] head = new byte[(int)Math.min(length, BLOCK)];
            in.readFully(head);
            String text = new String(head, StandardCharsets.UTF_8);
            if (length == head.length) return text;
            byte[] tail = new byte[(int)Math.min(length - head.length, BLOCK)];
            in.seek(length - tail.length);
            in.readFully(tail);
            return text + "\n" + new String(tail, StandardCharsets.UTF_8);
        }
    }
}
