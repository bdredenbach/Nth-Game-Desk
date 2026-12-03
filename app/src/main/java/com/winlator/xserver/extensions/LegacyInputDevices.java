package com.winlator.xserver.extensions;

import com.winlator.xconnector.XOutputStream;
import com.winlator.xconnector.XStreamLock;
import com.winlator.xserver.Atom;
import com.winlator.xserver.Keyboard;
import com.winlator.xserver.XClient;
import com.winlator.xserver.errors.XRequestError;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;

import static com.winlator.xserver.XClientRequestHandler.RESPONSE_CODE_SUCCESS;
import static com.winlator.xserver.extensions.XInputExtension.DeviceClass;
import static com.winlator.xserver.extensions.XInputExtension.DeviceID;

/** The XI 1.x ListInputDevices reply used by legacy X clients. */
final class LegacyInputDevices {
    static final byte LIST_INPUT_DEVICES = 2;
    private static final byte[] POINTER_NAME = XInputExtension.MASTER_POINTER_NAME.getBytes(StandardCharsets.US_ASCII);
    private static final byte[] KEYBOARD_NAME = "Virtual Core Keyboard".getBytes(StandardCharsets.US_ASCII);
    private static final int BUTTON_INFO_BYTES = 4;
    private static final int VALUATOR_INFO_BYTES = 8 + 2 * 12;
    private static final int KEY_INFO_BYTES = 8;

    private LegacyInputDevices() {}

    static void list(XClient client, XOutputStream output) throws IOException, XRequestError {
        if (client.getRemainingRequestLength() != 0) throw new XRequestError(16, 0); // X11 BadLength
        try (XStreamLock lock = output.lock()) {
            output.write(reply(client.getSequenceNumber()));
        }
    }

    static byte[] reply(short sequence) {
        int payloadBytes = 2 * 8 + BUTTON_INFO_BYTES + VALUATOR_INFO_BYTES + KEY_INFO_BYTES
                + 1 + POINTER_NAME.length + 1 + KEYBOARD_NAME.length;
        int words = (payloadBytes + 3) / 4;
        ByteBuffer out = ByteBuffer.allocate(32 + words * 4).order(ByteOrder.LITTLE_ENDIAN);
        out.put(RESPONSE_CODE_SUCCESS).put(LIST_INPUT_DEVICES).putShort(sequence).putInt(words).put((byte)2);
        out.position(32);

        // XI1 groups all device records first, then all classes, then counted, unpadded names.
        device(out, "MOUSE", DeviceID.MASTER_POINTER, 2, 0);
        device(out, "KEYBOARD", DeviceID.MASTER_KEYBOARD, 1, 1);

        out.put((byte)DeviceClass.BUTTON_CLASS.ordinal()).put((byte)BUTTON_INFO_BYTES);
        out.putShort(XInputExtension.POINTER_BUTTON_COUNT);
        out.put((byte)DeviceClass.VALUATOR_CLASS.ordinal()).put((byte)VALUATOR_INFO_BYTES);
        out.put((byte)2).put((byte)0).putInt(0); // Two relative axes, no motion history.
        for (int axis = 0; axis < 2; axis++) out.putInt(0).putInt(0).putInt(0);
        out.put((byte)DeviceClass.KEY_CLASS.ordinal()).put((byte)KEY_INFO_BYTES);
        out.put((byte)Keyboard.MIN_KEYCODE).put((byte)Keyboard.MAX_KEYCODE);
        out.putShort((short)(Keyboard.MAX_KEYCODE - Keyboard.MIN_KEYCODE + 1)).putShort((short)0);
        out.put((byte)POINTER_NAME.length).put(POINTER_NAME);
        out.put((byte)KEYBOARD_NAME.length).put(KEYBOARD_NAME);
        return out.array();
    }

    private static void device(ByteBuffer out, String type, DeviceID id, int classes, int use) {
        out.putInt(Atom.internAtom(type)).put((byte)id.ordinal()).put((byte)classes).put((byte)use).put((byte)0);
    }
}
