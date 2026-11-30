package com.winlator.games;

import org.junit.Test;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import static org.junit.Assert.*;

public class EpicUpdateSessionTest {
    @Test public void keepsDisplayUntilTheReplacementDisconnects() throws Exception {
        EpicUpdateSession<Object> session = new EpicUpdateSession<>();
        Object original = new Object(), replacement = new Object();
        assertTrue(session.windowOpened(original, 168));
        assertFalse(session.windowOpened(original, 168));
        assertFalse(session.windowOpened(new Object(), 168));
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
