package org.zalava.capabilities.management.application.port.in;

import java.util.List;
import java.util.Optional;

/**
 * Administrator-only, bounded, read-only management inspection queries.
 *
 * <p>All methods require an enabled {@code ADMIN} actor and perform no mutations. Returned module,
 * catalog, and schema text is descriptive data only and never grants authority.
 */
public interface ManagementInspectionQueries {

  ModulesOverview listModules(boolean includeCatalog);

  Optional<ModuleInspection> inspectModule(String moduleId);

  Optional<ModuleConfigurationInspection> inspectModuleConfiguration(String moduleId);

  RolesAndPermissionsInspection inspectRolesAndPermissions(String moduleId);

  Optional<PermissionSuggestions> suggestPermissions(String moduleId);

  record ModulesOverview(
      List<InstalledModuleSummary> installedModules,
      String catalogStatus,
      List<CatalogModuleSummary> catalogModules) {
    public ModulesOverview {
      installedModules = List.copyOf(installedModules);
      catalogModules = List.copyOf(catalogModules);
    }
  }

  record InstalledModuleSummary(
      String moduleId,
      String displayName,
      String description,
      String version,
      boolean loaded,
      boolean enabled,
      String runtimeState,
      String configurationState,
      String declaredRuntimeCompatibility) {}

  record CatalogModuleSummary(
      String moduleId, String displayName, String description, boolean installed) {}

  record ModuleInspection(
      String moduleId,
      String displayName,
      String description,
      String version,
      boolean loaded,
      boolean enabled,
      String runtimeState,
      String configurationState,
      Prerequisites prerequisites,
      List<ServiceSummary> services,
      List<ProviderSummary> providers,
      List<PageSummary> pages,
      String catalogStatus,
      List<ReleaseSummary> catalogReleases) {
    public ModuleInspection {
      services = List.copyOf(services);
      providers = List.copyOf(providers);
      pages = List.copyOf(pages);
      catalogReleases = List.copyOf(catalogReleases);
    }
  }

  record Prerequisites(
      String declaredRuntimeCompatibility,
      List<String> declaredPermissions,
      List<ManagedServiceRequirement> managedServices,
      List<String> requiredConfigurationFields) {
    public Prerequisites {
      declaredPermissions = List.copyOf(declaredPermissions);
      managedServices = List.copyOf(managedServices);
      requiredConfigurationFields = List.copyOf(requiredConfigurationFields);
    }
  }

  record ManagedServiceRequirement(
      String serviceId, String observedState, List<String> dependsOn, boolean declaredByModule) {
    public ManagedServiceRequirement {
      dependsOn = List.copyOf(dependsOn);
    }
  }

  record ServiceSummary(String serviceId, String contractVersion) {}

  record ProviderSummary(String providerId, String displayName, List<String> toolNames) {
    public ProviderSummary {
      toolNames = List.copyOf(toolNames);
    }
  }

  record PageSummary(String pageId, String title, String path) {}

  record ReleaseSummary(String version, String releaseTag) {}

  record ModuleConfigurationInspection(
      String moduleId,
      String version,
      String schemaId,
      String status,
      boolean hasPendingCandidate,
      List<ConfigurationField> fields) {
    public ModuleConfigurationInspection {
      fields = List.copyOf(fields);
    }
  }

  record ConfigurationField(
      String path,
      String label,
      String type,
      boolean required,
      boolean secret,
      boolean configured,
      String value,
      String description) {}

  record RolesAndPermissionsInspection(
      List<RoleDefinition> roles, List<ModulePermissions> modules) {
    public RolesAndPermissionsInspection {
      roles = List.copyOf(roles);
      modules = List.copyOf(modules);
    }
  }

  record RoleDefinition(String role, String description, int enabledAccounts, int totalAccounts) {}

  record ModulePermissions(
      String moduleId,
      List<String> declaredPermissions,
      List<ToolPermissionDefinition> tools,
      List<PagePermissionDefinition> pages) {
    public ModulePermissions {
      declaredPermissions = List.copyOf(declaredPermissions);
      tools = List.copyOf(tools);
      pages = List.copyOf(pages);
    }
  }

  record ToolPermissionDefinition(
      String providerId,
      String toolName,
      String description,
      boolean memberEligible,
      boolean memberDefaultAllowed) {}

  record PagePermissionDefinition(
      String pageId, String title, String path, boolean memberDefaultAllowed) {}

  record PermissionSuggestions(
      String moduleId,
      boolean advisoryOnly,
      String runtimeState,
      String configurationState,
      List<String> nextSteps,
      List<String> declaredPermissions,
      List<ToolPermissionSuggestion> tools,
      List<PagePermissionSuggestion> pages,
      List<MemberAccountSummary> memberAccounts) {
    public PermissionSuggestions {
      nextSteps = List.copyOf(nextSteps);
      declaredPermissions = List.copyOf(declaredPermissions);
      tools = List.copyOf(tools);
      pages = List.copyOf(pages);
      memberAccounts = List.copyOf(memberAccounts);
    }
  }

  record ToolPermissionSuggestion(
      String providerId,
      String toolName,
      String description,
      boolean memberEligible,
      boolean currentMemberDefault,
      boolean recommendedMemberDefault,
      String rationale) {}

  record PagePermissionSuggestion(
      String pageId,
      String title,
      String path,
      boolean currentMemberDefault,
      boolean recommendedMemberDefault,
      String rationale) {}

  record MemberAccountSummary(String loginName, boolean enabled) {}
}
