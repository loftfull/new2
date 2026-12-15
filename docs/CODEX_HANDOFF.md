> Исторический документ. Для текущей версии используйте [передачу Recovery 0.79.4](RECOVERY_HANDOFF.md).

# Codex handoff — Inspira

## Mandatory reading order
1. `AGENTS.md`
2. `docs/VISUAL_FIDELITY_PROTOCOL.md`
3. `docs/superpowers/specs/2026-09-09-inspira-fidelity-amendment.md`
4. `docs/superpowers/specs/2026-09-09-inspira-design.md`
5. `product/screen-manifest.json`
6. `design/approved/00-visual-overview.svg`
7. `docs/VISUAL_TOOLCHAIN_RESEARCH.md`
8. `docs/superpowers/plans/2026-09-09-inspira-foundation.md`
9. `prompts/CODEX_MASTER_PROMPT.md`

## Critical visual correction
The first accepted high-resolution design family is authoritative. Earlier handoff text that replaced the original `Теги` tab with `Создать` was an architectural drift and is superseded.

Canonical bottom navigation is exactly:
`Темы · Сохранённое · Теги · Поиск`

The canonical home screen is the accepted `Библиотека знаний` screen. A later `Inspira` home render may provide visual/feature ideas only where it does not alter established architecture.

## Product contract
- Platform: Android.
- UI language: Russian.
- Instagram is an input source; the domain object is `Material`.
- AI is contextual to a material/image/video/selection/library rather than a permanent primary chat destination.
- Derived data keeps provenance.
- No unauthorized Instagram scraping.

## Pixel-accurate implementation rule
Do not translate the references into a generic Material 3 interpretation. Reproduce them.

Before implementing a visual screen:
1. identify the exact canonical source in `product/screen-manifest.json`;
2. measure its viewport and major geometry;
3. extract reusable design tokens;
4. implement explicit Compose geometry;
5. render the locked fixture state;
6. run screenshot/diff validation according to `docs/VISUAL_FIDELITY_PROTOCOL.md`;
7. inspect diff regions and fix them before proceeding.

Stock Material components are allowed only when their rendered geometry matches the reference. Material defaults are never a reason to alter the accepted design.

## Recommended visual QA stack
- Roborazzi: primary Compose screenshot capture/diff with machine-readable UI-tree output.
- Official Compose Preview Screenshot Testing: regression guard after initial parity is achieved.
- Maestro: end-to-end navigation/dialog/sheet screenshot states.
- OpenCV/Pillow/ImageMagick scripts: crop/alignment/masks/SSIM/diff heatmaps.

## Phase 1 target
Build a real, navigable local-data shell:
- exact custom design system from references;
- canonical `Темы · Сохранённое · Теги · Поиск` navigation;
- Topics/home;
- Saved;
- Tags;
- Search;
- Material detail;
- domain/provenance primitives;
- locked fixture data for reference-state visual tests;
- loading/empty/error state models.

Do not integrate real AI/OCR/Instagram fetching before the shell and visual QA harness are working.

## Visual acceptance
A screen is not complete because it compiles or resembles the screenshot. It needs objective reference parity. Never regenerate a golden baseline from an inaccurate implementation just to make tests pass.

Any intentional design deviation must be explicit, narrowly described, and user-approved before implementation.
