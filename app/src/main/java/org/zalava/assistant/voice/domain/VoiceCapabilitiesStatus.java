package org.zalava.assistant.voice.domain;

import java.util.List;

/** Provider-neutral availability and negotiated media constraints for the browser voice UI. */
public record VoiceCapabilitiesStatus(
    boolean recognitionAvailable,
    boolean synthesisAvailable,
    boolean streamingSynthesis,
    long maxInputBytes,
    List<String> acceptedInputMediaTypes,
    String outputMediaType) {

  public VoiceCapabilitiesStatus {
    if (maxInputBytes < 0) {
      throw new IllegalArgumentException("maxInputBytes must not be negative");
    }
    acceptedInputMediaTypes =
        acceptedInputMediaTypes == null ? List.of() : List.copyOf(acceptedInputMediaTypes);
  }
}
