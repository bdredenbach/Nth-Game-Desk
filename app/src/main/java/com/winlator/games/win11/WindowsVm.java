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
    private static final long GIB = 1024L * 1024 * 1024;
    private final Context app;
    final File home, runtime, disk, iso, log;
    private volatile Process machine, tpm;
    private volatile boolean closing;

    WindowsVm(Context app) {
        this.app = app.getApplicationContext();
        home = new File(app.getNoBackupFilesDir(), "windows11");
        runtime = new File(home, "engine-1");
        disk = new File(home, "windows.raw");
        iso = new File(home, "setup.iso");
        log = new File(home, "last-boot.txt");
    }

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
            }
            Files.move(temp.toPath(),iso.toPath(),StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);
        } finally { temp.delete(); }
    }

    private void prepare() throws IOException {
        Files.createDirectories(home.toPath());
        if (!runtime.isDirectory()) {
            File stage = new File(home,"engine-1.partial");
            Files.createDirectories(stage.toPath());
            try (ZipInputStream zip = new ZipInputStream(new BufferedInputStream(app.getAssets().open("windows11/runtime.zip")))) {
                for (ZipEntry e; (e=zip.getNextEntry())!=null;) {
                    Path dest=stage.toPath().resolve(e.getName()).normalize();
                    if (!dest.startsWith(stage.toPath())) throw new IOException("Invalid VM runtime file.");
                    Files.createDirectories(dest.getParent());
                    Files.copy(zip,dest,StandardCopyOption.REPLACE_EXISTING);
                }
            }
            Files.move(stage.toPath(),runtime.toPath(),StandardCopyOption.ATOMIC_MOVE);
        }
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
        LocalSocket s=new LocalSocket();
        try {
            s.connect(new LocalSocketAddress(new File(home,name).getPath(),LocalSocketAddress.Namespace.FILESYSTEM));
            return s;
        } catch(IOException e) {s.close();throw e;}
    }

    private synchronized Process launch(String executable, List<String> args, boolean isTpm) throws IOException {
        if (closing) throw new InterruptedIOException();
        String nativeDir=app.getApplicationInfo().nativeLibraryDir;
        List<String> cmd=new ArrayList<>(Arrays.asList(nativeDir+"/libwin11musl.so","--library-path",
                new File(runtime,"lib").getPath(),nativeDir+"/"+executable));
        cmd.addAll(args);
        ProcessBuilder builder=new ProcessBuilder(cmd).directory(home).redirectErrorStream(true)
                .redirectOutput(ProcessBuilder.Redirect.appendTo(log));
        builder.environment().remove("LD_PRELOAD");
        builder.environment().put("TMPDIR",home.getPath());
        Process p=builder.start();
        if (isTpm) tpm=p; else machine=p;
        return p;
    }

    void start(boolean setup, Consumer<String> status) throws IOException, InterruptedException {
        status.accept("Preparing the Windows 11 drive…");
        prepare();
        if (closing) throw new InterruptedIOException();
        Files.write(log.toPath(), ("Windows 11 ARM64 · QEMU software CPU · 4 GiB RAM · 80 GiB disk\n"
                + (setup ? "Starting installation media\n" : "Starting installed Windows\n")).getBytes(StandardCharsets.UTF_8));
        for (String name:new String[]{"screen.sock","monitor.sock","tpm.sock"}) Files.deleteIfExists(new File(home,name).toPath());
        status.accept("Starting the virtual TPM…");
        Process security=launch("libwin11tpm.so",Arrays.asList("socket","--tpm2","--tpmstate","dir=tpm",
                "--ctrl","type=unixio,path=tpm.sock","--terminate","--seccomp","action=none"),true);
        File control=new File(home,"tpm.sock");
        for (int i=0; i<120 && !control.exists();i++) {
            if (!security.isAlive() || closing) throw new IOException("The virtual TPM stopped. " + tail());
            SystemClock.sleep(50);
        }
        if (!control.exists()) throw new IOException("The virtual TPM did not open its socket. " + tail());
        List<String> args=new ArrayList<>(Arrays.asList("-no-user-config","-nodefaults","-name","Nth-Windows-11",
                "-machine","virt,acpi=on,gic-version=3","-accel","tcg,thread=multi,split-wx=on,tb-size=128",
                "-cpu","max,sve=off,pauth=off","-smp","4","-m","4096","-L",new File(runtime,"share").getPath(),
                "-drive","if=pflash,format=raw,unit=0,readonly=on,file=engine-1/uefi.fd",
                "-drive","if=pflash,format=raw,unit=1,file=nvram.fd","-device","ramfb",
                "-device","qemu-xhci,id=usb","-device","usb-kbd,bus=usb.0","-device","usb-tablet,bus=usb.0",
                "-drive","if=none,id=os,format=raw,file=windows.raw,aio=threads",
                "-device","nvme,drive=os,serial=NTHWIN11,bootindex="+(setup?"2":"1"),
                "-chardev","socket,id=tpm,path=tpm.sock","-tpmdev","emulator,id=tpm0,chardev=tpm",
                "-device","tpm-tis-device,tpmdev=tpm0","-netdev","user,id=net","-device","usb-net,netdev=net,bus=usb.0",
                "-vnc","unix:screen.sock","-monitor","unix:monitor.sock,server=on,wait=off","-serial","file:firmware.log"));
        if (setup) Collections.addAll(args,"-drive","if=none,id=media,media=cdrom,format=raw,readonly=on,file=setup.iso",
                "-device","usb-storage,bus=usb.0,drive=media,bootindex=1");
        status.accept("Booting Windows 11 ARM64…");
        launch("libwin11qemu.so",args,false);
    }

    boolean running() {return machine != null && machine.isAlive();}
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
            try {if (!machine.waitFor(2,java.util.concurrent.TimeUnit.SECONDS)) machine.destroy();}
            catch(InterruptedException e) {Thread.currentThread().interrupt();machine.destroy();}
        }
        if (tpm!=null && tpm.isAlive()) tpm.destroy();
    }
}
