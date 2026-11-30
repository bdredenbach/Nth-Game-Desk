package com.winlator.games;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.Assert.*;

public class GogImportTest {
    @Rule public TemporaryFolder tmp = new TemporaryFolder();

    private static final String SETUP = "setup_game.exe";
    private static GameImport.OpenPart data(byte... bytes) {
        return () -> new ByteArrayInputStream(bytes);
    }

    private static GameImport.OpenPart setup() {
        byte[] pe = new byte[100];
        pe[0]='M'; pe[1]='Z'; pe[60]=64; pe[64]='P'; pe[65]='E';
        pe[68]=0x4c; pe[69]=1; pe[86]=2; pe[88]=0x0b; pe[89]=1;
        return data(pe);
    }

    @Test public void importsSingleAndMultipartSetsWithOrderIndependentContentIds() throws Exception {
        File shelf = tmp.newFolder();
        Map<String, GameImport.OpenPart> parts = new LinkedHashMap<>();
        parts.put(SETUP, setup());
        GameImport single = GameImport.fromGog(shelf, parts);
        parts.put("setup_game-1.bin", data((byte)1));
        GameImport multi = GameImport.fromGog(shelf, parts);
        parts.remove(SETUP);
        parts.put(SETUP, setup());
        assertEquals(multi.folder, GameImport.fromGog(shelf, parts).folder);
        assertNotEquals(single.folder, multi.folder);
        assertEquals(1, multi.programs.size());
        parts.put("setup_game-1.bin", data((byte)2));
        assertNotEquals(multi.folder, GameImport.fromGog(shelf, parts).folder);
        assertArrayEquals(new byte[]{1}, Files.readAllBytes(multi.program("setup_game-1.bin").toPath()));
    }

    @Test public void releasingAndReimportingPreservesTheGameAndUnrelatedData() throws Exception {
        File shelf=tmp.newFolder();
        Map<String, GameImport.OpenPart> parts=new LinkedHashMap<>();
        parts.put(SETUP,setup()); parts.put("extras.bin",data((byte)3));
        GameImport game=GameImport.fromGog(shelf,parts);
        Files.write(game.program("player.sav").toPath(),new byte[]{7});
        assertEquals(101,game.cacheSize());
        GameImport.releaseInstaller(game);
        assertFalse(game.hasInstaller());
        assertEquals(0,game.cacheSize());
        assertFalse(game.program("extras.bin").exists());
        assertEquals(game.title,GameImport.read(game.folder).title);
        GameImport restored=GameImport.fromGog(shelf,parts);
        assertEquals(game.folder,restored.folder);
        assertTrue(restored.hasInstaller());
        assertArrayEquals(new byte[]{7},Files.readAllBytes(restored.program("player.sav").toPath()));
        assertArrayEquals(new byte[]{3},Files.readAllBytes(restored.program("extras.bin").toPath()));
    }

    @Test public void rejectsInvalidSetsAndRecoversFromInterruptedCopies() throws Exception {
        File shelf = tmp.newFolder();
        Map<String, GameImport.OpenPart> parts = new LinkedHashMap<>();
        parts.put(SETUP, setup());
        GameImport existing = GameImport.fromGog(shelf, parts);
        for (String bad : new String[]{"other.exe", "../bad.bin", "SETUP_GAME.EXE", "other-1.bin", "setup_game-2.bin"}) {
            parts.put(bad, data((byte)1));
            assertThrows(IOException.class, () -> GameImport.fromGog(shelf, parts));
            parts.remove(bad);
        }
        parts.put("setup_game-1.bin", data());
        assertThrows(IOException.class, () -> GameImport.fromGog(shelf, parts));
        parts.put("setup_game-1.bin", () -> { throw new IOException("Interrupted"); });
        assertThrows(IOException.class, () -> GameImport.fromGog(shelf, parts));
        parts.remove(SETUP);
        assertThrows(IOException.class, () -> GameImport.fromGog(shelf, parts));
        parts.clear();
        parts.put(SETUP, data((byte)42));
        assertThrows(IOException.class, () -> GameImport.fromGog(shelf, parts));
        assertArrayEquals(new String[]{existing.folder.getName()}, shelf.list());
        parts.put(SETUP, setup());
        assertEquals(existing.folder, GameImport.fromGog(shelf, parts).folder);
    }
}
