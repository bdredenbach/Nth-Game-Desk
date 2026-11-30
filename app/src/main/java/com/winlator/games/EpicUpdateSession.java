package com.winlator.games;

import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.function.LongSupplier;

/** Tracks Epic's display connections across the updater's process restart. */
public final class EpicUpdateSession<T> {
    public enum Result { CLOSED, NO_WINDOW, CANCELLED }

    private final Set<T> connected = new HashSet<>();
    private final Set<Integer> replacementPids = new HashSet<>();
    private T original;
    private int originalPid;
    private boolean originalExited;
    private int replacements;
    private int handled;
    private boolean cancelled;

    public synchronized boolean windowOpened(T owner, int pid) {
        if (cancelled || owner == null || connected.contains(owner)) return false;
        if (original == null && !originalExited) {
            original = owner;
            originalPid = pid;
        } else if (owner != original) {
            if (pid > 0 && pid == originalPid) return false;
            if (pid <= 0 || replacementPids.add(pid)) replacements++;
        }
        connected.add(owner);
        notifyAll();
        return true;
    }

    public synchronized void disconnected(T owner) {
        connected.remove(owner);
        notifyAll();
    }

    public synchronized void cancel() {
        cancelled = true;
        notifyAll();
    }

    public synchronized Result awaitReplacement(long timeoutMillis, LongSupplier logModified, Runnable onOpened) throws InterruptedException {
        originalExited = true;
        long modified = logModified.getAsLong();
        long timeout = TimeUnit.MILLISECONDS.toNanos(timeoutMillis);
        long deadline = System.nanoTime() + timeout;
        while (replacements == handled && !cancelled) {
            long remaining = deadline - System.nanoTime();
            if (remaining <= 0) {
                long latest = logModified.getAsLong();
                if (latest == modified) return Result.NO_WINDOW;
                modified = latest;
                deadline = System.nanoTime() + timeout;
                continue;
            }
            TimeUnit.NANOSECONDS.timedWait(this, remaining);
        }
        if (!cancelled) onOpened.run();
        while (!cancelled && connected.size() > (connected.contains(original) ? 1 : 0)) wait();
        handled++;
        return cancelled ? Result.CANCELLED : Result.CLOSED;
    }
}
