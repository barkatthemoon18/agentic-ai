package com.fuad.presentation.touch;

import com.fuad.assistant.skills.os.OsCommandSafetyGuard;
import com.fuad.pipeline.OsAction;
import com.fuad.presentation.tools.ToolsActionHandler;
import com.fuad.presentation.tools.ToolsActionRequest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class TouchActionDispatcherTest {
    private final ToolsActionHandler tools = mock(ToolsActionHandler.class);
    private final TouchActionDispatcher dispatcher = new TouchActionDispatcher(tools, new OsCommandSafetyGuard());

    @ParameterizedTest
    @CsvSource({
            "IntelliJ IDEA, IntelliJ IDEA",
            "Abre Firefox, Firefox",
            "'  aBRir   IntelliJ  IDEA  ', 'IntelliJ  IDEA'",
            "Spotify, Spotify",
            "TIDAL, TIDAL",
            "Abre Notepad++, Notepad++",
            "Abrir .NET, .NET",
            "Visual Studio 2022, Visual Studio 2022",
            "7-Zip, 7-Zip",
            "Outlook (classic), Outlook (classic)",
            "Abrelatas, Abrelatas"
    })
    void delegatesAnOpenApplicationRequestPreservingTheName(String text, String target) {
        var expected = new ToolsActionRequest(OsAction.OPEN_APPLICATION, target);
        when(tools.submit(expected)).thenReturn(true);

        assertTrue(dispatcher.submit(systemQuery(text)));

        verify(tools).submit(expected);
        verifyNoMoreInteractions(tools);
    }

    @Test
    void propagatesRejectedAdmissionFromTools() {
        var expected = new ToolsActionRequest(OsAction.OPEN_APPLICATION, "Firefox");
        when(tools.submit(expected)).thenReturn(false);

        assertFalse(dispatcher.submit(systemQuery("Firefox")));

        verify(tools).submit(expected);
        verifyNoMoreInteractions(tools);
    }

    @Test
    void propagatesUnexpectedFailureToTheCaller() {
        var failure = new IllegalArgumentException("Delegated service failed");
        when(tools.submit(any())).thenThrow(failure);

        assertSame(failure, assertThrows(IllegalArgumentException.class,
                () -> dispatcher.submit(systemQuery("Firefox"))));
    }

    @ParameterizedTest
    @EnumSource(value = TouchActionRequest.QueryContext.class, names = "SYSTEM", mode = EnumSource.Mode.EXCLUDE)
    void rejectsOtherContexts(TouchActionRequest.QueryContext context) {
        assertFalse(dispatcher.submit(new TouchActionRequest.Query("Firefox", context)));
        verifyNoInteractions(tools);
    }

    @ParameterizedTest
    @MethodSource("unsupportedRequests")
    void rejectsUnsupportedVariants(TouchActionRequest request) {
        assertFalse(dispatcher.submit(request));
        verifyNoInteractions(tools);
    }

    private static Stream<TouchActionRequest> unsupportedRequests() {
        return Stream.of(new TouchActionRequest.QuickAction(TouchActionRequest.QuickActionType.OPEN_APPLICATION),
                new TouchActionRequest.Shortcut(TouchActionRequest.ShortcutType.MCP_CATALOG),
                new TouchActionRequest.ModelControl("model", TouchActionRequest.ModelOperation.LOAD));
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "Abre", "Abrir   ", "...", "Abre Abrir Firefox", "Firefox\nSpotify",
            "Cierra Firefox", "Cerrar procesos", "Enfoca IntelliJ IDEA", "Modifica la configuración",
            "Estado del sistema", "Ver integraciones MCP", "Abre Get-Process", "Abre script de prueba",
            "Abre Firefox y cierra Spotify", "Abre Firefox; Spotify", "Firefox | Spotify",
            "Mañana abre Firefox", "Voy a abrir Firefox", "Firefox está cerrado",
            "powershell -Command Get-Process", "cmd /c dir", "taskkill.exe", "prueba.ps1", "prueba.cmd",
            "Abre C:\\Apps\\Firefox.exe", "https://example.invalid"
    })
    void rejectsInvalidTargetsAndNonOpenInstructionsWithoutDelegating(String text) {
        assertFalse(dispatcher.submit(systemQuery(text)));
        verifyNoInteractions(tools);
    }

    private static TouchActionRequest.Query systemQuery(String text) {
        return new TouchActionRequest.Query(text, TouchActionRequest.QueryContext.SYSTEM);
    }
}
