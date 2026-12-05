package com.winlator.games;

import android.app.Activity;
import android.content.*;
import android.text.format.Formatter;
import android.content.res.ColorStateList;
import android.graphics.Typeface;
import android.graphics.drawable.RippleDrawable;
import com.winlator.core.AppUtils;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;

import android.view.*;
import android.widget.*;

import androidx.appcompat.app.AlertDialog;
import androidx.fragment.app.Fragment;
import androidx.core.graphics.ColorUtils;

import com.winlator.ControlsEditorActivity;
import com.winlator.MainActivity;
import com.winlator.R;
import com.winlator.XServerDisplayActivity;
import com.winlator.container.Container;
import com.winlator.container.GraphicsDrivers;
import com.winlator.container.ContainerManager;
import com.winlator.inputcontrols.ControlsProfile;
import com.winlator.inputcontrols.ControllerSkinDialog;
import com.winlator.inputcontrols.InputControlsManager;
import com.winlator.xenvironment.RootFS;
import com.winlator.xenvironment.RootFSInstaller;

import org.json.JSONObject;
import java.io.*;
import java.util.*;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public final class GameLibraryFragment extends Fragment {
    private static final String EPIC_SKIP_UPDATE_LABEL = "Open Epic with software rendering (skip update once)";
    private static final int PICK_GAME = 91;
    private static final int PICK_GOG = 92;
    private static final int SAVE_EXPORT=93, SAVE_RESTORE=94;
    private static final ExecutorService IO = Executors.newSingleThreadExecutor();
    private LinearLayout page;
    private String progress;
    private TextView progressText;
    private ProgressBar progressBar;
    private final Map<String,List<String>> gogMatches = new HashMap<>();
    private final android.os.Handler main = new android.os.Handler(android.os.Looper.getMainLooper());
    private int discoveryGeneration;
    private String saveGameId, saveFolder;
    private boolean savesInImport;
    private boolean firstSetupAttempted;

    @Override public View onCreateView(LayoutInflater inflater, ViewGroup parent, Bundle state) {
        if (state!=null) { saveGameId=state.getString("saveGameId"); saveFolder=state.getString("saveFolder"); savesInImport=state.getBoolean("savesInImport"); }
        View root = inflater.inflate(R.layout.game_library, parent, false);
        page = root.findViewById(R.id.library_entries);
        return root;
    }

    @Override public void onSaveInstanceState(Bundle state) {
        super.onSaveInstanceState(state);
        state.putString("saveGameId",saveGameId); state.putString("saveFolder",saveFolder); state.putBoolean("savesInImport",savesInImport);
    }

    @Override public void onResume() {
        super.onResume();
        render();
        refreshGogLinks();
        startFirstSetupIfNeeded();
        Context app = requireContext().getApplicationContext();
        if (LastRun.hasFailure(app)) IO.execute(() -> {
            String failure = LastRun.takeFailure(app);
            if (failure == null) return;
            new android.os.Handler(android.os.Looper.getMainLooper()).post(() -> {
                if (isResumed() && visible()) showReport("Windows session report", failure);
            });
        });
    }
    @Override public void onDestroyView() { super.onDestroyView(); page = null; progressBar=null; progressText=null; discoveryGeneration++; }

    private SharedPreferences prefs() { return requireContext().getSharedPreferences("games", Context.MODE_PRIVATE); }
    private static File shelf(Context c) { return new File(c.getFilesDir(),"game-library"); }
    private int dp(int n) { return Math.round(n*getResources().getDisplayMetrics().density); }
    private boolean visible() { return isAdded() && page!=null; }

    private int color(int attr) { return AppUtils.getThemeColor(requireContext(), attr); }

    private TextView label(LinearLayout parent, String value, int size, boolean heading) {
        TextView text = new TextView(requireContext());
        text.setText(value);
        text.setTextSize(size);
        text.setTextColor(color(heading ? R.attr.colorPrimaryText : R.attr.colorSecondaryText));
        if (heading) text.setTypeface(getResources().getFont(R.font.barlow_condensed_bold));
        text.setPadding(0, 0, 0, dp(8));
        parent.addView(text);
        return text;
    }

    private LinearLayout actions(LinearLayout parent) {
        LinearLayout row = new LinearLayout(requireContext());
        boolean stack = getResources().getConfiguration().fontScale >= 1.3f
                || getResources().getConfiguration().screenWidthDp < 330;
        row.setOrientation(stack ? LinearLayout.VERTICAL : LinearLayout.HORIZONTAL);
        parent.addView(row, new LinearLayout.LayoutParams(-1, -2));
        return row;
    }

    private Button action(LinearLayout parent, String title, boolean primary, Runnable run) {
        Button button = new Button(requireContext());
        button.setText(title);
        button.setAllCaps(false);
        button.setTextSize(16);
        button.setTypeface(getResources().getFont(R.font.barlow_condensed_bold));
        button.setLetterSpacing(.035f);
        button.setMinWidth(0);
        button.setMinimumWidth(0);
        button.setMinHeight(dp(48));
        button.setMinimumHeight(dp(48));
        button.setPadding(dp(10), dp(6), dp(10), dp(6));
        button.setStateListAnimator(null);
        int accent = color(androidx.appcompat.R.attr.colorAccent);
        int surface = color(R.attr.colorSecondarySurface);
        button.setTextColor(primary ? android.graphics.Color.WHITE : color(R.attr.colorPrimaryText));
        GradientDrawable shape = new GradientDrawable();
        shape.setColor(primary ? 0xff11655e : surface);
        shape.setStroke(dp(1), primary ? accent : color(R.attr.colorSecondaryVariant));
        float corner = dp(10);
        shape.setCornerRadii(new float[]{corner,corner,dp(2),dp(2),corner,corner,dp(2),dp(2)});
        button.setBackgroundTintList(null);
        button.setBackground(new RippleDrawable(ColorStateList.valueOf(0x447d97b9), shape, null));
        button.setEnabled(progress == null);
        button.setAlpha(progress == null ? 1f : .6f);
        button.setOnClickListener(v -> run.run());
        boolean horizontal = parent.getOrientation() == LinearLayout.HORIZONTAL;
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(horizontal ? 0 : -1, -2, horizontal ? 1f : 0f);
        if (parent.getChildCount() > 0) {
            if (horizontal) lp.setMarginStart(dp(10)); else lp.topMargin = dp(8);
        }
        parent.addView(button, lp);
        return button;
    }

    private TextView sceneMessage(String message) {
        TextView text = label(page, message, 15, false);
        text.setTextColor(android.graphics.Color.WHITE);
        text.setBackgroundColor(0xd5182131);
        text.setPadding(dp(12), dp(8), dp(12), dp(8));
        return text;
    }

    private void render() {
        if (!visible()) return;
        ((MainActivity)requireActivity()).getSupportActionBar().setTitle("Nth Game Desk");
        page.removeAllViews();
        List<GameImport> games=GameImport.list(shelf(requireContext()));
        TextView count = requireView().findViewById(R.id.library_game_count);
        count.setText(getResources().getQuantityString(R.plurals.imported_game_count, games.size(), games.size()));
        if (prefs().getInt(WindowsRuntimes.PENDING, -1) > 0 && progress == null) {
            action(actions(page), "Finish Windows setup", true, () -> withContainer(this::startFirstSetup));
        }
        LinearLayout shortcuts = actions(page);
        action(shortcuts,"Import game",true,() -> pickGame(PICK_GAME));
        Button windows = action(shortcuts, "Windows 11", false, () -> startActivity(new Intent(requireContext(),
                com.winlator.games.win11.Windows11Activity.class)));
        windows.setEnabled(true);
        windows.setAlpha(1f);
        LinearLayout stores = storefrontRow();
        action(stores,"Steam",false,() -> withContainer(this::showSteam));
        action(stores,"GOG",false,this::showGog);
        action(stores,"Epic",false,() -> withContainer(this::showEpic));
        if (stores.getOrientation() == LinearLayout.HORIZONTAL
                && getResources().getConfiguration().screenWidthDp < 500 * getResources().getConfiguration().fontScale) {
            stores = storefrontRow();
        }
        addEaButton(stores);
        action(stores,"Battle",false,() -> withContainer(this::showBattle));
        action(stores,"Ubisoft",false,() -> withContainer(this::showUbisoft));
        progressBar=null; progressText=null;
        if (progress!=null) {
            ProgressBar bar = new ProgressBar(requireContext(),null,android.R.attr.progressBarStyleHorizontal);
            bar.setIndeterminate(true);
            page.addView(bar);
            progressBar=bar; progressText=sceneMessage(progress);
        }
        for (GameImport game:games) card(game);
    }

    private void card(GameImport game) {
        LinearLayout card=new LinearLayout(requireContext());
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(14), dp(10), dp(14), dp(10));
        GradientDrawable border=new GradientDrawable();
        int surface = color(R.attr.colorSecondarySurface);
        int opacity = ColorUtils.calculateLuminance(surface) > 0.5 ? 224 : 180;
        border.setColor(ColorUtils.setAlphaComponent(surface, opacity));
        border.setCornerRadius(dp(12));
        border.setStroke(dp(1),color(R.attr.colorSecondaryVariant));
        card.setBackground(border);
        LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-1,-2);
        lp.topMargin=dp(10);
        page.addView(card,lp);
        label(card,game.title,24,true).setPadding(0, 0, 0, dp(2));
        String target=chosen(game);
        boolean installer=game.gogOffline || isMsi(target);
        Container container=gameContainer();
        File installed=installedProgram(game,container);
        boolean chooseInstalled = installed==null && needsGogTarget(game);
        String detail = game.epicUri!=null ? "Epic Games Store" : installed!=null ? installed.getName() : chooseInstalled ? "Select the installed game on drive C:."
                : target==null ? game.programs.size()+" Windows programs" : new File(target).getName();
        TextView filename = label(card,detail,14,false);
        filename.setTypeface(Typeface.MONOSPACE);
        filename.setPadding(0, 0, 0, dp(8));
        LinearLayout buttons=actions(card);
        List<String> matches=gogMatches.get(game.folder.getName());
        String pickLabel=matches!=null && !matches.isEmpty()?"Choose shortcut":"Choose game EXE";
        String primary = installed!=null ? "Play" : chooseInstalled ? pickLabel
                : installer ? "Install" : target==null ? "Choose program" : "Play";
        action(buttons,primary,true,() -> play(game));
        Button more=action(buttons,"Options",false,() -> options(game));
        more.setContentDescription("Options for "+game.title);
    }

    void play(GameImport game) {
        Container container = gameContainer();
        try {
            if (container!=null) SaveFiles.recoverInterrupted(driveC(container));
            SaveFiles.recoverInterrupted(new File(game.folder,"data"));
        }
        catch (IOException e) { tell(e.getMessage()); return; }
        File installed = installedProgram(game, container);
        String target = chosen(game);
        if (game.epicUri!=null) { withContainer(c -> playEpic(game,c)); return; }
        if (installed != null) launch(game, container, installed, false);
        else if (needsGogTarget(game)) withContainer(c -> chooseGogLaunch(game,c));
        else if (target == null) chooseTarget(game);
        else openTarget(game, target);
    }

    private void refreshGogLinks() {
        int generation = ++discoveryGeneration;
        gogMatches.clear();
        Container c=gameContainer();
        if (c==null) return;
        try { SaveFiles.recoverInterrupted(driveC(c)); } catch (IOException e) { tell(e.getMessage()); return; }
        List<GameImport> games=GameImport.list(shelf(requireContext()));
        games.removeIf(g -> !needsGogTarget(g) || installedProgram(g,c)!=null);
        if (games.isEmpty()) return;
        IO.execute(() -> {
            Map<String,List<String>> found=new HashMap<>();
            for (GameImport game:games) found.put(game.folder.getName(),GogLinks.candidates(driveC(c),RootFS.USER,game.title));
            main.post(() -> {
                if (!visible() || generation!=discoveryGeneration) return;
                gogMatches.putAll(found);
                for (GameImport game:games) {
                    List<String> paths=found.get(game.folder.getName());
                    if (paths.size()==1 && GogLinks.clearMatch(paths.get(0),game.title) && game.folder.isDirectory() && installedProgram(game,c)==null)
                        prefs().edit().putString(key(game,"installed"),paths.get(0)).apply();
                }
                render();
            });
        });
    }

    private void chooseGogLaunch(GameImport game,Container c) {
        List<String> cached=gogMatches.get(game.folder.getName());
        List<String> matches=cached!=null ? cached : GogLinks.candidates(driveC(c),RootFS.USER,game.title);
        if (matches.isEmpty()) { chooseInstalled(game,c); return; }
        if (matches.size()==1 && GogLinks.clearMatch(matches.get(0),game.title)) { selectLink(game,c,matches.get(0)); return; }
        String[] names=new String[matches.size()];
        for (int i=0;i<names.length;i++) names[i]=matches.get(i).replaceFirst("(?i)\\.lnk$","");
        new AlertDialog.Builder(requireContext()).setTitle("Choose the game shortcut").setItems(names,(d,i)->selectLink(game,c,matches.get(i)))
                .setNeutralButton("Browse for EXE",(d,i)->chooseInstalled(game,c)).setNegativeButton("Cancel",null).show();
    }

    private void selectLink(GameImport game,Container c,String path) {
        prefs().edit().putString(key(game,"installed"),path).apply();
        File target=installedProgram(game,c);
        render();
        if (target!=null) launch(game,c,target,false); else chooseInstalled(game,c);
    }

    private void showEpic(Container c) {
        File client=EpicClient.installed(driveC(c));
        List<String> choices=new ArrayList<>();
        boolean openGl = EpicLaunch.prefersOpenGl(requireContext(), c.id, true);
        choices.add(client==null?"Install Epic launcher":"Open Epic launcher");
        if (client!=null) {
            if (EpicSoftwareRenderer.supports(client)) {
                choices.add("Open Epic with software rendering");
                choices.add(EPIC_SKIP_UPDATE_LABEL);
            }
            choices.add(openGl ? "Open Epic with Direct3D" : "Open Epic with OpenGL");
            if (!GraphicsDrivers.GLADIO.equals(
                    GraphicsDrivers.parseIdentifiers(c.getGraphicsDriver())[1]))
                choices.add("Open Epic with Gladio");
            choices.add("Open Epic with Gladio + DXVK");
            choices.add("Open Epic with WineD3D Vulkan");
            choices.add("Open Epic with Direct3D over Vulkan");
            choices.add("Open Epic with Direct3D (DXVK)");
            if (EpicLaunch.pendingRepair(requireContext(), driveC(c)) != null) choices.add("Finish pending Epic update");
            choices.add("Add installed game to shelf");
        }
        String last=LastRun.read(requireContext(),EpicClient.ID);
        if (!last.isEmpty()) choices.add("Last run");
        String previousWindow = LastRun.previousEpicWindowReport(requireContext());
        if (!previousWindow.isEmpty()) choices.add("Last run that opened a window");
        new AlertDialog.Builder(requireContext()).setTitle("Epic Games Store · experimental")
                .setItems(choices.toArray(new String[0]),(d,i)->{
                    switch(choices.get(i)) {
                        case "Install Epic launcher": installEpic(c); break;
                        case "Open Epic launcher": openEpic(c, client, openGl, null); break;
                        case "Open Epic with software rendering":
                        case EPIC_SKIP_UPDATE_LABEL:
                            boolean skipUpdate = choices.get(i).equals(EPIC_SKIP_UPDATE_LABEL);
                            android.content.res.AssetManager assets = requireContext().getAssets();
                            runFileTask("Preparing Mesa software rendering…", () -> {
                                EpicSoftwareRenderer.prepare(driveC(c), assets);
                                return client;
                            }, prepared -> openEpic(c, prepared, false, EpicLaunch.SOFTWARE, null, skipUpdate));
                            break;
                        case "Open Epic with Direct3D": openEpic(c, client, false, null); break;
                        case "Open Epic with OpenGL": openEpic(c, client, true, null); break;
                        case "Open Epic with Gladio": openEpic(c, client, true, EpicLaunch.GLADIO); break;
                        case "Open Epic with Gladio + DXVK": openEpic(c, client, true, EpicLaunch.DXVK); break;
                        case "Open Epic with Direct3D (DXVK)": openEpic(c, client, false, EpicLaunch.DXVK); break;
                        case "Open Epic with Direct3D over Vulkan": openEpic(c, client, false, EpicLaunch.WINE_VULKAN); break;
                        case "Open Epic with WineD3D Vulkan": openEpic(c, client, true, EpicLaunch.WINE_VULKAN); break;
                        case "Finish pending Epic update":
                            String run = EpicLaunch.pendingRepair(requireContext(), driveC(c));
                            if (run == null) tell("Epic’s update service status changed. Open Epic again.");
                            else openEpic(c, client, true, EpicLaunch.WINE_VULKAN, run, false);
                            break;
                        case "Add installed game to shelf": pickEpicTitle(c); break;
                        case "Last run that opened a window": showReport("Epic run that opened a window",previousWindow); break;
                        default:
                            long[] interval = LastRun.epicLogInterval(requireContext(), last);
                            if (interval == null) {
                                showReport("Epic last run", last);
                            } else {
                                File drive = driveC(c);
                                runFileTask("Reading saved Epic startup logs…", () -> EpicStartupLogs.inspect(
                                        drive, interval[0], interval[1], java.time.ZoneId.systemDefault()),
                                        evidence -> showReport("Epic last run", last + "\n\n" + evidence));
                            }
                    }
                }).setNegativeButton("Close",null).show();
    }

    private void openEpic(Container container, File client, boolean openGl, String graphicsOption) {
        openEpic(container, client, openGl, graphicsOption, null, false);
    }

    private void openEpic(Container container, File client, boolean openGl, String graphicsOption, String repairRun, boolean skipUpdate) {
        Intent intent = launchIntent(EpicClient.ID, container, client, false, 0);
        if (skipUpdate) intent.putExtra(EpicLaunch.SKIP_SELF_UPDATE, true);
        if (repairRun != null) intent.putExtra(EpicLaunch.REPAIR_SERVICE_RUN, repairRun);
        intent.putExtra(EpicLaunch.OPENGL, openGl);
        intent.putExtra(EpicLaunch.SOFTWARE, EpicLaunch.SOFTWARE.equals(graphicsOption));
        intent.putExtra(EpicLaunch.GLADIO, graphicsOption != null && !EpicLaunch.SOFTWARE.equals(graphicsOption));
        intent.putExtra(EpicLaunch.DXVK, EpicLaunch.DXVK.equals(graphicsOption));
        intent.putExtra(EpicLaunch.WINE_VULKAN, EpicLaunch.WINE_VULKAN.equals(graphicsOption));
        XServerDisplayActivity.startOrResume(requireActivity(), intent);
    }

    private void installEpic(Container c) {
        File library=shelf(requireContext());
        runFileTask("Downloading the Windows installer from Epic…",()->EpicClient.download(library),
                f->launch(EpicClient.ID,c,f,true,0));
    }

    private void pickEpicTitle(Container c) {
        File library=shelf(requireContext());
        runFileTask("Looking for installed Epic games…",()->EpicClient.games(driveC(c)),games->{
            if (games.isEmpty()) { tell("Open the Epic launcher, sign in, and finish installing a Windows game on drive C:."); return; }
            String[] names=new String[games.size()];
            for (int i=0;i<names.length;i++) names[i]=games.get(i).name;
            new AlertDialog.Builder(requireContext()).setTitle("Add installed Epic game").setItems(names,(d,i)->{
                EpicClient.Title game=games.get(i);
                runFileTask("Adding "+game.name+"…",()->GameImport.addEpic(library,game.name,game.uri),added->render());
            }).show();
        });
    }

    private void playEpic(GameImport game,Container c) {
        File client=EpicClient.installed(driveC(c));
        if (client==null) { tell("Install the Windows launcher using Epic on the shelf."); return; }
        Intent intent=launchIntent(game.folder.getName(),c,client,false,profile(game));
        intent.putExtra("nth_epic_uri",game.epicUri);
        intent.putExtra(EpicLaunch.OPENGL, EpicLaunch.prefersOpenGl(requireContext(), c.id, false));
        XServerDisplayActivity.startOrResume(requireActivity(), intent);
    }

    private interface FileJob<T> { T run() throws IOException; }
    private <T> void runFileTask(String label,FileJob<T> job,java.util.function.Consumer<T> done) {
        progress=label; render();
        IO.execute(()->{
            try {
                T result=job.run();
                main.post(()->{ progress=null; if (visible()) { render(); done.accept(result); } });
            } catch (IOException | RuntimeException e) {
                main.post(()->{ progress=null; if (visible()) { render(); tell(label+"\n\n"+e.getMessage()); } });
            }
        });
    }

    private LinearLayout storefrontRow() {
        LinearLayout row = actions(page);
        LinearLayout.LayoutParams layout = (LinearLayout.LayoutParams)row.getLayoutParams();
        layout.topMargin = dp(8);
        row.setLayoutParams(layout);
        return row;
    }

    private void showBattle(Container shared) {
        Context app = requireContext().getApplicationContext();
        Container privateDrive = null;
        for (Container candidate : new ContainerManager(app).getContainers()) {
            if (Integer.toString(shared.id).equals(candidate.getExtra(BattleRuntime.DRIVE_OWNER))) {
                privateDrive = candidate;
                break;
            }
        }
        final Container drive = privateDrive;
        runFileTask("Checking for Battle.net…", () -> drive == null ? null : BattleClient.installed(drive), client -> {
            if (!isResumed()) return;
            boolean installing = client == null;
            String message = installing ? "Install Blizzard’s launcher on the Battle.net drive." : "Open Battle.net to sign in.";
            if (drive == null || !BattleRuntime.windowsReady(drive))
                message += " Game Desk will first set up Visual C++, Wine Gecko, and Wine Mono on that drive.";
            if (!BattleRuntime.ready(app))
                message += " The first launch downloads a 65 MiB compatibility package and needs 750 MiB free for that package.";
            AlertDialog.Builder dialog = new AlertDialog.Builder(requireContext()).setTitle("Battle.net")
                    .setMessage(message).setNegativeButton("Cancel", null)
                    .setPositiveButton(installing ? "Install Battle.net" : "Open Battle.net", (d, which) -> {
                        if (drive == null) createBattleDrive(shared);
                        else startBattle(shared, drive);
                    });
            if (!installing && BattleRuntime.windowsReady(drive)) {
                dialog.setMessage(null).setItems(new String[]{"Software sign-in", "Mesa sign-in"}, (d, which) -> {
                            String mode = which == 1 ? BattleClient.MESA_SIGN_IN : BattleClient.SOFTWARE_SIGN_IN;
                            startBattle(shared, drive, mode);
                        });
            }
            String last = LastRun.read(app, BattleClient.ID);
            if (!last.isEmpty()) dialog.setNeutralButton("Last run", (d, which) -> {
                if (drive == null) showReport("Battle.net last run", last);
                else runFileTask("Reading Blizzard’s log…", () -> BattleSignInLogs.shelfReport(app, driveC(drive),
                        BattleSetupSession.previousReport(last, driveC(drive))),
                        report -> showReport("Battle.net last run", report));
            });
            dialog.show();
        });
    }

    private void createBattleDrive(Container shared) {
        if (XServerDisplayActivity.hasActiveSession()) { tell("Close the current Windows session first."); return; }
        try {
            JSONObject data = new JSONObject();
            data.put("name", "Battle.net");
            data.put("screenSize", shared.getScreenSize());
            data.put("drives", "G:" + shelf(requireContext()).getAbsolutePath());
            data.put("graphicsDriver", "vortek,virgl");
            data.put("dxwrapper", "wined3d");
            data.put("extraData", new JSONObject().put(BattleRuntime.DRIVE_OWNER, Integer.toString(shared.id)));
            progress = "Preparing the Battle.net drive…";
            render();
            new ContainerManager(requireContext()).createContainerAsync(data, created -> {
                progress = null;
                if (!visible()) return;
                render();
                if (created == null) tell("Could not create the Battle.net drive. Check available storage and try again.");
                else startBattle(shared, created);
            });
        } catch (org.json.JSONException e) { tell(e.getMessage()); }
    }

    private void startBattle(Container shared, Container drive) {
        startBattle(shared, drive, null);
    }

    private void startBattle(Container shared, Container drive, String mode) {
        if (XServerDisplayActivity.hasActiveSession() && !XServerDisplayActivity.isDisplayingGame(BattleClient.ID)) {
            tell("Close the current Windows session first.");
            return;
        }
        Context app = requireContext().getApplicationContext();
        if (!BattleRuntime.windowsReady(drive)) {
            runFileTask("Preparing Windows runtimes for Battle.net…",
                    () -> WindowsRuntimes.prepare(app, driveC(drive), driveC(shared)), tool -> {
                        if (isResumed()) launch(WindowsRuntimes.BATTLE_ID, drive, tool, false, 0);
                    });
            return;
        }
        runFileTask("Preparing Battle.net…", () -> {
            File client = BattleClient.installed(drive);
            if (client != null) {
                BattleRuntime.prepare(app, drive);
                if (!XServerDisplayActivity.hasActiveSession())
                    BattleSignInLogs.rememberSoftwareRun(app, driveC(drive), LastRun.read(app, BattleClient.ID));
            }
            return client;
        }, client -> {
            if (!isResumed()) return;
            if (client == null) installBattle(drive);
            else openBattleClient(drive, client, mode);
        });
    }

    private void installBattle(Container container) {
        Context app = requireContext().getApplicationContext();
        runFileTask("Preparing Blizzard’s Battle.net installer…", () -> BattleClient.installer(shelf(app), driveC(container)),
                file -> launch(BattleClient.ID, container, file, false, 0));
    }

    private void openBattleClient(Container container, File file, String mode) {
        Intent launch = launchIntent(BattleClient.ID, container, file, false, 0).putExtra(BattleClient.OPEN_CLIENT, true);
        if (mode != null) launch.putExtra(mode, true);
        XServerDisplayActivity.startOrResume(requireActivity(), launch);
    }

    private void showUbisoft(Container container) {
        Context app = requireContext().getApplicationContext();
        runFileTask("Checking for Ubisoft Connect…", () -> UbisoftClient.installed(container), client -> {
            if (!isResumed()) return;
            AlertDialog.Builder dialog = new AlertDialog.Builder(requireContext()).setTitle("Ubisoft Connect")
                    .setNegativeButton("Cancel", null);
            if (client == null) {
                dialog.setMessage("Download Ubisoft’s Windows installer (about 251 MiB) and follow its setup wizard.")
                        .setPositiveButton("Install Ubisoft Connect", (d, which) ->
                                runFileTask("Preparing Ubisoft Connect from Ubisoft…", () -> UbisoftClient.installer(app, shelf(app)), file -> {
                                    if (isResumed()) launch(UbisoftClient.ID, container, file, false, 0);
                                }));
            } else {
                dialog.setMessage("Open the Ubisoft Connect desktop app on the Nth Games drive.")
                        .setPositiveButton("Open Ubisoft Connect", (d, which) -> runFileTask("Preparing Ubisoft Connect…", () -> {
                            UbisoftClient.prepareCpuProfile(app);
                            return client;
                        }, file -> XServerDisplayActivity.startOrResume(requireActivity(),
                                launchIntent(UbisoftClient.ID, container, file, false, 0).putExtra(UbisoftClient.OPEN_CLIENT, true))));
            }
            String last = LastRun.read(app, UbisoftClient.ID);
            if (!last.isEmpty()) dialog.setNeutralButton("Last run", (d, which) -> showReport("Ubisoft Connect last run", last));
            dialog.show();
        });
    }

    private void addEaButton(LinearLayout stores) {
        action(stores, "EA", false, () -> withContainer(this::showEa));
    }

    private void showEa(Container container) {
        Context app = requireContext().getApplicationContext();
        runFileTask("Checking for the EA app…", () -> EaClient.installed(driveC(container)), client -> {
            if (!isResumed()) return;
            AlertDialog.Builder dialog = new AlertDialog.Builder(requireContext())
                    .setTitle("EA app").setNegativeButton("Cancel", null);
            if (client == null) {
                dialog.setMessage("Install EA’s Windows app on your Nth Games drive. Game Desk downloads EA’s installer and any missing Wine components. A fresh setup can use about 450 MB of data.")
                        .setPositiveButton("Install EA app", (d, which) -> installEa(container));
            } else {
                dialog.setMessage("Open the EA app to sign in and access your library.")
                        .setPositiveButton("Open EA Launcher", (d, which) -> launch(EaClient.ID, container, client, false, 0));
            }
            String last = LastRun.read(app, EaClient.ID);
            if (!last.isEmpty()) dialog.setNeutralButton("Last run", (d, which) ->
                    runFileTask("Reading the EA logs…", () -> EaBrowserReport.withSavedLog(last, driveC(container)),
                            evidence -> showReport("EA last run", evidence)));
            dialog.show();
        });
    }

    private void installEa(Container container) {
        File library = shelf(requireContext());
        runFileTask("Preparing EA setup and checking the required downloads…", () -> EaSetup.download(library, driveC(container)), setup -> {
            if (isResumed()) launch(EaClient.ID, container, setup, false, 0);
        });
    }

    private void showSteam(Container container) {
        Context app = requireContext().getApplicationContext();
        progress = "Checking for Steam…";
        render();
        IO.execute(() -> {
            File client = SteamClient.installed(container);
            new android.os.Handler(android.os.Looper.getMainLooper()).post(() -> {
                progress = null;
                if (!visible()) return;
                render();
                if (!isResumed()) return;
                AlertDialog.Builder dialog = new AlertDialog.Builder(requireContext())
                        .setTitle("Steam").setNegativeButton("Cancel", null);
                if (client == null) {
                    dialog.setMessage("Install Valve’s Windows client on your Nth Games drive. Then sign in to Steam to install games from your library.")
                            .setPositiveButton("Install Steam", (d, which) -> installSteam(container));
                } else {
                    dialog.setMessage("Open your Steam library to install or play a game.")
                            .setPositiveButton("Open Steam", (d, which) -> launch(SteamClient.REPORT_ID, container, client, false, 0));
                }
                String last = LastRun.read(app, SteamClient.REPORT_ID);
                if (!last.isEmpty()) dialog.setNeutralButton("Last run", (d, which) -> showReport("Steam last run", last));
                dialog.show();
            });
        });
    }

    private void installSteam(Container container) {
        Context app = requireContext().getApplicationContext();
        progress = "Downloading SteamSetup.exe from Valve…";
        render();
        IO.execute(() -> {
            try {
                File setup = SteamClient.downloadInstaller(shelf(app));
                new android.os.Handler(android.os.Looper.getMainLooper()).post(() -> {
                    progress = null;
                    if (!visible()) return;
                    render();
                    if (isResumed()) launch(SteamClient.REPORT_ID, container, setup, false, 0);
                });
            } catch (IOException | RuntimeException error) {
                new android.os.Handler(android.os.Looper.getMainLooper()).post(() -> {
                    progress = null;
                    if (!visible()) return;
                    render();
                    if (isResumed()) tell("Steam could not be downloaded. Check your internet connection and try again.\n\n" + error.getMessage());
                });
            }
        });
    }

    private void showGog() {
        new AlertDialog.Builder(requireContext()).setTitle("GOG offline installers")
                .setMessage("Download the Windows offline backup installer from your GOG library. Select the setup EXE and every BIN for that game together. A single-file installer only needs its EXE.")
                .setNeutralButton("My GOG library", (d, which) -> {
                    try { startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse("https://www.gog.com/account"))); }
                    catch (ActivityNotFoundException e) { tell("Open gog.com/account in your browser to download your installer."); }
                })
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton("Select files", (d, which) -> pickGame(PICK_GOG)).show();
    }

    private void pickGame(int request) {
        if (request == PICK_GAME) {
            Toast.makeText(requireContext(), "Choose an EXE or MSI. For multiple files, import a ZIP.", Toast.LENGTH_LONG).show();
        }
        Intent pick=new Intent(Intent.ACTION_OPEN_DOCUMENT);
        pick.addCategory(Intent.CATEGORY_OPENABLE);
        pick.setType("*/*");
        if (request == PICK_GOG) pick.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
        startActivityForResult(pick,request);
    }

    @Override public void onActivityResult(int request,int result,Intent data) {
        super.onActivityResult(request,result,data);
        if (request==SAVE_EXPORT || request==SAVE_RESTORE) {
            if (result==Activity.RESULT_OK && data!=null && data.getData()!=null) finishSaveAction(request,data.getData());
            return;
        }
        if ((request!=PICK_GAME && request!=PICK_GOG) || result!=Activity.RESULT_OK || data==null) return;
        Set<Uri> uris = new LinkedHashSet<>();
        if (data.getData()!=null) uris.add(data.getData());
        ClipData clip = data.getClipData();
        if (request==PICK_GOG && clip!=null)
            for (int i=0; i<clip.getItemCount(); i++) uris.add(clip.getItemAt(i).getUri());
        uris.remove(null);
        if (uris.isEmpty()) return;
        Context app=requireContext().getApplicationContext();
        progress="Importing game files…";
        render();
        IO.execute(() -> {
            String message;
            try {
                ContentResolver resolver = app.getContentResolver();
                ImportProgress files=new ImportProgress(resolver,uris,app.getFilesDir(),(name,part,count,bytes,total)->main.post(()->{
                    if (!visible() || progressBar==null || progressText==null) return;
                    String amount=Formatter.formatFileSize(app,bytes);
                    if (total>0) amount+=" of "+Formatter.formatFileSize(app,total);
                    progressText.setText(name+" · Part "+part+" of "+count+" · "+amount+" copied");
                    progressBar.setIndeterminate(total<=0);
                    if (total>0) progressBar.setProgress((int)(100.0*bytes/total));
                }));
                GameImport game;
                if (request==PICK_GOG) {
                    Map<String,GameImport.OpenPart> parts = new LinkedHashMap<>();
                    for (String name:files.names()) parts.put(name,()->files.open(name));
                    game = GameImport.fromGog(shelf(app), parts);
                } else {
                    String name=files.names().iterator().next();
                    try (InputStream in=files.open(name)) {
                        if (in==null) throw new IOException("Cannot open the selected file.");
                        game = GameImport.fromStream(shelf(app),name,in);
                    }
                }
                message=game.title+" is in your library.";
            } catch (IOException | RuntimeException error) {
                message="Import failed. "+(error.getMessage()==null?"Check the file and available storage.":error.getMessage());
            }
            String notice=message;
            new android.os.Handler(android.os.Looper.getMainLooper()).post(() -> {
                progress=null;
                if (visible()) { render(); Toast.makeText(app,notice,Toast.LENGTH_LONG).show(); }
            });
        });
    }

    private boolean needsGogTarget(GameImport game) {
        return game.gogOffline && (prefs().getBoolean(key(game, "setupStarted"), false) || !game.hasInstaller());
    }

    private String key(GameImport g,String name) { return g.folder.getName()+"."+name; }
    private String chosen(GameImport g) {
        String saved=prefs().getString(key(g,"program"),null);
        if (g.programs.contains(saved)) return saved;
        return g.programs.size()==1?g.programs.get(0):null;
    }
    private static boolean isMsi(String name) { return name!=null && name.toLowerCase(Locale.ROOT).endsWith(".msi"); }
    private void chooseTarget(GameImport game) {
        String[] entries=game.programs.toArray(new String[0]);
        new AlertDialog.Builder(requireContext()).setTitle("Choose Windows program").setItems(entries,(d,i)->{
            prefs().edit().putString(key(game,"program"),entries[i]).remove(key(game,"installed")).apply();
            render();
            openTarget(game,entries[i]);
        }).show();
    }
    private void openTarget(GameImport game,String target) {
        try {
            File file=game.program(target);
            if (!file.isFile()) { tell("The imported program is missing."); return; }
            withContainer(container -> {
                boolean started = launch(game,container,file,game.gogOffline || isMsi(target));
                if (started && game.gogOffline) prefs().edit().putBoolean(key(game, "setupStarted"), true).apply();
            });
        } catch (IOException e) { tell(e.getMessage()); }
    }

    private Container gameContainer() {
        ContainerManager manager = new ContainerManager(requireContext());
        Container candidate = manager.getContainerById(prefs().getInt("container", -1));
        if (candidate != null) {
            for (com.winlator.container.Drive drive : candidate.drivesIterator()) {
                if ("G".equalsIgnoreCase(drive.letter) && new File(drive.path).equals(shelf(requireContext())))
                    return candidate;
            }
        }
        return null;
    }
    public void startFirstSetupIfNeeded() {
        if (!isResumed() || !visible() || progress != null
                || !((MainActivity)requireActivity()).gameSystemFilesReady() || XServerDisplayActivity.hasActiveSession()) return;
        Container existing = gameContainer();
        int resumeDrive = prefs().getInt(BattleRuntime.CONTINUE_SETUP, -1);
        if (resumeDrive > 0) {
            prefs().edit().remove(BattleRuntime.CONTINUE_SETUP).commit();
            Container drive = new ContainerManager(requireContext()).getContainerById(resumeDrive);
            if (existing != null && drive != null && Integer.toString(existing.id).equals(drive.getExtra(BattleRuntime.DRIVE_OWNER))
                    && BattleRuntime.windowsReady(drive)) {
                startBattle(existing, drive);
                return;
            }
        }
        if (firstSetupAttempted) return;
        if (existing != null && prefs().getInt(WindowsRuntimes.PENDING, -1) != existing.id) return;
        firstSetupAttempted = true;
        withContainer(this::startFirstSetup);
    }

    private void startFirstSetup(Container container) {
        if (XServerDisplayActivity.hasActiveSession()) { tell("Close the Windows session before finishing setup."); return; }
        Context app = requireContext().getApplicationContext();
        runFileTask("Preparing Windows runtimes. Downloading missing Wine and Microsoft installers…",
                () -> WindowsRuntimes.prepare(app, driveC(container)), tool -> {
                    if (isResumed()) launch(WindowsRuntimes.ID, container, tool, false, 0);
                });
    }

    private interface Ready { void accept(Container container); }
    private void withContainer(Ready next) {
        MainActivity host=(MainActivity)requireActivity();
        if (!RootFS.find(host).isValid()) { RootFSInstaller.installIfNeeded(host); return; }
        Container c=gameContainer();
        if (c!=null) { next.accept(c); return; }
        try {
            JSONObject spec=new JSONObject();
            spec.put("name","Nth Games");
            spec.put("screenSize","1024x768");
            spec.put("drives","G:"+shelf(host).getAbsolutePath());
            spec.put("graphicsDriver","vortek,virgl");
            spec.put("dxwrapper","wined3d");
            progress="Preparing the Windows drive…";
            render();
            SharedPreferences saved=prefs();
            new ContainerManager(host).createContainerAsync(spec,created -> {
                progress=null;
                if (created!=null) saved.edit().putInt("container",created.id).putInt(WindowsRuntimes.PENDING,created.id).apply();
                if (!visible()) return;
                render();
                if (created==null) tell("Could not create the Windows drive. Check available storage and try again.");
                else next.accept(created);
            });
        } catch (org.json.JSONException e) { tell(e.getMessage()); }
    }
    private static File driveC(Container c) { return new File(c.getRootDir(),".wine/drive_c"); }
    private File installedProgram(GameImport g,Container c) {
        if (c==null || (!g.gogOffline && !isMsi(chosen(g)))) return null;
        List<String> paths=new ArrayList<>();
        String selected=prefs().getString(key(g,"installed"),null);
        if (selected!=null) paths.add(selected);
        if ("The Spirit Engine 2".equals(g.title)) for (String parent:new String[]{"Program Files (x86)","Program Files"})
            paths.add(parent+"/The Spirit Engine 2/The Spirit Engine 2.exe");
        for (String path:paths) try {
            File f=GameImport.inside(driveC(c),path);
            if (f.isFile()) return f;
        } catch (IOException ignored) {}
        return null;
    }
    private boolean launch(GameImport g,Container c,File program,boolean installer) {
        return launch(g.folder.getName(), c, program, installer && isMsi(program.getName()), installer ? 0 : profile(g));
    }
    private boolean launch(String gameId, Container c, File program, boolean msi, int controller) {
        return XServerDisplayActivity.startOrResume(requireActivity(),launchIntent(gameId,c,program,msi,controller));
    }
    private Intent launchIntent(String gameId, Container c, File program, boolean msi, int controller) {
        Intent i=new Intent(requireContext(),XServerDisplayActivity.class);
        i.putExtra("container_id",c.id);
        i.putExtra("exec_path",program.getAbsolutePath());
        i.putExtra("nth_game_id",gameId);
        i.putExtra("nth_game",true);
        i.putExtra("nth_installer",msi);
        i.putExtra("nth_profile",controller);
        return i;
    }
    private int profile(GameImport g) {
        int preset=".kkrieger".equals(g.title)?5:"The Spirit Engine 2".equals(g.title)?6:0;
        return prefs().getInt(key(g,"controller"),preset);
    }
    private void options(GameImport game) {
        List<String> choices=new ArrayList<>();
        String pinLabel = getString(R.string.add_to_home_screen);
        choices.add(pinLabel);
        choices.add("Choose controller");
        if (profile(game)>0) {
            choices.add("Controller skin");
            choices.add("Edit controller layout");
        }
        if (game.programs.size()>1) choices.add("Choose Windows program");
        if (game.gogOffline || isMsi(chosen(game))) {
            choices.add("Choose installed EXE");
            File installed=installedProgram(game,gameContainer());
            if ((!game.gogOffline || game.hasInstaller()) && (needsGogTarget(game) || installed!=null)) choices.add("Open installer");
            if (game.gogOffline && installed!=null) try {
                if (game.cacheSize()>0) choices.add("Free up installer space");
            } catch (IOException ignored) { }
        }
        if (gameContainer()!=null) {
            choices.add("Back up saves");
            choices.add("Restore saves");
        }
        String lastRun=LastRun.read(requireContext(),game.folder.getName());
        if (!lastRun.isEmpty()) choices.add("Last run");
        choices.add("Remove game");
        new AlertDialog.Builder(requireContext()).setTitle(game.title).setItems(choices.toArray(new String[0]),(d,i)->{
            if (pinLabel.equals(choices.get(i))) {
                HomeShortcutActivity.pinGame(requireContext(), game);
                return;
            }
            switch (choices.get(i)) {
                case "Free up installer space": confirmRelease(game); break;
                case "Back up saves": selectSaveFolder(game,false); break;
                case "Restore saves": selectSaveFolder(game,true); break;
                case "Last run":
                    showReport("Last run", lastRun);
                    break;
                case "Choose controller": chooseProfile(game); break;
                case "Remove game": confirmRemoval(game); break;
                case "Controller skin":
                    ControlsProfile selected = new InputControlsManager(requireContext()).getProfile(profile(game));
                    if (selected == null) chooseProfile(game);
                    else ControllerSkinDialog.show(requireContext(), selected, () -> {});
                    break;
                case "Edit controller layout":
                    if (new InputControlsManager(requireContext()).getProfile(profile(game))==null) { chooseProfile(game); break; }
                    startActivity(new Intent(requireContext(),ControlsEditorActivity.class).putExtra("profile_id",profile(game))); break;
                case "Choose Windows program": chooseTarget(game); break;
                case "Choose installed EXE": withContainer(c->chooseInstalled(game,c)); break;
                case "Open installer": openTarget(game,chosen(game)); break;
            }
        }).show();
    }
    private void selectSaveFolder(GameImport game,boolean restore) {
        Container c=gameContainer();
        if (c==null) return;
        if (XServerDisplayActivity.isDisplayingGame(game.folder.getName())) { tell("Close the Windows session before copying saves."); return; }
        if (!game.gogOffline && game.epicUri==null && !isMsi(chosen(game))) {
            new AlertDialog.Builder(requireContext()).setTitle("Where does the game save?")
                    .setItems(new String[]{"Imported game folder (G:)","Windows drive (C:)"},(d,i)->{
                        savesInImport=i==0;
                        openSaveFolder(game,c,restore);
                    }).show();
        } else { savesInImport=false; openSaveFolder(game,c,restore); }
    }

    private void openSaveFolder(GameImport game,Container c,boolean restore) {
        File root=savesInImport?new File(game.folder,"data"):driveC(c);
        File chosen=null;
        String saved=prefs().getString(key(game,savesInImport?"importSaveFolder":"saveFolder"),null);
        if (saved!=null) try {
            File f=GameImport.inside(root,saved);
            if (f.isDirectory()) chosen=f;
        } catch (IOException ignored) { }
        if (chosen==null && !savesInImport) chosen=SaveFiles.suggested(root,game.title,installedProgram(game,c));
        browseSaveFolder(game,root,chosen!=null?chosen:root,restore);
    }

    private void browseSaveFolder(GameImport game,File root,File folder,boolean restore) {
        File[] dirs=folder.listFiles(f->f.isDirectory() && !java.nio.file.Files.isSymbolicLink(f.toPath()));
        if (dirs==null) { tell("Cannot open this folder."); return; }
        Arrays.sort(dirs,Comparator.comparing(File::getName,String.CASE_INSENSITIVE_ORDER));
        String[] names=new String[dirs.length+(restore?1:0)];
        for (int i=0;i<dirs.length;i++) names[i]=dirs[i].getName()+"/";
        if (restore) names[dirs.length]="New save folder…";
        String relative=root.toPath().relativize(folder.toPath()).toString();
        AlertDialog.Builder d=new AlertDialog.Builder(requireContext()).setTitle((restore?"Restore saves to":"Back up saves from")+(savesInImport?" G:/…/data/":" C:/")+relative)
                .setItems(names,(dialog,i)->{
                    if (i<dirs.length) browseSaveFolder(game,root,dirs[i],restore);
                    else {
                        EditText name=new EditText(requireContext()); name.setSingleLine(); name.setHint("SAVEGAME");
                        new AlertDialog.Builder(requireContext()).setTitle("New save folder").setView(name).setNegativeButton("Cancel",null)
                                .setPositiveButton("Create",(prompt,which)->{
                                    try {
                                        String part=name.getText().toString().trim();
                                        if (part.contains("/") || part.contains("\\")) throw new IOException("Enter one folder name.");
                                        File child=GameImport.inside(folder,part);
                                        java.nio.file.Files.createDirectory(child.toPath());
                                        browseSaveFolder(game,root,child,true);
                                    } catch (IOException e) { tell(e.getMessage()); }
                                }).show();
                    }
                }).setNegativeButton("Cancel",null);
        if (!relative.isEmpty()) d.setNeutralButton("Up",(dialog,i)->browseSaveFolder(game,root,folder.getParentFile(),restore))
                .setPositiveButton("Use this folder",(dialog,i)->{
                    saveGameId=game.folder.getName(); saveFolder=relative;
                    Intent document=new Intent(restore?Intent.ACTION_OPEN_DOCUMENT:Intent.ACTION_CREATE_DOCUMENT);
                    document.addCategory(Intent.CATEGORY_OPENABLE);
                    document.setType(restore?"*/*":"application/zip");
                    if (!restore) document.putExtra(Intent.EXTRA_TITLE,game.title+" - saves.zip");
                    startActivityForResult(document,restore?SAVE_RESTORE:SAVE_EXPORT);
                });
        d.show();
    }

    private void finishSaveAction(int request,Uri document) {
        Container c=gameContainer();
        if (c==null || saveGameId==null || saveFolder==null) return;
        boolean imported=savesInImport;
        String id=saveGameId, relative=saveFolder;
        File root=imported?new File(new File(shelf(requireContext()),id),"data"):driveC(c);
        String shown=(imported?"G:/…/data/":"C:/")+relative;
        if (XServerDisplayActivity.isDisplayingGame(id)) { tell("Close the Windows session first."); return; }
        Context app=requireContext().getApplicationContext();
        ContentResolver resolver=app.getContentResolver();
        SharedPreferences saved=prefs();
        Runnable perform=()->runFileTask(request==SAVE_EXPORT?"Backing up saves…":"Restoring saves…",()->{
            File dir=GameImport.inside(root,relative);
            if (request==SAVE_EXPORT) {
                File tmp=File.createTempFile("saves-", ".zip", app.getCacheDir());
                try {
                    try (OutputStream archive=new FileOutputStream(tmp)) { SaveFiles.backup(dir,id,archive); }
                    try (OutputStream out=resolver.openOutputStream(document,"wt")) {
                        if (out==null) throw new IOException("Cannot open the destination.");
                        java.nio.file.Files.copy(tmp.toPath(),out);
                    }
                } finally { java.nio.file.Files.deleteIfExists(tmp.toPath()); }
            } else try (InputStream in=resolver.openInputStream(document)) {
                if (in==null) throw new IOException("Cannot read the backup.");
                SaveFiles.restore(root,relative,id,in);
            }
            saved.edit().putString(id+(imported?".importSaveFolder":".saveFolder"),relative).apply();
            return request==SAVE_EXPORT?"Save backup complete.":"Saves restored to "+shown;
        },this::tell);
        if (request==SAVE_EXPORT) perform.run();
        else new AlertDialog.Builder(requireContext()).setTitle("Restore saves?").setMessage("Replace matching saves in "+shown+" with the copies in this backup? Other files in that folder are kept.")
                .setNegativeButton("Cancel",null).setPositiveButton("Restore",(d,i)->perform.run()).show();
    }

    private void confirmRelease(GameImport game) {
        if (XServerDisplayActivity.isDisplayingGame(game.folder.getName())) { tell("Close the Windows game or installer first."); return; }
        try {
            String amount=Formatter.formatFileSize(requireContext(),game.cacheSize());
            new AlertDialog.Builder(requireContext()).setTitle("Free up "+amount+"?")
                    .setMessage("Remove the cached setup files for "+game.title+"? Your installed game, saves and home-screen shortcut stay available. Reimport the same downloads to run setup again.")
                    .setNegativeButton("Cancel",null).setPositiveButton("Free up space",(d,i)->{
                        if (installedProgram(game,gameContainer())==null || XServerDisplayActivity.isDisplayingGame(game.folder.getName())) {
                            tell("Close the session and verify the installed game first."); return;
                        }
                        runFileTask("Clearing installer files…",()->{GameImport.releaseInstaller(game);return game;},g->render());
                    }).show();
        } catch (IOException e) { tell(e.getMessage()); }
    }

    private void confirmRemoval(GameImport game) {
        new AlertDialog.Builder(requireContext()).setTitle("Remove " + game.title + "?")
                .setMessage("This deletes the imported copy, including any saves inside its folder. "
                        + "Your original file and files on the Windows C: drive are kept.")
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton("Remove game", (dialog, which) -> removeGame(game)).show();
    }

    private void removeGame(GameImport game) {
        if (XServerDisplayActivity.isDisplayingGame(game.folder.getName())) {
            tell("Close the running game before removing its files.");
            return;
        }
        Context app = requireContext().getApplicationContext();
        progress = "Removing game…";
        render();
        IO.execute(() -> {
            String notice;
            try {
                GameImport.remove(shelf(app), game);
                notice = game.title + " removed.";
            } catch (IOException error) {
                notice = "Could not finish removing " + game.title + ". " + error.getMessage();
            }
            if (!java.nio.file.Files.exists(game.folder.toPath(), java.nio.file.LinkOption.NOFOLLOW_LINKS)) {
                app.getSharedPreferences("games", Context.MODE_PRIVATE).edit()
                        .remove(key(game, "program")).remove(key(game, "installed")).remove(key(game, "controller")).remove(key(game, "setupStarted")).remove(key(game,"saveFolder")).remove(key(game,"importSaveFolder")).apply();
                LastRun.forget(app, game.folder.getName());
            }
            String message = notice;
            new android.os.Handler(android.os.Looper.getMainLooper()).post(() -> {
                progress = null;
                if (visible()) { render(); Toast.makeText(app, message, Toast.LENGTH_LONG).show(); }
            });
        });
    }

    private void showReport(String title, String report) {
        new AlertDialog.Builder(requireContext()).setTitle(title).setMessage(report)
            .setPositiveButton("Done", null).setNeutralButton("Copy", (dialog, button) -> {
                android.content.ClipboardManager clipboard = requireContext().getSystemService(android.content.ClipboardManager.class);
                clipboard.setPrimaryClip(ClipData.newPlainText("Nth Game Desk", report));
            }).show();
    }
    private void chooseProfile(GameImport game) {
        List<ControlsProfile> profiles=new InputControlsManager(requireContext()).getProfiles(true);
        String[] names=new String[profiles.size()+1];
        names[0]="Touchpad only";
        int active=0;
        for (int i=0;i<profiles.size();i++) {
            names[i+1]=profiles.get(i).getName();
            if (profiles.get(i).id==profile(game)) active=i+1;
        }
        new AlertDialog.Builder(requireContext()).setTitle("Controller").setSingleChoiceItems(names,active,(d,i)->{
            prefs().edit().putInt(key(game,"controller"),i==0?0:profiles.get(i-1).id).apply();
            d.dismiss();
            render();
        }).show();
    }
    private void chooseInstalled(GameImport game, Container container) {
        File root = driveC(container);
        File gog = new File(root, "GOG Games");
        File start = game.gogOffline && gog.isDirectory() && !java.nio.file.Files.isSymbolicLink(gog.toPath()) ? gog : root;
        browseInstalled(game, container, start);
    }

    private void browseInstalled(GameImport g,Container c,File dir) {
        File root=driveC(c);
        File[] files=dir.listFiles(f-> !java.nio.file.Files.isSymbolicLink(f.toPath()) &&
            (f.isDirectory() || f.getName().toLowerCase(Locale.ROOT).endsWith(".exe")));
        if (files==null) { tell("Cannot read this Windows folder."); return; }
        Arrays.sort(files,Comparator.comparing((File f)->!f.isDirectory()).thenComparing(File::getName,String.CASE_INSENSITIVE_ORDER));
        String[] names=new String[files.length];
        for (int i=0;i<files.length;i++) names[i]=files[i].getName()+(files[i].isDirectory()?"/":"");
        AlertDialog.Builder dialog=new AlertDialog.Builder(requireContext()).setTitle("C:/"+root.toPath().relativize(dir.toPath())).setNegativeButton("Cancel",null);
        dialog.setItems(names,(d,index)->{
            File f=files[index];
            if (f.isDirectory()) { browseInstalled(g,c,f); return; }
            try {
                if (!GameImport.recognized(f,f.getName().toLowerCase(Locale.ROOT))) { tell("Choose an x86 or x64 Windows executable."); return; }
                prefs().edit().putString(key(g,"installed"),root.toPath().relativize(f.toPath()).toString()).apply();
                render();
            } catch (IOException e) { tell(e.getMessage()); }
        });
        if (!root.equals(dir)) dialog.setNeutralButton("Up",(d,i)->browseInstalled(g,c,dir.getParentFile()));
        dialog.show();
    }
    private void tell(String text) {
        new AlertDialog.Builder(requireContext()).setMessage(text).setPositiveButton(android.R.string.ok,null).show();
    }
}
