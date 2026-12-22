import React, { useEffect, useRef, useState } from "react";
import { SurfaceActionBar, SurfaceBanner, SurfaceCard } from "./primitives.jsx";

function itemActionKey(section, item) {
  const fieldNames = new Set(item.actionFields?.map((field) => field.name));
  const target = Object.entries(item.actionValues || {}).filter(([name]) => !fieldNames.has(name));
  return JSON.stringify([section.heading, item.id, item.actionId, target.sort()]);
}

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
  fieldErrors = {},
  formDrafts = {},
  submittedFormKey,
  onFormFieldChange,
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

  const triggerItemAction = (item, key, fields) => {
    if (busy || !item.actionId) return;
    setPendingKey(key);
    onSubmit({
      surfaceId,
      moduleId,
      actionId,
      actionToken,
      values: {
        ...(item.actionValues || {}),
        ...fields,
        _moduleId: moduleId,
        _declaredSurfaceId: declaredSurfaceId,
        _declaredActionId: item.actionId,
      },
      replacementSecrets: {},
    }, fields ? key : "");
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
                  const key = itemActionKey(section, item);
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
                      {item.actionFields?.length > 0 ? (
                        <form
                          className="zalava-surface-field zalava-surface-row-main"
                          aria-label={`${item.actionLabel} · ${section.heading} · ${item.title}`}
                          onSubmit={(event) => {
                            event.preventDefault();
                            if (busy) return;
                            if (needsConfirm && !confirming) {
                              setConfirmKey(key);
                              return;
                            }
                            triggerItemAction(item, key, Object.fromEntries(new FormData(event.currentTarget)));
                          }}
                        >
                          {item.actionFields.map((field) => {
                            const error = submittedFormKey === key ? fieldErrors[field.name] : "";
                            const errorId = `${surfaceId}-${idx}-${item.id}-${field.name}-error`;
                            return (
                              <div className="zalava-surface-field" key={field.name}>
                                <label className="zalava-surface-field">
                                  <span>{field.label}{field.required && (
                                    <span className="zalava-surface-required"> (required)</span>
                                  )}</span>
                                  <input
                                    className="zalava-field"
                                    name={field.name}
                                    value={formDrafts[key]?.[field.name] ?? item.actionValues?.[field.name] ?? ""}
                                    onChange={(event) => onFormFieldChange(key, field.name, event.target.value)}
                                    required={field.required}
                                    aria-invalid={Boolean(error)}
                                    aria-describedby={error ? errorId : undefined}
                                    disabled={busy}
                                  />
                                </label>
                                {error && <p id={errorId} className="zalava-surface-field-error">{error}</p>}
                              </div>
                            );
                          })}
                          <div className="zalava-surface-row-actions">
                            <button
                              className={item.destructive ? "zalava-button zalava-button--danger" : "zalava-button"}
                              type="submit"
                              disabled={busy}
                            >
                              {itemBusy ? "Working…" : confirming ? `Confirm ${item.actionLabel}` : item.actionLabel}
                            </button>
                            {confirming && (
                              <button type="button" className="zalava-button zalava-button--secondary"
                                disabled={busy} onClick={() => cancelConfirm(key)}>
                                Cancel
                              </button>
                            )}
                          </div>
                        </form>
                      ) : item.actionId && (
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
                                onClick={() => triggerItemAction(item, key)}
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
                                  triggerItemAction(item, key);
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

      <SurfaceActionBar embedded={embedded} fallbackUrl={fallbackUrl}
        fallbackLabel={fallbackUrl?.startsWith("/apps/") ? "Open in Apps" : "Open module page"}>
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
