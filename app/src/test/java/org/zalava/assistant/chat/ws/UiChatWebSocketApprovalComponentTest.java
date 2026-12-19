package org.zalava.assistant.chat.ws;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.Principal;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;
import org.zalava.api.InvocationContext;
import org.zalava.api.ModuleDescriptor;
import org.zalava.api.ProviderCapabilities;
import org.zalava.api.ProviderDescriptor;
import org.zalava.api.ProviderFactory;
import org.zalava.api.ProviderFactoryDescriptor;
import org.zalava.api.ZalavaModule;
import org.zalava.api.ZalavaOperationResult;
import org.zalava.api.ZalavaProvider;
import org.zalava.api.ZalavaToolDescriptor;
import org.zalava.assistant.conversation.domain.ActorConversationId;
import org.zalava.assistant.conversation.domain.ConversationReference;
import org.zalava.capabilities.approval.ZalavaToolApprovalRequests;
import org.zalava.capabilities.operation.application.port.in.MemberToolAccess;
import org.zalava.capabilities.operation.application.port.in.MemberToolAccess.ToolKey;
import org.zalava.capabilities.operation.application.port.in.ProviderToolOperations;
import org.zalava.identity.accounts.application.port.in.AccountLifecycle;
import org.zalava.identity.accounts.domain.Account;
import org.zalava.identity.accounts.domain.AccountRole;
import org.zalava.identity.accounts.domain.Actor;
import org.zalava.identity.channels.application.InvocationChannelContext;
import org.zalava.modules.runtime.LoadedZalavaProvider;
import org.zalava.modules.runtime.ZalavaRuntime;
import org.zalava.support.PostgreSqlTestDatabase;
import org.zalava.tasks.application.port.out.ActorTaskStore;
import org.zalava.tasks.domain.ActorTaskExecutionReference;
import org.zalava.tasks.domain.ActorTaskReference;
import org.zalava.tasks.domain.Task;
import tools.jackson.databind.node.JsonNodeFactory;

/**
 * Full-context WebSocket component test for the interactive approval authority. It drives the real
 * {@link UiChatWebSocketHandler} with the real actor resolver, approval store and task commands, so
 * it proves the ownership, pending-state, role and resume boundaries the mock-based handler tests
 * cannot see.
 */
@SpringBootTest
@Import(UiChatWebSocketApprovalComponentTest.RuntimeTestConfiguration.class)
class UiChatWebSocketApprovalComponentTest {
  private static final Path WORKSPACE = createWorkspace();
  private static final AtomicInteger LOGINS = new AtomicInteger();
  private static final AtomicInteger WRITES = new AtomicInteger();

  @Autowired private UiChatWebSocketHandler handler;
  @Autowired private AccountLifecycle accounts;
  @Autowired private MemberToolAccess toolAccess;
  @Autowired private ActorTaskStore tasks;
  @Autowired private ZalavaToolApprovalRequests approvals;
  @Autowired private ProviderToolOperations operations;

  @Test
  void directWebRequestIsRestoredOnConnectAndCanExecuteOnlyOnce() throws Exception {
    Account owner = member();
    int before = WRITES.get();
    var outcome = directRequest(owner, "milk");
    assertThat(WRITES.get()).isEqualTo(before);
    assertThat(outcome.status().name()).isEqualTo("PENDING_APPROVAL");
    String id = outcome.approval().requestId();
    WebSocketSession session = session(owner.loginName());
    handler.afterConnectionEstablished(session);
    assertThat(payloads(session))
        .contains("permission.direct", id, "ui-interact-provider/write", "milk");
    handler.handleTextMessage(session, directCommand(id, "allow-once"));
    assertThat(approvals.get(id).decision()).isEqualTo(ZalavaToolApprovalRequests.Decision.ALLOWED);
    assertThat(payloads(session))
        .contains(
            "Permission allowed once; the provider returned success. External effects were not independently verified.");
    WebSocketSession replay = session(owner.loginName());
    handler.handleTextMessage(replay, directCommand(id, "allow-once"));
    assertThat(payloads(replay)).contains("failure");
    WebSocketSession reconnect = session(owner.loginName());
    handler.afterConnectionEstablished(reconnect);
    assertThat(payloads(reconnect)).doesNotContain(id);
    assertThat(WRITES.get()).isEqualTo(before + 1);
  }

  @Test
  void failedApprovedRequestIsNotClaimedAsExecutedOnRetry() throws Exception {
    Account owner = member();
    int before = WRITES.get();
    String id = directRequest(owner, "invalid-name").approval().requestId();
    WebSocketSession session = session(owner.loginName());
    handler.handleTextMessage(session, directCommand(id, "allow-once"));
    assertThat(payloads(session)).contains("The approved action failed", "invalid", "not retried");
    assertThat(approvals.get(id).attributes())
        .containsEntry(ZalavaToolApprovalRequests.EXECUTION_OUTCOME, "failed");
    var retry = directRequest(owner, "invalid-name");
    assertThat(retry.result().success()).isFalse();
    assertThat(((Map<?, ?>) retry.result().content()).get("status")).isEqualTo("execution_failed");
    assertThat(WRITES.get()).isEqualTo(before + 1);
  }

  @Test
  void directDenyIsOwnerScopedAndDoesNotExecuteOrExposeAnotherActorsRequest() throws Exception {
    Account owner = member();
    Account other = member();
    int before = WRITES.get();
    String id = directRequest(owner, "bread").approval().requestId();
    WebSocketSession outsider = session(other.loginName());
    handler.afterConnectionEstablished(outsider);
    assertThat(payloads(outsider)).doesNotContain(id, "bread");
    handler.handleTextMessage(outsider, directCommand(id, "allow-once"));
    assertThat(payloads(outsider)).contains("failure");
    assertThat(approvals.get(id).decision()).isEqualTo(ZalavaToolApprovalRequests.Decision.PENDING);
    WebSocketSession session = session(owner.loginName());
    handler.handleTextMessage(session, directCommand(id, "deny"));
    assertThat(approvals.get(id).decision()).isEqualTo(ZalavaToolApprovalRequests.Decision.DENIED);
    assertThat(payloads(session)).contains("Permission denied; operation was not run.");
    assertThat(WRITES.get()).isEqualTo(before);
  }

  @Test
  void pendingRequestsWithIdenticalArgumentsStaySeparateForDifferentActors() {
    Account first = member();
    Account second = member();
    String firstId = directRequest(first, "same").approval().requestId();
    String secondId = directRequest(second, "same").approval().requestId();
    assertThat(secondId).isNotEqualTo(firstId);
    assertThat(approvals.get(firstId).actorId()).isEqualTo(first.id().toString());
    assertThat(approvals.get(secondId).actorId()).isEqualTo(second.id().toString());
  }

  @Test
  void memberCannotDecideDirectRequestCreatedUnderAdministratorRole() throws Exception {
    Account owner = member();
    var entry =
        approvals.create(
            scopedProvider(),
            scopedProvider().listTools().getFirst(),
            new InvocationContext(
                owner.id().toString(),
                false,
                Map.of("accountRole", "ADMIN", "permissionPolicyChannel", "web")),
            JsonNodeFactory.instance.objectNode().put("name", "restricted"));
    WebSocketSession session = session(owner.loginName());
    handler.afterConnectionEstablished(session);
    assertThat(payloads(session)).doesNotContain(entry.requestId());
    handler.handleTextMessage(session, directCommand(entry.requestId(), "allow-once"));
    assertThat(payloads(session)).contains("failure");
    assertThat(approvals.get(entry.requestId()).decision())
        .isEqualTo(ZalavaToolApprovalRequests.Decision.PENDING);
  }

  private ProviderToolOperations.ToolInvocationOutcome directRequest(Account owner, String name) {
    Account administrator =
        accounts
            .findByLoginName("approval-grant-admin")
            .orElseGet(
                () ->
                    accounts.create(
                        "approval-grant-admin", "GrantAdminPassword-123", AccountRole.ADMIN));
    toolAccess.decide(
        administrator.id().toString(),
        owner.id().toString(),
        new ToolKey("test-module", "ui-interact-provider", "write"),
        true);
    return operations.invoke(
        ProviderToolOperations.ToolInvocationCommand.task(
            "ui-interact-provider",
            "write",
            "{\"name\":\"" + name + "\"}",
            new InvocationContext(
                owner.id().toString(),
                false,
                Map.of("accountRole", "MEMBER", "permissionPolicyChannel", "web")),
            null));
  }

  @Test
  void directPreviewRedactsSensitiveNestedFieldsAndBoundsThePayload() throws Exception {
    Account owner = member();
    var arguments = JsonNodeFactory.instance.objectNode();
    arguments.set(
        "nested",
        JsonNodeFactory.instance
            .arrayNode()
            .add(JsonNodeFactory.instance.objectNode().put("apiKey", "do-not-show-this")));
    arguments.put("name", "long-preview-" + "x".repeat(1500));
    var entry =
        approvals.create(
            scopedProvider(),
            scopedProvider().listTools().getFirst(),
            new InvocationContext(
                owner.id().toString(),
                false,
                Map.of("accountRole", "MEMBER", "permissionPolicyChannel", "web")),
            arguments);
    WebSocketSession session = session(owner.loginName());
    handler.afterConnectionEstablished(session);
    assertThat(payloads(session))
        .contains("permission.direct", entry.requestId(), "[REDACTED]")
        .doesNotContain("do-not-show-this", "x".repeat(1500));
  }

  @Test
  void directPermissionsCarryZalavaRunIdPreserveOrderOnDecisionAndRefreshOnCreate()
      throws Exception {
    Account owner = member();
    Account administrator =
        accounts
            .findByLoginName("approval-grant-admin")
            .orElseGet(
                () ->
                    accounts.create(
                        "approval-grant-admin", "GrantAdminPassword-123", AccountRole.ADMIN));
    toolAccess.decide(
        administrator.id().toString(),
        owner.id().toString(),
        new ToolKey("test-module", "ui-interact-provider", "write"),
        true);

    String conv =
        new ActorConversationId(new Actor(owner.id()), ConversationReference.newReference())
            .value();
    var first =
        operations.invoke(
            ProviderToolOperations.ToolInvocationCommand.task(
                "ui-interact-provider",
                "write",
                "{\"name\":\"first-item\"}",
                new InvocationContext(
                    owner.id().toString(),
                    false,
                    Map.of(
                        "accountRole",
                        "MEMBER",
                        "permissionPolicyChannel",
                        "web",
                        "conversationId",
                        conv,
                        InvocationChannelContext.RUN_ID,
                        "run-first")),
                null));
    var second =
        operations.invoke(
            ProviderToolOperations.ToolInvocationCommand.task(
                "ui-interact-provider",
                "write",
                "{\"name\":\"second-item\"}",
                new InvocationContext(
                    owner.id().toString(),
                    false,
                    Map.of(
                        "accountRole",
                        "MEMBER",
                        "permissionPolicyChannel",
                        "web",
                        "conversationId",
                        conv,
                        InvocationChannelContext.RUN_ID,
                        "run-second")),
                null));

    WebSocketSession session = session(owner.loginName());
    handler.handleTextMessage(session, directCommand(first.approval().requestId(), "allow-once"));
    handler.handleTextMessage(
        session, new TextMessage("{\"protocol\":\"zalava.ui/v1\",\"type\":\"chat.create\"}"));

    String payloads = payloads(session);
    assertThat(payloads).contains("\"runId\":\"run-first\"", "\"runId\":\"run-second\"");
    int firstIdx = payloads.lastIndexOf(first.approval().requestId());
    int secondIdx = payloads.lastIndexOf(second.approval().requestId());
    assertThat(firstIdx).isLessThan(secondIdx);
    assertThat(payloads).contains("\"feedback\":\"\"");
  }

  private static TextMessage directCommand(String requestId, String decision) {
    return new TextMessage(
        "{\"protocol\":\"zalava.ui/v1\",\"type\":\"permission.decide\",\"requestId\":\""
            + requestId
            + "\",\"decision\":\""
            + decision
            + "\"}");
  }

  @DynamicPropertySource
  static void properties(DynamicPropertyRegistry registry) {
    registry.add("agent.workspace", () -> WORKSPACE.toUri().toString());
    PostgreSqlTestDatabase.register(registry);
    registry.add("zalava.accounts.security-enabled", () -> "true");
    registry.add("zalava.accounts.bootstrap-login", () -> "ui-interact-component-admin");
    registry.add("agent.onboarding.completed", () -> "true");
    registry.add("agent.channels.telegram.token", () -> "false");
    registry.add("agent.channels.telegram.username", () -> "false");
    registry.add("spring.ai.model.chat", () -> "unknown");
    registry.add("jobrunr.background-job-server.enabled", () -> "false");
    registry.add("jobrunr.dashboard.enabled", () -> "false");
  }

  @Test
  void ownerCanAllowOnceAndTheAwaitingJobResumes() throws Exception {
    Account owner = member();
    Actor actor = new Actor(owner.id());
    ActorTaskReference reference = ActorTaskReference.newReference();
    tasks.save(actor, reference, task("Allow once job", Task.Status.awaiting_human_input));
    ZalavaToolApprovalRequests.Entry approval = actorApproval(owner, actor, reference, "MEMBER");

    WebSocketSession session = session(owner.loginName());
    handler.handleTextMessage(
        session, command(reference.value(), approval.requestId(), "allow-once"));

    assertThat(payloads(session)).contains("job.updated").contains("todo");
    assertThat(tasks.get(actor, reference).getStatus()).isEqualTo(Task.Status.todo);
  }

  @Test
  void ownerCanDenyAndTheAwaitingJobResumes() throws Exception {
    Account owner = member();
    Actor actor = new Actor(owner.id());
    ActorTaskReference reference = ActorTaskReference.newReference();
    tasks.save(actor, reference, task("Deny job", Task.Status.awaiting_human_input));
    ZalavaToolApprovalRequests.Entry approval = actorApproval(owner, actor, reference, "MEMBER");

    WebSocketSession session = session(owner.loginName());
    handler.handleTextMessage(session, command(reference.value(), approval.requestId(), "deny"));

    assertThat(payloads(session)).contains("job.updated").contains("todo");
    assertThat(tasks.get(actor, reference).getStatus()).isEqualTo(Task.Status.todo);
  }

  @Test
  void malformedDecisionIsRejectedWithoutChangingTheJob() throws Exception {
    Account owner = member();
    Actor actor = new Actor(owner.id());
    ActorTaskReference reference = ActorTaskReference.newReference();
    tasks.save(actor, reference, task("Malformed job", Task.Status.awaiting_human_input));
    ZalavaToolApprovalRequests.Entry approval = actorApproval(owner, actor, reference, "MEMBER");

    WebSocketSession session = session(owner.loginName());
    handler.handleTextMessage(session, command(reference.value(), approval.requestId(), "maybe"));

    assertThat(payloads(session))
        .contains("failure")
        .contains("Unsupported or invalid UI command")
        .doesNotContain("job.updated");
    assertThat(tasks.get(actor, reference).getStatus()).isEqualTo(Task.Status.awaiting_human_input);
  }

  @Test
  void alreadyDecidedJobCannotBeDecidedAgain() throws Exception {
    Account owner = member();
    Actor actor = new Actor(owner.id());
    ActorTaskReference reference = ActorTaskReference.newReference();
    tasks.save(actor, reference, task("Already decided job", Task.Status.awaiting_human_input));
    ZalavaToolApprovalRequests.Entry approval = actorApproval(owner, actor, reference, "MEMBER");

    WebSocketSession first = session(owner.loginName());
    handler.handleTextMessage(first, command(reference.value(), approval.requestId(), "deny"));
    assertThat(tasks.get(actor, reference).getStatus()).isEqualTo(Task.Status.todo);

    WebSocketSession second = session(owner.loginName());
    handler.handleTextMessage(second, command(reference.value(), approval.requestId(), "deny"));

    assertThat(payloads(second))
        .contains("failure")
        .contains("Zalava could not complete that request")
        .doesNotContain("job.updated");
    assertThat(tasks.get(actor, reference).getStatus()).isEqualTo(Task.Status.todo);
  }

  @Test
  void anotherActorCannotDecideAnOwnersApproval() throws Exception {
    Account owner = member();
    Account other = member();
    Actor actor = new Actor(owner.id());
    ActorTaskReference reference = ActorTaskReference.newReference();
    tasks.save(actor, reference, task("Owner approval job", Task.Status.awaiting_human_input));
    ZalavaToolApprovalRequests.Entry approval = actorApproval(owner, actor, reference, "MEMBER");

    WebSocketSession session = session(other.loginName());
    handler.handleTextMessage(session, command(reference.value(), approval.requestId(), "deny"));

    assertThat(payloads(session))
        .contains("failure")
        .contains("Zalava could not complete that request")
        .doesNotContain("job.updated");
    assertThat(tasks.get(actor, reference).getStatus()).isEqualTo(Task.Status.awaiting_human_input);
    assertThat(approvals.get(actor, reference, approval.requestId()).decision())
        .isEqualTo(ZalavaToolApprovalRequests.Decision.PENDING);
  }

  @Test
  void memberCannotDecideAnApprovalCreatedForAnAdministratorRole() throws Exception {
    Account owner = member();
    Actor actor = new Actor(owner.id());
    ActorTaskReference reference = ActorTaskReference.newReference();
    tasks.save(actor, reference, task("Restricted approval job", Task.Status.awaiting_human_input));
    ZalavaToolApprovalRequests.Entry approval = actorApproval(owner, actor, reference, "ADMIN");

    WebSocketSession session = session(owner.loginName());
    handler.handleTextMessage(
        session, command(reference.value(), approval.requestId(), "allow-once"));

    assertThat(payloads(session)).contains("failure").doesNotContain("job.updated");
    assertThat(tasks.get(actor, reference).getStatus()).isEqualTo(Task.Status.awaiting_human_input);
  }

  private static TextMessage command(String jobId, String requestId, String decision)
      throws IOException {
    return new TextMessage(
        "{\"protocol\":\"zalava.ui/v1\",\"type\":\"approval.decide\",\"jobId\":\""
            + jobId
            + "\",\"requestId\":\""
            + requestId
            + "\",\"decision\":\""
            + decision
            + "\"}");
  }

  private static WebSocketSession session(String login) {
    WebSocketSession session = mock(WebSocketSession.class);
    when(session.getPrincipal()).thenReturn((Principal) () -> login);
    when(session.isOpen()).thenReturn(true);
    return session;
  }

  private static String payloads(WebSocketSession session) {
    ArgumentCaptor<TextMessage> sent = ArgumentCaptor.forClass(TextMessage.class);
    try {
      verify(session, atLeastOnce()).sendMessage(sent.capture());
    } catch (IOException exception) {
      throw new IllegalStateException(exception);
    }
    return sent.getAllValues().stream().map(TextMessage::getPayload).reduce("", String::concat);
  }

  private ZalavaToolApprovalRequests.Entry actorApproval(
      Account owner, Actor actor, ActorTaskReference reference, String accountRole) {
    ActorTaskExecutionReference execution = new ActorTaskExecutionReference(actor, reference);
    Account administrator =
        accounts
            .findByLoginName("approval-grant-admin")
            .orElseGet(
                () ->
                    accounts.create(
                        "approval-grant-admin", "GrantAdminPassword-123", AccountRole.ADMIN));
    ZalavaProvider grantedProvider = scopedProvider();
    toolAccess.decide(
        administrator.id().toString(),
        owner.id().toString(),
        new ToolKey(
            grantedProvider.descriptor().moduleId(),
            grantedProvider.descriptor().providerId(),
            "write"),
        true);
    ZalavaProvider provider = scopedProvider();
    ZalavaToolDescriptor tool =
        new ZalavaToolDescriptor("write", "Writes scoped data", true, List.of("member-safe"));
    return approvals.create(
        provider,
        tool,
        new InvocationContext(
            owner.id().toString(),
            false,
            Map.of(
                "accountRole",
                accountRole,
                ZalavaToolApprovalRequests.ACTOR_TASK_REFERENCE,
                execution.encode())),
        JsonNodeFactory.instance.objectNode());
  }

  private Account member() {
    String login = "ui-interact-member-" + LOGINS.incrementAndGet();
    Account account = accounts.create(login, "TemporaryPassword-123", AccountRole.MEMBER);
    accounts.changePassword(account.id(), "TemporaryPassword-123", "PermanentPassword-123");
    return accounts.findByLoginName(login).orElseThrow();
  }

  private static Task task(String name, Task.Status status) {
    return new Task(null, name, Instant.now(), status, "Interactive approval component test task.");
  }

  private static ZalavaProvider scopedProvider() {
    ZalavaProvider provider = mock(ZalavaProvider.class);
    ProviderDescriptor descriptor =
        new ProviderDescriptor(
            "ui-interact-provider",
            "test-module",
            "test",
            "Interactive provider",
            "Test provider",
            "1",
            ProviderCapabilities.toolsOnly(),
            List.of("zalava_backed"),
            Map.of("owner", "self"));
    when(provider.descriptor()).thenReturn(descriptor);
    when(provider.capabilities()).thenReturn(ProviderCapabilities.toolsOnly());
    when(provider.listTools())
        .thenReturn(
            List.of(
                new ZalavaToolDescriptor(
                    "write", "Writes scoped data", true, List.of("member-safe"))));
    when(provider.callTool(
            org.mockito.ArgumentMatchers.eq("write"),
            org.mockito.ArgumentMatchers.any(),
            org.mockito.ArgumentMatchers.any()))
        .thenAnswer(
            invocation -> {
              WRITES.incrementAndGet();
              Map<?, ?> arguments = invocation.getArgument(1);
              if ("invalid-name".equals(arguments.get("name"))) {
                throw new IllegalArgumentException("invalid container name");
              }
              return ZalavaOperationResult.success(Map.of("written", true));
            });
    return provider;
  }

  private static Path createWorkspace() {
    try {
      Path workspace = Files.createTempDirectory("ui-interact-component-test-");
      Files.writeString(workspace.resolve("AGENT.md"), "Test agent prompt.");
      Files.writeString(workspace.resolve("INFO.md"), "Test environment info.");
      return workspace;
    } catch (IOException exception) {
      throw new ExceptionInInitializerError(exception);
    }
  }

  @TestConfiguration(proxyBeanMethods = false)
  static class RuntimeTestConfiguration {

    @Bean
    @Primary
    ZalavaRuntime loadedZalavaRuntime() {
      ZalavaModule module =
          new ZalavaModule() {
            @Override
            public ModuleDescriptor descriptor() {
              return new ModuleDescriptor("test-module", "1.0.0", "Test Module", "Test module.");
            }

            @Override
            public List<ProviderFactory> providerFactories() {
              return List.of();
            }
          };
      ProviderFactoryDescriptor factory =
          new ProviderFactoryDescriptor("local-factory", "test-module", "test", "Test", "Test.");
      return new ZalavaRuntime() {
        @Override
        public List<ZalavaModule> modules() {
          return List.of(module);
        }

        @Override
        public List<LoadedZalavaProvider> loadedProviders() {
          return List.of(new LoadedZalavaProvider(module.descriptor(), factory, scopedProvider()));
        }

        @Override
        public void close() {}
      };
    }
  }
}
