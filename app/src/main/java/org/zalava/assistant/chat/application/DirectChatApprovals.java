package org.zalava.assistant.chat.application;

import java.util.List;
import java.util.Objects;
import org.zalava.capabilities.approval.ZalavaToolApprovalRequests;
import org.zalava.capabilities.management.application.port.in.ManagementApprovedExecution;
import org.zalava.capabilities.operation.application.port.in.ProviderToolOperationException;
import org.zalava.capabilities.operation.application.port.in.ProviderToolOperations;
import org.zalava.identity.accounts.domain.AccountRole;
import org.zalava.identity.accounts.domain.Actor;

/** Owns actor-scoped direct Chat approval decisions independently of the UI transport. */
public final class DirectChatApprovals {
  private final ZalavaToolApprovalRequests approvals;
  private final ProviderToolOperations operations;
  private final ManagementApprovedExecution managementExecution;

  public DirectChatApprovals(
      ZalavaToolApprovalRequests approvals, ProviderToolOperations operations) {
    this(approvals, operations, ManagementApprovedExecution.noop());
  }

  public DirectChatApprovals(
      ZalavaToolApprovalRequests approvals,
      ProviderToolOperations operations,
      ManagementApprovedExecution managementExecution) {
    this.approvals = approvals;
    this.operations = operations;
    this.managementExecution = Objects.requireNonNull(managementExecution);
  }

  public List<ZalavaToolApprovalRequests.Entry> pending(Actor actor, AccountRole role) {
    return approvals.recentEntries().stream()
        .filter(entry -> directFor(entry, actor, role))
        .filter(entry -> entry.decision() == ZalavaToolApprovalRequests.Decision.PENDING)
        .toList();
  }

  /** Recent direct approvals (pending and resolved/expired) for authoritative UI restoration. */
  public List<ZalavaToolApprovalRequests.Entry> recent(Actor actor, AccountRole role) {
    return approvals.recentEntries().stream()
        .filter(entry -> directFor(entry, actor, role))
        .limit(20)
        .toList();
  }

  public String decide(Actor actor, AccountRole role, String requestId, boolean allow) {
    var entry = approvals.get(requestId);
    if (!directFor(entry, actor, role))
      throw new ZalavaToolApprovalRequests.NotFoundException(requestId);
    if (!allow) {
      if (managementExecution.handles(requestId)) {
        approvals.denyUnscoped(requestId);
      } else {
        operations.denyUnscoped(requestId);
      }
      return "Permission denied; operation was not run.";
    }
    if (managementExecution.handles(requestId)) {
      return managementExecution.executeApproved(actor, role, requestId);
    }
    if ("true".equals(entry.attributes().get("hostCallbackRetry"))) {
      approvals.approveChatHostOperation(requestId);
      return "Action approved. Ask the same question again in this conversation within five minutes.";
    }
    if (!entry.sideEffecting()) {
      if (entry.attributes().getOrDefault("conversationId", "").isBlank())
        throw new IllegalStateException(
            "This read request cannot be continued safely; please deny it and try again.");
      operations.approveChatRead(requestId);
      return "Read approved. Ask the same question again in this conversation within five minutes.";
    }
    try {
      var outcome = operations.allowUnscoped(requestId);
      return outcome.result().success()
          ? "Permission allowed once; the provider returned success. External effects were not independently verified."
          : "Permission allowed once, but the operation returned an error. Check the result before retrying.";
    } catch (ProviderToolOperationException failure) {
      if (failure.code() != ProviderToolOperationException.Code.VALIDATION
          && failure.code() != ProviderToolOperationException.Code.EXECUTION
          && failure.code() != ProviderToolOperationException.Code.UNSUPPORTED) throw failure;
      return "The approved action failed: " + failure.getMessage() + ". It was not retried.";
    }
  }

  private static boolean directFor(
      ZalavaToolApprovalRequests.Entry entry, Actor actor, AccountRole role) {
    return actor.accountId().toString().equals(entry.actorId())
        && entry.taskReference() == null
        && !entry.attributes().containsKey(ZalavaToolApprovalRequests.ACTOR_TASK_REFERENCE)
        && "web".equals(entry.attributes().get("permissionPolicyChannel"))
        && (role != AccountRole.MEMBER || "MEMBER".equals(entry.attributes().get("accountRole")))
        && (!"true".equals(entry.attributes().get("managementOperation"))
            || role == AccountRole.ADMIN);
  }
}
