package com.winlator.games;

import android.content.Intent;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

@RunWith(RobolectricTestRunner.class)
public class EpicConnectionRetryTest {
    private Intent launch(String program, String id) {
        return new Intent().putExtra("nth_game", true).putExtra("exec_path", "/drive_c/" + program)
                .putExtra("nth_game_id", id);
    }

    @Test public void matchesTheStoreAndARequestedEpicGame() {
        assertTrue(EpicConnectionRetry.eligible(launch("EpicGamesLauncher.exe", "epic-client")));
        Intent game = launch("EpicGamesLauncher.exe", "installed-game")
                .putExtra("nth_epic_uri", "com.epicgames.launcher://apps/ns%3Aitem%3Aapp?action=launch&silent=true");
        assertTrue(EpicConnectionRetry.eligible(game));
        assertFalse(EpicConnectionRetry.eligible(game.putExtra("nth_epic_uri", "unrecognized")));
    }

    @Test public void leavesSteamInstallersAndRepairsAlone() {
        assertFalse(EpicConnectionRetry.eligible(launch("steam.exe", "steam-client")));
        assertFalse(EpicConnectionRetry.eligible(launch("EpicGamesLauncher.exe", "epic-client")
                .putExtra("nth_installer", true)));
        assertFalse(EpicConnectionRetry.eligible(launch("EpicGamesLauncher.exe", "epic-client")
                .putExtra("nth_epic_repair_service_run", "repair")));
    }
}
