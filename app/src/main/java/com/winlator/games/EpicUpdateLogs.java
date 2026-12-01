package com.winlator.games;

import java.io.File;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Epic's Windows service and its child installer report different exit codes. */
public final class EpicUpdateLogs {
    private static final Pattern SERVICE_EXIT = Pattern.compile("Self update install commandlet finished with exit code: (-?[0-9]{1,10})\\b");
    private static final Pattern NO_SELF_UPDATE = Pattern.compile(
            "(?m)^(?:\\[[^\\]\\r\\n]*\\])*Log[A-Za-z0-9_]+: (?:Display: |Verbose: )?Running without self update\\.\\s*$");
    private static final Pattern REQUESTED_EXIT = Pattern.compile(
            "FPlatformMisc::RequestExitWithStatus\\([01],\\s*(-?[0-9]{1,10}),");
    private static final Pattern INSTALL_EXIT = Pattern.compile("LogSelfUpdateInstall: Completed with result (-?[0-9]{1,10})\\.");
    private static final Pattern PHASE = Pattern.compile("LogSelfUpdateService: (Already staged and ready|Stage of update started|Applying update|Launcher is up-to-date(?: with the latest available version)?|Update staging failed)\\.");
    private static final Comparator<File> ORDER = Comparator.comparingLong(File::lastModified).thenComparing(File::getName);
    private final File serviceDir;
    private final File launcherDir;
    private static final class Original {
        final long size;
        final byte[] header;
        Original(RandomAccessFile log) throws IOException {
            size = log.length();
            header = new byte[(int)Math.min(256, size)];
            log.readFully(header);
        }
        long unchangedPrefix(RandomAccessFile log) throws IOException {
            if (size == 0 || log.length() < size) return 0;
            byte[] current = new byte[header.length];
            log.readFully(current);
            return Arrays.equals(header, current) ? size : 0;
        }
    }
    private final Map<Object, Original> originals = new HashMap<>();
    private Map<String, List<Long>> observed;
    private String phase;
    private String serviceResult;
    private String installResult;
    private String installDetail = "";
    private boolean skippedUpdate;
    private String requestedExit;

    public EpicUpdateLogs(File drive) {
        serviceDir = serviceDirectory(drive);
        launcherDir = new File(drive, "users/xuser/AppData/Local/EpicGamesLauncher/Saved/Logs");
        for (File dir : new File[]{launcherDir, serviceDir}) {
            for (File file : files(dir)) {
                try (RandomAccessFile log = new RandomAccessFile(file, "r")) {
                    BasicFileAttributes info = Files.readAttributes(file.toPath(), BasicFileAttributes.class);
                    originals.put(identity(file, info), new Original(log));
                } catch (IOException ignored) { /* The launcher rotates logs during startup. */ }
            }
        }
    }

    private static File serviceDirectory(File drive) {
        return new File(drive, "ProgramData/Epic/EpicGamesLauncher/Logs");
    }

    private static File[] files(File dir) {
        File[] found = dir.listFiles((parent, name) -> name.endsWith(".log")
                && (name.equals("EpicGamesLauncher.log") || name.startsWith("EpicGamesLauncher-backup-")
                || name.startsWith("EpicGamesUpdaterService-") || name.startsWith("EpicGamesUpdater-")));
        if (found == null) return new File[0];
        return found;
    }

    private static Object identity(File file, BasicFileAttributes info) {
        return info.fileKey() != null ? info.fileKey() : file.getAbsolutePath();
    }

    private static String tail(File file, Original original) throws IOException {
        try (RandomAccessFile log = new RandomAccessFile(file, "r")) {
            long end = log.length();
            long start = Math.max(end - 65536, original == null ? 0 : original.unchangedPrefix(log));
            log.seek(start);
            byte[] bytes = new byte[(int)(end - start)];
            log.readFully(bytes);
            return new String(bytes, StandardCharsets.UTF_8);
        }
    }

    private static String lastMatch(Pattern pattern, String text) {
        Matcher matcher = pattern.matcher(text);
        String code = null;
        while (matcher.find()) code = matcher.group(1);
        return code;
    }

    /** Identify the last service invocation, including when upgrading from a previous APK. */
    public static String recoverableServiceRun(File drive) {
        File[] files = serviceDirectory(drive).listFiles((dir, name) ->
                name.startsWith("EpicGamesUpdaterService-") && name.endsWith(".log"));
        if (files == null || files.length == 0) return null;
        File latest = java.util.Collections.max(Arrays.asList(files), ORDER);
        try {
            // Wait for service shutdown before offering an interactive run of the same installer.
            String text = tail(latest, null);
            if ("777006".equals(lastMatch(SERVICE_EXIT, text)) && text.contains("Application finished with code "))
                return latest.getName();
        } catch (IOException ignored) { }
        return null;
    }

    public Map<String, List<Long>> activity() {
        Map<String, List<Long>> result = new HashMap<>();
        for (File dir : new File[]{launcherDir, serviceDir}) for (File file : files(dir)) {
            result.put(file.getAbsolutePath(), Arrays.asList(file.lastModified(), file.length()));
        }
        return result;
    }

    public synchronized String summary() {
        Map<String, List<Long>> current = activity();
        if (!current.equals(observed)) {
            for (File dir : new File[]{launcherDir, serviceDir}) {
                File[] ordered = files(dir);
                Arrays.sort(ordered, ORDER);
                for (File file : ordered) {
                    try {
                        BasicFileAttributes info = Files.readAttributes(file.toPath(), BasicFileAttributes.class);
                        String text = tail(file, originals.get(identity(file, info)));
                        String step = lastMatch(PHASE, text);
                        if (dir.equals(launcherDir)) {
                            if (step != null) phase = step;
                            if (!skippedUpdate && NO_SELF_UPDATE.matcher(text).find()) skippedUpdate = true;
                            String exit = lastMatch(REQUESTED_EXIT, text);
                            if (exit != null) requestedExit = exit;
                        }
                        String service = lastMatch(SERVICE_EXIT, text);
                        if (service != null && dir.equals(serviceDir)) serviceResult = service;
                        String install = lastMatch(INSTALL_EXIT, text);
                        if (install != null && dir.equals(launcherDir)) {
                            installResult = install;
                            installDetail = "";
                            if (!"0".equals(install) && text.contains("Failed to get buildinfo for manifest hash"))
                                installDetail = " Epic could not retrieve build information for the update manifest.";
                            else if (!"0".equals(install) && text.contains("Staging directory missing"))
                                installDetail = " Epic could not find its staged update directory.";
                        }
                    } catch (IOException ignored) { /* Another read sees the rotated file. */ }
                }
            }
            observed = current;
        }
        StringBuilder result = new StringBuilder();
        if (phase != null) result.append("Epic updater: ").append(phase).append('.');
        if (serviceResult != null && result.length() != 0) result.append('\n');
        if (serviceResult != null) result.append("Epic’s Windows service reported installer exit code ").append(serviceResult).append('.');
        if (installResult != null) {
            if (result.length() != 0) result.append('\n');
            result.append("Epic’s update installer recorded result ").append(installResult).append('.').append(installDetail);
        }
        if (skippedUpdate) {
            if (result.length() != 0) result.append('\n');
            result.append("Epic confirmed it was running without self-update.");
        }
        if (requestedExit != null) {
            if (result.length() != 0) result.append('\n');
            result.append("An Epic launcher log recorded a Windows exit request with status ").append(requestedExit).append('.');
        }
        return result.toString();
    }

    public synchronized boolean installationSucceeded() {
        summary();
        return "0".equals(installResult);
    }
}
