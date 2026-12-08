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

/**
 * Host-owned trusted inline approval card. Rendered outside model Markdown so model output can
 * never construct or imitate actionable approval controls.
 */
export function InlineApprovalCard({ approval, connected, onDecide }) {
  const state = approvalState(approval);
  const pending = isPendingApproval(approval);
  const statusText = approvalStatusLabel(state);
  const actionText = approval.actionLabel ? friendlyLabel(approval.actionLabel) : friendlyLabel(approval.summary);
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
        {pending ? <>Review this action: <strong>{actionText}</strong>.</> : <strong>{actionText}</strong>}
      </p>
      {(targetText || impactText) && (
        <dl className="inline-approval-meta">
          {targetText && (
            <div>
              <dt>Target</dt>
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
