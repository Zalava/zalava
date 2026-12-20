package org.zalava.assistant.voice.application.port.in;

import java.io.IOException;
import java.io.OutputStream;
import java.util.function.BooleanSupplier;
import org.zalava.assistant.conversation.domain.ConversationReference;
import org.zalava.assistant.voice.domain.VoiceCapabilitiesStatus;
import org.zalava.assistant.voice.domain.VoiceChannelSettings;
import org.zalava.assistant.voice.domain.VoiceTranscriptResult;
import org.zalava.assistant.voice.domain.VoiceTurnResult;
import org.zalava.identity.accounts.domain.Actor;

/** Application port for push-to-talk conversational voice turns and streaming playback. */
public interface VoiceChannelUseCases {

  default long maxRequestInputBytes() {
    return VoiceChannelSettings.DEFAULT_MAX_INPUT_BYTES;
  }

  VoiceCapabilitiesStatus status(Actor actor);

  default VoiceTranscriptResult transcribeAudio(
      Actor actor,
      ConversationReference conversation,
      String contentType,
      byte[] audioBytes,
      String turnId,
      BooleanSupplier sessionActive) {
    throw new UnsupportedOperationException("Audio transcription is unavailable.");
  }

  default AutoCloseable registerChatCancellation(Actor actor, String turnId, Runnable onCancel) {
    return () -> {};
  }

  VoiceTurnResult submitVoiceTurn(
      Actor actor,
      ConversationReference conversation,
      String contentType,
      byte[] audioBytes,
      String turnId,
      BooleanSupplier sessionActive);

  SynthesizedAudio synthesizeSpeech(
      Actor actor,
      ConversationReference conversation,
      String text,
      String turnId,
      BooleanSupplier sessionActive);

  void cancel(Actor actor, String turnId);

  /** Active streaming synthesis session bounded to one actor and conversation. */
  interface SynthesizedAudio extends AutoCloseable {

    String contentType();

    void streamTo(OutputStream output, BooleanSupplier sessionActive) throws IOException;

    void cancel();

    @Override
    void close();
  }
}
