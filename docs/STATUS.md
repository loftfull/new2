# Inspira autonomous project status

Last updated: 2026-09-09

## Current phase
Phase 0/1 — visual parity harness + exact Android shell.

Primary work queue: GitHub Issue #2, then Issue #1. Integration is tracked in draft PR #3 from `codex/phase-1-foundation` to `English`.

## Completed gates / verified evidence
- Canonical visual precedence is locked: first accepted high-resolution family; Home is `Библиотека знаний`; permanent navigation is exactly `Темы · Сохранённое · Теги · Поиск`.
- Canonical archive is recoverable from `/INSTA/insta-canonical-highres-png.zip` in ChatGPT Library; repository manifest records exact dimensions, byte sizes and SHA-256 for all 17 sources.
- Canonical Home source SHA-256 verified: `87ab35279a811cde183f0d35225a5e70ef511040ea7844919c37dce5cd599e6d`.
- Home app-owned comparison crop measured and locked: source `x=87, y=100, w=768, h=1480`.
- Lossless derived Home comparison reference verified locally at exactly `768x1480`; SHA-256 `1d3437a053380d0cd18876e10d5e9d3eb8a72a0096e97f62ae0f23df87ba5118`.
- Matching deterministic capture profile locked to Robolectric SDK 35, `w384dp-h740dp-xhdpi`; silent resize is forbidden and Home v1 uses no app-content masks.
- Real Kotlin/Jetpack Compose application shell exists with deterministic reference fixtures and domain/provenance primitives.
- Home design tokens/geometry were re-derived from the canonical pixels rather than Material defaults: 14dp horizontal inset, 50dp share banner, 46dp topic cards, 5dp grid gaps, 112dp saved-media height and 44dp bottom navigation.
- Bottom navigation is implemented as the canonical four destinations and is interactive; a Robolectric Compose interaction test protects the route contract.
- Roborazzi 1.74.0 + Robolectric Native Graphics actual-capture test is wired and requests UI-tree evidence.
- Python visual QA supports strict dimensions, masks, SSIM, changed-pixel ratio, maximum channel delta, SHA-verified canonical crop preparation, objective pass/fail thresholds, metrics JSON, overlay, heatmap and connected mismatch-region reporting.
- Visual QA helper suite had 8 locally passing tests before the latest connected-region/metadata-contract extensions; new tests are committed but must not be reported as passing until executable evidence exists.

## Explicitly NOT complete
- Home has not received visual approval.
- No Android compile/build pass is currently proven for the latest branch head.
- No Roborazzi ACTUAL screenshot/UI-tree has been produced by GitHub Actions yet.
- No reference/actual/diff SSIM gate has been run against a real Compose render yet.
- Exact deterministic saved-card media thumbnails are not yet present in the Android implementation; placeholders cannot pass the canonical screenshot gate.
- Saved, Tags, Search and Material Detail are not yet reference-accurate screens.

## Infrastructure blocker
GitHub Actions jobs repeatedly terminate before any runner step is created (`steps=null`, no executable logs). This is classified as `infrastructure_blocked`, not as an application/test failure and not as a success. Repository work must continue independently; do not bypass visual gates or merge PR #3 because CI is unavailable.

## Next task order
1. Preserve/crop exact deterministic Home media thumbnails from the canonical source and integrate them without lossy substitution.
2. Obtain the first executable Android/Roborazzi ACTUAL + UI-tree evidence as soon as a runner is available.
3. Compare ACTUAL against the lossless 768x1480 canonical Home reference using `tools.visual_qa.gate`.
4. Fix largest connected mismatch regions first until Home meets architectural and numerical parity gates.
5. Only after Home is objectively approved, repeat measurement/implementation/gate workflow for Saved, Tags, Search and Material Detail.

## Merge policy
Draft PR #3 stays draft and unmerged until required functional/build/visual gates are evidenced. Never refresh or replace a canonical reference to make a bad implementation pass.
