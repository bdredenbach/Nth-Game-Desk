package com.winlator.xserver.extensions;

import com.winlator.xserver.Atom;
import org.junit.Test;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import static org.junit.Assert.*;

public class LegacyInputDevicesTest {
    private static String readName(ByteBuffer in) {
        byte[] bytes = new byte[in.get() & 255];
        in.get(bytes);
        return new String(bytes, StandardCharsets.US_ASCII);
    }

    @Test public void describesBothCoreDevicesWithTheWireLayoutExpectedByXI1() {
        ByteBuffer in = ByteBuffer.wrap(LegacyInputDevices.reply((short)0xabcd)).order(ByteOrder.LITTLE_ENDIAN);
        assertEquals(1, in.get());
        assertEquals(2, in.get());
        assertEquals(0xabcd, in.getShort() & 0xffff);
        assertEquals((in.capacity() - 32) / 4, in.getInt());
        assertEquals(2, in.get());
        while (in.position() < 32) assertEquals(0, in.get());

        assertEquals("MOUSE", Atom.getName(in.getInt()));
        assertEquals(2, in.get()); // Core pointer ID.
        assertEquals(2, in.get()); // Button and valuator classes.
        assertEquals(0, in.get()); // IsXPointer.
        assertEquals(0, in.get());
        assertEquals("KEYBOARD", Atom.getName(in.getInt()));
        assertEquals(3, in.get());
        assertEquals(1, in.get()); // Key class.
        assertEquals(1, in.get()); // IsXKeyboard.
        assertEquals(0, in.get());

        assertEquals(1, in.get());
        assertEquals(4, in.get());
        assertEquals(3, in.getShort());
        assertEquals(2, in.get());
        assertEquals(32, in.get());
        assertEquals(2, in.get()); // X and Y.
        assertEquals(0, in.get()); // Relative.
        assertEquals(0, in.getInt()); // Motion history.
        for (int axis = 0; axis < 2; axis++) {
            assertEquals(0, in.getInt()); // Resolution.
            assertEquals(0, in.getInt()); // Minimum.
            assertEquals(0, in.getInt()); // Maximum.
        }
        assertEquals(0, in.get());
        assertEquals(8, in.get());
        assertEquals(8, in.get() & 255);
        assertEquals(255, in.get() & 255);
        assertEquals(248, in.getShort());
        assertEquals(0, in.getShort());

        assertEquals("Virtual Core Pointer", readName(in));
        assertEquals("Virtual Core Keyboard", readName(in));
        assertTrue(in.remaining() < 4);
        while (in.hasRemaining()) assertEquals(0, in.get());
    }
}
