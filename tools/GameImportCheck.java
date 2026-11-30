package com.winlator.games;

import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.zip.*;

/** Host-side check using the same importer invoked by the system file picker. */
public final class GameImportCheck {
    private static void require(boolean test, String what) {
        if (!test) throw new AssertionError(what);
        System.out.println("PASS  "+what);
    }
    private static GameImport load(File shelf,File input) throws IOException {
        try (InputStream in=new FileInputStream(input)) { return GameImport.fromStream(shelf,input.getName(),in); }
    }
    private static byte[] zip(String[] paths,byte[] content) throws IOException {
        ByteArrayOutputStream buffer=new ByteArrayOutputStream();
        try (ZipOutputStream z=new ZipOutputStream(buffer)) {
            for (String path:paths) {
                z.putNextEntry(new ZipEntry(path)); z.write(content); z.closeEntry();
            }
        }
        return buffer.toByteArray();
    }
    private static void rejects(File shelf,String file,byte[] bytes) throws IOException {
        try { GameImport.fromStream(shelf,file,new ByteArrayInputStream(bytes)); }
        catch (IOException expected) { require(!new File(shelf,".importing").exists(),"Clean rollback for "+file); return; }
        throw new AssertionError("Accepted "+file);
    }
    public static void main(String[] args) throws Exception {
        File shelf=new File(args[0]); File archive=new File(args[1]); File msi=new File(args[2]);
        GameImport fps=load(shelf,archive);
        require(fps.title.equals(".kkrieger") && fps.programs.equals(Collections.singletonList("kkrieger/pno0001.exe")),"Find .kkrieger executable in ZIP");
        File exe=fps.program(fps.programs.get(0));
        require(exe.length()==97280 && new File(exe.getParentFile(),"readme.txt").isFile(),"Preserve executable and sibling readme");
        require(fps.folder.equals(load(shelf,archive).folder),"Re-import preserves existing entry");
        GameImport rpg=load(shelf,msi);
        require(rpg.title.equals("The Spirit Engine 2") && rpg.program(msi.getName()).length()==msi.length(),"Stream complete Spirit Engine 2 MSI");
        require(Files.mismatch(msi.toPath(), rpg.program(msi.getName()).toPath()) == -1,"MSI preserved byte for byte");
        require(load(shelf,exe).programs.equals(Collections.singletonList("pno0001.exe")),"Direct EXE import");
        byte[] pe=Files.readAllBytes(exe.toPath());
        GameImport multi=GameImport.fromStream(shelf,"Several.zip",new ByteArrayInputStream(zip(new String[]{"First.exe","disk B/Second.exe"},pe)));
        require(multi.programs.size()==2,"Keep both selectable executables in multi-EXE ZIP");
        rejects(shelf,"outside.zip",zip(new String[]{"../outside.exe"},pe));
        rejects(shelf,"duplicates.zip",zip(new String[]{"RUN.exe","run.exe"},pe));
        rejects(shelf,"unrecognized.exe",new byte[64]);
        rejects(shelf,"wrong-class.msi",Arrays.copyOf(pe,512));
        rejects(shelf,"no-program.zip",zip(new String[]{"notes.txt"},new byte[]{1}));
        require(GameImport.list(shelf).size()==4,"Re-open shelf after failed imports");
    }
}
