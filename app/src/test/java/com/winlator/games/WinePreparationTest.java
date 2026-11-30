package com.winlator.games;

import android.content.Context;
import com.winlator.container.Container;
import com.winlator.core.TarCompressorUtils;
import com.winlator.core.WineInfo;
import com.winlator.core.WineRegistryEditor;
import com.winlator.core.WineUtils;
import com.winlator.xenvironment.RootFS;
import com.winlator.xenvironment.components.VortekRendererComponent;
import com.winlator.core.KeyValueSet;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@Config(sdk={28,35})
public class WinePreparationTest {
    @Test public void appliesRealWineSettingsOnFirstLaunchAndRetry() throws Exception {
        Context app = RuntimeEnvironment.getApplication();
        File home = new File(RootFS.find(app).getRootDir(), "home/xuser");
        File prefix = new File(home, ".wine");
        assertTrue(prefix.mkdirs());
        assertTrue(TarCompressorUtils.extract(TarCompressorUtils.Type.ZSTD, app, "container_pattern.tzst",
                home, (target, size) -> target.getName().matches("(system|user)\\.reg") ? target : null));
        File systemFile = new File(prefix, "system.reg");
        File userFile = new File(prefix, "user.reg");
        assertTrue(systemFile.length() > 3000000);
        Container container = new Container(1);
        container.setRootDir(home);
        for (int attempt = 0; attempt < 2; attempt++) {
            WineUtils.applySystemTweaks(app, WineInfo.MAIN_WINE_INFO);
            WineUtils.changeServicesStatus(container, Container.STARTUP_SELECTION_NORMAL);
            WineUtils.changeBrowsersRegistryKey(container, true);
            try (WineRegistryEditor system = new WineRegistryEditor(systemFile);
                 WineRegistryEditor user = new WineRegistryEditor(userFile)) {
                assertEquals("REGfile", system.getStringValue("Software\\Classes\\.reg", null));
                assertEquals("cdrom", system.getStringValue("Software\\Wine\\Drives", "x:"));
                assertEquals("x11", user.getStringValue("Software\\Wine\\Drivers", "Graphics"));
                String control = system.getSymlinkValue("System\\CurrentControlSet", "SymbolicLinkValue");
                assertNotNull(control);
                assertEquals(Integer.valueOf(3), system.getDwordValue(control + "\\Services\\MSIServer", "Start"));
                assertEquals("C:\\windows\\winhandler.exe /url", user.getStringValue("Software\\Wine\\WineBrowser", "Browsers"));
            }
        }
    }

    @Test public void editsUnicodeAndContinuationLinesWithoutTouchingSiblingKeys() throws Exception {
        File path = new File(RuntimeEnvironment.getApplication().getFilesDir(), "edge.reg");
        String untouched = "[Gamepad] 2\r\n#time=abcd\r\n\"Path\"=\"星🎮\"\r\n";
        String header = "WINE REGISTRY Version 2\r\n";
        String source = header + "[Game] 1\r\n\"Bytes\"=hex:01,\\\r\n  02,03\r\n\r\n" +
                "[Game\\\\Child] 1\r\n@=\"old\"\r\n\r\n" + untouched;
        Files.write(path.toPath(), source.getBytes(StandardCharsets.UTF_8));
        try (WineRegistryEditor registry = new WineRegistryEditor(path)) {
            assertArrayEquals(new byte[]{1,2,3}, registry.getHexValues("Game", "Bytes"));
            registry.setStringValue("Game\\Child", null, "🎮\\save");
            assertEquals("🎮\\save", registry.getStringValue("Game\\Child", null));
            assertTrue(registry.removeKey("Game", true));
            assertEquals("星🎮", registry.getStringValue("Gamepad", "Path"));
        }
        assertEquals(header + untouched, new String(Files.readAllBytes(path.toPath()), StandardCharsets.UTF_8));
    }

    @Test public void savedCustomDriverSettingsStillUseSystemVulkan() {
        KeyValueSet legacy = new KeyValueSet("adrenotoolsDriver=old-driver,framerate=30,imageCacheSize=128");
        VortekRendererComponent.Options options = VortekRendererComponent.Options.fromKeyValueSet(legacy);
        assertEquals(30, options.maxFramerate);
        assertEquals(128, options.imageCacheSize);
        assertEquals(VortekRendererComponent.VK_MAX_VERSION, options.vkMaxVersion);
    }

    @Test public void openGlStartupCanConfigureVortekWithoutLoadingNativeVulkan() {
        // The Linux test JVM has no Android Vortek library. Configuration must be lazy.
        VortekRendererComponent.Options options = VortekRendererComponent.Options.fromKeyValueSet(
                new KeyValueSet());
        new VortekRendererComponent(null, null, options);
    }
}
