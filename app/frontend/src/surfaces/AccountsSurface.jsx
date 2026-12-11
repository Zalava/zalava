import React, { useEffect, useState } from "react";
import { SurfaceActionBar, SurfaceBanner, SurfaceCard } from "./primitives.jsx";

/**
 * Shared A2UI 1.0 user accounts management composite rendered identically in /zalava/accounts,
 * /zalava/accounts/surface, and inline in Chat. Supports role changes, enable/disable with inline
 * confirmation, member permission links, and admin password resets.
 */
export function AccountsSurface({
  surfaceId,
  statusActionId,
  statusActionToken,
  roleActionId,
  roleActionToken,
  passwordActionId = "",
  passwordActionToken = "",
  statusMessage,
  fallbackUrl,
  accounts = [],
  embedded = false,
  inPage = false,
  submitting = false,
  refreshing = false,
  resetVersion = 0,
  submitError = "",
  onSubmit,
  onRefresh,
}) {
  const [confirmDisableId, setConfirmDisableId] = useState("");
  const [resettingId, setResettingId] = useState("");
  const [temporaryPassword, setTemporaryPassword] = useState("");
  const [passwordConfirmation, setPasswordConfirmation] = useState("");
  const [localError, setLocalError] = useState("");
  const [pendingKey, setPendingKey] = useState("");
  const busy = submitting || refreshing;

  useEffect(() => {
    setResettingId("");
    setTemporaryPassword("");
    setPasswordConfirmation("");
    setLocalError("");
    setPendingKey("");
  }, [resetVersion]);

  const updateStatus = (account, enabled) => {
    if (busy || (account.self && !enabled)) return;
    setConfirmDisableId("");
    setLocalError("");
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
    setLocalError("");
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

  const openPasswordReset = (account) => {
    if (busy) return;
    setConfirmDisableId("");
    setLocalError("");
    setTemporaryPassword("");
    setPasswordConfirmation("");
    setResettingId((current) => (current === account.accountId ? "" : account.accountId));
  };

  const submitPasswordReset = (event, account) => {
    event.preventDefault();
    if (busy || !passwordActionId || !passwordActionToken) return;
    if (temporaryPassword.length < 12 || temporaryPassword.length > 256) {
      setLocalError("Password must contain between 12 and 256 characters.");
      return;
    }
    if (temporaryPassword !== passwordConfirmation) {
      setLocalError("Passwords do not match.");
      return;
    }
    setLocalError("");
    setPendingKey(`password:${account.accountId}`);
    onSubmit({
      surfaceId,
      moduleId: "accounts",
      actionId: passwordActionId,
      actionToken: passwordActionToken,
      values: { accountId: account.accountId },
      replacementSecrets: { temporaryPassword, passwordConfirmation },
    });
  };

  const visibleError = localError || submitError;

  return (
    <SurfaceCard
      ariaLabel="User accounts"
      surfaceId={surfaceId}
      surfaceKind="accounts"
      title={inPage ? "Managed accounts" : "User accounts"}
      subtitle={`${accounts.length} account${accounts.length === 1 ? "" : "s"}`}
      embedded={embedded}
      inPage={inPage}
      busy={busy}
    >
      <SurfaceBanner kind="status" message={statusMessage} />
      <SurfaceBanner kind="error" message={visibleError} onRetry={localError ? undefined : onRefresh} />

      {accounts.length === 0 ? (
        <p className="zalava-surface-empty">No user accounts found.</p>
      ) : (
        <ul className="zalava-surface-list">
          {accounts.map((account) => {
            const nextRole = account.role === "ADMIN" ? "MEMBER" : "ADMIN";
            const roleBusy = submitting && pendingKey === `role:${account.accountId}`;
            const roleAction = roleBusy ? "Updating…" : nextRole === "ADMIN" ? "Make administrator" : "Make member";
            const statusBusy = submitting && pendingKey === `status:${account.accountId}`;
            const passwordBusy = submitting && pendingKey === `password:${account.accountId}`;
            const confirmingDisable = confirmDisableId === account.accountId;
            const resettingPassword = resettingId === account.accountId;
            const selfHintId = `account-self-${account.accountId}`;
            const canResetPassword = Boolean(passwordActionId && passwordActionToken);
            return (
              <li
                className="zalava-surface-row"
                key={account.accountId}
                data-account-row={account.loginName}
                data-account-id={account.accountId}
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
                      <span className="zalava-surface-badge zalava-surface-badge--muted">
                        Password reset required
                      </span>
                    )}
                  </div>
                </div>
                <div className="zalava-surface-row-actions">
                  {account.viewPermissionsUrl && (
                    <a
                      className="zalava-button zalava-button--secondary"
                      href={account.viewPermissionsUrl}
                    >
                      View permissions
                    </a>
                  )}
                  {account.managePermissionsUrl && (
                    <a
                      className="zalava-button zalava-button--secondary"
                      href={account.managePermissionsUrl}
                    >
                      Manage permissions
                    </a>
                  )}
                  <button
                    className="zalava-button zalava-button--secondary"
                    type="button"
                    disabled={account.self}
                    aria-disabled={busy || account.self}
                    aria-describedby={account.self ? selfHintId : undefined}
                    aria-label={`${roleAction} · ${account.loginName}`}
                    onClick={() => updateRole(account, nextRole)}
                  >
                    {roleAction}
                  </button>
                  {canResetPassword && (
                    <button
                      className="zalava-button zalava-button--secondary"
                      type="button"
                      aria-expanded={resettingPassword}
                      aria-disabled={busy}
                      aria-label={`Reset password for ${account.loginName}`}
                      onClick={() => openPasswordReset(account)}
                    >
                      Reset password
                    </button>
                  )}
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
                          if (!busy && !account.self) {
                            setResettingId("");
                            setConfirmDisableId(account.accountId);
                          }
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
                {canResetPassword && resettingPassword && (
                  <form
                    className="zalava-surface-password-reset"
                    aria-label={`Reset password form for ${account.loginName}`}
                    onSubmit={(event) => submitPasswordReset(event, account)}
                  >
                    <div className="zalava-surface-field">
                      <label htmlFor={`surface-reset-${account.accountId}`}>Temporary password</label>
                      <input
                        id={`surface-reset-${account.accountId}`}
                        className="zalava-field"
                        type="password"
                        required
                        minLength={12}
                        maxLength={256}
                        autoComplete="new-password"
                        disabled={busy}
                        value={temporaryPassword}
                        onChange={(event) => {
                          setLocalError("");
                          setTemporaryPassword(event.target.value);
                        }}
                      />
                    </div>
                    <div className="zalava-surface-field">
                      <label htmlFor={`surface-confirm-${account.accountId}`}>
                        Confirm temporary password
                      </label>
                      <input
                        id={`surface-confirm-${account.accountId}`}
                        className="zalava-field"
                        type="password"
                        required
                        minLength={12}
                        maxLength={256}
                        autoComplete="new-password"
                        disabled={busy}
                        value={passwordConfirmation}
                        onChange={(event) => {
                          setLocalError("");
                          setPasswordConfirmation(event.target.value);
                        }}
                      />
                    </div>
                    <p className="zalava-surface-help">
                      At least 12 characters. Share privately; the user must change it on next sign-in.
                    </p>
                    <div className="zalava-surface-actions">
                      <button className="zalava-button" type="submit" disabled={busy}>
                        {passwordBusy ? "Resetting…" : "Save temporary password"}
                      </button>
                      <button
                        className="zalava-button zalava-button--secondary"
                        type="button"
                        disabled={busy}
                        onClick={() => {
                          setResettingId("");
                          setLocalError("");
                        }}
                      >
                        Cancel
                      </button>
                    </div>
                  </form>
                )}
              </li>
            );
          })}
        </ul>
      )}

      <SurfaceActionBar
        embedded={embedded}
        inPage={inPage}
        fallbackUrl={fallbackUrl}
        fallbackLabel="Open accounts page"
      >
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
