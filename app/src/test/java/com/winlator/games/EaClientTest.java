package com.winlator.games;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import static org.junit.Assert.*;

public class EaClientTest {
    @Rule public TemporaryFolder temp = new TemporaryFolder();

    private static byte[] exe() {
        ByteBuffer data = ByteBuffer.allocate(256).order(ByteOrder.LITTLE_ENDIAN);
        data.putShort(0, (short) 0x5a4d);
        data.putInt(60, 128);
        data.putInt(128, 0x4550);
        data.putShort(132, (short) 0x8664);
        data.putShort(150, (short) 2);
        data.putShort(152, (short) 0x20b);
        return data.array();
    }

    @Test public void interruptedOrInvalidDownloadKeepsPreviousInstaller() throws Exception {
        File shelf = temp.newFolder();
        byte[] bytes = exe();
        File installer = EaClient.save(shelf, new ByteArrayInputStream(bytes), -1);
        assertEquals("EAappInstaller.exe", installer.getName());
        assertThrows(IOException.class, () -> EaClient.save(shelf, new ByteArrayInputStream(bytes), bytes.length + 1));
        assertThrows(IOException.class, () -> EaClient.save(shelf, new ByteArrayInputStream(new byte[40]), 40));
        assertArrayEquals(bytes, Files.readAllBytes(installer.toPath()));
        assertArrayEquals(new String[]{"EAappInstaller.exe"}, installer.getParentFile().list());
    }

    @Test public void detectsTheClientAfterSetupAndPrefersDesktopOverBootstrapper() throws Exception {
        File drive = temp.newFolder();
        assertNull(EaClient.installed(drive));
        File folder = new File(drive, "Program Files/Electronic Arts/EA Desktop/EA Desktop");
        Files.createDirectories(folder.toPath());
        File desktop = new File(folder, "EADesktop.exe");
        File launcher = new File(folder, "EALauncher.exe");
        Files.write(desktop.toPath(), new byte[0]);
        Files.write(launcher.toPath(), exe());
        assertEquals(launcher, EaClient.installed(drive));
        Files.write(desktop.toPath(), exe());
        assertEquals(desktop, EaClient.installed(drive));
    }

    @Test public void findsAlternateProgramFilesFolderAndIgnoresAnInstallerAlone() throws Exception {
        File drive = temp.newFolder();
        EaClient.save(drive, new ByteArrayInputStream(exe()), -1);
        assertNull(EaClient.installed(drive));
        File desktop = new File(drive, "Program Files (x86)/Electronic Arts/EA Desktop/EA Desktop/EADesktop.exe");
        Files.createDirectories(desktop.getParentFile().toPath());
        Files.write(desktop.toPath(), exe());
        assertEquals(desktop, EaClient.installed(drive));
    }
}
