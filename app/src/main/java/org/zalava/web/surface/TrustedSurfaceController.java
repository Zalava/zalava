package org.zalava.web.surface;

import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;
import org.zalava.identity.accounts.domain.AccountRole;
import org.zalava.identity.accounts.domain.Actor;
import org.zalava.identity.accounts.security.AuthenticatedActorResolver;

/**
 * Transport-only REST adapter for actor-scoped, CSRF-protected trusted A2UI Protocol 1.0 surfaces.
 */
@RestController
@RequestMapping("/api/surfaces")
public final class TrustedSurfaceController {

  private final ModuleConfigurationSurfaceService surfaceService;
  private final AuthenticatedActorResolver actors;

  public TrustedSurfaceController(
      ModuleConfigurationSurfaceService surfaceService, AuthenticatedActorResolver actors) {
    this.surfaceService = surfaceService;
    this.actors = actors;
  }

  @GetMapping("/modules/{moduleId}/configuration")
  public A2uiProtocol.SurfaceEnvelope moduleConfiguration(
      @PathVariable String moduleId, Authentication authentication) {
    Actor actor = actors.actor(authentication);
    AccountRole role = actors.role(authentication);
    try {
      return surfaceService.load(actor, role, moduleId);
    } catch (ModuleConfigurationSurfaceService.ForbiddenSurfaceAccessException forbidden) {
      throw new ResponseStatusException(HttpStatus.FORBIDDEN, forbidden.getMessage());
    } catch (ModuleConfigurationSurfaceService.ModuleNotFoundException missing) {
      throw new ResponseStatusException(HttpStatus.NOT_FOUND, missing.getMessage());
    }
  }

  @PostMapping("/actions")
  public ResponseEntity<Object> submitAction(
      @RequestBody ModuleConfigurationSurfaceService.ActionSubmission submission,
      Authentication authentication) {
    Actor actor = actors.actor(authentication);
    AccountRole role = actors.role(authentication);
    try {
      ModuleConfigurationSurfaceService.ActionOutcome outcome =
          surfaceService.submit(actor, role, submission);
      if (outcome.status()
          == ModuleConfigurationSurfaceService.SubmissionStatus.VALIDATION_FAILED) {
        return ResponseEntity.badRequest().body(outcome);
      }
      return ResponseEntity.ok(outcome);
    } catch (ModuleConfigurationSurfaceService.ForbiddenSurfaceAccessException forbidden) {
      return ResponseEntity.status(HttpStatus.FORBIDDEN)
          .body(Map.of("error", forbidden.getMessage()));
    } catch (ModuleConfigurationSurfaceService.ModuleNotFoundException missing) {
      return ResponseEntity.status(HttpStatus.NOT_FOUND)
          .body(Map.of("error", missing.getMessage()));
    } catch (ModuleConfigurationSurfaceService.InvalidSubmissionException invalid) {
      return ResponseEntity.badRequest()
          .body(Map.of("error", invalid.getMessage(), "fieldErrors", invalid.fieldErrors()));
    } catch (ModuleConfigurationSurfaceService.RejectedTokenException rejected) {
      HttpStatus status =
          rejected.reason() == TrustedSurfaceRegistry.RejectionReason.ACTOR_MISMATCH
              ? HttpStatus.FORBIDDEN
              : HttpStatus.CONFLICT;
      return ResponseEntity.status(status)
          .body(
              Map.of(
                  "error",
                  "This form session has expired or is no longer valid. Reload the form and try again.",
                  "reason",
                  rejected.reason().name()));
    }
  }
}
