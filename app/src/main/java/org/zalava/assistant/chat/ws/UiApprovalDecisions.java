package org.zalava.assistant.chat.ws;

import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.stream.StreamSupport;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import org.zalava.assistant.agent.application.ModelBoundary;
import org.zalava.assistant.chat.application.DirectChatApprovals;
import org.zalava.assistant.conversation.domain.ActorConversationId;
import org.zalava.capabilities.approval.ZalavaToolApprovalRequests;
import org.zalava.capabilities.management.application.port.in.ManagementApprovedExecution;
import org.zalava.capabilities.operation.application.port.in.ProviderToolOperations;
import org.zalava.identity.accounts.domain.AccountRole;
import org.zalava.identity.accounts.domain.Actor;
import org.zalava.identity.accounts.security.AuthenticatedActorResolver;
import org.zalava.tasks.application.port.in.ActorTaskCommands;
import org.zalava.tasks.domain.ActorTaskReference;
import org.zalava.tasks.domain.Task;
import org.zalava.web.ui.protocol.UiCommand;
import org.zalava.web.ui.protocol.UiEvent;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** Applies a UI approval intent through the existing owner-scoped Zalava authority. */
@Component
final class UiApprovalDecisions {
  private final AuthenticatedActorResolver actors;
  private final ActorTaskCommands tasks;
  private final ZalavaToolApprovalRequests approvals;
  private final ProviderToolOperations operations;
  private final ModelBoundary boundary;
  private final DirectChatApprovals directApprovals;
  private static final ObjectMapper JSON = new ObjectMapper();

  UiApprovalDecisions(
      AuthenticatedActorResolver actors,
      ActorTaskCommands tasks,
      ZalavaToolApprovalRequests approvals,
      ProviderToolOperations operations) {
    this(
        actors,
        tasks,
        approvals,
        operations,
        new ModelBoundary(1200, ""),
        ManagementApprovedExecution.noop());
  }

  @Autowired
  UiApprovalDecisions(
      AuthenticatedActorResolver actors,
      ActorTaskCommands tasks,
      ZalavaToolApprovalRequests approvals,
      ProviderToolOperations operations,
      ModelBoundary boundary,
      ObjectProvider<ManagementApprovedExecution> managementExecution) {
    this(
        actors,
        tasks,
        approvals,
        operations,
        boundary,
        managementExecution.getIfAvailable(ManagementApprovedExecution::noop));
  }

  UiApprovalDecisions(
      AuthenticatedActorResolver actors,
      ActorTaskCommands tasks,
      ZalavaToolApprovalRequests approvals,
      ProviderToolOperations operations,
      ModelBoundary boundary,
      ManagementApprovedExecution managementExecution) {
    this.boundary = boundary;
    this.actors = actors;
    this.tasks = tasks;
    this.approvals = approvals;
    this.operations = operations;
    this.directApprovals = new DirectChatApprovals(approvals, operations, managementExecution);
  }

  List<UiEvent.DirectPermission> pendingDirect(String loginName) {
    Actor actor = actors.actorForLogin(loginName);
    AccountRole role = actors.roleForLogin(loginName);
    Instant now = Instant.now();
    return directApprovals.recent(actor, role).stream()
        .sorted(CHRONOLOGICAL_ORDER)
        .map(entry -> toDirectPermission(entry, actor, now))
        .filter(
            permission ->
                UiApprovalStatus.PENDING.wireValue().equals(permission.status())
                    || !permission.conversationId().isBlank())
        .toList();
  }

  private static final Comparator<ZalavaToolApprovalRequests.Entry> CHRONOLOGICAL_ORDER =
      Comparator.comparing(
              (ZalavaToolApprovalRequests.Entry entry) -> parseCreatedAt(entry.createdAt()),
              Comparator.nullsLast(Comparator.naturalOrder()))
          .thenComparing(
              entry -> entry.createdAt() == null ? "" : entry.createdAt(),
              Comparator.naturalOrder())
          .thenComparing(ZalavaToolApprovalRequests.Entry::requestId);

  private static Instant parseCreatedAt(String raw) {
    if (raw == null || raw.isBlank()) return null;
    try {
      return Instant.parse(raw);
    } catch (DateTimeParseException ignored) {
      return null;
    }
  }

  private UiEvent.DirectPermission toDirectPermission(
      ZalavaToolApprovalRequests.Entry entry, Actor actor, Instant now) {
    UiApprovalStatus status = approvalStatus(entry, now);
    String conversationId = publicConversationId(entry, actor);
    String runId = ZalavaToolApprovalRequests.runIdOf(entry.attributes());
    String actionLabel = boundary.redact(entry.toolName());
    String targetLabel = boundary.redact(entry.providerId());
    String impactLabel =
        entry.sideEffecting()
            ? "Modifies state (requires approval)"
            : "Read-only access (requires confirmation)";
    String expiresAt = entry.attributes().getOrDefault("permissionPolicyExpiresAt", "");
    String rawFeedback = entry.attributes().get(ZalavaToolApprovalRequests.DECISION_FEEDBACK);
    String outcomeMessage =
        rawFeedback != null && !rawFeedback.isBlank()
            ? boundary.redact(rawFeedback)
            : status.outcomeMessage();
    return new UiEvent.DirectPermission(
        entry.requestId(),
        entry.providerId() + "/" + entry.toolName(),
        safeArguments(entry.arguments()),
        conversationId,
        runId,
        status.wireValue(),
        actionLabel,
        targetLabel,
        impactLabel,
        expiresAt,
        outcomeMessage);
  }

  private static UiApprovalStatus approvalStatus(
      ZalavaToolApprovalRequests.Entry entry, Instant now) {
    return switch (entry.decision()) {
      case PENDING -> isExpired(entry, now) ? UiApprovalStatus.EXPIRED : UiApprovalStatus.PENDING;
      case DENIED -> UiApprovalStatus.DENIED;
      case REVOKED -> UiApprovalStatus.REVOKED;
      case ALLOWED -> {
        String executionOutcome =
            entry.attributes().getOrDefault(ZalavaToolApprovalRequests.EXECUTION_OUTCOME, "");
        yield switch (executionOutcome) {
          case "succeeded" -> UiApprovalStatus.COMPLETED;
          case "failed" -> UiApprovalStatus.FAILED;
          default -> UiApprovalStatus.APPROVED;
        };
      }
    };
  }

  private static boolean isExpired(ZalavaToolApprovalRequests.Entry entry, Instant now) {
    String raw = entry.attributes().get("permissionPolicyExpiresAt");
    if (raw == null || raw.isBlank()) return false;
    try {
      return now.isAfter(Instant.parse(raw));
    } catch (DateTimeParseException ignored) {
      return false;
    }
  }

  private static String publicConversationId(ZalavaToolApprovalRequests.Entry entry, Actor actor) {
    String raw = entry.attributes().get("conversationId");
    if (raw == null || raw.isBlank()) return "";
    try {
      ActorConversationId parsed = ActorConversationId.parse(raw);
      return parsed.actor().accountId().equals(actor.accountId()) ? parsed.reference().value() : "";
    } catch (IllegalArgumentException notActorScoped) {
      return "";
    }
  }

  private enum UiApprovalStatus {
    PENDING("pending", ""),
    APPROVED("approved", "Approved."),
    COMPLETED("completed", "Approved and completed."),
    FAILED("failed", "Approved, but execution failed. It was not retried."),
    DENIED("denied", "Permission denied; operation was not run."),
    EXPIRED("expired", "Approval request expired; operation was not run."),
    REVOKED("revoked", "Approval was revoked.");

    private final String wireValue;
    private final String outcomeMessage;

    UiApprovalStatus(String wireValue, String outcomeMessage) {
      this.wireValue = wireValue;
      this.outcomeMessage = outcomeMessage;
    }

    String wireValue() {
      return wireValue;
    }

    String outcomeMessage() {
      return outcomeMessage;
    }
  }

  synchronized String decideDirect(String loginName, UiCommand.DecideDirectApproval command) {
    Actor actor = actors.actorForLogin(loginName);
    return boundary.redact(
        directApprovals.decide(
            actor,
            actors.roleForLogin(loginName),
            command.requestId(),
            command.decision() == UiCommand.DecideApproval.Decision.ALLOW_ONCE));
  }

  private String safeArguments(JsonNode arguments) {
    String preview = boundary.redact(JSON.writeValueAsString(sanitize(arguments)));
    return preview.length() > 1000 ? preview.substring(0, 1000) + "…" : preview;
  }

  private static Object sanitize(JsonNode arguments) {
    if (arguments.isObject()) {
      Map<String, Object> safe = new LinkedHashMap<>();
      for (var property : arguments.properties()) {
        String name = property.getKey();
        safe.put(
            name,
            name.toLowerCase(Locale.ROOT)
                    .matches(".*(password|secret|token|authorization|api.?key|credential).*")
                ? ModelBoundary.REDACTION
                : sanitize(property.getValue()));
      }
      return safe;
    }
    if (arguments.isArray()) {
      return StreamSupport.stream(arguments.spliterator(), false)
          .map(UiApprovalDecisions::sanitize)
          .toList();
    }
    return arguments;
  }

  Task decide(String loginName, UiCommand.DecideApproval command) {
    Actor actor = actors.actorForLogin(loginName);
    ActorTaskReference taskReference = new ActorTaskReference(command.jobId());
    Task task = tasks.get(actor, taskReference);
    if (task.getStatus() != Task.Status.awaiting_human_input) {
      throw new IllegalStateException("Job is not waiting for an approval decision");
    }
    ZalavaToolApprovalRequests.Entry approval =
        approvals.get(actor, taskReference, command.requestId());
    if (actors.roleForLogin(loginName) == AccountRole.MEMBER
        && !"MEMBER".equals(approval.attributes().get("accountRole"))) {
      throw new ZalavaToolApprovalRequests.NotFoundException(command.requestId());
    }
    switch (command.decision()) {
      case ALLOW_ONCE -> operations.allowUnscoped(command.requestId());
      case DENY -> operations.denyUnscoped(command.requestId());
    }
    if (!approvals.hasPending(actor, taskReference)) {
      tasks.resume(actor, taskReference);
    }
    return tasks.get(actor, taskReference);
  }
}
