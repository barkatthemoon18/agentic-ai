package com.fuad.presentation.touch;

import java.util.Objects;
import java.util.concurrent.locks.Condition;
import java.util.concurrent.locks.ReentrantLock;

public final class DeferredTouchActionHandler implements TouchActionHandler, AutoCloseable {
    private final ReentrantLock lifecycleLock = new ReentrantLock();
    private final Condition admissionsFinished = lifecycleLock.newCondition();
    private TouchActionHandler delegate;
    private int activeAdmissions;
    private boolean closed;

    @Override
    public boolean submit(TouchActionRequest request) {
        Objects.requireNonNull(request);
        TouchActionHandler handler;
        lifecycleLock.lock();
        try {
            handler = delegate;
            if (handler == null) {
                return false;
            }
            activeAdmissions++;
        }
        finally {
            lifecycleLock.unlock();
        }

        try {
            return handler.submit(request);
        }
        finally {
            lifecycleLock.lock();
            try {
                activeAdmissions--;
                if (activeAdmissions == 0) {
                    admissionsFinished.signalAll();
                }
            }
            finally {
                lifecycleLock.unlock();
            }
        }
    }

    public void bind(TouchActionHandler handler) {
        Objects.requireNonNull(handler);

        if (handler == this) {
            throw new IllegalArgumentException("Touch handler cannot bind itself");
        }
        lifecycleLock.lock();
        try {
            if (closed) {
                throw new IllegalStateException("Touch handler is closed");
            }
            delegate = handler;
        }
        finally {
            lifecycleLock.unlock();
        }
    }

    public void unbind() {
        lifecycleLock.lock();
        try {
            delegate = null;
        }
        finally {
            lifecycleLock.unlock();
        }
    }

    @Override
    public void close() {
        lifecycleLock.lock();
        try {
            closed = true;
            delegate = null;
            // Let callers finish admission before cleanup closes the underlying services.
            while (activeAdmissions > 0) {
                admissionsFinished.awaitUninterruptibly();
            }
        }
        finally {
            lifecycleLock.unlock();
        }
    }
}
