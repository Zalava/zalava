package org.zalava.assistant.voice.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.atMost;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.zalava.api.ZalavaServiceDescriptor;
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
import org.zalava.assistant.voice.domain.VoiceChannelException;
import org.zalava.assistant.voice.domain.VoiceChannelSettings;
import org.zalava.identity.accounts.application.port.out.AccountStore;
import org.zalava.identity.accounts.domain.Account;
import org.zalava.identity.accounts.domain.AccountId;
import org.zalava.identity.accounts.domain.AccountRole;
import org.zalava.identity.accounts.domain.Actor;
import org.zalava.identity.channels.application.InvocationChannelContext;
import org.zalava.modules.runtime.application.port.in.RuntimeQueries;
import org.zalava.platform.observability.application.port.out.OperationalMetrics;
import org.zalava.tasks.domain.ActorTaskReference;

class DefaultVoiceChannelUseCasesTest {
  private static final SpeechAudioFormat WAV_16K =
      new SpeechAudioFormat("wav", "pcm_s16le", 16_000);
  private static final SpeechAudioFormat WAV_24K = new SpeechAudioFormat("wav", "pcm", 24_000);

  private RuntimeQueries runtime;
  private ActorChatCommands chatCommands;
  private ActorChatQueries chatQueries;
  private ConversationContinuation continuation;
  private ChatProviderStatus providerStatus;
  private AccountStore accounts;
  private DefaultVoiceChannelUseCases useCases;

  private Actor actor;
  private Account account;
  private ConversationReference conversation;

  @BeforeEach
  void setUp() {
    runtime = mock(RuntimeQueries.class);
    chatCommands = mock(ActorChatCommands.class);
    chatQueries = mock(ActorChatQueries.class);
    continuation = mock(ConversationContinuation.class);
    providerStatus = () -> true;
    accounts = mock(AccountStore.class);

    useCases =
        new DefaultVoiceChannelUseCases(
            runtime,
            chatCommands,
            chatQueries,
            continuation,
            providerStatus,
            accounts,
            new VoiceChannelSettings(
                64_000, 128_000, Duration.ofSeconds(5), Duration.ofSeconds(5), 240),
            text -> text.replace("secret-value", "[REDACTED]"));

    AccountId accountId = AccountId.newId();
    actor = new Actor(accountId);
    account =
        new Account(
            accountId,
            "alice",
            "hash",
            true,
            AccountRole.MEMBER,
            false,
            Instant.now(),
            Instant.now(),
            0L);
    conversation = ConversationReference.newReference();

    when(accounts.findById(accountId)).thenReturn(Optional.of(account));
    when(chatQueries.conversations(actor)).thenReturn(List.of(conversation));
  }

  @Test
  void speaksThePersistedReplyForThisRunInsteadOfIntermediateStreamText() {
    SpeechRecognition recognition = mock(SpeechRecognition.class);
    SpeechRecognition.RecognitionSession session = mock(SpeechRecognition.RecognitionSession.class);
    when(recognition.capabilities())
        .thenReturn(new SpeechCapabilities(Set.of(WAV_16K), false, 64_000));
    when(recognition.open(any())).thenReturn(session);
    when(session.endInput()).thenReturn(new SpeechRecognition.Transcript("enciende la luz"));
    when(runtime.findService(SpeechRecognition.CONTRACT))
        .thenReturn(
            Optional.of(
                new RuntimeQueries.LoadedZalavaService<>(
                    new ZalavaServiceDescriptor("speech-recognition", "speech-mod", "1"),
                    recognition)));
    when(chatCommands.streamChat(eq(actor), eq(conversation), any(), any()))
        .thenAnswer(
            invocation -> {
              var listener = invocation.getArgument(3, ActorChatStreamListener.class);
              listener.onComplete("Buscando. Luz encendida.", List.of(), "run-1");
              return new ActorChatTurn("Buscando. Luz encendida.", List.of());
            });
    when(chatQueries.history(actor, conversation))
        .thenReturn(
            List.of(
                new ChatMessage(
                    ChatMessage.Role.ASSISTANT, "Luz encendida. secret-value", List.of(), "run-1"),
                new ChatMessage(
                    ChatMessage.Role.ASSISTANT, "Otra respuesta.", List.of(), "run-2")));

    var result =
        useCases.submitVoiceTurn(
            actor, conversation, "audio/wav", new byte[] {1}, "turn-1", () -> true);

    assertThat(result.replyText()).isEqualTo("Luz encendida. [REDACTED]");
    assertThat(result.spokenText()).doesNotContain("secret-value").contains("Luz encendida.");
  }

  @Test
  void rejectsReadOnlyChannelConversationBeforeRunningSpeechRecognition() {
    SpeechRecognition recognition = mock(SpeechRecognition.class);
    when(runtime.findService(SpeechRecognition.CONTRACT))
        .thenReturn(
            Optional.of(
                new RuntimeQueries.LoadedZalavaService<>(
                    new ZalavaServiceDescriptor("speech-recognition", "speech-mod", "1"),
                    recognition)));
    doThrow(new IllegalStateException("Channel conversation is read-only"))
        .when(continuation)
        .requireWeb(actor, conversation);

    assertThatExceptionOfType(VoiceChannelException.class)
        .isThrownBy(
            () ->
                useCases.submitVoiceTurn(
                    actor,
                    conversation,
                    "audio/wav",
                    new byte[] {1, 2, 3},
                    "turn-readonly",
                    () -> true))
        .extracting(VoiceChannelException::reason)
        .isEqualTo(VoiceChannelException.Reason.CONVERSATION_READ_ONLY);

    verify(recognition, never()).open(any());
    verify(chatCommands, never()).streamChat(any(), any(), any(), any());
  }

  @Test
  void cancelsActiveRecognitionSessionWhenSessionExpiresMidCapture() {
    AtomicBoolean sessionActive = new AtomicBoolean(true);
    AtomicBoolean cancelled = new AtomicBoolean(false);
    AtomicBoolean closed = new AtomicBoolean(false);
    AtomicInteger chunksAccepted = new AtomicInteger();

    SpeechRecognition recognition =
        new SpeechRecognition() {
          @Override
          public SpeechCapabilities capabilities() {
            return new SpeechCapabilities(Set.of(WAV_16K), false, 64_000);
          }

          @Override
          public RecognitionSession open(Request request) {
            return new RecognitionSession() {
              @Override
              public void acceptChunk(byte[] chunk) {
                if (chunksAccepted.incrementAndGet() == 1) {
                  sessionActive.set(false);
                }
              }

              @Override
              public Transcript endInput() {
                return new Transcript("should not execute");
              }

              @Override
              public void cancel() {
                cancelled.set(true);
              }

              @Override
              public void close() {
                closed.set(true);
              }
            };
          }
        };

    when(runtime.findService(SpeechRecognition.CONTRACT))
        .thenReturn(
            Optional.of(
                new RuntimeQueries.LoadedZalavaService<>(
                    new ZalavaServiceDescriptor("speech-recognition", "speech-mod", "1"),
                    recognition)));

    byte[] twoChunks = new byte[20_000];
    assertThatExceptionOfType(VoiceChannelException.class)
        .isThrownBy(
            () ->
                useCases.submitVoiceTurn(
                    actor,
                    conversation,
                    "audio/wav",
                    twoChunks,
                    "turn-revoked",
                    sessionActive::get))
        .extracting(VoiceChannelException::reason)
        .isEqualTo(VoiceChannelException.Reason.SESSION_REVOKED);

    assertThat(cancelled).isTrue();
    assertThat(closed).isTrue();
    verify(chatCommands, never()).streamChat(any(), any(), any(), any());
  }

  @Test
  void cancelsStreamingSynthesisWhenCancelledOrSessionRevoked() throws Exception {
    AtomicBoolean cancelled = new AtomicBoolean(false);
    AtomicBoolean closed = new AtomicBoolean(false);
    AtomicInteger delivered = new AtomicInteger();
    AtomicBoolean sessionActive = new AtomicBoolean(true);

    SpeechSynthesis synthesis =
        new SpeechSynthesis() {
          @Override
          public SpeechCapabilities capabilities() {
            return new SpeechCapabilities(Set.of(WAV_24K), true, 64_000);
          }

          @Override
          public SynthesisSession open(Request request) {
            return new SynthesisSession() {
              @Override
              public byte[] nextChunk() {
                if (delivered.incrementAndGet() == 1) {
                  return "chunk-1".getBytes(StandardCharsets.UTF_8);
                }
                sessionActive.set(false);
                return "chunk-2".getBytes(StandardCharsets.UTF_8);
              }

              @Override
              public Completion awaitCompletion() {
                return new Completion(WAV_24K.key(), 14);
              }

              @Override
              public void cancel() {
                cancelled.set(true);
              }

              @Override
              public void close() {
                closed.set(true);
              }
            };
          }
        };

    when(runtime.findService(SpeechSynthesis.CONTRACT))
        .thenReturn(
            Optional.of(
                new RuntimeQueries.LoadedZalavaService<>(
                    new ZalavaServiceDescriptor("speech-synthesis", "speech-tts", "1"),
                    synthesis)));

    try (VoiceChannelUseCases.SynthesizedAudio audio =
        useCases.synthesizeSpeech(actor, conversation, "Hola", "turn-speak", sessionActive::get)) {
      ByteArrayOutputStream out = new ByteArrayOutputStream();
      assertThatExceptionOfType(VoiceChannelException.class)
          .isThrownBy(() -> audio.streamTo(out, sessionActive::get))
          .extracting(VoiceChannelException::reason)
          .isEqualTo(VoiceChannelException.Reason.SESSION_REVOKED);
      assertThat(out.toString(StandardCharsets.UTF_8)).isEqualTo("chunk-1");
    }

    assertThat(cancelled).isTrue();
    assertThat(closed).isTrue();
  }

  @Test
  void cancelsRecognitionWhenProviderReturnsTranscriptAfterCancellation() {
    SpeechRecognition recognition = mock(SpeechRecognition.class);
    var session = mock(SpeechRecognition.RecognitionSession.class);
    when(recognition.capabilities())
        .thenReturn(new SpeechCapabilities(Set.of(WAV_16K), false, 64_000));
    when(recognition.open(any())).thenReturn(session);
    when(session.endInput())
        .thenAnswer(
            invocation -> {
              useCases.cancel(actor, "turn-cancelled");
              return new SpeechRecognition.Transcript("enciende la luz");
            });
    when(runtime.findService(SpeechRecognition.CONTRACT))
        .thenReturn(
            Optional.of(
                new RuntimeQueries.LoadedZalavaService<>(
                    new ZalavaServiceDescriptor("speech-recognition", "speech-mod", "1"),
                    recognition)));

    assertThatExceptionOfType(VoiceChannelException.class)
        .isThrownBy(
            () ->
                useCases.submitVoiceTurn(
                    actor, conversation, "audio/wav", new byte[] {1}, "turn-cancelled", () -> true))
        .extracting(VoiceChannelException::reason)
        .isEqualTo(VoiceChannelException.Reason.CANCELLED);

    verify(session).cancel();
    verify(session).close();
    verify(chatCommands, never()).streamChat(any(), any(), any(), any());
  }

  @Test
  void reportsSynthesisDeadlineWhenTheProviderTimesOut() {
    SpeechSynthesis synthesis = mock(SpeechSynthesis.class);
    var session = mock(SpeechSynthesis.SynthesisSession.class);
    when(synthesis.capabilities())
        .thenReturn(new SpeechCapabilities(Set.of(WAV_24K), true, 64_000));
    when(synthesis.open(any())).thenReturn(session);
    when(session.nextChunk())
        .thenThrow(new SpeechException.DeadlineExceededException("Deadline expired"));
    when(runtime.findService(SpeechSynthesis.CONTRACT))
        .thenReturn(
            Optional.of(
                new RuntimeQueries.LoadedZalavaService<>(
                    new ZalavaServiceDescriptor("speech-synthesis", "speech-tts", "1"),
                    synthesis)));

    try (var audio =
        useCases.synthesizeSpeech(actor, conversation, "Hola", "turn-timeout", () -> true)) {
      assertThatExceptionOfType(VoiceChannelException.class)
          .isThrownBy(() -> audio.streamTo(new ByteArrayOutputStream(), () -> true))
          .extracting(VoiceChannelException::reason)
          .isEqualTo(VoiceChannelException.Reason.DEADLINE_EXCEEDED);
    }

    verify(session).cancel();
    verify(session).close();
  }

  @Test
  void failsClosedWhenSessionExpiresDuringPendingChatWork() {
    AtomicBoolean sessionActive = new AtomicBoolean(true);
    SpeechRecognition recognition =
        new SpeechRecognition() {
          @Override
          public SpeechCapabilities capabilities() {
            return new SpeechCapabilities(Set.of(WAV_16K), false, 64_000);
          }

          @Override
          public RecognitionSession open(Request request) {
            return new RecognitionSession() {
              @Override
              public void acceptChunk(byte[] chunk) {}

              @Override
              public Transcript endInput() {
                return new Transcript("enciende la luz");
              }

              @Override
              public void cancel() {}

              @Override
              public void close() {}
            };
          }
        };

    when(runtime.findService(SpeechRecognition.CONTRACT))
        .thenReturn(
            Optional.of(
                new RuntimeQueries.LoadedZalavaService<>(
                    new ZalavaServiceDescriptor("speech-recognition", "speech-mod", "1"),
                    recognition)));
    when(chatCommands.streamChat(eq(actor), eq(conversation), eq("enciende la luz"), any()))
        .thenAnswer(
            invocation -> {
              sessionActive.set(false);
              var listener = invocation.getArgument(3, ActorChatStreamListener.class);
              ActorTaskReference taskRef = ActorTaskReference.newReference();
              listener.onComplete("Luz encendida", List.of(taskRef), "run-1");
              return new ActorChatTurn("Luz encendida", List.of(taskRef));
            });

    assertThatExceptionOfType(VoiceChannelException.class)
        .isThrownBy(
            () ->
                useCases.submitVoiceTurn(
                    actor,
                    conversation,
                    "audio/wav",
                    new byte[] {1, 2, 3, 4},
                    "turn-chat-revoked",
                    sessionActive::get))
        .extracting(VoiceChannelException::reason)
        .isEqualTo(VoiceChannelException.Reason.SESSION_REVOKED);
  }

  @Test
  void reportsStatusAndFailsCleanlyWhenProvidersModelOrAudioBoundsAreMissing() {
    when(runtime.findService(SpeechRecognition.CONTRACT)).thenReturn(Optional.empty());
    when(runtime.findService(SpeechSynthesis.CONTRACT)).thenReturn(Optional.empty());

    var unavailableStatus = useCases.status(actor);
    assertThat(unavailableStatus.recognitionAvailable()).isFalse();
    assertThat(unavailableStatus.synthesisAvailable()).isFalse();
    assertThat(unavailableStatus.maxInputBytes()).isZero();
    assertThat(useCases.maxRequestInputBytes()).isEqualTo(64_000);

    DefaultVoiceChannelUseCases unconfiguredModel =
        new DefaultVoiceChannelUseCases(
            runtime,
            chatCommands,
            chatQueries,
            continuation,
            () -> false,
            accounts,
            VoiceChannelSettings.defaults(),
            text -> text);
    assertThatExceptionOfType(VoiceChannelException.class)
        .isThrownBy(
            () ->
                unconfiguredModel.submitVoiceTurn(
                    actor, conversation, "audio/wav", new byte[] {1}, null, () -> true))
        .extracting(VoiceChannelException::reason)
        .isEqualTo(VoiceChannelException.Reason.MODEL_NOT_CONFIGURED);

    assertThatExceptionOfType(VoiceChannelException.class)
        .isThrownBy(
            () ->
                useCases.submitVoiceTurn(
                    actor, conversation, "audio/wav", new byte[0], null, () -> true))
        .extracting(VoiceChannelException::reason)
        .isEqualTo(VoiceChannelException.Reason.INVALID_AUDIO);

    assertThatExceptionOfType(VoiceChannelException.class)
        .isThrownBy(
            () ->
                useCases.submitVoiceTurn(
                    actor, conversation, "audio/wav", new byte[] {1, 2}, null, () -> true))
        .extracting(VoiceChannelException::reason)
        .isEqualTo(VoiceChannelException.Reason.RECOGNITION_UNAVAILABLE);

    assertThatExceptionOfType(VoiceChannelException.class)
        .isThrownBy(() -> useCases.synthesizeSpeech(actor, conversation, "Hola", null, () -> true))
        .extracting(VoiceChannelException::reason)
        .isEqualTo(VoiceChannelException.Reason.SYNTHESIS_UNAVAILABLE);

    useCases.cancel(actor, null);
    useCases.cancel(actor, "missing-turn");
  }

  @Test
  void mapsSpeechExceptionsCancelsActiveTurnAndEnforcesSynthesisOutputBounds() throws Exception {
    SpeechRecognition failingOpen = mock(SpeechRecognition.class);
    when(failingOpen.capabilities())
        .thenReturn(new SpeechCapabilities(Set.of(WAV_16K), false, 100));
    when(runtime.findService(SpeechRecognition.CONTRACT))
        .thenReturn(
            Optional.of(
                new RuntimeQueries.LoadedZalavaService<>(
                    new ZalavaServiceDescriptor("speech-recognition", "speech-mod", "1"),
                    failingOpen)));

    doThrow(new SpeechException.DeadlineExceededException("Timed out"))
        .when(failingOpen)
        .open(any());
    assertThatExceptionOfType(VoiceChannelException.class)
        .isThrownBy(
            () ->
                useCases.submitVoiceTurn(
                    actor, conversation, "audio/wav", new byte[] {1, 2}, "t-dl", () -> true))
        .extracting(VoiceChannelException::reason)
        .isEqualTo(VoiceChannelException.Reason.DEADLINE_EXCEEDED);

    doThrow(new SpeechException.NoSpeechException()).when(failingOpen).open(any());
    assertThatExceptionOfType(VoiceChannelException.class)
        .isThrownBy(
            () ->
                useCases.submitVoiceTurn(
                    actor, conversation, "audio/wav", new byte[] {1, 2}, "t-nospeech", () -> true))
        .extracting(VoiceChannelException::reason)
        .isEqualTo(VoiceChannelException.Reason.NO_SPEECH);

    doThrow(new SpeechException.UnsupportedFormatException("Bad format"))
        .when(failingOpen)
        .open(any());
    assertThatExceptionOfType(VoiceChannelException.class)
        .isThrownBy(
            () ->
                useCases.submitVoiceTurn(
                    actor, conversation, "audio/wav", new byte[] {1, 2}, "t-fmt", () -> true))
        .extracting(VoiceChannelException::reason)
        .isEqualTo(VoiceChannelException.Reason.UNSUPPORTED_FORMAT);

    doThrow(new SpeechException.LimitExceededException("Too large")).when(failingOpen).open(any());
    assertThatExceptionOfType(VoiceChannelException.class)
        .isThrownBy(
            () ->
                useCases.submitVoiceTurn(
                    actor, conversation, "audio/wav", new byte[] {1, 2}, "t-lim", () -> true))
        .extracting(VoiceChannelException::reason)
        .isEqualTo(VoiceChannelException.Reason.LIMIT_EXCEEDED);

    doThrow(new SpeechException.ConfigurationException("Missing key"))
        .when(failingOpen)
        .open(any());
    assertThatExceptionOfType(VoiceChannelException.class)
        .isThrownBy(
            () ->
                useCases.submitVoiceTurn(
                    actor, conversation, "audio/wav", new byte[] {1, 2}, "t-cfg", () -> true))
        .extracting(VoiceChannelException::reason)
        .isEqualTo(VoiceChannelException.Reason.PROVIDER_FAILED);

    assertThatExceptionOfType(VoiceChannelException.class)
        .isThrownBy(
            () ->
                useCases.submitVoiceTurn(
                    actor, conversation, "audio/wav", new byte[200], "t-cap", () -> true))
        .extracting(VoiceChannelException::reason)
        .isEqualTo(VoiceChannelException.Reason.LIMIT_EXCEEDED);

    // Explicit cancel(actor, turnId) during synthesis cancels and closes idempotently.
    AtomicBoolean ttsCancelled = new AtomicBoolean(false);
    AtomicBoolean ttsClosed = new AtomicBoolean(false);
    SpeechSynthesis synthesis =
        new SpeechSynthesis() {
          @Override
          public SpeechCapabilities capabilities() {
            return new SpeechCapabilities(Set.of(WAV_24K), true, 16);
          }

          @Override
          public SynthesisSession open(Request request) {
            return new SynthesisSession() {
              private int step;

              @Override
              public byte[] nextChunk() {
                if (step++ == 0) {
                  return new byte[0];
                }
                return new byte[32];
              }

              @Override
              public Completion awaitCompletion() {
                return new Completion(WAV_24K.key(), 32);
              }

              @Override
              public void cancel() {
                ttsCancelled.set(true);
              }

              @Override
              public void close() {
                ttsClosed.set(true);
              }
            };
          }
        };
    when(runtime.findService(SpeechSynthesis.CONTRACT))
        .thenReturn(
            Optional.of(
                new RuntimeQueries.LoadedZalavaService<>(
                    new ZalavaServiceDescriptor("speech-synthesis", "speech-tts", "1"),
                    synthesis)));

    try (VoiceChannelUseCases.SynthesizedAudio audio =
        useCases.synthesizeSpeech(actor, conversation, "Hola mundo", "turn-cancel", () -> true)) {
      useCases.cancel(actor, "turn-cancel");
      assertThat(ttsCancelled).isTrue();
      assertThatExceptionOfType(VoiceChannelException.class)
          .isThrownBy(() -> audio.streamTo(new ByteArrayOutputStream(), () -> true))
          .extracting(VoiceChannelException::reason)
          .isEqualTo(VoiceChannelException.Reason.CANCELLED);
      audio.close();
      audio.close();
    }
    assertThat(ttsClosed).isTrue();

    // Blank text rejected and oversized output chunk rejected.
    assertThatExceptionOfType(VoiceChannelException.class)
        .isThrownBy(() -> useCases.synthesizeSpeech(actor, conversation, "   ", null, () -> true))
        .extracting(VoiceChannelException::reason)
        .isEqualTo(VoiceChannelException.Reason.INVALID_AUDIO);

    try (VoiceChannelUseCases.SynthesizedAudio oversized =
        useCases.synthesizeSpeech(actor, conversation, "Hola mundo", "turn-big", () -> true)) {
      assertThatExceptionOfType(VoiceChannelException.class)
          .isThrownBy(() -> oversized.streamTo(new ByteArrayOutputStream(), () -> true))
          .extracting(VoiceChannelException::reason)
          .isEqualTo(VoiceChannelException.Reason.LIMIT_EXCEEDED);
    }
  }

  @Test
  void throttlesAccountLookupsAcrossAudioChunksAndRecordsVoiceStageTimers() throws Exception {
    clearInvocations(accounts);
    when(accounts.findById(account.id())).thenReturn(Optional.of(account));
    SpeechRecognition recognition = mock(SpeechRecognition.class);
    SpeechRecognition.RecognitionSession recognitionSession =
        mock(SpeechRecognition.RecognitionSession.class);
    when(recognition.capabilities())
        .thenReturn(new SpeechCapabilities(Set.of(WAV_16K), false, 512_000));
    when(recognition.open(any())).thenReturn(recognitionSession);
    when(recognitionSession.endInput()).thenReturn(new SpeechRecognition.Transcript("hola"));
    when(runtime.findService(SpeechRecognition.CONTRACT))
        .thenReturn(
            Optional.of(
                new RuntimeQueries.LoadedZalavaService<>(
                    new ZalavaServiceDescriptor("speech-recognition", "speech-mod", "1"),
                    recognition)));
    SpeechSynthesis synthesis = mock(SpeechSynthesis.class);
    SpeechSynthesis.SynthesisSession synthesisSession =
        mock(SpeechSynthesis.SynthesisSession.class);
    when(synthesis.capabilities()).thenReturn(new SpeechCapabilities(Set.of(WAV_24K), true, 1024));
    when(synthesis.open(any())).thenReturn(synthesisSession);
    when(synthesisSession.nextChunk()).thenReturn(new byte[] {1, 2}, new byte[] {3, 4}, null);
    when(synthesisSession.awaitCompletion())
        .thenReturn(new SpeechSynthesis.Completion(WAV_24K.key(), 4));
    when(runtime.findService(SpeechSynthesis.CONTRACT))
        .thenReturn(
            Optional.of(
                new RuntimeQueries.LoadedZalavaService<>(
                    new ZalavaServiceDescriptor("speech-synthesis", "speech-tts", "1"),
                    synthesis)));
    when(chatCommands.streamChat(eq(actor), eq(conversation), eq("hola"), any()))
        .thenReturn(new ActorChatTurn("Hola.", List.of()));

    List<String> stages = new ArrayList<>();
    OperationalMetrics metrics =
        new OperationalMetrics() {
          @Override
          public void agentStage(String stage, long durationMillis) {
            stages.add(stage);
          }
        };
    DefaultVoiceChannelUseCases measured =
        new DefaultVoiceChannelUseCases(
            runtime,
            chatCommands,
            chatQueries,
            continuation,
            providerStatus,
            accounts,
            VoiceChannelSettings.defaults(),
            text -> text,
            metrics);

    measured.submitVoiceTurn(
        actor, conversation, "audio/wav", new byte[16 * 16_384], "turn-fast", () -> true);
    try (VoiceChannelUseCases.SynthesizedAudio audio =
        measured.synthesizeSpeech(actor, conversation, "Hola.", "turn-fast", () -> true)) {
      audio.streamTo(new ByteArrayOutputStream(), () -> true);
    }

    verify(accounts, atMost(7)).findById(account.id());
    assertThat(stages).containsExactly("voice_asr", "voice_tts_ttfa");
  }

  @Test
  void propagatesVoiceModeAndPrimaryLanguageDuringVoiceTurn() {
    when(accounts.findById(account.id())).thenReturn(Optional.of(account));
    when(runtime.findService(SpeechSynthesis.CONTRACT)).thenReturn(Optional.empty());
    when(runtime.findService(SpeechRecognition.CONTRACT))
        .thenReturn(
            Optional.of(
                new RuntimeQueries.LoadedZalavaService<>(
                    new ZalavaServiceDescriptor("speech-recognition", "speech-asr", "1"),
                    new SpeechRecognition() {
                      @Override
                      public SpeechCapabilities capabilities() {
                        return new SpeechCapabilities(Set.of(WAV_16K), false, 64_000);
                      }

                      @Override
                      public RecognitionSession open(Request request) {
                        return new RecognitionSession() {
                          @Override
                          public void acceptChunk(byte[] chunk) {}

                          @Override
                          public Transcript endInput() {
                            return new Transcript("Enciende la luz");
                          }

                          @Override
                          public void cancel() {}

                          @Override
                          public void close() {}
                        };
                      }
                    })));

    AtomicBoolean sawVoiceChannel = new AtomicBoolean(false);
    when(chatCommands.streamChat(eq(actor), eq(conversation), eq("Enciende la luz"), any()))
        .thenAnswer(
            invocation -> {
              sawVoiceChannel.set(InvocationChannelContext.isVoice());
              var listener = invocation.getArgument(3, ActorChatStreamListener.class);
              listener.onComplete("```json\n{\"ok\":true}\n```", List.of(), "run-lang-1");
              return new ActorChatTurn("```json\n{\"ok\":true}\n```", List.of());
            });

    DefaultVoiceChannelUseCases spanishVoiceUseCases =
        new DefaultVoiceChannelUseCases(
            runtime,
            chatCommands,
            chatQueries,
            continuation,
            providerStatus,
            accounts,
            VoiceChannelSettings.defaults(),
            text -> text,
            () -> "es");

    var result =
        spanishVoiceUseCases.submitVoiceTurn(
            actor, conversation, "audio/wav", new byte[] {1, 2, 3}, "turn-voice", () -> true);
    assertThat(sawVoiceChannel).isTrue();
    assertThat(InvocationChannelContext.isVoice()).isFalse();
    assertThat(result.spokenText()).isEqualTo("Consulta los detalles de la respuesta en pantalla.");
  }

  @Test
  void transcribesAudioChecksNoSpeechAndSupportsChatPhaseCancellation() throws Exception {
    SpeechRecognition recognition = mock(SpeechRecognition.class);
    SpeechRecognition.RecognitionSession session = mock(SpeechRecognition.RecognitionSession.class);
    when(recognition.capabilities())
        .thenReturn(new SpeechCapabilities(Set.of(WAV_16K), false, 64_000));
    when(recognition.open(any())).thenReturn(session);
    when(session.endInput()).thenReturn(new SpeechRecognition.Transcript("enciende la luz"));
    when(runtime.findService(SpeechRecognition.CONTRACT))
        .thenReturn(
            Optional.of(
                new RuntimeQueries.LoadedZalavaService<>(
                    new ZalavaServiceDescriptor("speech-recognition", "speech-mod", "1"),
                    recognition)));
    when(runtime.findService(SpeechSynthesis.CONTRACT)).thenReturn(Optional.empty());

    var transcribed =
        useCases.transcribeAudio(
            actor, conversation, "audio/wav", new byte[] {1, 2}, "turn-tr-1", () -> true);
    assertThat(transcribed.conversationId()).isEqualTo(conversation.value());
    assertThat(transcribed.transcript()).isEqualTo("enciende la luz");
    assertThat(transcribed.synthesisAvailable()).isFalse();
    assertThat(transcribed.outputMediaType()).isNull();
    verify(chatCommands, never()).streamChat(any(), any(), any(), any());

    when(session.endInput()).thenThrow(new SpeechException.NoSpeechException());
    assertThatExceptionOfType(VoiceChannelException.class)
        .isThrownBy(
            () ->
                useCases.transcribeAudio(
                    actor, conversation, "audio/wav", new byte[] {1}, "turn-tr-blank", () -> true))
        .extracting(VoiceChannelException::reason)
        .isEqualTo(VoiceChannelException.Reason.NO_SPEECH);

    AtomicBoolean chatCancelled = new AtomicBoolean(false);
    try (AutoCloseable ignored =
        useCases.registerChatCancellation(
            actor, "turn-chat-cancel", () -> chatCancelled.set(true))) {
      useCases.cancel(actor, "turn-chat-cancel");
    }
    assertThat(chatCancelled).isTrue();

    doReturn(new SpeechRecognition.Transcript("enciende")).when(session).endInput();
    when(chatCommands.streamChat(eq(actor), eq(conversation), eq("enciende"), any()))
        .thenAnswer(
            invocation -> {
              useCases.cancel(actor, "turn-submit-cancel");
              return new ActorChatTurn("ignored", List.of());
            });
    assertThatExceptionOfType(VoiceChannelException.class)
        .isThrownBy(
            () ->
                useCases.submitVoiceTurn(
                    actor,
                    conversation,
                    "audio/wav",
                    new byte[] {1},
                    "turn-submit-cancel",
                    () -> true))
        .extracting(VoiceChannelException::reason)
        .isEqualTo(VoiceChannelException.Reason.CANCELLED);
    assertThat(Thread.currentThread().isInterrupted()).isFalse();
  }
}
