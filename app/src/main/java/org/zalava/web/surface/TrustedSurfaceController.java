package org.zalava.web.surface;

import java.util.List;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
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

  private final ModuleConfigurationSurfaceService configSurfaceService;
  private final ManagementSurfaceService managementSurfaceService;
  private final ProgressiveManagementSurfaceService progressiveSurfaceService;
  private final ModuleDeclarativeSurfaceService moduleDeclarativeSurfaceService;
  private final AuthenticatedActorResolver actors;

  public TrustedSurfaceController(
      ModuleConfigurationSurfaceService configSurfaceService,
      ManagementSurfaceService managementSurfaceService,
      ProgressiveManagementSurfaceService progressiveSurfaceService,
      ModuleDeclarativeSurfaceService moduleDeclarativeSurfaceService,
      AuthenticatedActorResolver actors) {
    this.configSurfaceService = configSurfaceService;
    this.managementSurfaceService = managementSurfaceService;
    this.progressiveSurfaceService = progressiveSurfaceService;
    this.moduleDeclarativeSurfaceService = moduleDeclarativeSurfaceService;
    this.actors = actors;
  }

  @GetMapping("/catalog")
  public Map<String, Object> catalog(Authentication authentication) {
    AccountRole role = actors.role(authentication);
    List<A2uiProtocol.SurfaceDescriptor> surfaces =
        managementSurfaceService.discover(actors.actor(authentication), role);
    return Map.of(
        "protocolVersion", A2uiProtocol.PROTOCOL_VERSION,
        "catalogId", A2uiProtocol.CATALOG_ID,
        "surfaces", surfaces);
  }

  @GetMapping("/module-catalog")
  public List<A2uiProtocol.SurfaceDescriptor> moduleCatalog(Authentication authentication) {
    return moduleDeclarativeSurfaceService.discoverForActor(
        actors.actor(authentication), actors.role(authentication));
  }

  @GetMapping("/modules")
  public A2uiProtocol.SurfaceEnvelope moduleList(Authentication authentication) {
    Actor actor = actors.actor(authentication);
    AccountRole role = actors.role(authentication);
    try {
      return managementSurfaceService.loadModuleList(actor, role);
    } catch (ModuleConfigurationSurfaceService.ForbiddenSurfaceAccessException forbidden) {
      throw new ResponseStatusException(HttpStatus.FORBIDDEN, forbidden.getMessage());
    }
  }

  @GetMapping("/modules/{moduleId}/configuration")
  public A2uiProtocol.SurfaceEnvelope moduleConfiguration(
      @PathVariable String moduleId, Authentication authentication) {
    Actor actor = actors.actor(authentication);
    AccountRole role = actors.role(authentication);
    try {
      return configSurfaceService.load(actor, role, moduleId);
    } catch (ModuleConfigurationSurfaceService.ForbiddenSurfaceAccessException forbidden) {
      throw new ResponseStatusException(HttpStatus.FORBIDDEN, forbidden.getMessage());
    } catch (ModuleConfigurationSurfaceService.ModuleNotFoundException missing) {
      throw new ResponseStatusException(HttpStatus.NOT_FOUND, missing.getMessage());
    }
  }

  @GetMapping("/permissions")
  public A2uiProtocol.SurfaceEnvelope rolePermissions(
      @RequestParam(name = "moduleId", required = false, defaultValue = "") String moduleId,
      @RequestParam(name = "subject", required = false, defaultValue = "member") String subject,
      Authentication authentication) {
    Actor actor = actors.actor(authentication);
    AccountRole role = actors.role(authentication);
    try {
      return managementSurfaceService.loadRolePermissions(actor, role, moduleId, subject);
    } catch (ModuleConfigurationSurfaceService.ForbiddenSurfaceAccessException forbidden) {
      throw new ResponseStatusException(HttpStatus.FORBIDDEN, forbidden.getMessage());
    } catch (ModuleConfigurationSurfaceService.ModuleNotFoundException missing) {
      throw new ResponseStatusException(HttpStatus.NOT_FOUND, missing.getMessage());
    }
  }

  @GetMapping("/accounts")
  public A2uiProtocol.SurfaceEnvelope accounts(Authentication authentication) {
    Actor actor = actors.actor(authentication);
    AccountRole role = actors.role(authentication);
    try {
      return progressiveSurfaceService.loadAccounts(actor, role);
    } catch (ModuleConfigurationSurfaceService.ForbiddenSurfaceAccessException forbidden) {
      throw new ResponseStatusException(HttpStatus.FORBIDDEN, forbidden.getMessage());
    }
  }

  @GetMapping("/jobs")
  public A2uiProtocol.SurfaceEnvelope jobs(Authentication authentication) {
    Actor actor = actors.actor(authentication);
    return progressiveSurfaceService.loadJobsOverview(actor);
  }

  @GetMapping("/modules/{moduleId}/declared/{surfaceId}")
  public A2uiProtocol.SurfaceEnvelope moduleDeclaredSurface(
      @PathVariable String moduleId,
      @PathVariable String surfaceId,
      Authentication authentication) {
    Actor actor = actors.actor(authentication);
    AccountRole role = actors.role(authentication);
    try {
      return moduleDeclarativeSurfaceService.load(actor, role, moduleId, surfaceId);
    } catch (ModuleConfigurationSurfaceService.ForbiddenSurfaceAccessException forbidden) {
      throw new ResponseStatusException(HttpStatus.FORBIDDEN, forbidden.getMessage());
    } catch (ModuleConfigurationSurfaceService.ModuleNotFoundException missing) {
      throw new ResponseStatusException(HttpStatus.NOT_FOUND, missing.getMessage());
    }
  }

  @GetMapping("/operations")
  public A2uiProtocol.SurfaceEnvelope operations(Authentication authentication) {
    Actor actor = actors.actor(authentication);
    AccountRole role = actors.role(authentication);
    try {
      return progressiveSurfaceService.loadOperationsOverview(actor, role);
    } catch (ModuleConfigurationSurfaceService.ForbiddenSurfaceAccessException forbidden) {
      throw new ResponseStatusException(HttpStatus.FORBIDDEN, forbidden.getMessage());
    }
  }

  @PostMapping("/actions")
  public ResponseEntity<Object> submitAction(
      @RequestBody ModuleConfigurationSurfaceService.ActionSubmission submission,
      Authentication authentication) {
    Actor actor = actors.actor(authentication);
    AccountRole role = actors.role(authentication);
    try {
      A2uiProtocol.ActionType actionType =
          submission == null ? null : A2uiProtocol.ActionType.fromWireValue(submission.actionId());
      if (actionType == null) {
        throw new ModuleConfigurationSurfaceService.RejectedTokenException(
            TrustedSurfaceRegistry.RejectionReason.ACTION_MISMATCH);
      }
      ModuleConfigurationSurfaceService.ActionOutcome outcome =
          switch (actionType) {
            case SAVE_MODULE_CONFIGURATION -> configSurfaceService.submit(actor, role, submission);
            case DISCARD_MODULE_CONFIGURATION ->
                configSurfaceService.discardCandidate(actor, role, submission);
            case MODULE_LIFECYCLE ->
                managementSurfaceService.submitLifecycle(actor, role, submission);
            case SAVE_PERMISSIONS ->
                managementSurfaceService.submitPermissions(actor, role, submission);
            case UPDATE_TOOL_ACCESS ->
                managementSurfaceService.submitToolAccess(actor, role, submission);
            case UPDATE_TOOL_CONFIRMATION ->
                managementSurfaceService.submitToolConfirmation(actor, role, submission);
            case UPDATE_PAGE_ACCESS ->
                managementSurfaceService.submitPageAccess(actor, role, submission);
            case UPDATE_ACCOUNT_STATUS ->
                progressiveSurfaceService.submitAccountStatus(actor, role, submission);
            case UPDATE_ACCOUNT_ROLE ->
                progressiveSurfaceService.submitAccountRole(actor, role, submission);
            case RESET_ACCOUNT_PASSWORD ->
                progressiveSurfaceService.submitAccountPasswordReset(actor, role, submission);
            case MODULE_DECLARATIVE_ACTION ->
                moduleDeclarativeSurfaceService.submitAction(actor, role, submission);
          };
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

  @PostMapping("/module-actions")
  public ResponseEntity<Object> submitModuleAction(
      @RequestBody ModuleConfigurationSurfaceService.ActionSubmission submission,
      Authentication authentication) {
    if (A2uiProtocol.ActionType.fromWireValue(submission.actionId())
        != A2uiProtocol.ActionType.MODULE_DECLARATIVE_ACTION) {
      return ResponseEntity.badRequest().body(Map.of("error", "Expected a module surface action."));
    }
    return submitAction(submission, authentication);
  }
}
