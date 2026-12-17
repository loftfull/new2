# Design previews

Rendered previews of the **shipped** Recovery application screens.

These files are **design aids, not visual evidence**.

| | Authoritative evidence | Previews in this folder |
| --- | --- | --- |
| Location | `design/reference/derived/` | `docs/previews/` |
| Produced by | Roborazzi ACTUAL capture on Robolectric | `tools/render/production_home_preview.py` |
| Checked by | `tools/visual_qa/phase1_gate.py` | nothing |
| May be promoted to a reference | only after an approved design change | **never** |

## production-home

![Production home screen](production-home.png)

The shipped **Библиотека** screen of `com.inspira.app.recovery` at the locked
capture profile `384dp x 740dp @ xhdpi` (768x1480 app-content pixels, without
status bar or system navigation chrome).

The preview reads its colours from `RecoveryTheme.kt` (`HubPalette`) and
`CatalogGlass.kt` (`catalogFrost`, `catalogPage`), follows the geometry of
`RecoveryCatalog.kt` and `RecoveryApp.kt`, and uses the real drawable assets
from `app/src/main/res/drawable-nodpi`. Text is measured with the real Roboto
faces so wrapping and ellipsis match the device.

The content is representative sample data, not a library dump.

Regenerate it with:

```sh
python3 tools/render/production_home_preview.py --out docs/previews/production-home.svg
node tools/render/svg_to_png.mjs docs/previews/production-home.svg docs/previews/production-home.png 1
```

See [tools/render/README.md](../../tools/render/README.md) for the dependencies.

## current-app

![Текущий вид приложения](current-app/overview-current-app.png)

Сводный лист экранов поставленного приложения и лист канонических
эталонов дизайн-контракта. Собраны из рендера превью, снимков релиза
0.79.4 и снимков аудита 070 — см. [current-app/README.md](current-app/README.md).

```sh
python3 tools/render/app_screenshot_sheet.py --out docs/previews/current-app
```
