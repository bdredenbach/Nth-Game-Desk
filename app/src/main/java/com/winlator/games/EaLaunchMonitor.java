package com.winlator.games;

import android.app.ActivityManager;
import android.content.Context;
import android.os.Debug;
import android.os.SystemClock;
import java.io.BufferedReader;
import java.io.File;
import java.io.FileReader;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Persist whitelisted startup milestones even if Android kills the session before teardown. */
final class EaLaunchMonitor implements Runnable {
    private final Context context;
    private final File log;
    private final File cef;
    private final Set<String> seen = new HashSet<>();
    private final Thread thread;
    private volatile boolean closed;
    private long logOffset, cefOffset;
    private static final int LIMIT = 65536;
    private static final Pattern HTTP = Pattern.compile("HttpStatus:\\[(\\d{3})\\]");
    private static final int[] MEMORY_TIMES = {0, 10, 25, 45, 70, 100};
    EaLaunchMonitor(Context context, File log, File drive) {
        this.context = context;
        this.log = log;
        cef = new File(drive, "ProgramData/EA Desktop/Logs/cef.log");
        logOffset = log.length();
        cefOffset = cef.length();
        thread = new Thread(this, "EA launch report");
        thread.setDaemon(true);
    }
    void start() { thread.start(); }
    synchronized void stop() { closed = true; thread.interrupt(); }
    private synchronized void report(String line) {
        if (!closed) LastRun.record(context, EaClient.ID, line);
    }
    private void once(String line) { if (seen.add(line)) report(line); }

    private long readNew(File file, long offset) {
        if (!file.isFile()) return 0;
        try (RandomAccessFile in = new RandomAccessFile(file, "r")) {
            long end = in.length();
            if (end == offset) return end;
            if (end < offset) offset = 0;
            long start = Math.max(offset, end - LIMIT);
            in.seek(start);
            byte[] data = new byte[(int)(end-start)];
            in.readFully(data);
            int last = data.length - 1;
            while (last >= 0 && data[last] != '\n') last--;
            if (last < 0) return data.length == LIMIT ? end : start;
            String[] lines = new String(data, 0, last + 1, StandardCharsets.UTF_8).split("\n");
            for (String line : lines) {
                if (line.contains("BGS connectivity changed") && line.contains("isConnected[true]"))
                    once("EA connected to its background service.");
                if (line.contains("Launcher: service not installed")) once("EA reported its background service missing.");
                if (line.contains("Failed to prepare BGS IPC connection")) once("EA could not connect to its background service.");
                if (line.contains("Creating Qml view [Auth]")) once("EA created its sign-in view.");
                if (line.contains("Login page load started")) once("EA started loading the sign-in page.");
                if (line.contains("handlePageLoadSuccess") || line.contains("handlePageLoadFailure")) {
                    Matcher status = HTTP.matcher(line);
                    if (status.find()) once("EA sign-in page returned HTTP " + status.group(1) + ".");
                }
                if (line.contains("GPU process exited unexpectedly")) once("EA’s browser graphics process exited unexpectedly.");
            }
            return start + last + 1;
        } catch (IOException ignored) { return offset; }
    }

    private void memory(int seconds) {
        ActivityManager am = context.getSystemService(ActivityManager.class);
        if (am == null) return;
        ActivityManager.MemoryInfo memory = new ActivityManager.MemoryInfo();
        am.getMemoryInfo(memory);
        long desktop = 0, browsers = 0, service = 0;
        int counted = 0, readable = 0;
        File[] processes = new File("/proc").listFiles();
        if (processes != null) for (File proc : processes) {
            String name = proc.getName();
            if (name.isEmpty() || !Character.isDigit(name.charAt(0))) continue;
            String comm;
            try (BufferedReader in = new BufferedReader(new FileReader(new File(proc, "comm")))) {
                comm = in.readLine();
            } catch (IOException ignored) { continue; }
            if (comm == null) continue;
            boolean isBrowser = comm.startsWith("EACefSubProcess");
            boolean isEa = comm.startsWith("EADesktop");
            if (!isBrowser && !isEa && !comm.startsWith("EABackgroundSer")) continue;
            counted++;
            try (BufferedReader in = new BufferedReader(new FileReader(new File(proc, "smaps_rollup")))) {
                String line;
                while ((line = in.readLine()) != null) if (line.startsWith("Pss:")) {
                    long kb = Long.parseLong(line.trim().split("\\s+")[1]);
                    if (isBrowser) browsers += kb; else if (isEa) desktop += kb; else service += kb;
                    readable++;
                    break;
                }
            } catch (IOException | NumberFormatException ignored) { }
        }
        String child = readable == 0 ? "guest PSS unavailable" : "EA " + desktop/1024 + ", browser helpers " + browsers/1024
                + ", service " + service/1024 + " MiB PSS (" + readable + "/" + counted + " readable)";
        report("EA memory at " + seconds + "s · " + memory.availMem/1048576 + " MiB available, threshold "
                + memory.threshold/1048576 + " MiB · host " + Debug.getPss()/1024 + " MiB PSS · " + child);
    }
    @Override public void run() {
        long start = SystemClock.elapsedRealtime();
        int next = 0;
        try {
            while (!closed && SystemClock.elapsedRealtime()-start < 125000) {
                logOffset = readNew(log, logOffset);
                cefOffset = readNew(cef, cefOffset);
                int seconds = (int)((SystemClock.elapsedRealtime()-start)/1000);
                if (next < MEMORY_TIMES.length && seconds >= MEMORY_TIMES[next]) {
                    next++;
                    try { memory(seconds); } catch (RuntimeException ignored) { }
                }
                Thread.sleep(2000);
            }
        } catch (InterruptedException ignored) { Thread.currentThread().interrupt(); }
    }
}
