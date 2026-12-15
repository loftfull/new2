# Codex Master Prompt — INSTA / Inspira

You are implementing `loftfull/INSTA`, an Android application called **Inspira**.

## Read first
1. `AGENTS.md`
2. `docs/VISUAL_FIDELITY_PROTOCOL.md`
3. `docs/superpowers/specs/2026-09-09-inspira-fidelity-amendment.md`
4. `docs/superpowers/specs/2026-09-09-inspira-design.md`
5. `product/screen-manifest.json`
6. `design/approved/00-visual-overview.svg`
7. `docs/VISUAL_TOOLCHAIN_RESEARCH.md`
8. `docs/superpowers/plans/2026-09-09-inspira-foundation.md`

## Highest-priority instruction
Do NOT create an interface that is merely similar to the reference. Reproduce the accepted reference as closely as technically possible.

The first accepted high-resolution design family wins whenever later exploratory renders changed architecture or layout.

Canonical bottom navigation:
- Темы
- Сохранённое
- Теги
- Поиск

The original accepted `Библиотека знаний` home screen is canonical. Do not replace it with the later alternate `Inspira` home architecture.

## Visual implementation method
For every screen:
1. identify the canonical image in `product/screen-manifest.json`;
2. measure viewport, section bounds, spacing, radii, typography, colors, icon boxes and media ratios;
3. create or reuse exact design tokens/components;
4. implement using explicit Compose geometry;
5. use locked deterministic fixture content matching the reference;
6. render screenshot;
7. compare to reference with the visual QA pipeline;
8. inspect overlay/diff/UI-tree evidence;
9. fix the largest geometry difference first;
10. repeat until the acceptance gate in `docs/VISUAL_FIDELITY_PROTOCOL.md` passes.

Never update a reference/golden to match a bad implementation.

## Framework rule
Use Kotlin + Jetpack Compose. Material 3 is infrastructure, not the design authority. Do not accept stock Material paddings, minimum sizes, shapes, elevation, navigation layout, chip/button geometry or dynamic color when they differ from the accepted reference.

Prefer custom Compose primitives and explicit design tokens where necessary. Disable dynamic color for the canonical reference theme.

## Visual QA stack
Primary: Roborazzi screenshot verification and diff reports, with UI-tree dump enabled for agent-readable structure.
Secondary: official Compose Preview Screenshot Testing once parity is established.
Flow-level: Maestro screenshot assertions on a locked emulator profile.
Image metrology/diff: OpenCV/Pillow/ImageMagick scripts for crop/alignment/masks/SSIM/heatmaps.

## Product workflow
`Android Share -> receive available URL/text/media -> persist material -> background processing -> automatic topic/tags -> inspect media -> OCR/AI/extraction -> editable note/fragment -> search/relationships -> reuse in note/presentation`.

Do not implement unauthorized Instagram scraping. Never pretend media was obtained when Android supplied only a link.

## Engineering contract
Keep domain/UI independent from vendor-specific AI/OCR services. Use interfaces for import processing, OCR, AI, transcript and embeddings/search. Preserve provenance for every derived object.

Behavior changes follow TDD:
1. write failing test;
2. verify failure;
3. implement minimal production code;
4. verify targeted test and relevant suite;
5. run visual QA for UI changes;
6. commit a small coherent change.

## Phase 1 execution target
Implement the shell and visual parity harness before real AI/OCR/network integrations:
- design tokens/components;
- `Темы · Сохранённое · Теги · Поиск` navigation;
- canonical Home/Topics;
- Saved;
- Tags;
- Search;
- Material Detail;
- deterministic fixture repository;
- domain/provenance primitives;
- loading/empty/error state models;
- Roborazzi + deterministic visual diff pipeline.

Do not report a screen complete while navigation is fake, actions are dead, or visual parity has not been measured.
