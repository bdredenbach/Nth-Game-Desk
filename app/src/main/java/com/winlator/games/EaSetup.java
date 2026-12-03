package com.winlator.games;

import android.content.Intent;
import com.winlator.container.Container;
import com.winlator.core.WineUtils;
import com.winlator.xenvironment.components.GuestProgramLauncherComponent;
import java.io.*;
import java.net.URL;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.concurrent.TimeoutException;
import java.util.function.Consumer;
import javax.net.ssl.HttpsURLConnection;

/** Keep EA's own bootstrapper responsible for its package cache, service and uninstall registration. */
public final class EaSetup {
    private static final String MONO = "wine-mono-10.1.0-x86.msi";
    private static final String GECKO = "wine-gecko-2.47.4-";
    private static final String EA_MSI = "EAapp-13.841.0.6354-16945002.msi";
    private static final String EA_DIGEST = "700bb884ebc38b5cf5fe921e6bc862a885d5c58c6be12b5d37f25a8808744d91";
    private static final String EA_DIR = "https://origin-a.akamaihd.net/EA-Desktop-Client-Download/installer-releases/";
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
    private EaSetup() {}

    public static boolean matches(Intent intent) {
        String path = intent.getStringExtra("exec_path");
        return EaClient.ID.equals(intent.getStringExtra("nth_game_id")) && path != null
                && new File(path).getName().equalsIgnoreCase("EAappInstaller.exe");
    }

    static File download(File shelf, File drive) throws IOException {
        File exe = EaClient.download(shelf);
        File dir = exe.getParentFile();
        for (Addon a : Addon.values()) {
            if (!a.installed(drive)) fetch(dir, a.name, a.base, a.digest);
        }
        // Stage a matching payload only for the bootstrapper whose manifest we verified.
        if (GameWinetricks.checksum(exe).equals("9d3b76e5872ec4e2cb272c98a1f076abda7b2ae24aae4c2c267f5f2f6f7d87b1")) {
            File cache = new File(drive, "ProgramData/Package Cache/{C2622085-ABD2-49E5-8AB9-D3D6A642C091}v12.0.0.0/"+EA_MSI);
            if (!cache.isFile() || !EA_DIGEST.equals(GameWinetricks.checksum(cache))) fetch(dir, EA_MSI, EA_DIR, EA_DIGEST);
        }
        return exe;
    }

    private static void fetch(File dir, String name, String base, String digest) throws IOException {
        File dest = GameImport.inside(dir, name);
        if (dest.isFile() && digest.equals(GameWinetricks.checksum(dest))) return;
        File part = File.createTempFile("ea-", ".part", dir);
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

    public static void configure(GuestProgramLauncherComponent launcher, File exe, Container container, Consumer<String> stage) {
        File dir=exe.getParentFile(), drive=new File(container.getRootDir(), ".wine/drive_c");
        String log="C:\\windows\\temp\\EA_app_setup.log";
        // Let Wine persist its registry and stop installer-owned processes while X is still available.
        launcher.setGuestProgram(new String[]{"wine", "wineboot", "--end-session", "--shutdown"}, dir, null);
        launcher.setPreparation(command -> {
            for (Addon a : Addon.values()) {
                if (a.installed(drive)) continue;
                stage.accept("Installing "+a.label+"…");
                String msi=WineUtils.unixToDOSPath(new File(dir,a.name).getPath(),container);
                int status=command.run("wine","msiexec","/i",msi,"/qn","/norestart");
                if (status!=0 || !a.installed(drive)) throw new IOException(a.label+" setup returned "+status+"; the runtime could not be verified.");
            }
            stage.accept("Running EA’s installer on the Nth Games drive…");
            int status = command.run("wine", WineUtils.unixToDOSPath(exe.getPath(), container), "EAX_LAUNCH_CLIENT=0",
                    "IGNORE_INSTALLED=1", "/quiet", "/norestart", "/log", log);
            if (status != 0 || !installed(container))
                throw new IOException("EA installer returned Wine status " + status + ". Check EA → Last run.");
            stage.accept("EA installed. Saving the Windows drive and closing the setup session…");
        }, 600);
    }

    public static void prepareService(GuestProgramLauncherComponent.CommandRunner command,
                                      Container container, File client, Consumer<String> stage)
            throws IOException, InterruptedException, TimeoutException {
        String service = "EABackgroundService";
        int query = command.run("wine", "sc", "query", service);
        stage.accept("EA background service check returned Wine status " + query + ".");
        // Wine passes the low byte of the Win32 exit code to the Android process.
        if (query == (1060 & 255)) {
            File binary = new File(client.getParentFile(), service + ".exe");
            if (!binary.isFile() || !GameWinetricks.checksum(binary).equals(
                    "d333b9816d6c92290ea1c8ffb5223e640ac48cab46b7a38838654bfae13ed1ed")) {
                stage.accept("EA’s background service is missing. EA will handle repair for this client version.");
                return;
            }
            // ServiceInstall row in EA's 13.841 MSI: interactive own process, demand start,
            // LocalSystem, -start argument. Leave any existing registration in EA's control.
            String image = "\"" + WineUtils.unixToDOSPath(binary.getPath(), container) + "\" -start";
            int create = command.run("wine", "sc", "create", service, "binPath=", image,
                    "type=", "own", "type=", "interact", "start=", "demand");
            stage.accept("Restoring EA’s missing service registration returned Wine status " + create + ".");
            if (create != 0 && create != (1073 & 255)) return;
        } else if (query != 0) return;
        int start = command.run("wine", "sc", "start", service);
        if (start == 0 || start == (1056 & 255))
            stage.accept("EA background service started or was already running.");
        else stage.accept("Starting EA’s background service returned Wine status " + start + ".");
    }

    public static boolean installed(Container container) {
        return EaClient.installed(new File(container.getRootDir(), ".wine/drive_c"))!=null;
    }
}
