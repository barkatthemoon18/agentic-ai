package com.fuad.presentation.touch;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class TouchActionHandlerTest {

    @Test
    @DisplayName("unavailable() should return a non-null instance that rejects any request")
    void unavailableHandlerShouldAlwaysReturnFalse() {
        TouchActionHandler unavailable = TouchActionHandler.unavailable();
        assertNotNull(unavailable);

        TouchActionRequest request = new TouchActionRequest.Shortcut(TouchActionRequest.ShortcutType.WEATHER);
        boolean handled = unavailable.submit(request);

        assertFalse(handled);
    }

    @Test
    @DisplayName("unavailable() should return false even when request is null")
    void unavailableHandlerShouldReturnFalseForNull() {
        TouchActionHandler unavailable = TouchActionHandler.unavailable();
        assertFalse(unavailable.submit(null));
    }

    @Test
    @DisplayName("TouchActionHandler can be implemented as a functional interface")
    void functionalInterfaceImplementation() {
        TouchActionHandler handler = req -> req instanceof TouchActionRequest.Query;

        TouchActionRequest query = new TouchActionRequest.Query("search", TouchActionRequest.QueryContext.QUERY);
        TouchActionRequest shortcut = new TouchActionRequest.Shortcut(TouchActionRequest.ShortcutType.DJ_TIDAL);

        assertTrue(handler.submit(query));
        assertFalse(handler.submit(shortcut));
    }
}
