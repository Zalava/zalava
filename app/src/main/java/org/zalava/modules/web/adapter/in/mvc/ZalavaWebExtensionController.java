package org.zalava.modules.web.adapter.in.mvc;

import jakarta.servlet.http.HttpServletRequest;
import java.net.URI;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.Authentication;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.util.MultiValueMap;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.ModelAndView;
import org.springframework.web.util.UriComponentsBuilder;
import org.zalava.api.extensions.web.ZalavaWebRequest;
import org.zalava.api.extensions.web.ZalavaWebResponse;
import org.zalava.identity.accounts.security.AuthenticatedActorResolver;
import org.zalava.modules.web.application.RouteInvocation;
import org.zalava.modules.web.application.port.in.ModulePageAccess;
import org.zalava.modules.web.application.port.in.WebExtensionRoutes;
import org.zalava.web.surface.A2uiProtocol;
import org.zalava.web.surface.ModuleDeclarativeSurfaceService;

@Controller
public final class ZalavaWebExtensionController {

  private final WebExtensionRoutes routes;
  private final ModulePageAccess access;
  private final AuthenticatedActorResolver actors;
  private final ModuleDeclarativeSurfaceService surfaces;

  public ZalavaWebExtensionController(
      WebExtensionRoutes routes,
      ModulePageAccess access,
      AuthenticatedActorResolver actors,
      ModuleDeclarativeSurfaceService surfaces) {
    this.routes = routes;
    this.access = access;
    this.actors = actors;
    this.surfaces = surfaces;
  }

  @GetMapping("/apps")
  public String apps(Model model, Authentication authentication) {
    String actor = actors.actor(authentication).accountId().toString();
    model.addAttribute(
        "pages",
        routes.pages().stream()
            .filter(page -> access.allowed(actor, page.moduleId(), page.pageId()))
            .toList());
    return "ui/apps";
  }

  @RequestMapping(
      value = {"/apps/{moduleId}/{pageId}", "/apps/{moduleId}/{pageId}/**"},
      method = {RequestMethod.GET, RequestMethod.POST})
  public Object dispatch(
      @PathVariable String moduleId,
      @PathVariable String pageId,
      HttpServletRequest servletRequest,
      CsrfToken csrf,
      Authentication authentication) {
    String actor = actors.actor(authentication).accountId().toString();
    if (!access.allowed(actor, moduleId, pageId))
      throw new AccessDeniedException("Page access denied");
    String path = extensionPath(servletRequest, moduleId, pageId);
    RouteInvocation invocation =
        routes
            .resolve(servletRequest.getMethod(), moduleId, pageId, path)
            .orElseThrow(
                () ->
                    new ResponseStatusException(
                        HttpStatus.NOT_FOUND, "Zalava module app route not found"));
    if (servletRequest.getMethod().equals("GET")
        && path.equals("/")
        && surfaces.hasAppSurface(moduleId, pageId)) {
      return new ModelAndView(
          "ui/surface-host",
          Map.of(
              "pageTitle",
              invocation.page().title() + " — Zalava",
              "activePage",
              "apps",
              "surfaceKind",
              A2uiProtocol.SurfaceKind.MODULE_DECLARATIVE.wireValue(),
              "moduleId",
              moduleId + "/" + pageId,
              "fallbackUrl",
              "/apps",
              "fallbackLabel",
              "All apps"));
    }
    ZalavaWebResponse response =
        invocation
            .route()
            .handler()
            .handle(
                new ZalavaWebRequest(
                    servletRequest.getMethod(),
                    invocation.path(),
                    queryParameters(servletRequest),
                    formParameters(servletRequest),
                    invocation.pathVariables(),
                    Map.of(
                        "moduleId",
                        moduleId,
                        "pageId",
                        pageId,
                        "extensionId",
                        invocation.page().extensionId())));
    if (!response.contentType().startsWith("text/html")) {
      return ResponseEntity.status(response.status())
          .contentType(MediaType.parseMediaType(response.contentType()))
          .body(response.body());
    }
    ModelAndView view = new ModelAndView("ui/module-app");
    view.setStatus(HttpStatus.valueOf(response.status()));
    view.addObject("title", invocation.page().title());
    view.addObject("content", response.body());
    view.addObject("csrf", csrf);
    return view;
  }

  private static String extensionPath(HttpServletRequest request, String moduleId, String pageId) {
    String requestPath = request.getRequestURI();
    String contextPath = request.getContextPath();
    if (!contextPath.isBlank() && requestPath.startsWith(contextPath)) {
      requestPath = requestPath.substring(contextPath.length());
    }
    String prefix = "/apps/" + moduleId + "/" + pageId;
    return requestPath.equals(prefix) || requestPath.equals(prefix + "/")
        ? "/"
        : requestPath.substring(prefix.length());
  }

  private static Map<String, List<String>> queryParameters(HttpServletRequest request) {
    String query = request.getQueryString();
    if (query == null || query.isBlank()) return Map.of();
    MultiValueMap<String, String> values =
        UriComponentsBuilder.fromUri(URI.create("/?" + query)).build().getQueryParams();
    return values.entrySet().stream()
        .collect(
            java.util.stream.Collectors.toUnmodifiableMap(
                Map.Entry::getKey, entry -> List.copyOf(entry.getValue())));
  }

  private static Map<String, List<String>> formParameters(HttpServletRequest request) {
    return request.getParameterMap().entrySet().stream()
        .collect(
            java.util.stream.Collectors.toUnmodifiableMap(
                Map.Entry::getKey, entry -> Arrays.asList(entry.getValue())));
  }
}
