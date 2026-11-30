package com.winlator.games;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import java.util.function.LongSupplier;

/** Tracks Epic's display connections across the updater's process restart. */
public final class EpicUpdateSession<T> {
    public enum Result { CLOSED, NO_WINDOW, CANCELLED }

    private final Map<T, Integer> connected = new HashMap<>();
    private final Set<Integer> replacementPids = new HashSet<>();
    private boolean windowSeen;
    private T original;
    private int originalPid;
    private boolean originalExited;
    private int replacements;
    private int handled;
    private boolean cancelled;

    public synchronized boolean windowOpened(T owner, int pid) {
        if (cancelled || owner == null || connected.containsKey(owner)) return false;
        windowSeen = true;
        if (original == null && !originalExited) {
            original = owner;
            originalPid = pid;
        } else if (owner != original) {
            if ((pid <= 0 || pid != originalPid) && (pid <= 0 || replacementPids.add(pid))) replacements++;
        }
        connected.put(owner, pid);
        notifyAll();
        return true;
    }

    /**
     * An updater can rotate its log after the bootstrap process has already exited.
     * A visible launcher gets a short grace period for that evidence or a new window.
     */
    public synchronized boolean awaitRestart(long graceMillis, BooleanSupplier logRequestsRestart)
            throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(graceMillis);
        originalExited = true;
        while (!cancelled) {
            if (replacements > handled || logRequestsRestart.getAsBoolean()) return true;
            long remaining = deadline - System.nanoTime();
            if (!windowSeen || remaining <= 0) return false;
            TimeUnit.NANOSECONDS.timedWait(this, Math.min(remaining, TimeUnit.MILLISECONDS.toNanos(250)));
        }
        return false;
    }

    public synchronized boolean isCancelled() { return cancelled; }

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
        while (!cancelled && connected.entrySet().stream().anyMatch(entry ->
                entry.getKey() != original && (entry.getValue() <= 0 || entry.getValue() != originalPid))) wait();
        handled++;
        return cancelled ? Result.CANCELLED : Result.CLOSED;
    }
}
