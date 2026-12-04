package com.winlator.games;

import android.content.Context;
import android.content.SharedPreferences;
import com.winlator.container.Container;
import com.winlator.container.Drive;
import com.winlator.core.WineRegistryEditor;

import java.io.File;
import java.io.IOException;
import java.io.UncheckedIOException;

final class UbisoftClient {
    static final String ID = "ubisoft-connect";
    private static final String INSTALLER = "UbisoftConnectInstaller.exe";
    private static final String FOLDER = "Ubisoft Setup";
    private static final String LAUNCHER = "UbisoftConnect.exe";
    private static final StoreInstaller DOWNLOAD = new StoreInstaller("Ubisoft", FOLDER, INSTALLER,
            "https://static3.cdn.ubi.com/orbit/launcher_installer/" + INSTALLER, 512L * 1024 * 1024);

    private UbisoftClient() {}

    static synchronized File installer(Context app, File shelf) throws IOException {
        File cached = GameImport.inside(shelf, FOLDER + "/" + INSTALLER);
        SharedPreferences preferences = app.getSharedPreferences(ID, Context.MODE_PRIVATE);
        String digest = preferences.getString("installer-sha256", "");
        if (cached.isFile() && !digest.isEmpty() && digest.equals(GameWinetricks.checksum(cached))) return cached;
        File file = DOWNLOAD.download(shelf);
        preferences.edit().putString("installer-sha256", GameWinetricks.checksum(file)).apply();
        return file;
    }

    static File installed(Container container) {
        File prefix = new File(container.getRootDir(), ".wine");
        File driveC = new File(prefix, "drive_c");
        File hive = new File(prefix, "system.reg");
        if (hive.isFile()) {
            try (WineRegistryEditor registry = new WineRegistryEditor(hive)) {
                for (String view : new String[]{"Software\\Wow6432Node", "Software"}) {
                    String location = registry.getStringValue(view + "\\Ubisoft\\Launcher", "InstallDir", "");
                    String path = location.replace('\\', '/').replaceAll("/+$", "");
                    if (path.length() < 4 || !path.substring(1, 3).equals(":/")) continue;
                    String letter = path.substring(0, 1);
                    File root = letter.equalsIgnoreCase("C") ? driveC : null;
                    for (Drive mapped : container.drivesIterator()) {
                        if (mapped.letter.equalsIgnoreCase(letter)) root = new File(mapped.path);
                    }
                    File file = launcherAt(root, path.substring(3));
                    if (file != null) return file;
                }
            } catch (UncheckedIOException ignored) {
                // An installer may still be saving its Wine registry.
            }
        }
        for (String parent : new String[]{"Program Files (x86)", "Program Files"}) {
            File file = launcherAt(driveC, parent + "/Ubisoft/Ubisoft Game Launcher");
            if (file != null) return file;
        }
        return null;
    }

    private static File launcherAt(File drive, String directory) {
        if (drive == null) return null;
        try {
            File file = GameImport.inside(drive, directory + "/" + LAUNCHER);
            return file.isFile() && GameImport.recognized(file, LAUNCHER) ? file : null;
        } catch (IOException ignored) {
            return null;
        }
    }
}
