// Pure state and placement helpers for host-owned inline chat approval cards.

export const STATUS_LABELS = {
  pending: "Permission needed",
  submitting: "Submitting…",
  approved: "Approved",
  completed: "Completed",
  failed: "Failed after approval",
  denied: "Denied",
  expired: "Expired",
  revoked: "Revoked",
};

export function approvalState(entry) {
  if (!entry) return "unknown";
  if (entry.submitting) return "submitting";
  if (entry.status) return entry.status;
  return entry.pending ? "pending" : "completed";
}

export function approvalStatusLabel(state) {
  return STATUS_LABELS[state] ?? "Status unavailable";
}

export function isPendingApproval(entry) {
  const state = approvalState(entry);
  return state === "pending" || state === "submitting";
}

export function isActionableApproval(entry) {
  return Boolean(entry) && !entry.submitting && approvalState(entry) === "pending";
}

/**
 * Partitions server-authored approvals into inline chat placement, cross-conversation pending
 * navigation, and unassociated fallback entries without duplicating controls.
 */
export function partitionApprovals(approvalsMap, activeConversationId, messageRunIds = new Set()) {
  const byRunId = new Map();
  const inlineUnattached = [];
  const otherConversations = [];
  const unassociated = [];
  const allPending = [];

  for (const [requestId, entry] of Object.entries(approvalsMap ?? {})) {
    const item = { requestId, ...entry };
    const pending = isPendingApproval(item);
    if (pending) allPending.push(item);

    const convId = item.conversationId ?? "";
    if (!convId) {
      if (pending) unassociated.push(item);
      continue;
    }
    if (convId === activeConversationId) {
      if (item.runId && messageRunIds.has(item.runId)) {
        const list = byRunId.get(item.runId) ?? [];
        list.push(item);
        byRunId.set(item.runId, list);
      } else {
        inlineUnattached.push(item);
      }
    } else if (pending) {
      otherConversations.push(item);
    }
  }

  return { byRunId, inlineUnattached, otherConversations, unassociated, allPending };
}
