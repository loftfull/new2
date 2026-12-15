# Source asset inventory

This inventory records the accepted reference family and later non-authoritative feature renders.

## Authority

Per `AGENTS.md`, `docs/superpowers/specs/2026-09-09-inspira-fidelity-amendment.md`, and `product/screen-manifest.json`, the **first accepted high-resolution design family wins** for established layout, navigation, hierarchy, density, spacing, and visual language.

Later renders may add non-conflicting feature detail, but they do not silently replace the Phase-1 canonical references.

## Phase-1 canonical source assets

| Screen ID | Canonical generated source | Decision |
|---|---|---|
| topics | `библиотека_знаний_сохранённые_идеи.png` | original accepted Home / Topics authority |
| saved | `сохранённое_идеи_и_вдохновение.png` | saved-material grid authority |
| tags | `библиотека_тегов_дизайн_и_вдохновение.png` | tag/cluster view authority |
| search | `поиск_дизайна_в_библиотеке_знаний.png` | original accepted Search authority |
| material-detail | `детали_публикации_вдохновляющее_рабочее_пространс.png` | original accepted Material Detail authority |

These five filenames must stay identical to `product/screen-manifest.json` unless the user explicitly approves a redesign.

## Later feature references

The following accepted later screens may define previously absent flows or non-conflicting feature detail:

| Screen ID | Feature reference | Allowed use |
|---|---|---|
| image-viewer | `просмотр_вдохновляющего_рабочего_пространства.png` | full image + contextual sheet |
| material-editor | `редактирование_рабочего_пространства.png` | editable metadata/note/tags |
| ocr-scanner | `ocr_сканер_с_выделенным_текстом.png` | OCR region selection |
| ocr-result | `экран_результата_ocr_с_заметками.png` | editable OCR result |
| video-player | `видео_паста_за_15_минут.png` | player/key moments |
| ai-actions | `экран_смартфона_с_ai_действиями.png` | contextual AI action menu |
| ai-analysis | `ai_анализ_вдохновляющего_рабочего_пространства.png` | analysis/ideas/related |
| found-objects | `найденные_объекты_из_instagram.png` | links/QR/accounts/apps/products/places/text |
| notifications-processing | `уведомления_и_обработка_inspira.png` | processing progress/history |
| presentation-create | `создание_презентации_о_дизайне_кухни.png` | generation configuration |
| post-actions-sheet | `действия_с_сохранённой_публикацией.png` | material bottom sheet |
| route-map | `маршрутная_карта_приложения_inspira.png` | product interaction map |

## Non-authoritative exploratory variants

These later variants are useful only for feature ideas that do not conflict with the canonical Phase-1 screen architecture:

- `интерфейс_inspira_с_сохранёнными_идеями.png` does **not** supersede canonical Topics/Home.
- `поиск_вдохновения_для_рабочего_места.png` does **not** supersede canonical Search.
- `детали_сохранённой_публикации_о_дизайне.png` does **not** supersede canonical Material Detail.
- `видео_с_рецептом_пасты_в_приложении_инспира.png` may contribute later video feature detail, but it does not alter established Phase-1 navigation/style.
- later Russian OCR variants may contribute OCR feature detail when that phase begins, without redefining the accepted application shell.

## Audit conclusion

The canonical Phase-1 set is sufficient for the app shell, Topics, Saved, Tags, Search, and Material Detail. No later render may replace those five screen references without explicit user approval. Additional state boards remain scheduled in `product/screen-manifest.json` before the phases that need them.
