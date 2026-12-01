package com.winlator.games;

import java.io.File;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.util.Arrays;
import java.util.Comparator;
import java.util.Locale;

/** Looks up the exception record and its image in a Windows minidump without reading thread memory. */
final class EpicMinidump {
    private static final int MODULE_BYTES = 108;

    static String fromCrashFolder(File folder, long xmlTime) {
        File[] dumps = folder.listFiles((dir, name) -> name.toLowerCase(Locale.ROOT).endsWith(".dmp"));
        if (dumps == null || dumps.length == 0) return "No companion Windows minidump was found.";
        Arrays.sort(dumps, Comparator.comparingLong(File::lastModified).reversed());
        for (int i = 0; i < Math.min(4, dumps.length); i++) {
            File dump = dumps[i];
            if (!Files.isRegularFile(dump.toPath(), LinkOption.NOFOLLOW_LINKS)) continue;
            try (RandomAccessFile file = new RandomAccessFile(dump, "r")) {
                String result = exception(file, dump.lastModified(), xmlTime);
                if (!result.isEmpty()) return result;
            } catch (IOException ignored) { /* A partially written dump may lack a whole stream. */ }
        }
        return "No matching Windows minidump exception record could be read.";
    }

    private static String exception(RandomAccessFile file, long modified, long xmlTime) throws IOException {
        ByteBuffer header = read(file, 0, 32);
        if (header.getInt(0) != 0x504d444d || (header.getInt(4) & 0xffff) != 0xa793) return "";
        long time = uint(header, 20) * 1000;
        if (Math.abs((time == 0 ? modified : time) - xmlTime) > EpicStartupLogs.STARTUP_MS) return "";
        long count = uint(header, 8);
        if (count > 256) return "";
        ByteBuffer dirs = read(file, uint(header, 12), (int)count * 12);
        long exception = -1, modules = -1, moduleSize = 0;
        for (int pos = 0; pos < dirs.limit(); pos += 12) {
            long size = uint(dirs, pos + 4);
            long rva = uint(dirs, pos + 8);
            if (dirs.getInt(pos) == 6 && size >= 168 && rva + size <= file.length()) exception = rva;
            if (dirs.getInt(pos) == 4 && size >= 4 && rva + size <= file.length()) {
                modules = rva;
                moduleSize = size;
            }
        }
        if (exception < 0) return "";
        ByteBuffer record = read(file, exception, 56);
        int code = record.getInt(8);
        String reason = "";
        if (code == 0xc0000005 && uint(record, 32) >= 2) {
            long operation = record.getLong(40);
            if (operation == 0) reason = " (read access violation)";
            else if (operation == 1) reason = " (write access violation)";
            else if (operation == 8) reason = " (execute access violation)";
        }
        String result = String.format(Locale.ROOT, "Windows minidump exception · 0x%08X%s", code, reason);
        if (modules >= 0) {
            try {
                String location = module(file, modules, moduleSize, record.getLong(24));
                if (!location.isEmpty()) result += " in " + location;
            } catch (IOException ignored) { /* Keep the exception even if the module name is incomplete. */ }
        }
        return result + ".";
    }

    private static String module(RandomAccessFile file, long modules, long size, long address) throws IOException {
        long count = uint(read(file, modules, 4), 0);
        if (count > 4096 || 4 + count * MODULE_BYTES > size) return "";
        ByteBuffer table = read(file, modules + 4, (int)count * MODULE_BYTES);
        for (int pos = 0; pos < table.limit(); pos += MODULE_BYTES) {
            long offset = address - table.getLong(pos);
            if (Long.compareUnsigned(offset, uint(table, pos + 8)) >= 0) continue;
            long name = uint(table, pos + 20);
            long bytes = uint(read(file, name, 4), 0);
            if (bytes == 0 || bytes > 4096 || bytes % 2 != 0) return "";
            String path = new String(read(file, name + 4, (int)bytes).array(), StandardCharsets.UTF_16LE);
            String base = EpicCrashReport.moduleName(path);
            return base.isEmpty() ? "" : base + "+0x" + Long.toHexString(offset);
        }
        return "";
    }

    private static ByteBuffer read(RandomAccessFile file, long offset, int size) throws IOException {
        if (offset < 0 || offset > file.length() - size) throw new IOException("Incomplete minidump stream");
        byte[] bytes = new byte[size];
        file.seek(offset);
        file.readFully(bytes);
        return ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN);
    }

    private static long uint(ByteBuffer data, int offset) {
        return Integer.toUnsignedLong(data.getInt(offset));
    }
}
