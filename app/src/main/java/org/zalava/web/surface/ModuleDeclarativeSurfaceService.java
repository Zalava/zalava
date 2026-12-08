package org.zalava.web.surface;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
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

  public ModuleDeclarativeSurfaceService(ZalavaRuntime runtime, TrustedSurfaceRegistry registry) {
    this.runtime = runtime;
    this.registry = registry;
  }

  public List<A2uiProtocol.SurfaceDescriptor> discoverForActor(AccountRole role) {
    List<A2uiProtocol.SurfaceDescriptor> results = new ArrayList<>();
    for (ZalavaModule module : runtime.modules()) {
      String moduleId = module.descriptor().moduleId();
      List<ZalavaSurfaceExtension> extensions = module.surfaceExtensions();
      if (extensions == null) continue;
      for (ZalavaSurfaceExtension extension : extensions) {
        SurfaceDescriptor descriptor = extension.descriptor();
        if (!isAuthorized(role, descriptor.accessPolicy())) continue;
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
                "/modules/" + moduleId + "/surfaces/" + descriptor.surfaceId(),
                "/modules/" + moduleId,
                descriptor.accessPolicy() == SurfaceAccessPolicy.ADMIN_ONLY));
      }
    }
    return List.copyOf(results);
  }

  public A2uiProtocol.SurfaceEnvelope load(
      Actor actor, AccountRole role, String moduleId, String declaredSurfaceId) {
    ResolvedSurface resolved = resolve(moduleId, declaredSurfaceId);
    requireAuthorized(role, resolved.extension().descriptor().accessPolicy());
    SurfaceSnapshot snapshot =
        resolved.extension().render(invocationContext(actor, role, moduleId, declaredSurfaceId));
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
    requireAuthorized(role, resolved.extension().descriptor().accessPolicy());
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
    SurfaceActionResult result =
        resolved
            .extension()
            .handleAction(
                new SurfaceActionRequest(
                    declaredSurfaceId,
                    declaredActionId,
                    Map.copyOf(actionArgs),
                    invocationContext(actor, role, targetModuleId, declaredSurfaceId)));
    if (result.status() == SurfaceActionResult.Status.VALIDATION_FAILED) {
      throw new ModuleConfigurationSurfaceService.InvalidSubmissionException(
          result.message(), result.fieldErrors());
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
    root.put("fallbackUrl", "/modules/" + resolved.moduleId());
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
    for (ZalavaModule module : runtime.modules()) {
      if (!module.descriptor().moduleId().equals(moduleId)) continue;
      List<ZalavaSurfaceExtension> extensions = module.surfaceExtensions();
      if (extensions == null) break;
      for (ZalavaSurfaceExtension extension : extensions) {
        if (extension.descriptor().surfaceId().equals(declaredSurfaceId)) {
          return new ResolvedSurface(moduleId, module.descriptor().displayName(), extension);
        }
      }
    }
    throw new ModuleConfigurationSurfaceService.ModuleNotFoundException(
        "Module surface not found: " + moduleId + "/" + declaredSurfaceId);
  }

  private static boolean isAuthorized(AccountRole role, SurfaceAccessPolicy policy) {
    return policy == SurfaceAccessPolicy.AUTHENTICATED_ACTOR || role == AccountRole.ADMIN;
  }

  private static void requireAuthorized(AccountRole role, SurfaceAccessPolicy policy) {
    if (!isAuthorized(role, policy)) {
      throw new ModuleConfigurationSurfaceService.ForbiddenSurfaceAccessException(
          "Administrator role is required for this module surface.");
    }
  }

  private static String resourceKey(String moduleId, String declaredSurfaceId) {
    return "module-surface:" + moduleId + ":" + declaredSurfaceId;
  }

  private static InvocationContext invocationContext(
      Actor actor, AccountRole role, String moduleId, String declaredSurfaceId) {
    return new InvocationContext(
        actor.accountId().toString(),
        true,
        Map.of("accountRole", role.name(), "moduleId", moduleId, "surfaceId", declaredSurfaceId));
  }

  private record ResolvedSurface(
      String moduleId, String moduleDisplayName, ZalavaSurfaceExtension extension) {}
}
