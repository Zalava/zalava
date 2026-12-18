package org.zalava.capabilities.operation.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.zalava.api.InvocationContext;
import org.zalava.api.ProviderCapabilities;
import org.zalava.api.ProviderDescriptor;
import org.zalava.api.ZalavaOperationResult;
import org.zalava.api.ZalavaProvider;
import org.zalava.api.ZalavaToolDescriptor;
import org.zalava.assistant.conversation.domain.ActorConversationId;
import org.zalava.assistant.conversation.domain.ConversationReference;
import org.zalava.capabilities.approval.ZalavaToolApprovalRequests;
import org.zalava.capabilities.operation.adapter.out.approval.ZalavaToolApprovalAdapter;
import org.zalava.capabilities.operation.adapter.out.json.JacksonToolArgumentDecoder;
import org.zalava.capabilities.operation.application.port.in.ChatToolConfirmation;
import org.zalava.capabilities.operation.application.port.in.MemberToolAccess;
import org.zalava.capabilities.operation.application.port.in.ProviderToolOperations;
import org.zalava.capabilities.operation.application.port.out.ProviderCatalog;
import org.zalava.capabilities.operation.application.port.out.ToolInvocationObservation;
import org.zalava.capabilities.operation.application.port.out.ToolInvocationObserver;
import org.zalava.identity.accounts.application.port.in.AccountLifecycle;
import org.zalava.identity.accounts.domain.Account;
import org.zalava.identity.accounts.domain.AccountId;
import org.zalava.identity.accounts.domain.AccountRole;
import org.zalava.identity.accounts.domain.Actor;

class HomeAssistantApprovalIntegrationTest {
  private static final String TOOL = "home_assistant_execute_action";
  private final UUID actorId = UUID.randomUUID();
  private final AccountLifecycle accounts = mock(AccountLifecycle.class);
  private final ZalavaToolApprovalRequests approvals = new ZalavaToolApprovalRequests();
  private final AtomicInteger calls = new AtomicInteger();
  private final InvocationContext actor =
      new InvocationContext(
          actorId.toString(),
          false,
          Map.of(
              "accountRole",
              "ADMIN",
              "permissionPolicyChannel",
              "web",
              "conversationId",
              "one",
              "zalava.runId",
              "run-one"));
  private final ZalavaProvider provider =
      new ZalavaProvider() {
        public ProviderDescriptor descriptor() {
          return new ProviderDescriptor(
              "ha",
              "zalava-module-home-assistant",
              "home-automation",
              "Home",
              "Home",
              "1",
              capabilities(),
              List.of("zalava_backed"),
              Map.of("endpoint", "one"));
        }

        public ProviderCapabilities capabilities() {
          return ProviderCapabilities.toolsOnly();
        }

        public List<ZalavaToolDescriptor> listTools() {
          return List.of(new ZalavaToolDescriptor(TOOL, "Action", true));
        }

        public ZalavaOperationResult callTool(
            String tool, Map<String, Object> arguments, InvocationContext context) {
          calls.incrementAndGet();
          return ZalavaOperationResult.success(Map.of("accepted", true));
        }
      };
  private final UUID hostGeneration = UUID.randomUUID();
  private final ProviderCatalog catalog =
      new ProviderCatalog() {
        @Override
        public Optional<ZalavaProvider> findProvider(String id) {
          return Optional.of(provider);
        }

        @Override
        public Optional<UUID> generationOf(ZalavaProvider value) {
          return value == provider ? Optional.of(hostGeneration) : Optional.empty();
        }
      };
  private final DefaultProviderToolOperations operations =
      new DefaultProviderToolOperations(
          catalog,
          new ZalavaToolApprovalAdapter(approvals),
          List.of(),
          new MemberProviderCapabilityPolicy(),
          new JacksonToolArgumentDecoder(),
          null,
          accounts);

  private void account(boolean enabled) {
    var id = new AccountId(actorId);
    when(accounts.findById(id))
        .thenReturn(
            Optional.of(
                new Account(
                    id,
                    "admin",
                    "hash",
                    enabled,
                    AccountRole.ADMIN,
                    false,
                    Instant.EPOCH,
                    Instant.EPOCH,
                    0)));
  }

  private ProviderToolOperations.ToolInvocationCommand command(String target, int brightness) {
    return ProviderToolOperations.ToolInvocationCommand.task(
        "ha",
        TOOL,
        "{\"domain\":\"light\",\"action\":\"turn_on\",\"entityId\":\""
            + target
            + "\",\"serviceData\":{\"brightness\":"
            + brightness
            + "}}",
        actor,
        null);
  }

  @Test
  void providerWithoutHostIssuedGenerationCannotRequestOrExecuteAnAction() {
    account(true);
    var unowned =
        new DefaultProviderToolOperations(
            id -> Optional.of(provider),
            new ZalavaToolApprovalAdapter(approvals),
            List.of(),
            new MemberProviderCapabilityPolicy(),
            new JacksonToolArgumentDecoder(),
            null,
            accounts);
    assertThatThrownBy(() -> unowned.invoke(command("light.room", 10)))
        .hasMessageContaining("identity is unavailable");
    assertThat(approvals.recentEntries()).isEmpty();
    var legacy =
        new ZalavaToolApprovalAdapter(approvals)
            .createExactInvocation(
                provider,
                provider.listTools().getFirst(),
                actor,
                command("light.room", 10).argumentsJson(),
                null);
    assertThat(legacy.providerGeneration()).isNull();
    assertThatThrownBy(() -> unowned.allowUnscoped(legacy.requestId()))
        .hasMessageContaining("no longer matches");
    assertThat(approvals.get(legacy.requestId()).decision())
        .isEqualTo(ZalavaToolApprovalRequests.Decision.PENDING);
    assertThat(calls).hasValue(0);
  }

  @Test
  void replacementBetweenGrantLookupAndDispatchCannotReuseTheOldProvider() {
    account(true);
    var replacement =
        new ZalavaProvider() {
          public ProviderDescriptor descriptor() {
            return provider.descriptor();
          }

          public ProviderCapabilities capabilities() {
            return provider.capabilities();
          }

          public List<ZalavaToolDescriptor> listTools() {
            return provider.listTools();
          }

          public ZalavaOperationResult callTool(
              String name, Map<String, Object> args, InvocationContext ctx) {
            return provider.callTool(name, args, ctx);
          }
        };
    var current = new AtomicReference<ZalavaProvider>(provider);
    var oldGeneration = UUID.randomUUID();
    var newGeneration = UUID.randomUUID();
    var armed = new AtomicBoolean(false);
    var lookups = new AtomicInteger();
    var catalog =
        new ProviderCatalog() {
          @Override
          public Optional<ZalavaProvider> findProvider(String id) {
            if (armed.get() && lookups.incrementAndGet() == 2) current.set(replacement);
            return Optional.of(current.get());
          }

          @Override
          public Optional<UUID> generationOf(ZalavaProvider value) {
            if (value != current.get()) return Optional.empty();
            return Optional.of(value == provider ? oldGeneration : newGeneration);
          }
        };
    var service =
        new DefaultProviderToolOperations(
            catalog,
            new ZalavaToolApprovalAdapter(approvals),
            List.of(),
            new MemberProviderCapabilityPolicy(),
            new JacksonToolArgumentDecoder(),
            null,
            accounts);
    var request = service.invoke(command("light.room", 10)).approval();
    service.allowUnscopedTool(request.requestId());
    assertThat(calls).hasValue(1);
    armed.set(true);
    assertThatThrownBy(() -> service.invoke(command("light.room", 10)))
        .hasMessageContaining("provider changed");
    assertThat(calls).hasValue(1);
  }

  @Test
  void hostGenerationChangeInvalidatesAnExactRequestEvenWithUnchangedProviderScope() {
    account(true);
    var generation = new AtomicReference<>(UUID.randomUUID());
    var catalog =
        new ProviderCatalog() {
          @Override
          public Optional<ZalavaProvider> findProvider(String id) {
            return Optional.of(provider);
          }

          @Override
          public Optional<UUID> generationOf(ZalavaProvider value) {
            return Optional.of(generation.get());
          }
        };
    var service =
        new DefaultProviderToolOperations(
            catalog,
            new ZalavaToolApprovalAdapter(approvals),
            List.of(),
            new MemberProviderCapabilityPolicy(),
            new JacksonToolArgumentDecoder(),
            null,
            accounts);
    var first = service.invoke(command("light.room", 10)).approval();
    assertThat(approvals.get(first.requestId()).providerGeneration()).isEqualTo(generation.get());
    generation.set(UUID.randomUUID());
    assertThatThrownBy(() -> service.allowUnscoped(first.requestId()))
        .hasMessageContaining("no longer matches");
    assertThat(calls).hasValue(0);
    var replacement = service.invoke(command("light.room", 10)).approval();
    assertThat(replacement.requestId()).isNotEqualTo(first.requestId());
    service.allowUnscoped(replacement.requestId());
    assertThat(calls).hasValue(1);
  }

  @Test
  void durableApprovalDoesNotAuthorizeChangedTargetOrParametersAndCanBeRevoked() {
    account(true);
    var request = operations.invoke(command("light.room", 10)).approval();
    operations.allowUnscopedTool(request.requestId());
    assertThat(calls).hasValue(1);
    assertThat(operations.invoke(command("light.room", 10)).status())
        .isEqualTo(ProviderToolOperations.ToolInvocationStatus.EXECUTED);
    assertThat(calls).hasValue(2);
    assertThat(operations.invoke(command("light.other", 10)).status())
        .isEqualTo(ProviderToolOperations.ToolInvocationStatus.PENDING_APPROVAL);
    assertThat(operations.invoke(command("light.room", 20)).status())
        .isEqualTo(ProviderToolOperations.ToolInvocationStatus.PENDING_APPROVAL);
    approvals.revokeToolPolicy(request.requestId());
    assertThat(operations.invoke(command("light.room", 10)).status())
        .isEqualTo(ProviderToolOperations.ToolInvocationStatus.PENDING_APPROVAL);
    assertThat(calls).hasValue(2);
  }

  @Test
  void disablingActorAfterRequestPreventsApprovedDispatch() {
    account(true);
    var request = operations.invoke(command("light.room", 10)).approval();
    account(false);
    assertThatThrownBy(() -> operations.allowUnscoped(request.requestId()))
        .hasMessageContaining("denied");
    assertThat(calls).hasValue(0);
    assertThat(approvals.get(request.requestId()).decision())
        .isEqualTo(ZalavaToolApprovalRequests.Decision.PENDING);
  }

  @Test
  void aDurableDecisionCannotBeUsedInAnotherConversation() {
    account(true);
    var original = command("light.room", 10);
    var request = operations.invoke(original).approval();
    operations.allowUnscopedTool(request.requestId());
    var anotherConversation =
        new InvocationContext(
            actorId.toString(),
            false,
            Map.of(
                "accountRole",
                "ADMIN",
                "permissionPolicyChannel",
                "web",
                "conversationId",
                "two",
                "zalava.runId",
                "run-two"));
    var other =
        ProviderToolOperations.ToolInvocationCommand.task(
            "ha", TOOL, original.argumentsJson(), anotherConversation, null);
    assertThat(operations.invoke(other).status())
        .isEqualTo(ProviderToolOperations.ToolInvocationStatus.PENDING_APPROVAL);
    assertThat(calls).hasValue(1);
  }

  @Test
  void revocationBetweenPolicySelectionAndDispatchPreventsExecution() {
    account(true);
    var adapter = spy(new ZalavaToolApprovalAdapter(approvals));
    var guarded =
        new DefaultProviderToolOperations(
            catalog,
            adapter,
            List.of(),
            new MemberProviderCapabilityPolicy(),
            new JacksonToolArgumentDecoder(),
            null,
            accounts);
    var request = guarded.invoke(command("light.room", 10)).approval();
    guarded.allowUnscopedTool(request.requestId());
    doAnswer(
            invocation -> {
              approvals.revokeToolPolicy(request.requestId());
              return invocation.callRealMethod();
            })
        .when(adapter)
        .isScopedPolicyActive(anyString(), any(), any(), any(), any());
    assertThatThrownBy(() -> guarded.invoke(command("light.room", 10)))
        .hasMessageContaining("revoked or changed");
    assertThat(calls).hasValue(1);
  }

  @Test
  void revokingMemberToolAccessAfterApprovalRequestPreventsDispatch() {
    var id = new AccountId(actorId);
    when(accounts.findById(id))
        .thenReturn(
            Optional.of(
                new Account(
                    id,
                    "member",
                    "hash",
                    true,
                    AccountRole.MEMBER,
                    false,
                    Instant.EPOCH,
                    Instant.EPOCH,
                    0)));
    var access = mock(MemberToolAccess.class);
    when(access.allowed(anyString(), any())).thenReturn(true);
    var guarded =
        new DefaultProviderToolOperations(
            catalog,
            new ZalavaToolApprovalAdapter(approvals),
            List.of(),
            new MemberProviderCapabilityPolicy(access),
            new JacksonToolArgumentDecoder(),
            null,
            accounts);
    var member =
        new InvocationContext(
            actorId.toString(),
            false,
            Map.of(
                "accountRole",
                "MEMBER",
                "permissionPolicyChannel",
                "web",
                "conversationId",
                "member-conversation",
                "zalava.runId",
                "member-run"));
    var command = command("light.room", 10);
    var memberCommand =
        ProviderToolOperations.ToolInvocationCommand.task(
            "ha", TOOL, command.argumentsJson(), member, null);
    var request = guarded.invoke(memberCommand).approval();
    when(access.allowed(anyString(), any())).thenReturn(false);
    assertThatThrownBy(() -> guarded.allowUnscopedTool(request.requestId()))
        .hasMessageContaining("denied");
    assertThat(approvals.get(request.requestId()).decision())
        .isEqualTo(ZalavaToolApprovalRequests.Decision.PENDING);
    assertThat(calls).hasValue(0);
  }

  @Test
  void refusesRequestsTooLargeToReviewAndPreservesStringWhitespaceInPreview() {
    account(true);
    var oversized =
        ProviderToolOperations.ToolInvocationCommand.task(
            "ha",
            TOOL,
            "{\"domain\":\"light\",\"action\":\"turn_on\",\"entityId\":\"light.room\",\"serviceData\":{\"name\":\""
                + "x".repeat(1000)
                + "\"}}",
            actor,
            null);
    assertThatThrownBy(() -> operations.invoke(oversized))
        .hasMessageContaining("too large to review");
    var spaced =
        ProviderToolOperations.ToolInvocationCommand.task(
            "ha",
            TOOL,
            "{\"domain\":\"light\",\"action\":\"turn_on\",\"entityId\":\"light.room\",\"serviceData\":{\"name\":\"a  b\"}}",
            actor,
            null);
    var request = operations.invoke(spaced).approval();
    assertThat(approvals.get(request.requestId()).summary().argumentsPreview()).contains("a  b");
    assertThat(calls).hasValue(0);
  }

  @Test
  void honorsChatToolConfirmationAutoForAuthorizedMemberAndAdminWhileRetainingHostValidation() {
    var id = new AccountId(actorId);
    Account memberAccount =
        new Account(
            id, "member", "hash", true, AccountRole.MEMBER, false, Instant.EPOCH, Instant.EPOCH, 0);
    Account adminAccount =
        new Account(
            id, "admin", "hash", true, AccountRole.ADMIN, false, Instant.EPOCH, Instant.EPOCH, 0);
    when(accounts.findById(id)).thenReturn(Optional.of(memberAccount));

    var access = mock(MemberToolAccess.class);
    when(access.allowed(anyString(), any())).thenReturn(true);
    var confirmation = mock(ChatToolConfirmation.class);
    var observations = new ArrayList<ToolInvocationObservation>();
    ToolInvocationObserver observer = observations::add;
    var guarded =
        new DefaultProviderToolOperations(
            catalog,
            new ZalavaToolApprovalAdapter(approvals),
            List.of(observer),
            new MemberProviderCapabilityPolicy(access),
            new JacksonToolArgumentDecoder(),
            confirmation,
            accounts);

    String actorConv =
        new ActorConversationId(new Actor(id), ConversationReference.newReference()).value();
    var memberContext =
        new InvocationContext(
            actorId.toString(),
            false,
            Map.of(
                "accountRole",
                "MEMBER",
                "permissionPolicyChannel",
                "web",
                "source",
                "spring-ai-callback",
                "conversationId",
                actorConv,
                "zalava.runId",
                "run-ha-auto"));
    var memberCommand =
        ProviderToolOperations.ToolInvocationCommand.task(
            "ha",
            TOOL,
            "{\"domain\":\"light\",\"action\":\"turn_on\",\"entityId\":\"light.living_room\"}",
            memberContext,
            null);

    // INHERIT still requires exact-invocation approval
    when(confirmation.requireFor(any(), any(), any())).thenReturn(Optional.empty());
    assertThat(guarded.invoke(memberCommand).status())
        .isEqualTo(ProviderToolOperations.ToolInvocationStatus.PENDING_APPROVAL);
    assertThat(calls).hasValue(0);

    // AUTO (Choice.AUTO -> requireFor = Optional.of(false)) executes immediately
    when(confirmation.requireFor(any(), any(), any())).thenReturn(Optional.of(false));
    var executed = guarded.invoke(memberCommand);
    assertThat(executed.status()).isEqualTo(ProviderToolOperations.ToolInvocationStatus.EXECUTED);
    assertThat(calls).hasValue(1);
    assertThat(observations)
        .anySatisfy(
            obs -> {
              assertThat(obs.confirmed()).isTrue();
              assertThat(obs.attributes())
                  .containsEntry("approvalPolicy", "chat-confirmation-setting");
              assertThat(obs.approvalProvenance()).isNotNull();
              assertThat(obs.approvalProvenance().moduleId())
                  .isEqualTo("zalava-module-home-assistant");
            });

    // Host HomeAssistantActionPolicy still blocks unsupported domains even under AUTO
    var blockedDomain =
        ProviderToolOperations.ToolInvocationCommand.task(
            "ha",
            TOOL,
            "{\"domain\":\"lock\",\"action\":\"unlock\",\"entityId\":\"lock.front_door\"}",
            memberContext,
            null);
    assertThatThrownBy(() -> guarded.invoke(blockedDomain)).hasMessageContaining("denied");

    // Revoking member access blocks execution even under AUTO
    when(access.allowed(anyString(), any())).thenReturn(false);
    assertThatThrownBy(() -> guarded.invoke(memberCommand)).hasMessageContaining("denied");
    when(access.allowed(anyString(), any())).thenReturn(true);

    // REQUIRE forces confirmation
    when(confirmation.requireFor(any(), any(), any())).thenReturn(Optional.of(true));
    assertThat(guarded.invoke(memberCommand).status())
        .isEqualTo(ProviderToolOperations.ToolInvocationStatus.PENDING_APPROVAL);
    assertThat(calls).hasValue(1);

    // ADMIN with AUTO also executes immediately
    when(accounts.findById(id)).thenReturn(Optional.of(adminAccount));
    when(confirmation.requireFor(any(), any(), any())).thenReturn(Optional.of(false));
    var adminCommand =
        ProviderToolOperations.ToolInvocationCommand.task(
            "ha",
            TOOL,
            "{\"domain\":\"light\",\"action\":\"turn_off\",\"entityId\":\"light.living_room\"}",
            actor,
            null);
    assertThat(guarded.invoke(adminCommand).status())
        .isEqualTo(ProviderToolOperations.ToolInvocationStatus.EXECUTED);
    assertThat(calls).hasValue(2);
  }
}
