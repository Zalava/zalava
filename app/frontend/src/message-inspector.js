// Pure formatting, ordering, and preference helpers for the selected-message execution inspector.

export const INSPECTOR_PREFERENCE_KEY = "zalava.chat.inspector.open";

export function formatDurationLabel(value) {
  if (value === null || value === undefined || !Number.isFinite(value) || value < 0) {
    return "Unavailable";
  }
  const ms = Math.round(value);
  const minutes = Math.floor(ms / 60000);
  const seconds = Math.floor((ms % 60000) / 1000);
  const remainder = ms % 1000;
  return [minutes && `${minutes} min`, seconds && `${seconds} s`, (remainder || !ms) && `${remainder} ms`]
    .filter(Boolean)
    .join(" ");
}

export function formatMetricCount(value, unit) {
  if (value === null || value === undefined || !Number.isFinite(value) || value < 0) {
    return "Unavailable";
  }
  return `${Math.round(value).toLocaleString("en-US")} ${unit}`;
}

export function formatTextOrUnavailable(value) {
  return typeof value === "string" && value.trim().length > 0 ? value.trim() : "Unavailable";
}

export function toolStatusLabel(tool) {
  if (!tool) return "Unknown";
  if (tool.actionOutcome) {
    return (
      { accepted: "Provider returned success", unknown: "Action outcome unknown" }[tool.actionOutcome] ??
      "Action outcome unknown"
    );
  }
  if (tool.approvalStatus && tool.approvalStatus !== "pending") {
    return (
      {
        succeeded: "Provider returned success",
        failed: "Failed after approval",
        denied: "Permission denied",
        unknown: "Approval outcome unknown",
      }[tool.approvalStatus] ?? "Approval outcome unknown"
    );
  }
  if (tool.pendingApproval) return "Awaiting permission";
  return tool.success === false ? "Failed" : "Completed";
}

export function orderToolsChronologically(tools) {
  if (!Array.isArray(tools) || tools.length === 0) return [];
  return tools
    .map((tool, index) => ({ tool, index, ts: Date.parse(tool?.at ?? "") }))
    .sort((a, b) => {
      const aValid = Number.isFinite(a.ts);
      const bValid = Number.isFinite(b.ts);
      if (aValid && bValid && a.ts !== b.ts) return a.ts - b.ts;
      return a.index - b.index;
    })
    .map((entry) => entry.tool);
}

/**
 * Summarizes tool execution durations separately from wall-clock run duration so overlapping or
 * paused approval waits are never summed into wall time.
 */
export function summarizeToolTimings(tools) {
  const ordered = orderToolsChronologically(tools);
  let recordedMillis = 0;
  let recordedCount = 0;
  let hasPendingApproval = false;
  let hasApprovalStep = false;

  for (const tool of ordered) {
    if (typeof tool.durationMillis === "number" && Number.isFinite(tool.durationMillis) && tool.durationMillis >= 0) {
      recordedMillis += tool.durationMillis;
      recordedCount += 1;
    }
    if (tool.pendingApproval) {
      hasPendingApproval = true;
      hasApprovalStep = true;
    } else if (tool.approvalStatus || tool.approvalRequestId) {
      hasApprovalStep = true;
    }
  }

  return {
    toolCount: ordered.length,
    toolElapsedMillis: recordedCount > 0 ? recordedMillis : null,
    hasPendingApproval,
    hasApprovalStep,
  };
}

export function loadInspectorPreference(storage) {
  try {
    const store = storage ?? (typeof window !== "undefined" ? window.localStorage : null);
    return store?.getItem(INSPECTOR_PREFERENCE_KEY) === "true";
  } catch {
    return false;
  }
}

export function saveInspectorPreference(open, storage) {
  try {
    const store = storage ?? (typeof window !== "undefined" ? window.localStorage : null);
    store?.setItem(INSPECTOR_PREFERENCE_KEY, open ? "true" : "false");
  } catch {
    // Storage may be unavailable in private browsing or restricted contexts.
  }
}
