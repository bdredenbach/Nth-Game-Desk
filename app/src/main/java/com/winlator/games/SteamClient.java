package com.winlator.games;

import com.winlator.container.Container;
import com.winlator.container.Drive;
import com.winlator.core.WineRegistryEditor;

import java.io.BufferedInputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.net.URL;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import javax.net.ssl.HttpsURLConnection;

final class SteamClient {
    static final String REPORT_ID = "steam-client";
    static final String INSTALLER_URL = "https://cdn.fastly.steamstatic.com/client/installer/SteamSetup.exe";
    private static final long MAX_INSTALLER_SIZE = 128L * 1024 * 1024;

    private SteamClient() {}

    static File downloadInstaller(File shelf) throws IOException {
        HttpsURLConnection connection = (HttpsURLConnection)new URL(INSTALLER_URL).openConnection();
        connection.setConnectTimeout(15_000);
        connection.setReadTimeout(30_000);
        connection.setInstanceFollowRedirects(false);
        connection.setRequestProperty("Accept-Encoding", "identity");
        try {
            int status = connection.getResponseCode();
            if (status != 200) throw new IOException("Valve's download server returned HTTP " + status + ".");
            try (InputStream input = new BufferedInputStream(connection.getInputStream())) {
                return saveInstaller(shelf, input, connection.getContentLengthLong());
            }
        } finally {
            connection.disconnect();
        }
    }

    static File saveInstaller(File shelf, InputStream input, long expected) throws IOException {
        if (expected == 0 || expected > MAX_INSTALLER_SIZE) throw new IOException("Unexpected Steam installer size.");
        File directory = GameImport.inside(shelf, "Steam Setup");
        Files.createDirectories(directory.toPath());
        File target = new File(directory, "SteamSetup.exe");
        File part = File.createTempFile("steam-", ".part", directory);
        try {
            long size = 0;
            byte[] buffer = new byte[65536];
            try (OutputStream output = Files.newOutputStream(part.toPath())) {
                int count;
                while ((count = input.read(buffer)) != -1) {
                    size += count;
                    if (size > MAX_INSTALLER_SIZE) throw new IOException("Unexpected Steam installer size.");
                    output.write(buffer, 0, count);
                }
            }
            if (expected >= 0 && size != expected) throw new IOException("The download was interrupted.");
            if (!GameImport.recognized(part, "steamsetup.exe")) throw new IOException("Valve's download did not contain a Windows executable.");
            Files.move(part.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            return target;
        } finally {
            Files.deleteIfExists(part.toPath());
        }
    }

    static File installed(Container container) {
        File prefix = new File(container.getRootDir(), ".wine");
        File driveC = new File(prefix, "drive_c");
        File registry = new File(prefix, "user.reg");
        if (registry.isFile()) {
            try (WineRegistryEditor user = new WineRegistryEditor(registry)) {
                String path = user.getStringValue("Software\\Valve\\Steam", "SteamExe", "");
                File registered = registeredClient(container, driveC, path);
                if (registered != null) return registered;
            } catch (UncheckedIOException ignored) {
                // An existing installation can still be found in the usual directories.
            }
        }
        for (String location : new String[]{"Program Files (x86)/Steam/Steam.exe", "Program Files/Steam/Steam.exe"}) {
            File candidate = clientAt(driveC, location);
            if (candidate != null) return candidate;
        }
        File systemRegistry = new File(prefix, "system.reg");
        if (systemRegistry.isFile()) {
            try (WineRegistryEditor system = new WineRegistryEditor(systemRegistry)) {
                for (String key : new String[]{"Software\\Wow6432Node\\Valve\\Steam", "Software\\Valve\\Steam"}) {
                    String path = system.getStringValue(key, "InstallPath", "");
                    if (path.isEmpty()) continue;
                    File client = registeredClient(container, driveC, path + "/Steam.exe");
                    if (client != null) return client;
                }
            } catch (UncheckedIOException ignored) {
                // The installer may not have created its registry entries yet.
            }
        }
        return null;
    }

    private static File registeredClient(Container container, File driveC, String windowsPath) {
        String path = windowsPath.replace('\\', '/');
        if (path.length() < 4 || path.charAt(1) != ':' || path.charAt(2) != '/') return null;
        String letter = path.substring(0, 1);
        String relative = path.substring(3);
        if (letter.equalsIgnoreCase("C")) return clientAt(driveC, relative);
        for (Drive drive : container.drivesIterator()) {
            if (letter.equalsIgnoreCase(drive.letter)) return clientAt(new File(drive.path), relative);
        }
        return null;
    }

    private static File clientAt(File drive, String relative) {
        if (!new File(relative).getName().equalsIgnoreCase("steam.exe")) return null;
        try {
            GameImport.inside(drive, relative);
            File current = drive;
            for (String part : relative.split("/")) {
                File next = new File(current, part);
                if (!next.exists()) {
                    File[] matches = current.listFiles((dir, name) -> name.equalsIgnoreCase(part));
                    if (matches == null || matches.length != 1) return null;
                    next = matches[0];
                }
                current = next;
            }
            if (!current.getCanonicalFile().toPath().startsWith(drive.getCanonicalFile().toPath())) return null;
            return current.isFile() && GameImport.recognized(current, "steam.exe") ? current : null;
        } catch (IOException ignored) {
            return null;
        }
    }
}
