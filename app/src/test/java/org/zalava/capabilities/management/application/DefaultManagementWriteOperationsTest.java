package org.zalava.capabilities.management.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.net.URI;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.zalava.api.ModuleConfigurationDescriptor;
import org.zalava.api.ModuleDescriptor;
import org.zalava.api.ZalavaModule;
import org.zalava.assistant.chat.application.DirectChatApprovals;
import org.zalava.capabilities.approval.ZalavaToolApprovalRequests;
import org.zalava.capabilities.approval.adapter.out.filesystem.FileSystemApprovalRequestStore;
import org.zalava.capabilities.management.adapter.out.approval.ZalavaManagementApprovalGateway;
import org.zalava.capabilities.management.application.port.in.ManagementWriteOperations.LifecycleAction;
import org.zalava.capabilities.management.application.port.in.ManagementWriteOperations.PendingApproval;
import org.zalava.capabilities.management.application.port.in.ManagementWriteOperations.PermissionDecision;
import org.zalava.capabilities.management.application.port.out.ModuleConfigurationWriter;
import org.zalava.capabilities.operation.application.port.in.MemberToolAccess;
import org.zalava.capabilities.operation.application.port.in.ProviderToolOperations;
import org.zalava.identity.accounts.application.ActorExecutionContext;
import org.zalava.identity.accounts.application.port.in.AccountLifecycle;
import org.zalava.identity.accounts.domain.AccessDecision;
import org.zalava.identity.accounts.domain.Account;
import org.zalava.identity.accounts.domain.AccountId;
import org.zalava.identity.accounts.domain.AccountRole;
import org.zalava.identity.accounts.domain.Actor;
import org.zalava.modules.catalog.ModuleConfigurationSnapshot;
import org.zalava.modules.catalog.ModuleReleaseInstallRequest;
import org.zalava.modules.catalog.application.port.out.ModuleConfigurations;
import org.zalava.modules.catalog.install.application.port.in.EnabledModuleManagement;
import org.zalava.modules.catalog.install.application.port.in.ModuleLocatorInstallation;
import org.zalava.modules.catalog.install.application.port.in.ModuleReleaseInstallation;
import org.zalava.modules.development.CandidateEvaluation;
import org.zalava.modules.runtime.application.port.in.RuntimeQueries;
import org.zalava.modules.web.application.RegisteredWebPage;
import org.zalava.modules.web.application.port.in.ModulePageAccess;

class DefaultManagementWriteOperationsTest {

  @TempDir Path tempDir;

  private ActorExecutionContext actors;
  private AccountLifecycle accounts;
  private RuntimeQueries runtime;
  private ModuleConfigurations configurations;
  private ModuleConfigurationWriter configurationWriter;
  private ModuleLocatorInstallation locatorInstallation;
  private ModuleReleaseInstallation releaseInstallation;
  private EnabledModuleManagement enabledModules;
  private MemberToolAccess memberToolAccess;
  private ModulePageAccess modulePageAccess;
  private ZalavaToolApprovalRequests approvalRequests;
  private AtomicReference<Instant> now;
  private DefaultManagementWriteOperations service;
  private DirectChatApprovals directApprovals;

  private Account admin;
  private Account otherAdmin;
  private Account member;

  @BeforeEach
  void setUp() {
    actors = new ActorExecutionContext();
    accounts = mock(AccountLifecycle.class);
    runtime = mock(RuntimeQueries.class);
    configurations = mock(ModuleConfigurations.class);
    configurationWriter = mock(ModuleConfigurationWriter.class);
    locatorInstallation = mock(ModuleLocatorInstallation.class);
    releaseInstallation = mock(ModuleReleaseInstallation.class);
    enabledModules = mock(EnabledModuleManagement.class);
    memberToolAccess = mock(MemberToolAccess.class);
    modulePageAccess = mock(ModulePageAccess.class);
    approvalRequests = new ZalavaToolApprovalRequests(new FileSystemApprovalRequestStore(tempDir));
    now = new AtomicReference<>(Instant.parse("2026-12-06T12:00:00Z"));
    Clock clock =
        new Clock() {
          @Override
          public ZoneOffset getZone() {
            return ZoneOffset.UTC;
          }

          @Override
          public Clock withZone(java.time.ZoneId zone) {
            return this;
          }

          @Override
          public Instant instant() {
            return now.get();
          }
        };

    admin = account("admin-1", AccountRole.ADMIN, true);
    otherAdmin = account("admin-2", AccountRole.ADMIN, true);
    member = account("member-1", AccountRole.MEMBER, true);

    when(accounts.findById(admin.id())).thenReturn(Optional.of(admin));
    when(accounts.findById(otherAdmin.id())).thenReturn(Optional.of(otherAdmin));
    when(accounts.findById(member.id())).thenReturn(Optional.of(member));
    when(accounts.findByLoginName(admin.loginName())).thenReturn(Optional.of(admin));
    when(accounts.findByLoginName(member.loginName())).thenReturn(Optional.of(member));
    ZalavaModule modA = configurableModule("mod-a");
    when(runtime.modules()).thenReturn(List.of(modA));
    when(configurations.candidate("mod-a")).thenReturn(Optional.empty());
    when(configurations.active("mod-a"))
        .thenReturn(
            Optional.of(
                new ModuleConfigurationSnapshot(
                    "mod-a",
                    "1.0.0",
                    "schema",
                    Map.of("endpoint", "https://old.invalid"),
                    Map.of("apiTokenRef", "secret-handle-1"))));

    service =
        new DefaultManagementWriteOperations(
            actors,
            accounts,
            runtime,
            configurations,
            configurationWriter,
            locatorInstallation,
            releaseInstallation,
            enabledModules,
            memberToolAccess,
            modulePageAccess,
            new ZalavaManagementApprovalGateway(approvalRequests),
            clock);
    directApprovals =
        new DirectChatApprovals(approvalRequests, mock(ProviderToolOperations.class), service);
  }

  @Test
  void installRequiresOutOfModelApprovalReportsRestartAndBlocksReplay() {
    PendingApproval pending =
        actors.call(
            new Actor(admin.id()),
            AccountRole.ADMIN,
            () -> service.requestInstall("mod-b", "1.2.0"));
    assertThat(pending.approvalRequestId()).isNotBlank();
    verify(locatorInstallation, never()).create(any());

    ModuleReleaseInstallRequest prepared =
        installRequest("req-1", ModuleReleaseInstallRequest.Status.PENDING, "prepared");
    ModuleReleaseInstallRequest installed =
        installRequest("req-1", ModuleReleaseInstallRequest.Status.SUCCEEDED, "installed");
    when(locatorInstallation.create(new ModuleLocatorInstallation.Request("mod-b", "1.2.0", null)))
        .thenReturn(prepared);
    when(releaseInstallation.allow("req-1")).thenReturn(installed);

    String outcome =
        directApprovals.decide(
            new Actor(admin.id()), AccountRole.ADMIN, pending.approvalRequestId(), true);
    assertThat(outcome).contains("Installed and enabled module mod-b (1.2.0)").contains("restart");

    assertThatThrownBy(
            () ->
                directApprovals.decide(
                    new Actor(admin.id()), AccountRole.ADMIN, pending.approvalRequestId(), true))
        .isInstanceOf(IllegalStateException.class);
  }

  @Test
  void configureRejectsSecretsPreservesExistingSecretRefsAndAppliesLiveOrRestart() {
    actors.call(
        new Actor(admin.id()),
        AccountRole.ADMIN,
        () -> {
          assertThatThrownBy(
                  () -> service.requestConfigure("mod-a", Map.of("apiTokenRef", "leaked")))
              .isInstanceOf(IllegalArgumentException.class)
              .hasMessageContaining("Secret field");
          return null;
        });

    PendingApproval pending =
        actors.call(
            new Actor(admin.id()),
            AccountRole.ADMIN,
            () -> service.requestConfigure("mod-a", Map.of("endpoint", "https://new.invalid")));
    when(configurationWriter.applyCandidateIfSupported("mod-a")).thenReturn(true);

    String outcome =
        directApprovals.decide(
            new Actor(admin.id()), AccountRole.ADMIN, pending.approvalRequestId(), true);
    assertThat(outcome).contains("saved and applied").contains("mod-a");
    verify(configurationWriter)
        .saveCandidatePreservingSecrets(any(), eq(Map.of("apiTokenRef", "secret-handle-1")));
  }

  @Test
  void lifecycleCoversStartStopDisableAndDenyDoesNotExecute() {
    PendingApproval startPending =
        actors.call(
            new Actor(admin.id()),
            AccountRole.ADMIN,
            () -> service.requestLifecycle("mod-a", LifecycleAction.START));
    assertThat(
            directApprovals.decide(
                new Actor(admin.id()), AccountRole.ADMIN, startPending.approvalRequestId(), true))
        .contains("Started module mod-a");
    verify(configurationWriter).startModule("mod-a");

    PendingApproval stopPending =
        actors.call(
            new Actor(admin.id()),
            AccountRole.ADMIN,
            () -> service.requestLifecycle("mod-a", LifecycleAction.STOP));
    assertThat(
            directApprovals.decide(
                new Actor(admin.id()), AccountRole.ADMIN, stopPending.approvalRequestId(), false))
        .contains("Permission denied");
    verify(configurationWriter, never()).stopModule("mod-a");

    PendingApproval disablePending =
        actors.call(
            new Actor(admin.id()),
            AccountRole.ADMIN,
            () -> service.requestLifecycle("mod-a", LifecycleAction.DISABLE));
    when(enabledModules.disable("mod-a"))
        .thenReturn(new EnabledModuleManagement.DisableOutcome("mod-a", true));
    assertThat(
            directApprovals.decide(
                new Actor(admin.id()), AccountRole.ADMIN, disablePending.approvalRequestId(), true))
        .contains("Disabled module mod-a")
        .contains("restart");
  }

  @Test
  void enforcesNonAdminWrongActorExpiryPermissionChangeAndRestartRecovery() {
    actors.call(
        new Actor(member.id()),
        AccountRole.MEMBER,
        () -> {
          assertThatThrownBy(() -> service.requestInstall("mod-b", "1.0.0"))
              .isInstanceOf(SecurityException.class);
          return null;
        });

    PendingApproval pending =
        actors.call(
            new Actor(admin.id()),
            AccountRole.ADMIN,
            () -> service.requestLifecycle("mod-a", LifecycleAction.STOP));

    assertThatThrownBy(
            () ->
                directApprovals.decide(
                    new Actor(otherAdmin.id()),
                    AccountRole.ADMIN,
                    pending.approvalRequestId(),
                    true))
        .isInstanceOf(ZalavaToolApprovalRequests.NotFoundException.class);

    assertThatThrownBy(
            () ->
                directApprovals.decide(
                    new Actor(admin.id()), AccountRole.MEMBER, pending.approvalRequestId(), true))
        .isInstanceOf(ZalavaToolApprovalRequests.NotFoundException.class);

    Account downgraded =
        new Account(
            admin.id(),
            admin.loginName(),
            admin.passwordHash(),
            true,
            AccountRole.MEMBER,
            false,
            admin.createdAt(),
            admin.updatedAt(),
            1L);
    when(accounts.findById(admin.id())).thenReturn(Optional.of(downgraded));
    assertThatThrownBy(
            () ->
                service.executeApproved(
                    new Actor(admin.id()), AccountRole.ADMIN, pending.approvalRequestId()))
        .isInstanceOf(SecurityException.class);

    when(accounts.findById(admin.id())).thenReturn(Optional.of(admin));
    now.set(now.get().plus(Duration.ofMinutes(6)));
    assertThatThrownBy(
            () ->
                service.executeApproved(
                    new Actor(admin.id()), AccountRole.ADMIN, pending.approvalRequestId()))
        .isInstanceOf(IllegalStateException.class)
        .hasMessageContaining("expired");

    // Restart recovery: reload persisted approvals from disk before expiry and execute cleanly
    now.set(Instant.parse("2026-12-06T12:01:00Z"));
    ZalavaToolApprovalRequests reloadedStore =
        new ZalavaToolApprovalRequests(new FileSystemApprovalRequestStore(tempDir));
    DefaultManagementWriteOperations reloadedService =
        new DefaultManagementWriteOperations(
            actors,
            accounts,
            runtime,
            configurations,
            configurationWriter,
            locatorInstallation,
            releaseInstallation,
            enabledModules,
            memberToolAccess,
            modulePageAccess,
            new ZalavaManagementApprovalGateway(reloadedStore),
            Clock.fixed(now.get(), ZoneOffset.UTC));
    assertThat(
            reloadedService.executeApproved(
                new Actor(admin.id()), AccountRole.ADMIN, pending.approvalRequestId()))
        .contains("Stopped module mod-a");
    verify(configurationWriter).stopModule("mod-a");
  }

  @Test
  void permissionGrantsRequireApprovalPreventPrivilegeEscalationAndHandleStaleTargets() {
    String adminId = admin.id().value().toString();
    String memberId = member.id().value().toString();
    MemberToolAccess.ToolKey eligibleKey = new MemberToolAccess.ToolKey("mod-a", "prov-a", "read");
    MemberToolAccess.ToolKey adminOnlyKey =
        new MemberToolAccess.ToolKey("mod-a", "prov-a", "admin_only");
    when(memberToolAccess.availableTools(adminId))
        .thenReturn(
            List.of(
                new MemberToolAccess.ToolChoice(eligibleKey, "Prov A", "Read", true),
                new MemberToolAccess.ToolChoice(adminOnlyKey, "Prov A", "Admin", false)));
    when(modulePageAccess.pages(adminId))
        .thenReturn(
            List.of(
                new RegisteredWebPage(
                    "mod-a", "Mod A", "ext-a", "home", "Home", "Desc", "apps", List.of())));

    // Privilege escalation & invalid target negatives
    actors.call(
        new Actor(admin.id()),
        AccountRole.ADMIN,
        () -> {
          assertThatThrownBy(
                  () ->
                      service.requestToolAccess(
                          "mod-a",
                          "prov-a",
                          "admin_only",
                          "MEMBER_DEFAULT",
                          PermissionDecision.ALLOW))
              .isInstanceOf(IllegalArgumentException.class)
              .hasMessageContaining("restricted to ADMIN");
          assertThatThrownBy(
                  () ->
                      service.requestToolAccess(
                          "mod-a", "prov-a", "read", admin.loginName(), PermissionDecision.ALLOW))
              .isInstanceOf(IllegalArgumentException.class)
              .hasMessageContaining("MEMBER accounts");
          assertThatThrownBy(
                  () ->
                      service.requestToolAccess(
                          "mod-a", "prov-a", "read", "MEMBER_DEFAULT", PermissionDecision.INHERIT))
              .isInstanceOf(IllegalArgumentException.class);
          return null;
        });

    // MEMBER_DEFAULT tool grant
    PendingApproval defaultTool =
        actors.call(
            new Actor(admin.id()),
            AccountRole.ADMIN,
            () ->
                service.requestToolAccess(
                    "mod-a", "prov-a", "read", "MEMBER_DEFAULT", PermissionDecision.ALLOW));
    assertThat(
            directApprovals.decide(
                new Actor(admin.id()), AccountRole.ADMIN, defaultTool.approvalRequestId(), true))
        .contains("Updated MEMBER default for tool prov-a/read to ALLOW");
    verify(memberToolAccess).defaultAccess(adminId, eligibleKey, true);

    // Per-member tool INHERIT & page ALLOW
    PendingApproval memberInherit =
        actors.call(
            new Actor(admin.id()),
            AccountRole.ADMIN,
            () ->
                service.requestToolAccess(
                    "mod-a", "prov-a", "read", member.loginName(), PermissionDecision.INHERIT));
    assertThat(
            directApprovals.decide(
                new Actor(admin.id()), AccountRole.ADMIN, memberInherit.approvalRequestId(), true))
        .contains("for member " + member.loginName() + " to INHERIT");
    verify(memberToolAccess).inherit(adminId, memberId, eligibleKey);

    PendingApproval pageAllow =
        actors.call(
            new Actor(admin.id()),
            AccountRole.ADMIN,
            () ->
                service.requestPageAccess(
                    "mod-a", "home", member.loginName(), PermissionDecision.ALLOW));
    assertThat(
            directApprovals.decide(
                new Actor(admin.id()), AccountRole.ADMIN, pageAllow.approvalRequestId(), true))
        .contains(
            "Updated page permission mod-a/home for member " + member.loginName() + " to ALLOW");
    verify(modulePageAccess).setOverride(adminId, memberId, "mod-a", "home", AccessDecision.ALLOW);

    // Stale suggestion: page removed before approval executes
    PendingApproval stalePage =
        actors.call(
            new Actor(admin.id()),
            AccountRole.ADMIN,
            () ->
                service.requestPageAccess(
                    "mod-a", "home", "MEMBER_DEFAULT", PermissionDecision.ALLOW));
    when(modulePageAccess.pages(adminId)).thenReturn(List.of());
    String staleOutcome =
        directApprovals.decide(
            new Actor(admin.id()), AccountRole.ADMIN, stalePage.approvalRequestId(), true);
    assertThat(staleOutcome).contains("failed").contains("not currently loaded");
  }

  private static ZalavaModule configurableModule(String id) {
    ZalavaModule module = mock(ZalavaModule.class);
    when(module.descriptor()).thenReturn(new ModuleDescriptor(id, "1.0.0", "Mod " + id, "Desc"));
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
                        "apiTokenRef", Map.of("type", "string", "x-secret-reference", true)))));
    return module;
  }

  private static ModuleReleaseInstallRequest installRequest(
      String id, ModuleReleaseInstallRequest.Status status, String message) {
    return new ModuleReleaseInstallRequest(
        id,
        Instant.now(),
        URI.create("https://example.invalid/manifest.json"),
        null,
        "/tmp/mod-b.jar",
        "sha256:abc",
        "repo",
        null,
        0,
        CandidateEvaluation.Decision.ACCEPTED,
        status,
        Instant.now(),
        message);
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
}
