package com.fuad.presentation.touch;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

class DeferredTouchActionHandlerTest {

    private DeferredTouchActionHandler deferredHandler;

    @BeforeEach
    void setUp() {
        deferredHandler = new DeferredTouchActionHandler();
    }

    @Test
    @DisplayName("Initial state should reject requests via unavailable handler")
    void initialStateRejectsRequests() {
        TouchActionRequest request = new TouchActionRequest.Shortcut(TouchActionRequest.ShortcutType.WEATHER);
        assertFalse(deferredHandler.submit(request));
    }

    @Test
    @DisplayName("submit should throw NullPointerException when request is null")
    void submitNullThrowsNullPointerException() {
        assertThrows(NullPointerException.class, () -> deferredHandler.submit(null));
    }

    @Test
    @DisplayName("bind should throw NullPointerException when handler is null")
    void bindNullThrowsNullPointerException() {
        assertThrows(NullPointerException.class, () -> deferredHandler.bind(null));
    }

    @Test
    @DisplayName("bind should throw IllegalArgumentException when attempting to bind itself")
    void bindSelfThrowsIllegalArgumentException() {
        IllegalArgumentException ex = assertThrows(IllegalArgumentException.class, () ->
                deferredHandler.bind(deferredHandler));
        assertEquals("Touch handler cannot bind itself", ex.getMessage());
    }

    @Test
    @DisplayName("bind should delegate submissions to the bound handler")
    void bindDelegatesToBoundHandler() {
        List<TouchActionRequest> received = new ArrayList<>();
        TouchActionHandler delegate = req -> {
            received.add(req);
            return true;
        };

        deferredHandler.bind(delegate);

        TouchActionRequest request = new TouchActionRequest.Query("hello", TouchActionRequest.QueryContext.QUERY);
        boolean result = deferredHandler.submit(request);

        assertTrue(result);
        assertEquals(1, received.size());
        assertSame(request, received.get(0));
    }

    @Test
    @DisplayName("bind should allow rebinding to a different handler")
    void rebindingChangesDelegate() {
        TouchActionHandler rejectingHandler = req -> false;
        TouchActionHandler acceptingHandler = req -> true;

        deferredHandler.bind(rejectingHandler);
        TouchActionRequest request = new TouchActionRequest.QuickAction(TouchActionRequest.QuickActionType.OPEN_FILE);
        assertFalse(deferredHandler.submit(request));

        deferredHandler.bind(acceptingHandler);
        assertTrue(deferredHandler.submit(request));
    }

    @Test
    @DisplayName("unbind should revert to unavailable handler")
    void unbindRevertsToUnavailable() {
        TouchActionHandler delegate = req -> true;
        deferredHandler.bind(delegate);

        TouchActionRequest request = new TouchActionRequest.ModelControl("model", TouchActionRequest.ModelOperation.LOAD);
        assertTrue(deferredHandler.submit(request));

        deferredHandler.unbind();
        assertFalse(deferredHandler.submit(request));

        deferredHandler.bind(delegate);
        assertTrue(deferredHandler.submit(request));
    }

    @Test
    @DisplayName("unbind is safe to call multiple times or when not bound")
    void unbindIsIdempotent() {
        assertDoesNotThrow(() -> {
            deferredHandler.unbind();
            deferredHandler.unbind();
        });

        TouchActionRequest request = new TouchActionRequest.Shortcut(TouchActionRequest.ShortcutType.DJ_TIDAL);
        assertFalse(deferredHandler.submit(request));
    }

    @Test
    @DisplayName("submit should still validate null request even after binding a handler")
    void submitNullThrowsEvenWhenBound() {
        deferredHandler.bind(req -> true);
        assertThrows(NullPointerException.class, () -> deferredHandler.submit(null));
    }

    @Test
    void closeIsTerminalAndIdempotent() {
        deferredHandler.bind(request -> true);
        deferredHandler.close();
        deferredHandler.close();
        deferredHandler.unbind();

        var request = new TouchActionRequest.Query("Firefox", TouchActionRequest.QueryContext.SYSTEM);
        assertFalse(deferredHandler.submit(request));
        assertThrows(IllegalStateException.class, () -> deferredHandler.bind(ignored -> true));
    }

    @Test
    void closeRejectsNewAdmissionsAndDrainsAnAdmissionAlreadyInProgress() throws Exception {
        var request = new TouchActionRequest.Query("Firefox", TouchActionRequest.QueryContext.SYSTEM);
        CountDownLatch admitting = new CountDownLatch(1);
        CountDownLatch finishAdmission = new CountDownLatch(1);
        IllegalStateException delegateFailure = new IllegalStateException("admission failed");
        deferredHandler.bind(ignored -> {
            admitting.countDown();
            try {
                assertTrue(finishAdmission.await(5, TimeUnit.SECONDS));
            }
            catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new AssertionError(e);
            }
            throw delegateFailure;
        });

        var inFlight = new FutureTask<>(() -> deferredHandler.submit(request));
        Thread.ofVirtual().start(inFlight);
        Thread closing = Thread.ofVirtual().unstarted(deferredHandler::close);
        try {
            assertTrue(admitting.await(3, TimeUnit.SECONDS));
            closing.start();
            assertTimeoutPreemptively(Duration.ofSeconds(3), () -> {
                while (closing.getState() != Thread.State.WAITING) {
                    assertTrue(closing.isAlive(), "Close must wait for the reserved admission");
                    Thread.sleep(1);
                }
            });
            assertTimeoutPreemptively(Duration.ofSeconds(3), () -> {
                assertFalse(deferredHandler.submit(request));
                assertThrows(IllegalStateException.class, () -> deferredHandler.bind(ignored -> true));
            });
        }
        finally {
            finishAdmission.countDown();
            closing.join(3000);
        }
        assertFalse(closing.isAlive());
        assertSame(delegateFailure, assertThrows(ExecutionException.class,
                () -> inFlight.get(3, TimeUnit.SECONDS)).getCause());
        assertFalse(deferredHandler.submit(request));
    }

    @Test
    @DisplayName("concurrent submissions, binding and unbinding should be thread safe")
    void concurrentExecutionSafety() throws InterruptedException {
        int threadCount = 8;
        int operationsPerThread = 1000;
        ExecutorService executor = Executors.newFixedThreadPool(threadCount);
        CountDownLatch startLatch = new CountDownLatch(1);
        CountDownLatch doneLatch = new CountDownLatch(threadCount);
        AtomicInteger successCount = new AtomicInteger();

        TouchActionRequest request = new TouchActionRequest.Shortcut(TouchActionRequest.ShortcutType.MCP_CATALOG);
        TouchActionHandler acceptingHandler = req -> true;

        for (int i = 0; i < threadCount; i++) {
            final int threadId = i;
            executor.submit(() -> {
                try {
                    startLatch.await();
                    for (int j = 0; j < operationsPerThread; j++) {
                        if (threadId == 0) {
                            deferredHandler.bind(acceptingHandler);
                        } else if (threadId == 1) {
                            deferredHandler.unbind();
                        } else {
                            if (deferredHandler.submit(request)) {
                                successCount.incrementAndGet();
                            }
                        }
                    }
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                } finally {
                    doneLatch.countDown();
                }
            });
        }

        startLatch.countDown();
        boolean completed = doneLatch.await(5, TimeUnit.SECONDS);
        executor.shutdown();

        assertTrue(completed, "Concurrent operations should complete without deadlocks");
    }
}
