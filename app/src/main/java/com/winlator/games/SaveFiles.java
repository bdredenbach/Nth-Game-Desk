package com.winlator.games;

import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.zip.*;

/** A game-specific ZIP. Restore is staged beside the Wine drive so the final directory moves are atomic. */
final class SaveFiles {
    private static final long MAX_BYTES=2L*1024*1024*1024;
    private static final int MAX_ENTRIES=10000;
    private static final String HEADER="nth-game-desk.properties";
    private static final String WORK=".nth-save-restore";

    static File suggested(File drive,String title,File program) {
        if (!title.toLowerCase(Locale.ROOT).contains("runaway")) return null;
        List<File> parents=new ArrayList<>();
        if (program!=null && program.getName().toLowerCase(Locale.ROOT).endsWith(".exe")) parents.add(program.getParentFile());
        for (String root:new String[]{"GOG Games","Program Files","Program Files (x86)"}) {
            File[] games=new File(drive,root).listFiles(f->f.isDirectory() && f.getName().toLowerCase(Locale.ROOT).contains("runaway"));
            if (games!=null) for (File game:games) {
                String key=game.getName().replaceAll("[^a-zA-Z0-9]","").toLowerCase(Locale.ROOT);
                String wanted=title.replaceAll("[^a-zA-Z0-9]","").toLowerCase(Locale.ROOT);
                if (wanted.equals(key) || ("runaway".equals(key) && wanted.contains("aroadadventure"))) parents.add(game);
            }
        }
        Set<File> matches=new LinkedHashSet<>();
        for (File parent:parents) {
            File[] dirs=parent.listFiles(f->f.isDirectory() && f.getName().equalsIgnoreCase("SAVEGAME"));
            if (dirs!=null) for (File f:dirs) try {
                if (f.getCanonicalFile().toPath().startsWith(drive.getCanonicalFile().toPath()) && !Files.isSymbolicLink(f.toPath())) matches.add(f.getCanonicalFile());
            } catch (IOException ignored) { }
        }
        return matches.size()==1?matches.iterator().next():null;
    }


    static void backup(File dir,String id,OutputStream output) throws IOException {
        if (!dir.isDirectory() || Files.isSymbolicLink(dir.toPath())) throw new IOException("Choose an existing save folder.");
        long[] budget={MAX_ENTRIES,MAX_BYTES,0};
        try (ZipOutputStream zip=new ZipOutputStream(new BufferedOutputStream(output))) {
            zip.putNextEntry(new ZipEntry(HEADER));
            Properties info=new Properties(); info.setProperty("game",id); info.setProperty("format","1"); info.store(zip,null);
            zip.closeEntry();
            writeDirectory(dir,dir,zip,budget);
            if (budget[2]==0) throw new IOException("This folder contains no save files.");
        }
    }

    private static void writeDirectory(File root,File dir,ZipOutputStream zip,long[] budget) throws IOException {
        File[] files=dir.listFiles();
        if (files==null) throw new IOException("Cannot read "+dir.getName()+".");
        for (File f:files) {
            if (--budget[0]<0) throw new IOException("Too many save files.");
            if (Files.isSymbolicLink(f.toPath())) throw new IOException("Choose a save folder without symbolic links.");
            String relative=root.toPath().relativize(f.toPath()).toString();
            GameImport.inside(root,relative);
            String name="saves/"+relative+(f.isDirectory()?"/":"");
            ZipEntry entry=new ZipEntry(name);
            entry.setTime(f.lastModified()); zip.putNextEntry(entry);
            if (f.isFile()) try (InputStream in=new FileInputStream(f)) { copy(in,zip,budget); budget[2]++; }
            else if (!f.isDirectory()) throw new IOException("Unsupported save file.");
            zip.closeEntry();
            if (f.isDirectory()) writeDirectory(root,f,zip,budget);
        }
    }

    private static void copy(InputStream in,OutputStream out,long[] budget) throws IOException {
        byte[] b=new byte[65536]; int n;
        while ((n=in.read(b))!=-1) {
            budget[1]-=n;
            if (budget[1]<0) throw new IOException("Save files exceed 2 GiB.");
            out.write(b,0,n);
        }
    }

    static synchronized void restore(File drive,String relative,String id,InputStream input) throws IOException {
        recover(drive);
        File target=GameImport.inside(drive,relative);
        File work=new File(drive.getParentFile(),WORK);
        Files.createDirectory(work.toPath());
        try {
            File archive=new File(work,"backup.zip");
            try (OutputStream out=new FileOutputStream(archive)) { copy(input,out,new long[]{0,MAX_BYTES+16*1024*1024}); }
            File stage=new File(work,"next");
            Files.createDirectory(stage.toPath());
            if (target.exists()) copyExisting(target,stage);
            extract(archive,stage,id);
            // Write the complete journal before touching the live directory.
            File journal=new File(work,"target");
            Files.write(journal.toPath(),relative.getBytes(java.nio.charset.StandardCharsets.UTF_8));
            if (target.exists()) Files.move(target.toPath(),new File(work,"previous").toPath(),StandardCopyOption.ATOMIC_MOVE);
            Files.move(stage.toPath(),target.toPath(),StandardCopyOption.ATOMIC_MOVE);
        } finally { recover(drive); }
    }

    static void recoverInterrupted(File drive) throws IOException {
        if (new File(new File(drive.getParentFile(),WORK),"previous").exists()) recover(drive);
    }

    static synchronized void recover(File drive) throws IOException {
        File work=new File(drive.getParentFile(),WORK);
        if (!work.exists()) return;
        File old=new File(work,"previous");
        if (old.exists()) {
            String path=new String(Files.readAllBytes(new File(work,"target").toPath()),java.nio.charset.StandardCharsets.UTF_8);
            File target=GameImport.inside(drive,path);
            if (!target.exists()) Files.move(old.toPath(),target.toPath(),StandardCopyOption.ATOMIC_MOVE);
        }
        GameImport.clear(work);
    }

    private static void copyExisting(File from,File to) throws IOException {
        File[] files=from.listFiles();
        if (files==null) throw new IOException("Cannot read the selected save folder.");
        for (File f:files) {
            if (Files.isSymbolicLink(f.toPath())) throw new IOException("Choose a save folder without symbolic links.");
            File dest=new File(to,f.getName());
            if (f.isDirectory()) { Files.createDirectory(dest.toPath()); copyExisting(f,dest); }
            else if (f.isFile()) Files.copy(f.toPath(),dest.toPath(),StandardCopyOption.COPY_ATTRIBUTES);
            else throw new IOException("Unsupported save file.");
        }
    }

    private static void extract(File archive,File stage,String id) throws IOException {
        try (ZipFile zip=new ZipFile(archive)) {
            ZipEntry meta=zip.getEntry(HEADER);
            if (meta==null || meta.getSize()>4096 || zip.size()>MAX_ENTRIES+1) throw new IOException("Invalid Nth save backup.");
            Properties info=new Properties();
            try (InputStream in=zip.getInputStream(meta)) { info.load(in); }
            if (!id.equals(info.getProperty("game")) || !"1".equals(info.getProperty("format")))
                throw new IOException("Choose a backup made for this shelf game.");
            long[] budget={0,MAX_BYTES};
            Set<String> seen=new HashSet<>();
            Enumeration<? extends ZipEntry> entries=zip.entries();
            while (entries.hasMoreElements()) {
                ZipEntry entry=entries.nextElement();
                String name=entry.getName();
                if (!seen.add(name.toLowerCase(Locale.ROOT))) throw new IOException("Duplicate save entry.");
                if (HEADER.equals(name)) continue;
                if (!name.startsWith("saves/") || name.contains("\\")) throw new IOException("Invalid save entry.");
                String relative=name.substring(6);
                if (entry.isDirectory() && !relative.isEmpty()) relative=relative.substring(0,relative.length()-1);
                File dest=GameImport.inside(stage,relative);
                if (entry.isDirectory()) Files.createDirectories(dest.toPath());
                else {
                    Files.createDirectories(dest.getParentFile().toPath());
                    CRC32 crc=new CRC32();
                    try (InputStream in=new CheckedInputStream(zip.getInputStream(entry),crc);
                         OutputStream out=new FileOutputStream(dest)) { copy(in,out,budget); }
                    if (crc.getValue()!=entry.getCrc() || dest.length()!=entry.getSize()) throw new IOException("Damaged save backup.");
                    if (entry.getTime()>=0) dest.setLastModified(entry.getTime());
                }
            }
        }
    }
}
