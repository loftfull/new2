# Design preview renderer

`production_home_preview.py` renders a deterministic preview of the **shipped**
Recovery catalogue screen (`com.inspira.app.recovery`) as an SVG.

It is a **developer aid**, not evidence.

| | Authoritative evidence | This tool |
| --- | --- | --- |
| Source of truth | `design/reference/derived/*.png` | `app/src/main/.../RecoveryCatalog.kt` |
| Produced by | `:app:recordRoborazziDebug` (Roborazzi on Robolectric) | a Python/SVG re-implementation |
| Checked by | `tools/visual_qa/phase1_gate.py` | nothing |
| Uploadable to `design/reference` | only after an approved design change | **never** |

Use it to review a layout idea, to show the current production screen without
an emulator, or to sanity-check that a token change did not break the screen.
Do not use it to approve a screen.

## What it reproduces

* the colour tokens, parsed out of `RecoveryTheme.kt` (`HubPalette`) and
  `CatalogGlass.kt` (`catalogFrost`, `catalogPage`) - so the preview cannot
  drift away from the app;
* the geometry of `RecoveryCatalog.kt`: brand row, topic rail, source rail,
  sticky controls row, two-column material grid with a 5:4 preview frame;
* the five-destination bottom bar of `RecoveryApp.kt`;
* the 24x24 stroked vector glyphs the app draws at runtime;
* the real drawable assets in `app/src/main/res/drawable-nodpi` and
  `app/src/harness/res/drawable-nodpi`.

Text is measured with the real Roboto faces, so wrapping and ellipsis match the
device.

## Usage

```sh
python3 -m pip install -r tools/visual_qa/requirements.txt
npm install @resvg/resvg-js @expo-google-fonts/roboto

python3 tools/render/production_home_preview.py --out build/preview/production-home.svg
node tools/render/svg_to_png.mjs build/preview/production-home.svg build/preview/production-home.png 1
node tools/render/svg_to_png.mjs build/preview/production-home.svg build/preview/production-home@2x.png 2
```

A contact sheet of the current screens lives in `docs/previews/current-app/`.
It gathers the rendered preview, the device screenshots of the release
0.79.4 and of the audit 070, and the canonical references of the product
design. It is a viewing aid, not evidence, like the preview itself.

```sh
python3 tools/render/app_screenshot_sheet.py --out docs/previews/current-app
```

The viewport is the locked capture profile
`design/reference/measurement/capture-profile.json`: `384dp x 740dp @ xhdpi`,
i.e. 768x1480 app-content pixels, without status bar or system navigation
chrome.
