package com.winlator.games;

import android.content.Intent;

import com.winlator.container.Container;
import com.winlator.container.Drive;
import com.winlator.core.WineRegistryEditor;
import com.winlator.xenvironment.RootFS;

import java.io.File;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.StandardOpenOption;

public final class BattleClient {
    static final String OPEN_CLIENT = "nth_open_battle_client";
    static final String MESA_SIGN_IN = "nth_battle_mesa_sign_in";
    static final String SOFTWARE_SIGN_IN = "nth_battle_software_sign_in";
    static final String ID = "battle-net";
    private static final String INSTALLER = "Battle.net-Setup.exe";
    private static final String BASE = "https://downloader.battle.net/download/installer/win/1.0.69/";
    private static final String DIGEST = "f4643a2086c0cecb1ab68cc601bf38c1a0a6f7ef5914ad03375cc9449385bec6";
    private static final String LAUNCHER = "Battle.net Launcher.exe";

    private BattleClient() {}

    public static boolean isSetupLaunch(Intent launch) {
        String path = launch.getStringExtra("exec_path");
        return ID.equals(launch.getStringExtra("nth_game_id")) && launch.getBooleanExtra("nth_game", false)
                && !launch.getBooleanExtra(OPEN_CLIENT, false) && path != null && INSTALLER.equalsIgnoreCase(new File(path).getName());
    }

    public static boolean isInstalledLaunch(Intent launch) {
        String path = launch.getStringExtra("exec_path");
        return launch.getBooleanExtra(OPEN_CLIENT, false) && ID.equals(launch.getStringExtra("nth_game_id"))
                && launch.getBooleanExtra("nth_game", false) && !launch.getBooleanExtra("nth_installer", false)
                && path != null && LAUNCHER.equalsIgnoreCase(new File(path).getName());
    }

    public static boolean usesSoftwareSignIn(Intent launch) {
        return isInstalledLaunch(launch) && launch.getBooleanExtra(SOFTWARE_SIGN_IN, false);
    }

    public static boolean usesMesa(Intent launch) {
        return isInstalledLaunch(launch) && launch.getBooleanExtra(MESA_SIGN_IN, false);
    }

    static File installer(File shelf, File drive) throws IOException {
        File dir = GameImport.inside(shelf, "Battle.net Setup");
        Files.createDirectories(dir.toPath());
        WindowsRuntimes.fetch(dir, INSTALLER, BASE, DIGEST);
        File settings = GameImport.inside(drive, "users/" + RootFS.USER + "/AppData/Roaming/Battle.net/Battle.net.config");
        Files.createDirectories(settings.getParentFile().toPath());
        try {
            String defaults = "{\"Client\":{\"HardwareAcceleration\":\"false\"}}";
            Files.write(settings.toPath(), defaults.getBytes(StandardCharsets.UTF_8), StandardOpenOption.CREATE_NEW);
        } catch (FileAlreadyExistsException ignored) {
            // Preserve settings in an existing Blizzard profile.
        }
        return new File(dir, INSTALLER);
    }

    static File installed(Container container) {
        File prefix = new File(container.getRootDir(), ".wine");
        File driveC = new File(prefix, "drive_c");
        for (String parent : new String[]{"Program Files (x86)", "Program Files"}) {
            File launcher = launcherAt(driveC, parent + "/Battle.net");
            if (launcher != null) return launcher;
        }
        File systemReg = new File(prefix, "system.reg");
        if (!systemReg.isFile()) return null;
        try (WineRegistryEditor registry = new WineRegistryEditor(systemReg)) {
            for (String view : new String[]{"Software\\Wow6432Node", "Software"}) {
                String key = view + "\\Microsoft\\Windows\\CurrentVersion\\Uninstall\\Battle.net";
                String dir = registry.getStringValue(key, "InstallLocation", "").replace('\\', '/');
                if (dir.length() < 4 || !dir.substring(1, 3).equals(":/")) continue;
                String letter = dir.substring(0, 1);
                File drive = letter.equalsIgnoreCase("C") ? driveC : null;
                for (Drive mapping : container.drivesIterator()) {
                    if (mapping.letter.equalsIgnoreCase(letter)) drive = new File(mapping.path);
                }
                if (drive != null) {
                    File launcher = launcherAt(drive, dir.substring(3));
                    if (launcher != null) return launcher;
                }
            }
        } catch (UncheckedIOException ignored) {
            // Wine can be saving the registry while the shelf reopens.
        }
        return null;
    }

    private static File launcherAt(File drive, String directory) {
        try {
            File file = GameImport.inside(drive, directory + "/" + LAUNCHER);
            return file.isFile() && GameImport.recognized(file, LAUNCHER) ? file : null;
        } catch (IOException ignored) {
            return null;
        }
    }
}
