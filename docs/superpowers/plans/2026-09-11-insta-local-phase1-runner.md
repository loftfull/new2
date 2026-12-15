# INSTA Local Phase-1 Runner Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Provide one cross-platform local command that reproduces the fail-closed Phase-1 verification pipeline when GitHub-hosted Actions cannot acquire a runner.

**Architecture:** Add a small Python orchestrator under `tools/visual_qa/` that owns only command orchestration and evidence aggregation. It must not modify canonical references, relax visual thresholds, or duplicate gate logic. It invokes the existing Python verifiers, Gradle tasks, Roborazzi recorder, and `phase1_gate` CLI in the same protected-screen order as the workflow, records every stage result, continues where useful to preserve diagnostics, and exits non-zero unless every required stage succeeds.

**Tech Stack:** Python 3.13-compatible stdlib, Gradle wrapper, existing visual-QA Python modules, Robolectric/Roborazzi.

**Spec:** `docs/superpowers/specs/2026-09-11-insta-reconciliation-s1-design.md`

## Global Constraints

- Canonical reference PNG bytes/hashes/dimensions remain immutable.
- No mask, crop, resize, threshold relaxation, golden regeneration or reference promotion is allowed.
- Phase-1 protected navigation and protected-screen set remain unchanged.
- PR #3, #43 and #44 remain draft/unmerged until executable verification exists.
- Local verification must be fail-closed: missing executable, missing evidence, non-zero subprocess, or rejected screen gate makes the final result fail.
- Diagnostic continuation is allowed after a failed stage so later independent evidence can still be collected.
- The runner itself must not download or install SDKs/dependencies implicitly.

---

### Task 1: Define the cross-platform command and screen contract

**Files:**
- Create: `tools/visual_qa/tests/test_local_phase1_runner.py`
- Create: `tools/visual_qa/local_phase1.py`

**Interfaces:**
- Produces: `protected_screen_specs() -> tuple[ProtectedScreenSpec, ...]`
- Produces: `gradle_wrapper(platform_name: str | None = None) -> str`
- Produces: `build_stage_plan(repo_root: Path, python_executable: str | None = None, platform_name: str | None = None) -> tuple[StageSpec, ...]`

- [ ] **Step 1: Write failing tests** proving Windows uses `gradlew.bat`, POSIX uses `./gradlew`, the exact five protected screens match the workflow, every screen derives an adjacent `.capture.json`, and stage order matches the CI contract.
- [ ] **Step 2: Verify RED** with `python -m pytest tools/visual_qa/tests/test_local_phase1_runner.py -q` when an executable environment is available.
- [ ] **Step 3: Implement minimal immutable dataclasses and plan builders** without executing subprocesses.
- [ ] **Step 4: Verify GREEN** for the focused tests when an executable environment is available.

### Task 2: Execute stages while preserving diagnostics

**Files:**
- Modify: `tools/visual_qa/local_phase1.py`
- Modify: `tools/visual_qa/tests/test_local_phase1_runner.py`

**Interfaces:**
- Produces: `run_command_stage(stage: StageSpec, *, repo_root: Path, runner=subprocess.run) -> StageResult`
- Produces: `run_phase1_gate_stage(spec: ProtectedScreenSpec, *, repo_root: Path, python_executable: str, runner=subprocess.run) -> StageResult`

- [ ] **Step 1: Write failing tests** using an injected fake subprocess runner. Assert non-zero return codes are preserved, exceptions become structured failures, missing protected evidence fails before gate invocation, and one failed stage does not prevent independent later diagnostic stages from being attempted.
- [ ] **Step 2: Verify RED** for the focused tests when executable verification is available.
- [ ] **Step 3: Implement subprocess execution** with no shell interpolation and captured stdout/stderr tails for evidence.
- [ ] **Step 4: Implement five Phase-1 gate stages** by invoking the existing `tools.visual_qa.phase1_gate` CLI with reference, ACTUAL, UI-tree, expectation contract, capture sidecar and output directory.
- [ ] **Step 5: Verify GREEN** when executable verification is available.

### Task 3: Aggregate a deterministic local evidence report

**Files:**
- Modify: `tools/visual_qa/local_phase1.py`
- Modify: `tools/visual_qa/tests/test_local_phase1_runner.py`

**Interfaces:**
- Produces: `run_local_phase1(repo_root: Path, *, python_executable: str | None = None, platform_name: str | None = None, runner=subprocess.run) -> tuple[bool, dict]`
- Writes: `build/visual-qa/local-phase1.json`

- [ ] **Step 1: Write failing tests** proving report schema includes stage names/status/return codes, five screen-gate results, final `passed`, and failure cannot be hidden by later successes.
- [ ] **Step 2: Verify RED** when executable verification is available.
- [ ] **Step 3: Implement aggregation** and JSON persistence with `passed = all(required stage results passed)`.
- [ ] **Step 4: Ensure diagnostics continue after failures** while dependent screen gates naturally fail on missing capture evidence.
- [ ] **Step 5: Verify GREEN** when executable verification is available.

### Task 4: Provide one-command CLI and Windows entry point

**Files:**
- Modify: `tools/visual_qa/local_phase1.py`
- Create: `verify-phase1.cmd`
- Modify: `tools/visual_qa/tests/test_local_phase1_runner.py`

**Interfaces:**
- CLI: `python -m tools.visual_qa.local_phase1 --repo-root .`
- Windows shortcut: `verify-phase1.cmd`

- [ ] **Step 1: Write failing tests** for CLI exit semantics and a static assertion that `verify-phase1.cmd` delegates to the Python module rather than reimplementing validation.
- [ ] **Step 2: Implement CLI** returning `0` only for full acceptance and `2` for any failed required stage.
- [ ] **Step 3: Add Windows wrapper** using `py -3` when available and falling back to `python`, preserving the Python process exit code.
- [ ] **Step 4: Verify focused tests** when executable verification is available.

### Task 5: Reconciliation audit

**Files:**
- Review only unless an issue is found.

- [ ] **Step 1:** Compare S1C against exact S1B base and require `behind_by == 0`.
- [ ] **Step 2:** Confirm no production Compose file, canonical PNG, reference hash, raster threshold or UI-tree acceptance rule changed.
- [ ] **Step 3:** Confirm the protected-screen registry is identical to `.github/workflows/android-foundation.yml`.
- [ ] **Step 4:** Open a stacked draft PR on `codex/reconciliation-s1b` and document that executable GREEN remains unclaimed until either the local runner is actually run on a configured workstation or GitHub Actions acquires a runner.
