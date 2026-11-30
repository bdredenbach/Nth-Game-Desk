package com.winlator.box64;

import java.io.File;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;

public final class Box64Binary {
    private Box64Binary() {}

    /** Update the interpreter and library search path before publishing the extracted file. */
    public static void prepare(File file) throws IOException {
        byte[] original = "/data/data/com.winlator/files/".getBytes(StandardCharsets.US_ASCII);
        byte[] relocated = "/data/data/com.nthwinpc/files/".getBytes(StandardCharsets.US_ASCII);
        try (RandomAccessFile input = new RandomAccessFile(file, "rw")) {
            if (input.length() < 64 || input.length() > Integer.MAX_VALUE ||
                    input.readInt() != 0x7f454c46 || input.read() != 2 || input.read() != 1) {
                throw new IOException("The Box64 executable is missing or incomplete.");
            }
            input.seek(18);
            if (input.read() != 183 || input.read() != 0) throw new IOException("Box64 requires an ARM64 executable.");
            byte[] block = new byte[65536];
            long length = input.length();
            // Overlap the reads so a path crossing a block boundary is visited in full.
            for (long offset = 0; offset < length; offset += block.length - original.length + 1) {
                int count = (int)Math.min(block.length, length - offset);
                input.seek(offset);
                input.readFully(block, 0, count);
                boolean changed = false;
                for (int i = 0; i <= count - original.length; i++) {
                    if (block[i] != original[0]) continue;
                    int j = 1;
                    while (j < original.length && block[i + j] == original[j]) j++;
                    if (j == original.length) {
                        System.arraycopy(relocated, 0, block, i, relocated.length);
                        changed = true;
                        i += relocated.length - 1;
                    }
                }
                if (changed) {
                    input.seek(offset);
                    input.write(block, 0, count);
                }
            }
        }
    }
}
