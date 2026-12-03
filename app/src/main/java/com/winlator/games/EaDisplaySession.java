package com.winlator.games;

import android.content.Context;
import android.content.Intent;
import android.view.Menu;
import androidx.drawerlayout.widget.DrawerLayout;
import com.google.android.material.navigation.NavigationView;
import com.winlator.R;
import com.winlator.renderer.GLRenderer;
import com.winlator.XServerDisplayActivity;
import com.winlator.core.EnvVars;
import com.winlator.core.Callback;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import com.winlator.xserver.Window;
import com.winlator.xserver.XLock;
import com.winlator.xserver.XServer;
import com.winlator.xserver.events.Event;
import com.winlator.xserver.events.Expose;
import com.winlator.xenvironment.RootFS;
import java.io.File;

/** Session-scoped display settings and evidence for the installed EA launcher. */
public final class EaDisplaySession implements Callback<String> {
    private static final String MESA_FLAGS = "--disable-gpu-compositing --disable-direct-composition";
    private static final String BROWSER_FLAGS = "--disable-gpu --disable-direct-composition";
    private final Context app;
    private final LogStamp desktopLog;
    private final EaBrowserReport browserLog;
    private final EaLaunchMonitor launchMonitor;
    private final Set<String> xErrors = new LinkedHashSet<>();
    private final Set<Window> redrawTargets = new LinkedHashSet<>();
    private boolean sawWindow;
    private boolean sawContent;
    private volatile boolean finished;

    private static final class LogStamp {
        final File file;
        final long length, modified;

        LogStamp(File file) {
            this.file = file;
            length = file.length();
            modified = file.lastModified();
        }

        boolean changed() {
            return file.isFile() && file.length() > 0 && (file.length() != length || file.lastModified() != modified);
        }
    }

    EaDisplaySession(Context app, File drive) {
        this.app = app;
        desktopLog = new LogStamp(new File(drive, "users/" + RootFS.USER + "/AppData/Local/Electronic Arts/EA Desktop/Logs/EADesktop.log"));
        browserLog = new EaBrowserReport(drive);
        launchMonitor = new EaLaunchMonitor(app, desktopLog.file, drive);
    }

    public static boolean isInstalledLauncher(Intent intent) {
        if (!EaClient.ID.equals(intent.getStringExtra("nth_game_id"))
                || !intent.getBooleanExtra("nth_game", false)
                || intent.getBooleanExtra("nth_installer", false)) return false;
        String path = intent.getStringExtra("exec_path");
        if (path == null) return false;
        String executable = new File(path).getName();
        return "EADesktop.exe".equalsIgnoreCase(executable) || "EALauncher.exe".equalsIgnoreCase(executable);
    }

    public static EaDisplaySession start(XServerDisplayActivity activity, boolean mesaReady) {
        if (!isInstalledLauncher(activity.getIntent()) || activity.getContainer() == null) return null;
        if (mesaReady) {
            EnvVars overrides = activity.getOverrideEnvVars();
            String args = overrides.get("EXTRA_EXEC_ARGS");
            overrides.put("EXTRA_EXEC_ARGS", args.isEmpty() ? MESA_FLAGS : args + " " + MESA_FLAGS);
        } else configure(activity.getOverrideEnvVars());
        File drive = new File(activity.getContainer().getRootDir(), ".wine/drive_c");
        EaDisplaySession session = new EaDisplaySession(activity.getApplicationContext(), drive);
        session.record(mesaReady ? "Using Windows Mesa for EA’s sign-in interface." : "Requested software drawing with DirectComposition disabled for EA’s sign-in interface.");
        session.addDisplayTest(activity);
        session.launchMonitor.start();
        return session;
    }

    private void addDisplayTest(XServerDisplayActivity activity) {
        NavigationView navigation = activity.findViewById(R.id.NavigationView);
        navigation.getMenu().add(Menu.NONE, Menu.NONE, Menu.NONE, "Redraw EA sign-in")
                .setIcon(R.drawable.icon_screen_effect)
                .setOnMenuItemClickListener(item -> {
                    XServer server = activity.getXServer();
                    if (server == null || activity.getXServerView() == null) return true;
                    activity.getXServerView().queueEvent(() -> {
                        try (XLock lock = server.lock(XServer.Lockable.WINDOW_MANAGER)) {
                            requestRedraw(server.windowManager.rootWindow);
                        }
                    });
                    DrawerLayout drawer = activity.findViewById(R.id.DrawerLayout);
                    drawer.closeDrawers();
                    return true;
                });
        navigation.getMenu().add(Menu.NONE, Menu.NONE, Menu.NONE, "Test opaque EA windows")
                .setIcon(R.drawable.icon_screen_effect)
                .setOnMenuItemClickListener(item -> {
                    if (activity.getXServerView() == null) return true;
                    GLRenderer renderer = activity.getXServerView().getRenderer();
                    boolean opaque = !renderer.isForcingOpaqueWindows();
                    renderer.setForceOpaqueWindows(opaque, count -> record(opaque
                            ? "EA opaque window test enabled · " + count + " visible layers used transparency."
                            : "EA window transparency restored."));
                    item.setTitle(opaque ? "Restore EA window transparency" : "Test opaque EA windows");
                    DrawerLayout drawer = activity.findViewById(R.id.DrawerLayout);
                    drawer.closeDrawers();
                    return true;
                });
    }

    public static Consumer<String> networkReporter(Context context) {
        if (!(context instanceof XServerDisplayActivity)
                || !isInstalledLauncher(((XServerDisplayActivity) context).getIntent())) return null;
        return message -> LastRun.record(context, EaClient.ID, message);
    }

    public static void configureMesaEnvironment(EnvVars env) {
        env.remove("QT_QUICK_BACKEND");
        env.remove("QTWEBENGINE_CHROMIUM_FLAGS");
        env.put("QT_OPENGL", "desktop");
        env.put("QSG_RENDER_LOOP", "basic");
        env.put("GALLIUM_DRIVER", "llvmpipe");
        env.put("LP_NUM_THREADS", "2");
        env.put("LIBGL_ALWAYS_SOFTWARE", "1");
        String overrides = env.get("WINEDLLOVERRIDES");
        env.put("WINEDLLOVERRIDES", (overrides.isEmpty() ? "" : overrides + ";") + "opengl32=n,b");
    }

    static void configure(EnvVars overrides) {
        overrides.put("QT_QUICK_BACKEND", "software");
        overrides.put("QTWEBENGINE_CHROMIUM_FLAGS", BROWSER_FLAGS);
        String previous = overrides.get("EXTRA_EXEC_ARGS");
        overrides.put("EXTRA_EXEC_ARGS", previous.isEmpty() ? BROWSER_FLAGS : previous + " " + BROWSER_FLAGS);
    }

    static boolean matchesWindow(String cls, String title, int width, int height) {
        if (width < 160 || height < 100 || "explorer.exe".equalsIgnoreCase(cls)
                || "WineD3D fake window".equalsIgnoreCase(title)) return false;
        return "EADesktop.exe".equalsIgnoreCase(cls) || "EALauncher.exe".equalsIgnoreCase(cls)
                || "EA app".equalsIgnoreCase(title) || "Sign in to your EA Account".equalsIgnoreCase(title);
    }

    public synchronized boolean sawLauncherWindow() {
        return sawWindow;
    }

    static boolean hasVisibleLauncher(Window window) {
        if (window.getMapState() != Window.MapState.VIEWABLE) return false;
        if (window.isRenderable()
                && matchesWindow(window.getClassName(), window.getName(), window.getWidth(), window.getHeight())) return true;
        for (Window child : window.getChildren()) {
            if (hasVisibleLauncher(child)) return true;
        }
        return false;
    }

    public boolean wineExited(int status, XServer server) {
        if (finished) return false;
        record("Initial Wine process exited with status " + status + ".");
        if (status < 0) return true;
        try {
            return awaitLauncherClose(() -> {
                try (XLock lock = server.lock(XServer.Lockable.WINDOW_MANAGER)) {
                    return hasVisibleLauncher(server.windowManager.rootWindow);
                }
            }, sawLauncherWindow() ? 3000 : 25000, 250);
        } catch (InterruptedException cancelled) {
            Thread.currentThread().interrupt();
            return false;
        }
    }

    // Run on the guest-process waiter. A launcher can hide one window before mapping another.
    boolean awaitLauncherClose(BooleanSupplier visible, long graceMillis, long pollMillis) throws InterruptedException {
        long hiddenSince = System.nanoTime();
        boolean keptOpen = false;
        while (!finished) {
            boolean mapped = visible.getAsBoolean();
            long now = System.nanoTime();
            if (mapped) {
                hiddenSince = now;
                if (!keptOpen) {
                    record("Kept the Windows display open because an EA launcher window was still mapped.");
                    keptOpen = true;
                }
            } else if (now - hiddenSince >= TimeUnit.MILLISECONDS.toNanos(graceMillis)) {
                record("No EA launcher window remained mapped when Game Desk closed the Windows session.");
                return true;
            }
            synchronized (this) {
                if (!finished) wait(pollMillis);
            }
        }
        return false;
    }

    synchronized void requestRedraw(Window root) {
        if (finished) return;
        redrawTargets.clear();
        exposeEaWindows(root, false);
        record(redrawTargets.isEmpty() ? "EA redraw found no visible EA windows listening for repaint requests."
                : "Requested an EA redraw · windows notified: " + redrawTargets.size());
    }

    private void exposeEaWindows(Window window, boolean inEaWindow) {
        if (!window.attributes.isMapped()) return;
        boolean ea = inEaWindow || matchesWindow(window.getClassName(), window.getName(), window.getWidth(), window.getHeight());
        if (ea && window.isRenderable() && window.hasEventListenerFor(Event.EXPOSURE)) {
            redrawTargets.add(window);
            window.sendEvent(Event.EXPOSURE, new Expose(window));
        }
        for (Window child : window.getChildren()) exposeEaWindows(child, ea);
    }

    public synchronized void observe(Window window, boolean content) {
        if (finished) return;
        if (content && !redrawTargets.isEmpty() && redrawTargets.contains(window)) {
            redrawTargets.clear();
            record("An EA window received fresh drawing after the redraw request.");
        }
        if (sawContent || (!content && sawWindow)) return;
        for (Window candidate = window; candidate != null; candidate = candidate.getParent()) {
            if (candidate.getMapState() != Window.MapState.VIEWABLE || !candidate.isRenderable()
                    || !matchesWindow(candidate.getClassName(), candidate.getName(), candidate.getWidth(), candidate.getHeight())) continue;
            if (!sawWindow) {
                sawWindow = true;
                record("EA launcher window detected · " + candidate.getWidth() + " × " + candidate.getHeight());
            }
            if (content) {
                sawContent = true;
                record("The X server received a content update for the EA launcher window.");
            }
            return;
        }
    }

    @Override
    public synchronized void call(String line) {
        if (finished || xErrors.size() >= 12) return;
        String detail = EaBrowserReport.xError(line);
        if (!detail.isEmpty() && xErrors.add(detail)) record(detail);
    }

    public synchronized void finish() {
        if (finished) return;
        launchMonitor.stop();
        finished = true;
        notifyAll();
        if (!redrawTargets.isEmpty()) {
            record("The session ended without fresh drawing on the EA windows asked to repaint.");
            redrawTargets.clear();
        }
        if (!sawWindow) record("The session ended before Game Desk recognized an EA launcher window.");
        else if (!sawContent) record("Game Desk saw the EA window but did not observe a content update.");
        if (desktopLog.changed()) record("EA Desktop wrote to its launcher log during this run.");
        String details = browserLog.freshDetails();
        if (!details.isEmpty()) record(details);
    }

    private void record(String message) {
        LastRun.record(app, EaClient.ID, message);
    }
}
