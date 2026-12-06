package com.winlator.games.win11;

import android.net.LocalSocket;
import android.os.SystemClock;
import java.io.IOException;
import java.io.InputStream;
import java.io.InterruptedIOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;

/** Fixed Windows PE actions, sent through the VM's local keyboard monitor. */
final class SetupKeys {
    static final String[] IMAGE_INSTALL = {
            "for %d in (c d e f g h i j k l m n o p q r s t u v w y z) do @if exist %d:\\nthimage.cmd call %d:\\nthimage.cmd"
    };
    static final String[] LOG = {
            "set nthlog=",
            "for /r x:\\ %f in (setupact*.log) do @set \"nthlog=%f\"",
            "if defined nthlog (start \"\" notepad \"%nthlog%\") else (echo No Setup activity log found on X:)"
    };

    private SetupKeys() {}

    static void send(WindowsVm vm, String[] input, boolean commands) throws IOException {
        try (LocalSocket socket = vm.socket("monitor.sock")) {
            socket.setSoTimeout(3500);
            InputStream reader = socket.getInputStream();
            OutputStream writer = socket.getOutputStream();
            WindowsVm.readMonitorReply(reader);
            for (String line : input) {
                if (!commands) {
                    press(reader, writer, line);
                    continue;
                }
                for (int i = 0; i < line.length(); i++) {
                    press(reader, writer, usKey(line.charAt(i)));
                }
                press(reader, writer, "ret");
            }
        }
    }

    private static void press(InputStream in, OutputStream out, String key) throws IOException {
        if (Thread.currentThread().isInterrupted()) throw new InterruptedIOException();
        out.write(("sendkey " + key + " 40\n").getBytes(StandardCharsets.US_ASCII));
        String reply = WindowsVm.readMonitorReply(in);
        if (reply.contains("Error:") || reply.contains("invalid parameter"))
            throw new IOException("Windows could not receive the Setup shortcut.");
        SystemClock.sleep(95);
    }

    private static String usKey(char c) {
        switch (c) {
            case ' ': return "spc";
            case ':': return "shift-semicolon";
            case '\\': return "backslash";
            case '.': return "dot";
            case '/': return "slash";
            case '=': return "equal";
            case '%': return "shift-5";
            case '(': return "shift-9";
            case ')': return "shift-0";
            case '*': return "shift-8";
            case '@': return "shift-2";
            case '"': return "shift-apostrophe";
            default: return String.valueOf(Character.toLowerCase(c));
        }
    }
}
