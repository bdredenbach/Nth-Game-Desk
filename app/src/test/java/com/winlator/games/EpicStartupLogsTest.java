package com.winlator.games;

import static org.junit.Assert.*;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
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

    @Test public void extractsCrashFieldsAndTheFlaggedThreadWithoutCopyingXmlOrChromiumText() throws Exception {
        Path drive = temp.newFolder().toPath(), saved = drive.resolve("users/xuser/AppData/Local/EpicGamesLauncher/Saved");
        Path xml = Files.createDirectories(saved.resolve("Crashes/UECC-Windows-current")).resolve("CrashContext.runtime-xml");
        String body = "<FGenericCrashContext><RuntimeProperties><CrashType>Assert</CrashType><IsAssert>true</IsAssert>"
                + "<ExecutableName>EpicGamesLauncher</ExecutableName><LoginId>private-account</LoginId>"
                + "<ErrorMessage>Assertion failed: private-expression [File:C:\\private\\SlateD3DRenderer.cpp] [Line: 219] "
                + "D3D11 Error: 0x80070057</ErrorMessage><Threads>"
                + "<Thread><CallStack>wined3d 0x12345678 + 111</CallStack><IsCrashed>false</IsCrashed><ThreadName>RHIThread</ThreadName></Thread>"
                + "<Thread><CallStack>private-name 0x77777777 + 111 libcef 0x87654321 + 22a EpicGamesLauncher 0x58754321 + 1234</CallStack>"
                + "<IsCrashed>true</IsCrashed><ThreadName>GameThread</ThreadName></Thread></Threads></RuntimeProperties>"
                + "<GameData><ErrorMessage>EXCEPTION_ACCESS_VIOLATION</ErrorMessage></GameData></FGenericCrashContext>";
        Files.write(xml, ("\ufeff" + body).getBytes(StandardCharsets.UTF_16LE));
        Files.setLastModifiedTime(xml, FileTime.fromMillis(START + 11_000));
        Path cef = Files.createDirectories(saved.resolve("Logs")).resolve("cef3.log");
        Files.write(cef, "[1201/123503.000:ERROR:network_change_notifier_win.cc(228)] WSALookupServiceBegin failed with: 0 private".getBytes(StandardCharsets.UTF_8));
        Files.setLastModifiedTime(cef, FileTime.fromMillis(START + 5_000));
        String findings = EpicStartupLogs.inspect(drive.toFile(), START, START + 20_000, ZoneOffset.UTC);
        assertTrue(findings, findings.contains("connection-type check reported Winsock code 0."));
        assertTrue(findings, findings.contains("+11 s · Unreal report type · Assert."));
        assertTrue(findings, findings.contains("Unreal report process · EpicGamesLauncher."));
        assertTrue(findings, findings.contains("Unreal error code · 0x80070057."));
        assertTrue(findings, findings.contains("Unreal source · SlateD3DRenderer.cpp line 219."));
        assertTrue(findings, findings.contains("GameThread as the crashed thread."));
        assertTrue(findings, findings.contains("libcef+0x22a → EpicGamesLauncher+0x1234"));
        assertTrue(findings, findings.contains("No companion Windows minidump was found."));
        for (String excluded : new String[]{"RHIThread","87654321","wined3d","private","access violation"}) assertFalse(findings, findings.contains(excluded));
    }

    @Test public void readsExceptionStreamAndMatchingModuleWithoutSharingMemoryOrPaths() throws Exception {
        Path dir = temp.newFolder().toPath(), dump = dir.resolve("UE4Minidump.dmp");
        ByteBuffer data = ByteBuffer.allocate(480).order(ByteOrder.LITTLE_ENDIAN);
        data.putInt(0, 0x504d444d).putInt(4, 0xa793).putInt(8, 2).putInt(12, 32).putInt(20, (int)(START / 1000));
        data.position(32);
        data.putInt(4).putInt(112).putInt(64).putInt(6).putInt(168).putInt(192);
        data.putInt(64, 1).putLong(68, 0x7ff000000000L).putInt(76, 0x10000).putInt(88, 384);
        data.putInt(200, 0xc0000005).putLong(216, 0x7ff000000abcL).putInt(224, 2).putLong(232, 1);
        byte[] path = "C:\\private-user\\libcef.dll".getBytes(StandardCharsets.UTF_16LE);
        data.position(384); data.putInt(path.length).put(path);
        Files.write(dump, data.array());
        assertEquals("Windows minidump exception · 0xC0000005 (write access violation) in libcef.dll+0xabc.",
                EpicMinidump.fromCrashFolder(dir.toFile(), START + 11_000));
        assertTrue(EpicMinidump.fromCrashFolder(dir.toFile(), START + 500_000).startsWith("No matching"));
        data.putInt(88, -8);
        Files.write(dump, data.array());
        assertEquals("Windows minidump exception · 0xC0000005 (write access violation).", EpicMinidump.fromCrashFolder(dir.toFile(), START));
        data.putInt(52, -5);
        Files.write(dump, data.array());
        assertTrue(EpicMinidump.fromCrashFolder(dir.toFile(), START).startsWith("No matching"));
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
