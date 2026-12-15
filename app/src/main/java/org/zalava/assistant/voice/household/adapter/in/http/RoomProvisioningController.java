package org.zalava.assistant.voice.household.adapter.in.http;

import jakarta.servlet.http.HttpServletRequest;
import java.util.List;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import org.zalava.assistant.voice.household.application.RoomProvisioning;
import org.zalava.identity.accounts.security.AuthenticatedActorResolver;

@RestController
public final class RoomProvisioningController {
  private final RoomProvisioning provisioning;
  private final AuthenticatedActorResolver actors;

  public RoomProvisioningController(
      RoomProvisioning provisioning, AuthenticatedActorResolver actors) {
    this.provisioning = provisioning;
    this.actors = actors;
  }

  @PostMapping("/api/voice/rooms/issue")
  public ResponseEntity<Issued> issue(
      @RequestBody Issue input, Authentication auth, HttpServletRequest request) {
    if (!request.isSecure()) return ResponseEntity.status(HttpStatus.FORBIDDEN).build();
    var issued =
        provisioning.issue(actors.actor(auth), input.room(), input.revision(), input.commands());
    return ResponseEntity.ok()
        .cacheControl(CacheControl.noStore())
        .body(new Issued(input.room(), input.revision() + 1, issued.token()));
  }

  @GetMapping("/api/voice/rooms")
  public ResponseEntity<List<RoomProvisioning.Room>> rooms(
      Authentication auth, HttpServletRequest request) {
    if (!request.isSecure()) return ResponseEntity.status(HttpStatus.FORBIDDEN).build();
    return ResponseEntity.ok()
        .cacheControl(CacheControl.noStore())
        .body(provisioning.rooms(actors.actor(auth)));
  }

  @GetMapping("/api/voice/rooms/options")
  public ResponseEntity<List<RoomProvisioning.Option>> options(
      Authentication auth, HttpServletRequest request) {
    if (!request.isSecure()) return ResponseEntity.status(HttpStatus.FORBIDDEN).build();
    return ResponseEntity.ok()
        .cacheControl(CacheControl.noStore())
        .body(provisioning.options(actors.actor(auth)));
  }

  @PostMapping("/api/voice/rooms/revoke")
  public ResponseEntity<Void> revoke(
      @RequestBody Revoke input, Authentication auth, HttpServletRequest request) {
    if (!request.isSecure()) return ResponseEntity.status(HttpStatus.FORBIDDEN).build();
    provisioning.revoke(actors.actor(auth), input.room(), input.revision());
    return ResponseEntity.noContent().build();
  }

  @ExceptionHandler({
    RoomProvisioning.Conflict.class,
    RoomProvisioning.Forbidden.class,
    IllegalArgumentException.class
  })
  public ResponseEntity<Void> invalid(RuntimeException failure) {
    if (failure instanceof RoomProvisioning.Forbidden)
      return ResponseEntity.status(HttpStatus.FORBIDDEN).build();
    if (failure instanceof RoomProvisioning.Conflict)
      return ResponseEntity.status(HttpStatus.CONFLICT).build();
    return ResponseEntity.badRequest().build();
  }

  public record Issue(String room, long revision, List<String> commands) {}

  public record Revoke(String room, long revision) {}

  public record Issued(String room, long revision, String token) {
    @Override
    public String toString() {
      return "Issued[redacted]";
    }
  }
}
