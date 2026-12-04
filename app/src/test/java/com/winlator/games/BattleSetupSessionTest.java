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
