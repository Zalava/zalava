package org.zalava.web.surface;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.zalava.api.InvocationContext;
import org.zalava.api.ZalavaModule;
import org.zalava.api.extensions.surfaces.SurfaceAccessPolicy;
import org.zalava.api.extensions.surfaces.SurfaceActionDescriptor;
import org.zalava.api.extensions.surfaces.SurfaceActionRequest;
import org.zalava.api.extensions.surfaces.SurfaceActionResult;
import org.zalava.api.extensions.surfaces.SurfaceDescriptor;
import org.zalava.api.extensions.surfaces.SurfaceItem;
import org.zalava.api.extensions.surfaces.SurfaceSection;
import org.zalava.api.extensions.surfaces.SurfaceSnapshot;
import org.zalava.api.extensions.surfaces.ZalavaSurfaceExtension;
import org.zalava.identity.accounts.domain.AccountRole;
import org.zalava.identity.accounts.domain.Actor;
import org.zalava.modules.runtime.ZalavaRuntime;
import org.zalava.modules.web.application.RegisteredWebPage;
import org.zalava.modules.web.application.port.in.ModulePageAccess;
import org.zalava.modules.web.application.port.in.WebExtensionRoutes;

/**
 * Host adapter discovering and serving opt-in {@link ZalavaSurfaceExtension} contributions from
 * loaded modules through Zalava's strict A2UI 1.0 catalog and single-use action tokens.
 *
 * <p>Resolves modules live from {@link ZalavaRuntime} so unloading or disabling a module
 * immediately invalidates its contributed surfaces and actions.
 */
@Service
public final class ModuleDeclarativeSurfaceService {

  private final ZalavaRuntime runtime;
  private final TrustedSurfaceRegistry registry;
  private final WebExtensionRoutes webRoutes;
  private final ModulePageAccess pageAccess;

  public ModuleDeclarativeSurfaceService(
      ZalavaRuntime runtime,
      TrustedSurfaceRegistry registry,
      WebExtensionRoutes webRoutes,
      ModulePageAccess pageAccess) {
    this.runtime = runtime;
    this.registry = registry;
    this.webRoutes = webRoutes;
    this.pageAccess = pageAccess;
  }

  public List<A2uiProtocol.SurfaceDescriptor> discoverForActor(Actor actor, AccountRole role) {
    List<A2uiProtocol.SurfaceDescriptor> results = new ArrayList<>();
    for (ZalavaModule module : runtime.activeModules()) {
      String moduleId = module.descriptor().moduleId();
      List<ZalavaSurfaceExtension> extensions = module.surfaceExtensions();
      if (extensions == null) continue;
      for (ZalavaSurfaceExtension extension : extensions) {
        SurfaceDescriptor descriptor = extension.descriptor();
        ResolvedSurface resolved = resolved(module, extension);
        if (!isAuthorized(actor, role, resolved)) continue;
        results.add(
            new A2uiProtocol.SurfaceDescriptor(
                A2uiProtocol.SurfaceKind.MODULE_DECLARATIVE.wireValue()
                    + ":"
                    + moduleId
                    + ":"
                    + descriptor.surfaceId(),
                descriptor.title(),
                descriptor.description(),
                A2uiProtocol.COMPONENT_MODULE_DECLARATIVE,
                resolved
                    .page()
                    .map(RegisteredWebPage::path)
                    .orElse("/modules/" + moduleId + "/surfaces/" + descriptor.surfaceId()),
                resolved.page().map(RegisteredWebPage::path).orElse("/modules/" + moduleId),
                descriptor.accessPolicy() == SurfaceAccessPolicy.ADMIN_ONLY));
      }
    }
    return List.copyOf(results);
  }

  public A2uiProtocol.SurfaceEnvelope load(
      Actor actor, AccountRole role, String moduleId, String declaredSurfaceId) {
    ResolvedSurface resolved = resolve(moduleId, declaredSurfaceId);
    requireAuthorized(actor, role, resolved);
    SurfaceSnapshot snapshot =
        resolved.extension().render(invocationContext(actor, role, resolved));
    String instanceSurfaceId =
        "mod-"
            + moduleId
            + "-"
            + declaredSurfaceId
            + "-"
            + UUID.randomUUID().toString().substring(0, 8);
    return toEnvelope(actor, resolved, instanceSurfaceId, snapshot);
  }

  public ModuleConfigurationSurfaceService.ActionOutcome submitAction(
      Actor actor,
      AccountRole role,
      ModuleConfigurationSurfaceService.ActionSubmission submission) {
    Map<String, String> values = submission.values() == null ? Map.of() : submission.values();
    String targetModuleId = values.getOrDefault("_moduleId", submission.moduleId());
    String declaredSurfaceId = values.getOrDefault("_declaredSurfaceId", "");
    String declaredActionId = values.getOrDefault("_declaredActionId", "");
    if (targetModuleId == null
        || targetModuleId.isBlank()
        || declaredSurfaceId.isBlank()
        || declaredActionId.isBlank()) {
      throw new ModuleConfigurationSurfaceService.InvalidSubmissionException(
          "Module surface action requires _moduleId, _declaredSurfaceId, and _declaredActionId.",
          Map.of());
    }
    ResolvedSurface resolved = resolve(targetModuleId, declaredSurfaceId);
    requireAuthorized(actor, role, resolved);
    String resourceKey = resourceKey(targetModuleId, declaredSurfaceId);
    TrustedSurfaceRegistry.ValidationOutcome tokenOutcome =
        registry.consume(
            actor,
            submission.actionToken(),
            submission.surfaceId(),
            resourceKey,
            A2uiProtocol.ActionType.MODULE_DECLARATIVE_ACTION);
    if (!tokenOutcome.accepted()) {
      throw new ModuleConfigurationSurfaceService.RejectedTokenException(tokenOutcome.reason());
    }
    if (!resolved.extension().descriptor().hasAction(declaredActionId)) {
      throw new ModuleConfigurationSurfaceService.InvalidSubmissionException(
          "Action " + declaredActionId + " is not declared by surface " + declaredSurfaceId + ".",
          Map.of());
    }
    Map<String, String> actionArgs = new LinkedHashMap<>();
    values.forEach(
        (key, value) -> {
          if (!key.startsWith("_")) {
            actionArgs.put(key, value);
          }
        });
    InvocationContext context = invocationContext(actor, role, resolved);
    SurfaceActionResult result =
        resolved
            .extension()
            .handleAction(
                new SurfaceActionRequest(
                    declaredSurfaceId, declaredActionId, Map.copyOf(actionArgs), context));
    if (result.status() == SurfaceActionResult.Status.VALIDATION_FAILED) {
      return new ModuleConfigurationSurfaceService.ActionOutcome(
          ModuleConfigurationSurfaceService.SubmissionStatus.VALIDATION_FAILED,
          result.message(),
          result.fieldErrors(),
          toEnvelope(
              actor, resolved, submission.surfaceId(), resolved.extension().render(context)));
    }
    if (result.status() == SurfaceActionResult.Status.REJECTED) {
      throw new ModuleConfigurationSurfaceService.InvalidSubmissionException(
          result.message().isBlank() ? "Module rejected this surface action." : result.message(),
          Map.of());
    }
    A2uiProtocol.SurfaceEnvelope refreshed =
        toEnvelope(actor, resolved, submission.surfaceId(), result.updatedSnapshot());
    return new ModuleConfigurationSurfaceService.ActionOutcome(
        ModuleConfigurationSurfaceService.SubmissionStatus.SAVED,
        result.message(),
        Map.of(),
        refreshed);
  }

  private A2uiProtocol.SurfaceEnvelope toEnvelope(
      Actor actor, ResolvedSurface resolved, String instanceSurfaceId, SurfaceSnapshot snapshot) {
    SurfaceDescriptor descriptor = snapshot.descriptor();
    String resourceKey = resourceKey(resolved.moduleId(), descriptor.surfaceId());
    TrustedSurfaceRegistry.IssuedBinding binding =
        registry.issue(
            actor,
            instanceSurfaceId,
            resourceKey,
            A2uiProtocol.ActionType.MODULE_DECLARATIVE_ACTION);

    Map<String, SurfaceActionDescriptor> actionById = new LinkedHashMap<>();
    for (SurfaceActionDescriptor action : descriptor.actions()) {
      actionById.put(action.actionId(), action);
    }

    List<Map<String, Object>> sections = new ArrayList<>();
    for (SurfaceSection section : snapshot.sections()) {
      List<Map<String, Object>> items = new ArrayList<>();
      for (SurfaceItem item : section.items()) {
        SurfaceActionDescriptor actionMeta = actionById.get(item.actionId());
        Map<String, Object> itemMap = new LinkedHashMap<>();
        itemMap.put("id", item.id());
        itemMap.put("title", item.title());
        itemMap.put("subtitle", item.subtitle());
        itemMap.put("badge", item.badge());
        itemMap.put("actionId", item.actionId());
        itemMap.put(
            "actionLabel",
            item.actionLabel().isBlank() && actionMeta != null
                ? actionMeta.label()
                : item.actionLabel());
        itemMap.put("destructive", actionMeta != null && actionMeta.destructive());
        itemMap.put(
            "confirmationRequired", actionMeta != null && actionMeta.confirmationRequired());
        itemMap.put("actionValues", item.actionValues());
        if (actionMeta != null) {
          itemMap.put(
              "actionFields",
              actionMeta.fields().stream()
                  .filter(field -> field.type().equals("text") && !field.name().startsWith("_"))
                  .map(
                      field ->
                          Map.of(
                              "name",
                              field.name(),
                              "label",
                              field.label(),
                              "required",
                              field.required()))
                  .toList());
        }
        items.add(Map.copyOf(itemMap));
      }
      Map<String, Object> secMap = new LinkedHashMap<>();
      secMap.put("kind", section.kind().wireValue());
      secMap.put("heading", section.heading());
      secMap.put("noticeText", section.noticeText());
      secMap.put("items", List.copyOf(items));
      sections.add(Map.copyOf(secMap));
    }

    Map<String, Object> root = new LinkedHashMap<>();
    root.put("id", A2uiProtocol.ROOT_COMPONENT_ID);
    root.put("component", A2uiProtocol.COMPONENT_MODULE_DECLARATIVE);
    root.put("surfaceId", instanceSurfaceId);
    root.put("moduleId", resolved.moduleId());
    root.put("moduleName", resolved.moduleDisplayName());
    root.put("declaredSurfaceId", descriptor.surfaceId());
    root.put("apiVersion", descriptor.apiVersion().wireValue());
    root.put("title", descriptor.title());
    root.put("description", descriptor.description());
    root.put("summary", snapshot.summary());
    root.put("statusMessage", snapshot.statusMessage());
    root.put("actionId", A2uiProtocol.ActionType.MODULE_DECLARATIVE_ACTION.wireValue());
    root.put("actionToken", binding.actionToken());
    root.put(
        "fallbackUrl",
        resolved.page().map(RegisteredWebPage::path).orElse("/modules/" + resolved.moduleId()));
    root.put("sections", List.copyOf(sections));

    return new A2uiProtocol.SurfaceEnvelope(
        instanceSurfaceId,
        A2uiProtocol.CATALOG_ID,
        A2uiProtocol.PROTOCOL_VERSION,
        resourceKey,
        binding.expiresAt().toString(),
        List.of(
            A2uiProtocol.createSurfaceMessage(instanceSurfaceId),
            A2uiProtocol.updateComponentsMessage(instanceSurfaceId, List.of(Map.copyOf(root)))));
  }

  private ResolvedSurface resolve(String moduleId, String declaredSurfaceId) {
    for (ZalavaModule module : runtime.activeModules()) {
      if (!module.descriptor().moduleId().equals(moduleId)) continue;
      List<ZalavaSurfaceExtension> extensions = module.surfaceExtensions();
      if (extensions == null) break;
      for (ZalavaSurfaceExtension extension : extensions) {
        if (extension.descriptor().surfaceId().equals(declaredSurfaceId)) {
          return resolved(module, extension);
        }
      }
    }
    throw new ModuleConfigurationSurfaceService.ModuleNotFoundException(
        "Module surface not found: " + moduleId + "/" + declaredSurfaceId);
  }

  /** A surface and an Apps page declared by the same module under the same ID share page access. */
  public boolean hasAppSurface(String moduleId, String pageId) {
    try {
      return resolve(moduleId, pageId).page().isPresent();
    } catch (ModuleConfigurationSurfaceService.ModuleNotFoundException missing) {
      return false;
    }
  }

  private ResolvedSurface resolved(ZalavaModule module, ZalavaSurfaceExtension extension) {
    String moduleId = module.descriptor().moduleId();
    String surfaceId = extension.descriptor().surfaceId();
    Optional<RegisteredWebPage> page =
        webRoutes.pages().stream()
            .filter(
                candidate ->
                    candidate.moduleId().equals(moduleId) && candidate.pageId().equals(surfaceId))
            .findFirst();
    return new ResolvedSurface(moduleId, module.descriptor().displayName(), extension, page);
  }

  private boolean isAuthorized(Actor actor, AccountRole role, ResolvedSurface surface) {
    return (surface.extension().descriptor().accessPolicy()
                == SurfaceAccessPolicy.AUTHENTICATED_ACTOR
            || role == AccountRole.ADMIN)
        && surface
            .page()
            .map(
                page ->
                    pageAccess.allowed(
                        actor.accountId().toString(), page.moduleId(), page.pageId()))
            .orElse(true);
  }

  private void requireAuthorized(Actor actor, AccountRole role, ResolvedSurface surface) {
    if (!isAuthorized(actor, role, surface)) {
      throw new ModuleConfigurationSurfaceService.ForbiddenSurfaceAccessException(
          "Access to this module surface is denied.");
    }
  }

  private static String resourceKey(String moduleId, String declaredSurfaceId) {
    return "module-surface:" + moduleId + ":" + declaredSurfaceId;
  }

  private static InvocationContext invocationContext(
      Actor actor, AccountRole role, ResolvedSurface surface) {
    Map<String, String> attributes = new LinkedHashMap<>();
    attributes.put("accountRole", role.name());
    attributes.put("moduleId", surface.moduleId());
    attributes.put("surfaceId", surface.extension().descriptor().surfaceId());
    surface.page().ifPresent(page -> attributes.put("authorizedPageId", page.pageId()));
    return new InvocationContext(actor.accountId().toString(), true, attributes);
  }

  private record ResolvedSurface(
      String moduleId,
      String moduleDisplayName,
      ZalavaSurfaceExtension extension,
      Optional<RegisteredWebPage> page) {}
}
