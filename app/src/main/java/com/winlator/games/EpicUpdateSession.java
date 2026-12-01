package com.winlator.games;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;
import java.util.Objects;

/** Tracks Epic's display connections across the updater's process restart. */
public final class EpicUpdateSession<T> {
    public enum Result { CLOSED, NO_WINDOW, CANCELLED }

    private final Map<T, Integer> connected = new HashMap<>();
    private final Map<Integer, T> mappedWindows = new HashMap<>();
    private final Set<Integer> replacementPids = new HashSet<>();
    private T original;
    private int originalPid;
    private volatile boolean contentUpdated;
    private boolean originalExited;

    public boolean hasContentUpdate() {
        return contentUpdated;
    }

    public synchronized boolean firstContentUpdate(int windowId) {
        if (cancelled || contentUpdated || !mappedWindows.containsKey(windowId)) return false;
        contentUpdated = true;
        return true;
    }
    private int replacements;
    private int handled;
    private boolean cancelled;

    public synchronized boolean windowMapped(int windowId, T owner, int pid) {
        if (cancelled || owner == null) return false;
        mappedWindows.put(windowId, owner);
        return windowOpened(owner, pid);
    }

    public synchronized void windowHidden(int windowId) {
        if (mappedWindows.remove(windowId) != null) notifyAll();
    }

    public synchronized void awaitWindowsClosed() throws InterruptedException {
        while (!cancelled && !mappedWindows.isEmpty()) wait();
    }

    public synchronized boolean windowOpened(T owner, int pid) {
        if (cancelled || owner == null || connected.containsKey(owner)) return false;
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
     * The first visible window can belong to the replacement, after the bootstrap exits.
     */
    public synchronized boolean awaitRestart(long graceMillis, BooleanSupplier logRequestsRestart)
            throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(graceMillis);
        originalExited = true;
        while (!cancelled) {
            if (replacements > handled || logRequestsRestart.getAsBoolean()) return true;
            long remaining = deadline - System.nanoTime();
            if (remaining <= 0) return false;
            TimeUnit.NANOSECONDS.timedWait(this, Math.min(remaining, TimeUnit.MILLISECONDS.toNanos(250)));
        }
        return false;
    }

    public synchronized boolean isCancelled() { return cancelled; }

    public synchronized void disconnected(T owner) {
        connected.remove(owner);
        mappedWindows.values().removeAll(java.util.Collections.singleton(owner));
        notifyAll();
    }

    public synchronized void cancel() {
        cancelled = true;
        notifyAll();
    }

    public synchronized <A> Result awaitReplacement(long timeoutMillis, Supplier<A> activity, Runnable onOpened) throws InterruptedException {
        originalExited = true;
        A previous = activity.get();
        long timeout = TimeUnit.MILLISECONDS.toNanos(timeoutMillis);
        long deadline = System.nanoTime() + timeout;
        while (replacements == handled && !cancelled) {
            long remaining = deadline - System.nanoTime();
            A latest = activity.get();
            if (!Objects.equals(latest, previous)) {
                previous = latest;
                deadline = System.nanoTime() + timeout;
                remaining = timeout;
            }
            if (remaining <= 0) return Result.NO_WINDOW;
            TimeUnit.NANOSECONDS.timedWait(this, Math.min(remaining, TimeUnit.SECONDS.toNanos(1)));
        }
        if (!cancelled) onOpened.run();
        while (!cancelled && connected.entrySet().stream().anyMatch(entry ->
                entry.getKey() != original && (entry.getValue() <= 0 || entry.getValue() != originalPid))) wait();
        handled++;
        return cancelled ? Result.CANCELLED : Result.CLOSED;
    }
}
