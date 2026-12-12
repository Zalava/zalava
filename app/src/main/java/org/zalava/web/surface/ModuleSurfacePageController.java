package org.zalava.web.surface;

import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.server.ResponseStatusException;
import org.zalava.identity.accounts.domain.AccountRole;
import org.zalava.identity.accounts.domain.Actor;
import org.zalava.identity.accounts.security.AuthenticatedActorResolver;

/**
 * Transport-only controller hosting direct JTE management pages backed by Zalava's shared React +
 * A2UI 1.0 surface bundle. Works with no LLM provider configured and preserves classic pages as
 * fallbacks.
 */
@Controller
public final class ModuleSurfacePageController {

  private final ModuleConfigurationSurfaceService configSurfaceService;
  private final ManagementSurfaceService managementSurfaceService;
  private final ProgressiveManagementSurfaceService progressiveSurfaceService;
  private final ModuleDeclarativeSurfaceService moduleDeclarativeSurfaceService;
  private final AuthenticatedActorResolver actors;

  public ModuleSurfacePageController(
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

  @GetMapping("/modules/surface")
  public String moduleListSurface(Authentication authentication, Model model) {
    Actor actor = actors.actor(authentication);
    AccountRole role = actors.role(authentication);
    try {
      managementSurfaceService.loadModuleList(actor, role);
    } catch (ModuleConfigurationSurfaceService.ForbiddenSurfaceAccessException forbidden) {
      throw new ResponseStatusException(HttpStatus.FORBIDDEN, forbidden.getMessage());
    }
    model.addAttribute("pageTitle", "Modules — Zalava");
    model.addAttribute("activePage", "modules");
    model.addAttribute("surfaceKind", A2uiProtocol.SurfaceKind.MODULE_LIST.wireValue());
    model.addAttribute("moduleId", "");
    model.addAttribute("fallbackUrl", A2uiProtocol.SurfaceKind.MODULE_LIST.fallbackPath());
    model.addAttribute("fallbackLabel", "Open classic modules page");
    return "ui/surface-host";
  }

  @GetMapping("/modules/{moduleId}/configure-surface")
  public String configureSurface(
      @PathVariable String moduleId, Authentication authentication, Model model) {
    Actor actor = actors.actor(authentication);
    AccountRole role = actors.role(authentication);
    try {
      configSurfaceService.load(actor, role, moduleId);
    } catch (ModuleConfigurationSurfaceService.ForbiddenSurfaceAccessException forbidden) {
      throw new ResponseStatusException(HttpStatus.FORBIDDEN, forbidden.getMessage());
    } catch (ModuleConfigurationSurfaceService.ModuleNotFoundException missing) {
      throw new ResponseStatusException(HttpStatus.NOT_FOUND, missing.getMessage());
    }
    model.addAttribute("moduleId", moduleId);
    return "ui/module-config-surface";
  }

  @GetMapping("/zalava/accounts/permissions/surface")
  public String rolePermissionsSurface(
      @RequestParam(name = "moduleId", required = false, defaultValue = "") String moduleId,
      @RequestParam(name = "subject", required = false, defaultValue = "member") String subject,
      Authentication authentication,
      Model model) {
    Actor actor = actors.actor(authentication);
    AccountRole role = actors.role(authentication);
    try {
      managementSurfaceService.loadRolePermissions(actor, role, moduleId, subject);
    } catch (ModuleConfigurationSurfaceService.ForbiddenSurfaceAccessException forbidden) {
      throw new ResponseStatusException(HttpStatus.FORBIDDEN, forbidden.getMessage());
    } catch (ModuleConfigurationSurfaceService.ModuleNotFoundException missing) {
      throw new ResponseStatusException(HttpStatus.NOT_FOUND, missing.getMessage());
    }
    model.addAttribute("pageTitle", "Permissions — Zalava");
    model.addAttribute("activePage", "settings");
    model.addAttribute("surfaceKind", A2uiProtocol.SurfaceKind.ROLE_PERMISSIONS.wireValue());
    model.addAttribute("moduleId", moduleId);
    model.addAttribute("fallbackUrl", A2uiProtocol.SurfaceKind.ROLE_PERMISSIONS.fallbackPath());
    model.addAttribute("fallbackLabel", "Open permissions page");
    return "ui/surface-host";
  }

  @GetMapping("/zalava/accounts/surface")
  public String accountsSurface(Authentication authentication, Model model) {
    Actor actor = actors.actor(authentication);
    AccountRole role = actors.role(authentication);
    try {
      progressiveSurfaceService.loadAccounts(actor, role);
    } catch (ModuleConfigurationSurfaceService.ForbiddenSurfaceAccessException forbidden) {
      throw new ResponseStatusException(HttpStatus.FORBIDDEN, forbidden.getMessage());
    }
    model.addAttribute("pageTitle", "Accounts — Zalava");
    model.addAttribute("activePage", "settings");
    model.addAttribute("surfaceKind", A2uiProtocol.SurfaceKind.ACCOUNTS.wireValue());
    model.addAttribute("moduleId", "");
    model.addAttribute("fallbackUrl", A2uiProtocol.SurfaceKind.ACCOUNTS.fallbackPath());
    model.addAttribute("fallbackLabel", "Open classic accounts page");
    return "ui/surface-host";
  }

  @GetMapping("/jobs/surface")
  public String jobsSurface(Authentication authentication, Model model) {
    Actor actor = actors.actor(authentication);
    progressiveSurfaceService.loadJobsOverview(actor);
    model.addAttribute("pageTitle", "Jobs — Zalava");
    model.addAttribute("activePage", "jobs");
    model.addAttribute("surfaceKind", A2uiProtocol.SurfaceKind.JOBS_OVERVIEW.wireValue());
    model.addAttribute("moduleId", "");
    model.addAttribute("fallbackUrl", A2uiProtocol.SurfaceKind.JOBS_OVERVIEW.fallbackPath());
    model.addAttribute("fallbackLabel", "Open classic jobs page");
    return "ui/surface-host";
  }

  @GetMapping("/monitoring/surface")
  public String operationsSurface(Authentication authentication, Model model) {
    Actor actor = actors.actor(authentication);
    AccountRole role = actors.role(authentication);
    try {
      progressiveSurfaceService.loadOperationsOverview(actor, role);
    } catch (ModuleConfigurationSurfaceService.ForbiddenSurfaceAccessException forbidden) {
      throw new ResponseStatusException(HttpStatus.FORBIDDEN, forbidden.getMessage());
    }
    model.addAttribute("pageTitle", "Operations — Zalava");
    model.addAttribute("activePage", "monitoring");
    model.addAttribute("surfaceKind", A2uiProtocol.SurfaceKind.OPERATIONS_OVERVIEW.wireValue());
    model.addAttribute("moduleId", "");
    model.addAttribute("fallbackUrl", A2uiProtocol.SurfaceKind.OPERATIONS_OVERVIEW.fallbackPath());
    model.addAttribute("fallbackLabel", "Open classic monitoring page");
    return "ui/surface-host";
  }

  @GetMapping("/modules/{moduleId}/surfaces/{surfaceId}")
  public String moduleDeclarativeSurface(
      @PathVariable String moduleId,
      @PathVariable String surfaceId,
      Authentication authentication,
      Model model) {
    Actor actor = actors.actor(authentication);
    AccountRole role = actors.role(authentication);
    try {
      moduleDeclarativeSurfaceService.load(actor, role, moduleId, surfaceId);
    } catch (ModuleConfigurationSurfaceService.ForbiddenSurfaceAccessException forbidden) {
      throw new ResponseStatusException(HttpStatus.FORBIDDEN, forbidden.getMessage());
    } catch (ModuleConfigurationSurfaceService.ModuleNotFoundException missing) {
      throw new ResponseStatusException(HttpStatus.NOT_FOUND, missing.getMessage());
    }
    model.addAttribute("pageTitle", moduleId + " surface — Zalava");
    model.addAttribute("activePage", "modules");
    model.addAttribute("surfaceKind", A2uiProtocol.SurfaceKind.MODULE_DECLARATIVE.wireValue());
    model.addAttribute("moduleId", moduleId + "/" + surfaceId);
    model.addAttribute("fallbackUrl", "/modules/" + moduleId);
    model.addAttribute("fallbackLabel", "Open module page");
    return "ui/surface-host";
  }
}
