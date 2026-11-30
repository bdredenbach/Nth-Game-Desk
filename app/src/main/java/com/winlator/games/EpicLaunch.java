package com.winlator.games;

import android.content.Intent;

import com.winlator.container.Container;
import com.winlator.core.WineUtils;

import java.io.File;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** A storefront session owns the Epic client process. Game shortcuts use the controller bridge. */
public final class EpicLaunch {
    public final File workingDirectory;
    private final String executable;
    private final File logFile;
    private final BasicFileAttributes previousLog;
    private final byte[] previousHeader;
    private volatile String wineError;
    private static final Pattern MISSING_DLL = Pattern.compile(
            "err:module:import_dll Library ([a-z0-9_.+-]{1,80}\\.dll) .*not found", Pattern.CASE_INSENSITIVE);
    private static final Pattern EXCEPTION = Pattern.compile(
            "Unhandled (?:exception|page fault).*?\\b(0x[0-9a-f]{8})\\b", Pattern.CASE_INSENSITIVE);

    public static boolean isStorefront(Intent intent) {
        String path = intent.getStringExtra("exec_path");
        return EpicClient.ID.equals(intent.getStringExtra("nth_game_id"))
                && intent.getBooleanExtra("nth_game", false) && !intent.getBooleanExtra("nth_installer", false)
                && path != null && "EpicGamesLauncher.exe".equalsIgnoreCase(new File(path).getName());
    }

    public EpicLaunch(Intent intent, Container container) {
        String path = intent.getStringExtra("exec_path");
        executable = WineUtils.unixToDOSPath(path, container);
        workingDirectory = new File(path).getParentFile();
        logFile = new File(container.getRootDir(),
                ".wine/drive_c/users/xuser/AppData/Local/EpicGamesLauncher/Saved/Logs/EpicGamesLauncher.log");
        previousLog = attributes(logFile);
        previousHeader = previousLog == null ? null : readHeader(logFile, previousLog.size());
    }

    public String[] wineArguments() {
        return new String[]{"wine", executable, "-debuglogging"};
    }

    public static boolean isClientWindow(String windowClass, String title, int width, int height) {
        // Wine also creates tiny IME and renderer-probe windows owned by Epic.
        if (width < 120 || height < 64 || title.trim().isEmpty() || "explorer.exe".equalsIgnoreCase(windowClass)
                || "WineD3D fake window".equalsIgnoreCase(title) || "Default IME".equalsIgnoreCase(title)) return false;
        return "EpicGamesLauncher.exe".equalsIgnoreCase(windowClass)
                || "Epic Games Launcher".equalsIgnoreCase(title.trim())
                || ("EpicWebHelper.exe".equalsIgnoreCase(windowClass)
                    && title.toLowerCase(Locale.ROOT).contains("epic games"));
    }

    public void observeWineOutput(String line) {
        Matcher dll = MISSING_DLL.matcher(line);
        if (dll.find()) {
            wineError = "Wine could not load " + dll.group(1) + ".";
        } else if (wineError == null) {
            Matcher exception = EXCEPTION.matcher(line);
            if (exception.find()) wineError = "Wine reported an unhandled exception (" + exception.group(1) + ").";
        }
    }

    public String startupFailure(int status) {
        String result = "Epic closed before showing its launcher window (exit status " + status + ").";
        if (wineError != null) result += "\n" + wineError;
        BasicFileAttributes current = attributes(logFile);
        if (current == null || current.size() == 0)
            return result + "\nEpic wrote no launcher log for this attempt.";
        try (RandomAccessFile log = new RandomAccessFile(logFile, "r")) {
            long end = log.length();
            long start = 0;
            if (previousLog != null && end >= previousLog.size()
                    && java.util.Objects.equals(previousLog.fileKey(), current.fileKey())
                    && previousHeader != null && java.util.Arrays.equals(previousHeader, readHeader(logFile, previousLog.size()))) {
                start = previousLog.size();
            }
            if (start == end) return result + "\nEpic wrote no new launcher log entries.";
            log.seek(Math.max(start, end - 65536));
            byte[] tail = new byte[(int)(end - log.getFilePointer())];
            log.readFully(tail);
            return result + "\n" + summarize(new String(tail, StandardCharsets.UTF_8));
        } catch (IOException unavailable) {
            return result + "\nEpic’s launcher log could not be read.";
        }
    }

    private static byte[] readHeader(File file, long length) {
        try (RandomAccessFile input = new RandomAccessFile(file, "r")) {
            byte[] header = new byte[(int)Math.min(length, 256)];
            input.readFully(header);
            return header;
        } catch (IOException unavailable) { return null; }
    }

    private static BasicFileAttributes attributes(File file) {
        try { return Files.readAttributes(file.toPath(), BasicFileAttributes.class); }
        catch (IOException unavailable) { return null; }
    }

    // Return fixed descriptions only. Epic's log can contain URLs and account-specific values.
    private static String summarize(String tail) {
        String value = tail.toLowerCase(Locale.ROOT);
        if (value.contains("fatal error") || value.contains("unhandled exception"))
            return "Epic logged a fatal error.";
        if (value.contains("failed to create d3d") || value.contains("unsupported graphics")
                || value.contains("dxgi_error_device_removed"))
            return "Epic reported a graphics initialization or device error.";
        if (value.contains("could not resolve host") || value.contains("couldn't resolve host"))
            return "Epic could not resolve a service hostname.";
        if (value.contains("request failed") || value.contains("connection timed out"))
            return "Epic logged a failed network request.";
        if (value.contains("logstandalonerenderer")) return "Epic reached graphics initialization.";
        if (value.contains("logslate")) return "Epic reached user interface initialization.";
        return "Epic wrote a launcher log for this attempt.";
    }
}
