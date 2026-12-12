package com.fuad.presentation.touch;

@FunctionalInterface
public interface TouchActionHandler {
    /** Returns whether the request was admitted for execution. */
    boolean submit(TouchActionRequest request);

    static TouchActionHandler unavailable() {
        return request -> false;
    }
}
