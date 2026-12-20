# Текущий вид приложения

Снимки экранов `com.inspira.app.recovery` (Knowledge Hub Recovery) — как
приложение выглядит сейчас.

| Файл | Что это |
| --- | --- |
| `overview-current-app.png` | сводный лист экранов поставленного приложения |
| `overview-design-contract.png` | сводный лист канонических эталонов дизайн-контракта |

Это **средство просмотра, а не визуальное доказательство**. Авторитетное
доказательство — снимок ACTUAL, который снимает Roborazzi
(`:app:recordRoborazziHarness`) и проверяет `tools/visual_qa/phase1_gate.py`.
Ни один файл из этой папки не может быть выложен в `design/reference`.

## Экраны поставленного приложения

| Экран | Источник | Состояние |
| --- | --- | --- |
| Библиотека | `docs/previews/production-home.png` | рендер из живого production-кода |
| Библиотека: выбранная тема | `docs/release-0.79.4/topics.png` | снимок релиза 0.79.4 |
| Коллекции: умная коллекция | `docs/audit-070/smart-collection.png` | аудит 070 |
| Материал: карусель | `docs/audit-070/inline-carousel.png` | аудит 070 |
| Фильтр тегов | `docs/audit-070/tags-service.png` | аудит 070 |
| Настройки AI | `docs/audit-070/ai-probe.png` | аудит 070 |
| Reels: ошибка декодера | `docs/audit-070/reels-controls.png` | аудит 070 |

Первый экран перерисован заново из текущего кода: рендер совпал с
зафиксированным в репозитории `docs/previews/production-home.png` побайтно
(sha256 `707e37e0…`), то есть сохранённый превью не устарел.

Остальные снимки — реальные экраны устройства, снятые при выпуске 0.79.4 и
при аудите 070. Они показывают те же экраны приложения, но в тех состояниях,
которые не воспроизводит превью-рендер.

## Дизайн-контракт

`overview-design-contract.png` собирает пять канонических эталонов из
`design/reference/derived/` — «Темы», «Сохранённое», «Теги», «Поиск» и
«Детали публикации». Это дизайн-контракт продукта, который проверяется
visual gate; он не совпадает с оболочкой Recovery и показывает продуктовую
часть дизайна, которую приложение сохраняет.

## Как пересобрать

```sh
python3 -m pip install -r tools/visual_qa/requirements.txt
npm install @resvg/resvg-js @expo-google-fonts/roboto

python3 tools/render/production_home_preview.py --out docs/previews/production-home.svg
node tools/render/svg_to_png.mjs docs/previews/production-home.svg docs/previews/production-home.png 1
python3 tools/render/app_screenshot_sheet.py --out docs/previews/current-app
```
