package org.zalava.assistant.voice.domain;

import java.util.Objects;

/** Framework-free domain failure raised by conversational voice channel operations. */
public final class VoiceChannelException extends RuntimeException {
  private final Reason reason;

  public VoiceChannelException(Reason reason, String message) {
    super(message);
    this.reason = Objects.requireNonNull(reason, "reason");
  }

  public VoiceChannelException(Reason reason, String message, Throwable cause) {
    super(message, cause);
    this.reason = Objects.requireNonNull(reason, "reason");
  }

  public Reason reason() {
    return reason;
  }

  public enum Reason {
    RECOGNITION_UNAVAILABLE,
    SYNTHESIS_UNAVAILABLE,
    MODEL_NOT_CONFIGURED,
    CONVERSATION_NOT_FOUND,
    CONVERSATION_READ_ONLY,
    SESSION_REVOKED,
    INVALID_AUDIO,
    UNSUPPORTED_FORMAT,
    LIMIT_EXCEEDED,
    NO_SPEECH,
    CANCELLED,
    DEADLINE_EXCEEDED,
    PROVIDER_FAILED
  }
}
