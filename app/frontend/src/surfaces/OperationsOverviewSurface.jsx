import React from "react";
import { SurfaceActionBar, SurfaceBanner, SurfaceCard } from "./primitives.jsx";

/**
 * Shared A2UI 1.0 operational overview composite summarizing active runtime modules, providers, and
 * documented native full-page management screens.
 */
export function OperationsOverviewSurface({
  surfaceId,
  moduleCount = 0,
  activeModuleCount = 0,
  providerCount = 0,
  fallbackUrl,
  providers = [],
  nativeScreens = [],
  embedded = false,
  refreshing = false,
  submitError = "",
  onRefresh,
}) {
  const GroupHeading = embedded ? "h3" : "h2";

  return (
    <SurfaceCard
      ariaLabel="Runtime operations and diagnostics"
      surfaceId={surfaceId}
      surfaceKind="operations-overview"
      title="Runtime operations & diagnostics"
      subtitle={`${activeModuleCount}/${moduleCount} active modules · ${providerCount} loaded provider${providerCount === 1 ? "" : "s"}`}
      embedded={embedded}
      busy={refreshing}
    >
      <SurfaceBanner kind="error" message={submitError} onRetry={onRefresh} />

      <div className="zalava-surface-group">
        <GroupHeading>Loaded providers ({providers.length})</GroupHeading>
        {providers.length === 0 ? (
          <p className="zalava-surface-empty">No module providers are currently loaded.</p>
        ) : (
          <ul className="zalava-surface-list">
            {providers.map((provider) => (
              <li
                className="zalava-surface-row"
                key={`${provider.moduleId}:${provider.providerId}`}
                data-provider-row={provider.providerId}
              >
                <div className="zalava-surface-row-main">
                  <div className="zalava-surface-row-heading">
                    <strong>{provider.displayName || provider.providerId}</strong>
                    <span className="zalava-surface-badge">{provider.providerType}</span>
                    <span className="zalava-surface-badge zalava-surface-badge--muted">
                      {provider.toolCount} tool{provider.toolCount === 1 ? "" : "s"}
                    </span>
                  </div>
                  <p className="zalava-surface-subtitle">
                    <code>{provider.providerId}</code> · module <code>{provider.moduleId}</code>
                  </p>
                </div>
              </li>
            ))}
          </ul>
        )}
      </div>

      {nativeScreens.length > 0 && (
        <div className="zalava-surface-group">
          <GroupHeading>Native management screens</GroupHeading>
          <ul className="zalava-surface-list">
            {nativeScreens.map((screen) => (
              <li className="zalava-surface-row" key={screen.href}>
                <div className="zalava-surface-row-main">
                  <div className="zalava-surface-row-heading">
                    <strong>{screen.label}</strong>
                  </div>
                  <p className="zalava-surface-subtitle">{screen.reason}</p>
                </div>
                <div className="zalava-surface-row-actions">
                  <a
                    className="zalava-button zalava-button--secondary"
                    href={screen.href}
                    aria-label={`Open ${screen.label}`}
                  >
                    Open
                  </a>
                </div>
              </li>
            ))}
          </ul>
        </div>
      )}

      <SurfaceActionBar embedded={embedded} fallbackUrl={fallbackUrl} fallbackLabel="Open classic monitoring page">
        <button
          className="zalava-button zalava-button--secondary"
          type="button"
          aria-disabled={refreshing}
          onClick={() => {
            if (!refreshing) onRefresh();
          }}
        >
          {refreshing ? "Refreshing…" : "Refresh"}
        </button>
      </SurfaceActionBar>
    </SurfaceCard>
  );
}
