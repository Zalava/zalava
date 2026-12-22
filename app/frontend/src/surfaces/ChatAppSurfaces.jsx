import React, { useEffect, useState } from "react";
import { ZalavaA2uiSurface } from "./ZalavaA2uiSurface.jsx";

const KIND = "module-declarative";

export function ChatAppSurfaces() {
  const [apps, setApps] = useState([]);
  const [open, setOpen] = useState(false);
  const [selected, setSelected] = useState("");
  const [catalogError, setCatalogError] = useState(false);
  const [catalogAttempt, setCatalogAttempt] = useState(0);
  const [retrying, setRetrying] = useState(false);

  useEffect(() => {
    const request = new AbortController();
    fetch("/api/surfaces/module-catalog", {
      headers: { Accept: "application/json" },
      signal: request.signal,
    })
      .then((response) => {
        if (!response.ok) throw new Error("App catalog request failed");
        return response.json();
      })
      .then((surfaces) => {
        setApps(surfaces.filter(
          (surface) => surface.kind.startsWith(`${KIND}:`) && surface.directPath.startsWith("/apps/"),
        ));
        setCatalogError(false);
      })
      .catch(() => {
        if (!request.signal.aborted) setCatalogError(true);
      })
      .finally(() => {
        if (!request.signal.aborted) setRetrying(false);
      });
    return () => request.abort();
  }, [catalogAttempt]);

  if (retrying) return <p role="status">Loading apps…</p>;

  if (catalogError) {
    return (
      <div className="zalava-surface-error zalava-surface-error--inline">
        <span role="status">Apps in Chat could not load.</span>
        <button type="button" className="zalava-button zalava-button--secondary"
          onClick={() => {
            setRetrying(true);
            setCatalogAttempt((attempt) => attempt + 1);
          }}>
          Retry
        </button>
      </div>
    );
  }

  if (apps.length === 0) return null;

  return (
    <details className="chat-app-surfaces" onToggle={(event) => setOpen(event.currentTarget.open)}>
      <summary>Apps in Chat</summary>
      {open && (
        <div className="zalava-surface-group">
          <label htmlFor="chat-app-surface">App</label>
          <select
            id="chat-app-surface"
            className="zalava-field"
            value={selected}
            onChange={(event) => setSelected(event.target.value)}
          >
            <option value="">Choose an app</option>
            {apps.map((app) => (
              <option key={app.kind} value={app.kind.slice(KIND.length + 1).replace(":", "/")}>
                {app.title}
              </option>
            ))}
          </select>
          {selected && <ZalavaA2uiSurface key={selected} kind={KIND} moduleId={selected} embedded />}
        </div>
      )}
    </details>
  );
}
