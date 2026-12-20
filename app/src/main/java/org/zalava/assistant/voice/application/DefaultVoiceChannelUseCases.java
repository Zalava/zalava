package org.zalava.assistant.voice.application;

import java.io.IOException;
import java.io.OutputStream;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;
import java.util.function.UnaryOperator;
import org.zalava.api.extensions.speech.SpeechAudioFormat;
import org.zalava.api.extensions.speech.SpeechCapabilities;
import org.zalava.api.extensions.speech.SpeechException;
import org.zalava.api.extensions.speech.SpeechRecognition;
import org.zalava.api.extensions.speech.SpeechSynthesis;
import org.zalava.assistant.chat.application.port.in.ActorChatCommands;
import org.zalava.assistant.chat.application.port.in.ActorChatQueries;
import org.zalava.assistant.chat.application.port.in.ActorChatStreamListener;
import org.zalava.assistant.chat.application.port.in.ChatProviderStatus;
import org.zalava.assistant.chat.domain.ActorChatTurn;
import org.zalava.assistant.chat.domain.ChatMessage;
import org.zalava.assistant.conversation.application.port.in.ConversationContinuation;
import org.zalava.assistant.conversation.domain.ConversationReference;
import org.zalava.assistant.voice.application.port.in.VoiceChannelUseCases;
import org.zalava.assistant.voice.domain.SpokenReplyFormatter;
import org.zalava.assistant.voice.domain.VoiceAudioNegotiator;
import org.zalava.assistant.voice.domain.VoiceCapabilitiesStatus;
import org.zalava.assistant.voice.domain.VoiceChannelException;
import org.zalava.assistant.voice.domain.VoiceChannelSettings;
import org.zalava.assistant.voice.domain.VoiceTranscriptResult;
import org.zalava.assistant.voice.domain.VoiceTurnResult;
import org.zalava.assistant.voice.domain.VoiceTurnStatus;
import org.zalava.identity.accounts.application.port.out.AccountStore;
import org.zalava.identity.accounts.domain.Actor;
import org.zalava.identity.channels.application.InvocationChannelContext;
import org.zalava.modules.runtime.application.port.in.RuntimeQueries;
import org.zalava.platform.observability.application.port.out.OperationalMetrics;
import org.zalava.tasks.domain.ActorTaskReference;

/**
 * Orchestrates provider-neutral speech recognition, actor-scoped chat execution, concise spoken
 * formatting, session re-verification, cancellation, and streaming speech synthesis.
 */
public final class DefaultVoiceChannelUseCases implements VoiceChannelUseCases {
  private static final System.Logger TIMING =
      System.getLogger(DefaultVoiceChannelUseCases.class.getName());
  private static final int INPUT_CHUNK_BYTES = 16 * 1024;
  private static final long ACCOUNT_RECHECK_INTERVAL_NANOS = 250_000_000L;
  private static final BooleanSupplier ALWAYS_ACTIVE = () -> true;

  private final RuntimeQueries runtime;
  private final ActorChatCommands chatCommands;
  private final ActorChatQueries chatQueries;
  private final ConversationContinuation continuation;
  private final ChatProviderStatus providerStatus;
  private final AccountStore accounts;
  private final VoiceChannelSettings settings;
  private final UnaryOperator<String> replyRedactor;
  private final OperationalMetrics metrics;
  private final Supplier<String> primaryLanguage;
  private final ConcurrentMap<TurnKey, CancelHandle> activeTurns = new ConcurrentHashMap<>();

  public DefaultVoiceChannelUseCases(
      RuntimeQueries runtime,
      ActorChatCommands chatCommands,
      ActorChatQueries chatQueries,
      ConversationContinuation continuation,
      ChatProviderStatus providerStatus,
      AccountStore accounts,
      VoiceChannelSettings settings,
      UnaryOperator<String> replyRedactor) {
    this(
        runtime,
        chatCommands,
        chatQueries,
        continuation,
        providerStatus,
        accounts,
        settings,
        replyRedactor,
        OperationalMetrics.NOOP,
        () -> "en");
  }

  public DefaultVoiceChannelUseCases(
      RuntimeQueries runtime,
      ActorChatCommands chatCommands,
      ActorChatQueries chatQueries,
      ConversationContinuation continuation,
      ChatProviderStatus providerStatus,
      AccountStore accounts,
      VoiceChannelSettings settings,
      UnaryOperator<String> replyRedactor,
      OperationalMetrics metrics) {
    this(
        runtime,
        chatCommands,
        chatQueries,
        continuation,
        providerStatus,
        accounts,
        settings,
        replyRedactor,
        metrics,
        () -> "en");
  }

  public DefaultVoiceChannelUseCases(
      RuntimeQueries runtime,
      ActorChatCommands chatCommands,
      ActorChatQueries chatQueries,
      ConversationContinuation continuation,
      ChatProviderStatus providerStatus,
      AccountStore accounts,
      VoiceChannelSettings settings,
      UnaryOperator<String> replyRedactor,
      Supplier<String> primaryLanguage) {
    this(
        runtime,
        chatCommands,
        chatQueries,
        continuation,
        providerStatus,
        accounts,
        settings,
        replyRedactor,
        OperationalMetrics.NOOP,
        primaryLanguage);
  }

  public DefaultVoiceChannelUseCases(
      RuntimeQueries runtime,
      ActorChatCommands chatCommands,
      ActorChatQueries chatQueries,
      ConversationContinuation continuation,
      ChatProviderStatus providerStatus,
      AccountStore accounts,
      VoiceChannelSettings settings,
      UnaryOperator<String> replyRedactor,
      OperationalMetrics metrics,
      Supplier<String> primaryLanguage) {
    this.runtime = Objects.requireNonNull(runtime, "runtime");
    this.chatCommands = Objects.requireNonNull(chatCommands, "chatCommands");
    this.chatQueries = Objects.requireNonNull(chatQueries, "chatQueries");
    this.continuation = continuation;
    this.providerStatus = Objects.requireNonNull(providerStatus, "providerStatus");
    this.accounts = Objects.requireNonNull(accounts, "accounts");
    this.settings = Objects.requireNonNull(settings, "settings");
    this.replyRedactor = Objects.requireNonNull(replyRedactor, "replyRedactor");
    this.metrics = metrics == null ? OperationalMetrics.NOOP : metrics;
    this.primaryLanguage = Objects.requireNonNull(primaryLanguage, "primaryLanguage");
  }

  @Override
  public long maxRequestInputBytes() {
    return settings.maxInputBytes();
  }

  @Override
  public VoiceCapabilitiesStatus status(Actor actor) {
    requireActiveSession(actor, ALWAYS_ACTIVE);
    Optional<SpeechRecognition> recognition = findRecognition();
    Optional<SpeechSynthesis> synthesis = findSynthesis();

    boolean recognitionAvailable = recognition.isPresent();
    long maxInputBytes =
        recognition
            .map(service -> Math.min(settings.maxInputBytes(), service.capabilities().maxBytes()))
            .orElse(0L);
    List<String> acceptedInputMediaTypes =
        recognition
            .map(service -> VoiceAudioNegotiator.acceptedInputMediaTypes(service.capabilities()))
            .orElse(List.of());

    Optional<SpeechAudioFormat> outputFormat =
        synthesis.flatMap(
            service -> VoiceAudioNegotiator.negotiateSynthesis(service.capabilities()));
    boolean synthesisAvailable = outputFormat.isPresent();
    boolean streamingSynthesis = synthesisAvailable && synthesis.get().capabilities().streaming();
    String outputMediaType = outputFormat.map(VoiceAudioNegotiator::mediaTypeFor).orElse(null);

    return new VoiceCapabilitiesStatus(
        recognitionAvailable,
        synthesisAvailable,
        streamingSynthesis,
        maxInputBytes,
        acceptedInputMediaTypes,
        outputMediaType);
  }

  @Override
  public VoiceTranscriptResult transcribeAudio(
      Actor actor,
      ConversationReference conversation,
      String contentType,
      byte[] audioBytes,
      String turnId,
      BooleanSupplier sessionActive) {
    BooleanSupplier activeCheck = sessionActive == null ? ALWAYS_ACTIVE : sessionActive;
    ValidatedAudioTurn input =
        validateAudioTurnInput(actor, conversation, contentType, audioBytes, activeCheck);

    long started = System.nanoTime();
    String transcript =
        transcribe(
            actor,
            turnId,
            input.recognition(),
            input.negotiated(),
            audioBytes,
            input.maxBytes(),
            activeCheck);
    long recognized = System.nanoTime();
    safelyStage("voice_asr", (recognized - started) / 1_000_000L);
    requireActiveSession(actor, activeCheck);
    if (transcript == null || transcript.isBlank()) {
      throw new VoiceChannelException(
          VoiceChannelException.Reason.NO_SPEECH, "No speech was detected. Try speaking again.");
    }

    Optional<SpeechAudioFormat> outputFormat =
        findSynthesis()
            .flatMap(service -> VoiceAudioNegotiator.negotiateSynthesis(service.capabilities()));
    boolean synthesisAvailable = outputFormat.isPresent();
    String outputMediaType = outputFormat.map(VoiceAudioNegotiator::mediaTypeFor).orElse(null);
    TIMING.log(
        System.Logger.Level.INFO,
        "Voice transcribe recognitionMs={0}",
        (recognized - started) / 1_000_000);
    return new VoiceTranscriptResult(
        conversation.value(), transcript, synthesisAvailable, outputMediaType);
  }

  @Override
  public AutoCloseable registerChatCancellation(Actor actor, String turnId, Runnable onCancel) {
    TurnKey key = turnKey(actor, turnId);
    if (key == null || onCancel == null) {
      return () -> {};
    }
    CancelHandle handle = CancelHandle.forAction(onCancel);
    activeTurns.put(key, handle);
    return () -> activeTurns.remove(key, handle);
  }

  @Override
  public VoiceTurnResult submitVoiceTurn(
      Actor actor,
      ConversationReference conversation,
      String contentType,
      byte[] audioBytes,
      String turnId,
      BooleanSupplier sessionActive) {
    BooleanSupplier activeCheck = sessionActive == null ? ALWAYS_ACTIVE : sessionActive;
    ValidatedAudioTurn input =
        validateAudioTurnInput(actor, conversation, contentType, audioBytes, activeCheck);

    long started = System.nanoTime();
    String transcript =
        transcribe(
            actor,
            turnId,
            input.recognition(),
            input.negotiated(),
            audioBytes,
            input.maxBytes(),
            activeCheck);

    long recognized = System.nanoTime();
    safelyStage("voice_asr", (recognized - started) / 1_000_000L);
    // Re-check session & account validity before invoking agent tools.
    requireActiveSession(actor, activeCheck);

    ChatTurnCollector collector = new ChatTurnCollector();
    AtomicBoolean cancelled = new AtomicBoolean(false);
    Thread chatThread = Thread.currentThread();
    ActorChatTurn turn;
    try (AutoCloseable registration =
        registerChatCancellation(
            actor,
            turnId,
            () -> {
              cancelled.set(true);
              chatThread.interrupt();
            })) {
      turn =
          InvocationChannelContext.callVoice(
              () -> chatCommands.streamChat(actor, conversation, transcript, collector));
    } catch (RuntimeException failure) {
      if (cancelled.get()) {
        throw new VoiceChannelException(
            VoiceChannelException.Reason.CANCELLED, "Voice request was cancelled.", failure);
      }
      throw failure;
    } catch (Exception ignored) {
      if (cancelled.get()) {
        throw new VoiceChannelException(
            VoiceChannelException.Reason.CANCELLED, "Voice request was cancelled.");
      }
      throw new IllegalStateException("Unexpected error closing voice cancellation registration");
    } finally {
      Thread.interrupted();
    }
    if (cancelled.get()) {
      throw new VoiceChannelException(
          VoiceChannelException.Reason.CANCELLED, "Voice request was cancelled.");
    }

    long answered = System.nanoTime();
    // Re-check after pending chat work so revoked sessions fail closed without delivering a reply.
    requireActiveSession(actor, activeCheck);

    String replyText =
        replyRedactor.apply(
            persistedReply(actor, conversation, collector.runId())
                .orElseGet(() -> collector.fullText(turn.text())));
    List<String> jobIds = turn.taskReferences().stream().map(ActorTaskReference::value).toList();
    String spokenText =
        SpokenReplyFormatter.format(replyText, settings.maxSpokenChars(), primaryLanguage.get());

    Optional<SpeechAudioFormat> outputFormat =
        findSynthesis()
            .flatMap(service -> VoiceAudioNegotiator.negotiateSynthesis(service.capabilities()));
    boolean synthesisAvailable = outputFormat.isPresent();
    String outputMediaType = outputFormat.map(VoiceAudioNegotiator::mediaTypeFor).orElse(null);
    VoiceTurnStatus turnStatus =
        synthesisAvailable ? VoiceTurnStatus.COMPLETED : VoiceTurnStatus.SYNTHESIS_UNAVAILABLE;

    TIMING.log(
        System.Logger.Level.INFO,
        "Voice turn run={0} recognitionMs={1} chatMs={2} replyPreparationMs={3}",
        collector.runId(),
        (recognized - started) / 1_000_000,
        (answered - recognized) / 1_000_000,
        (System.nanoTime() - answered) / 1_000_000);
    return new VoiceTurnResult(
        conversation.value(),
        transcript,
        replyText,
        spokenText,
        collector.runId(),
        jobIds,
        synthesisAvailable,
        outputMediaType,
        turnStatus);
  }

  @Override
  public SynthesizedAudio synthesizeSpeech(
      Actor actor,
      ConversationReference conversation,
      String text,
      String turnId,
      BooleanSupplier sessionActive) {
    BooleanSupplier activeCheck = sessionActive == null ? ALWAYS_ACTIVE : sessionActive;
    requireActiveSession(actor, activeCheck);
    requireOwnedConversation(actor, conversation);

    SpeechSynthesis synthesis =
        findSynthesis()
            .orElseThrow(
                () ->
                    new VoiceChannelException(
                        VoiceChannelException.Reason.SYNTHESIS_UNAVAILABLE,
                        "Spoken playback is unavailable because no speech synthesis module is active."));
    SpeechCapabilities capabilities = synthesis.capabilities();
    SpeechAudioFormat format =
        VoiceAudioNegotiator.negotiateSynthesis(capabilities)
            .orElseThrow(
                () ->
                    new VoiceChannelException(
                        VoiceChannelException.Reason.SYNTHESIS_UNAVAILABLE,
                        "Speech synthesis provider declared no playable audio format."));

    String spokenText =
        SpokenReplyFormatter.format(text, settings.maxSpokenChars(), primaryLanguage.get());
    if (spokenText.isBlank()) {
      throw new VoiceChannelException(
          VoiceChannelException.Reason.INVALID_AUDIO, "There is no speakable reply text.");
    }

    long maxBytes = Math.min(settings.maxOutputBytes(), capabilities.maxBytes());
    long synthesisStarted = System.nanoTime();
    SpeechSynthesis.SynthesisSession session;
    try {
      session =
          synthesis.open(
              new SpeechSynthesis.Request(
                  format, spokenText, maxBytes, settings.synthesisDeadline()));
    } catch (SpeechException exception) {
      throw mapSpeechException(exception, "Unable to start speech synthesis.");
    }

    TurnKey key = turnKey(actor, turnId);
    CancelHandle handle = CancelHandle.forSynthesis(session);
    if (key != null) {
      activeTurns.put(key, handle);
    }

    return new StreamingSynthesizedAudio(
        actor,
        key,
        handle,
        session,
        VoiceAudioNegotiator.mediaTypeFor(format),
        maxBytes,
        activeCheck,
        synthesisStarted);
  }

  @Override
  public void cancel(Actor actor, String turnId) {
    requireActiveSession(actor, ALWAYS_ACTIVE);
    TurnKey key = turnKey(actor, turnId);
    if (key == null) {
      return;
    }
    CancelHandle handle = activeTurns.remove(key);
    if (handle != null) {
      handle.cancel();
    }
  }

  private ValidatedAudioTurn validateAudioTurnInput(
      Actor actor,
      ConversationReference conversation,
      String contentType,
      byte[] audioBytes,
      BooleanSupplier activeCheck) {
    requireActiveSession(actor, activeCheck);
    if (!providerStatus.configured()) {
      throw new VoiceChannelException(
          VoiceChannelException.Reason.MODEL_NOT_CONFIGURED,
          "Model not configured. Ask your administrator to complete provider setup.");
    }
    requireOwnedWritableConversation(actor, conversation);
    if (audioBytes == null || audioBytes.length == 0) {
      throw new VoiceChannelException(
          VoiceChannelException.Reason.INVALID_AUDIO,
          "No audio was captured. Press Speak and try again.");
    }

    SpeechRecognition recognition =
        findRecognition()
            .orElseThrow(
                () ->
                    new VoiceChannelException(
                        VoiceChannelException.Reason.RECOGNITION_UNAVAILABLE,
                        "Voice input is unavailable because no speech recognition module is active."));

    SpeechCapabilities capabilities = recognition.capabilities();
    long maxBytes = Math.min(settings.maxInputBytes(), capabilities.maxBytes());
    if (audioBytes.length > maxBytes) {
      throw new VoiceChannelException(
          VoiceChannelException.Reason.LIMIT_EXCEEDED,
          "Recorded audio exceeds the " + maxBytes + "-byte limit.");
    }
    SpeechAudioFormat negotiated = VoiceAudioNegotiator.negotiateInput(contentType, capabilities);
    return new ValidatedAudioTurn(recognition, negotiated, maxBytes);
  }

  private record ValidatedAudioTurn(
      SpeechRecognition recognition, SpeechAudioFormat negotiated, long maxBytes) {}

  private String transcribe(
      Actor actor,
      String turnId,
      SpeechRecognition recognition,
      SpeechAudioFormat format,
      byte[] audioBytes,
      long maxBytes,
      BooleanSupplier sessionActive) {
    SpeechRecognition.RecognitionSession session;
    try {
      session =
          recognition.open(
              new SpeechRecognition.Request(
                  Set.of(format), maxBytes, settings.recognitionDeadline()));
    } catch (SpeechException exception) {
      throw mapSpeechException(exception, "Unable to open speech recognition session.");
    }

    TurnKey key = turnKey(actor, turnId);
    CancelHandle handle = CancelHandle.forRecognition(session);
    if (key != null) {
      activeTurns.put(key, handle);
    }

    try {
      AtomicLong lastAccountCheck = new AtomicLong(System.nanoTime());
      for (int offset = 0; offset < audioBytes.length; offset += INPUT_CHUNK_BYTES) {
        if (!isChunkSessionActive(actor, sessionActive, lastAccountCheck)) {
          handle.cancel();
          throw new VoiceChannelException(
              VoiceChannelException.Reason.SESSION_REVOKED,
              "Your session is no longer active. Sign in again.");
        }
        if (handle.isCancelled()) {
          throw new VoiceChannelException(
              VoiceChannelException.Reason.CANCELLED, "Voice request was cancelled.");
        }
        int length = Math.min(INPUT_CHUNK_BYTES, audioBytes.length - offset);
        byte[] chunk = new byte[length];
        System.arraycopy(audioBytes, offset, chunk, 0, length);
        session.acceptChunk(chunk);
      }
      if (!isSessionActive(actor, sessionActive)) {
        handle.cancel();
        throw new VoiceChannelException(
            VoiceChannelException.Reason.SESSION_REVOKED,
            "Your session is no longer active. Sign in again.");
      }
      if (handle.isCancelled()) {
        throw new VoiceChannelException(
            VoiceChannelException.Reason.CANCELLED, "Voice request was cancelled.");
      }
      String transcript = session.endInput().text();
      if (!isSessionActive(actor, sessionActive)) {
        handle.cancel();
        throw new VoiceChannelException(
            VoiceChannelException.Reason.SESSION_REVOKED,
            "Your session is no longer active. Sign in again.");
      }
      if (handle.isCancelled()) {
        throw new VoiceChannelException(
            VoiceChannelException.Reason.CANCELLED, "Voice request was cancelled.");
      }
      return transcript;
    } catch (VoiceChannelException exception) {
      throw exception;
    } catch (SpeechException exception) {
      if (handle.isCancelled()) {
        throw new VoiceChannelException(
            VoiceChannelException.Reason.CANCELLED, "Voice request was cancelled.", exception);
      }
      throw mapSpeechException(exception, "Voice transcription failed.");
    } finally {
      if (key != null) {
        activeTurns.remove(key, handle);
      }
      try {
        session.close();
      } catch (RuntimeException ignored) {
        // Provider cleanup errors must not mask primary outcome or exception.
      }
    }
  }

  private Optional<String> persistedReply(
      Actor actor, ConversationReference conversation, String runId) {
    if (runId == null || runId.isBlank()) return Optional.empty();
    List<ChatMessage> history = chatQueries.history(actor, conversation);
    for (int index = history.size() - 1; index >= 0; index--) {
      ChatMessage message = history.get(index);
      if (message.role() == ChatMessage.Role.ASSISTANT
          && runId.equals(message.runId())
          && message.text() != null
          && !message.text().isBlank()) {
        return Optional.of(message.text());
      }
    }
    return Optional.empty();
  }

  private Optional<SpeechRecognition> findRecognition() {
    return runtime
        .findService(SpeechRecognition.CONTRACT)
        .map(RuntimeQueries.LoadedZalavaService::service);
  }

  private Optional<SpeechSynthesis> findSynthesis() {
    return runtime
        .findService(SpeechSynthesis.CONTRACT)
        .map(RuntimeQueries.LoadedZalavaService::service);
  }

  private void requireActiveSession(Actor actor, BooleanSupplier sessionActive) {
    if (!isSessionActive(actor, sessionActive)) {
      throw new VoiceChannelException(
          VoiceChannelException.Reason.SESSION_REVOKED,
          "Your session is no longer active. Sign in again.");
    }
  }

  private boolean isSessionActive(Actor actor, BooleanSupplier sessionActive) {
    if (actor == null || (sessionActive != null && !sessionActive.getAsBoolean())) {
      return false;
    }
    return accounts.findById(actor.accountId()).filter(account -> account.enabled()).isPresent();
  }

  private boolean isChunkSessionActive(
      Actor actor, BooleanSupplier sessionActive, AtomicLong lastAccountCheck) {
    if (actor == null || (sessionActive != null && !sessionActive.getAsBoolean())) {
      return false;
    }
    long now = System.nanoTime();
    if (now - lastAccountCheck.get() < ACCOUNT_RECHECK_INTERVAL_NANOS) {
      return true;
    }
    lastAccountCheck.set(now);
    return accounts.findById(actor.accountId()).filter(account -> account.enabled()).isPresent();
  }

  private void safelyStage(String stage, long durationMillis) {
    try {
      metrics.agentStage(stage, Math.max(0L, durationMillis));
    } catch (RuntimeException ignored) {
      // Observability must never affect voice use cases.
    }
  }

  private void requireOwnedConversation(Actor actor, ConversationReference conversation) {
    if (conversation == null || !chatQueries.conversations(actor).contains(conversation)) {
      throw new VoiceChannelException(
          VoiceChannelException.Reason.CONVERSATION_NOT_FOUND, "Conversation not found.");
    }
  }

  private void requireOwnedWritableConversation(Actor actor, ConversationReference conversation) {
    requireOwnedConversation(actor, conversation);
    if (continuation != null) {
      try {
        continuation.requireWeb(actor, conversation);
      } catch (IllegalArgumentException | IllegalStateException exception) {
        throw new VoiceChannelException(
            VoiceChannelException.Reason.CONVERSATION_READ_ONLY, exception.getMessage(), exception);
      }
    }
  }

  private static TurnKey turnKey(Actor actor, String turnId) {
    if (actor == null || turnId == null || turnId.isBlank()) {
      return null;
    }
    return new TurnKey(actor, turnId.trim());
  }

  private static VoiceChannelException mapSpeechException(
      SpeechException exception, String fallbackMessage) {
    if (exception instanceof SpeechException.NoSpeechException) {
      return new VoiceChannelException(
          VoiceChannelException.Reason.NO_SPEECH,
          "No speech was detected. Try speaking again.",
          exception);
    }
    if (exception instanceof SpeechException.UnsupportedFormatException) {
      return new VoiceChannelException(
          VoiceChannelException.Reason.UNSUPPORTED_FORMAT, exception.getMessage(), exception);
    }
    if (exception instanceof SpeechException.LimitExceededException) {
      return new VoiceChannelException(
          VoiceChannelException.Reason.LIMIT_EXCEEDED, exception.getMessage(), exception);
    }
    if (exception instanceof SpeechException.DeadlineExceededException) {
      return new VoiceChannelException(
          VoiceChannelException.Reason.DEADLINE_EXCEEDED, exception.getMessage(), exception);
    }
    if (exception instanceof SpeechException.CancelledException) {
      return new VoiceChannelException(
          VoiceChannelException.Reason.CANCELLED, exception.getMessage(), exception);
    }
    String message =
        exception.getMessage() == null || exception.getMessage().isBlank()
            ? fallbackMessage
            : exception.getMessage();
    return new VoiceChannelException(
        VoiceChannelException.Reason.PROVIDER_FAILED, message, exception);
  }

  private final class StreamingSynthesizedAudio implements SynthesizedAudio {
    private final Actor actor;
    private final TurnKey key;
    private final CancelHandle handle;
    private final SpeechSynthesis.SynthesisSession session;
    private final String contentType;
    private final long maxBytes;
    private final BooleanSupplier defaultSessionActive;
    private final long synthesisStartedNanos;
    private final AtomicBoolean closed = new AtomicBoolean(false);

    private StreamingSynthesizedAudio(
        Actor actor,
        TurnKey key,
        CancelHandle handle,
        SpeechSynthesis.SynthesisSession session,
        String contentType,
        long maxBytes,
        BooleanSupplier defaultSessionActive,
        long synthesisStartedNanos) {
      this.actor = actor;
      this.key = key;
      this.handle = handle;
      this.session = session;
      this.contentType = contentType;
      this.maxBytes = maxBytes;
      this.defaultSessionActive = defaultSessionActive;
      this.synthesisStartedNanos = synthesisStartedNanos;
    }

    @Override
    public String contentType() {
      return contentType;
    }

    @Override
    public void streamTo(OutputStream output, BooleanSupplier sessionActive) throws IOException {
      BooleanSupplier activeCheck = sessionActive == null ? defaultSessionActive : sessionActive;
      long totalBytes = 0;
      boolean firstChunkRecorded = false;
      AtomicLong lastAccountCheck = new AtomicLong(System.nanoTime());
      try {
        while (true) {
          if (!isChunkSessionActive(actor, activeCheck, lastAccountCheck)) {
            handle.cancel();
            throw new VoiceChannelException(
                VoiceChannelException.Reason.SESSION_REVOKED,
                "Your session is no longer active. Sign in again.");
          }
          if (handle.isCancelled()) {
            throw new VoiceChannelException(
                VoiceChannelException.Reason.CANCELLED, "Speech playback was cancelled.");
          }
          byte[] chunk = session.nextChunk();
          if (!isChunkSessionActive(actor, activeCheck, lastAccountCheck)) {
            handle.cancel();
            throw new VoiceChannelException(
                VoiceChannelException.Reason.SESSION_REVOKED,
                "Your session is no longer active. Sign in again.");
          }
          if (handle.isCancelled()) {
            throw new VoiceChannelException(
                VoiceChannelException.Reason.CANCELLED, "Speech playback was cancelled.");
          }
          if (chunk == null) {
            break;
          }
          if (chunk.length == 0) {
            continue;
          }
          if (!firstChunkRecorded) {
            firstChunkRecorded = true;
            safelyStage("voice_tts_ttfa", (System.nanoTime() - synthesisStartedNanos) / 1_000_000L);
          }
          totalBytes += chunk.length;
          if (totalBytes > maxBytes) {
            handle.cancel();
            throw new VoiceChannelException(
                VoiceChannelException.Reason.LIMIT_EXCEEDED,
                "Synthesized audio exceeded the configured byte limit.");
          }
          output.write(chunk);
          output.flush();
        }
        if (!isSessionActive(actor, activeCheck)) {
          handle.cancel();
          throw new VoiceChannelException(
              VoiceChannelException.Reason.SESSION_REVOKED,
              "Your session is no longer active. Sign in again.");
        }
        session.awaitCompletion();
      } catch (IOException exception) {
        handle.cancel();
        throw exception;
      } catch (SpeechException exception) {
        boolean cancelled = handle.isCancelled();
        handle.cancel();
        if (cancelled) {
          throw new VoiceChannelException(
              VoiceChannelException.Reason.CANCELLED, "Speech playback was cancelled.", exception);
        }
        throw mapSpeechException(exception, "Speech synthesis failed.");
      }
    }

    @Override
    public void cancel() {
      handle.cancel();
    }

    @Override
    public void close() {
      if (!closed.compareAndSet(false, true)) {
        return;
      }
      if (key != null) {
        activeTurns.remove(key, handle);
      }
      try {
        session.close();
      } catch (RuntimeException ignored) {
        // Provider cleanup errors must not escape close().
      }
    }
  }

  private static final class ChatTurnCollector implements ActorChatStreamListener {
    private final StringBuilder buffer = new StringBuilder();
    private final AtomicReference<String> runId = new AtomicReference<>();
    private volatile String completedText;

    @Override
    public void onDelta(String text) {
      if (text != null) {
        buffer.append(text);
      }
    }

    @Override
    public void onComplete(String fullText, List<ActorTaskReference> jobReferences) {
      onComplete(fullText, jobReferences, null);
    }

    @Override
    public void onComplete(String fullText, List<ActorTaskReference> jobReferences, String runId) {
      this.completedText = fullText;
      this.runId.set(runId);
    }

    @Override
    public void onError(RuntimeException failure) {
      onError(failure, null);
    }

    @Override
    public void onError(RuntimeException failure, String runId) {
      this.runId.set(runId);
    }

    String fullText(String turnText) {
      if (completedText != null && !completedText.isBlank()) {
        return completedText;
      }
      if (turnText != null && !turnText.isBlank()) {
        return turnText;
      }
      return buffer.toString();
    }

    String runId() {
      return runId.get();
    }
  }

  private record TurnKey(Actor actor, String turnId) {}

  private static final class CancelHandle {
    private final AtomicBoolean cancelled = new AtomicBoolean(false);
    private final Runnable cancelAction;

    private CancelHandle(Runnable cancelAction) {
      this.cancelAction = cancelAction;
    }

    static CancelHandle forAction(Runnable action) {
      return new CancelHandle(action);
    }

    static CancelHandle forRecognition(SpeechRecognition.RecognitionSession session) {
      return new CancelHandle(session::cancel);
    }

    static CancelHandle forSynthesis(SpeechSynthesis.SynthesisSession session) {
      return new CancelHandle(session::cancel);
    }

    boolean isCancelled() {
      return cancelled.get();
    }

    void cancel() {
      if (cancelled.compareAndSet(false, true)) {
        try {
          cancelAction.run();
        } catch (RuntimeException ignored) {
          // Session may already be closed or cancelled.
        }
      }
    }
  }
}
