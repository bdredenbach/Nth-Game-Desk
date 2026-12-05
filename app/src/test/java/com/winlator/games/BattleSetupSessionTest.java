package com.winlator.games;

import com.winlator.container.Container;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.ArrayList;
import java.util.List;
import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@Config(sdk=35)
public class BattleSetupSessionTest {
    @Rule public TemporaryFolder folder = new TemporaryFolder();

    @Test public void battleMesaUsesEachHelpersArchitectureAndCleansOnlyItsOwnLinks() throws Exception {
        Path drive = folder.getRoot().toPath();
        Path client = Files.createDirectories(drive.resolve("Program Files (x86)/Battle.net"));
        Path browser = Files.createDirectory(client.resolve("Browser"));
        for (Path exe : new Path[]{client.resolve("Battle.net.exe"), browser.resolve("Browser.exe")}) {
            boolean x86 = exe.getParent().equals(client);
            java.nio.ByteBuffer pe = java.nio.ByteBuffer.allocate(128).order(java.nio.ByteOrder.LITTLE_ENDIAN);
            pe.putShort(0, (short)0x5a4d).putInt(60, 64).putInt(64, 0x4550)
                    .putShort(68, (short)(x86 ? 0x14c : 0x8664)).putShort(86, (short)2)
                    .putShort(88, (short)(x86 ? 0x10b : 0x20b));
            Files.write(exe, pe.array());
        }
        android.content.res.AssetManager assets = org.robolectric.RuntimeEnvironment.getApplication().getAssets();
        assertEquals(2, BattleMesa.configure(drive.toFile(), assets, true));
        assertTrue(client.resolve("libgallium_wgl.dll").toRealPath().toString().contains("/x86/"));
        assertTrue(browser.resolve("libgallium_wgl.dll").toRealPath().toString().contains("/x64/"));
        Path vendor = browser.resolve("opengl32.dll");
        Files.delete(vendor);
        Files.write(vendor, new byte[]{7});
        BattleMesa.configure(drive.toFile(), assets, false);
        assertArrayEquals(new byte[]{7}, Files.readAllBytes(vendor));
        assertFalse(Files.exists(client.resolve("opengl32.dll"), LinkOption.NOFOLLOW_LINKS));
        assertFalse(Files.exists(browser.resolve("libgallium_wgl.dll"), LinkOption.NOFOLLOW_LINKS));
    }

    @Test public void readPrimarySignInEvidenceEvenAfterDuplicateLaunches() throws Exception {
        Path drive = folder.getRoot().toPath();
        Path logs = Files.createDirectories(drive.resolve("users/" + com.winlator.xenvironment.RootFS.USER + "/AppData/Local/Battle.net/Logs"));
        java.util.Date start = java.util.Date.from(java.time.Instant.parse("2026-12-04T22:34:20Z"));
        String report = java.text.DateFormat.getDateTimeInstance().format(start) + "\ndevice\nRequested Battle.net Launcher.exe\n";
        String success = "UAuth: finished loading. statusCode=200 state=Login";
        Files.write(logs.resolve("battle.net-20261204T221000.000000.log"), success.getBytes(StandardCharsets.UTF_8));
        Path primary = logs.resolve("battle.net-20261204T223422.001500.log");
        Files.write(primary, "Loaded initial catalog\nprivate-account-marker".getBytes(StandardCharsets.UTF_8));
        Files.write(logs.resolve("battle.net-20261204T223533.000000.log"),
                "Leaving because another instance of battle.net is running".getBytes(StandardCharsets.UTF_8));
        Files.write(logs.resolve("libcef-20261204T223425.000000.log"),
                "eglInitialize SwANGLE failed".getBytes(StandardCharsets.UTF_8));
        String summary = BattleSignInLogs.report(report, drive.toFile());
        assertTrue(summary.contains("another copy"));
        assertTrue(summary.contains("startup catalog"));
        assertTrue(summary.contains("graphics context"));
        assertTrue(summary.contains("no confirmation"));
        assertFalse(summary.contains("private-account-marker"));
        Files.write(primary, success.getBytes(StandardCharsets.UTF_8), StandardOpenOption.APPEND);
        assertTrue(BattleSignInLogs.report(report, drive.toFile()).contains("HTTP 200"));
    }

    @Test public void switchingModesKeepsTheSoftwareDeviceLossSeparate() throws Exception {
        File drive = folder.getRoot();
        Path logs = Files.createDirectories(drive.toPath().resolve("users/" + com.winlator.xenvironment.RootFS.USER
                + "/AppData/Local/Battle.net/Logs"));
        String request = "\ndevice\nRequested Battle.net Launcher.exe\n";
        java.text.DateFormat dates = java.text.DateFormat.getDateTimeInstance();
        String software = dates.format(java.util.Date.from(java.time.Instant.parse("2026-12-05T01:12:27Z")))
                + request + "Requested software drawing for Battle.net";
        String regular = dates.format(java.util.Date.from(java.time.Instant.parse("2026-12-05T01:13:00Z"))) + request;
        Files.write(logs.resolve("libcef-20261205T011230.log"), "Internal Vulkan error (-4)".getBytes(StandardCharsets.UTF_8));
        android.content.Context app = org.robolectric.RuntimeEnvironment.getApplication();
        BattleSignInLogs.rememberSoftwareRun(app, drive, software);
        Files.write(logs.resolve("libcef-20261205T011302.log"), "Internal Vulkan error (-7)".getBytes(StandardCharsets.UTF_8));
        String result = BattleSignInLogs.shelfReport(app, drive, regular);
        int split = result.indexOf("Previous software sign-in");
        assertTrue(split > 0);
        assertTrue(result.substring(0, split).contains("unsupported Vulkan extension"));
        assertFalse(result.substring(0, split).contains("lost its Vulkan device"));
        assertTrue(result.substring(split).contains("lost its Vulkan device"));
        assertFalse(result.substring(split).contains("unsupported Vulkan extension"));
        assertFalse(BattleSignInLogs.shelfReport(app, folder.newFolder(), regular).contains("Previous software sign-in"));
    }

    @Test public void manualRelaunchCannotReplaceTheShelfsLoginResult() throws Exception {
        Path drive = folder.getRoot().toPath();
        Path logs = Files.createDirectories(drive.resolve("users/" + com.winlator.xenvironment.RootFS.USER + "/AppData/Local/Battle.net/Logs"));
        String started = java.text.DateFormat.getDateTimeInstance().format(
                java.util.Date.from(java.time.Instant.parse("2026-12-05T01:12:27Z")));
        String request = started + "\ndevice\nRequested Battle.net Launcher.exe\n";
        Files.write(logs.resolve("battle.net-20261205T011229.log"),
                ("UAuth: begin loading: private-url\nUAuth: finished loading. statusCode=503 state=Login")
                        .getBytes(StandardCharsets.UTF_8));
        Files.write(logs.resolve("battle.net-20261205T012130.log"),
                "UAuth: finished loading. statusCode=200 state=Login".getBytes(StandardCharsets.UTF_8));
        Files.write(logs.resolve("libcef-20261205T012131.log"),
                "Internal Vulkan error (-4)".getBytes(StandardCharsets.UTF_8));
        String result = BattleSignInLogs.report(request, drive.toFile());
        assertTrue(result.contains("began loading"));
        assertTrue(result.contains("status 503"));
        assertFalse(result.contains("private-url"));
        assertFalse(result.contains("HTTP 200"));
        assertFalse(result.contains("lost its Vulkan device"));
    }

    @Test public void openOnlyAfterCurrentSetupConfirmsDeliveryAndLauncherExists() throws Exception {
        Container container = new Container(2);
        container.setRootDir(folder.getRoot());
        Path drive = folder.getRoot().toPath().resolve(".wine/drive_c");
        Path logs = Files.createDirectories(drive.resolve("ProgramData/Battle.net/Setup/bna_2/Logs"));
        String complete = "Bootstrapper State: STATE_LAUNCH_CLIENT\nProgress zone changed to: ZONE_DONE\n";
        Files.write(logs.resolve("battle.net-setup-20261204T130000.log"), complete.getBytes(StandardCharsets.UTF_8));
        BattleSetupSession session = new BattleSetupSession(container);
        List<String> stages = new ArrayList<>();
        assertFalse(session.poll(container, stages::add, true));
        assertTrue(stages.isEmpty());
        Path live = logs.resolve("battle.net-setup-20261204T140000.log");
        Files.write(live, "Bootstrapper State: STATE_UPDATE_AGENT\nBLZBNTBTS00000028\nProgress zone changed to: ZONE_DONE\n".getBytes(StandardCharsets.UTF_8));
        assertFalse(session.poll(container, stages::add, true));
        assertTrue(stages.contains("Blizzard is updating its agent."));
        assertTrue(stages.contains("Blizzard setup reported BLZBNTBTS00000028."));
        Files.write(live, (complete + "Bootstrapper work completed. Shutting down.\n").getBytes(StandardCharsets.UTF_8), StandardOpenOption.APPEND);
        assertFalse(session.poll(container, stages::add, true));
        Path exe = drive.resolve("Program Files (x86)/Battle.net/Battle.net Launcher.exe");
        Files.createDirectories(exe.getParent());
        byte[] pe = new byte[1024];
        pe[0]='M'; pe[1]='Z'; pe[60]=(byte)128; pe[128]='P'; pe[129]='E';
        pe[132]=0x4c; pe[133]=1; pe[150]=2; pe[152]=0x0b; pe[153]=1;
        Files.write(exe, pe);
        assertTrue(session.poll(container, stages::add, false));
    }
}
