# INSTA Reconciliation S1 Design

**Date:** 2026-09-11
**Repository:** `loftfull/INSTA`
**Base lineage:** `codex/phase-1-foundation`
**Working branch:** `codex/reconciliation-s1`

## Goal

Collapse the overlapping draft visual-QA work into one canonical fail-closed lineage before further product geometry tuning. The reconciliation must preserve the strongest independently established invariants, remove duplicate implementations, and keep all unverified visual claims explicitly blocked until real Android/Roborazzi evidence exists.

## Scope

Reconciliation S1 is split into two reviewable slices.

### S1A — UI-tree acceptance hardening

Start from PR #41 exact head `6c677ce77f26e606b30cc1ea9dd117e7b0794277` and retain its stricter acceptance schema:

- explicit `tolerancePx` is mandatory;
- tolerance must be a finite integer in `[0,4]`;
- Roborazzi UI-tree `schemaVersion` must be exactly `1`;
- capture width/height must be explicit positive finite integers;
- capture scale must be an explicit positive finite number;
- runtime root/node bounds must contain exactly four finite integer coordinates and define positive boxes.

Add only the unique non-overlapping behavior from PR #42:

- acceptance-level UI-tree capture dimensions must equal the locked capture profile `768x1480`;
- acceptance-level `capture.scale` must equal `1.0`; rescaled UI-tree evidence cannot certify geometry;
- missing capture block, capture dimensions, or scale fail closed;
- `visibility="invisible"` and `visibility="gone"` make a matched node fail geometry even when its bounds match;
- unknown/non-string visibility values fail closed as unsupported schema drift;
- Roborazzi's normal visible state remains represented by an omitted `visibility` key.

Do **not** port PR #42's duplicate tolerance implementation or `test_uitree_tolerance_lock.py`; PR #41's schema is stricter because it also rejects omitted `tolerancePx`.

### S1B — cross-screen evidence identity

After S1A is stable, integrate the non-overlapping identity chain from draft PRs #39 and #40:

- canonical reference contracts bind to explicit protected `screenId` values;
- ACTUAL, UI-tree, capture sidecar and protected capture test identity bind to the same screen;
- exact hashes are rechecked before final acceptance to prevent TOCTOU replacement;
- missing/contradictory identity keeps acceptance fail-closed;
- diagnostic-only callers may retain evidence but cannot produce release acceptance.

S1B is intentionally separate from S1A so each layer is independently reviewable.

## Non-goals

S1 does not:

- change production Compose geometry, typography or navigation behavior;
- change canonical PNG bytes, crops or media hashes;
- change raster thresholds or masks;
- regenerate ACTUAL/golden images;
- merge PR #36 shared-navigation provenance changes;
- claim Android build, Roborazzi ACTUAL, runtime Compose UI-tree, DIFF, APK or visual PASS without executable evidence.

## Canonical navigation override

For the active Phase-1 visual contract, permanent bottom navigation remains exactly:

`Темы · Сохранённое · Теги · Поиск`

This overrides the older product-spec section that still lists `Создать` as a permanent destination. S1 must not change this navigation contract.

## Architecture

`tools/visual_qa/ui_tree.py` remains the low-level parser/evaluator. It validates the supported Roborazzi schema and produces geometry evidence. It must remain usable for synthetic diagnostic fixtures without hard-coding acceptance-device dimensions.

`tools/visual_qa/phase1_gate.py` remains the acceptance boundary. Device-profile restrictions that only make sense for canonical release acceptance belong here, not inside low-level `evaluate_files()`. This preserves small synthetic geometry fixtures while preventing a differently captured tree from entering release acceptance.

The acceptance chain is deliberately conjunctive: canonical raster evidence, geometry evidence, provenance authority, capture profile, and later screen/capture identity must all agree. Missing evidence never degrades to a favourable default.

## Error handling

All unsupported or missing acceptance metadata raises a descriptive `ValueError` before a final PASS can be emitted. Existing diagnostic/provenance-blocked behavior remains available where explicitly designed, but absence of capture-profile or screen-identity evidence is never interpreted as permission.

## Testing strategy

Use test-first commits. S1A tests are the independently authored #42 capture-profile, resize-scale and visibility cases, adapted only where necessary to coexist with #41's stricter schema. Existing #41 schema tests remain unchanged and must continue to define tolerance/schema/runtime-geometry behavior.

Required S1A behavioral checks:

- wrong capture dimensions rejected;
- missing capture block/dimensions rejected;
- resizeScale `2.0` and `0.5` rejected at acceptance boundary;
- missing scale rejected;
- locked `768x1480`, scale `1.0` control accepted by the profile check;
- invisible/gone matched node cannot pass geometry;
- unknown visibility value raises;
- omitted visibility remains valid/visible;
- no regression of #41 explicit tolerance/schema rules.

Hosted GitHub Actions currently fail before acquiring a runner (`steps=[]`, `runner_id=0`). Such runs are classified `infrastructure_blocked`, not test failures or passes. No GREEN claim may be made from those runs.

## Integration policy

- Work only on `codex/reconciliation-s1` until review.
- Keep PR #3 draft/unmerged.
- Keep #36, #39, #40, #41 and #42 unchanged as historical/independent evidence while reconciliation is in progress.
- Mark superseded draft branches only after the reconciliation branch contains equivalent-or-stronger behavior and executable review evidence is available.
