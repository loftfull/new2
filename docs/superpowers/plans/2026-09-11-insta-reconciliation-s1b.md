# INSTA Reconciliation S1B Implementation Plan

**Goal:** Port the independently developed protected-screen/capture identity chain from draft PRs #39/#40 onto the current S1A branch without regressing S1A's stricter UI-tree schema, locked `768x1480` capture profile, `scale == 1.0` acceptance rule, or node-visibility semantics.

**Base:** `codex/reconciliation-s1b` starts from S1A exact head `01da8d187d9780f948df6f568d31a07e172fee7e`.

## Non-negotiable preservation rules

- Keep S1A `_require_locked_capture_profile()` in `phase1_gate.py` and execute it before acceptance scoring.
- Keep PR #41 explicit `tolerancePx`, `schemaVersion == 1`, capture-dimension/scale and runtime-box validation unchanged.
- Keep S1A node visibility semantics unchanged.
- Permanent Phase-1 navigation remains exactly `Темы · Сохранённое · Теги · Поиск`.
- Do not include PR #36.
- No production Compose geometry, canonical pixels, raster thresholds, masks, ACTUAL crop/resize, or goldens change.
- No visual PASS is claimed without real Android/Roborazzi execution.

---

## Task 1 — Canonical protected reference identity (#39)

**Port:**
- `tools/visual_qa/canonical_identity.py`
- `screenId` fields on the five `kind: reference` records in `design/reference/derived/materialization-manifest.json`
- protected screen identity checks in `materialize_canonical_assets.py`
- protected screen identity checks in `verify_canonical_checkout.py`
- corresponding #39 tests

**Acceptance invariants:**
- exactly five protected reference contracts;
- each contract maps to one immutable protected `screenId`;
- manifest reference record carries the same `screenId`;
- permutations, duplicates, unregistered reference-like contracts and missing protected contracts fail closed;
- reference bytes/hashes remain unchanged.

## Task 2 — Immutable canonical root + protected capture-test registry (#40)

Extend `canonical_identity.py` with:
- exact canonical path → `(contract_name, screen_id, sha256)` registry;
- protected `screen_id` → owning JUnit capture test id registry.

Do not allow mutable expectation/manifest data to redefine protected canonical SHA or screen identity.

## Task 3 — Capture identity sidecar producer (#40)

Port `CaptureIdentityEvidence.kt` and wire all five protected capture tests.

Required behavior:
- derive `captureTestId` from the running JUnit class/method (`TestName`), not a manually repeated literal claim;
- delete stale ACTUAL/UI-tree/capture-sidecar tuple fail-closed before capture;
- after capture, publish sidecar only when UI-tree exists;
- sidecar includes schemaVersion, screenId, ACTUAL basename+SHA256, UI-tree basename+SHA256, captureTestId;
- output remains under Roborazzi's configured `build/outputs/roborazzi/actual` directory.

## Task 4 — Capture identity verifier + TOCTOU hardening (#40)

Port `tools/visual_qa/capture_identity.py`.

Merge identity behavior into the **current S1A** `phase1_gate.py` rather than replacing it.

Required evaluation order:
1. required input existence;
2. snapshot hashes of all supplied identity/provenance inputs;
3. bind expectation `screenId` to immutable canonical reference identity;
4. **S1A locked capture profile check** (`768x1480`, `scale == 1.0`);
5. verify capture sidecar when supplied;
6. recheck all guarded hashes;
7. raster score;
8. recheck hashes;
9. S1A UI-tree schema/visibility/geometry score;
10. recheck hashes;
11. final PASS only if raster acceptance-grade + geometry + provenance + capture identity all pass.

Direct Python diagnostic callers may omit capture identity only if the payload is forced to `identityBound=false`, `passed=false`. CLI/workflow must require the sidecar.

## Task 5 — Adapt #40 tests to S1A schema

Port #40 identity tests, but update all file-level synthetic UI trees to S1A's valid shape:

```json
{
  "schemaVersion": 1,
  "capture": {"imageWidth": 768, "imageHeight": 1480, "scale": 1.0},
  "root": {"bounds": [0,0,768,1480], ...}
}
```

Do not weaken `_validate_tree_schema_version`, capture dimensions, or locked-profile enforcement to accommodate old #40 fixtures.

Update existing Phase-1 gate tests to provide explicit expectation `screenId` and capture sidecars where they assert release PASS. Tests intentionally exercising diagnostic unbound mode must assert `identityBound == false` and `passed == false`.

## Task 6 — Workflow wiring

Update `.github/workflows/android-foundation.yml` so each protected screen requires its adjacent `${ACTUAL%.png}.capture.json` and passes `--capture-identity` to the combined gate. Missing sidecar remains a hard workflow input failure.

## Task 7 — Reconciliation verification

Source-level checks before review:
- compare S1B against S1A and verify no S1A production invariant was deleted;
- compare protected canonical hashes with current PNGs/manifest;
- inspect all Phase-1 gate fixtures for `schemaVersion=1`, explicit dimensions and `scale=1.0` where release acceptance is being exercised;
- confirm `test_uitree_tolerance_lock.py` remains absent;
- confirm PR #36 changes remain absent.

Executable target when a runner exists:

```bash
python -m pytest tools/visual_qa/tests -q
```

Then Android unit tests → real Roborazzi record with UI-tree and capture sidecars → combined gates → lint → APK. Until such execution exists, classify hosted no-runner jobs as `infrastructure_blocked` and keep all reconciliation PRs draft.
