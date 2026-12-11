package org.zalava.assistant.voice.domain;

import java.time.Duration;
import java.util.Objects;

/** Bounded capture, streaming, timeout, and spoken-reply length settings for voice turns. */
public record VoiceChannelSettings(
    long maxInputBytes,
    long maxOutputBytes,
    Duration recognitionDeadline,
    Duration synthesisDeadline,
    int maxSpokenChars) {

  public static final long DEFAULT_MAX_INPUT_BYTES = 5L * 1024L * 1024L;
  public static final long DEFAULT_MAX_OUTPUT_BYTES = 10L * 1024L * 1024L;
  public static final Duration DEFAULT_RECOGNITION_DEADLINE = Duration.ofSeconds(30);
  public static final Duration DEFAULT_SYNTHESIS_DEADLINE = Duration.ofSeconds(30);
  public static final int DEFAULT_MAX_SPOKEN_CHARS = 600;

  public VoiceChannelSettings {
    if (maxInputBytes < 1) {
      throw new IllegalArgumentException("maxInputBytes must be positive");
    }
    if (maxOutputBytes < 1) {
      throw new IllegalArgumentException("maxOutputBytes must be positive");
    }
    Objects.requireNonNull(recognitionDeadline, "recognitionDeadline");
    if (recognitionDeadline.isNegative() || recognitionDeadline.isZero()) {
      throw new IllegalArgumentException("recognitionDeadline must be positive");
    }
    Objects.requireNonNull(synthesisDeadline, "synthesisDeadline");
    if (synthesisDeadline.isNegative() || synthesisDeadline.isZero()) {
      throw new IllegalArgumentException("synthesisDeadline must be positive");
    }
    if (maxSpokenChars < 40) {
      throw new IllegalArgumentException("maxSpokenChars must be at least 40");
    }
  }

  public static VoiceChannelSettings defaults() {
    return new VoiceChannelSettings(
        DEFAULT_MAX_INPUT_BYTES,
        DEFAULT_MAX_OUTPUT_BYTES,
        DEFAULT_RECOGNITION_DEADLINE,
        DEFAULT_SYNTHESIS_DEADLINE,
        DEFAULT_MAX_SPOKEN_CHARS);
  }
}
