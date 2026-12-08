# Zalava UX/UI design standards

## Scope and principles
These standards are mandatory for changes to Zalava's user-facing interfaces, including React and server-rendered JTE/htmx screens. Favor clarity, consistency, accessibility, responsive behavior, and predictable feedback over novelty. Apply Nielsen's ten usability heuristics as a review checklist: system status visibility; real-world language; user control; consistency; error prevention; recognition over recall; efficiency; minimalist design; actionable error recovery; and accessible help.

Use WCAG 2.2 AA as the accessibility target. Consult Material Design 3 for adaptive layout, interaction patterns and states, and IBM Carbon for disciplined component systems, content hierarchy and enterprise workflows. These are references, not dependencies: preserve existing Zalava UI architecture and visual identity; do not introduce a new framework or copy another design system wholesale.

## Interaction and feedback
- Every actionable control must visibly respond to hover (where relevant), focus, press, disabled, pending, success and failure states. A click that starts asynchronous work must promptly show progress, prevent accidental duplicate submissions where appropriate, and provide a clear outcome.
- Provide explicit loading, empty, error and success states for every data-driven surface. Loading should avoid disruptive layout shifts; empty states explain what is missing and suggest a relevant next action; errors use plain language, preserve user input and offer recovery/retry where possible.
- Confirm destructive or irreversible operations; make cancellation and undo available where feasible. Distinguish navigation from actions; use meaningful labels rather than icon-only ambiguity.
- Ensure forms have persistent labels, validation near the field, understandable errors and clear required/optional indicators. Never rely on color alone to communicate status.
- Keep feedback consistent across chat, tools, permissions, settings, modules, and management screens. For chat, distinguish queued, running, completed and failed work and surface permissions requiring action.

## Visual hierarchy and design tokens
- Define and reuse semantic tokens for colors, typography, spacing, radii, elevation, borders, focus indicators and breakpoints instead of scattered one-off values. Prefer existing tokens and components; introduce new ones only when needed and document their purpose.
- Establish clear heading hierarchy, readable line lengths, consistent alignment and spacing, restrained accent use, and sufficient contrast. Prefer a coherent set of reusable controls, dialogs, alerts, navigation patterns and feedback components over page-specific variants.
- Meet WCAG 2.2 AA contrast requirements (typically 4.5:1 for normal text, 3:1 for large text and relevant non-text UI); support 200% text resizing and zoom/reflow without loss of functionality.

## Responsive and adaptive layouts
- Design mobile-first, then verify phone, tablet and desktop. Navigation must remain discoverable and operable when adapting between sidebar, drawer and compact menu patterns; never hide critical functions without an accessible alternative.
- Avoid horizontal page scrolling at narrow viewports (except intrinsically two-dimensional content), clipped dialogs, overlapping controls and tiny touch targets. Target at least 24×24 CSS px for pointer targets or sufficient spacing/exceptions per WCAG 2.2 AA; prefer larger comfortable targets for touch.
- Use responsive content priorities: stack panels, collapse secondary details progressively and keep primary tasks accessible. Verify both portrait and landscape where meaningful.

## Accessibility
- All interactive functions must work with keyboard alone, with logical focus order, visible focus indicators and no keyboard traps. Manage focus correctly on dialog open/close and route/content transitions.
- Use semantic HTML, accessible names, correct roles and states, associated form labels, meaningful headings, and live announcements for important asynchronous updates without excessive noise.
- Support reduced-motion preferences; do not convey meaning through color, motion or position alone. Test zoom, contrast, screen-reader-relevant semantics, and authentication/permission interactions where affected.

## Implementation boundaries
- Preserve the existing React, JTE/htmx and Playwright architecture. Reuse established components, styling mechanisms, and interaction conventions; no new UI framework or design-system dependency without explicit approval.
- Keep browser tests aligned with actual rendered behavior, including asynchronous transitions and permission states. Prefer shared components and token updates when addressing recurring UX defects.

## Required verification for UI changes
1. Inspect the implemented screens in an isolated browser at representative phone (~390px), tablet (~768px) and desktop (~1440px) widths, in **both Light and Dark themes** (`data-theme="light"` and `data-theme="dark"`), adjusting for actual supported layouts. Capture and visually review screenshots, checking:
   - **Theme contrast:** WCAG 2.2 AA contrast (`>= 4.5:1` normal text, `>= 3:1` UI components) on every button variant (especially destructive/danger `.button.is-danger`, `.button.is-danger.is-light`, `.zalava-button--danger`, secondary buttons, badges, and muted text) in both Light and Dark modes.
   - **Button & tab hierarchy:** Primary, secondary, and danger controls—and active (`[aria-selected="true"]`) vs inactive tabs—must render with visibly distinct styles and must not collapse into identical fills via CSS specificity overrides.
   - **Control alignment & containment:** Native `<select>` wrappers (`.select`), inputs, and buttons must match their inner control height (within `1px`) with clean borders and no clipping, overhang, or bleed.
   - **Card & table readability:** Inline approval/management cards must use plain-language summaries, compact metadata without duplicated labels, and visibly interactive disclosures; code identifiers in answer tables should remain readable without awkward mid-token wrapping.
2. Exercise keyboard-only navigation, focus visibility/order, dialogs, forms, and affected assistive-technology semantics. Check WCAG 2.2 AA requirements relevant to the change.
3. Exercise normal, hover/focus/pressed, disabled, loading/pending, empty, error, success and recovery states as applicable; verify click feedback and prevent unintended duplicate actions.
4. Run relevant Playwright/browser acceptance checks and focused regressions (including automated Light/Dark contrast, variant-distinction, and form-alignment audits). Automated tests supplement, but do not replace, visual inspection.
5. Record screens, viewports, themes, interactions, results and any blockers in the PR and the **private** execution/acceptance plan. Do not commit screenshots, traces, local data or private plans to the public repository.

For documentation-only changes, review the standards and links for consistency; browser verification is required when UI behavior or appearance is actually modified.

## Visual review evidence

For a substantive UI change, record the user task and affected screens, rendered revision, and the viewports and applicable normal, empty, loading, error and permission states inspected. Include keyboard and focus results, screenshot locations in private evidence, concrete findings and their resolution or remaining blockers. Inspect 390×844, 768×1024 and 1440×900 when supported, plus landscape where relevant; explain substitutions. Critique clarity, hierarchy, action prominence, grouping, spacing, consistency, density, navigation and feedback alongside automated assertions. Reinspect material corrections before handoff. A screen that cannot be opened is a verification blocker, not a pass. Scale this evidence to the impact of the change.

## Reusable product patterns

`zalava-tokens.css` defines the shared semantic palette, font stack, spacing, radii, focus ring, motion and shadows used by the product shell and chat. Use canvas for the page, raised surfaces for grouped tasks, muted text for secondary context and semantic status colors with text. Use the existing heading hierarchy and shared form and navigation components rather than inventing page-local scales. At narrow widths allow groups and navigation to reflow without clipping or losing actions.

For a list of items, use a descriptive item name as its link to details when a separate open control would lead to the same destination. Put concise, readable status beside the name when space allows, and allow it to wrap without overlap. Keep distinct actions and their meaning visible. For a single applied search, an accessible clear control inside the field can reclaim space if it restores the unfiltered results and works without a pointer. Keep descriptions that help users choose among items; move technical identifiers and deeper configuration into details when they are not needed for the list task.

Use sign-in as a reference for a clearly labeled form with one primary action and visible focus. Settings illustrates grouped options and persistent labels; keep controls within their group and let long headings or status labels wrap at narrow widths. For catalog and installed-module lists, prioritize the linked name, concise status and useful description. Avoid exposing an identifier, repeated description or a second navigation control when it adds no information to the list task. These examples guide hierarchy, not pixel-for-pixel reproduction.

## Review before a material UI PR

After implementation and real-browser inspection, arrange an independent critique in a context distinct from the implementation. Apply the same host-level standard to module-contributed screens. Record each finding with severity, impacted task, concrete evidence and a focused correction; verify fixes in the browser. Resolve accessibility blockers and unusable primary flows before handoff. Minor subjective preferences need not block review. Summarize affected screens, viewport and state coverage, unresolved findings and decisions needing human input in the PR; keep screenshots and detailed findings in private evidence. If an independent review or real screen is unavailable, state the limitation rather than claiming it passed.

## Automated visual and accessibility checks

The catalog search fixture scans the search and result with axe and compares a small deterministic search-form screenshot against reviewed SHA-256 baselines at phone, tablet and desktop widths in the pinned CI image. It disables animation and caret rendering for capture and stores the actual image under `app/build/browser-acceptance` for diagnosis. Screenshot files remain private. When an intentional design change alters a baseline, inspect the old and new images at all affected widths, document the rationale in private evidence and the PR, then update the digest; never accept a digest merely to make a failure pass. Unpinned host runs still execute the browser and accessibility checks but do not compare pixel digests. Automated checks cannot establish visual quality, ease of understanding or task efficiency.

## Learning from review

Record substantive human-requested UX corrections in the private findings ledger with the screen, symptom, impact, correction, likely cause and recurrence. Periodically group comparable findings and propose a shared pattern, guidance or focused regression when the evidence supports it; obtain maintainer approval before establishing a new norm. Track the number and severity of owner-requested corrections after handoff for comparable UI PRs, along with review time and false positives where measured. Use unknown for unreviewed or unmeasured cases, and report sample size and limitations rather than claiming a trend from missing data.
