package org.zalava.assistant.voice.household.application;

import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Supplier;
import org.zalava.api.extensions.speech.SpeechAudioFormat;
import org.zalava.api.extensions.speech.SpeechException;
import org.zalava.api.extensions.speech.SpeechRecognition;
import org.zalava.api.extensions.speech.SpeechSynthesis;
import org.zalava.assistant.voice.domain.VoiceAudioNegotiator;
import org.zalava.assistant.voice.domain.VoiceChannelSettings;
import org.zalava.assistant.voice.household.application.HouseholdAuthenticator.RoomPrincipal;
import org.zalava.assistant.voice.household.application.port.out.HouseholdConversation;
import org.zalava.assistant.voice.household.domain.HouseholdCommand;
import org.zalava.assistant.voice.household.domain.HouseholdScope;
import org.zalava.modules.runtime.application.port.in.RuntimeQueries;

/** Room voice is deliberately independent of personal chat, memory, knowledge and approvals. */
public final class HouseholdVoice {
  public enum Language {
    EN,
    ES
  }

  private static final int MAX_WAV_BYTES = 44 + 32_000 * 21;
  private static final int MAX_REPLY_BYTES = 10 * 1024 * 1024;
  private final RoomProvisioning provisioning;
  private final HouseholdAuthenticator authenticator;
  private final HouseholdActionExecutor.ScopeLeases scopes;
  private final HouseholdActionExecutor actions;
  private final RuntimeQueries runtime;
  private final VoiceChannelSettings settings;
  private final Supplier<Language> languageSupplier;
  private final HouseholdConversation conversation;
  private final RoomTurnWindow turnWindow;

  public HouseholdVoice(
      RoomProvisioning provisioning,
      HouseholdAuthenticator authenticator,
      HouseholdActionExecutor.ScopeLeases scopes,
      HouseholdActionExecutor actions,
      RuntimeQueries runtime,
      VoiceChannelSettings settings,
      Language language) {
    this(
        provisioning,
        authenticator,
        scopes,
        actions,
        runtime,
        settings,
        () -> Objects.requireNonNull(language),
        null,
        null);
  }

  public HouseholdVoice(
      RoomProvisioning provisioning,
      HouseholdAuthenticator authenticator,
      HouseholdActionExecutor.ScopeLeases scopes,
      HouseholdActionExecutor actions,
      RuntimeQueries runtime,
      VoiceChannelSettings settings,
      Supplier<Language> languageSupplier) {
    this(
        provisioning,
        authenticator,
        scopes,
        actions,
        runtime,
        settings,
        languageSupplier,
        null,
        null);
  }

  public HouseholdVoice(
      RoomProvisioning provisioning,
      HouseholdAuthenticator authenticator,
      HouseholdActionExecutor.ScopeLeases scopes,
      HouseholdActionExecutor actions,
      RuntimeQueries runtime,
      VoiceChannelSettings settings,
      Supplier<Language> languageSupplier,
      HouseholdConversation conversation,
      RoomTurnWindow turnWindow) {
    this.provisioning = provisioning;
    this.authenticator = authenticator;
    this.scopes = scopes;
    this.actions = actions;
    this.runtime = runtime;
    this.settings = settings;
    this.languageSupplier = Objects.requireNonNull(languageSupplier);
    this.conversation = conversation;
    this.turnWindow = turnWindow;
  }

  public Optional<RoomPrincipal> authenticate(String room, String token) {
    return authenticator.authenticate(room, token);
  }

  public int inputLimit() {
    return (int) Math.min(MAX_WAV_BYTES, settings.maxInputBytes());
  }

  public boolean ready() {
    return runtime
            .findService(SpeechRecognition.CONTRACT)
            .map(s -> input(s.service()).isPresent())
            .orElse(false)
        && runtime
            .findService(SpeechSynthesis.CONTRACT)
            .map(s -> output(s.service()).isPresent())
            .orElse(false);
  }

  private Optional<SpeechAudioFormat> input(SpeechRecognition service) {
    return service.capabilities().formats().stream()
        .filter(
            f ->
                f.container().equals("wav")
                    && f.sampleRateHz() == 16000
                    && Set.of("pcm", "pcm_s16le").contains(f.codec()))
        .findFirst();
  }

  private Optional<SpeechAudioFormat> output(SpeechSynthesis service) {
    return VoiceAudioNegotiator.negotiateSynthesis(service.capabilities())
        .filter(f -> Set.of("wav", "mp3", "ogg").contains(f.container()));
  }

  public Reply turn(RoomPrincipal principal, byte[] wav) {
    if (wav.length > inputLimit() || !validWav(wav)) throw new InvalidAudio();
    var recognition = runtime.findService(SpeechRecognition.CONTRACT).orElseThrow().service();
    var synthesis = runtime.findService(SpeechSynthesis.CONTRACT).orElseThrow().service();
    var format = output(synthesis).orElseThrow();
    long limit = Math.min(inputLimit(), recognition.capabilities().maxBytes());
    if (wav.length > limit) throw new InvalidAudio();
    current(principal);
    String transcript;
    try (var session =
        recognition.open(
            new SpeechRecognition.Request(
                Set.of(input(recognition).orElseThrow()), limit, settings.recognitionDeadline()))) {
      session.acceptChunk(wav);
      transcript = session.endInput().text();
    } catch (SpeechException.NoSpeechException silence) {
      current(principal);
      throw silence;
    }
    String answer = answer(principal, transcript);
    current(principal);
    long max =
        Math.min(
            MAX_REPLY_BYTES,
            Math.min(settings.maxOutputBytes(), synthesis.capabilities().maxBytes()));
    var bytes = new ByteArrayOutputStream();
    try (var session =
        synthesis.open(
            new SpeechSynthesis.Request(format, answer, max, settings.synthesisDeadline()))) {
      byte[] chunk;
      while ((chunk = session.nextChunk()) != null) {
        if (chunk.length == 0 || chunk.length > max - bytes.size()) {
          session.cancel();
          throw new IllegalStateException("Invalid audio chunk");
        }
        bytes.writeBytes(chunk);
      }
      var completion = session.awaitCompletion();
      if (bytes.size() != completion.totalBytes() || !format.key().equals(completion.formatKey()))
        throw new IllegalStateException("Incomplete audio");
    }
    current(principal);
    return new Reply(VoiceAudioNegotiator.mediaTypeFor(format), bytes.toByteArray());
  }

  private String answer(RoomPrincipal principal, String transcript) {
    Language language = languageSupplier.get();
    var scope = current(principal);
    if (Set.of("hello", "hola").contains(HouseholdCommand.normalize(transcript)))
      return language == Language.ES ? "Hola. Te escucho." : "Hello. I'm listening.";
    String refusal =
        language == Language.ES
            ? "No puedo hacer eso desde esta sala. Usa tu cuenta personal."
            : "I can't do that from this room. Use your personal account.";
    var match = HouseholdCommand.resolve(scope, transcript);
    if (match.isPresent()) {
      var command = match.get();
      if (!provisioning.configured(command.rule())) return refusal;
      return switch (actions.execute(
          new HouseholdActionExecutor.Request(
              principal,
              command.rule().providerId(),
              command.rule().operation(),
              command.arguments()))) {
        case EXECUTED ->
            language == Language.ES ? "La solicitud se ha enviado." : "The request was sent.";
        case DENIED -> refusal;
        case FAILED ->
            language == Language.ES
                ? "No he podido enviar la solicitud."
                : "I couldn't send the request.";
        case UNKNOWN ->
            language == Language.ES
                ? "No puedo confirmar el resultado. Comprueba el estado antes de repetir la solicitud."
                : "I can't confirm the result. Check the status before trying again.";
      };
    }
    if (HouseholdCommand.isBareConfirmation(transcript)) return refusal;
    if (!scope.supportsConversation()) return refusal;
    if (conversation == null || !conversation.ready()) {
      return language == Language.ES
          ? "El asistente de voz no está disponible en este momento."
          : "The voice assistant is not available right now.";
    }
    String reply =
        conversation.reply(
            new HouseholdConversation.Request(principal, scope, transcript, language));
    current(principal);
    if (reply == null || reply.isBlank()) return refusal;
    if (turnWindow != null) {
      turnWindow.record(principal.roomId(), principal.revision(), transcript, reply);
    }
    return reply;
  }

  private HouseholdScope current(RoomPrincipal principal) {
    try (var lease = scopes.acquire(principal.roomId()).orElseThrow(Revoked::new)) {
      var scope = lease.value();
      if (!scope.roomId().equals(principal.roomId())
          || scope.revision() != principal.revision()
          || scope.status() != HouseholdScope.Status.ACTIVE) throw new Revoked();
      return scope;
    }
  }

  // The client sends exactly one canonical 16 kHz, mono, signed PCM16 WAV.
  private static boolean validWav(byte[] wav) {
    if (wav.length <= 44 || wav.length % 2 != 0) return false;
    var in = ByteBuffer.wrap(wav).order(ByteOrder.LITTLE_ENDIAN);
    return in.getInt() == 0x46464952
        && in.getInt() == wav.length - 8
        && in.getInt() == 0x45564157
        && in.getInt() == 0x20746d66
        && in.getInt() == 16
        && in.getShort() == 1
        && in.getShort() == 1
        && in.getInt() == 16000
        && in.getInt() == 32000
        && in.getShort() == 2
        && in.getShort() == 16
        && in.getInt() == 0x61746164
        && in.getInt() == wav.length - 44;
  }

  public record Reply(String mediaType, byte[] bytes) {}

  public static final class Revoked extends RuntimeException {}

  public static final class InvalidAudio extends RuntimeException {}
}
