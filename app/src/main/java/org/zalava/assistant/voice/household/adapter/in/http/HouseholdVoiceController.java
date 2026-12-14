package org.zalava.assistant.voice.household.adapter.in.http;

import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.util.Arrays;
import java.util.Optional;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;
import org.zalava.api.extensions.speech.SpeechException;
import org.zalava.assistant.voice.household.application.HouseholdAuthenticator.RoomPrincipal;
import org.zalava.assistant.voice.household.application.HouseholdVoice;

@RestController
public final class HouseholdVoiceController {
  private static final System.Logger LOG =
      System.getLogger(HouseholdVoiceController.class.getName());
  static final String STATUS = "/api/voice/room/status";
  static final String TURN = "/api/voice/room/turn";
  private static final String BEARER = "Bearer ";
  private final HouseholdVoice voice;

  public HouseholdVoiceController(HouseholdVoice voice) {
    this.voice = voice;
  }

  @GetMapping(STATUS)
  public ResponseEntity<Void> status(HttpServletRequest request) {
    if (principal(request).isEmpty()) return empty(HttpStatus.UNAUTHORIZED);
    return empty(voice.ready() ? HttpStatus.NO_CONTENT : HttpStatus.SERVICE_UNAVAILABLE);
  }

  @PostMapping(path = TURN, consumes = "audio/wav")
  public ResponseEntity<byte[]> turn(HttpServletRequest request) throws IOException {
    var principal = principal(request);
    if (principal.isEmpty()) return empty(HttpStatus.UNAUTHORIZED);
    int max = voice.inputLimit();
    if (request.getContentLengthLong() > max) return empty(HttpStatus.PAYLOAD_TOO_LARGE);
    byte[] audio = request.getInputStream().readNBytes(max + 1);
    try {
      if (audio.length > max) return empty(HttpStatus.PAYLOAD_TOO_LARGE);
      var reply = voice.turn(principal.get(), audio);
      return ResponseEntity.ok()
          .cacheControl(CacheControl.noStore())
          .contentType(MediaType.parseMediaType(reply.mediaType()))
          .body(reply.bytes());
    } finally {
      Arrays.fill(audio, (byte) 0);
    }
  }

  private Optional<RoomPrincipal> principal(HttpServletRequest request) {
    if (!request.isSecure()
        || request.getQueryString() != null
        || request.getHeader("Cookie") != null) return Optional.empty();
    String room = single(request, "X-Zalava-Room");
    String auth = single(request, "Authorization");
    if (room == null
        || !room.matches("[a-z0-9][a-z0-9_-]{0,62}")
        || auth == null
        || !auth.startsWith(BEARER)) return Optional.empty();
    return voice.authenticate(room, auth.substring(BEARER.length()));
  }

  private static String single(HttpServletRequest request, String name) {
    var headers = request.getHeaders(name);
    if (!headers.hasMoreElements()) return null;
    String value = headers.nextElement();
    return headers.hasMoreElements() ? null : value;
  }

  @ExceptionHandler(RuntimeException.class)
  public ResponseEntity<Void> failure(RuntimeException failure) {
    if (failure instanceof SpeechException.NoSpeechException) return empty(HttpStatus.NO_CONTENT);
    if (failure instanceof HouseholdVoice.Revoked) return empty(HttpStatus.UNAUTHORIZED);
    if (failure instanceof HouseholdVoice.InvalidAudio) return empty(HttpStatus.BAD_REQUEST);
    LOG.log(
        System.Logger.Level.WARNING,
        "Room voice request failed with {0}",
        failure.getClass().getName());
    return empty(HttpStatus.SERVICE_UNAVAILABLE);
  }

  private static <T> ResponseEntity<T> empty(HttpStatus status) {
    return ResponseEntity.status(status).cacheControl(CacheControl.noStore()).build();
  }
}
