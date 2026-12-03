package com.winlator.games;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardOpenOption;
import java.util.Collections;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import static org.junit.Assert.*;

public class EaBrowserReportTest {
    @Rule public TemporaryFolder temp = new TemporaryFolder();
    private static final String OLD = "[1202/180507:ERROR:old_component.cc(7)] private old data\n";
    private static final String NEW = "[84:12:1202/182615.012:ERROR:gpu\\ipc\\gpu_process_host.cc:123] GPU process exited unexpectedly: exit_code=-11\n";
    private static final String CREDENTIAL = "https://example.test/?access_token=PRIVATE-USER-TOKEN";
    private static final String NET = "[1202/182616:WARNING:signin_request.cc(85)] " + CREDENTIAL + " net::ERR_NAME_NOT_RESOLVED\n";

    private File log() throws Exception {
        File log = new File(temp.getRoot(), "ProgramData/EA Desktop/Logs/cef.log");
        Files.createDirectories(log.getParentFile().toPath());
        return log;
    }

    @Test public void readsLegacyReportWithoutReplayingEaAndDropsMessageContents() throws Exception {
        Files.write(log().toPath(), (NEW + NET + NET + CREDENTIAL + "\n").getBytes(StandardCharsets.UTF_8));
        String report = EaBrowserReport.withSavedLog("EA run\n" + EaBrowserReport.CHANGED, temp.getRoot());
        assertTrue(report.contains("may include earlier launches"));
        assertTrue(report.contains("gpu_process_host.cc line 123 · GPU process exit code -11"));
        assertTrue(report.contains("signin_request.cc line 85 · ERR_NAME_NOT_RESOLVED"));
        assertEquals(2, report.split("signin_request", -1).length);
        assertFalse(report.contains("example.test"));
        assertFalse(report.contains("PRIVATE"));
        assertEquals("installer", EaBrowserReport.withSavedLog("installer", temp.getRoot()));
    }

    @Test public void scopesFreshEvidenceAndReadsReplacedFileFromTheBeginning() throws Exception {
        File file = log();
        Files.write(file.toPath(), OLD.getBytes(StandardCharsets.UTF_8));
        EaBrowserReport reader = new EaBrowserReport(temp.getRoot());
        assertEquals("", reader.freshDetails());
        Files.write(file.toPath(), NEW.getBytes(StandardCharsets.UTF_8), StandardOpenOption.APPEND);
        String fresh = reader.freshDetails();
        assertTrue(fresh.contains("GPU process exit code -11"));
        assertFalse(fresh.contains("old_component"));
        assertEquals(fresh, EaBrowserReport.withSavedLog(fresh, temp.getRoot()));
        reader = new EaBrowserReport(temp.getRoot());
        Files.write(file.toPath(), (NET + String.join("", Collections.nCopies(50, "x"))).getBytes(StandardCharsets.UTF_8));
        assertTrue(reader.freshDetails().contains("ERR_NAME_NOT_RESOLVED"));
        assertFalse(reader.freshDetails().contains("gpu_process_host"));
    }

    @Test public void readsBrowserConsoleAndX11MessagesWithoutUrls() throws Exception {
        String page = "[1202/182617:ERROR:CONSOLE(42)] Uncaught TypeError at " + CREDENTIAL;
        Files.write(log().toPath(), (page + "\n  Major opcode of failed request:  139 (RENDER)\n").getBytes(StandardCharsets.UTF_8));
        String saved = EaBrowserReport.withSavedLog(EaBrowserReport.CHANGED, temp.getRoot());
        assertTrue(saved.contains("page console line 42 · JavaScript TypeError"));
        assertTrue(saved.contains("X11 major opcode · 139 (RENDER)"));
        assertFalse(saved.contains("PRIVATE"));
    }

    @Test public void capturesOnlyTheTlsCodesFromTheSocketError() throws Exception {
        String prefix = "[1202/185549:ERROR:ssl_client_socket_impl.cc(882)] ";
        String raw = "handshake failed; returned -1, SSL error code 1, net_error -202";
        Files.write(log().toPath(), (prefix + raw + " " + CREDENTIAL).getBytes(StandardCharsets.UTF_8));
        String saved = EaBrowserReport.withSavedLog(EaBrowserReport.CHANGED, temp.getRoot());
        assertTrue(saved.contains("TLS handshake failed · SSL code 1 · Chromium net_error -202"));
        assertFalse(saved.contains("PRIVATE"));
        Files.write(log().toPath(), (prefix + "other error").getBytes(StandardCharsets.UTF_8));
        assertFalse(EaBrowserReport.withSavedLog(EaBrowserReport.CHANGED, temp.getRoot()).contains("TLS handshake failed"));
    }

    @Test public void handlesMissingAndLargeFiles() throws Exception {
        String last = EaBrowserReport.CHANGED;
        assertTrue(EaBrowserReport.withSavedLog(last, temp.getRoot()).contains("could not be read"));
        File file = log();
        Files.write(file.toPath(), (OLD + String.join("", Collections.nCopies(68000, "x")) + "\n" + NEW).getBytes(StandardCharsets.UTF_8));
        String saved = EaBrowserReport.withSavedLog(last, temp.getRoot());
        assertFalse(saved.contains("old_component"));
        assertTrue(saved.contains("GPU process exit code -11"));
        Files.write(file.toPath(), CREDENTIAL.getBytes(StandardCharsets.UTF_8));
        assertTrue(EaBrowserReport.withSavedLog(last, temp.getRoot()).contains("No recognized Chromium"));
    }

    @Test public void reportsOnlyX11ErrorAndRequestFields() {
        assertEquals("X11 error · BadMatch", EaBrowserReport.xError("X Error of failed request:  BadMatch (invalid parameter attributes)"));
        assertEquals("X11 major opcode · 139 (RENDER)", EaBrowserReport.xError("  Major opcode of failed request:  139 (RENDER)"));
        assertEquals("X11 minor opcode · 12", EaBrowserReport.xError("  Minor opcode of failed request:  12"));
        assertEquals("", EaBrowserReport.xError("  Serial number of failed request:  157"));
        assertEquals("", EaBrowserReport.xError("X connection to :0 broken (explicit kill or server shutdown)."));
    }
}
