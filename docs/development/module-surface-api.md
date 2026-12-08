# Zalava Opt-In Declarative Module Surface API (`MGMT-CHAT-05`)

Modules may optionally contribute deterministic, host-rendered declarative surfaces through `org.zalava.api.extensions.surfaces.ZalavaSurfaceExtension` without shipping frontend code or registering third-party UI components.

## Compatibility & opt-in contract

- `ZalavaModule.surfaceExtensions()` is a `default` method returning `List.of()`. Existing modules compiled against earlier `module-api` versions remain 100% compatible and continue using `ZalavaWebExtension` and JSON Schema `ModuleConfigurationDescriptor` unchanged.
- All types in `org.zalava.api.extensions.surfaces` are pure JDK records, enums, and interfaces with zero external dependencies.
- Every surface declares `SurfaceApiVersion.V1` and a host-enforced `SurfaceAccessPolicy` (`ADMIN_ONLY` or `AUTHENTICATED_ACTOR`).

## Security & lifecycle boundaries

- **No arbitrary frontend code:** Modules produce typed `SurfaceSnapshot` data (`KEY_VALUE`, `ITEM_LIST`, `NOTICE` sections) and declare explicit `SurfaceActionDescriptor` metadata. The host validates every action ID against the surface descriptor and renders strictly through `ZalavaModuleDeclarativeSurface` in Zalava's A2UI 1.0 catalog.
- **Host-owned authorization & tokens:** The host enforces `SurfaceAccessPolicy`, CSRF protection, and single-use actor+resource-bound `TrustedSurfaceRegistry` tokens on `POST /api/surfaces/actions` (`module_declarative_action`).
- **Immediate invalidation:** `ModuleDeclarativeSurfaceService` resolves `ZalavaSurfaceExtension` live from `ZalavaRuntime.modules()`. Unloading, stopping, or disabling a module immediately invalidates its surfaces and actions.

## Testing with `module-api-test`

External module authors verify their declarative surfaces without a Zalava host via `ModuleContractKit.surfaces()` (`SurfaceExtensionFixture`):
- Verifies unique valid `surfaceId`s and `SurfaceApiVersion.V1`.
- Verifies `render(InvocationContext)` returns a matching `SurfaceSnapshot` whose item action IDs are declared.
- Verifies `invokeAction(...)` handles declared actions and rejects undeclared action IDs.

## Release & adoption policy

Official module repositories adopt `ZalavaSurfaceExtension` only after the updated `module-api` and `module-api-test` artifacts are released immutably from a verified merged `main` commit.
