package com.fuad.bootstrap;

import com.fuad.activation.ActivationDetector;
import com.fuad.activation.utterance.UtteranceClassifier;
import com.fuad.assistant.AssistantResult;
import com.fuad.assistant.session.ConversationSession;
import com.fuad.assistant.skills.SkillRoute;
import com.fuad.assistant.skills.SkillRouter;
import com.fuad.assistant.skills.os.ApplicationActionResult;
import com.fuad.assistant.skills.os.ApplicationController;
import com.fuad.assistant.skills.os.ApplicationDefinition;
import com.fuad.assistant.skills.os.ApplicationProcessIdentity;
import com.fuad.assistant.skills.os.ApplicationRegistry;
import com.fuad.assistant.skills.os.OsCommandParser;
import com.fuad.assistant.skills.os.OsCommandSafetyGuard;
import com.fuad.assistant.skills.os.OsCommandSkill;
import com.fuad.audio.AssistantAudioController;
import com.fuad.audio.AudioPlaybackService;
import com.fuad.enums.Capability;
import com.fuad.interaction.ChoiceOption;
import com.fuad.interaction.ChoiceRequest;
import com.fuad.interaction.InputModality;
import com.fuad.interaction.InteractionPresenter;
import com.fuad.interaction.InteractionResult;
import com.fuad.interaction.InteractionService;
import com.fuad.interaction.InteractionVoiceRouter;
import com.fuad.pipeline.AssistantPipeline;
import com.fuad.pipeline.AudioPipeline;
import com.fuad.presentation.AssistantOutputCoordinator;
import com.fuad.presentation.ConsoleVisualOutput;
import com.fuad.presentation.JavaFxRuntime;
import com.fuad.presentation.JavaFxVisualOutput;
import com.fuad.presentation.core.JavaFxCoreVisual;
import com.fuad.presentation.interaction.UnavailableInteractionPresenter;
import com.fuad.presentation.tools.DeferredMoreToolsHandler;
import com.fuad.presentation.tools.DeferredToolsActionHandler;
import com.fuad.presentation.tools.MoreToolsBrowser;
import com.fuad.presentation.touch.DeferredTouchActionHandler;
import com.fuad.presentation.touch.TouchActionRequest;
import com.fuad.speech.SpeechProcessingService;
import com.fuad.speech.validation.SpeechSegmentValidator;
import com.fuad.stt.SttEngine;
import com.fuad.tts.TtsEngine;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class PresentationBootstrapTest {
    private final PresentationBootstrap bootstrap = spy(new PresentationBootstrap());
    private final JavaFxRuntime runtime = mock(JavaFxRuntime.class);
    private final JavaFxVisualOutput visual = mock(JavaFxVisualOutput.class);
    private final JavaFxCoreVisual core = mock(JavaFxCoreVisual.class);
    private final InteractionPresenter interaction = mock(InteractionPresenter.class);
    private final PresentationBootstrap.Inputs inputs = mock(PresentationBootstrap.Inputs.class);
    private final PresentationBootstrap.DisplayBindings displays = mock(PresentationBootstrap.DisplayBindings.class);

    private void successfulFactories() {
        doReturn(runtime).when(bootstrap).createRuntime();
        doReturn(displays).when(bootstrap).createDisplays();
        doReturn(visual).when(bootstrap).createVisual(any(), same(runtime), same(displays));
        doReturn(interaction).when(bootstrap).createInteraction(runtime, displays);
        doReturn(core).when(bootstrap).createCore(inputs, runtime, displays);
    }

    @Test
    void successfulJavaFxCompositionShouldShareCoreListenersAndRegisterOwnership() {
        successfulFactories();
        try (ResourceCleanup cleanup = new ResourceCleanup()) {
            var result = bootstrap.create(inputs, cleanup);
            assertSame(visual, result.visualOutput());
            assertSame(interaction, result.interactionPresenter());
            assertSame(core, result.coreVisual());
            assertSame(core, result.executionLifecycleListener());
            assertSame(core, result.interactionLifecycleListener());
            assertSame(runtime, result.javaFxRuntime());
            verifyNoInteractions(core, visual, runtime);
        }
        var order = inOrder(core, visual, runtime);
        order.verify(core).close();
        order.verify(visual).close();
        order.verify(runtime).close();
    }

    @ParameterizedTest
    @ValueSource(ints = {0, 1, 2, 3, 4})
    void javaFxFailureShouldReleaseAcquiredResourcesAndFallBackToConsole(int stage) {
        successfulFactories();
        RuntimeException failure = new IllegalStateException("JavaFX unavailable");
        switch (stage) {
            case 0 -> doThrow(failure).when(bootstrap).createRuntime();
            case 1 -> doThrow(failure).when(bootstrap).createDisplays();
            case 2 -> doThrow(failure).when(bootstrap).createVisual(any(), same(runtime), same(displays));
            case 3 -> doThrow(failure).when(bootstrap).createInteraction(runtime, displays);
            case 4 -> doThrow(failure).when(bootstrap).createCore(inputs, runtime, displays);
        }
        try (ResourceCleanup cleanup = new ResourceCleanup()) {
            var result = bootstrap.create(inputs, cleanup);
            assertInstanceOf(ConsoleVisualOutput.class, result.visualOutput());
            assertInstanceOf(UnavailableInteractionPresenter.class, result.interactionPresenter());
            assertNull(result.coreVisual());
            assertNull(result.javaFxRuntime());
            assertNotNull(result.executionLifecycleListener());
            assertNotNull(result.interactionLifecycleListener());
        }
        verify(runtime, times(stage > 0 ? 1 : 0)).close();
        verify(visual, times(stage > 2 ? 1 : 0)).close();
        verify(core, never()).close();
        if (stage > 2) {
            var order = inOrder(visual, runtime);
            order.verify(visual).close();
            order.verify(runtime).close();
        }
    }

    @Test
    void javaFxLinkageErrorShouldKeepExistingExceptionBoundary() {
        doThrow(new UnsatisfiedLinkError("native error")).when(bootstrap).createRuntime();
        assertThrows(UnsatisfiedLinkError.class, () -> bootstrap.createPresentation(inputs));
    }

    @Test
    void shutdownDuringConstructionShouldReleaseEntirePresentationBundle() {
        successfulFactories();
        ResourceCleanup cleanup = new ResourceCleanup();
        cleanup.close();
        assertThrows(IllegalStateException.class, () -> bootstrap.create(inputs, cleanup));
        verify(core).close();
        verify(visual).close();
        verify(runtime).close();
    }

    @Test
    void touchBindingUsesDirectOsTurnsAndWaitsForTheApplicationChoice() throws Exception {
        var tools = new PresentationBootstrap.ToolsComponents(null, new DeferredToolsActionHandler(),
                new DeferredMoreToolsHandler(), null);
        var toolInteraction = new PresentationBootstrap.InteractionComponents(null, null, mock(MoreToolsBrowser.class));
        var touch = new DeferredTouchActionHandler();
        var guard = new OsCommandSafetyGuard();
        var parser = mock(OsCommandParser.class);
        var controller = mock(ApplicationController.class);
        Thread submittingThread = Thread.currentThread();
        when(controller.openDetailed(any())).thenAnswer(invocation -> {
            assertNotSame(submittingThread, Thread.currentThread());
            return ApplicationActionResult.success();
        });
        var code = new ApplicationDefinition("code", "Visual Studio Code", Set.of("editor", "studio"),
                List.of("code"), ApplicationProcessIdentity.empty());
        var idea = new ApplicationDefinition("idea", "IntelliJ IDEA", Set.of("studio"),
                List.of("idea"), ApplicationProcessIdentity.empty());
        var registry = new ApplicationRegistry(Map.of(code.id(), code, idea.id(), idea));
        var os = new OsCommandSkill(parser, registry, controller, guard);
        var router = mock(SkillRouter.class);
        when(router.routeTo(Capability.OS_COMMAND)).thenReturn(new SkillRoute(Capability.OS_COMMAND, os));
        var assistant = new AssistantPipeline(router);

        var choices = new LinkedBlockingQueue<ChoiceRequest>();
        var answer = new CompletableFuture<InteractionResult<String>>();
        var interactions = mock(InteractionService.class);
        when(interactions.request(any(ChoiceRequest.class))).thenAnswer(invocation -> {
            choices.add(invocation.getArgument(0));
            return answer;
        });
        var output = mock(AssistantOutputCoordinator.class);
        var responses = new LinkedBlockingQueue<AssistantResult>();
        doAnswer(invocation -> {
            responses.add(invocation.getArgument(0));
            return null;
        }).when(output).present(any(AssistantResult.class));
        var finished = new LinkedBlockingQueue<Boolean>();
        var audio = new AudioPipeline(mock(TtsEngine.class), mock(AudioPlaybackService.class), null,
                new AssistantAudioController()) {
            @Override
            public synchronized void finishProcessing() {
                super.finishProcessing();
                finished.add(true);
            }
        };
        var speech = new SpeechProcessingService(mock(SttEngine.class), assistant, mock(ActivationDetector.class),
                new ConversationSession(), audio, mock(SpeechSegmentValidator.class), mock(UtteranceClassifier.class),
                output, interactions, mock(InteractionVoiceRouter.class));

        try (var cleanup = new ResourceCleanup()) {
            cleanup.register(ResourceCleanup.Resource.TOUCH_ACTIONS, touch);
            cleanup.register(ResourceCleanup.Resource.SPEECH_PROCESSOR, () -> {
                try {
                    assertFalse(touch.submit(systemQuery("editor")));
                }
                finally {
                    speech.close();
                }
            });
            assertFalse(touch.submit(systemQuery("editor")));
            bootstrap.bindTools(tools, toolInteraction, speech, assistant, os);
            assertFalse(touch.submit(systemQuery("editor")));
            bootstrap.bindTouch(touch, tools.actions(), guard);

            assertTrue(touch.submit(systemQuery("Abre editor")));
            assertEquals("Abriendo: Visual Studio Code.", awaitResponse(responses, finished));
            assertTrue(touch.submit(systemQuery("ARES Imaginaria")));
            assertEquals("No tengo registrada esa aplicación", awaitResponse(responses, finished));
            verify(controller).openDetailed(argThat(application -> application.id().equals("code")));
            verifyNoMoreInteractions(controller);

            assertTrue(touch.submit(systemQuery("Abrir studio")));
            ChoiceRequest choice = choices.poll(3, TimeUnit.SECONDS);
            assertNotNull(choice);
            assertEquals(Set.of("code", "idea"), choice.options().stream().map(ChoiceOption::id).collect(Collectors.toSet()));
            assertNotNull(finished.poll(3, TimeUnit.SECONDS));
            assertTrue(audio.canListen());
            assertFalse(touch.submit(systemQuery("editor")));
            verifyNoMoreInteractions(controller);

            answer.complete(InteractionResult.submitted(choice, "idea", InputModality.TOUCH));
            assertEquals("Abriendo: IntelliJ IDEA.", awaitResponse(responses, finished));
            verify(controller).openDetailed(argThat(application -> application.id().equals("idea")));
            verifyNoMoreInteractions(controller);
            verify(router, times(3)).routeTo(Capability.OS_COMMAND);
            verifyNoMoreInteractions(router);
            verifyNoInteractions(parser);
        }
        assertFalse(touch.submit(systemQuery("editor")));
    }

    private static String awaitResponse(LinkedBlockingQueue<AssistantResult> responses, LinkedBlockingQueue<Boolean> finished)
            throws InterruptedException {
        AssistantResult result = responses.poll(3, TimeUnit.SECONDS);
        assertNotNull(result);
        assertNotNull(finished.poll(3, TimeUnit.SECONDS));
        return result.text();
    }

    private static TouchActionRequest.Query systemQuery(String text) {
        return new TouchActionRequest.Query(text, TouchActionRequest.QueryContext.SYSTEM);
    }
}
