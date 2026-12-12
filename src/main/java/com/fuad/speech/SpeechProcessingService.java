package com.fuad.speech;

import com.fuad.activation.ActivationDetector;
import com.fuad.activation.ActivationResult;
import com.fuad.activation.ActivationType;
import com.fuad.activation.utterance.InvalidUtteranceClassificationException;
import com.fuad.activation.utterance.UtteranceClassificationRequest;
import com.fuad.activation.utterance.UtteranceClassifier;
import com.fuad.assistant.AssistantExecutionResult;
import com.fuad.assistant.AssistantResult;
import com.fuad.assistant.AssistantTurn;
import com.fuad.assistant.session.ConversationControlDetector;
import com.fuad.assistant.session.ConversationSession;
import com.fuad.assistant.session.ConversationSnapshot;
import com.fuad.enums.*;
import com.fuad.pipeline.AssistantPipeline;
import com.fuad.pipeline.AudioPipeline;
import com.fuad.pipeline.ConversationControl;
import com.fuad.presentation.AssistantOutputCoordinator;
import com.fuad.interaction.InteractionService;
import com.fuad.interaction.InteractionVoiceRouter;
import com.fuad.interaction.VoiceRouteOutcome;
import com.fuad.speech.validation.SpeechSegmentValidator;
import com.fuad.speech.validation.SpeechValidationResult;
import com.fuad.stt.SttEngine;
import com.fuad.stt.TranscriptionResult;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Objects;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Supplier;

import static com.fuad.logging.LogCategory.ACTIVATION;
import static com.fuad.logging.LogCategory.ASSISTANT;
import static com.fuad.logging.LogCategory.CONVERSATION;
import static com.fuad.logging.LogCategory.INTERACTION;
import static com.fuad.logging.LogCategory.SPEECH;
import static com.fuad.logging.LogCategory.STT;

public class SpeechProcessingService implements SpeechSegmentListener, AutoCloseable {
    private static final Logger LOGGER = LoggerFactory.getLogger(SpeechProcessingService.class);

    private final SttEngine sttEngine;

    private final AssistantPipeline assistantPipeline;

    private final ActivationDetector activationDetector;

    private final ConversationSession conversationSession;

    private final AudioPipeline audioPipeline;

    private final SpeechSegmentValidator speechValidator;

    private final UtteranceClassifier utteranceClassifier;

    private final AssistantOutputCoordinator assistantOutputCoordinator;
    private final InteractionService interactionService;
    private final InteractionVoiceRouter interactionVoiceRouter;

    private final ExecutorService executorService = Executors.newSingleThreadExecutor();
    private final AtomicBoolean pendingTurn = new AtomicBoolean(false);

    public SpeechProcessingService(SttEngine sttEngine,
                                   AssistantPipeline assistantPipeline,
                                   ActivationDetector activationDetector,
                                   ConversationSession conversationSession,
                                   AudioPipeline audioPipeline,
                                   SpeechSegmentValidator speechValidator,
                                   UtteranceClassifier utteranceClassifier,
                                   AssistantOutputCoordinator assistantOutputCoordinator) {
        this(sttEngine, assistantPipeline, activationDetector, conversationSession,
                audioPipeline, speechValidator, utteranceClassifier,
                assistantOutputCoordinator, null, null);
    }

    public SpeechProcessingService(SttEngine sttEngine,
                                   AssistantPipeline assistantPipeline,
                                   ActivationDetector activationDetector,
                                   ConversationSession conversationSession,
                                   AudioPipeline audioPipeline,
                                   SpeechSegmentValidator speechValidator,
                                   UtteranceClassifier utteranceClassifier,
                                   AssistantOutputCoordinator assistantOutputCoordinator,
                                   InteractionService interactionService,
                                   InteractionVoiceRouter interactionVoiceRouter) {
        this.sttEngine = Objects.requireNonNull(sttEngine);
        this.assistantPipeline = Objects.requireNonNull(assistantPipeline);
        this.activationDetector = Objects.requireNonNull(activationDetector);
        this.conversationSession = Objects.requireNonNull(conversationSession);
        this.audioPipeline = Objects.requireNonNull(audioPipeline);
        this.speechValidator = Objects.requireNonNull(speechValidator);
        this.utteranceClassifier = Objects.requireNonNull(utteranceClassifier);
        this.assistantOutputCoordinator = Objects.requireNonNull(assistantOutputCoordinator);
        this.interactionService = interactionService;
        this.interactionVoiceRouter = interactionVoiceRouter;
        if ((interactionService == null) != (interactionVoiceRouter == null)) {
            throw new IllegalArgumentException(
                    "interactionService and interactionVoiceRouter must be provided together");
        }
    }

    @Override
    public void onSpeechSegment(SpeechSegment segment) {
        if (pendingTurn.get()
                && (interactionVoiceRouter == null
                || !interactionVoiceRouter.hasActiveInteraction())) {
            LOGGER.debug(ASSISTANT, "Speech segment ignored: assistant turn pending");
            return;
        }
        if (!audioPipeline.beginProcessing()) {
            LOGGER.debug(SPEECH, "Speech segment ignored: audio pipeline busy");
            return;
        }
        try {
            executorService.submit(() -> process(segment));
        }
        catch (RejectedExecutionException e) {
            audioPipeline.finishProcessing();
            LOGGER.warn(SPEECH, "Speech segment ignored: executor rejected task", e);
        }
    }

    @Override
    public void close() {
        executorService.shutdown();
        try {
            if (!executorService.awaitTermination(30, TimeUnit.SECONDS)) {
                executorService.shutdownNow();
                if (!executorService.awaitTermination(5, TimeUnit.SECONDS)) {
                    LOGGER.warn(SPEECH, "Speech processor did not terminate");
                }
            }
        }
        catch (InterruptedException e) {
            executorService.shutdownNow();
            Thread.currentThread().interrupt();
        }
    }

    public boolean submitDirectTurn(String userText, Supplier<AssistantTurn> turnSupplier) {
        Objects.requireNonNull(userText, "userText must not be null");
        Objects.requireNonNull(turnSupplier, "turnSupplier must not be null");

        if (pendingTurn.get()) {
            return false;
        }
        if (!audioPipeline.beginProcessing()) {
            return false;
        }
        // The previous turn can suspend for an interaction before releasing the audio reservation.
        if (pendingTurn.get()) {
            audioPipeline.finishProcessing();
            return false;
        }
        try {
            executorService.execute(() -> processDirectTurn(userText, turnSupplier));
            return true;
        }
        catch (RejectedExecutionException e) {
            audioPipeline.finishProcessing();
            LOGGER.warn(ASSISTANT, "Direct assistant turn rejected", e);
            return false;
        }
    }

    private void processDirectTurn(String userText, Supplier<AssistantTurn> turnSupplier) {
        try {
            AssistantTurn turn = turnSupplier.get();
            advanceTurn(turn, userText);
        }
        catch (Exception e) {
            presentProcessingFailure(e);
        }
        finally {
            audioPipeline.finishProcessing();
        }
    }

    private void process(SpeechSegment speechSegment) {
        ActivationResult activationResult;
        ConversationControlDetector controlDetector = new ConversationControlDetector();

        try {
            SpeechValidationResult validationResult = speechValidator.validate(speechSegment);
            LOGGER.atDebug().addMarker(SPEECH).log(() -> String.format(java.util.Locale.ROOT,
                    "Speech validation | %.0f ms | RMS %.4f | Peak %.4f | %s",
                    validationResult.durationMillis(), validationResult.rms(), validationResult.peak(),
                    validationResult.reason()));
            if (!validationResult.valid()) {
                LOGGER.debug(SPEECH, "Speech segment ignored");
                return;
            }
            TranscriptionResult result = sttEngine.transcribe(speechSegment);
            String text = result.text() != null ? result.text().trim() : "";
            LOGGER.info(STT, "STT: {}", text);
            if (text.isEmpty()) {
                LOGGER.debug(STT, "STT: empty. Ignored");
                return;
            }
            if (interactionVoiceRouter != null) {
                VoiceRouteOutcome voiceOutcome = interactionVoiceRouter.route(text);
                if (voiceOutcome != VoiceRouteOutcome.NO_ACTIVE_INTERACTION) {
                    LOGGER.info(INTERACTION, "INTERACTION VOICE -> {}", voiceOutcome);
                    return;
                }
            }
            ConversationControl conversationControl = controlDetector.detect(text);
            if (conversationControl == ConversationControl.CLOSE) {
                LOGGER.info(CONVERSATION, "CONVERSATION -> FORCE CLOSE");
                conversationSession.close();
                assistantOutputCoordinator.present("Conversación terminada");
                return;
            }
            if (conversationSession.hasExpired()) {
                LOGGER.info(CONVERSATION, "Conversación expirada");
                conversationSession.close();
            }
            ActivationResult explicitActivation = activationDetector.detect(result);
            if (explicitActivation.activated()) {
                activationResult = explicitActivation;
            }
            else {
                UtteranceClassificationRequest request = buildClassificationRequest(text);
                UtteranceDecision decision = utteranceClassifier.classify(request);
                LOGGER.info(ACTIVATION, "UTTERANCE AI -> {}", decision);
                activationResult = mapDecision(decision, text);
            }
            if (!activationResult.activated()) {
                LOGGER.debug(ACTIVATION, "Activation ignored");
                return;
            }
            AssistantTurn turn;
            if (activationResult.type() == ActivationType.CONTEXTUAL) {
                ConversationSnapshot conversationSnapshot = conversationSession.getSnapshot().orElseThrow(() ->
                        new IllegalStateException("Contextual activation without conversation snapshot"));
                turn = assistantPipeline.processFollowUpTurn(activationResult, conversationSnapshot);
            }
            else {
                turn = assistantPipeline.processTurn(activationResult);
            }
            advanceTurn(turn, activationResult.command());
        }
        catch (InvalidUtteranceClassificationException e) {
            LOGGER.error(ACTIVATION, "Utterance classification failed [model={}, attempts={}]", e.model(), e.attempts());
            presentProcessingFailure(e);
        }
        catch (Exception e) {
            LOGGER.error(SPEECH, "Error processing speech segment", e);
            try {
                assistantOutputCoordinator.present("No pude completar la solicitud en este momento.");
            }
            catch (Exception presentationFailure) {
                LOGGER.error(SPEECH, "Unable to present processing failure", presentationFailure);
            }
        }
        finally {
            audioPipeline.finishProcessing();
        }
    }

    private void advanceTurn(AssistantTurn turn, String userText) {
        switch (turn) {
            case AssistantTurn.Completed completed ->
                    finishExecution(completed.result(), userText);
            case AssistantTurn.Async async -> suspendAsync(async, userText);
            case AssistantTurn.AwaitingInteraction<?> awaiting ->
                    suspendForInteraction(awaiting, userText);
        }
    }

    private void finishExecution(AssistantExecutionResult executionResult, String userText) {
        AssistantResult response = executionResult.response();
        LOGGER.info(ASSISTANT, "ASSISTANT: {}", response.text());
        assistantOutputCoordinator.present(response);
        applyConversationPolicy(executionResult, userText, response.text());
    }

    private void suspendAsync(AssistantTurn.Async async, String userText) {
        if (!pendingTurn.compareAndSet(false, true)) {
            throw new IllegalStateException("Another assistant turn is already pending");
        }
        try {
            async.stage().whenComplete((result, failure) ->
                    enqueueContinuation(() -> resumeAsync(result, failure, userText)));
        }
        catch (RuntimeException e) {
            pendingTurn.set(false);
            throw e;
        }
    }

    private void resumeAsync(AssistantExecutionResult result, Throwable failure,
                             String userText) {
        pendingTurn.set(false);
        resumeProcessing(() -> {
            if (failure != null) {
                presentProcessingFailure(failure);
            }
            else {
                finishExecution(result, userText);
            }
        });
    }

    private <T> void suspendForInteraction(AssistantTurn.AwaitingInteraction<T> awaiting,
                                           String userText) {
        if (interactionService == null) {
            throw new IllegalStateException("Interactive turn requested without InteractionService");
        }
        if (!pendingTurn.compareAndSet(false, true)) {
            throw new IllegalStateException("Another assistant turn is already pending");
        }
        try {
            interactionService.request(awaiting.request()).whenComplete((result, failure) ->
                    enqueueContinuation(() -> resumeInteraction(awaiting, result, failure, userText)));
        }
        catch (RuntimeException e) {
            pendingTurn.set(false);
            throw e;
        }
    }

    private <T> void resumeInteraction(AssistantTurn.AwaitingInteraction<T> awaiting,
                                       com.fuad.interaction.InteractionResult<T> result,
                                       Throwable failure, String userText) {
        pendingTurn.set(false);
        resumeProcessing(() -> {
            if (failure != null) {
                presentProcessingFailure(failure);
                return;
            }
            // The domain continuation is invoked only here, on Ares' logical executor.
            advanceTurn(awaiting.continuation().apply(result), userText);
        });
    }

    private void resumeProcessing(Runnable action) {
        boolean acquired = audioPipeline.beginProcessing();
        try {
            action.run();
        }
        catch (Exception e) {
            presentProcessingFailure(e);
        }
        finally {
            if (acquired) {
                audioPipeline.finishProcessing();
            }
        }
    }

    private void enqueueContinuation(Runnable continuation) {
        try {
            executorService.execute(continuation);
        }
        catch (RejectedExecutionException e) {
            pendingTurn.set(false);
            LOGGER.warn(ASSISTANT, "Assistant continuation rejected", e);
        }
    }

    private void presentProcessingFailure(Throwable failure) {
        LOGGER.error(ASSISTANT, "Error completing assistant turn", failure);
        try {
            assistantOutputCoordinator.present("No pude completar la solicitud en este momento.");
        }
        catch (Exception presentationFailure) {
            LOGGER.error(SPEECH, "Unable to present processing failure", presentationFailure);
        }
    }

    private void applyConversationPolicy(AssistantExecutionResult executionResult, String userText, String assistantText) {
        switch (executionResult.conversationPolicy()) {
            case KEEP_OPEN -> {
                ConversationSnapshot conversationSnapshot = new ConversationSnapshot(executionResult.capability(),
                        userText, assistantText, executionResult.response().continuationToken(),
                        executionResult.response().researchConversationState(),
                        executionResult.response().generalConversationState(),
                        executionResult.response().osConversationState());
                boolean wasActive = conversationSession.isActive();
                conversationSession.openOrRefresh(conversationSnapshot);
                LOGGER.info(CONVERSATION, "CONVERSATION POLICY: -> {}",
                        (wasActive ? "CONVERSATION -> REFRESHED" : "CONVERSATION -> OPENED"));
            }
            case PRESERVE -> LOGGER.debug(CONVERSATION, "PRESERVE. Nothing to do");
        }
    }

    private UtteranceClassificationRequest buildClassificationRequest(String text) {
        return conversationSession.getSnapshot().map(snapshot ->
                UtteranceClassificationRequest.withContext(text, snapshot)).orElseGet(() ->
                UtteranceClassificationRequest.withoutContext(text));
    }

    private ActivationResult mapDecision(UtteranceDecision utteranceDecision, String text) {
        return switch(utteranceDecision) {
            case NEW_REQUEST -> new ActivationResult(true, ActivationType.SEMANTIC_INTENT, text);
            case FOLLOW_UP -> {
                if (conversationSession.getOwner().isEmpty()) {
                    LOGGER.debug(CONVERSATION, "FOLLOW_UP rejected: no active context owner");
                    yield ActivationResult.none();
                }
                yield new ActivationResult(true, ActivationType.CONTEXTUAL, text);
            }
            case OTHER -> ActivationResult.none();
        };
    }
}
