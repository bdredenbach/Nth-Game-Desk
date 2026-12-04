package com.winlator.games;

import com.winlator.container.Container;

import java.io.File;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;
import java.text.DateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import java.util.HashMap;
import java.util.Map;
import java.util.function.Consumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Follow Blizzard's bootstrapper on this drive. Only this launch can trigger opening the client. */
public final class BattleSetupSession {
    private static final int MAX_BYTES = 128 * 1024;
    private static final Pattern ERROR_CODE = Pattern.compile("\\bBLZBNT[A-Z0-9]{5,30}\\b");
    private final File setup;
    private final Map<File, Long> offsets = new HashMap<>();
    private File current;
    private boolean launchRequested, complete, exiting;
    private long completeAt;
    private String lastPhase = "", lastError = "";

    public BattleSetupSession(Container container) {
        setup = new File(container.getRootDir(), ".wine/drive_c/ProgramData/Battle.net/Setup");
        for (File file : logs(setup)) offsets.put(file, file.length());
    }

    private static List<File> logs(File setup) {
        List<File> result = new ArrayList<>();
        File[] products = setup.listFiles();
        if (products == null) return result;
        for (File product : products) {
            File[] files = new File(product, "Logs").listFiles((dir, name) ->
                    name.startsWith("battle.net-setup-") && name.endsWith(".log"));
            if (files != null) Collections.addAll(result, files);
        }
        return result;
    }

    private static String tail(File file, long start, long end) throws IOException {
        int count = (int)Math.min(MAX_BYTES, end - start);
        if (count <= 0) return "";
        try (RandomAccessFile in = new RandomAccessFile(file, "r")) {
            in.seek(end - count);
            byte[] bytes = new byte[count];
            in.readFully(bytes);
            return new String(bytes, StandardCharsets.UTF_8);
        }
    }

    // Let the bootstrapper finish its own shutdown after it confirms delivery.
    public synchronized boolean poll(Container container, Consumer<String> stage, boolean sessionEnded) {
        File newest = null;
        for (File file : logs(setup)) {
            if (file.length() == offsets.getOrDefault(file, 0L) || (current != null && file.getName().compareTo(current.getName()) < 0)) continue;
            if (newest == null || file.getName().compareTo(newest.getName()) > 0) newest = file;
        }
        if (newest != null) {
            long end = newest.length(), from = offsets.getOrDefault(newest, 0L);
            try {
                if (!newest.equals(current) || end < from) {
                    current = newest;
                    launchRequested = complete = exiting = false;
                    lastPhase = lastError = "";
                }
                if (end < from) from = 0;
                String added = tail(newest, from, end);
                // A partially written final line is read again on the next poll.
                int newline = added.lastIndexOf('\n');
                if (newline >= 0) {
                    parse(added.substring(0, newline), stage);
                    long partial = added.substring(newline + 1).getBytes(StandardCharsets.UTF_8).length;
                    offsets.put(newest, end - partial);
                }
            } catch (IOException ignored) { /* Blizzard may be rotating its log. */ }
        }
        return complete && (exiting || sessionEnded || android.os.SystemClock.elapsedRealtime() - completeAt >= 8000)
                && BattleClient.installed(container) != null;
    }

    private void parse(String text, Consumer<String> stage) {
        for (String line : text.split("\n")) {
            String phase = phase(line);
            if (!phase.isEmpty() && !phase.equals(lastPhase)) {
                lastPhase = phase;
                stage.accept(phase);
            }
            if (line.contains("Bootstrapper State: STATE_LAUNCH_CLIENT")) launchRequested = true;
            if (!complete && launchRequested && (line.contains("Progress zone changed to: ZONE_DONE")
                    || line.contains("Battle.net launched successfully."))) {
                complete = true;
                completeAt = android.os.SystemClock.elapsedRealtime();
            }
            if (line.contains("Bootstrapper work completed. Shutting down.")) exiting = true;
            Matcher code = ERROR_CODE.matcher(line);
            if (code.find() && !code.group().equals(lastError)) {
                lastError = code.group();
                stage.accept("Blizzard setup reported " + lastError + ".");
            }
        }
    }

    private static String phase(String line) {
        if (line.contains("Bootstrapper State: STATE_SELECT_LANGUAGE")) return "Blizzard opened the language picker.";
        if (line.contains("Bootstrapper State: STATE_START_AGENT")) return "Blizzard is starting its update agent.";
        if (line.contains("Bootstrapper State: STATE_UPDATE_AGENT")) return "Blizzard is updating its agent.";
        if (line.contains("Waiting for user to finish installation configuration")) return "Blizzard is waiting for the install choices.";
        if (line.contains("UI State changed to: UISTATE_RUNNING_INSTALL_PROGRESS")) return "Blizzard is installing the Battle.net client.";
        if (line.contains("Bootstrapper State: STATE_UPDATE_CLIENT")) return "Blizzard is updating the Battle.net client.";
        if (line.contains("Bootstrapper State: STATE_LAUNCH_CLIENT")) return "Blizzard requested the installed Battle.net client.";
        return "";
    }

    public static String previousReport(String report, File drive) {
        if (!report.contains("\nRequested Battle.net-Setup.exe\n")) return report;
        File newest = null;
        for (File file : logs(new File(drive, "ProgramData/Battle.net/Setup")))
            if (newest == null || file.lastModified() > newest.lastModified()) newest = file;
        if (newest == null) return report;
        try {
            String latest = "", error = "";
            for (String line : tail(newest, 0, newest.length()).split("\n")) {
                String phase = phase(line);
                if (!phase.isEmpty()) latest = phase;
                Matcher code = ERROR_CODE.matcher(line);
                if (code.find()) error = "Blizzard setup reported " + code.group() + ".";
            }
            if (!error.isEmpty()) latest += "\n" + error;
            if (latest.trim().isEmpty()) return report;
            return report + "\n\nLatest Blizzard setup log · " + DateFormat.getDateTimeInstance().format(new Date(newest.lastModified()))
                    + "\n" + latest.trim();
        } catch (IOException ignored) { return report; }
    }
}
