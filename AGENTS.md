# Zalava contributor guidance

## Bounded contexts and ports

Organize product code by bounded context / feature slice. A context owns its
domain language, use cases, and persistence-facing contracts; it does not reach
into another context's internals. Share a stable contract only when the
relationship is deliberate and versioned.

Keep controllers as transport adapters: resolve authentication, parse and validate
HTTP inputs, call application ports, and translate results or errors into HTTP
and view models. Put business rules, permission decisions and orchestration in
the owning application or domain layer. Apply this to new and modified
controllers; review the boundary and add focused architecture checks when
practical.

Keep each context hexagonal. Domain rules must not import Spring, HTTP,
persistence, messaging, or vendor-SDK types. Inbound adapters translate a
transport request into a use-case input. Use cases coordinate domain behavior
through explicit inbound and outbound ports. Outbound adapters implement those
ports and contain framework and infrastructure mapping. Dependencies point
inward, and Spring wiring remains at a composition boundary.

Zalava host code must not depend on a particular external module, provider ID,
tool name, module-specific data schema, or vendor-specific text. Put integration
behavior in the owning module and use provider-neutral, versioned contracts at
the host boundary. The host retains authorization, fresh-state checks and other
security decisions; module declarations must never grant permissions or bypass
those decisions. Test generic behavior with unrelated modules and enforce known
coupling regressions with architecture checks. Module-specific fixtures are
permitted in tests, not in production host behavior.

When designing or changing a use case, look for pure business rules that belong
in its domain and keep host-port coordination in focused application components.
Review long methods and dependency-heavy classes for distinct responsibilities;
split them when that makes the flow easier to follow. Preserve authorization
and fresh-state behavior, and avoid moving complexity into generic wrappers.

When adding or changing business behavior, put invariants, lifecycle transitions,
and retry decisions on the domain entity or value object that owns them. Use a
named domain policy when the rule spans several domain objects. Pass facts such
as the current time into the rule explicitly. Use cases coordinate actor-scoped
lookup, persistence, transactions, and follow-up effects. Apply this guidance
incrementally to the slice being changed. When reviewing an invariant change,
check rule ownership and cover the invariant with direct domain tests. See
[domain behavior](docs/development/architecture.md#domain-behavior).

Do not introduce a Gradle subproject merely to represent a context. Split build
modules only when independent compilation, release, ownership, or dependency
isolation requires it. Prefer an incremental vertical-slice migration to a
broad architectural rewrite.

Zalava is a Java 25 Gradle multi-project application with a Spring Boot host,
PostgreSQL persistence, and independently released JVM modules.

Run the Gradle wrapper from the repository root. Use focused tests first and the
documented verification task before review. Keep tests deterministic and test
observable behavior; HTTP behavior uses full-context MockMvc tests and product
journeys use the repository browser acceptance lane when available.

Reuse shared Spring test contexts (`@ZalavaComponentTest`, `@SecureZalavaComponentTest`,
`@AuthenticatedZalavaComponentTest`, `@MutableWorkspaceComponentTest`,
`@SecureMutableWorkspaceComponentTest`, `@BrowserZalavaAcceptanceTest`) instead of adding
raw `@SpringBootTest` or per-class `@DynamicPropertySource` overrides. Autowire
`DelegatingTestChatModel` and call `use(...)` in `@BeforeEach` (reset automatically after
each test) rather than declaring per-class `ChatModel` `@TestConfiguration` or
`@TestBean(name = "deterministicChatModel")` overrides, seed accounts in `@BeforeEach` via
`AccountLifecycle` / `ComponentTestAccounts` instead of inner `ApplicationRunner`
`@TestConfiguration` beans, scope DB rows with unique IDs, and never add dummy
`@TestPropertySource` cache-busters. Introduce a separate Spring context only when a test
genuinely requires distinct runtime wiring (`SpringTestContextReuseTest` enforces this).

Keep policy and validation at system boundaries. External modules compile against
the released Module API, must not bundle it, and preserve declared identifiers
unless a reviewed compatibility change says otherwise. Do not commit credentials,
user data, local configuration, generated browser output, or build products.

## Verification and delivery

Use `./gradlew` with Gradle's default user home (`~/.gradle`), respecting an
explicit `GRADLE_USER_HOME`. Do not force a temporary or per-checkout user home.

Use imports and simple class names in Java code instead of fully qualified class
references in declarations or expressions. Keep a qualified reference only when
an actual name collision makes importing both types impossible. Apply this rule
to production code, tests, and templates; formatting alone does not enforce it.

Prefer enums or named constants over raw string literals for closed sets of
statuses, states, event/command types, attribute keys, and protocol wire values
in internal logic. Keep raw strings only at serialization or external wire
boundaries, mapping them to and from typed enums or constants as close to the
boundary as practical.

The host's source ownership groups are documented in `docs/development/architecture.md`.
Do not reintroduce peer packages for small technical helpers or build projects
solely to represent contexts. Keep public SDK contracts distinct from host adapters.

Before pushing, run the same verification entry point as `.github/workflows/verify.yml`
locally in the pinned CI image:
`CI=true GITHUB_ACTIONS=true bash ci/playwright/verify-in-image.sh "$(cat ci/playwright/image.txt)" --rerun-tasks --no-build-cache`.
Run this gate against the final PR revision before marking it ready for review,
and rerun it after subsequent changes before pushing the updated revision.
This executes the complete gate with CI's Java/Node/browser/native dependencies;
a host-only run or cached test results do not satisfy this pre-push requirement.
Use the normal Gradle home. Report image authentication/runtime blockers before
pushing; do not substitute a different environment and claim CI equivalence.

Before review, run `./gradlew :module-api:test
:module-api-test:check :app:check`. `check` includes formatting, architecture,
browser acceptance and JaCoCo coverage verification: host minimum 90% line / 74%
branch, API/kit minimum 90% line / 70% branch. Do not lower thresholds or exclude
production code to make a change pass. HTTP regressions use full-context MockMvc;
browser and persisted-outcome acceptance must cover observable changes.

Apply these delivery criteria to external modules as far as their entry points
allow: 90% line / 74% branch coverage and the same Spotless/google-java-format
checks enforced by `check`; deterministic tests plus the built artifact through
the released contract kit; configuration, permissions, validation/failure,
cleanup and observable outcomes. Kit acceptance is not real-host acceptance.
Core owns install/restart/security/persistence/browser journeys against released
module artifacts. Missing prerequisites are reported, never counted as passing.

For every UI implementation or fix (user directive, 2026-10-09), open the
changed screens against the implemented host/artifact in an isolated browser,
capture representative desktop/tablet/phone viewport screenshots and visually
inspect them against the approved design. Verify layout, readable controls,
containment, empty/error/pending states and relevant interactions. Reuse the
Playwright host lane with disposable accounts/data; add focused regressions for
reproduced layout defects. Automated assertions alone do not establish visual
conformance. Record revision, viewports, screens inspected, outcomes and remaining
gaps in the private plan and PR; keep screenshots/traces outside Git. Complete
these checks before user retest. Keep the user-visible acceptance tab user-driven;
automated visual checks use a separate browser. Missing prerequisites are explicit
blockers. This requirement applies in new sessions and to module UI fixes.

Use an explicit step branch, scoped evidence, tests, staged-diff review and a
ready-for-review PR. Use `gh stack` for dependent PRs. The repository-explicit
`scripts/zalava-workflow` supports verification and publication across public
repositories, with a separately persisted plan and explicit changed-file allowlist.
Never merge autonomously; publish only immutable versions from verified merged
default-branch commits and successful publication workflows.

## Private plan ownership (user directive, 2026-10-03)

Keep dated roadmap/execution plans and private acceptance records in the
private maintainer repository. Never create or copy
`docs/plans/` in this public product repository. Public contributor, architecture,
API, and product documentation stays here. Publication must take an explicit
private-plan path and must not stage that plan in the product PR.

## UX/UI design requirements

All coding agents (including Antigravity, Codex, Claude Code and other contributors) MUST follow [UX/UI design standards](docs/development/ux-design-standards.md) when adding or changing user-facing UI. Use Nielsen's usability heuristics, WCAG 2.2 AA, Material Design 3 and IBM Carbon as evaluation references, not as reasons to replace the existing React, JTE/htmx or Playwright architecture.

New and updated management screens (or their managed sections) MUST reuse Zalava's shared A2UI 1.0 surfaces (`app/frontend/src/surfaces/`) so direct management pages and inline Chat share one implementation without duplicate classic JTE forms or tables. Close parity gaps on the shared surface rather than keeping a parallel classic screen; keep native JTE/htmx implementations only for documented complex full-page exceptions in [surface gallery](docs/development/surface-gallery.md).

Before completing a UI change, inspect phone, tablet and desktop viewports and keyboard navigation; verify visible feedback and relevant pending, loading, empty, error, disabled and success states. Reuse established tokens and components. Document visual evidence, accessibility checks and gaps in the PR and private acceptance record; do not put private plans or screenshots in the public repository. Documentation-only updates do not require browser screenshots.

For substantive user-facing UI work, use the portable [UX designer and reviewer](.agents/skills/zalava-ux-review/SKILL.md) for a task-focused design pass and a separate rendered-screen critique. For an independent review pass, use a read-only subagent referencing `docs/development/ux-design-standards.md` and `.agents/skills/zalava-ux-review/SKILL.md` in Antigravity, or the project `zalava_ux_reviewer` agent (`.codex/agents/zalava-ux-reviewer.toml`) in Codex. Agents without skill discovery can read and follow the linked instructions directly.
