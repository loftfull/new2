# Локальное распознавание речи

В AI-аналитике выберите сохранённое видео и нажмите «Распознать речь на устройстве». Vosk работает с аудиодорожкой из локального файла. Доступны русский и английский с выбором языка перед запуском. Первое использование загружает модель языка из каталога Alpha Cephei. APK содержит движок, а модели занимают 46,2 и 41,2 МБ при загрузке. Приложение сверяет размер и SHA‑256 архивов. Микрофон не требуется. Готовый текст первых трёх минут открывается в редакторе транскрипции. Пользователь подтверждает сохранение, после чего запись связывается с ID и SHA‑256 исходного видео.

После установки модели в том же окне доступен переключатель «Уточнять темы новых видео Instagram». Выбор хранится отдельно для каждого профиля. При включении приложение анализирует до 45 секунд первого сохранённого видео публикации, если материал остался во «Входящих». Обработка идёт после появления файла в библиотеке. При повторном импорте применяется то же правило. Разрывы звуковой дорожки могут сдвигать отдельные таймкоды. Для назначения только по речи нужны три разных признака. Совпадающие признаки из речи, подписи и OCR считаются один раз. При неопределённости тема остаётся прежней. Автоматический фрагмент служит выбору темы. Полный текст добавляется в библиотеку только через подтверждение в редакторе.

[Vosk Android](https://github.com/alphacep/vosk-android-demo) и [модели](https://alphacephei.com/vosk/models) распространяются по Apache 2.0. Системное распознавание Android зависит от установленного речевого сервиса. Передача файла и работа без сети поддерживаются неодинаково на разных версиях. [Whisper.cpp](https://github.com/ggml-org/whisper.cpp) стоит сравнить на одной выборке с Vosk для смешанной русской и английской речи. Нужны замеры точности, памяти и скорости на ARM.

## Проверка с MP4

```sh
ffmpeg -f lavfi -i color=navy:s=192x108:r=16 \
  -f lavfi -i "flite=text='Here is a recipe. Mix the ingredients with flour. Bake the dough in the oven.':voice=slt" \
  -c:v libx264 -pix_fmt yuv420p -c:a aac -ar 16000 -shortest recipe.mp4
./gradlew :app:assembleDebug :app:assembleDebugAndroidTest
adb install -r app/build/outputs/apk/debug/app-debug.apk
adb install -r -t app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
adb shell run-as com.inspira.app.recovery mkdir -p cache
adb shell -T run-as com.inspira.app.recovery sh -c '"cat > cache/recipe.mp4"' < recipe.mp4
adb shell am instrument -w -r \
  -e class com.inspira.app.recovery.LocalVideoSpeechDeviceTest \
  -e speech_fixture recipe.mp4 com.inspira.app.recovery.test/androidx.test.runner.AndroidJUnitRunner
```

Тест скачивает английскую модель при первом запуске. Для проверки офлайн повторите его с установленной моделью и отключённой сетью.
