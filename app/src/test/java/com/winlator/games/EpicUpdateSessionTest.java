package com.winlator.games;

import org.junit.Test;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import static org.junit.Assert.*;

public class EpicUpdateSessionTest {
    @Test public void processExitKeepsEachMappedEpicWindowUntilUnmapOrDisconnect() throws Exception {
        EpicUpdateSession<Object> session = new EpicUpdateSession<>();
        Object owner = new Object();
        assertTrue(session.windowMapped(11, owner, 25));
        assertFalse(session.windowMapped(12, owner, 25));
        assertFalse(session.hasContentUpdate());
        assertFalse(session.firstContentUpdate(999));
        session.windowHidden(11);
        assertFalse(session.firstContentUpdate(11));
        assertTrue(session.firstContentUpdate(12));
        assertTrue(session.hasContentUpdate());
        assertFalse(session.firstContentUpdate(12));
        CountDownLatch started = new CountDownLatch(1);
        FutureTask<Void> closing = new FutureTask<>(() -> {
            started.countDown();
            session.awaitWindowsClosed();
            return null;
        });
        Thread observer = new Thread(closing);
        observer.setDaemon(true);
        observer.start();
        assertTrue(started.await(1, TimeUnit.SECONDS));
        try {
            closing.get(50, TimeUnit.MILLISECONDS);
            fail("The sign-in window is still mapped");
        } catch (java.util.concurrent.TimeoutException expected) { }
        session.disconnected(owner);
        closing.get(1, TimeUnit.SECONDS);
        session.windowMapped(13, new Object(), 29);
        session.windowHidden(13);
        session.awaitWindowsClosed();
    }

    @Test public void keepsDisplayUntilTheReplacementDisconnects() throws Exception {
        EpicUpdateSession<Object> session = new EpicUpdateSession<>();
        Object original = new Object(), replacement = new Object();
        assertTrue(session.windowOpened(original, 168));
        assertFalse(session.windowOpened(original, 168));
        assertTrue(session.windowOpened(new Object(), 168));
        session.disconnected(original);
        CountDownLatch opened = new CountDownLatch(1);
        FutureTask<EpicUpdateSession.Result> result = new FutureTask<>(() -> session.awaitReplacement(2_000, () -> 1L, opened::countDown));
        Thread observer = new Thread(result);
        observer.setDaemon(true);
        observer.start();
        assertTrue(session.windowOpened(replacement, 291));
        assertTrue(opened.await(2, TimeUnit.SECONDS));
        assertFalse(result.isDone());
        session.disconnected(replacement);
        assertEquals(EpicUpdateSession.Result.CLOSED, result.get(2, TimeUnit.SECONDS));
    }

    @Test public void aSilentBootstrapCanHandOffAndCancelWhileTheReplacementIsOpen() throws Exception {
        EpicUpdateSession<Object> session = new EpicUpdateSession<>();
        CountDownLatch waiting = new CountDownLatch(1), opened = new CountDownLatch(1);
        FutureTask<EpicUpdateSession.Result> result = new FutureTask<>(() -> session.awaitReplacement(2_000,
                () -> { waiting.countDown(); return 1L; }, opened::countDown));
        Thread observer = new Thread(result);
        observer.setDaemon(true);
        observer.start();
        assertTrue(waiting.await(2, TimeUnit.SECONDS));
        session.windowOpened(new Object(), 291);
        assertTrue(opened.await(2, TimeUnit.SECONDS));
        session.cancel();
        assertEquals(EpicUpdateSession.Result.CANCELLED, result.get(2, TimeUnit.SECONDS));
    }

    @Test public void waitsForLateRestartEvidenceAfterAVisibleWindow() throws Exception {
        EpicUpdateSession<Object> session = new EpicUpdateSession<>();
        Object first = new Object();
        session.windowOpened(first, 168);
        session.disconnected(first);
        java.util.concurrent.atomic.AtomicBoolean rotating = new java.util.concurrent.atomic.AtomicBoolean();
        CountDownLatch checked = new CountDownLatch(1);
        FutureTask<Boolean> handoff = new FutureTask<>(() -> session.awaitRestart(2_000, () -> {
            checked.countDown();
            return rotating.get();
        }));
        Thread thread = new Thread(handoff);
        thread.setDaemon(true);
        thread.start();
        assertTrue(checked.await(1, TimeUnit.SECONDS));
        rotating.set(true);
        assertTrue(handoff.get(2, TimeUnit.SECONDS));
    }

    @Test public void firstVisibleWindowMayArriveAfterTheBootstrapExits() throws Exception {
        EpicUpdateSession<Object> session = new EpicUpdateSession<>();
        CountDownLatch checked = new CountDownLatch(1);
        FutureTask<Boolean> handoff = new FutureTask<>(() -> session.awaitRestart(2_000, () -> {
            checked.countDown();
            return false;
        }));
        Thread thread = new Thread(handoff);
        thread.setDaemon(true);
        thread.start();
        assertTrue(checked.await(1, TimeUnit.SECONDS));
        Object replacement = new Object();
        session.windowOpened(replacement, 291);
        assertTrue(handoff.get(1, TimeUnit.SECONDS));
        session.disconnected(replacement);
        assertEquals(EpicUpdateSession.Result.CLOSED, session.awaitReplacement(0, () -> 0L, () -> {}));
    }

    @Test public void aReplacementWindowCountsEvenWithNoRestartLog() throws Exception {
        EpicUpdateSession<Object> session = new EpicUpdateSession<>();
        assertFalse(session.awaitRestart(0, () -> false));
        Object replacement = new Object();
        session.windowOpened(replacement, 291);
        assertTrue(session.awaitRestart(0, () -> false));
        session.disconnected(replacement);
        assertEquals(EpicUpdateSession.Result.CLOSED, session.awaitReplacement(0, () -> 0L, () -> {}));
        assertFalse(session.awaitRestart(0, () -> false));
        session.cancel();
        assertFalse(session.awaitRestart(0, () -> true));
    }

    @Test public void distinguishesTimeoutCloseAndARestartBeforeTheExitCallback() throws Exception {
        EpicUpdateSession<Object> session = new EpicUpdateSession<>();
        Object original = new Object(), fast = new Object();
        session.windowOpened(original, 0);
        assertEquals(EpicUpdateSession.Result.NO_WINDOW, session.awaitReplacement(0, () -> 1L, () -> fail("Unexpected replacement")));
        session.windowOpened(fast, 0);
        session.disconnected(fast);
        assertEquals(EpicUpdateSession.Result.CLOSED, session.awaitReplacement(0, () -> 1L, () -> {}));
        assertEquals(EpicUpdateSession.Result.NO_WINDOW, session.awaitReplacement(0, () -> 1L, () -> fail("Old restart reused")));
        session.cancel();
        assertEquals(EpicUpdateSession.Result.CANCELLED, session.awaitReplacement(0, () -> 1L, () -> fail("Closed session")));
    }
}
