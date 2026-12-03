package com.winlator.games;

import android.content.Context;
import com.winlator.xenvironment.RootFS;
import java.io.*;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import javax.net.ssl.HttpsURLConnection;

public final class GameWinetricks {
    public static final String ID = "winetricks-vcrun2022";
    private static final String TOOL_VERSION = "f3890f6-app1";
    private static final String CDN = "https://download.visualstudio.microsoft.com/download/pr/e9604e21-4b79-4096-a4b3-1b63d4b55b4d/";
    private static File tools(Context app) { return new File(app.getFilesDir(), "winetricks/" + TOOL_VERSION); }
    private static File cache(Context app) { return new File(app.getFilesDir(), "winetricks-cache"); }
    private static File log(Context app) { return new File(app.getFilesDir(), "winetricks-last.log"); }

    static synchronized File prepare(Context app) throws IOException {
        File bin = tools(app);
        if (!bin.isDirectory()) {
            Files.createDirectories(bin.getParentFile().toPath());
            File temp = Files.createTempDirectory(bin.getParentFile().toPath(), "install-").toFile();
            try {
                try (ZipInputStream zip = new ZipInputStream(app.getAssets().open("winetricks/runtime.zip"))) {
                    ZipEntry entry;
                    while ((entry = zip.getNextEntry()) != null) {
                        if (!entry.getName().matches("[a-zA-Z0-9_.-]+") || entry.getName().startsWith("."))
                            throw new IOException("Invalid Winetricks tool name.");
                        File target = new File(temp, entry.getName());
                        Files.copy(zip, target.toPath());
                        if (!target.setExecutable(true, true)) throw new IOException("Could not prepare " + target.getName());
                    }
                }
                File applets = new File(temp, "applets");
                Files.createDirectory(applets.toPath());
                // Relative links stay valid after the staging folder is renamed.
                Process process = new ProcessBuilder(new File(temp, "busybox").toString(), "--list").redirectErrorStream(true).start();
                try (BufferedReader reader = new BufferedReader(new InputStreamReader(process.getInputStream(), StandardCharsets.UTF_8))) {
                    String name;
                    while ((name = reader.readLine()) != null) {
                        if (name.matches("[a-zA-Z0-9_.+-]+") && !name.startsWith("."))
                            Files.createSymbolicLink(new File(applets, name).toPath(), new File("../busybox").toPath());
                    }
                    if (process.waitFor() != 0 || !new File(applets, "ash").exists()) throw new IOException("ARM64 shell setup failed.");
                } catch (InterruptedException e) { Thread.currentThread().interrupt(); throw new IOException("Setup interrupted", e); }
                Files.move(temp.toPath(), bin.toPath(), StandardCopyOption.ATOMIC_MOVE);
            } finally { if (temp.exists()) com.winlator.core.FileUtils.delete(temp); }
        }
        File downloads = new File(cache(app), "vcrun2022");
        Files.createDirectories(downloads.toPath());
        fetch(downloads, "x86", 13953392, "0c09f2611660441084ce0df425c51c11e147e6447963c3690f97e0b25c55ed64");
        fetch(downloads, "x64", 25635768, "cc0ff0eb1dc3f5188ae6300faef32bf5beeba4bdd6e8e445a9184072096b713b");
        return new File(bin, "winetricks");
    }

    private static String checksum(File file) throws IOException {
        MessageDigest hash;
        try { hash = MessageDigest.getInstance("SHA-256"); }
        catch (NoSuchAlgorithmException e) { throw new AssertionError(e); }
        try (InputStream input = new FileInputStream(file)) {
            byte[] buffer = new byte[65536]; int count;
            while ((count = input.read(buffer)) != -1) hash.update(buffer, 0, count);
        }
        StringBuilder value = new StringBuilder(64);
        for (byte b : hash.digest()) value.append(Character.forDigit((b & 255) >>> 4, 16)).append(Character.forDigit(b & 15, 16));
        return value.toString();
    }

    private static void fetch(File dir, String arch, int size, String digest) throws IOException {
        String name = "vc_redist." + arch + ".exe";
        File dest = new File(dir, name);
        if (dest.length() == size && digest.equals(checksum(dest))) return;
        File part = File.createTempFile(arch + "-", ".part", dir);
        URL url = new URL(CDN + digest.toUpperCase(java.util.Locale.ROOT) + "/VC_redist." + arch + ".exe");
        HttpsURLConnection connection = (HttpsURLConnection)url.openConnection();
        try {
            connection.setConnectTimeout(20000);
            connection.setReadTimeout(45000);
            if (connection.getResponseCode() != 200) throw new IOException("Microsoft returned HTTP " + connection.getResponseCode() + " for " + name);
            try (InputStream in = connection.getInputStream(); OutputStream out = new FileOutputStream(part)) {
                int count, total = 0; byte[] bytes = new byte[65536];
                while ((count = in.read(bytes)) != -1) {
                    if (count > size - total) throw new IOException(name + " has an unexpected size.");
                    out.write(bytes, 0, count); total += count;
                }
            }
            if (part.length() != size || !digest.equals(checksum(part))) throw new IOException(name + " failed verification.");
            Files.move(part.toPath(), dest.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } finally { connection.disconnect(); part.delete(); }
    }

    public static String[] command(Context app, RootFS root, File home) {
        return new String[]{"/system/bin/sh", new File(tools(app), "start.sh").toString(), tools(app).toString(),
            new File(root.getRootDir(), root.getWinePath()+"/bin").toString(), new File(root.getRootDir(), "usr/local/bin/box64").toString(),
            new File(home, ".wine").toString(), cache(app).toString(), log(app).toString()};
    }

    static String lastLog(Context app) {
        File file = log(app);
        if (!file.isFile()) return "";
        try (RandomAccessFile input = new RandomAccessFile(file, "r")) {
            long len = input.length();
            input.seek(Math.max(0, len - 6000));
            byte[] data = new byte[(int)(len - input.getFilePointer())]; input.readFully(data);
            return new String(data, StandardCharsets.UTF_8);
        } catch (IOException e) { return e.getMessage(); }
    }
}
