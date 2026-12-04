package com.winlator.xenvironment.components;

import android.content.Context;
import android.content.SharedPreferences;
import com.winlator.box64.Box64Binary;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.ArrayDeque;

import androidx.preference.PreferenceManager;

import com.winlator.box64.Box64Preset;
import com.winlator.box64.Box64PresetManager;
import com.winlator.core.Callback;
import com.winlator.core.DefaultVersion;
import com.winlator.core.EnvVars;
import com.winlator.core.FileUtils;
import com.winlator.core.GeneralComponents;
import com.winlator.core.LocaleHelper;
import com.winlator.core.ProcessHelper;
import com.winlator.widget.LogView;
import com.winlator.xconnector.UnixSocketConfig;
import com.winlator.xenvironment.EnvironmentComponent;
import com.winlator.xenvironment.RootFS;

import java.io.File;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

public class GuestProgramLauncherComponent extends EnvironmentComponent {
    private String guestExecutable;
    private String[] hostTool;
    public void setHostTool(String[] command) { hostTool = command.clone(); }
    private String[] guestArguments;
    private File workingDirectory;
    private Callback<String> guestOutput;

    public void setGuestProgram(String[] arguments, File directory, Callback<String> output) {
        guestArguments = arguments.clone();
        workingDirectory = directory;
        guestOutput = output;
    }
    public interface CommandRunner {
        int run(String... arguments) throws IOException, InterruptedException, TimeoutException;
    }

    public interface Preparation {
        void run(CommandRunner command) throws IOException, InterruptedException, TimeoutException;
    }

    private Preparation preparation;
    private Callback<String> preparationOutput;

    public void setPreparationOutput(Callback<String> output) { preparationOutput = output; }

    private int preparationTimeoutSeconds = 30;
    private Thread preparationThread;
    private java.lang.Process child;

    public void setPreparation(Preparation preparation) { this.preparation = preparation; }

    public void setPreparation(Preparation preparation, int timeoutSeconds) {
        this.preparation = preparation;
        preparationTimeoutSeconds = timeoutSeconds;
    }

    private Callback<String> outputObserver;
    public void setOutputObserver(Callback<String> observer) { outputObserver = observer; }

    private Callback<String> report;
    private final ArrayDeque<String> outputTail = new ArrayDeque<>();

    public void setReportCallback(Callback<String> report) { this.report = report; }
    private EnvVars envVars;
    private String box64Preset = Box64Preset.CONSERVATIVE;
    private Callback<Integer> terminationCallback;
    private static final Object lock = new Object();

    @Override
    public void start() {
        synchronized (lock) {
            stop();
            try {
                extractBox64File();
                copyDefaultBox64RCFile();
                synchronized (outputTail) { outputTail.clear(); }
                EnvVars environment = guestEnvironment();
                if (preparation == null) {
                    launchProgram(environment);
                } else {
                    preparationThread = new Thread(() -> prepareAndLaunch(environment), "Windows startup");
                    preparationThread.start();
                }
            } catch (IOException | RuntimeException error) {
                if (report != null) report.call(error.toString());
                if (terminationCallback != null) terminationCallback.call(-1);
            }
        }
    }

    @Override
    public void stop() {
        synchronized (lock) {
            if (preparationThread != null) {
                preparationThread.interrupt();
                preparationThread = null;
            }
            if (child != null) {
                java.lang.Process stopped = child;
                child = null;
                if (stopped.isAlive()) stopped.destroyForcibly();
            }
        }
    }

    public Callback<Integer> getTerminationCallback() {
        return terminationCallback;
    }

    public void setTerminationCallback(Callback<Integer> terminationCallback) {
        this.terminationCallback = terminationCallback;
    }

    public String getGuestExecutable() {
        return guestExecutable;
    }

    public void setGuestExecutable(String guestExecutable) {
        this.guestExecutable = guestExecutable;
    }

    public EnvVars getEnvVars() {
        return envVars;
    }

    public void setEnvVars(EnvVars envVars) {
        this.envVars = envVars;
    }

    public String getBox64Preset() {
        return box64Preset;
    }

    public void setBox64Preset(String box64Preset) {
        this.box64Preset = box64Preset;
    }

    private void launchProgram(EnvVars variables) throws IOException {
        if (hostTool != null) {
            variables.put("WT_GUEST_LD", variables.get("LD_LIBRARY_PATH"));
            variables.remove("LD_LIBRARY_PATH");
        }
        java.lang.Process started = hostTool == null ? execGuestProgram(variables, guestArguments, guestOutput)
                : ProcessHelper.start(hostTool, variables, environment.getRootFS().getRootDir(), outputObserver);
        child = started;
        new Thread(() -> waitForExit(started), "Windows process").start();
    }

    private void prepareAndLaunch(EnvVars variables) {
        try {
            preparation.run(arguments -> runPreparationCommand(variables, arguments));
            synchronized (lock) {
                if (preparationThread != Thread.currentThread()) return;
                launchProgram(variables);
                preparationThread = null;
            }
        } catch (InterruptedException cancelled) {
            Thread.currentThread().interrupt();
        } catch (IOException | TimeoutException | RuntimeException error) {
            synchronized (lock) {
                if (preparationThread != Thread.currentThread()) return;
                preparationThread = null;
            }
            if (report != null) report.call(error.toString());
            if (terminationCallback != null) terminationCallback.call(-1);
        }
    }

    private int runPreparationCommand(EnvVars variables, String[] arguments)
            throws IOException, InterruptedException, TimeoutException {
        java.lang.Process helper;
        synchronized (lock) {
            if (preparationThread != Thread.currentThread()) throw new InterruptedException();
            child = helper = execGuestProgram(variables, arguments, preparationOutput);
        }
        try {
            if (!helper.waitFor(preparationTimeoutSeconds, TimeUnit.SECONDS)) throw new TimeoutException("Windows setup command timed out");
            return helper.exitValue();
        } finally {
            synchronized (lock) {
                if (helper.isAlive()) helper.destroyForcibly();
                if (child == helper) child = null;
            }
        }
    }

    private EnvVars guestEnvironment() {
        RootFS rootFS = environment.getRootFS();
        File rootDir = rootFS.getRootDir();

        EnvVars envVars = new EnvVars();
        addBox64EnvVars(envVars);
        LocaleHelper.setEnvVars(envVars);

        envVars.put("HOME", rootDir+RootFS.HOME_PATH);
        envVars.put("USER", RootFS.USER);
        envVars.put("TMPDIR", rootDir+"/tmp");
        envVars.put("DISPLAY", ":0");
        envVars.put("PATH", rootDir+rootFS.getWinePath()+"/bin:"+rootDir+"/usr/local/bin:"+rootDir+"/usr/bin");
        envVars.put("LD_LIBRARY_PATH", rootFS.getLibDir().getPath());
        envVars.put("BOX64_LD_LIBRARY_PATH", rootDir+"/lib/x86_64-linux-gnu");
        envVars.put("ANDROID_SYSVSHM_SERVER", rootDir+UnixSocketConfig.SYSVSHM_SERVER_PATH);

        if (this.envVars != null) envVars.putAll(this.envVars);

        File shmDir = new File(rootDir, "/tmp/shm");
        if (!shmDir.isDirectory()) shmDir.mkdirs();

        return envVars;
    }

    private java.lang.Process execGuestProgram(EnvVars envVars, String[] arguments, Callback<String> output) throws IOException {
        File rootDir = environment.getRootFS().getRootDir();
        File box64 = new File(rootDir, "usr/local/bin/box64");
        if (arguments != null) {
            String[] command = new String[arguments.length + 1];
            command[0] = box64.getAbsolutePath();
            System.arraycopy(arguments, 0, command, 1, arguments.length);
            return ProcessHelper.start(command, envVars, workingDirectory, output);
        }
        String command = box64+" "+guestExecutable;

        return ProcessHelper.start(command, envVars, rootDir, report == null ? null : line -> {
            if (line.trim().isEmpty()) return;
            if (outputObserver != null) outputObserver.call(line);
            synchronized (outputTail) {
                if (outputTail.size() == 5) outputTail.removeFirst();
                outputTail.addLast(line.substring(0, Math.min(line.length(), 240)));
            }
        });
    }

    private void waitForExit(java.lang.Process started) {
        try {
            int status = started.waitFor();
            synchronized (lock) {
                if (child != started) return;
            }
            if (report != null && status != 0) synchronized (outputTail) {
                if (!outputTail.isEmpty()) report.call(String.join("\n", outputTail));
            }
            if (terminationCallback != null) terminationCallback.call(status);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } finally {
            synchronized (lock) {
                if (child == started) child = null;
            }
        }
    }

    private void extractBox64File() throws IOException {
        Context context = environment.getContext();
        SharedPreferences preferences = PreferenceManager.getDefaultSharedPreferences(context);
        String version = preferences.getString("box64_version", DefaultVersion.BOX64);
        String installed = "nth1/" + version;
        File bin = new File(environment.getRootFS().getRootDir(), "usr/local/bin");
        File executable = new File(bin, "box64");
        if (report != null) report.call("Box64 " + version);
        if (installed.equals(preferences.getString("current_box64_version", "")) &&
                executable.isFile() && executable.canExecute()) return;
        if (!bin.isDirectory() && !bin.mkdirs()) throw new IOException("Cannot prepare the Box64 directory.");
        File staged = File.createTempFile(".box64-", ".tmp", bin);
        try {
            boolean extracted = GeneralComponents.extractFile(GeneralComponents.Type.BOX64, context, version,
                    DefaultVersion.BOX64, (target, size) -> size > 0 && "box64".equals(target.getName()) ? staged : null);
            if (!extracted) throw new IOException("Could not extract Box64 " + version + ".");
            Box64Binary.prepare(staged);
            if (!staged.setExecutable(true, true)) throw new IOException("Cannot make Box64 executable.");
            Files.move(staged.toPath(), executable.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            preferences.edit().putString("current_box64_version", installed).apply();
        } finally {
            staged.delete();
        }
    }

    private void copyDefaultBox64RCFile() {
        Context context = environment.getContext();
        RootFS rootFS = environment.getRootFS();
        FileUtils.copy(context, "box64/default.box64rc", new File(rootFS.getRootDir(), "/etc/config.box64rc"));
    }

    private void addBox64EnvVars(EnvVars envVars) {
        Context context = environment.getContext();
        RootFS rootFS = environment.getRootFS();
        SharedPreferences preferences = PreferenceManager.getDefaultSharedPreferences(context);
        int box64Logs = preferences.getInt("box64_logs", 0);
        boolean saveToFile = preferences.getBoolean("save_logs_to_file", false);

        envVars.put("BOX64_NOBANNER", box64Logs >= 1 ? "0" : "1");
        envVars.put("BOX64_DYNAREC", "1");
        envVars.put("BOX64_DYNACACHE", "0");

        if (box64Logs >= 1) {
            envVars.put("BOX64_LOG", "1");
            envVars.put("BOX64_DYNAREC_MISSING", "1");

            if (box64Logs == 2) {
                envVars.put("BOX64_SHOWSEGV", "1");
                envVars.put("BOX64_DLSYM_ERROR", "1");
                envVars.put("BOX64_TRACE_FILE", "stderr");

                if (saveToFile) {
                    File parent = (new File(preferences.getString("log_file", LogView.getLogFile().getPath()))).getParentFile();
                    if (parent != null && parent.isDirectory()) {
                        File traceDir = new File(parent, "trace");
                        if (!traceDir.isDirectory()) traceDir.mkdirs();
                        FileUtils.clear(traceDir);

                        envVars.put("BOX64_TRACE_FILE", traceDir+"/box64-%pid.txt");
                    }
                }
            }
        }

        envVars.putAll(Box64PresetManager.getEnvVars(context, box64Preset));

        File box64RCFile = new File(rootFS.getRootDir(), "/etc/config.box64rc");
        envVars.put("BOX64_RCFILE", box64RCFile.getPath());
    }

    @Override
    public void onPause() {
        synchronized (lock) {
            if (child != null && (child.isAlive() || guestArguments != null)) {
                List<ProcessHelper.PStat> processes = ProcessHelper.getChildProcesses();
                for (int i = processes.size()-1; i >= 0; i--) {
                    ProcessHelper.PStat process = processes.get(i);
                    if (process.guestProcess && process.state != ProcessHelper.PState.STOPPED) {
                        ProcessHelper.suspendProcess(process.pid);
                    }
                }
            }
        }
    }

    @Override
    public void onResume() {
        synchronized (lock) {
            if (child != null && (child.isAlive() || guestArguments != null)) {
                List<ProcessHelper.PStat> processes = ProcessHelper.getChildProcesses();
                for (int i = 0; i < processes.size(); i++) {
                    ProcessHelper.PStat process = processes.get(i);
                    if (process.guestProcess && process.state == ProcessHelper.PState.STOPPED) {
                        ProcessHelper.resumeProcess(process.pid);
                    }
                }
            }
        }
    }
}