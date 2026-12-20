## Продолжение Knowledge Hub Recovery в `loftfull/new2`

Начинайте с [README.md](README.md) и [передачи Recovery](docs/RECOVERY_HANDOFF.md). Точка переноса на `main` — 0.79.4-recovery. Для этого приложения действуют актуальный [DESIGN.md](DESIGN.md) и пожелания владельца. Текущая навигация — «Библиотека», «Коллекции», «Добавить», «Поиск», «AI». Правила Phase 1 ниже сохраняют исторические эталоны раннего интерфейса. Требования о сохранности данных, проверке поведения и независимой проверке применяются к Recovery.

## Current owner direction — 2026-12-10
Owner explicitly requires autonomous recovery and real app changes. Original 0.18 source/key not found in reachable GitHub/Drive backups. Use isolated recovery branch/appId; preserve original APK and personal archive fields. Implement genuine persistent catalog/import/offline reader, no fixtures in runtime. Latest owner-selected compact unified Themes catalog and five accesses supersede historical four-tab layout. Do not claim compatible update or all previous functions recovered; no old-app uninstall/data clear. Independent review required.

# INSTA / Inspira — Agent Rules

## Absolute visual source of truth
1. The **first accepted high-resolution design family from the design conversation** is the visual and interaction source of truth. Later exploratory renders may add a feature, but MUST NOT silently change architecture, navigation, component hierarchy, spacing, or visual language.
2. The canonical first-reference home screen is the Russian `Библиотека знаний` design. Its bottom navigation is exactly: `Темы · Сохранённое · Теги · Поиск`.
3. `design/approved/00-visual-overview.svg` is only an overview. `product/screen-manifest.json` identifies which source render is canonical for each screen. `docs/VISUAL_FIDELITY_PROTOCOL.md` defines the objective parity gate.
4. Product behavior lives in `docs/superpowers/specs/2026-09-09-inspira-design.md`; visual/navigation corrections are authoritatively amended by `docs/superpowers/specs/2026-09-09-inspira-fidelity-amendment.md`.
5. When documents conflict with the canonical visual reference on layout/navigation/style, the canonical visual reference and fidelity amendment win unless the user explicitly approves a redesign.

## Non-negotiable fidelity rule
The goal is NOT “similar”, “inspired by”, “Material-like”, or “same style”. The goal is the closest technically achievable reproduction of the accepted reference.

Forbidden without explicit user approval:
- moving sections or actions;
- replacing the bottom-navigation architecture;
- adding/removing permanent navigation destinations;
- changing card density, grid structure, hierarchy, or information placement;
- substituting generic Material components that visibly alter geometry;
- changing typography scale because a framework default looks cleaner;
- introducing dynamic color, large adaptive redesigns, decorative whitespace, or a new design language;
- approving a screen by visual opinion alone.

## Navigation contract
The shipped Recovery application (`com.inspira.app.recovery`) uses the
owner-approved five-destination bottom navigation:
- **Библиотека**
- **Коллекции**
- **Добавить**
- **Поиск**
- **AI**

`Добавить` is a primary action rendered as an accent button inside the bar.

The four-tab layout `Темы · Сохранённое · Теги · Поиск` is the **historical
Phase-1 fidelity harness**. It is not the production navigation and it must not
be reintroduced into the shipped application. The harness lives in
`app/src/test/java/com/inspira/app/ui` and never ships; see "Production source
set" below.

## Production source set
The shipped application is exactly `app/src/main/java/com/inspira/app`:
- `MainActivity.kt` — the only entry point, routing to `RecoveryApp`;
- `recovery/` — the product.

Everything else that used to sit in `app/src/main` (`ui/`, `data/`, `domain/`)
is the historical fidelity harness and now lives in `app/src/test/java`. It
stays compilable and testable, but it is no longer part of the APK.

Two invariants are enforced by `tools/visual_qa/tests/test_production_reachability.py`:
1. every file in `app/src/main` must be reachable from `MainActivity`;
2. `app/src/main` must not contain mock or fixture declarations.

`AGENTS.md` already required "no fixtures in runtime". That rule is now a
build-time contract, not an intention.

## Capability audit contract
Reachability proves that code exists; it does not prove that a section, a
setting or a pipeline stage is actually wired. `tools/audit/app_audit.py`
closes that gap with an inventory of the shipped application and checks it in
both directions:

1. every declared capability must be implemented in the source;
2. every settings row and every bottom-navigation destination must be declared;
3. every production file of the `recovery` package must belong to a capability.

```
python -m tools.audit.app_audit --repo-root . \
    --evidence build/visual-qa/app-capability-audit.json
```

Adding a feature therefore means adding it to the inventory as well, and the
same run is wired into `.github/workflows/recovery-android.yml`.

## Navigation contract
`RecoveryDestination` is the single source of the five items of the bottom
bar: three destinations and two actions, each with its label and its glyph.
The screens compare typed values, and no navigation file spells a label out
on its own - `tools/visual_qa/tests/test_recovery_navigation_contract.py`
pins both. The rail of the sheet of saving follows the same rule:
`OrganizationSection` names its three sections.

## Link trial contract
Thirty real links from Instagram and YouTube are the corpus of the link
trial. The rules of the routing are lifted out of the production sources,
compiled and executed - they are never mirrored - and the same corpus is
written into a test of the production module.
`tools/visual_qa/tests/test_link_trial_contract.py` keeps the corpus,
the live observations and the two halves of the trial together.

## Import state contract
`ImportState` names the seven states of the import pipeline. The stored
values did not change, so an archive of any age keeps its state; a
misspelled comparison is now impossible, because a state is a type.
`tools/visual_qa/tests/test_import_state_contract.py` pins that no
production file spells a state out on its own.

## APK contract
`tools/verify_recovery_apk.py` guards the artefact the user receives: the
OCR models are in it, the private delivery archives are not, and the media
of the historical fidelity harness did not ride along. The harness media is
recognised by its bytes, because an optimized APK renames its resource
files. The check runs in CI after `:app:assembleDebug` and is the last
stage of the local runner.

## Static symbol contract
`tools/audit/kt_symbols.py` checks that every package-local name the
sources use really exists - the production sources and the test sources,
because a test lives in the package of the production code it verifies - and
that every Kotlin file of the repository has matching brackets. The repository is verified without an
Android toolchain, so this check is what stands between a renamed helper and
a broken build. A name that starts with a known project symbol and ends in a
short suffix is treated as a typo and fails the check, and a file whose
brackets do not match fails with it.

## Shipped resource contract
`tools/audit/resource_audit.py` classifies every image resource of every
Android source set by the party that requests it: the shipped application,
the historical harness, the visual-QA tooling, or nobody. A resource that
nobody requests fails the build, the harness media have a fixed budget that
may only shrink, and harness media that sits in `app/src/main/res` fails the
build too. The rule "no fixtures in runtime" covers resources as well as
code.

The media of the historical harness live in `app/src/harness/res`, the source
set of the `harness` build type. The harness measures that variant
(`:app:testHarnessUnitTest`, `:app:recordRoborazziHarness`); no
distributable APK contains it. A unit test takes the resources of the tested
variant, so a source set of its own is the only wiring that keeps the media
out of the APK.

## Visual evidence and the fidelity harness
The protected reference set in `design/reference/derived` was captured from the
historical harness. It measures that harness, not the shipped Recovery screen.
Until the owner approves a new baseline, treat it as a harness baseline only.
Never regenerate a baseline from an implementation to make CI green.

## Rendering implementation rule
- Android + Jetpack Compose is the implementation technology, not the visual authority.
- Material 3 may provide platform primitives, semantics and infrastructure, but its stock paddings, minimum sizes, shapes, navigation bars, chips, buttons and tonal behavior must NOT override reference geometry.
- Prefer custom Compose primitives (`Box`, `Row`, `Column`, `Lazy*`, `BasicText`, custom `Surface`/shape wrappers) and explicit design tokens when stock components cannot reproduce the reference.
- Disable Material You/dynamic color for the reference theme.
- Use deterministic local fonts/assets in visual tests.
- Keep original media immutable; derived edits are separate objects.

## Pixel-accuracy workflow
For every visually important screen:
1. locate the canonical high-resolution reference;
2. extract/confirm viewport, component bounds, spacing, radii, palette, typography and icon geometry;
3. implement with explicit tokens rather than guesses;
4. render the exact fixture state at the locked test viewport;
5. run automated screenshot comparison;
6. inspect reference / actual / diff overlay;
7. fix the largest geometric differences first, then typography/colors/icon details;
8. repeat until the screen meets the parity gate in `docs/VISUAL_FIDELITY_PROTOCOL.md`;
9. only then mark visual QA complete.

A screenshot test baseline MUST NOT be regenerated from an inaccurate implementation merely to make CI green. Reference updates require an explicit approved design change.

## Product boundary
Inspira is an Android knowledge library for user-selected Instagram material. Core loop: Share -> import -> analyze -> organize -> inspect -> extract -> edit -> connect -> reuse.

Do not turn the app into a social network, full Photoshop/video editor, or generic primary chatbot. Editing exists to preserve and reuse knowledge.

## Data provenance
Every AI-derived object must retain provenance to source material: note block, OCR block, extracted object, fragment, transcript segment, AI statement and presentation slide.

## AI behavior
AI is contextual to material/image/video/fragment/topic/selection/library. Generated content is editable and clearly distinguished from original source content.

## Engineering rules
- Keep import, media, OCR, AI, search, storage and UI behind clear interfaces.
- External AI/OCR providers must be replaceable without rewriting domain/UI layers.
- Prefer local-first metadata and resilient background processing.
- Never claim a processing step completed before its state is persisted.
- Behavior changes use red-green-refactor.
- Loading, empty, success, partial and failure states are real states, not static mock screens.

## Security/privacy
- Never commit API keys or tokens.
- Request only Android permissions required by a concrete feature.
- Treat imported media and derived knowledge as private user data.
- Preserve the original source link and original media representation when available.
