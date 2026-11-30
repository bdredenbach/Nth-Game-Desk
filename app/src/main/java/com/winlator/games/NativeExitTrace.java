package com.winlator.games;

import com.google.protobuf.CodedInputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.util.HashMap;
import java.util.Map;

/** Select the signal and the crashing thread's frames from Android's debuggerd tombstone.proto. */
final class NativeExitTrace {
    private static final int LIMIT = 8 * 1024 * 1024;

    static String summarize(InputStream trace) throws IOException {
        CodedInputStream in = CodedInputStream.newInstance(trace);
        in.setSizeLimit(LIMIT);
        int tid = -1;
        String signal = "";
        Map<Integer, String> threads = new HashMap<>();
        for (int tag; (tag = in.readTag()) != 0;) {
            switch (tag) {
                case 48: tid = in.readUInt32(); break;
                case 82:
                    int limit = submessage(in);
                    String name = "", code = "";
                    for (int field; (field = in.readTag()) != 0;) {
                        if (field == 18) name = shortString(in);
                        else if (field == 34) code = shortString(in);
                        else in.skipField(field);
                    }
                    in.popLimit(limit);
                    signal = (name + " " + code).trim();
                    break;
                case 130:
                    int end = submessage(in);
                    int key = -1;
                    String thread = "";
                    for (int field; (field = in.readTag()) != 0;) {
                        if (field == 8) key = in.readUInt32();
                        else if (field == 18) thread = readThread(in);
                        else in.skipField(field);
                    }
                    in.popLimit(end);
                    if (key >= 0 && (threads.size() < 512 || key == tid)) threads.put(key, thread);
                    break;
                default: in.skipField(tag);
            }
        }
        return (signal + "\n" + threads.getOrDefault(tid, "")).trim();
    }

    private static String readThread(CodedInputStream in) throws IOException {
        int limit = submessage(in);
        String name = "";
        StringBuilder frames = new StringBuilder();
        int count = 0;
        for (int tag; (tag = in.readTag()) != 0;) {
            if (tag == 18) name = shortString(in);
            else if (tag == 34 && count++ < 8) frames.append("\n").append(readFrame(in));
            else in.skipField(tag);
        }
        in.popLimit(limit);
        return (name + frames).trim();
    }

    private static String readFrame(CodedInputStream in) throws IOException {
        int limit = submessage(in);
        String module = "", function = "";
        long pc = 0;
        for (int tag; (tag = in.readTag()) != 0;) {
            if (tag == 8) pc = in.readUInt64();
            else if (tag == 34) function = shortString(in);
            else if (tag == 50) module = new File(shortString(in)).getName();
            else in.skipField(tag);
        }
        in.popLimit(limit);
        return module + "+0x" + Long.toHexString(pc) + (function.isEmpty() ? "" : " " + function);
    }

    private static int submessage(CodedInputStream in) throws IOException {
        return in.pushLimit(in.readRawVarint32());
    }

    private static String shortString(CodedInputStream in) throws IOException {
        int length = in.readRawVarint32();
        if (length < 0) throw new IOException("Invalid tombstone string length.");
        int count = Math.min(length, 240);
        String value = new String(in.readRawBytes(count), java.nio.charset.StandardCharsets.UTF_8);
        in.skipRawBytes(length - count);
        return value;
    }
}
