# Inspira Autonomous Status

**Phase:** 0/1 — pixel-accurate foundation and visual parity gate  
**State:** active, partially implemented, not visual-approved  
**Canonical navigation:** `Темы · Сохранённое · Теги · Поиск`

## Completed / locked

- Immutable canonical archive provenance is recorded in `design/reference/canonical-reference-manifest.json`; the accepted source family remains authoritative.
- Phase 1 P0 screens have explicit app-owned crop/viewport contracts under `design/reference/measurement/`: Home / Topics, Saved, Tags, Search and Material Detail.
- All five P0 phone screens use the locked `768x1480` comparison surface and `w384dp-h740dp-xhdpi` Robolectric profile; no app-owned pixels are masked.
- P0 derived-reference SHA-256 values are pinned in measurement files and protected by `tools/visual_qa/tests/test_reference_contract.py`.
- Home has an explicit Compose shell, deterministic fixtures, canonical bottom navigation, Roborazzi ACTUAL capture test, UI-tree geometry tooling, SSIM/changed-pixel gate, overlay/heatmap and mismatch-region reporting.
- Saved has a measured two-column shell with deterministic fixture content plus a lossless media-slice provenance/geometry contract.
- Exact Home/Saved media slice contracts contain all 12 immutable expected PNG SHA-256 values and deterministic Android resource names; `tools/visual_qa/extract_media_assets.py` reproduces them from the immutable archive and fails closed on source/derived hash drift.
- Measured Tags and Search shells are now wired into the real `InspiraApp` bottom-navigation destinations instead of placeholder screens. TDD evidence: RED interaction requirements commit `e96f548690e60a5aed37694c4e8e15a6eb7a109f`; GREEN routing commit `25cd0f79cb1533ba7c799663bd20550eccb62649`.
- `tools/visual_qa/binary_integrity.py` computes byte length, SHA-256 and canonical Git blob SHA-1 for exact binary promotion checks.

## Gates not yet passed

- No Android compile/test PASS may be claimed: the latest Android Foundation run for GREEN commit `25cd0f79cb1533ba7c799663bd20550eccb62649` is run `34380796801`, and its `build-test` job again ended before runner-executed steps (`steps=null`, no logs).
- No P0 screen is `visual-approved` because no executable Roborazzi ACTUAL/reference/diff run has completed.
- Home and Saved production Compose still use temporary deterministic color media surfaces. Exact PNG extraction is proven locally, but repository promotion must pass three-way byte verification before any resource is attached to the branch.
- Tags and Search are implemented/wired but remain compile-unverified and visual-unapproved due the runner blocker.
- Material Detail has a measured deterministic shell and capture harness but is not yet wired into the production content flow and is not visual-approved.
- Deterministic font family and final canonical icon assets remain open fidelity work.

## Current blockers

### GitHub runner — external infrastructure
GitHub Actions terminates Android/Visual QA jobs before repository commands execute. Treat this as `infrastructure_blocked`, not as code failure and not as test success. Issue #4 remains authoritative.

### Exact binary transfer — execution interface
The source media bytes are locally verified, but the available connector path must still prove byte-for-byte preservation before tree promotion. For canonical `home_workspace.png`, local evidence is `81,654` bytes, contract SHA-256 `5316c9d9997e5f4dcb061d6494818447e924b2959a41bad23dfe0029cb8011d9`, expected Git blob SHA `3b3cec4202a6983c6d48a4f1ba07cc3895783a51`. A fresh `create_blob(encoding=base64)` attempt returned Git blob `81e454ab9db54a2c41cca610ab0c669b79ca988e`, so it was rejected before tree creation. The earlier incorrect blob `5217dea…` also remains rejected. No non-canonical binary is present in the branch.

## Branch drift guard

Fresh comparison against `English` after the product delta: `codex/phase-1-foundation` is **60 commits ahead / 4 behind**. Do not merge or blindly rebase PR #3. The four default-branch commits include Mission Control/watchdog evolution and must be reconciled semantically before integration.

## Next tasks

1. Establish a byte-safe Git Data transfer that returns the locally precomputed Git blob SHA for each PNG; only then promote all 12 assets into `app/src/main/res/drawable-nodpi/`.
2. Wire the exact assets into Home/Saved, use per-contract media geometry/aspect ratios, and do not redraw media-type badge pixels already present in slices.
3. Wire Material Detail into the deterministic Phase-1 product flow.
4. Obtain first executable Roborazzi ACTUAL + UI-tree evidence and run the deterministic reference/diff gate.
5. Replace Unicode/synthetic visual stand-ins with deterministic canonical icon/font assets based on diff evidence.
6. Keep draft PR #3 unmerged until objective reference parity and functional gates pass.

## Visual evidence

Canonical references: available.  
Real app/Roborazzi ACTUAL: **not available**.  
Diff artifact: **not available**.  
Visual PASS: **not claimed**.

Do not update a golden from the implementation to hide a mismatch. The accepted high-resolution references remain authoritative.