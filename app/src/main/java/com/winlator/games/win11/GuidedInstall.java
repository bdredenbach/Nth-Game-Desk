package com.winlator.games.win11;

import android.os.SystemClock;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.regex.*;

/** Chooses an edition in Android. Only the guest writes the small setup USB filesystem. */
final class GuidedInstall {
    interface Listener {
        void status(String message);
        void editions(Map<Integer,String> editions);
    }
    private final WindowsVm vm;
    private final VmScreen screen;
    private final Listener listener;
    private volatile boolean closed;
    private Thread observer;
    volatile boolean ready;
    private static final Pattern EDITION = Pattern.compile("(?im)^Index\\s*:\\s*([0-9]{1,3})\\s*\\r?\\nName\\s*:\\s*([^\\r\\n]+)");
    private static final String COMMAND = "for %d in (c d e f g h i j k l m n o p q r s t u v w y z) do @if exist %d:\\nthimage.cmd call %d:\\nthimage.cmd /guided";

    GuidedInstall(WindowsVm vm, VmScreen screen, Listener listener) {
        this.vm=vm; this.screen=screen; this.listener=listener;
    }
    void start() {
        observer=new Thread(this::observe,"Windows guided setup");
        observer.start();
    }
    void close() {
        closed=true;
        if (observer!=null) observer.interrupt();
    }
    void select(int index) throws IOException {
        String snapshot=readLog(vm.guideDisk());
        if (!stage(snapshot).equals("@PICK") || !editions(snapshot).containsKey(index))
            throw new IOException("The edition list has changed. Open the guided installer again.");
        SetupKeys.send(vm,new String[]{"nthinstall"+index},true);
    }
    static String stage(String snapshot) {
        String state="";
        for (String line:snapshot.split("\\r?\\n")) if (line.startsWith("@")) state=line.trim();
        return state;
    }
    static Map<Integer,String> editions(String snapshot) {
        Map<Integer,String> result=new LinkedHashMap<>();
        Matcher match=EDITION.matcher(snapshot);
        while (match.find()) {
            int index=Integer.parseInt(match.group(1));
            if(index>0) result.put(index,match.group(2).trim());
        }
        return result;
    }
    private void observe() {
        long lastShortcut=0, lastCommand=0;
        String previous="";
        try {
            while (!closed && vm.running()) {
                String log=readLog(vm.guideDisk());
                String current=stage(log);
                if (current.isEmpty()) {
                    long now=SystemClock.elapsedRealtime();
                    int window=screen.setupWindow();
                    if (window==VmScreen.SETUP_WINDOW && now-lastShortcut>35_000 && lastCommand==0) {
                        SetupKeys.send(vm,new String[]{"shift-f10"},false);
                        lastShortcut=now;
                    } else if (window==VmScreen.PROMPT_WINDOW && now-lastCommand>45_000) {
                        SetupKeys.send(vm,new String[]{COMMAND},true);
                        lastCommand=SystemClock.elapsedRealtime();
                    }
                } else if (!current.equals(previous)) {
                    previous=current;
                    WindowsDiagnostics.record(vm, current);
                    if (current.equals("@START")) listener.status("Reading the Windows editions on your ISO…");
                    else if (current.equals("@PICK")) {
                        Map<Integer,String> choices=editions(log);
                        if(choices.isEmpty()) throw new IOException("Windows could not read the edition names on this ISO.");
                        listener.editions(choices);
                    } else if (current.equals("@CHECK")) listener.status("Checking the Windows drive…");
                    else if (current.equals("@APPLY")) listener.status("Installing Windows. Keep Game Desk open while the percentage advances.");
                    else if (current.equals("@BOOTFILES")) listener.status("Preparing Windows to start…");
                    else if (current.equals("@READY")) {
                        ready=true;
                        listener.status("Installation complete. Starting Windows automatically…");
                        return;
                    } else if (current.startsWith("@ERROR ")) {
                        listener.status(current.substring(7));
                        return;
                    }
                }
                Thread.sleep(900);
            }
        } catch (InterruptedException done) {
            Thread.currentThread().interrupt();
        } catch (IOException e) {
            if (!closed) listener.status("Guided setup: "+e.getMessage());
        }
    }

    /** Read a short, plain 8.3 file from our own FAT16 superfloppy without mounting it on Android. */
    static String readLog(File file) throws IOException {
        String log=readGuestFile(file,"NTHLOG  TXT",65536,StandardCharsets.ISO_8859_1);
        // A concurrent guest write may not have committed its last line yet.
        return log.substring(0,log.lastIndexOf('\n')+1);
    }

    static String readGuestFile(File file,String name,int limit,java.nio.charset.Charset fallback) throws IOException {
        if (!file.isFile()) return "";
        try (RandomAccessFile f=new RandomAccessFile(file,"r")) {
            byte[] boot=new byte[64];
            f.readFully(boot);
            int sector=u16(boot,11), cluster=boot[13]&255, reserved=u16(boot,14);
            int tables=boot[16]&255, entries=u16(boot,17), fatSize=u16(boot,22);
            if (sector!=512 || cluster==0 || cluster>64 || entries==0 || entries>1024 || fatSize==0)
                throw new IOException("Could not read the setup helper drive.");
            long fat=(long)reserved*sector, root=fat+(long)tables*fatSize*sector;
            long data=root+((entries*32+sector-1)/sector)*(long)sector;
            byte[] directory=new byte[entries*32];f.seek(root);f.readFully(directory);
            for(int i=0;i<directory.length;i+=32) {
                if(directory[i]==0) break;
                if(!new String(directory,i,11,StandardCharsets.US_ASCII).equals(name)) continue;
                long length=u16(directory,i+28)+((long)u16(directory,i+30)<<16);
                if(length==0 || length>f.length()-data) return "";
                int size=(int)length, start=Math.max(0,size-limit);
                byte[] tail=new byte[size-start];
                int id=u16(directory,i+26), at=0;
                java.nio.charset.Charset encoding=fallback;
                while(at<size) {
                    if(id<2 || id>=0xfff0 || 2L*id+2>fatSize*(long)sector) return "";
                    long offset=data+(long)(id-2)*cluster*sector;
                    int count=Math.min(size-at,cluster*sector);
                    if(offset+count>f.length()) return "";
                    if(at==0 && count>=2) {
                        f.seek(offset);
                        if(f.readUnsignedByte()==255 && f.readUnsignedByte()==254) encoding=StandardCharsets.UTF_16LE;
                    }
                    int copyAt=Math.max(at,start);
                    if(copyAt<at+count) {
                        f.seek(offset+copyAt-at);
                        f.readFully(tail,copyAt-start,at+count-copyAt);
                    }
                    at+=count;
                    if(at<size) {
                        f.seek(fat+2L*id);id=f.readUnsignedByte() | (f.readUnsignedByte()<<8);
                    }
                }
                int skip=(encoding==StandardCharsets.UTF_16LE) ? (start&1) : 0;
                String value=new String(tail,skip,tail.length-skip,encoding);
                return value.startsWith("\uFEFF") ? value.substring(1) : value;
            }
            return "";
        }
    }
    private static int u16(byte[] b,int i) {return (b[i]&255)|((b[i+1]&255)<<8);}
}
