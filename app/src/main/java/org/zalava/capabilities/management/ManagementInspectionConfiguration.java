package org.zalava.capabilities.management;

import java.util.List;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.zalava.assistant.agent.application.ModelBoundary;
import org.zalava.capabilities.management.adapter.in.agent.ManagementInspectionAgentTools;
import org.zalava.capabilities.management.application.DefaultManagementInspectionQueries;
import org.zalava.capabilities.management.application.port.in.ManagementInspectionQueries;
import org.zalava.capabilities.management.application.port.out.CatalogListing;
import org.zalava.capabilities.operation.application.port.in.MemberToolAccess;
import org.zalava.identity.accounts.application.ActorExecutionContext;
import org.zalava.identity.accounts.application.port.in.AccountLifecycle;
import org.zalava.modules.catalog.application.port.in.ModuleConfigurationStatusQueries;
import org.zalava.modules.catalog.application.port.out.ModuleConfigurations;
import org.zalava.modules.catalog.install.application.ControlCatalogDiscovery;
import org.zalava.modules.catalog.install.application.port.in.ModuleQueries;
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
      ManagementInspectionQueries queries, ModelBoundary modelBoundary) {
    return new ManagementInspectionAgentTools(queries, modelBoundary);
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
