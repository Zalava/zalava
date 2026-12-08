package org.zalava.web.surface;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;
import org.zalava.api.ZalavaModule;
import org.zalava.capabilities.operation.application.port.in.MemberToolAccess;
import org.zalava.identity.accounts.domain.AccountRole;
import org.zalava.identity.accounts.domain.Actor;
import org.zalava.modules.catalog.FileSystemModuleConfigurationStore;
import org.zalava.modules.catalog.install.application.port.in.EnabledModuleManagement;
import org.zalava.modules.runtime.ManagedZalavaRuntime;
import org.zalava.modules.runtime.ZalavaRuntime;
import org.zalava.modules.web.application.RegisteredWebPage;
import org.zalava.modules.web.application.port.in.ModulePageAccess;

/**
 * Actor-filtered discovery and deterministic A2UI 1.0 builders/handlers for Zalava's trusted
 * management surfaces (module list & lifecycle, role & permission editor).
 */
@Service
public final class ManagementSurfaceService {

  private static final String RESOURCE_MODULES = "modules";
  private static final String RESOURCE_PERMISSIONS = "permissions";

  private final ZalavaRuntime runtime;
  private final FileSystemModuleConfigurationStore configurationStore;
  private final EnabledModuleManagement enabledModules;
  private final MemberToolAccess memberToolAccess;
  private final ModulePageAccess modulePageAccess;
  private final TrustedSurfaceRegistry registry;
  private final ProgressiveManagementSurfaceService progressiveSurfaces;
  private final ModuleDeclarativeSurfaceService moduleDeclarativeSurfaces;

  public ManagementSurfaceService(
      ZalavaRuntime runtime,
      FileSystemModuleConfigurationStore configurationStore,
      EnabledModuleManagement enabledModules,
      MemberToolAccess memberToolAccess,
      ModulePageAccess modulePageAccess,
      TrustedSurfaceRegistry registry,
      ProgressiveManagementSurfaceService progressiveSurfaces,
      ModuleDeclarativeSurfaceService moduleDeclarativeSurfaces) {
    this.runtime = runtime;
    this.configurationStore = configurationStore;
    this.enabledModules = enabledModules;
    this.memberToolAccess = memberToolAccess;
    this.modulePageAccess = modulePageAccess;
    this.registry = registry;
    this.progressiveSurfaces = progressiveSurfaces;
    this.moduleDeclarativeSurfaces = moduleDeclarativeSurfaces;
  }

  public List<A2uiProtocol.SurfaceDescriptor> discover(AccountRole role) {
    List<A2uiProtocol.SurfaceDescriptor> items = new ArrayList<>();
    if (role == AccountRole.ADMIN) {
      items.add(
          new A2uiProtocol.SurfaceDescriptor(
              A2uiProtocol.SurfaceKind.MODULE_LIST.wireValue(),
              "Modules & lifecycle",
              "Inspect installed modules, open configuration, and control module lifecycle.",
              A2uiProtocol.SurfaceKind.MODULE_LIST.componentName(),
              A2uiProtocol.SurfaceKind.MODULE_LIST.directPath(),
              A2uiProtocol.SurfaceKind.MODULE_LIST.fallbackPath(),
              true));
      items.add(
          new A2uiProtocol.SurfaceDescriptor(
              A2uiProtocol.SurfaceKind.MODULE_CONFIGURATION.wireValue(),
              "Module configuration",
              "Validate and persist module configuration and secret references.",
              A2uiProtocol.SurfaceKind.MODULE_CONFIGURATION.componentName(),
              A2uiProtocol.SurfaceKind.MODULE_CONFIGURATION.directPath(),
              A2uiProtocol.SurfaceKind.MODULE_CONFIGURATION.fallbackPath(),
              true));
      items.add(
          new A2uiProtocol.SurfaceDescriptor(
              A2uiProtocol.SurfaceKind.ROLE_PERMISSIONS.wireValue(),
              "Member tool & page permissions",
              "Manage default member access to module tools and web pages.",
              A2uiProtocol.SurfaceKind.ROLE_PERMISSIONS.componentName(),
              A2uiProtocol.SurfaceKind.ROLE_PERMISSIONS.directPath(),
              A2uiProtocol.SurfaceKind.ROLE_PERMISSIONS.fallbackPath(),
              true));
    }
    items.addAll(progressiveSurfaces.discoverAdditional(role));
    items.addAll(moduleDeclarativeSurfaces.discoverForActor(role));
    return List.copyOf(items);
  }

  public A2uiProtocol.SurfaceEnvelope loadModuleList(Actor actor, AccountRole role) {
    requireAdministrator(role);
    String surfaceId = "module-list-" + UUID.randomUUID().toString().substring(0, 8);
    return buildModuleListEnvelope(actor, surfaceId, "");
  }

  public ModuleConfigurationSurfaceService.ActionOutcome submitLifecycle(
      Actor actor,
      AccountRole role,
      ModuleConfigurationSurfaceService.ActionSubmission submission) {
    requireAdministrator(role);
    TrustedSurfaceRegistry.ValidationOutcome tokenOutcome =
        registry.consume(
            actor,
            submission.actionToken(),
            submission.surfaceId(),
            RESOURCE_MODULES,
            A2uiProtocol.ActionType.MODULE_LIFECYCLE);
    if (!tokenOutcome.accepted()) {
      throw new ModuleConfigurationSurfaceService.RejectedTokenException(tokenOutcome.reason());
    }
    String targetModuleId =
        submission.values() == null ? "" : submission.values().getOrDefault("moduleId", "");
    String rawCommand =
        submission.values() == null ? "" : submission.values().getOrDefault("command", "");
    A2uiProtocol.LifecycleCommand command = A2uiProtocol.LifecycleCommand.fromWireValue(rawCommand);
    if (targetModuleId.isBlank() || command == null) {
      throw new ModuleConfigurationSurfaceService.InvalidSubmissionException(
          "A valid moduleId and lifecycle command are required.", Map.of());
    }
    boolean exists =
        runtime.modules().stream()
            .anyMatch(module -> module.descriptor().moduleId().equals(targetModuleId));
    if (!exists) {
      throw new ModuleConfigurationSurfaceService.ModuleNotFoundException(
          "Unknown module: " + targetModuleId);
    }
    String message;
    if (runtime instanceof ManagedZalavaRuntime managed) {
      try {
        message =
            switch (command) {
              case START -> {
                managed.start(targetModuleId);
                yield "Started module " + targetModuleId + ".";
              }
              case STOP -> {
                managed.stop(targetModuleId);
                yield "Stopped module " + targetModuleId + ".";
              }
              case DISABLE -> {
                enabledModules.disable(targetModuleId);
                yield "Disabled module " + targetModuleId + ".";
              }
            };
      } catch (IllegalArgumentException | IllegalStateException ex) {
        throw new ModuleConfigurationSurfaceService.InvalidSubmissionException(
            ex.getMessage(), Map.of());
      }
    } else {
      message = "Lifecycle control is unavailable in this runtime mode.";
    }
    A2uiProtocol.SurfaceEnvelope refreshed =
        buildModuleListEnvelope(actor, submission.surfaceId(), message);
    return new ModuleConfigurationSurfaceService.ActionOutcome(
        ModuleConfigurationSurfaceService.SubmissionStatus.SAVED, message, Map.of(), refreshed);
  }

  public A2uiProtocol.SurfaceEnvelope loadRolePermissions(
      Actor actor, AccountRole role, String moduleFilter) {
    requireAdministrator(role);
    String surfaceId = "role-permissions-" + UUID.randomUUID().toString().substring(0, 8);
    return buildPermissionsEnvelope(actor, surfaceId, normalizeFilter(moduleFilter), "");
  }

  public ModuleConfigurationSurfaceService.ActionOutcome submitToolAccess(
      Actor actor,
      AccountRole role,
      ModuleConfigurationSurfaceService.ActionSubmission submission) {
    requireAdministrator(role);
    TrustedSurfaceRegistry.ValidationOutcome tokenOutcome =
        registry.consume(
            actor,
            submission.actionToken(),
            submission.surfaceId(),
            RESOURCE_PERMISSIONS,
            A2uiProtocol.ActionType.UPDATE_TOOL_ACCESS);
    if (!tokenOutcome.accepted()) {
      throw new ModuleConfigurationSurfaceService.RejectedTokenException(tokenOutcome.reason());
    }
    Map<String, String> values = submission.values() == null ? Map.of() : submission.values();
    String moduleId = values.getOrDefault("moduleId", "");
    String providerId = values.getOrDefault("providerId", "");
    String toolName = values.getOrDefault("toolName", "");
    String allowedRaw = values.getOrDefault("allowed", "");
    String filter = normalizeFilter(values.getOrDefault("moduleFilter", ""));
    if (moduleId.isBlank() || providerId.isBlank() || toolName.isBlank()) {
      throw new ModuleConfigurationSurfaceService.InvalidSubmissionException(
          "Tool moduleId, providerId, and toolName are required.", Map.of());
    }
    boolean allowed = Boolean.parseBoolean(allowedRaw);
    memberToolAccess.defaultAccess(
        actor.accountId().toString(),
        new MemberToolAccess.ToolKey(moduleId, providerId, toolName),
        allowed);
    String message =
        "Updated member default for "
            + providerId
            + "/"
            + toolName
            + " to "
            + (allowed ? "Allow" : "Deny")
            + ".";
    A2uiProtocol.SurfaceEnvelope refreshed =
        buildPermissionsEnvelope(actor, submission.surfaceId(), filter, message);
    return new ModuleConfigurationSurfaceService.ActionOutcome(
        ModuleConfigurationSurfaceService.SubmissionStatus.SAVED, message, Map.of(), refreshed);
  }

  public ModuleConfigurationSurfaceService.ActionOutcome submitPageAccess(
      Actor actor,
      AccountRole role,
      ModuleConfigurationSurfaceService.ActionSubmission submission) {
    requireAdministrator(role);
    TrustedSurfaceRegistry.ValidationOutcome tokenOutcome =
        registry.consume(
            actor,
            submission.actionToken(),
            submission.surfaceId(),
            RESOURCE_PERMISSIONS,
            A2uiProtocol.ActionType.UPDATE_PAGE_ACCESS);
    if (!tokenOutcome.accepted()) {
      throw new ModuleConfigurationSurfaceService.RejectedTokenException(tokenOutcome.reason());
    }
    Map<String, String> values = submission.values() == null ? Map.of() : submission.values();
    String moduleId = values.getOrDefault("moduleId", "");
    String pageId = values.getOrDefault("pageId", "");
    String allowedRaw = values.getOrDefault("allowed", "");
    String filter = normalizeFilter(values.getOrDefault("moduleFilter", ""));
    if (moduleId.isBlank() || pageId.isBlank()) {
      throw new ModuleConfigurationSurfaceService.InvalidSubmissionException(
          "Page moduleId and pageId are required.", Map.of());
    }
    boolean allowed = Boolean.parseBoolean(allowedRaw);
    modulePageAccess.setDefault(actor.accountId().toString(), moduleId, pageId, allowed);
    String message =
        "Updated member default for page "
            + moduleId
            + "/"
            + pageId
            + " to "
            + (allowed ? "Allow" : "Deny")
            + ".";
    A2uiProtocol.SurfaceEnvelope refreshed =
        buildPermissionsEnvelope(actor, submission.surfaceId(), filter, message);
    return new ModuleConfigurationSurfaceService.ActionOutcome(
        ModuleConfigurationSurfaceService.SubmissionStatus.SAVED, message, Map.of(), refreshed);
  }

  private A2uiProtocol.SurfaceEnvelope buildModuleListEnvelope(
      Actor actor, String surfaceId, String statusMessage) {
    TrustedSurfaceRegistry.IssuedBinding issued =
        registry.issue(
            actor, surfaceId, RESOURCE_MODULES, A2uiProtocol.ActionType.MODULE_LIFECYCLE);
    boolean lifecycleSupported = runtime instanceof ManagedZalavaRuntime;
    List<Map<String, Object>> items = new ArrayList<>();
    for (ZalavaModule module : runtime.modules()) {
      String moduleId = module.descriptor().moduleId();
      boolean configurable =
          module.configuration().jsonSchema().get("properties") instanceof Map<?, ?> props
              && !props.isEmpty();
      String runtimeState =
          runtime instanceof ManagedZalavaRuntime managed
              ? managed.state(moduleId).state().name()
              : "LOADED";
      Map<String, Object> row = new LinkedHashMap<>();
      row.put("moduleId", moduleId);
      row.put("displayName", module.descriptor().displayName());
      row.put("version", module.descriptor().version());
      row.put(
          "description",
          module.descriptor().description() == null ? "" : module.descriptor().description());
      row.put("runtimeState", runtimeState);
      row.put(
          "configurationStatus",
          configurable ? configurationStore.status(moduleId).name() : "NOT_REQUIRED");
      row.put("configurable", configurable);
      row.put("configureUrl", "/modules/" + moduleId + "/configure-surface");
      row.put("classicUrl", "/modules/" + moduleId);
      items.add(Map.copyOf(row));
    }

    Map<String, Object> rootComponent = new LinkedHashMap<>();
    rootComponent.put("id", A2uiProtocol.ROOT_COMPONENT_ID);
    rootComponent.put("component", A2uiProtocol.COMPONENT_MODULE_LIST);
    rootComponent.put("surfaceId", surfaceId);
    rootComponent.put("actionId", A2uiProtocol.ActionType.MODULE_LIFECYCLE.wireValue());
    rootComponent.put("actionToken", issued.actionToken());
    rootComponent.put("expiresAt", issued.expiresAt().toString());
    rootComponent.put("lifecycleSupported", lifecycleSupported);
    rootComponent.put("statusMessage", statusMessage == null ? "" : statusMessage);
    rootComponent.put("fallbackUrl", A2uiProtocol.SurfaceKind.MODULE_LIST.fallbackPath());
    rootComponent.put("modules", List.copyOf(items));

    List<Map<String, Object>> messages =
        List.of(
            A2uiProtocol.createSurfaceMessage(surfaceId),
            A2uiProtocol.updateComponentsMessage(surfaceId, List.of(Map.copyOf(rootComponent))));
    return new A2uiProtocol.SurfaceEnvelope(
        surfaceId,
        A2uiProtocol.CATALOG_ID,
        A2uiProtocol.PROTOCOL_VERSION,
        RESOURCE_MODULES,
        issued.expiresAt().toString(),
        messages);
  }

  private A2uiProtocol.SurfaceEnvelope buildPermissionsEnvelope(
      Actor actor, String surfaceId, String moduleFilter, String statusMessage) {
    String adminId = actor.accountId().toString();
    TrustedSurfaceRegistry.IssuedBinding toolBinding =
        registry.issue(
            actor, surfaceId, RESOURCE_PERMISSIONS, A2uiProtocol.ActionType.UPDATE_TOOL_ACCESS);
    TrustedSurfaceRegistry.IssuedBinding pageBinding =
        registry.issue(
            actor, surfaceId, RESOURCE_PERMISSIONS, A2uiProtocol.ActionType.UPDATE_PAGE_ACCESS);

    Map<MemberToolAccess.ToolKey, Boolean> defaultMap =
        memberToolAccess.defaults(adminId).stream()
            .collect(
                Collectors.toMap(
                    MemberToolAccess.Decision::key,
                    MemberToolAccess.Decision::allowed,
                    (first, second) -> second));

    List<Map<String, Object>> toolRows = new ArrayList<>();
    for (MemberToolAccess.ToolChoice choice : memberToolAccess.availableTools(adminId)) {
      if (!moduleFilter.isBlank() && !choice.key().moduleId().equals(moduleFilter)) continue;
      Map<String, Object> row = new LinkedHashMap<>();
      row.put("moduleId", choice.key().moduleId());
      row.put("providerId", choice.key().providerId());
      row.put("toolName", choice.key().toolName());
      row.put(
          "providerName",
          choice.providerName() == null ? choice.key().providerId() : choice.providerName());
      row.put("description", choice.description() == null ? "" : choice.description());
      row.put("eligible", choice.eligible());
      row.put("membersAllowed", defaultMap.getOrDefault(choice.key(), false));
      toolRows.add(Map.copyOf(row));
    }

    List<Map<String, Object>> pageRows = new ArrayList<>();
    for (RegisteredWebPage page : modulePageAccess.pages(adminId)) {
      if (!moduleFilter.isBlank() && !page.moduleId().equals(moduleFilter)) continue;
      Map<String, Object> row = new LinkedHashMap<>();
      row.put("moduleId", page.moduleId());
      row.put("pageId", page.pageId());
      row.put("title", page.title() == null ? page.pageId() : page.title());
      row.put(
          "membersAllowed",
          modulePageAccess.memberDefault(adminId, page.moduleId(), page.pageId()));
      pageRows.add(Map.copyOf(row));
    }

    Map<String, Object> rootComponent = new LinkedHashMap<>();
    rootComponent.put("id", A2uiProtocol.ROOT_COMPONENT_ID);
    rootComponent.put("component", A2uiProtocol.COMPONENT_ROLE_PERMISSIONS);
    rootComponent.put("surfaceId", surfaceId);
    rootComponent.put("moduleFilter", moduleFilter);
    rootComponent.put("toolActionId", A2uiProtocol.ActionType.UPDATE_TOOL_ACCESS.wireValue());
    rootComponent.put("toolActionToken", toolBinding.actionToken());
    rootComponent.put("pageActionId", A2uiProtocol.ActionType.UPDATE_PAGE_ACCESS.wireValue());
    rootComponent.put("pageActionToken", pageBinding.actionToken());
    rootComponent.put("expiresAt", toolBinding.expiresAt().toString());
    rootComponent.put("statusMessage", statusMessage == null ? "" : statusMessage);
    rootComponent.put("fallbackUrl", A2uiProtocol.SurfaceKind.ROLE_PERMISSIONS.fallbackPath());
    rootComponent.put("tools", List.copyOf(toolRows));
    rootComponent.put("pages", List.copyOf(pageRows));

    List<Map<String, Object>> messages =
        List.of(
            A2uiProtocol.createSurfaceMessage(surfaceId),
            A2uiProtocol.updateComponentsMessage(surfaceId, List.of(Map.copyOf(rootComponent))));
    return new A2uiProtocol.SurfaceEnvelope(
        surfaceId,
        A2uiProtocol.CATALOG_ID,
        A2uiProtocol.PROTOCOL_VERSION,
        RESOURCE_PERMISSIONS,
        toolBinding.expiresAt().toString(),
        messages);
  }

  private void requireAdministrator(AccountRole role) {
    if (role != AccountRole.ADMIN) {
      throw new ModuleConfigurationSurfaceService.ForbiddenSurfaceAccessException(
          "Administrator role is required.");
    }
  }

  private static String normalizeFilter(String value) {
    return value == null ? "" : value.trim();
  }
}
