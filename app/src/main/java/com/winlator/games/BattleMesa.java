package com.winlator.games;

import android.content.res.AssetManager;
import android.os.SystemClock;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

/** Per-program Mesa DLLs for the private Battle drive. Both Wine architectures can run in one session. */
public final class BattleMesa {
    public static final String CHROMIUM_FLAGS = "--use-gl=angle --use-angle=gl --disable-features=Vulkan --ignore-gpu-blocklist";
    private static final String STORE = "ProgramData/NthGameDesk/BattleMesa/26.3.1";
    private static final String[] DLLS = {"opengl32.dll", "libgallium_wgl.dll"};

    private enum Driver {
        X86("x86", "battle-mesa-x86", 105472, 52116480,
                "439d3f1fd3a106e1067b7fe5e83f225471039305475ca6a670c1bdadc12df6bc",
                "b8c29cc10e869d33965c4fc902f43b3083f6568932cd5f7e322af494e544a887"),
        X64("x64", "epic-mesa", 139264, 61728256,
                "2ae2472a335b400bbc0d16b99981feacb3a7653eb4add6f694ac0e6d6351bbb3",
                "8f6a0670aaf73604ea0ad8241af583a4ebc21d8a0c112102fafe2bf7695ef6c4");

        final String arch, assets;
        final int[] sizes;
        final String[] hashes;
        Driver(String arch, String assets, int glSize, int galliumSize, String glHash, String galliumHash) {
            this.arch = arch;
            this.assets = assets;
            sizes = new int[]{glSize, galliumSize};
            hashes = new String[]{glHash, galliumHash};
        }

        void prepare(AssetManager apk, Path store) throws IOException {
            Path dir = store.resolve(arch);
            Files.createDirectories(dir);
            if (Files.isSymbolicLink(dir)) throw new IOException("Invalid Mesa driver directory.");
            for (int i = 0; i < DLLS.length; i++) {
                Path target = dir.resolve(DLLS[i]);
                if (Files.isRegularFile(target, LinkOption.NOFOLLOW_LINKS) && Files.size(target) == sizes[i]) {
                    try (InputStream in = Files.newInputStream(target)) {
                        if (hashes[i].equals(EpicSoftwareRenderer.digest(in, null, sizes[i]))) continue;
                    }
                }
                Path temp = Files.createTempFile(dir, "driver-", ".tmp");
                try {
                    try (InputStream in = apk.open(assets + "/" + DLLS[i]); OutputStream out = Files.newOutputStream(temp)) {
                        if (!hashes[i].equals(EpicSoftwareRenderer.digest(in, out, sizes[i])))
                            throw new IOException("Invalid " + arch + " Mesa driver.");
                    }
                    Files.move(temp, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
                } finally {
                    Files.deleteIfExists(temp);
                }
            }
        }
    }

    private static boolean owned(Path file, Path store) throws IOException {
        if (!Files.isSymbolicLink(file)) return false;
        Path dest = file.getParent().resolve(Files.readSymbolicLink(file)).normalize();
        for (Driver driver : Driver.values()) {
            if (dest.equals(store.resolve(driver.arch).resolve(file.getFileName()))) return true;
        }
        return false;
    }

    private static void inspect(Path dir, Path store, boolean enabled, Map<Path,Driver> plan) throws IOException {
        Driver choice = null;
        try (DirectoryStream<Path> files = Files.newDirectoryStream(dir)) {
            for (Path file : files) {
                if (Files.isDirectory(file, LinkOption.NOFOLLOW_LINKS)) {
                    inspect(file, store, enabled, plan);
                    continue;
                }
                String name = file.getFileName().toString().toLowerCase(Locale.ROOT);
                if (!enabled) {
                    if ((name.equals(DLLS[0]) || name.equals(DLLS[1])) && owned(file, store)) Files.delete(file);
                    continue;
                }
                if ((!name.endsWith(".exe") && !name.equals("libcef.dll")) || !Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS))
                    continue;
                int machine = GameImport.windowsMachine(file.toFile());
                if (machine == 0) continue;
                Driver driver = machine == 0x14c ? Driver.X86 : Driver.X64;
                if (choice != null && choice != driver) throw new IOException("Mixed Windows architectures in " + dir.getFileName());
                choice = driver;
            }
        }
        if (choice != null) plan.put(dir, choice);
    }

    public static synchronized int configure(File drive, AssetManager assets, boolean enabled) throws IOException {
        Path store = GameImport.inside(drive, STORE).toPath();
        if (!enabled && !Files.exists(store)) return 0;
        Map<Path,Driver> plan = new LinkedHashMap<>();
        for (String parent : new String[]{"Program Files (x86)", "Program Files"}) {
            Path root = GameImport.inside(drive, parent + "/Battle.net").toPath();
            if (Files.isDirectory(root)) inspect(root, store, enabled, plan);
        }
        if (!enabled) return 0;
        if (plan.isEmpty()) throw new IOException("No installed Battle.net Windows executable found.");
        for (Path dir : plan.keySet()) for (String dll : DLLS) {
            Path link = dir.resolve(dll);
            if (Files.exists(link, LinkOption.NOFOLLOW_LINKS) && !owned(link, store))
                throw new IOException(dir.getFileName() + " already supplies " + dll);
        }
        for (Driver driver : new HashSet<>(plan.values())) driver.prepare(assets, store);
        List<Path> created = new ArrayList<>();
        try {
            for (Map.Entry<Path,Driver> entry : plan.entrySet()) for (String dll : DLLS) {
                Path dir = entry.getKey(), link = dir.resolve(dll);
                Path relative = dir.relativize(store.resolve(entry.getValue().arch).resolve(dll));
                if (owned(link, store)) {
                    if (Files.readSymbolicLink(link).equals(relative)) continue;
                    Files.delete(link);
                }
                Files.createSymbolicLink(link, relative);
                created.add(link);
            }
        } catch (IOException error) {
            for (Path link : created) {
                try { if (owned(link, store)) Files.deleteIfExists(link); }
                catch (IOException cleanup) { error.addSuppressed(cleanup); }
            }
            throw error;
        }
        return plan.size();
    }

    // A prepared driver proves file placement. Only report a load if the process actually maps that DLL.
    private static String observed(File process, String marker) {
        byte[] buffer = new byte[4096];
        try (FileInputStream args = new FileInputStream(new File(process, "cmdline"))) {
            int n = args.read(buffer);
            if (n <= 0) return null;
            String command = new String(buffer, 0, n, StandardCharsets.UTF_8).toLowerCase(Locale.ROOT);
            if (!(command.contains("battle.net") || command.contains("blizzard") || command.contains("--type="))) return null;
            boolean mesa = false, cef = false;
            try (BufferedReader maps = new BufferedReader(new FileReader(new File(process, "maps")))) {
                String line;
                while ((line = maps.readLine()) != null) {
                    if (line.contains(marker) && line.endsWith("/libgallium_wgl.dll")) mesa = true;
                    if (line.toLowerCase(Locale.ROOT).endsWith("/libcef.dll")) cef = true;
                }
            }
            if (!mesa) return null;
            if (command.contains("--type=gpu-process")) return "Battle.net browser GPU process loaded the Mesa driver.";
            if (cef) return "Battle.net loaded the Mesa driver in a process hosting its embedded browser.";
            return "Battle.net process loaded the Mesa driver.";
        } catch (IOException | SecurityException inaccessible) {
            return null;
        }
    }

    public static void monitor(ScheduledExecutorService executor, File drive, Consumer<String> report) {
        final String marker = "/" + drive.getParentFile().getParentFile().getName() + "/.wine/drive_c/" + STORE + "/";
        final Set<String> seen = new HashSet<>();
        final long end = SystemClock.elapsedRealtime() + 180000;
        Runnable sample = new Runnable() {
            @Override public void run() {
                File[] processes = new File("/proc").listFiles(f -> Character.isDigit(f.getName().charAt(0)));
                if (processes != null) for (File process : processes) {
                    String message = observed(process, marker);
                    if (message != null && seen.add(message)) report.accept(message);
                }
                if (SystemClock.elapsedRealtime() >= end) {
                    if (seen.isEmpty()) report.accept("Mesa driver loading could not be confirmed during the first three minutes.");
                } else if (!executor.isShutdown()) {
                    try { executor.schedule(this, 3, TimeUnit.SECONDS); }
                    catch (java.util.concurrent.RejectedExecutionException closing) { /* Session ended. */ }
                }
            }
        };
        executor.schedule(sample, 2, TimeUnit.SECONDS);
    }
    private BattleMesa() {}
}
