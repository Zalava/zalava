import test from "node:test";
import assert from "node:assert/strict";
import {
  formatDurationLabel,
  formatMetricCount,
  formatTextOrUnavailable,
  loadInspectorPreference,
  orderToolsChronologically,
  saveInspectorPreference,
  summarizeToolTimings,
  toolStatusLabel,
} from "./message-inspector.js";

test("missing metrics format as Unavailable rather than zero", () => {
  assert.equal(formatMetricCount(null, "tokens"), "Unavailable");
  assert.equal(formatMetricCount(undefined, "chars"), "Unavailable");
  assert.equal(formatMetricCount(-1, "tokens"), "Unavailable");
  assert.equal(formatMetricCount(0, "chars"), "0 chars");
  assert.equal(formatMetricCount(1250, "chars"), "1,250 chars");
  assert.equal(formatDurationLabel(null), "Unavailable");
  assert.equal(formatDurationLabel(undefined), "Unavailable");
  assert.equal(formatDurationLabel(420), "420 ms");
  assert.equal(formatTextOrUnavailable(null), "Unavailable");
  assert.equal(formatTextOrUnavailable("  "), "Unavailable");
  assert.equal(formatTextOrUnavailable("openai"), "openai");
});

test("orderToolsChronologically sorts oldest tool call first", () => {
  const ordered = orderToolsChronologically([
    { name: "second", at: "2026-12-07T10:00:05Z" },
    { name: "first", at: "2026-12-07T10:00:01Z" },
    { name: "third", at: "2026-12-07T10:00:09Z" },
  ]);
  assert.deepEqual(
    ordered.map((tool) => tool.name),
    ["first", "second", "third"],
  );
});

test("summarizeToolTimings keeps tool elapsed time and approval waits distinct", () => {
  const summary = summarizeToolTimings([
    { name: "read", durationMillis: 120, success: true },
    { name: "write", durationMillis: 80, pendingApproval: true, approvalStatus: "pending" },
  ]);
  assert.equal(summary.toolCount, 2);
  assert.equal(summary.toolElapsedMillis, 200);
  assert.equal(summary.hasPendingApproval, true);
  assert.equal(summary.hasApprovalStep, true);

  const missingDurations = summarizeToolTimings([{ name: "noop", durationMillis: null }]);
  assert.equal(missingDurations.toolElapsedMillis, null);
  assert.equal(missingDurations.hasApprovalStep, false);
});

test("toolStatusLabel reflects approval and execution outcomes truthfully", () => {
  assert.equal(toolStatusLabel({ pendingApproval: true }), "Awaiting permission");
  assert.equal(toolStatusLabel({ approvalStatus: "denied" }), "Permission denied");
  assert.equal(toolStatusLabel({ approvalStatus: "failed" }), "Failed after approval");
  assert.equal(toolStatusLabel({ actionOutcome: "accepted" }), "Provider returned success");
  assert.equal(toolStatusLabel({ success: false }), "Failed");
  assert.equal(toolStatusLabel({ success: true }), "Completed");
});

test("inspector presentation preference defaults to hidden and persists explicitly", () => {
  const map = new Map();
  const storage = {
    getItem: (key) => (map.has(key) ? map.get(key) : null),
    setItem: (key, value) => map.set(key, String(value)),
  };
  assert.equal(loadInspectorPreference(storage), false);
  saveInspectorPreference(true, storage);
  assert.equal(loadInspectorPreference(storage), true);
  saveInspectorPreference(false, storage);
  assert.equal(loadInspectorPreference(storage), false);
});
