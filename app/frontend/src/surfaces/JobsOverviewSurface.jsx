import React from "react";
import { SurfaceActionBar, SurfaceBanner, SurfaceCard } from "./primitives.jsx";

/**
 * Shared A2UI 1.0 actor-scoped jobs overview composite rendered identically in /jobs/surface and
 * inline in Chat. Works for both ADMIN and MEMBER actors, showing only the caller's own jobs.
 */
export function JobsOverviewSurface({
  surfaceId,
  totalCount = 0,
  fallbackUrl,
  jobs = [],
  embedded = false,
  refreshing = false,
  submitError = "",
  onRefresh,
}) {
  const subtitle =
    jobs.length < totalCount
      ? `Showing ${jobs.length} of ${totalCount} background jobs for your account`
      : `${totalCount} background job${totalCount === 1 ? "" : "s"} for your account`;

  return (
    <SurfaceCard
      ariaLabel="Background jobs"
      surfaceId={surfaceId}
      surfaceKind="jobs-overview"
      title="Background jobs"
      subtitle={subtitle}
      embedded={embedded}
      busy={refreshing}
    >
      <SurfaceBanner kind="error" message={submitError} onRetry={onRefresh} />

      {jobs.length === 0 ? (
        <p className="zalava-surface-empty">No background jobs recorded for your account yet.</p>
      ) : (
        <ul className="zalava-surface-list">
          {jobs.map((job) => {
            const label = job.name || job.taskId;
            return (
              <li className="zalava-surface-row" key={job.taskId} data-job-row={job.taskId}>
                <div className="zalava-surface-row-main">
                  <div className="zalava-surface-row-heading">
                    <strong>{label}</strong>
                    <span className="zalava-surface-badge">{String(job.status ?? "").replaceAll("_", " ")}</span>
                  </div>
                  <p className="zalava-surface-subtitle">
                    {job.createdAt}
                    {job.description ? ` — ${job.description}` : ""}
                  </p>
                </div>
                <div className="zalava-surface-row-actions">
                  <a
                    className="zalava-button zalava-button--secondary"
                    href={job.detailUrl}
                    aria-label={`Open job details for ${label}`}
                  >
                    Details
                  </a>
                </div>
              </li>
            );
          })}
        </ul>
      )}

      <SurfaceActionBar embedded={embedded} fallbackUrl={fallbackUrl} fallbackLabel="Open classic jobs page">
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
