import React, { useState } from "react";

/**
 * Shared trusted surface card primitive used across all Zalava A2UI 1.0 composites in both direct
 * JTE administration pages and inline Chat. Supports optional expanded layout when embedded.
 */
export function SurfaceCard({
  ariaLabel,
  surfaceId,
  surfaceKind,
  moduleId = "",
  title,
  subtitle,
  badge,
  embedded = false,
  inPage = false,
  expandable = false,
  busy = false,
  children,
}) {
  const [expanded, setExpanded] = useState(false);
  const HeadingTag = embedded || inPage ? "h2" : "h1";
  const badgeText = String(badge ?? "").replaceAll("_", " ").trim();

  return (
    <section
      className={`zalava-surface-card${inPage ? " zalava-surface-card--in-page" : ""}${expanded ? " zalava-surface-card--expanded" : ""}`}
      aria-label={ariaLabel}
      aria-busy={busy}
      data-trusted-surface="true"
      data-surface-id={surfaceId}
      data-surface-kind={surfaceKind}
      data-module-id={moduleId}
    >
      <header className="zalava-surface-header">
        <div>
          {!inPage && <span className="zalava-surface-provenance">Zalava trusted surface · A2UI 1.0</span>}
          <HeadingTag className="zalava-surface-title">{title}</HeadingTag>
          {subtitle && <p className="zalava-surface-subtitle">{subtitle}</p>}
        </div>
        <div className="zalava-surface-header-controls">
          {badgeText && <span className="zalava-surface-badge">{badgeText}</span>}
          {embedded && expandable && (
            <button
              className="zalava-button zalava-button--secondary zalava-surface-expand"
              type="button"
              aria-expanded={expanded}
              onClick={() => setExpanded((current) => !current)}
            >
              {expanded ? "Compact view" : "Expand"}
            </button>
          )}
        </div>
      </header>
      {children}
    </section>
  );
}

export function SurfaceBanner({ kind = "status", message, onRetry, retryLabel = "Refresh surface" }) {
  if (kind === "error") {
    return (
      <div className={message ? "zalava-surface-error zalava-surface-error--inline" : "zalava-surface-live-empty"} role="alert">
        {message && (
          <>
            <span>{message}</span>
            {onRetry && (
              <button className="zalava-button zalava-button--secondary zalava-surface-retry" type="button" onClick={onRetry}>
                {retryLabel}
              </button>
            )}
          </>
        )}
      </div>
    );
  }
  return (
    <p className={message ? "zalava-surface-status" : "zalava-surface-live-empty"} role="status" aria-live="polite">
      {message || ""}
    </p>
  );
}

export function SurfaceActionBar({
  embedded = false,
  inPage = false,
  fallbackUrl,
  fallbackLabel = "Open management page",
  children,
}) {
  return (
    <div className="zalava-surface-actions">
      {children}
      {embedded && !inPage && fallbackUrl && (
        <a className="zalava-surface-fallback" href={fallbackUrl}>
          {fallbackLabel}
        </a>
      )}
    </div>
  );
}
