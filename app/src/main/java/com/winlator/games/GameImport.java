package com.winlator.games;

import java.io.*;
import java.nio.file.*;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/** Streams picker content to private storage and publishes a completed game in one rename. */
public final class GameImport {
    private static final long MAX_BYTES = 4096L * 1024 * 1024;
    private static final int MAX_FILES = 32768;
    private static final Pattern NUMBERED_BIN = Pattern.compile("(?i)^(.+)-([0-9]+)\\.bin$");
    private static final byte[] MSI_MAGIC = {(byte)0xd0,(byte)0xcf,0x11,(byte)0xe0,(byte)0xa1,(byte)0xb1,0x1a,(byte)0xe1};
    private static final byte[] MSI_CLASS = {(byte)0x84,0x10,0x0c,0,0,0,0,0,(byte)0xc0,0,0,0,0,0,0,0x46};

    public final File folder;
    public final String title;
    public final boolean gogOffline;
    final String epicUri;
    private final List<String> cacheParts = new ArrayList<>();
    public final List<String> programs;

    private GameImport(File folder, Properties meta) throws IOException {
        this.folder = folder;
        title = meta.getProperty("title", folder.getName());
        gogOffline = "gog-offline".equals(meta.getProperty("source"));
        epicUri = meta.getProperty("epicUri");
        for (int i=0; meta.containsKey("part."+i); i++) cacheParts.add(meta.getProperty("part."+i));
        programs = new ArrayList<>();
        for (int i = 0; meta.containsKey("program."+i); i++) {
            String path = meta.getProperty("program."+i);
            inside(new File(folder, "data"), path);
            programs.add(path);
        }
        if (programs.isEmpty()) throw new IOException("The game has no Windows program.");
    }

    public File program(String path) throws IOException {
        return inside(new File(folder, "data"), path);
    }

    public static GameImport read(File folder) throws IOException {
        Properties meta = new Properties();
        try (InputStream stream = new FileInputStream(new File(folder, "game.properties"))) {
            meta.load(stream);
        }
        return new GameImport(folder, meta);
    }

    public static List<GameImport> list(File shelf) {
        List<GameImport> result = new ArrayList<>();
        File[] items = shelf.listFiles();
        if (items != null) for (File dir : items) {
            if (!dir.getName().matches("[0-9a-f]{64}")) continue;
            try { result.add(read(dir)); } catch (IOException | IllegalArgumentException ignored) {}
        }
        Collections.sort(result, (a,b) -> a.title.compareToIgnoreCase(b.title));
        return result;
    }

    public static synchronized void remove(File shelf, GameImport game) throws IOException {
        if (!game.folder.getName().matches("[0-9a-f]{64}") ||
                !shelf.getCanonicalFile().equals(game.folder.getAbsoluteFile().getParentFile().getCanonicalFile()))
            throw new IOException("Invalid game directory.");
        File trash = new File(shelf, ".removing");
        clear(trash);
        if (!Files.exists(game.folder.toPath(), LinkOption.NOFOLLOW_LINKS)) return;
        Files.move(game.folder.toPath(), trash.toPath(), StandardCopyOption.ATOMIC_MOVE);
        clear(trash);
    }

    interface OpenPart { InputStream open() throws IOException; }

    /** Each opener is called once, so even multi-gigabyte bundles use only one open document at a time. */
    static synchronized GameImport fromGog(File shelf, Map<String, OpenPart> parts) throws IOException {
        SortedSet<String> names = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
        String setup = null;
        for (String name : parts.keySet()) {
            if (name == null || name.contains("/") || name.contains("\\") || invalidComponent(name))
                throw new IOException("Each installer part needs a Windows-compatible filename.");
            if (!names.add(name)) throw new IOException("Two selected files have the same name.");
            String lower = name.toLowerCase(Locale.ROOT);
            if (lower.endsWith(".exe") && setup == null) setup = name;
            else if (!lower.endsWith(".bin"))
                throw new IOException("Select one setup EXE and all its BIN files for a single game.");
        }
        if (setup == null) throw new IOException("Include the game's setup EXE.");
        String stem = setup.substring(0, setup.length() - 4);
        names.remove(setup);
        validateBinNumbers(stem, names);
        List<String> ordered = new ArrayList<>();
        ordered.add(setup);
        ordered.addAll(names);

        File stage = prepareStage(shelf);
        try {
            File data = new File(stage, "data");
            Files.createDirectory(data.toPath());
            MessageDigest bundle = sha256();
            bundle.update("gog-offline".getBytes(StandardCharsets.UTF_8));
            for (String name : ordered) {
                File target = new File(data, name);
                MessageDigest part = sha256();
                try (InputStream in = parts.get(name).open(); OutputStream out = new FileOutputStream(target)) {
                    if (in == null) throw new IOException("Cannot open " + name + ".");
                    if (copy(in, out, Long.MAX_VALUE, part) == 0) throw new IOException(name + " is empty.");
                }
                if (name.equals(setup) && !recognized(target, name.toLowerCase(Locale.ROOT)))
                    throw new IOException("Choose the Windows x86 or x64 setup EXE from your GOG downloads.");
                bundle.update(name.toLowerCase(Locale.ROOT).getBytes(StandardCharsets.UTF_8));
                bundle.update((byte)0);
                bundle.update(part.digest());
            }
            File dest = destination(shelf, bundle);
            if (dest.isDirectory()) {
                GameImport existing = read(dest);
                // Restore the setup last so an interrupted reimport cannot expose an incomplete installer.
                List<String> restore = new ArrayList<>(names);
                restore.add(setup);
                for (String name : restore) {
                    File target = existing.program(name);
                    if (!target.exists()) Files.move(new File(data,name).toPath(),target.toPath(),StandardCopyOption.ATOMIC_MOVE);
                }
                clear(new File(dest, ".releasing"));
                return existing;
            }
            Properties meta = new Properties();
            String title = stem.replaceFirst("(?i)^setup[_ -]+", "")
                    .replaceFirst("(?i)_(?:v?[0-9]+[.][0-9]+.*|\\([0-9]+\\))$", "").replace('_', ' ').trim();
            meta.setProperty("title", title.isEmpty() ? stem : title);
            meta.setProperty("source", "gog-offline");
            meta.setProperty("program.0", setup);
            for (int i=0;i<ordered.size();i++) meta.setProperty("part."+i, ordered.get(i));
            return publish(stage, dest, meta);
        } finally { clear(stage); }
    }

    boolean hasInstaller() {
        try { return gogOffline && !new File(folder,".releasing").exists() && program(programs.get(0)).isFile(); }
        catch (IOException e) { return false; }
    }

    private List<File> cachedFiles() throws IOException {
        List<File> files = new ArrayList<>();
        if (!gogOffline) return files;
        String setup = programs.get(0);
        Pattern legacy = Pattern.compile(Pattern.quote(setup.substring(0,setup.length()-4))+"-[0-9]+\\.bin",Pattern.CASE_INSENSITIVE);
        File[] entries = new File(folder,"data").listFiles();
        if (entries!=null) for (File f : entries) {
            String n = f.getName();
            boolean original = cacheParts.isEmpty() ? setup.equals(n) || legacy.matcher(n).matches() : cacheParts.contains(n);
            if (original && Files.isRegularFile(f.toPath(),LinkOption.NOFOLLOW_LINKS)) files.add(f);
        }
        return files;
    }

    long cacheSize() throws IOException {
        long size=0;
        for (File f:cachedFiles()) size+=f.length();
        File[] released=new File(folder,".releasing").listFiles();
        if (released!=null) for (File f:released) size+=f.length();
        return size;
    }

    static synchronized void releaseInstaller(GameImport game) throws IOException {
        if (!game.gogOffline) throw new IOException("This game has no offline installer.");
        File trash = new File(game.folder,".releasing");
        Files.createDirectories(trash.toPath());
        for (File f:game.cachedFiles()) Files.move(f.toPath(),new File(trash,f.getName()).toPath(),StandardCopyOption.ATOMIC_MOVE);
        clear(trash);
    }

    public static boolean validEpicUri(String value) {
        String prefix="com.epicgames.launcher://apps/", suffix="?action=launch&silent=true";
        if (value==null || !value.startsWith(prefix) || !value.endsWith(suffix) || value.length()>1024) return false;
        return value.substring(prefix.length(),value.length()-suffix.length()).matches("[A-Za-z0-9._~-]+%3A[A-Za-z0-9._~-]+%3A[A-Za-z0-9._~-]+");
    }

    static synchronized GameImport addEpic(File shelf, String title, String uri) throws IOException {
        if (!validEpicUri(uri)) throw new IOException("Invalid Epic game identifier.");
        MessageDigest hash = sha256();
        hash.update(uri.getBytes(StandardCharsets.UTF_8));
        File dest = destination(shelf,hash);
        if (dest.isDirectory()) return read(dest);
        File stage = prepareStage(shelf);
        try {
            Properties meta = new Properties();
            meta.setProperty("title",title);
            meta.setProperty("epicUri",uri);
            meta.setProperty("program.0","Epic Games Launcher");
            return publish(stage,dest,meta);
        } finally { clear(stage); }
    }

    private static void validateBinNumbers(String stem, Set<String> names) throws IOException {
        Set<Integer> numbers = new HashSet<>();
        for (String name : names) {
            Matcher numbered = NUMBERED_BIN.matcher(name);
            if (!numbered.matches()) continue;
            if (!numbered.group(1).equalsIgnoreCase(stem))
                throw new IOException(name + " belongs to a different installer. Select the matching parts.");
            try {
                if (!numbers.add(Integer.parseInt(numbered.group(2)))) throw new IOException("Duplicate BIN part number.");
            } catch (NumberFormatException invalid) { throw new IOException("Invalid BIN part number."); }
        }
        for (int i = 1; i <= numbers.size(); i++)
            if (!numbers.contains(i)) throw new IOException("Missing BIN part " + i + ". Select all the parts together.");
    }

    private static MessageDigest sha256() {
        try { return MessageDigest.getInstance("SHA-256"); }
        catch (NoSuchAlgorithmException impossible) { throw new AssertionError(impossible); }
    }

    private static File destination(File shelf, MessageDigest digest) {
        StringBuilder id = new StringBuilder();
        for (byte b : digest.digest()) id.append(String.format(Locale.ROOT, "%02x", b & 255));
        return new File(shelf, id.toString());
    }

    private static File prepareStage(File shelf) throws IOException {
        Files.createDirectories(shelf.toPath());
        File stage = new File(shelf, ".importing");
        clear(new File(shelf, ".removing"));
        clear(stage);
        Files.createDirectory(stage.toPath());
        return stage;
    }

    private static GameImport publish(File stage, File dest, Properties meta) throws IOException {
        try (OutputStream out = new FileOutputStream(new File(stage,"game.properties"))) { meta.store(out, null); }
        Files.move(stage.toPath(), dest.toPath(), StandardCopyOption.ATOMIC_MOVE);
        return new GameImport(dest, meta);
    }

    public static synchronized GameImport fromStream(File shelf, String name, InputStream in) throws IOException {
        String lower = name.toLowerCase(Locale.ROOT);
        if (!(lower.endsWith(".zip") || lower.endsWith(".exe") || lower.endsWith(".msi")))
            throw new IOException("Choose a Windows EXE, MSI, or ZIP containing a game.");
        if (name.contains("/") || name.contains("\\") || invalidComponent(name))
            throw new IOException("Rename the file using a Windows-compatible filename.");

        File stage = prepareStage(shelf);
        try {
            File source = new File(stage, "input");
            MessageDigest digest = sha256();
            try (OutputStream out = new FileOutputStream(source)) { copy(in, out, MAX_BYTES, digest); }
            File dest = destination(shelf, digest);
            if (dest.isDirectory()) return read(dest);
            File data = new File(stage, "data");
            Files.createDirectory(data.toPath());
            List<String> programs = new ArrayList<>();
            if (lower.endsWith(".zip")) {
                unpack(source, data, programs);
                Files.delete(source.toPath());
            } else {
                if (!recognized(source, lower)) throw new IOException("This file is not a supported x86/x64 Windows program or MSI package.");
                Files.move(source.toPath(), new File(data,name).toPath());
                programs.add(name);
            }
            if (programs.isEmpty()) throw new IOException("No x86/x64 Windows program was found in the ZIP.");
            Collections.sort(programs, String.CASE_INSENSITIVE_ORDER);
            String title = name.substring(0, name.lastIndexOf('.'));
            for (String p : programs) {
                if (new File(p).getName().equalsIgnoreCase("pno0001.exe")) title = ".kkrieger";
                if (new File(p).getName().equalsIgnoreCase("TheSpiritEngine2v106.msi")) title = "The Spirit Engine 2";
            }
            Properties meta = new Properties();
            meta.setProperty("title",title);
            for (int i=0; i<programs.size(); i++) meta.setProperty("program."+i, programs.get(i));
            return publish(stage, dest, meta);
        } finally { clear(stage); }
    }

    private static byte[] bytes(RandomAccessFile file, long pos, int len) throws IOException {
        if (pos < 0 || pos > file.length()-len) return new byte[0];
        byte[] b = new byte[len];
        file.seek(pos);
        file.readFully(b);
        return b;
    }

    private static long le(byte[] bytes, int offset, int length) {
        long v = 0;
        for (int i=0;i<length;i++) v |= (bytes[offset+i]&255L) << (8*i);
        return v;
    }

    static boolean recognized(File f, String lower) throws IOException {
        try (RandomAccessFile r = new RandomAccessFile(f,"r")) {
            byte[] h = bytes(r,0,64);
            if (h.length == 0) return false;
            if (lower.endsWith(".msi") && Arrays.equals(Arrays.copyOf(h,8), MSI_MAGIC)) {
                int shift = (int)le(h,30,2);
                if (shift!=9 && shift!=12) return false;
                long root = (le(h,48,4)+1) << shift;
                return Arrays.equals(bytes(r,root+80,16), MSI_CLASS);
            }
            return lower.endsWith(".exe") && peMachine(r, h, false) != 0;
        }
    }

    static boolean isWin64Image(File file) throws IOException {
        return windowsMachine(file) == 0x8664;
    }

    static int windowsMachine(File file) throws IOException {
        try (RandomAccessFile r = new RandomAccessFile(file, "r")) {
            return peMachine(r, bytes(r, 0, 64), true);
        }
    }

    private static int peMachine(RandomAccessFile r, byte[] header, boolean allowDll) throws IOException {
        if (header.length != 64 || header[0] != 'M' || header[1] != 'Z') return 0;
        byte[] pe = bytes(r, le(header, 60, 4), 26);
        if (pe.length == 0 || le(pe, 0, 4) != 0x4550) return 0;
        long flags = le(pe, 22, 2);
        if ((flags & 2) == 0 || (!allowDll && (flags & 0x2000) != 0)) return 0;
        int machine = (int) le(pe, 4, 2);
        long kind = le(pe, 24, 2);
        if (machine == 0x14c && kind == 0x10b) return machine;
        return machine == 0x8664 && kind == 0x20b ? machine : 0;
    }

    private static boolean invalidComponent(String part) {
        return part.isEmpty() || part.endsWith(".") || part.endsWith(" ")
            || part.matches(".*[\\x00-\\x1f<>:\"|?*].*")
            || part.matches("(?i)^(con|prn|aux|nul|com[1-9]|lpt[1-9])(\\..*)?$");
    }

    static File inside(File parent, String relative) throws IOException {
        String path=relative.replace('\\','/');
        for (String part : path.split("/",-1))
            if (invalidComponent(part)) throw new IOException("Invalid Windows path in game files.");
        File target=new File(parent,path).getCanonicalFile();
        if (!target.toPath().startsWith(parent.getCanonicalFile().toPath()))
            throw new IOException("Invalid game directory.");
        return target;
    }

    private static void unpack(File source, File data, List<String> programs) throws IOException {
        int entries=0;
        long remaining=MAX_BYTES;
        Set<String> names=new HashSet<>();
        try (ZipInputStream zip=new ZipInputStream(new BufferedInputStream(new FileInputStream(source)))) {
            ZipEntry entry;
            while ((entry=zip.getNextEntry())!=null) {
                if (++entries>MAX_FILES) throw new IOException("ZIP exceeds the 32,768-entry limit.");
                String path=entry.getName().replace('\\','/');
                while (path.startsWith("./")) path=path.substring(2);
                if (entry.isDirectory() && path.isEmpty()) continue;
                if (entry.isDirectory() && path.endsWith("/")) path=path.substring(0,path.length()-1);
                File target=inside(data,path);
                if (!names.add(path.toLowerCase(Locale.ROOT))) throw new IOException("Duplicate path in ZIP.");
                if (entry.isDirectory()) {
                    Files.createDirectories(target.toPath());
                } else {
                    Files.createDirectories(target.getParentFile().toPath());
                    try (OutputStream out=Files.newOutputStream(target.toPath(),StandardOpenOption.CREATE_NEW)) {
                        remaining-=copy(zip,out,remaining,null);
                    }
                    String lower=path.toLowerCase(Locale.ROOT);
                    if ((lower.endsWith(".exe") || lower.endsWith(".msi")) && recognized(target,lower)) programs.add(path);
                }
                zip.closeEntry();
            }
        }
    }

    private static long copy(InputStream in, OutputStream out, long max, MessageDigest digest) throws IOException {
        byte[] buffer=new byte[65536];
        long total=0;
        int count;
        while ((count=in.read(buffer))!=-1) {
            total+=count;
            if (total>max) throw new IOException("This import exceeds the 4 GiB limit.");
            out.write(buffer,0,count);
            if (digest!=null) digest.update(buffer,0,count);
        }
        return total;
    }

    static void clear(File f) throws IOException {
        if (Files.isDirectory(f.toPath(),LinkOption.NOFOLLOW_LINKS)) {
            File[] files=f.listFiles();
            if (files==null) throw new IOException("Cannot read temporary game directory.");
            for (File child:files) clear(child);
        }
        Files.deleteIfExists(f.toPath());
    }
}
