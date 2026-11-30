package com.winlator.games;

import android.app.ActivityManager;
import android.content.Context;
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
    public static final String OPENGL = "nth_epic_opengl";
    public static final String GLADIO = "nth_epic_gladio";

    public static boolean usesGladio(Intent launch) {
        return launch.getBooleanExtra(GLADIO, false) && isStorefront(launch);
    }

    private static final String RENDERER_PREFERENCES = "epic-renderer";
    public final File workingDirectory;
    private final boolean openGl;
    private final boolean gladio;
    private final String executable;
    private final File logFile;
    private final long startedAt = System.currentTimeMillis();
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

    public static boolean prefersOpenGl(Context context, int container, boolean defaultValue) {
        return context.getSharedPreferences(RENDERER_PREFERENCES, Context.MODE_PRIVATE)
                .getBoolean(Integer.toString(container), defaultValue);
    }

    public static void rememberOpenedRenderer(Context context, Intent launch) {
        int container = launch.getIntExtra("container_id", -1);
        if (container >= 0 && isStorefront(launch) && !usesGladio(launch)) {
            context.getSharedPreferences(RENDERER_PREFERENCES, Context.MODE_PRIVATE).edit()
                    .putBoolean(Integer.toString(container), launch.getBooleanExtra(OPENGL, true)).apply();
        }
    }

    public EpicLaunch(Intent intent, Container container) {
        String path = intent.getStringExtra("exec_path");
        gladio = usesGladio(intent);
        openGl = gladio || intent.getBooleanExtra(OPENGL, true);
        executable = WineUtils.unixToDOSPath(path, container);
        workingDirectory = new File(path).getParentFile();
        logFile = new File(container.getRootDir(),
                ".wine/drive_c/users/xuser/AppData/Local/EpicGamesLauncher/Saved/Logs/EpicGamesLauncher.log");
        previousLog = attributes(logFile);
        previousHeader = previousLog == null ? null : readHeader(logFile, previousLog.size());
    }

    public String[] wineArguments() {
        if (openGl) return new String[]{"wine", executable, "-debuglogging", "-opengl"};
        return new String[]{"wine", executable, "-debuglogging"};
    }

    public String rendererName() {
        if (gladio) return "OpenGL (Gladio)";
        return openGl ? "OpenGL" : "Direct3D";
    }

    public static String availableMemory(Context context) {
        ActivityManager manager = context.getSystemService(ActivityManager.class);
        if (manager == null) return "unavailable";
        ActivityManager.MemoryInfo memory = new ActivityManager.MemoryInfo();
        try {
            manager.getMemoryInfo(memory);
        } catch (RuntimeException unavailable) {
            return "unavailable";
        }
        if (memory.totalMem <= 0) return "unavailable";
        return (memory.availMem / 1048576L) + " MiB available" + (memory.lowMemory ? " (Android low-memory flag set)" : "");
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
        } else if ((line.contains("err:wgl:") || line.contains("err:opengl:"))
                && wineError == null) {
            wineError = "Wine reported an OpenGL context or rendering error.";
        } else if (wineError == null) {
            Matcher exception = EXCEPTION.matcher(line);
            if (exception.find()) wineError = "Wine reported an unhandled exception (" + exception.group(1) + ").";
        }
    }

    public String startupFailure(int status) {
        return "Epic closed before showing its launcher window (exit status " + status + ").\n" + startupDetails();
    }

    public String startupDetails() {
        String result = wineError == null ? "" : wineError + "\n";
        BasicFileAttributes current = attributes(logFile);
        if (current == null || current.size() == 0)
            return result + "Epic wrote no launcher log for this attempt.";
        try {
            String tail = newLogTail(logFile);
            return result + (tail.isEmpty() ? "Epic wrote no new launcher log entries." : summarize(tail));
        } catch (IOException unavailable) {
            return result + "Epic’s launcher log could not be read.";
        }
    }

    // Wine may deliver the original exit after Epic has rotated that process's log.
    // The timestamp identifies one restart even if the file moves during the handoff.
    private static final Pattern RESTART = Pattern.compile(
            "(?im)^\\[([0-9.:\\-]+)\\][^\\r\\n]*?(?:Application: Restarting (?:elevated |application )"
                    + "|LogInit: Bootstrap shutdown: Set bShouldPrimeEms=true for restart)");

    public long logModified() {
        return logFile.lastModified();
    }

    public String latestRestart() {
        String latest = restartIn(logFile);
        File[] backups = logFile.getParentFile().listFiles((dir, name) ->
                name.startsWith("EpicGamesLauncher-backup-") && name.endsWith(".log"));
        if (backups != null) for (File file : backups) {
            if (file.lastModified() >= startedAt) {
                String stamp = restartIn(file);
                if (stamp.compareTo(latest) > 0) latest = stamp;
            }
        }
        return latest;
    }

    private String restartIn(File file) {
        String latest = "";
        try {
            Matcher lines = RESTART.matcher(newLogTail(file));
            while (lines.find()) latest = lines.group(1);
        } catch (IOException unavailable) { /* A rotation can also remove the file mid-read. */ }
        return latest;
    }

    private String newLogTail(File file) throws IOException {
        BasicFileAttributes current = Files.readAttributes(file.toPath(), BasicFileAttributes.class);
        try (RandomAccessFile log = new RandomAccessFile(file, "r")) {
            long end = log.length();
            long start = 0;
            if (previousLog != null && end >= previousLog.size()
                    && java.util.Objects.equals(previousLog.fileKey(), current.fileKey())
                    && previousHeader != null && java.util.Arrays.equals(previousHeader, readHeader(file, previousLog.size()))) {
                start = previousLog.size();
            }
            log.seek(Math.max(start, end - 65536));
            byte[] tail = new byte[(int)(end - log.getFilePointer())];
            log.readFully(tail);
            return new String(tail, StandardCharsets.UTF_8);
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
        if (value.contains("failed to compile shader") || value.contains("failed to link glsl"))
            return "Epic reported an OpenGL shader error.";
        if (value.contains("failed to create test device") || value.contains("failed to create device [")
                || value.contains("failed to create d3d") || value.contains("unsupported graphics")
                || value.contains("dxgi_error_device_removed"))
            return "Epic reported a graphics initialization or device error.";
        if (value.contains("could not resolve host") || value.contains("couldn't resolve host"))
            return "Epic could not resolve a service hostname.";
        if (value.contains("request failed") || value.contains("connection timed out"))
            return "Epic logged a failed network request.";
        if (value.contains("logslateopengl:")) return "Epic reached its OpenGL renderer.";
        if (value.contains("selected d3d11 description:")) return "Epic selected a Direct3D 11 adapter.";
        if (value.contains("testing d3d11 adapter:")) return "Epic reached the Direct3D 11 adapter test.";
        if (value.contains("logstandalonerenderer")) return "Epic reached graphics initialization.";
        if (value.contains("logslate")) return "Epic reached user interface initialization.";
        return "Epic wrote a launcher log for this attempt.";
    }
}
