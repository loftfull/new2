[0.101.31 · изменения и результаты испытаний](0.101.31/REPORT.md) · [Состояние всех 36 разделов](0.101.31/TRACE.md)

---

# Лицензии анализа материалов и моделей

Проверка исходников `de0496a` от 22.12.2026. Область — распознавание, видео, индексация и [кандидаты на внедрение](GITHUB_RESEARCH.md). Отдельно учитываются код, нативные библиотеки, данные и веса. Документ не заменяет тексты лицензий, полный SBOM сборки или юридическую проверку.

## Используемые компоненты

Базовые пути в этом разделе — [OCR](../../app/src/main/ocr-assets/ocr/), [уведомления приложения](../../app/src/main/res/raw/) и [зависимости](../../app/build.gradle.kts).

| Компонент | Лицензия и происхождение | Действие для поставки |
|---|---|---|
| [Tesseract4Android 4.9.0](https://github.com/adaptech-cz/Tesseract4Android/tree/4.9.0), Tesseract 5.5.1 | Apache-2.0. Включены Leptonica 1.85.0 (BSD-style), libpng 1.6.48 (PNG-2.0), libjpeg 9f (IJG) | Сохранить OCR/NOTICE.txt, OCR/licenses и атрибуцию Independent JPEG Group |
| [tessdata_best](https://github.com/tesseract-ocr/tessdata_best/tree/e12c65a915945e4c28e237a9b52bc4a8f39a0cec), rus и eng | Apache-2.0. Версии и SHA-256 в OCR/model-manifest.json | Поставлять с лицензией моделей. При замене обновлять хеши и фиксировать изменения |
| [ONNX Runtime Android 1.23.2](https://github.com/microsoft/onnxruntime/tree/v1.23.2) | MIT для движка. Сторонние компоненты имеют собственные условия | Сохранить текст MIT и проверить third-party notices конкретного AAR |
| Детектор и два распознавателя PP-OCRv5, кириллица и английский, словари | [Реестр RapidOCR](https://github.com/RapidAI/RapidOCR/blob/0eef63ec6f4c73b61d94779a18aa9c164971bc4c/python/rapidocr/default_models.yaml), зеркало ModelScope v3.10.0, Apache-2.0 по OCR/rapid/NOTICE.txt и данным проекта | Сохранить атрибуцию PaddleOCR, Baidu и RapidOCR. Проверять условия каждого конвертированного файла отдельно при обновлении |
| [FrequencyWords RU/EN](https://github.com/hermitdave/FrequencyWords/tree/525f9b560de45753a5ea01069454e72e9aa541c6/content/2018) | Данные 2018 CC BY-SA 4.0, неизменённые списки по OCR/proof/NOTICE.txt | Сохранить автора, источник, текст лицензии. При публикации адаптированных данных отметить изменения и соблюдать ShareAlike |
| [Vosk Android](https://github.com/alphacep/vosk-api) 0.3.75 | Apache-2.0, raw/vosk_license.txt | Проверить состав нативного AAR отдельно от языковых архивов |
| [Vosk small RU 0.22 и EN-US 0.15](https://alphacephei.com/vosk/models) | Обе строки официального каталога указывают Apache-2.0. Загрузка отдельно от APK | В LocalVideoSpeech.kt зафиксированы 46 236 750 и 41 205 931 байт и SHA-256. Перед сменой модели заново проверить строку каталога, источник, хеш и уведомления |
| [JNA 5.18.1](https://github.com/java-native-access/jna/blob/5.18.1/LICENSE) | Apache-2.0 либо LGPL-2.1-or-later | Для пути Apache проверить обязательные уведомления JNA и вложенных библиотек. В res/raw отдельного файла JNA не найдено. Наличие в других частях APK не проверено |
| [AndroidX Media3](https://github.com/androidx/media/tree/1.11.1) 1.11.1, [WorkManager](https://developer.android.com/jetpack/androidx/releases/work) 2.11.0 | Apache-2.0 | Сохранить применимые уведомления. Нативные расширения с внешними кодеками потребуют отдельной сверки |

## Кандидаты без добавления в приложение

| Проекты | Условия и решение |
|---|---|
| [whisper.cpp](https://github.com/ggml-org/whisper.cpp/tree/v1.9.6), [OpenAI Whisper](https://github.com/openai/whisper#license) | MIT для движка и опубликованных OpenAI исходных весов. Сторонняя квантизация требует своей цепочки происхождения и проверяемого хеша |
| [sherpa-onnx](https://github.com/k2-fsa/sherpa-onnx), [PaddleOCR](https://github.com/PaddlePaddle/PaddleOCR), [RapidOCR](https://github.com/RapidAI/RapidOCR) | Apache-2.0 для кода. Права на конкретные сторонние модели речи и OCR нельзя выводить из лицензии движка |
| [Docling](https://github.com/docling-project/docling), [Surya](https://github.com/datalab-to/surya#license) | MIT и Apache-2.0 соответственно для кода. Веса проверяются отдельно. У Surya указана Modified OpenRAIL-M с дополнительными условиями коммерческого использования |
| [PySceneDetect](https://github.com/Breakthrough/PySceneDetect), [sqlite-vec](https://github.com/asg017/sqlite-vec), [Now in Android](https://github.com/android/nowinandroid) | BSD-3-Clause для PySceneDetect, Apache-2.0 для остальных по метаданным GitHub. Для сравнения достаточно изучения алгоритма, интерфейса и архитектуры |
| [Karakeep](https://github.com/karakeep-app/karakeep), [Immich](https://github.com/immich-app/immich), [Paperless-ngx](https://github.com/paperless-ngx/paperless-ngx) | Первые два AGPL-3.0, последний GPL-3.0. Изучать поведение без заимствования кода и ресурсов. Для распространения производного кода проверить обязательства по исходникам, для модифицированного AGPL-сервиса также доступ к ним по сети |
| [LiteLLM](https://github.com/BerriAI/litellm/blob/main/LICENSE), [Bifrost](https://github.com/maximhq/bifrost), [Open WebUI](https://github.com/open-webui/open-webui/blob/main/LICENSE) | У LiteLLM базовая MIT с отдельными условиями enterprise. У открытого Bifrost Apache-2.0, сверять конкретную редакцию. У Open WebUI есть условия видимости бренда и исключения. Копирование интерфейса и включение enterprise-функций не предлагается |

## Границы проверки

* **PASS** — фактические SHA-256 двух локальных traineddata и трёх ONNX совпали с записями OCR/model-manifest.json и OCR/rapid/NOTICE.txt. Повторить из OCR командой `sha256sum tessdata/{rus,eng}.traineddata rapid/{detector,cyrillic,english}.onnx` и сравнить с файлами по именам. Совпадение с локальным реестром не удостоверяет подлинность поставщика.
* **NOT RUN** — независимая загрузка архивов Vosk, сверка каждого бинарного AAR, транзитивных зависимостей, уязвимостей и уведомлений внутри итогового APK. Наличие файлов в исходниках не доказывает их включение в сборку.
* Перед поставкой новой зависимости зафиксировать версию, URL, лицензию каждого артефакта, хеш, состав ABI и уведомления. Проверить отсутствие секретов и отправки данных по умолчанию, ограничить объём распаковки, проверить восстановление при прерывании установки и откат на предыдущую рабочую версию.
