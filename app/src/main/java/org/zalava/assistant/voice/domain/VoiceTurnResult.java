package org.zalava.assistant.voice.domain;

import java.util.List;
import java.util.Objects;

/**
 * Result of one completed push-to-talk turn, carrying both full chat evidence and spoken summary.
 */
public record VoiceTurnResult(
    String conversationId,
    String transcript,
    String replyText,
    String spokenText,
    String runId,
    List<String> jobIds,
    boolean synthesisAvailable,
    String outputMediaType,
    VoiceTurnStatus status) {

  public VoiceTurnResult {
    Objects.requireNonNull(conversationId, "conversationId");
    transcript = transcript == null ? "" : transcript;
    replyText = replyText == null ? "" : replyText;
    spokenText = spokenText == null ? "" : spokenText;
    jobIds = jobIds == null ? List.of() : List.copyOf(jobIds);
    Objects.requireNonNull(status, "status");
  }
}
