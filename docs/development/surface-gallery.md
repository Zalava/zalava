# Zalava Shared UI Foundation & A2UI 1.0 Surface Gallery

Zalava renders trusted management surfaces identically in direct JTE administration pages and inline inside Chat using one shared React 19 component library backed by the official pinned `@a2ui/react@0.17.0` and `@a2ui/web_core@0.17.0` (A2UI Protocol `1.0`, catalog `https://zalava.org/catalog/v1`).

## Gallery tooling decision (Storybook evaluation)

We evaluated adding Storybook against Zalava's existing Vite 8 + `node --test` + Playwright screenshot workflow:
- **Decision:** Keep the lightweight existing Vite + `node --test` + Playwright visual snapshot workflow rather than introducing Storybook.
- **Rationale:** Storybook adds substantial transitive build/dependency weight and maintenance churn for a small, tightly governed host catalog. Zalava already enforces real-browser Playwright visual snapshots across `1440×900`, `768×1024`, and `390×844` in both light and dark modes (`zalava-tokens.css`) plus independent UX review.

## Shared primitives (`app/frontend/src/surfaces/primitives.jsx`)

- `SurfaceCard`: Trusted surface container (`data-trusted-surface="true"`) with provenance eyebrow, accessible heading (`<h1>` on direct pages, `<h2>` when embedded in Chat), optional status badge, `Expand` / `Collapse` layout toggle for wide embedded tables, and `aria-busy` state.
- `SurfaceBanner`: Accessible `role="status"` success/info and `role="alert"` error banners using semantic tokens.
- `SurfaceActionBar`: Responsive action button row (stacks full-width on `<= 640px` viewports) with optional embedded fallback link.

## Versioned A2UI 1.0 catalog components (`https://zalava.org/catalog/v1`)

| Component | Surface Kind | Direct Page | Fallback Page | Purpose |
| --- | --- | --- | --- | --- |
| `ZalavaModuleListSurface` | `module-list` | `/modules/surface` | `/modules` | Inspect installed modules, open configuration, and invoke Start/Stop/Disable lifecycle actions |
| `ZalavaModuleConfigForm` | `module-configuration` | `/modules/{moduleId}/configure-surface` | `/modules/{moduleId}` | Validate and persist module configuration and write-only secret references |
| `ZalavaRolePermissionSurface` | `role-permissions` | `/zalava/accounts/permissions/surface` | `/zalava/accounts/permissions` | Manage default member access to eligible module tools and web pages |
| `ZalavaAccountsSurface` | `accounts` | `/zalava/accounts/surface` | `/zalava/accounts` | Manage account roles and enabled state (`ADMIN`-only; password creation/reset stays on classic page) |
| `ZalavaJobsSurface` | `jobs-overview` | `/jobs/surface` | `/jobs` | Actor-scoped background jobs overview (`ADMIN` and `MEMBER`) linking to `/jobs/{id}` |
| `ZalavaOperationsSurface` | `operations-overview` | `/monitoring/surface` | `/monitoring` | Unified read-only runtime providers, modules, and native-screen diagnostics overview (`ADMIN`-only) |

## Documented native full-page exceptions (`A2UI-MGMT-01`)

The following complex full-page workflows intentionally remain native JTE/htmx screens (reusing `zalava-tokens.css` and shared UI conventions) rather than A2UI composition:
- **Model providers (`/settings/models`):** Multi-provider credential rotation, endpoint testing, and active-model routing matrix.
- **Knowledge (`/knowledge`):** Multipart uploads, extraction/derivation progress streams, and search browsing.
- **Memory (`/memory`):** Rich markdown editing and semantic recall inspection.
- **Monitoring & live logs (`/monitoring`, `/zalava/logs`):** Streaming log tails and external Grafana dashboards.
- **Job detail & reports (`/jobs/{id}`):** Long-form execution traces, artifacts, and approval detail inspection.
- **Account creation & password reset (`/zalava/accounts`):** One-time temporary password generation/reveal flows stay out of A2UI snapshots and chat history.

## htmx-safe mounting (`app/frontend/src/surfaces/surface-mount.jsx`)

All `[data-zalava-surface-mount="true"]` and `#zalava-surface-root` containers are mounted through a `WeakMap`-tracked React root registry that listens to `htmx:afterSwap` and `htmx:beforeCleanupElement`, preventing duplicate React roots or memory leaks across JTE/htmx swaps.
