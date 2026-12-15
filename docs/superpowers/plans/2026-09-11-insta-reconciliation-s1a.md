# INSTA Reconciliation S1A Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Reconcile PR #41 with only the unique capture-profile, resize-scale, and node-visibility protections from PR #42 without weakening #41's stricter UI-tree schema.

**Architecture:** Keep general Roborazzi schema/geometry validation in `tools/visual_qa/ui_tree.py`; keep the canonical `768x1480` and `scale=1.0` release-capture requirement in `tools/visual_qa/phase1_gate.py`. Tests arrive before production behavior. Duplicate PR #42 tolerance code is deliberately excluded because PR #41 already requires explicit `tolerancePx` and validates `[0,4]`.

**Tech Stack:** Python 3.13-compatible tooling, pytest, Pillow/numpy test fixtures, GitHub Actions visual-QA workflow, Roborazzi 1.74.0 contract.

**Spec:** `docs/superpowers/specs/2026-09-11-insta-reconciliation-s1-design.md`

## Global Constraints

- Work only on `codex/reconciliation-s1`.
- Preserve PR #41 exact schema semantics: explicit finite integer `tolerancePx` in `[0,4]`, UI-tree `schemaVersion == 1`, explicit positive integer capture dimensions, positive finite capture scale, four finite integer positive runtime boxes.
- Permanent Phase-1 navigation remains exactly `Темы · Сохранённое · Теги · Поиск`.
- Do not change production Compose geometry, typography, canonical PNGs, raster thresholds, masks, ACTUAL crop/resize, or goldens.
- Do not integrate PR #36 in S1A.
- Hosted jobs with `steps=[]`/`runner_id=0` are `infrastructure_blocked`, never GREEN or code RED.

---

### Task 1: Land S1A RED contracts and honest fixtures

**Files:**
- Create: `tools/visual_qa/tests/test_uitree_capture_profile_binding.py`
- Create: `tools/visual_qa/tests/test_uitree_capture_scale_lock.py`
- Create: `tools/visual_qa/tests/test_uitree_node_visibility.py`
- Modify: `tools/visual_qa/tests/test_gate_reference_contract_binding.py`
- Modify: `tools/visual_qa/tests/test_gate_threshold_tamper_evidence.py`
- Modify: `tools/visual_qa/tests/test_phase1_gate.py`

**Interfaces:**
- Consumes: PR #41 `evaluate_phase1_gate()` and `evaluate_ui_tree_bounds()` behavior.
- Produces: tests requiring `_require_locked_capture_profile()` acceptance behavior and `UiBoundsEvidence.visibility` semantics.

- [ ] **Step 1: Add the three unique PR #42 test modules**

Copy the exact current tests from `claude/uitree-capture-profile-binding` for capture-profile binding, scale lock, and node visibility. Do not copy `test_uitree_tolerance_lock.py`.

- [ ] **Step 2: Make existing phase-gate fixtures structurally honest**

In the three existing fixture files, ensure acceptance-level trees declare:

```python
"capture": {"imageWidth": 768, "imageHeight": 1480, "scale": 1.0}
```

and ensure the phase-gate root fixture represents the locked content box:

```python
"bounds": [0, 0, 768, 1480]
```

- [ ] **Step 3: Run focused tests before production changes**

Run:

```bash
python -m pytest \
  tools/visual_qa/tests/test_uitree_capture_profile_binding.py \
  tools/visual_qa/tests/test_uitree_capture_scale_lock.py \
  tools/visual_qa/tests/test_uitree_node_visibility.py \
  -q
```

Expected before implementation: failures demonstrating missing locked-profile/scale enforcement and missing visibility behavior. If execution infrastructure cannot acquire a runner, record `infrastructure_blocked` and do not represent the run as RED evidence.

- [ ] **Step 4: Commit test-first evidence**

```bash
git add tools/visual_qa/tests

git commit -m "test: pin S1A capture profile and visibility contracts"
```

---

### Task 2: Bind acceptance UI-tree to the locked capture profile

**Files:**
- Modify: `tools/visual_qa/phase1_gate.py`
- Test: `tools/visual_qa/tests/test_uitree_capture_profile_binding.py`
- Test: `tools/visual_qa/tests/test_uitree_capture_scale_lock.py`

**Interfaces:**
- Consumes: `design/reference/measurement/capture-profile.json` keys `robolectric.expectedContentWidthPx` and `robolectric.expectedContentHeightPx`.
- Produces: `_require_locked_capture_profile(ui_tree: Path) -> None` and a call from `evaluate_phase1_gate()` before raster/geometry scoring.

- [ ] **Step 1: Add `_CAPTURE_PROFILE` and `_require_locked_capture_profile`**

The validator must:

```python
if not _CAPTURE_PROFILE.is_file():
    raise ValueError(...)
```

Read locked dimensions from the profile, require a dict `capture`, require explicit `imageWidth`, `imageHeight`, and `scale`, require `(imageWidth, imageHeight)` to equal the locked profile, and require `float(scale) == 1.0`.

- [ ] **Step 2: Call the validator at the Phase-1 acceptance boundary**

Immediately after canonical reference binding and before raster scoring:

```python
_require_matching_screen(required["reference"], required["expectations"])
_require_locked_capture_profile(required["uiTree"])
```

- [ ] **Step 3: Run focused profile/scale tests**

```bash
python -m pytest \
  tools/visual_qa/tests/test_uitree_capture_profile_binding.py \
  tools/visual_qa/tests/test_uitree_capture_scale_lock.py \
  -q
```

Expected: all profile and scale cases pass; wrong dimensions, missing metadata, upscaled/downscaled captures fail closed.

- [ ] **Step 4: Commit**

```bash
git add tools/visual_qa/phase1_gate.py tools/visual_qa/tests

git commit -m "fix: bind phase1 geometry to locked capture profile"
```

---

### Task 3: Make node visibility part of geometry evidence

**Files:**
- Modify: `tools/visual_qa/ui_tree.py`
- Test: `tools/visual_qa/tests/test_uitree_node_visibility.py`

**Interfaces:**
- Consumes: Roborazzi 1.74.0 convention: visible nodes omit `visibility`; non-rendered nodes emit `"invisible"` or `"gone"`.
- Produces: `UiBoundsEvidence.visibility: str | None`, `_node_visibility(node) -> str | None`, and geometry PASS requiring `visibility is None`.

- [ ] **Step 1: Extend evidence without changing #41 validation**

Add:

```python
visibility: str | None
```

to `UiBoundsEvidence`. Missing-selector evidence records `visibility=None`.

- [ ] **Step 2: Add strict visibility parsing**

Add:

```python
_NOT_RENDERED_VISIBILITY = {"invisible", "gone"}
```

and `_node_visibility(node)`. Omitted key returns `None`; any non-string or unsupported value raises `ValueError`.

- [ ] **Step 3: Gate matched-node PASS on visibility**

For matched nodes:

```python
visibility = _node_visibility(match)
actual = _node_image_bounds(tree, match)
deltas = tuple(actual[i] - expected[i] for i in range(4))
passed = visibility is None and all(abs(delta) <= tolerance for delta in deltas)
```

Persist `visibility` in the evidence object.

- [ ] **Step 4: Run visibility and #41 schema regression tests**

```bash
python -m pytest \
  tools/visual_qa/tests/test_uitree_node_visibility.py \
  tools/visual_qa/tests/test_ui_tree_expectation_schema.py \
  tools/visual_qa/tests/test_roborazzi_uitree_schema.py \
  tools/visual_qa/tests/test_roborazzi_uitree_schema_version.py \
  -q
```

Expected: all pass; #41's stricter explicit-tolerance and schema rules remain intact.

- [ ] **Step 5: Commit**

```bash
git add tools/visual_qa/ui_tree.py tools/visual_qa/tests/test_uitree_node_visibility.py

git commit -m "fix: reject non-rendered nodes in UI-tree geometry"
```

---

### Task 4: Reconciliation regression audit

**Files:**
- Verify only; no production file should change unless a regression is demonstrated by a failing test.

**Interfaces:**
- Consumes: complete S1A branch.
- Produces: executable evidence or an explicit infrastructure-blocked record.

- [ ] **Step 1: Confirm duplicate tolerance implementation is absent**

Verify `tools/visual_qa/tests/test_uitree_tolerance_lock.py` was not added by S1A and `_validate_tolerance_px()` from PR #41 remains the sole acceptance-schema tolerance validator.

- [ ] **Step 2: Run the repository-root visual-QA suite**

```bash
python -m pytest tools/visual_qa/tests -q
```

Expected executable result: zero failures. If the environment cannot execute, do not infer GREEN.

- [ ] **Step 3: Inspect hosted workflow runs for the exact head**

Require actual repository steps and a non-zero runner before interpreting a result. `steps=[]` or `runner_id=0` remains `infrastructure_blocked`.

- [ ] **Step 4: Compare the branch against PR #41**

The intended production diff is limited to:

- `tools/visual_qa/phase1_gate.py` locked-profile acceptance binding;
- `tools/visual_qa/ui_tree.py` visibility evidence/behavior.

Everything else in S1A is test/documentation support.

---

### Task 5: Publish S1A as a draft reconciliation PR

**Files:**
- No new code required.

**Interfaces:**
- Consumes: verified S1A branch.
- Produces: one review surface for the canonical reconciliation lineage.

- [ ] **Step 1: Open a draft PR**

Base: `codex/phase-1-foundation`

Head: `codex/reconciliation-s1`

Title:

```text
Reconciliation S1A: unify UI-tree schema, capture profile and visibility guards
```

The body must state that the branch starts from PR #41, ports only unique #42 protections, does not include PR #36, and makes no visual PASS claim.

- [ ] **Step 2: Keep source drafts unchanged**

Do not close #41/#42 until reconciliation equivalence and executable evidence are established. Do not merge PR #3.
