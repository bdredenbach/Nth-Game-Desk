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
import java.util.Arrays;

/** Installs the Win64 Mesa WGL driver for an explicitly selected Epic storefront session. */
public final class EpicSoftwareRenderer {
    private static final String[] DLL = {"opengl32.dll", "libgallium_wgl.dll"};
    private static final int[] SIZE = {139_264, 61_728_256};
    private static final String[] HASH = {
            "2ae2472a335b400bbc0d16b99981feacb3a7653eb4add6f694ac0e6d6351bbb3",
            "8f6a0670aaf73604ea0ad8241af583a4ebc21d8a0c112102fafe2bf7695ef6c4"
    };
    private static final String STORE = "ProgramData/NthGameDesk/EpicMesa/26.3.1";
    private static final String WIN64 = "/Epic Games/Launcher/Portal/Binaries/Win64";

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

    /** A killed session may leave links behind. Check both supported install locations before the next Wine launch. */
    public static synchronized void configure(File drive, File selectedClient) throws IOException {
        Path store = GameImport.inside(drive, STORE).toPath();
        Path selected = selectedClient == null ? null : selectedClient.getCanonicalFile().getParentFile().toPath();
        boolean matched = false;
        for (String programFiles : Arrays.asList("Program Files (x86)", "Program Files")) {
            File candidate = new File(drive, programFiles + WIN64);
            if (selected == null && !Files.isSymbolicLink(new File(candidate, DLL[0]).toPath())
                    && !Files.isSymbolicLink(new File(candidate, DLL[1]).toPath())) continue;
            Path folder = GameImport.inside(drive, programFiles + WIN64).toPath();
            boolean enable = folder.equals(selected);
            if (enable && !ready(store)) throw new IOException("Reopen Epic with software rendering to prepare the Mesa driver.");
            try {
                for (String dll : DLL) {
                    Path link = folder.resolve(dll);
                    Path relative = folder.relativize(store.resolve(dll));
                    if (owned(link, relative)) {
                        if (!enable) Files.delete(link);
                    } else if (enable) {
                        if (Files.exists(link, LinkOption.NOFOLLOW_LINKS)) throw new IOException("Epic already has a local " + dll + ".");
                        Files.createSymbolicLink(link, relative);
                    }
                }
                matched |= enable;
            } catch (IOException failure) {
                if (enable) {
                    for (String dll : DLL) {
                        Path link = folder.resolve(dll);
                        if (owned(link, folder.relativize(store.resolve(dll)))) Files.delete(link);
                    }
                }
                throw failure;
            }
        }
        if (selected != null && !matched) throw new IOException("Software rendering requires the installed 64-bit Epic launcher.");
    }

    private static boolean owned(Path link, Path target) throws IOException {
        return Files.isSymbolicLink(link) && Files.readSymbolicLink(link).equals(target);
    }
}
