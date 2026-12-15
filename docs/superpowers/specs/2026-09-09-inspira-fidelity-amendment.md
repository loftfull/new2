# Inspira Fidelity Amendment

**Status:** authoritative amendment to `2026-09-09-inspira-design.md`
**Date:** 2026-09-09

This amendment exists because later exploratory renders and an earlier handoff accidentally changed the architecture of the already accepted visual reference. The user has explicitly required that implementation reproduce the original accepted design rather than create a similar or redesigned variant.

## A1. Override to §3 Primary navigation
Replace the earlier navigation definition with:

Bottom navigation is fixed to the original accepted four destinations:
1. **Темы** — topic-oriented entry point and recent material.
2. **Сохранённое** — saved-material library/grid/list.
3. **Теги** — tag-based organization and browsing.
4. **Поиск** — search across saved knowledge and related results.

`Создать` is a contextual action/flow from selected material, AI actions, notes or presentation entry points. It is not a permanent bottom-navigation replacement for `Теги` unless the user explicitly approves a new navigation design.

## A2. Override to §18 Visual system
The visual system is not merely described by colors/radii. The accepted screenshot family defines exact screen hierarchy, density, component placement, navigation and appearance.

Implementation requirement:
- reproduce accepted screenshots as closely as technically possible;
- do not redesign to satisfy Material defaults;
- do not change section ordering or component architecture;
- do not introduce new permanent navigation structures;
- use explicit tokens/custom Compose components when necessary;
- use `docs/VISUAL_FIDELITY_PROTOCOL.md` as the objective visual acceptance gate.

The canonical home screen is the accepted **`Библиотека знаний`** screen. Later alternate home renders do not supersede it.

## A3. Override to §20 Testing and quality gates
Visual parity is a release gate, not optional later polish.

For each protected screen:
- deterministic fixture state;
- screenshot capture;
- reference/actual/diff artifacts;
- machine-readable metrics;
- reference geometry inspection;
- no golden regeneration from a known-inaccurate implementation.

Primary recommended tooling: Roborazzi. Official Compose Preview Screenshot Testing protects accepted implementation regressions. Maestro protects whole-flow/device states. OpenCV/Pillow/ImageMagick scripts provide crop/alignment/masks/objective diff metrics.

## A4. Override to §21 Phase 1
Phase 1 includes:
- visual QA harness;
- exact custom design tokens/components;
- `Темы · Сохранённое · Теги · Поиск` navigation;
- canonical Home/Topics;
- Saved;
- Tags;
- Search;
- Material Detail;
- deterministic reference fixture content;
- domain/provenance primitives;
- loading/empty/error state models.

Real AI/OCR/network provider integration remains out of Phase 1.

## A5. Override to §22 Design handoff rule
The rule “newest mockup wins” is removed.

New rule:
1. The **first accepted high-resolution design family** is authoritative for already-established architecture/layout/style.
2. A later render may add a previously absent feature/screen.
3. A later render does not silently replace established navigation, layout, hierarchy, density or visual language.
4. `product/screen-manifest.json` identifies canonical screen references.
5. Any deliberate redesign requires explicit user approval.

## A6. Conflict precedence
When there is a conflict, use this order:
1. explicit latest user instruction about fidelity;
2. this amendment;
3. `AGENTS.md` + `docs/VISUAL_FIDELITY_PROTOCOL.md`;
4. `product/screen-manifest.json`;
5. original product spec for behavior not amended here;
6. later exploratory images only for non-conflicting feature detail.
