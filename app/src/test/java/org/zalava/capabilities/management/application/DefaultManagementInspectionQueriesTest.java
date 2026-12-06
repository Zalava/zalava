package org.zalava.capabilities.management.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.zalava.api.ModuleConfigurationDescriptor;
import org.zalava.api.ModuleConfigurationStatus;
import org.zalava.api.ModuleDescriptor;
import org.zalava.api.ProviderCapabilities;
import org.zalava.api.ProviderDescriptor;
import org.zalava.api.ProviderFactoryDescriptor;
import org.zalava.api.ZalavaModule;
import org.zalava.api.ZalavaProvider;
import org.zalava.api.ZalavaServiceDescriptor;
import org.zalava.api.ZalavaToolDescriptor;
import org.zalava.api.extensions.managed.ManagedServiceDeclaration;
import org.zalava.api.extensions.managed.ManagedServiceDesiredState;
import org.zalava.capabilities.management.application.port.in.ManagementInspectionQueries.ModuleConfigurationInspection;
import org.zalava.capabilities.management.application.port.in.ManagementInspectionQueries.ModuleInspection;
import org.zalava.capabilities.management.application.port.in.ManagementInspectionQueries.ModulesOverview;
import org.zalava.capabilities.management.application.port.in.ManagementInspectionQueries.PermissionSuggestions;
import org.zalava.capabilities.management.application.port.in.ManagementInspectionQueries.RolesAndPermissionsInspection;
import org.zalava.capabilities.management.application.port.out.CatalogListing;
import org.zalava.capabilities.operation.application.port.in.MemberToolAccess;
import org.zalava.identity.accounts.application.ActorExecutionContext;
import org.zalava.identity.accounts.application.port.in.AccountLifecycle;
import org.zalava.identity.accounts.domain.Account;
import org.zalava.identity.accounts.domain.AccountId;
import org.zalava.identity.accounts.domain.AccountRole;
import org.zalava.identity.accounts.domain.Actor;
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

class DefaultManagementInspectionQueriesTest {

  private ActorExecutionContext actors;
  private AccountLifecycle accounts;
  private RuntimeQueries runtime;
  private ModuleQueries installedModules;
  private ModuleConfigurationStatusQueries configStatus;
  private ModuleConfigurations configurations;
  private DeclaredManagedServices declaredManagedServices;
  private ManagedServiceQueries managedServices;
  private MemberToolAccess memberToolAccess;
  private ModulePageAccess modulePageAccess;
  private WebExtensionRoutes webRoutes;
  private CatalogListing catalog;
  private DefaultManagementInspectionQueries service;

  private Account admin;
  private Account member;
  private Account disabledAdmin;

  @BeforeEach
  void setUp() {
    actors = new ActorExecutionContext();
    accounts = mock(AccountLifecycle.class);
    runtime = mock(RuntimeQueries.class);
    installedModules = mock(ModuleQueries.class);
    configStatus = mock(ModuleConfigurationStatusQueries.class);
    configurations = mock(ModuleConfigurations.class);
    declaredManagedServices = mock(DeclaredManagedServices.class);
    managedServices = mock(ManagedServiceQueries.class);
    memberToolAccess = mock(MemberToolAccess.class);
    modulePageAccess = mock(ModulePageAccess.class);
    webRoutes = mock(WebExtensionRoutes.class);
    catalog = mock(CatalogListing.class);

    admin = account("admin", AccountRole.ADMIN, true);
    member = account("member", AccountRole.MEMBER, true);
    disabledAdmin = account("disabled-admin", AccountRole.ADMIN, false);

    when(accounts.findById(admin.id())).thenReturn(Optional.of(admin));
    when(accounts.findById(member.id())).thenReturn(Optional.of(member));
    when(accounts.findById(disabledAdmin.id())).thenReturn(Optional.of(disabledAdmin));
    when(accounts.list()).thenReturn(List.of(admin, member, disabledAdmin));

    when(runtime.modules()).thenReturn(List.of());
    when(runtime.activeModules()).thenReturn(List.of());
    when(runtime.loadedProviders()).thenReturn(List.of());
    when(runtime.loadedServiceDescriptors()).thenReturn(List.of());
    when(installedModules.enabledModules()).thenReturn(List.of());
    when(webRoutes.pages()).thenReturn(List.of());
    when(declaredManagedServices.forModule("mod-a")).thenReturn(List.of());
    when(managedServices.forModule("mod-a")).thenReturn(List.of());
    when(catalog.modules()).thenReturn(List.of());
    when(catalog.releases("mod-a")).thenReturn(List.of());

    service =
        new DefaultManagementInspectionQueries(
            actors,
            accounts,
            runtime,
            installedModules,
            id -> "STOPPED",
            configStatus,
            configurations,
            declaredManagedServices,
            managedServices,
            memberToolAccess,
            modulePageAccess,
            webRoutes,
            catalog);
  }

  @Test
  void deniesAnonymousMemberAndDisabledAdminAcrossAllOperations() {
    assertThatThrownBy(() -> service.listModules(false)).isInstanceOf(SecurityException.class);
    assertThatThrownBy(() -> service.inspectModule("mod-a")).isInstanceOf(SecurityException.class);
    assertThatThrownBy(() -> service.inspectModuleConfiguration("mod-a"))
        .isInstanceOf(SecurityException.class);
    assertThatThrownBy(() -> service.inspectRolesAndPermissions(null))
        .isInstanceOf(SecurityException.class);

    actors.call(
        actor(member),
        AccountRole.MEMBER,
        () -> {
          assertThatThrownBy(() -> service.listModules(true)).isInstanceOf(SecurityException.class);
          assertThatThrownBy(() -> service.inspectModule("mod-a"))
              .isInstanceOf(SecurityException.class);
          assertThatThrownBy(() -> service.inspectModuleConfiguration("mod-a"))
              .isInstanceOf(SecurityException.class);
          assertThatThrownBy(() -> service.inspectRolesAndPermissions(null))
              .isInstanceOf(SecurityException.class);
          return null;
        });

    actors.call(
        actor(disabledAdmin),
        AccountRole.ADMIN,
        () -> {
          assertThatThrownBy(() -> service.listModules(false))
              .isInstanceOf(SecurityException.class);
          return null;
        });
  }

  @Test
  void listsLoadedEnabledAndCatalogModulesAndFailsOpenWhenCatalogUnavailable() {
    ZalavaModule loaded = sampleModule("mod-a", true);
    when(runtime.modules()).thenReturn(List.of(loaded));
    when(runtime.activeModules()).thenReturn(List.of(loaded));
    when(configStatus.status("mod-a")).thenReturn(ModuleConfigurationStatus.ACTIVE);
    when(installedModules.enabledModules())
        .thenReturn(
            List.of(
                new ModuleQueries.EnabledModule(
                    "mod-a", "1.0.0", "repo/a", "bin", List.of("net"), "0.1.0"),
                new ModuleQueries.EnabledModule(
                    "mod-unloaded", "2.0.0", "repo/b", "bin", List.of(), "0.1.0")));
    when(catalog.modules())
        .thenReturn(
            List.of(
                new CatalogListing.CatalogModule("mod-a", "Module A", "Loaded"),
                new CatalogListing.CatalogModule("mod-cat", "Catalog Mod", "Available")));

    ModulesOverview withoutCatalog =
        actors.call(actor(admin), AccountRole.ADMIN, () -> service.listModules(false));
    assertThat(withoutCatalog.installedModules()).hasSize(2);
    assertThat(withoutCatalog.catalogStatus()).isEqualTo("NOT_REQUESTED");

    ModulesOverview withCatalog =
        actors.call(actor(admin), AccountRole.ADMIN, () -> service.listModules(true));
    assertThat(withCatalog.catalogStatus()).isEqualTo("OK");
    assertThat(withCatalog.catalogModules()).hasSize(2);
    assertThat(withCatalog.catalogModules().get(0).installed()).isTrue();
    assertThat(withCatalog.catalogModules().get(1).installed()).isFalse();

    when(catalog.modules()).thenThrow(new IllegalStateException("offline"));
    ModulesOverview offline =
        actors.call(actor(admin), AccountRole.ADMIN, () -> service.listModules(true));
    assertThat(offline.catalogStatus()).isEqualTo("UNAVAILABLE");
    assertThat(offline.catalogModules()).isEmpty();
  }

  @Test
  void inspectsLoadedUnloadedCatalogAndUnknownModulesWithPrerequisites() {
    ZalavaModule loaded = sampleModule("mod-a", true);
    when(runtime.modules()).thenReturn(List.of(loaded));
    when(runtime.activeModules()).thenReturn(List.of(loaded));
    when(configStatus.status("mod-a")).thenReturn(ModuleConfigurationStatus.SETUP_REQUIRED);
    when(installedModules.enabledModules())
        .thenReturn(
            List.of(
                new ModuleQueries.EnabledModule(
                    "mod-a", "1.0.0", "repo/a", "bin", List.of("network:outbound"), "0.1.0")));

    ZalavaProvider provider = mock(ZalavaProvider.class);
    when(provider.descriptor())
        .thenReturn(
            new ProviderDescriptor(
                "prov-a",
                "mod-a",
                "test",
                "Provider A",
                "Provider A desc",
                "1.0.0",
                ProviderCapabilities.toolsOnly(),
                List.of(),
                Map.of()));
    when(provider.listTools())
        .thenReturn(
            List.of(
                new ZalavaToolDescriptor(
                    "read", "Read", false, List.of(), Map.of("type", "object"))));
    ModuleDescriptor modADesc = loaded.descriptor();
    when(runtime.loadedProviders())
        .thenReturn(
            List.of(
                new LoadedZalavaProvider(
                    modADesc,
                    new ProviderFactoryDescriptor("fac-a", "mod-a", "test", "Factory A", "Desc"),
                    provider)));
    when(runtime.loadedServiceDescriptors())
        .thenReturn(List.of(new ZalavaServiceDescriptor("svc-a", "mod-a", "1.0")));
    when(webRoutes.pages())
        .thenReturn(
            List.of(
                new RegisteredWebPage(
                    "mod-a", "Module A", "ext-a", "home", "Home", "Desc", "apps", List.of())));

    ManagedServiceDesiredState desired = mock(ManagedServiceDesiredState.class);
    when(desired.resourceId()).thenReturn("worker-a");
    ManagedServiceDeclaration declaration =
        new ManagedServiceDeclaration("worker-a", desired, Set.of("db"));
    when(declaredManagedServices.forModule("mod-a")).thenReturn(List.of(declaration));
    when(managedServices.forModule("mod-a"))
        .thenReturn(
            List.of(
                new ManagedServiceQueries.ManagedServiceSummary(
                    "worker-a", "RUNNING", "r1", "r1", "img@sha256:1", Set.of(8080), 0)));
    when(catalog.releases("mod-a"))
        .thenReturn(List.of(new CatalogListing.CatalogRelease("1.0.0", "v1.0.0")));
    when(catalog.modules())
        .thenReturn(
            List.of(new CatalogListing.CatalogModule("mod-cat", "Catalog Mod", "Not installed")));
    when(catalog.releases("mod-cat")).thenThrow(new IllegalStateException("offline"));

    ModuleInspection detail =
        actors
            .call(actor(admin), AccountRole.ADMIN, () -> service.inspectModule("mod-a"))
            .orElseThrow();
    assertThat(detail.runtimeState()).isEqualTo("ACTIVE");
    assertThat(detail.configurationState()).isEqualTo("SETUP_REQUIRED");
    assertThat(detail.prerequisites().declaredPermissions()).containsExactly("network:outbound");
    assertThat(detail.prerequisites().requiredConfigurationFields()).containsExactly("endpoint");
    assertThat(detail.prerequisites().managedServices()).hasSize(1);
    assertThat(detail.prerequisites().managedServices().getFirst().observedState())
        .isEqualTo("RUNNING");
    assertThat(detail.services()).hasSize(1);
    assertThat(detail.providers()).hasSize(1);
    assertThat(detail.pages()).hasSize(1);
    assertThat(detail.catalogStatus()).isEqualTo("OK");
    assertThat(detail.catalogReleases()).hasSize(1);

    ModuleInspection catalogOnly =
        actors
            .call(actor(admin), AccountRole.ADMIN, () -> service.inspectModule("mod-cat"))
            .orElseThrow();
    assertThat(catalogOnly.runtimeState()).isEqualTo("NOT_INSTALLED");
    assertThat(catalogOnly.catalogStatus()).isEqualTo("UNAVAILABLE");

    Optional<ModuleInspection> unknown =
        actors.call(actor(admin), AccountRole.ADMIN, () -> service.inspectModule("does-not-exist"));
    assertThat(unknown).isEmpty();

    actors.call(
        actor(admin),
        AccountRole.ADMIN,
        () -> {
          assertThatThrownBy(() -> service.inspectModule("bad module id"))
              .isInstanceOf(IllegalArgumentException.class);
          return null;
        });
  }

  @Test
  void inspectsConfigurationWithSecretMaskingAndPendingCandidateAndRoles() {
    ZalavaModule loaded = sampleModule("mod-a", true);
    ZalavaModule noConfig = sampleModule("mod-no-cfg", false);
    when(runtime.modules()).thenReturn(List.of(loaded, noConfig));
    when(configStatus.status("mod-a")).thenReturn(ModuleConfigurationStatus.RESTART_REQUIRED);
    when(configurations.candidate("mod-a"))
        .thenReturn(
            Optional.of(
                new ModuleConfigurationSnapshot(
                    "mod-a",
                    "1.0.0",
                    "urn:mod-a:v1",
                    Map.of("endpoint", "https://host.invalid"),
                    Map.of("apiKeyRef", "secret-ref"))));
    when(configurations.active("mod-a")).thenReturn(Optional.empty());
    when(configurations.candidate("mod-no-cfg")).thenReturn(Optional.empty());
    when(configurations.active("mod-no-cfg")).thenReturn(Optional.empty());

    ModuleConfigurationInspection cfg =
        actors
            .call(
                actor(admin), AccountRole.ADMIN, () -> service.inspectModuleConfiguration("mod-a"))
            .orElseThrow();
    assertThat(cfg.status()).isEqualTo("RESTART_REQUIRED");
    assertThat(cfg.hasPendingCandidate()).isTrue();
    assertThat(cfg.schemaId()).isEqualTo("urn:mod-a:v1");
    assertThat(cfg.fields())
        .anySatisfy(
            field -> {
              assertThat(field.path()).isEqualTo("apiKeyRef");
              assertThat(field.secret()).isTrue();
              assertThat(field.value()).isEqualTo("[REDACTED]");
            });

    ModuleConfigurationInspection noCfg =
        actors
            .call(
                actor(admin),
                AccountRole.ADMIN,
                () -> service.inspectModuleConfiguration("mod-no-cfg"))
            .orElseThrow();
    assertThat(noCfg.status()).isEqualTo("NOT_REQUIRED");
    assertThat(noCfg.fields()).isEmpty();

    assertThat(
            actors.call(
                actor(admin),
                AccountRole.ADMIN,
                () -> service.inspectModuleConfiguration("missing")))
        .isEmpty();

    String adminId = admin.id().value().toString();
    MemberToolAccess.ToolKey toolKey = new MemberToolAccess.ToolKey("mod-a", "prov-a", "read");
    when(installedModules.enabledModules())
        .thenReturn(
            List.of(
                new ModuleQueries.EnabledModule(
                    "mod-a", "1.0.0", "repo/a", "bin", List.of("network:outbound"), "0.1.0")));
    when(memberToolAccess.availableTools(adminId))
        .thenReturn(List.of(new MemberToolAccess.ToolChoice(toolKey, "Provider A", "Read", true)));
    when(memberToolAccess.defaults(adminId))
        .thenReturn(List.of(new MemberToolAccess.Decision(toolKey, true, adminId, Instant.now())));
    when(modulePageAccess.pages(adminId))
        .thenReturn(
            List.of(
                new RegisteredWebPage(
                    "mod-a", "Module A", "ext-a", "home", "Home", "Desc", "apps", List.of())));
    when(modulePageAccess.memberDefault(adminId, "mod-a", "home")).thenReturn(true);

    RolesAndPermissionsInspection roles =
        actors.call(
            actor(admin), AccountRole.ADMIN, () -> service.inspectRolesAndPermissions("mod-a"));
    assertThat(roles.roles()).hasSize(2);
    assertThat(roles.roles().get(0).enabledAccounts()).isEqualTo(1);
    assertThat(roles.roles().get(0).totalAccounts()).isEqualTo(2);
    assertThat(roles.modules()).hasSize(1);
    assertThat(roles.modules().getFirst().tools()).hasSize(1);
    assertThat(roles.modules().getFirst().tools().getFirst().memberDefaultAllowed()).isTrue();
    assertThat(roles.modules().getFirst().pages()).hasSize(1);
    assertThat(roles.modules().getFirst().pages().getFirst().memberDefaultAllowed()).isTrue();

    MemberToolAccess.ToolKey adminOnlyTool =
        new MemberToolAccess.ToolKey("mod-a", "prov-a", "admin_op");
    when(memberToolAccess.availableTools(adminId))
        .thenReturn(
            List.of(
                new MemberToolAccess.ToolChoice(toolKey, "Provider A", "Read", true),
                new MemberToolAccess.ToolChoice(adminOnlyTool, "Provider A", "Admin", false)));
    PermissionSuggestions suggestions =
        actors
            .call(actor(admin), AccountRole.ADMIN, () -> service.suggestPermissions("mod-a"))
            .orElseThrow();
    assertThat(suggestions.advisoryOnly()).isTrue();
    assertThat(suggestions.tools()).hasSize(2);
    assertThat(suggestions.tools().get(0).memberEligible()).isFalse();
    assertThat(suggestions.tools().get(0).recommendedMemberDefault()).isFalse();
    assertThat(suggestions.tools().get(1).memberEligible()).isTrue();
    assertThat(suggestions.pages()).hasSize(1);
    assertThat(suggestions.memberAccounts()).hasSize(1);
    assertThat(suggestions.nextSteps()).isNotEmpty();

    assertThat(
            actors.call(
                actor(admin), AccountRole.ADMIN, () -> service.suggestPermissions("unknown-mod")))
        .isEmpty();
  }

  private static ZalavaModule sampleModule(String id, boolean withConfig) {
    ZalavaModule module = mock(ZalavaModule.class);
    when(module.descriptor())
        .thenReturn(new ModuleDescriptor(id, "1.0.0", "Module " + id, "Desc " + id));
    if (withConfig) {
      when(module.configuration())
          .thenReturn(
              new ModuleConfigurationDescriptor(
                  Map.of(
                      "type",
                      "object",
                      "required",
                      List.of("endpoint"),
                      "properties",
                      Map.of(
                          "endpoint", Map.of("type", "string"),
                          "apiKeyRef", Map.of("type", "string", "x-secret-reference", true)))));
    } else {
      when(module.configuration()).thenReturn(ModuleConfigurationDescriptor.none());
    }
    return module;
  }

  private static Account account(String login, AccountRole role, boolean enabled) {
    return new Account(
        new AccountId(UUID.randomUUID()),
        login,
        "hash",
        enabled,
        role,
        false,
        Instant.now(),
        Instant.now(),
        0L);
  }

  private static Actor actor(Account account) {
    return new Actor(account.id());
  }
}
