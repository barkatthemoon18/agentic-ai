package com.fuad.presentation.keyboard;

import com.fuad.pipeline.VoiceInputController;
import com.fuad.presentation.JavaFxRuntime;
import com.fuad.presentation.touch.DeferredTouchActionHandler;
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
    void submittingFromQueryFieldDispatchesThroughTouchActionHandler() {
        runtime.runAndWait(() -> {
            List<TouchActionRequest> submitted = new ArrayList<>();
            AresKeyboardView view = new AresKeyboardView(() -> { }, () -> { }, request -> {
                submitted.add(request);
                return true;
            });
            view.activate("action-music");
            TextField input = assertInstanceOf(TextField.class, view.lookup("#query-input"));
            input.setText("Jazz para trabajar");
            input.fireEvent(new ActionEvent(input, input));

            assertEquals(List.of(new TouchActionRequest.Query("Jazz para trabajar", TouchActionRequest.QueryContext.MEDIA)),
                    submitted);
            assertEquals("Solicitud aceptada // MUSIC", feedback(view));
        });
    }

    @Test
    void rejectedSubmissionReportsUnavailableTouchPipeline() {
        runtime.runAndWait(() -> {
            List<TouchActionRequest> submitted = new ArrayList<>();
            TouchActionHandler rejecting = request -> {
                submitted.add(request);
                return false;
            };
            AresKeyboardView view = new AresKeyboardView(null, null, rejecting);
            view.setQuery("Estado del sistema");

            view.activate("execute");

            assertEquals(1, submitted.size());
            assertEquals("Touch Pipeline // no disponible", feedback(view));
        });
    }

    @Test
    void runtimeFailureInHandlerIsContainedAndShowsErrorFeedback() {
        runtime.runAndWait(() -> {
            AtomicInteger attempts = new AtomicInteger();
            TouchActionHandler flaky = request -> {
                if (attempts.incrementAndGet() == 1) {
                    throw new IllegalStateException("touch pipeline offline");
                }
                return true;
            };
            AresKeyboardView view = new AresKeyboardView(null, null, flaky);
            view.setQuery("Abrir notas");

            assertDoesNotThrow(() -> view.activate("execute"));
            assertEquals("No se pudo enviar la solicitud", feedback(view));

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
            assertEquals("Touch Pipeline // no disponible", feedback(view));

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
            assertEquals("Touch Pipeline // no disponible", feedback(view));
        });
    }

    @Test
    void contextualShortcutsAndSuggestionsDispatchExpectedQueryRequests() {
        runtime.runAndWait(() -> {
            List<TouchActionRequest> submitted = new ArrayList<>();
            AresKeyboardView view = new AresKeyboardView(null, null, request -> {
                submitted.add(request);
                return true;
            });

            view.activate("mcp-weather");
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
            view.activate("execute");

            assertEquals(List.of(
                    new TouchActionRequest.Query("Clima en Talca", TouchActionRequest.QueryContext.QUERY),
                    new TouchActionRequest.Query("Buscar en TIDAL", TouchActionRequest.QueryContext.MEDIA),
                    new TouchActionRequest.Query("Ver integraciones MCP", TouchActionRequest.QueryContext.SYSTEM),
                    new TouchActionRequest.Query(suggestionText, TouchActionRequest.QueryContext.QUERY)
            ), submitted);
        });
    }

    @Test
    void overlayWiresDeferredTouchActionHandlerIntoKeyboardViewInProductionMode() {
        VoiceInputController voiceInput = new VoiceInputController();
        DeferredTouchActionHandler deferred = new DeferredTouchActionHandler();
        List<TouchActionRequest> submitted = new ArrayList<>();
        AtomicInteger deckFocusCalls = new AtomicInteger();

        try (AresKeyboardOverlay overlay = new AresKeyboardOverlay(runtime, voiceInput,
                deckFocusCalls::incrementAndGet, deferred)) {
            runtime.runAndWait(() -> {
                AresKeyboardView view = overlay.visual();
                assertNotNull(view);

                view.activate("action-music");
                view.setQuery("Daft Punk");

                view.activate("execute");
                assertEquals("Touch Pipeline // no disponible", feedback(view));

                deferred.bind(request -> {
                    submitted.add(request);
                    return true;
                });

                view.activate("execute");
                assertEquals("Solicitud aceptada // MUSIC", feedback(view));
                assertEquals(List.of(new TouchActionRequest.Query("Daft Punk", TouchActionRequest.QueryContext.MEDIA)),
                        submitted);

                view.activate("mcp-deck");
                assertEquals(1, deckFocusCalls.get());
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
                assertEquals("Touch Pipeline // no disponible", feedback(view));
            });
        }

        runtime.runAndWait(() -> {
            assertThrows(NullPointerException.class, () -> new AresKeyboardView(null, null, null));
            assertThrows(NullPointerException.class, () -> new AresKeyboardView(null, null, null, true));
        });
    }

    private static String feedback(AresKeyboardView view) {
        return assertInstanceOf(Text.class, view.lookup("#keyboard-feedback")).getText();
    }
}
