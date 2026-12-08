import React, { useEffect, useRef, useState } from "react";
import { SurfaceActionBar, SurfaceBanner, SurfaceCard } from "./primitives.jsx";

/**
 * Host-owned A2UI 1.0 composite rendering opt-in declarative surfaces contributed by modules
 * through ZalavaSurfaceExtension. Renders strictly host-validated typed sections and actions—never
 * arbitrary module HTML, CSS, or scripts.
 */
export function ModuleDeclarativeSurface({
  surfaceId,
  moduleId,
  moduleName,
  declaredSurfaceId,
  apiVersion,
  title,
  description,
  summary = "",
  statusMessage = "",
  actionId,
  actionToken,
  fallbackUrl,
  sections = [],
  embedded = false,
  submitting = false,
  refreshing = false,
  submitError = "",
  onSubmit,
  onRefresh,
}) {
  const [confirmKey, setConfirmKey] = useState("");
  const [pendingKey, setPendingKey] = useState("");
  const buttonRefs = useRef(new Map());
  const busy = submitting || refreshing;
  const GroupHeading = embedded ? "h3" : "h2";

  useEffect(() => {
    if (!submitting && pendingKey) {
      setConfirmKey("");
      setPendingKey("");
    }
  }, [submitting, pendingKey]);

  const subtitle =
    summary && description && summary !== description
      ? `${description} · ${summary}`
      : summary || description;

  const triggerItemAction = (item) => {
    if (busy || !item.actionId) return;
    const key = `${item.id}:${item.actionId}`;
    setPendingKey(key);
    onSubmit({
      surfaceId,
      moduleId,
      actionId,
      actionToken,
      values: {
        ...(item.actionValues || {}),
        _moduleId: moduleId,
        _declaredSurfaceId: declaredSurfaceId,
        _declaredActionId: item.actionId,
      },
      replacementSecrets: {},
    });
  };

  const cancelConfirm = (key) => {
    if (busy) return;
    setConfirmKey("");
    requestAnimationFrame(() => {
      buttonRefs.current.get(key)?.focus();
    });
  };

  return (
    <SurfaceCard
      ariaLabel={title}
      surfaceId={surfaceId}
      surfaceKind="module-declarative"
      moduleId={moduleId}
      title={title}
      subtitle={subtitle}
      badge={`${moduleName || moduleId} · API v${apiVersion}`}
      embedded={embedded}
      busy={busy}
    >
      <SurfaceBanner kind="status" message={statusMessage} />
      <SurfaceBanner kind="error" message={submitError} onRetry={onRefresh} />

      {sections.length === 0 ? (
        <p className="zalava-surface-empty">This module surface currently has no items.</p>
      ) : (
        sections.map((section, idx) => (
          <div className="zalava-surface-group" key={`${section.heading}-${idx}`}>
            <GroupHeading>{section.heading}</GroupHeading>
            {section.kind === "notice" ? (
              <p className="zalava-surface-notice">{section.noticeText}</p>
            ) : section.items.length === 0 ? (
              <p className="zalava-surface-empty">No items in this section.</p>
            ) : section.kind === "key-value" ? (
              <dl className="zalava-surface-kv">
                {section.items.map((item) => (
                  <div className="zalava-surface-kv-row" key={item.id}>
                    <dt>{item.title}</dt>
                    <dd>{item.subtitle || item.badge || "—"}</dd>
                  </div>
                ))}
              </dl>
            ) : (
              <ul className="zalava-surface-list">
                {section.items.map((item) => {
                  const key = `${item.id}:${item.actionId}`;
                  const itemBusy = submitting && pendingKey === key;
                  const needsConfirm = Boolean(item.destructive || item.confirmationRequired);
                  const confirming = confirmKey === key;
                  return (
                    <li
                      className="zalava-surface-row"
                      key={item.id}
                      data-module-surface-item={item.id}
                    >
                      <div className="zalava-surface-row-main">
                        <div className="zalava-surface-row-heading">
                          <strong>{item.title}</strong>
                          {item.badge && <span className="zalava-surface-badge">{item.badge}</span>}
                        </div>
                        {item.subtitle && <p className="zalava-surface-subtitle">{item.subtitle}</p>}
                      </div>
                      {item.actionId && (
                        <div className="zalava-surface-row-actions">
                          {confirming ? (
                            <>
                              <button
                                key="confirm"
                                className={
                                  item.destructive
                                    ? "zalava-button zalava-button--danger"
                                    : "zalava-button"
                                }
                                type="button"
                                aria-disabled={busy}
                                aria-label={`Confirm ${item.actionLabel || item.actionId} for ${item.title}`}
                                onClick={() => triggerItemAction(item)}
                              >
                                {itemBusy ? "Working…" : `Confirm ${item.actionLabel || item.actionId}`}
                              </button>
                              <button
                                key="cancel"
                                className="zalava-button zalava-button--secondary"
                                type="button"
                                autoFocus
                                aria-disabled={busy}
                                aria-label={`Cancel ${item.actionLabel || item.actionId} for ${item.title}`}
                                onClick={() => cancelConfirm(key)}
                              >
                                Cancel
                              </button>
                            </>
                          ) : (
                            <button
                              key="invoke"
                              ref={(el) => {
                                if (el) buttonRefs.current.set(key, el);
                                else buttonRefs.current.delete(key);
                              }}
                              className={
                                item.destructive
                                  ? "zalava-button zalava-button--danger"
                                  : "zalava-button zalava-button--secondary"
                              }
                              type="button"
                              aria-disabled={busy}
                              aria-label={`${item.actionLabel || item.actionId} for ${item.title}`}
                              onClick={() => {
                                if (busy) return;
                                if (needsConfirm) {
                                  setConfirmKey(key);
                                } else {
                                  triggerItemAction(item);
                                }
                              }}
                            >
                              {itemBusy ? "Working…" : item.actionLabel || item.actionId}
                            </button>
                          )}
                        </div>
                      )}
                    </li>
                  );
                })}
              </ul>
            )}
          </div>
        ))
      )}

      <SurfaceActionBar embedded={embedded} fallbackUrl={fallbackUrl} fallbackLabel="Open module page">
        <button
          className="zalava-button zalava-button--secondary"
          type="button"
          aria-disabled={busy}
          onClick={() => {
            if (!busy) {
              setConfirmKey("");
              onRefresh();
            }
          }}
        >
          {refreshing ? "Refreshing…" : "Refresh"}
        </button>
      </SurfaceActionBar>
    </SurfaceCard>
  );
}
