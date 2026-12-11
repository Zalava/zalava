import React, { useState } from "react";
import { SurfaceActionBar, SurfaceBanner, SurfaceCard } from "./primitives.jsx";

/**
 * Shared A2UI 1.0 module list & lifecycle composite rendered identically in /modules,
 * /modules/surface, and inline in Chat. Actions submit directly to POST /api/surfaces/actions with
 * zero LLM calls.
 */
export function ModuleListSurface({
  surfaceId,
  actionId,
  actionToken,
  lifecycleSupported,
  statusMessage,
  fallbackUrl,
  modules = [],
  embedded = false,
  inPage = false,
  submitting = false,
  refreshing = false,
  submitError = "",
  onSubmit,
  onRefresh,
}) {
  const [confirmDisableId, setConfirmDisableId] = useState("");
  const [pendingKey, setPendingKey] = useState("");
  const busy = submitting || refreshing;

  const triggerLifecycle = (moduleId, command) => {
    if (busy) return;
    setConfirmDisableId("");
    setPendingKey(`${moduleId}:${command}`);
    onSubmit({
      surfaceId,
      moduleId: "modules",
      actionId,
      actionToken,
      values: { moduleId, command },
      replacementSecrets: {},
    });
  };

  return (
    <SurfaceCard
      ariaLabel="Installed modules"
      surfaceId={surfaceId}
      surfaceKind="module-list"
      title={inPage ? "Installed modules" : "Modules & lifecycle"}
      subtitle={`${modules.length} installed module${modules.length === 1 ? "" : "s"}`}
      embedded={embedded}
      inPage={inPage}
      busy={busy}
    >
      <SurfaceBanner kind="status" message={statusMessage} />
      <SurfaceBanner kind="error" message={submitError} onRetry={onRefresh} />

      {modules.length === 0 ? (
        <p className="zalava-surface-empty">No modules are installed or loaded.</p>
      ) : (
        <ul className="zalava-surface-list">
          {modules.map((mod) => {
            const label = mod.displayName || mod.moduleId;
            const stateUpper = String(mod.runtimeState ?? "").toUpperCase();
            const isNotLoaded = stateUpper === "INSTALLED_NOT_LOADED";
            const isRunning = stateUpper === "RUNNING" || stateUpper === "ACTIVE" || stateUpper === "STARTED";
            const setupRequired = stateUpper === "SETUP_REQUIRED";
            const isStopped = setupRequired || stateUpper === "STOPPED" || stateUpper === "DISABLED";
            const confirmingDisable = confirmDisableId === mod.moduleId;
            const canLifecycle = lifecycleSupported && mod.lifecycleControlsEnabled !== false;
            const stateLabel = isNotLoaded ? "Installed · not loaded" : stateUpper.replaceAll("_", " ");
            const showDescription =
              Boolean(mod.description) &&
              mod.description.trim().toLowerCase() !== label.trim().toLowerCase();
            const subtitleParts = [];
            if (mod.version) subtitleParts.push(`Version ${mod.version}`);
            if (showDescription) subtitleParts.push(mod.description);
            return (
              <li
                className="zalava-surface-row"
                key={mod.moduleId}
                data-surface-module={mod.moduleId}
                data-module={mod.moduleId}
                data-enabled-module={mod.installed ? mod.moduleId : undefined}
              >
                <div className="zalava-surface-row-main">
                  <div className="zalava-surface-row-heading item-heading">
                    <strong>
                      <a href={mod.classicUrl || `/modules/${mod.moduleId}`} data-module-detail-link={mod.moduleId}>
                        {label}
                      </a>
                    </strong>
                    <span className="zalava-surface-badge tag" title="Runtime state">
                      {stateLabel}
                    </span>
                    {mod.configurable && (
                      <span className="zalava-surface-badge zalava-surface-badge--muted" title="Configuration status">
                        Config: {String(mod.configurationStatus ?? "").replaceAll("_", " ")}
                      </span>
                    )}
                  </div>
                  {subtitleParts.length > 0 && (
                    <p className="zalava-surface-subtitle">{subtitleParts.join(" — ")}</p>
                  )}
                  {mod.permissionCount !== undefined && (
                    <details className="module-source-details">
                      <summary>Source and permissions</summary>
                      {mod.source && <p className="zalava-surface-subtitle">{mod.source}</p>}
                      <p className="zalava-surface-subtitle">
                        {mod.permissionCount} {mod.permissionCount === 1 ? "permission" : "permissions"}
                        {mod.providerCount !== undefined &&
                          ` · ${mod.providerCount} ${mod.providerCount === 1 ? "provider" : "providers"}`}
                      </p>
                    </details>
                  )}
                </div>
                <div className="zalava-surface-row-actions">
                  {mod.configurable && (
                    <a
                      className="zalava-button zalava-button--secondary"
                      href={mod.configureUrl}
                      aria-label={`Configure ${label}`}
                    >
                      Configure
                    </a>
                  )}
                  {canLifecycle && (
                    <>
                      <button
                        className="zalava-button zalava-button--secondary"
                        type="button"
                        disabled={isRunning || setupRequired}
                        aria-disabled={busy || isRunning || setupRequired}
                        aria-label={`Start ${label}`}
                        onClick={() => triggerLifecycle(mod.moduleId, "start")}
                      >
                        {submitting && pendingKey === `${mod.moduleId}:start` ? "Starting…" : "Start"}
                      </button>
                      <button
                        className="zalava-button zalava-button--secondary"
                        type="button"
                        disabled={isStopped}
                        aria-disabled={busy || isStopped}
                        aria-label={`Stop ${label}`}
                        onClick={() => triggerLifecycle(mod.moduleId, "stop")}
                      >
                        {submitting && pendingKey === `${mod.moduleId}:stop` ? "Stopping…" : "Stop"}
                      </button>
                      {confirmingDisable ? (
                        <>
                          <button
                            className="zalava-button zalava-button--danger"
                            type="button"
                            aria-disabled={busy}
                            aria-label={`Confirm disable ${label}`}
                            onClick={() => triggerLifecycle(mod.moduleId, "disable")}
                          >
                            {submitting && pendingKey === `${mod.moduleId}:disable` ? "Disabling…" : "Confirm disable"}
                          </button>
                          <button
                            className="zalava-button zalava-button--secondary"
                            type="button"
                            aria-disabled={busy}
                            onClick={() => setConfirmDisableId("")}
                          >
                            Cancel
                          </button>
                        </>
                      ) : (
                        <button
                          className="zalava-button zalava-button--danger"
                          type="button"
                          aria-disabled={busy}
                          aria-label={`Disable ${label}`}
                          onClick={() => {
                            if (!busy) setConfirmDisableId(mod.moduleId);
                          }}
                        >
                          Disable
                        </button>
                      )}
                    </>
                  )}
                </div>
              </li>
            );
          })}
        </ul>
      )}

      <SurfaceActionBar
        embedded={embedded}
        inPage={inPage}
        fallbackUrl={fallbackUrl}
        fallbackLabel="Open modules page"
      >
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
