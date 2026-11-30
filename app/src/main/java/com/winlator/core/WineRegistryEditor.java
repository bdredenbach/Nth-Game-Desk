package com.winlator.core;

import com.winlator.math.Mathf;
import java.io.BufferedWriter;
import java.io.Closeable;
import java.io.File;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.CharBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Locale;
import java.util.concurrent.locks.ReentrantLock;

/** Edit the Wine registry in character offsets and publish the complete file once. */
public class WineRegistryEditor implements Closeable {
    private static final ReentrantLock transaction = new ReentrantLock();
    private final Path file;
    private final StringBuilder text;
    private final String newline;
    private boolean createKeyIfNotExist = true;
    private boolean modified;
    private boolean closed;

    public WineRegistryEditor(File source) {
        transaction.lock();
        try {
            file = source.getCanonicalFile().toPath();
            byte[] bytes;
            try {
                bytes = Files.readAllBytes(file);
            } catch (NoSuchFileException missing) {
                bytes = new byte[0];
            }
            text = new StringBuilder(new String(bytes, StandardCharsets.UTF_8));
            newline = text.indexOf("\r\n") < 0 ? "\n" : "\r\n";
        } catch (IOException error) {
            transaction.unlock();
            throw new UncheckedIOException("Could not open " + source.getName(), error);
        } catch (RuntimeException | Error error) {
            transaction.unlock();
            throw error;
        }
    }

    private static String escape(String value) {
        return value.replace("\\", "\\\\").replace("\"", "\\\"");
    }

    private static String unescape(String value) {
        return value.replace("\\\"", "\"").replace("\\\\", "\\");
    }

    public void setCreateKeyIfNotExist(boolean enabled) { createKeyIfNotExist = enabled; }

    @Override public void close() {
        if (closed) return;
        closed = true;
        try {
            if (modified) save();
        } catch (IOException error) {
            throw new UncheckedIOException("Could not write " + file.getFileName(), error);
        } finally {
            transaction.unlock();
        }
    }

    private void save() throws IOException {
        Path staged = Files.createTempFile(file.getParent(), ".wine-reg-", ".tmp");
        try {
            try (BufferedWriter writer = Files.newBufferedWriter(staged, StandardCharsets.UTF_8)) {
                writer.append(text);
            }
            if (Files.exists(file)) Files.setPosixFilePermissions(staged, Files.getPosixFilePermissions(file));
            Files.move(staged, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } finally {
            Files.deleteIfExists(staged);
        }
    }

    public String getStringValue(String key, String name) {
        return getStringValue(key, name, null);
    }

    public String getStringValue(String key, String name, String fallback) {
        String value = getRawValue(key, name);
        return value != null && value.length() >= 2 && value.startsWith("\"") && value.endsWith("\"")
                ? unescape(value.substring(1, value.length() - 1)) : fallback;
    }

    public void setStringValue(String key, String name, String value) {
        setRawValue(key, name, value != null ? "\""+escape(value)+"\"" : "\"\"");
    }

    public void setStringValues(String key, String[]... items) {
        for (String[] item : items) setStringValue(key, item[0], item[1]);
    }

    public Integer getDwordValue(String key, String name) {
        return getDwordValue(key, name, null);
    }

    public Integer getDwordValue(String key, String name, Integer fallback) {
        String value = getRawValue(key, name);
        if (value == null || !value.startsWith("dword:")) return fallback;
        try { return Integer.parseUnsignedInt(value.substring(6), 16); }
        catch (NumberFormatException e) { return fallback; }
    }

    public void setDwordValue(String key, String name, int value) {
        setRawValue(key, name, "dword:"+String.format(Locale.ENGLISH, "%08x", value));
    }

    public void setHexValue(String key, String name, String value) {
        int start = (int)Mathf.roundTo(name.length(), 2) + 7;
        StringBuilder lines = new StringBuilder();
        for (int i = 0, j = start; i < value.length(); i++) {
            if (i > 0 && (i % 2) == 0) lines.append(",");
            if (j++ > 56) {
                lines.append("\\\n  ");
                j = 8;
            }
            lines.append(value.charAt(i));
        }
        setRawValue(key, name, "hex:"+lines);
    }

    public void setHexValues(String key, String name, byte[] bytes) {
        StringBuilder data = new StringBuilder();
        for (byte b : bytes) data.append(String.format(Locale.ENGLISH, "%02x", Byte.toUnsignedInt(b)));
        setHexValue(key, name, data.toString());
    }

    public byte[] getHexValues(String key, String name) {
        String value = getRawValue(key, name);
        if (value != null && (value.startsWith("hex:") || value.startsWith("hex("))) {
            String[] items = value.substring(value.indexOf(':') + 1).replace("\\\r\n", "").replace("\\\n", "").replace(" ", "").split(",");
            byte[] bytes = new byte[items.length];
            for (int i = 0; i < items.length; i++) {
                try {
                    bytes[i] = Integer.decode("0x"+items[i]).byteValue();
                }
                catch (NumberFormatException e) {}
            }
            return bytes;
        }
        return null;
    }

    public String getSymlinkValue(String key, String name) {
        byte[] symlinkBytes = getHexValues(key, name);
        if (symlinkBytes != null) {
            CharBuffer buffer = ByteBuffer.wrap(symlinkBytes).order(ByteOrder.LITTLE_ENDIAN).asCharBuffer();
            return buffer.toString().replace("\\Registry\\Machine\\", "");
        }
        else return null;
    }


    private int lineStartingWith(String prefix, int from) {
        int pos = text.indexOf(prefix, from);
        while (pos >= 0 && pos > 0 && text.charAt(pos - 1) != '\n') pos = text.indexOf(prefix, pos + 1);
        return pos;
    }

    private int section(String key) { return lineStartingWith("[" + escape(key) + "]", 0); }

    private int nextSection(int header) {
        int next = text.indexOf("\n[", header + 1);
        return next < 0 ? text.length() : next + 1;
    }

    private static String valueLabel(String name) { return name == null ? "@=" : "\"" + escape(name) + "\"="; }

    private int contentEnd(int from) {
        int end = text.indexOf("\n", from);
        if (end < 0) return text.length();
        return end > from && text.charAt(end - 1) == '\r' ? end - 1 : end;
    }

    private int endOfValue(int from, int limit) {
        while (true) {
            int end = contentEnd(from);
            int lf = text.indexOf("\n", end);
            if (end == from || text.charAt(end - 1) != '\\' || lf < 0 || lf + 1 >= limit) return end;
            from = lf + 1;
        }
    }

    private String getRawValue(String key, String name) {
        int header = section(key);
        if (header < 0) return null;
        int limit = nextSection(header);
        String label = valueLabel(name);
        int pos = lineStartingWith(label, header);
        if (pos < 0 || pos >= limit) return null;
        int start = pos + label.length();
        return text.substring(start, endOfValue(start, limit));
    }

    private int appendSection(String key) {
        if (text.length() > 0) {
            if (text.charAt(text.length() - 1) != '\n') text.append(newline);
            text.append(newline);
        }
        int header = text.length();
        long now = System.currentTimeMillis();
        long filetime = (now + 11644473600000L) * 10000L;
        text.append('[').append(escape(key)).append("] ").append(now / 1000L).append(newline)
                .append("#time=").append(Long.toHexString(filetime)).append(newline);
        return header;
    }

    private void setRawValue(String key, String name, String value) {
        int header = section(key);
        if (header < 0) {
            if (!createKeyIfNotExist) return;
            header = appendSection(key);
        }
        int limit = nextSection(header);
        String label = valueLabel(name);
        int pos = lineStartingWith(label, header);
        value = value.replace("\r\n", "\n").replace("\n", newline);
        if (pos >= 0 && pos < limit) {
            int start = pos + label.length();
            int end = endOfValue(start, limit);
            if (value.equals(text.substring(start, end))) return;
            text.replace(start, end, value);
        } else {
            int end = limit;
            while (end > header && (text.charAt(end - 1) == '\n' || text.charAt(end - 1) == '\r')) end--;
            text.insert(end, newline + label + value);
        }
        modified = true;
    }

    public void removeValue(String key, String name) {
        int header = section(key);
        if (header < 0) return;
        int limit = nextSection(header);
        String label = valueLabel(name);
        int pos = lineStartingWith(label, header);
        if (pos < 0 || pos >= limit) return;
        int end = endOfValue(pos + label.length(), limit);
        int next = text.indexOf("\n", end);
        text.delete(pos, next < 0 ? end : next + 1);
        modified = true;
    }

    public boolean removeKey(String key) { return removeKey(key, false); }

    public boolean removeKey(String key, boolean removeTree) {
        boolean removed = false;
        String child = "[" + escape(key + "\\");
        int pos = section(key);
        while (pos >= 0) {
            text.delete(pos, nextSection(pos));
            removed = true;
            pos = section(key);
        }
        if (removeTree) {
            pos = lineStartingWith(child, 0);
            while (pos >= 0) {
                text.delete(pos, nextSection(pos));
                removed = true;
                pos = lineStartingWith(child, pos);
            }
        }
        modified |= removed;
        return removed;
    }
}
