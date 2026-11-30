package com.winlator.games;

import org.json.JSONObject;
import java.io.*;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import javax.net.ssl.HttpsURLConnection;

final class EpicClient {
    static final String INSTALLER = "https://launcher-public-service-prod06.ol.epicgames.com/launcher/api/installer/download/EpicGamesLauncherInstaller.msi";
    static final String ID = "epic-client";
    private static final String PREFIX = "com.epicgames.launcher://apps/";
    private static final String SUFFIX = "?action=launch&silent=true";

    static File download(File shelf) throws IOException {
        File dir = GameImport.inside(shelf,"Epic Setup");
        Files.createDirectories(dir.toPath());
        URL url = new URL(INSTALLER);
        for (int i=0;i<6;i++) {
            if (!"https".equals(url.getProtocol())) throw new IOException("Epic returned an insecure download address.");
            HttpsURLConnection c = (HttpsURLConnection)url.openConnection();
            c.setConnectTimeout(15000); c.setReadTimeout(60000);
            c.setRequestProperty("Accept-Encoding","identity");
            c.setInstanceFollowRedirects(false);
            try {
                int status=c.getResponseCode();
                if (status>=300 && status<400 && c.getHeaderField("Location")!=null) {
                    url=new URL(url,c.getHeaderField("Location")); continue;
                }
                if (status!=200) throw new IOException("Epic returned HTTP "+status+".");
                try (InputStream in=c.getInputStream()) { return save(dir,in,c.getContentLengthLong()); }
            } finally { c.disconnect(); }
        }
        throw new IOException("Epic returned too many redirects.");
    }

    static File save(File dir, InputStream in, long expected) throws IOException {
        File part=File.createTempFile("epic-", ".part",dir);
        File target=new File(dir,"EpicInstaller.msi");
        try {
            long count=0, max=1024L*1024*1024;
            if (expected>max || (expected>0 && expected>dir.getUsableSpace())) throw new IOException("Insufficient space or unexpected installer size.");
            try (OutputStream out=Files.newOutputStream(part.toPath())) {
                byte[] buf=new byte[65536]; int n;
                while ((n=in.read(buf))!=-1) {
                    count+=n;
                    if (count>max) throw new IOException("Unexpected installer size.");
                    out.write(buf,0,n);
                }
            }
            if ((expected>=0 && count!=expected) || !GameImport.recognized(part,"epic.msi"))
                throw new IOException("The download did not contain a complete Windows installer.");
            Files.move(part.toPath(),target.toPath(),StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);
            return target;
        } finally { Files.deleteIfExists(part.toPath()); }
    }

    static File installed(File drive) {
        for (String dir:new String[]{"Program Files (x86)", "Program Files"})
            for (String arch:new String[]{"Win64","Win32"}) try {
                File f=GameImport.inside(drive,dir+"/Epic Games/Launcher/Portal/Binaries/"+arch+"/EpicGamesLauncher.exe");
                if (f.isFile() && GameImport.recognized(f,"epicgameslauncher.exe")) return f;
            } catch (IOException ignored) { }
        return null;
    }

    static final class Title {
        final String name, uri;
        Title(String name,String uri) { this.name=name; this.uri=uri; }
    }

    static List<Title> games(File drive) {
        List<Title> result=new ArrayList<>();
        Set<String> seen=new HashSet<>();
        File[] manifests=new File(drive,"ProgramData/Epic/EpicGamesLauncher/Data/Manifests").listFiles();
        if (manifests!=null) for (File f:manifests) {
            if (!f.getName().endsWith(".item") || !f.isFile() || f.length()>1024*1024) continue;
            try {
                JSONObject m=new JSONObject(new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8).replaceFirst("^\uFEFF",""));
                String path=m.optString("InstallLocation").replace('\\','/');
                String name=m.optString("DisplayName").trim(), exe=m.optString("LaunchExecutable");
                if (m.optBoolean("bIsIncompleteInstall") || !path.regionMatches(true,0,"C:/",0,3) || name.isEmpty() || exe.isEmpty()) continue;
                File folder=GameImport.inside(drive,path.substring(3));
                if (!GameImport.inside(folder,exe).isFile()) continue;
                String uri=PREFIX+m.optString("CatalogNamespace")+"%3A"+m.optString("CatalogItemId")+"%3A"+m.optString("AppName")+SUFFIX;
                if (GameImport.validEpicUri(uri) && seen.add(uri)) result.add(new Title(name,uri));
            } catch (IOException | org.json.JSONException ignored) { }
        }
        result.sort(Comparator.comparing(t->t.name,String.CASE_INSENSITIVE_ORDER));
        return result;
    }
}
