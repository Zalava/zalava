import React, { useEffect, useState } from "react";
import { SurfaceActionBar, SurfaceBanner, SurfaceCard } from "./primitives.jsx";

function matchesFilter(query, fields) {
  if (!query) return true;
  const haystack = fields.filter(Boolean).join(" ").toLowerCase();
  return haystack.includes(query);
}

/**
 * Shared A2UI 1.0 role & permission editor composite for member default and per-account tool/page
 * access and Chat confirmation policy. Rendered identically in /zalava/accounts/permissions,
 * /zalava/accounts/permissions/surface, and inline in Chat.
 */
export function RolePermissionSurface({
  surfaceId,
  moduleFilter = "",
  subject = "member",
  personSelected = false,
  memberSubject = true,
  accountEnabled = true,
  people = [],
  toolActionId,
  toolActionToken,
  confirmationActionId = "",
  confirmationActionToken = "",
  batchActionId,
  batchActionToken,
  resetVersion = 0,
  pageActionId,
  pageActionToken,
  statusMessage,
  fallbackUrl,
  tools = [],
  pages = [],
  embedded = false,
  inPage = false,
  submitting = false,
  refreshing = false,
  submitError = "",
  onSubmit,
  onRefresh,
  onSelectSubject,
}) {
  const [pendingKey, setPendingKey] = useState("");
  const [draft, setDraft] = useState({});
  const edits = Object.values(draft);
  const batch = Boolean(inPage && batchActionId && batchActionToken);
  useEffect(() => setDraft({}), [resetVersion, subject]);
  const [selectedModule, setSelectedModule] = useState("");
  const [searchQuery, setSearchQuery] = useState("");
  const busy = submitting || refreshing;
  const GroupHeading = embedded || inPage ? "h3" : "h2";

  const activeSubject = subject || "member";
  const selectedPerson = personSelected ? people.find((p) => p.id === activeSubject) : null;
  const subjectDescription = selectedPerson
    ? `Permissions and Chat confirmations for ${selectedPerson.name} (${selectedPerson.role})`
    : activeSubject === "administrator"
      ? "Administrator tool access is fixed; manage Chat confirmation defaults for administrator accounts only"
      : moduleFilter
        ? `Filtered to module ${moduleFilter} · Applies to member accounts only (not administrators)`
        : "Default access and Chat confirmations for member accounts only (not administrators)";

  const normalizedQuery = searchQuery.trim().toLowerCase();
  const moduleIds = Array.from(new Set([...tools, ...pages].map((row) => row.moduleId))).sort();
  const activeModule = moduleIds.includes(selectedModule) ? selectedModule : "";
  const visibleTools = tools.filter((tool) => {
    if (activeModule && tool.moduleId !== activeModule) return false;
    return matchesFilter(normalizedQuery, [
      tool.toolName,
      tool.displayName,
      tool.providerId,
      tool.providerName,
      tool.moduleId,
      tool.description,
    ]);
  });
  const visiblePages = pages.filter((page) => {
    if (activeModule && page.moduleId !== activeModule) return false;
    return matchesFilter(normalizedQuery, [page.title, page.pageId, page.moduleId, page.description]);
  });

  const stageEdit = (key, actionId, row, target, before, after) => {
    setDraft((current) => {
      const remaining = { ...current };
      if (before === after) delete remaining[key];
      else remaining[key] = { actionId, moduleId: row.moduleId, providerId: row.providerId, target, before, after };
      return remaining;
    });
  };

  const savePermissions = () => {
    if (busy || edits.length === 0) return;
    onSubmit({
      surfaceId,
      moduleId: "permissions",
      actionId: batchActionId,
      actionToken: batchActionToken,
      values: { moduleFilter, subject: activeSubject },
      permissionEdits: edits,
    });
  };

  const updateToolAccess = (tool, decision) => {
    if (busy || (decision === "ALLOW" && !tool.eligible) || tool.hostAccessNote || !memberSubject) return;
    if (batch) {
      stageEdit(`tool:${tool.moduleId}:${tool.providerId}:${tool.toolName}`, toolActionId,
        tool, tool.toolName, tool.accessChoice, decision);
      return;
    }
    setPendingKey(`tool:${tool.moduleId}:${tool.providerId}:${tool.toolName}`);
    onSubmit({
      surfaceId,
      moduleId: "permissions",
      actionId: toolActionId,
      actionToken: toolActionToken,
      values: {
        moduleId: tool.moduleId,
        providerId: tool.providerId,
        toolName: tool.toolName,
        decision,
        allowed: String(decision === "ALLOW"),
        moduleFilter,
        subject: activeSubject,
      },
      replacementSecrets: {},
    });
  };

  const updateToolConfirmation = (tool, choice) => {
    if (busy || !confirmationActionId || !confirmationActionToken) return;
    if (batch) {
      stageEdit(`conf:${tool.moduleId}:${tool.providerId}:${tool.toolName}`, confirmationActionId,
        tool, tool.toolName, tool.confirmationChoice, choice);
      return;
    }
    setPendingKey(`conf:${tool.moduleId}:${tool.providerId}:${tool.toolName}`);
    onSubmit({
      surfaceId,
      moduleId: "permissions",
      actionId: confirmationActionId,
      actionToken: confirmationActionToken,
      values: {
        moduleId: tool.moduleId,
        providerId: tool.providerId,
        toolName: tool.toolName,
        choice,
        moduleFilter,
        subject: activeSubject,
      },
      replacementSecrets: {},
    });
  };

  const updatePageAccess = (page, decision) => {
    if (busy || !memberSubject) return;
    if (batch) {
      stageEdit(`page:${page.moduleId}:${page.pageId}`, pageActionId,
        page, page.pageId, page.accessChoice, decision);
      return;
    }
    setPendingKey(`page:${page.moduleId}:${page.pageId}`);
    onSubmit({
      surfaceId,
      moduleId: "permissions",
      actionId: pageActionId,
      actionToken: pageActionToken,
      values: {
        moduleId: page.moduleId,
        pageId: page.pageId,
        decision,
        allowed: String(decision === "ALLOW"),
        moduleFilter,
        subject: activeSubject,
      },
      replacementSecrets: {},
    });
  };

  const subjectSelectId = inPage ? "permission-subject" : `permission-subject-${surfaceId}`;
  const filterInputId = inPage ? "permission-filter" : `permission-filter-${surfaceId}`;
  const clearHref = inPage ? "/zalava/accounts/permissions" : "/zalava/accounts/permissions/surface";
  const hasConfirmationSupport = Boolean(confirmationActionId && confirmationActionToken);

  return (
    <SurfaceCard
      ariaLabel="Member tool and page permissions"
      surfaceId={surfaceId}
      surfaceKind="role-permissions"
      moduleId={moduleFilter}
      title={inPage ? "Role & account permissions" : "Member tool & page permissions"}
      subtitle={subjectDescription}
      embedded={embedded}
      inPage={inPage}
      busy={busy}
    >
      {moduleFilter && !embedded && (
        <p className="zalava-surface-subtitle">
          <a className="zalava-surface-clear-filter" href={clearHref}>
            Show all modules
          </a>
        </p>
      )}
      <SurfaceBanner kind="status" message={batch ? "" : statusMessage} />
      <SurfaceBanner kind="error" message={submitError} onRetry={onRefresh} />

      {!accountEnabled && (
        <p className="zalava-surface-notice" role="status">
          This account is disabled and cannot use these permissions.
        </p>
      )}

      <div className="zalava-surface-controls-bar">
        {onSelectSubject && (
          <div className="zalava-surface-field zalava-surface-subject-field">
            <label htmlFor={subjectSelectId}>Manage permissions for</label>
            <select
              id={subjectSelectId}
              className="zalava-field"
              value={activeSubject}
              disabled={busy || edits.length > 0}
              onChange={(event) => onSelectSubject(event.target.value)}
            >
              <optgroup label="Role defaults">
                <option value="member">All members</option>
                <option value="administrator">All administrators</option>
              </optgroup>
              {people.length > 0 && (
                <optgroup label="People">
                  {people.map((person) => (
                    <option key={person.id} value={person.id}>
                      {person.name} · {person.role}
                      {person.enabled ? "" : " · Disabled"}
                    </option>
                  ))}
                </optgroup>
              )}
            </select>
          </div>
        )}

        {(tools.length > 0 || pages.length > 0) && (
          <div className="zalava-surface-field zalava-surface-search-field">
            <label htmlFor={filterInputId}>Find an app or tool</label>
            <input
              id={filterInputId}
              className="zalava-field"
              type="search"
              placeholder="Search by name or description"
              autoComplete="off"
              value={searchQuery}
              onChange={(event) => setSearchQuery(event.target.value)}
            />
            <p className={normalizedQuery ? "zalava-surface-help" : "zalava-surface-live-empty"} data-permission-filter-status role="status">
              {normalizedQuery && `${visibleTools.length + visiblePages.length} matching`}
            </p>
          </div>
        )}
      </div>

      <div className="zalava-surface-group">
        <GroupHeading>Module tools ({visibleTools.length})</GroupHeading>
        {!moduleFilter && moduleIds.length > 1 && (
          <div className="zalava-surface-filter-bar" role="group" aria-label="Filter permissions by module">
            <button
              type="button"
              className="zalava-surface-filter-chip"
              aria-pressed={activeModule === ""}
              onClick={() => setSelectedModule("")}
            >
              All ({tools.length})
            </button>
            {moduleIds.map((id) => (
              <button
                key={id}
                type="button"
                className="zalava-surface-filter-chip"
                aria-pressed={activeModule === id}
                onClick={() => setSelectedModule(id)}
              >
                {id} ({tools.filter((t) => t.moduleId === id).length})
              </button>
            ))}
          </div>
        )}
        {visibleTools.length === 0 ? (
          <p className="zalava-surface-empty">
            {tools.length > 0
              ? "No module tools match this filter."
              : "No configurable module tools available."}
          </p>
        ) : (
          <ul className="zalava-surface-list">
            {visibleTools.map((tool) => {
              const key = `${tool.moduleId}:${tool.providerId}:${tool.toolName}`;
              const accessChoice = draft[`tool:${key}`]?.after || tool.accessChoice;
              const confirmationChoice = draft[`conf:${key}`]?.after || tool.confirmationChoice;
              const rowBusy = submitting && pendingKey === `tool:${key}`;
              const confBusy = submitting && pendingKey === `conf:${key}`;
              const policyHintId = `tool-policy-${key.replace(/[^a-zA-Z0-9_-]/g, "-")}`;
              const hasHostNote = Boolean(tool.hostAccessNote);
              const badgeText = !memberSubject || personSelected
                ? tool.accessEffective || (tool.membersAllowed ? "Allowed" : "Not allowed")
                : tool.membersAllowed
                  ? "Members allowed"
                  : "Admins only";
              const inheritConfLabel = personSelected
                ? "Inherit role default"
                : tool.sideEffecting === "false" || hasHostNote
                  ? "Default: no confirmation"
                  : "Existing policy";
              const confirmationEffect = {
                REQUIRE: "Require confirmation",
                AUTO: "Run without confirmation",
                INHERIT: tool.sideEffecting === "false" || hasHostNote
                  ? "Run without confirmation by default"
                  : "Existing approval policy",
              }[tool.confirmationEffective];
              return (
                <li
                  className="zalava-surface-row"
                  key={key}
                  data-permission-tool-row={key}
                  data-permission-tool={`${tool.providerId}:${tool.toolName}`}
                >
                  <div className="zalava-surface-row-main">
                    <div className="zalava-surface-row-heading">
                      <strong>{tool.displayName || tool.toolName}</strong>
                      {!hasHostNote && <span className="zalava-surface-badge">{badgeText}</span>}
                      {!tool.eligible && !hasHostNote && (
                        <span className="zalava-surface-badge zalava-surface-badge--muted" id={policyHintId}>
                          Restricted by host policy
                        </span>
                      )}
                      {tool.available === false && (
                        <span className="zalava-surface-badge zalava-surface-badge--muted">
                          Provider unavailable
                        </span>
                      )}
                    </div>
                    <p className="zalava-surface-subtitle">
                      <code>
                        {tool.providerId}/{tool.toolName}
                      </code>
                      {!moduleFilter ? ` (${tool.moduleId})` : ""}
                      {tool.description ? ` — ${tool.description}` : ""}
                      {personSelected && tool.accessSource ? ` · ${tool.accessSource}` : ""}
                    </p>
                    {hasHostNote && <p className="zalava-surface-meta-note">{tool.hostAccessNote}</p>}
                  </div>
                  <div className="zalava-surface-row-actions zalava-surface-permission-controls">
                    {hasHostNote ? null : !memberSubject ? (
                      <span className="zalava-surface-meta-note">
                        {!accountEnabled
                          ? "Not allowed · Account disabled"
                          : tool.available === false
                            ? "Not allowed · Provider unavailable"
                            : "Allowed · Administrator"}
                      </span>
                    ) : personSelected || batch ? (
                      <label className="zalava-surface-inline-select">
                        <span>Access</span>
                        <select
                          className="zalava-field"
                          aria-label={`Tool access for ${tool.toolName}`}
                          value={accessChoice || "INHERIT"}
                          disabled={busy}
                          aria-describedby={!tool.eligible ? policyHintId : undefined}
                          onChange={(event) => updateToolAccess(tool, event.target.value)}
                        >
                          {personSelected && <option value="INHERIT">Inherit role default</option>}
                          <option value="ALLOW" disabled={!tool.eligible}>Allow</option>
                          <option value="DENY">Deny</option>
                        </select>
                        {rowBusy && <span className="zalava-surface-help">Saving…</span>}
                      </label>
                    ) : (
                      <button
                        className={
                          tool.membersAllowed
                            ? "zalava-button zalava-button--secondary"
                            : "zalava-button"
                        }
                        type="button"
                        disabled={!tool.eligible}
                        aria-disabled={busy || !tool.eligible}
                        aria-describedby={!tool.eligible ? policyHintId : undefined}
                        aria-label={
                          tool.membersAllowed
                            ? `Set admin only for ${tool.toolName}`
                            : `Allow members for ${tool.toolName}`
                        }
                        onClick={() => updateToolAccess(tool, tool.membersAllowed ? "DENY" : "ALLOW")}
                      >
                        {rowBusy ? "Updating…" : tool.membersAllowed ? "Set admin only" : "Allow members"}
                      </button>
                    )}

                    {hasConfirmationSupport && (
                      <label className="zalava-surface-inline-select">
                        <span>Chat confirmation</span>
                        <select
                          className="zalava-field"
                          aria-label={`Chat confirmation for ${tool.toolName}`}
                          value={confirmationChoice || "INHERIT"}
                          disabled={busy}
                          onChange={(event) => updateToolConfirmation(tool, event.target.value)}
                        >
                          <option value="INHERIT">{inheritConfLabel}</option>
                          <option value="REQUIRE">Require confirmation</option>
                          <option value="AUTO" disabled={tool.available === false}>
                            Run without confirmation
                          </option>
                        </select>
                        <span className="zalava-surface-help">
                          {confBusy ? "Saving…" : confirmationEffect &&
                            `${confirmationEffect}${tool.confirmationSource ? ` · ${tool.confirmationSource}` : ""}`}
                        </span>
                      </label>
                    )}
                  </div>
                </li>
              );
            })}
          </ul>
        )}
      </div>

      <div className="zalava-surface-group">
        <GroupHeading>Module pages ({visiblePages.length})</GroupHeading>
        {visiblePages.length === 0 ? (
          <p className="zalava-surface-empty">
            {pages.length > 0
              ? "No module pages match this filter."
              : "No configurable module pages available."}
          </p>
        ) : (
          <ul className="zalava-surface-list">
            {visiblePages.map((page) => {
              const key = `${page.moduleId}:${page.pageId}`;
              const accessChoice = draft[`page:${key}`]?.after || page.accessChoice;
              const rowBusy = submitting && pendingKey === `page:${key}`;
              const pageLabel = page.title || page.pageId;
              const pageBadge = !memberSubject || personSelected
                ? page.membersAllowed
                  ? "Allowed"
                  : "Not allowed"
                : page.membersAllowed
                  ? "Members allowed"
                  : "Admins only";
              return (
                <li
                  className="zalava-surface-row"
                  key={key}
                  data-permission-page-row={key}
                  data-permission-app={key}
                >
                  <div className="zalava-surface-row-main">
                    <div className="zalava-surface-row-heading">
                      <strong>{pageLabel}</strong>
                      <span className="zalava-surface-badge">{pageBadge}</span>
                    </div>
                    <p className="zalava-surface-subtitle">
                      <code>
                        {page.moduleId}/{page.pageId}
                      </code>
                      {page.description ? ` — ${page.description}` : ""}
                      {personSelected && page.accessSource ? ` · ${page.accessSource}` : ""}
                    </p>
                  </div>
                  <div className="zalava-surface-row-actions">
                    {!memberSubject ? (
                      <span className="zalava-surface-meta-note">
                        {!accountEnabled
                          ? "Not allowed · Account disabled"
                          : page.available === false
                            ? "Not allowed · App unavailable"
                            : "Allowed · Administrator access"}
                      </span>
                    ) : personSelected || batch ? (
                      <label className="zalava-surface-inline-select">
                        <span>App access</span>
                        <select
                          className="zalava-field"
                          aria-label={`App access for ${pageLabel}`}
                          value={accessChoice || "INHERIT"}
                          disabled={busy}
                          onChange={(event) => updatePageAccess(page, event.target.value)}
                        >
                          {personSelected && <option value="INHERIT">Inherit role default</option>}
                          <option value="ALLOW" disabled={page.available === false}>
                            Allow
                          </option>
                          <option value="DENY">Deny</option>
                        </select>
                        {rowBusy && <span className="zalava-surface-help">Saving…</span>}
                      </label>
                    ) : (
                      <button
                        className={
                          page.membersAllowed
                            ? "zalava-button zalava-button--secondary"
                            : "zalava-button"
                        }
                        type="button"
                        disabled={!page.membersAllowed && page.available === false}
                        aria-disabled={busy || (!page.membersAllowed && page.available === false)}
                        aria-label={
                          page.membersAllowed
                            ? `Set admin only for ${pageLabel}`
                            : `Allow members for ${pageLabel}`
                        }
                        onClick={() => updatePageAccess(page, page.membersAllowed ? "DENY" : "ALLOW")}
                      >
                        {rowBusy ? "Updating…" : page.membersAllowed ? "Set admin only" : "Allow members"}
                      </button>
                    )}
                  </div>
                </li>
              );
            })}
          </ul>
        )}
      </div>

      {batch && (tools.length > 0 || pages.length > 0) && (
        <div className={`zalava-surface-actions${edits.length || statusMessage ? " zalava-surface-permission-save" : ""}`}>
          <button type="button" className="zalava-button" disabled={busy || edits.length === 0} onClick={savePermissions}>
            {submitting ? "Saving permissions…" : "Save permissions"}
          </button>
          {edits.length > 0 && (
            <button type="button" className="zalava-button zalava-button--secondary" disabled={busy} onClick={() => setDraft({})}>
              Discard changes
            </button>
          )}
          <span className="zalava-surface-help" role="status">
            {edits.length > 0 ? `${edits.length} unsaved ${edits.length === 1 ? "change" : "changes"}` : statusMessage}
          </span>
        </div>
      )}
      <SurfaceActionBar
        embedded={embedded}
        inPage={inPage}
        fallbackUrl={fallbackUrl}
        fallbackLabel="Open permissions page"
      >
        <button
          className="zalava-button zalava-button--secondary"
          type="button"
          disabled={busy || edits.length > 0}
          onClick={() => {
            if (!busy && edits.length === 0) onRefresh();
          }}
        >
          {refreshing ? "Refreshing…" : "Refresh"}
        </button>
      </SurfaceActionBar>
    </SurfaceCard>
  );
}
