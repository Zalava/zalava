import assert from "node:assert/strict";
import test from "node:test";
import {
  CONVERSATION_SIDEBAR_STORAGE_KEY,
  pendingApprovalsByConversation,
  readSidebarPreference,
  writeSidebarPreference,
} from "./conversation-sidebar.js";

test("sidebar preference defaults to desktopDefault and persists explicit state", () => {
  const values = new Map();
  const storage = {
    getItem: (key) => (values.has(key) ? values.get(key) : null),
    setItem: (key, value) => values.set(key, value),
  };
  assert.equal(readSidebarPreference(storage, true), true);
  assert.equal(readSidebarPreference(storage, false), false);

  writeSidebarPreference(storage, false);
  assert.equal(values.get(CONVERSATION_SIDEBAR_STORAGE_KEY), "false");
  assert.equal(readSidebarPreference(storage, true), false);

  writeSidebarPreference(storage, true);
  assert.equal(readSidebarPreference(storage, false), true);
});

test("pendingApprovalsByConversation counts only pending conversation-bound approvals", () => {
  const counts = pendingApprovalsByConversation([
    { requestId: "a1", conversationId: "c1", status: "PENDING" },
    { requestId: "a2", conversationId: "c1", status: "PENDING" },
    { requestId: "a3", conversationId: "c1", status: "APPROVED" },
    { requestId: "a4", conversationId: "c2", status: "PENDING" },
    { requestId: "a5", conversationId: null, status: "PENDING" },
  ]);
  assert.equal(counts.get("c1"), 2);
  assert.equal(counts.get("c2"), 1);
  assert.equal(counts.has(null), false);
});
