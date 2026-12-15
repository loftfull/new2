# INSTA Product Recovery Design

**Status:** approved recovery direction, formalized after external drift audit
**Date:** 2026-09-11
**Branch:** `codex/product-recovery`

## 1. Objective

Restore INSTA/Inspira to a product-first development path without discarding useful visual-fidelity protections.

The recovery must produce a real Android application whose progress is measured by executable user flows and device-visible screens, not by the number of QA validators, manifests, or stacked infrastructure PRs.

Priority order from this point:

1. Product behavior and Android runtime correctness.
2. Visual fidelity against the authoritative references.
3. Minimal verification infrastructure required to protect 1 and 2.

## 2. Canonical authority

There must be exactly one authority chain for visual references:

1. explicit latest user fidelity instruction;
2. `docs/superpowers/specs/2026-09-09-inspira-fidelity-amendment.md`;
3. `AGENTS.md` + `docs/VISUAL_FIDELITY_PROTOCOL.md`;
4. `product/screen-manifest.json`;
5. original product spec for non-amended behavior;
6. later exploratory renders only for non-conflicting feature detail.

For Phase 1, the authoritative source assets are the exact assets named by `product/screen-manifest.json`:

- Topics: `библиотека_знаний_сохранённые_идеи.png`
- Saved: `сохранённое_идеи_и_вдохновение.png`
- Tags: `библиотека_тегов_дизайн_и_вдохновение.png`
- Search: `поиск_дизайна_в_библиотеке_знаний.png`
- Material Detail: `детали_публикации_вдохновляющее_рабочее_пространс.png`

`design/SOURCE_ASSET_INVENTORY.md` must be corrected to agree with this authority chain. Later generated variants remain archived feature references but cannot silently replace the accepted layout/navigation/style.

## 3. Branch and PR strategy

`codex/product-recovery` is the single active recovery branch.

It starts from the current reconciled S1C state so no already-integrated product or verification work is lost. Existing #43/#44/#45 remain historical stacked drafts while recovery is in progress; no new S1D-style QA branch will be created.

After executable product verification, recovery should be consolidated into one PR toward `English`. Old overlapping drafts may then be closed or marked superseded only after equivalent required behavior is present in the recovery branch.

## 4. QA freeze boundary

No new visual-QA architecture is added during recovery unless a real executable product defect proves the existing system cannot detect a required failure.

Keep for now:

- immutable reference images;
- Roborazzi capture;
- raster/diff gate;
- reviewed geometry anchors;
- canonical/capture identity already implemented;
- the local Phase-1 runner.

Do not add during recovery:

- new identity layers;
- additional provenance schemas;
- new screenshot manifests;
- new TOCTOU variants;
- new validator families;
- new stacked QA-only PRs.

After the first real five-screen ACTUAL run, simplify QA based on measured usefulness rather than speculative deletion.

## 5. Android shell recovery

The production app must behave correctly on a real Android device before pixel tuning resumes.

Required shell corrections:

- own application theme under `res/values` rather than the framework `Theme.Material.Light.NoActionBar` default;
- explicit status/navigation bar behavior;
- edge-to-edge/system inset handling that prevents content and bottom navigation from sitting under system bars;
- deterministic light theme for the reference implementation; no dynamic color;
- normal `strings.xml` resources for app label and user-facing shell strings where practical;
- launcher icon/resource structure suitable for an installable APK;
- predictable system Back behavior from Material Detail to the previous primary destination.

The visual test viewport remains a deterministic test environment; device shell correctness is verified separately on a real emulator/device.

## 6. Product interaction recovery

Phase 1 must stop presenting static screenshots as if they were product behavior.

### 6.1 Material Detail

Replace the single `workspace` boolean detail state with material-driven navigation.

Required behavior:

- every saved material card that represents a material is openable;
- selected material identity is carried into Material Detail;
- title, tags, source metadata, media binding and note/comment derive from the selected fixture material where data exists;
- system Back and in-app Back return to the originating primary destination;
- deterministic fixture data remains acceptable in Phase 1.

### 6.2 Search

Replace the hard-coded visual query with real local UI state.

Required behavior:

- editable query input;
- search results derived from deterministic local fixture data;
- query filtering across at least material title, tags and topic name;
- empty query, results, and no-results states are explicit;
- search remains offline/local in Phase 1; no AI/network integration is introduced.

### 6.3 Saved filters and tags

Current visual controls that imply interaction must either work or be clearly non-interactive until their implementation slice.

Recovery priority after Search/Detail:

- saved filter selection;
- saved sort/view toggles where represented by accepted design;
- tag selection leading to deterministic filtered material content.

## 7. Architecture boundary

Do not introduce a heavy navigation/data framework during Phase 1 recovery.

Use small explicit state models and interfaces around the existing fixture repository. The architecture should make later persistence replaceable without rewriting screen composition.

Target minimal boundary:

- `ReferenceFixtureRepository` remains deterministic Phase-1 data source;
- introduce focused query/material lookup helpers rather than a general-purpose data platform;
- UI receives models/state, not file/resource knowledge where avoidable;
- provider/network/OCR/AI interfaces remain future-phase boundaries only.

## 8. Visual fidelity after runtime recovery

Once Android shell and core interactions are executable:

1. capture real ACTUAL for Topics, Saved, Tags, Search, Material Detail;
2. preserve actual + UI-tree + diff evidence;
3. compare only against the references identified by `product/screen-manifest.json`;
4. fix largest geometric differences first;
5. then typography, colors, icons and media crop details;
6. do not regenerate reference goldens from implementation output.

A visually strict gate does not substitute for an interactive UX test.

## 9. Success criteria for Product Recovery Phase A

Phase A is complete only when all are true:

- one active recovery branch exists;
- design-source contradiction is removed from repository documentation;
- app has an explicit production theme/resource shell;
- system bars/insets are handled intentionally;
- every primary bottom-navigation destination still matches exactly `Темы · Сохранённое · Теги · Поиск`;
- saved material can open a material-driven Detail screen;
- Search accepts user input and filters deterministic local content;
- system/in-app Back works from Detail;
- no new QA subsystem was added;
- build/test status is reported only from executable evidence.

## 10. Non-goals

Not part of this recovery slice:

- real Instagram import;
- real OCR;
- real AI providers;
- cloud sync;
- persistence migration;
- redesign of the accepted UI;
- wholesale deletion/rewrite of the current visual-QA system;
- replacing Compose with another UI stack.

## 11. Delivery order

1. Repair source-of-truth documentation contradiction.
2. Recover Android shell/theme/insets/back behavior.
3. Make Material Detail material-driven.
4. Make Search genuinely interactive on local fixture data.
5. Run executable Android/Roborazzi verification when a capable runner/workstation is available.
6. Tune real ACTUAL diffs.
7. Only then simplify QA infrastructure based on observed redundancy.
