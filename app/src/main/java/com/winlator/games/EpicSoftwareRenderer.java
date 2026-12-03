package com.winlator.games;

import android.content.res.AssetManager;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** Verifies the bundled Win64 Mesa WGL driver and installs local links for storefronts that use it. */
public final class EpicSoftwareRenderer {
    private static final String[] DLL = {"opengl32.dll", "libgallium_wgl.dll"};
    private static final int[] SIZE = {139_264, 61_728_256};
    private static final String[] HASH = {
            "2ae2472a335b400bbc0d16b99981feacb3a7653eb4add6f694ac0e6d6351bbb3",
            "8f6a0670aaf73604ea0ad8241af583a4ebc21d8a0c112102fafe2bf7695ef6c4"
    };
    private static final String STORE = "ProgramData/NthGameDesk/EpicMesa/26.3.1";
    private static final String MAIN = "Portal/Binaries/Win64";
    private static final String[] FOLDERS = {MAIN, "Engine/Binaries/Win64", "Portal/Extras/Overlay",
            "Portal/Extras/Overlay/Win64", "Engine/Binaries/ThirdParty/CEF3/Win64"};

    static boolean supports(File client) {
        return client != null && client.getParentFile() != null && "Win64".equalsIgnoreCase(client.getParentFile().getName());
    }

    private static String digest(InputStream in, OutputStream out, int size) throws IOException {
        MessageDigest hash;
        try { hash = MessageDigest.getInstance("SHA-256"); }
        catch (NoSuchAlgorithmException impossible) { throw new AssertionError(impossible); }
        byte[] buffer = new byte[65_536];
        int total = 0, count;
        while ((count = in.read(buffer)) != -1) {
            if (count > size - total) throw new IOException("Unexpected software renderer file size.");
            total += count;
            hash.update(buffer, 0, count);
            if (out != null) out.write(buffer, 0, count);
        }
        if (total != size) throw new IOException("Incomplete software renderer file.");
        StringBuilder hex = new StringBuilder(64);
        for (byte value : hash.digest()) hex.append(Character.forDigit((value & 255) >>> 4, 16)).append(Character.forDigit(value & 15, 16));
        return hex.toString();
    }

    private static boolean ready(Path store) throws IOException {
        for (int i = 0; i < DLL.length; i++) {
            Path file = store.resolve(DLL[i]);
            if (!Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS) || Files.size(file) != SIZE[i]) return false;
            try (InputStream in = Files.newInputStream(file)) {
                if (!HASH[i].equals(digest(in, null, SIZE[i]))) return false;
            }
        }
        return true;
    }

    static synchronized void prepare(File drive, AssetManager assets) throws IOException {
        Path store = GameImport.inside(drive, STORE).toPath();
        if (ready(store)) return;
        Files.createDirectories(store);
        Path staging = Files.createTempDirectory(store, "install-");
        try {
            for (int i = 0; i < DLL.length; i++) {
                try (InputStream in = assets.open("epic-mesa/" + DLL[i]);
                     OutputStream out = Files.newOutputStream(staging.resolve(DLL[i]))) {
                    if (!HASH[i].equals(digest(in, out, SIZE[i])))
                        throw new IOException("The bundled Mesa driver failed verification.");
                }
            }
            for (String dll : DLL) Files.move(staging.resolve(dll), store.resolve(dll),
                    StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } finally {
            for (String dll : DLL) Files.deleteIfExists(staging.resolve(dll));
            Files.deleteIfExists(staging);
        }
    }

    // A directory shared with a 32-bit executable must keep its original DLL search behavior.
    private static boolean win64Helpers(Path folder) throws IOException {
        File[] images = folder.toFile().listFiles((parent, name) ->
                name.toLowerCase(Locale.ROOT).endsWith(".exe") || name.equalsIgnoreCase("libcef.dll"));
        if (images == null || images.length == 0) return false;
        for (File image : images) {
            if (!Files.isRegularFile(image.toPath(), LinkOption.NOFOLLOW_LINKS) || !GameImport.isWin64Image(image))
                return false;
        }
        return true;
    }

    private static String conflictingDll(Path folder, Path store) throws IOException {
        for (String dll : DLL) {
            Path link = folder.resolve(dll);
            if (Files.exists(link, LinkOption.NOFOLLOW_LINKS) && !owned(link, folder.relativize(store.resolve(dll))))
                return dll;
        }
        return null;
    }

    private static void clearLinks(Path folder, Path store) throws IOException {
        for (String dll : DLL) {
            Path link = folder.resolve(dll);
            if (owned(link, folder.relativize(store.resolve(dll)))) Files.delete(link);
        }
    }

    /** Restore owned links from previous sessions, even if an updater removed a helper executable. */
    public static synchronized void prepareEa(File drive, File client, AssetManager assets) throws IOException {
        File root = drive.getCanonicalFile();
        Path selected = client.getCanonicalFile().toPath();
        if (!selected.startsWith(root.toPath()) || !GameImport.isWin64Image(selected.toFile()))
            throw new IOException("EA’s 64-bit launcher was not found in this Windows drive.");
        java.util.LinkedHashSet<Path> folders = new java.util.LinkedHashSet<>();
        folders.add(selected.getParent());
        // EA's stable entry point can launch a separate versioned client with its own DLL search path.
        for (String programs : new String[]{"Program Files", "Program Files (x86)"}) {
            File install = GameImport.inside(root, programs + "/Electronic Arts/EA Desktop");
            File[] versions = install.listFiles();
            if (versions == null) continue;
            for (File version : versions) {
                if (!version.getName().matches("[0-9]+(?:\\.[0-9]+){2,3}(?:-[0-9A-Za-z._-]+)?")) continue;
                File versionClient = GameImport.inside(root, programs + "/Electronic Arts/EA Desktop/"
                        + version.getName() + "/EA Desktop/EADesktop.exe");
                if (versionClient.isFile() && GameImport.isWin64Image(versionClient))
                    folders.add(versionClient.getCanonicalFile().toPath().getParent());
            }
        }
        prepare(root, assets);
        Path store = GameImport.inside(root, STORE).toPath();
        for (Path folder : folders) {
            String conflict = conflictingDll(folder, store);
            if (conflict != null) throw new IOException("This EA installation supplies its own " + conflict + ".");
        }
        List<Path> created = new ArrayList<>();
        try {
            for (Path folder : folders) for (String dll : DLL) {
                Path link = folder.resolve(dll);
                Path target = folder.relativize(store.resolve(dll));
                if (!owned(link, target)) {
                    Files.createSymbolicLink(link, target);
                    created.add(link);
                }
            }
        } catch (IOException failure) {
            for (Path link : created) {
                try {
                    if (owned(link, link.getParent().relativize(store.resolve(link.getFileName())))) Files.deleteIfExists(link);
                } catch (IOException cleanup) { failure.addSuppressed(cleanup); }
            }
            throw failure;
        }
    }

    public static synchronized int configure(File drive, File selectedClient) throws IOException {
        Path root = drive.getCanonicalFile().toPath();
        Path store = GameImport.inside(drive, STORE).toPath();
        Path selected = selectedClient == null ? null : selectedClient.getCanonicalFile().getParentFile().toPath();
        if (selected != null && !ready(store)) throw new IOException("Reopen Epic with software rendering to prepare the Mesa driver.");
        List<Path> enabled = new ArrayList<>();
        try {
            for (String programs : new String[]{"Program Files (x86)", "Program Files"}) {
                Path install = root.resolve(programs).resolve("Epic Games/Launcher");
                boolean active = install.resolve(MAIN).equals(selected);
                for (String location : FOLDERS) {
                    Path folder = install.resolve(location);
                    if (!Files.isDirectory(folder, LinkOption.NOFOLLOW_LINKS)
                            || !folder.toFile().getCanonicalFile().toPath().equals(folder)) continue;
                    boolean main = location.equals(MAIN);
                    if (!active || (!main && !win64Helpers(folder))) {
                        clearLinks(folder, store);
                        continue;
                    }
                    String conflict = conflictingDll(folder, store);
                    if (conflict != null) {
                        clearLinks(folder, store);
                        if (main) throw new IOException("Epic already has a local " + conflict + ".");
                        continue;
                    }
                    enabled.add(folder);
                    for (String dll : DLL) {
                        Path link = folder.resolve(dll);
                        Path relative = folder.relativize(store.resolve(dll));
                        if (!owned(link, relative)) Files.createSymbolicLink(link, relative);
                    }
                }
            }
            if (selected != null && !enabled.contains(selected))
                throw new IOException("Software rendering requires the installed 64-bit Epic launcher.");
            return selected == null ? 0 : enabled.size() - 1;
        } catch (IOException failure) {
            for (Path folder : enabled) {
                try { clearLinks(folder, store); }
                catch (IOException cleanup) { failure.addSuppressed(cleanup); }
            }
            throw failure;
        }
    }

    private static boolean owned(Path link, Path target) throws IOException {
        return Files.isSymbolicLink(link) && Files.readSymbolicLink(link).equals(target);
    }
}
