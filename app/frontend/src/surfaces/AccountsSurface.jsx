import React, { useState } from "react";
import { SurfaceActionBar, SurfaceBanner, SurfaceCard } from "./primitives.jsx";

/**
 * Shared A2UI 1.0 user accounts management composite rendered identically in /zalava/accounts/surface
 * and inline in Chat. Supports role changes and enable/disable with inline confirmation for disable.
 */
export function AccountsSurface({
  surfaceId,
  statusActionId,
  statusActionToken,
  roleActionId,
  roleActionToken,
  statusMessage,
  fallbackUrl,
  accounts = [],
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

  const updateStatus = (account, enabled) => {
    if (busy || (account.self && !enabled)) return;
    setConfirmDisableId("");
    setPendingKey(`status:${account.accountId}`);
    onSubmit({
      surfaceId,
      moduleId: "accounts",
      actionId: statusActionId,
      actionToken: statusActionToken,
      values: { accountId: account.accountId, enabled: String(enabled) },
      replacementSecrets: {},
    });
  };

  const updateRole = (account, nextRole) => {
    if (busy || (account.self && nextRole !== "ADMIN")) return;
    setConfirmDisableId("");
    setPendingKey(`role:${account.accountId}`);
    onSubmit({
      surfaceId,
      moduleId: "accounts",
      actionId: roleActionId,
      actionToken: roleActionToken,
      values: { accountId: account.accountId, role: nextRole },
      replacementSecrets: {},
    });
  };

  return (
    <SurfaceCard
      ariaLabel="User accounts"
      surfaceId={surfaceId}
      surfaceKind="accounts"
      title="User accounts"
      subtitle={`${accounts.length} account${accounts.length === 1 ? "" : "s"} · Create accounts or reset passwords on the classic accounts page`}
      embedded={embedded}
      busy={busy}
    >
      <SurfaceBanner kind="status" message={statusMessage} />
      <SurfaceBanner kind="error" message={submitError} onRetry={onRefresh} />

      {accounts.length === 0 ? (
        <p className="zalava-surface-empty">No user accounts found.</p>
      ) : (
        <ul className="zalava-surface-list">
          {accounts.map((account) => {
            const nextRole = account.role === "ADMIN" ? "MEMBER" : "ADMIN";
            const roleBusy = submitting && pendingKey === `role:${account.accountId}`;
            const statusBusy = submitting && pendingKey === `status:${account.accountId}`;
            const confirmingDisable = confirmDisableId === account.accountId;
            const selfHintId = `account-self-${account.accountId}`;
            return (
              <li
                className="zalava-surface-row"
                key={account.accountId}
                data-account-row={account.loginName}
              >
                <div className="zalava-surface-row-main">
                  <div className="zalava-surface-row-heading">
                    <strong>{account.loginName}</strong>
                    <span className="zalava-surface-badge">{account.role}</span>
                    <span className="zalava-surface-badge zalava-surface-badge--muted">
                      {account.enabled ? "Enabled" : "Disabled"}
                    </span>
                    {account.self && (
                      <span className="zalava-surface-badge zalava-surface-badge--muted" id={selfHintId}>
                        Current session
                      </span>
                    )}
                    {account.passwordChangeRequired && (
                      <span className="zalava-surface-badge zalava-surface-badge--muted">Password reset required</span>
                    )}
                  </div>
                </div>
                <div className="zalava-surface-row-actions">
                  <button
                    className="zalava-button zalava-button--secondary"
                    type="button"
                    disabled={account.self}
                    aria-disabled={busy || account.self}
                    aria-describedby={account.self ? selfHintId : undefined}
                    aria-label={
                      nextRole === "ADMIN"
                        ? `Promote ${account.loginName} to administrator`
                        : `Set ${account.loginName} to member`
                    }
                    onClick={() => updateRole(account, nextRole)}
                  >
                    {roleBusy ? "Updating…" : nextRole === "ADMIN" ? "Make admin" : "Make member"}
                  </button>
                  {account.enabled ? (
                    confirmingDisable ? (
                      <>
                        <button
                          key="confirm-disable"
                          className="zalava-button zalava-button--danger"
                          type="button"
                          aria-disabled={busy}
                          aria-label={`Confirm disable ${account.loginName}`}
                          onClick={() => updateStatus(account, false)}
                        >
                          {statusBusy ? "Disabling…" : "Confirm disable"}
                        </button>
                        <button
                          key="cancel-disable"
                          className="zalava-button zalava-button--secondary"
                          type="button"
                          autoFocus
                          aria-disabled={busy}
                          aria-label={`Cancel disabling ${account.loginName}`}
                          onClick={() => setConfirmDisableId("")}
                        >
                          Cancel
                        </button>
                      </>
                    ) : (
                      <button
                        key="start-disable"
                        className="zalava-button zalava-button--danger"
                        type="button"
                        disabled={account.self}
                        aria-disabled={busy || account.self}
                        aria-describedby={account.self ? selfHintId : undefined}
                        aria-label={`Disable ${account.loginName}`}
                        onClick={() => {
                          if (!busy && !account.self) setConfirmDisableId(account.accountId);
                        }}
                      >
                        Disable
                      </button>
                    )
                  ) : (
                    <button
                      key="enable-account"
                      className="zalava-button"
                      type="button"
                      aria-disabled={busy}
                      aria-label={`Enable ${account.loginName}`}
                      onClick={() => updateStatus(account, true)}
                    >
                      {statusBusy ? "Enabling…" : "Enable"}
                    </button>
                  )}
                </div>
              </li>
            );
          })}
        </ul>
      )}

      <SurfaceActionBar embedded={embedded} fallbackUrl={fallbackUrl} fallbackLabel="Open classic accounts page">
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
