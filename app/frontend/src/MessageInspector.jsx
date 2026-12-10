import React, { useRef } from "react";
import {
  formatDurationLabel,
  formatMetricCount,
  formatTextOrUnavailable,
  orderToolsChronologically,
  summarizeToolTimings,
  toolStatusLabel,
} from "./message-inspector.js";

function formatDate(value) {
  if (!value) return "Unavailable";
  const date = new Date(value);
  return Number.isNaN(date.getTime())
    ? value
    : date.toLocaleString(undefined, { month: "short", day: "numeric", hour: "2-digit", minute: "2-digit" });
}

function formatNumber(value) {
  if (value === null || value === undefined || !Number.isFinite(value) || value < 0) {
    return "Unavailable";
  }
  return Math.round(value).toLocaleString("en-US");
}

function formatBudgetPair(used, budget) {
  const formattedUsed = formatNumber(used);
  const formattedBudget = formatNumber(budget);
  if (formattedUsed === "Unavailable" && formattedBudget === "Unavailable") {
    return "Unavailable";
  }
  return `${formattedUsed} / ${formattedBudget} chars`;
}

/**
 * Selected-message execution inspector rendered inside the collapsible right-hand Workspace panel.
 * Displays actor-filtered run overview, character/token metrics (truthfully marked Unavailable
 * when uninstrumented), context composition, and chronologically ordered tool calls.
 */
export function MessageInspector({
  assistantMessages,
  selectedMessageId,
  onSelectMessage,
  expandedToolId,
  onCollapseTool,
  evidenceError,
  onRetryEvidence,
  onJumpToApproval,
}) {
  const prevBtnRef = useRef(null);
  const nextBtnRef = useRef(null);
  if (!assistantMessages || assistantMessages.length === 0) {
    return (
      <section className="message-inspector" aria-label="Message execution details">
        <h2>Message details</h2>
        <p className="message-inspector-empty">Send a message to inspect its execution details here.</p>
      </section>
    );
  }

  const selectedIndex = assistantMessages.findIndex((msg) => msg.id === selectedMessageId);
  const activeIndex = selectedIndex >= 0 ? selectedIndex : assistantMessages.length - 1;
  const message = assistantMessages[activeIndex];
  const run = message.execution ?? null;
  const orderedTools = orderToolsChronologically(message.tools ?? []);
  const toolSummary = summarizeToolTimings(orderedTools);

  const statusText = message.streaming
    ? "Streaming…"
    : run
      ? run.status === "SUCCEEDED"
        ? "Completed"
        : "Failed"
      : message.failure
        ? "Failed"
        : "Evidence unavailable";
  const statusKind = message.streaming
    ? "pending"
    : run?.status === "SUCCEEDED"
      ? "success"
      : run?.status === "FAILED" || message.failure
        ? "danger"
        : "neutral";

  return (
    <section
      className="message-inspector"
      aria-label="Message execution details"
      data-inspected-message-id={message.id}
      data-inspected-run-id={run?.id ?? ""}
    >
      <header className="message-inspector-header">
        <div>
          <h2>Message details</h2>
          <p className="message-inspector-subtitle" aria-live="polite">
            Response {activeIndex + 1} of {assistantMessages.length}
          </p>
        </div>
        <span className={`message-inspector-badge message-inspector-badge--${statusKind}`}>{statusText}</span>
      </header>

      {assistantMessages.length > 1 && (
        <div className="message-inspector-nav" role="group" aria-label="Switch inspected response">
          <button
            ref={prevBtnRef}
            className="zalava-button zalava-button--secondary"
            type="button"
            disabled={activeIndex <= 0}
            onClick={() => {
              const targetIndex = activeIndex - 1;
              onSelectMessage(assistantMessages[targetIndex].id);
              if (targetIndex <= 0) {
                requestAnimationFrame(() =>
                  (nextBtnRef.current ?? document.getElementById("inspector-tab-Details"))?.focus(),
                );
              }
            }}
          >
            Previous response
          </button>
          <button
            ref={nextBtnRef}
            className="zalava-button zalava-button--secondary"
            type="button"
            disabled={activeIndex >= assistantMessages.length - 1}
            onClick={() => {
              const targetIndex = activeIndex + 1;
              onSelectMessage(assistantMessages[targetIndex].id);
              if (targetIndex >= assistantMessages.length - 1) {
                requestAnimationFrame(() =>
                  (prevBtnRef.current ?? document.getElementById("inspector-tab-Details"))?.focus(),
                );
              }
            }}
          >
            Next response
          </button>
        </div>
      )}

      {evidenceError && (
        <p className="message-inspector-alert" role="alert">
          {evidenceError}{" "}
          <button className="zalava-button zalava-button--secondary" type="button" onClick={onRetryEvidence}>
            Retry details
          </button>
        </p>
      )}

      {message.streaming && (
        <p className="message-inspector-status" role="status">
          Execution is still in progress. Full metrics appear when the response completes.
        </p>
      )}

      {!message.streaming && !run && orderedTools.length === 0 && (
        <p className="message-inspector-empty">No execution details are available for this answer.</p>
      )}

      {run && (
        <>
          <section className="message-inspector-section" aria-label="Execution overview">
            <h3>Overview</h3>
            <dl className="message-inspector-grid">
              <div>
                <dt>Status</dt>
                <dd>
                  {run.status === "SUCCEEDED" ? "Completed" : "Failed"} · {formatDate(run.at)}
                </dd>
              </div>
              <div>
                <dt>Model</dt>
                <dd>{formatTextOrUnavailable(run.model)}</dd>
              </div>
              <div>
                <dt>Provider</dt>
                <dd>{formatTextOrUnavailable(run.provider)}</dd>
              </div>
              <div>
                <dt>Run wall time</dt>
                <dd>{formatDurationLabel(run.durationMillis)}</dd>
              </div>
              <div>
                <dt>Tool execution time</dt>
                <dd>
                  {toolSummary.toolCount === 0
                    ? "No tool calls"
                    : formatDurationLabel(toolSummary.toolElapsedMillis)}
                </dd>
              </div>
              <div>
                <dt>Approval wait</dt>
                <dd>
                  {toolSummary.hasPendingApproval
                    ? "Awaiting permission"
                    : toolSummary.hasApprovalStep
                      ? "Approval handled separately"
                      : "None"}
                </dd>
              </div>
            </dl>
            {run.error && <p role="alert">{run.error}</p>}
          </section>

          <section className="message-inspector-section" aria-label="Characters and tokens">
            <h3>Characters &amp; tokens</h3>
            <dl className="message-inspector-grid">
              <div>
                <dt>Input characters</dt>
                <dd>{formatMetricCount(run.inputCharacters, "chars")}</dd>
              </div>
              <div>
                <dt>Output characters</dt>
                <dd>{formatMetricCount(run.outputCharacters, "chars")}</dd>
              </div>
              <div>
                <dt>Total characters</dt>
                <dd>{formatMetricCount(run.totalCharacters, "chars")}</dd>
              </div>
              <div>
                <dt>Input tokens</dt>
                <dd>{formatMetricCount(run.inputTokens, "tokens")}</dd>
              </div>
              <div>
                <dt>Output tokens</dt>
                <dd>{formatMetricCount(run.outputTokens, "tokens")}</dd>
              </div>
              <div>
                <dt>Total tokens</dt>
                <dd>{formatMetricCount(run.totalTokens, "tokens")}</dd>
              </div>
            </dl>
          </section>

          <section className="message-inspector-section" aria-label="Context used">
            <h3>Context used</h3>
            <dl className="message-inspector-grid">
              <div>
                <dt>Budget used</dt>
                <dd>{formatBudgetPair(run.contextCharactersUsed, run.contextCharacterBudget)}</dd>
              </div>
              <div>
                <dt>Available tools</dt>
                <dd>{formatNumber(run.selectedToolCount)}</dd>
              </div>
              {run.contextSources?.map((source, index) => {
                const label = String(source.sourceType || "").replaceAll("_", " ").toLowerCase();
                const title = label ? label.charAt(0).toUpperCase() + label.slice(1) : "Source";
                return (
                  <div key={index}>
                    <dt>{title}</dt>
                    <dd>{formatBudgetPair(source.charactersUsed, source.charactersAvailable)}</dd>
                  </div>
                );
              })}
            </dl>
          </section>
        </>
      )}

      <section className="message-inspector-section" aria-label="Tool calls">
        <h3>Tool calls</h3>
        {orderedTools.length === 0 && <p className="message-inspector-empty">No recorded tool calls for this answer.</p>}
        {orderedTools.map((tool, index) => {
          const toolId = `approval-tool-${message.runId ?? message.id}-${index}`;
          const isExpanded = expandedToolId === toolId;
          return (
            <details
              key={toolId}
              id={toolId}
              className="answer-tool"
              open={isExpanded || undefined}
              onToggle={(event) => {
                if (!event.currentTarget.open && isExpanded && onCollapseTool) onCollapseTool();
              }}
            >
              <summary>
                Action {index + 1}: {tool.name} · {toolStatusLabel(tool)} · {formatDurationLabel(tool.durationMillis)}
              </summary>
              <p>Provider: {formatTextOrUnavailable(tool.provider)}</p>
              {tool.approvalRequestId && onJumpToApproval && (
                <p>
                  <button
                    className="zalava-button zalava-button--secondary message-inspector-jump"
                    type="button"
                    onClick={() => onJumpToApproval(tool.approvalRequestId)}
                  >
                    Jump to approval card
                  </button>
                </p>
              )}
              <strong>Input</strong>
              <pre>{tool.input ?? "Input unavailable"}</pre>
              <strong>Result</strong>
              <pre>{tool.result ?? "No result recorded"}</pre>
              {tool.error && (!tool.approvalStatus || tool.approvalStatus === "pending") && (
                <p role="alert">{tool.error}</p>
              )}
            </details>
          );
        })}
      </section>
    </section>
  );
}
