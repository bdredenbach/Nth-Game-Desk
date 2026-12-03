package com.winlator.games;

import java.io.File;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.text.DateFormat;
import java.util.Date;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import static org.junit.Assert.*;

public class EaInstallReportTest {
    @Rule public TemporaryFolder drive = new TemporaryFolder();
    private final long start = System.currentTimeMillis() - 60000;
    private String report(String exe) {
        return DateFormat.getDateTimeInstance().format(new Date(start)) + "\nPixel 10 · Android 17 · 4096-byte pages\nRequested " + exe;
    }
    private File log(String path, String contents, Charset encoding) throws Exception {
        File file = new File(drive.getRoot(), path);
        Files.createDirectories(file.getParentFile().toPath());
        Files.write(file.toPath(), contents.getBytes(encoding));
        return file;
    }

    @Test public void readsTheFailedRunFromAnOlderApkAndSeparatesRollbackFromSetup() throws Exception {
        log("users/xuser/AppData/Local/Temp/EA_app_20261202215037.log",
                "Command Line: private user token\nApplied execute package: VC_redist.x64, result: 0x80070643, restart: None\n"
                + "Error 0x80070643: Failed to install MSI package.\nApplied execute package: SomethingPrivate, result: 0x0, restart: None",
                StandardCharsets.UTF_8);
        log("windows/temp/EA_app_20261202215037_000_EAapp.msi.log",
                "\ufeffCustomAction ConfigureService returned actual error code 1920\r\nAction ended 21:51:02: InstallFinalize. Return value 3.",
                StandardCharsets.UTF_16LE);
        log("windows/temp/EA_app_20261202215037_EAapp.msi_rollback.log","Error 1712. private",StandardCharsets.UTF_8);
        String details = EaBrowserReport.withSavedLog(report("EAappInstaller.exe"), drive.getRoot());
        assertTrue(details.contains("Matching saved setup logs: 3"));
        assertTrue(details.contains("Visual C++ package (execute) returned 0x80070643"));
        assertTrue(details.contains("ConfigureService returned 1920"));
        assertTrue(details.contains("InstallFinalize failed (return value 3)"));
        assertTrue(details.contains("Rollback · Installer error 1712"));
        assertFalse(details.contains("private"));
        assertFalse(details.contains("SomethingPrivate"));
        assertFalse(details.contains("windows/temp"));
    }

    @Test public void ignoresOlderLogsOtherProductsRuntimeLogsAndLinksOutsideDrive() throws Exception {
        String error = "Error 1920. service failed";
        File old = log("windows/temp/EA_Desktop_20261201.log", error, StandardCharsets.UTF_8);
        assertTrue(old.setLastModified(start - 60000));
        log("windows/temp/MSI99.log", "Product: Other\n" + error, StandardCharsets.UTF_8);
        log("ProgramData/EA Desktop/Logs/EADesktop.log", error, StandardCharsets.UTF_8);
        File external = File.createTempFile("ea-test-outside", ".log");
        try {
            Files.write(external.toPath(), error.getBytes(StandardCharsets.UTF_8));
            Files.createSymbolicLink(new File(drive.getRoot(), "windows/temp/EAappInstaller.log").toPath(), external.toPath());
            String details = EaBrowserReport.withSavedLog(report("EAappInstaller.exe"), drive.getRoot());
            assertTrue(details.contains("No matching saved EA setup log"));
            assertFalse(details.contains("1920"));
        } finally { Files.deleteIfExists(external.toPath()); }

        String launcher = report("EADesktop.exe");
        assertEquals(launcher, EaBrowserReport.withSavedLog(launcher, drive.getRoot()));
        assertEquals("Requested EAappInstaller.exe", EaBrowserReport.withSavedLog("Requested EAappInstaller.exe", drive.getRoot()));
    }

    @Test public void recognizesAnEaMsiWithGenericNameAndReadsPastALargeUtf16Body() throws Exception {
        StringBuilder text = new StringBuilder("MSI (s): ProductName = EA app\r\n");
        for (int i = 0; i < 20000; i++) text.append("installer progress\r\n");
        text.append("Action ended 21:52:01: StartServices. Return value 3.");
        log("users/xuser/Temp/MSI0007.LOG",text.toString(),StandardCharsets.UTF_16LE);
        String details = EaBrowserReport.withSavedLog(report("EAappInstaller.exe"), drive.getRoot());
        assertTrue(details.contains("StartServices failed"));
        assertTrue(details.contains("Matching saved setup logs: 1"));
    }
}
