# Inspira Visual Fidelity Protocol

## Objective
The accepted screenshots are not mood boards. They are the target UI. Implementation is complete only when the rendered Android screen is measurably close to the canonical reference and preserves the same hierarchy, architecture, spacing, density and actions.

The required phrase for reviewers is **reference parity**, not “looks similar”.

## Canonical reference family
The first accepted high-resolution Android mockup family is authoritative whenever a later exploratory image changes layout or navigation.

Canonical primary navigation:
`Темы · Сохранённое · Теги · Поиск`

The original home reference is headed `Библиотека знаний` and contains:
- Instagram share guidance banner;
- topic cards;
- saved-content grid;
- original four-tab bottom navigation.

Later images can add AI/OCR/editor/detail functionality, but they do not have permission to replace this navigation or redesign established screens.

## Source-image handling
Individual high-resolution renders from the design conversation are 941x1672 pixels for phone screens. They include a decorative hardware frame and Android system chrome. Production screenshot tests must compare only the app-owned screen area.

Reference preparation pipeline:
1. preserve original bytes unchanged under a `source/` location;
2. detect/crop the inner display from the phone frame;
3. create a mask for dynamic system UI (time, signal, battery, system navigation) rather than allowing it to affect app parity;
4. preserve all app-owned pixels, including app top/bottom navigation;
5. never stretch one axis independently;
6. store crop/mask metadata next to each reference.

For the first accepted 941x1672 reference, initial inner-screen calibration is approximately x=87..855 and y=33..1612. This is a calibration seed only; the preparation script must verify edges instead of assuming every source image is identical.

## Design metrology before coding
For each screen, extract a machine-readable measurement file containing:
- reference canvas and app viewport;
- section bounding rectangles;
- x/y spacing between major elements;
- card widths/heights;
- corner radii;
- border widths;
- background/surface/accent colors;
- typography roles, estimated size/weight/line height;
- icon boxes and stroke/fill style;
- grid column count and gaps;
- image aspect ratios;
- bottom-navigation geometry;
- scroll/content boundary.

Do not infer the same values independently in every Composable. Convert repeated measurements into design tokens/components.

## Android implementation strategy
Use Kotlin + Jetpack Compose, but do not let Material defaults redesign the UI.

Preferred primitives for exact reproduction:
- `Box`, `Row`, `Column`;
- `LazyColumn`, `LazyVerticalGrid`, `LazyRow`;
- explicit `Modifier.padding/size/offset/clip/border`;
- `BasicText` or explicitly styled `Text`;
- custom cards/chips/navigation containers;
- local vector assets for icons when library icons do not match;
- deterministic local fonts;
- `WindowInsets` handling explicitly matched to the reference.

Avoid relying on stock Material defaults for visual-critical controls when their built-in minimum heights, internal paddings, shapes or tonal elevation differ from the screenshot.

Disable dynamic color for the canonical reference theme.

## Toolchain
### 1. Roborazzi — primary cross-source visual comparator
Use Roborazzi to render Compose states and compare them against checked-in reference images. It supports verify/compare reports, custom thresholds, antialias shift handling and UI-tree JSON output. UI-tree JSON is useful because an agent can correlate a visual mismatch with the Compose hierarchy rather than guessing from pixels alone.

Use PNG/lossless references for parity tests. Do not record lossy WebP baselines for acceptance.

### 2. Official Compose Preview Screenshot Testing — internal regression guard
After a screen has matched the original design, use Android's Compose Preview Screenshot Testing to detect later regressions. Its generated references protect a previously accepted implementation but must not replace the original design as the source of truth.

### 3. Maestro — flow-level device screenshots
Use Maestro for end-to-end interaction states such as navigation, sheets, dialogs, back behavior and import flow. `assertScreenshot` can guard whole-screen states on a locked emulator profile.

### 4. OpenCV + Pillow/ImageMagick — objective metrology/diff preprocessing
Repository scripts should:
- crop hardware frame/system UI;
- align actual/reference images;
- resize only with aspect-ratio preservation;
- generate alpha overlay and heat map;
- calculate changed-pixel percentage and SSIM;
- optionally compare edge maps to isolate geometric shifts from color/font antialiasing.

### 5. AI visual reviewers — secondary, never the acceptance oracle
Codex implements. GPT/Claude visual review may identify likely causes of mismatch and propose minimal patches. An AI saying “looks right” is not a pass. The deterministic screenshot gate is authoritative.

### 6. screenshot-to-code tools — analysis only
Projects such as `abi/screenshot-to-code` or Codex-oriented image-to-code studios can help decompose a screenshot into hierarchy/geometry. They currently target web stacks more directly than native Compose, so generated code must not be copied as the Android architecture and must never outrank the reference.

## Iteration loop
For each target screen:

`REFERENCE -> MEASURE -> IMPLEMENT -> RENDER -> DIFF -> FIX -> RENDER -> DIFF -> ACCEPT`

Fix order:
1. viewport/insets;
2. major section geometry;
3. grid/list sizing;
4. spacing/padding;
5. typography metrics;
6. card radius/borders/background;
7. icon geometry;
8. subtle colors/shadows/antialiasing.

Do not polish color while major geometry is still wrong.

## Acceptance gates
A screen cannot receive `visual-approved` if any of these is true:
- a permanent destination differs from the reference;
- a section is missing, added or reordered without approval;
- a large component visibly changes size/placement;
- stock framework geometry visibly replaces the reference geometry;
- buttons/actions are dead in the state being approved;
- a new golden was recorded from the implementation to hide a mismatch.

Automated target for a locked fixture state after crop/alignment/masking:
- target SSIM >= 0.985; goal >= 0.990;
- changed-pixel ratio <= 1.5%; goal <= 1.0%;
- major component bounds within ±2dp of measured reference geometry;
- key typography baseline/size within visually equivalent ±2px after normalized rendering;
- zero unexplained large connected diff regions.

These numerical gates do not permit architectural differences. An image can score highly and still fail if hierarchy/navigation differs.

## Locked fixture data
Visual tests must use deterministic content matching the reference state:
- fixed topics/counts;
- fixed Russian labels;
- fixed media thumbnails/hero images;
- fixed tags;
- fixed author comments;
- fixed AI/OCR fixture results;
- animation clocks disabled/frozen;
- no live network content.

This allows the visual test to evaluate UI rather than changing data.

## CI policy
Every PR changing UI must produce:
- actual screenshots;
- reference/actual/diff views;
- machine-readable similarity metrics;
- Roborazzi report;
- a short list of intentional deltas (normally empty).

CI must fail when a protected reference screen exceeds the parity threshold. Baseline/reference updates require an explicit commit message identifying the user-approved design change.

## Recommended repository additions during implementation
```
tools/visual-qa/
  prepare_reference.py
  compare.py
  metrics.py
  masks/

app/src/test/screenshots/reference/
app/src/test/screenshots/actual/
app/src/test/screenshots/diff/

app/src/screenshotTest/
maestro/
  visual/
```

## Final rule
When fidelity and developer convenience conflict, fidelity wins unless it would make the app unusable, inaccessible or technically impossible. Any necessary deviation is reported as a specific delta and requires approval; it is never silently redesigned.
