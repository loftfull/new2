# Visual QA helper

This package provides deterministic image preparation, metrics and artifacts used in addition to Android screenshot tooling.

## Local test
```bash
python -m pip install -r tools/visual_qa/requirements.txt
python -m pytest tools/visual_qa/tests -q
```

## Canonical reference preparation
The immutable accepted design source must be hash-verified before any crop is used for comparison.

For Home/Topics, the current measured contract is:
- source: `библиотека_знаний_сохранённые_идеи.png`;
- source SHA-256: recorded in `design/reference/canonical-reference-manifest.json`;
- crop metadata: `design/reference/measurement/topics-home.json`;
- derived comparison surface: `768 x 1480` pixels;
- matching Robolectric profile: `w384dp-h740dp-xhdpi`.

Use `ReferenceCropSpec.from_json()` and `prepare_reference()` to verify the source hash/dimensions and create the exact app-content crop. The derived crop is evidence, not a replacement for the immutable original.

## Deterministic parity gate
`compare_images()` provides:
- masked SSIM;
- changed-pixel ratio above a channel-delta threshold;
- maximum channel delta;
- strict dimension validation.

`gate.py` adds:
- objective pass/fail thresholds;
- `metrics.json`;
- 50/50 `overlay.png`;
- red-channel `diff-heatmap.png`;
- non-zero exit code on parity failure.

Example:
```bash
python -m tools.visual_qa.gate \
  --reference build/reference/topics-home-reference.png \
  --actual app/build/outputs/roborazzi/actual/topics-home-actual.png \
  --output-dir build/visual-qa/topics-home
```

Default gate targets are `SSIM >= 0.985` and changed-pixel ratio `<= 0.015` using a per-channel delta threshold of `8`. Passing metrics never authorize an architectural mismatch: navigation, hierarchy and geometry contracts are checked separately.

Dynamic system UI may be excluded only with explicit `RectMask` regions. The Home v1 crop already removes non-app status/navigation chrome and currently has no masks. This helper intentionally refuses silent resize because silent resizing can hide layout defects.

## Remaining gate work
- retain the canonical derived reference binary in a CI-readable immutable location;
- run the gate against the first Roborazzi ACTUAL capture;
- add connected mismatch-region reporting;
- expand measured crop/state contracts screen by screen after Home is proven.
