package org.zalava.capabilities.management;

import java.time.Clock;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.zalava.api.FactorySecretAccess;
import org.zalava.assistant.agent.application.ModelBoundary;
import org.zalava.capabilities.approval.ZalavaToolApprovalRequests;
import org.zalava.capabilities.management.adapter.in.agent.ManagementInspectionAgentTools;
import org.zalava.capabilities.management.adapter.in.agent.ManagementWriteAgentTools;
import org.zalava.capabilities.management.adapter.out.approval.ZalavaManagementApprovalGateway;
import org.zalava.capabilities.management.application.DefaultManagementInspectionQueries;
import org.zalava.capabilities.management.application.DefaultManagementWriteOperations;
import org.zalava.capabilities.management.application.port.in.ManagementInspectionQueries;
import org.zalava.capabilities.management.application.port.in.ManagementWriteOperations;
import org.zalava.capabilities.management.application.port.out.CatalogListing;
import org.zalava.capabilities.management.application.port.out.ModuleConfigurationWriter;
import org.zalava.capabilities.operation.application.port.in.MemberToolAccess;
import org.zalava.identity.accounts.application.ActorExecutionContext;
import org.zalava.identity.accounts.application.port.in.AccountLifecycle;
import org.zalava.modules.catalog.FileSystemModuleConfigurationStore;
import org.zalava.modules.catalog.ModuleConfigurationSnapshot;
import org.zalava.modules.catalog.application.port.in.ModuleConfigurationStatusQueries;
import org.zalava.modules.catalog.application.port.out.ModuleConfigurations;
import org.zalava.modules.catalog.install.application.ControlCatalogDiscovery;
import org.zalava.modules.catalog.install.application.port.in.EnabledModuleManagement;
import org.zalava.modules.catalog.install.application.port.in.ModuleLocatorInstallation;
import org.zalava.modules.catalog.install.application.port.in.ModuleQueries;
import org.zalava.modules.catalog.install.application.port.in.ModuleReleaseInstallation;
import org.zalava.modules.managedservices.application.port.in.DeclaredManagedServices;
import org.zalava.modules.managedservices.application.port.in.ManagedServiceQueries;
import org.zalava.modules.runtime.ManagedZalavaRuntime;
import org.zalava.modules.runtime.ZalavaRuntime;
import org.zalava.modules.web.application.port.in.ModulePageAccess;
import org.zalava.modules.web.application.port.in.WebExtensionRoutes;

@Configuration(proxyBeanMethods = false)
public class ManagementInspectionConfiguration {

  @Bean
  public ManagementInspectionQueries managementInspectionQueries(
      ActorExecutionContext actors,
      AccountLifecycle accounts,
      ZalavaRuntime runtime,
      ModuleQueries installedModules,
      ModuleConfigurationStatusQueries configurationStatus,
      ModuleConfigurations configurations,
      DeclaredManagedServices declaredManagedServices,
      ManagedServiceQueries managedServices,
      MemberToolAccess memberToolAccess,
      ModulePageAccess modulePageAccess,
      WebExtensionRoutes webRoutes,
      ObjectProvider<ControlCatalogDiscovery> catalogDiscovery) {
    CatalogListing catalog = catalogListing(catalogDiscovery);
    return new DefaultManagementInspectionQueries(
        actors,
        accounts,
        runtime,
        installedModules,
        moduleId -> moduleState(runtime, moduleId),
        configurationStatus,
        configurations,
        declaredManagedServices,
        managedServices,
        memberToolAccess,
        modulePageAccess,
        webRoutes,
        catalog);
  }

  @Bean
  public ManagementInspectionAgentTools managementInspectionAgentTools(
      ManagementInspectionQueries queries,
      ModelBoundary modelBoundary,
      ActorExecutionContext actors,
      ApplicationEventPublisher events) {
    return new ManagementInspectionAgentTools(queries, modelBoundary, actors, events);
  }

  @Bean
  public DefaultManagementWriteOperations managementWriteOperations(
      ActorExecutionContext actors,
      AccountLifecycle accounts,
      ZalavaRuntime runtime,
      FileSystemModuleConfigurationStore configurationStore,
      ModuleLocatorInstallation locatorInstallation,
      ModuleReleaseInstallation releaseInstallation,
      EnabledModuleManagement enabledModules,
      MemberToolAccess memberToolAccess,
      ModulePageAccess modulePageAccess,
      ZalavaToolApprovalRequests approvalRequests) {
    ModuleConfigurationWriter writer =
        new ModuleConfigurationWriter() {
          @Override
          public void saveCandidatePreservingSecrets(
              ModuleConfigurationSnapshot snapshot, Map<String, String> preservedSecretReferences) {
            Map<String, String> existingSecrets = new LinkedHashMap<>();
            FactorySecretAccess candidateSecrets =
                configurationStore.candidateSecrets(snapshot.moduleId());
            FactorySecretAccess activeSecrets = configurationStore.secrets(snapshot.moduleId());
            for (String ref : preservedSecretReferences.values()) {
              candidateSecrets
                  .resolve(ref)
                  .or(() -> activeSecrets.resolve(ref))
                  .map(String::new)
                  .ifPresent(secret -> existingSecrets.put(ref, secret));
            }
            configurationStore.saveCandidate(snapshot, existingSecrets);
          }

          @Override
          public boolean applyCandidateIfSupported(String moduleId) {
            if (runtime instanceof ManagedZalavaRuntime managed) {
              managed.applyCandidate(moduleId);
              return true;
            }
            return false;
          }

          @Override
          public void startModule(String moduleId) {
            if (!(runtime instanceof ManagedZalavaRuntime managed)) {
              throw new IllegalStateException("Live module start is not supported by this runtime");
            }
            managed.start(moduleId);
          }

          @Override
          public void stopModule(String moduleId) {
            if (!(runtime instanceof ManagedZalavaRuntime managed)) {
              throw new IllegalStateException("Live module stop is not supported by this runtime");
            }
            managed.stop(moduleId);
          }
        };
    return new DefaultManagementWriteOperations(
        actors,
        accounts,
        runtime,
        configurationStore,
        writer,
        locatorInstallation,
        releaseInstallation,
        enabledModules,
        memberToolAccess,
        modulePageAccess,
        new ZalavaManagementApprovalGateway(approvalRequests),
        Clock.systemUTC());
  }

  @Bean
  public ManagementWriteAgentTools managementWriteAgentTools(
      ManagementWriteOperations operations, ModelBoundary modelBoundary) {
    return new ManagementWriteAgentTools(operations, modelBoundary);
  }

  private static CatalogListing catalogListing(ObjectProvider<ControlCatalogDiscovery> provider) {
    return new CatalogListing() {
      @Override
      public List<CatalogModule> modules() {
        ControlCatalogDiscovery discovery = provider.getIfAvailable();
        if (discovery == null) throw new IllegalStateException("Catalog discovery is unavailable");
        return discovery.modules().stream()
            .map(
                module ->
                    new CatalogModule(
                        module.moduleId(), module.displayName(), module.description()))
            .toList();
      }

      @Override
      public List<CatalogRelease> releases(String moduleId) {
        ControlCatalogDiscovery discovery = provider.getIfAvailable();
        if (discovery == null) throw new IllegalStateException("Catalog discovery is unavailable");
        return discovery.releases(moduleId).stream()
            .map(release -> new CatalogRelease(release.version(), release.releaseTag()))
            .toList();
      }
    };
  }

  private static String moduleState(ZalavaRuntime runtime, String moduleId) {
    if (!(runtime instanceof ManagedZalavaRuntime managed)) return "UNKNOWN";
    try {
      return switch (managed.state(moduleId).state()) {
        case RUNNING -> "ACTIVE";
        case STOPPED -> "STOPPED";
        case SETUP_REQUIRED -> "SETUP_REQUIRED";
        case FAILED -> "FAILED";
      };
    } catch (IllegalArgumentException unavailable) {
      return "UNKNOWN";
    }
  }
}
