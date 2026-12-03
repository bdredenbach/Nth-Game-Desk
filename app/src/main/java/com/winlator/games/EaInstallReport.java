package com.winlator.games;

import com.winlator.xenvironment.RootFS;
import java.io.File;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.text.DateFormat;
import java.text.ParsePosition;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Date;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Recovers setup diagnostics when the user opens a saved installer run, including after an APK update. */
final class EaInstallReport {
    private static final String USER = "users/" + RootFS.USER;
    private static final String[] DIRECTORIES = {USER + "/AppData/Local/Temp", USER + "/Temp", "windows/temp",
            "windows/system32/config/systemprofile/AppData/Local/Temp", "ProgramData/EA Desktop/Logs",
            USER + "/AppData/Local/Electronic Arts/EA Desktop/Logs"};
    private static final Pattern EA_FILE = Pattern.compile("(?i)^(?:EA[ _-]?(?:app|desktop)[ _-]?(?:[0-9]|installer|bootstrapper|setup)|EACustomAction).*\\.log$");
    private static final Pattern MSI_FILE = Pattern.compile("(?i)^msi[a-z0-9_-]+\\.log$");
    private static final Pattern PRODUCT = Pattern.compile("(?i)\\b(?:Product(?:Name)?\\s*[:=]\\s*(?:EA app|EA Desktop)\\b|EAapp[-_][0-9][^\\r\\n]{0,90}\\.msi\\b)");
    private static final Pattern FAILED_ACTION = Pattern.compile("(?im)\\bAction ended\\s+[0-9:.]+:\\s*([a-z0-9_.-]{1,80})\\.\\s*Return value 3\\b");
    private static final Pattern CUSTOM_FAILURE = Pattern.compile("(?i)\\bCustomAction\\s+([a-z0-9_.-]{1,80})\\s+returned actual error code\\s+(-?\\d{1,10})\\b");
    private static final Pattern MSI_ERROR = Pattern.compile("(?i)\\bError\\s+(\\d{4})[.:\\s]");
    private static final Pattern BUNDLE_ERROR = Pattern.compile("(?i)\\bError\\s+(0x[0-9a-f]{8})\\b");
    private static final Pattern PACKAGE_RESULT = Pattern.compile("(?i)\\bApplied (execute|rollback) package:\\s*([^,\\r\\n]{1,150}),\\s*result:\\s*(0x[0-9a-f]{1,8})\\b");
    private static final Pattern EA_STEP = Pattern.compile("(?im)^EAX_UPDATE_CONTEXT:msiop=([a-z][a-z0-9_]{0,60})\\s*$|^EAX_SET_VARIABLE:EAX_MSI_STATUS=(-?\\d{1,10})\\s*$");
    private static final Pattern EA_STATUS = Pattern.compile("(?i)Updating install status from [^\\r\\n]{1,90} to (INST-[0-9]{1,4}-[0-9]{1,10})\\b");
    private static final Pattern WINE_ACTION = Pattern.compile("(?im)^Action ended [0-9:.]+:\\s*(Juno[a-z0-9_.-]{1,70})\\. Return value 0\\b");
    private static final int HEAD_BYTES = 16384;
    private static final int TAIL_BYTES = 512 * 1024;

    static String append(String last, File drive) {
        String title = "\n\nEA installer details\n";
        String firstLine = last.substring(0, last.indexOf('\n'));
        ParsePosition position = new ParsePosition(0);
        Date start = DateFormat.getDateTimeInstance().parse(firstLine, position);
        if (start == null || position.getIndex() != firstLine.length())
            return last + title + "Could not match the saved run time to installer logs.";
        long earliest = start.getTime() - 2000; // Some Wine filesystems round modification times to whole seconds.
        long latest = System.currentTimeMillis() + 2000;
        Set<File> found = new LinkedHashSet<>();
        for (String path : DIRECTORIES) {
            try {
                File[] files = GameImport.inside(drive, path).listFiles((parent, name) ->
                        EA_FILE.matcher(name).matches() || MSI_FILE.matcher(name).matches());
                if (files == null) continue;
                for (File file : files) {
                    long modified = file.lastModified();
                    if (modified >= earliest && modified <= latest && Files.isRegularFile(file.toPath(), LinkOption.NOFOLLOW_LINKS))
                        found.add(file);
                }
            } catch (IOException | SecurityException ignored) { }
        }
        List<File> files = new ArrayList<>(found);
        files.sort(Comparator.comparing((File f) -> !EA_FILE.matcher(f.getName()).matches())
                .thenComparing(f -> f.getName().toLowerCase(Locale.ROOT).contains("rollback"))
                .thenComparing(Comparator.comparingLong(File::lastModified).reversed()).thenComparing(File::getName));

        Set<String> results = new LinkedHashSet<>();
        int matched = 0;
        for (int i = 0; i < Math.min(files.size(), 24); i++) {
            File file = files.get(i);
            try {
                String excerpt = read(file);
                if (!EA_FILE.matcher(file.getName()).matches() && !PRODUCT.matcher(excerpt).find()) continue;
                matched++;
                String prefix = file.getName().toLowerCase(Locale.ROOT).contains("rollback") ? "Rollback · " : "";
                addDetails(excerpt, prefix, results);
            } catch (IOException | SecurityException ignored) { }
        }
        if (matched == 0) return last + title + "No matching saved EA setup log could be read for this installation.";
        String body = "Matching saved setup logs: " + matched;
        return last + title + body + "\n" + (results.isEmpty()
                ? "No recognized failure was found in the examined portions." : String.join("\n", results));
    }

    private static String read(File file) throws IOException {
        try (RandomAccessFile in = new RandomAccessFile(file, "r")) {
            long size = in.length();
            byte[] head = new byte[(int)Math.min(size, HEAD_BYTES)];
            in.readFully(head);
            Charset charset = StandardCharsets.UTF_8;
            if (head.length >= 2) {
                if ((head[0] == -1 && head[1] == -2) || (head[0] > 0 && head[1] == 0)) charset = StandardCharsets.UTF_16LE;
                else if ((head[0] == -2 && head[1] == -1) || (head[0] == 0 && head[1] > 0)) charset = StandardCharsets.UTF_16BE;
            }
            String text = new String(head, charset);
            long offset = size <= 8L * 1024 * 1024 ? head.length : Math.max(head.length, size - TAIL_BYTES);
            if (charset != StandardCharsets.UTF_8 && (offset & 1) != 0 && offset < size) offset++;
            if (offset == size) return text;
            in.seek(offset);
            byte[] tail = new byte[(int)(size - offset)];
            in.readFully(tail);
            String end = new String(tail, charset);
            return offset == head.length ? text + end : text + "\n" + end.substring(end.indexOf('\n') + 1);
        }
    }

    private static void addDetails(String text, String prefix, Set<String> results) {
        Set<String> details = new LinkedHashSet<>();
        String operation = "";
        Matcher m = EA_STEP.matcher(text);
        while (m.find() && details.size() < 8) {
            if (m.group(1) != null) operation = m.group(1);
            else if (!m.group(2).equals("0")) {
                details.add("EA MSI status " + m.group(2) + (operation.isEmpty() ? "" : " during " + operation));
                operation = "";
            }
        }
        m = EA_STATUS.matcher(text);
        while (m.find() && details.size() < 10) details.add("EA setup reported " + m.group(1));
        m = WINE_ACTION.matcher(text);
        while (m.find() && details.size() < 12) details.add("Wine MSI action " + m.group(1) + " returned 0");
        m = CUSTOM_FAILURE.matcher(text);
        while (m.find() && details.size() < 14) details.add("Custom action " + m.group(1) + " returned " + m.group(2));
        m = FAILED_ACTION.matcher(text);
        while (m.find() && details.size() < 12) details.add("MSI action " + m.group(1) + " failed (return value 3)");
        m = PACKAGE_RESULT.matcher(text);
        while (m.find() && details.size() < 16) {
            String code = m.group(3);
            if (Long.parseLong(code.substring(2), 16) == 0) continue;
            String id = m.group(2).toLowerCase(Locale.ROOT);
            String component = id.contains("vcredist") || id.contains("vc_redist") ? "Visual C++ package"
                    : id.contains("eaapp") || id.contains("eadesktop") ? "EA app package" : "Installer package";
            details.add(component + " (" + m.group(1) + ") returned " + code);
        }
        for (Pattern pattern : new Pattern[]{MSI_ERROR, BUNDLE_ERROR}) {
            m = pattern.matcher(text);
            while (m.find() && details.size() < 20) details.add("Installer error " + m.group(1));
        }
        for (String detail : details) {
            if (results.size() >= 30) break;
            results.add(prefix + detail);
        }
    }
}
