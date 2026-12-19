import test from "node:test";
import assert from "node:assert/strict";
import {
  approvalState,
  approvalStatusLabel,
  isActionableApproval,
  isPendingApproval,
  partitionApprovals,
} from "./approval-cards.js";

test("approvalState prioritizes submitting and maps server-authored states", () => {
  assert.equal(approvalState({ status: "pending", submitting: true }), "submitting");
  assert.equal(approvalState({ status: "pending" }), "pending");
  assert.equal(approvalState({ status: "expired" }), "expired");
  assert.equal(approvalState({ status: "denied" }), "denied");
  assert.equal(approvalState({ status: "completed" }), "completed");
  assert.equal(approvalState({ status: "failed" }), "failed");
  assert.equal(approvalStatusLabel("pending"), "Permission needed");
  assert.equal(approvalStatusLabel("expired"), "Expired");
});

test("only non-submitting pending approvals are actionable", () => {
  assert.equal(isActionableApproval({ status: "pending" }), true);
  assert.equal(isActionableApproval({ status: "pending", submitting: true }), false);
  assert.equal(isActionableApproval({ status: "expired" }), false);
  assert.equal(isActionableApproval({ status: "denied" }), false);
  assert.equal(isActionableApproval({ status: "completed" }), false);
  assert.equal(isActionableApproval({ status: "failed" }), false);
  assert.equal(isPendingApproval({ status: "pending", submitting: true }), true);
  assert.equal(isPendingApproval({ status: "expired" }), false);
});

test("partitionApprovals separates run-attached, active-unattached, other-conversation, and fallback approvals", () => {
  const map = {
    "r-run": { conversationId: "c1", runId: "run-1", status: "pending" },
    "r-pre": { conversationId: "c1", runId: "", status: "pending" },
    "r-done": { conversationId: "c1", runId: "run-1", status: "completed" },
    "r-other": { conversationId: "c2", runId: "run-2", status: "pending" },
    "r-other-done": { conversationId: "c2", runId: "run-3", status: "denied" },
    "r-job": { conversationId: "", jobId: "job-1", status: "pending" },
  };
  const partitioned = partitionApprovals(map, "c1", new Set(["run-1"]));
  assert.equal(partitioned.byRunId.get("run-1").length, 2);
  assert.deepEqual(
    partitioned.inlineUnattached.map((item) => item.requestId),
    ["r-pre"],
  );
  assert.deepEqual(
    partitioned.otherConversations.map((item) => item.requestId),
    ["r-other"],
  );
  assert.deepEqual(
    partitioned.unassociated.map((item) => item.requestId),
    ["r-job"],
  );
  assert.deepEqual(
    partitioned.allPending.map((item) => item.requestId),
    ["r-run", "r-pre", "r-other", "r-job"],
  );
});

test("partitionApprovals preserves chronological order across multiple turns and resolved cards", () => {
  const map = {
    "r-1": { conversationId: "c1", runId: "run-1", status: "completed" },
    "r-2": { conversationId: "c1", runId: "run-1", status: "pending" },
    "r-3": { conversationId: "c1", runId: "run-2", status: "pending" },
  };
  const partitioned = partitionApprovals(map, "c1", new Set(["run-1", "run-2"]));
  assert.deepEqual(
    partitioned.byRunId.get("run-1").map((item) => item.requestId),
    ["r-1", "r-2"],
  );
  assert.deepEqual(
    partitioned.byRunId.get("run-2").map((item) => item.requestId),
    ["r-3"],
  );
  assert.equal(partitioned.inlineUnattached.length, 0);
});
