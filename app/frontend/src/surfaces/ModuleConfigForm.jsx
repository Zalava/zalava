import React, { useEffect, useState } from "react";

function groupFieldsBySection(fields) {
  const groups = new Map();
  for (const field of fields ?? []) {
    const key = field.sectionPath || "";
    if (!groups.has(key)) {
      groups.set(key, {
        key,
        title: field.sectionTitle || "",
        description: field.sectionDescription || "",
        fields: [],
      });
    }
    groups.get(key).fields.push(field);
  }
  return Array.from(groups.values());
}

/**
 * Shared native React module configuration form rendered via Zalava's A2UI 1.0 catalog across
 * /modules/{id}, /modules/{id}/configure-surface, and inline Chat. Never invokes a model; submits
 * directly through host-authenticated CSRF endpoints.
 */
export function ModuleConfigForm({
  moduleId,
  displayName,
  version,
  configurationStatus,
  surfaceId,
  actionId,
  actionToken,
  candidatePresent = false,
  discardActionId = "",
  discardActionToken = "",
  statusMessage,
  fallbackUrl,
  fields,
  embedded = false,
  inPage = false,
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
  const [pendingAction, setPendingAction] = useState("save");

  useEffect(() => {
    setValues(Object.fromEntries((fields ?? []).map((field) => [field.path, field.value ?? ""])));
    setReplacementSecrets({});
  }, [resetVersion]);

  const busy = submitting || refreshing;
  const HeadingTag = embedded || inPage ? "h2" : "h1";
  const statusBadge = String(configurationStatus ?? "").replaceAll("_", " ").trim();
  const sections = groupFieldsBySection(fields);
  const hasNamedSections = sections.some((section) => Boolean(section.title));
  const canDiscard = Boolean(candidatePresent && discardActionId && discardActionToken);

  const handleSubmit = (event) => {
    event.preventDefault();
    if (busy) return;
    setPendingAction("save");
    onSubmit({
      surfaceId,
      moduleId,
      actionId,
      actionToken,
      values,
      replacementSecrets,
    });
  };

  const handleDiscard = () => {
    if (busy || !canDiscard) return;
    setPendingAction("discard");
    onSubmit({
      surfaceId,
      moduleId,
      actionId: discardActionId,
      actionToken: discardActionToken,
      values: {},
      replacementSecrets: {},
    });
  };

  const renderField = (field) => {
    const inputId = `surface-${surfaceId}-${field.path}`;
    const helpId = `${inputId}-help`;
    const examples = Array.isArray(field.examples) ? field.examples : [];
    const observations = field.exampleObservations ?? {};
    const hasExamples = field.type === "string" && examples.length > 0;
    const examplesId = `examples-${inputId}`;
    const examplesHelpId = `examples-help-${inputId}`;
    const errorText = fieldErrors[field.path] || field.error || "";
    const errorId = `${inputId}-error`;
    const describedBy =
      [
        field.description ? helpId : "",
        hasExamples ? examplesHelpId : "",
        errorText ? errorId : "",
      ]
        .filter(Boolean)
        .join(" ") || undefined;
    const fieldName = field.name || `configuration.${field.path}`;
    const secretName = field.replacementSecretName || `replacement-secret.${field.path}`;
    const isBool = field.type === "boolean";
    const isJson = field.type === "json";

    return (
      <div className="zalava-surface-field" key={field.path}>
        <label htmlFor={inputId}>
          <span>{field.label || field.path}</span>
          <span className="zalava-surface-required">
            {field.required ? " (required)" : " (optional)"}
          </span>
        </label>
        {field.description && (
          <p id={helpId} className="zalava-surface-help">
            {field.description}
          </p>
        )}
        {isBool ? (
          <select
            id={inputId}
            name={fieldName}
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
        ) : isJson ? (
          <textarea
            id={inputId}
            name={fieldName}
            className="zalava-field zalava-field--mono"
            rows={5}
            value={values[field.path] ?? ""}
            disabled={busy}
            required={field.required}
            aria-invalid={errorText ? "true" : undefined}
            aria-describedby={describedBy}
            onChange={(event) =>
              setValues((current) => ({ ...current, [field.path]: event.target.value }))
            }
          />
        ) : (
          <>
            <input
              id={inputId}
              name={fieldName}
              className="zalava-field"
              type={field.type === "integer" || field.type === "number" ? "number" : "text"}
              step={field.type === "number" ? "any" : undefined}
              inputMode={field.type === "integer" || field.type === "number" ? "decimal" : undefined}
              value={values[field.path] ?? ""}
              disabled={busy}
              required={field.required}
              list={hasExamples ? examplesId : undefined}
              aria-invalid={errorText ? "true" : undefined}
              aria-describedby={describedBy}
              onChange={(event) =>
                setValues((current) => ({ ...current, [field.path]: event.target.value }))
              }
            />
            {hasExamples && (
              <>
                <datalist id={examplesId}>
                  {examples.map((example) => (
                    <option key={example} value={example} />
                  ))}
                </datalist>
                <p id={examplesHelpId} className="zalava-surface-help">
                  Example:{" "}
                  {examples.map((example, index) => (
                    <React.Fragment key={example}>
                      {index > 0 ? " " : null}
                      <code>{example}</code>{" "}
                      <span>— {observations[example] || "Not checked."}</span>
                    </React.Fragment>
                  ))}
                </p>
              </>
            )}
          </>
        )}
        {field.secretReference && (
          <div className="zalava-surface-secret">
            <label htmlFor={`${inputId}-secret`}>
              Replace stored secret{" "}
              <span className="zalava-surface-secret-state">
                ({field.secretConfigured ? "stored secret preserved if blank" : "not yet stored"})
              </span>
            </label>
            <input
              id={`${inputId}-secret`}
              name={secretName}
              data-secret-replacement={field.path}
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
  };

  return (
    <section
      className={`zalava-surface-card${inPage ? " zalava-surface-card--in-page" : ""}`}
      aria-label={`Configure ${displayName || moduleId}`}
      aria-busy={busy}
      data-trusted-surface="true"
      data-surface-id={surfaceId}
      data-surface-kind="module-configuration"
      data-module-id={moduleId}
    >
      {!inPage && (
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
      )}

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
            {embedded && !inPage && fallbackUrl && (
              <a className="zalava-surface-fallback" href={fallbackUrl}>
                Open module page
              </a>
            )}
          </div>
        </>
      ) : (
        <form className="zalava-surface-form" onSubmit={handleSubmit} noValidate>
          {hasNamedSections
            ? sections.map((section) => (
                <fieldset className="zalava-surface-fieldset" key={section.key || "other"}>
                  <legend>{section.title || "Other settings"}</legend>
                  {section.description && <p className="zalava-surface-help">{section.description}</p>}
                  {section.fields.map(renderField)}
                </fieldset>
              ))
            : fields.map(renderField)}
          <div className="zalava-surface-actions">
            <button className="zalava-button" type="submit" disabled={busy}>
              {submitting && pendingAction === "save" ? "Saving…" : "Save configuration"}
            </button>
            {canDiscard && (
              <button
                className="zalava-button zalava-button--secondary"
                type="button"
                disabled={busy}
                onClick={handleDiscard}
              >
                {submitting && pendingAction === "discard"
                  ? "Discarding…"
                  : "Discard pending changes"}
              </button>
            )}
            <button
              className="zalava-button zalava-button--secondary"
              type="button"
              disabled={busy}
              onClick={onRefresh}
            >
              {refreshing ? "Refreshing…" : "Refresh"}
            </button>
            {embedded && !inPage && fallbackUrl && (
              <a className="zalava-surface-fallback" href={fallbackUrl}>
                Open module page
              </a>
            )}
          </div>
        </form>
      )}
    </section>
  );
}
