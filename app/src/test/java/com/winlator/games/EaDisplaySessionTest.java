package com.winlator.games;

import android.content.Context;
import android.content.Intent;
import com.winlator.XServerDisplayActivity;
import com.winlator.core.EnvVars;
import com.winlator.xserver.Window;
import java.io.File;
import com.winlator.core.Bitmask;
import com.winlator.xserver.EventListener;
import com.winlator.xserver.events.Event;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.nio.file.Files;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
public class EaDisplaySessionTest {
    @Rule public TemporaryFolder temp = new TemporaryFolder();

    private Intent launch(String id, String file) {
        return new Intent().putExtra("nth_game_id", id).putExtra("nth_game", true)
                .putExtra("exec_path", "/drive_c/EA Desktop/" + file);
    }

    @Test public void limitsSoftwareDrawingToInstalledEaLaunches() {
        assertTrue(EaDisplaySession.isInstalledLauncher(launch(EaClient.ID, "EADesktop.exe")));
        assertTrue(EaDisplaySession.isInstalledLauncher(launch(EaClient.ID, "ealauncher.EXE")));
        assertFalse(EaDisplaySession.isInstalledLauncher(launch(EaClient.ID, "EAappInstaller.exe")));
        assertFalse(EaDisplaySession.isInstalledLauncher(launch("steam-client", "Steam.exe")));
        assertFalse(EaDisplaySession.isInstalledLauncher(launch("epic-client", "EpicGamesLauncher.exe")));
        assertFalse(EaDisplaySession.isInstalledLauncher(launch("imported-title", "EADesktop.exe")));
        assertFalse(EaDisplaySession.isInstalledLauncher(launch(EaClient.ID, "EADesktop.exe").putExtra("nth_installer", true)));
        EnvVars env = new EnvVars();
        env.put("EXTRA_EXEC_ARGS", "--existing");
        EaDisplaySession.configure(env);
        assertEquals("--existing --disable-gpu --disable-direct-composition", env.get("EXTRA_EXEC_ARGS"));
        assertEquals("--disable-gpu --disable-direct-composition", env.get("QTWEBENGINE_CHROMIUM_FLAGS"));
        assertEquals("software", env.get("QT_QUICK_BACKEND"));
    }

    @Test public void networkChecksUseOnlyTheInstalledEaSession() {
        XServerDisplayActivity display = Robolectric.buildActivity(XServerDisplayActivity.class).get();
        display.setIntent(launch(EaClient.ID, "EAappInstaller.exe"));
        assertNull(EaDisplaySession.networkReporter(display));
        display.setIntent(launch("epic-client", "EpicGamesLauncher.exe"));
        assertNull(EaDisplaySession.networkReporter(display));
        display.setIntent(launch(EaClient.ID, "EADesktop.exe"));
        LastRun.begin(display, EaClient.ID, "EADesktop.exe");
        EaDisplaySession.networkReporter(display).accept("EA network test");
        assertTrue(LastRun.read(display, EaClient.ID).contains("EA network test"));
        assertNull(EaDisplaySession.networkReporter(display.getApplicationContext()));
    }

    private Window window(String cls, int width, Window parent) {
        return new Window(1, null, 0, 0, width, 480, null) {
            @Override public String getClassName() { return cls; }
            @Override public String getName() { return ""; }
            @Override public Window getParent() { return parent; }
            @Override public boolean isRenderable() { return true; }
            @Override public MapState getMapState() { return MapState.VIEWABLE; }
        };
    }

    @Test public void recognizesEaBelowExplorerAndIgnoresOtherWindows() {
        Window explorer = window("explorer.exe", 1024, null);
        explorer.addChild(window("Other.exe", 640, explorer));
        assertFalse(EaDisplaySession.hasVisibleLauncher(explorer));
        explorer.addChild(window("EADesktop.exe", 480, explorer));
        assertTrue(EaDisplaySession.hasVisibleLauncher(explorer));
    }

    @Test public void keepsDisplayThroughWindowReplacementAndCancelsOnUserExit() throws Exception {
        Context app = RuntimeEnvironment.getApplication();
        LastRun.begin(app, EaClient.ID, "EADesktop.exe");
        EaDisplaySession session = new EaDisplaySession(app, temp.newFolder());
        AtomicInteger polls = new AtomicInteger();
        assertTrue(session.awaitLauncherClose(() -> {
            int sample = polls.getAndIncrement();
            return sample == 0 || sample == 2;
        }, 500, 1));
        assertTrue(polls.get() >= 4);
        String report = LastRun.read(app, EaClient.ID);
        assertEquals(2, report.split("Kept the Windows display open", -1).length);
        assertTrue(report.contains("No EA launcher window remained mapped"));
        assertFalse(session.awaitLauncherClose(() -> {
            session.finish();
            return false;
        }, 3000, 250));
    }

    @Test @org.robolectric.annotation.Config(sdk = 35)
    public void recoversEaExitEvenIfAnotherGameStartsFirst() {
        Context app = RuntimeEnvironment.getApplication();
        LastRun.begin(app, EaClient.ID, "EADesktop.exe");
        app.getSharedPreferences("last-runs", Context.MODE_PRIVATE).edit().putInt("pid", 1234567).commit();
        LastRun.begin(app, "another-game", "another.exe");
        assertTrue(LastRun.read(app, EaClient.ID).contains("no matching exit reason"));
        assertTrue(LastRun.isPending(app, "another-game"));
    }

    @Test public void reportsTheEaWindowAndChildRepaintAfterExplorerOnce() throws Exception {
        Context app = RuntimeEnvironment.getApplication();
        LastRun.begin(app, EaClient.ID, "EADesktop.exe");
        EaDisplaySession session = new EaDisplaySession(app, temp.newFolder());
        session.observe(window("explorer.exe", 1024, null), true);
        session.observe(window("EADesktop.exe", 10, null), true);
        assertFalse(LastRun.read(app, EaClient.ID).contains("EA launcher window detected"));
        Window desktop = window("EADesktop.exe", 640, null);
        session.observe(desktop, false);
        session.observe(window("", 400, desktop), true);
        session.observe(desktop, true);
        session.call("X Error of failed request:  BadMatch (invalid parameter attributes)");
        session.call("X Error of failed request:  BadMatch (invalid parameter attributes)");
        for (int i = 0; i < 8; i++) session.call("X connection to :0 broken");
        session.finish();
        String report = LastRun.read(app, EaClient.ID);
        assertEquals(2, report.split("EA launcher window detected", -1).length);
        assertEquals(2, report.split("received a content update", -1).length);
        assertFalse(report.contains("ended before"));
        assertEquals(2, report.split("X11 error · BadMatch", -1).length);
    }

    @Test public void targetsVisibleEaRepaintSubscribersAndOnlyCountsFreshDrawingOnThem() throws Exception {
        Context app = RuntimeEnvironment.getApplication();
        LastRun.begin(app, EaClient.ID, "EADesktop.exe");
        EaDisplaySession session = new EaDisplaySession(app, temp.newFolder());
        Window root = window("explorer.exe", 1024, null);
        Window ea = window("EADesktop.exe", 480, root);
        Window browser = window("", 480, ea);
        Window hidden = window("", 480, ea);
        Window other = window("Other.exe", 480, root);
        root.addChild(ea);
        root.addChild(other);
        ea.addChild(browser);
        ea.addChild(hidden);
        List<Window> exposed = new ArrayList<>();
        for (Window candidate : new Window[]{root, ea, browser, hidden, other}) {
            candidate.attributes.setMapped(candidate != hidden);
            if (candidate == ea) continue;
            candidate.addEventListener(new EventListener(null, new Bitmask(Event.EXPOSURE)) {
                @Override public void sendEvent(Event event) { exposed.add(candidate); }
            });
        }
        session.observe(browser, true);
        session.requestRedraw(root);
        assertEquals(Collections.singletonList(browser), exposed);
        session.observe(other, true);
        session.observe(browser, false);
        assertFalse(LastRun.read(app, EaClient.ID).contains("fresh drawing after"));
        session.observe(browser, true);
        session.observe(browser, true);
        assertEquals(2, LastRun.read(app, EaClient.ID).split("fresh drawing after", -1).length);
        session.requestRedraw(root);
        session.finish();
        assertTrue(LastRun.read(app, EaClient.ID).contains("ended without fresh drawing"));
    }

    @Test public void distinguishesFreshBrowserEvidenceFromOldLogs() throws Exception {
        File drive = temp.newFolder();
        File log = new File(drive, "ProgramData/EA Desktop/Logs/cef.log");
        Files.createDirectories(log.getParentFile().toPath());
        Files.write(log.toPath(), new byte[]{1});
        Context app = RuntimeEnvironment.getApplication();
        LastRun.begin(app, EaClient.ID, "EADesktop.exe");
        EaDisplaySession first = new EaDisplaySession(app, drive);
        first.finish();
        assertFalse(LastRun.read(app, EaClient.ID).contains("browser log changed"));
        EaDisplaySession second = new EaDisplaySession(app, drive);
        Files.write(log.toPath(), new byte[]{2, 3});
        second.finish();
        second.finish();
        String report = LastRun.read(app, EaClient.ID);
        assertTrue(report.contains("ended before Game Desk recognized"));
        assertEquals(2, report.split("browser log changed", -1).length);
    }
}
