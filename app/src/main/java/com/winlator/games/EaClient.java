package com.winlator.games;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.URL;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import javax.net.ssl.HttpsURLConnection;

final class EaClient {
    static final String ID = "ea-client";
    private static final String INSTALLER = "EAappInstaller.exe";
    private static final String URL_WINDOWS = "https://origin-a.akamaihd.net/EA-Desktop-Client-Download/installer-releases/" + INSTALLER;
    private static final long MAX_BYTES = 256L * 1024 * 1024;

    private EaClient() {}

    static File download(File shelf) throws IOException {
        URL url = new URL(URL_WINDOWS);
        for (int redirects = 0; redirects <= 5; redirects++) {
            if (!"https".equalsIgnoreCase(url.getProtocol())) throw new IOException("EA returned an insecure download address.");
            HttpsURLConnection connection = (HttpsURLConnection) url.openConnection();
            connection.setConnectTimeout(15000);
            connection.setReadTimeout(60000);
            connection.setInstanceFollowRedirects(false);
            connection.setRequestProperty("Accept-Encoding", "identity");
            try {
                int status = connection.getResponseCode();
                String location = connection.getHeaderField("Location");
                if ((status == 301 || status == 302 || status == 303 || status == 307 || status == 308) && location != null) {
                    url = new URL(url, location);
                    continue;
                }
                if (status != 200) throw new IOException("EA’s download server returned HTTP " + status + ".");
                try (InputStream input = connection.getInputStream()) {
                    return save(shelf, input, connection.getContentLengthLong());
                }
            } finally {
                connection.disconnect();
            }
        }
        throw new IOException("EA returned too many download redirects.");
    }

    static File save(File shelf, InputStream input, long expected) throws IOException {
        File directory = GameImport.inside(shelf, "EA Setup");
        Files.createDirectories(directory.toPath());
        if (expected == 0 || expected > MAX_BYTES) throw new IOException("Unexpected EA installer size.");
        if (expected > directory.getUsableSpace()) throw new IOException("There is not enough space for the EA installer.");
        File part = File.createTempFile("ea-", ".part", directory);
        try {
            long total = 0;
            byte[] buffer = new byte[65536];
            try (OutputStream output = Files.newOutputStream(part.toPath())) {
                int size;
                while ((size = input.read(buffer)) != -1) {
                    total += size;
                    if (total > MAX_BYTES) throw new IOException("Unexpected EA installer size.");
                    output.write(buffer, 0, size);
                }
            }
            if (expected >= 0 && total != expected) throw new IOException("The EA installer download was interrupted.");
            if (!GameImport.recognized(part, INSTALLER)) throw new IOException("EA’s download did not contain a Windows executable.");
            File target = new File(directory, INSTALLER);
            Files.move(part.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            return target;
        } finally {
            Files.deleteIfExists(part.toPath());
        }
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
