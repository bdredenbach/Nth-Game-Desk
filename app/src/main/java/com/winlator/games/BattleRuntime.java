package com.winlator.games;

import android.content.Context;

import com.winlator.container.Container;
import com.winlator.core.EnvVars;
import com.winlator.core.FileUtils;
import com.winlator.core.TarCompressorUtils;
import com.winlator.xenvironment.RootFS;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.StandardCopyOption;

public final class BattleRuntime {
    static final String DRIVE_OWNER = "nthBattleOwner";
    public static final String BROWSER_ARGS = " --from-launcher --disable-gpu-compositing --in-process-gpu --use-gl=swiftshader";
    // Chromium can still start SwiftShader for WebGL when only --disable-gpu is supplied.
    public static final String SOFTWARE_BROWSER_ARGS = " --from-launcher --disable-gpu --disable-gpu-compositing"
            + " --disable-software-rasterizer --disable-webgl --use-gl=disabled --disable-features=Vulkan";
    private static final String VERSION = "wine-proton-10.0-4-amd64-wow64";
    private static final String ARCHIVE = VERSION + ".tar.xz";
    private static final String DIGEST = "aa841c5041b3818e11ef8fa69b0199e42329c1dc6def5f82e8193bed67e147f0";

    private BattleRuntime() {}

    public static boolean isPrivateDrive(Container container) {
        return container != null && !container.getExtra(DRIVE_OWNER).isEmpty();
    }

    public static final String CONTINUE_SETUP = "battle-drive-after-windows-setup";

    private static File windowsReceipt(Container drive) {
        return new File(drive.getRootDir(), ".wine/.nth-windows-runtimes-v1");
    }

    static boolean windowsReady(Container drive) {
        return isPrivateDrive(drive) && windowsReceipt(drive).isFile();
    }

    public static void completeWindowsSetup(Context app, Container drive) throws IOException {
        if (!isPrivateDrive(drive)) throw new IOException("Battle.net Windows setup requires its private drive.");
        windowsReceipt(drive).createNewFile();
        app.getSharedPreferences("games", Context.MODE_PRIVATE).edit().putInt(CONTINUE_SETUP, drive.id).commit();
    }

    private static File engine(Context context) {
        return new File(context.getFilesDir(), "battle-runtime/android-1/" + VERSION);
    }

    static boolean ready(Context context) {
        File root = engine(context);
        return new File(root, "bin/wine").canExecute() && new File(root, "bin/wineserver").canExecute()
                && new File(root, "lib/wine/x86_64-unix/ntdll.so").isFile() && new File(root, "native/libgmp.so.10").isFile();
    }

    static synchronized void prepare(Context context, Container container) throws IOException {
        if (!isPrivateDrive(container)) throw new IOException("Select the Battle.net drive first.");
        if (!ready(context)) {
            File dest = engine(context).getParentFile();
            File parent = dest.getParentFile();
            Files.createDirectories(parent.toPath());
            File cache = new File(context.getCacheDir(), "battle-runtime");
            Files.createDirectories(cache.toPath());
            WindowsRuntimes.fetch(cache, ARCHIVE, "https://github.com/Kron4ek/Wine-Builds/releases/download/proton-10.0-4/", DIGEST);
            File archive = new File(cache, ARCHIVE);
            if (parent.getUsableSpace() < 750L * 1024 * 1024) throw new IOException("Battle.net needs 750 MiB free to prepare its runtime.");
            File stage = new File(parent, "installing");
            FileUtils.delete(stage);
            Files.createDirectories(stage.toPath());
            try {
                File runtime = new File(stage, VERSION);
                if (!TarCompressorUtils.extract(TarCompressorUtils.Type.XZ, archive, stage)
                        || !TarCompressorUtils.extract(TarCompressorUtils.Type.ZSTD, context, "battle/10.0-4-android.tzst", runtime))
                    throw new IOException("Could not unpack the Battle.net runtime.");
                if (!new File(runtime,"bin/wine").canExecute() || !new File(runtime,"native/libgmp.so.10").isFile())
                    throw new IOException("The private Wine installation is incomplete.");
                if (dest.exists()) FileUtils.delete(dest);
                Files.move(stage.toPath(), dest.toPath(), StandardCopyOption.ATOMIC_MOVE);
                archive.delete();
            } finally {
                FileUtils.delete(stage);
            }
        }
        File users = new File(container.getRootDir(), ".wine/drive_c/users");
        File original = new File(users, RootFS.USER);
        Files.createDirectories(original.toPath());
        File alias = new File(users, "steamuser");
        if (!Files.exists(alias.toPath(), LinkOption.NOFOLLOW_LINKS))
            Files.createSymbolicLink(alias.toPath(), new File(RootFS.USER).toPath());
    }

    public static void configure(Context context, Container container, RootFS rootFS, EnvVars env) {
        File runtime = engine(context);
        String root = rootFS.getRootDir().getPath();
        String bin = new File(runtime, "bin").getPath();
        String path = bin + ":" + root + "/usr/local/bin:" + root + "/usr/bin";
        env.put("WINEPREFIX", new File(container.getRootDir(), ".wine").getPath());
        env.put("WINELOADER", bin + "/wine");
        env.put("WINESERVER", bin + "/wineserver");
        env.put("PATH", path);
        env.put("BOX64_PATH", path);
        env.put("LD_LIBRARY_PATH", new File(runtime, "native").getPath() + ":" + rootFS.getLibDir().getPath());
        env.put("WINE_SIMULATE_WRITECOPY", "1");
        env.put("WINEFSYNC", "0");
        env.put("WINEESYNC", "0");
    }
}
