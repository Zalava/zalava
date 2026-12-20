package org.zalava.assistant.voice.adapter.in.http;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpSession;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.List;
import java.util.function.BooleanSupplier;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.StreamingResponseBody;
import org.zalava.assistant.conversation.domain.ConversationReference;
import org.zalava.assistant.voice.application.port.in.VoiceChannelUseCases;
import org.zalava.assistant.voice.application.port.in.VoiceChannelUseCases.SynthesizedAudio;
import org.zalava.assistant.voice.domain.VoiceCapabilitiesStatus;
import org.zalava.assistant.voice.domain.VoiceChannelException;
import org.zalava.assistant.voice.domain.VoiceTranscriptResult;
import org.zalava.assistant.voice.domain.VoiceTurnResult;
import org.zalava.identity.accounts.domain.Actor;
import org.zalava.identity.accounts.security.AuthenticatedActorResolver;

/** Transport-only HTTP adapter for authenticated push-to-talk turns and streaming speech audio. */
@RestController
@RequestMapping("/chat/voice")
public final class VoiceChannelController {
  private static final int MAX_PLAYBACK_TEXT_LENGTH = 64_000;

  private final VoiceChannelUseCases useCases;
  private final AuthenticatedActorResolver actors;

  public VoiceChannelController(VoiceChannelUseCases useCases, AuthenticatedActorResolver actors) {
    this.useCases = useCases;
    this.actors = actors;
  }

  @GetMapping("/status")
  public VoiceStatusResponse status(Authentication authentication) {
    Actor actor = actors.actor(authentication);
    VoiceCapabilitiesStatus status = useCases.status(actor);
    return new VoiceStatusResponse(
        status.recognitionAvailable(),
        status.synthesisAvailable(),
        status.streamingSynthesis(),
        status.maxInputBytes(),
        status.acceptedInputMediaTypes(),
        status.outputMediaType());
  }

  @PostMapping(path = "/transcribe", produces = MediaType.APPLICATION_JSON_VALUE)
  public ResponseEntity<VoiceTranscriptResponse> transcribe(
      @RequestParam String conversationId,
      @RequestParam(required = false) String turnId,
      HttpServletRequest request,
      Authentication authentication)
      throws IOException {
    Actor actor = actors.actor(authentication);
    ConversationReference conversation = parseConversation(conversationId);
    BooleanSupplier active = sessionActive(request);
    byte[] audioBytes = readBounded(request.getInputStream(), useCases.maxRequestInputBytes());
    VoiceTranscriptResult result =
        useCases.transcribeAudio(
            actor, conversation, request.getContentType(), audioBytes, turnId, active);
    return ResponseEntity.ok()
        .cacheControl(CacheControl.noStore())
        .body(
            new VoiceTranscriptResponse(
                result.conversationId(),
                result.transcript(),
                result.synthesisAvailable(),
                result.outputMediaType()));
  }

  @PostMapping(path = "/turns", produces = MediaType.APPLICATION_JSON_VALUE)
  public VoiceTurnResponse submitTurn(
      @RequestParam String conversationId,
      @RequestParam(required = false) String turnId,
      HttpServletRequest request,
      Authentication authentication)
      throws IOException {
    Actor actor = actors.actor(authentication);
    ConversationReference conversation = parseConversation(conversationId);
    BooleanSupplier active = sessionActive(request);
    byte[] audioBytes = readBounded(request.getInputStream(), useCases.maxRequestInputBytes());
    VoiceTurnResult result =
        useCases.submitVoiceTurn(
            actor, conversation, request.getContentType(), audioBytes, turnId, active);
    return new VoiceTurnResponse(
        result.conversationId(),
        result.transcript(),
        result.replyText(),
        result.spokenText(),
        result.runId(),
        result.jobIds(),
        result.synthesisAvailable(),
        result.outputMediaType(),
        result.status().name());
  }

  @PostMapping(path = "/speak", consumes = MediaType.APPLICATION_JSON_VALUE)
  public ResponseEntity<StreamingResponseBody> speak(
      @RequestBody SpeakRequest body, HttpServletRequest request, Authentication authentication) {
    Actor actor = actors.actor(authentication);
    BooleanSupplier active = sessionActive(request);
    if (body == null || body.conversationId() == null || body.conversationId().isBlank()) {
      throw new VoiceChannelException(
          VoiceChannelException.Reason.CONVERSATION_NOT_FOUND, "Conversation not found.");
    }
    if (body.text() == null || body.text().isBlank()) {
      throw new VoiceChannelException(
          VoiceChannelException.Reason.INVALID_AUDIO, "There is no speakable reply text.");
    }
    if (body.text().length() > MAX_PLAYBACK_TEXT_LENGTH) {
      throw new VoiceChannelException(
          VoiceChannelException.Reason.LIMIT_EXCEEDED, "The reply is too long to play aloud.");
    }
    ConversationReference conversation = parseConversation(body.conversationId());
    SynthesizedAudio synthesized =
        useCases.synthesizeSpeech(actor, conversation, body.text(), body.turnId(), active);
    StreamingResponseBody stream =
        outputStream -> {
          try (synthesized) {
            synthesized.streamTo(outputStream, active);
          }
        };
    return ResponseEntity.ok()
        .contentType(MediaType.parseMediaType(synthesized.contentType()))
        .cacheControl(CacheControl.noStore().mustRevalidate())
        .header("Pragma", "no-cache")
        .body(stream);
  }

  @PostMapping("/cancel")
  public ResponseEntity<Void> cancel(
      @RequestBody(required = false) CancelRequest body, Authentication authentication) {
    Actor actor = actors.actor(authentication);
    String turnId = body == null ? null : body.turnId();
    useCases.cancel(actor, turnId);
    return ResponseEntity.noContent().cacheControl(CacheControl.noStore()).build();
  }

  @ExceptionHandler(VoiceChannelException.class)
  ResponseEntity<VoiceErrorResponse> handleVoiceFailure(VoiceChannelException exception) {
    HttpStatus status =
        switch (exception.reason()) {
          case SESSION_REVOKED -> HttpStatus.UNAUTHORIZED;
          case CONVERSATION_NOT_FOUND -> HttpStatus.NOT_FOUND;
          case CONVERSATION_READ_ONLY, CANCELLED -> HttpStatus.CONFLICT;
          case INVALID_AUDIO, UNSUPPORTED_FORMAT -> HttpStatus.BAD_REQUEST;
          case NO_SPEECH -> HttpStatus.UNPROCESSABLE_ENTITY;
          case LIMIT_EXCEEDED -> HttpStatus.PAYLOAD_TOO_LARGE;
          case RECOGNITION_UNAVAILABLE, SYNTHESIS_UNAVAILABLE, MODEL_NOT_CONFIGURED ->
              HttpStatus.SERVICE_UNAVAILABLE;
          case DEADLINE_EXCEEDED -> HttpStatus.GATEWAY_TIMEOUT;
          case PROVIDER_FAILED -> HttpStatus.BAD_GATEWAY;
        };
    return ResponseEntity.status(status)
        .cacheControl(CacheControl.noStore())
        .body(new VoiceErrorResponse(exception.reason().name(), exception.getMessage()));
  }

  private static ConversationReference parseConversation(String conversationId) {
    try {
      return new ConversationReference(conversationId);
    } catch (IllegalArgumentException exception) {
      throw new VoiceChannelException(
          VoiceChannelException.Reason.CONVERSATION_NOT_FOUND,
          "Conversation not found.",
          exception);
    }
  }

  private static byte[] readBounded(InputStream input, long maxBytes) throws IOException {
    ByteArrayOutputStream buffer = new ByteArrayOutputStream();
    byte[] chunk = new byte[8192];
    long total = 0;
    int read;
    while ((read = input.read(chunk)) != -1) {
      total += read;
      if (total > maxBytes) {
        throw new VoiceChannelException(
            VoiceChannelException.Reason.LIMIT_EXCEEDED,
            "Recorded audio exceeds the " + maxBytes + "-byte limit.");
      }
      buffer.write(chunk, 0, read);
    }
    return buffer.toByteArray();
  }

  private static BooleanSupplier sessionActive(HttpServletRequest request) {
    HttpSession session = request.getSession(false);
    return session == null ? () -> request.getRequestedSessionId() == null : sessionActive(session);
  }

  private static BooleanSupplier sessionActive(HttpSession session) {
    return () -> {
      try {
        session.getCreationTime();
        return true;
      } catch (IllegalStateException invalidated) {
        return false;
      }
    };
  }

  public record VoiceStatusResponse(
      boolean recognitionAvailable,
      boolean synthesisAvailable,
      boolean streamingSynthesis,
      long maxInputBytes,
      List<String> acceptedInputMediaTypes,
      String outputMediaType) {}

  public record VoiceTranscriptResponse(
      String conversationId,
      String transcript,
      boolean synthesisAvailable,
      String outputMediaType) {}

  public record VoiceTurnResponse(
      String conversationId,
      String transcript,
      String replyText,
      String spokenText,
      String runId,
      List<String> jobIds,
      boolean synthesisAvailable,
      String outputMediaType,
      String status) {}

  public record SpeakRequest(String conversationId, String text, String turnId) {}

  public record CancelRequest(String turnId) {}

  public record VoiceErrorResponse(String code, String message) {}
}
