package com.winlator.xserver;

import android.util.Log;
import java.util.HashSet;

/** Opt-in lab trace of drawable IDs and geometry. Each distinct request is recorded once. */
public final class FrameTrace {
    public static final boolean ENABLED = Log.isLoggable("NthFrames", Log.DEBUG);
    private static final HashSet<String> seen = new HashSet<>();
    public static synchronized void note(String key) {
        if (seen.size() < 4096 && seen.add(key)) Log.d("NthFrames", key);
    }
    private FrameTrace() {}
}
