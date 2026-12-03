package com.winlator.games;

import android.app.ActivityManager;
import android.app.ApplicationExitInfo;
import android.content.Context;
import android.content.SharedPreferences;
import android.os.Build;
import android.os.Process;
import android.system.Os;
import android.system.OsConstants;
import java.text.DateFormat;
import java.io.InputStream;
import java.io.IOException;
import java.util.Date;

public final class LastRun {
    private static Thread.UncaughtExceptionHandler reporter;
    private static final String EPIC_OPENED = "epic-current-run-opened";
    private static final String EPIC_WINDOW_REPORT = "epic-last-window-report";

    private static SharedPreferences prefs(Context context) {
        return context.getSharedPreferences("last-runs", Context.MODE_PRIVATE);
    }

    public static synchronized void begin(Context context, String key, String file) {
        Context app = context.getApplicationContext();
        long now = System.currentTimeMillis();
        String report = DateFormat.getDateTimeInstance().format(new Date(now)) + "\n" + Build.MODEL +
                " · Android " + Build.VERSION.RELEASE + " · " + Os.sysconf(OsConstants._SC_PAGESIZE) +
                "-byte pages\nRequested " + file;
        SharedPreferences saved = prefs(app);
        if (EaClient.ID.equals(saved.getString("pending", null)) && saved.getInt("pid", -1) != Process.myPid()) {
            takeFailure(app);
        }
        SharedPreferences.Editor edit = saved.edit();
        if (EpicClient.ID.equals(key)) {
            String previous = saved.getString(key, "");
            if (openedEpicWindow(saved))
                edit.putString(EPIC_WINDOW_REPORT, previous);
            edit.putBoolean(EPIC_OPENED, false).putLong("epic-started", now).putLong("epic-last-event", now);
        }
        edit.putString(key, report).putString("pending", key)
                .putLong("started", now).putInt("pid", Process.myPid()).remove("failed").remove("epicWindow").commit();
        if (reporter == null) {
            Thread.UncaughtExceptionHandler previous = Thread.getDefaultUncaughtExceptionHandler();
            reporter = (thread, error) -> {
                try {
                    SharedPreferences state = prefs(app);
                    String active = state.getString("pending", null);
                    if (active != null && state.getInt("pid", -1) == Process.myPid()) {
                        fail(app, active, describe(error));
                    }
                } finally {
                    if (previous != null) previous.uncaughtException(thread, error);
                }
            };
            Thread.setDefaultUncaughtExceptionHandler(reporter);
        }
    }

    public static String describe(Throwable error) {
        Throwable cause = error;
        while (cause.getCause() != null && cause.getCause() != cause) cause = cause.getCause();
        StackTraceElement[] stack = cause.getStackTrace();
        return cause.toString() + (stack.length > 0 ? "\n" + stack[0] : "");
    }

    public static synchronized void record(Context context, String key, String event) {
        if (key == null) return;
        SharedPreferences saved = prefs(context);
        String report = saved.getString(key, "");
        String line = event.length() > 1500 ? event.substring(0, 1500) : event;
        if (report.length() > 5000) report = report.substring(0, 900) + "\n…\n" + report.substring(report.length() - 2400);
        SharedPreferences.Editor edit = saved.edit().putString(key, report + "\n" + line);
        if (EpicClient.ID.equals(key) && saved.contains("epic-started")) edit.putLong("epic-last-event", System.currentTimeMillis());
        edit.commit();
    }

    public static boolean isPending(Context context, String key) {
        SharedPreferences saved = prefs(context);
        return key != null && key.equals(saved.getString("pending", null)) && !saved.getBoolean("epicWindow", false);
    }

    /** Keep the process ID for Android exit history while the Epic updater owns the display. */
    public static synchronized void epicWindowOpened(Context context, int width, int height) {
        SharedPreferences saved = prefs(context);
        if (EpicClient.ID.equals(saved.getString("pending", null)) && !saved.getBoolean("failed", false)) {
            record(context, EpicClient.ID, "Epic mapped a " + width + " × " + height + " launcher window.");
            saved.edit().putBoolean("epicWindow", true).putBoolean(EPIC_OPENED, true).commit();
        }
    }

    public static synchronized void clearPending(Context context, String key) {
        SharedPreferences saved = prefs(context);
        if (key != null && key.equals(saved.getString("pending", null)))
            saved.edit().remove("pending").remove("failed").remove("epicWindow").commit();
    }

    public static synchronized void forget(Context context, String key) {
        clearPending(context, key);
        SharedPreferences.Editor edit = prefs(context).edit().remove(key);
        if (EpicClient.ID.equals(key)) edit.remove(EPIC_WINDOW_REPORT).remove(EPIC_OPENED).remove("epic-started").remove("epic-last-event");
        edit.apply();
    }

    public static synchronized void fail(Context context, String key, String detail) {
        if (key == null) return;
        record(context, key, detail);
        SharedPreferences saved = prefs(context);
        if (key.equals(saved.getString("pending", null))) saved.edit().putBoolean("failed", true).commit();
    }

    public static synchronized void failAfterWindow(Context context, String key, String detail) {
        if (key == null) return;
        SharedPreferences saved = prefs(context);
        String pending = saved.getString("pending", null);
        record(context, key, detail);
        if (pending == null || key.equals(pending)) {
            saved.edit().putString("pending", key).putBoolean("failed", true).commit();
        }
    }

    public static boolean hasFailure(Context context) {
        SharedPreferences saved = prefs(context);
        return saved.contains("pending") && (saved.getInt("pid", -1) != Process.myPid() || saved.getBoolean("failed", false));
    }

    public static synchronized String takeFailure(Context context) {
        SharedPreferences state = prefs(context);
        String key = state.getString("pending", null);
        if (key == null) return null;
        int pid = state.getInt("pid", -1);
        if (pid == Process.myPid() && !state.getBoolean("failed", false)) return null;
        if (pid != Process.myPid() && Build.VERSION.SDK_INT >= 30) {
            boolean foundExit = false;
            try {
                ActivityManager manager = context.getSystemService(ActivityManager.class);
                for (ApplicationExitInfo info : manager.getHistoricalProcessExitReasons(context.getPackageName(), pid, 4)) {
                    if (info.getTimestamp() < state.getLong("started", 0) || !context.getPackageName().equals(info.getProcessName())) continue;
                    foundExit = true;
                    record(context, key, "Android process exit · reason " + info.getReason() + " · " +
                            info.getDescription() + " · status " + info.getStatus());
                    if (Build.VERSION.SDK_INT >= 31 && info.getReason() == ApplicationExitInfo.REASON_CRASH_NATIVE) {
                        try (InputStream trace = info.getTraceInputStream()) {
                            if (trace != null) {
                                String detail = NativeExitTrace.summarize(trace);
                                if (!detail.isEmpty()) record(context, key, detail);
                            }
                        } catch (IOException | RuntimeException unavailable) {
                            // The system may already have rotated the trace. Keep the stage and exit reason.
                        }
                    }
                    break;
                }
            } catch (RuntimeException ignored) {}
            if (!foundExit && EaClient.ID.equals(key)) {
                record(context, key, "Game Desk reopened in a new Android process. Android supplied no matching exit reason.");
            }
        }
        if (pid != Process.myPid() && state.getBoolean("epicWindow", false))
            record(context, key, "The Android session ended after Epic mapped its launcher window.");
        clearPending(context, key);
        return read(context, key);
    }

    private static boolean openedEpicWindow(SharedPreferences saved) {
        if (saved.contains(EPIC_OPENED)) return saved.getBoolean(EPIC_OPENED, false);
        // Reports saved by earlier APKs used only the window milestone in the text.
        return saved.getString(EpicClient.ID, "").contains("\nEpic launcher window opened");
    }

    public static String previousEpicWindowReport(Context context) {
        SharedPreferences saved = prefs(context);
        if (openedEpicWindow(saved)) return "";
        return saved.getString(EPIC_WINDOW_REPORT, "");
    }

    /** Older builds shared the start timestamp across programs. Verify its report header before using it. */
    static synchronized long[] epicLogInterval(Context context, String report) {
        SharedPreferences saved = prefs(context);
        if (report.isEmpty() || !report.equals(saved.getString(EpicClient.ID, ""))) return null;
        if (saved.contains("epic-started")) {
            long start = saved.getLong("epic-started", 0);
            return new long[]{start, saved.getLong("epic-last-event", start)};
        }
        long start = saved.getLong("started", 0);
        String header = report.substring(0, Math.max(0, report.indexOf('\n')));
        if (start <= 0 || !DateFormat.getDateTimeInstance().format(new Date(start)).equals(header)) return null;
        return new long[]{start, Math.min(System.currentTimeMillis(), start + EpicStartupLogs.STARTUP_MS)};
    }

    public static String read(Context context, String key) { return prefs(context).getString(key, ""); }
}
