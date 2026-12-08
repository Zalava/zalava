import React, { useState } from "react";
import { SurfaceActionBar, SurfaceBanner, SurfaceCard } from "./primitives.jsx";

/**
 * Shared A2UI 1.0 module list & lifecycle composite rendered identically in /modules/surface and
 * inline in Chat. Actions submit directly to POST /api/surfaces/actions with zero LLM calls.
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
      title="Modules & lifecycle"
      subtitle={`${modules.length} installed module${modules.length === 1 ? "" : "s"}`}
      embedded={embedded}
      busy={busy}
    >
      <SurfaceBanner kind="status" message={statusMessage} />
      <SurfaceBanner kind="error" message={submitError} onRetry={onRefresh} />

      {modules.length === 0 ? (
        <p className="zalava-surface-empty">No modules are currently loaded.</p>
      ) : (
        <ul className="zalava-surface-list">
          {modules.map((mod) => {
            const label = mod.displayName || mod.moduleId;
            const stateUpper = String(mod.runtimeState ?? "").toUpperCase();
            const isRunning = stateUpper === "RUNNING" || stateUpper === "ACTIVE" || stateUpper === "STARTED";
            const isStopped = stateUpper === "STOPPED" || stateUpper === "DISABLED";
            const confirmingDisable = confirmDisableId === mod.moduleId;
            return (
              <li className="zalava-surface-row" key={mod.moduleId} data-surface-module={mod.moduleId}>
                <div className="zalava-surface-row-main">
                  <div className="zalava-surface-row-heading">
                    <strong>{label}</strong>
                    <span className="zalava-surface-badge" title="Runtime state">
                      {String(mod.runtimeState ?? "").replaceAll("_", " ")}
                    </span>
                    <span className="zalava-surface-badge zalava-surface-badge--muted" title="Configuration status">
                      Config: {String(mod.configurationStatus ?? "").replaceAll("_", " ")}
                    </span>
                  </div>
                  <p className="zalava-surface-subtitle">
                    <code>{mod.moduleId}</code> · v{mod.version}
                    {mod.description ? ` — ${mod.description}` : ""}
                  </p>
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
                  {lifecycleSupported && (
                    <>
                      <button
                        className="zalava-button zalava-button--secondary"
                        type="button"
                        disabled={isRunning}
                        aria-disabled={busy || isRunning}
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

      <SurfaceActionBar embedded={embedded} fallbackUrl={fallbackUrl} fallbackLabel="Open classic modules page">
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
