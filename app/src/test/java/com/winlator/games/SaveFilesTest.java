package com.winlator.games;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import java.io.*;
import java.nio.file.Files;
import java.util.*;
import java.util.zip.*;
import static org.junit.Assert.*;

public class SaveFilesTest {
    @Rule public TemporaryFolder tmp=new TemporaryFolder();

    @Test public void runawaySaveFolderRoundTripsAndKeepsUnrelatedFiles() throws Exception {
        File drive=tmp.newFolder("drive_c");
        String path="GOG Games/Runaway - A Road Adventure/SAVEGAME";
        File folder=new File(drive,path); Files.createDirectories(folder.toPath());
        Map<String,byte[]> originals=new HashMap<>();
        String fixture=System.getenv("NTH_RUNAWAY_SAVES");
        if (fixture==null) originals.put("SAVEGAME.001",new byte[]{1,4,8,13});
        else for (File f:Objects.requireNonNull(new File(fixture).listFiles())) originals.put(f.getName(),Files.readAllBytes(f.toPath()));
        assertFalse(originals.isEmpty());
        for (String n:originals.keySet()) Files.write(new File(folder,n).toPath(),originals.get(n));
        assertEquals(folder.getCanonicalFile(),SaveFiles.suggested(drive,"Runaway: A Road Adventure",null));
        ByteArrayOutputStream out=new ByteArrayOutputStream();
        SaveFiles.backup(folder,"id",out);
        for (String n:originals.keySet()) Files.write(new File(folder,n).toPath(),new byte[]{0});
        Files.write(new File(folder,"other-slot").toPath(),new byte[]{9});
        assertThrows(IOException.class,()->SaveFiles.restore(drive,path,"other-game",new ByteArrayInputStream(out.toByteArray())));
        SaveFiles.restore(drive,path,"id",new ByteArrayInputStream(out.toByteArray()));
        for (String n:originals.keySet()) assertArrayEquals(n,originals.get(n),Files.readAllBytes(new File(folder,n).toPath()));
        assertArrayEquals(new byte[]{9},Files.readAllBytes(new File(folder,"other-slot").toPath()));
    }

    @Test public void invalidBackupAndInterruptedSwapKeepOriginals() throws Exception {
        File drive=tmp.newFolder("drive_c"); File target=new File(drive,"saves"); assertTrue(target.mkdir());
        Files.write(new File(target,"slot").toPath(),new byte[]{7});
        ByteArrayOutputStream out=new ByteArrayOutputStream();
        try (ZipOutputStream zip=new ZipOutputStream(out)) {
            zip.putNextEntry(new ZipEntry("nth-game-desk.properties")); zip.write("game=id\nformat=1\n".getBytes("UTF-8"));
            zip.putNextEntry(new ZipEntry("saves/slot")); zip.write(0);
            zip.putNextEntry(new ZipEntry("saves/../escape")); zip.write(0);
        }
        assertThrows(IOException.class,()->SaveFiles.restore(drive,"saves","id",new ByteArrayInputStream(out.toByteArray())));
        File work=new File(drive.getParentFile(),".nth-save-restore"); assertTrue(work.mkdir());
        Files.write(new File(work,"target").toPath(),"saves".getBytes("UTF-8"));
        Files.move(target.toPath(),new File(work,"previous").toPath());
        SaveFiles.recoverInterrupted(drive);
        assertArrayEquals(new byte[]{7},Files.readAllBytes(new File(target,"slot").toPath()));
        assertFalse(new File(drive,"escape").exists()); assertFalse(work.exists());
    }
}
