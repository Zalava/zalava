import React, { useEffect, useState } from "react";

/**
 * Shared native React module configuration form rendered via Zalava's A2UI 1.0 catalog in both
 * Chat (inline) and the JTE direct configuration page. Never invokes a model; submits directly
 * through host-authenticated CSRF endpoints.
 */
export function ModuleConfigForm({
  moduleId,
  displayName,
  version,
  configurationStatus,
  surfaceId,
  actionId,
  actionToken,
  statusMessage,
  fallbackUrl,
  fields,
  embedded = false,
  submitting = false,
  refreshing = false,
  resetVersion = 0,
  submitError = "",
  fieldErrors = {},
  onSubmit,
  onRefresh,
}) {
  const [values, setValues] = useState(() =>
    Object.fromEntries((fields ?? []).map((field) => [field.path, field.value ?? ""])),
  );
  const [replacementSecrets, setReplacementSecrets] = useState({});

  useEffect(() => {
    setValues(Object.fromEntries((fields ?? []).map((field) => [field.path, field.value ?? ""])));
    setReplacementSecrets({});
  }, [resetVersion]);

  const busy = submitting || refreshing;
  const HeadingTag = embedded ? "h2" : "h1";
  const statusBadge = String(configurationStatus ?? "").replaceAll("_", " ").trim();

  const handleSubmit = (event) => {
    event.preventDefault();
    if (busy) return;
    onSubmit({
      surfaceId,
      moduleId,
      actionId,
      actionToken,
      values,
      replacementSecrets,
    });
  };

  return (
    <section
      className="zalava-surface-card"
      aria-label={`Configure ${displayName || moduleId}`}
      aria-busy={busy}
      data-trusted-surface="true"
      data-surface-id={surfaceId}
      data-module-id={moduleId}
    >
      <header className="zalava-surface-header">
        <div>
          <span className="zalava-surface-provenance">Zalava trusted surface · A2UI 1.0</span>
          <HeadingTag className="zalava-surface-title">{displayName || moduleId}</HeadingTag>
          <p className="zalava-surface-subtitle">
            Module <code>{moduleId}</code> · v{version}
          </p>
        </div>
        {statusBadge && <span className="zalava-surface-badge">{statusBadge}</span>}
      </header>

      {statusMessage && (
        <p className="zalava-surface-status" role="status">
          {statusMessage}
        </p>
      )}
      {submitError && (
        <p className="zalava-surface-error" role="alert">
          {submitError}
        </p>
      )}

      {!fields || fields.length === 0 ? (
        <>
          <p className="zalava-surface-empty">This module has no configurable fields.</p>
          <div className="zalava-surface-actions">
            <button
              className="zalava-button zalava-button--secondary"
              type="button"
              disabled={busy}
              onClick={onRefresh}
            >
              {refreshing ? "Refreshing…" : "Refresh"}
            </button>
            {embedded && fallbackUrl && (
              <a className="zalava-surface-fallback" href={fallbackUrl}>
                Open classic settings
              </a>
            )}
          </div>
        </>
      ) : (
        <form className="zalava-surface-form" onSubmit={handleSubmit} noValidate>
          {fields.map((field) => {
            const inputId = `surface-${surfaceId}-${field.path}`;
            const helpId = `${inputId}-help`;
            const errorText = fieldErrors[field.path] || field.error || "";
            const errorId = `${inputId}-error`;
            const describedBy =
              [field.description ? helpId : "", errorText ? errorId : ""].filter(Boolean).join(" ") || undefined;
            const isBool = field.type === "boolean";
            return (
              <div className="zalava-surface-field" key={field.path}>
                <label htmlFor={inputId}>
                  <span>{field.label || field.path}</span>
                  {field.required && <span className="zalava-surface-required"> (required)</span>}
                </label>
                {field.description && (
                  <p id={helpId} className="zalava-surface-help">
                    {field.description}
                  </p>
                )}
                {isBool ? (
                  <select
                    id={inputId}
                    className="zalava-field"
                    value={values[field.path] ?? "false"}
                    disabled={busy}
                    aria-invalid={errorText ? "true" : undefined}
                    aria-describedby={describedBy}
                    onChange={(event) =>
                      setValues((current) => ({ ...current, [field.path]: event.target.value }))
                    }
                  >
                    <option value="true">True</option>
                    <option value="false">False</option>
                  </select>
                ) : (
                  <input
                    id={inputId}
                    className="zalava-field"
                    type="text"
                    inputMode={field.type === "integer" || field.type === "number" ? "decimal" : undefined}
                    value={values[field.path] ?? ""}
                    disabled={busy}
                    required={field.required}
                    aria-invalid={errorText ? "true" : undefined}
                    aria-describedby={describedBy}
                    onChange={(event) =>
                      setValues((current) => ({ ...current, [field.path]: event.target.value }))
                    }
                  />
                )}
                {field.secretReference && (
                  <div className="zalava-surface-secret">
                    <label htmlFor={`${inputId}-secret`}>
                      Replacement secret value{" "}
                      <span className="zalava-surface-secret-state">
                        ({field.secretConfigured ? "stored secret preserved if blank" : "not yet stored"})
                      </span>
                    </label>
                    <input
                      id={`${inputId}-secret`}
                      className="zalava-field"
                      type="password"
                      autoComplete="new-password"
                      value={replacementSecrets[field.path] ?? ""}
                      disabled={busy}
                      placeholder={
                        field.secretConfigured ? "Leave blank to keep existing secret" : "Enter secret value"
                      }
                      onChange={(event) =>
                        setReplacementSecrets((current) => ({ ...current, [field.path]: event.target.value }))
                      }
                    />
                  </div>
                )}
                {errorText && (
                  <p id={errorId} className="zalava-surface-field-error">
                    {errorText}
                  </p>
                )}
              </div>
            );
          })}
          <div className="zalava-surface-actions">
            <button className="zalava-button" type="submit" disabled={busy}>
              {submitting ? "Saving…" : "Save configuration"}
            </button>
            <button
              className="zalava-button zalava-button--secondary"
              type="button"
              disabled={busy}
              onClick={onRefresh}
            >
              {refreshing ? "Refreshing…" : "Refresh"}
            </button>
            {embedded && fallbackUrl && (
              <a className="zalava-surface-fallback" href={fallbackUrl}>
                Open classic settings
              </a>
            )}
          </div>
        </form>
      )}
    </section>
  );
}
