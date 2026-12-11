import React from "react";
import { createRoot } from "react-dom/client";
import { ZalavaA2uiSurface } from "./ZalavaA2uiSurface.jsx";

const MOUNTED_ROOTS = new WeakMap();

/**
 * Mounts all unmounted Zalava A2UI surface containers inside `container` and cleanly unmounts them
 * before htmx swaps/removals so JTE/htmx pages never leak or duplicate React instances.
 */
export function mountZalavaSurfaces(container = document) {
  const nodes = container.querySelectorAll?.("[data-zalava-surface-mount='true'], #zalava-surface-root") ?? [];
  for (const el of nodes) {
    if (MOUNTED_ROOTS.has(el)) continue;
    const kind = el.dataset.surfaceKind || "module-configuration";
    const moduleId = el.dataset.moduleId || "";
    const inPage = el.dataset.inPage === "true";
    const initialSubject = el.dataset.subject || "";
    const root = createRoot(el);
    MOUNTED_ROOTS.set(el, root);
    root.render(
      <ZalavaA2uiSurface
        kind={kind}
        moduleId={moduleId}
        inPage={inPage}
        initialSubject={initialSubject}
      />,
    );
  }
}

export function unmountZalavaSurfaces(container) {
  if (!container) return;
  const candidates = [
    ...(container.matches?.("[data-zalava-surface-mount='true'], #zalava-surface-root") ? [container] : []),
    ...(container.querySelectorAll?.("[data-zalava-surface-mount='true'], #zalava-surface-root") ?? []),
  ];
  for (const el of candidates) {
    const root = MOUNTED_ROOTS.get(el);
    if (root) {
      root.unmount();
      MOUNTED_ROOTS.delete(el);
    }
  }
}

export function registerHtmxSurfaceLifecycle() {
  mountZalavaSurfaces(document);
  document.addEventListener("htmx:afterSwap", (event) => {
    mountZalavaSurfaces(event.detail?.elt ?? document);
  });
  document.addEventListener("htmx:beforeCleanupElement", (event) => {
    unmountZalavaSurfaces(event.detail?.elt ?? event.target);
  });
}
