package org.zalava.capabilities.management.application;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.stream.Collectors;
import org.zalava.api.ModuleConfigurationDescriptor;
import org.zalava.api.ZalavaModule;
import org.zalava.capabilities.management.application.port.in.ManagementApprovedExecution;
import org.zalava.capabilities.management.application.port.in.ManagementWriteOperations;
import org.zalava.capabilities.management.application.port.out.ManagementApprovalGateway;
import org.zalava.capabilities.management.application.port.out.ModuleConfigurationWriter;
import org.zalava.capabilities.operation.application.port.in.MemberToolAccess;
import org.zalava.identity.accounts.application.ActorExecutionContext;
import org.zalava.identity.accounts.application.port.in.AccountLifecycle;
import org.zalava.identity.accounts.domain.AccessDecision;
import org.zalava.identity.accounts.domain.Account;
import org.zalava.identity.accounts.domain.AccountRole;
import org.zalava.identity.accounts.domain.Actor;
import org.zalava.identity.channels.application.InvocationChannelContext;
import org.zalava.modules.catalog.ModuleConfigurationSnapshot;
import org.zalava.modules.catalog.ModuleConfigurationValidator;
import org.zalava.modules.catalog.ModuleReleaseInstallRequest;
import org.zalava.modules.catalog.application.port.out.ModuleConfigurations;
import org.zalava.modules.catalog.install.application.port.in.EnabledModuleManagement;
import org.zalava.modules.catalog.install.application.port.in.ModuleLocatorInstallation;
import org.zalava.modules.catalog.install.application.port.in.ModuleReleaseInstallation;
import org.zalava.modules.runtime.application.port.in.RuntimeQueries;
import org.zalava.modules.web.application.port.in.ModulePageAccess;

/**
 * Coordinates administrator-only, approval-gated module installation, configuration, and lifecycle
 * operations.
 *
 * <p>LLM tool calls only validate inputs and create persisted exact-invocation pending approvals.
 * Actual mutations execute exclusively through {@link #executeApproved(Actor, AccountRole, String)}
 * after out-of-model approval and fresh server-side authorization/state re-verification.
 */
public final class DefaultManagementWriteOperations
    implements ManagementWriteOperations, ManagementApprovedExecution {

  public static final String TOOL_INSTALL = "management_modules_install";
  public static final String TOOL_CONFIGURE = "management_modules_configure";
  public static final String TOOL_LIFECYCLE = "management_modules_lifecycle";
  public static final String TOOL_PERMISSION_TOOL = "management_permissions_tool_access";
  public static final String TOOL_PERMISSION_PAGE = "management_permissions_page_access";
  public static final String TARGET_MEMBER_DEFAULT = "MEMBER_DEFAULT";
  public static final Duration APPROVAL_TTL = Duration.ofMinutes(5);
  private static final int MAX_CONFIG_KEYS = 50;
  private static final ModuleConfigurationValidator VALIDATOR = new ModuleConfigurationValidator();
  private static final Set<String> SENSITIVE_TOKENS =
      Set.of("secret", "password", "token", "apikey", "api_key", "credential", "privatekey");

  private final ActorExecutionContext actors;
  private final AccountLifecycle accounts;
  private final RuntimeQueries runtime;
  private final ModuleConfigurations configurations;
  private final ModuleConfigurationWriter configurationWriter;
  private final ModuleLocatorInstallation locatorInstallation;
  private final ModuleReleaseInstallation releaseInstallation;
  private final EnabledModuleManagement enabledModules;
  private final MemberToolAccess memberToolAccess;
  private final ModulePageAccess modulePageAccess;
  private final ManagementApprovalGateway approvals;
  private final Clock clock;

  public DefaultManagementWriteOperations(
      ActorExecutionContext actors,
      AccountLifecycle accounts,
      RuntimeQueries runtime,
      ModuleConfigurations configurations,
      ModuleConfigurationWriter configurationWriter,
      ModuleLocatorInstallation locatorInstallation,
      ModuleReleaseInstallation releaseInstallation,
      EnabledModuleManagement enabledModules,
      MemberToolAccess memberToolAccess,
      ModulePageAccess modulePageAccess,
      ManagementApprovalGateway approvals,
      Clock clock) {
    this.actors = Objects.requireNonNull(actors);
    this.accounts = Objects.requireNonNull(accounts);
    this.runtime = Objects.requireNonNull(runtime);
    this.configurations = Objects.requireNonNull(configurations);
    this.configurationWriter = Objects.requireNonNull(configurationWriter);
    this.locatorInstallation = Objects.requireNonNull(locatorInstallation);
    this.releaseInstallation = Objects.requireNonNull(releaseInstallation);
    this.enabledModules = Objects.requireNonNull(enabledModules);
    this.memberToolAccess = Objects.requireNonNull(memberToolAccess);
    this.modulePageAccess = Objects.requireNonNull(modulePageAccess);
    this.approvals = Objects.requireNonNull(approvals);
    this.clock = Objects.requireNonNull(clock);
  }

  @Override
  public PendingApproval requestInstall(String moduleId, String version) {
    Account admin = requireCurrentAdministrator();
    String id = requireValidIdentifier(moduleId, "moduleId", 120);
    String ver = requireValidIdentifier(version, "version", 64);
    Map<String, Object> canonicalArgs = new LinkedHashMap<>();
    canonicalArgs.put("moduleId", id);
    canonicalArgs.put("version", ver);
    String requestId =
        approvals.createPending(
            new Actor(admin.id()),
            currentConversationId(),
            TOOL_INSTALL,
            "Install and enable module " + id + " version " + ver + " from catalog",
            canonicalArgs,
            clock.instant().plus(APPROVAL_TTL));
    return new PendingApproval(
        requestId,
        TOOL_INSTALL,
        id,
        "Approval required to install module "
            + id
            + " ("
            + ver
            + "). A Zalava restart will be required to load newly installed modules.");
  }

  @Override
  public PendingApproval requestConfigure(String moduleId, Map<String, Object> values) {
    Account admin = requireCurrentAdministrator();
    String id = requireValidIdentifier(moduleId, "moduleId", 120);
    if (values == null || values.isEmpty() || values.size() > MAX_CONFIG_KEYS) {
      throw new IllegalArgumentException(
          "values must contain between 1 and " + MAX_CONFIG_KEYS + " configuration entries");
    }
    ZalavaModule loaded = findLoadedModule(id);
    Map<String, Object> sanitizedUpdates = canonicalizeConfigValues(values, loaded.configuration());
    ModuleConfigurationSnapshot previous = latestSnapshot(id, loaded);
    Map<String, Object> merged = mergeFactories(previous.factories(), sanitizedUpdates);
    VALIDATOR.validateDocument(loaded.configuration(), merged);

    Map<String, Object> canonicalArgs = new LinkedHashMap<>();
    canonicalArgs.put("moduleId", id);
    canonicalArgs.put("values", sanitizedUpdates);
    String requestId =
        approvals.createPending(
            new Actor(admin.id()),
            currentConversationId(),
            TOOL_CONFIGURE,
            "Update non-secret configuration for module " + id,
            canonicalArgs,
            clock.instant().plus(APPROVAL_TTL));
    return new PendingApproval(
        requestId,
        TOOL_CONFIGURE,
        id,
        "Approval required to update configuration for module " + id + ".");
  }

  @Override
  public PendingApproval requestLifecycle(String moduleId, LifecycleAction action) {
    Account admin = requireCurrentAdministrator();
    String id = requireValidIdentifier(moduleId, "moduleId", 120);
    if (action == null) {
      throw new IllegalArgumentException("action must be START, STOP, or DISABLE");
    }
    if (action != LifecycleAction.DISABLE) {
      findLoadedModule(id);
    }
    Map<String, Object> canonicalArgs = new LinkedHashMap<>();
    canonicalArgs.put("moduleId", id);
    canonicalArgs.put("action", action.name());
    String requestId =
        approvals.createPending(
            new Actor(admin.id()),
            currentConversationId(),
            TOOL_LIFECYCLE,
            action.name() + " module " + id,
            canonicalArgs,
            clock.instant().plus(APPROVAL_TTL));
    String note =
        action == LifecycleAction.DISABLE ? " Disabling takes effect after a Zalava restart." : "";
    return new PendingApproval(
        requestId,
        TOOL_LIFECYCLE,
        id,
        "Approval required to "
            + action.name().toLowerCase(Locale.ROOT)
            + " module "
            + id
            + "."
            + note);
  }

  @Override
  public PendingApproval requestToolAccess(
      String moduleId,
      String providerId,
      String toolName,
      String target,
      PermissionDecision decision) {
    Account admin = requireCurrentAdministrator();
    String adminId = admin.id().value().toString();
    String modId = requireValidIdentifier(moduleId, "moduleId", 120);
    String provId = requireValidIdentifier(providerId, "providerId", 120);
    String tool = requireValidIdentifier(toolName, "toolName", 160);
    String normalizedTarget = requireValidPermissionTarget(target, decision);
    validateToolChoiceForGrant(adminId, modId, provId, tool, decision);

    Map<String, Object> canonicalArgs = new LinkedHashMap<>();
    canonicalArgs.put("moduleId", modId);
    canonicalArgs.put("providerId", provId);
    canonicalArgs.put("toolName", tool);
    canonicalArgs.put("target", normalizedTarget);
    canonicalArgs.put("decision", decision.name());
    String requestId =
        approvals.createPending(
            new Actor(admin.id()),
            currentConversationId(),
            TOOL_PERMISSION_TOOL,
            "Set tool permission "
                + modId
                + "/"
                + provId
                + "/"
                + tool
                + " to "
                + decision.name()
                + " for "
                + normalizedTarget,
            canonicalArgs,
            clock.instant().plus(APPROVAL_TTL));
    return new PendingApproval(
        requestId,
        TOOL_PERMISSION_TOOL,
        modId,
        "Approval required to set tool "
            + provId
            + "/"
            + tool
            + " to "
            + decision.name()
            + " for "
            + normalizedTarget
            + ".");
  }

  @Override
  public PendingApproval requestPageAccess(
      String moduleId, String pageId, String target, PermissionDecision decision) {
    Account admin = requireCurrentAdministrator();
    String adminId = admin.id().value().toString();
    String modId = requireValidIdentifier(moduleId, "moduleId", 120);
    String page = requireValidIdentifier(pageId, "pageId", 120);
    String normalizedTarget = requireValidPermissionTarget(target, decision);
    validatePageExists(adminId, modId, page);

    Map<String, Object> canonicalArgs = new LinkedHashMap<>();
    canonicalArgs.put("moduleId", modId);
    canonicalArgs.put("pageId", page);
    canonicalArgs.put("target", normalizedTarget);
    canonicalArgs.put("decision", decision.name());
    String requestId =
        approvals.createPending(
            new Actor(admin.id()),
            currentConversationId(),
            TOOL_PERMISSION_PAGE,
            "Set page permission "
                + modId
                + "/"
                + page
                + " to "
                + decision.name()
                + " for "
                + normalizedTarget,
            canonicalArgs,
            clock.instant().plus(APPROVAL_TTL));
    return new PendingApproval(
        requestId,
        TOOL_PERMISSION_PAGE,
        modId,
        "Approval required to set page "
            + modId
            + "/"
            + page
            + " to "
            + decision.name()
            + " for "
            + normalizedTarget
            + ".");
  }

  @Override
  public boolean handles(String requestId) {
    return approvals
        .find(requestId)
        .map(
            record ->
                "true"
                    .equals(
                        record
                            .attributes()
                            .get(ManagementApprovalGateway.MANAGEMENT_OPERATION_ATTRIBUTE)))
        .orElse(false);
  }

  @Override
  public String executeApproved(Actor actor, AccountRole role, String requestId) {
    Objects.requireNonNull(actor, "actor");
    if (role != AccountRole.ADMIN) {
      throw new SecurityException("Administrator role is required for management operations");
    }
    Account current =
        accounts
            .findById(actor.accountId())
            .filter(Account::enabled)
            .filter(account -> account.role() == AccountRole.ADMIN)
            .orElseThrow(
                () -> new SecurityException("An enabled administrator account is required"));

    ManagementApprovalGateway.ApprovalRecord record =
        approvals
            .find(requestId)
            .orElseThrow(() -> new IllegalStateException("Approval request not found"));
    if (!"true"
        .equals(
            record.attributes().get(ManagementApprovalGateway.MANAGEMENT_OPERATION_ATTRIBUTE))) {
      throw new IllegalStateException("Approval request is not a management operation");
    }
    if (!current.id().value().toString().equals(record.actorId())) {
      throw new SecurityException("Approval request belongs to a different actor");
    }
    if (!"PENDING".equals(record.decision())) {
      throw new IllegalStateException("Approval request has already been decided");
    }
    Instant now = clock.instant();
    if (record.expiresAt() == null || now.isAfter(record.expiresAt())) {
      throw new IllegalStateException("Approval request has expired; please request again.");
    }

    approvals.allowOnce(requestId);

    boolean succeeded = false;
    try {
      String outcome =
          switch (record.toolName()) {
            case TOOL_INSTALL -> executeInstall(record.arguments());
            case TOOL_CONFIGURE -> executeConfigure(record.arguments());
            case TOOL_LIFECYCLE -> executeLifecycle(record.arguments());
            case TOOL_PERMISSION_TOOL -> executeToolAccess(current, record.arguments());
            case TOOL_PERMISSION_PAGE -> executePageAccess(current, record.arguments());
            default -> throw new IllegalArgumentException("Unsupported management operation");
          };
      succeeded = true;
      return outcome;
    } catch (RuntimeException failure) {
      return "The approved management action failed: "
          + sanitizeMessage(failure.getMessage())
          + ". It was not retried.";
    } finally {
      approvals.recordOutcome(requestId, succeeded);
    }
  }

  private String executeInstall(Map<String, Object> arguments) {
    String moduleId = requireStringArg(arguments, "moduleId", 120);
    String version = requireStringArg(arguments, "version", 64);
    ModuleReleaseInstallRequest prepared =
        locatorInstallation.create(new ModuleLocatorInstallation.Request(moduleId, version, null));
    ModuleReleaseInstallRequest installed = releaseInstallation.allow(prepared.requestId());
    if (installed.status() == ModuleReleaseInstallRequest.Status.SUCCEEDED) {
      return "Installed and enabled module "
          + moduleId
          + " ("
          + version
          + "). A Zalava restart is required before the module is loaded and active.";
    }
    throw new IllegalStateException(
        "Install ended in status "
            + installed.status()
            + (installed.message() == null || installed.message().isBlank()
                ? ""
                : ": " + installed.message()));
  }

  private String executeConfigure(Map<String, Object> arguments) {
    String moduleId = requireStringArg(arguments, "moduleId", 120);
    Object rawValues = arguments.get("values");
    if (!(rawValues instanceof Map<?, ?> rawMap) || rawMap.isEmpty()) {
      throw new IllegalArgumentException("Approved configuration arguments are missing values");
    }
    @SuppressWarnings("unchecked")
    Map<String, Object> updates = (Map<String, Object>) rawMap;
    ZalavaModule loaded = findLoadedModule(moduleId);
    Map<String, Object> sanitizedUpdates =
        canonicalizeConfigValues(updates, loaded.configuration());
    ModuleConfigurationSnapshot previous = latestSnapshot(moduleId, loaded);
    Map<String, Object> merged = mergeFactories(previous.factories(), sanitizedUpdates);
    VALIDATOR.validateDocument(loaded.configuration(), merged);
    ModuleConfigurationSnapshot next =
        new ModuleConfigurationSnapshot(
            moduleId,
            loaded.descriptor().version(),
            Integer.toHexString(loaded.configuration().jsonSchema().hashCode()),
            merged,
            previous.secretReferences());
    configurationWriter.saveCandidatePreservingSecrets(next, previous.secretReferences());
    boolean appliedLive = configurationWriter.applyCandidateIfSupported(moduleId);
    return appliedLive
        ? "Configuration saved and applied for module "
            + moduleId
            + ". Start or verify the module if it is not yet running."
        : "Configuration candidate saved for module "
            + moduleId
            + ". A Zalava restart is required for the new configuration to become active.";
  }

  private String executeLifecycle(Map<String, Object> arguments) {
    String moduleId = requireStringArg(arguments, "moduleId", 120);
    String actionRaw = requireStringArg(arguments, "action", 16);
    LifecycleAction action = LifecycleAction.valueOf(actionRaw);
    return switch (action) {
      case START -> {
        findLoadedModule(moduleId);
        configurationWriter.startModule(moduleId);
        yield "Started module " + moduleId + ".";
      }
      case STOP -> {
        findLoadedModule(moduleId);
        configurationWriter.stopModule(moduleId);
        yield "Stopped module " + moduleId + ".";
      }
      case DISABLE -> {
        EnabledModuleManagement.DisableOutcome outcome = enabledModules.disable(moduleId);
        yield outcome.changed()
            ? "Disabled module "
                + moduleId
                + ". The change takes effect after a Zalava restart; the module remains loaded until restart."
            : "Module " + moduleId + " was already disabled.";
      }
    };
  }

  private String executeToolAccess(Account admin, Map<String, Object> arguments) {
    String adminId = admin.id().value().toString();
    String moduleId = requireStringArg(arguments, "moduleId", 120);
    String providerId = requireStringArg(arguments, "providerId", 120);
    String toolName = requireStringArg(arguments, "toolName", 160);
    String target = requireStringArg(arguments, "target", 120);
    PermissionDecision decision =
        PermissionDecision.valueOf(requireStringArg(arguments, "decision", 16));
    String normalizedTarget = requireValidPermissionTarget(target, decision);
    validateToolChoiceForGrant(adminId, moduleId, providerId, toolName, decision);

    MemberToolAccess.ToolKey key = new MemberToolAccess.ToolKey(moduleId, providerId, toolName);
    if (TARGET_MEMBER_DEFAULT.equals(normalizedTarget)) {
      memberToolAccess.defaultAccess(adminId, key, decision == PermissionDecision.ALLOW);
      return "Updated MEMBER default for tool "
          + providerId
          + "/"
          + toolName
          + " to "
          + decision.name()
          + ".";
    }
    Account member = requireEnabledMember(normalizedTarget);
    String memberId = member.id().value().toString();
    if (decision == PermissionDecision.INHERIT) {
      memberToolAccess.inherit(adminId, memberId, key);
    } else {
      memberToolAccess.decide(adminId, memberId, key, decision == PermissionDecision.ALLOW);
    }
    return "Updated tool permission "
        + providerId
        + "/"
        + toolName
        + " for member "
        + member.loginName()
        + " to "
        + decision.name()
        + ".";
  }

  private String executePageAccess(Account admin, Map<String, Object> arguments) {
    String adminId = admin.id().value().toString();
    String moduleId = requireStringArg(arguments, "moduleId", 120);
    String pageId = requireStringArg(arguments, "pageId", 120);
    String target = requireStringArg(arguments, "target", 120);
    PermissionDecision decision =
        PermissionDecision.valueOf(requireStringArg(arguments, "decision", 16));
    String normalizedTarget = requireValidPermissionTarget(target, decision);
    validatePageExists(adminId, moduleId, pageId);

    if (TARGET_MEMBER_DEFAULT.equals(normalizedTarget)) {
      modulePageAccess.setDefault(adminId, moduleId, pageId, decision == PermissionDecision.ALLOW);
      return "Updated MEMBER default for page "
          + moduleId
          + "/"
          + pageId
          + " to "
          + decision.name()
          + ".";
    }
    Account member = requireEnabledMember(normalizedTarget);
    String memberId = member.id().value().toString();
    AccessDecision accessDecision =
        switch (decision) {
          case ALLOW -> AccessDecision.ALLOW;
          case DENY -> AccessDecision.DENY;
          case INHERIT -> AccessDecision.INHERIT;
        };
    modulePageAccess.setOverride(adminId, memberId, moduleId, pageId, accessDecision);
    return "Updated page permission "
        + moduleId
        + "/"
        + pageId
        + " for member "
        + member.loginName()
        + " to "
        + decision.name()
        + ".";
  }

  private void validateToolChoiceForGrant(
      String adminId,
      String moduleId,
      String providerId,
      String toolName,
      PermissionDecision decision) {
    MemberToolAccess.ToolKey key = new MemberToolAccess.ToolKey(moduleId, providerId, toolName);
    MemberToolAccess.ToolChoice choice =
        memberToolAccess.availableTools(adminId).stream()
            .filter(item -> item.key().equals(key))
            .findFirst()
            .orElseThrow(
                () ->
                    new IllegalArgumentException(
                        "Tool is not currently loaded: "
                            + moduleId
                            + "/"
                            + providerId
                            + "/"
                            + toolName));
    if (decision == PermissionDecision.ALLOW && !choice.eligible()) {
      throw new IllegalArgumentException(
          "Tool "
              + providerId
              + "/"
              + toolName
              + " is restricted to ADMIN by host policy and cannot be granted to members");
    }
  }

  private void validatePageExists(String adminId, String moduleId, String pageId) {
    boolean present =
        modulePageAccess.pages(adminId).stream()
            .anyMatch(page -> moduleId.equals(page.moduleId()) && pageId.equals(page.pageId()));
    if (!present) {
      throw new IllegalArgumentException(
          "Module page is not currently loaded: " + moduleId + "/" + pageId);
    }
  }

  private String requireValidPermissionTarget(String target, PermissionDecision decision) {
    if (decision == null) {
      throw new IllegalArgumentException("decision must be ALLOW, DENY, or INHERIT");
    }
    String trimmed = requireValidIdentifier(target, "target", 120);
    if (TARGET_MEMBER_DEFAULT.equalsIgnoreCase(trimmed)) {
      if (decision == PermissionDecision.INHERIT) {
        throw new IllegalArgumentException(
            "MEMBER_DEFAULT decision must be ALLOW or DENY (INHERIT applies only to a member account)");
      }
      return TARGET_MEMBER_DEFAULT;
    }
    Account member = requireEnabledMember(trimmed);
    return member.loginName();
  }

  private Account requireEnabledMember(String loginName) {
    Account account =
        accounts
            .findByLoginName(loginName)
            .orElseThrow(
                () -> new IllegalArgumentException("Member account not found: " + loginName));
    if (!account.enabled()) {
      throw new IllegalArgumentException("Target account is disabled: " + loginName);
    }
    if (account.role() != AccountRole.MEMBER) {
      throw new IllegalArgumentException(
          "Permission overrides apply only to MEMBER accounts, not " + account.role().name());
    }
    return account;
  }

  private ZalavaModule findLoadedModule(String moduleId) {
    return runtime.modules().stream()
        .filter(module -> moduleId.equals(module.descriptor().moduleId()))
        .findFirst()
        .orElseThrow(() -> new IllegalArgumentException("Loaded module not found: " + moduleId));
  }

  private ModuleConfigurationSnapshot latestSnapshot(String moduleId, ZalavaModule loaded) {
    return configurations
        .candidate(moduleId)
        .or(() -> configurations.active(moduleId))
        .orElseGet(
            () ->
                new ModuleConfigurationSnapshot(
                    moduleId,
                    loaded.descriptor().version(),
                    Integer.toHexString(loaded.configuration().jsonSchema().hashCode()),
                    Map.of(),
                    Map.of()));
  }

  private static Map<String, Object> canonicalizeConfigValues(
      Map<String, Object> values, ModuleConfigurationDescriptor descriptor) {
    if (descriptor == null || !ConfigurationSchemaProjection.hasProperties(descriptor)) {
      throw new IllegalArgumentException("Module does not declare configurable properties");
    }
    Set<String> secretPaths =
        ConfigurationSchemaProjection.fields(descriptor, null).stream()
            .filter(field -> field.secret())
            .map(field -> field.path())
            .collect(Collectors.toUnmodifiableSet());
    Map<String, Object> sorted = new TreeMap<>();
    for (Map.Entry<String, Object> entry : values.entrySet()) {
      String key = requireValidIdentifier(entry.getKey(), "configuration key", 120);
      if (secretPaths.contains(key) || looksSecretKey(key)) {
        throw new IllegalArgumentException(
            "Secret field '"
                + key
                + "' cannot be updated through chat; use the direct Modules configuration UI.");
      }
      Object val = entry.getValue();
      if (val == null) {
        throw new IllegalArgumentException(
            "Configuration value for '" + key + "' must not be null");
      }
      if (val instanceof Map<?, ?> nested) {
        sorted.put(key, canonicalizeNested(key, nested, secretPaths));
      } else {
        sorted.put(key, val);
      }
    }
    return Map.copyOf(sorted);
  }

  private static Map<String, Object> canonicalizeNested(
      String prefix, Map<?, ?> nested, Set<String> secretPaths) {
    Map<String, Object> sorted = new TreeMap<>();
    for (Map.Entry<?, ?> entry : nested.entrySet()) {
      String childKey =
          requireValidIdentifier(String.valueOf(entry.getKey()), "configuration key", 120);
      String fullPath = prefix + "." + childKey;
      if (secretPaths.contains(fullPath) || looksSecretKey(childKey)) {
        throw new IllegalArgumentException(
            "Secret field '"
                + fullPath
                + "' cannot be updated through chat; use the direct Modules configuration UI.");
      }
      Object val = entry.getValue();
      if (val == null) {
        throw new IllegalArgumentException(
            "Configuration value for '" + fullPath + "' must not be null");
      }
      sorted.put(childKey, val);
    }
    return Map.copyOf(sorted);
  }

  @SuppressWarnings("unchecked")
  private static Map<String, Object> mergeFactories(
      Map<String, Object> base, Map<String, Object> updates) {
    Map<String, Object> merged = new LinkedHashMap<>(base);
    for (Map.Entry<String, Object> entry : updates.entrySet()) {
      Object existing = merged.get(entry.getKey());
      if (existing instanceof Map<?, ?> existingMap
          && entry.getValue() instanceof Map<?, ?> updateMap) {
        Map<String, Object> nested = new LinkedHashMap<>((Map<String, Object>) existingMap);
        nested.putAll((Map<String, Object>) updateMap);
        merged.put(entry.getKey(), nested);
      } else {
        merged.put(entry.getKey(), entry.getValue());
      }
    }
    return merged;
  }

  private static boolean looksSecretKey(String key) {
    if (key.endsWith("Ref")) return true;
    String normalized = key.toLowerCase(Locale.ROOT).replace("-", "_");
    for (String token : SENSITIVE_TOKENS) {
      if (normalized.contains(token)) return true;
    }
    return false;
  }

  private Account requireCurrentAdministrator() {
    return actors
        .currentPrincipal()
        .flatMap(principal -> accounts.findById(principal.actor().accountId()))
        .filter(Account::enabled)
        .filter(account -> account.role() == AccountRole.ADMIN)
        .orElseThrow(() -> new SecurityException("An enabled administrator account is required"));
  }

  private static String currentConversationId() {
    return InvocationChannelContext.conversation().orElse("");
  }

  private static String requireStringArg(Map<String, Object> arguments, String key, int maxLength) {
    Object raw = arguments.get(key);
    if (!(raw instanceof String value)) {
      throw new IllegalArgumentException("Missing approved argument: " + key);
    }
    return requireValidIdentifier(value, key, maxLength);
  }

  private static String requireValidIdentifier(String value, String name, int maxLength) {
    if (value == null || value.isBlank() || value.length() > maxLength) {
      throw new IllegalArgumentException(name + " must be a valid non-blank identifier");
    }
    String trimmed = value.trim();
    for (int i = 0; i < trimmed.length(); i++) {
      char ch = trimmed.charAt(i);
      if (Character.isISOControl(ch) || Character.isWhitespace(ch)) {
        throw new IllegalArgumentException(name + " contains invalid characters");
      }
    }
    return trimmed;
  }

  private static String sanitizeMessage(String message) {
    if (message == null || message.isBlank()) return "unexpected error";
    StringBuilder cleaned = new StringBuilder(Math.min(message.length(), 200));
    for (int i = 0; i < message.length() && cleaned.length() < 200; i++) {
      char ch = message.charAt(i);
      if (!Character.isISOControl(ch)) cleaned.append(ch);
    }
    return cleaned.toString().trim();
  }
}
