# Recovery architecture
Kotlin / Compose, AGP9 built-in Kotlin, Gradle9.6/JDK21, compile/target37/min26. MainActivity routes only RecoveryApp. Historical reference UI remains compiled but is not the production runtime root.

## Source sets and reachability

`app/src/main/java/com/inspira/app` contains exactly two things: `MainActivity.kt`
and the `recovery/` package. The historical reference UI (`ui/`), the mock
catalogue (`data/`, including `ReferenceFixtureRepository`) and the parallel
domain model (`domain/`) now live in `app/src/test/java/com/inspira/app`. They
stay compilable and covered by tests, but they are no longer compiled into the
APK and no longer ship mock content at runtime.

`tools/visual_qa/production_reachability.py` computes the package import graph
from `MainActivity` and reports unreachable production files, fixture
declarations in the production source set, and tests that only exercise
unreachable packages. `tools/visual_qa/tests/test_production_reachability.py`
turns the result into a ratchet with a budget of zero.

```
python -m tools.visual_qa.production_reachability --repo-root . \
    --evidence build/visual-qa/production-reachability.json
```

The same run is wired into `.github/workflows/recovery-android.yml`, so a pull
request that reintroduces unreachable production code or a runtime fixture
fails the build.

## Capability audit

`tools/audit/app_audit.py` keeps a machine-checked inventory of the shipped
application: the sections, the settings of the drawer and every stage of the
technological process (share -> local record -> background import ->
recognition -> organisation -> reading -> editing -> export). The inventory is
verified against the source in both directions: a declared capability must be
implemented, and every settings row, navigation destination and production
file must be declared. The run is part of CI next to the reachability
analyzer and writes `build/visual-qa/app-capability-audit.json`.

## Static Kotlin symbol check

The repository is verified without a JDK and an Android SDK, so a renamed
class or a misspelled call would only surface in CI. `tools/audit/kt_symbols.py`
checks the part of Kotlin that can be checked reliably: a name that a file
uses, does not import and does not declare has to be a declaration of the
same package. Enum entries, extension functions and `companion object`
constants are part of the known-symbol set.

The check has two halves. The *typo* half is fatal: a name that starts with a
known project symbol and ends in a short suffix is a broken symbol, even when
a wildcard import would hide the mistake from the compiler. The *unknown*
half lists names that no declaration explains; it is empty today and is
pinned by `tools/visual_qa/tests/test_kt_symbols.py`.

The *sources* of the check are the production sources and the test sources.
A test lives in the package of the production code it verifies, so it
resolves the package-local names without an import, and a renamed helper
breaks the test exactly like it breaks the production code.

The same run checks the structure of every Kotlin file of the repository,
production and test: comments, string literals and string templates are
removed in a single pass, and the brackets that remain have to match. A
broken brace would otherwise only surface in CI.

```
python -m tools.audit.kt_symbols --repo-root . \
    --evidence build/visual-qa/kt-symbols.json
```

## Shipped image resources

`tools/audit/resource_audit.py` classifies every image resource of every
Android source set by the party that requests it: the shipped application
(`production`), the historical harness in `app/src/test` (`harness`), the
visual-QA tooling and the reference manifests (`tooling`), or nobody
(`unused`, a build failure).

Today 26 resources are product material and they are the only images that
ride along in an APK. The 17 slices of the accepted reference - 1.6 MB - live
in `app/src/harness/res`, the source set of the `harness` build type. That
build type is configured like `debug` and is used for the fidelity harness:
`:app:testHarnessUnitTest` and `:app:recordRoborazziHarness` measure it,
while `:app:assembleDebug` and `:app:assembleRelease` produce APKs without a
single byte of harness media.

The reason is a property of the Android Gradle Plugin: a unit test uses the
resources of the *tested variant*, not the resources of the `test` source
set. A dedicated build type is therefore the only wiring that gives the
harness its media and keeps it out of every distributable. The slices stay
byte-pinned by `design/reference/measurement/topics-media-slices.json` and
are materialized by `tools/visual_qa/materialize_canonical_assets.py` into
the source set that owns them.

The contract is pinned by
`tools/visual_qa/tests/test_resource_classification.py` and
`tools/visual_qa/tests/test_harness_media_wiring.py`: the harness media may
shrink but never grow, a resource nobody requests fails the build, and
harness media that drifts back into `app/src/main/res` fails the build as
well.

## Navigation
The bottom bar has five items: three destinations and two actions. They are
declared once, in `RecoveryDestination`, with their label and their glyph.
The screens compare typed values, so a misspelled label cannot open the
wrong screen: a label is not a type, and the compiler accepted every
spelling of it.

The state of the navigation outlives the process, so it is stored as its
label and read back into the typed destination. A label that no destination
owns - an older build, a restored state of another profile - falls back to
the catalogue.

The rail of the sheet of saving is typed the same way: `OrganizationSection`
names the three sections - theme, collection, tag - and the sheet stores
the route of the section it has open.

## The routing of a link
The rules that decide what the application makes of a link - which source
it is, which publication, which address it will fetch - live in
`canonicalUrl`, `instagramPostIdentity`, `youtubeVideoId` and `sourceName`.

They are tested against thirty real links from Instagram and YouTube.
The rules are not rewritten for the test: they are lifted out of the
production sources, compiled and executed, so the test says what the
application does rather than what a description of the application says.
The same thirty links are written into a test of the production module,
which runs on the machine that has the Android toolchain.

## The states of the import
The state of a material is stored in the database as a string, so it was
spelled out wherever it was compared: "READY", "PARTIAL", "QUEUED",
"PROCESSING", "CANCELLED", "FAILED", "ERROR". A misspelled comparison was
invisible - the compiler accepts a string against a string, and the
material silently stayed in a state the screen did not know.

`ImportState` names the seven states now. The stored values did not
change, so every material of every archive keeps its state; only the code
that reads and writes it became explicit. An unknown value - an archive
of another version - resolves to nothing instead of to a state.

## Background processing and user decisions

`RecoveryProcessingSettings` stores the two decisions that belong to the user
- whether a finished import is announced, and whether mobile traffic may be
spent - per library profile. `scheduleImport` turns the second one into the
WorkManager network constraint (`NetworkType.UNMETERED`).

`ImportStatus` gives the background import a visible life: an ongoing
foreground notification while the work runs and a short summary afterwards.
The summary follows the real state of the material: a finished import, a
partial one, a retry that will continue (`QUEUED`), a cancelled one and a
failed one are told apart, so a retried import does not look abandoned. The
mapping lives in one function, `importOutcomeHeadline`, so the worker, the
notification and the test speak about the same outcomes.

Both are best-effort. A device that refuses the foreground service, blocks
notifications or does not know the service type still finishes the import -
only the status is missing. The manifest declares
`FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_DATA_SYNC`, `POST_NOTIFICATIONS` and
merges `androidx.work.impl.foreground.SystemForegroundService` with the
`dataSync` type, which Android 14 requires.

## Assistant transcript

`RecoveryAiChatHistory` keeps the transcript of the assistant in the
app-private preferences next to the provider configuration. Only the
question, the answer and the *name* of the attached material are stored; the
body of the material stays in the library database and is never duplicated
into a second, export-independent store. The transcript is limited to 50
exchanges and is cleared when the user starts a new dialog or changes the
provider.

## Typography determinism

Production now locks the font family explicitly through `HubFont.Family`
(`FontFamily.SansSerif`), matching the fidelity harness lock in
`InspiraTypography`. An implicit family makes text metrics - and therefore row
heights, truncation and screenshot geometry - device dependent.

LibraryStore uses a new private SQLite schema1, transactionally retained raw JSON and FTS4 unicode61. Unknown original fields, URLs, notes, provenance and attachments survive export. No destructive migration fallback. Collections and membership are distinct from topics. User deletion is a tombstone with Undo; archive replay never overwrites existing notes or resurrects deleted records.

Import commits source locally before WorkManager network processing. QUEUED/PROCESSING/READY/PARTIAL are persisted; network and bounded retry constraints apply. AI is disconnected from persistence and no material is sent to an AI service. OkHttp validates public HTTPS and each redirect/DNS destination; Jsoup extracts semantic reading blocks and inline formatting. Dynamic/login content is not guaranteed. Repeated extraction preserves original readable content and retains changed versions.

ZIP restore stages and validates before publishing database updates: 10,000 files, 64MB per file, 16MB JSON, 512MB total. SHA/byte size/path validation; content-addressed private media, fsync/atomic rename. Material schemas1–6 are shape-validated (actual3 and6 tested); product schema8 is explicitly rejected. FileProvider exposes only media directory; cleartext disabled.

New Recovery signing key is deliberately excluded from source control and archives. Existing recovery updates require that key; original0.18 signature is unavailable. Use RECOVERY_KEYSTORE, RECOVERY_STORE_PASSWORD, RECOVERY_KEY_PASSWORD for release builds.

## Версия 0.20

SQLite schema2 переиндексирует записи без пересоздания таблиц материалов и коллекций. Поиск учитывает текст, название, тему, теги, заметки и данные об источнике. Скрытые записи исключаются на уровне SQL. Запрос и коллекция имеют отдельные результаты загрузки, чтобы их смена не показывала прежнюю выдачу. Квитанции исходных архивов сохраняются.

Системный Share хранится отдельно от Intent запуска Activity. Pending Share переживает пересоздание через savedInstanceState. Уже обработанный Share удаляется из сохранённого состояния. При файловом импорте тип определяется по провайдеру, известному расширению или конкретному MIME из Intent. Файлы проверяются перед помещением в хранилище. Исходные имена отдельно от имён объектов SHA-256. Экспорт проверяет хеши и размеры вложений до записи ZIP.

## 0.21 · Состояния навигации

Сеанс поиска хранит черновик и позицию своего списка отдельно от фильтров каталога. Переход в материал и возврат используют сохранённое состояние этого сеанса. Явный перенос глобальной выдачи в каталог сохраняет сортировку. Подборка избранного фильтрует существующий флаг `favorite`. Изменений схемы данных нет.

## 0.22 · Компактные параметры

Состояние раскрытия фильтров хранится вместе с интерфейсом каталога. Установленные фильтры и сортировка работают и в свёрнутом состоянии. Предпочтение вида сохраняется через существующие настройки. Иконки темы вычисляются из её названия при отображении. Формат хранилища, архивы и правила импорта не требуют миграции.

## 0.23 · Контракт текста каталога

`LibraryEntry.hasCatalogTitle`, `catalogTitle` и `showCatalogDescription`
разделяют название источника и доступное описание без изменения сырого JSON.
Каталог не является местом для генерации второго резюме: при наличии
заголовка он показывает только его, а записи без заголовка — всё сохранённое
описание. Это UI-правило не влияет на полнотекстовый индекс или читалку.

## 0.24 · Представление заголовка

`compactCatalogTitle` меняет только представление карточки: исходное поле
`title` не переписывается. Размер шрифта вычисляется по длине, а лимит строк
зависит от режима (`2` для списка, `3` для сеток). Поэтому компактность не
создаёт новый вариант данных и не ухудшает поиск или экспорт.
## 0.25 · Каталог, календарь и Share

`LibraryCatalog` хранит режим `feedView` отдельно от количества колонок: лента
рендерит полноширинную карточку в духе Google News (превью, двухстрочный
заголовок, источник и относительная дата). `dateFrom/dateTo` фильтруют только
`savedAt`, не меняя исходные записи. Выбор периода выполняется в
`DateRangePicker` и применяется транзакционно.

Android Sharesheet разбирается в `sharedPayloadText`: учитываются `EXTRA_TEXT`,
HTML, заголовок, `Intent.data` и текст/URI из `ClipData`. Ссылка сохраняется в
SQLite до запуска фонового извлечения, поэтому ограниченный Instagram или
ошибка сети не отменяют сохранение.
## Передача ссылки загрузчику Android

`MediaDownloader` формирует `ACTION_SEND` с `text/plain` для трёх известных
пакетов. Передаётся адрес конкретного поста или ролика без параметров
отслеживания. SQLite хранит исходный URL. Загрузчик запускается по явному
действию пользователя. Выбранные через системный диалог файлы копируются в
локальное хранилище по SHA-256 и связываются с записью по ID. Вложения
попадают в обычный экспорт. Обработка метаданных и её статус независимы.
## Импорт Instagram 0.30

Сохранение ссылки и редактор работают через прежнюю локальную запись.
Чтение открытого JSON и страницы встраивания разделено с HTTP и сохранением
файлов. Проверяются совпадение публикации и домены CDN при каждом
перенаправлении. Приложение хранит список идентификаторов файлов в порядке
источника, а производные кадры, обложки и отдельные вложения сохраняет
самостоятельно. Изменившаяся подпись добавляется в версии. Скрытые источники
и недоступные оригиналы оставляют частичный результат с сохранённой ссылкой.
## Веб-импорт 0.31

Стандартные контейнеры, отдельные разделы статьи и JSON-LD образуют
последовательность извлечения. Для страниц без явной разметки используется
ограниченный поиск контейнера по плотности текста. Редакционные блоки
сохраняются в исходном порядке. Реклама, рекомендации и элементы управления
сайтом исключаются по структуре. Отдельная публикация импортируется после
явного выбора её ссылки. Разбор Instagram и его отдельный путь встраивания
остаются прежними.
## Медиаредактор 0.32

Плеер и редактор работают с файлами библиотеки. Производные PNG хранят
SHA-256, идентификатор исходного вложения, параметры обработки и время кадра.
Копии участвуют в архиве и доступны отдельно от исходной карусели.
Распознавание выполняется на устройстве через Tesseract 5.5.1 с моделями
русского и английского. Результат связан с вложением и включается в поиск.
Пользовательская версия текста для чтения хранится в отдельном поле записи.
## 0.33 · Оформление темы

`TopicIcon` и `topicAppearance` вычисляют значок из названия в UI. Пиктограмма и палитра обслуживают каталог и список коллекций. Значок пересчитывается после переименования. Изменение не требует записи в SQLite, миграции, доступа в сеть или обработки личных материалов. Проект отдельной очереди анализа с привязкой к исходным блокам описан в [документе](docs/REFERENCE_DESIGN_AND_POST_ANALYSIS.md).
## 0.34 · Область снимка и распознавание

`ImageCropFrame` хранит границы кадра в координатах исходника и переводит их в экранные координаты с учётом поворота и отражения. OCR использует ту же рамку, локальное масштабирование, коррекцию контраста и два режима разметки Tesseract. Хеш исходника, версия модели и область OCR хранятся вместе с текстом. Календарь сохраняет UTC-даты для прежнего преобразования в локальные сутки через `savedDayBounds`.
## 0.35 · OCR и производные материалы

`RapidPhotoOcr` запускает локальный детектор PP-OCRv5 и модели кириллицы и английского через ONNX Runtime Android. Области обнаруженных строк распознаются отдельно. Источник, область, движок и модель записываются с результатом OCR. Резервный Tesseract используется при отсутствии текста или отказе среды ONNX. Цветовые правки рассчитываются общей матрицей для предпросмотра и сохранения. Кадры и копии остаются вложениями с собственными хешами. Редактор тегов сохраняет ручной список и перестраивает индекс поиска.
## 0.36 · Строки OCR и переходы по теме

`OcrReadingOrder` собирает фрагменты PP-OCRv5 по геометрии, разделяет отдалённые колонки и корректирует отдельные подмены похожих букв внутри слова. Tesseract доступен отдельным режимом. Исходный OCR и пользовательские правки хранятся отдельно под хешем вкладки, индексируется отображаемый вариант. `TopicSwipe` отличает вертикаль на медиа от горизонтального пейджинга и получает остаток прокрутки у границ читалки. Соседи определяются в одной теме по времени сохранения.
