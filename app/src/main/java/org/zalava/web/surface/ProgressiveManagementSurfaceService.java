package org.zalava.web.surface;

import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.zalava.api.ZalavaModule;
import org.zalava.api.ZalavaProvider;
import org.zalava.identity.accounts.application.port.in.AccountLifecycle;
import org.zalava.identity.accounts.domain.Account;
import org.zalava.identity.accounts.domain.AccountId;
import org.zalava.identity.accounts.domain.AccountRole;
import org.zalava.identity.accounts.domain.Actor;
import org.zalava.modules.runtime.ManagedZalavaRuntime;
import org.zalava.modules.runtime.ZalavaRuntime;
import org.zalava.tasks.application.port.in.ActorTaskCommands;
import org.zalava.tasks.domain.ActorTaskReference;
import org.zalava.tasks.domain.Task;

/**
 * Deterministic A2UI 1.0 builders and action handlers for A2UI-MGMT-01 progressive management
 * surfaces: user accounts, actor-scoped jobs overview, and runtime operations overview.
 */
@Service
public final class ProgressiveManagementSurfaceService {

  private static final String RESOURCE_ACCOUNTS = "accounts";
  private static final int MAX_JOBS_SHOWN = 50;
  private static final DateTimeFormatter CREATED_AT =
      DateTimeFormatter.ofPattern("MMM d, yyyy HH:mm", Locale.ENGLISH);

  private final AccountLifecycle accounts;
  private final ActorTaskCommands actorTasks;
  private final ZalavaRuntime runtime;
  private final TrustedSurfaceRegistry registry;

  public ProgressiveManagementSurfaceService(
      AccountLifecycle accounts,
      ActorTaskCommands actorTasks,
      ZalavaRuntime runtime,
      TrustedSurfaceRegistry registry) {
    this.accounts = accounts;
    this.actorTasks = actorTasks;
    this.runtime = runtime;
    this.registry = registry;
  }

  public List<A2uiProtocol.SurfaceDescriptor> discoverAdditional(AccountRole role) {
    List<A2uiProtocol.SurfaceDescriptor> items = new ArrayList<>();
    if (role == AccountRole.ADMIN) {
      items.add(
          new A2uiProtocol.SurfaceDescriptor(
              A2uiProtocol.SurfaceKind.ACCOUNTS.wireValue(),
              "User accounts",
              "Inspect accounts, update roles, and enable or disable access.",
              A2uiProtocol.SurfaceKind.ACCOUNTS.componentName(),
              A2uiProtocol.SurfaceKind.ACCOUNTS.directPath(),
              A2uiProtocol.SurfaceKind.ACCOUNTS.fallbackPath(),
              true));
    }
    items.add(
        new A2uiProtocol.SurfaceDescriptor(
            A2uiProtocol.SurfaceKind.JOBS_OVERVIEW.wireValue(),
            "Background jobs",
            "Inspect your running, waiting, queued, completed, and failed jobs.",
            A2uiProtocol.SurfaceKind.JOBS_OVERVIEW.componentName(),
            A2uiProtocol.SurfaceKind.JOBS_OVERVIEW.directPath(),
            A2uiProtocol.SurfaceKind.JOBS_OVERVIEW.fallbackPath(),
            false));
    if (role == AccountRole.ADMIN) {
      items.add(
          new A2uiProtocol.SurfaceDescriptor(
              A2uiProtocol.SurfaceKind.OPERATIONS_OVERVIEW.wireValue(),
              "Runtime operations & diagnostics",
              "Inspect loaded providers, module states, and links to native management screens.",
              A2uiProtocol.SurfaceKind.OPERATIONS_OVERVIEW.componentName(),
              A2uiProtocol.SurfaceKind.OPERATIONS_OVERVIEW.directPath(),
              A2uiProtocol.SurfaceKind.OPERATIONS_OVERVIEW.fallbackPath(),
              true));
    }
    return List.copyOf(items);
  }

  public A2uiProtocol.SurfaceEnvelope loadAccounts(Actor actor, AccountRole role) {
    requireAdministrator(role);
    String surfaceId = "accounts-" + UUID.randomUUID().toString().substring(0, 8);
    return buildAccountsEnvelope(actor, surfaceId, "");
  }

  public ModuleConfigurationSurfaceService.ActionOutcome submitAccountStatus(
      Actor actor,
      AccountRole role,
      ModuleConfigurationSurfaceService.ActionSubmission submission) {
    requireAdministrator(role);
    TrustedSurfaceRegistry.ValidationOutcome tokenOutcome =
        registry.consume(
            actor,
            submission.actionToken(),
            submission.surfaceId(),
            RESOURCE_ACCOUNTS,
            A2uiProtocol.ActionType.UPDATE_ACCOUNT_STATUS);
    if (!tokenOutcome.accepted()) {
      throw new ModuleConfigurationSurfaceService.RejectedTokenException(tokenOutcome.reason());
    }
    Map<String, String> values = submission.values() == null ? Map.of() : submission.values();
    AccountId targetId = parseAccountId(values.getOrDefault("accountId", ""));
    boolean enabled = Boolean.parseBoolean(values.getOrDefault("enabled", ""));
    if (!enabled && actor.accountId().equals(targetId)) {
      throw new ModuleConfigurationSurfaceService.InvalidSubmissionException(
          "You cannot disable your own active administrator account.", Map.of());
    }
    try {
      accounts.setEnabled(targetId, enabled);
    } catch (IllegalArgumentException | IllegalStateException ex) {
      throw new ModuleConfigurationSurfaceService.InvalidSubmissionException(
          ex.getMessage(), Map.of());
    }
    String message =
        enabled ? "Account enabled." : "Account disabled. Existing sessions no longer have access.";
    A2uiProtocol.SurfaceEnvelope refreshed =
        buildAccountsEnvelope(actor, submission.surfaceId(), message);
    return new ModuleConfigurationSurfaceService.ActionOutcome(
        ModuleConfigurationSurfaceService.SubmissionStatus.SAVED, message, Map.of(), refreshed);
  }

  public ModuleConfigurationSurfaceService.ActionOutcome submitAccountPasswordReset(
      Actor actor,
      AccountRole role,
      ModuleConfigurationSurfaceService.ActionSubmission submission) {
    requireAdministrator(role);
    TrustedSurfaceRegistry.ValidationOutcome tokenOutcome =
        registry.consume(
            actor,
            submission.actionToken(),
            submission.surfaceId(),
            RESOURCE_ACCOUNTS,
            A2uiProtocol.ActionType.RESET_ACCOUNT_PASSWORD);
    if (!tokenOutcome.accepted()) {
      throw new ModuleConfigurationSurfaceService.RejectedTokenException(tokenOutcome.reason());
    }
    Map<String, String> values = submission.values() == null ? Map.of() : submission.values();
    Map<String, String> secrets =
        submission.replacementSecrets() == null ? Map.of() : submission.replacementSecrets();
    AccountId targetId = parseAccountId(values.getOrDefault("accountId", ""));
    String temporaryPassword = secrets.getOrDefault("temporaryPassword", "");
    String passwordConfirmation = secrets.getOrDefault("passwordConfirmation", "");
    if (!temporaryPassword.equals(passwordConfirmation)) {
      return invalidAccountOutcome(actor, submission.surfaceId(), "Passwords do not match");
    }
    if (temporaryPassword.length() < 12 || temporaryPassword.length() > 256) {
      return invalidAccountOutcome(
          actor, submission.surfaceId(), "Password must contain between 12 and 256 characters");
    }
    try {
      accounts.resetPassword(targetId, temporaryPassword);
    } catch (IllegalArgumentException | IllegalStateException ex) {
      return invalidAccountOutcome(actor, submission.surfaceId(), ex.getMessage());
    }
    String message =
        "Password reset. The account must change its temporary password at the next sign-in.";
    A2uiProtocol.SurfaceEnvelope refreshed =
        buildAccountsEnvelope(actor, submission.surfaceId(), message);
    return new ModuleConfigurationSurfaceService.ActionOutcome(
        ModuleConfigurationSurfaceService.SubmissionStatus.SAVED, message, Map.of(), refreshed);
  }

  private ModuleConfigurationSurfaceService.ActionOutcome invalidAccountOutcome(
      Actor actor, String surfaceId, String errorMessage) {
    A2uiProtocol.SurfaceEnvelope refreshed = buildAccountsEnvelope(actor, surfaceId, "");
    return new ModuleConfigurationSurfaceService.ActionOutcome(
        ModuleConfigurationSurfaceService.SubmissionStatus.VALIDATION_FAILED,
        errorMessage,
        Map.of(),
        refreshed);
  }

  public ModuleConfigurationSurfaceService.ActionOutcome submitAccountRole(
      Actor actor,
      AccountRole role,
      ModuleConfigurationSurfaceService.ActionSubmission submission) {
    requireAdministrator(role);
    TrustedSurfaceRegistry.ValidationOutcome tokenOutcome =
        registry.consume(
            actor,
            submission.actionToken(),
            submission.surfaceId(),
            RESOURCE_ACCOUNTS,
            A2uiProtocol.ActionType.UPDATE_ACCOUNT_ROLE);
    if (!tokenOutcome.accepted()) {
      throw new ModuleConfigurationSurfaceService.RejectedTokenException(tokenOutcome.reason());
    }
    Map<String, String> values = submission.values() == null ? Map.of() : submission.values();
    AccountId targetId = parseAccountId(values.getOrDefault("accountId", ""));
    AccountRole targetRole = parseAccountRole(values.getOrDefault("role", ""));
    if (actor.accountId().equals(targetId) && targetRole != AccountRole.ADMIN) {
      throw new ModuleConfigurationSurfaceService.InvalidSubmissionException(
          "You cannot demote your own active administrator account.", Map.of());
    }
    try {
      accounts.setRole(targetId, targetRole);
    } catch (IllegalArgumentException | IllegalStateException ex) {
      throw new ModuleConfigurationSurfaceService.InvalidSubmissionException(
          ex.getMessage(), Map.of());
    }
    String message = "Updated account role to " + targetRole.name() + ".";
    A2uiProtocol.SurfaceEnvelope refreshed =
        buildAccountsEnvelope(actor, submission.surfaceId(), message);
    return new ModuleConfigurationSurfaceService.ActionOutcome(
        ModuleConfigurationSurfaceService.SubmissionStatus.SAVED, message, Map.of(), refreshed);
  }

  public A2uiProtocol.SurfaceEnvelope loadJobsOverview(Actor actor) {
    String surfaceId = "jobs-" + UUID.randomUUID().toString().substring(0, 8);
    List<ActorTaskReference> refs = actorTasks.list(actor);
    List<Map<String, Object>> jobs =
        refs.stream()
            .map(ref -> new ActorJob(ref, actorTasks.get(actor, ref)))
            .sorted(
                Comparator.comparing(job -> job.task().getCreatedAt(), Comparator.reverseOrder()))
            .limit(MAX_JOBS_SHOWN)
            .map(this::toJobItem)
            .toList();

    Map<String, Object> root = new LinkedHashMap<>();
    root.put("id", A2uiProtocol.ROOT_COMPONENT_ID);
    root.put("component", A2uiProtocol.COMPONENT_JOBS);
    root.put("surfaceId", surfaceId);
    root.put("totalCount", refs.size());
    root.put("fallbackUrl", A2uiProtocol.SurfaceKind.JOBS_OVERVIEW.fallbackPath());
    root.put("jobs", jobs);

    return new A2uiProtocol.SurfaceEnvelope(
        surfaceId,
        A2uiProtocol.CATALOG_ID,
        A2uiProtocol.PROTOCOL_VERSION,
        "jobs",
        "",
        List.of(
            A2uiProtocol.createSurfaceMessage(surfaceId),
            A2uiProtocol.updateComponentsMessage(surfaceId, List.of(Map.copyOf(root)))));
  }

  public A2uiProtocol.SurfaceEnvelope loadOperationsOverview(Actor actor, AccountRole role) {
    requireAdministrator(role);
    String surfaceId = "operations-" + UUID.randomUUID().toString().substring(0, 8);

    List<Map<String, Object>> providers = new ArrayList<>();
    for (ZalavaProvider provider : runtime.providers()) {
      Map<String, Object> item = new LinkedHashMap<>();
      item.put("providerId", provider.descriptor().providerId());
      item.put("moduleId", provider.descriptor().moduleId());
      item.put("displayName", provider.descriptor().displayName());
      item.put("providerType", provider.descriptor().providerType());
      item.put("toolCount", provider.listTools().size());
      providers.add(Map.copyOf(item));
    }

    int runningModules = 0;
    for (ZalavaModule module : runtime.modules()) {
      if (runtime instanceof ManagedZalavaRuntime managed) {
        String state = managed.state(module.descriptor().moduleId()).state().name();
        if ("RUNNING".equals(state) || "ACTIVE".equals(state) || "LOADED".equals(state)) {
          runningModules++;
        }
      } else {
        runningModules++;
      }
    }

    List<Map<String, Object>> nativeScreens =
        List.of(
            Map.of(
                "label", "Model providers & credentials",
                "href", "/settings/models",
                "reason", "Multi-provider secret rotation and endpoint diagnostics"),
            Map.of(
                "label", "Knowledge base",
                "href", "/knowledge",
                "reason", "Multipart uploads, extraction streams, and search browsing"),
            Map.of(
                "label", "Memory editor",
                "href", "/memory",
                "reason", "Rich markdown editing and semantic recall inspection"),
            Map.of(
                "label", "Monitoring & live logs",
                "href", "/monitoring",
                "reason", "Live log streaming and external Grafana dashboards"));

    Map<String, Object> root = new LinkedHashMap<>();
    root.put("id", A2uiProtocol.ROOT_COMPONENT_ID);
    root.put("component", A2uiProtocol.COMPONENT_OPERATIONS);
    root.put("surfaceId", surfaceId);
    root.put("moduleCount", runtime.modules().size());
    root.put("activeModuleCount", runningModules);
    root.put("providerCount", providers.size());
    root.put("fallbackUrl", A2uiProtocol.SurfaceKind.OPERATIONS_OVERVIEW.fallbackPath());
    root.put("providers", List.copyOf(providers));
    root.put("nativeScreens", nativeScreens);

    return new A2uiProtocol.SurfaceEnvelope(
        surfaceId,
        A2uiProtocol.CATALOG_ID,
        A2uiProtocol.PROTOCOL_VERSION,
        "operations",
        "",
        List.of(
            A2uiProtocol.createSurfaceMessage(surfaceId),
            A2uiProtocol.updateComponentsMessage(surfaceId, List.of(Map.copyOf(root)))));
  }

  private A2uiProtocol.SurfaceEnvelope buildAccountsEnvelope(
      Actor actor, String surfaceId, String statusMessage) {
    TrustedSurfaceRegistry.IssuedBinding statusBinding =
        registry.issue(
            actor, surfaceId, RESOURCE_ACCOUNTS, A2uiProtocol.ActionType.UPDATE_ACCOUNT_STATUS);
    TrustedSurfaceRegistry.IssuedBinding roleBinding =
        registry.issue(
            actor, surfaceId, RESOURCE_ACCOUNTS, A2uiProtocol.ActionType.UPDATE_ACCOUNT_ROLE);
    TrustedSurfaceRegistry.IssuedBinding passwordBinding =
        registry.issue(
            actor, surfaceId, RESOURCE_ACCOUNTS, A2uiProtocol.ActionType.RESET_ACCOUNT_PASSWORD);

    List<Map<String, Object>> accountItems =
        accounts.list().stream()
            .sorted(Comparator.comparing(Account::loginName))
            .map(account -> toAccountItem(actor, account))
            .toList();

    Map<String, Object> root = new LinkedHashMap<>();
    root.put("id", A2uiProtocol.ROOT_COMPONENT_ID);
    root.put("component", A2uiProtocol.COMPONENT_ACCOUNTS);
    root.put("surfaceId", surfaceId);
    root.put("statusActionId", A2uiProtocol.ActionType.UPDATE_ACCOUNT_STATUS.wireValue());
    root.put("statusActionToken", statusBinding.actionToken());
    root.put("roleActionId", A2uiProtocol.ActionType.UPDATE_ACCOUNT_ROLE.wireValue());
    root.put("roleActionToken", roleBinding.actionToken());
    root.put("passwordActionId", A2uiProtocol.ActionType.RESET_ACCOUNT_PASSWORD.wireValue());
    root.put("passwordActionToken", passwordBinding.actionToken());
    root.put("statusMessage", statusMessage);
    root.put("fallbackUrl", A2uiProtocol.SurfaceKind.ACCOUNTS.fallbackPath());
    root.put("accounts", accountItems);

    return new A2uiProtocol.SurfaceEnvelope(
        surfaceId,
        A2uiProtocol.CATALOG_ID,
        A2uiProtocol.PROTOCOL_VERSION,
        RESOURCE_ACCOUNTS,
        statusBinding.expiresAt().toString(),
        List.of(
            A2uiProtocol.createSurfaceMessage(surfaceId),
            A2uiProtocol.updateComponentsMessage(surfaceId, List.of(Map.copyOf(root)))));
  }

  private Map<String, Object> toAccountItem(Actor actor, Account account) {
    Map<String, Object> item = new LinkedHashMap<>();
    item.put("accountId", account.id().toString());
    item.put("loginName", account.loginName());
    item.put("role", account.role().name());
    item.put("enabled", account.enabled());
    item.put("passwordChangeRequired", account.passwordChangeRequired());
    item.put("self", actor.accountId().equals(account.id()));
    boolean isMember = account.role() == AccountRole.MEMBER;
    String idText = account.id().toString();
    item.put(
        "viewPermissionsUrl",
        isMember ? "/zalava/accounts/permissions/view?subject=" + idText : "");
    item.put(
        "managePermissionsUrl", isMember ? "/zalava/accounts/permissions?subject=" + idText : "");
    return Map.copyOf(item);
  }

  private Map<String, Object> toJobItem(ActorJob job) {
    Map<String, Object> item = new LinkedHashMap<>();
    item.put("taskId", job.reference().value());
    item.put("name", job.task().getName() == null ? "Background job" : job.task().getName());
    item.put("description", job.task().getDescription() == null ? "" : job.task().getDescription());
    item.put("status", job.task().getStatus().name());
    item.put(
        "createdAt", CREATED_AT.format(job.task().getCreatedAt().atZone(ZoneId.systemDefault())));
    item.put("detailUrl", "/jobs/" + job.reference().value());
    return Map.copyOf(item);
  }

  private AccountId parseAccountId(String raw) {
    if (raw == null || raw.isBlank()) {
      throw new ModuleConfigurationSurfaceService.InvalidSubmissionException(
          "A valid accountId is required.", Map.of());
    }
    try {
      return new AccountId(UUID.fromString(raw.trim()));
    } catch (IllegalArgumentException ex) {
      throw new ModuleConfigurationSurfaceService.InvalidSubmissionException(
          "Invalid accountId format.", Map.of());
    }
  }

  private AccountRole parseAccountRole(String raw) {
    if (raw == null || raw.isBlank()) {
      throw new ModuleConfigurationSurfaceService.InvalidSubmissionException(
          "A valid role (ADMIN or MEMBER) is required.", Map.of());
    }
    try {
      return AccountRole.valueOf(raw.trim().toUpperCase(Locale.ROOT));
    } catch (IllegalArgumentException ex) {
      throw new ModuleConfigurationSurfaceService.InvalidSubmissionException(
          "Unsupported account role: " + raw, Map.of());
    }
  }

  private void requireAdministrator(AccountRole role) {
    if (role != AccountRole.ADMIN) {
      throw new ModuleConfigurationSurfaceService.ForbiddenSurfaceAccessException(
          "Administrator role is required for this management surface.");
    }
  }

  private record ActorJob(ActorTaskReference reference, Task task) {}
}
