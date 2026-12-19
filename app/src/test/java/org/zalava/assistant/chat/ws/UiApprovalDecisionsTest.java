package org.zalava.assistant.chat.ws;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.zalava.api.InvocationContext;
import org.zalava.api.ProviderCapabilities;
import org.zalava.api.ProviderDescriptor;
import org.zalava.api.ZalavaOperationResult;
import org.zalava.api.ZalavaProvider;
import org.zalava.api.ZalavaToolDescriptor;
import org.zalava.assistant.conversation.domain.ActorConversationId;
import org.zalava.assistant.conversation.domain.ConversationReference;
import org.zalava.capabilities.approval.ZalavaToolApprovalRequests;
import org.zalava.capabilities.operation.application.port.in.ProviderToolOperations;
import org.zalava.identity.accounts.domain.AccountId;
import org.zalava.identity.accounts.domain.AccountRole;
import org.zalava.identity.accounts.domain.Actor;
import org.zalava.identity.accounts.security.AuthenticatedActorResolver;
import org.zalava.identity.channels.application.InvocationChannelContext;
import org.zalava.tasks.application.port.in.ActorTaskCommands;
import org.zalava.tasks.domain.ActorTaskReference;
import org.zalava.tasks.domain.Task;
import org.zalava.web.ui.protocol.UiCommand;
import tools.jackson.databind.node.JsonNodeFactory;

class UiApprovalDecisionsTest {
  private final AuthenticatedActorResolver actors = Mockito.mock(AuthenticatedActorResolver.class);
  private final ActorTaskCommands tasks = Mockito.mock(ActorTaskCommands.class);
  private final ZalavaToolApprovalRequests approvals =
      Mockito.mock(ZalavaToolApprovalRequests.class);
  private final ProviderToolOperations operations = Mockito.mock(ProviderToolOperations.class);
  private final UiApprovalDecisions decisions =
      new UiApprovalDecisions(actors, tasks, approvals, operations);

  @Test
  void ownerCanAllowOnceAndResumeTheirAwaitingJob() {
    Fixture fixture = fixture();

    decisions.decide(
        "member",
        new UiCommand.DecideApproval(
            "zalava.ui/v1",
            fixture.reference().value(),
            "request-1",
            UiCommand.DecideApproval.Decision.ALLOW_ONCE));

    verify(operations).allowUnscoped("request-1");
    verify(tasks).resume(fixture.actor(), fixture.reference());
  }

  @Test
  void ownerCanDenyTheirAwaitingJob() {
    Fixture fixture = fixture();

    decisions.decide(
        "member",
        new UiCommand.DecideApproval(
            "zalava.ui/v1",
            fixture.reference().value(),
            "request-1",
            UiCommand.DecideApproval.Decision.DENY));

    verify(operations).denyUnscoped("request-1");
  }

  @Test
  void pendingDirectProjectsZalavaRunIdAndAgentRunIdInChronologicalOrderAcrossDecisions() {
    Actor actor = new Actor(AccountId.newId());
    when(actors.actorForLogin("member")).thenReturn(actor);
    when(actors.roleForLogin("member")).thenReturn(AccountRole.MEMBER);
    var store = new ZalavaToolApprovalRequests();
    var realDecisions = new UiApprovalDecisions(actors, tasks, store, operations);
    String conv = new ActorConversationId(actor, ConversationReference.newReference()).value();
    ZalavaProvider provider =
        new ZalavaProvider() {
          @Override
          public ProviderDescriptor descriptor() {
            return new ProviderDescriptor(
                "ha",
                "zalava-module-home-assistant",
                "home",
                "Home",
                "Home",
                "1.0.0",
                ProviderCapabilities.toolsOnly(),
                List.of(),
                Map.of());
          }

          @Override
          public ProviderCapabilities capabilities() {
            return ProviderCapabilities.toolsOnly();
          }

          @Override
          public List<ZalavaToolDescriptor> listTools() {
            return List.of(new ZalavaToolDescriptor("toggle", "Toggle", true));
          }

          @Override
          public ZalavaOperationResult callTool(
              String toolName, Map<String, Object> arguments, InvocationContext context) {
            return ZalavaOperationResult.success(Map.of("ok", true));
          }
        };
    ZalavaToolDescriptor tool = provider.listTools().getFirst();

    var first =
        store.create(
            provider,
            tool,
            new InvocationContext(
                actor.accountId().toString(),
                false,
                Map.of(
                    "accountRole",
                    "MEMBER",
                    "permissionPolicyChannel",
                    "web",
                    "conversationId",
                    conv,
                    InvocationChannelContext.RUN_ID,
                    "run-1")),
            JsonNodeFactory.instance.objectNode().put("entityId", "light.one"));
    var second =
        store.create(
            provider,
            tool,
            new InvocationContext(
                actor.accountId().toString(),
                false,
                Map.of(
                    "accountRole",
                    "MEMBER",
                    "permissionPolicyChannel",
                    "web",
                    "conversationId",
                    conv,
                    "agentRunId",
                    "run-2")),
            JsonNodeFactory.instance.objectNode().put("entityId", "light.two"));

    // Create 15 newer resolved entries and 10 earlier resolved entries so >20 resolved entries
    // exist overall while keeping first within the 20 most recent resolved and proving pending
    // second is never evicted by resolved history.
    for (int i = 0; i < 15; i++) {
      var extra =
          store.create(
              provider,
              tool,
              new InvocationContext(
                  actor.accountId().toString(),
                  false,
                  Map.of(
                      "accountRole",
                      "MEMBER",
                      "permissionPolicyChannel",
                      "web",
                      "conversationId",
                      conv,
                      InvocationChannelContext.RUN_ID,
                      "run-extra-" + i)),
              JsonNodeFactory.instance.objectNode().put("i", i));
      store.denyUnscoped(extra.requestId());
    }

    store.denyUnscoped(first.requestId());
    store.recordDecisionFeedback(first.requestId(), "Permission denied; operation was not run.");

    var projected = realDecisions.pendingDirect("member");
    var firstProjected =
        projected.stream()
            .filter(p -> p.requestId().equals(first.requestId()))
            .findFirst()
            .orElseThrow();
    var secondProjected =
        projected.stream()
            .filter(p -> p.requestId().equals(second.requestId()))
            .findFirst()
            .orElseThrow();

    assertThat(firstProjected.runId()).isEqualTo("run-1");
    assertThat(firstProjected.outcomeMessage())
        .isEqualTo("Permission denied; operation was not run.");
    assertThat(secondProjected.runId()).isEqualTo("run-2");
    assertThat(projected.indexOf(firstProjected)).isLessThan(projected.indexOf(secondProjected));
  }

  private Fixture fixture() {
    Actor actor = new Actor(AccountId.newId());
    ActorTaskReference reference = ActorTaskReference.newReference();
    Task task =
        new Task(
            reference.value(),
            "Write report",
            Instant.now(),
            Task.Status.awaiting_human_input,
            "Write");
    ZalavaToolApprovalRequests.Entry approval =
        Mockito.mock(ZalavaToolApprovalRequests.Entry.class);
    when(actors.actorForLogin("member")).thenReturn(actor);
    when(actors.roleForLogin("member")).thenReturn(AccountRole.MEMBER);
    when(tasks.get(actor, reference)).thenReturn(task);
    when(approvals.get(actor, reference, "request-1")).thenReturn(approval);
    when(approval.attributes()).thenReturn(Map.of("accountRole", "MEMBER"));
    when(approvals.hasPending(actor, reference)).thenReturn(false);
    return new Fixture(actor, reference);
  }

  private record Fixture(Actor actor, ActorTaskReference reference) {}
}
