package org.zalava.assistant.voice.domain;

/** Result of transcribing one push-to-talk audio turn before streaming the chat response. */
public record VoiceTranscriptResult(
    String conversationId, String transcript, boolean synthesisAvailable, String outputMediaType) {}
