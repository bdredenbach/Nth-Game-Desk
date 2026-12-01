package com.winlator.games;

import android.app.ActivityManager;
import android.content.Context;
import android.content.Intent;

import com.winlator.container.Container;
import com.winlator.core.EnvVars;
import com.winlator.core.WineUtils;
import com.winlator.xenvironment.components.GuestProgramLauncherComponent.CommandRunner;

import java.io.File;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeoutException;
import java.util.function.Consumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** A storefront session owns the Epic client process. Game shortcuts use the controller bridge. */
public final class EpicLaunch {
    public static final String REPAIR_SERVICE_RUN = "nth_epic_repair_service_run";
    public final String repairServiceRun;
    public final EpicUpdateLogs updateLogs;
    private final File drive;
    private String lastUpdateReport = "";

    public static String pendingRepair(Context context, File drive) {
        String run = EpicUpdateLogs.recoverableServiceRun(drive);
        String completed = context.getSharedPreferences("epic-updates", Context.MODE_PRIVATE).getString(drive.getPath(), null);
        return run != null && !run.equals(completed) ? run : null;
    }

    public void confirmRepairAvailable(Context context) {
        if (!repairServiceRun.equals(pendingRepair(context, drive)))
            throw new IllegalStateException("The previous Epic update is no longer awaiting foreground recovery. Open Epic again.");
    }

    public void markRepaired(Context context) {
        context.getSharedPreferences("epic-updates", Context.MODE_PRIVATE).edit().putString(drive.getPath(), repairServiceRun).commit();
    }

    public synchronized void recordUpdateResult(Consumer<String> report) {
        String result = updateLogs.summary();
        if (!result.isEmpty() && !result.equals(lastUpdateReport)) {
            lastUpdateReport = result;
            report.accept(result);
        }
    }

    public static final String OPENGL = "nth_epic_opengl";
    public static final String GLADIO = "nth_epic_gladio";

    public static final String DXVK = "nth_epic_dxvk";
    public static final String SKIP_SELF_UPDATE = "nth_epic_skip_self_update";
    public final boolean skipSelfUpdate;
    public static final String SOFTWARE = "nth_epic_software";
    public static final String WINE_VULKAN = "nth_epic_wine_vulkan";

    public static String graphicsOption(Intent intent) {
        if (isStorefront(intent) && intent.getBooleanExtra(SOFTWARE, false)) return SOFTWARE;
        if (!usesGladio(intent)) return null;
        if (intent.getBooleanExtra(DXVK, false)) return DXVK;
        return intent.getBooleanExtra(WINE_VULKAN, false) ? WINE_VULKAN : GLADIO;
    }

    public static boolean usesDxvk(Intent launch) {
        return DXVK.equals(graphicsOption(launch));
    }

    public static boolean usesGladio(Intent launch) {
        return launch.getBooleanExtra(GLADIO, false) && isStorefront(launch);
    }

    private static final String RENDERER_PREFERENCES = "epic-renderer";
    public final File workingDirectory;
    private final boolean openGl;
    private final String graphicsOption;
    private final boolean dxvk;
    private File dxvkLog;
    private volatile String dxvkFeature;
    private volatile String dxvkFailure;
    private boolean softwareLoaded;
    private final Map<String, String> wineImages = new ConcurrentHashMap<>();
    private static final Pattern WINE_PID = Pattern.compile("^\\s*([0-9a-fA-F]{4,8}):[0-9a-fA-F]{4,8}:");
    private static final Pattern EPIC_IMAGE = Pattern.compile(
            "\\\\(EpicGamesLauncher|EpicWebHelper|EpicGamesUpdater|EOSOverlayRenderer-Win64-Shipping|CrashReportClient)\\.exe\" at ",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern LAST_GL_ERROR = Pattern.compile("\\blast error (0x[0-9a-f]{1,8}|[0-9]{1,10})\\b", Pattern.CASE_INSENSITIVE);
    private static final Pattern DXVK_EXTENSION = Pattern.compile("Required Vulkan extension (VK_[A-Za-z0-9_]{1,96}) not supported");
    private static final Pattern DXVK_FEATURE = Pattern.compile("Using feature level D3D_FEATURE_LEVEL_([0-9]{1,2})_([0-9])\\b");
    private final Set<Object> restartingLogs = new HashSet<>();
    private final String executable;
    private final File logFile;
    private final Set<String> existingBackups;
    private final BasicFileAttributes previousLog;
    private final byte[] previousHeader;
    private volatile String wineError;
    private volatile String wineException;
    private final Set<String> missingDlls = new LinkedHashSet<>();
    private volatile boolean wineCommandStreamFailed;
    private volatile String firstWineDeviceError;
    private volatile String lastWineDeviceError;
    private static final Pattern GRAPHICS_RESULT = Pattern.compile("\\b(VK_ERROR_[A-Z0-9_]{1,64}|0x[0-9a-fA-F]{8})\\b");
    private static final Pattern WINE_DEVICE_ERROR = Pattern.compile(
            "(?:err|warn):(?:d3d|d3d11|dxgi|vulkan):([a-zA-Z0-9_]{1,90}) [^\\r\\n]*?(?:failed|could not|not supported|unsupported)", Pattern.CASE_INSENSITIVE);
    private volatile boolean epicConnectionFailed;
    private boolean browserHelperSeen;
    private boolean crashReporterSeen;
    private volatile String epicCurlError;
    private final Set<String> reportedNetworkEvents = new HashSet<>();
    private volatile boolean resolverThreadFailed;
    private static final Pattern CURL_ERROR = Pattern.compile("libcurl error: ([0-9]{1,3})\\b");
    private static final String GENERIC_GL_ERROR = "Wine reported an OpenGL context or rendering error.";
    private static final Pattern MISSING_DLL = Pattern.compile(
            "err:module:import_dll Library ([a-z0-9_.+-]{1,80}\\.dll) .*not found", Pattern.CASE_INSENSITIVE);
    private static final Pattern EXCEPTION = Pattern.compile(
            "Unhandled exception(?: code)?[ :]+(?:0x)?([0-9a-f]{8})\\b", Pattern.CASE_INSENSITIVE);

    private static final Pattern DEVICE_ERROR_CODE = Pattern.compile(
            "failed to create device \\[(0x[0-9a-f]{8})\\]");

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
        if (container >= 0 && isStorefront(launch) && graphicsOption(launch) == null) {
            context.getSharedPreferences(RENDERER_PREFERENCES, Context.MODE_PRIVATE).edit()
                    .putBoolean(Integer.toString(container), launch.getBooleanExtra(OPENGL, true)).apply();
        }
    }

    public EpicLaunch(Intent intent, Container container) {
        String path = intent.getStringExtra("exec_path");
        drive = new File(container.getRootDir(), ".wine/drive_c");
        updateLogs = new EpicUpdateLogs(drive);
        repairServiceRun = intent.getStringExtra(REPAIR_SERVICE_RUN);
        graphicsOption = graphicsOption(intent);
        skipSelfUpdate = repairServiceRun == null && SOFTWARE.equals(graphicsOption)
                && intent.getBooleanExtra(SKIP_SELF_UPDATE, false);
        dxvk = DXVK.equals(graphicsOption);
        openGl = usesOpenGl(graphicsOption, intent);
        executable = WineUtils.unixToDOSPath(path, container);
        workingDirectory = new File(path).getParentFile();
        logFile = new File(container.getRootDir(),
                ".wine/drive_c/users/xuser/AppData/Local/EpicGamesLauncher/Saved/Logs/EpicGamesLauncher.log");
        File[] backups = backupLogs();
        existingBackups = new HashSet<>();
        if (backups != null) for (File file : backups) existingBackups.add(file.getName());
        previousLog = attributes(logFile);
        previousHeader = previousLog == null ? null : readHeader(logFile, previousLog.size());
    }

    public String[] wineArguments() {
        if (repairServiceRun != null)
            return new String[]{"wine", executable, "-Commandlet=selfupdateinstall", "-debuglogging", "-opengl"};
        if (skipSelfUpdate) return new String[]{"wine", executable, "-debuglogging", "-noselfupdate"};
        if (openGl) return new String[]{"wine", executable, "-debuglogging", "-opengl"};
        return new String[]{"wine", executable, "-debuglogging"};
    }

    public void prepareUpdateService(CommandRunner command, Consumer<String> report) throws InterruptedException {
        String helper = "EpicGamesUpdater.exe";
        if (!new File(workingDirectory, helper).isFile()) return;
        String path = executable.substring(0, executable.lastIndexOf('\\') + 1) + helper;
        String operation = "check";
        try {
            report.accept("Checking the Epic Games Updater service.");
            int status = command.run("wine", path, "queryinstallation");
            if (status == 3) {
                operation = "installation";
                report.accept("Registering the Epic Games Updater service on the Windows drive.");
                status = command.run("wine", path, "install");
                if (status == 0) {
                    operation = "verification";
                    status = command.run("wine", path, "queryinstallation");
                }
            }
            if (status == 0) report.accept("Epic Games Updater service ready.");
            else report.accept("Epic updater service " + operation + " returned " + status + ". Continuing to the launcher.");
        } catch (TimeoutException timeout) {
            report.accept("Epic updater service " + operation + " timed out. Continuing to the launcher.");
        } catch (IOException unavailable) {
            report.accept("Could not run the Epic updater service " + operation + ". Continuing to the launcher.");
        }
    }

    public static String rendererName(Intent launch) {
        String option = graphicsOption(launch);
        return rendererName(option, usesOpenGl(option, launch));
    }

    private static boolean usesOpenGl(String option, Intent launch) {
        if (SOFTWARE.equals(option)) return false;
        return GLADIO.equals(option) || launch.getBooleanExtra(OPENGL, true);
    }

    public String rendererName() {
        return rendererName(graphicsOption, openGl);
    }

    private static String rendererName(String graphicsOption, boolean openGl) {
        if (SOFTWARE.equals(graphicsOption)) return "Direct3D with Mesa software rendering";
        if (DXVK.equals(graphicsOption)) return openGl ? "OpenGL (Gladio) + DXVK" : "Direct3D over DXVK";
        if (WINE_VULKAN.equals(graphicsOption)) return openGl ? "OpenGL (Gladio) + WineD3D Vulkan" : "Direct3D over WineD3D Vulkan";
        if (GLADIO.equals(graphicsOption)) return "OpenGL (Gladio)";
        return openGl ? "OpenGL" : "Direct3D";
    }

    private long leastAvailableBytes = Long.MAX_VALUE;
    private int memorySamples;
    private boolean lowMemorySeen;
    private boolean samplingFinished;

    private static ActivityManager.MemoryInfo readMemory(Context context) {
        ActivityManager manager = context.getSystemService(ActivityManager.class);
        if (manager == null) return null;
        ActivityManager.MemoryInfo memory = new ActivityManager.MemoryInfo();
        try {
            manager.getMemoryInfo(memory);
        } catch (RuntimeException unavailable) {
            return null;
        }
        return memory.totalMem > 0 ? memory : null;
    }

    public synchronized void sampleMemory(Context context) {
        if (samplingFinished) return;
        ActivityManager.MemoryInfo memory = readMemory(context);
        if (memory != null) {
            leastAvailableBytes = Math.min(leastAvailableBytes, memory.availMem);
            lowMemorySeen |= memory.lowMemory;
            memorySamples++;
        }
    }

    public synchronized String finishMemorySampling() {
        samplingFinished = true;
        if (memorySamples == 0) return "";
        return "Android memory samples before process exit: " + memorySamples
                + ", lowest available " + (leastAvailableBytes / 1048576L) + " MiB, low-memory flag "
                + (lowMemorySeen ? "observed." : "clear in these samples.");
    }

    public static String availableMemory(Context context) {
        ActivityManager.MemoryInfo memory = readMemory(context);
        if (memory == null) return "unavailable";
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

    public void configureGraphicsEnvironment(EnvVars env, File tmpDir) {
        boolean software = SOFTWARE.equals(graphicsOption);
        if (software) {
            // The mobile GL profile can cap the desktop software context at OpenGL 3.1.
            env.remove("MESA_GL_VERSION_OVERRIDE");
            env.remove("MESA_GLSL_VERSION_OVERRIDE");
            env.remove("MESA_EXTENSION_OVERRIDE");
            env.remove("MESA_NO_ERROR");
            env.put("LIBGL_ALWAYS_SOFTWARE", "1");
            env.put("GALLIUM_DRIVER", "llvmpipe");
            env.put("LP_NUM_THREADS", "2");
            // Epic has local Win64 Mesa DLLs. Helpers in other folders can use Wine’s OpenGL.
            String overrides = env.get("WINEDLLOVERRIDES");
            env.put("WINEDLLOVERRIDES", (overrides.isEmpty() ? "" : overrides + ";") + "opengl32=n,b");
            env.put("WINEDEBUG", env.get("WINEDEBUG") + ",+pid,trace+loaddll");
        }
        if (software || WINE_VULKAN.equals(graphicsOption)) {
            // The explicit session choice wins over a drive's renderer override.
            StringBuilder config = new StringBuilder(software ? "renderer=gl" : "renderer=vulkan");
            for (String field : env.get("WINE_D3D_CONFIG").split(",")) {
                if (!field.isEmpty() && !field.trim().startsWith("renderer=")) config.append(',').append(field);
            }
            env.put("WINE_D3D_CONFIG", config);
        }
        if (!dxvk) return;
        env.put("DXVK_LOG_LEVEL", "info");
        env.put("DXVK_LOG_PATH", "Z:\\tmp");
        dxvkLog = new File(tmpDir, "EpicGamesLauncher_d3d11.log");
    }

    private String dxvkDetails() {
        boolean wroteLog = false;
        if (dxvkLog != null) {
            for (File file : new File[]{dxvkLog, new File(dxvkLog.getParentFile(), "EpicGamesLauncher_dxgi.log")}) {
                if (!file.isFile() || file.length() == 0) continue;
                wroteLog = true;
                try (RandomAccessFile log = new RandomAccessFile(file, "r")) {
                    long end = log.length();
                    byte[] tail = new byte[(int)Math.min(end, 32_768)];
                    log.seek(end - tail.length);
                    log.readFully(tail);
                    observeDxvk(new String(tail, StandardCharsets.UTF_8));
                } catch (IOException ignored) { /* Epic can rotate either log during a restart. */ }
            }
        }
        String result = dxvkFailure == null ? "" : dxvkFailure + "\n";
        if (dxvkFeature != null)
            return result + "DXVK reported Direct3D feature level " + dxvkFeature + " during this session.\n";
        if (!wroteLog && dxvkFailure != null) return result;
        if (wroteLog)
            return result + "DXVK wrote a graphics log but has not reported a Direct3D feature level.\n";
        return "No Epic DXVK graphics log or Direct3D feature level was observed.\n";
    }

    private void observeDxvk(String text) {
        Matcher feature = DXVK_FEATURE.matcher(text);
        while (feature.find()) dxvkFeature = feature.group(1) + "." + feature.group(2);
        Matcher extension = DXVK_EXTENSION.matcher(text);
        if (extension.find()) dxvkFailure = "DXVK reported missing Vulkan extension " + extension.group(1) + ".";
        else if (dxvkFailure == null && text.contains("D3D11CoreCreateDevice: Requested feature level not supported"))
            dxvkFailure = "DXVK rejected the Direct3D feature levels requested by Epic.";
        else if (dxvkFailure == null && text.contains("DxvkAdapter: Failed to create device"))
            dxvkFailure = "DXVK could not create the Vulkan device.";
        else if (dxvkFailure == null && text.contains("DxvkInstance: Failed to create instance"))
            dxvkFailure = "DXVK could not create the Vulkan instance.";
    }

    public void observeWineOutput(String line) {
        observeWineOutput(line, null);
    }

    private static String curlSummary(String code) {
        String cause;
        switch (code) {
            case "6": cause = "hostname lookup failed"; break;
            case "7": cause = "could not connect to the host or proxy"; break;
            case "28": cause = "the request timed out"; break;
            case "35": cause = "TLS negotiation failed"; break;
            case "60": cause = "certificate verification failed"; break;
            default: cause = "the request failed";
        }
        return "Epic’s network request failed (libcurl code " + code + ", " + cause + ").";
    }

    private synchronized void recordNetworkEvent(String event, Consumer<String> report) {
        if (report != null && reportedNetworkEvents.size() < 12 && reportedNetworkEvents.add(event))
            report.accept(event);
    }

    private static String winePid(String line) {
        Matcher pid = WINE_PID.matcher(line);
        return pid.find() ? pid.group(1).toLowerCase(Locale.ROOT) : "";
    }

    private String graphicsMessage(String line, Matcher failure) {
        String function = failure.group(1);
        String message = "Wine reported a graphics failure in " + function;
        if (function.equals("wined3d_init") && line.contains("Failed to create adapter"))
            message = "WineD3D could not create a graphics adapter";
        else if (function.equals("wined3d_context_gl_set_gl_context")) {
            if (line.contains("Failed to make GL context")) message = "WineD3D could not make the window’s OpenGL context current";
            else if (line.contains("Failed to set pixel format")) message = "WineD3D could not set the window’s OpenGL pixel format";
            else if (line.contains("Fallback to backup window")) message = "WineD3D could not use its backup OpenGL window";
        }
        Matcher lastError = LAST_GL_ERROR.matcher(line);
        Matcher result = GRAPHICS_RESULT.matcher(line);
        if (lastError.find()) message += " (Win32 error " + lastError.group(1) + ")";
        else if (result.find(failure.end())) message += " (" + result.group(1) + ")";
        String owner = wineImages.get(winePid(line));
        return message + (owner == null ? "." : " in " + owner + ".");
    }

    public void observeWineOutput(String line, Consumer<String> report) {
        if (SOFTWARE.equals(graphicsOption) && line.contains("trace:loaddll:build_module Loaded") && wineImages.size() < 64) {
            Matcher image = EPIC_IMAGE.matcher(line);
            if (image.find()) {
                String pid = winePid(line);
                String name = image.group(1);
                if (!pid.isEmpty()) wineImages.putIfAbsent(pid, name + ".exe");
                if (!browserHelperSeen && name.equalsIgnoreCase("EpicWebHelper")) {
                    browserHelperSeen = true;
                    if (report != null) report.accept("Wine loaded Epic’s web browser helper.");
                } else if (!crashReporterSeen && name.equalsIgnoreCase("CrashReportClient")) {
                    crashReporterSeen = true;
                    if (report != null) report.accept("Wine loaded Epic’s crash reporter.");
                }
            }
        }
        if (!softwareLoaded && SOFTWARE.equals(graphicsOption) && line.contains("trace:loaddll:")
                && line.toLowerCase(Locale.ROOT).contains("\\libgallium_wgl.dll\"") && line.trim().endsWith(": native")) {
            softwareLoaded = true;
            if (report != null) report.accept("Wine loaded the Mesa software graphics driver.");
        }
        // The bootstrap and replacement can rotate separate logs. Retain only fixed messages and codes.
        if (line.contains("OSS:") && line.contains("Connection to the server failed")) {
            epicConnectionFailed = true;
            recordNetworkEvent("Epic’s online service reported a connection failure.", report);
        }
        if (line.contains("LogHttp:") && line.contains("getaddrinfo() thread failed to start")) resolverThreadFailed = true;
        if (line.contains("LogHttp:") && line.contains("libcurl error:")) {
            Matcher curl = CURL_ERROR.matcher(line);
            if (curl.find()) {
                epicCurlError = curl.group(1);
                recordNetworkEvent(curlSummary(curl.group(1)), report);
            }
        }
        if (dxvk && (line.contains("D3D11CoreCreateDevice:") || line.contains("DxvkAdapter:")
                || line.contains("Required Vulkan extension") || line.contains("DxvkInstance:"))) observeDxvk(line);
        // Wine lists many optional formats at warning level even on a working adapter.
        if (line.contains("warn:d3d:init_vulkan_format_info Unsupported format ")) return;
        if (line.contains("warn:d3d:wined3d_device_init Failed to create command stream."))
            wineCommandStreamFailed = true;
        Matcher device = WINE_DEVICE_ERROR.matcher(line);
        if (device.find()) {
            String detail = graphicsMessage(line, device);
            if (firstWineDeviceError == null) firstWineDeviceError = detail;
            lastWineDeviceError = detail;
        }
        Matcher dll = MISSING_DLL.matcher(line);
        if (dll.find()) {
            synchronized (missingDlls) {
                missingDlls.add(dll.group(1).toLowerCase(Locale.ROOT));
                if (missingDlls.size() > 4) missingDlls.remove(missingDlls.iterator().next());
            }
        } else if ((line.contains("err:wgl:") || line.contains("err:opengl:"))
                && (wineError == null || GENERIC_GL_ERROR.equals(wineError))) {
            String message = line.toLowerCase(Locale.ROOT);
            if (message.contains("glx extension is missing")) wineError = "Wine could not find the GLX display extension.";
            else if (message.contains("not found in libgl") || message.contains("could not find glxgetprocaddressarb"))
                wineError = "Wine could not load a required OpenGL function.";
            else if (message.contains("unable to activate opengl context") || message.contains("no active wgl context"))
                wineError = "Wine could not activate an OpenGL context.";
            else if (message.contains("no opengl version found")) wineError = "Wine could not read the OpenGL version.";
            else if (message.contains("no opengl extensions found")) wineError = "Wine could not read the OpenGL extensions.";
            else if (message.contains("format not found for drawable visual")) wineError = "Wine could not match the window’s pixel format.";
            else wineError = GENERIC_GL_ERROR;
        }
        if (wineException == null && (line.contains("Unhandled") || line.contains("unhandled"))) {
            Matcher exception = EXCEPTION.matcher(line);
            if (exception.find()) wineException = "Wine reported an unhandled exception (0x" + exception.group(1) + ").";
            else if (line.toLowerCase(Locale.ROOT).contains("unhandled page fault"))
                wineException = "Wine reported an unhandled page fault.";
        }
    }

    public String startupFailure(int status) {
        return "Epic closed before showing its launcher window (exit status " + status + ").\n" + startupDetails();
    }

    public String startupDetails() {
        String result = epicConnectionFailed ? "Epic’s online service reported a connection failure during this run.\n" : "";
        if (resolverThreadFailed) result += "Epic could not start its network lookup thread.\n";
        if (epicCurlError != null) result += curlSummary(epicCurlError) + "\n";
        synchronized (missingDlls) {
            for (String name : missingDlls) result += "Wine could not load " + name + ".\n";
        }
        if (wineError != null) result += wineError + "\n";
        if (wineException != null) result += wineException + "\n";
        if (wineCommandStreamFailed) result += "WineD3D could not create its graphics command stream.\n";
        String first = firstWineDeviceError, last = lastWineDeviceError;
        if (first != null) result += first + "\n";
        if (last != null && !last.equals(first)) result += last + "\n";
        if (dxvk) result += dxvkDetails();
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
    // A process can write both lines for one restart, then rotate the log.
    private static final Pattern RESTART = Pattern.compile(
            "(?im)^\\[([0-9.:\\-]+)\\][^\\r\\n]*?(?:Application: Restarting (?:elevated |application )"
                    + "|LogInit: Bootstrap shutdown: Set bShouldPrimeEms=true for restart)");

    public Map<String, List<Long>> updateLogActivity() {
        return updateLogs.activity();
    }

    private File[] backupLogs() {
        return logFile.getParentFile().listFiles((dir, name) ->
                name.startsWith("EpicGamesLauncher-backup-") && name.endsWith(".log"));
    }

    public boolean replacementStarted() {
        // Epic writes this setting near the beginning of its replacement log.
        BasicFileAttributes current = attributes(logFile);
        if (current == null || current.size() == 0) return false;
        try (RandomAccessFile log = new RandomAccessFile(logFile, "r")) {
            String text = sameLog(log, current) ? newLogTail(log, previousLog.size())
                    : new String(readBytesAtStart(log, 8192), StandardCharsets.UTF_8);
            return FORCED_RESTART.matcher(text).find();
        } catch (IOException ignored) { return false; }
    }

    private static final Pattern FORCED_RESTART = Pattern.compile("(?im)^AppSettings: ForcedRestart: true[\\t ]*\\r?$");

    public boolean latestDeviceFailed() {
        try {
            String log = newLogTail(logFile).toLowerCase(Locale.ROOT);
            int failure = log.lastIndexOf("failed to create device [");
            return failure >= 0 && failure > log.lastIndexOf("selected d3d11 description:");
        } catch (IOException unavailable) { return false; }
    }

    private static final Pattern SESSION_ID = Pattern.compile("Session CrashGUID >\\s*(UECC-[A-Za-z0-9-]+)");
    private static final Pattern LOG_OPEN = Pattern.compile("Log file open, ([^\\r\\n]+)");

    public synchronized int restartRequests() {
        recordRestart(logFile);
        File[] backups = backupLogs();
        if (backups != null) for (File file : backups) {
            if (!existingBackups.contains(file.getName())) recordRestart(file);
        }
        return restartingLogs.size();
    }

    private void recordRestart(File file) {
        BasicFileAttributes current = attributes(file);
        if (current == null) return;
        try (RandomAccessFile log = new RandomAccessFile(file, "r")) {
            Matcher event = RESTART.matcher(newLogTail(log, sameLog(log, current) ? previousLog.size() : 0));
            if (!event.find()) return;
            // Read the session identity from the same descriptor, even if Epic renames the file.
            String text = new String(readBytesAtStart(log, 4096), StandardCharsets.UTF_8);
            Matcher session = SESSION_ID.matcher(text);
            Matcher opened = LOG_OPEN.matcher(text);
            if (session.find()) restartingLogs.add(session.group(1));
            else if (opened.find()) restartingLogs.add(opened.group(1));
            else restartingLogs.add(current.fileKey() != null ? current.fileKey() : event.group(1));
        } catch (IOException unavailable) { /* The updater can move the file between reads. */ }
    }

    private String newLogTail(File file) throws IOException {
        BasicFileAttributes current = Files.readAttributes(file.toPath(), BasicFileAttributes.class);
        try (RandomAccessFile log = new RandomAccessFile(file, "r")) {
            return newLogTail(log, sameLog(log, current) ? previousLog.size() : 0);
        }
    }

    private boolean sameLog(RandomAccessFile log, BasicFileAttributes current) throws IOException {
        return previousLog != null && previousLog.size() > 0 && log.length() >= previousLog.size()
                && java.util.Objects.equals(previousLog.fileKey(), current.fileKey()) && previousHeader != null
                && java.util.Arrays.equals(previousHeader, readBytesAtStart(log, previousHeader.length));
    }

    private static String newLogTail(RandomAccessFile log, long start) throws IOException {
        long end = log.length();
        log.seek(Math.min(end, Math.max(start, end - 65536)));
        byte[] tail = new byte[(int)(end - log.getFilePointer())];
        log.readFully(tail);
        return new String(tail, StandardCharsets.UTF_8);
    }

    private static byte[] readBytesAtStart(RandomAccessFile log, int limit) throws IOException {
        log.seek(0);
        byte[] header = new byte[(int)Math.min(log.length(), limit)];
        log.readFully(header);
        return header;
    }

    private static byte[] readHeader(File file, long length) {
        try (RandomAccessFile input = new RandomAccessFile(file, "r")) {
            return readBytesAtStart(input, (int)Math.min(length, 256));
        } catch (IOException unavailable) { return null; }
    }

    private static BasicFileAttributes attributes(File file) {
        try { return Files.readAttributes(file.toPath(), BasicFileAttributes.class); }
        catch (IOException unavailable) { return null; }
    }

    private static final Pattern UPDATE_QUERY_EXIT = Pattern.compile(
            "queryinstallation - failed with exit code: ([0-9]{1,8})\\b");

    // Return fixed descriptions only. Epic's log can contain URLs and account-specific values.
    private static String summarize(String tail) {
        String value = tail.toLowerCase(Locale.ROOT);
        StringBuilder report = new StringBuilder();
        if (value.contains("no local manifest loaded in handlelaunchermanifestloaded")) {
            report.append("Epic’s updater found no local launcher manifest.\n");
        }
        Matcher query = UPDATE_QUERY_EXIT.matcher(value);
        if (query.find()) {
            report.append("Epic’s updater queried the Windows installation and returned exit code ")
                    .append(query.group(1)).append(".\n");
        }
        if (report.length() == 0 && value.contains("logselfupdateservice: error:")) {
            report.append("Epic’s self-update service logged an error.\n");
        }
        if (value.contains("getaddrinfo() thread failed to start"))
            report.append("Epic’s launcher log reported that its network lookup thread could not start.\n");
        Matcher curl = CURL_ERROR.matcher(value);
        if (curl.find()) report.append(curlSummary(curl.group(1))).append('\n');
        if (value.contains("oss: connection to the server failed"))
            report.append("Epic’s online service reported a connection failure.\n");
        if (value.contains("could not resolve host") || value.contains("couldn't resolve host"))
            report.append("Epic could not resolve a service hostname.\n");
        else if (value.contains("request failed") || value.contains("connection timed out"))
            report.append("Epic logged a failed network request.\n");

        String client = clientDetails(value);
        if (client != null) report.append(client);
        return report.length() == 0 ? "Epic wrote a launcher log for this attempt." : report.toString().trim();
    }

    private static String clientDetails(String value) {
        if (value.contains("fatal error") || value.contains("unhandled exception"))
            return "Epic logged a fatal error.";
        if (value.contains("failed to compile shader") || value.contains("failed to link glsl"))
            return "Epic reported an OpenGL shader error.";
        // Epic may reject one adapter before it selects another.
        int selected = value.lastIndexOf("selected d3d11 description:");
        String adapter = selected < 0 ? value : value.substring(selected);
        Matcher deviceCode = DEVICE_ERROR_CODE.matcher(adapter);
        if (deviceCode.find()) {
            if (adapter.indexOf("failed to create test device", deviceCode.end()) >= 0)
                return "Epic’s Direct3D adapter test failed (" + deviceCode.group(1) + ").";
            return "Epic could not create its graphics device (" + deviceCode.group(1) + ").";
        }
        if (value.contains("dxgi_error_device_removed")) return "Epic reported that the Direct3D device was removed.";
        if (adapter.contains("failed to create test device")) return "Epic could not create a device during the Direct3D 11 adapter test.";
        if (value.contains("failed to create d3d")) return "Epic could not create its Direct3D device.";
        if (adapter.contains("failed to create device [")) return "Epic could not create its graphics device.";
        if (value.contains("unsupported graphics")) return "Epic reported unsupported graphics.";
        if (selected >= 0) return "Epic selected a Direct3D 11 adapter.";
        if (value.contains("logslateopengl:")) return "Epic reached its OpenGL renderer.";
        if (value.contains("testing d3d11 adapter:")) return "Epic reached the Direct3D 11 adapter test.";
        if (value.contains("logstandalonerenderer")) return "Epic reached graphics initialization.";
        if (value.contains("logslate")) return "Epic reached user interface initialization.";
        return null;
    }
}
