package com.winlator.games.win11;

import android.app.ActivityManager;
import android.app.ApplicationExitInfo;
import android.content.Context;
import android.os.Build;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.time.Instant;
import java.util.List;

/** Read-only collection from the two Windows profiles, including legacy guided installs. */
final class WindowsDiagnostics {
    private static final String EVENTS = "session-events.txt";
    private static final String PREVIOUS = "previous-session.txt";
    private static final int KIB = 1024;

    private static String when(long millis) { return Instant.ofEpochMilli(millis).toString(); }

    static synchronized void record(WindowsVm vm, String event) {
        try {
            Files.createDirectories(vm.home.toPath());
            try (FileOutputStream out = new FileOutputStream(new File(vm.home, EVENTS), true)) {
                String line = when(System.currentTimeMillis()) + "  " + event + "\n";
                out.write(line.getBytes(StandardCharsets.UTF_8));
                out.getFD().sync();
            }
        } catch (IOException ignored) { /* Reporting must also work when space is low. */ }
    }

    static synchronized void begin(WindowsVm vm, WindowsVm.BootMode mode) {
        File events = new File(vm.home, EVENTS);
        if (vm.log.isFile() || events.isFile() || vm.guideDisk().isFile()) {
            File temp = new File(vm.home, PREVIOUS + ".part");
            try {
                Files.write(temp.toPath(), session(vm).getBytes(StandardCharsets.UTF_8));
                Files.move(temp.toPath(), new File(vm.home, PREVIOUS).toPath(),
                        StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
                Files.deleteIfExists(events.toPath());
            } catch (IOException ignored) { /* Retain the last complete archive. */ }
        }
        record(vm, "Starting " + mode + " · app PID " + android.os.Process.myPid());
    }

    private static void file(StringBuilder text, String title, File path, int limit) {
        if (!path.isFile()) return;
        try (RandomAccessFile input = new RandomAccessFile(path, "r")) {
            int count = (int)Math.min(input.length(), limit);
            byte[] tail = new byte[count];
            input.seek(input.length() - count);
            input.readFully(tail);
            text.append("\n").append(title).append(" · ").append(when(path.lastModified())).append("\n")
                    .append(new String(tail, StandardCharsets.UTF_8).replace("\u0000","")).append("\n");
        } catch (IOException e) {
            text.append("\n").append(title).append(" could not be read: ").append(e.getMessage()).append("\n");
        }
    }

    private static String session(WindowsVm vm) {
        StringBuilder report = new StringBuilder();
        file(report, "Session events", new File(vm.home, EVENTS), 6*KIB);
        file(report, "QEMU and TPM output", vm.log, 8*KIB);
        installer(report, "Saved guided installer USB", vm.guideDisk());
        installer(report, "Saved manual image installer USB", new File(vm.home, "image-tools-v3.img"));
        file(report, "Firmware output", new File(vm.home, "firmware.log"), 4*KIB);
        return report.length() == 0 ? "No saved session logs.\n" : report.toString();
    }

    private static void installer(StringBuilder report, String title, File helper) {
        if (helper.isFile()) {
            report.append("\n").append(title).append(" · ").append(when(helper.lastModified())).append("\n");
            try {
                String stages = GuidedInstall.readLog(helper);
                report.append(stages.isEmpty() ? "No completed installer log lines.\n" : stages);
                String older = GuidedInstall.readGuestFile(helper, "NTHDISM BAK", 8*KIB, StandardCharsets.UTF_8);
                String latest = GuidedInstall.readGuestFile(helper, "NTHDISM LOG", 48*KIB, StandardCharsets.UTF_8);
                if (!older.isEmpty()) report.append("\nPrevious DISM log (tail)\n").append(older).append("\n");
                if (latest.isEmpty()) report.append("\nNo detailed DISM log found on this helper.\n");
                else report.append("\nWindows DISM log (tail)\n").append(latest).append("\n");
            } catch (IOException e) {
                report.append("Could not read the installer USB: ").append(e.getMessage()).append("\n");
            }
        }
    }

    private static void profile(StringBuilder text, String title, WindowsVm vm) {
        text.append("\n=== ").append(title).append(" ===\n").append(session(vm));
        file(text, "Archived session before last start", new File(vm.home, PREVIOUS), 150*KIB);
    }

    static String report(Context context) {
        WindowsVm standard = new WindowsVm(context);
        StringBuilder text = new StringBuilder("Nth Game Desk · Windows diagnostics\nCollected ");
        text.append(when(System.currentTimeMillis()));
        try {
            text.append(" · reporting app ").append(context.getPackageManager()
                    .getPackageInfo(context.getPackageName(),0).versionName);
        } catch (android.content.pm.PackageManager.NameNotFoundException ignored) { }
        text.append("\n").append(Build.MODEL).append(" · Android ").append(Build.VERSION.RELEASE)
                .append(" · API ").append(Build.VERSION.SDK_INT).append(" · ").append(Build.ID)
                .append("\nFree app storage at collection: ").append(context.getNoBackupFilesDir().getUsableSpace()/1048576L)
                .append(" MiB\n");
        if (standard.iso.isFile()) text.append("Imported ISO: ").append(standard.iso.length())
                .append(" bytes · ").append(when(standard.iso.lastModified())).append("\n");
        text.append("\nRecent Android process exits for Game Desk (UTC)\n");
        if (Build.VERSION.SDK_INT >= 30) appendExits(context, text);
        else text.append("Exit history requires Android 11 or later.\n");
        profile(text, "Guided and image-install drive", new WindowsVm(context, true));
        profile(text, "Standard Windows Setup drive", standard);
        return text.toString();
    }

    @android.annotation.TargetApi(30)
    private static void appendExits(Context context, StringBuilder text) {
        try {
            ActivityManager am = context.getSystemService(ActivityManager.class);
            List<ApplicationExitInfo> exits = am.getHistoricalProcessExitReasons(context.getPackageName(), 0, 12);
            if (exits.isEmpty()) text.append("No exit records available.\n");
            for (ApplicationExitInfo exit : exits) {
                text.append(when(exit.getTimestamp())).append(" · ").append(exit.getProcessName())
                        .append(" · PID ").append(exit.getPid()).append(" · reason ").append(exit.getReason())
                        .append(" · status ").append(exit.getStatus()).append(" · ").append(exit.getDescription())
                        .append(" · PSS ").append(exit.getPss()).append(" KiB\n");
            }
        } catch (RuntimeException failure) {
            text.append("Android exit history unavailable: ").append(failure.getMessage()).append("\n");
        }
    }
}
