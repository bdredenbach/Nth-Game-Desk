package com.winlator.games;

import android.app.Application;
import android.content.ClipData;
import android.content.Context;
import android.net.Uri;
import androidx.core.content.FileProvider;
import android.content.Intent;
import android.content.pm.ShortcutInfo;
import android.content.pm.ShortcutManager;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import com.winlator.core.EnvVars;
import com.winlator.MainActivity;
import com.winlator.R;
import com.winlator.XServerDisplayActivity;
import com.winlator.xenvironment.RootFS;
import com.winlator.xenvironment.RootFSInstaller;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import java.io.*;
import java.nio.file.Files;
import java.util.zip.*;
import static org.junit.Assert.*;
import static org.robolectric.Shadows.shadowOf;

@RunWith(RobolectricTestRunner.class)
@Config(sdk={28,35}, qualifiers="en")
public class LibraryLaunchTest {
    private static MainActivity home() {
        Application app=RuntimeEnvironment.getApplication();
        RootFS.find(app).createRFSVersionFile(RootFSInstaller.LATEST_VERSION);
        MainActivity activity=Robolectric.buildActivity(MainActivity.class).setup().get();
        activity.getSupportFragmentManager().executePendingTransactions();
        return activity;
    }

    private static File seed(String fileName,byte[] bytes) throws IOException {
        return seed(fileName, new ByteArrayInputStream(bytes));
    }

    private static File seed(String fileName, InputStream input) throws IOException {
        Context app=RuntimeEnvironment.getApplication();
        File shelf=new File(app.getFilesDir(),"game-library");
        GameImport.fromStream(shelf,fileName,input);
        return createContainer(app, shelf);
    }

    private static File createContainer(Context app, File shelf) throws IOException {
        File container=new File(RootFS.find(app).getRootDir(),"home/xuser-1");
        Files.createDirectories(container.toPath());
        Files.write(new File(container,".container").toPath(), ("{\"id\":1,\"name\":\"Nth Games\",\"drives\":\"G:"+shelf.getCanonicalPath()+"\"}").getBytes("UTF-8"));
        app.getSharedPreferences("games",Context.MODE_PRIVATE).edit().putInt("container",1).commit();
        return new File(container,".wine/drive_c");
    }

    private static Button button(View view,String label) {
        if (view instanceof Button && label.contentEquals(((Button)view).getText())) return (Button)view;
        if (view instanceof ViewGroup) {
            ViewGroup group=(ViewGroup)view;
            for (int i=0;i<group.getChildCount();i++) {
                Button match=button(group.getChildAt(i),label);
                if (match!=null) return match;
            }
        }
        return null;
    }
    private static Intent tap(MainActivity act,String label) {
        Button b=button(act.getWindow().getDecorView(),label);
        assertNotNull(label,b);
        b.performClick();
        return shadowOf(act).getNextStartedActivity();
    }

    private static String windowsCommand(Intent intent) throws Exception {
        XServerDisplayActivity display=Robolectric.buildActivity(XServerDisplayActivity.class,intent).get();
        com.winlator.container.Container c=new com.winlator.container.ContainerManager(RuntimeEnvironment.getApplication()).getContainerById(1);
        java.lang.reflect.Field container=XServerDisplayActivity.class.getDeclaredField("container");
        container.setAccessible(true);
        container.set(display,c);
        java.lang.reflect.Method command=XServerDisplayActivity.class.getDeclaredMethod("getWineStartCommand");
        command.setAccessible(true);
        return (String)command.invoke(display);
    }

    @Test public void bundledProfilesLoadInControllerEditor() {
        MainActivity act=home();
        com.winlator.inputcontrols.InputControlsManager manager=new com.winlator.inputcontrols.InputControlsManager(act);
        for (int id:new int[]{5,6}) {
            com.winlator.inputcontrols.ControlsProfile profile=manager.getProfile(id);
            assertNotNull(profile);
            com.winlator.widget.InputControlsView view=new com.winlator.widget.InputControlsView(act);
            view.setEditMode(true);
            view.layout(0,0,1080,600);
            profile.loadElements(view);
            assertEquals(id==5 ? 9 : 8,profile.getElements().size());
        }
    }
    @Test public void reportsAnInterruptedLaunchOnceAndKeepsACopy() {
        Context app = RuntimeEnvironment.getApplication();
        LastRun.begin(app, "demo", "example.exe");
        assertNull(LastRun.takeFailure(app));
        app.getSharedPreferences("last-runs", Context.MODE_PRIVATE).edit().putInt("pid", 888).commit();
        assertTrue(LastRun.takeFailure(app).contains("example.exe"));
        assertNull(LastRun.takeFailure(app));
        LastRun.begin(app, "demo", "example.exe");
        LastRun.fail(app, "demo", "Wine stopped with status 127");
        assertTrue(LastRun.takeFailure(app).contains("status 127"));
        assertTrue(LastRun.read(app, "demo").contains("status 127"));
        LastRun.begin(app, "demo", "example.exe");
        LastRun.clearPending(app, "demo");
        assertNull(LastRun.takeFailure(app));
    }

    @Test public void epicReportsProcessLossAfterTheFirstWindowAndClearsOnNormalExit() {
        Context app = RuntimeEnvironment.getApplication();
        LastRun.begin(app, EpicClient.ID, "EpicGamesLauncher.exe");
        LastRun.epicWindowOpened(app, 614, 346);
        assertFalse(LastRun.isPending(app, EpicClient.ID));
        assertFalse(LastRun.hasFailure(app));
        app.getSharedPreferences("last-runs", Context.MODE_PRIVATE).edit().putInt("pid", 888).commit();
        assertTrue(LastRun.hasFailure(app));
        String report = LastRun.takeFailure(app);
        assertTrue(report.contains("Epic mapped a 614 × 346 launcher window."));
        assertTrue(report.contains("ended after Epic mapped"));
        assertNull(LastRun.takeFailure(app));
        assertTrue(LastRun.previousEpicWindowReport(app).isEmpty());
        LastRun.begin(app, EpicClient.ID, "EpicGamesLauncher.exe");
        LastRun.fail(app, EpicClient.ID, "Second run failed the adapter test");
        assertFalse(LastRun.takeFailure(app).contains("ended after Epic mapped"));
        assertEquals(report, LastRun.previousEpicWindowReport(app));
        LastRun.begin(app, EpicClient.ID, "EpicGamesLauncher.exe");
        LastRun.epicWindowOpened(app, 614, 346);
        LastRun.clearPending(app, EpicClient.ID);
        app.getSharedPreferences("last-runs", Context.MODE_PRIVATE).edit().putInt("pid", 888).commit();
        assertFalse(LastRun.hasFailure(app));
    }

    @Test public void installerPreparesWineBeforeTheNativeDisplayStarts() throws Exception {
        prepareToDisplay("TheSpiritEngine2v106.msi", msiHeader(), "Install");
    }

    @Test public void portableGamePreparesWineBeforeTheNativeDisplayStarts() throws Exception {
        prepareToDisplay("kkrieger-Chapter-1_Win_EN.zip", kkriegerFixture(), "Play");
    }

    private void prepareToDisplay(String filename, byte[] fixture, String button) throws Exception {
        Context app = RuntimeEnvironment.getApplication();
        String originals = System.getenv("NTH_TEST_GAMES_DIR");
        File drive;
        try (InputStream source = originals == null ? new ByteArrayInputStream(fixture) :
                Files.newInputStream(new File(originals, filename).toPath())) {
            drive = seed(filename, source);
        }
        File container = drive.getParentFile().getParentFile();
        File root = RootFS.find(app).getRootDir();
        assertTrue(com.winlator.core.TarCompressorUtils.extract(com.winlator.core.TarCompressorUtils.Type.ZSTD,
                app, "rootfs.tzst", root));
        assertTrue(com.winlator.core.TarCompressorUtils.extract(com.winlator.core.TarCompressorUtils.Type.ZSTD,
                app, "container_pattern.tzst", container));
        File shelf = new File(app.getFilesDir(), "game-library");
        org.json.JSONObject config = new org.json.JSONObject().put("id", 1).put("name", "Nth Games")
                .put("drives", "G:" + shelf.getCanonicalPath()).put("graphicsDriver", "vortek,virgl").put("dxwrapper", "wined3d");
        Files.write(new File(container, ".container").toPath(), config.toString().getBytes("UTF-8"));
        runToNativeDisplay(app, tap(home(), button));
    }

    private String runToNativeDisplay(Context app, Intent intent) throws Exception {
        String key = intent.getStringExtra("nth_game_id");
        XServerDisplayActivity display = Robolectric.buildActivity(XServerDisplayActivity.class, intent).create().get();
        display.onWindowFocusChanged(true);
        long until = System.nanoTime() + java.util.concurrent.TimeUnit.SECONDS.toNanos(40);
        while (!LastRun.hasFailure(app) && System.nanoTime() < until) {
            shadowOf(android.os.Looper.getMainLooper()).idle();
            Thread.sleep(20);
        }
        shadowOf(android.os.Looper.getMainLooper()).idle();
        String report = LastRun.takeFailure(app);
        assertNotNull(LastRun.read(app, key), report);
        assertTrue(report, report.contains("Configuring Wine audio"));
        assertTrue(report, report.contains("Initializing display and graphics"));
        // Robolectric has no Android ARM64 JNI display libraries. Capture that failure at the real launch boundary.
        assertTrue(report, report.contains("UnsatisfiedLinkError"));
        assertTrue(display.isFinishing());
        return report;
    }

    private static byte[] msiHeader() {
        byte[] msi = new byte[1024];
        byte[] sig = {(byte)0xd0,(byte)0xcf,0x11,(byte)0xe0,(byte)0xa1,(byte)0xb1,0x1a,(byte)0xe1};
        System.arraycopy(sig, 0, msi, 0, sig.length);
        msi[30]=9; msi[592]=(byte)0x84; msi[593]=0x10; msi[594]=0x0c; msi[600]=(byte)0xc0; msi[607]=0x46;
        return msi;
    }

    @Test public void replacedContainerIdIsNotReusedForImportedGames() throws Exception {
        Context app = RuntimeEnvironment.getApplication();
        seed("TheSpiritEngine2v106.msi", msiHeader());
        File config = new File(RootFS.find(app).getRootDir(),"home/xuser-1/.container");
        Files.write(config.toPath(), "{\"id\":1,\"name\":\"My separate container\",\"drives\":\"D:/sdcard/Download\"}".getBytes("UTF-8"));
        MainActivity activity = home();
        GameLibraryFragment library = (GameLibraryFragment) activity.getSupportFragmentManager().getFragments().get(0);
        java.lang.reflect.Method lookup = GameLibraryFragment.class.getDeclaredMethod("gameContainer");
        lookup.setAccessible(true);
        assertNull(lookup.invoke(library));
    }

    @Test public void importButtonOpensDocumentPicker() {
        Intent i=tap(home(),"Import game");
        assertEquals(Intent.ACTION_OPEN_DOCUMENT,i.getAction());
        assertTrue(i.hasCategory(Intent.CATEGORY_OPENABLE));
    }

    private static byte[] kkriegerFixture() throws IOException {
        byte[] pe=new byte[100];
        pe[0]='M'; pe[1]='Z'; pe[60]=64; pe[64]='P'; pe[65]='E'; pe[68]=0x4c; pe[69]=1; pe[86]=2; pe[88]=0x0b; pe[89]=1;
        ByteArrayOutputStream bytes=new ByteArrayOutputStream();
        try (ZipOutputStream zip=new ZipOutputStream(bytes)) {
            zip.putNextEntry(new ZipEntry("kkrieger/pno0001.exe"));
            zip.write(pe);
        }
        return bytes.toByteArray();
    }

    @Test public void fpsPlaySelectsExecutableAndTouchLayout() throws Exception {
        seed("game.zip",kkriegerFixture());
        Intent i=tap(home(),"Play");
        assertEquals(XServerDisplayActivity.class.getName(),i.getComponent().getClassName());
        assertEquals(5,i.getIntExtra("nth_profile",-1));
        assertFalse(i.getBooleanExtra("nth_installer",true));
        assertTrue(i.getStringExtra("exec_path").endsWith("/data/kkrieger/pno0001.exe"));
        assertTrue(windowsCommand(i).contains("/dir G:"));
        assertTrue(windowsCommand(i).endsWith("\"pno0001.exe\""));
    }

    @Test public void installerUsesTouchpadAndInstalledGameUsesAdventureLayout() throws Exception {
        File drive=seed("TheSpiritEngine2v106.msi",msiHeader());
        MainActivity act=home();
        Intent i=tap(act,"Install");
        assertTrue(i.getBooleanExtra("nth_installer",false));
        assertEquals(0,i.getIntExtra("nth_profile",-1));
        assertTrue(i.getStringExtra("exec_path").endsWith(".msi"));
        assertTrue(windowsCommand(i).contains("\"msiexec.exe\" /i \"G:\\"));
        assertTrue(windowsCommand(i).endsWith("TheSpiritEngine2v106.msi\""));
        File installed=new File(drive,"Program Files (x86)/The Spirit Engine 2/The Spirit Engine 2.exe");
        Files.createDirectories(installed.getParentFile().toPath());
        Files.createFile(installed.toPath());
        Intent play=tap(home(),"Play");
        assertEquals(installed.getCanonicalPath(),play.getStringExtra("exec_path"));
        assertEquals(6,play.getIntExtra("nth_profile",-1));
        assertFalse(play.getBooleanExtra("nth_installer",true));
        assertTrue(windowsCommand(play).endsWith("\"The Spirit Engine 2.exe\""));
    }

    @Test public void gogPickerImportsPartsAndPinnedGameRemembersSelectedExe() throws Exception {
        Context app = RuntimeEnvironment.getApplication();
        File shelf = new File(app.getFilesDir(), "game-library");
        File drive = createContainer(app, shelf);
        MainActivity activity = home();
        byte[] pe = steamProgram(false);
        String installer = "setup_Adventure_2_1.0_(123).exe";
        File bin = new File(activity.getFilesDir(), "setup_Adventure_2_1.0_(123)-1.bin");
        File setup = new File(activity.getFilesDir(), installer);
        Files.write(setup.toPath(), pe);
        Files.write(bin.toPath(), new byte[]{11, 12, 13});
        String authority = activity.getPackageName() + ".FileProvider";
        Uri setupUri = FileProvider.getUriForFile(activity, authority, setup);
        Uri binUri = FileProvider.getUriForFile(activity, authority, bin);
        checkCopyProgress(activity,setupUri,binUri,installer,pe.length,bin.getName(),bin.length());

        tap(activity, "GOG");
        latestDialog().getButton(-3).performClick();
        shadowOf(android.os.Looper.getMainLooper()).idle();
        assertEquals("https://www.gog.com/account", shadowOf(activity).getNextStartedActivity().getDataString());
        tap(activity, "GOG");
        latestDialog().getButton(-1).performClick();
        shadowOf(android.os.Looper.getMainLooper()).idle();
        Intent picker = shadowOf(activity).getNextStartedActivity();
        assertEquals(Intent.ACTION_OPEN_DOCUMENT, picker.getAction());
        assertTrue(picker.getBooleanExtra(Intent.EXTRA_ALLOW_MULTIPLE, false));
        ClipData selected = ClipData.newRawUri("bin", binUri);
        selected.addItem(new ClipData.Item(setupUri));
        Intent result = new Intent();
        result.setClipData(selected);
        shadowOf(activity).receiveResult(picker, android.app.Activity.RESULT_OK, result);
        long deadline = System.nanoTime() + java.util.concurrent.TimeUnit.SECONDS.toNanos(8);
        while (button(activity.getWindow().getDecorView(), "Install") == null && System.nanoTime() < deadline) {
            shadowOf(android.os.Looper.getMainLooper()).idle();
            Thread.sleep(10);
        }
        assertFalse("Picker result: " + org.robolectric.shadows.ShadowToast.getTextOfLatestToast(), GameImport.list(shelf).isEmpty());
        GameImport game = GameImport.list(shelf).get(0);
        assertEquals("Adventure 2", game.title);
        assertTrue(game.gogOffline);
        assertArrayEquals(Files.readAllBytes(bin.toPath()), Files.readAllBytes(game.program(bin.getName()).toPath()));

        ShortcutManager manager = activity.getSystemService(ShortcutManager.class);
        shadowOf(manager).setIsRequestPinShortcutSupported(true);
        tap(activity, "Options");
        choose(latestDialog(), "Add to home screen");
        ShortcutInfo pin = manager.getPinnedShortcuts().get(0);
        activity.getSharedPreferences("games", 0).edit().putInt(game.folder.getName()+".controller", 5).apply();
        Intent install = tap(activity, "Install");
        assertTrue(windowsCommand(install).endsWith("\"" + installer + "\""));
        assertTrue(windowsCommand(install).contains("/dir G:"));
        assertEquals(0, install.getIntExtra("nth_profile", -1));

        File exe = new File(drive, "GOG Games/Adventure 2/Adventure.exe");
        Files.createDirectories(exe.getParentFile().toPath());
        Files.write(exe.toPath(), pe);
        MainActivity returned = home();
        tap(returned, "Options");
        choose(latestDialog(), "Open installer");
        assertEquals(install.getStringExtra("exec_path"), shadowOf(returned).getNextStartedActivity().getStringExtra("exec_path"));
        tap(returned, "Choose game EXE");
        choose(latestDialog(), "Adventure 2/");
        choose(latestDialog(), "Adventure.exe");
        Intent play = tap(returned, "Play");
        assertEquals(exe.getCanonicalPath(), play.getStringExtra("exec_path"));
        HomeShortcutActivity pinned = Robolectric.buildActivity(HomeShortcutActivity.class, pin.getIntent()).setup().get();
        Intent fromHome = shadowOf(pinned).getNextStartedActivity();
        assertEquals(play.getStringExtra("exec_path"), fromHome.getStringExtra("exec_path"));
        assertTrue(windowsCommand(fromHome).endsWith("\"Adventure.exe\""));
        assertEquals(5, fromHome.getIntExtra("nth_profile", -1));
    }

    private static void checkCopyProgress(MainActivity a,Uri setup, Uri bin,String installer,long setupSize,String binName,long binSize) throws Exception {
        java.util.Set<Uri> docs=new java.util.LinkedHashSet<>(java.util.Arrays.asList(setup,bin));
        java.util.List<String> updates=new java.util.ArrayList<>();
        ImportProgress progress=new ImportProgress(a.getContentResolver(),docs,a.getFilesDir(),
                (n,i,count,copied,total)->updates.add(n+" "+i+"/"+count+" "+copied+"/"+total));
        for (String n:progress.names()) try (InputStream in=progress.open(n)) {
            byte[] buf=new byte[2]; while(in.read(buf)!=-1) { }
        }
        long total=setupSize+binSize;
        assertTrue(updates.contains(installer+" 1/2 0/"+total));
        assertTrue(updates.contains(installer+" 1/2 "+setupSize+"/"+total));
        assertTrue(updates.contains(binName+" 2/2 "+setupSize+"/"+total));
        assertTrue(updates.contains(binName+" 2/2 "+total+"/"+total));
    }

    private static File shellLink(File drive,String path) throws IOException {
        File file=new File(drive,path);
        Files.createDirectories(file.getParentFile().toPath());
        java.nio.ByteBuffer link=java.nio.ByteBuffer.allocate(98).order(java.nio.ByteOrder.LITTLE_ENDIAN);
        link.put(new byte[]{0x4c,0,0,0,1,0x14,2,0,0,0,0,0,(byte)0xc0,0,0,0,0,0,0,0x46});
        link.putInt(0x88); // HasRelativePath | IsUnicode
        link.position(76); link.putShort((short)8);
        link.put("game.exe".getBytes(java.nio.charset.StandardCharsets.UTF_16LE));
        link.putInt(0);
        Files.write(file.toPath(),link.array());
        return file;
    }

    @Test public void gogDiscoversShortcutAndKeepsPinnedLaunchAfterInstallerCleanup() throws Exception {
        Context app=RuntimeEnvironment.getApplication();
        File shelf=new File(app.getFilesDir(),"game-library"), drive=createContainer(app,shelf);
        MainActivity activity=home();
        byte[] pe=steamProgram(false);
        GameImport game=GameImport.fromGog(shelf,java.util.Collections.singletonMap("setup_Test_Game.exe",()->new ByteArrayInputStream(pe)));
        activity.getSharedPreferences("games",0).edit().putBoolean(game.folder.getName()+".setupStarted",true).apply();
        File link=shellLink(drive,"users/xuser/Desktop/Test Game.lnk");
        shellLink(drive,"ProgramData/Microsoft/Windows/Start Menu/Programs/Test Game/Uninstall.lnk");
        MainActivity returned=home();
        awaitButton(returned,"Play");
        assertTrue(windowsCommand(tap(returned,"Play")).endsWith("Test Game.lnk\""));
        tap(returned,"Options"); choose(latestDialog(),"Free up installer space");
        latestDialog().getButton(-1).performClick();
        long deadline=System.nanoTime()+java.util.concurrent.TimeUnit.SECONDS.toNanos(5);
        while (game.hasInstaller() && System.nanoTime()<deadline) { shadowOf(android.os.Looper.getMainLooper()).idle(); Thread.sleep(10); }
        assertFalse(game.hasInstaller());
        assertTrue(link.isFile());
        MainActivity reopened=home();
        ShortcutManager manager=reopened.getSystemService(ShortcutManager.class);
        shadowOf(manager).setIsRequestPinShortcutSupported(true);
        tap(reopened,"Options"); choose(latestDialog(),"Add to home screen");
        HomeShortcutActivity pinned=Robolectric.buildActivity(HomeShortcutActivity.class,manager.getPinnedShortcuts().get(0).getIntent()).setup().get();
        assertEquals(link.getCanonicalPath(),shadowOf(pinned).getNextStartedActivity().getStringExtra("exec_path"));
        shellLink(drive,"ProgramData/Microsoft/Windows/Start Menu/Programs/Test Game/Test Game Remastered.lnk");
        assertEquals(2,GogLinks.candidates(drive,"xuser","Test Game").size());
    }

    @Test @Config(sdk=35) public void backupAndRestoreFromGameOptionsRequireTheChosenFolderAndConfirmation() throws Exception {
        MainActivity a=home();
        File shelf=new File(a.getFilesDir(),"game-library"), drive=createContainer(a,shelf);
        byte[] pe=steamProgram(false);
        GameImport.fromGog(shelf,java.util.Collections.singletonMap("setup_Runaway_A_Road_Adventure.exe",()->new ByteArrayInputStream(pe)));
        File saves=new File(drive,"GOG Games/Runaway A Road Adventure/SAVEGAME");
        Files.createDirectories(saves.toPath());
        File slot=new File(saves,"SAVEGAME.001"); Files.write(slot.toPath(),new byte[]{15});
        MainActivity activity=home();
        tap(activity,"Options"); choose(latestDialog(),"Back up saves");
        latestDialog().getButton(-1).performClick();
        shadowOf(android.os.Looper.getMainLooper()).idle();
        Intent create=shadowOf(activity).getNextStartedActivity();
        assertEquals(Intent.ACTION_CREATE_DOCUMENT,create.getAction());
        File archive=new File(activity.getCacheDir(),"test-saves.zip");
        Intent result=new Intent().setData(Uri.fromFile(archive));
        shadowOf(activity).receiveResult(create,android.app.Activity.RESULT_OK,result);
        awaitButton(activity,"Options");
        assertTrue(archive.length()>0);
        latestDialog().getButton(-1).performClick(); shadowOf(android.os.Looper.getMainLooper()).idle();
        Files.write(slot.toPath(),new byte[]{22});
        tap(activity,"Options"); choose(latestDialog(),"Restore saves");
        latestDialog().getButton(-1).performClick(); shadowOf(android.os.Looper.getMainLooper()).idle();
        Intent pick=shadowOf(activity).getNextStartedActivity();
        assertEquals(Intent.ACTION_OPEN_DOCUMENT,pick.getAction());
        shadowOf(activity).receiveResult(pick,android.app.Activity.RESULT_OK,result);
        assertArrayEquals(new byte[]{22},Files.readAllBytes(slot.toPath()));
        latestDialog().getButton(-1).performClick(); shadowOf(android.os.Looper.getMainLooper()).idle();
        awaitButton(activity,"Options");
        assertArrayEquals(new byte[]{15},Files.readAllBytes(slot.toPath()));
    }

    private static void awaitButton(MainActivity activity,String name) throws InterruptedException {
        long deadline=System.nanoTime()+java.util.concurrent.TimeUnit.SECONDS.toNanos(8);
        while (System.nanoTime()<deadline) {
            shadowOf(android.os.Looper.getMainLooper()).idle();
            Button b=button(activity.getWindow().getDecorView(),name);
            if (b!=null && b.isEnabled()) return;
            Thread.sleep(10);
        }
        fail("Missing enabled button "+name);
    }

    @Test public void epicRecoveryUsesTheLatestServiceWorkerResultAndTheForegroundInstaller() throws Exception {
        MainActivity activity = home();
        File drive = createContainer(activity, new File(activity.getFilesDir(), "game-library"));
        File client = new File(drive, "Program Files (x86)/Epic Games/Launcher/Portal/Binaries/Win64/EpicGamesLauncher.exe");
        Files.createDirectories(client.getParentFile().toPath());
        Files.write(client.toPath(), steamProgram(true));
        File serviceDir = new File(drive, "ProgramData/Epic/EpicGamesLauncher/Logs");
        Files.createDirectories(serviceDir.toPath());
        File failed = new File(serviceDir, "EpicGamesUpdaterService-1.log");
        String worker = "Self update install commandlet finished with exit code: ";
        String stopped = "\nApplication finished with code 0 (Success)";
        Files.write(failed.toPath(), (worker + "777006").getBytes("UTF-8"));
        assertNull(EpicLaunch.pendingRepair(activity, drive));
        Files.write(failed.toPath(), stopped.getBytes("UTF-8"), java.nio.file.StandardOpenOption.APPEND);
        assertEquals(failed.getName(), EpicLaunch.pendingRepair(activity, drive));
        tap(activity, "Epic");
        choose(latestDialog(), "Finish pending Epic update");
        Intent repair = shadowOf(activity).getNextStartedActivity();
        com.winlator.container.Container container = new com.winlator.container.ContainerManager(activity).getContainerById(1);
        EpicLaunch epic = new EpicLaunch(repair, container);
        epic.confirmRepairAvailable(activity);
        assertTrue(EpicLaunch.WINE_VULKAN.equals(EpicLaunch.graphicsOption(repair)));
        assertTrue(java.util.Arrays.asList(epic.wineArguments()).contains("-Commandlet=selfupdateinstall"));
        assertFalse(java.util.Arrays.asList(epic.wineArguments()).contains("-RanAsService"));
        assertTrue(epic.updateLogs.summary().isEmpty());
        File logs = new File(drive, "users/xuser/AppData/Local/EpicGamesLauncher/Saved/Logs");
        Files.createDirectories(logs.toPath());
        File launcherLog = new File(logs, "EpicGamesLauncher.log");
        Files.write(launcherLog.toPath(), ("LogSelfUpdateInstall: Failed to get buildinfo for manifest hash private-address."
                + "\nLogSelfUpdateInstall: Completed with result 11.").getBytes("UTF-8"));
        Files.move(launcherLog.toPath(), new File(logs, "EpicGamesLauncher-backup-1.log").toPath());
        Files.write(launcherLog.toPath(), "Cleanup started".getBytes("UTF-8"));
        String report = epic.updateLogs.summary();
        assertTrue(report, report.contains("result 11"));
        assertTrue(report, report.contains("build information"));
        assertFalse(report, report.contains("private-address"));
        assertFalse(epic.updateLogs.installationSucceeded());
        Files.write(launcherLog.toPath(), "\nLogSelfUpdateInstall: Completed with result 0.".getBytes("UTF-8"),
                java.nio.file.StandardOpenOption.APPEND);
        assertTrue(epic.updateLogs.installationSucceeded());
        epic.markRepaired(activity);
        assertNull(EpicLaunch.pendingRepair(activity, drive));
        File next = new File(serviceDir, "EpicGamesUpdaterService-2.log");
        Files.write(next.toPath(), (worker + "0" + stopped).getBytes("UTF-8"));
        assertNull(EpicLaunch.pendingRepair(activity, drive));
        assertTrue(epic.updateLogs.summary().contains("service reported installer exit code 0"));
        Files.write(next.toPath(), (worker + "777006" + stopped).getBytes("UTF-8"));
        assertEquals(next.getName(), EpicLaunch.pendingRepair(activity, drive));
        assertTrue(epic.updateLogs.summary().contains("service reported installer exit code 777006"));
    }

    @Test public void epicRegistersOnlyAMissingUpdaterAndChecksItAgain() throws Exception {
        MainActivity activity = home();
        File drive = createContainer(activity, new File(activity.getFilesDir(), "game-library"));
        File client = new File(drive, "Program Files (x86)/Epic Games/Launcher/Portal/Binaries/Win64/EpicGamesLauncher.exe");
        Files.createDirectories(client.getParentFile().toPath());
        Files.write(client.toPath(), steamProgram(true));
        tap(activity, "Epic");
        choose(latestDialog(), "Open Epic launcher");
        EpicLaunch epic = new EpicLaunch(shadowOf(activity).getNextStartedActivity(),
                new com.winlator.container.ContainerManager(activity).getContainerById(1));
        java.util.List<String> commands = new java.util.ArrayList<>();
        java.util.List<String> report = new java.util.ArrayList<>();
        epic.prepareUpdateService(args -> { fail("No helper is installed"); return 0; }, report::add);
        File helper = new File(client.getParentFile(), "EpicGamesUpdater.exe");
        Files.write(helper.toPath(), steamProgram(true));
        String path = "C:\\Program Files (x86)\\Epic Games\\Launcher\\Portal\\Binaries\\Win64\\EpicGamesUpdater.exe";
        epic.prepareUpdateService(args -> {
            assertEquals(3, args.length);
            assertEquals("wine", args[0]);
            assertEquals(path, args[1]);
            commands.add(args[2]);
            return commands.size() == 1 ? 3 : 0;
        }, report::add);
        assertEquals(java.util.Arrays.asList("queryinstallation", "install", "queryinstallation"), commands);
        assertTrue(report.contains("Epic Games Updater service ready."));

        File logs = new File(drive, "users/xuser/AppData/Local/EpicGamesLauncher/Saved/Logs");
        Files.createDirectories(logs.toPath());
        File updaterLog = new File(logs, "EpicGamesUpdater-2026.12.1-0.10.21-14725678000369094609.log");
        java.util.Map<?, ?> before = epic.updateLogActivity();
        Files.write(new File(logs, "other.log").toPath(), new byte[]{1});
        assertEquals(before, epic.updateLogActivity());
        Files.write(updaterLog.toPath(), new byte[]{1});
        java.util.Map<?, ?> opened = epic.updateLogActivity();
        assertNotEquals(before, opened);
        Files.write(updaterLog.toPath(), new byte[]{2}, java.nio.file.StandardOpenOption.APPEND);
        assertNotEquals(opened, epic.updateLogActivity());
        assertEquals(epic.updateLogActivity(), epic.updateLogActivity());

        commands.clear();
        report.clear();
        epic.prepareUpdateService(args -> { commands.add(args[2]); return 0; }, report::add);
        assertEquals(java.util.Collections.singletonList("queryinstallation"), commands);
        assertTrue(report.contains("Epic Games Updater service ready."));

        commands.clear();
        report.clear();
        epic.prepareUpdateService(args -> { commands.add(args[2]); return 12; }, report::add);
        assertEquals(java.util.Collections.singletonList("queryinstallation"), commands);
        assertTrue(report.toString(), report.toString().contains("check returned 12"));
        commands.clear();
        report.clear();
        epic.prepareUpdateService(args -> { commands.add(args[2]); return commands.size() == 1 ? 3 : 7; }, report::add);
        assertEquals(java.util.Arrays.asList("queryinstallation", "install"), commands);
        assertTrue(report.toString(), report.toString().contains("installation returned 7"));
        report.clear();
        epic.prepareUpdateService(args -> { throw new java.util.concurrent.TimeoutException(); }, report::add);
        assertTrue(report.toString(), report.toString().contains("timed out"));
        try {
            epic.prepareUpdateService(args -> { throw new InterruptedException(); }, report::add);
            fail("Closing the session should stop preparation");
        } catch (InterruptedException expected) { }
    }

    @Test public void openingInstalledEpicStartsTheClientInItsDirectoryAndReportsEarlyExit() throws Exception {
        MainActivity activity = home();
        File drive = createContainer(activity, new File(activity.getFilesDir(), "game-library"));
        String relative = "Program Files (x86)/Epic Games/Launcher/Portal/Binaries/Win64/EpicGamesLauncher.exe";
        File client = new File(drive, relative);
        Files.createDirectories(client.getParentFile().toPath());
        String official = System.getenv("NTH_EPIC_CLIENT");
        if (official == null) Files.write(client.toPath(), steamProgram(true));
        else Files.copy(new File(official).toPath(), client.toPath());

        File log = new File(drive, "users/xuser/AppData/Local/EpicGamesLauncher/Saved/Logs/EpicGamesLauncher.log");
        Files.createDirectories(log.getParentFile().toPath());
        Files.write(log.toPath(), "Fatal error from a previous session\n".getBytes("UTF-8"));
        tap(activity, "Epic");
        choose(latestDialog(), "Open Epic launcher");
        Intent launch = shadowOf(activity).getNextStartedActivity();
        assertNotNull(launch);
        assertTrue(EpicLaunch.isStorefront(launch));
        com.winlator.container.Container container = new com.winlator.container.ContainerManager(activity).getContainerById(1);
        EpicLaunch attempt = new EpicLaunch(launch, container);
        assertEquals(client.getParentFile().getCanonicalFile(), attempt.workingDirectory.getCanonicalFile());
        assertArrayEquals(new String[]{"wine", "C:\\" + relative.replace('/', '\\'), "-debuglogging", "-opengl"}, attempt.wineArguments());
        assertFalse(EpicLaunch.isClientWindow("explorer.exe", "Epic Games Launcher", 1024, 768));
        assertFalse(EpicLaunch.isClientWindow("services.exe", "Services", 640, 480));
        assertFalse(EpicLaunch.isClientWindow("epicgameslauncher.exe", "Default IME", 1, 1));
        assertFalse(EpicLaunch.isClientWindow("epicgameslauncher.exe", "WineD3D fake window", 115, 1));
        assertTrue(EpicLaunch.isClientWindow("epicgameslauncher.exe", "Epic Games Launcher", 614, 346));
        assertTrue(EpicLaunch.isClientWindow("UnrealWindow", "Epic Games Launcher", 1024, 768));
        assertTrue(attempt.startupFailure(0).contains("no new launcher log entries"));
        Files.write(log.toPath(), "LogHttp: request failed for https://private.invalid/?token=private\n".getBytes("UTF-8"),
                java.nio.file.StandardOpenOption.APPEND);
        attempt.observeWineOutput("LogOnline: Warning: OSS: Connection to the server failed.");
        attempt.observeWineOutput("LogHttp: Warning: request failed, libcurl error: 6 (private.example)");
        String networkReport = attempt.startupDetails();
        assertTrue(networkReport.contains("online service reported a connection failure"));
        assertTrue(networkReport.contains("libcurl code 6"));
        java.util.List<String> events = new java.util.ArrayList<>();
        String request = "LogHttp: Warning: request failed, libcurl error: 60 https://private.example/?token=x";
        attempt.observeWineOutput(request, events::add);
        attempt.observeWineOutput(request, events::add);
        assertEquals(1, events.size());
        assertTrue(events.get(0).contains("libcurl code 60, certificate verification failed"));
        assertFalse(events.get(0).contains("private"));
        assertFalse(networkReport.contains("private.example"));
        attempt.observeWineOutput("0024:err:module:import_dll Library example.dll (which is needed by a private path) not found");
        attempt.observeWineOutput("0024:err:module:import_dll Library D3D9.dll (which is needed by helper.exe) not found");
        String report = attempt.startupFailure(0);
        assertTrue(report.contains("Wine could not load example.dll.\nWine could not load d3d9.dll."));
        assertTrue(report.contains("before showing its launcher window (exit status 0)"));
        assertTrue(report.contains("failed network request"));
        assertTrue(report.contains("example.dll"));
        assertFalse(report.contains("private"));
        assertFalse(report.contains("fatal error"));
        LastRun.fail(activity, EpicClient.ID, report);
        assertTrue(LastRun.takeFailure(activity).contains(report));
        assertNull(LastRun.takeFailure(activity));
        Files.move(log.toPath(), new File(log.getParentFile(), "previous.log").toPath());
        Files.write(log.toPath(), "LogStandaloneRenderer: Failed to create D3D device".getBytes("UTF-8"));
        assertTrue(attempt.startupFailure(1).contains("could not create its Direct3D device"));
        Files.write(log.toPath(), "Testing D3D11 adapter: 0.\n  Failed to create test device.".getBytes("UTF-8"));
        assertTrue(attempt.startupDetails().contains("during the Direct3D 11 adapter test"));
        Files.write(log.toPath(), ("LogStandaloneRenderer: Failed to create device [0x80004005]\n"
                + "LogStandaloneRenderer: Failed to create test device.\n"
                + "LogHttp: Warning: request failed, libcurl error: 6\n"
                + "LogOnline: Warning: OSS: Connection to the server failed.").getBytes("UTF-8"));
        String combined = attempt.startupDetails();
        assertTrue(combined.contains("adapter test failed (0x80004005)"));
        assertTrue(combined.contains("libcurl code 6"));
        assertTrue(combined.contains("connection failure"));
        attempt.observeWineOutput("0024:err:d3d:wined3d_device_init_3d Failed to initialize device, hr 0x80004005.");
        assertTrue(attempt.startupDetails().contains("failure in wined3d_device_init_3d (0x80004005)"));
        attempt.observeWineOutput("0040:err:d3d:init_vulkan_format_info Failed to get image format properties, vr VK_ERROR_FORMAT_NOT_SUPPORTED.");
        String graphics = attempt.startupDetails();
        assertTrue(graphics.contains("wined3d_device_init_3d (0x80004005)"));
        assertTrue(graphics.contains("init_vulkan_format_info (VK_ERROR_FORMAT_NOT_SUPPORTED)"));
        attempt.observeWineOutput("00f0:warn:d3d:wined3d_device_init Failed to create command stream.");
        assertTrue(attempt.startupDetails().contains("could not create its graphics command stream"));
        Files.write(log.toPath(), "Failed to create device [0x887A0004] user@example.com".getBytes("UTF-8"));
        assertTrue(attempt.startupDetails().contains("0x887a0004"));
        assertFalse(attempt.startupDetails().contains("user@example.com"));
        assertFalse(EpicLaunch.isStorefront(new Intent(launch).putExtra("nth_installer", true)));
    }

    @Test public void epicRemembersOnlyAWindowThatOpenedAndOffersBothRenderers() throws Exception {
        MainActivity activity = home();
        File drive = createContainer(activity, new File(activity.getFilesDir(),"game-library"));
        File client = new File(drive, "Program Files/Epic Games/Launcher/Portal/Binaries/Win64/EpicGamesLauncher.exe");
        Files.createDirectories(client.getParentFile().toPath());
        Files.write(client.toPath(), steamProgram(true));
        com.winlator.container.Container container = new com.winlator.container.ContainerManager(activity).getContainerById(1);

        tap(activity, "Epic");
        choose(latestDialog(), "Open Epic with Direct3D");
        Intent direct = shadowOf(activity).getNextStartedActivity();
        EpicLaunch directAttempt = new EpicLaunch(direct, container);
        assertEquals("Direct3D", directAttempt.rendererName());
        assertArrayEquals(new String[]{"wine", "C:\\Program Files\\Epic Games\\Launcher\\Portal\\Binaries\\Win64\\EpicGamesLauncher.exe", "-debuglogging"},
                directAttempt.wineArguments());
        assertTrue(EpicLaunch.prefersOpenGl(activity, 1, true));
        EpicLaunch.rememberOpenedRenderer(activity, direct);
        assertFalse(EpicLaunch.prefersOpenGl(activity, 1, true));
        assertTrue(EpicLaunch.prefersOpenGl(activity, 2, true));
        tap(activity, "Epic");
        choose(latestDialog(), "Open Epic launcher");
        assertFalse(shadowOf(activity).getNextStartedActivity().getBooleanExtra(EpicLaunch.OPENGL, true));
        tap(activity, "Epic");
        choose(latestDialog(), "Open Epic with OpenGL");
        Intent gl = shadowOf(activity).getNextStartedActivity();
        assertEquals("OpenGL", new EpicLaunch(gl, container).rendererName());
        EpicLaunch.rememberOpenedRenderer(activity, new Intent(gl).putExtra("nth_installer", true));
        assertFalse(EpicLaunch.prefersOpenGl(activity, 1, true));
        EpicLaunch.rememberOpenedRenderer(activity, gl);
        assertTrue(EpicLaunch.prefersOpenGl(activity, 1, false));

        File log = new File(drive, "users/xuser/AppData/Local/EpicGamesLauncher/Saved/Logs/EpicGamesLauncher.log");
        Files.createDirectories(log.getParentFile().toPath());
        Files.write(log.toPath(), "LogStandaloneRenderer: Testing D3D11 adapter: 0".getBytes("UTF-8"));
        assertTrue(directAttempt.startupFailure(137).contains("Direct3D 11 adapter test"));
        EpicLaunch glAttempt = new EpicLaunch(gl, container);
        Files.write(log.toPath(), "\nLogSlateOpenGL: starting".getBytes("UTF-8"), java.nio.file.StandardOpenOption.APPEND);
        assertTrue(glAttempt.startupFailure(137).contains("reached its OpenGL renderer"));
        String restart = "\n[2026.11.30-19.33.20:354]Application: Restarting elevated C:/EpicGamesLauncher.exe";
        assertEquals(0, glAttempt.restartRequests());
        Files.write(log.toPath(), restart.getBytes("UTF-8"), java.nio.file.StandardOpenOption.APPEND);
        assertEquals(1, glAttempt.restartRequests());
        String shutdown = "\n[2026.11.30-19.33.20:674]LogInit: Bootstrap shutdown: Set bShouldPrimeEms=true for restart";
        Files.write(log.toPath(), shutdown.getBytes("UTF-8"), java.nio.file.StandardOpenOption.APPEND);
        assertEquals(1, glAttempt.restartRequests());
        EpicLaunch later = new EpicLaunch(gl, container);
        assertEquals(0, later.restartRequests());
        Files.move(log.toPath(), new File(log.getParentFile(), "EpicGamesLauncher-backup-2026.11.30-19.33.20.log").toPath());
        Files.write(log.toPath(), "AppSettings: ForcedRestart: true\r\n".getBytes("UTF-8"));
        assertEquals(1, glAttempt.restartRequests());
        assertEquals(0, later.restartRequests());
        assertTrue(glAttempt.replacementStarted());
        assertFalse(new EpicLaunch(gl, container).replacementStarted());
        Files.write(log.toPath(), new byte[66000], java.nio.file.StandardOpenOption.APPEND);
        assertTrue(glAttempt.replacementStarted());
        Files.write(log.toPath(), restart.replace("19.33.20", "19.34.20").getBytes("UTF-8"), java.nio.file.StandardOpenOption.APPEND);
        assertEquals(2, glAttempt.restartRequests());
        String captured = System.getenv("NTH_EPIC_RESTART_LOG");
        if (captured != null) {
            EpicLaunch capturedAttempt = new EpicLaunch(gl, container);
            Files.copy(new File(captured).toPath(), log.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            assertEquals(1, capturedAttempt.restartRequests());
        }
        LastRun.clearPending(activity, EpicClient.ID);
        LastRun.failAfterWindow(activity, EpicClient.ID, "Replacement did not open");
        assertTrue(LastRun.takeFailure(activity).contains("Replacement did not open"));
        assertNull(LastRun.takeFailure(activity));
    }

    @Test public void gladioOpensOnlyTheStorefrontAndPreservesTheUsualRenderer() throws Exception {
        MainActivity activity = home();
        File drive = createContainer(activity, new File(activity.getFilesDir(), "game-library"));
        com.winlator.container.Container container = new com.winlator.container.ContainerManager(activity).getContainerById(1);
        container.setGraphicsDriver("vortek,virgl");
        container.saveData();
        File client = new File(drive, "Program Files/Epic Games/Launcher/Portal/Binaries/Win64/EpicGamesLauncher.exe");
        Files.createDirectories(client.getParentFile().toPath());
        Files.write(client.toPath(), steamProgram(true));
        tap(activity, "Epic");
        choose(latestDialog(), "Open Epic with Direct3D");
        EpicLaunch.rememberOpenedRenderer(activity, shadowOf(activity).getNextStartedActivity());
        tap(activity, "Epic");
        choose(latestDialog(), "Open Epic with Gladio");
        Intent launch = shadowOf(activity).getNextStartedActivity();
        assertTrue(EpicLaunch.usesGladio(launch));
        EpicLaunch gladio = new EpicLaunch(launch, container);
        assertEquals("OpenGL (Gladio)", gladio.rendererName());
        assertTrue(java.util.Arrays.asList(gladio.wineArguments()).contains("-opengl"));
        gladio.observeWineOutput("00fc:err:wgl:private_example cannot create context");
        assertTrue(gladio.startupDetails().contains("OpenGL context"));
        assertFalse(gladio.startupDetails().contains("private_example"));
        gladio.observeWineOutput("00fc:err:wgl:probe Unable to activate OpenGL context, most likely your private GPU");
        assertTrue(gladio.startupDetails().contains("could not activate an OpenGL context"));
        assertFalse(gladio.startupDetails().contains("private GPU"));
        EpicLaunch.rememberOpenedRenderer(activity, launch);
        assertFalse(EpicLaunch.prefersOpenGl(activity, 1, true));
        assertFalse(EpicLaunch.usesGladio(new Intent(launch).putExtra("nth_installer", true)));
        assertFalse(EpicLaunch.usesGladio(new Intent(launch).putExtra("nth_game_id", "shelf-title")));
        tap(activity, "Epic");
        choose(latestDialog(), "Open Epic launcher");
        assertFalse(EpicLaunch.usesGladio(shadowOf(activity).getNextStartedActivity()));
    }

    @Test @Config(sdk=35) public void epicLastRunReadsLegacyLogsWithoutRelaunching() throws Exception {
        MainActivity activity = home();
        File drive = createContainer(activity, new File(activity.getFilesDir(), "game-library"));
        long start = System.currentTimeMillis() - 30000;
        String report = java.text.DateFormat.getDateTimeInstance().format(new java.util.Date(start))
                + "\nPixel 10\nEpic’s first process exited with status 137.";
        android.content.SharedPreferences history = activity.getSharedPreferences("last-runs", Context.MODE_PRIVATE);
        history.edit().putString(EpicClient.ID, report).putLong("started", start).commit();
        File logs = new File(drive, "users/xuser/AppData/Local/EpicGamesLauncher/Saved/Logs");
        Files.createDirectories(logs.toPath());
        String stamp = java.time.format.DateTimeFormatter.ofPattern("uuuu.MM.dd-HH.mm.ss:SSS", java.util.Locale.ROOT)
                .withZone(java.time.ZoneOffset.UTC).format(java.time.Instant.ofEpochMilli(start + 4000));
        Files.write(new File(logs, "EpicGamesLauncher.log").toPath(), ("[" + stamp + "][0]LogHttp: libcurl error: 6; SECRET").getBytes("UTF-8"));
        tap(activity, "Epic");
        choose(latestDialog(), "Last run");
        androidx.appcompat.app.AlertDialog dialog = null;
        for (int i = 0; i < 200; i++) {
            shadowOf(android.os.Looper.getMainLooper()).idle();
            dialog = (androidx.appcompat.app.AlertDialog)org.robolectric.shadows.ShadowDialog.getLatestDialog();
            if (dialog != null && dialog.isShowing() && dialog.getButton(android.content.DialogInterface.BUTTON_NEUTRAL) != null
                    && "Copy".contentEquals(dialog.getButton(android.content.DialogInterface.BUTTON_NEUTRAL).getText())) break;
            Thread.sleep(10);
        }
        assertNotNull(dialog);
        dialog.getButton(android.content.DialogInterface.BUTTON_NEUTRAL).performClick();
        shadowOf(android.os.Looper.getMainLooper()).idle();
        String copied = activity.getSystemService(android.content.ClipboardManager.class).getPrimaryClip().getItemAt(0).getText().toString();
        assertTrue(copied, copied.startsWith(report));
        assertTrue(copied, copied.contains("+4 s · Epic HTTP request failed with curl code 6."));
        assertFalse(copied.contains("SECRET"));
        assertEquals(report, LastRun.read(activity, EpicClient.ID));
        assertNull(shadowOf(activity).getNextStartedActivity());
        history.edit().putLong("started", start + 3600000L).commit();
        assertNull(LastRun.epicLogInterval(activity, report));
    }

    @Test @Config(sdk=35) public void epicCanSkipTheSelfUpdateForOneSoftwareLaunch() throws Exception {
        MainActivity activity = home();
        File drive = createContainer(activity, new File(activity.getFilesDir(), "game-library"));
        File client = new File(drive, "Program Files/Epic Games/Launcher/Portal/Binaries/Win64/EpicGamesLauncher.exe");
        Files.createDirectories(client.getParentFile().toPath());
        Files.write(client.toPath(), steamProgram(true));
        File logs = new File(drive, "users/xuser/AppData/Local/EpicGamesLauncher/Saved/Logs");
        Files.createDirectories(logs.toPath());
        File log = new File(logs, "EpicGamesLauncher.log");
        String skipped = "LogSelfUpdateService: Running without self update.\n";
        String requested = "LogWindows: FPlatformMisc::RequestExitWithStatus(1, 42, private-value)\n";
        Files.write(log.toPath(), (skipped + requested).getBytes("UTF-8"));

        tap(activity, "Epic");
        choose(latestDialog(), "Open Epic with software rendering (skip update once)");
        Intent launch = null;
        for (int i = 0; i < 300 && launch == null; i++) {
            shadowOf(android.os.Looper.getMainLooper()).idle();
            launch = shadowOf(activity).getNextStartedActivity();
            if (launch == null) Thread.sleep(50);
        }
        assertNotNull(launch);
        com.winlator.container.Container c = new com.winlator.container.ContainerManager(activity).getContainerById(1);
        EpicLaunch epic = new EpicLaunch(launch, c);
        assertEquals(EpicLaunch.SOFTWARE, EpicLaunch.graphicsOption(launch));
        assertArrayEquals(new String[]{"wine", com.winlator.core.WineUtils.unixToDOSPath(client.getPath(), c), "-debuglogging", "-noselfupdate"}, epic.wineArguments());
        android.app.ActivityManager manager = activity.getSystemService(android.app.ActivityManager.class);
        android.app.ActivityManager.MemoryInfo memory = new android.app.ActivityManager.MemoryInfo();
        memory.totalMem = 4096L << 20;
        memory.availMem = 1200L << 20;
        memory.lowMemory = true;
        shadowOf(manager).setMemoryInfo(memory);
        epic.sampleMemory(activity);
        memory.availMem = 1800L << 20;
        memory.lowMemory = false;
        shadowOf(manager).setMemoryInfo(memory);
        epic.sampleMemory(activity);
        String memoryReport = epic.finishMemorySampling();
        assertTrue(memoryReport.contains("2, lowest available 1200 MiB, low-memory flag observed."));
        epic.sampleMemory(activity);
        assertEquals(memoryReport, epic.finishMemorySampling());
        assertEquals("", epic.updateLogs.summary());
        Files.write(log.toPath(), (skipped + requested).getBytes("UTF-8"), java.nio.file.StandardOpenOption.APPEND);
        Files.move(log.toPath(), new File(logs, "EpicGamesLauncher-backup-1.log").toPath());
        String report = epic.updateLogs.summary();
        assertTrue(report.contains("confirmed it was running without self-update"));
        assertTrue(report.contains("Windows exit request with status 42."));
        assertFalse(report.contains("private-value"));
        assertFalse(new EpicLaunch(new Intent(launch).putExtra(EpicLaunch.REPAIR_SERVICE_RUN, "repair"), c).skipSelfUpdate);
        tap(activity, "Epic");
        choose(latestDialog(), "Open Epic launcher");
        EpicLaunch normal = new EpicLaunch(shadowOf(activity).getNextStartedActivity(), c);
        assertFalse(java.util.Arrays.asList(normal.wineArguments()).contains("-noselfupdate"));
    }

    @Test @Config(sdk=35) public void epicSoftwareRendererInstallsAndRestoresTheRealWin64Driver() throws Exception {
        MainActivity activity = home();
        File drive = createContainer(activity, new File(activity.getFilesDir(), "game-library"));
        File client = new File(drive, "Program Files/Epic Games/Launcher/Portal/Binaries/Win64/EpicGamesLauncher.exe");
        Files.createDirectories(client.getParentFile().toPath());
        Files.write(client.toPath(), steamProgram(true));
        File store = new File(drive, "ProgramData/NthGameDesk/EpicMesa/26.3.1");
        assertFalse(store.exists());
        tap(activity, "Epic");
        choose(latestDialog(), "Open Epic with software rendering");
        Intent launch = null;
        for (int i = 0; i < 300 && launch == null; i++) {
            shadowOf(android.os.Looper.getMainLooper()).idle();
            launch = shadowOf(activity).getNextStartedActivity();
            if (launch == null) Thread.sleep(50);
        }
        assertNotNull("The packaged renderer should install offline and launch from the shelf.", launch);
        assertEquals(EpicLaunch.SOFTWARE, EpicLaunch.graphicsOption(launch));
        assertNull(EpicLaunch.graphicsOption(new Intent(launch).putExtra("nth_game_id", "shelf-title")));
        assertFalse(EpicLaunch.usesGladio(launch));
        assertFalse(EpicLaunch.usesDxvk(launch));
        com.winlator.container.Container container = new com.winlator.container.ContainerManager(activity).getContainerById(1);
        EpicLaunch session = new EpicLaunch(launch, container);
        assertFalse(java.util.Arrays.asList(session.wineArguments()).contains("-opengl"));
        assertFalse(java.util.Arrays.asList(session.wineArguments()).contains("-noselfupdate"));
        EnvVars env = new EnvVars("WINEDLLOVERRIDES=mscoree=d WINE_D3D_CONFIG=renderer=vulkan,csmt=3 MESA_GL_VERSION_OVERRIDE=3.1");
        session.configureGraphicsEnvironment(env, activity.getCacheDir());
        assertEquals("mscoree=d;opengl32=n,b", env.get("WINEDLLOVERRIDES"));
        assertEquals("llvmpipe", env.get("GALLIUM_DRIVER"));
        assertFalse(env.has("MESA_GL_VERSION_OVERRIDE"));
        assertEquals("renderer=gl,csmt=3", env.get("WINE_D3D_CONFIG"));
        java.util.List<String> events = new java.util.ArrayList<>();
        session.observeWineOutput("trace:loaddll:build_module Loaded L\"C:\\private\\libgallium_wgl.dll\" at 1234: native", events::add);
        assertEquals(java.util.Collections.singletonList("Wine loaded the Mesa software graphics driver."), events);
        java.nio.file.Path gl = new File(client.getParentFile(), "opengl32.dll").toPath();
        java.nio.file.Path gallium = new File(client.getParentFile(), "libgallium_wgl.dll").toPath();
        session.observeWineOutput("00d0:00d4:trace:loaddll:build_module Loaded L\"C:\\private\\EpicWebHelper.exe\" at 0x123: native");
        session.observeWineOutput("00d0:00ec:warn:d3d:wined3d_init Failed to create adapter.");
        session.observeWineOutput("00d0:00ec:err:d3d:wined3d_context_gl_set_gl_context Fallback to backup window (dc 0x123) failed too, last error 0x6.");
        session.observeWineOutput("err:wgl:example The rendering context failed");
        session.observeWineOutput("00d0:00ec:err:seh:raise_exception Unhandled exception code c0000005 at private address");
        String details = session.startupDetails();
        assertTrue(details.contains("unhandled exception (0xc0000005)"));
        assertTrue(details.contains("could not create a graphics adapter in EpicWebHelper.exe"));
        assertTrue(details.contains("could not use its backup OpenGL window (Win32 error 0x6) in EpicWebHelper.exe"));
        assertFalse(details.contains("private"));
        assertFalse(details.contains("dc 0x123"));
        java.nio.file.Path launcher = new File(drive, "Program Files/Epic Games/Launcher").toPath();
        java.nio.file.Path overlay = Files.createDirectories(launcher.resolve("Portal/Extras/Overlay"));
        java.nio.file.Path cef = Files.createDirectories(overlay.resolve("Win64"));
        java.nio.file.Path engine = Files.createDirectories(launcher.resolve("Engine/Binaries/Win64"));
        Files.write(overlay.resolve("EOSOverlayRenderer-Win64-Shipping.exe"), steamProgram(true));
        Files.write(cef.resolve("libcef.dll"), steamProgram(true));
        Files.write(engine.resolve("EpicWebHelper.exe"), steamProgram(true));
        java.nio.file.Path mixed = Files.write(overlay.resolve("Win32.exe"), steamProgram(false));
        java.nio.file.Path vendor = Files.write(cef.resolve("opengl32.dll"), new byte[]{1, 2, 3});
        assertEquals(1, EpicSoftwareRenderer.configure(drive, client));
        assertTrue(Files.isSameFile(gl, engine.resolve("opengl32.dll")));
        assertFalse(Files.exists(overlay.resolve("libgallium_wgl.dll")));
        assertFalse(Files.exists(cef.resolve("libgallium_wgl.dll")));
        assertArrayEquals(new byte[]{1, 2, 3}, Files.readAllBytes(vendor));
        Files.delete(mixed);
        Files.delete(vendor);
        assertEquals(3, EpicSoftwareRenderer.configure(drive, client));
        assertTrue(Files.isSameFile(gl, overlay.resolve("opengl32.dll")));
        assertTrue(Files.isSameFile(gallium, cef.resolve("libgallium_wgl.dll")));
        Files.delete(engine.resolve("EpicWebHelper.exe"));
        EpicSoftwareRenderer.configure(drive, null);
        assertFalse(Files.isSymbolicLink(engine.resolve("opengl32.dll")));
        assertFalse(Files.isSymbolicLink(overlay.resolve("libgallium_wgl.dll")));
        assertFalse(Files.isSymbolicLink(cef.resolve("opengl32.dll")));
        assertEquals(2, EpicSoftwareRenderer.configure(drive, client));
        assertTrue(Files.isSameFile(gl, new File(store, "opengl32.dll").toPath()));
        assertTrue(Files.isSameFile(gallium, new File(store, "libgallium_wgl.dll").toPath()));
        EpicSoftwareRenderer.configure(drive, null);
        Files.write(new File(store, "opengl32.dll").toPath(), new byte[]{42});
        EpicSoftwareRenderer.prepare(drive, activity.getAssets());
        EpicSoftwareRenderer.configure(drive, client);
        EpicSoftwareRenderer.configure(drive, null);
        assertFalse(Files.isSymbolicLink(gl));
        Files.write(gallium, new byte[]{42});
        assertThrows(IOException.class, () -> EpicSoftwareRenderer.configure(drive, client));
        assertFalse(Files.isSymbolicLink(gl));
        EpicSoftwareRenderer.configure(drive, null);
        assertArrayEquals(new byte[]{42}, Files.readAllBytes(gallium));
    }

    @Test public void epicDxvkProbeReportsOnlyFeatureLevelAndCurrentFailures() throws Exception {
        MainActivity activity = home();
        File drive = createContainer(activity, new File(activity.getFilesDir(), "game-library"));
        com.winlator.container.Container container = new com.winlator.container.ContainerManager(activity).getContainerById(1);
        File client = new File(drive, "Program Files/Epic Games/Launcher/Portal/Binaries/Win64/EpicGamesLauncher.exe");
        Files.createDirectories(client.getParentFile().toPath());
        Files.write(client.toPath(), steamProgram(true));
        tap(activity, "Epic");
        choose(latestDialog(), "Open Epic with Gladio + DXVK");
        Intent launch = shadowOf(activity).getNextStartedActivity();
        assertTrue(EpicLaunch.usesDxvk(launch));
        tap(activity, "Epic");
        choose(latestDialog(), "Open Epic with Direct3D (DXVK)");
        Intent directIntent = shadowOf(activity).getNextStartedActivity();
        assertTrue(EpicLaunch.usesDxvk(directIntent));
        assertFalse(directIntent.getBooleanExtra(EpicLaunch.OPENGL, true));
        EpicLaunch direct = new EpicLaunch(directIntent, container);
        assertFalse(java.util.Arrays.asList(direct.wineArguments()).contains("-opengl"));
        assertEquals("Direct3D over DXVK", direct.rendererName());
        assertEquals(direct.rendererName(), EpicLaunch.rendererName(directIntent));
        assertFalse(EpicLaunch.usesDxvk(new Intent(launch).putExtra("nth_installer", true)));
        EpicLaunch epic = new EpicLaunch(launch, container);
        assertEquals("OpenGL (Gladio) + DXVK", epic.rendererName());
        assertTrue(java.util.Arrays.asList(epic.wineArguments()).contains("-opengl"));
        EnvVars env = new EnvVars();
        epic.configureGraphicsEnvironment(env, activity.getCacheDir());
        assertEquals("info", env.get("DXVK_LOG_LEVEL"));
        assertEquals("Z:\\tmp", env.get("DXVK_LOG_PATH"));
        assertTrue(epic.startupDetails().contains("No Epic DXVK graphics log"));
        Files.write(new File(activity.getCacheDir(), "EpicGamesLauncher_dxgi.log").toPath(), new byte[]{1});
        assertTrue(epic.startupDetails().contains("DXVK wrote a graphics log"));
        direct.observeWineOutput("err: D3D11CoreCreateDevice: Requested feature level not supported private_token");
        assertTrue(direct.startupDetails().contains("DXVK rejected the Direct3D feature levels"));
        assertFalse(direct.startupDetails().contains("private_token"));
        Files.write(new File(activity.getCacheDir(), "EpicGamesLauncher_d3d11.log").toPath(),
                "private_user D3D11CoreCreateDevice: Using feature level D3D_FEATURE_LEVEL_11_0".getBytes("UTF-8"));
        assertTrue(epic.startupDetails().contains("feature level 11.0"));
        assertFalse(epic.startupDetails().contains("private_user"));
        Files.write(new File(activity.getCacheDir(), "EpicGamesLauncher_dxgi.log").toPath(),
                "err: Required Vulkan extension VK_TEST_example not supported private_token".getBytes("UTF-8"));
        assertTrue(epic.startupDetails().contains("missing Vulkan extension VK_TEST_example"));
        assertFalse(epic.startupDetails().contains("private_token"));
        File log = new File(drive, "users/xuser/AppData/Local/EpicGamesLauncher/Saved/Logs/EpicGamesLauncher.log");
        Files.createDirectories(log.getParentFile().toPath());
        Files.write(log.toPath(), "Failed to create device [0x80004005]".getBytes("UTF-8"));
        assertTrue(epic.latestDeviceFailed());
        Files.write(log.toPath(), "\nSelected D3D11 Description: adapter".getBytes("UTF-8"), java.nio.file.StandardOpenOption.APPEND);
        assertFalse(epic.latestDeviceFailed());
        Files.write(log.toPath(), ("\nLogSelfUpdateService: Error: No local manifest loaded in HandleLauncherManifestLoaded."
                + "\nLogHttp: Could not resolve host: private.example/user"
                + "\nLogSelfUpdateService: Error: queryinstallation - failed with exit code: 3").getBytes("UTF-8"),
                java.nio.file.StandardOpenOption.APPEND);
        String report = epic.startupDetails();
        assertTrue(report, report.contains("selected a Direct3D 11 adapter"));
        assertFalse(report, report.contains("0x80004005"));
        assertTrue(report, report.contains("no local launcher manifest"));
        assertTrue(report, report.contains("installation and returned exit code 3"));
        assertTrue(report, report.contains("could not resolve a service hostname"));
        assertFalse(report, report.contains("private.example"));
    }

    @Test @Config(sdk=35) public void ubisoftCpuProfileBelongsOnlyToTheInstalledClient() throws Exception {
        Context app = RuntimeEnvironment.getApplication();
        File shelf = new File(app.getFilesDir(), "game-library");
        File drive = createContainer(app, shelf);
        File client = new File(drive, "Program Files (x86)/Ubisoft/Ubisoft Game Launcher/UbisoftConnect.exe");
        Files.createDirectories(client.getParentFile().toPath());
        Files.write(client.toPath(), steamProgram(false));
        MainActivity activity = home();
        androidx.appcompat.app.AlertDialog dialog = storeDialog(activity, "Ubisoft");
        assertEquals("Open Ubisoft Connect", dialog.getButton(-1).getText().toString());
        dialog.getButton(-1).performClick();
        Intent launch = null;
        long deadline = System.nanoTime() + java.util.concurrent.TimeUnit.SECONDS.toNanos(10);
        while (launch == null && System.nanoTime() < deadline) {
            shadowOf(android.os.Looper.getMainLooper()).idle();
            launch = shadowOf(activity).getNextStartedActivity();
            if (launch == null) Thread.sleep(25);
        }
        assertNotNull(launch);
        assertTrue(UbisoftClient.isInstalledLaunch(launch));
        String config = new String(Files.readAllBytes(UbisoftClient.cpuProfile(app).toPath()), "UTF-8");
        assertTrue(config.contains("[upc.exe]") && config.contains("BOX64_DYNAREC_DIV0=1"));
        assertTrue(config.contains("[UplayWebCore.exe]"));
        for (String id : new String[]{BattleClient.ID, SteamClient.REPORT_ID, EpicClient.ID, EaClient.ID, "gog-test"})
            assertFalse(UbisoftClient.isInstalledLaunch(new Intent(launch).putExtra("nth_game_id", id)));
        assertFalse(UbisoftClient.isInstalledLaunch(new Intent(launch).putExtra("nth_installer", true)));
        assertFalse(UbisoftClient.isInstalledLaunch(new Intent(launch).putExtra("exec_path", "UbisoftConnectInstaller.exe")));
        Intent ordinary = new Intent(launch);
        ordinary.removeExtra(UbisoftClient.OPEN_CLIENT);
        assertFalse(UbisoftClient.isInstalledLaunch(ordinary));
    }

    @Test @Config(sdk=35) public void battleRendererBelongsOnlyToOpenBattleAndRestoresTheNextLaunch() throws Exception {
        Context app = RuntimeEnvironment.getApplication();
        File drive = createContainer(app, new File(app.getFilesDir(), "game-library"));
        MainActivity activity = home();
        com.winlator.container.Container container = new com.winlator.container.ContainerManager(activity).getContainerById(1);
        container.setGraphicsDriver("vortek,virgl");
        container.setDXWrapper("wined3d");
        container.saveData();
        RootFS root = RootFS.find(activity);
        try {
            assertTrue(com.winlator.core.TarCompressorUtils.extract(com.winlator.core.TarCompressorUtils.Type.ZSTD,
                    activity, "rootfs.tzst", root.getRootDir()));
            assertTrue(com.winlator.core.TarCompressorUtils.extract(com.winlator.core.TarCompressorUtils.Type.ZSTD,
                    activity, "container_pattern.tzst", container.getRootDir()));
            String launcher = "Program Files (x86)/Battle.net/Battle.net Launcher.exe";
            File legacyClient = new File(drive, launcher);
            Files.createDirectories(legacyClient.getParentFile().toPath());
            Files.write(legacyClient.toPath(), steamProgram(false));
            androidx.appcompat.app.AlertDialog legacy = storeDialog(activity, "Battle");
            assertNull(legacy.getListView());
            assertEquals("Install Battle.net", legacy.getButton(-1).getText().toString());
            legacy.dismiss();

            com.winlator.container.Container battle = new com.winlator.container.Container(2);
            battle.setRootDir(new File(container.getRootDir().getParentFile(), "xuser-2"));
            Files.createDirectories(battle.getRootDir().toPath());
            assertTrue(com.winlator.core.TarCompressorUtils.extract(com.winlator.core.TarCompressorUtils.Type.ZSTD,
                    activity, "container_pattern.tzst", battle.getRootDir()));
            battle.setName("Battle.net");
            battle.setDrives(container.getDrives());
            battle.setGraphicsDriver(container.getGraphicsDriver());
            battle.setDXWrapper(container.getDXWrapper());
            battle.putExtra(BattleRuntime.DRIVE_OWNER, Integer.toString(container.id));
            battle.saveData();
            File client = new File(battle.getRootDir(), ".wine/drive_c/" + launcher);
            Files.createDirectories(client.getParentFile().toPath());
            Files.copy(legacyClient.toPath(), client.toPath());
            Files.createFile(new File(battle.getRootDir(), ".wine/.nth-windows-runtimes-v1").toPath());

            // Supply the installed runtime layout for the offline launch-routing test.
            File engine = new File(app.getFilesDir(), "battle-runtime/android-1/wine-proton-10.0-4-amd64-wow64");
            for (String path : new String[]{"bin/wine", "bin/wineserver", "lib/wine/x86_64-unix/ntdll.so", "native/libgmp.so.10"}) {
                File file = new File(engine, path);
                Files.createDirectories(file.getParentFile().toPath());
                Files.createFile(file.toPath());
                if (path.startsWith("bin/")) assertTrue(file.setExecutable(true));
            }
            androidx.appcompat.app.AlertDialog dialog = storeDialog(activity, "Battle");
            assertEquals("Open Battle.net", dialog.getButton(-1).getText().toString());
            dialog.getButton(-1).performClick();
            Intent open = null;
            long deadline = System.nanoTime() + java.util.concurrent.TimeUnit.SECONDS.toNanos(10);
            while (open == null && System.nanoTime() < deadline) {
                shadowOf(android.os.Looper.getMainLooper()).idle();
                open = shadowOf(activity).getNextStartedActivity();
                if (open == null) Thread.sleep(25);
            }
            assertNotNull(open);
            assertEquals(battle.id, open.getIntExtra("container_id", -1));
            assertEquals(client.getAbsolutePath(), open.getStringExtra("exec_path"));
            assertTrue(BattleClient.isInstalledLaunch(open));
            assertFalse(BattleClient.usesSoftwareSignIn(open));
            Intent software = new Intent(open).putExtra(BattleClient.SOFTWARE_SIGN_IN, true);
            assertTrue(BattleClient.usesSoftwareSignIn(software));
            assertTrue(runToNativeDisplay(activity, open).contains("vortek / gladio · wined3d"));
            Intent setup = new Intent(open).putExtra("exec_path", new File(drive,"Battle.net-Setup.exe").getPath());
            assertFalse(BattleClient.isInstalledLaunch(setup));
            for (String id : new String[]{SteamClient.REPORT_ID, "gog-test", EaClient.ID, EpicClient.ID, UbisoftClient.ID}) {
                assertFalse(BattleClient.isInstalledLaunch(new Intent(open).putExtra("nth_game_id", id)));
                assertFalse(BattleClient.usesSoftwareSignIn(new Intent(software).putExtra("nth_game_id", id)));
            }
            Intent normal = new Intent(open);
            normal.removeExtra(BattleClient.OPEN_CLIENT);
            assertFalse(BattleClient.isInstalledLaunch(normal));
            normal.putExtra("container_id", container.id);
            File notepad = new File(drive, "windows/system32/notepad.exe");
            normal.putExtra("exec_path", notepad.getAbsolutePath());
            normal.putExtra("nth_game_id", "ordinary-launch");
            LastRun.begin(activity, "ordinary-launch", notepad.getName());
            assertTrue(runToNativeDisplay(activity, normal).contains("vortek / virgl · wined3d"));
            assertEquals("vortek,virgl", new com.winlator.container.ContainerManager(activity)
                    .getContainerById(1).getGraphicsDriver());
        } finally {
            org.apache.commons.io.FileUtils.deleteDirectory(root.getRootDir());
        }
    }

    @Test @Config(sdk=35) public void epicCompatibilityInstallsGladioAndTheNextNormalRunRestoresVirgl() throws Exception {
        Context app = RuntimeEnvironment.getApplication();
        File drive = createContainer(app, new File(app.getFilesDir(), "game-library"));
        MainActivity activity = home();
        com.winlator.container.Container container = new com.winlator.container.ContainerManager(activity).getContainerById(1);
        container.setGraphicsDriver("vortek,virgl");
        container.setDXWrapper("wined3d");
        container.saveData();
        RootFS root = RootFS.find(activity);
        try {
            assertTrue(com.winlator.core.TarCompressorUtils.extract(com.winlator.core.TarCompressorUtils.Type.ZSTD,
                    activity, "rootfs.tzst", root.getRootDir()));
            assertTrue(com.winlator.core.TarCompressorUtils.extract(com.winlator.core.TarCompressorUtils.Type.ZSTD,
                    activity, "container_pattern.tzst", container.getRootDir()));
            File client = new File(drive, "Program Files/Epic Games/Launcher/Portal/Binaries/Win64/EpicGamesLauncher.exe");
            Files.createDirectories(client.getParentFile().toPath());
            Files.write(client.toPath(), steamProgram(true));

            File installedVortek = new File(root.getLibDir(), "libvulkan_vortek.so");
            Files.createDirectories(root.getLibDir().toPath());
            Files.write(installedVortek.toPath(), new byte[]{1, 2, 3});
            androidx.preference.PreferenceManager.getDefaultSharedPreferences(activity).edit()
                    .putString("current_graphics_driver", "vortek-2.1-gladio-1.1").commit();
            File driver = new File(root.getLibDir(), "libGL.so.1.7.0");
            tap(activity, "Epic");
            choose(latestDialog(), "Open Epic with Gladio");
            assertTrue(runToNativeDisplay(activity, shadowOf(activity).getNextStartedActivity()).contains("vortek / gladio"));
            File expectedVortek = new File(activity.getCacheDir(), "updated-vortek");
            assertTrue(com.winlator.core.TarCompressorUtils.extract(com.winlator.core.TarCompressorUtils.Type.ZSTD,
                    activity, "graphics_driver/vortek-" + com.winlator.core.DefaultVersion.VORTEK + ".tzst", expectedVortek));
            assertArrayEquals(Files.readAllBytes(new File(expectedVortek, "usr/lib/libvulkan_vortek.so").toPath()),
                    Files.readAllBytes(installedVortek.toPath()));
            long gladioSize = driver.length();
            assertTrue(gladioSize > 0);
            File windows = new File(root.getRootDir(), RootFS.WINEPREFIX + "/drive_c/windows");
            File d3d = new File(windows, "system32/d3d11.dll");
            File dxgi = new File(windows, "syswow64/dxgi.dll");
            byte[] originalD3d = Files.readAllBytes(d3d.toPath()), originalDxgi = Files.readAllBytes(dxgi.toPath());
            tap(activity, "Epic");
            choose(latestDialog(), "Open Epic with Gladio + DXVK");
            assertTrue(runToNativeDisplay(activity, shadowOf(activity).getNextStartedActivity()).contains("vortek / gladio · dxvk"));
            File bundled = new File(activity.getCacheDir(), "bundled-dxvk");
            assertTrue(com.winlator.core.TarCompressorUtils.extract(com.winlator.core.TarCompressorUtils.Type.ZSTD,
                    activity, "dxwrapper/dxvk-1.10.3.tzst", bundled));
            assertArrayEquals(Files.readAllBytes(new File(bundled, "system32/d3d11.dll").toPath()), Files.readAllBytes(d3d.toPath()));
            assertArrayEquals(Files.readAllBytes(new File(bundled, "syswow64/dxgi.dll").toPath()), Files.readAllBytes(dxgi.toPath()));
            tap(activity, "Epic");
            choose(latestDialog(), "Open Epic with WineD3D Vulkan");
            Intent wineVulkan = shadowOf(activity).getNextStartedActivity();
            assertEquals(EpicLaunch.WINE_VULKAN, EpicLaunch.graphicsOption(wineVulkan));
            assertNull(EpicLaunch.graphicsOption(new Intent(wineVulkan).putExtra("nth_installer", true)));
            EpicLaunch session = new EpicLaunch(wineVulkan, container);
            assertTrue(java.util.Arrays.asList(session.wineArguments()).contains("-opengl"));
            assertEquals("OpenGL (Gladio) + WineD3D Vulkan", session.rendererName());
            EnvVars env = new EnvVars();
            env.put("WINE_D3D_CONFIG", "csmt=3,renderer=gl,VideoMemorySize=512");
            session.configureGraphicsEnvironment(env, root.getTmpDir());
            assertEquals("renderer=vulkan,csmt=3,VideoMemorySize=512", env.get("WINE_D3D_CONFIG"));
            assertFalse(env.has("DXVK_LOG_PATH"));
            assertTrue(runToNativeDisplay(activity, wineVulkan).contains("vortek / gladio · wined3d"));
            tap(activity, "Epic");
            choose(latestDialog(), "Open Epic with Direct3D over Vulkan");
            Intent directVulkan = shadowOf(activity).getNextStartedActivity();
            EpicLaunch direct = new EpicLaunch(directVulkan, container);
            assertEquals("Direct3D over WineD3D Vulkan", EpicLaunch.rendererName(directVulkan));
            assertEquals(direct.rendererName(), EpicLaunch.rendererName(directVulkan));
            assertFalse(java.util.Arrays.asList(direct.wineArguments()).contains("-opengl"));
            EnvVars directEnv = new EnvVars();
            direct.configureGraphicsEnvironment(directEnv, root.getTmpDir());
            assertEquals("renderer=vulkan", directEnv.get("WINE_D3D_CONFIG"));
            assertTrue(runToNativeDisplay(activity, directVulkan).contains("vortek / gladio · wined3d"));
            assertArrayEquals(originalD3d, Files.readAllBytes(d3d.toPath()));
            assertArrayEquals(originalDxgi, Files.readAllBytes(dxgi.toPath()));
            tap(activity, "Epic");
            choose(latestDialog(), "Open Epic launcher");
            assertTrue(runToNativeDisplay(activity, shadowOf(activity).getNextStartedActivity()).contains("vortek / virgl"));
            assertTrue(driver.length() > gladioSize);
            assertArrayEquals(originalD3d, Files.readAllBytes(d3d.toPath()));
            assertArrayEquals(originalDxgi, Files.readAllBytes(dxgi.toPath()));
        } finally {
            org.apache.commons.io.FileUtils.deleteDirectory(root.getRootDir());
        }
    }

    @Test public void pendingEpicWindowCanWaitCloseOrArriveAfterThePrompt() {
        MainActivity activity = home();
        com.winlator.core.PreloaderDialog preparing = new com.winlator.core.PreloaderDialog(activity);
        java.util.concurrent.atomic.AtomicReference<String> result = new java.util.concurrent.atomic.AtomicReference<>();
        EpicStartupDialog monitor = new EpicStartupDialog(activity, preparing);
        java.util.concurrent.atomic.AtomicInteger reads = new java.util.concurrent.atomic.AtomicInteger();
        monitor.watch("OpenGL", () -> { reads.incrementAndGet(); return "Epic reached its OpenGL renderer."; }, result::set);
        android.app.Dialog connecting = org.robolectric.shadows.ShadowDialog.getLatestDialog();
        assertTrue(connecting.isShowing());
        assertEquals("Connecting to Epic…", ((android.widget.TextView)connecting.findViewById(R.id.TextView)).getText().toString());
        assertNull(connecting.findViewById(android.R.id.button2));
        monitor.watch("Direct3D", () -> "Unrelated duplicate", detail -> fail(detail));
        shadowOf(android.os.Looper.getMainLooper()).idleFor(9_999, java.util.concurrent.TimeUnit.MILLISECONDS);
        assertTrue(connecting.isShowing());
        assertEquals(0, reads.get());
        shadowOf(android.os.Looper.getMainLooper()).idleFor(1, java.util.concurrent.TimeUnit.MILLISECONDS);
        androidx.appcompat.app.AlertDialog dialog = latestDialog();
        assertFalse(connecting.isShowing());
        assertTrue(reads.get() > 0);
        assertTrue(((android.widget.TextView)dialog.findViewById(android.R.id.message)).getText().toString().contains("10 s"));
        Button keep = dialog.getButton(-1);
        assertEquals(View.GONE, keep.getVisibility());
        shadowOf(android.os.Looper.getMainLooper()).idleFor(80, java.util.concurrent.TimeUnit.SECONDS);
        assertEquals(View.VISIBLE, keep.getVisibility());
        keep.performClick();
        assertTrue(dialog.isShowing());
        assertEquals(View.GONE, keep.getVisibility());
        assertNull(result.get());
        shadowOf(android.os.Looper.getMainLooper()).idleFor(90, java.util.concurrent.TimeUnit.SECONDS);
        assertEquals(View.VISIBLE, keep.getVisibility());
        dialog.getButton(-2).performClick();
        shadowOf(android.os.Looper.getMainLooper()).idle();
        assertTrue(result.get(), result.get().contains("180 seconds"));
        assertTrue(result.get().contains("Epic reached its OpenGL renderer."));
        assertFalse(dialog.isShowing());

        EpicStartupDialog lateWindow = new EpicStartupDialog(activity, preparing);
        lateWindow.watch("Direct3D", () -> { fail("Epic already opened"); return ""; }, detail -> fail(detail));
        android.app.Dialog lateDialog = org.robolectric.shadows.ShadowDialog.getLatestDialog();
        shadowOf(android.os.Looper.getMainLooper()).idleFor(9, java.util.concurrent.TimeUnit.SECONDS);
        lateWindow.dismiss();
        lateWindow.watch("Direct3D", () -> "Already closed", detail -> fail(detail));
        shadowOf(android.os.Looper.getMainLooper()).idleFor(90, java.util.concurrent.TimeUnit.SECONDS);
        assertFalse(lateDialog.isShowing());
        assertSame(lateDialog, org.robolectric.shadows.ShadowDialog.getLatestDialog());

        EpicStartupDialog manual = new EpicStartupDialog(activity, preparing);
        manual.watch("OpenGL", true, () -> "Waiting for Epic", detail -> fail(detail));
        assertEquals("Starting the Epic update…", ((android.widget.TextView)org.robolectric.shadows.ShadowDialog
                .getLatestDialog().findViewById(R.id.TextView)).getText().toString());
        shadowOf(android.os.Looper.getMainLooper()).idleFor(10, java.util.concurrent.TimeUnit.SECONDS);
        latestDialog().getButton(-3).performClick();
        shadowOf(android.os.Looper.getMainLooper()).idle();
        assertTrue(LastRun.read(activity, EpicClient.ID).contains("Opened the Windows display manually."));
    }

    @Test public void epicManifestCreatesShelfCardAndPinnedProtocolLaunch() throws Exception {
        MainActivity activity=home();
        File shelf=new File(activity.getFilesDir(),"game-library"), drive=createContainer(activity,shelf);
        File client=new File(drive,"Program Files (x86)/Epic Games/Launcher/Portal/Binaries/Win64/EpicGamesLauncher.exe");
        Files.createDirectories(client.getParentFile().toPath());
        String real=System.getenv("NTH_EPIC_CLIENT");
        if (real==null) Files.write(client.toPath(),steamProgram(true));
        else Files.copy(new File(real).toPath(),client.toPath());
        File binary=new File(drive,"Epic Games/Riddle/Riddle.exe");
        Files.createDirectories(binary.getParentFile().toPath()); Files.write(binary.toPath(),steamProgram(false));
        File manifest=new File(drive,"ProgramData/Epic/EpicGamesLauncher/Data/Manifests/riddle.item");
        Files.createDirectories(manifest.getParentFile().toPath());
        org.json.JSONObject m=new org.json.JSONObject().put("InstallLocation","C:/Epic Games/Riddle").put("LaunchExecutable","Riddle.exe")
                .put("AppName","Riddle").put("CatalogNamespace","sample").put("CatalogItemId","item01").put("DisplayName","Riddle");
        Files.write(manifest.toPath(),m.toString().getBytes("UTF-8"));
        Files.write(new File(manifest.getParentFile(),"partial.item").toPath(),m.put("bIsIncompleteInstall",true).toString().getBytes("UTF-8"));
        tap(activity,"Epic"); choose(latestDialog(),"Add installed game to shelf");
        long deadline=System.nanoTime()+java.util.concurrent.TimeUnit.SECONDS.toNanos(8);
        androidx.appcompat.app.AlertDialog dialog;
        do {
            shadowOf(android.os.Looper.getMainLooper()).idle(); Thread.sleep(10);
            dialog=(androidx.appcompat.app.AlertDialog)org.robolectric.shadows.ShadowDialog.getLatestDialog();
        } while ((!dialog.isShowing() || !"Riddle".equals(dialog.getListView().getAdapter().getItem(0))) && System.nanoTime()<deadline);
        assertEquals(1,dialog.getListView().getAdapter().getCount()); choose(dialog,"Riddle");
        awaitButton(activity,"Play");
        String uri="com.epicgames.launcher://apps/sample%3Aitem01%3ARiddle?action=launch&silent=true";
        Intent play=tap(activity,"Play");
        assertEquals(client.getCanonicalPath(),play.getStringExtra("exec_path"));
        assertFalse(EpicLaunch.isStorefront(play));
        assertTrue(windowsCommand(play).endsWith("\"EpicGamesLauncher.exe\" \""+uri+"\""));
        ShortcutManager manager=activity.getSystemService(ShortcutManager.class);
        shadowOf(manager).setIsRequestPinShortcutSupported(true);
        tap(activity,"Options"); choose(latestDialog(),"Add to home screen");
        HomeShortcutActivity pinned=Robolectric.buildActivity(HomeShortcutActivity.class,manager.getPinnedShortcuts().get(0).getIntent()).setup().get();
        Intent pinnedLaunch = shadowOf(pinned).getNextStartedActivity();
        assertEquals(uri,pinnedLaunch.getStringExtra("nth_epic_uri"));
        assertFalse(pinnedLaunch.getBooleanExtra(EpicLaunch.OPENGL, true));
        Intent storefront = new Intent(play).putExtra("nth_game_id", EpicClient.ID).putExtra(EpicLaunch.OPENGL, true);
        EpicLaunch.rememberOpenedRenderer(activity, storefront);
        assertTrue(windowsCommand(tap(activity, "Play")).endsWith("\"EpicGamesLauncher.exe\" -opengl \"" + uri + "\""));
        HomeShortcutActivity reopened = Robolectric.buildActivity(HomeShortcutActivity.class, manager.getPinnedShortcuts().get(0).getIntent()).setup().get();
        assertTrue(windowsCommand(shadowOf(reopened).getNextStartedActivity()).endsWith("\"EpicGamesLauncher.exe\" -opengl \"" + uri + "\""));
    }

    @Test @Config(sdk=35) public void epicButtonDownloadsOfficialMsiAndStartsWine() throws Exception {
        org.junit.Assume.assumeTrue("Enable Epic's live installer with NTH_EPIC_LIVE=1","1".equals(System.getenv("NTH_EPIC_LIVE")));
        MainActivity activity=home();
        createContainer(activity,new File(activity.getFilesDir(),"game-library"));
        tap(activity,"Epic"); choose(latestDialog(),"Install Epic launcher");
        Intent launch=null;
        long deadline=System.nanoTime()+java.util.concurrent.TimeUnit.SECONDS.toNanos(180);
        while (launch==null && System.nanoTime()<deadline) {
            shadowOf(android.os.Looper.getMainLooper()).idle(); Thread.sleep(30);
            launch=shadowOf(activity).getNextStartedActivity();
        }
        assertNotNull("Epic installer did not reach the Windows launcher",launch);
        assertEquals(EpicClient.ID,launch.getStringExtra("nth_game_id"));
        assertTrue(windowsCommand(launch).contains("\"msiexec.exe\" /i"));
        assertTrue(windowsCommand(launch).endsWith("EpicInstaller.msi\""));
        assertTrue(GameImport.recognized(new File(launch.getStringExtra("exec_path")),"epic.msi"));
    }

    @Test @Config(sdk=35) public void epicInstallerRemainsUsableAfterAnInterruptedDownload() throws Exception {
        File dir=RuntimeEnvironment.getApplication().getCacheDir();
        String fixture=System.getenv("NTH_EPIC_MSI");
        File msi;
        if (fixture!=null) try (InputStream in=new FileInputStream(fixture)) { msi=EpicClient.save(dir,in,new File(fixture).length()); }
        else msi=EpicClient.save(dir,new ByteArrayInputStream(msiHeader()),msiHeader().length);
        long size=msi.length();
        assertThrows(IOException.class,()->EpicClient.save(dir,new ByteArrayInputStream(new byte[]{1}),50));
        assertEquals(size,msi.length()); assertTrue(GameImport.recognized(msi,"epic.msi"));
    }

    private static byte[] steamProgram(boolean x64) throws IOException {
        String originals = System.getenv("NTH_STEAM_FIXTURES");
        if (!x64 && originals != null)
            return Files.readAllBytes(new File(originals, "client/Steam.exe").toPath());
        byte[] pe = new byte[512];
        pe[0]='M'; pe[1]='Z'; pe[60]=(byte)128;
        pe[128]='P'; pe[129]='E'; pe[132]=(byte)(x64 ? 0x64 : 0x4c);
        pe[133]=(byte)(x64 ? 0x86 : 1); pe[150]=2; pe[152]=0x0b; pe[153]=(byte)(x64 ? 2 : 1);
        return pe;
    }

    private static androidx.appcompat.app.AlertDialog latestDialog() {
        shadowOf(android.os.Looper.getMainLooper()).idle();
        androidx.appcompat.app.AlertDialog dialog = (androidx.appcompat.app.AlertDialog)
                org.robolectric.shadows.ShadowDialog.getLatestDialog();
        assertTrue(dialog.isShowing());
        return dialog;
    }

    private static void choose(androidx.appcompat.app.AlertDialog dialog, String name) {
        android.widget.ListView list = dialog.getListView();
        android.widget.ListAdapter adapter = list.getAdapter();
        for (int i = 0; i < adapter.getCount(); i++) {
            if (name.equals(adapter.getItem(i))) {
                list.performItemClick(adapter.getView(i, null, list), i, adapter.getItemId(i));
                return;
            }
        }
        fail("Missing choice " + name);
    }

    @Test public void pinnedImportUsesCurrentInstalledProgramAndController() throws Exception {
        File drive = seed("TheSpiritEngine2v106.msi", msiHeader());
        MainActivity activity = home();
        ShortcutManager manager = activity.getSystemService(ShortcutManager.class);
        shadowOf(manager).setIsRequestPinShortcutSupported(true);
        tap(activity, "Options");
        choose(latestDialog(), "Add to home screen");
        ShortcutInfo pin = manager.getPinnedShortcuts().get(0);
        assertEquals("The Spirit Engine 2", pin.getShortLabel());

        File exe = new File(drive, "Program Files/The Spirit Engine 2/The Spirit Engine 2.exe");
        Files.createDirectories(exe.getParentFile().toPath());
        Files.write(exe.toPath(), steamProgram(false));
        String id = pin.getIntent().getData().getLastPathSegment();
        activity.getSharedPreferences("games", 0).edit().putInt(id + ".controller", 5).apply();

        HomeShortcutActivity opened = Robolectric.buildActivity(HomeShortcutActivity.class, pin.getIntent()).setup().get();
        Intent launch = shadowOf(opened).getNextStartedActivity();
        assertEquals(XServerDisplayActivity.class.getName(), launch.getComponent().getClassName());
        assertEquals(exe.getCanonicalPath(), launch.getStringExtra("exec_path"));
        assertFalse(launch.getBooleanExtra("nth_installer", true));
        assertEquals(5, launch.getIntExtra("nth_profile", -1));
    }

    @Test @Config(sdk=35) public void pinnedGameContinuesAfterSharedSystemSetup() throws Exception {
        seed("game.zip", kkriegerFixture());
        MainActivity activity = home();
        ShortcutManager manager = activity.getSystemService(ShortcutManager.class);
        shadowOf(manager).setIsRequestPinShortcutSupported(true);
        tap(activity, "Options");
        choose(latestDialog(), "Add to home screen");
        RootFS.find(activity).createRFSVersionFile(RootFSInstaller.LATEST_VERSION - 1);
        Intent pin = manager.getPinnedShortcuts().get(0).getIntent();
        java.util.concurrent.atomic.AtomicInteger updates = new java.util.concurrent.atomic.AtomicInteger();
        RootFSInstaller.installIfNeeded(activity, updates::incrementAndGet);
        HomeShortcutActivity opened = Robolectric.buildActivity(HomeShortcutActivity.class, pin).setup().get();
        Intent launch;
        long deadline = System.nanoTime() + java.util.concurrent.TimeUnit.SECONDS.toNanos(40);
        do {
            shadowOf(android.os.Looper.getMainLooper()).idle();
            launch = shadowOf(opened).getNextStartedActivity();
            if (launch == null) Thread.sleep(20);
        } while (launch == null && System.nanoTime() < deadline);
        assertNotNull("The pinned game did not resume after system setup", launch);
        assertEquals(1, updates.get());
        assertEquals(RootFSInstaller.LATEST_VERSION, RootFS.find(activity).getVersion());
        assertTrue(launch.getStringExtra("exec_path").endsWith("/data/kkrieger/pno0001.exe"));
        assertEquals(5, launch.getIntExtra("nth_profile", -1));
        assertNull(shadowOf(opened).getNextStartedActivity());
    }

    @Test public void pinFromWindowsShortcutMenuLaunchesNamedEntryAndHandlesRemoval() throws Exception {
        seed("other.exe", steamProgram(false));
        MainActivity activity = home();
        com.winlator.container.Container container = new com.winlator.container.ContainerManager(activity).getContainerById(1);
        File directory = new File(container.getUserDir(), "Desktop/Adventure");
        Files.createDirectories(directory.toPath());
        File entry = new File(directory, "Runaway A Road Adventure.desktop");
        Files.write(entry.toPath(), "[Desktop Entry]\nExec=wine Runaway.exe\n".getBytes("UTF-8"));

        ShortcutManager manager = activity.getSystemService(ShortcutManager.class);
        shadowOf(manager).setIsRequestPinShortcutSupported(true);
        activity.showFragment(new com.winlator.ShortcutsFragment());
        activity.getSupportFragmentManager().executePendingTransactions();
        View screen = activity.getWindow().getDecorView();
        int width = View.MeasureSpec.makeMeasureSpec(393, View.MeasureSpec.EXACTLY);
        int height = View.MeasureSpec.makeMeasureSpec(825, View.MeasureSpec.EXACTLY);
        screen.measure(width, height);
        screen.layout(0, 0, 393, 825);
        androidx.recyclerview.widget.RecyclerView entries = screen.findViewById(com.winlator.R.id.RecyclerView);
        entries.getChildAt(0).findViewById(com.winlator.R.id.BTRun).performClick();
        screen.measure(width, height);
        screen.layout(0, 0, 393, 825);
        entries.getChildAt(0).findViewById(com.winlator.R.id.BTMenu).performClick();
        android.widget.PopupMenu menu = org.robolectric.shadows.ShadowPopupMenu.getLatestPopupMenu();
        assertTrue(menu.getMenu().performIdentifierAction(com.winlator.R.id.menu_item_pin_game, 0));
        ShortcutInfo pin = manager.getPinnedShortcuts().get(0);
        assertEquals("Runaway A Road Adventure", pin.getShortLabel());

        HomeShortcutActivity opened = Robolectric.buildActivity(HomeShortcutActivity.class, pin.getIntent()).setup().get();
        Intent launch = shadowOf(opened).getNextStartedActivity();
        assertEquals(entry.getCanonicalPath(), launch.getStringExtra("shortcut_path"));
        assertEquals(1, launch.getIntExtra("container_id", -1));
        Files.delete(entry.toPath());
        HomeShortcutActivity stale = Robolectric.buildActivity(HomeShortcutActivity.class, pin.getIntent()).setup().get();
        assertNull(shadowOf(stale).getNextStartedActivity());
        assertTrue(stale.isFinishing());
    }

    @Test public void shelfOptionsAndControllerChoicesUseWhiteTextInDarkMode() throws Exception {
        seed("game.zip", kkriegerFixture());
        MainActivity activity = home();
        assertEquals(android.graphics.Color.WHITE, button(activity.getWindow().getDecorView(), "Play").getCurrentTextColor());
        tap(activity, "Options");
        androidx.appcompat.app.AlertDialog options = latestDialog();
        assertWhiteRows(options);
        choose(options, "Choose controller");
        assertWhiteRows(latestDialog());
    }

    private static void assertWhiteRows(androidx.appcompat.app.AlertDialog dialog) {
        android.widget.ListView list = dialog.getListView();
        for (int i = 0; i < list.getAdapter().getCount(); i++) {
            android.widget.TextView label = list.getAdapter().getView(i, null, list).findViewById(android.R.id.text1);
            assertEquals(label.getText().toString(), android.graphics.Color.WHITE, label.getCurrentTextColor());
        }
    }

    @Test public void removeRequiresConfirmationAndOnlyDeletesTheSelectedImport() throws Exception {
        Application app = RuntimeEnvironment.getApplication();
        byte[] archive = kkriegerFixture();
        File drive = seed("game.zip", archive);
        File shelf = new File(app.getFilesDir(), "game-library");
        GameImport game = GameImport.list(shelf).get(0);
        File save = new File(drive, "save.dat");
        Files.createDirectories(drive.toPath());
        Files.write(save.toPath(), new byte[]{42});
        Files.createSymbolicLink(new File(game.folder, "drive-link").toPath(), drive.toPath());
        seed("other.exe", steamProgram(false));
        File original = new File(app.getCacheDir(), "original.zip");
        Files.write(original.toPath(), archive);
        String key = game.folder.getName() + ".controller";
        app.getSharedPreferences("games", 0).edit().putInt(key, 6).commit();
        MainActivity activity = home();
        tap(activity, "Options");
        choose(latestDialog(), "Remove game");
        latestDialog().getButton(-2).performClick();
        assertEquals(2, GameImport.list(shelf).size());
        assertTrue(game.folder.isDirectory());
        tap(activity, "Options");
        choose(latestDialog(), "Remove game");
        latestDialog().getButton(-1).performClick();
        long deadline = System.nanoTime() + java.util.concurrent.TimeUnit.SECONDS.toNanos(5);
        do {
            shadowOf(android.os.Looper.getMainLooper()).idle();
            if (!app.getSharedPreferences("games", 0).contains(key)) break;
            Thread.sleep(10);
        } while (System.nanoTime() < deadline);
        assertFalse(app.getSharedPreferences("games", 0).contains(key));
        assertEquals(1, app.getSharedPreferences("games", 0).getInt("container", 0));
        assertEquals("other", GameImport.list(shelf).get(0).title);
        assertEquals(1, GameImport.list(shelf).size());
        assertFalse(game.folder.exists());
        assertArrayEquals(new byte[]{42}, Files.readAllBytes(save.toPath()));
        try (InputStream in = Files.newInputStream(original.toPath())) {
            // Reimport the original archive with identical bytes and verify its layout can be used again.
            assertEquals(".kkrieger", GameImport.fromStream(shelf, "game.zip", in).title);
        }
        assertEquals(2, GameImport.list(shelf).size());
    }

    @Test public void gameOptionsSkinPickerPreviewsAndOnlySavesOnApply() throws Exception {
        seed("game.zip", kkriegerFixture());
        MainActivity activity = home();
        tap(activity, "Options");
        choose(latestDialog(), "Controller skin");
        androidx.appcompat.app.AlertDialog picker = latestDialog();
        View root = picker.getWindow().getDecorView();
        button(root, "Magenta pulse").performClick();
        picker.getButton(-2).performClick();
        assertEquals("classic", new com.winlator.inputcontrols.InputControlsManager(activity).getProfile(5).getSkin().id);
        tap(activity, "Options");
        choose(latestDialog(), "Controller skin");
        picker = latestDialog();
        root = picker.getWindow().getDecorView();
        button(root, "Custom color").performClick();
        java.util.ArrayList<View> matches = new java.util.ArrayList<>();
        root.findViewsWithText(matches, "Custom controller color in hexadecimal", View.FIND_VIEWS_WITH_CONTENT_DESCRIPTION);
        android.widget.EditText hex = (android.widget.EditText)matches.get(0);
        hex.setText("#00ZZZZ");
        assertFalse(picker.getButton(-1).isEnabled());
        hex.setText("#ac40ef");
        assertTrue(picker.getButton(-1).isEnabled());
        picker.getButton(-1).performClick();
        shadowOf(android.os.Looper.getMainLooper()).idle();
        assertEquals("#AC40EF", new com.winlator.inputcontrols.InputControlsManager(activity).getProfile(5).getSkin().id);
    }

    @Test @Config(sdk = 35, qualifiers = "en-w393dp-h825dp-port-mdpi")
    @org.robolectric.annotation.GraphicsMode(org.robolectric.annotation.GraphicsMode.Mode.NATIVE)
    public void inputControlsLetsYouPreviewAndApplyASkinToTheSelectedProfile() throws Exception {
        MainActivity activity = home();
        com.winlator.InputControlsFragment fragment = new com.winlator.InputControlsFragment(6);
        activity.getSupportFragmentManager().beginTransaction()
                .replace(com.winlator.R.id.FLFragmentContainer, fragment).commitNow();
        shadowOf(android.os.Looper.getMainLooper()).idle();
        Button open = fragment.requireView().findViewById(com.winlator.R.id.BTControllerSkin);
        assertTrue(open.isEnabled());
        open.performClick();
        androidx.appcompat.app.AlertDialog dialog = latestDialog();
        View dialogView = dialog.getWindow().getDecorView();
        button(dialogView, "Magenta pulse").performClick();
        String preview = System.getenv("NTH_SKIN_PREVIEW");
        if (preview != null) {
            shadowOf(android.os.Looper.getMainLooper()).idleFor(300, java.util.concurrent.TimeUnit.MILLISECONDS);
            button(dialogView, "Classic").jumpDrawablesToCurrentState();
            button(dialogView, "Magenta pulse").jumpDrawablesToCurrentState();
            View screen = activity.getWindow().getDecorView();
            screen.measure(View.MeasureSpec.makeMeasureSpec(393, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(825, View.MeasureSpec.EXACTLY));
            screen.layout(0, 0, 393, 825);
            dialogView.measure(View.MeasureSpec.makeMeasureSpec(360, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(780, View.MeasureSpec.AT_MOST));
            int h = dialogView.getMeasuredHeight();
            dialogView.layout(0, 0, 360, h);
            android.graphics.Bitmap image = android.graphics.Bitmap.createBitmap(393, 825, android.graphics.Bitmap.Config.ARGB_8888);
            android.graphics.Canvas canvas = new android.graphics.Canvas(image);
            screen.draw(canvas);
            canvas.drawColor(0x99000000);
            canvas.translate(16, (825 - h) / 2f);
            dialogView.draw(canvas);
            try (OutputStream out = Files.newOutputStream(new File(preview).toPath())) {
                assertTrue(image.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, out));
            }
        }
        dialog.getButton(-1).performClick();
        shadowOf(android.os.Looper.getMainLooper()).idle();
        assertEquals("Controller skin · Magenta pulse", open.getText().toString());
        assertEquals("pulse", new com.winlator.inputcontrols.InputControlsManager(activity).getProfile(6).getSkin().id);
    }

    private static androidx.appcompat.app.AlertDialog storeDialog(MainActivity activity, String store) throws Exception {
        assertNull(tap(activity, store));
        long deadline = System.nanoTime() + java.util.concurrent.TimeUnit.SECONDS.toNanos(8);
        do {
            shadowOf(android.os.Looper.getMainLooper()).idle();
            android.app.Dialog shown = org.robolectric.shadows.ShadowDialog.getLatestDialog();
            if (shown instanceof androidx.appcompat.app.AlertDialog && shown.isShowing()) return (androidx.appcompat.app.AlertDialog)shown;
            Thread.sleep(15);
        } while (System.nanoTime() < deadline);
        throw new AssertionError("The " + store + " menu did not open");
    }

    @Test public void steamMenuOffersInstallThenOpensInstalledClientInSameDrive() throws Exception {
        File drive = seed("other.exe", steamProgram(false));
        MainActivity activity = home();
        androidx.appcompat.app.AlertDialog first = storeDialog(activity, "Steam");
        assertEquals("Install Steam", first.getButton(-1).getText().toString());
        first.dismiss();
        File client = new File(drive, "Program Files (x86)/steam/Steam.exe");
        Files.createDirectories(client.getParentFile().toPath());
        Files.write(client.toPath(), steamProgram(false));
        androidx.appcompat.app.AlertDialog next = storeDialog(activity, "Steam");
        assertEquals("Open Steam", next.getButton(-1).getText().toString());
        next.getButton(-1).performClick();
        shadowOf(android.os.Looper.getMainLooper()).idle();
        Intent launch = shadowOf(activity).getNextStartedActivity();
        assertEquals(client.getAbsolutePath(), launch.getStringExtra("exec_path"));
        assertEquals(1, launch.getIntExtra("container_id", -1));
        assertEquals(0, launch.getIntExtra("nth_profile", -1));
        assertEquals(SteamClient.REPORT_ID, launch.getStringExtra("nth_game_id"));
        assertTrue(windowsCommand(launch).endsWith("\"Steam.exe\""));
        assertTrue(windowsCommand(launch).contains(com.winlator.core.StringUtils.escapeDOSPath("Program Files (x86)")));
    }

    @Test public void steamRecognizesMoved64BitClientAndSkipsInvalidRegistryPath() throws Exception {
        File drive = seed("other.exe", steamProgram(false));
        File prefix = drive.getParentFile();
        com.winlator.container.Container container = new com.winlator.container.Container(1);
        container.setRootDir(prefix.getParentFile());
        File client = new File(drive, "Games/My Steam/STEAM.EXE");
        Files.createDirectories(client.getParentFile().toPath());
        Files.write(client.toPath(), steamProgram(true));
        File registry = new File(prefix,"user.reg");
        try (com.winlator.core.WineRegistryEditor user = new com.winlator.core.WineRegistryEditor(registry)) {
            user.setCreateKeyIfNotExist(true);
            user.setStringValue("Software\\Valve\\Steam", "SteamExe", "C:/games/my steam/steam.exe");
        }
        assertEquals(client, SteamClient.installed(container));
        try (com.winlator.core.WineRegistryEditor user = new com.winlator.core.WineRegistryEditor(registry)) {
            user.setStringValue("Software\\Valve\\Steam", "SteamExe", "C:/../steam.exe");
        }
        assertNull(SteamClient.installed(container));
        try (com.winlator.core.WineRegistryEditor system = new com.winlator.core.WineRegistryEditor(new File(prefix, "system.reg"))) {
            system.setCreateKeyIfNotExist(true);
            system.setStringValue("Software\\Wow6432Node\\Valve\\Steam", "InstallPath", "C:\\games\\my steam");
        }
        assertEquals(client, SteamClient.installed(container));
    }

    @Test public void unsuccessfulSteamDownloadLeavesPreviousInstallerIntact() throws Exception {
        File shelf = new File(RuntimeEnvironment.getApplication().getFilesDir(), "game-library");
        String originals = System.getenv("NTH_STEAM_FIXTURES");
        byte[] expected = originals == null ? steamProgram(false) : Files.readAllBytes(new File(originals, "SteamSetup.exe").toPath());
        File setup = SteamClient.saveInstaller(shelf, new ByteArrayInputStream(expected), expected.length);
        assertThrows(IOException.class, () -> SteamClient.saveInstaller(shelf, new ByteArrayInputStream(expected), expected.length + 1));
        assertThrows(IOException.class, () -> SteamClient.saveInstaller(shelf, new ByteArrayInputStream(new byte[80]), -1));
        assertArrayEquals(expected, Files.readAllBytes(setup.toPath()));
        assertArrayEquals(new String[]{"SteamSetup.exe"}, setup.getParentFile().list());
        assertTrue(GameImport.list(shelf).isEmpty());
    }

    @Test @Config(sdk=35) public void officialSteamDownloadStartsThroughWindowsLauncher() throws Exception {
        org.junit.Assume.assumeTrue("Enable the live Valve download with NTH_STEAM_LIVE=1", "1".equals(System.getenv("NTH_STEAM_LIVE")));
        seed("other.exe", steamProgram(false));
        MainActivity activity = home();
        storeDialog(activity, "Steam").getButton(-1).performClick();
        long deadline = System.nanoTime() + java.util.concurrent.TimeUnit.SECONDS.toNanos(65);
        Intent launch = null;
        while (launch == null && System.nanoTime() < deadline) {
            shadowOf(android.os.Looper.getMainLooper()).idle();
            launch = shadowOf(activity).getNextStartedActivity();
            Thread.sleep(25);
        }
        assertNotNull("Valve download did not reach the Windows launcher", launch);
        assertEquals(SteamClient.REPORT_ID, launch.getStringExtra("nth_game_id"));
        assertEquals(1, launch.getIntExtra("container_id", -1));
        assertFalse(launch.getBooleanExtra("nth_installer", true));
        assertTrue(GameImport.recognized(new File(launch.getStringExtra("exec_path")), "steamsetup.exe"));
        String command = windowsCommand(launch);
        assertTrue(command, command.contains("G:") && command.contains(com.winlator.core.StringUtils.escapeDOSPath("Steam Setup")) && command.endsWith("\"SteamSetup.exe\""));
    }

    @Test @Config(sdk=35, qualifiers="en-w393dp-h825dp-port-mdpi")
    @org.robolectric.annotation.GraphicsMode(org.robolectric.annotation.GraphicsMode.Mode.NATIVE)
    public void styledShelfKeepsGameAndSteamActionsVisible() throws Exception {
        seed("pno0001.exe", steamProgram(false));
        seed("TheSpiritEngine2v106.msi", msiHeader());
        MainActivity activity = home();
        View root = activity.getWindow().getDecorView();
        root.measure(View.MeasureSpec.makeMeasureSpec(393, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(825, View.MeasureSpec.EXACTLY));
        root.layout(0, 0, 393, 825);
        View scene = root.findViewById(com.winlator.R.id.library_scenery);
        android.widget.ScrollView scroll = root.findViewById(com.winlator.R.id.library_scroll);
        assertEquals(393, scene.getWidth());
        assertEquals(scroll.getHeight(), scene.getHeight());
        writeShelfPreview(root, "NTH_SHELF_PREVIEW");
        for (String name : new String[]{"Import game", "Steam", "GOG", "Epic", "Play", "Install"}) {
            Button action = button(root, name);
            assertTrue(name + (action == null ? " missing" : " shown=" + action.isShown() + " size=" + action.getWidth() + "x" + action.getHeight()), action != null && action.isShown() && action.getHeight() >= 48 && action.getWidth() >= 48);
        }

        // Resize the same activity, as happens on rotation or split-screen on this app.
        root.measure(View.MeasureSpec.makeMeasureSpec(825, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(393, View.MeasureSpec.EXACTLY));
        root.layout(0, 0, 825, 393);
        android.widget.ImageView art = (android.widget.ImageView)scene;
        assertEquals(825, scene.getWidth());
        assertTrue(art.getDrawable().getIntrinsicWidth() > art.getDrawable().getIntrinsicHeight());
        writeShelfPreview(root, "NTH_SHELF_WIDE_PREVIEW");
        int[] before = new int[2];
        int[] after = new int[2];
        scene.getLocationInWindow(before);
        scroll.scrollTo(0, 300);
        assertTrue(scroll.getScrollY() > 0);
        scene.getLocationInWindow(after);
        assertArrayEquals(before, after);
    }

    private static void writeShelfPreview(View root, String variable) throws IOException {
        String path = System.getenv(variable);
        if (path == null) return;
        android.graphics.Bitmap image = android.graphics.Bitmap.createBitmap(
                root.getWidth(), root.getHeight(), android.graphics.Bitmap.Config.ARGB_8888);
        root.draw(new android.graphics.Canvas(image));
        try (OutputStream out = Files.newOutputStream(new File(path).toPath())) {
            assertTrue(image.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, out));
        }
    }
}
