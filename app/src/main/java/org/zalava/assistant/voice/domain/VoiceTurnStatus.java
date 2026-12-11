package org.zalava.assistant.voice.domain;

/** Terminal status reported for one completed push-to-talk voice turn. */
public enum VoiceTurnStatus {
  COMPLETED,
  SYNTHESIS_UNAVAILABLE,
  CANCELLED
}
