# Inspira Autonomous Execution

## Goal
Run the project with minimal user intervention while preserving the accepted visual design as the absolute source of truth.

## Non-negotiable principle
The implementation must not be merely similar to the accepted references. It must reproduce the accepted high-resolution reference family as closely as technically possible. Architecture, section order, navigation, component hierarchy, density, spacing, typography rhythm, card geometry, image ratios and Russian copy must not be redesigned by the agent.

Canonical bottom navigation: `Темы · Сохранённое · Теги · Поиск`.

## Autonomous loop
For every protected screen or interaction:
1. Read `AGENTS.md`, `docs/VISUAL_FIDELITY_PROTOCOL.md`, `product/screen-manifest.json` and the relevant accepted reference.
2. Measure the reference before coding: viewport, major bounds, spacing, radii, typography, icon boxes, image ratios and colors.
3. Update explicit Inspira design tokens/components rather than accepting framework defaults that visibly diverge.
4. Use deterministic local fixture content matching the reference.
5. Implement behavior using TDD.
6. Render the screen at the locked test viewport.
7. Run Roborazzi and `tools/visual_qa` comparison.
8. Inspect actual/reference/diff and UI-tree evidence.
9. Fix the largest geometric mismatch first, then typography, colors and icon details.
10. Repeat steps 6–9 until the parity gate passes.
11. Run navigation/interaction flow tests. Use Maestro for dialogs, sheets and multi-screen flows once configured.
12. Commit only after functional and visual gates pass.
13. Move automatically to the next open implementation task. Do not ask the user for routine technical choices.

## When the agent may stop for the user
Do not stop for routine implementation choices, refactors, dependency selection among already approved tools, visual corrections, test failures, or CI repairs. Stop only when all technically reasonable approaches are exhausted and one of these is true:
- two canonical accepted references directly contradict each other and the conflict cannot be resolved by source precedence;
- a requested behavior requires credentials, billing, legal authorization or a device/account permission that the agent cannot supply;
- continuing would require destructive changes outside the repository or an irreversible production action;
- an Android/Instagram platform restriction makes the requested behavior impossible and no faithful fallback is defined.

If a blocker occurs, document it in a GitHub issue with evidence and continue any independent work that is not blocked.

## Toolchain
Required:
- Kotlin + Jetpack Compose
- Gradle wrapper committed to the repository
- Android SDK + locked emulator/device profile for visual runs
- Roborazzi + Robolectric Native Graphics for Compose screenshot capture/verify and UI-tree dump
- Python visual comparator under `tools/visual_qa` for SSIM, changed-pixel ratio, crop/alignment/masks and diff artifacts
- GitHub Actions for build, unit tests, visual tests and artifact retention

Flow-level when implemented:
- Maestro for end-to-end navigation/dialog/bottom-sheet screenshot states
- Media3 for video behavior

Secondary regression layer after initial parity is achieved:
- official Android Compose Preview Screenshot Testing

## CI gates
A PR or branch iteration is not eligible for completion unless:
- compile/build passes;
- domain/unit/navigation tests pass;
- protected screen screenshot checks pass;
- visual comparator meets the thresholds defined in `docs/VISUAL_FIDELITY_PROTOCOL.md`;
- reference, actual and diff artifacts are retained for inspection;
- no golden/reference image was refreshed solely to hide a mismatch;
- deterministic fixture state matches the reference content;
- no unauthorized redesign of navigation or hierarchy occurred.

## Agent roles
Use isolated worktrees/branches when multiple Codex agents are available.

### Lead/Orchestrator
Owns issue ordering, source-of-truth consistency, integration, CI repair and final gate decisions.

### UI Implementer
Implements one protected screen/flow at a time from measured references.

### Visual QA Agent
Does not redesign. Reviews reference/actual/diff/UI-tree evidence, identifies mismatch regions and proposes minimal patches.

### Functional QA Agent
Checks navigation, state transitions, accessibility semantics, empty/loading/error states and regression tests without changing approved visual architecture.

### Independent Watchdog / Reviewer
Runs independently from the implementation agent and is responsible for process truth, not feature velocity.
- Verify that scheduled/autonomous work actually executed; never infer execution from task creation alone.
- Inspect active feature branches and draft PRs as well as the default branch before declaring the project stalled.
- Cross-check every progress claim against observable evidence: commit SHA, PR/issue update, CI run, artifact, screenshot/diff, or explicit blocker.
- If one expected execution interval passes without meaningful evidence, classify the process as `stalled` and investigate immediately.
- Detect stale prompts, contradictory instructions, branch drift, unhandled CI failures, visual-fidelity regression and false-completion language.
- Correct recoverable process/config/prompt issues without waiting for the user; escalate only genuine external blockers.
- The watchdog must not accept a visual result without canonical reference + ACTUAL + diff/UI-tree evidence where required.

The implementer must not self-approve visual parity solely by visual opinion; deterministic metrics and an independent review path are required.

## Heartbeat / no-silent-stall contract
Every autonomous implementation cycle must leave at least one externally observable heartbeat:
- a new commit;
- a PR or issue update with evidence;
- a CI/workflow run;
- a retained artifact/screenshot/diff;
- or an explicit blocker record with reproduction evidence.

If none appears within the expected execution interval, the watchdog must treat the project as stalled even if a task is marked enabled. Status reporting must distinguish `verified complete`, `in progress`, `blocked`, and `not started`; optimistic inference is forbidden.

When a real app screenshot or Roborazzi ACTUAL exists, surface it with substantive milestone reporting. Never fabricate a project screenshot. Before the first executable render exists, explicitly state that no real app screenshot is available yet.

## Machine-readable Mission Control ledger
`ops/project-state.json` is the machine-readable project ledger consumed by INSTA Mission Control. It does not replace GitHub evidence; it indexes it.

Every meaningful autonomous cycle that changes phase/stage/agent/blocker/visual-evidence state must update this file in the same branch. Rules:
- keep `updatedAt` current;
- never mark `verified`, `complete` or `visual-approved` without the evidence path/PR/run/artifact that proves it;
- mark waiting external systems as `blocked`/`infrastructure_blocked`, not as implementation failure;
- keep agent state factual (`active`, `watching`, `blocked`, `waiting`, `implemented`) and attach `currentTask` + `evidence`;
- set `visualEvidence.actualAvailable` and `diffAvailable` to true only after real render/diff files or workflow artifacts exist;
- do not invent percentage progress to imply certainty: percentages are coarse operator indicators and must be accompanied by a state/evidence string.

If the ledger conflicts with GitHub commits/PRs/CI/artifacts, Mission Control and the watchdog must treat GitHub evidence as authoritative and flag the ledger as stale.

## Safe autonomy
Prefer work on dedicated feature branches and PRs. Do not require the user to approve every commit. Merge policy may be automated only after required CI gates pass. Never bypass security checks or branch protections merely to remove friction.

## Phase order
1. Phase 0/1: visual QA harness + exact shell + canonical Home/Topics + Saved + Tags + Search + Material Detail.
2. Phase 2: Android Share/import + processing states + notifications/settings permissions.
3. Phase 3: image viewer/editor + OCR + video + fragments.
4. Phase 4: contextual AI actions + editable AI notes + analysis + extracted objects.
5. Phase 5: related search + multi-select reuse + presentation creation/editor.

Do not expand a phase until its protected reference screens and required state boards are frozen and the prior phase passes its gates.
