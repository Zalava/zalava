package org.zalava.web.surface;

import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.server.ResponseStatusException;
import org.zalava.identity.accounts.domain.AccountRole;
import org.zalava.identity.accounts.domain.Actor;
import org.zalava.identity.accounts.security.AuthenticatedActorResolver;

/**
 * Transport-only controller hosting the direct JTE module configuration page backed by the shared
 * React + A2UI surface bundle. Works with no LLM provider configured.
 */
@Controller
public final class ModuleSurfacePageController {

  private final ModuleConfigurationSurfaceService surfaceService;
  private final AuthenticatedActorResolver actors;

  public ModuleSurfacePageController(
      ModuleConfigurationSurfaceService surfaceService, AuthenticatedActorResolver actors) {
    this.surfaceService = surfaceService;
    this.actors = actors;
  }

  @GetMapping("/modules/{moduleId}/configure-surface")
  public String configureSurface(
      @PathVariable String moduleId, Authentication authentication, Model model) {
    Actor actor = actors.actor(authentication);
    AccountRole role = actors.role(authentication);
    try {
      surfaceService.load(actor, role, moduleId);
    } catch (ModuleConfigurationSurfaceService.ForbiddenSurfaceAccessException forbidden) {
      throw new ResponseStatusException(HttpStatus.FORBIDDEN, forbidden.getMessage());
    } catch (ModuleConfigurationSurfaceService.ModuleNotFoundException missing) {
      throw new ResponseStatusException(HttpStatus.NOT_FOUND, missing.getMessage());
    }
    model.addAttribute("moduleId", moduleId);
    return "ui/module-config-surface";
  }
}
