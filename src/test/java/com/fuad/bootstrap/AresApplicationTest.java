package com.fuad.bootstrap;

import com.fuad.assistant.skills.os.OsCommandSafetyGuard;
import com.fuad.assistant.skills.os.OsCommandSkill;
import com.fuad.media.control.MediaActionExecutor;
import com.fuad.model.runtime.LmStudioStartupCoordinator;
import com.fuad.pipeline.AssistantPipeline;
import com.fuad.presentation.VisualOutput;
import com.fuad.presentation.media.MediaWorkspaceController;
import com.fuad.presentation.tools.DeferredMoreToolsHandler;
import com.fuad.presentation.tools.DeferredToolsActionHandler;
import com.fuad.presentation.tools.MoreToolsBrowser;
import com.fuad.presentation.touch.DeferredTouchActionHandler;
import com.fuad.presentation.touch.TouchActionRequest;
import com.fuad.speech.SpeechProcessingService;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class AresApplicationTest {
    private static final TouchActionRequest.Query OPEN_FIREFOX = new TouchActionRequest.Query("Firefox",
            TouchActionRequest.QueryContext.SYSTEM);

    private final AudioBootstrap audio = mock(AudioBootstrap.class);
    private final AssistantBootstrap assistant = mock(AssistantBootstrap.class);
    private final MediaBootstrap media = mock(MediaBootstrap.class);
    private final PresentationBootstrap presentation = mock(PresentationBootstrap.class);
    private final LmStudioStartupCoordinator models = mock(LmStudioStartupCoordinator.class);
    private final ApplicationLifecycle.ShutdownHooks hooks = mock(ApplicationLifecycle.ShutdownHooks.class);
    private final ResourceCleanup cleanup = new ResourceCleanup();
    private final ApplicationLifecycle lifecycle = new ApplicationLifecycle(cleanup, hooks);
    private final AresApplication application = new AresApplication(audio, assistant, media, presentation,
            () -> models, () -> lifecycle);

    @Test
    void partialStartupFailureShouldReleaseAcquiredResourcesAndRemoveHook() {
        AtomicBoolean released = new AtomicBoolean();
        when(audio.createResources(cleanup)).thenAnswer(invocation -> {
            cleanup.register(ResourceCleanup.Resource.CAPTURE, () -> released.set(true));
            return mock(AudioBootstrap.AudioResources.class);
        });
        when(assistant.createOs()).thenThrow(new IllegalStateException("catalog startup failed"));

        application.run();

        assertTrue(released.get());
        verify(hooks).add(any());
        verify(hooks).remove(any());
        verifyNoInteractions(media, presentation, models);
    }

    @Test
    void compositionShouldBindBeforeVoiceStartupAndWaitForShutdown() throws Exception {
        Fixture fixture = configureStartup();
        Thread running = Thread.ofPlatform().start(application::run);
        DeferredTouchActionHandler touch;
        try {
            assertTrue(fixture.started().await(3, TimeUnit.SECONDS));
            assertTrue(running.isAlive());
            var inputs = ArgumentCaptor.forClass(PresentationBootstrap.Inputs.class);
            verify(presentation).create(inputs.capture(), same(cleanup));
            assertSame(fixture.os().catalogSessions(), inputs.getValue().catalogSessions());
            assertSame(fixture.audio(), inputs.getValue().audio());
            assertSame(fixture.tools(), inputs.getValue().tools());
            assertSame(fixture.media(), inputs.getValue().media());
            touch = assertInstanceOf(DeferredTouchActionHandler.class, inputs.getValue().touchActions());

            var order = inOrder(presentation, fixture.starts(), models);
            order.verify(presentation).bindTools(fixture.tools(), fixture.interaction(),
                    fixture.voice().speechProcessor(), fixture.assistant().pipeline(), fixture.os().skill());
            order.verify(presentation).bindTouch(touch, fixture.tools().actions(), fixture.os().safetyGuard());
            order.verify(fixture.starts()).start();
            order.verify(models).startAsync();
            assertTrue(touch.submit(OPEN_FIREFOX));
        }
        finally {
            lifecycle.close();
            running.join(3000);
        }
        assertFalse(running.isAlive());
        assertFalse(touch.submit(OPEN_FIREFOX));
        assertThrows(IllegalStateException.class, () -> touch.bind(ignored -> true));
        verify(fixture.subscription()).close();
        verify(models).close();
        verify(hooks).remove(any());
    }

    @Test
    void interruptionShouldCloseRuntimeAndRestoreInterruptFlag() throws Exception {
        Fixture fixture = configureStartup();
        AtomicBoolean interrupted = new AtomicBoolean();
        Thread running = Thread.ofPlatform().start(() -> {
            application.run();
            interrupted.set(Thread.currentThread().isInterrupted());
        });
        try {
            assertTrue(fixture.started().await(3, TimeUnit.SECONDS));
            running.interrupt();
            running.join(3000);
            assertFalse(running.isAlive());
            assertTrue(interrupted.get());
            verify(fixture.subscription()).close();
            verify(models).close();
        }
        finally {
            lifecycle.close();
            running.join(3000);
        }
    }

    private Fixture configureStartup() throws Exception {
        var resources = mock(AudioBootstrap.AudioResources.class);
        var os = mock(AssistantBootstrap.OsComponents.class);
        var osSkill = mock(OsCommandSkill.class);
        var guard = new OsCommandSafetyGuard();
        var pipeline = mock(AssistantPipeline.class);
        var tools = new PresentationBootstrap.ToolsComponents(null, new DeferredToolsActionHandler(),
                new DeferredMoreToolsHandler(), null);
        var controller = mock(MediaWorkspaceController.class);
        var visuals = mock(PresentationBootstrap.PresentationComponents.class);
        var interaction = new PresentationBootstrap.InteractionComponents(null, null, mock(MoreToolsBrowser.class));
        var components = mock(AssistantBootstrap.AssistantComponents.class);
        var start = mock(VoiceRuntimeCoordinator.StartAction.class);
        var speech = mock(SpeechProcessingService.class);
        var voice = new AudioBootstrap.VoiceComponents(speech, null,
                new VoiceRuntimeCoordinator.VoiceStarts(() -> { }, () -> { }, start));
        var subscription = mock(AutoCloseable.class);
        CountDownLatch started = new CountDownLatch(1);
        when(audio.createResources(cleanup)).thenReturn(resources);
        when(assistant.createOs()).thenReturn(os);
        when(os.skill()).thenReturn(osSkill);
        when(os.safetyGuard()).thenReturn(guard);
        when(components.pipeline()).thenReturn(pipeline);
        when(presentation.createTools(cleanup)).thenReturn(tools);
        when(media.create(cleanup)).thenReturn(controller);
        when(presentation.create(any(), eq(cleanup))).thenAnswer(invocation -> {
            PresentationBootstrap.Inputs inputs = invocation.getArgument(0);
            assertFalse(inputs.touchActions().submit(OPEN_FIREFOX));
            return visuals;
        });
        when(presentation.createInteraction(visuals, tools, cleanup)).thenReturn(interaction);
        when(visuals.visualOutput()).thenReturn(mock(VisualOutput.class));
        when(assistant.create(os, models, resources.controller(), (MediaActionExecutor) controller, visuals.executionLifecycleListener()))
                .thenReturn(components);
        when(audio.createVoice(eq(cleanup), eq(resources), eq(components), eq(visuals), eq(interaction),
                eq(controller), any())).thenReturn(voice);
        when(speech.submitDirectTurn(eq("TOUCH // OPEN_APPLICATION // Firefox"), any())).thenReturn(true);
        doCallRealMethod().when(presentation).bindTools(tools, interaction, speech, pipeline, osSkill);
        doCallRealMethod().when(presentation).bindTouch(any(), same(tools.actions()), same(guard));
        when(models.subscribe(any())).thenAnswer(invocation -> {
            java.util.function.Consumer<com.fuad.model.runtime.ModelRuntimeSnapshot> listener = invocation.getArgument(0);
            listener.accept(VoiceRuntimeCoordinatorTest.snapshot(true, false));
            return subscription;
        });
        doAnswer(invocation -> { started.countDown(); return null; }).when(models).startAsync();
        return new Fixture(resources, os, tools, controller, interaction, components, voice, start, subscription, started);
    }

    private record Fixture(AudioBootstrap.AudioResources audio, AssistantBootstrap.OsComponents os,
                           PresentationBootstrap.ToolsComponents tools, MediaWorkspaceController media,
                           PresentationBootstrap.InteractionComponents interaction,
                           AssistantBootstrap.AssistantComponents assistant, AudioBootstrap.VoiceComponents voice,
                           VoiceRuntimeCoordinator.StartAction starts, AutoCloseable subscription,
                           CountDownLatch started) { }
}
