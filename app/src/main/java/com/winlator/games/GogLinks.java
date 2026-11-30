package com.winlator.games;

import java.io.*;
import java.nio.file.Files;
import java.text.Normalizer;
import java.util.*;

final class GogLinks {
    private static final byte[] HEADER = {
        0x4c,0,0,0, 1,0x14,2,0,0,0,0,0,(byte)0xc0,0,0,0,0,0,0,0x46
    };
    private static String titleKey(String title) {
        return Normalizer.normalize(title.toLowerCase(Locale.ROOT), Normalizer.Form.NFKD)
                .replaceAll("\\p{M}", "").replaceAll("[^\\p{L}\\p{N}]+", "");
    }

    static boolean clearMatch(String path,String title) {
        String label=new File(path).getName();
        String key=titleKey(label.substring(0,label.length()-4)), wanted=titleKey(title);
        return key.equals(wanted) || key.equals("play"+wanted) || key.equals("play") || key.equals("launch"+wanted);
    }

    static List<String> candidates(File drive, String user, String title) {
        Set<String> matches = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
        String key = titleKey(title);
        if (key.isEmpty()) return new ArrayList<>();
        for (String folder : new String[]{"users/"+user+"/Desktop", "users/Public/Desktop",
                "ProgramData/Microsoft/Windows/Start Menu/Programs",
                "users/"+user+"/AppData/Roaming/Microsoft/Windows/Start Menu/Programs"}) {
            try {
                File root = GameImport.inside(drive, folder);
                if (root.isDirectory()) search(drive, root, key, false, 0, new int[]{4096}, matches);
            } catch (IOException ignored) { }
        }
        return new ArrayList<>(matches);
    }

    private static void search(File drive, File dir, String key, boolean gameFolder, int depth,
                               int[] budget, Set<String> matches) throws IOException {
        if (depth > 6 || budget[0] <= 0) return;
        File[] files = dir.listFiles();
        if (files == null) return;
        for (File f : files) {
            if (--budget[0] < 0) return;
            if (Files.isSymbolicLink(f.toPath())) continue;
            String name = f.getName();
            if (f.isDirectory()) {
                String folder = titleKey(name.replaceFirst("(?i)\\s*\\[GOG\\.com\\]$", ""));
                search(drive, f, key, gameFolder || folder.equals(key), depth + 1, budget, matches);
            } else if (name.toLowerCase(Locale.ROOT).endsWith(".lnk")) {
                String label = name.substring(0, name.length()-4);
                String normalized = titleKey(label);
                if (normalized.matches(".*(uninstall|unins000|manual|website|readme|support|configuration|settings|language|soundtrack|bonuscontent|goggalaxy).*")) continue;
                if (!gameFolder && !key.equals(normalized) && !("play"+key).equals(normalized)) continue;
                try (DataInputStream input = new DataInputStream(new FileInputStream(f))) {
                    byte[] header = new byte[HEADER.length];
                    input.readFully(header);
                    int flags=Integer.reverseBytes(input.readInt());
                    // A Shell Link can identify its destination by ID list, LinkInfo, relative path or environment path.
                    if (Arrays.equals(header, HEADER) && (flags & 0x20b)!=0 && f.length() > 76)
                        matches.add(drive.getCanonicalFile().toPath().relativize(f.getCanonicalFile().toPath()).toString());
                } catch (IOException unreadable) { }
            }
        }
    }
}
