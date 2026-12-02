package com.winlator.games;

import android.content.Intent;
import java.io.File;

public final class LauncherGraphics {
    private LauncherGraphics() {}

    /** Use the same bundled DXVK version for both wrapper selection and DLL installation. */
    public static boolean usesBundledDxvk(Intent intent) {
        if (EpicLaunch.usesDxvk(intent)) return true;
        if (!EaClient.ID.equals(intent.getStringExtra("nth_game_id"))
                || !intent.getBooleanExtra("nth_game", false)
                || intent.getBooleanExtra("nth_installer", false)) return false;
        String path = intent.getStringExtra("exec_path");
        if (path == null) return false;
        String executable = new File(path).getName();
        return "EADesktop.exe".equalsIgnoreCase(executable) || "EALauncher.exe".equalsIgnoreCase(executable);
    }
}
