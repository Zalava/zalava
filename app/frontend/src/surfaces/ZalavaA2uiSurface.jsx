import React, { createContext, useCallback, useContext, useEffect, useMemo, useState } from "react";
import { A2uiSurface, createComponentImplementation } from "@a2ui/react";
import {
  AccountsSurfaceApi,
  buildZalavaSurfaceModel,
  JobsSurfaceApi,
  ModuleConfigFormApi,
  ModuleDeclarativeSurfaceApi,
  ModuleListSurfaceApi,
  OperationsSurfaceApi,
  RolePermissionSurfaceApi,
} from "./a2ui-catalog.js";
import { AccountsSurface } from "./AccountsSurface.jsx";
import { JobsOverviewSurface } from "./JobsOverviewSurface.jsx";
import { ModuleConfigForm } from "./ModuleConfigForm.jsx";
import { ModuleDeclarativeSurface } from "./ModuleDeclarativeSurface.jsx";
import { ModuleListSurface } from "./ModuleListSurface.jsx";
import { OperationsOverviewSurface } from "./OperationsOverviewSurface.jsx";
import { RolePermissionSurface } from "./RolePermissionSurface.jsx";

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
      statusMessage={actions?.submitError ? "" : actions?.statusMessage || props.statusMessage || ""}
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

function A2uiModuleListAdapter({ props }) {
  const actions = useContext(SurfaceActionContext);
  return (
    <ModuleListSurface
      surfaceId={props.surfaceId}
      actionId={props.actionId}
      actionToken={props.actionToken}
      lifecycleSupported={props.lifecycleSupported}
      statusMessage={actions?.submitError ? "" : actions?.statusMessage || props.statusMessage || ""}
      fallbackUrl={props.fallbackUrl}
      modules={props.modules}
      embedded={Boolean(actions?.embedded)}
      submitting={Boolean(actions?.submitting)}
      refreshing={Boolean(actions?.refreshing)}
      submitError={actions?.submitError || ""}
      onSubmit={actions?.onSubmit}
      onRefresh={actions?.onRefresh}
    />
  );
}

function A2uiRolePermissionAdapter({ props }) {
  const actions = useContext(SurfaceActionContext);
  return (
    <RolePermissionSurface
      surfaceId={props.surfaceId}
      moduleFilter={props.moduleFilter}
      toolActionId={props.toolActionId}
      toolActionToken={props.toolActionToken}
      pageActionId={props.pageActionId}
      pageActionToken={props.pageActionToken}
      statusMessage={actions?.submitError ? "" : actions?.statusMessage || props.statusMessage || ""}
      fallbackUrl={props.fallbackUrl}
      tools={props.tools}
      pages={props.pages}
      embedded={Boolean(actions?.embedded)}
      submitting={Boolean(actions?.submitting)}
      refreshing={Boolean(actions?.refreshing)}
      submitError={actions?.submitError || ""}
      onSubmit={actions?.onSubmit}
      onRefresh={actions?.onRefresh}
    />
  );
}

function A2uiAccountsAdapter({ props }) {
  const actions = useContext(SurfaceActionContext);
  return (
    <AccountsSurface
      surfaceId={props.surfaceId}
      statusActionId={props.statusActionId}
      statusActionToken={props.statusActionToken}
      roleActionId={props.roleActionId}
      roleActionToken={props.roleActionToken}
      statusMessage={actions?.submitError ? "" : actions?.statusMessage || props.statusMessage || ""}
      fallbackUrl={props.fallbackUrl}
      accounts={props.accounts}
      embedded={Boolean(actions?.embedded)}
      submitting={Boolean(actions?.submitting)}
      refreshing={Boolean(actions?.refreshing)}
      submitError={actions?.submitError || ""}
      onSubmit={actions?.onSubmit}
      onRefresh={actions?.onRefresh}
    />
  );
}

function A2uiJobsAdapter({ props }) {
  const actions = useContext(SurfaceActionContext);
  return (
    <JobsOverviewSurface
      surfaceId={props.surfaceId}
      totalCount={props.totalCount}
      fallbackUrl={props.fallbackUrl}
      jobs={props.jobs}
      embedded={Boolean(actions?.embedded)}
      refreshing={Boolean(actions?.refreshing)}
      submitError={actions?.submitError || ""}
      onRefresh={actions?.onRefresh}
    />
  );
}

function A2uiOperationsAdapter({ props }) {
  const actions = useContext(SurfaceActionContext);
  return (
    <OperationsOverviewSurface
      surfaceId={props.surfaceId}
      moduleCount={props.moduleCount}
      activeModuleCount={props.activeModuleCount}
      providerCount={props.providerCount}
      fallbackUrl={props.fallbackUrl}
      providers={props.providers}
      nativeScreens={props.nativeScreens}
      embedded={Boolean(actions?.embedded)}
      refreshing={Boolean(actions?.refreshing)}
      submitError={actions?.submitError || ""}
      onRefresh={actions?.onRefresh}
    />
  );
}

function A2uiModuleDeclarativeAdapter({ props }) {
  const actions = useContext(SurfaceActionContext);
  return (
    <ModuleDeclarativeSurface
      surfaceId={props.surfaceId}
      moduleId={props.moduleId}
      moduleName={props.moduleName}
      declaredSurfaceId={props.declaredSurfaceId}
      apiVersion={props.apiVersion}
      title={props.title}
      description={props.description}
      summary={props.summary}
      statusMessage={actions?.submitError ? "" : actions?.statusMessage || props.statusMessage || ""}
      actionId={props.actionId}
      actionToken={props.actionToken}
      fallbackUrl={props.fallbackUrl}
      sections={props.sections}
      embedded={Boolean(actions?.embedded)}
      submitting={Boolean(actions?.submitting)}
      refreshing={Boolean(actions?.refreshing)}
      submitError={actions?.submitError || ""}
      onSubmit={actions?.onSubmit}
      onRefresh={actions?.onRefresh}
    />
  );
}

const ZALAVA_IMPLEMENTATIONS = [
  createComponentImplementation(ModuleConfigFormApi, A2uiModuleConfigFormAdapter),
  createComponentImplementation(ModuleListSurfaceApi, A2uiModuleListAdapter),
  createComponentImplementation(RolePermissionSurfaceApi, A2uiRolePermissionAdapter),
  createComponentImplementation(AccountsSurfaceApi, A2uiAccountsAdapter),
  createComponentImplementation(JobsSurfaceApi, A2uiJobsAdapter),
  createComponentImplementation(OperationsSurfaceApi, A2uiOperationsAdapter),
  createComponentImplementation(ModuleDeclarativeSurfaceApi, A2uiModuleDeclarativeAdapter),
];

function csrfToken() {
  const raw = document.cookie
    .split("; ")
    .find((entry) => entry.startsWith("XSRF-TOKEN="))
    ?.slice("XSRF-TOKEN=".length);
  return raw ? decodeURIComponent(raw) : "";
}

function surfaceEndpoint(kind, moduleId) {
  if (kind === "module-list") return "/api/surfaces/modules";
  if (kind === "role-permissions") {
    return moduleId
      ? `/api/surfaces/permissions?moduleId=${encodeURIComponent(moduleId)}`
      : "/api/surfaces/permissions";
  }
  if (kind === "accounts") return "/api/surfaces/accounts";
  if (kind === "jobs-overview") return "/api/surfaces/jobs";
  if (kind === "operations-overview") return "/api/surfaces/operations";
  if (kind === "module-declarative") {
    const [modId, ...rest] = String(moduleId || "").split("/");
    const declaredId = rest.join("/");
    return `/api/surfaces/modules/${encodeURIComponent(modId)}/declared/${encodeURIComponent(declaredId)}`;
  }
  return `/api/surfaces/modules/${encodeURIComponent(moduleId)}/configuration`;
}

/**
 * Host-owned A2UI 1.0 surface container shared across direct JTE management pages and inline Chat.
 * Fetches deterministic server-authored A2UI messages, renders through @a2ui/react A2uiSurface,
 * and submits actions directly over CSRF-protected HTTP with zero LLM invocation.
 */
export function ZalavaA2uiSurface({ kind = "module-configuration", moduleId = "", embedded = false }) {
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
      const response = await fetch(surfaceEndpoint(kind, moduleId), {
        headers: { Accept: "application/json" },
      });
      if (!response.ok) {
        const message =
          response.status === 403
            ? "Administrator permission is required to access this management surface."
            : response.status === 404
              ? "Requested management surface was not found."
              : "Management surface could not be loaded.";
        throw new Error(message);
      }
      const envelope = await response.json();
      const model = buildZalavaSurfaceModel(envelope.messages, ZALAVA_IMPLEMENTATIONS);
      setSurface(model);
      setResetVersion((v) => v + 1);
    } catch (error) {
      const message = error.message || "Management surface could not be loaded.";
      setSurface((current) => {
        if (current) {
          setSubmitError(message);
          return current;
        }
        setLoadError(message);
        return null;
      });
    } finally {
      setLoading(false);
    }
  }, [kind, moduleId]);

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
        const updatedModel = buildZalavaSurfaceModel(body.surface.messages, ZALAVA_IMPLEMENTATIONS);
        setSurface(updatedModel);
      }
      if (!response.ok) {
        setFieldErrors(body.fieldErrors || {});
        setSubmitError(body.message || body.error || "Action could not be completed.");
        return;
      }
      setStatusMessage(body.message || "Saved.");
      setResetVersion((v) => v + 1);
    } catch (error) {
      setSubmitError(error.message || "Action could not be completed.");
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
          Loading management surface…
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
