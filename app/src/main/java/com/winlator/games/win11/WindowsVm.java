package com.winlator.games.win11;

import android.content.Context;
import android.net.LocalSocket;
import android.net.LocalSocketAddress;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.os.SystemClock;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.function.Consumer;
import java.util.zip.*;

final class WindowsVm {
    enum BootMode { DRIVE, SETUP, SETUP_US, IMAGE_INSTALL, GUIDED, IMAGE_DRIVE }
    private static final long GIB = 1024L * 1024 * 1024;
    static final List<String> TPM_ARGS = Collections.unmodifiableList(Arrays.asList(
            "socket", "--tpm2", "--tpmstate", "dir=tpm", "--ctrl", "type=unixio,path=tpm.sock", "--terminate",
            "--seccomp", "action=none"));
    static final List<String> TPM_DEVICE = Collections.unmodifiableList(Arrays.asList(
            "-chardev", "socket,id=tpm,path=tpm.sock", "-tpmdev", "emulator,id=tpm0,chardev=tpm",
            "-device", "tpm-tis-device,tpmdev=tpm0"));
    private final Context app;
    final File home, runtime, disk, iso, log;
    private volatile Process machine, tpm;
    private volatile boolean closing;
    private volatile boolean reattached;

    WindowsVm(Context app) {
        this(app, false);
    }

    WindowsVm(Context app, boolean imageDrive) {
        this.app = app.getApplicationContext();
        File base = new File(app.getNoBackupFilesDir(), "windows11");
        home = imageDrive ? new File(base, "image-install") : base;
        runtime = new File(base, "engine-4");
        disk = new File(home, "windows.raw");
        iso = new File(base, "setup.iso");
        log = new File(home, "last-boot.txt");
    }

    File guideDisk() { return new File(home,"guided-v1.img"); }
    File installedMarker() { return new File(home,"guided-installed"); }

    void importIso(Uri uri, Consumer<String> status) throws IOException {
        Files.createDirectories(home.toPath());
        File temp = new File(home, "import.part");
        try (ParcelFileDescriptor fd = app.getContentResolver().openFileDescriptor(uri,"r")) {
            if (fd == null) throw new IOException("Android could not open this ISO.");
            long size = fd.getStatSize();
            if (size > 0 && home.getUsableSpace() < size + 512L*1024*1024)
                throw new IOException("Free enough space to copy the ISO to the Windows 11 drive.");
            try (InputStream in = new ParcelFileDescriptor.AutoCloseInputStream(ParcelFileDescriptor.dup(fd.getFileDescriptor()));
                 FileOutputStream out = new FileOutputStream(temp)) {
                long total=0, update=0;
                byte[] buffer=new byte[1024*1024];
                for (int n; (n=in.read(buffer)) >= 0;) {
                    if (closing || Thread.currentThread().isInterrupted()) throw new InterruptedIOException();
                    out.write(buffer,0,n);
                    total+=n;
                    if (SystemClock.elapsedRealtime() >= update) {
                        status.accept("Copying Windows media · " + total/(1024*1024) + " MiB"
                                + (size > 0 ? " of " + size/(1024*1024) : ""));
                        update=SystemClock.elapsedRealtime()+600;
                    }
                }
                if (size > 0 && size != total) throw new IOException("The ISO copy was incomplete.");
                out.getFD().sync();
            }
            try (RandomAccessFile media=new RandomAccessFile(temp,"r")) {
                boolean optical=false;
                byte[] id=new byte[5];
                for (int sector=16; sector<32 && (sector+1)*2048L<media.length();sector++) {
                    media.seek(sector*2048L+1); media.readFully(id);
                    String value=new String(id,StandardCharsets.US_ASCII);
                    if ("CD001".equals(value) || "BEA01".equals(value)) { optical=true; break; }
                }
                if (!optical) throw new IOException("Choose the Windows 11 ARM64 .iso disk image from Microsoft.");
                rejectX64Media(media);
            }
            Files.move(temp.toPath(),iso.toPath(),StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);
        } finally { temp.delete(); }
    }

    private static long le32(byte[] b, int at) {
        return (b[at] & 255L) | ((b[at+1] & 255L) << 8) | ((b[at+2] & 255L) << 16) | ((b[at+3] & 255L) << 24);
    }

    private static void rejectX64Media(RandomAccessFile media) throws IOException {
        // Read only EFI entries of the El Torito catalog. Windows x64 and ARM64
        // media are both optical images, but their removable-media EFI file names differ.
        byte[] sector = new byte[2048];
        boolean x64 = false;
        for (int n=16; n<64 && (n+1)*2048L<=media.length(); n++) {
            media.seek(n*2048L);
            media.readFully(sector);
            if (sector[0]!=0 || !new String(sector,7,23,StandardCharsets.US_ASCII).startsWith("EL TORITO SPECIFICATION")) continue;
            long catalog=le32(sector,71)*2048L;
            if (catalog+2048>media.length()) continue;
            media.seek(catalog);
            media.readFully(sector);
            int platform=sector[1]&255;
            for (int off=32; off+32<=sector.length; off+=32) {
                int kind=sector[off]&255;
                if (kind==0x90 || kind==0x91) {platform=sector[off+1]&255;continue;}
                if (kind!=0x88 || platform!=0xef) continue;
                long start=le32(sector,off+8)*2048L;
                int size=(int)Math.min(4*1024*1024,media.length()-start);
                if (start<=0 || size<=0) continue;
                byte[] data=new byte[size];
                media.seek(start); media.readFully(data);
                String fat=new String(data,StandardCharsets.ISO_8859_1);
                if (fat.contains("BOOTAA64EFI")) return;
                x64 |= fat.contains("BOOTX64 EFI");
            }
            break;
        }
        if (x64) throw new IOException("This is x64 installation media. Choose the ARM64 edition for the Windows 11 drive.");
    }

    void prepareRuntime() throws IOException {
        unpackRuntime(app, runtime);
    }

    private static synchronized void unpackRuntime(Context app, File runtime) throws IOException {
        File home = runtime.getParentFile();
        Files.createDirectories(home.toPath());
        if (!runtime.isDirectory()) {
            File stage = new File(home,runtime.getName()+".partial");
            Files.createDirectories(stage.toPath());
            try (ZipInputStream zip = new ZipInputStream(new BufferedInputStream(app.getAssets().open("windows11/runtime.zip")))) {
                for (ZipEntry e; (e=zip.getNextEntry())!=null;) {
                    Path dest=stage.toPath().resolve(e.getName()).normalize();
                    if (!dest.startsWith(stage.toPath())) throw new IOException("Invalid VM runtime file.");
                    Files.createDirectories(dest.getParent());
                    Files.copy(zip,dest,StandardCopyOption.REPLACE_EXISTING);
                    if ("android-qemu-libs.zip".equals(e.getName()) && !dest.toFile().setReadOnly()) {
                        throw new IOException("Could not finalize the Android QEMU libraries.");
                    }
                }
            }
            Files.move(stage.toPath(),runtime.toPath(),StandardCopyOption.ATOMIC_MOVE);
        }
    }

    private void prepare() throws IOException {
        prepareRuntime();
        Files.createDirectories(home.toPath());
        File vars=new File(home,"nvram.fd");
        if (!vars.exists()) {
            Path part=new File(home,"nvram.part").toPath();
            Files.copy(new File(runtime,"vars-template.fd").toPath(),part,StandardCopyOption.REPLACE_EXISTING);
            Files.move(part,vars.toPath(),StandardCopyOption.ATOMIC_MOVE);
        }
        if (!disk.exists()) {
            File part=new File(home,"disk.part");
            try (RandomAccessFile f=new RandomAccessFile(part,"rw")) { f.setLength(80*GIB); }
            Files.move(part.toPath(),disk.toPath(),StandardCopyOption.ATOMIC_MOVE);
        }
        Files.createDirectories(new File(home,"tpm").toPath());
    }

    LocalSocket socket(String name) throws IOException {
        return socket(home, name);
    }

    static LocalSocket socket(File directory, String name) throws IOException {
        LocalSocket s=new LocalSocket();
        try {
            s.connect(new LocalSocketAddress(new File(directory,name).getPath(),LocalSocketAddress.Namespace.FILESYSTEM));
            return s;
        } catch(IOException e) {s.close();throw e;}
    }

    ProcessBuilder command(String executable, List<String> args, File directory, File output) {
        String nativeDir=app.getApplicationInfo().nativeLibraryDir;
        List<String> cmd = new ArrayList<>();
        cmd.add(nativeDir + "/" + executable);
        cmd.addAll(args);
        ProcessBuilder builder=new ProcessBuilder(cmd).directory(directory).redirectErrorStream(true)
                .redirectOutput(ProcessBuilder.Redirect.appendTo(output));
        builder.environment().put("LD_LIBRARY_PATH", new File(runtime, "android-qemu-libs.zip").getPath() + "!/lib");
        builder.environment().remove("LD_PRELOAD");
        builder.environment().put("TMPDIR",directory.getPath());
        return builder;
    }

    private synchronized Process launch(String executable, List<String> args, boolean isTpm) throws IOException {
        if (closing) throw new InterruptedIOException();
        Process p=command(executable, args, home, log).start();
        if (isTpm) tpm=p; else machine=p;
        return p;
    }

    void start(BootMode mode, Consumer<String> status) throws IOException, InterruptedException {
        boolean setup = mode != BootMode.DRIVE && mode != BootMode.IMAGE_DRIVE;
        boolean guided = mode == BootMode.GUIDED;
        boolean imageInstall = mode == BootMode.IMAGE_INSTALL || guided;
        // Android can reclaim the UI process while its native guest is still shutting down.
        // A live monitor belongs to this app-private VM and its existing disk writer.
        if (new File(home, "monitor.sock").exists()) {
            LocalSocket active = null;
            try { active = socket("monitor.sock"); }
            catch (IOException staleSocket) { /* The previous process has exited. */ }
            if (active != null) {
                try (LocalSocket monitor = active) {
                    if (mode == BootMode.SETUP_US || imageInstall || mode == BootMode.IMAGE_DRIVE) {
                        monitor.setSoTimeout(3500);
                        readMonitorReply(monitor.getInputStream());
                        monitor.getOutputStream().write("info block\n".getBytes(StandardCharsets.US_ASCII));
                        String drives = readMonitorReply(monitor.getInputStream());
                        boolean matches = mode == BootMode.IMAGE_DRIVE ? !drives.contains("setup.iso")
                                : drives.contains(guided ? guideDisk().getName() : imageInstall ? "image-tools-v3.img" : "setup-us-v1.img");
                        if (!matches) throw new IOException("Close the other running Windows session before switching boot modes.");
                    }
                    reattached = true;
                    status.accept("Reconnecting to the running Windows 11 drive…");
                    return;
                }
            }
        }
        status.accept("Preparing the Windows 11 drive…");
        prepare();
        if (closing) throw new InterruptedIOException();
        WindowsDiagnostics.begin(this, mode);
        Files.write(log.toPath(), ("Windows 11 ARM64 · QEMU software CPU · 4 GiB RAM · 80 GiB disk\n"
                + (setup ? "Starting installation media\n" : "Starting installed Windows\n")).getBytes(StandardCharsets.UTF_8));
        for (String name:new String[]{"screen.sock","monitor.sock","tpm.sock"}) Files.deleteIfExists(new File(home,name).toPath());
        status.accept("Starting the virtual TPM…");
        Process security = launch("libwin11tpm.so", TPM_ARGS, true);
        awaitTpm(home, security);
        List<String> args=new ArrayList<>(Arrays.asList("-no-user-config","-nodefaults","-name","Nth-Windows-11",
                "-machine","virt,acpi=on,gic-version=3","-accel","tcg,thread=multi,split-wx=on,tb-size=128",
                "-cpu","neoverse-n1","-smp","4","-m","4096","-L",new File(runtime,"share").getPath(),
                "-drive","if=pflash,format=raw,unit=0,readonly=on,file="+new File(runtime,"uefi.fd").getPath(),
                "-drive","if=pflash,format=raw,unit=1,file=nvram.fd","-device","ramfb",
                "-device","qemu-xhci,id=usb,p2=8,p3=8","-device","usb-kbd,bus=usb.0","-device","usb-tablet,bus=usb.0",
                "-drive","if=none,id=os,format=raw,file=windows.raw,aio=threads",
                "-device","nvme,drive=os,serial=NTHWIN11,bootindex="+(setup?"2":"1"),
                "-netdev","user,id=net",
                "-vnc","unix:screen.sock","-monitor","unix:monitor.sock,server=on,wait=off","-serial","file:firmware.log"));
        args.addAll(TPM_DEVICE);
        if (mode == BootMode.DRIVE) Collections.addAll(args,"-device","usb-net,id=windows-net,netdev=net,bus=usb.0,port=4");
        if (setup) Collections.addAll(args,"-drive","if=none,id=media,media=cdrom,format=raw,readonly=on,file=" + iso.getAbsolutePath(),
                "-device","usb-storage,bus=usb.0,port=3,drive=media,bootindex=1");
        if (mode == BootMode.SETUP_US || imageInstall) {
            String asset = imageInstall ? "windows11/image-install.img" : "windows11/setup-us.img";
            Path localeImage = (guided ? guideDisk() : new File(home, imageInstall ? "image-tools-v3.img" : "setup-us-v1.img")).toPath();
            if (guided || !Files.isRegularFile(localeImage)) {
                Path part = Files.createTempFile(home.toPath(), "setup-us-", ".part");
                // Android packages .gz source assets under their decompressed names.
                try (InputStream input = app.getAssets().open(asset)) {
                    Files.copy(input, part, StandardCopyOption.REPLACE_EXISTING);
                    Files.move(part, localeImage, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
                } finally {
                    Files.deleteIfExists(part);
                }
            }
        }
        if (imageInstall) Collections.addAll(args, "-drive", "if=none,id=helper,format=raw,file="
                + (guided ? guideDisk().getName()+",cache=writethrough" : "image-tools-v3.img,cache=writethrough"),
                "-device", "usb-storage,id=image-tools,drive=helper,bus=usb.0,port=5,removable=on");
        status.accept("Booting Windows 11 ARM64…");
        launch("libwin11qemu.so",args,false);
        if (mode == BootMode.SETUP_US) attachSetupDefaults();
    }

    private void attachSetupDefaults() throws IOException, InterruptedException {
        long deadline = SystemClock.elapsedRealtime() + 10000;
        LocalSocket connected = null;
        while (!closing && running() && SystemClock.elapsedRealtime() < deadline) {
            try {
                connected = socket("monitor.sock");
                break;
            } catch (IOException starting) {
                Thread.sleep(50);
            }
        }
        if (connected == null) throw new IOException("Windows could not attach the English Setup settings.");
        try (LocalSocket monitor = connected) {
            monitor.setSoTimeout(3500);
            InputStream input = monitor.getInputStream();
            readMonitorReply(input);
            String[] commands = {
                    "drive_add 0 if=none,id=locale,format=raw,file=setup-us-v1.img,readonly=on",
                    "device_add usb-storage,id=locale-usb,drive=locale,bus=usb.0,port=5,removable=on"
            };
            for (String command : commands) {
                monitor.getOutputStream().write((command + "\n").getBytes(StandardCharsets.US_ASCII));
                String reply = readMonitorReply(input);
                if (reply.contains("Error:") || reply.contains("could not") || reply.contains("Could not"))
                    throw new IOException("Windows could not attach the English Setup settings.");
            }
        }
        Files.write(log.toPath(), "Attached Setup language and keyboard: English (US)\n".getBytes(StandardCharsets.UTF_8),
                StandardOpenOption.APPEND);
    }

    void awaitTpm(File directory, Process helper) throws IOException, InterruptedException {
        File control = new File(directory, "tpm.sock");
        long until = SystemClock.elapsedRealtime() + 6000;
        while (!control.exists()) {
            if (closing) throw new InterruptedIOException();
            if (!helper.isAlive()) throw new IOException("The virtual TPM exited with status " + helper.exitValue() + " before opening its socket.");
            if (SystemClock.elapsedRealtime() >= until) throw new IOException("The virtual TPM did not open its socket.");
            Thread.sleep(50);
        }
    }

    void connectNetwork() throws IOException {
        // WinPE can enumerate setup media and its system disk before probing a USB network adapter.
        try (LocalSocket monitor = socket("monitor.sock")) {
            monitor.setSoTimeout(3500);
            InputStream in = monitor.getInputStream();
            readMonitorReply(in);
            String cmd = "device_add usb-net,id=windows-net,netdev=net,bus=usb.0,port=4";
            monitor.getOutputStream().write((cmd + "\n").getBytes(StandardCharsets.US_ASCII));
            String result = readMonitorReply(in);
            if (result.contains("Error:") && !result.contains("Duplicate ID")) {
                throw new IOException("The Windows network adapter could not be connected.");
            }
        }
    }

    static String readMonitorReply(InputStream in) throws IOException {
        StringBuilder text = new StringBuilder();
        byte[] bytes = new byte[512];
        while (text.length() < 16384) {
            int n = in.read(bytes);
            if (n < 0) throw new EOFException("The Windows monitor closed.");
            text.append(new String(bytes, 0, n, StandardCharsets.US_ASCII));
            if (text.toString().endsWith("(qemu) ")) return text.toString();
        }
        throw new IOException("Unexpected Windows monitor reply.");
    }

    void bootFromSelectedMedia(VmScreen display) {
        if (reattached) return;
        // The removable-media boot prompt is short and can appear before Android paints
        // the first frame. Act only on the first firmware handoff to the USB installer.
        Thread bootKey = new Thread(() -> {
            File serial = new File(home, "firmware.log");
            long until = SystemClock.elapsedRealtime() + 100_000;
            while (!closing && running() && SystemClock.elapsedRealtime() < until) {
                try (RandomAccessFile file = new RandomAccessFile(serial, "r")) {
                    int size = (int) Math.min(4096, file.length());
                    file.seek(file.length() - size);
                    byte[] bytes = new byte[size];
                    file.readFully(bytes);
                    String tail = new String(bytes, StandardCharsets.US_ASCII);
                    for (String line : tail.split("\n")) {
                        if (line.contains("BdsDxe: starting Boot") && line.contains("USB")) {
                            for (int i = 0; i < 6 && !closing && running(); ++i) {
                                display.stroke(32);
                                SystemClock.sleep(250);
                            }
                            return;
                        }
                    }
                } catch (IOException pending) { /* Serial output starts after the machine. */ }
                SystemClock.sleep(200);
            }
        }, "Windows installer boot key");
        bootKey.setDaemon(true);
        bootKey.start();
    }

    boolean running() {return reattached || (machine != null && machine.isAlive());}
    boolean awaitGuestShutdown() throws InterruptedException {
        Process p=machine;
        if (p!=null) return p.waitFor(60,java.util.concurrent.TimeUnit.SECONDS) && p.exitValue()==0;
        if (!reattached) return false;
        for (int i=0;i<120 && !closing;i++) {
            try (LocalSocket active=socket("monitor.sock")) { Thread.sleep(500); }
            catch(IOException stopped) { return true; }
        }
        return false;
    }
    String exitDetail() {
        List<String> detail = new ArrayList<>();
        Process p = machine, helper = tpm;
        if (p != null && !p.isAlive()) detail.add("QEMU exited with status " + p.exitValue() + ".");
        if (helper != null) detail.add(helper.isAlive() ? "Virtual TPM was still running."
                : "Virtual TPM exited with status " + helper.exitValue() + ".");
        return String.join(" ", detail);
    }

    String tail() {
        try (RandomAccessFile f=new RandomAccessFile(log,"r")) {
            int n=(int)Math.min(3800,f.length());f.seek(f.length()-n);
            byte[] b=new byte[n];f.readFully(b);return new String(b,StandardCharsets.UTF_8).trim();
        } catch(IOException ignored) {return "";}
    }
    synchronized void stop() {
        closing=true;
        if (running()) {
            try (LocalSocket s=socket("monitor.sock")) {
                s.getOutputStream().write("quit\n".getBytes(StandardCharsets.US_ASCII));
            } catch(IOException ignored) {}
            try {if (machine != null && !machine.waitFor(2,java.util.concurrent.TimeUnit.SECONDS)) machine.destroy();}
            catch(InterruptedException e) {Thread.currentThread().interrupt();if (machine!=null) machine.destroy();}
        }
        reattached=false;
        if (tpm!=null && tpm.isAlive()) tpm.destroy();
    }
}
