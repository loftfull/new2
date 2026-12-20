# Knowledge Hub Recovery

Репозиторий для продолжения разработки Android-приложения. Ветка `main` содержит исходники **0.79.4-recovery**, `versionCode 88`, `com.inspira.app.recovery`. База переноса соответствует коммиту `81da1a22079e118ec47d6bb91d26c29fea22aaec` исходного проекта.

[Релиз и восстановление подписанного APK](https://github.com/loftfull/new2/releases/tag/v0.79.4) · [Прежняя страница скачивания](https://knowledge-hub-recovery-download.vladimir-liviy.chatgpt.site/) · [Передача проекта](docs/RECOVERY_HANDOFF.md)

## Сборка

Требуются JDK 21, Android SDK Platform 37, Build-Tools 37.0.0 и доступ к Google Maven, Maven Central, Gradle Plugin Portal и JitPack. Gradle 9.6.0 загружается обёрткой репозитория. Укажите путь к SDK через `ANDROID_HOME` или локальный `local.properties`.

```sh
./gradlew :app:assembleDebug :app:lintDebug
python3 tools/verify_recovery_apk.py app/build/outputs/apk/debug/app-debug.apk
./gradlew :app:testHarnessUnitTest --tests 'com.inspira.app.recovery.*'
```

Проверка APK сверяет и содержимое: OCR-модели на месте, приватные архивы
передачи не попали в сборку, а эталонные срезы харнесса (17 файлов,
1,6 МБ) в дистрибутив не уехали — сверяются байты, а не имена, потому что
оптимизированный APK переименовывает ресурсы.

Проверки, которые не требуют Android SDK:

```sh
python3 -m pip install -r tools/visual_qa/requirements.txt
python3 -m pytest tools/visual_qa/tests -q
python3 -m tools.visual_qa.production_reachability --repo-root . \
    --evidence build/visual-qa/production-reachability.json
```

`tools/visual_qa/production_reachability.py` считает достижимость производственного
кода от `MainActivity` и падает на любом недостижимом файле или фикстуре в
`app/src/main`. Эталонная оснастка (`ui`, `data`, `domain`) живёт в
`app/src/test/java` и в APK не попадает — см. [ARCHITECTURE.md](ARCHITECTURE.md).

Предпросмотр текущего экрана приложения без эмулятора —
в [tools/render/README.md](tools/render/README.md). Это средство проектирования,
а не визуальное доказательство: эталонными остаются снимки Roborazzi.

Debug можно собрать с обычной отладочной подписью. Для установки поверх рабочего Recovery APK нужна подпись тем же ключом. Порядок сборки и проверки релиза описан в [документе передачи](docs/RECOVERY_HANDOFF.md).

## Вход для разработчика или ИИ-модели

1. Прочитайте [AGENTS.md](AGENTS.md) и [RECOVERY_HANDOFF.md](docs/RECOVERY_HANDOFF.md).
2. Сверьте дизайн по [DESIGN.md](DESIGN.md), а правила совместной работы по [GitHub Workflow](.github/GITHUB_WORKFLOW.md).
3. Откройте модуль `app` и исходники `app/src/main/java/com/inspira/app/recovery`. Для тестов используйте `app/src/test` и `app/src/androidTest`.

Пакет проекта включает исходники, Gradle Wrapper, OCR-модели, графику, спецификации, тесты и конфигурацию CI. Стандартная установка запускается с пустой библиотекой. Резервные копии пользователя импортируются на устройстве через приложение.
