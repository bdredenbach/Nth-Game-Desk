package com.winlator.games;

import android.content.Context;
import com.winlator.container.Container;
import com.winlator.core.WineUtils;
import com.winlator.xenvironment.RootFS;
import com.winlator.xenvironment.components.GuestProgramLauncherComponent;
import java.io.*;
import java.net.URL;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.concurrent.TimeoutException;
import java.util.function.Consumer;
import javax.net.ssl.HttpsURLConnection;

/** Packages installed on a newly created Nth Games drive before returning to the shelf. */
public final class WindowsRuntimes {
    public static final String ID = "nth-windows-runtimes";
    public static final String BATTLE_ID = "nth-battle-windows-runtimes";
    public static boolean isSetup(String id) { return ID.equals(id) || BATTLE_ID.equals(id); }
    public static final String PENDING = "pending-runtime-drive";
    static final String VC10 = "vcredist_x86.exe";
    private static final String VC10_URL = "https://download.microsoft.com/download/1/6/5/165255E7-1014-4D0A-B094-B6A430A6BFFC/";
    private static final String VC10_SHA = "99dce3c841cc6028560830f7866c9ce2928c98cf3256892ef8e6cf755147b0d8";
    private static final String VC10_KEY = "HKLM\\Software\\Microsoft\\Windows\\CurrentVersion\\Uninstall\\{F0C3E5D1-1ADE-321E-8167-68EF0DE699A5}";
    private WindowsRuntimes() {}
    private static final String MONO = "wine-mono-10.1.0-x86.msi";
    private static final String GECKO = "wine-gecko-2.47.4-";
    private enum Addon {
        GECKO32("32-bit Wine Gecko", GECKO+"x86.msi", "https://dl.winehq.org/wine/wine-gecko/2.47.4/",
                "26cecc47706b091908f7f814bddb074c61beb8063318e9efc5a7f789857793d6", "syswow64/gecko/2.47.4/wine_gecko/xul.dll"),
        GECKO64("64-bit Wine Gecko", GECKO+"x86_64.msi", "https://dl.winehq.org/wine/wine-gecko/2.47.4/",
                "e590b7d988a32d6aa4cf1d8aa3aa3d33766fdd4cf4c89c2dcc2095ecb28d066f", "system32/gecko/2.47.4/wine_gecko/xul.dll"),
        WINE_MONO("Wine Mono", MONO, "https://github.com/wine-mono/wine-mono/releases/download/wine-mono-10.1.0/",
                "c88c2431890bc32cacec8d7ea70e53a5ae4b95c8c55ca6e75ef8db0e4ccf1070", "mono/mono-2.0/bin/libmono-2.0-x86.dll");
        final String label, name, base, digest, marker;
        Addon(String label, String name, String base, String digest, String marker) {
            this.label=label; this.name=name; this.base=base; this.digest=digest; this.marker=marker;
        }
        boolean installed(File drive) { return new File(new File(drive,"windows"),marker).isFile(); }
    }

    static void downloadWine(File dir, File drive) throws IOException {
        downloadWine(dir, drive, null);
    }

    private static void downloadWine(File dir, File drive, File previous) throws IOException {
        for (Addon a : Addon.values()) {
            if (!a.installed(drive)) fetchOrReuse(dir, previous, a.name, a.base, a.digest);
        }
    }

    private static void fetchOrReuse(File dir, File previous, String name, String base, String digest) throws IOException {
        if (previous != null) {
            File target = new File(dir, name);
            File source = new File(previous, name);
            if (target.isFile() && digest.equals(GameWinetricks.checksum(target))) return;
            if (source.isFile()) {
                File copy = File.createTempFile("reuse-", ".part", dir);
                try {
                    Files.copy(source.toPath(), copy.toPath(), StandardCopyOption.REPLACE_EXISTING);
                    if (digest.equals(GameWinetricks.checksum(copy))) {
                        Files.move(copy.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
                        return;
                    }
                } finally { copy.delete(); }
            }
        }
        fetch(dir, name, base, digest);
    }

    static void installWine(File dir, File drive, Container container, GuestProgramLauncherComponent.CommandRunner command,
                            Consumer<String> stage) throws IOException, InterruptedException, TimeoutException {
        for (Addon a : Addon.values()) {
            if (a.installed(drive)) continue;
            stage.accept("Installing "+a.label+"…");
            String msi=WineUtils.unixToDOSPath(new File(dir,a.name).getPath(),container);
            int status=command.run("wine","msiexec","/i",msi,"/qn","/norestart");
            if (status!=0 || !a.installed(drive)) throw new IOException(a.label+" setup returned "+status+"; the runtime could not be verified.");
        }
    }

    static void fetch(File dir, String name, String base, String digest) throws IOException {
        File dest = GameImport.inside(dir, name);
        if (dest.isFile() && digest.equals(GameWinetricks.checksum(dest))) return;
        File part = File.createTempFile("setup-", ".part", dir);
        HttpsURLConnection conn = (HttpsURLConnection)new URL(base+name).openConnection();
        try {
            conn.setConnectTimeout(20000); conn.setReadTimeout(60000);
            if (conn.getResponseCode()!=200) throw new IOException("HTTP "+conn.getResponseCode());
            long limit=320L*1024*1024, size=conn.getContentLengthLong();
            if (size>limit || size>dir.getUsableSpace()) throw new IOException("Insufficient space or unexpected package size");
            try (InputStream in=conn.getInputStream(); OutputStream out=Files.newOutputStream(part.toPath())) {
                byte[] buf=new byte[65536]; long total=0; int n;
                while ((n=in.read(buf))!=-1) {
                    total+=n;
                    if(total>limit) throw new IOException("Unexpected package size");
                    out.write(buf,0,n);
                }
            }
            if (!digest.equals(GameWinetricks.checksum(part))) throw new IOException("Download checksum mismatch");
            Files.move(part.toPath(),dest.toPath(),StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (IOException e) { throw new IOException(name+" — "+e.getMessage(),e); }
        finally { conn.disconnect(); part.delete(); }
    }


    private static File work(File drive) { return new File(drive, "windows/temp/nth-runtimes"); }

    static File prepare(Context app, File drive) throws IOException {
        return prepare(app, drive, null);
    }

    static File prepare(Context app, File drive, File previousDrive) throws IOException {
        File tool = GameWinetricks.prepare(app);
        File dir = work(drive);
        Files.createDirectories(dir.toPath());
        File previous = previousDrive == null ? null : work(previousDrive);
        downloadWine(dir, drive, previous);
        fetchOrReuse(dir, previous, VC10, VC10_URL, VC10_SHA);
        File bin = tool.getParentFile();
        ProcessBuilder extract = new ProcessBuilder(new File(bin, "musl").toString(), "--library-path", bin.toString(),
                new File(bin, "cabextract.bin").toString(), "-q", "-F", "*vc_red.*", "-d", dir.toString(), new File(dir, VC10).toString());
        extract.redirectErrorStream(true).redirectOutput(new File("/dev/null"));
        try {
            if (extract.start().waitFor() != 0) throw new IOException("Could not extract the Visual C++ 2010 installer.");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("Windows setup interrupted", e);
        }
        if (!"9ecf3980b29c6aa20067f9f45c64b45ad310a3d83606cd9667895ad35f106e66".equals(GameWinetricks.checksum(new File(dir, "vc_red.msi")))
                || !"71c0acc75eecdf39051819dc7c26503583f6be6c43ab2c320853de15bece9978".equals(GameWinetricks.checksum(new File(dir, "vc_red.cab"))))
            throw new IOException("Visual C++ 2010 payload verification failed.");
        return tool;
    }

    public static void configure(GuestProgramLauncherComponent launcher, Context app, RootFS root,
                                 Container container, Consumer<String> stage) {
        File drive = new File(container.getRootDir(), ".wine/drive_c");
        File dir = work(drive);
        launcher.setPreparation(command -> {
            installWine(dir, drive, container, command, stage);
            stage.accept("Checking Microsoft Visual C++ 2010 x86…");
            int registered = command.run("wine", "reg", "query", VC10_KEY, "/v", "DisplayVersion", "/reg:32");
            if (registered != 0) {
                if (registered != 1) throw new IOException("Visual C++ 2010 registry check returned " + registered);
                stage.accept("Installing Microsoft Visual C++ 2010 x86…");
                int result = command.run("wine", "msiexec", "/i", "C:\\windows\\temp\\nth-runtimes\\vc_red.msi",
                        "ADDEPLOY=1", "/qn", "/norestart", "/L*v", "C:\\windows\\temp\\nth-vc2010.log");
                if (result != 0 || command.run("wine", "reg", "query", VC10_KEY, "/v", "DisplayVersion", "/reg:32") != 0)
                    throw new IOException("Visual C++ 2010 x86 setup returned " + result + ". Registration could not be verified.");
            }
            stage.accept("Preparing Microsoft Visual C++ 2015–2022…");
        }, 600);
        launcher.setHostTool(GameWinetricks.command(app, root, container.getRootDir()));
    }
}
