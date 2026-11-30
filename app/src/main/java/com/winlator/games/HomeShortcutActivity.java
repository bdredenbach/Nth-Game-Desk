package com.winlator.games;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ShortcutInfo;
import android.content.pm.ShortcutManager;
import android.graphics.drawable.Icon;
import android.net.Uri;
import android.os.Bundle;
import android.widget.Toast;

import androidx.fragment.app.Fragment;
import androidx.fragment.app.FragmentManager;
import com.google.android.material.navigation.NavigationView;
import com.winlator.MainActivity;
import com.winlator.R;
import com.winlator.ShortcutsFragment;
import com.winlator.XServerDisplayActivity;
import com.winlator.container.Container;
import com.winlator.container.ContainerManager;
import com.winlator.container.Shortcut;

import java.io.File;
import java.io.IOException;
import java.util.List;

/** Private launcher entry point. Resolve the current program and controller on every tap. */
public final class HomeShortcutActivity extends MainActivity {
    private boolean systemReady;
    private boolean resumed;
    private boolean handled;

    static void pinGame(Context context, GameImport game) {
        Uri target = new Uri.Builder().scheme("nthgamedesk").authority("game")
                .appendPath(game.folder.getName()).build();
        requestPin(context, target, game.title, Icon.createWithResource(context, R.mipmap.ic_launcher));
    }

    public static void pinDesktop(Context context, Shortcut shortcut) {
        File desktop = new File(shortcut.container.getUserDir(), "Desktop");
        String relative = desktop.toPath().relativize(shortcut.file.toPath()).toString();
        Uri target = new Uri.Builder().scheme("nthgamedesk").authority("desktop")
                .appendPath(Integer.toString(shortcut.container.id)).appendPath(relative).build();
        Icon icon = shortcut.icon == null ? Icon.createWithResource(context, R.mipmap.ic_launcher)
                : Icon.createWithBitmap(shortcut.icon);
        requestPin(context, target, shortcut.name, icon);
    }

    private static void requestPin(Context context, Uri target, String label, Icon icon) {
        ShortcutManager manager = context.getSystemService(ShortcutManager.class);
        if (manager != null && manager.isRequestPinShortcutSupported()) {
            Intent launch = new Intent(Intent.ACTION_VIEW, target, context, HomeShortcutActivity.class);
            launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_MULTIPLE_TASK);
            ShortcutInfo shortcut = new ShortcutInfo.Builder(context, target.toString())
                    .setActivity(new ComponentName(context, MainActivity.class))
                    .setShortLabel(label.isEmpty() ? context.getString(R.string.app_name) : label)
                    .setIntent(launch).setIcon(icon).build();
            if (manager.requestPinShortcut(shortcut, null)) return;
        }
        Toast.makeText(context, R.string.pin_unavailable, Toast.LENGTH_LONG).show();
    }

    @Override protected void onCreate(Bundle state) {
        handled = state != null && state.getBoolean("shortcut_handled");
        super.onCreate(state);
    }

    @Override protected void onSaveInstanceState(Bundle state) {
        state.putBoolean("shortcut_handled", handled);
        super.onSaveInstanceState(state);
    }

    @Override protected void onSystemFilesReady() {
        systemReady = true;
        openWhenReady();
    }

    @Override protected void onResumeFragments() {
        super.onResumeFragments();
        resumed = true;
        openWhenReady();
    }

    @Override protected void onPause() {
        resumed = false;
        super.onPause();
    }

    private void openWhenReady() {
        if (!resumed || !systemReady || handled || isFinishing() || isDestroyed()) return;
        handled = true;
        Uri target = getIntent().getData();
        boolean library = target != null && "game".equals(target.getAuthority());
        List<String> parts = target == null ? java.util.Collections.emptyList() : target.getPathSegments();
        try {
            if (library && parts.size() == 1 && parts.get(0).matches("[0-9a-f]{64}")) {
                File shelf = new File(getFilesDir(), "game-library");
                GameImport game = GameImport.read(GameImport.inside(shelf, parts.get(0)));
                FragmentManager fragments = getSupportFragmentManager();
                fragments.executePendingTransactions();
                Fragment current = fragments.findFragmentById(R.id.FLFragmentContainer);
                if (!(current instanceof GameLibraryFragment)) {
                    NavigationView navigation = findViewById(R.id.NavigationView);
                    navigation.setCheckedItem(R.id.menu_item_games);
                    onNavigationItemSelected(navigation.getMenu().findItem(R.id.menu_item_games));
                    fragments.executePendingTransactions();
                }
                ((GameLibraryFragment)fragments.findFragmentById(R.id.FLFragmentContainer)).play(game);
                return;
            }
            if (target != null && "desktop".equals(target.getAuthority()) && parts.size() == 2) {
                Container container = new ContainerManager(this).getContainerById(Integer.parseInt(parts.get(0)));
                if (container != null) {
                    File desktop = new File(container.getUserDir(), "Desktop");
                    File entry = GameImport.inside(desktop, parts.get(1));
                    if (entry.isFile() && entry.getName().endsWith(".desktop")) {
                        XServerDisplayActivity.startOrResume(this, ShortcutsFragment.desktopIntent(this, container.id, entry));
                        finish();
                        return;
                    }
                }
            }
        } catch (IOException | IllegalArgumentException missing) {
            // Removed games, renamed shortcuts and deleted containers can outlive their home icons.
        }
        Toast.makeText(this, library ? R.string.missing_pinned_game : R.string.missing_windows_shortcut,
                Toast.LENGTH_LONG).show();
        finish();
    }
}
