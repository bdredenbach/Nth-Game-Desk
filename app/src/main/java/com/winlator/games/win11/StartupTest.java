package com.winlator.games.win11;

import android.content.Context;
import android.net.LocalSocket;
import android.os.Build;
import android.os.SystemClock;

import android.content.pm.PackageManager;

import java.io.BufferedWriter;
import java.io.DataInputStream;
import java.io.File;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

/** Runs the APK's native engine with the app's normal Android permissions. */
final class StartupTest {
    private final WindowsVm vm;
    final File report;
    private final String version;

    StartupTest(Context context, WindowsVm vm) {
        this.vm = vm;
        try {
            version = context.getPackageManager().getPackageInfo(context.getPackageName(), 0).versionName;
        } catch (PackageManager.NameNotFoundException e) {
            throw new IllegalStateException(e);
        }
        report = new File(context.getNoBackupFilesDir(), "windows11-startup-test.txt");
    }

    void run(Consumer<String> status) throws IOException {
        synchronized (StartupTest.class) {
            writeReport(status);
        }
    }

    private void writeReport(Consumer<String> status) throws IOException {
        try (BufferedWriter log = Files.newBufferedWriter(report.toPath(), StandardCharsets.UTF_8)) {
            line(log, "Nth Game Desk " + version + " · Windows 11 startup test");
            line(log, new Date() + "\n" + Build.MODEL + " · Android " + Build.VERSION.RELEASE
                    + " · API " + Build.VERSION.SDK_INT + " · " + Build.ID);
            line(log, "Engine: Android-native ARM64 QEMU (Bionic)");
            File work = null;
            File output = null;
            Process engine = null;
            Process helper = null;
            String stage = "Prepare runtime";
            try {
                line(log, stage);
                vm.prepareRuntime();
                work = Files.createTempDirectory(vm.home.toPath(), "test-").toFile();
                output = new File(work, "qemu.txt");
                stage = "1. QEMU --version";
                status.accept(stage);
                line(log, stage);
                engine = start(Collections.singletonList("--version"), work, output);
                if (!engine.waitFor(10, TimeUnit.SECONDS)) throw new IOException("Timed out after 10 seconds.");
                checkExit(engine);
                String bannerText = outputTail(output);
                if (!bannerText.startsWith("QEMU emulator version ")) throw new IOException("Missing QEMU version banner.");
                line(log, "PASS · " + bannerText.split("\n", 2)[0] + " · exit 0");
                Files.delete(output.toPath());
                engine = null;

                stage = "2. Paused VM monitor";
                status.accept(stage);
                line(log, stage + " · 1 CPU · 128 MiB · no ISO, disk or TPM");
                List<String> paused = Arrays.asList("-S", "-no-user-config", "-nodefaults",
                        "-machine", "virt,gic-version=3", "-accel", "tcg,thread=single,split-wx=on,tb-size=16",
                        "-cpu", "cortex-a710", "-smp", "1", "-m", "128",
                        "-L", new File(vm.runtime, "share").getPath(), "-device", "ramfb", "-nic", "none",
                        "-monitor", "unix:monitor.sock,server=on,wait=off", "-vnc", "unix:screen.sock");
                engine = start(paused, work, output);
                try (LocalSocket monitor = awaitSocket(work, "monitor.sock", engine)) {
                    WindowsVm.readMonitorReply(monitor.getInputStream());
                    monitor.getOutputStream().write("info status\n".getBytes(StandardCharsets.US_ASCII));
                    String state = WindowsVm.readMonitorReply(monitor.getInputStream());
                    if (!state.contains("VM status: paused")) throw new IOException("Monitor did not confirm a paused CPU.");
                    line(log, "PASS · monitor confirmed paused CPU");
                    stage = "3. Paused VM display";
                    status.accept(stage);
                    line(log, stage);
                    try (LocalSocket display = awaitSocket(work, "screen.sock", engine)) {
                        byte[] banner = new byte[12];
                        new DataInputStream(display.getInputStream()).readFully(banner);
                        String protocol = new String(banner, StandardCharsets.US_ASCII);
                        if (!"RFB 003.008\n".equals(protocol)) throw new IOException("Unexpected display protocol.");
                        line(log, "PASS · display replied " + protocol.trim());
                    }
                    stage = "Shut down test VM";
                    monitor.getOutputStream().write("quit\n".getBytes(StandardCharsets.US_ASCII));
                }
                if (!engine.waitFor(5, TimeUnit.SECONDS)) throw new IOException("Timed out waiting for QEMU to exit.");
                checkExit(engine);
                stage = "4. Virtual TPM 2.0 connection";
                status.accept(stage);
                line(log, stage + " · temporary TPM state");
                engine = null;
                Files.delete(output.toPath());
                Files.deleteIfExists(new File(work, "monitor.sock").toPath());
                Files.deleteIfExists(new File(work, "screen.sock").toPath());
                Files.createDirectory(new File(work, "tpm").toPath());
                helper = vm.command("libwin11tpm.so", WindowsVm.TPM_ARGS, work, output).start();
                vm.awaitTpm(work, helper);
                List<String> withTpm = new ArrayList<>(paused);
                withTpm.addAll(WindowsVm.TPM_DEVICE);
                engine = start(withTpm, work, output);
                try (LocalSocket monitor = awaitSocket(work, "monitor.sock", engine)) {
                    WindowsVm.readMonitorReply(monitor.getInputStream());
                    monitor.getOutputStream().write("info tpm\n".getBytes(StandardCharsets.US_ASCII));
                    String devices = WindowsVm.readMonitorReply(monitor.getInputStream());
                    if (!devices.contains("tpm0") || !devices.contains("type=emulator")) {
                        throw new IOException("QEMU did not report the virtual TPM.");
                    }
                    line(log, "PASS · QEMU connected to the Android-native TPM 2.0 helper");
                    monitor.getOutputStream().write("quit\n".getBytes(StandardCharsets.US_ASCII));
                }
                if (!engine.waitFor(5, TimeUnit.SECONDS)) throw new IOException("Test VM shutdown timed out.");
                checkExit(engine);
                if (!helper.waitFor(5, TimeUnit.SECONDS)) throw new IOException("Virtual TPM shutdown timed out.");
                if (helper.exitValue() != 0) throw new IOException("Virtual TPM did not exit cleanly.");
                line(log, "Startup test passed.");
            } catch (InterruptedException e) {
                line(log, "Canceled during " + stage + ".");
                Thread.currentThread().interrupt();
            } catch (IOException e) {
                line(log, "FAIL · " + stage + " · " + e.getMessage());
                if (engine != null && !engine.isAlive() && engine.exitValue() != 0) {
                    line(log, "QEMU exit status " + engine.exitValue());
                }
                if (helper != null) line(log, helper.isAlive() ? "Virtual TPM was still running." : "Virtual TPM exit status " + helper.exitValue());
                if (output != null && output.isFile()) {
                    String detail = outputTail(output);
                    if (!detail.isEmpty()) line(log, detail);
                }
            } finally {
                if (engine != null && engine.isAlive()) engine.destroyForcibly();
                if (helper != null && helper.isAlive()) helper.destroyForcibly();
                if (work != null) {
                    File tempState = new File(work, "tpm");
                    File[] files = tempState.listFiles();
                    if (files != null) for (File file : files) file.delete();
                    tempState.delete();
                    for (String name : new String[]{"monitor.sock", "screen.sock", "tpm.sock", "qemu.txt"}) {
                        new File(work, name).delete();
                    }
                    work.delete();
                }
            }
        }
    }

    private Process start(List<String> args, File work, File output) throws IOException, InterruptedException {
        if (Thread.interrupted()) throw new InterruptedException();
        return vm.command("libwin11qemu.so", args, work, output).start();
    }

    private static LocalSocket awaitSocket(File work, String name, Process engine)
            throws IOException, InterruptedException {
        long end = SystemClock.elapsedRealtime() + 15000;
        while (engine.isAlive()) {
            try {
                LocalSocket socket = WindowsVm.socket(work, name);
                socket.setSoTimeout(3000);
                return socket;
            } catch (IOException pending) {
                if (SystemClock.elapsedRealtime() >= end) throw new IOException(name + " timed out: " + pending.getMessage());
                Thread.sleep(100);
            }
        }
        throw new IOException("QEMU exited before " + name + " answered.");
    }

    private static void checkExit(Process engine) throws IOException {
        if (engine.exitValue() != 0) throw new IOException("QEMU did not exit cleanly.");
    }

    private static String outputTail(File output) throws IOException {
        try (RandomAccessFile file = new RandomAccessFile(output, "r")) {
            byte[] bytes = new byte[(int) Math.min(2048, file.length())];
            file.seek(file.length() - bytes.length);
            file.readFully(bytes);
            return new String(bytes, StandardCharsets.UTF_8).trim();
        }
    }

    private static void line(BufferedWriter log, String text) throws IOException {
        log.write(text);
        log.newLine();
        log.flush();
    }
}
