package com.winlator.games;

import static org.junit.Assert.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public class EpicStartupLogsTest {
    @Rule public final TemporaryFolder temp = new TemporaryFolder();
    private static final long START = Instant.parse("2026-12-01T12:34:58Z").toEpochMilli();

    @Test public void correlatesLocalChromiumUtcEngineAndCrashFilesWithoutSharingPrivateText() throws Exception {
        Path drive = temp.newFolder().toPath(), saved = drive.resolve("users/xuser/AppData/Local/EpicGamesLauncher/Saved");
        Path logs = Files.createDirectories(saved.resolve("Logs"));
        Path engine = logs.resolve("EpicGamesLauncher-backup-1.log");
        Files.write(engine, ("[2026.12.01-12.34.57:999][  0]LogHttp: libcurl error: 60\n"
                + "[2026.12.01-12.35.01:030][  0]LogHttp: Retry 3 on https://account.epicgames.com/account/api/oauth/token?private-token\n"
                + "[2026.12.01-12.35.01:031][  0]LogHttp: libcurl error: 6\n"
                + "[2026.12.01-12.35.20:000][  0]LogHttp: libcurl error: 28").getBytes(StandardCharsets.UTF_8));
        Path cef = logs.resolve("cef3.log");
        Files.write(cef, ("[1130/073502.000:ERROR:browser.cc(1)] renderer process crashed\n"
                + "[1201/023504.000:ERROR:browser.cc(1)] net::ERR_CERT_DATE_INVALID\n"
                + "[100:124:1201/073503.530:ERROR:ssl_client_socket_impl.cc(960)] handshake failed; returned -1, SSL error code 1, net_error -202\n"
                + "[1201/073509.000:ERROR:gpu_process_host.cc(990)] GPU process exited unexpectedly: private-value\n"
                + "[1201/073516.000:ERROR:browser.cc(1)] net::ERR_NAME_NOT_RESOLVED at https://private.example\n").getBytes(StandardCharsets.UTF_8));
        Path xml = Files.createDirectories(saved.resolve("Crashes/UECC-Windows-1")).resolve("CrashContext.runtime-xml");
        Files.write(xml,"<FGenericCrashContext><ErrorMessage>EXCEPTION_ACCESS_VIOLATION reading private address</ErrorMessage></FGenericCrashContext>".getBytes(StandardCharsets.UTF_16LE));
        for (Path p : new Path[]{engine, cef, xml}) Files.setLastModifiedTime(p, FileTime.fromMillis(START + 19_000));
        String findings = EpicStartupLogs.inspect(drive.toFile(), START, START + 19_000, ZoneId.of("America/New_York"));
        assertTrue(findings, findings.contains("+3 s · Epic logged a request"));
        assertTrue(findings, findings.contains("curl code 6."));
        assertTrue(findings, findings.contains("+5 s · Browser TLS handshake failed with network code -202."));
        assertTrue(findings, findings.contains("GPU process failure."));
        assertTrue(findings, findings.contains("ERR_NAME_NOT_RESOLVED"));
        assertTrue(findings, findings.contains("Last browser error entry came from browser.cc line 1."));
        assertTrue(findings, findings.contains("+19 s · The crash report records an access violation."));
        assertFalse(findings.contains("ERR_CERT_DATE_INVALID")); assertFalse(findings.contains("60.")); assertFalse(findings.contains("28."));
        assertFalse(findings.contains("stopped unexpectedly")); assertFalse(findings.contains("private"));
        assertFalse(findings.contains("https://"));
    }

    @Test public void excludesSymlinksAndEntriesOutsideStartup() throws Exception {
        Path drive = temp.newFolder().toPath(), logs = Files.createDirectories(drive.resolve("users/xuser/AppData/Local/EpicGamesLauncher/Saved/Logs"));
        Path other = temp.newFile().toPath();
        Files.write(other, "[2026.12.01-12.35.00:000]LogHttp: libcurl error: 6".getBytes(StandardCharsets.UTF_8));
        Files.setLastModifiedTime(other, FileTime.fromMillis(START + 2_000));
        Files.createSymbolicLink(logs.resolve("EpicGamesLauncher.log"), other);
        Files.write(logs.resolve("cef3.log"), "[1201/123700.000:ERROR:x.cc(1)] GPU process launch failed".getBytes(StandardCharsets.UTF_8));
        String findings = EpicStartupLogs.inspect(drive.toFile(), START, START + 5 * 60_000, ZoneOffset.UTC);
        assertTrue(findings.contains("launcher log entries not found, browser log entries not found."));
        assertFalse(findings.contains("curl code")); assertFalse(findings.contains("GPU process failure."));
    }
}
