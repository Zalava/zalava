package org.zalava.capabilities.management.application;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import org.zalava.api.ModuleConfigurationDescriptor;
import org.zalava.api.ZalavaModule;
import org.zalava.api.ZalavaProvider;
import org.zalava.api.ZalavaToolDescriptor;
import org.zalava.api.extensions.managed.ManagedServiceDeclaration;
import org.zalava.capabilities.management.application.port.in.ManagementInspectionQueries;
import org.zalava.capabilities.management.application.port.out.CatalogListing;
import org.zalava.capabilities.management.application.port.out.RuntimeModuleStateLookup;
import org.zalava.capabilities.operation.application.port.in.MemberToolAccess;
import org.zalava.identity.accounts.application.ActorExecutionContext;
import org.zalava.identity.accounts.application.port.in.AccountLifecycle;
import org.zalava.identity.accounts.domain.Account;
import org.zalava.identity.accounts.domain.AccountRole;
import org.zalava.modules.catalog.ModuleConfigurationSnapshot;
import org.zalava.modules.catalog.application.port.in.ModuleConfigurationStatusQueries;
import org.zalava.modules.catalog.application.port.out.ModuleConfigurations;
import org.zalava.modules.catalog.install.application.port.in.ModuleQueries;
import org.zalava.modules.managedservices.application.port.in.DeclaredManagedServices;
import org.zalava.modules.managedservices.application.port.in.ManagedServiceQueries;
import org.zalava.modules.runtime.LoadedZalavaProvider;
import org.zalava.modules.runtime.application.port.in.RuntimeQueries;
import org.zalava.modules.web.application.RegisteredWebPage;
import org.zalava.modules.web.application.port.in.ModulePageAccess;
import org.zalava.modules.web.application.port.in.WebExtensionRoutes;

/**
 * Administrator-only read-only management inspection service reusing Zalava's authoritative module,
 * catalog, configuration, managed-service, and role/permission services.
 */
public final class DefaultManagementInspectionQueries implements ManagementInspectionQueries {

  static final int MAX_MODULES = 50;
  static final int MAX_RELEASES = 5;
  static final int MAX_ITEMS = 50;
  private static final int MAX_TEXT_LENGTH = 240;

  private final ActorExecutionContext actors;
  private final AccountLifecycle accounts;
  private final RuntimeQueries runtime;
  private final ModuleQueries installedModules;
  private final RuntimeModuleStateLookup moduleStates;
  private final ModuleConfigurationStatusQueries configurationStatus;
  private final ModuleConfigurations configurations;
  private final DeclaredManagedServices declaredManagedServices;
  private final ManagedServiceQueries managedServices;
  private final MemberToolAccess memberToolAccess;
  private final ModulePageAccess modulePageAccess;
  private final WebExtensionRoutes webRoutes;
  private final CatalogListing catalog;

  public DefaultManagementInspectionQueries(
      ActorExecutionContext actors,
      AccountLifecycle accounts,
      RuntimeQueries runtime,
      ModuleQueries installedModules,
      RuntimeModuleStateLookup moduleStates,
      ModuleConfigurationStatusQueries configurationStatus,
      ModuleConfigurations configurations,
      DeclaredManagedServices declaredManagedServices,
      ManagedServiceQueries managedServices,
      MemberToolAccess memberToolAccess,
      ModulePageAccess modulePageAccess,
      WebExtensionRoutes webRoutes,
      CatalogListing catalog) {
    this.actors = Objects.requireNonNull(actors);
    this.accounts = Objects.requireNonNull(accounts);
    this.runtime = Objects.requireNonNull(runtime);
    this.installedModules = Objects.requireNonNull(installedModules);
    this.moduleStates = Objects.requireNonNull(moduleStates);
    this.configurationStatus = Objects.requireNonNull(configurationStatus);
    this.configurations = Objects.requireNonNull(configurations);
    this.declaredManagedServices = Objects.requireNonNull(declaredManagedServices);
    this.managedServices = Objects.requireNonNull(managedServices);
    this.memberToolAccess = Objects.requireNonNull(memberToolAccess);
    this.modulePageAccess = Objects.requireNonNull(modulePageAccess);
    this.webRoutes = Objects.requireNonNull(webRoutes);
    this.catalog = Objects.requireNonNull(catalog);
  }

  @Override
  public ModulesOverview listModules(boolean includeCatalog) {
    requireAdministrator();
    Map<String, ZalavaModule> loadedById = loadedModulesById();
    Map<String, ModuleQueries.EnabledModule> enabledById = enabledModulesById();
    Set<String> activeIds = activeModuleIds();
    Set<String> allIds = new LinkedHashSet<>();
    allIds.addAll(loadedById.keySet());
    allIds.addAll(enabledById.keySet());

    List<InstalledModuleSummary> installed =
        allIds.stream()
            .sorted()
            .limit(MAX_MODULES)
            .map(
                moduleId -> {
                  ZalavaModule loaded = loadedById.get(moduleId);
                  ModuleQueries.EnabledModule enabled = enabledById.get(moduleId);
                  String displayName =
                      loaded != null
                          ? sanitize(loaded.descriptor().displayName())
                          : sanitize(moduleId);
                  String description =
                      loaded != null
                          ? sanitize(loaded.descriptor().description())
                          : "Installed module is not loaded in this runtime.";
                  String version =
                      loaded != null
                          ? sanitize(loaded.descriptor().version())
                          : sanitize(enabled.version());
                  String runtimeState =
                      loaded == null
                          ? "NOT_LOADED"
                          : (activeIds.contains(moduleId)
                              ? "ACTIVE"
                              : sanitize(moduleStates.state(moduleId)));
                  String configState =
                      loaded == null ? "UNKNOWN" : configurationStateFor(loaded, moduleId);
                  String compatibility =
                      enabled == null ? "" : sanitize(enabled.runtimeCompatibility());
                  return new InstalledModuleSummary(
                      moduleId,
                      displayName,
                      description,
                      version,
                      loaded != null,
                      enabled != null,
                      runtimeState,
                      configState,
                      compatibility);
                })
            .toList();

    if (!includeCatalog) {
      return new ModulesOverview(installed, "NOT_REQUESTED", List.of());
    }
    try {
      List<CatalogModuleSummary> catalogModules =
          catalog.modules().stream()
              .filter(entry -> entry != null && validModuleId(entry.moduleId()))
              .sorted(Comparator.comparing(CatalogListing.CatalogModule::moduleId))
              .limit(MAX_MODULES)
              .map(
                  entry ->
                      new CatalogModuleSummary(
                          entry.moduleId(),
                          sanitize(entry.displayName()),
                          sanitize(entry.description()),
                          allIds.contains(entry.moduleId())))
              .toList();
      return new ModulesOverview(installed, "OK", catalogModules);
    } catch (RuntimeException unavailable) {
      return new ModulesOverview(installed, "UNAVAILABLE", List.of());
    }
  }

  @Override
  public Optional<ModuleInspection> inspectModule(String moduleId) {
    requireAdministrator();
    String id = requireValidModuleId(moduleId);
    Map<String, ZalavaModule> loadedById = loadedModulesById();
    Map<String, ModuleQueries.EnabledModule> enabledById = enabledModulesById();
    ZalavaModule loaded = loadedById.get(id);
    ModuleQueries.EnabledModule enabled = enabledById.get(id);

    CatalogListing.CatalogModule catalogEntry = findCatalogEntry(id);
    if (loaded == null && enabled == null && catalogEntry == null) {
      return Optional.empty();
    }

    Set<String> activeIds = activeModuleIds();
    String displayName =
        loaded != null
            ? sanitize(loaded.descriptor().displayName())
            : catalogEntry != null ? sanitize(catalogEntry.displayName()) : id;
    String description =
        loaded != null
            ? sanitize(loaded.descriptor().description())
            : catalogEntry != null
                ? sanitize(catalogEntry.description())
                : "Installed module is not loaded in this runtime.";
    String version =
        loaded != null
            ? sanitize(loaded.descriptor().version())
            : enabled != null ? sanitize(enabled.version()) : "";
    String runtimeState =
        loaded == null
            ? (enabled != null ? "NOT_LOADED" : "NOT_INSTALLED")
            : (activeIds.contains(id) ? "ACTIVE" : sanitize(moduleStates.state(id)));
    String configState =
        loaded == null
            ? (enabled != null ? "UNKNOWN" : "NOT_INSTALLED")
            : configurationStateFor(loaded, id);

    Prerequisites prerequisites = buildPrerequisites(id, loaded, enabled);
    List<ServiceSummary> services =
        runtime.loadedServiceDescriptors().stream()
            .filter(service -> id.equals(service.moduleId()))
            .map(
                service ->
                    new ServiceSummary(
                        sanitize(service.serviceId()), sanitize(service.contractVersion())))
            .sorted(Comparator.comparing(ServiceSummary::serviceId))
            .limit(MAX_ITEMS)
            .toList();
    List<ProviderSummary> providers =
        runtime.loadedProviders().stream()
            .map(LoadedZalavaProvider::provider)
            .filter(provider -> id.equals(provider.descriptor().moduleId()))
            .sorted(Comparator.comparing(provider -> provider.descriptor().providerId()))
            .limit(MAX_ITEMS)
            .map(DefaultManagementInspectionQueries::providerSummary)
            .toList();
    List<PageSummary> pages =
        webRoutes.pages().stream()
            .filter(page -> id.equals(page.moduleId()))
            .sorted(Comparator.comparing(RegisteredWebPage::pageId))
            .limit(MAX_ITEMS)
            .map(
                page ->
                    new PageSummary(
                        sanitize(page.pageId()), sanitize(page.title()), sanitize(page.path())))
            .toList();

    CatalogReleaseLookup releaseLookup = loadCatalogReleases(id);
    return Optional.of(
        new ModuleInspection(
            id,
            displayName,
            description,
            version,
            loaded != null,
            enabled != null,
            runtimeState,
            configState,
            prerequisites,
            services,
            providers,
            pages,
            releaseLookup.status(),
            releaseLookup.releases()));
  }

  @Override
  public Optional<ModuleConfigurationInspection> inspectModuleConfiguration(String moduleId) {
    requireAdministrator();
    String id = requireValidModuleId(moduleId);
    ZalavaModule loaded = loadedModulesById().get(id);
    if (loaded == null) return Optional.empty();

    ModuleConfigurationDescriptor descriptor = loaded.configuration();
    String status = configurationStateFor(loaded, id);
    Optional<ModuleConfigurationSnapshot> candidate = configurations.candidate(id);
    Optional<ModuleConfigurationSnapshot> active = configurations.active(id);
    ModuleConfigurationSnapshot snapshot = candidate.or(() -> active).orElse(null);
    List<ConfigurationField> fields = ConfigurationSchemaProjection.fields(descriptor, snapshot);
    String schemaId =
        snapshot != null && snapshot.schemaId() != null && !snapshot.schemaId().isBlank()
            ? sanitize(snapshot.schemaId())
            : (descriptor != null && descriptor.jsonSchema().get("$id") instanceof String idValue
                ? sanitize(idValue)
                : "");
    return Optional.of(
        new ModuleConfigurationInspection(
            id,
            sanitize(loaded.descriptor().version()),
            schemaId,
            status,
            candidate.isPresent(),
            fields));
  }

  @Override
  public RolesAndPermissionsInspection inspectRolesAndPermissions(String moduleId) {
    Account admin = requireAdministrator();
    String filterModuleId =
        moduleId == null || moduleId.isBlank() ? null : requireValidModuleId(moduleId);
    String adminId = admin.id().value().toString();

    List<Account> allAccounts = accounts.list();
    List<RoleDefinition> roles =
        List.of(
            roleDefinition(
                AccountRole.ADMIN,
                "Full host administration, module lifecycle, configuration, and member access policy.",
                allAccounts),
            roleDefinition(
                AccountRole.MEMBER,
                "Standard household user with access only to explicitly permitted tools and pages.",
                allAccounts));

    Map<String, List<String>> declaredPermissionsByModule =
        enabledModulesById().entrySet().stream()
            .collect(
                Collectors.toMap(
                    Map.Entry::getKey,
                    entry ->
                        entry.getValue().declaredPermissions().stream()
                            .map(DefaultManagementInspectionQueries::sanitize)
                            .filter(value -> !value.isBlank())
                            .distinct()
                            .sorted()
                            .limit(MAX_ITEMS)
                            .toList()));

    Map<MemberToolAccess.ToolKey, Boolean> defaultToolAccess =
        memberToolAccess.defaults(adminId).stream()
            .collect(
                Collectors.toMap(
                    MemberToolAccess.Decision::key,
                    MemberToolAccess.Decision::allowed,
                    (first, second) -> second));

    Map<String, List<ToolPermissionDefinition>> toolsByModule = new LinkedHashMap<>();
    for (MemberToolAccess.ToolChoice choice : memberToolAccess.availableTools(adminId)) {
      String modId = choice.key().moduleId();
      if (filterModuleId != null && !filterModuleId.equals(modId)) continue;
      boolean defaultAllowed =
          choice.eligible() && Boolean.TRUE.equals(defaultToolAccess.get(choice.key()));
      toolsByModule
          .computeIfAbsent(modId, ignored -> new ArrayList<>())
          .add(
              new ToolPermissionDefinition(
                  sanitize(choice.key().providerId()),
                  sanitize(choice.key().toolName()),
                  sanitize(choice.description()),
                  choice.eligible(),
                  defaultAllowed));
    }

    Map<String, List<PagePermissionDefinition>> pagesByModule = new LinkedHashMap<>();
    for (RegisteredWebPage page : modulePageAccess.pages(adminId)) {
      String modId = page.moduleId();
      if (filterModuleId != null && !filterModuleId.equals(modId)) continue;
      boolean defaultAllowed = modulePageAccess.memberDefault(adminId, modId, page.pageId());
      pagesByModule
          .computeIfAbsent(modId, ignored -> new ArrayList<>())
          .add(
              new PagePermissionDefinition(
                  sanitize(page.pageId()),
                  sanitize(page.title()),
                  sanitize(page.path()),
                  defaultAllowed));
    }

    Set<String> moduleIds = new LinkedHashSet<>();
    if (filterModuleId != null) {
      if (declaredPermissionsByModule.containsKey(filterModuleId)
          || toolsByModule.containsKey(filterModuleId)
          || pagesByModule.containsKey(filterModuleId)
          || loadedModulesById().containsKey(filterModuleId)) {
        moduleIds.add(filterModuleId);
      }
    } else {
      moduleIds.addAll(loadedModulesById().keySet());
      moduleIds.addAll(declaredPermissionsByModule.keySet());
      moduleIds.addAll(toolsByModule.keySet());
      moduleIds.addAll(pagesByModule.keySet());
    }

    List<ModulePermissions> modulePermissions =
        moduleIds.stream()
            .sorted()
            .limit(MAX_MODULES)
            .map(
                id ->
                    new ModulePermissions(
                        id,
                        declaredPermissionsByModule.getOrDefault(id, List.of()),
                        toolsByModule.getOrDefault(id, List.of()).stream()
                            .sorted(
                                Comparator.comparing(ToolPermissionDefinition::providerId)
                                    .thenComparing(ToolPermissionDefinition::toolName))
                            .limit(MAX_ITEMS)
                            .toList(),
                        pagesByModule.getOrDefault(id, List.of()).stream()
                            .sorted(Comparator.comparing(PagePermissionDefinition::pageId))
                            .limit(MAX_ITEMS)
                            .toList()))
            .toList();

    return new RolesAndPermissionsInspection(roles, modulePermissions);
  }

  @Override
  public Optional<PermissionSuggestions> suggestPermissions(String moduleId) {
    Account admin = requireAdministrator();
    String id = requireValidModuleId(moduleId);
    String adminId = admin.id().value().toString();

    ZalavaModule loaded = loadedModulesById().get(id);
    ModuleQueries.EnabledModule enabled = enabledModulesById().get(id);
    if (loaded == null && enabled == null) {
      return Optional.empty();
    }

    String runtimeState =
        loaded == null
            ? "NOT_LOADED"
            : (activeModuleIds().contains(id) ? "ACTIVE" : sanitize(moduleStates.state(id)));
    String configState = loaded == null ? "UNKNOWN" : configurationStateFor(loaded, id);

    List<String> nextSteps = new ArrayList<>();
    if (loaded == null) {
      nextSteps.add(
          "Restart Zalava to load the enabled module before configuring or granting permissions.");
    } else {
      if ("SETUP_REQUIRED".equals(configState)
          || "CONFIGURATION_INVALID".equals(configState)
          || "ACTIVATION_FAILED".equals(configState)) {
        nextSteps.add(
            "Inspect and complete module configuration ("
                + configState
                + ") before granting member access.");
      } else if ("RESTART_REQUIRED".equals(configState)) {
        nextSteps.add("Restart Zalava to activate pending configuration changes.");
      }
      if ("STOPPED".equals(runtimeState) || "SETUP_REQUIRED".equals(runtimeState)) {
        nextSteps.add("Start the module once configuration is valid.");
      }
    }

    List<String> declaredPermissions =
        enabled == null
            ? List.of()
            : enabled.declaredPermissions().stream()
                .map(DefaultManagementInspectionQueries::sanitize)
                .filter(value -> !value.isBlank())
                .distinct()
                .sorted()
                .limit(MAX_ITEMS)
                .toList();

    Map<MemberToolAccess.ToolKey, Boolean> defaultToolAccess =
        memberToolAccess.defaults(adminId).stream()
            .collect(
                Collectors.toMap(
                    MemberToolAccess.Decision::key,
                    MemberToolAccess.Decision::allowed,
                    (first, second) -> second));

    List<ToolPermissionSuggestion> tools =
        memberToolAccess.availableTools(adminId).stream()
            .filter(choice -> id.equals(choice.key().moduleId()))
            .sorted(
                Comparator.comparing((MemberToolAccess.ToolChoice c) -> c.key().providerId())
                    .thenComparing(c -> c.key().toolName()))
            .limit(MAX_ITEMS)
            .map(
                choice -> {
                  boolean currentDefault =
                      choice.eligible() && Boolean.TRUE.equals(defaultToolAccess.get(choice.key()));
                  String rationale =
                      choice.eligible()
                          ? "Least-privilege default is deny; grant to MEMBER_DEFAULT or specific members only when needed."
                          : "Host policy restricts this tool to ADMIN only; it cannot be granted to MEMBER accounts.";
                  return new ToolPermissionSuggestion(
                      sanitize(choice.key().providerId()),
                      sanitize(choice.key().toolName()),
                      sanitize(choice.description()),
                      choice.eligible(),
                      currentDefault,
                      false,
                      rationale);
                })
            .toList();

    List<PagePermissionSuggestion> pages =
        modulePageAccess.pages(adminId).stream()
            .filter(page -> id.equals(page.moduleId()))
            .sorted(Comparator.comparing(RegisteredWebPage::pageId))
            .limit(MAX_ITEMS)
            .map(
                page ->
                    new PagePermissionSuggestion(
                        sanitize(page.pageId()),
                        sanitize(page.title()),
                        sanitize(page.path()),
                        modulePageAccess.memberDefault(adminId, id, page.pageId()),
                        false,
                        "Least-privilege default is deny; grant page access explicitly when members need this view."))
            .toList();

    if (loaded != null && (!tools.isEmpty() || !pages.isEmpty())) {
      nextSteps.add(
          "Review least-privilege member tool/page permissions and request explicit approval for any grant.");
    }

    List<MemberAccountSummary> members =
        accounts.list().stream()
            .filter(account -> account.role() == AccountRole.MEMBER)
            .sorted(Comparator.comparing(Account::loginName))
            .limit(MAX_ITEMS)
            .map(
                account ->
                    new MemberAccountSummary(sanitize(account.loginName()), account.enabled()))
            .toList();

    return Optional.of(
        new PermissionSuggestions(
            id,
            true,
            runtimeState,
            configState,
            nextSteps,
            declaredPermissions,
            tools,
            pages,
            members));
  }

  private Prerequisites buildPrerequisites(
      String moduleId, ZalavaModule loaded, ModuleQueries.EnabledModule enabled) {
    String compatibility = enabled == null ? "" : sanitize(enabled.runtimeCompatibility());
    List<String> declaredPermissions =
        enabled == null
            ? List.of()
            : enabled.declaredPermissions().stream()
                .map(DefaultManagementInspectionQueries::sanitize)
                .filter(value -> !value.isBlank())
                .distinct()
                .sorted()
                .limit(MAX_ITEMS)
                .toList();

    Map<String, ManagedServiceDeclaration> declaredById = new LinkedHashMap<>();
    for (ManagedServiceDeclaration decl : declaredManagedServices.forModule(moduleId)) {
      declaredById.put(decl.serviceId(), decl);
    }
    Map<String, ManagedServiceQueries.ManagedServiceSummary> observedById = new LinkedHashMap<>();
    for (ManagedServiceQueries.ManagedServiceSummary summary :
        managedServices.forModule(moduleId)) {
      observedById.put(summary.serviceId(), summary);
    }
    Set<String> serviceIds = new LinkedHashSet<>();
    serviceIds.addAll(declaredById.keySet());
    serviceIds.addAll(observedById.keySet());
    List<ManagedServiceRequirement> managedRequirements =
        serviceIds.stream()
            .sorted()
            .limit(MAX_ITEMS)
            .map(
                serviceId -> {
                  ManagedServiceDeclaration decl = declaredById.get(serviceId);
                  ManagedServiceQueries.ManagedServiceSummary observed =
                      observedById.get(serviceId);
                  String state = observed == null ? "ABSENT" : sanitize(observed.observedState());
                  List<String> dependsOn =
                      decl == null ? List.of() : decl.dependsOn().stream().sorted().toList();
                  return new ManagedServiceRequirement(serviceId, state, dependsOn, decl != null);
                })
            .toList();

    List<String> requiredConfigFields =
        loaded == null
            ? List.of()
            : ConfigurationSchemaProjection.requiredFieldPaths(loaded.configuration());

    return new Prerequisites(
        compatibility, declaredPermissions, managedRequirements, requiredConfigFields);
  }

  private CatalogListing.CatalogModule findCatalogEntry(String moduleId) {
    try {
      return catalog.modules().stream()
          .filter(entry -> entry != null && moduleId.equals(entry.moduleId()))
          .findFirst()
          .orElse(null);
    } catch (RuntimeException unavailable) {
      return null;
    }
  }

  private CatalogReleaseLookup loadCatalogReleases(String moduleId) {
    try {
      List<ReleaseSummary> releases =
          catalog.releases(moduleId).stream()
              .limit(MAX_RELEASES)
              .map(
                  release ->
                      new ReleaseSummary(
                          sanitize(release.version()), sanitize(release.releaseTag())))
              .toList();
      return new CatalogReleaseLookup(releases.isEmpty() ? "NO_RELEASES" : "OK", releases);
    } catch (RuntimeException unavailable) {
      return new CatalogReleaseLookup("UNAVAILABLE", List.of());
    }
  }

  private record CatalogReleaseLookup(String status, List<ReleaseSummary> releases) {}

  private String configurationStateFor(ZalavaModule loaded, String moduleId) {
    if (!ConfigurationSchemaProjection.hasProperties(loaded.configuration())) {
      return "NOT_REQUIRED";
    }
    return configurationStatus.status(moduleId).name();
  }

  private static ProviderSummary providerSummary(ZalavaProvider provider) {
    List<String> tools =
        provider.listTools().stream()
            .map(ZalavaToolDescriptor::name)
            .map(DefaultManagementInspectionQueries::sanitize)
            .sorted()
            .limit(MAX_ITEMS)
            .toList();
    return new ProviderSummary(
        sanitize(provider.descriptor().providerId()),
        sanitize(provider.descriptor().displayName()),
        tools);
  }

  private static RoleDefinition roleDefinition(
      AccountRole role, String description, List<Account> allAccounts) {
    int total = 0;
    int enabled = 0;
    for (Account account : allAccounts) {
      if (account.role() == role) {
        total++;
        if (account.enabled()) enabled++;
      }
    }
    return new RoleDefinition(role.name(), description, enabled, total);
  }

  private Map<String, ZalavaModule> loadedModulesById() {
    Map<String, ZalavaModule> map = new LinkedHashMap<>();
    for (ZalavaModule module : runtime.modules()) {
      String id = module.descriptor().moduleId();
      if (validModuleId(id)) map.put(id, module);
    }
    return map;
  }

  private Map<String, ModuleQueries.EnabledModule> enabledModulesById() {
    Map<String, ModuleQueries.EnabledModule> map = new LinkedHashMap<>();
    for (ModuleQueries.EnabledModule module : installedModules.enabledModules()) {
      if (validModuleId(module.moduleId())) map.put(module.moduleId(), module);
    }
    return map;
  }

  private Set<String> activeModuleIds() {
    return runtime.activeModules().stream()
        .map(module -> module.descriptor().moduleId())
        .collect(Collectors.toUnmodifiableSet());
  }

  private Account requireAdministrator() {
    return actors
        .currentPrincipal()
        .flatMap(principal -> accounts.findById(principal.actor().accountId()))
        .filter(Account::enabled)
        .filter(account -> account.role() == AccountRole.ADMIN)
        .orElseThrow(() -> new SecurityException("An enabled administrator account is required"));
  }

  private static String requireValidModuleId(String moduleId) {
    if (moduleId == null || !validModuleId(moduleId.trim())) {
      throw new IllegalArgumentException("moduleId must be a valid module identifier");
    }
    return moduleId.trim();
  }

  private static boolean validModuleId(String value) {
    if (value == null || value.isBlank() || value.length() > 120) return false;
    for (int i = 0; i < value.length(); i++) {
      char ch = value.charAt(i);
      if (Character.isISOControl(ch) || Character.isWhitespace(ch)) return false;
    }
    return true;
  }

  private static String sanitize(String value) {
    if (value == null) return "";
    StringBuilder cleaned = new StringBuilder(Math.min(value.length(), MAX_TEXT_LENGTH));
    for (int i = 0; i < value.length() && cleaned.length() < MAX_TEXT_LENGTH; i++) {
      char ch = value.charAt(i);
      if (!Character.isISOControl(ch)) cleaned.append(ch);
    }
    return cleaned.toString().trim();
  }
}
