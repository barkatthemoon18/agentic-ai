package com.fuad.presentation.touch;

import java.util.Objects;
import java.util.concurrent.atomic.AtomicReference;

public final class DeferredTouchActionHandler implements TouchActionHandler {
    private final AtomicReference<TouchActionHandler> delegate = new AtomicReference<>(TouchActionHandler.unavailable());

    @Override
    public boolean submit(TouchActionRequest request) {
        Objects.requireNonNull(request);
        return delegate.get().submit(request);
    }

    public void bind(TouchActionHandler handler) {
        Objects.requireNonNull(handler);

        if (handler == this) {
            throw new IllegalArgumentException("Touch handler cannot bind itself");
        }
        delegate.set(handler);
    }

    public void unbind() {
        delegate.set(TouchActionHandler.unavailable());
    }
}
