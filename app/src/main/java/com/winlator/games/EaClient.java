package com.winlator.games;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;

final class EaClient {
    static final String ID = "ea-client";
    private static final String INSTALLER = "EAappInstaller.exe";
    private static final String URL_WINDOWS = "https://origin-a.akamaihd.net/EA-Desktop-Client-Download/installer-releases/" + INSTALLER;
    private static final long MAX_BYTES = 256L * 1024 * 1024;

    private EaClient() {}

    private static final StoreInstaller DOWNLOAD = new StoreInstaller("EA", "EA Setup", INSTALLER, URL_WINDOWS, MAX_BYTES);

    static File download(File shelf) throws IOException {
        return DOWNLOAD.download(shelf);
    }

    static File save(File shelf, InputStream input, long expected) throws IOException {
        return DOWNLOAD.save(shelf, input, expected);
    }

    static File installed(File driveC) {
        for (String parent : new String[]{"Program Files", "Program Files (x86)"}) {
            for (String name : new String[]{"EADesktop.exe", "EALauncher.exe"}) {
                try {
                    File exe = GameImport.inside(driveC, parent + "/Electronic Arts/EA Desktop/EA Desktop/" + name);
                    if (exe.isFile() && GameImport.recognized(exe, name)) return exe;
                } catch (IOException ignored) {
                    // An incomplete installation may still have another usable launcher.
                }
            }
        }
        return null;
    }
}
