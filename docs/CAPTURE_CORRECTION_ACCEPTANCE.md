# Приёмка формы сохранения Knowledge Hub

Исправления относятся к добавлению материала и экранным переходам внутри этого сценария. Исходные требования взяты из [разбора проекта](https://chatgpt.com/s/t_6b28480f5bb4819193664b587a682653).

Компоненты формы — `KnowledgeBottomSheet`, `RecoverySheetHeader`, `HubPrimaryButton`, `CaptureDestinationSelector`, `ImportPreviewCard`, `HubSelectionRow`, `TagPicker` и `TagChip`. Контракт сохранения описан в [IMPORT_ARCHITECTURE.md](../IMPORT_ARCHITECTURE.md). Размеры и состояния компонентов описаны в [DESIGN.md](../DESIGN.md).

`PASS` означает выполненную проверку. `FAIL` означает воспроизведённый дефект. `NOT RUN` означает отсутствие результата проверки. `BLOCKED` означает наличие конкретного препятствия для проверки.

| Требование | Статус | Проверка |
|---|---|---|
| Ширина панели на 320 dp, доступность нижней кнопки и возврат из дочерних панелей | PASS | `ImportScreenTest` |
| Ручной маршрут, найденная коллекция, отключение правил источника | PASS | `ImportScreenTest` и `CapturePlacementTest` |
| Дополнительные назначения и создание коллекции внутри черновика | PASS | `ImportScreenTest` |
| Сохранение темы и её подраздела | PASS | `ImportScreenTest` |
| Поиск тегов, подтверждение, отсутствие повторов между группами | PASS | `ImportScreenTest` и `TagPickerConsistencyTest` |
| Полный URL, копирование, очистка, повторная вставка и исходное описание | PASS | `ImportScreenTest` |
| Название, автор и счётчики предпросмотра | PASS | `ImportScreenTest` |
| Новая заметка, существующая заметка, папка, закрепление и комментарий к материалу | PASS | `ImportScreenTest` и `CapturePlacementTest` |
| Восстановление черновика, переход в настройки AI и открытие оригинала | PASS | `StateRestorationTester` и `ImportScreenTest` |
| Повторный импорт и удалённая коллекция в фоновой очереди | PASS | `LocalImportQueueTest` и `CapturePlacementTest` |
| Контракт загрузчиков, исходной ссылки и очереди | PASS | Набор `Critical source import contract` из Recovery Android |
| Визуальная матрица на компактной и стандартной ширине | PASS | 21 состояние на двух ширинах. См. таблицу кадров. |
| Видимость кнопки сохранения с клавиатурой | PASS | Нативный эмулятор Android на 320 и 394 dp, кадры 18. Проверено положение кнопки над клавиатурой. |
| Клавиатура, TalkBack и отступы на физическом устройстве | NOT RUN | Ручной прогон Android |
| Полное восстановление задачи после завершения процесса Android | NOT RUN | Тест Compose пересоздаёт подтверждённый черновик. Предпросмотр загружается повторно. Для готового предложения AI есть отдельный тест восстановления состояния Compose. Незавершённый запрос и согласие на отправку требуют нового подтверждения. |
| Сборка и установка APK на эмулятор | PASS | `assembleDebug`, `apksigner verify`, `adb install` |
| Холодный запуск на Android 9 с программной эмуляцией | FAIL | Повторно зафиксирован тайм-аут ожидания первого кадра через ADB. После ожидания приложение отрисовалось. На чистом эмуляторе также зарегистрирован ANR системной службы обоев Android. Предыдущий ANR WorkManager отдельно не воспроизвёлся. |
| Причина предыдущего ANR WorkManager | BLOCKED | Предыдущий экземпляр эмулятора с трассировкой недоступен. Тесты очереди прошли. Проверка на физическом телефоне остаётся открытой. |

В повторном прогоне прошли все 109 тестов. Использованы ранее сохранённые ответы внешних источников и видео трёх Reels. Текущая доступность этих публикаций через сеть в этом прогоне не проверялась. Независимая проверка по коду рассмотрела маршруты, выбор существующей заметки, дубликаты и хранение подраздела. Найденные замечания о выборе AI-коллекции, исчезнувших назначениях и статусе автоматической темы учтены в исходниках.

## Визуальная проверка

Проверка включает 21 состояние на двух ширинах. Форма и страницы назначения сняты с тестовыми данными в Jetpack Compose на 320 и 393 dp. Системная клавиатура снята на нативном Android-эмуляторе на 320 и 394 dp. Некоторые кадры совпадают, когда два проверяемых состояния видны одновременно. Исходный аудит содержит схему, поэтому сравнение проведено по размещению, отступам, типографике, состояниям элементов и доступности действий.

- На 320 dp заголовок и нижняя кнопка закреплены. Вложенные окна занимают доступную ширину. В предпросмотре «Подробнее» и «Оригинал» помещаются на одной строке. Полные названия доступны экранному диктору.
- В предшествующей сборке форма могла предлагать ещё не созданную «Общую коллекцию». Теперь пустое состояние предлагает создать коллекцию. После создания её можно увидеть в выборе и в текущем черновике.
- В форме дополнительных назначений видны независимые галочки. Выбор заметки разделяет существующую запись и поля новой заметки. Поля темы и подраздела остаются доступны при дополнительном сохранении в библиотеку.
- При отсутствии заголовка отображается доступное имя автора. Описание и обложка занимают место согласно наличию метаданных. У тегов есть отдельное пустое состояние.

| Состояние | 320 dp | Стандартная ширина |
|---|---|---|
| Добавление ссылки | [320 dp](/workspace/artifacts/knowledge-hub-capture-followup/screens/matrix-01-link-320.png) | [Кадр](/workspace/artifacts/knowledge-hub-capture-followup/screens/matrix-01-link-393.png) |
| Автоматическая тема | [320 dp](/workspace/artifacts/knowledge-hub-capture-followup/screens/matrix-02-automatic-topic-320.png) | [Кадр](/workspace/artifacts/knowledge-hub-capture-followup/screens/matrix-02-automatic-topic-393.png) |
| Выбранный подраздел | [320 dp](/workspace/artifacts/knowledge-hub-capture-followup/screens/matrix-03-selected-section-320.png) | [Кадр](/workspace/artifacts/knowledge-hub-capture-followup/screens/matrix-03-selected-section-393.png) |
| Направление «Коллекции» | [320 dp](/workspace/artifacts/knowledge-hub-capture-followup/screens/matrix-04-collections-320.png) | [Кадр](/workspace/artifacts/knowledge-hub-capture-followup/screens/matrix-04-collections-393.png) |
| Направление «Заметки» | [320 dp](/workspace/artifacts/knowledge-hub-capture-followup/screens/matrix-05-notes-320.png) | [Кадр](/workspace/artifacts/knowledge-hub-capture-followup/screens/matrix-05-notes-393.png) |
| Дополнительные направления | [320 dp](/workspace/artifacts/knowledge-hub-capture-followup/screens/matrix-06-multiple-destinations-320.png) | [Кадр](/workspace/artifacts/knowledge-hub-capture-followup/screens/matrix-06-multiple-destinations-393.png) |
| Выбор подраздела | [320 dp](/workspace/artifacts/knowledge-hub-capture-followup/screens/matrix-07-section-picker-320.png) | [Кадр](/workspace/artifacts/knowledge-hub-capture-followup/screens/matrix-07-section-picker-393.png) |
| Пустой каталог коллекций | [320 dp](/workspace/artifacts/knowledge-hub-capture-followup/screens/matrix-08-empty-collections-320.png) | [Кадр](/workspace/artifacts/knowledge-hub-capture-followup/screens/matrix-08-empty-collections-393.png) |
| Заполненный каталог коллекций | [320 dp](/workspace/artifacts/knowledge-hub-capture-followup/screens/matrix-09-collection-picker-320.png) | [Кадр](/workspace/artifacts/knowledge-hub-capture-followup/screens/matrix-09-collection-picker-393.png) |
| Создание заметки | [320 dp](/workspace/artifacts/knowledge-hub-capture-followup/screens/matrix-10-new-note-320.png) | [Кадр](/workspace/artifacts/knowledge-hub-capture-followup/screens/matrix-10-new-note-393.png) |
| Существующая заметка | [320 dp](/workspace/artifacts/knowledge-hub-capture-followup/screens/matrix-11-existing-note-320.png) | [Кадр](/workspace/artifacts/knowledge-hub-capture-followup/screens/matrix-11-existing-note-393.png) |
| Теги с рекомендациями | [320 dp](/workspace/artifacts/knowledge-hub-capture-followup/screens/matrix-12-tag-recommendations-320.png) | [Кадр](/workspace/artifacts/knowledge-hub-capture-followup/screens/matrix-12-tag-recommendations-393.png) |
| Теги без рекомендаций | [320 dp](/workspace/artifacts/knowledge-hub-capture-followup/screens/matrix-13-no-tag-recommendations-320.png) | [Кадр](/workspace/artifacts/knowledge-hub-capture-followup/screens/matrix-13-no-tag-recommendations-393.png) |
| Материал без названия | [320 dp](/workspace/artifacts/knowledge-hub-capture-followup/screens/matrix-14-no-title-320.png) | [Кадр](/workspace/artifacts/knowledge-hub-capture-followup/screens/matrix-14-no-title-393.png) |
| Материал без описания | [320 dp](/workspace/artifacts/knowledge-hub-capture-followup/screens/matrix-15-no-description-320.png) | [Кадр](/workspace/artifacts/knowledge-hub-capture-followup/screens/matrix-15-no-description-393.png) |
| Материал без обложки | [320 dp](/workspace/artifacts/knowledge-hub-capture-followup/screens/matrix-16-no-cover-320.png) | [Кадр](/workspace/artifacts/knowledge-hub-capture-followup/screens/matrix-16-no-cover-393.png) |
| Длинный URL | [320 dp](/workspace/artifacts/knowledge-hub-capture-followup/screens/matrix-17-long-url-320.png) | [Кадр](/workspace/artifacts/knowledge-hub-capture-followup/screens/matrix-17-long-url-393.png) |
| Открытая клавиатура | [320 dp](/workspace/artifacts/knowledge-hub-capture-followup/screens/matrix-18-keyboard-320.png) | [394 dp](/workspace/artifacts/knowledge-hub-capture-followup/screens/matrix-18-keyboard-394.png) |
| AI недоступен | [320 dp](/workspace/artifacts/knowledge-hub-capture-followup/screens/matrix-19-ai-unavailable-320.png) | [Кадр](/workspace/artifacts/knowledge-hub-capture-followup/screens/matrix-19-ai-unavailable-393.png) |
| Главный экран коллекций | [320 dp](/workspace/artifacts/knowledge-hub-capture-followup/screens/matrix-20-collections-home-320.png) | [Кадр](/workspace/artifacts/knowledge-hub-capture-followup/screens/matrix-20-collections-home-393.png) |
| Главный экран заметок | [320 dp](/workspace/artifacts/knowledge-hub-capture-followup/screens/matrix-21-notes-home-320.png) | [Кадр](/workspace/artifacts/knowledge-hub-capture-followup/screens/matrix-21-notes-home-393.png) |

## Проверка холодного запуска

На двух эмуляторах без аппаратного ускорения Android сообщил о зависании `com.android.systemui`. В трёх повторных запусках ADB прекратил ожидание первого кадра через 10–12 секунд. После последнего запуска интерфейс отрисовался примерно за 27 секунд по `logcat`. Эти измерения относятся к эмулятору. Для диагноза исходного ANR WorkManager нужна трассировка с воспроизводимого запуска. [Журнал повторных запусков](/workspace/artifacts/knowledge-hub-capture-followup/cold-idle.log) · [Журнал Android](/workspace/artifacts/knowledge-hub-capture-followup/cold-idle-logcat.log)

Независимая проверка сверила отчёты JUnit, кадры обеих ширин, семантику действий и границы проверки восстановления. Видимость действий подтверждена. Полный прогон с TalkBack остаётся открытым.
