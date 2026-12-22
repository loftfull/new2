# Проверка видео на Android

## Исходные данные

- В репозитории есть [контрольный ролик с текстом](../../../app/src/androidTest/assets/microscope.mp4). Надпись «Настройка микроскопа» не связана с содержанием звуковой дорожки. Это позволяет проверить, что распознавание не подменяет один источник другим.
- Нужен [test.wav из примеров Vosk](https://github.com/alphacep/vosk-api/blob/master/python/example/test.wav). SHA-256 для WAV приведён ниже. Запись не включена в приложение.
- Рецепт проверен с FFmpeg 7.1.5 на Linux. Другая сборка кодировщика может изменить контрольную сумму. Для повторения нужны отдельная папка для вывода и исходная рабочая копия проекта.

```bash
set -eu
repo=$PWD
work=$(mktemp -d)
cp /path/to/test.wav "$work"/test.wav
cd "$work"
echo 'dcfea5712c43a43ba7ae8083afb39d36993e5a69c46e88b68aaa72b65cb615bb  test.wav' | sha256sum -c -
ffmpeg -v error -i test.wav -ac 1 -ar 16000 -c:a aac test.m4a
ffmpeg -v error -stream_loop -1 -i "$repo"/app/src/androidTest/assets/microscope.mp4 \
  -i test.m4a -map 0:v -map 1:a -t 4.5 -c:v libx264 -preset ultrafast -threads:v 1 -c:a copy combined.mp4
echo 'eb7d564c2532c1daf105dc235f2de32c8bf8aceb17d36eb773e34003ea313ed2  combined.mp4' | sha256sum -c -
ffmpeg -v error -i combined.mp4 -map 0:a:0 -ac 1 -ar 16000 -f s16le decoded.pcm
wc -c decoded.pcm
```

Для этого файла FFmpeg возвращает 145 408 байт PCM16, то есть 72 704 отсчёта, 4544 мс. Отдельный [замер на Android 9](coverage.txt) дал те же 4544 мс без разрыва с 0 мс. Системные 4608 мс включают и начальную задержку кодировщика. Сравнение измеряет длительность, совпадение отсчётов двух декодеров не проверялось.

## Запуск

Выберите отдельный тестовый эмулятор с отладочной сборкой приложения и androidTest. В тесте создаются локальный материал и заметка. В тестовом профиле установите официальную английскую модель Vosk 0.15 через приложение или [проверку установки архивов](../0.101.27/SPEECH.md). Для отдельной проверки декодирования модель не нужна. Опубликованный ARM APK не включает тестовые команды.

```bash
pkg=com.inspira.app.recovery
runner=$pkg.test/androidx.test.runner.AndroidJUnitRunner
adb push combined.mp4 /data/local/tmp/kh-combined-qa.mp4
adb shell run-as "$pkg" cp /data/local/tmp/kh-combined-qa.mp4 cache/combined.mp4
adb shell rm /data/local/tmp/kh-combined-qa.mp4
adb shell am instrument -w -r -e combined_video_fixture combined.mp4 \
  -e class "$pkg.VideoKnowledgeDeviceTest#measureFullClipCoverage" "$runner"
adb shell am instrument -w -r -e combined_video_fixture combined.mp4 -e combined_ocr tesseract \
  -e class "$pkg.LocalVideoSpeechDeviceTest#combinesRecognizedTextAndSpeechFromOneLocalVideo" "$runner"
adb logcat -d -s CombinedVideo:I
```

Первый тест проверяет охват PCM и непрерывность. Второй вызывает распознавание речи Vosk и выборочный OCR Tesseract из того же файла. Он проверяет присутствие обоих типов меток, привязку к вложению, сохранение и открытие ссылки из заметки. Запуск без параметра combined_ocr использует штатную обработку кадров с PaddleOCR. В пользовательском интерфейсе режим «Быстрый» ограничен кадрами и метаданными. Время программной эмуляции без аппаратного ускорения не характеризует скорость на телефоне. Для статуса PASS требуется завершение JUnit без пропущенных тестов и без ошибок, код завершения adb сам по себе недостаточен.
