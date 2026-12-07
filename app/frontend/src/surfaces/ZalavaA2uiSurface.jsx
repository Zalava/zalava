import React, { createContext, useCallback, useContext, useEffect, useMemo, useState } from "react";
import { A2uiSurface, createComponentImplementation } from "@a2ui/react";
import { buildZalavaSurfaceModel, ModuleConfigFormApi } from "./a2ui-catalog.js";
import { ModuleConfigForm } from "./ModuleConfigForm.jsx";

const SurfaceActionContext = createContext(null);

function A2uiModuleConfigFormAdapter({ props }) {
  const actions = useContext(SurfaceActionContext);
  return (
    <ModuleConfigForm
      moduleId={props.moduleId}
      displayName={props.displayName}
      version={props.version}
      configurationStatus={props.configurationStatus}
      surfaceId={props.surfaceId}
      actionId={props.actionId}
      actionToken={props.actionToken}
      statusMessage={actions?.statusMessage || props.statusMessage || ""}
      fallbackUrl={props.fallbackUrl}
      fields={props.fields}
      embedded={Boolean(actions?.embedded)}
      submitting={Boolean(actions?.submitting)}
      refreshing={Boolean(actions?.refreshing)}
      resetVersion={actions?.resetVersion ?? 0}
      submitError={actions?.submitError || ""}
      fieldErrors={actions?.fieldErrors || {}}
      onSubmit={actions?.onSubmit}
      onRefresh={actions?.onRefresh}
    />
  );
}

const ZalavaModuleConfigFormImpl = createComponentImplementation(
  ModuleConfigFormApi,
  A2uiModuleConfigFormAdapter,
);

function csrfToken() {
  const raw = document.cookie
    .split("; ")
    .find((entry) => entry.startsWith("XSRF-TOKEN="))
    ?.slice("XSRF-TOKEN=".length);
  return raw ? decodeURIComponent(raw) : "";
}

/**
 * Host-owned A2UI 1.0 surface container. Fetches deterministic server-authored A2UI messages,
 * renders them through the official @a2ui/react A2uiSurface renderer, and submits actions directly
 * over CSRF-protected HTTP with zero LLM invocation.
 */
export function ZalavaA2uiSurface({ moduleId, embedded = false }) {
  const [surface, setSurface] = useState(null);
  const [loading, setLoading] = useState(true);
  const [loadError, setLoadError] = useState("");
  const [submitting, setSubmitting] = useState(false);
  const [submitError, setSubmitError] = useState("");
  const [statusMessage, setStatusMessage] = useState("");
  const [fieldErrors, setFieldErrors] = useState({});
  const [resetVersion, setResetVersion] = useState(0);

  const loadSurface = useCallback(async () => {
    setLoading(true);
    setLoadError("");
    setSubmitError("");
    setStatusMessage("");
    setFieldErrors({});
    try {
      const response = await fetch(`/api/surfaces/modules/${encodeURIComponent(moduleId)}/configuration`, {
        headers: { Accept: "application/json" },
      });
      if (!response.ok) {
        const message =
          response.status === 403
            ? "Administrator permission is required to configure this module."
            : response.status === 404
              ? "Module configuration surface was not found."
              : "Module configuration surface could not be loaded.";
        throw new Error(message);
      }
      const envelope = await response.json();
      const model = buildZalavaSurfaceModel(envelope.messages, [ZalavaModuleConfigFormImpl]);
      setSurface(model);
      setResetVersion((v) => v + 1);
    } catch (error) {
      setLoadError(error.message || "Module configuration surface could not be loaded.");
      setSurface(null);
    } finally {
      setLoading(false);
    }
  }, [moduleId]);

  useEffect(() => {
    loadSurface();
  }, [loadSurface]);

  const handleSubmit = useCallback(async (submission) => {
    setSubmitting(true);
    setSubmitError("");
    setStatusMessage("");
    setFieldErrors({});
    try {
      const token = csrfToken();
      const response = await fetch("/api/surfaces/actions", {
        method: "POST",
        headers: {
          "Content-Type": "application/json",
          Accept: "application/json",
          ...(token ? { "X-XSRF-TOKEN": token } : {}),
        },
        body: JSON.stringify(submission),
      });
      const body = await response.json().catch(() => ({}));
      if (body.surface?.messages) {
        const updatedModel = buildZalavaSurfaceModel(body.surface.messages, [ZalavaModuleConfigFormImpl]);
        setSurface(updatedModel);
      }
      if (!response.ok) {
        setFieldErrors(body.fieldErrors || {});
        setSubmitError(body.message || body.error || "Configuration could not be saved.");
        return;
      }
      setStatusMessage(body.message || "Configuration saved.");
      setResetVersion((v) => v + 1);
    } catch (error) {
      setSubmitError(error.message || "Configuration could not be saved.");
    } finally {
      setSubmitting(false);
    }
  }, []);

  const actionValue = useMemo(
    () => ({
      embedded,
      submitting,
      refreshing: loading && Boolean(surface),
      resetVersion,
      submitError,
      statusMessage,
      fieldErrors,
      onSubmit: handleSubmit,
      onRefresh: loadSurface,
    }),
    [embedded, submitting, loading, surface, resetVersion, submitError, statusMessage, fieldErrors, handleSubmit, loadSurface],
  );

  return (
    <div className={`zalava-surface-host ${embedded ? "zalava-surface-host--embedded" : ""}`}>
      {loading && !surface && (
        <p className="zalava-surface-loading" role="status">
          Loading module configuration…
        </p>
      )}
      {loadError && (
        <div className="zalava-surface-error-box" role="alert">
          <p>{loadError}</p>
          <button className="zalava-button zalava-button--secondary" type="button" onClick={loadSurface}>
            Retry
          </button>
        </div>
      )}
      {surface && (
        <SurfaceActionContext.Provider value={actionValue}>
          <A2uiSurface surface={surface} />
        </SurfaceActionContext.Provider>
      )}
    </div>
  );
}
