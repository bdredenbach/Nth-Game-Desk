package com.winlator.games;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.URL;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import javax.net.ssl.HttpsURLConnection;

/** Downloads an official storefront installer to the shared Windows games drive. */
final class StoreInstaller {
    private final String publisher, directoryName, filename, urlWindows;
    private final long maxBytes;

    StoreInstaller(String publisher, String directoryName, String filename, String urlWindows, long maxBytes) {
        this.publisher = publisher;
        this.directoryName = directoryName;
        this.filename = filename;
        this.urlWindows = urlWindows;
        this.maxBytes = maxBytes;
    }

    File download(File shelf) throws IOException {
        URL url = new URL(urlWindows);
        for (int redirects = 0; redirects <= 5; redirects++) {
            if (!"https".equalsIgnoreCase(url.getProtocol())) throw new IOException(publisher + " returned an insecure download address.");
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
                if (status != 200) throw new IOException(publisher + "’s download server returned HTTP " + status + ".");
                try (InputStream input = connection.getInputStream()) {
                    return save(shelf, input, connection.getContentLengthLong());
                }
            } finally {
                connection.disconnect();
            }
        }
        throw new IOException(publisher + " returned too many download redirects.");
    }

    File save(File shelf, InputStream input, long expected) throws IOException {
        File directory = GameImport.inside(shelf, directoryName);
        Files.createDirectories(directory.toPath());
        if (expected == 0 || expected > maxBytes) throw new IOException("Unexpected " + publisher + " installer size.");
        if (expected > directory.getUsableSpace()) throw new IOException("There is not enough space for the " + publisher + " installer.");
        File part = File.createTempFile("setup-", ".part", directory);
        try {
            long total = 0;
            byte[] buffer = new byte[65536];
            try (OutputStream output = Files.newOutputStream(part.toPath())) {
                int size;
                while ((size = input.read(buffer)) != -1) {
                    total += size;
                    if (total > maxBytes) throw new IOException("Unexpected " + publisher + " installer size.");
                    output.write(buffer, 0, size);
                }
            }
            if (expected >= 0 && total != expected) throw new IOException("The " + publisher + " installer download was interrupted.");
            if (!GameImport.recognized(part, filename)) throw new IOException(publisher + "’s download did not contain a Windows executable.");
            File target = new File(directory, filename);
            Files.move(part.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            return target;
        } finally {
            Files.deleteIfExists(part.toPath());
        }
    }
}
