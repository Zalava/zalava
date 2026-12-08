import React from "react";
import { approvalState, approvalStatusLabel, isPendingApproval } from "./approval-cards.js";

function friendlyLabel(value = "") {
  const label = value
    .split("/")
    .at(-1)
    .replace(/([a-z0-9])([A-Z])/g, "$1 $2")
    .replace(/[_.]/g, " ")
    .toLowerCase()
    .replace(/\bapi\b/g, "API");
  return label ? label.charAt(0).toUpperCase() + label.slice(1) : "";
}

export function ApprovalArguments({ value }) {
  let fields;
  try {
    fields = JSON.parse(value);
  } catch {
    fields = null;
  }
  const describe = (item) => {
    if (item === null) return "None";
    if (typeof item === "boolean") return item ? "Yes" : "No";
    if (Array.isArray(item)) return item.map(describe).join("; ");
    if (typeof item === "object") {
      return Object.entries(item)
        .map(([key, nested]) => `${friendlyLabel(key)}: ${describe(nested)}`)
        .join(", ");
    }
    return String(item);
  };
  return (
    <>
      {fields && typeof fields === "object" && !Array.isArray(fields) && (
        <dl className="approval-fields">
          {Object.entries(fields).map(([key, item]) => (
            <div key={key}>
              <dt>{friendlyLabel(key)}</dt>
              <dd>{describe(item)}</dd>
            </div>
          ))}
        </dl>
      )}
      <details className="approval-technical">
        <summary>Technical details</summary>
        <pre className="permission-input">{value}</pre>
      </details>
    </>
  );
}

function parseArgs(value) {
  if (!value) return null;
  try {
    const parsed = JSON.parse(value);
    return parsed && typeof parsed === "object" && !Array.isArray(parsed) ? parsed : null;
  } catch {
    return null;
  }
}

function humanApprovalTitle(approval, fallbackActionText, args) {
  const rawAction = String(approval.actionLabel || "").toLowerCase();
  if (rawAction.includes("permissions_tool_access") && args?.toolName && args?.moduleId) {
    const verb =
      String(args.decision || "").toUpperCase() === "ALLOW"
        ? "Allow"
        : String(args.decision || "").toUpperCase() === "DENY"
          ? "Deny"
          : "Reset";
    const scope = args.target === "MEMBER_DEFAULT" ? "all members (default)" : args.target || "members";
    return `${verb} ${scope} access to tool "${args.toolName}" in ${args.moduleId}`;
  }
  if (rawAction.includes("permissions_page_access") && args?.pageId && args?.moduleId) {
    const verb = String(args.decision || "").toUpperCase() === "ALLOW" ? "Allow" : "Update";
    return `${verb} member access to page "${args.pageId}" in ${args.moduleId}`;
  }
  if (rawAction.includes("modules_lifecycle") && args?.action && args?.moduleId) {
    return `${friendlyLabel(String(args.action))} module "${args.moduleId}"`;
  }
  if (rawAction.includes("modules_configure") && args?.moduleId) {
    return `Update configuration for module "${args.moduleId}"`;
  }
  if (rawAction.includes("modules_install") && args?.moduleId) {
    return `Install module "${args.moduleId}"${args.version ? ` (${args.version})` : ""}`;
  }
  return fallbackActionText;
}

/**
 * Host-owned trusted inline approval card. Rendered outside model Markdown so model output can
 * never construct or imitate actionable approval controls.
 */
export function InlineApprovalCard({ approval, connected, onDecide }) {
  const state = approvalState(approval);
  const pending = isPendingApproval(approval);
  const statusText = approvalStatusLabel(state);
  const fallbackActionText = approval.actionLabel
    ? friendlyLabel(approval.actionLabel)
    : friendlyLabel(approval.summary);
  const parsedArgs = parseArgs(approval.arguments);
  const actionText = humanApprovalTitle(approval, fallbackActionText, parsedArgs);
  const targetText = approval.targetLabel || "";
  const impactText = approval.impactLabel || "";
  const feedbackText = approval.outcomeMessage || "";

  return (
    <section
      id={`approval-card-${approval.requestId}`}
      className={`approval inline-approval-card inline-approval-card--${state}`}
      aria-label={pending ? `Pending permission: ${actionText}` : `Permission decision: ${actionText}`}
      tabIndex={-1}
      data-trusted-approval="true"
      data-request-id={approval.requestId}
      data-approval-status={state}
    >
      <header className="inline-approval-header">
        <span className="inline-approval-provenance">Zalava approval</span>
        <span className={`inline-approval-badge inline-approval-badge--${state}`}>{statusText}</span>
      </header>
      <p className="inline-approval-title">
        <strong>{actionText}</strong>
      </p>
      {(targetText || impactText) && (
        <dl className="inline-approval-meta">
          {targetText && (
            <div>
              <dt>Service</dt>
              <dd>{targetText}</dd>
            </div>
          )}
          {impactText && (
            <div>
              <dt>Impact</dt>
              <dd>{impactText}</dd>
            </div>
          )}
        </dl>
      )}
      {approval.arguments && <ApprovalArguments value={approval.arguments} />}
      {pending && (
        <div className="inline-approval-actions">
          <button
            className="zalava-button"
            type="button"
            disabled={approval.submitting || !connected}
            onClick={() => onDecide(approval.jobId, approval.requestId, "allow-once")}
          >
            Allow once
          </button>
          <button
            className="zalava-button zalava-button--danger"
            type="button"
            disabled={approval.submitting || !connected}
            onClick={() => onDecide(approval.jobId, approval.requestId, "deny")}
          >
            Deny
          </button>
        </div>
      )}
      {pending && !connected && !approval.submitting && (
        <p className="inline-approval-status" role="status">
          Reconnect to respond to this approval.
        </p>
      )}
      {approval.submitting && (
        <p className="inline-approval-status" role="status">
          Submitting decision…
        </p>
      )}
      {!pending && feedbackText && (
        <p className="inline-approval-status" role="status">
          {feedbackText}
        </p>
      )}
    </section>
  );
}
