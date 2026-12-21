# Передача разработки Knowledge Hub Recovery 0.79.4

Рабочая ветка для продолжения — `loftfull/new2/main`. Точка выпуска — тег `v0.79.4`. Исходный снимок взят из `recovery/0.79-catalog-layouts` на коммите `81da1a22079e118ec47d6bb91d26c29fea22aaec`. В `new2` сохранена история его собственной ветки `main`.

## Что входит в текущую версию

- Локальная библиотека, тематическая организация, коллекции, поиск, импорт материалов Android, экспорт и восстановление архива библиотеки.
- Горизонтальная строка тем. «Все темы» закреплена первой, остальные темы ранжируются по числу материалов. Поддерживаются встроенные иллюстрации и собственные обложки из файлов телефона.
- Каталог с видами «Лента», «В строку», «2 столбца», «3 столбца» и отдельным просмотром Reels. Лента использует рамку 16:9. Редактор ракурса работает с фактической рамкой карточки.
- Локальное распознавание текста с комплектом моделей и словарей. Подключение ИИ-провайдеров настраивается на устройстве. Доступность результатов сетевого импорта зависит от данных, которые предоставляет источник.

## Карта проекта

| Задача | С чего начать |
| --- | --- |
| Запуск и навигация | `RecoveryApp.kt` и `app/src/main/AndroidManifest.xml` |
| Каталог, темы и размеры | `RecoveryCatalog.kt`, `TopicCovers.kt`, `TopicPhotoPreferences.kt`, `RecoveryTheme.kt` |
| Хранилище, архивы и профили | `LibraryStore.kt`, `LibraryProjects.kt` |
| Импорт публикаций и обработка медиа | `PublicationImport.kt`, `InstagramPublicMedia.kt`, `RecoveryMedia.kt`, `ImageFraming.kt` |
| Дизайн и визуальная проверка | `DESIGN.md`, `docs/RECOVERY_DESIGN_COVERAGE.md`, `design/`, `tools/visual_qa/` |
| Проверки Android | `app/src/test`, `app/src/androidTest`, `.github/workflows/recovery-android.yml` |

Имена файлов Kotlin в таблице относятся к `app/src/main/java/com/inspira/app/recovery`. Проект использует Kotlin, Jetpack Compose, SQLite, WorkManager и Media3. Документы `CODEX_HANDOFF.md`, `GITHUB_HANDOFF.md`, материалы Phase 1 и панель Mission Control хранят контекст предыдущих этапов. При продолжении Recovery ориентируйтесь на этот документ, `AGENTS.md`, актуальную спецификацию и исходники на `main`.

## Сборка и проверки

Используйте JDK 21, Android SDK Platform 37, Android Build-Tools 37.0.0 и Gradle Wrapper 9.6.0. Если SDK установлен, выставьте `ANDROID_HOME`. Для сборки и тестов нужны зависимости из репозиториев Gradle и Android. На Linux запускайте `./gradlew`, на Windows — `gradlew.bat`.

```sh
./gradlew :app:assembleDebug :app:lintDebug
python3 tools/verify_recovery_apk.py app/build/outputs/apk/debug/app-debug.apk
./gradlew :app:testDebugUnitTest --tests 'com.inspira.app.recovery.*'
./gradlew :app:recordRoborazziDebug --tests '*TopicCatalogRuntimeTest' --tests '*CatalogBadgeRuntimeTest'
./gradlew :app:connectedDebugAndroidTest
```

Последняя команда требует подключённое устройство или эмулятор. Для локального запуска Robolectric с заранее загруженным SDK можно указать `-ProbolectricSdkDir=/path/to/jars`.

### Приёмка кинотеатра с MP4

Два инструментальных сценария использовали синтетический H.264 (320 × 180, 24 секунды, AAC). Отрезок 6–8 секунд синий, остальное видео красное или жёлтое. Ключевые кадры расположены на 0, 10 и 20 секундах. Синий предпросмотр на отметке 6,5 секунды подтверждает декодирование запрошенного участка.

```sh
ffmpeg -f lavfi -i color=red:s=320x180:r=24:d=6 \
  -f lavfi -i color=blue:s=320x180:r=24:d=2 \
  -f lavfi -i color=yellow:s=320x180:r=24:d=16 \
  -f lavfi -i sine=frequency=330:sample_rate=44100:duration=24 \
  -filter_complex '[0:v][1:v][2:v]concat=n=3:v=1:a=0[v]' \
  -map '[v]' -map 3:a -c:v libx264 -pix_fmt yuv420p -g 240 -keyint_min 240 \
  -sc_threshold 0 -c:a aac -movflags +faststart cinema.mp4
./gradlew :app:assembleDebug :app:assembleDebugAndroidTest
adb install -r app/build/outputs/apk/debug/app-debug.apk
adb install -r -t app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
adb shell run-as com.inspira.app.recovery mkdir -p cache
adb shell -T run-as com.inspira.app.recovery sh -c '"cat > cache/cinema.mp4"' < cinema.mp4
adb shell am instrument -w -r \
  -e class 'com.inspira.app.recovery.RecoveryPlaybackTest#pausedOfflineVideoSupportsPlaybackMuteSeekAndPositionHandoff,com.inspira.app.recovery.RecoveryPlaybackTest#nativeFramePreviewCanBeCancelledAndOnlyConfirmedFrameIsSaved' \
  -e playback_fixture cinema.mp4 -e cinema_color_fixture cinema.mp4 \
  com.inspira.app.recovery.test/androidx.test.runner.AndroidJUnitRunner
```

Для релизной сборки владелец проекта предоставляет существующий Recovery-ключ через локальные `RECOVERY_KEYSTORE`, `RECOVERY_STORE_PASSWORD` и `RECOVERY_KEY_PASSWORD`.

```sh
./gradlew :app:assembleRelease :app:lintRelease -PrecoveryArmOnly=true
python3 tools/verify_recovery_apk.py app/build/outputs/apk/release/app-release.apk
```

Не коммитьте ключ подписи, пароли, данные пользователей, локальные базы и резервные архивы. Исходные пользовательские файлы, история закрытого репозитория и тестовые каталоги с личным содержимым не входят в пакет передачи.

После переноса оформления в ZIP манифест схемы 6 включает необязательный блок `recoveryTopicAppearance`. Он хранит созданные темы, включая пустые, подписи, ручные значки, выбранные обложки и ссылки на проверенные JPEG. При восстановлении нового профиля переносится весь блок, при объединении сохраняются локальные значения, а архив заполняет недостающие. Ранее выпущенные версии распознают материалы в пределах поддерживаемого размера архива. Для восстановления оформления и архивов больше 512 МиБ нужна сборка с соответствующими изменениями.

## Опубликованный APK

- Приложение `com.inspira.app.recovery`, `versionName 0.79.4-recovery`, `versionCode 88`.
- Android 8 и новее, ABI `arm64-v8a` и `armeabi-v7a`. Размер 108 066 329 байт.
- APK SHA-256 `fe73a1a1da1ff8d0a3540411164ccb127dc4021e2b2c28218f33d159bbca74db`.
- Сертификат подписи SHA-256 `cebd6b332f1b14eb0608a2a2c3dc38da89369fc29098d2fbbb6683a18ed88ada`.
- Для 0.79.4 прошёл 31 целевой тест каталога, тем, коллекций, метаданных, источников и увеличенного текста. Проверены подпись, содержимое APK и SHA-256 полного файла, реконструированного из частей на прежней странице. Физическое устройство не проверялось.

В первом запуске GitHub Actions в `new2` прошли 348 тестов Visual QA, три проверки Phase 1 завершились ошибкой. Они проверяют старую точку входа `InspiraRoot`, исходные триггеры workflow и прежний путь выгрузки артефакта. Приложение Recovery запускается через `RecoveryApp`. Эти результаты относятся к историческому набору проверок. [Журнал GitHub Actions](https://github.com/loftfull/new2/actions/runs/49647039921)

[Релиз 0.79.4](https://github.com/loftfull/new2/releases/tag/v0.79.4) · [Контрольная сумма](release-0.79.4/SHA256SUMS) · [Экран тем](release-0.79.4/topics.png) · [Виды каталога](release-0.79.4/layouts.png)

Целый APK доступен по кнопке скачивания на прежней странице. Копия тех же байтов включена в тег `v0.79.4` четырьмя частями. Скачайте архив **Source code (zip)** на странице релиза либо получите тег из Git и выполните из его корня:

```sh
python3 docs/release-0.79.4/restore-apk.py
```

Скрипт на Python 3.11+ проверяет SHA-256 и сохраняет подписанный APK в текущей папке. Тег включает исходники и четыре части. Повседневные изменения вносите в `main`.
