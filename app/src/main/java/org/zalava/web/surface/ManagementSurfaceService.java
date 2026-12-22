package org.zalava.web.surface;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Objects;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.zalava.api.ZalavaModule;
import org.zalava.capabilities.operation.application.port.in.ChatToolConfirmation;
import org.zalava.capabilities.operation.application.port.in.MemberToolAccess;
import org.zalava.identity.accounts.application.UnifiedPermissions;
import org.zalava.identity.accounts.application.UnifiedPermissions.AppAccessChange;
import org.zalava.identity.accounts.application.UnifiedPermissions.ConfirmationChange;
import org.zalava.identity.accounts.application.UnifiedPermissions.ToolAccessChange;
import org.zalava.identity.accounts.domain.AccessDecision;
import org.zalava.identity.accounts.domain.AccountRole;
import org.zalava.identity.accounts.domain.Actor;
import org.zalava.modules.catalog.FileSystemModuleConfigurationStore;
import org.zalava.modules.catalog.install.application.port.in.EnabledModuleManagement;
import org.zalava.modules.catalog.install.application.port.in.ModuleQueries;
import org.zalava.modules.runtime.ManagedZalavaRuntime;
import org.zalava.modules.runtime.ZalavaRuntime;

/**
 * Actor-filtered discovery and deterministic A2UI 1.0 builders/handlers for Zalava's trusted
 * management surfaces (module list & lifecycle, role & permission editor).
 */
@Service
public final class ManagementSurfaceService {

  private static final String RESOURCE_MODULES = "modules";
  private static final String RESOURCE_PERMISSIONS = "permissions";

  private static final String DEFAULT_PERMISSION_SUBJECT = "member";

  private final ZalavaRuntime runtime;
  private final FileSystemModuleConfigurationStore configurationStore;
  private final EnabledModuleManagement enabledModules;
  private final ModuleQueries moduleQueries;
  private final UnifiedPermissions unifiedPermissions;
  private final TrustedSurfaceRegistry registry;
  private final ProgressiveManagementSurfaceService progressiveSurfaces;
  private final ModuleDeclarativeSurfaceService moduleDeclarativeSurfaces;

  public ManagementSurfaceService(
      ZalavaRuntime runtime,
      FileSystemModuleConfigurationStore configurationStore,
      EnabledModuleManagement enabledModules,
      ModuleQueries moduleQueries,
      UnifiedPermissions unifiedPermissions,
      TrustedSurfaceRegistry registry,
      ProgressiveManagementSurfaceService progressiveSurfaces,
      ModuleDeclarativeSurfaceService moduleDeclarativeSurfaces) {
    this.runtime = runtime;
    this.configurationStore = configurationStore;
    this.enabledModules = enabledModules;
    this.moduleQueries = moduleQueries;
    this.unifiedPermissions = unifiedPermissions;
    this.registry = registry;
    this.progressiveSurfaces = progressiveSurfaces;
    this.moduleDeclarativeSurfaces = moduleDeclarativeSurfaces;
  }

  public List<A2uiProtocol.SurfaceDescriptor> discover(Actor actor, AccountRole role) {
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
    items.addAll(moduleDeclarativeSurfaces.discoverForActor(actor, role));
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
    return loadRolePermissions(actor, role, moduleFilter, DEFAULT_PERMISSION_SUBJECT);
  }

  public A2uiProtocol.SurfaceEnvelope loadRolePermissions(
      Actor actor, AccountRole role, String moduleFilter, String subject) {
    requireAdministrator(role);
    String surfaceId = "role-permissions-" + UUID.randomUUID().toString().substring(0, 8);
    return buildPermissionsEnvelope(
        actor, surfaceId, normalizeFilter(moduleFilter), normalizeSubject(subject), "");
  }

  public ModuleConfigurationSurfaceService.ActionOutcome submitPermissions(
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
            A2uiProtocol.ActionType.SAVE_PERMISSIONS);
    if (!tokenOutcome.accepted()) {
      throw new ModuleConfigurationSurfaceService.RejectedTokenException(tokenOutcome.reason());
    }
    Map<String, String> values = submission.values() == null ? Map.of() : submission.values();
    String subject = normalizeSubject(values.get("subject"));
    String filter = normalizeFilter(values.get("moduleFilter"));
    String message;
    ModuleConfigurationSurfaceService.SubmissionStatus status;
    try {
      if (submission.permissionEdits() == null || submission.permissionEdits().isEmpty()) {
        throw new IllegalArgumentException("Select at least one permission change.");
      }
      var changes =
          submission.permissionEdits().stream()
              .map(ManagementSurfaceService::permissionChange)
              .toList();
      unifiedPermissions.saveBatch(actor.accountId().toString(), subject, changes);
      message = "Permissions saved.";
      status = ModuleConfigurationSurfaceService.SubmissionStatus.SAVED;
    } catch (NoSuchElementException missing) {
      throw new ModuleConfigurationSurfaceService.ModuleNotFoundException(
          "Unknown permissions subject: " + subject);
    } catch (IllegalArgumentException invalid) {
      message = invalid.getMessage();
      status = ModuleConfigurationSurfaceService.SubmissionStatus.VALIDATION_FAILED;
    }
    return new ModuleConfigurationSurfaceService.ActionOutcome(
        status,
        message,
        Map.of(),
        buildPermissionsEnvelope(actor, submission.surfaceId(), filter, subject, ""));
  }

  private static UnifiedPermissions.Change permissionChange(
      ModuleConfigurationSurfaceService.PermissionEdit edit) {
    if (edit == null
        || edit.actionId() == null
        || edit.moduleId() == null
        || edit.moduleId().isBlank()
        || edit.target() == null
        || edit.target().isBlank()) {
      throw new IllegalArgumentException("Invalid permission change.");
    }
    String before = Objects.toString(edit.before(), "");
    String after = Objects.toString(edit.after(), "");
    return switch (A2uiProtocol.ActionType.fromWireValue(edit.actionId())) {
      case UPDATE_TOOL_ACCESS ->
          new ToolAccessChange(
              permissionToolKey(edit),
              AccessDecision.valueOf(before),
              AccessDecision.valueOf(after));
      case UPDATE_TOOL_CONFIRMATION ->
          new ConfirmationChange(
              permissionToolKey(edit),
              ChatToolConfirmation.Choice.valueOf(before),
              ChatToolConfirmation.Choice.valueOf(after));
      case UPDATE_PAGE_ACCESS ->
          new AppAccessChange(
              edit.moduleId(),
              edit.target(),
              AccessDecision.valueOf(before),
              AccessDecision.valueOf(after));
      case null, default -> throw new IllegalArgumentException("Invalid permission change.");
    };
  }

  private static MemberToolAccess.ToolKey permissionToolKey(
      ModuleConfigurationSurfaceService.PermissionEdit edit) {
    if (edit.providerId() == null || edit.providerId().isBlank()) {
      throw new IllegalArgumentException("A provider is required for tool permissions.");
    }
    return new MemberToolAccess.ToolKey(edit.moduleId(), edit.providerId(), edit.target());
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
    String filter = normalizeFilter(values.getOrDefault("moduleFilter", ""));
    String subject = normalizeSubject(values.getOrDefault("subject", DEFAULT_PERMISSION_SUBJECT));
    if (moduleId.isBlank() || providerId.isBlank() || toolName.isBlank()) {
      throw new ModuleConfigurationSurfaceService.InvalidSubmissionException(
          "Tool moduleId, providerId, and toolName are required.", Map.of());
    }
    try {
      AccessDecision decision =
          parseAccessDecision(values.get("decision"), values.getOrDefault("allowed", "false"));
      unifiedPermissions.setToolAccess(
          actor.accountId().toString(),
          subject,
          new MemberToolAccess.ToolKey(moduleId, providerId, toolName),
          decision);
      String message =
          "Updated tool access for "
              + providerId
              + "/"
              + toolName
              + " to "
              + decisionLabel(decision)
              + ".";
      A2uiProtocol.SurfaceEnvelope refreshed =
          buildPermissionsEnvelope(actor, submission.surfaceId(), filter, subject, message);
      return new ModuleConfigurationSurfaceService.ActionOutcome(
          ModuleConfigurationSurfaceService.SubmissionStatus.SAVED, message, Map.of(), refreshed);
    } catch (IllegalArgumentException invalid) {
      A2uiProtocol.SurfaceEnvelope refreshed =
          buildPermissionsEnvelope(actor, submission.surfaceId(), filter, subject, "");
      return new ModuleConfigurationSurfaceService.ActionOutcome(
          ModuleConfigurationSurfaceService.SubmissionStatus.VALIDATION_FAILED,
          invalid.getMessage(),
          Map.of(),
          refreshed);
    }
  }

  public ModuleConfigurationSurfaceService.ActionOutcome submitToolConfirmation(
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
            A2uiProtocol.ActionType.UPDATE_TOOL_CONFIRMATION);
    if (!tokenOutcome.accepted()) {
      throw new ModuleConfigurationSurfaceService.RejectedTokenException(tokenOutcome.reason());
    }
    Map<String, String> values = submission.values() == null ? Map.of() : submission.values();
    String moduleId = values.getOrDefault("moduleId", "");
    String providerId = values.getOrDefault("providerId", "");
    String toolName = values.getOrDefault("toolName", "");
    String filter = normalizeFilter(values.getOrDefault("moduleFilter", ""));
    String subject = normalizeSubject(values.getOrDefault("subject", DEFAULT_PERMISSION_SUBJECT));
    if (moduleId.isBlank() || providerId.isBlank() || toolName.isBlank()) {
      throw new ModuleConfigurationSurfaceService.InvalidSubmissionException(
          "Tool moduleId, providerId, and toolName are required.", Map.of());
    }
    try {
      ChatToolConfirmation.Choice choice =
          ChatToolConfirmation.Choice.valueOf(
              values.getOrDefault("choice", "INHERIT").trim().toUpperCase(Locale.ROOT));
      unifiedPermissions.setConfirmation(
          actor.accountId().toString(),
          subject,
          new MemberToolAccess.ToolKey(moduleId, providerId, toolName),
          choice);
      String message = "Updated Chat confirmation for " + providerId + "/" + toolName + ".";
      A2uiProtocol.SurfaceEnvelope refreshed =
          buildPermissionsEnvelope(actor, submission.surfaceId(), filter, subject, message);
      return new ModuleConfigurationSurfaceService.ActionOutcome(
          ModuleConfigurationSurfaceService.SubmissionStatus.SAVED, message, Map.of(), refreshed);
    } catch (IllegalArgumentException invalid) {
      A2uiProtocol.SurfaceEnvelope refreshed =
          buildPermissionsEnvelope(actor, submission.surfaceId(), filter, subject, "");
      return new ModuleConfigurationSurfaceService.ActionOutcome(
          ModuleConfigurationSurfaceService.SubmissionStatus.VALIDATION_FAILED,
          invalid.getMessage(),
          Map.of(),
          refreshed);
    }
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
    String filter = normalizeFilter(values.getOrDefault("moduleFilter", ""));
    String subject = normalizeSubject(values.getOrDefault("subject", DEFAULT_PERMISSION_SUBJECT));
    if (moduleId.isBlank() || pageId.isBlank()) {
      throw new ModuleConfigurationSurfaceService.InvalidSubmissionException(
          "Page moduleId and pageId are required.", Map.of());
    }
    try {
      AccessDecision decision =
          parseAccessDecision(values.get("decision"), values.getOrDefault("allowed", "false"));
      unifiedPermissions.setAppAccess(
          actor.accountId().toString(), subject, moduleId, pageId, decision);
      String message =
          "Updated app access for "
              + moduleId
              + "/"
              + pageId
              + " to "
              + decisionLabel(decision)
              + ".";
      A2uiProtocol.SurfaceEnvelope refreshed =
          buildPermissionsEnvelope(actor, submission.surfaceId(), filter, subject, message);
      return new ModuleConfigurationSurfaceService.ActionOutcome(
          ModuleConfigurationSurfaceService.SubmissionStatus.SAVED, message, Map.of(), refreshed);
    } catch (IllegalArgumentException invalid) {
      A2uiProtocol.SurfaceEnvelope refreshed =
          buildPermissionsEnvelope(actor, submission.surfaceId(), filter, subject, "");
      return new ModuleConfigurationSurfaceService.ActionOutcome(
          ModuleConfigurationSurfaceService.SubmissionStatus.VALIDATION_FAILED,
          invalid.getMessage(),
          Map.of(),
          refreshed);
    }
  }

  private A2uiProtocol.SurfaceEnvelope buildModuleListEnvelope(
      Actor actor, String surfaceId, String statusMessage) {
    TrustedSurfaceRegistry.IssuedBinding issued =
        registry.issue(
            actor, surfaceId, RESOURCE_MODULES, A2uiProtocol.ActionType.MODULE_LIFECYCLE);
    boolean lifecycleSupported = runtime instanceof ManagedZalavaRuntime;
    Map<String, ModuleQueries.EnabledModule> enabledMap = new HashMap<>();
    for (ModuleQueries.EnabledModule enabled : moduleQueries.enabledModules()) {
      enabledMap.putIfAbsent(enabled.moduleId(), enabled);
    }

    Map<String, Map<String, Object>> byModuleId = new LinkedHashMap<>();
    for (ZalavaModule module : runtime.modules()) {
      String moduleId = module.descriptor().moduleId();
      boolean configurable =
          module.configuration().jsonSchema().get("properties") instanceof Map<?, ?> props
              && !props.isEmpty();
      String runtimeState =
          runtime instanceof ManagedZalavaRuntime managed
              ? managed.state(moduleId).state().name()
              : "LOADED";
      ModuleQueries.EnabledModule enabled = enabledMap.get(moduleId);
      boolean installed = enabled != null;
      boolean external = module.getClass().getClassLoader() != getClass().getClassLoader();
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
      row.put("installed", installed);
      row.put(
          "source",
          installed
              ? moduleSource(enabled)
              : external ? "External module (restart to unload)" : "Bundled with Zalava");
      row.put("permissionCount", installed ? enabled.declaredPermissions().size() : 0);
      row.put(
          "providerCount",
          runtime.loadedProviders().stream()
              .filter(provider -> provider.module().moduleId().equals(moduleId))
              .count());
      row.put("lifecycleControlsEnabled", lifecycleSupported && installed);
      row.put(
          "configureUrl",
          configurable ? "/modules/" + moduleId + "#configuration" : "/modules/" + moduleId);
      row.put("classicUrl", "/modules/" + moduleId);
      byModuleId.put(moduleId, Map.copyOf(row));
    }

    for (ModuleQueries.EnabledModule enabled : enabledMap.values()) {
      if (byModuleId.containsKey(enabled.moduleId())) continue;
      String moduleId = enabled.moduleId();
      Map<String, Object> row = new LinkedHashMap<>();
      row.put("moduleId", moduleId);
      row.put("displayName", moduleId);
      row.put("version", enabled.version() == null ? "" : enabled.version());
      row.put("description", "");
      row.put("runtimeState", "INSTALLED_NOT_LOADED");
      row.put("configurationStatus", "NOT_REQUIRED");
      row.put("configurable", false);
      row.put("installed", true);
      row.put("source", moduleSource(enabled));
      row.put("permissionCount", enabled.declaredPermissions().size());
      row.put("lifecycleControlsEnabled", false);
      row.put("configureUrl", "/modules/" + moduleId);
      row.put("classicUrl", "/modules/" + moduleId);
      byModuleId.put(moduleId, Map.copyOf(row));
    }

    List<Map<String, Object>> items =
        byModuleId.entrySet().stream()
            .sorted(Map.Entry.comparingByKey(Comparator.naturalOrder()))
            .map(Map.Entry::getValue)
            .toList();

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
      Actor actor, String surfaceId, String moduleFilter, String subject, String statusMessage) {
    String adminId = actor.accountId().toString();
    UnifiedPermissions.Snapshot snapshot;
    try {
      snapshot = unifiedPermissions.snapshot(adminId, subject);
    } catch (NoSuchElementException missing) {
      throw new ModuleConfigurationSurfaceService.ModuleNotFoundException(
          "Unknown permissions subject: " + subject);
    }

    TrustedSurfaceRegistry.IssuedBinding toolBinding =
        registry.issue(
            actor, surfaceId, RESOURCE_PERMISSIONS, A2uiProtocol.ActionType.UPDATE_TOOL_ACCESS);
    TrustedSurfaceRegistry.IssuedBinding confirmationBinding =
        registry.issue(
            actor,
            surfaceId,
            RESOURCE_PERMISSIONS,
            A2uiProtocol.ActionType.UPDATE_TOOL_CONFIRMATION);
    TrustedSurfaceRegistry.IssuedBinding batchBinding =
        registry.issue(
            actor, surfaceId, RESOURCE_PERMISSIONS, A2uiProtocol.ActionType.SAVE_PERMISSIONS);
    TrustedSurfaceRegistry.IssuedBinding pageBinding =
        registry.issue(
            actor, surfaceId, RESOURCE_PERMISSIONS, A2uiProtocol.ActionType.UPDATE_PAGE_ACCESS);

    List<Map<String, Object>> people =
        snapshot.people().stream()
            .map(
                person -> {
                  Map<String, Object> item = new LinkedHashMap<>();
                  item.put("id", person.id());
                  item.put("name", person.name());
                  item.put("role", person.role().name());
                  item.put("enabled", person.enabled());
                  return Map.copyOf(item);
                })
            .toList();

    List<Map<String, Object>> toolRows = new ArrayList<>();
    for (UnifiedPermissions.ToolRow row : snapshot.toolRows()) {
      if (!moduleFilter.isBlank() && !row.key().moduleId().equals(moduleFilter)) continue;
      boolean membersAllowed =
          row.accessChoice() == AccessDecision.ALLOW || "Allowed".equals(row.accessEffective());
      Map<String, Object> item = new LinkedHashMap<>();
      item.put("moduleId", row.key().moduleId());
      item.put("providerId", row.key().providerId());
      item.put("toolName", row.key().toolName());
      item.put("displayName", row.name());
      item.put(
          "providerName", row.providerName() == null ? row.key().providerId() : row.providerName());
      item.put("description", row.description() == null ? "" : row.description());
      item.put("eligible", row.eligible());
      item.put("available", row.available());
      item.put("membersAllowed", membersAllowed);
      item.put(
          "sideEffecting", row.sideEffecting() == null ? "" : String.valueOf(row.sideEffecting()));
      item.put("hostAccessNote", row.hostAccessNote() == null ? "" : row.hostAccessNote());
      item.put("accessChoice", row.accessChoice() == null ? "" : row.accessChoice().name());
      item.put("accessEffective", row.accessEffective() == null ? "" : row.accessEffective());
      item.put("accessSource", row.accessSource() == null ? "" : row.accessSource());
      item.put(
          "confirmationChoice",
          row.confirmationChoice() == null
              ? ChatToolConfirmation.Choice.INHERIT.name()
              : row.confirmationChoice().name());
      item.put(
          "confirmationEffective",
          row.confirmationEffective() == null
              ? ChatToolConfirmation.Choice.INHERIT.name()
              : row.confirmationEffective().name());
      item.put(
          "confirmationSource", row.confirmationSource() == null ? "" : row.confirmationSource());
      toolRows.add(Map.copyOf(item));
    }

    List<Map<String, Object>> pageRows = new ArrayList<>();
    for (UnifiedPermissions.PageRow row : snapshot.appRows()) {
      if (!moduleFilter.isBlank() && !row.page().moduleId().equals(moduleFilter)) continue;
      boolean available = !row.page().routes().isEmpty();
      Map<String, Object> item = new LinkedHashMap<>();
      item.put("moduleId", row.page().moduleId());
      item.put("pageId", row.page().pageId());
      item.put("title", row.page().title() == null ? row.page().pageId() : row.page().title());
      item.put("description", row.page().description() == null ? "" : row.page().description());
      item.put("membersAllowed", row.allowed());
      item.put("available", available);
      item.put("accessChoice", row.choice() == null ? "" : row.choice().name());
      item.put("accessSource", row.source() == null ? "" : row.source());
      pageRows.add(Map.copyOf(item));
    }

    Map<String, Object> rootComponent = new LinkedHashMap<>();
    rootComponent.put("id", A2uiProtocol.ROOT_COMPONENT_ID);
    rootComponent.put("component", A2uiProtocol.COMPONENT_ROLE_PERMISSIONS);
    rootComponent.put("surfaceId", surfaceId);
    rootComponent.put("moduleFilter", moduleFilter);
    rootComponent.put("subject", subject);
    rootComponent.put("personSelected", snapshot.personSelected());
    rootComponent.put("memberSubject", snapshot.memberSubject());
    rootComponent.put("accountEnabled", snapshot.accountEnabled());
    rootComponent.put("people", people);
    rootComponent.put("toolActionId", A2uiProtocol.ActionType.UPDATE_TOOL_ACCESS.wireValue());
    rootComponent.put("toolActionToken", toolBinding.actionToken());
    rootComponent.put(
        "confirmationActionId", A2uiProtocol.ActionType.UPDATE_TOOL_CONFIRMATION.wireValue());
    rootComponent.put("confirmationActionToken", confirmationBinding.actionToken());
    rootComponent.put("batchActionId", A2uiProtocol.ActionType.SAVE_PERMISSIONS.wireValue());
    rootComponent.put("batchActionToken", batchBinding.actionToken());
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

  private static String moduleSource(ModuleQueries.EnabledModule module) {
    if (module.sourceRepository() != null && !module.sourceRepository().isBlank()) {
      return module.sourceRepository();
    }
    if (module.binaryRepositoryId() != null && !module.binaryRepositoryId().isBlank()) {
      return module.binaryRepositoryId();
    }
    return "Local artifact";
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

  private static String normalizeSubject(String value) {
    return value == null || value.isBlank() ? DEFAULT_PERMISSION_SUBJECT : value.trim();
  }

  private static AccessDecision parseAccessDecision(String decisionRaw, String allowedRaw) {
    if (decisionRaw != null && !decisionRaw.isBlank()) {
      return AccessDecision.valueOf(decisionRaw.trim().toUpperCase(Locale.ROOT));
    }
    return Boolean.parseBoolean(allowedRaw) ? AccessDecision.ALLOW : AccessDecision.DENY;
  }

  private static String decisionLabel(AccessDecision decision) {
    return switch (decision) {
      case ALLOW -> "Allow";
      case DENY -> "Deny";
      case INHERIT -> "Inherit role default";
    };
  }
}
