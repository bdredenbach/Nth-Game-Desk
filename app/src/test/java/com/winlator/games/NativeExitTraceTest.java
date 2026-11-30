package com.winlator.games;

import com.google.protobuf.CodedOutputStream;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import org.junit.Test;
import static org.junit.Assert.*;

public class NativeExitTraceTest {
    interface Write { void emit(CodedOutputStream out) throws IOException; }

    private static byte[] message(Write writer) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        CodedOutputStream out = CodedOutputStream.newInstance(bytes);
        writer.emit(out);
        out.flush();
        return bytes.toByteArray();
    }

    private static byte[] thread(int tid, String name) throws IOException {
        return message(entry -> {
            entry.writeUInt32(1, tid);
            entry.writeByteArray(2, message(t -> {
                t.writeString(2, name);
                t.writeByteArray(4, message(frame -> {
                    frame.writeUInt64(1, 512);
                    frame.writeString(4, "draw");
                    frame.writeString(6, "/vendor/lib64/libexample.so");
                }));
            }));
        });
    }

    @Test public void reportsOnlyTheFaultingThreadEvenWhenItComesFirst() throws Exception {
        byte[] trace = message(out -> {
            out.writeByteArray(16, thread(81, "surface"));
            out.writeByteArray(16, thread(12, "main"));
            out.writeUInt32(6, 81);
            out.writeByteArray(10, message(sig -> { sig.writeString(2,"SIGILL"); sig.writeString(4,"ILL_ILLOPC"); }));
            out.writeByteArray(17, new byte[128]);
        });
        assertEquals("SIGILL ILL_ILLOPC\nsurface\nlibexample.so+0x200 draw",
                NativeExitTrace.summarize(new ByteArrayInputStream(trace)));
    }
}
