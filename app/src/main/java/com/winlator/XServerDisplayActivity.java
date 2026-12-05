package com.winlator;

import android.app.Activity;
import android.app.PictureInPictureParams;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.res.Configuration;
import android.os.Bundle;
import android.view.KeyEvent;
import android.view.Menu;
import android.view.MenuItem;
import android.view.MotionEvent;
import android.view.View;
import android.widget.ArrayAdapter;
import android.widget.CheckBox;
import android.widget.FrameLayout;
import android.widget.Spinner;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.view.GravityCompat;
import androidx.drawerlayout.widget.DrawerLayout;
import androidx.preference.PreferenceManager;

import com.google.android.material.navigation.NavigationView;
import com.winlator.alsaserver.ALSAClient;
import com.winlator.container.AudioDrivers;
import com.winlator.container.Container;
import com.winlator.container.ContainerManager;
import com.winlator.container.DXWrappers;
import com.winlator.container.GraphicsDrivers;
import com.winlator.container.Shortcut;
import com.winlator.contentdialog.ActiveWindowsDialog;
import com.winlator.contentdialog.AudioDriverConfigDialog;
import com.winlator.contentdialog.ContentDialog;
import com.winlator.contentdialog.DXVKConfigDialog;
import com.winlator.contentdialog.DebugDialog;
import com.winlator.contentdialog.ScreenEffectDialog;
import com.winlator.contentdialog.TurnipConfigDialog;
import com.winlator.contentdialog.VKD3DConfigDialog;
import com.winlator.contentdialog.VirGLConfigDialog;
import com.winlator.contentdialog.WineD3DConfigDialog;
import com.winlator.core.AppUtils;
import com.winlator.core.DefaultVersion;
import com.winlator.core.EnvVars;
import com.winlator.core.FileUtils;
import com.winlator.core.GeneralComponents;
import com.winlator.core.KeyValueSet;
import com.winlator.core.LocaleHelper;
import com.winlator.core.DownloadProgressDialog;
import com.winlator.core.PreloaderDialog;
import com.winlator.core.ProcessHelper;
import com.winlator.core.StringUtils;
import com.winlator.core.TarCompressorUtils;
import com.winlator.core.Win32AppWorkarounds;
import com.winlator.core.WineInfo;
import com.winlator.core.WineInstaller;
import com.winlator.core.WineRegistryEditor;
import com.winlator.core.WineStartMenuCreator;
import com.winlator.core.WineThemeManager;
import com.winlator.core.WineUtils;
import com.winlator.inputcontrols.ControlsProfile;
import com.winlator.inputcontrols.ExternalController;
import com.winlator.inputcontrols.InputControlsManager;
import com.winlator.math.Mathf;
import com.winlator.renderer.GLRenderer;
import com.winlator.services.ForegroundService;
import com.winlator.widget.FrameRating;
import com.winlator.widget.InputControlsView;
import com.winlator.widget.MagnifierView;
import com.winlator.widget.TouchpadView;
import com.winlator.widget.XServerView;
import com.winlator.winhandler.TaskManagerDialog;
import com.winlator.winhandler.WinHandler;
import com.winlator.xconnector.UnixSocketConfig;
import com.winlator.xenvironment.RootFS;
import com.winlator.xenvironment.XEnvironment;
import com.winlator.xenvironment.components.ALSAServerComponent;
import com.winlator.xenvironment.components.GuestProgramLauncherComponent;
import com.winlator.xenvironment.components.NetworkInfoUpdateComponent;
import com.winlator.xenvironment.components.PulseAudioComponent;
import com.winlator.xenvironment.components.SysVSharedMemoryComponent;
import com.winlator.xenvironment.components.VirGLRendererComponent;
import com.winlator.xenvironment.components.VortekRendererComponent;
import com.winlator.xenvironment.components.XServerComponent;
import com.winlator.xserver.Atom;
import com.winlator.xserver.Property;
import com.winlator.xserver.ScreenInfo;
import com.winlator.xserver.Window;
import com.winlator.xserver.WindowManager;
import com.winlator.xserver.XResource;
import com.winlator.xserver.XResourceManager;
import com.winlator.xserver.XServer;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.lang.ref.WeakReference;
import java.util.Objects;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import com.winlator.games.BattleClient;
import com.winlator.games.BattleRuntime;
import com.winlator.games.BattleMesa;
import com.winlator.games.BattleSetupSession;
import com.winlator.games.UbisoftClient;
import com.winlator.games.EpicLaunch;
import com.winlator.games.EaDisplaySession;
import com.winlator.games.EpicSoftwareRenderer;
import com.winlator.games.EpicStartupDialog;
import com.winlator.games.EpicUpdateSession;
import com.winlator.xserver.XClient;
import com.winlator.games.LastRun;
import com.winlator.games.GameWinetricks;
import com.winlator.games.EaSetup;
import com.winlator.games.WindowsRuntimes;

public class XServerDisplayActivity extends AppCompatActivity implements NavigationView.OnNavigationItemSelectedListener {
    // The display uses singleTask and stays alive while the user browses the shelf in PiP.
    private static WeakReference<XServerDisplayActivity> activeDisplay = new WeakReference<>(null);

    public static boolean hasActiveSession() { return activeLaunch() != null; }

    private static Intent activeLaunch() {
        XServerDisplayActivity display = activeDisplay.get();
        return display == null || display.isFinishing() || display.isDestroyed() ? null : display.getIntent();
    }

    public static boolean isDisplayingGame(String gameId) {
        Intent activeLaunch = activeLaunch();
        return activeLaunch != null && gameId != null && gameId.equals(activeLaunch.getStringExtra("nth_game_id"));
    }

    public static boolean startOrResume(Activity caller, Intent launch) {
        Intent activeLaunch = activeLaunch();
        if (activeLaunch != null) {
            if (activeLaunch.getIntExtra("container_id", -1) != launch.getIntExtra("container_id", -1)
                    || !Objects.equals(activeLaunch.getStringExtra("exec_path"), launch.getStringExtra("exec_path"))
                    || UbisoftClient.isInstalledLaunch(activeLaunch) != UbisoftClient.isInstalledLaunch(launch)
                    || BattleClient.usesMesa(activeLaunch) != BattleClient.usesMesa(launch)
                    || BattleClient.usesSoftwareSignIn(activeLaunch) != BattleClient.usesSoftwareSignIn(launch)
                    || BattleClient.isInstalledLaunch(activeLaunch) != BattleClient.isInstalledLaunch(launch)
                    || activeLaunch.getBooleanExtra(EpicLaunch.OPENGL, false) != launch.getBooleanExtra(EpicLaunch.OPENGL, false)
                    || activeLaunch.getBooleanExtra(EpicLaunch.SKIP_SELF_UPDATE, false) != launch.getBooleanExtra(EpicLaunch.SKIP_SELF_UPDATE, false)
                    || !Objects.equals(EpicLaunch.graphicsOption(activeLaunch), EpicLaunch.graphicsOption(launch))
                    || !Objects.equals(activeLaunch.getStringExtra(EpicLaunch.REPAIR_SERVICE_RUN), launch.getStringExtra(EpicLaunch.REPAIR_SERVICE_RUN))
                    || !Objects.equals(activeLaunch.getStringExtra("nth_epic_uri"), launch.getStringExtra("nth_epic_uri"))
                    || !Objects.equals(activeLaunch.getStringExtra("shortcut_path"), launch.getStringExtra("shortcut_path"))) {
                android.widget.Toast.makeText(caller, R.string.close_current_session, android.widget.Toast.LENGTH_LONG).show();
                return false;
            }
        } else if (launch.hasExtra("nth_game_id")) {
            LastRun.begin(caller, launch.getStringExtra("nth_game_id"), new File(launch.getStringExtra("exec_path")).getName());
        }
        caller.startActivity(launch);
        return true;
    }

    private XServerView xServerView;
    private InputControlsView inputControlsView;
    private TouchpadView touchpadView;
    private XEnvironment environment;
    private DrawerLayout drawerLayout;
    private Container container;
    private XServer xServer;
    private EpicStartupDialog epicStartup;
    private final EpicUpdateSession<XClient> epicUpdate = new EpicUpdateSession<>();
    private InputControlsManager inputControlsManager;
    private RootFS rootFS;
    private FrameRating frameRating;
    private Runnable editInputControlsCallback;
    private Shortcut shortcut;
    private String[] graphicsDriver = {GraphicsDrivers.DEFAULT_VULKAN_DRIVER, GraphicsDrivers.DEFAULT_OPENGL_DRIVER};
    private String audioDriver = Container.DEFAULT_AUDIO_DRIVER;
    private String dxwrapper = Container.DEFAULT_DXWRAPPER;
    private ScreenInfo screenInfo = new ScreenInfo(Container.DEFAULT_SCREEN_SIZE);
    private KeyValueSet[] dxwrapperConfig;
    private KeyValueSet[] graphicsDriverConfig = {new KeyValueSet(), new KeyValueSet()};
    private KeyValueSet audioDriverConfig;
    private String wincomponents;
    private WineInfo wineInfo;
    private final EnvVars envVars = new EnvVars();
    private EnvVars overrideEnvVars;
    private ClipboardManager clipboardManager;
    private SharedPreferences preferences;
    private final WinHandler winHandler = new WinHandler(this);
    private float globalCursorSpeed = 1.0f;
    private boolean capturePointerOnExternalMouse = true;
    private MagnifierView magnifierView;
    private DebugDialog debugDialog;
    private final ScheduledExecutorService startup = Executors.newSingleThreadScheduledExecutor();
    private volatile EpicLaunch activeEpic;
    private EaDisplaySession eaDisplay;
    private BattleSetupSession battleSetup;
    private volatile boolean battleSetupClosed;
    private volatile int battleDesktopExit;
    private boolean eaMesaReady;
    private DownloadProgressDialog setupProgress;
    public int frameRatingWindowId = -1;
    private Win32AppWorkarounds win32AppWorkarounds;
    private String screenEffectProfile;

    @Override
    public void onCreate(Bundle savedInstanceState) {
        AppUtils.setActivityTheme(this);
        super.onCreate(savedInstanceState);
        String gameId = getIntent().getStringExtra("nth_game_id");
        activeDisplay = new WeakReference<>(this);
        com.winlator.games.LastRun.record(this, gameId, "Opening the Windows display");
        try {
            openDisplay();
        } catch (RuntimeException | LinkageError error) {
            if (gameId == null) throw error;
            com.winlator.games.LastRun.fail(this, gameId, com.winlator.games.LastRun.describe(error));
            finish();
        }
    }

    private void openDisplay() {
        AppUtils.hideSystemUI(this);
        AppUtils.keepScreenOn(this);
        setContentView(R.layout.xserver_display_activity);
        ForegroundService.startSession(this);

        final PreloaderDialog preloaderDialog = new PreloaderDialog(this);
        preferences = PreferenceManager.getDefaultSharedPreferences(this);
        boolean useAndroidClipboardOnWine = preferences.getBoolean("use_android_clipboard_on_wine", false);
        clipboardManager = useAndroidClipboardOnWine ? (ClipboardManager)getSystemService(CLIPBOARD_SERVICE) : null;

        drawerLayout = findViewById(R.id.DrawerLayout);
        drawerLayout.setOnApplyWindowInsetsListener((view, windowInsets) -> windowInsets.replaceSystemWindowInsets(0, 0, 0, 0));
        drawerLayout.setDrawerLockMode(DrawerLayout.LOCK_MODE_LOCKED_CLOSED);

        NavigationView navigationView = findViewById(R.id.NavigationView);
        ProcessHelper.removeAllDebugCallbacks();
        boolean enableLogs = preferences.getBoolean("enable_wine_debug", false) || preferences.getInt("box64_logs", 0) >= 1;
        if (enableLogs) ProcessHelper.addDebugCallback(debugDialog = new DebugDialog(this));
        Menu menu = navigationView.getMenu();
        menu.findItem(R.id.menu_item_logs).setVisible(enableLogs);
        navigationView.setNavigationItemSelectedListener(this);

        rootFS = RootFS.find(this);

        if (!isGenerateWineprefix()) {
            ContainerManager containerManager = new ContainerManager(this);
            container = containerManager.getContainerById(getIntent().getIntExtra("container_id", 0));
            containerManager.activateContainer(container);

            boolean wineprefixNeedsUpdate = container.getExtra("wineprefixNeedsUpdate").equals("t");
            if (wineprefixNeedsUpdate) {
                preloaderDialog.show(R.string.updating_system_files);
                WineUtils.updateWineprefix(this, (status) -> {
                    if (status == 0) {
                        container.putExtra("wineprefixNeedsUpdate", null);
                        container.putExtra("wincomponents", null);
                        container.saveData();
                        AppUtils.restartActivity(this);
                    }
                    else finish();
                });
                return;
            }

            win32AppWorkarounds = new Win32AppWorkarounds(this);

            String wineVersion = container.getWineVersion();
            wineInfo = WineInfo.fromIdentifier(this, wineVersion);

            if (wineInfo != WineInfo.MAIN_WINE_INFO) rootFS.setWinePath(wineInfo.path);

            String shortcutPath = getIntent().getStringExtra("shortcut_path");
            if (shortcutPath != null && !shortcutPath.isEmpty()) shortcut = new Shortcut(container, new File(shortcutPath));

            String graphicsDriver = container.getGraphicsDriver();
            audioDriver = container.getAudioDriver();
            String dxwrapper = container.getDXWrapper();
            wincomponents = container.getWinComponents();
            String dxwrapperConfig = container.getDXWrapperConfig();
            String graphicsDriverConfig = container.getGraphicsDriverConfig();
            audioDriverConfig = new KeyValueSet(container.getAudioDriverConfig());
            screenInfo = resolveScreenInfo(container.getScreenSize());

            if (shortcut != null) {
                graphicsDriver = shortcut.getExtra("graphicsDriver", container.getGraphicsDriver());
                audioDriver = shortcut.getExtra("audioDriver", container.getAudioDriver());
                dxwrapper = shortcut.getExtra("dxwrapper", container.getDXWrapper());
                wincomponents = shortcut.getExtra("wincomponents", container.getWinComponents());
                dxwrapperConfig = shortcut.getExtra("dxwrapperConfig", container.getDXWrapperConfig());
                graphicsDriverConfig = shortcut.getExtra("graphicsDriverConfig", container.getGraphicsDriverConfig());
                audioDriverConfig = new KeyValueSet(shortcut.getExtra("audioDriverConfig", container.getAudioDriverConfig()));
                screenInfo = resolveScreenInfo(shortcut.getExtra("screenSize", container.getScreenSize()));

                String dinputMapperType = shortcut.getExtra("dinputMapperType");
                if (!dinputMapperType.isEmpty()) winHandler.gamepadHandler.setDInputMapperType(Byte.parseByte(dinputMapperType));

                win32AppWorkarounds.applyStartupWorkarounds(!shortcut.wmClass.isEmpty() ? shortcut.wmClass : shortcut.path);
            }
            else {
                Intent intent = getIntent();
                if (intent.hasExtra("exec_path")) win32AppWorkarounds.applyStartupWorkarounds(FileUtils.getName(intent.getStringExtra("exec_path")));
            }

            this.graphicsDriver = GraphicsDrivers.parseIdentifiers(graphicsDriver);
            this.graphicsDriverConfig = GraphicsDrivers.parseConfigs(graphicsDriver, graphicsDriverConfig);
            boolean battleClient = BattleClient.isInstalledLaunch(getIntent());
            if (battleClient || EpicLaunch.usesGladio(getIntent())) this.graphicsDriver[1] = GraphicsDrivers.GLADIO;
            if (EpicLaunch.usesDxvk(getIntent())) {
                dxwrapper = DXWrappers.DXVK;
                dxwrapperConfig = "version=" + DefaultVersion.MINOR_DXVK;
            } else if (battleClient || EpicLaunch.SOFTWARE.equals(EpicLaunch.graphicsOption(getIntent())) || EaDisplaySession.isInstalledLauncher(getIntent())) {
                dxwrapper = DXWrappers.WINED3D;
                dxwrapperConfig = "version=" + DefaultVersion.WINED3D + ",renderer=gl";
            } else if (EpicLaunch.WINE_VULKAN.equals(EpicLaunch.graphicsOption(getIntent()))) {
                dxwrapper = DXWrappers.WINED3D;
                dxwrapperConfig = "version=" + DefaultVersion.WINED3D + ",renderer=vulkan";
            }
            this.dxwrapper = DXWrappers.parseIdentifier(dxwrapper);
            this.dxwrapperConfig = DXWrappers.parseConfigs(dxwrapper, dxwrapperConfig);
        }

        final String gameId = getIntent().getStringExtra("nth_game_id");
        if (EpicLaunch.isStorefront(getIntent())) {
            epicStartup = new EpicStartupDialog(this, preloaderDialog);
            epicStartup.watch(EpicLaunch.rendererName(getIntent()), getIntent().hasExtra(EpicLaunch.REPAIR_SERVICE_RUN),
                    () -> activeEpic == null ? getString(R.string.preparing_epic) : activeEpic.startupDetails(),
                    details -> {
                        LastRun.fail(this, gameId, details + "\nAndroid memory: " + EpicLaunch.availableMemory(this));
                        finish();
                    });
        } else if (GameWinetricks.ID.equals(gameId) || WindowsRuntimes.isSetup(gameId) || EaSetup.matches(getIntent())) {
            setupProgress = new DownloadProgressDialog(this);
            String title = WindowsRuntimes.isSetup(gameId) ? "Windows setup" :
                    GameWinetricks.ID.equals(gameId) ? "Winetricks" : "EA setup";
            setupProgress.showSetup(title, WindowsRuntimes.BATTLE_ID.equals(gameId) ? "Preparing the Battle.net Windows drive…" : "Preparing the Nth Games Windows drive…");
        } else {
            preloaderDialog.show(R.string.starting_up);
        }

        if (gameId != null) com.winlator.games.LastRun.record(this, gameId,
            "Windows drive ready · " + String.join(" / ", graphicsDriver) + " · " + dxwrapper);
        startup.execute(() -> runStartupStep(() -> {
            if (!isGenerateWineprefix()) {
                setupWineSystemFiles();
                stage("Installing graphics driver files");
                extractGraphicsDriverFiles();
                stage("Configuring Wine audio");
                changeWineAudioDriver();
            }
            runOnUiThread(() -> runStartupStep(() -> {
                openWindowSystem(preloaderDialog);
                stage("Opening the Android graphics surface");
                setupUI();
                startup.execute(() -> runStartupStep(this::setupXEnvironment));
            }));
        }));
    }

    void observeEaWindow(Window window, boolean content) {
        if (eaDisplay != null) eaDisplay.observe(window, content);
    }

    private void openWindowSystem(PreloaderDialog preloaderDialog) {
        eaDisplay = EaDisplaySession.start(this, eaMesaReady);
        inputControlsManager = new InputControlsManager(this);
        com.winlator.games.LastRun.record(this, getIntent().getStringExtra("nth_game_id"), "Initializing display and graphics");
        xServer = new XServer(this, screenInfo);
        if (EaSetup.matches(getIntent())) xServer.windowManager.allowLateInstallerUnmaps();
        xServer.setWinHandler(winHandler);
        final boolean storefront = EpicLaunch.isStorefront(getIntent());
        final int modernTitle = storefront ? Atom.internAtom("_NET_WM_NAME") : -1;
        if (storefront) xServer.windowManager.addOnResourceLifecycleListener(new XResourceManager.OnResourceLifecycleListener() {
            @Override public void onFreeResource(XResource resource) { epicUpdate.windowHidden(resource.id); }
        });
        final boolean[] flags = {false, shortcut != null || getIntent().hasExtra("exec_path")};
        xServer.windowManager.addOnWindowModificationListener(new WindowManager.OnWindowModificationListener() {
            @Override
            public void onUpdateWindowContent(Window window) {
                observeEaWindow(window, true);
                if (window.id == frameRatingWindowId) frameRating.update();
                if (storefront && !epicUpdate.hasContentUpdate()) {
                    for (Window ancestor = window; ancestor != null; ancestor = ancestor.getParent()) {
                        if (epicUpdate.firstContentUpdate(ancestor.id)) {
                            stage("The X server received a content update for Epic’s launcher window.");
                            break;
                        }
                    }
                }
            }

            private boolean reportedWindow;

            private void observeWindow(Window window) {
                observeEaWindow(window, false);
                if (!storefront && reportedWindow) return;
                if (!window.isRenderable() || (storefront && window.getMapState() != Window.MapState.VIEWABLE)) {
                    if (storefront) epicUpdate.windowHidden(window.id);
                    return;
                }
                String windowClass = window.getClassName();
                boolean ready = !windowClass.isEmpty();
                if (storefront) {
                    Property property = window.getProperty(modernTitle);
                    String title = property == null ? "" : property.toString();
                    ready = EpicLaunch.isClientWindow(windowClass, title.isEmpty() ? window.getName() : title,
                            window.getWidth(), window.getHeight());
                }
                if (!flags[0] && ready) {
                    updateCursorVisibility();
                    if (storefront) runOnUiThread(epicStartup::dismiss);
                    else preloaderDialog.closeOnUiThread();
                    flags[0] = true;
                }
                if (!ready) {
                    if (storefront) epicUpdate.windowHidden(window.id);
                    return;
                }
                if (storefront && epicUpdate.windowMapped(window.id, window.originClient, window.getProcessId())) {
                    window.originClient.addOnDestroyListener(epicUpdate::disconnected);
                }
                if (reportedWindow) return;
                String key = getIntent().getStringExtra("nth_game_id");
                if (storefront) {
                    LastRun.epicWindowOpened(XServerDisplayActivity.this, window.getWidth(), window.getHeight());
                    EpicLaunch.rememberOpenedRenderer(XServerDisplayActivity.this, getIntent());
                } else {
                    LastRun.record(XServerDisplayActivity.this, key, "First Windows window · " + windowClass);
                    // Keep the launch PID until EA exits so a host crash after Explorer opened can be recovered.
                    if (!EaDisplaySession.isInstalledLauncher(getIntent())) LastRun.clearPending(XServerDisplayActivity.this, key);
                }
                reportedWindow = true;
            }

            @Override
            public void onUpdateWindowGeometry(Window window, boolean resized) {
                if (storefront && resized) observeWindow(window);
            }

            @Override
            public void onModifyWindowProperty(Window window, Property property) {
                if (property.name == Atom.WM_CLASS || property.name == Atom.WM_NAME) observeEaWindow(window, false);
                if (storefront && (property.name == Atom.WM_NAME || property.name == modernTitle || property.name == Atom.WM_CLASS)) observeWindow(window);
            }

            private void observeMappedTree(Window window) {
                observeWindow(window);
                if (storefront) for (Window child : window.getChildren())
                    if (child.attributes.isMapped()) observeMappedTree(child);
            }

            @Override
            public void onMapWindow(Window window) {
                observeMappedTree(window);

                if (flags[1] && window.attributes.isViewable() && window.isDesktopWindow()) {
                    window.attributes.setViewable(false);
                    if (window.attributes.isEnabled()) window.disableAllDescendants();
                }

                if (win32AppWorkarounds != null) win32AppWorkarounds.applyWindowWorkarounds(window);
                changeFrameRatingVisibility(window, true);
            }

            @Override
            public void onUnmapWindow(Window window) {
                if (storefront) observeMappedTree(window);
                changeFrameRatingVisibility(window, false);
            }
        });
    }

    private final Runnable explainEpicRestart = () -> {
        TextView label = findViewById(R.id.EpicRestartWait);
        if (!isFinishing() && !isDestroyed() && !epicUpdate.isCancelled() && label.getVisibility() == View.VISIBLE)
            label.setText(R.string.epic_restart_wait);
    };

    private void showEpicRestartWait(boolean visible) {
        runOnUiThread(() -> {
            if (isFinishing() || isDestroyed() || epicUpdate.isCancelled()) return;
            TextView label = findViewById(R.id.EpicRestartWait);
            label.removeCallbacks(explainEpicRestart);
            label.setVisibility(visible ? View.VISIBLE : View.GONE);
            if (visible) {
                label.setText(R.string.reconnecting_epic);
                label.bringToFront();
                label.postDelayed(explainEpicRestart, EpicStartupDialog.CONNECTING_MILLIS);
            }
        });
    }

    private void setupStage(String message) {
        stage(message);
        runOnUiThread(() -> { if (setupProgress != null && !isFinishing() && !isDestroyed()) setupProgress.setMessage(message); });
    }

    private void stage(String message) {
        LastRun.record(this, getIntent().getStringExtra("nth_game_id"), message);
    }

    private void runStartupStep(Runnable task) {
        if (isFinishing() || isDestroyed()) return;
        try {
            task.run();
        } catch (RuntimeException | LinkageError error) {
            String key = getIntent().getStringExtra("nth_game_id");
            if (key == null) throw error;
            LastRun.fail(this, key, LastRun.describe(error));
            runOnUiThread(this::finish);
        }
    }

    @Override
    protected void attachBaseContext(Context newBase) {
        super.attachBaseContext(LocaleHelper.setSystemLocale(newBase));
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, @Nullable Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == MainActivity.EDIT_INPUT_CONTROLS_REQUEST_CODE && resultCode == Activity.RESULT_OK) {
            if (editInputControlsCallback != null) {
                editInputControlsCallback.run();
                editInputControlsCallback = null;
            }
        }
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);

        if (hasFocus) {
            if (capturePointerOnExternalMouse && inputControlsView != null && touchpadView != null) {
                // Captured events are delivered to the focused view.
                View captureView = inputControlsView.getVisibility() == View.VISIBLE ? inputControlsView : touchpadView;
                if (captureView.requestFocus()) captureView.requestPointerCapture();
            }

            if (winHandler != null && clipboardManager != null && clipboardManager.hasPrimaryClip()) {
                ClipData primaryClip = clipboardManager.getPrimaryClip();
                if (primaryClip != null && primaryClip.getItemCount() > 0 && primaryClip.getItemAt(0).getText() != null) {
                    winHandler.setClipboardData(primaryClip.getItemAt(0).getText().toString());
                }
            }
        }
    }

    @Override
    public void onResume() {
        super.onResume();
        if (environment != null) {
            xServerView.onResume();
            environment.onResume();
        }
        ForegroundService.onResumeSession(this);
    }

    @Override
    public void onPause() {
        ForegroundService.onPauseSession(this);
        super.onPause();
        if (environment != null && !isInPictureInPictureMode()) {
            environment.onPause();
            xServerView.onPause();
        }
    }

    @Override
    public void onPictureInPictureModeChanged(boolean isInPictureInPictureMode, Configuration newConfig) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig);
        ForegroundService.setPipMode(isInPictureInPictureMode);
    }

    @Override
    protected void onDestroy() {
        battleSetupClosed = true;
        if (setupProgress != null) setupProgress.close();
        if (eaDisplay != null) eaDisplay.finish();
        if (epicStartup != null) {
            epicStartup.dismiss();
            View restart = findViewById(R.id.EpicRestartWait);
            if (restart != null) restart.removeCallbacks(explainEpicRestart);
        }
        epicUpdate.cancel();
        startup.shutdown();
        ForegroundService.setPipMode(false);
        if (isFinishing() && !LastRun.hasFailure(this)) {
            LastRun.clearPending(this, getIntent().getStringExtra("nth_game_id"));
        }
        winHandler.stop();
        if (environment != null) environment.stopEnvironmentComponents();
        ForegroundService.stopSession(this);
        if (activeDisplay.get() == this) activeDisplay.clear();
        super.onDestroy();
    }

    @Override
    public void onBackPressed() {
        if (environment != null) {
            if (!drawerLayout.isDrawerOpen(GravityCompat.START)) {
                drawerLayout.openDrawer(GravityCompat.START);
            }
            else drawerLayout.closeDrawers();
        }
    }

    @Override
    public boolean onNavigationItemSelected(@NonNull MenuItem item) {
        switch (item.getItemId()) {
            case R.id.menu_item_keyboard:
                AppUtils.showKeyboard(this);
                drawerLayout.closeDrawers();
                break;
            case R.id.menu_item_input_controls:
                showInputControlsDialog();
                drawerLayout.closeDrawers();
                break;
            case R.id.menu_item_toggle_fullscreen:
                xServerView.getRenderer().toggleFullscreen();
                drawerLayout.closeDrawers();
                break;
            case R.id.menu_item_task_manager:
                (new TaskManagerDialog(this)).show();
                drawerLayout.closeDrawers();
                break;
            case R.id.menu_item_active_windows:
                (new ActiveWindowsDialog(this)).show();
                drawerLayout.closeDrawers();
                break;
            case R.id.menu_item_magnifier:
                final GLRenderer renderer = xServerView.getRenderer();
                if (magnifierView == null) {
                    final FrameLayout container = findViewById(R.id.FLXServerDisplay);
                    magnifierView = new MagnifierView(this);
                    magnifierView.setZoomButtonCallback((value) -> {
                        renderer.setMagnifierZoom(Mathf.clamp(renderer.getMagnifierZoom() + value, 1.0f, 3.0f));
                        magnifierView.setZoomValue(renderer.getMagnifierZoom());
                    });
                    magnifierView.setZoomValue(renderer.getMagnifierZoom());
                    magnifierView.setHideButtonCallback(() -> {
                        container.removeView(magnifierView);
                        magnifierView = null;
                    });
                    container.addView(magnifierView);
                }
                drawerLayout.closeDrawers();
                break;
            case R.id.menu_item_screen_effect:
                (new ScreenEffectDialog(this)).show();
                drawerLayout.closeDrawers();
                break;
            case R.id.menu_item_close_game:
                drawerLayout.closeDrawers();
                minimizeGame();
                break;
            case R.id.menu_item_logs:
                debugDialog.show();
                drawerLayout.closeDrawers();
                break;
            case R.id.menu_item_touchpad_help:
                showTouchpadHelpDialog();
                break;
            case R.id.menu_item_exit:
                exitFromMenu();
                break;
        }
        return true;
    }

    public SharedPreferences getPreferences() {
        return preferences;
    }

    private void minimizeGame() {
        if (getPackageManager().hasSystemFeature(android.content.pm.PackageManager.FEATURE_PICTURE_IN_PICTURE)) {
            try {
                android.util.Rational ratio = screenInfo.aspectRatio();
                PictureInPictureParams.Builder params = new PictureInPictureParams.Builder();
                if (ratio.floatValue() >= 1f / 2.39f && ratio.floatValue() <= 2.39f) params.setAspectRatio(ratio);
                if (enterPictureInPictureMode(params.build())) return;
            } catch (IllegalStateException unavailable) {
                android.util.Log.i("Nth Game Desk", "Picture-in-picture unavailable", unavailable);
            }
        }
        new androidx.appcompat.app.AlertDialog.Builder(this)
                .setMessage(R.string.close_without_pip)
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(R.string.close_game, (dialog, which) -> exitFromMenu()).show();
    }

    private void exitFromMenu() {
        if (activeEpic != null) stage("Windows session closed by user.\n" + activeEpic.startupDetails());
        if (eaDisplay != null) stage("EA Windows session closed by user.");
        exit();
    }

    private void exit() {
        battleSetupClosed = true;
        if (eaDisplay != null) eaDisplay.finish();
        epicUpdate.cancel();
        if (activeEpic != null) activeEpic.recordUpdateResult(this::stage);
        winHandler.stop();
        if (environment != null) environment.stopEnvironmentComponents();

        Intent intent = getIntent();
        com.winlator.games.LastRun.clearPending(this, intent.getStringExtra("nth_game_id"));
        if (intent.hasExtra("exec_path") && !intent.getBooleanExtra("nth_game", false)) {
            AppUtils.RestartApplicationOptions options = new AppUtils.RestartApplicationOptions();
            options.containerId = container.id;
            options.startPath = FileUtils.getDirname(intent.getStringExtra("exec_path"));
            AppUtils.restartApplication(this, options);
        }
        else AppUtils.restartApplication(this);
        ForegroundService.stopSession(this);
    }

    private void setupWineSystemFiles() {
        String appVersion = String.valueOf(AppUtils.getVersionCode(this));
        String rfsVersion = String.valueOf(rootFS.getVersion());
        boolean containerDataChanged = false;

        stage("Checking the Windows drive");
        boolean software = EpicLaunch.SOFTWARE.equals(EpicLaunch.graphicsOption(getIntent()));
        try {
            int helpers = EpicSoftwareRenderer.configure(new File(container.getRootDir(), ".wine/drive_c"),
                    software ? new File(getIntent().getStringExtra("exec_path")) : null);
            if (software) stage("Mesa prepared for the launcher and " + helpers + " additional 64-bit Epic folders.");
        } catch (java.io.IOException error) {
            throw new IllegalStateException("Could not prepare Epic’s graphics libraries. " + error.getMessage(), error);
        }
        if (EaDisplaySession.isInstalledLauncher(getIntent())) {
            try {
                EpicSoftwareRenderer.prepareEa(new File(container.getRootDir(), ".wine/drive_c"),
                        new File(getIntent().getStringExtra("exec_path")), getAssets());
                eaMesaReady = true;
            } catch (java.io.IOException error) {
                stage("EA will use its previous drawing mode. " + error.getMessage());
            }
        }
        if (BattleRuntime.isPrivateDrive(container)) configureBattleMesa(false);
        boolean wineprefixWasUpdated = WineUtils.isWineprefixWasUpdated(container);
        if (!container.getExtra("appVersion").equals(appVersion) || !container.getExtra("rfsVersion").equals(rfsVersion) || wineprefixWasUpdated) {
            applyGeneralPatches(container);
            container.putExtra("appVersion", appVersion);
            container.putExtra("rfsVersion", rfsVersion);
            containerDataChanged = true;
        }

        stage("Checking the user registry");
        if (verifyUserRegistry()) containerDataChanged = true;
        stage("Installing Direct3D libraries");
        if (extractDXWrapperFiles()) containerDataChanged = true;

        if (!wincomponents.equals(container.getExtra("wincomponents"))) {
            stage("Installing Windows components");
            extractWinComponentFiles();
            container.putExtra("wincomponents", wincomponents);
            containerDataChanged = true;
        }

        String desktopTheme = container.getDesktopTheme();
        if (!(desktopTheme+","+screenInfo).equals(container.getExtra("desktopTheme"))) {
            stage("Applying the Windows theme");
            WineThemeManager.apply(this, new WineThemeManager.ThemeInfo(desktopTheme), screenInfo);
            container.putExtra("desktopTheme", desktopTheme+","+screenInfo);
            containerDataChanged = true;
        }

        stage("Preparing Windows drives and services");
        WineStartMenuCreator.create(this, container);
        WineUtils.createDosdevicesSymlinks(container, true);

        String startupSelection = String.valueOf(container.getStartupSelection());
        if (!startupSelection.equals(container.getExtra("startupSelection")) || wineprefixWasUpdated) {
            WineUtils.changeServicesStatus(container, container.getStartupSelection());
            container.putExtra("startupSelection", startupSelection);
            containerDataChanged = true;
        }

        boolean openAndroidBrowserFromWine = preferences.getBoolean("open_android_browser_from_wine", true);
        String openAndroidBrowserFromWineStr = openAndroidBrowserFromWine ? "t" : "f";
        if (!openAndroidBrowserFromWineStr.equals(container.getExtra("openAndroidBrowserFromWine")) || wineprefixWasUpdated) {
            WineUtils.changeBrowsersRegistryKey(container, openAndroidBrowserFromWine);
            container.putExtra("openAndroidBrowserFromWine", openAndroidBrowserFromWineStr);
            containerDataChanged = true;
        }

        if (containerDataChanged) container.saveData();
        if (BattleRuntime.isPrivateDrive(container) && BattleClient.usesMesa(getIntent())) configureBattleMesa(true);
    }

    private void configureBattleMesa(boolean enabled) {
        try {
            BattleMesa.configure(new File(container.getRootDir(), ".wine/drive_c"), getAssets(), enabled);
            if (enabled) stage("Prepared 32-bit and 64-bit Mesa drivers on the private Battle.net drive.");
        } catch (java.io.IOException error) {
            throw new IllegalStateException("Battle.net Mesa setup failed: " + error.getMessage(), error);
        }
    }

    private void setupXEnvironment() {
        stage("Configuring display and audio services");
        String rootPath = rootFS.getRootDir().getPath();
        envVars.put("MESA_DEBUG", "silent");
        envVars.put("MESA_NO_ERROR", "1");
        envVars.put("WINEPREFIX", rootPath+RootFS.WINEPREFIX);
        envVars.put("WINE_DO_NOT_CREATE_DXGI_DEVICE_MANAGER", "1");

        boolean enableWineDebug = preferences.getBoolean("enable_wine_debug", false);
        String wineDebugChannels = preferences.getString("wine_debug_channels", SettingsFragment.DEFAULT_WINE_DEBUG_CHANNELS);
        envVars.put("WINEDEBUG", enableWineDebug && !wineDebugChannels.isEmpty() ? "+"+wineDebugChannels.replace(",", ",+") : "-all");

        FileUtils.clear(rootFS.getTmpDir());

        GuestProgramLauncherComponent guestProgramLauncherComponent = new GuestProgramLauncherComponent();

        EpicLaunch epicStorefront = container != null && EpicLaunch.isStorefront(getIntent())
                ? new EpicLaunch(getIntent(), container) : null;
        NetworkInfoUpdateComponent network = new NetworkInfoUpdateComponent(
                epicStorefront == null ? null : this::stage,
                BattleRuntime.isPrivateDrive(container) && epicStorefront == null ? this::stage : null);
        activeEpic = epicStorefront;
        if (container != null) {
            if (container.getHUDMode() == FrameRating.Mode.FULL.ordinal()) envVars.put("X11_WND_GPU_INFO", "1");

            if (GameWinetricks.ID.equals(getIntent().getStringExtra("nth_game_id"))) {
                guestProgramLauncherComponent.setHostTool(GameWinetricks.command(this, rootFS, container.getRootDir()));
                stage("Running Winetricks for Visual C++ 2015–2022.");
            } else if (WindowsRuntimes.isSetup(getIntent().getStringExtra("nth_game_id"))) {
                envVars.put("NTH_FIRST_SETUP", "1");
                WindowsRuntimes.configure(guestProgramLauncherComponent, this, rootFS, container, this::setupStage);
            } else if (BattleRuntime.isPrivateDrive(container)
                    && (BattleClient.isSetupLaunch(getIntent()) || BattleClient.isInstalledLaunch(getIntent()))) {
                boolean installer = BattleClient.isSetupLaunch(getIntent());
                if (installer) battleSetup = new BattleSetupSession(container);
                // The desktop wrapper can exit after handing off to a separate Blizzard process.
                String[] desktopCommand = ProcessHelper.splitCommand("wine explorer /desktop=nogui," + xServer.screenInfo
                        + " " + getWineStartCommand());
                guestProgramLauncherComponent.setGuestProgram(new String[]{"wineserver", "-w"}, rootFS.getRootDir(), null);
                guestProgramLauncherComponent.setPreparation(command -> {
                    network.awaitBattleStartupDns();
                    battleDesktopExit = command.run(desktopCommand);
                    if (!installer || battleDesktopExit != 0) {
                        stage("Blizzard’s " + (installer ? "setup" : "launch") + " desktop exited with status "
                                + battleDesktopExit + ". Waiting for the private Wine session to finish.");
                    }
                }, Integer.MAX_VALUE);
                stage(installer ? "Starting Blizzard setup and waiting for its update agent."
                        : "Following the Battle.net client after its launch desktop exits.");
            } else if (EaSetup.matches(getIntent())) {
                EaSetup.configure(guestProgramLauncherComponent, new File(getIntent().getStringExtra("exec_path")), container,
                        this::setupStage);
            } else if (epicStorefront != null) {
                if (epicStorefront.repairServiceRun != null) {
                    epicStorefront.confirmRepairAvailable(this);
                    stage("Running Epic’s update installer in the foreground after service installer exit 777006.");
                } else {
                    stage("Starting the installed Epic launcher with " + epicStorefront.rendererName());
                    if (epicStorefront.skipSelfUpdate) stage("Requesting that Epic skip its self-update for this launch.");
                    guestProgramLauncherComponent.setPreparation(command -> epicStorefront.prepareUpdateService(command, this::stage));
                }
                stage("Android memory before Epic started: " + EpicLaunch.availableMemory(this));
                if (!enableWineDebug) envVars.put("WINEDEBUG", "-all,err+module,err+seh,err+wgl,err+opengl,warn+d3d,warn+dxgi,warn+d3d11,err+vulkan");
                guestProgramLauncherComponent.setGuestProgram(epicStorefront.wineArguments(),
                        epicStorefront.workingDirectory, line -> epicStorefront.observeWineOutput(line, this::stage));
            } else {
                if (EaDisplaySession.isInstalledLauncher(getIntent())) {
                    File client = new File(getIntent().getStringExtra("exec_path"));
                    guestProgramLauncherComponent.setPreparation(command ->
                            EaSetup.prepareService(command, container, client, this::stage), 60);
                }
                String desktopName = shortcut != null || getIntent().hasExtra("exec_path") ? "nogui" : "shell";
                String guestExecutable = "wine explorer /desktop="+desktopName+","+xServer.screenInfo+" "+getWineStartCommand();
                guestProgramLauncherComponent.setGuestExecutable(guestExecutable);
            }

            envVars.putAll(container.getEnvVars());
            if (shortcut != null) envVars.putAll(shortcut.getExtra("envVars"));
            if (!envVars.has("WINEESYNC")) envVars.put("WINEESYNC", "1");

            guestProgramLauncherComponent.setBox64Preset(shortcut != null ? shortcut.getExtra("box64Preset", container.getBox64Preset()) : container.getBox64Preset());
        }

        if (epicStorefront != null)
            epicStorefront.configureGraphicsEnvironment(envVars, rootFS.getTmpDir());

        environment = new XEnvironment(this, rootFS);
        environment.addComponent(new SysVSharedMemoryComponent(xServer, UnixSocketConfig.create(rootPath, UnixSocketConfig.SYSVSHM_SERVER_PATH)));
        environment.addComponent(new XServerComponent(xServer, UnixSocketConfig.create(rootPath, UnixSocketConfig.XSERVER_PATH)));
        environment.addComponent(network);

        if (audioDriver.equals(AudioDrivers.ALSA)) {
            envVars.put("ANDROID_ALSA_SERVER", rootPath+UnixSocketConfig.ALSA_SERVER_PATH);
            envVars.put("ANDROID_ASERVER_USE_SHM", ALSAClient.USE_SHARED_MEMORY ? "true" : "false");

            ALSAClient.Options options = ALSAClient.Options.fromKeyValueSet(audioDriverConfig);
            environment.addComponent(new ALSAServerComponent(UnixSocketConfig.create(rootPath, UnixSocketConfig.ALSA_SERVER_PATH), options));
        }
        else if (audioDriver.equals(AudioDrivers.PULSEAUDIO)) {
            PulseAudioComponent pulseAudioComponent = new PulseAudioComponent(UnixSocketConfig.create(rootPath, UnixSocketConfig.PULSE_SERVER_PATH));
            envVars.put("PULSE_SERVER", rootPath+UnixSocketConfig.PULSE_SERVER_PATH);

            if (!audioDriverConfig.isEmpty()) {
                envVars.put("PULSE_LATENCY_MSEC", audioDriverConfig.getInt("latencyMillis", AudioDriverConfigDialog.DEFAULT_LATENCY_MILLIS));
                pulseAudioComponent.setVolume(audioDriverConfig.getFloat("volume", AudioDriverConfigDialog.DEFAULT_VOLUME));
                pulseAudioComponent.setPerformanceMode(audioDriverConfig.getInt("performanceMode", AudioDriverConfigDialog.DEFAULT_PERFORMANCE_MODE));
            }
            else envVars.put("PULSE_LATENCY_MSEC", AudioDriverConfigDialog.DEFAULT_LATENCY_MILLIS);
            environment.addComponent(pulseAudioComponent);
        }

        if (graphicsDriver[0].equals(GraphicsDrivers.VORTEK)) {
            VortekRendererComponent.Options options = VortekRendererComponent.Options.fromKeyValueSet(graphicsDriverConfig[0]);
            options.reportEpicStartup = epicStorefront != null;
            VortekRendererComponent vortekRendererComponent = new VortekRendererComponent(xServer, UnixSocketConfig.create(rootPath, UnixSocketConfig.VORTEK_SERVER_PATH), options);
            environment.addComponent(vortekRendererComponent);
        }
        if (graphicsDriver[1].equals(GraphicsDrivers.VIRGL)) {
            environment.addComponent(new VirGLRendererComponent(xServer, UnixSocketConfig.create(rootPath, UnixSocketConfig.VIRGL_SERVER_PATH)));
        }

        String key = getIntent().getStringExtra("nth_game_id");
        if (key != null) guestProgramLauncherComponent.setReportCallback(line -> com.winlator.games.LastRun.record(this, key, line));
        if (GameWinetricks.ID.equals(key) || WindowsRuntimes.isSetup(key)) {
            guestProgramLauncherComponent.setOutputObserver(message -> {
                LastRun.record(this, key, message);
                runOnUiThread(() -> {
                    if (setupProgress != null && !isFinishing() && !isDestroyed()) setupProgress.setMessage(message);
                });
            });
        } else guestProgramLauncherComponent.setOutputObserver(eaDisplay);
        guestProgramLauncherComponent.setEnvVars(envVars);
        guestProgramLauncherComponent.setTerminationCallback(runtimeStatus -> {
            int status = runtimeStatus != 0 ? runtimeStatus : battleDesktopExit;
            if (battleSetup != null) {
                checkBattleSetup(status);
                return;
            }
            if (WindowsRuntimes.isSetup(key)) {
                boolean battle = WindowsRuntimes.BATTLE_ID.equals(key);
                boolean completed = status == 0;
                String result = battle ? "Windows runtimes installed on the Battle.net drive." : "Windows runtimes installed on the Nth Games drive.";
                if (completed && battle) {
                    try { BattleRuntime.completeWindowsSetup(this, container); }
                    catch (java.io.IOException e) { completed = false; LastRun.record(this, key, e.getMessage()); }
                }
                if (completed) {
                    if (!battle) getSharedPreferences("games", MODE_PRIVATE).edit().remove(WindowsRuntimes.PENDING).commit();
                    LastRun.record(this, key, result);
                    LastRun.clearPending(this, key);
                } else LastRun.failAfterWindow(this, key, battle ? "Battle.net drive setup stopped. Choose Battle on the shelf to retry."
                        : "Windows setup stopped. Choose Finish Windows setup on the shelf to retry.");
                final boolean success = completed;
                runOnUiThread(() -> {
                    if (!isFinishing() && !isDestroyed()) { if (success) exit(); else finish(); }
                });
                return;
            }
            if (EaSetup.matches(getIntent())) {
                boolean installed = status == 0 && EaSetup.installed(container);
                String result = installed ? "EA setup finished. Open EA Launcher from the shelf."
                        : "EA setup did not finish (Wine status " + status + "). Open EA → Last run for installer details.";
                if (installed) { LastRun.record(this, key, result); LastRun.clearPending(this, key); }
                else LastRun.failAfterWindow(this, key, result);
                runOnUiThread(() -> {
                    if (!isFinishing() && !isDestroyed()) {
                        android.widget.Toast.makeText(this, result, android.widget.Toast.LENGTH_LONG).show();
                        if (installed) exit(); else finish();
                    }
                });
                return;
            }
            if (GameWinetricks.ID.equals(key)) {
                String result;
                if (status == 0) result = "Winetricks completed Visual C++ setup.";
                else if (status == 20) result = "A newer Visual C++ runtime is already registered. Game Desk kept it installed. Open Winetricks → Last run for the version.";
                else if (status == 159) result = "Android stopped a Winetricks process (bad system call, status 159). See Winetricks → Last run for the last step.";
                else result = "Winetricks exited with status " + status + ". Open Winetricks → Last run for details.";
                LastRun.record(this, key, result);
                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed()) return;
                    android.widget.Toast.makeText(this, result, android.widget.Toast.LENGTH_LONG).show();
                    if (status == 0) exit(); else finish();
                });
                return;
            }
            if (eaDisplay != null && !eaDisplay.wineExited(status, xServer)) return;
            if (epicStorefront != null && epicStorefront.repairServiceRun != null) {
                if (epicUpdate.isCancelled()) return;
                boolean applied = epicStorefront.updateLogs.installationSucceeded();
                epicStorefront.recordUpdateResult(this::stage);
                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed() || epicUpdate.isCancelled()) return;
                    if (applied) {
                        epicStorefront.markRepaired(this);
                        stage("Epic confirmed that its foreground update installer finished successfully.");
                        android.widget.Toast.makeText(this, "Epic applied its update. Open Epic again.", android.widget.Toast.LENGTH_LONG).show();
                    } else {
                        LastRun.failAfterWindow(this, key, "Epic’s foreground update installer exited with status " + status
                                + " without a confirmed success.\n" + epicStorefront.startupDetails());
                    }
                    finish();
                });
                return;
            }
            boolean handoff = false;
            EpicUpdateSession.Result updateResult = null;
            if (epicStorefront != null) {
                String memorySamples = epicStorefront.finishMemorySampling();
                stage("Epic’s first process exited with status " + status + ".");
                if (status == 137 && !memorySamples.isEmpty()) stage(memorySamples);
                try {
                    handoff = epicUpdate.awaitRestart(5_000, () -> epicStorefront.replacementStarted()
                            || epicStorefront.restartRequests() > 0);
                    if (epicUpdate.isCancelled()) return;
                    int completedRestarts = 0;
                    while (handoff) {
                        if (completedRestarts == 2) {
                            stage("Epic requested a third update restart during this run.");
                            runOnUiThread(() -> {
                                if (!isFinishing() && !isDestroyed() && !epicUpdate.isCancelled())
                                    android.widget.Toast.makeText(this, "Epic is repeating its update. Exit and open Epic → Last run for the installer result.", android.widget.Toast.LENGTH_LONG).show();
                            });
                        }
                        stage("Epic requested an update restart. Waiting for its replacement window.");
                        showEpicRestartWait(true);
                        updateResult = epicUpdate.awaitReplacement(60_000, epicStorefront::updateLogActivity,
                                () -> {
                                    showEpicRestartWait(false);
                                    stage("Epic’s replacement launcher window opened.");
                                });
                        if (updateResult == EpicUpdateSession.Result.CANCELLED) return;
                        if (updateResult == EpicUpdateSession.Result.NO_WINDOW) break;
                        completedRestarts++;
                        if (epicStorefront.restartRequests() <= completedRestarts) break;
                    }
                    // The Wine process can exit while the Epic sign-in window is still mapped.
                    showEpicRestartWait(false);
                    epicUpdate.awaitWindowsClosed();
                    if (epicUpdate.isCancelled()) return;
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    return;
                }
            }
            final boolean missingUpdateWindow = updateResult == EpicUpdateSession.Result.NO_WINDOW;
            final boolean updateClosed = handoff && !missingUpdateWindow;
            final boolean deviceFailedAfterUpdate = updateClosed && epicStorefront.latestDeviceFailed();
            String memory = epicStorefront != null && status == 137
                    ? "\nAndroid memory after Epic exited: " + EpicLaunch.availableMemory(this) : "";
            if (epicStorefront != null) epicStorefront.recordUpdateResult(this::stage);
            String details = epicStorefront == null ? "" : "\n" + epicStorefront.startupDetails();
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed() || epicUpdate.isCancelled()) return;
                if (missingUpdateWindow) {
                    LastRun.failAfterWindow(this, key, "Epic requested a restart. No replacement window appeared, and its launcher and updater logs were idle for 60 seconds." + details + memory);
                    finish();
                } else if (deviceFailedAfterUpdate) {
                    LastRun.failAfterWindow(this, key, "Epic’s replacement window closed. Its launcher log reported a graphics-device failure." + details + memory);
                    finish();
                } else if (LastRun.isPending(this, key) && (eaDisplay == null || !eaDisplay.sawLauncherWindow() || status != 0)) {
                    String result = epicStorefront == null ? "Windows runtime exited with status " + status
                            : "Epic closed before showing its launcher window (exit status " + status + ")." + details;
                    LastRun.fail(this, key, result + memory);
                    finish();
                } else if (epicStorefront != null && status != 0 && !updateClosed) {
                    String windowReport = "Epic exited after mapping its launcher window (exit status " + status + ").";
                    if (!epicUpdate.hasContentUpdate()) windowReport += "\nNo window-content update was observed after mapping.";
                    LastRun.failAfterWindow(this, key, windowReport + details + memory);
                    finish();
                } else {
                    String result = updateClosed ? "Epic’s replacement launcher closed its display connection."
                            : "Windows runtime exited with status " + status;
                    LastRun.record(this, key, result + details + memory);
                    exit();
                }
            });
        });
        environment.addComponent(guestProgramLauncherComponent);

        if (isGenerateWineprefix()) {
            wineInfo = getIntent().getParcelableExtra("wine_info");
            if (wineInfo != null) WineInstaller.generateWineprefix(wineInfo, environment);
        }
        if (overrideEnvVars != null) {
            envVars.putAll(overrideEnvVars);
            overrideEnvVars = null;
        }
        if (BattleClient.isInstalledLaunch(getIntent()) && BattleRuntime.isPrivateDrive(container)) {
            BattleRuntime.configure(this, container, rootFS, envVars);
            if (BattleClient.usesMesa(getIntent())) {
                EaDisplaySession.configureMesaEnvironment(envVars);
                envVars.put("QTWEBENGINE_CHROMIUM_FLAGS", BattleMesa.CHROMIUM_FLAGS);
                stage("Mesa sign-in requested. Watching for the driver in Battle.net and its browser.");
            } else if (BattleClient.usesSoftwareSignIn(getIntent())) {
                envVars.put("QT_QUICK_BACKEND", "software");
                stage("Requested software drawing for Battle.net’s sign-in window and browser. Disabled browser WebGL and the SwiftShader fallback.");
            }
            stage("Opening Battle.net sign-in on its private Windows drive…");
        }
        if (UbisoftClient.isInstalledLaunch(getIntent())) {
            envVars.put("BOX64_RCFILE", UbisoftClient.cpuProfile(this).getAbsolutePath());
            stage("Using Ubisoft Connect’s Box64 settings for this session…");
        }
        if (eaMesaReady) EaDisplaySession.configureMesaEnvironment(envVars);
        com.winlator.games.LastRun.record(this, getIntent().getStringExtra("nth_game_id"), "Starting Wine and Box64");
        environment.startEnvironmentComponents();
        if (isFinishing() || isDestroyed()) return;
        winHandler.start();
        envVars.clear();
        graphicsDriver = null;
        dxwrapperConfig = null;
        graphicsDriverConfig = null;
        audioDriver = null;
        audioDriverConfig = null;
        wincomponents = null;
        if (BattleClient.usesMesa(getIntent()) && BattleRuntime.isPrivateDrive(container) && !startup.isShutdown()) {
            BattleMesa.monitor(startup, new File(container.getRootDir(), ".wine/drive_c"), this::stage);
        }
        if (battleSetup != null && !startup.isShutdown()) {
            startup.scheduleWithFixedDelay(() -> checkBattleSetup(null), 1, 2, TimeUnit.SECONDS);
        }
        if (epicStorefront != null && !startup.isShutdown()) {
            startup.scheduleWithFixedDelay(() -> {
                if (!epicUpdate.isCancelled()) {
                    if (epicStorefront.repairServiceRun == null) epicStorefront.sampleMemory(this);
                    epicStorefront.recordUpdateResult(this::stage);
                }
            }, 2, 3, TimeUnit.SECONDS);
        }

    }

    private void checkBattleSetup(Integer exitStatus) {
        if (battleSetupClosed) return;
        boolean ready = battleSetup.poll(container, this::stage, exitStatus != null);
        if (!ready && exitStatus == null) return;
        runOnUiThread(() -> {
            if (battleSetupClosed || isFinishing() || isDestroyed()) return;
            battleSetupClosed = true;
            String key = getIntent().getStringExtra("nth_game_id");
            if (ready) {
                stage("Blizzard finished installing. Opening Battle.net on its private sign-in runtime.");
                if (getSharedPreferences("games", MODE_PRIVATE).edit().putInt(BattleRuntime.CONTINUE_SETUP, container.id).commit()) {
                    android.widget.Toast.makeText(this, "Installation complete. Opening Battle.net…", android.widget.Toast.LENGTH_LONG).show();
                    exit();
                    return;
                }
                LastRun.failAfterWindow(this, key, "Battle.net is installed. Choose Battle → Open Battle.net to sign in.");
            } else {
                LastRun.failAfterWindow(this, key, "The Windows setup session ended (status " + exitStatus
                        + ") before Blizzard confirmed that the client was ready. Open Battle → Last run for the installer stage.");
            }
            finish();
        });
    }

    private void setupUI() {
        FrameLayout rootView = findViewById(R.id.FLXServerDisplay);
        xServerView = new XServerView(this, xServer);
        final GLRenderer renderer = xServerView.getRenderer();
        renderer.setCursorVisible(false);
        renderer.setCursorColor(preferences.getInt("cursor_color", 0xffffff));
        renderer.setCursorScale(preferences.getFloat("cursor_scale", 1.0f));
        renderer.setForceWindowsFullscreen(shortcut != null && shortcut.getExtra("forceFullscreen", "0").equals("1"));

        xServer.setRenderer(renderer);
        rootView.addView(xServerView);

        globalCursorSpeed = preferences.getFloat("cursor_speed", 1.0f);
        capturePointerOnExternalMouse = preferences.getBoolean("capture_pointer_on_external_mouse", true);
        touchpadView = new TouchpadView(this, xServer, capturePointerOnExternalMouse);
        touchpadView.setSensitivity(globalCursorSpeed);
        touchpadView.setMoveCursorToTouchpoint(preferences.getBoolean("move_cursor_to_touchpoint", false));
        touchpadView.setFourFingersTapCallback(() -> {
            if (!drawerLayout.isDrawerOpen(GravityCompat.START)) drawerLayout.openDrawer(GravityCompat.START);
        });
        rootView.addView(touchpadView);

        inputControlsView = new InputControlsView(this);
        inputControlsView.setOverlayOpacity(preferences.getFloat("overlay_opacity", InputControlsView.DEFAULT_OVERLAY_OPACITY));
        inputControlsView.setTouchpadView(touchpadView);
        if (capturePointerOnExternalMouse) {
            inputControlsView.setOnCapturedPointerListener((view, event) ->
                touchpadView.isEnabled() && touchpadView.onCapturedPointer(view, event));
        }
        inputControlsView.setXServer(xServer);
        inputControlsView.setVisibility(View.GONE);
        rootView.addView(inputControlsView);

        if (container != null && container.getHUDMode() != FrameRating.Mode.DISABLED.ordinal()) {
            frameRating = new FrameRating(this);
            frameRating.setMode(FrameRating.Mode.values()[container.getHUDMode()]);
            frameRating.setVisibility(View.GONE);
            rootView.addView(frameRating);
        }

        if (shortcut != null) {
            String controlsProfile = shortcut.getExtra("controlsProfile");
            if (!controlsProfile.isEmpty()) {
                ControlsProfile profile = inputControlsManager.getProfile(Integer.parseInt(controlsProfile));
                if (profile != null) showInputControls(profile);
            }
        }

        if (getIntent().hasExtra("nth_profile")) {
            int id = getIntent().getIntExtra("nth_profile", 0);
            if (id > 0) {
                ControlsProfile profile = inputControlsManager.getProfile(id);
                if (profile != null) showInputControls(profile);
            }
        }
        if (MainActivity.DEBUG_MODE) rootView.addView(AppUtils.createDebugMsgTextView(this));
        AppUtils.observeSoftKeyboardVisibility(drawerLayout, renderer::setScreenOffsetYRelativeToCursor);
    }

    private void showInputControlsDialog() {
        final ContentDialog dialog = new ContentDialog(this, R.layout.input_controls_dialog);
        dialog.setTitle(R.string.input_controls);
        dialog.setIcon(R.drawable.icon_input_controls);

        final Spinner sProfile = dialog.findViewById(R.id.SProfile);
        Runnable loadProfileSpinner = () -> {
            ArrayList<ControlsProfile> profiles = inputControlsManager.getProfiles(true);
            ArrayList<String> profileItems = new ArrayList<>();
            int selectedPosition = 0;
            profileItems.add("-- "+getString(R.string.disabled)+" --");
            for (int i = 0; i < profiles.size(); i++) {
                ControlsProfile profile = profiles.get(i);
                if (profile == inputControlsView.getProfile()) selectedPosition = i + 1;
                profileItems.add(profile.getName());
            }

            sProfile.setAdapter(new ArrayAdapter<>(this, android.R.layout.simple_spinner_dropdown_item, profileItems));
            sProfile.setSelection(selectedPosition);
        };
        loadProfileSpinner.run();

        final CheckBox cbRelativeMouseMovement = dialog.findViewById(R.id.CBRelativeMouseMovement);
        cbRelativeMouseMovement.setChecked(xServer.isRelativeMouseMovement());

        final CheckBox cbShowTouchscreenControls = dialog.findViewById(R.id.CBShowTouchscreenControls);
        cbShowTouchscreenControls.setChecked(inputControlsView.isShowTouchscreenControls());

        dialog.findViewById(R.id.BTSettings).setOnClickListener((v) -> {
            int position = sProfile.getSelectedItemPosition();
            Intent intent = new Intent(this, MainActivity.class);
            intent.putExtra("edit_input_controls", true);
            intent.putExtra("selected_profile_id", position > 0 ? inputControlsManager.getProfiles().get(position - 1).id : 0);
            editInputControlsCallback = () -> {
                hideInputControls();
                inputControlsManager.loadProfiles(true);
                loadProfileSpinner.run();
            };
            startActivityForResult(intent, MainActivity.EDIT_INPUT_CONTROLS_REQUEST_CODE);
        });

        dialog.setOnConfirmCallback(() -> {
            xServer.setRelativeMouseMovement(cbRelativeMouseMovement.isChecked());
            inputControlsView.setShowTouchscreenControls(cbShowTouchscreenControls.isChecked());
            int position = sProfile.getSelectedItemPosition();
            if (position > 0) {
                showInputControls(inputControlsManager.getProfiles().get(position - 1));
            }
            else hideInputControls();
        });

        dialog.show();
    }

    private void showInputControls(ControlsProfile profile) {
        inputControlsView.setVisibility(View.VISIBLE);
        inputControlsView.requestFocus();
        inputControlsView.setProfile(profile);

        touchpadView.setSensitivity(profile.getCursorSpeed() * globalCursorSpeed);
        touchpadView.setPointerButtonRightEnabled(false);

        touchpadView.setEnabled(!profile.isDisableMouseInput());
        updateCursorVisibility();

        inputControlsView.invalidate();
    }

    private void hideInputControls() {
        inputControlsView.setShowTouchscreenControls(true);
        inputControlsView.setVisibility(View.GONE);
        inputControlsView.setProfile(null);

        touchpadView.setSensitivity(globalCursorSpeed);
        touchpadView.setPointerButtonLeftEnabled(true);
        touchpadView.setPointerButtonRightEnabled(true);

        touchpadView.setEnabled(true);
        updateCursorVisibility();

        inputControlsView.invalidate();
    }

    private void updateCursorVisibility() {
        ControlsProfile profile = inputControlsView.getProfile();
        xServerView.getRenderer().setCursorVisible(profile == null || profile.isCursorVisible());
    }

    private void extractGraphicsDriverFiles() {
        envVars.put("vblank_mode", "0");

        String cacheId = "";
        if (graphicsDriver[0].equals(GraphicsDrivers.TURNIP)) {
            cacheId += graphicsDriver[0]+"-"+graphicsDriverConfig[0].get("version", DefaultVersion.TURNIP);
        }
        else cacheId += graphicsDriver[0]+"-"+DefaultVersion.valueOf(graphicsDriver[0]);
        cacheId += "-"+graphicsDriver[1]+"-"+DefaultVersion.valueOf(graphicsDriver[1]);

        String currentGraphicsDriver = preferences.getString("current_graphics_driver", "");
        boolean changed = !cacheId.equals(currentGraphicsDriver);
        File rootDir = rootFS.getRootDir();
        File libDir = rootFS.getLibDir();

        if (changed) {
            // A partial switch must be retried, even if the next launch wants the old driver.
            preferences.edit().remove("current_graphics_driver").commit();
            FileUtils.delete(new File(libDir, "libvulkan_freedreno.so"));
            FileUtils.delete(new File(libDir, "libvulkan_vortek.so"));
            FileUtils.delete(new File(libDir, "libGL.so.1.7.0"));

            File vulkanICDDir = new File(rootDir, "/usr/share/vulkan/icd.d");
            FileUtils.delete(vulkanICDDir);
            vulkanICDDir.mkdirs();
        }

        if (graphicsDriver[0].equals(GraphicsDrivers.TURNIP)) {
            TurnipConfigDialog.setEnvVars(this, graphicsDriverConfig[0], envVars);

            if (changed) {
                String version = graphicsDriverConfig[0].get("version", DefaultVersion.TURNIP);
                if (!GeneralComponents.extractFile(GeneralComponents.Type.TURNIP, this, version, DefaultVersion.TURNIP, null))
                    throw new IllegalStateException("Could not install the Turnip graphics driver.");
            }
        }
        else if (graphicsDriver[0].equals(GraphicsDrivers.VORTEK) && (changed || MainActivity.DEBUG_MODE)) {
            installGraphicsDriver(GraphicsDrivers.VORTEK, rootDir);
        }

        switch (graphicsDriver[1]) {
            case GraphicsDrivers.ZINK:
                envVars.put("GALLIUM_DRIVER", "zink");
                envVars.put("ZINK_CONTEXT_THREADED", "1");
                if (graphicsDriver[0].equals(GraphicsDrivers.VORTEK)) envVars.put("MESA_GL_VERSION_OVERRIDE", "3.3");

                if (changed) installGraphicsDriver(GraphicsDrivers.ZINK, rootDir);
                break;
            case GraphicsDrivers.VIRGL:
                envVars.put("GALLIUM_DRIVER", "virpipe");
                envVars.put("VIRGL_NO_READBACK", "true");
                envVars.put("VIRGL_SERVER_PATH", rootDir+UnixSocketConfig.VIRGL_SERVER_PATH);
                VirGLConfigDialog.setEnvVars(graphicsDriverConfig[1], envVars);

                if (changed) installGraphicsDriver(GraphicsDrivers.VIRGL, rootDir);
                break;
            case GraphicsDrivers.GLADIO:
                envVars.put("GLADIO_NO_ERROR", "1");

                if (changed || MainActivity.DEBUG_MODE) installGraphicsDriver(GraphicsDrivers.GLADIO, rootDir);
                break;
        }
        if (changed) preferences.edit().putString("current_graphics_driver", cacheId).apply();
    }

    private void installGraphicsDriver(String driver, File rootDir) {
        String archive = "graphics_driver/" + driver + "-" + DefaultVersion.valueOf(driver) + ".tzst";
        if (!TarCompressorUtils.extract(TarCompressorUtils.Type.ZSTD, this, archive, rootDir))
            throw new IllegalStateException("Could not install the " + driver + " graphics driver.");
    }

    private void showTouchpadHelpDialog() {
        ContentDialog dialog = new ContentDialog(this, R.layout.touchpad_help_dialog);
        dialog.setTitle(R.string.touchpad_help);
        dialog.setIcon(R.drawable.icon_help);
        dialog.findViewById(R.id.BTCancel).setVisibility(View.GONE);
        dialog.show();
    }

    @Override
    public boolean dispatchGenericMotionEvent(MotionEvent event) {
        if (touchpadView == null) return super.dispatchGenericMotionEvent(event);
        return !winHandler.onGenericMotionEvent(event) && !touchpadView.onExternalMouseEvent(event) && super.dispatchGenericMotionEvent(event);
    }

    @Override
    public boolean dispatchKeyEvent(KeyEvent event) {
        if (inputControlsView == null || xServer == null) return super.dispatchKeyEvent(event);
        return (!inputControlsView.onKeyEvent(event) && !winHandler.onKeyEvent(event) && xServer.keyboard.onKeyEvent(event)) ||
               (!ExternalController.isGameController(event.getDevice()) && super.dispatchKeyEvent(event));
    }

    public InputControlsView getInputControlsView() {
        return inputControlsView;
    }

    private boolean extractDXWrapperFiles() {
        String cacheId = "";
        String defaultDxvk = "";
        if (dxwrapper.equals(DXWrappers.DXVK)) {
            defaultDxvk = EpicLaunch.usesDxvk(getIntent()) ? DefaultVersion.MINOR_DXVK : DefaultVersion.DXVK(graphicsDriver[0]);
            DXVKConfigDialog.setEnvVars(this, dxwrapperConfig[0], envVars);
            cacheId += dxwrapper+"-"+dxwrapperConfig[0].get("version", defaultDxvk);
        }
        else if (dxwrapper.equals(DXWrappers.WINED3D)) {
            WineD3DConfigDialog.setEnvVars(dxwrapperConfig[0], envVars);
            cacheId += dxwrapper+"-"+dxwrapperConfig[0].get("version", DefaultVersion.WINED3D);
        }

        String ddrawWrapper = dxwrapperConfig[0].get("ddrawWrapper", DXWrappers.WINED3D);
        cacheId += "-"+DXWrappers.VKD3D+"-"+dxwrapperConfig[1].get("version", DefaultVersion.VKD3D)+"-"+ddrawWrapper;
        boolean changed = !cacheId.equals(container.getExtra("dxwrapper"));
        VKD3DConfigDialog.setEnvVars(dxwrapperConfig[1], envVars);

        if (ddrawWrapper.equals(DXWrappers.CNC_DDRAW)) envVars.put("CNC_DDRAW_CONFIG_FILE", "C:\\ProgramData\\cnc-ddraw\\ddraw.ini");

        if (!changed) return false;
        container.putExtra("dxwrapper", null);
        container.saveData();

        File rootDir = rootFS.getRootDir();
        File windowsDir = new File(rootDir, RootFS.WINEPREFIX+"/drive_c/windows");

        if (dxwrapper.equals(DXWrappers.WINED3D)) {
            String version = dxwrapperConfig[0].get("version", DefaultVersion.WINED3D);
            if (version.equals(WineInfo.MAIN_WINE_VERSION)) {
                final String[] dlls = {"d3d8.dll", "d3d9.dll", "d3d10.dll", "d3d10_1.dll", "d3d10core.dll", "d3d11.dll", "d3d12.dll", "d3d12core.dll", "dxgi.dll", "ddraw.dll", "wined3d.dll"};
                restoreBuiltinDllFiles(dlls);
            }
            else GeneralComponents.extractFile(GeneralComponents.Type.WINED3D, this, version, DefaultVersion.WINED3D);
        }
        else if (dxwrapper.equals(DXWrappers.DXVK)) {
            final boolean[] hasD3D8DllFile = {false};
            final boolean[] hasD3D10DllFile = {false};

            boolean installed = GeneralComponents.extractFile(GeneralComponents.Type.DXVK, this, dxwrapperConfig[0].get("version"), defaultDxvk, (destination, size) -> {
                String name = destination.getName();
                if (name.equals("d3d10.dll")) {
                    hasD3D10DllFile[0] = true;
                }
                else if (name.equals("d3d8.dll")) {
                    hasD3D8DllFile[0] = true;
                }
                return destination;
            });

            if (!installed) throw new IllegalStateException("Could not install the selected DXVK libraries.");

            if (!hasD3D8DllFile[0]) {
                TarCompressorUtils.extract(TarCompressorUtils.Type.ZSTD, this, "dxwrapper/d8vk-"+DefaultVersion.D8VK+".tzst", windowsDir);
            }
            if (!hasD3D10DllFile[0]) restoreBuiltinDllFiles("d3d10.dll", "d3d10_1.dll");
        }

        GeneralComponents.extractFile(GeneralComponents.Type.VKD3D, this, dxwrapperConfig[1].get("version"), DefaultVersion.VKD3D);

        File containerSysWoW64Dir = new File(rootDir, RootFS.WINEPREFIX+"/drive_c/windows/syswow64");
        FileUtils.delete(new File(containerSysWoW64Dir, "ddraw_.dll"));

        switch (ddrawWrapper) {
            case DXWrappers.CNC_DDRAW:
                final String assetDir = "dxwrapper/cnc-ddraw-"+DefaultVersion.CNC_DDRAW;
                File configFile = new File(rootDir, RootFS.WINEPREFIX+"/drive_c/ProgramData/cnc-ddraw/ddraw.ini");
                if (!configFile.isFile()) FileUtils.copy(this, assetDir+"/ddraw.ini", configFile);
                File shadersDir = new File(rootDir, RootFS.WINEPREFIX+"/drive_c/ProgramData/cnc-ddraw/Shaders");
                FileUtils.delete(shadersDir);
                FileUtils.copy(this, assetDir+"/Shaders", shadersDir);
                TarCompressorUtils.extract(TarCompressorUtils.Type.ZSTD, this, assetDir+"/ddraw.tzst", windowsDir);
                break;
            case DXWrappers.D7VK:
                restoreBuiltinDllFiles("ddraw.dll");
                (new File(containerSysWoW64Dir, "ddraw.dll")).renameTo(new File(containerSysWoW64Dir, "ddraw_.dll"));
                TarCompressorUtils.extract(TarCompressorUtils.Type.ZSTD, this, "dxwrapper/d7vk-"+DefaultVersion.D7VK+".tzst", windowsDir);
                break;
            default:
                restoreBuiltinDllFiles("ddraw.dll");
                break;
        }
        container.putExtra("dxwrapper", cacheId);
        return true;
    }

    private void extractWinComponentFiles() {
        File rootDir = rootFS.getRootDir();
        File windowsDir = new File(rootDir, RootFS.WINEPREFIX+"/drive_c/windows");
        File systemRegFile = new File(rootDir, RootFS.WINEPREFIX+"/system.reg");

        try {
            JSONObject wincomponentsJSONObject = new JSONObject(FileUtils.readString(this, "wincomponents/wincomponents.json"));
            Iterator<String[]> oldWinComponentsIter = new KeyValueSet(container.getExtra("wincomponents", Container.FALLBACK_WINCOMPONENTS)).iterator();
            ArrayList<String> builtinDlls = new ArrayList<>();

            for (String[] wincomponent : new KeyValueSet(wincomponents)) {
                if (wincomponent[1].equals(oldWinComponentsIter.next()[1])) continue;
                String identifier = wincomponent[0];
                boolean useNative = wincomponent[1].equals("1");

                if (useNative) {
                    TarCompressorUtils.extract(TarCompressorUtils.Type.ZSTD, this, "wincomponents/"+identifier+".tzst", windowsDir);
                }
                else {
                    JSONObject wincomponentJSONObject = wincomponentsJSONObject.getJSONObject(identifier);
                    if (wincomponentJSONObject.getBoolean("restoreBuiltinDlls")) {
                        JSONArray dlnames = wincomponentJSONObject.getJSONArray("dlnames");
                        for (int i = 0; i < dlnames.length(); i++) {
                            String dlname = dlnames.getString(i);
                            builtinDlls.add(!dlname.endsWith(".exe") ? dlname+".dll" : dlname);
                        }
                    }
                    else {
                        TarCompressorUtils.extract(TarCompressorUtils.Type.ZSTD, this, "wincomponents/"+identifier+".tzst", windowsDir, (destination, size) -> {
                            String name = destination.getName();
                            if (name.endsWith(".dll") || name.endsWith(".manifest") || name.endsWith("_deadbeef")) FileUtils.delete(destination);
                            return null;
                        });
                    }
                }

                WineUtils.setWinComponentRegistryKeys(systemRegFile, identifier, useNative);
            }

            if (!builtinDlls.isEmpty()) restoreBuiltinDllFiles(builtinDlls.toArray(new String[0]));
            WineUtils.overrideWinComponentDlls(this, container, wincomponents);
        }
        catch (JSONException e) {}
    }

    private void restoreBuiltinDllFiles(final String... dlls) {
        File rootDir = rootFS.getRootDir();
        File wineDir = new File(rootDir, rootFS.getWinePath());
        File wineSystem32Dir = new File(wineDir, "/lib/wine/x86_64-windows");
        File wineSysWoW64Dir = new File(wineDir, "/lib/wine/i386-windows");
        File containerSystem32Dir = new File(rootDir, RootFS.WINEPREFIX+"/drive_c/windows/system32");
        File containerSysWoW64Dir = new File(rootDir, RootFS.WINEPREFIX+"/drive_c/windows/syswow64");;

        for (String dll : dlls) {
            FileUtils.copy(new File(wineSysWoW64Dir, dll), new File(containerSysWoW64Dir, dll));
            FileUtils.copy(new File(wineSystem32Dir, dll), new File(containerSystem32Dir, dll));
        }
    }

    private boolean isGenerateWineprefix() {
        return getIntent().getBooleanExtra("generate_wineprefix", false);
    }

    private String getWineStartCommand() {
        String cmdArgs = "";
        String execPath = null;
        String execArgs = "";

        if (shortcut != null) {
            execArgs = shortcut.getExtra("execArgs");
            execArgs = !execArgs.isEmpty() ? " "+execArgs : "";

            if (shortcut.isLinkPath()) {
                cmdArgs = "\""+shortcut.path+"\""+execArgs;
            }
            else execPath = shortcut.path;
        }
        else {
            Intent intent = getIntent();
            if (intent.hasExtra("exec_path")) {
                execPath = WineUtils.unixToDOSPath(intent.getStringExtra("exec_path"), container);

                // The standard Battle action must give Blizzard's launcher control of client selection.
                if (BattleRuntime.isPrivateDrive(container)
                        && (BattleClient.usesMesa(intent) || BattleClient.usesSoftwareSignIn(intent))) {
                    File client = new File(new File(intent.getStringExtra("exec_path")).getParentFile(), "Battle.net.exe");
                    execPath = WineUtils.unixToDOSPath(client.getAbsolutePath(), container);
                    if (BattleClient.usesMesa(intent)) execArgs = " --from-launcher " + BattleMesa.CHROMIUM_FLAGS;
                    else execArgs = BattleRuntime.SOFTWARE_BROWSER_ARGS;
                }
                else if (getIntent().getBooleanExtra("nth_installer", false)) {
                    execArgs = " /i \"" + execPath + "\"";
                    execPath = "C:\\windows\\system32\\msiexec.exe";
                }
                else if (com.winlator.games.GameImport.validEpicUri(intent.getStringExtra("nth_epic_uri"))) {
                    String renderer = intent.getBooleanExtra(EpicLaunch.OPENGL, false) ? " -opengl" : "";
                    execArgs = renderer + " \"" + intent.getStringExtra("nth_epic_uri") + "\"";
                }
                else if (execPath.toLowerCase(java.util.Locale.ROOT).endsWith(".lnk")) {
                    cmdArgs = "\""+execPath+"\"";
                    execPath = null;
                }
            }
        }

        if (execPath != null) {
            if (BattleRuntime.isPrivateDrive(container) && BattleClient.isInstalledLaunch(getIntent())) {
                stage("Wine launch target · " + execPath);
            }
            String execDir = FileUtils.getDirname(execPath);
            String filename = FileUtils.getName(execPath);
            int dotIndex, spaceIndex;
            if ((dotIndex = filename.lastIndexOf(".")) != -1 && (spaceIndex = filename.indexOf(" ", dotIndex)) != -1) {
                execArgs = filename.substring(spaceIndex+1)+execArgs;
                filename = filename.substring(0, spaceIndex);
            }
            cmdArgs = "/dir "+StringUtils.escapeDOSPath(execDir)+" \""+filename+"\""+execArgs;
        }

        if (cmdArgs.isEmpty()) cmdArgs = "/dir C:\\windows \"wfm.exe\"";

        if (overrideEnvVars != null && overrideEnvVars.has("EXTRA_EXEC_ARGS")) {
            cmdArgs += " "+overrideEnvVars.get("EXTRA_EXEC_ARGS");
            overrideEnvVars.remove("EXTRA_EXEC_ARGS");
        }
        return "C:\\windows\\winhandler.exe "+cmdArgs;
    }

    public XServer getXServer() {
        return xServer;
    }

    public WinHandler getWinHandler() {
        return winHandler;
    }

    public XServerView getXServerView() {
        return xServerView;
    }

    public Container getContainer() {
        return container;
    }

    public RootFS getRootFs() {
        return rootFS;
    }

    public EnvVars getOverrideEnvVars() {
        if (overrideEnvVars == null) overrideEnvVars = new EnvVars();
        return overrideEnvVars;
    }

    public String getDXWrapper() {
        return dxwrapper;
    }

    public void setDXWrapper(String dxwrapper) {
        this.dxwrapper = dxwrapper;
    }

    public ScreenInfo getScreenInfo() {
        return screenInfo;
    }

    public void setScreenInfo(ScreenInfo screenInfo) {
        this.screenInfo = screenInfo;
    }

    private ScreenInfo resolveScreenInfo(String value) {
        if (!value.equals("native")) return new ScreenInfo(value);

        int width = AppUtils.getScreenWidth();
        int height = AppUtils.getScreenHeight();
        return new ScreenInfo(width - (width % 2), height - (height % 2));
    }

    public String getWinComponents() {
        return wincomponents;
    }

    public void setWinComponents(String wincomponents) {
        this.wincomponents = wincomponents;
    }

    public DebugDialog getDebugDialog() {
        return debugDialog;
    }

    public String getScreenEffectProfile() {
        return screenEffectProfile;
    }

    public void setScreenEffectProfile(String screenEffectProfile) {
        this.screenEffectProfile = screenEffectProfile;
    }

    private void changeWineAudioDriver() {
        if (!audioDriver.equals(container.getExtra("audioDriver"))) {
            File rootDir = rootFS.getRootDir();
            File userRegFile = new File(rootDir, RootFS.WINEPREFIX+"/user.reg");
            try (WineRegistryEditor registryEditor = new WineRegistryEditor(userRegFile)) {
                if (audioDriver.equals(AudioDrivers.ALSA)) {
                    registryEditor.setStringValue("Software\\Wine\\Drivers", "Audio", "alsa");
                }
                else if (audioDriver.equals(AudioDrivers.PULSEAUDIO)) {
                    registryEditor.setStringValue("Software\\Wine\\Drivers", "Audio", "pulse");
                }
            }
            container.putExtra("audioDriver", audioDriver);
            container.saveData();
        }
    }

    private void applyGeneralPatches(Container container) {
        File rootDir = rootFS.getRootDir();
        stage("Installing Wine system patches");
        FileUtils.delete(new File(rootDir, "/opt/apps"));
        if (!TarCompressorUtils.extract(TarCompressorUtils.Type.ZSTD, this, "rootfs_patches.tzst", rootDir))
            throw new IllegalStateException("Could not install Wine system patches.");
        File audioDir = new File(getFilesDir(), "pulseaudio");
        if (!audioDir.isDirectory() && !audioDir.mkdirs()) throw new IllegalStateException("Could not create the audio directory.");
        if (!TarCompressorUtils.extract(TarCompressorUtils.Type.ZSTD, this, "pulseaudio.tzst", audioDir))
            throw new IllegalStateException("Could not install the audio system files.");
        stage("Applying Wine registry settings");
        WineUtils.applySystemTweaks(this, wineInfo);
        container.putExtra("dxwrapper", null);
        container.putExtra("desktopTheme", null);
        SettingsFragment.resetPreferenceVersions(this);
    }

    public void changeFrameRatingVisibility(Window window, boolean visible) {
        if (frameRating == null) return;
        if (visible) {
            if (window.id == frameRatingWindowId) return;
            Window child = window.getChildAt(0);
            boolean viewable = window.attributes.isMapped() && window.getWidth() >= ScreenInfo.MIN_WIDTH && window.getHeight() >= ScreenInfo.MIN_HEIGHT;
            Window frameRatingWindow = null;
            if (viewable && (window.isSurface() || (child != null && child.isSurface()))) {
                frameRatingWindow = window.isSurface() ? window : child;
            }
            else if (window.isSurface() && !window.isApplicationWindow()) {
                Window parent = window.getParent();
                if (parent != null && parent.isApplicationWindow() && !parent.isSurface()) frameRatingWindow = window;
            }

            if (frameRatingWindow != null) {
                if (frameRating.getMode() == FrameRating.Mode.FULL) {
                    Property gpuInfo = frameRatingWindow.getProperty(Atom._NET_WM_GPU_INFO);
                    frameRating.setGPUInfo(gpuInfo != null ? new String(gpuInfo.data.array()) : "N/A");
                }
                frameRatingWindowId = frameRatingWindow.id;
                frameRating.reset();
            }
        }
        else if (window.id == frameRatingWindowId) {
            frameRatingWindowId = -1;
            runOnUiThread(() -> frameRating.setVisibility(View.GONE));
        }
    }

    public boolean verifyUserRegistry() {
        File userRegFile = new File(rootFS.getRootDir(), RootFS.WINEPREFIX+"/user.reg");
        String lastModified = String.valueOf(userRegFile.lastModified());

        if (!lastModified.equals(container.getExtra("userRegLastModified"))) {
            try (WineRegistryEditor registryEditor = new WineRegistryEditor(userRegFile)) {
                registryEditor.removeKey("Software\\Wow6432Node\\Wine", true);
            }

            container.putExtra("userRegLastModified", lastModified);
            return true;
        }
        else return false;
    }
}
