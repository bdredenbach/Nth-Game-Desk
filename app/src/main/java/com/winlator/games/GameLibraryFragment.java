package com.winlator.games;

import android.app.Activity;
import android.content.*;
import android.database.Cursor;
import android.content.res.ColorStateList;
import android.graphics.Typeface;
import android.graphics.drawable.RippleDrawable;
import com.winlator.core.AppUtils;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.provider.OpenableColumns;
import android.view.*;
import android.widget.*;

import androidx.appcompat.app.AlertDialog;
import androidx.fragment.app.Fragment;

import com.winlator.ControlsEditorActivity;
import com.winlator.MainActivity;
import com.winlator.R;
import com.winlator.XServerDisplayActivity;
import com.winlator.container.Container;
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
    private static final int PICK_GAME = 91;
    private static final ExecutorService IO = Executors.newSingleThreadExecutor();
    private LinearLayout page;
    private String progress;

    @Override public View onCreateView(LayoutInflater inflater, ViewGroup parent, Bundle state) {
        ScrollView scroll = new ScrollView(requireContext());
        page = new LinearLayout(requireContext());
        page.setOrientation(LinearLayout.VERTICAL);
        page.setPadding(dp(18),dp(16),dp(18),dp(30));
        scroll.setFillViewport(true);
        scroll.addView(page, new ScrollView.LayoutParams(-1, -2));
        return scroll;
    }

    @Override public void onResume() {
        super.onResume();
        render();
        Context app = requireContext().getApplicationContext();
        if (LastRun.hasFailure(app)) IO.execute(() -> {
            String failure = LastRun.takeFailure(app);
            if (failure == null) return;
            new android.os.Handler(android.os.Looper.getMainLooper()).post(() -> {
                if (isResumed() && visible()) showReport("Windows stopped during startup", failure);
            });
        });
    }
    @Override public void onDestroyView() { super.onDestroyView(); page = null; }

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

    private void libraryHeader(int count) {
        FrameLayout frame = new FrameLayout(requireContext());
        float fontScale = getResources().getConfiguration().fontScale;
        int heroHeight = dp(Math.max(164, Math.round(58 * fontScale + 64)));
        ImageView skyline = artwork(R.drawable.desk_sunset_city);
        skyline.setForeground(requireContext().getDrawable(R.drawable.desk_header_shade));
        frame.addView(skyline, new FrameLayout.LayoutParams(-1, -1));
        LinearLayout words = new LinearLayout(requireContext());
        words.setOrientation(LinearLayout.VERTICAL);
        words.setPadding(dp(18), dp(22), dp(12), dp(22));
        TextView title = label(words, "PC games", 42, true);
        title.setTextColor(0xfff5f7ff);
        title.setPadding(0, 0, 0, 0);
        TextView subtitle = label(words, count == 1 ? "1 imported game" : count + " imported games", 13, false);
        subtitle.setTypeface(Typeface.MONOSPACE);
        subtitle.setTextColor(0xffb2d9de);
        frame.addView(words, new FrameLayout.LayoutParams(-2, -2, Gravity.START | Gravity.BOTTOM));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, heroHeight);
        lp.bottomMargin = dp(14);
        page.addView(frame, lp);
    }

    private ImageView artwork(int drawable) {
        ImageView image = new ImageView(requireContext());
        image.setImageResource(drawable);
        image.setScaleType(ImageView.ScaleType.CENTER_CROP);
        image.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        return image;
    }

    private void render() {
        if (!visible()) return;
        ((MainActivity)requireActivity()).getSupportActionBar().setTitle("Nth Game Desk");
        page.removeAllViews();
        List<GameImport> games=GameImport.list(shelf(requireContext()));
        libraryHeader(games.size());
        LinearLayout shortcuts = actions(page);
        action(shortcuts,"Import game",true,this::pickGame);
        action(shortcuts,"Steam",false,() -> withContainer(this::showSteam));
        if (games.isEmpty()) {
            TextView hint = label(page, "Choose a Windows EXE or MSI. For games with several files, import the ZIP.", 15, false);
            hint.setPadding(dp(2), dp(18), dp(2), dp(6));
        }
        if (progress!=null) {
            ProgressBar bar = new ProgressBar(requireContext(),null,android.R.attr.progressBarStyleHorizontal);
            bar.setIndeterminate(true);
            page.addView(bar);
            label(page,progress,15,false);
        }
        for (GameImport game:games) card(game);

        // Fill unused space on a short shelf and scroll naturally with a longer library.
        page.addView(new android.widget.Space(requireContext()), new LinearLayout.LayoutParams(1, 0, 1f));
        ImageView street = artwork(R.drawable.desk_palm_street);
        street.setAdjustViewBounds(true);
        LinearLayout.LayoutParams footer = new LinearLayout.LayoutParams(-1, -2);
        footer.topMargin = dp(16);
        page.addView(street, footer);
    }

    private void card(GameImport game) {
        LinearLayout card=new LinearLayout(requireContext());
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(16),dp(14),dp(16),dp(14));
        GradientDrawable border=new GradientDrawable();
        border.setColor(color(R.attr.colorSecondarySurface));
        border.setCornerRadius(dp(12));
        border.setStroke(dp(1),color(R.attr.colorSecondaryVariant));
        card.setBackground(border);
        LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-1,-2);
        lp.topMargin=dp(14);
        page.addView(card,lp);
        label(card,game.title,26,true);
        String target=chosen(game);
        boolean installer=isMsi(target);
        Container container=gameContainer();
        File installed=installedProgram(game,container);
        TextView filename = label(card,installed!=null ? installed.getName() : target==null ? game.programs.size()+" Windows programs" : new File(target).getName(),14,false);
        filename.setTypeface(Typeface.MONOSPACE);
        filename.setPadding(0, 0, 0, dp(14));
        LinearLayout buttons=actions(card);
        action(buttons,installed!=null?"Play":installer?"Install":target==null?"Choose program":"Play",true,() -> play(game));
        Button more=action(buttons,"Options",false,() -> options(game));
        more.setContentDescription("Options for "+game.title);
    }

    void play(GameImport game) {
        Container container = gameContainer();
        File installed = installedProgram(game, container);
        String target = chosen(game);
        if (installed != null) launch(game, container, installed, false);
        else if (target == null) chooseTarget(game);
        else openTarget(game, target);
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

    private void pickGame() {
        Intent pick=new Intent(Intent.ACTION_OPEN_DOCUMENT);
        pick.addCategory(Intent.CATEGORY_OPENABLE);
        pick.setType("*/*");
        startActivityForResult(pick,PICK_GAME);
    }

    @Override public void onActivityResult(int request,int result,Intent data) {
        super.onActivityResult(request,result,data);
        if (request!=PICK_GAME || result!=Activity.RESULT_OK || data==null || data.getData()==null) return;
        Uri uri=data.getData();
        Context app=requireContext().getApplicationContext();
        progress="Importing game files…";
        render();
        IO.execute(() -> {
            String message;
            try {
                String name=null;
                try (Cursor c=app.getContentResolver().query(uri,new String[]{OpenableColumns.DISPLAY_NAME},null,null,null)) {
                    if (c!=null && c.moveToFirst()) name=c.getString(0);
                }
                if (name==null) throw new IOException("The selected file has no name.");
                try (InputStream in=app.getContentResolver().openInputStream(uri)) {
                    if (in==null) throw new IOException("Cannot open the selected file.");
                    GameImport game=GameImport.fromStream(shelf(app),name,in);
                    message=game.title+" is in your library.";
                }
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
            withContainer(container -> launch(game,container,file,isMsi(target)));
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
                if (created!=null) saved.edit().putInt("container",created.id).apply();
                if (!visible()) return;
                render();
                if (created==null) tell("Could not create the Windows drive. Check available storage and try again.");
                else next.accept(created);
            });
        } catch (org.json.JSONException e) { tell(e.getMessage()); }
    }
    private static File driveC(Container c) { return new File(c.getRootDir(),".wine/drive_c"); }
    private File installedProgram(GameImport g,Container c) {
        if (c==null || !isMsi(chosen(g))) return null;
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
    private void launch(GameImport g,Container c,File program,boolean installer) {
        launch(g.folder.getName(), c, program, installer, installer ? 0 : profile(g));
    }
    private void launch(String gameId, Container c, File program, boolean installer, int controller) {
        Intent i=new Intent(requireContext(),XServerDisplayActivity.class);
        i.putExtra("container_id",c.id);
        i.putExtra("exec_path",program.getAbsolutePath());
        i.putExtra("nth_game_id",gameId);
        i.putExtra("nth_game",true);
        i.putExtra("nth_installer",installer);
        i.putExtra("nth_profile",controller);
        XServerDisplayActivity.startOrResume(requireActivity(), i);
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
        if (isMsi(chosen(game))) {
            choices.add("Choose installed EXE");
            if (installedProgram(game,gameContainer())!=null) choices.add("Open installer");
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
                case "Choose installed EXE": withContainer(c->browseInstalled(game,c,driveC(c))); break;
                case "Open installer": openTarget(game,chosen(game)); break;
            }
        }).show();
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
                        .remove(key(game, "program")).remove(key(game, "installed")).remove(key(game, "controller")).apply();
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
