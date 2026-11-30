package com.winlator.games;

import com.winlator.box64.Box64Binary;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import static org.junit.Assert.*;

public class Box64BinaryTest {
    @Rule public TemporaryFolder folder = new TemporaryFolder();

    @Test public void rebasesBothLoaderPathsAndAcceptsTheResultOnRetry() throws Exception {
        String prefix = "/data/data/com.winlator/files/rootfs/lib";
        String entries = prefix + "/ld-linux-aarch64.so.1\0" + prefix + "\0";
        byte[] image = new byte[65531 + entries.length()];
        image[0] = 0x7f; image[1] = 'E'; image[2] = 'L'; image[3] = 'F';
        image[4] = 2; image[5] = 1; image[18] = (byte)183;
        System.arraycopy(entries.getBytes(StandardCharsets.US_ASCII), 0, image, 65531, entries.length());
        Path bin = folder.newFile("box64").toPath();
        Files.write(bin, image);
        Box64Binary.prepare(bin.toFile());
        byte[] updated = Files.readAllBytes(bin);
        assertEquals(image.length, updated.length);
        assertEquals(entries.replace("com.winlator", "com.nthwinpc"),
                new String(updated, 65531, entries.length(), StandardCharsets.US_ASCII));
        Box64Binary.prepare(bin.toFile());
        assertArrayEquals(updated, Files.readAllBytes(bin));
    }

    @Test(expected = IOException.class) public void rejectsTruncatedExtraction() throws Exception {
        Box64Binary.prepare(folder.newFile("box64"));
    }
}
