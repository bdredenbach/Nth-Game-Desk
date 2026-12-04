package com.winlator.games;

import android.content.Intent;
import com.winlator.container.Container;
import com.winlator.core.WineUtils;
import com.winlator.xenvironment.components.GuestProgramLauncherComponent;
import java.io.*;
import java.util.concurrent.TimeoutException;
import java.util.function.Consumer;

/** Keep EA's own bootstrapper responsible for its package cache, service and uninstall registration. */
public final class EaSetup {
    private static final String EA_MSI = "EAapp-13.841.0.6354-16945002.msi";
    private static final String EA_DIGEST = "700bb884ebc38b5cf5fe921e6bc862a885d5c58c6be12b5d37f25a8808744d91";
    private static final String EA_DIR = "https://origin-a.akamaihd.net/EA-Desktop-Client-Download/installer-releases/";
    private EaSetup() {}

    public static boolean matches(Intent intent) {
        String path = intent.getStringExtra("exec_path");
        return EaClient.ID.equals(intent.getStringExtra("nth_game_id")) && path != null
                && new File(path).getName().equalsIgnoreCase("EAappInstaller.exe");
    }

    static File download(File shelf, File drive) throws IOException {
        File exe = EaClient.download(shelf);
        File dir = exe.getParentFile();
        WindowsRuntimes.downloadWine(dir, drive);
        // Stage a matching payload only for the bootstrapper whose manifest we verified.
        if (GameWinetricks.checksum(exe).equals("9d3b76e5872ec4e2cb272c98a1f076abda7b2ae24aae4c2c267f5f2f6f7d87b1")) {
            File cache = new File(drive, "ProgramData/Package Cache/{C2622085-ABD2-49E5-8AB9-D3D6A642C091}v12.0.0.0/"+EA_MSI);
            if (!cache.isFile() || !EA_DIGEST.equals(GameWinetricks.checksum(cache))) WindowsRuntimes.fetch(dir, EA_MSI, EA_DIR, EA_DIGEST);
        }
        return exe;
    }

    public static void configure(GuestProgramLauncherComponent launcher, File exe, Container container, Consumer<String> stage) {
        File dir=exe.getParentFile(), drive=new File(container.getRootDir(), ".wine/drive_c");
        String log="C:\\windows\\temp\\EA_app_setup.log";
        // Let Wine persist its registry and stop installer-owned processes while X is still available.
        launcher.setGuestProgram(new String[]{"wineserver", "-w"}, dir, null);
        launcher.setPreparationOutput(line -> {
            String error = EaBrowserReport.xError(line);
            if (!error.isEmpty()) stage.accept(error);
        });
        launcher.setPreparation(command -> {
            WindowsRuntimes.installWine(dir, drive, container, command, stage);
            // A pre-provisioned drive can go straight from a cold Wine session to EA.
            // Bring up the same Installer service EA's bootstrapper uses to apply its MSI.
            stage.accept("Starting the Windows Installer service for EA…");
            int service = command.run("wine", "sc", "start", "msiserver");
            if (service != 0 && service != (1056 & 255))
                stage.accept("Windows Installer service start returned " + service + ".");
            stage.accept("Running EA’s installer on the Nth Games drive…");
            int status = command.run("wine", WineUtils.unixToDOSPath(exe.getPath(), container), "EAX_LAUNCH_CLIENT=0",
                    "IGNORE_INSTALLED=1", "/quiet", "/norestart", "/log", log);
            if (status != 0 || !installed(container))
                throw new IOException("EA installer returned Wine status " + status + ". Check EA → Last run.");
            stage.accept("EA installed. Saving the Windows drive and closing the setup session…");
            // Wine can return an X11 error while closing the installer's last window.
            // The bootstrapper has already succeeded. Let the server flush its hives
            // and wait for it to exit before handing the drive back to the shelf.
            command.run("wine", "wineboot", "--end-session", "--shutdown");
            command.run("wineserver", "-k");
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
