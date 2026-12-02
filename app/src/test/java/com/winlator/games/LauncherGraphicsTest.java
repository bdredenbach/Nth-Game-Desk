package com.winlator.games;

import android.content.Intent;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

@RunWith(RobolectricTestRunner.class)
public class LauncherGraphicsTest {
    private Intent launch(String id, String file) {
        return new Intent().putExtra("nth_game_id", id).putExtra("nth_game", true)
                .putExtra("exec_path", "/drive_c/Program Files/Electronic Arts/EA Desktop/EA Desktop/" + file);
    }

    @Test public void selectsDxvkForBothInstalledEaEntryPoints() {
        assertTrue(LauncherGraphics.usesBundledDxvk(launch(EaClient.ID, "EADesktop.exe")));
        assertTrue(LauncherGraphics.usesBundledDxvk(launch(EaClient.ID, "ealauncher.EXE")));
    }

    @Test public void excludesSetupOtherStoresAndNonLauncherPrograms() {
        assertFalse(LauncherGraphics.usesBundledDxvk(launch(EaClient.ID, "EAappInstaller.exe")));
        assertFalse(LauncherGraphics.usesBundledDxvk(launch(EaClient.ID, "EAdesktop.exe.bak")));
        assertFalse(LauncherGraphics.usesBundledDxvk(launch(EaClient.ID, "EADesktop.exe").putExtra("nth_installer", true)));
        assertFalse(LauncherGraphics.usesBundledDxvk(launch(EaClient.ID, "EADesktop.exe").putExtra("nth_game", false)));
        assertFalse(LauncherGraphics.usesBundledDxvk(new Intent().putExtra("nth_game_id", EaClient.ID)));
        assertFalse(LauncherGraphics.usesBundledDxvk(launch("imported-title", "EADesktop.exe")));
        assertFalse(LauncherGraphics.usesBundledDxvk(launch("steam-client", "Steam.exe")));
    }

    @Test public void respectsTheEpicRendererForTheNextSession() {
        Intent epic = launch(EpicClient.ID, "EpicGamesLauncher.exe");
        assertFalse(LauncherGraphics.usesBundledDxvk(epic));
        epic.putExtra(EpicLaunch.GLADIO, true).putExtra(EpicLaunch.DXVK, true);
        assertTrue(LauncherGraphics.usesBundledDxvk(epic));
        epic.putExtra(EpicLaunch.SOFTWARE, true);
        assertFalse(LauncherGraphics.usesBundledDxvk(epic));
    }
}
