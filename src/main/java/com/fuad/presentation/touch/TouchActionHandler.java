package com.fuad.presentation.touch;

@FunctionalInterface
public interface TouchActionHandler {
    boolean submit(TouchActionRequest request);
    static TouchActionHandler unavailable() {
        return request -> false;
    }
}