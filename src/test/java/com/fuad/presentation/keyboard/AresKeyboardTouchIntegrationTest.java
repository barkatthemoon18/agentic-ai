package com.fuad.presentation.keyboard;

import com.fuad.assistant.skills.os.OsCommandSafetyGuard;
import com.fuad.pipeline.OsAction;
import com.fuad.pipeline.VoiceInputController;
import com.fuad.presentation.JavaFxRuntime;
import com.fuad.presentation.tools.ToolsActionRequest;
import com.fuad.presentation.touch.DeferredTouchActionHandler;
import com.fuad.presentation.touch.TouchActionDispatcher;
import com.fuad.presentation.touch.TouchActionHandler;
import com.fuad.presentation.touch.TouchActionRequest;
import javafx.event.ActionEvent;
import javafx.scene.AccessibleAction;
import javafx.scene.control.TextField;
import javafx.scene.text.Text;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Integration tests covering the touch action pipeline wiring across
 * {@link AresKeyboardView}, {@link AresKeyboardOverlay}, and {@link DeferredTouchActionHandler}.
 * Complements {@link AresKeyboardViewTest} without replacing it.
 */
class AresKeyboardTouchIntegrationTest {
    private static JavaFxRuntime runtime;

    @BeforeAll
    static void initToolkit() {
        runtime = new JavaFxRuntime();
    }

    @ParameterizedTest
    @CsvSource({
            "action-web, QUERY, WEB",
            "action-music, MEDIA, MUSIC",
            "action-file, FILES, FILE",
            "action-apps, SYSTEM, APPS"
    })
    void executingQueryDispatchesStrippedTextAndMappedContext(String actionControl,
                                                             TouchActionRequest.QueryContext expectedContext,
                                                             String expectedTarget) {
        runtime.runAndWait(() -> {
            List<TouchActionRequest> submitted = new ArrayList<>();
            TouchActionHandler handler = request -> {
                submitted.add(request);
                return true;
            };
            AresKeyboardView view = new AresKeyboardView(() -> { }, () -> { }, handler);
            view.activate(actionControl);
            view.setQuery("   Abrir proyecto ARES   ");

            view.activate("execute");

            assertEquals(1, submitted.size());
            assertEquals(new TouchActionRequest.Query("Abrir proyecto ARES", expectedContext), submitted.getFirst());
            assertEquals("Solicitud aceptada // " + expectedTarget, feedback(view));
        });
    }

    @Test
    void enterAndExecuteSendTheSameApplicationQuery() {
        runtime.runAndWait(() -> {
            List<TouchActionRequest> submitted = new ArrayList<>();
            AresKeyboardView view = new AresKeyboardView(() -> { }, () -> { }, request -> {
                submitted.add(request);
                return true;
            });
            view.activate("action-apps");
            TextField input = input(view);
            input.setText("  IntelliJ IDEA  ");
            view.activate("execute");
            input.fireEvent(new ActionEvent(input, input));

            var expected = new TouchActionRequest.Query("IntelliJ IDEA", TouchActionRequest.QueryContext.SYSTEM);
            assertEquals(List.of(expected, expected), submitted);
            assertEquals("Solicitud aceptada // APPS", feedback(view));
        });
    }

    @Test
    void rejectedSubmissionPreservesTheDraft() {
        runtime.runAndWait(() -> {
            List<TouchActionRequest> submitted = new ArrayList<>();
            TouchActionHandler rejecting = request -> {
                submitted.add(request);
                return false;
            };
            AresKeyboardView view = new AresKeyboardView(null, null, rejecting);
            view.activate("action-apps");
            String draft = "  Firefox  ";
            view.setQuery(draft);

            view.activate("execute");

            assertEquals(1, submitted.size());
            assertEquals("Solicitud no aceptada", feedback(view));
            assertEquals(draft, input(view).getText());
            assertEquals(draft, view.getQuery());
        });
    }

    @Test
    void runtimeFailureInHandlerIsContainedAndShowsErrorFeedback() {
        runtime.runAndWait(() -> {
            AtomicInteger attempts = new AtomicInteger();
            TouchActionHandler flaky = request -> {
                if (attempts.incrementAndGet() == 1) {
                    throw new IllegalArgumentException("touch pipeline offline");
                }
                return true;
            };
            AresKeyboardView view = new AresKeyboardView(null, null, flaky);
            view.setQuery("Abrir notas");

            assertDoesNotThrow(() -> view.activate("execute"));
            assertEquals("No se pudo enviar la solicitud", feedback(view));
            assertEquals("Abrir notas", input(view).getText());

            view.activate("execute");
            assertEquals("Solicitud aceptada // WEB", feedback(view));
            assertEquals(2, attempts.get());
        });
    }

    @Test
    void blankQueryDoesNotDispatchToTouchActionHandler() {
        runtime.runAndWait(() -> {
            List<TouchActionRequest> submitted = new ArrayList<>();
            AresKeyboardView view = new AresKeyboardView(null, null, request -> {
                submitted.add(request);
                return true;
            });

            view.setQuery("");
            view.activate("execute");
            assertTrue(feedback(view).contains("Escribe"));

            view.setQuery("   \t\n  ");
            view.activate("execute");
            assertTrue(feedback(view).contains("Escribe"));

            assertTrue(submitted.isEmpty());
        });
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void overlongQueryIsRejectedBeforeCallingTheHandler(boolean enter) {
        runtime.runAndWait(() -> {
            List<TouchActionRequest> submitted = new ArrayList<>();
            AresKeyboardView view = new AresKeyboardView(null, null, request -> {
                submitted.add(request);
                return true;
            });
            view.activate("action-apps");
            String withinLimit = "x".repeat(8192);
            String overLimit = withinLimit + "y";
            view.setQuery(overLimit);
            TextField input = input(view);

            assertDoesNotThrow(() -> {
                if (enter) input.fireEvent(new ActionEvent(input, input));
                else view.activate("execute");
            });
            assertEquals("La consulta es demasiado larga", feedback(view));
            assertEquals(overLimit, input.getText());
            assertEquals(overLimit, view.getQuery());
            assertTrue(submitted.isEmpty());

            view.setQuery(withinLimit);
            view.activate("execute");
            assertEquals(List.of(new TouchActionRequest.Query(withinLimit, TouchActionRequest.QueryContext.SYSTEM)),
                    submitted);
        });
    }

    @Test
    void previewModeKeepsDemoFeedbackWithoutInvokingHandler() {
        runtime.runAndWait(() -> {
            List<TouchActionRequest> submitted = new ArrayList<>();
            AresKeyboardView view = new AresKeyboardView(null, null, request -> {
                submitted.add(request);
                return true;
            }, true);
            view.activate("action-file");
            view.setQuery("  README.md  ");

            view.activate("execute");

            assertTrue(submitted.isEmpty());
            assertEquals("DEMO // FILE · README.md", feedback(view));
        });
    }

    @Test
    void deferredTouchActionHandlerLifecycleTransitionsBetweenUnavailableBoundReboundAndUnbound() {
        runtime.runAndWait(() -> {
            DeferredTouchActionHandler deferred = new DeferredTouchActionHandler();
            AresKeyboardView view = new AresKeyboardView(null, null, deferred);
            view.activate("action-apps");
            view.setQuery("Abrir terminal");

            // Unbound initially
            view.activate("execute");
            assertEquals("Solicitud no aceptada", feedback(view));

            // Bound to first handler
            List<TouchActionRequest> firstReceived = new ArrayList<>();
            deferred.bind(request -> {
                firstReceived.add(request);
                return true;
            });
            view.activate("execute");
            assertEquals(List.of(new TouchActionRequest.Query("Abrir terminal", TouchActionRequest.QueryContext.SYSTEM)),
                    firstReceived);
            assertEquals("Solicitud aceptada // APPS", feedback(view));

            // Rebound to second handler
            List<TouchActionRequest> secondReceived = new ArrayList<>();
            deferred.bind(request -> {
                secondReceived.add(request);
                return true;
            });
            view.activate("action-file");
            view.setQuery("pom.xml");
            view.activate("execute");
            assertEquals(1, firstReceived.size());
            assertEquals(List.of(new TouchActionRequest.Query("pom.xml", TouchActionRequest.QueryContext.FILES)),
                    secondReceived);
            assertEquals("Solicitud aceptada // FILE", feedback(view));

            // Unbound again
            deferred.unbind();
            view.activate("execute");
            assertEquals(1, secondReceived.size());
            assertEquals("Solicitud no aceptada", feedback(view));
        });
    }

    @Test
    void contextualShortcutsAndSuggestionsOnlySubmitOnConfirmation() {
        runtime.runAndWait(() -> {
            List<TouchActionRequest> submitted = new ArrayList<>();
            AresKeyboardView view = new AresKeyboardView(null, null, request -> {
                submitted.add(request);
                return true;
            });

            view.activate("nav-left");
            view.activate("nav-right");
            view.activate("mcp-weather");
            assertTrue(submitted.isEmpty());
            view.activate("execute");

            view.setQuery("");
            view.activate("mcp-dj");
            view.activate("execute");

            view.setQuery("");
            view.activate("mcp-stub");
            view.activate("execute");

            view.setQuery("");
            view.activate("action-web");
            view.lookup("#suggestion-0").executeAccessibleAction(AccessibleAction.FIRE);
            String suggestionText = view.getQuery().strip();
            assertEquals(3, submitted.size());
            view.activate("execute");

            assertEquals(List.of(
                    new TouchActionRequest.Query("Clima en Talca", TouchActionRequest.QueryContext.QUERY),
                    new TouchActionRequest.Query("Buscar en TIDAL", TouchActionRequest.QueryContext.MEDIA),
                    new TouchActionRequest.Shortcut(TouchActionRequest.ShortcutType.MCP_CATALOG),
                    new TouchActionRequest.Query(suggestionText, TouchActionRequest.QueryContext.QUERY)
            ), submitted);
        });
    }

    @Test
    void mcpIntentSurvivesDeckUnmuteAndFocusWithAnApplicationDraft() {
        runtime.runAndWait(() -> {
            List<TouchActionRequest> submitted = new ArrayList<>();
            List<ToolsActionRequest> delegated = new ArrayList<>();
            TouchActionDispatcher dispatcher = new TouchActionDispatcher(delegated::add, new OsCommandSafetyGuard());
            AtomicInteger deckCalls = new AtomicInteger();
            AtomicInteger unmuteCalls = new AtomicInteger();
            AresKeyboardView view = new AresKeyboardView(unmuteCalls::incrementAndGet, deckCalls::incrementAndGet,
                    request -> {
                        submitted.add(request);
                        return dispatcher.submit(request);
                    });
            view.setQuery("Firefox");
            var mcp = new TouchActionRequest.Shortcut(TouchActionRequest.ShortcutType.MCP_CATALOG);
            view.activate("mcp-stub");
            view.activate("mcp-deck");
            assertEquals(1, deckCalls.get());
            assertTrue(submitted.isEmpty());
            view.activate("execute");
            assertEquals(List.of(mcp), submitted);

            view.activate("mcp-unmute");
            view.setVoiceMuted(true);
            view.activate("nav-up");
            view.activate("nav-down");
            view.activate("nav-focus");
            view.setMode("SYSTEM");
            TextField input = input(view);
            input.setText("Spotify");
            assertEquals(1, unmuteCalls.get());
            assertEquals(List.of(mcp), submitted);
            input.fireEvent(new ActionEvent(input, input));
            assertEquals(List.of(mcp, mcp), submitted);
            assertTrue(delegated.isEmpty());
            assertEquals("Spotify", input.getText());
            assertEquals("Solicitud no aceptada", feedback(view));

            view.activate("action-apps");
            assertEquals(2, submitted.size());
            view.activate("execute");
            assertEquals(new TouchActionRequest.Query("Spotify", TouchActionRequest.QueryContext.SYSTEM),
                    submitted.getLast());
            assertEquals(List.of(new ToolsActionRequest(OsAction.OPEN_APPLICATION, "Spotify")), delegated);
        });
    }

    @ParameterizedTest
    @CsvSource({
            "true, 0, Abrir navegador, SYSTEM",
            "true, 1, Abrir terminal, SYSTEM",
            "true, 2, Configuración, QUERY",
            "true, 3, Estado del sistema, QUERY",
            "false, 3, Ejecutar comando, QUERY"
    })
    void onlyApplicationSuggestionsPrepareTheSystemIntent(boolean fromMcp, int index, String suggestion,
                                                           TouchActionRequest.QueryContext expectedContext) {
        runtime.runAndWait(() -> {
            List<TouchActionRequest> submitted = new ArrayList<>();
            AresKeyboardView view = new AresKeyboardView(null, null, submitted::add);
            if (fromMcp) view.activate("mcp-stub");
            view.activate("suggestion-" + index);
            assertTrue(submitted.isEmpty());
            assertEquals(suggestion, view.getQuery());
            view.setQuery("Firefox");

            view.activate("execute");

            assertEquals(List.of(new TouchActionRequest.Query("Firefox", expectedContext)), submitted);
        });
    }

    @Test
    void overlayWiresDeferredTouchActionHandlerIntoKeyboardViewInProductionMode() {
        VoiceInputController voiceInput = new VoiceInputController();
        voiceInput.setMuted(true);
        DeferredTouchActionHandler deferred = new DeferredTouchActionHandler();
        List<ToolsActionRequest> delegated = new ArrayList<>();
        AtomicInteger deckFocusCalls = new AtomicInteger();

        try (AresKeyboardOverlay overlay = new AresKeyboardOverlay(runtime, voiceInput,
                deckFocusCalls::incrementAndGet, deferred)) {
            runtime.runAndWait(() -> {
                AresKeyboardView view = overlay.visual();
                assertNotNull(view);

                view.activate("action-apps");
                view.setQuery("Abre Firefox");

                view.activate("execute");
                assertEquals("Solicitud no aceptada", feedback(view));

                deferred.bind(new TouchActionDispatcher(delegated::add, new OsCommandSafetyGuard()));

                view.activate("execute");
                assertEquals("Solicitud aceptada // APPS", feedback(view));
                assertEquals(List.of(new ToolsActionRequest(OsAction.OPEN_APPLICATION, "Firefox")), delegated);

                view.activate("mcp-deck");
                assertEquals(1, deckFocusCalls.get());
                view.activate("mcp-unmute");
                assertFalse(voiceInput.isMuted());
            });
        }
    }

    @Test
    void constructorsRejectNullTouchActionHandlerAndAllowOptionalCallbacks() {
        VoiceInputController voiceInput = new VoiceInputController();
        assertThrows(NullPointerException.class, () -> new AresKeyboardOverlay(runtime, voiceInput, null, null));

        try (AresKeyboardOverlay overlay = new AresKeyboardOverlay(runtime, voiceInput)) {
            runtime.runAndWait(() -> {
                AresKeyboardView view = overlay.visual();
                assertNotNull(view);
                view.setQuery("Consulta sin handler");
                view.activate("execute");
                assertEquals("Solicitud no aceptada", feedback(view));
            });
        }

        runtime.runAndWait(() -> {
            assertThrows(NullPointerException.class, () -> new AresKeyboardView(null, null, null));
            assertThrows(NullPointerException.class, () -> new AresKeyboardView(null, null, null, true));
        });
    }

    private static TextField input(AresKeyboardView view) {
        return assertInstanceOf(TextField.class, view.lookup("#query-input"));
    }

    private static String feedback(AresKeyboardView view) {
        return assertInstanceOf(Text.class, view.lookup("#keyboard-feedback")).getText();
    }
}
