# Zalava Shared UI Foundation & A2UI 1.0 Surface Gallery

Zalava renders trusted management surfaces identically in direct JTE administration pages and inline inside Chat using one shared React 19 component library backed by the official pinned `@a2ui/react@0.17.0` and `@a2ui/web_core@0.17.0` (A2UI Protocol `1.0`, catalog `https://zalava.org/catalog/v1`).

## Reuse criterion for management screens

All new and updated management screens (or their managed sections) must reuse Zalava's shared A2UI 1.0 surfaces (`app/frontend/src/surfaces/`) across direct management pages and inline Chat rather than duplicating classic JTE forms or tables. When a management workflow needs a capability missing from a shared surface, close that parity gap in the shared surface instead of maintaining a parallel classic view; reserve native JTE/htmx implementations strictly for the documented complex full-page exceptions below.

## Gallery tooling decision (Storybook evaluation)

We evaluated adding Storybook against Zalava's existing Vite 8 + `node --test` + Playwright screenshot workflow:
- **Decision:** Keep the lightweight existing Vite + `node --test` + Playwright visual snapshot workflow rather than introducing Storybook.
- **Rationale:** Storybook adds substantial transitive build/dependency weight and maintenance churn for a small, tightly governed host catalog. Zalava already enforces real-browser Playwright visual snapshots across `1440×900`, `768×1024`, and `390×844` in both light and dark modes (`zalava-tokens.css`) plus independent UX review.

## Shared primitives (`app/frontend/src/surfaces/primitives.jsx`)

- `SurfaceCard`: Trusted surface container (`data-trusted-surface="true"`) with provenance eyebrow (omitted when embedded inline in canonical management pages), accessible heading (`<h1>` on standalone direct surface pages, `<h2>` when embedded in Chat or in-page sections), optional status badge, `Expand` / `Collapse` layout toggle for wide embedded tables, and `aria-busy` state.
- `SurfaceBanner`: Accessible `role="status"` success/info and `role="alert"` error banners using semantic tokens.
- `SurfaceActionBar`: Responsive action button row (stacks full-width on `<= 640px` viewports) with optional embedded fallback link when rendered inside Chat.

## Versioned A2UI 1.0 catalog components (`https://zalava.org/catalog/v1`)

| Component | Surface Kind | Canonical Page | Direct Surface Route | Purpose |
| --- | --- | --- | --- | --- |
| `ZalavaModuleListSurface` | `module-list` | `/modules` | `/modules/surface` | Inspect installed modules, view provenance/permissions, open detail pages, and invoke Start/Stop/Disable lifecycle actions |
| `ZalavaModuleConfigForm` | `module-configuration` | `/modules/{moduleId}` | `/modules/{moduleId}/configure-surface` | Validate, save, discard pending changes, and persist write-only secret references |
| `ZalavaRolePermissionSurface` | `role-permissions` | `/zalava/accounts/permissions` | `/zalava/accounts/permissions/surface` | Manage role defaults, per-account tool/page overrides, and Chat confirmation policies |
| `ZalavaAccountsSurface` | `accounts` | `/zalava/accounts` | `/zalava/accounts/surface` | Manage account roles, enabled state, permission links, and inline password resets (`ADMIN`-only) |
| `ZalavaJobsSurface` | `jobs-overview` | `/jobs` | `/jobs/surface` | Actor-scoped background jobs overview (`ADMIN` and `MEMBER`) linking to `/jobs/{id}` |
| `ZalavaOperationsSurface` | `operations-overview` | `/monitoring` | `/monitoring/surface` | Unified read-only runtime providers, modules, and native-screen diagnostics overview (`ADMIN`-only) |

## Documented native full-page exceptions (`A2UI-MGMT-01`)

The following complex full-page workflows intentionally remain native JTE/htmx screens (reusing `zalava-tokens.css` and shared UI conventions) rather than A2UI composition:
- **Model providers (`/settings/models`):** Multi-provider credential rotation, endpoint testing, and active-model routing matrix.
- **Knowledge (`/knowledge`):** Multipart uploads, extraction/derivation progress streams, and search browsing.
- **Memory (`/memory`):** Rich markdown editing and semantic recall inspection.
- **Monitoring & live logs (`/monitoring`, `/zalava/logs`):** Streaming log tails and external Grafana dashboards.
- **Job detail & reports (`/jobs/{id}`):** Long-form execution traces, artifacts, and approval detail inspection.
- **Account creation (`/zalava/accounts`):** New-account creation form rendered above the shared `ZalavaAccountsSurface` managed-accounts section.

## Declarative module apps

A module can publish an Apps page and a V1 declarative surface under the same ID. The host mounts the shared surface on the Apps page and lists it under **Apps in Chat** for eligible actors. Both entry points require the surface's declared access policy and the module page's current grant. The host adds `authorizedPageId` to the invocation context only after checking that grant.

An item action can declare text fields through `SurfaceActionDescriptor.fields()`. The renderer initializes them from the item's action values and submits edits through the trusted surface endpoint. Keep target identifiers and concurrency checks in the module's action handler. The host refreshes the action token after field validation so actors can correct a submission without reloading the app.

## htmx-safe mounting (`app/frontend/src/surfaces/surface-mount.jsx`)

All `[data-zalava-surface-mount="true"]` and `#zalava-surface-root` containers are mounted through a `WeakMap`-tracked React root registry that listens to `htmx:afterSwap` and `htmx:beforeCleanupElement`, preventing duplicate React roots or memory leaks across JTE/htmx swaps.
