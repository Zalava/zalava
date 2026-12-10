import React, { useState } from "react";
import { SurfaceActionBar, SurfaceBanner, SurfaceCard } from "./primitives.jsx";

/**
 * Shared A2UI 1.0 role & permission editor composite for member default tool/page access. Rendered
 * identically in /zalava/accounts/permissions/surface and inline in Chat.
 */
export function RolePermissionSurface({
  surfaceId,
  moduleFilter = "",
  toolActionId,
  toolActionToken,
  pageActionId,
  pageActionToken,
  statusMessage,
  fallbackUrl,
  tools = [],
  pages = [],
  embedded = false,
  submitting = false,
  refreshing = false,
  submitError = "",
  onSubmit,
  onRefresh,
}) {
  const [pendingKey, setPendingKey] = useState("");
  const [selectedModule, setSelectedModule] = useState("");
  const busy = submitting || refreshing;
  const GroupHeading = embedded ? "h3" : "h2";

  const moduleIds = Array.from(new Set(tools.map((tool) => tool.moduleId))).sort();
  const activeModule = moduleIds.includes(selectedModule) ? selectedModule : "";
  const visibleTools = activeModule
    ? tools.filter((tool) => tool.moduleId === activeModule)
    : tools;

  const updateTool = (tool, allowed) => {
    if (busy || !tool.eligible) return;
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
        allowed: String(allowed),
        moduleFilter,
      },
      replacementSecrets: {},
    });
  };

  const updatePage = (page, allowed) => {
    if (busy) return;
    setPendingKey(`page:${page.moduleId}:${page.pageId}`);
    onSubmit({
      surfaceId,
      moduleId: "permissions",
      actionId: pageActionId,
      actionToken: pageActionToken,
      values: {
        moduleId: page.moduleId,
        pageId: page.pageId,
        allowed: String(allowed),
        moduleFilter,
      },
      replacementSecrets: {},
    });
  };

  return (
    <SurfaceCard
      ariaLabel="Member tool and page permissions"
      surfaceId={surfaceId}
      surfaceKind="role-permissions"
      moduleId={moduleFilter}
      title="Member tool & page permissions"
      subtitle={
        moduleFilter
          ? `Filtered to module ${moduleFilter}`
          : "Default member access across installed modules"
      }
      embedded={embedded}
      busy={busy}
    >
      {moduleFilter && !embedded && (
        <p className="zalava-surface-subtitle">
          <a className="zalava-surface-clear-filter" href="/zalava/accounts/permissions/surface">
            Show all modules
          </a>
        </p>
      )}
      <SurfaceBanner kind="status" message={statusMessage} />
      <SurfaceBanner kind="error" message={submitError} onRetry={onRefresh} />

      <div className="zalava-surface-group">
        <GroupHeading>Module tools ({visibleTools.length})</GroupHeading>
        {!moduleFilter && moduleIds.length > 1 && (
          <div className="zalava-surface-filter-bar" role="group" aria-label="Filter tools by module">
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
          <p className="zalava-surface-empty">No configurable module tools available.</p>
        ) : (
          <ul className="zalava-surface-list">
            {visibleTools.map((tool) => {
              const key = `${tool.moduleId}:${tool.providerId}:${tool.toolName}`;
              const rowBusy = submitting && pendingKey === `tool:${key}`;
              const policyHintId = `tool-policy-${key.replace(/[^a-zA-Z0-9_-]/g, "-")}`;
              return (
                <li className="zalava-surface-row" key={key} data-permission-tool-row={key}>
                  <div className="zalava-surface-row-main">
                    <div className="zalava-surface-row-heading">
                      <strong>{tool.toolName}</strong>
                      <span className="zalava-surface-badge">
                        {tool.membersAllowed ? "Members allowed" : "Admins only"}
                      </span>
                      {!tool.eligible && (
                        <span className="zalava-surface-badge zalava-surface-badge--muted" id={policyHintId}>
                          Restricted by host policy
                        </span>
                      )}
                    </div>
                    <p className="zalava-surface-subtitle">
                      <code>{tool.providerId}</code>
                      {!moduleFilter ? ` (${tool.moduleId})` : ""}
                      {tool.description ? ` — ${tool.description}` : ""}
                    </p>
                  </div>
                  <div className="zalava-surface-row-actions">
                    <button
                      className={tool.membersAllowed ? "zalava-button zalava-button--secondary" : "zalava-button"}
                      type="button"
                      disabled={!tool.eligible}
                      aria-disabled={busy || !tool.eligible}
                      aria-describedby={!tool.eligible ? policyHintId : undefined}
                      aria-label={
                        tool.membersAllowed
                          ? `Set admin only for ${tool.toolName}`
                          : `Allow members for ${tool.toolName}`
                      }
                      onClick={() => updateTool(tool, !tool.membersAllowed)}
                    >
                      {rowBusy ? "Updating…" : tool.membersAllowed ? "Set admin only" : "Allow members"}
                    </button>
                  </div>
                </li>
              );
            })}
          </ul>
        )}
      </div>

      <div className="zalava-surface-group">
        <GroupHeading>Module pages ({pages.length})</GroupHeading>
        {pages.length === 0 ? (
          <p className="zalava-surface-empty">No configurable module pages available.</p>
        ) : (
          <ul className="zalava-surface-list">
            {pages.map((page) => {
              const key = `${page.moduleId}:${page.pageId}`;
              const rowBusy = submitting && pendingKey === `page:${key}`;
              const pageLabel = page.title || page.pageId;
              return (
                <li className="zalava-surface-row" key={key} data-permission-page-row={key}>
                  <div className="zalava-surface-row-main">
                    <div className="zalava-surface-row-heading">
                      <strong>{pageLabel}</strong>
                      <span className="zalava-surface-badge">
                        {page.membersAllowed ? "Members allowed" : "Admins only"}
                      </span>
                    </div>
                    <p className="zalava-surface-subtitle">
                      <code>
                        {page.moduleId}/{page.pageId}
                      </code>
                    </p>
                  </div>
                  <div className="zalava-surface-row-actions">
                    <button
                      className={page.membersAllowed ? "zalava-button zalava-button--secondary" : "zalava-button"}
                      type="button"
                      aria-disabled={busy}
                      aria-label={
                        page.membersAllowed
                          ? `Set admin only for ${pageLabel}`
                          : `Allow members for ${pageLabel}`
                      }
                      onClick={() => updatePage(page, !page.membersAllowed)}
                    >
                      {rowBusy ? "Updating…" : page.membersAllowed ? "Set admin only" : "Allow members"}
                    </button>
                  </div>
                </li>
              );
            })}
          </ul>
        )}
      </div>

      <SurfaceActionBar embedded={embedded} fallbackUrl={fallbackUrl} fallbackLabel="Open classic permissions page">
        <button
          className="zalava-button zalava-button--secondary"
          type="button"
          aria-disabled={busy}
          onClick={() => {
            if (!busy) onRefresh();
          }}
        >
          {refreshing ? "Refreshing…" : "Refresh"}
        </button>
      </SurfaceActionBar>
    </SurfaceCard>
  );
}
